---
title: Entities report prices at full precision and both query routes select at indexed precision
date: 2026-12-04
updated: 2026-12-05 17:46
status: accepted
kind: fix
issues: []
prs: [2179]
areas:
  - evita_api/src/main/java/io/evitadb/api/requestResponse/data/PricesContract.java
  - evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceForSaleContextWithCachedResult.java
  - evita_engine/src/main/java/io/evitadb/core/query/filter/translator/price
  - evita_engine/src/main/java/io/evitadb/core/query/sort/price
  - evita_engine/src/main/java/io/evitadb/core/query/response/ServerEntityDecorator.java
  - evita_engine/src/main/java/io/evitadb/core/query/algebra/price
supersedes: []
superseded-by: []
relates: []
---

# Entities report prices at full precision and both query routes select at indexed precision

Entities select their selling price, accompanying prices and range bounds at full stored precision. Query filtering,
ordering and price histograms use index-equivalent price selection on both the prefetch and price index routes.

## Why

The planner chooses routes by estimated cost. A query should return the same rows, order and histogram on either
route. The index represents amounts as integers at the schema's `indexedPricePlaces`. Catalogs can store more
decimal places than they index, for example when they derive net prices from gross amounts and VAT. The selling
price the entity reports is the customer's payable quote, so comparing rounded amounts there can select a more
expensive stored price.

### Previous state

The prefetch route initially rounded the entity's full-precision selection for `priceBetween` and compared exact
decimals for `priceNatural` and `priceDiscount`. The `LOWEST_PRICE` histogram still read the index's variant
observations. The branch then aligned the routes by comparing at indexed precision for both engine decisions and
entity reporting.

## Options considered

### Option A — Full-precision entity reporting and index-equivalent engine selection (chosen)

Use the same selection algorithm at each caller's precision. The prefetch filter emits indexed records for
ordering and histograms. The price sorters reuse the filter's indexed selling-price selection. Response assembly
creates a fresh context that selects at full stored precision.

- **Pros** Preserves the payable quote and keeps both engine routes aligned. Existing prefetch eligibility applies.
- **Cons** A prefetched entity whose response reports a selling price requires one indexed selection for
  filtering and sorting and one full-precision selection for reporting.

### Option B — Select the entity's selling price at indexed precision (declined)

- **Pros** Entity reporting and query execution share a selection at the same precision.
- **Cons** The price ID can decide between stored amounts that differ below the indexed precision.
- **Rejected because** Johnny decided on 2026-12-05 that the reported selling price must use full precision.
  Catalogs configured with too few indexed places would otherwise charge customers a different stored price.
  This option would require a change to the payable-price contract.

### Option C — Separate query-side selection with index fallback for uncertain query shapes (declined)

The first engine-side implementation reconstructed representatives by priority, rounded amount and price ID.
It routed validity queries with legacy overlapping quote windows and queries without explicit currency or
price-list priority to the index. The former can expose several eligible quotes from one list. The latter can
span several index keys.

- **Pros** Leaves entity reporting and its API intact.
- **Cons** Common query shapes lose the prefetch route.
- **Rejected because** Losing prefetch performance on common query shapes was too costly to cover legacy
  overlapping windows, which current writes cannot create. The chosen design reuses
  `PricesContract#computeInternal` and retains every query shape's existing prefetch eligibility. Revisit this
  option if overlapping validity windows become creatable again.

### Option D — Round only the bundle sum (declined)

Round the bundle components before summing and keep comparing ordinary and variant prices as stored decimals.

- **Pros** Corrects bundle totals with a small change.
- **Cons** Sub-precision ties can still cause different selections on the two routes.
- **Rejected because** Ordinary products and variants can still differ in filter results, order or histogram
  buckets. Fixing only the bundle sum would require accepting those route differences.

## Decision

**Chosen Option A.** The precision is explicit at the boundary between engine selection and entity reporting.
A shared computation keeps the existing selection rules and prefetch eligibility. The cache reuses a result
within its context at the same precision.

## Key technical details

- `PricesContract#computeInternal` compares at the caller's precision. The engine compares indexed amounts,
  then price ID and, for tied variants, inner record ID. A bundle's indexed total sums its individually indexed
  components. Entity methods and the public static calculators compare stored decimals.
- `ServerEntityDecorator#getIndexedPriceForSale` supplies the schema precision. The prefetch filter observes
  variant representatives in the selection pass and emits index-equivalent records for sorting and histograms.
  Discount ordering also selects its reference components at indexed precision.
- `PriceForSaleContextWithCachedResult` holds one computation keyed by comparison precision. A request at a
  different precision replaces the entry. The filter populates the indexed entry and emits the indexed
  selling-price record. The price sorters reuse the record or cached selection for the selling price.
  Bundle discount ordering also selects selling and reference components in its own traversal. The gRPC
  client seed carries the assembled full-precision result for reporting.
- `EntityCollection#enrichEntityInternal` can retain the prefetch price predicate when the response requests
  the same price content. Response assembly calls `limitEntityInternal` after enrichment and constructs a
  narrowing predicate. The reported selling price is first computed in that predicate’s fresh context.

## Verification

- A temporary counter measured one indexed selection during filtering and one full-precision selection
  during response reads for each of three prefetched entities per query. Both two-place and four-place
  stored amounts indexed at two places produced the same counts. The filter and price sorters now share
  the indexed selling-price selection. Previously the filter selected without populating the cache, so
  sorting and response reporting each made a separate selling-price selection.
- The cache tests verify reuse at the same precision, and that neither precision is answered from the other's
  selection, also when calls alternate on one context. The assembled full-precision result survives an
  interleaved indexed call, and neither it nor the gRPC seed ever answers one. Running the engine selection
  temporarily at full precision reproduced 11 route-parity assertion failures.
- The final targeted gate recorded 2,636 tests across 86 classes, with zero failures, zero errors and three
  skips. All nine full-precision regression cases passed: the embedded API on both routes, the Java gRPC
  client, REST, GraphQL and the route precondition the external-API cases rely on.
  The whole-reactor test compile succeeded for all 33 projects.

## Consequences & open follow-ups

- In a sub-precision tie, a product may be filtered or sorted by another price than the entity reports.
  This applies on both engine routes.
- Legacy overlapping validity windows can still produce different representatives for a validity query.
  See Option C.
- Bundles with different tax rates still fail on both routes. See issue #2187.
- Existing engine differences outside this decision include integer overflow near the indexed discount limit
  and queries with a currency constraint outside an `or` whose other branch admits entities by primary key.

## Timeline

- **2026-12-04** — Bundle rounding corrected on the prefetch route and parity work extended to tied prices.
- **2026-12-05** — Full-precision entity reporting chosen alongside index-equivalent engine selection.
