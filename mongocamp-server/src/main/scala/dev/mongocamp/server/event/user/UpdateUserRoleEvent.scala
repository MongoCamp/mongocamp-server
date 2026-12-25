package dev.mongocamp.server.event.user

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.model.auth.UserInformation

/** @param userInformation
  *   who made the change
  * @param updatedUserId
  *   whose roles were changed
  */
case class UpdateUserRoleEvent(userInformation: UserInformation, userRoles: List[String], updatedUserId: String) extends Event
