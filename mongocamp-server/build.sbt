name := "mongocamp-server"

val TapirVersion = "1.14.5"
libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-pekko-http-server" % TapirVersion
libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-openapi-docs"      % TapirVersion
libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-json-circe"        % TapirVersion
libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-swagger-ui-bundle" % TapirVersion
libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-sttp-client"       % TapirVersion
//libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-asyncapi-docs"       % TapirVersion
//libraryDependencies += "com.softwaremill.sttp.tapir" %% "tapir-asyncapi-circe-yaml" % TapirVersion

val sttClientVersion = "3.11.1"
libraryDependencies += "com.softwaremill.sttp.client3" %% "pekko-http-backend" % sttClientVersion
libraryDependencies += "com.softwaremill.sttp.client3" %% "core"               % sttClientVersion

libraryDependencies += "com.github.jwt-scala" %% "jwt-circe" % "12.2.1"

// scrypt for the password hashes, the JDK has none
libraryDependencies += "org.bouncycastle" % "bcprov-jdk18on" % "1.87"

libraryDependencies += "org.jgroups" % "jgroups" % "5.5.8.Final"

libraryDependencies += "org.quartz-scheduler" % "quartz"   % "2.5.2"
libraryDependencies += "com.zaxxer"           % "HikariCP" % "7.1.0"

enablePlugins(BuildInfoPlugin)

buildInfoPackage := "dev.mongocamp.server"

buildInfoOptions += BuildInfoOption.BuildTime

Test / testOptions += Tests.Cleanup(
  (loader: java.lang.ClassLoader) => CleanUpPlugin.cleanup(loader, name.value)
)

lazy val stageJars = taskKey[File]("Collects the jars of the server for the docker image, numbered in the order of the class path")

stageJars := Def.uncached {
  val converter = fileConverter.value
  val target    = baseDirectory.value / "target" / "docker" / "jars"
  IO.delete(target)
  val jars = (Runtime / fullClasspathAsJars).value.map(entry => converter.toPath(entry.data).toFile)
  jars.zipWithIndex.foreach { case (jar, index) =>
    IO.copyFile(jar, target / f"$index%03d-${jar.getName}")
  }
  streams.value.log.info(s"${jars.size} jars in $target")
  target
}
