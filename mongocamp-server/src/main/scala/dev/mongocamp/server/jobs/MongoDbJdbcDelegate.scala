package dev.mongocamp.server.jobs

import dev.mongocamp.server.service.FailureCounter
import java.sql.Connection
import java.sql.SQLException
import java.util.List as JList
import org.quartz.impl.jdbcjobstore.Constants
import org.quartz.impl.jdbcjobstore.StdJDBCDelegate
import org.quartz.spi.OperableTrigger
import org.quartz.JobDetail
import org.quartz.TriggerKey
import scala.jdk.CollectionConverters._

/** SQL statements of Quartz (configured in quartz.properties).
  *
  * An instance that stands still (a long garbage collection, a paused virtual machine, no network) is taken for failed: another instance removes its fired
  * triggers and executes them itself. When the first one goes on, the trigger is still marked as acquired, now by the other instance. Quartz does not look at
  * the number of changed rows and would execute the job a second time.
  */
class MongoDbJdbcDelegate extends StdJDBCDelegate {

  override def updateFiredTrigger(connection: Connection, trigger: OperableTrigger, state: String, job: JobDetail): Int = {
    val changed = super.updateFiredTrigger(connection, trigger, state, job)
    if (changed == 0) {
      FailureCounter.JobTakenOver.increment()
      throw new SQLException(s"the trigger ${trigger.getKey} was taken over by another instance, it is not executed here")
    }
    changed
  }

  /** Without transactions a trigger can be marked as acquired while its fired trigger is missing, because the connection broke in between. Nobody would execute it
    * again before all instances are restarted. Quartz selects and acquires within the lock of the cluster, so no other instance is between these two steps now.
    */
  override def selectTriggerToAcquire(connection: Connection, noLaterThan: Long, noEarlierThan: Long, maxCount: Int): JList[TriggerKey] = {
    selectTriggersInState(connection, Constants.STATE_ACQUIRED).asScala
      .filter(key => selectFiredTriggerRecords(connection, key.getName, key.getGroup).isEmpty)
      .foreach {
        key =>
          logger.warn(s"the trigger $key was acquired by nobody after an interruption, it is released")
          updateTriggerStateFromOtherState(connection, key, Constants.STATE_WAITING, Constants.STATE_ACQUIRED)
      }
    super.selectTriggerToAcquire(connection, noLaterThan, noEarlierThan, maxCount)
  }
}
