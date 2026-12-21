---
title: Observe
perex: |
  evitaDB's observability facilities are designed to help you monitor running evitaDB instances as well as to help you
  optimize your application during development. All monitoring facilities are based on our operational experience and
  development of e-commerce projects.
date: '17.1.2023'
author: 'Ing. Jan Novotný'
proofreading: 'done'
preferredLang: 'java'
---

**Work in progress**

The functionality is not finalized - [see issue #628](https://github.com/FgForrest/evitaDB/issues/628).

## Logging

evitaDB uses the [SLF4J](https://www.slf4j.org/) logging facade for logging both application log messages and access log messages. By default
only application log messages are enabled, the access log messages must be explicitly [enabled in configuration](#access-log).

You can override our default logback configuration by providing your own `logback.xml` and configuring it in a standard
way as [documented on Logback site](https://logback.qos.ch/manual/configuration.html#auto_configuration). For example by
passing `logback.configurationFile=/path/to/logback.xml` as a JVM argument.

Our default Logback configuration can be found in GitHub repository:
<SourceClass>https://github.com/FgForrest/evitaDB/blob/dev/evita_server/src/main/resources/META-INF/logback.xml</SourceClass>

### Access log

If the `accessLog` property is set to `true` in the [configuration](configure.md#api-configuration), the server will log
access log messages for all APIs using the
[Slf4j](https://www.slf4j.org/) logging facade. These messages are logged at the `INFO` level and contain the `ACCESS_LOG`
marker which you can use to separate standard messages from access log messages. Access log messages are logged
by logger `com.linecorp.armeria.logging.access` (see [Armeria documentation](https://armeria.dev/docs/server-access-log)).

### Server Logback utilities

evitaDB server comes ready with several custom utilities for easier configuration of the custom logged data.

*Note:* These utilities are only available in evitaDB server because the rest of the evitaDB codebase
doesn't rely on a concrete implementation of the [Slf4j](https://www.slf4j.org/) logging facade.
If the evitaDB is used as embedded instance, the following tools are not available, but can be used as reference to
custom implementation in chosen framework.

#### Tooling for log aggregators

If a log aggregator is used to consume evitaDB log messages, it is often useful to app log messages as one-line JSON objects.
Therefore, there is [Logback](https://logback.qos.ch/) layout ready-to-use to easily log app log messages as JSON objects.
This layout logs messages as JSON objects and makes sure that everything is properly escaped, even newline characters
in log messages (e.g. stack traces).

The layout is the `io.evitadb.server.log.AppLogJsonLayout` layout to log app log messages, and can be used as follows:
```xml
<configuration>
    <!-- ... -->
    <appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender">
        <target>System.out</target>
        <filter class="ch.qos.logback.classic.filter.ThresholdFilter">
            <level>INFO</level>
        </filter>
        <encoder class="ch.qos.logback.core.encoder.LayoutWrappingEncoder">
            <layout class="io.evitadb.server.log.AppLogJsonLayout"/>
        </encoder>
    </appender>
    <!-- ... -->
</configuration>
```

Each line the layout writes is a JSON object with these fields:

| Field | Present when | Meaning |
|---|---|---|
| `timestamp` | always, unless `logTimestamp` is set to `false` | when the line was written |
| `level` | always | log level |
| `message` | always | the log message, with any stack trace appended and escaped |
| `client_id` | a client identifier is known for the request | identifier the client sent with the request |
| `trace_id` | tracing is enabled and a span is active | trace identifier, for correlation with distributed traces |
| `duration_ms` | the line belongs to a request whose start is known | milliseconds since the request started |

`duration_ms` is measured from the moment the request started to the moment the line was written. On the line the
access log writes once a request finishes, that is the total duration of the request; on a line written while the
request is still being processed, it is how far into the request the line was written. The two are told apart by
which appender the line went to — the layout emits no logger name, so a log aggregator that merges the application
log and the access log into one index cannot distinguish them by field alone.

Lines that do not belong to a request — background maintenance, startup and shutdown — carry no `duration_ms`.

<Note type="info">

<NoteTitle toggles="true">

##### Writing a custom layout
</NoteTitle>

The layout above renders a deliberately small set of fields. If you need others, the request context is published to
[SLF4J's MDC](https://www.slf4j.org/manual.html#mdc) and any layout of your own can read it. These keys are
populated for the thread handling a request, and are carried over to the worker threads evitaDB processes the
request on:

| MDC key | Meaning |
|---|---|
| `clientId` | identifier the client sent with the request |
| `traceId` | trace identifier of the active span |
| `clientIp` | client IP address |
| `clientUri` | request URI, taken from the configured forwarded-URI header |
| `requestStart` | epoch milliseconds at which the request started |

`requestStart` is textual and must be parsed; subtract it from the timestamp of the event being rendered to obtain
the elapsed time, and clamp the result at zero, since both are wall-clock readings.

</Note>

## Readiness and liveness probes

The evitaDB server provides endpoints for Kubernetes [readiness and liveness probes](https://kubernetes.io/docs/tasks/configure-pod-container/configure-liveness-readiness-startup-probes/). The liveness probe is also 
configured as [healthcheck](https://docs.docker.com/reference/dockerfile/#healthcheck) by default in our Docker image.
The health check has a start period of five minutes, during which failed checks are not counted. The start period is
part of the image and cannot be changed by an environment variable - override it when you start the container, with
`docker run --health-start-period=10m ...` or with `healthcheck.start_period` in Docker Compose.

<Note type="warning">

<NoteTitle toggles="false">

##### When you change system API port don't forget to set `SYSTEM_API_PORT` environment variable
</NoteTitle>

The healthcheck in the Docker image is configured to use the default system API port, which is `5555`. If you change 
the port, the health check will immediately report an unhealthy container because it won't be able to reach the probe 
endpoint. You need to specify the new port using the `SYSTEM_API_PORT` environment variable of the Docker container.

</Note>

Both probes are available in the `system` API and are accessible at the following endpoints:

### Readiness probe

```shell
curl -k "http://localhost:5555/system/readiness" \
     -H 'Content-Type: application/json'
```

The probe will return `200 OK` if the server is ready to accept traffic, otherwise it will return `503 Service Unavailable`.
Probe internally calls all enabled APIs via HTTP call on the server side to check if they are ready to serve traffic. 

After the server starts, the probe also waits for the catalogs. A catalog stops holding the probe back when:

- it is active and every enabled API that serves catalogs (GraphQL and REST) has finished activating it,
- it failed to load - it becomes corrupted and the cause is written to the log,
- it is inactive or missing, so it is not supposed to be loaded.

Activating a catalog has two parts: loading it from disk, and building its GraphQL and REST APIs. Loading has no time
limit - a large catalog keeps the probe at `503` for as long as it loads. Building the APIs is limited by the
[`readinessCatalogActivationTimeoutInMillis`](configure.md#observability-configuration) setting (five minutes by
default). The limit applies to each catalog separately, from the moment it finishes loading, so with several catalogs
the limits do not add up: the catalogs hold the probe back at most this long after the last of them finishes loading.
An API that fails to activate a catalog, or does not finish in time, is logged as an error and stops holding the probe
back, so the server always becomes ready. The probe checks the catalogs only until none of them holds it back - after
that, creating, activating, deactivating or renaming a catalog does not change the probe's result.
The server status reported by the gRPC API follows the same rule.

Example response:

```json
{
  "status": "READY",
  "apis": {
	"rest": "ready",
	"system": "ready",
	"graphQL": "ready",
	"lab": "ready",
	"observability": "ready",
	"gRPC": "ready"
  }
}
```

The overall status may be one of the following constants:

<dl>
    <dt>STARTING</dt>
    <dd>At least one API is not yet ready, or at least one catalog still holds the probe back.</dd>
    <dt>READY</dt>
    <dd>The server is ready to serve traffic.</dd>
    <dt>STALLING</dt>
    <dd>At least one API that was ready is not ready anymore.</dd>
    <dt>SHUTDOWN</dt>
    <dd>Server is shutting down. None of the APIs are ready.</dd>
</dl>

Each of the enabled APIs has its own status so that you can see which particular API is not ready in case of `STARTING` 
or `STALLING` status. While the probe waits for the catalogs, the response also carries `catalogsPending` - the number
of catalogs that still hold it back:

```json
{
  "status": "STARTING",
  "catalogsPending": 2,
  "apis": {
	"gRPC": "ready",
	"graphQL": "ready",
	"lab": "ready",
	"observability": "ready",
	"rest": "ready",
	"system": "ready"
  }
}
```

### Liveness probe

```shell
curl -k "http://localhost:5555/system/liveness" \
     -H 'Content-Type: application/json'
```

If the server is healthy, the probe will return `200 OK`. Otherwise, it will return `503 Service Unavailable`.
Unlike the readiness probe, it does not wait for the catalogs to be activated.
Example response:

```json
{
  "status": "healthy",
  "problems": []
}
```

If the server is unhealthy, the response will list the problems.

<dl>
    <dt>MEMORY_SHORTAGE</dt>
    <dd>Signalized when the consumed memory never goes below 85% of the maximum heap size and the GC tries to free 
    the old generation at least once. This leads to repeated attempts of expensive old generation GC and pressure on 
    host CPUs.</dd>
    <dt>INPUT_QUEUES_OVERLOADED</dt>
    <dd>Signalized when the input queues are full and the server is not able to process incoming requests. The problem
	is reported when there is ration of rejected tasks to accepted tasks >= 2. This flag is cleared when the rejection
	ratio decreases below the specified threshold, which signalizes that server is able to process incoming requests 
	again.</dd>
    <dt>JAVA_INTERNAL_ERRORS</dt>
    <dd>Signaled when there are occurrences of Java internal errors. These errors are usually caused by the server
    itself and are not related to the client's requests. Java errors signal fatal problems inside the JVM.</dd>
    <dt>EXTERNAL_API_UNAVAILABLE</dt>
    <dd>Signalized when the readiness probe signals that at least one external API, that is configured to be enabled
	doesn't respond to internal HTTP check call.</dd>
</dl>

## Metrics

evitaDB server can publish [metrics](https://en.wikipedia.org/wiki/Observability_(software)#Metrics).
The popular option of using the [Prometheus](https://prometheus.io/) solution was chosen as a way to make them available
outside the application. evitaDB exposes a scraping endpoint to which the application publishes collected metrics at
regular intervals, which can then be visualized using any tool such as [Grafana](https://grafana.com/).

Prometheus offers 4 types of metrics which can be published from applications, more in official [docs](https://prometheus.io/docs/concepts/metric_types/):

- Counter: a cumulative metric that represents a single monotonically increasing counter whose value can only be
  increase or be reset to zero on the start.
- Gauge: represents a single numerical value that can arbitrarily go up and down.
- Histogram: samples observations (usually things like request durations or response sizes) and counts them in
  configurable buckets. It also provides a sum of all observed values.
- Summary: Similar to a histogram, a summary samples observations (usually things like request durations and response
  sizes). While it also provides a total count of observations and a sum of all observed values, it calculates
  configurable quantiles over a sliding time window.

The database server exposes two types of metrics:

- JVM related metrics: these allow us to visualize important system information that can give us an overview of, for
  example, the state of the JVM, such as how much CPU and memory the database is using, how many threads it is using, or
  the current state of the Garbage Collector.
- Internal evitaDB metrics: have a direct link to the state of the database, its data, indexes, query processing speed,
  etc.

### Prometheus endpoint settings

To collect metrics and publish them to the scrape endpoint, you don't need to do anything other than have the
*observability* API enabled in the evitaDB config - this is a default behaviour. You can also set the path to a YAML 
file that can be used to restrict what metrics are actually collected. Without its specification (or with an empty file),
all metrics from both groups are automatically collected. The metrics are then available at the URL: 
*http://[evita-server-name]:5555/observability/metrics*.

The sample below shows the relevant part of the configuration file related to the metrics.

```yaml
api:
  endpoints:
    observability:
      enabled: ${api.endpoints.observability.enabled:true}
      host: ${api.endpoints.observability.host:":5555"}
      exposeOn: ${api.endpoints.observability.exposeOn:"localhost:5555"}
      tlsMode: ${api.endpoints.observability.tlsMode:FORCE_NO_TLS}
      allowedEvents: !include ${api.endpoints.observability.allowedEvents:null}
```

As mentioned above, separate groups can be specified from the two groups of metrics (system - JVM, internal - database)
to constrain the collected data. From the JVM category (
more [here](https://prometheus.github.io/client_java/instrumentation/jvm/)), published metrics can be constrained by
specifying selected names in the YAML array:

- `AllMetrics`
- `JvmThreadsMetrics`
- `JvmBufferPoolMetrics`
- `JvmClassLoadingMetrics`
- `JvmCompilationMetrics`
- `JvmGarbageCollectorMetrics`
- `JvmMemoryPoolAllocationMetrics`
- `JvmMemoryMetrics`
- `JvmRuntimeInfoMetric`
- `ProcessMetrics`

From the internal metrics section, metrics can also be constrained using the *wildcard* pattern in conjunction with Java
package. Thus, we can specify the name of the package that contains the metrics we want to enable with the suffix ".*",
which will enable the collection of all events in that category (package). It is also possible to specify individual
metrics by specifying the full name of their corresponding class (*package_path.class_name*).

Internal metrics are documented in the [Metrics reference](#reference-documentation) section.

### Exporting query labels to Prometheus

Query [labels](../query/header/label.md) are, by default, only visible in traces, traffic recordings and JFR events -
not in Prometheus - because label values are arbitrary client-supplied data and often unbounded (see the
[label cardinality safety notes](../query/header/label.md#label-cardinality-and-prometheus-export)). You can opt
individual label names in as Prometheus dimensions on query metrics by listing them in the `exportedQueryLabels`
configuration (`job_name` and `rest_method` below are just examples - the names are entirely up to you):

```yaml
api:
  endpoints:
    observability:
      enabled: ${api.endpoints.observability.enabled:true}
      host: ${api.endpoints.observability.host:":5555"}
      exposeOn: ${api.endpoints.observability.exposeOn:"localhost:5555"}
      tlsMode: ${api.endpoints.observability.tlsMode:FORCE_NO_TLS}
      exportedQueryLabels:
        - job_name
        - rest_method
```

evitaDB reserves no label names - each configured name is simply matched against whatever labels a query carries and
becomes a metric dimension named after its Prometheus-sanitized form (characters outside `[a-zA-Z0-9_]` become `_`). A
query that doesn't carry a configured label renders that dimension as `N/A`.

Unlike `allowedEvents`, an unset or empty `exportedQueryLabels` means *nothing* is exported - this is the safe default,
because an unbounded label promoted to a dimension would blow up Prometheus time-series cardinality. Listing a name
here is your explicit assertion that its values are bounded. A handful of inherently high-cardinality labels attached
automatically by the system - `trace-id`, `client-id`, `ip-address` and `uri` - are reserved and can never be exported;
the server fails to start with a clear error if any of them (or two names that sanitize to the same dimension) appear
in the list.

Two further notes on exported query labels:
- A configured name whose sanitized form collides with a metric's own built-in dimension (for query metrics,
  `entityType` or `prefetched`) is rejected when metrics are registered shortly after startup - this is logged and
  metric collection fails to initialize, rather than aborting server startup the way the two configuration guards above
  do.
- Values are read from a comma/equals-delimited bag, so avoid commas (`,`) or equals signs (`=`) inside the values of
  exported labels; keep them bounded and simple, as their cardinality safety requires anyway.

The configured labels are also published by the `io_evitadb_query_exported_label_info` metric - one data point per
label, carrying its configured name (`query_label`) and the dimension it is exported under (`dimension`). Dashboards
and alerting rules can read it to find the exported dimensions without knowing the server configuration. The metric
is available since evitaDB 2026.3.1.

### Grafana dashboard

evitaDB ships a ready-made [Grafana](https://grafana.com/) dashboard that visualizes all metrics described above. It is
a single JSON file:
[`docker/observability/grafana/dashboards/evitadb.json`](https://github.com/FgForrest/evitaDB/blob/dev/docker/observability/grafana/dashboards/evitadb.json).
Sharing a dashboard as an importable JSON file is the common practice for other databases as well (MySQL, PostgreSQL
and their exporters), so it fits into the workflow your operations team already uses.

The dashboard follows the drill-down principle. The top rows answer the question "is the instance healthy and how much
is it loaded?" - health status, version, uptime, errors, query and transaction throughput, latency, memory and disk.
Collapsed rows below go into detail, ordered from the most to the least important: queries and sessions, transactions,
JVM resources, thread pools, storage, cache, the HTTP server and the individual APIs (GraphQL, REST, gRPC), change data
capture, traffic recording and readiness probes. Every panel carries a description (the ⓘ icon next to its title)
that explains what it shows and how to read it.

The same dashboard works with all supported evitaDB versions. A panel built on a metric that the monitored version
does not publish yet (or no longer publishes) stays empty and says since (or until) which version the data is
available.

#### Importing the dashboard

1. download the JSON file mentioned above,
2. in Grafana, open *Dashboards* → *New* → *Import*, upload the file and confirm,
3. pick the Prometheus data source that scrapes your evitaDB servers in the *Data source* selector at the top of the
   dashboard.

If you provision Grafana from files, put the JSON file in a folder read by a
[dashboard provider](https://grafana.com/docs/grafana/latest/administration/provisioning/#dashboards). The
[`docker/observability`](https://github.com/FgForrest/evitaDB/tree/dev/docker/observability) folder of the evitaDB
repository contains a complete local setup - Prometheus scraping an evitaDB server running on `localhost:5555` and
Grafana with the dashboard already provisioned. Start it with `docker compose up` in that folder and open
`http://localhost:3000`.

#### Adapting the dashboard to your labels

Every Prometheus installation labels the scraped metrics a little differently, so the dashboard does not hard-code the
label names. It uses two hidden constants instead:

| Constant         | Default    | Meaning                                                                                                                                                    |
|------------------|------------|------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `group_label`    | `job`      | Label that identifies one evitaDB deployment, i.e. the same server across restarts (e.g. production vs. test). Its values fill the *Deployment* selector. |
| `instance_label` | `instance` | Label that identifies one running evitaDB process. Its values fill the *Instance* selector.                                                               |

The defaults match a plain Prometheus scrape configuration, where each deployment gets its own job:

```yaml
scrape_configs:
  - job_name: evitadb-production
    metrics_path: /observability/metrics
    static_configs:
      - targets: [ 'evita-prod:5555' ]
```

If your relabeling uses other labels - in Kubernetes for example `namespace` for the deployment and `pod` for the
process - change the constants in *Dashboard settings* → *Variables* and save the dashboard. All panels, selectors
and annotations follow the new labels.

<Note type="info">

<NoteTitle toggles="false">

##### Restarts and multiple instances
</NoteTitle>

In Kubernetes every restart creates a new pod, and with it a new value of the instance label. Keep *All* selected in
the *Instance* selector to see the whole history of a deployment across restarts. The dashboard aggregates counters
with `rate`/`increase` and merges the health timelines across instances, so a restart does not break the graphs. The
annotations *Instance started* and *Version change* mark restarts and upgrades in all time-based panels.

</Note>

The *Pain index* panels in the queries section show which callers consume most of the query time. They are built on
[exported query labels](#exporting-query-labels-to-prometheus): the hidden `query_label` variable discovers the exported
dimensions from the `io_evitadb_query_exported_label_info` metric, and one panel is rendered for each of them. No
configuration is needed. Servers older than 2026.3.1 do not publish the metric; to see the pain indexes for them,
change the `query_label` variable to a custom one listing the dimensions you export.

Every exported query label multiplies the number of time series of the query histograms (latency, returned records)
by the number of its values - and each histogram already has a series per bucket. With many label values and a long
time range, the panels built from these histograms may read more raw samples than your Prometheus-compatible server
allows in a single query. VictoriaMetrics, for example, rejects such a query once it exceeds
`-search.maxSamplesPerQuery` (10<sup>9</sup> by default), and the panel shows an error instead of data. No rewrite of
the formula avoids this, because the limit counts the samples read from storage before any function is applied. The
affected panels therefore show *⏳ shorten range* in their title when the selected range is likely to hit the limit;
a shorter range gives them their data back at full resolution. If you need these panels over long ranges, raise the
limit, export fewer query labels, or pre-aggregate the histograms without the query labels using recording rules.

### JFR events

The [JFR events](https://docs.oracle.com/javacomponents/jmc-5-4/jfr-runtime-guide/about.htm#JFRUH170) can also be
associated with metrics, which are used for local diagnostics of Java applications and can provide deeper insight into
their functioning. Unlike metrics that publish different types of data (counter, gauge, ...), JFR (Java Flight Recorder) 
responds to the invocation of any of the events targeted by the current recording. It is usually desirable to
run a streaming recording that collects data on all registered events while it is running, and it can be saved to a file
when the recording stops if desired. With JFR, one can also learn how long it took to process the monitored events or
how many times each event was called during the monitored time. These internal events, which in the case of evitaDB
share a class with Prometheus metrics, carry auxiliary information (catalog name, query parameters, etc.) which can help
in solving more complex problems and finding performance bottlenecks. Among other things, of course, possible stack
traces are stored in conjunction with this data.

In evitaDB, this concept has been integrated into the aforementioned Observability API (URL: */observability/*), on which
these endpoints exist for JFR control:

#### Check recording is running

Since only one recording can be running at a time, it is necessary to check if the recording is currently running.
You can do this by calling the following endpoint:

```shell
curl -k "http://localhost:5555/observability/checkRecording" \
     -H 'Content-Type: application/json'
```

The response will be empty if there is no active JFR recording. If there is an active recording, the response will 
return a JSON object representing the task:

```json
{
  "taskType": "JfrRecorderTask",
  "taskName": "JFR recording",
  "taskId": "e36303cd-9e20-4e51-8972-2b98c9945dd4",
  "catalogName": null,
  "issued": "2024-07-22T17:20:28.157+02:00",
  "started": "2024-07-22T17:20:28.16+02:00",
  "finished": null,
  "progress": 0,
  "settings": {
    "allowedEvents": [
      "io.evitadb.query",
      "MemoryAllocation"
    ],
    "maxSizeInBytes": null,
    "maxAgeInSeconds": null
  },
  "result": null,
  "publicExceptionMessage": null,
  "exceptionWithStackTrace": null
}
```

#### List event groups to include in recording

To start recording JFR events, you must specify which JFR event groups to include in the recording.
You can list all available event groups by invoking the following endpoint:

```shell
curl -k "http://localhost:5555/observability/getRecordingEventTypes" \
     -H 'Content-Type: application/json'
```

And you will get a list of all available event groups:

```json
[
  {
    "id": "io.evitadb.cache",
    "name": "evitaDB - Formula cache",
    "description": "Formula result cache statistics and confirmed verification mismatches."
  },
  {
    "id": "io.evitadb.externalApi.graphql.instance",
    "name": "evitaDB - GraphQL API",
    "description": "evitaDB events relating to GraphQL API."
  },
  ... and more ...
]
```

The `id` property is the identification of the group, which you must specify when starting the recording. 
Other properties just describe the group.

#### Start recording

Recording is started by calling the following endpoint:

```shell
curl -k -X POST "http://localhost:5555/observability/startRecording" \
     -H 'Content-Type: application/json' \
     -d '{
           "allowedEvents": [
             "io.evitadb.query",
             "MemoryAllocation"
           ]
         }'
```

The `allowedEvents` property is an array of event group IDs that you want to include in the recording.

<Note type="info">

Only one recording can be running at a time. If you try to start a new recording while another one is running, 
the server will return an error.

</Note>

#### Stop recording

Recording can be stopped by calling the following endpoint:

```shell
curl -k -X POST "http://localhost:5555/observability/stopRecording" \
     -H 'Content-Type: application/json'
```

And you'll get similar response as when checking if the recording is running:

```json
{
  "taskType": "JfrRecorderTask",
  "taskName": "JFR recording",
  "taskId": "e36303cd-9e20-4e51-8972-2b98c9945dd4",
  "catalogName": null,
  "issued": "2024-07-22T17:20:28.157+02:00",
  "started": "2024-07-22T17:20:28.16+02:00",
  "finished": "2024-07-22T17:28:00.729+02:00",
  "progress": 100,
  "settings": {
    "allowedEvents": [
      "io.evitadb.query",
      "MemoryAllocation"
    ],
    "maxSizeInBytes": null,
    "maxAgeInSeconds": null
  },
  "result": {
    "fileId": "45cee61c-a233-4c36-ad3c-fa2325434bf6",
    "name": "jfr_recording_2024-07-22T17-20-28.157316739-02-00.jfr",
    "description": "JFR recording started at 2024-07-22T17:20:28.157619773+02:00 with events: [io.evitadb.query, MemoryAllocation].",
    "contentType": "application/octet-stream",
    "totalSizeInBytes": 180281,
    "created": "2024-07-22T17:20:28.158+02:00",
    "origin": [
      "JfrRecorderTask"
    ]
  },
  "publicExceptionMessage": null,
  "exceptionWithStackTrace": null
}
```

The main difference is that the result of a JFR recording task includes a file that you can download from the server or 
find directly in the server's export folder. The file is automatically removed after a configured period of time. The 
file has to fit into the export storage, whose total size is limited by the `sizeLimitBytes` setting of the 
[file system](configure.md#file-system-export-configuration) or [S3](configure.md#s3-export-configuration) export 
configuration. A recording that would exceed the limit stops as soon as it crosses it: it keeps nothing, and the task 
fails with an error that names the setting to raise.

<Note type="info">

Since the produced JFR files are binary and therefore not directly readable (the JDK offers a terminal utility *JMC*,
but this is not ideal in terms of readability and orientation in the output), we plan to add a visualizer to evitaLab.

</Note>

## Tracing

As an additional tool to support observability, evitaDB offers support for tracing, which is implemented here
using [OpenTelemetry](https://opentelemetry.io/).
It offers to collect useful information on all queries to the database within a request made via any of the external
APIs. This data is exported from the database using
the [OTLP exporter](https://opentelemetry.io/docs/specs/otel/protocol/exporter/) and then forwarded to
the [OpenTelemetry collector](https://opentelemetry.io/docs/collector/). The latter can sort, reduce, and forward the
data to other applications that can be used to visualize it, for example (tools like [Grafana](https://grafana.com/)
using the [Tempo](https://grafana.com/oss/tempo/) module, [Jaeger](https://www.jaegertracing.io/),...). To maximize the
effect of tracing, it is also possible to use the so-called distributed tracing method, where not only data from evitaDB
related to the executed requests will be collected and forwarded within the published query data, but also data from
consumer applications that communicate with the database using the API.

Published information (`spans` using their `spanId`) can be aggregated using the same `traceId`, where a span is
referred to in [OpenTelemetry](https://opentelemetry.io/) terminology as one specific recorded piece of information from
any application with metadata about its processing, such as the duration of execution of a given action and any other
custom attributes. A `Span` can optionally have a parent span (`parent span`), which will take care of the processing (
decision processes about keeping or discarding parts of the `span` tree) and propagating resulting decisions from
parent `spans` to their children (`child spans`).

### Tracing settings within evitaDB

As with metrics, tracing requires the *observability* API to be enabled and configured in the evitaDB config and enabled
by default. To configure it, you need to specify the URL
of [OpenTelemetry collector](https://opentelemetry.io/docs/collector/) and also the protocol (HTTP, GRPC) that the data
will be sent over.

```yaml
Observability:
  enabled: ${api.endpoints.observability.enabled:true}
  host: ${api.endpoints.observability.host:":5555"}
  exposeOn: ${api.endpoints.observability.exposeOn:"localhost:5555"}
  tlsMode: ${api.endpoints.observability.tlsMode:FORCE_NO_TLS}
  tracing:
    serviceName: ${api.endpoints.observability.tracing.serviceName:evitaDB}
    endpoint: ${api.endpoints.observability.tracing.endpoint:null}
    protocol: ${api.endpoints.observability.tracing.protocol:grpc}
```

<LS to="j,c">

When using evitaDB drivers, it is possible to pass an instance of [OpenTelemetry](https://opentelemetry.io/) that is
used within the consumer application to the driver configuration class. This instance can only be one in the
application, and since drivers are only libraries targeted for use from applications, this approach was chosen instead
of reconfiguring the [OpenTelemetry collector](https://opentelemetry.io/docs/collector/) endpoint, which is consistent
with the approach of other autoinstrumentation libraries.

</LS>

### Connecting consumer applications

[OpenTelemetry](https://opentelemetry.io/) offers first-party libraries (for selected technologies with the ability to
auto-instrument within consumer applications) to provide tracing from relevant parts such as HTTP communication or
database operations. For most applications using either implicit support or additional libraries, no additional
configuration is required to enable tracing, including auto-promotion to other services. However, the aforementioned
automated approach limits the possibilities of adding custom traces, for which the use of a tracing SDK is required to
manually create and integrate them with additional information into the tracing tree. For evitaDB there is no such
library yet and therefore you need to manually configure [OpenTelemetry](https://opentelemetry.io/) including the
mentioned [OTLP exporter](https://opentelemetry.io/docs/specs/otel/protocol/exporter/) and set
up [Context propagation](https://opentelemetry.io/docs/concepts/context-propagation/) - for supported technologies you
can find instructions on the official [OpenTelemetry](https://opentelemetry.io/) website.

The official libraries offer `inject` and `extract` methods
on [Context](https://opentelemetry.io/docs/specs/otel/context/), which can be used to set (or extract) identifiers about
the current context into the open connection of the transport layer used (HTTP, gRPC,...). This approach is heavily
integrated into [OpenTelemetry](https://opentelemetry.io/) and is compatible across all the technologies it supports,
where the use of this library is very similar and thus not difficult to integrate into multiple services.

Internally, [OpenTelemetry](https://opentelemetry.io/) uses a `traceparent` value for context propagation across services, which may look 
like this: `00-d4cda95b652f4a1592b449d5929fda1b-6e0c63257de34c92-01`.

This consists of four parts:

- **00:** represents the version of `TraceContext`, nowadays this value is immutable,
- **d4cda95b652f4a1592b449d5929fda1b:** `traceId`,
- **6e0c63257de34c92:** `spanId` - respectively, may represent `parent-span-id`,
- **01:** sampling decision, i.e. whether this span and its descendants should be published (`01` means the span will be
  published, `00` means that it won't be published).

Available SDKs provide options for getting the current tracing context containing `traceId` and `spanId` across an
application, often methods on the Context class are named `current` or `active`.

<LS to="r,g">

To connect applications using REST and GraphQL APIs, the HTTP header `traceparent` must be sent over some form of open
HTTP connection to evitaDB. The before mentioned `inject` and `extract` methods insert the `traceparent` value into the
HTTP header (or extract it from the header from the current context).

</LS>

<LS to="j,c">

To connect applications using the gRPC API, you must send in the metadata sent with queries over the gRPC channel to
evitaDB. Our recommended method at this point is to use gRPC [Interceptor](https://grpc.io/docs/guides/interceptors/).
The aforementioned `inject` and `extract` methods insert the `traceparent` value into the gRPC Metadata (or extract it
from the header of the current context).

</LS>

<LS to="j">

evitaDB provides two essential methods for tracing purposes on the `TracingContext` interface, which is used both
internally and from external APIs. These methods include:

- executeWithinBlock: creates a parent `span` which, including any other exported traces inside the passed lambda
  function, will be implicitly logged and sent to
  the [OpenTelemetry collector](https://opentelemetry.io/docs/collector/),
- executeWithinBlockIfParentContextAvailable: method for tracing if the parent context is currently open (intentionally
  some internal traces not coming from external APIs are suppressed in this way).

</LS>

#### Inclusion of the `traceId` in the logs

The trace identifiers can be also used to group application log messages by traces and spans for easier debugging of
errors that happened during a specific request. This is done using [MDC](https://www.slf4j.org/manual.html#mdc)
support. evitaDB passes the trace and span identifiers to the MDC context under `traceId` and `spanId` names.

The specific usage depends on the used implementation of the [SLF4J](https://www.slf4j.org/) logging facade. For example
in [Logback](https://logback.qos.ch/index.html) this can be done using `%X{traceId}` and `%X{spanId}` patterns in the log pattern:

```xml
<encoder>
	<pattern>%d{HH:mm:ss.SSS} %-5level %logger{10} C:%X{traceId} R:%X{spanId} - %msg%n</pattern>
</encoder>
```

## Traffic recording

In addition to the observability tools mentioned above, evitaDB also offers the ability to record all incoming traffic 
to the server. This feature is useful for debugging and development purposes, as it allows you to play back the recorded
traffic and analyse the behaviour of the server in detail. The traffic recording feature is disabled by default and must
be enabled in the server [configuration](../operate/configure.md#traffic-recording-configuration).

These settings are recommended for local development:

```yaml
  trafficRecording:
    enabled: true
    sourceQueryTracking: true      
    trafficFlushIntervalInMilliseconds: 0
```

For test/staging environments, omit `trafficFlushIntervalInMilliseconds` and leave it at the default. If you enable
traffic logging in production, disable `sourceQueryTracking` as you won't normally need to access the query source code 
in production. In production you'll probably want to set a sampling rate using `trafficSamplingPercentage`.

Besides having access to the `Active Traffic Recording` tab in evitaLab, where you can list through all sessions, 
queries, mutations and entity fetches, you can also issue a traffic reporting task that will save the traffic data in 
a ZIP file and make it available for download. This file can be used for further analysis or to replay the traffic on 
different evitaDB instances. The file has to fit into the export storage, whose total size is limited by the 
`sizeLimitBytes` setting of the [file system](configure.md#file-system-export-configuration) or 
[S3](configure.md#s3-export-configuration) export configuration. A recording that would exceed the limit stops as soon as
it crosses it: it keeps nothing, and the task fails with an error that names the setting to raise. The same applies to 
the on-demand export described below.

The recorded traffic can be browsed and filtered in evitaLab and any query can be easily executed in the corresponding 
query console on the current dataset. Records can also be filtered by custom [labels](../query/header/label.md#label), 
traceIds or protocol types. You can easily isolate sets of traffic records that relate to a single business case, such 
as a single page rendering or a single API call.

### On-demand traffic recording export

The traffic reporting task described above *starts* a fresh recording and streams it to a ZIP as it happens. When you 
instead need the traffic that is *already* buffered — the recent window the server keeps on disk regardless of whether a 
reporting task is running — use the on-demand export. It takes a consistent, one-shot snapshot of the current buffer 
window and writes it to a downloadable ZIP without starting, stopping or otherwise interrupting live recording.

The export is triggered over the gRPC traffic-recording API (`ExportTrafficRecording` on `GrpcEvitaTrafficRecordingService`), 
optionally passing a target chunk-file size in bytes; the buffered sessions are split into several `traffic_recording_*.bin` 
files of approximately that size within the archive. The resulting ZIP is retrieved like any other server export file, 
through the file-fetch API (`ListFilesToFetch` to discover it, `FetchFile` to download it), and is automatically removed 
from the server's export folder after the configured retention period.

Each `.bin` chunk contains raw, verbatim session records that can be replayed on another evitaDB instance. The archive 
also carries a `metadata.txt` summarising the run; on top of the timing and byte totals shared with the streaming report, 
the on-demand export additionally reports how many sessions were `skipped` (evicted from the buffer or write-locked by the 
live recorder while the snapshot was being walked — such sessions are counted, never partially emitted) and how many 
sessions the frozen `snapshot contained` in total. The generated file is tagged with the export task origin 
(`TrafficRecordingExportTask`, as opposed to the streaming report's `TrafficRecorderTask`), so a client listing files via 
`ListFilesToFetch` can tell on-demand exports apart from streamed recordings.

## Change data capture

Change data capture allows you to track changes happening in the database in near real-time. You can subscribe to changes
happening to catalog schema or data changes happening to entities in specific catalogs. You can also observe top-level
engine mutations such as catalog creation or removal. Feature is supported in all of your APIs — including web-based ones
such as gRPC, REST and GraphQL. More details about this feature can be found in the [Change data capture](../use/api/capture-changes.md) 
chapter.

## Reference documentation

<MDInclude>[Java Flight Recorder events](/documentation/user/en/operate/reference/jfr-events.md)</MDInclude>

<MDInclude>[Metrics](/documentation/user/en/operate/reference/metrics.md)</MDInclude>
