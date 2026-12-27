package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDaoHolder.tokenCacheDao
import dev.mongocamp.server.model.auth.TokenCacheElement
import dev.mongocamp.server.test.client.api.JobsApi
import dev.mongocamp.server.test.client.model.JobConfig
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.joda.time.DateTime
import scala.concurrent.duration.DurationInt

// JobSuite needs a job class of the tests, this suite only uses a job of the server and works with the docker image too
class JobExecutionSuite extends MongoCampBaseServerSuite {

  private lazy val jobsApi: JobsApi = JobsApi()
  private val jobClass              = "dev.mongocamp.server.jobs.CleanUpTokenJob"
  private val group                 = "JobExecution"
  private val name                  = "EverySecond"

  test("the jobs of the server are found") {
    assert(executeRequestToResponse(jobsApi.possibleJobsList("", "", adminBearerToken, "")()).contains(jobClass))
  }

  test("a scheduled job is executed") {
    val expiredToken = "expired-token-of-job-execution-suite"
    tokenCacheDao.insertOne(TokenCacheElement(expiredToken, "nobody", new DateTime().minusHours(1))).result()
    def isTokenStored = tokenCacheDao.find(Map("token" -> expiredToken)).resultOption().isDefined
    assertEquals(isTokenStored, true)

    executeRequestToResponse(jobsApi.registerJob("", "", adminBearerToken, "")(JobConfig(name, jobClass, "", "* * * ? * * *", group, 1)))
    val deadline = System.currentTimeMillis() + 20.seconds.toMillis
    while (isTokenStored && System.currentTimeMillis() < deadline) Thread.sleep(250)
    assertEquals(isTokenStored, false, "the job did not remove the expired token")
  }

  test("a job is deleted") {
    assertEquals(executeRequestToResponse(jobsApi.deleteJob("", "", adminBearerToken, "")(group, name)).value, true)
    assertEquals(executeRequestToResponse(jobsApi.jobsList("", "", adminBearerToken, "")()).exists(_.group == group), false)
  }

  private def register(config: JobConfig) = executeRequest(jobsApi.registerJob("", "", adminBearerToken, "")(config))
  private def expressions =
    executeRequestToResponse(jobsApi.jobsList("", "", adminBearerToken, "")())
      .filter(_.group == group)
      .map(
        job => job.name -> job.cronExpression
      )
      .toMap

  test("a cron expression without ? is accepted and answered as it was sent") {
    val response = register(JobConfig("Weekday", jobClass, "", "30 2 * * 1-5", group, 1))
    assertEquals(response.code.code, 200)
    assertEquals(response.body.toOption.map(_.cronExpression), Some("30 2 * * 1-5"))
    assertEquals(response.body.toOption.exists(_.nextScheduledFireTime.isDefined), true)
    assertEquals(expressions, Map("Weekday" -> "30 2 * * 1-5"))
  }

  test("an invalid cron expression is a bad request") {
    val response = register(JobConfig("Invalid", jobClass, "", "every monday", group, 1))
    assertEquals(response.code.code, 400)
    assert(response.header("x-error-message").exists(_.contains("every monday")), response.headers.toString)
  }

  test("a job that exists is still a failed precondition") {
    assertEquals(register(JobConfig("Weekday", jobClass, "", "@daily", group, 1)).code.code, 412)
    // the scheduler refuses a time in the past, that is not "already added"
    assertEquals(register(JobConfig("Never", jobClass, "", "0 0 0 1 1 ? 2020", group, 1)).code.code, 400)
  }

  test("a refused update keeps the job") {
    def update(config: JobConfig) = executeRequest(jobsApi.updateJob("", "", adminBearerToken, "")(group, "Weekday", config)).code.code
    assertEquals(register(JobConfig("Other", jobClass, "", "@daily", group, 1)).code.code, 200)
    val before = expressions
    assertEquals(update(JobConfig("Weekday", jobClass, "", "61 * * * *", group, 1)), 400)
    assertEquals(expressions, before)
    assertEquals(update(JobConfig("Weekday", "dev.mongocamp.Missing", "", "@daily", group, 1)), 404)
    assertEquals(expressions, before)
    assertEquals(update(JobConfig("Other", jobClass, "", "@daily", group, 1)), 412)
    assertEquals(expressions, before)
    assertEquals(update(JobConfig("Weekday", jobClass, "", "@hourly", group, 1)), 200)
    assertEquals(expressions, Map("Weekday" -> "@hourly", "Other" -> "@daily"))
  }

  test("cleanup") {
    expressions.keys.foreach(
      job => executeRequestToResponse(jobsApi.deleteJob("", "", adminBearerToken, "")(group, job))
    )
  }
}
