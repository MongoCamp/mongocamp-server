# Getting started

## Supported MongoDB versions
MongoCamp Server is tested against **MongoDB 6.0, 7.0, 8.0, 8.3 and 9.0**, these are the supported versions.
MongoDB 4.4 and 5.0 are not tested anymore and are not supported: they may work, but problems with them are not fixed.

## Docker compose

Easy way to start is use docker compose

<<< @/guide/docker/docker-compose.yaml

Set the variables before the start, for example in a file `.env` next to the compose file:

- `MONGO_ROOT_PWD`: a long random password for MongoDB.
- `MONGOCAMP_VERSION`: the tag of the [server image](https://hub.docker.com/r/mongocamp/mongocamp-server/tags) that you want to run.

The port of MongoDB is not published, only the server has to reach it. The example connects with the user `root`, a dedicated MongoDB user for the server is better.



