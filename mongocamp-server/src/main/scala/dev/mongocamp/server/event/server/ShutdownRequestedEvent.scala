package dev.mongocamp.server.event.server

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.model.auth.UserInformation

case class ShutdownRequestedEvent(userInformation: UserInformation, force: Boolean) extends Event
