package dev.mongocamp.server.tests

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import munit.FunSuite

class EventSystemSuite extends FunSuite {

  test("a failing publish does not throw") {
    class NotSerializableEvent extends Event { val value = new Object() }
    EventSystem.publish(new NotSerializableEvent())
  }
}
