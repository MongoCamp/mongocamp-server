package dev.mongocamp.server.database.paging

import com.mongodb.client.model.Facet
import com.mongodb.MongoCommandException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.database.QueryTime
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.Document
import org.mongodb.scala.model.Aggregates
import scala.jdk.CollectionConverters._

case class MongoPaginatedAggregation[A <: Any](dao: MongoDAO[A], allowDiskUse: Boolean = false, aggregationPipeline: List[Bson] = List()) {

  private val AggregationKeyMetaData      = "metadata"
  private val AggregationKeyData          = "data"
  private val AggregationKeyMetaDataTotal = "total"

  // the $count stage returns no document at all when the pipeline has no result
  private def totalCount(dbResponse: Document): Long = {
    val metaData = dbResponse.get(AggregationKeyMetaData).get.asArray()
    if (metaData.isEmpty) {
      0L
    }
    else {
      metaData.get(0).asDocument().get(AggregationKeyMetaDataTotal).asNumber().longValue()
    }
  }

  private def aggregate(pipeline: List[Bson]): Document = {
    val maxTime = QueryTime.query
    dao.collection.aggregate[Document](pipeline).allowDiskUse(allowDiskUse).maxTime(maxTime).result(QueryTime.waitFor(maxTime))
  }

  // the code of the database for a document that is too large, and for a $facet with more than 100 MB
  private val TooLarge = Set(10334, 4031700)

  /** The page and the count come from one query as one document, that is limited to 16 MB. A larger page is read again without this limit. */
  def paginate(rows: Long, page: Long): PaginationResult[org.bson.BsonDocument] = {
    PagingCheck.check(rows, page)
    val skip = (page - 1) * rows
    try paginateAtOnce(rows, page, skip)
    catch {
      case e: MongoCommandException if TooLarge.contains(e.getErrorCode) => paginateWithTwoQueries(rows, page, skip)
    }
  }

  private def paginateWithTwoQueries(rows: Long, page: Long, skip: Long): PaginationResult[org.bson.BsonDocument] = {
    val maxTime                    = QueryTime.query
    val listOfPaging: List[Bson]   = List(Map("$skip" -> skip), Map("$limit" -> rows))
    val listOfMetaData: List[Bson] = List(Map("$count" -> AggregationKeyMetaDataTotal))
    def run(stages: List[Bson]) =
      dao.collection.aggregate[Document](aggregationPipeline ++ stages).allowDiskUse(allowDiskUse).maxTime(maxTime).resultList(QueryTime.waitFor(maxTime))
    val documents = run(listOfPaging).map(_.toBsonDocument)
    val count     = run(listOfMetaData).headOption.flatMap(_.get(AggregationKeyMetaDataTotal)).map(_.asNumber().longValue()).getOrElse(0L)
    PaginationResult(documents, PaginationInfo(count, rows, page))
  }

  private def paginateAtOnce(rows: Long, page: Long, skip: Long): PaginationResult[org.bson.BsonDocument] = {

    val listOfMetaData: List[Bson] = List(Map("$count" -> AggregationKeyMetaDataTotal))
    val listOfPaging: List[Bson]   = List(Map("$skip" -> skip), Map("$limit" -> rows))

    val pipeline =
      aggregationPipeline ++ List(
        Aggregates.facet(new Facet(AggregationKeyMetaData, listOfMetaData.asJava), new Facet(AggregationKeyData, listOfPaging.asJava))
      )

    val dbResponse = aggregate(pipeline)

    val count: Long = totalCount(dbResponse)
    val list        = dbResponse.get("data").get.asArray().asScala.map(_.asDocument())
    PaginationResult(list.toList, PaginationInfo(count, rows, page))
  }

  def countResult: Long = {
    val listOfMetaData: List[Bson] = List(Map("$count" -> AggregationKeyMetaDataTotal))
    val listOfPaging: List[Bson]   = List(Map("$skip" -> 0), Map("$limit" -> 1))

    val pipeline = aggregationPipeline ++ List(
      Aggregates.facet(new Facet(AggregationKeyMetaData, listOfMetaData.asJava), new Facet(AggregationKeyData, listOfPaging.asJava))
    )
    val dbResponse = aggregate(pipeline)
    totalCount(dbResponse)
  }

}
