---
title: A prefetched price filter is offered only when the entity body can evaluate the constraint's own criteria
date: 2026-12-06
updated: 2026-12-06 22:40
status: accepted
kind: fix
issues: [2196, 2213, 2216]
prs: [2197]
areas:
  - evita_engine/src/main/java/io/evitadb/core/query/filter/translator/price
  - evita_engine/src/main/java/io/evitadb/core/query/filter/translator/price/alternative/SellingPriceAvailableBitmapFilter.java
  - evita_api/src/main/java/io/evitadb/api/requestResponse/EvitaRequest.java
supersedes: []
superseded-by: []
relates: []
---

# A prefetched price filter is offered only when the entity body can evaluate the constraint's own criteria

In collection queries, `priceInPriceLists`, `priceValidIn`, `priceBetween` and `priceInCurrency` can answer on
prefetched entity bodies instead of the price index (a `SelectionFormula` with `SellingPriceAvailableBitmapFilter`).
The body evaluates prices through the decorator's price predicate and price-for-sale context, which are built from
the **request-wide** price lists, currency and validity. The planner now offers the body alternative only when that
request-wide view equals what the constraint itself asks for; otherwise the price index answers.

## Why

The planner picks the index or the prefetch route by estimated cost, so both routes must return the same keys,
order, page and price histogram. `EvitaRequest` resolves one price-list priority, one currency and one validity
moment from the whole filter. A constraint in one `or` branch therefore ran on the body with the price lists,
currency or validity of another branch, and the prefetch route dropped entities the index returned. The same
request-wide view broke three further cases on the currency filter:

- a read-only session's heap entity cache can hand back a body whose price predicate an earlier request built;
- `priceContentAll()` makes the body show prices in every currency, and the currency alternative did not check
  currency itself;
- the currency alternative emits membership without price records, so `priceNatural`, `priceDiscount` and the price
  histogram lost the records the index formula provides.

Each case is a reproduction test in `PrefetchedPriceFilteringFunctionalTest` that fails on the prefetch route only.

### Previous state

`isSellingPricePrefetchPossible(filterByVisitor)` offered the list, validity and range alternatives whenever prefetch
was possible, the decorators carried the request's predicate and the request had a selling-price context. The
currency alternative was offered whenever prefetch was possible, as it had been since the first release, and matched
any visible indexed price.

## Options considered

### Option A — Narrow eligibility to criteria the body evaluates faithfully (chosen)

- List, validity and range alternatives: the constraint's own price lists, currency and validity moment must equal
  the request-wide selling-price context (`isSellingPricePrefetchPossible(visitor, priceLists, currency, validIn)`,
  `EvitaRequest#matchesRequiredPriceValidity`).
- Currency alternative (`PriceInCurrencyTranslator#isCurrencyPrefetchPossible`): no selling-price context, no
  validity moment, decorators carrying the request's predicate, no price histogram and no price or discount
  ordering; the filter checks the constraint's own currency.

- **Pros:** keeps the body alternative wherever it is correct, including the common single-context query; every
  condition is a planning-time check.
- **Cons:** five conditions on the currency alternative; a new reader of price records would need another one.

### Option B — Remove the currency alternative (declined)

Answer `priceInCurrency` in collection queries from the price index always.

- **Pros:** removes the heap-cache, `priceContentAll()` and price-record cases at once, with no conditions to keep.
- **Cons:** a currency filter without price lists can no longer skip the union of the currency's price indexes for a
  small prefetched candidate set (not measured).
- **Rejected because:** the shortcut is correct under conditions that are cheap to state and test, and keeping it
  avoids a performance change in a bug-fix release. Revisit if another divergence needs a sixth condition.

### Option C — Evaluate each branch on the body with its own criteria (declined for collection queries)

Give the body filter the constraint's own lists, currency and validity and select among the entity's stored prices
independently of the decorator's predicate.

- **Pros:** keeps the alternative for `or` branches with different criteria.
- **Cons:** a second price selection on the body, independent of the decorator's visibility and of its cached price
  for sale.
- **Rejected because:** collection queries have the price index as an exact fallback, so refusing costs only the
  shortcut. Catalog-wide queries have no index route; they need this option and track it in #2214.

## Decision

**Chosen: Option A.** It restores route parity with the smallest change to what the planner can choose, and leaves
the single-context case, which most price queries are, on the prefetch route. Option C becomes the better choice for
collection queries if the per-branch body selection built for #2214 is cheap enough to share.

## Key technical details

- A body alternative for a price constraint is correct only if the body evaluates **the constraint's** criteria.
  The decorator's predicate and price-for-sale context are request-wide; any new alternative must compare its local
  criteria with them, or check them itself as the currency filter now does for currency.
- `isSellingPricePrefetchPossible` compares the local currency and lists with the request's even though, today, a
  non-null local value always equals the resolved request value (prefetch is planned only for the root filter, and
  `EvitaRequest` resolves at most one list constraint and one currency). The comparison states the contract at the
  site; it is not dead code.
- `EvitaRequest#matchesRequiredPriceValidity` never throws; `getRequiresPriceValidIn` still throws on conflicting
  moments.
- `prefetchedDecoratorsCarryRequestPricePredicate` (heap entity cache in read-only sessions) guards every price
  alternative, the currency one included.
- A consumer that reads price records from the filter formula (`priceNatural`, `priceDiscount`, price histogram)
  needs the index formula unless the alternative emits records; the currency alternative emits none.

## Verification

`PrefetchedPriceFilteringFunctionalTest` runs each query with `debug(PREFER_INDEX_SCAN)` and
`debug(PREFER_PREFETCHING)` and checks plan telemetry before comparing results. Each guard has a test that fails on
the prefetch route when that guard is removed:

| Case | Index route | Prefetch route before the fix |
| --- | --- | --- |
| price lists from another `or` branch | `[1, 6]` | `[1]` |
| currency from another branch | `[2, 3]` | `[2]` |
| validity from another branch | `[4, 5]` | `[5]` |
| currency-only branch next to another branch's lists | `[1, 5]` | `[5]` |
| currency-only branch next to another branch's validity | `[4, 5]` | `[5]` |
| price-list branch next to another branch's validity | `[4, 5]` | `[5]` (guard removed) |
| heap-cached body, EUR-only product, CZK query | `[]` | `[3]` |
| heap-cached body, CZK product cached without EUR price | `[4]` | `[]` |
| `priceContentAll()`, currency filter | `[2]` | `[2, 3]` |
| `priceContentAll()`, currency filter under `not` | `[3, 5]` | `[5]` |
| `priceNatural(DESC)`, first page | `[5]` | `[4]` |
| `priceDiscount(DESC, basic)` segment, first page | `[5]` | `[1]` |
| price histogram over currency matches | count 2 | absent |

The class runs 48 tests; the 60-class price gate runs 1,676 tests, 1,675 green and one pre-existing skip.

## Consequences & open follow-ups

- **Catalog-wide queries** evaluate price constraints only on bodies and still apply the request-wide context to
  every `or` branch: #2214 (2026.4).
- **An ambiguous request-wide price context** (two `priceInPriceLists`, conflicting currencies or moments) can still
  reach the prefetch route, through the currency alternative or another body alternative, and the internal body fetch
  builds the price predicate through the strict accessors, which throw. Suspected, not reproduced.
- **Hierarchy statistics with `WITHOUT_USER_FILTER`** may count only the prefetched entities when the primary-key
  restriction sits inside `userFilter`, because the stripped statistics base keeps the body alternative. Applies to
  every `SelectionFormula`, not only prices. Suspected, not reproduced.
- **#1963** removes the heap entity cache; its prefetched price filters carry the same eligibility rules without the
  heap-cache guard.

## Related work

- PR #2179 aligns price **selection** on the two routes (indexed precision, bundles, ordering by the filter's
  records); this record covers when the body alternative may be **offered** at all.

## Timeline

- **2026-12-05** — `or`-branch divergences found while reviewing the prefetched price filters (#2196)
- **2026-12-06** — currency-only, heap-cache (#2213), `priceContentAll()` and price-record (#2216) cases proven and
  fixed in PR #2197
