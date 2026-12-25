package dev.mongocamp.server.file

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
import dev.mongocamp.server.model.BucketInformation.GridFsBucketChunksSuffix
import java.io.InputStream
import java.util.concurrent.Semaphore
import java.util.Date
import org.mongodb.scala.bson.BsonBinary
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.Document
import scala.util.control.NonFatal
import scala.util.Try

/** Writes a file to GridFS step by step and waits for the database after each one. The upload of the MongoDB driver reads the file as fast as the disk allows and
  * queues all of it in the heap: some parallel uploads of large files, or one that is larger than the heap, ended the server.
  */
object GridFsUpload {

  /** The size of the driver, the format allows any. */
  val ChunkSize: Int = 255 * 1024

  /** About 2 MB, so much of a file is in the memory. */
  val ChunksPerStep: Int = 8

  /** All uploads together, the other ones wait: an eighth of the heap, the documents and the message for the database need the same again. */
  private[server] val ParallelSteps: Int = Math.max(1, Runtime.getRuntime.maxMemory() / 8 / (ChunkSize * ChunksPerStep)).toInt

  private val steps = new Semaphore(ParallelSteps, true)

  def store(bucket: String, fileName: String, input: InputStream, metadata: Map[String, Any]): ObjectId = {
    val files  = MongoDatabase.databaseProvider.dao(s"$bucket$BucketCollectionSuffix")
    val chunks = MongoDatabase.databaseProvider.dao(s"$bucket$GridFsBucketChunksSuffix")
    val fileId = new ObjectId()
    if (files.find(limit = 1).resultList().isEmpty) {
      files.createIndex(Document("filename" -> 1, "uploadDate" -> 1)).result(LongOperation.MaxWait)
      chunks.createIndex(Document("files_id" -> 1, "n" -> 1), IndexOptions().unique(true)).result(LongOperation.MaxWait)
    }
    try {
      val length = inSteps(input) {
        (first, step) =>
          val documents = step.zipWithIndex.map {
            case (data, index) => Document("_id" -> new ObjectId(), "files_id" -> fileId, "n" -> (first + index), "data" -> BsonBinary(data))
          }
          chunks.insertMany(documents).result(LongOperation.MaxWait)
      }
      // the last one: a file is only visible with all of its chunks
      files
        .insertOne(
          Document(
            "_id"        -> fileId,
            "length"     -> length,
            "chunkSize"  -> ChunkSize,
            "uploadDate" -> new Date(),
            "filename"   -> fileName,
            "metadata"   -> documentFromScalaMap(metadata)
          )
        )
        .result(LongOperation.MaxWait)
      fileId
    }
    catch {
      case NonFatal(e) =>
        // an error of the cleanup must not hide the first one
        Try(chunks.deleteMany(Map("files_id" -> fileId)).result(LongOperation.MaxWait))
        throw e
    }
  }

  /** Reads the next chunks after `write` has returned for the former ones, `write` gets the number of its first chunk. Returns the length of the file. */
  private[server] def inSteps(input: InputStream)(write: (Int, List[Array[Byte]]) => Unit): Long = {
    var length = 0L
    var first  = 0
    var ended  = false
    while (!ended) {
      steps.acquire()
      try {
        val step = List.newBuilder[Array[Byte]]
        var size = 0
        while (!ended && size < ChunksPerStep) {
          val chunk = input.readNBytes(ChunkSize)
          if (chunk.nonEmpty) {
            step += chunk
            size += 1
            length += chunk.length
          }
          ended = chunk.length < ChunkSize
        }
        if (size > 0) write(first, step.result())
        first += size
      }
      finally steps.release()
    }
    length
  }

}
