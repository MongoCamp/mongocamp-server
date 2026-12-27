package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.MongoAuthHolder
import dev.mongocamp.server.database.MongoDaoHolder.userDao
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ConfigurationValueService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import java.util.concurrent.TimeUnit
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class SecurityOperationSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def send(method: Method, path: String): (Int, String) = {
    val response = TestAdditions.backend.send(
      basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).header("Authorization", "Bearer " + adminBearerToken)
    )
    (response.code.code, response.body.fold(identity, identity))
  }

  test("the events of a configuration do not contain secret values") {
    val update = ConfigurationService.updateEvent("AUTH_SECRET", "new-secret", "old-secret", "test")
    assertEquals((update.newValue, update.oldValue), (ConfigurationValueService.Mask: Any, ConfigurationValueService.Mask: Any))
    val register = ConfigurationService.registerEvent(true, "AUTH_SECRET", "String", Some("secret"), "", false)
    assertEquals(register.value, Some(ConfigurationValueService.Mask))
    val open = ConfigurationService.updateEvent("SERVER_PORT", 1L, 2L, "test")
    assertEquals((open.newValue, open.oldValue), (1L: Any, 2L: Any))
  }

  test("a client cannot choose the address in the request events") {
    val requests = EventQueue.subscribe(classOf[HttpRequestCompletedEvent])
    TestAdditions.backend.send(basicRequest.get(Uri.unsafeParse(TestServer.serverBaseUrl + "/version")).header("X-Forwarded-For", "6.6.6.6"))
    // other suites can send requests in the same server
    val event = Iterator.continually(requests.poll(10, TimeUnit.SECONDS)).takeWhile(_ != null).collectFirst {
      case e: HttpRequestCompletedEvent if e.uri.endsWith("/version") => e
    }
    assert(event.isDefined, "no event")
    assert(Set("127.0.0.1", "0:0:0:0:0:0:0:1", "::1").contains(event.get.remoteAddress), event.get.remoteAddress)
  }

  test("a missing unique index is created at the start") {
    def uniqueUserIndex: Option[String] =
      MongoDatabase.databaseProvider
        .dao("mc_users")
        .collection
        .listIndexes()
        .resultList()
        .find(
          index => index.get("unique").exists(_.asBoolean().getValue) && index("key").asDocument().containsKey("userId")
        )
        .map(_("name").asString().getValue)
    userDao.dropIndexForName(uniqueUserIndex.get).result()
    assertEquals(uniqueUserIndex, None)
    assertEquals(AuthHolder.handler.asInstanceOf[MongoAuthHolder].createIndicesAndInitData(), true)
    assert(uniqueUserIndex.isDefined, "the index is missing")
  }

  test("values that switch off a protection are refused") {
    def update(key: String, value: Any) = ConfigurationValueService.valueForUpdate(ConfigurationService.getConfig(key).get, value)
    List(
      "AUTH_APIKEYLENGTH"      -> 0L,
      "AUTH_APIKEYLENGTH"      -> 15L,
      "AUTH_EXPIRING_DURATION" -> "Inf",
      "AUTH_EXPIRING_DURATION" -> "0s",
      "IMPORT_MAX_BYTES"       -> -1L,
      "FILE_UPLOAD_MAX_BYTES"  -> -1L
    )
      .foreach {
        case (key, value) => intercept[MongoCampException](update(key, value))
      }
    assertEquals(update("AUTH_APIKEYLENGTH", 16L), 16L)
    assertEquals(update("AUTH_EXPIRING_DURATION", "24h"), "24h")
  }

  test("a wrong variable is an error at the start, not at the first use") {
    System.setProperty("CORS_ORIGINS_ALLOWED", "https://a.example")
    try {
      val error = intercept[MongoCampException](ConfigurationService.registerConfig("CORS_ORIGINS_ALLOWED", "List[String]"))
      assert(error.getMessage.contains("CORS_ORIGINS_ALLOWED"), error.getMessage)
    }
    finally System.clearProperty("CORS_ORIGINS_ALLOWED")
  }

  test("the databases of the server and of MongoDB cannot be deleted") {
    List("admin", "config", "local", MongoDatabase.databaseProvider.DefaultDatabaseName).foreach(
      database => assertEquals(send(Method.DELETE, s"/mongodb/databases/$database")._1, 400, database)
    )
    assert(MongoDatabase.databaseProvider.collectionNames().contains("mc_users"))
  }

  test("the request events name the user of each kind of credentials") {
    val requests = EventQueue.subscribe(classOf[HttpRequestCompletedEvent])
    def userOf(marker: String, authorization: String): String = {
      val uri = Uri.unsafeParse(TestServer.serverBaseUrl + "/version").addParam(marker, "1")
      TestAdditions.backend.send(basicRequest.get(uri).header("Authorization", authorization))
      Iterator
        .continually(requests.poll(10, TimeUnit.SECONDS))
        .takeWhile(_ != null)
        .collectFirst {
          case e: HttpRequestCompletedEvent if e.uri.contains(marker) => e.userId
        }
        .getOrElse(fail("no event"))
    }
    val basic = "Basic " + java.util.Base64.getEncoder.encodeToString("somebody:secret".getBytes("UTF-8"))
    assert(!Set("", "INVALID_TOKEN", "INVALID_AUTH").contains(userOf("by-token", "Bearer " + adminBearerToken)))
    assertEquals(userOf("by-wrong-token", "Bearer nonsense"), "INVALID_TOKEN")
    assertEquals(userOf("by-basic", basic), "basic:somebody")
    assertEquals(userOf("by-other", "Digest nonsense"), "INVALID_AUTH")
  }
}
