package dev.mongocamp.server.converter

import dev.mongocamp.driver.mongodb._
import io.circe.parser
import io.circe.Json
import org.bson._
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.scalacheck.Gen
import org.scalacheck.Prop._
import org.scalacheck.Test
import scala.jdk.CollectionConverters._

/** Random documents: what is read from the server and sent back is stored as the same document again. */
class JsonRoundTripSuite extends munit.ScalaCheckSuite {

  private object Format extends CirceSchema

  override def scalaCheckTestParameters: Test.Parameters = super.scalaCheckTestParameters.withMinSuccessfulTests(2000).withMaxSize(8)

  // texts that look like something else are the interesting ones. `$` and `_id` have a meaning of their own, see MongoCampBsonConverter
  private val text: Gen[String] = Gen.oneOf(
    Gen.alphaNumStr,
    Gen.stringOf(Gen.oneOf(Gen.asciiPrintableChar, Gen.oneOf('ä', '€', '"', '\\', '\n', '\u0001'))),
    Gen.oneOf(
      "2024-06-15T12:00:00Z",
      "2024-06-15T12:00:00.123+02:00",
      "2024-06-15",
      "true",
      "null",
      "5",
      "507f1f77bcf86cd799439011",
      "\uD83D\uDE00",
      "$date",
      ""
    )
  )
  private val key: Gen[String] = Gen.oneOf(Gen.identifier.map(_.take(8)), Gen.oneOf("date", "a b", "ä", "1", "base64", "value"))

  private val int: Gen[BsonValue] = Gen.oneOf(Gen.choose(Int.MinValue, Int.MaxValue), Gen.oneOf(0, 1, -1, Int.MaxValue, Int.MinValue)).map(new BsonInt32(_))
  private val long: Gen[BsonValue] =
    Gen.oneOf(Gen.choose(Long.MinValue, Long.MaxValue), Gen.oneOf(0L, 9007199254740991L, 9007199254740993L, Long.MinValue)).map(new BsonInt64(_))
  private val double: Gen[BsonValue] = Gen
    .oneOf(
      Gen.double,
      Gen.choose(-1e300, 1e300),
      Gen.oneOf(0.0, -0.0, 2.0, 1e17, 0.1, Double.MinPositiveValue, Double.NaN, Double.PositiveInfinity, Double.NegativeInfinity)
    )
    .map(new BsonDouble(_))

  private val scalar: Gen[BsonValue] = Gen.oneOf(
    text.map(new BsonString(_)),
    int,
    long,
    double,
    Gen.oneOf(true, false).map(new BsonBoolean(_)),
    Gen.const(new BsonNull()),
    Gen.oneOf(Gen.choose(-62135596800000L, 253402300799999L), Gen.oneOf(0L, -1L, 253402300800000L, Long.MaxValue)).map(new BsonDateTime(_)),
    Gen
      .listOfN(12, Gen.choose(Byte.MinValue, Byte.MaxValue))
      .map(
        bytes => new BsonObjectId(new ObjectId(bytes.toArray))
      ),
    Gen
      .oneOf("0", "1.10", "-0.0", "1E+3", "12345678901234567890.123", "NaN", "Infinity")
      .map(
        number => new BsonDecimal128(Decimal128.parse(number))
      ),
    Gen
      .listOf(Gen.choose(Byte.MinValue, Byte.MaxValue))
      .flatMap(
        bytes =>
          Gen
            .oneOf(0, 5, 128, 255)
            .map(
              kind => new BsonBinary(kind.toByte, bytes.toArray)
            )
      ),
    Gen.uuid.map(new BsonBinary(_)),
    Gen
      .zip(Gen.choose(Int.MinValue, Int.MaxValue), Gen.choose(0, 100))
      .map(
        time => new BsonTimestamp(time._1, time._2)
      ),
    Gen
      .zip(Gen.alphaNumStr, Gen.oneOf("", "i", "im"))
      .map(
        regex => new BsonRegularExpression(regex._1, regex._2)
      ),
    Gen.oneOf(new BsonMinKey(), new BsonMaxKey())
  )

  private def value(depth: Int): Gen[BsonValue] =
    if (depth == 0) scalar
    else
      Gen.frequency(
        6 -> scalar,
        1 -> Gen
          .choose(0, 7)
          .flatMap(Gen.listOfN(_, value(depth - 1)))
          .map(
            values => new BsonArray(values.asJava)
          ),
        2 -> document(depth - 1)
      )

  private def document(depth: Int): Gen[BsonDocument] =
    Gen
      .choose(0, 8)
      .flatMap(Gen.listOfN(_, Gen.zip(key, value(depth))))
      .map(
        fields =>
          new BsonDocument(
            fields
              .map(
                field => new BsonElement(field._1, field._2)
              )
              .asJava
          )
      )

  /** The way of a document to a client and back: the response as text, the body of the request, the stored document. */
  private def sentBack(original: BsonDocument, mode: ExtendedJsonWriter.Mode): BsonDocument = {
    val text = Format.encodeMapStringAny(ExtendedJsonWriter.toMap(original, mode)).noSpaces
    val body = parser.parse(text).flatMap(_.as[Map[String, Any]](using Format.MapStringAnyFormat)).fold(throw _, identity)
    documentFromScalaMap(MongoCampBsonConverter.convertFields(body)).toBsonDocument
  }

  // equal documents of the driver can have another order of the fields, MongoDB compares it
  private def written(document: BsonDocument): String = document.toJson(ExtendedJsonWriter.Canonical.settings)

  // relaxed has only one kind of number, the value has to stay
  private def withoutNumberTypes(value: BsonValue): BsonValue = value match {
    case int: BsonInt32 => new BsonInt64(int.longValue())
    // a whole number has no fraction, up to the 64 bit of a long. -0.0 is equal to 0
    case double: BsonDouble if double.getValue.isWhole && math.abs(double.getValue) < Long.MaxValue.toDouble => new BsonInt64(double.longValue())
    case array: BsonArray => new BsonArray(array.asScala.map(withoutNumberTypes).asJava)
    case document: BsonDocument =>
      new BsonDocument(
        document.asScala
          .map(
            field => new BsonElement(field._1, withoutNumberTypes(field._2))
          )
          .toList
          .asJava
      )
    case other => other
  }

  property("a document in canonical mode is the same after it was sent back") {
    forAll(document(3))(
      original => assertEquals(written(sentBack(original, ExtendedJsonWriter.Canonical)), written(original))
    )
  }

  property("a document in relaxed mode has the same values after it was sent back") {
    forAll(document(3)) {
      original =>
        assertEquals(
          written(withoutNumberTypes(sentBack(original, ExtendedJsonWriter.Relaxed)).asDocument()),
          written(withoutNumberTypes(original).asDocument())
        )
    }
  }

  property("the driver reads the canonical text as the same document") {
    forAll(document(3)) {
      original =>
        // {"$string": ...} is an addition of MongoCamp
        def standard(json: Json): Json = json.arrayOrObject(
          json,
          values => Json.fromValues(values.map(standard)),
          fields =>
            if (fields.size == 1) fields(CirceSchema.TextMarker).getOrElse(Json.fromJsonObject(fields.mapValues(standard)))
            else Json.fromJsonObject(fields.mapValues(standard))
        )
        val text = standard(Format.encodeMapStringAny(ExtendedJsonWriter.toMap(original, ExtendedJsonWriter.Canonical))).noSpaces
        assertEquals(written(BsonDocument.parse(text)), written(original))
    }
  }

}
