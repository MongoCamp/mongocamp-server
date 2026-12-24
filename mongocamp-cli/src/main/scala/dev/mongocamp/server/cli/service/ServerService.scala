package dev.mongocamp.server.cli.service

import better.files.File
import better.files.FileMonitor
import dev.mongocamp.server.cli.Main
import dev.mongocamp.server.library.BuildInfo
import dev.mongocamp.server.service.PluginService
import io.circe.parser._
import java.nio.file.{ StandardWatchEventKinds => EventType }
import java.nio.file.Path
import java.nio.file.WatchEvent
import picocli.CommandLine.Help.Ansi
import scala.concurrent.duration.DurationInt
import scala.concurrent.ExecutionContext
import scala.sys.process
import scala.sys.process.Process

object ServerService {
  @volatile private var processOption: Option[process.Process] = None
  @volatile private var stopping: Boolean = false
  private val MaxWaitForExit = 60.seconds
  private var monitoredSystemMode: String            = "default"
  val eventDirectory                                 = File(File.temp.pathAsString + s"/mongocamp_${BuildInfo.version}")

  monitorRestart()

  def monitorRestart(): Unit = {
    if (!eventDirectory.exists) {
      eventDirectory.createDirectories()
    }
    val watcher = new FileMonitor(eventDirectory, recursive = false) {
      override def onEvent(eventType: WatchEvent.Kind[Path], file: File, count: Int) = eventType match {
        case EventType.ENTRY_CREATE =>
          val jsonString         = file.contentAsString
          val jsonMapParseResult = decode[Map[String, String]](jsonString)
          val jsonMap            = jsonMapParseResult.getOrElse(throw new Exception(s"Could not parse file ${file.toString()}"))
          Thread.sleep(Math.max(0, jsonMap("timestamp").toLong - System.currentTimeMillis()))
          // the port is in use until the old process has ended
          processOption.foreach(waitForExit)
          if (!stopping) {
            bootServer(monitoredSystemMode)
            // stopped while the server was started
            if (stopping) {
              processOption.foreach(_.destroy())
            }
          }
        case EventType.ENTRY_MODIFY =>
        case EventType.ENTRY_DELETE =>
      }
    }
    watcher.start()(ExecutionContext.global)
  }

  def startServer(mode: String): Int = {
    monitoredSystemMode = mode
    println(Ansi.AUTO.string(s"@|yellow Start MongoCamp Server with $mode|@"))
    // docker stop sends its signal only to this process
    sys.addShutdownHook(stopServer())
    bootServer(mode)

    while (processOption.exists(_.isAlive()) || eventDirectory.children.nonEmpty)
      Thread.sleep(2.seconds.toMillis)

    processOption match {
      case Some(process) =>
        process.exitValue()
      case None =>
        0
    }
  }

  private def bootServer(mode: String): Unit = {
    mode match {
      case s: String if s.equalsIgnoreCase("jvm") =>
        processOption = Some(JvmStartService.startServer())

      case s: String if s.equalsIgnoreCase("native") =>
        val pluginUrls = PluginService
          .listOfReadableUrls()
          .map(
            url => File(url)
          )
        if (pluginUrls.nonEmpty) {
          Main.commandLine.execute(List("buildNative"): _*)
          processOption = Some(ProcessExecutorService.stoutProcessBuilder(s"./server-with-plugins ${ProcessExecutorService.serverOptions}"))
        }
        else {
          processOption = Some(ProcessExecutorService.stoutProcessBuilder(s"./server-raw ${ProcessExecutorService.serverOptions}"))
        }

      case s: String if s.equalsIgnoreCase("default") =>
        val pluginUrls = PluginService
          .listOfReadableUrls()
          .map(
            url => File(url)
          )

        if (pluginUrls.nonEmpty) {
          processOption = Some(JvmStartService.startServer())
        }
        else {
          processOption = Some(ProcessExecutorService.stoutProcessBuilder(s"./server-raw ${ProcessExecutorService.serverOptions}"))
        }

      case _ =>
        println(Ansi.AUTO.string(s"@|bold,red Could not found definition for Mode $mode|@"))
    }
    eventDirectory.children.foreach(_.delete())
  }

  def stopServer(): Unit = {
    stopping = true
    processOption.foreach(
      process => {
        process.destroy()
        waitForExit(process)
      }
    )
  }

  private def waitForExit(process: Process): Unit = {
    val end = System.currentTimeMillis() + MaxWaitForExit.toMillis
    while (process.isAlive() && System.currentTimeMillis() < end)
      Thread.sleep(100)
    if (process.isAlive()) {
      println(Ansi.AUTO.string(s"@|red The server did not end within $MaxWaitForExit and is killed|@"))
      ProcessHandle.current().children().forEach(_.destroyForcibly())
      while (process.isAlive())
        Thread.sleep(100)
    }
  }

  def isRunning: Boolean = processOption.nonEmpty

  def getProcessId(process: Process): Option[Int] = {
    val procField = process.getClass.getDeclaredField("p")
    procField.setAccessible(true)
    val proc = procField.get(process)
    procField.setAccessible(false)
    "pid=(.*?),".r.findFirstIn(proc.toString).flatMap(_.replace("pid=", "").replace(",", "").toIntOption)
  }

}
