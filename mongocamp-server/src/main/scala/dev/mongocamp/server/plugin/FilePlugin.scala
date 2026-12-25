package dev.mongocamp.server.plugin

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.FileInformationDao
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.DBFileInformation
import dev.mongocamp.server.model.FileInformation
import dev.mongocamp.server.model.InsertResponse
import java.util.Date
import org.apache.pekko.stream.scaladsl.FileIO
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.bson.types.ObjectId
import scala.util.control.NonFatal
import scala.util.Try
import sttp.model.StatusCode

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

  /** Stores a new file with its information. An adapter that stores both in one step overrides it. */
  def storeFile(bucket: String, fileName: String, file: File, metadata: Map[String, Any]): InsertResponse = {
    val fileInformationDao = FileInformationDao(bucket)
    val fileId             = new ObjectId()
    val insertResponse = fileInformationDao
      .insertOne(DBFileInformation(fileId, fileName, file.size(), 0, new Date(), Some(documentFromScalaMap(metadata))))
      .result()
    // without its content the file must not stay in the list. An error of the cleanup must not hide the first one
    def discard(): Unit = {
      Try(deleteFile(bucket, fileId.toHexString))
      Try(fileInformationDao.deleteOne(Map("_id" -> fileId)).result())
    }
    val stored =
      try putFile(bucket, fileId.toHexString, file)
      catch {
        case NonFatal(e) =>
          discard()
          throw e
      }
    if (!stored) {
      discard()
      throw MongoCampException("the file could not be stored", StatusCode.InternalServerError)
    }
    InsertResponse(insertResponse.wasAcknowledged(), List(fileId.toHexString))
  }

  def size(bucket: String): Double

  def delete(bucket: String): Unit

  def clear(bucket: String): Boolean

}
