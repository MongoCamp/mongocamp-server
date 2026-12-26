import com.vdurmont.semver4j.Semver
import scala.sys.process.*

commands += Command.command("ci-docker")(
  (state: State) => {
    val semVersion = new Semver(version.value)
    if (semVersion.isStable) {
      // the job image-arm64 of the release adds the image for arm64 to these tags, it needs the one with the architecture in its name
      val listOfPlatforms = List("linux/amd64")
      val listOfTags      = List("latest", version.value, s"${version.value}-amd64", s"${semVersion.getMajor}.${semVersion.getMinor}", s"${semVersion.getMajor}")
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
