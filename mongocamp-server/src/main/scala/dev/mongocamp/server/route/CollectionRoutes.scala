package dev.mongocamp.server.route

import dev.mongocamp.server.plugin.RoutesPlugin
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.tapir.server.ServerEndpoint

object CollectionRoutes extends CollectionBaseRoute with RoutesPlugin {

  // the order matters for the routing and for the OpenAPI document, for example /collections/info has to be before the collection routes
  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    CollectionInformationRoutes.endpoints ++
      CollectionSchemaRoutes.endpoints ++
      CollectionLifecycleRoutes.endpoints ++
      CollectionAggregationRoutes.endpoints

}
