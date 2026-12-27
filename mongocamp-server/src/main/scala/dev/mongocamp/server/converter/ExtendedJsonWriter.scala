package dev.mongocamp.server.converter

import dev.mongocamp.server.exception.MongoCampException
import io.circe.parser.parse
import io.circe.Json
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneOffset
import org.bson.json.Converter
import org.bson.json.JsonMode
import org.bson.json.JsonWriterSettings
import org.bson.json.StrictJsonWriter
import org.bson.BsonArray
import org.bson.BsonBoolean
import org.bson.BsonDateTime
import org.bson.BsonDocument
import org.bson.BsonDouble
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonNull
import org.bson.BsonObjectId
import org.bson.BsonString
import org.bson.BsonValue
import scala.collection.immutable.SeqMap

/** The documents of a response with the types of the values, as MongoDB Extended JSON: the query parameter `extendedJson`.
  *   - `relaxed`, the default: numbers are numbers except integers beyond 2^53 (`{"$numberLong": ...}`, a JavaScript client would round them), the other types
  *     are wrappers (`{"$oid": ...}`, `{"$date": "2024-06-15T12:00:00Z"}`, `{"$numberDecimal": "10.25"}`)
  *   - `canonical`: every number has a wrapper too (`{"$numberInt": "5"}`, `{"$numberLong": "5"}`, `{"$numberDouble": "1.5"}`), so nothing is lost for a 64 bit
  *     integer or a double that is a whole number
  *
  * A text that looks like an ISO-8601 instant is `{"$string": "..."}` in both modes (a plain one is read as a date in a request body). The wrappers are the
  * ones that are read in a request body ([[ExtendedJsonConverter]], `$date`, `$numberLong`), what is read in canonical mode can be sent as it is. `plain` is
  * the format of 1.x without types: an ObjectId and a date as text.
  */
object ExtendedJsonWriter {

  // the greatest integer that a JavaScript number holds exactly
  private val MaxSafeInteger = 9007199254740991L

  private val relaxedInt64: Converter[java.lang.Long] = (value: java.lang.Long, writer: StrictJsonWriter) =>
    if (!isSafe(value)) {
      writer.writeStartObject()
      writer.writeString("$numberLong", value.toString)
      writer.writeEndObject()
    }
    else writer.writeNumber(value.toString)

  sealed trait Mode {
    def name: String
    def settings: JsonWriterSettings
  }

  case object Relaxed extends Mode {
    val name     = "relaxed"
    val settings = JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).int64Converter(relaxedInt64).build()
  }

  case object Canonical extends Mode {
    val name     = "canonical"
    val settings = JsonWriterSettings.builder().outputMode(JsonMode.EXTENDED).build()
  }

  val Modes: List[Mode] = List(Relaxed, Canonical)

  val PlainName = "plain"

  /** The mode of the query parameter, None for `plain`. Without the parameter it is the default of the route. Another value is a bad request. */
  def parseMode(value: Option[String], default: Option[Mode] = Some(Relaxed)): Option[Mode] =
    value
      .map(_.trim)
      .filter(_.nonEmpty)
      .map(
        text =>
          if (text.equalsIgnoreCase(PlainName)) None
          else
            Some(
              Modes
                .find(_.name.equalsIgnoreCase(text))
                .getOrElse(
                  throw MongoCampException.badRequestException(s"extendedJson has to be ${(Modes.map(_.name) :+ PlainName).mkString(" or ")}, not `$text`")
                )
            )
      )
      .getOrElse(default)

  /** In the order of the document: MongoDB compares embedded documents with it, and a client sends back what it has read. */
  def toMap(document: BsonDocument, mode: Mode): Map[String, Any] = {
    val fields = SeqMap.newBuilder[String, Any]
    document.forEach(
      (key, value) => fields.addOne((key, toValue(value, mode)))
    )
    fields.result()
  }

  // the frequent types directly, without the text of the document in between. The driver writes the other ones, and the values with a special form (NaN, a date
  // before 1970)
  private def toValue(value: BsonValue, mode: Mode): Any = value match {
    case string: BsonString     => markText(string.getValue)
    case int: BsonInt32         => if (mode == Relaxed) int.getValue.toLong else Map("$numberInt" -> int.getValue.toString)
    case long: BsonInt64        => if (mode == Relaxed && isSafe(long.getValue)) long.getValue else Map("$numberLong" -> long.getValue.toString)
    case boolean: BsonBoolean   => boolean.getValue
    case _: BsonNull            => null
    case objectId: BsonObjectId => Map("$oid" -> objectId.getValue.toHexString)
    case double: BsonDouble if mode == Relaxed && isPlain(double.getValue) =>
      // a whole number is a number without a fraction
      if (double.getValue.isWhole) double.getValue.toLong else double.getValue
    case date: BsonDateTime if mode == Relaxed && date.getValue >= 0 && date.getValue <= MaxIsoDate =>
      Map("$date" -> DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(date.getValue).atOffset(ZoneOffset.UTC)))
    case date: BsonDateTime if mode == Canonical => Map("$date" -> Map("$numberLong" -> date.getValue.toString))
    case document: BsonDocument                  =>
      // a field of the user with the name of the wrapper, its text is not marked
      if (document.size() == 1 && document.containsKey("$date") && document.get("$date").isString)
        Map("$date" -> document.getString("$date").getValue)
      else toMap(document, mode)
    case array: BsonArray =>
      val values = List.newBuilder[Any]
      array.forEach(
        element => values.addOne(toValue(element, mode))
      )
      values.result()
    case other => viaText(new BsonDocument("value", other), mode)("value")
  }

  // the last millisecond of the year 9999
  private val MaxIsoDate = 253402300799999L

  private def isSafe(value: Long): Boolean = value <= MaxSafeInteger && value >= -MaxSafeInteger

  // not NaN or infinite, no negative zero and no whole number beyond the exact ones
  private def isPlain(value: Double): Boolean =
    java.lang.Double.isFinite(value) && (!value.isWhole || (Math.abs(value) <= MaxSafeInteger && !(value == 0 && 1 / value < 0)))

  /** The same by the JSON text of the driver, which knows every type. */
  private[converter] def viaText(document: BsonDocument, mode: Mode): Map[String, Any] =
    parse(document.toJson(mode.settings)).fold(
      error => throw error,
      json =>
        json.asObject
          .map(
            fields =>
              SeqMap.from(
                fields.toIterable.map(
                  entry => (entry._1, toValue(entry._2))
                )
              )
          )
          .getOrElse(Map())
    )

  private def markText(string: String): Any = if (IsoInstant.parse(string).isDefined) Map(CirceSchema.TextMarker -> string) else string

  // A text that looks like a date is {"$string": ...}: a plain ISO string in a request body is read as a date, so what is read here would be a date when it is
  // sent back. Dates are {"$date": ...}, so the two cannot be mixed up.
  private def toValue(json: Json): Any =
    json.fold(
      null,
      boolean => boolean,
      number => number.toLong.getOrElse(number.toDouble),
      markText,
      array => array.toList.map(toValue),
      obj =>
        // the ISO string of {"$date": "..."} is the date itself, it is not a text
        if (obj.size == 1 && obj.contains("$date") && obj("$date").exists(_.isString))
          obj.toMap.map(
            entry => (entry._1, entry._2.asString.get)
          )
        else
          SeqMap.from(
            obj.toIterable.map(
              entry => (entry._1, toValue(entry._2))
            )
          )
    )
}
