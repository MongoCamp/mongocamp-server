package dev.mongocamp.server.interceptor

import com.github.blemale.scaffeine.Scaffeine
import dev.mongocamp.server.auth.AuthHolder
import dev.mongocamp.server.auth.ClientAddress
import dev.mongocamp.server.auth.SecretHash
import dev.mongocamp.server.auth.TokenCache
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.event.http.HttpRequestCompletedEvent
import dev.mongocamp.server.event.http.HttpRequestStartEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.service.FileLinkService
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import org.joda.time.DateTime
import scala.concurrent.duration.DurationInt
import scala.util.Try
import sttp.model.HeaderNames
import sttp.model.Uri
import sttp.tapir.server.metrics.EndpointMetric
import sttp.tapir.server.metrics.Metric
import sttp.tapir.server.metrics.MetricLabels

object RequestLogging {

  private val LoggedParameters = Set("page", "rowsPerPage", "count")

  private val SignedLink = s"(${FileLinkService.Path}/)[^/?#]+/?".r

  /** The address without the values of the query: a filter contains data of the documents. Whoever has the token of a file link can download the file. */
  private[server] def withoutValues(uri: Uri): String = {
    val withoutQuery = uri.copy(querySegments = uri.querySegments.map {
      case Uri.QuerySegment.KeyValue(key, value, _, _) if !LoggedParameters.contains(key) && value.nonEmpty => Uri.QuerySegment.KeyValue(key, "***")
      case segment: Uri.QuerySegment.KeyValue                                                               => segment
      case _                                                                                                => Uri.QuerySegment.Value("***")
    })
    SignedLink.replaceAllIn(withoutQuery.toString, found => s"${found.group(1)}***")
  }

  // only a name for the log, the request itself always checks the key in the database
  private val apiKeyUsers = Scaffeine().expireAfterWrite(1.minute).maximumSize(10000).build[String, String]()

  private def apiKeyUser(apiKey: String): Option[String] = {
    val hash = SecretHash.sha256(apiKey)
    apiKeyUsers.getIfPresent(hash).orElse {
      val user = AuthHolder.handler.findUserByApiKeyOption(apiKey).map(_.userId)
      user.foreach(apiKeyUsers.put(hash, _))
      user
    }
  }

  /** `basic:name`, the name is what the client sent: only a route with a login checks the password, and its status is 401 then. */
  private[interceptor] def basicUser(header: String): Option[String] =
    if (!header.regionMatches(true, 0, "Basic ", 0, 6)) None
    else
      Try(new String(Base64.getDecoder.decode(header.substring(6).trim), UTF_8)).toOption
        .filter(_.contains(":"))
        .map(_.takeWhile(_ != ':').filterNot(_.isControl).take(200))
        .filter(_.nonEmpty)
        .map("basic:" + _)

  def responsesDuration[F[_]](labels: MetricLabels = MetricLabels.Default): Metric[F, _] =
    Metric[F, Unit](
      RequestLogging,
      onRequest = {
        (request, histogram, m) =>
          m.unit {
            val requestId     = RequestFunctions.getRequestIdOption(request).getOrElse(request.hashCode().toString)
            val requestStart  = new DateTime()
            val remoteAddress = ClientAddress.of(request)

            val user: String = request
              .header(HeaderNames.Authorization)
              .map(
                auth => {
                  if (auth.startsWith("Bearer ")) {
                    val token = auth.split(" ").last
                    TokenCache.validateToken(token).map(_.userId).getOrElse("INVALID_TOKEN")
                  }
                  else {
                    basicUser(auth)
                      .filter(
                        _ => ConfigurationService.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyAuthBasic)
                      )
                      .getOrElse("INVALID_AUTH")
                  }
                }
              )
              .getOrElse(
                request
                  .header("X-AUTH-APIKEY")
                  .map(
                    key => apiKeyUser(key).getOrElse("INVALID_APIKEY")
                  )
                  .getOrElse("")
              )

            EndpointMetric()
              .onResponseBody {
                (endpoint, response) =>
                  m.eval {
                    val headOfTags     = endpoint.info.tags.headOption.getOrElse("NOT_SET")
                    val controllerName = headOfTags.replace("/", "").split(' ').map(_.capitalize).mkString("")
                    val methodName     = endpoint.info.name.getOrElse(headOfTags)
                    val requestCompletedEvent = HttpRequestCompletedEvent(
                      requestId,
                      request.method.method,
                      methodName,
                      withoutValues(request.uri),
                      remoteAddress,
                      user,
                      new org.joda.time.Duration(requestStart, new DateTime()),
                      response.code.code,
                      controllerName,
                      methodName,
                      endpoint.info.description.getOrElse("NOT_SET")
                    )
                    EventSystem.publish(requestCompletedEvent)
                    histogram
                  }
              }
              .onException {
                (endpoint, exception) =>
                  m.eval {

                    val statusCode: Int = exception match {
                      case e: MongoCampException =>
                        e.statusCode.code
                      case _ =>
                        500
                    }

                    val headOfTags     = endpoint.info.tags.headOption.getOrElse("NOT_SET")
                    val controllerName = headOfTags.replace("/", "").split(' ').map(_.capitalize).mkString("")
                    val methodName     = endpoint.info.name.getOrElse(headOfTags)
                    val requestCompletedEvent = HttpRequestCompletedEvent(
                      requestId,
                      request.method.method,
                      methodName,
                      withoutValues(request.uri),
                      remoteAddress,
                      user,
                      new org.joda.time.Duration(requestStart, new DateTime()),
                      statusCode,
                      controllerName,
                      methodName,
                      endpoint.info.description.getOrElse("NOT_SET")
                    )
                    EventSystem.publish(requestCompletedEvent)
                    histogram
                  }
              }
              .onEndpointRequest(
                (endpoint) =>
                  m.eval {
                    val headOfTags     = endpoint.info.tags.headOption.getOrElse("NOT_SET")
                    val controllerName = headOfTags.replace("/", "").split(' ').map(_.capitalize).mkString("")
                    val methodName     = endpoint.info.name.getOrElse(headOfTags)

                    val requestStartEvent =
                      HttpRequestStartEvent(
                        requestId,
                        request.method.method,
                        methodName,
                        withoutValues(request.uri),
                        remoteAddress,
                        user,
                        controllerName,
                        methodName,
                        endpoint.info.description.getOrElse("NOT_SET")
                      )

                    EventSystem.publish(requestStartEvent)
                    endpoint
                  }
              )

          }
      }
    )

}
