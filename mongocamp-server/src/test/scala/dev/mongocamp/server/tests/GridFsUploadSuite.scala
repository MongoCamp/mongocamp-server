package dev.mongocamp.server.tests

import better.files.File
import dev.mongocamp.server.ActorHandler
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.GridFsDownload
import dev.mongocamp.server.file.GridFsFileAdapter
import dev.mongocamp.server.file.GridFsUpload
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import org.apache.pekko.stream.Materializer
import org.apache.pekko.util.ByteString
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.documentToUntypedDocument
import scala.collection.mutable.ListBuffer
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.util.Random

class GridFsUploadSuite extends MongoCampBaseServerSuite {

  private val bucket  = "grid-fs-upload"
  private val adapter = new GridFsFileAdapter()

  private def dao(suffix: String) = MongoDatabase.databaseProvider.dao(s"$bucket$suffix")

  private def content(size: Int): Array[Byte] = new Random(size).nextBytes(size)

  test("a file larger than one step is stored completely".tag(ServerInProcess)) {
    val bytes = content(GridFsUpload.ChunkSize * (GridFsUpload.ChunksPerStep + 2) + 17)
    val id    = adapter.storeFile(bucket, "large.bin", File.newTemporaryFile().writeByteArray(bytes), Map("a" -> "b")).insertedIds.head

    val info = dao(".files").findById(new ObjectId(id)).result()
    assertEquals(info.getString("filename"), "large.bin")
    assertEquals(info.getLong("length").longValue(), bytes.length.toLong)
    assertEquals(info.getInteger("chunkSize").intValue(), GridFsUpload.ChunkSize)
    assertEquals(info.toBsonDocument.getDocument("metadata").getString("a").getValue, "b")
    assertEquals(dao(".chunks").count(Map("files_id" -> new ObjectId(id))).result(), (GridFsUpload.ChunksPerStep + 3).toLong)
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
    assert(chunks.exists(index => index.getString("name") == "files_id_1_n_1" && index.getBoolean("unique")))
    assert(dao(".files").collection.listIndexes().resultList().exists(_.getString("name") == "filename_1_uploadDate_1"))
  }

  // the driver reads the whole file into the memory if the database is slower than the disk
  test("the next part of the file is read after the former one is stored".tag(ServerInProcess)) {
    val size = GridFsUpload.ChunkSize * GridFsUpload.ChunksPerStep * 3
    var bytesRead = 0
    val input = new InputStream {
      private val source                                              = new ByteArrayInputStream(new Array[Byte](size))
      override def read(): Int                                        = { bytesRead += 1; source.read() }
      override def read(b: Array[Byte], off: Int, len: Int): Int      = { val n = source.read(b, off, len); if (n > 0) bytesRead += n; n }
    }
    val readAtStep = ListBuffer[Int]()
    val length = GridFsUpload.inSteps(input) {
      (first, chunks) =>
        assertEquals(first, readAtStep.size * GridFsUpload.ChunksPerStep)
        assert(chunks.size <= GridFsUpload.ChunksPerStep)
        readAtStep += bytesRead
    }
    assertEquals(length, size.toLong)
    assertEquals(readAtStep.toList, List(1, 2, 3).map(_ * GridFsUpload.ChunkSize * GridFsUpload.ChunksPerStep))
  }

  test("many uploads together have only a part of the heap".tag(ServerInProcess)) {
    val running = new AtomicInteger()
    val most    = new AtomicInteger()
    val uploads = (1 to GridFsUpload.ParallelSteps * 3).map {
      _ =>
        Thread.startVirtualThread {
          () =>
            GridFsUpload.inSteps(new ByteArrayInputStream(new Array[Byte](10))) {
              (_, _) =>
                most.accumulateAndGet(running.incrementAndGet(), Math.max(_, _))
                Thread.sleep(20)
                running.decrementAndGet()
            }
        }
    }
    uploads.foreach(_.join())
    assertEquals(most.get(), GridFsUpload.ParallelSteps)
    assert(GridFsUpload.ParallelSteps.toLong * GridFsUpload.ChunksPerStep * GridFsUpload.ChunkSize <= Runtime.getRuntime.maxMemory() / 8)
  }

  test("a failing step lets the next upload in".tag(ServerInProcess)) {
    (1 to GridFsUpload.ParallelSteps + 1).foreach(
      _ => intercept[IOException](GridFsUpload.inSteps(new ByteArrayInputStream(new Array[Byte](10)))((_, _) => throw new IOException("failed")))
    )
  }

  test("a failing upload leaves nothing behind".tag(ServerInProcess)) {
    val filesBefore  = dao(".files").count().result()
    val chunksBefore = dao(".chunks").count().result()
    val good         = new ByteArrayInputStream(content(GridFsUpload.ChunkSize * GridFsUpload.ChunksPerStep))
    val bad          = new InputStream { override def read(): Int = throw new IOException("disk failed") }
    val error        = intercept[IOException](GridFsUpload.store(bucket, "bad.bin", new java.io.SequenceInputStream(good, bad), Map()))
    assertEquals(error.getMessage, "disk failed")
    assertEquals(dao(".files").count().result(), filesBefore)
    assertEquals(dao(".chunks").count().result(), chunksBefore)
  }

  private def download(id: String): Array[Byte] = {
    Await.result(GridFsDownload.source(bucket, new ObjectId(id)).runFold(ByteString.empty)(_ ++ _)(using Materializer(ActorHandler.requestActorSystem)), 30.seconds).toArray
  }

  test("a download has all chunks in their order".tag(ServerInProcess)) {
    val bytes = content(GridFsUpload.ChunkSize * 20 + 5)
    val id    = adapter.storeFile(bucket, "download.bin", File.newTemporaryFile().writeByteArray(bytes), Map()).insertedIds.head
    assert(java.util.Arrays.equals(download(id), bytes))
    val empty = adapter.storeFile(bucket, "empty.bin", File.newTemporaryFile(), Map()).insertedIds.head
    assertEquals(download(empty).length, 0)
  }

  test("a download with a missing chunk fails".tag(ServerInProcess)) {
    val bytes = content(GridFsUpload.ChunkSize * 3)
    val id    = adapter.storeFile(bucket, "missing.bin", File.newTemporaryFile().writeByteArray(bytes), Map()).insertedIds.head
    dao(".chunks").deleteMany(Map("files_id" -> new ObjectId(id), "n" -> 1)).result()
    val error = intercept[MongoCampException](download(id))
    assert(error.message.contains("chunk 1"), error.message)
  }

}
