import com.vdurmont.semver4j.Semver
import scala.sys.process.*

commands += Command.command("ci-docker")(
  (state: State) => {
    val semVersion = new Semver(version.value)
    if (semVersion.isStable) {
      // only the tag with the architecture: the job image-arm64 of the release makes the tags of the version and latest at the end, for both architectures
      val listOfPlatforms = List("linux/amd64")
      val listOfTags      = List(s"${version.value}-amd64")
      val containerNameList = listOfTags
        .map(
          tag => s"mongocamp/mongocamp-server:$tag"
        )
        .mkString(" --tag ")
      val containerName = s"mongocamp/mongocamp-server:${version.value}"
      val buildCommand  = s"docker buildx build --platform=${listOfPlatforms.mkString(",")} --tag $containerNameList --sbom=true --provenance=mode=max --push ."
      state.log.info(s"BuildCommand: $buildCommand")
      if (buildCommand.!(ProcessLogger(stout => state.log.info(stout), sterr => state.log.info(sterr))) != 0) {
        throw new Exception(s"Not zero exit code for build base images: ${containerNameList}")
      }

      state
    }
    else {
      state
    }
  }
)
