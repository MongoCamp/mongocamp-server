package dev.mongocamp.server.auth

import com.github.blemale.scaffeine.Scaffeine
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder.handler
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.database.MongoDaoHolder.tokenCacheDao
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.jobs.CleanUpTokenJob
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.JobConfig
import dev.mongocamp.server.plugin.JobPlugin
import dev.mongocamp.server.service.ConfigurationService
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.HexFormat
import org.joda.time.DateTime
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._

object TokenCache extends LazyLogging {
  val keyToken   = "token"
  val keyValidTo = "validTo"
  val keyUserId  = "userId"

  /** The token database holds the SHA-256 of a token, not the token: whoever can read the collection cannot use the tokens. Tokens are long random values, so a
    * salt adds nothing.
    */
  def hashToken(token: String): String = {
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)))
  }

  // only the hash is looked for: a value that is read from the collection must never work as a token
  private def tokenFilter(token: String): Map[String, Any] = Map(keyToken -> hashToken(token))

  /** @param sequence
    *   the order in which the tokens were made
    * @param checkedAt
    *   when the token was read from or written to the database last
    */
  private case class CachedToken(
    user: UserInformation,
    sequence: Long,
    validTo: DateTime,
    sessionStart: Option[DateTime],
    checkedAt: Long = System.currentTimeMillis()
  )

  private val sequence = new AtomicLong()

  // Counts the ended tokens and the changed users. A check that read the database before such a change must not put its result into the memory after it.
  private val changes = new AtomicLong()

  private def change(update: => Unit): Unit = changes.synchronized {
    changes.incrementAndGet()
    update
  }

  private def cacheUnlessChanged(changesAtRead: Long, token: String, cached: CachedToken): Unit = changes.synchronized {
    if (changes.get() == changesAtRead) internalTokenCache.put(token, cached)
  }

  private lazy val internalTokenCache = {
    val cache = Scaffeine().recordStats().expireAfterWrite(cacheDuration)
    // a token that is pushed out is read from the database again, without the database it would be lost
    (if (authTokenCacheDB) cache.maximumSize(100000) else cache).build[String, CachedToken]()
  }

  try {
    val cleanUpJobClass = classOf[CleanUpTokenJob]
    JobPlugin.addJob(JobConfig(cleanUpJobClass.getSimpleName, cleanUpJobClass.getName, "", "0 0/5 * ? * * *", "CleanUp", 10))
  }
  catch {
    // every start and every instance adds it
    case e: MongoCampException if e.errorCode == ErrorCodes.jobAlreadyAdded => logger.debug("the job for the expired tokens exists")
    // the tokens still end, only their entries stay in the database
    case e: Throwable => logger.error("the job for the expired tokens could not be added", e)
  }
  // tokens that were replaced by a refresh: token -> epoch millis from which they are no longer valid
  private val supersededTokens = new ConcurrentHashMap[String, java.lang.Long]()

  private def authTokenCacheDB = ConfigurationService.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyAuthCacheDb)

  if (authTokenCacheDB) {
    tokenCacheDao.createUniqueIndexForField(keyToken).result()
    tokenCacheDao.createIndexForField(keyUserId).result()
    tokenCacheDao.createExpiringIndexForField(keyValidTo, 1.seconds).result()
  }

  def cacheDuration: FiniteDuration = {
    if (authTokenCacheDB) {
      FiniteDuration(5, TimeUnit.MINUTES)
    }
    else {
      val duration = ConfigurationService.getConfigValue[Duration](DefaultConfigurations.ConfigKeyAuthExpiringDuration)
      FiniteDuration(duration.toNanos, TimeUnit.NANOSECONDS)
    }
  }

  def validateToken(token: String): Option[UserInformation] = {
    if (isSuperseded(token)) None else validateKnownToken(token)
  }

  private def isSuperseded(token: String): Boolean = {
    Option(supersededTokens.get(token)).exists(
      revokeAt =>
        if (System.currentTimeMillis() >= revokeAt) {
          invalidateToken(token)
          true
        }
        else false
    )
  }

  private def validateKnownToken(token: String): Option[UserInformation] = {
    val cachedToken = internalTokenCache.getIfPresent(token).filter(_.validTo.isAfterNow)
    if (authTokenCacheDB && !cachedToken.exists(isFresh)) {
      val changesAtRead = changes.get()
      val userOption = tokenCacheDao
        .find(tokenFilter(token))
        .resultOption()
        .filter(
          tokenCache => {
            val result = new DateTime().isBefore(new DateTime(tokenCache.validTo))
            if (!result) {
              tokenCacheDao.deleteOne(Map(keyToken -> tokenCache.token)).asFuture()
            }
            result
          }
        )
        .flatMap(
          tokenCache =>
            handler
              .findUserOption(tokenCache.userId)
              .map(
                user => (user, tokenCache)
              )
        )
      userOption match {
        case Some((user, stored)) =>
          val order = cachedToken.map(_.sequence).getOrElse(sequence.incrementAndGet())
          cacheUnlessChanged(changesAtRead, token, CachedToken(user, order, stored.validTo, stored.sessionStart))
        // ended by another instance
        case None => forget(token)
      }
      userOption.map(_._1)
    }
    else {
      cachedToken.map(_.user)
    }
  }

  /** When the user of a valid token logged in, a refresh does not change it. */
  def sessionStart(token: String): Option[DateTime] = validateToken(token).flatMap(
    _ => internalTokenCache.getIfPresent(token).flatMap(_.sessionStart)
  )

  // another instance can end the token or change its user, so the copy in the memory is only used for AUTH_REVALIDATE_DURATION
  private def isFresh(cached: CachedToken): Boolean =
    System
      .currentTimeMillis() - cached.checkedAt < ConfigurationService.getConfigValue[Duration](DefaultConfigurations.ConfigKeyAuthRevalidateDuration).toMillis

  /** The token stays valid for the grace period (requests that are already on the way, concurrent clients) and is invalid afterwards. */
  def supersede(token: String, grace: FiniteDuration): Unit = {
    val now      = System.currentTimeMillis()
    val revokeAt = now + grace.toMillis
    // tokens that are never presented again would stay in the map
    // (the token is invalidated, not only forgotten, otherwise it would be valid again)
    supersededTokens
      .entrySet()
      .asScala
      .toList
      .filter(_.getValue.longValue() <= now)
      .foreach(
        entry => invalidateToken(entry.getKey)
      )
    supersededTokens.merge(token, revokeAt, (old, new_) => math.min(old.longValue(), new_.longValue()))
    if (authTokenCacheDB) {
      // the other instances read the token from the database when their local copy is gone
      tokenCacheDao
        .updateOne(
          tokenFilter(token) ++ Map(keyValidTo -> Map("$gt" -> new DateTime(revokeAt).toDate)),
          Map("$set" -> Map(keyValidTo -> new DateTime(revokeAt).toDate))
        )
        .asFuture()
    }
  }

  def invalidateToken(token: String): Unit = {
    // first the database: a check in between would read the token from there again
    try tokenCacheDao.deleteMany(tokenFilter(token)).resultOption()
    finally forget(token)
  }

  /** Whether the token was not ended, also not by another instance. */
  def isActive(token: String): Boolean =
    if (authTokenCacheDB)
      tokenCacheDao
        .find(tokenFilter(token))
        .resultOption()
        .exists(
          stored => new DateTime(stored.validTo).isAfterNow
        )
    else internalTokenCache.getIfPresent(token).exists(_.validTo.isAfterNow)

  /** Revokes the tokens of a user (password changed, user deleted). `keep` stays valid, so that a user who changes the own password stays logged in.
    *
    * Other instances that share the token database keep their in-memory copy for up to AUTH_REVALIDATE_DURATION.
    */
  def invalidateUserTokens(userId: String, keep: Option[String] = None): Unit = {
    if (authTokenCacheDB) {
      val filter: Map[String, Any] = keep match {
        case Some(token) => Map(keyUserId -> userId, keyToken -> Map("$ne" -> hashToken(token)))
        case None        => Map(keyUserId -> userId)
      }
      tokenCacheDao.deleteMany(filter).result()
    }
    change(tokensOfUser(userId).filterNot(keep.contains).foreach(forget))
  }

  /** A token holds a copy of its user (roles, api key) from the login, it is replaced when the user is changed. */
  def refreshUserTokens(userInformation: UserInformation): Unit = change {
    cachedTokensOfUser(userInformation.userId).foreach {
      case (token, cached) => internalTokenCache.put(token, cached.copy(user = userInformation))
    }
  }

  private def tokensOfUser(userId: String): List[String] = cachedTokensOfUser(userId).map(_._1)

  private def cachedTokensOfUser(userId: String): List[(String, CachedToken)] =
    internalTokenCache.asMap().filter(_._2.user.userId == userId).toList

  def saveToken(
    token: String,
    userInformation: UserInformation,
    validTo: DateTime,
    sessionStart: DateTime = new DateTime(),
    replacedToken: Option[String] = None
  ): Unit = {
    internalTokenCache.put(token, CachedToken(userInformation, sequence.incrementAndGet(), validTo, Some(sessionStart)))
    val element = dev.mongocamp.server.model.auth.TokenCacheElement(hashToken(token), userInformation.userId, validTo, Some(sessionStart))
    if (authTokenCacheDB) {
      // stored before the tokens are counted
      tokenCacheDao.insertOne(element).result()
    }
    val max = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyAuthTokensMaxPerUser)
    if (max > 0) endOldestTokens(userInformation.userId, token, replacedToken, max.toInt)
  }

  /** Every login and refresh makes a token, without a limit a stolen token could fill the collection. The new token is never ended, also if it expires before
    * the older ones. The token that it replaces counts, but has its grace period and is not ended here: the refresh with it would fail.
    */
  private def endOldestTokens(userId: String, newToken: String, replacedToken: Option[String], max: Int): Unit = {
    if (authTokenCacheDB) {
      // the replaced token is no session of its own, it only lives for the grace period
      val notCounted               = (newToken :: replacedToken.toList).map(hashToken)
      val others: Map[String, Any] = Map(keyUserId -> userId, keyToken -> Map("$nin" -> notCounted))
      val tooMany                  = tokenCacheDao.count(others).result().toInt - (max - 1)
      if (tooMany > 0) {
        val oldest = tokenCacheDao
          .find(others, sort = Map(keyValidTo -> 1), limit = tooMany)
          .resultList()
          .map(_.token)
          .toSet
        tokensOfUser(userId)
          .filter(
            token => oldest.contains(hashToken(token))
          )
          .foreach(forget)
        tokenCacheDao.deleteMany(Map(keyToken -> Map("$in" -> oldest.toList))).result()
      }
    }
    else {
      cachedTokensOfUser(userId)
        .filterNot(
          entry => entry._1 == newToken || replacedToken.contains(entry._1)
        )
        .sortBy(-_._2.sequence)
        .drop(max - 1)
        .foreach(
          entry => forget(entry._1)
        )
    }
  }

  private[server] def forget(token: String): Unit = change {
    internalTokenCache.invalidate(token)
    supersededTokens.remove(token)
  }
}
