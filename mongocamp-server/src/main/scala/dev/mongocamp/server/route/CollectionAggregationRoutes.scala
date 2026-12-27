package dev.mongocamp.server.route

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.server.converter.ExtendedJsonWriter
import dev.mongocamp.server.converter.LuceneFilter
import dev.mongocamp.server.converter.LuceneQueryTools
import dev.mongocamp.server.database.paging.MongoPaginatedAggregation
import dev.mongocamp.server.database.paging.PaginationInfo
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.file.RequestMemory
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.model.MongoAggregateRequest
import dev.mongocamp.server.route.parameter.paging.Paging
import dev.mongocamp.server.route.parameter.paging.PagingFunctions
import dev.mongocamp.server.route.parameter.ExtendedJsonFunctions
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.AggregationService
import dev.mongocamp.server.service.SecretFieldService
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object CollectionAggregationRoutes extends CollectionBaseRoute {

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
    .in(RequestMemory.input)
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
      collectionRequest => parameter => aggregateInCollection(collectionRequest, (parameter._1, parameter._2, parameter._3, parameter._4), parameter._5)
    )

  def aggregateInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (MongoAggregateRequest, Paging, Option[LuceneFilter], Option[String]),
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Map[String, Any]], PaginationInfo)]] = {
    handle {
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
        ExtendedJsonWriter.parseMode(parameter._4),
        memory
      )

    }
  }

  val distinctEndpoint = readCollectionEndpoint
    .in("distinct")
    .in(path[String]("field").description("The field for your distinct Request."))
    .in(PagingFunctions.pagingParameter)
    .in(RequestMemory.input)
    .out(jsonBody[List[Any]])
    .out(PagingFunctions.pagingHeaderOutput)
    .summary("Distinct in Collection")
    .description("Distinct for Field in a given Collection")
    .tag("Collection")
    .method(Method.POST)
    .name("distinct")
    .serverLogic(
      collectionRequest => parameter => distinctInCollection(collectionRequest, (parameter._1, parameter._2), parameter._3)
    )

  def distinctInCollection(
    authorizedCollectionRequest: AuthorizedCollectionRequest,
    parameter: (String, Paging),
    memory: RequestMemory = RequestMemory.unlimited
  ): Future[Either[(StatusCode, ErrorDescription, ErrorDescription), (List[Any], PaginationInfo)]] = {
    handle {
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
      ).paginate(rowsPerPage, page, memory)

      (
        response.databaseObjects.map(
          document => BsonConverter.fromBson(document.get("field"))
        ),
        response.paginationInfo
      )
    }
  }

  val endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(aggregateEndpoint, distinctEndpoint)

}
