package dev.mongocamp.server.service

import dev.mongocamp.server.model._
import dev.mongocamp.server.service.SchemaAnalyzer.ArrayElementText
import java.util.Locale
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
        if (field.percentageOfParent == 1.0) {
          requiredFields.addOne(field.name)
        }
        properties.put(field.name, schemaOf(field, field.name, map, names))
      }
    )
    val jsonSchemaDefinition = JsonSchemaDefinition("object", objectName, additionalProperties = false, requiredFields.toList, properties.toMap)
    map.put(objectName, jsonSchemaDefinition)
  }

  /** The types of MongoDB (`$type`) as types of the JSON schema, an unknown one keeps its name. */
  def convertFieldType(fieldType: String): JsonSchemaFieldType = fieldType.toLowerCase(Locale.ROOT) match {
    case "objectid"                                                                                => JsonSchemaFieldType("string", Some("^[0-9a-fA-F]{24}$"))
    case "date"                                                                                    => JsonSchemaFieldType("string", None, Some("date-time"))
    case "int" | "long"                                                                            => JsonSchemaFieldType("integer")
    case "double" | "float" | "decimal"                                                            => JsonSchemaFieldType("number")
    case "bool"                                                                                    => JsonSchemaFieldType("boolean")
    case "bindata" | "regex" | "javascript" | "javascriptwithscope" | "symbol" | "dbpointer"       => JsonSchemaFieldType("string")
    case "timestamp" | "minkey" | "maxkey"                                                         => JsonSchemaFieldType("object")
    case "undefined"                                                                               => JsonSchemaFieldType("null")
    case _                                                                                         => JsonSchemaFieldType(fieldType)
  }

  /** The schema of a field or of the elements of a list: `anyOf` for several types, a value can match two of them (5 is an integer and a number). `name` is for
    * the definitions of objects.
    */
  private def schemaOf(
    field: SchemaAnalysisField,
    name: String,
    map: mutable.Map[String, JsonSchemaDefinition],
    names: mutable.Map[String, Int]
  ): Map[String, Any] = {
    val schemas = field.fieldTypes
      .map(
        t => schemaOfType(t.fieldType, field, name, map, names)
      )
      .distinct
    schemas match {
      // nothing is known, an empty schema allows all values
      case Nil           => Map()
      case single :: Nil => single
      case several       => Map("anyOf" -> several)
    }
  }

  private def schemaOfType(
    fieldType: String,
    field: SchemaAnalysisField,
    name: String,
    map: mutable.Map[String, JsonSchemaDefinition],
    names: mutable.Map[String, Int]
  ): Map[String, Any] = {
    // a field can be an object in one document and a list in another one
    val (elements, objectFields) = field.subFields.toList.partition(_.name == ArrayElementText)
    if (fieldType.equalsIgnoreCase("array")) {
      Map("type" -> "array", "items" -> elements.headOption.map(schemaOf(_, name, map, names)).getOrElse(Map()))
    }
    else if (fieldType.equalsIgnoreCase("object")) {
      val objectName = uniqueObjectName(name, names)
      fieldsToJsonSchemaDefinition(map, names, objectName, objectFields)
      Map("$ref" -> s"#/definitions/$objectName")
    }
    else {
      typeSchema(fieldType)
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
