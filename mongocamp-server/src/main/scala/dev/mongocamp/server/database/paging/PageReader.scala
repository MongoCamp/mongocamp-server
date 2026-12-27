package dev.mongocamp.server.database.paging

import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.database.ReadBatch
import dev.mongocamp.server.file.RequestMemory
import org.bson.codecs.BsonDocumentCodec
import org.bson.BsonDocument
import org.bson.RawBsonDocument
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.collection.concurrent.TrieMap
import scala.collection.mutable.ListBuffer
import scala.concurrent.duration.DurationInt
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.util.Failure
import scala.util.Success

/** Reads the documents of a page as bytes, part by part. As soon as the page will be large it waits for memory before it reads the next part. */
private[paging] class PageReader(rows: Long, batch: Int, memory: RequestMemory) extends Observer[RawBsonDocument] {

  private val result                     = Promise[List[RawBsonDocument]]()
  private val documents                  = ListBuffer[RawBsonDocument]()
  private val maxBytes                   = RequestMemory.maxPageBytes
  private var subscription: Subscription = scala.compiletime.uninitialized
  private var count                      = 0L
  private var bytes                      = 0L
  private var reserved                   = 0L
  private var waiting: Future[Unit]      = Future.unit

  override def onSubscribe(s: Subscription): Unit = {
    subscription = s
    s.request(batch)
  }

  override def onNext(document: RawBsonDocument): Unit = if (!result.isCompleted) {
    documents.addOne(document)
    count += 1
    bytes += document.getByteBuffer.remaining()
    if (bytes > maxBytes) {
      subscription.unsubscribe()
      result.tryFailure(RequestMemory.pageTooLarge)
    }
    // the last document of the page is followed by onComplete
    else if (count % batch == 0) whenReserved(math.min(maxBytes, bytes / count * math.max(rows, count)))(subscription.request(batch))
  }

  override def onError(e: Throwable): Unit = result.tryFailure(e)

  override def onComplete(): Unit = whenReserved(bytes)(result.trySuccess(documents.toList))

  // the end can come while the last part still waits
  private def whenReserved(expected: Long)(next: => Unit): Unit = {
    if (expected > RequestMemory.Threshold && expected > reserved) {
      reserved = expected
      waiting = waiting.flatMap(
        _ => memory.reserveAnswer(expected)
      )(using ExecutionContext.parasitic)
    }
    waiting.onComplete {
      case Success(_) => next
      case Failure(e) =>
        subscription.unsubscribe()
        result.tryFailure(e)
    }(using ExecutionContext.parasitic)
  }
}

private[paging] object PageReader {

  // the database sends this many at first, or 16 MB
  private val SmallPage = 20

  // every page has one part in the memory before it waits
  private val BatchBytes = 128L * 1024

  private val MaxAge = 1.minute.toNanos

  // the average size of the documents of a collection changes slowly, and every page would ask for it
  private val batches = TrieMap[String, (Int, Long)]()

  /** How many documents the database may send at once. */
  def batchSize(dao: MongoDAO[?], rows: Long): Int =
    if (rows <= SmallPage) rows.toInt
    else {
      val name = dao.collection.namespace.getFullName
      val now  = System.nanoTime()
      val size = batches.get(name).filter(now - _._2 < MaxAge).map(_._1).getOrElse {
        val read = ReadBatch.size(dao, BatchBytes)
        batches.update(name, (read, now))
        read
      }
      math.min(size.toLong, rows).toInt
    }

  def read(observable: Observable[RawBsonDocument], rows: Long, batch: Int, memory: RequestMemory): Future[List[RawBsonDocument]] = {
    val reader = new PageReader(rows, math.max(batch, 1), memory)
    observable.subscribe(reader)
    reader.result.future
  }

  private val codec = new BsonDocumentCodec()

  def decode(document: RawBsonDocument): BsonDocument = document.decode(codec)
}
