package dev.mongocamp.server.interceptor

import java.util.Base64
import sttp.model.Uri

class RequestLoggingSuite extends munit.FunSuite {

  private def logged(uri: String) = RequestLogging.withoutValues(Uri.unsafeParse(uri))

  test("the log has the names of the query parameters, but not their values") {
    assertEquals(logged("http://host/a/b?filter=email:x@y.z&rowsPerPage=5&page=2"), "http://host/a/b?filter=***&rowsPerPage=5&page=2")
    assert(!logged("http://host/a?secret-text").contains("secret-text"))
    assertEquals(logged("http://host/a/b"), "http://host/a/b")
  }

  test("the user of Basic auth is logged without the password") {
    def header(text: String) = "Basic " + Base64.getEncoder.encodeToString(text.getBytes("UTF-8"))
    assertEquals(RequestLogging.basicUser(header("somebody:pass:word")), Some("basic:somebody"))
    assertEquals(RequestLogging.basicUser(header("no-colon")), None)
    assertEquals(RequestLogging.basicUser("Basic %%%"), None)
    assertEquals(RequestLogging.basicUser("Digest abc"), None)
    assertEquals(RequestLogging.basicUser(header("somebody:password").replace("Basic", "Digest")), None)
    assertEquals(RequestLogging.basicUser(header("a\nb:x")), Some("basic:ab"))
  }
}
