package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.converter.MongoCampBsonConverter
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
import org.mongodb.scala.bson.collection.immutable.Document
import sttp.model.StatusCode

/** The checks of the routes that answer 404 for a resource that does not exist. They run after the check of the grant: a user without a grant cannot find out
  * what exists.
  */
object ExistingResourceService {

  // the code of the database for an index that does not exist
  private val IndexNotFound = 27

  def notFound(message: String, errorCode: Int = -1): MongoCampException = MongoCampException(message, StatusCode.NotFound, errorCode)

  private def collectionExists(collection: String): Boolean = {
    val provider = MongoDatabase.databaseProvider
    val name     = CollectionNameService.parse(collection)
    provider
      .database(name.database.getOrElse(provider.DefaultDatabaseName))
      .listCollections()
      .filter(Map("name" -> name.name))
      .resultOption()
      .isDefined
  }

  def requireCollection(collection: String): Unit =
    if (!collectionExists(collection)) throw notFound("collection not found")

  def requireBucket(bucket: String): Unit =
    if (!collectionExists(s"$bucket$BucketCollectionSuffix")) throw notFound(s"the bucket $bucket does not exist")

  def requireDatabase(database: String): Unit =
    if (!MongoDatabase.databaseProvider.databaseNames.contains(database)) throw notFound("database not found")

  /** The filter for the id in the path of a request. The path has no type, so `12345` can be the id of two documents, a text and a number. 409 then: the server
    * must not guess which one is meant.
    */
  def uniqueIdFilter(dao: MongoDAO[Document], id: String): Map[String, Any] = {
    val filter = MongoCampBsonConverter.pathIdFilter(id)
    if (!filter("_id").isInstanceOf[Map[?, ?]]) filter
    else
      dao.find(filter, projection = Map("_id" -> 1), limit = 2).resultList() match {
        case Nil         => filter
        case List(found) => Map("_id" -> found("_id"))
        case _           => throw MongoCampException(s"the collection has a document with the text and one with the number $id as id", StatusCode.Conflict)
      }
  }

  def documentNotFound: MongoCampException = notFound("could not find document")

  def indexNotFound(name: String): MongoCampException = notFound(s"index not found with name [$name]", IndexNotFound)
}
