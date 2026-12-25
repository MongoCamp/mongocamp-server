package dev.mongocamp.server.event

import java.io.InputStream
import org.jgroups.Global
import org.jgroups.JChannel

private[event] object ClusterChannel {

  /** JGroups reads java objects of a message while it receives it, before any check of the sender. Its own messages and the events (bytes, see [[EventCipher]])
    * need none, so its filter refuses every class. JGroups reads the filter once, so it has to be set before the first channel.
    */
  def create(config: InputStream): JChannel = {
    System.setProperty(Global.DESERIALIZATION_FILTER, "!*")
    new JChannel(config)
  }
}
