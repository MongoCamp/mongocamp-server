package dev.mongocamp.server.interceptor.cors

import dev.mongocamp.server.interceptor.cors.Cors.KeyCorsHeaderOrigin
import org.apache.pekko.http.scaladsl.model.HttpHeader
import org.apache.pekko.http.scaladsl.model.HttpHeader.ParsingResult
import org.apache.pekko.http.scaladsl.model.HttpMethods._
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives.complete
import org.apache.pekko.http.scaladsl.server.Directives.extractRequestContext
import org.apache.pekko.http.scaladsl.server.Directives.options
import org.apache.pekko.http.scaladsl.server.Route
import scala.collection.mutable.ArrayBuffer

/** The CORS headers of the responses that are not created by an endpoint. */
private[server] object CorsPreflight {

  def preflightRequestHandler: Route = {
    extractRequestContext {
      ctx =>
        options {
          complete {
            val headers: ArrayBuffer[HttpHeader] = ArrayBuffer(corsHeaders(ctx.request): _*)
            headers += org.apache.pekko.http.scaladsl.model.headers.`Access-Control-Allow-Methods`(Seq(OPTIONS, POST, PUT, PATCH, GET, DELETE))
            HttpResponse(StatusCodes.OK).withHeaders(headers.toList)
          }
        }
    }
  }

  def corsHeaders(request: HttpRequest): List[HttpHeader] = {
    val originHeader = request.headers.find(_.is(KeyCorsHeaderOrigin.toLowerCase())).map(_.value())
    Cors
      .corsHeadersFromOrigin(originHeader)
      .map(
        header => httpHeader(header.name, header.value)
      )
  }

  def httpHeader(name: String, value: String): HttpHeader = HttpHeader.parse(name, value).asInstanceOf[ParsingResult.Ok].header

}
