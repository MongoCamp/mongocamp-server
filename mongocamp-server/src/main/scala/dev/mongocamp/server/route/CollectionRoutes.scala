package dev.mongocamp.server.route

import com.mongodb.client.model.RenameCollectionOptions
import com.mongodb.MongoNamespace
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.database.CollectionStatus
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.converter.ExtendedJsonWriter
import dev.mongocamp.server.converter.LuceneFilter
import dev.mongocamp.server.converter.LuceneQueryTools
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.database.paging.MongoPaginatedAggregation
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.event.collection.ClearCollectionEvent
import dev.mongocamp.server.event.collection.CopyCollectionEvent
import dev.mongocamp.server.event.collection.CreateCollectionEvent
import dev.mongocamp.server.event.collection.DropCollectionEvent
import dev.mongocamp.server.event.collection.ModifyCollectionEvent
import dev.mongocamp.server.event.collection.RenameCollectionEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
import dev.mongocamp.server.model.CollectionOptions
import dev.mongocamp.server.model.CollectionSummary
import dev.mongocamp.server.model.CopyRequest
import dev.mongocamp.server.model.CopyResponse
import dev.mongocamp.server.model.CreateCollectionResponse
import dev.mongocamp.server.model.FieldInfo
import dev.mongocamp.server.model.JsonSchema
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.model.MongoAggregateRequest
import dev.mongocamp.server.model.RenameRequest
import dev.mongocamp.server.model.RenameResponse
import dev.mongocamp.server.model.SchemaAnalysis
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.route.parameter.ExtendedJsonFunctions
import dev.mongocamp.server.service.AggregationService
import dev.mongocamp.server.service.CollectionCopyService
import dev.mongocamp.server.service.CollectionNameService
import dev.mongocamp.server.service.CollectionOptionsService
import dev.mongocamp.server.service.CollectionStatusService
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.GrantDenied
import dev.mongocamp.server.service.SchemaService
import dev.mongocamp.server.service.SecretFieldService
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object CollectionRoutes extends CollectionBaseRoute with RoutesPlugin {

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

  // before the endpoints: the vals of an object are initialised in the order of the source
  private val DefaultSampleSize = 1000

  private val sampleSize: EndpointInput.Query[Int] =
    query[Int]("sampleSize")
      .example(DefaultSampleSize)
      .default(DefaultSampleSize)
      .description(
        s"Number of documents that are analysed, $DefaultSampleSize by default, 0 for all documents. A greater sample is more exact and slower on big collections."
      )

  // the pipeline of the analysis doubles with every level
  private val MaxDepth = 8

  private val depthParameter: EndpointInput.Query[Int] =
    query[Int]("depth").default(3).validate(Validator.max(MaxDepth)).description(s"How deep should the objects extracted, $MaxDepth at most")

  /** The sample for the database, none for all documents. */
  private def sampleOf(size: Int): Option[Int] = {
    if (size < 0) throw MongoCampException.badRequestException("sampleSize has to be 0 (every document) or greater")
    Option(size).filter(_ > 0)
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

  val getSchemaEndpoint = readCollectionEndpoint
    .in("schema")
    .in(sampleSize)
    .in(depthParameter)
    .out(jsonBody[JsonSchema])
    .summary("Collection Fields")
    .description("List the Fields in a given collection")
    .tag("Collection")
    .method(Method.GET)
    .name("getJsonSchema")
    .serverLogic(
      collectionRequest => parameter => detectSchema(collectionRequest, parameter)
    )

  def detectSchema(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (Int, Int)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonSchema]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val depth  = parameter._2
      val sample = sampleOf(parameter._1)
      SchemaService.detectSchema(authorizedCollectionRequest, depth, sample)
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

  val getSchemaAnalysisEndpoint = readCollectionEndpoint
    .in("schema")
    .in("analysis")
    .in(sampleSize)
    .in(depthParameter)
    .out(jsonBody[SchemaAnalysis])
    .summary("Collection Fields")
    .description("List the Fields in a given collection")
    .tag("Collection")
    .method(Method.GET)
    .name("getSchemaAnalysis")
    .serverLogic(
      collectionRequest => parameter => detectSchemaAnalysis(collectionRequest, parameter)
    )

  def detectSchemaAnalysis(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (Int, Int)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), SchemaAnalysis]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val depth  = parameter._2
      val sample = sampleOf(parameter._1)
      SchemaService.analyzeSchema(authorizedCollectionRequest, depth, sample)
    })
  }

  val deleteCollectionStatusEndpoint = administrateCollectionEndpoint
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Delete Collection")
    .description("Delete a given Collection")
    .tag("Collection")
    .method(Method.DELETE)
    .name("deleteCollection")
    .serverLogic(
      collectionRequest => _ => deleteCollection(collectionRequest)
    )

  def deleteCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val dao = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      dao.drop().result()
      EventSystem.publish(DropCollectionEvent(authorizedCollectionRequest.userInformation, authorizedCollectionRequest.collection))
      JsonValue(true)
    })
  }

  val createCollectionEndpoint = administrateCollectionEndpoint
    .in(jsonBody[Option[CollectionOptions]].description("The options of the new Collection, all of them are optional"))
    .out(jsonBody[CreateCollectionResponse])
    .summary("Create Collection")
    .description(
      "Create a Collection with options: capped (`capped`, `sizeInBytes`, `maxDocuments`), a validator (`validator`, `validationLevel` off, moderate or strict, `validationAction` error or warn) and a collation. Without a body an empty Collection is created. The administrate grant for the name is needed; a name of another database is `database:name`. An existing Collection is a conflict (409), reserved names (system collections, the prefix of the server, the collections of a bucket) and options that do not fit are 400."
    )
    .tag("Collection")
    .method(Method.PUT)
    .name("createCollection")
    .serverLogic(
      collectionRequest => options => createCollection(collectionRequest, options)
    )

  def createCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    options: Option[CollectionOptions]
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), CreateCollectionResponse]] = {
    Future.successful(Right {
      val user      = authorizedCollectionRequest.userInformation
      val prefix    = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val name      = CollectionNameService.parse(authorizedCollectionRequest.collection)
      val provider  = MongoDatabase.databaseProvider
      val database  = name.database.getOrElse(provider.DefaultDatabaseName)
      val requested = options.getOrElse(CollectionOptions())
      CollectionNameService.checkName(name.name, prefix, "the name of the collection")
      CollectionNameService.refuseServerCollection(name.full)
      CollectionOptionsService.checkForCreate(requested)
      if (provider.collectionNames(database).contains(name.name)) {
        throw MongoCampException(s"the collection ${name.full} exists", StatusCode.Conflict, ErrorCodes.collectionExists)
      }
      provider.database(database).createCollection(name.name, CollectionOptionsService.toCreateCollectionOptions(requested)).result()
      EventSystem.publish(CreateCollectionEvent(user, name.full))
      CreateCollectionResponse(name.full)
    })
  }

  val getCollectionOptionsEndpoint = readCollectionEndpoint
    .in("options")
    .out(jsonBody[CollectionOptions])
    .summary("Collection Options")
    .description("The options of a Collection: capped, the validator with its level and action, the collation. 404 for a Collection that does not exist.")
    .tag("Collection")
    .method(Method.GET)
    .name("getCollectionOptions")
    .serverLogic(
      collectionRequest => _ => Future.successful(Right(CollectionOptionsService.read(collectionRequest.collection)))
    )

  val modifyCollectionOptionsEndpoint = administrateCollectionEndpoint
    .in("options")
    .in(jsonBody[CollectionOptions])
    .out(jsonBody[CollectionOptions])
    .summary("Change the Validation of a Collection")
    .description(
      "Change the validator, the validationLevel and the validationAction of a Collection (collMod), the answer is the options after the change. A capped Collection and the collation cannot be changed after the creation (400). The administrate grant is needed."
    )
    .tag("Collection")
    .method(Method.PATCH)
    .name("modifyCollectionOptions")
    .serverLogic(
      collectionRequest => options => modifyCollectionOptions(collectionRequest, options)
    )

  def modifyCollectionOptions(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    options: CollectionOptions
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), CollectionOptions]] = {
    Future.successful(Right {
      val prefix = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val name   = CollectionNameService.parse(authorizedCollectionRequest.collection)
      CollectionNameService.refuseServerCollection(name.full)
      if (CollectionNameService.isReserved(name.name, prefix)) {
        throw MongoCampException.badRequestException(
          "the collection belongs to the server or to a bucket and cannot be changed here",
          ErrorCodes.invalidCollectionName
        )
      }
      CollectionOptionsService.checkForModify(options)
      val result = CollectionOptionsService.modify(authorizedCollectionRequest.collection, options)
      EventSystem.publish(ModifyCollectionEvent(authorizedCollectionRequest.userInformation, name.full))
      result
    })
  }

  val renameCollectionEndpoint = administrateCollectionEndpoint
    .in("rename")
    .in(jsonBody[RenameRequest].example(RenameRequest("newName", Some(false))))
    .out(jsonBody[RenameResponse])
    .summary("Rename Collection")
    .description(
      "Rename a Collection in the database, with its Documents and Indices. The target is a name in the database of the Collection. The administrate grant for the Collection and the write grant for the target are needed. An existing target is a conflict (409), unless dropTarget is true and the user has the administrate grant for it: it is replaced then."
    )
    .tag("Collection")
    .method(Method.POST)
    .name("renameCollection")
    .serverLogic(
      collectionRequest => request => renameCollection(collectionRequest, request)
    )

  def renameCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    request: RenameRequest
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), RenameResponse]] = {
    Future.successful(Right {
      val user   = authorizedCollectionRequest.userInformation
      val prefix = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val source = CollectionNameService.parse(authorizedCollectionRequest.collection)
      CollectionNameService.checkSource(source, prefix)
      CollectionNameService.refuseServerCollection(source.full)
      val provider   = MongoDatabase.databaseProvider
      val target     = CollectionNameService.resolveTarget(source, request.target, provider.DefaultDatabaseName, prefix)
      CollectionNameService.refuseServerCollection(target.full)
      val dropTarget = request.dropTarget.getOrElse(false)
      val database   = source.database.getOrElse(provider.DefaultDatabaseName)
      if (!user.canWrite(target.full)) {
        throw GrantDenied.exception("user not authorized for collection")
      }
      if (provider.collectionNames(database).contains(target.name)) {
        if (!dropTarget) {
          throw MongoCampException(
            s"the collection ${target.full} exists, send dropTarget true to replace it",
            StatusCode.Conflict,
            ErrorCodes.collectionExists
          )
        }
        if (!user.canAdministrate(target.full)) {
          throw GrantDenied.exception("user not authorized for collection")
        }
      }
      provider
        .collection(authorizedCollectionRequest.collection)
        .renameCollection(new MongoNamespace(database, target.name), new RenameCollectionOptions().dropTarget(dropTarget))
        .result(LongOperation.MaxWait)
      EventSystem.publish(RenameCollectionEvent(user, source.full, target.full))
      RenameResponse(target.full)
    })
  }

  val copyCollectionEndpoint = readCollectionEndpoint
    .in("copy")
    .in(jsonBody[CopyRequest].example(CopyRequest("copyOfCollection", Some("type:company"), Some(true), Some(false))))
    .in(LuceneQueryTools.caseInsensitiveInput)
    .out(jsonBody[CopyResponse])
    .summary("Copy Collection")
    .description(
      "Copy a Collection in the database, optionally only the documents that match a Lucene filter, with its indices (withIndexes, true by default). The target is a name in the database of the Collection. The read grant for the Collection and the write grant for the target are needed. An existing target is a conflict (409), unless dropTarget is true and the user has the administrate grant for it: it is replaced when the copy is complete. The copy is made in one request, a big collection takes its time."
    )
    .tag("Collection")
    .method(Method.POST)
    .name("copyCollection")
    .serverLogic(
      collectionRequest => parameter => copyCollection(collectionRequest, parameter._1, parameter._2)
    )

  def copyCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    request: CopyRequest,
    caseInsensitive: Boolean
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), CopyResponse]] = {
    Future.successful(Right {
      val user   = authorizedCollectionRequest.userInformation
      val prefix = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val source = CollectionNameService.parse(authorizedCollectionRequest.collection)
      CollectionNameService.checkSource(source, prefix)
      CollectionNameService.refuseServerCollection(source.full)
      val provider   = MongoDatabase.databaseProvider
      val target     = CollectionNameService.resolveTarget(source, request.target, provider.DefaultDatabaseName, prefix)
      CollectionNameService.refuseServerCollection(target.full)
      val dropTarget = request.dropTarget.getOrElse(false)
      // an aggregation with $out on a collection that does not exist would give an empty copy
      if (!provider.collectionNames(source.database.getOrElse(provider.DefaultDatabaseName)).contains(source.name)) {
        throw MongoCampException(s"the collection ${source.full} does not exist", StatusCode.NotFound, ErrorCodes.invalidCollectionName)
      }
      val filter = LuceneQueryTools.bodyFilter(request.filter, caseInsensitive)
      if (!user.canWrite(target.full)) {
        throw GrantDenied.exception("user not authorized for collection")
      }
      val targetExists = provider.collectionNames(source.database.getOrElse(provider.DefaultDatabaseName)).contains(target.name)
      if (targetExists) {
        if (!dropTarget) {
          throw MongoCampException(
            s"the collection ${target.full} exists, send dropTarget true to replace it",
            StatusCode.Conflict,
            ErrorCodes.collectionExists
          )
        }
        if (!user.canAdministrate(target.full)) {
          throw GrantDenied.exception("user not authorized for collection")
        }
      }
      val result = CollectionCopyService.copy(
        source,
        target,
        LuceneQueryTools.toFilterMap(filter, authorizedCollectionRequest.collection),
        request.withIndexes.getOrElse(true),
        targetExists,
        prefix
      )
      EventSystem.publish(CopyCollectionEvent(user, source.full, target.full))
      CopyResponse(target.full, result.count, result.indexes)
    })
  }

  val deleteAllEndpoint = writeCollectionEndpoint
    .in("clear")
    .out(jsonBody[JsonValue[Boolean]])
    .summary("Clear Collection")
    .description("Delete all Document in Collection")
    .tag("Collection")
    .method(Method.DELETE)
    .name("clearCollection")
    .serverLogic(
      collectionRequest => _ => deleteAllInCollection(collectionRequest)
    )

  def deleteAllInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), JsonValue[Boolean]]] = {
    Future.successful(Right {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val dao    = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val result = dao.deleteAll().result(LongOperation.MaxWait)
      EventSystem.publish(ClearCollectionEvent(authorizedCollectionRequest.userInformation, authorizedCollectionRequest.collection))
      JsonValue(result.wasAcknowledged())
    })
  }

  // todo: OpenAPI Generation could not build Sample
  /*
  {
  "pipeline": [
    {
      "stage": "match",
      "value": { "additionalProp2": "string" }
    },
    {
      "stage": "count",
      "value": "additionalProp1"
    }
  ],
  "allowDiskUse": true
}
   */
  val aggregateEndpoint = readCollectionEndpoint
    .in("aggregate")
    .in(
      jsonBody[MongoAggregateRequest]
      //        .example(
      //          MongoAggregateRequest(List(PipelineStage("match", Map("additionalProp2" -> "string")), PipelineStage("count", "additionalProp1")))
      //        )
    )
    .in(PagingFunctions.pagingParameter)
    .in(
      LuceneQueryTools.filterInput(
        "Filter Query like on the list of documents, applied as the first stage of the pipeline. Not possible for a pipeline that starts with $geoNear, $search or $vectorSearch."
      )
    )
    .in(ExtendedJsonFunctions.extendedJsonParameter)
    .out(jsonBody[List[Map[String, Any]]])
    .out(PagingFunctions.pagingHeaderOutput)
    .summary("Aggregate in Collection")
    .description(
      "Aggregate in a given Collection. The value of a stage is any JSON value. Operators that run JavaScript on the database server or write to collections (`$function`, `$accumulator`, `$where`, `$out`, `$merge`, `$currentOp`, `$listSessions`, `$collStats`, `$indexStats` by default, configured with AGGREGATION_STAGES_DENIED) are refused with 403."
    )
    .tag("Collection")
    .method(Method.POST)
    .name("aggregate")
    .serverLogic(
      collectionRequest => parameter => aggregateInCollection(collectionRequest, parameter)
    )

  def aggregateInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (MongoAggregateRequest, Paging, Option[LuceneFilter], Option[String])
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Map[String, Any]], PaginationInfo)]] = {
    Future.successful(Right {
      val mongoAggregateRequest = parameter._1
      val pagingInfo            = parameter._2
      val rowsPerPage           = pagingInfo.rowsPerPage.getOrElse(PagingFunctions.DefaultRowsPerPage)
      val page                  = pagingInfo.page.getOrElse(1L)

      AggregationService.paginatedAggregation(
        authorizedCollectionRequest,
        mongoAggregateRequest,
        rowsPerPage,
        page,
        LuceneQueryTools.toFilterMap(parameter._3, authorizedCollectionRequest.collection),
        ExtendedJsonWriter.parseMode(parameter._4)
      )

    })
  }

  val distinctEndpoint = readCollectionEndpoint
    .in("distinct")
    .in(path[String]("field").description("The field for your distinct Request."))
    .in(PagingFunctions.pagingParameter)
    .out(jsonBody[List[Any]])
    .out(PagingFunctions.pagingHeaderOutput)
    .summary("Distinct in Collection")
    .description("Distinct for Field in a given Collection")
    .tag("Collection")
    .method(Method.POST)
    .name("distinct")
    .serverLogic(
      collectionRequest => parameter => distinctInCollection(collectionRequest, parameter)
    )

  def distinctInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, Paging)
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Any], PaginationInfo)]] = {
    Future.successful(Right {
      SecretFieldService.checkField(authorizedCollectionRequest.collection, parameter._1)
      val fieldName   = "$" + parameter._1
      val pagingInfo  = parameter._2
      val rowsPerPage = pagingInfo.rowsPerPage.getOrElse(PagingFunctions.DefaultRowsPerPage)
      val page        = pagingInfo.page.getOrElse(1L)
      val mongoDao    = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val response = MongoPaginatedAggregation(
        dao = mongoDao,
        allowDiskUse = true,
        aggregationPipeline = List(
          Map("$group" -> Map("_id" -> fieldName, "field" -> Map("$first" -> fieldName))),
          // without an order a value can be on two pages or on none
          Map("$sort" -> Map("_id" -> 1))
        )
      ).paginate(rowsPerPage, page)

      (
        response.databaseObjects.map(
          document => BsonConverter.fromBson(document.get("field"))
        ),
        response.paginationInfo
      )
    })
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(
      collectionsEndpoint,
      collectionsInfoEndpoint,
      getCollectionStatusEndpoint,
      getCollectionFieldsEndpoint,
      getFieldDetailsEndpoint,
      getSchemaEndpoint,
      getSchemaAnalysisEndpoint,
      deleteCollectionStatusEndpoint,
      renameCollectionEndpoint,
      createCollectionEndpoint,
      getCollectionOptionsEndpoint,
      modifyCollectionOptionsEndpoint,
      copyCollectionEndpoint,
      deleteAllEndpoint,
      aggregateEndpoint,
      distinctEndpoint
    )

}
