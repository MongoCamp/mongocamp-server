package dev.mongocamp.server.plugins.monitoring.metrics

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.plugins.monitoring.MetricsConfiguration
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.apache.pekko.actor.Props

object DefaultMetricsPlugin extends ServerPlugin with LazyLogging {

  override def activate(): Unit = {
    MetricsConfiguration.addJvmRegistry(new SimpleMeterRegistry())
    MetricsConfiguration.addSystemRegistry(new SimpleMeterRegistry())
    MetricsConfiguration.addMongoRegistry(new SimpleMeterRegistry())
    MetricsConfiguration.addEventRegistry(new SimpleMeterRegistry())
    MetricsConfiguration.addEventMeterBinder(new FailureMetrics)
    MetricsConfiguration.addEventMeterBinder(new FileTransferMetrics)

    val metricsLoggingActor = EventSystem.startActor(Props(classOf[MetricsLoggingActor]), "metricsLoggingActor")
    EventSystem.subscribe(metricsLoggingActor, classOf[Event])
  }

}
