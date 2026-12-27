package dev.mongocamp.server.service

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.database.ReadBatch
import dev.mongocamp.server.ActorHandler
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.stream.scaladsl.Source
import org.bson.codecs.BsonDocumentCodec
import org.bson.RawBsonDocument
import org.mongodb.scala.bson.collection.immutable.Document
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.Await
import scala.util.control.NonFatal

/** The documents before an update or delete of many, for its events. All of them are published, in parts that are small enough for the memory and for the
  * cluster. They have to be read before the write and are published after it, so more than one part waits in a temporary file.
  */
object FormerDocuments extends LazyLogging {

  /** Part `number` (from 1) of `count` parts of the request. */
  case class Part(requestId: String, number: Int, count: Int)

  private[server] val PartSize = 100

  // a part ends at 100 documents or 4 MiB, a single document can be greater
  private val PartBytes = 4L * 1024 * 1024

  private val codec = new BsonDocumentCodec()

  /** Reads the documents, runs `write` and calls `publish` for every part with the result of the write and the documents. Without a document there is one
    * empty part.
    *
    * @param isRead
    *   false if nobody reads the events, then the documents are not read either
    */
  def around[R](dao: MongoDAO[Document], filter: Map[String, Any], isRead: Boolean = true)(write: => R)(publish: (R, List[Document], Part) => Unit): R =
    if (isRead) aroundRead(dao, filter)(write)(publish) else write

  private def aroundRead[R](dao: MongoDAO[Document], filter: Map[String, Any])(write: => R)(publish: (R, List[Document], Part) => Unit): R = {
    val parts = new Parts
    try {
      implicit val system: ActorSystem = ActorHandler.requestActorSystem
      val reading = Source.fromPublisher(dao.collection.find(filter).batchSize(ReadBatch.size(dao)).maxTime(LongOperation.MaxWait)).runForeach(parts.add)
      Await.result(reading, LongOperation.MaxWait)
      parts.finish()
      val result    = write
      val requestId = UUID.randomUUID().toString
      // the data is changed: a problem with the events is not an error of the request
      try
        parts.foreach(
          (documents, part) => publish(result, documents, Part(requestId, part, parts.count))
        )
      catch {
        case NonFatal(ex) => logger.error("could not publish all former documents", ex)
      }
      result
    }
    finally parts.close()
  }

  /** Filled by the threads of one stream, read after it. */
  private class Parts extends AutoCloseable {
    private val current                   = ArrayBuffer[RawBsonDocument]()
    private var currentBytes              = 0L
    private val sizes                     = ArrayBuffer[Int]()
    private var file: Option[FileChannel] = None
    private var closed                    = false

    def count: Int = Math.max(1, sizes.size)

    def add(document: Document): Unit = synchronized {
      // the wait for the stream was given up: this ends the stream and closes its cursor
      if (closed) throw new IllegalStateException("the former documents are not needed anymore")
      val raw   = new RawBsonDocument(document.toBsonDocument, codec)
      val bytes = raw.getByteBuffer.remaining()
      if (current.nonEmpty && (current.size >= PartSize || currentBytes + bytes > PartBytes)) writePart()
      current += raw
      currentBytes += bytes
    }

    def finish(): Unit = synchronized {
      if (file.isDefined) writePart()
      else if (current.nonEmpty) sizes += current.size
    }

    private def writePart(): Unit = {
      val channel = file.getOrElse {
        // only the owner can read it. On Linux and macOS it has no name anymore once it is open, so nothing is left even if the server is killed
        val opened = FileChannel.open(
          Files.createTempFile("former-documents", ".bson"),
          StandardOpenOption.READ,
          StandardOpenOption.WRITE,
          StandardOpenOption.DELETE_ON_CLOSE
        )
        file = Some(opened)
        opened
      }
      val buffer = ByteBuffer.allocate(currentBytes.toInt)
      current.foreach(
        raw => buffer.put(raw.getByteBuffer.asNIO())
      )
      buffer.flip()
      while (buffer.hasRemaining) channel.write(buffer)
      sizes += current.size
      current.clear()
      currentBytes = 0
    }

    def foreach(use: (List[Document], Int) => Unit): Unit = file match {
      case None => use(current.toList.map(toDocument), 1)
      case Some(channel) =>
        val input = new DataInputStream(new BufferedInputStream(Channels.newInputStream(channel.position(0))))
        sizes.zipWithIndex.foreach(
          (size, index) => use(List.fill(size)(readDocument(input)), index + 1)
        )
    }

    // a BSON document starts with its length, little endian, that includes these four bytes
    private def readDocument(input: DataInputStream): Document = {
      val length = Integer.reverseBytes(input.readInt())
      val bytes  = new Array[Byte](length)
      ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(length)
      input.readFully(bytes, 4, length - 4)
      toDocument(new RawBsonDocument(bytes))
    }

    private def toDocument(raw: RawBsonDocument): Document = Document(raw.decode(codec))

    // the data can be changed already: a problem here is not an error of the request
    override def close(): Unit = synchronized {
      closed = true
      try file.foreach(_.close())
      catch {
        case NonFatal(ex) => logger.warn("could not remove the temporary file of the former documents", ex)
      }
    }
  }
}
