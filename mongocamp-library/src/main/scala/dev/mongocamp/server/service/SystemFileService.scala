package dev.mongocamp.server.service
import better.files.Resource
import dev.mongocamp.server.converter.CirceSchema
import io.circe.parser.decode

object SystemFileService extends CirceSchema {

  def readJsonList(fileName: String): List[Map[String, Any]] = {
    val fileContent = Resource.asString(fileName).getOrElse("[]")
    val decoded     = decode[List[Map[String, Any]]](fileContent)
    decoded.getOrElse(List())
  }

}
