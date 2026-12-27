package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.model.UserInformation
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import sttp.client3._
import sttp.model.Method

// another instance or nuxt-mongocamp-server works on the same users and tokens: the tests change the database directly
class SharedUserDatabaseSuite extends MongoCampBaseServerSuite {

  private lazy val adminApi: AdminApi = AdminApi()
  private val userId                  = "sharedDatabaseUser"
  private val password                = "password-1"

  private def users  = MongoDatabase.databaseProvider.collection("mc_users")
  private def tokens = MongoDatabase.databaseProvider.collection("mc_token_cache")

  private def send(method: Method, path: String, headers: Map[String, String], body: Option[String] = None): Response[Either[String, String]] = {
    val request = basicRequest.method(method, uri"${TestServer.serverBaseUrl + path}").headers(headers)
    TestAdditions.backend.send(body.fold(request: Request[Either[String, String], Any])(request.body(_).contentType("application/json")))
  }

  private def bearer(token: String) = Map("Authorization" -> s"Bearer $token")

  private def basic(password: String) =
    Map("Authorization" -> s"Basic ${java.util.Base64.getEncoder.encodeToString(s"$userId:$password".getBytes)}")

  private def login() = send(Method.POST, "/auth/login", Map(), Some(s"""{"userId":"$userId","password":"$password"}"""))

  private def loginToken(): String = {
    val response = login()
    "\"authToken\":\"([^\"]+)\"".r.findFirstMatchIn(response.body.merge).getOrElse(fail(response.toString)).group(1)
  }

  private def check(headers: Map[String, String]) = send(Method.GET, "/auth/authenticated", headers)

  private def configure(value: String): Int =
    send(Method.PATCH, "/system/configurations/AUTH_REVALIDATE_DURATION", bearer(adminBearerToken), Some(s"""{"value":"$value"}""")).code.code

  private def withRevalidation(value: String)(body: => Unit): Unit = {
    assertEquals(configure(value), 200)
    try body
    finally assertEquals(configure("15s"), 200)
  }

  private def withUser(body: => Unit): Unit = {
    executeRequestToResponse(adminApi.addUser("", "", adminBearerToken, "")(UserInformation(userId, password, None, List("test"))))
    try body
    finally executeRequestToResponse(adminApi.deleteUser("", "", adminBearerToken, "")(userId))
  }

  private def setUser(field: String, value: Any): Unit = users.updateOne(Map("userId" -> userId), Map("$set" -> Map(field -> value))).result()

  private def assertDisabled(response: Response[Either[String, String]]): Unit = {
    assertEquals(response.code.code, 401, response.body.merge)
    assert(response.body.merge.contains("4013"), response.body.merge)
  }

  test("a token that another instance ended is refused after the revalidation") {
    withUser {
      withRevalidation("0s") {
        val token = loginToken()
        assertEquals(check(bearer(token)).code.code, 200)
        tokens.deleteMany(Map("userId" -> userId)).result()
        assertEquals(check(bearer(token)).code.code, 401)
      }
    }
  }

  test("the copy in the memory is used until the revalidation") {
    withUser {
      withRevalidation("2s") {
        val token = loginToken()
        tokens.deleteMany(Map("userId" -> userId)).result()
        assertEquals(check(bearer(token)).code.code, 200)
        Thread.sleep(2100)
        assertEquals(check(bearer(token)).code.code, 401)
      }
    }
  }

  test("a revalidated token has the new roles of its user") {
    withUser {
      withRevalidation("0s") {
        val token = loginToken()
        assertEquals(send(Method.GET, "/admin/users", bearer(token)).code.code, 403)
        setUser("roles", List("adminRole"))
        assertEquals(send(Method.GET, "/admin/users", bearer(token)).code.code, 200)
      }
    }
  }

  test("the revalidation is a duration that is not negative") {
    List("-1s", "Inf", "abc").foreach(
      value => assertEquals(configure(value), 400, value)
    )
  }

  test("a disabled user cannot log in") {
    withUser {
      setUser("disabled", true)
      assertDisabled(login())
      assertDisabled(check(basic(password)))
      // only who knows the password learns that the user is disabled
      val wrong = check(basic("wrong"))
      assertEquals(wrong.code.code, 401)
      assert(!wrong.body.merge.contains("4013"), wrong.body.merge)
      setUser("disabled", false)
      assertEquals(login().code.code, 200)
    }
  }

  test("the token and the api key of a disabled user are refused") {
    withUser {
      withRevalidation("0s") {
        val token  = loginToken()
        val answer = send(Method.PATCH, s"/admin/users/$userId/apikey", bearer(adminBearerToken)).body.merge
        val apiKey = "\"value\":\"([^\"]+)\"".r.findFirstMatchIn(answer).getOrElse(fail(answer)).group(1)
        assertEquals(check(Map("X-AUTH-APIKEY" -> apiKey)).code.code, 200)
        setUser("disabled", true)
        assertDisabled(check(bearer(token)))
        assertDisabled(check(Map("X-AUTH-APIKEY" -> apiKey)))
      }
    }
  }

  test("an administrator adds a disabled user and sees it") {
    val added = send(Method.PUT, "/admin/users", bearer(adminBearerToken), Some(s"""{"userId":"$userId","password":"$password","roles":[],"disabled":true}"""))
    try {
      assertEquals(added.code.code, 200, added.body.merge)
      assert(added.body.merge.contains("\"disabled\":true"), added.body.merge)
      assertDisabled(login())
    }
    finally executeRequestToResponse(adminApi.deleteUser("", "", adminBearerToken, "")(userId))
  }

  test("a user can be added without roles") {
    val added = send(Method.PUT, "/admin/users", bearer(adminBearerToken), Some(s"""{"userId":"$userId","password":"$password"}"""))
    try {
      assertEquals(added.code.code, 200, added.body.merge)
      assert(added.body.merge.contains("\"roles\":[]"), added.body.merge)
      // the field is only there for a disabled user
      List(added, login(), send(Method.GET, "/admin/users", bearer(adminBearerToken))).foreach {
        response =>
          assertEquals(response.code.code, 200)
          assert(!response.body.merge.contains("disabled"), response.body.merge)
      }
    }
    finally executeRequestToResponse(adminApi.deleteUser("", "", adminBearerToken, "")(userId))
  }
}
