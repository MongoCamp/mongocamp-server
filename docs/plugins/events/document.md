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
`DeleteDocumentEvent` and `UpdateDocumentEvent` carry the former documents in `oldValues`. For `deleteMany` and `updateMany` these are at most the first 100 documents, `oldValuesTruncated` is `true` if more documents matched.
