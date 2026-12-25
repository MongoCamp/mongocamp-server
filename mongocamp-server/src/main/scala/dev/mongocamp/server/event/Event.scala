package dev.mongocamp.server.event

import java.util.Date
import java.util.UUID

// serializable itself: the other instances would create a new id and date otherwise
abstract class Event extends Serializable {
  val eventDate  = new Date()
  val id: String = UUID.randomUUID().toString
}
