package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.test.MongoCampBaseServerSuite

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
    val before = value
    try {
      store(before + 1)
      Thread.sleep(ConfigurationRead.CacheDuration.toMillis + 200)
      assertEquals(value, before + 1)
    }
    finally ConfigurationService.updateConfig(key, before)
  }
}
