package dev.mongocamp.server.tests

import better.files.File
import better.files.Resource
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.CirceSchema
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.database.TestAdditions.copyResourceFileToTempDir
import dev.mongocamp.server.test.client.api.AdminApi
import dev.mongocamp.server.test.client.api.AuthApi
import dev.mongocamp.server.test.client.api.BucketApi
import dev.mongocamp.server.test.client.api.DatabaseApi
import dev.mongocamp.server.test.client.api.FileApi
import dev.mongocamp.server.test.client.model.Grant
import dev.mongocamp.server.test.client.model.Login
import dev.mongocamp.server.test.client.model.Role
import dev.mongocamp.server.test.client.model.UserInformation
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import scala.util.Random

class BucketSuite extends MongoCampBaseServerSuite {

  lazy val api: BucketApi           = BucketApi()
  lazy val databaseApi: DatabaseApi = DatabaseApi()
  private lazy val adminApi         = AdminApi()

  test("list all buckets as admin") {
    val response = executeRequestToResponse(api.listBuckets("", "", adminBearerToken, "")())
    assertEquals(response.size, 1)
    assertEquals(response, List("sample-files"))
  }

  test("buckets sample-files as admin") {
    val response = executeRequestToResponse(api.getBucket("", "", adminBearerToken, "")("sample-files"))
    assertEquals(response.files, 4L)
    val minSize = 400000
    val maxSize = 410000
    assertEquals(response.size > minSize, true, s"size (${response.size}) is not larger than $minSize")
    assertEquals(response.size < maxSize, true, s"size (${response.size}) is not smaller than $maxSize")
    val minObjectSize = 100000
    val maxObjectSize = 100500
    assertEquals(response.avgObjectSize > minObjectSize, true, s"avgObjectSize (${response.avgObjectSize}) is not larger than $minObjectSize")
    assertEquals(response.avgObjectSize < maxObjectSize, true, s"avgObjectSize (${response.avgObjectSize}) is not smaller than $maxObjectSize")
  }

  test("clear bucket as admin") {
    val bucketName = "delete-files"
    object FilesDAO extends GridFSDAO(MongoDatabase.databaseProvider, bucketName)
    val accountFile = File.newTemporaryFile()
    accountFile.append(Resource.asString("accounts.json").getOrElse(""))
    FilesDAO.uploadFile(accountFile.name, accountFile, Map("test" -> Random.alphanumeric.take(10).mkString, "fullPath" -> accountFile.toString())).result()

    val response = executeRequestToResponse(api.getBucket("", "", adminBearerToken, "")(bucketName))
    assertEquals(response.name, bucketName)
    val deleteResponse = executeRequestToResponse(api.clearBucket("", "", adminBearerToken, "")(bucketName))
    assertEquals(deleteResponse.value, true)
  }

  test("delete buckets as admin") {
    val bucketName = "delete-files"
    object FilesDAO extends GridFSDAO(MongoDatabase.databaseProvider, bucketName)
    val accountFile: File = copyResourceFileToTempDir(TestAdditions.tempDir, "accounts.json")
    FilesDAO.uploadFile(accountFile.name, accountFile, Map("test" -> Random.alphanumeric.take(10).mkString, "fullPath" -> accountFile.toString())).result()

    val response = executeRequestToResponse(api.getBucket("", "", adminBearerToken, "")(bucketName))
    assertEquals(response.name, bucketName)
    val deleteResponse = executeRequestToResponse(api.deleteBucket("", "", adminBearerToken, "")(bucketName))
    assertEquals(deleteResponse.value, true)

    val collectionNames = MongoDatabase.databaseProvider.collectionNames()
    assertEquals(collectionNames.exists(_.contains(bucketName)), false)

  }

  test("list all buckets as user") {
    val response = executeRequestToResponse(api.listBuckets("", "", testUserBearerToken, "")())
    assertEquals(response.size, 0)
    assertEquals(response, List())
  }

  test("buckets sample-files as user") {
    val response = executeRequest(api.getBucket("", "", testUserBearerToken, "")("sample-files"))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for bucket")
  }

  test("clear bucket as user") {
    val bucketName = "delete-files"
    val response   = executeRequest(api.clearBucket("", "", testUserBearerToken, "")(bucketName))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for bucket")
  }

  test("delete buckets as user") {
    val bucketName = "delete-files"
    val response   = executeRequest(api.deleteBucket("", "", testUserBearerToken, "")(bucketName))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for bucket")
  }

  test("an empty bucket has files of an average size of 0") {
    val bucketName = "empty-files"
    object FilesDAO extends GridFSDAO(MongoDatabase.databaseProvider, bucketName)
    val accountFile: File = copyResourceFileToTempDir(TestAdditions.tempDir, "accounts.json")
    FilesDAO.uploadFile(accountFile.name, accountFile, Map("test" -> "empty")).result()
    try {
      executeRequestToResponse(api.clearBucket("", "", adminBearerToken, "")(bucketName))
      val information = executeRequestToResponse(api.getBucket("", "", adminBearerToken, "")(bucketName))
      assertEquals(information.files, 0L)
      assertEquals(information.avgObjectSize, 0.0)
    }
    finally executeRequest(api.deleteBucket("", "", adminBearerToken, "")(bucketName))
  }

  test("the list of the buckets has the buckets that the grants of a user allow to read") {
    val readable  = "listed-readable"
    val writeOnly = "listed-write-only"
    val users = Map(
      "bucketListReader" -> Role(
        "bucketListReader",
        isAdmin = false,
        List(
          Grant(readable, read = true, write = false, administrate = false, "BUCKET"),
          Grant(writeOnly, read = false, write = true, administrate = false, "BUCKET")
        )
      ),
      "bucketListWildcard" -> Role("bucketListWildcard", isAdmin = false, List(Grant("*", read = true, write = false, administrate = false, "BUCKET"))),
      "bucketListAdmin"    -> Role("bucketListAdmin", isAdmin = true, List())
    )
    def listed(userId: String) = {
      val token = executeRequestToResponse(AuthApi().login(Login(userId, "password-1"))).authToken
      executeRequestToResponse(api.listBuckets("", "", token, "")()).toSet
    }
    List(readable, writeOnly).foreach(
      name => MongoDatabase.databaseProvider.dao(s"$name.files").insertOne(Map("filename" -> "a.txt")).result()
    )
    try {
      users.foreach {
        case (userId, role) =>
          executeRequestToResponse(adminApi.addRole("", "", adminBearerToken, "")(role))
          executeRequestToResponse(adminApi.addUser("", "", adminBearerToken, "")(UserInformation(userId, "password-1", roles = Seq(role.name))))
      }
      val all = executeRequestToResponse(api.listBuckets("", "", adminBearerToken, "")()).toSet
      assert(all.contains(readable) && all.contains(writeOnly), all.toString)
      assertEquals(listed("bucketListReader"), Set(readable))
      assertEquals(listed("bucketListWildcard"), all)
      assertEquals(listed("bucketListAdmin"), all)
    }
    finally {
      users.foreach {
        case (userId, role) =>
          executeRequest(adminApi.deleteUser("", "", adminBearerToken, "")(userId))
          executeRequest(adminApi.deleteRole("", "", adminBearerToken, "")(role.name))
      }
      List(readable, writeOnly).foreach(
        name => MongoDatabase.databaseProvider.dao(s"$name.files").drop().result()
      )
    }
  }

  test("a blank filter of the file list is no filter, too deep metadata is refused") {
    val fileApi              = FileApi()
    def list(filter: String) = executeRequest(fileApi.listFiles("", "", adminBearerToken, "")("sample-files", Some(filter)))
    assertEquals(list("  ").body.map(_.size), Right(4))
    val deep     = "{\"a\":" * (CirceSchema.MaxJsonDepth + 1) + "1" + "}" * (CirceSchema.MaxJsonDepth + 1)
    val file     = copyResourceFileToTempDir(TestAdditions.tempDir, "accounts.json").toJava
    val response = executeRequest(fileApi.insertFile("", "", adminBearerToken, "")("sample-files", file, deep))
    assertEquals(response.code.code, 400)
    assert(response.header("x-error-message").exists(_.contains("nested levels")), response.header("x-error-message").toString)
  }

  test("the projection of the file list removes the fields") {
    val files = executeRequestToResponse(FileApi().listFiles("", "", adminBearerToken, "")("sample-files", projection = Some("""{"metadata":0}""")))
    assertEquals(files.size, 4)
    assert(files.forall(_.metadata.isEmpty), files.toString)
  }

}
