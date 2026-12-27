package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.MongoLoginCounter
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.UUID
import org.mongodb.scala.Document
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

// the counts of RATE_LIMIT_STORE=mongo, two counters stand for two instances of the server
class MongoLoginCounterSuite extends MongoCampBaseServerSuite {

  private val window = 60000L
  // the start of a window in the future, so that the TTL index does not remove the documents of the test
  private val start = (System.currentTimeMillis() / window + 60) * window
  private var now   = start

  private val first = new MongoLoginCounter(
    () => now
  )
  private val second = new MongoLoginCounter(
    () => now
  )

  private def newKey              = s"login:test-${UUID.randomUUID()}:127.0.0.1"
  private def collection          = MongoDatabase.databaseProvider.collection("mc_rate_limits")
  private def stored(key: String) = collection.find[Document](Map("_id" -> s"$key#s")).resultOption().map(_.toBsonDocument)

  test("the instances count together") {
    now = start
    val key = newKey
    first.add(key, window)
    second.add(key, window)
    second.add(key, window)
    assertEquals(first.count(key, window), 3.0)
    assertEquals(second.count(key, window), 3.0)
    assertEquals(first.count(newKey, window), 0.0)
  }

  test("failures at the same time are all counted") {
    now = start
    val key = newKey
    Await.result(
      Future.sequence(
        (1 to 40).map(
          i => Future((if (i % 2 == 0) first else second).add(key, window))
        )
      ),
      30.seconds
    )
    assertEquals(first.count(key, window), 40.0)
  }

  test("the failures of the previous window fade out") {
    now = start
    val key = newKey
    (1 to 4).foreach(
      _ => first.add(key, window)
    )
    now = start + window * 3 / 2
    assertEquals(first.count(key, window), 2.0)
    first.add(key, window)
    assertEquals(second.count(key, window), 3.0)
    now = start + window * 2
    assertEquals(first.count(key, window), 1.0)
    now = start + window * 5
    assertEquals(first.count(key, window), 0.0)
  }

  test("a reset is seen by the other instance") {
    now = start
    val key = newKey
    first.add(key, window)
    second.reset(key)
    assertEquals(first.count(key, window), 0.0)
  }

  test("the documents have the layout of nuxt-mongocamp-server") {
    now = start
    val key = newKey
    first.add(key, window)
    val document = stored(key).get
    assertEquals(document.getString("key").getValue, key)
    assertEquals(document.getNumber("index").longValue(), start / window)
    assertEquals(document.getNumber("current").intValue(), 1)
    assertEquals(document.getNumber("previous").intValue(), 0)
    assertEquals(document.getDateTime("expiresAt").getValue, start + 2 * window)
    val indexes = collection.listIndexes().resultList().map(_.toBsonDocument)
    assert(
      indexes.exists(
        i => i.containsKey("expireAfterSeconds") && i.getDocument("key").containsKey("expiresAt")
      ),
      indexes.toString
    )
  }

  // other suites count the collections of the database
  override def afterAll(): Unit = {
    collection.drop().result()
    super.afterAll()
  }

  test("failures of an instance whose clock is ahead count for the others") {
    val window = 1000L
    val ahead = new MongoLoginCounter(
      () => 5500L
    )
    val behind = new MongoLoginCounter(
      () => 4500L
    )
    ahead.reset("clock-ahead")
    (1 to 3).foreach(
      _ => ahead.add("clock-ahead", window)
    )
    assertEquals(behind.count("clock-ahead", window), 3.0)
    ahead.reset("clock-ahead")
  }
}
