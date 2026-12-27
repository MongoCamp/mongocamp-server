package dev.mongocamp.server.plugins.monitoring.metrics

import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.file.TransferState
import io.micrometer.core.instrument.binder.MeterBinder
import io.micrometer.core.instrument.FunctionCounter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry

/** The uploads and downloads of files and the large JSON bodies and pages that run, wait or were refused, as `mongocamp.transfers.<kind>.<name>`. */
class FileTransferMetrics extends MeterBinder {
  private val name = Map(
    "upload"   -> "Uploads of files",
    "download" -> "Downloads of files",
    "body"     -> "Large JSON bodies that are received",
    "json"     -> "Large JSON bodies and pages that are converted"
  )

  override def bindTo(registry: MeterRegistry): Unit =
    List[(String, () => TransferState)](
      "upload" -> (
        () => FileTransfers.uploadState
      ),
      "download" -> (
        () => FileTransfers.downloadState
      ),
      "body" -> (
        () => RequestMemory.bodyState
      ),
      "json" -> (
        () => RequestMemory.objectState
      )
    ).foreach {
      case (direction, state) =>
        def gauge(name: String, description: String, value: TransferState => Double): Unit =
          Gauge.builder(s"mongocamp.transfers.$direction.$name", () => value(state())).strongReference(true).description(description).register(registry)
        gauge("running", s"${name(direction)} that run", _.running.toDouble)
        gauge("waiting", s"${name(direction)} that wait for memory", _.waiting.toDouble)
        gauge("reserved", s"Bytes of the memory that are reserved: ${name(direction)}", _.reservedBytes.toDouble)
        FunctionCounter
          .builder(s"mongocamp.transfers.$direction.refused", state, (s: () => TransferState) => s().refused.toDouble)
          .description(s"${name(direction)} that were refused with 503")
          .register(registry)
    }
}
