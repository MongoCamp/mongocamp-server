package dev.mongocamp.server.service

import dev.mongocamp.server.exception.MongoCampException
import dev.mongocamp.server.model.PipelineStage
import scala.jdk.CollectionConverters._

class AggregationPipelineGuardSuite extends munit.FunSuite {

  test("a denied operator is found in arrays and java collections") {
    val denied   = Set("$function")
    val function = Map("$function" -> 1)
    val values: List[(String, Any)] = List(
      "array"           -> Array[Any](1, function),
      "java map"        -> Map("a" -> function).asJava,
      "java collection" -> java.util.List.of(function),
      "java key"        -> java.util.Map.of("$function", 1),
      "nested"          -> java.util.List.of(java.util.Map.of("a", Array[Any](function)))
    )
    values.foreach {
      case (name, value) =>
        intercept[MongoCampException](AggregationPipelineGuard.check(List(PipelineStage("project", Map("a" -> value))), denied))
    }
    AggregationPipelineGuard.check(List(PipelineStage("project", Map("a" -> java.util.List.of(java.util.Map.of("b", Array(1)))))), denied)
  }

  test("the target of $out and $merge is read from a name or a document") {
    def written(stage: String, value: Any) = AggregationPipelineGuard.writtenCollections(stage, value)
    assertEquals(written("$merge", "target"), List(Some("target")))
    assertEquals(written("$merge", Map("into" -> Map("coll" -> "target"))), List(Some("target")))
    assertEquals(written("$out", Map("db" -> "other", "coll" -> "target")), List(Some("other:target")))
    // cannot be read, so the pipeline is refused
    List(Map("db" -> 1, "coll" -> "target"), Map("db" -> "other"), 1).foreach(
      target => assertEquals(written("$out", target), List(None), target.toString)
    )
  }

  test("a from that is no name and no document names no collection") {
    assertEquals(AggregationPipelineGuard.referencedCollections(Map("$lookup" -> Map("from" -> 5))), Nil)
  }
}
