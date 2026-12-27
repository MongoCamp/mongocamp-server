package dev.mongocamp.server

import munit.FunSuite
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class ServerStartFailureSuite extends FunSuite {

  private def exitCodeOf(start: => Future[Unit], isBound: Boolean = false): Future[Option[Int]] = {
    @volatile var code: Option[Int] = None
    ServerStart
      .exitOnFailure(start, isBound, value => code = Some(value))
      .map(
        _ => code
      )
  }

  test("an error before the server listens ends the process") {
    for {
      thrown  <- exitCodeOf(throw new IllegalArgumentException("wrong setting"))
      failed  <- exitCodeOf(Future.failed(new java.net.BindException("port in use")))
      linkage <- exitCodeOf(throw new NoClassDefFoundError("library of a plugin"))
    } yield assertEquals((thrown, failed, linkage), (Some(1), Some(1), Some(1)))
  }

  test("a started server goes on, also if a callback after the start failed") {
    for {
      started  <- exitCodeOf(Future.unit)
      callback <- exitCodeOf(Future.failed(new IllegalStateException("plugin")), isBound = true)
    } yield assertEquals((started, callback), (None, None))
  }
}
