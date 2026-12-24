package dev.mongocamp.server.plugins.monitoring.metrics

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.plugins.monitoring.MetricsConfiguration
import java.time.Duration
import org.apache.pekko.actor.Actor
import scala.collection.mutable

class MetricsLoggingActor extends Actor with LazyLogging {
  // there are few classes of events, but an event for every request
  private val metricsNames = mutable.HashMap[Class[_], String]()

  private def metricsNameOf(eventClass: Class[_]): String = {
    val eventNameArray = eventClass.getName.split('.')
    val pathArray      = eventNameArray.drop(eventNameArray.indexOf("event"))
    pathArray.mkString(".").replaceAll("Event", "").replaceAll("([a-z])([A-Z]+)", "$1.$2").toLowerCase()
  }

  def receive: Receive = {

    case "info" =>
      logger.info(this.getClass.getSimpleName)

    case e: HttpRequestCompletedEvent =>
      val metricsName = metricsNames.getOrElseUpdate(e.getClass, metricsNameOf(e.getClass))
      MetricsConfiguration.getEventMetricsRegistries.foreach(_.timer(metricsName).record(Duration.ofMillis(e.duration.getMillis)))
      MetricsConfiguration.getEventMetricsRegistries.foreach(
        _.timer(s"$metricsName.${e.controller.toLowerCase()}.${e.controllerMethod.toLowerCase()}").record(Duration.ofMillis(e.duration.getMillis))
      )

    case e: Event =>
      val metricsName = metricsNames.getOrElseUpdate(e.getClass, metricsNameOf(e.getClass))
      MetricsConfiguration.getEventMetricsRegistries.foreach(_.summary(metricsName).record(1))

  }

}
