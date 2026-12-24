package dev.mongocamp.server.cli.service

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.library.BuildInfo
import dev.mongocamp.server.service.CoursierModuleService

object JvmStartService extends LazyLogging {

  def startServer(): scala.sys.process.Process = {
    val jars       = CoursierModuleService.loadServerWithAllDependencies()
    val arguments = s"-cp ${jars.mkString(":")} ${BuildInfo.mainClass}"
    // without the options, they can hold secrets
    logger.error(s"Command to execute: ${JvmService.javaHome}/bin/java $arguments")
    ProcessExecutorService.stoutProcessBuilder(s"${JvmService.javaHome}/bin/java ${ProcessExecutorService.serverOptions} $arguments")
  }

  def startServerWithAgent(path: String): Int = {
    val jars       = CoursierModuleService.loadServerWithAllDependencies()
    val runCommand = s"${JvmService.javaHome}/bin/java -cp ${jars.mkString(":")} -agentlib:native-image-agent=config-output-dir=$path ${BuildInfo.mainClass}"
    ProcessExecutorService.executeToStout(runCommand)
  }

}
