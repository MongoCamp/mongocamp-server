package dev.mongocamp.server.tests

import better.files.Resource
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.jobs.BrokenTriggers
import dev.mongocamp.server.jobs.CleanUpTokenJob
import dev.mongocamp.server.jobs.FailedJobListener
import dev.mongocamp.server.jobs.MongoDbJdbcDelegate
import dev.mongocamp.server.jobs.MongoDbLockHandler
import dev.mongocamp.server.service.FailureCounter
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadLocalRandom
import java.util.Date
import java.util.Properties
import org.mongodb.scala.bson.collection.immutable.Document
import org.quartz.impl.SchedulerRepository
import org.quartz.impl.StdSchedulerFactory
import org.quartz.spi.ClassLoadHelper
import org.quartz.spi.OperableTrigger
import org.quartz.utils.DBConnectionManager
import org.quartz.utils.HikariCpPoolingConnectionProvider
import org.quartz.Job
import org.quartz.JobBuilder
import org.quartz.JobDetail
import org.quartz.JobKey
import org.quartz.Scheduler
import org.quartz.SimpleScheduleBuilder
import org.quartz.Trigger
import org.quartz.TriggerBuilder
import org.quartz.TriggerKey
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

// a slow database: another instance can fire the trigger between reading it and changing its state
class SlowJdbcDelegate extends MongoDbJdbcDelegate {
  override def selectTrigger(connection: Connection, triggerKey: TriggerKey): OperableTrigger = {
    val trigger = super.selectTrigger(connection, triggerKey)
    Thread.sleep(ThreadLocalRandom.current().nextLong(60))
    trigger
  }
}

// the instance stood still between acquiring and firing the trigger: another one took it for failed and removed its fired triggers
object StandstillJdbcDelegate {
  val lostFireInstances = new ConcurrentLinkedQueue[String]()
}
class StandstillJdbcDelegate extends MongoDbJdbcDelegate {
  override def updateFiredTrigger(connection: Connection, trigger: OperableTrigger, state: String, job: JobDetail): Int = {
    if (StandstillJdbcDelegate.lostFireInstances.isEmpty) {
      StandstillJdbcDelegate.lostFireInstances.add(trigger.getFireInstanceId)
      deleteFiredTriggers(connection, instanceId)
    }
    super.updateFiredTrigger(connection, trigger, state, job)
  }
}

// the connection breaks after the trigger is marked as acquired: before its fired trigger is written, or before the answer to it. MongoDB takes nothing back
object BrokenConnectionJdbcDelegate {
  val breaks = new AtomicInteger(0)
}
class BrokenConnectionJdbcDelegate extends MongoDbJdbcDelegate {
  override def insertFiredTrigger(connection: Connection, trigger: OperableTrigger, state: String, job: JobDetail): Int =
    BrokenConnectionJdbcDelegate.breaks.incrementAndGet() match {
      case 2 => throw new SQLException("the connection is broken")
      case 4 =>
        super.insertFiredTrigger(connection, trigger, state, job)
        throw new SQLException("the connection is broken")
      case _ => super.insertFiredTrigger(connection, trigger, state, job)
    }
}

// the connection breaks off while the job of a trigger is read: once when the trigger is acquired, once when it is fired
object UnreadableJobJdbcDelegate {
  val reads = new AtomicInteger(0)
}
class UnreadableJobJdbcDelegate extends MongoDbJdbcDelegate {
  private val broken = java.lang.reflect.Proxy
    .newProxyInstance(getClass.getClassLoader, Array(classOf[Connection]), (_, _, _) => throw new SQLException("the connection is broken"))
    .asInstanceOf[Connection]

  override def selectJobDetail(connection: Connection, jobKey: JobKey, loadHelper: ClassLoadHelper): JobDetail =
    super.selectJobDetail(if (Set(3, 6).contains(UnreadableJobJdbcDelegate.reads.incrementAndGet())) broken else connection, jobKey, loadHelper)
}

// two server instances on the same database are simulated by two schedulers (or lock handlers) that only share the database
class JobClusterSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  override val munitTimeout = 2.minutes

  private val tablePrefix   = "cluster_test_"
  private val schedulerName = "ClusterTestScheduler"

  private val executions = new ConcurrentLinkedQueue[(String, Long, String)]()

  // a lambda: a job class of its own would be listed as possible job of the server
  private val recordingJob: Job = context =>
    executions.add((context.getTrigger.getKey.getName, context.getScheduledFireTime.getTime, context.getScheduler.getSchedulerInstanceId))

  private def newLockHandler(leaseMillis: Long = MongoDbLockHandler.DefaultLeaseMillis): MongoDbLockHandler = {
    val lockHandler = new MongoDbLockHandler()
    lockHandler.setTablePrefix(tablePrefix)
    lockHandler.setSchedName(schedulerName)
    lockHandler.setLeaseMillis(leaseMillis)
    lockHandler
  }

  private def obtainInThread(lockHandler: MongoDbLockHandler, lockName: String): Thread = {
    val thread = new Thread(
      () => {
        lockHandler.obtainLock(null, lockName)
        lockHandler.releaseLock(lockName)
      }
    )
    thread.start()
    thread
  }

  private def newScheduler(
    instanceId: String,
    delegate: Class[?] = classOf[SlowJdbcDelegate],
    port: String = System.getProperty("CONNECTION_PORT")
  ): Scheduler = {
    val properties = new Properties()
    properties.load(Resource.getAsStream("quartz.properties"))
    properties.setProperty("org.quartz.scheduler.instanceName", schedulerName)
    properties.setProperty("org.quartz.scheduler.instanceId", instanceId)
    properties.setProperty("org.quartz.jobStore.tablePrefix", tablePrefix)
    properties.setProperty("org.quartz.jobStore.driverDelegateClass", delegate.getName)
    // a scheduler closes its data source on shutdown, so it must not be the one of the server
    val dataSource = s"clusterTest-$instanceId"
    val jdbcUrl    = s"jdbc:mongodb://${System.getProperty("CONNECTION_HOST")}:$port/${System.getProperty("CONNECTION_DATABASE")}"
    DBConnectionManager
      .getInstance()
      .addConnectionProvider(
        dataSource,
        new HikariCpPoolingConnectionProvider("dev.mongocamp.driver.mongodb.jdbc.MongoJdbcDriver", jdbcUrl, "", "", 10, "select * from mc_users")
      )
    properties.setProperty("org.quartz.jobStore.dataSource", dataSource)
    val scheduler = new StdSchedulerFactory(properties).getScheduler
    scheduler.setJobFactory(
      (_, _) => recordingJob
    )
    // the repository of the JVM holds one scheduler per name, the second instance would get the first one
    SchedulerRepository.getInstance().remove(schedulerName)
    scheduler
  }

  test("only one instance holds a lock at the same time") {
    val inside   = new AtomicInteger(0)
    val overlaps = new AtomicInteger(0)
    val entries  = new AtomicInteger(0)
    val threads = List
      .fill(3)(newLockHandler())
      .flatMap(
        lockHandler =>
          List.fill(2)(
            new Thread(
              () =>
                (1 to 5).foreach {
                  _ =>
                    lockHandler.obtainLock(null, "TRIGGER_ACCESS")
                    if (inside.incrementAndGet() > 1) overlaps.incrementAndGet()
                    entries.incrementAndGet()
                    Thread.sleep(20)
                    inside.decrementAndGet()
                    lockHandler.releaseLock("TRIGGER_ACCESS")
                }
            )
          )
      )
    threads.foreach(_.start())
    threads.foreach(_.join())
    assertEquals(entries.get(), 30)
    assertEquals(overlaps.get(), 0)
  }

  test("a lock can be obtained again by its owner and is free after the release") {
    val lockHandler = newLockHandler()
    lockHandler.obtainLock(null, "REENTRANT")
    lockHandler.obtainLock(null, "REENTRANT")
    lockHandler.releaseLock("REENTRANT")
    val other = obtainInThread(newLockHandler(), "REENTRANT")
    other.join(5000)
    assertEquals(other.isAlive, false)
  }

  test("only the thread that holds a lock releases it") {
    val lockHandler = newLockHandler()
    lockHandler.releaseLock("NEVER_HELD")
    lockHandler.obtainLock(null, "HELD")
    var failure: Option[Throwable] = None
    val stranger = new Thread(
      () => lockHandler.releaseLock("HELD")
    )
    stranger.setUncaughtExceptionHandler(
      (_, e) => failure = Some(e)
    )
    stranger.start()
    stranger.join()
    assertEquals(failure, None)
    val waiting = obtainInThread(newLockHandler(), "HELD")
    waiting.join(500)
    assertEquals(waiting.isAlive, true)
    lockHandler.releaseLock("HELD")
    waiting.join(5000)
    assertEquals(waiting.isAlive, false)
  }

  test("instances that need a new lock at the same time all get it, one after the other") {
    // a lock is a document that the first one creates, the others get a duplicate key
    val failures = new ConcurrentLinkedQueue[Throwable]()
    (1 to 10).foreach {
      round =>
        val handlers = List.fill(8)(newLockHandler())
        val start    = new CountDownLatch(1)
        val threads = handlers.map {
          lockHandler =>
            val thread = new Thread(
              () => {
                start.await()
                lockHandler.obtainLock(null, s"NEW-$round")
                lockHandler.releaseLock(s"NEW-$round")
              }
            )
            thread.setUncaughtExceptionHandler(
              (_, e) => failures.add(e)
            )
            thread.start()
            thread
        }
        start.countDown()
        threads.foreach(_.join())
    }
    assertEquals(failures.size(), 0, String.valueOf(failures.peek()))
  }

  test("a held lock is extended beyond its lease") {
    val lost   = FailureCounter.JobLock.count
    val holder = newLockHandler(leaseMillis = 600)
    holder.obtainLock(null, "EXTENDED")
    val waiting = obtainInThread(newLockHandler(), "EXTENDED")
    waiting.join(2000)
    assertEquals(waiting.isAlive, true)
    assertEquals(FailureCounter.JobLock.count, lost)
    holder.releaseLock("EXTENDED")
    waiting.join(5000)
    assertEquals(waiting.isAlive, false)
  }

  test("the lock of a crashed instance expires") {
    // a lock document without an instance that extends it
    MongoDatabase.databaseProvider
      .collection(s"${tablePrefix}LOCKS")
      .insertOne(Document("_id" -> s"$schedulerName:CRASHED", "owner" -> "crashed", "expiresAt" -> new Date(System.currentTimeMillis() + 2000)))
      .result()
    val waiting = obtainInThread(newLockHandler(), "CRASHED")
    waiting.join(1000)
    assertEquals(waiting.isAlive, true)
    waiting.join(10000)
    assertEquals(waiting.isAlive, false)
  }

  test("every fire time of a trigger is executed once in the cluster") {
    val schedulers = List("instance-1", "instance-2", "instance-3").map(newScheduler(_))
    val fireCount  = 40
    val start      = new Date(System.currentTimeMillis() + 3000)
    val triggers = (1 to 2).map(
      i => s"trigger-$i"
    )
    try {
      triggers.foreach(
        name =>
          schedulers.head.scheduleJob(
            JobBuilder.newJob(classOf[CleanUpTokenJob]).withIdentity(name, "cluster").build(),
            TriggerBuilder
              .newTrigger()
              .withIdentity(name, "cluster")
              .startAt(start)
              .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(150).withRepeatCount(fireCount - 1))
              .build()
          )
      )
      schedulers.foreach(_.start())
      val deadline = System.currentTimeMillis() + 90.seconds.toMillis
      while (
        triggers.exists(
          name => schedulers.head.getTrigger(new TriggerKey(name, "cluster")) != null
        ) && System.currentTimeMillis() < deadline
      )
        Thread.sleep(250)
    }
    finally schedulers.foreach(_.shutdown(true))

    val executions = this.executions.asScala.toList
    val duplicates = executions
      .groupBy(
        e => (e._1, e._2)
      )
      .filter(_._2.size > 1)
    assertEquals(duplicates.toList, Nil)
    assertEquals(executions.size, triggers.size * fireCount)
  }

  test("a trigger that another instance took over during a standstill is not executed") {
    val executed  = new ConcurrentLinkedQueue[String]()
    val scheduler = newScheduler("standstill", classOf[StandstillJdbcDelegate])
    val job: Job  = context => executed.add(context.getFireInstanceId)
    scheduler.setJobFactory(
      (_, _) => job
    )
    try {
      scheduler.scheduleJob(
        JobBuilder.newJob(classOf[CleanUpTokenJob]).withIdentity("standstill", "cluster").build(),
        TriggerBuilder.newTrigger().withIdentity("standstill", "cluster").startNow().build()
      )
      scheduler.start()
      val deadline = System.currentTimeMillis() + 60.seconds.toMillis
      while (scheduler.getTrigger(new TriggerKey("standstill", "cluster")) != null && System.currentTimeMillis() < deadline) Thread.sleep(100)
    }
    finally scheduler.shutdown(true)
    assert(FailureCounter.JobTakenOver.count > 0)
    val lost = StandstillJdbcDelegate.lostFireInstances.asScala.toList
    assertEquals(lost.size, 1)
    assertEquals(executed.asScala.toList.intersect(lost), Nil)
    // nobody else has executed it here, so it is fired again
    assertEquals(executed.size(), 1)
  }

  private def scheduleEvery(scheduler: Scheduler, name: String, millis: Long): Unit =
    scheduler.scheduleJob(
      JobBuilder.newJob(classOf[CleanUpTokenJob]).withIdentity(name, "cluster").build(),
      TriggerBuilder
        .newTrigger()
        .withIdentity(name, "cluster")
        .startNow()
        .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(millis).repeatForever())
        .build()
    )

  private def eventually(what: String)(condition: => Boolean): Unit = {
    val deadline = System.currentTimeMillis() + 60.seconds.toMillis
    while (!condition && System.currentTimeMillis() < deadline) Thread.sleep(100)
    assert(condition, what)
  }

  test("a job that fails is counted and is executed again at its next time") {
    val before    = FailureCounter.Job.count
    val runs      = new AtomicInteger(0)
    val scheduler = newScheduler("failing", classOf[MongoDbJdbcDelegate])
    val job: Job  = _ => if (runs.incrementAndGet() <= 2) throw new IllegalStateException("the job fails")
    scheduler.setJobFactory(
      (_, _) => job
    )
    scheduler.getListenerManager.addJobListener(new FailedJobListener)
    try {
      scheduleEvery(scheduler, "failing", 300)
      scheduler.start()
      eventually("the job is not executed after its failures")(runs.get() >= 4)
      assertEquals(FailureCounter.Job.count - before, 2L)
    }
    finally {
      scheduler.deleteJob(new JobKey("failing", "cluster"))
      scheduler.shutdown(true)
    }
  }

  test("a trigger whose acquisition broke off is executed again") {
    val runs      = new AtomicInteger(0)
    val scheduler = newScheduler("broken", classOf[BrokenConnectionJdbcDelegate])
    val job: Job  = _ => runs.incrementAndGet()
    scheduler.setJobFactory(
      (_, _) => job
    )
    try {
      scheduleEvery(scheduler, "broken", 300)
      scheduler.start()
      eventually(s"the job is not executed after the break, ${BrokenConnectionJdbcDelegate.breaks.get()} attempts")(runs.get() >= 6)
    }
    finally {
      scheduler.deleteJob(new JobKey("broken", "cluster"))
      scheduler.shutdown(true)
    }
  }

  test("a trigger whose job could not be read from the database is executed again") {
    val runs      = new AtomicInteger(0)
    val scheduler = newScheduler("unreadable", classOf[UnreadableJobJdbcDelegate])
    val job: Job  = _ => runs.incrementAndGet()
    scheduler.setJobFactory(
      (_, _) => job
    )
    try {
      scheduleEvery(scheduler, "unreadable", 300)
      scheduler.start()
      eventually("the job is not executed after the break")(UnreadableJobJdbcDelegate.reads.get() > 8 && runs.get() >= 5)
      assertNotEquals(scheduler.getTriggerState(new TriggerKey("unreadable", "cluster")), Trigger.TriggerState.ERROR)
    }
    finally {
      scheduler.deleteJob(new JobKey("unreadable", "cluster"))
      scheduler.shutdown(true)
    }
  }

  test("broken triggers are released once for a database") {
    val scheduler = newScheduler("released", classOf[MongoDbJdbcDelegate])
    val key       = new TriggerKey("released", "cluster")
    def break(): Unit = {
      MongoDatabase.databaseProvider
        .collection(s"${tablePrefix}TRIGGERS")
        .updateMany(Document("TRIGGER_NAME" -> "released"), Document("$set" -> Document("TRIGGER_STATE" -> "ERROR")))
        .result()
      assertEquals(scheduler.getTriggerState(key), Trigger.TriggerState.ERROR)
    }
    try {
      scheduleEvery(scheduler, "released", 60000)
      BrokenTriggers.collection.deleteOne(Document("_id" -> BrokenTriggers.MarkerId)).result()
      break()
      BrokenTriggers.releaseOnce(scheduler)
      assertEquals(scheduler.getTriggerState(key), Trigger.TriggerState.NORMAL)
      break()
      BrokenTriggers.releaseOnce(scheduler)
      assertEquals(scheduler.getTriggerState(key), Trigger.TriggerState.ERROR)
    }
    finally {
      scheduler.deleteJob(new JobKey("released", "cluster"))
      scheduler.shutdown(true)
    }
  }

  test("jobs go on after the database was not reachable") {
    val proxy     = new InterruptibleProxy(System.getProperty("CONNECTION_HOST"), System.getProperty("CONNECTION_PORT").toInt)
    val runs      = new AtomicInteger(0)
    val scheduler = newScheduler("interrupted", classOf[MongoDbJdbcDelegate], proxy.port.toString)
    val job: Job  = _ => runs.incrementAndGet()
    scheduler.setJobFactory(
      (_, _) => job
    )
    try {
      scheduleEvery(scheduler, "interrupted", 300)
      scheduler.start()
      eventually("the job is not executed")(runs.get() >= 2)
      // at different steps of the scheduler
      (1 to 12).foreach {
        _ =>
          proxy.interrupt()
          Thread.sleep(100)
          proxy.restore()
          Thread.sleep(ThreadLocalRandom.current().nextLong(400, 900))
      }
      proxy.interrupt()
      Thread.sleep(3000)
      val atRestore = runs.get()
      proxy.restore()
      eventually("the job is not executed after the interruption")(runs.get() >= atRestore + 3)
      scheduler.deleteJob(new JobKey("interrupted", "cluster"))
    }
    finally {
      scheduler.shutdown(true)
      proxy.close()
    }
  }

  test("a lock that another instance took is counted") {
    val before = FailureCounter.JobLock.count
    val holder = newLockHandler(leaseMillis = 600)
    holder.obtainLock(null, "LOST")
    MongoDatabase.databaseProvider
      .collection(s"${tablePrefix}LOCKS")
      .updateOne(Document("_id" -> s"$schedulerName:LOST"), Document("$set" -> Document("owner" -> "other")))
      .result()
    eventually("the lost lock is not counted")(FailureCounter.JobLock.count > before)
    holder.releaseLock("LOST")
  }
}
