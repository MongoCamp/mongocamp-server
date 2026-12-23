package dev.mongocamp.server.tests

import dev.mongocamp.server.test.client.api.SystemApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import dev.mongocamp.server.BuildInfo
import org.joda.time.DateTime

class InformationSuite extends MongoCampBaseServerSuite {

  lazy val informationApi: SystemApi = SystemApi()

  test("check version by api request") {
    val version = executeRequestToResponse(informationApi.version())
    assertEquals(version.name, BuildInfo.name)
    assertEquals(version.version, BuildInfo.version)
    if (TestServer.externalServerUrl.isEmpty) {
      assertEquals(version.builtAt, new DateTime(BuildInfo.builtAtMillis))
    }
  }

}
