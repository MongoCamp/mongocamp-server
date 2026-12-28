package dev.mongocamp.server

import dev.mongocamp.driver.mongodb.jdbc.MongoJdbcDriver
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.event.server.PluginLoadedEvent
import dev.mongocamp.server.event.server.ServerStartedEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.model.SystemInfo
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.route.docs.ApiDocsRoutes
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.MongoDbInfoService
import dev.mongocamp.server.service.PluginDownloadService
import dev.mongocamp.server.service.PluginService
import dev.mongocamp.server.service.ReflectionService
import java.sql.DriverManager
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.Http
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.control.NonFatal

/** Start, shutdown and the callbacks of the server. */
private[server] trait ServerLifecycle extends RestServer {

  implicit private lazy val actorSystem: ActorSystem = ActorHandler.requestActorSystem

  private lazy val afterServerStartCallBacks: ArrayBuffer[() => Unit] = ArrayBuffer()
  private lazy val serverShutdownCallBacks: ArrayBuffer[() => Unit]   = ArrayBuffer()
  @volatile private var shutdownStarted: Boolean                      = false
  @volatile private var binding: Option[Http.ServerBinding]           = None
  private lazy val runningRequests                                    = new RunningRequests()
  private val MaxWaitForRequests                                      = 10.seconds

  /** All routes of the server, called once at the start. */
  protected def serverRoute: Route

  protected def isBound: Boolean = binding.isDefined

  def startServer()(implicit ex: ExecutionContext): Future[Unit] = {
    DriverManager.registerDriver(new MongoJdbcDriver())
    ConfigurationService.registerMongoCampServerDefaultConfigs()
    val pluginDownloadService = new PluginDownloadService()
    pluginDownloadService.downloadPlugins()
    PluginService.loadPlugins()
    ReflectionService.registerClassLoaders(getClass)
    doBeforeServerStartUp()
    FileTransfers.init()
    RequestMemory.init()
    Http()
      .newServerAt(interface, port)
      // the address of the client, for the limit of the failed logins
      .adaptSettings(
        settings => settings.withRemoteAddressAttribute(true).withTimeouts(settings.timeouts.withIdleTimeout(idleTimeout(settings.idleTimeout)))
      )
      .bindFlow(ConnectionEnd.watch(runningRequests.count(serverRoute)))
      .map(
        serverBinding => {
          binding = Some(serverBinding)
          // stopped during the start: the shutdown did not know the binding yet
          if (shutdownStarted) {
            serverBinding.unbind()
          }
          AuthHolder.handler
          logger.warn("init server with interface: %s at port: %s".format(interface, port))
          logMongoDbVersion(MongoDbInfoService.systemInfo())
          if (ApiDocsRoutes.isSwaggerEnabled) {
            logger.warn("For Swagger go to: http://%s:%s/docs".format(interface, port))
          }
          EventSystem.publish(ServerStartedEvent())
          doAfterServerStartUp()
        }
      )
  }

  /** A transfer that waits sends nothing: its connection must not be closed before `FILE_TRANSFER_WAIT_MAX`. */
  private def idleTimeout(configured: Duration): Duration = configured.max(FileTransfers.longestWait + 1.minute)

  /** The version of the database in the log, a warning for a version that is not supported. A database that does not answer never stops the start. */
  private[server] def logMongoDbVersion(systemInfo: => SystemInfo): Unit =
    try {
      val info = systemInfo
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

  private def activateServerPlugins(): Unit = {
    val serverPlugins = ReflectionService.instancesForType(classOf[ServerPlugin])
    val serverPluginsToActivate = serverPlugins.filterNot(
      plugin => ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsIgnored).contains(plugin.getClass.getName)
    )
    serverPluginsToActivate.foreach(activate)
  }

  private[server] def activate(plugin: ServerPlugin): Unit = {
    val thread      = Thread.currentThread()
    val classLoader = thread.getContextClassLoader
    // the libraries of a plugin of the plugins directory find their reference.conf only with its class loader
    thread.setContextClassLoader(plugin.getClass.getClassLoader)
    try plugin.activate()
    catch {
      // a missing plugin can be a missing protection, so the server does not start without it
      case e: Throwable =>
        logger.error(s"the plugin ${plugin.getClass.getName} could not be activated, PLUGINS_IGNORED starts the server without it", e)
        throw e
    }
    finally thread.setContextClassLoader(classLoader)
    EventSystem.publish(PluginLoadedEvent(plugin.getClass.getName, "ServerPlugin"))
  }

  private def doBeforeServerStartUp(): Unit = {
    activateServerPlugins()
  }

  private def doAfterServerStartUp(): Unit = {
    runAll(afterServerStartCallBacks) {
      case NonFatal(e) => logger.error(s"a callback after the start failed: ${e.getMessage}", e)
    }
  }

  /** A callback that fails does not stop the ones after it. */
  private[server] def runAll(callBacks: Iterable[() => Unit])(failed: PartialFunction[Throwable, Unit]): Unit =
    callBacks.foreach(
      callBack =>
        try callBack()
        catch failed
    )

  def registerAfterStartCallBack(f: () => Unit): Unit = {
    afterServerStartCallBacks.addOne(f)
  }

  def registerServerShutdownCallBacks(f: () => Unit): Unit = {
    serverShutdownCallBacks.addOne(f)
  }

  override def shutdown(): Unit = synchronized {
    if (!shutdownStarted) {
      shutdownStarted = true
      FileTransfers.close()
      RequestMemory.close()
      // first of all: a running request still needs the event system and the request log
      runningRequests.finish(() => binding, MaxWaitForRequests)
      // the last one first: the event system was the first to start and is used by the others
      runAll(serverShutdownCallBacks.reverse) {
        case e: Throwable => logger.warn(s"a shutdown callback failed: ${e.getMessage}", e)
      }
      ActorHandler.requestActorSystem.terminate()
      actorSystem.terminate()
    }
  }

}
