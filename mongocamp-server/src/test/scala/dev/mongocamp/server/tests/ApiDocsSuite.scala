package dev.mongocamp.server.tests

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.route.docs.ApiDocsRoutes
import dev.mongocamp.server.test.MongoCampBaseServerSuite

class ApiDocsSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val keys = List(DefaultConfigurations.ConfigKeyDocsSwagger, DefaultConfigurations.ConfigKeyOpenApi)

  private def paths(swagger: Boolean, openApi: Boolean): List[String] = {
    keys.zip(List(swagger, openApi)).foreach {
      case (key, value) => System.setProperty(key, value.toString)
    }
    ApiDocsRoutes.addDocsRoutes(Nil).map(_.endpoint.showPathTemplate())
  }

  test("without swagger only the OpenAPI file is served, and only if it is wanted") {
    val former = keys.map(
      key => key -> Option(System.getProperty(key))
    )
    try {
      assertEquals(paths(swagger = false, openApi = false), Nil)
      val yaml = paths(swagger = false, openApi = true)
      assertEquals(yaml.size, 1, yaml.toString)
      assert(yaml.head.startsWith("/docs/") && yaml.head.endsWith(".yaml"), yaml.toString)
      val swagger = paths(swagger = true, openApi = false)
      // the UI serves the file, it must not be there a second time
      assert(swagger.size > 1 && swagger.distinct == swagger, swagger.toString)
    }
    finally
      former.foreach {
        case (key, value) => value.fold(System.clearProperty(key))(System.setProperty(key, _))
      }
  }
}
