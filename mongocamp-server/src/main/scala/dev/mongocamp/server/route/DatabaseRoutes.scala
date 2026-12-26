package dev.mongocamp.server.route

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseInfo
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.event.database.DropDatabaseEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.FileAdapterHolder
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.CollectionNameService
import dev.mongocamp.server.service.ExistingResourceService
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object DatabaseRoutes extends RoutesPlugin {

  private val databaseBaseEndpoint = adminEndpoint.tag("Database").in(mongoDbPath).in("databases")

  val databaseEndpoint = databaseBaseEndpoint
    .out(jsonBody[List[String]])
    .summary("List of Databases")
    .description("List of all Databases")
    .method(Method.GET)
    .name("ListDatabases")
    .serverLogic(
      _ => _ => databaseList()
    )

  def databaseList(): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[String]]] = {
    handle {
      val result = MongoDatabase.databaseProvider.databaseNames
      result
    }
  }

  val databaseStatusEndpoint = databaseBaseEndpoint
    .in("infos")
    .out(jsonBody[List[DatabaseInfo]])
    .summary("List of Database Infos")
    .description("List of all Databases Infos")
    .method(Method.GET)
    .name("databaseInfos")
    .serverLogic(
      _ => _ => databaseInfos()
    )

  def databaseInfos(): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[DatabaseInfo]]] = {
    handle {
      val result = MongoDatabase.databaseProvider.databaseInfos
      result
    }
  }

  val databaseInfoEndpoint = databaseBaseEndpoint
    .in(path[String]("databaseName").description("Name of your Database"))
    .out(jsonBody[DatabaseInfo])
    .summary("Database Infos of selected Database")
    .description("All Information about given Database")
    .method(Method.GET)
    .name("getDatabaseInfo")
    .serverLogic(
      _ => databaseName => getDatabaseInfo(databaseName)
    )

  def getDatabaseInfo(databaseName: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), DatabaseInfo]] = {
    handle {
      val result = MongoDatabase.databaseProvider.databaseInfos.find(_.name.equalsIgnoreCase(databaseName))
      result.getOrElse(throw MongoCampException("database not found", StatusCode.NotFound))
    }
  }

  val deleteDatabaseEndpoint = databaseBaseEndpoint
    .in(path[String]("databaseName").description("Name of your Database"))
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Delete Database")
    .description("Delete given Database")
    .method(Method.DELETE)
    .name("deleteDatabase")
    .serverLogic(
      userInformation => databaseName => deleteDatabaseInfo(userInformation, databaseName)
    )

  def deleteDatabaseInfo(
    userInformation: UserInformation,
    databaseName: String
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    handle {
      if ((CollectionNameService.MongoDbDatabases + MongoDatabase.databaseProvider.DefaultDatabaseName).exists(_.equalsIgnoreCase(databaseName))) {
        throw MongoCampException.badRequestException(s"the database $databaseName belongs to the server and cannot be deleted")
      }
      ExistingResourceService.requireDatabase(databaseName)
      // the content of the files can be outside of the database. If that fails, the database is still there and can be deleted again
      MongoDatabase.databaseProvider
        .collectionNames(databaseName)
        .filter(_.endsWith(BucketCollectionSuffix))
        .foreach(
          name => FileAdapterHolder.handler.delete(s"$databaseName:${name.stripSuffix(BucketCollectionSuffix)}")
        )
      MongoDatabase.databaseProvider.dropDatabase(databaseName).result()
      EventSystem.publish(DropDatabaseEvent(userInformation, databaseName))
      JsonValue(true)
    }
  }

  val collectionsEndpoint = securedEndpoint
    .tag("Database")
    .in(mongoDbPath)
    .in("databases")
    .in(path[String]("databaseName").description("Name of your Database"))
    .in("collections")
    .out(jsonBody[List[String]])
    .summary("List of Collections")
    .description("List of all Collections of the given database")
    .tag("Collection")
    .method(Method.GET)
    .name("listCollectionsByDatabase")
    .serverLogic(
      user => parameter => collectionList(user, parameter)
    )

  def collectionList(userInformation: UserInformation, database: String): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[String]]] = {
    handle {
      val permissions = userInformation.resolvePermissions
      // only an administrator can find out which databases exist
      if (permissions.isAdmin) ExistingResourceService.requireDatabase(database)
      val result = MongoDatabase.databaseProvider.collectionNames(database)
      result.filter(
        coll => permissions.canRead(if (database.equalsIgnoreCase(MongoDatabase.databaseProvider.DefaultDatabaseName)) coll else s"$database:$coll")
      )
    }
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(databaseEndpoint, databaseStatusEndpoint, databaseInfoEndpoint, deleteDatabaseEndpoint, collectionsEndpoint)

}
