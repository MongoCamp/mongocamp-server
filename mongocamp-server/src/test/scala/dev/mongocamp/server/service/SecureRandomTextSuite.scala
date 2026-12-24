package dev.mongocamp.server.service

import munit.FunSuite

class SecureRandomTextSuite extends FunSuite {

  test("a text has the length and only letters and digits") {
    List(0, 1, 10, 32).foreach(
      length => assert(SecureRandomText.alphanumeric(length).matches(s"[a-zA-Z0-9]{$length}"))
    )
  }

  test("every character is used and no text comes twice") {
    val texts = List.fill(2000)(SecureRandomText.alphanumeric(32))
    assertEquals(texts.distinct.size, 2000)
    assertEquals(texts.mkString.distinct.length, 62)
  }
}
