package dev.mongocamp.server.service

import dev.mongocamp.server.ActorHandler
import org.apache.pekko.http.scaladsl.settings.ServerSettings
import org.apache.pekko.io.Inet

class HttpServerSettingsSuite extends munit.FunSuite {

  // the memory of the kernel counts for the limit of the container, without a limit it is up to 32 MB for every upload
  test("the receive buffer of a connection is limited") {
    val sizes = ServerSettings(ActorHandler.requestActorSystem).socketOptions.collect { case Inet.SO.ReceiveBufferSize(size) => size }
    assertEquals(sizes.toList, List(512 * 1024))
  }

}
