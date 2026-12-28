package dev.mongocamp.server.plugin.s3

import better.files.File
import com.sun.net.httpserver.HttpServer
import dev.mongocamp.server.exception.MongoCampException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.util.ByteString
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Promise
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.http.Abortable
import software.amazon.awssdk.http.AbortableInputStream
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectResponse
import software.amazon.awssdk.services.s3.S3Client
import sttp.model.StatusCode

class S3StorageSuite extends munit.FunSuite {

  private val Content = Array.tabulate[Byte](300000)(
    i => (i * 31).toByte
  )

  private def clientOf(port: Int): S3Client =
    S3Client
      .builder()
      .httpClient(UrlConnectionHttpClient.create())
      .region(Region.US_EAST_1)
      .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
      .endpointOverride(URI.create(s"http://127.0.0.1:$port"))
      .forcePathStyle(true)
      .build()

  test("downloads that S3 does not answer yet do not stop the other ones") {
    val waiting = new CountDownLatch(40)
    val answer  = new CountDownLatch(1)
    val server  = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor())
    server.createContext(
      "/",
      exchange => {
        if (exchange.getRequestURI.getPath.endsWith("slow")) {
          waiting.countDown()
          answer.await(60, TimeUnit.SECONDS)
        }
        exchange.sendResponseHeaders(200, Content.length)
        exchange.getResponseBody.write(Content)
        exchange.close()
      }
    )
    server.start()
    implicit val system: ActorSystem = ActorSystem("s3-storage")
    try {
      val client            = clientOf(server.getAddress.getPort)
      val storage           = new S3Storage(client, "bucket")
      def read(key: String) = storage.read(key).runWith(Sink.fold(ByteString.empty)(_ ++ _))
      val slow              = List.fill(40)(read("slow"))
      assert(waiting.await(20, TimeUnit.SECONDS), s"${waiting.getCount} downloads were not sent to S3")
      assertEquals(Await.result(read("fast"), 10.seconds), ByteString(Content))
      answer.countDown()
      slow.foreach(
        download => assertEquals(Await.result(download, 20.seconds), ByteString(Content))
      )
    }
    finally {
      answer.countDown()
      Await.result(system.terminate(), 20.seconds)
      server.stop(0)
    }
  }

  test("a client that goes ends the download from S3, the rest is not read") {
    val gone   = new CountDownLatch(1)
    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor())
    server.createContext(
      "/",
      exchange => {
        // without an end
        exchange.sendResponseHeaders(200, 0)
        try while (true) exchange.getResponseBody.write(Content)
        catch { case _: IOException => gone.countDown() }
      }
    )
    server.start()
    implicit val system: ActorSystem = ActorSystem("s3-storage-gone")
    try {
      val first = new S3Storage(clientOf(server.getAddress.getPort), "bucket").read("endless").runWith(Sink.head)
      assertEquals(Await.result(first, 10.seconds), ByteString(Content.take(64 * 1024)))
      assert(gone.await(10, TimeUnit.SECONDS), "S3 still sends the file")
    }
    finally {
      Await.result(system.terminate(), 20.seconds)
      server.stop(0)
    }
  }

  test("a file of more than 5 GiB is refused before the upload") {
    val file = File.newTemporaryFile()
    // no server at this port: a file that is not refused fails with an error of the client
    val storage = new S3Storage(clientOf(1), "bucket")
    def sizeOf(bytes: Long): Unit = {
      val access = new RandomAccessFile(file.toJava, "rw")
      // only the size, the file takes no space
      try access.setLength(bytes)
      finally access.close()
    }
    try {
      sizeOf(S3Storage.MaxObjectBytes + 1)
      assertEquals(intercept[MongoCampException](storage.put("large", file)).statusCode, StatusCode.PayloadTooLarge)
      sizeOf(S3Storage.MaxObjectBytes)
      intercept[SdkException](storage.put("large", file))
    }
    finally file.delete()
  }

  // the way the storage ends the answer of S3: "close" reads what is left, "abort" drops the connection
  private def endOfDownload(size: Int, chunks: Option[Int]): String = {
    val ended = Promise[String]()
    val client = new S3Client {
      override def serviceName(): String = "s3"
      override def close(): Unit         = ()
      override def getObject(request: GetObjectRequest): ResponseInputStream[GetObjectResponse] = {
        val content = new ByteArrayInputStream(new Array[Byte](size)) {
          override def close(): Unit = {
            ended.trySuccess("close")
            ()
          }
        }
        val abort: Abortable = () => {
          ended.trySuccess("abort")
          ()
        }
        new ResponseInputStream(GetObjectResponse.builder().build(), AbortableInputStream.create(content, abort))
      }
    }
    implicit val system: ActorSystem = ActorSystem("s3-storage-end")
    try {
      val source = new S3Storage(client, "bucket").read("key")
      Await.result(chunks.fold(source)(source.take(_)).runWith(Sink.ignore), 10.seconds)
      Await.result(ended.future, 10.seconds)
    }
    finally {
      Await.result(system.terminate(), 20.seconds)
      ()
    }
  }

  test("a download that was read to its end is closed, one that was not is aborted") {
    val chunk = 64 * 1024
    assertEquals(endOfDownload(100000, None), "close")
    assertEquals(endOfDownload(2 * chunk, None), "close")
    // more than the stream reads in advance (16 chunks), otherwise it can be at its end before the reader stops
    assertEquals(endOfDownload(100 * chunk, Some(1)), "abort")
  }

  test("a folder without files is cleared without a request to delete") {
    val requests = new CopyOnWriteArrayList[String]()
    val empty    = "<ListBucketResult><Name>bucket</Name><KeyCount>0</KeyCount><IsTruncated>false</IsTruncated></ListBucketResult>".getBytes
    val server   = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(
      "/",
      exchange => {
        requests.add(exchange.getRequestMethod)
        exchange.sendResponseHeaders(200, empty.length)
        exchange.getResponseBody.write(empty)
        exchange.close()
      }
    )
    server.start()
    try {
      new S3Storage(clientOf(server.getAddress.getPort), "bucket").deleteAll("nothing/")
      assertEquals(requests.toArray.toList, List[AnyRef]("GET"))
    }
    finally server.stop(0)
  }
}
