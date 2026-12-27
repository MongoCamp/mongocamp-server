package dev.mongocamp.server.converter

import io.circe.parser
import io.circe.DecodingFailure
import io.circe.Json
import org.joda.time.DateTime

/** The ends of what is read from JSON: exact numbers, nested levels, dates and booleans. */
class CirceSchemaSuite extends munit.FunSuite {

  private object Format extends CirceSchema

  private def read(json: String): Any = Format.decodeFromJson(parser.parse(json).toOption.get)

  test("a number stays exact if a Decimal128 can hold it and a Double cannot") {
    List("0.123456789012345678", "0.1234567890123456789012345678901234").foreach(
      number => assertEquals(read(number), BigDecimal.exact(number))
    )
    // 17 digits are a Double, 35 digits and too small numbers have no place in a Decimal128
    List("0.12345678901234567", "0.12345678901234567890123456789012345", "1.23456789012345678901e-6100", "0.5").foreach(
      number => assertEquals(read(number), number.toDouble)
    )
    // 2 to the power of -25: a Double has the same value, but the text has 18 digits
    assertEquals(read("0.0000000298023223876953125"), BigDecimal.exact("0.0000000298023223876953125"))
  }

  test("as many nested levels as allowed, and one more") {
    def nested(levels: Int): Json = (1 to levels).foldLeft(Json.fromInt(1))(
      (json, _) => Json.arr(json)
    )
    Format.decodeFromJson(nested(CirceSchema.MaxJsonDepth))
    intercept[DecodingFailure](Format.decodeFromJson(nested(CirceSchema.MaxJsonDepth + 1)))
    assertEquals(CirceSchema.isTooDeep(nested(CirceSchema.MaxJsonDepth).noSpaces), false)
    assertEquals(CirceSchema.isTooDeep(nested(CirceSchema.MaxJsonDepth + 1).noSpaces), true)
  }

  test("booleans and dates") {
    assertEquals(read("""{"a": true, "b": false}"""), Map[String, Any]("a" -> true, "b" -> false))
    assertEquals(IsoInstant.parse("2024-06-15T12:00:00Z").map(_.getMillis), Some(1718452800000L))
    assertEquals(IsoInstant.parse("2024-06-15T14:00:00.000000001+02:00").map(_.getMillis), Some(1718452800000L))
    // the last one has an offset and is long enough, but it has no seconds
    List("2024-06-15T12:00:00", "2024-13-15T12:00:00Z", "x2024-06-15T12:00:00Z", "2024-06-15T12:00+02:00").foreach(
      text => assertEquals(IsoInstant.parse(text), Option.empty[DateTime])
    )
  }

  test("a document inside of a value is an object with its fields") {
    val document = org.mongodb.scala.Document("name" -> "a", "inner" -> org.mongodb.scala.Document("count" -> 1))
    assertEquals(Format.encodeAnyToJson(Map("document" -> document)).noSpaces, """{"document":{"name":"a","inner":{"count":1}}}""")
  }

  test("every kind of value of a document has a JSON form, an unknown one is null") {
    val values = scala.collection.immutable
      .ListMap[String, Any]("big" -> BigInt("123456789012345678901"), "float" -> 1.5f, "time" -> new DateTime(0L), "set" -> Set(1), "unknown" -> new Object())
    assertEquals(
      Format.encodeAnyToJson(values).noSpaces,
      """{"big":123456789012345678901,"float":1.5,"time":"1970-01-01T00:00:00.000Z","set":[1],"unknown":null}"""
    )
  }

}
