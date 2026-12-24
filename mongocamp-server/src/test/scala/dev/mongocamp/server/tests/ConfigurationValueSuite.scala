package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

// secret values are not given away, a new value has to fit the type of the configuration
class ConfigurationValueSuite extends MongoCampBaseServerSuite {

  private val mask = "********"

  private def send(method: Method, path: String, body: Option[String] = None): (Int, Json) = {
    val request =
      basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + "/system" + path)).header("Authorization", "Bearer " + adminBearerToken)
    val response = TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
    (response.code.code, parse(response.body.fold(identity, identity)).getOrElse(Json.Null))
  }

  private def configuration(key: String): Json = send(Method.GET, s"/configurations/$key")._2.hcursor.downField("value").focus.getOrElse(Json.Null)

  private def update(key: String, value: String): (Int, Json) = send(Method.PATCH, s"/configurations/$key", Some(s"""{"value":$value}"""))

  private def assertRefused(key: String, value: String): Unit = {
    val before = configuration(key)
    val result = update(key, value)
    assertEquals(result._1, 400, s"$key = $value: ${result._2.noSpaces}")
    assertEquals(configuration(key), before, s"$key = $value was stored")
  }

  private def assertStored(key: String, value: String): Unit = {
    val before = configuration(key)
    try {
      assertEquals(update(key, value)._1, 200, s"$key = $value")
      assertEquals(configuration(key), parse(value).toOption.get)
    }
    finally update(key, before.noSpaces)
  }

  test("the secret of the tokens is masked in every answer") {
    assertEquals(configuration("AUTH_SECRET"), Json.fromString(mask))
    val listed = send(Method.GET, "/configurations")._2.asArray.get.find(_.hcursor.get[String]("key").contains("AUTH_SECRET")).get
    assertEquals(listed.hcursor.get[String]("value").toOption, Some(mask))
    val (settingsStatus, settings) = send(Method.GET, "/settings")
    assertEquals(settingsStatus, 200, settings.noSpaces)
    assertEquals(settings.hcursor.downField("configurations").get[String]("AUTH_SECRET").toOption, Some(mask))
    // a duration is readable, like in GET /system/configurations/AUTH_EXPIRING_DURATION
    assertEquals(settings.hcursor.downField("configurations").get[String]("AUTH_EXPIRING_DURATION").toOption, Some("6 hours"))
  }

  test("the mask is not stored as the new secret") {
    assertEquals(update("AUTH_SECRET", s"\"$mask\"")._1, 400)
  }

  test("the most rows of a page are a number from 1 to the greatest Int") {
    List("0", "-1", "2147483648").foreach(assertRefused("PAGING_MAX_ROWS", _))
    assertStored("PAGING_MAX_ROWS", "200")
  }

  test("a value of another type is refused") {
    assertRefused("AUTH_APIKEYLENGTH", "\"abc\"")
    assertRefused("AUTH_APIKEYLENGTH", "1.5")
    assertRefused("AUTH_APIKEYLENGTH", "null")
    assertRefused("AUTH_CACHE_DB", "\"yes\"")
    assertRefused("AUTH_HANDLER", "5")
    assertRefused("CORS_ORIGINS_ALLOWED", "\"http://localhost\"")
    assertRefused("CORS_ORIGINS_ALLOWED", "[1,2]")
  }

  test("a duration that cannot be read is refused") {
    val refused = update("AUTH_REFRESH_GRACE_DURATION", "\"soon\"")
    assertEquals(refused._1, 400, refused._2.noSpaces)
  }

  test("a value of the right type is stored") {
    assertStored("AUTH_APIKEYLENGTH", "40")
    assertStored("CORS_ORIGINS_ALLOWED", """["http://localhost:3000"]""")
    assertEquals(update("AUTH_REFRESH_GRACE_DURATION", "\"60s\"")._1, 200)
  }
}
