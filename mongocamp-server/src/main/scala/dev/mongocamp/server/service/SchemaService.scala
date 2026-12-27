package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.schema.JsonSchema
import dev.mongocamp.driver.mongodb.schema.SchemaAnalysis
import dev.mongocamp.driver.mongodb.schema.SchemaAnalysisField
import dev.mongocamp.driver.mongodb.schema.SchemaExplorer
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.QueryTime
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.FieldInfo
import dev.mongocamp.server.model.FieldTypeCount
import org.mongodb.scala.Document
import org.mongodb.scala.MongoCollection
import scala.concurrent.duration.FiniteDuration

/** The schema of a collection, the analysis itself is part of the mongodb-driver. */
object SchemaService {

  private val explorer = new SchemaExplorer()

  /** The analysis can read all documents, so the database ends it after `QUERY_MAX_TIME` like every other query. */
  private class LimitedDao(collectionName: String, limit: FiniteDuration) extends MongoDAO[Document](MongoDatabase.databaseProvider, collectionName) {
    override def collection: MongoCollection[Document] = super.collection.withTimeout(limit)
  }

  private def limitedDao(collectionName: String): MongoDAO[Document] = {
    val limit = QueryTime.query
    if (limit.length == 0) MongoDatabase.databaseProvider.dao(collectionName) else new LimitedDao(collectionName, limit)
  }

  /** The names of the fields on the first level. The same query as `columnNames` of the driver, that one knows no time limit. */
  def columnNames(collectionName: String, sample: Option[Int]): List[String] = {
    val sampleStage = sample
      .map(
        size => Map("$sample" -> Map("size" -> size))
      )
      .toList
    val pipeline = sampleStage ++ List(
      Map("$project" -> Map("fields" -> Map("$objectToArray" -> "$$ROOT"))),
      Map("$unwind"  -> "$fields"),
      Map("$group"   -> Map("_id" -> null, "names" -> Map("$addToSet" -> "$fields.k")))
    )
    limitedDao(collectionName)
      .findAggregated(
        pipeline.map(
          stage => documentFromScalaMap(stage)
        )
      )
      .resultList(QueryTime.waitFor(QueryTime.query))
      .flatMap(mapFromDocument(_).get("names"))
      .flatMap(_.asInstanceOf[List[String]])
  }

  def analyzeSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): SchemaAnalysis =
    explorer.analyzeSchema(limitedDao(authorizedCollectionRequest.collection), depth, sample)

  def detectSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): JsonSchema =
    explorer.detectSchema(limitedDao(authorizedCollectionRequest.collection), depth, sample)

  /** The fields of the analysis as a flat list: one entry per path with the types of its values and how often they were found. */
  def fieldInfos(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): List[FieldInfo] =
    flattenFields(analyzeSchema(authorizedCollectionRequest, depth, sample).fields)

  private def flattenFields(fields: Iterable[SchemaAnalysisField]): List[FieldInfo] =
    fields.toList.flatMap(
      field =>
        FieldInfo(
          // the driver separates the elements of a list like a field: `tags.[]`
          field.fullName.replace(".[]", "[]"),
          field.fieldTypes.map(
            fieldType => FieldTypeCount(fieldType.fieldType, fieldType.count)
          )
        ) :: flattenFields(field.subFields)
    )

}
