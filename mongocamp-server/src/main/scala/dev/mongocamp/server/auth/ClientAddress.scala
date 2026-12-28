package dev.mongocamp.server.auth

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationService
import java.util.concurrent.atomic.AtomicBoolean
import sttp.tapir.model.ServerRequest

/** The address of a client. `X-Forwarded-For` can be sent by everyone, so it is only read if the operator says which part of it is written by an own proxy:
  *   - `RATE_LIMIT_TRUSTED_PROXY_COUNT`: the number of proxies in front of the server, for environments in which their addresses are not known or change
  *     (Kubernetes, Coolify). Every proxy adds one address on the right, the client is the entry at this position from the right.
  *   - `RATE_LIMIT_TRUSTED_PROXIES`: the addresses of the proxies, read if there is no count.
  *
  * Otherwise it is the address of the connection.
  */
object ClientAddress extends LazyLogging {

  private val warned = new AtomicBoolean(false)

  private val Unknown = "unknown"

  private val Ipv4WithPort = """(\d+\.\d+\.\d+\.\d+):\d+""".r
  private val Ipv6WithPort = """\[([0-9a-fA-F:.]+)](?::\d+)?""".r

  def of(request: ServerRequest): String = {
    val connection = request.connectionInfo.remote
      .flatMap(
        remote => Option(remote.getAddress)
      )
      .map(_.getHostAddress)
    val forwardedFor   = request.headers("X-Forwarded-For").toList
    val trustedCount   = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyRateLimitTrustedProxyCount)
    val trustedProxies = ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyRateLimitTrustedProxies)
    if (isUnknownProxy(forwardedFor, trustedCount, trustedProxies) && warned.compareAndSet(false, true)) {
      logger.warn(
        s"a request has the header X-Forwarded-For. If the server is behind a proxy, all clients share its address and its limit for failed logins: set ${DefaultConfigurations.ConfigKeyRateLimitTrustedProxyCount}"
      )
    }
    of(connection, forwardedFor, trustedCount, trustedProxies)
  }

  /** The request seems to come through a proxy, but none is configured. */
  private[server] def isUnknownProxy(forwardedFor: List[String], trustedProxyCount: Long, trustedProxies: List[String]): Boolean =
    forwardedFor.nonEmpty && trustedProxyCount <= 0 && trustedProxies.isEmpty

  def of(connection: Option[String], forwardedFor: List[String], trustedProxyCount: Long, trustedProxies: List[String]): String = {
    val entries = forwardedFor
      .flatMap(_.split(",", -1))
      .map(
        entry => withoutPort(entry.trim)
      )
    val forwarded =
      // fewer entries than proxies: the request did not come through all of them, nothing in the header can be trusted
      if (trustedProxyCount > 0) Option.when(entries.size >= trustedProxyCount)(entries(entries.size - trustedProxyCount.toInt))
      // the last address that is no trusted proxy, the ones before it are written by the client
      else if (connection.exists(trustedProxies.contains)) entries.reverse.find(!trustedProxies.contains(_))
      else None
    forwarded.filter(isAddress).orElse(connection).getOrElse(Unknown)
  }

  // some proxies add the port, it is another one for every connection
  private def withoutPort(entry: String): String = entry match {
    case Ipv4WithPort(address) => address
    case Ipv6WithPort(address) => address
    case address               => address
  }

  private def isAddress(entry: String): Boolean = entry.length <= 45 && entry.matches("[0-9a-fA-F:.]+")
}
