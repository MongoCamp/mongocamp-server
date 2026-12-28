package dev.mongocamp.server.auth

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.core.read.ListAppender
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.route.parameter.paging.Paging
import org.slf4j.LoggerFactory
import scala.jdk.CollectionConverters._

// the users of the configuration (AUTH_HANDLER=static)
class StaticAuthHolderSuite extends munit.FunSuite {

  private val holder = new StaticAuthHolder {
    override protected def userEntries: List[String] = List(
      """{"userId":"Anna","password":"secret-a","apiKey":"key-a","roles":["reader","admins"]}""",
      """{"userId":"bert","password":"secret-b","roles":["reader"]}""",
      """{"userId":"broken"}""",
      "{}"
    )
    override protected def roleEntries: List[String] = List(
      """{"name":"reader","isAdmin":false,"collectionGrants":[{"name":"a","read":true,"write":false,"administrate":false,"grantType":"COLLECTION"}]}""",
      """{"name":"admins","isAdmin":true,"collectionGrants":[]}""",
      "{}"
    )
  }

  test("a login needs the password of this user") {
    assertEquals(holder.findUser("anna", "secret-a").userId, "Anna")
    List("anna" -> "secret-b", "anna" -> "", "nobody" -> "secret-a", "broken" -> "").foreach {
      case (user, password) => assertEquals(intercept[MongoCampException](holder.findUser(user, password)).statusCode.code, 401, user)
    }
  }

  test("an api key belongs to one user, a user without a key is not found without one") {
    assertEquals(holder.findUserByApiKeyOption("key-a").map(_.userId), Some("Anna"))
    assertEquals(holder.findUserByApiKeyOption("key-b"), None)
    assertEquals(holder.findUserByApiKeyOption(""), None)
  }

  test("entries that are not valid are ignored, users and roles can be searched") {
    assertEquals(holder.allUsers(None, Paging(None, None))._1.map(_.userId), List("Anna", "bert"))
    assertEquals(holder.allUsers(Some("NN"), Paging(None, None))._1.map(_.userId), List("Anna"))
    assertEquals(holder.allRoles(None, Paging(None, None))._1.map(_.name), List("reader", "admins"))
    assertEquals(holder.allRoles(Some("ADM"), Paging(None, None))._1.map(_.name), List("admins"))
  }

  test("a user has the rights of the roles") {
    assertEquals(holder.findRoles(List("reader", "ADMINS", "unknown")).map(_.name), List("reader", "admins"))
    assertEquals(
      holder
        .findUserOption("BERT")
        .map(
          user => holder.findRoles(user.roles).exists(_.isAdmin)
        ),
      Some(false)
    )
  }

  test("a page of a static list has to be positive") {
    val list = List(1, 2, 3)
    def page(rows: Long, number: Long) =
      dev.mongocamp.server.database.paging.PaginationResult
        .listToPaginationResult(list, dev.mongocamp.server.route.parameter.paging.Paging(Some(rows), Some(number)))
        ._1
    assertEquals(page(2, 2), List(3))
    List((0L, 1L), (-1L, 1L), (2L, 0L), (2L, Long.MaxValue)).foreach {
      (rows, number) => intercept[dev.mongocamp.server.exception.MongoCampException](page(rows, number))
    }
  }

  private def errorsOf(users: List[String], roles: List[String]): List[String] = {
    val logger   = LoggerFactory.getLogger(classOf[StaticAuthHolder].getPackageName).asInstanceOf[Logger]
    val appender = new ListAppender[ILoggingEvent]()
    appender.start()
    logger.addAppender(appender)
    try {
      val holder = new StaticAuthHolder {
        override protected def userEntries: List[String] = users
        override protected def roleEntries: List[String] = roles
      }
      holder.allUsers(None, Paging(None, None))
      holder.allRoles(None, Paging(None, None))
    }
    finally logger.detachAppender(appender): Unit
    appender.list.asScala.toList.filter(_.getLevel == Level.ERROR).map(_.getFormattedMessage)
  }

  test("only entries that are not valid are logged, never the text of a user") {
    val user = """{"userId":"anna","password":"secret-a","roles":[]}"""
    val role = """{"name":"reader","isAdmin":false,"collectionGrants":[]}"""
    assertEquals(errorsOf(List(user, "{}", " { } "), List(role, "{}", " { } ")), List())
    val messages = errorsOf(List("""{"userId":"bert","password":"secret-b"}"""), List("""{"name":"writer"}"""))
    assertEquals(messages.size, 2, messages.toString)
    assert(messages.head.contains("AUTH_USERS") && !messages.head.contains("secret-b"), messages.head)
    assert(messages.last.contains("AUTH_ROLES") && messages.last.contains("writer"), messages.last)
  }
}
