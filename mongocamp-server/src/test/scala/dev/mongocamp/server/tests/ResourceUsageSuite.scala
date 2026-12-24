package dev.mongocamp.server.tests

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.converter.MongoCampBsonConverter
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.event.user.LoginEvent
import dev.mongocamp.server.file.GridFsFileAdapter
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.plugin.JobPlugin
import dev.mongocamp.server.service.SchemaService
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.api.AuthApi
import dev.mongocamp.server.test.client.api.CollectionApi
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import org.mongodb.scala.bson.collection.immutable.Document
import scala.collection.immutable.ListMap

/** What a request and the server itself use: connections, queries, files and the size of an answer. */
class ResourceUsageSuite extends MongoCampBaseServerSuite {

  private val SchemaCollection = "resourceUsageSchema"

  private def schemaOf(document: Map[String, Any], depth: Int) = {
    val dao = MongoDatabase.databaseProvider.dao(SchemaCollection)
    try {
      dao.insertOne(documentFromScalaMap(document)).result()
      val admin = AuthHolder.handler.findUser(TestAdditions.adminUser)
      SchemaService.detectSchema(AuthorizedCollectionRequest(admin, SchemaCollection), depth, None)
    }
    finally dao.drop().result()
  }

  test("the jobs use few connections, each of them is a MongoClient".tag(ServerInProcess)) {
    assert(JobPlugin.provider.getDataSource.getMaximumPoolSize <= 8)
    assertEquals(JobPlugin.provider.getDataSource.getMinimumIdle, 1)
    assertEquals(JobPlugin.provider.getDataSource.getConnectionTestQuery, null)
  }

  test("the json schema has one definition for each nested object") {
    val nested = (1 to 6).foldLeft[Map[String, Any]](Map("value" -> 1))(
      (inner, _) => Map("level" -> inner)
    )
    val schema = schemaOf(nested, 8)
    assertEquals(schema.definitions.keySet, Set("ResourceUsageSchema", "Level", "Level_1", "Level_2", "Level_3", "Level_4", "Level_5"))
  }

  test("numbers as keys of an object do not make the json schema grow out of proportion") {
    val orders = (1 to 500)
      .map(
        id => s"$id" -> Map("amount" -> id)
      )
      .toMap
    val schema = schemaOf(Map("orders" -> orders), 3)
    // the collection, `orders` and every order
    assertEquals(schema.definitions.size, 502)
    assert(schema.definitions.keySet.forall(_.matches("[A-Za-z]+(_[0-9]+)?")), schema.definitions.keySet.take(5).toString)
  }

  test("plain fields are added to the operator of an update, whatever comes first") {
    val expected = Map("$set" -> Map("a" -> 1, "b" -> 2))
    List(List("$set" -> Map("a" -> 1), "b" -> 2), List("b" -> 2, "$set" -> Map("a" -> 1))).foreach {
      fields =>
        val operations = MongoCampBsonConverter.convertToOperationMap(ListMap.from(fields))
        assertEquals(operations.view.mapValues(_.asInstanceOf[scala.collection.Map[String, Any]].toMap).toMap, expected)
    }
  }

  test("the values of distinct are sorted, no value is on two pages") {
    def page(number: Long) = executeRequestToResponse(
      CollectionApi().distinct("", "", adminBearerToken, "")("users", "email", rowsPerPage = Some(50), page = Some(number))
    ).map(_.toString)
    val values = page(1) ++ page(2) ++ page(3)
    assertEquals(values, values.sorted)
    assertEquals(values.distinct.size, 150)
  }

  test("an event holds no password or api key for the other instances") {
    val user   = UserInformation("somebody", "secret", Some("key"), List("role"))
    val buffer = new ByteArrayOutputStream()
    new ObjectOutputStream(buffer).writeObject(LoginEvent(user))
    val received = new ObjectInputStream(new ByteArrayInputStream(buffer.toByteArray)) {
      override def resolveClass(description: ObjectStreamClass): Class[_] = Class.forName(description.getName, false, classOf[LoginEvent].getClassLoader)
    }.readObject().asInstanceOf[LoginEvent]
    assertEquals(received.userInformation, UserInformation("somebody", "", None, List("role")))
  }

  test("a deleted file with many chunks is acknowledged") {
    val bucket = "resource-usage"
    val dao    = new GridFSDAO(MongoDatabase.databaseProvider, bucket) {}
    val file   = File.newTemporaryFile().writeByteArray(new Array[Byte](600000))
    try {
      val id = dao.uploadFile("big", file).result()
      assertEquals(new GridFsFileAdapter().deleteFile(bucket, id.toHexString), true)
      assertEquals(MongoDatabase.databaseProvider.dao(s"$bucket.chunks").count().result(), 0L)
    }
    finally {
      file.delete()
      dao.drop().result()
    }
  }

  test("the search for users takes the text as it is") {
    def found(text: String) = executeRequestToResponse(AdminApi().listUsers("", "", adminBearerToken, "")(Some(text))).map(_.user)
    assertEquals(found("ADMI").contains("admin"), true)
    assertEquals(found("a.min"), List())
    assertEquals(found("("), List())
  }

  test("the roles are read a few times for a list, not for every collection".tag(ServerInProcess)) {
    val database = MongoDatabase.databaseProvider.database()
    def rolesQueries(request: => Unit): Int = {
      def count = database
        .getCollection("system.profile")
        .find(Document("op" -> "query", "ns" -> s"${database.name}.${MongoDatabase.CollectionNameRoles}"))
        .resultList()
        .size
      val before = count
      database.runCommand(Document("profile" -> 2)).result()
      try request
      finally database.runCommand(Document("profile" -> 0)).result()
      count - before
    }
    val token = testUserBearerToken
    val lists = rolesQueries(executeRequestToResponse(CollectionApi().listCollections("", "", token, "")()))
    assert(lists >= 1 && lists <= 2, s"$lists queries for the list of collections")
    val permissions = rolesQueries(executeRequestToResponse(AuthApi().userPermissions("", "", token, "")()))
    assert(permissions >= 1 && permissions <= 2, s"$permissions queries for the permissions")
  }
}
