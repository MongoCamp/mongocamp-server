package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.converter.CirceSchema
import dev.mongocamp.server.database.DocumentCount
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.document.CreateDocumentEvent
import dev.mongocamp.server.event.document.DeleteDocumentEvent
import dev.mongocamp.server.event.document.UpdateDocumentEvent
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.Login
import dev.mongocamp.server.route.DocumentImportRoutes
import dev.mongocamp.server.route.JsonBody
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.DocumentImportService
import dev.mongocamp.server.service.FormerDocuments
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import dev.mongocamp.server.ActorHandler
import io.circe.generic.auto._
import java.util.concurrent.TimeUnit
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.scaladsl.Source
import org.mongodb.scala.bson.collection.immutable.Document
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import sttp.client3._
import sttp.model.Method
import sttp.tapir.generic.auto._
import sttp.tapir.DecodeResult

// a single request must not be able to fill the memory of the server or to end it
class RequestLimitSuite extends MongoCampBaseServerSuite {

  private val collection = "requestLimit"

  private def send(method: Method, path: String, body: String = "", headers: Map[String, String] = Map("Authorization" -> s"Bearer $adminBearerToken")) =
    TestAdditions.backend
      .send(
        basicRequest
          .method(method, uri"${TestServer.serverBaseUrl + "/mongodb/collections/" + path}")
          .headers(headers)
          .body(body)
          .contentType("application/json")
      )

  private def nested(levels: Int): String = "{\"a\":" * levels + "1" + "}" * levels

  test("a deeply nested JSON body is a 400 and does not end the server") {
    List(300, 4000).foreach(
      levels => assertEquals(send(Method.PUT, s"$collection/documents", nested(levels)).code.code, 400, s"$levels levels")
    )
    assertEquals(send(Method.PUT, s"$collection/documents", nested(50)).code.code, 200)
  }

  test("a deeply nested value of a typed body is a 400, also without a login") {
    val arrays = "[" * 4000 + "]" * 4000
    def login(body: String) =
      TestAdditions.backend.send(basicRequest.post(uri"${TestServer.serverBaseUrl + "/auth/login"}").body(body).contentType("application/json")).code.code
    assertEquals(login(s"""{"userId": $arrays, "password": "x"}"""), 400)
    // not closed: the memory for the parser grows with every bracket
    assertEquals(login("[" * 1000000), 400)
    assertEquals(send(Method.PUT, s"$collection/documents", arrays).code.code, 400)
  }

  test("a typed body with too many levels is refused before it is parsed, also with the small stack of a server thread") {
    val codec = JsonBody.circeCodec[Login]
    List("[" -> "]", "{\"a\":" -> "}").foreach {
      case (open, close) =>
        var result: Option[DecodeResult[Login]] = None
        val body                                = s"""{"userId": ${open * 4000}1${close * 4000}, "password": "x"}"""
        val thread                              = new Thread(null, () => result = Some(codec.decode(body)), "smallStack", 512 * 1024L)
        thread.start()
        thread.join()
        assert(result.exists(_.isInstanceOf[DecodeResult.Failure]), result.toString)
    }
  }

  test("exactly 200 nested levels are allowed") {
    def levels(count: Int) = "[" * count + "]" * count
    assertEquals(CirceSchema.isTooDeep(levels(CirceSchema.MaxJsonDepth)), false)
    assertEquals(CirceSchema.isTooDeep(levels(CirceSchema.MaxJsonDepth + 1)), true)
    assertEquals(CirceSchema.isTooDeep("[" + "[],{}," * 1000 + "1]"), false)
  }

  test("brackets in a text are no nested levels") {
    assertEquals(send(Method.PUT, s"$collection/documents", s"""{"text": "\\"${"[" * 1000}"}""").code.code, 200)
  }

  test("a Lucene filter with too many parentheses is a 400") {
    def search(filter: String) = send(Method.POST, "users/documents/search", s"""{"filter": "$filter"}""").code.code
    assertEquals(search("(" * 100000 + "name:a" + ")" * 100000), 400)
    assertEquals(search("(" * 50 + "name:a" + ")" * 50), 200)
  }

  test("a deeply nested line of an import is an error of the line") {
    assert(DocumentImportService.parseLine(3, nested(4000)).left.exists(_.index == 3))
  }

  test("rowsPerPage has an upper limit, also for values that do not fit into an Int") {
    List("5001", "2147483648", "4294967297").foreach {
      rows =>
        assertEquals(send(Method.GET, s"users/documents?rowsPerPage=$rows").code.code, 400, rows)
        assertEquals(send(Method.POST, s"users/distinct/name?rowsPerPage=$rows").code.code, 400, rows)
    }
    assertEquals(send(Method.GET, "users/documents?rowsPerPage=5000").code.code, 200)
    assertEquals(send(Method.GET, "users/documents?rowsPerPage=100&page=100000000").code.code, 400)
  }

  test("the depth of the schema has an upper limit") {
    List("schema", "schema/analysis", "fields/detail").foreach {
      path =>
        assertEquals(send(Method.GET, s"users/$path?depth=9").code.code, 400, path)
        assertEquals(send(Method.GET, s"users/$path?depth=8").code.code, 200, path)
    }
  }

  test("a batch of an import is limited by the lines and by their size".tag(ServerInProcess)) {
    implicit val system: ActorSystem = ActorHandler.requestActorSystem
    def sizes(lines: Seq[String]): Seq[Int] =
      Await.result(
        Source(
          lines.zipWithIndex.map(
            l => (l._2.toLong, l._1)
          )
        ).via(DocumentImportRoutes.batches).map(_.size).runWith(Sink.seq),
        30.seconds
      )
    assertEquals(sizes(Seq.fill(2500)("{}")), Seq(1000, 1000, 500))
    val big = "x" * (4 * 1000 * 1000)
    assertEquals(sizes(Seq.fill(10)(big)), Seq(4, 4, 2))
  }

  test("the events of update and delete many have all old values, in parts".tag(ServerInProcess)) {
    val events = EventQueue.subscribe(classOf[UpdateDocumentEvent], classOf[DeleteDocumentEvent])
    val dao    = MongoDatabase.databaseProvider.dao("requestLimitEvents")
    dao
      .insertMany(
        (1 to 250).toList.map(
          i => Document("i" -> i)
        )
      )
      .result()

    assertEquals(send(Method.PATCH, "requestLimitEvents/documents/many/update?filter=i:5", """{"document": {"x": 1}, "filter": {}}""").code.code, 200)
    events.poll(10, TimeUnit.SECONDS) match {
      case e: UpdateDocumentEvent => assertEquals((e.oldValues.size, e.part, e.parts), (1, 1, 1))
      case other                  => fail(s"unexpected $other")
    }
    dao
      .updateMany(Map(), Document("$set" -> Document("d" -> BigDecimal("10.25"), "at" -> new java.util.Date(5), "in" -> Document("list" -> List("a", "b")))))
      .result()
    assertEquals(send(Method.PATCH, "requestLimitEvents/documents/many/update?matchAll=true", """{"document": {"y": 1}, "filter": {}}""").code.code, 200)
    val updates = List.fill(3)(events.poll(10, TimeUnit.SECONDS)).collect {
      case e: UpdateDocumentEvent => e
    }
    assertEquals(
      updates.map(
        e => (e.part, e.parts, e.oldValues.size, e.updateResponse.modifiedCount)
      ),
      List((1, 3, 100, 250L), (2, 3, 100, 250L), (3, 3, 50, 250L))
    )
    assertEquals(updates.flatMap(_.requestId).distinct.size, 1)
    // the types are the same after the way through the file
    val former = updates.last.oldValues.last
    assert(!former.contains("y"))
    assertEquals(former("d").toString, "10.25")
    assertEquals(former("at").asInstanceOf[java.util.Date].getTime, 5L)
    assertEquals(former("in").toString, updates.head.oldValues.head("in").toString)

    assertEquals(send(Method.DELETE, "requestLimitEvents/documents/many/delete?matchAll=true", "{}").code.code, 200)
    val parts = List.fill(3)(events.poll(10, TimeUnit.SECONDS)).collect {
      case e: DeleteDocumentEvent => e
    }
    assertEquals(
      parts.map(
        e => (e.part, e.parts, e.oldValues.size, e.deleteResponse.deletedCount)
      ),
      List((1, 3, 100, 250L), (2, 3, 100, 250L), (3, 3, 50, 250L))
    )
    assertEquals(parts.flatMap(_.oldValues).map(_("i").toString.toInt).sorted, (1 to 250).toList)
    assertEquals(dao.count().result(), 0L)
    // nothing matches: still one event
    assertEquals(send(Method.DELETE, "requestLimitEvents/documents/many/delete?matchAll=true", "{}").code.code, 200)
    events.poll(10, TimeUnit.SECONDS) match {
      case e: DeleteDocumentEvent => assertEquals((e.oldValues.size, e.part, e.parts), (0, 1, 1))
      case other                  => fail(s"unexpected $other")
    }
    // a part is limited by its size too
    dao
      .insertMany(
        (1 to 5).toList.map(
          i => Document("i" -> i, "text" -> "x" * (3 * 1024 * 1024))
        )
      )
      .result()
    assertEquals(send(Method.DELETE, "requestLimitEvents/documents/many/delete?matchAll=true", "{}").code.code, 200)
    val sizes = List.fill(5)(events.poll(10, TimeUnit.SECONDS)).collect {
      case e: DeleteDocumentEvent => (e.part, e.parts, e.oldValues.size)
    }
    assertEquals(
      sizes,
      (1 to 5).toList.map(
        i => (i, 5, 1)
      )
    )
  }

  test("former documents: nothing is published without the write, a problem of an event is not an error of the write".tag(ServerInProcess)) {
    val dao = MongoDatabase.databaseProvider.dao("requestLimitFormer")
    dao
      .insertMany(
        (1 to 250).toList.map(
          i => Document("i" -> i)
        )
      )
      .result()
    var published = 0
    intercept[IllegalStateException](
      FormerDocuments.around(dao, Map())(throw new IllegalStateException("write"))(
        (_, _, _) => published += 1
      )
    )
    assertEquals(published, 0)
    val result = FormerDocuments.around(dao, Map())("written") {
      (_, _, _) =>
        published += 1
        throw new IllegalStateException("publish")
    }
    assertEquals((result, published), ("written", 1))
    val files = new java.io.File(System.getProperty("java.io.tmpdir")).list().filter(_.startsWith("former-documents"))
    assertEquals(files.toList, List())
    dao.drop().result()
  }

  test("former documents: a part holds up to 4 MiB of documents".tag(ServerInProcess)) {
    val dao = MongoDatabase.databaseProvider.dao("requestLimitFormerSize")
    // 25 bytes of BSON besides the text: the two documents have exactly 2 MiB each
    def partSizes(lengthOfSecond: Int): List[Int] = {
      dao.drop().result()
      val length = 2 * 1024 * 1024 - 25
      dao.insertMany(List(Document("_id" -> 1, "text" -> "x" * length), Document("_id" -> 2, "text" -> "x" * (length + lengthOfSecond)))).result()
      val sizes = scala.collection.mutable.ListBuffer[Int]()
      FormerDocuments.around(dao, Map())(())(
        (_, documents, _) => sizes += documents.size
      )
      sizes.toList
    }
    try {
      assertEquals(partSizes(0), List(2))
      assertEquals(partSizes(1), List(1, 1))
    }
    finally dao.drop().result()
  }

  test("count=none leaves out the number of all documents") {
    val path = "requestLimitCount/documents"
    (1 to 3).foreach(
      i => assertEquals(send(Method.PUT, path, s"""{"i": $i}""").code.code, 200)
    )
    List("x-pagination-count-rows" -> "3", "x-pagination-count-pages" -> "2").foreach {
      (header, value) =>
        assertEquals(send(Method.GET, s"$path?rowsPerPage=2").header(header), Some(value))
        assertEquals(send(Method.GET, s"$path?rowsPerPage=2&count=exact").header(header), Some(value))
        assertEquals(send(Method.GET, s"$path?rowsPerPage=2&count=none").header(header), None)
        assertEquals(send(Method.POST, s"$path?rowsPerPage=2&count=none", """{"filter": {}, "sort": {}, "projection": {}}""").header(header), None)
    }
    val response = send(Method.GET, s"$path?rowsPerPage=2&page=2&count=none")
    assertEquals((response.code.code, response.header("x-pagination-current-page"), response.header("x-pagination-rows-per-page")), (200, Some("2"), Some("2")))
    assert(response.body.exists(_.contains("\"i\"")), response.body.toString)
    assertEquals(send(Method.GET, s"$path?count=some").code.code, 400)
    // a filter that the database refuses is a 400 with and without the count
    for {
      count  <- List("exact", "none")
      filter <- List("""{"loc": {"$near": [1, 2]}}""", """{"a": {"$foo": 1}}""")
    }
      assertEquals(send(Method.POST, s"$path?count=$count", s"""{"filter": $filter, "sort": {}, "projection": {}}""").code.code, 400, s"$count $filter")
    assertEquals(send(Method.DELETE, "requestLimitCount").code.code, 200)
  }

  private def search(filter: String, query: String = "", projection: String = "{}") =
    send(Method.POST, s"requestLimitFilter/documents$query", s"""{"filter": $filter, "sort": {}, "projection": $projection}""")

  private def withSetting(key: String, value: Any)(test: => Unit): Unit = {
    val before = ConfigurationService.getConfigValue[Any](key) match {
      case duration: Duration => duration.toString
      case other              => other
    }
    assert(ConfigurationService.updateConfig(key, value))
    try test
    finally ConfigurationService.updateConfig(key, before)
  }

  private val slowFilter = """{"$where": "sleep(300) || true"}"""

  private val javaScriptFilters = List(
    """{"$where": "this.i > 2"}""",
    """{"$or": [{"$where": "this.i > 2"}]}""",
    """{"$expr": {"$function": {"body": "function(i) { return i > 2 }", "args": ["$i"], "lang": "js"}}}"""
  )

  test("a filter with a denied operator is a 403 and reads and changes nothing") {
    MongoDatabase.databaseProvider
      .dao("requestLimitFilter")
      .insertMany(
        (1 to 5).map(
          i => Document("i" -> i, "loc" -> List(i, i))
        )
      )
      .result()
    for (filter <- javaScriptFilters) {
      List("", "?count=none").foreach(
        query => assertEquals(search(filter, query).code.code, 403, filter + query)
      )
      val change = s"""{"document": {"$$set": {"changed": true}}, "filter": $filter}"""
      assertEquals(send(Method.PATCH, "requestLimitFilter/documents/many/update", change).code.code, 403, filter)
      assertEquals(send(Method.DELETE, "requestLimitFilter/documents/many/delete", filter).code.code, 403, filter)
    }
    // the driver refuses operators as the field names of a Lucene filter
    def lucene(method: Method, path: String, body: String = "") = {
      val url = uri"${TestServer.serverBaseUrl + "/mongodb/collections/requestLimitFilter/documents" + path}?filter=${"$where:\"this.i > 2\""}"
      TestAdditions.backend
        .send(basicRequest.method(method, url).header("Authorization", s"Bearer $adminBearerToken").body(body).contentType("application/json"))
        .code
        .code
    }
    assertEquals(
      List(
        lucene(Method.GET, ""),
        lucene(Method.GET, "/count"),
        lucene(Method.GET, "/export"),
        lucene(Method.PATCH, "/many/update", """{"document": {"$set": {"changed": true}}, "filter": {}}"""),
        lucene(Method.DELETE, "/many/delete", "{}")
      ),
      List.fill(5)(400)
    )
    val projection = """{"x": {"$function": {"body": "function() { return 1 }", "args": [], "lang": "js"}}}"""
    assertEquals(search("{}", projection = projection).code.code, 403)
    assertEquals(search("""{"changed": {"$exists": false}}""").header("x-pagination-count-rows"), Some("5"))
  }

  test("the allowed JavaScript operators and $near filter and count".tag(ServerInProcess)) {
    withSetting(DefaultConfigurations.ConfigKeyFilterOperatorsDenied, List()) {
      for (filter <- javaScriptFilters) {
        val response = search(filter, "?rowsPerPage=2")
        assertEquals(
          (response.code.code, response.header("x-pagination-count-rows"), response.header("x-pagination-count-pages")),
          (200, Some("3"), Some("2")),
          filter
        )
      }
      List("", "?count=none").foreach(
        query => assertEquals(search("""{"$or": [{"$where": "x("}]}""", query).code.code, 400, query)
      )
    }
    MongoDatabase.databaseProvider.collection("requestLimitFilter").createIndex(Document("loc" -> "2d")).result()
    val near = search("""{"loc": {"$near": [1, 1], "$maxDistance": 2}}""")
    assertEquals((near.code.code, near.header("x-pagination-count-rows")), (200, Some("2")))
    // a collection of another database
    val other = MongoDatabase.databaseProvider.dao("requestLimitOther:places")
    other
      .insertMany(
        (1 to 3).map(
          i => Document("loc" -> List(i, i))
        )
      )
      .result()
    try {
      other.collection.createIndex(Document("loc" -> "2d")).result()
      val filter = Document("loc" -> Document("$near" -> List(1, 1), "$maxDistance" -> 2))
      assertEquals(Await.result(DocumentCount.count(other, filter, 5.seconds), 10.seconds), 2L)
    }
    finally other.drop().result()
  }

  test("a wrong value does not switch the protection off".tag(ServerInProcess)) {
    val operators = DefaultConfigurations.ConfigKeyFilterOperatorsDenied
    val time      = DefaultConfigurations.ConfigKeyQueryMaxTime
    for ((key, value) <- List(operators -> List(""), operators -> List("$"), time -> "30d", time -> "-5s", time -> "Inf", time -> "500us", time -> "60"))
      intercept[MongoCampException](ConfigurationService.updateConfig(key, value))
    for ((key, value) <- List(operators -> "$where,$function", operators -> "[\"\"]", time -> "60", time -> "30d")) {
      System.setProperty(key, value)
      try assert(intercept[MongoCampException](ConfigurationService.getConfigValue[Any](key)).getMessage.startsWith(key))
      finally System.clearProperty(key)
    }
    assertEquals(ConfigurationService.getConfigValue[List[String]](operators), List("$where", "$function", "$accumulator"))
  }

  test("the database stops a read after the time limit".tag(ServerInProcess)) {
    withSetting(DefaultConfigurations.ConfigKeyFilterOperatorsDenied, List()) {
      withSetting(DefaultConfigurations.ConfigKeyQueryMaxTime, "200ms") {
        List("", "?count=none").foreach(
          query => {
            val response = search(slowFilter, query)
            assertEquals((response.code.code, response.header("x-error-code")), (503, Some("5033")), query)
          }
        )
      }
      withSetting(DefaultConfigurations.ConfigKeyQueryMaxTime, "0s")(assertEquals(search(slowFilter).code.code, 200))
    }
    assertEquals(send(Method.DELETE, "requestLimitFilter").code.code, 200)
  }

  test("a request with an api key looks for the user with an index and not once per route".tag(ServerInProcess)) {
    val apiKey   = executeRequestToResponse(AdminApi().generateNewApiKeyForUser("", "", adminBearerToken, "")(TestAdditions.testUser)).value
    val database = MongoDatabase.databaseProvider.database()
    database.runCommand(Document("profile" -> 2)).result()
    try assertEquals(send(Method.GET, "users/documents", headers = Map("X-AUTH-APIKEY" -> apiKey)).code.code, 200)
    finally database.runCommand(Document("profile" -> 0)).result()
    val lookups = database
      .getCollection("system.profile")
      .find(Document("op" -> "query", "ns" -> s"${database.name}.${MongoDatabase.CollectionNameUsers}"))
      .resultList()
    assert(lookups.nonEmpty)
    assert(lookups.size <= 4, s"${lookups.size} lookups of the user")
    lookups.foreach(
      lookup => assert(lookup.getStringValue("planSummary").contains("IXSCAN"), lookup.toString)
    )
  }

  test("an ordered insert that fails publishes the documents that are stored".tag(ServerInProcess)) {
    val events   = EventQueue.subscribe(classOf[CreateDocumentEvent])
    val name     = "requestLimitOrdered"
    val response = send(Method.PUT, s"$name/documents/many/insert", """[{"_id": "a"}, {"_id": "b"}, {"_id": "a"}, {"_id": "c"}]""")
    assertEquals(response.code.code, 409)
    assertEquals(MongoDatabase.databaseProvider.dao(name).count().result(), 2L)
    events.poll(10, TimeUnit.SECONDS) match {
      case e: CreateDocumentEvent => assertEquals(e.insertResponse.insertedIds, List("a", "b"))
      case other                  => fail(s"unexpected $other")
    }
    // nothing was stored: no event
    assertEquals(send(Method.PUT, s"$name/documents/many/insert", """[{"_id": "a"}]""").code.code, 409)
    assertEquals(events.poll(500, TimeUnit.MILLISECONDS), null)
    MongoDatabase.databaseProvider.dao(name).drop().result()
  }

  test("the former documents are only read if somebody reads the event".tag(ServerInProcess)) {
    val dao       = MongoDatabase.databaseProvider.dao("requestLimitFormer")
    var published = 0
    dao.insertOne(Document("i" -> 1)).result()
    assertEquals(
      FormerDocuments.around(dao, Map("$unknown" -> 1), isRead = false)("written")(
        (_, _, _) => published += 1
      ),
      "written"
    )
    assertEquals(published, 0)
    dao.drop().result()
  }

  test("the database stops the analysis of a schema after the time limit".tag(ServerInProcess)) {
    val name = "requestLimitSchema"
    val dao  = MongoDatabase.databaseProvider.dao(name)
    val inner = Document(
      (1 to 30).map(
        i => s"f$i" -> org.mongodb.scala.bson.BsonInt32(i)
      )
    )
    (1 to 20).foreach(
      _ =>
        dao
          .insertMany(
            (1 to 1000).toList.map(
              i => Document("i" -> i, "a" -> inner, "b" -> inner)
            )
          )
          .result()
    )
    val paths = List("schema?sampleSize=0", "schema/analysis?sampleSize=0", "fields?sampleSize=0", "fields/detail?sampleSize=0")
    withSetting(DefaultConfigurations.ConfigKeyQueryMaxTime, "2ms")(paths.foreach {
      path =>
        val response = send(Method.GET, s"$name/$path")
        assertEquals((response.code.code, response.header("x-error-code")), (503, Some("5033")), path)
    })
    assertEquals(send(Method.GET, s"$name/fields?sampleSize=0").code.code, 200)
    dao.drop().result()
  }
}
