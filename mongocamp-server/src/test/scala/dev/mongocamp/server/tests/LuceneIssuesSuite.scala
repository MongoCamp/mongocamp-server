package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.test.client.api.DocumentApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.Date
import org.bson.types.ObjectId

/** The cases of the issues 69 and 70, every filter is right or answers 400. */
class LuceneIssuesSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val collection = "luceneIssues"
  private val values = List(
    "x:y", "star*", "stars", "(paren)", "paren", "x?y", "xzy", "a-b", "A&B", "a/b", "a b", "a", "b", "New York", "O'Brien", "say \"hi\"", "plus+sign", "Köln",
    "under_score", "[1]", "{d}", "e^f", "i!j", "back\\slash", "a && b", "NOT", "TO", "~"
  )
  private val ids = values.map(_ => new ObjectId())

  private def dao = MongoDatabase.databaseProvider.dao(collection)

  private def find(filter: String): Either[Int, List[Int]] = {
    val response = executeRequest(DocumentApi().listDocuments("", "", adminBearerToken, "")(collection, Some(filter), Seq(), Seq(), Some(100), Some(1)))
    response.body.fold(_ => Left(response.code.code), documents => Right(documents.map(_("n").toString.toDouble.toInt).toList.sorted))
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    dao.drop().result()
    // n = 0, 1, 2 ... the date is in the year 2000 + n, only the first five have the field "some"
    dao
      .insertMany(values.zipWithIndex.map {
        case (value, n) =>
          val day = Date.from(java.time.Instant.parse(f"${2000 + n}%04d-06-15T12:00:00Z"))
          documentFromScalaMap(Map("_id" -> ids(n), "city" -> value, "n" -> n, "d" -> day) ++ (if (n < 5) Map("some" -> n) else Map()))
      })
      .result()
  }

  override def afterAll(): Unit = {
    dao.drop().result()
    super.afterAll()
  }

  private val all = values.indices.toList

  test("a quoted value is compared exactly") {
    val wrong = values.zipWithIndex.flatMap {
      case (value, n) =>
        val filter = "city:\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        Option.when(find(filter) != Right(List(n)))(s"$filter: ${find(filter)}, expected $n")
    }
    assertEquals(wrong, Nil)
  }

  private def check(cases: (String, List[Int])*): Unit = {
    val wrong = cases.toList.flatMap { case (filter, expected) => Option.when(find(filter) != Right(expected))(s"$filter: ${find(filter)}, expected $expected") }
    assertEquals(wrong, Nil)
  }

  test("ids") {
    val id = ids(3).toHexString
    check(s"""_id:"$id"""" -> List(3), s"_id:$id" -> List(3), "_id:*" -> all, s"-_id:$id" -> all.filterNot(_ == 3))
  }

  test("ranges and comparisons") {
    check(
      "n:[5 TO *]"                                                        -> all.filter(_ >= 5),
      "n:[* TO 5]"                                                        -> all.filter(_ <= 5),
      "n:{5 TO *]"                                                        -> all.filter(_ > 5),
      "n:>=5"                                                             -> all.filter(_ >= 5),
      "n:>5"                                                              -> all.filter(_ > 5),
      "n:<=5"                                                             -> all.filter(_ <= 5),
      "n:<5"                                                              -> all.filter(_ < 5),
      "n:[5 TO 9]"                                                        -> (5 to 9).toList,
      "d:[2018-01-01T00:00:00Z TO *]"                                     -> all.filter(_ >= 18),
      "d:>=2018-01-01"                                                    -> all.filter(_ >= 18),
      "d:<2018-01-01"                                                     -> all.filter(_ < 18),
      "d:[2018-01-01 TO 2018-12-31]"                                      -> List(18),
      "d:[2018-01-01T00:00:00Z TO 2018-12-31T23:59:59.999Z]"              -> List(18)
    )
  }

  test("existence") {
    check(
      "_exists_:some"  -> List(0, 1, 2, 3, 4),
      "-_exists_:some" -> all.filter(_ > 4),
      "some:*"         -> List(0, 1, 2, 3, 4),
      "n:*"            -> all,
      "d:*"            -> all,
      "city:*"         -> all,
      "-some:*"        -> all.filter(_ > 4)
    )
  }

  test("negation") {
    val without = all.filterNot(Set(1, 2))
    check(
      "-(n:1 OR n:2)"                    -> without,
      "NOT (n:1 OR n:2)"                 -> without,
      "-( n:1 OR n:2 )"                  -> without,
      "-n:1 AND -n:2"                    -> without,
      "n:[0 TO 5] AND NOT (n:1 OR n:2)"  -> List(0, 3, 4, 5),
      "n:[0 TO 5] -(n:1 OR n:2)"         -> List(0, 3, 4, 5),
      "NOT (n:[0 TO 5] AND NOT n:3)"     -> (3 :: all.filter(_ > 5)),
      "-(n:>5 AND some:*)"               -> all,
      "-n:1 AND -n:2 AND -n:3"           -> all.filterNot(Set(1, 2, 3))
    )
  }
}
