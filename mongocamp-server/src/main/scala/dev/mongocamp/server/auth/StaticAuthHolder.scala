package dev.mongocamp.server.auth

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.paging.PaginationResult
import dev.mongocamp.server.exception.MongoCampException.userOrPasswordException
import dev.mongocamp.server.model.auth.Role
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.service.ConfigurationService
import io.circe.generic.auto._
import io.circe.parser._
import java.security.MessageDigest

class StaticAuthHolder extends AuthHolder with LazyLogging {

  protected def userEntries: List[String] = ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyAuthUsers)

  protected def roleEntries: List[String] = ConfigurationService.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyAuthRoles)

  private lazy val users: List[UserInformation] = {
    userEntries
      .flatMap(
        string => {
          val user = decode[Option[UserInformation]](string).toOption.flatten
          // the default is an empty object. The text is not logged, it can contain a password
          if (user.isEmpty && string.replaceAll("\\s", "") != "{}")
            logger.error(s"an entry of ${DefaultConfigurations.ConfigKeyAuthUsers} is no valid user and is ignored")
          user
        }
      )
      // the configuration holds the plain passwords, a slow hash of them would protect nothing
      .map(
        userInfo => userInfo.copy(password = SecretHash.sha256(userInfo.password))
      )
  }

  private lazy val roles: List[Role] = {
    roleEntries
      .flatMap(
        string => {
          val role = decode[Option[Role]](string).toOption.flatten
          // the default is an empty object
          if (role.isEmpty && string.replaceAll("\\s", "") != "{}")
            logger.error(s"an entry of ${DefaultConfigurations.ConfigKeyAuthRoles} is no valid role and is ignored: $string")
          role
        }
      )
  }

  override def findUser(userId: String, password: String): UserInformation = {
    users
      .find(
        user => user.userId.equalsIgnoreCase(userId) && MessageDigest.isEqual(user.password.getBytes, SecretHash.sha256(password).getBytes)
      )
      .getOrElse(throw userOrPasswordException)
  }

  override def findUserOption(userId: String): Option[UserInformation] = {
    users.find(
      user => user.userId.equalsIgnoreCase(userId)
    )
  }

  override def findUserByApiKeyOption(apiKey: String): Option[UserInformation] = {
    users.find(
      user => user.apiKey.equals(Option(apiKey))
    )
  }

  override def findRoles(roles: List[String]): List[Role] = {
    roles.flatMap(
      string => this.roles.find(_.name.equalsIgnoreCase(string))
    )
  }

  override def allUsers(userToSearch: Option[String], paging: Paging): (List[UserInformation], PaginationInfo) = {
    val filteredUsers = users.filter(
      user => user.userId.toLowerCase().contains(userToSearch.getOrElse(user.userId).toLowerCase())
    )
    PaginationResult.listToPaginationResult(filteredUsers, paging)
  }

  override def allRoles(roleToSearch: Option[String], paging: Paging): (List[Role], PaginationInfo) = {
    val filteredRoles = roles.filter(
      user => user.name.toLowerCase.contains(roleToSearch.getOrElse(user.name).toLowerCase())
    )
    PaginationResult.listToPaginationResult(filteredRoles, paging)
  }

}
