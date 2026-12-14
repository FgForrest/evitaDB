---
title: Price sorting takes prices from the admitting `or` arm where executed filters prove it
date: 2026-12-08
updated: 2026-12-10 15:26
status: accepted
kind: fix
issues: [2228, 2224]
prs: [2244, 2252]
areas:
  - evita_engine/src/main/java/io/evitadb/core/query/sort/price
  - evita_engine/src/main/java/io/evitadb/core/query/filter/FilterByVisitor.java
supersedes: []
superseded-by: []
relates: [2026-08-24-price-histogram-per-accessor-granularity, 2026-12-04-price-selection-at-indexed-precision, 2026-11-14-formula-cache-redesign]
---

# Price sorting takes prices from the admitting `or` arm where executed filters prove it

When a filter has `or` arms with different price constraints, the index route sorted every entity by whichever
price accessor first had a record for it, and `priceDiscount` read reference prices through all arms' lookups at
once. An entity could therefore be sorted by a selling price its own arm rejects, or get a discount from a
reference price that only another arm's looser validity allows. Now each price source on the index route is
constrained to the keys its enclosing arms admitted. The discount reads references separately for each source,
with that source's currency and validity. This applies only to filter shapes where the admitting arm can be read
from results the filter already computed. On the prefetch route, eligible collection queries with different
price contexts also use arm admission. Their selling records enter one comparison before any page or segment
is sliced. Discount references come from the prefetched body in the winning selling context.

## Why

The reproduction in the issue: one arm selects products by price list and `priceValidIn(T)`, a second arm admits
another product by currency alone. `priceDiscount(DESC, 'ref')` ordered a product with a long-expired reference
price first, because the second arm's undated reference lookup returned that price for an entity the first arm
admitted. The same flattening let `priceNatural` sort by a price from an arm that did not admit the entity.

### Previous state

`PriceNaturalTranslator` and `PriceDiscountTranslator` found the selling-price accessors with a shallow walk and
handed them to the collector flattened, in filter-tree order; the first accessor with a record for an entity won.
Discount ordering built one reference formula per source and then flattened all of their accessors across the
whole sorted key set, matching references to selling prices by entity key alone. That was correct as long as all
price contexts agreed, which a single-context filter guarantees and `or` arms do not.

The original prefetch chain ordered body records first and then ran a flattened record sort on the remaining
keys. The first stage could fill an early page or a limited segment before the second stage had a chance to
compare its records. Flattening the reference sources also let an undated arm supply an expired reference
for a key admitted by a different dated arm.

## Options considered

### Option A — Admitting-arm selection inside a provable fence

On the index route, a price source is constrained to the keys its enclosing arms admitted, read from the arms'
memoized results. Branch-aware selection applies only when every price context sits below an `or` reached through
conjunctions, no conjunction pairs a price context of its own with a deeper priced `or`, and the original filter
negates no price constraint. Anything else falls back to the flattened lookup order of the base. This was
the initial implementation, with prefetch still using its direct comparators.

- **Pros:** the issue's cases are fixed on the index route. Every query outside the fence sorts exactly as before,
  and no formula is computed that filtering skipped.
- **Cons:** negated price paths and price contexts in an enclosing conjunction keep the old flattened order.

### Option B — Admitting-arm selection everywhere, on both routes

The first implementation applied branch provenance to every filter shape, sent branched prefetch sorting through
the index sorter (via the prefetch selection's local index delegate), and computed arm formulas as needed.

- **Pros:** one code path for both routes and every shape.
- **Cons, found by an adversarial review against the base (five regressions):**
  - Under negation, the planner rewrites `not` into a set difference. Positive price arms then disappeared from the
    order, because provenance cannot be traced through that rewrite.
  - An inner disjunction overrode the price-list priority of an enclosing conjunction.
  - Branched prefetch discount sorting lost access to reference prices that are not indexed.
  - Branched prefetch sorting reduced amounts to index precision instead of the full decimals.
  - Sorting evaluated price-index delegates and inner arms that filtering had short-circuited.

  The reference-price and precision observations describe the prefetch comparators before the indexed-precision
  decision, which aligned prefetch ordering with the index route.

- **Rejected because** shapes whose provenance cannot be proven cannot be made correct by tracing more of them.
  Revisit if arm provenance is carried through the planner's Boolean rewrites.

### Prefetch alternatives

- **Use the old patch's single record sorter.** This compares all prices before slicing. It was rejected because
  flattening lets an arm supply prices for keys that failed its other predicates and loses the validity of the
  discount winner.
- **(i) Parameterize the existing body comparator.** Its arithmetic is reusable. This was rejected because its
  request-wide membership, selling slot and bundle reselection cannot supply the actual arm winner. Adapting the
  stored-price anchor also adds a lookup ahead of the scan for ambiguous references.
- **(ii) Reuse index reference formulas or direct lookups.** Grouped formulas can reproduce historical reference
  choices. This was rejected because dated and aggregate formulas can evaluate and materialize references
  across whole indexes. The inexpensive per-key holders cover undated representatives and cannot reproduce the
  dated lookup's encounter or array order.
- **(iii) Scan the stored body against the winning selling context.** The scan uses the existing indexed
  arithmetic and recognizes ambiguous dated groups before the sorter consumes any keys. The full option covers
  `NONE`, `LOWEST_PRICE` and `SUM`.

## Decision

Keep Option A on the index route. Use option (iii) for mixed-arm prefetch in collections inside the same
Boolean fence. Prove admission from the executed filter and choose the first admitting source to emit a selling
record. Compact its records in the query tax mode. For discounts, read the full stored price body against the
winning source's currency and validity and the requested reference list priority. Use the winning variant or
bundle component IDs. A partially matched bundle fills unmatched components at their indexed selling amounts.

The dispatcher decides the route before writing the slice or reporting skipped keys. The existing chain handles
all fallback invocations with their original window, counters, callback and scope.

## Key technical details

- **`PriceSortingSources`** (`core/query/sort/price`) walks the filter once, in filter-tree order, and collects the
  selling-price accessors, the price envelopes and, for each source, its chain of enclosing `or` arms. The
  natural sort uses the same single walk as before; discount sorting now uses one walk instead of two.
- **Memoized results only.** On a formula cache hit, sorting first replays the child evaluation of each restored
  ancestor that reaches an arm or source read. Each ancestor uses its own evaluation order and short circuits.
  Sorting then reads the arm, source and selection delegate memos that filtering without the cache would have
  populated for those reads. An empty outer arm prunes its subtree. A missing memo on a live path still selects
  the existing fallback.
- **Negation is recorded at translation time.** `FilterByVisitor#hasNegatedPriceConstraint` notes a price
  constraint under `not` before the planner can cancel a double negation, so `not(not(price...))` still falls
  back. Detecting it from the formula tree would miss that case.
- **Prefetch alternative.** Under default planning, a price constraint with a prefetch alternative is wrapped in a
  `SelectionFormula`, and on the index route its delegate supplies the prices. Discovery reads through it (and a
  `PriceBetweenFormula` range marker) to the envelope and keeps the selection as the accessor.
- **Index discount pairing.** After compaction to one selling record per entity, the index comparator groups the keys
  by the source that supplied the record and reads references per group through that source's reference formula.
  Keys without an eligible reference go to the next sorter.
- **Common index path** (one price context, no `or`) adds no allocation, bitmap read or per-entity pass. The
  admitting-arm check added one call on the selling-price path and one in discount initialization.

### Prefetch fallback

- Existing no-price behavior applies when natural order has no accessor or discount has no envelope.
- The legacy stages register directly for catalog-wide ordering, unsupported Boolean shapes, fewer than two
  priced arms, equal effective contexts and a context without a currency.
- The dispatcher uses the existing stages if the plan does not filter on prefetched bodies (for example, a
  required lookup prefetches only some candidates), a still-relevant arm has no memoized result, or a retained
  selling source cannot prove ready records. An empty or disjoint outer arm is pruned before inspecting
  descendants or opening any cursors.
- Discount preparation falls back for missing provenance, missing or unusable prefetched price contents,
  unproven reference index membership, an unsupported selling record, or multiple eligible quotes in a winning
  dated reference group. An earlier eligible reference list clears any ambiguity in later lists. Loaded bodies
  without an eligible reference leave their keys for the next order, as do keys without a selling record.
- A request-wide context conflict during prefetch belongs to the existing filter and fetch rules, before sorting.

### Prefetch cost bounds

- An ordinary single context adds one plan-time eligibility check and zero invocation or per-key work. On
  repeated envelopes, discovery compares currency, validity and ordered lists until it finds a difference.
- For `K` candidate keys and `A` retained selling sources, collection uses at most `K × A` membership probes.
  Membership proofs use memoized arm bitmaps and one Boolean overlap check per relevant path before creating
  any cursor. Nested arms can require bitmap intersections. Opening a resolved lookup with `R` records can cost
  `O(R log R)` time and `O(R)` scratch to sort it the first time, plus `O(R)` time and an `int[R]` per cursor.
  A resolved probe costs `O(log(R + 1) + D)` for `D` equal-key records visited. Lazy lookups read existing
  price-index holders.
  Compaction is linear in emitted records and copies the array only for duplicates. The stable price sort
  costs at most `O(K log K)`, including for the first page.
- Discount preparation adds primitive source and discount maps and a missing-key bitmap. It translates each
  winner once, with a possible one-pass initialization of the body map. Each winner checks at most `I` index
  memberships for `I` reference indexes and scans its stored quotes once. Bundle scratch is bounded by the
  largest winning component set in the invocation. Comparisons read memoized indexed discounts. The prepared path adds no
  storage reads or filter or reference formula evaluation.

## Verification

- `PriceSortingRecordSelectionFunctionalTest` (44 cases), with the route of each case confirmed by query telemetry.
  Arm admission for natural and discount order and the issue's two reference-validity filters run on both routes.
  The base `4ae13409fe` fails the six original index cases. The suite also covers every round-one regression on the
  route where it appeared, and asserts that skipped delegates and inner arms stay uncomputed.
- Counterfactuals:
  - Without branch admission, 8 of the first implementation's 30 cases fail.
  - Without per-source reference pairing, the issue's two discount validity cases fail.
  - Without the shape fence, the negated-disjunction and enclosing-priority cases change order.
  - With a `SelectionFormula` source treated as unsupported, the two prefetch-alternative cases fail and the other
    58 targeted tests stay green, also after merging `dev`, where only one arm keeps a prefetch alternative.
- The reviewer's frozen corpus of 150 probes, re-run one class at a time on the final tree merged with `dev` and
  on `dev` itself, with every probe's observed order captured on both: none fails here that passes on `dev`, and
  16 pass only here. All 17 probes whose observed order changed are branched shapes on the index route; no
  prefetch probe and no shape outside the fence changed. The seventeenth, with a price range in one arm, fails on
  both trees because filtering omits that arm's matches, but returns the products it does find in the expected
  order here. The 70 probes that fail on both trees expect more than this fix targets, such as nested range
  matches.
- Price selector gate on the merged tree: 370 classes, 8,058 tests outside the corpus, 0 failures.

### Prefetch extension

- The two price ordering classes passed all 57 tests, including mixed contexts, overlap in both arm orders,
  segment pagination, indexed tax modes, repeated dated discount contexts, variant matching and a partial
  bundle reference. The route-sensitive cases check the prefetch phase and the root prefetch metric.
- Four counterfactual runs failed on the prefetched route as expected. Removing admission selected a record
  from the wrong arm. Skipping compaction repeated a key across pages. Bypassing the mixed natural sort changed
  the overlap and segment winners. Removing the reference validity, variant and bundle rules changed the three
  corresponding discount orders. The four restored sources passed the targeted rerun.
- The price and histogram gate recorded 3,304 tests, zero failures or errors and two skips.
- The full reactor recorded 41,566 tests, zero assertion failures, 33 errors and 70 skips. The errors came from
  the `SortableAttributeCompoundNameClashTest` fixture, which the reflection-chain validation added on `dev`
  rejected during schema setup. The class also failed on `dev` itself. PR #2251 fixes the fixture.
  An isolated run reproduced the same 33 errors. Both price ordering classes passed in the full run.

## Consequences & open follow-ups

- **Cache hits retain admitting-arm order.** Restored ancestors of the arms and selling sources re-evaluate their
  children when sorting needs admission. Eligible price sources and off-path subtrees still come from the cache.
  A restored selling source already holds the bitmap and record state needed by the lookup, so replay ends there.
  See [formula cache redesign](2026-11-14-formula-cache-redesign.md).

- **Outside the fence the old order remains.** Negated price paths (including a cancelled double negation) and
  price constraints in an enclosing conjunction use flattened lookup order. Fixing them needs provenance carried
  through Boolean rewrites, and precedence resolved jointly for outer and local price contexts.
- **The price histogram still mixes arms.** It uses the generic collector, so an index-route `priceHistogram` over
  the issue's filter counts records from arms that did not admit the entity (a probe reported a minimum of 5 where
  the admitting arms give 20). Sorting was fixed; the histogram was not.
- **A nested price conjunction with a range omits eligible matches** on the base and on `dev`. This is a filtering
  defect independent of sorting.
- **Exact parity for ambiguous legacy dated references is deferred.** The index can select a duplicate by
  encounter order or by binary search over the complete reference array. Current write validation prevents
  new overlaps. With older persisted overlaps the entire prefetch ordering invocation uses the existing chain
  before consuming any keys.
- **Order without a price-list priority is not fixed.** A currency-only arm, or price ordering with no price lists
  at all, makes the index route enumerate price-list indexes in an order that can change between JVM runs, so the
  price an entity sorts by can change too. This exists on the base and is outside this fix.

## Timeline

- **2026-12-07** — reported
- **2026-12-08** — first implementation rejected after review (five regressions against the base); narrowed
  implementation with the fence and memoized-only arm reads; `dev` merged, where only the arm whose price context
  matches the request's keeps a prefetch alternative; PR #2244 opened
- **2026-12-09** — extended admitting-arm selection to mixed-context collection prefetch order, including variant
  and bundle discount references.
