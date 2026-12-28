# Migration to 2.0

Version 2.0 behaves like [`nuxt-mongocamp-server`](https://github.com/MongoCamp/nuxt-mongocamp-server). This page lists what changes for clients and operators of 1.x.

::: warning
Back up the users collection (`mc_users`) before the update. Passwords and API keys are stored in a new format that an older server cannot check, so there is no way back without the backup.
:::

## Before the update

1. [Back up](/guide/backup) the database, at least `mc_users`.
2. Behind a reverse proxy, set [`RATE_LIMIT_TRUSTED_PROXY_COUNT`](/config/environment-db). Otherwise all clients share one address and failed logins lock a user for everyone.
3. If filters contain dates without an offset and the server did not run in UTC, set `FILTER_TIME_ZONE`.
4. With several instances of the server, set `RATE_LIMIT_STORE=mongo`, so that they count failed logins together.
5. Adapt the clients to the changes below.

## Documents

| Change | What to do |
|---|---|
| Documents show their types: `{"$oid": "507f..."}`, `{"$date": "..."}`, `{"$numberLong": "..."}` for integers above 2^53 | Read the wrappers, or send `extendedJson=plain` for the format of 1.x. See [Typed reads](/guide/api-behaviour#typed-reads-extendedjson). |
| `409` for an id in the path that is the text of one document and the number of another one, 1.x took one of them | Use a filter with the type of the id |
| Fields of a document keep their order, also with more than four fields. The same for the fields of a `sort` | |
| A number with more than 17 digits that a double would change is stored as `Decimal128` | |
| A text in a csv export that starts with `=`, `+`, `-` or `@` gets a leading apostrophe, so that a spreadsheet does not run it | `escapeFormulas=false` exports it unchanged |

## Filters

See [Lucene filters](/guide/api-behaviour#lucene-filters).

| Change | What to do |
|---|---|
| Wildcards match the case: `name:jo*` no longer finds `John` | Send `filterCaseInsensitive=true`, for example for search boxes |
| `n:1*` also finds numbers, `_id:6ad7*` also finds an `ObjectId` | |
| A quoted `*` is no wildcard | Leave the quotes out |
| Dates without an offset are read in UTC, not in the time zone of the server process | Set `FILTER_TIME_ZONE` |
| `d:[* TO 2024-06-15]` contains the whole day | Use `d:<2024-06-15` to leave the day out |
| Partial dates (`2024-06`) are text | Use a range of full dates |
| A blank filter is no filter, 1.x answered `400` | Update and delete still need `matchAll=true` |

## Status codes

| Change | What to do |
|---|---|
| `403` for a missing grant, 1.x answered `401` | Only log out on `401`. `AUTH_GRANT_DENIED_STATUS=401` brings the old status back. |
| `404` for [resources that do not exist](/guide/api-behaviour#resources-that-do-not-exist) | Do not rely on `200` with an empty answer |
| `404` for an unknown route or method, 1.x answered `405` | |
| `400` for invalid ids of files, durations and values of configurations | |
| `429` after 10 failed logins in 15 minutes | Wait for the seconds in `Retry-After`, or change `RATE_LIMIT_LOGIN` |

## Passwords and API keys

| Change | What to do |
|---|---|
| Changing the own password or API key needs `currentPassword` | Ask the user for it |
| An API key is only returned when it is generated | Store it then |
| The operation `gnerateNewApiKeyForUser` of the OpenAPI document is named `generateNewApiKeyForUser` | Generate your client again |
| A user holds at most 100 tokens, a new one ends the oldest | Use an API key for scripts that log in often, or change `AUTH_TOKENS_MAX_PER_USER` (`0` is no limit) |
| A user with `disabled: true` cannot log in or send requests | |
| Passwords are replaced by scrypt hashes at the next login, API keys by their hash at the first start | Nothing, both stay valid |
| An API key that is given for a new user needs at least 16 characters | |
| The routes for documents do not answer secrets of `mc_users` and `mc_configuration` | Use the admin and configuration routes |
| `AUTH_SECRET`, `CONNECTION_PASSWORD`, `CONNECTION_URI`, `AUTH_USERS`, `HTTP_CLIENT_HEADERS`, `PLUGINS_MAVEN_REPOSITORIES` and `PLUGINS_URLS` are masked, also in the events for plugins | |
| A grant for `*` does not contain the collections of the server (`mc_users`, `mc_roles`, `mc_configuration` and all others with `AUTH_PREFIX`), the databases `admin`, `config` and `local` and the `system.` collections | Add a grant with the name of the collection to the roles that need it. Whoever can write `mc_roles` or `mc_users` can become an admin. |
| An empty password is refused with `400` | |
| A new password needs at least 8 characters | Nothing for the existing ones, they still work. Change `AUTH_PASSWORD_MIN_LENGTH` for another minimum |
| `429` also after 100 wrong API keys of one address, a key that was used before still works | Change `RATE_LIMIT_ADDRESS` |
| `503` with `Retry-After` for an upload or download of a file if the server has no memory for a further one after 30 seconds | Send the request again, or use `?wait=true`. More memory for the server allows more transfers at the same time |
| The sessions of versions before 1.9.2 end | A new login |
| Deleting a role removes its name from all users, a later role with the same name does not give them its rights | Give the users the new role |
| The name of a collection or bucket in a grant has to match exactly, 1.x ignored upper and lower case | Correct the names in the roles |
| A login ends after 30 days, also if its token is refreshed | A new login, or change `AUTH_SESSION_MAX_DURATION` |
| `429` also after 100 failed logins of one address, or of one user from new addresses | Change `RATE_LIMIT_ADDRESS` and `RATE_LIMIT_USER` |
| The last administrator cannot be deleted or lose the rights (`409`) | Create another one first |
| An update of `mc_users` or `mc_configuration` can only `$set` or `$unset` the masked fields, the events for plugins do not contain them | |
| API keys, the first password and `AUTH_SECRET` come from a cryptographic random generator | Generate the API keys and `AUTH_SECRET` of an older version again |

## Browsers and files

| Change | What to do |
|---|---|
| An origin that is not in `CORS_ORIGINS_ALLOWED` gets no CORS headers, 1.x answered the first allowed origin | Add all origins of your clients to the list |
| With an empty `CORS_ORIGINS_ALLOWED`, or `*` in it, every origin is allowed, but without credentials | Add the origins if the clients send cookies |
| SVG files are a download | |
| Files are sent with `Cache-Control: private`, so a shared cache does not keep them | |
| A download has an `ETag` and can send a part of the file (`Range`). The defaults of `CORS_HEADERS_ALLOWED` and `CORS_HEADERS_EXPOSED` have the headers for it | Add them if you set your own values, the defaults of 1.x are replaced at the first start |
| The header `Referer` does not count as origin any more, only `Origin` | |
| New: the [S3 plugin](/plugins/mongocamp/s3) stores files in S3 instead of GridFS | |
| New: [signed links](/guide/api-behaviour#signed-links) download a file without a login until they expire | |
| The update of the information of a file changes only the name and the metadata, dates in the metadata are stored as dates | |
| `DELETE` of a bucket and `DELETE .../clear` need the administrate grant, 1.x needed the write grant | Extend the grant of the users who do that |
| A `filter`, `sort` or `projection` for files that is no JSON is a `400`, 1.x ignored it and answered all files | |

## Configuration and plugins

| Change | What to do |
|---|---|
| The address in the request log is the one of the connection. `X-Forwarded-For` is only read with `RATE_LIMIT_TRUSTED_PROXY_COUNT` or `RATE_LIMIT_TRUSTED_PROXIES` | Set one of them behind a proxy |
| `PLUGINS_MAVEN_REPOSITORIES` are asked before the public repositories, JCenter is not asked any more | |
| Plugins and repositories need `https` | `PLUGINS_ALLOW_HTTP=true` allows `http` |
| A boolean setting accepts only `true` and `false`. 1.x took every other text (`yes`, `1`) as `false`, the server does not start with it any more | Check your variables |
| The server starts without the `PLUGINS_MODULES` if they are not loaded within 5 minutes | Change `PLUGINS_LOAD_TIMEOUT` |
| The request log and its events have the names of the query parameters, but not their values (`filter=***`) | |
| The databases `admin`, `config`, `local` and the one of the server cannot be deleted | |
| `AUTH_APIKEYLENGTH` has to be 16 to 1024, `AUTH_EXPIRING_DURATION` a finite time, `IMPORT_MAX_BYTES` and `FILE_UPLOAD_MAX_BYTES` not negative. The server does not start with another value in the environment | Correct the variable |
| A redirect of `PLUGINS_URLS` is only followed to `https`, `HTTP_CLIENT_HEADERS` are only sent to the host they are configured for | Add the headers for the second host if it needs them |
| A variable with a wrong number, time or list (it has to be JSON, `["a", "b"]`) stops the start, 1.x used `0` or an empty list | The message names the variable |
| A plugin that registers an optional setting (`Option[Boolean]`) with a text as its value gets an error, 1.x stored it as `Option[String]` | Register the value in its type |
| Functions that the server did not use are gone: `ReflectionService.scanClassPath` and `getClassListByInterfaceName`, `ClassGraphService.getClassListByInterfaceName` and `getClassesForPackage`, `SystemFileService.readJson`, `UserInformation.getGrants`, `getCollectionGrants` and `getBucketGrants`, `MongoPaginatedAggregation.countResult`, `BaseRoute.convertErrorResponseToResult` | `ReflectionService.getSubClassesList`, `UserInformation.resolvePermissions` |

## Schema of a collection

| Change | What to do |
|---|---|
| The parameter `deepth` is `depth` on `/schema` and `/schema/analysis` | Rename it, the old name is ignored |
| The parameter `sample size` is `sampleSize` on `/fields` | Rename it, the old name is ignored |
| An `ObjectId` is a `string` with a `pattern`, 1.x answered the type `objectId`, which JSON schema does not know | |
| 1000 documents are analysed by default, 1.x read the whole collection | Send `sampleSize=0` for all documents |
| `depth` is at most 8, a greater one answers `400` | |

## Paging and events

| Change | What to do |
|---|---|
| `rowsPerPage` is at most 5000, a greater one answers `400` | Read page by page, use the [export](/guide/api-behaviour#export), or change `PAGING_MAX_ROWS` |
| A page with more documents than the memory allows answers `400` (`PAGING_MAX_BYTES`), from 8 MB with a container of 512 MB | Use a smaller `rowsPerPage`, a `projection` or the export, or change `PAGING_MAX_BYTES` |
| `503` with `Retry-After` for a JSON body or a page of more than 256 KB if the server has no memory for a further one after 30 seconds | Send the request again, or use `?wait=true` to wait up to 10 minutes |
| `$where`, `$function` and `$accumulator` in a filter or a projection answer `403` | Use `$expr`, or allow them with `FILTER_OPERATORS_DENIED` |
| New: `after` and the header `x-pagination-next` read the [pages of a large collection](/guide/api-behaviour#pages-of-large-collections) without skipping | Add the header to `CORS_HEADERS_EXPOSED` if you set your own values |
| The database stops a list, a search, a count or an aggregation after 60 seconds (`503`, code `5033`), an export after one hour | Add an index, or change `QUERY_MAX_TIME` and `EXPORT_MAX_TIME` |
| `updateMany` and `deleteMany` publish several `UpdateDocumentEvent` or `DeleteDocumentEvent` if they change more than 100 documents or about 4 MiB | Plugins read `oldValues` of all `parts` and count `updateResponse` or `deleteResponse` only for `part` 1. Update all instances of a cluster together, instances of 1.x cannot read these events. |
| `UpdateUserRoleEvent` has the changed user in `updatedUserId`. New events: `CreateIndexEvent`, `DropIndexEvent`, `ExecuteJobEvent`, `ShutdownRequestedEvent` | |

## Operation

| Change | What to do |
|---|---|
| MongoDB 4.4 and 5.0 are not supported any more, 6.0 to 9.0 are tested | Upgrade MongoDB before the update |
| Several instances need their names for the events of plugins, see [Several instances](/config/environment#several-instances) | `-Djgroups.tcpping.initial_hosts=...` in `SERVER_OPTS` |
| Deleting or clearing a collection of the server (`mc_users`, `mc_jobs_*`) is a `400`, also for an admin | Use the admin routes |
| The image is made for amd64 and arm64 | On arm64 remove a `platform: linux/amd64` from your setup |
| The request logging plugin deletes entries that are older than 30 days, also the ones of 1.x | Set `REQUESTLOGGING_RETENTION` before the first start, `Inf` keeps all entries |
| The request logging plugin writes a request when it is completed, 1.x wrote it at the start with `duration` and `responseCode` -1 | |
| When it is stopped, the server refuses new requests, waits up to 10 seconds for running requests and downloads and up to 30 seconds for running jobs, 1.x ended at once | Give Docker the time: `docker stop -t 90` or `stop_grace_period: 90s` |
| A connection without any traffic for 11 minutes is closed | |
| A download is sent while it is read from the database: an incomplete file ends the connection, 1.x answered an error status | Compare the size with `Content-Length` |
| Events hold no password, password hash or api key of a user | Plugins read the user from the database |
| Several instances send their events encrypted with `AUTH_SECRET`, all of them need the same secret and version | Update all instances together |
| Unexpected errors answer `internal server error` without details | Read the log |
| The search for users and roles looks for the text, 1.x read it as regular expression | |
| The definitions in the JSON schema are in `$defs` instead of `definitions`, `$ref` is `#/$defs/Name` | Read `$defs` |
| Names of definitions in the JSON schema are `Name_1` instead of `Name}_1` | |
| A field with several types has `anyOf` in the JSON schema instead of `oneOf`, a list in it is described as a list with its elements | Read `anyOf` |
| The JSON schema only has types of the standard, for example `boolean` instead of `bool`. The type of MongoDB is in `x-bsonType` if it has no equivalent in JSON | |

## Jobs

| Change | What to do |
|---|---|
| Expressions without `?` are accepted (`30 2 * * 1-5`, `@daily`) | Nothing, expressions of Quartz still work. See [Jobs](/guide/api-behaviour#jobs) for the days of the week. |
| An invalid expression is a `400`, 1.x answered `412` | |
| A job that stopped after a short interruption of the database runs again. The first start releases all triggers that are marked as broken, once for a database | Delete a job before the update if it should not run any more |

## Docker image

| Change | What to do |
|---|---|
| The server always runs on the JVM, the native image and the CLI are gone. `MODE` has no effect | Remove `MODE` |
| There are no `-cached` images any more | Use the image without the suffix, it starts as fast |
| The heap is the memory limit of the container without 205 MB and 20 % of the limit, 512 MB without a limit | Set a memory limit, or `-Xmx` in [`SERVER_OPTS`](/config/environment) |
| The server runs as user `10001`, not as root | A mounted plugin folder has to be readable for this user, and writable for `PLUGINS_URLS`. For an existing volume: `chown -R 10001:10001` |
| The image has a health check, it asks `GET /health` | |
