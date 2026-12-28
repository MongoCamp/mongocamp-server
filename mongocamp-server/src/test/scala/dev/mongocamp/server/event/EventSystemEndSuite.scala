package dev.mongocamp.server.event

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.actor.Props
import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

class EndSuiteListener(started: CountDownLatch, goOn: CountDownLatch, received: CopyOnWriteArrayList[String]) extends Actor {
  def receive: Receive = {
    case value: String =>
      started.countDown()
      // the next events wait while the end comes
      goOn.await(10, TimeUnit.SECONDS)
      received.add(value)
  }
  override def postStop(): Unit = received.add("end"): Unit
}

class EventSystemEndSuite extends munit.FunSuite {

  private def withListener(test: (ActorSystem, CopyOnWriteArrayList[String]) => Unit): Unit = {
    val system = ActorSystem("event-system-end")
    try test(system, new CopyOnWriteArrayList[String]())
    finally Await.ready(system.terminate(), 20.seconds): Unit
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    // the first use of the object takes longer than the tests wait
    EventSystem.finish(Nil, 1.second)
  }

  test("the events that already wait are handled before an actor ends") {
    withListener {
      (system, received) =>
        val started = new CountDownLatch(1)
        val goOn    = new CountDownLatch(1)
        val actor   = system.actorOf(Props(new EndSuiteListener(started, goOn, received)))
        List("first", "second", "third").foreach(actor ! _)
        assert(started.await(10, TimeUnit.SECONDS))
        // the end is there before the first event is done, a stop would drop the other ones
        val end = Future {
          EventSystem.finish(List(actor), 10.seconds)
          system.stop(actor)
        }
        Thread.sleep(300)
        assert(!end.isCompleted, "the end does not wait for the events")
        goOn.countDown()
        Await.result(end, 10.seconds)
        Await.ready(system.terminate(), 10.seconds)
        assertEquals(received.asScala.toList, List("first", "second", "third", "end"))
    }
  }

  test("an actor that does not end holds up the shutdown only for the given time") {
    withListener {
      (system, received) =>
        val started = new CountDownLatch(1)
        val goOn    = new CountDownLatch(1)
        val actors  = List.fill(3)(system.actorOf(Props(new EndSuiteListener(started, goOn, received))))
        actors.foreach(_ ! "first")
        assert(started.await(10, TimeUnit.SECONDS))
        val start = System.nanoTime()
        EventSystem.finish(actors, 100.millis)
        val millis = (System.nanoTime() - start) / 1000000
        goOn.countDown()
        assert(millis < 2000, millis.toString)
    }
  }
}
