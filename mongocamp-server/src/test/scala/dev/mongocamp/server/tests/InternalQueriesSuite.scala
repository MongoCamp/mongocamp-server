package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.TokenCache
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.client.api.AuthApi
import dev.mongocamp.server.test.client.model.CurrentPasswordRequest
import dev.mongocamp.server.test.client.model.Login
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.mongodb.scala.Document

/** The profiler of MongoDB sees every query of the server: none of a usual request reads one of the server's own collections as a whole. */
class InternalQueriesSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def database = MongoDatabase.databaseProvider.database()

  private def profile(level: Int): Unit = database.runCommand(Document("profile" -> level)).result()

  /** Operation, collection and plan of the queries on the collections of the server. */
  private def queriesOf(requests: => Unit): List[(String, String, String)] = {
    profile(0)
    database.getCollection("system.profile").drop().result()
    profile(2)
    try requests
    finally profile(0)
    val found = database.getCollection("system.profile").find(Document("ns" -> Document("$regex" -> "\\.mc_(?!jobs)"))).resultList().map(_.toBsonDocument)
    database.getCollection("system.profile").drop().result()
    found.filter(_.containsKey("planSummary")).map {
      entry =>
        val command = Option(entry.get("command")).map(_.toString.take(300)).getOrElse("")
        (entry.getString("ns").getValue, entry.getString("planSummary").getValue, command)
    }
  }

  private def assertIndexed(requests: => Unit): Unit = {
    val queries = queriesOf(requests)
    assert(queries.nonEmpty, "the profiler has no query")
    // the configurations are a small collection that is read as a whole for the cache
    val scans = queries.filter {
      case (collection, plan, _) => plan.contains("COLLSCAN") && !collection.endsWith(MongoDatabase.CollectionNameConfiguration)
    }
    assertEquals(scans, Nil)
  }

  test("login, requests with a token and logout") {
    assertIndexed {
      val login = executeRequestToResponse(AuthApi().login(Login(TestAdditions.adminUser, TestAdditions.adminPassword)))
      // without the cache of the instance, like on another one
      TokenCache.forget(login.authToken)
      executeRequestToResponse(AuthApi().isAuthenticated("", "", login.authToken, "")())
      val refreshed = executeRequestToResponse(AuthApi().refreshToken("", "", login.authToken, "")())
      executeRequestToResponse(AuthApi().logout("", "", refreshed.authToken, "")())
    }
  }

  test("requests with an api key, known and unknown") {
    val key = executeRequestToResponse(AuthApi().generateNewApiKey("", "", adminBearerToken, "")(CurrentPasswordRequest(TestAdditions.adminPassword))).value
    // the generated client always sends an Authorization header, a request with an api key has none
    def status(apiKey: String): Int = {
      val request = AuthApi().isAuthenticated("", "", "", apiKey)()
      executeRequest(request.copy(headers = request.headers.filterNot(_.is("Authorization")))).code.code
    }
    assertIndexed {
      assertEquals(status(key), 200)
      assertEquals(status("unknown-key"), 401)
    }
  }

  test("failed logins, also with the counter in the database") {
    ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyRateLimitStore, "mongo")
    try
      assertIndexed {
        assertEquals(executeRequest(AuthApi().login(Login("nobody", "wrong"))).code.code, 401)
        assertEquals(executeRequest(AuthApi().login(Login(TestAdditions.testUser, "wrong"))).code.code, 401)
      }
    finally ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyRateLimitStore, "memory")
  }

}
