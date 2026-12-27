package dev.mongocamp.server.database

import dev.mongocamp.driver.mongodb._
import org.mongodb.scala.Document
import scala.util.Try

/** How many documents a stream reads with one call of the database. The batch is in the memory as a whole, so it depends on the size of the documents. */
object ReadBatch {

  private val Bytes = 512L * 1024

  private val Most    = 1000
  private val Least   = 8
  private val Unknown = 100

  private val averageSize =
    List(Document("$collStats" -> Document("storageStats" -> Document())), Document("$project" -> Document("size" -> "$storageStats.avgObjSize")))

  /** For documents of the average size of the collection. A view has none. */
  def size(dao: MongoDAO[?], bytes: Long = Bytes): Int = {
    val sizes = Try(
      dao.collection.aggregate[Document](averageSize).resultList().map(_.toBsonDocument).filter(_.containsKey("size")).map(_.getNumber("size").longValue())
    )
    // one document for every shard
    sizes.toOption.flatMap(_.filter(_ > 0).maxOption).map(ofSize(_, bytes)).getOrElse(Unknown)
  }

  private[database] def ofSize(average: Long, bytes: Long = Bytes): Int = math.min(math.max(bytes / math.max(average, 1), Least), Most).toInt
}
