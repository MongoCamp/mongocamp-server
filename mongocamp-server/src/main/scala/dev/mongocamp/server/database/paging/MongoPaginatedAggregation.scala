package dev.mongocamp.server.database.paging

import com.mongodb.client.model.Facet
import com.mongodb.MongoCommandException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.database.QueryTime
import dev.mongocamp.server.file.RequestMemory
import org.bson.RawBsonDocument
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.Document
import org.mongodb.scala.model.Aggregates
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.jdk.CollectionConverters._

case class MongoPaginatedAggregation[A <: Any](dao: MongoDAO[A], allowDiskUse: Boolean = false, aggregationPipeline: List[Bson] = List()) {

  private val AggregationKeyMetaData      = "metadata"
  private val AggregationKeyData          = "data"
  private val AggregationKeyMetaDataTotal = "total"
  private val AggregationKeyBytes         = "bytes"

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

  /** The page and the count come from one query as one document, that is limited to 16 MB. Of a large page the database only sends the size and the count, it
    * is read when there is memory for it.
    */
  def paginate(rows: Long, page: Long, memory: RequestMemory = RequestMemory.unlimited): PaginationResult[org.bson.BsonDocument] = {
    PagingCheck.check(rows, page)
    val skip = (page - 1) * rows
    try paginateAtOnce(rows, page, skip, memory)
    catch {
      case e: MongoCommandException if TooLarge.contains(e.getErrorCode) =>
        val documents = readPage(rows, skip, memory)
        PaginationResult(documents, PaginationInfo(countAll, rows, page))
    }
  }

  private def readPage(rows: Long, skip: Long, memory: RequestMemory): List[org.bson.BsonDocument] = {
    val maxTime                  = QueryTime.query
    val listOfPaging: List[Bson] = List(Map("$skip" -> skip), Map("$limit" -> rows))
    val batch                    = PageReader.batchSize(dao, rows)
    val documents = dao.collection.aggregate[RawBsonDocument](aggregationPipeline ++ listOfPaging).allowDiskUse(allowDiskUse).maxTime(maxTime).batchSize(batch)
    Await.result(PageReader.read(documents, rows, batch, memory), QueryTime.waitFor(maxTime) + memory.longestWait).map(PageReader.decode)
  }

  private def countAll: Long = {
    val maxTime                    = QueryTime.query
    val listOfMetaData: List[Bson] = List(Map("$count" -> AggregationKeyMetaDataTotal))
    dao.collection
      .aggregate[Document](aggregationPipeline ++ listOfMetaData)
      .allowDiskUse(allowDiskUse)
      .maxTime(maxTime)
      .resultList(QueryTime.waitFor(maxTime))
      .headOption
      .flatMap(_.get(AggregationKeyMetaDataTotal))
      .map(_.asNumber().longValue())
      .getOrElse(0L)
  }

  private def paginateAtOnce(rows: Long, page: Long, skip: Long, memory: RequestMemory): PaginationResult[org.bson.BsonDocument] = {

    val listOfMetaData: List[Bson] = List(Map("$count" -> AggregationKeyMetaDataTotal))
    val listOfPaging: List[Bson]   = List(Map("$skip" -> skip), Map("$limit" -> rows))

    val pipeline: List[Bson] =
      aggregationPipeline ++ List[Bson](
        Aggregates.facet(new Facet(AggregationKeyMetaData, listOfMetaData.asJava), new Facet(AggregationKeyData, listOfPaging.asJava)),
        Map("$set" -> Map(AggregationKeyBytes -> Map("$bsonSize" -> "$$ROOT"))),
        Map(
          "$set" -> Map(
            AggregationKeyData -> Map(
              "$cond" -> List(Map("$gt" -> List("$" + AggregationKeyBytes, RequestMemory.Threshold)), "$$REMOVE", "$" + AggregationKeyData)
            )
          )
        )
      )

    val dbResponse  = aggregate(pipeline)
    val count: Long = totalCount(dbResponse)
    val documents = dbResponse.get(AggregationKeyData) match {
      case Some(data) => data.asArray().asScala.map(_.asDocument()).toList
      case None =>
        val bytes = dbResponse.get(AggregationKeyBytes).get.asNumber().longValue()
        RequestMemory.checkPage(bytes)
        Await.result(memory.reserveAnswer(bytes), memory.longestWait + 10.seconds)
        readPage(rows, skip, memory)
    }
    PaginationResult(documents, PaginationInfo(count, rows, page))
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
