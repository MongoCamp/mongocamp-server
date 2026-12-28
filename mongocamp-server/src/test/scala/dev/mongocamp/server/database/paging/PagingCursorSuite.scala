package dev.mongocamp.server.database.paging

import dev.mongocamp.server.exception.MongoCampException
import org.mongodb.scala.bson.BsonArray
import org.mongodb.scala.bson.BsonString

class PagingCursorSuite extends munit.FunSuite {

  private val cursor = PagingCursor(List("_id" -> 1))

  private def token(length: Int): String = cursor.token(BsonArray(BsonString("x" * length)))

  test("a token has up to 1500 characters, a longer value is refused") {
    // Base64 without padding writes three bytes as four characters
    val longest = (1 to 1500).findLast(
      length => scala.util.Try(token(length)).isSuccess
    )
    assertEquals(longest.map(token(_).length), Some(1500))
    assertEquals(intercept[MongoCampException](token(longest.get + 1)).statusCode.code, 400)
  }

  test("only 1 and -1 are directions") {
    def cursorOf(direction: String) = PagingCursor(org.bson.BsonDocument.parse(s"{a: $direction}"))
    assertEquals(List("1", "-1", "1.0", "{$numberLong: '-1'}").map(cursorOf(_).fields.head), List("a" -> 1, "a" -> -1, "a" -> 1, "a" -> -1))
    List("0", "5", "-2", "0.5", "NaN", "'1'").foreach(
      direction => assertEquals(intercept[MongoCampException](cursorOf(direction)).statusCode.code, 400, direction)
    )
  }
}
