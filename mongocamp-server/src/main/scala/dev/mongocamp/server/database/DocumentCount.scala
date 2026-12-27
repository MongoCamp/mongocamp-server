package dev.mongocamp.server.database

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import java.util.concurrent.TimeUnit
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonInt64
import org.bson.BsonString
import org.bson.BsonValue
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.CountOptions
import org.mongodb.scala.MongoClient
import org.mongodb.scala.ObservableFuture
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

object DocumentCount {

  // countDocuments of the driver is an aggregation, a $match refuses them
  private val OnlyInFind = Set("$where", "$near", "$nearSphere")

  /** The number of the documents that the filter matches, for every filter that a find accepts. */
  def count(dao: MongoDAO[?], filter: Bson, maxTime: FiniteDuration): Future[Long] = {
    val query = filter.toBsonDocument(classOf[BsonDocument], MongoClient.DEFAULT_CODEC_REGISTRY)
    if (contains(query)) {
      val command = new BsonDocument("count", new BsonString(dao.name)).append("query", query).append("maxTimeMS", new BsonInt64(maxTime.toMillis))
      MongoDatabase.databaseProvider
        .database(dao.databaseName)
        .runCommand(command, dao.collection.readPreference)
        .toFuture()
        .map(_.head.toBsonDocument.getNumber("n").longValue())(using ExecutionContext.parasitic)
    }
    else dao.count(filter, CountOptions().maxTime(maxTime.toMillis, TimeUnit.MILLISECONDS)).toFuture().map(_.head)(using ExecutionContext.parasitic)
  }

  private def contains(value: BsonValue): Boolean = value match {
    case document: BsonDocument =>
      document.asScala.exists(
        entry => OnlyInFind.contains(entry._1) || contains(entry._2)
      )
    case array: BsonArray => array.asScala.exists(contains)
    case _                => false
  }
}
