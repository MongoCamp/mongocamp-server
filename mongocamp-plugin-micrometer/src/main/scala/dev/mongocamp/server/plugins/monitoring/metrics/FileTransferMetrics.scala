package dev.mongocamp.server.plugins.monitoring.metrics

import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.file.TransferState
import io.micrometer.core.instrument.binder.MeterBinder
import io.micrometer.core.instrument.FunctionCounter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry

/** The uploads and downloads of files that run, wait or were refused, as `mongocamp.transfers.<upload|download>.<name>`. */
class FileTransferMetrics extends MeterBinder {
  override def bindTo(registry: MeterRegistry): Unit =
    List[(String, () => TransferState)]("upload" -> (() => FileTransfers.uploadState), "download" -> (() => FileTransfers.downloadState)).foreach {
      case (direction, state) =>
        def gauge(name: String, description: String, value: TransferState => Double): Unit =
          Gauge.builder(s"mongocamp.transfers.$direction.$name", () => value(state())).strongReference(true).description(description).register(registry)
        gauge("running", s"Running ${direction}s of files", _.running.toDouble)
        gauge("waiting", s"${direction.capitalize}s that wait for memory", _.waiting.toDouble)
        gauge("reserved", s"Bytes of the memory that are reserved for ${direction}s", _.reservedBytes.toDouble)
        FunctionCounter
          .builder(s"mongocamp.transfers.$direction.refused", state, (s: () => TransferState) => s().refused.toDouble)
          .description(s"${direction.capitalize}s that were refused with 503")
          .register(registry)
    }
}
