package dev.mongocamp.server.graal.substitution

import better.files.Resource
import com.oracle.svm.core.annotate.Substitute
import com.oracle.svm.core.annotate.TargetClass
import dev.mongocamp.server.service.reflection.ClassGraphService
import dev.mongocamp.server.service.reflection.ClassIndex

@TargetClass(value = classOf[ClassGraphService])
final class ClassGraphServiceSubstitutions {

  @Substitute
  private def scan(): ClassIndex = {
    ClassIndex.deserialize(Resource.getAsString(ClassIndex.RESOURCE_NAME))
  }

  @Substitute
  def registerClassLoaders(classLoader: ClassLoader): Unit = {
    println("Register Class Loader is not supported at native image")
  }

  @Substitute
  def registerClassLoaders[T <: Any](clazz: Class[T]): Unit = {
    println("Register Class Loader is not supported at native image")
  }

}
