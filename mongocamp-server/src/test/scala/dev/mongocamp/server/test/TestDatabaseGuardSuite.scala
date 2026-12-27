package dev.mongocamp.server.test

class TestDatabaseGuardSuite extends munit.FunSuite {

  test("only a MongoDB without other data is used for the tests") {
    TestDatabaseGuard.requireTestDatabase(usedByTests = false, List(), allowed = false)
    TestDatabaseGuard.requireTestDatabase(usedByTests = true, List("shop.orders"), allowed = false)
    TestDatabaseGuard.requireTestDatabase(usedByTests = false, List("shop.orders"), allowed = true)
    val error = intercept[IllegalStateException](TestDatabaseGuard.requireTestDatabase(usedByTests = false, List("shop.orders"), allowed = false))
    assert(error.getMessage.contains("shop.orders"), error.getMessage)
  }

  test("a container of the tests is only trusted if the settings lead to it") {
    MongoTestServer.startMongoDatabase()
    val host = System.getProperty("CONNECTION_HOST", "localhost")
    val port = System.getProperty("CONNECTION_PORT").toLong
    // a MongoDB at port 4711 was not started here
    assertEquals(MongoTestServer.isOwnContainer(None, host, port), port != 4711)
    assert(!MongoTestServer.isOwnContainer(Some(s"mongodb://$host:$port/shop"), host, port))
    assert(!MongoTestServer.isOwnContainer(None, "db.example.com", port))
    assert(!MongoTestServer.isOwnContainer(None, host, port + 1))
  }
}
