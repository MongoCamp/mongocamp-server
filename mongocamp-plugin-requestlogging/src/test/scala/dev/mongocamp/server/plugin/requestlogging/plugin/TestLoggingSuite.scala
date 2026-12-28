package dev.mongocamp.server.plugin.requestlogging.plugin

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.plugin.requestlogging.client.api.TestEndpointApi
import dev.mongocamp.server.plugin.requestlogging.database.RequestLoggingDatabase
import dev.mongocamp.server.plugin.requestlogging.listener.RequestLoggingActor
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.apache.pekko.actor.ActorRef
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.Props
import org.joda.time.{ Duration => JodaDuration }
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonDocument
import org.mongodb.scala.ObservableFuture
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

class TestLoggingSuite extends MongoCampBaseServerSuite {

  lazy val api: TestEndpointApi = TestEndpointApi()

  private def waitFor(condition: => Boolean): Unit = {
    val end = System.currentTimeMillis() + 15.seconds.toMillis
    while (!condition && System.currentTimeMillis() < end)
      Thread.sleep(100)
  }

  private def retentionSeconds: Option[Long] =
    RequestLoggingDatabase.requestLoggingDao.collection
      .listIndexes[BsonDocument]()
      .resultList()
      .find(_.getString("name").getValue == RequestLoggingDatabase.RetentionIndexName)
      .map(_.getNumber("expireAfterSeconds").longValue())

  test("a request is logged once with its duration and status") {
    val response = TestAdditions.backend.send(api.blocking())
    def results  = RequestLoggingDatabase.requestLoggingDao.find(Map("requestId" -> response.header("x-request-id").getOrElse("unknown"))).resultList()
    waitFor(results.nonEmpty)
    assertEquals(results.size, 1)
    assertEquals(results.head.methodName, "blocking")
    assertEquals(results.head.responseCode, response.code.code)
    assert(results.head.duration > 0)
  }

  test("the entries expire after 30 days, another retention replaces the index") {
    waitFor(retentionSeconds.nonEmpty)
    assertEquals(retentionSeconds, Some(30.days.toSeconds))
    RequestLoggingDatabase.applyRetention(7.days)
    assertEquals(retentionSeconds, Some(7.days.toSeconds))
    RequestLoggingDatabase.applyRetention(Duration.Inf)
    assertEquals(retentionSeconds, None)
    RequestLoggingDatabase.applyRetention(7.days)
    RequestLoggingDatabase.applyRetention(Duration.Zero)
    assertEquals(retentionSeconds, None)
    RequestLoggingDatabase.applyRetention(30.days)
    assertEquals(retentionSeconds, Some(30.days.toSeconds))
  }

  private def withActor(test: ActorRef => Unit): Unit = {
    val system = ActorSystem("requestLogTest")
    try {
      val actor = system.actorOf(Props(new RequestLoggingActor()))
      test(actor)
      // as at the end of the server
      EventSystem.finish(List(actor), 20.seconds)
    }
    finally Await.result(system.terminate(), 20.seconds)
  }

  private def event(user: String, number: Int) =
    HttpRequestCompletedEvent(s"$user-$number", "GET", "test", "/test", "127.0.0.1", user, new JodaDuration(5), 200, "controller", "method", "")

  private def logged(user: String): List[String] = RequestLoggingDatabase.requestLoggingDao.find(Map("userId" -> user)).resultList().map(_.requestId)

  test("many requests are all logged once, without a wait for the timer after every part") {
    val user = s"many-${System.nanoTime()}"
    withActor {
      actor =>
        (1 to 6000).foreach(
          number => actor ! event(user, number)
        )
        val start = System.currentTimeMillis()
        waitFor(RequestLoggingDatabase.requestLoggingDao.count(Map("userId" -> user)).result() >= 6000)
        // 12 parts, one for every run of the timer would take 12 seconds
        assert(System.currentTimeMillis() - start < 8000)
        assertEquals(
          logged(user).toSet,
          (1 to 6000)
            .map(
              number => s"$user-$number"
            )
            .toSet
        )
    }
    assertEquals(logged(user).size, 6000)
  }

  test("the end of the server writes the last requests") {
    val user = s"last-${System.nanoTime()}"
    // the end comes before the first run of the timer
    withActor(
      actor =>
        (1 to 3).foreach(
          number => actor ! event(user, number)
        )
    )
    assertEquals(logged(user).toSet, Set(s"$user-1", s"$user-2", s"$user-3"))
  }

  private def database = MongoDatabase.databaseProvider.database()

  private def run[A](observable: org.mongodb.scala.Observable[A]): Unit = {
    Await.result(observable.toFuture(), 20.seconds)
    ()
  }

  test("a restart with the same retention keeps the index") {
    def since = RequestLoggingDatabase.requestLoggingDao.collection
      .aggregate[BsonDocument](List(Document("$indexStats" -> Document())))
      .resultList()
      .find(_.getString("name").getValue == RequestLoggingDatabase.RetentionIndexName)
      .map(_.getDocument("accesses").getDateTime("since").getValue)
    RequestLoggingDatabase.applyRetention(30.days)
    val before = since
    assert(before.isDefined)
    Thread.sleep(20)
    RequestLoggingDatabase.applyRetention(30.days)
    assertEquals(since, before)
  }

  test("an entry that the database refuses does not lose the others") {
    val user                            = s"refused-${System.nanoTime()}"
    val name                            = RequestLoggingDatabase.CollectionNameRequestLog
    def validator(rule: Document): Unit = run(database.runCommand(Document("collMod" -> name, "validator" -> rule)))
    validator(Document("methodName" -> Document("$ne" -> "refused")))
    try
      withActor {
        actor =>
          actor ! event(user, 1)
          actor ! event(user, 2).copy(methodName = "refused")
          actor ! event(user, 3)
          waitFor(logged(user).size >= 2)
      }
    finally validator(Document())
    assertEquals(logged(user).toSet, Set(s"$user-1", s"$user-3"))
  }
}
