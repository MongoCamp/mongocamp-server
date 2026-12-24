package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import sttp.client3._
import sttp.model.Method

class UnknownRouteSuite extends MongoCampBaseServerSuite {

  private def send(method: Method, path: String, headers: Map[String, String] = Map()): Response[Either[String, String]] =
    TestAdditions.backend.send(basicRequest.method(method, uri"${TestServer.serverBaseUrl + path}").headers(headers))

  test("an unknown route and an unknown method are answered with 404 and the error description") {
    List(Method.GET -> "/nope", Method.DELETE -> "/version", Method.GET -> "/mongodb/collections/a/b/c/d").foreach {
      case (method, path) =>
        val response = send(method, path)
        val message  = s"Cannot find any route matching [$method] ${TestServer.serverBaseUrl}$path"
        assertEquals(response.code.code, 404, path)
        assertEquals(response.header("x-error-code"), Some("-1"), path)
        assertEquals(response.header("x-error-message"), Some(message), path)
        assert(response.header("content-type").exists(_.startsWith("application/json")), response.headers.toString)
        assert(response.body.merge.contains(message), response.body.merge)
    }
  }

  test("a browser can read the 404") {
    val origin = "http://localhost:8080"
    assertEquals(send(Method.GET, "/nope", Map("Origin" -> origin)).header("access-control-allow-origin"), Some(origin))
  }

  test("known routes and preflight requests are not touched") {
    assertEquals(send(Method.GET, "/version").code.code, 200)
    assertEquals(send(Method.OPTIONS, "/auth/login").code.code, 200)
    assertEquals(send(Method.GET, "/auth/authenticated").code.code, 401)
  }
}
