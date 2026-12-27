package dev.mongocamp.server.auth

import dev.mongocamp.server.exception.MongoCampException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Try

// the limits with the counter in the memory, without a server and a database
class LoginAttemptsMemorySuite extends munit.FunSuite {

  private val window = 60000L
  private val key    = "login:user:address"
  private var now    = window * 1000

  private def counter(maxKeys: Int = 100) = new LoginCounter(() => now, maxKeys)

  private def wrongPassword: Int = throw MongoCampException.userOrPasswordException
  private def code(result: => Int): Int = Try(result).recover {
    case e: MongoCampException => e.statusCode.code
  }.get
  private def own(count: Int) = Some(key -> LoginLimit(count, window))
  private def times(n: Int)(call: => Int) = (1 to n)
    .map(
      _ => code(call)
    )
    .toList

  test("at the limit the password is not checked any more") {
    val attempts = new LoginAttempts(counter())
    assertEquals(times(3)(attempts.run(own(3), Nil)(wrongPassword)), List(401, 401, 401))
    val checks = new AtomicInteger()
    assertEquals(code(attempts.run(own(3), Nil)(checks.incrementAndGet())), 429)
    assertEquals(checks.get(), 0)
  }

  test("a right password before the limit resets the count") {
    val attempts = new LoginAttempts(counter())
    (1 to 3).foreach {
      _ =>
        assertEquals(times(2)(attempts.run(own(3), Nil)(wrongPassword)), List(401, 401))
        assertEquals(code(attempts.run(own(3), Nil)(200)), 200)
    }
  }

  test("a limit that is lowered below the count refuses") {
    val attempts = new LoginAttempts(counter())
    times(5)(attempts.run(own(10), Nil)(wrongPassword))
    assertEquals(code(attempts.run(own(3), Nil)(fail("the password was checked"))), 429)
    val wide = List("wide" -> LoginLimit(10, window))
    times(5)(attempts.run(None, wide)(wrongPassword))
    assertEquals(code(attempts.run(None, List("wide" -> LoginLimit(3, window)))(200)), 429)
  }

  // every check of a password costs memory and time of the processor
  test("no more passwords are checked at the same time than attempts are left") {
    implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(Executors.newVirtualThreadPerTaskExecutor())
    val attempts                      = new LoginAttempts(counter())
    val running                       = new AtomicInteger()
    val most                          = new AtomicInteger()
    val checks                        = new AtomicInteger()
    val codes = Future.traverse((1 to 40).toList)(
      _ =>
        Future(code(attempts.run(own(5), Nil) {
          checks.incrementAndGet()
          most.accumulateAndGet(running.incrementAndGet(), math.max(_, _))
          Thread.sleep(20)
          running.decrementAndGet()
          wrongPassword
        }))
    )
    assertEquals(
      Await
        .result(codes, 20.seconds)
        .groupMapReduce(identity)(
          _ => 1
        )(_ + _),
      Map(401 -> 5, 429 -> 35)
    )
    assertEquals(checks.get(), 5)
    assertEquals(most.get(), 5, "the attempts that are left run at the same time")
  }

  test("nothing stays of the attempts that are done") {
    val running = new RunningAttempts()
    assertEquals(
      running.withAttempt(key, 3, 0) {
        _ =>
          assertEquals(running.size, 1)
          val inner = running.withAttempt(key, 3, 0)(
            _ => running.size
          )
          // the outer attempt still runs, its count must stay
          assertEquals(running.size, 1)
          inner
      },
      1
    )
    assertEquals(running.size, 0)
    intercept[MongoCampException](
      running.withAttempt(key, 3, 0)(
        _ => wrongPassword
      )
    )
    assertEquals(running.size, 0)
  }

  test("keys are only pushed out above the maximum") {
    val c = counter(maxKeys = 10)
    (1 to 10).foreach(
      i => c.add(s"key-$i", window)
    )
    assertEquals(c.size, 10)
    c.add("key-11", window)
    assertEquals(c.size, 9)
  }

  test("a key of the previous window is not expired, an older one is pushed out first") {
    val c = counter(maxKeys = 10)
    (1 to 9).foreach(
      _ => c.add("old", window)
    )
    now += window
    (1 to 5).foreach(
      _ => c.add("previous", window)
    )
    now += window
    (1 to 20).foreach(
      i => c.add(s"made-up-$i", window)
    )
    assertEquals(c.count("previous", window), 5.0)
    assertEquals(c.count("old", window), 0.0)
  }

  test("the text of a client has no line breaks in the log and is not longer than 100 characters") {
    assertEquals(LoginLimiter.forLog("a\nb\r\u2028c"), "a?b??c")
    assertEquals(LoginLimiter.forLog("x" * 5000).length, 100)
  }

  // starts an attempt that runs until `release`, the returned latch opens when it got its turn
  private def startAttempt(running: RunningAttempts, limit: Int, failures: AtomicInteger, release: CountDownLatch) = {
    val entered = new CountDownLatch(1)
    Thread.ofVirtual().start {
      () =>
        running.withAttempt(key, limit, failures.get().toDouble) {
          _ =>
            entered.countDown()
            release.await()
        }
    }
    entered
  }

  test("an attempt at the limit does not wait for the running ones") {
    val running  = new RunningAttempts()
    val failures = new AtomicInteger()
    val release  = new CountDownLatch(1)
    try {
      assert(startAttempt(running, 2, failures, release).await(5, TimeUnit.SECONDS))
      failures.set(2)
      // it starts at once, to be refused with the known failures
      assert(startAttempt(running, 2, failures, release).await(5, TimeUnit.SECONDS))
    }
    finally release.countDown()
  }

  test("an attempt waits if failures from elsewhere leave less than are running") {
    val running  = new RunningAttempts()
    val failures = new AtomicInteger()
    val release  = new CountDownLatch(1)
    try {
      assert(startAttempt(running, 3, failures, release).await(5, TimeUnit.SECONDS))
      assert(startAttempt(running, 3, failures, release).await(5, TimeUnit.SECONDS))
      // one attempt is left, two are running
      failures.set(2)
      val third = startAttempt(running, 3, failures, release)
      assert(!third.await(300, TimeUnit.MILLISECONDS))
      release.countDown()
      assert(third.await(5, TimeUnit.SECONDS))
    }
    finally release.countDown()
  }

  test("a success without earlier failures keeps the failures that arrive during the check") {
    val c        = counter()
    val attempts = new LoginAttempts(c)
    assertEquals(
      code(attempts.run(own(3), Nil) {
        c.add(key, window)
        200
      }),
      200
    )
    assertEquals(c.count(key, window), 1.0)
  }
}
