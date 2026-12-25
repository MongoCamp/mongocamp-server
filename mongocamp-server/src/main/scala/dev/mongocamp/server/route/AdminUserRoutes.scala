package dev.mongocamp.server.route

import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.event.user._
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth._
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.service.ExistingResourceService
import io.circe.Decoder
import io.circe.generic.auto._
import scala.concurrent.Future
import sttp.capabilities.pekko.PekkoStreams
import sttp.capabilities.WebSockets
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir.path
import sttp.tapir.query
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.stringToPath

/** The endpoints to administrate users. Registered by [[AdminRoutes]]. */
object AdminUserRoutes extends BaseRoute {
  private val adminBase = adminEndpoint.in("admin").tag("Admin")

  // the roles are optional, like in the documentation of the API
  implicit private val userInformationDecoder: Decoder[UserInformation] = Decoder.instance(
    cursor =>
      for {
        userId   <- cursor.get[String]("userId")
        password <- cursor.get[String]("password")
        apiKey   <- cursor.get[Option[String]]("apiKey")
        roles    <- cursor.get[Option[List[String]]]("roles")
        disabled <- cursor.get[Option[Boolean]]("disabled")
      } yield UserInformation(userId, password, apiKey, roles.getOrElse(List()), disabled)
  )

  val listUsersEndpoint = adminBase
    .in("users")
    .in(query[Option[String]]("filter").description("filter after userId by contains"))
    .in(PagingFunctions.pagingParameter)
    .out(jsonBody[List[UserProfile]])
    .out(PagingFunctions.pagingHeaderOutput)
    .summary("List Users")
    .description("List all Users or filtered")
    .method(Method.GET)
    .name("listUsers")
    .serverLogic(
      _ => parameter => listUsers(parameter)
    )

  def listUsers(parameter: (Option[String], Paging)): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[UserProfile], PaginationInfo)]] = {
    Future.successful {
      val users = AuthHolder.handler.allUsers(parameter._1, parameter._2)
      Right(UserInformation.toResultUsers(users._1), users._2)
    }
  }

  val addUsersEndpoint = adminBase
    .in("users")
    .in(jsonBody[UserInformation])
    .out(jsonBody[UserProfile])
    .summary("Add User")
    .description("Add a new User")
    .method(Method.PUT)
    .name("addUser")
    .serverLogic(
      authUser => userInformation => addUser(authUser, userInformation)
    )

  def addUser(authUser: UserInformation, userInformation: UserInformation): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UserProfile]] = {
    Future.successful {
      if (userInformation.userId == null || userInformation.userId.isBlank || userInformation.userId.isEmpty) {
        throw MongoCampException("UserId could not be empty", StatusCode.PreconditionFailed)
      }
      val users = AuthHolder.editableHandler.addUser(userInformation)
      EventSystem.publish(CreateUserEvent(authUser, userInformation.withoutSecrets))
      Right(users.toResultUser)
    }
  }

  def getUser(loginToUpdate: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UserProfile]] = {
    Future.successful {
      Right(AuthHolder.editableHandler.findUser(loginToUpdate).toResultUser)
    }
  }

  val userEndpoint = adminBase
    .in("users")
    .in(path[String]("userId").description("UserId to search"))
    .out(jsonBody[UserProfile])
    .summary("UserProfile for userId")
    .description("Get UserProfile for user")
    .method(Method.GET)
    .name("getUser")
    .serverLogic(
      _ => loginToUpdate => getUser(loginToUpdate)
    )

  val updatePasswordEndpoint = adminBase
    .in("users")
    .in(path[String]("userId").description("UserId to Update"))
    .in("password")
    .in(jsonBody[PasswordUpdateRequest])
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Update Password")
    .description("Change Password of User. All tokens of the user are revoked.")
    .method(Method.PATCH)
    .name("updatePasswordForUser")
    .serverLogic(
      userInformation => loginToUpdate => updatePassword(userInformation, loginToUpdate)
    )

  def updatePassword(
    userInformation: UserInformation,
    parameter: (String, PasswordUpdateRequest)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    Future.successful {
      val response = AuthHolder.editableHandler.updatePasswordForUser(parameter._1, parameter._2.password)
      if (response) {
        EventSystem.publish(UpdatePasswordEvent(userInformation, parameter._1))
      }
      Right(JsonValue(response))
    }
  }

  val updateApiKeyEndpoint = adminBase
    .in("users")
    .in(path[String]("userId").description("UserId to Update"))
    .in("apikey")
    .out(jsonBody[JsonValue[String]])
    .summary("Update ApiKey")
    .description("Generate an new APIkey for the user. The key is only returned here, the server stores its hash.")
    .method(Method.PATCH)
    .name("gnerateNewApiKeyForUser")
    .serverLogic(
      loggedInUser => loginToUpdate => updateApiKey(loggedInUser, loginToUpdate)
    )

  def updateApiKey(loggedInUser: UserInformation, userId: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[String]]] = {
    Future.successful {
      val result = AuthHolder.editableHandler.updateApiKeyUser(userId)
      EventSystem.publish(UpdateApiKeyEvent(loggedInUser, userId))
      Right(JsonValue(result))
    }
  }

  val deleteUserEndpoint = adminBase
    .in("users")
    .in(path[String]("userId").description("UserId to Delete"))
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Delete User")
    .description("Delete User. All tokens of the user are revoked.")
    .method(Method.DELETE)
    .name("deleteUser")
    .serverLogic(
      loggedInUser => loginToUpdate => deleteUser(loggedInUser, loginToUpdate)
    )

  def deleteUser(loggedInUser: UserInformation, loginToUpdate: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    Future.successful {
      val response = AuthHolder.editableHandler.deleteUser(loginToUpdate)
      if (!response) throw ExistingResourceService.notFound(s"user $loginToUpdate does not exist")
      EventSystem.publish(DeleteUserEvent(loggedInUser, loginToUpdate))
      Right(JsonValue(response))
    }
  }

  val updateUserRolesEndpoint = adminBase
    .in("users")
    .in(path[String]("userId").description("UserId to Update"))
    .in("roles")
    .in(jsonBody[List[String]])
    .out(jsonBody[UserProfile])
    .summary("Update User Roles")
    .description("Update Roles of User")
    .method(Method.PATCH)
    .name("updateRolesForUser")
    .serverLogic(
      loggedInUser => loginToUpdate => updateRolesForUser(loggedInUser, loginToUpdate)
    )

  def updateRolesForUser(
    loggedInUser: UserInformation,
    loginToUpdate: (String, List[String])
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UserProfile]] = {
    Future.successful(Right {
      val userInformation = AuthHolder.editableHandler.updateUsersRoles(loginToUpdate._1, loginToUpdate._2)
      EventSystem.publish(UpdateUserRoleEvent(loggedInUser, loginToUpdate._2, loginToUpdate._1))
      userInformation.toResultUser
    })
  }

  lazy val changeEndpoints: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] =
    List(addUsersEndpoint, updateApiKeyEndpoint, updatePasswordEndpoint, updateUserRolesEndpoint, deleteUserEndpoint)

  lazy val readEndpoints: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] =
    List(listUsersEndpoint, userEndpoint)

}
