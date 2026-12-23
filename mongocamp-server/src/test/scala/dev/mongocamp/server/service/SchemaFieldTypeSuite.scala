package dev.mongocamp.server.service

class SchemaFieldTypeSuite extends munit.FunSuite {


  test("an ObjectId is a text with a pattern in the JSON schema") {
    val fieldType = SchemaService.convertFieldType("objectId")
    assertEquals(fieldType.name, "string")
    assertEquals(fieldType.pattern, Some("^[0-9a-fA-F]{24}$"))
  }

  test("the other types are unchanged") {
    assertEquals(SchemaService.convertFieldType("date").format, Some("date-time"))
    assertEquals(List("int", "long", "double", "string").map(SchemaService.convertFieldType(_).name), List("integer", "integer", "number", "string"))
  }
}
