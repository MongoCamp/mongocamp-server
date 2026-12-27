package dev.mongocamp.server.interceptor

import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.RequestAttributes
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicInteger
import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.RequestEntity
import org.apache.pekko.stream.scaladsl.Flow
import org.apache.pekko.stream.ActorAttributes
import org.apache.pekko.stream.Attributes
import org.apache.pekko.util.ByteString
import org.apache.pekko.NotUsed
import scala.concurrent.ExecutionContext

/** Writes the temporary files of an upload to the disk step by step. What the system has not written yet counts as memory of the container: some large uploads
  * at the same time filled a container of 512 MB with it, and the system ended the server.
  */
class UploadWriteBack(budget: UploadBudget = UploadBudget.shared, writeBack: File => Unit = UploadWriteBack.force) {

  @volatile private var files: List[File] = Nil

  def add(file: File): Unit = synchronized {
    files = file :: files
  }

  /** Reads the body only after the former step is on the disk. */
  def flow: Flow[ByteString, ByteString, NotUsed] = Flow[ByteString]
    .statefulMap(
      () => {
        budget.enter()
        0L
      }
    )(
      (open, bytes) => {
        val sum = open + bytes.length
        if (sum >= budget.bytesPerStep) {
          // the parts of a request are written one after the other, the last file is the current one
          files.headOption.foreach(writeBack)
          (0L, bytes)
        }
        else {
          (sum, bytes)
        }
      },
      // also called for a cancelled or failed upload
      _ => {
        budget.leave()
        None
      }
    )
    .withAttributes(Attributes(ActorAttributes.IODispatcher))
    .async

}

/** How much every running upload may receive until it has to be on the disk: an equal share of the total, between the smallest and the largest step. */
class UploadBudget(total: Long, largestStep: Long, smallestStep: Long) {

  private val running = new AtomicInteger()

  def enter(): Unit = running.incrementAndGet()

  def leave(): Unit = running.decrementAndGet()

  def bytesPerStep: Long = Math.max(smallestStep, Math.min(largestStep, total / Math.max(1, running.get())))

}

object UploadBudget {

  /** With the heap the container is larger too: in total 10 MB for a container of 512 MB, 31 MB for 1 GB and 72 MB for 2 GB. 100 uploads filled a container of
    * 1 GB when only the step of every single one was limited.
    */
  private[interceptor] lazy val shared: UploadBudget = {
    val heap = Runtime.getRuntime.maxMemory()
    new UploadBudget(heap / 20, Math.max(1024L * 1024, heap / 100), 256L * 1024)
  }

}

object UploadWriteBack {

  private val Key: AttributeKey[UploadWriteBack] = AttributeKey[UploadWriteBack]("uploadWriteBack")

  /** Only forms have files, all other requests stay as they are. */
  def prepare(request: HttpRequest): HttpRequest = {
    if (request.entity.contentType.mediaType.isMultipart) {
      val upload = new UploadWriteBack()
      val slot   = RequestAttributes.get(request, FileTransfers.UploadSlotKey)
      // the body is only read after the login: who has no rights takes no place
      def flow: Flow[ByteString, ByteString, Any] =
        slot.fold[Flow[ByteString, ByteString, Any]](upload.flow)(
          s =>
            Flow.lazyFutureFlow(
              () =>
                s.start()
                  .map(
                    _ => upload.flow
                  )(using ExecutionContext.parasitic)
            )
        )
      val entity: RequestEntity = request.entity match {
        // keeps the length, the limit for the size of a request needs it
        case default: HttpEntity.Default => default.copy(data = default.data.via(flow))
        case strict: HttpEntity.Strict if slot.isDefined && strict.data.nonEmpty =>
          HttpEntity.Default(strict.contentType, strict.data.length.toLong, strict.dataBytes.via(flow))
        case strict: HttpEntity.Strict => strict
        case other                     => other.transformDataBytes(flow)
      }
      request.withEntity(entity).addAttribute(Key, upload)
    }
    else {
      request
    }
  }

  def register(request: HttpRequest, file: File): Unit = RequestAttributes.get(request, Key).foreach(_.add(file))

  private def force(file: File): Unit = {
    try {
      val channel = FileChannel.open(file.toPath, StandardOpenOption.WRITE)
      try channel.force(false)
      finally channel.close()
    }
    catch {
      // the upload was cancelled
      case _: NoSuchFileException => ()
    }
  }

}
