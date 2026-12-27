package dev.mongocamp.server.route

import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.client.api.AuthApi
import dev.mongocamp.server.test.client.model.Login
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.HttpServer
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Future
import sttp.capabilities.pekko.PekkoStreams
import sttp.capabilities.WebSockets
import sttp.client3._
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

// every combination of the authentication methods, the endpoints of the server read the settings only once
class BaseRouteSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  // the inputs are built when the object is created, so every combination needs its own one
  private class ProbeRoute extends BaseRoute {
    val probe: ServerEndpoint[PekkoStreams & WebSockets, Future] = securedEndpoint
      .in("probe")
      .out(stringBody)
      .serverLogic(
        user => _ => Future.successful(Right(user.userId))
      )
  }

  private val keys =
    List(DefaultConfigurations.ConfigKeyAuthBearer, DefaultConfigurations.ConfigKeyAuthBasic, DefaultConfigurations.ConfigKeyAuthToken)

  private def withMethods[A](bearer: Boolean, basic: Boolean, apiKey: Boolean)(body: => A): A = {
    val before = keys.map(ConfigurationService.getConfigValue[Boolean](_))
    try {
      keys
        .zip(List(bearer, basic, apiKey))
        .foreach(
          entry => ConfigurationService.updateConfig(entry._1, entry._2)
        )
      body
    }
    finally
      keys
        .zip(before)
        .foreach(
          entry => ConfigurationService.updateConfig(entry._1, entry._2)
        )
  }

  private val userId   = s"baseRouteUser-${System.nanoTime()}"
  private val password = "base-route-password"

  test("each combination of methods accepts exactly its enabled credentials") {
    AuthHolder.editableHandler.addUser(UserInformation(userId, password, None, Nil))
    implicit val system: ActorSystem = ActorSystem("base-route-suite")
    try {
      val apiKey = AuthHolder.editableHandler.updateApiKeyUser(userId)
      val bearer = executeRequestToResponse(AuthApi().login(Login(userId, password))).authToken
      val flags  = List(true, false)
      for {
        useBearer <- flags
        useBasic  <- flags
        useApiKey <- flags
        if useBearer || useBasic || useApiKey
      } {
        val route = withMethods(useBearer, useBasic, useApiKey)(new ProbeRoute())
        val binding =
          Await.result(Http().newServerAt("127.0.0.1", 0).bind(HttpServer.httpServerInterpreter.toRoute(route.probe)), 20.seconds)
        try {
          def status(change: Request[Either[String, String], Any] => Request[Either[String, String], Any]): (Int, String) = {
            val response = TestAdditions.backend.send(change(basicRequest.get(uri"http://127.0.0.1:${binding.localAddress.getPort}/probe")))
            (response.code.code, response.body.merge)
          }
          def check(label: String, enabled: Boolean, result: (Int, String)): Unit = {
            val context = s"bearer=$useBearer basic=$useBasic apiKey=$useApiKey: $label"
            if (enabled) assertEquals(result, (200, userId), context) else assertEquals(result._1, 401, context)
          }
          check("no credentials", enabled = false, status(identity))
          check("token", useBearer, status(_.header("Authorization", s"Bearer $bearer")))
          check("wrong token", enabled = false, status(_.header("Authorization", "Bearer wrong")))
          check("password", useBasic, status(_.auth.basic(userId, password)))
          check("wrong password", enabled = false, status(_.auth.basic(userId, "wrong-password")))
          check("api key", useApiKey, status(_.header("X-AUTH-APIKEY", apiKey)))
          check("wrong api key", enabled = false, status(_.header("X-AUTH-APIKEY", s"wrong-api-key-${System.nanoTime()}")))
          check("blank api key", enabled = false, status(_.header("X-AUTH-APIKEY", " ")))
          // the first credential that is sent counts, a disabled method is not read
          val both = status(_.header("Authorization", "Bearer wrong").header("X-AUTH-APIKEY", apiKey))
          check("wrong token with a right api key", !useBearer && useApiKey, both)
        }
        finally Await.result(binding.unbind(), 20.seconds)
      }
    }
    finally {
      system.terminate()
      AuthHolder.editableHandler.deleteUser(userId)
    }
  }

  test("a server without any authentication method does not start") {
    val error = withMethods(bearer = false, basic = false, apiKey = false)(intercept[Exception](new ProbeRoute()))
    assert(error.getMessage.contains("not expected setting"), error.getMessage)
  }
}
