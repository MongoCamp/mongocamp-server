package dev.mongocamp.server.file

import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import scala.collection.mutable
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.Future
import scala.concurrent.Promise
import sttp.model.StatusCode

/** Memory for transfers of files that run at the same time. A transfer reserves what it holds at most and waits if there is no place.
  *
  * A quarter is only for small transfers, so that slow large ones never block all others. A transfer that is larger than its part runs alone in it.
  *
  * @param largest
  *   a transfer never holds more than this
  * @param waitingMax
  *   a waiting transfer needs memory too, the next one is refused at once
  */
class TransferBudget(val total: Long, largest: Long, waitingMax: Int) {

  private class Part(val size: Long) {
    var used: Long                           = 0
    val waiting: mutable.Queue[Reservation]  = mutable.Queue()
    def hasPlace(bytes: Long): Boolean       = used == 0 || used + bytes <= size
  }

  private val forSmall        = new Part(total / 4)
  private val general         = new Part(total - forSmall.size)
  private var running         = 0
  private var refused         = 0L
  private var closed          = false
  private val smallUpTo: Long = largest / 4

  class Reservation private[TransferBudget] (bytes: Long) {
    private[TransferBudget] val isSmall                           = bytes <= smallUpTo
    private[TransferBudget] val promise                           = Promise[Unit]()
    private[TransferBudget] var usedPart: Option[Part]            = None
    private[TransferBudget] var timeout: Option[ScheduledFuture[?]] = None

    /** Fails with `503` if there is no place in time. */
    def granted: Future[Unit] = promise.future

    private[TransferBudget] def startIn(part: Part): Boolean = {
      val starts = part.hasPlace(bytes)
      if (starts) {
        part.used += bytes
        running += 1
        usedPart = Some(part)
        timeout.foreach(_.cancel(false))
        promise.trySuccess(())
      }
      starts
    }

    /** Ends the transfer, or the waiting for it. Only the first call counts. */
    def release(): Unit = TransferBudget.this.synchronized {
      usedPart match {
        case Some(part) =>
          part.used -= bytes
          running -= 1
          usedPart = None
          startWaiting()
        case None => stopWaiting(this)
      }
    }
  }

  def reserve(bytes: Long, maxWait: FiniteDuration): Reservation = synchronized {
    val reservation = new Reservation(math.max(1, math.min(bytes, largest)))
    val queue       = queueOf(reservation)
    if (closed) refuse(reservation)
    else if (queue.isEmpty && start(reservation)) ()
    else if (waitingCount >= waitingMax || maxWait.toMillis <= 0) refuse(reservation)
    else {
      queue.enqueue(reservation)
      reservation.timeout = Some(
        TransferBudget.timer.schedule((() => synchronized(if (stopWaiting(reservation)) refused += 1)): Runnable, maxWait.toMillis, TimeUnit.MILLISECONDS)
      )
    }
    reservation
  }

  private def queueOf(reservation: Reservation) = (if (reservation.isSmall) forSmall else general).waiting

  private def start(reservation: Reservation): Boolean =
    if (reservation.isSmall) reservation.startIn(forSmall) || (general.waiting.isEmpty && reservation.startIn(general))
    else reservation.startIn(general)

  // who came first starts first
  private def startWaiting(): Unit =
    List(general, forSmall).foreach(
      part => while (part.waiting.headOption.exists(start)) part.waiting.dequeue()
    )

  private def refuse(reservation: Reservation): Unit = {
    refused += 1
    reservation.promise.tryFailure(TransferBudget.busy)
  }

  private def stopWaiting(reservation: Reservation): Boolean = {
    val wasWaiting = queueOf(reservation).removeFirst(_ eq reservation).isDefined
    if (wasWaiting) {
      reservation.timeout.foreach(_.cancel(false))
      reservation.promise.tryFailure(TransferBudget.busy)
      // it can have been the one the others had to wait for
      startWaiting()
    }
    wasWaiting
  }

  /** The server stops: nobody starts anymore, the running ones go on. */
  def close(): Unit = synchronized {
    closed = true
    List(general, forSmall).flatMap(_.waiting.removeAll()).foreach {
      reservation =>
        reservation.timeout.foreach(_.cancel(false))
        refuse(reservation)
    }
  }

  private def waitingCount: Int = general.waiting.size + forSmall.waiting.size

  def state: TransferState = synchronized(TransferState(running, waitingCount, refused, general.used + forSmall.used))
}

case class TransferState(running: Int, waiting: Int, refused: Long, reservedBytes: Long)

object TransferBudget {

  /** Tasks that wait for their time. A finished transfer leaves none, it would hold the content in memory. */
  private[server] def pendingTimers: Int = timer.getQueue.size()

  private val RetryAfterSeconds = 10L

  private def busy: MongoCampException =
    MongoCampException(
      "too many transfers of files at the same time, try again later",
      StatusCode.ServiceUnavailable,
      ErrorCodes.tooManyTransfers,
      retryAfterSeconds = Some(RetryAfterSeconds)
    )

  private[file] lazy val timer: ScheduledThreadPoolExecutor = {
    val executor = new ScheduledThreadPoolExecutor(1, Thread.ofPlatform().daemon().name("mongocamp-transfer-timer").factory())
    executor.setRemoveOnCancelPolicy(true)
    executor
  }
}
