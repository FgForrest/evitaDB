---
paths:
  - "**/io/evitadb/core/query/**/*.java"
  - "**/io/evitadb/index/hierarchy/predicate/**/*.java"
---

# Constraint check mode

When index selection proves that a query matches nothing, the query gets an empty plan. `QueryPlanner` still
translates its constraints once more and then throws that plan away (`QueryPlanner#planOverEmptyIndexes`). This
check has two jobs:

- a schema-invalid query fails with and without data;
- a query that matches nothing requests the same schema capabilities as one that matches.

The check runs in **constraint check mode** (`QueryPlanningContext#runInConstraintCheckMode`), which reads no data.
That is why the mode exists. The check runs for every query proven empty. Through the ordinary data paths it cost as
much as planning the query over the data, and both time and allocation grew with the data. On a synthetic catalog
with 100,000 referenced entities, an empty query took 348 ms and allocated 252 MB. In check mode it takes about 34 µs
and allocates 0.14 MB, whatever the data size. The details are in
`documentation/adr/2026-12-14-empty-query-check-reads-no-data.md`.

**Other checks use the mode too.** They cover the parts of a query whose formula is thrown away, mostly inside a
plan that goes on over data:

- the nested filter of a reference in a scope without its type index;
- the entity filter of a bidirectional reference whose counterpart rewrite found no candidate owner;
- the row filter of fetched references;
- the declared facet group filters of an owner with no entity;
- the index selection of a nested filter.

These checks share the planning context with the plan over data that follows. A check is therefore not isolated
from the query result.

## What goes wrong when a translator ignores the mode

- **It reads data.** No result changes. Checks become slow and memory-hungry again, growing with the catalog. Only
  the tests that count reads and the benchmark catch it.
- **It leaves state in the context**, such as a memo, recorded hierarchy roots or facet relations. This gives a
  **wrong result**, because the plan over data that follows reads the check's answer. A test covers one shape only:
  `EmptyQueryConstraintCheckFunctionalTest` "A checked reference filter leaves the real translation of the same
  filter intact". It checks a nested filter in one scope, then plans the same filter over data in another.
- **It raises a refusal that depends on data, or skips a schema refusal.** The query fails or passes depending on the
  data again. The refusal tests with and without rows, listed below, catch it.

## What every translator owes the mode

The mode is active while `isConstraintCheckOnly()` is true. Check it on `QueryPlanningContext`, or on
`FilterByVisitor`, which also counts its nested temporary checks. A translator then:

- raises the **same schema refusals** and registers the **same requested capabilities** as it does over data. The
  translator raises the refusal in both modes; no separate validator does;
- **reads no index that holds data**. The indexes in its processing scope are already stand-ins. A read that goes
  beyond them needs a stand-in or must be skipped: another collection, `getIndex*` on the context, the partition
  registry, a hierarchy tree, or a formula computed during planning;
- **still resolves the target collection**, so an unknown collection is refused in both modes;
- **leaves no state that a later plan over data reads**. During a check the context suspends the memos keyed by
  indexes: `analyse`, `computeOnlyOnce`, `computeOncePerConstraint` and `computeOncePerKey`. Other state is not
  suspended, so a check must not write it at all. That covers the hierarchy roots recorded for the query, and the
  facet relations memoized by `getFacetRelationType` / `isFacetGroupRelationType`, which fail with an internal error
  when asked to resolve a relation in check mode;
- **checks a nested entity or group filter through `QueryPlanningContext#checkNestedFilterOnce`**, reached via
  `HavingTranslatorHelper`. That memo is kept on purpose. It is keyed by the filter and its scopes, not by indexes,
  so a nested filter repeated in a query is checked once;
- **reads data only through `QueryPlanningContext#resolveDataForConstraintRefusal`**, and only after the check has
  decided to refuse and the refusal has to name a value that only the data holds.

The check does not raise a refusal that depends on stored data rather than on the schema, such as a stale partition
row that awaits a reindex. The guarantee is that a schema-invalid query fails with and without data. When a query
breaks several rules, which refusal comes first is not guaranteed.

`QueryPlanningContext#runInConstraintCheckMode` states this contract in full. The class docs of `QueryPlanner`,
`FilterByVisitor`, `OrderByVisitor` and `IndexSelectionVisitor` link to it.

## Adding or changing a translator

- A translator that reads only the indexes of its processing scope needs no check-mode branch for its reads. Look
  for reads that go beyond that scope, as listed above. Each one needs a check-mode path that translates over a
  stand-in or skips the read.
- A translator that records anything on the context or the visitor needs a check-mode branch even if it reads
  nothing. Either it skips the write, or the write must be one the context suspends.
- Put an early return in check mode **after** the translation that raises the refusals, never before it.
  `IndexSelectionVisitor#addReferenceIndexOption` is the model: it translates the reference body, then returns before
  any candidate is registered or resolved.

## Checking

```shell
rg -n "isConstraintCheckOnly|runInConstraintCheckMode|resolveDataForConstraintRefusal|checkNestedFilterOnce" \
  evita_engine/src/main/java
```

- `EmptyQueryConstraintCheckFunctionalTest` guards the clauses that exist today:
  - *Nested planning and execution* reads the query telemetry and asserts that the check plans and executes no
    nested query over data.
  - *Tree and partition reads* counts the target-tree and partition lookups of six clauses: hierarchy filter,
    hierarchy statistics, hierarchy content, traversal order, pick-first order and summary order. It expects none
    during the check, and at least one in the populated control.
  - The state-leak test named in the list above.
  - **A new translator path that reads beyond its processing scope is not covered on its own.** Add its clause to
    these cases.
- `EmptyQueryReferenceValidationFunctionalTest`, `EmptyQueryFacetLocaleFunctionalTest` and
  `EmptyQueryNestedHierarchyFunctionalTest` assert the same refusal with and without rows.
- `EmptyQueryPlanningBenchmark` (JMH, `evita_performance_tests`) measures the check alone in the `EMPTY_COLLECTION`
  cells. Their time and allocation must stay flat across `referencedSize`.
