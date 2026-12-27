package dev.mongocamp.server.database

class ServerCollectionSuite extends munit.FunSuite {

  test("the collections of the server are those with its names or its prefixes") {
    assert(MongoDatabase.isServerCollection("mc_anything", "mc_"))
    assert(MongoDatabase.isServerCollection(MongoDatabase.CollectionNameUsers, "other_"))
    assert(MongoDatabase.isServerCollection(MongoDatabase.JobCollectionsPrefix + "triggers", ""))
    // without a prefix not every collection belongs to the server
    assert(!MongoDatabase.isServerCollection("anything", ""))
    assert(!MongoDatabase.isServerCollection("anything", "mc_"))
  }
}
