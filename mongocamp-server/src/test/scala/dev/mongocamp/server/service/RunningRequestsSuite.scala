package dev.mongocamp.server.service

import dev.mongocamp.server.RunningRequests
import java.net.Socket
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.ContentTypes
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.model.ResponseEntity
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.DurationLong
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.Await
import scala.concurrent.Future
import scala.concurrent.Promise

class RunningRequestsSuite extends munit.FunSuite {
  implicit private lazy val system: ActorSystem = ActorSystem("running-requests-test")
  import scala.concurrent.ExecutionContext.Implicits.global

  override def afterAll(): Unit = Await.result(system.terminate(), 10.seconds)

  private def send(running: RunningRequests, route: Route): Future[HttpResponse] = Route.toFunction(running.count(route)).apply(HttpRequest())

  test("the end waits for a running request and refuses new ones") {
    val running   = new RunningRequests()
    val answer    = Promise[String]()
    val request   = send(running, complete(answer.future))
    val stop      = Future(running.stop(10.seconds))
    def isRefused = Await.result(send(running, complete("new")), 5.seconds).status == StatusCodes.ServiceUnavailable
    assert(Iterator.continually { Thread.sleep(20); isRefused }.take(250).contains(true))
    assert(!stop.isCompleted)
    answer.success("done")
    assertEquals(Await.result(request, 5.seconds).status, StatusCodes.OK)
    assert(Await.result(stop, 5.seconds))
  }

  test("the end waits for a download until it is sent completely") {
    val running = new RunningRequests()
    val rest    = Promise[ByteString]()
    val data    = Source.single(ByteString("a")).concat(Source.future(rest.future))
    val entity  = HttpEntity.Default(ContentTypes.`application/octet-stream`, 2, data)
    val answer  = Await.result(send(running, complete(HttpResponse(entity = entity))), 5.seconds)
    assertEquals(answer.entity.contentLengthOption, Some(2L))
    val body = answer.entity.dataBytes.runWith(Sink.fold(ByteString.empty)(_ ++ _))
    val stop = Future(running.stop(10.seconds))
    Thread.sleep(300)
    assert(!stop.isCompleted)
    rest.success(ByteString("b"))
    assertEquals(Await.result(body, 5.seconds).utf8String, "ab")
    assert(Await.result(stop, 5.seconds))
  }

  test("a request that failed or was rejected is done, one that never ends does not stop the end") {
    val running = new RunningRequests()
    Await.ready(send(running, _ => throw new IllegalStateException("test")), 5.seconds)
    Await.ready(send(running, reject), 5.seconds)
    assert(running.stop(1.second))
    val blocked = new RunningRequests()
    send(blocked, complete(Promise[String]().future))
    assert(!blocked.stop(300.millis))
  }

  private val MegaByte = 1024 * 1024

  // reads the answer slowly over a real connection while the server is stopped, returns how long the server waited
  private def stopWithSlowClient(entity: ResponseEntity, size: Int): FiniteDuration = {
    val running = new RunningRequests()
    val binding = Await.result(Http().newServerAt("localhost", 0).bindFlow(running.count(complete(HttpResponse(entity = entity)))), 5.seconds)
    val socket  = new Socket()
    socket.setReceiveBufferSize(16 * 1024)
    socket.setSoTimeout(5000)
    try {
      socket.connect(binding.localAddress)
      socket.getOutputStream.write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes)
      val in       = socket.getInputStream
      var received = in.readNBytes(1000).length
      val start    = System.nanoTime()
      val finish = Future {
        running.finish(() => Some(binding), 8.seconds)
        (System.nanoTime() - start).nanos
      }
      while (received < size) {
        Thread.sleep(100)
        val part = in.readNBytes(Math.min(MegaByte, size - received)).length
        assert(part > 0, s"the connection was closed after $received bytes of ${entity.getClass.getSimpleName}")
        received += part
      }
      Await.result(finish, 10.seconds)
    }
    finally socket.close()
  }

  test("a slow client gets the whole answer, also of an answer that is in the memory") {
    val data   = ByteString(new Array[Byte](20 * MegaByte))
    val strict = HttpEntity.Strict(ContentTypes.`application/octet-stream`, data)
    val download = HttpEntity.Default(
      ContentTypes.`application/octet-stream`,
      data.length.toLong,
      Source.fromIterator(
        () => data.grouped(64 * 1024)
      )
    )
    val chunked = HttpEntity.Chunked.fromData(
      ContentTypes.`application/octet-stream`,
      Source.fromIterator(
        () => data.grouped(64 * 1024)
      )
    )
    List(strict, download, chunked).foreach {
      entity =>
        val waited = stopWithSlowClient(entity, data.length)
        assert(waited > 1.second && waited < 8.seconds, s"$waited for ${entity.getClass.getSimpleName}")
    }
  }

  test("a client that leaves does not delay the end") {
    val running = new RunningRequests()
    val endless = HttpEntity.Chunked.fromData(ContentTypes.`application/octet-stream`, Source.repeat(ByteString(new Array[Byte](1024))))
    val binding = Await.result(Http().newServerAt("localhost", 0).bindFlow(running.count(complete(HttpResponse(entity = endless)))), 5.seconds)
    val socket  = new Socket("localhost", binding.localAddress.getPort)
    socket.getOutputStream.write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes)
    assertEquals(socket.getInputStream.readNBytes(5000).length, 5000)
    assert(!running.stop(300.millis))
    socket.close()
    assert(running.stop(5.seconds))
    running.finish(() => Some(binding), 5.seconds)
  }
}
