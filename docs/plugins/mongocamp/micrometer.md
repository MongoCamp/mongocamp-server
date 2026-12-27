# MongoDB Micrometer Statistics

This is Plugin adds Micrometer Functionality to a [MongoCamp Server](../../index.md). So other Plugins can use Micrometer or you can get your Micrometer Statistics to Database or call them by HTTP.


## Configuration

### Dependency Setup
Add this to your [Plugin Modules](../../config/properties/plugins-module.md) to download the plugin from Maven Central.


<DependencyGroup organization="dev.mongocamp" name="mongocamp-plugin-micrometer" version="$$MC_VERSION$$" />

### MongoCamp Configuration Settings
#### Persistence Plugin

| Configuration                  | Description                                 | Default |   Type   |
|--------------------------------|---------------------------------------------|:-------:|:--------:|
| LOGGING_METRICS_MONGODB_STEP   | Duration between persist Metrics to MongoDB |   60m   | Duration |
| LOGGING_METRICS_MONGODB_JVM    | Should persist JVM Metrics to MongoDB       |  false  | Boolean  |
| LOGGING_METRICS_MONGODB_SYSTEM | Should persist SYSTEM Metrics to MongoDB    |  false  | Boolean  |
| LOGGING_METRICS_MONGODB_MONGO  | Should persist MONGO Metrics to MongoDB     |  false  | Boolean  |
| LOGGING_METRICS_MONGODB_EVENT  | Should persist EVENT Metrics to MongoDB     |  false  | Boolean  |

#### MongoDB Metrics Plugin

Plugin to monitor your MongoDB with your Application

| Configuration                  | Description                                     | Default |   Type   |
|--------------------------------|-------------------------------------------------|:-------:|:--------:|
| METRICS_MONGODB_DATABASE       | Should monitor all collections in Database      |  false  | Boolean  |
| METRICS_MONGODB_COLLECTIONS    | Should monitor explicit collections in Database |   []    | [String] |
| METRICS_MONGODB_CONNECTIONS    | Should monitor CONNECTIONS of your MongoDB      |  false  | Boolean  |
| METRICS_MONGODB_NETWORK        | Should monitor NETWORK of your MongoDB          |  false  | Boolean  |
| METRICS_MONGODB_OPERATION      | Should monitor OPERATION of your MongoDB        |  false  | Boolean  |
| METRICS_MONGODB_SERVER         | Should monitor SERVER of your MongoDB           |  false  | Boolean  |
| METRICS_MONGODB_COMMAND        | Should monitor COMMAND of your MongoDB          |  false  | Boolean  |
| METRICS_MONGODB_CONNECTIONPOOL | Should monitor CONNECTIONPOOL of your MongoDB   |  false  | Boolean  |


## Uploads and Downloads
The event metrics also contain `mongocamp.transfers.upload.*`, `mongocamp.transfers.download.*`, `mongocamp.transfers.body.*` (large JSON bodies that are received) and `mongocamp.transfers.json.*` (large JSON bodies and pages that are converted): `running`, `waiting`, `reserved` (bytes) and `refused` (since the start of the instance). If `refused` increases, the server needs more memory or a further instance.

## Failures and Alerts
The plugin always provides counters for failures that no client sees or that point to a problem of the operation. They are part of the event metrics (`/system/monitoring/events`), start with 0 and count since the start of the instance. Every instance counts for itself.

| Metric                                 | Counts                                                                              | Suggested alert                    |
|----------------------------------------|-------------------------------------------------------------------------------------|------------------------------------|
| `mongocamp.failures.database.request`  | Requests answered with a server error because of MongoDB                            | more than 5 in 5 minutes           |
| `mongocamp.failures.job`               | Jobs that ended with an exception. The job runs again at its next time              | every increase                     |
| `mongocamp.failures.job.lock`          | Locks of the job scheduler that expired while they were held                        | every increase                     |
| `mongocamp.failures.job.taken.over`    | Triggers that were not executed because another instance took them over              | more than 3 in an hour             |
| `mongocamp.failures.event.send`        | Events that were not sent to the other instances                                    | every increase                     |
| `mongocamp.failures.event.receive`     | Events that could not be read: instances with another `AUTH_SECRET` or version      | every increase, except for updates |
| `mongocamp.failures.event.listener`    | Errors of plugins while they handled an event. Only this event is lost              | every increase                     |
| `mongocamp.failures.login`             | Refused logins and api keys (wrong password, unknown user or key)                   | more than 50 in 5 minutes          |
| `mongocamp.failures.login.limit`       | Logins that were refused because of too many failures                               | every increase                     |

`job.lock` and `job.taken.over` mean that an instance stood still for a long time: look at its memory, its CPU limit and the connection to MongoDB. The log of the instance has the details of every failure.

An alert should compare the value with an earlier one, not with 0, because the counters start again with the instance. If a job was running when its instance crashed, it is not repeated, it runs again at its next time.
