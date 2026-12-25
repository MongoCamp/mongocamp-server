package dev.mongocamp.server.service

import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.BucketInformation.BucketCollectionSuffix
import dev.mongocamp.server.model.BucketInformation.GridFsBucketChunksSuffix

/** The names of collections for the routes that rename and copy a collection. A collection is `name` in the default database and `database:name` in another. */
object CollectionNameService {

  val MaxNameLength = 120

  case class CollectionName(database: Option[String], name: String) {
    def full: String = database
      .map(
        db => s"$db$CollectionSeparator$name"
      )
      .getOrElse(name)
  }

  private def invalid(message: String) = MongoCampException.badRequestException(message, ErrorCodes.invalidCollectionName)

  def parse(collection: String): CollectionName =
    if (collection.contains(CollectionSeparator)) {
      val index = collection.indexOf(CollectionSeparator)
      CollectionName(Some(collection.substring(0, index)), collection.substring(index + CollectionSeparator.length))
    }
    else CollectionName(None, collection)

  /** A collection of the server (`mc_users`, `<default database>:mc_users`). The same name in another database is an ordinary collection. */
  def belongsToServer(collection: String): Boolean = {
    val name = parse(collection)
    MongoDatabase.isServerCollection(name.name) && name.database.forall(_.equalsIgnoreCase(MongoDatabase.databaseProvider.DefaultDatabaseName))
  }

  /** The databases of MongoDB, they contain the users of the database and a log of all writes. */
  val MongoDbDatabases: Set[String] = Set("admin", "config", "local")

  /** A collection that a grant for all collections does not contain: the ones of the server and of MongoDB. They need a grant with their name. */
  def needsOwnGrant(collection: String): Boolean = {
    val name = parse(collection)
    name.name.startsWith("system.") || name.database.exists(
      database => MongoDbDatabases.contains(database.toLowerCase)
    ) || belongsToServer(collection)
  }

  /** `isReserved` does not know the collections of the server if `AUTH_PREFIX` is empty. */
  def refuseServerCollection(collection: String): Unit =
    if (belongsToServer(collection)) throw invalid(s"the collection $collection belongs to the server")

  /** The names that belong to the server, to a bucket or to the database are not the business of a user: the collections of a bucket have their own routes. */
  def isReserved(name: String, systemPrefix: String): Boolean =
    name.startsWith("system.") || name.endsWith(BucketCollectionSuffix) || name.endsWith(GridFsBucketChunksSuffix) || (systemPrefix.nonEmpty && name.startsWith(
      systemPrefix
    ))

  def checkSource(source: CollectionName, systemPrefix: String): Unit =
    if (isReserved(source.name, systemPrefix)) {
      throw invalid(s"the collection ${source.name} belongs to the server or to a bucket and cannot be renamed or copied here")
    }

  /** The rules for the name of a collection that is created or the target of a rename or copy; `subject` starts the messages ("the name of the target"). */
  def checkName(name: String, systemPrefix: String, subject: String): Unit = {
    if (name.isBlank) throw invalid(s"$subject is empty")
    if (name.length > MaxNameLength) throw invalid(s"$subject is longer than $MaxNameLength characters")
    if (
      name.exists(
        c => c == '$' || c == '\u0000' || c.isControl
      )
    ) throw invalid(s"$subject contains characters that are not allowed ($$, control characters)")
    if (isReserved(name, systemPrefix))
      throw invalid(s"the name $name is reserved (system collections, the prefix of the server and the collections of a bucket)")
  }

  /** The target in the database of the source. A target with another database is refused: the database cannot rename or copy to another database. */
  def resolveTarget(source: CollectionName, target: String, defaultDatabase: String, systemPrefix: String): CollectionName = {
    val parsed         = parse(target.trim)
    val sourceDatabase = source.database.getOrElse(defaultDatabase)
    parsed.database.foreach(
      database =>
        if (!database.equalsIgnoreCase(sourceDatabase)) {
          throw invalid(s"the target is in the database $database, the collection is in $sourceDatabase")
        }
    )
    val name = parsed.name
    checkName(name, systemPrefix, "the name of the target")
    val resolved = CollectionName(source.database, name)
    if (resolved.name == source.name) throw invalid("the target is the collection itself")
    resolved
  }
}
