import com.vdurmont.semver4j.Semver
import dev.quadstingray.sbt.json.JsonFile
import sbtrelease.ReleasePlugin.autoImport.ReleaseKeys.versions
import sbtrelease.ReleasePlugin.autoImport.ReleaseTransformations.*
import sbtrelease.ReleasePlugin.runtimeVersion

import scala.sys.process.*

// the version in package.json is bumped to the stable version before the release, sbt-release expects a snapshot otherwise
releaseVersionBump := sbtrelease.Version.Bump.NextStable

// only the version: everything else on main has to come from a tested pull request
val gitAddVersionTask = ReleaseStep(action = st => {
  if ("git add package.json".! != 0) sys.error("could not add package.json for the commit of the next version")
  st
})

val setToMyNextVersion = ReleaseStep(action = st => {
  setMyVersion(st.get(versions).get._2, st)
  st
})

val setToMyReleaseVersion = ReleaseStep(action = st => {
  setMyVersion(st.get(versions).get._1, st)
  st
})

def setMyVersion(version: String, state: State): Unit = {
  state.log.warn(s"Set Version in package.json  to $version")
  val json       = JsonFile(file("package.json"))
  val newVersion = version.replace("-SNAPSHOT", ".snapshot")
  json.updateValue("version", newVersion)
  json.write()
}

releaseNextCommitMessage := s"ci: update version after release [skip ci]"
releaseCommitMessage     := s"ci: prepare release of version ${runtimeVersion.value}"

commands += Command.command("ci-release")(
  (state: State) => {
    val semVersion = new Semver(version.value)
    if (semVersion.isStable) {
      val callback: (String) => Unit = (s: String) => state.log.err(s"error on release parsing: $s")
      Command.process("release with-defaults", state, callback)
    }
    else {
      state
    }
  }
)

releaseProcess := {
  Seq[ReleaseStep](
    checkSnapshotDependencies,
    inquireVersions,
    setToMyReleaseVersion,
    commitReleaseVersion,
    tagRelease,
    releaseStepCommandAndRemaining("+publishSigned"),
    // the release on Maven Central cannot be taken back, so the image has to work before
    releaseStepCommand("ci-docker"),
    releaseStepCommand("sonaRelease"),
    setToMyNextVersion,
    gitAddVersionTask,
    commitNextVersion,
    pushChanges
  )
}
