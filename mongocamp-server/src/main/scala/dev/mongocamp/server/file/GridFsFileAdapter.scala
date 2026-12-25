package dev.mongocamp.server.file

import better.files.File
import dev.mongocamp.driver.mongodb._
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

  override def getFile(bucket: String, fileId: String): File = {
    object FilesDAO extends GridFSDAO(MongoDatabase.databaseProvider, bucket)
    val tmpFile = File.newTemporaryFile()
    FilesDAO.downloadFileResult(convertIdField(fileId), tmpFile)
    tmpFile
  }

  // straight from the database to the client, without a copy on the disk of the server
  override def getFileContent(bucket: String, fileInformation: FileInformation): FileContent = {
    val dao = new GridFSDAO(MongoDatabase.databaseProvider, bucket) {}
    FileContent(fileInformation.length, "application/octet-stream", Source.fromPublisher(dao.download(fileInformation._id)).map(ByteString(_)))
  }

  override def storeFile(bucket: String, fileName: String, file: File, metadata: Map[String, Any]): InsertResponse = {
    object FilesDAO extends GridFSDAO(MongoDatabase.databaseProvider, bucket)
    val result = FilesDAO.uploadFile(fileName, file, documentFromScalaMap(metadata)).result(LongOperation.MaxWait)
    InsertResponse(wasAcknowledged = true, List(result.toHexString))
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
