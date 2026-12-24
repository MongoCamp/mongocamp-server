# Environment Configuration

The configuration settings for the applications are loaded from docker container by environment variables and in normal cases you have to override this.

## Server process
| Configuration | Description | Default | Type |
|---|---|:---:|:---:|
| SERVER_OPTS | Options for the JVM, separated by spaces, for example `-Xmx2g`. They win over the options that the image selects. | | String |
| SERVER_HEAP_MAX_MB | Upper limit of the heap that the image selects. Raise it for many parallel requests with large answers. | 512 | Long |

These variables are only read from the environment of the container.

The image uses half of the memory limit of the container as heap, but not more than `SERVER_HEAP_MAX_MB`. Besides the heap the server needs about 300 MB, more with many parallel uploads and downloads. Use a limit of at least 768 MB, 1 GB or more for files. The first line of the log shows the selected options.

`DELETE /system` restarts the server inside of the container, with `force=true` the container ends.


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
| [AUTH_USERS](properties/auth-users.md) | only needed for static auth handler          | Empty List | List[String] |
| [AUTH_ROLES](properties/auth-roles.md) | only needed for static auth handler          | Empty List | List[String] |
