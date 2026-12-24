package dev.mongocamp.server.plugin.requestlogging.database

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.service.ConfigurationService
import org.mongodb.scala.bson.BsonDocument
import scala.concurrent.duration.Duration

private[requestlogging] object RequestLoggingDatabase {
  private[requestlogging] lazy val collectionPrefix                     = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
  private[requestlogging] lazy val CollectionNameRequestLog             = s"${collectionPrefix}request_logging"
  private[requestlogging] lazy val requestLoggingDao: RequestLoggingDao = RequestLoggingDao()

  private[requestlogging] val RetentionIndexName = "request_logging_retention"

  /** MongoDB deletes the entries that are older than the retention. A retention of `Inf` or 0 keeps all entries. */
  private[requestlogging] def applyRetention(retention: Duration): Unit = {
    val wanted = Option.when(retention.isFinite && retention > Duration.Zero)(retention.toSeconds.max(1))
    val current = requestLoggingDao.collection
      .listIndexes[BsonDocument]()
      .resultList()
      .find(_.getString("name").getValue == RetentionIndexName)
      .map(_.getNumber("expireAfterSeconds").longValue())
    if (current != wanted) {
      current.foreach(
        _ => requestLoggingDao.dropIndexForName(RetentionIndexName).result()
      )
      wanted.foreach(
        seconds =>
          requestLoggingDao
            .createExpiringIndexForField("date", Duration(seconds, "seconds"), name = Some(RetentionIndexName))
            .result(LongOperation.MaxWait)
      )
    }
  }
}
