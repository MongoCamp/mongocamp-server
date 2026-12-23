package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.client.api.CollectionApi
import dev.mongocamp.server.test.client.api.DocumentApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import sttp.client3._

// the query parameters depth and sampleSize are the same on all routes for the schema of a collection
class SchemaParameterSuite extends MongoCampBaseServerSuite {

  private val collection = "schemaParameter"
  private val count      = 1100

  private def get(path: String, params: (String, String)*): (Int, Json) = {
    val uri      = uri"${TestServer.serverBaseUrl}/mongodb/collections/$collection".addPath(path.split('/').toList).addParams(params.toMap)
    val response = TestAdditions.backend.send(basicRequest.get(uri).header("Authorization", "Bearer " + adminBearerToken))
    (response.code.code, parse(response.body.fold(identity, identity)).getOrElse(Json.Null))
  }

  private def analysis(params: (String, String)*): Json = get("schema/analysis", params: _*)._2

  test("prepare documents") {
    val documents = (1 to count).map(
      i => Map[String, Any]("number" -> i, "nested" -> Map("inner" -> i))
    )
    executeRequestToResponse(DocumentApi().insertMany("", "", adminBearerToken, "")(collection, documents))
  }

  test("depth limits the nested fields") {
    assert(analysis().noSpaces.contains("inner"))
    assertEquals(analysis("depth" -> "0").noSpaces.contains("inner"), false)
    assert(get("schema")._2.noSpaces.contains("inner"))
    assertEquals(get("schema", "depth" -> "0")._2.noSpaces.contains("inner"), false)
  }

  test("1000 documents are analysed by default, all with sampleSize 0") {
    def sample(params: (String, String)*) = analysis(params: _*).hcursor.get[Long]("sample").toOption
    assertEquals(sample(), Some(1000L))
    assertEquals(sample("sampleSize" -> "0"), Some(count.toLong))
    assertEquals(sample("sampleSize" -> "5"), Some(5L))
  }

  test("the fields have the parameter sampleSize") {
    val (status, fields) = get("fields", "sampleSize" -> "5")
    assertEquals(status, 200)
    assert(fields.noSpaces.contains("number"), fields.noSpaces)
  }

  test("a negative sampleSize is a bad request") {
    List("fields", "fields/detail", "schema", "schema/analysis").foreach(
      path => assertEquals(get(path, "sampleSize" -> "-1")._1, 400, path)
    )
  }

  test("cleanup") {
    executeRequestToResponse(CollectionApi().deleteCollection("", "", adminBearerToken, "")(collection))
  }
}
