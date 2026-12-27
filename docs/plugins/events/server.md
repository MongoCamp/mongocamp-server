---
title: Server Events
---
# {{ $frontmatter.title }}

## PluginLoadedEvent
Published when a Plugin is loaded from the Server. This event is published after the `activate` is executed.

## ServerStartedEvent
Published when the Server is completely started.



## ShutdownRequestedEvent
Published when the [`shutdown`](../../rest/Apis/ApplicationApi.md#shutdown) Route is called, with the user and the value of `force`.
