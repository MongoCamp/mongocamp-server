package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.CirceSchema
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.document.DeleteDocumentEvent
import dev.mongocamp.server.event.document.UpdateDocumentEvent
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.model.auth.Login
import dev.mongocamp.server.route.DocumentImportRoutes
import dev.mongocamp.server.route.DocumentManyRoutes
import dev.mongocamp.server.route.JsonBody
import dev.mongocamp.server.service.DocumentImportService
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import dev.mongocamp.server.ActorHandler
import io.circe.generic.auto._
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.Props
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.scaladsl.Source
import org.mongodb.scala.bson.collection.immutable.Document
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
        basicRequest.method(method, uri"${TestServer.serverBaseUrl + "/mongodb/collections/" + path}").headers(headers).body(body).contentType("application/json")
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
      Await.result(Source(lines.zipWithIndex.map(l => (l._2.toLong, l._1))).via(DocumentImportRoutes.batches).map(_.size).runWith(Sink.seq), 30.seconds)
    assertEquals(sizes(Seq.fill(2500)("{}")), Seq(1000, 1000, 500))
    val big = "x" * (4 * 1000 * 1000)
    assertEquals(sizes(Seq.fill(10)(big)), Seq(4, 4, 2))
  }

  test("the events of update and delete many have a limited number of old values".tag(ServerInProcess)) {
    val events = new LinkedBlockingQueue[Event]()
    val actor  = EventSystem.startActor(Props(new RequestLimitSuite.QueueActor(events)), "requestLimitSuite")
    EventSystem.subscribe(actor, classOf[UpdateDocumentEvent])
    EventSystem.subscribe(actor, classOf[DeleteDocumentEvent])
    val dao = MongoDatabase.databaseProvider.dao("requestLimitEvents")
    dao
      .insertMany(
        (1 to 150).toList.map(
          i => Document("i" -> i)
        )
      )
      .result()

    assertEquals(send(Method.PATCH, "requestLimitEvents/documents/many/update?filter=i:5", """{"document": {"x": 1}, "filter": {}}""").code.code, 200)
    events.poll(10, TimeUnit.SECONDS) match {
      case e: UpdateDocumentEvent => assertEquals((e.oldValues.size, e.oldValuesTruncated), (1, false))
      case other                  => fail(s"unexpected $other")
    }
    assertEquals(send(Method.DELETE, "requestLimitEvents/documents/many/delete?matchAll=true", "{}").code.code, 200)
    events.poll(10, TimeUnit.SECONDS) match {
      case e: DeleteDocumentEvent =>
        assertEquals((e.oldValues.size, e.oldValuesTruncated, e.deleteResponse.deletedCount), (DocumentManyRoutes.MaxOldValues, true, 150L))
      case other => fail(s"unexpected $other")
    }
    assertEquals(dao.count().result(), 0L)
  }

  test("a request with an api key looks for the user with an index and not once per route".tag(ServerInProcess)) {
    val apiKey   = executeRequestToResponse(AdminApi().gnerateNewApiKeyForUser("", "", adminBearerToken, "")(TestAdditions.testUser)).value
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
}

object RequestLimitSuite {
  class QueueActor(events: LinkedBlockingQueue[Event]) extends Actor {
    override def receive: Receive = {
      case e: Event => events.add(e)
    }
  }
}
