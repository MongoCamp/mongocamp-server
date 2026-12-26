package dev.mongocamp.server.route.file

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationService
import sttp.capabilities.pekko.PekkoStreams
import sttp.tapir.header
import sttp.tapir.streamBinaryBody
import sttp.tapir.CodecFormat
object FileFunctions {
  def fileResult = streamBinaryBody(PekkoStreams)(CodecFormat.OctetStream()).toEndpointIO
    .and(header[Long]("Content-Length"))
    .and(header[String]("Content-Disposition"))
    .and(header[String]("Content-Type"))
    .mapTo[FileResult]
    .and(header("cache-control", "private, max-age=" + ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyFileCache)))
}
