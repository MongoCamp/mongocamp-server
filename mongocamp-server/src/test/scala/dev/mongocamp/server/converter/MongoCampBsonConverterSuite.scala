package dev.mongocamp.server.converter

import dev.mongocamp.server.exception.MongoCampException
import java.util.Date
import org.bson.types.ObjectId

class MongoCampBsonConverterSuite extends munit.FunSuite {

  private val hex = "507f1f77bcf86cd799439011"

  private def refused(body: => Any): Unit = assertEquals(intercept[MongoCampException](body).statusCode.code, 400)

  test("an update: operators stay, a plain field is set, null removes it") {
    val operations = MongoCampBsonConverter.convertToOperationMap(Map("a" -> 1, "b" -> null, "$inc" -> Map("n" -> 2)))
    assertEquals(operations.keySet, Set("$inc", "$set", "$unset"))
    assertEquals(operations("$inc"), Map("n" -> 2))
    assertEquals(operations("$set").asInstanceOf[collection.Map[String, Any]].toMap, Map[String, Any]("a" -> 1))
    assertEquals(operations("$unset").asInstanceOf[collection.Map[String, Any]].toMap, Map[String, Any]("b" -> ""))
  }

  test("$date takes the canonical form, but no other map") {
    def date(value: Any) = MongoCampBsonConverter.convertFields(Map("d" -> Map("$date" -> value)))("d")
    assertEquals(date(Map("$numberLong" -> "1718452800000")), new Date(1718452800000L))
    refused(date(Map("$numberLong" -> "1718452800000", "other" -> 1)))
    refused(date(Map("other" -> 1)))
  }

  test("an id: only the operators for values convert their value") {
    assertEquals(MongoCampBsonConverter.convertIdValue(Map("$oid" -> hex)), new ObjectId(hex))
    assertEquals(
      MongoCampBsonConverter.convertIdValue(Map("$ne" -> hex, "$in" -> List(hex, 5), "$regex" -> hex)),
      Map("$ne" -> new ObjectId(hex), "$in" -> List(new ObjectId(hex), 5), "$regex" -> hex)
    )
    refused(MongoCampBsonConverter.convertIdValue(Map("$oid" -> "no-id")))
    refused(MongoCampBsonConverter.convertIdField("no-id"))
  }

  test("an id in a path is also searched as number if it looks like one") {
    assertEquals(MongoCampBsonConverter.pathIdFilter("name"), Map[String, Any]("_id" -> "name"))
    assertEquals(MongoCampBsonConverter.pathIdFilter(hex), Map[String, Any]("_id" -> new ObjectId(hex)))
    assertEquals(MongoCampBsonConverter.pathIdFilter("12"), Map[String, Any]("_id" -> Map("$in" -> List("12", 12L))))
  }

  test("$date and $numberLong take numbers, anything else is a bad request") {
    def date(value: Any): Any = MongoCampBsonConverter.convertFields(Map("d" -> Map("$date" -> value)))("d")
    val expected              = new java.util.Date(1000L)
    List[Any](1000L, 1000, 1000.0, Map("$numberLong" -> "1000"), Map("$numberLong" -> 1000L), Map("$numberLong" -> 1000)).foreach(
      value => assertEquals(date(value), expected, value.toString)
    )
    List[Any](true, "tomorrow", Map("other" -> "1000"), Map("$numberLong" -> "a"), Map("$numberLong" -> true)).foreach(
      value => assertEquals(intercept[dev.mongocamp.server.exception.MongoCampException](date(value)).statusCode.code, 400, value.toString)
    )
  }

}
