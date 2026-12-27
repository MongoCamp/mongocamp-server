package dev.mongocamp.server.jobs

import dev.mongocamp.server.service.FailureCounter
import java.sql.Connection
import java.sql.SQLException
import java.util.List as JList
import org.quartz.impl.jdbcjobstore.Constants
import org.quartz.impl.jdbcjobstore.StdJDBCDelegate
import org.quartz.spi.ClassLoadHelper
import org.quartz.spi.OperableTrigger
import org.quartz.JobDetail
import org.quartz.JobKey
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

  // whether the last job of this thread could not be read because of the database
  private val isJobUnreadable = ThreadLocal.withInitial[Boolean](
    () => false
  )

  override def selectJobDetail(connection: Connection, jobKey: JobKey, loadHelper: ClassLoadHelper): JobDetail = {
    isJobUnreadable.set(false)
    try super.selectJobDetail(connection, jobKey, loadHelper)
    catch {
      case e: SQLException =>
        isJobUnreadable.set(true)
        throw e
    }
  }

  /** Quartz marks a trigger as broken if its job cannot be read, and never executes it again, also not after a restart. That is right for a job whose class is
    * missing, but not for a connection that broke off: then the trigger keeps its state, and the scheduler releases it.
    */
  override def updateTriggerState(connection: Connection, triggerKey: TriggerKey, state: String): Int =
    if (state == Constants.STATE_ERROR && isJobUnreadable.get()) {
      isJobUnreadable.set(false)
      logger.warn(s"the job of the trigger $triggerKey could not be read from the database, it is tried again")
      0
    }
    else super.updateTriggerState(connection, triggerKey, state)

  /** Without transactions a broken connection leaves a trigger that is marked as acquired but that nobody has in hand. It would not be executed again before
    * all instances are restarted. There are two cases: its fired trigger was not written, or it was written and only the answer got lost.
    *
    * Quartz selects and acquires within the lock of the cluster, so no other instance is between the two writes now. The thread that asks here is the only one
    * of this instance that acquires triggers, and it has executed or released the former ones: a fired trigger of this instance that is only acquired is a
    * remainder.
    */
  override def selectTriggerToAcquire(connection: Connection, noLaterThan: Long, noEarlierThan: Long, maxCount: Int): JList[TriggerKey] = {
    selectTriggersInState(connection, Constants.STATE_ACQUIRED).asScala.foreach {
      key =>
        val (remainders, others) = selectFiredTriggerRecords(connection, key.getName, key.getGroup).asScala.partition(
          fired => fired.getSchedulerInstanceId == instanceId && fired.getFireInstanceState == Constants.STATE_ACQUIRED
        )
        remainders.foreach(
          fired => deleteFiredTrigger(connection, fired.getFireInstanceId)
        )
        if (!others.exists(_.getFireInstanceState == Constants.STATE_ACQUIRED)) {
          logger.warn(s"the trigger $key was acquired by nobody after an interruption, it is released")
          updateTriggerStateFromOtherState(connection, key, Constants.STATE_WAITING, Constants.STATE_ACQUIRED)
        }
    }
    super.selectTriggerToAcquire(connection, noLaterThan, noEarlierThan, maxCount)
  }
}
