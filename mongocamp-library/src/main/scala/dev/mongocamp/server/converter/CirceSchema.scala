package dev.mongocamp.server.converter

import dev.mongocamp.server.model.MongoCampConfiguration
import io.circe.Decoder
import io.circe.Decoder.Result
import io.circe.DecodingFailure
import io.circe.Encoder
import io.circe.HCursor
import io.circe.Json
import java.util.Date
import org.bson.types.ObjectId
import org.joda.time.DateTime
import org.mongodb.scala.Document
import scala.concurrent.duration.Duration
import scala.util.Try

// Encoder[Any] matches every type, so it has to rank below the more specific instances of CirceSchema (Scala 3 reports them as ambiguous otherwise)
trait LowPriorityCirceSchema { self: CirceSchema =>

  implicit val AnyFormat: Encoder[Any] & Decoder[Any] = new Encoder[Any] with Decoder[Any] {
    override def apply(a: Any): Json = encodeAnyToJson(a)

    override def apply(c: HCursor): Result[Any] = {
      Decoder.decodeJson
        .emapTry(
          a => Try(decodeFromJson(a))
        )
        .apply(c)
    }
  }

}

object CirceSchema {

  /** The key of the wrapper `{"$string": "..."}`: a text that looks like a date stays a text. */
  val TextMarker = "$string"

  /** More nested levels are refused: the conversion is recursive and the stack overflow of a deeper value ends the JVM. MongoDB stores less levels anyway. */
  val MaxJsonDepth = 200

  /** True if the text has more than [[MaxJsonDepth]] nested levels. To be asked before the text is parsed: also the error message of circe for a value of the
    * wrong type is written recursively.
    */
  def isTooDeep(json: String): Boolean = {
    var depth    = 0
    var inString = false
    var index    = 0
    while (index < json.length && depth <= MaxJsonDepth) {
      json.charAt(index) match {
        case '\\' if inString        => index += 1
        case '"'                     => inString = !inString
        case '[' | '{' if !inString  => depth += 1
        case ']' | '}' if !inString  => depth -= 1
        case _                       =>
      }
      index += 1
    }
    depth > MaxJsonDepth
  }
}

trait CirceSchema extends LowPriorityCirceSchema {

  implicit val DateFormat: Encoder[Date] & Decoder[Date] = new Encoder[Date] with Decoder[Date] {
    override def apply(a: Date): Json = Encoder.encodeString.apply(a.toInstant.toString)

    override def apply(c: HCursor): Result[Date] = Decoder.decodeString
      .map(
        s => new DateTime(s).toDate
      )
      .apply(c)
  }

  implicit val DateTimeFormat: Encoder[DateTime] & Decoder[DateTime] = new Encoder[DateTime] with Decoder[DateTime] {
    override def apply(a: DateTime): Json = Encoder.encodeString.apply(a.toInstant.toString)

    override def apply(c: HCursor): Result[DateTime] = Decoder.decodeString
      .map(
        s => new DateTime(s)
      )
      .apply(c)
  }

  implicit val ObjectIdFormat: Encoder[ObjectId] & Decoder[ObjectId] = new Encoder[ObjectId] with Decoder[ObjectId] {
    override def apply(a: ObjectId): Json = Encoder.encodeString.apply(a.toHexString)

    override def apply(c: HCursor): Result[ObjectId] = Decoder.decodeString
      .map(
        s => new ObjectId(s)
      )
      .apply(c)
  }

  implicit val MapStringAnyFormat: Encoder[Map[String, Any]] & Decoder[Map[String, Any]] = new Encoder[Map[String, Any]] with Decoder[Map[String, Any]] {
    override def apply(a: Map[String, Any]): Json = encodeMapStringAny(a)

    override def apply(c: HCursor): Result[Map[String, Any]] = Decoder.decodeMap[String, Any].apply(c)
  }

  implicit val ConfigFormat: Encoder[MongoCampConfiguration] = new Encoder[MongoCampConfiguration] {
    override def apply(a: MongoCampConfiguration): Json = encodeAnyToJson(a)
  }

  def encodeMapStringAny(a: Map[String, Any]): Json = {
    Json.fromFields(
      a.iterator
        .map(
          entry => (entry._1, encodeAnyToJson(entry._2))
        )
        .toList
    )
  }

  /** Throws a DecodingFailure if the value has more than [[CirceSchema.MaxJsonDepth]] nested levels. */
  def decodeFromJson(json: Json, depth: Int = 0): Any = {
    if (depth > CirceSchema.MaxJsonDepth) {
      throw DecodingFailure(s"the JSON has more than ${CirceSchema.MaxJsonDepth} nested levels", List())
    }
    json match {
      case a if a.isNumber =>
        val value = a.asNumber.get
        val long  = value.toLong
        if (long.isDefined) {
          long.get
        }
        else {
          value.toDouble
        }
      case a if a.isString =>
        val string = a.asString.get
        IsoInstant.parse(string).getOrElse(string)
      case a if a.isBoolean => a.asBoolean.getOrElse(false)
      case a if a.isArray =>
        a.asArray.get.toList.map(
          e => decodeFromJson(e, depth + 1)
        )
      case a if a.isObject =>
        val fields = a.asObject.get.toMap
        // {"$string": "..."} is a text that must stay a text: the value is not read as a date, MongoCampBsonConverter unwraps it
        if (fields.size == 1 && fields.contains(CirceSchema.TextMarker) && fields(CirceSchema.TextMarker).isString) {
          Map(CirceSchema.TextMarker -> fields(CirceSchema.TextMarker).asString.get)
        }
        else {
          fields.map(
            e => (e._1, decodeFromJson(e._2, depth + 1))
          )
        }
      case a if a.isNull => null
      case _             => null
    }
  }

  def encodeAnyToJson(a: Any, deepth: Int = 0): Json = {
    a match {
      case s: String         => Json.fromString(s)
      case b: Boolean        => Json.fromBoolean(b)
      case l: Long           => Json.fromLong(l)
      case i: Int            => Json.fromInt(i)
      case bi: BigInt        => Json.fromBigInt(bi)
      case bd: BigDecimal    => Json.fromBigDecimal(bd)
      case d: Double         => Json.fromDoubleOrNull(d)
      case f: Float          => Json.fromFloatOrNull(f)
      case d: Date           => Encoder.encodeString.apply(d.toInstant.toString)
      case d: DateTime       => Encoder.encodeString.apply(d.toInstant.toString)
      case d: Duration       => Json.fromString(d.toString)
      case o: ObjectId       => Encoder.encodeString.apply(o.toHexString)
      case m: Map[String, _] => encodeMapStringAny(m)
      case seq: Seq[_] =>
        Json.arr(
          seq.map(
            e => encodeAnyToJson(e, deepth)
          ): _*
        )
      case set: Set[_] =>
        Json.arr(
          set
            .map(
              e => encodeAnyToJson(e, deepth)
            )
            .toList: _*
        )
      case product: Product =>
        val productElementNames = product.productElementNames.toList
        val fieldMap = productElementNames
          .map(
            key => {
              val index = productElementNames.indexOf(key)
              (key, product.productElement(index))
            }
          )
          .toMap
        encodeAnyToJson(fieldMap)
      case r: Document => encodeAnyToJson(r.toMap)
      case any: Any =>
        if (deepth < 256) {
          encodeAnyToJson(any, deepth + 1)
        }
        else {
          Json.Null
        }
      case _ =>
        Json.Null
    }
  }

}
