package dev.mongocamp.server.service

import dev.mongocamp.server.model._
import dev.mongocamp.server.service.SchemaAnalyzer.ArrayElementText
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer

object JsonSchemaWriter {
  case class JsonSchemaFieldType(name: String, pattern: Option[String] = None, format: Option[String] = None)

  /** The schema of the fields of a collection; every object gets its own definition, named after its field. */
  def write(collection: String, fields: List[SchemaAnalysisField]): JsonSchema = {
    val names      = mutable.Map[String, Int]()
    val objectName = uniqueObjectName(collection, names)
    val map        = mutable.Map[String, JsonSchemaDefinition]()
    fieldsToJsonSchemaDefinition(map, names, objectName, fields)
    JsonSchema(objectName, map.toMap)
  }

  private def fieldsToJsonSchemaDefinition(
    map: mutable.Map[String, JsonSchemaDefinition],
    names: mutable.Map[String, Int],
    objectName: String,
    fields: List[SchemaAnalysisField]
  ): Unit = {
    val requiredFields = ArrayBuffer[String]()
    val properties     = mutable.Map[String, Map[String, Any]]()
    fields.foreach(
      field => {
        val fieldMap = mutable.Map[String, Any]()
        // only a field with an object gets a definition and uses up a name
        lazy val fieldObjectName = uniqueObjectName(field.name, names)
        if (field.percentageOfParent == 1.0) {
          requiredFields.addOne(field.name)
        }
        if (field.fieldTypes.size == 1) {
          val t = field.fieldTypes.head
          fieldMap ++= typeSchema(t.fieldType)
          val mapping: Map[String, Any] = if (t.fieldType.equalsIgnoreCase("array")) {
            val items = {
              // only empty arrays: nothing is known about the items, an empty schema allows all of them
              val itemTypes     = field.subFields.headOption.map(_.fieldTypes.size).getOrElse(0)
              lazy val subField = field.subFields.head
              if (itemTypes == 0) {
                Map[String, Any]()
              }
              else if (itemTypes == 1) {
                if (subField.fieldTypes.head.fieldType.equalsIgnoreCase("object")) {
                  fieldsToJsonSchemaDefinition(map, names, fieldObjectName, subField.subFields.toList)
                  Map("$ref" -> s"#/definitions/$fieldObjectName")
                }
                else {
                  typeSchema(subField.fieldTypes.head.fieldType)
                }
              }
              else {
                Map("oneOf" -> getOneOfMapping(field, fieldObjectName, map, names))
              }
            }
            Map("type" -> "array", "items" -> items)
          }
          else if (t.fieldType.equalsIgnoreCase("object")) {
            fieldsToJsonSchemaDefinition(map, names, fieldObjectName, field.subFields.toList)
            Map("$ref" -> s"#/definitions/$fieldObjectName")
          }
          else {
            typeSchema(t.fieldType)
          }
          mapping.foreach(
            element => fieldMap.put(element._1, element._2)
          )
        }
        else {
          fieldMap.put("oneOf", getOneOfMapping(field, fieldObjectName, map, names))
        }
        properties.put(field.name, fieldMap.toMap)
      }
    )
    val jsonSchemaDefinition = JsonSchemaDefinition("object", objectName, additionalProperties = false, requiredFields.toList, properties.toMap)
    map.put(objectName, jsonSchemaDefinition)
  }

  def convertFieldType(fieldType: String): JsonSchemaFieldType = {
    val numberTypes     = List("double", "float")
    val fullNumberTypes = List("int", "long")
    if (fieldType.equalsIgnoreCase("objectId")) {
      JsonSchemaFieldType("string", Some("^[0-9a-fA-F]{24}$"))
    }
    else if (fieldType.equalsIgnoreCase("date")) {
      JsonSchemaFieldType("string", None, Some("date-time"))
    }
    else if (fullNumberTypes.exists(_.equalsIgnoreCase(fieldType))) {
      JsonSchemaFieldType("integer")
    }
    else if (numberTypes.exists(_.equalsIgnoreCase(fieldType))) {
      JsonSchemaFieldType("number")
    }
    else {
      JsonSchemaFieldType(fieldType)
    }
  }

  private def typeSchema(fieldType: String): Map[String, Any] = {
    val convertedFieldType = convertFieldType(fieldType)
    val mutableMap         = mutable.Map[String, Any]()
    mutableMap.put("type", convertedFieldType.name)
    convertedFieldType.pattern.foreach(
      value => mutableMap.put("pattern", value)
    )
    convertedFieldType.format.foreach(
      value => mutableMap.put("format", value)
    )
    mutableMap.toMap
  }

  private def getOneOfMapping(
    field: SchemaAnalysisField,
    fieldObjectName: => String,
    map: mutable.Map[String, JsonSchemaDefinition],
    names: mutable.Map[String, Int]
  ) = {
    field.fieldTypes
      .map(
        t => {
          if (t.fieldType.equalsIgnoreCase("array")) {
            val arrayItemType = field.subFields.find(_.name.equalsIgnoreCase(ArrayElementText)).map(_.fieldTypes.head.fieldType).getOrElse("Error")
            typeSchema(arrayItemType)
          }
          else if (t.fieldType.equalsIgnoreCase("object")) {
            fieldsToJsonSchemaDefinition(map, names, fieldObjectName, field.subFields.toList)
            Map("$ref" -> s"#/definitions/$fieldObjectName")
          }
          else {
            typeSchema(t.fieldType)
          }
        }
      )
      .distinct
  }

  /** The name of a definition: letters only, `_1`, `_2`, … for a name that is already used. `names` counts the uses. */
  private def uniqueObjectName(fieldName: String, names: mutable.Map[String, Int]): String = {
    // nothing is left of a name of digits, for example the keys of a map by id
    val objectName = Option(camelCaseObjectName(fieldName)).filter(_.nonEmpty).getOrElse("Object")
    val uses       = names.getOrElse(objectName, 0)
    names.put(objectName, uses + 1)
    if (uses == 0) objectName else s"${objectName}_$uses"
  }

  private def camelCaseObjectName(objectName: String) = {
    objectName.split("[^a-zA-Z]").map(_.capitalize).mkString.trim
  }

}
