package dev.mongocamp.server.auth

import com.mongodb.MongoException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import java.util.concurrent.TimeUnit
import java.util.Date
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.FindOneAndUpdateOptions
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.ReturnDocument
import org.mongodb.scala.Document
import scala.util.Try

/** The counts in `mc_rate_limits`, shared by the instances of the server (`RATE_LIMIT_STORE=mongo`). The documents have the layout of nuxt-mongocamp-server:
  * one per key with the counts of the current window (`index`) and the previous one, removed by a TTL index.
  */
class MongoLoginCounter(protected val clock: () => Long = () => System.currentTimeMillis()) extends LoginCounterStore {

  private def collection = MongoDatabase.databaseProvider.collection(MongoDatabase.CollectionNameRateLimits)

  // without the indexes the counts are still right, the documents only stay
  private lazy val indexes: Unit = {
    Try(collection.createIndex(Map("expiresAt" -> 1), IndexOptions().name("mongocamp_rate_limit_ttl").expireAfter(0L, TimeUnit.SECONDS)).result())
    Try(collection.createIndex(Map("key" -> 1), IndexOptions().name("mongocamp_rate_limit_key")).result())
  }

  private def idFilter(key: String): Bson = Map("_id" -> s"$key#s")

  def count(key: String, windowMillis: Long): Double = {
    val now = clock()
    collection
      .find[Document](idFilter(key))
      .resultOption()
      .map(countOf(_, windowMillis, now))
      .getOrElse(0.0)
  }

  private def countOf(found: Document, windowMillis: Long, now: Long): Double = {
    val index             = now / windowMillis
    val document          = found.toBsonDocument
    def number(f: String) = document.getNumber(f).longValue()
    number("index") match {
      // a later window: the clock of another instance is ahead
      case stored if stored >= index     => weighted(number("current"), number("previous"), windowMillis, now)
      case stored if stored == index - 1 => weighted(0, number("current"), windowMillis, now)
      case _                             => 0.0
    }
  }

  /** The window is rotated and counted in one update, which is atomic across the instances. */
  def add(key: String, windowMillis: Long): Double = {
    indexes
    val now                                   = clock()
    val index                                 = now / windowMillis
    def or(field: String, default: Any)       = Map("$ifNull" -> List("$" + field, default))
    val same                                  = Map("$gte" -> List(or("index", -1L), index))
    val following                             = Map("$eq" -> List(or("index", -1L), index - 1))
    val update: Bson = Map(
      "$set" -> Map(
        "key" -> Map("$literal" -> key),
        "previous" -> Map(
          "$switch" -> Map(
            "branches" -> List(Map("case" -> same, "then" -> or("previous", 0)), Map("case" -> following, "then" -> or("current", 0))),
            "default"  -> 0
          )
        ),
        "current"   -> Map("$add" -> List(Map("$cond" -> List(same, or("current", 0), 0)), 1)),
        "index"     -> Map("$max" -> List(or("index", -1L), index)),
        "expiresAt" -> Map("$max" -> List(or("expiresAt", new Date(0)), new Date((index + 2) * windowMillis)))
      )
    )
    val options = FindOneAndUpdateOptions().upsert(true).returnDocument(ReturnDocument.AFTER)
    def run()   = countOf(collection.findOneAndUpdate(idFilter(key), Seq(update), options).result(), windowMillis, now)
    try run()
    catch {
      // two instances inserted the document at the same time: count again
      case e: MongoException if e.getCode == 11000 => run()
    }
  }

  def reset(key: String): Unit = collection.deleteMany(Map("key" -> key)).result()
}
