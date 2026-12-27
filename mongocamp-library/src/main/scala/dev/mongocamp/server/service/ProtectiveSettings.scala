package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations
import io.circe.parser.decode
import scala.concurrent.duration.Duration
import scala.util.Try

/** Settings that protect the database. A wrong value must not switch the protection off without a notice, so the server refuses it. */
object ProtectiveSettings {

  private val OperatorLists = Set(DefaultConfigurations.ConfigKeyFilterOperatorsDenied, DefaultConfigurations.ConfigKeyAggregationStagesDenied)
  private val TimeLimits    = Set(DefaultConfigurations.ConfigKeyQueryMaxTime, DefaultConfigurations.ConfigKeyExportMaxTime)
  private val Lifetimes     = Set(DefaultConfigurations.ConfigKeyAuthExpiringDuration, DefaultConfigurations.ConfigKeyFileLinkMaxDuration)

  private val WaitingTimes = Set(DefaultConfigurations.ConfigKeyFileTransferWaitDefault, DefaultConfigurations.ConfigKeyFileTransferWaitMax)

  private val NumberRanges = Map(
    DefaultConfigurations.ConfigKeyAuthApiKeyLength           -> (16L, 1024L),
    DefaultConfigurations.ConfigKeyAuthPasswordMinLength      -> (1L, 1024L),
    DefaultConfigurations.ConfigKeyImportMaxBytes             -> (0L, Long.MaxValue),
    DefaultConfigurations.ConfigKeyFileUploadMaxBytes         -> (0L, Long.MaxValue),
    DefaultConfigurations.ConfigKeyFileUploadMemoryMaxBytes   -> (0L, Long.MaxValue),
    DefaultConfigurations.ConfigKeyFileDownloadMemoryMaxBytes -> (0L, Long.MaxValue),
    DefaultConfigurations.ConfigKeyFileTransferWaitingMax     -> (0L, Int.MaxValue.toLong),
    DefaultConfigurations.ConfigKeyPagingMaxBytes             -> (0L, Long.MaxValue),
    DefaultConfigurations.ConfigKeyRequestMemoryMaxBytes      -> (0L, Long.MaxValue)
  )

  /** What is wrong with the text of an environment variable. */
  def problemOfText(key: String, text: String): Option[String] =
    if (OperatorLists.contains(key)) {
      if (decode[List[String]](text).exists(areOperators)) None
      else Some(s"""$key has to be a JSON list of operators, for example ["$$where"]. The shell must not replace the $$ in it""")
    }
    else if (TimeLimits.contains(key) && !isTimeLimit(text)) Some(s"$key has to be a time from 1ms to 24d, for example 60s, or 0s for no limit")
    else if (Lifetimes.contains(key) && !isLifetime(text)) Some(s"$key has to be a time greater than 0s, for example 24h")
    else if (key == DefaultConfigurations.ConfigKeyAuthSessionMaxDuration && !isSessionTime(text))
      Some(s"$key has to be a time, for example 30d, or 0s for no limit")
    else if (WaitingTimes.contains(key) && !isSessionTime(text)) Some(s"$key has to be a time, for example 30s, or 0s to refuse at once")
    else if (NumberRanges.contains(key) && !text.trim.toLongOption.exists(isInRange(key, _))) {
      val (min, max) = NumberRanges(key)
      Some(s"$key has to be a number from $min${if (max == Long.MaxValue) "" else s" to $max"}")
    }
    else None

  def isValid(key: String, value: Any): Boolean = value match {
    case list: Iterable[?] if OperatorLists.contains(key)                             => areOperators(list)
    case text: String if TimeLimits.contains(key)                                     => isTimeLimit(text)
    case text: String if Lifetimes.contains(key)                                      => isLifetime(text)
    case text: String if key == DefaultConfigurations.ConfigKeyAuthSessionMaxDuration => isSessionTime(text)
    case text: String if WaitingTimes.contains(key)                                   => isSessionTime(text)
    case number: Long                                                                 => isInRange(key, number)
    case _                                                                            => true
  }

  private def isInRange(key: String, number: Long): Boolean = NumberRanges
    .get(key)
    .forall(
      range => number >= range._1 && number <= range._2
    )

  private def isLifetime(text: String): Boolean = Try(Duration(text)).toOption.exists(
    duration => duration.isFinite && duration.toMillis > 0
  )

  private def isSessionTime(text: String): Boolean = Try(Duration(text)).toOption.exists(
    duration => duration.isFinite && duration.toMillis >= 0
  )

  // a variable that the shell replaced leaves an empty text or a single $
  private def areOperators(list: Iterable[?]): Boolean = list.forall {
    case text: String => text.trim.stripPrefix("$").nonEmpty
    case _            => false
  }

  // the database takes the milliseconds as a 32 bit number
  private def isTimeLimit(text: String): Boolean =
    Try(Duration(text)).toOption.exists(
      time => time.isFinite && (time.length == 0 || (time.toMillis >= 1 && time.toMillis <= Int.MaxValue))
    )
}
