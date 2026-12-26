package dev.mongocamp.server.plugin.s3

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.service.ConfigurationService
import scala.util.control.NonFatal

/** The settings of the storage. The credentials are not a part of them, they would be in the database: the client reads them from its environment. */
object S3Plugin extends ServerPlugin with LazyLogging {

  /** The value of FILE_HANDLER for this plugin. */
  val HandlerName = "s3"

  lazy val ConfigKeyBucket    = "S3_BUCKET"
  lazy val ConfigKeyRegion    = "S3_REGION"
  lazy val ConfigKeyEndpoint  = "S3_ENDPOINT"
  lazy val ConfigKeyPathStyle = "S3_PATH_STYLE"
  lazy val ConfigKeyPrefix    = "S3_PREFIX"

  override def activate(): Unit = {
    // the defaults are here and not in a reference.conf: that is not found for a plugin of the plugins directory, it has its own class loader
    register(ConfigKeyBucket, MongoCampConfiguration.confTypeString, "")
    register(ConfigKeyRegion, MongoCampConfiguration.confTypeString, "us-east-1")
    register(ConfigKeyEndpoint, MongoCampConfiguration.confTypeString, "")
    register(ConfigKeyPathStyle, MongoCampConfiguration.confTypeBoolean, false)
    register(ConfigKeyPrefix, MongoCampConfiguration.confTypeString, "")
    if (ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyFileHandler).equalsIgnoreCase(HandlerName)) checkStorage()
  }

  private def register(key: String, configType: String, default: Any): Unit =
    ConfigurationService.registerConfig(key, configType, Option(default), needsRestartForActivation = true)

  /** Wrong settings are in the log of the start, and not only with the first file. S3 can be away for a moment, so the server starts anyway. */
  private def checkStorage(): Unit =
    try {
      S3Storage.default.checkAccess()
      logger.info(s"the files are stored in the S3 bucket ${S3Storage.default.bucket}")
    }
    catch {
      case NonFatal(e) => logger.error(s"the S3 storage for the files cannot be used, uploads and downloads will fail: ${e.getMessage}", e)
    }

}
