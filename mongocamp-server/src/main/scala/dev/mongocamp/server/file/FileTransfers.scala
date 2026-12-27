package dev.mongocamp.server.file

import com.typesafe.config.ConfigFactory
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.service.ConfigurationService
import dev.mongocamp.server.ConnectionEnd
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Success
import scala.util.Try

/** The budgets of this instance for uploads and downloads. A download is held in the heap, an upload mostly outside of it: in the buffers of the connection and
  * as data that is not on the disk yet.
  */
object FileTransfers extends LazyLogging {

  private val MB = 1024L * 1024

  // classes, compiled code, garbage collector and threads, see docker/start.sh
  private val BesidesTheHeap = 245 * MB
  private val SmallestBudget = 8 * MB

  // an upload that waits has filled the buffer of its connection, Linux takes twice the size of the setting
  private lazy val WaitingUpload: Long =
    Try(ConfigFactory.load().getBytes("pekko.http.server.socket-options.so-receive-buffer-size").longValue()).getOrElse(512L * 1024) * 2

  // measured with 100 clients: with 512 MB 20 MB for uploads are stable, 46 MB ended the container
  private[file] val LargestUpload   = 2 * MB
  private[file] val LargestDownload = 2 * MB

  @volatile private[server] var uploads: TransferBudget   = scala.compiletime.uninitialized
  @volatile private[server] var downloads: TransferBudget = scala.compiletime.uninitialized

  private lazy val initialized: Unit = {
    val heap    = Runtime.getRuntime.maxMemory()
    val limit   = containerLimit.filter(_ > heap)
    val waiting = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyFileTransferWaitingMax).toInt
    if (uploads == null) {
      val automatic = limit
        .map {
          l =>
            val rest = l - heap - BesidesTheHeap
            uploadMemory(rest, waiting)
        }
        .getOrElse(heap / 10)
      uploads = new TransferBudget(setting(DefaultConfigurations.ConfigKeyFileUploadMemoryMaxBytes).getOrElse(automatic), LargestUpload, waiting)
    }
    if (downloads == null) {
      downloads = new TransferBudget(setting(DefaultConfigurations.ConfigKeyFileDownloadMemoryMaxBytes).getOrElse(heap / 4), LargestDownload, waiting)
    }
    logger.info(s"memory for transfers of files: uploads ${uploads.total / MB} MB, downloads ${downloads.total / MB} MB, at most $waiting wait for each")
  }

  /** 0 is automatic. */
  private def setting(key: String): Option[Long] = Some(ConfigurationService.getConfigValue[Long](key)).filter(_ > 0)

  // cgroup v2 and v1. Without a limit the file contains `max` or a number above every real memory
  private def containerLimit: Option[Long] =
    List("/sys/fs/cgroup/memory.max", "/sys/fs/cgroup/memory/memory.limit_in_bytes").iterator
      .flatMap(
        file => Try(Files.readString(Path.of(file)).trim.toLong).toOption
      )
      .find(_ < (1L << 50))

  def init(): Unit = initialized

  def uploadState: TransferState = {
    init()
    uploads.state
  }

  def downloadState: TransferState = {
    init()
    downloads.state
  }

  /** For the uploads that run, the received data of the waiting ones needs memory too.
    *
    * @param rest
    *   of the container, besides the heap and what the server always needs
    */
  private[file] def uploadMemory(rest: Long, waiting: Int): Long = math.max(math.min(rest / 3, rest - waiting * WaitingUpload), SmallestBudget)

  /** Transfers that still wait must not delay the end of the server. */
  def close(): Unit = List(uploads, downloads).filter(_ != null).foreach(_.close())

  private def duration(key: String): FiniteDuration = ConfigurationService.getConfigValue[Duration](key) match {
    case finite: FiniteDuration => finite
    case _                      => 24.hours
  }

  /** How long `?wait=true` waits. Read once, the timeout of the connections is set to it at the start. */
  lazy val longestWait: FiniteDuration = duration(DefaultConfigurations.ConfigKeyFileTransferWaitMax)

  private[server] def maxWait(isPatient: Boolean): FiniteDuration =
    if (isPatient) longestWait else duration(DefaultConfigurations.ConfigKeyFileTransferWaitDefault).min(longestWait)

  private val lastWarning = new AtomicLong(0)

  private def reserve(budget: TransferBudget, bytes: Long, isPatient: Boolean): budget.Reservation = {
    val reservation = budget.reserve(bytes, maxWait(isPatient))
    reservation.granted.failed.foreach {
      _ =>
        val now  = System.currentTimeMillis()
        val last = lastWarning.get()
        if (now - last > 60000 && lastWarning.compareAndSet(last, now)) {
          logger.warn("a transfer of a file was refused, too many run at the same time. More memory for the server allows more of them")
        }
    }(using ExecutionContext.global)
    reservation
  }

  /** The part of the memory of one upload, from the start of its body until its file is stored. */
  class UploadSlot(length: Option[Long], isPatient: Boolean) {
    private var isEnded                                         = false
    private var reservation: Option[TransferBudget#Reservation] = None

    def start(): Future[Unit] = synchronized {
      if (isEnded) Future.failed(new IllegalStateException("the upload was ended"))
      else {
        init()
        val own = reserve(uploads, length.getOrElse(LargestUpload), isPatient)
        reservation = Some(own)
        own.granted
      }
    }

    def end(): Unit = synchronized {
      isEnded = true
      reservation.foreach(_.release())
    }
  }

  val UploadSlotKey: AttributeKey[UploadSlot] = AttributeKey[UploadSlot]("fileUploadSlot")

  // the storage is read in pieces, also for a few bytes of a file
  private val StoragePiece = 256L * 1024

  // an answer without its content (HEAD), then nobody ends the transfer
  @volatile private[server] var maxTimeToStart: FiniteDuration = 30.seconds

  /** Waits until there is memory for the download. The thread is a virtual one.
    *
    * @param fileLength
    *   of the whole file, the content can be a part of it
    */
  def download(content: FileContent, fileLength: Long, isPatient: Boolean, connection: Option[ConnectionEnd] = None): FileContent = {
    init()
    content.copy(source = waitFor(new Download(content.source, math.min(fileLength, content.length + StoragePiece), isPatient, connection)), readPart = None)
  }

  /** The same for an export, nobody knows its length. */
  def download(content: Source[ByteString, Any], isPatient: Boolean, connection: Option[ConnectionEnd]): Source[ByteString, Any] = {
    init()
    waitFor(new Download(content, LargestDownload, isPatient, connection))
  }

  private def waitFor(download: Download): Source[ByteString, Any] = {
    Await.result(download.granted, Duration.Inf)
    download.source
  }

  /** Gives its memory back at the end of the content or of the connection. */
  private class Download(content: Source[ByteString, Any], bytes: Long, isPatient: Boolean, connection: Option[ConnectionEnd]) {
    private var isStarted                               = false
    private var isExpired                               = false
    private var isEnded                                 = false
    private var expiry: Option[ScheduledFuture[?]]      = None
    private var reservation: TransferBudget#Reservation = reserve(downloads, bytes, isPatient)
    private val action = connection.map(
      _.add(
        () => end()
      )
    )

    val granted: Future[Unit] = reservation.granted

    granted.onComplete {
      case Success(_) => expireLater()
      case _          => end()
    }(using ExecutionContext.parasitic)

    private def expireLater(): Unit = synchronized {
      if (!isStarted && !isEnded) expiry = Some(TransferBudget.timer.schedule((() => expire()): Runnable, maxTimeToStart.toMillis, TimeUnit.MILLISECONDS))
    }

    // the timer holds the content: with thousands of small downloads in its time they would fill the heap
    private def stopExpiry(): Unit = {
      expiry.foreach(_.cancel(false))
      expiry = None
    }

    private def expire(): Unit = synchronized {
      if (!isStarted) {
        isExpired = true
        reservation.release()
      }
    }

    private def end(): Unit = {
      synchronized {
        isEnded = true
        stopExpiry()
        reservation.release()
      }
      action.foreach(
        a => connection.foreach(_.remove(a))
      )
    }

    private def start(): Future[Unit] = synchronized {
      isStarted = true
      stopExpiry()
      if (isEnded) Future.failed(new IllegalStateException("the connection was ended"))
      else {
        // the answer had to wait for another one of the same connection
        if (isExpired) reservation = reserve(downloads, bytes, isPatient)
        reservation.granted
      }
    }

    def source: Source[ByteString, Any] = Source
      .lazyFutureSource(
        () =>
          start().map(
            _ => content
          )(using ExecutionContext.parasitic)
      )
      .watchTermination()(
        (_, done) =>
          done.onComplete(
            _ => end()
          )(using ExecutionContext.parasitic)
      )
  }
}
