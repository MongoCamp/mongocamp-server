package dev.mongocamp.server

import org.apache.pekko.http.scaladsl.model.headers.Connection
import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.http.scaladsl.model.HttpProtocols
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.server.RequestContext
import org.apache.pekko.stream.scaladsl.Flow
import scala.collection.mutable
import scala.concurrent.ExecutionContext
import sttp.tapir.model.ServerRequest

/** The end of the connection of a request, for what must not go on without its client. */
class ConnectionEnd {
  private var isEnded = false
  // a connection can have many requests, so an action is removed when it is not needed anymore
  private val actions = mutable.Set[ConnectionEnd.Action]()

  /** Runs the action at the end of the connection, or now if it has already ended. */
  def add(run: () => Unit): ConnectionEnd.Action = {
    val action = new ConnectionEnd.Action(run)
    val isLate = synchronized {
      if (!isEnded) actions.add(action)
      isEnded
    }
    if (isLate) run()
    action
  }

  def remove(action: ConnectionEnd.Action): Unit = synchronized(actions.remove(action))

  private def end(): Unit = {
    val last = synchronized {
      isEnded = true
      val all = actions.toList
      actions.clear()
      all
    }
    last.foreach(_.run())
  }
}

object ConnectionEnd {

  class Action(val run: () => Unit)

  private val Key: AttributeKey[ConnectionEnd] = AttributeKey[ConnectionEnd]("connectionEnd")

  /** The side of the requests ends with the connection, the one of the answers only notices it when it sends something. After a last request (`Connection:
    * close`) it can end while the client still waits, then only the side of the answers counts.
    */
  def watch(handler: Flow[HttpRequest, HttpResponse, Any]): Flow[HttpRequest, HttpResponse, Any] =
    Flow.fromMaterializer {
      (_, _) =>
        val connection               = new ConnectionEnd()
        @volatile var hasLastRequest = false
        Flow[HttpRequest]
          .map {
            request =>
              hasLastRequest = isLast(request)
              request.addAttribute(Key, connection)
          }
          .watchTermination()(
            (_, done) =>
              done.onComplete(
                _ => if (!hasLastRequest) connection.end()
              )(using ExecutionContext.parasitic)
          )
          .via(handler)
          .watchTermination()(
            (_, done) =>
              done.onComplete(
                _ => connection.end()
              )(using ExecutionContext.parasitic)
          )
    }

  private def isLast(request: HttpRequest): Boolean = {
    val header = request.header[Connection]
    header.exists(_.hasClose) || (request.protocol == HttpProtocols.`HTTP/1.0` && !header.exists(_.hasKeepAlive))
  }

  def of(request: HttpRequest): Option[ConnectionEnd] = RequestAttributes.get(request, Key)

  def of(request: ServerRequest): Option[ConnectionEnd] = request.underlying match {
    case context: RequestContext => of(context.request)
    case _                       => None
  }
}
