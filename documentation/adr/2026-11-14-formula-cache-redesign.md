---
title: Reuse formula results by declared value identity, inject complete tuples at execution, and disable the owning cache on a verified mismatch
date: 2026-11-14
updated: 2026-12-17 12:10
status: accepted
kind: refactor
issues: [37]
prs: [1963]
areas: [evita_engine/src/main/java/io/evitadb/core/cache, evita_engine/src/main/java/io/evitadb/core/query, evita_engine/src/main/java/io/evitadb/index/hierarchy, evita_engine/src/main/java/io/evitadb/core/metric/event/cache, evita_api/src/main/java/io/evitadb/api/configuration, evita_external_api/evita_external_api_observability/src/main/java/io/evitadb/externalApi/observability/metric]
supersedes: []
superseded-by: []
relates: [
  2026-08-28-index-lifetime-formula-memoization,
  2026-08-04-query-telemetry-actionable-profile,
  2026-08-24-price-histogram-per-accessor-granularity,
  2026-09-15-non-collapsible-formula-marker,
  2026-09-18-range-index-counting-kernel,
  2026-10-08-scope-faithful-planning-and-facet-summary-parity,
  2026-10-20-single-owner-partitions-as-registry-rows,
  2026-10-20-structure-guards-yield-to-javadoc-and-runtime-failures,
  2026-09-23-internal-member-annotation,
  2026-05-06-reference-histogram-statistics,
  2026-11-13-graphql-parsed-document-cache,
  2026-12-08-price-sorting-by-admitting-filter-arm,
  2026-12-14-empty-query-check-reads-no-data,
  2026-08-24-fulltext-search-lucene-vs-inhouse,
]
---

# Formula results are reused by declared identity and verified at execution

Formula deduplication and cross-query result caching use complete declared identities with value equality. The
legacy structural-hash and transactional-id-hash APIs, anteroom/eden cache, entity cache, flattened payloads and
their serializers are removed. One weighted concurrent cache per engine retains eligible bitmap, price and
histogram tuples. Hits fill existing nodes at execution. A sampled mismatch fails the detecting query and disables
that engine's cache. A separate plan detector compares a preferred execution with a freshly planned, key-free
baseline. Periodic statistics and per-detection mismatch events expose the cache's behavior.

## Why

A hash collision was treated as computational equality in both deduplication and caching. This could change answers
even with caching disabled. Primary-key range bounds folded to the same value; merged facet terms omitted plain
bitmap content; hierarchy filtering and descendant filtering could share an identity; requested attribute ranges
could be exchanged while histograms still read the surviving formula's predicate. Price mode and other side-output
inputs needed identity too: equal record sets alone do not make two formulas substitutable.

The durable constraint is that a reused computation must agree in every output a later consumer observes, without
retaining a session, catalog generation or execution context. Versioned committed operands provide freshness, but
that guarantee does not apply to warm-up writes or an ambient transaction. Prefetch runs have a different available
entity universe, and the execution mode is not known during eager planning evaluation.

### Previous state

The cache accumulated candidates in an anteroom and promoted them to eden using frequency and cost-to-performance
rules. Formula and transactional-id hashes decided reuse; cached subtrees were represented by flattened payload
formulas. Entity bodies participated in the same caching machinery. Deduplication also trusted the pair of hash
values. Formula construction eagerly maintained legacy hash and transactional-id arrays, even for computations
that would never reach the cache. Marker interfaces protected structure that substitution could hide.

## Options considered

| Option | Benefit | Decision and concrete reason |
|---|---|---|
| Declared records, detached keys and real equality | Makes semantic inputs reviewable; collisions cannot alone equate computations | **Chosen.** Hashes select buckets and reject unequal candidates; record and ordered-child equality decides reuse. |
| Keep the anteroom/eden cache and repair individual hash folds | Smaller local fixes and existing promotion machinery | **Rejected because** equal hash values still have no equality witness, and every omitted side output can change a surviving node's behavior. Repairing one fold cannot establish substitutability. |
| Mix migrated keys with a legacy-identity adapter | Incremental consumer migration | **Rejected because** a legacy holder can fold a migrated side child's hash back into the unsafe long-only identity. Build keys alongside the old path, switch consumers together, then delete that path. |
| Keep a live constraint object as an alternative's identity | Avoids formatting and copying | **Rejected because** its argument array can be mutated. Attribute alternatives capture immutable, type-faithful argument snapshots, including range precision and implicit query moment; unsupported forms are opaque. |
| Use input-object reference identity for arbitrary functions | Could merge holders using the same function object | **Rejected because** functions can carry mutable cursors. Opaque identities bind to the holder instance; a newly allocated clone remains distinct. Restartable price predicates also give clones fresh cursors. |
| Persistent one-slot equal-key memo | Cheap repeated comparisons | **Rejected because** an asymmetric side DAG still required 2,097,151 comparisons for 63 nodes in the design probe; persistent links also retain other key graphs and introduce races. A comparison-scoped pair memo bounds repeated work and releases references on exit. |
| Treat all conjunction/disjunction children as commutative | More deduplication hits | **Rejected because** price outputs concatenate in child order and first-wins readers observe it. Formula children stay ordered; only proven commutative raw operand families canonicalize, retaining multiplicity. |
| Replace a subtree with a cached payload leaf at planning | Could avoid descending into a hit subtree | **Rejected because** it hides structure read by later consumers, needs several replacement shapes, and makes a result available before prefetch mode is known. Inject complete tuples into existing nodes at compute instead. |
| Cache per catalog or collection | Natural lifecycle ownership | **Rejected because** catalog instances change per version, rename/replace/recreate need hooks, nested queries cross collections and separate budgets fragment memory. Producer identities already distinguish data sources. |
| Estimated-cost admission plus the concurrent cache's frequency policy | Floor is known before lookup; no second candidate store | **Chosen.** The anteroom/usage threshold duplicates frequency filtering. Observed time is unavailable before a miss; the removed cost-to-performance chain can compute children merely to price admission. A doorkeeper needs evidence of admission churn before adding it. |
| Read the transaction thread-local at every node | Directly checks every access | **Rejected because** planning and execution stay in one proxied call on one thread. Root and execution-context checks cover that lifetime without a thread-local read per bound node. |
| Serve eager planning computations, then clear injected memos if prefetch wins | Plan-time reuse | **Rejected because** every computed ancestor and other planning reference would also need clearing. Planning evaluation and prefetch bypass lookup and admission until their equivalence is specified and tested. |
| Compare prices only by amount or existing record equality | Fewer differences from ties | **Rejected because** equal amounts or internal IDs can conceal different physical records, SUM components and discount behavior. Full tuples and observable order are checked. The separate deterministic price tie fix is related work, not a weaker comparison rule. |
| Disable every cache in the JVM after a mismatch | Wider containment | **Rejected because** cache ownership and configured state are per engine. A global switch would disable unrelated embedded engines; the owning instance alone is disabled for its lifetime. |
| Automatically replan and retry after a mismatch | Hides the detecting error from the caller | **Rejected because** plan construction may already record capabilities and index activity, and ordinary execution has traffic-recording effects. Retrying can duplicate accounting and risks continuing with injected memos. Fail the detecting query; an explicit repeat bypasses the disabled cache. |
| Run cache maintenance on the engine's service executor | Keeps maintenance work off query threads | **Rejected because** the cache amortizes maintenance in small batches, and a starved low-priority service pool would let the write buffer fill until the work lands on the caller anyway; the calling thread also keeps tests deterministic. The starvation concern was not verified by a run. Revisit if a replay shows maintenance time on query threads. |
| Reclaim idle entries with the cache library's JVM-wide system scheduler | No engine timer to arm | **Rejected because** it adds a JVM-wide thread the engine does not otherwise use and gives the same best-effort promise. One periodic task on the engine scheduler calls the cache's cleanup instead; a starved pool or expiry `0` gives no wall-clock bound. |
| Purge on each commit; maintain a reverse invalidation index | Reclaims dead entries immediately | **Rejected because** a purge discards unaffected operands' entries and adds cache work to the write path; a reverse index adds shared bookkeeping on every store. Expiry and weighted eviction reclaim unused entries. Revisit with measured dead retained weight. |
| Allow-list source/bytecode guards | Fails on unapproved structural sites | **Rejected because** harmless refactors break the list and an added list entry can clear a failure without proving behavior. Keep abstract identity contracts, runtime class-id checks, field-driven contract fixtures and counterfactual behavioral tests. |
| Deprecate obsolete cache options for one release | Preserves builder source compatibility temporarily | **Rejected because** the owner chose one configuration break instead of accepted-but-ignored options followed by another removal. The three anteroom options are removed; strict YAML rejects them and non-strict YAML warns and ignores them. |

- **Replace oversized keys with a 128-bit digest.** **Rejected because** a finite hash would decide equality
  for distinct inputs that collide. Revisit compact keys at factories that can supply an exact, proven-fresh selector.
- **Reuse a planned tree or its selected-index recipe.** **Rejected because** literals and nested results select
  indexes and fold branches, retained trees keep query state, and hits skip planning accounting. Full-value and
  catalog-generation keys limit reuse. Measure cheaper translation and pure validation or schema resolution first.
- **Gate verification on predicted body use.** **Rejected because** it skipped required-order fallbacks above
  the body cap and mistook segment content registration for body sorting. Keeping folded empty delegates changed
  the forced route. Revisit with coverage of required fallbacks and actual body use under the ordinary optimizer.
- **Change zero-budget semantics or keep a primitive budget.** **Rejected because** a zero default removes
  the GraphQL document cache's only off switch and rejecting formula zero splits the contracts. A Jackson creator
  adds a dependency to `evita_api`, a server mix-in splits null handling by loader, a negative sentinel breaks
  explicit `null`, and dropping `enabled` breaks configs. Revisit with consistent loaders and a compatible migration.
- **Keep request-decorated entity bodies.** **Rejected because** entity visibility and requested projections
  require their own rules. If fetch cost warrants a cache, first verify that file identity and offset identify
  immutable decoded storage parts across the file lifecycle and formats in `evita_store`.
- **Use weak keys or soft values.** **Rejected because** `Caffeine.weakKeys()` compares references and
  `Caffeine.softValues()` reclaims under GC pressure. Revisit with value equality and predictable weighted retention.
- **Load recursively through a cache mapping function.** **Rejected because** computing a parent can admit its
  children into the same cache, which the mapping function forbids. `FormulaCacheSupervisor.lookup()` and `admit()`
  separate lookup and publication. Revisit future-valued loading (#226) if duplicate work warrants it and
  single-threaded depth-first evaluation, complete keys and completion on every exit guarantee strict-subtree waits.
- **Evict only the mismatching key or disable only the reporting class.** **Rejected because** other keys can
  carry the same bad identity and a descendant can be the source under another holder. Revisit narrower shutdown
  once the detector can locate the defective identity and contain every affected entry.
- **Purge on catalog replace or drop.** **Rejected because** idle expiry can reclaim those entries without a
  catalog ID per value, a full scan or a lifecycle hook. Revisit if those entries depress hit rate beyond idle expiry.

## Decision

Use declared identity for deduplication and execution-time tuple reuse. A key contains the operation discriminator,
declared values, operand tokens, side keys and ordered child keys. Opaque or oversized identities refuse cross-query
reuse transitively. A cache entry retains detached keys and read-only tuples, never a formula or query context.

Keep the cache disabled by default. When enabled, resolve eligibility from a read-only session's pinned live catalog,
entity type and absence of an ambient transaction. Bypass eager planning evaluation, prefetch, constraint checks
and any data resolution for their refusals. Admit only
supported, completely sized results under the key, per-entry and total budget rules. Do not invalidate unaffected
entries on a commit or add a catalog version to every key.

Use sampled tuple recomputation as a production detector and key-free plan comparison as a separate debug detector.
Neither is a proof for every possible input. A confirmed sampled mismatch disables the owning engine's cache and
fails the detecting request; it does not undo already injected results in other in-flight queries.

## Key technical details

- [FormulaKey](../../evita_engine/src/main/java/io/evitadb/core/query/algebra/identity/FormulaKey.java) and
  [KeyAccumulator](../../evita_engine/src/main/java/io/evitadb/core/query/algebra/identity/KeyAccumulator.java):
  every identity component feeds the central hash and retained-weight model. Equality compares declared values and
  ordered children. Recursive comparisons share a thread-local pair scope cleared in `finally`, including exceptional
  exits; grown storage is released. Runtime construction checks the holder and identity class IDs agree.
- [FormulaDeduplicator](../../evita_engine/src/main/java/io/evitadb/core/query/filter/FormulaDeduplicator.java):
  intern after rebuilding over canonical children, with a pre-descent lookup for an already interned subtree.
  Its map belongs to one pass and is cleared when the result is obtained. This is plan deduplication, not a
  query-scoped result-sharing table.
- [FormulaCacheSupervisor](../../evita_engine/src/main/java/io/evitadb/core/cache/FormulaCacheSupervisor.java):
  one engine-owned cache; identity-visited binding walk; cost floor checked before requesting a candidate's key;
  query-local keys and keys above 4,096 weight units refused. A publication rechecks activity after `putIfAbsent`.
- [AbstractCacheableFormula](../../evita_engine/src/main/java/io/evitadb/core/query/algebra/AbstractCacheableFormula.java):
  memo first, then execution gate, lookup, complete tuple restoration or computation and admission. An unsampled hit
  sets the node's paid cost to zero; sampled hits keep recomputed tuples and normal cost. Clones start unbound.
  `clearMemory()` unbinds: mutable hypothetical ancestors can keep a stale memoized key and must never be analysed
  or interned after delegate replacement.
- [CachedResultWeigher](../../evita_engine/src/main/java/io/evitadb/core/cache/CachedResultWeigher.java) and
  [CachedResultEquivalence](../../evita_engine/src/main/java/io/evitadb/core/cache/CachedResultEquivalence.java):
  charge keys, overhead and complete payloads in `long`; refuse above one percent of budget or integer range.
  Unknown shapes, including `ArrayBitmap`, are unsized. Price arrays are frozen before publication. Bitmap
  verification checks size and membership in both directions; selling-price arrays preserve encounter order;
  only the LOWEST histogram-only array compares as a per-entity multiset. SUM maps compare complete components.
- [QueryPlanningContext](../../evita_engine/src/main/java/io/evitadb/core/query/QueryPlanningContext.java): root gate,
  independent fetch-root gate and shared verification/suspension state. `createVerificationSibling()` gives the
  detector a freshly planned baseline without deduplication, cache access, plan rendering or query recording.
  [QueryResponseComparator](../../evita_engine/src/main/java/io/evitadb/core/query/QueryResponseComparator.java)
  compares responses including fetched projections. The constraint-check memo guard also bypasses formula
  binding and histogram wrapping. Existing execution contexts observe that same guard before cache access
  and accounting during a check or refusal resolution.
- [ReferencedEntityIndexPrimaryKeyTranslatingFormula](../../evita_engine/src/main/java/io/evitadb/core/query/algebra/reference/ReferencedEntityIndexPrimaryKeyTranslatingFormula.java):
  the managed target captures primary-key bitmaps and global index versions in scope order. The key uses
  one version per scope, zero for an absent index, the referenced-type index version, and the nested
  formula key. An unmanaged target supplies an empty version list, and a custom expansion makes the
  key query-local. A union of multiple contributing bitmaps is shared by clones and built on first use
  after the empty-input and empty-index checks. Key construction leaves the union and nested result deferred.
- [CacheOptions](../../evita_api/src/main/java/io/evitadb/api/configuration/CacheOptions.java): defaults match server
  YAML, including disabled caching, 10,000 estimated cost units, a budget of 25% of free heap at class initialization,
  600 seconds idle expiry and one-in-1,000 hit sampling. A `null` budget selects the default; a zero budget, zero
  expiry or zero sampling disables that mechanism, and a zero budget installs no supervisor. Reflection caching is
  independent.
- [Cache events](../../evita_engine/src/main/java/io/evitadb/core/metric/event/cache) and the periodic hook in
  [Evita](../../evita_engine/src/main/java/io/evitadb/core/Evita.java): group `io.evitadb.cache`, category
  `Formula cache`, one-minute default statistics period. `FormulaCacheMismatchEvent` exports only catalog name,
  entity type and formula class. `EngineSettings.queryCacheEnabled` reports effective activity.

When a top-level full-plan query combines `VERIFY_ALTERNATIVE_INDEX_RESULTS` and `PREFER_PREFETCHING`,
the planner builds a key-free sibling with optional prefetch forced. Whenever that plan has a prefetch order,
the planner builds a second sibling with optional prefetch denied and executes and compares both before building
the returned plan. The comparison also runs when both orders are required-only. When index selection proves
the query empty, the discarded constraint check translates without building verification plans. Both siblings share a frozen random
state for planning and execution and use the ordinary formula optimizer, which folds selections with empty index
delegates. `QueryResponseComparator` checks the ordered page and its pagination, materialized content and
non-telemetry extra results. The siblings bypass formula and extra-result caching, including in body-fetch roots,
and create no traffic records, capability records, index activity or finished events. Their only addition to caller
telemetry is a completion note on the planning step with both plan labels and chosen indexes, the forced arm's body
count before filtering and the body-side filter observation. The observation is indeterminate when the forced filter
tree contains at least one selection and all their index delegates were memoized before forced execution.

## Verification

The implementation log records the full functional gate on **1cf0115023: 34,319 tests, 0 failures, 0 errors**.
That gate includes the complete result cache and sampled verification; it predates the final metrics/lifecycle
test bulk. At **df0333bfe8** the latter bulk records **244 tests, 0 failures, 0 errors** in targeted runs. The full
gate on that revision ran 34,347 tests with three timeout errors and no assertion failure: both seeds of
`FormulaCacheOracleTest` exceeded their own 60-second limit while the whole suite ran in parallel, and one REST
change-capture test timed out waiting for a condition. The oracle's limit was removed because its fixed step count
already bounds it, and the full gate on **14575048fd** passed: **34,347 tests, 0 failures, 0 errors**. Under that
parallel load the oracle class takes about 650 seconds against about 35 seconds alone.
Documentation regeneration ran `JfrDocumentation` and `JfrDocumentationStaticMetricsParityTest`: **1 test each,
2 total, 0 failures, 0 errors, 0 skipped**. The generated pages contain both new events, all **19 statistics metrics
and the mismatch invocation counter**, and none of the removed cache events or metrics. These are correctness runs,
not benchmarks; the measurements follow below.

### Measured on recorded production read traffic

**Conditions.** A production e-commerce catalog (4.2 GiB on disk, written by the previous release) restored from a
backup, and 132,848 recorded read queries in 160 shapes replayed against it on one thread. Timing passes ran as JMH
single shots, one JVM per pass, with arms alternated. The correctness census ran both arms in one JVM.
The harness is a local one-off measurement branch, not part of the repository.
The 2026.2.21-compatible decoder read all segments (384,337 records across 121,576 sessions) after 2026.2.0
failed in `FilterBySerializer`. The replay skipped 18 fetches lacking primary keys and 3,619 enrichments lacking
original entity state. The restored catalog reached `ALIVE` in about 76 s in the setup smoke run.

Plain EvitaQL lost values in 7,186 of 137,548 decoded queries, with overlapping counts of 5 losing typed decimals
in `attributeBetween`, 2 losing fractional `OffsetDateTime` in a greater-than-or-equal bound and 7,184 losing it in
`attributeInRange`. A typed TSV sidecar restored equality for all queries before exclusions. All 176,901 decoded
reference-content constraints lacked aliases, and 51,421 conflicting sibling pairs led to 4,700 exclusions (3.4 %).

**Correctness.** In the census, cost floor 10,000 and scalar bitmap kernels, the arm with the cache off and the arm
with every hit recomputed (`verifyOneHitIn = 1`) answered all 132,848 queries without a failure and returned the
same ordered primary keys and total counts; complete responses were not compared. 12,414 hits were verified against
their recomputation with 0 mismatches. The cache admitted 11,451 entries, evicted none and counted 12,459 prefetch
bypasses as events. The cache-off probe observed 12,830 opaque-key computations out of 6,027,494 computations.

**Cross-query cache.** Alternating series, two passes per arm, `verifyOneHitIn = 1000`:

| Arm | Pass 1 | Pass 2 | Hits per pass |
|---|---|---|---|
| cache off | 121.8 s | 118.2 s | - |
| cost floor 10,000 | 114.0 s | 113.6 s | 12,460 |
| cost floor 0 | 114.2 s | 117.4 s | 106,696 |

The two uncached passes differ by 3 %, so the cache is about 3 to 5 % faster on this traffic, at the edge of the
noise. The cache charged 874 MB at floor 10,000 and 882 MB for 12,386 entries at floor 0, against a cap of about
6 GB; one pass lasts two minutes, so neither the cap nor the inactivity drop engaged. An earlier series of seven
passes was confounded by a disturbed first pass and drift with run order, and is not used. A JFR profile of an
uncached pass puts formula computation at 12 to 18 % of query CPU and decoding of reference storage parts during
entity fetch at 42 %, which bounds what any formula cache can gain on this traffic.

**Weight calibration.** For one side-key graph measured at 7,408 bytes with JOL, the 48-byte unit charged
5,064 bytes. The 128-byte unit in `CachedResultWeigher.baseCharge()` charges 13,304 bytes for that graph.

**Repeat work by query.** In the cache-off replay, 18,884 queries (14.2 %) repeated a key, with per-query repeat
shares of 0 at p50, 0.05 % at p90, 1.5 % at p99 and 8.5 % at max. The 3,535 queries at or above 1 % spent
227 ms on repeat work across 15.5 s, and the shape with the most repeat time spent 211 ms of 18.5 s (1.14 %).
The exclusive repeat timings include constants and use the uninstrumented 121 s pass for total query time.

**Declared keys against hash identity.** The branch with the cache off against its parent on `dev`
(`97d877ca77`), one thread, order A B B A A B:

- A bare `referenceHaving` on the three widest references of the catalog builds 172,870, 16,762 and 8,673 formula
  nodes. Median per query over three runs per build: 271 / 258 / 246 ms against 214 / 218 / 232 ms, 20.0 / 20.5 /
  21.1 ms against 16.1 / 17.9 / 19.2 ms, and 8.0 / 7.4 / 7.6 ms against 6.5 / 6.2 / 7.1 ms. Every median of the
  branch is below every median of `dev`, about 14 % faster; allocation is 4 to 5 % lower; total record counts are
  equal. The gain belongs to the branch as a whole and is not attributed to the keys.
- The whole replay: 135.9 / 128.5 / 135.5 s on `dev` against 138.2 / 138.5 / 128.3 s on the branch, a 7 % spread
  on a busy machine, so no difference is resolvable. All 132,848 queries return equal counts on both builds.
- One JFR pass each: planning takes 19.2 % of query samples on `dev` and 17.2 % on the branch; building, comparing,
  deduplicating, cloning and hashing keys together 1.85 % and 1.55 %. No planning slowdown was found.

The proving tests and recorded counterfactuals are:

| Property | Tests and evidence |
|---|---|
| Complete identity, class IDs and bounded equality | `FormulaIdentityContractTest` in both test modules, `IdentityContractVerifierTest`, `FormulaClassIdUniquenessTest`, `FormulaKeyTest`, `KeyAccumulatorTest`, `FormulaDeduplicatorTest`. A disabled recursive comparison scope restored 16,777,216 leaf comparisons against a linear bound of 396; restoring it passed. Disabling grown-scope release retained 65,600 bytes where the test expected 576. |
| Identity errors visible without the cache | `EntityByPrimaryKeyFilteringFunctionalTest`, `FacetGroupTermsAcrossScopesFunctionalTest`, `AttributeHistogramRequestedRangeFunctionalTest`, `EntityByHierarchyFilteringFunctionalTest`; parent-source runs were red and declared-key consumer runs green. Facet scope membership, requested histogram buckets and the 58-node hierarchy difference were observed, not inferred from hashes. |
| Gate, ambient transactions, planning and prefetch | `FormulaCacheSupervisorTest` and `FormulaCacheTransactionIsolationTest`. Removing guards gave **38 tests / 8 failures**; removing both transaction checks gave **6 / 6 failures**, including wrong responses and forbidden cache probes. |
| Publication, caps, retention, tuple integrity and shutdown | `CachedResultWeigherTest`, `CachedResultEquivalenceTest`, `FormulaCacheSupervisorTest`, `FormulaCacheMutableAncestorTest`. Ordering mutants gave **5 / 5 failures**; retention/lifecycle mutants **5 / 5 failures**. Rate-zero corruptions deliberately serve a wrong answer; sampled counterparts throw and disable only the owning engine. |
| Independent plan detector and unchanged ordinary recording | `FormulaSharingDifferentialTest` rejects a deliberately incomplete identity, covers fetched references/projections and verifies populated-cache dry runs while the sibling makes zero key requests/lookups. `VerificationRecordingRegressionTest#shouldPreserveBypassedCacheRecording` compares results, telemetry, capability and index-activity accounting with parent sources in both default-off and enabled-but-gated modes. |
| Cross-query hits, payload readers and lifecycle | `FormulaCacheDifferentialTest`, `FormulaCachePayloadTest`, `FormulaCacheOracleTest`. The oracle runs **2 fixed seeds × 40 operations**, with sampling off/on, pinned readers and first reads after commits preserving price operands required to hit prior entries. Inverting the live-catalog gate gave **20 payload tests / 19 failures** and **2 oracle tests / 2 failures**. The final tests require population and warm hits before lifecycle changes, hits in alternating catalogs and a validity mutation visible to a cached price query. |
| Metrics | `FormulaCacheMetricsTest` uses public JFR recording to check deltas, cumulative exported totals, registration, period, labels and disabled silence. `FormulaCacheSupervisorTest#shouldEmitOnlyIdentifiersOncePerConfirmingDetector` checks each confirmed detection, including concurrent detections after shutdown. `JfrDocumentation` regenerates both references; `JfrDocumentationStaticMetricsParityTest` checks static-metric parity. |

`PrefetchRouteVerificationTest` covers the planning annotation for output-only and required-only orders,
body-side filtering, ordering, segments and a randomly ordered reference traversal (repeated 20 times), and the
skips for either flag alone, a plan without a prefetch order, a nested query and a folded locale selection: **35
tests**. `VerificationRecordingRegressionTest` checked recording and cache isolation during body fetching in **2
cache configurations**, each completing a comparison. Forcing a comparator mismatch made the body-side filter case
fail with an `InconsistentResultsException` naming both plans; restoring the comparator made it pass.

## Consequences & open follow-ups

**The prefetch price-list divergence (#2176) is fixed.** A list loaded by `priceContentRespectingFilter`
for the response no longer widens `priceInPriceLists`. The selling-price alternative captures ordered requested
and additional lists, currency, validity, tax mode, local constraint criteria, collection precision and the
per-inner-record histogram flag in its detached identity. Catalog-wide filters with per-entity precision and
requests with ambiguous pricing contexts use opaque keys. Prefetch selects at indexed precision and emits
the selling records used by the sorters, including rounded SUM components and LOWEST_PRICE representatives.
The price termination keys carry ordered price inputs and the detached range predicate. Admitting-arm ordering
reads the ordered filter tree and execution-local records. For index sorting,
`AbstractCacheableFormula#replayCachedChildEvaluation()` restores the information derived from child evaluation
when an ancestor hit could hide an arm or selling source. Each formula runs its own child evaluation through the
ordinary cache gate. The restored tuple stays in place and replay ends at restored selling sources. A replay
mismatch disables the owning cache through the same failure path as sampled verification. A required-body lookup
can load some or all of the matching bodies while the filter, price sort and price histogram still use the indexes.
Those sorts use `PriceSortingSources#forSorting`. Body-based ordering uses records produced by the prefetch filter
route, which bypasses the formula result cache.
See [admitting-arm price ordering](2026-12-08-price-sorting-by-admitting-filter-arm.md).

- **Carry arm admission in the cached payload.** Rejected because `CachedResult` represents the node's own result,
  while `PriceSortingSources` gets admission from the positions of descendants and their enclosing arms in the
  executed plan. A cached ancestor would have to carry descendant results and associate them with those positions.
- **Bypass the cache for ancestors of priced arms under price ordering.** Rejected because this would turn
  reusable filter results into computations for those queries. Replay keeps restored ancestors' tuples and lets
  their children use ordinary cache lookup, including restored selling sources and eligible off-path subtrees.
- **Infer skips in the sorter from non-empty ancestors.** Rejected because `PriceListCombinationFormula` uses
  `NotFormula` evaluation. An empty fallback superset skips its higher-priority operand, while a non-empty
  fallback can evaluate both operands and still subtract to empty. A shared descendant can also be evaluated
  through a different parent.

**Prefetch divergence #1951 remains open.** PR #2190 fixed #2177 by checking the matched partitions when discovery
is available in `PrefetchFormulaVisitor.hasNoVirtualPartition()`. A locale below `or` can still drop entities on the
prefetch route via a globally unique lookup next to the key set or through data volume. Comparing those routes with
`VERIFY_ALTERNATIVE_INDEX_RESULTS` and `PREFER_PREFETCHING` exposes the difference. A query of that shape with both
flags fails until the divergence is fixed.

**Query-scoped result sharing: measured and declined.** Per-instance memoization and plan deduplication exist;
there is no additional table sharing results across separately built trees. A measurement-only counter on the
replay above, cache off, recorded 6,027,494 formula computations, 2,541,919 of them repeating a key already computed
in the same query. 2,069,798 of the repeats are constants whose recorded time is mostly the counter's own timer. The
other 472,121 take 0.33 to 0.36 s depending on the run, about 0.3 % of a 121.0 s pass. Counted by call site over the
full replay, 70 % of that time is one line of entity fetch, `BitmapSlicer#filterReferencedEntityIds`. No input
repeats there within a query, yet its 622,253 calls carry only 220,489 distinct formula keys, counted per query and
summed: the repeats are equal keys built for different source entities with equal referenced-id sets, about 580 ns
each. Another 17 % sits in one query shape, once per query, inside a single evaluation of a nested entity filter:
the union over the nested query plans has two children with equal keys, and the second is computed again, about
50 µs per query. A per-query memo of nested filter resolutions was tried against it and hit none of the 10,983
executed resolutions of the replay: no two of them in one query had an equal filter. The maintainer reopened the
table on 2026-11-16 and declined it the same day on these numbers. **Rejected because** at most about 0.3 % of query time
remains for it on this traffic, and the main site would need a keyed lookup on every call, which pays only below
about 370 ns per call; that cost is not measured. Revisit when traffic shows repeated non-constant subtrees with a
visible share of query time. Never intern hypothetical ancestors above a `MutableFormula`.

The final execution rulings are decisions taken, not open design questions:

| Ruling | Decision |
|---|---|
| R-1 | Verification dry runs in the query's own context use lookup, admission, sampling and cache counters under the ordinary gate. Key-free siblings never do. Suppressed query recording does not suppress cache statistics. |
| R-2 | Eager planning evaluation, prefetch, and constraint checks including refusal resolution bypass cache access. R-1 applies to verification executions called from `planQuery`. |
| R-3 | Each planning root decides eligibility independently, including body-fetch roots. Fetch roots carry shared sibling/execution state; they do not inherit an unrelated root's effective supervisor. |
| R-4 | Sampled recomputation suspends lookup and admission in every reached context, including captured contexts and independent fetch roots. Attribute histogram computation is initialized before analysis. |
| R-5 | Plan verification retains `QueryResponseComparator`; cached payload comparators remain separate. |
| R-6 | A confirmed mismatch fails the detecting request without an automatic retry. Construction may already have recorded capabilities/index activity; a dry-run failure may precede traffic recording. |
| R-7 | Bitmap comparison uses size and membership, including negative identifiers. The final comparator checks membership in both directions because duplicate-bearing representations defeat a one-way test. |
| R-8 | The kill switch belongs to the owning engine instance, not the JVM. Other engines remain active. |
| R-9 | Default-off and enabled-but-gated behavior is checked against parent-source results and recording fingerprints by test, not only inspection. |

**Metrics counters are deltas per emission.** `MetricHandler` adds every exported counter value, so repeatedly
exporting cumulative supervisor totals would overcount. The first emission includes totals since creation; gauges
report current observations. The engine hook serializes read, commit and baseline advancement with a lock outside
the query path, advancing only for enabled emissions. Counter differences are clamped at zero; a future regressed
source observation is not repaired by that clamp and could overcount on the next emission.

**Memory is an estimated target with transient overshoot.** It excludes query memos and duplicate computations in
flight. There is no single-flight loader. Idle reclamation is best effort. An unsampled hit's zero paid cost is
node accounting and may omit work subsequently requested below it; it is not a measurement of lookup cost.
Sampling can reuse existing query memos and cannot retract injected results in other queries already in progress.

**Not done:** coarse index-id keys for wide lookup results; a planner cache peek before choosing prefetch;
replay counters for prefetch choice, warm index paths and storage read/deserialization time; per-class probe events.
A referenced-type index ID alone is unsound for a whole `referenceHaving`: changes in reduced indexes or
referenced/group collections need not change that ID. Direct and named derived producer tokens leave this open.

**Coarse-key acceptance.** Test owner-locale and target/group-only reference writes, filter bound and bucket changes,
clock crossings without range-owner writes, facet group moves, price changes with equal membership and hierarchy
filter changes with stable topology. Use the producing factory's owner tokens, exact selector and bounded
dependencies, keeping unbounded shapes query-local. `FormulaKey.of()` propagates child refusal through an owner wrapper.

**Fractional YAML budgets.** The Jackson mapper in `EvitaServer.parseConfiguration()` truncates `0.4` and
`-0.5` to zero before `CacheOptions` validates the budget. A stricter rule belongs in the general numeric
configuration policy because the coercion applies across options.

The measurement obligation also covers interleaved no-cache/default-floor/zero-floor/100,000-floor arms, read-only
and commit-stream runs, on a production corpus and never on the demo dataset. The baseline for the cache comparison
is the revision immediately before the cross-query cache landed (989c251636); the baseline for the identity
comparison is the revision immediately before declared identity landed. One replay arm verifies every hit
(`verifyOneHitIn = 1`) and mismatches must remain zero. The obligation further covers planning versus execution cost, latency distributions, throughput and allocation; key and
payload sizes, refusal causes, duplicate work, eviction/dead retained weight, query-local identities and maintenance
cost. The replay above covers the read-only, single-thread part of this obligation: interleaved no-cache, default
floor and zero floor arms, a verify-every-hit arm, the disabled path against `dev` and wide `referenceHaving`
planning. Not covered: commit-stream runs, concurrency, throughput, latency distributions, a clean 100,000-floor
arm, and eviction or dead retained weight over a long run. For #226, use `TrafficRecording.created()` and
`durationInMilliseconds()` to estimate overlap between equal query shapes in the recording. Use those candidates
to measure duplicate work with full cache keys in a concurrent commit-stream replay. **Decided 2026-11-16: the
cache ships disabled by default.**

**Known test limit:** lifecycle hit assertions read the statistics surface. A cache that counts a hit but serves
nothing is caught only by the plan-inspecting `shouldRestoreSharedSubtree`, `shouldAccountForConcurrentQueries` and
the oracle comparison, not by those lifecycle counters alone.

Open inspection findings are retained as **Suspected, not proven**, rather than silently promoted to defects:

- **Formula-sharing traversal order.** `QueryPlanner.planQuery()` and `verifyKeyFreeBaseline()` plan the preferred
  and baseline trees before execution applies the frozen state. `QueryPlanner.planPrefetchVerificationSibling()`
  seeds forced and denied planning. Confirm with an ordered-response mismatch from planning-time traversal that
  disappears under a shared planning seed. **Suspected, not proven.**
- **Capability accounting.** The drain and count in `QueryPlanBuilder.empty()` sit outside the verification guards
  in `QueryPlanBuilder.build()`. `QueryPlanningContext.recordRequestedCapability()` can resolve and accumulate
  holders in the preferred context. Confirm by reaching the nested empty-plan shortcut during verification and
  comparing capability counts with the same query without verification. **Suspected, not proven.**
- **Named-module deployment:** `MetricHandler` reflects on private event fields via `ReflectionLookup`, which calls
  `setAccessible(true)`. On the module path an event package not opened to `evita.common` would fail that access.
  The new cache event package opens only to `jdk.jfr`, as existing transaction/storage event packages do; the cache
  package was not opened on `dev` either. This concern is pre-existing for other event packages, not a demonstrated
  regression. No module-path launch exists in the repository and no such launch was run. **Suspected, not proven.**
- The restricted-universe equivalence needed to admit prefetch results or inject full-index results into prefetch
  is unproved. Both directions and eager-planning cache use remain bypassed; there is no demonstrated wrong result
  through the guarded implementation. **Suspected, not proven.**
- `ExtraResultPlanningVisitor` performs a context-dependent strip on nodes that may be shared by mandatory and user
  filters. Whether this changes an answer was not reproduced. **Suspected, not proven.**
- Aggregation lambdas that ignore histogram leaf tokens were left for further cache analysis; no stale-hit witness
  was established for them. **Suspected, not proven.**
- The wider investigation also left explicit decimal-range precision loss in REST/GraphQL/EvitaQL and a stale
  price-for-sale memo in a builder created from a fetched entity unproved. They are separate from this cache and
  were not fixed here. **Suspected, not proven.**

The earlier suspicion that replacing a mutable facet delegate leaves ancestor keys stale **was proven**, and is
handled by the no-analysis/no-interning rule plus unbinding on `clearMemory()`. Earlier suspicions about price ties,
range change detection and absent collection removals were reproduced and addressed in separate work; they are not
open cache findings.

## Related work

- Fulltext formulas use instance-bound identities to preserve scoring inputs, with sibling cacheability
  covered by the query-side regression. [Fulltext search in evitaDB](2026-08-24-fulltext-search-lucene-vs-inhouse/)

- [Reference histogram statistics](2026-05-06-reference-histogram-statistics.md) — reference histogram accumulation
  also delegates to the cacheable attribute histogram computer; it uses the same complete identity and payload rules.
- [Internal-member annotation](2026-09-23-internal-member-annotation.md) — distinguishes literal `CLASS_ID`
  uniqueness checking from scanning member references. Class IDs remain generated discriminators; every concrete
  identity holder must declare its own matching pair.
- [Index-lifetime bitmap memoization](2026-08-28-index-lifetime-formula-memoization.md) — its no-query-state
  retention invariant remains. The bitmap content-hash memo described there is removed with the legacy hash path;
  named derived producer tokens identify the supported index memos.
- [Query telemetry](2026-08-04-query-telemetry-actionable-profile.md) — preserves rendering without computation;
  `hash` now reports the process-local declared key's `getHash64()`, never an equality proof.
- [Per-accessor price histograms](2026-08-24-price-histogram-per-accessor-granularity.md) — complete cached tuples
  preserve selling-price and optional per-inner-record histogram outputs.
- [Non-collapsible carriers](2026-09-15-non-collapsible-formula-marker.md) — structural readers still need their
  carriers. Cache injection preserves structure; removal of cache markers does not remove `NonCollapsibleFormula`.
- [Range counting](2026-09-18-range-index-counting-kernel.md) — multiplicity remains in identity. The previously
  untested read-only gate is covered, including the enclosing-transaction escape.
- [Scope-faithful planning](2026-10-08-scope-faithful-planning-and-facet-summary-parity.md) — the verification sibling
  suppresses its own recording, while ordinary capability/index activity behavior is preserved.
- [Single-owner partitions](2026-10-20-single-owner-partitions-as-registry-rows.md) — keeps the obligation that
  formula invalidation must not widen to every unrelated write.
- [Structure-guard policy](2026-10-20-structure-guards-yield-to-javadoc-and-runtime-failures.md) — field-driven
  identity fixtures and runtime invariants replace allow-list guards.
- The separately reviewed **#1938 price tie fix** is included as related prerequisite work: deterministic physical
  record selection makes strict sampled verification meaningful. It is not part of the cache redesign's comparison
  policy. Other price-for-sale agreement changes remain separate.

## Timeline

- **2026-11-11** — cache-off identity defects reproduced; old cache removal and identity design started.
- **2026-11-12** — declared identities and contract fixtures implemented; configuration reshaped after the removal
  decision; comparison-scoped equality replaced the persistent memo design.
- **2026-11-13** — consumers switched, legacy hashes removed, plan detector and result cache implemented and
  counterfactually checked; full functional cache gate passed at 1cf0115023; metrics and lifecycle/oracle tests added.
- **2026-11-14** — final metrics/lifecycle strengthening recorded at df0333bfe8, full functional gate passed at
  14575048fd; accepted decisions consolidated in
  this record. Pull request not yet open; performance and query-scoped sharing decisions remain deferred.
- **2026-11-14** — pull request #1963 opened.
- **2026-11-15** — recorded production read traffic replayed: correctness clean, the cross-query cache about 3 to 5 %
  faster at the edge of noise, non-constant in-query repeats about 0.30 % of query time.
- **2026-11-16** — declared keys measured against `dev` with no planning slowdown found; the maintainer decided that
  the cache ships disabled by default, reopened the query-scoped sharing table and declined it after a census by
  call site.
