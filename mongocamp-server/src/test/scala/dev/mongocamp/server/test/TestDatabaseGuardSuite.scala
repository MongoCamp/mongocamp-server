package dev.mongocamp.server.test

class TestDatabaseGuardSuite extends munit.FunSuite {

  test("only a MongoDB without other data is used for the tests") {
    TestDatabaseGuard.requireTestDatabase(usedByTests = false, List(), allowed = false)
    TestDatabaseGuard.requireTestDatabase(usedByTests = true, List("shop.orders"), allowed = false)
    TestDatabaseGuard.requireTestDatabase(usedByTests = false, List("shop.orders"), allowed = true)
    val error = intercept[IllegalStateException](TestDatabaseGuard.requireTestDatabase(usedByTests = false, List("shop.orders"), allowed = false))
    assert(error.getMessage.contains("shop.orders"), error.getMessage)
  }
}
