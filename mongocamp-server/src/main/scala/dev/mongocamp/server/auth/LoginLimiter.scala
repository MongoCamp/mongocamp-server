package dev.mongocamp.server.auth

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.service.ConfigurationService
import scala.collection.mutable
import scala.concurrent.duration.Duration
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
class LoginCounter(clock: () => Long = () => System.currentTimeMillis(), maxKeys: Int = 100000) {

  private case class Window(index: Long, windowMillis: Long, current: Int, previous: Int)

  private val windows = mutable.HashMap[String, Window]()

  def count(key: String, windowMillis: Long): Double = synchronized {
    val window  = rotated(key, windowMillis)
    val elapsed = (clock() % windowMillis).toDouble / windowMillis
    window.current + window.previous * (1 - elapsed)
  }

  def add(key: String, windowMillis: Long): Unit = synchronized {
    val window = rotated(key, windowMillis)
    windows.put(key, window.copy(current = window.current + 1))
    if (windows.size > maxKeys) evict()
  }

  def reset(key: String): Unit = synchronized(windows.remove(key))

  def secondsToNextWindow(windowMillis: Long): Long = math.max(1, math.ceil((windowMillis - clock() % windowMillis) / 1000.0).toLong)

  def size: Int = synchronized(windows.size)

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
    windows.filterInPlace((_, window) => now / window.windowMillis - window.index <= 1)
    val tooMany = windows.size - (maxKeys * 0.9).toInt
    if (tooMany > 0) {
      windows.toList.sortBy(entry => entry._2.current + entry._2.previous).take(tooMany).foreach(entry => windows.remove(entry._1))
    }
  }
}

/** Limits the failed logins (`/auth/login`, Basic auth and the check of the current password) per user and client address with `RATE_LIMIT_LOGIN`. At the
  * limit every attempt answers 429, a successful one before it resets the count. The counts are in the memory of the instance.
  *
  * Only failed attempts are counted: a client that sends many requests with Basic auth at the same time is never refused with the right password.
  */
object LoginLimiter extends LazyLogging {

  private val counter = new LoginCounter()

  private val DefaultLimit = LoginLimit(10, 15 * 60 * 1000L)

  private def limit: Option[LoginLimit] = {
    val value = Option(ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyRateLimitLogin)).getOrElse("")
    if (value.isBlank) {
      None
    }
    else {
      LoginLimit.parse(value).orElse {
        logger.warn(s"${DefaultConfigurations.ConfigKeyRateLimitLogin} must look like 10/15m, the default is used instead of: $value")
        Some(DefaultLimit)
      }
    }
  }

  def findUser(userId: String, password: String, address: String): UserInformation = limit match {
    case None => AuthHolder.handler.findUser(userId, password)
    case Some(LoginLimit(count, windowMillis)) =>
      // hashed: a client chooses the length of the name
      val key = s"${SecretHash.sha256(userId.toLowerCase)}:$address"
      if (counter.count(key, windowMillis) >= count) {
        throw MongoCampException(
          "too many failed logins, try again later",
          StatusCode.TooManyRequests,
          ErrorCodes.rateLimited,
          retryAfterSeconds = Some(counter.secondsToNextWindow(windowMillis))
        )
      }
      try {
        val user = AuthHolder.handler.findUser(userId, password)
        counter.reset(key)
        user
      }
      catch {
        case e: MongoCampException if e.statusCode == StatusCode.Unauthorized =>
          counter.add(key, windowMillis)
          throw e
      }
  }
}
