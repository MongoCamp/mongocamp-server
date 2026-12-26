package dev.mongocamp.server.database

import com.mongodb.event.CommandListener
import com.mongodb.event.ConnectionPoolListener
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.database.Secret
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.library.BuildInfo
import dev.mongocamp.server.service.ConfigurationRead
import scala.collection.mutable.ArrayBuffer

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

  /** The users, roles, configurations and other collections that the server keeps for itself (name without the database). */
  def isServerCollection(name: String): Boolean = {
    val names = Set(CollectionNameConfiguration, CollectionNameUsers, CollectionNameRoles, CollectionNameTokenCache, CollectionNameRateLimits, CollectionNameJobs, CollectionNameFileLinks)
    names.contains(name) || (collectionPrefix.nonEmpty && name.startsWith(collectionPrefix))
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
    val configRead = ConfigurationRead.noPublishReader
    val connection = MongoConfig(
      configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionDatabase),
      configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionHost),
      configRead.getConfigValue[Long](DefaultConfigurations.ConfigKeyConnectionPort).toInt,
      s"${BuildInfo.name}/${BuildInfo.version}",
      configRead.getConfigValue[Option[String]](DefaultConfigurations.ConfigKeyConnectionUsername),
      configRead.getConfigValue[Option[String]](DefaultConfigurations.ConfigKeyConnectionPassword).map(Secret(_)),
      configRead.getConfigValue[String](DefaultConfigurations.ConfigKeyConnectionAuthDb),
      connectionPoolListener = connectionPoolListener.toList,
      commandListener = commandListener.toList
    )
    logger.trace(s"Creating new DatabaseProvider with connection: $connection")
    val dbProvider = DatabaseProvider(connection)
    _databaseProvider = dbProvider
    dbProvider
  }

}
