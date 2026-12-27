package dev.mongocamp.server.jobs

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDatabase
import java.util.Date
import org.mongodb.scala.bson.collection.immutable.Document
import org.quartz.impl.matchers.GroupMatcher
import org.quartz.Scheduler
import org.quartz.Trigger.TriggerState
import org.quartz.TriggerKey
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** Before 2.0 a short interruption of the database could mark a trigger as broken for ever, see [[MongoDbJdbcDelegate]]. They are released once for a database.
  * A trigger that is broken for another reason, for example because the class of its job is missing, is marked again at its next execution.
  */
object BrokenTriggers extends LazyLogging {

  private[server] val MarkerId = "MongoCampServer:brokenTriggersReleased"

  // the collection of the locks is only used by its ids
  private[server] def collection = MongoDatabase.databaseProvider.collection(s"${MongoDatabase.JobCollectionsPrefix}LOCKS")

  /** Two instances that start at the same time can both do it, that changes nothing. */
  def releaseOnce(scheduler: Scheduler): Unit =
    try {
      if (collection.find(Document("_id" -> MarkerId)).resultOption().isEmpty) {
        scheduler.getTriggerKeys(GroupMatcher.anyGroup[TriggerKey]()).asScala.filter(scheduler.getTriggerState(_) == TriggerState.ERROR).foreach {
          key =>
            scheduler.resetTriggerFromErrorState(key)
            logger.warn(s"the trigger $key was marked as broken and is executed again")
        }
        collection
          .replaceOne(
            Document("_id" -> MarkerId),
            Document("_id" -> MarkerId, "releasedAt" -> new Date()),
            new com.mongodb.client.model.ReplaceOptions().upsert(true)
          )
          .result()
      }
    }
    catch {
      // the server also works without it, the next start tries it again
      case NonFatal(e) => logger.error("the broken triggers of the jobs could not be released", e)
    }
}
