---
title: A scope change and reference edits in one upsert reconcile the reflected ends inside that upsert, gated on the move
date: 2026-12-08
updated: 2026-12-18 00:52
status: accepted
kind: fix
issues: [2223, 2238, 2239]
prs: [2243, 2269, 2271]
areas:
  - evita_engine/src/main/java/io/evitadb/index/mutation/storagePart/ContainerizedLocalMutationExecutor.java
  - evita_engine/src/main/java/io/evitadb/index/mutation/local/EntityIndexLocalMutationExecutor.java
  - evita_engine/src/main/java/io/evitadb/core/collection/EntityCollection.java
  - evita_engine/src/main/java/io/evitadb/core/collection/LocalMutationExecutorCollector.java
  - evita_engine/src/main/java/io/evitadb/spi/store/catalog/persistence/storageParts/entity/ReferencesStoragePart.java
supersedes: []
superseded-by: []
relates: [2026-11-24-self-reference-work-runs-on-the-entity-executor,
  2026-09-28-indexed-reference-scope-requires-entity-component,
  2026-12-18-replaced-reference-row-removed-first-in-execution-order]
---

# A scope change and reference edits in one upsert reconcile the reflected ends inside that upsert, gated on the move

An upsert can archive or restore an entity and, in the same mutation, remove, insert, replace or edit its
references. Before this change, the reflected end of such a reference (the mirror row on the referenced entity)
was left behind or kept a different internal key. A later removal of the reference then failed with `Cannot remove
reference ... - reference doesn't exist!`, and the owner could no longer be republished. The storage executor now
reconciles both ends within the one upsert. It tracks which mirror keys the batch retires, rekeys mirrors once
their primaries have keys, and removes or keeps mirrors by the visibility rule of the source and the destination
scope. That reconciliation runs only when the batch moves an existing entity. PR #2269 handles duplicate edits and
removals in any scope. PR #2271 delegates self-counterparts on creation to the outgoing pass and pairs mirrors with
the owner's assigned key in any scope. The outgoing pass also resolves the builder-made scope-gain case in #2238.
*Same-scope parity* below describes both exceptions to the move gate.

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
  required-attribute checks see the values in the order the builder intended. The gate limits the work to moves,
  subject to the *Same-scope parity* exceptions below.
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

### Option D — keep `dev`'s code whenever the move flag is false (declined)

Limit the fixes to batches with the move flag set. This would avoid extra counterpart lookups for same-scope writes.

- **Rejected because** a same-scope duplicate edit and removal would still fail as on `dev`. Revisit this part
  only if the duplicate-aware path measurably slows same-scope writes of references that allow duplicates.
- **Also rejected because** a new entity with a self-reference would still fail with `EntityMissingException`.
  A same-scope mirror-side write beside other holders of the same target was refused with
  `All references must be replaced!` in a counterfactual run of the fix using `dev`'s partition selection.
  Predicting the key from the owner's stored counter also let writes commit with unequal keys. Revisit this part
  if ordinary propagation can directly use staged self-references, holder-specific partitions and the owner's
  assigned key.

## Decision

**Chosen: Option A.** It is the only option that keeps the upsert atomic in every observable way: one revision,
one WAL record, one CDC envelope, and the builder's priority order for uniqueness and default checks. The gate
confines the cost of move reconciliation. The *Same-scope parity* exceptions describe the same-scope duplicate
lookups. Deferred rekeying adds one empty check to a same-scope write that generates no primary. Option B would
win only if the engine could stage the first pass without a second revision bump and record the execution order
durably.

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
  mutation at all. The incoming self-counterpart skip and deferred mirror rekey still apply on creation.
- **Same-scope parity.** Move-specific branches in `isReflectionInsertionNeeded` and
  `EntityIndexLocalMutationExecutor` select `dev`'s expression first when the flag is false. Keep move reconciliation
  state behind the flag. Two fixes also need to act when the flag is false.

  1. **Duplicate-aware edit and removal (PR #2269).** In any scope,
     `EntityIndexLocalMutationExecutor#getRepresentativeReferenceKeys` keeps the stored representative key when the
     same run edits and then removes a reference. Without a move, `removeCounterparts` (formerly
     `removeScopeCounterparts`) removes the exact mirror by internal key.
     `propagateOrphanedReferenceAttributeMutations` skips edits of a row the batch removed, and
     `isInsertedWithoutExactCounterpart` allows creation of an inserted duplicate's mirror when no live counterpart
     has its exact key. On `dev`, an edit to the sibling's representative value moved the duplicate into the
     sibling's partition. The removal could then delete that partition or leave the removed duplicate's mirror.
     Queries for the sibling's value failed with `Reference partition ... was unexpectedly not found`. The same
     defect occurred without a move.
  2. **Self-counterparts and mirror-side writes (PR #2271).** On creation or a move,
     `createAndRegisterReferencePropagationMutation` skips the entity's own counterparts so the outgoing pass can
     build their mirrors from the staged references. The stored references part lacks those rows, so creating an
     entity with a self-reference failed on `dev` with `EntityMissingException`. The reflected branch of
     `generateMissing` only reads partitions listing the entity being written, for every owner, because a target's
     partitions list every holder's mirrors. If the owner has no primary with the mirror's representative values,
     the insert uses `ReferenceKeyManager#newReplacementPrimaryKey` and queues the mirror via
     `registerMirrorReplacement`. `finishMirrorReplacements` copies the owner's assigned key to the mirror. The
     collector calls it on a move and `applyChanges` calls it otherwise, including on creation. Predicting the key
     from the owner's stored counter let pairs commit with unequal internal keys when the allocator assigned a
     different key.
- **Order inside a moving batch.** Explicit removals are propagated from the **source** scope before the move.
  `ReferenceKeyManager` records exact retired keys (collection, entity, reference name, target, internal key), so
  the insertion scan and the scope cleanup skip rows another pass is already removing. Mirror replacements wait
  until the primary batch assigns its key; `LocalMutationExecutorCollector` then calls
  `finishMirrorReplacements`, which rekeys mirrors through `ReferencesStoragePart#replaceReferenceKeys` before
  the root consistency check and triggers run.
- **Representative partitions on the source side.** A ranked reference leaving its only indexed scope reuses the
  representative key that an earlier write in the batch already selected
  (`EntityIndexLocalMutationExecutor#getSourceRepresentativeKey`), so rank writes on both sides of a raw move
  unindex the partition they indexed.

## Verification

These results were recorded for PR #2243.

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
  `dev`, and every probe that passes on `dev` passes on the fix. The other 22 failed on both. Eighteen cover the
  raw hand-built shapes under *Consequences*. Two assert a fresh key on a positive-key re-insert (`dev` refuses
  the upsert), and two expect the self-mirror shape above to commit (`dev` commits it with unequal keys). Both
  contracts changed deliberately as described in *Decision*.
- The whole `evita_functional_tests` suite (`-P unitAndFunctional`, which also holds the engine's unit tests):
  41,163 tests, 0 failures, 0 errors, 70 skipped.

## Consequences & open follow-ups

- **Damaged catalogs are not repaired.** A pair whose keys already differ stays damaged; the next removal of that
  reference still fails. The upgrade note on the issue recommends a full reindex for catalogs that combined scope
  changes with reference edits in one upsert.
- **Unmeasured cost on archive, restore and same-scope writes.** With the gate on, `removeCounterparts` loads each
  counterpart's `ReferencesStoragePart` to find the exact mirror row, where `dev` decided from index partitions alone.
  Same-scope writes of references allowing duplicates load it too. A removal retires the exact counterpart through
  `removeCounterparts`, and a duplicate the upsert inserts is matched to its counterpart by exact key. Same-scope
  costs are limited to the *Same-scope parity* exceptions and the empty `applyChanges` check. Measure these costs
  on a production WAL replay before optimizing.
- **Raw hand-built batches from the original scope-change review.** On both builds, the PR #2243 probes failed for
  a ranked positive-key primary replacement, a surviving-rank edit during a move, plain rank writes on both sides
  of a move with both scopes indexed, and a plain row edited to a surviving row's rank and then removed during a
  move (the destination query then failed on a missing partition). The builder cannot produce these shapes. It
  turns edit-then-remove into a plain removal and orders every attribute upsert after the move.
- **Duplicate-reference defects have separate issues.** The original scope-change report (#2223) concerned
  removal during a move.
  - #2238 covers adding a ranked self-reference while the entity gains the scope its mirrors are indexed in. The
    builder could produce the failed upsert, which raised
    `GenericEvitaInternalError: Reference ... (generic) ... was not found!`. PR #2271 resolves that case by leaving
    the entity's own counterparts to the outgoing pass, which reads the staged references. PR #2269 separately
    handles the raw upsert that edits a duplicate's representative value and removes it in one uninterrupted
    run, including removal of its mirror.
  - #2239 covers indistinguishable duplicates and the partition breakage when one is removed. PR #2269 fixes the
    partition breakage for an edit and removal in one uninterrupted run. Writes could still leave duplicate rows
    sharing representative values after #2269. PR #2270 refuses indistinguishable duplicates in touched groups
    when consistency validation runs.
  - An unrelated mutation between a colliding edit and the removal, a value swap between two duplicates, and an
    edit reverted within one upsert still failed as on `dev` in the PR #2269 probes.
- **F1 — Temporary key issuance (latent, found by code reading only).** Issuing temporary keys is not idempotent.
  A repeated `generateMissing` call could leave the first generated primary without a mirror. The current pass
  runs `generateMissing` at most once per reference and owner. The move-only `isMirrorHandled` guard does not
  cover same-scope writes.
- **F2 — Pairing failure ordering (latent, found by code reading only).** A same-scope failure in
  `finishMirrorReplacements` would surface after index-trigger dispatch and after the traffic record is marked
  successful. The savepoint still rolls back the upsert.
- **The retired-key lookup** (`isScopeRetiredReference`) relies on `ReferenceKey#equals`, which treats an unknown
  internal key as a wildcard. Builder-made removals carry complete stored keys, and the lookup rejects the negative
  keys of new rows, so only a hand-built removal with internal key 0 on a duplicate reference could match the wrong
  row.
- **Not investigated:** the report's side note that a catalog restored from a point-in-time backup without WAL
  rejected its first write with `WriteAheadLogCorruptedException`.

## Related work

- [Self-reference work runs on the entity executor](2026-11-24-self-reference-work-runs-on-the-entity-executor.md):
  the outgoing pass rebuilds a self-reference group from in-flight primary rows to create self-mirrors on creation
  or a move.
- [Indexed reference scope requires the entity component](2026-09-28-indexed-reference-scope-requires-entity-component.md):
  the scope-span rule that decides whether a relation is maintained in a scope, which drives which mirrors the move
  keeps.
- [A replaced reference row is removed first, in execution order only](2026-12-18-replaced-reference-row-removed-first-in-execution-order.md):
  executes an upsert in an order other than its WAL record, where the order cannot change the stored rows or what
  uniqueness accepts, unlike Option B here.

## Timeline

- **2026-12-07** — reported with a reproduction test against the 2026.2 release
- **2026-12-08** — two-pass split prototyped and declined; atomic reconciliation bounded and gated on the move, PR #2243 opened
- **2026-12-11** — duplicate-aware same-scope handling for an edit and a removal in one upsert, PR #2269
- **2026-12-11** — the outgoing pass handles self-counterparts of entities being created or moved. Mirror-side
  writes take the owner's assigned key in PR #2271.
