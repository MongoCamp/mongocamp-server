package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.FileLink
import io.circe.parser.parse
import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.Base64
import java.util.Date
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Mac
import org.mongodb.scala.model.UpdateOptions
import scala.concurrent.duration.Duration
import scala.util.Try
import sttp.model.StatusCode

/** Links that download one file without a login until they expire. The token has the bucket, the file and the end, signed with a key that is made from
  * AUTH_SECRET only for this purpose. `nuxt-mongocamp-server` makes the same tokens. A new salt of a bucket ends all links of it.
  */
object FileLinkService {

  val Path = "/files/signed"

  case class SignedFile(bucket: String, fileId: String)

  private val DefaultSeconds = 3600L
  private val TokenFormat    = "([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+)".r

  private def salts = MongoDatabase.databaseProvider.collection(MongoDatabase.CollectionNameFileLinks)

  def create(bucket: String, fileId: String, expiresIn: Option[String]): FileLink = {
    val end     = System.currentTimeMillis() / 1000 + secondsOf(expiresIn)
    val content = Json.obj("b" -> Json.fromString(bucket), "id" -> Json.fromString(fileId), "exp" -> Json.fromLong(end)).noSpaces
    val payload = encode(content.getBytes(UTF_8))
    val token   = s"$payload.${encode(signature(payload, bucket))}"
    FileLink(token, s"$Path/$token", new Date(end * 1000))
  }

  /** The file of a valid token, 403 for a changed or revoked one and 410 for one that has expired. */
  def verify(token: String): SignedFile = {
    val (file, end) = (token match {
      case TokenFormat(payload, signed) =>
        for {
          content <- Try(new String(Base64.getUrlDecoder.decode(payload), UTF_8)).toOption
          cursor  <- parse(content).toOption.map(_.hcursor)
          bucket  <- cursor.get[String]("b").toOption
          fileId  <- cursor.get[String]("id").toOption
          end     <- cursor.get[Long]("exp").toOption
          sent    <- Try(Base64.getUrlDecoder.decode(signed)).toOption
          if MessageDigest.isEqual(sent, signature(payload, bucket))
        } yield (SignedFile(bucket, fileId), end)
      case _ => None
    }).getOrElse(throw MongoCampException.forbiddenException("the file link is not valid", ErrorCodes.invalidFileLink))
    // after the signature: only for a link that this server made
    if (end * 1000 < System.currentTimeMillis()) throw MongoCampException("the file link has expired", StatusCode.Gone, ErrorCodes.fileLinkExpired)
    file
  }

  def revokeAll(bucket: String): Unit =
    salts
      .updateOne(
        Map("_id"  -> saltId(bucket)),
        Map("$set" -> Map("salt" -> SecureRandomText.alphanumeric(32), "rotatedAt" -> new Date())),
        UpdateOptions().upsert(true)
      )
      .result()

  private def secondsOf(expiresIn: Option[String]): Long = {
    val max = ConfigurationService.getConfigValue[Duration](DefaultConfigurations.ConfigKeyFileLinkMaxDuration).toSeconds
    val seconds = expiresIn.map(_.trim) match {
      case None                                      => math.min(DefaultSeconds, max)
      case Some(text) if text.toLongOption.isDefined => text.toLong
      case Some(text) =>
        Try(Duration(text)).toOption
          .filter(_.isFinite)
          .map(_.toSeconds)
          .getOrElse(throw MongoCampException.badRequestException("expiresIn has to be a number of seconds or a duration like 1h"))
    }
    if (seconds < 1 || seconds > max) {
      throw MongoCampException.badRequestException(s"expiresIn has to be from 1 to $max seconds (${DefaultConfigurations.ConfigKeyFileLinkMaxDuration})")
    }
    seconds
  }

  private def signature(payload: String, bucket: String): Array[Byte] = {
    val secret = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthSecret)
    val key    = hmac(secret.getBytes(UTF_8), "mongocamp:file-links:v1")
    val salt   = salts.find(Map("_id" -> saltId(bucket))).resultOption().map(_.toBsonDocument.getString("salt").getValue).getOrElse("")
    hmac(key, s"$payload.$salt")
  }

  private def hmac(key: Array[Byte], text: String): Array[Byte] = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(key, "HmacSHA256"))
    mac.doFinal(text.getBytes(UTF_8))
  }

  /** A bucket of the default database has two names, with and without the database. */
  private def saltId(bucket: String): String = {
    val name            = CollectionNameService.parse(bucket)
    val defaultDatabase = MongoDatabase.databaseProvider.DefaultDatabaseName
    s"${name.database.filterNot(_.equalsIgnoreCase(defaultDatabase)).getOrElse(defaultDatabase)}:${name.name}"
  }

  private def encode(bytes: Array[Byte]): String = Base64.getUrlEncoder.withoutPadding().encodeToString(bytes)

}
