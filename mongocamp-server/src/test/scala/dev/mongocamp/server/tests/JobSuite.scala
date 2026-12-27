package dev.mongocamp.server.tests

import dev.mongocamp.server.plugin.JobPlugin
import dev.mongocamp.server.test.client.api.JobsApi
import dev.mongocamp.server.test.client.model.JobConfig
import dev.mongocamp.server.test.CountingTestJob
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import scala.concurrent.duration.DurationInt

class JobSuite extends MongoCampBaseServerSuite {

  lazy val jobsApi: JobsApi = JobsApi()

  test("check pre triggered job was running".tag(ServerInProcess)) {
    executeRequestToResponse(jobsApi.possibleJobsList("", "", adminBearerToken, "")())
    // it runs every five seconds, the server can have started just now
    val end = System.currentTimeMillis() + 20000
    while (CountingTestJob.counter == 0 && System.currentTimeMillis() < end) Thread.sleep(100)
    assertEquals(CountingTestJob.counter > 0, true)
  }

  test("check possible jobs as admin".tag(ServerInProcess)) {
    val jobsList = executeRequestToResponse(jobsApi.possibleJobsList("", "", adminBearerToken, "")())
    assertEquals(jobsList.size, 2)
    assertEquals(jobsList.last, "dev.mongocamp.server.test.CountingTestJob")
    assertEquals(jobsList.head, "dev.mongocamp.server.jobs.CleanUpTokenJob")
  }

  test("check possible jobs as user") {
    val response = executeRequest(jobsApi.possibleJobsList("", "", testUserBearerToken, "")())
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for request")
  }

  test("list jobs as admin".tag(ServerInProcess)) {
    val jobsList = executeRequestToResponse(jobsApi.jobsList("", "", adminBearerToken, "")())
    assertEquals(jobsList.size, 2)
    val fistJob = jobsList.maxBy(_.name)
    assertEquals(fistJob.jobClassName, "dev.mongocamp.server.test.CountingTestJob")
    assertEquals(fistJob.name, "CountingTestJob")
    assertEquals(fistJob.group, "Default")
    assertEquals(fistJob.description, None)
    assertEquals(fistJob.cronExpression, "0/5 * * ? * * *")
    assertEquals(fistJob.nextScheduledFireTime.isDefined, true)
  }

  test("list jobs as user") {
    val response = executeRequest(jobsApi.jobsList("", "", testUserBearerToken, "")())
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for request")
  }

  test("execute jobs as admin".tag(ServerInProcess)) {
    val countBefore = CountingTestJob.counter
    val executedJob = executeRequestToResponse(jobsApi.executeJob("", "", adminBearerToken, "")("Default", "CountingTestJob"))
    assertEquals(executedJob.value, true)
    Thread.sleep(1.seconds.toMillis)
    val countAfter = CountingTestJob.counter
    assertEquals(countAfter > countBefore, true)
  }

  test("execute jobs as user") {
    val response = executeRequest(jobsApi.executeJob("", "", testUserBearerToken, "")("Default", "CountingTestJob"))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for request")
  }

  test("register job as admin".tag(ServerInProcess)) {
    val config      = JobConfig("RandomNewJobName", "dev.mongocamp.server.test.CountingTestJob", "registeredJob", "34 34 0 1 1/7 ? 2022/7", "NewGroup", 1)
    val executedJob = executeRequestToResponse(jobsApi.registerJob("", "", adminBearerToken, "")(config))
    assertEquals(executedJob.name, config.name)
    assertEquals(executedJob.group, config.group)
    assertEquals(executedJob.jobClassName, config.className)
    assertEquals(executedJob.cronExpression, config.cronExpression)
    assertEquals(executedJob.description.get, config.description)
    assertEquals(executedJob.nextScheduledFireTime.isDefined, true)
  }

  test("register job as user") {
    val config   = JobConfig("RandomNewJobName", "dev.mongocamp.server.test.CountingTestJob", "registeredJob", "34 34 0 1 1/7 ? 2022/7", "NewGroup", 1)
    val response = executeRequest(jobsApi.registerJob("", "", testUserBearerToken, "")(config))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for request")
  }

  test("update job as admin".tag(ServerInProcess)) {
    val config =
      JobConfig("RandomNewJobNameChanged", "dev.mongocamp.server.test.CountingTestJob", "Changed Description", "34 34 0 1 1/7 ? 2022/7", "NewGroup", 1)
    val executedJob = executeRequestToResponse(jobsApi.updateJob("", "", adminBearerToken, "")("NewGroup", "RandomNewJobName", config))
    assertEquals(executedJob.name, config.name)
    assertEquals(executedJob.group, config.group)
    assertEquals(executedJob.jobClassName, config.className)
    assertEquals(executedJob.cronExpression, config.cronExpression)
    assertEquals(executedJob.description.get, config.description)
    assertEquals(executedJob.nextScheduledFireTime.isDefined, true)
  }

  test("update not existing job as admin") {
    val config   = JobConfig("RandomNewJobNameChanged", "dev.mongocamp.server.test.CountingTestJob", "registeredJob", "34 34 0 1 1/7 ? 2022/7", "NewGroup", 1)
    val response = executeRequest(jobsApi.updateJob("", "", adminBearerToken, "")("NewGroup", "FreakyName", config))
    assertEquals(response.code.code, 404)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "FreakyName with group NewGroup does not exists.")
  }

  test("update job as user") {
    val config   = JobConfig("RandomNewJobName", "dev.mongocamp.server.server.CountingTestJob", "registeredJob", "34 34 0 1 1/7 ? 2022/7", "NewGroup", 1)
    val response = executeRequest(jobsApi.updateJob("", "", testUserBearerToken, "")("NewGroup", "RandomNewJobName", config))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for request")
  }

  test("delete job as admin".tag(ServerInProcess)) {
    val jobsList1 = executeRequestToResponse(jobsApi.jobsList("", "", adminBearerToken, "")())
    assertEquals(jobsList1.size, 3)
    val deleteResponse = executeRequestToResponse(jobsApi.deleteJob("", "", adminBearerToken, "")("NewGroup", "RandomNewJobNameChanged"))
    assertEquals(deleteResponse.value, true)
    val jobsList2 = executeRequestToResponse(jobsApi.jobsList("", "", adminBearerToken, "")())
    assertEquals(jobsList2.size, 2)
  }

  test("delete job as user") {
    val response = executeRequest(jobsApi.deleteJob("", "", testUserBearerToken, "")("NewGroup", "RandomNewJobNameChanged"))
    assertEquals(response.code.code, 403)
    assertEquals(response.header("x-error-message").isDefined, true)
    assertEquals(response.header("x-error-message").get, "user not authorized for request")
  }

  test("an update that fails keeps the job, a rename moves it".tag(ServerInProcess)) {
    def keys                               = JobPlugin.jobsList().filter(_.group == "UpdateGroup").map(_.name).toSet
    val className                          = "dev.mongocamp.server.test.CountingTestJob"
    val user                               = dev.mongocamp.server.model.auth.UserInformation("admin", "", None, List())
    def config(name: String, cron: String) = dev.mongocamp.server.model.JobConfig(name, className, "", cron, "UpdateGroup", 1)
    val cron                               = "0 0 0 1 1 ? 2099"
    JobPlugin.addJob(config("first", cron))
    JobPlugin.addJob(config("second", cron))
    // the trigger would never fire, the scheduler refuses it
    intercept[Exception](JobPlugin.updateJob(user, "UpdateGroup", "first", config("first", "0 0 0 1 1 ? 2001")))
    intercept[Exception](JobPlugin.updateJob(user, "UpdateGroup", "first", config("renamed", "0 0 0 1 1 ? 2001")))
    intercept[Exception](JobPlugin.updateJob(user, "UpdateGroup", "first", config("second", cron)))
    assertEquals(keys, Set("first", "second"))
    assertEquals(JobPlugin.getTriggerList("UpdateGroup", "first").size, 1)
    assert(JobPlugin.updateJob(user, "UpdateGroup", "first", config("first", "0 0 0 2 1 ? 2099")))
    assertEquals(
      JobPlugin
        .jobsList()
        .find(
          job => job.group == "UpdateGroup" && job.name == "first"
        )
        .map(_.cronExpression),
      Some("0 0 0 2 1 ? 2099")
    )
    assertEquals(JobPlugin.getTriggerList("UpdateGroup", "first").size, 1)
    assert(JobPlugin.updateJob(user, "UpdateGroup", "first", config("renamed", cron)))
    assertEquals(keys, Set("renamed", "second"))
    intercept[dev.mongocamp.server.exception.MongoCampException](JobPlugin.executeJob("UpdateGroup", "first"))
    keys.foreach(JobPlugin.deleteJob(user, "UpdateGroup", _))
  }
}
