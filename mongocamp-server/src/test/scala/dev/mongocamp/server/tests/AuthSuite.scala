package dev.mongocamp.server.tests
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDaoHolder.tokenCacheDao
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.model.ModelConstants
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.client.api.AuthApi
import dev.mongocamp.server.test.client.model
import dev.mongocamp.server.test.client.model.CurrentPasswordRequest
import dev.mongocamp.server.test.client.model.Grant
import dev.mongocamp.server.test.client.model.Login
import dev.mongocamp.server.test.client.model.PasswordUpdateRequest
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import scala.concurrent.duration.DurationInt

class AuthSuite extends MongoCampBaseServerSuite {

  lazy val adminApi: AuthApi = AuthApi()

  test("login an logout user") {
    val login = executeRequestToResponse(adminApi.login(Login(TestAdditions.adminUser, TestAdditions.adminPassword)))
    assertEquals(login.expirationDate.isAfterNow, true)
    assertEquals(login.userProfile.user, "admin")
    assertEquals(
      login.userProfile.grants,
      List(
        Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeBucket),
        Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeCollection)
      )
    )
    val logout = executeRequestToResponse(adminApi.logout("", "", login.authToken, "")())
    assertEquals(logout.value, true)
  }

  test("check admin is authenticated") {
    val authenticatedResponse = executeRequestToResponse(adminApi.isAuthenticated("", "", adminBearerToken, "")())
    assertEquals(authenticatedResponse.value, true)
  }

  test("login an logout user by delete") {
    val login = executeRequestToResponse(adminApi.login(Login(TestAdditions.adminUser, TestAdditions.adminPassword)))
    assertEquals(login.expirationDate.isAfterNow, true)
    assertEquals(login.userProfile.user, "admin")
    assertEquals(
      login.userProfile.grants,
      List(
        model.Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeBucket),
        model.Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeCollection)
      )
    )
    val logout = executeRequestToResponse(adminApi.logoutByDelete("", "", login.authToken, "")())
    assertEquals(logout.value, true)
  }

  test("refresh token") {
    clearAdminToken
    Thread.sleep(1.seconds.toMillis)
    // no comparison of the count: the database deletes expired tokens at any time
    def tokenIds() = tokenCacheDao.find().resultList().map(_.getObjectId("_id")).toSet
    val idsBefore = tokenIds()
    val refresh   = executeRequestToResponse(adminApi.refreshToken("", "", adminBearerToken, "")())
    Thread.sleep(1.seconds.toMillis)
    assert((tokenIds() -- idsBefore).nonEmpty, "the new token is not stored")
    assertEquals(refresh.expirationDate.isAfterNow, true)
    assertEquals(refresh.userProfile.user, "admin")
    assertEquals(
      refresh.userProfile.grants,
      List(
        model.Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeBucket),
        model.Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeCollection)
      )
    )
  }

  // #65: the token that was used for the refresh stops working after the grace period
  test("a refreshed token is invalid after the grace period".tag(ServerInProcess)) {
    val graceKey = DefaultConfigurations.ConfigKeyAuthRefreshGraceDuration
    assertEquals(ConfigurationService.updateConfig(graceKey, "1s"), true)
    try {
      val login = executeRequestToResponse(adminApi.login(Login(TestAdditions.adminUser, TestAdditions.adminPassword)))
      val first = executeRequestToResponse(adminApi.refreshToken("", "", login.authToken, "")())
      // a second refresh with the same old token inside the grace period works, concurrent clients and requests on the way
      val second = executeRequestToResponse(adminApi.refreshToken("", "", login.authToken, "")())
      assertEquals(first.authToken == second.authToken, false)
      assertEquals(executeRequest(adminApi.isAuthenticated("", "", login.authToken, "")()).code.code, 200, "old token inside the grace period")
      Thread.sleep(1500)
      assertEquals(executeRequest(adminApi.isAuthenticated("", "", login.authToken, "")()).code.code, 401, "old token after the grace period")
      assertEquals(executeRequest(adminApi.isAuthenticated("", "", first.authToken, "")()).code.code, 200, "new token")
      assertEquals(executeRequest(adminApi.isAuthenticated("", "", second.authToken, "")()).code.code, 200, "second new token")
    }
    finally ConfigurationService.updateConfig(graceKey, "60s")
  }

  test("a refresh with an api key does not revoke a token") {
    val login  = executeRequestToResponse(adminApi.login(Login(TestAdditions.adminUser, TestAdditions.adminPassword)))
    val apiKey = executeRequestToResponse(adminApi.generateNewApiKey("", "", login.authToken, "")(CurrentPasswordRequest(TestAdditions.adminPassword))).value
    // the generated client always sends an Authorization header, an api key call has none
    val request = adminApi.refreshToken("", "", "", apiKey)()
    val refresh = executeRequestToResponse(request.copy(headers = request.headers.filterNot(_.is("Authorization"))))
    assertEquals(refresh.userProfile.user, "admin")
    assertEquals(executeRequest(adminApi.isAuthenticated("", "", login.authToken, "")()).code.code, 200)
  }

  test("update api key") {
    clearAdminToken
    val updateResponse = executeRequestToResponse(adminApi.generateNewApiKey("", "", adminBearerToken, "")(CurrentPasswordRequest(TestAdditions.adminPassword)))
    assertEquals(updateResponse.value.isBlank, false)
    val userProfile = executeRequestToResponse(adminApi.userProfile("", "", adminBearerToken, "")())
    // the key is answered once, only its hash is stored
    assertEquals(userProfile.apiKey, None)
  }

  test("token claims do not contain the api key, roles or grants") {
    clearAdminToken
    val apiKey  = executeRequestToResponse(adminApi.generateNewApiKey("", "", adminBearerToken, "")(CurrentPasswordRequest(TestAdditions.adminPassword))).value
    val login   = executeRequestToResponse(adminApi.login(Login(TestAdditions.adminUser, TestAdditions.adminPassword)))
    val refresh = executeRequestToResponse(adminApi.refreshToken("", "", login.authToken, "")())
    assertEquals(login.userProfile.apiKey, None)
    List(login.authToken, refresh.authToken).foreach(
      token => {
        val payload = new String(java.util.Base64.getUrlDecoder.decode(token.split('.')(1)), "UTF-8")
        assertEquals(payload.contains("apiKey"), false, s"token claims contain the apiKey field: $payload")
        assertEquals(payload.contains(apiKey), false, s"token claims contain the api key value: $payload")
        assertEquals(payload.contains("\"user\":\"admin\""), true, s"token claims lost the user: $payload")
        assertEquals(payload.contains("\"isAdmin\":true"), true, s"token claims lost isAdmin: $payload")
        // the token must not grow with the grants of the user (cookie and header size limits)
        assertEquals(payload.contains("grants"), false, s"token claims contain the grants: $payload")
        assertEquals(payload.contains("roles"), false, s"token claims contain the roles: $payload")
      }
    )
  }

  test("check user is authenticated") {
    val authenticatedResponse = executeRequestToResponse(adminApi.isAuthenticated("", "", testUserBearerToken, "")())
    assertEquals(authenticatedResponse.value, true)
  }

  test("update password") {
    val newPassword = "test1234"
    val updateResponse =
      executeRequestToResponse(adminApi.updatePassword("", "", testUserBearerToken, "")(PasswordUpdateRequest(newPassword, Some(TestAdditions.testPassword))))
    assertEquals(updateResponse.value, true)
    val userProfile = executeRequestToResponse(adminApi.login(Login(TestAdditions.testUser, newPassword)))
    assertEquals(userProfile.userProfile.user, TestAdditions.testUser)
    executeRequestToResponse(adminApi.updatePassword("", "", testUserBearerToken, "")(PasswordUpdateRequest(TestAdditions.testPassword, Some(newPassword))))
  }

  test("permissions of an admin are resolved for every collection") {
    val permissions = executeRequestToResponse(adminApi.userPermissions("", "", adminBearerToken, "")())
    assert(permissions.nonEmpty)
    assert(
      permissions.forall(
        p => p.read && p.write && p.administrate
      )
    )
    val single = executeRequestToResponse(adminApi.userPermissions("", "", adminBearerToken, "")(Some("does_not_exist")))
    assertEquals(
      single.map(
        p => (p.name, p.read, p.write, p.administrate)
      ),
      List(("does_not_exist", true, true, true))
    )
  }

  test("permissions of a user follow the grants") {
    val accounts = executeRequestToResponse(adminApi.userPermissions("", "", testUserBearerToken, "")(Some("accounts")))
    assertEquals(
      accounts.map(
        p => (p.read, p.write, p.administrate)
      ),
      List((true, true, false))
    )
    val otherCase = executeRequestToResponse(adminApi.userPermissions("", "", testUserBearerToken, "")(Some("ACCOUNTS")))
    assertEquals(
      otherCase.exists(
        p => p.read || p.write || p.administrate
      ),
      false,
      "for MongoDB it is another collection"
    )
    val other = executeRequestToResponse(adminApi.userPermissions("", "", testUserBearerToken, "")(Some("other")))
    assertEquals(
      other.map(
        p => (p.read, p.write, p.administrate)
      ),
      List((false, false, false))
    )
    val all = executeRequestToResponse(adminApi.userPermissions("", "", testUserBearerToken, "")())
    assert(
      all.forall(
        p => p.read || p.write || p.administrate
      ),
      "only collections with a right are listed"
    )
    assert(!all.exists(_.name == "other"))
  }

  test("permissions need a login") {
    assertEquals(executeRequest(adminApi.userPermissions("", "", "invalid", "")()).code.code, 401)
  }

}
