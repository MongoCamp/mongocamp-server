package dev.mongocamp.server.plugin.s3

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.FileInformationDao
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.FileInformation
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.plugin.FilePlugin
import dev.mongocamp.server.service.CollectionNameService
import dev.mongocamp.server.service.ConfigurationService
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import org.mongodb.scala.Document
import sttp.model.StatusCode

/** Stores the content of the files in S3. Their information (name, metadata) stays in MongoDB, so that the search and the grants are the same as with GridFS.
  */
class S3FileAdapter extends FilePlugin {

  override val name: String = S3Plugin.HandlerName

  private def storage = S3Storage.default

  override def getFile(bucket: String, fileId: String): File = {
    val file = File.newTemporaryFile()
    storage.download(key(bucket, fileId), file)
    file
  }

  override def getFileContent(bucket: String, fileInformation: FileInformation): FileContent = {
    val fileKey = key(bucket, fileInformation._id.toHexString)
    // before the answer starts: a file of GridFS, from the time before this plugin, has only its information here
    if (!storage.exists(fileKey)) throw MongoCampException("the content of the file is not in the S3 storage", StatusCode.NotFound)
    def readPart(start: Long, bytes: Long) = storage.read(fileKey, Some((start, bytes)))
    FileContent(fileInformation.length, "application/octet-stream", storage.read(fileKey), Some(readPart))
  }

  override def putFile(bucket: String, fileId: String, file: File): Boolean = {
    storage.put(key(bucket, fileId), file)
    true
  }

  override def deleteFile(bucket: String, fileId: String): Boolean = {
    storage.delete(key(bucket, fileId))
    true
  }

  /** The sum of the information: S3 would have to list all files. */
  override def size(bucket: String): Double =
    FileInformationDao(bucket).collection
      .aggregate[Document](Seq(Map("$group" -> Map("_id" -> null, "bytes" -> Map("$sum" -> "$length")))))
      .resultOption()
      .map(_.toBsonDocument.getNumber("bytes").doubleValue())
      .getOrElse(0.0)

  override def delete(bucket: String): Unit = storage.deleteAll(folder(bucket))

  override def clear(bucket: String): Boolean = {
    storage.deleteAll(folder(bucket))
    true
  }

  private def key(bucket: String, fileId: String): String = folder(bucket) + fileId

  /** `prefix/database/bucket/`, a bucket of the default database has the same folder with and without the name of the database. */
  private def folder(bucket: String): String = {
    val prefix          = ConfigurationService.getConfigValue[String](S3Plugin.ConfigKeyPrefix).trim.stripPrefix("/").stripSuffix("/")
    val name            = CollectionNameService.parse(bucket)
    val defaultDatabase = MongoDatabase.databaseProvider.DefaultDatabaseName
    val database        = name.database.filterNot(_.equalsIgnoreCase(defaultDatabase)).getOrElse(defaultDatabase)
    s"${if (prefix.isEmpty) "" else s"$prefix/"}${segment(database)}/${segment(name.name)}/"
  }

  // a slash in the name of a bucket must not lead into the folder of another one
  private def segment(name: String): String = URLEncoder.encode(name, UTF_8)

}
