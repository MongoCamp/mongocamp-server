package dev.mongocamp.server.route.parameter.paging

/** @param count
  *   false: the answer has no number of all elements
  */
case class Paging(rowsPerPage: Option[Long], page: Option[Long], count: Boolean = true)
