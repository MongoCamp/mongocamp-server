package dev.mongocamp.server.service

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import coursier.core.Module
import coursier.core.ModuleName
import coursier.core.Organization
import coursier.core.Resolution
import coursier.error.ResolutionError
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import scala.concurrent.duration.Duration
import scala.concurrent.duration.DurationInt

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
      new ResolutionError.CantDownloadModule(Resolution(), Module(Organization("a"), ModuleName("b"), Map()), "1", messages)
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

  test("fetch dependencies for sample plugin with own repository") {
    try {
      System.setProperty("PLUGINS_MAVEN_REPOSITORIES", "[]")
      val samplePlugin              = "org.springframework:spring-core:6.0.0-M1"
      val mavenFilesWithoutRegistry = load(samplePlugin)
      assertEquals(mavenFilesWithoutRegistry.size, 0)
      System.setProperty("PLUGINS_MAVEN_REPOSITORIES", "[\"https://repo.spring.io/milestone\"]")
      val mavenFiles = load(samplePlugin)
      assertEquals(mavenFiles.size, 2)
    }
    finally System.clearProperty("PLUGINS_MAVEN_REPOSITORIES")
  }

}
