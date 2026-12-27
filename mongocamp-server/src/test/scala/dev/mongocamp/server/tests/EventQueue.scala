package dev.mongocamp.server.tests

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import java.util.concurrent.LinkedBlockingQueue
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props

/** The events from now on. Every test needs its own queue: a listener stays subscribed and collects the events of the following suites. */
object EventQueue {

  private class Listener(events: LinkedBlockingQueue[Event]) extends Actor {
    override def receive: Receive = {
      case event: Event => events.add(event)
    }
  }

  def subscribe(classes: Class[? <: Event]*): LinkedBlockingQueue[Event] = {
    val events   = new LinkedBlockingQueue[Event]()
    val listener = EventSystem.startActor(Props(new Listener(events)), s"eventQueue-${System.nanoTime()}")
    classes.foreach(EventSystem.subscribe(listener, _))
    events
  }
}
