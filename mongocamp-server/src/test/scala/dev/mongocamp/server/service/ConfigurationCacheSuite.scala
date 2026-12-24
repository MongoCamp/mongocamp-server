package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.time.Duration

// a request reads many configurations, each read from the database costs more than the request itself
class ConfigurationCacheSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val key = DefaultConfigurations.ConfigKeyAuthApiKeyLength

  private def value = ConfigurationService.getConfigValue[Long](key)

  private def store(length: Long): Unit = ConfigDao().updateOne(Map("key" -> key), Map("$set" -> Map("value" -> length))).result()

  test("a configuration is read from the memory, an update counts at once") {
    val before = value
    try {
      store(before + 1)
      assertEquals(value, before, "read from the database again")
      ConfigurationService.updateConfig(key, before + 2)
      assertEquals(value, before + 2)
    }
    finally ConfigurationService.updateConfig(key, before)
    assertEquals(value, before)
  }

  test("the change of another instance is seen after the cache duration") {
    val before     = value
    val expiration = ConfigurationRead.configCache.underlying.policy().expireAfterWrite().get()
    assertEquals(expiration.getExpiresAfter.toMillis, ConfigurationRead.CacheDuration.toMillis)
    try {
      // the test does not wait for the 15 seconds
      expiration.setExpiresAfter(Duration.ofMillis(200))
      store(before + 1)
      Thread.sleep(300)
      assertEquals(value, before + 1)
    }
    finally {
      expiration.setExpiresAfter(Duration.ofMillis(ConfigurationRead.CacheDuration.toMillis))
      ConfigurationService.updateConfig(key, before)
    }
  }

  test("one query reads all configurations again, a value that was read before a change is not used") {
    val other       = DefaultConfigurations.ConfigKeyAuthTokensMaxPerUser
    val before      = value
    val otherBefore = ConfigurationService.getConfigValue[Long](other)
    try {
      ConfigurationRead.configCache.invalidateAll()
      value
      assert(ConfigurationRead.configCache.getIfPresent(other).isDefined)
      val generation = ConfigurationRead.cacheGeneration
      val former     = ConfigurationRead.configCache.getIfPresent(key).toList
      ConfigurationService.updateConfig(key, before + 1)
      ConfigurationRead.cacheUnlessChanged(generation, former)
      assertEquals(value, before + 1)
      // a broken entry does not affect the other ones, the environment comes first
      ConfigDao().insertOne(org.mongodb.scala.bson.collection.immutable.Document("key" -> "BROKEN_CONFIGURATION")).result()
      System.setProperty(other, "77")
      ConfigurationRead.configCache.invalidateAll()
      assertEquals(value, before + 1)
      assertEquals(ConfigurationService.getConfigValue[Long](other), 77L)
    }
    finally {
      System.clearProperty(other)
      ConfigurationService.updateConfig(other, otherBefore)
      ConfigDao().deleteMany(Map("key" -> "BROKEN_CONFIGURATION")).result()
      ConfigurationService.updateConfig(key, before)
    }
  }

  test("a duration of the environment is written once") {
    val key = "CONFIGURATION_CACHE_DURATION"
    ConfigurationService.registerConfig(key, MongoCampConfiguration.confTypeDuration, Some("15s"))
    def comment = ConfigDao().find(Map("key" -> key)).result().getStringValue("comment")
    try {
      System.setProperty(key, "20s")
      ConfigurationRead.noPublishReader.checkAndUpdateWithEnv(key)
      assertEquals(comment, "updated by env")
      ConfigDao().updateOne(Map("key" -> key), Map("$set" -> Map("comment" -> "not written again"))).result()
      ConfigurationRead.noPublishReader.checkAndUpdateWithEnv(key)
      assertEquals(comment, "not written again")
      assertEquals(ConfigurationService.getConfigValue[scala.concurrent.duration.Duration](key), scala.concurrent.duration.Duration("20s"))
    }
    finally {
      System.clearProperty(key)
      ConfigDao().deleteMany(Map("key" -> key)).result()
    }
  }
}
