package dev.mongocamp.server.route

import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.model.auth.AuthInput
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.auth.Grant
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.service.GrantDenied
import scala.concurrent.Future
import sttp.model.StatusCode
import sttp.tapir._

abstract class BucketBaseRoute extends BaseRoute {

  lazy val bucketBaseEndpoint = securedEndpointDefinition
    .securityIn(mongoDbPath)
    .securityIn("buckets")
    .securityIn(path[String]("bucketName").description("The name of your MongoDb Collection"))

  lazy val readBucketEndpoint = bucketBaseEndpoint.serverSecurityLogic(
    connection => loginRead(connection)
  )
  lazy val writeBucketEndpoint = bucketBaseEndpoint.serverSecurityLogic(
    connection => loginWrite(connection)
  )
  lazy val administrateBucketEndpoint = bucketBaseEndpoint.serverSecurityLogic(
    connection => loginAdministrate(connection)
  )

  def loginRead(loginInformation: (AuthInput, String)): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), AuthorizedCollectionRequest]] =
    authorize(loginInformation, _.read)

  def loginWrite(loginInformation: (AuthInput, String)): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), AuthorizedCollectionRequest]] =
    authorize(loginInformation, _.write)

  def loginAdministrate(loginInformation: (AuthInput, String)): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), AuthorizedCollectionRequest]] =
    authorize(loginInformation, _.administrate)

  private def authorize(
    loginInformation: (AuthInput, String),
    right: Grant => Boolean
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), AuthorizedCollectionRequest]] = {
    Future.successful {
      val userInformation = AuthHolder.findUserInformationByLoginRequest(loginInformation._1)
      if (!userInformation.resolvePermissions.hasBucketGrant(loginInformation._2, right)) {
        throw GrantDenied.exception("user not authorized for bucket")
      }
      Right(AuthorizedCollectionRequest(userInformation, loginInformation._2))
    }
  }

}
