package dev.mongocamp.server.auth

import dev.mongocamp.server.exception.MongoCampException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.Base64
import org.bouncycastle.crypto.generators.SCrypt
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Failure
import scala.util.Success
import scala.util.Try

class SecretHashSuite extends munit.FunSuite {

  private val password = "password-1"
  private val salt     = "0123456789abcdef".getBytes(UTF_8)

  private def base64(bytes: Array[Byte]): String = Base64.getEncoder.encodeToString(bytes)

  private def stored(cost: Int, blockSize: Int, parallelization: Int): String = {
    val key = SCrypt.generate(password.getBytes(UTF_8), salt, cost, blockSize, parallelization, 32)
    s"scrypt$$$cost$$$blockSize$$$parallelization$$${base64(salt)}$$${base64(key)}"
  }

  test("only the right password fits") {
    val hash = SecretHash.hashPassword(password)
    assert(SecretHash.verifyPassword(password, hash))
    assert(!SecretHash.verifyPassword("password-2", hash))
    // the answer from the memory of the verified passwords
    assert(SecretHash.verifyPassword(password, hash))
    assert(!SecretHash.verifyPassword("password-2", hash))
  }

  test("a hash with other parameters fits up to a parallelization of 16") {
    assert(SecretHash.verifyPassword(password, stored(1024, 8, 1)))
    assert(SecretHash.verifyPassword(password, stored(1024, 8, 16)))
    // the stored value must not choose how long the server calculates
    assert(!SecretHash.verifyPassword(password, stored(1024, 8, 17)))
  }

  test("a stored value that cannot be read never fits") {
    val Array(_, cost, blockSize, parallelization, storedSalt, key) = stored(1024, 8, 1).split('$'): @unchecked
    val prefix                                                      = s"scrypt$$$cost$$$blockSize$$$parallelization"
    List(
      s"$prefix$$$$$key",
      s"$prefix$$$storedSalt$$",
      s"$prefix$$$storedSalt",
      s"scrypt$$x$$8$$1$$$storedSalt$$$key",
      s"scrypt$$0$$8$$1$$$storedSalt$$$key",
      s"scrypt$$1024$$0$$1$$$storedSalt$$$key",
      s"scrypt$$1024$$8$$0$$$storedSalt$$$key",
      // 1 TB of memory
      s"scrypt$$1073741824$$8$$1$$$storedSalt$$$key",
      ""
    ).foreach(
      value => assert(!SecretHash.verifyPassword(password, value), value)
    )
  }

  test("weaker hashes are replaced") {
    def upgrade(cost: Int, parallelization: Int) = SecretHash.needsUpgrade(s"scrypt$$$cost$$8$$$parallelization$$salt$$key")
    assert(!SecretHash.needsUpgrade(SecretHash.hashPassword(password)))
    assert(SecretHash.needsUpgrade(SecretHash.sha256(password)))
    assert(upgrade(8192, 5))
    assert(upgrade(8192, 10))
    assert(upgrade(16384, 4))
    assert(!upgrade(16384, 5))
    assert(!upgrade(16384, 6))
    // a higher cost with a lower parallelization is as strong
    assert(!upgrade(32768, 3))
  }

  test("a stored value without a salt never fits") {
    val key = SCrypt.generate(password.getBytes(UTF_8), Array.emptyByteArray, 1024, 8, 1, 32)
    assert(!SecretHash.verifyPassword(password, s"scrypt$$1024$$8$$1$$$$${base64(key)}"))
  }

  test("a hash that needs exactly the maximum of memory fits") {
    // 128 * 2^18 * 8 bytes = 256 MB
    assert(SecretHash.verifyPassword(password, stored(262144, 8, 1)))
  }

  test("too many calculations at the same time are refused, not queued without end") {
    // a current hash: for an older one the calculation that only hides the answer time can be the refused one
    val hash = SecretHash.hashPassword(password)
    // more than can calculate and wait (200), but only a few more: other suites must not be refused for long
    val threads                       = Runtime.getRuntime.availableProcessors() + 250
    val pool                          = Executors.newFixedThreadPool(threads)
    implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(pool)
    try {
      val start = new CountDownLatch(1)
      val checks = (1 to threads).toList.map(
        i =>
          Future {
            start.await()
            Try(SecretHash.verifyPassword(s"wrong-$i", hash))
          }
      )
      start.countDown()
      val results = Await.result(Future.sequence(checks), 60.seconds)
      val refused = results.collect {
        case Failure(e: MongoCampException) => e.statusCode.code
      }
      assertEquals(refused.distinct, List(503))
      assertEquals(
        results.collect {
          case Success(fits) => fits
        }.distinct,
        List(false)
      )
      // a check that was refused has no result, it must not be remembered as one
      results.zipWithIndex
        .collect {
          case (Failure(_), index) => index + 1
        }
        .take(3)
        .foreach(
          i => assert(!SecretHash.verifyPassword(s"wrong-$i", hash), s"wrong-$i")
        )
    }
    finally pool.shutdown()
  }

  test("requests with the same password at the same time share one calculation") {
    val hash = SecretHash.hashPassword(password)
    // more than may wait for a calculation, so that some would be refused if each one calculated
    val threads                       = Runtime.getRuntime.availableProcessors() + 250
    val pool                          = Executors.newFixedThreadPool(threads)
    implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(pool)
    try {
      val start = new CountDownLatch(1)
      val checks = (1 to threads).toList.map(
        _ =>
          Future {
            start.await()
            Try(SecretHash.verifyPassword(password, hash))
          }
      )
      start.countDown()
      assertEquals(Await.result(Future.sequence(checks), 60.seconds).distinct, List(Success(true)))
    }
    finally pool.shutdown()
  }

  // the best of some runs: a busy computer only makes them slower
  private def fastestMillis(runs: Int)(action: Int => Any): Double = (1 to runs).map {
    run =>
      val start = System.nanoTime()
      action(run)
      (System.nanoTime() - start) / 1e6
  }.min

  test("a wrong password takes as long for an older hash as for a user that does not exist, the right one is not delayed") {
    SecretHash.verifyNothing(password)
    val nothing = fastestMillis(3)(
      _ => SecretHash.verifyNothing(password)
    )
    // the calculation of the weak hash itself takes less than a tenth
    List("sha256" -> SecretHash.sha256(password), "weak scrypt" -> stored(1024, 8, 1)).foreach {
      (name, hash) =>
        val wrong = fastestMillis(3)(
          run => assert(!SecretHash.verifyPassword(s"wrong-$run", hash))
        )
        assert(wrong > nothing * 0.5, s"$name: $wrong ms for a wrong password, $nothing ms without a user")
        val right = fastestMillis(3)(
          _ => assert(SecretHash.verifyPassword(password, hash))
        )
        assert(right < nothing * 0.5, s"$name: $right ms for the right password, $nothing ms without a user")
    }
  }

  test("the right password is only calculated once, a wrong one every time") {
    val hash = SecretHash.hashPassword(password)
    assert(SecretHash.verifyPassword(password, hash))
    val nothing = fastestMillis(3)(
      _ => SecretHash.verifyNothing(password)
    )
    val right = fastestMillis(3)(
      _ => assert(SecretHash.verifyPassword(password, hash))
    )
    val wrong = fastestMillis(3)(
      _ => assert(!SecretHash.verifyPassword("wrong", hash))
    )
    assert(right < nothing * 0.5, s"$right ms, $nothing ms for a calculation")
    assert(wrong > nothing * 0.5, s"$wrong ms, $nothing ms for a calculation")
  }
}
