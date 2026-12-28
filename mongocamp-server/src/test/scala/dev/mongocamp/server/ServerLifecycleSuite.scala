package dev.mongocamp.server

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.core.read.ListAppender
import dev.mongocamp.server.model.SystemInfo
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.net.URLClassLoader
import org.slf4j.LoggerFactory
import scala.collection.mutable.ListBuffer
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

class ServerLifecycleSuite extends MongoCampBaseServerSuite {

  // with a parameter: the server creates and activates all plugins that have none
  private class TestPlugin(action: () => Unit) extends ServerPlugin {
    override def activate(): Unit = action()
  }

  // intercept of munit does not catch a missing class
  private def errorOf(action: => Unit): Option[Throwable] =
    try {
      action
      None
    }
    catch {
      case e: Throwable => Some(e)
    }

  private def messagesDuring(action: => Unit): List[String] = {
    val logger   = LoggerFactory.getLogger(Server.getClass).asInstanceOf[Logger]
    val appender = new ListAppender[ILoggingEvent]()
    val level    = logger.getLevel
    appender.start()
    logger.addAppender(appender)
    logger.setLevel(Level.DEBUG)
    try action
    finally {
      logger.setLevel(level)
      logger.detachAppender(appender): Unit
    }
    appender.list.asScala.toList.map(_.getFormattedMessage)
  }

  test("a callback that fails does not stop the ones after it") {
    val calls = ListBuffer[String]()
    Server.runAll(List(() => calls += "first": Unit, () => throw new IllegalStateException("broken"), () => calls += "last": Unit)) {
      case NonFatal(e) => calls += e.getMessage
    }
    assertEquals(calls.toList, List("first", "broken", "last"))
  }

  test("an error that is not handled goes on") {
    val error = errorOf(
      Server.runAll(
        List(
          () => throw new NoClassDefFoundError("library")
        )
      ) {
        case NonFatal(_) =>
      }
    )
    assertEquals(error.map(_.getMessage), Some("library"))
  }

  test("a plugin runs with its own class loader, the one before is set again, also after an error") {
    val thread   = Thread.currentThread()
    val original = thread.getContextClassLoader
    val before   = new URLClassLoader(Array.empty, original)
    thread.setContextClassLoader(before)
    try {
      var used: ClassLoader = null
      Server.activate(
        new TestPlugin(
          () => used = thread.getContextClassLoader
        )
      )
      assert(used eq classOf[TestPlugin].getClassLoader)
      assert(thread.getContextClassLoader eq before)

      val messages = messagesDuring {
        val error = errorOf(
          Server.activate(
            new TestPlugin(
              () => throw new NoClassDefFoundError("library")
            )
          )
        )
        assertEquals(error.map(_.getMessage), Some("library"))
      }
      assert(messages.exists(_.contains("PLUGINS_IGNORED")), messages.toString)
      assert(thread.getContextClassLoader eq before)
    }
    finally thread.setContextClassLoader(original)
  }

  test("the version of the database is logged, a database without an answer does not stop the start") {
    val old = messagesDuring(Server.logMongoDbVersion(SystemInfo("3.6.1", List(3, 6, 1))))
    assertEquals((old.head, old.size), ("MongoDB 3.6.1", 2))
    val failed = messagesDuring(Server.logMongoDbVersion(throw new IllegalStateException("no answer")))
    assertEquals(failed, List("the version of the MongoDB server is not available: no answer"))
  }
}
