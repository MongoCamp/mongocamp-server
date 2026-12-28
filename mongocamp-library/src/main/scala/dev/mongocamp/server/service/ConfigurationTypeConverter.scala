package dev.mongocamp.server.service

import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.model.MongoCampConfigurationExtensions._
import io.circe.parser.decode
import io.circe.Decoder
import scala.concurrent.duration._
import scala.util.Try
import sttp.model.StatusCode

/** The conversions between the text of the environment, the values of the code and the stored values. */
private[service] object ConfigurationTypeConverter {

  private val OptionTypes: Map[String, String] = Map(
    MongoCampConfiguration.confTypeStringOption   -> MongoCampConfiguration.confTypeString,
    MongoCampConfiguration.confTypeBooleanOption  -> MongoCampConfiguration.confTypeBoolean,
    MongoCampConfiguration.confTypeDoubleOption   -> MongoCampConfiguration.confTypeDouble,
    MongoCampConfiguration.confTypeLongOption     -> MongoCampConfiguration.confTypeLong,
    MongoCampConfiguration.confTypeDurationOption -> MongoCampConfiguration.confTypeDuration
  )

  /** The types that `convertStringToValue` knows. */
  val TextTypes: Set[String] = OptionTypes.keySet ++ Set(
    MongoCampConfiguration.confTypeStringList,
    MongoCampConfiguration.confTypeBooleanList,
    MongoCampConfiguration.confTypeDoubleList,
    MongoCampConfiguration.confTypeLongList,
    MongoCampConfiguration.confTypeDurationList,
    MongoCampConfiguration.confTypeString,
    MongoCampConfiguration.confTypeBoolean,
    MongoCampConfiguration.confTypeDouble,
    MongoCampConfiguration.confTypeLong,
    MongoCampConfiguration.confTypeDuration
  )

  private case class TypedValue(configType: String, value: Option[Any])

  def convertStringToValue(stringValue: String, configType: String, key: String): Any = {
    val text           = stringValue.trim
    def notConvertible = throw MongoCampException(s"the value of $key is not valid, it has to be a $configType", StatusCode.PreconditionFailed)
    def list[A: Decoder]: List[A] = decode[List[A]](text).getOrElse(
      throw MongoCampException(s"""the value of $key is not valid, it has to be a JSON list, for example ["a", "b"]""", StatusCode.PreconditionFailed)
    )
    def duration(value: String): Duration = Try(Duration(value)).getOrElse(notConvertible)

    configType match {
      case MongoCampConfiguration.confTypeStringList   => list[String]
      case MongoCampConfiguration.confTypeBooleanList  => list[Boolean]
      case MongoCampConfiguration.confTypeDoubleList   => list[Double]
      case MongoCampConfiguration.confTypeLongList     => list[Long]
      case MongoCampConfiguration.confTypeDurationList => list[String].map(duration)
      case MongoCampConfiguration.confTypeString       => stringValue
      case MongoCampConfiguration.confTypeBoolean      => text.toBooleanOption.getOrElse(notConvertible)
      case MongoCampConfiguration.confTypeDouble       => text.toDoubleOption.getOrElse(notConvertible)
      case MongoCampConfiguration.confTypeLong         => text.toLongOption.getOrElse(notConvertible)
      case MongoCampConfiguration.confTypeDuration     => duration(text)
      // the value of an optional setting is the one of the inner type, there is no Option in the text
      case optionType if OptionTypes.contains(optionType) => convertStringToValue(stringValue, OptionTypes(optionType), key)
    }
  }

  /** A duration is stored as its text: `15s` and `15 seconds` are the same. */
  def toStoredValue(value: Any, configType: String): Any = value match {
    case duration: Duration => duration.toString
    case text: String if configType.toLowerCase.contains(MongoCampConfiguration.confTypeDuration.toLowerCase) =>
      Try(Duration(text).toString).getOrElse(text)
    case list: List[_]     => list.map(toStoredValue(_, configType))
    case option: Option[_] => option.map(toStoredValue(_, configType))
    case other             => other
  }

  def convertToDbConfiguration(
    configKey: String,
    configType: String,
    value: Option[Any],
    comment: String,
    needsRestartForActivation: Boolean
  ): MongoCampConfiguration = {
    val typed = detectType(configType, value)

    def validatedConfiguration: MongoCampConfiguration = {
      val configurationValue = typed.value.getOrElse(None) match {
        case some: Some[_] => some.get
        case other         => other
      }
      val configuration =
        MongoCampConfiguration(key = configKey, value = configurationValue, configType = typed.configType, comment = s"$comment", needsRestartForActivation)
      if (configuration.validate) {
        configuration
      }
      else {
        throw MongoCampException(s"invalid configuration type $configType", StatusCode.PreconditionFailed)
      }
    }

    def invalidValue = throw MongoCampException(s"the value of $configKey is not valid, it has to be a $configType", StatusCode.PreconditionFailed)

    // a text that is no value of the type
    if (value.isDefined && typed.value.isEmpty) {
      invalidValue
    }
    else if (configType.equalsIgnoreCase(typed.configType) || isIntType(configType)) {
      validatedConfiguration
    }
    else if (mentions(configType, "Option")) {
      val configuration = asOption(validatedConfiguration)
      if (configuration.configType.equalsIgnoreCase(configType)) configuration else invalidValue
    }
    else if (mentions(configType, typed.configType)) {
      asOption(validatedConfiguration)
    }
    else {
      invalidValue
    }
  }

  private def mentions(configType: String, typeName: String): Boolean =
    configType.equalsIgnoreCase(typeName) || configType.toLowerCase.contains(typeName.toLowerCase)

  // there is no Int in the database, it is stored as Long
  private def isIntType(configType: String): Boolean = mentions(configType, "Int")

  private def isLongType(configType: String): Boolean = isIntType(configType) || mentions(configType, MongoCampConfiguration.confTypeLong)

  private def isDoubleType(configType: String): Boolean = mentions(configType, MongoCampConfiguration.confTypeDouble)

  private def isDurationType(configType: String): Boolean = mentions(configType, MongoCampConfiguration.confTypeDuration)

  private def withoutIntType(configType: String): String =
    if (configType.equalsIgnoreCase("Int")) {
      MongoCampConfiguration.confTypeLong
    }
    else if (configType.equalsIgnoreCase("List[Int]")) {
      MongoCampConfiguration.confTypeLongList
    }
    else {
      configType
    }

  /** The type of the value wins over the requested type, a text is converted to the requested type. */
  private def detectType(configType: String, value: Option[Any]): TypedValue = {
    val unchanged = TypedValue(withoutIntType(configType), value)
    value.fold(unchanged) {
      case list: List[_]      => listType(configType, list)
      case option: Option[_]  => optionType(configType, option)
      case text: String       => textType(configType, text)
      case _: Boolean         => unchanged.copy(configType = MongoCampConfiguration.confTypeBoolean)
      case _: Double          => unchanged.copy(configType = MongoCampConfiguration.confTypeDouble)
      case _: Long | _: Int   => unchanged.copy(configType = MongoCampConfiguration.confTypeLong)
      case duration: Duration => TypedValue(MongoCampConfiguration.confTypeDuration, Some(duration.toString))
      case _                  => unchanged
    }
  }

  private def listType(configType: String, list: List[?]): TypedValue = {
    def keep(detectedType: String) = TypedValue(detectedType, Some(list))

    list.headOption.fold(keep(MongoCampConfiguration.confTypeStringList)) {
      case _: String =>
        var typed = keep(MongoCampConfiguration.confTypeStringList)
        if (isLongType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeLongList, Some(list.map(_.toString.toLong)))
        if (isDoubleType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeDoubleList, Some(list.map(_.toString.toDouble)))
        if (isDurationType(configType))
          typed = TypedValue(
            MongoCampConfiguration.confTypeDurationList,
            Some(
              list.map(
                text => Duration(text.toString).toString
              )
            )
          )
        typed
      case _: Boolean       => keep(MongoCampConfiguration.confTypeBooleanList)
      case _: Double        => keep(MongoCampConfiguration.confTypeDoubleList)
      case _: Long | _: Int => keep(MongoCampConfiguration.confTypeLongList)
      case _: Duration      => TypedValue(MongoCampConfiguration.confTypeDurationList, Some(list.map(_.asInstanceOf[Duration].toString)))
    }
  }

  private def optionType(configType: String, option: Option[?]): TypedValue = {
    def keep(detectedType: String) = TypedValue(detectedType, Some(option))

    option.fold(keep(OptionTypes.keys.find(_.equalsIgnoreCase(configType)).getOrElse(MongoCampConfiguration.confTypeStringOption))) {
      case _: String =>
        var typed = keep(MongoCampConfiguration.confTypeStringOption)
        if (isLongType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeLongOption, Some(option.map(_.toString.toLong)))
        if (isDoubleType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeDoubleOption, Some(option.map(_.toString.toDouble)))
        typed
      case _: Boolean       => keep(MongoCampConfiguration.confTypeBooleanOption)
      case _: Double        => keep(MongoCampConfiguration.confTypeDoubleOption)
      case _: Long | _: Int => keep(MongoCampConfiguration.confTypeLongOption)
      case _: Duration      => TypedValue(MongoCampConfiguration.confTypeDurationOption, Some(option.map(_.asInstanceOf[Duration].toString)))
    }
  }

  private def textType(configType: String, text: String): TypedValue = {
    var typed = TypedValue(MongoCampConfiguration.confTypeString, Some(text))
    if (isLongType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeLong, text.toLongOption)
    if (isDoubleType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeDouble, text.toDoubleOption)
    if (isDurationType(configType)) typed = TypedValue(MongoCampConfiguration.confTypeDuration, Try(Duration(text)).toOption)
    typed
  }

  private def asOption(configuration: MongoCampConfiguration): MongoCampConfiguration =
    if (configuration.value.isInstanceOf[Option[?]]) {
      configuration
    }
    else {
      val optionType = if (mentions(configuration.configType, "Option")) configuration.configType else s"Option[${configuration.configType}]"
      configuration.copy(value = Option(configuration.value), configType = optionType)
    }

}
