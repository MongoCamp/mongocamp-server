package dev.mongocamp.server.service

import dev.mongocamp.server.converter.TapirSchema
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.JsonSchema

/** The entry point for everything about the schema of a collection. */
object SchemaService extends TapirSchema {

  export JsonSchemaWriter.convertFieldType
  export JsonSchemaWriter.JsonSchemaFieldType
  export SchemaAnalyzer.analyzeSchema
  export SchemaAnalyzer.emptyField
  export SchemaAnalyzer.fieldInfos
  export SchemaAnalyzer.flattenFields
  export SchemaPipelineBuilder.addToParents
  export SchemaPipelineBuilder.createBranch
  export SchemaPipelineBuilder.createLet
  export SchemaPipelineBuilder.createTypeField
  export SchemaPipelineBuilder.fieldValue
  export SchemaPipelineBuilder.generateFieldName
  export SchemaPipelineBuilder.processArray
  export SchemaPipelineBuilder.processArrayField
  export SchemaPipelineBuilder.processField
  export SchemaPipelineBuilder.processObject
  export SchemaPipelineBuilder.processObjectField
  export SchemaPipelineBuilder.AggregationField

  def detectSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): JsonSchema = {
    val analysis = analyzeSchema(authorizedCollectionRequest, depth, sample)
    JsonSchemaWriter.write(authorizedCollectionRequest.collection, analysis.fields.toList)
  }

}
