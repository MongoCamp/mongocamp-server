package dev.mongocamp.server.route.file

import dev.mongocamp.server.plugin.FileContent
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString

sealed trait FileAnswer

case class FileResult(file: Source[ByteString, Any], contentLength: Long, contentDisposition: String, contentType: String)

case class WholeFile(result: FileResult, entityTag: String) extends FileAnswer

case class PartOfFile(result: FileResult, entityTag: String, contentRange: String) extends FileAnswer

case class FileNotModified(entityTag: String) extends FileAnswer

case class RangeNotSatisfiable(contentRange: String) extends FileAnswer

object FileResult {
  def apply(content: FileContent, fileName: String): FileResult = {
    val contentType = content.contentType.trim.toLowerCase
    // a SVG can contain scripts, the browser would run them with the origin of the server
    val disposition = if (contentType.startsWith("image/") && !contentType.startsWith("image/svg")) "inline" else "attachment"
    FileResult(content.source, content.length, s"$disposition; ${fileNameParameter(fileName)}", content.contentType)
  }

  // RFC 6266: a plain name for every client, and the exact name if it has other characters
  private def fileNameParameter(fileName: String): String = {
    val plain = fileName.map(
      c => if (c < ' ' || c > '~' || c == '"' || c == '\\' || c == ';') '_' else c
    )
    if (plain == fileName) s"filename=\"$plain\""
    else s"filename=\"$plain\"; filename*=UTF-8''${URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A")}"
  }

}
