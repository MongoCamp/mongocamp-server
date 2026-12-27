package dev.mongocamp.server.auth

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import org.bouncycastle.crypto.generators.SCrypt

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
}
