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

The data of MongoDB is kept in the volume `mongo-data`.

## First login

At the first start with an empty database the server creates the user `admin`. Its password is the value of `AUTH_ADMIN_PASSWORD` (add it to the `environment` of the server). Without the variable the server generates a random password and writes it once to the log:

```shell
docker compose logs mongo-camp
```

Log in and change the password:

```shell
curl -X POST http://localhost:8080/auth/login -H 'Content-Type: application/json' \
  -d '{"userId": "admin", "password": "<password>"}'

curl -X PATCH http://localhost:8080/auth/profile/password -H 'Content-Type: application/json' \
  -H 'Authorization: Bearer <authToken>' \
  -d '{"currentPassword": "<password>", "password": "<new password>"}'
```

With `AUTH_HANDLER=static` the users and passwords come from the [configuration](/config/properties/auth-users) instead.

Before you open the server to others, read [Operations](/guide/operations).
