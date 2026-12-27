package dev.mongocamp.server.database

class ReadBatchSuite extends munit.FunSuite {

  test("a batch has about the same size for small and large documents") {
    assertEquals(ReadBatch.ofSize(100), 1000)
    assertEquals(ReadBatch.ofSize(1024), 512)
    assertEquals(ReadBatch.ofSize(20000), 26)
    assertEquals(ReadBatch.ofSize(16000000), 8)
    assertEquals(ReadBatch.ofSize(0), 1000)
  }

}
