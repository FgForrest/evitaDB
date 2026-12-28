---
title: Release 2026.3 cuts the memory footprint and makes evitaDB easier to operate
perex: |
  evitaDB 2026.3 is the last release of the year, and its main theme is memory. Measurements of whole production catalogs showed us that a small fixed overhead per index, negligible on small datasets, adds up to two orders of magnitude more memory in production. We removed the largest of these costs one by one: the arrays in B+ tree leaves now grow with their content, partitions with a single owner are stored as compact rows, and several smaller changes save memory as well. The release also uses SIMD instructions on Java 21 to speed up bitmap operations, adds an index for fast substring search and lets you restore a catalog to an earlier version. Backups and engine control are now available over REST and GraphQL, and new statistics show what each index costs and how often queries use it.
category: release
date: '14.12.2026'
author: 'Ing. Jan Novotný'
motive: assets/images/27-memory-focused-release.png
proofreading: 'needed'
---

`2026.3` is the last evitaDB release of this year. In the article about version `2026.2` we wrote that we were looking forward to hard numbers from production deployments. The numbers came in during the autumn and changed which optimizations we worked on first.

One change we had nearly reverted because it saved only 1.7 MB on our demo dataset saved 143 MB on a production e-commerce catalog. Before the production measurements, we had developed and verified most optimizations on the demo dataset, which loads in a few seconds, so every change could be tried straight away.

The difference comes from the number of indexes. Besides the index of the whole collection, evitaDB maintains a partition for every referenced entity, such as a category, a brand or a parameter value. A query narrowed to one of them then never has to touch the rest of the collection. A fixed overhead of a few kilobytes per index is easy to overlook when there are a few thousand indexes. Our demo dataset holds about four thousand price indexes; a production catalog of roughly 430,000 entities holds more than 280,000 of them and over 560,000 entity indexes in total. Every byte of overhead per index is paid hundreds of thousands of times there.

We therefore stopped ranking optimizations by their effect on the demo data. We measured where the memory of a production catalog goes and worked through the largest items first. The table compares the last `2026.2` release, `2026.2.22`, with `2026.3` on the same production catalogs:

| | `2026.2.22` | `2026.3` | change |
|---|--:|--:|--:|
| heap after full GC, catalog A (e-commerce, 18 collections, ~500,000 entities) | 12,978 MB | 5,669 MB | −56 % |
| heap after full GC, catalog B (e-commerce, 21 collections, ~136,000 entities) | 1,434 MB | 642 MB | −55 % |
| heap after full GC, catalog C (e-commerce, 16 collections, ~88,000 entities) | 943 MB | 517 MB | −45 % |
| catalog load time, A | 32.8 s | 28.1 s | −14 % |
| replay of 132,848 recorded production queries, A: sum of query times | 140.2 s | 103.6 s | −26 % |
| … 99th percentile of query time | 16.7 ms | 11.2 ms | −33 % |
| … 99.9th percentile of query time | 76.6 ms | 23.5 ms | −69 % |
| full reindex time, A, including switching the new catalog live | 29 min 6 s | 24 min 11 s | −17 % |
| … of that, switching the new catalog live | 49.9 s | 33.5 s | −33 % |
| size on disk of the freshly reindexed catalog, A | 1,776 MB | 1,674 MB | −6 % |

For the heap rows, the server of each version loaded the catalog and ran two full garbage collections, and we read how much heap was still in use. Both versions ran with the same JVM settings (Java 21, G1, a 24 GB heap limit). The absolute numbers depend on those settings; for other setups, the ratios between the versions are the better guide. The load time and the query rows were measured on the embedded engine, so they show the engine alone, without the HTTP and GraphQL layers whose improvements are described further below. The queries come from a recording of production traffic on catalog A: 132,848 queries from 116,854 sessions. Each version replayed the recording in fresh JVMs, three passes per JVM, and the first pass of every JVM was left out as a warm-up. For every query we took the median of its times over the remaining passes; the sum and the percentiles in the table are computed from these medians. For every single query, both versions returned the same entities in the same order and the same total count, and each query's total matched what production returned when the traffic was recorded.

The reindex rows measure a bulk load through the server. A client read the 468,831 live entities of catalog A and wrote them one by one over gRPC into a new catalog on a server of each version. The new catalog was then switched live. Both servers ran with a 23 GB heap and storage compression on. The times are the mean of three runs per version on an otherwise idle machine, with the versions alternating. During the bulk load, the `2026.2.22` server needed two to four full garbage collections and `2026.3` none. The size on disk is that of the newly written catalog in each version, so data that an upgrade leaves in the old files does not affect it.

# Memory

## Arrays sized to what they actually hold

The previous release replaced large sorted arrays and bitmaps with B+ trees, which made writes cheap no matter how big an index grows. A tree leaf, however, allocated its arrays for its full capacity up front. This suits a large index whose leaves fill up, but in a catalog with hundreds of thousands of partitions most indexes hold only a handful of values. A leaf of the tree behind range attributes reserved room for 512 entries, 6,176 bytes, whatever it held. A range index on the demo dataset holds four boundary points on average, so its leaf was less than one percent full.

In `2026.3` a leaf keeps its logical capacity in a field, and its physical arrays grow with the content. We made the same change to the value trees inside attribute indexes, where an index holding a single key shrank from 3,472 to 408 bytes.

Sizing arrays to their content is cheap in evitaDB because a live catalog never changes a committed tree. A conventional B+ tree changes its nodes in place. It writes a new key into a free slot of a node, so the node must keep free slots ready, and the write has to be coordinated through locks with threads that are reading the same node ([Lehman and Yao](https://doi.org/10.1145/319628.319663)). Such a tree only guarantees that every node except the root is at least half full, and a small index consists of the root alone. Under random inserts, its nodes end up about 69 % full on average ([Yao](https://doi.org/10.1007/BF00289075)). In evitaDB, queries read a committed tree without any locks. A transaction that writes to it copies the changed leaf and the path from it to the root into its own [diff layer](https://evitadb.io/documentation/deep-dive/transactions#software-transactional-memory). Free slots in a committed leaf would therefore be of no use, because the first write copies the leaf anyway. The copy doubles each of its arrays whenever it fills up. At commit, evitaDB builds new committed nodes for the changed part of the tree and shrinks those of their arrays that are at least three quarters empty. A leaf loaded from disk gets arrays exactly as large as its content.

The measurement of the production catalog then set the order of the remaining work. Three of the four largest items in it had never been on our list, because the demo dataset did not show them at all. From then on, every optimization had to save at least 50 MB on production data.

During development we ran a separate measurement on an earlier snapshot of a production e-commerce catalog (18 collections, about 430,000 entities). After two full garbage collections, release `2026.2.6` used 11,683 MB of heap and the development build with this work 6,154 MB, 47 % less. `long` arrays fell from 2,442 MB to 423 MB and `int` arrays from 1,592 MB to 238 MB. A full reindex of the same catalog took as long with the change as without it, so the saving does not slow down bulk loading.

## Partitions with a single owner

Partitions per referenced entity are what make queries like `referenceHaving` or facet computations fast. The partition of a referenced entity holds the entities that reference it, which we call its owners. For some references, almost every partition has exactly one owner. A typical example is a product's images: an image usually belongs to one product, and in one production catalog 99.9 % of the image partitions had a single owner. Each of them was still a complete index object, and it cost about 3.7 KB to remember the primary key of one product. Across the catalog, 317,446 such partitions took 1.19 GB of memory, of which only 63 MB were the primary keys the partitions existed to hold.

`2026.3` stores a partition with a single owner as a row in a compact registry, at about 25 bytes per entry, and creates a full index object only when a second owner appears. We measured the change on a production retail catalog of about 440,000 entities, against the same build storing every partition as an index object, so both sides already included the work described above. The change removed 317,446 index objects and a further 1,344 MB (19.5 %) of the retained heap. The catalog loads faster (26.2 s instead of 29.8 s) and takes 4 % less space on disk. A `referenceHaving` over image attributes, with no other constraint narrowing it, answers about 48 times faster: in 2.6–4.5 ms instead of 157–227 ms. Existing catalogs are converted by the automatic data migration on the first start of `2026.3`; on the catalog above, the conversion took 24 seconds.

## Small savings that add up

A few smaller changes complement the two big ones:

- **Output buffers are borrowed for one frame at a time.** Every open data file, every transaction and every compaction used to keep its own buffer of the configured `outputBufferSize` for its whole life, although the buffer holds data only while a single frame of a record is being assembled. Buffers of that size are "humongous" objects for the G1 garbage collector and occupy whole heap regions. Now a buffer is borrowed from a shared pool when a frame starts and returned as soon as the frame is written. In our functional test suite, which keeps hundreds of catalogs open in one JVM, the mean heap after garbage collection dropped from 7.1 GB to 2.0 GB and the total GC pause time from 143 s to 17 s.
- **Price and record-id trees are built in bulk at catalog load** instead of inserting one record at a time. The bulk-built trees have fuller leaves, which saved about 100 MB of heap on each of two production catalogs and made their loading 2.6–4.7 % faster.
- **Unique indexes no longer keep a separate set of the records they cover.** Only the statistics computation read that set, and its count could be too low. The statistics now count the records directly from the unique values.
- **Off-heap transaction memory** is allocated on first use and released when the engine closes, instead of being reserved up front.

# Performance

## Java 21 and SIMD in bitmap operations

The server and embedded evitaDB now require Java 21 (the Java driver still runs on Java 17). With the move to Java 21 we started using the [Vector API](https://openjdk.org/jeps/448), which lets Java code use the SIMD instructions of modern processors explicitly. We use it in our own version of RoaringBitmap, which we introduced in the previous release. Practically every query evitaDB answers runs through this library.

The key change is fusing operations that used to make several passes over the data into a single pass. Computing an `AND` of two bitmap containers into an existing destination container used to take two passes; a single pass with vector instructions is 1.6–1.8 times faster. Counting the values in a range of a container is 1.4 times faster. We also measured a SIMD intersection of two array containers and a gather-based membership probe. Neither beat the existing scalar code on real operands, so we did not ship them.

The Vector API is still an incubator module in Java 21, so the JVM loads it only when started with `--add-modules jdk.incubator.vector`. The Docker image and the server start scripts do that for you. An application that embeds evitaDB adds the flag itself if it wants the vector kernels. At startup the kernels check the CPU and run a self-test, and they fall back to scalar code when the module or suitable vector instructions are not available. A single log line reports which variant is active. Details are in [the chapter on the Java connector](https://evitadb.io/documentation/use/connectors/java).

## Range queries in a single counting pass

The range index answers filters on range attributes. For every boundary point where an interval starts or ends, it keeps a bitmap of the records. Until now two formulas assembled the answer: the first merged all the relevant bitmaps into an array full of duplicates, and the second cancelled those duplicates out again in another merge. All the query needed was a count per record. `2026.3` computes those counts directly in one pass and emits the result bitmap word by word. In our benchmark this is 2.2–5.5 times faster, depending on how many boundary bitmaps a query reads. At the shape we observed in production, where a single query reads more than 7,000 of them, it is 2.2 times faster.

## Fast substring search

Without an index, evitaDB answers the `attributeContains` and `attributeEndsWith` constraints by testing every distinct value of the attribute. That is fine for a few thousand values, but with hundreds of thousands of codes or identifiers it becomes the slowest part of the query. An attribute can now be given a [`SUBSTRING_SEARCH` filter accelerator](https://evitadb.io/documentation/use/schema#substring-search) — an index of three-character sequences (trigrams) that leads straight to the values that may contain the searched pattern. The query language does not change at all. The query planner uses the index whenever it is cheaper than testing the values, and the results are exactly the same as without it.

On a production e-commerce catalog, we tested three identifier-like attributes with 86,000 to 119,000 distinct values and 171 search patterns taken from the attribute values themselves. For each pattern we compared the index with the scan. At the median, the index was 989 times faster than the scan, and the scan was not faster for any of the patterns. The index costs extra memory and must be declared before the first entity is inserted into the collection. For patterns shorter than three characters, evitaDB still tests every distinct value. The trade-offs are described in [the schema documentation](https://evitadb.io/documentation/use/schema#filter-accelerators).

## Smaller speed-ups

- **Reading an entity no longer materializes the names and attribute values** of references the client did not ask for.
- **GraphQL documents are cached after parsing and validation**, so a repeated query skips both steps. In our in-process benchmark, which leaves out HTTP and JSON, this took 21–32 % off the processing time of a typical product-detail query and a fifth to a quarter off the memory it allocates.
- **HTTP routing for REST, GraphQL and the system API** runs on our own small router. When catalogs change, we build a new copy of the router. The routing step itself is 3.5–4.5 times faster and allocates about a third as much memory as before.
- **Bulk loading** verifies only the references a mutation actually touched. It used to re-check every reference of an existing entity, which took a fifth of the writer's CPU time; a full reindex of a production catalog of about 430,000 entities became 15 % faster. The schema builder is also much faster when a definition replaces many of its own earlier mutations.

# Operating evitaDB

## Restoring a catalog to an earlier version

When time travel is enabled, a catalog in service can now be put back to the state it had at an earlier version, or at a given moment, in a single operation. Behind the scenes, evitaDB creates a point-in-time snapshot of the requested version, restores it into a temporary catalog next to the running one, builds its indexes and finally swaps it in place of the original. The original catalog keeps answering queries and accepting writes while the restore runs. Clients see only the final step, a pointer swap that takes the same negligible time regardless of the catalog size. The operation is tracked as a background task, and evitaLab offers it as the *Restore to this version* action.

The operation is destructive. The swap discards the original catalog together with its history and every write committed after the selected version, including writes committed while the restore was running. The details and the precautions are in [the backup and restore chapter](https://evitadb.io/documentation/operate/backup-restore#restoring-a-catalog-to-a-past-version).

Related to that, the history a catalog keeps for time travel now has a disk limit. Until now it was not limited at all. The new `timeTravelSizeLimitBytes` setting caps the disk space the retained history may occupy on top of the active data set, 1 GB per catalog by default. When the history grows beyond the limit, its oldest part is given up. If you run with time travel enabled and need to go further back, raise the limit when you upgrade.

## Backups and engine control over REST and GraphQL

Until now, backups and restores were available only through the gRPC / Java API and evitaLab. In `2026.3` they can also be started through the [system API of REST and GraphQL](https://evitadb.io/documentation/operate/backup-restore#backup-and-restore-through-the-rest-and-graphql-apis), so they can be automated with nothing more than `curl`. Each call returns a task you can poll, and a finished backup is downloaded as a file. A backup that does not fit into the export storage now stops at the limit and fails with an error that names the setting to raise.

The same system APIs now manage catalogs through the same [engine mutations](https://evitadb.io/documentation/use/api/control-engine) as the gRPC API: creating, duplicating, renaming and replacing catalogs, and switching their state or mutability. All three APIs therefore offer the same operations with the same semantics. Some GraphQL and REST operations were renamed along the way; see the upgrade notes.

## What each index costs and how often it is used

Every index flag in a schema — `filterable`, `sortable`, `unique`, faceting of a reference — takes memory and adds work on the write path. Until now it was hard to tell which of these flags a catalog actually needed. The management API in `2026.3` reports statistics on two levels. For a catalog or a collection you can ask for the size on disk, the fragmentation of the data files or the size of the retained history. Each of them is requested separately, so a monitoring tool that needs one cheap value does not trigger the expensive computations. For an individual index you can get its exact heap footprint.

Alongside the costs, evitaDB now counts how often queries use each index and each schema capability. If no query has sorted by a sortable attribute for weeks, you can consider removing its `sortable` flag and save the memory and write work that come with it. Usage tracking is on by default and can be switched off with `usageStatisticsTracking`. When it is off, the statistics report usage as not measured, so an index does not look unused just because nothing was counted.

A production catalog can have hundreds of thousands of indexes, and their statistics are hard to read from a raw API response. evitaLab therefore displays them directly. There are many more new things in evitaLab than would fit here, so we describe them in [a separate article](https://evitadb.io/blog/28-whats-new-in-evitalab).

## Finding out what slows a query down

Query telemetry used to show only how long each phase took. It is now a profile of the query. Besides the phase timings, its root step carries metrics of the whole query, such as the estimated and the actual number of matching records. On request, the profile also includes the formula plan the engine built, together with the index alternatives the planner costed and rejected. Rendering the plan computes no formula, so asking for it never runs parts of the query that the engine decided to skip. The rendering does add its own time to the profile, so a run with the plan is not directly comparable with a run without it. The parts of the profile are requested as nested constraints, for example `queryTelemetry(plan())`, so more parts can be added later without breaking existing queries. See [the telemetry chapter](https://evitadb.io/documentation/query/requirements/telemetry).

evitaLab displays the profile as well, so you can look into a slow query without reading the raw telemetry output. The [article about evitaLab](https://evitadb.io/blog/28-whats-new-in-evitalab) shows what it looks like.

## Small things that come in handy

- The GraphQL API now fetches references and parents for entities of every queried scope. A nested filter or ordering of references that reads an index existing in only one scope can be wrapped in `inScope`.
- The connect timeout of the Java driver is configurable and its default was raised from 3.2 to 10 seconds. It covers the TLS handshake as well, which on a busy client host could take longer than the old limit.
- Entity-level atomicity, which we fixed for transactions in the previous release, now also holds during the initial bulk load (`WARM_UP`): a failed entity upsert is rolled back completely and the load can continue.
- evitaDB publishes a [BOM](https://evitadb.io/documentation/use/connectors/java#align-versions-with-the-bom) that aligns the versions of all evitaDB artifacts in your build, and the set of artifacts published to Maven Central is smaller.

# Bug fixes

The 2026.3 milestone has 277 closed issues, and most of them are bug fixes. Our test suite grew from 22,555 tests in `2026.2` to 44,053 in `2026.3`, and line coverage rose from 77.2 % to 83.0 %. Most of the fixes went to these areas:

- **Scopes.** Queries that combine live and archived entities (`scope(LIVE, ARCHIVED)`) and use `inScope` in filters, ordering or requirements had many corner cases: `inScope` below `not` or `or`, inside `referenceHaving` or `entityHaving`, in nested fetches, and in histograms computed over several scopes. `inScope` now behaves consistently in all of them.
- **Reflected references.** A large group of fixes concerns reflected references, which mirror a reference of another entity: changes of a scope and a reference in one upsert, inherited attributes, duplicate references and self-references are now propagated correctly.
- **Prices.** The price for sale is now selected by the same rules in the engine and in the fetched entity and respects the price mode of the query. Ordering by price no longer fails or repeats a product when a filter matches several of its prices, and ordering by discount compares the right reference prices.
- **Histograms and schema evolution.** Reference histograms now stay correct when several changes to one reference, locale or scope arrive in one upsert. Renaming an attribute no longer leaves the original attribute in the schema. When an application defines an unchanged schema from annotated classes at startup, the schema builder now sends no mutations, so the startup no longer conflicts with concurrent writes.
- **Durability.** We closed a series of narrow windows in which a crash or a concurrent operation could leave a catalog that would not load after a restart. They involved renaming or replacing a catalog, compaction, rotation of the write-ahead log, and shutting down a catalog during its initial bulk load (`WARM_UP`).
- **Change data capture.** Subscribers no longer stall silently when their position falls out of the retained history or when a catalog is replaced. Captured changes are released from memory properly. A filter by container name no longer matches by substring.
- **Observability.** A request cancelled by the client or by a timeout is no longer logged and counted as an internal error. The duration metric of external API requests is now filled in, and log lines carry the request duration and client context.

# Upgrading

`2026.3` brings several changes that need your attention before you upgrade:

- **Back up your data first — the upgrade is one-way.** The first start converts catalogs written by `2026.1` or `2026.2` to a new storage format that older releases cannot open.
- **Check the expressions in your schemas before you upgrade.** When a catalog loads, evitaDB now checks its faceting and histogram conditions and its histogram value expressions. Such an expression may read a value only if evitaDB can update the index when that value changes. A catalog whose stored schema holds an expression these rules reject does not load ([details](https://github.com/FgForrest/evitaDB/issues/1922)). Separately, operators of the same precedence level in evitaEL now evaluate from left to right, as the documentation always said: `10 - 2 + 3` gives `11` (it used to give `5`). A stored expression that mixes such operators without parentheses can therefore give a different result.
- **We recommend a full reindex after the upgrade** as a precaution. Older releases indexed a few uncommon kinds of data incorrectly. `2026.3` indexes them correctly, but entries stored before the upgrade stay as they were until the data is written again. Most catalogs hold no such data. You can, for example, write all data into a new catalog and then use `replaceCatalog` to put it in place of the original.
- **If `2026.3` cannot load a catalog, it reports the catalog as `CORRUPTED`, and the server keeps running.** Drop the catalog and build it again, or go back to your backup.
- **Java 21** is required by the server and by embedded evitaDB. The Docker image ships with it.

Among the API changes, these are the most visible ones.

The price for sale follows the price mode of the query, so `WITHOUT_TAX` queries select it by the price without tax. `null` arguments in query constraints follow one set of rules across Java, evitaQL and REST.

A known HTTP path called with an unsupported method answers `405` instead of `404`. Some catalog operations of the GraphQL and REST system APIs were renamed. The OpenAPI documents declare version 3.1.

Embedded servers created without an explicit TLS mode now require TLS. Binary sessions were removed, and the all-in-one Java driver is no longer published to Maven Central.

The complete list, with an upgrade note for every breaking change, is in the [release notes](https://github.com/FgForrest/evitaDB/releases/tag/v2026.3.0).
