package dev.mongocamp.server.route.file

import dev.mongocamp.server.plugin.FileContent
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString

case class FileResult(file: Source[ByteString, Any], contentLength: Long, contentDisposition: String, contentType: String)

object FileResult {
  def apply(content: FileContent, fileName: String): FileResult = {
    val contentDisposition = if (content.contentType.startsWith("image")) "inline; " else "attachment; "
    FileResult(content.source, content.length, contentDisposition + "filename=\"%s\"".format(fileName), content.contentType)
  }

}
