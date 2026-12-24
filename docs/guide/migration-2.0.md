# Migration to 2.0

Version 2.0 behaves like [`nuxt-mongocamp-server`](https://github.com/MongoCamp/nuxt-mongocamp-server). This page lists what changes for clients and operators of 1.x.

::: warning
Back up the users collection (`mc_users`) before the update. Passwords and API keys are stored in a new format that an older server cannot check, so there is no way back without the backup.
:::

## Before the update

1. Back up the database, at least `mc_users`.
2. Behind a reverse proxy, set [`RATE_LIMIT_TRUSTED_PROXY_COUNT`](/config/environment-db). Otherwise all clients share one address and failed logins lock a user for everyone.
3. If filters contain dates without an offset and the server did not run in UTC, set `FILTER_TIME_ZONE`.
4. With several instances of the server, set `RATE_LIMIT_STORE=mongo`, so that they count failed logins together.
5. Adapt the clients to the changes below.

## Documents

| Change | What to do |
|---|---|
| Documents show their types: `{"$oid": "507f..."}`, `{"$date": "..."}`, `{"$numberLong": "..."}` for integers above 2^53 | Read the wrappers, or send `extendedJson=plain` for the format of 1.x. See [Typed reads](/guide/api-behaviour#typed-reads-extendedjson). |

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
| A user holds at most 100 tokens, a new one ends the oldest | Use an API key for scripts that log in often, or change `AUTH_TOKENS_MAX_PER_USER` (`0` is no limit) |
| A user with `disabled: true` cannot log in or send requests | |
| Passwords are replaced by scrypt hashes at the next login, API keys by their hash at the first start | Nothing, both stay valid |
| The routes for documents do not answer secrets of `mc_users` and `mc_configuration` | Use the admin and configuration routes |
| `AUTH_SECRET` and `CONNECTION_PASSWORD` are masked | |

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
| `$where`, `$function` and `$accumulator` in a filter or a projection answer `403` | Use `$expr`, or allow them with `FILTER_OPERATORS_DENIED` |
| The database stops a list, a search, a count or an aggregation after 60 seconds (`503`, code `5033`), an export after one hour | Add an index, or change `QUERY_MAX_TIME` and `EXPORT_MAX_TIME` |
| `updateMany` and `deleteMany` publish several `UpdateDocumentEvent` or `DeleteDocumentEvent` if they change more than 100 documents or about 4 MiB | Plugins read `oldValues` of all `parts` and count `updateResponse` or `deleteResponse` only for `part` 1. Update all instances of a cluster together, instances of 1.x cannot read these events. |

## Operation

| Change | What to do |
|---|---|
| The request logging plugin deletes entries that are older than 30 days, also the ones of 1.x | Set `REQUESTLOGGING_RETENTION` before the first start, `Inf` keeps all entries |
| The request logging plugin writes a request when it is completed, 1.x wrote it at the start with `duration` and `responseCode` -1 | |
| When it is stopped, the server refuses new requests, waits up to 10 seconds for running requests and downloads and up to 30 seconds for running jobs, 1.x ended at once | Give Docker the time: `docker stop -t 90` or `stop_grace_period: 90s` |
| A connection without any traffic for 10 minutes is closed | |
| A download is sent while it is read from the database: an incomplete file ends the connection, 1.x answered an error status | Compare the size with `Content-Length` |
| Events hold no password, password hash or api key of a user | Plugins read the user from the database |
| The search for users and roles looks for the text, 1.x read it as regular expression | |
| Names of definitions in the JSON schema are `Name_1` instead of `Name}_1` | |

## Jobs

| Change | What to do |
|---|---|
| Expressions without `?` are accepted (`30 2 * * 1-5`, `@daily`) | Nothing, expressions of Quartz still work. See [Jobs](/guide/api-behaviour#jobs) for the days of the week. |
| An invalid expression is a `400`, 1.x answered `412` | |

## Docker image

| Change | What to do |
|---|---|
| The server always runs on the JVM, the native image and the CLI are gone. `MODE` has no effect | Remove `MODE` |
| There are no `-cached` images any more | Use the image without the suffix, it starts as fast |
| The heap is half of the memory limit, but at most 512 MB | Set `SERVER_HEAP_MAX_MB` or `-Xmx` in [`SERVER_OPTS`](/config/environment) if you need more |
| The server runs as user `10001`, not as root | A mounted plugin folder has to be readable for this user, and writable for `PLUGINS_URLS`. For an existing volume: `chown -R 10001:10001` |
