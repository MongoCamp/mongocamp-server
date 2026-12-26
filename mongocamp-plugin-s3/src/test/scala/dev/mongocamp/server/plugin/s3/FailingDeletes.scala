package dev.mongocamp.server.plugin.s3

import software.amazon.awssdk.core.interceptor.Context
import software.amazon.awssdk.core.interceptor.ExecutionAttributes
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest

/** Lets S3 fail when something is deleted. The AWS SDK finds the class over the file `execution.interceptors` and uses it for every client. */
class FailingDeletes extends ExecutionInterceptor {
  override def beforeExecution(context: Context.BeforeExecution, attributes: ExecutionAttributes): Unit =
    context.request() match {
      case _: DeleteObjectRequest | _: DeleteObjectsRequest if FailingDeletes.active => throw new IllegalStateException("S3 does not answer")
      case _                                                                         =>
    }
}

object FailingDeletes {
  @volatile private var active = false

  def during[A](body: => A): A = {
    active = true
    try body
    finally active = false
  }
}
