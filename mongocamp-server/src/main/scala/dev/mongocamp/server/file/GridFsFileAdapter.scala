package dev.mongocamp.server.file

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.gridfs.Base
import dev.mongocamp.driver.mongodb.gridfs.GridFSFileInfo
import dev.mongocamp.driver.mongodb.GenericObservable
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertIdField
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.model.BucketInformation.GridFsBucketChunksSuffix
import dev.mongocamp.server.model.FileInformation
import dev.mongocamp.server.model.InsertResponse
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.plugin.FilePlugin
import dev.mongocamp.server.service.CollectionStatusService
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.mongodb.scala.bson.ObjectId

class GridFsFileAdapter extends FilePlugin {
  override val name: String = "gridfs"

  private def filesDao(bucket: String): GridFSDAO = new GridFSDAO(MongoDatabase.databaseProvider, bucket) {}

  override def getFile(bucket: String, fileId: String): File = {
    val tmpFile = File.newTemporaryFile()
    filesDao(bucket).downloadFileResult(convertIdField(fileId), tmpFile)
    tmpFile
  }

  // straight from the database to the client, without a copy on the disk of the server
  override def getFileContent(bucket: String, fileInformation: FileInformation): FileContent = {
    // the route has loaded the information already, the driver loads it only when a value is invalid
    val knownFile = GridFSFileInfo.fromValues(fileInformation._id, fileInformation.length, fileInformation.chunkSize, fileInformation.filename)
    val content = Source
      .fromPublisher(filesDao(bucket).downloadToObservable(fileInformation._id, knownFile, Base.DefaultDownloadChunksPerBatch))
      .map(
        // every chunk is an array of its own, no copy needed
        chunk => ByteString.fromArrayUnsafe(chunk.array(), chunk.arrayOffset() + chunk.position(), chunk.remaining())
      )
    FileContent(fileInformation.length, "application/octet-stream", content)
  }

  override def storeFile(bucket: String, fileName: String, file: File, metadata: Map[String, Any]): InsertResponse = {
    val fileId = filesDao(bucket).uploadFile(fileName, file, documentFromScalaMap(metadata)).result(LongOperation.MaxWait)
    InsertResponse(wasAcknowledged = true, List(fileId.toHexString))
  }

  override def putFile(bucket: String, fileId: String, file: File): Boolean = {
    // GridFS stores the content together with the information about the file, see storeFile
    throw new UnsupportedOperationException("a file for GridFS is stored by the upload itself")
  }

  override def size(bucket: String): Double = {
    CollectionStatusService.statusOf(s"$bucket$GridFsBucketChunksSuffix").size
  }

  override def delete(bucket: String): Unit = {
    MongoDatabase.databaseProvider.dao(s"$bucket$GridFsBucketChunksSuffix").drop().result()
  }

  override def clear(bucket: String): Boolean = {
    MongoDatabase.databaseProvider.dao(s"$bucket$GridFsBucketChunksSuffix").deleteAll().result().wasAcknowledged()
  }

  override def deleteFile(bucket: String, fileId: String): Boolean = {
    val deleteResult = MongoDatabase.databaseProvider.dao(s"$bucket$GridFsBucketChunksSuffix").deleteMany(Map("files_id" -> new ObjectId(fileId))).result()
    // one chunk for every 255 KB, none for an empty file
    deleteResult.wasAcknowledged()
  }

}
