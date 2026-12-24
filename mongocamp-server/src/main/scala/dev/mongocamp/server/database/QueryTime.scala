package dev.mongocamp.server.database

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationService
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration

/** The time after which the database itself stops a read, so that it does not go on when nobody waits for it anymore. Zero is no limit, for the driver too. */
object QueryTime {

  def query: FiniteDuration = limit(DefaultConfigurations.ConfigKeyQueryMaxTime)

  def exporting: FiniteDuration = limit(DefaultConfigurations.ConfigKeyExportMaxTime)

  /** The wait for the answer: longer than the limit, the error of the database tells more than a timeout. */
  def waitFor(limit: FiniteDuration): FiniteDuration = if (limit.length == 0) LongOperation.MaxWait else limit + 10.seconds

  private def limit(key: String): FiniteDuration =
    ConfigurationService.getConfigValue[Duration](key) match {
      case finite: FiniteDuration if finite.toMillis > 0 => finite
      case _                                             => Duration.Zero
    }
}
