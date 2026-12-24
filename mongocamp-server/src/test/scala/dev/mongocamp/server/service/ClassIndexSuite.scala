package dev.mongocamp.server.service

import dev.mongocamp.server.event.Event
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.service.reflection.ClassGraphService
import dev.mongocamp.server.service.reflection.ClassIndex
import io.github.classgraph.ClassGraph
import java.net.URL
import java.net.URLClassLoader
import munit.FunSuite
import org.quartz.Job
import scala.jdk.CollectionConverters._

class ClassIndexSuite extends FunSuite {

  private lazy val scanResult = new ClassGraph().enableClassInfo().enableClasspath().scan()
  private lazy val index = {
    val externalScanResult = new ClassGraph().enableClassInfo().enableExternalClasses().enableClasspath().scan()
    try ClassIndex.fromScanResult(externalScanResult)
    finally externalScanResult.close()
  }

  override def afterAll(): Unit = scanResult.close()

  private val typesToCheck = List(classOf[Event], classOf[ServerPlugin], classOf[Job], classOf[Exception], classOf[Runnable]).map(_.getName)

  test("the index finds the same sub types as ClassGraph") {
    typesToCheck.foreach(
      name => {
        val expected = (scanResult.getAllClassesImplementing(name).getNames.asScala ++ scanResult.getAllSubclasses(name).getNames.asScala).toSet
        assert(expected.nonEmpty, s"no sub types for $name")
        assertEquals(index.subTypesOf(name).asScala.toSet, expected, name)
      }
    )
  }

  // the native image reads the serialized index
  test("the index contains the scanned classes only") {
    assertEquals(index.classNames().asScala.toSet, scanResult.getAllClasses.getNames.asScala.toSet)
  }

  test("the index is unchanged after serialize and deserialize") {
    val restored = ClassIndex.deserialize(index.serialize())
    assertEquals(restored.classNames(), index.classNames())
    typesToCheck.foreach(
      name => assertEquals(restored.subTypesOf(name), index.subTypesOf(name))
    )
  }

  test("classes are loaded by name and unknown classes are rejected") {
    val service = new ClassGraphService()
    assertEquals(service.getClassByName(classOf[ServerPlugin].getName).getName, classOf[ServerPlugin].getName)
    intercept[ClassNotFoundException](service.getClassByName("dev.mongocamp.DoesNotExist"))
  }

  test("the class path is only scanned again for a new class loader") {
    var scans = 0
    val service = new ClassGraphService() {
      override def scanClassPath(): Unit = {
        scans += 1
        super.scanClassPath()
      }
    }
    service.registerClassLoaders(getClass)
    service.getClassByName(classOf[ServerPlugin].getName)
    service.registerClassLoaders(getClass)
    service.getClassByName(classOf[ServerPlugin].getName)
    assertEquals(scans, 1)

    service.registerClassLoaders(new URLClassLoader(Array.empty[URL], getClass.getClassLoader))
    assertEquals(scans, 1, "scanned before a class is needed")
    service.getClassByName(classOf[ServerPlugin].getName)
    assertEquals(scans, 2)
  }
}
