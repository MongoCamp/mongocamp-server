package dev.mongocamp.server.test

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.service.ConfigurationRead

/** The tests delete all collections of the MongoDB at localhost:4711. That may be the one of a developer, so they only start with an empty one or with one that
  * was used by tests before.
  */
object TestDatabaseGuard {

  val AllowVariable = "MONGOCAMP_TEST_DELETE_DATA"

  private var checked = false

  def check(databasesToIgnore: List[String]): Unit = synchronized {
    if (!checked) {
      val provider = MongoDatabase.databaseProvider
      val marker   = provider.dao("admin:mongocamp_tests")
      val prefix   = ConfigurationRead.noPublishReader.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val collections = provider.databaseNames
        .filterNot(databasesToIgnore.contains)
        .flatMap(
          db =>
            provider
              .collectionNames(db)
              .filterNot(_.startsWith(prefix))
              .map(
                name => s"$db.$name"
              )
        )
      // a plugin can write to a new container before this check
      val ownContainer = MongoTestServer.isOwnContainer(
        MongoDatabase.connectionUri,
        ConfigurationRead.noPublishReader.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionHost),
        ConfigurationRead.noPublishReader.getConfigValue[Long](DefaultConfigurations.ConfigKeyConnectionPort)
      )
      requireTestDatabase(ownContainer || marker.count().result() > 0, collections, sys.env.get(AllowVariable).contains("true"))
      if (marker.count().result() == 0) marker.insertOne(Map("usedByTests" -> true)).result()
      checked = true
    }
  }

  private[test] def requireTestDatabase(usedByTests: Boolean, collections: List[String], allowed: Boolean): Unit =
    if (!usedByTests && !allowed && collections.nonEmpty)
      throw new IllegalStateException(
        s"the tests would delete the data of this MongoDB (${collections.take(5).mkString(", ")}). Use an empty one, or set $AllowVariable=true"
      )
}
