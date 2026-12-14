---
paths:
  - "**/io/evitadb/core/query/**/*.java"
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
`documentation/adr/2026-12-12-empty-query-check-reads-no-data.md`.

**Nothing fails when a translator ignores the mode.** The answer stays right, because the plan is thrown away. The
only symptom is that empty queries become slow and memory-hungry on large catalogs again. Only a test that counts
the reads catches it.

## What every translator owes the mode

The mode is active while `isConstraintCheckOnly()` is true, on `QueryPlanningContext`, or on `FilterByVisitor`,
which also counts its nested temporary checks. A translator then:

- raises the **same schema refusals** and registers the **same requested capabilities** as it does over data. The
  translator raises the refusal in both modes; no separate validator does;
- **reads no index that holds data**. It translates over an empty stand-in instead (`GlobalEntityIndex#createEmptyIndex`
  or an empty type index), computes nothing over data, resolves no reference partition and reads no target tree;
- **still resolves the target collection**, so an unknown collection is refused in both modes;
- **neither reads nor writes a planning memo**. The memos are keyed by indexes that hold data, so the context
  suspends them during a check;
- **reads data only through `QueryPlanningContext#resolveDataForConstraintRefusal`**, and only after the check has
  decided to refuse and the refusal has to name a value that only the data holds.

The check does not raise a refusal that depends on stored data rather than on the schema, such as a stale partition
row that awaits a reindex. The guarantee is that a schema-invalid query fails with and without data. When a query
breaks several rules, which refusal comes first is not guaranteed.

`QueryPlanningContext#runInConstraintCheckMode` states this contract in full. The class docs of `QueryPlanner`,
`FilterByVisitor`, `OrderByVisitor` and `IndexSelectionVisitor` link to it.

## Adding or changing a translator

- Find every read of data: index lookups, partition resolution, `compute()` on a formula built from data, hierarchy
  traversal. Each one needs a check-mode path that translates over a stand-in or skips the read.
- Put an early return in check mode **after** the translation that raises the refusals, never before it.
  `IndexSelectionVisitor#addReferenceIndexOption` is the model: it translates the reference body, then returns before
  any candidate is registered or resolved.

## Checking

```shell
rg -n "isConstraintCheckOnly|runInConstraintCheckMode|resolveDataForConstraintRefusal" \
  evita_engine/src/main/java/io/evitadb/core/query
```

- `EmptyQueryConstraintCheckFunctionalTest` guards the clauses that exist today:
  - *Nested planning and execution* reads the query telemetry and asserts that the check plans and executes no
    nested query over data.
  - *Tree and partition reads* counts the target-tree and partition lookups of six clauses: hierarchy filter,
    hierarchy statistics, hierarchy content, traversal order, pick-first order and summary order. It expects none
    during the check, and at least one in the populated control.
  - **A new translator path is not covered on its own.** Add its clause to these cases.
- `EmptyQueryReferenceValidationFunctionalTest`, `EmptyQueryFacetLocaleFunctionalTest` and
  `EmptyQueryNestedHierarchyFunctionalTest` assert the same refusal with and without rows.
- `EmptyQueryPlanningBenchmark` (JMH, `evita_performance_tests`) measures the check alone in the `EMPTY_COLLECTION`
  cells. Their time and allocation must stay flat across `referencedSize`.
