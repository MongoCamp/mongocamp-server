package dev.mongocamp.server.route

import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.event.role.CreateRoleEvent
import dev.mongocamp.server.event.role.DeleteRoleEvent
import dev.mongocamp.server.event.role.UpdateRoleEvent
import dev.mongocamp.server.exception
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.model.auth._
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.service.ExistingResourceService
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

/** The endpoints to administrate roles. Registered by [[AdminRoutes]]. */
object AdminRoleRoutes extends BaseRoute {
  private val adminBase = adminEndpoint.in("admin").tag("Admin")

  val listRolesEndpoint = adminBase
    .in("roles")
    .in(query[Option[String]]("filter").description("filter after userId by contains"))
    .in(PagingFunctions.pagingParameter)
    .out(jsonBody[List[Role]])
    .out(PagingFunctions.pagingHeaderOutput)
    .summary("List Roles")
    .description("List all Roles or filtered")
    .method(Method.GET)
    .name("listRoles")
    .serverLogic(
      _ => parameter => listRoles(parameter)
    )

  def listRoles(parameter: (Option[String], Paging)): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Role], PaginationInfo)]] = {
    Future.successful {
      val users = AuthHolder.handler.allRoles(parameter._1, parameter._2)
      Right(users)
    }
  }

  val getRolesEndpoint = adminBase
    .in("roles")
    .in(path[String]("roleName").description("RoleKey to search"))
    .out(jsonBody[Role])
    .summary("Get Role")
    .description("Get Role by RoleKey")
    .method(Method.GET)
    .name("getRole")
    .serverLogic(
      _ => role => getRole(role)
    )

  def getRole(roleKey: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), Role]] = {
    Future.successful {
      val role = AuthHolder.handler.findRole(roleKey).getOrElse(throw exception.MongoCampException("Could not find UserRole", StatusCode.NotFound))
      Right(role)
    }
  }

  val addRolesEndpoint = adminBase
    .in("roles")
    .in(jsonBody[Role])
    .out(jsonBody[Role])
    .summary("Add Role")
    .description("Add a new Role")
    .method(Method.PUT)
    .name("addRole")
    .serverLogic(
      loggedInUser => role => addRole(loggedInUser, role)
    )

  def addRole(loggedInUser: UserInformation, role: Role): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), Role]] = {
    Future.successful {
      if (role.name == null || role.name.isBlank || role.name.isEmpty) {
        throw exception.MongoCampException("Role name could not be empty", StatusCode.PreconditionFailed)
      }
      val addResult = AuthHolder.editableHandler.addRole(role)
      EventSystem.publish(CreateRoleEvent(loggedInUser, role))
      Right(addResult)
    }
  }

  val deleteRolesEndpoint = adminBase
    .in("roles")
    .in(path[String]("roleName").description("RoleKey"))
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Delete Role")
    .description("Delete Role")
    .method(Method.DELETE)
    .name("deleteRole")
    .serverLogic(
      loggedInUser => role => deleteRole(loggedInUser, role)
    )

  def deleteRole(loggedInUser: UserInformation, role: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    Future.successful {
      val deleted = AuthHolder.editableHandler.deleteRole(role)
      if (!deleted) throw ExistingResourceService.notFound("Could not find UserRole")
      EventSystem.publish(DeleteRoleEvent(loggedInUser, role))
      Right(JsonValue(deleted))
    }
  }

  val updateRolesEndpoint = adminBase
    .in("roles")
    .in(path[String]("roleName").description("RoleKey"))
    .in(jsonBody[UpdateRoleRequest])
    .out(jsonBody[Role])
    .summary("Update Role")
    .description("Update Role")
    .method(Method.PATCH)
    .name("updateRole")
    .serverLogic(
      loggedInUser => parameter => updateRole(loggedInUser, parameter)
    )

  def updateRole(
    loggedInUser: UserInformation,
    parameter: (String, UpdateRoleRequest)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), Role]] = {
    Future.successful {
      val role = AuthHolder.editableHandler.updateRole(parameter._1, parameter._2)
      EventSystem.publish(UpdateRoleEvent(loggedInUser, parameter._1, parameter._2))
      Right(role)
    }
  }

  lazy val changeEndpoints: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] =
    List(addRolesEndpoint, updateRolesEndpoint, deleteRolesEndpoint)

  lazy val readEndpoints: List[ServerEndpoint[PekkoStreams with WebSockets, Future]] =
    List(listRolesEndpoint, getRolesEndpoint)

}
