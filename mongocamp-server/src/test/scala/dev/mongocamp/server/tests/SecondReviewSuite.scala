package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.LoginLimiter
import dev.mongocamp.server.auth.TokenCache
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import org.mongodb.scala.bson.collection.immutable.Document
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class SecondReviewSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val Collection = "secondReview"
  private val Documents  = s"/mongodb/collections/$Collection/documents"

  private case class Answer(status: Int, body: String, headers: Map[String, String]) {
    def json: Json = parse(body).fold(throw _, identity)
  }

  private def send(method: Method, path: String, body: String = "", headers: Map[String, String] = Map(), token: => String = adminBearerToken): Answer = {
    val authorization = if (headers.keySet.exists(Set("Authorization", "X-AUTH-APIKEY"))) Map() else Map("Authorization" -> s"Bearer $token")
    val request       = basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).headers(headers ++ authorization)
    val response      = TestAdditions.backend.send(if (body.isEmpty) request else request.body(body).contentType("application/json"))
    Answer(
      response.code.code,
      response.body.fold(identity, identity),
      response.headers
        .map(
          h => h.name.toLowerCase -> h.value
        )
        .toMap
    )
  }

  private def ok(answer: Answer): Answer = { assertEquals(answer.status, 200, answer.toString); answer }

  private def login(userId: String, password: String): String =
    ok(send(Method.POST, "/auth/login", s"""{"userId":"$userId","password":"$password"}""")).json.hcursor.get[String]("authToken").toOption.get

  private def withUser(userId: String, role: String)(body: => Unit): Unit = {
    ok(send(Method.PUT, "/admin/users", s"""{"userId":"$userId","password":"password-1","roles":["$role"]}"""))
    try body
    finally send(Method.DELETE, s"/admin/users/$userId")
  }

  private def addRole(name: String, isAdmin: Boolean, grants: String = ""): Answer =
    ok(send(Method.PUT, "/admin/roles", s"""{"name":"$name","isAdmin":$isAdmin,"collectionGrants":[$grants]}"""))

  private def insert(documents: Map[String, Any]*): Unit = {
    dao.drop().result()
    dao.insertMany(documents.map(documentFromScalaMap)).result()
  }

  private def dao = MongoDatabase.databaseProvider.dao(Collection)

  test("the stored hash of a token is no token") {
    val hash = TokenCache.hashToken(adminBearerToken)
    ok(send(Method.GET, "/admin/users"))
    assertEquals(send(Method.GET, "/admin/users", token = hash).status, 401)
  }

  test("a password has at least 8 characters") {
    assertEquals(send(Method.PUT, "/admin/users", """{"userId":"shortPassword","password":"1234567","roles":[]}""").status, 400)
    withUser("shortPassword", "test") {
      assertEquals(send(Method.PATCH, "/admin/users/shortPassword/password", """{"password":"1234567"}""").status, 400)
      ok(send(Method.PATCH, "/admin/users/shortPassword/password", """{"password":"12345678"}"""))
    }
  }

  test("wrong api keys are limited for an address, a key that was used before still works") {
    def status(key: String) = send(Method.GET, "/auth/profile", headers = Map("X-AUTH-APIKEY" -> key)).status
    withUser("apiKeyLimit", "test") {
      val key = ok(send(Method.PATCH, "/admin/users/apiKeyLimit/apikey")).json.hcursor.get[String]("value").toOption.get
      LoginLimiter.clearMemory()
      assertEquals(status(key), 200)
      RateLimitWindow.awaitEnoughTime(7.minutes)
      ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyRateLimitLoginAddress, "3/7m")
      try {
        assertEquals(
          (1 to 4)
            .map(
              i => status(s"wrong-key-$i")
            )
            .toList,
          List(401, 401, 401, 429)
        )
        assertEquals(status(key), 200)
      }
      finally ConfigurationService.updateConfig(DefaultConfigurations.ConfigKeyRateLimitLoginAddress, "100/15m")
    }
  }

  test("a new role does not give its rights to the users of a deleted role with the same name") {
    addRole("reusedRole", isAdmin = false)
    withUser("formerMember", "reusedRole") {
      val token = login("formerMember", "password-1")
      ok(send(Method.DELETE, "/admin/roles/reusedRole"))
      addRole("reusedRole", isAdmin = true)
      try {
        assertEquals(send(Method.GET, "/admin/users", token = token).status, 403)
        assertEquals(send(Method.GET, "/admin/users", token = login("formerMember", "password-1")).status, 403)
      }
      finally send(Method.DELETE, "/admin/roles/reusedRole")
    }
  }

  test("a grant is for the collection with exactly this name") {
    insert(Map("a" -> 1))
    addRole("exactName", isAdmin = false, s"""{"name":"${Collection.toUpperCase}","read":true,"write":true,"administrate":true,"grantType":"COLLECTION"}""")
    try
      withUser("exactName", "exactName") {
        assertEquals(send(Method.GET, Documents, token = login("exactName", "password-1")).status, 403)
      }
    finally send(Method.DELETE, "/admin/roles/exactName")
  }

  test("an id that is the text of one document and the number of another one is a conflict") {
    insert(Map("_id" -> "12345", "a" -> 1), Map("_id" -> 12345L, "a" -> 2), Map("_id" -> 7L, "a" -> 3))
    assertEquals(send(Method.GET, s"$Documents/12345").status, 409)
    assertEquals(send(Method.DELETE, s"$Documents/12345").status, 409)
    assertEquals(send(Method.PATCH, s"$Documents/12345", """{"a":9}""").status, 409)
    assertEquals(send(Method.PATCH, s"$Documents/12345/partial", """{"a":9}""").status, 409)
    assertEquals(dao.count().result(), 3L)
    ok(send(Method.DELETE, s"$Documents/7"))
  }

  test("more than four sort fields keep their order, in the query and in a body") {
    insert(
      Map("_id" -> 1, "a" -> 1, "b" -> 1, "c" -> 1, "d" -> 1, "e" -> 1, "f" -> 2),
      Map("_id" -> 2, "a" -> 2, "b" -> 2, "c" -> 2, "d" -> 2, "e" -> 2, "f" -> 1)
    )
    def ids(answer: Answer) = ok(answer).json.asArray.get.map(_.hcursor.get[Int]("_id").toOption.get).toList
    val fields              = List("f", "e", "d", "c", "b", "a")
    assertEquals(ids(send(Method.GET, s"$Documents?${fields.map("sort=" + _).mkString("&")}")), List(2, 1))
    assertEquals(
      ids(
        send(
          Method.POST,
          Documents,
          s"""{"filter":{},"sort":{${fields
              .map(
                f => s""""$f":1"""
              )
              .mkString(",")}},"projection":{}}"""
        )
      ),
      List(2, 1)
    )
    assertEquals(ok(send(Method.GET, s"$Documents/export?format=csv&projection=_id&${fields.map("sort=" + _).mkString("&")}")).body, "_id\r\n2\r\n1\r\n")
  }

  test("an inserted document keeps the order of its fields") {
    dao.drop().result()
    ok(send(Method.PUT, Documents, """{"zeta":1,"b":2,"y":3,"a":4,"x":5,"c":6}"""))
    assertEquals(dao.find().result().toBsonDocument.keySet().asScala.toList.filterNot(_ == "_id"), List("zeta", "b", "y", "a", "x", "c"))
  }

  test("numbers that are too exact for a double are stored as decimal") {
    dao.drop().result()
    ok(send(Method.PUT, Documents, """{"big":12345678901234567890123,"exact":0.1234567890123456789,"plain":0.1,"long":5}"""))
    val stored = dao.find().result().toBsonDocument
    assertEquals(stored.get("big").asDecimal128().getValue.bigDecimalValue(), new java.math.BigDecimal("12345678901234567890123"))
    assertEquals(stored.get("exact").asDecimal128().getValue.bigDecimalValue(), new java.math.BigDecimal("0.1234567890123456789"))
    assertEquals(stored.get("plain").isDouble, true)
    assertEquals(stored.get("long").isInt64, true)
    assert(ok(send(Method.GET, Documents)).body.contains("12345678901234567890123"))
  }

  test("a text in a csv export is no formula, unless it is wanted") {
    insert(Map("a" -> "=1+1", "b" -> -5, "c" -> "x=1"))
    assertEquals(ok(send(Method.GET, s"$Documents/export?format=csv&projection=a&projection=b&projection=c")).body, "a,b,c\r\n'=1+1,-5,x=1\r\n")
    assertEquals(ok(send(Method.GET, s"$Documents/export?format=csv&projection=a&escapeFormulas=false")).body, "a\r\n=1+1\r\n")
  }

  test("the depth of a schema is not negative") {
    List("schema", "schema/analysis", "fields/detail").foreach {
      path => assertEquals(send(Method.GET, s"/mongodb/collections/accounts/$path?depth=-1").status, 400, path)
    }
  }

  test("the update of a file changes only its fields and converts dates") {
    val files = MongoDatabase.databaseProvider.dao("sample-files.files")
    val id    = files.find().result().toBsonDocument.getObjectId("_id").getValue
    files.updateOne(Map("_id" -> id), Map("$set" -> Map("unknownField" -> "stays"))).result()
    ok(send(Method.PATCH, s"/mongodb/buckets/sample-files/files/${id.toHexString}", """{"metadata":{"at":"2026-01-02T03:04:05Z"}}"""))
    val stored = files.find(Map("_id" -> id)).result().toBsonDocument
    assertEquals(stored.getString("unknownField").getValue, "stays")
    assertEquals(stored.getDocument("metadata").get("at").isDateTime, true)
  }

  test("only the end of a collection name is the suffix of a bucket") {
    MongoDatabase.databaseProvider.dao("my.files.archive.files").insertOne(Document("a" -> 1)).result()
    try assert(ok(send(Method.GET, "/mongodb/buckets")).json.asArray.get.flatMap(_.asString).contains("my.files.archive"))
    finally MongoDatabase.databaseProvider.dao("my.files.archive.files").drop().result()
  }

  test("a shared cache does not keep a file, a browser does not send the address of the api on") {
    val id     = MongoDatabase.databaseProvider.dao("sample-files.files").find().result().toBsonDocument.getObjectId("_id").getValue.toHexString
    val answer = ok(send(Method.GET, s"/mongodb/buckets/sample-files/files/$id/file"))
    assert(answer.headers("cache-control").startsWith("private, max-age="), answer.headers("cache-control"))
    assertEquals(answer.headers.get("referrer-policy"), Some("no-referrer"))
    assertEquals(answer.headers.get("x-frame-options"), Some("SAMEORIGIN"))
  }

  test("an aggregation page that is too large for one document of the database") {
    val text = "x" * (6 * 1024 * 1024)
    insert(Map("_id" -> 1, "t" -> text), Map("_id" -> 2, "t" -> text), Map("_id" -> 3, "t" -> text))
    val answer = send(Method.POST, s"/mongodb/collections/$Collection/aggregate", """{"pipeline":[{"stage":"match","value":{}}],"allowDiskUse":true}""")
    assertEquals(answer.status, 200, answer.body.take(300))
    assertEquals(answer.headers("x-pagination-count-rows"), "3")
    assertEquals(answer.json.asArray.get.size, 3)
  }

  test("health and readiness without a login") {
    List("/health", "/ready").foreach {
      path => assertEquals(basicRequest.get(Uri.unsafeParse(TestServer.serverBaseUrl + path)).send(TestAdditions.backend).code.code, 200, path)
    }
  }

  test("cleanup") {
    dao.drop().result()
  }

}
