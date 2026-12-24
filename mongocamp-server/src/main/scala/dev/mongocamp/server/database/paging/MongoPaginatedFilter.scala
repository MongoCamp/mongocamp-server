package dev.mongocamp.server.database.paging

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.exception.MongoCampException
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonValue
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.MongoClient
import org.mongodb.scala.ObservableFuture
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

case class MongoPaginatedFilter[A <: Any](dao: MongoDAO[A], filter: Bson = Map(), sort: Bson = Map(), projection: Bson = Map()) {

  /** The database counts and reads the page at the same time, both can take long without an index for the filter. */
  def paginate(rows: Long, page: Long, withCount: Boolean = true): PaginationResult[A] = {
    PagingCheck.check(rows, page)
    if (!withCount) MongoPaginatedFilter.refuseJavaScript(filter)
    val skip     = (page - 1) * rows
    val counting = Option.when(withCount)(dao.count(filter).toFuture())
    val reading  = dao.find(filter, sort, projection, rows.toInt, skip.toInt).toFuture()
    // the count first: it refuses more filters than the page ($where, $near), its error is the clearer answer
    val paginationInfo = counting match {
      case Some(count) => PaginationInfo(Await.result(count, MongoPaginatedFilter.MaxWait).head, rows, page)
      case None        => PaginationInfo(None, rows, page, None)
    }
    PaginationResult(Await.result(reading, MongoPaginatedFilter.MaxWait).toList, paginationInfo)
  }

  def countResult: Long = dao.count(filter).result()

}

object MongoPaginatedFilter {
  // like the driver for the page
  private val MaxWait = 10.seconds

  // the count refuses $where, without a count it would run in the database
  private def refuseJavaScript(filter: Bson): Unit = {
    def scan(value: BsonValue): Unit = value match {
      case document: BsonDocument =>
        if (document.containsKey("$where")) throw MongoCampException.badRequestException("$where is not allowed in this filter")
        document.values().forEach(scan(_))
      case array: BsonArray => array.forEach(scan(_))
      case _                =>
    }
    scan(filter.toBsonDocument(classOf[BsonDocument], MongoClient.DEFAULT_CODEC_REGISTRY))
  }
}
