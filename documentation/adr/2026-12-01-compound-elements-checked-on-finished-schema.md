---
title: Compound elements must be comparable, checked once on the finished entity schema where a change touches them
date: 2026-12-01
updated: 2026-12-03 09:04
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

The schema accepted a sortable attribute compound with an element of type `Predecessor` or
`ReferencedEntityPredecessor`. Neither is `Comparable`, so the compound's sort index cannot
order them, and every write that gave the compound a value failed in `SortIndex#assertComparable`. That included a
write that set only the compound's other, comparable element. Such a compound is now refused when it is defined. The
schema builder refuses it, and the engine refuses it once more on the finished entity schema, after all child
mutations of one entity schema update have been applied and before the schema is exchanged. The engine check covers
only the compounds the update actually affects.

`Expression` belongs to the query expression language. It was never intended as an attribute type, but schema
definitions previously accepted it by consulting the query data-type set. Attribute definitions now refuse
`Expression` and `Expression[]`.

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

A local compound rename on a reflected reference looks up its origin among the original declarations on that
reference. A new local compound therefore cannot take the rename exemption of a matching inherited compound.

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
  mutation loop. It now runs after the compound check, the reflected-reference refresh and the accelerator warning,
  directly before the exchange, and keys on the transition between the original and the finished schema. A refusal by
  any of those steps therefore leaves no root nodes in the warm-up global index, which has no transaction to roll
  them back, and `[enable, disable]` initialises nothing. Only the exchange itself can still fail after the
  initialisation: a lost concurrent update, or a normalization step that no installed provider supplies.
- **A legacy compound is re-validated by any change that touches it, and refused while it still contains a
  non-comparable element.** Touching it means a change of its own definition (`hasSameDefinition` compares the
  description, deprecation notice, indexed scopes and elements), a retype of one of its elements, or creating the
  attribute that fills one of its empty slots. Retyping the non-comparable element to a comparable type is accepted,
  and removing the compound always works; those are the two ways out.
- The maintainer kept the same check for every compound. A compound exists to make several attributes sortable,
  so one indexed in no scope serves no purpose. The ordinary definition checks apply, and a refusal when
  committing the schema change is acceptable. Un-indexing a legacy compound counts as a definition change.
- `GlobalAttributeSchemaMutation#replaceAttributeIfDifferent` holds the cascade precheck.
- The catalog preflight runs the compound check where its inputs are already current
  (`EntityCollection#verifySchemaMutationsApplicable`).
- `EvitaDataTypes#isSupportedAttributeType` is used by attribute creation and retyping mutations and by the
  annotation analyzer. Entity, reference and global attribute builders use the creation mutations. Implicit
  attribute creation under `EvolutionMode.ADDING_ATTRIBUTES` uses the entity builder on the first write.
- Kryo reconstructs persisted schema DTOs through `_internalBuild`, and startup binding exchanges the bound
  schema directly. The already published definitions survive loading, and opening a builder for a stored
  `Expression` attribute still works. WAL replay processes schema mutations. It refuses attribute definitions
  of type `Expression` when the WAL deserializers reconstruct the creation or type-change mutations, and refuses
  invalid compound definitions through the finished-schema check.

## Verification

`SortableCompoundWithNonComparableElementTest` (evita_functional_tests, 49 tests) covers refusal cases and accepted
counterparts:

- builder and raw definitions at entity and reference level;
- attribute creation after the compound;
- retype;
- global type change in warm-up and in ALIVE, including a consumer whose copy diverged from the global definition;
- deferred global attachment;
- rename into a slot;
- a local compound renamed after replacing a matching inherited legacy compound (refused), and a reflected
  reference renaming its own declared legacy compound (accepted);
- the rename-then-retype and retype-then-remove sequences, which are accepted;
- `[enable, disable]` hierarchy in one update;
- a warm-up update that enables hierarchy and is then refused by the compound check leaves no root nodes, and a
  later enable initialises them (red before the initialisation moved).

A published legacy compound written through `OfflineCatalogImages` survives a reload, an unrelated change, a reference
rename, a reference renamed and back in one update, a compound rename, a chain of compound renames and an unchanged
builder re-declaration. It can be removed (entity and reference level, builder and raw mutation, after which a write
into its former elements succeeds and returns both stored values), and its non-comparable element can be retyped
to `Integer`. A rename combined with a retype to a non-comparable type is still refused.

`SortableAttributeCompoundSchemaValidatorTest` (14 tests, no engine) covers the comparability predicate, including
both predecessor types, and the global type-change precheck for refused and comparable retypes, unchanged types,
and attributes outside every compound.

`ExpressionAttributeTypeTest` covers the entity builder, raw entity and reference creation, raw global creation,
retyping, arrays, implicit evolution and annotated entity and reference models. The eight original cases failed
before the new guard and passed with it; the annotated reference case was added later and also fails once both
the analyzer check and the creation mutation check are disabled. `EvitaDataTypesTest` checks
`isSupportedAttributeType` directly. `IndexingExpressionInputLoadTest#shouldLoadCatalogWithStoredExpressionAttribute`
reopened a published catalog in ALIVE and opened a builder for the stored attribute. The load class passed all 13
cases.

Counterfactuals:

- Disabling the attribute type guard made all eight refusal tests fail again.
- Resolving the reflected local rename against effective compounds made its regression test fail again, and
  making the declared-origin lookup return nothing made the accepted declared rename fail.
- Disabling the shared compound refusal made all 24 refusal cases fail and left all 38 controls passing.
- Disabling the rename exemption broke all three single-rename legacy cases.
- Following only the last rename broke both chain cases, the chained compound rename and the reference renamed
  back to its original name.
- Removing the builder exemption broke both unchanged re-declarations. Checking all consumer compounds in the
  global precheck without the unchanged-type guard broke both no-op precheck cases.
- Treating every compound of a changed owner as affected broke both reference-level removals and the reference
  retype. The three entity-level counterparts passed.

The final JDK 21 run reported 1,450 tests across 72 classes, with zero failures, zero errors and one existing
skip. It combined the neighbouring selection with the attribute creation mutation, model analyzer and data-type
tests. The neighbouring selection covers schema builders, schema mutations and API converters, compound indexing and
ordering, the `api/functional/schema` package, hierarchy placement, warm-up rollback, `EvitaTest` and
`EvitaApiFunctionalTest`. Counts came from Surefire XML written after the run started.

## Consequences & open follow-ups

- **Known gap, deliberately left unguarded: an `Expression` attribute that is already stored can still reach a new
  place without the attribute type check.** `UseGlobalAttributeSchemaMutation` copies a stored global attribute into
  a collection that attaches it for the first time, and a new reflected reference with `withAttributesInherited(...)`
  takes over a stored reference attribute through schema binding. Both need a catalog that already defines an
  `Expression` attribute. The maintainer confirmed that none does: the type was never meant for attributes, and
  gRPC could never even return such a schema (`EvitaDataTypesConverter` has no mapping for it). Guarding the
  reflected route would put a type check into schema binding, which also runs at startup over published schemas, so
  the guard would cost a startup risk to cover a case that does not occur. Revisit only if such a catalog turns up.
- **Known gap, open (#2143): a raw compound declaration on a bound reflected reference over an inherited element is
  not checked.** A `CreateSortableAttributeCompoundSchemaMutation` that declares a compound on a reflected reference
  over an attribute the reflection inherits (for example a `ReferencedEntityPredecessor`) is accepted: the reference
  mutation rebuilds the reflection without its inherited attributes, so the finished-schema check cannot find the
  element and skips it, and the reflected-reference refresh restores the attribute only afterwards. The schema
  builder refuses the same declaration, so the gap affects raw mutations - the gRPC, GraphQL and REST schema APIs and
  WAL replay. Found after this record was accepted; the fix belongs to the finished-schema check (validate against a
  binding of the reflection that is never exchanged), not to a new per-mutation check.

## Timeline

- **2026-11-21** — found during the work on #1691; issue filed with a reproduction test
- **2026-12-01** — implemented for 2026.3: builder and per-mutation checks first, redesigned to the finished-schema
  check after three review rounds; warm-up batch atomicity for this refusal declined
