package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.LoginAttempts
import dev.mongocamp.server.auth.LoginLimit
import dev.mongocamp.server.auth.MongoLoginCounter
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Try

// two objects with their own counter stand for two instances of the server with RATE_LIMIT_STORE=mongo
class LoginAttemptsSuite extends MongoCampBaseServerSuite {

  implicit private val ec: ExecutionContext = ExecutionContext.fromExecutor(Executors.newVirtualThreadPerTaskExecutor())

  private val limit = LoginLimit(10, 60000L)
  // the start of a window in the future, so that the TTL index does not remove the documents of the test
  private val now = (System.currentTimeMillis() / limit.windowMillis + 60) * limit.windowMillis

  private val first = new LoginAttempts(
    new MongoLoginCounter(
      () => now
    )
  )
  private val second = new LoginAttempts(
    new MongoLoginCounter(
      () => now
    )
  )

  private def newKey = s"login:test-${UUID.randomUUID()}:127.0.0.1"

  private def wrongPassword: Int = throw MongoCampException.userOrPasswordException

  private def code(result: => Int): Int = Try(result).recover {
    case e: MongoCampException => e.statusCode.code
  }.get

  private def counts(codes: Seq[Future[Int]]): Map[Int, Int] = Await
    .result(Future.sequence(codes), 60.seconds)
    .groupMapReduce(identity)(
      _ => 1
    )(_ + _)

  test("two instances together do not answer more wrong passwords than the limit") {
    val key = newKey
    // the first attempts of both instances are checked at the same time, all of them saw a count of 0
    val barrier = new CyclicBarrier(2 * limit.count)
    val codes = (1 to 2 * limit.count).map(
      i =>
        Future(code((if (i % 2 == 0) first else second).run(Some(key -> limit), Nil) {
          barrier.await()
          wrongPassword
        }))
    )
    assertEquals(counts(codes), Map(401 -> 10, 429 -> 10))
  }

  test("the right password is not told when the limit was reached during its check") {
    val key = newKey
    val result = code(first.run(Some(key -> limit), Nil) {
      (1 to limit.count).foreach(
        _ => assertEquals(code(second.run(Some(key -> limit), Nil)(wrongPassword)), 401)
      )
      200
    })
    assertEquals(result, 429)
    // it did not reset the count either
    assertEquals(code(second.run(Some(key -> limit), Nil)(200)), 429)
  }

  test("right passwords at the same time are not refused") {
    val key = newKey
    assertEquals(
      counts(
        (1 to 60).map(
          i => Future(code((if (i % 2 == 0) first else second).run(Some(key -> limit), Nil)(200)))
        )
      ),
      Map(200 -> 60)
    )
  }

  // other suites count the collections of the database
  override def afterAll(): Unit = {
    MongoDatabase.databaseProvider.collection(MongoDatabase.CollectionNameRateLimits).drop().result()
    super.afterAll()
  }
}
