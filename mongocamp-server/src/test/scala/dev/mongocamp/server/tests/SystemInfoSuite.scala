package dev.mongocamp.server.tests

import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.test.client.api.SystemInfoApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import io.circe.parser.parse
import io.circe.Json
import sttp.client3._
import sttp.client3.basicRequest
import sttp.client3.ignore
import sttp.client3.UriContext
import sttp.model.Uri

class SystemInfoSuite extends MongoCampBaseServerSuite {

  lazy val systemInfoApi: SystemInfoApi = SystemInfoApi()

  test("system info as admin has the version of the database") {
    val info = executeRequestToResponse(systemInfoApi.systemInfo("", "", adminBearerToken, "")())
    assert(info.mongoDbVersionArray.size >= 3, s"the version numbers are missing: $info")
    assert(info.mongoDbVersionArray.head >= 6, s"MongoDB 6.0 and later is supported: $info")
    assert(info.mongoDbVersion.startsWith(info.mongoDbVersionArray.take(3).mkString(".")), s"version and numbers differ: $info")
  }

  test("system info as user is not authorized") {
    val response = executeRequest(systemInfoApi.systemInfo("", "", testUserBearerToken, "")())
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message"), Some("user not authorized for request"))
  }

  // the generated client always sends an Authorization header (an empty bearer is a 400), a request without any credentials is sent by hand
  test("system info without credentials is not authorized") {
    val response = TestAdditions.backend.send(basicRequest.get(uri"${TestServer.serverBaseUrl}/system/info").response(ignore))
    assertEquals(response.code.code, 401)
  }

  test("the cluster has the server as member and coordinator, only for an administrator") {
    def cluster(token: String) =
      TestAdditions.backend.send(basicRequest.get(Uri.unsafeParse(TestServer.serverBaseUrl + "/system/cluster")).header("Authorization", "Bearer " + token))
    val response = cluster(adminBearerToken)
    assertEquals(response.code.code, 200, response.toString)
    val json        = parse(response.body.fold(identity, identity)).fold(throw _, identity)
    val coordinator = json.hcursor.downField("coordinator").focus
    assert(
      coordinator.exists(
        member => json.hcursor.get[List[Json]]("members").exists(_.contains(member))
      ),
      json.noSpaces
    )
    assertEquals(cluster(testUserBearerToken).code.code, 403)
  }

}
