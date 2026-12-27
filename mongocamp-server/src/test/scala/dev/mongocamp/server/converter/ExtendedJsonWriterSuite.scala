package dev.mongocamp.server.converter

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.exception.MongoCampException
import io.circe.Json
import org.bson.BsonArray
import org.bson.BsonDateTime
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonJavaScript
import org.bson.BsonJavaScriptWithScope
import org.bson.BsonString
import org.bson.BsonSymbol
import org.bson.BsonUndefined
import org.bson.BsonValue
import scala.jdk.CollectionConverters._

class ExtendedJsonWriterSuite extends munit.FunSuite {

  // the decoder of the request bodies of the server and the test client
  private object Decoder extends CirceSchema

  // every type of the database, written as canonical Extended JSON that the driver reads
  private val original = BsonDocument.parse("""{
      |  "_id": {"$oid": "507f1f77bcf86cd799439011"},
      |  "int": {"$numberInt": "5"},
      |  "long": {"$numberLong": "9007199254740993"},
      |  "double": {"$numberDouble": "2.0"},
      |  "fraction": {"$numberDouble": "1.5"},
      |  "decimal": {"$numberDecimal": "10.25"},
      |  "date": {"$date": {"$numberLong": "1718452800000"}},
      |  "oid": {"$oid": "507f1f77bcf86cd799439012"},
      |  "binary": {"$binary": {"base64": "AQID", "subType": "00"}},
      |  "uuid": {"$binary": {"base64": "Ej5FZ+ibEtOkVkJmFEAAAA==", "subType": "04"}},
      |  "timestamp": {"$timestamp": {"t": 1700000000, "i": 3}},
      |  "regex": {"$regularExpression": {"pattern": "^a", "options": "i"}},
      |  "min": {"$minKey": 1},
      |  "max": {"$maxKey": 1},
      |  "text": "2024-06-15T12:00:00Z",
      |  "flag": true,
      |  "nothing": null,
      |  "nested": {"list": [{"$numberInt": "1"}, "a", {"$numberDecimal": "2"}], "child": {"n": {"$numberLong": "7"}}}
      |}""".stripMargin)

  test("canonical: every number has a wrapper") {
    val map = ExtendedJsonWriter.toMap(original, ExtendedJsonWriter.Canonical)
    assertEquals(map("_id"), Map("$oid" -> "507f1f77bcf86cd799439011"))
    assertEquals(map("int"), Map("$numberInt" -> "5"))
    assertEquals(map("long"), Map("$numberLong" -> "9007199254740993"))
    assertEquals(map("double"), Map("$numberDouble" -> "2.0"))
    assertEquals(map("decimal"), Map("$numberDecimal" -> "10.25"))
    assertEquals(map("date"), Map("$date" -> Map("$numberLong" -> "1718452800000")))
    assertEquals(map("timestamp"), Map("$timestamp" -> Map("t" -> 1700000000L, "i" -> 3L)))
    assertEquals(map("min"), Map("$minKey" -> 1L))
    // a text that looks like a date is marked, a plain ISO string would be read as a date
    assertEquals(map("text"), Map("$string" -> "2024-06-15T12:00:00Z"))
    assertEquals(map("flag"), true)
    assertEquals(map("nothing"), null)
    assertEquals(map("nested").asInstanceOf[Map[String, Any]]("list"), List(Map("$numberInt" -> "1"), "a", Map("$numberDecimal" -> "2")))
  }

  test("relaxed: numbers are numbers, the other types have a wrapper") {
    val map = ExtendedJsonWriter.toMap(original, ExtendedJsonWriter.Relaxed)
    assertEquals(map("int"), 5L)
    assertEquals(map("long"), Map("$numberLong" -> "9007199254740993"))
    assertEquals(map("fraction"), 1.5)
    assertEquals(map("decimal"), Map("$numberDecimal" -> "10.25"))
    assertEquals(map("date"), Map("$date" -> "2024-06-15T12:00:00Z"))
    assertEquals(map("_id"), Map("$oid" -> "507f1f77bcf86cd799439011"))
    assertEquals(map("text"), Map("$string" -> "2024-06-15T12:00:00Z"))
    assertEquals(map("nested").asInstanceOf[Map[String, Any]]("list"), List(1L, "a", Map("$numberDecimal" -> "2")))
  }

  test("what is read in canonical mode can be written as it is: the document in the database has the same types") {
    val map       = ExtendedJsonWriter.toMap(original, ExtendedJsonWriter.Canonical)
    val converted = documentFromScalaMap(MongoCampBsonConverter.convertFields(map)).toBsonDocument
    assertEquals(converted, original)
  }

  test("relaxed: only integers that a JavaScript number cannot hold have a wrapper") {
    val document = BsonDocument.parse(
      """{"safe": {"$numberLong": "9007199254740991"}, "big": {"$numberLong": "9007199254740992"}, "negative": {"$numberLong": "-9007199254740992"}}"""
    )
    assertEquals(
      ExtendedJsonWriter.toMap(document, ExtendedJsonWriter.Relaxed),
      Map[String, Any]("safe" -> 9007199254740991L, "big" -> Map("$numberLong" -> "9007199254740992"), "negative" -> Map("$numberLong" -> "-9007199254740992"))
    )
  }

  test("the direct way gives the same as the JSON of the driver") {
    val values = List[BsonValue](
      new BsonDouble(0.0),
      new BsonDouble(-0.0),
      new BsonDouble(-3.0),
      new BsonDouble(1e15),
      new BsonDouble(9007199254740993.0),
      new BsonDouble(1e300),
      new BsonDouble(1e-7),
      new BsonDouble(0.1),
      new BsonDouble(123456789.125),
      new BsonDouble(Double.NaN),
      new BsonDouble(Double.PositiveInfinity),
      new BsonInt32(Int.MinValue),
      new BsonInt64(Long.MinValue),
      new BsonInt64(Long.MaxValue),
      new BsonInt64(0),
      new BsonDateTime(0),
      new BsonDateTime(-1),
      new BsonDateTime(1718452800120L),
      new BsonDateTime(1718452800001L),
      new BsonDateTime(1718452860000L),
      new BsonDateTime(253402300799999L),
      new BsonDateTime(253402300800000L),
      new BsonDateTime(Long.MinValue),
      new BsonString(""),
      new BsonString("quote \" slash \\ line \n tab \t zero \u0000 umlaut ä emoji 😀"),
      new BsonString("2024-13-99T12:00:00Z"),
      new BsonDocument("$date", new BsonString("2024-06-15T12:00:00Z")),
      new BsonDocument("$date", new BsonInt32(1)),
      new BsonDocument("$oid", new BsonString("x")),
      new BsonDocument("$string", new BsonString("a")),
      new BsonDocument(),
      new BsonArray(),
      new BsonUndefined(),
      new BsonSymbol("s"),
      new BsonJavaScript("f()")
    )
    val special = new BsonDocument()
    values.zipWithIndex.foreach(
      (value, index) => special.append(s"v$index", value)
    )
    special.append("list", new BsonArray(values.asJava)).append("child", special.clone())
    for {
      document <- List(original, special)
      mode     <- ExtendedJsonWriter.Modes
    } {
      val direct = ExtendedJsonWriter.toMap(document, mode)
      val text   = ExtendedJsonWriter.viaText(document, mode)
      text.keys.foreach(
        // as JSON too: 1 and 1.0 are equal in Scala
        key => assertEquals((key, Decoder.encodeAnyToJson(direct(key)).noSpaces), (key, Decoder.encodeAnyToJson(text(key)).noSpaces))
      )
      assertEquals(direct, text)
    }
  }

  test("the mode of the query parameter") {
    assertEquals(ExtendedJsonWriter.parseMode(None), Some(ExtendedJsonWriter.Relaxed))
    assertEquals(ExtendedJsonWriter.parseMode(Some("")), Some(ExtendedJsonWriter.Relaxed))
    assertEquals(ExtendedJsonWriter.parseMode(None, None), None)
    assertEquals(ExtendedJsonWriter.parseMode(Some("Plain")), None)
    assertEquals(ExtendedJsonWriter.parseMode(Some("relaxed")), Some(ExtendedJsonWriter.Relaxed))
    assertEquals(ExtendedJsonWriter.parseMode(Some(" Canonical ")), Some(ExtendedJsonWriter.Canonical))
    val exception = intercept[MongoCampException](ExtendedJsonWriter.parseMode(Some("legacy")))
    assertEquals(exception.statusCode.code, 400)
    assert(exception.getMessage.contains("relaxed or canonical or plain"), exception.getMessage)
  }

  test("a text with the wrapper $string stays a text, in the decoder of the requests and in the converter") {
    val json    = Json.obj("a" -> Json.obj("$string" -> Json.fromString("2024-06-15T12:00:00Z")), "b" -> Json.fromString("2024-06-15T12:00:00Z"))
    val decoded = Decoder.decodeFromJson(json).asInstanceOf[Map[String, Any]]
    assertEquals(decoded("a"), Map("$string" -> "2024-06-15T12:00:00Z"))
    assert(decoded("b").isInstanceOf[org.joda.time.DateTime], s"${decoded("b")}")
    val converted = MongoCampBsonConverter.convertFields(decoded)
    assertEquals(converted("a"), "2024-06-15T12:00:00Z")
    assert(converted("b").isInstanceOf[java.util.Date])
    val nested = MongoCampBsonConverter.convertFields(Map("c" -> List(Map("$string" -> "x"), Map("d" -> Map("$string" -> "y")))))
    assertEquals(nested("c"), List("x", Map("d" -> "y")))
    intercept[MongoCampException](MongoCampBsonConverter.convertFields(Map("c" -> Map("$string" -> 5))))
  }

  test("a value with one field of the driver keeps its content, a text in it that looks like a date is marked") {
    val script = new BsonJavaScriptWithScope("f()", new BsonDocument("a", new BsonInt32(1)))
    val values = new BsonDocument("script", script).append("symbol", new BsonSymbol("2024-06-15T12:00:00Z"))
    val map    = ExtendedJsonWriter.toMap(values, ExtendedJsonWriter.Relaxed)
    assertEquals(map("script"), Map("$code" -> "f()", "$scope" -> Map("a" -> 1L)))
    assertEquals(map("symbol"), Map("$symbol" -> Map("$string" -> "2024-06-15T12:00:00Z")))
  }

  test("relaxed: the greatest and the smallest safe integer are numbers") {
    List(9007199254740991L, -9007199254740991L).foreach {
      value =>
        assertEquals(ExtendedJsonWriter.toMap(new BsonDocument("n", new BsonInt64(value)), ExtendedJsonWriter.Relaxed), Map[String, Any]("n" -> value))
    }
    List(9007199254740992L, -9007199254740992L).foreach {
      value =>
        val expected = Map[String, Any]("n" -> Map("$numberLong" -> value.toString))
        assertEquals(ExtendedJsonWriter.toMap(new BsonDocument("n", new BsonInt64(value)), ExtendedJsonWriter.Relaxed), expected)
    }
  }

}
