---
title: Stamp every traffic recording container and query constraint with its serialVersionUID, and refuse recordings that predate the stamps
date: 2026-12-14
updated: 2026-12-14 21:15
status: accepted
kind: feature
issues: [2139]
prs: [2311]
areas: [evita_store/evita_store_server/store/query, evita_store/evita_traffic_engine, evita_api/api/requestResponse/trafficRecording]
supersedes: []
superseded-by: []
relates: [2026-12-01-query-telemetry-parts-as-child-constraints, 2026-08-04-query-telemetry-actionable-profile, 2026-07-18-traffic-recording-on-demand-export]
---

# Stamp every traffic recording container and query constraint with its serialVersionUID, and refuse recordings that predate the stamps

The traffic recorder now writes its containers, the `Query`, its header constraints and every query constraint
through `SerialVersionBasedSerializer`, the mechanism catalog storage and the WAL already use. Each object carries its
class's `serialVersionUID` as a leading `long`, so a later payload change is handled the usual way: bump the UID and
register the old serializer as a backward-compatible reader. Query enums stay on `EnumSerializer`, unstamped and
append-only. Recordings written before the stamps existed (evitaDB 2026.3 and older) are refused with an error that
names their origin, not read.

## Why

A traffic recording exists to reproduce what happened, and it is often inspected or replayed after an upgrade. Yet its
format broke with almost every release. The recording carried no version and no per-object stamp, so a reader that
expected a changed payload consumed bytes belonging to the next element. The most recent break: 2026.3 cannot read a
2026.2 recording that holds a bare `queryTelemetry()`, because the constraint went from zero bytes to a child count.
`2026-08-04-query-telemetry-actionable-profile` and `2026-12-01-query-telemetry-parts-as-child-constraints` both
recorded that break as unavoidable, since no versioning existed for query constraints.

### Previous state

The traffic Kryo is `WalKryoConfigurer`, `QuerySerializationKryoConfigurer` and
`TrafficRecordingSerializationKryoConfigurer`, composed in that order. Only the mutations of the first were versioned.
The query configurer registered its classes (the `Query`, the header and every constraint) with plain serializers.
The traffic configurer registered its eight containers the same way, and those records were not even `Serializable`,
so they had no `serialVersionUID` to stamp.

## Options considered

### Option A — a serialVersionUID stamp on every object (chosen)

Wrap every non-enum registration of both configurers in `SerialVersionBasedSerializer`, the mechanism catalog storage
and the WAL use.

- **Pros:** one mechanism across all Kryo persistence. A changed constraint gets its own reader without touching the
  rest, and `kryo-bwc-audit` checks the new registrations with no change to the tool.
- **Cons:** 8 bytes per stamped object, and a query is a tree of them. Measured on three representative queries:
  - a filtered product page with `entityFetch` grows from 51 to 115 bytes (8 stamps);
  - a category listing with hierarchy, price filters, facets and histograms grows from 137 to 281 bytes (18 stamps);
  - an entity detail with three reference fetches grows from 139 to 267 bytes (16 stamps).

  A `QueryContainer` around the first query grows from 110 to 182 bytes (+65 %).

### Option B — one format version per recording, with a frozen configurer per version (declined)

Stamp the session or the recording once, and keep a snapshot of the whole configurer set for every version that
changed anything.

- **Pros:** about 8 bytes per session instead of per constraint.
- **Cons:** a second versioning scheme next to `SerialVersionBasedSerializer`. Every payload change freezes a copy of
  roughly 140 registrations, and `kryo-bwc-audit` cannot see any of it.
- **Rejected because:** a scheme the audit cannot check would let a payload change ship without a reader. That is
  exactly the failure this record exists to stop, and the issue ruled the option out for that reason. Revisit if the
  per-object overhead shows up as memory pressure in the recorder (sessions discarded as `MEMORY_SHORTAGE`).

### Option C — read pre-change recordings through a frozen, unversioned Kryo (declined)

Detect a pre-change recording by its first container failing to read, then re-read the file through a second Kryo
that registers the plain payload serializers.

- **Pros:** 2026.3 exports would stay readable by 2027.1.
- **Cons:** it covers 2026.3 output only. Recordings from 2026.2 with a bare `queryTelemetry()` were already
  unreadable. The second Kryo must be kept in step with every snapshot reader added later, and the logic sits on the
  core read path rather than in a reader.
- **Rejected because:** it buys one release's exports at a permanent maintenance cost. Revisit if a 2026.3
  recording has to be replayed on a later version. Until then such a recording is read by the version that wrote
  it.

### Option D — tell pre-change recordings apart by Kryo class id (declined)

Move the eight containers to new ids, and bind the old ids `5000`–`5007` to a reader that refuses with a message
naming the pre-versioning format. This is the repair `2026-12-01-query-telemetry-parts-as-child-constraints`
sketched for `queryTelemetry`.

- **Pros:** an exact diagnosis for a pre-change file. The id is the only exact discriminator in the old bytes.
- **Cons:** eight registrations that do nothing but refuse, kept indefinitely.
- **Rejected because:** a recording from a *newer* version whose stamp this version does not know needs the same
  "this version cannot read it" error anyway, and that error cannot be exact. One translated message that names both
  origins serves both cases with no dead registrations.

## Decision

**Chosen: Option A, with pre-change recordings refused.** The stamp reuses the mechanism and the audit that already
keep catalogs and the WAL readable, and nothing less than a per-class stamp lets one constraint change without
freezing the others. The refused files are bounded: exports written by evitaDB 2026.3 or older, plus the locally
generated benchmark corpora, which no part of this repository tracks. Option B wins only if the 8-byte stamps turn out
to cost recorder memory in production.

## Key technical details

- **Registrations:** `QuerySerializationKryoConfigurer` and `TrafficRecordingSerializationKryoConfigurer` spell out
  `new SerialVersionBasedSerializer<>(new XSerializer(), X.class)` on every line. `kryo-bwc-audit` parses that
  literal form, so a helper method or a loop would hide every class from it.
- **Ids are positional, and the duplicates are deliberate.** `HierarchyOfSelf`, `HierarchyStopAt`, `Segments`,
  `Segment` and `SegmentLimit` are each registered twice, and both copies are wrapped. Removing a copy renumbers
  every registration below it. New registrations are appended at the tail.
- **Enums are unstamped.** An enum's `serialVersionUID` is always `0L`, so it carries nothing. Enums travel as
  ordinals: a constant may be appended, never inserted, removed or reordered. The audit cannot see an enum change.
- **Container records** in `evita_api/.../requestResponse/trafficRecording` implement `Serializable` explicitly and
  declare their own `serialVersionUID`. A record without one would stamp `0L`.
- **Refusal:** `InputStreamTrafficRecordReader` catches `StoredVersionNotSupportedException`, both while it indexes
  the file and while it streams records. It rethrows an `EvitaInvalidUsageException` that names both possible
  origins (evitaDB 2026.3 or older, or a newer version), the class and the UID, with the original as its cause.
  `ClientSyntheticTestState` and `SanityChecker` do the same for `queries.kryo`, asking for the corpus to be
  regenerated. `OffHeapTrafficRecorder` reads only its own disk buffer, which is recreated on every start, so it
  translates nothing.
- **A pre-change file fails on its first record.** The reader takes the first 8 bytes of the container's payload
  as a UID: Kryo's null marker and seven bytes of the session UUID. These cannot match a real UID, so detection
  needs no marker.
- **`SpacingGap` embeds an `Expression`** through a serializer it holds directly rather than through Kryo. A change
  to the expression's binary form therefore needs a `SpacingGap` UID bump, not just its own.
- **What `kryo-bwc-audit` can see.** The query constraints carried the same `serialVersionUID` in 2026.3, so the
  audit guards them now: a payload change without a UID bump fails it. Until 2027.1 is released, a bumped constraint
  UID still requires a reader for the 2026.3 value. That reader serves only recordings of 2027.1 development builds,
  since 2026.3 never wrote the stamp. The container records had no UID at `release_2026-3`, so the audit cannot see a
  container payload change until `release_2027-1` exists. No released recording holds a stamped container before
  then.
- **Data types inside constraints** (strings, numbers, ranges, dates) go through the shared `KryoFactory`
  registrations, which are unstamped. They are bound by the same contract as in the WAL and catalog storage, and
  this record does not change it.

## Verification

- `TrafficRecordingFormatTest` walks ids `1000`–`1999` and `5000`–`5099` of the recorder's Kryo. Every non-enum
  registration must be a `SerialVersionBasedSerializer` over a class with a non-zero UID. Counterfactual: unwrapping
  the `Query` and `SessionStartContainer` registrations fails it, naming each class. The test also checks the
  `attributeEquals` stamp. It frames recordings by hand through `StorageRecord` and the session descriptor, and checks
  that the reader:
  - reads one stamped with the current UIDs back, as a positive control;
  - refuses, with the translated message, an unstamped container;
  - refuses a container stamped with an unknown UID;
  - refuses a `QueryContainer` whose nested `attributeEquals` carries an unknown UID.
- `QuerySerializationTest` (322 tests) round-trips every constraint through the shared configurer; it used to
  re-register `HistogramHaving` with a local, unstamped serializer. The eight container serializer tests,
  `OffHeapTrafficRecorderTest`, `EvitaGrpcTrafficRecordingExportIntegrationTest` and
  `InScopeReducedIndexPlanFunctionalTest` (225 tests) are green on the stamped format.
- The full functional suite ran 42,090 tests. The only failure was `ChangeCaptureRingBufferTest`, a CDC concurrency
  test this change does not touch, which passed three reruns in isolation. The 213 errors were release-upgrade tests
  whose fixtures that run skipped. A second run generated the fixtures with the released engines and passed all 11
  classes, 277 tests.
- `EvitaOnDemandTrafficRecordingTest` derives its chunk-count and capped-size bounds from five measured runs. The
  manual recording now takes 5 chunks of 32 kB where it took 3 or 4. The 4,000-byte capped export measured
  14,265–14,915 bytes against a derived ceiling of 20,200; the smallest uncapped export measured 24,008.
- `kryo-bwc-audit` against `release_2026-3` parses 316 registrations (126 of them new) and reports 0 findings,
  0 unparsed and 0 unverified. Counterfactual: adding one varint to `AttributeEqualsSerializer.write` makes it report
  `SERIALIZER CHANGED WITHOUT UID BUMP` and exit 1. The same edit to `QueryContainerSerializer` passes, as described
  above.
- The audit's own baseline needed a fix. It resolved the previous release to a bare branch name. A checkout holding
  only `origin/release_2026-3` has no such ref, so every class lost its released history and the audit passed
  without comparing anything. It now uses the remote-tracking ref when no local branch exists, and exits 2 when a
  baseline does not resolve.

## Consequences & open follow-ups

- **Exports written by evitaDB 2026.3 or older cannot be read by 2027.1.** The reader refuses them with an error
  naming both possible origins. Read such a recording with the version that wrote it.
- **A newer recording that uses a class this version does not register** (a constraint or container added later)
  fails with Kryo's own `Encountered unregistered class ID` error, not the translated message. The file is still
  refused. Translating it would mean matching Kryo's message text, so it is left as is.
- **Benchmark query corpora (`queries.kryo`)** loaded by `ClientSyntheticTestState` and `SanityChecker` must be
  regenerated. Their generator is not in this repository.
- **Recordings grow** by 8 bytes per stamped object, as measured above. The disk ring buffer therefore holds fewer
  sessions at the same size.
- **The `queryTelemetry` repair** that `2026-12-01-query-telemetry-parts-as-child-constraints` sketched for 2026.2
  recordings is moot: every pre-change recording is refused now.

## Related work

- `2026-12-01-query-telemetry-parts-as-child-constraints` and `2026-08-04-query-telemetry-actionable-profile`
  documented the format break as unavoidable for lack of this mechanism. `QueryTelemetry` is now stamped like every
  other constraint.
- `2026-07-18-traffic-recording-on-demand-export` produces the exported files that `InputStreamTrafficRecordReader`
  reads, the only recordings that outlive an upgrade. The disk ring buffer is recreated on every start.

## Timeline

- **2026-12-01** — issue #2139 filed after the `queryTelemetry` format break
- **2026-12-14** — implemented, PR #2311 opened
