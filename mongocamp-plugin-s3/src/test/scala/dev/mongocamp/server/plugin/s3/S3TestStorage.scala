package dev.mongocamp.server.plugin.s3

import dev.mongocamp.server.test.TestServer
import java.net.URI
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.containers.GenericContainer
import scala.jdk.CollectionConverters._
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client

/** An S3 server in a container (S3Mock of Adobe) and the settings of the plugin for it. It has to be started before the server of the tests. */
object S3TestStorage {

  val Bucket = "mongocamp-test"

  private lazy val container = {
    val s3 = new GenericContainer("adobe/s3mock:5.2.3")
    s3.withExposedPorts(9090)
    s3.waitingFor(Wait.forHttp("/favicon.ico").forPort(9090).forStatusCode(200))
    s3.start()
    s3
  }

  /** A client of its own: the tests look at the storage without the code of the plugin. */
  lazy val client: S3Client = {
    val endpoint = s"http://${container.getHost}:${container.getMappedPort(9090)}"
    // the settings are kept in the database, the other modules must not find them in theirs
    TestServer.externalServerUrl
    Map(
      "CONNECTION_DATABASE" -> "s3-test",
      "FILE_HANDLER"        -> "s3",
      "S3_BUCKET"           -> Bucket,
      "S3_ENDPOINT"         -> endpoint,
      "S3_PATH_STYLE"       -> "true",
      "S3_PREFIX"           -> "files of/test",
      "aws.accessKeyId"     -> "test",
      "aws.secretAccessKey" -> "test"
    ).foreach {
      case (key, value) => System.setProperty(key, value)
    }
    val s3 = S3Client
      .builder()
      .httpClient(UrlConnectionHttpClient.create())
      .region(Region.US_EAST_1)
      .endpointOverride(URI.create(endpoint))
      .forcePathStyle(true)
      .build()
    s3.createBucket(_.bucket(Bucket))
    s3
  }

  def keys: List[String] = client.listObjectsV2Paginator(_.bucket(Bucket)).contents().asScala.map(_.key()).toList

}
