package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.ConfigDao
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
}
