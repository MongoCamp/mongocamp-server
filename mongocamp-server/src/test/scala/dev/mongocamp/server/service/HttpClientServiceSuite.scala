package dev.mongocamp.server.service

import better.files.File
import com.sun.net.httpserver.HttpServer
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.net.InetSocketAddress
import scala.collection.mutable.ListBuffer

/** The download of a plugin from a server that redirects: every address is checked, a login stays with its own host. */
class HttpClientServiceSuite extends MongoCampBaseServerSuite {

  private val requests = ListBuffer[(String, String, Option[String])]()
  private val server   = HttpServer.create(new InetSocketAddress(0), 0)
  private def port     = server.getAddress.getPort

  server.createContext(
    "/",
    exchange => {
      val path = exchange.getRequestURI.getPath
      val host = exchange.getRequestHeaders.getFirst("Host").takeWhile(_ != ':')
      requests.synchronized(requests += ((host, path, Option(exchange.getRequestHeaders.getFirst("X-Login")))))
      def redirect(target: String): Unit = { exchange.getResponseHeaders.add("Location", target); exchange.sendResponseHeaders(302, -1) }
      path match {
        case "/other-host" => redirect(s"http://127.0.0.1:$port/plugin.jar")
        case "/refused"    =>
          // the first address was allowed, the one of the redirect is not
          allowHttp(false)
          redirect("/plugin.jar")
        case s"/hops/$left" if left != "0" => redirect(s"/hops/${left.toInt - 1}")
        case "/missing.jar"                => exchange.sendResponseHeaders(404, -1)
        case _ =>
          if (path == "/named") exchange.getResponseHeaders.add("Content-Disposition", "attachment; filename=\"../named.jar\"")
          val body = "content".getBytes
          exchange.sendResponseHeaders(200, body.length)
          exchange.getResponseBody.write(body)
      }
      exchange.close()
    }
  )

  private def allowHttp(allowed: Boolean): Unit = {
    val key     = DefaultConfigurations.ConfigKeyPluginsAllowHttp
    val setting = ConfigurationService.getConfig(key).get
    ConfigurationRegistry.nonPersistentConfigs.put(key, setting.copy(value = allowed))
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    server.start()
    allowHttp(true)
  }

  override def afterAll(): Unit = {
    allowHttp(false)
    server.stop(0)
    super.afterAll()
  }

  private def download(path: String): File = {
    requests.synchronized(requests.clear())
    val directory = File.newTemporaryDirectory()
    try {
      val file = HttpClientService.downloadToFile(s"http://localhost:$port$path", directory)
      assertEquals(file.contentAsString, "content")
      file
    }
    finally directory.delete()
  }

  private def refused(path: String): Unit = assertEquals(intercept[MongoCampException](download(path)).statusCode.code, 412)

  test("the name comes from the header or the address, with a random start") {
    assert(download("/plugin.jar").name.matches("[A-Za-z0-9]{4}_plugin\\.jar"))
    assert(download("/named").name.matches("[A-Za-z0-9]{4}_named\\.jar"))
  }

  test("an address without a usable name gets a random one") {
    assert(download("/").name.matches("[A-Za-z0-9]{4}_[A-Za-z0-9]{10}"))
  }

  test("five redirects are followed, a sixth is not") {
    download("/hops/5")
    assertEquals(requests.size, 6)
    refused("/hops/6")
  }

  test("a redirect to an address that is not allowed and a missing file are refused") {
    try {
      refused("/refused")
      assertEquals(requests.map(_._2).toList, List("/refused"))
    }
    finally allowHttp(true)
    refused("/missing.jar")
  }

  test("the headers of a host are not sent to the host of a redirect") {
    val key    = DefaultConfigurations.ConfigKeyHttpClientHeaders
    val former = ConfigurationService.getConfigValue[String](key)
    ConfigurationService.updateConfig(key, """{"localhost": {"X-Login": "secret"}}""")
    try {
      download("/other-host")
      assertEquals(requests.toList, List(("localhost", "/other-host", Some("secret")), ("127.0.0.1", "/plugin.jar", None)))
    }
    finally ConfigurationService.updateConfig(key, former)
  }
}
