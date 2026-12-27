package dev.mongocamp.server.tests

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.GridFsFileAdapter
import dev.mongocamp.server.interceptor.RequestLogging
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.FileLinkService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import java.nio.charset.StandardCharsets.UTF_8
import java.time.Instant
import java.util.Base64
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class FileLinkSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val Bucket      = "file-links"
  private val OtherBucket = "file-links-other"

  private case class Answer(status: Int, body: String, headers: Map[String, String]) {
    lazy val json: Json             = parse(body).getOrElse(Json.Null)
    def text(field: String): String = json.hcursor.get[String](field).getOrElse(fail(s"$field is missing in $body"))
    def errorCode: Option[String]   = headers.get("x-error-code")
  }

  private lazy val fileId = store(Bucket, "content of the file")

  private def store(bucket: String, content: String): String = {
    val file = File.newTemporaryFile().write(content)
    try new GridFsFileAdapter().storeFile(bucket, "link.txt", file, Map()).insertedIds.head
    finally file.delete()
  }

  private def send(method: Method, path: String, body: Option[String] = None, login: Boolean = true, headers: Map[String, String] = Map()): Answer = {
    val request  = basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).headers(headers)
    val withUser = if (login) request.header("Authorization", s"Bearer $adminBearerToken") else request
    val withBody = body
      .map(
        text => withUser.body(text).contentType("application/json")
      )
      .getOrElse(withUser)
    val response = TestAdditions.backend.send(withBody.response(asStringAlways))
    Answer(
      response.code.code,
      response.body,
      response.headers
        .map(
          h => h.name.toLowerCase -> h.value
        )
        .toMap
    )
  }

  private def linkOf(bucket: String, id: String, body: Option[String] = None): Answer =
    send(Method.POST, s"/mongodb/buckets/$bucket/files/$id/link", body)

  private def open(url: String, headers: (String, String)*): Answer = send(Method.GET, url, login = false, headers = headers.toMap)

  override def afterAll(): Unit = {
    for {
      bucket <- List(Bucket, OtherBucket)
      name   <- List("files", "chunks")
    } MongoDatabase.databaseProvider.dao(s"$bucket.$name").drop().result()
    // the salts, other suites count the collections
    MongoDatabase.databaseProvider.dao(MongoDatabase.CollectionNameFileLinks).drop().result()
    super.afterAll()
  }

  test("a link downloads the file without a login") {
    val link = linkOf(Bucket, fileId)
    assertEquals(link.status, 200, link.body)
    assertEquals(link.text("url"), s"/files/signed/${link.text("token")}")
    val seconds = Instant.parse(link.text("expiresAt")).getEpochSecond - Instant.now().getEpochSecond
    assert(seconds > 3500 && seconds <= 3600, s"$seconds seconds")

    val answer = open(link.text("url"))
    assertEquals((answer.status, answer.body), (200, "content of the file"))
    assertEquals(answer.headers.get("cache-control"), Some("private, max-age=0"))
    assertEquals(answer.headers.get("referrer-policy"), Some("no-referrer"))
    assert(answer.headers.get("content-security-policy").exists(_.contains("sandbox")), answer.headers.toString)
    assertEquals(open(link.text("url"), "Range" -> "bytes=0-6").body, "content")
  }

  test("the time of a link is a number of seconds or a duration") {
    def secondsOf(body: String): Long = {
      val link = linkOf(Bucket, fileId, Some(body))
      assertEquals(link.status, 200, s"$body: ${link.body}")
      Instant.parse(link.text("expiresAt")).getEpochSecond - Instant.now().getEpochSecond
    }
    List("""{"expiresIn":600}""" -> 600, """{"expiresIn":"600"}""" -> 600, """{"expiresIn":"2h"}""" -> 7200, """{"expiresIn":"7d"}""" -> 604800, "{}" -> 3600)
      .foreach {
        case (body, expected) =>
          val seconds = secondsOf(body)
          assert(seconds > expected - 60 && seconds <= expected, s"$body: $seconds")
      }
    List("0", "-5", "\"0s\"", "\"8d\"", "604801", "\"Inf\"", "\"soon\"", "true", "1e400", "\"99999999999999999999\"", "0.5").foreach {
      value =>
        val link = linkOf(Bucket, fileId, Some(s"""{"expiresIn":$value}"""))
        assertEquals(link.status, 400, s"$value: ${link.body}")
    }
  }

  test("a link needs the read right and an existing file") {
    assertEquals(send(Method.POST, s"/mongodb/buckets/$Bucket/files/$fileId/link", login = false).status, 401)
    val asUser = Map("Authorization" -> s"Bearer $testUserBearerToken")
    assertEquals(send(Method.POST, s"/mongodb/buckets/$Bucket/files/$fileId/link", login = false, headers = asUser).status, 403)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/links", login = false, headers = asUser).status, 403)
    assertEquals(linkOf(Bucket, "6ad7f0000000000000000000").status, 404)
    assertEquals(linkOf(Bucket, "no-id").status, 400)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/links", login = false).status, 401)
  }

  test("a changed link is refused") {
    val token                  = linkOf(Bucket, fileId).text("token")
    val Array(payload, signed) = token.split('.')
    val otherFile              = store(Bucket, "secret")
    def encoded(text: String)  = Base64.getUrlEncoder.withoutPadding().encodeToString(text.getBytes(UTF_8))
    val decoded                = new String(Base64.getUrlDecoder.decode(payload), UTF_8)
    val changedSignature       = (if (signed.head == 'A') "B" else "A") + signed.tail
    List(
      s"${encoded(decoded.replace(fileId, otherFile))}.$signed",
      s"${encoded(decoded.replaceAll("\"exp\":\\d+", "\"exp\":99999999999"))}.$signed",
      s"${encoded(decoded.replace(Bucket, OtherBucket))}.$signed",
      s"$payload.$changedSignature",
      s"$payload.${signed.dropRight(1)}",
      s"$payload.",
      payload,
      s"$token.x",
      "x",
      s"${encoded("[1]")}.$signed",
      "%C3%A4.%C3%A4"
    ).foreach {
      changed =>
        val answer = open(s"/files/signed/$changed")
        assertEquals((answer.status, answer.errorCode), (403, Some("4034")), changed)
    }
  }

  test("a link ends after its time") {
    val link = linkOf(Bucket, fileId, Some("""{"expiresIn":1}"""))
    Thread.sleep(2100)
    val answer = open(link.text("url"))
    assertEquals((answer.status, answer.errorCode), (410, Some("4101")))
  }

  test("a link of a deleted file finds nothing") {
    val id   = store(Bucket, "gone")
    val link = linkOf(Bucket, id)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/files/$id").status, 200)
    assertEquals(open(link.text("url")).status, 404)
  }

  test("all links of a bucket are revoked at once") {
    val other     = linkOf(OtherBucket, store(OtherBucket, "other"))
    val link      = linkOf(Bucket, fileId)
    val qualified = linkOf(s"${MongoDatabase.databaseProvider.DefaultDatabaseName}:$Bucket", fileId)
    assertEquals(open(qualified.text("url")).status, 200)
    val revoked = send(Method.DELETE, s"/mongodb/buckets/$Bucket/links")
    assertEquals((revoked.status, revoked.json.hcursor.get[Boolean]("value").toOption), (200, Some(true)))
    assertEquals(open(link.text("url")).status, 403)
    assertEquals(open(qualified.text("url")).status, 403)
    assertEquals(open(other.text("url")).status, 200)
    assertEquals(open(linkOf(Bucket, fileId).text("url")).status, 200)
  }

  test("the key of the links is not the text of the reference configuration") {
    assertNotEquals(ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthSecret), "secret_key")
  }

  test("the log does not contain the token of a link") {
    assertEquals(RequestLogging.withoutValues(Uri.unsafeParse("http://host/files/signed/abc.def")), "http://host/files/signed/***")
    assertEquals(RequestLogging.withoutValues(Uri.unsafeParse("http://host/proxy/files/signed/abc.def/")), "http://host/proxy/files/signed/***")
  }

  test("a bucket with the same name in another database has its own links") {
    def token(bucket: String) = FileLinkService.create(bucket, fileId, None).token
    val here                  = token(Bucket)
    val there                 = token(s"geodata:$Bucket")
    assertEquals(FileLinkService.verify(here).bucket, Bucket)
    FileLinkService.revokeAll(s"geodata:$Bucket")
    assertEquals(FileLinkService.verify(here).bucket, Bucket)
    intercept[MongoCampException](FileLinkService.verify(there))
  }

}
