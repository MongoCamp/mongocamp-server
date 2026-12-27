package dev.mongocamp.server.file

import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.route.file.FileResult
import org.apache.pekko.stream.scaladsl.Source

class FileResultSuite extends munit.FunSuite {

  private def disposition(contentType: String, fileName: String = "a.b"): String =
    FileResult(FileContent(0, contentType, Source.empty), fileName).contentDisposition

  test("only images are shown by a browser, without SVG: it can contain scripts") {
    assertEquals(disposition("image/png"), """inline; filename="a.b"""")
    List("image/svg+xml", " IMAGE/SVG+XML", "text/html", "application/pdf").foreach(
      contentType => assertEquals(disposition(contentType), """attachment; filename="a.b"""", contentType)
    )
  }

  test("a plain name stays as it is, up to the ends of the printable characters") {
    assertEquals(disposition("text/plain", "my file ~1!.txt"), """attachment; filename="my file ~1!.txt"""")
  }

  test("a name cannot end the header or its text, the exact name is encoded") {
    assertEquals(
      disposition("text/plain", "a\"b\\c;d\r\ne\u007fü*.txt"),
      """attachment; filename="a_b_c_d__e__*.txt"; filename*=UTF-8''a%22b%5Cc%3Bd%0D%0Ae%7F%C3%BC%2A.txt"""
    )
    List('"', '\\', ';', '\n', '\u007f').foreach(
      c => assert(disposition("text/plain", s"a${c}b").startsWith("""attachment; filename="a_b"; """), disposition("text/plain", s"a${c}b"))
    )
  }

}
