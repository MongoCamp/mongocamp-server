package dev.mongocamp.server.tests

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.file.GridFsFileAdapter
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class FileDownloadSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val Bucket = "file-download"
  // three chunks of 255 KB and a part of a fourth one
  private val Content = Array.tabulate[Byte](800000)(
    i => (i * 31 + i / 1000).toByte
  )

  private case class Answer(status: Int, body: Array[Byte], headers: Map[String, String])

  private lazy val fileId  = store(Content)
  private lazy val emptyId = store(Array())

  private def store(bytes: Array[Byte]): String = {
    val file = File.newTemporaryFile().writeByteArray(bytes)
    try new GridFsFileAdapter().storeFile(Bucket, "download.bin", file, Map()).insertedIds.head
    finally file.delete()
  }

  private def download(headers: (String, String)*): Answer = downloadOf(fileId, headers: _*)

  private def downloadOf(id: String, headers: (String, String)*): Answer = {
    val uri      = Uri.unsafeParse(TestServer.serverBaseUrl + s"/mongodb/buckets/$Bucket/files/$id/file")
    val request  = basicRequest.method(Method.GET, uri).headers(headers.toMap + ("Authorization" -> s"Bearer $adminBearerToken"))
    val response = TestAdditions.backend.send(request.response(asByteArrayAlways))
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

  override def afterAll(): Unit = {
    List("files", "chunks").foreach(
      name => MongoDatabase.databaseProvider.dao(s"$Bucket.$name").drop().result()
    )
    super.afterAll()
  }

  private def checkPart(range: String, from: Int, to: Int): Unit = {
    val answer = download("Range" -> range)
    assertEquals(answer.status, 206, range)
    assertEquals(answer.headers.get("content-range"), Some(s"bytes $from-$to/${Content.length}"), range)
    assertEquals(answer.headers.get("content-length"), Some((to - from + 1).toString), range)
    assert(java.util.Arrays.equals(answer.body, Content.slice(from, to + 1)), s"other bytes for $range")
  }

  test("the whole file tells that parts are possible") {
    val answer = download()
    assertEquals(answer.status, 200)
    assert(java.util.Arrays.equals(answer.body, Content))
    assertEquals(answer.headers.get("accept-ranges"), Some("bytes"))
    assert(answer.headers.get("etag").exists(_.matches("\"[^\"]+\"")), answer.headers.toString)
    assertEquals(answer.headers.get("content-range"), None)
  }

  test("a part of a file") {
    val chunk = 255 * 1024
    checkPart("bytes=0-1", 0, 1)
    checkPart("bytes=5-5", 5, 5)
    checkPart(s"bytes=${chunk - 1}-$chunk", chunk - 1, chunk)
    checkPart(s"bytes=$chunk-${2 * chunk - 1}", chunk, 2 * chunk - 1)
    checkPart("bytes=100-700000", 100, 700000)
    checkPart("bytes=799990-", 799990, 799999)
    checkPart("bytes=-5", 799995, 799999)
    checkPart("bytes=-9000000", 0, 799999)
    checkPart("bytes=799000-99999999999999999999", 799000, 799999)
  }

  test("a part behind the end of the file") {
    List("bytes=800000-", "bytes=900000-900001", "bytes=-0").foreach {
      range =>
        val answer = download("Range" -> range)
        assertEquals(answer.status, 416, range)
        assertEquals(answer.headers.get("content-range"), Some("bytes */800000"), range)
        assertEquals(answer.body.length, 0, range)
    }
    assertEquals(downloadOf(emptyId, "Range" -> "bytes=0-").status, 416)
    assertEquals(downloadOf(emptyId).status, 200)
  }

  test("a range that the server does not know is ignored") {
    List("bytes=5-2", "bytes=-", "bytes=a-b", "items=0-1", "bytes=0-1,5-6").foreach {
      range =>
        val answer = download("Range" -> range)
        assertEquals(answer.status, 200, range)
        assertEquals(answer.body.length, Content.length, range)
    }
  }

  test("a client that has the file gets no content") {
    val tag = download().headers("etag")
    List(tag, s"W/$tag", s"\"other\", $tag", "*").foreach {
      value =>
        val answer = download("If-None-Match" -> value, "Range" -> "bytes=0-1")
        assertEquals(answer.status, 304, value)
        assertEquals(answer.body.length, 0, value)
        assertEquals(answer.headers.get("etag"), Some(tag), value)
        assert(answer.headers.contains("cache-control"), value)
    }
    assertEquals(download("If-None-Match" -> "\"other\"").status, 200)
  }

  test("a download goes on only with the same file") {
    val tag = download().headers("etag")
    assertEquals(download("Range" -> "bytes=0-1", "If-Range" -> tag).status, 206)
    List("\"other\"", s"W/$tag", "Sat, 26 Dec 2026 10:00:00 GMT").foreach {
      value => assertEquals(download("Range" -> "bytes=0-1", "If-Range" -> value).status, 200, value)
    }
  }

  test("another file and another name have another tag") {
    val tag = download().headers("etag")
    assertNotEquals(downloadOf(emptyId).headers("etag"), tag)
    val request = basicRequest
      .method(Method.PATCH, Uri.unsafeParse(TestServer.serverBaseUrl + s"/mongodb/buckets/$Bucket/files/$fileId"))
      .header("Authorization", s"Bearer $adminBearerToken")
      .contentType("application/json")
      .body("""{"filename":"renamed.bin"}""")
    assertEquals(TestAdditions.backend.send(request).code.code, 200)
    assertNotEquals(download().headers("etag"), tag, "the name is a header of the answer")
  }
}
