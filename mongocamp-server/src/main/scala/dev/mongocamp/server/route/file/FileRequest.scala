package dev.mongocamp.server.route.file

import dev.mongocamp.server.model.FileInformation
import dev.mongocamp.server.ConnectionEnd
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import scala.util.Try

/** What a client wants of a file, RFC 9110: only if it has another version, or only a part. */
case class FileRequest(
  range: Option[String],
  ifRange: Option[String],
  ifNoneMatch: Option[String],
  isPatient: Boolean = false,
  connection: Option[ConnectionEnd] = None
) {

  def isKnown(entityTag: String): Boolean =
    ifNoneMatch.exists(
      _.split(',')
        .map(_.trim)
        .exists(
          tag => tag == "*" || tag.stripPrefix("W/") == entityTag
        )
    )

  /** None is the whole file, also for a range that this server does not support like several parts at once. */
  def part(length: Long, entityTag: String): Option[FileRequest.Part] =
    range
      .filter(
        _ => ifRange.forall(_.trim == entityTag)
      )
      .flatMap(FileRequest.parse(_, length))

}

object FileRequest {

  sealed trait Part
  case class Bytes(first: Long, last: Long) extends Part {
    def length: Long = last - first + 1
  }
  case object NotSatisfiable extends Part

  private val FromTo = """(?i)bytes=\s*(\d+)-(\d*)\s*""".r
  private val Suffix = """(?i)bytes=\s*-(\d+)\s*""".r

  private def parse(range: String, length: Long): Option[Part] = range match {
    case FromTo(first, last) =>
      val (from, to) = (toLong(first), if (last.isEmpty) Long.MaxValue else toLong(last))
      if (to < from) None
      else if (from >= length) Some(NotSatisfiable)
      else Some(Bytes(from, math.min(to, length - 1)))
    case Suffix(bytes) =>
      if (toLong(bytes) == 0 || length == 0) Some(NotSatisfiable)
      else Some(Bytes(math.max(0, length - toLong(bytes)), length - 1))
    case _ => None
  }

  // more digits than a Long has are behind the end of every file
  private def toLong(digits: String): Long = Try(digits.toLong).getOrElse(Long.MaxValue)

  /** The content of an id does not change over the API. The name is a header of the answer, with another one a client needs a new answer. */
  def entityTag(file: FileInformation): String = {
    val version = List(file._id.toHexString, file.length, file.uploadDate.getTime, file.filename).mkString("/")
    val hash    = MessageDigest.getInstance("SHA-256").digest(version.getBytes(StandardCharsets.UTF_8))
    s"\"${HexFormat.of().formatHex(hash, 0, 16)}\""
  }

}
