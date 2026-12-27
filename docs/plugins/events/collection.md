---
title: Collection Events
---
# {{ $frontmatter.title }}

## CreateCollectionEvent
Published when the [`createCollection`](../../rest/Apis/CollectionApi.md#createcollection) Route is called.

## ModifyCollectionEvent
Published when the [`modifyCollectionOptions`](../../rest/Apis/CollectionApi.md#modifycollectionoptions) Route changed the validation of a collection.

## ClearCollectionEvent
Published when the [`clearCollection`](../../rest/Apis/CollectionApi.md#clearcollection) Route is called.

## CopyCollectionEvent
Published when the [`copyCollection`](../../rest/Apis/CollectionApi.md#copycollection) Route is called, with the name of the collection and of the copy.

## RenameCollectionEvent
Published when the [`renameCollection`](../../rest/Apis/CollectionApi.md#renamecollection) Route is called, with the old and the new name of the collection.

## DropCollectionEvent
Published when the [`deleteCollection`](../../rest/Apis/CollectionApi.md#deletecollection) Route is called.
