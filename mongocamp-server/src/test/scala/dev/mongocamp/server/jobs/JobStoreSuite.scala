package dev.mongocamp.server.jobs

import dev.mongocamp.server.service.FailureCounter
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import org.quartz.impl.jdbcjobstore.Constants
import org.quartz.JobExecutionException
import org.quartz.JobKey
import org.quartz.TriggerKey
import org.slf4j.LoggerFactory

class JobStoreSuite extends munit.FunSuite {

  private def proxy[A](clazz: Class[A])(answer: String => Any): A =
    clazz.cast(
      Proxy.newProxyInstance(
        clazz.getClassLoader,
        Array[Class[?]](clazz),
        ((_, method, _) => answer(method.getName).asInstanceOf[AnyRef]): InvocationHandler
      )
    )

  // every statement changes one row and finds no row
  private val database: Connection = proxy(classOf[Connection]) {
    _ =>
      proxy(classOf[PreparedStatement]) {
        case "executeQuery" =>
          proxy(classOf[ResultSet]) {
            case "next" => java.lang.Boolean.FALSE
            case _      => null
          }
        case "executeUpdate" => Integer.valueOf(1)
        case _               => null
      }
  }

  private val brokenDatabase: Connection = proxy(classOf[Connection])(
    _ => throw new SQLException("the connection is gone")
  )

  private def delegate(): MongoDbJdbcDelegate = {
    val delegate = new MongoDbJdbcDelegate()
    delegate.initialize(LoggerFactory.getLogger(getClass), "QRTZ_", "suite", "instance", null, false, null)
    delegate
  }

  private val trigger = new TriggerKey("trigger", "group")
  private val job     = new JobKey("job", "group")

  test("a trigger is marked as broken, unless its job could not be read from the database") {
    val jobs = delegate()
    assertEquals(jobs.updateTriggerState(database, trigger, Constants.STATE_ERROR), 1)
    intercept[SQLException](jobs.selectJobDetail(brokenDatabase, job, null))
    assertEquals(jobs.updateTriggerState(database, trigger, Constants.STATE_ERROR), 0)
    intercept[SQLException](jobs.selectJobDetail(brokenDatabase, job, null))
    jobs.selectJobDetail(database, job, null)
    assertEquals(jobs.updateTriggerState(database, trigger, Constants.STATE_ERROR), 1)
  }

  test("only a job that fails is counted as failure") {
    val listener = new FailedJobListener()
    val before   = FailureCounter.Job.count
    listener.jobWasExecuted(null, null)
    assertEquals(FailureCounter.Job.count, before)
    listener.jobWasExecuted(null, new JobExecutionException("failed"))
    assertEquals(FailureCounter.Job.count, before + 1)
  }
}
