package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException

/** Refuses the filters and projections of clients with operators that an operator of the server denied (`FILTER_OPERATORS_DENIED`), at any depth: `$function`
  * is an expression inside `$expr`. By default these are the operators that run JavaScript on the database server.
  */
object FilterOperatorGuard {

  def deniedOperators: Set[String] =
    ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyFilterOperatorsDenied).map(AggregationPipelineGuard.normalize).toSet

  def check(values: Map[String, Any]*): Unit = {
    val denied = deniedOperators
    if (denied.nonEmpty) {
      AggregationPipelineGuard.scan(values) {
        name =>
          if (denied.contains(name)) throw MongoCampException.forbiddenException(s"the operator $name is not allowed in a filter", ErrorCodes.forbiddenStage)
      }
    }
  }
}
