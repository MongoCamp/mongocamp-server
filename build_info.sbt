import dev.quadstingray.sbt.json.JsonFile

val json = JsonFile(file("package.json"))

val MongoCampHomepage = "https://www.mongocamp.dev"

ThisBuild / organizationHomepage := Some(uri(MongoCampHomepage))

ThisBuild / homepage := Some(uri(json.stringValue("homepage")))

ThisBuild / scmInfo := Some(ScmInfo(uri("https://github.com/MongoCamp/mongocamp-server"), "scm:git:https://github.com/MongoCamp/mongocamp-server.git"))

ThisBuild / developers := List(
  Developer(id = "mongocamp", name = "MongoCamp-Team", email = "info@mongocamp.dev", url = uri(MongoCampHomepage)),
  Developer(id = "quadstingray", name = "QuadStingray", email = "simon@mongocamp.dev", url = uri(MongoCampHomepage)),
  Developer(id = "sfxcode", name = "Tom", email = "tom@mongocamp.dev", url = uri(MongoCampHomepage))
)

ThisBuild / licenses += (json.stringValue("license"), uri("https://github.com/MongoCamp/mongocamp-server/blob/main/LICENSE"))
