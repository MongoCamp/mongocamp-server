package dev.mongocamp.server

import com.typesafe.scalalogging.LazyLogging
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.control.NonFatal

/** Without the server the other threads (jobs, event system) would keep a process alive that does not answer, so it ends and can be started again. */
private[server] object ServerStart extends LazyLogging {

  def exitOnFailure(start: => Future[Unit], isBound: => Boolean, exit: Int => Unit)(implicit ex: ExecutionContext): Future[Unit] = {
    val started =
      try start
      catch { case NonFatal(e) => Future.failed(e) }
    started.recover {
      case NonFatal(e) if isBound => logger.error(s"the server is started, but not complete: ${e.getMessage}", e)
      case NonFatal(e) =>
        logger.error(s"the server could not be started: ${e.getMessage}", e)
        exit(1)
    }
  }
}
