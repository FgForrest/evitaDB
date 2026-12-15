---
title: Java
perex: |
  The Java API is the native interface for communicating with evitaDB. It allows you to run evitaDB as an embedded
  database or to connect to a remote database server. It is designed to share common interfaces for both scenarios,
  allowing you to switch between embedded and remote without changing your code. This is particularly useful during
  development or unit testing, when you can use the embedded database and switch to the remote database in production.
date: '26.10.2023'
author: 'Ing. Jan Novotný'
preferredLang: 'java'
---

<LS to="e,c,g,r">
This chapter describes the Java driver for evitaDB and doesn't make sense for other languages. If you're interested
in the details of the Java driver implementation, please change your preferred language in the upper right corner.
</LS>
<LS to="j">
Starting evitaDB in embedded mode is described in detail in chapter [Run evitaDB](../../get-started/run-evitadb.md?lang=java).
Connecting to a remote database instance is described in chapter [Connect to a remote database](../../get-started/query-our-dataset.md?lang=java).
The same applies to [query API](../../use/api/query-data.md?lang=java) and [write API](../../use/api/write-data.md?lang=java).
So none of these topics will be covered here.

## Java remote client

In order to use a Java remote client you need only to add following dependency to your project:

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_java_driver</artifactId>
    <version>2026.3.0</version>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_java_driver:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

<Note type="info">
The driver is compiled for Java 17 and runs on Java 17 or newer. The evitaDB server requires Java 21,
but the client application does not have to run on the server's Java version.
</Note>

Java remote client builds on top of the [gRPC API](./grpc.md). The <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
is thread safe and only single instance of it is expected to be used in the application. The client internally manages
a pool of gRPC connections to handle parallel communication with the server.

<Note type="info">
The client instance is created regardless of whether the server is available. In order to verify that the server can be
reached you need to call some method on it. The usual scenario would be [opening a new session](../../get-started/create-first-database.md?lang=java#open-session-to-catalog-and-insert-your-first-entity) to existing <Term location="/documentation/user/en/index.md">catalog</Term>.
</Note>

<Note type="warning">
The <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
keeps a pool of opened resources and should be terminated by a `close()` method when you stop using it.
</Note>

### Align versions with the BOM

Import `evita_bom` to keep your evitaDB dependencies on one version. The BOM manages only evitaDB
artifacts; your application chooses its third-party library versions.

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.evitadb</groupId>
            <artifactId>evita_bom</artifactId>
            <version>2026.3.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
<dependencies>
    <dependency>
        <groupId>io.evitadb</groupId>
        <artifactId>evita_java_driver</artifactId>
    </dependency>
</dependencies>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation platform('io.evitadb:evita_bom:2026.3.0')
implementation 'io.evitadb:evita_java_driver'
```
</CodeTabsBlock>
</CodeTabs>

### Shaded driver

If your application has dependency conflicts with gRPC, Armeria, Netty, Jackson or Guava, build the
`evita_java_driver_all_in_one` jar from the
[shaded driver recipe](https://github.com/FgForrest/evitaDB/tree/dev/recipes/evita_java_driver_all_in_one).
Otherwise, depend on `evita_java_driver` directly.

Copy the recipe directory and run the following command inside it, replacing `<evitaDB version>` with
a released `evita_java_driver` version:

```shell
mvn -Drevision=<evitaDB version> install
```

The recipe requires JDK 17 or newer to build and run. To deploy the jar to your own repository, configure
that repository in the recipe POM and use `deploy` instead of `install`.

### Configuration

The minimal configuration requires only the server host and port:

```java
final EvitaClient evita = new EvitaClient(
	EvitaClientConfiguration.builder()
		.host("localhost")
		.port(5555)
		.build()
);
```

A more advanced example with TLS and timeout configuration uses flat connection settings combined with grouped TLS and
timeout options:

```java
final EvitaClient evita = new EvitaClient(
	EvitaClientConfiguration.builder()
		.host("server.example.com")
		.port(5555)
		.tls(
			ClientTlsOptions.builder()
				.useGeneratedCertificate(false)
				.serverCertificatePath(Path.of("/certs/server.crt"))
				.build()
		)
		.timeouts(
			ClientTimeoutOptions.builder()
				.timeout(10, TimeUnit.SECONDS)
				.streamingTimeout(30, TimeUnit.MINUTES)
				.build()
		)
		.retry(true)
		.build()
);
```

The full configuration is available in
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/EvitaClientConfiguration.java</SourceClass>.
The following sections describe all available options organized by configuration group.

#### Connection options

Connection settings are configured via
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientConnectionOptions.java</SourceClass>:

<dl>
    <dt>clientId</dt>
    <dd>
        <p>**Default: `gRPC client at hostname`**</p>
        <p>
          This property allows you to distinguish requests from this particular client from requests from other clients.
          This information can be used in logs or in the [troubleshooting](../../use/api/troubleshoot.md) process.
        </p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Default: `localhost`**</p>
        <p>Identification of the server on which evitaDB is running. This can be either a host name or an IP address.</p>
    </dd>
    <dt>port</dt>
    <dd>
        <p>**Default: `5555`**</p>
        <p>Identification of the server port on which evitaDB is running.</p>
    </dd>
    <dt>systemApiPort</dt>
    <dd>
        <p>**Default: `5555`**</p>
        <p>Identification of the server port on which the evitaDB system API is running. The system API is used to
        automatically set up the client certificate for mTLS or to download the server's self-signed certificate.
        See [TLS Configuration and Principles](../../operate/tls.md). The system API is not required if the server uses
        a trusted certificate and mTLS is disabled, or the server / client's private/public key pair is distributed
        "manually" with the client.</p>
    </dd>
    <dt>pingIntervalMillis</dt>
    <dd>
        <p>**Default: `30000` (30 s)**</p>
        <p>The HTTP/2 keep-alive PING interval in milliseconds. When the connection sees no traffic for this long,
        the client sends a PING; if the peer does not acknowledge it within the same interval, the connection is
        closed. The interval is therefore the *stall budget* — it must comfortably exceed the worst tolerable
        GC / CPU-starvation pause, not act as a probe frequency, otherwise a slow-but-alive call may be killed
        mid-flight; this is why the interval is 30 s rather than a much shorter probe frequency. Set `0` to disable
        the client ping entirely (the connection is then reaped by `idleTimeoutMillis` alone); any other value must
        be at least `1000` ms. The ping must also stay strictly below `idleTimeoutMillis`, otherwise the underlying
        HTTP client silently disables it — the default pair (`30000` ping, `300000` idle) satisfies this, and the
        client logs a warning if a custom pair does not. Separately, it must stay below the *server's* own
        `idleTimeoutInMillis` (see [API configuration](../../operate/configure.md#api-configuration), default 60 s)
        or the server reaps the connection before a scheduled ping ever gets a chance to run — the server's default
        is chosen with exactly this 30 s client default in mind.</p>
    </dd>
    <dt>idleTimeoutMillis</dt>
    <dd>
        <p>**Default: `300000` (300 s)**</p>
        <p>How long a pooled connection may sit with no application traffic before it is closed. This is deliberately
        **decoupled from the per-call `timeout`** (see [Timeout options](#timeout-options)): a short request deadline
        must not force the physical connection to be torn down and re-established between calls. The default of
        300 s sits comfortably above the 30 s ping, so the keep-alive watchdog stays active and healthy connections
        are kept warm — acknowledged pings count as activity, so a live connection never idles out, while a dead
        peer is detected within one ping interval. Set `0` to disable the idle timeout entirely (the connection then
        lives until closed by the peer, a ping failure, or the connection pool). Keep this value strictly above
        `pingIntervalMillis`.</p>
    </dd>
    <dt>connectTimeoutMillis</dt>
    <dd>
        <p>**Default: `10000` (10 s)**</p>
        <p>How long opening a new connection to the server may take. The limit covers the whole setup of the
        connection: the TCP connect, the TLS handshake and the HTTP/2 negotiation. A call whose connection does not
        finish them in time fails before it reaches the server. A busy client host or a slow network stretches the
        handshake, which is why the default is well above the 3.2 s the underlying HTTP client would use on its own.
        The setup cannot be left unbounded: any value of `0` or below falls back to the default.</p>
    </dd>
</dl>

#### TLS options

TLS and certificate settings are configured via
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientTlsOptions.java</SourceClass>:

<dl>
    <dt>tlsEnabled</dt>
    <dd>
        <p>**Default: `true`**</p>
        <p>When set to `true`, the client will use TLS encryption for communication with the server. When set to `false`,
        the client will use HTTP/2 without TLS encryption. Corresponding setting must be set on the server side.</p>
    </dd>
    <dt>mtlsEnabled</dt>
    <dd>
        <p>**Default: `false`**</p>
        <p>When set to `true`, the client and server will use mutual TLS authentication. The client must correctly
        identify itself using a public/private key pair that is known and trusted by the server in order to establish
        a connection. See [TLS Configuration and Principles](../../operate/tls.md).</p>
    </dd>
    <dt>useGeneratedCertificate</dt>
    <dd>
        <p>**Default: `true`**</p>
        <p>When set to `true`, the client automatically downloads the server certificate from the `system` endpoint.
        When set to `false`, the client expects the server certificate to be provided manually via
        the `serverCertificatePath` property.</p>
    </dd>
    <dt>trustCertificate</dt>
    <dd>
        <p>**Default: `false`**</p>
        <p>When set to `true`, the certificate obtained from the `system` endpoint or manually through `serverCertificatePath`
        is automatically added to the local trust store. If set to `false` and an untrusted (self-signed) certificate is
        provided, it will not be trusted by the client and the connection to the server will fail. Using `true` for this
        setting in production is generally not recommended.</p>
    </dd>
    <dt>serverCertificatePath</dt>
    <dd>
        <p>**Default: `null`**</p>
        <p>A relative path to the server certificate. Has to be provided when `useGeneratedCertificate` and `trustCertificate`
        flag is disabled and server is using non-trusted certificate (for example self-signed one). If the `useGeneratedCertificate`
        flag is off, it is necessary to set a path to the manually provided certificate, otherwise the verification
        process will fail and the connection will not be established.</p>
    </dd>
    <dt>certificateFolderPath</dt>
    <dd>
        <p>**Default: `evita-client-certificates`**</p>
        <p>A relative path to the folder where the client certificate and private key will be located,
        or if already not present there, downloaded. In the latter, the default path in the temp folder will be used.</p>
    </dd>
    <dt>certificateFileName</dt>
    <dd>
        <p>**Default: `null`**</p>
        <p>The relative path from `certificateFolderPath` to the client certificate. Must be configured if mTLS is
        enabled and `useGeneratedCertificate` is set to `false`.</p>
    </dd>
    <dt>certificateKeyFileName</dt>
    <dd>
        <p>**Default: `null`**</p>
        <p>The relative path from `certificateFolderPath` to the client private key. Must be configured if mTLS is
        enabled and `useGeneratedCertificate` is set to `false`.</p>
    </dd>
    <dt>certificateKeyPassword</dt>
    <dd>
        <p>**Default: `null`**</p>
        <p>The password for the client's private key (if one is set). Must be configured if mTLS is enabled and
        `useGeneratedCertificate` is set to `false`.</p>
    </dd>
    <dt>trustStorePassword</dt>
    <dd>
        <p>**Default: `trustStorePassword`**</p>
        <p>The password for a trust store used to store server certificates. It is used when `trustCertificate` is set
        to `true`.</p>
    </dd>
</dl>

<Note type="warning">
If `mTLS` is enabled on the server side and `useGeneratedCertificate` is set to `false`, you must provide your
manually generated certificate in settings `certificateFileName` and `certificateKeyFileName`, otherwise the verification
process will fail and the connection will not be established.
</Note>

#### Timeout options

Timeout settings are configured via
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientTimeoutOptions.java</SourceClass>:

<dl>
    <dt>timeout</dt>
    <dd>
        <p>**Default: `5`**</p>
        <p>Number of `timeoutUnit` time units the client should wait for server response before throwing an exception
        or closing connection forcefully.</p>
    </dd>
    <dt>timeoutUnit</dt>
    <dd>
        <p>**Default: `TimeUnit.SECONDS`**</p>
        <p>Time unit for `timeout` property.</p>
    </dd>
    <dt>streamingTimeout</dt>
    <dd>
        <p>**Default: `300`**</p>
        <p>Number of `streamingTimeoutUnit` time units the client should wait for server to send next streamed message
        before it cancels the stream.</p>
    </dd>
    <dt>streamingTimeoutUnit</dt>
    <dd>
        <p>**Default: `TimeUnit.SECONDS`**</p>
        <p>Time unit for `streamingTimeout` property.</p>
    </dd>
</dl>

#### Other options

The following options are configured directly on
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/EvitaClientConfiguration.java</SourceClass>:

<dl>
    <dt>threadPool</dt>
    <dd>
        <p>**Default: `ThreadPoolOptions.clientThreadPoolBuilder().build()`**</p>
        <p>Defines limits for the client-side thread pool used for asynchronous operations such as session handling
        and background tasks. The thread pool is configured using
        <SourceClass>evita_api/src/main/java/io/evitadb/api/configuration/ThreadPoolOptions.java</SourceClass>
        with the following properties:</p>
        <ul>
            <li>`minThreadCount` (default: `0`) - minimum number of threads kept alive in the pool</li>
            <li>`maxThreadCount` (default: `availableProcessors * 4`, at least `4`) - maximum number of threads</li>
            <li>`threadPriority` (default: `5`) - thread priority (1-10)</li>
            <li>`queueSize` (default: `100`) - maximum number of tasks waiting in the queue</li>
        </ul>
    </dd>
    <dt>reflectionLookupBehaviour</dt>
    <dd>
        <p>**Default: `CACHE`**</p>
        <p>The behaviour of <SourceClass>evita_common/src/main/java/io/evitadb/utils/ReflectionLookup.java</SourceClass>
        class analyzing classes for reflective information. Controls whether the once analyzed reflection information
        should be cached or freshly (and costly) retrieved each time asked.</p>
    </dd>
    <dt>openTelemetryInstance</dt>
    <dd>
        <p>**Default: `null`**</p>
        <p>OpenTelemetry instance that should be used for tracing. If set to `null`, no tracing will be performed.</p>
    </dd>
    <dt>retry</dt>
    <dd>
        <p>**Default: `false`**</p>
        <p>Whether the broader, potentially-duplicating retry rule set is active: timeouts, `503`/`504`/`UNKNOWN`
        statuses, and `429` back-off. These can match a request the server already processed (e.g. a mutation
        whose response was lost to a transport abort), so they stay opt-in. Independently of this flag, a request
        Armeria can prove never reached the server (a refused connection, or a GOAWAY received before the request's
        stream was accepted) is always retried automatically with backoff, bounded by the per-call timeout, since
        replaying it can never duplicate an already-applied mutation.</p>
    </dd>
    <dt>trackedTaskLimit</dt>
    <dd>
        <p>**Default: `100`**</p>
        <p>The maximum number of server tasks that can be tracked by the client. If the limit is reached,
         the client will stop tracking the oldest tasks.</p>
    </dd>
    <dt>changeCaptureQueueSize</dt>
    <dd>
        <p>**Default: `Flow.defaultBufferSize()`**</p>
        <p>The maximum number of change capture events that can be buffered for each subscriber.
        If this limit is reached, an error is reported to the subscriber.</p>
    </dd>
</dl>

### Schema caching

Both catalog and entity schemas are used quite often - every retrieved entity has a reference to its schema. At the same
time, the schema is quite complex and doesn't change often. It is therefore beneficial to cache the schema on the client
and avoid fetching it from the server every time it is needed.

The cache is handled by the <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaEntitySchemaCache.java</SourceClass>
class which handles two schema access scenarios:

#### Accessing last schema versions

The client maintains the last known schema versions for each catalog. It refreshes an entity's latest schema when it
fetches an entity with a newer schema version than the one cached.

#### Accessing specific schema versions

The client also maintains a cache of specific schema versions. Each time a client fetches an entity, the entity returned
from the server side carries information about the schema version it refers to. The client tries to find the schema of
that particular version in its cache, and if it is not found, it fetches it from the server and caches it. The cache is
invalidated once in a while (every minute) and the old schemas that have not been used for a long time (4 hours) are
removed.

When the client changes a schema or renames, deletes, or replaces a collection, it clears both caches for the catalog,
and clears them again when that session closes. It also clears them when a read-write session ends without confirmed
commit versions.

<Note type="info">

The above intervals are not currently configurable because we believe they are optimal for most use cases. If you need
to change them, please contact us with your specific use case and we will consider adding the configuration option.

</Note>

## SIMD bitmap kernels

When evitaDB runs embedded, its bitmap indexes compute the population-count and boolean kernels behind every
intersection, union and difference of two dense bitmaps as SIMD instructions, provided the JDK's incubating
[Vector API](https://openjdk.org/jeps/448) is resolvable. It is never resolved by default, so an embedded application
that wants those kernels starts its JVM with:

```shell
--add-modules jdk.incubator.vector
```

The JVM answers with a single `WARNING: Using incubator modules: jdk.incubator.vector` line, which is how it announces
any incubating module.

The module is optional. Where it is absent, where the CPU offers vector registers narrower than 256 bits, or where the
JVM runs without an optimizing JIT compiler, the same arithmetic is computed by scalar code that produces identical
results. evitaDB writes one line at startup naming the implementation in force and the reason for it:

```
roaring vector kernels: bitmap=vector(512-bit) array=scalar (bitmap: jdk.incubator.vector present, JIT compiler available, self-test passed; array: no usable vector implementation)
```

Setting `-Devita.roaring.vector=false` selects the scalar kernels whatever the runtime offers, which is useful when
comparing the two.

## Custom contracts

The Java API contains only two forms of the data model interfaces:

1. <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass>
   which represents a lightweight form of the entity consisting only of its primary key and entity type
2. <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass>
   which represents a partial or complete form of the entity with its data

Both are valid and easy-to-use data structures, but neither speaks the language of your business domain. Developers
generally prefer to work with their own domain objects, and we understand that. Their application would usually wrap
the evitaDB model classes into their domain objects, which would require tedious manual work.

To make this process easier, we have created a custom contract API that allows you to define your own domain objects
and map them to evitaDB entities. Model objects can be used to define entity schemas as well as to read and write
entities from and to the database. Custom contracts use [ByteBuddy](https://bytebuddy.net/#/) and [Proxycian](https://github.com/FgForrest/Proxycian)
library to create dynamic proxies of your domain objects. There is a small performance overhead associated with this,
but it is negligible compared to the time spent on communication with the database. The API is optional and can be used
in parallel to the standard API.

### Runtime requirements

The custom contracts API uses Java proxies under the hood which requires the [Proxycian](https://github.com/FgForrest/Proxycian)
library to be present on classpath at runtime. Because the API is optional, we didn't want to bloat the evitaDB
JAR with the Proxycian library. However, when developer wants to use the custom contracts API, the Proxycian library
needs to be added as dependency:

```xml
<dependency>
  <groupId>one.edee.oss</groupId>
  <artifactId>proxycian_bytebuddy</artifactId>
  <version>1.4.0</version>
</dependency>
```

and also, if the application uses [Java Modules](https://www.oracle.com/corporate/features/understanding-java-9-modules.html),
the `--add-modules` parameter needs to be used

```shell
--add-modules proxycian.bytebuddy
```

### Schema definition

The schema definition is done by annotating the domain object with the annotations from the <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation</SourceClass> package and is
described in detail in the [schema API chapter](../../use/api/schema-api.md#declarative-schema-definition).

### Entity fetching

Entity in the form of custom contract can be read from the database using dedicated methods on
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> interface:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/selective-imports.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/connectors/examples/brand-collection-setup.java,documentation/user/en/use/api/example/declarative-schema-definition.java" langSpecificTabOnly local>

[Fetching the entity using custom interface](/documentation/user/en/use/connectors/examples/custom-contract-reading.java)

</SourceCodeTabs>

<Note type="info">

The example works with the same product definition as the [example in the schema API chapter](../../use/api/schema-api.md#declarative-schema-definition)
<SourceClass>/documentation/user/en/use/api/example/declarative-model-example.java</SourceClass>.

</Note>

Read-only entity fetching is described in detail in the [read API chapter](../../use/api/query-data.md#custom-contracts).

### Entity writing

Entity in the form of custom contract can be written to the database using dedicated methods on
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> interface:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/selective-imports.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/connectors/examples/brand-collection-setup.java,documentation/user/en/use/api/example/declarative-schema-definition.java" langSpecificTabOnly local>

[Writing the entity using custom interface](/documentation/user/en/use/connectors/examples/custom-contract-writing.java)

</SourceCodeTabs>

Writing data using custom contracts is described in detail in the [write API chapter](../../use/api/write-data.md#custom-contracts).

### Data modeling recommendations

You can define a single interface for both reading and writing data in evitaDB. However, it is recommended to separate
the read and write interfaces and to use different instances of the data objects for these purposes. In other words,
to follow similar principles that evitaDB is based on and uses itself. Although this may seem more complex in
the beginning, it will pay off in the long run. The reasons behind this idea are:

1. the read instances remain immutable and can be safely shared between threads and cached in shared memory
2. the read interface is not polluted with methods that are not needed to read data, and stays clean and simple.

We call this the "sealed/open" principle, and it works like this:

#### 1. define a read only interface

You define an interface or class with final fields that are initialized in the constructor:

<SourceCodeTabs requires="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Sealed instance in custom interface](/documentation/user/en/use/connectors/examples/sealed-instance-example.java)

</SourceCodeTabs>

As you can see, the interface looks exactly like the [example in the Schema API chapter](../../use/api/schema-api.md#declarative-schema-definition)
with the only difference that this version extends the <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedInstance.java</SourceClass>
interface. The declaration signals that `<READ_INTERFACE>` is the `Product` interface and `<WRITE_INTERFACE>` is
the `ProductEditor` interface.

<Note type="info">

We expect that the read interface will be used both to read your data and to define the schema structure. It's good
practice to keep the schema definition and the data access interface in the same place.

</Note>

#### 2. define a write interface

Then you define a separate interface to modify the data:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/sealed-instance-example.java" langSpecificTabOnly local>

[Instance editor in custom interface](/documentation/user/en/use/connectors/examples/instance-editor-example.java)

</SourceCodeTabs>

Note that this interface extends the `Product` interface and adds methods for modifying the data. It also extends
the <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/InstanceEditor.java</SourceClass> interface
and specifies that the `<READ_INTERFACE>` is the `Product` interface.

#### 3. take advantage of the sealed/open principle

Now we can use the interfaces described above in the following way:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/custom-contract-writing.java" langSpecificTabOnly local>

[Opening the sealed interface](/documentation/user/en/use/connectors/examples/sealed-open-lifecycle-example.java)

</SourceCodeTabs>

The sealed/open principle is a bit more complex than the naive approach of using a single interface for both reading and
writing data, but it clearly separates the read and write scenarios, allowing you to maintain control over mutations and
their visibility in a multi-threaded environment.
</LS>
