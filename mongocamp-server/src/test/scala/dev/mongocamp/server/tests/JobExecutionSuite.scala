package dev.mongocamp.server.tests

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.MongoDaoHolder.tokenCacheDao
import dev.mongocamp.server.model.auth.TokenCacheElement
import dev.mongocamp.server.test.client.api.JobsApi
import dev.mongocamp.server.test.client.model.JobConfig
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import org.joda.time.DateTime
import scala.concurrent.duration.DurationInt

// JobSuite needs a job class of the tests, this suite only uses a job of the server and works with the native image too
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

}
