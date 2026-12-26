package dev.mongocamp.server.route

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.model.Version
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.BuildInfo
import dev.mongocamp.server.route.JsonBody.jsonBody
import io.circe.generic.auto._
import org.joda.time.DateTime
import org.mongodb.scala._
import org.mongodb.scala.bson.collection.immutable.Document
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Future
import scala.util.control.NonFatal
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object InformationRoutes extends BaseRoute with RoutesPlugin with LazyLogging {

  val version = baseEndpoint
    .in("version")
    .out(jsonBody[Version])
    .summary("Version Information")
    .description("Version Info of the MongoCamp API")
    .tag("System")
    .method(Method.GET)
    .name("version")
    .serverLogic(
      _ => createVersion()
    )

  def createVersion(): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), Version]] = {
    handle(Version(BuildInfo.name, BuildInfo.version, new DateTime(BuildInfo.builtAtMillis).toDate))
  }
  val health = baseEndpoint
    .in("health")
    .out(jsonBody[JsonValue[String]])
    .summary("Health")
    .description("The server answers requests, also if the database is not available: a restart would not help then")
    .tag("System")
    .method(Method.GET)
    .name("health")
    .serverLogic(
      _ => handle(JsonValue("UP"))
    )

  val ready = baseEndpoint
    .in("ready")
    .out(jsonBody[JsonValue[String]])
    .summary("Readiness")
    .description("The server answers requests and reaches its database, 503 if not")
    .tag("System")
    .method(Method.GET)
    .name("ready")
    .serverLogic(
      _ => readiness()
    )

  private val PingTime = 3.seconds

  def readiness(): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[String]]] = handle {
    try Await.result(MongoDatabase.databaseProvider.database().runCommand(Document("ping" -> 1)).toFuture(), PingTime)
    catch {
      case NonFatal(e) =>
        logger.warn(s"the database does not answer: ${e.getMessage}")
        throw MongoCampException("the database does not answer", StatusCode.ServiceUnavailable)
    }
    JsonValue("UP")
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] = List(version, health, ready)
}
