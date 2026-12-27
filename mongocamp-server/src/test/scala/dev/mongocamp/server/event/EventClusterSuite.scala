package dev.mongocamp.server.event

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.FailureCounter
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.util.concurrent.CopyOnWriteArrayList
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props
import org.jgroups.protocols.TP
import org.jgroups.BytesMessage
import org.jgroups.JChannel
import org.jgroups.Message
import scala.jdk.CollectionConverters._

case class ClusterSuiteEvent(value: String)       extends Event
case class ClusterSuiteUnreadEvent(value: String) extends Event
class ClusterSuiteBrokenEvent                     extends Event { val value = new Object() }

class ClusterSuiteListener(received: CopyOnWriteArrayList[String]) extends Actor {
  def receive: Receive = {
    case ClusterSuiteEvent(value) => received.add(value)
  }
}

// the event system of the server and a second instance in the same process
class EventClusterSuite extends MongoCampBaseServerSuite {

  override protected def onlyServerInProcess: Boolean = true

  private def waitFor(what: String)(condition: => Boolean): Unit = {
    val end = System.currentTimeMillis() + 20000
    while (!condition && System.currentTimeMillis() < end) Thread.sleep(50)
    assert(condition, what)
  }

  private def secret = ConfigurationService.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthSecret)

  // the server finds nobody, the second instance is told where the server is
  private def secondInstance(): JChannel = {
    val field = EventSystem.getClass.getDeclaredField("channel")
    field.setAccessible(true)
    val server  = field.get(EventSystem).asInstanceOf[JChannel]
    val address = server.getProtocolStack.getTransport.asInstanceOf[TP].localPhysicalAddress()
    val channel = ClusterChannel.create(ClusterChannel.serverConfig())
    channel.getProtocolStack.getTransport.asInstanceOf[TP].addPhysicalAddressToCache(server.getAddress, address)
    channel
  }

  test("events go to and come from another instance") {
    val received = new CopyOnWriteArrayList[String]()
    val remote   = new CopyOnWriteArrayList[Event]()
    val name     = s"event-cluster-${System.nanoTime()}"
    val listener = EventSystem.startActor(Props(new ClusterSuiteListener(received)), name)
    EventSystem.subscribe(listener, classOf[ClusterSuiteEvent])

    def sendFailures = FailureCounter.EventSend.count
    waitFor("the server is not alone at the start")(EventSystem.listOfMembers.size == 1)
    assert(EventSystem.isRead(classOf[ClusterSuiteEvent]))
    assert(!EventSystem.isRead(classOf[ClusterSuiteUnreadEvent]), "an event without any reader is reported as read")
    val failuresAlone = sendFailures
    EventSystem.publish(new ClusterSuiteBrokenEvent())
    assertEquals(sendFailures, failuresAlone, "an event is encrypted although there is nobody who reads it")

    val other = secondInstance()
    try {
      other.setReceiver(new org.jgroups.Receiver {
        override def receive(msg: Message): Unit =
          remote.add(new EventCipher(secret).decrypt(java.util.Arrays.copyOfRange(msg.getArray, msg.getOffset, msg.getOffset + msg.getLength)))
      })
      other.connect("mongocamp-all-events")
      waitFor(s"no cluster: ${other.getView}")(EventSystem.listOfMembers.size == 2 && other.getView.size() == 2)
      assert(EventSystem.isCoordinator)
      assert(EventSystem.isRead(classOf[ClusterSuiteUnreadEvent]), "the plugins of the other instance are not known")

      EventSystem.publish(ClusterSuiteEvent("local"))
      waitFor(s"not sent: $remote")(remote.asScala.exists(_ == ClusterSuiteEvent("local")))

      other.send(new BytesMessage(null, new EventCipher(secret).encrypt(ClusterSuiteEvent("remote"))))
      waitFor(s"not received: $received")(received.contains("remote"))
      assertEquals(received.asScala.count(_ == "local"), 1)

      val refused = FailureCounter.EventReceive.count
      other.send(new BytesMessage(null, new EventCipher("another secret").encrypt(ClusterSuiteEvent("foreign"))))
      waitFor("the refused event is not counted")(FailureCounter.EventReceive.count > refused)
      assert(!received.contains("foreign"))

      val failures = sendFailures
      EventSystem.publish(new ClusterSuiteBrokenEvent())
      assert(sendFailures > failures, "an event that cannot be sent is not counted")
    }
    finally {
      other.close()
      waitFor("the second instance does not leave")(EventSystem.listOfMembers.size == 1)
    }
  }
}
