package dev.mongocamp.server.database.paging

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.database.DocumentCount
import dev.mongocamp.server.database.QueryTime
import io.circe.Decoder
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.ObservableFuture
import scala.concurrent.Await

case class MongoPaginatedFilter[A <: Any](dao: MongoDAO[A], filter: Bson = Map(), sort: Bson = Map(), projection: Bson = Map())(implicit decoder: Decoder[A]) {

  /** The database counts and reads the page at the same time, both can take long without an index for the filter. */
  def paginate(rows: Long, page: Long, withCount: Boolean = true): PaginationResult[A] = {
    PagingCheck.check(rows, page)
    val maxTime  = QueryTime.query
    val skip     = (page - 1) * rows
    val counting = Option.when(withCount)(DocumentCount.count(dao, filter, maxTime))
    val reading  = dao.collection.find(filter).sort(sort).projection(projection).limit(rows.toInt).skip(skip.toInt).maxTime(maxTime).toFuture()
    val paginationInfo = counting match {
      case Some(count) => PaginationInfo(Await.result(count, QueryTime.waitFor(maxTime)), rows, page)
      case None        => PaginationInfo(None, rows, page, None)
    }
    val documents = Await.result(reading, QueryTime.waitFor(maxTime))
    PaginationResult(documents.map(dao.documentToObject(_, decoder)).toList, paginationInfo)
  }

}
