package dev.mongocamp.server.plugin.requestlogging.plugin

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.plugin.requestlogging.client.api.TestEndpointApi
import dev.mongocamp.server.plugin.requestlogging.database.RequestLoggingDatabase
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.mongodb.scala.bson.BsonDocument
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt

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
    RequestLoggingDatabase.applyRetention(30.days)
    assertEquals(retentionSeconds, Some(30.days.toSeconds))
  }
}
