package dev.mongocamp.server.route.parameter.paging
import dev.mongocamp.server.database.paging.PaginationInfo
import sttp.tapir.header
import sttp.tapir.query

object PagingFunctions {

  val rowsAndPage: sttp.tapir.EndpointInput[(Option[Long], Option[Long])] = query[Option[Long]]("rowsPerPage")
    .example(Some(DefaultRowsPerPage))
    .description("Count elements per page")
    .and(query[Option[Long]]("page").example(Some(1L)).description("Requested page of the ResultSets"))

  val pagingParameter = rowsAndPage.map(
    in => Paging(in._1, in._2)
  )(
    paging => (paging.rowsPerPage, paging.page)
  )

  private val CountExact = "exact"
  private val CountNone  = "none"

  /** For the lists whose elements the database has to count. */
  val pagingWithCountParameter = rowsAndPage
    .and(
      query[Option[String]]("count")
        .description(
          s"`$CountExact` (default): the headers have the number of all elements and pages. `$CountNone`: they are not counted and the two headers are missing, this is faster for large collections."
        )
        .validateOption(sttp.tapir.Validator.enumeration(List(CountExact, CountNone)))
    )
    .map(
      in => Paging(in._1, in._2, !in._3.contains(CountNone))
    )(
      paging => (paging.rowsPerPage, paging.page, Option.when(!paging.count)(CountNone))
    )

  val pagingHeaderOutput = header[Long](HeaderPaginationCountRows)
    .example(200)
    .description("count all elements")
    .and(header[Long](HeaderPaginationPerPage).example(20).description("Count elements per page"))
    .and(header[Long](HeaderPaginationPage).example(1).description("Current page"))
    .and(header[Long](HeaderPaginationPagesCount).example(10).description("Count pages"))
    .map(
      out => PaginationInfo(Some(out._1), out._2, out._3, Some(out._4))
    )(
      info => (info.allCount.getOrElse(0L), info.perPage, info.page, info.pagesCount.getOrElse(0L))
    )

  /** The output for [[pagingWithCountParameter]]. */
  val pagingOptionalCountOutput = header[Option[Long]](HeaderPaginationCountRows)
    .example(Some(200L))
    .description("count all elements, missing with `count=none`")
    .and(header[Long](HeaderPaginationPerPage).example(20).description("Count elements per page"))
    .and(header[Long](HeaderPaginationPage).example(1).description("Current page"))
    .and(header[Option[Long]](HeaderPaginationPagesCount).example(Some(10L)).description("Count pages, missing with `count=none`"))
    .map(
      out => PaginationInfo(out._1, out._2, out._3, out._4)
    )(
      info => (info.allCount, info.perPage, info.page, info.pagesCount)
    )

  final lazy val HeaderPaginationPerPage    = "x-pagination-rows-per-page"
  final lazy val HeaderPaginationPage       = "x-pagination-current-page"
  final lazy val HeaderPaginationCountRows  = "x-pagination-count-rows"
  final lazy val HeaderPaginationPagesCount = "x-pagination-count-pages"
  final lazy val DefaultRowsPerPage: Long   = 100
}
