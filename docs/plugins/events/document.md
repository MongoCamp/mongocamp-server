---
title: Document Events
---
# {{ $frontmatter.title }}

## CreateDocumentEvent
Published when the [DocumentApi `insert`](../../rest/Apis/DocumentApi.md#insert) or the [`insertMany` Route](../../rest/Apis/DocumentApi.md#insertmany) is called.

## DeleteDocumentEvent
Published when the [DocumentApi `delete`](../../rest/Apis/DocumentApi.md#delete) or the [`deleteMany` Route](../../rest/Apis/DocumentApi.md#deletemany) is called.

## UpdateDocumentEvent
Published when the [DocumentApi `update`](../../rest/Apis/DocumentApi.md#update), [`updateDocumentPartial`](../../rest/Apis/DocumentApi.md#updatedocumentpartial) or the [`updateMany` Route](../../rest/Apis/DocumentApi.md#updatemany) is called.

## Old values
`DeleteDocumentEvent` and `UpdateDocumentEvent` carry the former documents in `oldValues`. `deleteMany` and `updateMany` publish one event for every 100 documents (or about 4 MiB): `part` is the number of the event, from 1, and `parts` the number of all events of the request. `deleteResponse` and `updateResponse` are the result of the whole request in every part, so count them only for `part` 1. `requestId` is the same in all parts of a request.

The parts are sent as fast as they are read and wait in the memory for the actor of a plugin, so an actor should not take long for an event. A part that cannot be sent is only logged.
