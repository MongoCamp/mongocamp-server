package dev.mongocamp.server.database

import com.mongodb.connection.ConnectionPoolSettings
import com.mongodb.event.CommandListener
import com.mongodb.event.ConnectionPoolListener
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.database.Secret
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.library.BuildInfo
import dev.mongocamp.server.service.ConfigurationRead
import java.util.concurrent.TimeUnit
import org.mongodb.scala.ConnectionString
import org.mongodb.scala.MongoClientSettings
import scala.collection.mutable.ArrayBuffer
import sttp.model.StatusCode

object MongoDatabase extends LazyLogging {

  private lazy val collectionPrefix = {
    val configRead = ConfigurationRead.noPublishReader
    configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
  }
  private lazy val connectionPoolListener: ArrayBuffer[ConnectionPoolListener] = ArrayBuffer()
  private lazy val commandListener: ArrayBuffer[CommandListener]               = ArrayBuffer()

  lazy val CollectionNameConfiguration = s"${collectionPrefix}configuration"
  lazy val CollectionNameUsers         = s"${collectionPrefix}users"
  lazy val CollectionNameRoles         = s"${collectionPrefix}roles"
  lazy val CollectionNameTokenCache    = s"${collectionPrefix}token_cache"
  lazy val CollectionNameRateLimits    = s"${collectionPrefix}rate_limits"
  lazy val CollectionNameJobs          = s"${collectionPrefix}jobs"
  lazy val CollectionNameFileLinks     = s"${collectionPrefix}file_links"

  /** The prefix of the collections of Quartz (quartz.properties), it does not follow `AUTH_PREFIX`. */
  val JobCollectionsPrefix = "mc_jobs_"

  /** The users, roles, configurations and other collections that the server keeps for itself (name without the database). */
  def isServerCollection(name: String): Boolean = isServerCollection(name, collectionPrefix)

  private[server] def isServerCollection(name: String, prefix: String): Boolean = {
    val names = Set(
      CollectionNameConfiguration,
      CollectionNameUsers,
      CollectionNameRoles,
      CollectionNameTokenCache,
      CollectionNameRateLimits,
      CollectionNameJobs,
      CollectionNameFileLinks
    )
    names.contains(name) || name.startsWith(JobCollectionsPrefix) || (prefix.nonEmpty && name.startsWith(prefix))
  }

  @volatile private var _databaseProvider: DatabaseProvider = null

  def registerConnectionPoolListener(listener: ConnectionPoolListener): Unit = {
    connectionPoolListener.+=(listener)
  }
  def registerCommandListener(listener: CommandListener): Unit = {
    commandListener.+=(listener)
  }

  def databaseProvider: DatabaseProvider = {
    val existing = _databaseProvider
    // two requests at the same time must not open two clients
    if (existing != null) existing else synchronized(if (_databaseProvider == null) createNewDatabaseProvider() else _databaseProvider)
  }

  /** A former provider stays open: the collections that were already used keep it. */
  def createNewDatabaseProvider(): DatabaseProvider = synchronized {
    val connection = connectionUri.map(configOfUri).getOrElse(configOfSettings)
    logger.trace(s"Creating new DatabaseProvider with connection: $connection")
    val dbProvider = DatabaseProvider(connection)
    _databaseProvider = dbProvider
    dbProvider
  }

  /** `CONNECTION_URI`, for example for TLS or a replica set. It wins over all other settings of the connection. */
  def connectionUri: Option[String] =
    ConfigurationRead.noPublishReader.getConfigValue[Option[String]](DefaultConfigurations.ConfigKeyConnectionUri).flatMap(checkedUri)

  private def parsed(uri: String): ConnectionString =
    try new ConnectionString(uri)
    catch {
      // without the message of the driver: it can contain a part of a password with special characters that are not encoded
      case _: IllegalArgumentException =>
        throw MongoCampException(
          s"${DefaultConfigurations.ConfigKeyConnectionUri} is no connection string of MongoDB, special characters in the password have to be encoded",
          StatusCode.PreconditionFailed
        )
    }

  private[server] def checkedUri(text: String): Option[String] = {
    val uri = Option(text.trim).filter(_.nonEmpty)
    // the jobs have their own client, both have to use the same database
    uri.filter(parsed(_).getDatabase == null).foreach {
      _ =>
        throw MongoCampException(
          s"${DefaultConfigurations.ConfigKeyConnectionUri} needs the name of the database: mongodb://host:27017/mongocamp",
          StatusCode.PreconditionFailed
        )
    }
    uri
  }

  private val applicationName = s"${BuildInfo.name}/${BuildInfo.version}"

  private[server] def configOfUri(uri: String): MongoConfig = {
    val connectionString = new ConnectionString(uri)
    val settings = MongoClientSettings
      .builder()
      // the defaults of the driver library first, the options of the uri win
      .applyToConnectionPoolSettings(
        (pool: ConnectionPoolSettings.Builder) => {
          pool.maxConnectionIdleTime(MongoConfig.DefaultPoolMaxConnectionIdleTime.toLong, TimeUnit.SECONDS).maxSize(MongoConfig.DefaultPoolMaxSize)
          connectionPoolListener.foreach(pool.addConnectionPoolListener)
        }
      )
      .applyConnectionString(connectionString)
    commandListener.foreach(settings.addCommandListener)
    MongoConfig(connectionString.getDatabase, applicationName = applicationName, customClientSettings = Some(settings.build()))
  }

  private def configOfSettings: MongoConfig = {
    val configRead = ConfigurationRead.noPublishReader
    MongoConfig(
      configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionDatabase),
      configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionHost),
      configRead.getConfigValue[Long](DefaultConfigurations.ConfigKeyConnectionPort).toInt,
      applicationName,
      configRead.getConfigValue[Option[String]](DefaultConfigurations.ConfigKeyConnectionUsername),
      configRead.getConfigValue[Option[String]](DefaultConfigurations.ConfigKeyConnectionPassword).map(Secret(_)),
      configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionAuthDb),
      connectionPoolListener = connectionPoolListener.toList,
      commandListener = commandListener.toList
    )
  }

}
