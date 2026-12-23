package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.api.BucketApi
import dev.mongocamp.server.test.client.api.DocumentApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.mongodb.scala.bson.Document

// a user without a grant is refused with the configured status (AUTH_GRANT_DENIED_STATUS), a missing or invalid token stays 401
class GrantDeniedStatusSuite extends MongoCampBaseServerSuite {

  private val key = DefaultConfigurations.ConfigKeyAuthGrantDeniedStatus

  lazy val documentsApi: DocumentApi = DocumentApi()
  lazy val bucketApi: BucketApi      = BucketApi()
  lazy val adminApi: AdminApi        = AdminApi()

  private def deniedResponses() = List(
    (
      "collection",
      "user not authorized for collection",
      executeRequest(documentsApi.listDocuments("", "", testUserBearerToken, "")("other", None, Seq(), Seq()))
    ),
    ("bucket", "user not authorized for bucket", executeRequest(bucketApi.getBucket("", "", testUserBearerToken, "")("sample-files"))),
    ("admin", "user not authorized for request", executeRequest(adminApi.listUsers("", "", testUserBearerToken, "")()))
  )

  private def assertDenied(status: Int): Unit =
    deniedResponses().foreach {
      case (name, message, response) =>
        assertEquals(response.code.code, status, s"$name route")
        assertEquals(response.header("x-error-message"), Some(message), s"$name route")
        assertEquals(response.header("x-error-code"), Some(ErrorCodes.unauthorizedUser.toString), s"$name route")
    }

  test("a missing grant answers 403 by default") {
    assertDenied(403)
  }

  test("a missing grant answers 401 when configured".tag(ServerInProcess)) {
    assertEquals(ConfigurationService.updateConfig(key, 401L), true)
    try {
      assertDenied(401)
      // the token is still fine: the session of the user was not touched
      assertEquals(executeRequest(documentsApi.listDocuments("", "", testUserBearerToken, "")("accounts", None, Seq(), Seq())).code.code, 200)
    }
    finally ConfigurationService.updateConfig(key, 403L)
  }

  test("a missing or invalid token is 401 with either setting".tag(ServerInProcess)) {
    assertEquals(ConfigurationService.updateConfig(key, 401L), true)
    try assertEquals(executeRequest(documentsApi.listDocuments("", "", "invalid", "")("accounts", None, Seq(), Seq())).code.code, 401)
    finally ConfigurationService.updateConfig(key, 403L)
  }

  test("any other value is treated as 403".tag(ServerInProcess)) {
    assertEquals(ConfigurationService.updateConfig(key, 500L), true)
    try assertDenied(403)
    finally ConfigurationService.updateConfig(key, 403L)
  }

  private def storedStatus = ConfigDao().find(Map("key" -> key)).result().getLongValue("value")

  test("a stored former default is replaced by the new default".tag(ServerInProcess)) {
    val withoutUpdate = Document("$set" -> Document("value" -> 401L), "$unset" -> Document("changedAt" -> ""))
    ConfigDao().updateOne(Map("key" -> key), withoutUpdate).result()
    ConfigurationService.registerMongoCampServerDefaultConfigs()
    assertEquals(storedStatus, 403L)
    assertDenied(403)
  }

  test("an updated 401 is kept when the server starts".tag(ServerInProcess)) {
    assertEquals(ConfigurationService.updateConfig(key, 401L), true)
    try {
      ConfigurationService.registerMongoCampServerDefaultConfigs()
      assertEquals(storedStatus, 401L)
    }
    finally ConfigurationService.updateConfig(key, 403L)
  }
}
