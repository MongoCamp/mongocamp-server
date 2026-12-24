package dev.mongocamp.server
import com.typesafe.scalalogging.LazyLogging
import java.util.concurrent.Executors
import org.apache.pekko.actor.ActorSystem
import scala.concurrent.ExecutionContext
import scala.concurrent.ExecutionContextExecutor

object ActorHandler extends LazyLogging {

  lazy val requestActorSystem: ActorSystem = ActorSystem("mongocamp-server-requests")

  /** The routes wait for the database and for the check of passwords. Every request has its own virtual thread, so that a slow one does not take the thread of
    * another one. The dispatcher of the actor system has only 8 threads on a small server.
    */
  lazy val requestExecutionContext: ExecutionContextExecutor =
    ExecutionContext.fromExecutor(
      Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("mongocamp-request-", 0).factory()),
      e => logger.error(s"unexpected error in a request: ${e.getMessage}", e)
    )

}
