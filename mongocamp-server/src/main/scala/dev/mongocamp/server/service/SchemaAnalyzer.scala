package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertFields
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.model
import dev.mongocamp.server.model._
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.service.AggregationService.convertToBsonPipeline
import dev.mongocamp.server.service.SchemaPipelineBuilder.schemaAggregation
import dev.mongocamp.server.service.SchemaPipelineBuilder.ArrayItemMark
import dev.mongocamp.server.service.SchemaPipelineBuilder.NameSeparator
import org.mongodb.scala.documentToUntypedDocument
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.DurationInt

object SchemaAnalyzer {
  private[service] val ArrayElementText = "[array element]"

  // must be a def: copy() is shallow, so with a shared val every field created from it shares the same mutable subFields buffer
  // and the fields of all earlier requests (and of all other collections) would be returned
  def emptyField = model.SchemaAnalysisField("ROOT", "", List(), -1, -1, ArrayBuffer())

  def analyzeSchema(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): SchemaAnalysis = {
    val dao           = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
    val dbResponse    = dao.findAggregated(convertToBsonPipeline(schemaAggregation(depth, sample)), allowDiskUse = true).resultList(3.minutes.toSeconds.toInt)
    val countResponse = dao.count().result()
    val sampledDataCountOption: Option[Long] = dbResponse
      .find(
        document => document.getString("n").equalsIgnoreCase("_id")
      )
      .map(_.getLongValue("c"))
    val sampledDataCount = sampledDataCountOption.getOrElse(-1L)
    val fieldsMap        = mutable.Map[String, model.SchemaAnalysisField]()
    fieldsMap.put(emptyField.name, emptyField.copy(count = sampledDataCount))
    dbResponse.foreach(
      document => {
        val documentMap        = mapFromDocument(document)
        val fullName           = documentMap.get("n").map(_.toString).getOrElse("")
        var name: String       = fullName
        var parentName: String = emptyField.name
        var percentage: Double = 0
        val fieldCount         = document.getLongValue("c")

        if (fullName.contains(NameSeparator)) {
          val fieldNames = fullName.split(NameSeparator.charAt(0))
          name = fieldNames.last
          val parentFields = fieldNames.splitAt(fieldNames.length - 1)
          parentName = parentFields._1.mkString(".")
        }
        else {
          percentage = fieldCount / sampledDataCount.toDouble
        }

        val parent = fieldsMap.getOrElse(
          parentName, {
            val newF = emptyField.copy(name = parentName)
            fieldsMap.put(parentName, newF)
            newF
          }
        )

        if (fullName.contains(NameSeparator)) {
          percentage = fieldCount.toDouble / parent.count.toDouble
        }
        val types: List[SchemaAnalysisFieldType] = documentMap
          .get("T")
          .map(_.asInstanceOf[List[Map[String, Any]]])
          .getOrElse(List())
          .map(
            typeDocument => {
              val doc                         = documentFromScalaMap(convertFields(typeDocument))
              val count                       = doc.getLongValue("c")
              val fieldTypePercentage: Double = count.toDouble / parent.count.toDouble
              SchemaAnalysisFieldType(doc.getStringValue("t"), count, fieldTypePercentage)
            }
          )

        val newField = model.SchemaAnalysisField(name.replace(ArrayItemMark, ArrayElementText), fullName, types, fieldCount, percentage, ArrayBuffer())

        parent.subFields.addOne(newField)
        fieldsMap.put(s"$parentName$NameSeparator$name".replace("ROOT.", ""), newField)
      }
    )

    // both are Long: without toDouble every sample that is smaller than the collection gave 0
    val fieldPercentage: Double = if (countResponse != 0) sampledDataCount.toDouble / countResponse else 0
    model.SchemaAnalysis(countResponse, sampledDataCount, fieldPercentage, fieldsMap.get("ROOT").map(_.subFields).getOrElse(ArrayBuffer()))
  }

  /** The fields of the analysis as a flat list: one entry per path with the types of its values and how often they were found. */
  def flattenFields(fields: Iterable[SchemaAnalysisField]): List[FieldInfo] =
    fields.toList.flatMap(
      field =>
        FieldInfo(
          field.fullName.replace(NameSeparator + ArrayItemMark, ArrayItemMark),
          field.fieldTypes.map(
            fieldType => FieldTypeCount(fieldType.fieldType, fieldType.count)
          )
        ) :: flattenFields(field.subFields)
    )

  def fieldInfos(authorizedCollectionRequest: AuthorizedCollectionRequest, depth: Int, sample: Option[Int]): List[FieldInfo] =
    flattenFields(analyzeSchema(authorizedCollectionRequest, depth, sample).fields)

}
