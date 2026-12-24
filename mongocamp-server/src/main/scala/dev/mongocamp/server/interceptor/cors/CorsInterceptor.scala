package dev.mongocamp.server.interceptor.cors

import dev.mongocamp.server.interceptor.cors.Cors.KeyCorsHeaderOrigin
import dev.mongocamp.server.interceptor.cors.Cors.KeyCorsHeaderReferer
import dev.mongocamp.server.ActorHandler
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import sttp.model.Header
import sttp.monad.MonadError
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.interceptor._
import sttp.tapir.server.interpreter.BodyListener
import sttp.tapir.server.model.ServerResponse

class CorsInterceptor extends EndpointInterceptor[Future] {
  implicit val ex: ExecutionContext = ActorHandler.requestExecutionContext

  private def corsHeaderFromRequest(request: ServerRequest): List[Header] = {
    val origin = request.header(KeyCorsHeaderOrigin)
    val referer = request
      .header(KeyCorsHeaderReferer)
      .map(
        string => if (string.endsWith("/")) string.replaceAll("/$", "") else string
      )
    Cors.corsHeadersFromOrigin((origin ++ referer).headOption)
  }

  override def apply[B](responder: Responder[Future, B], endpointHandler: EndpointHandler[Future, B]): EndpointHandler[Future, B] = {
    new EndpointHandler[Future, B] {

      override def onDecodeSuccess[A, U, I](
        ctx: DecodeSuccessContext[Future, A, U, I]
      )(implicit monad: MonadError[Future], bodyListener: BodyListener[Future, B]): Future[ServerResponse[B]] = {
        endpointHandler
          .onDecodeSuccess(ctx)
          .map(
            serverResponse => serverResponse.copy(headers = serverResponse.headers ++ corsHeaderFromRequest(ctx.request))
          )
      }

      override def onSecurityFailure[A](
        ctx: SecurityFailureContext[Future, A]
      )(implicit monad: MonadError[Future], bodyListener: BodyListener[Future, B]): Future[ServerResponse[B]] = {
        endpointHandler
          .onSecurityFailure(ctx)
          .map(
            serverResponse => serverResponse.copy(headers = serverResponse.headers ++ corsHeaderFromRequest(ctx.request))
          )
      }

      override def onDecodeFailure(
        ctx: DecodeFailureContext
      )(implicit monad: MonadError[Future], bodyListener: BodyListener[Future, B]): Future[Option[ServerResponse[B]]] = {
        endpointHandler
          .onDecodeFailure(ctx)
          .map(
            serverResponse =>
              serverResponse.map(
                response => response.copy(headers = response.headers ++ corsHeaderFromRequest(ctx.request))
              )
          )
      }

    }

  }
}
