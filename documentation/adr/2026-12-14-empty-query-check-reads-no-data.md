---
title: A query proven empty is still checked, but over empty stand-ins only, and its remaining cost against 2026.2 is accepted
date: 2026-12-14
updated: 2026-12-14 11:05
status: accepted
kind: optimization
issues: [2275]
prs: [2285, 2286, 2287]
areas: [evita_engine/core/query, evita_engine/core/query/indexSelection, evita_engine/core/query/filter, evita_engine/core/query/filter/translator/reference, evita_engine/core/query/filter/translator/hierarchy, evita_engine/core/query/filter/translator/facet, evita_engine/core/query/filter/translator/histogram, evita_engine/core/query/filter/translator/entity, evita_engine/core/query/extraResult, evita_engine/core/query/extraResult/translator/reference, evita_engine/core/query/extraResult/translator/hierarchyStatistics, evita_engine/core/query/sort, evita_engine/core/query/algebra/reference, evita_engine/index, evita_engine/index/bitmap, evita_engine/index/hierarchy/predicate, evita_query/api/query/require]
supersedes: []
superseded-by: []
relates: [2026-10-08-scope-faithful-planning-and-facet-summary-parity, 2026-09-15-bidirectional-reference-counterpart-rewrite, 2026-08-19-per-schema-capability-usage-statistics]
---

# A query proven empty is still checked, but over empty stand-ins only, and its remaining cost against 2026.2 is accepted

A query that index selection proves to match nothing is still planned once more over empty indexes, so that it
refuses exactly what the same query refuses over data and records the same requested schema capabilities. Before
this work that check read real data: nested `entityHaving` / `groupHaving` filters were planned, and partly
executed, over the populated target collections. Now the whole check runs in a check mode that reads no data:
nested filters are checked against the target schema over empty stand-in indexes. Planning also derives the
entity body request once per fetch level instead of once per leaf, which every query that fetches entities pays.
The check itself stays, and so does part of its cost: empty listings remain 2.4–5.4× slower than in 2026.2.

## Why

2026.3 checks a query that matches nothing (ADR `2026-10-08-scope-faithful-planning-and-facet-summary-parity`):
a constraint the schema refuses must fail with and without data, and a valid query that matches nothing must
count the same requested capabilities (ADR `2026-08-19-per-schema-capability-usage-statistics`). 2026.2 skipped
planning for such a query, so its refusals depended on data. The check made empty queries of a production
e-commerce catalog (about 495,000 entities, 18 collections) up to 177× slower than 2026.2: a 3-level nested
`referenceHaving` / `entityHaving` filter on an empty collection took 707 µs instead of 4 µs, and an empty product
listing 226 µs instead of 37 µs. In the recorded storefront traffic of that catalog (137,548 queries) 14.2 % of
the queries match nothing.

Before this work, the check was estimated to cost that catalog's production deployment about 3,200 s of query CPU
per week, about 0.8 % of its weekly query time. About 2,200 s came from 1.7 million weekly queries on the empty
collection with the nested filter, and about 1,000 s from the empty product listings, scaled from the replay. Over
the whole replay 2026.3 was still about 22 % faster than 2026.2.

### Previous state

`QueryPlanner#planOverEmptyIndexes` planned filter, ordering and extra results over
`GlobalEntityIndex#createEmptyIndex` per requested scope and threw the plan away. The owner's indexes were empty,
but everything reached through a reference was not:

- index selection translated the nested filter of a reference without a type index with the ordinary visitor, so a
  nested `entityHaving` was planned over the populated target collection, including the counterpart rewrite of a
  bidirectional reference (a second nested plan);
- `HavingTranslatorHelper#translateHavingConstraint` computed the nested formula over real data;
- the extra results checked `referenceContent` filters through a check-only visitor that still collected candidate
  owners in `BidirectionalReferenceRewriter` and unioned the target's global indexes of all scopes in the constructor
  of `ReferencedEntityIndexPrimaryKeyTranslatingFormula`;
- every extra result re-derived the entity body request per leaf (about 250 µs and 590 KiB on a related-products
  query that returns data).

ADR 2026-10-08 described `FilterByVisitor#createConstraintCheckVisitor` as evaluating nothing at any depth. That
held for the visitor, but `planOverEmptyIndexes` did not use it: it used an ordinary `FilterByVisitor` over the
empty owner indexes, and every nested filter reached through a missing-reference stand-in was planned live.

## Options considered

### Option A — keep the check and make it read no data (chosen)

A scoped check mode on `FilterByVisitor`; nested filters checked against the target schema over empty stand-ins;
the counterpart rewrite, superset unions, hierarchy, facet, segment, histogram and reference-ordering translators
given check-mode paths; planning memos suspended during a check; nested checks memoized per query. Plus the
cheaper body-request derivation, which helps queries with data too.

- **Pros:** the guarantees stay exactly as they were, with one source of every refusal (the translators). A query on
  an empty collection with a deep nested filter goes from 718 µs to 117 µs. The body-request reuse makes empty
  listings 20–35 % cheaper and related products with data 20–36 % cheaper (two measurement windows).
- **Cons:** check-mode branches in about 20 translators and the planning context. Empty listings still cost
  2.4–5.4× what they cost in 2026.2 (Verification).

### Option B — skip the check for an empty query (the 2026.2 behaviour) (declined)

- **Pros:** parity with 2026.2 on every empty query.
- **Cons:** refusals and capability counts depend on data again.
- **Rejected because:** that dependence is the defect the check was added to fix; a schema-invalid query would pass
  on an empty catalog and fail once data arrives.

### Option C — a schema-only validator next to the translators (declined)

- **Pros:** a check without any planning machinery.
- **Cons:** refusals and capability counting live in the translators (about 100 of them).
- **Rejected because:** a spike found 73 dispatch entries, 50–55 of them interleaving validation with planning; the
  validator would touch 60–80 files and 1,200–2,500 lines and duplicate every rule, which then drifts from the
  translators. It would save units to tens of µs over Option A. Revisit if the translators get a separate
  validation phase for another reason.

### Option D — cache check verdicts across queries (declined)

Storefront clients send a small number of query shapes with changing values (99 distinct shapes in the recorded
traffic, 24 of them among the empty queries), so a cache keyed by shape would hit 99.9 % of the queries.

- **Pros:** the largest possible saving per hit.
- **Cons:** a sound key must carry almost the whole typed query: every identifier, scope, locale, currency, price
  list, type and every argument whose value changes validation. Four reads in the check depend on stored data (the
  global-unique lookup, the trigram lookup, the histogram refusal path, a price histogram over fewer scopes) and
  need a veto. A trace showed a replayed verdict counting a capability that the uncached check leaves at 0 when a
  schema commit lands between index selection and the lookup.
- **Rejected because:** the correctness of the cache depends on every future data-dependent read in a translator
  getting a veto. It is too fragile for the gain. Revisit if the check's cost becomes the dominant part of real
  workloads and a narrower key (one variable primary key) is shown to keep the capability counts exact.

## Decision

**Chosen: Option A.** It keeps the guarantees with one source of every refusal and removes the reads of real data,
which were most of the cost. The remaining gap to 2026.2 on empty listings (40–170 µs per query) is the
price of the guarantees and is accepted. Option C or D would have to remove most of that gap with no second source of
refusals to win.

### The guarantee, as decided

- **A query that breaks a schema rule is refused with and without data.** That includes a part of a query next to
  a disjunct that returns data: `or(referenceHaving("target", entityHaving(scope(ARCHIVED), inScope(ARCHIVED,
  hierarchyWithinRoot("tree")))), entityPrimaryKeyInSet(1))`, where the target's `tree` reference is not indexed in
  ARCHIVED, returned entity 1 while the target held no archived rows (or the owner referenced no target) and refused
  once archived rows existed. It is now refused in both cases, as the upgrade note of #1695 already promises for
  2026.3: a constraint the schema refuses fails the query whether or not the requested scope holds data.
- **Which refusal comes first, when a query breaks several rules, is not guaranteed.** Over data it follows index
  selection and the counterpart rewrite, whose cost gate reads cardinalities, so the order itself depends on the data;
  a check over empty stand-ins cannot reproduce it in general. Matching it exactly was tried (a pre-walk of hierarchy
  prerequisites, then index selection in check mode) and every step moved the divergence elsewhere.

### Rejected inside Option A

| Option | Rejected because | Revisit if |
|---|---|---|
| A validation-only check that skips building the discarded formulas | after the body-request reuse only about 5 µs of a 168 µs check is pure discard | a profile shows formula construction dominating the check |
| A cheaper `EvitaRequest` derivation | +208/−66 lines with no measurable gain | the derivation shows up again in a profile |
| Index selection for nested checks only when the nested filter holds a hierarchy or reference constraint | not measured; it saves at most the 30–40 µs the selection costs the deep nested filter, and its condition would have to name every constraint whose refusal only index selection raises | those 30–40 µs matter in a profile of real traffic |

## Key technical details

- `FilterByVisitor#isConstraintCheckOnly` combines the constructor flag with a nesting depth; the temporary check
  mode restores the depth in `finally`. `QueryPlanner#planOverEmptyIndexes` shares one check-only visitor across
  filter, ordering and extra results.
- `HavingTranslatorHelper#checkNestedFilter` checks a nested filter against the target schema over empty stand-ins.
  Before filter translation it runs index selection in check mode (`QueryPlanner#checkNestedQueryIndexSelection`,
  `IndexSelectionVisitor` with `constraintCheckOnly`), so the hierarchy and reference candidates of a nested filter
  are validated the way index selection visits them. Explicit multi-scope nested plans and their checks follow
  `EntityScope#getScopesInRequestedOrder`.
- `QueryPlanningContext#runInConstraintCheckMode` suspends the planning memos at the logical-query root; a check must
  never fill or read a memo that a data plan later uses. `checkNestedFilterOnce` memoizes successful nested checks
  per query; the key carries target collection, `FilterBy`, checked scopes, requested scopes, locale and whether
  index selection ran.
- A refusal driven by a target's stored state rather than its schema (a stale partition row that needs a reindex, a
  histogram group selector matching no group) is not raised by the check of an empty owner. That is by decision.
- `ExtraResultPlanningVisitor` derives the body request (the combined `EntityFetch` / `EntityGroupFetch` content
  requirements) once per fetch level and reuses it for every leaf of that level; the reuse never crosses a fetch
  level, a scope change, or entity versus group fetch.
- `ReferenceContent#isCombinableWith` compares names and keys without building name sets.
  `EntityContentRequire#isCombinableWith` implementations compare without side effects and never modify the arrays
  they read (contract in its JavaDoc).
- Partition resolution of a referenced type reads the key arrays in place (`ReferencePartitions`,
  `ReferenceTypeCardinalityIndex`) instead of copying them.

## Verification

The functional suites pin the guarantees: `EmptyQueryConstraintCheckFunctionalTest`,
`EmptyQueryReferenceValidationFunctionalTest`, `EmptyQueryNestedHierarchyFunctionalTest`,
`EmptyQueryFacetLocaleFunctionalTest` and `NestedConstraintCheckFunctionalTest` compare the refusal (class and full
message) of queries with one schema error and the requested capabilities of an empty and a populated owner, and use
telemetry to require that the empty owner opens no nested data plan. A parity matrix of 27 cases over dev, Stage 1
before its cleanup and Stage 1 as merged (`ParityMatrixProbeTest`, kept out of the tree) showed the remaining
differences to dev: the first of several refusals (two cases), one hierarchy telemetry count, and the refusal of an
invalid query in an empty scope described above. `BodyRequestPlanningFunctionalTest`, `ExtraResultPlanningVisitorTest` and
`ReferenceContentTest` (a 441-pair matrix against the set-based comparison) pin the body-request reuse.
`TargetPartitionResolutionTest` pins partition resolution. `EmptyQueryPlanningBenchmark` (JMH, synthetic fixture)
pins the cost of planning an empty query.

Measured on the production e-commerce catalog above with recorded storefront queries: 40 recorded queries per group,
a 15 s time-based warm-up per group, 30 repetitions per query, median of the per-query medians, 3 interleaved rounds
with one JVM per arm and round, CPU at most 15 % busy before every JVM. µs per query; all arms share one base
commit, harness and catalog copy except the 2026.2.22 column, which comes from an earlier window of the same
protocol.

| Query group | 2026.2.22 | before | Option A, body request only | Option A |
|---|---|---|---|---|
| empty collection, 3-level nested filter | 4 | 723 | 713 | 117 |
| product listing, empty | 38 | 232 | 185 | 206 |
| bestseller listing | 16 | 106 | 69 | 76 |
| category subcategories | 31 | 63 | 75 | 73 |
| related products, empty | 23 | 126 | 84 | 93 |
| related products with data | 1165 | 1618 | 1035 | 1138 |
| product detail (`findPage`) | 33 | 36 | 39 | 35 |

A 6-round rerun of the last two pairs gave bestseller 65 vs 74 µs (rounds 65–74 vs 74–75) and related products
with data 1078 vs 1139 µs (rounds 1015–1216 vs 1024–1262). The bestseller difference is the hierarchy node predicate
built in check mode (`AbstractHierarchyTranslator#createAndStoreHavingPredicate`, +6.7 µs and +27 KiB per query).
For related products with data, profiles show planning 25 µs and 203 KiB per query cheaper with the check mode;
execution (about 4.4 ms of the loop mean) dominates the spread of that group.

Where an empty listing's remaining time goes: switching the check off saves 222 µs on the empty product listing, of
which 167 µs is in the check's own stack and 54 µs is slower index selection and facet preflight while the check
runs. An in-process A/B saved the same as separate JVMs, so the 54 µs is a per-query effect (most likely cache
eviction by the check's 370 KiB of allocation), not JIT state.

`EmptyQueryPlanningBenchmark` runs the same three-level nested filter over a synthetic catalog: 1,000 or 100,000
referenced entities with two values each, an empty owner collection, and 200 populated owners whose filter matches
either nothing or four owners. JMH, average time, one fork, 3 × 2 s warm-up, 5 × 2 s measurement, `-prof gc`,
3 interleaved rounds, CPU at most 6 % busy before every fork. The table gives the median over rounds, without entity
fetch. Both arms include #2286. The times come from that run, which preceded the list sizing described below. The
allocations come from a later run of the final code. Allocation per query does not depend on machine load, and it was
identical in every round. Another test run shared the machine during the later run, so its times are not quoted.

| Owner collection | referenced entities | before (time, allocation per query) | after (time, allocation per query) |
|---|---|---|---|
| empty | 1,000 | 1,029 µs, 3.6 MB | 30 µs, 0.14 MB |
| empty | 100,000 | 348 ms, 252 MB | 34 µs, 0.14 MB |
| populated, nothing matches | 1,000 | 1,044 µs, 3.63 MB | 1,025 µs, 3.73 MB |
| populated, nothing matches | 100,000 | 347 ms, 252.2 MB | 336 ms, 252.0 MB |
| populated, four owners match | 1,000 | 1,047 µs, 3.66 MB | 1,010 µs, 3.65 MB |
| populated, four owners match | 100,000 | 343 ms, 252.2 MB | 334 ms, 251.9 MB |

With a filtered `referenceContent` fetch, the picture is the same: an empty owner collection takes 51–55 µs instead of
1.06 ms and 345 ms. For the empty collection, the check is the whole query, and its cost no longer depends on the
size of the referenced collection. When a populated collection matches nothing, the check adds about 0.1 MB per
query regardless of data size. When owners match, the check does not run. In the first run, the data path allocated
1.5 MB more per query at 100,000 referenced entities, at the same speed: deferring the nested result had left the
owner-contribution list in `HavingTranslatorHelper#matchingTargetOwnersFormula` to grow from its default capacity.
Sized once the nested result is known, this path now allocates 0.25 MB per query less than before.

## Consequences & open follow-ups

- Every new translator needs a check-mode path that reads no data and writes no state into the planning context. A
  translator that looks up a real index under `isConstraintCheckOnly()` brings the cost back silently, and only the
  read-counting and telemetry assertions in the functional suites catch it. Plans over data enter the mode too, for
  the parts of a query whose formula they throw away, so state that a check leaves behind gives the plan that follows
  a wrong result. `QueryPlanningContext#runInConstraintCheckMode` and the project rule
  `.claude/rules/query-check-mode.md` list what a translator owes the mode.
- Nested index selection in check mode costs the deep nested filter 30–40 µs; limiting it to nested filters with a
  hierarchy or reference constraint is the cheapest remaining improvement, not yet measured.
- Tests compare the refusal of queries that break one schema rule. A test that compares the first of several
  refusals between an empty and a populated owner tests an order this record does not guarantee.
- A query that breaks a schema rule only in a scope without data, next to a disjunct that returns data, returned
  that data before this work and now fails. The upgrade note of #1695 already describes this for 2026.3, so this
  work adds none.

## Related work

- `2026-10-08-scope-faithful-planning-and-facet-summary-parity` added the check this record makes cheap.
- `2026-08-19-per-schema-capability-usage-statistics` defines the capability counts the check must reproduce.
- `2026-09-15-bidirectional-reference-counterpart-rewrite`: the rewrite is skipped in check mode.
- #2273 (PR #2280) and #2274 (PR #2283) were found on the way: a nested `entityHaving` looked up the target's
  indexes in the enclosing scopes instead of its own, and a counterpart rewrite that found no candidates skipped the
  check of its nested filter.

## Timeline

- **2026-12-11** — slowdown measured and attributed (#2275); #2273 and #2274 fixed; cache of check verdicts
  rejected.
- **2026-12-12** — #2285 merged; body-request reuse and the check mode finished; remaining cost accepted; the
  benchmark found and confirmed the fix of a data-path allocation regression.
- **2026-12-14** — #2286 merged; the purpose of the check mode and the obligations of a translator documented in the
  planner JavaDoc and a project rule; #2287 merged.
