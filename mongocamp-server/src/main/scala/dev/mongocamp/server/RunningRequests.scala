package dev.mongocamp.server

import com.typesafe.scalalogging.LazyLogging
import java.util.concurrent.atomic.AtomicInteger
import org.apache.pekko.http.scaladsl.model.headers.Connection
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.model.ResponseEntity
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.RouteResult
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.stream.scaladsl.Source
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.control.NonFatal

/** Counts the running requests for the end of the server. Pekko only waits until an answer begins and cuts a download or export that is still sent. */
private[server] class RunningRequests extends LazyLogging {
  private val LargeAnswer       = 256 * 1024
  private val PieceSize         = 64 * 1024
  private val requests          = new AtomicInteger()
  private val downloads         = new AtomicInteger()
  @volatile private var stopped = false

  def count(route: Route): Route = context =>
    if (stopped) {
      context.complete(HttpResponse(StatusCodes.ServiceUnavailable, List(Connection("close"))))
    }
    else {
      requests.incrementAndGet()
      val result =
        try route(context)
        catch {
          case NonFatal(e) => Future.failed(e)
        }
      result
        .map {
          case RouteResult.Complete(response) => RouteResult.Complete(response.withEntity(countDownload(response.entity)))
          case rejected                       => rejected
        }(using ExecutionContext.parasitic)
        .andThen(
          _ => requests.decrementAndGet()
        )(using ExecutionContext.parasitic)
    }

  /** Takes no more connections, waits for the running requests and closes the connections if some still run after `maxWait`. */
  def finish(binding: () => Option[Http.ServerBinding], maxWait: FiniteDuration): Unit = {
    val end     = maxWait.fromNow
    val wasIdle = isIdle
    stopped = true
    binding().foreach(
      server => attempt(Await.ready(server.unbind(), 2.seconds))
    )
    if (!stop(end.timeLeft.max(0.seconds))) {
      logger.warn(s"some requests did not end within $maxWait, their connections are closed")
      binding().foreach(
        server => attempt(Await.ready(server.terminate(1.second), 3.seconds))
      )
    }
    // no terminate here: it drops the last bytes that are still on the way to a slow client
    else if (!wasIdle) {
      Thread.sleep(end.timeLeft.max(0.seconds).min(1.second).toMillis)
    }
  }

  private def attempt(step: => Any): Unit =
    try step
    catch {
      case NonFatal(e) => logger.warn(s"the connections were not closed: ${e.getMessage}", e)
    }

  /** Refuses new requests and waits until the running ones are answered completely, false if some still run after `maxWait`. */
  def stop(maxWait: FiniteDuration): Boolean = {
    stopped = true
    val end = System.nanoTime() + maxWait.toNanos
    // an answer begins to be sent shortly after its request is counted as done: only a second look is sure
    while (!(isIdle && { Thread.sleep(50); isIdle }) && System.nanoTime() < end)
      Thread.sleep(50)
    isIdle
  }

  private def isIdle: Boolean = requests.get() == 0 && downloads.get() == 0

  private def countDownload(entity: ResponseEntity): ResponseEntity = entity match {
    case default: HttpEntity.Default          => default.copy(data = counted(default.data))
    case chunked: HttpEntity.Chunked          => chunked.copy(chunks = counted(chunked.chunks))
    case delimited: HttpEntity.CloseDelimited => delimited.copy(data = counted(delimited.data))
    // sent in pieces, otherwise nobody knows when a slow client has it
    case strict: HttpEntity.Strict if strict.data.length > LargeAnswer =>
      HttpEntity.Default(
        strict.contentType,
        strict.data.length.toLong,
        counted(
          Source.fromIterator(
            () => strict.data.grouped(PieceSize)
          )
        )
      )
    case strict => strict
  }

  // counted when it is sent: the answer of a HEAD request never is
  private def counted[T](source: Source[T, Any]): Source[T, Any] = source.watchTermination() {
    (value, done) =>
      downloads.incrementAndGet()
      done.onComplete(
        _ => downloads.decrementAndGet()
      )(using ExecutionContext.parasitic)
      value
  }
}
