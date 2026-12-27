package dev.mongocamp.server.service

import dev.mongocamp.server.database.MongoDatabase
import dev.mongocamp.server.exception.MongoCampException

/** The password hash and the api key of the users collection and the values of the configurations (`AUTH_SECRET`). The routes for documents and collections do
  * not answer them, and they refuse requests that would give them away in another form (a copy under another name, a filter that guesses them).
  * `GET /admin/users` and `GET /system/configurations` are the ways to read them.
  */
object SecretFieldService {

  private val UserFields = Set("password", "apiKey", "apiKeyHash")

  private val ConfigurationFields = Set("value")

  // expressions can reach every field of the document ($$ROOT, $getField), they are not needed to read these collections
  private val ExpressionOperators = Set("$expr", "$where", "$jsonSchema")

  /** The secret fields of a collection (`mc_users`, `<default database>:mc_users`, `mc_configuration`), empty for every other collection. */
  def fieldsOf(collection: String): Set[String] = {
    val name      = CollectionNameService.parse(collection)
    val inDefault = name.database.forall(_.equalsIgnoreCase(MongoDatabase.databaseProvider.DefaultDatabaseName))
    name.name match {
      case MongoDatabase.CollectionNameUsers if inDefault         => UserFields
      case MongoDatabase.CollectionNameConfiguration if inDefault => ConfigurationFields
      case _                                                      => Set()
    }
  }

  def without(collection: String, document: Map[String, Any]): Map[String, Any] = document -- fieldsOf(collection)

  /** For the events with the former documents, plugins and the other instances of a cluster get them. */
  def withoutAll(collection: String, documents: List[Map[String, Any]]): List[Map[String, Any]] =
    if (hasSecrets(collection)) documents.map(without(collection, _)) else documents

  def checkField(collection: String, field: String): Unit = {
    val secrets = fieldsOf(collection)
    if (secrets.nonEmpty && (field.startsWith("$") || isSecret(field, secrets))) refuse(field)
  }

  def checkFilter(collection: String, filter: Map[String, Any]): Unit = {
    val secrets = fieldsOf(collection)
    if (secrets.nonEmpty) scanFilter(filter, secrets)
  }

  /** The operators of an update: `$rename` would copy a secret field, the others tell by their result what its value is. */
  def checkUpdate(collection: String, operations: Map[String, Any]): Unit = {
    val secrets = fieldsOf(collection)
    if (secrets.nonEmpty) {
      operations.foreach {
        case ("$set" | "$unset", _) =>
        case (_, fields: scala.collection.Map[_, _]) =>
          fields.foreach(
            entry => List(entry._1, entry._2).map(String.valueOf(_)).filter(isSecret(_, secrets)).foreach(refuse)
          )
        case _ =>
      }
    }
  }

  def hasSecrets(collection: String): Boolean = fieldsOf(collection).nonEmpty

  def checkSort(collection: String, sort: Map[String, Any]): Unit = sort.keys.foreach(checkField(collection, _))

  /** Only fields that are switched on or off: the value of a computed field could be a copy of a secret one. */
  def checkProjection(collection: String, projection: Map[String, Any]): Unit =
    if (fieldsOf(collection).nonEmpty) {
      projection.foreach {
        case (_, _: Boolean | _: Int | _: Long | _: Double) =>
        case (field, _)                                     => refuse(field)
      }
    }

  private def isSecret(field: String, secrets: Set[String]): Boolean = secrets.contains(field.takeWhile(_ != '.'))

  private def scanFilter(value: Any, secrets: Set[String]): Unit = value match {
    case map: collection.Map[_, _] =>
      map.foreach(
        entry => {
          val key = entry._1.toString
          if (ExpressionOperators.contains(key) || isSecret(key, secrets)) refuse(key)
          // the value of a field is compared, only an operator ($and, $or, $nor) contains further fields of the document
          if (key.startsWith("$")) scanFilter(entry._2, secrets)
        }
      )
    case iterable: Iterable[_] => iterable.foreach(scanFilter(_, secrets))
    case _                     =>
  }

  private def refuse(field: String) = throw MongoCampException.badRequestException(s"$field cannot be used for this collection")
}
