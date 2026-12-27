package dev.mongocamp.server

import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.http.scaladsl.model.HttpMessage

private[server] object RequestAttributes {

  /** Like `message.attribute(key)`, that one needs an implicit of Pekko that Scala 3.10 does not find any more. */
  def get[T](message: HttpMessage, key: AttributeKey[T]): Option[T] = message.attributes.get(key).map(_.asInstanceOf[T])
}
