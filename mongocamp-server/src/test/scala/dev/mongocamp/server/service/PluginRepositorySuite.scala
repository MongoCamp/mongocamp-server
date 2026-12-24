package dev.mongocamp.server.service

import dev.mongocamp.server.exception.MongoCampException
import munit.FunSuite

class PluginRepositorySuite extends FunSuite {

  test("the configured repositories are asked before the public ones") {
    val own          = dev.mongocamp.server.plugin.coursier.Repository.mvn("https://repo.example.com/maven")
    val repositories = CoursierModuleService.repositories(List(own))
    assertEquals(repositories.head, own)
    assert(repositories.size > 1)
  }

  test("jcenter is switched off and not asked any more") {
    assert(!CoursierModuleService.repositories(List()).exists(_.toString.contains("jcenter")))
  }

  test("a text that is no number is an error, not false") {
    List("Long", "Double").foreach(
      configType => intercept[MongoCampException](ConfigurationRead.noPublishReader.convertStringToValue("abc", configType))
    )
  }
}
