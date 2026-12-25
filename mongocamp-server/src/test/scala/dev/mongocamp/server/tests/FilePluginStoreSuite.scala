package dev.mongocamp.server.tests

import better.files.File
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.server.database.FileInformationDao
import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.plugin.FilePlugin
import dev.mongocamp.server.test.MongoCampBaseServerSuite

// the parameter keeps the class out of the plugins the server finds: they need a constructor without one
class FailingFilePlugin(put: () => Boolean) extends FilePlugin {
  var deletedFiles: List[String] = Nil

  override val name: String = "failing"

  override def getFile(bucket: String, fileId: String): File = File.newTemporaryFile()

  override def putFile(bucket: String, fileId: String, file: File): Boolean = put()

  override def deleteFile(bucket: String, fileId: String): Boolean = {
    deletedFiles = fileId :: deletedFiles
    throw new IllegalStateException("cleanup failed")
  }

  override def size(bucket: String): Double = 0

  override def delete(bucket: String): Unit = ()

  override def clear(bucket: String): Boolean = true
}

class FilePluginStoreSuite extends MongoCampBaseServerSuite {

  private val bucket = "failing-files"

  private def storedInformation: Long = FileInformationDao(bucket).count().result()

  test("a failing putFile removes the information, the error of the cleanup does not hide it".tag(ServerInProcess)) {
    val plugin = new FailingFilePlugin(
      () => throw new IllegalArgumentException("put failed")
    )
    val error = intercept[IllegalArgumentException](plugin.storeFile(bucket, "a.txt", File.newTemporaryFile(), Map()))
    assertEquals(error.getMessage, "put failed")
    assertEquals(plugin.deletedFiles.size, 1)
    assertEquals(storedInformation, 0L)
  }

  test("putFile answering false removes the information".tag(ServerInProcess)) {
    val plugin = new FailingFilePlugin(
      () => false
    )
    val error = intercept[MongoCampException](plugin.storeFile(bucket, "a.txt", File.newTemporaryFile(), Map()))
    assertEquals(error.message, "the file could not be stored")
    assertEquals(plugin.deletedFiles.size, 1)
    assertEquals(storedInformation, 0L)
  }

}
