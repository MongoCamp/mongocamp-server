---
title: Plugin Development
---
# {{ $frontmatter.title }}

If you need some extra features MongoCamp Server does not offer you, you can extend your instance by write your own plugin. A Sample Implementation you can see in our [ShowCase Sample Plugin](https://github.com/MongoCamp/mongocamp-sample-plugin).

::: warning Scala 3
MongoCamp Server is built with Scala 3. A plugin has to be built with Scala 3 as well: depend on the `_3` artifacts of the server (`"dev.mongocamp" %% "mongocamp-server"` in sbt) and compile with a Scala 3 compiler that is at least as new as the one the server was built with (`scalaVersion` in the `build.sbt` of the server), otherwise sbt can not resolve the dependencies of the server (or the compiler can not read its API). Plugins published for Scala 2.13 (`_2.13` artifacts) are not supported by a Scala 3 server.
:::

```scala
// build.sbt
scalaVersion := "3.9.0"

libraryDependencies += "dev.mongocamp" %% "mongocamp-server" % "2.0.0"
```

A server plugin that logs every login. MongoCamp Server uses [Apache Pekko](https://pekko.apache.org/) for its actors:

```scala
package com.example.plugin

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.server.event.user.LoginEvent
import dev.mongocamp.server.event.EventSystem
import dev.mongocamp.server.model.MongoCampConfiguration
import dev.mongocamp.server.plugin.ServerPlugin
import dev.mongocamp.server.service.ConfigurationService
import org.apache.pekko.actor.Actor
import org.apache.pekko.actor.Props

object LoginLogPlugin extends ServerPlugin {
  private val ConfigKeyEnabled = "LOGINLOG_ENABLED"

  override def activate(): Unit = {
    ConfigurationService.registerConfig(ConfigKeyEnabled, MongoCampConfiguration.confTypeBoolean, Option(true), needsRestartForActivation = true)
    if (ConfigurationService.getConfigValue[Boolean](ConfigKeyEnabled)) {
      val actor = EventSystem.startActor(Props(classOf[LoginLogActor]), "loginLogActor")
      EventSystem.subscribe(actor, classOf[LoginEvent])
    }
  }
}

class LoginLogActor extends Actor with LazyLogging {
  def receive: Receive = { case event: LoginEvent =>
    logger.info(s"login of ${event.userInformation.userId}")
  }
}
```

The [Request Logging plugin](https://github.com/MongoCamp/mongocamp-server/tree/main/mongocamp-plugin-requestlogging) of the server is a complete example. All events are listed under [Events](../events/index.md). With several instances every instance receives the events of all instances. Use `EventSystem.isCoordinator` if something has to happen only once.

::: warning Default values of settings
Give the default value of a setting in the code, as `registerConfig` does above, and not in a `reference.conf`. A `reference.conf` is not found for a plugin of the plugins directory, because it has its own class loader.
:::

You can add all your extra dependencies to your build.sbt. If you use the [preferred way](../../config/properties/plugins-module.md) to import plugins all dependencies are resolved automatically.

To make your own plugin functional and loaded you have to implement one of this Scala Traits:

- [Server Plugin](plugin-server.md)
- [Routes Plugin](plugin-routes.md)
- [Files Plugin](plugin-files.md)
