package dev.mongocamp.server.database

import dev.mongocamp.server.database.paging.PagingCheck
import dev.mongocamp.server.exception.MongoCampException

class PagingCheckSuite extends munit.FunSuite {

  private def refused(rows: Long, page: Long): Unit =
    assertEquals(intercept[MongoCampException](PagingCheck.checkRange(rows, page)).statusCode.code, 400)

  test("rows and page have to be positive") {
    refused(0, 1)
    refused(-1, 1)
    refused(1, 0)
    refused(1, -1)
    PagingCheck.checkRange(1, 1)
  }

  test("the last page whose skipped documents fit into an Int is allowed") {
    val rows = 10L
    val last = Int.MaxValue / rows + 1
    PagingCheck.checkRange(rows, last)
    refused(rows, last + 1)
  }
}
