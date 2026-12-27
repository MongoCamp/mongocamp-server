package dev.mongocamp.server.service

import dev.mongocamp.server.ActorHandler
import org.apache.pekko.http.scaladsl.settings.ServerSettings
import org.apache.pekko.io.Inet

class HttpServerSettingsSuite extends munit.FunSuite {

  // the memory of the kernel counts for the limit of the container, without a limit it is up to 32 MB for every upload
  test("the receive buffer of a connection is limited") {
    val sizes = ServerSettings(ActorHandler.requestActorSystem).socketOptions.collect {
      case Inet.SO.ReceiveBufferSize(size) => size
    }
    assertEquals(sizes.toList, List(512 * 1024))
  }

  // a stream holds up to 16 reads that wait for the disk, with 128 KB each 50 uploads filled the heap of a container with 512 MB
  test("the reads of a connection are small") {
    assertEquals(ActorHandler.requestActorSystem.settings.config.getBytes("pekko.io.tcp.direct-buffer-size").longValue(), 32 * 1024L)
  }

}
