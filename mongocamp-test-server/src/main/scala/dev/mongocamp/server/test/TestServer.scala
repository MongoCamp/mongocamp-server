package dev.mongocamp.server.test

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.service.ReflectionService
import dev.mongocamp.server.service.TestSettings
import dev.mongocamp.server.test.client.api.SystemApi
import dev.mongocamp.server.RestServer
import java.net.ServerSocket
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

object TestServer extends LazyLogging {

  /** Url of a server that is already running (e.g. the docker image) on the MongoDB at port 4711. Without it the server is started in this JVM. */
  lazy val externalServerUrl: Option[String] = Option(System.getenv("MONGOCAMP_TEST_SERVER_URL")).map(_.stripSuffix("/")).filterNot(_.isBlank)

  private var _serverRunning     = false
  private var mongoServerStarted = false

  System.setProperty("CONNECTION_HOST", "localhost")
  System.setProperty("CONNECTION_DATABASE", "test")
  System.setProperty("PLUGINS_DIRECTORY", File.temporaryDirectory().get().toString())

  var retries = 0

  // only once: the scan of the class path takes about a second, and every request of a test asks for the url of the server
  lazy val server: RestServer = {
    ReflectionService.registerClassLoaders(getClass)
    val servers = ReflectionService.instancesForType(classOf[RestServer])
    if (servers.size == 1) {
      servers.head
    }
    else {
      throw new Exception("more than one implementation for rest server found")
    }
  }

  def isServerRunning: Boolean = synchronized {
    while (!_serverRunning) {
      try {
        if (!mongoServerStarted && externalServerUrl.isDefined) {
          MongoTestServer.useLocalRunningMongoDb()
          TestSettings.forget()
          // the tests prepare and check their data in the database of the server
          server.registerMongoCampServerDefaultConfigs()
          mongoServerStarted = true
        }
        if (!mongoServerStarted) {
          Future.successful {
            MongoTestServer.startMongoDatabase()
            setPort()
            TestSettings.forget()
            server.registerMongoCampServerDefaultConfigs()
            server.registerServerShutdownCallBacks(
              () => _serverRunning = false
            )
            server.startServer()(using ExecutionContext.global)
          }
          mongoServerStarted = true
        }
        val versionRequest = SystemApi().version()
        val versionFuture  = TestAdditions.backend.send(versionRequest)
        versionFuture.body.getOrElse(throw new Exception("error"))
        _serverRunning = true
      }
      catch {
        case e: Exception =>
          _serverRunning = false
          // do not hide the reason: a failing startServer was retried up to 60 times without any log output
          logger.warn(s"server not running (retry $retries): ${e.getMessage}", e)
          if (retries > 60) {
            logger.error(e.getMessage, e)
            throw new Exception(s"could not start server in $retries seconds")
          }
          retries += 1
          Thread.sleep(1000)
      }
    }
    _serverRunning
  }

  def ignoreRunningInstanceAndReset(): Unit = _serverRunning = false

  def serverBaseUrl: String = {
    externalServerUrl.getOrElse(urlOf(server.interface, server.port))
  }

  /** `0.0.0.0` is where a server listens on all addresses, not every system lets a client connect to it. */
  private[test] def urlOf(interface: String, port: Int): String = {
    val host = if (interface == "0.0.0.0") "127.0.0.1" else interface
    s"http://$host:$port"
  }

  def setPort(): Unit = {
    // the operating system picks the port: a random one can be in use or, below 1024, not allowed
    val socket = new ServerSocket(0)
    try System.setProperty("SERVER_PORT", socket.getLocalPort.toString)
    finally socket.close()
  }
}
