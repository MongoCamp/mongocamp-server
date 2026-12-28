package dev.mongocamp.server.plugin.requestlogging.plugin

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.Logger
import ch.qos.logback.core.read.ListAppender
import com.mongodb.bulk.BulkWriteResult
import com.mongodb.MongoBulkWriteException
import com.mongodb.ServerAddress
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.plugin.requestlogging.database.RequestLoggingDatabase
import dev.mongocamp.server.plugin.requestlogging.listener.DatabaseRequestLoggingElement
import dev.mongocamp.server.plugin.requestlogging.listener.RequestLoggingActor
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.UUID
import org.apache.pekko.actor.ActorRef
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.PoisonPill
import org.apache.pekko.actor.Props
import org.joda.time.{ Duration => JodaDuration }
import org.slf4j.LoggerFactory
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.jdk.CollectionConverters._

class RequestLoggingActorSuite extends MongoCampBaseServerSuite {

  // every write is handed to the test, which decides when and how it ends
  private case class Write(ids: List[String], result: Promise[Any]) {
    def succeed(): Unit                                                              = result.success(())
    def fail(error: Throwable = new IllegalStateException("database is gone")): Unit = result.failure(error)
  }

  private class Database {
    private val writes = new LinkedBlockingQueue[Write]()

    def insert(batch: Vector[DatabaseRequestLoggingElement]): Future[Any] = {
      val write = Write(batch.map(_.requestId).toList, Promise[Any]())
      writes.put(write)
      write.result.future
    }

    def next(): Write = Option(writes.poll(15, TimeUnit.SECONDS)).getOrElse(fail("no write"))
  }

  private def event(id: String, comment: String = ""): HttpRequestCompletedEvent =
    HttpRequestCompletedEvent(id, "GET", "method", "/uri", "127.0.0.1", "user", JodaDuration.millis(1), 200, "controller", "controllerMethod", comment)

  private def withActor[T](props: Props)(test: (ActorSystem, ActorRef) => T): T = {
    val system = ActorSystem(s"request-log-${UUID.randomUUID()}")
    try test(system, system.actorOf(props))
    finally Await.ready(system.terminate(), 15.seconds): Unit
  }

  private def withLimits[T](database: Database, batch: Int = 100, max: Int = 100)(test: ActorRef => T): T =
    withActor(Props(new RequestLoggingActor {
      override protected def batchSize: Int                                                      = batch
      override protected def maxEntries: Int                                                     = max
      override protected def insert(entries: Vector[DatabaseRequestLoggingElement]): Future[Any] = database.insert(entries)
    }))(
      (_, actor) => test(actor)
    )

  private def logged[T](test: (() => List[String]) => T): T = {
    val logger   = LoggerFactory.getLogger("dev.mongocamp.server.plugin").asInstanceOf[Logger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    logger.addAppender(appender)
    try
      test(
        () => appender.list.asScala.toList.map(_.getFormattedMessage)
      )
    finally logger.detachAppender(appender): Unit
  }

  test("after an outage the same entries are written once and in the same order") {
    val database = new Database
    withLimits(database) {
      actor =>
        actor ! event("1")
        val failed = database.next()
        assertEquals(failed.ids, List("1"))
        actor ! event("2")
        actor ! event("3")
        failed.fail()
        val again = database.next()
        assertEquals(again.ids, List("1", "2", "3"))
        again.succeed()
        actor ! event("4")
        assertEquals(database.next().ids, List("4"))
    }
  }

  test("above the limit the oldest entries are kept and the others are counted") {
    val database = new Database
    logged {
      messages =>
        withLimits(database, batch = 2, max = 3) {
          actor =>
            actor ! event("1")
            actor ! event("2")
            val failed = database.next()
            assertEquals(failed.ids, List("1", "2"))
            // three more are held, two do not fit
            (3 to 7).foreach(
              i => actor ! event(i.toString)
            )
            failed.fail()
            val again = database.next()
            assertEquals(again.ids, List("1", "2"))
            // two while the write was running, and the two newest that were held when it failed
            assert(messages().exists(_.startsWith("4 requests are not in the request log")), messages())
            again.succeed()
            val rest = database.next()
            assertEquals(rest.ids, List("3"))
            rest.succeed()
            actor ! event("8")
            assertEquals(database.next().ids, List("8"))
        }
    }
  }

  test("entries refused by the database are not written again") {
    val database = new Database
    withLimits(database) {
      actor =>
        actor ! event("1")
        val refused = database.next()
        actor ! event("2")
        refused.fail(new MongoBulkWriteException(BulkWriteResult.unacknowledged(), java.util.List.of(), null, new ServerAddress(), java.util.Set.of()))
        assertEquals(database.next().ids, List("2"))
    }
  }

  test("a stopped actor writes what it still holds") {
    val database = new Database
    val props = Props(new RequestLoggingActor {
      override protected def insert(entries: Vector[DatabaseRequestLoggingElement]): Future[Any] = {
        database.insert(entries)
        Future.unit
      }
    })
    withActor(props) {
      (system, actor) =>
        actor ! event("1")
        actor ! event("2")
        actor ! PoisonPill
        assertEquals(database.next().ids, List("1", "2"))
    }
  }

  test("an entry that can never be written is dropped, the others are written") {
    val prefix              = UUID.randomUUID().toString
    def written(id: String) = RequestLoggingDatabase.requestLoggingDao.find(Map("requestId" -> s"$prefix-$id")).resultList().size
    logged {
      messages =>
        withActor(Props(classOf[RequestLoggingActor])) {
          (_, actor) =>
            actor ! event(s"$prefix-before")
            // larger than a document of MongoDB may be
            actor ! event(s"$prefix-huge", "x" * (17 * 1024 * 1024))
            actor ! event(s"$prefix-after")
            val end = System.currentTimeMillis() + 15.seconds.toMillis
            while (written("after") == 0 && System.currentTimeMillis() < end)
              Thread.sleep(100)
            assertEquals((written("before"), written("huge"), written("after")), (1, 0, 1))
            assert(messages().exists(_.contains(s"$prefix-huge")), messages().map(_.take(200)))
        }
    }
  }

  private def stopDuringWrite(error: Throwable): (Database, () => Unit) = {
    val database = new Database
    val system   = ActorSystem(s"request-log-${UUID.randomUUID()}")
    val actor = system.actorOf(Props(new RequestLoggingActor {
      override protected def batchSize: Int                                                      = 2
      override protected def insert(entries: Vector[DatabaseRequestLoggingElement]): Future[Any] = database.insert(entries)
    }))
    List("1", "2", "3").foreach(actor ! event(_))
    val running = database.next()
    assertEquals(running.ids, List("1", "2"))
    actor ! PoisonPill
    // the actor waits for the running write in postStop
    Thread.sleep(300)
    running.fail(error)
    (database, () => Await.ready(system.terminate(), 15.seconds): Unit)
  }

  test("a write that fails while the actor stops is tried once more, before the later entries") {
    val (database, end) = stopDuringWrite(new IllegalStateException("database is gone"))
    val last            = database.next()
    last.succeed()
    end()
    assertEquals(last.ids, List("1", "2", "3"))
  }

  test("entries that the database refused are not tried again while the actor stops") {
    val refused = new MongoBulkWriteException(BulkWriteResult.unacknowledged(), java.util.List.of(), null, new ServerAddress(), java.util.Set.of[String]())
    val (database, end) = stopDuringWrite(refused)
    val last            = database.next()
    last.succeed()
    end()
    assertEquals(last.ids, List("3"))
  }
}
