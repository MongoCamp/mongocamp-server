package dev.mongocamp.server.auth

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.paging.MongoPaginatedFilter
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.MongoDaoHolder.rolesDao
import dev.mongocamp.server.database.MongoDaoHolder.userDao
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.exception.MongoCampException.apiKeyException
import dev.mongocamp.server.exception.MongoCampException.userOrPasswordException
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest.all
import dev.mongocamp.server.model.auth.Grant
import dev.mongocamp.server.model.auth.Role
import dev.mongocamp.server.model.auth.UpdateRoleRequest
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.ModelConstants
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.SecureRandomText
import java.util.regex.Pattern
import org.mongodb.scala.model.Filters
import org.mongodb.scala.result.UpdateResult
import scala.util.Try
import sttp.model.StatusCode

class MongoAuthHolder extends EditableAuthHolder with LazyLogging {

  private val KeyUserId     = "userId"
  private val KeyApiKey     = "apiKey"
  private val KeyApiKeyHash = "apiKeyHash"
  private val KeyPassword   = "password"
  private val KeyRoles      = "roles"

  private val KeyName = "name"

  private val MinApiKeyLength = 16

  def createIndicesAndInitData(): Boolean = {
    // before the first user, so that a second instance that starts at the same time cannot create it again
    createUniqueIndex(userDao, KeyUserId)
    createUniqueIndex(rolesDao, KeyName)
    try {

      val givenPassword = givenAdminPassword(ConfigurationService.getConfigValue[Option[String]](DefaultConfigurations.ConfigKeyAuthAdminPassword))
      val newPassword   = givenPassword.getOrElse(SecureRandomText.alphanumeric(16))

      if (userDao.count().result() == 0) {
        val generatedUserId = "admin"
        val roleName        = "adminRole"
        // the user is the last one: without a user the next start does it again, so a crash never leaves an admin without rights
        if (findRole(roleName).isEmpty) {
          rolesDao
            .insertOne(
              Role(
                roleName,
                isAdmin = true,
                List(
                  Grant(all, read = true, write = true, administrate = true, ModelConstants.grantTypeCollection),
                  Grant(all, read = true, write = true, administrate = true, ModelConstants.grantTypeBucket)
                )
              )
            )
            .result()
        }
        userDao
          .insertOne(UserInformation(userId = generatedUserId, password = SecretHash.hashPassword(newPassword), apiKey = None, roles = List(roleName)))
          .result()

        if (givenPassword.isDefined) {
          logger.info(s"user $generatedUserId created with the password of ${DefaultConfigurations.ConfigKeyAuthAdminPassword}")
          if (newPassword.length < minPasswordLength)
            logger.warn(s"the password of ${DefaultConfigurations.ConfigKeyAuthAdminPassword} has less than $minPasswordLength characters, change it")
        }
        else {
          println("****************************************")
          println(s"* user: $generatedUserId")
          println(s"* Password: $newPassword")
          println("****************************************")
        }
      }
      createApiKeyIndices()
      hashApiKeys()
      true
    }
    catch {
      case e: Exception =>
        logger.error("could not initialize the users and roles", e)
        false
    }
  }

  /** An empty variable is no password: the admin gets a random one. */
  private[server] def givenAdminPassword(configured: Option[String]): Option[String] = configured.filterNot(_.isBlank)

  private def createUniqueIndex(dao: MongoDAO[?], field: String): Unit =
    Try(dao.createUniqueIndexForField(field).result()).failed.foreach(
      e => logger.error(s"could not create the unique index for $field: ${e.getMessage}")
    )

  /** At every start: the users of an older version or of a restored backup have no index, and every request with an api key looks for its user. */
  private def createApiKeyIndices(): Unit =
    List(KeyApiKeyHash, KeyApiKey).foreach(
      key =>
        Try(userDao.createIndexForField(key).result()).failed.foreach(
          e => logger.warn(s"could not create the index for $key: ${e.getMessage}")
        )
    )

  /** Stores the plain api keys of an older version as their hash. The keys stay valid, but they cannot be read any more. */
  def hashApiKeys(): Unit = {
    userDao
      .find(Map(KeyApiKey -> Map("$type" -> "string", "$ne" -> "")))
      .resultList()
      .flatMap(_.apiKey)
      .foreach(replacePlainApiKey)
  }

  private def replacePlainApiKey(apiKey: String): Unit = setFields(Map(KeyApiKey -> apiKey), apiKeyFields(apiKey))

  private def apiKeyFields(apiKey: String): Map[String, Any] = Map(KeyApiKey -> null, KeyApiKeyHash -> SecretHash.sha256(apiKey))

  /** Changes only these fields, the user can have more fields than this server knows. */
  private def setFields(filter: Map[String, Any], fields: Map[String, Any]): UpdateResult = userDao.updateOne(filter, Map("$set" -> fields)).result()

  override def findUserOption(userId: String) = {
    userDao.find(KeyUserId, userId).resultOption()
  }
  override def findUser(userId: String, password: String): UserInformation = {
    val user = findUserOption(userId).getOrElse {
      SecretHash.verifyNothing(password)
      throw userOrPasswordException
    }
    if (!SecretHash.verifyPassword(password, user.password)) {
      throw userOrPasswordException
    }
    if (SecretHash.needsUpgrade(user.password)) {
      // only if the password was not changed in the meantime
      val upgraded = SecretHash.hashPassword(password)
      if (setFields(Map(KeyUserId -> userId, KeyPassword -> user.password), Map(KeyPassword -> upgraded)).getMatchedCount == 1) user.copy(password = upgraded)
      // another login replaced it, or the password is a new one
      else
        findUserOption(userId)
          .filter(
            current => SecretHash.verifyPassword(password, current.password)
          )
          .getOrElse(throw userOrPasswordException)
    }
    else user
  }

  override def findRoles(roles: List[String]): List[Role] = {
    val searchMap = Map(KeyName -> Map("$in" -> roles))
    rolesDao.find(searchMap).resultList()
  }

  private def requirePassword(password: String): Unit =
    if (password == null || password.isBlank) throw MongoCampException.badRequestException("the password is empty")
    else if (password.length < minPasswordLength) throw MongoCampException.badRequestException(s"the password needs at least $minPasswordLength characters")

  private def minPasswordLength: Long = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyAuthPasswordMinLength)

  override def addUser(userInformation: UserInformation): UserInformation = {
    requirePassword(userInformation.password)
    if (findUserOption(userInformation.userId).isDefined) {
      throw MongoCampException("User already exists.", StatusCode.BadRequest)
    }
    val apiKey = userInformation.apiKey.filterNot(_.isBlank)
    // only its hash without a salt is stored, that needs a key that nobody can guess
    if (apiKey.exists(_.length < MinApiKeyLength)) throw MongoCampException.badRequestException(s"the api key needs at least $MinApiKeyLength characters")
    userDao.insertOne(userInformation.copy(password = SecretHash.hashPassword(userInformation.password), apiKey = None)).result()
    apiKey.foreach(
      key => setFields(Map(KeyUserId -> userInformation.userId), apiKeyFields(key))
    )
    findUser(userInformation.userId)
  }

  override def updateUsersRoles(userId: String, roles: List[String]): UserInformation = adminChange.synchronized {
    findUser(userId)
    requireAdminAfter(
      user => if (user.userId == userId) Some(user.copy(roles = roles)) else Some(user)
    )
    setFields(Map(KeyUserId -> userId), Map(KeyRoles -> roles))
    val updatedUser = findUser(userId)
    // the tokens of the user use the new roles right away
    TokenCache.refreshUserTokens(updatedUser)
    updatedUser
  }

  // two admins who delete each other at the same time would both pass the check
  private val adminChange = new Object()

  /** Without an admin nobody could change users and roles any more, 409 if the change takes the rights from the last one.
    *
    * @param userAfter
    *   the user after the change, None if it is deleted
    * @param isAdminRole
    *   whether a role is one of an admin after the change
    */
  private def requireAdminAfter(userAfter: UserInformation => Option[UserInformation], isAdminRole: Role => Boolean = _.isAdmin): Unit = {
    val roles                                              = rolesDao.find().resultList()
    val rolesBefore                                        = roles.filter(_.isAdmin).map(_.name).toSet
    val rolesAfter                                         = roles.filter(isAdminRole).map(_.name).toSet
    def isAdmin(user: UserInformation, names: Set[String]) = !user.disabled.contains(true) && user.roles.exists(names.contains)
    val admins = if (rolesBefore.isEmpty) Nil else userDao.find(Map(KeyRoles -> Map("$in" -> rolesBefore.toList))).resultList()
    // a server that has none (for example with other rights in the database) can still be changed
    val hadAdmin = admins.exists(isAdmin(_, rolesBefore))
    val keepsOne = admins.flatMap(userAfter(_)).exists(isAdmin(_, rolesAfter))
    if (hadAdmin && !keepsOne) throw MongoCampException("the last admin must stay an admin", StatusCode.Conflict)
  }

  override def deleteUser(userId: String): Boolean = adminChange.synchronized {
    requireAdminAfter(
      user => if (user.userId == userId) None else Some(user)
    )
    val insertResult = userDao.deleteOne(Map(KeyUserId -> userId)).result()
    val deleted      = insertResult.wasAcknowledged() && insertResult.getDeletedCount == 1
    if (deleted) {
      TokenCache.invalidateUserTokens(userId)
    }
    deleted
  }

  override def updatePasswordForUser(userId: String, newPassword: String, keepToken: Option[String]): Boolean = {
    requirePassword(newPassword)
    findUser(userId)
    val updateResult = setFields(Map(KeyUserId -> userId), Map(KeyPassword -> SecretHash.hashPassword(newPassword)))
    if (updateResult.wasAcknowledged() && updateResult.getMatchedCount == 1) {
      TokenCache.invalidateUserTokens(userId, keepToken)
    }
    updateResult.wasAcknowledged() && updateResult.getModifiedCount == 1
  }

  // synchronized: the tokens must not get the user from before a change of the roles
  override def updateApiKeyUser(userId: String): String = adminChange.synchronized {
    findUser(userId)
    val apiKey       = SecureRandomText.alphanumeric(ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyAuthApiKeyLength).toInt)
    val updateResult = setFields(Map(KeyUserId -> userId), apiKeyFields(apiKey))
    if (updateResult.wasAcknowledged() && updateResult.getModifiedCount == 1) {
      TokenCache.refreshUserTokens(findUser(userId))
      apiKey
    }
    else {
      throw MongoCampException("could not update apikey for user", StatusCode.BadRequest)
    }
  }

  override def findUserByApiKeyOption(apiKey: String): Option[UserInformation] = {
    if (apiKey == null) {
      throw apiKeyException
    }
    else {
      userDao.find(Map(KeyApiKeyHash -> SecretHash.sha256(apiKey))).resultOption().orElse {
        // a plain key of an older version that was not replaced at the start (a restored backup)
        val user = userDao.find(Map(KeyApiKey -> apiKey)).resultOption()
        user.foreach(
          _ => replacePlainApiKey(apiKey)
        )
        user.map(_.copy(apiKey = None))
      }
    }
  }

  override def allUsers(userToSearch: Option[String], pagingInfo: Paging): (List[UserInformation], PaginationInfo) = {
    val rowsPerPage = pagingInfo.rowsPerPage.getOrElse(PagingFunctions.DefaultRowsPerPage)
    val page        = pagingInfo.page.getOrElse(1L)
    if (userToSearch.isEmpty) {
      val databasePage = MongoPaginatedFilter(userDao).paginate(rowsPerPage, page)
      (databasePage.databaseObjects, databasePage.paginationInfo)
    }
    else {
      val filter       = Filters.regex(KeyUserId, Pattern.quote(userToSearch.get), "i")
      val databasePage = MongoPaginatedFilter(userDao, filter).paginate(rowsPerPage, page)
      (databasePage.databaseObjects, databasePage.paginationInfo)
    }
  }

  override def allRoles(roleToSearch: Option[String], pagingInfo: Paging): (List[Role], PaginationInfo) = {
    val rowsPerPage = pagingInfo.rowsPerPage.getOrElse(PagingFunctions.DefaultRowsPerPage)
    val page        = pagingInfo.page.getOrElse(1L)
    if (roleToSearch.isEmpty) {
      val databasePage = MongoPaginatedFilter(rolesDao).paginate(rowsPerPage, page)
      (databasePage.databaseObjects, databasePage.paginationInfo)
    }
    else {
      val filter       = Filters.regex(KeyName, Pattern.quote(roleToSearch.get), "i")
      val databasePage = MongoPaginatedFilter(rolesDao, filter).paginate(rowsPerPage, page)
      (databasePage.databaseObjects, databasePage.paginationInfo)
    }
  }

  override def addRole(role: Role): Role = {
    if (findRole(role.name).isDefined) {
      throw MongoCampException("UserRole already exists.", StatusCode.BadRequest)
    }
    rolesDao.insertOne(role).result()
    findRole(role.name).getOrElse(throw MongoCampException("could not create UserRole", StatusCode.BadRequest))
  }

  override def updateRole(roleKey: String, roleUpdate: UpdateRoleRequest): Role = adminChange.synchronized {
    val role = findRole(roleKey)
    if (role.isEmpty) {
      throw MongoCampException("UserRole not exists.", StatusCode.NotFound)
    }
    else {
      if (!roleUpdate.isAdmin) requireAdminAfter(Some(_), changed => changed.isAdmin && changed.name != roleKey)
      val updated = role.get.copy(isAdmin = roleUpdate.isAdmin, collectionGrants = roleUpdate.collectionGrants)
      rolesDao.replaceOne(Map(KeyName -> roleKey), updated).result()
      findRole(roleKey).getOrElse(throw MongoCampException("could not create UserRole", StatusCode.BadRequest))
    }
  }

  override def deleteRole(role: String): Boolean = adminChange.synchronized {
    requireAdminAfter(Some(_), deleted => deleted.isAdmin && deleted.name != role)
    // first the users: a name that stays with a user would give the user the rights of a later role with this name
    val members = userDao.find(Map(KeyRoles -> role)).resultList().map(_.userId)
    userDao.updateMany(Map(KeyRoles -> role), Map("$pull" -> Map(KeyRoles -> role))).result()
    members.flatMap(findUserOption).foreach(TokenCache.refreshUserTokens)
    val deleteResult = rolesDao.deleteOne(Map(KeyName -> role)).result()
    deleteResult.wasAcknowledged() && deleteResult.getDeletedCount == 1
  }
}
