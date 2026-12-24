package dev.mongocamp.server.exception

import dev.mongocamp.server.converter.TapirSchema
import dev.mongocamp.server.route.JsonBody.jsonBody
import io.circe.generic.auto._
import sttp.tapir.generic.auto._
import sttp.tapir.header
import sttp.tapir.statusCode

object ErrorDefinition extends TapirSchema {

  final lazy val HeaderErrorMessage        = "x-error-message"
  final lazy val HeaderErrorCode           = "x-error-code"
  final lazy val HeaderErrorAdditionalInfo = "x-error-additional-info"

  /** A header has one line: a message of the database with line breaks would turn the answer into an error 500 without a body. */
  def headerText(text: String): String = Option(text).getOrElse("").replaceAll("\\p{Cntrl}+", " ").trim

  final lazy val errorHeaderParameter = header[Int](HeaderErrorCode)
    .example(100)
    .description("Error Code")
    .and(header[String](HeaderErrorMessage).example("Error Message").description("Message of the MongoCampException"))
    .and(header[String](HeaderErrorAdditionalInfo).example("Additional Error Info").description("Additional information for the MongoCampException"))
    .map(
      in => ErrorDescription(in._1, in._2, in._3)
    )(
      error => (error.code, headerText(error.msg), headerText(error.additionalInfo))
    )

  final lazy val errorEndpointDefinition = statusCode.and(jsonBody[ErrorDescription]).and(errorHeaderParameter)

}
