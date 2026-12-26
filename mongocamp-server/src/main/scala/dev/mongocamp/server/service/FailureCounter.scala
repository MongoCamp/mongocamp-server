package dev.mongocamp.server.service

import java.util.concurrent.atomic.LongAdder

/** Failures that no client sees or that point to a problem of the operation, counted since the start of this instance. The metrics plugin shows them. */
enum FailureCounter(val metricName: String, val description: String) {

  case DatabaseRequest extends FailureCounter("database.request", "Requests answered with a server error because of MongoDB")
  case Job             extends FailureCounter("job", "Jobs that ended with an exception")
  case JobLock         extends FailureCounter("job.lock", "Locks of the job scheduler that expired while they were held")
  case JobTakenOver    extends FailureCounter("job.taken.over", "Triggers that were not executed because another instance took them over")
  case EventSend       extends FailureCounter("event.send", "Events that were not sent to the other instances")
  case EventReceive    extends FailureCounter("event.receive", "Events of other instances that could not be read")
  case EventListener   extends FailureCounter("event.listener", "Errors of plugins while they handled an event")

  private val counter = new LongAdder()

  def increment(): Unit = counter.increment()

  def count: Long = counter.sum()
}
