name := "mongocamp-plugin-s3"

// the clients for asynchronous requests and for HTTP/2 are not used
val awsVersion = "2.61.7"
libraryDependencies += ("software.amazon.awssdk" % "s3" % awsVersion)
  .exclude("software.amazon.awssdk" % "netty-nio-client")
  .exclude("software.amazon.awssdk" % "apache-client")
  .exclude("software.amazon.awssdk" % "apache5-client")
libraryDependencies += "software.amazon.awssdk" % "url-connection-client" % awsVersion

enablePlugins(BuildInfoPlugin)

buildInfoPackage := "dev.mongocamp.server.plugin.s3"

buildInfoOptions += BuildInfoOption.BuildTime

Test / testOptions += Tests.Cleanup(
  (loader: java.lang.ClassLoader) => {
    CleanUpPlugin.cleanup(loader, name.value)
  }
)
