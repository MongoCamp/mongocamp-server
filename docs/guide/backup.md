# Backup and restore

MongoCamp keeps its state in MongoDB. Only the content of files can be somewhere else: with the [S3 plugin](/plugins/mongocamp/s3) it is in S3.

## What to back up

The API works with every database of the MongoDB (`database:collection`), back up all databases that you use. The server keeps its own data in the database `CONNECTION_DATABASE`, or in the one that `CONNECTION_URI` names.

Most names begin with the value of [`AUTH_PREFIX`](/config/environment-db), `mc_` is the default. The job collections `mc_jobs_*` always have this name, whatever the prefix is. Two servers with different prefixes in one database share their jobs, so give every server an own database.

| Collection | Content | Without it |
|---|---|---|
| `mc_users`, `mc_roles` | Users, hashes of the passwords and API keys, roles with their grants | Nobody can log in, the first start creates a new admin |
| `mc_configuration` | Configurations that were changed at runtime, `AUTH_SECRET` | The defaults and a new `AUTH_SECRET`, signed links end |
| `mc_jobs_JOB_DETAILS`, `mc_jobs_TRIGGERS`, `mc_jobs_CRON_TRIGGERS` | Jobs and their schedules | Registered jobs are gone |
| `mc_file_links` | Buckets whose signed links were revoked | **Revoked links work again** until they expire, links made after the revocation end |
| `<bucket>.files`, `<bucket>.chunks` | Information and content of files. With S3 there are no chunks | The files are gone |
| `mc_token_cache` | Sessions | Everybody logs in again |
| `mc_rate_limits` | Failed logins | Counting starts again |
| `mc_request_logging` | Requests, only with the [Request Logging plugin](/plugins/mongocamp/requestlogging) | The history of requests is gone |
| `monitoring_jvm`, `monitoring_system`, `monitoring_mongo_db`, `monitoring_event` | Metrics, only if the [Micrometer plugin](/plugins/mongocamp/micrometer) stores them in MongoDB, without prefix | The history of metrics is gone |
| `mc_jobs_LOCKS`, `mc_jobs_SCHEDULER_STATE` | State of the running instances | Nothing |

A backup contains the hashes of all users and `AUTH_SECRET`, with which sessions can be forged. Store it encrypted and only where administrators have access.

## Backup

```shell
mongodump --uri "mongodb://localhost:27017" --archive=mongocamp.gz --gzip
```

This dumps all databases. Add `--authenticationDatabase admin` with your user if MongoDB needs a login.

The server can keep running. A dump of a replica set with `--oplog` is a state of one moment, otherwise documents that change during the dump can be from different moments.

With files in S3, back up **MongoDB first and S3 afterwards**. Then the content of every file in the dump is in the backup of S3, unless the file was deleted in between.

## Restore

1. Stop all instances of the server.
2. With S3, restore the bucket first.
3. Restore the dump into an empty MongoDB:

   ```shell
   mongorestore --uri "mongodb://localhost:27017" --archive=mongocamp.gz --gzip
   ```

   To restore into a MongoDB that still has data, add `--drop`. It replaces the collections of the dump, other collections stay.
4. Start the server with the same `AUTH_PREFIX` and `CONNECTION_DATABASE` (or database in `CONNECTION_URI`).

Locks of jobs in the dump need no cleanup. A lock whose instance is gone expires, then the jobs run again.

::: warning
A dump of 2.0 does not work with 1.x, see [Migration to 2.0](/guide/migration-2.0). For the way back you need the backup from before the update.
:::

The tests of the docker image fill a database with 1.x, update it, restore a dump of it and check logins, API keys, grants, files, configurations and jobs.
