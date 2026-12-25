package dev.mongocamp.server.route

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.CollectionStatus
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.CollectionSummary
import dev.mongocamp.server.model.FieldInfo
import dev.mongocamp.server.route.CollectionSchemaRoutes.depthParameter
import dev.mongocamp.server.route.CollectionSchemaRoutes.sampleOf
import dev.mongocamp.server.route.CollectionSchemaRoutes.sampleSize
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.CollectionNameService
import dev.mongocamp.server.service.CollectionStatusService
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.SchemaService
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object CollectionInformationRoutes extends CollectionBaseRoute {

  val collectionsEndpoint = securedEndpoint
    .in(mongoDbPath)
    .in("collections")
    .out(jsonBody[List[String]])
    .summary("List of Collections")
    .description("List of all Collections of the default database")
    .tag("Collection")
    .method(Method.GET)
    .name("listCollections")
    .serverLogic(
      user => _ => collectionList(user)
    )

  def collectionList(userInformation: UserInformation): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[String]]] = {
    Future.successful(Right {
      val result = MongoDatabase.databaseProvider.collectionNames()
      result.filter(userInformation.resolvePermissions.canRead)
    })
  }

  val getCollectionStatusEndpoint = readCollectionEndpoint
    .in(query[Boolean]("includeDetails").description("Include all details for the Collection").default(false))
    .out(jsonBody[CollectionStatus])
    .summary("Collection Information")
    .description("All Information about a single Collection")
    .tag("Collection")
    .method(Method.GET)
    .name("getCollectionInformation")
    .serverLogic(
      collectionRequest => filter => collectionStatus(collectionRequest, filter)
    )

  // the details of the database name the host of the server and the namespace, that is internal topology
  private val serverFields = Set("host", "ns", "localTime")

  private def removeServerFields(value: Any): Any = value match {
    case map: Map[_, _] =>
      map
        .asInstanceOf[Map[String, Any]]
        .view
        .filterKeys(!serverFields.contains(_))
        .map(
          entry => (entry._1, removeServerFields(entry._2))
        )
        .toMap
    case list: Iterable[_] => list.map(removeServerFields).toList
    case other             => other
  }

  private def collectionStatusOf(collectionName: String): CollectionStatus = CollectionStatusService.statusOf(collectionName)

  // registered before the collection routes: the path /collections/info would be the information of a collection with the name info otherwise
  val collectionsInfoEndpoint = securedEndpoint
    .in(mongoDbPath)
    .in("collections")
    .in("info")
    .in(
      query[List[String]]("name")
        .description(
          "Only the Collections with these names, by default all Collections that the user may read. With `database` the names are the names inside that database (`locations`), the full name (`geodata:locations`) of that database is accepted too."
        )
        .default(List())
    )
    .in(
      query[Option[String]]("database")
        .description(
          "The Collections of this database, by default the default database. The names in the answer are the full names (`geodata:locations`), as they are used in the paths of the other routes."
        )
        .default(None)
    )
    .out(jsonBody[List[CollectionSummary]])
    .summary("Information of all Collections")
    .description(
      "The numbers of all Collections of the default database (or of the database in `database`) that the user may read in one request (count, size, storage size, average size of a document, number and size of the indices). A Collection without statistics, for example a view, is listed with available false. A database that does not exist is a 404 for an administrator and an empty list for every other user: they cannot find out which databases exist."
    )
    .tag("Collection")
    .method(Method.GET)
    .name("listCollectionInformation")
    .serverLogic(
      user => input => collectionInformationList(user, input._1, input._2)
    )

  def collectionInformationList(
    userInformation: UserInformation,
    names: List[String],
    database: Option[String] = None
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[CollectionSummary]]] = {
    Future.successful(Right {
      val provider = MongoDatabase.databaseProvider
      // the default database is addressed with the plain names, as before
      val otherDatabase = database
        .map(_.trim)
        .filter(_.nonEmpty)
        .filterNot(_.equalsIgnoreCase(provider.DefaultDatabaseName))
      val permissions = userInformation.resolvePermissions
      // an administrator may list the databases, for everybody else the existence of a database is not told: no grant is an empty list, also for a database that is not there
      otherDatabase.foreach(
        databaseName =>
          if (permissions.isAdmin && !provider.databaseNames.contains(databaseName)) {
            throw MongoCampException("database not found", StatusCode.NotFound)
          }
      )
      val prefix = otherDatabase.map(_ + CollectionSeparator).getOrElse("")
      val readable = otherDatabase
        .map(
          databaseName => provider.collectionNames(databaseName)
        )
        .getOrElse(provider.collectionNames())
        .filter(
          collection => permissions.canRead(prefix + collection)
        )
      val wanted = otherDatabase match {
        case Some(databaseName) =>
          names
            .map(CollectionNameService.parse)
            .collect {
              case CollectionNameService.CollectionName(None, name)                                               => name
              case CollectionNameService.CollectionName(Some(nameDatabase), name) if nameDatabase == databaseName => name
            }
        case None => names
      }
      val selected = if (names.isEmpty) readable else readable.filter(wanted.contains)
      selected.map(
        collection => {
          val name = prefix + collection
          try {
            val status = collectionStatusOf(name)
            CollectionSummary(
              name,
              status.collectionType,
              status.count.toLong,
              status.size,
              status.storageSize,
              status.avgObjSize.toLong,
              status.nindexes,
              status.totalIndexSize.toLong,
              available = true
            )
          }
          catch {
            case _: Exception => CollectionSummary(name, "unknown", 0, 0, 0, 0, 0, 0, available = false)
          }
        }
      )
    })
  }

  def collectionStatus(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: Boolean
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), CollectionStatus]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val result = collectionStatusOf(authorizedCollectionRequest.collection)

      if (parameter) {
        result.copy(map = removeServerFields(result.map).asInstanceOf[Map[String, Any]])
      }
      else {
        result.copy(map = Map())
      }
    })
  }

  val getCollectionFieldsEndpoint = readCollectionEndpoint
    .in("fields")
    .in(sampleSize)
    .out(jsonBody[List[String]])
    .summary("Collection Fields")
    .description("List the Fields in a given collection")
    .tag("Collection")
    .method(Method.GET)
    .name("getCollectionFields")
    .serverLogic(
      collectionRequest => parameter => collectionFields(collectionRequest, parameter)
    )

  def collectionFields(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    sampleSizeParameter: Int
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[String]]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val dao = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      dao.columnNames(sampleOf(sampleSizeParameter).getOrElse(0))
    })
  }

  val getFieldDetailsEndpoint = readCollectionEndpoint
    .in("fields")
    .in("detail")
    .in(sampleSize)
    .in(depthParameter)
    .out(jsonBody[List[FieldInfo]])
    .summary("Fields of a Collection with types")
    .description(
      "All fields of a collection as a flat list, one entry per path (`address.city`, `tags[]` for the elements of an array) with the types of the values and how often every type was found in the analysed documents."
    )
    .tag("Collection")
    .method(Method.GET)
    .name("getFieldDetails")
    .serverLogic(
      collectionRequest => parameter => fieldDetails(collectionRequest, parameter)
    )

  def fieldDetails(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (Int, Int)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), List[FieldInfo]]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      SchemaService.fieldInfos(authorizedCollectionRequest, parameter._2, sampleOf(parameter._1))
    })
  }

  val endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(collectionsEndpoint, collectionsInfoEndpoint, getCollectionStatusEndpoint, getCollectionFieldsEndpoint, getFieldDetailsEndpoint)

}
