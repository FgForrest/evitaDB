---
title: Prices compete at the schema's indexed precision on every route, and prefetch eligibility is not narrowed to reach parity
date: 2026-12-04
updated: 2026-12-05 12:40
status: accepted
kind: fix
issues: []
prs: [2179]
areas:
  - evita_api/src/main/java/io/evitadb/api/requestResponse/data/PricesContract.java
  - evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceForSaleContextWithCachedResult.java
  - evita_engine/src/main/java/io/evitadb/core/query/filter/translator/price
  - evita_engine/src/main/java/io/evitadb/core/query/sort/price
  - evita_engine/src/main/java/io/evitadb/core/query/algebra/prefetch
  - evita_engine/src/main/java/io/evitadb/core/query/algebra/price
supersedes: []
superseded-by: []
relates: []
---

# Prices compete at the schema's indexed precision on every route, and prefetch eligibility is not narrowed to reach parity

A query that filters, orders or builds a price histogram now gets the same answer whether the planner filters
prefetched entity bodies or uses the price index. Prices that compete for the price for sale are compared at the
schema's `indexedPricePlaces` (half up), then by price ID. `LOWEST_PRICE` representatives are compared the same way
and then by inner record ID. A `SUM` bundle adds its individually rounded components. The entity applies the same
rule, so `getPriceForSale()` shows the price the index chose. Only the choice is rounded: every fetched price keeps
its stored amount, and a `SUM` price is the exact decimal sum of its parts.

## Why

The planner chooses between the two routes by estimated cost, so a query must not depend on which one it takes.
The index stores amounts as integers at `indexedPricePlaces` and picks the representative of a price list by rounded
net amount, then price ID (`EntityPrices.WITHOUT_TAX_COMPARATOR`). The prefetch route used the entity's own
price-for-sale selection, which compared full decimals. Catalogs routinely store prices to more places than they
index: net prices derived from a gross price and a VAT rate carry six places, and the regression fixture indexes two.
Two prices that tie at the indexed precision but differ in the fourth place were then chosen differently by the two
routes, and a `SUM` bundle was rounded once as a whole instead of per component. The result was a different
`priceBetween` membership, order or histogram bucket for the same query, depending on the plan.

### Previous state

The prefetch route took the entity's decimal selection and rounded only the selected result for `priceBetween`.
`priceNatural` and `priceDiscount` on prefetched entities ran decimal comparators of their own. For `LOWEST_PRICE`
the histogram still read the index's observations even when the bodies were prefetched.

## Options considered

### Option A — the entity selects at the indexed precision (chosen)

`PricesContract` compares competing prices at the indexed precision, then by price ID, exactly as the index does. The
prefetch filter reuses the entity's choice, converts it to the index's integer record and hands that record to the
sorters and the histogram.

- **Pros:** one selection rule for the index, the prefetch route and the fetched entity; the prefetch route needs no
  selection of its own; no query loses the prefetch route.
- **Cons:** `getPriceForSale()` changes in ties below the indexed precision; the public price-for-sale methods need
  the precision as a parameter, so the 2026.2 signatures stay as deprecated overloads; any client that computes the
  price for sale itself must apply the same rule.

### Option B — a separate query-side selection, with the uncertain cases routed to the index (declined)

The first implementation left the entity untouched and built an engine-side selection that chose each candidate's
representative by priority, rounded amount and price ID. A typed validity query can see several eligible prices in
one price list when legacy data holds overlapping validity windows, and a query without an explicit currency or
price-list priority reads several index keys. That selection could not reconstruct either case, so it sent both kinds
of query to the index.

- **Pros:** no change to the entity API or to the price a client sees.
- **Cons:** the fetched entity's price for sale can disagree with the price the query filtered and ordered by; whole
  query shapes lose the prefetch route.
- **Rejected because:** the maintainer refused to give up prefetch performance on common query shapes to cover legacy
  overlapping validity windows, which can no longer be created. Revisit only if such data becomes creatable again.
  Independently of this decision, PR #2189 gives a collection query a prefetch price alternative only when the
  request names a currency and a price list, so a query without them no longer reaches the prefetch route anyway;
  of the two cases, only the typed validity queries would still lose it under Option B.

### Option C — round only the bundle sum and accept the remaining tie (declined)

The first commit of the pull request rounded bundle components before summing and left the entity's decimal choice
alone.

- **Pros:** small, no API change.
- **Cons:** the tie below the indexed precision still makes the routes disagree.
- **Rejected because:** the remaining divergence is the same defect in a rarer shape, and closing it at the entity
  costs one comparison rule.

## Decision

**Chosen: Option A.** It is the only option where the index, the prefetch route and the fetched entity share one
rule, and it leaves the conditions for offering the prefetch route unchanged. It would lose to a query-side selection
only if the entity had to report the decimally lowest price even when the index chose another one.

## Key technical details

- `PricesContract#computeInternal`: `winsWithinPriceList` and `isBetterPriceForSaleCandidate` go through
  `compareAtIndexedPrecision`, which rounds only an amount whose scale exceeds the precision.
  `Integer.MAX_VALUE` as the precision means a plain decimal comparison; the deprecated 2026.2 overloads pass it.
- `EntityContract#getIndexedPricePlaces()` supplies the precision from the entity schema. Standalone `Prices` and its
  builders supply it from their own schema. `PriceForSaleContextWithCachedResult` keys cached results by precision,
  and the gRPC `EntityConverter` seeds the client's cache with the result the server computed.
- `SellingPriceAvailableBitmapFilter` emits the index's record shape: `PricePredicate#toIndexedPrice` converts with
  the index's rounding, a `SUM` record adds rounded components and keys a component without an inner record ID as 0.
  `ServerEntityDecorator#setPrefetchedSellingPriceRecord` carries the emitted record to `priceNatural` and
  `priceDiscount`. Under `or`/`not` the sorters first check the entity's membership in the prefetch filter, because
  the entity may have matched through another branch.
- The index side is unchanged; only the JavaDoc of `EntityPrices` and `LowestPriceTerminationFormula` now states
  the shared rule.
- Looks like a bug, is not one: the deprecated overloads still compare full decimals, so a caller on the old
  signature keeps the old choice in sub-precision ties.

## Verification

- `PrefetchedPriceParityFunctionalTest` compares both routes for `NONE`, `LOWEST_PRICE` and `SUM`, with and without a
  validity moment: filter membership, `priceNatural`, `priceDiscount`, the histogram with its relaxed baseline, and
  full-precision fetched prices. `PrefetchedBundlePriceRoundingFunctionalTest` covers bundle bounds and the histogram.
  The existing `LowestPriceTieOrderingFunctionalTest` passed 11 of 11 unchanged.
- Full functional gate on 2026-12-05: 40,867 tests, 0 failures. The release-upgrade classes, which need generated
  fixtures, and two load-sensitive classes that errored in the full run passed 444 of 444 when rerun.

## Consequences & open follow-ups

- A product's `getPriceForSale()` changes only when two candidate prices differ below the indexed precision; it then
  shows the price the index chose.
- **Suspected, not proven:** the C# client was not checked. If it computes the price for sale itself instead of
  reading the server's result, it keeps the old choice in such ties until it applies the same rule.
- Legacy entities with overlapping validity windows in one price list can still choose a different representative
  for a validity moment on the two routes. Deliberately not handled; see Option B.
- A `SUM` bundle whose components have different tax rates throws on both routes: #2187, outside this change.
- Found on the way, not filed, and present on `dev` too: an indexed discount difference near the integer limit
  wraps to -1, the value the index uses for a missing reference, so the two routes still order such a product
  differently; and a currency constraint outside an `or` whose other branch admits entities by primary key loses or
  misorders rows.

## Timeline

- **2026-12-04** — bundle rounding fixed on the prefetch route; full parity requested; the query-side selection
  (Option B) rejected; the entity tie at the indexed precision chosen.
- **2026-12-05** — gated, pull request #2179 updated; `dev` merged in after PR #2189 (its prefetch price filter
  checks a prefetched entity without a price context against the constraint's own lists, currency and validity).
