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
    val managedPluginDirectory = pluginDirectory / "managed"
    if (managedPluginDirectory.notExists && pluginDirectory.isWritable) {
      managedPluginDirectory.createDirectory()
    }
    if (managedPluginDirectory.isWritable) {
      val pluginsToDownload      = ConfigurationRead.noPublishReader.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsUrls)
      replacePlugins(managedPluginDirectory, pluginsToDownload, HttpClientService.downloadToFile)
    }
    else {
      logger.error(s"could not manage plugins from server side. $managedPluginDirectory is not writeable.")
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
      .foreach(
        file =>
          // a folder of another user, for example of an older image that ran as root, must not stop the server
          try file.delete()
          catch {
            case NonFatal(e) => logger.error(s"could not delete the plugin $file, the folder needs to be writable: $e")
          }
      )
  }

  private def prefixOf(url: String): String = SecretHash.sha256(url).take(12) + "_"
}
