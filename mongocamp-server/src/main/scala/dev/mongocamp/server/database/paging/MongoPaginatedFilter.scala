package dev.mongocamp.server.database.paging

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.database.DocumentCount
import dev.mongocamp.server.database.QueryTime
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import io.circe.Decoder
import org.bson.RawBsonDocument
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.Filters
import org.mongodb.scala.model.Projections
import org.mongodb.scala.FindObservable
import org.mongodb.scala.ObservableFuture
import scala.concurrent.Await

case class MongoPaginatedFilter[A <: Any](dao: MongoDAO[A], filter: Bson = Map(), sort: Bson = Map(), projection: Bson = Map())(implicit decoder: Decoder[A]) {

  import MongoPaginatedFilter.SortValues

  def paginate(paging: Paging, memory: RequestMemory = RequestMemory.unlimited): PaginationResult[A] = {
    val rows = paging.rowsPerPage.getOrElse(PagingFunctions.DefaultRowsPerPage)
    paging.after match {
      case Some(_) if paging.page.isDefined => throw MongoCampException.badRequestException("page and after cannot be combined.")
      case Some(token)                      => paginateAfter(rows, token, paging.count, memory)
      case None                             => paginatePage(rows, paging.page.getOrElse(1L), paging.count, memory)
    }
  }

  def paginate(rows: Long, page: Long): PaginationResult[A] = paginatePage(rows, page, withCount = true, RequestMemory.unlimited)

  private def paginatePage(rows: Long, page: Long, withCount: Boolean, memory: RequestMemory): PaginationResult[A] = {
    PagingCheck.check(rows, page)
    val skip               = (page - 1) * rows
    val (count, documents) = read(rows, withCount, memory)(_.find[RawBsonDocument](filter).sort(sort).projection(projection).skip(skip.toInt))
    val paginationInfo     = count.map(PaginationInfo(_, rows, page)).getOrElse(PaginationInfo(None, rows, Some(page), None))
    PaginationResult(
      documents.map(
        document => dao.documentToObject(Document(PageReader.decode(document)), decoder)
      ),
      paginationInfo
    )
  }

  /** @param token
    *   the end of the page before, empty for the first page
    */
  private def paginateAfter(rows: Long, token: String, withCount: Boolean, memory: RequestMemory): PaginationResult[A] = {
    PagingCheck.check(rows, 1)
    val cursor     = PagingCursor(sort.toBsonDocument)
    val pageFilter = if (token.isEmpty) filter else Filters.and(filter, cursor.filterAfter(token))
    // the database gives the sort values of a document, also if the projection does not have these fields
    val fields             = Projections.fields(projection, Projections.meta(SortValues, "sortKey"))
    val (count, documents) = read(rows, withCount, memory)(_.find[RawBsonDocument](pageFilter).sort(cursor.sort).projection(fields))
    val contents           = documents.map(PageReader.decode)
    val sortValues         = contents.map(_.remove(SortValues).asArray())
    val next               = Option.when(contents.size == rows)(cursor.token(sortValues.last))
    val all                = count.map(PaginationInfo(_, rows, 1))
    val paginationInfo     = PaginationInfo(count, rows, None, all.flatMap(_.pagesCount), next)
    PaginationResult(
      contents.map(
        content => dao.documentToObject(Document(content), decoder)
      ),
      paginationInfo
    )
  }

  /** The database counts and reads the page at the same time, both can take long without an index for the filter. */
  private def read(rows: Long, withCount: Boolean, memory: RequestMemory)(
    find: org.mongodb.scala.MongoCollection[Document] => FindObservable[RawBsonDocument]
  ): (Option[Long], List[RawBsonDocument]) = {
    val maxTime  = QueryTime.query
    val counting = Option.when(withCount)(DocumentCount.count(dao, filter, maxTime))
    val batch    = PageReader.batchSize(dao, rows)
    val reading  = PageReader.read(find(dao.collection).limit(rows.toInt).batchSize(batch).maxTime(maxTime), rows, batch, memory)
    val count    = counting.map(Await.result(_, QueryTime.waitFor(maxTime)))
    (count, Await.result(reading, QueryTime.waitFor(maxTime) + memory.longestWait))
  }

}

object MongoPaginatedFilter {
  private val SortValues = "__mongocampSortValues"
}
