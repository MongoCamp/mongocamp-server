package dev.mongocamp.server

import munit.FunSuite

// docker/start.sh starts the server again after exactly this exit code
class ServerExitCodeSuite extends FunSuite {

  test("a shutdown asks for a restart") {
    assertEquals(ServerExitCode.forShutdown(force = false), 75)
  }

  test("a forced shutdown ends the server") {
    assertEquals(ServerExitCode.forShutdown(force = true), 0)
  }
}
