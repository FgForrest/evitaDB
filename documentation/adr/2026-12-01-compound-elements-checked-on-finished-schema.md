---
title: Compound elements must be comparable, checked once on the finished entity schema where a change touches them
date: 2026-12-01
updated: 2026-12-01 10:39
status: accepted
kind: fix
issues: [2049]
prs: [2128]
areas:
  - evita_api/src/main/java/io/evitadb/api/requestResponse/schema
  - evita_api/src/main/java/io/evitadb/api/requestResponse/schema/builder
  - evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute
  - evita_engine/src/main/java/io/evitadb/core/collection
  - evita_engine/src/main/java/io/evitadb/core/catalog
supersedes: []
superseded-by: []
relates:
  - 2026-09-08-warm-up-invalid-schema-refuses-to-publish
  - 2026-08-26-warm-up-per-entity-mutation-atomicity
  - 2026-11-03-schema-builder-no-op-mutation-pruning
---

# Compound elements must be comparable, checked once on the finished entity schema where a change touches them

The schema accepted a sortable attribute compound with an element of type `Predecessor`,
`ReferencedEntityPredecessor` or `Expression`. None of them is `Comparable`, so the compound's sort index cannot
order them, and every write that gave the compound a value failed in `SortIndex#assertComparable`. That included a
write that set only the compound's other, comparable element. Such a compound is now refused when it is defined. The
schema builder refuses it, and the engine refuses it once more on the finished entity schema, after all child
mutations of one entity schema update have been applied and before the schema is exchanged. The engine check covers
only the compounds the update actually affects.

## Why

The failure surfaced on the first write, far from the schema change that caused it, and nothing could be written into
the compound afterwards. The builder alone could not prevent it. GraphQL, REST and gRPC clients send raw schema
mutations that never pass through a builder. A Java client also skips the check when it runs an older driver.

Two constraints made the placement non-obvious:

- **Existing catalogs may already hold such a compound.** It cannot hold a value, but it can exist in a published
  schema. A check that validates every compound of the schema would refuse every later, unrelated schema change of
  that entity, including its WAL replay. Applications that re-declare their whole schema through the builder at every
  start would then fail on startup after an upgrade.
- **A schema update is a sequence of child mutations, and its intermediate states may be invalid.** A compound may
  name an attribute that is created later in the same update. An attribute may be renamed into a compound's slot and
  then given a comparable type. A retype may be followed by removing the compound.

## Options considered

### Option A — builder only (declined)

Refuse the compound in `InternalSchemaBuilderHelper#checkSortableTraits`, where the other element checks already live.

- **Pros:** no engine change; it cannot affect loading or WAL replay.
- **Cons:** raw mutations from the external APIs, and older Java drivers, still create the broken compound.
- **Rejected because:** the maintainer wanted every definition path covered. The issue's open points named the raw
  mutation path explicitly.

### Option B — a check inside each child mutation's `mutate()` (implemented first, then replaced)

Check the element type in `CreateSortableAttributeCompoundSchemaMutation`, `CreateAttributeSchemaMutation`,
`ModifyAttributeSchemaTypeMutation`, `UseGlobalAttributeSchemaMutation` and the attribute-rename paths.

- **Pros:** the refusal is local to the mutation that introduces the problem.
- **Cons:** each mutation sees an intermediate schema. Valid sequences were refused, for example a rename into a
  compound's slot followed by a retype to `Integer`, or a retype followed by removing the compound. Every new route
  into a compound slot needed its own check, and three review rounds kept finding more of them.
- **Rejected because:** the verdict depends on the finished schema, not on any single step.

### Option C — one check on the finished entity schema, limited to affected compounds (chosen)

`EntityCollection#updateSchema` validates once, after all child mutations, before the schema is exchanged and before
reflected references are refreshed. Session updates, catalog-level cascades and WAL replay all pass through it.

- **Pros:** intermediate states are free to be invalid, and one site covers every route.
- **Cons:** the check has to tell "affected" from "unchanged", including across renames.

### Option D — validate every compound of the finished schema (declined)

- **Rejected because:** a published legacy compound would make every later change of that entity fail, including WAL
  replay of unrelated changes. Revisit only if a migration removes such compounds from existing catalogs first.

## Decision

**Chosen: Option C, plus the builder check.** A compound in the finished schema is validated when any of these holds:

- it is new;
- its definition changed;
- one of its elements is an attribute that is new, renamed into the slot, or of a different type than before.

Renames that carry a compound unchanged map back to the original and do not count. The builder validates only a
declaration that creates the compound or changes its elements, so an unchanged re-declaration of a legacy compound
still passes. A catalog-level type change of a global attribute is checked against each consuming entity's actual
attribute type before the cascade is emitted, so a single such change is refused before any collection takes it.

**WARM_UP batches are not made atomic for this refusal.** In a warming-up catalog, a multi-mutation catalog batch
refused partway through keeps the changes of the collections exchanged before the refusal. The bulk phase has no
transactions, and `documentation/user/en/deep-dive/bulk-vs-incremental-indexing.md` names a refused schema change as a
failure whose recovery is reloading the last published state. The caller always receives the exception. In ALIVE, the
transaction rolls back. The maintainer decided this is correct for WARM_UP, and no follow-up is planned. Warm-up has no
undo that spans entity collections (`2026-08-26-warm-up-per-entity-mutation-atomicity` deliberately built none, and
`2026-09-08-warm-up-invalid-schema-refuses-to-publish` answers a refused schema with reload, not with an undo).
Making this refusal atomic would need exactly that undo, or a preflight that predicts every earlier mutation of the
batch, which grows with every new refusal.

## Key technical details

- `SortableAttributeCompoundSchemaValidator` (evita_api) holds the comparability rule shared by the builder, the
  single-attribute sortable check and the engine check: a primitive, `Comparable`, `Currency` or `Locale`. It is the
  same rule as `SortIndex#assertComparable`.
- `EntityCollection#updateSchema` runs the finished-schema check. The hierarchy root initialisation moved out of the
  mutation loop. It now runs after the compound check, the reflected-reference refresh and the accelerator check,
  directly before the exchange, and keys on the transition between the original and the finished schema. A refusal by
  any of those checks therefore leaves no root nodes in the warm-up global index, which has no transaction to roll
  them back, and `[enable, disable]` initialises nothing. Only the exchange itself (a lost concurrent update) can
  still fail after the initialisation.
- **A legacy compound is re-validated by any change that touches it, and refused while it still contains a
  non-comparable element.** Touching it means a change of its own definition (`hasSameDefinition` compares the
  description, deprecation notice, indexed scopes and elements), a retype of one of its elements, or creating the
  attribute that fills one of its empty slots. Retyping the non-comparable element to a comparable type is accepted,
  and removing the compound always works; those are the two ways out.
- The check ignores the compound's indexed scopes. A compound indexed in no scope has no sort index, so writes into it
  succeeded before this change; it is now refused at definition like any other, and un-indexing a legacy compound is
  refused as a definition change. **Open:** whether to exempt such compounds by gating the check on
  `isIndexedInAnyScope()` (in `checkCompounds`, `checkGlobalTypeChange` and the builder call) is a maintainer
  decision that has not been made yet.
- `GlobalAttributeSchemaMutation#replaceAttributeIfDifferent` holds the cascade precheck.
- The catalog preflight runs the compound check where its inputs are already current
  (`EntityCollection#verifySchemaMutationsApplicable`).
- **Loading a persisted schema never runs these checks.** Kryo rebuilds the DTOs through `_internalBuild`, and startup
  binding exchanges the bound schema directly. WAL replay does run them: replaying a crash-left tail that holds such a
  definition is refused. The maintainer accepted this, because that compound could never hold a value.

## Verification

`SortableCompoundWithNonComparableElementTest` (evita_functional_tests, 53 tests) covers refusal cases and accepted
counterparts:

- builder and raw definitions at entity and reference level;
- attribute creation after the compound;
- retype;
- global type change in warm-up and in ALIVE, including a consumer whose copy diverged from the global definition;
- deferred global attachment;
- rename into a slot;
- the rename-then-retype and retype-then-remove sequences, which are accepted;
- `[enable, disable]` hierarchy in one update;
- a warm-up update that enables hierarchy and is then refused by the accelerator check leaves no root nodes, and a
  later enable initialises them (red before the initialisation moved).

A published legacy compound written through `OfflineCatalogImages` survives a reload, an unrelated change, a reference
rename, a reference renamed and back in one update, a compound rename, a chain of compound renames and an unchanged
builder re-declaration. It can be removed (entity and reference level, builder and raw mutation, after which a write
into its former elements succeeds), and its non-comparable element can be retyped to `Integer`. A rename combined with
a retype to a non-comparable type is still refused.

`SortableAttributeCompoundSchemaValidatorTest` (15 tests, no engine) covers the comparability predicate for every
supported and refused type, and the global type-change precheck: refused, comparable retype, unchanged type and an
attribute outside every compound.

Counterfactuals:

- With the shared rejection disabled, every refusal case fails and every control passes.
- With the rename exemption disabled, the three single-rename legacy cases fail. With the origin not followed through
  a chain, the chained compound rename and the reference renamed back fail.
- With the builder exemption disabled, the two unchanged re-declarations fail.
- With the precheck's unchanged-type guard removed and every compound checked, the two no-op precheck tests fail.
- With every compound of a changed owner treated as affected, the reference-level removal and retype of a legacy
  compound fail (the entity-level ones are covered by the unchanged-reference short-circuit instead).

The neighbouring tests pass: 67 classes, 1,123 tests, 0 failures, 1 skipped. They cover schema builders, schema
mutations and their API converters, compound indexing and ordering, the `api/functional/schema` package, hierarchy
placement, warm-up rollback, `EvitaTest` and `EvitaApiFunctionalTest`.

## Timeline

- **2026-11-21** — found during the work on #1691; issue filed with a reproduction test
- **2026-12-01** — implemented for 2026.3: builder and per-mutation checks first, redesigned to the finished-schema
  check after three review rounds; warm-up batch atomicity for this refusal declined
