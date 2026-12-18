---
title: A replaced reference row is removed before its replacement is inserted, in execution order only
date: 2026-12-18
updated: 2026-12-18 01:10
status: accepted
kind: fix
issues: [2371]
prs: [2373]
areas:
  - evita_engine/src/main/java/io/evitadb/core/collection/LocalMutationExecutorCollector.java
  - evita_engine/src/main/java/io/evitadb/core/collection/ReferenceReplacementOrder.java
supersedes: []
superseded-by: []
relates: [2026-12-08-reflected-reference-scope-change-reconciled-in-one-upsert]
---

# A replaced reference row is removed before its replacement is inserted, in execution order only

A reference whose cardinality forbids duplicates may hold one row per target when a write ends. One upsert can still
insert the new row of a target before it removes the old one, and in between two rows to one target are alive. The
indexes keep one row per owner and target for such a reference, so that window corrupted them. The engine now executes
the removal of the old row before the insert of the new one. The WAL, conflict keys, traffic recording and change
capture keep the order the client submitted.

## Why

A client that sends local mutations directly can name both rows by their internal keys: the Java session or gRPC.
REST and GraphQL mutations carry no internal key, so they cannot address two rows to one target. The Java entity builder
sorts removals first. Cardinality is checked at the end of the write (`ContainerizedLocalMutationExecutor
#verifyReferenceCardinalities`), so the insert-first order was legal, but every index update in between ran on two live
rows. Measured on `dev` with the insert first, in `WARM_UP` and `ALIVE` alike:

- `facetHaving` for the target lost the other owners, and the entity's later delete did not restore them
- with `REFERENCED_GROUP_ENTITY`, `groupHaving` missed the owner and its later delete failed with an internal error
- a new row first set to the value of the old row and then changed was refused with `Sanity check - record not found!`

The same writes with the removal first were right in every case.

## Options considered

### Option A: reorder the execution, keep the submitted order everywhere else (chosen)

`LocalMutationExecutorCollector#execute` asks `ReferenceReplacementOrder` for the order to execute an upsert's local
mutations in. A removal of a stored row moves to just before the first insert of another row to the same target. Edits
of the removed row move with it only when everything they pass is a mutation of the same target. Everything after that
call uses the ordered list. The entity mutation itself stays as submitted.

- **Pros:** every index stays as it is. The final stored rows are the same in both orders, only the index states the
  write passes through change. A list with nothing to move is returned as the same instance after one pass.
- **Cons:** the execution order differs from the WAL record, so replay has to order again, and the rule has to stay
  storage-neutral for every WAL record ever written.

### Option B: teach every index to hold two rows of one target (declined)

The first attempt changed the group index to count rows per target and read reference attributes from the exact row.
It took about 220 lines for the group index alone.

- **Rejected because:** with the facet index added to the tests, 32 of 38 cases were still wrong. Facets, attribute
  updates and partitions all assume one row per target, and each would need the same rework. Revisit only if a reference
  that forbids duplicates ever has to keep two live rows to one target past the end of a write.

### Option C: reorder before the WAL record is written (declined)

Rewrite the `EntityUpsertMutation` in `EntityCollection#upsertEntityInternal`, where the primary key assignment already
rewrites it, so that the WAL, replay and change capture all see the executed order.

- **Rejected because:** conflict keys are collected from the WAL record and treat both rows to one target as one key. A
  bounded delta applied to both rows then kept the delta of the old row instead of the new one, and a transaction that
  commits in the submitted order was refused with `ConflictingCatalogCommutativeMutationException` (measured with a
  probe on `dev`). Change capture would also no longer show what the client sent. Revisit only if conflict keys ever
  tell two rows of one target apart.

### Option D: refuse an insert while another row to the target is alive (declined)

- **Rejected because:** the final state is legal and the builder can produce the same state, so the refusal would only
  punish the order. It would also be a breaking change for gRPC clients.

## Decision

**Chosen: Option A.** It fixes every index at once without touching any of them, and it keeps the WAL, the conflict keys
and change capture faithful to the client. It is not the split rejected by the related record below: that split changed
which writes uniqueness accepts and the entity revision, and needed a durable marker for old WAL records. This one only
moves a removal earlier, which releases values sooner and leaves the stored rows the same.

## Key technical details

- `ReferenceReplacementOrder#order` is called in `LocalMutationExecutorCollector#execute` and for the self-reference
  batch in `#applyImplicitMutations`, which goes to `applyBatch` directly. Replay and the upserts derived for reflected
  references reach `execute`, so they are ordered by the same call.
- **Invariant:** the order chosen for execution must leave the stored rows exactly as the submitted order would. Replay
  orders a WAL record again with the code of the version that replays it, so a rule that changes stored state would
  change the meaning of every WAL record written before it.
- Internal keys are compared explicitly. `ReferenceKey#equals` treats a new negative key and a stored positive key as
  equal.
- Never reordered: `*_WITH_DUPLICATES` references, removals without a stored internal key (an `insert, remove` of an
  unknown key ends without the row, `remove, insert` with it), a write that also inserts the removed row's own key, a
  replacement with a zero-key mutation of the target between the insert and the removal, and a replacement whose old-row
  edit would pass a mutation outside the target: it could take a unique value another row still holds, or be judged in
  the wrong scope.

## Verification

`ReferenceRowReplacementIndexingTest` runs each scenario in both orders on separate catalogs, in `WARM_UP` and `ALIVE`,
and compares stored rows, mirror rows and the results of `facetHaving`, `groupHaving` and `referenceHaving`, before and
after the entity is deleted. It also checks that the WAL keeps the submitted order and that an insert-first write with a
bounded delta on both rows commits with the new row's value. With both ordering calls bypassed, all 22 scenario cases
fail, each on its insert-first side, and the self-reference batch scenario fails when only the second call is
bypassed. `ReferenceReplacementOrderTest` pins the order and that a list with nothing to move is returned as the same
instance. The functional suite passed locally with 43,475 tests; three Testcontainers classes need Docker and are left
to CI.

## Consequences & open follow-ups

The fix covers two live rows to one target. Three rows to one target in one write, and a replacement kept in its
submitted order by the rule above, still run with two rows alive and can leave a facet without an owner. A write kept in
order by a zero-key mutation can still be refused, as it is in either order.

## Related work

- [2026-12-08-reflected-reference-scope-change-reconciled-in-one-upsert](2026-12-08-reflected-reference-scope-change-reconciled-in-one-upsert.md)
  rejected executing an upsert in an order other than its WAL record when that order changed uniqueness outcomes. This
  record executes another order where it cannot.

## Timeline

- **2026-12-17**: insert-first replacement reported in #2371
- **2026-12-18**: fixed by ordering the execution
