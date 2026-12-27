package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import sttp.client3._
import sttp.model.Method

// the filters of 2.0: the case counts, number and id patterns, exact quoted values, dates in FILTER_TIME_ZONE
class LuceneFilterOptionsSuite extends MongoCampBaseServerSuite {

  private val collection  = "luceneOptions"
  private val copy        = "luceneOptionsCopy"
  private val hexId       = "6ad7c1f77bcf86cd79943901"
  private val timeZoneKey = "FILTER_TIME_ZONE"

  private def send(method: Method, path: String, params: Map[String, String] = Map(), body: Option[String] = None): (Int, String) = {
    val request = basicRequest
      .method(method, uri"${TestServer.serverBaseUrl}".addPath(path.split('/').toList).addParams(params))
      .header("Authorization", "Bearer " + adminBearerToken)
    val response = TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
    (response.code.code, response.body.fold(identity, identity))
  }

  private def json(text: String): Json = parse(text).getOrElse(Json.Null)

  private def keysOf(answer: (Int, String), hint: String): Set[String] = {
    assertEquals(answer._1, 200, s"$hint: ${answer._2}")
    json(answer._2).asArray.getOrElse(Vector()).flatMap(_.hcursor.get[String]("key").toOption).toSet
  }

  private def documents(path: String = "") = s"mongodb/collections/$collection/documents$path"

  private def keys(filter: String, params: (String, String)*): Set[String] =
    keysOf(send(Method.GET, documents(), Map("filter" -> filter) ++ params), filter)

  private def setTimeZone(value: String): Int = send(Method.PATCH, s"system/configurations/$timeZoneKey", body = Some(s"""{"value":"$value"}"""))._1

  test("prepare documents") {
    val docs = s"""[
      {"key": "bob", "name": "bob", "n": 10},
      {"key": "Bob", "name": "Bob", "n": 123},
      {"key": "text", "n": "1a", "note": "2024-06-15"},
      {"key": "star", "note": "a*c"},
      {"key": "noStar", "note": "abc"},
      {"key": "midnight", "at": {"$$date": "2024-06-15T00:00:00Z"}},
      {"key": "evening", "at": {"$$date": "2024-06-15T23:00:00Z"}},
      {"key": "objectId", "_id": {"$$oid": "$hexId"}}
    ]"""
    assertEquals(send(Method.PUT, documents("/many/insert"), body = Some(docs))._1, 200)
  }

  test("wildcards match the case, filterCaseInsensitive ignores it") {
    assertEquals(keys("name:B*"), Set("Bob"))
    assertEquals(keys("name:?OB"), Set.empty[String])
    assertEquals(keys("name:B*", "filterCaseInsensitive" -> "true"), Set("bob", "Bob"))
    assertEquals(keys("name:B*", "filterCaseInsensitive" -> "false"), Set("Bob"))
  }

  test("every route with a filter has filterCaseInsensitive") {
    val filter                       = "name:B*"
    def params(insensitive: Boolean) = Map("filter" -> filter, "filterCaseInsensitive" -> insensitive.toString)
    def flag(insensitive: Boolean)   = Map("filterCaseInsensitive" -> insensitive.toString)
    List(true -> 2, false -> 1).foreach {
      case (insensitive, expected) =>
        assertEquals(json(send(Method.GET, documents("/count"), params(insensitive))._2).hcursor.get[Int]("count").toOption, Some(expected), "count")
        assertEquals(keysOf(send(Method.POST, documents("/search"), flag(insensitive), Some(s"""{"filter":"$filter"}""")), "search").size, expected)
        assertEquals(keysOf(send(Method.GET, documents("/export"), params(insensitive) + ("format" -> "json")), "export").size, expected)
        val aggregation = s"""{"pipeline":[{"stage":"sort","value":{"key":1}}],"allowDiskUse":false}"""
        assertEquals(
          keysOf(send(Method.POST, s"mongodb/collections/$collection/aggregate", params(insensitive), Some(aggregation)), "aggregate").size,
          expected
        )
        val copied =
          send(Method.POST, s"mongodb/collections/$collection/copy", flag(insensitive), Some(s"""{"target":"$copy","filter":"$filter","dropTarget":true}"""))
        assertEquals(json(copied._2).hcursor.get[Int]("count").toOption, Some(expected), s"copy ${copied._2}")
        val updated = send(Method.PATCH, documents("/many/update"), params(insensitive), Some("""{"document":{"touched":true},"filter":{}}"""))
        assertEquals(json(updated._2).hcursor.get[Int]("matchedCount").toOption, Some(expected), s"update ${updated._2}")
    }
  }

  test("a number pattern finds numbers and texts") {
    assertEquals(keys("n:1*"), Set("bob", "Bob", "text"))
    assertEquals(keys("n:1?"), Set("bob", "text"))
  }

  test("an id pattern finds ObjectIds") {
    assertEquals(keys("_id:6ad7c1*"), Set("objectId"))
    assertEquals(keys("_id:*c1f77bcf*"), Set("objectId"))
    assertEquals(keys(s"_id:$hexId"), Set("objectId"))
  }

  test("a quoted value is the exact text") {
    assertEquals(keys("note:\"a*c\""), Set("star"))
    assertEquals(keys("note:a*c"), Set("star", "noStar"))
    assertEquals(keys("note:\"2024-06-15\""), Set("text"))
  }

  test("a date without an offset is read in UTC and a day as upper bound is the whole day") {
    assertEquals(keys("at:2024-06-15"), Set("midnight"))
    assertEquals(keys("at:[2024-06-15 TO 2024-06-15]"), Set("midnight", "evening"))
    assertEquals(keys("at:<=2024-06-15"), Set("midnight", "evening"))
    assertEquals(keys("at:<2024-06-15"), Set.empty[String])
  }

  test("FILTER_TIME_ZONE is the time zone of dates without an offset") {
    try {
      assertEquals(setTimeZone("Europe/Berlin"), 200)
      // the day in Berlin ends at 22:00 UTC
      assertEquals(keys("at:[2024-06-15 TO 2024-06-15]"), Set("midnight"))
      assertEquals(keys("at:[2024-06-16 TO 2024-06-16]"), Set("evening"))
      assertEquals(setTimeZone("+02:00"), 200)
      assertEquals(keys("at:[2024-06-16 TO 2024-06-16]"), Set("evening"))
      assertEquals(setTimeZone("America/New_York"), 200)
      assertEquals(keys("at:[2024-06-14 TO 2024-06-14]"), Set("midnight"))
    }
    finally setTimeZone("UTC")
  }

  test("an unknown time zone is refused") {
    List("Europe/Rottendorf", "", "+99:00").foreach(
      zone => assertEquals(setTimeZone(zone), 400, zone)
    )
  }

  test("a blank filter is no filter") {
    assertEquals(keys("").size, 8)
    assertEquals(keys("  ").size, 8)
    assertEquals(json(send(Method.GET, documents("/count"), Map("filter" -> ""))._2).hcursor.get[Int]("count").toOption, Some(8))
  }

  test("a blank filter does not delete or update every document") {
    assertEquals(send(Method.DELETE, documents("/many/delete"), Map("filter" -> " "), Some("{}"))._1, 400)
    assertEquals(send(Method.PATCH, documents("/many/update"), Map("filter" -> ""), Some("""{"document":{"a":1},"filter":{}}"""))._1, 400)
    assertEquals(keys("").size, 8)
  }

  test("patterns on the users collection are still answered") {
    val answer = send(Method.GET, "mongodb/collections/mc_users/documents", Map("filter" -> "userId:1*"))
    assertEquals(answer._1, 200, answer._2)
  }

  test("cleanup") {
    List(collection, copy).foreach(
      name => send(Method.DELETE, s"mongodb/collections/$name")
    )
  }
}
