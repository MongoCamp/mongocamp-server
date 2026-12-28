package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.MongoAuthHolder
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.service.SecretFieldService
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.api.AuthApi
import dev.mongocamp.server.test.client.model._
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.security.MessageDigest
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.documentToUntypedDocument

// passwords are stored as salted scrypt hashes and api keys as their SHA-256, in the format of the nuxt server
class PasswordHashingSuite extends MongoCampBaseServerSuite {

  private lazy val adminApi: AdminApi = AdminApi()
  private lazy val authApi: AuthApi   = AuthApi()

  private val userId = "passwordHashingUser"

  private def userDao = MongoDatabase.databaseProvider.dao(MongoDatabase.CollectionNameUsers)

  private def sha256(value: String) = MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8")).map("%02x".format(_)).mkString

  private def stored: Document = userDao.find(Map("userId" -> userId)).result()

  private def storedPassword: String = stored.getString("password")

  private def loginStatus(password: String): Int = executeRequest(authApi.login(Login(userId, password))).code.code

  private def login(password: String): LoginResult = executeRequestToResponse(authApi.login(Login(userId, password)))

  private def basicStatus(password: String): Int = {
    val request = authApi.isAuthenticated(userId, password, "", "")()
    // the generated client sends a header for every method, only the basic one is wanted here
    val basic = "Basic " + java.util.Base64.getEncoder.encodeToString(s"$userId:$password".getBytes("UTF-8"))
    executeRequest(request.copy(headers = List(sttp.model.Header("Authorization", basic)))).code.code
  }

  private def apiKeyStatus(apiKey: String): Int =
    executeRequest(authApi.isAuthenticated("", "", "", "")().copy(headers = List(sttp.model.Header("X-AUTH-APIKEY", apiKey)))).code.code

  private def withStoredUser(password: String, apiKey: Option[String] = None)(body: => Unit): Unit = {
    val fields = Map("userId" -> userId, "password" -> password, "roles" -> List("test"), "displayName" -> "kept") ++ apiKey.map("apiKey" -> _)
    userDao.insertOne(documentFromScalaMap(fields)).result()
    try body
    finally userDao.deleteMany(Map("userId" -> userId)).result()
  }

  private def withUser(password: String, apiKey: Option[String] = None)(body: => Unit): Unit = {
    executeRequestToResponse(adminApi.addUser("", "", adminBearerToken, "")(UserInformation(userId, password, apiKey, List("test"))))
    try body
    finally userDao.deleteMany(Map("userId" -> userId)).result()
  }

  test("a new user has a salted hash") {
    withUser("password-1") {
      val first = storedPassword
      assert(first.startsWith("scrypt$16384$8$5$"), first)
      assertEquals(loginStatus("password-1"), 200)
      assertEquals(loginStatus("password-2"), 401)
      executeRequestToResponse(adminApi.updatePasswordForUser("", "", adminBearerToken, "")(userId, PasswordUpdateRequest("password-1")))
      assertNotEquals(storedPassword, first)
      assertEquals(loginStatus("password-1"), 200)
    }
  }

  test("a hash of the nuxt server is accepted") {
    withStoredUser("scrypt$16384$8$1$Ct0yLYUXh5ioPJJEkQUoxQ==$M0yJaORLu14imEKsNFBOFusdjk/juuNGEgVAkhQYQAQ=") {
      assertEquals(loginStatus("parity-admin-pw"), 200)
      assertEquals(loginStatus("other"), 401)
    }
  }

  test("a SHA-256 hash is replaced at the next login") {
    withStoredUser(sha256("password-1")) {
      assertEquals(loginStatus("other"), 401)
      assertEquals(storedPassword, sha256("password-1"))
      assertEquals(loginStatus("password-1"), 200)
      val upgraded = storedPassword
      assert(upgraded.startsWith("scrypt$"), upgraded)
      assertEquals(loginStatus("password-1"), 200)
      assertEquals(storedPassword, upgraded, "replaced again")
      assertEquals(stored.getString("displayName"), "kept")
    }
  }

  test("a stored hash that cannot be read never fits") {
    List("", "scrypt$", "scrypt$a$8$1$AAAA$AAAA", "scrypt$16384$8$1$$", "scrypt$3$8$1$AAAA$AAAA").foreach(
      hash => withStoredUser(hash)(assertEquals(loginStatus("password-1"), 401, hash))
    )
  }

  test("the stored hash itself is not a password") {
    withUser("password-1") {
      assertEquals(loginStatus(storedPassword), 401)
    }
  }

  test("basic auth follows a new password at once") {
    withUser("password-1") {
      assertEquals(basicStatus("password-1"), 200)
      assertEquals(basicStatus("password-1"), 200)
      assertEquals(basicStatus("password-2"), 401)
      executeRequestToResponse(adminApi.updatePasswordForUser("", "", adminBearerToken, "")(userId, PasswordUpdateRequest("password-2")))
      assertEquals(basicStatus("password-1"), 401)
      assertEquals(basicStatus("password-2"), 200)
    }
  }

  test("a new api key is answered once and stored as its hash") {
    withUser("password-1") {
      val apiKey = executeRequestToResponse(adminApi.generateNewApiKeyForUser("", "", adminBearerToken, "")(userId)).value
      assertEquals(stored.getString("apiKeyHash"), sha256(apiKey))
      assertEquals(Option(stored.getString("apiKey")), None)
      assertEquals(apiKeyStatus(apiKey), 200)
      assertEquals(apiKeyStatus(sha256(apiKey)), 401)
      assertEquals(login("password-1").userProfile.apiKey, None)
      val next = executeRequestToResponse(adminApi.generateNewApiKeyForUser("", "", adminBearerToken, "")(userId)).value
      assertEquals(apiKeyStatus(apiKey), 401)
      assertEquals(apiKeyStatus(next), 200)
    }
  }

  test("the api key of a new user is stored as its hash") {
    withUser("password-1", Some("key-of-a-new-user")) {
      assertEquals(stored.getString("apiKeyHash"), sha256("key-of-a-new-user"))
      assertEquals(Option(stored.getString("apiKey")), None)
      assertEquals(apiKeyStatus("key-of-a-new-user"), 200)
    }
  }

  test("a plain api key is accepted and replaced when it is used") {
    withStoredUser(sha256("password-1"), Some("plain-key")) {
      assertEquals(apiKeyStatus("plain-key"), 200)
      assertEquals(stored.getString("apiKeyHash"), sha256("plain-key"))
      assertEquals(Option(stored.getString("apiKey")), None)
      assertEquals(apiKeyStatus("plain-key"), 200)
    }
  }

  test("a change of the roles keeps the hash of the api key and unknown fields") {
    withStoredUser(sha256("password-1"), Some("plain-key")) {
      assertEquals(apiKeyStatus("plain-key"), 200)
      executeRequestToResponse(adminApi.updateRolesForUser("", "", adminBearerToken, "")(userId, List("adminRole")))
      assertEquals(apiKeyStatus("plain-key"), 200)
      assertEquals(stored.getString("displayName"), "kept")
    }
  }

  test("the own password is changed only with the current one") {
    withUser("password-1") {
      val token = login("password-1").authToken
      def update(password: String, current: Option[String]) =
        executeRequest(authApi.updatePassword("", "", token, "")(PasswordUpdateRequest(password, current))).code.code
      assertEquals(update("password-2", None), 400)
      assertEquals(update("password-2", Some("wrong")), 401)
      assertEquals(loginStatus("password-1"), 200)
      assertEquals(update("password-2", Some("password-1")), 200)
      assertEquals(loginStatus("password-2"), 200)
    }
  }

  test("the own api key is changed only with the current password") {
    withUser("password-1") {
      val token                   = login("password-1").authToken
      def update(current: String) = executeRequest(authApi.generateNewApiKey("", "", token, "")(CurrentPasswordRequest(current)))
      assertEquals(update("wrong").code.code, 401)
      assertEquals(Option(stored.getString("apiKeyHash")), None)
      val apiKey = update("password-1").body.toOption.get.value
      assertEquals(apiKeyStatus(apiKey), 200)
    }
  }

  test("plain api keys are replaced at the start of the server".tag(ServerInProcess)) {
    withStoredUser(sha256("password-1"), Some("plain-key")) {
      AuthHolder.handler.asInstanceOf[MongoAuthHolder].hashApiKeys()
      assertEquals(stored.getString("apiKeyHash"), sha256("plain-key"))
      assertEquals(Option(stored.getString("apiKey")), None)
      assertEquals(stored.getString("displayName"), "kept")
      assertEquals(apiKeyStatus("plain-key"), 200)
    }
  }

  test("the hash of the api key is a secret field") {
    assert(SecretFieldService.fieldsOf(MongoDatabase.CollectionNameUsers).contains("apiKeyHash"))
  }
}
