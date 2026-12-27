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
    directory.children
      .map(
        file => file.name.drop(13) -> file.contentAsString
      )
      .toList
      .sorted

  test("a failed download keeps only the former plugin of the same url") {
    val directory = File.newTemporaryDirectory()
    try {
      run(directory, List("https://a/same.jar", "https://b/same.jar", "https://a/removed.jar", "https://a/foo-1.0.jar"), "old")
      assertEquals(directory.children.size, 4)
      run(directory, List("https://a/same.jar", "https://b/same.jar", "https://a/foo-1.1.jar"), "new", Set("https://b/same.jar"))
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
      run(directory, List("https://a/new.jar"), "new")
      assertEquals(directory.children.map(_.name).toList, List("old-plugin.jar"))
    }
    finally {
      directory.toJava.setWritable(true)
      directory.delete()
    }
  }

  test("a plugin over http or with another checksum is not used") {
    val directory = File.newTemporaryDirectory()
    val right     = java.security.MessageDigest.getInstance("SHA-256").digest("new".getBytes).map("%02x".format(_)).mkString
    try {
      // the plugin of an older version, before http was refused
      directory.createChild(dev.mongocamp.server.auth.SecretHash.sha256("http://a/plain.jar").take(12) + "_plain.jar").overwrite("old")
      run(directory, List("http://a/plain.jar", s"https://a/wrong.jar#sha256=${"0" * 64}", s"https://a/right.jar#sha256=${right.toUpperCase}"), "new")
      assertEquals(plugins(directory), List("right.jar" -> "new"))
    }
    finally directory.delete()
  }

  test("the name of a download has no folder and no parameters") {
    List(
      "\"plugin-1.0.jar\""         -> "plugin-1.0.jar",
      "plugin.jar; size=5"         -> "plugin.jar",
      "\"../../other/plugin.jar\"" -> "plugin.jar",
      "..\\..\\plugin.jar"         -> "plugin.jar",
      "a b\u0000.jar"              -> "a_b_.jar"
    ).foreach {
      case (name, expected) => assertEquals(HttpClientService.safeFileName(name), expected)
    }
  }
}
