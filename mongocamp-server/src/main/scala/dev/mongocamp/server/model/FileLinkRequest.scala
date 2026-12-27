package dev.mongocamp.server.model

import io.circe.generic.semiauto.deriveEncoder
import io.circe.Decoder
import io.circe.Encoder

/** @param expiresIn
  *   seconds or a duration like `1h`
  */
case class FileLinkRequest(expiresIn: Option[String])

object FileLinkRequest {

  private val secondsOrDuration: Decoder[String] = Decoder.decodeString.or(Decoder.decodeJsonNumber.map(_.toString))

  implicit val encoder: Encoder[FileLinkRequest] = deriveEncoder
  implicit val decoder: Decoder[FileLinkRequest] =
    Decoder.instance(_.get[Option[String]]("expiresIn")(using Decoder.decodeOption(using secondsOrDuration)).map(FileLinkRequest(_)))
}
