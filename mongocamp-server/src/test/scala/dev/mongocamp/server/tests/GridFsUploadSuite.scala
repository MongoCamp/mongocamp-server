package dev.mongocamp.server.tests

import better.files.File
import com.mongodb.MongoGridFSException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.gridfs.Base
import dev.mongocamp.server.database.FileInformationDao
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.file.GridFsFileAdapter
import dev.mongocamp.server.model.FileInformation
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.ActorHandler
import java.nio.file.NoSuchFileException
import org.apache.pekko.stream.Materializer
import org.apache.pekko.util.ByteString
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.documentToUntypedDocument
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.util.Random

class GridFsUploadSuite extends MongoCampBaseServerSuite {

  private val bucket  = "grid-fs-upload"
  private val adapter = new GridFsFileAdapter()

  private val ChunkSize = Base.DefaultChunkSize

  private def dao(suffix: String) = MongoDatabase.databaseProvider.dao(s"$bucket$suffix")

  private def content(size: Int): Array[Byte] = new Random(size).nextBytes(size)

  test("a file larger than one step is stored completely".tag(ServerInProcess)) {
    val bytes = content(ChunkSize * 10 + 17)
    val id    = adapter.storeFile(bucket, "large.bin", File.newTemporaryFile().writeByteArray(bytes), Map("a" -> "b")).insertedIds.head

    val info = dao(".files").findById(new ObjectId(id)).result()
    assertEquals(info.getString("filename"), "large.bin")
    assertEquals(info.getLong("length").longValue(), bytes.length.toLong)
    assertEquals(info.getInteger("chunkSize").intValue(), ChunkSize)
    assertEquals(info.toBsonDocument.getDocument("metadata").getString("a").getValue, "b")
    assertEquals(dao(".chunks").count(Map("files_id" -> new ObjectId(id))).result(), 11L)
    assert(java.util.Arrays.equals(adapter.getFile(bucket, id).byteArray, bytes))
  }

  test("an empty file has no chunks".tag(ServerInProcess)) {
    val id = adapter.storeFile(bucket, "empty.bin", File.newTemporaryFile(), Map()).insertedIds.head
    assertEquals(dao(".chunks").count(Map("files_id" -> new ObjectId(id))).result(), 0L)
    assertEquals(adapter.getFile(bucket, id).size(), 0L)
  }

  test("the bucket has the indexes of GridFS".tag(ServerInProcess)) {
    adapter.storeFile(bucket, "index.bin", File.newTemporaryFile(), Map())
    val chunks = dao(".chunks").collection.listIndexes().resultList()
    assert(
      chunks.exists(
        index => index.getString("name") == "files_id_1_n_1" && index.getBoolean("unique")
      )
    )
    assert(dao(".files").collection.listIndexes().resultList().exists(_.getString("name") == "filename_1_uploadDate_1"))
  }

  test("a failing upload leaves nothing behind".tag(ServerInProcess)) {
    val filesBefore  = dao(".files").count().result()
    val chunksBefore = dao(".chunks").count().result()
    val missing      = File.newTemporaryFile().delete()
    intercept[NoSuchFileException](adapter.storeFile(bucket, "bad.bin", missing, Map()))
    assertEquals(dao(".files").count().result(), filesBefore)
    assertEquals(dao(".chunks").count().result(), chunksBefore)
  }

  private def fileInformation(id: String): FileInformation = FileInformation(FileInformationDao(bucket).findById(new org.bson.types.ObjectId(id)).result())

  private def download(id: String): Array[Byte] = download(fileInformation(id))

  private def download(file: FileInformation): Array[Byte] = {
    Await
      .result(adapter.getFileContent(bucket, file).source.runFold(ByteString.empty)(_ ++ _)(using Materializer(ActorHandler.requestActorSystem)), 30.seconds)
      .toArray
  }

  test("a download has all chunks in their order".tag(ServerInProcess)) {
    val bytes = content(ChunkSize * 20 + 5)
    val id    = adapter.storeFile(bucket, "download.bin", File.newTemporaryFile().writeByteArray(bytes), Map()).insertedIds.head
    assert(java.util.Arrays.equals(download(id), bytes))
    val empty = adapter.storeFile(bucket, "empty.bin", File.newTemporaryFile(), Map()).insertedIds.head
    assertEquals(download(empty).length, 0)
  }

  test("a download uses the known information about the file and does not load it again".tag(ServerInProcess)) {
    val bytes       = content(ChunkSize * 2 + 3)
    val id          = adapter.storeFile(bucket, "known.bin", File.newTemporaryFile().writeByteArray(bytes), Map()).insertedIds.head
    val information = fileInformation(id)
    // without the document a query of the information would find nothing
    dao(".files").deleteMany(Map("_id" -> new ObjectId(id))).result()
    assert(java.util.Arrays.equals(download(information), bytes))
  }

  test("a download loads the information about the file when the known one is invalid".tag(ServerInProcess)) {
    val bytes = content(ChunkSize * 2 + 3)
    val id    = adapter.storeFile(bucket, "invalid.bin", File.newTemporaryFile().writeByteArray(bytes), Map()).insertedIds.head
    assert(java.util.Arrays.equals(download(fileInformation(id).copy(chunkSize = 0)), bytes))
  }

  test("a download with a missing chunk fails".tag(ServerInProcess)) {
    val bytes = content(ChunkSize * 3)
    val id    = adapter.storeFile(bucket, "missing.bin", File.newTemporaryFile().writeByteArray(bytes), Map()).insertedIds.head
    dao(".chunks").deleteMany(Map("files_id" -> new ObjectId(id), "n" -> 1)).result()
    val error = intercept[MongoGridFSException](download(id))
    assert(error.getMessage.contains("chunk 1"), error.getMessage)
  }

}
