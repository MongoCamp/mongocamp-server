package dev.mongocamp.server.database.paging

import com.mongodb.client.model.Facet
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

  def paginate(rows: Long, page: Long): PaginationResult[org.bson.BsonDocument] = {
    PagingCheck.check(rows, page)

    val skip = (page - 1) * rows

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
