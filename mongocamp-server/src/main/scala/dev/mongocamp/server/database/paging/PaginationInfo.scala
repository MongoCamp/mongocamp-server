package dev.mongocamp.server.database.paging

/** `allCount` and `pagesCount` are None if the request does not want them (`count=none`). */
case class PaginationInfo(allCount: Option[Long], perPage: Long, page: Long, pagesCount: Option[Long])

object PaginationInfo {
  def apply(allCount: Long, perPage: Long, page: Long): PaginationInfo =
    PaginationInfo(Some(allCount), perPage, page, Some(Math.ceil(allCount.toDouble / perPage).toLong))
}
