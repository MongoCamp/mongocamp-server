package dev.mongocamp.server.event

import dev.mongocamp.server.service.ReflectionService
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import java.nio.charset.StandardCharsets.UTF_8
import java.security.SecureRandom
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import scala.util.Try

/** The events on their way to the other instances. They are encrypted with a key of the secret that the instances share (AUTH_SECRET in the database), and only
  * bytes that were made with this key are read as java objects: with others a sender could run code on the server.
  */
private[event] class EventCipher(secret: String) {

  private val key = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"))
    new SecretKeySpec(mac.doFinal("mongocamp-cluster-events".getBytes(UTF_8)), "AES")
  }

  def encrypt(event: Event): Array[Byte] = {
    val buffer = new ByteArrayOutputStream()
    val output = new ObjectOutputStream(buffer)
    output.writeObject(event)
    output.close()
    val nonce = new Array[Byte](EventCipher.NonceLength)
    EventCipher.random.nextBytes(nonce)
    nonce ++ cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(buffer.toByteArray)
  }

  /** Fails for bytes that were not made with the same secret. */
  def decrypt(bytes: Array[Byte]): Event = {
    val (nonce, content) = bytes.splitAt(EventCipher.NonceLength)
    val input = new ObjectInputStream(new ByteArrayInputStream(cipher(Cipher.DECRYPT_MODE, nonce).doFinal(content))) {
      // the classes of the plugins have their own class loader
      override def resolveClass(description: ObjectStreamClass): Class[?] =
        Try[Class[?]](super.resolveClass(description)).getOrElse(ReflectionService.getClassByName(description.getName))
    }
    input.readObject().asInstanceOf[Event]
  }

  private def cipher(mode: Int, nonce: Array[Byte]): Cipher = {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(mode, key, new GCMParameterSpec(128, nonce))
    cipher
  }
}

private object EventCipher {
  private val NonceLength = 12
  private val random      = new SecureRandom()
}
