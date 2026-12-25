package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.interceptor.cors.Cors
import dev.mongocamp.server.model.auth.Grant
import dev.mongocamp.server.model.auth.UserPermissions
import dev.mongocamp.server.model.ModelConstants
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.route.file.FileResult
import dev.mongocamp.server.service.ConfigurationValueService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import org.apache.pekko.stream.scaladsl.Source
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class SecurityHardeningSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def send(method: Method, path: String, body: Option[String] = None): (Int, String) = {
    val request  = basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).header("Authorization", "Bearer " + adminBearerToken)
    val response = TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
    (response.code.code, response.body.fold(identity, identity))
  }

  private def permissions(names: String*) =
    UserPermissions(
      isAdmin = false,
      names.toList.map(
        name => Grant(name, read = true, write = true, administrate = true, ModelConstants.grantTypeCollection)
      )
    )

  test("a grant for all collections does not contain the collections of the server") {
    List("mc_users", "mc_roles", "mc_configuration", "test:mc_users").foreach {
      collection =>
        val permission = permissions("*").permissionsFor(collection)
        assertEquals((permission.read, permission.write, permission.administrate), (false, false, false), collection)
    }
    assertEquals(permissions("*").canWrite("accounts"), true)
  }

  test("a grant with the name of a collection of the server is valid") {
    assertEquals(permissions("*", "mc_roles").canRead("mc_roles"), true)
    assertEquals(permissions("*", "mc_roles").canRead("mc_users"), false)
  }

  test("update many and delete many refuse a filter for a secret field") {
    val filter = """"filter":{"password":"no-such-value"}"""
    assertEquals(send(Method.PATCH, "/mongodb/collections/mc_users/documents/many/update", Some(s"""{"document":{"$$set":{"x":1}},$filter}"""))._1, 400)
    assertEquals(send(Method.DELETE, "/mongodb/collections/mc_users/documents/many/delete", Some("""{"password":"no-such-value"}"""))._1, 400)
  }

  test("configurations that can contain credentials are masked") {
    List("AUTH_SECRET", "CONNECTION_PASSWORD", "AUTH_USERS", "HTTP_CLIENT_HEADERS", "PLUGINS_MAVEN_REPOSITORIES", "PLUGINS_URLS").foreach(
      key => assertEquals(ConfigurationValueService.masked(key, "sample"), ConfigurationValueService.Mask, key)
    )
    assertEquals(ConfigurationValueService.masked(DefaultConfigurations.ConfigKeyPluginsUrls, List()), List())
    assertEquals(ConfigurationValueService.masked(DefaultConfigurations.ConfigKeyServerPort, 8080L), 8080L)
  }

  private def corsHeaders(allowed: List[String], origin: Option[String]): Map[String, String] =
    Cors
      .headers(allowed, origin)
      .map(
        header => header.name -> header.value
      )
      .toMap

  test("only an allowed origin gets the cors headers with credentials") {
    val allowed = corsHeaders(List("https://a.example", "https://b.example"), Some("https://b.example"))
    assertEquals(allowed.get("Access-Control-Allow-Origin"), Some("https://b.example"))
    assertEquals(allowed.get("Access-Control-Allow-Credentials"), Some("true"))
    assertEquals(allowed.get("Vary"), Some("Origin"))
    val refused = corsHeaders(List("https://a.example"), Some("https://evil.example"))
    assertEquals(refused.get("Access-Control-Allow-Origin"), None)
    assertEquals(refused.get("Access-Control-Allow-Credentials"), None)
    assertEquals(refused.get("Vary"), Some("Origin"))
  }

  test("without a list every origin is allowed, but not with credentials") {
    val all = corsHeaders(List(), Some("https://a.example"))
    assertEquals(all.get("Access-Control-Allow-Origin"), Some("*"))
    assertEquals(all.get("Access-Control-Allow-Credentials"), None)
  }

  private def disposition(contentType: String, name: String) = FileResult(FileContent(1, contentType, Source.empty), name).contentDisposition

  test("an image is shown by the browser, a svg is a download") {
    assert(disposition("image/png", "a.png").startsWith("inline;"))
    assert(disposition("image/svg+xml", "a.svg").startsWith("attachment;"))
    assert(disposition("IMAGE/SVG+XML; charset=utf-8", "a.svg").startsWith("attachment;"))
  }

  test("the name of a file cannot add something to the header") {
    assertEquals(disposition("text/plain", "a\"; x=\"y\r\n.txt"), "attachment; filename=\"a__ x=_y__.txt\"; filename*=UTF-8''a%22%3B%20x%3D%22y%0D%0A.txt")
    assertEquals(disposition("text/plain", "ä.txt"), "attachment; filename=\"_.txt\"; filename*=UTF-8''%C3%A4.txt")
    assertEquals(disposition("text/plain", "a b.txt"), "attachment; filename=\"a b.txt\"")
  }

  test("a broken filter for files is refused") {
    assertEquals(send(Method.GET, "/mongodb/buckets/sample-files/files?filter=%7Bbroken")._1, 400)
    assertEquals(send(Method.GET, "/mongodb/buckets/sample-files/files?sort=%7Bbroken")._1, 400)
    assertEquals(send(Method.GET, "/mongodb/buckets/sample-files/files?filter=%7B%7D")._1, 200)
  }

  test("the schema of a field that only has empty arrays") {
    val collection = "securityEmptyArrays"
    MongoDatabase.databaseProvider.dao(collection).insertOne(documentFromScalaMap(Map("a" -> List()))).result()
    try {
      val (status, body) = send(Method.GET, s"/mongodb/collections/$collection/schema")
      assertEquals(status, 200, body)
      assert(body.contains("\"array\""), body)
    }
    finally MongoDatabase.databaseProvider.dao(collection).drop().result()
  }

  test("an update operator without an object is a bad request") {
    val body = """{"document":{"$set":5,"a":1},"filter":{"name":"nobody"}}"""
    assertEquals(send(Method.PATCH, "/mongodb/collections/accounts/documents/many/update", Some(body))._1, 400)
  }

  test("an empty password is refused") {
    assertEquals(send(Method.PUT, "/admin/users", Some("""{"userId":"emptyPassword","password":"","roles":[]}"""))._1, 400)
    assertEquals(send(Method.GET, "/admin/users/emptyPassword")._1, 404)
  }
}
