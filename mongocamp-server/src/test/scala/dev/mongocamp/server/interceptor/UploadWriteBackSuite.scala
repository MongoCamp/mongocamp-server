package dev.mongocamp.server.interceptor

import java.io.File
import java.nio.file.Files
import munit.FunSuite
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.ContentTypes
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.MediaTypes
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import scala.collection.mutable.ListBuffer
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

class UploadWriteBackSuite extends FunSuite {

  private implicit val system: ActorSystem = ActorSystem("uploadWriteBack")

  override def afterAll(): Unit = Await.result(system.terminate(), 10.seconds)

  private def run(upload: UploadWriteBack, parts: Int): Int =
    Await.result(Source.repeat(ByteString("x" * 10)).take(parts).via(upload.flow).runWith(Sink.fold(0)(_ + _.length)), 10.seconds)

  test("the file is written to the disk after every step") {
    val written = ListBuffer[File]()
    val upload  = new UploadWriteBack(30, written.addOne(_))
    val file    = new File("upload")
    upload.add(file)
    assertEquals(run(upload, 10), 100)
    assertEquals(written.toList, List(file, file, file))
  }

  test("nothing happens without a file, or for one that is gone") {
    assertEquals(run(new UploadWriteBack(10), 5), 50)
    val gone = Files.createTempFile("upload", ".gone")
    Files.delete(gone)
    val upload = new UploadWriteBack(10)
    upload.add(gone.toFile)
    assertEquals(run(upload, 5), 50)
  }

  test("only forms are changed, they keep their length") {
    val json = HttpRequest(entity = HttpEntity.Default(ContentTypes.`application/json`, 5, Source.single(ByteString("12345"))))
    assertEquals(UploadWriteBack.prepare(json), json)
    val form   = HttpEntity.Default(MediaTypes.`multipart/form-data`.withBoundary("b").toContentType, 5, Source.single(ByteString("12345")))
    val entity = UploadWriteBack.prepare(HttpRequest(entity = form)).entity
    assertEquals(entity.contentLengthOption, Some(5L))
    assertEquals(Await.result(entity.dataBytes.runWith(Sink.fold(ByteString.empty)(_ ++ _)), 10.seconds).utf8String, "12345")
  }

}
