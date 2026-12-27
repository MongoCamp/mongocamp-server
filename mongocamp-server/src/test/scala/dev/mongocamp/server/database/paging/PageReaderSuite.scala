package dev.mongocamp.server.database.paging

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.ReadBatch
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.bson.codecs.BsonDocumentCodec
import org.bson.BsonDocument
import org.bson.BsonString
import org.bson.RawBsonDocument
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.collection.mutable.ListBuffer
import scala.concurrent.Future

/** How a page is read: in batches, and with memory for a large one. */
class PageReaderSuite extends MongoCampBaseServerSuite {

  private val Threshold = RequestMemory.Threshold.toInt

  /** The test sends the documents itself and sees what the reader asks for. */
  private class Database extends Observable[RawBsonDocument] {
    val requested                              = ListBuffer[Long]()
    var cancelled                              = false
    var reader: Observer[? >: RawBsonDocument] = scala.compiletime.uninitialized
    override def subscribe(observer: Observer[? >: RawBsonDocument]): Unit = {
      reader = observer
      observer.onSubscribe(new Subscription {
        override def request(n: Long): Unit  = requested.addOne(n)
        override def unsubscribe(): Unit     = cancelled = true
        override def isUnsubscribed: Boolean = cancelled
      })
    }

    def send(bytes: Int*): Unit = bytes.foreach(
      size => reader.onNext(document(size))
    )
  }

  private class Memory extends RequestMemory(None, false) {
    val reserved = ListBuffer[Long]()
    override def reserveAnswer(bytes: Long): Future[Unit] = {
      reserved.addOne(bytes)
      Future.unit
    }
  }

  private def raw(text: String): RawBsonDocument = new RawBsonDocument(new BsonDocument("t", new BsonString(text)), new BsonDocumentCodec())

  /** A document with this number of bytes. */
  private def document(bytes: Int): RawBsonDocument = raw("x" * (bytes - raw("").getByteBuffer.remaining()))

  private def done(page: Future[List[RawBsonDocument]]): List[RawBsonDocument] = page.value.getOrElse(fail("the page is not complete")).get

  test("the database is asked for one batch after the other") {
    val database = new Database
    PageReader.read(database, 10, 3, new Memory)
    database.send(100, 100)
    assertEquals(database.requested.toList, List(3L))
    database.send(100)
    assertEquals(database.requested.toList, List(3L, 3L))
    val atLeastOne = new Database
    PageReader.read(atLeastOne, 10, 0, new Memory)
    assertEquals(atLeastOne.requested.toList, List(1L))
  }

  test("after a batch there is memory for the whole page, expected by the documents so far") {
    val database = new Database
    val memory   = new Memory
    val page     = PageReader.read(database, 100, 2, memory)
    database.send(200000, 200000)
    assertEquals(memory.reserved.toList, List(200000L * 100))
    // the same expectation takes nothing more
    database.send(200000, 200000)
    database.reader.onComplete()
    assertEquals(memory.reserved.toList, List(200000L * 100))
    assertEquals(done(page).size, 4)
  }

  test("a page up to the threshold takes no memory") {
    List(Threshold -> Nil, Threshold + 1 -> List(Threshold + 1L)).foreach {
      (bytes, expected) =>
        val database = new Database
        val memory   = new Memory
        val page     = PageReader.read(database, 1, 5, memory)
        database.send(bytes)
        database.reader.onComplete()
        assertEquals(memory.reserved.toList, expected)
        assertEquals(done(page).size, 1)
    }
  }

  test("a page has up to PAGING_MAX_BYTES, one byte more ends the reading") {
    try {
      ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyPagingMaxBytes, "2000")
      val database = new Database
      val page     = PageReader.read(database, 10, 5, new Memory)
      database.send(1000, 1000)
      database.reader.onComplete()
      assertEquals(done(page).size, 2)
      assertEquals(database.cancelled, false)
      val large  = new Database
      val failed = PageReader.read(large, 10, 5, new Memory)
      large.send(1000, 1001)
      assertEquals(
        failed.value.flatMap(_.failed.toOption).collect {
          case e: MongoCampException => e.statusCode.code
        },
        Some(400)
      )
      assertEquals(large.cancelled, true)
    }
    finally {
      ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyPagingMaxBytes, "0")
      ()
    }
  }

  private def withCollection(name: String, textBytes: Int)(body: MongoDAO[Document] => Unit): Unit = {
    val dao = MongoDatabase.databaseProvider.dao(s"$name-${System.nanoTime()}")
    try {
      dao
        .insertMany(
          (1 to 3).map(
            i => Document("_id" -> i, "text" -> "x" * textBytes)
          )
        )
        .result()
      body(dao)
    }
    finally {
      dao.drop().result()
      ()
    }
  }

  test("a batch is as large as the documents of the collection allow") {
    withCollection("read-batch", 4000) {
      dao =>
        val size = ReadBatch.size(dao)
        assert(size > 120 && size < 135, size.toString)
    }
    // without an average size
    withCollection("read-batch-empty", 10) {
      dao =>
        dao.deleteMany(Map()).result()
        assertEquals(ReadBatch.size(dao), 100)
    }
  }

  test("a small page comes at once, a large one in parts of about 128 KB, the size of a collection is kept a while") {
    withCollection("page-batch", 32000) {
      dao =>
        assertEquals(PageReader.batchSize(dao, 10), 10)
        assertEquals(PageReader.batchSize(dao, 20), 20)
        assertEquals(PageReader.batchSize(dao, 21), 8)
        // the documents get small, the size of before counts
        dao.deleteMany(Map()).result()
        dao.insertOne(Document("_id" -> 1)).result()
        assertEquals(PageReader.batchSize(dao, 1000), 8)
    }
    withCollection("page-batch-small", 10) {
      dao => assertEquals(PageReader.batchSize(dao, 30), 30)
    }
  }

}
