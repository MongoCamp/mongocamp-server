package dev.mongocamp.server.service

import dev.mongocamp.server.ActorHandler
import scala.collection.mutable.ListBuffer

class RequestThreadSuite extends munit.FunSuite {

  test("the server ends without memory, but not for an overflow of the stack of a request") {
    val codes = ListBuffer[Int]()
    ActorHandler.onFatalError(new StackOverflowError(), codes += _)
    ActorHandler.onFatalError(new LinkageError(), codes += _)
    assertEquals(codes.toList, List())
    ActorHandler.onFatalError(new OutOfMemoryError(), codes += _)
    assertEquals(codes.toList, List(3))
  }
}
