package dev.mongocamp.server.service

import better.files.File
import com.sun.net.httpserver.HttpServer
import com.typesafe.scalalogging.LazyLogging
import coursier.core.Module
import coursier.core.ModuleName
import coursier.core.Organization
import coursier.core.Resolution
import coursier.error.ResolutionError
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.UUID
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

// the repositories are a configuration in the database
class CoursierModuleSuite extends MongoCampBaseServerSuite with LazyLogging {

  override protected def onlyServerInProcess: Boolean = true

  // the tests load from public repositories, a slow answer is not an error
  override val munitTimeout: Duration = 5.minutes

  // the limit of munit cannot stop a waiting thread: a repository that did not answer kept a run for almost an hour
  private def load(module: String): List[File] =
    CoursierModuleService
      .withinTime(2.minutes, CoursierModuleService.loadMavenConfiguredDependencies(List(module)))
      .getOrElse(fail(s"$module was not loaded within 2 minutes"))

  test("plugin resolution excludes the server and the scala libraries for every scala version") {
    val excluded = CoursierModuleService.resolutionExclusions.map(
      e => s"${e._1.value}:${e._2.value}"
    )
    List("mongocamp-server_2.12", "mongocamp-server_2.13", "mongocamp-server_3").foreach(
      name => assert(excluded.contains(s"dev.mongocamp:$name"), s"$name is not excluded")
    )
    assert(excluded.contains("org.scala-lang:scala-library"))
    assert(excluded.contains("org.scala-lang:scala3-library_3"))
  }

  test("only a module that no repository has is missing, a problem of the network is worth another attempt") {
    def error(messages: String*) =
      new ResolutionError.CantDownloadModule(Resolution(), Module(Organization("a"), ModuleName("b"), Map()), coursier.version.VersionConstraint("1"), messages)
    val missing = error("not found: https://a.example/b.pom", "not found: https://b.example/b.pom")
    val limited = error("not found: https://a.example/b.pom", "retryable HTTP error: https://b.example/b.pom (HTTP 429)")
    assert(CoursierModuleService.isMissing(missing))
    assert(!CoursierModuleService.isMissing(limited))
    assert(!CoursierModuleService.isMissing(new ResolutionError.Several(missing, Seq(limited))))
    assert(!CoursierModuleService.isMissing(new java.io.IOException("connection reset")))
  }

  test("fetch dependencies for mongocamp driver") {
    val mavenFiles = load("dev.mongocamp:mongodb-driver_2.13:2.5.3")
    assertEquals(mavenFiles.size, 15)
  }

  // a repository on this machine: a public one that did not answer broke the build again and again
  test("a plugin and its dependency are loaded from the own repository") {
    def pom(name: String, dependencies: String = "") =
      s"<project><modelVersion>4.0.0</modelVersion><groupId>dev.mongocamp.sample</groupId><artifactId>$name</artifactId><version>1.0.0</version>$dependencies</project>"
    val needsOther =
      "<dependencies><dependency><groupId>dev.mongocamp.sample</groupId><artifactId>other</artifactId><version>1.0.0</version></dependency></dependencies>"
    val repository = File.newTemporaryDirectory("maven-repository")
    try {
      List("plugin" -> pom("plugin", needsOther), "other" -> pom("other")).foreach {
        case (name, description) =>
          val folder = (repository / "dev" / "mongocamp" / "sample" / name / "1.0.0").createDirectories()
          (folder / s"$name-1.0.0.pom").write(description)
          (folder / s"$name-1.0.0.jar").write(name)
      }
      System.setProperty("PLUGINS_MAVEN_REPOSITORIES", s"[\"user:password@${repository.uri}\"]")
      val loaded = load("dev.mongocamp.sample:plugin:1.0.0")
      assertEquals(loaded.map(_.contentAsString).toSet, Set("plugin", "other"))
    }
    finally {
      System.clearProperty("PLUGINS_MAVEN_REPOSITORIES")
      repository.delete()
    }
  }

  private val group = "dev/mongocamp/sample"

  private def setStartSetting(key: String, value: Any): Any = {
    val setting = ConfigurationService.getConfig(key).get
    ConfigurationRegistry.nonPersistentConfigs.put(key, setting.copy(value = value))
    setting.value
  }

  // An own repository over http and no public one. `answer` gets the path and the number of the request for it, `None` is a 404.
  private def withRepository(answer: (String, Int) => Option[(Int, String)])(body: (() => List[String]) => Unit): Unit = {
    val requests = new ConcurrentLinkedQueue[String]()
    val server   = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(
      "/",
      exchange => {
        val path = exchange.getRequestURI.getPath
        val get  = exchange.getRequestMethod == "GET"
        if (get) requests.add(path)
        val (status, content) = answer(path, requests.asScala.count(_ == path)).getOrElse((404, ""))
        val bytes             = content.getBytes
        exchange.sendResponseHeaders(status, if (get && bytes.nonEmpty) bytes.length else -1)
        if (get && bytes.nonEmpty) exchange.getResponseBody.write(bytes)
        exchange.close()
      }
    )
    server.start()
    val allowHttp = setStartSetting(DefaultConfigurations.ConfigKeyPluginsAllowHttp, true)
    val public    = setStartSetting(DefaultConfigurations.ConfigKeyPluginsPublicRepositories, false)
    System.setProperty(DefaultConfigurations.ConfigKeyPluginsMavenRepositories, s"""["http://127.0.0.1:${server.getAddress.getPort}"]""")
    try
      body(
        () => requests.asScala.toList
      )
    finally {
      System.clearProperty(DefaultConfigurations.ConfigKeyPluginsMavenRepositories)
      setStartSetting(DefaultConfigurations.ConfigKeyPluginsAllowHttp, allowHttp)
      setStartSetting(DefaultConfigurations.ConfigKeyPluginsPublicRepositories, public)
      server.stop(0)
    }
  }

  // unique names: coursier keeps what it has downloaded
  private def uniqueName(prefix: String) = s"$prefix-${UUID.randomUUID().toString.take(8)}"

  private def files(name: String): Map[String, String] = Map(
    s"/$group/$name/1.0.0/$name-1.0.0.pom" ->
      s"<project><modelVersion>4.0.0</modelVersion><groupId>dev.mongocamp.sample</groupId><artifactId>$name</artifactId><version>1.0.0</version></project>",
    s"/$group/$name/1.0.0/$name-1.0.0.jar" -> name
  )

  private def moduleOf(name: String) = s"dev.mongocamp.sample:$name:1.0.0"

  private def loadAll(modules: String*): List[String] =
    CoursierModuleService
      .withinTime(2.minutes, CoursierModuleService.loadMavenConfiguredDependencies(modules.toList))
      .getOrElse(fail("the modules were not loaded within 2 minutes"))
      .map(_.contentAsString)

  test("a download that failed for a while is repeated") {
    val name    = uniqueName("late")
    val content = files(name)
    // the first two attempts fail, coursier itself does not repeat a 403
    withRepository(
      (path, number) =>
        content
          .get(path)
          .map(
            text => if (path.endsWith(".pom") && number <= 2) (403, "") else (200, text)
          )
    ) {
      requests =>
        assertEquals(loadAll(moduleOf(name)), List(name))
        assertEquals(requests().count(_.endsWith(".pom")), 3, requests())
    }
  }

  test("a module that no repository has is left out, the others are loaded") {
    val name    = uniqueName("present")
    val missing = uniqueName("absent")
    val content = files(name)
    withRepository(
      (path, _) =>
        content
          .get(path)
          .map((200, _))
    ) {
      requests =>
        assertEquals(loadAll(moduleOf(name), moduleOf(missing)), List(name))
        // a missing module is not worth a waiting time: it is asked for together with the others and then alone
        assert(requests().count(_.endsWith(s"$missing-1.0.0.pom")) <= 2, requests())
    }
  }

  test("a module that cannot be loaded three times is left out") {
    val name    = uniqueName("good")
    val broken  = uniqueName("broken")
    val content = files(name)
    withRepository(
      (path, _) => if (path.contains(broken)) Some((403, "")) else content.get(path).map((200, _))
    ) {
      requests =>
        assertEquals(loadAll(moduleOf(name), moduleOf(broken)), List(name))
        assertEquals(requests().count(_.endsWith(s"$broken-1.0.0.pom")), 3, requests())
    }
  }

  test("an error of the resolution that is no missing module is worth another attempt") {
    val conflict = new ResolutionError.MaximumIterationReached(Resolution())
    assert(!CoursierModuleService.isMissing(conflict))
  }

  test("without public repositories a public module is not loaded") {
    withRepository(
      (_, _) => None
    ) {
      _ => assertEquals(loadAll("org.scalameta:munit_3:1.0.0"), Nil)
    }
  }

}
