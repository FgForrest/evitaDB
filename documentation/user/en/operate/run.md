---
title: Running
perex: |
    If you want to run evitaDB as a separate service on your server, you can use Docker. This chapter describes how to
    run evitaDB in Docker and how to configure it.
date: '17.1.2023'
author: 'Jan Novotný'
proofreading: 'done'
---

The Docker image is based on the Azul Zulu OpenJDK 27 image (see <SourceClass>docker/Dockerfile</SourceClass>)
and is published to [Docker Hub](https://hub.docker.com/repository/docker/evitadb/evitadb/general).

### Install Docker

Before we get started, you need to install Docker. You can find instructions for your platform in the
[Docker documentation](https://docs.docker.com/get-docker/).

### Pull and run image

Once Docker is installed, you need to grab the evitaDB image from
[Docker Hub](https://hub.docker.com/repository/docker/evitadb/evitadb/general) and create a container.
You can do both in one command using `docker run`. This is the easiest way to run evitaDB for testing purposes:

```shell
# Linux variant: run on foreground, destroy container after exit, use host ports without NAT
docker run --name evitadb -i --rm --net=host \       
       index.docker.io/evitadb/evitadb:latest

# Windows / MacOS: there is open issue https://github.com/docker/roadmap/issues/238
# and you need to open ports manually and propagate host IP address to the container
docker run --name evitadb -i --rm -p 5555:5555 \       
       index.docker.io/evitadb/evitadb:latest
```

When you start the evitaDB server you should see the following information in the console output:

```plain
            _ _        ____  ____
  _____   _(_) |_ __ _|  _ \| __ )
 / _ \ \ / / | __/ _` | | | |  _ \
|  __/\ V /| | || (_| | |_| | |_) |
 \___| \_/ |_|\__\__,_|____/|____/

You'll see some version here
Visit us at: https://evitadb.io

Server certificate fingerprint:         You'll see some fingerprint here
API `graphQL` listening on              https://your-server:5555/gql/
API `rest` listening on                 https://your-server:5555/rest/
API `gRPC` listening on                 https://your-server:5555/
API `system` listening on               http://your-server:5555/system/
```

<Note type="info">

<NoteTitle toggles="true">

##### What do the arguments of the command mean?
</NoteTitle>

<Table>
    <Thead>
        <Tr>
            <Th>Argument</Th>
            <Th>Description</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>`--name`</Td>
            <Td>
                gives a container a name `evitadb`.

                if you don't give the container a name, Docker will generate a random name for it.
            </Td>
        </Tr>
        <Tr>
            <Td>`-i`</Td>
            <Td>
                keeps STDIN open - the container will run in the foreground, and you'll see the container's
                standard/error output in the console. in the console, and you can stop the container by sending it
                a terminal signal (usually the the key combination `Ctrl`+`C`, or `Command`+`.` on MacOS).
            </Td>
        </Tr>
        <Tr>
            <Td>`--rm`</Td>
            <Td>
                removes the file system (data) created by evitaDB, by using this command there will be nothing left on
                your system when evitaDB is stopped, this argument is especially useful for testing purposes
            </Td>
        </Tr>
        <Tr>
            <Td>`--net=host`</Td>
            <Td>
            instructs Docker to use directly host system network stack, this way evitaDB behaves as if it runs directly
            on the host system network-wise, if the port configured in evitaDB configuration is already used on the
            system, Evita fails to set up appropriate web API (see next chapter for port remapping or
            [evitaDB configuration](../operate/configure.md) for specifying open ports)
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

#### Open / remap ports

The simplified command shares the network with the host, which is not always the best approach. You can selectively
open/re-mapping ports opened inside the Docker container in the following way:

```shell
# run on foreground, destroy container after exit, use exact mapping for host ports
docker run --name evitadb -i --rm \
        -p 5555:5555 \              
        index.docker.io/evitadb/evitadb:latest
```

<Note type="info">

The `-e "EVITA_ARGS=api.endpointDefaults.exposeOn=localhost"` argument is should be used when evitaLab and/or Open API 
schema is generated and used from the host system the docker container is running on. This argument is not necessary 
when container shares the network with the host using argument `--net=host`. Argument tells evitaDB running in container 
to use `localhost` as a domain for generated URLs in the schemas and the evitaLab network requests. Otherwise it would 
use the container inner hostname as a domain, which is not accessible from the outer host system.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### What do the arguments of the command mean?
</NoteTitle>

<Table>
    <Thead>
        <Tr>
            <Th>Argument</Th>
            <Th>Description</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>`-p`</Td>
            <Td>
            port remapping in the format `host port`:`container port`, so you could remap default ports opened by
            evitaDB inside the container to different ports on the host system.
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

### Configure database persistent storage

For regular use, you'll probably want to specify the folder for storing evitaDB data and easily access it in the host's
file system structure. You can specify any (initially) empty host folder to store the evitaDB database files:

```shell
## run on foreground, use host ports without NAT, specify your own data directory
docker run -i --net=host \
-v "__data_dir__:/evita/data" \
index.docker.io/evitadb/evitadb:latest
```

<Note type="info">
You will need to replace `__data_dir__` with the path to the folder on your host system.
</Note>

The folder begins to fill with data as you create your first catalogs and collections of entities. The organisation of
folder will look like this:

```plain
├── catalogA
├── catalogB
└── catalogC
```

Each folder will contain one or more files representing the contents of the catalog.

<Note type="question">

<NoteTitle toggles="true">

##### Do you want to know more about DB files, backup and restore?
</NoteTitle>

More details about the folder structure and file contents are documented in the
[back-up and restore chapter](../operate/backup-restore.md).

</Note>

### Configure the evitaDB in the container

You can control all evitaDB settings in the container using environment variables specified in `run` command:

```shell
## run interactively, use host ports without NAT, specify your own data directory and additional configuration options
docker run --name evitadb -i --net=host \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
-e "EVITA_JAVA_OPTS=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5000" \
-e "EVITA_ARGS=api.endpoints.graphQL.enabled=false api.endpoints.grpc.enabled=false" \
index.docker.io/evitadb/evitadb:latest
```

<Note type="info">
The example command above runs evitaDB and opens Java debug on port `5000`. It also disables the GraphQL and gRPC web
APIs and leaves only the REST API running (by default evitaDB starts all available APIs).
</Note>

You can take advantage of all the following variables:

<Table caption="List of all configurable environment variables">
    <Thead>
        <Tr>
            <Th>Variable name</Th>
            <Th>Meaning</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>**`EVITA_CONFIG_DIR`**</Td>
            <Td>Path to the directory with configuration files, default: `/evita/conf/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_STRICT_CONFIG_FILE_CHECK`**</Td>
            <Td>Optional flag that may set configuration file validations to strict. Default: `false`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_STORAGE_DIR`**</Td>
            <Td>Path to storage directory, default: `/evita/data/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_EXPORT_DIR`**</Td>
            <Td>Path to export directory (temporary storage for backups and exports), default: `/evita/export/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_CERTIFICATE_DIR`**</Td>
            <Td>Path to directory with automatically generated server certificates. Default: `/evita/certificates/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_LOG_FILE`**</Td>
            <Td>Path to the Logback configuration file, default: `/evita/logback.xml`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_JAVA_OPTS`**</Td>
            <Td>Java commandline arguments
            (list of basic arguments [can be found here](https://docs.oracle.com/en/java/javase/27/docs/specs/man/java.html#overview-of-java-options)),
            empty by default. When starting `evita-server.jar` yourself, use the same JVM options as
            `docker/entrypoint.sh`. They allow schema expressions to create proxies and Netty to load native libraries.</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_ARGS`**</Td>
            <Td>
            evitaDB server command-line arguments, default: none (empty string)

            the list of all available arguments is given in the configuration file:
            <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>
            the format of the argument is visible in the variables `${argument_name:default_value}`

            to pass an argument to a Java aplication, you need to prefix it with `-D`, the correct argument name for
            variable `${storage.lockTimeoutSeconds:50}` is `-Dstorage.lockTimeoutSeconds=90`
            </Td>
        </Tr>
    </Tbody>
</Table>

### Native memory for transactions

Reserve room in the container memory limit for the transaction buffers in addition to the Java heap.
The engine and each catalog allocate up to `transaction.transactionMemoryBufferLimitSizeBytes` on first use.
These buffers use native memory outside the JVM's direct buffer pool. The `-XX:MaxDirectMemorySize` limit
does not cover them.

### SIMD bitmap kernels

The image starts the server with `--add-modules jdk.incubator.vector`, which resolves the JDK's incubating
[Vector API](https://openjdk.org/jeps/448). evitaDB's bitmap indexes use it for the population-count and boolean
kernels that sit behind every intersection, union and difference of two dense bitmaps, so those run as SIMD
instructions on a CPU that offers vector registers at least 256 bits wide.

The module is optional. When it is absent from the runtime, when the CPU offers only narrow vectors, or when the JVM
runs without an optimizing JIT compiler (`-Xint`, `-XX:TieredStopAtLevel` below 4), the same arithmetic is computed by
scalar code that produces identical results. Which of the two is in force is reported in a single line at startup:

```
roaring vector kernels: bitmap=vector(512-bit) array=scalar (bitmap: jdk.incubator.vector present, JIT compiler available, self-test passed; array: no usable vector implementation)
```

The JVM also prints one `WARNING: Using incubator modules: jdk.incubator.vector` line, which is how the JDK announces
any incubating module.

Two system properties control the selection, both intended for diagnosis:

<Table caption="System properties selecting the bitmap kernels">
    <Thead>
        <Tr>
            <Th>Property</Th>
            <Th>Meaning</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>**`-Devita.roaring.vector=false`**</Td>
            <Td>Runs the scalar kernels regardless of what the runtime offers</Td>
        </Tr>
        <Tr>
            <Td>**`-Devita.roaring.vector.bitmap=false`**</Td>
            <Td>Runs the scalar kernels for the dense-bitmap arithmetic only</Td>
        </Tr>
    </Tbody>
</Table>

Pass either through `EVITA_JAVA_OPTS`.

<Note type="info">

<NoteTitle toggles="true">

##### Alternative way to configure evitaDB
</NoteTitle>

You can also provide the entire configuration YAML file using a special volume in the following way:

</Note>

```shell
## run interactively, destroy container after exit, use host ports without NAT, specify your own data directory and configuration file
docker run --name evitadb -i --net=host \
-v "__config_file__:/evita/conf/evita-configuration.yaml" \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
index.docker.io/evitadb/evitadb:latest
```

You need to replace `__config_file__` with the path to the YAML file and `__data_dir__`, `__certificate_dir__` with
existing folders on the host file system.

<Note type="info">

The contents should match the default configuration file
<SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>, but you can specify constants instead
of variables in certain settings.

</Note>

### Check the container status

You can check the container status by running the `docker ps' command, and you'll see similar output:

```shell
host@username:~ $ docker ps
CONTAINER ID   IMAGE                    COMMAND            CREATED         STATUS         PORTS     NAMES
0e4483f9c32e   evitadb/evitadb:latest   "/entrypoint.sh"   7 seconds ago   Up 6 seconds             evitadb
```

<Note type="info">

If you are using the host network stack (`--net=host`), you won't see any ports in the output. If you use [remap/open ports](#open--remap-ports)
you will also see the ports configuration here.

</Note>

### Check statuses of the APIs

To check the status of all enabled APIs, use the `curl` command and our [readiness probe](./observe.md#readiness-probe).
This probe verifies that APIs are ready to serve requests via internal HTTP calls and returns their status in a single 
response.

You can also check statuses of the GraphQL and the REST API manually by using the `curl` command.

#### GraphQL

For GraphQL API run (applies to default evitaDB configuration):
```shell
curl -k -X POST "https://localhost:5555/gql/system" \
  -H 'Content-Type: application/json' \
  -d '{"query":"{liveness}"}'
```
this should return following confirmation about liveness status of the GraphQL API:
```json
{"data":{"liveness":true}}
```

#### REST

For REST API run (applies to default evitaDB configuration):
```shell
curl -k "https://localhost:5555/rest/system/liveness" \
  -H 'Content-Type: application/json'
```
this should return following confirmation about liveness status of the REST API:
```json
{"liveness":true}
```

### Control logging

evitaDB uses the [Slf4j](https://www.slf4j.org/) logging facade with [Logback](https://logback.qos.ch/) implementation, but
you're free to change this. The default logback configuration is defined in a file
<SourceClass>evita_server/src/main/resources/META-INF/logback.xml</SourceClass>.

You can completely override the default logback configuration by providing your own
[logback configuration file](https://logback.qos.ch/manual/configuration.html#syntax) in a volume:

```shell
## run interactively, destroy container after exit, use host ports without NAT, specify your own data directory and configuration file
docker run --name evitadb -i --net=host \
-v "__config_file__:/evita/conf/evita-configuration.yaml" \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
-v "__path_to_log_file__:/evita/logback.xml" \
index.docker.io/evitadb/evitadb:latest
```

You need to replace `__path_to_log_file__` with the path to your logback configuration file.

### Restart an existing container

The running (and named) container can be stopped and restarted using the following commands:

```shell
# restart the running container
docker restart evitadb
```

Alternatively, you can use `docker ps` to get the ID of a running container and restart it using the
[UUID short identifier](https://docs.docker.com/engine/reference/run/#name---name):

```shell
docker restart b0c7b140c6a7
```

### Docker Compose

If you want to use evitaDB in orchestration with other services or your own Dockerised application, you can
evitaDB in the Docker compose file. The basic configuration could look like this:

```yaml
version: "3.7"
services:
  evita:
    image: index.docker.io/evitadb/evitadb:latest
    environment:
      - EVITA_JAVA_OPTS=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5000
    volumes:
      - ./path/toYourDataDirectory:/evita/data
      - ./path/toYourCertificateDirectory:/evita/certificates
    ports:
      - 5000:5000
      - 5555:5555
```

All previously documented options for using Docker apply to Docker Compose:

- use [environment variables](#configure-the-evitadb-in-the-container) to configure evitaDB
- use [volumes](#configure-database-persistent-storage) to set the data folder
- use [ports](#open--remap-ports) for mapping ports in the docker composition
