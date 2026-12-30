---
title: Compile the server for Java 25 and exercise the Java 27 runtime separately
date: 2026-12-28
updated: 2026-12-29 00:00
status: proposed
kind: infrastructure
issues: []
prs: []
areas: [evita_common, evita_store, evita_external_api, evita_server, docker]
supersedes: []
superseded-by: []
relates: [2026-12-10-netty-pinned-by-bom-ahead-of-armeria, 2026-09-08-jdk21-safe-modernization]
---

# Compile the server for Java 25 and exercise the Java 27 runtime separately

Maven and javac run on JDK 25. The server targets release 25, while the Java driver and the modules it shares
with the server retain release 17. PR and integration builds run Surefire on Java 27 and test a Java 17 client
against the packaged server. The Docker and benchmark images use the same Java 27 distribution.

## Why

The Java 21 build compiled with JDK 25 after changing the target. On Java 27 the packaged agent then aborted
during premain, OpenSSL could not wrap the client's trust manager and the heap estimator overcharged objects
with compact headers. The original run had 534 errors and 217 failed assertions.

## Options considered

- **Use compatibility switches.** Overriding Byte Buddy's safety check recovered startup. Forcing JDK TLS
  and classic object headers also made the failing tests pass.
  **Rejected because** the agent would still depend on Unsafe, the server would lose its default TLS provider
  and the estimator would only work under special launch options.
- **Update the integration points and keep the default VM layout.** The extra tests and dependency changes
  preserve the choice of TLS provider, Java 17 client support and the existing serialized representation.
- **Fork Armeria to replace its embedded JCTools.** This could remove the remaining startup dependency on Unsafe.
  **Rejected because** it would require maintaining a separate HTTP stack, including its transport updates and
  concurrency semantics. Revisit when the upstream implementation changes.

## Decision

Use the supported instrumentation and shared arena APIs. Treat a full server start and an embedded-engine
start as separate compatibility tests. The embedded test denies Unsafe memory access. The networked test
keeps the Java 27 default and exposes any warnings. Neither launcher relaxes the JVM's Unsafe policy.

## Key technical details

- Install the single bootstrap copy of `ErrorMonitor` before advice can resolve it. Matching the classes
  that read the JDK image during bootstrap can recursively load those classes.
- Pass the original socket or engine to both trust managers. A context-free certificate check would lose
  endpoint identification. Keep the [Netty BOM decision](2026-12-10-netty-pinned-by-bom-ahead-of-armeria.md).
- Kryo caches its field access mode on first initialization. Construct both variants inside `KryoFactory`.
  An embedding application that initialized Kryo earlier controls that JVM-wide choice.
- An outstanding WAL region retains the shared arena across catalog shutdown. Closing the final region
  frees the block. The engine and each catalog have an independent budget outside `MaxDirectMemorySize`.
- Preserve native byte order for identifiers and explicit little-endian UTF-16 for formula keys.
  OpenHFT stays linked for the deprecated protected methods in `CacheableElementKey`. Extensions that
  customize built-in key generation must override the new overloads.

## Verification

- `CustomCertificateDownloadTest` verifies acceptance and hostname rejection with both TLS providers.
  `ExportConfigurationTest` disables the use of final fields as mutators. `Xxh3Test` pins the previous values
  at length boundaries, including unpaired UTF-16 surrogates. An independent comparison with OpenHFT 2026.0
  matched byte arrays, strings and long arrays at every length from 0 to 4,095.
- `tools/verify-driver-on-jdk.sh` exercises the shaded premain and a real catalog restart in a separate
  process. The Java 27 container also served REST, GraphQL and gRPC over TLS and read a live write after
  restart with `--illegal-final-field-mutation=deny`.
- On Java 27, `Xxh3Benchmark` measured 64-character formula text at 32.9 to 18.9 ns and three-word keys
  at 10.5–11.8 to 2.4 ns, saving the 40-byte temporary array. Preallocated arrays of 64 and 256 words
  took 47.6 to 56.0 ns and 145.6 to 198.7 ns. Java 25 also showed a slowdown for 256 words.
- The larger arrays arise in API schema keys. Sorting names in a compact array keeps lexicographic order
  and removes the stream pipeline. For two explicitly allowed filters, `ContainerKeyBenchmark` on Java 27
  measured 323 to 199 ns and 1,392 to 256 B. For a synthetic policy containing every filter the corresponding
  figures were 2,227 to 2,107 ns and 2,128 to 1,032 B. Recheck raw arrays if new callers process longer keys.
- JMH on Temurin 27.0.1.1 compared the server at ce2c2bbfbb compiled for 25 with the candidate. Put
  each `evita-server.jar` before the new `benchmarks.jar` on the class path. Run
  `org.openjdk.jmh.Main 'io.evitadb.spike.(OffHeapRegion|KryoVersionedFactory)Benchmark.*'` with
  `-prof gc -t 1 -f 1 -wi 8 -i 6 -w 1s -r 1s` and fork options
  `-Xms1g -Xmx1g -Xbatch -XX:ActiveProcessorCount=4 -Devitadb.benchmark.expectedKryoUnsafe=<true|false>`.
  Run each side three times, alternating order. The baseline requires Unsafe, as does JMH 1.37 itself.
  Shorter warmups included JIT compilation during the measurement phase.

| Operation | Baseline | Candidate | Heap allocation per operation |
| --- | ---: | ---: | ---: |
| Kryo setup | 12.19 µs | 12.56 µs | 18,248 B both |
| Read 3,913-byte schema | 26.15 µs | 23.87 µs | 77,424 to 77,408 B |
| Write same schema | 7.99 µs | 8.29 µs | 5,248 B both |
| Acquire, write, CRC32C, read and release 256 B | 98.8 ns | 93.0 ns | 312 B both |
| Same for 4 KiB | 219.9 ns | 217.2 ns | 312 B both |
| Same for 64 KiB | 3,091 ns | 2,931 ns | 312 B both |

These are means on a shared Ryzen AI 9 HX 370 during the test run. The three fork ranges overlap for
each operation. The data cannot exclude small regressions. The schema exercises registered serializers,
so these results do not describe arbitrary Kryo field serialization.

## Consequences & open follow-ups

A server started with `--sun-misc-unsafe-memory-access=deny` fails in Armeria's shaded JCTools
`NonBlockingHashMap` during `ExceptionSampler` initialization. Armeria 1.44.0 still contains the same call.
Track [Armeria #6508](https://github.com/line/armeria/issues/6508). When a release addresses this, retry
startup, catalog writes, reads after restart and gRPC with denial enabled before extending the CI gate.
A normal Maven dependency override cannot replace relocated classes inside Armeria.

## Timeline

- **2026-12-28** — Reproduced the compatibility failures and prepared the migration for review.
