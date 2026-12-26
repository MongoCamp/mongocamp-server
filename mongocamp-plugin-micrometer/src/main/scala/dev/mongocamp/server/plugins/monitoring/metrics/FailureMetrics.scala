package dev.mongocamp.server.plugins.monitoring.metrics

import dev.mongocamp.server.service.FailureCounter
import io.micrometer.core.instrument.binder.MeterBinder
import io.micrometer.core.instrument.FunctionCounter
import io.micrometer.core.instrument.MeterRegistry

/** The failures the server counts, as `mongocamp.failures.<name>`. All of them exist from the start with 0, so an alert can be set up before the first one. */
class FailureMetrics extends MeterBinder {
  override def bindTo(registry: MeterRegistry): Unit =
    FailureCounter.values.foreach(
      failure =>
        FunctionCounter
          .builder(s"mongocamp.failures.${failure.metricName}", failure, (f: FailureCounter) => f.count.toDouble)
          .description(failure.description)
          .register(registry)
    )
}
