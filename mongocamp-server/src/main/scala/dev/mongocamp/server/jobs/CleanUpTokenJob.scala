package dev.mongocamp.server.jobs

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.TokenCache
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDaoHolder.tokenCacheDao
import dev.mongocamp.server.service.ConfigurationService
import org.joda.time.DateTime
import org.mongodb.scala.model.Filters.lte
import org.quartz.Job
import org.quartz.JobExecutionContext

class CleanUpTokenJob extends Job with LazyLogging {

  override def execute(context: JobExecutionContext): Unit = {
    if (ConfigurationService.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyAuthCacheDb)) {
      tokenCacheDao.deleteMany(lte(TokenCache.keyValidTo, new DateTime().toDate)).result()
    }
  }

}
