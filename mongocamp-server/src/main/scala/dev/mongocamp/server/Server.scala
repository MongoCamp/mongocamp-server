package dev.mongocamp.server

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.event.server.PluginLoadedEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorDefinition
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.interceptor.cors.CorsPreflight
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route._
import dev.mongocamp.server.route.docs.ApiDocsRoutes
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ReflectionService
import io.circe.generic.auto._
import io.circe.syntax._
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.ContentTypes
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpMethods._
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.model.StatusCode
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives.complete
import org.apache.pekko.http.scaladsl.server.Directives.extract
import org.apache.pekko.http.scaladsl.server.Directives.extractRequest
import org.apache.pekko.http.scaladsl.server.Directives.handleExceptions
import org.apache.pekko.http.scaladsl.server.Directives.handleRejections
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import org.apache.pekko.http.scaladsl.server.Directives.mapRouteResultFuture
import org.apache.pekko.http.scaladsl.server.Directives.reject
import org.apache.pekko.http.scaladsl.server.Directives.withExecutionContext
import org.apache.pekko.http.scaladsl.server.Directives.withRequestTimeout
import org.apache.pekko.http.scaladsl.server.Directives.withSizeLimit
import org.apache.pekko.http.scaladsl.server.ExceptionHandler
import org.apache.pekko.http.scaladsl.server.MethodRejection
import org.apache.pekko.http.scaladsl.server.Rejection
import org.apache.pekko.http.scaladsl.server.RejectionHandler
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.RouteConcatenation
import org.apache.pekko.http.scaladsl.server.RouteResult
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Success
import sttp.capabilities.pekko.PekkoStreams
import sttp.capabilities.WebSockets
import sttp.model.HeaderNames
import sttp.tapir.server.ServerEndpoint

object Server extends LazyLogging with RouteConcatenation with ServerLifecycle {

  implicit private lazy val ex: ExecutionContext = ActorHandler.requestExecutionContext

  lazy val interface: String = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyServerInterface)
  lazy val port: Int         = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyServerPort).toInt

  private lazy val preLoadedRoutes: ArrayBuffer[Route]   = ArrayBuffer()
  private lazy val afterLoadedRoutes: ArrayBuffer[Route] = ArrayBuffer()
  private var routesPluginList: List[RoutesPlugin]       = List()

  override protected def serverRoute: Route = routeHandler(routes)

  private def initializeRoutesPlugin: List[RoutesPlugin] = {
    val pluginList = ReflectionService
      .instancesForType(classOf[RoutesPlugin])
      .filterNot(
        plugin => ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsIgnored).contains(plugin.getClass.getName)
      )
      .map(
        plugin => {
          EventSystem.publish(PluginLoadedEvent(plugin.getClass.getName, "RoutesPlugin"))
          plugin
        }
      )
    routesPluginList = pluginList
    pluginList
  }

  private def serverEndpoints: List[ServerEndpoint[PekkoStreams & WebSockets, Future]] = {
    AuthRoutes.endpoints ++ initializeRoutesPlugin.flatMap(_.endpoints)
  }

  private def routes: Route = {
    val endpoints         = serverEndpoints
    val (imports, others) = (endpoints ++ ApiDocsRoutes.addDocsRoutes(endpoints)).partition(_.endpoint.info.name.contains(DocumentImportRoutes.EndpointName))
    // one route for all endpoints: every route runs all interceptors for a request, also if none of its endpoints has the path of the request
    uploadLimit(memoryLimit(HttpServer.httpServerInterpreter.toRoute(others))) ~ importRoute(HttpServer.httpServerInterpreter.toRoute(imports))
  }

  // an import is a stream that is read for as long as the client sends it: the size limit of the HTTP server (8 MB) and its request timeout (20 seconds) would
  // end every real import. The limit is the configuration IMPORT_MAX_BYTES, read for every request.
  private def importRoute(route: Route): Route =
    extract(
      _ => ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyImportMaxBytes)
    ) {
      maxBytes =>
        withRequestTimeout(Duration.Inf) {
          withSizeLimit(maxBytes) {
            route
          }
        }
    }

  // the upload of a file is written to the disk while it is read, the size limit of the HTTP server (8 MB) is for the bodies in the memory
  private def uploadLimit(route: Route): Route =
    extractRequest {
      request =>
        if (request.method == PUT && UploadPath.matches(request.uri.path.toString)) {
          val slot = new FileTransfers.UploadSlot(request.entity.contentLengthOption, request.uri.query().get("wait").exists(_.equalsIgnoreCase("true")))
          mapRequest(_.addAttribute(FileTransfers.UploadSlotKey, slot)) {
            mapRouteResultFuture {
              result =>
                val connection = ConnectionEnd.of(request)
                val action = connection.map(
                  _.add(
                    () => slot.end()
                  )
                )
                result.andThen {
                  _ =>
                    slot.end()
                    action.foreach(
                      a => connection.foreach(_.remove(a))
                    )
                }(using ExecutionContext.parasitic)
            } {
              withSizeLimit(ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyFileUploadMaxBytes))(
                handleExceptions(refusedRequestHandler)(route)
              )
            }
          }
        }
        else {
          route
        }
    }

  // JSON is in the memory as a whole: a large body and a large page wait for a place in it
  private def memoryLimit(route: Route): Route =
    extractRequest {
      request =>
        val memory = RequestMemory.of(request)
        mapRequest(memory.prepare) {
          mapRouteResultFuture(_.transform {
            case Success(RouteResult.Complete(response)) => Success(RouteResult.Complete(memory.answered(response)))
            case other =>
              memory.end()
              other
          }(using ExecutionContext.parasitic))(handleExceptions(refusedRequestHandler)(route))
        }
    }

  private val UploadPath = "/mongodb/buckets/[^/]+/files/?".r

  // tapir reads the body outside of its own handler for exceptions
  private lazy val refusedRequestHandler: ExceptionHandler = ExceptionHandler {
    case e: MongoCampException =>
      extractRequest {
        request =>
          val response = errorResponse(request, e.statusCode.code, ErrorDescription(e.errorCode, e.message, e.additionalInfo))
          complete(
            response.withHeaders(
              response.headers ++ e.retryAfterSeconds.map(
                seconds => CorsPreflight.httpHeader(HeaderNames.RetryAfter, seconds.toString)
              )
            )
          )
      }
  }

  /** An error that is not answered by an endpoint. */
  private def errorResponse(request: HttpRequest, status: StatusCode, error: ErrorDescription): HttpResponse = {
    val errorHeaders = List(
      CorsPreflight.httpHeader(ErrorDefinition.HeaderErrorCode, error.code.toString),
      CorsPreflight.httpHeader(ErrorDefinition.HeaderErrorMessage, error.msg),
      CorsPreflight.httpHeader(ErrorDefinition.HeaderErrorAdditionalInfo, error.additionalInfo)
    )
    HttpResponse(status, CorsPreflight.corsHeaders(request) ++ errorHeaders, HttpEntity(ContentTypes.`application/json`, error.asJson.noSpaces))
  }

  // no route has this path and method: the only rejection is the one of the preflight handler, everything else keeps its own answer
  private lazy val unknownRouteHandler: RejectionHandler = (rejections: Seq[Rejection]) =>
    Option.when(rejections.forall(_.isInstanceOf[MethodRejection])) {
      extractRequest {
        request =>
          val error = ErrorDescription(-1, s"Cannot find any route matching [${request.method.value}] ${request.uri}")
          complete(errorResponse(request, StatusCodes.NotFound, error))
      }
    }

  private def routeHandler(r: Route): Route = handleRejections(unknownRouteHandler) {
    // tapir runs the endpoints with the execution context of the route
    withExecutionContext(ActorHandler.requestExecutionContext) {
      CorsPreflight.preflightRequestHandler ~ preLoadedRoutes.foldLeft[Route](reject)(_ ~ _) ~ r ~ afterLoadedRoutes.foldLeft[Route](reject)(_ ~ _)
    }
  }

  def listOfRoutePlugins: List[RoutesPlugin] = routesPluginList

  def registerPreLoadedRoutes(r: Route): Unit = {
    preLoadedRoutes.addOne(r)
  }

  def registerAfterLoadedRoutes(r: Route): Unit = {
    afterLoadedRoutes.addOne(r)
  }

  // Scala 3 has no DelayedInit: with `extends App` the body (startServer()) would run on object initialisation, e.g. as soon as
  // the server is looked up by reflection, so the server is started explicitly from main
  def main(args: Array[String]): Unit =
    // the threads of the ExecutionContext do not keep the process alive: without waiting it could end with 0 before the exit
    Await.ready(ServerStart.exitOnFailure(startServer(), isBound, System.exit), Duration.Inf)

  override def registerMongoCampServerDefaultConfigs(): Unit = ConfigurationService.registerMongoCampServerDefaultConfigs()

}
