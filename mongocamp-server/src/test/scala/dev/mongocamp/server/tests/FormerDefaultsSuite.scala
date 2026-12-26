package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.mongodb.scala.bson.Document
import scala.jdk.CollectionConverters._

// the defaults are stored in the database, so a database of 1.x still has the ones of 1.x
class FormerDefaultsSuite extends MongoCampBaseServerSuite {

  private val allowedOfOldVersion = List("Authorization", "Content-Type", "X-Requested-With", "X-AUTH-APIKEY")
  private val exposedOfOldVersion = List(
    "Content-Type",
    "x-pagination-rows-per-page",
    "x-pagination-current-page",
    "x-pagination-count-rows",
    "x-pagination-count-pages",
    "x-request-id"
  )

  private def startWithStored(key: String, value: List[String]): List[String] = {
    val stored = Document("$set" -> Document("value" -> value), "$unset" -> Document("changedAt" -> ""))
    ConfigDao().updateOne(Map("key" -> key), stored).result()
    ConfigurationService.registerMongoCampServerDefaultConfigs()
    // from the database, the cache does not know a change that was made past the server
    ConfigDao().find(Map("key" -> key)).result().toBsonDocument.getArray("value").asScala.map(_.asString().getValue).toList
  }

  test("the allowed CORS headers of 1.x get the headers for parts of a file".tag(ServerInProcess)) {
    val allowed = startWithStored(DefaultConfigurations.ConfigKeyCorsHeadersAllowed, allowedOfOldVersion)
    assertEquals(allowed, allowedOfOldVersion ++ List("Range", "If-Range", "If-None-Match"))
  }

  test("the exposed CORS headers of 1.x get the headers of downloads and of the next page".tag(ServerInProcess)) {
    val exposed = startWithStored(DefaultConfigurations.ConfigKeyCorsHeadersExposed, exposedOfOldVersion)
    assertEquals(exposed.toSet, exposedOfOldVersion.toSet ++ Set("ETag", "Content-Range", "Accept-Ranges", "x-pagination-next"))
  }

  test("own CORS headers are kept".tag(ServerInProcess)) {
    val key = DefaultConfigurations.ConfigKeyCorsHeadersAllowed
    val own = List("Authorization", "X-Own")
    try assertEquals(startWithStored(key, own), own)
    finally startWithStored(key, allowedOfOldVersion)
  }
}
