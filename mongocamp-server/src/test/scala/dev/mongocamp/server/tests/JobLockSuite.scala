package dev.mongocamp.server.tests

import dev.mongocamp.server.jobs.MongoDbLockHandler
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.quartz.impl.jdbcjobstore.LockException
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Promise

class JobLockSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def newHandler(prefix: String = "jobLockSuite_"): MongoDbLockHandler = {
    val handler = new MongoDbLockHandler()
    handler.setTablePrefix(prefix)
    handler.setSchedName(s"suite-${System.nanoTime()}")
    handler
  }

  test("an interrupted thread gets no lock and stays interrupted") {
    val handler = newHandler()
    Thread.currentThread().interrupt()
    try {
      intercept[LockException](handler.obtainLock(null, "interrupted"))
      assert(Thread.currentThread().isInterrupted, "the interrupt is lost")
    }
    finally {
      Thread.interrupted()
      ()
    }
  }

  test("a lock that could not be obtained is free for the other threads") {
    // a collection name with a null character is refused
    val handler = newHandler("broken\u0000")
    intercept[LockException](handler.obtainLock(null, "failing"))
    handler.setTablePrefix("jobLockSuite_")
    val obtained = Promise[Boolean]()
    val other = new Thread(
      () => {
        obtained.success(handler.obtainLock(null, "failing"))
        handler.releaseLock("failing")
      }
    )
    other.setDaemon(true)
    other.start()
    try assert(Await.result(obtained.future, 20.seconds))
    finally other.interrupt()
  }
}
