package dev.mongocamp.server.file

import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.BucketInformation.GridFsBucketChunksSuffix
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.apache.pekko.NotUsed
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.Document
import sttp.model.StatusCode

/** Reads a file of GridFS in small answers of the database. The download of the MongoDB driver sets no size for them, the database sends up to 16 MB at once for
  * every client. Missing chunks at the end are found by the HTTP server, it compares the announced length.
  */
object GridFsDownload {

  /** About 1 MB with the usual size of a chunk, for every running download. */
  private val ChunksPerAnswer = 4

  def source(bucket: String, fileId: ObjectId): Source[ByteString, NotUsed] = {
    val chunks = MongoDatabase.databaseProvider
      .dao(s"$bucket$GridFsBucketChunksSuffix")
      .collection
      .find(Document("files_id" -> fileId))
      .sort(Document("n" -> 1))
      .batchSize(ChunksPerAnswer)
    Source
      .fromPublisher(chunks)
      .zipWithIndex
      .map {
        case (chunk, index) =>
          val fields = chunk.toBsonDocument
          if (fields.getNumber("n").longValue() != index) throw MongoCampException(s"chunk $index of file $fileId is missing", StatusCode.InternalServerError)
          ByteString.fromArrayUnsafe(fields.getBinary("data").getData)
      }
  }

}
