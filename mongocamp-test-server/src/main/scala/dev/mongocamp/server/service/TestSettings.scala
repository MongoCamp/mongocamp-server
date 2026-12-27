package dev.mongocamp.server.service

object TestSettings {

  /** A suite without a server that ran before can have read the settings, with the address of another database. */
  def forget(): Unit = ConfigurationRegistry.nonPersistentConfigs.clear()
}
