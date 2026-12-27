package dev.mongocamp.server.file

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.ConnectionEnd
import dev.mongocamp.server.RequestAttributes
import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.model.HttpRequest
import org.apache.pekko.http.scaladsl.model.HttpResponse
import org.apache.pekko.http.scaladsl.server.RequestContext
import org.apache.pekko.stream.scaladsl.Flow
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import sttp.tapir.extractFromRequest
import sttp.tapir.model.ServerRequest
import sttp.tapir.EndpointInput

/** The memory for JSON that is in the heap as a whole: the bodies of requests and the pages of answers. Small ones do not count, a large one waits if there is
  * no place.
  *
  * A body takes two places one after the other: its bytes while they are received, which can take long, then its objects. The objects of bodies and pages share
  * one budget. A request never holds a place in it while it waits for another one there, so two requests cannot wait for each other.
  */
object RequestMemory {

  /** Below this nothing is counted. */
  private[server] val Threshold = 256L * 1024

  // the JSON or BSON, its values as objects and the converted ones are in the heap at the same time
  // the parts of a body are joined to one text
  private val ReceivedFactor     = 2L
  private[server] val BodyFactor = 20L
  private[server] val PageFactor = 12L

  private val AnswerPart = 128 * 1024

  // a body without a length, the limit of the HTTP server
  private val LargestBody = 8L * 1024 * 1024

  @volatile private[server] var bodies: TransferBudget  = scala.compiletime.uninitialized
  @volatile private[server] var objects: TransferBudget = scala.compiletime.uninitialized

  private lazy val heap = Runtime.getRuntime.maxMemory()

  private lazy val initialized: Unit = {
    val setting = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyRequestMemoryMaxBytes)
    val total   = if (setting > 0) setting else heap / 2
    val waiting = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyFileTransferWaitingMax).toInt
    if (bodies == null) bodies = budget(total / 4, waiting)
    if (objects == null) objects = budget(total, waiting)
  }

  private[server] def budget(total: Long, waiting: Int): TransferBudget = new TransferBudget(
    total,
    total,
    waiting,
    () => TransferBudget.busy("too many large requests at the same time, try again later or with smaller pages", ErrorCodes.tooManyLargeRequests),
    aloneIfTooLarge = true
  )

  def init(): Unit = initialized

  def bodyState: TransferState = {
    init()
    bodies.state
  }

  def objectState: TransferState = {
    init()
    objects.state
  }

  def close(): Unit = List(bodies, objects).filter(_ != null).foreach(_.close())

  /** The most bytes of BSON of one page. */
  def maxPageBytes: Long = {
    val setting = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyPagingMaxBytes)
    if (setting > 0) setting else heap / (2 * PageFactor)
  }

  def checkPage(bytes: Long): Unit = if (bytes > maxPageBytes) throw pageTooLarge

  private[server] def pageTooLarge: MongoCampException =
    MongoCampException.badRequestException(
      s"the page has more than $maxPageBytes bytes (PAGING_MAX_BYTES), use a smaller rowsPerPage, a projection or the export"
    )

  private val Key: AttributeKey[RequestMemory] = AttributeKey[RequestMemory]("requestMemory")

  /** The memory of the request for an endpoint with large answers. It is not a part of the documentation. */
  val input: EndpointInput[RequestMemory] = extractFromRequest(of)

  private def of(request: ServerRequest): RequestMemory = request.underlying match {
    case context: RequestContext => RequestAttributes.get(context.request, Key).getOrElse(unlimited)
    case _                       => unlimited
  }

  def of(request: HttpRequest): RequestMemory =
    new RequestMemory(
      ConnectionEnd.of(request),
      request.uri.rawQueryString.exists(_.contains("wait=")) && request.uri.query().get("wait").exists(_.equalsIgnoreCase("true"))
    )

  /** Without a request, for the lists of the server itself: only the limit of the size counts. */
  def unlimited: RequestMemory = new RequestMemory(None, false) {
    override def reserveAnswer(bytes: Long): Future[Unit] = Future.unit
  }
}

class RequestMemory(connection: Option[ConnectionEnd], isPatient: Boolean) {
  import RequestMemory._

  private var isEnded                                      = false
  private var received: Option[TransferBudget#Reservation] = None
  private var body: Option[TransferBudget#Reservation]     = None
  private var answer: Option[TransferBudget#Reservation]   = None
  private var action: Option[ConnectionEnd.Action]         = None

  private def reserve(budget: TransferBudget, bytes: Long): TransferBudget#Reservation = {
    if (isEnded) throw new IllegalStateException("the request was ended")
    if (action.isEmpty)
      action = connection.map(
        _.add(
          () => end()
        )
      )
    budget.reserve(bytes, FileTransfers.maxWait(isPatient))
  }

  /** How long the answer can wait for its memory. */
  def longestWait: FiniteDuration = FileTransfers.maxWait(isPatient)

  private def receiveBody(bytes: Long): Future[Unit] = synchronized {
    init()
    val reservation = reserve(bodies, bytes * ReceivedFactor)
    received = Some(reservation)
    reservation.granted
  }

  private def reserveBody(bytes: Long): Future[Unit] = synchronized {
    init()
    val reservation = reserve(objects, bytes * BodyFactor)
    body = Some(reservation)
    reservation.granted
  }

  /** Waits for the memory of a page, the first time. A page that gets larger than expected takes more at once.
    *
    * @param bytes
    *   of the BSON
    */
  def reserveAnswer(bytes: Long): Future[Unit] = synchronized {
    answer match {
      case Some(reservation) =>
        reservation.resize(bytes * PageFactor)
        reservation.granted
      case None =>
        init()
        // the body was a filter or a pipeline, it is converted
        body.foreach(_.release())
        body = None
        val reservation = reserve(objects, bytes * PageFactor)
        answer = Some(reservation)
        reservation.granted
    }
  }

  /** The body is read after the login, so who has no rights takes no place. */
  private[server] def prepare(request: HttpRequest): HttpRequest = {
    val prepared = request.entity match {
      case entity if entity.contentType.mediaType.isMultipart => request
      case strict: HttpEntity.Strict if strict.contentLength > Threshold =>
        request.withEntity(HttpEntity.Default(strict.contentType, strict.contentLength, strict.dataBytes.via(atStart(strict.contentLength))))
      case strict: HttpEntity.Strict => request
      case default: HttpEntity.Default if default.contentLength > Threshold =>
        request.withEntity(default.copy(data = default.data.via(atStart(default.contentLength))))
      case default: HttpEntity.Default => request
      case other                       => request.withEntity(other.transformDataBytes(whenLarge))
    }
    prepared.addAttribute(Key, this)
  }

  private def atStart(bytes: Long): Flow[ByteString, ByteString, Any] =
    Flow.lazyFutureFlow(
      () =>
        receiveBody(bytes).map(
          _ =>
            Flow[ByteString].concatLazy(
              atEnd(
                () => bytes
              )
            )
        )(using ExecutionContext.parasitic)
    )

  // the reader of the body starts with the conversion when the body ends
  private def atEnd(bytes: () => Long): Source[ByteString, Any] =
    Source.lazyFutureSource(
      () =>
        (if (bytes() > Threshold) reserveBody(bytes()) else Future.unit).map(
          _ => Source.empty[ByteString]
        )(using ExecutionContext.parasitic)
    )

  // the length is unknown: most of these bodies are small, so they do not wait before they are large
  private def whenLarge: Flow[ByteString, ByteString, Any] = Flow.lazyFlow {
    () =>
      var length = 0L
      Flow[ByteString]
        .mapAsync(1) {
          part =>
            val before = length
            length += part.length
            if (before <= Threshold && length > Threshold)
              receiveBody(LargestBody).map(
                _ => part
              )(using ExecutionContext.parasitic)
            else Future.successful(part)
        }
        .concatLazy(
          atEnd(
            () => length
          )
        )
  }

  /** The body is not needed anymore. A large answer keeps the memory of its bytes until the client has received them. */
  private[server] def answered(response: HttpResponse): HttpResponse = synchronized {
    received.foreach(_.release())
    body.foreach(_.release())
    body = None
    (answer, response.entity) match {
      case (Some(reservation), strict: HttpEntity.Strict) if strict.data.nonEmpty =>
        reservation.resize(strict.contentLength)
        // in parts, a whole one would be gone from here before the client has received anything
        val data = Source
          .fromIterator(
            () => strict.data.grouped(AnswerPart)
          )
          .watchTermination()(
            (_, done) =>
              done.onComplete(
                _ => end()
              )(using ExecutionContext.parasitic)
          )
        response.withEntity(HttpEntity.Default(strict.contentType, strict.contentLength, data))
      case _ =>
        end()
        response
    }
  }

  private[server] def end(): Unit = {
    val done = synchronized {
      isEnded = true
      received.foreach(_.release())
      body.foreach(_.release())
      answer.foreach(_.release())
      val a = action
      action = None
      a
    }
    done.foreach(
      a => connection.foreach(_.remove(a))
    )
  }
}
