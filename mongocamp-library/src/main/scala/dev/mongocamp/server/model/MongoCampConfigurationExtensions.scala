package dev.mongocamp.server.model

import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfiguration._
import scala.concurrent.duration.Duration
import sttp.model.StatusCode

object MongoCampConfigurationExtensions {

  implicit class ExtendedMongoCampConfiguration(val mongoCampConfiguration: MongoCampConfiguration) extends AnyVal {
    def typedValue[A <: Any](): A = {

      val valueClass: Class[?] = {
        if (mongoCampConfiguration.configType.toLowerCase().contains(confTypeBoolean.toLowerCase())) {
          classOf[java.lang.Boolean]
        }
        else if (mongoCampConfiguration.configType.toLowerCase().contains(confTypeString.toLowerCase())) {
          classOf[String]
        }
        else if (mongoCampConfiguration.configType.toLowerCase().contains(confTypeDouble.toLowerCase())) {
          classOf[java.lang.Double]
        }
        else if (mongoCampConfiguration.configType.toLowerCase().contains(confTypeLong.toLowerCase())) {
          classOf[java.lang.Long]
        }
        else if (mongoCampConfiguration.configType.toLowerCase().contains(confTypeDuration.toLowerCase())) {
          Duration.getClass
        }
        else {
          throw MongoCampException(s"value class ${mongoCampConfiguration.configType} is not supported at this moment", StatusCode.NotImplemented)
        }
      }

      val resultClass: Class[?] =
        if (mongoCampConfiguration.configType.toLowerCase().startsWith("option")) {
          classOf[Option[valueClass.type]]
        }
        else if (mongoCampConfiguration.configType.toLowerCase().startsWith("list")) {
          classOf[::[valueClass.type]]
        }
        else {
          valueClass
        }

      val response = if (mongoCampConfiguration.value.isInstanceOf[Option[?]]) {
        val valueOption = mongoCampConfiguration.value.asInstanceOf[Option[A]]
        if (resultClass == classOf[Option[valueClass.type]]) {
          valueOption
        }
        else if (valueOption.isDefined) {
          valueOption.get
        }
        else {
          if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeBoolean)) false
          else if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeString)) ""
          else if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeDouble)) 0.0
          else if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeLong)) 0L
          else if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeDuration)) Duration.Inf
          else if (mongoCampConfiguration.configType.toLowerCase().startsWith("list")) List()
          else if (mongoCampConfiguration.configType.toLowerCase().startsWith("option")) None
          else throw MongoCampException("no value set in database", StatusCode.PreconditionFailed)
        }
      }
      else {
        if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeDuration)) {
          Duration(mongoCampConfiguration.value.toString)
        }
        else if (mongoCampConfiguration.configType.toLowerCase().startsWith("option") && mongoCampConfiguration.value != null) {
          // the database holds the value without the Option around it
          mongoCampConfiguration.value match {
            case text: String if mongoCampConfiguration.configType.equalsIgnoreCase(confTypeDurationOption) => Some(Duration(text))
            case number: Int if mongoCampConfiguration.configType.equalsIgnoreCase(confTypeLongOption)      => Some(number.toLong)
            case number: Number if mongoCampConfiguration.configType.equalsIgnoreCase(confTypeDoubleOption) => Some(number.doubleValue())
            case other if valueClass.isInstance(other)                                                      => Some(other)
            case _                                                                                          => None
          }
        }
        else if (
          mongoCampConfiguration.configType.equalsIgnoreCase(MongoCampConfiguration.confTypeDurationList) && mongoCampConfiguration.value
            .isInstanceOf[List[?]]
        ) {
          mongoCampConfiguration.value
            .asInstanceOf[List[String]]
            .map(
              s => Duration(s)
            )
        }
        else if (
          mongoCampConfiguration.configType.equalsIgnoreCase(MongoCampConfiguration.confTypeDurationOption) && mongoCampConfiguration.value
            .isInstanceOf[Option[?]]
        ) {
          mongoCampConfiguration.value
            .asInstanceOf[Option[String]]
            .map(
              s => Duration(s)
            )
        }
        else if (mongoCampConfiguration.configType.equalsIgnoreCase(confTypeLong) && mongoCampConfiguration.value.isInstanceOf[Int]) {
          mongoCampConfiguration.value.asInstanceOf[Int].toLong
        }
        else if (mongoCampConfiguration.value != null && mongoCampConfiguration.value.getClass.equals(resultClass)) {
          mongoCampConfiguration.value
        }
        else if (
          mongoCampConfiguration.configType.equalsIgnoreCase(MongoCampConfiguration.confTypeLongList) && mongoCampConfiguration.value.isInstanceOf[List[?]]
        ) {
          mongoCampConfiguration.value.asInstanceOf[List[Long]] // .map(s => s.toLong)
        }
        else if (
          mongoCampConfiguration.configType.equalsIgnoreCase(MongoCampConfiguration.confTypeLongOption) && mongoCampConfiguration.value
            .isInstanceOf[Option[?]]
        ) {
          mongoCampConfiguration.value.asInstanceOf[Option[Long]] // .map(s => s.toLong)
        }
        else {
          if (mongoCampConfiguration.configType.toLowerCase.contains("List".toLowerCase))
            List()
          else if (mongoCampConfiguration.configType.toLowerCase.contains("Option".toLowerCase))
            None
          else {
            throw MongoCampException(s"no value set in database for key ${this.mongoCampConfiguration.key}", StatusCode.PreconditionFailed)
          }
        }
      }
      response.asInstanceOf[A]
    }

    def validate: Boolean = {
      val internalConfigType = mongoCampConfiguration.configType.replace("List[", "").replace("]", "").replace("Option[", "").replace("]", "")
      val configTypeIsValid  = allowedConfTypes.map(_.toLowerCase).contains(internalConfigType.toLowerCase)
      val valueIsValid =
        try {
          typedValue[Any]()
          true
        }
        catch {
          case e: Exception =>
            false
        }
      configTypeIsValid && valueIsValid
    }

  }

}
