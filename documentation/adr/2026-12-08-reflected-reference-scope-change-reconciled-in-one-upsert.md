---
title: A scope change and reference edits in one upsert reconcile the reflected ends inside that upsert, gated on the move
date: 2026-12-08
updated: 2026-12-11 01:17
status: accepted
kind: fix
issues: [2223, 2238, 2239]
prs: [2243, 2269]
areas:
  - evita_engine/src/main/java/io/evitadb/index/mutation/storagePart/ContainerizedLocalMutationExecutor.java
  - evita_engine/src/main/java/io/evitadb/index/mutation/local/EntityIndexLocalMutationExecutor.java
  - evita_engine/src/main/java/io/evitadb/core/collection/EntityCollection.java
  - evita_engine/src/main/java/io/evitadb/core/collection/LocalMutationExecutorCollector.java
  - evita_engine/src/main/java/io/evitadb/spi/store/catalog/persistence/storageParts/entity/ReferencesStoragePart.java
supersedes: []
superseded-by: []
relates: [2026-11-24-self-reference-work-runs-on-the-entity-executor,
  2026-09-28-indexed-reference-scope-requires-entity-component]
---

# A scope change and reference edits in one upsert reconcile the reflected ends inside that upsert, gated on the move

An upsert can archive or restore an entity and, in the same mutation, remove, insert, replace or edit its
references. Before this change, the reflected end of such a reference (the mirror row on the referenced entity)
was left behind or kept a different internal key. A later removal of the reference then failed with `Cannot remove
reference ... - reference doesn't exist!`, and the owner could no longer be republished. The storage executor now
reconciles both ends within the one upsert. It tracks which mirror keys the batch retires, rekeys mirrors once
their primaries have keys, and removes or keeps mirrors by the visibility rule of the source and the destination
scope. That reconciliation runs only when the batch moves an existing entity. References that allow duplicates also
need same-scope handling (see *Key technical details*). One builder-made shape with duplicate self-references still
fails and is tracked separately in #2238.

## Why

The entity builder emits this shape naturally. A client that rebuilds a product on one editor sets the references
and then the scope, so "the sale ended and the product lost a parameter value" becomes `setScope(ARCHIVED)` plus
`removeReference(...)` in one upsert. Only one pair out of ~100,000 was damaged in the catalog where it was found,
but the damage is permanent: once the keys differ, every later removal of the reference fails and the whole upsert
is refused.

The builder orders the mutations of one upsert by priority (`ExistingEntityBuilder#toMutation`,
`LocalMutation#getPriority`): removals (10) run before the scope change (1), and inserts and attribute writes (0)
and reference attribute upserts (−1) run after it. A builder upsert can therefore need work on **both** sides of
the move, and the fix has to keep that order.

### Previous state

`ContainerizedLocalMutationExecutor#popImplicitMutations` took one of two branches. A batch that changed scope
ran only the scope reconciliation (`REMOVE_NON_INDEXED` and `insertReflectedReferences`). The propagation of the
batch's explicit reference inserts and removals (`verifyReflectedReferences`) ran only when the scope did not
change. The scope path could not pick the removal up either: it skipped dropped references, and
`REMOVE_NON_INDEXED` acts only where a relation stops being maintained, which never happens when both ends are
indexed in both scopes. Inserts survived because the move marks every row for creation. Removals were lost.

## Options considered

### Option A: reconcile both ends inside the one atomic upsert, gated on the move (chosen)

Keep the single upsert and the builder's order. Propagate the explicit removals from the source scope before the
move, then reconcile visibility and inserts in the destination, recording exact retired keys so no pass recreates
a row another pass is removing.

- **Pros:** one owner revision, one WAL record and one CDC envelope per upsert, exactly as on `dev`. Uniqueness and
  required-attribute checks see the values in the order the builder intended.
- **Cons:** a large, stateful addition to the storage executor (retirement sets, replacement maps, a finishing
  step in the collector). Review kept finding new raw shapes, so the frozen corpus below is the evidence that
  matters, not the unit of change.

### Option B: split the upsert into two internal passes, references and scope (declined)

Execute the reference mutations first and the scope change with the rest second, each through a full index and
storage finalization, under one savepoint. A prototype tried three orders: edits first, scope first, and
references first.

- **Pros:** each pass reuses the existing same-scope or scope-only path, which already worked when a client sent
  two upserts.
- **Cons, measured on the prototype:**
  - No single order preserves the builder's semantics. References-first refused a builder-made reference-attribute
    edit whose new value was unique only in the scope being left: atomic `dev` moves first and accepts it.
    Edits-first refuses a rename while leaving the only unique scope. Scope-first fails when entering a unique scope
    before an optional conflicting value is removed, and it deletes a mirror that an explicit mirror removal then
    cannot reach.
  - The owner version went up by two (2 → 4) instead of one. Keeping one revision would need a per-upsert version
    policy for every touched entity, counterparts included, or a staged storage overlay.
  - Triggers, ID allocation and storage writes of the first pass happen before the second, and both passes dispatch
    their own cross-entity reevaluations from two pre-states.
  - Executing an internal order different from the WAL record would need a durable marker, so that historical WAL
    records keep their historical meaning on replay.
- **Rejected because:** it changes the uniqueness outcome of builder-made upserts, the entity revision, and the
  WAL replay contract, to fix a defect that atomic reconciliation fixes without touching any of them. Revisit only
  if the engine ever gains a staged storage overlay for other reasons.

### Option C: repair damaged pairs at read or removal time (declined)

Proposed with the report: let `removeExistingEntityPks` look up the internal key the mirror actually has, and let
`createCounterpartPresencePredicate` compare internal keys so that a stale mirror no longer blocks a new one.

- **Pros:** it would also clean up catalogs already damaged by the defect.
- **Cons:** partition membership supplies only entity primary keys, so a repair has to read the counterpart's rows
  and guess the right one by representative values. Treating a stale row as absent schedules an insertion while
  the old row still exists. Both put a heuristic on paths every reference write takes.
- **Rejected because:** with the propagation fixed, healthy data no longer becomes damaged, and the maintainer's
  upgrade guidance for the release that carries the fix is a full reindex, which rebuilds both ends from the
  primary references. Revisit if a catalog that cannot be reindexed turns up with mismatched pairs.

### Option D — keep `dev`'s same-scope path (declined)

Fix the edit-and-remove shape only when the move flag is true. With the flag false, keeping `dev`'s path would
avoid the extra counterpart lookups for same-scope writes.

- **Rejected because** a same-scope edit and removal would still fail as on `dev`. Revisit only if the duplicate-aware
  path measurably slows same-scope writes of references that allow duplicates.

## Decision

**Chosen: Option A.** It is the only option that keeps the upsert atomic in every observable way: one revision,
one WAL record, one CDC envelope, and the builder's priority order for uniqueness and default checks. The gate
confines the cost of move reconciliation. The same-scope cost for references that allow duplicates is described
under *Key technical details*. Option B would win only if the engine could stage the first pass without a second
revision bump and record the execution order durably.

Two narrower choices belong to the same decision:

- **A re-insert that reuses its retired positive key yields one consistent pair with that key.** No fresh key is
  promised. A same-scope write keeps the key too, `ReferencesStoragePart#replaceOrAddReference` revives the row in
  place without lowering the key high-water mark, and CDC carries the submitted key as on any concrete-key insert.
- **A hand-built batch that removes a self-reference mirror and inserts a new primary at the same representative
  rank is refused** with `InvalidMutationException`. The refusal is raised inside the upsert savepoint, so nothing
  is published. The builder cannot produce this shape: `BuilderReferenceBundle#upsertDuplicateReference` rejects a
  different internal key with the same rank.

## Key technical details

- **The gate.** `EntityCollection#inspectUpsertMutations` collects the requested scope bits during the existing
  reserved-target validation walk (session writes) and during WAL replay. Replay therefore computes the same mask
  as the original write. A scope-only archive or restore passes its scope directly; generated counterpart batches
  pass none. `ContainerizedLocalMutationExecutor#prepareScopeChange` compares the mask with the loaded entity body,
  and `isChangingExistingEntityScope` gates move reconciliation. It is false for a new entity (including one created
  directly in ARCHIVED), for a scope mutation that keeps the current scope, and for every batch that carries no scope
  mutation at all.
- **Same-scope parity is an invariant, not an optimization.** Move-specific branches such as
  `isReflectionInsertionNeeded` return `dev`'s expression first when the flag is false. A future change must keep
  move reconciliation state behind the flag.

  **Exception for references that allow duplicates.** In any scope,
  `EntityIndexLocalMutationExecutor#getRepresentativeReferenceKeys` keeps the stored representative key when the same
  run edits and then removes a reference. Without a move, `ContainerizedLocalMutationExecutor#removeCounterparts`
  (formerly `removeScopeCounterparts`) removes the exact mirror by internal key.
  `propagateOrphanedReferenceAttributeMutations` skips edits of a row the batch removed, and
  `isInsertedWithoutExactCounterpart` lets the insertion pass create a counterpart for a duplicate the upsert inserts
  when no live counterpart has its exact key.

  On `dev`, editing a duplicate to its sibling's representative value and removing it in one upsert moved the row
  into the sibling's partition and then deleted that partition. Queries for the sibling's value failed with
  `Reference partition ... was unexpectedly not found`, and the removed duplicate's mirror stayed on the referenced
  entity. The defect occurs in the same scope as well, so the duplicate-aware handling runs with the move flag off.
- **Order inside a moving batch.** Explicit removals are propagated from the **source** scope before the move.
  `ReferenceKeyManager` records exact retired keys (collection, entity, reference name, target, internal key), so
  the insertion scan and the scope cleanup skip rows another pass is already removing. Mirror replacements wait
  until the primary batch assigns its key; `LocalMutationExecutorCollector` then calls
  `finishMirrorReplacements`, which rekeys mirrors through `ReferencesStoragePart#replaceReferenceKeys` before
  consistency checks and triggers run.
- **Representative partitions on the source side.** A ranked reference leaving its only indexed scope reuses the
  representative key that an earlier write in the batch already selected
  (`EntityIndexLocalMutationExecutor#getSourceRepresentativeKey`), so rank writes on both sides of a raw move
  unindex the partition they indexed.

## Verification

- `ReflectedReferenceScopeChangeRemovalTest` (75 cases): the reported scenarios and every reproduction found during
  review, in both directions (LIVE → ARCHIVED and ARCHIVED → LIVE), with key agreement asserted on both ends, the
  reference index queried, and state checked after an engine reopen. Before the fix, 14 of the 71 cases that existed
  then passed on `dev`.
- `ReflectedReferenceScopeChangeUpsertTest` (83 cases): builder-made upserts across the three mirror-indexing
  layouts and five kinds of edit, with and without a move (60 cases), the builder's attribute-order outcomes for
  scoped uniqueness, creation directly in ARCHIVED, and one publication case that asserts a one-step owner version
  increase, equality of the returned and stored versions, one WAL entity upsert and one CDC owner envelope. `dev`
  fails 4 of the 30 moving cases: a scope change plus a removal left the mirror behind.
- Counterfactual: with the gate forced off for moving batches, exactly those 4 builder cases fail again.
- A frozen corpus of 235 review probes ran against the fix and against atomic `dev`: 213 pass on the fix, 86 on
  `dev`, and every probe that passes on `dev` passes on the fix. The 22 still red fail on `dev` too. Eighteen are
  the shapes under *Consequences*. Two assert a fresh key on a positive-key re-insert (`dev` refuses the upsert),
  and two expect the self-mirror shape above to commit (`dev` commits it with unequal keys). Both contracts changed
  deliberately; see *Decision*.
- The whole `evita_functional_tests` suite (`-P unitAndFunctional`, which also holds the engine's unit tests):
  41,163 tests, 0 failures, 0 errors, 70 skipped.

## Consequences & open follow-ups

- **Damaged catalogs are not repaired.** A pair whose keys already differ stays damaged; the next removal of that
  reference still fails. The upgrade note on the issue recommends a full reindex for catalogs that combined scope
  changes with reference edits in one upsert.
- **Unmeasured cost on archive and restore.** With the gate on, `removeCounterparts` loads each counterpart's
  `ReferencesStoragePart` to find the exact mirror row, where `dev` decided from index partitions alone. Same-scope
  writes of references allowing duplicates load it too: a removal retires the exact counterpart through
  `removeCounterparts`, and a duplicate the upsert inserts is matched to its counterpart by exact key. Not
  benchmarked; measure it on a production WAL replay before optimizing.
- **Raw hand-built batches still fail as they do on `dev`.** These are a ranked positive-key primary replacement,
  a surviving-rank edit during a move, plain rank writes on both sides of a move with both scopes indexed, and a
  plain row edited to a surviving row's rank and then removed during a move (the destination query then fails on
  a missing partition). The builder cannot produce these shapes. It turns edit-then-remove into a plain removal
  and orders every attribute upsert after the move.
- **Duplicate-reference defects are filed separately.**
  - #2238: adding a ranked self-reference while the entity gains the scope its mirrors are indexed in fails the
    upsert with `GenericEvitaInternalError: Reference ... (generic) ... was not found!`. The entity builder still
    reaches it. PR #2269 handles the raw upsert that edits a duplicate's representative value and removes it in one
    uninterrupted run, so the removed duplicate's mirror is removed too.
  - #2239: PR #2269 fixes the partition breakage when a duplicate is edited and removed in one uninterrupted run.
    Duplicates sharing a representative value are still accepted.
  - An unrelated mutation between a colliding edit and the removal, a value swap between two duplicates, and an
    edit reverted within one upsert still fail as on `dev`.
- **The retired-key lookup** (`isScopeRetiredReference`) relies on `ReferenceKey#equals`, which treats an unknown
  internal key as a wildcard. Builder-made removals carry complete stored keys, and the lookup rejects the negative
  keys of new rows, so only a hand-built removal with internal key 0 on a duplicate reference could match the wrong
  row.
- **Not investigated:** the report's side note that a catalog restored from a point-in-time backup without WAL
  rejected its first write with `WriteAheadLogCorruptedException`.

## Related work

- [Self-reference work runs on the entity executor](2026-11-24-self-reference-work-runs-on-the-entity-executor.md):
  the outgoing pass that rebuilds a self-reference group from in-flight primary rows, which this fix relies on for
  self-mirrors on a move.
- [Indexed reference scope requires the entity component](2026-09-28-indexed-reference-scope-requires-entity-component.md):
  the scope-span rule that decides whether a relation is maintained in a scope, which drives which mirrors the move
  keeps.

## Timeline

- **2026-12-07** — reported with a reproduction test against the 2026.2 release
- **2026-12-08** — two-pass split prototyped and declined; atomic reconciliation bounded and gated on the move, PR #2243 opened
- **2026-12-11** — duplicate-aware same-scope handling for an edit and a removal in one upsert, PR #2269
