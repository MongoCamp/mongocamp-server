package dev.mongocamp.server.route

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.schema.JsonSchema
import dev.mongocamp.driver.mongodb.schema.SchemaAnalysis
import dev.mongocamp.server.converter.SchemaAnalysisCodec._
import dev.mongocamp.server.exception.ErrorDescription
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.auth.AuthorizedCollectionRequest
import dev.mongocamp.server.route.JsonBody.jsonBody
import dev.mongocamp.server.service.ExistingResourceService
import dev.mongocamp.server.service.SchemaService
import scala.concurrent.Future
import sttp.capabilities
import sttp.capabilities.pekko.PekkoStreams
import sttp.model.Method
import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.server.ServerEndpoint

object CollectionSchemaRoutes extends CollectionBaseRoute {

  // before the endpoints: the vals of an object are initialised in the order of the source
  private val DefaultSampleSize = 1000

  private[route] val sampleSize: EndpointInput.Query[Int] =
    query[Int]("sampleSize")
      .example(DefaultSampleSize)
      .default(DefaultSampleSize)
      .description(
        s"Number of documents that are analysed, $DefaultSampleSize by default, 0 for all documents. A greater sample is more exact and slower on big collections."
      )

  // the pipeline of the analysis doubles with every level
  private val MaxDepth = 8

  private[route] val depthParameter: EndpointInput.Query[Int] =
    query[Int]("depth").default(3).validate(Validator.inRange(0, MaxDepth)).description(s"How deep should the objects extracted, $MaxDepth at most")

  /** The sample for the database, none for all documents. */
  private[route] def sampleOf(size: Int): Option[Int] = {
    if (size < 0) throw MongoCampException.badRequestException("sampleSize has to be 0 (every document) or greater")
    Option(size).filter(_ > 0)
  }

  val getSchemaEndpoint = readCollectionEndpoint
    .in("schema")
    .in(sampleSize)
    .in(depthParameter)
    .out(jsonBody[JsonSchema])
    .summary("JSON Schema of a Collection")
    .description("JSON Schema of the documents in a given collection, detected from a sample")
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
    handle {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val depth  = parameter._2
      val sample = sampleOf(parameter._1)
      SchemaService.detectSchema(authorizedCollectionRequest, depth, sample)
    }
  }

  val getSchemaAnalysisEndpoint = readCollectionEndpoint
    .in("schema")
    .in("analysis")
    .in(sampleSize)
    .in(depthParameter)
    .out(jsonBody[SchemaAnalysis])
    .summary("Schema Analysis of a Collection")
    .description("Fields of the documents in a given collection with their types and how often they occur")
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
    handle {
      ExistingResourceService.requireCollection(authorizedCollectionRequest.collection)
      val depth  = parameter._2
      val sample = sampleOf(parameter._1)
      SchemaService.analyzeSchema(authorizedCollectionRequest, depth, sample)
    }
  }

  val endpoints: List[ServerEndpoint[PekkoStreams with capabilities.WebSockets, Future]] =
    List(getSchemaEndpoint, getSchemaAnalysisEndpoint)

}
