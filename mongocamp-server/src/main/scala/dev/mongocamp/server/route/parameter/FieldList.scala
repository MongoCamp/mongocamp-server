package dev.mongocamp.server.route.parameter

import scala.collection.immutable.SeqMap

/** The parameters `sort` and `projection`: a list of field names. The order of the fields counts for a sort, so it has to stay. */
object FieldList {

  /** A leading `-` sorts descending. */
  def sort(fields: List[String]): Map[String, Any] =
    SeqMap.from(
      fields.map(
        field => if (field.startsWith("-")) field.substring(1) -> -1 else field -> 1
      )
    )

  def projection(fields: List[String]): Map[String, Any] = SeqMap.from(fields.map(_ -> 1))
}
