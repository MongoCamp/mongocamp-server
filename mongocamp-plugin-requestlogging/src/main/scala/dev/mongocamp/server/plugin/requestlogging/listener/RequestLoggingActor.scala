package dev.mongocamp.server.plugin.requestlogging.listener

import com.mongodb.MongoBulkWriteException
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.plugin.requestlogging.database.RequestLoggingDatabase
import dev.mongocamp.server.BuildInfo
import java.net.InetAddress
import java.util.Date
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Timers
import org.mongodb.scala.model.InsertManyOptions
import org.mongodb.scala.ObservableFuture
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

/** Writes every request once, when it is completed, and many requests together. The actor never waits for the database: its mailbox has no limit, the entries it
  * holds have one.
  */
private[plugin] class RequestLoggingActor extends Actor with Timers with LazyLogging {
  import RequestLoggingActor._

  private implicit val ec: ExecutionContext = context.dispatcher
  private lazy val hostName                 = InetAddress.getLocalHost.toString
  private var entries                       = Vector[DatabaseRequestLoggingElement]()
  private var writing                       = Option.empty[Future[Any]]
  private var dropped                       = 0L

  timers.startTimerWithFixedDelay(Write, Write, WriteInterval)

  def receive: Receive = {

    case "info" =>
      logger.info(this.getClass.getSimpleName)

    case event: HttpRequestCompletedEvent =>
      if (EventSystem.isCoordinator) {
        if (entries.size < MaxEntries) {
          entries = entries :+ toElement(event)
        }
        else {
          dropped += 1
        }
        if (entries.size >= BatchSize) {
          write()
        }
      }

    case Write => write()

    case Written(batch, error) =>
      writing = None
      error match {
        case None =>
          if (entries.size >= BatchSize) {
            write()
          }
        case Some(e: MongoBulkWriteException) =>
          logger.error(s"${e.getWriteErrors.size()} requests are not in the request log: ${e.getMessage}", e)
        case Some(e) =>
          // the database is not available: again with the next timer
          logger.error(s"could not write to the request log, trying again: ${e.getMessage}", e)
          dropped += Math.max(0, batch.size + entries.size - MaxEntries)
          entries = (batch ++ entries).take(MaxEntries)
      }
  }

  private def write(): Unit =
    if (writing.isEmpty && entries.nonEmpty) {
      if (dropped > 0) {
        logger.warn(s"$dropped requests are not in the request log, the database is too slow")
        dropped = 0
      }
      val (batch, rest) = entries.splitAt(BatchSize)
      entries = rest
      val result = insert(batch).toFuture()
      writing = Some(result)
      result.onComplete(
        written => self ! Written(batch, written.failed.toOption)
      )
    }

  private def insert(batch: Vector[DatabaseRequestLoggingElement]) =
    RequestLoggingDatabase.requestLoggingDao.insertMany(batch, new InsertManyOptions().ordered(false))

  // the server ends: wait for the running write too
  override def postStop(): Unit =
    try {
      writing.foreach(Await.ready(_, 4.seconds))
      if (entries.nonEmpty) {
        insert(entries).result(4)
      }
    }
    catch {
      case e: Exception => logger.error(s"could not write to the request log: ${e.getMessage}", e)
    }

  private def toElement(event: HttpRequestCompletedEvent): DatabaseRequestLoggingElement =
    DatabaseRequestLoggingElement(
      // the start of the request
      new Date(event.eventDate.getTime - event.duration.getMillis),
      BuildInfo.name,
      BuildInfo.version,
      hostName,
      event.requestId,
      event.httpMethod,
      event.methodName,
      event.uri,
      event.remoteAddress,
      event.userId,
      event.duration.getMillis,
      event.responseCode,
      event.controller,
      event.controllerMethod,
      event.comment
    )

}

private[plugin] object RequestLoggingActor {
  val BatchSize     = 500
  val MaxEntries    = 10000
  val WriteInterval = 1.second

  private case object Write
  private case class Written(batch: Vector[DatabaseRequestLoggingElement], error: Option[Throwable])
}
