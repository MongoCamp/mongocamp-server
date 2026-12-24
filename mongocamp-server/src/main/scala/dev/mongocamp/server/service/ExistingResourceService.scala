package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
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

  def documentNotFound: MongoCampException = notFound("could not find document")

  def indexNotFound(name: String): MongoCampException = notFound(s"index not found with name [$name]", IndexNotFound)
}
