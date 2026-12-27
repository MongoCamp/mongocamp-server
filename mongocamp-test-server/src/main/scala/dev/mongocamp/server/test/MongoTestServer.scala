package dev.mongocamp.server.test

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.containers.GenericContainer
import scala.concurrent.duration.DurationInt
import scala.jdk.DurationConverters.ScalaDurationOps
import scala.util.Random

object MongoTestServer extends LazyLogging {
  private var running: Boolean = false

  private lazy val containerConfiguration: GenericContainer[?] = {
    val mongoDbContainer = new GenericContainer(s"mongocamp/mongodb:latest")
    mongoDbContainer.withExposedPorts(27017)
    mongoDbContainer.waitingFor(Wait.forLogMessage("(.*?)child process started successfully, parent exiting(.*?)", 2).withStartupTimeout(60.seconds.toJava))
    mongoDbContainer
  }

  def isRunning: Boolean = running

  private var ownContainer: Option[(String, Long)] = None

  /** These settings lead to a container that was started here, so all of its data is from the tests. Variables can lead to another database although a
    * container runs.
    */
  def isOwnContainer(uri: Option[String], host: String, port: Long): Boolean = uri.isEmpty && ownContainer.contains((host, port))

  def checkForLocalRunningMongoDb(): Unit = {
    if (!running) {
      // no HTTP request: current versions of MongoDB do not answer HTTP on their port anymore
      val socket = new Socket()
      try {
        socket.connect(new InetSocketAddress("localhost", 4711), 1000)
        println("Use local running MongoDb")
        System.setProperty("CONNECTION_PORT", "4711")
        running = true
      }
      catch {
        case _: IOException => // no local MongoDB
      }
      finally socket.close()
    }

  }

  def useLocalRunningMongoDb(): Unit = {
    checkForLocalRunningMongoDb()
    if (!running) {
      throw new Exception("an external server needs its MongoDB at localhost:4711")
    }
  }

  def startMongoDatabase(): Unit = {
    checkForLocalRunningMongoDb()
    if (!running) {
      try {
        containerConfiguration.start()
        ownContainer = Some((containerConfiguration.getHost, containerConfiguration.getMappedPort(27017).toLong))
      }
      catch {
        case _: Throwable =>
      }
      System.setProperty("CONNECTION_PORT", containerConfiguration.getMappedPort(27017).toString)
      System.setProperty("CONNECTION_HOST", containerConfiguration.getHost)
      running = true
      sys.addShutdownHook {
        println("Shutdown for MongoDB Server triggered.")
        stopMongoDatabase()
      }

    }
  }

  def stopMongoDatabase(): Unit = {
    if (running) {
      containerConfiguration.stop()
      running = false
    }
  }

}
