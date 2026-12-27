package dev.mongocamp.server.tests
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.GenericObservable
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.test.client.api.IndexApi
import dev.mongocamp.server.test.client.model.IndexCreateRequest
import dev.mongocamp.server.test.client.model.IndexOptionsRequest
import dev.mongocamp.server.test.MongoCampBaseServerSuite

class IndexSuite extends MongoCampBaseServerSuite {

  lazy val adminApi: IndexApi = IndexApi()

  test("create complex index as admin") {
    val request = IndexCreateRequest(
      Map("fullIndex" -> -1, "secondParamIndex" -> -1),
      Some(IndexOptionsRequest(Some("complexIndex"), background = Some(false), unique = Some(true)))
    )
    val createResult = executeRequestToResponse(adminApi.createIndex("", "", adminBearerToken, "")(indexCollection, request))
    assertEquals(createResult.name, "complexIndex")
  }

  test("get index as admin") {
    val index = executeRequestToResponse(adminApi.index("", "", adminBearerToken, "")(indexCollection, "complexIndex"))
    assertEquals(index.name, "complexIndex")
    assertEquals(index.unique, true)
  }

  test("create unique index as admin") {
    val createResult = executeRequestToResponse(adminApi.createUniqueIndex("", "", adminBearerToken, "")(indexCollection, "uniqueField"))
    assertEquals(createResult.name, "uniqueField_1")
  }

  test("create text index as admin") {
    val createResult =
      executeRequestToResponse(
        adminApi.createTextIndex("", "", adminBearerToken, "")(indexCollection, "textField", Some(IndexOptionsRequest(defaultLanguage = Some("de"))))
      )
    assertEquals(createResult.name, "textField_text")
  }

  test("create index for field as admin") {
    val createResult = executeRequestToResponse(adminApi.createIndexForField("", "", adminBearerToken, "")(indexCollection, "fieldName", Some(false)))
    assertEquals(createResult.name, "fieldName_-1")
  }

  test("create expiration index as admin") {
    val createResult = executeRequestToResponse(adminApi.createExpiringIndex("", "", adminBearerToken, "")(indexCollection, "expiration", "90s", Some(false)))
    assertEquals(createResult.name, "expiration_-1")
    val stored = MongoDatabase.databaseProvider.dao(indexCollection).collection.listIndexes().resultList().find(_.getStringValue("name") == "expiration_-1")
    assertEquals(stored.map(_.getLongValue("expireAfterSeconds")), Some(90L))
  }

  test("list indices as admin") {
    val listResult = executeRequestToResponse(adminApi.listIndices("", "", adminBearerToken, "")(indexCollection))
    assertEquals(listResult.size, 6)
  }

  test("create complex index as user") {
    val request = IndexCreateRequest(
      Map("fullIndex" -> -1, "secondParamIndex" -> -1),
      Some(IndexOptionsRequest(Some("complexIndex"), background = Some(false), unique = Some(true)))
    )
    val response = executeRequest(adminApi.createIndex("", "", testUserBearerToken, "")(indexCollection, request))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  test("get index as user") {
    val response = executeRequest(adminApi.index("", "", testUserBearerToken, "")(indexCollection, "complexIndex"))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  test("create unique index as user") {
    val response = executeRequest(adminApi.createUniqueIndex("", "", testUserBearerToken, "")(indexCollection, "uniqueField"))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  test("create text index as user") {
    val response =
      executeRequest(
        adminApi.createTextIndex("", "", testUserBearerToken, "")(indexCollection, "textField", Some(IndexOptionsRequest(defaultLanguage = Some("de"))))
      )
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  test("create index for field as user") {
    val response = executeRequest(adminApi.createIndexForField("", "", testUserBearerToken, "")(indexCollection, "fieldName", Some(false)))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  test("create expiration index as user") {
    val response = executeRequest(adminApi.createExpiringIndex("", "", testUserBearerToken, "")(indexCollection, "expiration", "90s", Some(false)))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  test("list indices as user") {
    val response = executeRequest(adminApi.listIndices("", "", testUserBearerToken, "")(indexCollection))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for collection")
  }

  override def afterAll(): Unit = {
    MongoDatabase.databaseProvider.dao(indexCollection).drop().result()
  }

  test("a dropped index is reported as dropped and is gone") {
    val collection = "indexDropTest"
    val name       = executeRequestToResponse(adminApi.createIndexForField("", "", adminBearerToken, "")(collection, "droppedField", Some(true))).name
    try {
      assertEquals(executeRequestToResponse(adminApi.deleteIndex("", "", adminBearerToken, "")(collection, name)).dropped, true)
      assert(!executeRequestToResponse(adminApi.listIndices("", "", adminBearerToken, "")(collection)).exists(_.name == name))
    }
    finally MongoDatabase.databaseProvider.dao(collection).drop().result()
  }

}
