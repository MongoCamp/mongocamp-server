package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.MongoAuthHolder
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.Role
import dev.mongocamp.server.model.auth.UpdateRoleRequest
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.test.MongoCampBaseServerSuite

class UserAdministrationSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private lazy val holder = AuthHolder.handler.asInstanceOf[MongoAuthHolder]

  private def users = MongoDatabase.databaseProvider.collection(MongoDatabase.CollectionNameUsers)

  private def refused(call: => Any): (Int, String) = {
    val error = intercept[MongoCampException](call)
    (error.statusCode.code, error.getMessage)
  }

  private def withUser(userId: String, roles: List[String] = Nil)(body: => Unit): Unit = {
    holder.addUser(UserInformation(userId, "password-1", None, roles))
    try body
    finally holder.deleteUser(userId)
  }

  test("a user and a role exist only once") {
    withUser("administrationTwice") {
      assertEquals(refused(holder.addUser(UserInformation("administrationTwice", "password-2", None, Nil))), (400, "User already exists."))
      assertEquals(holder.findUser("administrationTwice", "password-1").userId, "administrationTwice")
    }
    holder.addRole(Role("administrationRole", isAdmin = false, Nil))
    try assertEquals(refused(holder.addRole(Role("administrationRole", isAdmin = true, Nil))), (400, "UserRole already exists."))
    finally assertEquals(holder.deleteRole("administrationRole"), true)
    assertEquals(holder.deleteRole("administrationRole"), false)
    assertEquals(refused(holder.updateRole("administrationRole", UpdateRoleRequest(isAdmin = false, Nil)))._1, 404)
  }

  test("an empty password is refused") {
    List(null, "", "          ").foreach(
      password => assertEquals(refused(holder.addUser(UserInformation("administrationEmpty", password, None, Nil))), (400, "the password is empty"))
    )
    assertEquals(holder.findUserOption("administrationEmpty"), None)
  }

  test("a request without an api key is no user") {
    assertEquals(refused(holder.findUserByApiKeyOption(null))._1, 401)
  }

  test("users and roles can be searched") {
    withUser("administrationSearch") {
      val all = holder.allUsers(None, Paging(None, None))._1.map(_.userId)
      assert(all.contains("administrationSearch") && all.contains(TestAdditions.adminUser), all.toString)
      assertEquals(holder.allUsers(Some("trationSEARCH"), Paging(None, None))._1.map(_.userId), List("administrationSearch"))
      // the text is no regular expression
      assertEquals(holder.allUsers(Some("administration.*"), Paging(None, None))._1, Nil)
    }
    assert(holder.allRoles(None, Paging(None, None))._1.size > 1)
    assertEquals(holder.allRoles(Some("ADMINrole"), Paging(None, None))._1.map(_.name), List("adminRole"))
  }

  test("a disabled admin does not count as the last one") {
    val adminRole = holder
      .findUser(TestAdditions.adminUser)
      .roles
      .find(
        name => holder.findRole(name).exists(_.isAdmin)
      )
      .get
    withUser("administrationDisabled", List(adminRole)) {
      // the tests have another admin with an api key
      val others = Map("roles" -> adminRole, "userId" -> Map("$ne" -> TestAdditions.adminUser), "disabled" -> Map("$ne" -> true))
      val ids    = users.find(others).resultList().flatMap(_.get("userId")).map(_.asString().getValue)
      assert(ids.contains("administrationDisabled"))
      ids.foreach(
        id => users.updateOne(Map("userId" -> id), Map("$set" -> Map("disabled" -> true))).result()
      )
      try {
        assertEquals(refused(holder.updateUsersRoles(TestAdditions.adminUser, Nil))._1, 409)
        assertEquals(refused(holder.deleteUser(TestAdditions.adminUser))._1, 409)
        // the grants of the role can still be changed
        val role = holder.findRole(adminRole).get
        assertEquals(holder.updateRole(adminRole, UpdateRoleRequest(isAdmin = true, role.collectionGrants)), role)
      }
      finally
        ids.foreach(
          id => users.updateOne(Map("userId" -> id), Map("$unset" -> Map("disabled" -> ""))).result()
        )
    }
  }

  test("an empty AUTH_ADMIN_PASSWORD is no password") {
    val mongoHolder = new MongoAuthHolder
    assertEquals(List(None, Some(""), Some("  "), Some("secret")).map(mongoHolder.givenAdminPassword), List(None, None, None, Some("secret")))
  }
}
