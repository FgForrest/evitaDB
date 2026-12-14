---
title: Release 2026.3 cuts the memory footprint and makes evitaDB easier to operate
perex: |
  evitaDB 2026.3 is the last release of the year, and its main theme is memory. Measuring whole production catalogs showed us that some per-index costs that look negligible on small datasets grow by two orders of magnitude in production, so we went after them one by one: B+ tree arrays that follow their content, partitions with a single owner stored as compact rows, and a number of smaller savings. The release also brings SIMD-accelerated bitmap operations on Java 21, an index for fast substring search, restoring a catalog to an earlier version, backups and engine control over REST and GraphQL, and statistics that tell you what each index costs and whether anyone actually uses it.
date: '22.12.2026'
author: 'Ing. Jan Novotný'
motive: assets/images/27-memory-focused-release.png
proofreading: 'needed'
draft: true
---

`2026.3` is the last evitaDB release of this year. In the article about version `2026.2` we wrote that we were looking forward to hard numbers from production deployments. They came during the autumn, and they changed what we worked on.

Most of our optimization work had been developed and verified against our demo dataset, which loads in a few seconds and is pleasant to iterate on. When we started measuring whole production catalogs instead, the picture changed. One change we had nearly reverted because it saved a mere 1.7 MB on the demo dataset saved 143 MB on a production e-commerce catalog. The reason is that evitaDB keeps many small indexes: besides the index of the whole collection, it maintains a partition for every referenced entity — every category, brand or parameter value — so that a query narrowed to one of them never has to touch the rest of the collection. A fixed overhead of a few kilobytes per index is invisible when there are a few thousand of them. Our demo dataset holds about four thousand price indexes; a production catalog of roughly 430,000 entities holds more than 280,000 of them and over 560,000 entity indexes in total. Every byte of overhead in such an index is multiplied accordingly.

So we stopped ranking optimizations on the demo data, took a census of where the memory of a production catalog really goes, and worked through the list from the top. This is what the whole release looks like when the same production catalogs are loaded by the last `2026.2` and by `2026.3`:

**[TBD: provisional numbers — development build 61779d5 of 2026-12-10 against 2026.2.22; re-run on the final 2026.3 build before publishing. Measurement log: specifications/2026-3-release-blog/MEASUREMENTS.md.]**

| | `2026.2.22` | `2026.3` | change |
|---|--:|--:|--:|
| heap after full GC, catalog A (e-commerce, 18 collections, ~500,000 entities) | 12,978 MB | 5,669 MB | −56 % |
| heap after full GC, catalog B (e-commerce, 21 collections, ~136,000 entities) | 1,434 MB | 642 MB | −55 % |
| heap after full GC, catalog C (e-commerce, 16 collections, ~88,000 entities) | 943 MB | 517 MB | −45 % |
| catalog load time, A | 32.8 s | 28.1 s | −14 % |
| replay of 132,848 recorded production queries, A: total query time | 140.2 s | 103.6 s | −26 % |
| … 99th percentile of query time | 16.7 ms | 11.2 ms | −33 % |
| … 99.9th percentile of query time | 76.6 ms | 23.5 ms | −69 % |
| full reindex time, A | 29 min 6 s | 24 min 11 s | −17 % |
| … switching the reindexed catalog live | 49.9 s | 33.5 s | −33 % |
| size on disk of the freshly reindexed catalog, A | 1,776 MB | 1,674 MB | −6 % |

The heap is what the server of each version holds after it loaded the catalog and ran two full garbage collections, with the same JVM settings (Java 21, G1, a 24 GB heap limit). The absolute numbers depend on those settings; the ratios are what carries over to other setups. The load time and the query rows were measured on the embedded engine, so they show the engine alone, without the HTTP and GraphQL layers whose improvements are described further below. The queries come from a recording of production traffic on catalog A — 132,848 queries from 116,854 sessions. Each version replayed the recording in fresh JVMs, three passes each, with the first pass left out as a warm-up. For every single query, both versions returned the same entities in the same order and the same total count, and the totals matched what production returned when the traffic was recorded.

The reindex rows show a bulk load through the server. A client read the 468,831 live entities of catalog A and wrote them one by one over gRPC into a new catalog on a server of each version (a 23 GB heap, storage compression on), which was then switched live. The times are the mean of three runs per version on an otherwise idle machine, alternating the versions. While loading, the `2026.2.22` server needed two to four full garbage collections, `2026.3` none. The size on disk is that of the freshly loaded catalog in each version, so it is not affected by what an upgrade leaves in the old files.

# Memory

## Arrays sized to what they actually hold

The previous release replaced large sorted arrays and bitmaps with B+ trees, which made writes cheap no matter how big an index grows. A tree leaf, however, allocated its arrays for its full capacity up front. For a large index whose leaves fill up, that is the right call. For an index that holds a handful of values it is not, and in a catalog with hundreds of thousands of partitions most indexes are exactly that small. The leaf of the tree behind range attributes reserved room for 512 entries — 6,176 bytes — whatever it held, while an average range index on the demo dataset holds four points. The leaf was less than one percent full.

In `2026.3` a leaf keeps its logical capacity in a field and its physical arrays grow with the content. The same treatment went to the value trees inside attribute indexes, where an index holding a single key shrank from 3,472 to 408 bytes. The census of the production catalog then decided what came next. Three of the four largest items on it had never been on our list, because the demo dataset did not show them at all, and every optimization we did afterwards had to be worth at least 50 MB on production data.

During development, on an earlier snapshot of a production e-commerce catalog (18 collections, about 430,000 entities), we measured the resident heap after two full garbage collections. Release `2026.2.6` needed 11,683 MB, the development build with this work 6,154 MB — 47 % less. By class, `long` arrays fell from 2,442 MB to 423 MB and `int` arrays from 1,592 MB to 238 MB. A full reindex of the same catalog took the same time with and without the change, so the saving is not paid for on the write side.

## Partitions with a single owner

Partitions per referenced entity are what make queries like `referenceHaving` or facet computations fast. But some references are shaped so that almost every partition has exactly one owner. A typical example is a product's images: an image usually belongs to one product, and in one production catalog 99.9 % of the image partitions had a single owner. Each of them was still a complete index object, and it cost about 3.7 KB to remember the primary key of one product. Across the catalog, 317,446 such partitions took 1.19 GB of memory, of which only 63 MB were the primary keys the partitions existed to hold.

`2026.3` stores a partition with a single owner as a row in a compact registry, at about 25 bytes per entry, and creates a full index object only when a second owner appears. On a production retail catalog of about 440,000 entities, this removed 317,446 index objects and 1,344 MB (19.5 %) of the retained heap, measured on top of the work described above. The catalog loads faster (26.2 s instead of 29.8 s), takes 4 % less space on disk, and a `referenceHaving` over image attributes that is not narrowed by any other constraint answers about 48 times faster (in 2.6–4.5 ms instead of 157–227 ms). Existing catalogs are converted by the automatic data migration on the first start of `2026.3`; on the catalog above, the conversion took 24 seconds.

## Small savings that add up

A few smaller changes complement the two big ones:

- **Output buffers are borrowed only for the moment they are needed.** Every open data file, every transaction and every compaction used to own a buffer of the configured `outputBufferSize` for its whole life, although the buffer holds data only while a single frame of a record is being assembled. Buffers of that size are "humongous" objects for the G1 garbage collector and occupy whole heap regions. Now they are borrowed from a shared pool when a frame starts and returned right after it is written. In our functional test suite, which keeps hundreds of catalogs open in one JVM, the mean heap after garbage collection dropped from 7.1 GB to 2.0 GB and the total GC pause time from 143 s to 17 s.
- **Price and record-id trees are built in bulk at catalog load** instead of inserting one record at a time. The bulk-built trees have fuller leaves, which saved about 100 MB of heap on each of two production catalogs and made their loading 2.6–4.7 % faster.
- **Unique indexes no longer keep a separate set of the records they cover.** Only the statistics read it, and it could undercount; the statistics now count the records from the unique values themselves.
- **Off-heap transaction memory** is allocated on first use and released when the engine closes, instead of being reserved up front.

# Performance

## Java 21 and SIMD in bitmap operations

The server and embedded evitaDB now require Java 21 (the Java driver still runs on Java 17). Together with the move to the new Java version, we started using the [Vector API](https://openjdk.org/jeps/448), which lets Java code use the SIMD instructions of modern processors explicitly. We used it in our own version of RoaringBitmap, which we introduced in the previous release and which sits underneath practically every query evitaDB computes.

The key change is fusing operations that used to make several passes over the data into a single pass. An `AND` of two bitmap containers written into an existing destination used to take two passes; done in one pass with vector instructions, it is 1.6–1.8 times faster. Counting the values in a range of a container is 1.4 times faster. Not every idea worked out: a SIMD intersection of two array containers and a gather-based membership probe were both measured, did not beat the existing scalar code on real operands, and were not shipped.

The Vector API is still an incubator module in Java 21, so it has to be enabled explicitly. The Docker image and the server start scripts do it for you (`--add-modules jdk.incubator.vector`); an embedded application decides on its own. The kernels check the CPU and run a self-test at startup, fall back to scalar code when vector instructions are not available, and report which variant is active in a single log line. Details are in [the chapter on the Java connector](https://evitadb.io/documentation/use/connectors/java).

## Range queries in a single counting pass

Filtering by range attributes is answered by the range index, which keeps a bitmap of records for every boundary point where an interval starts or ends. Until now the answer was assembled by two formulas — one merged all the relevant bitmaps into an array full of duplicates, the other cancelled those duplicates out again in a second merge, although all that was ever needed was a count per record. `2026.3` computes the counts directly in one pass and emits the result bitmap word by word. In our benchmark this is 2.2–5.5 times faster depending on how many boundary bitmaps a query touches, and 2.2 times faster at the shape we observed in production, where a single query touches more than 7,000 of them.

## Fast substring search

The `attributeContains` and `attributeEndsWith` constraints had one weak spot: they were answered by testing every distinct value of the attribute. That is fine for a few thousand values, but with hundreds of thousands of codes or identifiers it becomes the slowest part of the query. An attribute can now be given a [`SUBSTRING_SEARCH` filter accelerator](https://evitadb.io/documentation/use/schema#substring-search) — an index of three-character sequences (trigrams) that leads straight to the values that may contain the searched pattern. The query language does not change at all; the query planner uses the index when it exists, and the results are exactly the same as without it.

On a production e-commerce catalog with three identifier-like attributes of 86,000 to 119,000 distinct values, we tested 171 search patterns taken from the attribute values themselves. The median query was 989 times faster than the scan, and there was no pattern where the scan won. The accelerator is not free, though: it costs memory, patterns shorter than three characters fall back to the scan, and it must be declared before the first entity is inserted into the collection. The trade-offs are described in [the schema documentation](https://evitadb.io/documentation/use/schema#filter-accelerators).

## Smaller speed-ups

- **Reading an entity no longer materializes the names and attribute values** of references the client did not ask for.
- **GraphQL documents are parsed and validated once** and cached; a repeated query skips both steps. In our benchmark this took 21–32 % off the processing time of a typical product-detail query and a fifth to a quarter off its allocations.
- **HTTP routing for REST, GraphQL and the system API** runs on our own small router that is rebuilt as a copy when catalogs change. The routing step itself is 3.5–4.5 times faster and allocates about a third of what it did.
- **Bulk loading** verifies only the references a mutation actually touched, instead of re-checking every reference of an existing entity. That check took a fifth of the writer's CPU time; a full reindex of a production catalog of about 430,000 entities became 15 % faster. The schema builder also no longer slows down super-linearly when a schema is defined through many mutations.

# Operating evitaDB

## Restoring a catalog to an earlier version

When time travel is enabled, a catalog in service can now be put back to the state it had at an earlier version — or at a given moment — in a single operation. Behind the scenes, evitaDB creates a point-in-time snapshot of the requested version, restores it into a temporary catalog next to the running one, builds its indexes and finally swaps it in place of the original. Only the last step is visible to clients, and it is a pointer swap that takes the same negligible time regardless of the catalog size; until then the original catalog keeps answering queries and accepting writes. The operation is tracked as a background task, and evitaLab offers it as the *Restore to this version* action.

It is a destructive operation, though: the replaced catalog disappears together with its history and any writes committed after the selected version. The details and the precautions are in [the backup and restore chapter](https://evitadb.io/documentation/operate/backup-restore#restoring-a-catalog-to-a-past-version).

Related to that, time travel now has an explicit disk budget. The history a catalog keeps for time travel is bounded by `timeTravelSizeLimitBytes`, which defaults to 1 GB per catalog, so switching time travel on no longer means giving up control over disk usage. If you run with time travel enabled and need to go further back, raise the limit when you upgrade — until now the history was not limited at all.

## Backups and engine control over REST and GraphQL

Until now, backups and restores were available only through the gRPC / Java API and evitaLab. In `2026.3` they can be started through the [system API of REST and GraphQL](https://evitadb.io/documentation/operate/backup-restore#backup-and-restore-through-the-rest-and-graphql-apis) as well, so they can be automated with nothing more than `curl`: the call returns a task you can poll, and the finished backup is downloaded as a file. A backup that does not fit into the export storage now stops at the limit and fails with an error that names the setting to raise.

The management of catalogs in the same system APIs — creating, duplicating, renaming, replacing, switching their state or mutability — now uses the same [engine mutations](https://evitadb.io/documentation/use/api/control-engine) as the gRPC API, so all three APIs offer the same operations with the same semantics. Some GraphQL and REST operations were renamed along the way; see the upgrade notes.

## What does each index cost, and is anyone using it?

Every flag in a schema — `filterable`, `sortable`, `unique`, faceting of a reference — has a price in memory and on the write path. Until now it was hard to tell which of those prices were worth paying. The management API in `2026.3` reports statistics on two levels. At the catalog and collection level you can ask for the size on disk, the fragmentation of the data files or the size of the retained history, each as a separate component, so that a monitoring tool asking for one cheap number does not pay for the expensive ones. For an individual index you can get its exact heap footprint.

Alongside the costs, evitaDB now counts how often each index and each schema capability is actually used by queries. An attribute that is marked as sortable but that nobody has sorted by for weeks is a candidate for dropping the flag — and with it the memory and write work it costs. Usage tracking is on by default and can be switched off with `usageStatisticsTracking`; when it is off, the statistics report that the value was not measured rather than a misleading zero.

A production catalog can have hundreds of thousands of indexes, and their statistics are hard to read from a raw API response. evitaLab therefore displays them directly. evitaLab received many more improvements in this release than would fit into this article, so we describe them in [a separate article about evitaLab](https://evitadb.io/blog/TBD) **[TBD: link once the evitaLab post is published]**.

## Query telemetry you can act on

Query telemetry used to be a set of phase timers. It is now a profile of the query: besides the timing of each phase it shows the root metrics and, on request, the formula plan the engine built, including the alternatives it considered and why it chose the one it did. The plan is rendered without being computed a second time, so asking for it does not change what is being measured. The parts of the profile are requested as nested constraints, for example `queryTelemetry(plan())`, so more parts can be added later without breaking existing queries. See [the telemetry chapter](https://evitadb.io/documentation/query/requirements/telemetry).

evitaLab displays the profile as well, so you can look into a slow query without reading the raw telemetry output. How that looks is shown in the [article about evitaLab](https://evitadb.io/blog/TBD) **[TBD: same link]**.

## Small things that come in handy

- In the GraphQL API, references and parents are now fetched for entities of every queried scope, and a nested filter or ordering of references that reads an index of one scope only can be wrapped in `inScope`.
- The connect timeout of the Java driver is configurable and its default was raised from 3.2 to 10 seconds. It covers the TLS handshake as well, which on a busy client host could take longer than the old limit.
- Entity-level atomicity, which we fixed for transactions in the previous release, now also holds during the initial bulk load (`WARM_UP`): a failed entity upsert is rolled back completely and the load can continue.
- evitaDB publishes a [BOM](https://evitadb.io/documentation/use/connectors/java#align-versions-with-the-bom) that aligns the versions of all evitaDB artifacts in your build, and the set of artifacts published to Maven Central is smaller.

# Bug fixes

The 2026.3 milestone has more than 260 closed issues **[TBD: final count on release day]**, and most of them are bug fixes. Our test suite grew again as well: **[TBD: test count at the final SHA, counted the same way as the 12,142 / 22,555 figures for 2026.1 / 2026.2]**. Rather than listing them all, here are the areas where most of the work went:

- **Scopes.** Combining live and archived entities in one query (`scope(LIVE, ARCHIVED)`) with `inScope` inside filters, ordering and requirements turned out to have many corner cases — `inScope` below `not` or `or`, inside `referenceHaving` or `entityHaving`, in nested fetches, or in histograms computed over several scopes. They now behave consistently.
- **Reflected references.** A large group of fixes concerns reflected references, which mirror a reference of another entity: changes of a scope and a reference in one upsert, inherited attributes, duplicate references and self-references are now propagated correctly.
- **Prices.** The price for sale is now selected by the same rules in the engine and in the fetched entity and respects the price mode of the query. Ordering by price no longer fails or repeats a product when a filter matches several of its prices, and ordering by discount compares the right reference prices.
- **Histograms and schema evolution.** Reference histograms now stay correct when several changes to one reference, locale or scope arrive in one upsert. Renaming an attribute no longer leaves the original in the schema, and defining an unchanged schema from annotated classes no longer produces no-op mutations that conflict with concurrent writers.
- **Durability.** We closed a series of narrow windows in which an unlucky crash or a concurrent operation — renaming or replacing a catalog, compaction, rotation of the write-ahead log, or terminating a catalog that is still warming up — could leave a catalog that would not load after a restart.
- **Change data capture.** Subscribers no longer stall silently when their position falls out of the retained history or when a catalog is replaced, captures are released from memory properly, and a filter by container name no longer matches by substring.
- **Observability.** A request cancelled by the client or by a timeout is no longer logged and counted as an internal error, the duration metric of external API requests is filled in, and log lines carry the request duration and client context.

# Upgrading

`2026.3` brings several changes that need your attention before you upgrade:

- **Back up your data first — the upgrade is one-way.** The first start converts catalogs written by `2026.1` or `2026.2` to a new storage format that older releases cannot open.
- **Check the expressions in your schemas before you upgrade.** Faceting and histogram conditions and histogram value expressions may now read only data evitaDB can keep the index current with, and they are checked when a catalog loads. A catalog whose stored schema holds an expression these rules reject does not load ([details](https://github.com/FgForrest/evitaDB/issues/1922)). Independently of that, operators of the same precedence level in evitaEL now evaluate from left to right, as the documentation always said: `10 - 2 + 3` gives `11` (it used to give `5`), so a stored expression that mixes such operators without parentheses evaluates differently.
- **We recommend a full reindex after the upgrade** as a precaution, for example into a new catalog that you then swap in with `replaceCatalog`. Older releases indexed a few uncommon kinds of data incorrectly; `2026.3` indexes them correctly, but entries stored before the upgrade stay as they were until the data is written again. Most catalogs hold no such data.
- **A catalog that `2026.3` cannot load is reported as `CORRUPTED`, and the server keeps running.** Drop it and build it again, or go back to your backup.
- **Java 21** is required by the server and by embedded evitaDB. The Docker image ships with it.

Among the API changes, the most visible ones are these: the price for sale follows the price mode of the query (`WITHOUT_TAX` queries select by the price without tax), `null` arguments in query constraints follow one set of rules across Java, evitaQL and REST, a known HTTP path called with an unsupported method answers `405` instead of `404`, some catalog operations of the GraphQL and REST system APIs were renamed, the OpenAPI documents declare version 3.1, embedded servers created without an explicit TLS mode now require TLS, binary sessions were removed, and the all-in-one Java driver is no longer published to Maven Central. The complete list, with an upgrade note for every breaking change, is in the [release notes](https://github.com/FgForrest/evitaDB/releases/tag/v2026.3.0).
