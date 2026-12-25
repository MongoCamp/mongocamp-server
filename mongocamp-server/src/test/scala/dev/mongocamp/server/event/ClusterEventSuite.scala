package dev.mongocamp.server.event

import better.files.Resource
import dev.mongocamp.server.event.user.LoginEvent
import dev.mongocamp.server.model.auth.UserInformation
import java.util.concurrent.CopyOnWriteArrayList
import org.jgroups.BytesMessage
import org.jgroups.JChannel
import org.jgroups.util.Util
import org.jgroups.Message
import scala.jdk.CollectionConverters._

class ClusterEventSuite extends munit.FunSuite {

  private val event = LoginEvent(UserInformation("somebody", "", None, List("role")))

  // the discovery of the server needs multicast, both instances are in this process here
  private def newChannel(): JChannel = {
    val config = Resource.getAsString("jgroups.xml").replace("<PING num_discovery_runs=\"3\"/>", "<LOCAL_PING/>").replace("desired_avg_gossip=\"5000\"", "desired_avg_gossip=\"300\"")
    ClusterChannel.create(new java.io.ByteArrayInputStream(config.getBytes("UTF-8")))
  }

  private def waitFor(what: String)(condition: => Boolean): Unit = {
    val end = System.currentTimeMillis() + 8000
    while (!condition && System.currentTimeMillis() < end) Thread.sleep(50)
    assert(condition, what)
  }

  test("an event is the same after the way to another instance with the same secret") {
    val received = new EventCipher("secret").decrypt(new EventCipher("secret").encrypt(event)).asInstanceOf[LoginEvent]
    assertEquals((received.userInformation, received.id), (event.userInformation, event.id))
  }

  test("bytes of somebody without the secret are never read as objects") {
    val bytes = new EventCipher("secret").encrypt(event)
    intercept[javax.crypto.AEADBadTagException](new EventCipher("other").decrypt(bytes))
    bytes(bytes.length - 1) = (bytes(bytes.length - 1) ^ 1).toByte
    intercept[javax.crypto.AEADBadTagException](new EventCipher("secret").decrypt(bytes))
    intercept[Exception](new EventCipher("secret").decrypt(Array[Byte](1, 2, 3)))
  }

  test("the messages of JGroups itself still work, events do not get lost") {
    val name     = s"cluster-event-suite-${System.nanoTime()}"
    val received = new CopyOnWriteArrayList[Event]()
    val sender   = newChannel()
    val receiver = newChannel()
    try {
      receiver.setReceiver(new org.jgroups.Receiver {
        override def receive(msg: Message): Unit =
          received.add(new EventCipher("secret").decrypt(java.util.Arrays.copyOfRange(msg.getArray, msg.getOffset, msg.getOffset + msg.getLength)))
      })
      sender.connect(name)
      receiver.connect(name)
      waitFor(s"no cluster: ${sender.getView} ${receiver.getView}")(sender.getView.size() == 2 && receiver.getView.size() == 2)
      val events = (1 to 60).map(_ => LoginEvent(event.userInformation))
      // longer than several rounds of the STABLE protocol, which sends java objects of JGroups
      events.foreach {
        next =>
          sender.send(new BytesMessage(null, new EventCipher("secret").encrypt(next)).setFlag(Message.TransientFlag.DONT_LOOPBACK))
          Thread.sleep(50)
      }
      waitFor(s"only ${received.size()} events arrived")(received.size() == events.size)
      assertEquals(received.asScala.map(_.id).toList, events.map(_.id).toList)
      // the sender only forgets sent messages after the answers of the others
      val table = sender.getProtocolStack.findProtocol[org.jgroups.protocols.pbcast.NAKACK2](classOf[org.jgroups.protocols.pbcast.NAKACK2])
      waitFor(s"the sent messages stay in the memory: ${table.getXmitTableUndeliveredMsgs} ${table.getXmitTableNumCurrentRows}")(sentMessages(table) < events.size / 2)
    }
    finally {
      sender.close()
      receiver.close()
    }
  }

  private def sentMessages(protocol: org.jgroups.protocols.pbcast.NAKACK2): Int = protocol.getSizeOfAllMessages.toInt match {
    case 0     => 0
    case bytes => bytes / new EventCipher("secret").encrypt(event).length
  }

  test("JGroups reads no java object of a message, also not in bytes that are marked as object") {
    newChannel().close()
    val bytes   = Util.objectToByteBuffer(event)
    val message = new BytesMessage(null, bytes)
    message.setFlag(Message.Flag.SERIALIZED)
    val error = intercept[IllegalArgumentException](message.getObject[Any]())
    assert(error.getCause.isInstanceOf[java.io.InvalidClassException], error.toString)
    intercept[java.io.InvalidClassException](Util.objectFromStream[Any](new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))))
  }
}
