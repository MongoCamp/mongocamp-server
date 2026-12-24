package dev.mongocamp.server.interceptor

import dev.mongocamp.server.converter.LuceneQueryTools.InvalidFilterException
import dev.mongocamp.server.exception.ErrorDefinition.HeaderErrorAdditionalInfo
import dev.mongocamp.server.exception.ErrorDefinition.HeaderErrorCode
import dev.mongocamp.server.exception.ErrorDefinition
import dev.mongocamp.server.exception.ErrorDefinition.HeaderErrorMessage
import dev.mongocamp.server.exception.ErrorDescription
import io.circe.generic.auto._
import io.circe.syntax.EncoderOps
import scala.concurrent.Future
import sttp.model.Header
import sttp.model.StatusCode
import sttp.monad.MonadError
import sttp.tapir.server.interceptor.decodefailure.DecodeFailureHandler
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler.failureResponse
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler.respond
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler.FailureMessages
import sttp.tapir.server.interceptor.DecodeFailureContext
import sttp.tapir.server.model.ValuedEndpointOutput
import sttp.tapir.DecodeResult

case class MongoCampDefaultDecodeFailureHandler(
  respond: DecodeFailureContext => Option[(StatusCode, List[Header])],
  failureMessage: DecodeFailureContext => String,
  response: (StatusCode, List[Header], String) => ValuedEndpointOutput[_]
) extends DecodeFailureHandler[Future] {
  override def apply(ctx: DecodeFailureContext)(implicit monad: MonadError[Future]): Future[Option[ValuedEndpointOutput[_]]] = {
    monad.unit {
      respond(ctx) match {
        case Some((sc, hs)) =>
          val failureMsg = failureMessage(ctx)
          val additionalInfo = ctx.failure match {
            case DecodeResult.Error(_, InvalidFilterException(reason)) => reason
            case _                                                     => ""
          }
          val mongoCampException = ErrorDescription(4001, failureMsg, additionalInfo)
          Some(
            response(
              sc,
              hs ++ List(
                Header(HeaderErrorMessage, ErrorDefinition.headerText(mongoCampException.msg)),
                Header(HeaderErrorCode, mongoCampException.code.toString),
                Header(HeaderErrorAdditionalInfo, ErrorDefinition.headerText(mongoCampException.additionalInfo)),
                Header("Content-Type", "application/json")
              ),
              mongoCampException.asJson.toString()
            )
          )
        case None => None
      }
    }
  }
}

object MongoCampDefaultDecodeFailureHandler {
  def handler: MongoCampDefaultDecodeFailureHandler = MongoCampDefaultDecodeFailureHandler(respond, FailureMessages.failureMessage, failureResponse)
}
