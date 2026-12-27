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

}
