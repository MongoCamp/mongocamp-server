package dev.mongocamp.server.route.parameter

import sttp.tapir._

object ExtendedJsonFunctions {

  /** The query parameter `extendedJson` of the routes that return documents, see [[dev.mongocamp.server.converter.ExtendedJsonWriter]]. */
  val extendedJsonParameter: EndpointInput.Query[Option[String]] =
    query[Option[String]]("extendedJson")
      .description(
        "relaxed (the default), canonical or plain: relaxed and canonical are the documents with the types of their values as MongoDB Extended JSON ({\"$oid\": ...}, {\"$date\": ...}, {\"$numberDecimal\": ...}, integers beyond 2^53 {\"$numberLong\": ...}, canonical wraps every number), plain is the format of 1.x with ids and dates as text. A csv export is plain without the parameter."
      )
      .default(None)
}
