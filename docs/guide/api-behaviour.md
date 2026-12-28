# API behaviour

Rules of the REST API that are not visible in the types of the OpenAPI document.

## Document ids
The `_id` of a document can have any type. A string with 24 hexadecimal characters and `{"$oid": "..."}` are ObjectIds, every other value (strings, numbers) is used as it is.
The id in the path of the single document endpoints is a string: besides the ObjectId or the string itself an id that looks like a number (`12345`, `1.5`) is also searched as number.
A filter can use ids with `{"_id": "abc"}`, `{"_id": {"$in": ["abc", "507f1f77bcf86cd799439011"]}}` and `{"_id": {"$oid": "507f1f77bcf86cd799439011"}}`.

The path has no type, so `12345` finds the document with the text `"12345"` and the one with the number `12345` as id. If a collection has both, the answer is `409`: use a filter with the type of the id then.

## Dates and numbers in JSON bodies
A string in the body of an insert, update or filter is stored as **date** if it is a full ISO-8601 instant: date, time with seconds, an optional fraction of a second and a zone (`Z` or an offset).

| Value | Stored as |
|---|---|
| `"2024-06-15T12:00:00.000Z"`, `"2024-06-15T12:00:00Z"`, `"2024-06-15T14:00:00+02:00"`, `"2024-06-15T12:00:00.5Z"` | date |
| `"2024-06-15"`, `"2024-06-15T12:00:00"` (no zone), any other text | string |
| `{"$date": "2024-06-15T12:00:00Z"}`, `{"$date": 1718452800000}`, `{"$date": {"$numberLong": "1718452800000"}}` | date |
| `{"$numberLong": "12345678901234567"}` | 64 bit integer |
| `12345678901234567` (JSON number that fits into 64 bit) | 64 bit integer |

The Extended JSON wrappers `$date` and `$numberLong` are read in writes and in filters (`{"d": {"$gt": {"$date": "2024-06-16T00:00:00Z"}}}`), also nested in objects and lists. Documents in a response contain them as well, see [Typed reads](#typed-reads-extendedjson).

::: warning
JSON numbers above 2^53 lose precision in JavaScript (`JSON.parse`). The server writes such integers as `{"$numberLong": "..."}`, with `extendedJson=plain` as numbers.
:::

An invalid wrapper (`{"$date": "yesterday"}`, `{"$numberLong": "abc"}`) answers `400`.

## Limits
These limits protect the memory of the server, a request above them answers `400`:

- `rowsPerPage` is at most `PAGING_MAX_ROWS` (5000 by default). Use the [export](#export) for all documents of a collection.
- The documents of a page have at most `PAGING_MAX_BYTES`, by default a part of the heap (8 MB with a container of 512 MB, 25 MB with 1 GB). Use a smaller `rowsPerPage`, a `projection` or the [export](#export).
- `depth` of `/schema`, `/schema/analysis` and `/fields/detail` is at most 8.
- A JSON body has at most 200 nested levels.
- An upload to a bucket has at most 4 GiB (`FILE_UPLOAD_MAX_BYTES`), its `metaData` at most 16 MiB.
- Uploads and downloads of files and exports wait if the server has no memory for a further one, by default for 30 seconds. Then the answer is `503` with `Retry-After` and the error code `5034`. With `?wait=true` a request waits up to 10 minutes. Small files have a part of the memory for themselves. A client that still sends a refused upload can see a closed connection instead of the `503`.
- JSON bodies, pages of documents and results of aggregations with more than 256 KB wait in the same way, also with `?wait=true`. Their error code is `5035`. Smaller ones never wait. An aggregation with a larger page runs twice in the database: the first time only for its size and the count.
- A Lucene filter has at most 1000 opening parentheses.
- The server ends a connection on which nothing was sent for 11 minutes, also while a request is still running. It is always one minute more than `FILE_TRANSFER_WAIT_MAX`, if that is 10 minutes or more. A write that takes longer than that goes on in the database.

The events of an update or delete of many documents carry all former documents in `oldValues`, spread over several events of at most 100 documents or about 4 MiB (`part` of `parts`). They are read before the write, more than one part waits in a file in the temporary directory (`java.io.tmpdir`): it needs room for the matching documents, otherwise the request fails and changes nothing. Documents that others change between the read and the write can be missing in `oldValues` or have a newer state.

## Empty filters
`DELETE .../documents/many/delete` and `PATCH .../documents/many/update` refuse an empty filter (`{}`) with `400` (error code 4003), because it matches every document. Send the query parameter `matchAll=true` if
all documents are meant.

An empty list for `PUT .../documents/many/insert` answers `400`, a duplicate `_id` answers `409`.

## Lucene filters
The `filter` parameter of `GET .../documents` is a Lucene query, also for the count, the export, the search in a body, the aggregation, update and delete many, and the copy of a collection. A blank filter is no filter. A filter that cannot be parsed or converted answers `400` with the reason in the `x-error-additional-info` header. Fuzzy (`city:plain~`) and regular expression (`city:/pl.*/`) queries are not supported and answer `400`. A boost (`city:plain^2`) filters like the term without it.

| Filter | Finds |
|---|---|
| `name:Jo*` | names that start with `Jo`, the case counts. The prefix uses an index on the field. With the query parameter `filterCaseInsensitive=true` also `john`, without the bounds of the index. |
| `n:1*`, `n:2?` | numbers by their decimal text and texts, `10` and `"1a"`. This cannot use an index, a range (`n:[10 TO 19]`) can. |
| `_id:6ad7*` | an `ObjectId` by its hex text, and texts |
| `note:"a*c"` | exactly the text `a*c`, a quoted `*` is no wildcard |
| `zip:"12345"` | the number and the text |
| `d:2024-06-15` | exactly the start of the day |
| `d:[2024-06-01 TO 2024-06-15]`, `d:<=2024-06-15` | the whole 15th of June is included |

A date without `Z` or an offset is read in the time zone `FILTER_TIME_ZONE` (`UTC` by default), an IANA name like `Europe/Berlin` or an offset like `+05:30`. Only a full date is a date, `2024-06` stays text.

On the collections of the users and the configurations, wildcards only match texts.

## Aggregation
`POST .../aggregate` takes stages as `{"stage": "match", "value": {...}}`, the value is any JSON value.

- Operators that run JavaScript on the database server or write to collections are refused with `403`, anywhere in the pipeline (also in `$project`, `$addFields`, `$group`, `$match`, `$lookup` and `$facet`).
  The list is configured with [`AGGREGATION_STAGES_DENIED`](../config/environment-db.md#aggregation), the default is `$function`, `$accumulator`, `$where`, `$out`, `$merge`, `$currentOp`, `$listSessions`, `$collStats` and `$indexStats`. The statistics stages are denied because their result contains the address of the database server (`host`) and the namespace (`ns`); the usage of the indexes is available from `GET .../index/stats`. A deployment that saved its own list keeps it, add the two stages to it.
- `$lookup`, `$unionWith` and `$graphLookup` read other collections: the user needs the read grant for each of them, otherwise the answer is `403`. The collection of a stage is in the database of the collection of
  the request (`geodata:locations` with `from: "accounts"` reads `geodata:accounts`). A reference to a collection of another database (`{"db": ..., "coll": ...}`) is not supported.

The three rules and their errors (the code is in the header `x-error-code`):

| Rule | Status | `x-error-code` |
|---|---|---|
| An operator of the denied list anywhere in the value tree (stage name, nested pipeline, expression) | `403` | `4031` |
| A collection read by `$lookup.from`, `$graphLookup.from` or `$unionWith` (also nested) without the read grant of the user | `403` | `4032` |
| A stage that reads another database (`from` as `{"db": ..., "coll": ...}`) | `403` | `4032` |

The stage name is accepted with and without `$`. There is no other enforcement: what these rules let through is MongoDB's own behaviour.

A UI that wants to hide stages the server refuses reads the effective list from `GET /system/capabilities` (`aggregationStagesDenied`, see [System capabilities](#system-capabilities)) instead of keeping its own: it follows `AGGREGATION_STAGES_DENIED` of the deployment. The list does not say anything about the grants of `$lookup` collections, those are answered per request.

## Aggregation by local time
The route has no timezone parameter (a pipeline is generic); the convention is the `timezone` option of the date operators inside the pipeline. The database computes the buckets, dates are stored and returned in UTC. `timezone` is an IANA name (`Europe/Berlin`) or an offset (`+02:00`); `$dateTrunc` needs MongoDB 5.0 or later, 6.0 is the supported minimum.

A histogram per day in Berlin time:
```json
[
  { "stage": "group", "value": { "_id": { "$dateToString": { "format": "%Y-%m-%d", "date": "$createdAt", "timezone": "Europe/Berlin" } }, "n": { "$sum": 1 } } },
  { "stage": "sort", "value": { "_id": 1 } }
]
```
Per hour use `"format": "%Y-%m-%dT%H:00"`, or `$dateTrunc` with `"unit": "hour"` when the bucket should stay a date.

A named zone follows the daylight saving time, an offset does not: on 2026-03-29 (Berlin changes from UTC+1 to UTC+2 at 01:00 UTC) the documents at `00:30Z` and `23:30Z` are both on 2026-03-29 in UTC, but on 2026-03-29 and 2026-03-30 in `Europe/Berlin`. Dates in a request body are the same moment as ISO instant or as `{"$date": ...}`, so both land in the same bucket.

## Tokens
`GET /auth/token/refresh` issues a new token. The bearer token that was used for the call stays valid for a grace period (`AUTH_REFRESH_GRACE_DURATION`, default 60 seconds, for concurrent requests) and is
invalid afterwards. A call with basic auth or an API key has no bearer token and revokes nothing.

The token only identifies the user: its claims are `user` and `isAdmin` (plus `exp`, `iat`, `jti` and `iss`). It does not contain the API key, the roles or the grants, so its size does not grow with the grants of the user (browsers drop cookies over about 4 KB, proxies often limit headers to about 8 KB). The server resolves roles and grants itself on every request. `/auth/profile` returns the roles and grants, `/auth/permissions` returns what the user may do.

Changes to a user apply to the tokens that are already issued (`mongo` auth handler):
- a new password revokes all tokens of the user. `PATCH /auth/profile/password` keeps the bearer token that was used for the call, so the user stays logged in and the other sessions end.
- deleting a user revokes all tokens of the user.
- new roles and a new API key apply to the existing tokens right away. Changed grants of a role always did, the server reads the roles on every check.

A user holds at most 100 tokens (`AUTH_TOKENS_MAX_PER_USER`). A login or refresh over the limit ends the oldest token of the user. The token that a refresh replaces does not count, so a refresh does not log out another client.

With `AUTH_CACHE_DB` and several server instances, the other instances keep their in-memory copy of a token for up to 15 seconds (`AUTH_REVALIDATE_DURATION`). Then they read the token and its user (roles, `disabled`) from the database again.

The configurations are kept in the memory for 15 seconds. An update counts at once on the instance that answers it, and after this time on the others.

A user with `disabled: true` gets 401 with the code 4013 for a login and for every request, also with a token or an API key. An administrator can set the field when the user is added (`PUT /admin/users`).

The token database (`AUTH_CACHE_DB`) holds the SHA-256 of each token, not the token, so reading the collection does not give usable tokens. Entries of versions before 1.9.2 hold the token itself and are not accepted any more, their users have to log in again.

## Passwords and API keys
With the `mongo` auth handler the server stores passwords as salted scrypt hashes and API keys as their SHA-256, in the same format as `nuxt-mongocamp-server`.
- Hashes of older versions (SHA-256 without a salt) are accepted and replaced at the next login.
- Plain API keys of older versions are replaced by their hash when the server starts. The keys stay valid.
- An API key is only returned when it is generated. `apiKey` of a user or profile is empty afterwards.
- `PATCH /auth/profile/password` and `PATCH /auth/profile/apikey` need the current password in the field `currentPassword`: 400 without it, 401 if it is wrong. The routes for admins do not need it.

- After 10 failed logins of a user from one address in 15 minutes the server answers 429 with the header `Retry-After` (`RATE_LIMIT_LOGIN`). Behind a reverse proxy (Kubernetes, Coolify) set `RATE_LIMIT_TRUSTED_PROXY_COUNT` to the number of proxies. With several instances set `RATE_LIMIT_STORE=mongo`, otherwise each instance counts for itself.
- A login lasts at most 30 days (`AUTH_SESSION_MAX_DURATION`), however often the token is refreshed.
- The last administrator cannot be deleted or lose the rights, neither by a change of the user nor of the role (`409`).
- The routes for documents never answer `password`, `apiKey` and `apiKeyHash` of the users collection and `value` of the configuration collection. A filter, sort or distinct on these fields is a `400`. `$lookup`, `$graphLookup` and `$unionWith` on these collections are a `403`, also for administrators.

::: warning
An older server cannot check the new hashes. Back up the users collection before the upgrade if you may have to go back.
:::

## Permissions

`GET /auth/permissions` returns what the logged in user may do, resolved by the server with the same matching that protects the routes (exact names, the `*` wildcard, admins may do everything):

```json
[{ "name": "accounts", "read": true, "write": true, "administrate": false }]
```

Without a parameter only the collections of the default database with at least one right are listed. With `?collection=name` exactly that collection is answered, also when the user has no right (all flags `false`). The collection lists (`GET /mongodb/collections`, `GET /mongodb/databases/{db}/collections`) use the same matching, so a collection that is listed can be opened.

## Counting documents

`GET /mongodb/collections/{name}/documents/count?filter=` returns `{ "count": n }` for the documents that match the Lucene filter (all documents without a filter). It needs the read grant and uses the same filter parser as the list, so an invalid filter is a 400. The path `documents/count` belongs to this route: a document whose `_id` is the string `count` cannot be fetched with `GET .../documents/count` any more, use the list with `filter=_id:count` or the find route.

The lists of documents and files have the exact number of all matching elements and pages in the headers `x-pagination-count-rows` and `x-pagination-count-pages`. With `count=none` the database does not count and the two headers are missing, that makes a page of a large collection much faster.

The count works for every filter of a list, also with `$near`, `$nearSphere` and an allowed `$where`. For these three the database command `count` is used, which can count too many documents in a sharded cluster (orphaned documents).

## Pages of large collections

With `page` the database reads and skips everything before the page, so a page far back is slow. With the query parameter `after` every page is as fast as the first one, if an index fits the sort. It works for the lists and the search of documents and files.

1. Send the first request with an empty `after`: `GET .../documents?after=&rowsPerPage=100&sort=name`.
2. The header `x-pagination-next` of the answer has the text for the next request: `after=<text>`. It is missing on the last page.

- Send the same filter and sort with every request, another sort is a `400`. `after` and `page` together are a `400`.
- The server adds `_id` to the sort, so elements with the same values are neither lost nor sent twice. A document that is inserted before the position while you read is not in the later pages.
- The values of a sort field should have one type. Documents with a list in a sort field are not paged correctly.
- With `count=none` the database does not count for every page.

## Operators in filters

A filter can use every operator that MongoDB supports, except for the denied ones: `$where`, `$function` and `$accumulator` run JavaScript on the database server and are refused with `403` (code `4031`) by default. [`FILTER_OPERATORS_DENIED`](../config/environment-db.md#filters-and-time-limits) changes the list, a client reads it from `filterOperatorsDenied` of the [system capabilities](#system-capabilities). Often `$expr` does the same without JavaScript and much faster.

The database stops a read that takes longer than `QUERY_MAX_TIME` (`60s`), the answer is `503` with the code `5033`.

## Update and delete by filter string

`PATCH .../documents/many/update` and `DELETE .../documents/many/delete` accept the Lucene filter of the list as query parameter `filter`, as an alternative to the MongoDB filter of the request body (send `{}` as the body of a delete). Use only one of them: both together answer 400 with code `4004`, because a filter that is silently ignored would touch more documents than intended. A filter string that matches no document changes nothing, an empty filter still needs `matchAll=true` (code `4003`). Both operations read the matching documents for the events, see [Limits](#limits) for very large matches.

## Missing grants

A user who is logged in but has no grant for a collection, a bucket or an admin route is refused with `403`, the error code `4011` and a message (`user not authorized for collection`, `... for bucket`, `... for request`). A missing or invalid token is always `401`.

Version 1.x answered `401` for a missing grant as well, so a client such as the UI cleared the session of a user who only lacked one grant. `AUTH_GRANT_DENIED_STATUS=401` brings that back, any other value is `403`. The setting is stored in the database: a stored `401` of 1.x is replaced by `403` at the start. If you want to keep `401`, set the environment variable or update the setting once after the upgrade.

## Resources that do not exist

A resource that does not exist is answered with `404`. Version 1.x answered some of these requests with `200`:

| Request | 1.x | now |
|---|---|---|
| collection: `GET`, `/fields`, `/fields/detail`, `/schema`, `/schema/analysis`, `/index/stats`, `DELETE`, `DELETE .../clear` | zeros, `[]`, `true` | 404 |
| one document: `DELETE`, `PATCH`, `PATCH .../partial` | counts 0 | 404 |
| bucket: `GET`, `DELETE`, `DELETE .../clear` | zeros, `true` | 404 |
| file: `DELETE .../files/{id}` | `deletedCount: 0` | 404 |
| index: `GET` and `DELETE .../index/{name}` | `null`, depends on the version of MongoDB | 404, code `27` |
| database: `DELETE` | `true` | 404 |
| database: `GET .../databases/{name}/collections` | `[]` | 404 for administrators, `[]` for everyone else |
| user, role, job: `DELETE` | `false` | 404 |
| configuration: `GET` | `null` | 404 |
| configuration: `PATCH` | `false` | 404 for an unknown key, 400 if it is read at the start only or set by the environment |

The grant is checked first: a user without a grant gets the same `403` whether or not the collection exists. The list of the documents of a missing collection is still an empty list.

## Values of the configurations

- The values that can contain secrets (`AUTH_SECRET`, `CONNECTION_PASSWORD`, `AUTH_USERS`, `HTTP_CLIENT_HEADERS`, `PLUGINS_MAVEN_REPOSITORIES`, `PLUGINS_URLS`) are answered as `********`. This mask is refused as a new value.
- `PATCH /system/configurations/{key}` checks the type: a value that does not fit is a `400`. A number and a boolean are also accepted as text (`"32"`, `"true"`).

## Invalid ids and durations

An invalid id of a file and an invalid expiration of an index are a `400`, version 1.x answered `500`.

## Jobs

The cron expression of a job has one of two formats. A `?` decides which one it is:

| Format | Example | Days of the week |
|---|---|---|
| without `?`: 5 fields, 6 with the seconds in front, 7 with the year at the end, or `@hourly`, `@daily`, `@weekly`, `@monthly`, `@yearly` | `30 2 * * 1-5` | `0` and `7` are Sunday, `1` is Monday |
| with `?`: Quartz | `0 30 2 ? * 2-6` | `1` is Sunday, `2` is Monday |

The first format is the one of `nuxt-mongocamp-server`. There a `?` means the same as `*`, so do not use it for jobs of both servers. A day of the month and a day of the week in one expression (`0 0 13 * 5`) are refused, use two jobs.

An invalid expression is a `400`. A `PATCH` that is refused (expression, class or a name that is taken) leaves the job as it was.

## Errors of the database

A request that the database refuses because of its content is answered with the status that fits, the `code` is the error code of the database (also in the header `x-error-code`) and the message does not contain the address of the server:

| Status | Cases |
|---|---|
| `400` | an invalid pipeline (unknown stage, `$unwind` without `$`, `$limit` that is not a number, `$group` without `_id`, unknown operator), an empty field name in `sort` or `projection`, an index without keys, dropping the index of `_id` |
| `404` | the database reports that an index or a collection does not exist (whether it does that for dropping an index that does not exist depends on the database, some versions answer with success) |
| `409` | a duplicate key, also when a unique index is created over duplicate data, an index that conflicts with an existing one |
| `500` | everything else, for example a database that shuts down or a lost connection |

The status is derived from the error code of the database, so a case that is not listed stays a `500` until its code is known to be a mistake of the client.

The messages of these errors do not name the database, the collection, the id of an index build or the values of a duplicate key: `E11000 duplicate key error collection: shop.customers index: email_1 dup key: { email: "a@b.c" }` is answered as `E11000 duplicate key error, index: email_1`.

## Index usage

`GET /mongodb/collections/{name}/index/stats` (administrate grant) returns how often every index was used since the counting started, without the address of the database server:

```json
[{ "name": "email_1", "key": { "email": 1 }, "ops": 42, "since": "2026-11-05T08:00:00Z" }]
```

The details of the collection (`GET /mongodb/collections/{name}?includeDetails=true`) do not contain `host`, `ns` and `localTime` any more.

## Search in the request body

`POST /mongodb/collections/{name}/documents/search` is the list of documents with the parameters in the request body, for filters that do not fit in a URL: the server refuses a URL of more than 2048 characters before the request is handled (`414`, without CORS headers, so a browser reports a network error).

```json
{ "filter": "name:John AND age:[18 TO 65]", "sort": ["-age"], "projection": ["name", "age"] }
```

`filter` is a Lucene query like in the list, `sort` and `projection` are lists of field names like the query parameters (a leading `-` sorts descending), `rowsPerPage` and `page` are query parameters. The answer and the `x-pagination-*` headers are the same as for the list, an invalid filter is a `400` with code `4001` and the reason in `x-error-additional-info`. The route `POST .../documents` with a MongoDB filter in the body stays as it is.

## Aggregation with a filter

`POST /mongodb/collections/{name}/aggregate?filter=` takes the Lucene filter of the list and puts it in front of the pipeline as a `$match` stage, so the aggregation works on exactly the documents that the list shows (and the database can use an index for it). The filter is converted like the filter of the list (`_id`, dates), an invalid filter is a `400`, the read grant of the collection applies as before.

A pipeline that has to start with a special stage (`$geoNear`, `$search`, `$searchMeta`, `$vectorSearch`, `$documents`) cannot get a stage in front of it: with a filter it is refused with `400` and code `4005`, put the conditions into the stage itself (`query` of `$geoNear`). The count of the pagination headers is the count of the result of the filtered pipeline.

## Insert many without stopping at the first error

`PUT /mongodb/collections/{name}/documents/many/insert?ordered=false` stores every document that can be stored and lists the others, so that a retry can send exactly these:

```json
{
  "wasAcknowledged": true,
  "insertedIds": ["u1", "u3", "u5"],
  "insertedCount": 3,
  "errors": [{ "index": 1, "code": 11000, "message": "E11000 duplicate key error, index: _id_" }]
}
```

`index` is the position of the document in the request, `code` the error code of the database. Documents without an `_id` get an ObjectId from the server, so that `insertedIds` is complete. With `ordered=true` (the default) nothing changes: the insert stops at the first document that fails, a duplicate key is a `409`, the documents before it are stored. `insertedCount` and `errors` (empty) are part of that answer too.

## Information of all collections

`GET /mongodb/collections/info` returns the numbers of all collections of the default database (or of the database in `?database=`) that the user may read in one request, instead of one `GET /mongodb/collections/{name}` per collection:

```json
[{ "name": "accounts", "collectionType": "Standard", "count": 1000, "size": 480000, "storageSize": 215000, "avgObjSize": 480, "nindexes": 1, "totalIndexSize": 36000, "available": true }]
```

With `?name=a&name=b` only these collections are given (a collection that the user may not read is never given). A collection without statistics, for example a view, is listed with `available: false` and zeros. The database is asked once per collection, eight at the same time, so on a server with very many collections restrict the answer with `name`. A collection with the name `info` is shadowed for `GET /mongodb/collections/info`, its information is available with the other routes of the collection.

With `?database=geodata` the collections of that database are given, with their full names (`geodata:locations`, the form that every other route takes in its path); the read grant is the one of the full name, so a user needs a grant on `geodata:locations`. `name` then filters the names inside that database (`locations` or `geodata:locations`). The default database by its name is the same as no `database`. A database that does not exist is `404` (`database not found`) for an administrator and an empty list for every other user: they cannot find out which databases exist.

## Fields with types

`GET /mongodb/collections/{name}/fields/detail?sampleSize=&depth=` returns all fields as a flat list, one entry per path, with the types of the values and how often every type was found in the analysed documents:

```json
[
  { "path": "address", "types": [{ "type": "object", "count": 20 }] },
  { "path": "address.city", "types": [{ "type": "string", "count": 20 }] },
  { "path": "age", "types": [{ "type": "long", "count": 15 }, { "type": "string", "count": 5 }] },
  { "path": "tags[]", "types": [{ "type": "string", "count": 40 }] }
]
```

The elements of an array are the path with `[]` (`tags[]`), the type names are the ones of the database (`$type`). `sampleSize` is 1000 by default (`0` for all documents, also on `/fields`, `/schema` and `/schema/analysis`), the analysis of a big collection with a greater sample is more exact and slower. `depth` (default 3) limits how deep objects are followed. `GET .../schema/analysis` returned `percentageOfAnalysed` as 0 for every sample that is smaller than the collection (an integer division), it is the share now (`0.25` for 5 of 20 documents).

## Indices with details

`GET /mongodb/collections/{name}/index/details` (administrate grant) lists the indices as the database reports them. The older `GET .../index` returns the keys as a map without a reliable order and a text index with the internal keys `_fts` and `_ftsx`.

```json
[
  { "name": "compound", "keys": [{ "field": "c", "direction": "1" }, { "field": "b", "direction": "-1" }], "unique": false, "sparse": false, "hidden": false, "version": 2 },
  { "name": "texts", "keys": [{ "field": "title", "direction": "text" }, { "field": "body", "direction": "text" }], "weights": { "title": 10, "body": 1 }, "defaultLanguage": "german" }
]
```

`keys` is in the order of the index (the order of a compound index matters), `direction` is `1` or `-1` for a sorted key, otherwise the type of the key (`text`, `2dsphere`, `2d`, `hashed`). A text index lists its fields, `weights` has their weight. Also given when the index has them: `partialFilterExpression`, `collation`, `defaultLanguage`, `expireAfterSeconds`. An index with the name `details` is not reachable by name with `GET .../index/{indexName}`.

## Creating indices

`PUT /mongodb/collections/{name}/index` takes the keys of the index as `orderedKeys`, a list in the order of the index. `direction` is `1`, `-1` or the type of the key (`text`, `2dsphere`, `2d`, `hashed`), so a compound index with several text fields is possible:

```json
{
  "orderedKeys": [{ "field": "category", "direction": "1" }, { "field": "title", "direction": "text" }, { "field": "body", "direction": "text" }],
  "indexOptionsRequest": { "name": "texts", "weights": { "title": 5, "body": 1 }, "defaultLanguage": "german" }
}
```

The map `keys` (`{"a": 1, "b": -1}`) of the older versions still works, send one of both (both is a `400`). The options have `sparse`, `hidden`, `partialFilterExpression`, `weights` and `collation` (`locale` is required, also `strength`, `caseLevel`, `caseFirst`, `numericOrdering`, `alternate`, `maxVariable`, `backwards`, `normalization`) besides the older ones. A request that cannot be an index is a `400` with code `4006` and nothing is created: no key, a direction that is not allowed (`{"z": 5}` used to create the index `z_5`), a field twice, an unknown collation option. A combination that only the database knows to be wrong (`sparse` together with `partialFilterExpression`) is answered by the database, also as `400`.

## Renaming a collection

`POST /mongodb/collections/{name}/rename` renames a collection in the database, with its documents and indices:

```json
{ "target": "customers2024", "dropTarget": false }
```

- The target is a name in the database of the collection (`geodata:places` for the collection `geodata:locations`), another database is refused: the database cannot rename into another one.
- The administrate grant for the collection and the write grant for the target are needed. An existing target is a `409` (code `4091`) and nothing changes, with `dropTarget` it is replaced; that needs the administrate grant for the target, too.
- A bad name is a `400` with code `4007`: empty, longer than 120 characters, with `$` or control characters, starting with `system.` or with the prefix of the server (`mc_`), ending with `.files` or `.chunks` (the collections of a bucket have their own routes), or the collection itself. The collections of the server and of a bucket cannot be renamed, either.
- A collection that does not exist is a `404`. The event `RenameCollectionEvent` is published.

## Copying a collection

`POST /mongodb/collections/{name}/copy` copies a collection in the database. Nothing is read into the server and the aggregation stage `$out`, which the aggregation route refuses, is not opened for the clients:

```json
{ "target": "customersBackup", "filter": "country:DE", "withIndexes": true, "dropTarget": false }
```

- `filter` is a Lucene filter like in the list, only the matching documents are copied (a filter without a match gives an empty collection). `withIndexes` (default true) creates the indices of the collection for the copy again, also text indices, unique, partial and expiring ones and collations.
- The read grant for the collection and the write grant for the target are needed, the target is a name in the database of the collection. An existing target is a `409` (code `4091`), with `dropTarget` it is replaced; that needs the administrate grant for the target, too. The rules for the names are the ones of the rename (`400`, code `4007`), a collection that does not exist is a `404`.
- The copy is made in a temporary collection and renamed to the target at the end: a target that is replaced is only touched when the copy is complete, a failure leaves it as it was and the temporary collection is dropped. The answer is `{ "name": ..., "count": ..., "indexes": ... }`.
- The copy runs in the request, a big collection takes its time (the HTTP timeout of the client applies). The event `CopyCollectionEvent` is published.

## Extended JSON wrappers in a request body

A JSON body only knows strings, numbers, booleans, lists and objects. A value gets its BSON type with the MongoDB Extended JSON wrapper, in documents (insert, update), nested in objects and lists, in the values of a filter (`$in`, `$gt`, ...) and as `_id`:

| Wrapper | Stored as |
|---|---|
| `{"$date": "2024-06-15T12:00:00Z"}` | date (also epoch milliseconds or `{"$numberLong": ...}` as value) |
| `{"$numberLong": "9007199254740993"}` | 64 bit integer |
| `{"$numberInt": "5"}` | 32 bit integer |
| `{"$numberDouble": "1.5"}` | double (`"NaN"`, `"Infinity"`, `"-Infinity"` are allowed) |
| `{"$numberDecimal": "10.25"}` | decimal128 |
| `{"$oid": "507f1f77bcf86cd799439011"}` | ObjectId |
| `{"$binary": {"base64": "AQID", "subType": "00"}}` | binary with the sub type (hexadecimal, one byte) |
| `{"$uuid": "123e4567-e89b-12d3-a456-426614174000"}` | binary of the sub type 4 |
| `{"$timestamp": {"t": 1700000000, "i": 1}}` | timestamp (internal type of the database) |
| `{"$regularExpression": {"pattern": "^a", "options": "i"}}` | regular expression |
| `{"$minKey": 1}`, `{"$maxKey": 1}` | the smallest and the greatest value of the sort order |

Only an object with exactly one of these keys is a wrapper, any other object is a document (before, all of them except `$date` and `$numberLong` were stored as objects with the wrapper as key). A wrapper with a content that is not valid (`{"$numberInt": "12.5"}`, `{"$oid": "xyz"}`, a timestamp without `i`) is a `400` that names the key, nothing is stored. The wrappers are read in documents and filters, not in the pipeline of an aggregation.

## Typed reads: extendedJson

The routes that return documents (`GET .../documents`, `POST .../documents`, `POST .../documents/search`, `GET .../documents/{id}` and `POST .../aggregate`) return them as MongoDB Extended JSON, the types of the values are explicit. The query parameter `extendedJson` is `relaxed` (the default), `canonical` or `plain`:

::: warning
Version 1.x returned the format `plain` without the parameter: an ObjectId and a date as text, every number as number. Clients that need it send `extendedJson=plain`.
:::

| | `relaxed` | `canonical` |
|---|---|---|
| 32 bit integer | `5` | `{"$numberInt": "5"}` |
| 64 bit integer | `5`, beyond 2^53 `{"$numberLong": "9007199254740993"}` | `{"$numberLong": "9007199254740993"}` |
| double | `1.5` (a whole number like `2.0` is `2`) | `{"$numberDouble": "2.0"}` |
| decimal | `{"$numberDecimal": "10.25"}` | the same |
| date | `{"$date": "2024-06-15T12:00:00Z"}` | `{"$date": {"$numberLong": "1718452800000"}}` |
| ObjectId (also `_id`) | `{"$oid": "..."}` | the same |
| binary, timestamp, regular expression, min and max key | wrappers | the same |

Distinct values, file information, index and status answers and the ids of insert and update responses are not changed, their ids are texts.

A text that looks like an ISO-8601 instant is `{"$string": "2024-06-15T12:00:00Z"}` in both modes: a plain ISO string in a request body is read as a date, so what is read can be sent back unchanged. **What canonical returns can be written as it is** (insert or update), the document in the database has the same types. Another value of `extendedJson` is a `400`.

### A text that looks like a date

A plain string like `"2024-06-15T12:00:00Z"` in a request body is stored as a date (see above). To store it as a text, send it as `{"$string": "2024-06-15T12:00:00Z"}`, also in a list, a nested object or a filter (`{"title": {"$string": "..."}}` finds the text). The value of `$string` has to be a text (`400` otherwise).

### Search without sort and projection

In the request body of `POST .../documents/search` every field is optional (`{"filter": "name:John"}` is enough). A request that sends all three works as before.

## Download of files

`GET /mongodb/buckets/{bucketName}/files/{fileId}/file` can send a part of a file, to go on with a download or to jump in a video.

| Header of the request | Answer |
|---|---|
| `Range: bytes=0-1023`, `bytes=1024-` or `bytes=-500` (the last 500 bytes) | `206` with the bytes and `Content-Range` |
| `Range` behind the end of the file | `416`, `Content-Range` has the length of the file |
| `Range` with several parts, or one that is not valid | `200` with the whole file |
| `Range` and `If-Range` with the `ETag` of an earlier answer | `206` if the file is the same, otherwise `200` with the whole file |
| `If-None-Match` with the `ETag` of an earlier answer | `304` without content if the file is the same |

The `ETag` belongs to the content and the name of a file, another name changes it.

### Signed links
`POST /mongodb/buckets/{bucketName}/files/{fileId}/link` makes a link that downloads this one file **without a login** until it expires, for an `<img>`, a mail or another service. It needs the read grant on the bucket.

```json
{ "token": "eyJi...", "url": "/files/signed/eyJi...", "expiresAt": "2026-12-26T13:00:00Z" }
```

- The body is optional: `{"expiresIn": 600}` in seconds or `{"expiresIn": "2h"}`, default one hour, at most `FILE_LINK_MAX_DURATION` (7 days).
- `url` is the path on this server. The download knows `Range` and `If-None-Match` like the one with a login.
- A changed or revoked link answers `403` (code `4034`), an expired one `410` (code `4101`), a deleted file `404`.
- `DELETE /mongodb/buckets/{bucketName}/links` ends all links of the bucket at once and needs the administrate right. A new `AUTH_SECRET` ends all links of the server.
- The server does not write the token to its log, a proxy in front of it may do so.

::: warning
Whoever has the link can download the file, also after the user who made it was deleted or lost the grant. Keep the time short and revoke the links of the bucket if one got into the wrong hands.
:::

## Export

`GET /mongodb/collections/{name}/documents/export` downloads the documents of a collection (read grant). The answer is a stream: every document is written when the database delivers it, so the size of the collection does not matter for the memory of the server, and a client that stops reading stops the export.

| Parameter | |
|---|---|
| `format` | `ndjson` (default, one JSON document per line), `json` (one array, `[]` for an empty collection) or `csv` |
| `filter` | a Lucene filter like in the list |
| `sort`, `limit` | sorting like in the list (`-field` descending), the greatest number of documents |
| `projection` | the fields to export, for `csv` the columns in this order |
| `escapeFormulas` | only for `csv`: a text that starts with `=`, `+`, `-` or `@` and is no number gets a leading apostrophe, so that a spreadsheet does not run it as a formula. `false` exports it unchanged |
| `extendedJson` | `relaxed`, `canonical` or `plain` (see above), by default `relaxed` for `ndjson` and `json` and `plain` for `csv` |

The header `Content-Disposition: attachment; filename="name.ndjson"` names the file. In `csv` the first line is the header, the next lines end with `\r\n`; a cell with a comma, a quote or a line break is in quotes (quotes doubled), `null` is an empty cell, nested objects and lists are JSON text. Without `projection` the columns are the fields of the first 1000 documents (`_id` first), a field that only later documents have is not a column: name the columns with `projection` for such a collection.

A wrong `format`, `filter`, `limit` or `extendedJson` is a `400` before anything is written. A failure while the stream is running (the database goes away) can only end the stream: the status `200` is sent by then, so a client has to check that a `json` export ends with `]` or count the lines.

## Import

`POST /mongodb/collections/{name}/documents/import` (write grant) stores the documents of the request body, one JSON document per line (NDJSON, the format that the export writes). The body is read as a stream, the memory of the server does not depend on its size.

```
{"_id": "a", "n": 1}
{"_id": {"$numberInt": "7"}, "when": "2024-06-15T12:00:00Z", "text": {"$string": "2024-06-15T12:00:00Z"}}
```

- A line is read like a document in the body of an insert: Extended JSON wrappers, dates and `$string` work, a document without an `_id` gets an ObjectId. A blank line is skipped, a line ends with LF or CRLF, the last line needs no line break. What canonical export (`extendedJson=canonical`) writes can be imported and gives documents with the same types.
- The documents are stored in batches of 1000 without ordering: a line that cannot be stored (not JSON, not an object, a wrapper with a content that is not valid, a duplicate key) does not stop the others. The answer counts and names what failed:

```json
{
  "read": 4, "inserted": 3, "failed": 1,
  "errors": [{ "index": 5, "code": 4008, "message": "the line is not valid JSON: ..." }],
  "errorsTruncated": false
}
```

`index` is the number of the line (1 based, blank lines are counted, so it is the line of the file), `code` is `4008` for a line that is not a document or the error code of the database (`11000` for a duplicate key, without database and collection in the message). At most 1000 errors are listed (`errorsTruncated`), `failed` is always the number of all.
- The size of the body is limited by the configuration `IMPORT_MAX_BYTES` (default 1 GiB, read for every request): above it the answer is `413` and what was stored before stays stored. The server has no request timeout, and the 8 MB limit does not apply to the import. A line can be 17 MB at most (`400` for a longer one).
- A failure that is not a bad line (the database goes away) ends the import with an error, the batches before it are stored: an import is not a transaction. The event `CreateDocumentEvent` is published for every batch with the ids that were stored.

## System information
`GET /system/info` (administrators only) answers the version of the MongoDB server the server is connected to: `{"mongoDbVersion": "7.0.5", "mongoDbVersionArray": [7, 0, 5, 0]}`. The version is read with the `buildInfo` command and kept for an hour. It is not part of the public `GET /version`, which answers without a login.
MongoDB 6.0 and later is supported, see [Getting started](/guide/getting-started).

## System statistics
`GET /system/stats` (administrators only) answers the numbers of the database server for a server overview:

```json
{ "uptimeSeconds": 86400, "connections": { "current": 12, "available": 838848, "totalCreated": 340 }, "opcounters": { "insert": 10, "query": 200, "update": 5, "delete": 1, "getmore": 0, "command": 4000 }, "partial": false }
```

The operation counters are totals since the start of the database server: a client computes rates from two reads. A server that is part of a replica set also gives `replicaSet` (`name`, `state` of the member that answered, `memberCount`, `healthyMembers`). The answer has no host names and no addresses.
When the database user of the server is not allowed to read the server status (it needs the role `clusterMonitor`) the answer is `partial: true` and has no `uptimeSeconds`, `connections` and `opcounters`.

## System capabilities
`GET /system/capabilities` (every logged in user) tells a client what the server can do, so that it adapts to the version it talks to:

```json
{ "serverVersion": "1.9.0", "mongoDbMajor": 7, "features": ["permissions", "count", "export", "import"], "limits": { "importMaxBytes": 1073741824, "grantDeniedStatus": 403 }, "aggregationStagesDenied": ["$accumulator", "$function", "$out"], "filterOperatorsDenied": ["$accumulator", "$function", "$where"] }
```

`features` names the features of this server (`export`, `import`, `collectionCopy`, `collectionRename`, `fieldsDetail`, `indexDetails`, `extendedJsonRead`, `systemStats`, ...). A server that has no `/system/capabilities` route (a `404`) is an older version, a client takes the feature set of that version.
`limits` are the settings that change what a client can do: `importMaxBytes` (`IMPORT_MAX_BYTES`) and `grantDeniedStatus`, the status of a request without the grant (`AUTH_GRANT_DENIED_STATUS`, `401` or `403`). `aggregationStagesDenied` is the list of operators that an aggregation refuses (`AGGREGATION_STAGES_DENIED`): a client that keeps its own list of dangerous stages can use this one. `filterOperatorsDenied` is the same for filters (`FILTER_OPERATORS_DENIED`).
`mongoDbMajor` is the major version of MongoDB and is not given when the database does not answer. The whole version is for administrators, see `GET /system/info`.

## Creating a collection and its options
A collection is created with the first insert or index, or explicitly with `PUT /mongodb/collections/{name}` (`PUT /mongodb/collections/geodata:name` in another database). The administrate grant for the name is needed. Without a body an empty collection is created, the body can have these options (all optional):

```json
{
  "capped": true, "sizeInBytes": 1048576, "maxDocuments": 1000,
  "validator": { "$jsonSchema": { "bsonType": "object", "required": ["name"], "properties": { "name": { "bsonType": "string" } } } },
  "validationLevel": "strict", "validationAction": "error",
  "collation": { "locale": "en", "strength": 2 }
}
```

- A **capped** collection needs `sizeInBytes` (it keeps the newest documents); `sizeInBytes` and `maxDocuments` are only for a capped collection.
- `validator` is a MongoDB query or `$jsonSchema`; `validationLevel` is `off`, `moderate` or `strict` (database default `strict`), `validationAction` is `error` or `warn` (default `error`). A document that the validator refuses is `400` (code of the database 121) and the message does not contain the values of the document.
- `collation` supports `locale`, `strength` (1 to 5), `caseLevel` and `numericOrdering`.
- An existing collection is `409` (code `4091`); a name that is empty, longer than 120 characters, contains `$` or control characters, is a system collection, has the prefix of the server or is a collection of a bucket is `400` (code `4007`); options that do not fit are `400` (code `4009`).

`GET /mongodb/collections/{name}/options` (read grant) answers the options of a collection in the same form (`404` for a collection that does not exist). `PATCH /mongodb/collections/{name}/options` (administrate grant) changes `validator`, `validationLevel` and `validationAction` with `collMod` and answers the options after the change; `capped`, `sizeInBytes`, `maxDocuments` and `collation` cannot be changed after the creation (`400`).

