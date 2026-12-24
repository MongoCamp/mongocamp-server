package dev.mongocamp.server.plugin

import better.files.File
import dev.mongocamp.server.model.FileInformation
import org.apache.pekko.stream.scaladsl.FileIO
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString

case class FileContent(length: Long, contentType: String, source: Source[ByteString, Any])

trait FilePlugin {

  val name: String

  def getFile(bucket: String, fileId: String): File

  /** The content for a download. An adapter whose [[getFile]] makes a temporary copy should override it, nobody deletes that copy. */
  def getFileContent(bucket: String, fileInformation: FileInformation): FileContent = {
    val file = getFile(bucket, fileInformation._id.toHexString)
    FileContent(file.size, file.contentType.getOrElse("application/octet-stream"), FileIO.fromPath(file.path))
  }

  def deleteFile(bucket: String, fileId: String): Boolean

  def putFile(bucket: String, fileId: String, file: File): Boolean

  def size(bucket: String): Double

  def delete(bucket: String): Unit

  def clear(bucket: String): Boolean

}
