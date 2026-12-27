package dev.mongocamp.server.plugin.s3

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import java.util.concurrent.Executors
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import software.amazon.awssdk.core.sync.RequestBody
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class S3FileSuite extends MongoCampBaseServerSuite {

  private val Bucket = "documents"
  private val Prefix = "files of/test/s3-test"
  private val Content = Array.tabulate[Byte](3000000)(
    i => (i * 31 + i / 1000).toByte
  )

  private case class Answer(status: Int, body: Array[Byte], headers: Map[String, String]) {
    lazy val text: String = new String(body, "UTF-8")
    lazy val json: Json   = parse(text).getOrElse(Json.Null)
  }

  override def beforeAll(): Unit = {
    S3TestStorage.client
    super.beforeAll()
  }

  override def afterEach(context: AfterEach): Unit =
    S3TestStorage.keys.foreach(
      key => S3TestStorage.client.deleteObject(_.bucket(S3TestStorage.Bucket).key(key))
    )

  private def send(method: Method, path: String, headers: Map[String, String] = Map(), login: Boolean = true): Answer =
    sendRequest(basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).headers(headers), login)

  private def sendRequest(request: Request[Either[String, String], Any], login: Boolean = true): Answer = {
    val withUser = if (login) request.header("Authorization", s"Bearer $adminBearerToken") else request
    val response = TestAdditions.backend.send(withUser.response(asByteArrayAlways))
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

  private def upload(bytes: Array[Byte], bucket: String = Bucket): String = {
    val file = File.newTemporaryFile().writeByteArray(bytes)
    try {
      val uri = Uri.unsafeParse(TestServer.serverBaseUrl + s"/mongodb/buckets/$bucket/files")
      val answer = sendRequest(
        basicRequest.put(uri).multipartBody(multipartFile("file", file.toJava).fileName("report.bin"), multipart("metaData", """{"a":1}"""))
      )
      assertEquals(answer.status, 200, answer.text)
      answer.json.hcursor.downField("insertedIds").downArray.as[String].getOrElse(fail(answer.text))
    }
    finally file.delete()
  }

  private def download(id: String, headers: (String, String)*): Answer = send(Method.GET, s"/mongodb/buckets/$Bucket/files/$id/file", headers.toMap)

  test("the content is in S3, the information in MongoDB") {
    val id = upload(Content)
    assertEquals(S3TestStorage.keys, List(s"$Prefix/$Bucket/$id"))
    assert(!MongoDatabase.databaseProvider.collectionNames().contains(s"$Bucket.chunks"))
    val information = send(Method.GET, s"/mongodb/buckets/$Bucket/files/$id").json.hcursor
    assertEquals(information.get[String]("filename").toOption, Some("report.bin"))
    assertEquals(information.get[Long]("length").toOption, Some(Content.length.toLong))
    assertEquals(information.downField("metadata").get[Int]("a").toOption, Some(1))
  }

  test("a download is the same file, a part has only the wanted bytes") {
    val id    = upload(Content)
    val whole = download(id)
    assertEquals((whole.status, whole.headers.get("content-length")), (200, Some(Content.length.toString)))
    assert(java.util.Arrays.equals(whole.body, Content))
    List((0, 0), (1000000, 2500000), (2999990, 2999999)).foreach {
      case (from, to) =>
        val part = download(id, "Range" -> s"bytes=$from-$to")
        assertEquals((part.status, part.headers.get("content-range")), (206, Some(s"bytes $from-$to/${Content.length}")))
        assert(java.util.Arrays.equals(part.body, Content.slice(from, to + 1)), s"$from-$to")
    }
    assertEquals(download(id, "If-None-Match" -> whole.headers("etag")).status, 304)
  }

  test("an empty file") {
    val answer = download(upload(Array()))
    assertEquals((answer.status, answer.body.length), (200, 0))
  }

  test("a signed link downloads from S3") {
    val id  = upload(Content)
    val url = send(Method.POST, s"/mongodb/buckets/$Bucket/files/$id/link").json.hcursor.get[String]("url").getOrElse(fail("no link"))
    val got = send(Method.GET, url, login = false)
    assertEquals(got.status, 200)
    assert(java.util.Arrays.equals(got.body, Content))
  }

  test("many downloads at the same time, also interrupted ones") {
    val id                                 = upload(Content)
    val pool                               = Executors.newFixedThreadPool(40)
    implicit val context: ExecutionContext = ExecutionContext.fromExecutor(pool)
    try {
      val interrupted = (1 to 40).map(
        _ =>
          Future {
            val connection = new java.net.URI(TestServer.serverBaseUrl + s"/mongodb/buckets/$Bucket/files/$id/file").toURL.openConnection()
            connection.setRequestProperty("Authorization", s"Bearer $adminBearerToken")
            val stream = connection.getInputStream
            stream.read()
            connection.asInstanceOf[java.net.HttpURLConnection].disconnect()
          }
      )
      Await.result(Future.sequence(interrupted), 60.seconds)
      val complete = (1 to 40).map(
        _ => Future(download(id))
      )
      Await
        .result(Future.sequence(complete), 60.seconds)
        .foreach(
          answer => assert(java.util.Arrays.equals(answer.body, Content))
        )
    }
    finally pool.shutdownNow()
  }

  test("a content that is not in S3 is a 404 and not a broken download") {
    val id = upload(Content)
    S3TestStorage.client.deleteObject(_.bucket(S3TestStorage.Bucket).key(s"$Prefix/$Bucket/$id"))
    val answer = download(id)
    assertEquals(answer.status, 404, answer.text)
    // it can be deleted, so that nothing stays of an upload that was interrupted
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/files/$id").status, 200)
    assertEquals(send(Method.GET, s"/mongodb/buckets/$Bucket/files/$id").status, 404)
  }

  test("a file that S3 could not delete stays and can be deleted later") {
    val id = upload(Content)
    assertEquals(FailingDeletes.during(send(Method.DELETE, s"/mongodb/buckets/$Bucket/files/$id")).status, 500)
    assertEquals(download(id).status, 200)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/files/$id").status, 200)
    assertEquals(S3TestStorage.keys, Nil)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/files/$id").status, 404)
  }

  test("a bucket that S3 could not clear or delete stays and can be deleted later") {
    val id = upload(Content)
    List(s"/mongodb/buckets/$Bucket/clear", s"/mongodb/buckets/$Bucket").foreach {
      path =>
        assertEquals(FailingDeletes.during(send(Method.DELETE, path)).status, 500, path)
        assertEquals(download(id).status, 200, path)
    }
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket").status, 200)
    assertEquals(S3TestStorage.keys, Nil)
    assertEquals(send(Method.GET, s"/mongodb/buckets/$Bucket").status, 404)
  }

  test("a deleted database has no files in S3") {
    val stay = upload(Array(1))
    val id   = upload(Content, "drop-db:documents")
    upload(Array(1), "drop-db:pictures")
    assertEquals(FailingDeletes.during(send(Method.DELETE, "/mongodb/databases/drop-db")).status, 500)
    assertEquals(send(Method.GET, s"/mongodb/buckets/drop-db:$Bucket/files/$id/file").status, 200)
    assertEquals(send(Method.DELETE, "/mongodb/databases/drop-db").status, 200)
    assertEquals(S3TestStorage.keys, List(s"$Prefix/$Bucket/$stay"))
  }

  test("a deleted file is deleted in S3") {
    val id   = upload(Content)
    val stay = upload(Array(1, 2))
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/files/$id").status, 200)
    assertEquals(S3TestStorage.keys, List(s"$Prefix/$Bucket/$stay"))
  }

  test("the size of a bucket") {
    send(Method.DELETE, s"/mongodb/buckets/$Bucket")
    upload(Content)
    upload(Array(1, 2))
    val size = send(Method.GET, s"/mongodb/buckets/$Bucket").json.hcursor.get[Double]("size").getOrElse(fail("no size"))
    assert(size > 3000002 && size < 3010000, size.toString)
  }

  test("only the files of the bucket are cleared or deleted, also more than one page of them") {
    val other = upload(Array(1), "documents-old")
    upload(Array(1))
    val pool                               = Executors.newFixedThreadPool(20)
    implicit val context: ExecutionContext = ExecutionContext.fromExecutor(pool)
    try {
      val many = (1 to 1100).map(
        n => Future(S3TestStorage.client.putObject(_.bucket(S3TestStorage.Bucket).key(s"$Prefix/$Bucket/$n"), RequestBody.fromString("x")))
      )
      Await.result(Future.sequence(many), 60.seconds)
    }
    finally pool.shutdownNow()
    assertEquals(S3TestStorage.keys.size, 1102)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/clear").status, 200)
    assertEquals(S3TestStorage.keys, List(s"$Prefix/documents-old/$other"))
    upload(Array(1))
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket").status, 200)
    assertEquals(S3TestStorage.keys, List(s"$Prefix/documents-old/$other"))
  }

  test("a bucket of another database has its own files") {
    val id = upload(Array(1), "other-db:documents")
    upload(Array(1))
    assertEquals(S3TestStorage.keys.count(_ == s"files of/test/other-db/$Bucket/$id"), 1)
    assertEquals(send(Method.DELETE, s"/mongodb/buckets/$Bucket/clear").status, 200)
    assertEquals(S3TestStorage.keys, List(s"files of/test/other-db/$Bucket/$id"))
  }

  test("the default database by its name is the same bucket") {
    val id = upload(Array(1), s"s3-test:$Bucket")
    assertEquals(download(id).status, 200)
  }

  test("without a prefix the key starts with the database, a deleted content is reported") {
    // the setting of the test storage is a system property, it wins over the database
    val before = System.setProperty(S3Plugin.ConfigKeyPrefix, "/")
    try {
      val adapter = new S3FileAdapter()
      val file    = File.newTemporaryFile().writeByteArray(Array[Byte](1))
      try assert(adapter.putFile(Bucket, "without-prefix", file))
      finally file.delete()
      assertEquals(S3TestStorage.keys, List(s"s3-test/$Bucket/without-prefix"))
      assert(adapter.deleteFile(Bucket, "without-prefix"))
      assertEquals(S3TestStorage.keys, Nil)
    }
    finally {
      System.setProperty(S3Plugin.ConfigKeyPrefix, before)
      ()
    }
  }
}
