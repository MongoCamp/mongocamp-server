package dev.mongocamp.server.service

import dev.mongocamp.server.auth.LoginLimit
import dev.mongocamp.server.auth.LoginLimiter
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfiguration
import scala.concurrent.duration.Duration
import scala.util.Try

/** The values of configurations as clients see and send them. */
object ConfigurationValueService {

  val Mask = "********"

  /** The values that the API does not give away. The last ones can contain credentials (passwords of users, headers, urls with a login). */
  private val SecretKeys = Set(
    DefaultConfigurations.ConfigKeyAuthSecret,
    DefaultConfigurations.ConfigKeyConnectionPassword,
    DefaultConfigurations.ConfigKeyConnectionUri,
    DefaultConfigurations.ConfigKeyAuthUsers,
    DefaultConfigurations.ConfigKeyAuthAdminPassword,
    DefaultConfigurations.ConfigKeyHttpClientHeaders,
    DefaultConfigurations.ConfigKeyPluginsMavenRepositories,
    DefaultConfigurations.ConfigKeyPluginsUrls
  )

  def masked(key: String, value: Any): Any = value match {
    case null | None | Some(null) | "" => value
    case values: Iterable[_] if values.isEmpty => value
    case _                             => if (SecretKeys.contains(key)) Mask else value
  }

  def masked(configuration: MongoCampConfiguration): MongoCampConfiguration =
    configuration.copy(value = masked(configuration.key, configuration.value))

  /** The value to store for an update, 400 if it does not fit the type. A text is accepted for a number and a boolean (`"32"`, `"true"`), like in the env. */
  def valueForUpdate(configuration: MongoCampConfiguration, value: Any): Any = {
    val configType = configuration.configType
    val isMasked = value match {
      case values: Iterable[_] => values.exists(_ == Mask)
      case other               => other == Mask
    }
    if (SecretKeys.contains(configuration.key) && isMasked) {
      throw MongoCampException.badRequestException(s"the masked value of ${configuration.key} cannot be stored")
    }
    def invalid = throw MongoCampException.badRequestException(s"invalid value for configuration ${configuration.key} of type $configType")
    if (LoginLimitKeys.contains(configuration.key) && !isLoginLimit(value)) invalid
    if (configuration.key == DefaultConfigurations.ConfigKeyRateLimitStore && !Set[Any](LoginLimiter.StoreMemory, LoginLimiter.StoreMongo).contains(value)) {
      invalid
    }
    if (PeriodKeys.contains(configuration.key) && !isPeriod(value)) invalid
    if (!ProtectiveSettings.isValid(configuration.key, value)) invalid
    if (configuration.key == DefaultConfigurations.ConfigKeyFilterTimeZone && !isTimeZone(value)) invalid
    configType match {
      case s"List[$elementType]" =>
        value match {
          case list: Iterable[_] if !list.isInstanceOf[Map[_, _]] => list.toList.map(convert(elementType, _).getOrElse(invalid))
          case _                                                  => invalid
        }
      case s"Option[$elementType]" =>
        value match {
          case null | None => None
          case Some(inner) => convert(elementType, inner).getOrElse(invalid)
          case inner       => convert(elementType, inner).getOrElse(invalid)
        }
      case _ =>
        convert(configType, value).getOrElse(invalid) match {
          case count: Long if configuration.key == DefaultConfigurations.ConfigKeyRateLimitTrustedProxyCount && (count < 0 || count > 100)    => invalid
          case count: Long if configuration.key == DefaultConfigurations.ConfigKeyAuthTokensMaxPerUser && (count < 0 || count > Int.MaxValue) => invalid
          case count: Long if configuration.key == DefaultConfigurations.ConfigKeyPagingMaxRows && (count < 1 || count > Int.MaxValue)        => invalid
          // the limits of a number are checked with the converted value, the client can send a text
          case converted if !ProtectiveSettings.isValid(configuration.key, converted) => invalid
          case converted                                                                                                                      => converted
        }
    }
  }

  private lazy val LoginLimitKeys = Set(
    DefaultConfigurations.ConfigKeyRateLimitLogin,
    DefaultConfigurations.ConfigKeyRateLimitLoginAddress,
    DefaultConfigurations.ConfigKeyRateLimitLoginUser
  )

  private lazy val PeriodKeys = Set(
    DefaultConfigurations.ConfigKeyAuthSessionMaxDuration,
    DefaultConfigurations.ConfigKeyAuthRevalidateDuration,
    DefaultConfigurations.ConfigKeyQueryMaxTime,
    DefaultConfigurations.ConfigKeyExportMaxTime
  )

  // an empty text switches the limit off
  private def isLoginLimit(value: Any): Boolean = value match {
    case text: String => text.isBlank || LoginLimit.parse(text).isDefined
    case _            => false
  }

  private def isPeriod(value: Any): Boolean = value match {
    case text: String =>
      Try(Duration(text)).toOption.exists(
        duration => duration.isFinite && duration.toMillis >= 0
      )
    case _ => false
  }

  private def isTimeZone(value: Any): Boolean = value match {
    case text: String => FilterTimeZone.parse(text).isDefined
    case _            => false
  }

  private def convert(elementType: String, value: Any): Option[Any] = (elementType, value) match {
    case (MongoCampConfiguration.confTypeString, text: String)      => Some(text)
    case (MongoCampConfiguration.confTypeBoolean, boolean: Boolean) => Some(boolean)
    case (MongoCampConfiguration.confTypeBoolean, text: String)     => text.trim.toBooleanOption
    case (MongoCampConfiguration.confTypeLong, long: Long)          => Some(long)
    case (MongoCampConfiguration.confTypeLong, int: Int)            => Some(int.toLong)
    case (MongoCampConfiguration.confTypeLong, text: String)        => text.trim.toLongOption
    case (MongoCampConfiguration.confTypeDouble, double: Double)    => Some(double)
    case (MongoCampConfiguration.confTypeDouble, long: Long)        => Some(long.toDouble)
    case (MongoCampConfiguration.confTypeDouble, int: Int)          => Some(int.toDouble)
    case (MongoCampConfiguration.confTypeDouble, text: String)      => text.trim.toDoubleOption
    // a duration is stored as text
    case (MongoCampConfiguration.confTypeDuration, duration: Duration) => Some(duration.toString)
    case (MongoCampConfiguration.confTypeDuration, text: String) =>
      Try(Duration(text)).toOption.map(
        _ => text
      )
    case _ => None
  }
}
