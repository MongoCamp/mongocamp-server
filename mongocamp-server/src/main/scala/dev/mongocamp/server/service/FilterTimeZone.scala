package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import java.time.ZoneId
import java.util.TimeZone
import org.joda.time.DateTimeZone
import scala.util.Try
import sttp.model.StatusCode

/** The time zone of dates without an offset in Lucene filters: an IANA name (`Europe/Berlin`) or an offset (`+05:30`). */
object FilterTimeZone {

  // the driver reads the dates with Joda-Time, a zone that it does not know would turn every date into a text
  def parse(name: String): Option[TimeZone] =
    Try {
      val timeZone = TimeZone.getTimeZone(ZoneId.of(name.trim))
      DateTimeZone.forTimeZone(timeZone)
      timeZone
    }.toOption

  def current: TimeZone = {
    val name = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyFilterTimeZone)
    // only possible for a value of the environment
    parse(name).getOrElse(
      throw MongoCampException(s"${DefaultConfigurations.ConfigKeyFilterTimeZone} is no time zone: $name", StatusCode.InternalServerError)
    )
  }
}
