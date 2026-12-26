package dev.mongocamp.server.database.paging

/** `allCount` and `pagesCount` are None if the request does not want them (`count=none`). A list that is read with `after` has no `page`, `next` is the token of
  * its next page.
  */
case class PaginationInfo(allCount: Option[Long], perPage: Long, page: Option[Long], pagesCount: Option[Long], next: Option[String] = None)

object PaginationInfo {
  def apply(allCount: Long, perPage: Long, page: Long): PaginationInfo =
    PaginationInfo(Some(allCount), perPage, Some(page), Some(Math.ceil(allCount.toDouble / perPage).toLong))
}
