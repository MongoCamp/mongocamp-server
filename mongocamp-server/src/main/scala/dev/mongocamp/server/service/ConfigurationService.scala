package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.event.config.ConfigRegisterEvent
import dev.mongocamp.server.event.config.ConfigUpdateEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationRead.configCache
import dev.mongocamp.server.service.ConfigurationRead.nonPersistentConfigs

object ConfigurationService extends ConfigurationRead {

  def removeConfig(configKey: String): Boolean = {
    val nonPersistentRemove = nonPersistentConfigs.remove(configKey)
    if (nonPersistentRemove.isEmpty) {
      configCache.invalidate(configKey)
      val deleteResult = ConfigDao().deleteOne(Map("key" -> configKey)).result()
      deleteResult.wasAcknowledged()
    }
    else {
      nonPersistentRemove.nonEmpty
    }
  }

  /** The reasons for which a configuration cannot be updated, as errors of the route. */
  def requireChangeable(key: String): Unit = {
    if (getConfig(key).isEmpty) throw ExistingResourceService.notFound("configuration not found")
    if (nonPersistentConfigs.contains(key)) {
      throw MongoCampException.badRequestException(s"$key cannot be changed at runtime, it is read at the start only")
    }
    if (loadEnvValue(key).isDefined) throw MongoCampException.badRequestException(s"$key is set by the environment and cannot be changed")
  }

  def updateConfig(key: String, value: Any, commentOption: Option[String] = None): Boolean = {
    if (loadEnvValue(key).isEmpty) {
      val dbOption = getConfigFromDatabase(key)
      if (dbOption.isDefined) {
        val newValue               = ConfigurationValueService.valueForUpdate(dbOption.get, value)
        val mongoCampConfiguration = dbOption.get.copy(value = newValue, comment = commentOption.getOrElse(dbOption.get.comment))
        // an update is kept when a default changes, see replaceFormerDefault
        val changedDocument        = Converter.toDocument(mongoCampConfiguration) + (ConfigurationRead.ChangedAtField -> new java.util.Date())
        val replaceResult          = ConfigDao().replaceOne(Map("key" -> key), changedDocument).result()
        configCache.invalidate(key)
        EventSystem.publish(ConfigUpdateEvent(key, newValue, dbOption.get.value, "updateConfig"))
        replaceResult.wasAcknowledged()
      }
      else {
        false
      }
    }
    else {
      false
    }
  }

  override protected def publishConfigUpdateEvent(key: String, newValue: Any, oldValue: Any, callingMethod: String): Unit = {
    EventSystem.publish(ConfigUpdateEvent(key, newValue, oldValue, "checkAndUpdateWithEnv"))
  }

  override protected def publishConfigRegisterEvent(
    persistent: Boolean,
    configKey: String,
    configType: String,
    value: Option[Any],
    comment: String,
    needsRestartForActivation: Boolean
  ): Unit = {
    EventSystem.publish(ConfigRegisterEvent(persistent, configKey, configType, value, comment, needsRestartForActivation))
  }
}
