package dev.mongocamp.server.event.index

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.model.auth.UserInformation

case class DropIndexEvent(userInformation: UserInformation, collection: String, indexName: String) extends Event
