package dev.mongocamp.server.service

import better.files.File
import dev.mongocamp.server.config.DefaultConfigurations
import dev.mongocamp.server.test.MongoCampBaseServerSuite
import java.io.FileOutputStream
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.UUID
import javax.tools.ToolProvider

class PluginLoadingSuite extends MongoCampBaseServerSuite {

  // the test server sets the directory in the environment, that wins over the stored value
  private def withPluginDirectory[A](directory: File)(body: => A): A = {
    val key      = DefaultConfigurations.ConfigKeyPluginsDirectory
    val previous = System.getProperty(key)
    System.setProperty(key, directory.pathAsString)
    try body
    finally {
      System.setProperty(key, previous)
      // the next read stores the former value again
      ConfigurationService.getConfigValue[String](key)
      ()
    }
  }

  /** Compiles the Java sources and puts the classes, without the left out ones, into a jar. */
  private def jar(target: File, sources: Map[String, String], leftOut: Set[String]): Unit = {
    val work = File.newTemporaryDirectory()
    try {
      val files = sources.toList.map(
        (name, code) => (work / s"$name.java").overwrite(code).pathAsString
      )
      val classes = (work / "classes").createDirectory()
      assertEquals(ToolProvider.getSystemJavaCompiler.run(null, null, null, ("-d" :: classes.pathAsString :: files)*), 0)
      val output = new JarOutputStream(new FileOutputStream(target.toJava))
      try
        classes.listRecursively
          .filter(
            file => file.isRegularFile && !leftOut.contains(file.nameWithoutExtension)
          )
          .foreach {
            file =>
              output.putNextEntry(new JarEntry(classes.relativize(file).toString))
              output.write(file.byteArray)
              output.closeEntry()
          }
      finally output.close()
    }
    finally {
      work.delete()
      ()
    }
  }

  test("the plugins of the directory and its folders are loaded".tag(ServerInProcess)) {
    val directory   = File.newTemporaryDirectory()
    val packageName = s"plugin${UUID.randomUUID().toString.replace("-", "")}"
    val property    = s"$packageName.initialized"
    val header      = s"package $packageName;\n"
    val nested      = (directory / "managed").createDirectory() / "plugin.jar"
    jar(
      nested,
      Map(
        "Greeter"       -> s"${header}public interface Greeter {}",
        "HelloGreeter"  -> s"${header}public class HelloGreeter implements Greeter {}",
        "Base"          -> s"${header}public class Base {}",
        "BrokenGreeter" -> s"${header}public class BrokenGreeter extends Base implements Greeter {}",
        "Eager"         -> s"""${header}public class Eager { static { System.setProperty("$property", "true"); } }"""
      ),
      leftOut = Set("Base")
    )
    try
      withPluginDirectory(directory) {
        assert(PluginService.listOfReadableUrls().contains(nested.url), PluginService.listOfReadableUrls().toString)
        PluginService.loadPlugins()
        // a class whose parent is missing does not stop the other plugins
        val greeters = ReflectionService.instancesForType[AnyRef](s"$packageName.Greeter")
        assertEquals(greeters.map(_.getClass.getName), List(s"$packageName.HelloGreeter"))
        assertEquals(ReflectionService.getClassByName(s"$packageName.Eager").getName, s"$packageName.Eager")
        assertEquals(System.getProperty(property), null, "a lookup must not run the code of the class")
      }
    finally {
      System.clearProperty(property)
      directory.delete()
      ()
    }
  }

  test("the download prepares the folder of the managed plugins and removes the ones without a url".tag(ServerInProcess)) {
    val parent    = File.newTemporaryDirectory()
    val directory = parent / "plugins"
    try
      withPluginDirectory(directory) {
        new PluginDownloadService().downloadPlugins()
        assert((directory / "managed").isDirectory)
        val former = (directory / "managed" / "former.jar").overwrite("old")
        val own    = (directory / "own.jar").overwrite("own")
        new PluginDownloadService().downloadPlugins()
        assertEquals((former.exists, own.exists), (false, true))
      }
    finally {
      parent.delete()
      ()
    }
  }
}
