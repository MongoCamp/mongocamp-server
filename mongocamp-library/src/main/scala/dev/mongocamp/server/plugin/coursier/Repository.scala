package dev.mongocamp.server.plugin.coursier

import coursier.core.Authentication
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import scala.collection.mutable.ArrayBuffer
import sttp.model.StatusCode

object Repository {
  def mvn(repoString: String): coursier.MavenRepository = {
    val repoAuthSplitter = "@"
    val authSplitter     = ':'
    if (repoString.contains(repoAuthSplitter) || !repoString.startsWith("htt")) {
      val parts      = ArrayBuffer[String]() ++ repoString.split(repoAuthSplitter)
      val authString = parts.head
      parts.remove(parts.indexOf(authString))
      val url  = parts.mkString(repoAuthSplitter)
      val auth = authString.split(authSplitter)
      if (auth.length != 2) {
        throw new MongoCampException(
          "Invalid Format of MVN Repository Configuration, it has to be user:password@https://host/path. More Information at: https://server.mongocamp.dev/config/properties/plugins-mvn.html",
          StatusCode.PreconditionFailed,
          ErrorCodes.mvnRepositoryConfigurationInvalid
        )
      }
      coursier.MavenRepository(url, Some(Authentication(auth.head, auth.last)))
    }
    else {
      coursier.MavenRepository(repoString)
    }
  }

}
