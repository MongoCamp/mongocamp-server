package dev.mongocamp.server.auth

import com.github.blemale.scaffeine.Scaffeine
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.FailureCounter
import java.util.concurrent.ConcurrentHashMap
import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.util.Try
import sttp.model.StatusCode

/** `10/15m`: 10 failed logins in 15 minutes. */
case class LoginLimit(count: Int, windowMillis: Long)

object LoginLimit {

  /** None for a text that is no limit. */
  def parse(value: String): Option[LoginLimit] = value.replaceAll("\\s", "") match {
    case s"$count/$window" =>
      for {
        number   <- count.toIntOption if number > 0
        duration <- Try(Duration(if (window.headOption.exists(_.isDigit)) window else s"1$window")).toOption if duration.isFinite && duration.toMillis > 0
      } yield LoginLimit(number, duration.toMillis)
    case _ => None
  }
}

/** Counts per key in a sliding window: the count of the current window and the share of the previous one that is still in the last `windowMillis`. */
trait LoginCounterStore {
  protected def clock: () => Long

  def count(key: String, windowMillis: Long): Double

  /** Counts one and returns the new count. */
  def add(key: String, windowMillis: Long): Double
  def reset(key: String): Unit

  def secondsToNextWindow(windowMillis: Long): Long = math.max(1, math.ceil((windowMillis - clock() % windowMillis) / 1000.0).toLong)

  protected def weighted(current: Long, previous: Long, windowMillis: Long, now: Long): Double =
    current + previous * (1 - (now % windowMillis).toDouble / windowMillis)
}

/** The counts in the memory of the instance. */
class LoginCounter(protected val clock: () => Long = () => System.currentTimeMillis(), maxKeys: Int = 100000) extends LoginCounterStore {

  private case class Window(index: Long, windowMillis: Long, current: Int, previous: Int)

  private val windows = mutable.HashMap[String, Window]()

  def count(key: String, windowMillis: Long): Double = synchronized {
    val window = rotated(key, windowMillis)
    weighted(window.current, window.previous, windowMillis, clock())
  }

  def add(key: String, windowMillis: Long): Double = synchronized {
    val window = rotated(key, windowMillis)
    windows.put(key, window.copy(current = window.current + 1))
    if (windows.size > maxKeys) evict()
    weighted(window.current + 1, window.previous, windowMillis, clock())
  }

  def reset(key: String): Unit = synchronized(windows.remove(key))

  def size: Int = synchronized(windows.size)

  def clear(): Unit = synchronized(windows.clear())

  private def rotated(key: String, windowMillis: Long): Window = {
    val index = clock() / windowMillis
    windows.get(key).filter(_.windowMillis == windowMillis) match {
      case Some(window) if window.index == index     => window
      case Some(window) if window.index == index - 1 => Window(index, windowMillis, 0, window.current)
      case _                                         => Window(index, windowMillis, 0, 0)
    }
  }

  // the expired keys first, then the ones with the fewest failures: many logins with made up users must not push out a counter near its limit
  private def evict(): Unit = {
    val now = clock()
    windows.filterInPlace(
      (_, window) => now / window.windowMillis - window.index <= 1
    )
    val tooMany = windows.size - (maxKeys * 0.9).toInt
    if (tooMany > 0) {
      windows.toList
        .sortBy(
          entry => entry._2.current + entry._2.previous
        )
        .take(tooMany)
        .foreach(
          entry => windows.remove(entry._1)
        )
    }
  }
}

/** The attempts of a key that are checked right now. Many attempts at the same time would all see the count before the first failure, so no more of them run
  * than may still fail. The other ones wait, they are not refused: they can have the right password.
  */
private[auth] class RunningAttempts {

  private class Attempts {
    var running = 0
    var users   = 0
  }

  private val attempts = new ConcurrentHashMap[String, Attempts]()

  /** Runs the attempt with the failures that are known when it starts. */
  def withAttempt[A](key: String, limit: Int, failures: => Double)(attempt: Double => A): A = {
    val own = attempts.compute(
      key,
      (_, existing) => {
        val current = if (existing == null) new Attempts() else existing
        current.users += 1
        current
      }
    )
    try {
      val known = own.synchronized {
        var current = failures
        while (own.running > 0 && current < limit && current + own.running >= limit) {
          own.wait()
          current = failures
        }
        own.running += 1
        current
      }
      try attempt(known)
      finally
        own.synchronized {
          own.running -= 1
          own.notifyAll()
        }
    }
    finally
      attempts.computeIfPresent(
        key,
        (_, current) => {
          current.users -= 1
          if (current.users == 0) null else current
        }
      )
  }

  def size: Int = attempts.size()
}

private[server] object LoginAttempts {
  def tooMany(counter: LoginCounterStore, windowMillis: Long): MongoCampException = MongoCampException(
    "too many failed logins, try again later",
    StatusCode.TooManyRequests,
    ErrorCodes.rateLimited,
    retryAfterSeconds = Some(counter.secondsToNextWindow(windowMillis))
  )
}

/** Attempts of other instances, and for the wide limits also the ones of this instance, can reach a limit while a password is checked. So the limits are read
  * again after the check: from then on the answer is 429 for a wrong and for the right password, and the attempt tells nothing about the password.
  */
private[server] class LoginAttempts(counter: LoginCounterStore) {

  private type KeyLimit = (String, LoginLimit)

  private val running = new RunningAttempts()

  /** Runs the check of the password. Its failure counts for all limits, a success only resets the count of `own`. */
  def run[A](own: Option[KeyLimit], wide: List[KeyLimit])(check: => A): A = {
    wide.foreach(refuseAtLimit)
    own match {
      case None => counted(wide)(check)
      case Some((key, limit)) =>
        running.withAttempt(key, limit.count, counter.count(key, limit.windowMillis)) {
          failures =>
            if (failures >= limit.count) throw LoginAttempts.tooMany(counter, limit.windowMillis)
            val result = counted((key, limit) :: wide)(check)
            if (failures > 0) counter.reset(key)
            result
        }
    }
  }

  private def refuseAtLimit(keyLimit: KeyLimit): Unit = {
    val (key, limit) = keyLimit
    if (counter.count(key, limit.windowMillis) >= limit.count) throw LoginAttempts.tooMany(counter, limit.windowMillis)
  }

  private def counted[A](limits: List[KeyLimit])(check: => A): A = {
    val result =
      try check
      catch {
        case e: MongoCampException if e.statusCode == StatusCode.Unauthorized =>
          // every limit counts the failure, also when one of them is reached
          val reached = limits.filter {
            case (key, limit) => counter.add(key, limit.windowMillis) - 1 >= limit.count
          }
          throw reached.headOption
            .map(
              r => LoginAttempts.tooMany(counter, r._2.windowMillis)
            )
            .getOrElse(e)
      }
    limits.foreach(refuseAtLimit)
    result
  }
}

/** Limits the failed logins (`/auth/login`, Basic auth and the check of the current password) per user and client address with `RATE_LIMIT_LOGIN`, per address
  * for all users with `RATE_LIMIT_ADDRESS` (one password for many users) and per user for all addresses with `RATE_LIMIT_USER` (many addresses for one user).
  * The last two do not count for a user at an address with an earlier login, so that others cannot lock the user out. With the counts in the memory these
  * addresses are forgotten at a restart. At the limit every attempt answers 429, a successful one before it resets the count. The counts are in the memory of
  * the instance or, with `RATE_LIMIT_STORE=mongo`, shared by the instances in the database.
  *
  * Only failed attempts are counted: a client that sends many requests with Basic auth at the same time is never refused with the right password.
  */
object LoginLimiter extends LazyLogging {

  val StoreMemory = "memory"
  val StoreMongo  = "mongo"

  private val memoryCounter     = new LoginCounter()
  private lazy val mongoCounter = new MongoLoginCounter()

  private val memoryAttempts     = new LoginAttempts(memoryCounter)
  private lazy val mongoAttempts = new LoginAttempts(mongoCounter)

  private def sharedCounter: Boolean = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyRateLimitStore) == StoreMongo

  private def counter: LoginCounterStore = if (sharedCounter) mongoCounter else memoryCounter

  private def attempts: LoginAttempts = if (sharedCounter) mongoAttempts else memoryAttempts

  private val DefaultLimit     = LoginLimit(10, 15 * 60 * 1000L)
  private val DefaultWideLimit = LoginLimit(100, 15 * 60 * 1000L)

  // user and address of successful logins, for all instances also in the database with RATE_LIMIT_STORE=mongo. The counts there disappear after the window
  private val KnownFor       = 30.days
  private val knownAddresses = Scaffeine().expireAfterWrite(KnownFor).maximumSize(100000).build[String, Boolean]()

  private def limit(configKey: String, default: LoginLimit): Option[LoginLimit] = {
    val value = Option(ConfigurationService.getConfigValue[String](configKey)).getOrElse("")
    if (value.isBlank) {
      None
    }
    else {
      LoginLimit.parse(value).orElse {
        logger.warn(s"$configKey must look like 10/15m, the default is used instead of: $value")
        Some(default)
      }
    }
  }

  /** Forgets the counts and the known addresses in the memory. For tests, which can run more than once in a process. */
  private[server] def clearMemory(): Unit = {
    memoryCounter.clear()
    knownAddresses.invalidateAll()
  }

  private def isKnown(key: String): Boolean =
    knownAddresses.getIfPresent(key).isDefined || (sharedCounter && mongoCounter.count(s"known-$key", KnownFor.toMillis) > 0)

  private def remember(key: String): Unit = if (knownAddresses.getIfPresent(key).isEmpty) {
    knownAddresses.put(key, true)
    if (sharedCounter) mongoCounter.add(s"known-$key", KnownFor.toMillis)
  }

  /** Refused attempts are in the log and in the metrics, otherwise nobody would notice an attack. */
  private def reported[A](who: String, address: String)(check: => A): A =
    try check
    catch {
      case e: MongoCampException if e.statusCode == StatusCode.Unauthorized =>
        FailureCounter.Login.increment()
        logger.warn(s"login of $who from ${forLog(address)} refused")
        throw e
      case e: MongoCampException if e.statusCode == StatusCode.TooManyRequests =>
        FailureCounter.LoginLimit.increment()
        logger.warn(s"login of $who from ${forLog(address)} refused, too many failed logins")
        throw e
    }

  // sent by the client: it must not write lines of its own into the log
  private[auth] def forLog(text: String): String = text
    .take(100)
    .map(
      c => if (Character.isISOControl(c) || c == '\u2028' || c == '\u2029') '?' else c
    )

  def findUser(userId: String, password: String, address: String): UserInformation = reported(s"user '${forLog(userId)}'", address) {
    // hashed: a client chooses the length of the name; the same key as in nuxt-mongocamp-server
    val userKey = SecretHash.sha256(userId.toLowerCase).take(24)
    val key     = s"login:$userKey:$address"
    val wideLimits =
      if (isKnown(key)) Nil
      else
        limit(DefaultConfigurations.ConfigKeyRateLimitLoginAddress, DefaultWideLimit).map(s"login-address:$address" -> _).toList ++
          limit(DefaultConfigurations.ConfigKeyRateLimitLoginUser, DefaultWideLimit).map(s"login-user:$userKey" -> _)
    val ownLimit = limit(DefaultConfigurations.ConfigKeyRateLimitLogin, DefaultLimit).map(key -> _)
    val user     = attempts.run(ownLimit, wideLimits)(AuthHolder.handler.findUser(userId, password))
    remember(key)
    user
  }

  /** Wrong api keys are counted per address with `RATE_LIMIT_ADDRESS`. A key that was used before still works at the limit. */
  def findUserByApiKey(apiKey: String, address: String): UserInformation = reported("an api key", address) {
    val key        = s"apikey:${SecretHash.sha256(apiKey).take(24)}"
    val addressKey = s"apikey-address:$address"
    val wide       = if (isKnown(key)) None else limit(DefaultConfigurations.ConfigKeyRateLimitLoginAddress, DefaultWideLimit)
    wide
      .filter(
        l => counter.count(addressKey, l.windowMillis) >= l.count
      )
      .foreach(
        l => throw LoginAttempts.tooMany(counter, l.windowMillis)
      )
    val user = AuthHolder.handler.findUserByApiKeyOption(apiKey).getOrElse {
      wide.foreach(
        l => counter.add(addressKey, l.windowMillis)
      )
      throw MongoCampException.apiKeyException
    }
    remember(key)
    user
  }
}
