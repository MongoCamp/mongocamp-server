package dev.mongocamp.server.service

import better.files.File

class PluginDownloadServiceSuite extends munit.FunSuite {

  private def run(directory: File, urls: List[String], content: String, failing: Set[String] = Set()): Unit =
    new PluginDownloadService().replacePlugins(
      directory,
      urls,
      (url, target) =>
        if (failing.contains(url)) throw new Exception("not available")
        else target.createChild(s"abcd_${url.split('/').last}").overwrite(content)
    )

  private def plugins(directory: File) =
    directory.children.map(file => file.name.drop(13) -> file.contentAsString).toList.sorted

  test("a failed download keeps only the former plugin of the same url") {
    val directory = File.newTemporaryDirectory()
    try {
      run(directory, List("http://a/same.jar", "http://b/same.jar", "http://a/removed.jar", "http://a/foo-1.0.jar"), "old")
      assertEquals(directory.children.size, 4)
      run(directory, List("http://a/same.jar", "http://b/same.jar", "http://a/foo-1.1.jar"), "new", Set("http://b/same.jar"))
      assertEquals(plugins(directory), List("foo-1.1.jar" -> "new", "same.jar" -> "new", "same.jar" -> "old"))
    }
    finally directory.delete()
  }

  // for example the volume of an older image, that ran as root
  test("a folder that is not writable keeps its plugins and does not stop the server") {
    val directory = File.newTemporaryDirectory()
    try {
      directory.createChild("old-plugin.jar").overwrite("old")
      directory.toJava.setWritable(false)
      run(directory, List("http://a/new.jar"), "new")
      assertEquals(directory.children.map(_.name).toList, List("old-plugin.jar"))
    }
    finally {
      directory.toJava.setWritable(true)
      directory.delete()
    }
  }
}
