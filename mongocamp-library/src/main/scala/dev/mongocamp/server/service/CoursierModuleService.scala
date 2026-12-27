package dev.mongocamp.server.service

import better.files.File
import com.typesafe.scalalogging.LazyLogging
import coursier._
import coursier.core.Configuration
import coursier.error.ResolutionError
import coursier.params.ResolutionParams
import coursier.parse.DependencyParser
import coursier.util.StringInterpolators.*
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.library.BuildInfo
import scala.concurrent.duration.Duration
import scala.concurrent.Await
import scala.concurrent.Promise
import scala.concurrent.TimeoutException
import scala.util.Try

object CoursierModuleService extends LazyLogging {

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
    val names   = modules.map(_.replace("$$MC_VERSION$$", BuildInfo.version))
    if (names.isEmpty) Nil
    else {
      val timeout = ConfigurationRead.noPublishReader.getConfigValue[Duration](DefaultConfigurations.ConfigKeyPluginsLoadTimeout)
      withinTime(timeout, loadMavenConfiguredDependencies(names)).getOrElse {
        logger.error(s"the plugins of ${DefaultConfigurations.ConfigKeyPluginsModules} were not loaded within $timeout, the server starts without them")
        Nil
      }
    }
  }

  /** None if the action takes longer. Repositories that do not answer must not keep the server from its start. */
  private[service] def withinTime[A](timeout: Duration, action: => A): Option[A] = {
    val result = Promise[A]()
    val thread = new Thread("plugin-modules") {
      override def run(): Unit = result.complete(Try(action))
    }
    thread.setDaemon(true)
    thread.setContextClassLoader(Thread.currentThread().getContextClassLoader)
    thread.start()
    try Some(Await.result(result.future, timeout))
    catch {
      // it can have finished in this moment, a TimeoutException of the action itself is thrown
      case _: TimeoutException =>
        thread.interrupt()
        result.future.value.map(_.get)
    }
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

  // every repository has answered that it does not have the module: another attempt would not find it
  private[service] def isMissing(exception: Throwable): Boolean = exception match {
    case error: ResolutionError =>
      error.errors.forall {
        case module: ResolutionError.CantDownloadModule => module.perRepositoryErrors.forall(_.startsWith("not found: "))
        case _                                          => false
      }
    case _ => false
  }

  private def fetchMavenDependencies(
    dependencies: List[Dependency],
    resolutionParams: Option[ResolutionParams],
    useCustomMavenRepos: Boolean,
    attempt: Int = 1
  ): List[File] = {
    try {
      var fetchCommand = Fetch().withDependencies(dependencies).withRepositories(repositoriesFor(useCustomMavenRepos))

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

  /** With `PLUGINS_PUBLIC_REPOSITORIES=false` a public package can never take the place of an own plugin that its repository does not find. */
  private def repositoriesFor(useCustomMavenRepos: Boolean): List[Repository] = {
    val configured = getConfiguredMavenRepositories(useCustomMavenRepos)
    val usePublic  = ConfigurationRead.noPublishReader.getConfigValue[Boolean](DefaultConfigurations.ConfigKeyPluginsPublicRepositories)
    if (useCustomMavenRepos && !usePublic) configured else repositories(configured)
  }

  private def getConfiguredMavenRepositories(useCustomMavenRepos: Boolean): List[MavenRepository] = {
    if (useCustomMavenRepos) {
      val configRead = ConfigurationRead.noPublishReader
      val mvnRepository: List[MavenRepository] = configRead
        .getConfigValue[List[String]](DefaultConfigurations.ConfigKeyPluginsMavenRepositories)
        .map(
          string => dev.mongocamp.server.plugin.coursier.Repository.mvn(string)
        )
        .filter(
          repository => {
            val allowed = PluginSource.isAllowed(repository.root)
            if (!allowed) logger.error(PluginSource.refused(repository.root))
            allowed
          }
        )
      mvnRepository
    }
    else {
      List.empty
    }
  }

  private def checkMavenDependencies(dependencies: List[Dependency], useCustomMavenRepos: Boolean): List[Dependency] = {
    val pluginRepositories = repositoriesFor(useCustomMavenRepos)
    dependencies.filter(
      dependency => {
        try {
          val resolution = Fetch()
            .addDependencies(dependency)
            .withRepositories(pluginRepositories)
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
