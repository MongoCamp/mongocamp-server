package dev.mongocamp.server.jobs

import dev.mongocamp.server.service.FailureCounter
import org.quartz.listeners.JobListenerSupport
import org.quartz.JobExecutionContext
import org.quartz.JobExecutionException

/** Quartz writes the exception of a job to the log, here it is counted. */
class FailedJobListener extends JobListenerSupport {

  override def getName: String = "mongocamp-failed-jobs"

  override def jobWasExecuted(context: JobExecutionContext, exception: JobExecutionException): Unit =
    if (exception != null) FailureCounter.Job.increment()
}
