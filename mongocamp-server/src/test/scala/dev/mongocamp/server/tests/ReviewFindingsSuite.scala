package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.LoginLimiter
import dev.mongocamp.server.auth.TokenCache
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.index.CreateIndexEvent
import dev.mongocamp.server.event.index.DropIndexEvent
import dev.mongocamp.server.event.user.UpdateUserRoleEvent
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import java.util.concurrent.TimeUnit
import org.bson.BsonDocument
import org.joda.time.DateTime
import scala.concurrent.duration.DurationInt
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

class ReviewFindingsSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private case class Answer(status: Int, body: String, message: String)

  private def send(method: Method, path: String, body: String = "", token: String = adminBearerToken): Answer = {
    val request  = basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).header("Authorization", "Bearer " + token)
    val response = TestAdditions.backend.send(if (body.isEmpty) request else request.body(body).contentType("application/json"))
    Answer(response.code.code, response.body.fold(identity, identity), response.header("x-error-message").getOrElse(""))
  }

  private def ok(answer: Answer): Answer = { assertEquals(answer.status, 200, answer.toString); answer }

  private def login(userId: String, password: String): String = {
    val answer = ok(send(Method.POST, "/auth/login", s"""{"userId":"$userId","password":"$password"}"""))
    io.circe.parser.parse(answer.body).toOption.flatMap(_.hcursor.get[String]("authToken").toOption).get
  }

  private def withConfig(key: String, value: Any, former: Any)(body: => Unit): Unit = {
    assertEquals(ConfigurationService.updateConfig(key, value), true)
    try body
    finally ConfigurationService.updateConfig(key, former)
  }

  private def grant(kind: String, administrate: Boolean) =
    s"""{"name":"review-bucket","read":true,"write":true,"administrate":$administrate,"grantType":"$kind"}"""

  test("a bucket is deleted and cleared with the administrate right only") {
    ok(send(Method.PUT, "/admin/roles", s"""{"name":"reviewWriter","isAdmin":false,"collectionGrants":[${grant("BUCKET", false)}]}"""))
    ok(send(Method.PUT, "/admin/users", """{"userId":"reviewWriter","password":"password-1","roles":["reviewWriter"]}"""))
    val token = login("reviewWriter", "password-1")
    try {
      assertEquals(send(Method.DELETE, "/mongodb/buckets/review-bucket", token = token).status, 403)
      assertEquals(send(Method.DELETE, "/mongodb/buckets/review-bucket/clear", token = token).status, 403)
      ok(send(Method.PATCH, "/admin/roles/reviewWriter", s"""{"isAdmin":false,"collectionGrants":[${grant("BUCKET", true)}]}"""))
      // the right is there, the bucket is not
      assertNotEquals(send(Method.DELETE, "/mongodb/buckets/review-bucket/clear", token = login("reviewWriter", "password-1")).status, 403)
    }
    finally {
      send(Method.DELETE, "/admin/users/reviewWriter")
      send(Method.DELETE, "/admin/roles/reviewWriter")
    }
  }

  test("the last admin stays an admin") {
    val admin = TestAdditions.adminUser
    val role = AuthHolder.handler
      .findUser(admin)
      .roles
      .find(
        name => AuthHolder.handler.findRole(name).exists(_.isAdmin)
      )
      .get
    val refused = List(
      send(Method.DELETE, s"/admin/users/$admin"),
      send(Method.PATCH, s"/admin/users/$admin/roles", "[]"),
      send(Method.DELETE, s"/admin/roles/$role"),
      send(Method.PATCH, s"/admin/roles/$role", """{"isAdmin":false,"collectionGrants":[]}""")
    )
    assertEquals(refused.map(_.status), List(409, 409, 409, 409), refused.toString)
    ok(send(Method.PUT, "/admin/users", s"""{"userId":"secondAdmin","password":"password-1","roles":["$role"]}"""))
    ok(send(Method.PATCH, "/admin/users/secondAdmin/roles", "[]"))
    ok(send(Method.DELETE, "/admin/users/secondAdmin"))
  }

  test("a session ends, however often its token is refreshed") {
    val user = AuthHolder.handler.findUser(TestAdditions.adminUser)
    withConfig(DefaultConfigurations.ConfigKeyAuthSessionMaxDuration, "1h", "30d") {
      val start = new DateTime().minusMinutes(50)
      val end   = new DateTime(AuthHolder.handler.generateLoginResult(user, Some(start)).expirationDate)
      assert(end.isBefore(start.plusMinutes(61)), end.toString)
      val error = intercept[MongoCampException](AuthHolder.handler.generateLoginResult(user, Some(start.minusMinutes(20))))
      assertEquals(error.statusCode.code, 401)
    }
    withConfig(DefaultConfigurations.ConfigKeyAuthSessionMaxDuration, "0s", "30d") {
      AuthHolder.handler.generateLoginResult(user, Some(new DateTime().minusYears(1)))
    }
    val token     = AuthHolder.handler.generateLoginResult(user, Some(new DateTime().minusDays(2))).authToken
    val refreshed = ok(send(Method.GET, "/auth/token/refresh", token = token)).body
    val newToken  = io.circe.parser.parse(refreshed).toOption.flatMap(_.hcursor.get[String]("authToken").toOption).get
    assert(TokenCache.sessionStart(newToken).exists(_.isBefore(new DateTime().minusDays(1))), "the refresh started a new session")
  }

  test("one password for many users is limited by the address, many addresses by the user") {
    def status(userId: String, password: String) = send(Method.POST, "/auth/login", s"""{"userId":"$userId","password":"$password"}""").status
    // the attempts of an earlier run in the same process count otherwise
    LoginLimiter.clearMemory()
    login(TestAdditions.adminUser, TestAdditions.adminPassword)
    RateLimitWindow.awaitEnoughTime(7.minutes)
    withConfig(DefaultConfigurations.ConfigKeyRateLimitLoginAddress, "3/7m", "100/15m") {
      assertEquals(
        (1 to 4)
          .map(
            i => status(s"spray-$i", "Summer2026")
          )
          .toList,
        List(401, 401, 401, 429)
      )
      // others behind the same address (an office, a proxy) who logged in before still can
      login(TestAdditions.adminUser, TestAdditions.adminPassword)
    }
    withConfig(DefaultConfigurations.ConfigKeyRateLimitLoginUser, "2/7m", "100/15m") {
      assertEquals(
        (1 to 3)
          .map(
            _ => status("one-user", "wrong")
          )
          .toList,
        List(401, 401, 429)
      )
      // a user who logged in from this address before is not locked out by others
      login(TestAdditions.adminUser, TestAdditions.adminPassword)
      assertEquals(
        (1 to 3)
          .map(
            _ => status(TestAdditions.adminUser, "wrong")
          )
          .toList,
        List(401, 401, 401)
      )
      login(TestAdditions.adminUser, TestAdditions.adminPassword)
    }
  }

  test("$out and $merge need the write right on their target, if they are allowed") {
    val key    = DefaultConfigurations.ConfigKeyAggregationStagesDenied
    val former = ConfigurationService.getConfigValue[List[String]](key)
    def run(stage: String, value: String, token: String) =
      send(Method.POST, "/mongodb/collections/accounts/aggregate", s"""{"pipeline":[{"stage":"$stage","value":$value}],"allowDiskUse":false}""", token)
    withConfig(key, former.filterNot(Set("$out", "$merge")), former) {
      List(
        run("out", "\"not-granted\"", testUserBearerToken),
        run("out", """{"db":"other","coll":"x"}""", testUserBearerToken),
        run("merge", """{"into":"not-granted"}""", testUserBearerToken),
        run("merge", """{"into":{"db":"other","coll":"x"}}""", testUserBearerToken),
        run("merge", """{"into":5}""", testUserBearerToken),
        run("out", "\"accounts:x\"", testUserBearerToken)
      ).foreach(
        answer => assertEquals(answer.status, 403, answer.toString)
      )
      assertEquals(run("out", s"\"${MongoDatabase.CollectionNameUsers}\"", adminBearerToken).status, 400)
    }
    assertEquals(MongoDatabase.databaseProvider.collectionNames().contains("not-granted"), false)
  }

  test("a copy has every option of an index") {
    val provider = MongoDatabase.databaseProvider
    val command = """{"createIndexes":"reviewCopy","indexes":[
        |{"key":{"$**":1},"name":"wild","wildcardProjection":{"secret":0}},
        |{"key":{"a":1},"name":"engine","storageEngine":{"wiredTiger":{"configString":"block_compressor=zlib"}}}]}""".stripMargin
    provider.database().runCommand(BsonDocument.parse(command)).result()
    try {
      ok(send(Method.POST, "/mongodb/collections/reviewCopy/copy", """{"target":"reviewCopied"}"""))
      def indexes(name: String) = provider.collection(name).listIndexes[BsonDocument]().resultList().map(_.toJson).toSet
      assertEquals(indexes("reviewCopied"), indexes("reviewCopy"))
    }
    finally List("reviewCopy", "reviewCopied").foreach(provider.dao(_).drop().result())
  }

  test("changes of indexes and roles tell who changed what") {
    // not all events: the queue stays subscribed, then every event would count as read for the later suites
    val events = EventQueue.subscribe(classOf[CreateIndexEvent], classOf[DropIndexEvent], classOf[UpdateUserRoleEvent])
    def next[E](check: PartialFunction[Event, E]): Option[E] =
      Iterator.continually(events.poll(10, TimeUnit.SECONDS)).takeWhile(_ != null).collectFirst(check)
    ok(send(Method.PUT, "/mongodb/collections/reviewEvents/index", """{"keys":{"a":1},"indexOptionsRequest":{"name":"byA"}}"""))
    assertEquals(
      next {
        case e: CreateIndexEvent => (e.userInformation.userId, e.collection, e.indexName)
      },
      Some((TestAdditions.adminUser, "reviewEvents", "byA"))
    )
    ok(send(Method.DELETE, "/mongodb/collections/reviewEvents/index/byA"))
    assertEquals(
      next {
        case e: DropIndexEvent => e.indexName
      },
      Some("byA")
    )
    ok(send(Method.PUT, "/admin/users", """{"userId":"eventUser","password":"password-1","roles":[]}"""))
    ok(send(Method.PATCH, "/admin/users/eventUser/roles", """["test"]"""))
    assertEquals(
      next {
        case e: UpdateUserRoleEvent => (e.userInformation.userId, e.updatedUserId)
      },
      Some((TestAdditions.adminUser, "eventUser"))
    )
    ok(send(Method.DELETE, "/admin/users/eventUser"))
    MongoDatabase.databaseProvider.dao("reviewEvents").drop().result()
  }

  test("the write right on the target of $out is enough for the guard, in the database of the source") {
    def write(name: String) = s"""{"name":"$name","read":true,"write":true,"administrate":false,"grantType":"COLLECTION"}"""
    val key                 = DefaultConfigurations.ConfigKeyAggregationStagesDenied
    val former              = ConfigurationService.getConfigValue[List[String]](key)
    ok(
      send(
        Method.PUT,
        "/admin/roles",
        s"""{"name":"outWriter","isAdmin":false,"collectionGrants":[${List("accounts", "outTarget", "geodata:companies", "geodata:outThere")
            .map(write)
            .mkString(",")}]}"""
      )
    )
    ok(send(Method.PUT, "/admin/users", """{"userId":"outWriter","password":"password-1","roles":["outWriter"]}"""))
    val token = login("outWriter", "password-1")
    def out(source: String, target: String) =
      send(Method.POST, s"/mongodb/collections/$source/aggregate", s"""{"pipeline":[{"stage":"out","value":"$target"}],"allowDiskUse":false}""", token)
    try
      withConfig(key, former.filterNot(Set("$out", "$merge")), former) {
        // the database refuses it because of the stages for the pages, see environment-db.md
        assertEquals(out("accounts", "outTarget").status, 400)
        // the grant is for the collection of the other database
        assertEquals(out("accounts", "outThere").status, 403)
        assertEquals(out("geodata:companies", "outTarget").status, 403)
        assertEquals(out("geodata:companies", "outThere").status, 400)
      }
    finally {
      send(Method.DELETE, "/admin/users/outWriter")
      send(Method.DELETE, "/admin/roles/outWriter")
    }
  }

}
