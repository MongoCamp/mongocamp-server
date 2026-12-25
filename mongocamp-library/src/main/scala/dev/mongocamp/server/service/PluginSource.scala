package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations

/** The addresses of plugins (PLUGINS_URLS, PLUGINS_MAVEN_REPOSITORIES). The server runs the code from there. */
object PluginSource {

  /** Over http everybody on the way could replace a plugin. */
  def isAllowed(url: String): Boolean =
    !url.trim.toLowerCase.startsWith("http://") || ConfigurationRead.noPublishReader.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyPluginsAllowHttp)

  def refused(url: String): String =
    s"plugins are not loaded from ${forLog(url)}, it has no https. ${DefaultConfigurations.ConfigKeyPluginsAllowHttp}=true allows it"

  /** Without the parts that can contain credentials: the login and the query. */
  def forLog(url: String): String = url.replaceAll("[?#].*$", "").replaceAll("//[^/@]*@", "//")

  /** The address and the SHA-256 of `https://host/plugin.jar#sha256=<hex>`. */
  def withChecksum(url: String): (String, Option[String]) = url.split("#sha256=", 2) match {
    case Array(address, checksum) => (address, Some(checksum.trim.toLowerCase))
    case _                        => (url, None)
  }
}
