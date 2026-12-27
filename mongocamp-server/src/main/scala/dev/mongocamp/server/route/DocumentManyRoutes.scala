package dev.mongocamp.server.route

import com.mongodb.MongoBulkWriteException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.MongoDAO
import dev.mongocamp.server.converter.LuceneFilter
import dev.mongocamp.server.converter.LuceneQueryTools
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertFields
import dev.mongocamp.server.converter.MongoCampBsonConverter.convertToOperationMap
import dev.mongocamp.server.converter.MongoCampBsonConverter.idToString
import dev.mongocamp.server.database.LongOperation
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.event.document.CreateDocumentEvent
import dev.mongocamp.server.event.document.DeleteDocumentEvent
import dev.mongocamp.server.event.document.UpdateDocumentEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.DatabaseErrorDescription
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.DeleteResponse
import dev.mongocamp.server.model.InsertError
import dev.mongocamp.server.model.InsertResponse
import dev.mongocamp.server.model.UpdateRequest
import dev.mongocamp.server.model.UpdateResponse
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.FilterOperatorGuard
import dev.mongocamp.server.service.FormerDocuments
import dev.mongocamp.server.service.SecretFieldService
import org.bson.types.ObjectId
import org.mongodb.scala.bson.Document
import org.mongodb.scala.model.InsertManyOptions
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import sttp.capabilities.pekko.PekkoStreams
import sttp.capabilities.WebSockets
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir.query
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.stringToPath
import sttp.tapir.Codec
object DocumentManyRoutes extends CollectionBaseRoute {

  val insertManyEndpoint = writeCollectionEndpoint
    .in("documents")
    .in("many")
    .in("insert")
    .in(jsonBody[List[Map[String, Any]]])
    .in(
      query[Boolean]("ordered")
        .description(
          "true (default): the insert stops at the first document that fails (answer 409 for a duplicate key). false: all documents that can be stored are stored, the others are listed in `errors` of the answer."
        )
        .default(true)
    )
    .out(jsonBody[InsertResponse])
    .summary("Insert many Documents")
    .description("Insert many documents in given Collection")
    .tag(DocumentRoutes.apiName)
    .method(Method.PUT)
    .name("insertMany")
    .serverLogic(
      connection => insertList => insertManyInCollection(connection, insertList._1, insertList._2)
    )

  def insertManyInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: List[Map[String, Any]],
    ordered: Boolean = true
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), InsertResponse]] = {
    handle {
      if (parameter.isEmpty) {
        throw MongoCampException.badRequestException("the list of documents to insert is empty", ErrorCodes.emptyBatch)
      }
      val dao = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val listOfDocuments = parameter.map(
        map => documentFromScalaMap(convertFields(map))
      )
      def publish(stored: InsertResponse): Unit = EventSystem.publish(CreateDocumentEvent(authorizedCollectionRequest.userInformation, stored))
      val insertedResult: InsertResponse        = if (ordered) insertOrdered(dao, listOfDocuments, publish) else insertUnordered(dao, listOfDocuments)
      publish(insertedResult)
      insertedResult
    }
  }

  // the ids are set here, the database does not report the ids of the documents that were stored when others failed
  private def withIds(documents: List[Document]): List[Document] = documents.map(
    document => if (document.contains("_id")) document else document + ("_id" -> new ObjectId())
  )

  private def storedResponse(documents: List[Document], errors: List[InsertError] = List()): InsertResponse = {
    val ids = documents.map(
      document => idToString(document.get("_id").get)
    )
    InsertResponse(wasAcknowledged = true, ids, Some(ids.size.toLong), Some(errors))
  }

  /** The documents before the first one that fails stay stored: the request is an error, `storedBefore` still gets them. */
  private def insertOrdered(dao: MongoDAO[Document], documents: List[Document], storedBefore: InsertResponse => Unit): InsertResponse = {
    val toInsert = withIds(documents)
    try {
      dao.insertMany(toInsert).result(LongOperation.MaxWait)
      storedResponse(toInsert)
    }
    catch {
      case ex: Exception =>
        DatabaseErrorDescription.findDatabaseException(ex) match {
          case Some(bulk: MongoBulkWriteException) if bulk.getWriteResult.getInsertedCount > 0 =>
            storedBefore(storedResponse(toInsert.take(bulk.getWriteResult.getInsertedCount)))
          case _ =>
        }
        throw ex
    }
  }

  private def insertUnordered(dao: MongoDAO[Document], documents: List[Document]): InsertResponse = {
    val toInsert = withIds(documents)
    try {
      dao.insertMany(toInsert, new InsertManyOptions().ordered(false)).result(LongOperation.MaxWait)
      storedResponse(toInsert)
    }
    catch {
      case ex: Exception =>
        DatabaseErrorDescription.findDatabaseException(ex) match {
          case Some(bulk: MongoBulkWriteException) if !bulk.getWriteErrors.isEmpty =>
            val errors = bulk.getWriteErrors.asScala.toList.map(
              error => InsertError(error.getIndex, error.getCode, DatabaseErrorDescription.removeInternalNames(error.getMessage))
            )
            val failed = errors.map(_.index).toSet
            val stored = toInsert.zipWithIndex.collect {
              case (document, index) if !failed.contains(index) => document
            }
            storedResponse(stored, errors)
          case _ => throw ex
        }
    }
  }

  // an empty filter matches every document, for an HTTP API that is too easy to do by accident (a filter built from an empty list of ids)
  private def rejectEmptyFilter(filter: Map[String, Any], matchAll: Boolean): Unit = {
    if (filter.isEmpty && !matchAll) {
      throw MongoCampException.badRequestException(
        "the filter is empty and would match all documents of the collection, send the query parameter matchAll=true if that is intended",
        ErrorCodes.emptyFilter
      )
    }
  }

  private val luceneFilterInput =
    LuceneQueryTools.filterInput("Filter Query like on the list of documents, as an alternative to the filter of the request body. Use only one of both.")

  // the filter of the request body or the Lucene filter of the query, not both: a filter that is silently ignored would touch more documents than intended
  private def effectiveFilter(collection: String, bodyFilter: Map[String, Any], luceneFilter: Option[LuceneFilter]): Map[String, Any] = {
    if (luceneFilter.isDefined && bodyFilter.nonEmpty) {
      throw MongoCampException.badRequestException("send the filter in the request body or as query parameter filter, not both", ErrorCodes.ambiguousFilter)
    }
    FilterOperatorGuard.check(bodyFilter)
    SecretFieldService.checkFilter(collection, bodyFilter)
    if (luceneFilter.isDefined) LuceneQueryTools.toFilterMap(luceneFilter, collection) else bodyFilter
  }

  val updateManyEndpoint = writeCollectionEndpoint
    .in("documents")
    .in("many")
    .in("update")
    .in(jsonBody[UpdateRequest])
    .in(query[Boolean]("matchAll").description("Allow an empty filter, that matches all documents of the collection").default(false))
    .in(luceneFilterInput)
    .out(jsonBody[UpdateResponse])
    .summary("Update many in Collection")
    .description("Update many Document in given Collection")
    .tag(DocumentRoutes.apiName)
    .method(Method.PATCH)
    .name("updateMany")
    .serverLogic(
      collectionRequest => parameter => updateManyInCollection(collectionRequest, parameter._1, parameter._2, parameter._3)
    )

  def updateManyInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: UpdateRequest,
    matchAll: Boolean = false,
    luceneFilter: Option[LuceneFilter] = None
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), UpdateResponse]] = {
    handle {
      val dao         = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val documentMap = parameter.document
      val filter      = convertFields(effectiveFilter(authorizedCollectionRequest.collection, parameter.filter, luceneFilter))
      rejectEmptyFilter(filter, matchAll)
      val operationMap = convertToOperationMap(convertFields(documentMap))
      SecretFieldService.checkUpdate(authorizedCollectionRequest.collection, operationMap)
      val operations = documentFromScalaMap(operationMap)
      FormerDocuments.around(dao, filter, EventSystem.isRead(classOf[UpdateDocumentEvent])) {
        val result = dao.updateMany(filter, operations).result(LongOperation.MaxWait)
        UpdateResponse(
          result.wasAcknowledged(),
          Option(result.getUpsertedId)
            .map(
              value => idToString(value)
            )
            .toList,
          result.getModifiedCount,
          result.getMatchedCount
        )
      }(
        (response, oldValues, part) =>
          EventSystem.publish(
            UpdateDocumentEvent(
              authorizedCollectionRequest.userInformation,
              response,
              SecretFieldService.withoutAll(authorizedCollectionRequest.collection, oldValues),
              part.number,
              part.count,
              Some(part.requestId)
            )
          )
      )
    }
  }

  val deleteManyEndpoint = writeCollectionEndpoint
    .in("documents")
    .in("many")
    .in("delete")
    .in(jsonBody[Map[String, Any]])
    .in(query[Boolean]("matchAll").description("Allow an empty filter, that matches all documents of the collection").default(false))
    .in(luceneFilterInput)
    .out(jsonBody[DeleteResponse])
    .summary("Delete Many in Collection")
    .description("Delete many Document in given Collection")
    .tag(DocumentRoutes.apiName)
    .method(Method.DELETE)
    .name("deleteMany")
    .serverLogic(
      collectionRequest => search => deleteManyInCollection(collectionRequest, search._1, search._2, search._3)
    )

  def deleteManyInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: Map[String, Any],
    matchAll: Boolean = false,
    luceneFilter: Option[LuceneFilter] = None
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), DeleteResponse]] = {
    handle {
      val dao          = MongoDatabase.databaseProvider.dao(authorizedCollectionRequest.collection)
      val deleteFilter = convertFields(effectiveFilter(authorizedCollectionRequest.collection, parameter, luceneFilter))
      rejectEmptyFilter(deleteFilter, matchAll)
      FormerDocuments.around(dao, deleteFilter, EventSystem.isRead(classOf[DeleteDocumentEvent])) {
        val result = dao.deleteMany(deleteFilter).result(LongOperation.MaxWait)
        DeleteResponse(result.wasAcknowledged(), result.getDeletedCount)
      }(
        (response, oldValues, part) =>
          EventSystem.publish(
            DeleteDocumentEvent(
              authorizedCollectionRequest.userInformation,
              response,
              SecretFieldService.withoutAll(authorizedCollectionRequest.collection, oldValues),
              part.number,
              part.count,
              Some(part.requestId)
            )
          )
      )
    }
  }

  def listOfManyEndpoints(): List[ServerEndpoint[PekkoStreams with WebSockets, Future]] = List(insertManyEndpoint, updateManyEndpoint, deleteManyEndpoint)
}
