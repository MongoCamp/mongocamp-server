package dev.mongocamp.server.tests

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters._
import scala.util.Try

/** A TCP proxy on this machine whose connections can be cut, like a network that fails for a while. */
class InterruptibleProxy(targetHost: String, targetPort: Int) extends AutoCloseable {
  private val server        = new ServerSocket(0, 50, InetAddress.getLoopbackAddress)
  private val sockets       = ConcurrentHashMap.newKeySet[Socket]()
  @volatile private var cut = false

  val port: Int = server.getLocalPort

  Thread
    .ofVirtual()
    .start(
      () => while (!server.isClosed) Try(server.accept()).foreach(accepted)
    )

  private def accepted(client: Socket): Unit =
    if (cut) client.close()
    else
      Try(new Socket(targetHost, targetPort)).fold(
        _ => client.close(),
        target => {
          sockets.add(client)
          sockets.add(target)
          copy(client, target)
          copy(target, client)
          // cut in the meantime
          if (cut) closeAll()
        }
      )

  private def copy(from: Socket, to: Socket): Unit =
    Thread
      .ofVirtual()
      .start(
        () => {
          Try(from.getInputStream.transferTo(to.getOutputStream))
          List(from, to).foreach(
            socket => { Try(socket.close()); sockets.remove(socket) }
          )
        }
      )

  private def closeAll(): Unit = sockets.asScala.toList.foreach(
    socket => Try(socket.close())
  )

  def interrupt(): Unit = { cut = true; closeAll() }

  def restore(): Unit = cut = false

  override def close(): Unit = { server.close(); closeAll() }
}
