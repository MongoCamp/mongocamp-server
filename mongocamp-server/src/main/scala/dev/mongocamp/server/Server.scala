package dev.mongocamp.server

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.jdbc.MongoJdbcDriver
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.event.server.PluginLoadedEvent
import dev.mongocamp.server.event.server.ServerStartedEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorDefinition
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.interceptor.cors.Cors
import dev.mongocamp.server.interceptor.cors.Cors.KeyCorsHeaderOrigin
import dev.mongocamp.server.interceptor.cors.Cors.KeyCorsHeaderReferer
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.route._
import dev.mongocamp.server.route.docs.ApiDocsRoutes
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.MongoDbInfoService
import dev.mongocamp.server.service.PluginDownloadService
import dev.mongocamp.server.service.PluginService
import dev.mongocamp.server.service.ReflectionService
import io.circe.generic.auto._
import io.circe.syntax._
import java.sql.DriverManager
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.ContentTypes
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpHeader
import org.apache.pekko.http.scaladsl.model.HttpHeader.ParsingResult
import org.apache.pekko.http.scaladsl.model.HttpMethods._
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives.complete
import org.apache.pekko.http.scaladsl.server.Directives.extract
import org.apache.pekko.http.scaladsl.server.Directives.extractRequest
import org.apache.pekko.http.scaladsl.server.Directives.extractRequestContext
import org.apache.pekko.http.scaladsl.server.Directives.handleRejections
import org.apache.pekko.http.scaladsl.server.Directives.options
import org.apache.pekko.http.scaladsl.server.Directives.reject
import org.apache.pekko.http.scaladsl.server.Directives.withExecutionContext
import org.apache.pekko.http.scaladsl.server.Directives.withRequestTimeout
import org.apache.pekko.http.scaladsl.server.Directives.withSizeLimit
import org.apache.pekko.http.scaladsl.server.MethodRejection
import org.apache.pekko.http.scaladsl.server.Rejection
import org.apache.pekko.http.scaladsl.server.RejectionHandler
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.RouteConcatenation
import org.apache.pekko.http.scaladsl.Http
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import sttp.capabilities.pekko.PekkoStreams
import sttp.capabilities.WebSockets
import sttp.tapir.server.ServerEndpoint

object Server extends LazyLogging with RouteConcatenation with RestServer {

  implicit private lazy val actorSystem: ActorSystem = ActorHandler.requestActorSystem
  implicit private lazy val ex: ExecutionContext     = ActorHandler.requestExecutionContext

  lazy val interface: String = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyServerInterface)
  lazy val port: Int         = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyServerPort).toInt

  private lazy val preLoadedRoutes: ArrayBuffer[Route]                = ArrayBuffer()
  private lazy val afterLoadedRoutes: ArrayBuffer[Route]              = ArrayBuffer()
  private lazy val afterServerStartCallBacks: ArrayBuffer[() => Unit] = ArrayBuffer()
  private lazy val serverShutdownCallBacks: ArrayBuffer[() => Unit]   = ArrayBuffer()
  @volatile private var shutdownStarted: Boolean                      = false
  @volatile private var binding: Option[Http.ServerBinding]           = None
  private lazy val runningRequests                                    = new RunningRequests()
  private val MaxWaitForRequests                                      = 10.seconds
  private var routesPluginList: List[RoutesPlugin]                    = List()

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

  private def serverEndpoints: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] = {
    AuthRoutes.endpoints ++ initializeRoutesPlugin.flatMap(_.endpoints)
  }

  private def routes: Route = {
    val endpoints         = serverEndpoints
    val (imports, others) = (endpoints ++ ApiDocsRoutes.addDocsRoutes(endpoints)).partition(_.endpoint.info.name.contains(DocumentImportRoutes.EndpointName))
    // one route for all endpoints: every route runs all interceptors for a request, also if none of its endpoints has the path of the request
    uploadLimit(HttpServer.httpServerInterpreter.toRoute(others)) ~ importRoute(HttpServer.httpServerInterpreter.toRoute(imports))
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
          withSizeLimit(ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyFileUploadMaxBytes))(route)
        }
        else {
          route
        }
    }

  private val UploadPath = "/mongodb/buckets/[^/]+/files/?".r

  private def preflightRequestHandler: Route = {
    extractRequestContext {
      ctx =>
        options {
          complete {
            val headers: ArrayBuffer[HttpHeader] = ArrayBuffer(corsHeaders(ctx.request): _*)
            headers += org.apache.pekko.http.scaladsl.model.headers.`Access-Control-Allow-Methods`(Seq(OPTIONS, POST, PUT, PATCH, GET, DELETE))
            HttpResponse(StatusCodes.OK).withHeaders(headers.toList)
          }
        }
    }
  }

  private def corsHeaders(request: HttpRequest): List[HttpHeader] = {
    val originHeader = request.headers.find(_.is(KeyCorsHeaderOrigin.toLowerCase())).map(_.value())
    val refererHeader = request.headers
      .find(_.is(KeyCorsHeaderReferer.toLowerCase()))
      .map(_.value())
      .map(
        string => if (string.endsWith("/")) string.replaceAll("/$", "") else string
      )
    Cors
      .corsHeadersFromOrigin((originHeader ++ refererHeader).headOption)
      .map(
        header => httpHeader(header.name, header.value)
      )
  }

  private def httpHeader(name: String, value: String): HttpHeader = HttpHeader.parse(name, value).asInstanceOf[ParsingResult.Ok].header

  // no route has this path and method: the only rejection is the one of the preflight handler, everything else keeps its own answer
  private lazy val unknownRouteHandler: RejectionHandler = (rejections: Seq[Rejection]) =>
    Option.when(rejections.forall(_.isInstanceOf[MethodRejection])) {
      extractRequest {
        request =>
          val error = ErrorDescription(-1, s"Cannot find any route matching [${request.method.value}] ${request.uri}")
          val errorHeaders = List(
            httpHeader(ErrorDefinition.HeaderErrorCode, error.code.toString),
            httpHeader(ErrorDefinition.HeaderErrorMessage, error.msg),
            httpHeader(ErrorDefinition.HeaderErrorAdditionalInfo, error.additionalInfo)
          )
          complete(HttpResponse(StatusCodes.NotFound, corsHeaders(request) ++ errorHeaders, HttpEntity(ContentTypes.`application/json`, error.asJson.noSpaces)))
      }
    }

  private def routeHandler(r: Route): Route = handleRejections(unknownRouteHandler) {
    // tapir runs the endpoints with the execution context of the route
    withExecutionContext(ActorHandler.requestExecutionContext) {
      preflightRequestHandler ~ preLoadedRoutes.foldLeft[Route](reject)(_ ~ _) ~ r ~ afterLoadedRoutes.foldLeft[Route](reject)(_ ~ _)
    }
  }

  private def activateServerPlugins(): Unit = {
    val serverPlugins = ReflectionService.instancesForType(classOf[ServerPlugin])
    val serverPluginsToActivate = serverPlugins.filterNot(
      plugin => ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsIgnored).contains(plugin.getClass.getName)
    )
    serverPluginsToActivate
      .map(
        plugin => {
          plugin.activate()
          EventSystem.publish(PluginLoadedEvent(plugin.getClass.getName, "ServerPlugin"))
          plugin
        }
      )
  }

  def startServer()(implicit ex: ExecutionContext): Future[Unit] = {
    DriverManager.registerDriver(new MongoJdbcDriver())
    ConfigurationService.registerMongoCampServerDefaultConfigs()
    val pluginDownloadService = new PluginDownloadService()
    pluginDownloadService.downloadPlugins()
    PluginService.loadPlugins()
    ReflectionService.registerClassLoaders(getClass)
    doBeforeServerStartUp()
    Http()
      .newServerAt(interface, port)
      // the address of the client, for the limit of the failed logins
      .adaptSettings(_.withRemoteAddressAttribute(true))
      .bindFlow(runningRequests.count(routeHandler(routes)))
      .map(
        serverBinding => {
          binding = Some(serverBinding)
          // stopped during the start: the shutdown did not know the binding yet
          if (shutdownStarted) {
            serverBinding.unbind()
          }
          AuthHolder.handler
          logger.warn("init server with interface: %s at port: %s".format(interface, port))
          logMongoDbVersion()
          if (ApiDocsRoutes.isSwaggerEnabled) {
            logger.warn("For Swagger go to: http://%s:%s/docs".format(interface, port))
          }
          EventSystem.publish(ServerStartedEvent())
          doAfterServerStartUp()
          serverBinding
        }
      )
  }

  /** The version of the database in the log, a warning for a version that is not supported. A database that does not answer never stops the start. */
  private def logMongoDbVersion(): Unit =
    try {
      val info = MongoDbInfoService.systemInfo()
      logger.info("MongoDB %s".format(info.mongoDbVersion))
      MongoDbInfoService
        .unsupportedVersionWarning(info)
        .foreach(
          warning => logger.warn(warning)
        )
    }
    catch {
      case e: Exception => logger.debug("the version of the MongoDB server is not available: %s".format(e.getMessage))
    }

  private def doBeforeServerStartUp(): Unit = {
    activateServerPlugins()
  }

  private def doAfterServerStartUp(): Unit = {
    afterServerStartCallBacks.foreach(
      f => f()
    )
  }

  def listOfRoutePlugins: List[RoutesPlugin] = routesPluginList

  def registerAfterStartCallBack(f: () => Unit): Unit = {
    afterServerStartCallBacks.addOne(f)
  }

  def registerPreLoadedRoutes(r: Route): Unit = {
    preLoadedRoutes.addOne(r)
  }

  def registerAfterLoadedRoutes(r: Route): Unit = {
    afterLoadedRoutes.addOne(r)
  }

  def registerServerShutdownCallBacks(f: () => Unit): Unit = {
    serverShutdownCallBacks.addOne(f)
  }

  // Scala 3 has no DelayedInit: with `extends App` the body (startServer()) would run on object initialisation, e.g. as soon as
  // the server is looked up by reflection, so the server is started explicitly from main
  def main(args: Array[String]): Unit =
    // the threads of the ExecutionContext do not keep the process alive: without waiting it could end with 0 before the exit
    Await.ready(ServerStart.exitOnFailure(startServer(), binding.isDefined, System.exit), Duration.Inf)

  override def registerMongoCampServerDefaultConfigs(): Unit = ConfigurationService.registerMongoCampServerDefaultConfigs()

  override def shutdown(): Unit = synchronized {
    if (!shutdownStarted) {
      shutdownStarted = true
      // first of all: a running request still needs the event system and the request log
      runningRequests.finish(() => binding, MaxWaitForRequests)
      // the last one first: the event system was the first to start and is used by the others
      serverShutdownCallBacks.reverse.foreach(
        f =>
          // the others have to run too
          try f()
          catch {
            case e: Throwable => logger.warn(s"a shutdown callback failed: ${e.getMessage}", e)
          }
      )
      ActorHandler.requestActorSystem.terminate()
      actorSystem.terminate()
    }
  }
}
