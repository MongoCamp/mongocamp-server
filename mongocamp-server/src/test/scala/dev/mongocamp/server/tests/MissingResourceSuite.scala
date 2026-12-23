package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import sttp.client3._
import sttp.model.Method

// a resource that does not exist is answered with 404, like in the nuxt server
class MissingResourceSuite extends MongoCampBaseServerSuite {

  private val missingId = "5f0c1e2d3b4a596877665544"

  private def send(method: Method, path: String, body: Option[String] = None, token: String = adminBearerToken): Response[Either[String, String]] = {
    val request = basicRequest.method(method, uri"${TestServer.serverBaseUrl + path}").header("Authorization", s"Bearer $token")
    TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
  }

  private def assertStatus(expected: Int, method: Method, path: String, body: Option[String] = None): Response[Either[String, String]] = {
    val response = send(method, path, body)
    assertEquals(response.code.code, expected, s"$method $path ${response.body}")
    response
  }

  test("a collection that does not exist") {
    List("", "/fields", "/fields/detail", "/schema", "/schema/analysis", "/index/stats").foreach(
      path => assertStatus(404, Method.GET, s"/mongodb/collections/missing$path")
    )
    assertStatus(404, Method.DELETE, "/mongodb/collections/missing")
    assertStatus(404, Method.DELETE, "/mongodb/collections/missing/clear")
    assertStatus(404, Method.GET, "/mongodb/collections/missingDatabase:accounts")
  }

  test("a collection that exists is answered as before") {
    List("", "/fields", "/fields/detail", "/schema", "/schema/analysis", "/index/stats").foreach(
      path => assertStatus(200, Method.GET, s"/mongodb/collections/accounts$path")
    )
  }

  test("a missing collection is not told to a user without a grant") {
    val missing  = send(Method.GET, "/mongodb/collections/missing", token = testUserBearerToken)
    val existing = send(Method.GET, "/mongodb/collections/mc_users", token = testUserBearerToken)
    assertEquals(missing.code.code, 403)
    assertEquals(existing.code.code, 403)
    assertEquals(missing.body, existing.body)
  }

  test("a document that does not exist") {
    val path = s"/mongodb/collections/accounts/documents/$missingId"
    assertStatus(404, Method.DELETE, path)
    assertStatus(404, Method.PATCH, path, Some("""{"a":1}"""))
    assertStatus(404, Method.PATCH, s"$path/partial", Some("""{"a":1}"""))
  }

  test("a document that is not changed by an update exists") {
    val insert = assertStatus(200, Method.PUT, "/mongodb/collections/missingTest/documents", Some("""{"_id":"known","a":1}"""))
    assertStatus(200, Method.PATCH, "/mongodb/collections/missingTest/documents/known/partial", Some("""{"a":1}"""))
    assertStatus(200, Method.DELETE, "/mongodb/collections/missingTest/documents/known")
    assertStatus(200, Method.DELETE, "/mongodb/collections/missingTest")
  }

  test("a bucket or a file that does not exist") {
    assertStatus(404, Method.GET, "/mongodb/buckets/missing")
    assertStatus(404, Method.DELETE, "/mongodb/buckets/missing")
    assertStatus(404, Method.DELETE, "/mongodb/buckets/missing/clear")
    assertStatus(404, Method.DELETE, s"/mongodb/buckets/missing/files/$missingId")
  }

  test("an index that does not exist") {
    val response = assertStatus(404, Method.GET, "/mongodb/collections/accounts/index/missing")
    assertEquals(response.header("x-error-code"), Some("27"))
    assertStatus(404, Method.DELETE, "/mongodb/collections/accounts/index/missing")
    assertStatus(200, Method.GET, "/mongodb/collections/accounts/index/_id_")
  }

  test("a database that does not exist") {
    assertStatus(404, Method.DELETE, "/mongodb/databases/missingDatabase")
    assertStatus(404, Method.GET, "/mongodb/databases/missingDatabase/collections")
    // only an administrator can find out which databases exist
    val forUser = send(Method.GET, "/mongodb/databases/missingDatabase/collections", token = testUserBearerToken)
    assertEquals(forUser.code.code, 200)
    assertEquals(forUser.body, Right("[]"))
  }

  test("a user, a role or a job that does not exist") {
    assertStatus(404, Method.DELETE, "/admin/users/missing")
    assertStatus(404, Method.DELETE, "/admin/roles/missing")
    val job = assertStatus(404, Method.DELETE, "/system/jobs/missing/missing")
    assertEquals(job.header("x-error-code"), Some(ErrorCodes.jobCouldNotFound.toString))
  }

  test("a configuration that does not exist or cannot be changed") {
    assertStatus(404, Method.GET, "/system/configurations/MISSING")
    assertStatus(404, Method.PATCH, "/system/configurations/MISSING", Some("""{"value":"a"}"""))
    assertStatus(200, Method.GET, "/system/configurations/CONNECTION_HOST")
    assertStatus(400, Method.PATCH, "/system/configurations/CONNECTION_HOST", Some("""{"value":"a"}"""))
  }

  test("a missing grant is answered with 403") {
    assertEquals(send(Method.GET, "/admin/users", token = testUserBearerToken).code.code, 403)
    assertEquals(send(Method.GET, "/mongodb/buckets/other", token = testUserBearerToken).code.code, 403)
    assertEquals(send(Method.GET, "/admin/users", token = "invalid").code.code, 401)
  }
}
