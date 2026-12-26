package dev.mongocamp.server.route.parameter.paging

/** @param count
  *   false: the answer has no number of all elements
  * @param after
  *   the end of the page before instead of a page number, empty for the first page
  */
case class Paging(rowsPerPage: Option[Long], page: Option[Long], count: Boolean = true, after: Option[String] = None)
