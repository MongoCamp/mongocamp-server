package dev.mongocamp.server.event

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.service.ConfigurationRead
import dev.mongocamp.server.service.FailureCounter
import dev.mongocamp.server.Server
import java.util.concurrent.CopyOnWriteArrayList
import org.apache.pekko.actor.ActorRef
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.Props
import org.apache.pekko.event.Logging
import org.apache.pekko.pattern.gracefulStop
import org.jgroups.Address
import org.jgroups.BytesMessage
import org.jgroups.JChannel
import org.jgroups.Message
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.Await
import scala.jdk.CollectionConverters._
import scala.util.Failure
import scala.util.Success
import scala.util.Try

object EventSystem extends LazyLogging {

  // read by the threads of the channel while plugins subscribe
  private lazy val listeners = new CopyOnWriteArrayList[(ActorRef, Class[? <: Event])]()

  private lazy val startedActors = new CopyOnWriteArrayList[ActorRef]()

  private val channel: JChannel = {
    val channel = ClusterChannel.create(ClusterChannel.serverConfig())
    channel.setReceiver(new org.jgroups.Receiver {

      override def receive(msg: Message): Unit =
        if (msg.hasArray) {
          val bytes = java.util.Arrays.copyOfRange(msg.getArray, msg.getOffset, msg.getOffset + msg.getLength)
          Try(cipher.decrypt(bytes)) match {
            case Success(event) => dispatch(event)
            case Failure(ex) =>
              FailureCounter.EventReceive.increment()
              logger.warn(s"an event of ${msg.getSrc} was refused, all instances need the same AUTH_SECRET and version: $ex")
          }
        }

    })

    Server.registerServerShutdownCallBacks(
      () => shutdown()
    )

    channel.connect("mongocamp-all-events")
  }

  private[server] def shutdown(): Unit = {
    // before the channel is closed: the actors ask it whether this instance is the coordinator
    finish(startedActors.asScala.toList, 10.seconds)
    // leaves the cluster too
    channel.close()
    Try { Await.ready(eventBusActorSystem.terminate(), 1.second) }
  }

  /** Ends the actors after the events they already have: the end of an actor system would drop the ones that wait. */
  private[server] def finish(actors: List[ActorRef], wait: FiniteDuration): Unit = {
    val ended = actors.map(gracefulStop(_, wait))
    ended.foreach(
      end => Try { Await.ready(end, wait) }
    )
  }

  private lazy val eventBusActorSystem: ActorSystem = {
    val system = ActorSystem("mongocamp-server-event")
    // an actor that throws is started again by Pekko, only the event is lost
    system.eventStream.subscribe(system.actorOf(Props(classOf[ListenerErrorActor]), "listenerErrors"), classOf[Logging.Error])
    system
  }

  private def dispatch(event: Event): Unit = listeners.forEach {
    case (actor, clazz) => if (clazz.isAssignableFrom(event.getClass)) actor ! event
  }

  private def cipher: EventCipher = new EventCipher(ConfigurationRead.noPublishReader.getConfigValue[String](DefaultConfigurations.ConfigKeyAuthSecret))

  // an event is only a notification: a failure to send it (for example a class that cannot be serialized) must
  // never turn a request that already changed data into an error response
  def publish(event: Event): Unit = {
    dispatch(event)
    // the event is only encrypted if there is another instance that reads it
    Try {
      if (channel.getView != null && channel.getView.size() > 1) {
        channel.send(new BytesMessage(null, cipher.encrypt(event)).setFlag(Message.TransientFlag.DONT_LOOPBACK))
      }
    }.failed.foreach(
      ex => {
        FailureCounter.EventSend.increment()
        logger.error("could not publish event <%s>".format(event.getClass.getName), ex)
      }
    )
  }

  /** Whether an event of this class has a reader: a plugin of this instance or another instance, whose plugins are not known here. */
  def isRead(clazz: Class[? <: Event]): Boolean =
    listeners.asScala.exists(_._2.isAssignableFrom(clazz)) || Option(channel.getView).exists(_.size() > 1)

  def subscribe(actorRef: ActorRef, clazz: Class[? <: Event]): Unit = {
    listeners.add((actorRef, clazz))
  }

  def startActor(props: Props, name: String): ActorRef = {
    val actor = eventBusActorSystem.actorOf(props, name)
    startedActors.add(actor)
    actor
  }

  def listOfMembers: List[Address] = {
    channel.view.getMembers.asScala.toList
  }

  def coordinator: Address = {
    channel.view.getCoord
  }

  def isCoordinator: Boolean = {
    channel.view.getCoord.equals(channel.address)
  }

}
