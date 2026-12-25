package dev.mongocamp.server.service

import java.util.concurrent.CountDownLatch
import scala.concurrent.duration.DurationInt

class PluginSourceSuite extends munit.FunSuite {

  test("http is refused for plugins, unless it is allowed") {
    assertEquals(PluginSource.isAllowed("https://host/a.jar"), true)
    assertEquals(PluginSource.isAllowed("HTTP://host/a.jar"), false)
  }

  test("no credentials in the log") {
    assertEquals(PluginSource.forLog("https://user:pw@host/a.jar?token=1#sha256=ab"), "https://host/a.jar")
  }

  test("repositories that do not answer do not keep the server from its start") {
    val never   = new CountDownLatch(1)
    val started = System.nanoTime()
    assertEquals(CoursierModuleService.withinTime(200.millis, never.await()), None)
    assert((System.nanoTime() - started) / 1000000 < 5000)
    assertEquals(CoursierModuleService.withinTime(5.seconds, 1), Some(1))
    intercept[IllegalStateException](CoursierModuleService.withinTime(5.seconds, throw new IllegalStateException("x")))
  }
}
