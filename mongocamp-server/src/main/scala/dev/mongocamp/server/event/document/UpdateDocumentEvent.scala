package dev.mongocamp.server.event.document

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.UpdateResponse

/** An update of many documents publishes its former documents in several events.
  *
  * @param updateResponse
  *   the result of the whole request, the same in every part
  * @param oldValues
  *   the former documents of this part
  * @param part
  *   the number of the part, from 1
  * @param requestId
  *   the same for all parts of a request, None if there is only one document
  */
case class UpdateDocumentEvent(
  userInformation: UserInformation,
  updateResponse: UpdateResponse,
  oldValues: List[Map[String, Any]],
  part: Int = 1,
  parts: Int = 1,
  requestId: Option[String] = None
) extends Event
