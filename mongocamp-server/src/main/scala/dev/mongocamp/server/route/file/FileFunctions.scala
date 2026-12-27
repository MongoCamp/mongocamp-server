package dev.mongocamp.server.route.file

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.file.FileTransfers
import dev.mongocamp.server.model.FileInformation
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.ConnectionEnd
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.model.ServerRequest
import sttp.tapir.CodecFormat

object FileFunctions {

  private def fileResult = streamBinaryBody(PekkoStreams)(CodecFormat.OctetStream()).toEndpointIO
    .and(header[Long]("Content-Length"))
    .and(header[String]("Content-Disposition"))
    .and(header[String]("Content-Type"))
    .mapTo[FileResult]

  private def entityTag = header[String]("ETag").description("Version of the file for `If-None-Match` and `If-Range`")

  private def cacheTime = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyFileCache)

  private def acceptRanges = header("Accept-Ranges", "bytes")

  /** Boolean: the name promises nothing that the server does not keep. A query also works in a link or an image. */
  def waitInput: EndpointInput.Query[Boolean] = query[Boolean]("wait")
    .default(false)
    .description("Wait up to `FILE_TRANSFER_WAIT_MAX` instead of `FILE_TRANSFER_WAIT_DEFAULT` if the server has no memory for a further transfer, then `503`")

  val fileRequest = header[Option[String]]("Range")
    .description("Only a part of the file, like `bytes=0-1023`")
    .and(header[Option[String]]("If-Range").description("Use `Range` only if the file still has this ETag"))
    .and(header[Option[String]]("If-None-Match").description("No content if the file still has this ETag"))
    .and(waitInput)
    .and(extractFromRequest(ConnectionEnd.of(_: ServerRequest)))
    .mapTo[FileRequest]

  def fileAnswer: EndpointOutput[FileAnswer] = fileAnswer(cacheTime)

  def fileAnswer(maxAge: String): EndpointOutput[FileAnswer] = {
    val cacheControl = header("cache-control", s"private, max-age=$maxAge")
    oneOf[FileAnswer](
      oneOfVariant(statusCode(StatusCode.Ok).and(fileResult).and(entityTag).and(cacheControl).and(acceptRanges).mapTo[WholeFile]),
      oneOfVariant(
        statusCode(StatusCode.PartialContent)
          .and(fileResult)
          .and(entityTag)
          .and(header[String]("Content-Range"))
          .and(cacheControl)
          .and(acceptRanges)
          .mapTo[PartOfFile]
      ),
      oneOfVariant(statusCode(StatusCode.NotModified).and(entityTag).and(cacheControl).mapTo[FileNotModified]),
      oneOfVariant(statusCode(StatusCode.RangeNotSatisfiable).and(header[String]("Content-Range")).mapTo[RangeNotSatisfiable])
    )
  }

  /** The content is loaded only if the client needs it. */
  def answer(request: FileRequest, file: FileInformation, loadContent: => FileContent): FileAnswer = {
    val tag = FileRequest.entityTag(file)
    if (request.isKnown(tag)) FileNotModified(tag)
    else {
      val content = loadContent
      request.part(content.length, tag) match {
        case None => WholeFile(FileResult(FileTransfers.download(content, content.length, request.isPatient, request.connection), file.filename), tag)
        case Some(FileRequest.NotSatisfiable) => RangeNotSatisfiable(s"bytes */${content.length}")
        case Some(part: FileRequest.Bytes) =>
          val partOfContent = content.copy(length = part.length, source = content.part(part.first, part.length))
          PartOfFile(
            FileResult(FileTransfers.download(partOfContent, content.length, request.isPatient, request.connection), file.filename),
            tag,
            s"bytes ${part.first}-${part.last}/${content.length}"
          )
      }
    }
  }

}
