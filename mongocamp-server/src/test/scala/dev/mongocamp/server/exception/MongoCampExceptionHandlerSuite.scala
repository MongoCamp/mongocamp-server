package dev.mongocamp.server.exception

import scala.concurrent.duration.DurationInt
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import sttp.monad.FutureMonad
import sttp.monad.MonadError
import sttp.tapir.server.interceptor.exception.ExceptionContext

class MongoCampExceptionHandlerSuite extends munit.FunSuite {

  private given MonadError[Future] = new FutureMonad()

  private def answer(e: Exception): String =
    Await.result(new MongoCampExceptionHandler().apply(ExceptionContext(e, sttp.tapir.endpoint, null)), 5.seconds).map(_.value.toString).getOrElse("")

  test("the client does not see the text of an unexpected error") {
    val text = answer(new java.nio.file.NoSuchFileException("/opt/mongocamp/plugins/secret.jar"))
    assert(!text.contains("/opt"), text)
    assert(text.contains("internal server error"), text)
  }

  test("the text of an own error and of a database error stays") {
    assert(answer(MongoCampException.badRequestException("the name is missing")).contains("the name is missing"))
    assert(answer(new com.mongodb.MongoException(2, "unknown operator")).contains("unknown operator"))
  }
}
