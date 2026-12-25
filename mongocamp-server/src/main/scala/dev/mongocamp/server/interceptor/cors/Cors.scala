package dev.mongocamp.server.interceptor.cors

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationService
import sttp.model.Header

object Cors {

  def allowedOrigins: List[String] = ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyCorsOriginsAllowed).filter(_.nonEmpty)

  val KeyCorsHeaderOrigin  = "Origin"
  val KeyCorsHeaderReferer = "Referer"

  def corsHeadersFromOrigin(origin: Option[String]): List[Header] = headers(allowedOrigins, origin)

  private[server] def headers(allowedOrigins: List[String], origin: Option[String]): List[Header] = {
    // the answer depends on the origin, a cache must not give it to another one
    val vary = Header("Vary", "Origin")
    origin.filter(allowedOrigins.contains) match {
      case Some(allowed) =>
        Header("Access-Control-Allow-Origin", allowed) :: Header("Access-Control-Allow-Credentials", "true") :: vary :: accessHeaders
      case None if allowedOrigins.isEmpty || allowedOrigins.contains("*") =>
        // browsers refuse credentials together with *
        Header("Access-Control-Allow-Origin", "*") :: vary :: accessHeaders
      case None => List(vary)
    }
  }

  private def accessHeaders: List[Header] =
    List(
      Header(
        "Access-Control-Allow-Headers",
        ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyCorsHeadersAllowed).mkString(",")
      ),
      Header(
        "Access-Control-Expose-Headers",
        ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyCorsHeadersExposed).mkString(",")
      )
    )

}
