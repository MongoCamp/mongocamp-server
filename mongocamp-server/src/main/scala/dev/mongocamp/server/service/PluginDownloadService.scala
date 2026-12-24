package dev.mongocamp.server.service

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.auth.SecretHash
import dev.mongocamp.server.config.DefaultConfigurations
import scala.util.control.NonFatal

class PluginDownloadService extends LazyLogging {

  def downloadPlugins(): Unit = {
    val pluginDirectory = File(ConfigurationRead.noPublishReader.getConfigValue[String](DefaultConfigurations.ConfigKeyPluginsDirectory))
    if (pluginDirectory.notExists) {
      pluginDirectory.toJava.mkdirs()
    }
    if (pluginDirectory.isWritable) {
      val managedPluginDirectory = pluginDirectory.createChild("managed", asDirectory = true, createParents = true)
      val pluginsToDownload      = ConfigurationRead.noPublishReader.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsUrls)
      replacePlugins(managedPluginDirectory, pluginsToDownload, HttpClientService.downloadToFile)
    }
    else {
      logger.error(s"could not manage plugins from server side. ${pluginDirectory.toString()} is not writeable.")
    }
  }

  /** The name of a managed plugin starts with the hash of its url. A plugin that could not be downloaded now stays as it was at the last start, everything else
    * that is not from one of the urls is deleted.
    */
  private[service] def replacePlugins(directory: File, urls: List[String], download: (String, File) => File): Unit = {
    val formerPlugins = directory.children.toList
    urls.distinct.foreach {
      url =>
        val prefix = prefixOf(url)
        try {
          val file = download(url, directory)
          formerPlugins.filter(_.name.startsWith(prefix)).foreach(_.delete())
          // the download has 4 random characters and `_` before the name
          file.renameTo(prefix + file.name.drop(5))
        }
        catch {
          case NonFatal(e) =>
            logger.error(s"Error on downloading plugin from $url with following error message ${e.getMessage}")
        }
    }
    formerPlugins
      .filter(
        file => file.exists && !urls.map(prefixOf).exists(file.name.startsWith)
      )
      .foreach(_.delete())
  }

  private def prefixOf(url: String): String = SecretHash.sha256(url).take(12) + "_"
}
