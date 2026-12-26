package dev.mongocamp.server.jobs

import dev.mongocamp.server.service.FailureCounter
import java.sql.Connection
import java.sql.SQLException
import org.quartz.impl.jdbcjobstore.StdJDBCDelegate
import org.quartz.spi.OperableTrigger
import org.quartz.JobDetail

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
}
