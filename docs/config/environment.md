# Environment Configuration

The configuration settings for the applications are loaded from docker container by environment variables and in normal cases you have to override this.

## Server process
| Configuration | Description | Default | Type |
|---|---|:---:|:---:|
| SERVER_OPTS | Options for the JVM, separated by spaces, for example `-Xmx2g`. They win over the options that the image selects. | | String |
| SERVER_HEAP_MAX_MB | Optional upper limit of the heap that the image selects, for a server that has to stay below half of the memory limit. Without a memory limit it is the size of the heap. | | Long |

These variables are only read from the environment of the container.

The image uses half of the memory limit of the container as heap: 512 MB with a limit of 1 GB, 1 GB with 2 GB. Without a limit it uses 512 MB. More memory mainly helps with many parallel uploads and downloads. Besides the heap the server needs about 300 MB, more with many parallel uploads and downloads. Use a limit of at least 768 MB, 1 GB or more for files. The first line of the log shows the selected options.

`DELETE /system` restarts the server inside of the container. With `force=true` the container ends, a restart policy such as `restart: always` starts it again.

Without memory the server ends with the code `3`, so use a restart policy (`-XX:-ExitOnOutOfMemoryError` in `SERVER_OPTS` switches this off). When the container is stopped the server waits up to 10 seconds for running requests and up to 30 seconds for running jobs, give it more time than the 10 seconds of Docker (`stop_grace_period: 90s`, `docker stop -t 90`).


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
