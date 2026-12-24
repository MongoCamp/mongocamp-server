package dev.mongocamp.server.service

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import com.vdurmont.semver4j.Semver
import coursier._
import coursier.core.Configuration
import coursier.error.ResolutionError
import coursier.params.ResolutionParams
import coursier.parse.DependencyParser
import coursier.util.StringInterpolators.*
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.library.BuildInfo

object CoursierModuleService extends LazyLogging {

  // Scala 3 artifacts end with _3, Scala 2 artifacts with the minor version (_2.13, _2.12)
  private[service] def scalaBinaryVersion(scalaVersion: String): String = {
    val semVersion = new Semver(scalaVersion)
    if (semVersion.getMajor >= 3) semVersion.getMajor.toString else s"${semVersion.getMajor}.${semVersion.getMinor}"
  }

  private[service] def serverModuleName: ModuleName = ModuleName(s"mongocamp-server_${scalaBinaryVersion(BuildInfo.scalaVersion)}")

  // the server and the scala library are already part of the running server, plugins must not bring their own copy
  private[service] lazy val resolutionExclusions: Set[(Organization, ModuleName)] = {
    val serverExclusion = Set("2.12", "2.13", "3").map(
      baseScala => (org"dev.mongocamp", ModuleName(s"mongocamp-server_$baseScala"))
    )
    serverExclusion ++ Set((org"org.scala-lang", ModuleName("scala-library")), (org"org.scala-lang", ModuleName("scala3-library_3")))
  }

  private lazy val resolutionParams: ResolutionParams = {
    ResolutionParams()
      .withScalaVersion(BuildInfo.scalaVersion)
      .addExclusions(resolutionExclusions.toSeq*)
  }

  private lazy val defaultRepositories: List[Repository] = {
    List(
      Repositories.central,
      Repositories.jitpack,
      Repositories.google,
      Repositories.sonatype("releases"),
      Repositories.sonatype("snapshots"),
      Repositories.centralGcs,
      Repositories.centralGcsAsia,
      Repositories.centralGcsEu,
      Repositories.clojars
    )
  }

  /** The own repositories first: a public package with the name of an own plugin must not win. */
  private[service] def repositories(configured: List[Repository], defaults: Seq[Repository] = coursier.Resolve.defaultRepositories): List[Repository] =
    // the defaults of coursier contain COURSIER_REPOSITORIES
    (configured ++ defaults ++ List(LocalRepositories.ivy2Local) ++ defaultRepositories).distinct

  def loadMavenConfiguredDependencies(): List[File] = {
    val modules = ConfigurationRead.noPublishReader.getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsModules)
    loadMavenConfiguredDependencies(
      modules.map(
        mName => mName.replace("$$MC_VERSION$$", BuildInfo.version)
      )
    )
  }

  def loadMavenConfiguredDependencies(dependencyStrings: List[String]): List[File] = {
    val dependencies: List[Dependency] = dependencyStrings.map(
      s =>
        DependencyParser
          .dependency(s, scala.util.Properties.versionNumberString, Configuration.empty)
          .getOrElse(throw new Exception(s"$s is not a right configured maven dependency"))
    )
    fetchMavenDependencies(dependencies, Some(resolutionParams), true)
  }

  private val MaxAttempts = 3

  def loadServerWithAllDependencies(): List[File] = {
    val dependency = Dependency(Module(Organization(BuildInfo.organization), serverModuleName), BuildInfo.version)
    CoursierModuleService.fetchMavenDependencies(List(dependency), None, useCustomMavenRepos = false)
  }

  // every repository has answered that it does not have the module: another attempt would not find it
  private[service] def isMissing(exception: Throwable): Boolean = exception match {
    case error: ResolutionError =>
      error.errors.forall {
        case module: ResolutionError.CantDownloadModule => module.perRepositoryErrors.forall(_.startsWith("not found: "))
        case _                                          => false
      }
    case _ => false
  }

  private def fetchMavenDependencies(dependencies: List[Dependency], resolutionParams: Option[ResolutionParams], useCustomMavenRepos: Boolean, attempt: Int = 1): List[File] = {
    try {
      var fetchCommand = Fetch().withDependencies(dependencies).withRepositories(repositories(getConfiguredMavenRepositories(useCustomMavenRepos)))

      resolutionParams.foreach(
        params => fetchCommand = fetchCommand.withResolutionParams(params)
      )

      val resolution = fetchCommand.run()
      resolution.toList.map(
        jFile => File(jFile.toURI)
      )
    }
    catch {
      case e: Exception if attempt < MaxAttempts && (useCustomMavenRepos || !isMissing(e)) =>
        logger.warn(s"could not load the maven dependencies (attempt $attempt of $MaxAttempts): ${e.getMessage}")
        val nextAttempt = if (isMissing(e)) MaxAttempts else attempt + 1
        if (!isMissing(e)) Thread.sleep(attempt * 1000L)
        // the plugins that can be loaded, without the others. The server itself is never left out
        val isLastForPlugins = useCustomMavenRepos && nextAttempt == MaxAttempts
        val nextDependencies = if (isLastForPlugins) checkMavenDependencies(dependencies, useCustomMavenRepos) else dependencies
        fetchMavenDependencies(nextDependencies, resolutionParams, useCustomMavenRepos, nextAttempt)
    }
  }

  private def getConfiguredMavenRepositories(useCustomMavenRepos: Boolean): List[MavenRepository] = {
    if (useCustomMavenRepos) {
      val configRead = ConfigurationRead.noPublishReader
      val mvnRepository: List[MavenRepository] = configRead
        .getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsMavenRepositories)
        .map(
          string => dev.mongocamp.server.plugin.coursier.Repository.mvn(string)
        )
      mvnRepository
    }
    else {
      List.empty
    }
  }

  private def checkMavenDependencies(dependencies: List[Dependency], useCustomMavenRepos: Boolean): List[Dependency] = {
    val mvnRepository: List[MavenRepository] = getConfiguredMavenRepositories(useCustomMavenRepos)
    dependencies.filter(
      dependency => {
        try {
          val resolution = Fetch()
            .addDependencies(dependency)
            .withRepositories(repositories(mvnRepository))
            .withResolutionParams(resolutionParams)
            .run()
          resolution.nonEmpty
        }
        catch {
          case e: Exception =>
            logger.error(e.getMessage, e)
            false
        }
      }
    )

  }
}
