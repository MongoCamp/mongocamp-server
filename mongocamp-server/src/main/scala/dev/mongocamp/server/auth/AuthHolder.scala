package dev.mongocamp.server.auth

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.exception.MongoCampException.apiKeyException
import dev.mongocamp.server.exception.MongoCampException.userNotFoundException
import dev.mongocamp.server.library.BuildInfo
import dev.mongocamp.server.model.auth._
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.service.ConfigurationService
import io.circe.syntax._
import io.circe.Json
import java.time.Instant
import java.util.UUID
import org.joda.time.DateTime
import pdi.jwt.JwtAlgorithm
import pdi.jwt.JwtCirce
import pdi.jwt.JwtClaim
import scala.concurrent.duration.Duration
import sttp.model.StatusCode

trait AuthHolder {
  def allUsers(userToSearch: Option[String], paging: Paging): (List[UserInformation], PaginationInfo)

  def allRoles(roleToSearch: Option[String], paging: Paging): (List[Role], PaginationInfo)

  def findUserOption(userId: String): Option[UserInformation]

  /** The user with this password (as the user typed it), 401 for a wrong one. */
  def findUser(userId: String, password: String): UserInformation

  def findUserByApiKeyOption(apiKey: String): Option[UserInformation]

  def findUserByApiKey(apiKey: String): UserInformation = findUserByApiKeyOption(apiKey).getOrElse(throw apiKeyException)

  def findUser(userId: String): UserInformation = findUserOption(userId).getOrElse(throw userNotFoundException)

  def findRoles(roles: List[String]): List[Role]

  def findRole(roles: String): Option[Role] = findRoles(List(roles)).headOption

  def findRoles(userInformation: UserInformation): List[Role] = findRoles(userInformation.roles)

  // The token only identifies the user. The server never reads the claims back (a token is validated against the TokenCache, which holds
  // the user), so roles and grants are not needed in it:
  // - grants make the token grow with every grant, and clients store it in cookies (about 4 KB per cookie) and send it as a header
  //   (proxies often limit headers to about 8 KB)
  // - the api key is a long-lived credential, and the token is exposed to clients (cookies, storage, logs)
  // Clients read roles, grants and the api key from the profile and permissions endpoints.
  def encodeToken(userProfile: UserProfile, expirationDate: DateTime): String = {
    val claim = JwtClaim(
      expiration = Some(expirationDate.toDate.toInstant.getEpochSecond),
      issuedAt = Some(Instant.now.getEpochSecond),
      // two tokens of a user in the same second would be identical otherwise, and revoking one would revoke the other
      jwtId = Some(UUID.randomUUID().toString),
      issuer = Some(s"${BuildInfo.name}/${BuildInfo.version}"),
      content = Json.obj("user" -> userProfile.user.asJson, "isAdmin" -> userProfile.isAdmin.asJson).noSpaces
    )
    val algo  = JwtAlgorithm.HS256
    val token = JwtCirce.encode(claim, ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthSecret), algo)
    token
  }

  /** @param sessionStart
    *   the time of the login if the token replaces another one. A session ends after AUTH_SESSION_MAX_DURATION, however often its token is refreshed
    * @param replacedToken
    *   the token of the refresh, the limit of tokens for a user does not end it
    */
  def generateLoginResult(user: UserInformation, sessionStart: Option[DateTime] = None, replacedToken: Option[String] = None) = {
    val resultUser   = user.toResultUser
    val now          = new DateTime()
    val start        = sessionStart.getOrElse(now)
    val lifetime     = ConfigurationService.getConfigValue[Duration](DefaultConfigurations.ConfigKeyAuthExpiringDuration)
    val maxOfSession = ConfigurationService.getConfigValue[Duration](DefaultConfigurations.ConfigKeyAuthSessionMaxDuration).toMillis
    val endOfToken   = now.plus(lifetime.toMillis)
    // 0s is no limit
    val expirationDate = if (maxOfSession > 0 && start.plus(maxOfSession).isBefore(endOfToken)) start.plus(maxOfSession) else endOfToken
    if (!expirationDate.isAfter(now)) throw MongoCampException("the session has ended, a new login is necessary", StatusCode.Unauthorized)
    val token = encodeToken(resultUser, expirationDate)
    TokenCache.saveToken(token, user, expirationDate, start, replacedToken)
    val loginResult = dev.mongocamp.server.model.auth.LoginResult(token, resultUser, expirationDate.toDate)
    loginResult
  }
}

object AuthHolder {
  private lazy val authHandlerType = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthHandler)
  def isMongoDbAuthHolder: Boolean = {
    authHandlerType.equalsIgnoreCase("mongo")
  }

  def isStaticAuthHolder: Boolean = authHandlerType.equalsIgnoreCase("static")

  lazy val handler: AuthHolder = {
    authHandlerType match {
      case s: String if isStaticAuthHolder =>
        new StaticAuthHolder()
      case s: String if isMongoDbAuthHolder =>
        val mongoHolder = new MongoAuthHolder()
        mongoHolder.createIndicesAndInitData()
        mongoHolder
      case _ =>
        throw MongoCampException("Unknown Auth Handler defined", StatusCode.InternalServerError)
    }
  }

  /** For the changes of users and roles. Only the mongo handler can do them, the call fails with a ClassCastException (answered with 500) for another one. */
  def editableHandler: EditableAuthHolder = handler.asInstanceOf[EditableAuthHolder]

  def findUserInformationByLoginRequest(loginInformation: Any): UserInformation = loginInformation match {
    case AuthInputWithAddress(credentials, address) => findUserByCredentials(credentials, address)
    case _                                          => throw MongoCampException.badAuthConfiguration()
  }

  private def findUserByCredentials(loginInformation: AuthInput, address: String): UserInformation = {
    val (bearer, basic, apiKey) = loginInformation match {
      case a: AuthInputBearer           => (a.bearerToken, None, None)
      case a: AuthInputBearerWithApiKey => (a.bearerToken, None, a.apiKey)
      case a: AuthInputToken            => (None, None, a.apiKey)
      case a: AuthInputBasicWithApiKey  => (None, a.basic, a.apiKey)
      case a: AuthInputBasic            => (None, a.basic, None)
      case a: AuthInputAllMethods       => (a.bearerToken, a.basic, a.apiKey)
      case a: AuthInputBearerWithBasic  => (a.bearerToken, a.basic, None)
      case _                            => throw MongoCampException.badAuthConfiguration()
    }
    // the first one that the client sent counts, a wrong token is not replaced by a right password
    val userInformation = bearer
      .map(TokenCache.validateToken(_).getOrElse(throw MongoCampException.unauthorizedException()))
      .orElse(
        basic.map(
          login => LoginLimiter.findUser(login.username, login.password.getOrElse("not_set"), address)
        )
      )
      .orElse(apiKey.filterNot(_.isBlank).map(LoginLimiter.findUserByApiKey(_, address)))
      .getOrElse(throw MongoCampException.unauthorizedException())
    requireEnabled(userInformation)
  }

  /** 401 for a disabled user. Checked after the password: only who knows it learns that the user is disabled. */
  def requireEnabled(user: UserInformation): UserInformation = {
    if (user.disabled.contains(true)) {
      throw MongoCampException("the user is disabled", StatusCode.Unauthorized, ErrorCodes.userDisabled)
    }
    user
  }
}
