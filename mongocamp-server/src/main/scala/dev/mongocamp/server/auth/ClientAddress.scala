package dev.mongocamp.server.auth

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationService
import sttp.tapir.model.ServerRequest

/** The address of a client: the one of the connection. `X-Forwarded-For` can be sent by everyone, it is only read if the connection comes from a proxy of
  * `RATE_LIMIT_TRUSTED_PROXIES`.
  */
object ClientAddress {

  private val Unknown = "unknown"

  def of(request: ServerRequest): String = {
    val connection = request.connectionInfo.remote.flatMap(remote => Option(remote.getAddress)).map(_.getHostAddress)
    val proxies    = ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyRateLimitTrustedProxies)
    of(connection, request.headers("X-Forwarded-For").toList, proxies)
  }

  /** The last address of the header that is no trusted proxy: the ones before it are written by the client. */
  def of(connection: Option[String], forwardedFor: List[String], trustedProxies: List[String]): String = connection match {
    case Some(address) if trustedProxies.contains(address) =>
      forwardedFor
        .flatMap(_.split(','))
        .map(_.trim)
        .filter(_.matches("[0-9a-fA-F:.]+"))
        .reverse
        .find(!trustedProxies.contains(_))
        .getOrElse(address)
    case other => other.getOrElse(Unknown)
  }
}
