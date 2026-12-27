package dev.mongocamp.server.database

import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt

class QueryTimeSuite extends munit.FunSuite {

  test("the wait for the answer is longer than the limit of the database, and long without a limit") {
    assertEquals(QueryTime.waitFor(5.seconds), 15.seconds)
    assertEquals(QueryTime.waitFor(Duration.Zero), LongOperation.MaxWait)
  }

}
