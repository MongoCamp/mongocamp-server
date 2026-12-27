package dev.mongocamp.server.service

import better.files.File
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import io.circe.parser.decode
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.Future
import scala.util.Random
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.client3._
import sttp.client3.pekkohttp.PekkoHttpBackend
import sttp.model.Method
import sttp.model.StatusCode
import sttp.model.Uri

object HttpClientService {
  private lazy val backend: SttpBackend[Future, PekkoStreams with capabilities.WebSockets] = PekkoHttpBackend()

  def additionalHeaderByHost(host: String): Map[String, String] = {
    val hostHeadersString                                = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyHttpClientHeaders)
    val hostHeadersMap: Map[String, Map[String, String]] = decode[Map[String, Map[String, String]]](hostHeadersString).getOrElse(Map())
    hostHeadersMap.getOrElse(host, Map())
  }

  private val MaxRedirects = 5

  /** Every address of a redirect is checked like the configured one, and gets only the headers of its own host: they can contain a login. */
  private def get(uri: Uri, tempFile: File, redirects: Int = 0): Response[Either[String, java.io.File]] = {
    if (!PluginSource.isAllowed(uri.toString)) throw new MongoCampException(PluginSource.refused(uri.toString), StatusCode.PreconditionFailed)
    val request = basicRequest
      .method(Method.GET, uri)
      .followRedirects(false)
      .headers(additionalHeaderByHost(uri.host.getOrElse("")))
      .response(asFile(tempFile.toJava))
    val response = Await.result(backend.send(request), 60.seconds)
    response
      .header("location")
      .filter(
        _ => response.code.isRedirect
      ) match {
      case Some(_) if redirects >= MaxRedirects => throw new MongoCampException("too many redirects", StatusCode.PreconditionFailed)
      case Some(location)                       => get(uri.resolve(uri"$location"), tempFile, redirects + 1)
      case None                                 => response
    }
  }

  /** The other server chooses the name, it must not leave the folder. */
  private[service] def safeFileName(name: String): String =
    name.trim
      .stripPrefix("\"")
      .takeWhile(
        c => c != '"' && c != ';'
      )
      .split("[/\\\\]")
      .lastOption
      .getOrElse("")
      .replaceAll("[^A-Za-z0-9._+-]", "_")
      .takeRight(150)

  def downloadToFile(url: String, downloadDirectory: File): File = {
    val uri            = uri"$url"
    val tempFile       = File.temporaryFile().get()
    val responseResult = get(uri, tempFile)
    val response: File = File(responseResult.body.getOrElse(throw new MongoCampException("could not download file", StatusCode.PreconditionFailed)).getPath)
    val nameByPath     = uri.pathSegments.segments.lastOption.map(_.v)
    val nameByHeader   = responseResult.header("content-disposition").map(_.split("filename=").last)
    val fileName       = (nameByHeader ++ nameByPath).map(safeFileName).find(_.exists(_.isLetterOrDigit)).getOrElse(Random.alphanumeric.take(10).mkString)
    val childFile      = downloadDirectory.createChild(s"${Random.alphanumeric.take(4).mkString}_$fileName")
    childFile.delete()
    response.moveTo(childFile)
  }

}
