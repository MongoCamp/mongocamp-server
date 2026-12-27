package dev.mongocamp.server.plugin.requestlogging

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.plugin.requestlogging.database.RequestLoggingDatabase
import dev.mongocamp.server.plugin.requestlogging.listener.RequestLoggingActor
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.service.ConfigurationService
import org.apache.pekko.actor.Props
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

object RequestLoggingPlugin extends ServerPlugin with LazyLogging {
  lazy val ConfigKeyRequestLogging          = "REQUESTLOGGING_ENABLED"
  lazy val ConfigKeyRequestLoggingRetention = "REQUESTLOGGING_RETENTION"

  override def activate(): Unit = {
    ConfigurationService.registerConfig(ConfigKeyRequestLogging, MongoCampConfiguration.confTypeBoolean, Option(true), needsRestartForActivation = true)
    // the default is here and not in a reference.conf: that is not found for a plugin of the plugins directory, it has its own class loader
    ConfigurationService.registerConfig(
      ConfigKeyRequestLoggingRetention,
      MongoCampConfiguration.confTypeDuration,
      Option(30.days),
      needsRestartForActivation = true
    )
    if (ConfigurationService.getConfigValue(ConfigKeyRequestLogging)) {
      // an index on many entries takes a while, the start does not wait for it
      Future {
        RequestLoggingDatabase.applyRetention(ConfigurationService.getConfigValue[Duration](ConfigKeyRequestLoggingRetention))
      }(using ExecutionContext.global).failed.foreach(
        e => logger.warn(s"the retention of the request log is not active: ${e.getMessage}", e)
      )(using ExecutionContext.global)
      val requestLoggingActor = EventSystem.startActor(Props(classOf[RequestLoggingActor]), "requestLoggingActor")
      EventSystem.subscribe(requestLoggingActor, classOf[HttpRequestCompletedEvent])
    }
  }

}
