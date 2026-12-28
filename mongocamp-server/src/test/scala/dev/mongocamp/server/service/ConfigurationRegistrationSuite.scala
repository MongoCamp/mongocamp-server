package dev.mongocamp.server.service

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.ConfigDao
import dev.mongocamp.server.event.config.ConfigRegisterEvent
import dev.mongocamp.server.event.Event
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.MongoCampConfigurationExtensions._
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import dev.mongocamp.server.tests.EventQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.UUID
import scala.concurrent.duration._

class ConfigurationRegistrationSuite extends MongoCampBaseServerSuite {

  // the settings that are read at the start only. A change of this list is a change of the behaviour of the server
  private val NeedRestart = Set(
    "SERVER_INTERFACE",
    "SERVER_PORT",
    "PLUGINS_IGNORED",
    "PLUGINS_URLS",
    "PLUGINS_DIRECTORY",
    "PLUGINS_MODULES",
    "PLUGINS_MAVEN_REPOSITORIES",
    "AUTH_HANDLER",
    "AUTH_BEARER",
    "AUTH_BASIC",
    "AUTH_TOKEN",
    "FILE_HANDLER",
    "FILE_UPLOAD_MEMORY_MAX_BYTES",
    "FILE_DOWNLOAD_MEMORY_MAX_BYTES",
    "FILE_TRANSFER_WAIT_MAX",
    "FILE_TRANSFER_WAITING_MAX",
    "REQUEST_MEMORY_MAX_BYTES",
    "DOCS_SWAGGER",
    "DOCS_OPENAPI"
  )

  test("exactly the listed settings need a restart") {
    val marked = ConfigurationRegistry.persistentDefaults.filter(_.needsRestartForActivation).map(_.key).toSet
    assertEquals(marked, NeedRestart)
  }

  test("the documentation marks exactly the listed settings with a restart") {
    val documentation = Iterator
      .iterate(File(System.getProperty("user.dir")))(_.parent)
      .takeWhile(_ != null)
      .map(_ / "docs" / "config" / "environment-db.md")
      .find(_.exists)
      .getOrElse(fail("docs/config/environment-db.md not found"))
    val documented = documentation.lines
      .filter(
        line => line.startsWith("|") && line.contains("Needs a restart")
      )
      // a name can be a link to its own page
      .map(_.split('|')(1).trim.stripPrefix("[").takeWhile(_ != ']'))
      .toSet
    assertEquals(documented, NeedRestart)
  }

  private def uniqueKey = s"TEST_SETTING_${UUID.randomUUID().toString.take(8).toUpperCase}"

  private def remove(key: String): Unit = {
    ConfigDao().deleteMany(Map("key" -> key)).result()
    ConfigurationRead.invalidate(key)
  }

  private def nextEventOf(events: LinkedBlockingQueue[Event], key: String): ConfigRegisterEvent =
    Iterator
      .continually(Option(events.poll(10, TimeUnit.SECONDS)).getOrElse(fail(s"no event for $key")))
      .collectFirst { case event: ConfigRegisterEvent if event.configKey == key => event }
      .get

  test("a new setting is stored once, with its value and its restart flag") {
    val key = uniqueKey
    try {
      val events = EventQueue.subscribe(classOf[ConfigRegisterEvent])
      assert(ConfigurationService.registerConfig(key, "String", Some("a"), needsRestartForActivation = true))
      val event = nextEventOf(events, key)
      assertEquals((event.persistent, event.needsRestartForActivation), (true, true))
      assert(!ConfigurationService.registerConfig(key, "String", Some("b")))
      val stored = ConfigurationService.getConfig(key).get
      assertEquals((stored.value, stored.needsRestartForActivation), ("a": Any, true))
    }
    finally remove(key)
  }

  test("a given value wins over the one of application.conf") {
    // every system property is a path of the configuration
    val key = "JAVA_VM_NAME"
    try {
      assert(ConfigurationService.registerConfig(key, "String", Some("own")))
      assertEquals(ConfigurationService.getConfigValue[String](key), "own")
    }
    finally remove(key)
  }

  test("a setting of the start takes the given value once and always needs a restart") {
    val key = uniqueKey
    try {
      val events = EventQueue.subscribe(classOf[ConfigRegisterEvent])
      assert(ConfigurationService.registerNonPersistentConfig(key, "String", Some("own")))
      val event = nextEventOf(events, key)
      assertEquals((event.persistent, event.needsRestartForActivation), (false, true))
      assert(!ConfigurationService.registerNonPersistentConfig(key, "String", Some("other")))
      assertEquals(ConfigurationService.getConfigValue[String](key), "own")
    }
    finally ConfigurationRegistry.nonPersistentConfigs.remove(key)
  }

  test("an empty value of a setting of the start is no value") {
    val key = uniqueKey
    try {
      ConfigurationService.registerNonPersistentConfig(key, "String", Some(""))
      assertEquals(ConfigurationService.getConfig(key).get.value, None: Any)
    }
    finally ConfigurationRegistry.nonPersistentConfigs.remove(key)
  }

  test("an environment variable wins over application.conf") {
    val key      = "HOME"
    val previous = ConfigurationRegistry.nonPersistentConfigs.remove(key)
    try {
      ConfigurationService.registerNonPersistentConfig(key, "String")
      assertEquals(ConfigurationService.getConfigValue[String](key), System.getenv(key))
    }
    finally {
      ConfigurationRegistry.nonPersistentConfigs.remove(key)
      previous.foreach(ConfigurationRegistry.nonPersistentConfigs.put(key, _))
    }
  }

  test("a former default is not replaced while the environment sets the setting") {
    val key = "PAGING_MAX_ROWS"
    ConfigurationService.getConfig(key)
    val original          = ConfigurationService.getConfigFromDatabase(key).get.value
    def store(value: Any) = ConfigDao().updateOne(Map("key" -> key), Map("$set" -> Map("value" -> value))).result()
    store(999L)
    System.setProperty(key, "4321")
    try {
      ConfigurationService.replaceFormerDefault(key, 999L)
      assertEquals(ConfigurationService.getConfigFromDatabase(key).get.value, 999L: Any)
    }
    finally {
      System.clearProperty(key)
      store(original)
      ConfigurationRead.invalidate(key)
    }
  }

  test("a stored optional value is read again") {
    val key = uniqueKey
    try {
      ConfigurationService.registerConfig(key, "Option[String]", Some("a"))
      assertEquals(ConfigurationService.getConfigValue[Option[String]](key), Some("a"))
    }
    finally remove(key)
  }

  private def withEnv[A](key: String, text: String)(body: => A): A = {
    System.setProperty(key, text)
    try body
    finally System.clearProperty(key)
  }

  test("an environment variable of an optional setting is read like the inner type") {
    def read(configType: String, text: String): Any = {
      val key = uniqueKey
      try
        withEnv(key, text) {
          ConfigurationService.registerConfig(key, configType)
          ConfigurationService.getConfigValue[Any](key)
        }
      finally remove(key)
    }
    assertEquals(read("Option[String]", "a"), Some("a"): Any)
    assertEquals(read("Option[Boolean]", " TRUE "), Some(true): Any)
    assertEquals(read("Option[Double]", "1.5"), Some(1.5): Any)
    assertEquals(read("Option[Long]", "42"), Some(42L): Any)
    assertEquals(read("Option[Duration]", "15 seconds"), Some(15.seconds): Any)
  }

  test("an environment variable replaces the stored value of an optional setting") {
    val key = uniqueKey
    try {
      ConfigurationService.registerConfig(key, "Option[Long]", Some(1L))
      withEnv(key, "7") {
        ConfigurationService.checkAndUpdateWithEnv(key)
        assertEquals(ConfigurationService.getConfigValue[Option[Long]](key), Some(7L))
      }
    }
    finally remove(key)
  }

  test("a wrong text for an optional setting is refused like one for the inner type, and nothing is stored") {
    val key = uniqueKey
    try
      withEnv(key, "abc") {
        List("Boolean", "Double", "Long", "Duration").foreach {
          inner =>
            val expected = intercept[MongoCampException](ConfigurationService.registerConfig(key, inner))
            val error    = intercept[MongoCampException](ConfigurationService.registerConfig(key, s"Option[$inner]"))
            assertEquals((error.getMessage, error.statusCode), (expected.getMessage, expected.statusCode))
        }
        assertEquals(ConfigurationService.getConfigFromDatabase(key), None)
      }
    finally remove(key)
  }

  test("an optional boolean of the start is read from the environment as a boolean") {
    val key = uniqueKey
    try
      withEnv(key, "true") {
        ConfigurationService.registerNonPersistentConfig(key, "Option[Boolean]")
        assertEquals(ConfigurationService.getConfigValue[Option[Boolean]](key): Any, Some(true): Any)
      }
    finally ConfigurationRegistry.nonPersistentConfigs.remove(key)
  }

  private def registered(configType: String, value: Any): (String, Any) = {
    val key = uniqueKey
    try {
      ConfigurationService.registerConfig(key, configType, Some(value))
      val config = ConfigurationService.getConfig(key).get
      (config.configType, config.typedValue[Any]())
    }
    finally remove(key)
  }

  test("texts are converted to the type of the setting") {
    assertEquals(registered("Option[Long]", Some("5")), ("Option[Long]", Some(5L): Any))
    assertEquals(registered("Option[Double]", Some("1.5")), ("Option[Double]", Some(1.5): Any))
    assertEquals(registered("Double", "1.5"), ("Double", 1.5: Any))
  }

  test("a removed setting is not there anymore") {
    val key = uniqueKey
    try {
      ConfigurationService.registerConfig(key, "String", Some("a"))
      assertEquals(ConfigurationService.getConfigValue[String](key), "a")
      assert(ConfigurationService.removeConfig(key))
      assertEquals(ConfigurationService.getConfig(key), None)
      assertEquals(ConfigurationService.getConfigFromDatabase(key), None)
    }
    finally remove(key)
  }

  test("a text is no value of an optional setting of another type") {
    val key = uniqueKey
    try {
      List("Option[Boolean]", "Option[Long]", "Option[Double]", "Option[Duration]").foreach(
        configType => {
          intercept[MongoCampException](ConfigurationService.registerConfig(key, configType, Some("text")))
          assertEquals(ConfigurationService.getConfig(key), None, configType)
        }
      )
      intercept[MongoCampException](ConfigurationService.registerConfig(key, "Option[Boolean]", Some(Some("true"))))
    }
    finally remove(key)
  }

  test("an optional setting without a value keeps its type") {
    List("Option[String]", "Option[Boolean]", "Option[Long]", "Option[Double]", "Option[Duration]").foreach {
      configType =>
        val key = uniqueKey
        try {
          ConfigurationService.registerConfig(key, configType, Some(None))
          assertEquals(ConfigurationService.getConfig(key).map(_.configType), Some(configType))
        }
        finally remove(key)
    }
  }

  test("a setting of the start takes the environment variable in its type, a wrong one stops the start") {
    def read(configType: String, text: String): Any = {
      val key = uniqueKey
      try
        withEnv(key, text) {
          ConfigurationService.registerNonPersistentConfig(key, configType)
          ConfigurationService.getConfigValue[Any](key)
        }
      finally ConfigurationRegistry.nonPersistentConfigs.remove(key)
    }
    assertEquals(read("Long", "42"), 42L: Any)
    assertEquals(read("Double", "1.5"), 1.5: Any)
    assertEquals(read("Duration", "15 seconds"), 15.seconds: Any)
    assertEquals(read("Option[Long]", "42"), Some(42L): Any)
    assertEquals(read("Option[String]", "a"), Some("a"): Any)
    assertEquals(read("List[String]", """["a", "b"]"""), List("a", "b"): Any)
    List("Long", "Double", "Duration", "Option[Long]", "Option[Double]", "Option[Duration]", "List[Long]").foreach(
      configType => assert(intercept[MongoCampException](read(configType, "wrong")).getMessage.contains("is not valid"), configType)
    )
  }
}
