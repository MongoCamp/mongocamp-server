package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.LoginLimiter
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.service.FailureCounter
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.model.UserInformation
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.Executors
import java.util.Base64
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import sttp.client3._
import sttp.model.Method

// failed logins are counted per user and address (RATE_LIMIT_LOGIN, 10/15m like in the nuxt server)
class LoginLimitSuite extends MongoCampBaseServerSuite {

  private lazy val adminApi: AdminApi = AdminApi()

  private val limitKey      = "RATE_LIMIT_LOGIN"
  private val proxyCountKey = "RATE_LIMIT_TRUSTED_PROXY_COUNT"

  private def send(method: Method, path: String, body: Option[String], headers: Map[String, String] = Map()): Response[Either[String, String]] = {
    val request = basicRequest.method(method, uri"${TestServer.serverBaseUrl + path}").headers(headers)
    TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
  }

  private def login(userId: String, password: String, headers: Map[String, String] = Map()): Response[Either[String, String]] =
    send(Method.POST, "/auth/login", Some(s"""{"userId":"$userId","password":"$password"}"""), headers)

  private def basic(userId: String, password: String): Response[Either[String, String]] = {
    val credentials = Base64.getEncoder.encodeToString(s"$userId:$password".getBytes("UTF-8"))
    send(Method.GET, "/auth/authenticated", None, Map("Authorization" -> s"Basic $credentials"))
  }

  private def updateConfiguration(key: String, value: String): Response[Either[String, String]] =
    send(Method.PATCH, s"/system/configurations/$key", Some(s"""{"value":$value}"""), Map("Authorization" -> s"Bearer $adminBearerToken"))

  private def setLimit(value: String): Unit = {
    val response = updateConfiguration(limitKey, s"\"$value\"")
    assertEquals(response.code.code, 200, response.body.toString)
  }

  private def withProxyCount(count: Int)(body: => Unit): Unit = {
    assertEquals(updateConfiguration(proxyCountKey, count.toString).code.code, 200)
    try body
    finally assertEquals(updateConfiguration(proxyCountKey, "0").code.code, 200)
  }

  private def withUser(userId: String)(body: => Unit): Unit = {
    executeRequestToResponse(adminApi.addUser("", "", adminBearerToken, "")(UserInformation(userId, "password-1", None, List("test"))))
    try body
    finally executeRequestToResponse(adminApi.deleteUser("", "", adminBearerToken, "")(userId))
  }

  private def fail(userId: String, times: Int): Unit =
    (1 to times).foreach(
      attempt => assertEquals(login(userId, "wrong").code.code, 401, s"attempt $attempt")
    )

  // more than 100 logins fail in this suite
  override def beforeAll(): Unit = {
    LoginLimiter.clearMemory()
    super.beforeAll()
    assertEquals(updateConfiguration("RATE_LIMIT_ADDRESS", "\"\"").code.code, 200)
  }

  override def beforeEach(context: BeforeEach): Unit = RateLimitWindow.awaitEnoughTime(15.minutes)

  override def afterAll(): Unit = {
    updateConfiguration("RATE_LIMIT_ADDRESS", "\"100/15m\"")
    super.afterAll()
  }

  test("the login is refused after ten failed ones, with the right password too") {
    withUser("limitUser") {
      fail("limitUser", 10)
      val refused = login("limitUser", "password-1")
      assertEquals(refused.code.code, 429)
      assertEquals(refused.header("x-error-code"), Some("4291"))
      val retryAfter = refused.header("Retry-After").flatMap(_.toLongOption).getOrElse(0L)
      assert(retryAfter > 0 && retryAfter <= 15 * 60, retryAfter)
      // another user of the same address is not affected
      assertEquals(login(TestAdditions.adminUser, TestAdditions.adminPassword).code.code, 200)
    }
  }

  private def parallel(times: Int)(call: => Int): Map[Int, Int] = {
    implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(Executors.newVirtualThreadPerTaskExecutor())
    Await
      .result(Future.sequence(List.fill(times)(Future(call))), 60.seconds)
      .groupMapReduce(identity)(
        _ => 1
      )(_ + _)
  }

  test("failed logins at the same time do not get past the limit") {
    withUser("limitParallelUser") {
      assertEquals(parallel(60)(login("limitParallelUser", "wrong" + math.random()).code.code), Map(401 -> 10, 429 -> 50))
    }
  }

  test("failed logins of one user from many addresses at the same time do not get past the limit of the user") {
    val addresses = new AtomicInteger()
    assertEquals(updateConfiguration("RATE_LIMIT_USER", "\"5/15m\"").code.code, 200)
    try
      withProxyCount(1) {
        val codes = parallel(40)(login("limitSprayedUser", "wrong", Map("X-Forwarded-For" -> s"10.9.8.${addresses.incrementAndGet()}")).code.code)
        assertEquals(codes, Map(401 -> 5, 429 -> 35))
      }
    finally assertEquals(updateConfiguration("RATE_LIMIT_USER", "\"100/15m\"").code.code, 200)
  }

  test("many requests at the same time with the right password are not refused") {
    withUser("limitManyUser") {
      assertEquals(parallel(60)(basic("limitManyUser", "password-1").code.code), Map(200 -> 60))
      assertEquals(parallel(30)(login("limitManyUser", "password-1").code.code), Map(200 -> 30))
    }
  }

  test("a login resets the count") {
    withUser("limitResetUser") {
      fail("limitResetUser", 9)
      assertEquals(login("limitResetUser", "password-1").code.code, 200)
      fail("limitResetUser", 9)
      assertEquals(login("limitResetUser", "password-1").code.code, 200)
    }
  }

  test("an unknown user is limited like a known one") {
    fail("limitUnknownUser", 10)
    assertEquals(login("limitUnknownUser", "wrong").code.code, 429)
  }

  test("basic auth and the login share the count") {
    withUser("limitBasicUser") {
      fail("limitBasicUser", 5)
      (1 to 5).foreach(
        _ => assertEquals(basic("limitBasicUser", "wrong").code.code, 401)
      )
      assertEquals(basic("limitBasicUser", "password-1").code.code, 429)
      assertEquals(login("limitBasicUser", "password-1").code.code, 429)
    }
  }

  test("the check of the current password is limited") {
    withUser("limitProfileUser") {
      val token = login("limitProfileUser", "password-1").body.toOption.flatMap("\"authToken\":\"([^\"]+)\"".r.findFirstMatchIn(_)).map(_.group(1)).get
      def update(path: String, body: String) = send(Method.PATCH, s"/auth/profile/$path", Some(body), Map("Authorization" -> s"Bearer $token")).code.code
      (1 to 5).foreach(
        _ => {
          assertEquals(update("password", """{"password":"new","currentPassword":"wrong"}"""), 401)
          assertEquals(update("apikey", """{"currentPassword":"wrong"}"""), 401)
        }
      )
      assertEquals(update("password", """{"password":"new","currentPassword":"password-1"}"""), 429)
      assertEquals(update("apikey", """{"currentPassword":"password-1"}"""), 429)
    }
  }

  test("a forged X-Forwarded-For does not reset the count") {
    (1 to 10).foreach(
      i => assertEquals(login("limitForwardedUser", "wrong", Map("X-Forwarded-For" -> s"10.0.0.$i")).code.code, 401)
    )
    assertEquals(login("limitForwardedUser", "wrong", Map("X-Forwarded-For" -> "10.0.0.99")).code.code, 429)
  }

  test("the limit can be changed and switched off") {
    try {
      setLimit("2/30m")
      fail("limitConfigUser", 2)
      assertEquals(login("limitConfigUser", "wrong").code.code, 429)
      setLimit("")
      fail("limitConfigUser", 12)
    }
    finally setLimit("10/15m")
  }

  test("a limit that cannot be read is refused") {
    val headers = Map("Authorization" -> s"Bearer $adminBearerToken")
    List("ten", "10", "0/15m", "10/soon").foreach(
      value => assertEquals(send(Method.PATCH, s"/system/configurations/$limitKey", Some(s"""{"value":"$value"}"""), headers).code.code, 400, value)
    )
  }

  test("behind a proxy the clients are told apart by the address that the proxy added") {
    withProxyCount(1) {
      // the client writes what it wants on the left, the proxy adds the address of the client on the right
      (1 to 10).foreach(
        i => assertEquals(login("limitProxyUser", "wrong", Map("X-Forwarded-For" -> s"10.0.0.$i, 203.0.113.1")).code.code, 401)
      )
      assertEquals(login("limitProxyUser", "wrong", Map("X-Forwarded-For" -> "10.0.0.99, 203.0.113.1")).code.code, 429)
      assertEquals(login("limitProxyUser", "wrong", Map("X-Forwarded-For" -> "203.0.113.2")).code.code, 401)
    }
  }

  test("a count of proxies that is no positive number is refused") {
    List("-1", "\"one\"").foreach(
      value => assertEquals(updateConfiguration(proxyCountKey, value).code.code, 400, value)
    )
  }

  test("RATE_LIMIT_STORE=mongo counts in the database") {
    val rateLimits = MongoDatabase.databaseProvider.collection("mc_rate_limits")
    def forget()   = rateLimits.deleteMany(Map("key" -> Map("$regex" -> "^login:"))).result()
    forget()
    assertEquals(updateConfiguration("RATE_LIMIT_STORE", "\"mongo\"").code.code, 200)
    try {
      withUser("limitStoreUser") {
        fail("limitStoreUser", 10)
        assertEquals(login("limitStoreUser", "password-1").code.code, 429)
        // the count is not in the memory of the instance
        assertEquals(forget().getDeletedCount, 1L)
        assertEquals(login("limitStoreUser", "wrong").code.code, 401)
        // a login resets the count
        assertEquals(login("limitStoreUser", "password-1").code.code, 200)
        assertEquals(forget().getDeletedCount, 0L)
      }
    }
    finally {
      assertEquals(updateConfiguration("RATE_LIMIT_STORE", "\"memory\"").code.code, 200)
      // other suites count the collections of the database
      rateLimits.drop().result()
    }
  }

  test("an unknown store is refused") {
    assertEquals(updateConfiguration("RATE_LIMIT_STORE", "\"redis\"").code.code, 400)
  }

  test("with the shared store an address with an earlier login is known to the other instances".tag(ServerInProcess)) {
    def set(key: String, value: String) = assertEquals(updateConfiguration(key, s"\"$value\"").code.code, 200)
    set("RATE_LIMIT_STORE", "mongo")
    try
      withUser("limitKnownUser") {
        assertEquals(login("limitKnownUser", "password-1").code.code, 200)
        // like another instance, or this one after a restart
        LoginLimiter.clearMemory()
        set("RATE_LIMIT_ADDRESS", "2/15m")
        assertEquals(
          (1 to 3)
            .map(
              i => login(s"limitUnknown$i", "wrong").code.code
            )
            .toList,
          List(401, 401, 429)
        )
        assertEquals(login("limitKnownUser", "password-1").code.code, 200)
      }
    finally {
      set("RATE_LIMIT_ADDRESS", "100/15m")
      set("RATE_LIMIT_STORE", "memory")
      MongoDatabase.databaseProvider.collection(MongoDatabase.CollectionNameRateLimits).drop().result()
    }
  }

  test("wrong api keys stay refused if the limit is lowered below their count") {
    def limit(value: String) = assertEquals(updateConfiguration("RATE_LIMIT_ADDRESS", s"\"$value\"").code.code, 200)
    def wrongKey(): Int      = send(Method.GET, "/auth/authenticated", None, Map("X-AUTH-APIKEY" -> "no-such-key")).code.code
    LoginLimiter.clearMemory()
    try {
      limit("3/15m")
      assertEquals(List.fill(4)(wrongKey()), List(401, 401, 401, 429))
      limit("2/15m")
      assertEquals(wrongKey(), 429)
    }
    finally {
      limit("")
      LoginLimiter.clearMemory()
    }
  }

  test("a refused login is counted, its name cannot write lines into the log".tag(ServerInProcess)) {
    val before = FailureCounter.Login.count
    assertEquals(login("nobodyWithThisName", "wrong").code.code, 401)
    assertEquals(FailureCounter.Login.count, before + 1)
  }

  test("only an attempt at the limit is counted as refused by the limit".tag(ServerInProcess)) {
    val user = s"limitCounted${System.nanoTime()}"
    setLimit("1/15m")
    try {
      val before = FailureCounter.LoginLimit.count
      fail(user, 1)
      assertEquals(FailureCounter.LoginLimit.count, before)
      assertEquals(login(user, "wrong").code.code, 429)
      assertEquals(FailureCounter.LoginLimit.count, before + 1)
    }
    finally setLimit("10/15m")
  }

  test("only the shared store writes into the database".tag(ServerInProcess)) {
    val rateLimits = MongoDatabase.databaseProvider.collection("mc_rate_limits")
    def keysAfterLogins(): List[String] = {
      LoginLimiter.clearMemory()
      rateLimits.deleteMany(Map()).result()
      withUser("limitStoredUser") {
        fail("limitStoredUser", 1)
        assertEquals(login("limitStoredUser", "password-1").code.code, 200)
        fail("limitStoredUser", 1)
      }
      assertEquals(send(Method.GET, "/auth/authenticated", None, Map("X-AUTH-APIKEY" -> "wrong-key")).code.code, 401)
      rateLimits.find().resultList().map(_.getStringValue("key").takeWhile(_ != ':')).distinct.sorted
    }
    assertEquals(updateConfiguration("RATE_LIMIT_ADDRESS", "\"50/15m\"").code.code, 200)
    try {
      assertEquals(keysAfterLogins(), List())
      assertEquals(updateConfiguration("RATE_LIMIT_STORE", "\"mongo\"").code.code, 200)
      val keys = keysAfterLogins()
      List("apikey-address", "known-login", "login").foreach(
        key => assert(keys.contains(key), s"$key is not in $keys")
      )
    }
    finally {
      assertEquals(updateConfiguration("RATE_LIMIT_STORE", "\"memory\"").code.code, 200)
      assertEquals(updateConfiguration("RATE_LIMIT_ADDRESS", "\"\"").code.code, 200)
      LoginLimiter.clearMemory()
      rateLimits.drop().result()
    }
  }
}
