package dev.mongocamp.server.plugin

import better.files.File
import dev.mongocamp.server.model.FileInformation
import java.util.Date
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.bson.types.ObjectId
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

class FileContentSuite extends munit.FunSuite {

  private implicit lazy val system: ActorSystem = ActorSystem("file-content")

  override def afterAll(): Unit = Await.result(system.terminate(), 10.seconds)

  private def read(source: Source[ByteString, Any]): String = Await.result(source.runFold(ByteString.empty)(_ ++ _), 10.seconds).utf8String

  test("an adapter that only knows the whole content can send parts") {
    val content = FileContent(10, "text/plain", Source(List("012", "", "345", "6789").map(ByteString(_))))
    assertEquals(read(content.part(0, 1)), "0")
    assertEquals(read(content.part(2, 3)), "234")
    assertEquals(read(content.part(3, 3)), "345")
    assertEquals(read(content.part(9, 1)), "9")
    assertEquals(read(content.part(0, 10)), "0123456789")
  }

  test("an adapter with files sends parts of them") {
    val file = File.newTemporaryFile().write("0123456789")
    val adapter = new FilePlugin {
      override val name: String                                                   = "test"
      override def getFile(bucket: String, fileId: String): File                  = file
      override def deleteFile(bucket: String, fileId: String): Boolean            = true
      override def putFile(bucket: String, fileId: String, file: File): Boolean   = true
      override def size(bucket: String): Double                                   = 0
      override def delete(bucket: String): Unit                                   = ()
      override def clear(bucket: String): Boolean                                 = true
    }
    try {
      val content = adapter.getFileContent("bucket", FileInformation(new ObjectId(), "a.txt", 10, 0, new Date(), Map()))
      assertEquals(read(content.part(4, 3)), "456")
      assertEquals(read(content.source), "0123456789")
    }
    finally file.delete()
  }
}
