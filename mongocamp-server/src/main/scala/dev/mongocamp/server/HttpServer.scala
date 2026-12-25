package dev.mongocamp.server

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.exception.MongoCampExceptionHandler
import dev.mongocamp.server.interceptor._
import dev.mongocamp.server.interceptor.cors.CorsInterceptor
import dev.mongocamp.server.interceptor.RequestFunctions.requestIdAttributeKey
import dev.mongocamp.server.service.SecureRandomText
import org.apache.pekko.http.scaladsl.server.RequestContext
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import sttp.tapir.server.interceptor.exception.ExceptionInterceptor
import sttp.tapir.server.interceptor.metrics.MetricsRequestInterceptor
import sttp.tapir.server.interceptor.RequestInterceptor
import sttp.tapir.server.pekkohttp.PekkoHttpServerInterpreter
import sttp.tapir.server.pekkohttp.PekkoHttpServerOptions

object HttpServer extends LazyLogging {
  implicit val ex: ExecutionContext = ActorHandler.requestExecutionContext

  private val serverOptions: PekkoHttpServerOptions = {
    var serverOptions = PekkoHttpServerOptions.customiseInterceptors
      .prependInterceptor(RequestInterceptor.transformServerRequest {
        request =>
          val requestContext = request.underlying.asInstanceOf[RequestContext]
          val changedContext = requestContext.withRequest(
            UploadWriteBack.prepare(requestContext.request).addAttribute(requestIdAttributeKey, SecureRandomText.alphanumeric(10))
          )
          Future.successful(request.withUnderlying(changedContext))
      })
      // the exception handler is added as the last (innermost) interceptor, so that its responses also get the headers of the other interceptors (cors, server, request id)
      .exceptionHandler(None)
      // no 405 for a known path with another method: the import and the routes of the plugins come after, then the handler for unknown routes of the server
      .rejectHandler(None)
      .decodeFailureHandler(MongoCampDefaultDecodeFailureHandler.handler)
      .serverLog(MongoCampHttpServerLog.serverLog())
      .addInterceptor(new CorsInterceptor())
      .addInterceptor(new HeadersInterceptor())
      .addInterceptor(new ExceptionInterceptor[Future](new MongoCampExceptionHandler()))

    serverOptions = serverOptions.metricsInterceptor(new MetricsRequestInterceptor[Future](List(RequestLogging.responsesDuration()), List()))

    val options = serverOptions.options
    options.copy(createFile =
      request =>
        options
          .createFile(request)
          .map {
            file =>
              UploadWriteBack.register(request.underlying.asInstanceOf[RequestContext].request, file)
              file
          }
    )
  }

  val httpServerInterpreter: PekkoHttpServerInterpreter = PekkoHttpServerInterpreter(serverOptions)

}
