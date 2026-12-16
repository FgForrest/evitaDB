---
title: Pin Netty and tcnative with the Netty BOM until Armeria catches up
date: 2026-12-10
updated: 2026-12-10 09:58
status: accepted
kind: infrastructure
issues: []
prs: [2256]
areas: [pom.xml, evita_external_api/evita_external_api_grpc/shared/pom.xml]
supersedes: [2026-08-31-netty-override-removal]
superseded-by: []
relates: []
---

# Pin Netty and tcnative with the Netty BOM until Armeria catches up

Import Netty's `4.2.22.Final` BOM in the root POM and declare `netty-handler` with `provided` scope in gRPC shared.
The BOM advances the Java transport and native TLS libraries together while the declaration supplies the module
that gRPC shared needs at compile time.

## Why

Armeria 1.43.1, the current release, resolves Netty 4.2.19.Final. evitaDB uses Armeria for HTTP/1, HTTP/2 and TLS
on its external APIs, which exercise `netty-codec-http`, `netty-codec-http2`, `netty-handler` and `netty-buffer`.
Netty 4.2.20 fixes advisories in those components, including buffer bounds checks (GHSA-m77g-r4c7-3w77) and
HTTP/2 memory consumption (GHSA-hc9x-r52h-gh4x). Netty 4.2.22 adds fixes for HTTP request parsing
(GHSA-q5q7-jv2r-2vfm), HTTP/2 request interpretation (GHSA-w424-c27v-r9mr) and certificate validation
(GHSA-7w5q-wxx8-vfjx). This meets the prior decision's condition to revisit the override when Armeria lags fixes
in paths evitaDB uses. [Armeria releases](https://armeria.dev/release-notes/1.43.1/) ·
[Netty 4.2.20](https://github.com/netty/netty/releases/tag/netty-4.2.20.Final) ·
[Netty 4.2.22](https://github.com/netty/netty/releases/tag/netty-4.2.22.Final)

### Previous state

evitaDB resolved Netty and tcnative from Armeria. A previous codec-only override moved `netty-handler` ahead
of its native TLS library and caused widespread handshake failures, so that override was removed.
[Previous decision](2026-08-31-netty-override-removal.md)

## Options considered

### Option A — import the Netty BOM and declare `netty-handler` as `provided` (chosen)

- **Pros.** Netty maintains the version and classifier mapping for Java modules and native TLS. A direct
  declaration preserves the gRPC shared compile-time dependency.
- **Cons.** This combination is ahead of the version Armeria ships. The import also changes Maven's scope
  mediation, which requires checking the dependency tree and the shaded server.

### Option B — pin codecs and tcnative per artifact (declined)

- **Pros.** Explicit entries can target the affected codecs and align the known tcnative variants.
- **Cons.** The classifier list duplicates Armeria's platform matrix and must be maintained independently.
- **Rejected because** a platform added by Armeria would keep its old native TLS library while using the new
  `netty-handler`. The mismatch could escape verification on every other platform.

### Option C — wait for Armeria to pick up the fixes (declined)

- **Pros.** Armeria supplies and tests the entire version set, and evitaDB carries no temporary override.
- **Cons.** The fix date depends on a later Armeria release.
- **Rejected because** the outstanding advisories cover components on evitaDB's external API paths.

## Decision

Use the BOM so that Netty maintains the full version and classifier matrix needed by Armeria. Retire the override
once Armeria itself resolves Netty 4.2.22.Final or later.

## Key technical details

- In `pom.xml`, the BOM aligns the core artifacts at `4.2.22.Final` and tcnative at `2.0.86.Final`, including the
  Linux, macOS and Windows tcnative classifiers Armeria resolves.
- In `evita_external_api/evita_external_api_grpc/shared/pom.xml`, `armeria-grpc-protocol` is `provided`.
  `netty-handler` previously inherited that scope through Armeria and `netty-codec-http2`. The BOM gives native
  dependencies runtime scope. The macOS DNS resolver path reaches `netty-handler` and causes Maven to select
  runtime over the other transitive scope. The direct `provided` declaration keeps `requires io.netty.handler`
  compilable and leaves the version under BOM management.
- Remove the BOM import and `netty.version` from `pom.xml` once Armeria catches up. Verify the resulting graph
  with `mvn dependency:tree -Dincludes=io.netty` and check both the core Netty and tcnative versions.

## Verification

The final dependency tree shows `netty-handler:4.2.22.Final:provided` in gRPC shared. The reactor resolves 28
core Netty coordinates at `4.2.22.Final` and six tcnative coordinates at `2.0.86.Final`.

Both shaded server builds completed on OpenJDK 21. Compared with `origin/dev` at `204a61f448`, the pinned JAR
retains all 23 Netty artifact IDs, 71 `io.netty` packages and 24 `META-INF/native/` entries, including 12 libraries.

The `unitAndFunctional` run with `(external_api | grpc | rest | graphql | observability) & !slow` reported
3,477 tests, 0 failures, 0 errors and 5 skipped. `Http2ConnectionMonitorTest` passed all 22 tests, including the
real TLS HTTP/2 connection. Surefire used Netty `4.2.22.Final` and tcnative `2.0.86.Final` on the test classpath.

## Timeline

- **2026-12-10** — Accepted the BOM pin and the gRPC shared scope fix.
