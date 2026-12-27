package dev.mongocamp.server.interceptor

import dev.mongocamp.server.file.FileTransfers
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

  implicit private val system: ActorSystem = ActorSystem("uploadWriteBack")

  override def afterAll(): Unit = Await.result(system.terminate(), 10.seconds)

  private def run(upload: UploadWriteBack, parts: Int): Int =
    Await.result(Source.repeat(ByteString("x" * 10)).take(parts).via(upload.flow).runWith(Sink.fold(0)(_ + _.length)), 10.seconds)

  test("the file is written to the disk after every step") {
    val written = ListBuffer[File]()
    val upload  = new UploadWriteBack(new UploadBudget(1000, 30, 1), written.addOne(_))
    val file    = new File("upload")
    upload.add(file)
    assertEquals(run(upload, 10), 100)
    assertEquals(written.toList, List(file, file, file))
  }

  test("all uploads together share what is not on the disk yet") {
    val budget  = new UploadBudget(100, 50, 20)
    val written = ListBuffer[File]()
    val upload  = new UploadWriteBack(budget, written.addOne(_))
    upload.add(new File("upload"))
    // with three others 25 bytes for each, so after three parts of 10
    (1 to 3).foreach(
      _ => budget.enter()
    )
    assertEquals(run(upload, 9), 90)
    assertEquals(written.size, 3)
    (1 to 3).foreach(
      _ => budget.leave()
    )
    written.clear()
    assertEquals(run(upload, 10), 100)
    assertEquals(written.size, 2)
  }

  test("an upload gives its share back, also after an error or when the client is gone") {
    // one running upload has the largest step, a second one would halve it
    val budget = new UploadBudget(100, 100, 1)
    budget.enter()
    def awaitShareBack(): Unit = {
      val end = System.currentTimeMillis() + 10000
      while (budget.bytesPerStep != 100L && System.currentTimeMillis() < end) Thread.sleep(10)
      assertEquals(budget.bytesPerStep, 100L)
    }
    val parts = Source.repeat(ByteString("x"))
    Await.ready(parts.take(3).via(new UploadWriteBack(budget).flow).runWith(Sink.ignore), 10.seconds)
    awaitShareBack()
    Await.ready(parts.via(new UploadWriteBack(budget).flow).runWith(Sink.head), 10.seconds)
    awaitShareBack()
    Await.ready(Source.failed[ByteString](new Exception("gone")).via(new UploadWriteBack(budget).flow).runWith(Sink.ignore), 10.seconds)
    awaitShareBack()
  }

  test("the step has an upper and a lower limit") {
    val budget = new UploadBudget(100, 50, 20)
    assertEquals(budget.bytesPerStep, 50L)
    (1 to 4).foreach(
      _ => budget.enter()
    )
    assertEquals(budget.bytesPerStep, 25L)
    (1 to 96).foreach(
      _ => budget.enter()
    )
    assertEquals(budget.bytesPerStep, 20L)
    (1 to 100).foreach(
      _ => budget.leave()
    )
    assertEquals(budget.bytesPerStep, 50L)
  }

  test("nothing happens without a file, or for one that is gone") {
    assertEquals(run(new UploadWriteBack(new UploadBudget(1000, 10, 1)), 5), 50)
    val gone = Files.createTempFile("upload", ".gone")
    Files.delete(gone)
    val upload = new UploadWriteBack(new UploadBudget(1000, 10, 1))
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

  test("a form without content stays as it is, also with a place for an upload") {
    val empty   = HttpEntity.Strict(MediaTypes.`multipart/form-data`.withBoundary("b").toContentType, ByteString.empty)
    val request = HttpRequest(entity = empty).addAttribute(FileTransfers.UploadSlotKey, new FileTransfers.UploadSlot(Some(0), false))
    assertEquals(UploadWriteBack.prepare(request).entity, empty)
  }

}
