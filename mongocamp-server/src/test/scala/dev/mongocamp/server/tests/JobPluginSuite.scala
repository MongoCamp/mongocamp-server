package dev.mongocamp.server.tests

import dev.mongocamp.server.event.job.CreateJobEvent
import dev.mongocamp.server.event.job.DeleteJobEvent
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.jobs.CleanUpTokenJob
import dev.mongocamp.server.model.auth.UserInformation
import dev.mongocamp.server.model.JobConfig
import dev.mongocamp.server.plugin.JobPlugin
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.concurrent.CopyOnWriteArrayList
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props
import scala.jdk.CollectionConverters._

case class JobSuiteMarker(value: String) extends Event

class JobEventListener(received: CopyOnWriteArrayList[String]) extends Actor {
  def receive: Receive = {
    case event: CreateJobEvent => received.add(s"create ${event.jobConfig.group}/${event.jobConfig.name}")
    case event: DeleteJobEvent => received.add(s"delete ${event.jobGroup}/${event.jobName}")
    case JobSuiteMarker(value) => received.add(value)
  }
}

class JobPluginSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private val user      = UserInformation("jobPluginSuite", "", None, Nil)
  private val className = classOf[CleanUpTokenJob].getName
  private val cron      = "0 0 0 1 1 ?"

  private def jobConfig(group: String, name: String) = JobConfig(name, className, "", cron, group, 5)

  private def eventsOf(group: String)(body: => Unit): List[String] = {
    val received = new CopyOnWriteArrayList[String]()
    val listener = EventSystem.startActor(Props(new JobEventListener(received)), s"jobListener-${System.nanoTime()}")
    List(classOf[CreateJobEvent], classOf[DeleteJobEvent], classOf[JobSuiteMarker]).foreach(
      clazz => EventSystem.subscribe(listener, clazz)
    )
    body
    // the events of one thread arrive in their order, nothing is missing when the marker is there
    val marker = s"marker-$group"
    EventSystem.publish(JobSuiteMarker(marker))
    val end = System.currentTimeMillis() + 10000
    while (!received.contains(marker) && System.currentTimeMillis() < end) Thread.sleep(20)
    assert(received.contains(marker))
    received.asScala.toList.filter(_.contains(s" $group/"))
  }

  test("adding and deleting a job is published, a delete without a job is not") {
    val group = s"events-${System.nanoTime()}"
    val events = eventsOf(group) {
      assert(JobPlugin.addJob(jobConfig(group, "one"), Some(user)))
      assert(JobPlugin.deleteJob(user, group, "one"))
      assert(!JobPlugin.deleteJob(user, group, "one"))
    }
    assertEquals(events, List(s"create $group/one", s"delete $group/one"))
  }

  test("a job that is renamed by an update is not published as a new and a deleted job") {
    val group = s"rename-${System.nanoTime()}"
    JobPlugin.addJob(jobConfig(group, "before"))
    try {
      val events = eventsOf(group) {
        assert(JobPlugin.updateJob(user, group, "before", jobConfig(group, "after")))
      }
      assertEquals(events, Nil)
    }
    finally {
      JobPlugin.deleteJob(user, group, "before", sendEvent = false)
      JobPlugin.deleteJob(user, group, "after", sendEvent = false)
      ()
    }
  }

  test("a job without a name has the name of its class") {
    val group = s"unnamed-${System.nanoTime()}"
    JobPlugin.addJob(jobConfig(group, " "))
    try assert(JobPlugin.getTriggerList(group, "CleanUpTokenJob").nonEmpty)
    finally {
      JobPlugin.deleteJob(user, group, "CleanUpTokenJob", sendEvent = false)
      ()
    }
  }

  test("a job without a trigger is described as not scheduled") {
    val information = JobPlugin.convertToJobInformation("nobody", s"nothing-${System.nanoTime()}", className, "")
    assertEquals((information.cronExpression, information.nextScheduledFireTime), ("", None))
    assert(information.scheduleInformation.exists(_.contains("is not scheduled")), information.scheduleInformation.toString)
  }
}
