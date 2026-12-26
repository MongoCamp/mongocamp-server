package dev.mongocamp.server.converter

import dev.mongocamp.driver.mongodb.schema.SchemaAnalysisField
import io.circe.generic.auto._
import io.circe.generic.semiauto.deriveDecoder
import io.circe.generic.semiauto.deriveEncoder
import io.circe.Decoder
import io.circe.Encoder
import sttp.tapir.generic.auto._
import sttp.tapir.Schema

// recursive type: circe auto derivation can not resolve it on Scala 3, so the codecs are derived explicitly (and lazily)
object SchemaAnalysisCodec {
  implicit lazy val schemaAnalysisFieldEncoder: Encoder[SchemaAnalysisField] = deriveEncoder[SchemaAnalysisField]
  implicit lazy val schemaAnalysisFieldDecoder: Decoder[SchemaAnalysisField] = deriveDecoder[SchemaAnalysisField]
  // must be a def, not a lazy val: the derivation needs this schema again for subFields while it is still running and a
  // Scala 3 lazy val would block on its own initialisation (tapir's derivation cache terminates the recursion instead)
  implicit def schemaAnalysisFieldSchema: Schema[SchemaAnalysisField] = Schema.derived[SchemaAnalysisField]
}
