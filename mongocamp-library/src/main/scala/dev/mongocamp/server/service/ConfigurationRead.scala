package dev.mongocamp.server.service

import com.github.blemale.scaffeine.Scaffeine
import com.typesafe.config
import com.typesafe.config.ConfigFactory
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.model.MongoCampConfigurationExtensions._
import dev.mongocamp.server.service.ConfigurationRead.configCache
import dev.mongocamp.server.service.ConfigurationRegistry.isDefaultConfigsRegistered
import dev.mongocamp.server.service.ConfigurationRegistry.nonPersistentConfigs
import dev.mongocamp.server.service.ConfigurationTypeConverter.toStoredValue
import org.mongodb.scala.bson.Document
import org.mongodb.scala.documentToUntypedDocument
import scala.concurrent.duration._
import scala.util.Try
import sttp.model.StatusCode
trait ConfigurationRead extends LazyLogging {

  private lazy val conf: config.Config = ConfigFactory.load()

  def getConfigValue[A <: Any](key: String): A = {
    getConfig(key).map(_.typedValue[A]()).getOrElse(throw MongoCampException(s"configuration for key $key not found", StatusCode.NotFound))
  }

  def getConfig(key: String): Option[MongoCampConfiguration] = {
    // the others are registered in the database, for that the connection and the prefix of the collections have to be readable
    if (!isDefaultConfigsRegistered)
      registerNonPersistentDefaults(
        ConfigurationRegistry.nonPersistentDefaults.filter(
          setting => nonPersistentConfigs.get(setting.key).isEmpty
        )
      )
    val nonPersistent = nonPersistentConfigs.get(key)
    if (nonPersistent.isDefined) {
      nonPersistent
    }
    else {
      if (!isDefaultConfigsRegistered) {
        logger.debug("the default settings are registered now")
        registerMongoCampServerDefaultConfigs()
      }
      // the environment can change at runtime (system properties)
      val envValue     = loadEnvValue(key)
      val cachedOption = configCache.getIfPresent(key).filter(_.envValue == envValue).map(_.configuration)
      if (cachedOption.isDefined) {
        cachedOption
      }
      else {
        if (envValue.isDefined) checkAndUpdateWithEnv(key)
        loadIntoCache(key, envValue)
      }
    }
  }

  // The values expire at about the same time, so one query reads all of them again. The ones that the environment sets are compared with it, one by one.
  private def loadIntoCache(key: String, envValue: Option[String]): Option[MongoCampConfiguration] = {
    val generation = ConfigurationRead.cacheGeneration
    if (envValue.isDefined) {
      val stored = getConfigFromDatabase(key)
      ConfigurationRead.cacheUnlessChanged(generation, stored.map(CachedConfiguration(envValue, _)).toList)
      stored
    }
    else {
      val documents = ConfigDao().find().resultList()
      val stored    = documents.find(_.getStringValue("key") == key).map(convertDocumentToConfiguration)
      // a broken entry must not affect the other ones
      val others = documents
        .flatMap(
          document => Try(convertDocumentToConfiguration(document)).toOption
        )
        .filter(
          configuration => configuration.key != key && loadEnvValue(configuration.key).isEmpty
        )
      ConfigurationRead.cacheUnlessChanged(generation, (stored.toList ++ others).map(CachedConfiguration(None, _)))
      stored
    }
  }

  def getAllRegisteredConfigurations(): List[MongoCampConfiguration] = {
    val databaseConfigs = ConfigDao()
      .find(Map(), Map("key" -> 1))
      .resultList()
      .map(convertDocumentToConfiguration)
    val response = databaseConfigs ++ nonPersistentConfigs.values
    response.sortBy(_.key)
  }

  private def registerNonPersistentDefaults(settings: List[DefaultSetting]): Unit = settings.foreach(
    setting => registerNonPersistentConfig(setting.key, setting.configType, setting.value)
  )

  def registerMongoCampServerDefaultConfigs(): Unit = {
    registerNonPersistentDefaults(ConfigurationRegistry.nonPersistentDefaults)
    ConfigurationRegistry.isDefaultConfigsRegistered = true
    ConfigDao().createUniqueIndexForField("key").result()

    ConfigurationRegistry.persistentDefaults.foreach(
      setting => {
        registerConfig(setting.key, setting.configType, setting.value, needsRestartForActivation = setting.needsRestartForActivation)
        setting.formerDefault.foreach(replaceFormerDefault(setting.key, _))
      }
    )
  }

  def registerNonPersistentConfig(configKey: String, configType: String, value: Option[Any] = None, comment: String = ""): Boolean = {
    val internalValue = if (value.isDefined) {
      value.get
    }
    else {
      val envValue = loadEnvValue(configKey)
      if (envValue.isDefined) {
        // the other types are read from their text later
        val isBoolean = configType == MongoCampConfiguration.confTypeBoolean || configType == MongoCampConfiguration.confTypeBooleanOption
        if (isBoolean) convertStringToValue(envValue.get, configType, configKey) else envValue.get
      }
      else {
        try {
          val key              = configKey.toLowerCase().replace("_", ".")
          val scalaConfigValue = conf.getValue(key)
          scalaConfigValue.unwrapped()
        }
        catch {
          case _: Exception =>
            null
        }
      }
    }
    val config = convertToDbConfiguration(configKey, configType, Option(internalValue).filterNot(_.toString.isEmpty), comment, needsRestartForActivation = true)
    if (nonPersistentConfigs.putIfAbsent(configKey, config).isDefined) {
      false
    }
    else {
      publishConfigRegisterEvent(persistent = false, configKey, configType, value, comment, config.needsRestartForActivation)
      true
    }
  }

  def registerConfig(
    configKey: String,
    configType: String,
    value: Option[Any] = None,
    comment: String = "",
    needsRestartForActivation: Boolean = false
  ): Boolean = {
    checkEnv(configKey)
    // a stored configuration takes the variable at its first use, a wrong one has to stop the start
    if (ConfigurationTypeConverter.TextTypes.contains(configType)) loadEnvValue(configKey).foreach(convertStringToValue(_, configType, configKey))
    val stored = getConfigFromDatabase(configKey)
    // a plugin whose default was not found has stored an entry without a value
    val withoutValue = value.isDefined && stored.exists(_.value == null)
    if (stored.isEmpty || withoutValue) {
      val dbConfiguration: MongoCampConfiguration = convertToDbConfiguration(configKey, configType, value, comment, needsRestartForActivation)
      val configToInsert: MongoCampConfiguration = {
        try {
          if (value.isEmpty) {
            val key              = configKey.toLowerCase().replace("_", ".")
            val scalaConfigValue = conf.getValue(key)
            dbConfiguration.copy(value = scalaConfigValue.unwrapped())
          }
          else {
            dbConfiguration
          }
        }
        catch {
          case _: Exception =>
            dbConfiguration
        }
      }
      val document = configurationToDocument(configToInsert)
      val acknowledged =
        if (withoutValue) {
          // in one step: another instance can start at the same time
          val response = ConfigDao().updateOne(Map("key" -> configKey, "value" -> null), Document("$set" -> document)).result()
          ConfigurationRead.invalidate(configKey)
          response.wasAcknowledged()
        }
        else ConfigDao().insertOne(document).result().wasAcknowledged()
      publishConfigRegisterEvent(persistent = true, configKey, configType, value, comment, needsRestartForActivation = needsRestartForActivation)
      checkAndUpdateWithEnv(configKey)
      acknowledged
    }
    else {
      false
    }
  }

  /** The defaults are stored in the database, so a new default needs this for existing databases: a stored former default that no update set (`changedAt` is
    * missing) gets the current default.
    */
  private[service] def replaceFormerDefault(configKey: String, formerDefault: Any): Unit = {
    if (loadEnvValue(configKey).isEmpty) {
      val currentDefault = conf.getValue(configKey.toLowerCase().replace("_", ".")).unwrapped()
      val filter         = Map("key" -> configKey, "value" -> formerDefault, ConfigurationRead.ChangedAtField -> Map("$exists" -> false))
      ConfigDao().updateOne(documentFromScalaMap(filter), documentFromScalaMap(Map("$set" -> Map("value" -> currentDefault)))).result()
      ConfigurationRead.invalidate(configKey)
    }
  }

  private def configurationToDocument(configToInsert: MongoCampConfiguration): Document = {
    val document = documentFromScalaMap(
      Map(
        "key"                       -> configToInsert.key,
        "value"                     -> configToInsert.value,
        "configType"                -> configToInsert.configType,
        "comment"                   -> configToInsert.comment,
        "needsRestartForActivation" -> configToInsert.needsRestartForActivation
      )
    )
    document
  }

  private def checkEnv(key: String): Unit =
    loadEnvValue(key)
      .flatMap(ProtectiveSettings.problemOfText(key, _))
      .foreach(
        problem => throw MongoCampException(problem, StatusCode.PreconditionFailed)
      )

  private[service] def checkAndUpdateWithEnv(key: String): Unit = {
    getConfigFromDatabase(key).foreach(
      dbConfig => {
        checkEnv(key)
        loadEnvValue(key)
          .map(
            s => convertStringToValue(s, dbConfig.configType, key)
          )
          .map(
            envConfigValue => {
              val storedValue = toStoredValue(envConfigValue, dbConfig.configType)
              if (dbConfig.value == null || toStoredValue(dbConfig.value, dbConfig.configType) != storedValue) {
                val mongoCampConfiguration = dbConfig.copy(value = storedValue, comment = "updated by env")
                val replaceResult          = ConfigDao().replaceOne(Map("key" -> key), configurationToDocument(mongoCampConfiguration)).result()
                ConfigurationRead.invalidate(key)
                publishConfigUpdateEvent(key, envConfigValue, dbConfig.value, "checkAndUpdateWithEnv")
                replaceResult.wasAcknowledged()
              }
            }
          )
      }
    )
  }

  private[service] def getConfigFromDatabase(key: String): Option[MongoCampConfiguration] = {
    ConfigDao()
      .find(Map("key" -> key))
      .resultOption()
      .map(convertDocumentToConfiguration)
  }

  private def convertDocumentToConfiguration(d: Document): MongoCampConfiguration = {
    MongoCampConfiguration(
      d.getStringValue("key"),
      d.getValue("value"),
      d.getStringValue("configType"),
      d.getStringValue("comment"),
      d.getBoolean("needsRestartForActivation")
    )
  }

  private[service] def convertToDbConfiguration(
    configKey: String,
    configType: String,
    value: Option[Any] = None,
    comment: String = "",
    needsRestartForActivation: Boolean = false
  ): MongoCampConfiguration = ConfigurationTypeConverter.convertToDbConfiguration(configKey, configType, value, comment, needsRestartForActivation)

  private[service] def convertStringToValue(stringValue: String, configType: String, key: String = ""): Any =
    ConfigurationTypeConverter.convertStringToValue(stringValue, configType, key)

  protected def loadEnvValue(key: String): Option[String] = {
    val envSetting = System.getenv(key)
    if (envSetting != null && !"".equalsIgnoreCase(envSetting.trim)) {
      Some(envSetting)
    }
    else {
      val propertySetting = System.getProperty(key)
      if (propertySetting != null && !"".equalsIgnoreCase(propertySetting.trim)) {
        Some(propertySetting)
      }
      else {
        None
      }
    }
  }

  protected def publishConfigUpdateEvent(key: String, newValue: Any, oldValue: Any, callingMethod: String): Unit
  protected def publishConfigRegisterEvent(
    persistent: Boolean,
    configKey: String,
    configType: String,
    value: Option[Any],
    comment: String,
    needsRestartForActivation: Boolean
  ): Unit

}

object ConfigurationRead extends ConfigurationCache {

  /** Set by an update, missing for a stored default. */
  private[service] val ChangedAtField = "changedAt"

  def noPublishReader = new ConfigurationRead {
    override protected def publishConfigUpdateEvent(key: String, newValue: Any, oldValue: Any, callingMethod: String): Unit = {}

    override protected def publishConfigRegisterEvent(
      persistent: Boolean,
      configKey: String,
      configType: String,
      value: Option[Any],
      comment: String,
      needsRestartForActivation: Boolean
    ): Unit = {}
  }

}
