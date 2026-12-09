---
title: Bind reflected references through one catalog step
date: 2026-12-10
updated: 2026-12-10 00:38
status: accepted
kind: fix
issues: [2253, 2109, 2112]
prs: []
areas:
  - evita_api/src/main/java/io/evitadb/api/requestResponse/schema/dto
  - evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference
  - evita_engine/src/main/java/io/evitadb/core/catalog
  - evita_engine/src/main/java/io/evitadb/core/collection
  - evita_engine/src/main/java/io/evitadb/index/usage
  - evita_store/evita_store_server/src/main/java/io/evitadb/store/catalog
relates:
  - 2026-12-01-compound-elements-checked-on-finished-schema
  - 2026-09-28-indexed-reference-scope-requires-entity-component
  - 2026-11-16-warm-up-trigger-build-refusal-raises-the-barrier
  - 2026-10-20-single-owner-partitions-as-registry-rows
supersedes: []
superseded-by: []
---

# Bind reflected references through one catalog step

A reflection inherits its source's schema settings, including the group type and its name variants. Collection
renames and entity schema updates now resolve those values with one binder. An entity schema update that fails its
checks leaves its collection and every reflection it would change as they were before the call.

## Why

Renaming a collection that a reflection inherited as its group tried to set the group on the reflection and threw.
A collection rename also depended on notification order. The renamed collection needed to be visible under its
destination name throughout notification, with its source name purged afterwards (#2109). Retargeted schemas could
also be lost at restart because their new targets were exchanged in memory without reaching storage (#2112).

### Previous state

Several paths bound reflections in the engine. They selected between plain binding and binding after a schema change,
found the original through the catalog accessor, a chain walk or a pushed source reference, and ran during or after
changes to the participating schemas. A warm-up push could install a reflection before a later check refused the
source update, leaving the inherited values and the expression triggers out of sync.

## Options considered

### One pure binder with a shared catalog step (chosen)

Compute bindings against the proposed schemas, check the candidates, then install and store them. This puts
source resolution in one place. Each entity schema update compares the value of every reflection's source.

### A group-only pass after the rename loop

A second pass would resolve the reported group rename with a narrowly targeted change.

- **Rejected because** it adds a special case beside two other mechanisms and misses stale bindings when a
  reflection's owner is relabeled.

### Push bindings from each relabeled source

A push already knows which source has changed and could visit only its consumers.

- **Rejected because** the push depends on notification order, including for self-references and sources whose own
  collection moves.

### Keep the per-collection installs in warm-up

Installing each reflection as it is computed avoids holding the other bindings until validation finishes.

- **Rejected because** a refusal leaves reflections bound to a source state that was refused, with stale triggers.
  That refusal bypasses the unpublishable barrier, so a later flush can publish the partial result.

### Merge the two binding methods

One method would remove the caller's choice of how to fill indexed components.

- **Rejected because** catalog load must preserve the components read from disk. Filling them could advertise indexes
  that were never built. [Indexed reference scope requires the entity component]

### Drop the binding in the create-reflection mutation

The engine always sees the mutation and can resolve its reflection.

- **Rejected because** client schema builders apply the same mutation without an engine and need the bound preview.

## Decision

Use one pure binder for stored and live schemas. Stored state uses plain binding. A live change, including WAL
replay, uses the after-change binding, which fills default components in newly indexed scopes. The two bindings
agree when a bound reflection preserves its indexed scopes.

The binder resolves an unbound reflection, a reflection whose source differs by value, or a reflection addressed by
the change. Relabeling changes names. The catalog binds after all surviving collections have their new names.

An entity schema change computes all of its bindings and runs its checks before any schema exchange. An accepted
change installs its own schema, then stores the other collections' bindings. A batch can apply several entity
schema changes and each has its own check and install boundary.

## Key technical details

- `ReflectedReferenceBinder#bind` walks sources, including legacy chains, and returns schema values to its caller.
- `Catalog#rebindReflectedReferences` serves collection rename and `EntityCollection#updateSchema`. The latter
  supplies its proposed schema, including the source of a self-reflection created in the same update. Session
  namespace checks use the reflection's prior name. Replay follows those renames and skips the namespace checks.
- `EntityCollection#exchangeAndStoreSchema` stores changed bindings and schedules a trigger rebuild even when the
  reflection's collection schema version stays the same.
- `EntityCollection#initSchema`, `Migration_2026_3` and `LegacyRepresentativeKeyPreflight` use the stored binding.
  `CreateReflectedReferenceSchemaMutation` retains the client preview.

## Verification

Run 1 passed 1,477 tests. `ReflectedReferenceSchemaTest` passed 69 cases covering binding rules and inherited
values. `ReflectedReferenceGroupRenameTest` passed 18, `ReferencedCollectionRenameRestartTest` passed 16 and
`ReflectedReferenceChainRefusalFunctionalTest` passed 21. The API checks ran 19 cases in
`CatalogGraphQLEntitySchemaQueryFunctionalTest` and 12 in `CatalogRestEntitySchemaEndpointFunctionalTest`.

Run 2 reproduced all five refusal cases on the baseline and passed all five in
`ReflectedReferenceSchemaChangeRefusalTest` after the change. The final reactor ran 2,886 tests across
137 classes, with 0 failures, 0 errors and 0 skips.
`ReflectedReferenceDefaultComponentsFunctionalTest` passed six cases, including the new WAL replay and
restart. `SortableAttributeCompoundNameClashTest` passed 33 cases, and
`ReducedIndexMembershipCompletenessTest` passed 35.

## Consequences & open follow-ups

- One entity schema change now applies all of its checked bindings or none in warm-up. Earlier mutations of a
  multi-mutation catalog batch may remain applied when a later mutation is refused.
  [Compound elements checked on the finished schema]
- The proposed binding gives #2143 a way to check inherited compound elements before exchange.
- A refused warm-up rename batch can still leave stale triggers for changes it already applied (#2113 finding 5).
  [Warm-up trigger build refusal raises the barrier]
- GraphQL and REST schema APIs return group name variants for reflected references, fixing the previous nulls
  and errors.
- Each entity schema update compares every reflection with its source by value. The comparison cost is negligible
  next to applying a schema change.

## Related work

- Partition migration uses stored binding to read indexed components before migrating index records.
  [Single-owner partitions as registry rows]

## Timeline

- **2026-12-10** — unified the rename and schema update paths and documented the shared binding rule.

[Indexed reference scope requires the entity component]: 2026-09-28-indexed-reference-scope-requires-entity-component.md
[Compound elements checked on the finished schema]: 2026-12-01-compound-elements-checked-on-finished-schema.md
[Warm-up trigger build refusal raises the barrier]: 2026-11-16-warm-up-trigger-build-refusal-raises-the-barrier.md
[Single-owner partitions as registry rows]: 2026-10-20-single-owner-partitions-as-registry-rows.md
