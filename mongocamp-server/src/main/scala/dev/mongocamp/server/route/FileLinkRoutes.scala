package dev.mongocamp.server.route

import dev.mongocamp.server.converter.CirceSchema
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.file.FileAdapterHolder
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.FileLink
import dev.mongocamp.server.model.FileLinkRequest
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route.file.FileAnswer
import dev.mongocamp.server.route.file.FileFunctions
import dev.mongocamp.server.route.file.FileRequest
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.FileLinkService
import io.circe.generic.auto._
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object FileLinkRoutes extends BucketBaseRoute with RoutesPlugin {

  private val apiName = "File"

  val createLinkEndpoint = readBucketEndpoint
    .in("files")
    .in(path[String]("fileId").description("FileId of the file"))
    .in("link")
    .in(jsonBody[Option[FileLinkRequest]].description("`expiresIn`: seconds or a duration like `1h` (default), at most `FILE_LINK_MAX_DURATION`"))
    .out(jsonBody[FileLink])
    .summary("Signed link to a file")
    .description("A link that downloads this file without a login until it expires. Whoever has the link can download the file.")
    .tag(apiName)
    .method(Method.POST)
    .name("createFileLink")
    .serverLogic(
      collectionRequest => parameter => createLink(collectionRequest, parameter)
    )

  def createLink(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, Option[FileLinkRequest])
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), FileLink]] = {
    handle {
      val (fileId, request) = parameter
      val bucket            = authorizedCollectionRequest.collection
      BucketFileRoutes.getFileInformation(bucket, fileId)
      FileLinkService.create(bucket, fileId, request.flatMap(_.expiresIn))
    }
  }

  val revokeLinksEndpoint = administrateBucketEndpoint
    .in("links")
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Revoke all links")
    .description("End all signed links to the files of the bucket, needs the administrate right")
    .tag(apiName)
    .method(Method.DELETE)
    .name("revokeFileLinks")
    .serverLogic(
      collectionRequest => _ => revokeLinks(collectionRequest)
    )

  def revokeLinks(
    authorizedCollectionRequest: AuthorizedCollectionRequest
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    handle {
      ExistingResourceService.requireBucket(authorizedCollectionRequest.collection)
      FileLinkService.revokeAll(authorizedCollectionRequest.collection)
      JsonValue[Boolean](true)
    }
  }

  val signedFileEndpoint = baseEndpoint
    .in("files")
    .in("signed")
    .in(path[String]("token").description("Token of the link"))
    .in(FileFunctions.fileRequest)
    .out(FileFunctions.fileAnswer(maxAge = "0"))
    // the content comes from users and is sent without a login: it must not run scripts with the origin of the server
    .out(header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; sandbox"))
    .summary("File of a signed link")
    .description(
      "Download the file of a signed link, or a part of it with the header `Range`, without a login. `403` for a changed or revoked link, `410` for an expired one"
    )
    .tag(apiName)
    .method(Method.GET)
    .name("getSignedFile")
    .serverLogic(
      parameter => signedFile(parameter)
    )

  def signedFile(parameter: (String, FileRequest)): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), FileAnswer]] = {
    handle {
      val (token, request) = parameter
      val signed           = FileLinkService.verify(token)
      val file             = BucketFileRoutes.getFileInformation(signed.bucket, signed.fileId)
      FileFunctions.answer(request, file, FileAdapterHolder.handler.getFileContent(signed.bucket, file))
    }
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(createLinkEndpoint, revokeLinksEndpoint, signedFileEndpoint)

}
