package dev.mongocamp.server.service

import com.github.blemale.scaffeine.Scaffeine
import com.typesafe.config
import com.typesafe.config.ConfigFactory
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations._
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.model.MongoCampConfigurationExtensions._
import dev.mongocamp.server.service.ConfigurationRead.configCache
import dev.mongocamp.server.service.ConfigurationRead.isDefaultConfigsRegistered
import dev.mongocamp.server.service.ConfigurationRead.nonPersistentConfigs
import dev.mongocamp.server.service.ConfigurationRead.CachedConfiguration
import io.circe.parser.decode
import io.circe.Decoder
import org.mongodb.scala.bson.Document
import org.mongodb.scala.documentToUntypedDocument
import scala.collection.mutable
import scala.concurrent.duration._
import scala.util.Try
import sttp.model.StatusCode
trait ConfigurationRead extends LazyLogging {

  private lazy val conf: config.Config = ConfigFactory.load()

  def getConfigValue[A <: Any](key: String): A = {
    getConfig(key).map(_.typedValue[A]()).getOrElse(throw MongoCampException(s"configuration for key $key not found", StatusCode.NotFound))
  }

  def getConfig(key: String): Option[MongoCampConfiguration] = {
    if (!isDefaultConfigsRegistered) {
      println("configuration should registered")
      registerMongoCampServerDefaultConfigs()
    }
    if (nonPersistentConfigs.contains(key)) {
      nonPersistentConfigs.get(key)
    }
    else {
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

  def registerMongoCampServerDefaultConfigs(): Unit = {

    registerNonPersistentConfig(ConfigKeyConnectionHost, MongoCampConfiguration.confTypeString)
    registerNonPersistentConfig(ConfigKeyConnectionPort, MongoCampConfiguration.confTypeLong)
    registerNonPersistentConfig(ConfigKeyConnectionDatabase, MongoCampConfiguration.confTypeString)
    registerNonPersistentConfig(ConfigKeyConnectionUsername, MongoCampConfiguration.confTypeStringOption)
    registerNonPersistentConfig(ConfigKeyConnectionPassword, MongoCampConfiguration.confTypeStringOption)
    registerNonPersistentConfig(ConfigKeyConnectionAuthDb, MongoCampConfiguration.confTypeString, Some("admin"))
    registerNonPersistentConfig(ConfigKeyAuthPrefix, MongoCampConfiguration.confTypeString, Some("mc_"))
    registerNonPersistentConfig(ConfigKeyPluginsAllowHttp, MongoCampConfiguration.confTypeBoolean)
    registerNonPersistentConfig(ConfigKeyPluginsLoadTimeout, MongoCampConfiguration.confTypeDuration)
    registerNonPersistentConfig(ConfigKeyAuthAdminPassword, MongoCampConfiguration.confTypeStringOption)
    registerNonPersistentConfig(ConfigKeyAuthUsers, MongoCampConfiguration.confTypeStringList)
    registerNonPersistentConfig(ConfigKeyAuthRoles, MongoCampConfiguration.confTypeStringList)

    isDefaultConfigsRegistered = true
    ConfigDao().createUniqueIndexForField("key").result()

    registerConfig(ConfigKeyServerInterface, MongoCampConfiguration.confTypeString, needsRestartForActivation = true)
    registerConfig(ConfigKeyServerPort, MongoCampConfiguration.confTypeLong, needsRestartForActivation = true)

    registerConfig(ConfigKeyAggregationStagesDenied, MongoCampConfiguration.confTypeStringList)
    registerConfig(ConfigKeyPluginsIgnored, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true)
    registerConfig(ConfigKeyPluginsUrls, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true)
    registerConfig(ConfigKeyPluginsDirectory, MongoCampConfiguration.confTypeString, needsRestartForActivation = true)
    registerConfig(ConfigKeyPluginsModules, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true)
    registerConfig(ConfigKeyPluginsMavenRepositories, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true)

    registerConfig(ConfigKeyHttpClientHeaders, MongoCampConfiguration.confTypeString)

    registerConfig(ConfigKeyAuthHandler, MongoCampConfiguration.confTypeString, needsRestartForActivation = true)
    registerConfig(ConfigKeyAuthSecret, MongoCampConfiguration.confTypeString, Some(SecureRandomText.alphanumeric(32)))
    registerConfig(ConfigKeyAuthApiKeyLength, MongoCampConfiguration.confTypeLong)
    registerConfig(ConfigKeyAuthCacheDb, MongoCampConfiguration.confTypeBoolean)
    registerConfig(ConfigKeyAuthExpiringDuration, MongoCampConfiguration.confTypeDuration)
    registerConfig(ConfigKeyAuthRefreshGraceDuration, MongoCampConfiguration.confTypeDuration)
    registerConfig(ConfigKeyAuthGrantDeniedStatus, MongoCampConfiguration.confTypeLong)
    replaceFormerDefault(ConfigKeyAuthGrantDeniedStatus, 401L)
    registerConfig(ConfigKeyAuthRevalidateDuration, MongoCampConfiguration.confTypeDuration)
    registerConfig(ConfigKeyAuthTokensMaxPerUser, MongoCampConfiguration.confTypeLong)
    registerConfig(ConfigKeyRateLimitStore, MongoCampConfiguration.confTypeString)
    registerConfig(ConfigKeyRateLimitLogin, MongoCampConfiguration.confTypeString)
    registerConfig(ConfigKeyRateLimitLoginAddress, MongoCampConfiguration.confTypeString)
    registerConfig(ConfigKeyRateLimitLoginUser, MongoCampConfiguration.confTypeString)
    registerConfig(ConfigKeyAuthSessionMaxDuration, MongoCampConfiguration.confTypeDuration)
    registerConfig(ConfigKeyRateLimitTrustedProxyCount, MongoCampConfiguration.confTypeLong)
    registerConfig(ConfigKeyRateLimitTrustedProxies, MongoCampConfiguration.confTypeStringList)
    registerConfig(ConfigKeyFilterTimeZone, MongoCampConfiguration.confTypeString)
    registerConfig(ConfigKeyFileUploadMaxBytes, MongoCampConfiguration.confTypeLong)
    registerConfig(ConfigKeyImportMaxBytes, MongoCampConfiguration.confTypeLong)
    registerConfig(ConfigKeyPagingMaxRows, MongoCampConfiguration.confTypeLong)
    registerConfig(ConfigKeyFilterOperatorsDenied, MongoCampConfiguration.confTypeStringList)
    registerConfig(ConfigKeyQueryMaxTime, MongoCampConfiguration.confTypeDuration)
    registerConfig(ConfigKeyExportMaxTime, MongoCampConfiguration.confTypeDuration)

    registerConfig(ConfigKeyAuthBearer, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true)
    registerConfig(ConfigKeyAuthBasic, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true)
    registerConfig(ConfigKeyAuthToken, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true)

    registerConfig(ConfigKeyFileHandler, MongoCampConfiguration.confTypeString, needsRestartForActivation = true)
    registerConfig(ConfigKeyFileCache, MongoCampConfiguration.confTypeString)

    registerConfig(ConfigKeyCorsHeadersAllowed, MongoCampConfiguration.confTypeStringList)
    registerConfig(ConfigKeyCorsHeadersExposed, MongoCampConfiguration.confTypeStringList)
    registerConfig(ConfigKeyCorsOriginsAllowed, MongoCampConfiguration.confTypeStringList)

    registerConfig(ConfigKeyDocsSwagger, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true)
    registerConfig(ConfigKeyOpenApi, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true)

  }

  def registerNonPersistentConfig(configKey: String, configType: String, value: Option[Any] = None, comment: String = ""): Boolean = {
    val internalValue = if (value.isDefined) {
      value.get
    }
    else {
      val envValue = loadEnvValue(configKey)
      if (envValue.isDefined) {
        envValue.get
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
    if (nonPersistentConfigs.keys.toList.contains(configKey)) {
      false
    }
    else {
      nonPersistentConfigs.put(configKey, config)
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
    if (ConfigurationRead.TextTypes.contains(configType)) loadEnvValue(configKey).foreach(convertStringToValue(_, configType, configKey))
    if (getConfigFromDatabase(configKey).isEmpty) {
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
      val document       = configurationToDocument(configToInsert)
      val insertResponse = ConfigDao().insertOne(document).result()
      publishConfigRegisterEvent(persistent = true, configKey, configType, value, comment, needsRestartForActivation = needsRestartForActivation)
      checkAndUpdateWithEnv(configKey)
      insertResponse.wasAcknowledged()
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

  /** A duration is stored as its text: `15s` and `15 seconds` are the same. */
  private def toStoredValue(value: Any, configType: String): Any = value match {
    case duration: Duration => duration.toString
    case text: String if configType.toLowerCase.contains(MongoCampConfiguration.confTypeDuration.toLowerCase) =>
      Try(Duration(text).toString).getOrElse(text)
    case list: List[_]      => list.map(toStoredValue(_, configType))
    case option: Option[_]  => option.map(toStoredValue(_, configType))
    case other              => other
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
  ): MongoCampConfiguration = {
    val invalidConfListInt = "List[Int]"
    val invalidConfInt     = "Int"

    var internalValueType = configType
    if (configType.equalsIgnoreCase(invalidConfInt)) {
      internalValueType = MongoCampConfiguration.confTypeLong
    }
    else {
      if (configType.equalsIgnoreCase(invalidConfListInt)) {
        internalValueType = MongoCampConfiguration.confTypeLongList
      }
    }
    val isIntType = configType.equalsIgnoreCase(invalidConfInt) || configType.toLowerCase.contains(invalidConfInt.toLowerCase)
    val isLongType =
      configType.equalsIgnoreCase(MongoCampConfiguration.confTypeLong) || configType.toLowerCase.contains(MongoCampConfiguration.confTypeLong.toLowerCase)
    val isDoubleType =
      configType.equalsIgnoreCase(MongoCampConfiguration.confTypeDouble) || configType.toLowerCase.contains(MongoCampConfiguration.confTypeDouble.toLowerCase)
    val isDurationType =
      configType.equalsIgnoreCase(MongoCampConfiguration.confTypeDuration) || configType.toLowerCase.contains(
        MongoCampConfiguration.confTypeDuration.toLowerCase
      )
    var configValue = value
    if (value.isDefined) {
      value.get match {
        case l: List[_] =>
          if (l.isEmpty) {
            internalValueType = MongoCampConfiguration.confTypeStringList
          }
          else {
            l.head match {
              case s: String =>
                internalValueType = MongoCampConfiguration.confTypeStringList
                if (isIntType || isLongType) {
                  configValue = Some(l.map(_.toString.toLong))
                  internalValueType = MongoCampConfiguration.confTypeLongList
                }
                if (isDoubleType) {
                  configValue = Some(l.map(_.toString.toDouble))
                  internalValueType = MongoCampConfiguration.confTypeDoubleList
                }
                if (isDurationType) {
                  configValue = Some(l.map(_.toString).map(Duration(_)))
                  internalValueType = MongoCampConfiguration.confTypeDurationList
                }
              case _: Boolean =>
                internalValueType = MongoCampConfiguration.confTypeBooleanList
              case _: Double =>
                internalValueType = MongoCampConfiguration.confTypeDoubleList
              case _: Long =>
                internalValueType = MongoCampConfiguration.confTypeLongList
              case _: Int =>
                internalValueType = MongoCampConfiguration.confTypeLongList
              case _: Duration =>
                internalValueType = MongoCampConfiguration.confTypeDurationList
                configValue = Some(l.map(_.asInstanceOf[Duration].toString))
            }
          }
        case o: Option[_] =>
          if (o.isEmpty) {
            internalValueType = MongoCampConfiguration.confTypeStringOption
          }
          else {
            o.head match {
              case s: String =>
                internalValueType = MongoCampConfiguration.confTypeStringOption
                if (isIntType || isLongType) {
                  configValue = Some(o.map(_.toString.toLong))
                  internalValueType = MongoCampConfiguration.confTypeLongOption
                }
                if (isDoubleType) {
                  configValue = Some(o.map(_.toString.toDouble))
                  internalValueType = MongoCampConfiguration.confTypeDoubleOption
                }
              case _: Boolean =>
                internalValueType = MongoCampConfiguration.confTypeBooleanOption
              case _: Double =>
                internalValueType = MongoCampConfiguration.confTypeDoubleOption
              case _: Long =>
                internalValueType = MongoCampConfiguration.confTypeLongOption
              case _: Int =>
                internalValueType = MongoCampConfiguration.confTypeLongOption
              case _: Duration =>
                internalValueType = MongoCampConfiguration.confTypeDurationOption
                configValue = Some(o.map(_.asInstanceOf[Duration].toString))
            }
          }
        case s: String =>
          internalValueType = MongoCampConfiguration.confTypeString
          if (isIntType || isLongType) {
            configValue = s.toLongOption
            internalValueType = MongoCampConfiguration.confTypeLong
          }
          if (isDoubleType) {
            configValue = s.toDoubleOption
            internalValueType = MongoCampConfiguration.confTypeDouble
          }
          if (isDurationType) {
            configValue = Try(Duration(s)).toOption
            internalValueType = MongoCampConfiguration.confTypeDuration
          }
        case _: Boolean =>
          internalValueType = MongoCampConfiguration.confTypeBoolean
        case _: Double =>
          internalValueType = MongoCampConfiguration.confTypeDouble
        case _: Long =>
          internalValueType = MongoCampConfiguration.confTypeLong
        case _: Int =>
          internalValueType = MongoCampConfiguration.confTypeLong
        case duration: Duration =>
          internalValueType = MongoCampConfiguration.confTypeDuration
          configValue = Some(duration.toString)
        case _ =>
      }
    }

    def generateConfigurationInternal: MongoCampConfiguration = {
      var configurationValue = configValue.getOrElse(None)
      if (configurationValue.isInstanceOf[Some[_]]) {
        configurationValue = configurationValue.asInstanceOf[Some[_]].get
      }
      val dbConfiguration =
        MongoCampConfiguration(key = configKey, value = configurationValue, configType = internalValueType, comment = s"$comment", needsRestartForActivation)
      if (dbConfiguration.validate) {
        dbConfiguration
      }
      else {
        throw MongoCampException(s"invalid configuration type $configType", StatusCode.PreconditionFailed)
      }
    }

    if (configType.equalsIgnoreCase(internalValueType) || isIntType) {
      generateConfigurationInternal
    }
    else {
      if (configType.toLowerCase.contains("Option".toLowerCase) || configType.toLowerCase.contains(internalValueType.toLowerCase)) {
        val configValue = generateConfigurationInternal
        if (!configValue.value.isInstanceOf[Option[_]]) {
          val myConfType = if (configValue.configType.toLowerCase.contains("Option".toLowerCase)) {
            configValue.configType
          }
          else {
            s"Option[${configValue.configType}]"
          }
          configValue.copy(value = Option(configValue.value), configType = myConfType)
        }
        else {
          configValue
        }
      }
      else {
        throw MongoCampException(s"invalid configuration value $configValue for type $configType", StatusCode.PreconditionFailed)
      }
    }
  }

  private[service] def convertStringToValue(stringValue: String, configType: String, key: String = ""): Any = {
    val text           = stringValue.trim
    def notConvertible = throw MongoCampException(s"the value of $key is not valid, it has to be a $configType", StatusCode.PreconditionFailed)
    def list[A: Decoder]: List[A] = decode[List[A]](text).getOrElse(
      throw MongoCampException(s"""the value of $key is not valid, it has to be a JSON list, for example ["a", "b"]""", StatusCode.PreconditionFailed)
    )
    def duration(value: String): Duration = Try(Duration(value)).getOrElse(notConvertible)

    configType match {
      case MongoCampConfiguration.confTypeStringList   => list[String]
      case MongoCampConfiguration.confTypeBooleanList  => list[Boolean]
      case MongoCampConfiguration.confTypeDoubleList   => list[Double]
      case MongoCampConfiguration.confTypeLongList     => list[Long]
      case MongoCampConfiguration.confTypeDurationList => list[String].map(duration)
      case MongoCampConfiguration.confTypeString       => stringValue
      case MongoCampConfiguration.confTypeBoolean      => text.toBooleanOption.getOrElse(false)
      case MongoCampConfiguration.confTypeDouble       => text.toDoubleOption.getOrElse(notConvertible)
      case MongoCampConfiguration.confTypeLong         => text.toLongOption.getOrElse(notConvertible)
      case MongoCampConfiguration.confTypeDuration     => duration(text)
    }

  }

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

object ConfigurationRead {

  /** The types that `convertStringToValue` knows. */
  private val TextTypes = Set(
    MongoCampConfiguration.confTypeStringList,
    MongoCampConfiguration.confTypeBooleanList,
    MongoCampConfiguration.confTypeDoubleList,
    MongoCampConfiguration.confTypeLongList,
    MongoCampConfiguration.confTypeDurationList,
    MongoCampConfiguration.confTypeString,
    MongoCampConfiguration.confTypeBoolean,
    MongoCampConfiguration.confTypeDouble,
    MongoCampConfiguration.confTypeLong,
    MongoCampConfiguration.confTypeDuration
  )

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

  private[service] val nonPersistentConfigs: mutable.Map[String, MongoCampConfiguration] = mutable.Map[String, MongoCampConfiguration]()

  private[service] case class CachedConfiguration(envValue: Option[String], configuration: MongoCampConfiguration)

  /** So long another instance can use the former value of a changed configuration. */
  private[service] val CacheDuration = 15.seconds

  private[service] val configCache = Scaffeine().recordStats().expireAfterWrite(CacheDuration).build[String, CachedConfiguration]()

  private var generation = 0L

  private[service] def cacheGeneration: Long = synchronized(generation)

  private[service] def invalidate(key: String): Unit = synchronized {
    generation += 1
    configCache.invalidate(key)
  }

  // a value that was read before a change must not get into the cache after it
  private[service] def cacheUnlessChanged(readAt: Long, configurations: List[CachedConfiguration]): Unit = synchronized {
    if (readAt == generation)
      configurations.foreach(
        cached => configCache.put(cached.configuration.key, cached)
      )
  }

  private var isDefaultConfigsRegistered: Boolean = false

}
