package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

// a value of the client that cannot be read is an error of the request (400) and not of the server (500)
class InvalidPathValueSuite extends MongoCampBaseServerSuite {

  private def status(method: Method, path: String, body: Option[String] = None): Int = {
    val request =
      basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + "/mongodb" + path)).header("Authorization", "Bearer " + adminBearerToken)
    TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request)).code.code
  }

  test("an invalid file id answers 400 on every file route") {
    val file = "/buckets/sample-files/files/xyz"
    assertEquals(status(Method.GET, file), 400)
    assertEquals(status(Method.GET, file + "/file"), 400)
    assertEquals(status(Method.DELETE, file), 400)
    assertEquals(status(Method.PATCH, file, Some("""{"filename":"a.txt"}""")), 400)
  }

  test("a valid id of an unknown file still answers 404") {
    assertEquals(status(Method.GET, "/buckets/sample-files/files/64b000000000000000000000"), 404)
  }

  test("an invalid duration of an expiring index answers 400") {
    List("abc", "Inf", "-5s").foreach(
      duration => {
        assertEquals(status(Method.PUT, s"/collections/$indexCollection/index/field/when/$duration/expiring"), 400, duration)
        val body = s"""{"keys":{"when":1},"indexOptionsRequest":{"expireAfter":"$duration"}}"""
        assertEquals(status(Method.PUT, s"/collections/$indexCollection/index", Some(body)), 400, duration)
      }
    )
  }

  test("a valid duration creates the index") {
    assertEquals(status(Method.PUT, s"/collections/$indexCollection/index/field/when/15d/expiring"), 200)
  }
}
