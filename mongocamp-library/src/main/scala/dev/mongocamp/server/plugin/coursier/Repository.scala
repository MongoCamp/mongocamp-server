package dev.mongocamp.server.plugin.coursier

import coursier.core.Authentication
import dev.mongocamp.server.exception.ErrorCodes
import dev.mongocamp.server.exception.MongoCampException
import sttp.model.StatusCode

object Repository {
  def mvn(repoString: String): coursier.MavenRepository = {
    // the password can contain @ and :, the user cannot contain :
    val urlStart    = "@(https?|file):".r.findAllMatchIn(repoString).map(_.start).toList.lastOption.getOrElse(-1)
    val hostOfPlain = repoString.replaceFirst("^https?://", "").takeWhile(_ != '/')
    val isPlain     = repoString.startsWith("http") && !hostOfPlain.contains("@")
    if (!isPlain) {
      val url  = repoString.substring(urlStart + 1)
      val auth = repoString.take(urlStart).split(":", 2)
      if (auth.length != 2 || auth.exists(_.isEmpty)) {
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
