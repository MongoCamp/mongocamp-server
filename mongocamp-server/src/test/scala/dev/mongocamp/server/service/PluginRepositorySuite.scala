package dev.mongocamp.server.service

import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.exception.MongoCampException
import munit.FunSuite

class PluginRepositorySuite extends FunSuite {

  test("the configured repositories are asked before the public ones") {
    val own          = dev.mongocamp.server.plugin.coursier.Repository.mvn("https://repo.example.com/maven")
    val repositories = CoursierModuleService.repositories(List(own))
    assertEquals(repositories.head, own)
    assert(repositories.size > 1)
  }

  test("jcenter is switched off and not asked any more") {
    assert(!CoursierModuleService.repositories(List()).exists(_.toString.contains("jcenter")))
  }

  test("a text that is no number is an error, not false") {
    List("Long", "Double").foreach(
      configType => intercept[MongoCampException](ConfigurationRead.noPublishReader.convertStringToValue("abc", configType))
    )
  }

  test("the message for a wrong value has the name of the setting") {
    val error = intercept[MongoCampException](ConfigurationRead.noPublishReader.convertStringToValue("abc", "Long", "AUTH_APIKEYLENGTH"))
    assert(error.getMessage.contains("AUTH_APIKEYLENGTH"), error.getMessage)
    assertEquals(ConfigurationRead.noPublishReader.convertStringToValue("32 ", "Long"), 32L)
  }

  test("a list that is no JSON is an error, not an empty list") {
    intercept[MongoCampException](ConfigurationRead.noPublishReader.convertStringToValue("https://a.example", "List[String]", "CORS_ORIGINS_ALLOWED"))
    assertEquals(ConfigurationRead.noPublishReader.convertStringToValue("""["https://a.example"]""", "List[String]"), List("https://a.example"))
  }

  test("the limits are valid for environment variables too") {
    List("AUTH_APIKEYLENGTH" -> "4", "AUTH_EXPIRING_DURATION" -> "0s", "IMPORT_MAX_BYTES" -> "-1", "FILE_UPLOAD_MAX_BYTES" -> "-1").foreach {
      case (key, text) => assert(ProtectiveSettings.problemOfText(key, text).exists(_.contains(key)), key)
    }
    List("AUTH_APIKEYLENGTH" -> "32", "AUTH_EXPIRING_DURATION" -> "24h", "IMPORT_MAX_BYTES" -> "0").foreach {
      case (key, text) => assertEquals(ProtectiveSettings.problemOfText(key, text), None)
    }
  }

  test("credentials of a repository are not part of the message") {
    val error = intercept[MongoCampException](dev.mongocamp.server.plugin.coursier.Repository.mvn("https://user:topsecret@repo.example.com"))
    assert(!error.getMessage.contains("topsecret"), error.getMessage)
  }

  test("the repositories of COURSIER_REPOSITORIES are used") {
    // coursier reads the variable only once, so the test sets its result
    val own    = coursier.MavenRepository("https://repo.example.com/maven")
    val mirror = coursier.MavenRepository("https://mirror.example.com/maven")
    assertEquals(CoursierModuleService.repositories(List(own), List(mirror)).take(2), List(own, mirror))
  }

  test("a text that is no boolean is an error, not false: AUTH_BASIC=yes must not switch a protection off") {
    List("yes", "1", "on").foreach(
      text => intercept[MongoCampException](ConfigurationRead.noPublishReader.convertStringToValue(text, "Boolean", "AUTH_BASIC"))
    )
    assertEquals(ConfigurationRead.noPublishReader.convertStringToValue(" TRUE", "Boolean"), true)
    assertEquals(ConfigurationRead.noPublishReader.convertStringToValue("false", "Boolean"), false)
  }

  test("the password of a repository can contain : and @") {
    def loginOf(text: String) = {
      val repository = dev.mongocamp.server.plugin.coursier.Repository.mvn(text)
      (
        repository.root,
        repository.authentication.map(
          login => (login.userOpt.getOrElse(""), login.passwordOpt.getOrElse(""))
        )
      )
    }
    assertEquals(loginOf("user:pass@https://repo.example.com/maven"), ("https://repo.example.com/maven", Some(("user", "pass"))))
    assertEquals(loginOf("user:p@ss:w@rd@https://repo.example.com/maven"), ("https://repo.example.com/maven", Some(("user", "p@ss:w@rd"))))
    assertEquals(loginOf("https://repo.example.com/maven"), ("https://repo.example.com/maven", None))
    List("user@https://repo.example.com", ":pass@https://repo.example.com", "https://user:pass@repo.example.com", "repo.example.com").foreach(
      text => intercept[MongoCampException](dev.mongocamp.server.plugin.coursier.Repository.mvn(text))
    )
  }

  private def assertSetting(key: String, valid: List[String], invalid: List[String]): Unit = {
    valid.foreach {
      text =>
        assertEquals(ProtectiveSettings.problemOfText(key, text), None, s"$key=$text")
        assert(ProtectiveSettings.isValid(key, text), s"$key=$text")
    }
    invalid.foreach {
      text =>
        assert(ProtectiveSettings.problemOfText(key, text).exists(_.contains(key)), s"$key=$text")
        assert(!ProtectiveSettings.isValid(key, text), s"$key=$text")
    }
  }

  test("the times of the settings have limits") {
    List(DefaultConfigurations.ConfigKeyQueryMaxTime, DefaultConfigurations.ConfigKeyExportMaxTime).foreach(
      // the database takes the milliseconds as a 32 bit number
      key => assertSetting(key, List("0s", "1ms", "2147483647ms"), List("abc", "-1s", "Inf", "1 microsecond", "2147483648ms"))
    )
    List(DefaultConfigurations.ConfigKeyAuthExpiringDuration, DefaultConfigurations.ConfigKeyFileLinkMaxDuration).foreach(
      key => assertSetting(key, List("1ms", "24h"), List("abc", "0s", "-1s", "Inf"))
    )
    List(
      DefaultConfigurations.ConfigKeyAuthSessionMaxDuration,
      DefaultConfigurations.ConfigKeyFileTransferWaitDefault,
      DefaultConfigurations.ConfigKeyFileTransferWaitMax
    ).foreach(
      key => assertSetting(key, List("0s", "30s"), List("abc", "-1s", "Inf"))
    )
  }

  test("the numbers of the settings have limits") {
    List((DefaultConfigurations.ConfigKeyAuthApiKeyLength, 16L, 1024L), (DefaultConfigurations.ConfigKeyAuthPasswordMinLength, 1L, 1024L)).foreach {
      (key, min, max) =>
        List(min, max).foreach {
          number =>
            assertEquals(ProtectiveSettings.problemOfText(key, number.toString), None, s"$key=$number")
            assert(ProtectiveSettings.isValid(key, number), s"$key=$number")
        }
        List(min - 1, max + 1).foreach {
          number =>
            assertEquals(ProtectiveSettings.problemOfText(key, number.toString), Some(s"$key has to be a number from $min to $max"))
            assert(!ProtectiveSettings.isValid(key, number), s"$key=$number")
        }
        assert(ProtectiveSettings.problemOfText(key, "abc").isDefined, key)
    }
    val unlimited = DefaultConfigurations.ConfigKeyImportMaxBytes
    assertEquals(ProtectiveSettings.problemOfText(unlimited, "-1"), Some(s"$unlimited has to be a number from 0"))
  }

  test("a list of denied operators has to be a JSON list of names") {
    List(DefaultConfigurations.ConfigKeyFilterOperatorsDenied, DefaultConfigurations.ConfigKeyAggregationStagesDenied).foreach {
      key =>
        List("abc", "$where", """["$"]""").foreach(
          text => assert(ProtectiveSettings.problemOfText(key, text).exists(_.contains(key)), s"$key=$text")
        )
        assertEquals(ProtectiveSettings.problemOfText(key, """["$where"]"""), None)
        assert(ProtectiveSettings.isValid(key, List("$where")))
        assert(!ProtectiveSettings.isValid(key, List(1)))
    }
  }
}
