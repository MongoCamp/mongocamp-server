package dev.mongocamp.server.route

import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.plugin.RoutesPlugin
import scala.concurrent.Future
import sttp.capabilities.pekko.PekkoStreams
import sttp.capabilities.WebSockets
import sttp.tapir.server.ServerEndpoint

// the one plugin for the administration: plugins are found by their classes and operators can ignore them by their names
object AdminRoutes extends BaseRoute with RoutesPlugin {

  lazy val endpoints: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] = {
    val routesByHolder: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] = {
      if (AuthHolder.isMongoDbAuthHolder) {
        AdminUserRoutes.changeEndpoints ++ AdminRoleRoutes.changeEndpoints
      }
      else {
        List()
      }
    }
    routesByHolder ++ AdminUserRoutes.readEndpoints ++ AdminRoleRoutes.readEndpoints
  }

}
