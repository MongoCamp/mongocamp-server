package dev.mongocamp.server.test

class TestServerUrlSuite extends munit.FunSuite {

  test("the tests connect to an address, not to the one that stands for all") {
    assertEquals(TestServer.urlOf("0.0.0.0", 8080), "http://127.0.0.1:8080")
    assertEquals(TestServer.urlOf("localhost", 8081), "http://localhost:8081")
  }
}
