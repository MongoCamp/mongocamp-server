package dev.mongocamp.server.jobs

import java.util.Locale
import org.quartz.CronExpression
import scala.util.control.NonFatal

/** The cron expressions of the jobs. Two formats are understood:
  *
  *   - with a `?`: an expression of Quartz (`0 0/5 * ? * * *`, 1 is Sunday), which always has a `?` for one of the two days
  *   - without a `?`: the common format, as in nuxt-mongocamp-server: 5 fields, 6 with the seconds in front, 7 with the year at the end, 0 and 7 are Sunday, or a
  *     nickname (`@daily`)
  */
object CronExpressions {

  private val Nicknames = Map(
    "@yearly"   -> "0 0 1 1 *",
    "@annually" -> "0 0 1 1 *",
    "@monthly"  -> "0 0 1 * *",
    "@weekly"   -> "0 0 * * 0",
    "@daily"    -> "0 0 * * *",
    "@midnight" -> "0 0 * * *",
    "@hourly"   -> "0 * * * *"
  )

  private val DayNames = List("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")
  private val LastDay  = "(\\w+?)#?L".r
  private val NthDay   = "(\\w+)#([1-5])".r
  private val DayRange = "(\\w+)-(\\w+)(?:/(\\d+))?".r
  private val DayStep  = "\\*/(\\d+)".r

  /** The expression for Quartz, an `IllegalArgumentException` with the reason if it is not valid. */
  def toQuartz(expression: String): String = {
    try {
      val quartz = if (expression.contains("?")) expression else convert(expression.trim)
      CronExpression.validateExpression(quartz)
      quartz
    }
    catch {
      case NonFatal(e) => throw new IllegalArgumentException(s"invalid cron expression '$expression': ${e.getMessage}", e)
    }
  }

  private def convert(expression: String): String = {
    val fields = Nicknames.getOrElse(expression.toLowerCase(Locale.ROOT), expression).toUpperCase(Locale.ROOT).split("\\s+").toList
    val (seconds, others, year) = fields.size match {
      case 5 => ("0", fields, Nil)
      case 6 => (fields.head, fields.tail, Nil)
      case 7 => (fields.head, fields.slice(1, 6), List(fields.last))
      case _ => throw new IllegalArgumentException("5, 6 or 7 fields or a nickname like @daily are expected")
    }
    val List(minutes, hours, dayOfMonth, month, dayOfWeek) = others: @unchecked
    val quartzDayOfWeek                                    = convertDayOfWeek(dayOfWeek)
    if (dayOfMonth != "*" && quartzDayOfWeek != "*") {
      throw new IllegalArgumentException("a day of the month and a day of the week cannot be combined, use two jobs")
    }
    val days = if (quartzDayOfWeek == "*") (dayOfMonth, "?") else ("?", quartzDayOfWeek)
    (List(seconds, minutes, hours, days._1, month, days._2) ++ year).mkString(" ")
  }

  private def convertDayOfWeek(field: String): String = field match {
    case NthDay(day, number) => s"${dayIndex(day) % 7 + 1}#$number"
    case LastDay(day)        => s"${dayIndex(day) % 7 + 1}L"
    case _ =>
      val days = field.split(",", -1).toList.flatMap(daysOf).map(_ % 7).distinct.sorted
      if (days.size == 7) "*" else days.map(DayNames).mkString(",")
  }

  private def daysOf(part: String): Seq[Int] = part match {
    case "*"                      => 0 to 6
    case DayStep(step)            => 0 to 6 by step.toInt
    case DayRange(from, to, step) => dayIndex(from) to dayIndex(to) by Option(step).fold(1)(_.toInt)
    case day                      => List(dayIndex(day))
  }

  private def dayIndex(day: String): Int =
    if (day.matches("[0-7]")) day.toInt
    else if (DayNames.contains(day)) DayNames.indexOf(day)
    else throw new IllegalArgumentException(s"'$day' is no day of the week")
}
