package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb.schema.JsonSchema
import dev.mongocamp.driver.mongodb.schema.SchemaAnalysis
import dev.mongocamp.driver.mongodb.schema.SchemaAnalysisField
import dev.mongocamp.driver.mongodb.schema.SchemaExplorer
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.FieldInfo
import dev.mongocamp.server.model.FieldTypeCount

/** The schema of a collection, the analysis itself is part of the mongodb-driver. */
object SchemaService {

  private val explorer = new SchemaExplorer()

  def analyzeSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): SchemaAnalysis =
    explorer.analyzeSchema(MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection), depth, sample)

  def detectSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): JsonSchema =
    explorer.detectSchema(MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection), depth, sample)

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
