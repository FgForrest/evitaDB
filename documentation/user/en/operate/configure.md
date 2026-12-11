---
title: Configuration
perex: This article is a complete configuration guide for evitaDB instance.
date: '14.7.2024'
author: 'Ing. Jan Novotný'
proofreading: 'done'
---

The evitaDB server is configured in YAML format and its default settings are best described by the following code
snippet:

```yaml
name: evitaDB                                     # [see Name configuration](#name)

server:                                           # [see Server configuration](#server-configuration)
  requestThreadPool:
    minThreadCount: 4
    maxThreadCount: 16
    threadPriority: 5
    queueSize: 100
  transactionThreadPool:
    minThreadCount: 4
    maxThreadCount: 16
    threadPriority: 5
    queueSize: 100
  serviceThreadPool:
    minThreadCount: 4
    maxThreadCount: 16
    threadPriority: 5
    queueSize: 100
  queryTimeoutInMilliseconds: 5s
  transactionTimeoutInMilliseconds: 5m
  closeSessionsAfterSecondsOfInactivity: 60
  dropCollationKeysAfterSecondsOfInactivity: 300
  readOnly: false
  quiet: false
  usageStatisticsTracking: true
  engineMutationProgressRetentionInSeconds: 300
  engineMutationProgressRetentionLimit: 100
  trafficRecording:
    enabled: false
    sourceQueryTracking: false
    trafficMemoryBufferSizeInBytes: 4MB
    trafficDiskBufferSizeInBytes: 32MB
    exportFileChunkSizeInBytes: 16MB
    trafficSamplingPercentage: 100
    trafficFlushIntervalInMilliseconds: 1m

storage:                                          # [see Storage configuration](#storage-configuration)
  storageDirectory: "./data"
  workDirectory: "/tmp"
  lockTimeoutSeconds: 60
  waitOnCloseSeconds: 60
  outputBufferSize: 4MB
  maxOpenedReadHandles: 80
  syncWrites: true
  computeCRC32C: true
  compress: false
  minimalActiveRecordShare: 0.5
  fileSizeCompactionThresholdBytes: 100MB
  timeTravelEnabled: false
  timeTravelSizeLimitBytes: 1GB
  minCompactionIntervalMilliseconds: 1m
  maxWasteActiveShare: 0.1

export:                                           # [see Export configuration](#export-configuration)
  fileSystem:
    enabled: null
    sizeLimitBytes: 1G
    historyExpirationSeconds: 7d
    directory: "./export"
  s3:
    enabled: null
    sizeLimitBytes: 1G
    historyExpirationSeconds: 7d
    endpoint: null
    bucket: null
    accessKey: null
    secretKey: null
    region: null
    requestTimeoutInMillis: 30s

transaction:                                      # [see Transaction configuration](#transaction-configuration)
  transactionWorkDirectory: /tmp/evita/transaction
  transactionMemoryBufferLimitSizeBytes: 16MB
  transactionMemoryRegionCount: 256
  walFileSizeBytes: 16MB
  walFileCountKept: 8
  waitForTransactionAcceptanceInMillis: 20s
  flushFrequencyInMillis: 10s
  checkpointIntervalInMillis: 1s
  conflictRingBufferSize: 65536
  conflictPolicy: ENTITY

cache:                                            # [see Cache configuration](#cache-configuration)
  enabled: false
  reflection: CACHE
  reevaluateEachSeconds: 60
  anteroomRecordCount: 100K
  minimalComplexityThreshold: 10K
  minimalUsageThreshold: 2
  cacheSizeInBytes: null

fulltext:                                         # [see Fulltext configuration](#fulltext-configuration)
  minLengthOneTypo: 4
  minLengthTwoTypos: 8
  nonFuzzyPrefix: 1
  transpositions: true
  digitsExact: true
  prefixLeg: true
  minFragmentLength: 4
  openEndedStartLength: 4

api:                                              # [see API configuration](#api-configuration)
  workerGroupThreads: 4
  idleTimeoutInMillis: 60K
  requestTimeoutInMillis: 2K  
  maxEntitySizeInBytes: 2MB
  accessLog: false
  headers:
    forwardedUri: ["X-Forwarded-Uri"]
    forwardedFor: ["Forwarded", "X-Forwarded-For", "X-Real-IP"]
    label: ["X-EvitaDB-Label"]
    clientId: ["X-EvitaDB-ClientID"]
    traceParent: ["traceparent"]
  certificate:                                    # [see TLS configuration](#tls-configuration) 
    generateAndUseSelfSigned: true
    folderPath: './evita-server-certificates/'
    custom:
      certificate: null
      privateKey: null
      privateKeyPassword: null
  endpointDefaults:
    enabled: true
    host: ":5555"
    exposeOn: "localhost:5555"
    tlsMode: FORCE_TLS
    keepAlive: true
    mTLS:
      enabled: false
      allowedClientCertificatePaths: []
  endpoints:
    system:                                       # [see System API configuration](#system-api-configuration)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: FORCE_NO_TLS
      keepAlive: null
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    graphQL:                                      # [see GraphQL API configuration](#graphql-api-configuration)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      parallelize: true
      documentCacheSizeInBytes: 16MB
      maxQueryDepth: 100
      maxQueryFieldsCount: 100000
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    rest:                                         # [see REST API configuration](#rest-api-configuration)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    gRPC:                                         # [see gRPC API configuration](#grpc-api-configuration)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      exposeDocsService: false
      streamingRequestTimeoutInMillis: 300K
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    lab:                                          # [see evitaLab configuration](#evitalab-configuration)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      gui:
        enabled: true
        readOnly: false    
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    observability:                                # [see Observability configuration](#observability-configuration)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: FORCE_NO_TLS
      keepAlive: null
      tracing:
        serviceName: evitaDB
        endpoint: null
        protocol: grpc
      allowedEvents: null
      exportedQueryLabels: null
      readinessCatalogActivationTimeoutInMillis: 300K
      errorOriginLogging: INTERNAL
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
```

<Note type="info">

<NoteTitle toggles="true">

##### Are there any shortcuts for large numbers?
</NoteTitle>

Yes there are - you can use standardized metric system shortcuts for counts and sizes (all abbreviations are
**case-sensitive**). See following table:

<Table caption="Number formats">
    <Thead>
        <Tr>
            <Th>Abbreviation</Th>
            <Th>Meaning</Th>
            <Th>Example</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>K</Td>
            <Td>one thousand</Td>
            <Td>1K &rightarrow; 1,000</Td>
        </Tr>
        <Tr>
            <Td>M</Td>
            <Td>one million</Td>
            <Td>1M &rightarrow; 1,000,000</Td>
        </Tr>
        <Tr>
            <Td>G</Td>
            <Td>one billion</Td>
            <Td>1G &rightarrow; 1,000,000,000</Td>
        </Tr>
        <Tr>
            <Td>T</Td>
            <Td>one trillion</Td>
            <Td>1T &rightarrow; 1,000,000,000,000</Td>
        </Tr>
    </Tbody>
</Table>


<Table caption="Size formats">
    <Thead>
        <Tr>
            <Th>Abbreviation</Th>
            <Th>Meaning</Th>
            <Th>Example</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>KB</Td>
            <Td>one kilobyte</Td>
            <Td>1KB &rightarrow; 1,024</Td>
        </Tr>
        <Tr>
            <Td>MB</Td>
            <Td>one megabyte</Td>
            <Td>1MB &rightarrow; 1,048,576</Td>
        </Tr>
        <Tr>
            <Td>GB</Td>
            <Td>one gigabyte</Td>
            <Td>1GB &rightarrow; 1,073,741,824</Td>
        </Tr>
        <Tr>
            <Td>TB</Td>
            <Td>one terabyte</Td>
            <Td>1TB &rightarrow; 1,099,511,627,776</Td>
        </Tr>
    </Tbody>
</Table>


<Table caption="Time formats">
    <Thead>
        <Tr>
            <Th>Abbreviation</Th>
            <Th>Meaning</Th>
            <Th>Example</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>1s</Td>
            <Td>one second</Td>
            <Td>1s &rightarrow; 1 secs</Td>
        </Tr>
        <Tr>
            <Td>m</Td>
            <Td>one minute</Td>
            <Td>1m &rightarrow; 60 secs</Td>
        </Tr>
        <Tr>
            <Td>h</Td>
            <Td>one hour</Td>
            <Td>1h &rightarrow; 3,600 secs</Td>
        </Tr>
        <Tr>
            <Td>d</Td>
            <Td>one day</Td>
            <Td>1d &rightarrow; 86,400 secs</Td>
        </Tr>
        <Tr>
            <Td>d</Td>
            <Td>one week</Td>
            <Td>1w &rightarrow; 604,800 secs</Td>
        </Tr>
        <Tr>
            <Td>y</Td>
            <Td>one year</Td>
            <Td>1y &rightarrow; 31,556,926 secs</Td>
        </Tr>
    </Tbody>
</Table>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Where is the default configuration bundled with the Docker image?
</NoteTitle>

The default configuration file is located in the file <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>.
As you can see, it contains variables that allow the propagation of arguments from the command line / environment
variables that are present when the server is started. The format used in this file is:

```
${argument_name:defaultValue}
```
</Note>

## Overriding defaults

There are several ways to override the defaults specified in the <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass> 
file on the classpath.

### Environment Variables

Any configuration property can be overridden by setting an environment variable with a specially crafted name. The name
of the variable can be calculated from the variable used in the default config file, which is always constructed from 
the path to the property in the configuration file. The calculation consists of capitalizing the variable name, 
replacing all dots with underscores, and prepending `EVITADB_`. For example, the `server.requestThreadPool.minThreadCount`
property can be overridden by setting the `EVITADB_SERVER_REQUESTTHREADPOOL_MINTHREADCOUNT` environment variable.

### Command Line Arguments

Any configuration property can also be overridden by setting a command line argument with the following format

```shell
java -jar "target/evita-server.jar" "storage.storageDirectory=../data"
```

Application arguments have priority over environment variables.

<Note type="info">

<NoteTitle toggles="true">

##### How do I set application arguments in a Docker container?

</NoteTitle>

When using Docker containers, you can set application arguments in the `EVITA_ARGS` environment variable - for example

```shell
docker run -i --rm --net=host -e EVITA_ARGS="storage.storageDirectory=../data" index.docker.io/evitadb/evitadb:latest
```

</Note>

### Custom configuration file

Finally, the configuration file can be overridden by specifying a custom configuration file in the configuration folder
specified by the `configDir` application argument. The custom configuration file must be in the same YAML format as 
the default configuration, but may only contain a subset of the properties to be overridden. It's also possible to 
define multiple override files. The files are applied in alphabetical order of their names. If you are building your 
own Docker image, you can use the following command to override the configuration file:

```shell
COPY "your_file.yaml" "$EVITA_CONFIG_DIR"
```

If you have a more complex concatenated pipeline, you can copy multiple files to this folder at different stages of 
the pipeline - but you must maintain the proper alphabetical order of the files so that overrides are applied the way
you want.

## Name

The server name is a unique name for the evitaDB server instance and should be unique for each instance (environment) 
of the evitaDB installation. If no name is specified and the default `evitaDB` is left intact, it is automatically 
appended with a hash value calculated from the server host name, the main server storage directory path and 
the timestamp of the storage directory creation. This is done to ensure that the server name is unique even if 
the server is started multiple times on the same machine. The server name is used in clients to distinguish one server 
from another and to handle unique server certificates correctly.

## Server configuration

This section contains general settings for the evitaDB server. It allows configuring thread pools, queues, timeouts:

<dl>
    <dt>requestThreadPool</dt>
    <dd>
        <p>Sets limits on the core thread pool used to serve all incoming requests. Threads from this pool handle all 
        queries and updates until the transaction is committed/rolled back. See [separate chapter](#thread-pool-configuration) 
        for more information.</p>
    </dd>
    <dt>transactionThreadPool</dt>
    <dd>
        <p>Sets limits on the transaction thread pool used to process transactions when they're committed. I.e. conflict
        resolution, inclusion in trunk, and replacement of shared indexes used. See [separate chapter](#thread-pool-configuration) 
        for more information.</p>
    </dd>
    <dt>serviceThreadPool</dt>
    <dd>
        <p>Sets limits on the service thread pool used for service tasks such as maintenance, backup creation, backup
        restoration, and so on. See [separate chapter](#thread-pool-configuration) for more information.</p>
    </dd>
    <dt>queryTimeoutInMilliseconds</dt>
    <dd>
        <p>**Default:** `5s`</p>
        <p>Sets the timeout in milliseconds after which threads executing read-only session requests should timeout and 
        abort their execution.</p>
    </dd>
    <dt>transactionTimeoutInMilliseconds</dt>
    <dd>
        <p>**Default:** `5m`</p>
        <p>Sets the timeout in milliseconds after which threads executing read-write session requests should timeout and 
        abort their execution.</p>
    </dd>
    <dt>closeSessionsAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Default:** `60`</p>
        <p>It specifies the maximum acceptable period of 
        <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> inactivity before 
        it is forcibly closed by the server side.</p>
    </dd>
    <dt>dropCollationKeysAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Default:** `300` (5 minutes); `0` retains the keys for the lifetime of the process</p>
        <p>It specifies how long a cached collation key may go uncompared before the server releases it. Sorting or
        indexing a localized attribute means consulting the JVM collator for the locale's rules, which is roughly two
        orders of magnitude more expensive than comparing two pre-computed collation keys, so evitaDB caches those keys
        per locale. A workload that compares nearly every distinct value in the corpus - a bulk import, or a large
        transaction over a sortable localized attribute - fills that cache and is much faster for it, at the cost of
        memory proportional to the number of distinct values. Steady-state query serving compares a far smaller hot
        subset and has no reason to keep paying for the import's footprint; this timeout bounds how long the unused
        remainder is kept.</p>

        <Note type="info">

        <NoteTitle toggles="true">

        ##### When is it worth setting?
        </NoteTitle>

        Releasing the keys costs a bulk import nothing - a 972 000-article localized import measured the same duration
        with the release enabled and disabled, while the release returns roughly 146 MB per locale.

        The one place it used to cost was the **first write transaction after a quiet spell**, which had to recompute
        the keys that were released: on a catalog with 640 000 distinct values that transaction grew from 7.4 s to
        12.9 s. Retention was originally unbounded for that reason. That cost came from the transaction rebuilding the
        whole distinct-value structure of its sort index, which no longer happens - an insert now anchors on its own
        value bucket and touches only a handful of values - so bounding the retention became the better default.

        Deployments that sort on very few distinct values, or that would rather hold the keys for the lifetime of the
        process, can still set `0` to restore unbounded retention.
        </Note>

        <p>Note that the *size* of the cache - the ceiling this timeout works below - is a per-locale slot count
        configured by the `evita.collationKeyCache.size` system property rather than by this file, because it has to be
        known when the cache class is loaded, long before this configuration is read; `0` there disables the caches
        altogether. Its default is derived from the maximum heap size, so it usually needs no attention.</p>
    </dd>
    <dt>readOnly</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>It switches the evitaDB server into read-only mode, where no updates are allowed and the server only provides 
           read access to the data of the catalogs present in the data directory at the start of the server instance.</p>
    </dd>
    <dt>quiet</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>It disables logging of helper info messages (e.g.: startup info). Note that it doesn't disable the main logging
           handled by the [Slf4j](https://www.slf4j.org/) logging facade.</p>
         <Note type="warning">
            This setting should not be used when running multiple server instances inside single JVM because it is currently
            not thread-safe.            
        </Note>
    </dd>
    <dt>usageStatisticsTracking</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>Controls whether the engine counts how often each index and each schema capability flag is *queried* against
           how often it is *maintained*. These are the readings behind the `BrowseIndexes` and `ListSchemaCapabilityUsage`
           management calls, and they are what tells you that a `filterable()` flag is being paid for on every write and
           never used by a single query.</p>
        <p>Switching it off gives up that diagnosis and reclaims its cost, which is mostly a footprint rather than a
           throughput one: no activity holder is allocated per index (five longs each, and a large catalog runs to
           hundreds of thousands of indexes), the query path stops resolving a capability holder per candidate plan, and
           the write path stops resolving one per touched element.</p>
        <p>Both management calls keep working with it off, and still list every index and every declared capability -
           what changes is that each row reports itself as **not measured** instead of reporting zeros. Treat that
           distinction as load-bearing: a zero request count against a live observation window reads as *"nothing uses
           this flag, drop it"*, which is a destructive conclusion to draw when the truth is that nobody was counting.</p>
    </dd>
    <dt>engineMutationProgressRetentionInSeconds</dt>
    <dd>
        <p>**Default:** `300` (5 minutes); `0` forgets the outcome immediately</p>
        <p>Every engine-level operation (creating, renaming, replacing, duplicating, activating, deactivating, deleting
           a catalog, switching it alive or changing its mutability) is tracked under a progress id. The GraphQL and
           REST system APIs hand the id to the client of a `...WithProgress` / asynchronous call, and the client
           subscribes to the progress of the operation with it. This setting specifies how long, counted from its
           completion, the outcome of a finished operation stays available, so that a client which subscribes after
           the operation has finished still learns how it ended. Running operations are never forgotten.</p>
        <p>The outcomes are kept in memory only: after a server restart, or on another node of a cluster, the id is
           unknown and the client has to read the state of the catalog instead.</p>
    </dd>
    <dt>engineMutationProgressRetentionLimit</dt>
    <dd>
        <p>**Default:** `100`; `0` retains no outcome</p>
        <p>Maximum number of finished operation outcomes retained at once (see
           `engineMutationProgressRetentionInSeconds`). Running operations never count towards the limit. The limit is
           shared by all clients and all APIs (including gRPC and the Java API), so a burst of engine operations issued by
           other clients may evict an outcome before a slow client subscribes to it.</p>
    </dd>
</dl>

### Thread pool configuration

<dl>
    <dt>minThreadCount</dt>
    <dd>
        <p>**Default:** `4`</p>
        <p>It defines the minimum number of threads in the evitaDB main thread pool, threads are used for query processing, 
        transactional updates and service tasks (vacuuming, cache revalidation). The value should be at least equal to 
        the number of machine cores.</p>
    </dd>
    <dt>maxThreadCount</dt>
    <dd>
        <p>**Default:** `16`</p>
        <p>It defines the maximum number of threads in the evitaDB main thread pool. The value should be a multiple of the 
        `minThreadCount` value.</p>
    </dd>
    <dt>threadPriority</dt>
    <dd>
        <p>**Default:** `5`</p>
        <p>It defines the priority of the threads created in the pool (for future use).</p> 
    </dd>
    <dt>queueSize</dt>
    <dd>
        <p>**Default:** `100`</p>
        <p>It defines the maximum number of tasks that can accumulate in the queue waiting for the free thread from 
        the thread pool to process them. Tasks that exceed this limit will be discarded (new requests/other tasks will 
        fail with an exception).</p>
    </dd>
</dl>

### Traffic recording configuration

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>When set to `true`, the server records all traffic to the database (all catalogues) in a single shared memory
        and disk buffer, which can optionally be persisted to file. If traffic recording is disabled, it can still be 
        enabled on demand via the API (but won't be automatically enabled and recorded). Recording is optimised for low 
        performance overhead, but should not be enabled on production systems (hence the default is `false`).</p>
    </dd>
    <dt>sourceQueryTracking</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>When set to `true`, the server will record the query in its original form (GraphQL / REST / gRPC) and track 
        sub-queries related to the original query. This is useful for debugging and performance analysis, but isn't
        necessary for traffic replay.</p>
    </dd>
    <dt>trafficMemoryBufferSizeInBytes</dt>
    <dd>
        <p>**Default:** `4MB`</p>
        <p>Sets the size in bytes of the memory buffer used for traffic recording. Even if `enabled` is set to `false`,
        this property is used when on-demand traffic recording is requested. This property affects the number of 
        parallel sessions that are recorded. All requests made in the same session must first be collected in this 
        memory buffer before they're persisted sequentially to the disk buffer.</p> 
    </dd>
    <dt>trafficDiskBufferSizeInBytes</dt>
    <dd>
        <p>**Default:** `32MB`</p>
        <p>Sets the size in bytes of the disk buffer used for traffic recording. Even if `enabled` is set to `false`,
        this property will be used when on-demand traffic recording is requested. The disk buffer represents a ring
        buffer that is indexed and available for viewing in the evitaLab interface. The larger the buffer, the more 
        historical data it can hold.</p>
    </dd>
    <dt>exportFileChunkSizeInBytes</dt>
    <dd>
        <p>**Default:** `16MB`</p>
        <p>Sets the size in bytes of the exported file chunk. The file is split into chunks of this size when exporting 
        the traffic recording contents. The chunks are then compressed and stored in the export directory.</p>
    </dd>
    <dt>trafficSamplingPercentage</dt>
    <dd>
        <p>**Default:** `100`</p>
        <p>Specifies the percentage of traffic to be captured. The value is between 0 and 100 - zero means that no 
           traffic is captured (equivalent to `enabled: false`) and 100 means that all traffic is attempted to be captured.</p>
    </dd>
    <dt>trafficFlushIntervalInMilliseconds</dt>
    <dd>
        <p>**Default:** `1m`</p>
        <p>Sets the interval in milliseconds at which the traffic buffer is flushed to disk. For development 
        (i.e. low traffic, immediate debugging) it can be set to 0. For production it should be set to a reasonable 
        value (e.g. 60000 = minute).</p>
    </dd>
</dl>

## Storage configuration

This section contains configuration options for the storage layer of the database.

<dl>
    <dt>storageDirectory</dt>
    <dd>
        <p>**Default:** `./data`</p>
        <p>It defines the folder where evitaDB stores its catalog data. The path can be specified relative to the working
        directory of the application in absolute form (recommended).</p>
    </dd>
    <dt>workDirectory</dt>
    <dd>
        <p>**Default:** Java temp directory (system property `java.io.tmpdir`)</p>
        <p>It defines the folder where evitaDB creates temporary infrastructural files with short lifespan - at most
        the lifespan of a single evitaDB instance. The path can be specified relative to the working directory of
        the application in absolute form (recommended). By default, the Java temp directory is used, but it can be
        redirected if the temp directory is too small or inappropriate for temporary working files.</p>
    </dd>
    <dt>lockTimeoutSeconds</dt>
    <dd>
        <p>**Default:** `60`</p>
        <p>It specifies the maximum amount of time the thread may wait to get an exclusive WRITE lock on the file to write 
        its data. Changing this value should not be necessary if everything is going well.</p>
    </dd>
    <dt>waitOnCloseSeconds</dt>
    <dd>
        <p>**Default:** `60`</p>
        <p>It specifies a timeout for evitaDB to wait for the release of read handles to a file. If the file handle is not 
        released within the timeout, the calling process will get an exception. Changing this value should not be 
        necessary if everything works fine.</p>
    </dd>
    <dt>outputBufferSize</dt>
    <dd>
        <p>**Default:** `4MB`</p>
        <p>Records are serialized into an in-memory buffer of this size before they are appended to the data files.
        A record that does not fit is split into several chained frames, so this value does not limit record size.
        It limits the size of one frame and of any single string or binary value inside a record. A buffer of this size
        exists only for each frame being written at that moment, plus at most two idle buffers per CPU core across all configured sizes in a
        JVM-wide pool. Every buffer keeps its exact configured size. Compression borrows an additional buffer while
        finishing a frame; the idle limit accommodates both arrays even on a single CPU.</p>
    </dd>
    <dt>maxOpenedReadHandles</dt>
    <dd>
        <p>**Default:** `number of CPUs * 20`</p>
        <p>It defines the maximum number of simultaneously opened file read handles.</p>
        <Note type="warning">
            This setting should be set in sync with file handle settings in operating system. 
            Read these articles for [Linux](https://www.baeldung.com/linux/limit-file-descriptors) or 
            [MacOS](https://gist.github.com/tombigel/d503800a282fcadbee14b537735d202c)            
        </Note>
    </dd>
    <dt>syncWrites</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>Determines whether the storage layer forces the operating system to flush the internal buffers to disk at
        regular "safe points" or not. The default is true, so that data is not lost in the event of a power failure. 
        There are situations where disabling this feature can improve performance and the client can accept the risk
        of data loss (e.g. when running automated tests, etc.).</p>
    </dd>
    <dt>computeCRC32C</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>It determines whether CRC32C checksums are calculated for written records in a key/value store, and also whether 
        the CRC32C checksum is checked when a record is read.</p>
        <p>This setting also selects **how the write-ahead log survives a crash**, which makes switching it off far more
        expensive than the checksum computation it saves. A crash can leave a record with a *hole* - bytes missing in its
        middle while later bytes reached the device - and surviving that requires either detecting the hole or
        guaranteeing it cannot occur:</p>
        <ul>
            <li>**`true`** - the WAL's cumulative CRC32C chain detects the hole and recovery truncates to the last intact
                transaction. The log can therefore be written at **one device sync per batch of transactions**, which is
                what allows commit throughput to scale with the number of concurrent writers.</li>
            <li>**`false`** - nothing can tell a hole from valid data, because the file length is unchanged and the record
                still parses, so the damage would be replayed as genuine history. The WAL is therefore opened with
                `DSYNC`, which syncs **every individual write** and so guarantees a crash can only ever leave a clean
                prefix. This is correct, but costs roughly one device sync per write instead of per batch.</li>
        </ul>
        <Note type="warning">
            It is strongly recommended that this setting be set to `true`. Besides reporting potentially corrupt records as
            early as possible, it is what allows the write-ahead log to batch its device syncs - so turning it off costs
            considerably more write throughput than the checksum computation itself ever did.
        </Note>
    </dd>
    <dt>compress</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>Specifies whether or not to compress the data. If set to true, all data will be compressed, but only those 
        whose compressed size is less than the original size will be stored in compressed form. Setting this property 
        to `true` may slow down writes (though not significantly) and increase read speed and throughput, as there's 
        less slow disk I/O involved. Currently the standard ZIP/deflate compression method is used.</p>
    </dd>
    <dt>minimalActiveRecordShare</dt>
    <dd>
        <p>**Default:** `0.5` (when waste exceeds 50% the file is compacted)</p>
        <p>Minimal share of active records in the data file. If the share is lower and the file size exceeds also
            `fileSizeCompactionThresholdBytes` limit, the file will be compacted. It means new file containing only 
            active records will be written next to original file.</p>
    </dd>
    <dt>fileSizeCompactionThresholdBytes</dt>
    <dd>
        <p>**Default:** `100MB`</p>
        <p>Minimal file size threshold for compaction. If the file size is lower, the file will not be compacted even 
            if the share of active records is lower than the minimal share.</p>
    </dd>
    <dt>timeTravelEnabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>When set to true, the data files are not removed immediately after compacting, but are kept on disk as long
        as there is history available in the WAL log. This allows a snapshot of the database to be taken at any point
        in the history covered by the WAL log. From the snapshot, the database can be restored to the exact point in
        time with all the data available at that time.</p>
        <p>How much disk that history may consume is bounded by `timeTravelSizeLimitBytes`.</p>
    </dd>
    <dt>timeTravelSizeLimitBytes</dt>
    <dd>
        <p>**Default:** `1GB`</p>
        <p>Upper bound on the disk space the retained history may occupy **on top of the active data set**, per
            catalog. The setting is inert unless `timeTravelEnabled` is `true`, because otherwise no historical data
            file is kept at all.</p>
        <p>The cost of time travel is not per transaction - it is one full data file copy per compaction, because
            with time travel enabled the compacted-away file is kept instead of deleted. Compaction fires on a single
            file's waste and size, while write-ahead log rotation fires on appended bytes, so the write-ahead log
            retention settings (`walFileSizeBytes` × `walFileCountKept`) bound WAL bytes but say nothing about disk
            bytes. This limit is what actually bounds them: whenever retained history exceeds it, the oldest
            generations are given up until it fits again.</p>
        <p>Two properties follow from how compaction works and cannot be configured away:</p>
        <p>- The limit **cannot bound peak usage below one generation**. A compaction writes the full new copy before
            the old file may be dropped, so the transient peak is roughly *active + old file* regardless of the value
            set here.</p>
        <p>- If the limit **cannot hold even a single generation**, the retained history is effectively zero and time
            travel stops working. That is the correct reading of the instruction rather than an error, so it is
            reported through a warning in the log instead of being overridden - a minimum-retention floor able to
            exceed the byte limit would break the contract this setting states.</p>
        <p>A negative value means *no limit* and restores the pre-2026.2 behavior, where retention was bounded only by
            the write-ahead log - which is the unbounded-growth characteristic this limit exists to remove. A value of
            `0` keeps no history at all.</p>
        <p>Switching the limit off does **not** switch off housekeeping: data files that no retained point in time can
            reach any more are reclaimed regardless of the value set here. Those files are not history - nothing can
            travel to them - so no budget, however generous, is a reason to keep them.</p>
    </dd>
    <dt>minCompactionIntervalMilliseconds</dt>
    <dd>
        <p>**Default:** `1m` (60000 ms)</p>
        <p>Minimal wall-clock time that must elapse since a data file's last compaction before it may be compacted
            again merely for being below `minimalActiveRecordShare`. Compacting a data file more often than this
            makes no practical sense - the I/O cost of a full-file rewrite dwarfs any savings. A file is compacted
            no earlier than this interval **unless** its active-record share drops below `maxWasteActiveShare`, in
            which case it is compacted immediately regardless of the interval. A value of `0` disables the gate
            entirely, meaning compaction happens as soon as the file is worth compacting
            (`minimalActiveRecordShare` and `fileSizeCompactionThresholdBytes` alone decide, matching pre-2026.2
            behavior). Only takes effect when `maxWasteActiveShare` is set below `minimalActiveRecordShare` -
            otherwise the interval has an empty window to defer within and is effectively a no-op.</p>
    </dd>
    <dt>maxWasteActiveShare</dt>
    <dd>
        <p>**Default:** `0.1` (90% waste)</p>
        <p>Active-record share below which compaction is forced immediately, regardless of
            `minCompactionIntervalMilliseconds`. This is the "emergency" waste ceiling - it must be set lower than
            `minimalActiveRecordShare` for `minCompactionIntervalMilliseconds` to have any effect. The default of
            `0.1` keeps the 1-minute interval above meaningfully active out of the box, instead of the override
            always subsuming it.</p>
    </dd>
</dl>

## Export configuration

This section contains configuration options for the export functionality. evitaDB supports exporting data to
either the local file system or S3-compatible storage. Only one export backend can be active at a time - if
multiple backends have `enabled: true`, an error will be thrown during startup.

### File system export configuration

Configuration for local file system export backend. This is the default backend when no explicit backend is enabled.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `null` (defaults to true if no other backend is enabled)</p>
        <p>When set to `true`, enables the local file system export backend. If both `fileSystem.enabled` and
        `s3.enabled` are `null`, the file system backend is used by default.</p>
    </dd>
    <dt>sizeLimitBytes</dt>
    <dd>
        <p>**Default:** `1G`</p>
        <p>Specifies the maximum total size of all exported files stored by this backend, including the metadata
        file kept beside each of them. If the total size exceeds this limit, the oldest files are removed until the
        total size drops below the limit.</p>
        <p>A single backup, JFR recording or traffic recording has to fit into this limit as well. One that would
        exceed it stops as soon as it crosses the limit, keeps nothing, and its task fails with an error naming this
        setting. To keep a larger file, raise the limit and restart the server.</p>
    </dd>
    <dt>historyExpirationSeconds</dt>
    <dd>
        <p>**Default:** `7d`</p>
        <p>Specifies the maximum age of exported files for this backend. Files older than the defined age will
        be removed automatically.</p>
    </dd>
    <dt>directory</dt>
    <dd>
        <p>**Default:** `./export`</p>
        <p>It defines the folder where evitaDB stores its exported files. The path can be specified relative to the working
        directory of the application or in absolute form (recommended). Files are automatically removed according to limits
        defined in `historyExpirationSeconds` and `sizeLimitBytes`.</p>
    </dd>
</dl>

### S3 export configuration

Configuration for S3-compatible storage export backend. Requires the `evita_export_s3` module on the classpath.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `null` (disabled)</p>
        <p>When set to `true`, enables the S3-compatible storage export backend. The `endpoint`, `bucket`,
        `accessKey`, and `secretKey` fields are required when S3 is enabled.</p>
    </dd>
    <dt>sizeLimitBytes</dt>
    <dd>
        <p>**Default:** `1G`</p>
        <p>Specifies the maximum total size of all exported files stored by this backend. If the total size
        exceeds this limit, the oldest files are removed until the total size drops below the limit.</p>
        <p>A single backup, JFR recording or traffic recording has to fit into this limit as well. One that would
        exceed it stops as soon as it crosses the limit, keeps nothing, and its task fails with an error naming this
        setting. To keep a larger file, raise the limit and restart the server.</p>
    </dd>
    <dt>historyExpirationSeconds</dt>
    <dd>
        <p>**Default:** `7d`</p>
        <p>Specifies the maximum age of exported files for this backend. Files older than the defined age will
        be removed automatically.</p>
    </dd>
    <dt>endpoint</dt>
    <dd>
        <p>**Default:** `null`</p>
        <p>The S3-compatible storage endpoint URL (e.g., `https://s3.amazonaws.com` for AWS S3 or
        `https://play.min.io` for MinIO). Required when S3 is enabled.</p>
    </dd>
    <dt>bucket</dt>
    <dd>
        <p>**Default:** `null`</p>
        <p>The name of the S3 bucket where exported files will be stored. Required when S3 is enabled.</p>
    </dd>
    <dt>accessKey</dt>
    <dd>
        <p>**Default:** `null`</p>
        <p>The access key for S3 authentication. Required when S3 is enabled.</p>
    </dd>
    <dt>secretKey</dt>
    <dd>
        <p>**Default:** `null`</p>
        <p>The secret key for S3 authentication. Required when S3 is enabled.</p>
    </dd>
    <dt>region</dt>
    <dd>
        <p>**Default:** `null`</p>
        <p>The AWS region for the S3 bucket (e.g., `us-east-1`). Optional - some S3-compatible services
        may not require a region.</p>
    </dd>
    <dt>requestTimeoutInMillis</dt>
    <dd>
        <p>**Default:** `30s`</p>
        <p>Specifies the timeout for establishing connections and individual socket writes and reads.
        An upload may take longer in total while its connection keeps making progress. The same value
        bounds waits for bucket operations, downloads, deletions and metadata reads. Increase this value
        if your S3 provider or network exhibits higher latencies.</p>
    </dd>
</dl>

## Transaction configuration

This section contains configuration options for the storage layer of the database dedicated to transaction handling.

<dl>
    <dt>transactionWorkDirectory</dt>
    <dd>
        <p>**Default:** `/tmp/evita/transaction`</p>
        <p>Directory on local disk where Evita creates temporary folders and files for transactional transaction. 
            By default, temporary directory is used - but it is a good idea to set your own directory to avoid problems 
            with disk space.</p>
    </dd>
    <dt>transactionMemoryBufferLimitSizeBytes</dt>
    <dd>
        <p>**Default:** `16MB`</p>
        <p>Number of bytes that are allocated on off-heap memory for transaction memory buffer. This buffer is used to 
            store temporary (isolated) transactional data before they are committed to the database.
            If the buffer is full, the transaction data are immediately written to the disk and the transaction 
            processing gets slower.</p>
        <p>Each catalog allocates its own buffer when it runs its first transaction, and the engine one more for its
            own changes, such as creating a catalog. A catalog's buffer is freed once the catalog is closed and no
            transaction uses the buffer any more - on a JDK that does not allow freeing it explicitly, when the
            garbage collector reclaims it.</p>
    </dd>
    <dt>transactionMemoryRegionCount</dt>
    <dd>
        <p>**Default:** `256`</p>
        <p>Number of slices of the `transactionMemoryBufferLimitSizeBytes` buffer.
            The more slices the smaller they get and the higher the probability that the buffer will be full and will 
            have to be copied to the disk.</p>
    </dd>
    <dt>walFileSizeBytes</dt>
    <dd>
        <p>**Default:** `16MB`</p>
        <p>Size of the Write-Ahead Log (WAL) file in bytes before it is rotated.</p>
    </dd>
    <dt>walFileCountKept</dt>
    <dd>
        <p>**Default:** `8`</p>
        <p>Number of WAL files to keep. Increase this number in combination with `walFileSizeBytes` if you want to
            keep longer history of changes.</p>
    </dd>
    <dt>waitForTransactionAcceptanceInMillis</dt>
    <dd>
        <p>**Default:** `20s`</p>
        <p>The maximum time in milliseconds the system will wait for a writing transaction to be accepted,
            i.e., written to the shared transaction WAL. This time span covers both the conflict resolution phase
            and appending to the shared WAL file. When the operation times out, the entire transaction will be
            rolled back.</p>
    </dd>
    <dt>flushFrequencyInMillis</dt>
    <dd>
        <p>**Default:** `10s`</p>
        <p>The frequency of flushing the transactional data to the disk when they are sequentially processed.
            If database process the (small) transaction very quickly, it may decide to process next transaction before
            flushing changes to the disk. If the client waits for `WAIT_FOR_CHANGES_VISIBLE` he may wait entire
            `flushFrequencyInMillis` milliseconds before he gets the response.</p>
    </dd>
    <dt>checkpointIntervalInMillis</dt>
    <dd>
        <p>**Default:** `1s`</p>
        <p>How often the data files are made durable (fsync) and the bootstrap record pointing at them is written.
            Transaction processing always writes its bytes out, but between checkpoints they only reach the operating
            system page cache - the device flush is what this interval bounds. Set to `0` to checkpoint at the end of
            every transaction processing round.</p>
        <p>This is deliberately a different cadence from `flushFrequencyInMillis`: that one bounds when changes become
            **visible**, this one bounds when they become **durable on the data files**. Durability of an acknowledged
            commit does not depend on it - the write-ahead log is the source of truth for that, and anything written
            after the last checkpoint is replayed from the WAL on restart. What the interval trades is WAL retention
            and restart replay time (both bounded by the interval) for write throughput.</p>
        <p>The gain is largest on lightly loaded systems. A checkpoint costs a fixed number of device flushes
            regardless of how many transactions it covers, so when few transactions are in flight that cost is divided
            among few of them: measured at roughly 57% of a processing round with two concurrent writers, and
            negligible with sixty-four. Raising the interval mostly helps the former case; the latter is already
            dominated by other work.</p>
        <p>The setting has no effect when `storage.syncWrites` is `false`, since there is then no device flush to
            defer in the first place.</p>
    </dd>
    <dt>conflictRingBufferSize</dt>
    <dd>
        <p>**Default:** `65536`</p>
        <p>The capacity of each catalog's in-memory ring buffer, measured in versioned conflict keys.
            It must be at least 2 because eviction needs a separate slot for the new oldest entry.
            When the buffer fills, new keys displace the oldest ones. If the buffer no longer covers
            the committing session's snapshot, the engine reconstructs the missing conflict keys from the write-ahead
            log. See [conflict resolution](../deep-dive/transactions.md#1-conflict-resolution).</p>
    </dd>
    <dt>conflictPolicy</dt>
    <dd>
        <p>**Default:** `{ policy: ENTITY }`</p>
        <p>The engine-wide default conflict resolution used to resolve conflicts with other parallel sessions during
            the transaction commit. It controls the granularity at which write conflicts are detected and serialized:
            the finer the scope, the more mutations can be processed concurrently without blocking; the coarser the
            scope, the fewer conflicts are possible, but at the cost of lower concurrency. The engine default can be
            overridden per catalog, per entity type and per schema item (attribute / associated data / reference) — see
            the [conflict resolution deep-dive](../deep-dive/transactions.md#1-conflict-resolution) for the full model.
            See the [Conflict Policies](#conflict-policies) section for a description of the available policies.</p>
        <p>The value is an object with a mandatory coarse `policy` (`NONE` / `CATALOG` / `COLLECTION` / `ENTITY`) and an
            optional `granularity` list refining the `ENTITY` scope. A bare scalar is accepted as shorthand for a
            coarse-only policy. Examples:</p>
        <ul>
            <li>`{ policy: ENTITY }` (or simply `ENTITY`) - default, conflicts detected at entity level</li>
            <li>`{ policy: ENTITY, granularity: [ENTITY_ATTRIBUTE, REFERENCE_ATTRIBUTE] }` - entity-level conflicts,
                 refined so writes to different attributes of the same entity do not conflict</li>
            <li>`{ policy: NONE }` (or simply `NONE`) - no conflict detection (last writer wins)</li>
        </ul>
    </dd>
</dl>

## Conflict Policies

Conflict policies control the granularity at which write conflicts are detected and serialized in evitaDB. When multiple
transactions attempt to modify the same data concurrently, the conflict policy determines whether these operations
conflict with each other or can proceed independently.

EvitaDB derives a conflict key for every incoming write mutation. The scope of that key is controlled by the conflict
policy: the finer the scope, the more mutations can be processed concurrently without blocking; the coarser the scope,
the fewer conflicts are possible, but at the cost of lower concurrency.

### Available Conflict Policies

<dl>
    <dt>CATALOG</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to the entire catalog. Each write to the catalog will
            be treated as potentially conflicting with any other write to the same catalog, which effectively means
            that there will be no concurrent writes to the same catalog allowed.</p>
        <p>**Use case:** Maximum safety when you need to ensure strict ordering of all catalog modifications,
            at the cost of lowest concurrency.</p>
    </dd>
    <dt>COLLECTION</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to collections within the catalog. Mutations targeting
            different collections can be processed concurrently, while concurrent mutations targeting the same collection
            will generate conflicts.</p>
        <p>**Use case:** When you need to ensure consistency within each collection independently, while allowing
            concurrent modifications to different collections.</p>
    </dd>
    <dt>ENTITY</dt>
    <dd>
        <p>**Default policy.** This policy generates conflict keys that are scoped to individual entities within
            a collection. Mutations targeting different entities can be processed concurrently, while concurrent
            mutations targeting the same entity will generate conflicts.</p>
        <p>**Use case:** Recommended for most applications. Provides good balance between concurrency and safety,
            ensuring that modifications to the same entity are properly serialized.</p>
    </dd>
    <dt>ENTITY_ATTRIBUTE</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to specific attributes of entities. Concurrent mutations
            targeting the same attribute of the same entity will generate conflicts, while mutations targeting different
            attributes, parts of the same entity or different entities can be processed concurrently.</p>
        <p>**Note:** This policy doesn't cover attributes of references, see <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/conflict/ConflictPolicy.java</SourceClass> for that.</p>
        <p>**Use case:** Maximum concurrency when different parts of the same entity can be safely modified
            independently (e.g., updating description and stock quantity of a product simultaneously).</p>
    </dd>
    <dt>REFERENCE</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to specific references of entities. Concurrent mutations
            targeting the same reference of the same entity will generate conflicts, while mutations targeting different
            references, parts of the same entity or different entities can be processed concurrently.</p>
        <p>**Use case:** When you need fine-grained control over entity relationships and want to allow concurrent
            modifications to different references of the same entity.</p>
    </dd>
    <dt>REFERENCE_ATTRIBUTE</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to specific attributes of references within entities.
            Concurrent mutations targeting the same attribute of the same reference of the same entity will generate
            conflicts, while mutations targeting different attributes, references, parts of the same entity or different
            entities can be processed concurrently.</p>
        <p>**Use case:** Finest granularity for reference attributes, allowing maximum concurrency when modifying
            different attributes of entity references.</p>
    </dd>
    <dt>ASSOCIATED_DATA</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to associated data of entities. Concurrent mutations
            targeting the same associated data of the same entity will generate conflicts, while mutations targeting
            different associated data, parts of the same entity or different entities can be processed concurrently.</p>
        <p>**Use case:** When you need to allow concurrent modifications to different associated data items of
            the same entity.</p>
    </dd>
    <dt>PRICE</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to prices of entities. Concurrent mutations
            targeting the same price of the same entity will generate conflicts, while mutations targeting different
            prices, parts of the same entity or different entities can be processed concurrently.</p>
        <p>**Use case:** When you need to allow concurrent modifications to different prices of the same entity
            (e.g., updating different price lists independently).</p>
    </dd>
    <dt>HIERARCHY</dt>
    <dd>
        <p>This policy generates conflict keys that are scoped to the hierarchy of entities. Concurrent mutations
            targeting the same position in the hierarchy of the same entity will generate conflicts, while mutations
            targeting different positions, parts of the same entity or different entities can be processed concurrently.</p>
        <p>**Use case:** When you need to ensure consistency of hierarchical relationships while allowing
            concurrent modifications to different parts of the hierarchy.</p>
    </dd>
</dl>

### Choosing the Right Conflict Policy

When selecting conflict policies for your application, consider:

1. **Concurrency requirements**: Finer-grained policies (like `ENTITY_ATTRIBUTE`, `REFERENCE_ATTRIBUTE`) allow more
   concurrent operations but require careful consideration of data dependencies.

2. **Data consistency requirements**: Coarser-grained policies (like `ENTITY`, `COLLECTION`) provide stronger
   consistency guarantees but may limit concurrency.

3. **Application patterns**: If your application frequently modifies different parts of the same entity simultaneously,
   consider using multiple fine-grained policies together.

4. **Performance vs. safety trade-off**: Start with the default `ENTITY` policy and only move to finer granularity
   if you identify specific concurrency bottlenecks.

### Last Writer Wins Mode

Set `conflictPolicy` to `{ policy: NONE }` or use the shorthand `conflictPolicy: NONE` to disable write conflict
detection where this policy applies. Concurrent writes to the same data can both commit, and the later write can
overwrite the earlier one.

## Cache configuration

The cache speeds up responses for fully or partially identical queries. The cache might in some case increase
the throughput of the system several times.

<Note type="warning">
In current version we recommend disabling the cache until [the issue #37](https://github.com/FgForrest/evitaDB/issues/37)
is resolved.
</Note>

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>This setting enables or disables the use of the cache entirely.</p>
    </dd>
    <dt>reflection</dt>
    <dd>
        <p>**Default:** `CACHE`</p>
        <p>This setting enables or disables caching of Java reflection information. The `CACHE` mode is usually recommended 
        unless you're running some kind of test.</p>
    </dd>
    <dt>reevaluateEachSeconds</dt>
    <dd>
        <p>**Default:** `60`</p>
        <p>It defines the period for re-evaluating cache adepts to be propagated to cache or pruned.
        The reevaluation may be also triggered by exceeding maximum allowed `anteroomRecordCount`, but no later than
        `reevaluateEachSeconds` since the last re-evaluation (with the exception when there is no free thread in 
        thread pool to serve this task). See [detailed caching process description](../deep-dive/cache.md).</p>
    </dd>
    <dt>anteroomRecordCount</dt>
    <dd>
        <p>**Default:** `100K`</p>
        <p>It defines the maximum number of records in cache anteroom. When this count is reached the re-evaluation
        process is automatically triggered leading to anteroom purge. The anteroom is also periodically purged
        each `reevaluateEachSeconds`. See [detailed caching process description](../deep-dive/cache.md).</p>
    </dd>
    <dt>minimalComplexityThreshold</dt>
    <dd>
        <p>**Default:** `10K`</p>
        <p>It specifies the minimum computational complexity that must be achieved to store the cached result in the 
        cache. It's sort of a virtual number, so there's no guide as to how big it should be. If the cache fills up with
        a lot of results of doubtful use, you might try to increase this threshold to higher values.</p>
    </dd>
    <dt>minimalUsageThreshold</dt>
    <dd>
        <p>**Default:** `2`</p>
        <p>It specifies the minimum number of times a computed result can be reused before it is cached. If the cache is 
        filling up with cached values with low hit ratios, you might try increasing this threshold to higher values.</p>
    </dd>
    <dt>cacheSizeInBytes</dt>
    <dd>
        <p>**Default:** `null`, which means that evitaDB uses 25% of the free memory measured at the moment it starts and loads all data into it</p>
        <p>evitaDB tries to estimate the memory size of each cached object and avoid exceeding this threshold.</p>

        <Note type="question">

        <NoteTitle toggles="true">

        ##### How do we measure the object size?
        </NoteTitle>

        Measuring the exact amount of memory each object allocates is not easy in Java, and at the moment it's only 
        an approximation from our side. According to our experience, our estimates are set higher than the reality and 
        the system stops at around 90% of the set `cacheSizeInBytes` limit (but this experience is based on OS Linux, x86_64 architecture).
        </Note>
    </dd>
</dl>

## Fulltext configuration

These options control how `textMatches` queries tolerate typos and complete the unfinished final word,
and whether to record query text-match classifications. They apply
across all catalogs. An earlier word, or a final word followed by a separator such as a space, is treated as finished.

Each item is set on its own: in the `fulltext` section of the server YAML, or through `FulltextOptions` on
`EvitaConfiguration` when evitaDB runs embedded. Items you do not set keep their built-in defaults. There is no
per-query override or schema setting. **Every option is query-side only and can change without a reindex.** Restart
the server with the new configuration to apply it.

Lengths are Unicode code points after the field analyzer normalizes the query. Each stem variant uses its own
length. The typo budget is zero below `minLengthOneTypo`, one below `minLengthTwoTypos`, and two from that threshold
onwards. A typo means an inserted, deleted or replaced character; `transpositions` controls adjacent swaps.
A deterministic predicted-time budget limits the query's total expanded postings: exact matches always remain, while
prefix and typo expansions stop at the first overflow, which can leave a required word empty and return no matches.
The exception is an unfinished final stop word, which is kept only for the longer words it may complete to: when the
budget removes all of them, the word is dropped from the query instead of left empty.

```yaml
fulltext:
  minLengthOneTypo: 4
  minLengthTwoTypos: 8
  nonFuzzyPrefix: 1
  transpositions: true
  digitsExact: true
  prefixLeg: true
  minFragmentLength: 4
  openEndedStartLength: 4
  textMatchMetric: false
```

<dl>
    <dt>minLengthOneTypo</dt>
    <dd>
        <p>**Default:** `4`; **Unit:** code points; **Allowed range:** `1`–`2147483647`, no greater than `minLengthTwoTypos`.</p>
        <p>The shortest query term that may match with one typo. Shorter terms must match exactly.</p>
    </dd>
    <dt>minLengthTwoTypos</dt>
    <dd>
        <p>**Default:** `8`; **Unit:** code points; **Allowed range:** `minLengthOneTypo`–`2147483647`.</p>
        <p>The shortest query term that may match with two typos. Equal thresholds enable two typos from the first threshold.</p>
    </dd>
    <dt>nonFuzzyPrefix</dt>
    <dd>
        <p>**Default:** `1`; **Unit:** code points; **Allowed range:** `0`–`2147483647`.</p>
        <p>The number of leading characters that must match exactly even when typos are allowed. `0` allows a typo
        in the first character. A value longer than the query term protects every character of the term;
        characters appended after it are still allowed as typos.</p>
    </dd>
    <dt>transpositions</dt>
    <dd>
        <p>**Default:** `true`; **Unit:** boolean; **Allowed values:** `true`, `false`.</p>
        <p>When `true`, swapping two adjacent characters counts as one typo. When `false`, a swap requires two ordinary edits.</p>
    </dd>
    <dt>digitsExact</dt>
    <dd>
        <p>**Default:** `true`; **Unit:** boolean; **Allowed values:** `true`, `false`.</p>
        <p>When `true`, a query term containing any Unicode digit gets no typo allowance. When `false`, it gets the
        same length-based allowance as other terms. Completion of the unfinished final word is controlled separately.</p>
    </dd>
    <dt>prefixLeg</dt>
    <dd>
        <p>**Default:** `true`; **Unit:** boolean; **Allowed values:** `true`, `false`.</p>
        <p>When `true`, the unfinished final word may match longer words beginning with it, and may also complete
        with typos once the length thresholds permit. When `false`, the final word uses ordinary whole-word matching
        with its configured typo allowance.</p>
    </dd>
    <dt>minFragmentLength</dt>
    <dd>
        <p>**Default:** `4`; **Unit:** code points; **Allowed range:** `1`–`2147483647`.</p>
        <p>The shortest unfinished final fragment that may complete to a longer word when `prefixLeg` is enabled.
        Shorter fragments use ordinary whole-word matching.</p>
    </dd>
    <dt>openEndedStartLength</dt>
    <dd>
        <p>**Default:** `4`; **Unit:** code points; **Allowed range:** `1`–`2147483647`.</p>
        <p>The shortest unfinished final fragment that may complete to a longer word with typos. It must also meet
        `minFragmentLength`, and `prefixLeg` must be enabled. Below this threshold, completion still works without
        typos and ordinary whole-word typo matching remains available.</p>
    </dd>
    <dt>textMatchMetric</dt>
    <dd>
        <p>**Default:** `false`. Set to `true` to record a classification for each completed query when the metric
        exporter or a JFR recording subscribes. See [the text-match metric](observe.md#query-text-match-metric).</p>
    </dd>
</dl>

The server supports the same overrides as other sections. For example, use the application argument
`fulltext.prefixLeg=false`, the JVM property `-Dfulltext.prefixLeg=false`, or the environment variable
`EVITADB_FULLTEXT_PREFIXLEG=false`. These replace only `prefixLeg`.

## API configuration

This section of the configuration allows you to selectively enable, disable, and tweak specific APIs.

<dl>
    <dt>workerGroupThreads</dt>
    <dd>
        <p>**Default:** `number of CPUs`</p>
        <p>Defines the number of IO threads that will be used by Armeria for accept and send HTTP payload.</p>
    </dd>
    <dt>idleTimeoutInMillis</dt>
    <dd>
        <p>**Default:** `60K`</p>
        <p>The amount of time a connection can be idle for before it is timed out. An idle connection is a connection 
            that has had no data transfer in the idle timeout period. Note that this is a fairly coarse grained approach,
            and small values will cause problems for requests with a long processing time. The default sits comfortably
            above the Java driver's default keep-alive ping interval (30 s, see
            [Connection options](../use/connectors/java.md#connection-options)) so an actively-pinging client
            connection is never reaped.</p>
    </dd>
    <dt>requestTimeoutInMillis</dt>
    <dd>
        <p>**Default:** `2K`</p>
        <p>The budget for handling a **whole request**, measured from its start until the response has been fully sent.
            This is the right shape for a unary call, where the work is one bounded round trip. It is the wrong shape
            for a long-lived streaming response, which is why the gRPC API has a separate
            [streamingRequestTimeoutInMillis](#grpc-api-configuration).</p>
    </dd> 
    <dt>maxEntitySizeInBytes</dt>
    <dd>
        <p>**Default:** `2MB`</p>
        <p>The default maximum size of a request entity. If entity body is larger than this limit then a IOException 
            will be thrown at some point when reading the request (on the first read for fixed length requests, when too 
            much data has been read for chunked requests).</p>
    </dd>
    <dt>accessLog</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>It enables / disables access log messages logging for all APIs.</p>
    </dd> 
</dl>

### Headers configuration

The headers contain sensible defaults, but you may want to override them in some cases (for example, 
the `X-Forwarded-For` header is sometimes used by proxy servers between the client and the server).

A common configuration is in the `headers` subsection of the `api`.
It allows you to configure these settings:

<dl>
    <dd>
        <p>This section contains configuration for HTTP header names that are recognized by evitaDB.</p>
        <dl>
            <dt>forwardedUri</dt>
            <dd>
                <p>**Default:** `["X-Forwarded-Uri"]`</p>
                <p>Array of header names that are recognized as forwarded URI headers. These headers are used when evitaDB is behind a proxy to determine the original URI requested by the client.</p>
            </dd>
            <dt>forwardedFor</dt>
            <dd>
                <p>**Default:** `["Forwarded", "X-Forwarded-For", "X-Real-IP"]`</p>
                <p>Array of header names that are recognized as forwarded client IP headers. These headers are used when evitaDB is behind a proxy to determine the original client IP address.</p>
            </dd>
            <dt>label</dt>
            <dd>
                <p>**Default:** `["X-EvitaDB-Label"]`</p>
                <p>Array of header names for meta labels that allow to set traffic recording labels via HTTP headers.</p>
            </dd>
            <dt>clientId</dt>
            <dd>
                <p>**Default:** `["X-EvitaDB-ClientID"]`</p>
                <p>Array of header names that are recognized as client identifier headers. These headers can be used to identify the client application making the request.</p>
            </dd>
            <dt>traceParent</dt>
            <dd>
                <p>**Default:** `["traceparent"]`</p>
                <p>Array of header names that are recognized as trace parent headers. These headers are used for distributed tracing to correlate requests across different services.</p>
            </dd>
        </dl>
    </dd>
</dl>

### TLS configuration

TLS support is enabled by default for most APIs but can be disabled individually per API in API configs.
Note that if you set that each API has different TLS settings, each API must have its own port.

Common configuration is in the `certificate` subsection of the `api`.
It allows configuring these settings:

<dl>
  <dt>generateAndUseSelfSigned</dt>
  <dd>
    <p>**Default:** `true`</p>
    <p>When set to `true`, a self-signed <Term location="/documentation/user/en/operate/tls.md">certificate authority</Term> 
    <Term location="/documentation/user/en/operate/tls.md">certificate</Term> and its 
    <Term location="/documentation/user/en/operate/tls.md">private key</Term> are automatically generated on server startup 
    and used to communicate with clients.</p>
  </dd>
  <dt>folderPath</dt>
  <dd>
    <p>**Default:** the sub-folder `evita-server-certificates` in the working directory</p>
    <p>It represents a path to a folder where the generated authority certificate and its private key are stored.
    This setting is used only when `generateAndUseSelfSigned` is set to `true`.</p>
  </dd>
  <dt>custom</dt>
  <dd>
    <p>This section allows you to configure an externally supplied <Term location="/documentation/user/en/operate/tls.md">certificate</Term>. 
    It is only used if the `generateAndUseSelfSigned` is set to `false`.</p>
    <p>The section requires these nested settings:</p>
      - **`certificate`**: path to the public part of the certificate file (*.crt)
      - **`privateKey`**: path to the private key of the certificate (*.key)
      - **`privateKeyPassword`**: password for the private key

    <Note type="info">

    <NoteTitle toggles="false">
        
    ##### Tip

    </NoteTitle>

      It is recommended to provide the private key password using command line argument (environment variable) 
      `api.certificate.custom.privateKeyPasssword` and store id in a CI server secrets vault.
    </Note>

    <Note type="question">

    <NoteTitle toggles="true">
    
    ##### Is there an alternative to this manual configuration?

    </NoteTitle>

    Yes there is. You can use standardized way importing the 
    <Term location="/documentation/user/en/operate/tls.md">certificate authority</Term> 
    <Term location="/documentation/user/en/operate/tls.md">certificate</Term> to the Java trust store. This procedure is
    described in great detail in [this article](https://medium.com/expedia-group-tech/how-to-import-public-certificates-into-javas-truststore-from-a-browser-a35e49a806dc).

    </Note>
  </dd>
</dl>

If no custom certificate is configured, the server will not start and an exception will be thrown. The server doesn't
provide an unsecured connection for security reasons.

### Default endpoint configuration

Default endpoint settings are used as the basis for all endpoints unless overridden in the specific endpoint.
This allows you to set common settings for all endpoints in one place. The server merges user configuration over
its bundled configuration, then fills every missing or `null` endpoint key from `api.endpointDefaults`. An unquoted
empty YAML value (for example, `tlsMode:`) is also `null` and follows this rule. Setting only
`api.endpoints.system.tlsMode: null` therefore inherits the shared `FORCE_TLS` value; use `FORCE_NO_TLS` to keep
that endpoint on plain HTTP.

When both the shared and endpoint `tlsMode` are `null`, the options use the endpoint's own default: `FORCE_TLS`
for GraphQL, REST, gRPC and evitaLab, and `FORCE_NO_TLS` for system and observability. These defaults also apply
when constructing endpoint options programmatically without a TLS mode.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>It enables / disables a particular web API.</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>It specifies the host and port that a particular API should listen on. If the host is not defined, 
        the wildcard address `0.0.0.0` for IPv4 and `::` for IPv6 is used instead. If the host is defined as a valid 
        IP address, it's used directly. If the domain name is specified, it's translated into an IP address by the Java 
        DNS lookup and used instead (the resolved IP address may not be the one, you expected - but the result IP is 
        logged to the log and console during the evitaDB server startup, so you can easily check it there).</p>
        <p>You may define multiple hosts / ports separated by a comma. The server will listen on all of them.</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost`</p>
        <p>When evitaDB is running in a Docker container and the ports are exposed on the host systems 
           the internally resolved local host name and port usually don't match the host name and port 
           evitaDB is available on that host system.</p> 
        <p>The `exposeOn` property allows you to override not only the external hostname, scheme, but also to specify 
        an external port, but the minimum configuration is the hostname. If you don't specify scheme / port, exposed 
        host will assume that the default scheme / port configured for a web API should be used.</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_TLS`</p>
        <p>Whether to enable the [TLS](./tls.md) for a particular API. Three modes are available:</p>
        <ol>
            <li>`FORCE_TLS`: Only encrypted (TLS) communication is allowed.</li>
            <li>`FORCE_NO_TLS`: Only unencrypted (non-TLS) communication is allowed.</li>
            <li>`RELAXED`: Both variants will be available, depending on the client's choice.</li>
        </ol>
        <p>Names are case-sensitive and must exactly match `FORCE_TLS`, `FORCE_NO_TLS` or `RELAXED`.
        Any other non-null value an endpoint ends up with, whether set on the endpoint or inherited from
        `api.endpointDefaults`, fails server startup with a configuration error identifying the invalid value and
        accepted names. This includes a quoted empty string (`""`). A shared value that no endpoint inherits, because
        every endpoint sets its own, is never used and therefore not checked. A `null` value follows the inheritance
        rule above.</p>
    </dd>
    <dt>keepAlive</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>If this is set to false server closes connection via HTTP `connection: close` after each request.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>It enables / disables [mutual authentication](tls.md#mutual-tls) for a particular API.</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>It allows you to define zero or more file paths pointing to public <Term location="/documentation/user/en/operate/tls.md" name="certificate">client certificates</Term> that can only communicate with the API.</p>
    </dd>
</dl>

### GraphQL API configuration

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_TLS`</p>
        <p>Accepted values: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; unknown names fail startup.</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>parallelize</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>Controls whether GraphQL queries and mutations are executed asynchronously on the evitaDB engine thread
        pools - queries on the `requestThreadPool`, mutations on the `transactionThreadPool` (see
        [server configuration](#server-configuration)) - which lets the top-level fields of a single query be fetched
        concurrently. When `false`, they run on the thread that processes the request. Subscriptions are not
        affected.</p>
    </dd>
    <dt>documentCacheSizeInBytes</dt>
    <dd>
        <p>**Default:** `16MB`</p>
        <p>Approximate memory budget of the cache of parsed and validated GraphQL documents. When the same query text
        is sent repeatedly (typically a front store sending static queries with values passed as variables), it is
        lexed, parsed and validated only once and the cached document is reused by subsequent requests. Only
        successfully validated documents are cached, invalid queries are processed on every request.</p>
        <p>The budget applies to **each GraphQL instance separately** - i.e. to the data API and the schema API of
        every catalog and to the system API - so the total memory used may be a multiple of this value. The size of
        a cached document is estimated as 1 KB plus 8 times the length of its query text (measured on real
        e-commerce queries, a parsed document retains roughly 6.3-7.4 times the size of its text, tiny documents
        are dominated by a fixed cost of several hundred bytes). The cache of a catalog is
        discarded whenever its GraphQL schema is rebuilt (e.g. after a catalog schema change).</p>
        <p>Set to `0` to disable the cache. Negative values are rejected.</p>
    </dd>
    <dt>maxQueryDepth</dt>
    <dd>
        <p>**Default:** `100`</p>
        <p>Maximum depth of field selections in a GraphQL query, with fragments expanded. A deeper query is rejected
        with a validation error before it is executed. The limit is checked on the query document sent by the
        client, so it does not depend on the size of the catalog schema or of the result.</p>
        <p>Introspection queries are additionally capped by graphql-java to a depth of 20 and 500 fields, whatever
        the configured limits are.</p>
        <p>The value must be positive.</p>
    </dd>
    <dt>maxQueryFieldsCount</dt>
    <dd>
        <p>**Default:** `100000`</p>
        <p>Maximum number of fields in a GraphQL query, counted with every fragment spread expanded. A query with more
        fields is rejected with a validation error before it is executed. Like `maxQueryDepth`, the limit protects
        the server against needlessly expensive documents and applies to the query document, not to the result.</p>
        <p>The value must be positive.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
</dl>

### REST API configuration

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_TLS`</p>
        <p>Accepted values: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; unknown names fail startup.</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
</dl>

### gRPC API configuration

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_TLS`</p>
        <p>Accepted values: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; unknown names fail startup.</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeDocsService</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>It enables / disables the gRPC service, which provides documentation for the gRPC API and allows to
        experimentally call any of the services from the web UI and examine its output.</p>
    </dd>
    <dt>streamingRequestTimeoutInMillis</dt>
    <dd>
        <p>**Default:** `300K`</p>
        <p>How long a **streaming** RPC may make no progress before the server abandons it. Unlike the shared
            [requestTimeoutInMillis](#api-configuration) this bounds *silence* rather than total duration: it is
            re-armed every time a message is handed to the transport, so a slow but steadily progressing transfer never
            reaches it however long it runs.</p>
        <p>A whole-request budget cannot serve a stream, because a download's duration is a function of the file's size
            and the link's speed - neither of which the server knows. Size this against the slowest client you intend to
            serve: it must comfortably exceed the time a **single message** takes to reach that client. Lowering it
            towards `requestTimeoutInMillis` reintroduces a minimum viable link speed for large downloads - the file
            download RPC streams 1 MB chunks, so a 2 s budget would demand roughly 4 Mbit/s sustained.</p>
        <p>The same value bounds how long a server worker stays parked waiting for a client that has stopped reading, so
            it is also the point at which such a stream is abandoned with `DEADLINE_EXCEEDED`. A non-positive value
            falls back to the default.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
</dl>

### System API configuration

There is a special `api.endpoints.system` endpoint that allows access over the unsecured HTTP protocol (its `tlsMode`
defaults to `FORCE_NO_TLS`). It shares the port with the other APIs by default. The endpoint allows anyone to
download the public part of the server certificate at `/system/server.crt` whenever at least one endpoint requires
TLS. This URL is printed at start-up in both generated and custom certificate modes. When
`api.certificate.generateAndUseSelfSigned` is `false`, it serves `api.certificate.custom.certificate`.
Before trusting a certificate downloaded over plain HTTP, verify it against the server's
[start-up fingerprint](tls.md#default-mtls-behaviour-not-secure).

It also allows downloading the default client private/public key pair if `api.certificate.generateAndUseSelfSigned` and
any of `api.*.mTLS` are both set to `true`. See [default unsecure mTLS behaviour](tls.md#default-mtls-behaviour-not-secure) for
more information. Client certificates and private keys are not distributed in custom mode.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_NO_TLS`</p>
        <p>Accepted values: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; unknown names fail startup.</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
</dl>

### evitaLab configuration

evitaLab configuration primarily provides access to all enabled evitaDB APIs for the [evitaLab web client](https://github.com/lukashornych/evitaLab).
Besides that, it can also expose and serve an entire embedded version of the evitaLab web client. In default configuration,
it will expose the embedded evitaLab web client with preconfigured connection to the evitaDB server based on configuration
of other APIs.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_TLS`</p>
        <p>Accepted values: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; unknown names fail startup.</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>gui</dt>
    <dd>
        <p>[See config](#gui-configuration)</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
</dl>

#### GUI configuration

This configuration controls how the actual evitaLab web client will be served through HTTP protocol.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default**: `true`</p>
        <p>Whether evitaDB should serve the built-in evitaLab web client alongside the evitaLab API.</p>
    </dd>
    <dt>readOnly</dt>
    <dd>
        <p>**Default**: `false`</p>
        <p>Whether the evitaLab web client should be served in read-only mode. This means that it's runtime data and
        configuration cannot be changed. It doesn't mean that it will not allow you to change the data
        of an accessed evitaDB instance. This must be configured at the [scope of the evitaDB instance](#server-configuration).</p>
    </dd>
</dl>

### Observability configuration

The configuration controls all observability facilities exposed to the external systems. Currently, it's the endpoint
for scraping Prometheus metrics, OTEL trace exporter and Java Flight Recorder events recording facilities.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Default:** `true`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default:** `:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Default:** `localhost:5555`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Default:** `FORCE_NO_TLS`</p>
        <p>Accepted values: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; unknown names fail startup.</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>tracing.serviceName</dt>
    <dd>
        <p>**Default:** `evitaDB`</p>
        <p>Specifies the name of the service the traces should be published for.</p>
    </dd>
    <dt>tracing.endpoint</dt>
    <dd>
        <p>**Default:** `null`</p>
        <p>Specifies the URL to the [OTEL collector](https://opentelemetry.io/docs/collector/) that collects the traces.
        It's a good idea to run the collector on the same host as evitaDB so that it can further filter out traces and
        avoid unnecessary remote network communication.</p>
    </dd>
    <dt>tracing.protocol</dt>
    <dd>
        <p>**Default:** `grpc`</p>
        <p>Specifies the protocol used between the application and the OTEL collector to pass the traces. Possible 
        values are `grpc` and `http`. gRPC is much more performant and is the preferred option.</p>
    </dd>
    <dt>exportedQueryLabels</dt>
    <dd>
        <p>**Default:** `null` (nothing exported)</p>
        <p>List of [query label](../query/header/label.md) names whose value is exposed as a Prometheus dimension on
        query metrics. The names are arbitrary and operator-chosen - evitaDB reserves none - and each is exposed under
        its Prometheus-sanitized form. Unlike most other configuration lists in evitaDB, an unset or empty list means
        *nothing* is exported, not everything - see the [label cardinality safety notes](../query/header/label.md#label-cardinality-and-prometheus-export)
        for why this default is inverted. Inherently high-cardinality labels (`trace-id`, `client-id`, `ip-address`,
        `uri`) are reserved and rejected at startup.</p>
    </dd>
    <dt>readinessCatalogActivationTimeoutInMillis</dt>
    <dd>
        <p>**Default:** `300K` (five minutes)</p>
        <p>How long, in milliseconds, the [readiness probe](observe.md#readiness-probe) waits for GraphQL and REST to
        finish activating a catalog once it has been loaded from disk - that is, to build the catalog's APIs. An API
        that fails to activate the catalog, or does not finish within this time, is logged as an error and no longer
        holds the probe back, so the server always becomes ready. The time is measured for each catalog separately,
        from the moment it finishes loading, so with several catalogs the limits do not add up: the catalogs hold the
        probe back at most this long after the last of them finishes loading. Loading itself is not limited - a catalog
        keeps the probe waiting for as long as it loads. The value must be greater than zero. The setting applies even
        when the observability endpoint itself is disabled.</p>
    </dd>
    <dt>errorOriginLogging</dt>
    <dd>
        <p>**Default:** `INTERNAL`</p>
        <p>Selects which error hierarchies have the place they were created written to the log the first time that
        place is seen. The error metrics themselves are unaffected - `io_evitadb_errors_total` and
        `io_evitadb_client_errors_total` are always collected, under exactly the same names and labels, whichever
        mode is in force.</p>
        <p>Those metrics count an exception being *constructed* and carry nothing but the class name, so an error
        that is swallowed - or thrown at a caller that has already disconnected - moves the counter while leaving no
        failed response, no error span and no log line. This setting is what turns such a counter movement into a
        location you can open.</p>
        <p>Possible values are `NONE` (never resolve or log an origin), `INTERNAL` (internal errors only - these are
        faults by definition and rare) and `ALL` (also client errors, which are raised on ordinary rejection paths
        and are therefore far more frequent). The first sighting of each place is logged at `WARN` with a full stack
        trace; after that it is only counted, and re-logged when the count reaches a power of ten. Java errors are
        never included: the JVM throws pre-allocated `OutOfMemoryError` instances without running a constructor, and
        allocating a log message inside one is a good way to turn a survivable failure into a fatal one.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Default:** `false`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Default:** `[]`</p>
        <p>See [default endpoint configuration](#default-endpoint-configuration)</p>
    </dd>
</dl>
