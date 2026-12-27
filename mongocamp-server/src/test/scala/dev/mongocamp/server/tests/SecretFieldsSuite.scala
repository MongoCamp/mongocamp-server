package dev.mongocamp.server.tests

import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.TestAdditions
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.SecretFieldService
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.test.TestServer
import java.net.URLEncoder
import sttp.client3._
import sttp.model.Method
import sttp.model.Uri

// the password hashes and api keys of the users collection are not readable through the routes for documents and collections
class SecretFieldsSuite extends MongoCampBaseServerSuite {

  private val users = "mc_users"

  private def send(method: Method, path: String, body: Option[String] = None): (Int, String, Response[Either[String, String]]) = {
    val request  = basicRequest.method(method, Uri.unsafeParse(TestServer.serverBaseUrl + path)).header("Authorization", "Bearer " + adminBearerToken)
    val response = TestAdditions.backend.send(body.map(request.body(_).contentType("application/json")).getOrElse(request))
    (response.code.code, response.body.fold(identity, identity), response)
  }

  private def documents(collection: String, query: String = "") = send(Method.GET, s"/mongodb/collections/$collection/documents$query")

  private def find(body: String) = send(Method.POST, s"/mongodb/collections/$users/documents", Some(body))

  private def aggregate(collection: String, pipeline: String) =
    send(Method.POST, s"/mongodb/collections/$collection/aggregate", Some(s"""{"pipeline":$pipeline,"allowDiskUse":false}"""))

  private def encoded(value: String) = URLEncoder.encode(value, "UTF-8")

  private def assertNoSecrets(result: (Int, String, Response[Either[String, String]])): Unit = {
    assertEquals(result._1, 200, result._2)
    assert(result._2.contains(TestAdditions.adminUser), result._2)
    assert(!result._2.contains("password"), result._2)
    assert(!result._2.contains("apiKey"), result._2)
    // a SHA-256 in hex
    assert("[0-9a-f]{64}".r.findFirstIn(result._2).isEmpty, result._2)
  }

  private def assertRefused(result: (Int, String, Response[Either[String, String]])): Unit = assertEquals(result._1, 400, result._2)

  test("a collection without secret fields can be filtered with expressions") {
    SecretFieldService.checkFilter("no_secrets", Map("$expr" -> Map("$eq" -> List("$a", "$b"))))
    intercept[MongoCampException](SecretFieldService.checkFilter(users, Map("$expr" -> Map("$eq" -> List("$a", "$b")))))
  }

  test("the list of the users has no secret fields") {
    assertNoSecrets(documents(users))
    assertNoSecrets(documents(users, "?extendedJson=canonical"))
  }

  test("the collection with the name of its database is protected too") {
    assertNoSecrets(documents(s"test:$users"))
  }

  test("search and find have no secret fields") {
    assertNoSecrets(send(Method.POST, s"/mongodb/collections/$users/documents/search", Some("""{"filter":"userId:admin"}""")))
    assertNoSecrets(find("""{"filter":{"userId":"admin"},"sort":{"userId":1},"projection":{}}"""))
    assertNoSecrets(find("""{"filter":{"$or":[{"userId":"admin"}]},"sort":{},"projection":{"password":0}}"""))
  }

  test("a single document has no secret fields") {
    val id = "[0-9a-f]{24}".r.findFirstIn(documents(users, "?filter=userId:admin")._2).get
    assertNoSecrets(send(Method.GET, s"/mongodb/collections/$users/documents/$id"))
  }

  test("the export has no secret fields") {
    List("ndjson", "json", "csv").foreach(
      format => assertNoSecrets(send(Method.GET, s"/mongodb/collections/$users/documents/export?format=$format"))
    )
  }

  test("the aggregation has no secret fields, also under another name") {
    assertNoSecrets(aggregate(users, """[{"stage":"match","value":{}}]"""))
    assertNoSecrets(aggregate(users, """[{"stage":"project","value":{"userId":1,"copy":"$password","root":"$$ROOT"}}]"""))
  }

  test("an aggregation of another collection cannot read the users collection") {
    val lookup = s"""[{"stage":"lookup","value":{"from":"$users","pipeline":[],"as":"u"}},{"stage":"limit","value":1}]"""
    val union  = s"""[{"stage":"unionWith","value":"$users"}]"""
    List(lookup, union).foreach {
      pipeline =>
        val result = aggregate("accounts", pipeline)
        assertEquals(result._1, 403, result._2)
        assertEquals(result._3.header("x-error-code"), Some(ErrorCodes.forbiddenCollectionInStage.toString))
    }
  }

  test("distinct of a secret field is refused") {
    List("password", "apiKey", "$ROOT").foreach(
      field => assertRefused(send(Method.POST, s"/mongodb/collections/$users/distinct/${encoded(field)}"))
    )
    assertNoSecrets(send(Method.POST, s"/mongodb/collections/$users/distinct/userId"))
  }

  test("a projection that copies a secret field is refused") {
    assertRefused(find("""{"filter":{},"sort":{},"projection":{"copy":"$password"}}"""))
    assertRefused(find("""{"filter":{},"sort":{},"projection":{"copy":{"$concat":["$password",""]}}}"""))
  }

  test("a filter or a sort cannot be used to guess a secret field") {
    assertRefused(find("""{"filter":{"password":{"$regex":"^a"}},"sort":{},"projection":{}}"""))
    assertRefused(find("""{"filter":{"$or":[{"password":{"$regex":"^a"}}]},"sort":{},"projection":{}}"""))
    assertRefused(find("""{"filter":{"$expr":{"$gt":["$password","a"]}},"sort":{},"projection":{}}"""))
    assertRefused(find("""{"filter":{},"sort":{"password":1},"projection":{}}"""))
    assertRefused(documents(users, "?filter=" + encoded("password:a*")))
    assertRefused(send(Method.GET, s"/mongodb/collections/$users/documents/count?filter=" + encoded("password:a*")))
    assertRefused(send(Method.GET, s"/mongodb/collections/$users/documents/export?filter=" + encoded("password:a*")))
  }

  test("fields with these names in other collections stay readable") {
    val name = "secretFieldsOther"
    assertEquals(send(Method.PUT, s"/mongodb/collections/$name/documents", Some("""{"password":"visible","apiKey":"k"}"""))._1, 200)
    val result = documents(name, "?filter=password:visible")
    assertEquals(result._1, 200)
    assert(result._2.contains("visible"), result._2)
  }

  test("the values of the configurations are only answered by their own route") {
    val configurations = MongoDatabase.CollectionNameConfiguration
    val list           = documents(configurations, "?rowsPerPage=500")
    assertEquals(list._1, 200, list._2)
    assert(list._2.contains("AUTH_SECRET"), list._2)
    assert(!list._2.contains("\"value\""), list._2)
    val pipeline = aggregate(configurations, """[{"stage":"project","value":{"key":1,"copy":"$value"}}]""")
    assertEquals(pipeline._1, 200, pipeline._2)
    assert(!pipeline._2.contains("\"copy\""), pipeline._2)
    assertRefused(documents(configurations, "?filter=" + encoded("value:a*")))
    assertEquals(aggregate("test", s"""[{"stage":"lookup","value":{"from":"$configurations","pipeline":[],"as":"c"}}]""")._1, 403)
  }

  test("only a use of a secret field is refused, not every filter and update") {
    val name                         = MongoDatabase.CollectionNameUsers
    def refused(body: => Unit): Unit = assertEquals(intercept[MongoCampException](body).statusCode.code, 400)
    // the value of a field is compared as a whole, the names in it are no fields of the document
    SecretFieldService.checkFilter(name, Map("profile" -> Map("password" -> 1)))
    SecretFieldService.checkUpdate(name, Map("$inc" -> Map("count" -> 1), "$rename" -> Map("a" -> "b")))
    refused(SecretFieldService.checkUpdate(name, Map("$rename" -> Map("password" -> "copy"))))
    refused(SecretFieldService.checkUpdate(name, Map("$rename" -> Map("a" -> "password"))))
  }

}
