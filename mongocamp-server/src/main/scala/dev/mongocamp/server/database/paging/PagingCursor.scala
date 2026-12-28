package dev.mongocamp.server.database.paging

import dev.mongocamp.server.exception.MongoCampException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import org.bson.json.JsonMode
import org.bson.json.JsonWriterSettings
import org.mongodb.scala.bson.BsonArray
import org.mongodb.scala.bson.BsonDocument
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.BsonValue
import scala.jdk.CollectionConverters._
import scala.util.Try

/** The order of the documents for a list that is read with `after`: a page starts behind the last document of the page before instead of skipping all documents
  * before it. The `_id` is always the last field, so no two documents are equal.
  *
  * The token is the sort and the sort values of the last document as Extended JSON, which keeps the types of the values. MongoDB compares only values of the
  * same type with `$gt` and `$lt`, so a field of the sort must have the same type in all documents, or be null or missing.
  */
case class PagingCursor(fields: List[(String, Int)]) {

  import PagingCursor._

  def sort: BsonDocument = document(fields.map {
    case (field, direction) => field -> BsonInt32(direction)
  })

  private def sortOfToken = BsonArray.fromIterable(fields.map {
    case (field, direction) => BsonArray(BsonString(field), BsonInt32(direction))
  })

  def token(sortValues: BsonArray): String = {
    val content = document(List("s" -> sortOfToken, "v" -> sortValues)).toJson(CanonicalJson)
    val token   = Base64.getUrlEncoder.withoutPadding().encodeToString(content.getBytes(UTF_8))
    if (token.length > MaxTokenLength) {
      throw MongoCampException.badRequestException("the values of the sort are too long for the parameter after, sort by other fields or use page")
    }
    token
  }

  /** The documents behind the last one: `a > x OR (a = x AND b > y) OR ...` */
  def filterAfter(token: String): BsonDocument = {
    val values = sortValues(token)
    val branches = fields.zip(values).zipWithIndex.flatMap {
      case (((field, direction), value), index) =>
        val equal = fields.zip(values).take(index).map {
          case ((before, _), valueBefore) => document(List(before -> operator("$eq", valueBefore)))
        }
        behind(field, direction, value).map(
          condition => if (equal.isEmpty) condition else operator("$and", BsonArray.fromIterable(equal :+ condition))
        )
    }
    operator("$or", BsonArray.fromIterable(branches))
  }

  private def sortValues(token: String): List[BsonValue] =
    Try {
      val content = org.bson.BsonDocument.parse(new String(Base64.getUrlDecoder.decode(token), UTF_8))
      require(content.getArray("s") == sortOfToken)
      val values = content.getArray("v").getValues.asScala.toList
      require(values.size == fields.size)
      values
    }.getOrElse(throw MongoCampException.badRequestException("the parameter after is not valid for this sort"))

}

object PagingCursor {

  /** The server accepts no longer URLs than 2048 characters. */
  private val MaxTokenLength = 1500

  private val CanonicalJson = JsonWriterSettings.builder().outputMode(JsonMode.EXTENDED).build()

  def apply(sort: org.bson.BsonDocument): PagingCursor = {
    val fields = sort.asScala.toList.map {
      case (field, direction) if isDirection(direction) && !field.startsWith("$") => field -> direction.asNumber().intValue()
      case (field, _) => throw MongoCampException.badRequestException(s"a list with the parameter after can only be sorted by 1 or -1, not by $field")
    }
    PagingCursor(if (fields.exists(_._1 == "_id")) fields else fields :+ ("_id" -> 1))
  }

  private def isDirection(value: BsonValue): Boolean = value.isNumber && Set(1.0, -1.0).contains(value.asNumber().doubleValue())

  /** Null and missing come before every other value. */
  private def behind(field: String, direction: Int, value: BsonValue): Option[BsonDocument] = {
    val isNull = document(List(field -> operator("$eq", BsonNull())))
    if (direction > 0) Some(document(List(field -> (if (value.isNull) operator("$ne", value) else operator("$gt", value)))))
    else Option.when(!value.isNull)(operator("$or", BsonArray(document(List(field -> operator("$lt", value))), isNull)))
  }

  private def operator(name: String, value: BsonValue): BsonDocument = document(List(name -> value))

  private def document(elements: List[(String, BsonValue)]): BsonDocument = BsonDocument(elements)

}
