package dev.mongocamp.server.tests

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.service.FailureCounter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import munit.FunSuite
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props

class EventSystemSuite extends FunSuite {

  test("a failing publish does not throw") {
    class NotSerializableEvent extends Event { val value = new Object() }
    EventSystem.publish(new NotSerializableEvent())
  }

  test("a listener that fails is counted and gets the next event") {
    val before   = FailureCounter.EventListener.count
    val received = new CountDownLatch(1)
    val listener = EventSystem.startActor(Props(new FailingListener(received)), s"failingListener-${System.nanoTime()}")
    EventSystem.subscribe(listener, classOf[ListenerTestEvent])
    EventSystem.publish(ListenerTestEvent(fails = true))
    EventSystem.publish(ListenerTestEvent(fails = false))
    assert(received.await(10, TimeUnit.SECONDS), "the event after the failure is lost")
    val deadline = System.currentTimeMillis() + 10000
    while (FailureCounter.EventListener.count == before && System.currentTimeMillis() < deadline) Thread.sleep(50)
    assert(FailureCounter.EventListener.count > before)
  }
}

case class ListenerTestEvent(fails: Boolean) extends Event

class FailingListener(received: CountDownLatch) extends Actor {
  def receive: Receive = {
    case ListenerTestEvent(true)  => throw new IllegalStateException("the listener fails")
    case ListenerTestEvent(false) => received.countDown()
  }
}
