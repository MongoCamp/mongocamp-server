package dev.mongocamp.server.event

import better.files.Resource
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets.UTF_8
import org.jgroups.Global
import org.jgroups.JChannel

private[event] object ClusterChannel {

  /** JGroups reads java objects of a message while it receives it, before any check of the sender. Its own messages and the events (bytes, see [[EventCipher]])
    * need none, so its filter refuses every class. JGroups reads the filter once, so it has to be set before the first channel.
    */
  def create(config: String): JChannel = {
    System.setProperty(Global.DESERIALIZATION_FILTER, "!*")
    new JChannel(new ByteArrayInputStream(config.getBytes(UTF_8)))
  }

  /** The names of the other instances, for example `host1[7800],host2[7800]`. */
  private val HostsProperty = "jgroups.tcpping.initial_hosts"

  private val Alone = "<PING num_discovery_runs=\"3\"/>"

  /** The configuration of the server. TCP has no multicast, so other instances are only found by their names. TCPPING needs a fixed port, without names the
    * port is any free one.
    */
  def serverConfig(): String = {
    val config = Resource.getAsString("jgroups.xml")
    if (Option(System.getProperty(HostsProperty)).forall(_.isBlank)) config
    else {
      require(config.contains(Alone), "the discovery is missing in jgroups.xml")
      config.replace(Alone, s"""<TCPPING initial_hosts="$${$HostsProperty}" port_range="0"/>""")
    }
  }
}
