package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ConfigurationValueService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import scala.util.Failure
import scala.util.Success
import scala.util.Try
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

  test("the ends of the values that protect the server") {
    def isAccepted(key: String, value: Any): Boolean =
      Try(ConfigurationValueService.valueForUpdate(ConfigurationService.getConfig(key).get, value)) match {
        case Success(_)                     => true
        case Failure(e: MongoCampException) => assertEquals(e.statusCode.code, 400); false
        case Failure(e)                     => throw e
      }
    val rules = List(
      ("RATE_LIMIT_LOGIN", List("10/15m", ""), List("10", "0/15m", 5L)),
      ("RATE_LIMIT_STORE", List("memory", "mongo"), List("redis", "")),
      ("RATE_LIMIT_TRUSTED_PROXY_COUNT", List(0L, 100L), List(-1L, 101L)),
      ("AUTH_TOKENS_MAX_PER_USER", List(0L, Int.MaxValue.toLong), List(-1L, Int.MaxValue + 1L)),
      ("PAGING_MAX_ROWS", List(1L, Int.MaxValue.toLong), List(0L, Int.MaxValue + 1L)),
      ("AUTH_REVALIDATE_DURATION", List("0s", "15s"), List("-1s", "Inf", "soon")),
      ("FILTER_TIME_ZONE", List("Europe/Berlin", "UTC"), List("Nowhere/City")),
      ("QUERY_MAX_TIME", List("0s", "1ms", "24d"), List("25d", "-1s")),
      ("AGGREGATION_STAGES_DENIED", List(List("$where"), List()), List(List("$"), List("")))
    )
    rules.foreach {
      case (key, accepted, refused) =>
        accepted.foreach(
          value => assert(isAccepted(key, value), s"$key = $value")
        )
        refused.foreach(
          value => assert(!isAccepted(key, value), s"$key = $value")
        )
    }
  }

  test("one masked value in a list of secrets is enough to refuse it") {
    val urls = ConfigurationService.getConfig("PLUGINS_URLS").get
    intercept[MongoCampException](ConfigurationValueService.valueForUpdate(urls, List("https://a.example/x.jar", mask)))
    assertEquals(ConfigurationValueService.masked("PLUGINS_URLS", List()), List())
    assertEquals(ConfigurationValueService.masked("PLUGINS_URLS", List("https://a.example/x.jar")), mask)
    // the text is only special for a secret
    assertEquals(ConfigurationValueService.valueForUpdate(ConfigurationService.getConfig("CORS_ORIGINS_ALLOWED").get, List(mask)), List(mask))
  }

  test("a value of the environment and one that is read at the start only cannot be changed") {
    ConfigurationService.requireChangeable("AUTH_APIKEYLENGTH")
    System.setProperty("AUTH_APIKEYLENGTH", "33")
    try {
      assertEquals(intercept[MongoCampException](ConfigurationService.requireChangeable("AUTH_APIKEYLENGTH")).statusCode.code, 400)
      assertEquals(ConfigurationService.updateConfig("AUTH_APIKEYLENGTH", 40L), false)
    }
    finally System.clearProperty("AUTH_APIKEYLENGTH")
    assertEquals(intercept[MongoCampException](ConfigurationService.requireChangeable("AUTH_PREFIX")).statusCode.code, 400)
    assertEquals(intercept[MongoCampException](ConfigurationService.requireChangeable("NO_SUCH_KEY")).statusCode.code, 404)
    assertEquals(ConfigurationService.updateConfig("NO_SUCH_KEY", "x"), false)
  }

}
