package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ConfigurationValueService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt

class ConnectionSettingSuite extends MongoCampBaseServerSuite {
  override protected def onlyServerInProcess: Boolean = true

  test("CONNECTION_URI: options of the uri are used, the name of the application and the pool are the ones of the server") {
    val config = MongoDatabase.configOfUri("mongodb://user:p%40ss@a.example:27018,b.example/data?replicaSet=rs0&tls=true&authSource=admin")
    val used   = config.clientSettings
    assertEquals(config.database, "data")
    assertEquals(used.getSslSettings.isEnabled, true)
    assertEquals(used.getClusterSettings.getRequiredReplicaSetName, "rs0")
    assertEquals(used.getClusterSettings.getHosts.size(), 2)
    assertEquals((used.getCredential.getUserName, used.getCredential.getSource), ("user", "admin"))
    assert(used.getApplicationName.startsWith("mongocamp"), used.getApplicationName)
    assert(!config.toString.contains("p@ss"), config.toString)
  }

  test("CONNECTION_URI: the server reaches its database with it") {
    val port     = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyConnectionPort)
    val provider = DatabaseProvider(MongoDatabase.configOfUri(s"mongodb://localhost:$port/test"))
    try assert(provider.collectionNames().contains(MongoDatabase.CollectionNameUsers))
    finally provider.closeClient()
  }

  test("CONNECTION_URI: without the name of the database it is refused, the API never shows it") {
    assertEquals(MongoDatabase.checkedUri(" "), None)
    assertEquals(MongoDatabase.checkedUri("mongodb://localhost/data"), Some("mongodb://localhost/data"))
    val error = intercept[MongoCampException](MongoDatabase.checkedUri("mongodb://user:secret@localhost:27017"))
    assert(!error.getMessage.contains("secret"))
    val notEncoded = intercept[MongoCampException](MongoDatabase.checkedUri("mongodb://user:sec/ret@localhost:27017/data"))
    assert(!notEncoded.getMessage.contains("sec/") && !notEncoded.getMessage.contains("user"), notEncoded.getMessage)
    assertEquals(ConfigurationValueService.masked(DefaultConfigurations.ConfigKeyConnectionUri, "mongodb://user:secret@a/b"), ConfigurationValueService.Mask)
  }

  test("a boolean setting that is not stored takes the text of its variable") {
    val key = "TEST_NOT_STORED_BOOLEAN"
    try
      List("false" -> false, "true" -> true).foreach {
        (text, value) =>
          System.setProperty(key, text)
          ConfigurationService.registerNonPersistentConfig(key, MongoCampConfiguration.confTypeBoolean)
          assertEquals(ConfigurationService.getConfigValue[Boolean](key), value)
          ConfigurationService.removeConfig(key)
      }
    finally System.clearProperty(key)
  }

  test("a default of a plugin replaces an entry without a value, not one with a value") {
    val key = "TEST_PLUGIN_STEP"
    ConfigurationService.removeConfig(key)
    // no default is found: like a reference.conf in the jar of a plugin
    ConfigurationService.registerConfig(key, MongoCampConfiguration.confTypeDuration)
    intercept[Exception](ConfigurationService.getConfigValue[Duration](key).toMillis)
    ConfigurationService.registerConfig(key, MongoCampConfiguration.confTypeDuration, Option(60.minutes))
    assertEquals(ConfigurationService.getConfigValue[Duration](key), 60.minutes)
    ConfigurationService.registerConfig(key, MongoCampConfiguration.confTypeDuration, Option(5.minutes))
    assertEquals(ConfigurationService.getConfigValue[Duration](key), 60.minutes)
    ConfigurationService.removeConfig(key)
  }
}
