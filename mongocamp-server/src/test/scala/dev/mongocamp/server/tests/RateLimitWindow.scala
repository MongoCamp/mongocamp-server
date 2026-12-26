package dev.mongocamp.server.tests

import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt

/** The failed logins are counted in windows of the clock (`10/15m`: from 9:00 to 9:15). A test whose logins fail before and after such a change counts a bit less
  * than it expects, so it has to run inside of one window.
  */
object RateLimitWindow {

  private val LongestTest = 15.seconds

  def remaining(window: Duration, now: Long): Long = window.toMillis - now % window.toMillis

  /** Waits for the next window if the current one ends too soon for a test. */
  def awaitEnoughTime(window: Duration): Unit = {
    val left = remaining(window, System.currentTimeMillis())
    if (left < LongestTest.toMillis) Thread.sleep(left + 50)
  }
}
