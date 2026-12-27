package dev.mongocamp.server

import com.typesafe.scalalogging.LazyLogging
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

/** Without the server the other threads (jobs, event system) would keep a process alive that does not answer, so it ends and can be started again. */
private[server] object ServerStart extends LazyLogging {

  def exitOnFailure(start: => Future[Unit], isBound: => Boolean, exit: Int => Unit)(implicit ex: ExecutionContext): Future[Unit] = {
    val started =
      try start
      // also a LinkageError, for example of a plugin without one of its libraries: for NonFatal that is a fatal one
      catch { case e: Throwable => Future.failed(e) }
    started.recover {
      case e: Throwable if isBound => logger.error(s"the server is started, but not complete: ${e.getMessage}", e)
      case e: Throwable =>
        logger.error(s"the server could not be started: ${e.getMessage}", e)
        exit(1)
    }
  }
}
