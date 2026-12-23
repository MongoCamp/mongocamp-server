package dev.mongocamp.server.service.reflection

import com.typesafe.scalalogging.LazyLogging
import io.github.classgraph.ClassGraph
import scala.jdk.CollectionConverters._
import scala.util.Try

class ClassGraphService extends LazyLogging {
  private var classIndex: ClassIndex                      = _
  private var registeredClassLoaders: List[ClassLoader] = List.empty

  private def scan(): ClassIndex = {
    val classLoaders = ClassLoader.getSystemClassLoader +: registeredClassLoaders
    val scanResult   = new ClassGraph().enableClassInfo().enableExternalClasses().enableClasspath().enableClassLoaders(classLoaders*).scan()
    try ClassIndex.fromScanResult(scanResult)
    finally scanResult.close()
  }

  private def getClassIndex(): ClassIndex = {
    if (classIndex == null) {
      scanClassPath()
    }
    classIndex
  }

  def scanClassPath(): Unit = {
    classIndex = scan()
  }

  def instancesForType[T <: Any](className: String): List[T] = {
    val subClassList = getSubClassesList(className)
    initializeClasses(subClassList)
  }

  def instancesForType[T <: Any](clazz: Class[T]): List[T] = {
    val subClassList = getSubClassesList(clazz)
    initializeClasses(subClassList)
  }

  private def initializeClasses[T <: Any](subClassList: List[Class[_ <: T]]): List[T] = {
    val reflected = subClassList.flatMap(
      foundClazz => {
        val clazzInstance = Try(foundClazz.getDeclaredConstructor().newInstance()).toOption
        if (clazzInstance.isDefined) {
          clazzInstance.map(_.asInstanceOf[T])
        }
        else {
          // Scala objects are compiled to a class with a static MODULE$ field holding the singleton
          val instance = Try(foundClazz.getField("MODULE$").get(null)).toOption
          instance.map(
            i => {
              if (i.isInstanceOf[T]) {
                i.asInstanceOf[T]
              }
              else {
                throw new ClassCastException(s"Class ${foundClazz.getName} is not a subclass")
              }
            }
          )
        }
      }
    )
    reflected
  }

  def getSubClassesList[T <: Any](className: String): List[Class[_ <: T]] = {
    val subTypes = getClassIndex().subTypesOf(className).asScala.toList
    logger.trace(s"Found ${subTypes.size} classes implementing or extending ${className}")
    loadClasses(subTypes)
  }

  def getSubClassesList[T <: Any](clazz: Class[T]): List[Class[_ <: T]] = {
    getSubClassesList[T](clazz.getName)
  }

  def registerClassLoaders[T <: Any](clazz: Class[T]): Unit = {
    registerClassLoaders(clazz.getClassLoader)
  }

  def registerClassLoaders(classLoader: ClassLoader): Unit = {
    if (!registeredClassLoaders.contains(classLoader)) {
      registeredClassLoaders = registeredClassLoaders :+ classLoader
    }
    if (classLoader.getParent != null) {
      registerClassLoaders(classLoader.getParent)
      scanClassPath()
    }
  }

  def getClassListByInterfaceName(className: String): List[Class[_]] = {
    getClassIndex().subTypesOf(className).asScala.toList.map(loadClass)
  }

  def getClassByName(className: String): Class[_] = {
    if (!getClassIndex().contains(className)) {
      throw new ClassNotFoundException(className)
    }
    loadClass(className)
  }

  def getClassesForPackage[T <: Any](packageName: String): List[Class[_ <: T]] = {
    val classNames = getClassIndex().classNames().asScala.toList.filter(_.split('.').dropRight(1).mkString(".").startsWith(packageName))
    classNames.map(loadClass(_).asInstanceOf[Class[_ <: T]])
  }

  // ClassGraph only reads the class files, the classes are loaded with the first class loader that knows them
  private def loadClass(className: String): Class[_] = {
    val classLoaders = List(Thread.currentThread().getContextClassLoader, getClass.getClassLoader) ++ registeredClassLoaders :+ ClassLoader.getSystemClassLoader
    classLoaders
      .filter(_ != null)
      .distinct
      .iterator
      .map(
        classLoader =>
          try Some(Class.forName(className, false, classLoader))
          catch { case _: ClassNotFoundException => None }
      )
      .collectFirst { case Some(clazz) => clazz }
      .getOrElse(throw new ClassNotFoundException(className))
  }

  private def loadClasses[T <: Any](classNames: List[String]): List[Class[_ <: T]] = {
    classNames.flatMap(
      className =>
        try Some(loadClass(className).asInstanceOf[Class[_ <: T]])
        catch {
          case t: Throwable =>
            logger.error(s"Error loading class $className", t)
            None
        }
    )
  }
}
