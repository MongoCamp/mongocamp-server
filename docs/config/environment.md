# Environment Configuration

The configuration settings for the applications are loaded from docker container by environment variables and in normal cases you have to override this.

## Server process
| Configuration | Description | Default | Type |
|---|---|:---:|:---:|
| SERVER_OPTS | Options for the JVM, separated by spaces, for example `-Xmx2g`. They win over the options that the image selects. | | String |
| SERVER_HEAP_MAX_MB | Optional upper limit of the heap that the image selects, for a server that has to use less memory than its limit allows. Without a memory limit it is the size of the heap. | | Long |

These variables are only read from the environment of the container.

The image calculates the heap from the memory limit of the container: the limit without the memory that the server needs besides the heap, 205 MB plus 20 % of the limit. That is a heap of 205 MB with a limit of 512 MB, 615 MB with 1 GB and 1.4 GB with 2 GB. Without a limit it uses 512 MB. Use a limit of at least 512 MB, 1 GB or more is faster with many parallel uploads and downloads: if the memory is used, [further ones wait](/guide/api-behaviour#limits). In our tests a server with 512 MB handled 100 parallel uploads or downloads.

Pages and JSON bodies are in the memory as a whole and do not wait. In our tests 20 clients that read pages of 5000 documents at the same time ended a server with 512 MB, one with 1 GB handled 50 of them. Pages of 5000 documents with 20 KB each (100 MB) ended a server with 1 GB with 5 clients. Use a lower `PAGING_MAX_ROWS` for a collection with large documents, and the export and the import for many documents.

From a heap of 600 MB on the server reads uploads in larger parts, which is faster (`-Dpekko.io.tcp.direct-buffer-size` in `SERVER_OPTS` sets another size). The first line of the log shows the selected options.

The network buffer for the data that a client sends is limited to 512 KB for every connection, 128 KB with a memory limit below 2 GB, because this memory also counts for the limit of the container. For fast uploads over a connection with a high latency a larger one can help: `-Dpekko.http.server.socket-options.so-receive-buffer-size=4m` in `SERVER_OPTS`. It needs more memory for every upload.

`DELETE /system` restarts the server inside of the container. With `force=true` the container ends, a restart policy such as `restart: always` starts it again.

Without memory the server ends with the code `3`, so use a restart policy (`-XX:-ExitOnOutOfMemoryError` in `SERVER_OPTS` switches this off). When the container is stopped the server waits up to 10 seconds for running requests and up to 30 seconds for running jobs, give it more time than the 10 seconds of Docker (`stop_grace_period: 90s`, `docker stop -t 90`).


### Health

| Route | Answer |
|---|---|
| `GET /health` | `200` as soon as the server answers requests, also without a database. Use it for a liveness probe |
| `GET /ready` | `200` if the server also reaches its database, otherwise `503`. Use it for a readiness probe |

Both need no login. The image has a health check for Docker, which asks `/health`.

### Several instances

Several instances can use the same database. They send their events to each other over TCP, encrypted with `AUTH_SECRET`. By default an instance only listens on its own host.

- All instances need the same version and the same `AUTH_SECRET`. Without the variable they share the one that the first instance stored in the database.
- To reach other hosts set the address with `-Djgroups.bind.address=...` and a fixed port with `-Djgroups.bind.port=...` in `SERVER_OPTS`. The port plus 50000 is used to notice a failed instance, so choose a port below 15000.
- Only the instances may reach these ports: use a private network and do not publish them. The messages with which the instances find each other are not encrypted.
- Set `RATE_LIMIT_STORE=mongo`, otherwise every instance counts failed logins on its own.

## MongoDb Connection
| Configuration       |  Default  |      Type      |
|---------------------|:---------:|:--------------:|
| CONNECTION_HOST     | localhost |     String     |
| CONNECTION_PORT     |   27017   |      Long      |
| CONNECTION_DATABASE | mongocamp |     String     |
| CONNECTION_USERNAME |           | Option[String] |
| CONNECTION_PASSWORD |           | Option[String] |
| CONNECTION_AUTHDB   |   admin   |     String     |

## Auth
| Configuration                          | Description                                  |  Default   |     Type     |
|----------------------------------------|----------------------------------------------|:----------:|:------------:|
| AUTH_PREFIX                            | Prefix for the MongoCamp needed Collections. |    mc_     |    String    |
| AUTH_ADMIN_PASSWORD | Password of the user `admin`, which is created at the first start with an empty database. Without it a random password is written to the log. | | String |
| [AUTH_USERS](properties/auth-users.md) | only needed for static auth handler          | Empty List | List[String] |
| [AUTH_ROLES](properties/auth-roles.md) | only needed for static auth handler          | Empty List | List[String] |
