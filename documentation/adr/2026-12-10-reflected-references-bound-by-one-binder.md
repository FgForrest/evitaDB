---
title: Bind reflected references through one catalog step
date: 2026-12-10
updated: 2026-12-10 03:07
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
renames, replacements and entity schema updates now resolve those values with one binder. Each operation completes
its own schema and binding checks before installing its changes.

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

The binder resolves an unbound reflection, a reflection whose source differs by value, or a reflection whose own
declaration or source is addressed by the change. A rename or replacement first plans the relabeled schemas of all
surviving collections. The binder reads those schemas, including the incoming collection under its destination
name. The catalog checks the bindings and, for a session, their effective namespaces before storage, lookup
changes or schema exchanges.

The all-or-nothing boundary covers each entity schema update's child mutations, compound and namespace checks,
reflection bindings and collection checks. It also covers the schema and binding checks of one collection rename or
replacement. An accepted entity schema update installs its own schema, then stores the other collections' bindings.
An accepted relabel installs both collection lookups, exchanges the relabeled schemas and stores their bindings.
A failure while applying the relabel plan raises the warm-up publication barrier or rolls back the live transaction.

The deferred expression-trigger build runs at the end of the catalog batch and uses the same recovery paths
when it refuses a change.
[Warm-up trigger build refusal raises the barrier]

When `ADDING_ENTITY_TYPES` implicitly creates an absent collection for `updateEntitySchema`, creation is a separate
catalog operation that may already have published in warm-up before the entity schema update refuses a child mutation.

## Key technical details

- `ReflectedReferenceBinder#bind` walks sources, including legacy chains, and returns schema values to its caller.
- Collection relabel and `EntityCollection#updateSchema` share the binding planner. Each supplies its proposed
  schemas. Session namespace checks use the reflection's prior name. Replay follows those renames and skips the
  namespace checks.
- Replacing an occupied destination schedules a trigger rebuild for every surviving owner that references it.
  The primary-key lookup follows the incoming collection and drops the displaced key.
- Legacy chain comparison follows surviving collection primary keys to their current names. A removed participant
  keeps its old name when the name is free or held by a newly created collection. If a survivor takes that name,
  the comparison drops the removed participant's previous chains.
- `EntityCollection#exchangeAndStoreSchema` stores changed bindings and schedules a trigger rebuild even when the
  reflection's collection schema version stays the same.
- `EntityCollection#initSchema`, `Migration_2026_3` and `LegacyRepresentativeKeyPreflight` use the stored binding.
  `CreateReflectedReferenceSchemaMutation` previews a binding against the catalog schema. Child mutations use
  the preview's inherited compounds for name checks. The engine binds the finished schema.
- In sessions and WAL replay, catalog preflight follows nested renames in order. A wrapper whose final name
  matches the targeted collection's name is accepted by the name check. A different final name requires a
  catalog-level rename.
- The warm-up relabel copies the generation identified by the source flush and installs a shell derived from that
  flush result, including after compaction.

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

Run 4 ran 3,255 tests across 152 classes, with 0 failures, 0 errors and
10 skips. `CollectionRelabelExpressionTriggersTest` passed 19 cases covering refused and accepted
replacements, lookup identity, and restart. `ReflectedReferenceGroupRenameTest` passed 24 cases including both
legacy-chain participants through session updates and WAL replay. `ReflectedReferenceDefaultComponentsFunctionalTest`
passed nine cases, including the raw two-child update and its replay. The 21 existing chain-refusal tests passed.

Run 6 passed 28 cases in `CollectionRelabelExpressionTriggersTest`, including same-name children and refused
name changes in both session states and startup replay. `ReflectedReferenceDefaultComponentsFunctionalTest`
passed 13 cases, including the separate-update requirement and replay of the batch that restores indexing.

## Consequences & open follow-ups

- Earlier mutations of a multi-mutation catalog batch may remain applied in warm-up when a later operation is
  refused. [Compound elements checked on the finished schema]
- A single update that indexes an existing unindexed self-reference and creates its reflection is refused, as on
  `origin/dev`. The creation preview reads the source before the update. Indexing the source in one update and
  creating the reflection in a second succeeds. Supporting one update requires resolving the finished source
  for the preview while preserving inherited compound name-variant checks for child mutations.
- The proposed binding gives #2143 a way to check inherited compound elements before exchange.
- Live incorporation and startup replay compile expression triggers per WAL record, while a session compiles them
  after applying the batch. Preserving the session's build boundary in the WAL would close the gap.
  [Warm-up trigger build refusal raises the barrier]
- A replacement followed by a repair of its target in the same catalog schema call can succeed in the session
  and fail during replay. The trigger rebuild for unchanged owners of the destination checks the replacement
  record before the repair record. Draining triggers at the session's batch boundary during replay closes this
  case as well. The rebuild is required because an incompatible replacement on its own can publish a catalog
  whose triggers refuse to build at startup.
- Dropping or displacing a collection leaves its catalog-wide unique values in the catalog index. Once the key
  lookup stops resolving the removed collection, a lookup of one of those values fails with
  `CollectionNotFoundException`. Cleanup belongs in the collection removal paths.
- Replacement rebuilds trigger definitions. Existing owner rows whose histograms or conditional facets depend
  on the replaced collection's attributes retain the results computed before replacement. Updating those rows
  belongs to schema-change reindexing.
- Concurrent edits to a source and an existing reflection can both reach the WAL with disjoint conflict keys even
  when incorporation would refuse their combined bindings. Include the source dependency in conflict admission
  for edits to existing reflections.
- Source value comparison ignores the derived name variants of inherited compounds. A direct update to the source
  forces a fresh binding. A replacement whose source differs only in stored variants can still retain the previous
  binding until restart. Compare the effective variants when deciding whether to reuse a binding.
- A remote client can keep a cached reflection owner's schema across a rebind that preserves its version. Invalidate
  the owner's cache entry when effective inherited settings change.
- GraphQL and REST schema APIs return group name variants for reflected references, fixing the previous nulls
  and errors.
- Each entity schema update compares every reflection with its source by value. The comparison cost is negligible
  next to applying a schema change.

## Related work

- Partition migration uses stored binding to read indexed components before migrating index records.
  [Single-owner partitions as registry rows]

## Timeline

- **2026-12-10** — unified the rename and schema update paths and documented the shared binding rule.
- **2026-12-10** — moved relabel validation ahead of storage, covered occupied destination dependencies and
  recorded the remaining validation and client cache gaps.

[Indexed reference scope requires the entity component]: 2026-09-28-indexed-reference-scope-requires-entity-component.md
[Compound elements checked on the finished schema]: 2026-12-01-compound-elements-checked-on-finished-schema.md
[Warm-up trigger build refusal raises the barrier]: 2026-11-16-warm-up-trigger-build-refusal-raises-the-barrier.md
[Single-owner partitions as registry rows]: 2026-10-20-single-owner-partitions-as-registry-rows.md
