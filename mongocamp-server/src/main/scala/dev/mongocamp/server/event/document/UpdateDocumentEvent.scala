package dev.mongocamp.server.event.document

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.UpdateResponse

/** @param oldValuesTruncated
  *   true if more documents are affected than `oldValues` has
  */
case class UpdateDocumentEvent(
  userInformation: UserInformation,
  updateResponse: UpdateResponse,
  oldValues: List[Map[String, Any]],
  oldValuesTruncated: Boolean = false
) extends Event
