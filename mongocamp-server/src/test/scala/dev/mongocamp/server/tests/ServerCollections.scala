package dev.mongocamp.server.tests

/** MongoDB creates a collection with its first document, so those of the jobs and of the login limits depend on the suites before. */
object ServerCollections {

  private val onDemand = "mc_rate_limits" ::
    List("CRON_TRIGGERS", "FIRED_TRIGGERS", "JOB_DETAILS", "LOCKS", "SCHEDULER_STATE", "SIMPLE_TRIGGERS", "TRIGGERS").map("mc_jobs_" + _)

  def withoutOnDemand(names: Seq[String]): List[String] = names.filterNot(onDemand.contains).toList
}
