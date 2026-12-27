package dev.mongocamp.server.auth

import dev.mongocamp.server.model.auth.Grant
import dev.mongocamp.server.model.auth.Role
import dev.mongocamp.server.model.auth.UserPermissions
import dev.mongocamp.server.model.ModelConstants._

class UserPermissionsSuite extends munit.FunSuite {

  private def grant(name: String, rights: String, grantType: String = grantTypeCollection) =
    Grant(name, rights.contains("r"), rights.contains("w"), rights.contains("a"), grantType)

  private def permissions(roles: List[Grant]*) =
    UserPermissions(roles.zipWithIndex.map {
      case (grants, index) => Role(s"role-$index", isAdmin = false, grants)
    }.toList)

  private def rights(user: UserPermissions, collection: String): String =
    List("r" -> user.canRead(collection), "w" -> user.canWrite(collection), "a" -> user.canAdministrate(collection)).collect {
      case (r, true) => r
    }.mkString

  test("a user with several roles has the rights of all of them") {
    assertEquals(rights(permissions(List(grant("orders", "r")), List(grant("orders", "w"))), "orders"), "rw")
    assertEquals(rights(permissions(List(grant("orders", "a")), List(grant("orders", "r"))), "orders"), "ra")
    assertEquals(rights(permissions(List(grant("orders", "")), List(grant("orders", ""))), "orders"), "")
  }

  test("one role of an admin is enough") {
    val roles = List(Role("reader", isAdmin = false, List(grant("orders", "r"))), Role("admin", isAdmin = true, Nil))
    assertEquals(rights(UserPermissions(roles), "customers"), "rwa")
    assertEquals(rights(UserPermissions(roles.take(1)), "customers"), "")
  }

  test("a grant of a bucket is none for a collection and the other way round") {
    val bucket = permissions(List(grant("photos", "rwa", grantTypeBucket)))
    assertEquals(rights(bucket, "photos"), "")
    assertEquals(rights(bucket, "photos.files"), "")
    assert(bucket.hasBucketGrant("photos", _.read))
    assert(!permissions(List(grant("photos", "rwa"))).hasBucketGrant("photos", _.read))
  }

  test("a grant for the information of all buckets is only valid for their collections") {
    val meta = permissions(List(grant("*", "r", grantTypeBucketMeta)))
    assertEquals(rights(meta, "photos.files"), "r")
    assertEquals(rights(meta, "orders"), "")
    assertEquals(rights(meta, "photos.chunks"), "")
    val one = permissions(List(grant("photos", "r", grantTypeBucketMeta)))
    assertEquals(rights(one, "photos.files"), "r")
    assertEquals(rights(one, "videos.files"), "")
  }

  test("the list of the permissions has every collection with at least one right") {
    val user = permissions(List(grant("a", "r"), grant("b", "w"), grant("c", "a"), grant("d", "")))
    assertEquals(user.permissionsFor(List("a", "b", "c", "d", "e")).map(_.name), List("a", "b", "c"))
  }
}
