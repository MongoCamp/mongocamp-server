package dev.mongocamp.server.service

import dev.mongocamp.server.model.JsonSchema
import dev.mongocamp.server.model.SchemaAnalysisField
import dev.mongocamp.server.model.SchemaAnalysisFieldType
import dev.mongocamp.server.service.SchemaAnalyzer.ArrayElementText
import munit.FunSuite
import scala.collection.mutable.ArrayBuffer

class JsonSchemaWriterSuite extends FunSuite {

  private def field(name: String, types: String*)(subFields: SchemaAnalysisField*): SchemaAnalysisField =
    SchemaAnalysisField(name, name, types.toList.map(SchemaAnalysisFieldType(_, 1, 1)), 1, 1, ArrayBuffer(subFields*))

  private def elements(types: String*)(subFields: SchemaAnalysisField*): SchemaAnalysisField = field(ArrayElementText, types*)(subFields*)

  private def write(fields: SchemaAnalysisField*): JsonSchema = JsonSchemaWriter.write("test", fields.toList)

  private def property(field: SchemaAnalysisField): Map[String, Any] = write(field).definitions("Test").properties(field.name)

  private val string  = Map("type" -> "string")
  private val integer = Map("type" -> "integer")

  test("a field that is a list or another value") {
    assertEquals(
      property(field("tags", "string", "array")(elements("int")())),
      Map[String, Any]("anyOf" -> List(string, Map("type" -> "array", "items" -> integer)))
    )
  }

  test("a list with elements of several types") {
    assertEquals(
      property(field("tags", "array")(elements("string", "int")())),
      Map[String, Any]("type" -> "array", "items" -> Map("anyOf" -> List(string, integer)))
    )
  }

  test("a list of lists") {
    assertEquals(
      property(field("matrix", "array")(elements("array")(elements("int")()))),
      Map[String, Any]("type" -> "array", "items" -> Map("type" -> "array", "items" -> integer))
    )
  }

  test("a list that is always empty allows every element") {
    assertEquals(property(field("tags", "array")()), Map[String, Any]("type" -> "array", "items" -> Map()))
    assertEquals(property(field("tags", "string", "array")()), Map[String, Any]("anyOf" -> List(string, Map("type" -> "array", "items" -> Map()))))
  }

  test("a field that is an object or a list of objects has a definition for each of them") {
    val schema = write(field("address", "object", "array")(field("city", "string")(), elements("object")(field("zip", "int")())))
    assertEquals(
      schema.definitions("Test").properties("address"),
      Map[String, Any](
        "anyOf" -> List(Map("$ref" -> "#/definitions/Address"), Map("type" -> "array", "items" -> Map("$ref" -> "#/definitions/Address_1")))
      )
    )
    assertEquals(schema.definitions("Address").properties, Map[String, Map[String, Any]]("city" -> string))
    assertEquals(schema.definitions("Address_1").properties, Map[String, Map[String, Any]]("zip" -> integer))
  }

  test("the types of MongoDB become types of the JSON schema") {
    val allowed = Set("string", "number", "integer", "boolean", "null", "object", "array")
    val types = List("double", "string", "binData", "undefined", "objectId", "bool", "date", "null", "regex", "dbPointer", "javascript", "symbol") ++
      List("javascriptWithScope", "int", "timestamp", "long", "decimal", "minKey", "maxKey")
    assertEquals(types.map(JsonSchemaWriter.convertFieldType(_).name).filterNot(allowed), List())
    assertEquals(JsonSchemaWriter.convertFieldType("bool").name, "boolean")
    assertEquals(JsonSchemaWriter.convertFieldType("decimal").name, "number")
  }

}
