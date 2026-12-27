package dev.mongocamp.server.service

import dev.mongocamp.server.ActorHandler
import scala.concurrent.duration.Duration
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

/** Reads that belong to one request and do not depend on each other. */
object ParallelReads {

  /** One request must not take all connections to the database. */
  val Limit = 8

  /** The answers have the order of the elements. The thread of the request waits, the time limit is the one of the reads. */
  def map[A, B](elements: List[A])(read: A => B): List[B] = {
    implicit val context: ExecutionContext = ActorHandler.requestExecutionContext
    elements
      .grouped(Limit)
      .flatMap(
        group =>
          Await.result(
            Future.traverse(group)(
              element => Future(read(element))
            ),
            Duration.Inf
          )
      )
      .toList
  }

}
