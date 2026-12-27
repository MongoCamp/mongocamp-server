package dev.mongocamp.server.route

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.ExtendedJsonWriter
import dev.mongocamp.server.converter.LuceneFilter
import dev.mongocamp.server.converter.LuceneQueryTools
import dev.mongocamp.server.converter.MongoCampBsonConverter
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertFields
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertIdValue
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertToOperationMap
import dev.mongocamp.server.converter.MongoCampBsonConverter.idToString
import dev.mongocamp.server.database.paging.MongoPaginatedFilter
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.DocumentCount
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.database.QueryTime
import dev.mongocamp.server.event.document.CreateDocumentEvent
import dev.mongocamp.server.event.document.DeleteDocumentEvent
import dev.mongocamp.server.event.document.UpdateDocumentEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.CountResponse
import dev.mongocamp.server.model.DeleteResponse
import dev.mongocamp.server.model.InsertResponse
import dev.mongocamp.server.model.MongoFindRequest
import dev.mongocamp.server.model.SearchRequest
import dev.mongocamp.server.model.UpdateResponse
import dev.mongocamp.server.plugin.RoutesPlugin
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.route.parameter.ExtendedJsonFunctions
import dev.mongocamp.server.route.parameter.FieldList
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.FilterOperatorGuard
import dev.mongocamp.server.service.SecretFieldService
import java.util.Date
import scala.concurrent.Await
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object DocumentRoutes extends CollectionBaseRoute with RoutesPlugin {
  val apiName = "Document"

  val findAllEndpoint = readCollectionEndpoint
    .in("documents")
    .in(LuceneQueryTools.filterInput("MongoDB Filter Query by Default all filter"))
    .in(query[List[String]]("sort").description("MongoDB sorting").default(List.empty).example(List.empty))
    .in(query[List[String]]("projection").description("MongoDB projection").default(List.empty).example(List.empty))
    .in(PagingFunctions.pagingWithCountParameter)
    .in(ExtendedJsonFunctions.extendedJsonParameter)
    .in(RequestMemory.input)
    .out(jsonBody[List[Map[String, Any]]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Documents in Collection")
    .description("Get Documents paginated from given Collection")
    .tag(apiName)
    .method(Method.GET)
    .name("listDocuments")
    .serverLogic(
      collectionRequest =>
        parameter => findAllInCollection(collectionRequest, (parameter._1, parameter._2, parameter._3, parameter._4), parameter._5, parameter._6)
    )

  def findAllInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (Option[LuceneFilter], List[String], List[String], Paging),
    extendedJson: Option[String] = None,
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Map[String, Any]], PaginationInfo)]] =
    findByLuceneFilter(authorizedCollectionRequest, parameter._1, parameter._2, parameter._3, parameter._4, extendedJson, memory)

  private def findByLuceneFilter(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    luceneFilter: Option[LuceneFilter],
    sortFields: List[String],
    projectionFields: List[String],
    paging: Paging,
    extendedJson: Option[String],
    memory: RequestMemory
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Map[String, Any]], PaginationInfo)]] = {
    val filter: Map[String, Any] = LuceneQueryTools.toFilterMap(luceneFilter, authorizedCollectionRequest.collection)
    val request                  = MongoFindRequest(filter, FieldList.sort(sortFields), FieldList.projection(projectionFields))
    findInCollection(authorizedCollectionRequest, (request, paging), extendedJson, memory)
  }

  val searchEndpoint = readCollectionEndpoint
    .in("documents")
    .in("search")
    .in(jsonBody[SearchRequest].example(SearchRequest(Some("name:John AND age:[18 TO 65]"), Some(List("-age")), Some(List("name", "age")))))
    .in(LuceneQueryTools.caseInsensitiveInput)
    .in(PagingFunctions.pagingWithCountParameter)
    .in(ExtendedJsonFunctions.extendedJsonParameter)
    .in(RequestMemory.input)
    .out(jsonBody[List[Map[String, Any]]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Search Documents in Collection")
    .description(
      "The list of documents with the parameters in the request body: for filters that are too long for the URL (a URL of more than 2048 characters is refused by the server before the request is handled, without CORS headers). The filter is a Lucene query like in the list, the answer and the pagination headers are the same."
    )
    .tag(apiName)
    .method(Method.POST)
    .name("searchDocuments")
    .serverLogic(
      collectionRequest => parameter => searchInCollection(collectionRequest, parameter._1, parameter._2, parameter._3, parameter._4, parameter._5)
    )

  def searchInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    request: SearchRequest,
    caseInsensitive: Boolean,
    paging: Paging,
    extendedJson: Option[String] = None,
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Map[String, Any]], PaginationInfo)]] = {
    val luceneFilter = LuceneQueryTools.bodyFilter(request.filter, caseInsensitive)
    findByLuceneFilter(
      authorizedCollectionRequest,
      luceneFilter,
      request.sort.getOrElse(List()),
      request.projection.getOrElse(List()),
      paging,
      extendedJson,
      memory
    )
  }

  val countEndpoint = readCollectionEndpoint
    .in("documents")
    .in("count")
    .in(LuceneQueryTools.filterInput("Filter Query like on the list of documents, by default all documents are counted"))
    .out(jsonBody[CountResponse])
    .summary("Count Documents in Collection")
    .description("Count the Documents of the given Collection that match the filter without loading them")
    .tag(apiName)
    .method(Method.GET)
    .name("countDocuments")
    .serverLogic(
      collectionRequest => filter => countInCollection(collectionRequest, filter)
    )

  def countInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    filter: Option[LuceneFilter]
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), CountResponse]] =
    handle {
      val mongoFilter = convertFields(LuceneQueryTools.toFilterMap(filter, authorizedCollectionRequest.collection))
      SecretFieldService.checkFilter(authorizedCollectionRequest.collection, mongoFilter)
      val maxTime = QueryTime.query
      val count   = DocumentCount.count(MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection), mongoFilter, maxTime)
      CountResponse(Await.result(count, QueryTime.waitFor(maxTime)))
    }

  val findPostEndpoint = readCollectionEndpoint
    .in("documents")
    .in(
      jsonBody[MongoFindRequest].example(
        MongoFindRequest(
          Map("additionalProp1" -> "string", "additionalProp2" -> 123),
          Map("additionalProp2" -> -1),
          Map("additionalProp1" -> 1, "additionalProp2"        -> 1)
        )
      )
    )
    .in(PagingFunctions.pagingWithCountParameter)
    .in(ExtendedJsonFunctions.extendedJsonParameter)
    .in(RequestMemory.input)
    .out(jsonBody[List[Map[String, Any]]])
    .out(PagingFunctions.pagingOptionalCountOutput)
    .summary("Documents in Collection")
    .description("Alternative to GET Route for more complex queries and URL max. Length")
    .tag(apiName)
    .method(Method.POST)
    .name("find")
    .serverLogic(
      collectionRequest => parameter => findInCollection(collectionRequest, (parameter._1, parameter._2), parameter._3, parameter._4)
    )

  def findInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (MongoFindRequest, Paging),
    extendedJson: Option[String] = None,
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Map[String, Any]], PaginationInfo)]] = {
    handle {
      val mode          = ExtendedJsonWriter.parseMode(extendedJson)
      val searchRequest = parameter._1
      val collection    = authorizedCollectionRequest.collection

      SecretFieldService.checkFilter(collection, searchRequest.filter)
      SecretFieldService.checkSort(collection, searchRequest.sort)
      SecretFieldService.checkProjection(collection, searchRequest.projection)
      FilterOperatorGuard.check(searchRequest.filter, searchRequest.projection)

      val mongoPaginatedFilter =
        MongoPaginatedFilter(MongoDatabase.databaseProvider.dao(collection), convertFields(searchRequest.filter), searchRequest.sort, searchRequest.projection)

      val findResult = mongoPaginatedFilter.paginate(parameter._2, memory)
      val documents = findResult.databaseObjects.map(
        document => SecretFieldService.without(collection, MongoCampBsonConverter.documentToMap(document, mode))
      )
      (documents, findResult.paginationInfo)
    }
  }

  val insertEndpoint = writeCollectionEndpoint
    .in("documents")
    .in(
      jsonBody[Map[String, Any]]
        .description("JSON Representation for your Document.")
        .example(Map("key1" -> "value", "key2" -> 0, "key2" -> true, "key3" -> Map("creationDate" -> new Date())))
    )
    .out(jsonBody[InsertResponse])
    .summary("Insert Document")
    .description("Insert one Document in given Collection")
    .tag(apiName)
    .method(Method.PUT)
    .name("insert")
    .serverLogic(
      login => insert => insertInCollection(login, insert)
    )

  def insertInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: Map[String, Any]
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), InsertResponse]] = {
    handle {
      val dao            = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val result         = dao.insertOne(documentFromScalaMap(convertFields(parameter))).result()
      val insertedResult = InsertResponse(result.wasAcknowledged(), List(idToString(result.getInsertedId)))
      EventSystem.publish(CreateDocumentEvent(authorizedCollectionRequest.userInformation, insertedResult))
      insertedResult
    }
  }

  val getDocumentEndpoint = readCollectionEndpoint
    .in("documents")
    .in(path[String]("documentId").description("DocumentId to read"))
    .in(ExtendedJsonFunctions.extendedJsonParameter)
    .out(jsonBody[Map[String, Any]])
    .summary("Document from Collection")
    .description("Get one Document from given Collection")
    .tag(apiName)
    .method(Method.GET)
    .name("getDocument")
    .serverLogic(
      collectionRequest => parameter => findById(collectionRequest, parameter._1, parameter._2)
    )

  def findById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: String,
    extendedJson: Option[String] = None
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), Map[String, Any]]] = {
    handle {
      val mode = ExtendedJsonWriter.parseMode(extendedJson)
      // not dao.findById: it only accepts the hex string of an ObjectId, but a document can have any value as id
      val dao      = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val result   = dao.find(ExistingResourceService.uniqueIdFilter(dao, parameter)).resultOption()
      val document = result.getOrElse(throw MongoCampException("could not find document", StatusCode.NotFound))
      val documentMap: Map[String, Any] = mode
        .map(
          m => ExtendedJsonWriter.toMap(document.toBsonDocument, m)
        )
        .getOrElse(document)
      SecretFieldService.without(authorizedCollectionRequest.collection, documentMap)
    }
  }

  val deleteDocumentEndpoint = writeCollectionEndpoint
    .in("documents")
    .in(path[String]("documentId").description("DocumentId to delete"))
    .out(jsonBody[DeleteResponse])
    .summary("Delete Document from Collection")
    .description("Delete one Document from given Collection")
    .tag(apiName)
    .method(Method.DELETE)
    .name("delete")
    .serverLogic(
      collectionRequest => parameter => deleteById(collectionRequest, parameter)
    )

  def deleteById(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: String
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), DeleteResponse]] = {
    handle {
      val dao       = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val filter    = ExistingResourceService.uniqueIdFilter(dao, parameter)
      val oldValues = dao.find(filter).resultList()
      val result    = dao.deleteOne(filter).result()
      if (result.getDeletedCount == 0) throw ExistingResourceService.documentNotFound
      val deleteResponse = DeleteResponse(result.wasAcknowledged(), result.getDeletedCount)
      EventSystem.publish(
        DeleteDocumentEvent(
          authorizedCollectionRequest.userInformation,
          deleteResponse,
          SecretFieldService.withoutAll(authorizedCollectionRequest.collection, oldValues)
        )
      )
      deleteResponse
    }
  }

  val updateSingleDocumentEndpoint = writeCollectionEndpoint
    .in("documents")
    .in(path[String]("documentId").description("DocumentId to update"))
    .in(jsonBody[Map[String, Any]])
    .out(jsonBody[UpdateResponse])
    .summary("Update Document in Collection")
    .description("'Replace' one Document with the new document from Request in Collection")
    .tag(apiName)
    .method(Method.PATCH)
    .name("update")
    .serverLogic(
      collectionRequest => parameter => replaceInCollection(collectionRequest, parameter)
    )

  def replaceInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, Map[String, Any])
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UpdateResponse]] = {
    handle {
      val dao                = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val documentMap        = parameter._2
      val originalDocumentId = convertIdValue(parameter._1)
      val filter             = ExistingResourceService.uniqueIdFilter(dao, parameter._1)
      val oldValues          = dao.find(filter).resultList()
      val result             = dao.replaceOne(filter, documentFromScalaMap(convertFields(documentMap))).result()
      if (result.getMatchedCount == 0) throw ExistingResourceService.documentNotFound
      val maybeValue: Option[String] = if (result.getModifiedCount == 1 && result.getUpsertedId == null) {
        Some(idToString(originalDocumentId))
      }
      else {
        Option(result.getUpsertedId).map(
          value => idToString(value)
        )
      }
      val updateResponse = UpdateResponse(result.wasAcknowledged(), maybeValue.toList, result.getModifiedCount, result.getMatchedCount)
      EventSystem.publish(
        UpdateDocumentEvent(
          authorizedCollectionRequest.userInformation,
          updateResponse,
          SecretFieldService.withoutAll(authorizedCollectionRequest.collection, oldValues)
        )
      )
      updateResponse
    }
  }

  val updateDocumentFieldsEndpoint = writeCollectionEndpoint
    .in("documents")
    .in(path[String]("documentId").description("DocumentId to update"))
    .in("partial")
    .in(jsonBody[Map[String, Any]])
    .out(jsonBody[UpdateResponse])
    .summary("Update Document Parts in Collection")
    .description("Update the document Parts with the values from the Request")
    .tag(apiName)
    .method(Method.PATCH)
    .name("updateDocumentPartial")
    .serverLogic(
      collectionRequest => parameter => updateFieldsInCollection(collectionRequest, parameter)
    )

  def updateFieldsInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, Map[String, Any])
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UpdateResponse]] = {
    handle {
      val dao = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)

      val originalDocumentId = convertIdValue(parameter._1)
      val filter             = ExistingResourceService.uniqueIdFilter(dao, parameter._1)
      val operations         = convertToOperationMap(convertFields(parameter._2))
      SecretFieldService.checkUpdate(authorizedCollectionRequest.collection, operations)
      val oldValues = dao.find(filter).resultList()
      val result    = dao.updateOne(filter, documentFromScalaMap(operations)).result()
      if (result.getMatchedCount == 0) throw ExistingResourceService.documentNotFound
      val maybeValue: Option[String] = if (result.getModifiedCount == 1 && result.getUpsertedId == null) {
        Some(idToString(originalDocumentId))
      }
      else {
        Option(result.getUpsertedId).map(
          value => idToString(value)
        )
      }

      val updateResponse = UpdateResponse(result.wasAcknowledged(), maybeValue.toList, result.getModifiedCount, result.getMatchedCount)
      EventSystem.publish(
        UpdateDocumentEvent(
          authorizedCollectionRequest.userInformation,
          updateResponse,
          SecretFieldService.withoutAll(authorizedCollectionRequest.collection, oldValues)
        )
      )
      updateResponse
    }
  }

  override def endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(findAllEndpoint, countEndpoint, searchEndpoint, findPostEndpoint) ++
      DocumentExportRoutes.endpoints ++
      DocumentImportRoutes.endpoints ++
      DocumentManyRoutes.listOfManyEndpoints() ++
      List(insertEndpoint, getDocumentEndpoint, updateSingleDocumentEndpoint, updateDocumentFieldsEndpoint, deleteDocumentEndpoint)

}
