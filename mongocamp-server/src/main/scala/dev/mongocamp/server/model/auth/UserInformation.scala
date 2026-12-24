package dev.mongocamp.server.model.auth

import dev.mongocamp.server.auth.AuthHolder

/** @param disabled
  *   a disabled user neither logs in nor sends requests, also with a token or an api key
  */
case class UserInformation(userId: String, password: String, apiKey: Option[String], roles: List[String], disabled: Option[Boolean] = None) {

  def withoutSecrets: UserInformation = copy(password = "", apiKey = None)

  // Java serialization, by which an event gets to the other instances of a cluster: neither the password (hash) nor the api key leaves this instance
  private def writeReplace(): AnyRef = withoutSecrets

  def getRoles: List[Role] = AuthHolder.handler.findRoles(this)

  /** The rights of the user, read from the roles now. Every call reads the roles, so use one result for all checks of a request, and never keep it longer: a right
    * that is taken away has to be gone with the next request.
    */
  def resolvePermissions: UserPermissions = UserPermissions(getRoles)

  def getGrants: List[Grant] = resolvePermissions.grants

  def getCollectionGrants: List[Grant] = resolvePermissions.collectionGrants

  def permissionsFor(collection: String): CollectionPermission = resolvePermissions.permissionsFor(collection)

  /** Every given collection the user may use in some way, with the resolved rights. */
  def permissionsFor(collections: List[String]): List[CollectionPermission] = resolvePermissions.permissionsFor(collections)

  def canRead(collection: String): Boolean = resolvePermissions.canRead(collection)

  def canWrite(collection: String): Boolean = resolvePermissions.canWrite(collection)

  def canAdministrate(collection: String): Boolean = resolvePermissions.canAdministrate(collection)

  def getBucketGrants: List[Grant] = resolvePermissions.bucketGrants

  def isAdmin: Boolean = resolvePermissions.isAdmin

  def toResultUser: UserProfile = toResultUser(resolvePermissions)

  def toResultUser(permissions: UserPermissions): UserProfile = UserProfile(userId, permissions.isAdmin, apiKey, roles, permissions.grants, disabled)

}

object UserInformation {

  /** The profiles of many users, the roles are read once for all users with the same roles. */
  def toResultUsers(users: List[UserInformation]): List[UserProfile] = {
    val permissions = users
      .map(_.roles)
      .distinct
      .map(
        roles => roles -> UserPermissions(AuthHolder.handler.findRoles(roles))
      )
      .toMap
    users.map(
      user => user.toResultUser(permissions(user.roles))
    )
  }

}
