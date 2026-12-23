package dev.mongocamp.server.auth

import com.github.blemale.scaffeine.Scaffeine
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Mac
import org.bouncycastle.crypto.generators.SCrypt
import scala.concurrent.duration.DurationInt
import scala.util.Try

/** The stored form of passwords and api keys, the same as in the nuxt server, so that both can use one database.
  *
  * A password is stored as `scrypt$<N>$<r>$<p>$<salt>$<hash>` (base64). A value without the prefix is the SHA-256 (hex, no salt) of an older version: it is
  * accepted and replaced at the next login. An api key is a long random value, its SHA-256 is enough and can be looked up.
  */
object SecretHash {

  private val Prefix          = "scrypt"
  private val Cost            = 16384
  private val BlockSize       = 8
  private val Parallelization = 1
  private val KeyLength       = 32
  private val SaltLength      = 16
  // a stored value must not make the server allocate any amount of memory (128 * N * r bytes)
  private val MaxMemory = 256L * 1024 * 1024

  private val random = new SecureRandom()

  // Basic auth sends the password with every request and scrypt is slow on purpose. The key contains the stored hash, so a new password counts at once, and it is
  // made with a random key of this process, so the cache holds nothing that helps to guess a password.
  private val verified    = Scaffeine().expireAfterWrite(1.minute).maximumSize(10000).build[String, Boolean]()
  private val verifiedKey = new SecretKeySpec(randomBytes(32), "HmacSHA256")

  private lazy val dummyHash = hashPassword(Base64.getEncoder.encodeToString(randomBytes(SaltLength)))

  def sha256(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)).map("%02x".format(_)).mkString

  def hashPassword(password: String): String = {
    val salt = randomBytes(SaltLength)
    val key  = SCrypt.generate(password.getBytes(UTF_8), salt, Cost, BlockSize, Parallelization, KeyLength)
    List(Prefix, Cost, BlockSize, Parallelization, Base64.getEncoder.encodeToString(salt), Base64.getEncoder.encodeToString(key)).mkString("$")
  }

  /** Whether the password fits the stored hash. A stored value that cannot be read never fits. */
  def verifyPassword(password: String, stored: String): Boolean = {
    if (isScrypt(stored)) {
      val cacheKey = verifiedCacheKey(password, stored)
      verified.getIfPresent(cacheKey).isDefined || {
        val valid = verifyScrypt(password, stored)
        if (valid) verified.put(cacheKey, true)
        valid
      }
    }
    else {
      val valid = MessageDigest.isEqual(sha256(password).getBytes(UTF_8), stored.toLowerCase.getBytes(UTF_8))
      // the answer must not be faster than the one for a user with a new hash
      if (!valid) verifyNothing(password)
      valid
    }
  }

  /** The work of a check without a user, so that the answer time does not tell whether the user exists. */
  def verifyNothing(password: String): Unit = verifyScrypt(password, dummyHash)

  /** Whether a hash that fits should be replaced by a new one. */
  def needsUpgrade(stored: String): Boolean = !isScrypt(stored) || stored.split('$').lift(1).flatMap(_.toIntOption).exists(_ < Cost)

  private def isScrypt(stored: String): Boolean = stored.startsWith(s"$Prefix$$")

  private def verifyScrypt(password: String, stored: String): Boolean = stored.split('$') match {
    case Array(_, cost, blockSize, parallelization, salt, key) if salt.nonEmpty && key.nonEmpty =>
      Try {
        val (n, r, p) = (cost.toInt, blockSize.toInt, parallelization.toInt)
        require(n > 0 && r > 0 && p > 0 && p <= 16 && 128L * n * r <= MaxMemory)
        val expected = Base64.getDecoder.decode(key)
        MessageDigest.isEqual(SCrypt.generate(password.getBytes(UTF_8), Base64.getDecoder.decode(salt), n, r, p, expected.length), expected)
      }.getOrElse(false)
    case _ => false
  }

  private def verifiedCacheKey(password: String, stored: String): String = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(verifiedKey)
    // a stored hash contains no line break
    Base64.getEncoder.encodeToString(mac.doFinal(s"$stored\n$password".getBytes(UTF_8)))
  }

  private def randomBytes(length: Int): Array[Byte] = {
    val bytes = new Array[Byte](length)
    random.nextBytes(bytes)
    bytes
  }
}
