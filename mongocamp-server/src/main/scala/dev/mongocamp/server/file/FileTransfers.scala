package dev.mongocamp.server.file

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.plugin.FileContent
import dev.mongocamp.server.service.ConfigurationService
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit
import org.apache.pekko.http.scaladsl.model.AttributeKey
import org.apache.pekko.stream.scaladsl.Source
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.util.Try

/** The budgets of this instance for uploads and downloads. A download is held in the heap, an upload mostly outside of it: in the buffers of the connection and
  * as data that is not on the disk yet.
  */
object FileTransfers extends LazyLogging {

  private val MB = 1024L * 1024

  // classes, compiled code, garbage collector and threads, see docker/start.sh
  private val BesidesTheHeap = 245 * MB
  private val SmallestBudget = 8 * MB

  // measured with 100 clients: with 512 MB 20 MB for uploads are stable, 46 MB ended the container
  private[file] val LargestUpload   = 2 * MB
  private[file] val LargestDownload = 2 * MB

  @volatile private[server] var uploads: TransferBudget   = _
  @volatile private[server] var downloads: TransferBudget = _

  private lazy val initialized: Unit = {
    val heap       = Runtime.getRuntime.maxMemory()
    val limit      = containerLimit.filter(_ > heap)
    val waiting    = ConfigurationService.getConfigValue[Long](DefaultConfigurations.ConfigKeyFileTransferWaitingMax).toInt
    if (uploads == null) {
      val automatic = limit.map(l => math.max((l - heap - BesidesTheHeap) / 3, SmallestBudget)).getOrElse(heap / 10)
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
      .flatMap(file => Try(Files.readString(Path.of(file)).trim.toLong).toOption)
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

  /** Transfers that still wait must not delay the end of the server. */
  def close(): Unit = List(uploads, downloads).filter(_ != null).foreach(_.close())

  private def duration(key: String): FiniteDuration = ConfigurationService.getConfigValue[Duration](key) match {
    case finite: FiniteDuration => finite
    case _                      => 24.hours
  }

  /** How long `?wait=true` waits. */
  def longestWait: FiniteDuration = duration(DefaultConfigurations.ConfigKeyFileTransferWaitMax)

  private def maxWait(isPatient: Boolean): FiniteDuration =
    if (isPatient) longestWait else duration(DefaultConfigurations.ConfigKeyFileTransferWaitDefault).min(longestWait)

  private val lastWarning = new AtomicLong(0)

  private def reserve(budget: TransferBudget, bytes: Long, isPatient: Boolean): budget.Reservation = {
    val reservation = budget.reserve(bytes, maxWait(isPatient))
    reservation.granted.failed.foreach { _ =>
      val now  = System.currentTimeMillis()
      val last = lastWarning.get()
      if (now - last > 60000 && lastWarning.compareAndSet(last, now)) {
        logger.warn("a transfer of a file was refused, too many run at the same time. More memory for the server allows more of them")
      }
    }(ExecutionContext.global)
    reservation
  }

  /** The part of the memory of one upload, from the start of its body until its file is stored. */
  class UploadSlot(length: Option[Long], isPatient: Boolean) {
    private var isEnded                                      = false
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

  // the client can be gone before the content is sent, then nobody ends the transfer
  private val MaxTimeToStart = 30.seconds

  /** Waits until there is memory for the download. The thread is a virtual one. */
  def download(content: FileContent, isPatient: Boolean): FileContent = {
    init()
    val reservation = reserve(downloads, content.length, isPatient)
    Await.result(reservation.granted, Duration.Inf)
    val isStarted = new AtomicBoolean(false)
    TransferBudget.timer.schedule((() => if (!isStarted.get()) reservation.release()): Runnable, MaxTimeToStart.toMillis, TimeUnit.MILLISECONDS)
    val source = Source
      .lazySource(
        () => {
          isStarted.set(true)
          content.source
        }
      )
      .watchTermination()((_, done) => done.onComplete(_ => reservation.release())(ExecutionContext.parasitic))
    content.copy(source = source, readPart = None)
  }
}
