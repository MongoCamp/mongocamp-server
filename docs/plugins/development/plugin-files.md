---
title: Files Plugin
---
# {{ $frontmatter.title }}

To add your own FileHandler you have to implement the trait `dev.mongocamp.server.plugin.FilePlugin`.
Downloads use `getFileContent`. By default it sends the file of `getFile` and does not delete it: override `getFileContent` if `getFile` makes a temporary copy.
Give the `FileContent` a `readPart` if your storage can read from a position. Without it the server reads the file from its start for a part of it (`Range`).

Every MongoCamp Server Instance can have only active File Handler by setting the [Config FILE_HANDLER](../../config/environment-db.md).

## Sample
<<< @/../mongocamp-server/src/main/scala/dev/mongocamp/server/file/GridFsFileAdapter.scala{scala}