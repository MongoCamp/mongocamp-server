package dev.mongocamp.server.auth

import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.route.parameter.paging.Paging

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
}
