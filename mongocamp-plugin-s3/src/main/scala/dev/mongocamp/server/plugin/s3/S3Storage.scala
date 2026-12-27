package dev.mongocamp.server.plugin.s3

import better.files.File
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.service.ConfigurationService
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.apache.pekko.Done
import org.apache.pekko.NotUsed
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.core.ResponseInputStream
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectResponse
import software.amazon.awssdk.services.s3.model.ObjectIdentifier
import software.amazon.awssdk.services.s3.model.S3Exception
import software.amazon.awssdk.services.s3.S3Client
import sttp.model.StatusCode

/** The objects of one S3 bucket. */
class S3Storage(client: S3Client, val bucket: String) {

  import S3Storage._

  def checkAccess(): Unit = client.headBucket(_.bucket(bucket))

  def exists(key: String): Boolean =
    try {
      client.headObject(_.bucket(bucket).key(key))
      true
    }
    catch { case e: S3Exception if e.statusCode() == StatusCode.NotFound.code => false }

  /** The file is read from the disk while it is sent. */
  def put(key: String, file: File): Unit = {
    if (file.size > MaxObjectBytes) {
      throw MongoCampException("S3 takes at most 5 GiB for a file in one request", StatusCode.PayloadTooLarge)
    }
    client.putObject(request => request.bucket(bucket).key(key), RequestBody.fromFile(file.path))
  }

  def download(key: String, target: File): Unit = {
    val content = client.getObject(getRequest(key, None))
    try Files.copy(content, target.path, StandardCopyOption.REPLACE_EXISTING)
    finally content.close()
  }

  /** @param part
    *   the position of the first byte and the number of bytes
    */
  def read(key: String, part: Option[(Long, Long)] = None): Source[ByteString, NotUsed] =
    Source.unfoldResourceAsync[ByteString, Download](
      () => Future(new Download(client.getObject(getRequest(key, part)))),
      download => Future(download.next()),
      download =>
        Future {
          download.close()
          Done
        }
    )

  private def getRequest(key: String, part: Option[(Long, Long)]): GetObjectRequest = {
    val request = GetObjectRequest.builder().bucket(bucket).key(key)
    part.foreach {
      case (start, bytes) => request.range(s"bytes=$start-${start + bytes - 1}")
    }
    request.build()
  }

  def delete(key: String): Unit = client.deleteObject(_.bucket(bucket).key(key))

  def deleteAll(prefix: String): Unit =
    client.listObjectsV2Paginator(_.bucket(bucket).prefix(prefix)).asScala.foreach {
      page =>
        val objects = page
          .contents()
          .asScala
          .map(
            found => ObjectIdentifier.builder().key(found.key()).build()
          )
          .toList
        if (objects.nonEmpty) {
          val errors = client.deleteObjects(_.bucket(bucket).delete(_.objects(objects.asJava).quiet(true))).errors().asScala
          errors.headOption.foreach(
            error => throw new IllegalStateException(s"${errors.size} files are still in S3, the first one because of ${error.code()}: ${error.message()}")
          )
        }
    }

}

object S3Storage {

  /** The limit of S3 for an upload in one request. */
  val MaxObjectBytes: Long = 5L * 1024 * 1024 * 1024

  private val ChunkBytes = 64 * 1024

  /** The threads of Pekko for blocking calls are only 16 for all: if S3 answers slowly, they all wait for new downloads and nobody reads the running ones. */
  implicit private val virtualThreads: ExecutionContext =
    ExecutionContext.fromExecutor(Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("mongocamp-s3-", 0).factory()))

  /** The settings need a restart, so there is one client for all requests. */
  lazy val default: S3Storage = {
    val bucket = text(S3Plugin.ConfigKeyBucket)
      .getOrElse(throw MongoCampException(s"${S3Plugin.ConfigKeyBucket} is not set", StatusCode.InternalServerError))
    // a connection for every request: a pool would let slow downloads block the other ones
    val builder = S3Client
      .builder()
      .httpClient(UrlConnectionHttpClient.create())
      .region(Region.of(ConfigurationService.getConfigValue[String](S3Plugin.ConfigKeyRegion)))
      .forcePathStyle(ConfigurationService.getConfigValue[Boolean](S3Plugin.ConfigKeyPathStyle))
    text(S3Plugin.ConfigKeyEndpoint).foreach {
      endpoint =>
        builder
          .endpointOverride(URI.create(endpoint))
          // not every compatible service knows the newer checksums of AWS
          .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
          .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
    }
    new S3Storage(builder.build(), bucket)
  }

  private def text(key: String): Option[String] = Option(ConfigurationService.getConfigValue[String](key)).map(_.trim).filter(_.nonEmpty)

  private class Download(content: ResponseInputStream[GetObjectResponse]) {
    @volatile private var isComplete = false

    def next(): Option[ByteString] = {
      val bytes = content.readNBytes(ChunkBytes)
      isComplete = bytes.length < ChunkBytes
      Option.when(bytes.nonEmpty)(ByteString.fromArrayUnsafe(bytes))
    }

    // close would read the rest of the file if the client has gone
    def close(): Unit = if (isComplete) content.close() else content.abort()
  }

}
