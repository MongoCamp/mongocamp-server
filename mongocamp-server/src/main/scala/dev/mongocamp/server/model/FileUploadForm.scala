package dev.mongocamp.server.model

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import scala.collection.immutable.ListMap
import sttp.model.Part
import sttp.tapir.Codec
import sttp.tapir.CodecFormat.OctetStream
import sttp.tapir.CodecFormat.TextPlain
import sttp.tapir.DecodeResult
import sttp.tapir.FileRange
import sttp.tapir.MultipartCodec
import sttp.tapir.PartCodec
import sttp.tapir.RawBodyType
import sttp.tapir.Schema

case class FileUploadForm(file: Part[File], metaData: String)

object FileUploadForm {

  // the greatest document of the database
  val MaxMetaDataBytes: Int = 16 * 1024 * 1024

  private val fileCodec: Codec[List[Part[FileRange]], Part[File], OctetStream] = Codec.listHead(using Codec.part(using Codec.file))

  // a part that is read as text is in the memory, up to the size limit of an upload. The metadata are written to the disk too and only read if they are small
  private val metaDataCodec: Codec[List[Part[FileRange]], String, TextPlain] = Codec
    .listHead(using Codec.part(using Codec.id[FileRange, TextPlain](TextPlain(), Schema.schemaForFileRange)))
    .mapDecode(
      (part: Part[FileRange]) =>
        if (part.body.file.length() > MaxMetaDataBytes) {
          DecodeResult.Error("", new IllegalArgumentException(s"the metaData have more than $MaxMetaDataBytes bytes"))
        }
        else {
          DecodeResult.Value(Files.readString(part.body.file.toPath, StandardCharsets.UTF_8))
        }
    )(
      text => Part("metaData", FileRange(Files.writeString(Files.createTempFile("metaData", ".json"), text).toFile))
    )

  /** Not derived: tapir would read the metadata as text. */
  val codec: MultipartCodec[FileUploadForm] = Codec
    .multipart(ListMap("file" -> PartCodec(RawBodyType.FileBody, fileCodec), "metaData" -> PartCodec(RawBodyType.FileBody, metaDataCodec)), None)
    .map(
      (parts: ListMap[String, ?]) => FileUploadForm(parts("file").asInstanceOf[Part[File]], parts("metaData").asInstanceOf[String])
    )(
      form => ListMap("file" -> form.file, "metaData" -> form.metaData)
    )
    .schema(Schema.derived[FileUploadForm])

}
