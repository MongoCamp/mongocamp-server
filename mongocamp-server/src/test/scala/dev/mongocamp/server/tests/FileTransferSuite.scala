package dev.mongocamp.server.tests

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.file.TransferBudget
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.client.api.FileApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import dev.mongocamp.server.ActorHandler
import dev.mongocamp.server.ConnectionEnd
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.net.Socket
import java.net.URI
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.{ HttpRequest => PekkoRequest }
import org.apache.pekko.http.scaladsl.model.{ HttpResponse => PekkoResponse }
import org.apache.pekko.stream.scaladsl.Flow
import org.apache.pekko.stream.scaladsl.Keep
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.jdk.FutureConverters.CompletionStageOps

// a budget with place for one large and one small transfer, held by the tests
class FileTransferSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val bucket      = "sample-files"
  private val largest     = 1024L * 1024
  private lazy val client = HttpClient.newHttpClient()
  private lazy val fileId = executeRequestToResponse(FileApi().listFiles("", "", adminBearerToken, "")(bucket)).head._id

  private def newBudget() = new TransferBudget(largest, largest, 10)

  private lazy val formerBudgets = (FileTransfers.uploads, FileTransfers.downloads)
  private lazy val formerWait    = ConfigurationService.getConfigValue[Any](DefaultConfigurations.ConfigKeyFileTransferWaitDefault).toString

  override def beforeAll(): Unit = {
    super.beforeAll()
    formerBudgets
    formerWait
  }

  override def beforeEach(context: BeforeEach): Unit = {
    FileTransfers.uploads = newBudget()
    FileTransfers.downloads = newBudget()
    waitDefault("200ms")
  }

  override def afterAll(): Unit = {
    FileTransfers.uploads = formerBudgets._1
    FileTransfers.downloads = formerBudgets._2
    waitDefault(formerWait)
    super.afterAll()
  }

  private def waitDefault(duration: String): Unit =
    ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyFileTransferWaitDefault, duration)

  /** Both parts of the budget are taken. */
  private def fill(budget: TransferBudget): List[TransferBudget#Reservation] = {
    val held = List(budget.reserve(largest, 1.second), budget.reserve(largest / 4, 1.second))
    assertEquals(budget.state.running, 2)
    held
  }

  private def request(path: String): HttpRequest.Builder =
    HttpRequest.newBuilder(URI.create(TestServer.serverBaseUrl + path)).header("Authorization", s"Bearer $adminBearerToken")

  private def send(request: HttpRequest): Future[HttpResponse[String]] = client.sendAsync(request, BodyHandlers.ofString()).asScala

  private def download(query: String = ""): Future[HttpResponse[String]] = send(request(s"/mongodb/buckets/$bucket/files/$fileId/file$query").build())

  private def form(bytes: Int): String =
    s"--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"transfer.txt\"\r\nContent-Type: text/plain\r\n\r\n${"x" * bytes}\r\n" +
      "--b\r\nContent-Disposition: form-data; name=\"metaData\"\r\n\r\n{}\r\n--b--\r\n"

  private def upload(query: String = "", bytes: Int = 100, authorization: Option[String] = None): Future[HttpResponse[String]] =
    send(
      authorization
        .foldLeft(request(s"/mongodb/buckets/transfer-test/files$query"))(
          (r, value) => r.setHeader("Authorization", value)
        )
        .header("Content-Type", "multipart/form-data; boundary=b")
        .PUT(HttpRequest.BodyPublishers.ofString(form(bytes)))
        .build()
    )

  private def result[T](future: Future[T]): T = Await.result(future, 20.seconds)

  private def eventually(what: => String)(condition: => Boolean): Unit = {
    val end = System.currentTimeMillis() + 15000
    while (!condition && System.currentTimeMillis() < end) Thread.sleep(20)
    assert(condition, what)
  }

  private def assertFree(budget: TransferBudget): Unit = eventually(budget.state.toString)(budget.state.running == 0 && budget.state.reservedBytes == 0)

  private def assertRefused(response: HttpResponse[String]): Unit = {
    assertEquals(response.statusCode(), 503, response.body())
    assertEquals(response.headers().firstValue("Retry-After").orElse(""), "10")
    assertEquals(response.headers().firstValue("x-error-code").orElse(""), "5034")
  }

  test("a download is refused after FILE_TRANSFER_WAIT_DEFAULT, with wait=true it waits longer") {
    val held = fill(FileTransfers.downloads)
    assertRefused(result(download()))
    val patient = download("?wait=true")
    eventually("the download does not wait")(FileTransfers.downloads.state.waiting == 1)
    Thread.sleep(500)
    assert(!patient.isCompleted)
    held.foreach(_.release())
    assertEquals(result(patient).statusCode(), 200)
    assertFree(FileTransfers.downloads)
  }

  test("an upload is refused after FILE_TRANSFER_WAIT_DEFAULT, with wait=true it waits longer") {
    val held = fill(FileTransfers.uploads)
    assertRefused(result(upload()))
    // a browser of another origin can read the answer only with these headers
    val fromBrowser = result(
      send(
        request("/mongodb/buckets/transfer-test/files")
          .header("Origin", "http://localhost:8080")
          .header("Content-Type", "multipart/form-data; boundary=b")
          .PUT(HttpRequest.BodyPublishers.ofString(form(100)))
          .build()
      )
    )
    assertRefused(fromBrowser)
    assert(fromBrowser.headers().firstValue("Access-Control-Allow-Origin").isPresent, fromBrowser.headers().toString)
    val patient = upload("?wait=true")
    eventually("the upload does not wait")(FileTransfers.uploads.state.waiting == 1)
    Thread.sleep(500)
    assert(!patient.isCompleted)
    held.foreach(_.release())
    assertEquals(result(patient).statusCode(), 200)
    assertFree(FileTransfers.uploads)
    // a body that is not in the memory as a whole
    assertEquals(result(upload(bytes = 3000000)).statusCode(), 200)
    assertFree(FileTransfers.uploads)
  }

  test("who has no rights and who gets no content takes no place") {
    fill(FileTransfers.uploads)
    fill(FileTransfers.downloads)
    assertEquals(result(upload(authorization = Some("Bearer wrong"))).statusCode(), 401)
    val refusedBefore = FileTransfers.downloads.state.refused
    val known         = result(send(request(s"/mongodb/buckets/$bucket/files/$fileId/file").header("If-None-Match", "*").build()))
    assertEquals(known.statusCode(), 304)
    assertEquals((FileTransfers.uploads.state.refused, FileTransfers.downloads.state.refused), (0L, refusedBefore))
  }

  test("wait has to be a boolean") {
    assertEquals(result(download("?wait=unlimited")).statusCode(), 400)
    assertEquals(result(upload("?wait=unlimited")).statusCode(), 400)
    assertFree(FileTransfers.uploads)
  }

  test("a cancelled upload gives its place back, while it runs and while it waits") {
    val first = beginUpload()
    eventually("the upload does not run")(FileTransfers.uploads.state.running == 1)
    val second = beginUpload()
    eventually("the upload does not wait")(FileTransfers.uploads.state.waiting == 1)
    second.close()
    first.close()
    assertFree(FileTransfers.uploads)
    eventually("the upload still waits")(FileTransfers.uploads.state.waiting == 0)
  }

  private def beginUpload(): Socket = {
    val uri    = URI.create(TestServer.serverBaseUrl)
    val socket = new Socket(uri.getHost, uri.getPort)
    val head = s"PUT /mongodb/buckets/transfer-test/files?wait=true HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer $adminBearerToken\r\n" +
      "Content-Type: multipart/form-data; boundary=b\r\nContent-Length: 50000000\r\n\r\n"
    socket.getOutputStream.write((head + form(200000).take(150000)).getBytes("UTF-8"))
    socket.getOutputStream.flush()
    socket
  }

  private def beginDownload(headers: String = ""): Socket = {
    val uri    = URI.create(TestServer.serverBaseUrl)
    val socket = new Socket(uri.getHost, uri.getPort)
    socket.setSoTimeout(15000)
    socket.getOutputStream.write(
      s"GET /mongodb/buckets/$bucket/files/$fileId/file?wait=true HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer $adminBearerToken\r\n$headers\r\n"
        .getBytes("UTF-8")
    )
    socket.getOutputStream.flush()
    socket
  }

  // the end of an upload is behind its data, which nobody reads before its turn: it leaves the queue then, see the cancelled upload
  test("who leaves while waiting for a download gives the place in the queue back at once") {
    fill(FileTransfers.downloads)
    val waitingDownload = beginDownload()
    eventually("the download does not wait")(FileTransfers.downloads.state.waiting == 1)
    waitingDownload.close()
    eventually("the download still waits")(FileTransfers.downloads.state.waiting == 0)
  }

  test("a client that wants no further request on the connection still waits for its answer") {
    val held     = fill(FileTransfers.downloads)
    val download = beginDownload("Connection: close\r\n")
    eventually("the download does not wait")(FileTransfers.downloads.state.waiting == 1)
    Thread.sleep(500)
    assertEquals(FileTransfers.downloads.state.waiting, 1)
    held.foreach(_.release())
    assert(new String(download.getInputStream.readAllBytes(), "UTF-8").startsWith("HTTP/1.1 200"))
    assertFree(FileTransfers.downloads)
  }

  test("a few bytes of a file need the memory for a piece of the storage") {
    assertEquals(result(upload("?fileName=parts.bin", bytes = 3000000)).statusCode(), 200)
    val file = executeRequestToResponse(FileApi().listFiles("", "", adminBearerToken, "")("transfer-test")).find(_.filename == "parts.bin").get._id
    // the part for small transfers has place for 100 bytes, but not for a piece
    FileTransfers.downloads.reserve(largest, 1.second)
    FileTransfers.downloads.reserve(1000, 1.second)
    assertRefused(result(send(request(s"/mongodb/buckets/transfer-test/files/$file/file").header("Range", "bytes=0-0").build())))
  }

  test("an export needs memory like a download") {
    val held = fill(FileTransfers.downloads)
    val path = "/mongodb/collections/accounts/documents/export"
    assertRefused(result(send(request(path).build())))
    val patient = send(request(path + "?wait=true").build())
    eventually("the export does not wait")(FileTransfers.downloads.state.waiting == 1)
    held.foreach(_.release())
    val answer = result(patient)
    assertEquals(answer.statusCode(), 200)
    assertEquals(answer.body().linesIterator.size, 100)
    assertFree(FileTransfers.downloads)
  }

  test("a download that nobody reads gives its place back, who reads it later waits for a new one") {
    val former = FileTransfers.maxTimeToStart
    FileTransfers.maxTimeToStart = 100.millis
    try {
      implicit val system: ActorSystem = ActorHandler.requestActorSystem
      val source                       = FileTransfers.download(Source.single(ByteString("text")), isPatient = true, None)
      assertEquals(FileTransfers.downloads.state.running, 1)
      assertFree(FileTransfers.downloads)
      val held    = fill(FileTransfers.downloads)
      val reading = source.runFold(ByteString.empty)(_ ++ _)
      eventually("the download does not wait")(FileTransfers.downloads.state.waiting == 1)
      held.foreach(_.release())
      assertEquals(result(reading).utf8String, "text")
      assertFree(FileTransfers.downloads)
      // one that is read keeps its place beyond this time
      FileTransfers.download(Source.single(ByteString("text")).concat(Source.never), isPatient = true, None).to(Sink.ignore).run()
      Thread.sleep(400)
      assertEquals(FileTransfers.downloads.state.running, 1)
    }
    finally FileTransfers.maxTimeToStart = former
  }

  test("a finished download is not kept in memory by its timer") {
    implicit val system: ActorSystem                  = ActorHandler.requestActorSystem
    def download()                                    = FileTransfers.download(Source.single(ByteString("text")), isPatient = true, None)
    def read(source: Source[ByteString, Any]): String = result(source.runFold(ByteString.empty)(_ ++ _)).utf8String
    val before                                        = TransferBudget.pendingTimers
    (1 to 50).foreach(
      _ => assertEquals(read(download()), "text")
    )
    assert(TransferBudget.pendingTimers <= before, s"${TransferBudget.pendingTimers} timers, $before before")
    val unread = download()
    assert(TransferBudget.pendingTimers > 0)
    read(unread)
    assertFree(FileTransfers.downloads)
  }

  test("an upload that was ended does not start") {
    val slot = new FileTransfers.UploadSlot(Some(100), isPatient = true)
    slot.end()
    intercept[IllegalStateException](result(slot.start()))
    assertFree(FileTransfers.uploads)
  }

  test("a cancelled download gives its place back") {
    assertEquals(result(upload("?fileName=large.bin", bytes = 30000000)).statusCode(), 200)
    val large = executeRequestToResponse(FileApi().listFiles("", "", adminBearerToken, "")("transfer-test")).find(_.filename == "large.bin").get._id
    val body  = result(client.sendAsync(request(s"/mongodb/buckets/transfer-test/files/$large/file").build(), BodyHandlers.ofInputStream()).asScala).body()
    body.readNBytes(1000)
    assertEquals(FileTransfers.downloads.state.running, 1)
    body.close()
    assertFree(FileTransfers.downloads)
  }

  test("a download of a part of a file takes the memory for the part and one piece of the storage") {
    implicit val system: ActorSystem = ActorHandler.requestActorSystem
    val piece                        = 256L * 1024
    val content                      = FileContent(10, "text/plain", Source.single(ByteString("0123456789")))
    List(1000000L -> (10 + piece), 100L -> 100L).foreach {
      case (fileLength, expected) =>
        val download = FileTransfers.download(content, fileLength, false)
        assertEquals(FileTransfers.downloads.state.reservedBytes, expected)
        Await.result(download.source.runWith(Sink.ignore), 10.seconds)
        assertFree(FileTransfers.downloads)
    }
  }

  test("a download whose connection ended before it started sends nothing") {
    implicit val system: ActorSystem = ActorHandler.requestActorSystem
    val received                     = Promise[PekkoRequest]()
    val handler = Flow[PekkoRequest].map {
      request =>
        received.success(request)
        PekkoResponse()
    }
    val (client, done) = Source.queue[PekkoRequest](1).via(ConnectionEnd.watch(handler)).toMat(Sink.ignore)(Keep.both).run()
    client.offer(PekkoRequest())
    val connection = ConnectionEnd.of(Await.result(received.future, 10.seconds))
    val content    = FileContent(10, "text/plain", Source.single(ByteString("0123456789")))
    val download   = FileTransfers.download(content, 10, false, connection)
    client.complete()
    Await.result(done, 10.seconds)
    assertFree(FileTransfers.downloads)
    val sent = Await.ready(download.source.runWith(Sink.ignore), 10.seconds).value.get
    assert(sent.isFailure, sent.toString)
    assertFree(FileTransfers.downloads)
  }
}
