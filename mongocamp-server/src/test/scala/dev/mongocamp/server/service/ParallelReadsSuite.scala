package dev.mongocamp.server.service

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import munit.FunSuite

class ParallelReadsSuite extends FunSuite {

  test("the answers have the order of the elements") {
    val result = ParallelReads.map((1 to 50).toList) {
      number =>
        Thread.sleep(50 - number)
        number * 2
    }
    assertEquals(result, (1 to 50).toList.map(_ * 2))
    assertEquals(ParallelReads.map(List.empty[Int])(identity), Nil)
  }

  test("the elements are read at the same time, but not all of them") {
    val together = new CountDownLatch(ParallelReads.Limit)
    val running  = new AtomicInteger()
    val most     = new AtomicInteger()
    ParallelReads.map((1 to 40).toList) {
      _ =>
        most.accumulateAndGet(running.incrementAndGet(), math.max(_, _))
        together.countDown()
        assert(together.await(10, TimeUnit.SECONDS), "one after another")
        running.decrementAndGet()
    }
    assertEquals(most.get(), ParallelReads.Limit)
  }

  test("an error reaches the caller") {
    interceptMessage[IllegalStateException]("broken")(
      ParallelReads.map(List(1, 2, 3))(
        n => if (n == 2) throw new IllegalStateException("broken") else n
      )
    )
  }

}
