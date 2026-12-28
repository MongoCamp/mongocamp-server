package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.model.UserInformation
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import sttp.client3._
import sttp.model.Method

// a user holds at most AUTH_TOKENS_MAX_PER_USER tokens, a new one ends the oldest
class TokenLimitSuite extends MongoCampBaseServerSuite {

  private lazy val adminApi: AdminApi = AdminApi()

  private def send(method: Method, path: String, token: Option[String], body: Option[String] = None): Response[Either[String, String]] = {
    val request = basicRequest.method(method, uri"${TestServer.serverBaseUrl + path}")
    val withAuth = token.fold(request)(
      t => request.header("Authorization", s"Bearer $t")
    )
    TestAdditions.backend.send(body.fold(withAuth: Request[Either[String, String], Any])(withAuth.body(_).contentType("application/json")))
  }

  private def tokenOf(response: Response[Either[String, String]]): String = {
    assertEquals(response.code.code, 200, response.body.toString)
    val token = "\"authToken\":\"([^\"]+)\"".r.findFirstMatchIn(response.body.merge).get.group(1)
    // the age of a token has milliseconds
    Thread.sleep(5)
    token
  }

  private def login(userId: String): String =
    tokenOf(send(Method.POST, "/auth/login", None, Some(s"""{"userId":"$userId","password":"password-1"}""")))

  private def isValid(token: String): Boolean = send(Method.GET, "/auth/profile", Some(token)).code.code == 200

  private def configure(key: String, value: String): Int =
    send(Method.PATCH, s"/system/configurations/$key", Some(adminBearerToken), Some(s"""{"value":$value}""")).code.code

  private def withConfiguration(key: String, value: String, default: String)(body: => Unit): Unit = {
    assertEquals(configure(key, value), 200, key)
    try body
    finally assertEquals(configure(key, default), 200, key)
  }

  private def withUsers(userIds: String*)(body: => Unit): Unit = {
    userIds.foreach(
      id => executeRequestToResponse(adminApi.addUser("", "", adminBearerToken, "")(UserInformation(id, "password-1", None, List("test"))))
    )
    try body
    finally
      userIds.foreach(
        id => executeRequestToResponse(adminApi.deleteUser("", "", adminBearerToken, "")(id))
      )
  }

  private def withLimit(limit: Int)(body: => Unit): Unit = withConfiguration("AUTH_TOKENS_MAX_PER_USER", limit.toString, "100")(body)

  test("the default is 100") {
    val value = send(Method.GET, "/system/configurations/AUTH_TOKENS_MAX_PER_USER", Some(adminBearerToken))
    assertEquals(value.code.code, 200)
    assert(value.body.merge.contains("\"value\":100"), value.body.merge)
  }

  test("a login over the limit ends the oldest token of this user only") {
    withUsers("tokenLimitUser", "tokenLimitOther") {
      withLimit(3) {
        val other = login("tokenLimitOther")
        val tokens = (1 to 5).map(
          _ => login("tokenLimitUser")
        )
        assertEquals(tokens.map(isValid), Vector(false, false, true, true, true))
        assertEquals(isValid(other), true)
      }
    }
  }

  List("true", "false").foreach {
    cacheDb =>
      test(s"the token that a refresh replaces does not count, AUTH_CACHE_DB=$cacheDb") {
        withUsers("tokenLimitUser") {
          withConfiguration("AUTH_CACHE_DB", cacheDb, "true") {
            withLimit(2) {
              val other = login("tokenLimitUser")
              val used  = login("tokenLimitUser")
              val fresh = tokenOf(send(Method.GET, "/auth/token/refresh", Some(used)))
              assertEquals((isValid(other), isValid(fresh)), (true, true))
              // a login is one more session
              val next = login("tokenLimitUser")
              assertEquals((isValid(fresh), isValid(next)), (true, true))
            }
          }
        }
      }
  }

  List("true", "false").foreach {
    cacheDb =>
      test(s"a refresh at the limit does not end the token that it replaces, AUTH_CACHE_DB=$cacheDb") {
        withUsers("tokenLimitUser") {
          withConfiguration("AUTH_CACHE_DB", cacheDb, "true") {
            List(1, 2).foreach {
              limit =>
                withLimit(limit) {
                  val oldest = login("tokenLimitUser")
                  (2 to limit).foreach(
                    _ => login("tokenLimitUser")
                  )
                  // two clients with the same token, the second one comes in the grace period
                  val refreshed = (1 to 2).map(
                    _ => tokenOf(send(Method.GET, "/auth/token/refresh", Some(oldest)))
                  )
                  assertEquals(isValid(oldest), true, s"replaced token, limit $limit")
                  assertEquals(isValid(refreshed.last), true, s"new token, limit $limit")
                }
            }
          }
        }
      }
  }

  List("true", "false").foreach {
    cacheDb =>
      test(s"a refresh of the oldest token at the limit does not end the token of another client, AUTH_CACHE_DB=$cacheDb") {
        withUsers("tokenLimitUser") {
          withConfiguration("AUTH_CACHE_DB", cacheDb, "true") {
            withLimit(2) {
              val oldest = login("tokenLimitUser")
              val other  = login("tokenLimitUser")
              val fresh  = tokenOf(send(Method.GET, "/auth/token/refresh", Some(oldest)))
              assertEquals((isValid(fresh), isValid(other)), (true, true))
            }
          }
        }
      }
  }

  test("the new token stays valid when it expires before the older ones") {
    withUsers("tokenLimitUser") {
      withLimit(2) {
        val tokens = (1 to 2).map(
          _ => login("tokenLimitUser")
        )
        withConfiguration("AUTH_EXPIRING_DURATION", "\"1h\"", "\"6h\"") {
          assertEquals(isValid(login("tokenLimitUser")), true)
        }
        assertEquals(tokens.map(isValid), Vector(false, true))
      }
    }
  }

  test("the limit counts without the token database") {
    withUsers("tokenLimitUser") {
      withLimit(2) {
        withConfiguration("AUTH_CACHE_DB", "false", "true") {
          val tokens = (1 to 4).map(
            _ => login("tokenLimitUser")
          )
          assertEquals(tokens.map(isValid), Vector(false, false, true, true))
        }
      }
    }
  }

  test("0 is no limit, a negative number is refused") {
    withUsers("tokenLimitUser") {
      withLimit(0) {
        assertEquals(
          (1 to 5)
            .map(
              _ => login("tokenLimitUser")
            )
            .map(isValid)
            .toSet,
          Set(true)
        )
      }
    }
    assertEquals(configure("AUTH_TOKENS_MAX_PER_USER", "-1"), 400)
  }
}
