package dev.mongocamp.server.route

import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.ClientAddress
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.converter.TapirSchema
import dev.mongocamp.server.exception
import dev.mongocamp.server.exception.ErrorDefinition.errorEndpointDefinition
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth._
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.GrantDenied
import io.circe.generic.semiauto.deriveEncoder
import io.circe.Encoder
import scala.concurrent.Future
import scala.language.implicitConversions
import sttp.model.headers.WWWAuthenticateChallenge
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.generic.auto.SchemaDerivation
import sttp.tapir.model.UsernamePassword

abstract class BaseRoute extends TapirSchema with SchemaDerivation {

  implicit def convertErrorResponseToResult(error: (StatusCode, ErrorDescription)): (StatusCode, ErrorDescription, ErrorDescription) =
    (error._1, error._2, error._2)

  /** `disabled` is only answered for a disabled user. */
  implicit protected val userProfileEncoder: Encoder[UserProfile] = {
    implicit val grantEncoder: Encoder[Grant] = deriveEncoder[Grant]
    deriveEncoder[UserProfile].mapJsonObject(
      profile => if (profile("disabled").exists(_.isNull)) profile.remove("disabled") else profile
    )
  }

  protected val baseEndpoint = endpoint.errorOut(errorEndpointDefinition)

  /** The address of the client, for the limit of the failed logins. It is not a part of the documentation. */
  protected lazy val clientAddress: EndpointInput[String] = extractFromRequest(ClientAddress.of)

  protected val securedEndpointDefinition = {
    val token               = auth.apiKey(header[Option[String]]("X-AUTH-APIKEY").example(Some("secret1234")).description("Static API Key of the User"))
    val bearer              = auth.bearer[Option[String]]()
    val basicAuth           = auth.basic[Option[UsernamePassword]](WWWAuthenticateChallenge.basic("mongocamp Login"))
    val isAuthBasicEnabled  = ConfigurationService.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyAuthBasic)
    val isAuthBearerEnabled = ConfigurationService.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyAuthBearer)
    val isAuthTokenEnabled  = ConfigurationService.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyAuthToken)

    val authInput = if (isAuthBearerEnabled && !isAuthBasicEnabled && !isAuthTokenEnabled) {
      bearer.mapTo[AuthInputBearer]
    }
    else if (isAuthBearerEnabled && isAuthBasicEnabled && !isAuthTokenEnabled) {
      bearer.and(basicAuth).mapTo[AuthInputBearerWithBasic]
    }
    else if (isAuthBearerEnabled && !isAuthBasicEnabled && isAuthTokenEnabled) {
      bearer.and(token).mapTo[AuthInputBearerWithApiKey]
    }
    else if (isAuthBearerEnabled && isAuthBasicEnabled && isAuthTokenEnabled) {
      bearer.and(basicAuth).and(token).mapTo[AuthInputAllMethods]
    }
    else if (!isAuthBearerEnabled && isAuthBasicEnabled && isAuthTokenEnabled) {
      basicAuth.and(token).mapTo[AuthInputBasicWithApiKey]
    }
    else if (!isAuthBearerEnabled && !isAuthBasicEnabled && isAuthTokenEnabled) {
      token.mapTo[AuthInputToken]
    }
    else if (!isAuthBearerEnabled && isAuthBasicEnabled && !isAuthTokenEnabled) {
      basicAuth.mapTo[AuthInputBasic]
    }
    else {
      throw exception.MongoCampException("not expected setting", StatusCode.InternalServerError)
    }
    baseEndpoint.securityIn((authInput: EndpointInput[? <: AuthInput]).asInstanceOf[EndpointInput[AuthInput]].and(clientAddress).mapTo[AuthInputWithAddress])
  }

  protected val securedEndpoint = securedEndpointDefinition.serverSecurityLogic(
    loginInformation => login(loginInformation)
  )
  protected val adminEndpoint = securedEndpointDefinition.serverSecurityLogic(
    loginInformation => loginAdmin(loginInformation)
  )

  lazy val mongoDbPath = "mongodb"

  /** The answer of a route. The body runs in the (virtual) thread of the request and may block, an exception is answered by the exception handler. */
  protected def handle[A](body: => A): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), A]] = Future.successful(Right(body))

  /** Login for a route of one collection or bucket, `denied` is the message if the user has not the right for it. */
  protected def authorizeResource(loginInformation: (AuthInput, String), denied: String)(
    allowed: (UserInformation, String) => Boolean
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), AuthorizedCollectionRequest]] = {
    Future.successful {
      val userInformation = AuthHolder.findUserInformationByLoginRequest(loginInformation._1)
      if (!allowed(userInformation, loginInformation._2)) {
        throw GrantDenied.exception(denied)
      }
      Right(AuthorizedCollectionRequest(userInformation, loginInformation._2))
    }
  }

  def login(loginInformation: Any): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UserInformation]] = {
    Future.successful {
      val userInformation: UserInformation = AuthHolder.findUserInformationByLoginRequest(loginInformation)
      Right(userInformation)
    }
  }

  def loginAdmin(loginInformation: Any): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UserInformation]] = {
    Future.successful {
      val userInformation: UserInformation = AuthHolder.findUserInformationByLoginRequest(loginInformation)
      if (userInformation.isAdmin) {
        Right(userInformation)
      }
      else {
        throw GrantDenied.exception("user not authorized for request")
      }
    }
  }

}
