package dev.mongocamp.server.cli.service

import picocli.CommandLine.Help.Ansi
import scala.collection.mutable.ListBuffer
import scala.sys.process._

object ProcessExecutorService {

  /** Options for the JVM or the native server, for example `-Xmx2g`. */
  def serverOptions: String = sys.env.getOrElse("SERVER_OPTS", "").trim

  def executeToString(executable: String): String = {
    // the output and the errors are read by one thread each
    val response = new ListBuffer[String]()
    val errors   = new ListBuffer[String]()
    val stringProcessLogger =
      ProcessLogger(stout => response.addOne(stout), sterr => errors.addOne(sterr))
    val responseCode = executable.!(stringProcessLogger)
    if (responseCode != 0) {
      throw new RuntimeException(s"Error while executing command: $executable\n${response.mkString("\n")}\n${errors.mkString("\n")}")
    }
    response.mkString("\n")
  }

  def executeToStout(executable: String): Int = {
    stoutProcessBuilder(executable).exitValue()
  }

  def stoutProcessBuilder(executable: String): Process = {
    val process = executable.run(stoutProcessLogger)
    process
  }

  def stoutProcessLogger: ProcessLogger =
    ProcessLogger(stout => println(Ansi.AUTO.string(s"@|green $stout|@")), sterr => println(Ansi.AUTO.string(s"@|red $sterr|@")))

}
