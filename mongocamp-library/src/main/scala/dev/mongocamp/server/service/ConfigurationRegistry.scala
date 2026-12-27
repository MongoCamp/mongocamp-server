package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations._
import dev.mongocamp.server.model.MongoCampConfiguration
import scala.collection.concurrent.TrieMap

private[service] case class DefaultSetting(
  key: String,
  configType: String,
  value: Option[Any] = None,
  needsRestartForActivation: Boolean = false,
  formerDefault: Option[Any] = None
)

/** The settings of the server and the state of their registration. The order of the lists is the order of the registration. */
private[service] object ConfigurationRegistry {

  // every request reads it, a plugin can register or remove a setting at the same time
  val nonPersistentConfigs: TrieMap[String, MongoCampConfiguration] = TrieMap[String, MongoCampConfiguration]()

  @volatile var isDefaultConfigsRegistered: Boolean = false

  val nonPersistentDefaults: List[DefaultSetting] = List(
    DefaultSetting(ConfigKeyConnectionUri, MongoCampConfiguration.confTypeStringOption),
    DefaultSetting(ConfigKeyConnectionHost, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyConnectionPort, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyConnectionDatabase, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyConnectionUsername, MongoCampConfiguration.confTypeStringOption),
    DefaultSetting(ConfigKeyConnectionPassword, MongoCampConfiguration.confTypeStringOption),
    DefaultSetting(ConfigKeyConnectionAuthDb, MongoCampConfiguration.confTypeString, Some("admin")),
    DefaultSetting(ConfigKeyAuthPrefix, MongoCampConfiguration.confTypeString, Some("mc_")),
    DefaultSetting(ConfigKeyPluginsAllowHttp, MongoCampConfiguration.confTypeBoolean),
    DefaultSetting(ConfigKeyPluginsPublicRepositories, MongoCampConfiguration.confTypeBoolean),
    DefaultSetting(ConfigKeyPluginsLoadTimeout, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyAuthAdminPassword, MongoCampConfiguration.confTypeStringOption),
    DefaultSetting(ConfigKeyAuthUsers, MongoCampConfiguration.confTypeStringList),
    DefaultSetting(ConfigKeyAuthRoles, MongoCampConfiguration.confTypeStringList)
  )

  private val corsHeadersAllowedOfVersion1 = List("Authorization", "Content-Type", "X-Requested-With", "X-AUTH-APIKEY")
  private val corsHeadersExposedOfVersion1 = List(
    "Content-Type",
    "x-pagination-rows-per-page",
    "x-pagination-current-page",
    "x-pagination-count-rows",
    "x-pagination-count-pages",
    "x-request-id"
  )

  // def: every registration needs a new random secret
  def persistentDefaults: List[DefaultSetting] = List(
    DefaultSetting(ConfigKeyServerInterface, MongoCampConfiguration.confTypeString, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyServerPort, MongoCampConfiguration.confTypeLong, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyAggregationStagesDenied, MongoCampConfiguration.confTypeStringList),
    DefaultSetting(ConfigKeyPluginsIgnored, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyPluginsUrls, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyPluginsDirectory, MongoCampConfiguration.confTypeString, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyPluginsModules, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyPluginsMavenRepositories, MongoCampConfiguration.confTypeStringList, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyHttpClientHeaders, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyAuthHandler, MongoCampConfiguration.confTypeString, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyAuthSecret, MongoCampConfiguration.confTypeString, Some(SecureRandomText.alphanumeric(32))),
    DefaultSetting(ConfigKeyAuthApiKeyLength, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyAuthPasswordMinLength, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyAuthCacheDb, MongoCampConfiguration.confTypeBoolean),
    DefaultSetting(ConfigKeyAuthExpiringDuration, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyAuthRefreshGraceDuration, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyAuthGrantDeniedStatus, MongoCampConfiguration.confTypeLong, formerDefault = Some(401L)),
    DefaultSetting(ConfigKeyAuthRevalidateDuration, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyAuthTokensMaxPerUser, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyRateLimitStore, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyRateLimitLogin, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyRateLimitLoginAddress, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyRateLimitLoginUser, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyAuthSessionMaxDuration, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyRateLimitTrustedProxyCount, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyRateLimitTrustedProxies, MongoCampConfiguration.confTypeStringList),
    DefaultSetting(ConfigKeyFilterTimeZone, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyFileUploadMaxBytes, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyFileUploadMemoryMaxBytes, MongoCampConfiguration.confTypeLong, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyFileDownloadMemoryMaxBytes, MongoCampConfiguration.confTypeLong, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyFileTransferWaitDefault, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyFileTransferWaitMax, MongoCampConfiguration.confTypeDuration, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyFileTransferWaitingMax, MongoCampConfiguration.confTypeLong, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyImportMaxBytes, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyPagingMaxRows, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyPagingMaxBytes, MongoCampConfiguration.confTypeLong),
    DefaultSetting(ConfigKeyRequestMemoryMaxBytes, MongoCampConfiguration.confTypeLong, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyFilterOperatorsDenied, MongoCampConfiguration.confTypeStringList),
    DefaultSetting(ConfigKeyQueryMaxTime, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyExportMaxTime, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyAuthBearer, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyAuthBasic, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyAuthToken, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyFileHandler, MongoCampConfiguration.confTypeString, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyFileCache, MongoCampConfiguration.confTypeString),
    DefaultSetting(ConfigKeyFileLinkMaxDuration, MongoCampConfiguration.confTypeDuration),
    DefaultSetting(ConfigKeyCorsHeadersAllowed, MongoCampConfiguration.confTypeStringList, formerDefault = Some(corsHeadersAllowedOfVersion1)),
    DefaultSetting(ConfigKeyCorsHeadersExposed, MongoCampConfiguration.confTypeStringList, formerDefault = Some(corsHeadersExposedOfVersion1)),
    DefaultSetting(ConfigKeyCorsOriginsAllowed, MongoCampConfiguration.confTypeStringList),
    DefaultSetting(ConfigKeyDocsSwagger, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true),
    DefaultSetting(ConfigKeyOpenApi, MongoCampConfiguration.confTypeBoolean, needsRestartForActivation = true)
  )

}
