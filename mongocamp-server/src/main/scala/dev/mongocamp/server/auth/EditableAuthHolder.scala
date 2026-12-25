package dev.mongocamp.server.auth

import dev.mongocamp.server.model.auth.Role
import dev.mongocamp.server.model.auth.UpdateRoleRequest
import dev.mongocamp.server.model.auth.UserInformation

/** An [[AuthHolder]] whose users and roles can be changed by the server. */
trait EditableAuthHolder extends AuthHolder {
  def addUser(userInformation: UserInformation): UserInformation

  def updateUsersRoles(userId: String, roles: List[String]): UserInformation

  def deleteUser(userId: String): Boolean

  /** Revokes the tokens of the user (the old password may have leaked), except `keepToken` (the token of a user who changes the own password). */
  def updatePasswordForUser(userId: String, newPassword: String, keepToken: Option[String] = None): Boolean

  def updateApiKeyUser(userId: String): String

  def addRole(role: Role): Role

  def updateRole(roleKey: String, roleUpdate: UpdateRoleRequest): Role

  def deleteRole(role: String): Boolean
}
