package dev.mongocamp.server.interceptor

import dev.mongocamp.server.interceptor.UploadWriteBack.BytesPerStep
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption
import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.RequestEntity
import org.apache.pekko.stream.scaladsl.Flow
import org.apache.pekko.stream.ActorAttributes
import org.apache.pekko.stream.Attributes
import org.apache.pekko.util.ByteString
import org.apache.pekko.NotUsed

/** Writes the temporary files of an upload to the disk step by step. What the system has not written yet counts as memory of the container: some large uploads
  * at the same time filled a container of 512 MB with it, and the system ended the server.
  */
class UploadWriteBack(bytesPerStep: Long = BytesPerStep, writeBack: File => Unit = UploadWriteBack.force) {

  @volatile private var files: List[File] = Nil

  def add(file: File): Unit = synchronized {
    files = file :: files
  }

  /** Reads the body only after the former step is on the disk. */
  def flow: Flow[ByteString, ByteString, NotUsed] = Flow[ByteString]
    .statefulMap(() => 0L)(
      (open, bytes) => {
        val sum = open + bytes.length
        if (sum >= bytesPerStep) {
          // the parts of a request are written one after the other, the last file is the current one
          files.headOption.foreach(writeBack)
          (0L, bytes)
        }
        else {
          (sum, bytes)
        }
      },
      _ => None
    )
    .withAttributes(Attributes(ActorAttributes.IODispatcher))
    .async

}

object UploadWriteBack {

  /** With the heap the container is larger too: 2 MB for 512 MB, about 16 MB for 2 GB. */
  private val BytesPerStep: Long = Math.max(1024L * 1024, Runtime.getRuntime.maxMemory() / 100)

  private val Key: AttributeKey[UploadWriteBack] = AttributeKey[UploadWriteBack]("uploadWriteBack")

  /** Only forms have files, all other requests stay as they are. */
  def prepare(request: HttpRequest): HttpRequest = {
    if (request.entity.contentType.mediaType.isMultipart) {
      val upload                = new UploadWriteBack()
      val entity: RequestEntity = request.entity match {
        // keeps the length, the limit for the size of a request needs it
        case default: HttpEntity.Default => default.copy(data = default.data.via(upload.flow))
        case strict: HttpEntity.Strict   => strict
        case other                       => other.transformDataBytes(upload.flow)
      }
      request.withEntity(entity).addAttribute(Key, upload)
    }
    else {
      request
    }
  }

  def register(request: HttpRequest, file: File): Unit = request.attribute(Key).foreach(_.add(file))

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
