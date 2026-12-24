package dev.mongocamp.server.database

import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration

object LongOperation {

  /** The wait for operations whose time depends on the amount of data (update and delete many, import, index, copy). The driver waits 10 seconds by default: then
    * the client got an error for a write that had already changed a part of the documents.
    */
  val MaxWait: FiniteDuration = 1.hour
}
