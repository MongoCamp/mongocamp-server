package dev.mongocamp.server.plugins.monitoring

import com.typesafe.config.ConfigFactory
import scala.jdk.CollectionConverters._

/** The defaults of the settings of this plugin. The server does not find the `reference.conf` of a plugin of the plugins directory, because that has its own
  * class loader, so they are read here.
  */
private[monitoring] object PluginDefaults {

  private lazy val config = ConfigFactory.load(getClass.getClassLoader)

  private def path(key: String): String = key.toLowerCase.replace("_", ".")

  def boolean(key: String): Option[Boolean] = Option(config.getBoolean(path(key)))

  def strings(key: String): Option[List[String]] = Option(config.getStringList(path(key)).asScala.toList)

  /** The text of a duration, `60m`. */
  def duration(key: String): Option[String] = Option(config.getString(path(key)))
}
