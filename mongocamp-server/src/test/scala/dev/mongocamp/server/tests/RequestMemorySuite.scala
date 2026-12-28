package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.file.TransferBudget
import dev.mongocamp.server.file.TransferState
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import dev.mongocamp.server.ActorHandler
import dev.mongocamp.server.ConnectionEnd
import io.circe.parser.parse
import java.io.ByteArrayInputStream
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublisher
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.net.Socket
import java.net.URI
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.{ HttpRequest => PekkoRequest }
import org.apache.pekko.http.scaladsl.model.{ HttpResponse => PekkoResponse }
import org.apache.pekko.http.scaladsl.model.ContentTypes
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.RequestEntity
import org.apache.pekko.http.scaladsl.model.Uri
import org.apache.pekko.stream.scaladsl.Flow
import org.apache.pekko.stream.scaladsl.Keep
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.mongodb.scala.bson.collection.immutable.Document
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.jdk.FutureConverters.CompletionStageOps

class RequestMemorySuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val collection  = "request-memory"
  private val documents   = 1500
  private val text        = "x" * 1000
  private val total       = 100L * 1024 * 1024
  private lazy val client = HttpClient.newHttpClient()

  private def set(key: String, value: String): Unit = ConfigurationService.updateConfig(key, value)

  private lazy val formerBudgets = (RequestMemory.bodies, RequestMemory.objects)
  private lazy val formerWait    = ConfigurationService.getConfigValue[Any](DefaultConfigurations.ConfigKeyFileTransferWaitDefault).toString

  override def beforeAll(): Unit = {
    super.beforeAll()
    formerBudgets
    formerWait
    val dao = MongoDatabase.databaseProvider.dao(collection)
    dao.drop().result()
    dao
      .insertMany(
        (1 to documents).map(
          i => Document("_id" -> i, "text" -> text)
        )
      )
      .result()
  }

  override def beforeEach(context: BeforeEach): Unit = {
    RequestMemory.bodies = RequestMemory.budget(total, 10)
    RequestMemory.objects = RequestMemory.budget(total, 10)
    set(DefaultConfigurations.ConfigKeyFileTransferWaitDefault, "200ms")
  }

  override def afterAll(): Unit = {
    RequestMemory.bodies = formerBudgets._1
    RequestMemory.objects = formerBudgets._2
    set(DefaultConfigurations.ConfigKeyFileTransferWaitDefault, formerWait)
    MongoDatabase.databaseProvider.dao(collection).drop().result()
    super.afterAll()
  }

  private def fill(budget: TransferBudget): List[TransferBudget#Reservation] = {
    val held = List(budget.reserve(total, 1.second))
    assertEquals(budget.state, TransferState(1, 0, 0, total))
    held
  }

  private def request(path: String): HttpRequest.Builder =
    HttpRequest
      .newBuilder(URI.create(TestServer.serverBaseUrl + path))
      .header("Authorization", s"Bearer $adminBearerToken")
      .header("Content-Type", "application/json")

  private def send(request: HttpRequest.Builder): Future[HttpResponse[String]] = client.sendAsync(request.build(), BodyHandlers.ofString()).asScala

  private def result[T](future: Future[T]): T = Await.result(future, 20.seconds)

  private def page(rows: Int, query: String = ""): Future[HttpResponse[String]] =
    send(request(s"/mongodb/collections/$collection/documents?sort=_id&rowsPerPage=$rows$query"))

  private def aggregate(rows: Int, query: String = ""): Future[HttpResponse[String]] =
    send(
      request(s"/mongodb/collections/$collection/aggregate?rowsPerPage=$rows$query")
        .POST(BodyPublishers.ofString("""{"pipeline":[{"stage":"sort","value":{"_id":1}}],"allowDiskUse":false}"""))
    )

  private def json(bytes: Int): String = s"""{"text":"${"x" * bytes}"}"""

  private def insert(body: BodyPublisher, query: String = "", authorization: Option[String] = None): Future[HttpResponse[String]] = {
    val put = request(s"/mongodb/collections/$collection-bodies/documents$query").PUT(body)
    send(authorization.fold(put)(put.setHeader("Authorization", _)))
  }

  private def chunked(body: String): BodyPublisher = BodyPublishers.ofInputStream(
    () => new ByteArrayInputStream(body.getBytes)
  )

  private def eventually(what: => String)(condition: => Boolean): Unit = {
    val end = System.currentTimeMillis() + 15000
    while (!condition && System.currentTimeMillis() < end) Thread.sleep(20)
    assert(condition, what)
  }

  private def assertFree(budget: TransferBudget): Unit = eventually(budget.state.toString)(budget.state.running == 0 && budget.state.reservedBytes == 0)

  private def assertRefused(response: HttpResponse[String]): Unit = {
    assertEquals(response.statusCode(), 503, response.body().take(300))
    assertEquals(response.headers().firstValue("Retry-After").orElse(""), "10")
    assertEquals(response.headers().firstValue("x-error-code").orElse(""), "5035")
  }

  private def ids(response: HttpResponse[String]): Vector[Int] = {
    assertEquals(response.statusCode(), 200, response.body().take(300))
    parse(response.body()).toOption.flatMap(_.asArray).get.map(_.hcursor.get[Int]("_id").toOption.get)
  }

  List[(String, (Int, String) => Future[HttpResponse[String]])](
    "list" -> page,
    "after" -> (
      (rows, query) => page(rows, s"&after=$query")
    ),
    "aggregation" -> aggregate
  ).foreach {
    case (name, read) =>
      test(s"$name: a large page waits for memory, a small one does not") {
        val held = fill(RequestMemory.objects)
        assertEquals(ids(result(read(20, ""))), (1 to 20).toVector)
        assertRefused(result(read(1000, "")))
        val patient = read(1000, "&wait=true")
        eventually("the page does not wait")(RequestMemory.objects.state.waiting == 1)
        Thread.sleep(500)
        assert(!patient.isCompleted)
        held.foreach(_.release())
        val response = result(patient)
        assertEquals(ids(response), (1 to 1000).toVector)
        assertEquals(response.headers().firstValue("x-pagination-count-rows").orElse(""), documents.toString)
        assertFree(RequestMemory.objects)
        assertEquals(ids(result(read(5000, ""))), (1 to documents).toVector)
        assertFree(RequestMemory.objects)
      }

      test(s"$name: a page with more than PAGING_MAX_BYTES is a 400") {
        try {
          set(DefaultConfigurations.ConfigKeyPagingMaxBytes, "500000")
          val refused = result(read(1000, ""))
          assertEquals(refused.statusCode(), 400, refused.body().take(300))
          assert(refused.body().contains("PAGING_MAX_BYTES"), refused.body().take(300))
          assertEquals(ids(result(read(400, ""))).size, 400)
          assertFree(RequestMemory.objects)
        }
        finally set(DefaultConfigurations.ConfigKeyPagingMaxBytes, "0")
      }
  }

  List[(String, String => BodyPublisher)]("with a length" -> (BodyPublishers.ofString(_)), "without a length" -> chunked).foreach {
    case (name, publisher) =>
      test(s"a large body $name waits for memory, a small one does not") {
        val held = fill(RequestMemory.bodies)
        assertEquals(result(insert(publisher(json(1000)))).statusCode(), 200)
        assertRefused(result(insert(publisher(json(1000000)))))
        val patient = insert(publisher(json(1000000)), "?wait=true")
        eventually("the body does not wait")(RequestMemory.bodies.state.waiting == 1)
        Thread.sleep(300)
        assert(!patient.isCompleted)
        held.foreach(_.release())
        assertEquals(result(patient).statusCode(), 200)
        assertFree(RequestMemory.bodies)
        assertFree(RequestMemory.objects)
      }

      test(s"a large body $name is received and then waits for the memory of its objects") {
        val held = fill(RequestMemory.objects)
        assertRefused(result(insert(publisher(json(1000000)))))
        val patient = insert(publisher(json(1000000)), "?wait=true")
        eventually("the body does not wait")(RequestMemory.objects.state.waiting == 1)
        assertEquals(RequestMemory.bodies.state.running, 1)
        held.foreach(_.release())
        assertEquals(result(patient).statusCode(), 200)
        assertFree(RequestMemory.bodies)
        assertFree(RequestMemory.objects)
      }
  }

  // The server refuses the body while it is sent and closes the connection. A client that still writes can get a broken pipe instead of the answer, so nothing
  // is sent here after the byte that is too much.
  private def statusOfUnfinished(lengthHeader: String, body: Iterator[Array[Byte]]): String = {
    val uri    = URI.create(TestServer.serverBaseUrl)
    val socket = new Socket(uri.getHost, uri.getPort)
    try {
      socket.setSoTimeout(20000)
      val out = socket.getOutputStream
      out.write(
        s"PUT /mongodb/collections/$collection-bodies/documents HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer $adminBearerToken\r\nContent-Type: application/json\r\n$lengthHeader\r\n\r\n".getBytes
      )
      body.foreach(out.write)
      out.flush()
      new String(socket.getInputStream.readNBytes(12))
    }
    finally socket.close()
  }

  test("a body with a length of more than 8 MB is refused before it is sent") {
    assertEquals(statusOfUnfinished(s"Content-Length: ${8 * 1024 * 1024 + 1}", Iterator.empty), "HTTP/1.1 413")
    assertFree(RequestMemory.bodies)
  }

  test("a body without a length is refused as soon as it has more than 8 MB") {
    val chunk = ("10000\r\n" + "x" * 65536 + "\r\n").getBytes
    assertEquals(statusOfUnfinished("Transfer-Encoding: chunked", Iterator.fill(8 * 16 + 1)(chunk)), "HTTP/1.1 413")
    assertFree(RequestMemory.bodies)
  }

  test("a large body of a client without rights takes no memory") {
    fill(RequestMemory.bodies)
    assertEquals(result(insert(BodyPublishers.ofString(json(1000000)), authorization = Some("Bearer wrong"))).statusCode(), 401)
    assertEquals(RequestMemory.bodies.state.refused, 0L)
  }

  test("one that is too large for its part runs alone, a smaller size makes place again") {
    val budget = RequestMemory.budget(1000, 10)
    val large  = budget.reserve(1000, 1.second)
    val small  = budget.reserve(100, 5.seconds)
    assertEquals(budget.state, TransferState(1, 1, 0, 1000))
    large.resize(700)
    result(small.granted)
    assertEquals(budget.state, TransferState(2, 0, 0, 800))
    large.release()
    small.release()
    assertEquals(budget.state, TransferState(0, 0, 0, 0))
  }

  test("a large filter and a large page do not wait for each other") {
    val ids     = (1 to 60000).mkString(",")
    val request = this.request(s"/mongodb/collections/$collection/documents?rowsPerPage=1000&count=none")
    val find    = request.POST(BodyPublishers.ofString(s"""{"filter":{"_id":{"$$in":[$ids]}},"sort":{"_id":1},"projection":{}}"""))
    val answers = (1 to 5).map(
      _ => send(find)
    )
    answers.foreach(
      answer => assertEquals(this.ids(result(answer)).size, 1000)
    )
    assertFree(RequestMemory.bodies)
    assertFree(RequestMemory.objects)
  }

  test("a client that goes away gives the memory of its answer back") {
    // more than the buffers of the connection
    val large = MongoDatabase.databaseProvider.dao(s"$collection-large")
    large
      .insertMany(
        (1 to 20).map(
          i => Document("_id" -> i, "text" -> "x" * 2000000)
        )
      )
      .result()
    set(DefaultConfigurations.ConfigKeyPagingMaxBytes, "50000000")
    val uri    = URI.create(TestServer.serverBaseUrl)
    val socket = new Socket(uri.getHost, uri.getPort)
    socket.getOutputStream.write(
      s"GET /mongodb/collections/$collection-large/documents?rowsPerPage=20 HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer $adminBearerToken\r\n\r\n".getBytes
    )
    assertEquals(new String(socket.getInputStream.readNBytes(12)), "HTTP/1.1 200")
    // the answer is ready, now only its own bytes count
    val reserved = RequestMemory.objects.state.reservedBytes
    assert(reserved > 40000000 && reserved < 41000000, reserved.toString)
    Thread.sleep(300)
    assertEquals(RequestMemory.objects.state.running, 1)
    socket.close()
    assertFree(RequestMemory.objects)
    set(DefaultConfigurations.ConfigKeyPagingMaxBytes, "0")
    large.drop().result()
  }

  private val threshold = RequestMemory.Threshold.toInt

  test("a request whose connection ends gives its memory back and takes no more") {
    implicit val system: ActorSystem = ActorHandler.requestActorSystem
    val received                     = Promise[PekkoRequest]()
    val handler = Flow[PekkoRequest].map {
      request =>
        received.success(request)
        PekkoResponse()
    }
    val (client, _) = Source.queue[PekkoRequest](1).via(ConnectionEnd.watch(handler)).toMat(Sink.ignore)(Keep.both).run()
    client.offer(PekkoRequest())
    val memory = RequestMemory.of(result(received.future))
    result(memory.reserveAnswer(1024 * 1024))
    assertEquals(RequestMemory.objects.state.running, 1)
    client.complete()
    assertFree(RequestMemory.objects)
    // a page that grows after the end
    intercept[IllegalStateException](new RequestMemory(None, false) { end() }.reserveAnswer(1024 * 1024))
    assertFree(RequestMemory.objects)
  }

  test("a body of a known length takes memory only above the threshold") {
    val memory                                      = RequestMemory.of(PekkoRequest())
    def isUnchanged(entity: RequestEntity): Boolean = memory.prepare(PekkoRequest(entity = entity)).entity eq entity
    def strict(length: Int)                         = HttpEntity.Strict(ContentTypes.`application/json`, ByteString(new Array[Byte](length)))
    def streamed(length: Int) = HttpEntity.Default(ContentTypes.`application/json`, length, Source.single(ByteString(new Array[Byte](length))))
    assert(isUnchanged(strict(threshold)))
    assert(!isUnchanged(strict(threshold + 1)))
    assert(isUnchanged(streamed(threshold)))
    assert(!isUnchanged(streamed(threshold + 1)))
  }

  test("a body without a length takes memory when it gets larger than the threshold") {
    implicit val system: ActorSystem = ActorHandler.requestActorSystem
    def receive(parts: Int*): (RequestMemory, (Int, Int)) = {
      val data = Source(
        parts.toList.map(
          length => ByteString(new Array[Byte](length))
        )
      )
      val entity = HttpEntity.Chunked.fromData(ContentTypes.`application/json`, data)
      val memory = RequestMemory.of(PekkoRequest())
      result(memory.prepare(PekkoRequest(entity = entity)).entity.dataBytes.runWith(Sink.ignore))
      (memory, (RequestMemory.bodies.state.running, RequestMemory.objects.state.running))
    }
    val (small, atThreshold) = receive(threshold)
    assertEquals(atThreshold, (0, 0))
    small.end()
    // the threshold is passed by the second part
    val (large, above) = receive(threshold, 1)
    assertEquals(above, (1, 1))
    large.end()
    assertFree(RequestMemory.bodies)
    assertFree(RequestMemory.objects)
  }

  test("only wait=true lets a request wait longer") {
    def waitOf(query: String) = RequestMemory.of(PekkoRequest(uri = Uri(s"/path$query"))).longestWait
    assertEquals(waitOf(""), 200.millis)
    assertEquals(waitOf("?wait=false"), 200.millis)
    assertEquals(waitOf("?other=true"), 200.millis)
    assert(waitOf("?wait=true") > 200.millis)
  }

  test("a page can have PAGING_MAX_BYTES, not more") {
    set(DefaultConfigurations.ConfigKeyPagingMaxBytes, "1000")
    try {
      RequestMemory.checkPage(1000)
      assertEquals(intercept[MongoCampException](RequestMemory.checkPage(1001)).statusCode.code, 400)
    }
    finally set(DefaultConfigurations.ConfigKeyPagingMaxBytes, "0")
  }

  test("closing refuses who waits for memory") {
    val budgets = List(RequestMemory.bodies, RequestMemory.objects)
    val held    = budgets.map(_.reserve(total, 1.minute))
    val waiting = budgets.map(_.reserve(total, 1.minute))
    RequestMemory.close()
    waiting.foreach(
      reservation => assert(reservation.granted.value.exists(_.isFailure), reservation.granted.value.toString)
    )
    held.foreach(_.release())
  }
}
