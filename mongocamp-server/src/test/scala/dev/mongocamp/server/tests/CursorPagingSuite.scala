package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import scala.annotation.tailrec
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

/** The same answers as the cursor paging of the Nuxt server. */
class CursorPagingSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val Collection = "cursorPaging"
  private val Path       = s"/mongodb/collections/$Collection/documents"
  private val Total      = 300

  private case class Answer(status: Int, documents: List[Json], headers: Map[String, String]) {
    def values(field: String): List[Json] = documents.map(_.hcursor.downField(field).focus.getOrElse(Json.Null))
    def next: Option[String]              = headers.get("x-pagination-next")
  }

  private def send(path: String, body: String = "", headers: Map[String, String] = Map()): Answer = {
    val request = basicRequest
      .method(if (body.isEmpty) Method.GET else Method.POST, Uri.unsafeParse(TestServer.serverBaseUrl + path))
      .headers(headers + ("Authorization" -> s"Bearer $adminBearerToken"))
    val response = TestAdditions.backend.send(if (body.isEmpty) request else request.body(body).contentType("application/json"))
    val json     = parse(response.body.fold(identity, identity)).toOption.flatMap(_.asArray).map(_.toList).getOrElse(Nil)
    Answer(
      response.code.code,
      json,
      response.headers
        .map(
          h => h.name.toLowerCase -> h.value
        )
        .toMap
    )
  }

  private def encode(value: String) = URLEncoder.encode(value, UTF_8)

  /** Reads all pages, `path` has the other parameters. */
  private def walk(path: String, body: String = ""): Answer = {
    @tailrec
    def read(after: String, sofar: List[Json]): Answer = {
      val answer = send(s"$path&after=${encode(after)}", body)
      assertEquals(answer.status, 200, answer.toString.take(500))
      assertEquals(answer.headers.get("x-pagination-current-page"), None)
      val all = sofar ++ answer.documents
      assert(all.size <= Total, "a document came twice")
      answer.next match {
        case Some(token) => read(token, all)
        case None        => answer.copy(documents = all)
      }
    }
    read("", Nil)
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    val dao = MongoDatabase.databaseProvider.dao(Collection)
    dao.drop().result()
    // every tenth document has no group, every tenth one null
    dao
      .insertMany((0 until Total).toList.map {
        n =>
          val group = n % 10 match {
            case 0 => Map()
            case 1 => Map("group" -> null)
            case _ => Map("group" -> n % 5)
          }
          documentFromScalaMap(Map("n" -> n, "name" -> s"doc$n", "sub" -> Map("a" -> n % 7, "b" -> n)) ++ group)
      })
      .result()
  }

  override def afterAll(): Unit = {
    MongoDatabase.databaseProvider.dao(Collection).drop().result()
    super.afterAll()
  }

  test("every document comes exactly once, in the order of the list") {
    List("", "sort=n&", "sort=-n&", "sort=group&", "sort=-group&", "sort=-group&sort=n&", "sort=sub.a&sort=-group&", "sort=-_id&", "sort=sub&").foreach {
      sort =>
        val walked = walk(s"$Path?${sort}rowsPerPage=37").values("n")
        assertEquals(walked.toSet.size, Total, sort)
        // the list has no order for equal values, so it gets the _id as the last field like the cursor
        val list = send(s"$Path?$sort${if (sort.contains("_id")) "" else "sort=_id&"}rowsPerPage=$Total").values("n")
        assertEquals(walked, list, sort)
    }
  }

  test("GET, find and search give the same pages") {
    val get    = walk(s"$Path?filter=group:3&sort=-n&projection=name&rowsPerPage=20")
    val find   = walk(s"$Path?rowsPerPage=20", """{"filter":{"group":3},"sort":{"n":-1},"projection":{"name":1}}""")
    val search = walk(s"$Path/search?rowsPerPage=20", """{"filter":"group:3","sort":["-n"],"projection":["name"]}""")
    assertEquals(get.documents.size, 60)
    assertEquals(get.values("name").head, Json.fromString("doc298"))
    assertEquals(get.documents.flatMap(_.asObject.get.keys).toSet, Set("_id", "name"), "nothing but the fields of the projection")
    assertEquals(find.documents, get.documents)
    assertEquals(search.documents, get.documents)
  }

  test("a projection without the fields of the sort") {
    val excluded = walk(s"$Path?rowsPerPage=50", """{"filter":{},"sort":{"n":1},"projection":{"n":0,"_id":0}}""")
    assertEquals(excluded.documents.size, Total)
    assertEquals(excluded.documents.head.asObject.get.keys.toSet, Set("name", "sub"))
    val withoutId = walk(s"$Path?rowsPerPage=50", """{"filter":{},"sort":{"n":1},"projection":{"name":1,"_id":0}}""")
    assertEquals(withoutId.documents(299), Json.obj("name" -> Json.fromString("doc299")))
  }

  test("the count is the one of the filter") {
    val counted = send(s"$Path?filter=group:3&rowsPerPage=7&after=")
    assertEquals(counted.headers.get("x-pagination-count-rows"), Some("60"))
    assertEquals(counted.headers.get("x-pagination-count-pages"), Some("9"))
    val second = send(s"$Path?filter=group:3&rowsPerPage=7&count=none&after=${encode(counted.next.get)}")
    assertEquals(second.headers.get("x-pagination-count-rows"), None)
    assert(second.next.isDefined)
  }

  test("pages with a number have no cursor") {
    val page = send(s"$Path?rowsPerPage=7&page=2")
    assertEquals(page.headers.get("x-pagination-current-page"), Some("2"))
    assertEquals(page.next, None)
  }

  test("a wrong cursor is refused") {
    val next = encode(send(s"$Path?sort=n&rowsPerPage=10&after=").next.get)
    assertEquals(send(s"$Path?sort=n&rowsPerPage=10&after=$next").status, 200)
    List("page=2&after=", "after=nonsense", "after=e30", s"sort=-n&after=$next", s"after=$next").foreach(
      query => assertEquals(send(s"$Path?$query").status, 400, query)
    )
    assertEquals(send(s"$Path?after=", """{"filter":{},"sort":{"n":"x"},"projection":{}}""").status, 400)
  }

  test("a value of a cursor is a value, no operator") {
    val token = """{"s":[["n",1],["_id",1]],"v":[{"$regularExpression":{"pattern":".*","options":""}},{"$gt":0}]}"""
    val after = java.util.Base64.getUrlEncoder.withoutPadding().encodeToString(token.getBytes(UTF_8))
    assertEquals(send(s"$Path?sort=n&after=$after").documents, Nil)
  }

  test("a sort value that is too long for a url is told") {
    val dao = MongoDatabase.databaseProvider.dao(Collection + "Long")
    dao
      .insertMany(
        List("a", "b").map(
          c => documentFromScalaMap(Map("text" -> c * 5000))
        )
      )
      .result()
    try {
      assertEquals(send(s"${Path.replace(Collection, Collection + "Long")}?sort=text&rowsPerPage=1&after=").status, 400)
      assertEquals(send(s"${Path.replace(Collection, Collection + "Long")}?sort=text&rowsPerPage=5&after=").status, 200)
    }
    finally dao.drop().result()
  }

  test("the files of a bucket") {
    val files = MongoDatabase.databaseProvider.dao(s"$Collection.files")
    List("a", "b", "c", "d", "e").foreach(
      name => files.insertOne(documentFromScalaMap(Map("filename" -> name, "length" -> 0L, "chunkSize" -> 1, "uploadDate" -> new java.util.Date()))).result()
    )
    try {
      val path = s"/mongodb/buckets/$Collection/files"
      val get  = walk(s"$path?rowsPerPage=2&sort=${encode("""{"filename":-1}""")}")
      assertEquals(get.values("filename").flatMap(_.asString), List("e", "d", "c", "b", "a"))
      assertEquals(walk(s"$path?rowsPerPage=2", """{"filter":{},"sort":{"filename":-1},"projection":{}}""").documents, get.documents)
      assertEquals(send(s"$path?page=1&after=").status, 400)
    }
    finally files.drop().result()
  }

  test("a browser can read the cursor") {
    val answer = send(s"$Path?after=&rowsPerPage=1", headers = Map("Origin" -> "http://localhost:8080"))
    assert(answer.headers("access-control-expose-headers").contains("x-pagination-next"))
  }
}
