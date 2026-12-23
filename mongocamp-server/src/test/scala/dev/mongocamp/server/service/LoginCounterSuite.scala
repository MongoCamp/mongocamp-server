package dev.mongocamp.server.service

import dev.mongocamp.server.auth.ClientAddress
import dev.mongocamp.server.auth.LoginCounter
import dev.mongocamp.server.auth.LoginLimit

class LoginCounterSuite extends munit.FunSuite {

  private var now     = 0L
  private val window  = 1000L
  private def counter = new LoginCounter(() => now, maxKeys = 10)

  test("a limit is a count per duration") {
    assertEquals(LoginLimit.parse("10/15m"), Some(LoginLimit(10, 900000)))
    assertEquals(LoginLimit.parse(" 5 / h "), Some(LoginLimit(5, 3600000)))
    List("", "10", "0/15m", "-1/15m", "10/", "10/0s", "10/Inf", "a/15m").foreach(
      value => assertEquals(LoginLimit.parse(value), None, value)
    )
  }

  test("the failures of the previous window fade out") {
    now = 0
    val c = counter
    (1 to 4).foreach(_ => c.add("a", window))
    assertEquals(c.count("a", window), 4.0)
    now = 1500
    assertEquals(c.count("a", window), 2.0)
    now = 2000
    assertEquals(c.count("a", window), 0.0)
  }

  test("the time to the next window is at least a second") {
    now = 14 * 60 * 1000L
    assertEquals(counter.secondsToNextWindow(900000), 60L)
    now = 900000L - 1
    assertEquals(counter.secondsToNextWindow(900000), 1L)
  }

  test("many keys do not push out the one with the most failures") {
    now = 0
    val c = counter
    (1 to 5).foreach(_ => c.add("victim", window))
    (1 to 100).foreach(i => c.add(s"made-up-$i", window))
    assert(c.size <= 10, c.size)
    assertEquals(c.count("victim", window), 5.0)
  }

  test("the forwarded address is only read from a trusted proxy") {
    val forwarded = List("1.1.1.1, 2.2.2.2, 10.0.0.2")
    assertEquals(ClientAddress.of(Some("9.9.9.9"), forwarded, List("10.0.0.1")), "9.9.9.9")
    assertEquals(ClientAddress.of(Some("10.0.0.1"), forwarded, List("10.0.0.1", "10.0.0.2")), "2.2.2.2")
    assertEquals(ClientAddress.of(Some("10.0.0.1"), Nil, List("10.0.0.1")), "10.0.0.1")
    assertEquals(ClientAddress.of(None, forwarded, List("10.0.0.1")), "unknown")
  }
}
