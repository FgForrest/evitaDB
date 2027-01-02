---
title: Number catalog folders from one engine-wide counter seeded from every token the engine state names
date: 2026-11-30
updated: 2026-11-30 12:05
status: accepted
kind: refactor
issues: [1573]
prs: [2114]
areas: [evita_engine/src/main/java/io/evitadb/core/engine, evita_engine/src/main/java/io/evitadb/spi/store/engine, evita_store/evita_store_server/src/main/java/io/evitadb/store/engine, evita_engine/src/main/java/io/evitadb/core/sequence]
supersedes: []
superseded-by: []
relates: [2026-08-06-catalog-folder-decoupling, 2026-09-12-restore-catalog-to-earlier-version]
---

# Number catalog folders from one engine-wide counter seeded from every token the engine state names

A catalog folder is named `<catalogName>_<generation>`, and its token doubles as the identity of one *incarnation*
of a catalog. The generation now comes from **one engine-wide counter** instead of one counter per catalog name.
At boot that counter is seeded above every generation that the persisted engine state names (every binding,
including those of missing catalogs, and every tombstone), not only above the folders found on disk. The per-name
map and its retirement rule for the restore's scratch names are gone, and so is the never-written `generationPeaks`
field of the engine state. Its serialized section stays behind, always empty, so that data written by development
snapshots still loads.

## Why

Two operations compare a folder token captured earlier with the current binding to detect that a catalog was
substituted: `EngineMutationPrecondition`, used by the final swap of a restore, and
`PublishRestoredCatalogTask#scratchIsStillOurs`. That is sound only if a token never repeats.

With per-name counters this held only by abstinence. The map gained an entry for every distinct name the process
materialised, and the restore mints a random scratch name per invocation. Its counter therefore had to be retired by
hand, while a client-chosen name's counter must never be retired. That asymmetric rule lived in a javadoc and in
review, and review had already caught one violation.

Analysing the change found a second, independent defect. **The boot seed read only the directories on disk**, so a
token the published engine state still named, but whose folder was absent, could be drawn again after a restart.
Both shapes were reproduced on `0bd3d86e15` by tests that failed before the change:

- **Rename alias.**
  1. A catalog `alpha` (`alpha_1`) is renamed to `sales`; the token stays `alpha_1`.
  2. The folder disappears, and after a reboot `sales` is MISSING and still bound to `alpha_1`.
  3. Defining `alpha` draws `alpha_1` again, so two catalogs are bound to one folder. *Read from the code, not
     reproduced:* when the folder reappears, both point at the same data.
- **Drained tombstone.**
  1. A dropped catalog's tombstone `products_1` survives into the next boot.
  2. Boot cleanup confirms the folder gone.
  3. Recreating `products` draws `products_1` again. *Read from the code, not reproduced:* a crash between that
     create's WAL append and its bootstrap write leaves the old tombstone naming the new folder, and the next boot
     deletes it.

The per-name scheme hit both in the common first-incarnation case. A counter for a name with no folder on disk
restarts at 1.

### Previous state

- `Evita#catalogGenerationSequences` was an engine-scoped `SequenceService` keyed by catalog name under
  `SequenceType.CATALOG_GENERATION`.
- It was seeded from a per-name maximum of the folder suffixes on disk, plus a persisted `CatalogGenerationPeak[]`
  that no production path ever wrote.
- `Evita#retireCatalogGenerationSequence` handed back the scratch name's counter at the end of every restore.

See `2026-08-06-catalog-folder-decoupling` (generation table rows, "reclaimed at the tombstone drain") and
`2026-09-12-restore-catalog-to-earlier-version` ("That required making folder generations monotonic").

## Options considered

### Option A: one engine-wide counter, seeded from the engine state's tokens and the disk (chosen)

- **Pros:**
  - a token cannot repeat in a process for any name, by construction;
  - nothing accumulates, so nothing is retired;
  - the seed is one maximum over tokens the storage layer already holds;
  - no format field is needed.
- **Cons:**
  - suffixes become sparser and are shared across names;
  - one catalog's high number raises everyone's next one.

### Option B: keep per-name counters and add the engine state's tokens to the seed

- **Pros:** the smallest change that closes the redraw defect.
- **Cons:**
  - the map and its asymmetric retirement rule stay;
  - seeding per name from tokens means attributing a token to a name by its prefix, and after a rename the prefix
    names the wrong catalog.
- **Rejected because:** it fixes the defect but keeps the fragility that motivated the change.

### Option C: persist a counter watermark in the engine state, written on every commit

- **Pros:** would also protect tokens that no state names and no folder carries any more.
- **Cons:** a format field and a write obligation on every engine commit, including WAL replay.
- **Rejected because:** nothing needs identity across a restart. Expectations are captured in-process from the
  current state, and the current state's tokens are exactly what the seed now covers. Revisit if a preconditioned
  operation ever has to be resumed from durable state after a restart.

### Option D: exact-token exclusion instead of a numeric maximum

- **Pros:** immune to a stray name with a huge numeric tail lifting the counter.
- **Cons:** a set held for the process lifetime and a lookup per attempt.
- **Rejected because:** per-source caps on the numeric seed (see *Key technical details*) give the same protection
  with no state.

### Option E: refuse allocation when the counter is exhausted

- **Rejected because:** with the seed capped at `Long.MAX_VALUE / 2`, the counter cannot realistically reach the
  end of its range. A refusal path, and a defined outcome for boot adoption when it triggers, would be code with no
  reachable trigger.

## Decision

**Chosen: Option A.** It removes the rule-by-abstinence and closes the redraw defect in one place: the boot seed.
Option C is the natural extension if durable identity is ever needed. After this change it would be a single
`long`, not a per-name array.

## Key technical details

- **Counter:** `CatalogFolderContext` holds an `AtomicLong`, drawn once per allocation or adoption *attempt*, so a
  name the filesystem refuses is never retried. It is seeded through the constructor from
  `CatalogFolderOperations#observedFolderGenerationPeak`, which `Evita`'s constructor calls before any allocation,
  adoption or WAL replay can draw.
- **Seed:** `CatalogFolderAllocator.observedPeak` takes the maximum over:
  - every binding and tombstone token of the persisted engine state, counting canonical suffixes up to
    `Long.MAX_VALUE / 2`;
  - the directories under the storage root, counting suffixes up to `Integer.MAX_VALUE` only. A folder that exists is
    already protected by the failing `createDirectory`. The scan merely saves attempts, so stray junk must not lift
    the counter for every catalog.
- **Canonical suffix:** ASCII digits after the last `_`, no leading zero, at least one character before the `_`.
  The parser is deliberately independent of `CatalogFolderClassifier#hasGenerationSuffix`, which stays loose on
  purpose.
- **Invariant:** every token the engine state names must feed the seed. A new place that persists a folder token
  outside bindings and tombstones has to be added there, or its token can be drawn again after a restart.
- **Format:** `EngineState.generationPeaks` leaves the model, but its section stays in the serialized layout. It is
  always written empty and skipped on read, and the `serialVersionUID` is unchanged, so an engine state written by a
  development snapshot of this version loads as it is. The released readers (`EngineStateSerializer_2025_6`,
  `_2026_1`, `_2026_2`) are unchanged. Dropping the section under the same UID was tried first and rejected on
  measurement:
  - a snapshot's bootstrap fails at boot with `CorruptedRecordException: Invalid checksum`, because the unread
    section shifts where the record's checksum is read, and the engine does not start at all;
  - removing the engine bootstrap and the engine WAL by hand starts the engine empty, with the existing catalog
    folders left on disk and ignored.

  Snapshot formats carry no compatibility promise, but a deployment running a snapshot could then be repaired only
  by hand and at the cost of its catalogs, while the empty section costs one byte.

## Verification

- **Red before the change.** `CatalogGenerationSequenceMonotonicityTest` failed on `0bd3d86e15` for the stated reason:
  - one sequence across names: `orders_1`;
  - the seed above JUNK directories of other names: `gamma_1`;
  - the rename alias: `alpha_1`;
  - the drained tombstone: `products_1`;
  - the `int` wrap: `x_-2147483648`.
- **Red against the first implementation.** That implementation capped every seed source at `Integer.MAX_VALUE`. A bound
  token above that range, surviving a restart, a drop and a recreate, was drawn again: `products_2147483648`.
- **Counterfactual.** With the seed reduced to the directory scan, the rename-alias and drained-tombstone tests fail
  again.
- **Snapshot data.** Storage written by a build of `0bd3d86e15` (a live catalog with one transaction, a warm-up
  catalog and a dropped catalog) boots twice on this change, with one engine mutation in between, and both catalogs
  come back with their entities. Without the reserved section the first boot fails with `Invalid checksum`.
  `EngineStateSerializerTest#shouldSkipEntriesOfTheReservedSection` covers the skip and fails when the skip loop is
  removed.
- **Unit level:**
  - `CatalogFolderAllocatorTest.BootSeed`: each source alone, the maximum across sources, both limits on both sides,
    and the canonical grammar;
  - `CatalogFolderContextTest`: the seeded constructor drawing one sequence for all names.
- **Full functional suite:** 40,049 tests, 0 failures. The 3 errors are tests that need Docker and cannot start in
  the sandbox.

## Consequences & open follow-ups

- **Accepted limits.**
  - A token above `Long.MAX_VALUE / 2` can arise only from a legacy catalog name with a 19-digit numeric tail. It is
    not protected across a restart.
  - The folder suffix grows with the global counter. A catalog name near the filesystem's 255-byte component limit
    already fails on its `<name>_0.catalog` data file above about 245 bytes. The counter narrows that window further
    only once it has ten or more digits, which requires a legacy folder or catalog name with a long numeric tail.
  - Tokens that no state names and no folder carries can be drawn again after a restart. This is harmless while
    expectations stay in-process.
- **Follow-up:** the next `EngineState` serial version change drops the reserved section. The backward-compatible
  reader of this layout then keeps skipping it.
- **Parked, existing and not made worse:**
  - restore cleanup checks the scratch binding and then deletes by name in a separate step (`PublishRestoredCatalogTask#cleanUp`);
  - the boot inventory divergence is computed before forward WAL replay and applied after it;
  - the `AtomicLong` overloads of `SequenceService#getOrCreateSequence` had no production caller already before this
    change.

## Related work

- `2026-08-06-catalog-folder-decoupling`: introduced the folder tokens, the per-attempt burn and the disk-scan seed.
  This record replaces its per-name `SequenceService`, its peaks-plus-scan seed and its "reclaimed at the tombstone
  drain" follow-up.
- `2026-09-12-restore-catalog-to-earlier-version`: introduced the token comparison as an identity check and the
  scratch-name retirement this record removes. Its "process-bounded" premise held only for tokens the seed covered.

## Timeline

- **2026-09-14:** follow-up recorded in the restore ADR, issue #1573 filed.
- **2026-11-30:** analysed and reviewed adversarially. The boot-seed redraw defect was found and reproduced, and the
  change was implemented in PR #2114. A boot test on snapshot data kept the removed field's section in the layout.
