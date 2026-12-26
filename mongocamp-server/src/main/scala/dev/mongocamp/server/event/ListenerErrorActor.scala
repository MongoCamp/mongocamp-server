package dev.mongocamp.server.event

import dev.mongocamp.server.service.FailureCounter
import org.apache.pekko.actor.Actor
import org.apache.pekko.event.Logging

/** Counts the errors of the actors that listen to events. Pekko writes them to the log. */
private[event] class ListenerErrorActor extends Actor {
  def receive: Receive = {
    case _: Logging.Error => FailureCounter.EventListener.increment()
  }
}
