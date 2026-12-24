package dev.mongocamp.server.route

import dev.mongocamp.server.converter.CirceSchema
import io.circe.Decoder
import io.circe.Encoder
import sttp.tapir.json.circe.TapirJsonCirce
import sttp.tapir.Codec
import sttp.tapir.Codec.JsonCodec
import sttp.tapir.DecodeResult
import sttp.tapir.Schema

/** The JSON bodies of all endpoints. A body with too many nested levels is a 400 before it is parsed: the stack overflow of its conversion ends the JVM, and a
  * body is read before the login is checked.
  */
object JsonBody extends TapirJsonCirce {

  implicit override def circeCodec[T: Encoder: Decoder: Schema]: JsonCodec[T] = {
    val codec = super.circeCodec[T]
    Codec.json[T](
      text =>
        if (CirceSchema.isTooDeep(text)) {
          DecodeResult.Error("", new IllegalArgumentException(s"the JSON has more than ${CirceSchema.MaxJsonDepth} nested levels"))
        }
        else {
          codec.rawDecode(text)
        }
    )(codec.encode)
  }

}
