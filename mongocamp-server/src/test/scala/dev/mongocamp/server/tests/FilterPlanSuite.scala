package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.LuceneQueryTools
import dev.mongocamp.server.converter.MongoCampBsonConverter
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.test.MongoCampBaseServerSuite

/** Which filters of a list use an index of the user, the guide says it. */
class FilterPlanSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val collection = "filter-plan"
  private lazy val dao   = MongoDatabase.databaseProvider.dao(collection)

  override def beforeAll(): Unit = {
    super.beforeAll()
    dao.drop().result()
    dao
      .insertMany(
        (1 to 200)
          .map(
            i => documentFromScalaMap(Map("name" -> s"Person $i", "code" -> s"c$i", "age" -> i, "other" -> i))
          )
          .toList
      )
      .result()
    dao.createIndexForField("name").result()
    dao.createIndexForField("code").result()
    dao.createIndexForField("age").result()
  }

  override def afterAll(): Unit = {
    dao.drop().result()
    super.afterAll()
  }

  /** Examined documents and index keys. */
  private def examined(query: String, caseInsensitive: Boolean = false): (Int, Int) = {
    val filter  = MongoCampBsonConverter.convertFields(LuceneQueryTools.toFilterMap(LuceneQueryTools.bodyFilter(Some(query), caseInsensitive), collection))
    val explain = dao.collection.find(filter).explain[org.mongodb.scala.Document]().result().toBsonDocument.getDocument("executionStats")
    (explain.getInt32("totalDocsExamined").getValue, explain.getInt32("totalKeysExamined").getValue)
  }

  private def documents(query: String, caseInsensitive: Boolean = false): Int = examined(query, caseInsensitive)._1

  test("a value, a prefix, a phrase and a range read only the documents that they find") {
    assertEquals(documents("code:c17"), 1)
    assertEquals(documents("code:c17*"), 11)
    assertEquals(documents("name:\"Person 17\""), 1)
    assertEquals(documents("age:17"), 1)
    assertEquals(documents("age:[17 TO 19]"), 3)
    assertEquals(documents("age:17 AND other:17"), 1)
    // only the keys of the prefix
    assert(examined("code:c17*")._2 <= 12)
  }

  test("a field without an index and an OR with one read all documents") {
    assertEquals(documents("other:17"), 200)
    assertEquals(documents("age:17 OR other:17"), 200)
  }

  test("without the case all keys of the index are read, but only the documents that are found") {
    assertEquals(examined("code:C17*", caseInsensitive = true), (11, 200))
  }

}
