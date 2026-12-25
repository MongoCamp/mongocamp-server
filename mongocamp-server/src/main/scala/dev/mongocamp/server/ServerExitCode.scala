package dev.mongocamp.server

object ServerExitCode {

  /** The start script of the docker image (docker/start.sh) starts the server again after this exit code. */
  val Restart: Int = 75

  def forShutdown(force: Boolean): Int = if (force) 0 else Restart
}
