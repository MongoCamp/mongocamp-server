package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.document.UpdateDocumentEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.interceptor.cors.Cors
import dev.mongocamp.server.model.auth.Grant
import dev.mongocamp.server.model.auth.UserPermissions
import dev.mongocamp.server.model.ModelConstants
import dev.mongocamp.server.service.CollectionNameService
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ConfigurationValueService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props
import org.mongodb.scala.documentToUntypedDocument
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

object SecurityBypassSuite {
  val updates = new LinkedBlockingQueue[UpdateDocumentEvent]()

  class UpdateListener extends Actor {
    override def receive: Receive = { case event: UpdateDocumentEvent => updates.add(event) }
  }
}

/** Other ways to the data that a grant for all collections or a masked field protects. */
class SecurityBypassSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def send(method: Method, path: String, body: Option[String] = None, token: String = adminBearerToken): (Int, String) = {
    val request  = basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).header("Authorization", "Bearer " + token)
    val response = TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
    (response.code.code, response.body.fold(identity, identity))
  }

  private val all = UserPermissions(
    isAdmin = false,
    List(Grant("*", read = true, write = true, administrate = true, ModelConstants.grantTypeCollection))
  )

  test("a grant for all collections does not contain the databases and collections of MongoDB") {
    List("local:oplog.rs", "admin:system.users", "ADMIN:system.users", "config:sessions", "system.profile", "geodata:system.views").foreach(
      collection => assertEquals(all.canRead(collection), false, collection)
    )
    assertEquals(all.canRead("geodata:locations"), true)
    assertEquals(all.copy(grants = List(Grant("local:oplog.rs", true, false, false, ModelConstants.grantTypeCollection))).canRead("local:oplog.rs"), true)
  }

  test("a user with a grant for all collections cannot reach the collections of the server") {
    val role = """{"name":"bypassRole","isAdmin":false,"collectionGrants":[{"name":"*","read":true,"write":true,"administrate":true,"grantType":"COLLECTION"}]}"""
    assertEquals(send(Method.PUT, "/admin/roles", Some(role))._1, 200)
    assertEquals(send(Method.PUT, "/admin/users", Some("""{"userId":"bypassUser","password":"bypass-password","roles":["bypassRole"]}"""))._1, 200)
    try {
      val login = TestAdditions.backend.send(
        basicRequest
          .post(Uri.unsafeParse(TestServer.serverBaseUrl + "/auth/login"))
          .contentType("application/json")
          .body("""{"userId":"bypassUser","password":"bypass-password"}""")
      )
      val token  = """"authToken":"([^"]+)"""".r.findFirstMatchIn(login.body.fold(identity, identity)).get.group(1)
      val prefix = "/mongodb/collections"
      assertEquals(send(Method.GET, s"$prefix/accounts/documents?rowsPerPage=1", None, token)._1, 200)
      List("mc_users", "mc_roles", "test:mc_users", "local:startup_log", "admin:system.version").foreach(
        collection => assertEquals(send(Method.GET, s"$prefix/$collection/documents?rowsPerPage=1", None, token)._1, 403, collection)
      )
      assertEquals(send(Method.PUT, s"$prefix/mc_roles/documents", Some("""{"name":"x","isAdmin":true}"""), token)._1, 403)
      val lookup =
        """{"pipeline":[{"stage":"lookup","value":{"from":"mc_roles","localField":"a","foreignField":"b","as":"r"}}],"allowDiskUse":false}"""
      assert(send(Method.POST, s"$prefix/accounts/aggregate", Some(lookup), token)._1 >= 400)
      val (status, names) = send(Method.GET, "/mongodb/collections", None, token)
      assertEquals(status, 200)
      assert(names.contains("accounts") && !names.contains("mc_"), names)
    }
    finally {
      send(Method.DELETE, "/admin/users/bypassUser")
      send(Method.DELETE, "/admin/roles/bypassRole")
    }
  }

  private def configurationId(key: String): String =
    MongoDatabase.databaseProvider.dao("mc_configuration").find(Map("key" -> key)).result().getObjectId("_id").toHexString

  test("an update cannot copy or compare a secret field") {
    val path = "/mongodb/collections/mc_configuration/documents"
    List(
      """{"$rename":{"value":"copy"}}""",
      """{"$rename":{"comment":"value"}}""",
      """{"$max":{"value":"a"}}""",
      """{"$push":{"value.x":"a"}}"""
    ).foreach {
      update =>
        assertEquals(send(Method.PATCH, s"$path/many/update", Some(s"""{"document":$update,"filter":{"key":"AUTH_SECRET"}}"""))._1, 400, update)
        assertEquals(send(Method.PATCH, s"$path/${configurationId("AUTH_SECRET")}/partial", Some(update))._1, 400, update)
    }
  }

  test("the events of an update do not contain secret fields") {
    EventSystem.subscribe(EventSystem.startActor(Props(new SecurityBypassSuite.UpdateListener), s"securityUpdates-${System.nanoTime()}"), classOf[UpdateDocumentEvent])
    val path = "/mongodb/collections/mc_configuration/documents"
    def former(): Map[String, Any] = {
      val event = SecurityBypassSuite.updates.poll(10, TimeUnit.SECONDS)
      assert(event != null, "no event")
      event.oldValues.head
    }
    assertEquals(send(Method.PATCH, s"$path/many/update", Some("""{"document":{"$set":{"mark":1}},"filter":{"key":"AUTH_SECRET"}}"""))._1, 200)
    val many = former()
    assertEquals((many("key"): Any, many.contains("value")), ("AUTH_SECRET": Any, false))
    assertEquals(send(Method.PATCH, s"$path/${configurationId("AUTH_SECRET")}/partial", Some("""{"$unset":{"mark":""}}"""))._1, 200)
    assertEquals(former().contains("value"), false)
  }

  test("a masked value in a list is not stored") {
    val configuration = ConfigurationService.getConfig("PLUGINS_URLS").get
    intercept[MongoCampException](ConfigurationValueService.valueForUpdate(configuration, List(ConfigurationValueService.Mask)))
    assertEquals(ConfigurationValueService.valueForUpdate(configuration, List("https://a.example/x.jar")), List("https://a.example/x.jar"))
  }

  test("the collections of the server cannot be copied without a prefix either") {
    intercept[MongoCampException](CollectionNameService.refuseServerCollection("mc_users"))
    intercept[MongoCampException](CollectionNameService.refuseServerCollection("test:mc_users"))
    CollectionNameService.refuseServerCollection("accounts")
  }

  test("* as an allowed origin means every origin, without credentials") {
    val headers = Cors.headers(List("*", "https://a.example"), Some("https://b.example")).map(h => h.name -> h.value).toMap
    assertEquals(headers.get("Access-Control-Allow-Origin"), Some("*"))
    assertEquals(headers.get("Access-Control-Allow-Credentials"), None)
    val listed = Cors.headers(List("*", "https://a.example"), Some("https://a.example")).map(h => h.name -> h.value).toMap
    assertEquals(listed.get("Access-Control-Allow-Credentials"), Some("true"))
  }

  test("a preflight of another origin gets no cors headers") {
    def preflight(origin: String) = TestAdditions.backend.send(
      basicRequest
        .method(Method.OPTIONS, Uri.unsafeParse(TestServer.serverBaseUrl + "/version"))
        .header("Origin", origin)
        .header("Access-Control-Request-Method", "GET")
    )
    assertEquals(preflight("https://evil.example").header("Access-Control-Allow-Origin"), None)
    assertEquals(preflight("http://localhost:8080").header("Access-Control-Allow-Origin"), Some("http://localhost:8080"))
  }
}
