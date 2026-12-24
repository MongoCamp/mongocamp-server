package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations
import io.circe.parser.decode
import scala.concurrent.duration.Duration
import scala.util.Try

/** Settings that protect the database. A wrong value must not switch the protection off without a notice, so the server refuses it. */
object ProtectiveSettings {

  private val OperatorLists = Set(DefaultConfigurations.ConfigKeyFilterOperatorsDenied, DefaultConfigurations.ConfigKeyAggregationStagesDenied)
  private val TimeLimits    = Set(DefaultConfigurations.ConfigKeyQueryMaxTime, DefaultConfigurations.ConfigKeyExportMaxTime)

  /** What is wrong with the text of an environment variable. */
  def problemOfText(key: String, text: String): Option[String] =
    if (OperatorLists.contains(key)) {
      if (decode[List[String]](text).exists(areOperators)) None
      else Some(s"""$key has to be a JSON list of operators, for example ["$$where"]. The shell must not replace the $$ in it""")
    }
    else if (TimeLimits.contains(key) && !isTimeLimit(text)) Some(s"$key has to be a time from 1ms to 24d, for example 60s, or 0s for no limit")
    else None

  def isValid(key: String, value: Any): Boolean = value match {
    case list: Iterable[?] if OperatorLists.contains(key) => areOperators(list)
    case text: String if TimeLimits.contains(key)         => isTimeLimit(text)
    case _                                                => true
  }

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
