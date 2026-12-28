# Environment or Database Configuration

The configuration settings for the applications are loaded from docker container by environment or from your database.
If you have a configuration in you environment variables that one ALWAYS wins. The System checks the variable in the database und update them with the value from your System Env

The configurations can also change by using the configuration routes.

## Auth

| Configuration          | Description                                                                   |  Default   |
|------------------------|-------------------------------------------------------------------------------|:----------:|
| AUTH_HANDLER           | Handler for managing User and Role Data. Possible Values: `mongo` or `static`. Needs a restart. |   mongo    |
| AUTH_APIKEYLENGTH      | Length of the generated API Key                                               |     32     |
| AUTH_PASSWORD_MIN_LENGTH | Least number of characters of a new password, 1 to 1024                      |     8      |
| AUTH_SECRET            | Private Key for JWT                                                           |   random   |
| AUTH_CACHE_DB          | Should the JWT cached to the DB to keep it after application restart.         |    true    |
| AUTH_REVALIDATE_DURATION | With `AUTH_CACHE_DB`: how long an instance uses its copy of a token in the memory before it asks the database again. So long a token can live on that another instance ended. `0s` asks for every request. | 15s |
| AUTH_TOKENS_MAX_PER_USER | How many tokens a user holds at most. A login or `/auth/token/refresh` over the limit ends the oldest token of the user, the token that a refresh replaces does not count. `0` is no limit. | 100 |
| AUTH_EXPIRING_DURATION | Lifetime of generated JWT                                                     |     6h     |
| AUTH_SESSION_MAX_DURATION | How long a login lasts, however often its JWT is refreshed. Then `/auth/token/refresh` answers `401`. `0s` is no limit. | 30d |
| AUTH_REFRESH_GRACE_DURATION | How long a JWT stays valid after it was replaced by `/auth/token/refresh`      |    60s     |
| RATE_LIMIT_LOGIN | Failed logins (`/auth/login`, Basic auth, `currentPassword`) per user and client address, like `10/15m`. Then the server answers `429` with `Retry-After`. Empty switches it off. | 10/15m |
| RATE_LIMIT_ADDRESS | Failed logins of one client address for all users together, against one password that is tried for many users. It does not count for a user who has logged in from this address before. Behind a proxy it needs one of the two settings for proxies, otherwise all clients share the limit. Empty switches it off. | 100/15m |
| RATE_LIMIT_USER | Failed logins of one user from all addresses together, against one user that is tried from many addresses. It does not count for an address from which the user has logged in before, with `RATE_LIMIT_STORE=memory` since the last start. Empty switches it off. | 100/15m |
| RATE_LIMIT_STORE | Where the failed logins are counted: `memory` for each instance, `mongo` for all instances together in the collection `mc_rate_limits`. Use `mongo` with several instances. | memory |
| RATE_LIMIT_TRUSTED_PROXY_COUNT | Number of reverse proxies in front of the server that add an address to `X-Forwarded-For`, e.g. `1` for the ingress of Kubernetes or the Traefik of Coolify, `2` with a further proxy or CDN in front of it. The client address is the entry at this position from the right. `0` ignores the header. A number that is too high lets clients choose their address. Without a proxy setting all clients behind a proxy share its address, and the failed logins of a user lock the user for everyone. | 0 |
| RATE_LIMIT_TRUSTED_PROXIES | Alternative to the count if the addresses of the proxies are known and fixed: `X-Forwarded-For` is read for connections from them. Not used with a count. | Empty List |
| FILTER_TIME_ZONE | Time zone of dates without `Z` or an offset in Lucene filters: an IANA name (`Europe/Berlin`) or an offset (`+05:30`) | UTC |
| FILE_UPLOAD_MAX_BYTES | The greatest size of the request body of an upload to a bucket in bytes, read for every request, `413` above it. An upload is first written to the temporary directory of the server, which needs the space for all uploads at the same time. | 4294967296 (4 GiB) | Long |
| FILE_TRANSFER_WAIT_DEFAULT | How long an upload or download of a file, a large JSON body or a large page waits if the server has no memory for a further one. Then it answers `503` with `Retry-After`. `0s` refuses it at once. | 30s |
| FILE_TRANSFER_WAIT_MAX | The same for a request with `?wait=true`. More than 10 minutes also keep every other connection without data open for that long. A proxy in front of the server can end the connection earlier. Needs a restart. | 10m |
| FILE_TRANSFER_WAITING_MAX | The most uploads, downloads and large JSON requests, each, that wait at the same time, the next one is refused at once. A waiting upload needs up to 1 MB of memory. Needs a restart. | 128 |
| FILE_UPLOAD_MEMORY_MAX_BYTES | Memory for all uploads that run at the same time, up to 2 MB for each. `0` takes a third of the memory of the container that is left besides the heap and the server itself. Needs a restart. | 0 |
| FILE_DOWNLOAD_MEMORY_MAX_BYTES | Memory for all downloads and exports that run at the same time, up to 2 MB for each. `0` takes a quarter of the heap. Needs a restart. | 0 |
| IMPORT_MAX_BYTES | The greatest size of the request body of an import (`POST .../documents/import`) in bytes, read for every request. The import is a stream, so the size does not matter for the memory of the server. |    1073741824 (1 GiB)     |
| PAGING_MAX_ROWS | The most documents of a page (`rowsPerPage`), read for every request. A page is in the memory of the server as a whole, a greater `rowsPerPage` answers `400`. |    5000     |
| PAGING_MAX_BYTES | The most bytes of the documents of a page (as BSON), read for every request, a larger page answers `400`. `0` takes 1/24 of the heap: 8 MB for a container of 512 MB, 25 MB for 1 GB and 60 MB for 2 GB. | 0 |
| REQUEST_MEMORY_MAX_BYTES | Memory for all large JSON bodies and pages (more than 256 KB) that the server converts at the same time. About 20 times the size of a body and 12 times the size of a page count. `0` takes half of the heap. Needs a restart. | 0 |
| AUTH_GRANT_DENIED_STATUS | HTTP status of a request that is refused because the user has no grant for the collection, bucket or admin route: `403`, or `401` as in 1.x. A client such as the UI clears its session on `401`. A missing or invalid token is always `401`. A stored `401` that was not set by an update is replaced by `403` at the start. |    403     |
| AUTH_BEARER            | Enable Bearer Header Token for secured routes. Needs a restart.               |    true    |
| AUTH_BASIC             | Enable HttpBasicAuth for secured routes. Needs a restart.                     |    true    |
| AUTH_TOKEN             | Enable Api Key Token for secured routes. Needs a restart.                     |    true    |

## Server

| Configuration          | Description | Default |
|------------------------|-------------|:-------:|
| SERVER_INTERFACE       | Needs a restart. | 0.0.0.0 |
| SERVER_PORT            | Needs a restart. |  8080   |

## CORS

| Configuration        | Description                                                |                                                               Default                                                                |
|----------------------|------------------------------------------------------------|:------------------------------------------------------------------------------------------------------------------------------------:|
| CORS_HEADERS_ALLOWED | Used as Access-Control-Allow-Headers                       |                               `["Authorization", "Content-Type", "X-Requested-With", "X-AUTH-APIKEY", "Range", "If-Range", "If-None-Match"]`                               |
| CORS_HEADERS_EXPOSED | Used as Access-Control-Expose-Headers                      | `["Content-Type", "ETag", "Content-Range", "Accept-Ranges", "x-pagination-rows-per-page", "x-pagination-current-page", "x-pagination-count-rows", "x-pagination-count-pages", "x-pagination-next", "x-request-id"]` |
| CORS_ORIGINS_ALLOWED | Used as Access-Control-Allow-Origin, empty for all origins |                                                     `["http://localhost:8080"]`                                                      |

## File

| Configuration  | Description                                                      | Default |
|----------------|------------------------------------------------------------------|:-------:|
| FILE_HANDLER   | `gridfs`, or `s3` with the [S3 plugin](../plugins/mongocamp/s3.md). Other plugins can add more. Needs a restart. | gridfs  |
| FILE_CACHE_AGE | Used at File Header `cache-control` with value `max-age=`        | 7776000 |
| FILE_LINK_MAX_DURATION | The longest time of a signed link to a file, has to be greater than 0s. Shorter links are possible with `expiresIn`. | 7d |

## Filters and time limits
::: info
A filter or a projection of a client that contains one of the denied operators, at any depth, is refused with `403` (code `4031`). That applies to the lists and the search of documents and files and to the update and the delete of many documents.
By default these are the operators that run JavaScript on the database server: they run for every document, use no index, and every user with the read grant could keep the database busy with them. `FILTER_OPERATORS_DENIED='[]'` allows every operator that MongoDB supports. The value is a JSON list, the `$` has to be quoted for the shell (`'["$where"]'`) and doubled in a compose file (`["$$where"]`). The list applies to the operators that a Lucene filter results in as well, for example `$regex` for a wildcard.

The server refuses a wrong value of these settings and of `AGGREGATION_STAGES_DENIED` instead of working without the protection.
A connection without data ends after 11 minutes (one minute after a longer `FILE_TRANSFER_WAIT_MAX`), so a longer `QUERY_MAX_TIME` ends without an answer. Copying a collection has no time limit.
:::

| Configuration           | Description                                                                                                                                                                                      |                  Default                  |
|-------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|:-----------------------------------------:|
| FILTER_OPERATORS_DENIED | List of operators that are refused in the filters and projections of clients.                                                                                                                    | `["$where", "$function", "$accumulator"]` |
| QUERY_MAX_TIME          | The database stops the read of a list, a search, a count, an aggregation or the fields and the schema of a collection after this time, the answer is `503` (code `5033`). `0s` is no limit.                                                  |                   `60s`                   |
| EXPORT_MAX_TIME         | The same for the read of an export. The time counts only while the database works, not while a slow client downloads. The status is already sent then, the download ends incomplete. `0s` is no limit. |                   `1h`                    |

## Aggregation
::: info
The aggregation endpoint refuses a pipeline that contains one of the denied operators, anywhere in the pipeline (also inside `$project`, `$addFields`, `$group`, `$match`, `$lookup` and `$facet`), with `403`.
`$function`, `$accumulator` and `$where` run JavaScript on the database server, `$out` and `$merge` write to collections. The aggregation route reads page by page and cannot run them, also if you remove them from the list: use the [copy of a collection](../guide/api-behaviour.md). In an environment variable the `$` has to be quoted for the shell, for example `AGGREGATION_STAGES_DENIED='["$function","$out"]'`.
:::

| Configuration             | Description                                                      |                                                    Default                                                    |
|---------------------------|------------------------------------------------------------------|:-------------------------------------------------------------------------------------------------------------:|
| AGGREGATION_STAGES_DENIED | List of operators that are refused in the pipeline of an aggregation. | `["$function", "$accumulator", "$where", "$out", "$merge", "$currentOp", "$listSessions", "$collStats", "$indexStats"]` |

## Plugins
::: info
All plugins in Folder and Modules will be activated automatically. If your want to exclude one of this plugins use `PLUGINS_IGNORED`, for example if you don't want to expose Metrics you can add `dev.mongocamp.server.plugins.monitoring.routes.MetricsRoutes$` to ignored plugins.
:::

| Configuration                                           | Description                                             |         Default          |
|---------------------------------------------------------|---------------------------------------------------------|:------------------------:|
| PLUGINS_IGNORED                                         | List of ignored Plugins. Needs a restart.               |           `[]`           |
| [PLUGINS_MODULES](properties/plugins-module.md)         | List of your used Plugins / Maven Dependencies. Needs a restart. |           `[]`           |
| [PLUGINS_MAVEN_REPOSITORIES](properties/plugins-mvn.md) | List of your special MVN Repository (maybe private). Needs a restart. |           `[]`           |
| PLUGINS_DIRECTORY                                       | Directory where the app search the plugins. Needs a restart. | `/opt/mongocamp/plugins` |
| [PLUGINS_URLS](properties/plugins-urls.md)              | Urls of JARs the Server should download before startup. Needs a restart. |           `[]`           |

Three settings are only read from the environment: `PLUGINS_ALLOW_HTTP=true` allows plugins and repositories without https, `PLUGINS_LOAD_TIMEOUT` (`5m`) ends the search for the `PLUGINS_MODULES`, then the server starts without them. With `PLUGINS_PUBLIC_REPOSITORIES=false` only the repositories of `PLUGINS_MAVEN_REPOSITORIES` are asked, so a public package with the name of an own plugin is never loaded. Dependencies have to be there too, or add `https://repo1.maven.org/maven2`.

::: warning
The server runs the code of the plugins. An administrator can change `PLUGINS_URLS`, `PLUGINS_MODULES` and `PLUGINS_MAVEN_REPOSITORIES` with the API, the code from there runs after the next start. Set these variables in the environment, also to `[]`, and they cannot be changed with the API.
:::

## HttpClient

| Configuration                                            | Description                                                                                            | Default |
|----------------------------------------------------------|--------------------------------------------------------------------------------------------------------|:-------:|
| [HTTP_CLIENT_HEADERS](properties/http-client-headers.md) | Additional headers for hosts saved in the Database as String containing a Json with Headers. Sample at |  `{}`   |

## Docs

| Configuration | Description                               | Default |
|---------------|-------------------------------------------|:-------:|
| DOCS_SWAGGER  | Should the SwaggerUI served by server. Needs a restart. |  false  |
| DOCS_OPENAPI  | Should the OpenApi Yaml served by server. Needs a restart. |  true   |