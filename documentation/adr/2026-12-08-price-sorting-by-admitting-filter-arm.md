---
title: Index-route price sorting takes prices from the admitting `or` arm, only where computed filter results prove it
date: 2026-12-08
updated: 2026-12-09 15:07
status: accepted
kind: fix
issues: [2228]
prs: [2244]
areas:
  - evita_engine/src/main/java/io/evitadb/core/query/sort/price
  - evita_engine/src/main/java/io/evitadb/core/query/filter/FilterByVisitor.java
supersedes: []
superseded-by: []
relates: [2026-08-24-price-histogram-per-accessor-granularity, 2026-12-04-price-selection-at-indexed-precision]
---

# Index-route price sorting takes prices from the admitting `or` arm, only where computed filter results prove it

When a filter has `or` arms with different price constraints, the index route sorted every entity by whichever
price accessor first had a record for it, and `priceDiscount` read reference prices through all arms' lookups at
once. An entity could therefore be sorted by a selling price its own arm rejects, or get a discount from a
reference price that only another arm's looser validity allows. Now each price source on the index route is
constrained to the keys its enclosing arms admitted. The discount reads references separately for each source,
with that source's currency and validity. This applies only to filter shapes where the admitting arm can be read
from results the filter already computed. Every other shape, and the prefetch route, sorts exactly as before.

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

## Options considered

### Option A: admitting-arm selection inside a provable fence (chosen)

On the index route, a price source is constrained to the keys its enclosing arms admitted, read from the arms'
memoized results. Branch-aware selection applies only when every price context sits below an `or` reached through
conjunctions, no conjunction pairs a price context of its own with a deeper priced `or`, and the original filter
negates no price constraint. Anything else falls back to the flattened lookup order of the base. The prefetch
route keeps its direct comparators.

- **Pros:** the issue's cases are fixed on the index route. Every query outside the fence sorts exactly as before,
  and no formula is computed that filtering skipped.
- **Cons:** negated price paths and price contexts in an enclosing conjunction keep the old flattened order.

### Option B: admitting-arm selection everywhere, on both routes (declined)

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

- **Rejected because:** each regression came from work the fix did not need. The prefetch route already sorted
  the issue's cases correctly with its own comparators. Shapes whose provenance cannot be proven cannot be made
  correct by tracing more of them. Revisit only if arm provenance is carried through the planner's Boolean
  rewrites.

## Decision

**Chosen: Option A.** The base is the oracle outside the fence: a query the fix cannot prove sorts as it did
before, so the change can only remove wrong answers. Inside the fence the sort reads results the filter has already
produced, so it adds no filtering work. Option B would become viable only with Boolean provenance that survives the
set-difference rewrite and joint precedence rules for enclosing and local price contexts.

## Key technical details

- **`PriceSortingSources`** (`core/query/sort/price`) walks the filter once, in filter-tree order, and collects the
  selling-price accessors, the price envelopes and, for each source, its chain of enclosing `or` arms. The
  natural sort uses the same single walk as before; discount sorting now uses one walk instead of two.
- **Memoized results only.** `Source#hasComputedPriceFilter` and the arm walk read `Formula#getMemoizedResult()`
  from the outer arm inward. An empty outer arm prunes its subtree. An arm or delegate whose result is not
  available selects the flattened lookup for the whole sort, so sorting never computes a formula filtering skipped.
- **Negation is recorded at translation time.** `FilterByVisitor#hasNegatedPriceConstraint` notes a price
  constraint under `not` before the planner can cancel a double negation, so `not(not(price...))` still falls
  back. Detecting it from the formula tree would miss that case.
- **Prefetch alternative.** Under default planning, a price constraint with a prefetch alternative is wrapped in a
  `SelectionFormula`, and on the index route its delegate supplies the prices. Discovery reads through it (and a
  `PriceBetweenFormula` range marker) to the envelope and keeps the selection as the accessor.
- **Discount pairing.** After compaction to one selling record per entity, the discount comparator groups the keys
  by the source that supplied the record and reads references per group through that source's reference formula.
  Keys without an eligible reference go to the next sorter.
- **Common path** (one price context, no `or`): no new allocation, no bitmap read and no per-entity pass; one
  extra call on the selling-price path and one in discount initialization.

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

## Consequences & open follow-ups

- **Outside the fence the old order remains.** Negated price paths (including a cancelled double negation) and
  price constraints in an enclosing conjunction use flattened lookup order. Fixing them needs provenance carried
  through Boolean rewrites, and precedence resolved jointly for outer and local price contexts.
- **The price histogram still mixes arms.** It uses the generic collector, so an index-route `priceHistogram` over
  the issue's filter counts records from arms that did not admit the entity (a probe reported a minimum of 5 where
  the admitting arms give 20). Sorting was fixed; the histogram was not.
- **A nested price conjunction with a range omits eligible matches** on the base and on `dev`. This is a filtering
  defect independent of sorting.
- **A three-arm discount on the prefetch route throws.** On `dev`, `priceDiscount` over arms with a dated, an
  undated and a dated price context throws `ContextMissingException` on the prefetch route, so the test of the
  repeated context runs on the index route only.
- **Order without a price-list priority is not fixed.** A currency-only arm, or price ordering with no price lists
  at all, makes the index route enumerate price-list indexes in an order that can change between JVM runs, so the
  price an entity sorts by can change too. This exists on the base and is outside this fix.

## Timeline

- **2026-12-07** — reported
- **2026-12-08** — first implementation rejected after review (five regressions against the base); narrowed
  implementation with the fence and memoized-only arm reads; `dev` merged, where only the arm whose price context
  matches the request's keeps a prefetch alternative; PR #2244 opened
