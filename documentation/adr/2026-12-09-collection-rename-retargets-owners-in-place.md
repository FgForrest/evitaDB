---
title: Collection rename retargets and versions surviving owners in place and requires a fresh write snapshot
date: 2026-12-09
updated: 2026-12-09 23:00
status: accepted
kind: fix
issues: [2109, 2112]
prs: [2113]
areas: [evita_api/src/main/java/io/evitadb/api/requestResponse/schema/dto, evita_engine/src/main/java/io/evitadb/core/catalog, evita_engine/src/main/java/io/evitadb/core/collection, evita_engine/src/main/java/io/evitadb/core/transaction, evita_store/evita_store_server/src/main/java/io/evitadb/store/catalog]
supersedes: []
superseded-by: []
relates: [2026-11-16-warm-up-trigger-build-refusal-raises-the-barrier, 2026-04-23-conditional-facet-indexing, 2026-05-06-reference-histogram-statistics]
---

# Collection rename retargets and versions surviving owners in place and requires a fresh write snapshot

A collection rename or replacement updates its surviving managed references as part of applying the rename.
The same mutation derives the updates in the session, during trunk incorporation and during WAL recovery.
An overlapping writer retries from a fresh snapshot so that the session and trunk derive the rename from
the same predecessor.

## Why

Schema references and expression triggers use collection names. Leaving the old name in the schema index
kept dispatch routes to a removed collection. Removing only that name exposed self-references that still
needed it while replay built the rename's triggers. A referencing collection could also keep the old name
on disk, preventing the histogram descriptor from being built on startup.

### Previous state

Warm-up installed the renamed collection before notifying the owners. Live application notified the owners
first, so the survivor missed its own rename and the discarded collection could write back under the reused
name. Reference retargeting exchanged a schema without advancing its version or storing its schema part.
The live merge and a clean restart could therefore both lose the change.

## Options considered

### Derive and store retargets inside the rename, with admission at the WAL tail (chosen)

- **Pros** — A single WAL record defines the rename and its retargets. Owners use ordinary schema adoption, and
  the session validates the same predecessor the trunk uses.
- **Cons** — A rename conflicts with overlapping catalog writes across all collections. The later writer retries.

### Separate explicit owner mutations

- **Pros** — Explicit owner records could supply owner conflict keys and change captures.
- **Cons** — Replay builds the rename's triggers before reading the next record. Ordinary reference-target
  mutations also refuse reflected references.
- **Rejected because** — The rename needs its derived updates at its own WAL position. A session-time list can
  miss concurrent owners, and earlier rename-only WAL records still need derivation.

### Stable collection identity

- **Pros** — References could survive a name change by resolving an immutable identifier.
- **Cons** — Managed target, group, and reflected source names appear in stored schemas, WAL records, and APIs.
- **Rejected because** — Migrating durable identity and exposing its mapping is a storage and API redesign.
  A stale checkpoint can lack the identity of the collection that took over a vanished name.

### Refusal guard in both catalog states

- **Pros** — A session can refuse the affected shapes before changing any collection.
- **Cons** — It takes away successful managed collection renames and still needs a compatible replay path.
- **Rejected because** — Previously accepted rename-only WAL records still need correctly ordered self-retargets.
  With the old live order, purging the source alone prevents replay of a rename followed by removal of its
  histogram self-reference.

### Refuse referenced-target renames during warm-up

- **Pros** — The warm-up path avoids exchanging several collections for one user operation.
- **Cons** — Callers would need to make the catalog live to rename a managed reference target or group.
- **Rejected because** — The existing publication barrier can preserve the last valid bootstrap while warm-up
  applies the same managed rename as the live path.

### Record the derived plain retargets as cascade mutations

- **Pros** — Ordinary owner records could supply conflict keys and collection-filtered change captures for plain references.
- **Cons** — Reflected owners and older rename-only WAL would still lack those captures.
- **Rejected because** — Admission must cover the whole predecessor state. Extra cascade records would leave a
  partial CDC contract and broaden the patch.

### Variant A, retain existing owner schema versions

- **Pros** — The storage-part write alone would make a plain retarget survive merge and restart.
- **Cons** — Two different owner definitions could share one cache key and optimistic-locking version.
- **Rejected because** — A persisted target or group change is a schema change, so the owner needs a new version.

### Variant B, project and adopt every final schema with an additional source version if needed

- **Pros** — Planning could validate projected scopes and triggers before any schema exchange.
- **Cons** — It adds a second version increment to a survivor with self-retargets and couples the fix to broader
  admission, overwrite, driver cache and CDC work.
- **Rejected because** — One version increment per affected collection preserves the rename's version semantics.
  Reusing schema exchange and the load-time binder keeps the derivation inside the existing publication boundary.

## Decision

Install the survivor and purge the source name before retargeting every surviving collection. First update managed
target and group names and the source names of reflections. Then bind reflections using the final definitions.
An affected external owner advances by one when its declarations or inherited binding change. The survivor's name
mutation accounts for its one increment. Both use the normal schema exchange and schema storage part.

A warm-up failure after the name exchange raises the existing unpublishable barrier. The last published bootstrap
still names a complete catalog for activation or restart. The reflection collision preflight runs before any name
exchange in a session.

## Key technical details

- `Catalog#installRenamedCollection` establishes the survivor set. `EntityCollection` retargets the declarations
  and binds them against that set. Warm-up writes through the instance currently installed under each name.
- The append stage refuses `(containsCollectionRename && base != tip) || base < lastRename` with
  `ConflictingCatalogMutationException` before consulting ordinary conflict keys. `base` is the session's
  snapshot version, `tip` is the predecessor of the version about to be reserved, and `lastRename` is the
  latest appended rename version. All writers pass through the check, including keyless writers and policy `NONE`.
- The transaction manager initializes the watermark at the recovered tip and the append stage advances it as soon
  as the rename append returns successfully. Reservation and append failures leave it unchanged. The existing
  durability gate applies when WAL sync fails. WAL version mismatches use the existing version reconciliation.
- WAL recovery uses the same derivation and binding. A collision on the survivor that an older batch removed in
  a later record can reach that record during replay. New sessions refuse the collision in preflight.

## Verification

The baseline ran 450 cases, with 11 failures in the 13 rename probes. All 437 tests outside the probes passed.
The focused run passed 33 tests, including all 13 original probe cases. The expanded targeted run passed 485 tests.
Package coverage across schema, indexing, transaction, CDC and driver ran 2,055 tests with two skips.
Eight counterfactual runs exercised the purge, live survivor order, binding, owner version, both admission checks
and the warm-up barrier. The original live order with the purge failed WAL replay at the rename, before the
reference-removal record. All experimental source edits were restored byte for byte. The full suite ran
41,581 tests in 1,864 suites, with 41,511 passes and 70 skips.

Review verification passed 495 targeted tests. Both commit orders passed for plain rename, replacement and a
rename in a schema batch. A rename opened after an earlier commit reached the WAL received a retryable conflict
until that commit became visible. Two more counterfactuals showed that both the session-only collision preflight
and the replay exception for the colliding self-reflection are required to load a legacy replacement batch.
The unfiltered review run had 41,586 tests in 1,864 suites, with 41,516 passes, 70 skips and no failures or errors.

## Consequences & open follow-ups

A client that tracks an owner's schema version observes an increment after a target or group rename. A transaction
that overlaps a rename may need to reopen its write session even if it writes a different collection.

The Java driver's latest-by-name cache, collection-filtered CDC for derived owners, and an overwrite whose
destination is already referenced by other collections remain follow-ups for 2026.4.

## Related work

- The existing warm-up barrier prevents publication after an in-place schema operation fails.
  [Warm-up trigger build refusal](2026-11-16-warm-up-trigger-build-refusal-raises-the-barrier.md)
- Purging the source and installing the survivor together keeps conditional facet dispatch aligned with the live owner.
  [Conditional facet indexing](2026-04-23-conditional-facet-indexing.md)
- Histogram descriptors resolve attributes through the retargeted schema at load and replay.
  [Reference histogram statistics](2026-05-06-reference-histogram-statistics.md)

## Timeline

- **2026-12-09** — Selected in-place retargeting and rename admission for 2026.3.
