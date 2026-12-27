package dev.mongocamp.server.route

import com.mongodb.client.model.RenameCollectionOptions
import com.mongodb.MongoNamespace
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.converter.LuceneQueryTools
import dev.mongocamp.server.database.LongOperation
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
import dev.mongocamp.server.model.CollectionOptions
import dev.mongocamp.server.model.CopyRequest
import dev.mongocamp.server.model.CopyResponse
import dev.mongocamp.server.model.CreateCollectionResponse
import dev.mongocamp.server.model.JsonValue
import dev.mongocamp.server.model.RenameRequest
import dev.mongocamp.server.model.RenameResponse
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.CollectionCopyService
import dev.mongocamp.server.service.CollectionNameService
import dev.mongocamp.server.service.CollectionOptionsService
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.GrantDenied
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object CollectionLifecycleRoutes extends CollectionBaseRoute {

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
    handle {
      CollectionNameService.refuseServerCollection(authorizedCollectionRequest.collection)
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val dao = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      dao.drop().result()
      EventSystem.publish(DropCollectionEvent(authorizedCollectionRequest.userInformation, authorizedCollectionRequest.collection))
      JsonValue(true)
    }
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
    handle {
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
    }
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
      collectionRequest => _ => handle(CollectionOptionsService.read(collectionRequest.collection))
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
    handle {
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
    }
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
    handle {
      val user   = authorizedCollectionRequest.userInformation
      val prefix = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val source = CollectionNameService.parse(authorizedCollectionRequest.collection)
      CollectionNameService.checkSource(source, prefix)
      CollectionNameService.refuseServerCollection(source.full)
      val provider = MongoDatabase.databaseProvider
      val target   = CollectionNameService.resolveTarget(source, request.target, provider.DefaultDatabaseName, prefix)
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
    }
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
    handle {
      val user   = authorizedCollectionRequest.userInformation
      val prefix = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthPrefix)
      val source = CollectionNameService.parse(authorizedCollectionRequest.collection)
      CollectionNameService.checkSource(source, prefix)
      CollectionNameService.refuseServerCollection(source.full)
      val provider = MongoDatabase.databaseProvider
      val target   = CollectionNameService.resolveTarget(source, request.target, provider.DefaultDatabaseName, prefix)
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
    }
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
    handle {
      CollectionNameService.refuseServerCollection(authorizedCollectionRequest.collection)
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val dao    = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val result = dao.deleteAll().result(LongOperation.MaxWait)
      EventSystem.publish(ClearCollectionEvent(authorizedCollectionRequest.userInformation, authorizedCollectionRequest.collection))
      JsonValue(result.wasAcknowledged())
    }
  }

  val endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(
      deleteCollectionStatusEndpoint,
      renameCollectionEndpoint,
      createCollectionEndpoint,
      getCollectionOptionsEndpoint,
      modifyCollectionOptionsEndpoint,
      copyCollectionEndpoint,
      deleteAllEndpoint
    )

}
