package dev.mongocamp.server.file

import dev.mongocamp.server.exception.MongoCampException
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

class TransferBudgetSuite extends munit.FunSuite {

  // 300 for all, 100 only for small ones (up to 25)
  private def budget(waitingMax: Int = 10) = new TransferBudget(400, 100, waitingMax)

  private def isWaiting(r: TransferBudget#Reservation): Boolean = !r.granted.isCompleted
  private def isRunning(r: TransferBudget#Reservation): Boolean = r.granted.value.exists(_.isSuccess)
  private def isRefused(r: TransferBudget#Reservation): Boolean =
    r.granted.value.exists(_.failed.toOption.exists {
      case e: MongoCampException => e.statusCode.code == 503 && e.retryAfterSeconds.exists(_ > 0)
      case _                     => false
    })

  test("a transfer waits until there is a place, the first one first") {
    val b       = budget()
    val running = List.fill(3)(b.reserve(100, 1.minute))
    val waiting = List.fill(2)(b.reserve(100, 1.minute))
    assert(running.forall(isRunning) && waiting.forall(isWaiting))
    running.head.release()
    assert(isRunning(waiting.head) && isWaiting(waiting(1)))
    // only the first call counts
    running.head.release()
    assert(isWaiting(waiting(1)))
    assertEquals(b.state, TransferState(running = 3, waiting = 1, refused = 0, reservedBytes = 300))
  }

  test("small transfers have a place while large ones hold and wait for theirs") {
    val b = budget()
    (1 to 4).foreach(
      _ => b.reserve(100, 1.minute)
    )
    val small = List.fill(5)(b.reserve(20, 1.minute))
    assert(small.forall(isRunning))
    // the large one that waits is first in the part for all
    assert(isWaiting(b.reserve(20, 1.minute)))
  }

  test("small transfers use the part for all if no large one waits") {
    val b = budget()
    assert(List.fill(20)(b.reserve(20, 1.minute)).forall(isRunning))
    assert(isWaiting(b.reserve(20, 1.minute)))
  }

  test("a transfer never reserves more than the largest, one that does not fit runs alone") {
    val b = budget()
    b.reserve(1000000, 1.minute)
    assertEquals(b.state.reservedBytes, 100L)
    val tiny  = new TransferBudget(40, 100, 10)
    val first = tiny.reserve(100, 1.minute)
    val next  = tiny.reserve(100, 1.minute)
    assert(isRunning(first) && isWaiting(next))
    first.release()
    assert(isRunning(next))
    next.release()
    assertEquals(tiny.state, TransferState(0, 0, 0, 0))
  }

  test("a transfer is refused after its time, at once if too many wait or without a time") {
    val b = budget(waitingMax = 2)
    (1 to 3).foreach(
      _ => b.reserve(100, 1.minute)
    )
    assert(isRefused(b.reserve(100, 0.seconds)))
    val short = b.reserve(100, 100.millis)
    val long  = b.reserve(100, 1.minute)
    assert(isRefused(b.reserve(100, 1.minute)))
    Await.ready(short.granted, 5.seconds)
    assert(isRefused(short) && isWaiting(long))
    assertEquals(b.state, TransferState(3, 1, 3, 300))
  }

  test("a client that is gone does not keep the others waiting") {
    val b       = budget()
    val running = List.fill(3)(b.reserve(100, 1.minute))
    val gone    = b.reserve(100, 1.minute)
    val next    = b.reserve(100, 1.minute)
    gone.release()
    running.head.release()
    assert(isRunning(next))
    (next :: running).foreach(_.release())
    assertEquals(b.state, TransferState(0, 0, 0, 0))
  }

  test("nobody waits or starts when the server stops") {
    val b       = budget()
    val running = List.fill(3)(b.reserve(100, 1.minute))
    val waiting = b.reserve(100, 1.minute)
    b.close()
    assert(isRefused(waiting) && isRefused(b.reserve(1, 1.minute)))
    running.foreach(_.release())
    assertEquals(b.state.running, 0)
  }

  test("the memory for uploads is a third of the rest, less if the waiting ones need it, never too little") {
    val mb = 1024L * 1024
    assertEquals(FileTransfers.uploadMemory(300 * mb, 0), 100 * mb)
    assert(FileTransfers.uploadMemory(300 * mb, 10000) < 100 * mb)
    assertEquals(FileTransfers.uploadMemory(3 * mb, 0), 8 * mb)
    assertEquals(FileTransfers.uploadMemory(-100 * mb, 128), 8 * mb)
  }

  test("a waiting transfer leaves no timer, whether it starts, gives up or the server stops") {
    val b       = budget()
    val running = List.fill(3)(b.reserve(100, 1.hour))
    // timers of earlier suites can still end during this test, so there can be less
    val before  = TransferBudget.pendingTimers
    val starts  = b.reserve(100, 1.hour)
    val leaves  = b.reserve(100, 1.hour)
    val stopped = b.reserve(100, 1.hour)
    assert(TransferBudget.pendingTimers <= before + 3)
    running.head.release()
    assert(isRunning(starts))
    assert(TransferBudget.pendingTimers <= before + 2)
    leaves.release()
    assert(TransferBudget.pendingTimers <= before + 1)
    b.close()
    assert(isRefused(stopped))
    assert(TransferBudget.pendingTimers <= before)
  }

  test("the state tells all bytes of one that is larger than its part") {
    val tiny        = new TransferBudget(40, 100, 10)
    val reservation = tiny.reserve(100, 1.minute)
    assertEquals(tiny.state.reservedBytes, 100L)
    reservation.release()
    assertEquals(tiny.state.reservedBytes, 0L)
  }

}
