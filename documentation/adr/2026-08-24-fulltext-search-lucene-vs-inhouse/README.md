---
title: Prototype an in-house fulltext core over evitaDB's bitmap algebra instead of integrating Lucene
date: 2026-08-24
updated: 2026-12-18 07:30
status: partially-implemented
kind: feature
issues: [258, 1454]
prs: [1453, 1483, 1647, 1704, 1833, 2136, 2157]
areas: [
  evita_engine, evita_api, evita_query, evita_store, evita_external_api, evita_engine/index/trigram,
  evita_engine/index/fulltext, evita_roaring_bitmap, evita_engine/core/query, evita_engine/core/metric,
  evita_engine/core/catalog, evita_external_api/evita_external_api_grpc, evita_external_api/evita_external_api_graphql,
  evita_external_api/evita_external_api_rest
]
supersedes: []
superseded-by: []
relates: [
  2026-07-07-roaring-bitmap-vendoring,
  2026-07-10-more-optimized-data-structures,
  2026-08-01-bplustree-cursor-free-insert-path,
  2026-07-27-write-path-performance-tuning,
  2026-08-31-trigram-query-path-optimization,
  2026-08-31-front-coded-column-stores-wtf8,
  2026-09-10-simd-vector-api-feasibility,
  2026-09-08-jdk21-safe-modernization,
  2026-09-10-jdk21-virtual-threads-and-scoped-values,
  2026-10-05-schema-changes-never-refused-dormant-accelerator,
  2026-09-04-millisecond-temporal-precision,
  2026-10-27-string-attribute-normalization,
  2026-09-08-warm-up-invalid-schema-refuses-to-publish,
  2026-12-01-query-telemetry-parts-as-child-constraints,
  2026-11-14-formula-cache-redesign,
  2026-08-19-per-schema-capability-usage-statistics,
]
---

# Fulltext search in evitaDB: an in-house core over the bitmap algebra, not a Lucene integration

Issue #258 asks for fulltext search in evitaDB. The obvious answer — embed Apache Lucene — was
examined first and declined; the research recommends building a fulltext core on evitaDB's own
bitmap algebra, taking from Lucene only the two parts that are genuinely hard and genuinely
separable (linguistic analysis and the Levenshtein automaton) as an ordinary Maven dependency.

**The fulltext core and its query path are implemented at `9fc9ad3ae9` (draft PR #1833).**
`textMatches` produces the membership bitmap from selected searchable places, and `relevanceText()` orders
the filtered entities using the scores from those searches. Schema settings, queries and query diagnostics
have Java, gRPC, GraphQL and REST surfaces. The separate analyzer walkthrough is available through Java and
gRPC. Promotion, the suggester, semantic search and reindexing remain open.

P8 — the trigram substring
index of issue [#1454](https://github.com/FgForrest/evitaDB/issues/1454), a sub-issue of #258 — shipped
in full: an opt-in per-attribute accelerator for literal `attributeContains` / `attributeEndsWith`,
deliberately targeted **before** P1 because its value does not depend on the fulltext gate and because
it path-finds the shared hard parts (a scoped schema capability with reindex refusal, an MVCC-safe id
allocator on the shared value tree, a new index component on the global index, the formula-cache
contract) at membership-only scale. This record captures the
reasoning, the design decisions that were settled along the way, what P8's implementation measured and
changed, and the numeric gate that decides whether the rest proceeds — so that the options already
weighed are not re-proposed, and so that whoever starts the implementation knows which questions are
answered and which are deliberately still open.

## Why

evitaDB evaluates every query as set algebra over roaring bitmaps: the **complete** matching set is
produced first, and facet counts, histograms and paging are computed over it. Fulltext has to enter
that algebra as one more condition beside hierarchy, prices and facets — because "fulltext, facets,
prices and hierarchy in one query over one snapshot" is the combination customers choose evitaDB
for. A search engine that can only hand back a top-K cannot satisfy it: how many of those K survive
the mandatory filters (price lists, currency, validity, stock, scope) is not knowable in advance,
and facet counts computed from a top-K are simply wrong.

The constraint that makes the choice non-obvious is that this cuts against the intuition "fulltext
means Lucene". Lucene is excellent at what it was built for, and the parts of it we would actually
use are small; the parts we would pay for — its own storage, commit protocol, format compatibility
line, replication and internal document numbering — duplicate subsystems evitaDB already owns. The
integration price stays whole no matter how little of Lucene ends up being used.

The second driver is the pain of the existing solution. Fulltext at FG Forrest runs today on plain
Lucene inside the Edee CMS application server, with an e-commerce layer on top. Both were analysed
in full (see *Supporting material*) as the yardstick a new solution must not fall below. The finding
that matters: **most of the volume of today's solution is not searching**. It is a crawler, text
extraction from PDF and Office documents, and ninety-seven classes of an index-synchronisation
module — S3 distribution, index twins, locks, watermarks, upload validation, retries and
diagnostics. All of that exists because the index is not in the database.

Keeping the postings on the catalog snapshot removes that second commit boundary.
Each query can now count facets on the full filtered bitmap and apply weighted text ranking to the same entities.

### Previous state

Before #258, nothing in evitaDB indexed text. `attributeContains` / `attributeStartsWith` matched exact
substrings, case-sensitively, over NFD-normalised values — they searched characters, not words, and
they had no notion of relevance. The existing production fulltext therefore lived outside the
database entirely:

- A second copy of the data, built **from** evitaDB and maintained by a batch rewrite, with an N+1
  query per entity on the build path.
- All content except the title concatenated into a single flat text blob, so a match in the name,
  the meta description and the brand name are indistinguishable after indexing — field weighting is
  impossible for anything but the title.
- A language is a separate Lucene index, so searching two languages means two queries with
  incomparable scores.
- The filters that matter in an e-shop (availability, validity, category depth, price) are either
  baked into *membership* of the index at write time or applied after the search, in the
  application.
- A hard cap of 1000 hits, over which grouping and paging are then done in the application, yielding
  a response with two mutually inconsistent totals.

## Decisions taken

| Date | Decision | Why | Detail |
|------|----------|-----|--------|
| 2026-08-12 | Build the fulltext core on evitaDB's bitmap algebra; take linguistic analysis and the typo automaton from Lucene as a dependency | The full candidate set is a handicap for a Lucene integration and an entry assumption for the bitmap model; analysis is the one part of Lucene that is separable and expensive to rewrite | [`research.md`](research.md) §1–§4, [`management-summary.md`](management-summary.md) ch. 1, 3 |
| 2026-08-12 | Order results by a cascade of discrete criteria packed into one 64-bit composite, not by document BM25 | No corpus-wide statistics to maintain, deterministic across replicas, explainable ("three words of three, zero typos, match in the title"); e-commerce engines all do it this way | [`research.md`](research.md) §4.3, [`lucene/engine-comparison.md`](lucene/engine-comparison.md) |
| 2026-08-12 | Keep the impact of a (field, term, document) triple as one quantised byte computed at index time | Carries BM25's real signals (saturated term frequency, length normalisation) without corpus statistics, and keeps every ranking lane bounded per query — which is what makes a later threshold or normalisation cheap | [`research.md`](research.md) §4.2, [`prototypes/p1-index-core.md`](prototypes/p1-index-core.md) |
| 2026-08-12 | Do not index term positions; treat proximity and phrases as a re-rank over the top-K | Positions are the largest single cost in the index; Elasticsearch and OpenSearch ship `match_only_text`, which does exactly this in production | [`research.md`](research.md) §4.7, [`prototypes/p4-proximity-rerank.md`](prototypes/p4-proximity-rerank.md) |
| 2026-08-12 | Split configuration by the **cost of changing it**, not by topic: what changes stored tokens goes into the schema, what is read at ranking time is a hot-swap artefact | The only criterion the five engines examined agree on; grouping by topic is how Meilisearch's `typoTolerance` ended up with three free members and two that force a reindex | [`prototypes/schema-design.md`](prototypes/schema-design.md) §2, §8 |
| 2026-08-12 | Boost tables, synonym and entity dictionaries are named artefacts exchangeable by an API call, never schema | Ranking freshness must not cost a reindex; in the bitmap model boosts never touch the write path | [`research.md`](research.md) §4.6, [`prototypes/p7-rank-profiles-and-boost-channel.md`](prototypes/p7-rank-profiles-and-boost-channel.md) |
| 2026-08-12 | The relevance sorter reads the score from the filter formula through an accessor interface, copying the `FilteredPricesSorter` two-phase pattern | The only established shape in the engine for sharing state between filtering and ordering; inventing a second one would be a new precedent for no gain | [`prototypes/query-design.md`](prototypes/query-design.md) §9.1–§9.3 |
| 2026-08-14 | Field weights live in `orderBy` as children of `relevance()`, field selection stays in the filter | Weights change the order, not the match set — the dividing line the language already enforces; the computational need for the filter formula to know them is solved by plumbing, not by syntax | [`prototypes/query-design.md`](prototypes/query-design.md) §4.2, §9.7 |
| 2026-08-14 | Rank profiles are not a separate mechanism — they are ordinary query profiles from issue [#12](https://github.com/FgForrest/evitaDB/issues/12) whose rules insert children into `relevance()` | One notion of "profile" instead of two; removes the profile registry from F1's scope and makes extraction from the query console a copy-paste | [`prototypes/query-design.md`](prototypes/query-design.md) §6.5 |
| 2026-08-14 | Suggest is a `require` constraint of an ordinary query, not a session method | A rich autocomplete (suggestions + product preview + recognized facets) is one round trip that way and two with a dedicated method; no engine has a dedicated suggest API — the only one that had it removed it | [`prototypes/query-design.md`](prototypes/query-design.md) §10.2–§10.4 |
| 2026-08-14 | Adaptive relaxation of the fulltext condition uses a targeted lower limit `N` and drops terms by **selectivity**, never by position; it is strictly opt-in | evitaDB always computes the full match set, so unconditional loosening would poison facets and histograms; and "drop the last word" fails on Czech head-final phrases, on RTL and on CJK segmentation | [`prototypes/query-design.md`](prototypes/query-design.md) Q16, §4.2 |
| 2026-08-14 | The engine annotates recognized **facets** only — deterministic dictionary hits that map onto a primitive the engine already has | A narrower name states the contract; interval and spatial intents are grammar or inference over the query text and belong to the client layer above the engine | [`prototypes/query-design.md`](prototypes/query-design.md) §8.3, [`prototypes/schema-design.md`](prototypes/schema-design.md) §6.9 |
| 2026-08-14 | Master/variant grouping is **not** part of fulltext; it belongs to the general issue [#17](https://github.com/FgForrest/evitaDB/issues/17) | It is an orthogonal engine capability composable with any query; the fulltext query API gets no grouping primitive | the internal e-commerce layer analysis, §5.5 |
| 2026-08-12 | Order the prototypes P5 → P1 → P2 and put a numeric decision gate after them | The biggest risks (memory, scan latency, the write-path tax) fall first, and the prototypes build the final structures, so the gate also calibrates the estimate for the rest | [`management-summary.md`](management-summary.md) ch. 4 |
| 2026-08-24 | Target the P8 trigram substring index before P1, with its offline analyzer as phase 0; P5 may run in parallel (disjoint scopes) | P8's value is independent of the fulltext gate (it fixes today's naive `contains`/`endsWith` and carries [#545](https://github.com/FgForrest/evitaDB/issues/545) regardless of the gate's outcome), it path-finds the shared hard parts — a new persisted index component, the scoped schema flag with reindex refusal, an MVCC-safe allocator, the formula-cache contract — at membership-only scale, and it closes P1's Q6 and Q7 before P1/P2 hit them | [`prototypes/p8-trigram-substring-index.md`](prototypes/p8-trigram-substring-index.md) §33–§34 |
| 2026-08-25 | SUBSTRING ships as an additive **capability of `filterable(...)`**, not as a sibling schema flag | It makes substring-without-filterable unrepresentable, following the `unique(AttributeUniquenessType)` precedent instead of minting a second axis over the same physical structure; every API mirror gains an optional field and old clients keep seeing `filterable: true` | `FilterIndexCapability` (`evita_api`), `SetAttributeSchemaFilterableMutation`; [`prototypes/schema-design.md`](prototypes/schema-design.md) §5.4 records why fulltext `searchable()` is deliberately **not** folded the same way. **Superseded by the 2026-08-31 row below** — the fold bound the capability to the wrong identifier |
| 2026-08-25 | Value ids are a lazy parallel column on the shared value tree: switching them **on** is refused on a populated tree, and switching them **off** there keeps the column instead of dropping it | The back-fill writes id columns into leaves that nothing marks dirty, so the ids never reach disk and a reload would disagree with what is in memory — in both directions. The refusal to attach is affordable because the capability is already refused on a non-empty collection, so the tree is empty whenever an attach happens; a withdrawal is legal at any time and cannot be refused, so the detach drops the CONSUMER and leaves the column standing (2026-09-02, see *Open items*) | `InvertedIndex#enableValueIds` / `#attachValueIdConsumer` / `#detachValueIdConsumer`; the two load premises in `AttributeIndexLoader` — the id column is all-or-nothing across a generation, and the root's high-water agrees with the pages about whether ids exist at all |
| 2026-08-26 | The value birth/death seam is a **sink threaded through the write call**, not a listener stored on the index | Every commit re-shells the inverted index, the attribute index and the global index, and the shared value tree is created lazily on first write — a stored listener needs re-binding at four separate points, and a missed re-bind stops maintenance with no symptom until a query silently under-reports. A parameter is compile-checked at every hop and holds no state that can go stale | `ValueLifecycleSink`, the sink-aware `InvertedIndex#addRecord` / `#removeRecord` overloads |
| 2026-08-26 | The posting store is a `TransactionalLongBPlusTree` — **overturning the spike's flat open-addressing table** | The spike measured the flat table at 1.1–1.6 ns/lookup, 40–60× a binary search over a sorted `long[]`, and it still lost: a published flat table is immutable, so one touched posting clones both spine arrays (`O(K)` per touched index per commit, ~1.5 MB at the largest measured `K`), which is exactly the large short-lived allocation this codebase moved its indexes onto B+ trees to escape. A pattern issues 2–15 lookups, so the whole probe penalty is under a microsecond against a query whose verification phase alone runs for tens to hundreds of microseconds | `TrigramPostingStore`; the spike's contrary measurement is [`prototypes/p8-trigram-substring-index.md`](prototypes/p8-trigram-substring-index.md) §35.2 |
| 2026-08-27 | **No persisted trigram format.** The index stays derived state, the rebuild is made bulk instead, and the duplicate global-index load is removed | The rebuild cost was the entire case for persisting, and it had been mis-costed: measured in tree order the incremental loop costs ~77 s on `article/title/cs`, and the catalog paid it twice (~154 s) because the global index was deserialized once serially and again inside the async task. An ordered-append bulk build does the same work in 4.0 s, once — after which a persisted form buys a second or two of catalog open and costs whole-posting rewrites on every commit forever | `TrigramPostingAccumulator`, `TrigramIndex#rebuildAll`, `Catalog` (the second read removed); the write-amplification numbers are under *Rejected outright* |
| 2026-08-29 | Reduced-index plans take **Shape P** — one verified global answer, ANDed with each target index's primary keys — and Shape Q is deferred | Shape P is not a new composition: `HierarchyOfReferenceTranslator` already runs exactly it in production over a memoised global formula, staleness tokens come out correct by construction, and the hoist has an existing home in `QueryPlanningContext#computeOnlyOnce`. Shape Q (cross into the reduced tree carrying *values*, probe by value) has a genuine per-index cost advantage and an exact precedent in `AttributeInSetTranslator`, but needs a new `InvertedIndex` accessor, a second typed memo and a hand-seeded token set — new surface justified by a measurement nobody has taken. Build P, measure it, let Q be earned | `AbstractAttributeStringSearchTranslator#resolveFromIndex` |
| 2026-08-29 | The gate prices against the **summed distinct-value count of the whole target set**, with an early exit | The trigram path displaces the scan over every index in the fan-out, not over any one of them: pricing against the global bucket count takes the accelerated path precisely where the scan is cheapest, and pricing against a single partition declines a wide fan-out that clears the floor by summation. Walking the target set in order to decide reads like a bug and is not — the worst case is one `getFilterIndex` plus one `getBucketCount` per index, strictly dominated by the per-index scan being decided against, which resolves those same filter indexes and then visits every bucket of every one of them | `TrigramSubstringSearch#accelerationThreshold`, `AbstractAttributeStringSearchTranslator#sumDistinctValuesUpTo` |
| 2026-08-29 | One hoisted global operand **per scope**, never one per query | A target set can span LIVE and ARCHIVED, and a `TrigramIndex` is hosted per `GlobalEntityIndex`, hence per scope. A single operand would intersect an archived reduced index's primary keys with the live global answer — a wrong answer, not a slow one. Pinned by a test whose two scopes hold disjoint primary-key ranges, so a cross-scope pairing collapses to empty rather than to something plausible | `AbstractAttributeStringSearchTranslator#hoistGlobalSubstringFormulas` |
| 2026-08-29 | `match` stays **outside** the per-query memo, and the scanned-value count stays **out of** the memo key | `computeOnlyOnce` stores and initialises a `@Nonnull Formula`, while `match` has three outcomes — declined, provably empty, real buckets — and "declined" has no `Formula` representation that is not already spoken for. The two halves are a matched pair: the memoised fold is a pure function of (trigram index, value tree, pattern, predicate) and the count only decides whether a caller gets far enough to ask for it, but moving `match` into the supplier would drag the *gate* inside a key that cannot tell two target sets apart, so a plan whose own gate declined would inherit the verdict of whichever plan was translated first. A cost gate whose answer depends on candidate ordering is worse than one occasionally paid twice | `AbstractAttributeStringSearchTranslator#createGlobalSubstringFormula`; the seam split that dissolves this is an open follow-up, below |
| 2026-08-30 | `REQUIRED_NARROWING_FACTOR` raised from **4 to 12** | The shipped 4 admitted a 15–25 % posting-width band where the accelerator ran 1.1–2.3× *slower* than the scan it replaced. The measured crossover is 9.5 % width at n = 100 000 **on the synthetic bisect corpus** — a required narrowing of 10.5× — and **12 is that plus a margin bought by three conservatisms the benchmark could not measure**, not a number the data states. A production corpus later measured its crossover elsewhere entirely (next row); the retune stands, its margin argument is corrected in the section below | *Verification*; `TrigramSubstringSearch.REQUIRED_NARROWING_FACTOR` |
| 2026-08-30 | The eager fold stays, but **its stated reason is retired rather than confirmed** | "Eager, because an `OrFormula` is cacheable and a `DeferredFormula` is not" is formally true and worth close to nothing: the expensive half — candidate resolution and per-candidate verification — runs during *translation*, so a cache hit skips only the OR, which is exactly what deferring would have skipped. Measured, the substring formula is admitted in **0 of 15** cells at shipped settings, and buys 5–11 % with both admission floors removed — nothing at all on the widest patterns at n = 100 000. Eager stays because the fork is small in both directions and eager is the simpler shape: no new formula type on the path, no deferred-evaluation semantics, and a result that behaves exactly like the scan path's | *Verification*; `InvertedIndex#toFormula` |
| 2026-08-30 | `REQUIRED_NARROWING_FACTOR` **stays at 12**, although the production-corpus run measures it 30–57 % conservative | Two corpora now point in opposite directions at the same `n` — the synthetic ladder wants a *larger* factor, the production corpus's real values want a *smaller* one (7.6–9.2) — so re-fitting the scalar to whichever corpus was measured most recently is precisely the process that produced the original `4`. What the production run does establish is the asymmetry the constant's own JavaDoc argues from: **0 regressions in 159 real patterns**, and an end-to-end decline costs under 2 %. Lowering to ~9 would recover 1.01–1.33× on a handful of patterns while spending margin bought for false candidates — which real data shows are common (median 0 %, p90 75 %) where the synthetic corpus produced none at all | *Verification*; `TrigramSubstringSearch.REQUIRED_NARROWING_FACTOR` |
| 2026-08-30 | The gate's next increment is a **second input**, not a different scalar and not a shape in `n` | The production run indicts the quantity the gate reads, not the boundary it compares against: the gate's candidate upper bound overstates the real intersection by a median of 10–16× and by up to 4 752×, and it is blind to how many candidates survive the exact predicate — the variable that separates a 0.92× loss from a 4.97× win at a **bit-identical** gate input. A shape in `n` cannot see that either, and real data now says `n` is not even the dominant variable over this range | *Verification*; `TrigramSubstringSearch#accelerationThreshold`, `TrigramIndex#pricePattern` |
| 2026-08-30 | The `SUBSTRING` capability requiring its scope to be **`filterable`** is a defect and will be lifted; the builder syntax that expresses it is left open | The capability was bound to `filterable(...)`, which is not the only way to get a filter index: a foldable `unique` attribute has no separate unique store and its values live in the *same* shared filter tree (`AttributeIndex#insertUniqueAttribute` does nothing and returns `BY_FILTER_WRITE`), reached through a write-path guard that is already `unique \|\| filterable \|\| sortable`. The cost of the oversight is measured rather than argued — `Product.code` is `unique`-not-`filterable` in production, and it is the single strongest result of the whole production run | `AttributeSchema:700` (`normalizeFilterCapabilities`), `AttributeIndexMutator:177`/`:325`; the three builder options and why none has won are under *Open items* |
| 2026-08-31 | The accelerator moves onto its **own builder axis** — `acceleratedFor(...)` — superseding the 2026-08-25 fold into `filterable(...)`; this is option **C** of the three that were left open | The fold bound the accelerator to the wrong identifier. `filterable` is not the only way to get a filter index: a *foldable* `unique` attribute has no separate unique store and its values live in the **same** shared filter tree, which is why `AttributeIndex#insertUniqueAttribute` does nothing and returns `BY_FILTER_WRITE`. Option A (`unique(SUBSTRING)`) duplicated the capability argument onto a second builder family and left `unique(SUBSTRING)` + `filterable(SUBSTRING)` needing a defined meaning; option B′ (`unique().filterable(SUBSTRING)`) added no syntax but made a user declare a flag they did not want in order to reach a structure they already had, changing what the schema advertises. C matches the physical truth — the accelerator belongs to the filter index, not to whichever flag produced it — and the rule relaxes from "scope is filterable" to "scope has a filter index". Validation had to move off the mutation, which sees intermediate state and made declaration order significant, onto assembled schemas | `AttributeFilterAccelerator` (renamed from `FilterIndexCapability`, `SUBSTRING` → `SUBSTRING_SEARCH`), `SetAttributeSchemaAcceleratedMutation`, `AttributeSchemaContract#hasFilterIndexInScope`, `AbstractAttributeSchemaBuilder#validate` and a new `AttributeSchemaContract#validate` reached from `CatalogSchema#validate` — which closes the hole where mutations arriving over gRPC, REST and GraphQL bypassed validation entirely. The axis never shipped (`release_2026-2` has no reference to it), so `SetAttributeSchemaFilterableMutation` returns to its released shape and no new backward-compatible serializers were written. The value of the fix is measured rather than argued: `Product.code` is the strongest result of the production run (34/34 accelerated, worst case 8.42×) and is `unique`-not-`filterable` there, as is `code` in 16 of that catalog's other 17 collections — under the 2026-08-25 shape none of them could have declared the accelerator at all |
| 2026-09-17 | **A searchable field must carry a locale** — schema validation refuses `searchable()` on a non-localized attribute or associated data | Fulltext structures are partitioned per (collection, locale, scope), and a non-localized field has no partition to live in. It is not hypothetical: a production CMS catalogue stores its article body as associated data with **no locale** while the `title` and `perex` beside it are localized. Three alternatives lost. **Indexing under every locale the entity has** is the only one where a Czech query gets Czech stems of the shared text and a German query German ones, with no new partition kind — *rejected because* it costs N× memory and N× analysis in an N-locale catalogue, to support a modelling shape the rule then disallows anyway; worth revisiting only if a catalogue appears whose non-localized text genuinely must be shared across locales. **One locale-less partition with the generic analyzer**, OR'd into every locale's query, is cheapest — one copy regardless of locale count — *rejected because* the generic chain does no stemming and no stop-word removal, so recall on the body (the largest and most valuable field of the CMS profile) would be markedly worse than on the localized title beside it, an indefensible asymmetry inside one collection; it also adds a second partition kind and an operand on every fulltext query. **A configured default locale** is cheap and correct for a single-language catalogue — *rejected because* it is silently wrong for a multilingual one with shared non-localized text, and it puts indexing semantics into configuration where a reader of the schema cannot see them. **The accepted cost, named before the decision was taken:** a catalogue whose text is not declared localized must migrate its schema before it can enable fulltext — for the CMS corpus, 956,323 records | Lands in F1 as the validation rule itself, next to its closest existing precedent: `AttributeSchemaContract#validate`, reached from `CatalogSchema#validate`, which is where the `acceleratedFor(...)` refusal lives. [`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md) part 7 |
| 2026-10-01 | **A posting's impact byte lives in the term dictionary's own leaves**: a lazy column parallel to the record slots of `TransactionalBucketBPlusTree` (`enableImpacts`), with the tier logic (one byte for a single record, an array for a small bucket, one chunk per roaring container for a bitmap bucket) in `ImpactRecords`. It moves with its record through every insert, split, borrow, merge, commit and savepoint rollback | The spike's sidecar was a sealed directory addressed by **rank** (the *n*-th impact run belongs to the *n*-th key), and one new term shifts every later rank, so it cannot be maintained by writes at all. Two shapes could replace it: a sidecar **beside** the tree keyed by P8's stable value ids, or a column **inside** it. Three independent investigations split two to one for *beside*, and all three found latency and memory a tie (~1 to ~13 B per key apart; the galloping merge gallops the candidates and steps the postings, so the in-order offset stays free either way). A probe settled it by building *inside* for real: 469 tree-file lines, 48 of 54 sites verbatim copies of the existing value-id column's lockstep, no change to any split, borrow or merge arithmetic, an oracle test that caught no defect, and a mutation check that killed 12 of 12 planted bugs. Inside makes alignment structural, needs one MVCC merge and one persisted stream. The cost is that the general-purpose tree now knows a fulltext concept (see the leaf-column seam open item, 2026-10-06) | Measured cost of the shape: 1.24 B per posting on the CMS corpus against the spike's rank-keyed S1 sidecar's 1.66, [`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md) part 2.4; the rejected *beside* shape is in *Rejected outright* |
| 2026-10-02 | **The fulltext index is persisted in the shape of the existing paged indexes, under the ordinary Kryo discipline.** One root part per (entity index, locale), listed in a new key set in the entity index manifest (`EntityIndexStoragePart`, a 2026.3 `serialVersionUID` bump with a read-only `_2026_2` reader); the dictionary is **always** paged, its leaf pages carrying their buckets' impacts after the bucket frame; the length tables are pages of their own, one per (field, 65,536-key block), in a storage-part group of their own (`FULLTEXT_INDEX`); an incompatible change bumps `serialVersionUID` once and registers a BWC reader | P1's prototype (§4.3.5, question Q8) left two legitimate answers for a format change: a compatible reader, or declaring the structure derived and discarding and rebuilding it on a mismatch. **Discard-and-rebuild** is what P8 does and needs no self-describing header — *rejected because* a rebuild re-analyses every stored value through the Lucene chain (the 9.9× build-to-open ratio that decided to persist at all), and with the impacts inside the dictionary pages there is no separable sidecar left to rebuild cheaply. **Length tables inline in the root** would be one part fewer — *rejected because* the root is rewritten whenever any of it changes, which on the CMS corpus is ~1 MB per field per flush (972,611 documents ≈ 15 dense 64 KiB blocks); the block is already the copy-on-write unit, so a block page is written only when its block changed. **A non-paged (`SINGLE`) dictionary shape** for small indexes was dropped because a corpus dictionary is never small, and it would add the collapse path every other paged index has to maintain. **A root found outside the manifest**, reclaimed through `IndexComponent#emitPersistedFootprintRemovals` as a derived index would be, was declined in favour of the manifest key set every other persisted per-entity-index structure uses | `FulltextIndexMapComponent`, `FulltextIndexMapLoader`, `FulltextIndexStoragePartSerializer`; the storage-part group in [`2026-09-07-storage-part-classification`](../2026-09-07-storage-part-classification.md) |
| 2026-10-02 | A fuzzy `attributeContains` over the trigram index counts an adjacent swap as **one** edit (restricted Damerau–Levenshtein), and the metric is carried into both halves of the method — the candidate generator's bound and the verification's distance | A swap is the most frequent keyboard mistake; the fulltext walker already builds its automaton with transpositions, every product engine surveyed does the same, and under plain Levenshtein the showcase `bnuda` → `bunda` is a two-edit case a 5–8 character fragment can never reach. The price is measured, not guessed: with a single pigeonhole threshold the per-edit constant rises from 3 to 4 trigram windows and the cut-offs move from 6 / 9 to 7 / 11 — which is why the *shape* was then measured further (swap expansion, full one-edit enumeration) and was decided on the real corpus on 2026-10-21 (the row on fuzzy `attributeContains` limits below) | [`prototypes/typo-tolerance-fuzzy-contains.md`](prototypes/typo-tolerance-fuzzy-contains.md) §1, §4.1, §6.1–§6.4 |
| 2026-10-05 | **A schema change is never refused because the collection holds data** — the P8 refusal of a filter accelerator on a non-empty collection is removed, and `searchable()` will not get one either; an accelerator declared over stored values stays **dormant** (no index, the substring constraints scan) | Index maintenance on a schema change is the reindexing work of #409; until it exists the change is accepted and the indexed data keeps its old shape. Deleting the refusal alone was rejected: it shielded a write failure in a transaction, a write failure in warm-up, silent under-reporting after a re-declaration, and a catalog load failure. Full activation (back-fill the ids and rewrite every leaf page) was rejected as #409 machinery in the riskiest storage area | [`2026-10-05-schema-changes-never-refused-dormant-accelerator`](../2026-10-05-schema-changes-never-refused-dormant-accelerator.md); `GlobalEntityIndex#obtainTrigramIndex`, `TrigramIndex#rebuildAll`. Supersedes the "refuse" half of the 2026-08-25 value-id row and of the reindexing consequences below |
| 2026-10-05 | **`searchable()` is a scope-aware attribute flag of its own** — five `filterable`-style methods, independent of `filterable` in both directions, allowed on entity, global and reference attributes; only a localized `String` / `String[]` may carry it, checked on the *assembled* attribute so declaration order never matters; on a reference attribute the entity is searchable by the **set union** of the values over its references of that type, and a change that neither adds nor removes a member of that set touches no index. Nothing about it is refused for stored data: a withdrawn field is **retired lazily** at the next write, so a re-declaration starts empty | `schema-design.md` §5.4 variant C, step 1 — the profile overload `searchable(String)`, the weight, the external-API mirrors and the annotations come with the query constraint in F1, because until then the flag has no query surface. Four alternatives lost. **Entity attributes only** — *rejected because* the union over references is a plain set union (`∪ String[] → String[]`) and brand or category names are among the first things searched by; it needs no reference index either, since the fulltext structures live only in the global index. **A multiset union** that counts how many references carry a value — *rejected because* every reference-attribute write would then touch the index, where the set form skips every write that leaves the set unchanged; term frequency over references is not a ranking signal anyone asked for. **Dropping the postings eagerly on withdrawal** — *rejected because* it is #409's rebuild machinery and cannot run inside a transaction on a populated structure; the retired field's postings stay as dead weight until #409, and results are only ever incomplete, never phantom. **The analyzer name and the length pivot in the schema** — deferred rather than rejected: the analyzer stays per (collection, locale), the pivot keeps its default of 25, and both are pinned by the F1 analyzer fingerprint | `AttributeSchemaContract#isSearchableInScope` / `#validate`, `SetAttributeSchemaSearchableMutation`, `ReferenceSchema#validateAttributes`; the reference-union behaviour is documented on `AttributeSchemaEditor#searchable()`. Field identity (kind + retired flag), the catalog-owned analyzer registry and the write path follow as separate commits |
| 2026-10-05 | **A fulltext field is identified by its kind, its reference and its name, and a retired field keeps its id** — `FulltextFieldKey` = (`ATTRIBUTE` / `ASSOCIATED_DATA` / `REFERENCE_ATTRIBUTE`, reference name, name), a global attribute being an `ATTRIBUTE`; the root part persists each field's key and a retired flag beside its pivot and length blocks | Decided while the root-part format is still unreleased, so it costs no backward-compatible reader. Three alternatives lost. **The name alone** — *rejected because* the namespaces it would merge are independent in the schema: an attribute and an associated data item may share a name, and so may a reference attribute and an entity attribute, or two reference attributes of different references; each such pair would become one field. **Reusing `ContainerType`** (`ATTRIBUTE` / `ASSOCIATED_DATA` / `REFERENCE`) — *rejected because* it is the change-capture vocabulary and its `REFERENCE` names the reference itself, not an attribute on it; a fulltext kind borrowed from it would read wrong at every use. **Dropping a retired field from the registry** — *rejected because* a field's id is its position in the registry and the key prefix of every posting it owns; removing the entry would shift every later field onto another field's postings. The retired entry and its postings stay until #409 rebuilds the index | `FulltextFieldKey`, `FulltextIndex#retireField` / `#getFieldId`, `FulltextIndexStoragePart.FieldEntry`; the class javadoc of `FulltextIndex` ("Retired fields") |
| 2026-10-15 | Typo rules follow the **query type**: an as-you-type query allows at most one typo on every word, a submitted search the full thresholds; both match the last word as a prefix, with one switch, and the submitted search runs its last word as the as-you-type query did (**pattern 1**) | Two edits on the keystroke that finishes a word cost 4.5 ms against 0.26 ms for one, which the 5 ms keystroke budget cannot carry; running the last word the same way in both keeps the results page a superset of the dropdown preview, which no surveyed engine guarantees | [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) §11.5–§11.6; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §7 |
| 2026-10-20 | The dictionary walk counts an adjacent swap as one edit and freezes the first letter; expansion is capped at **50 terms per leg** of each query word (all exact terms, the 50 most frequent prefix terms, the 50 nearest-then-most-frequent typo terms). **Cap superseded by 100 on 2026-11-06; see that row** | The same metric as fuzzy `contains`; the frozen first letter is a 3× cost lever; on the real corpus one cap over all legs lets prefix completions crowd out the typo match (−3.3 points of recall), per leg −0.3, and alphabetical order cuts the target 12–44× as often | [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) §7.1, §10.7 c; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §2.1, §5 |
| 2026-10-21 | Thresholds **0 / 1 / 2 edits from 1 / 4 / 8 letters** (two edits in a submitted search only), each stem variant budgeted by its own length on the stem dictionary and the typed word by its typed length on a **surface-form lane**, which is built | On the real corpus the stem base with the lane finds 95.5–99.4 % of mistyped words against 83.8–97.5 % for the typed length, at about half the noise; the lane reaches every typo the stemmer pushes out of reach (3.0–5.8 % on real text, up to 19.4 % in Romanian) for +141.5 MB (+19.9 %); 4 letters is the measured knee | [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) §3.4, §7.1, §10.7 a, g; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §3, §4 |
| 2026-10-21 | **No prefix leg below four letters**; the open-ended typo walk on the last word starts at **five letters while typing and four in a submitted search** | Three-letter keystrokes stay at 8.6–14.8 ms p99 under every query-time lever, and the only fix that meets the budget — precomputed prefix postings — stays rejected; the submitted search runs once and can afford the earlier start without breaking pattern 1 | [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) §9 item 1, §10.7 d, §12; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §6 |
| 2026-10-21 | A fuzzy `attributeContains` uses **swap expansion at both edit levels** — a Levenshtein trigram query plus the swapped variants looked up exactly — and offers **one edit from 6 characters and two from 12**; no gate of its own above those limits; no diacritics handling, no fuzzy `attributeEndsWith` | Full one-edit enumeration would reach 4–5 characters, but it needs the corpus alphabet and thousands of exact lookups per query: on the titles of a production CMS catalog (942,632 distinct values, an alphabet of 239 code points) it cost ~10 ms a query from 5 characters, and one typo on 4 characters matched 9.4 % of all values. Swap expansion keeps its structural one-edit floor of 6 and needs no alphabet. Two edits at 9 characters still took the whole corpus for a third of the patterns and ~0.5 s a query, at 12 characters 68 ms, so the two-edit limit sits above its structural 9. A gate would only compare against a full approximate scan, which every measured row above the limits beats | [`prototypes/typo-tolerance-fuzzy-contains.md`](prototypes/typo-tolerance-fuzzy-contains.md) §1, §6.5, §7; [`prototypes/typo-tolerance-fuzzy-contains-algorithm.md`](prototypes/typo-tolerance-fuzzy-contains-algorithm.md) |
| 2026-11-02 | **The phase-one scorer decodes a roaring posting list whole, into a decode buffer each thread keeps across scoring calls** — for the two merges that read a list in order (linear, galloping); the skipping merge still walks the list where it is stored. `PersistentRoaringBitmap#decodeInto(int[])` fills the buffer, a `ThreadLocal` in `FulltextPhaseOneScorer` holds it. Decided on the F1 query-side branch, before its PR | F1 began by reading the posting lists in place, to remove the up-front `int[]` copy of every expansion that a profile of the slowest ranked queries put at 25 % of their time. Four ways to feed a list to the merges were weighed, measured on ranked queries of the CMS corpus (972,611 articles). **The batched in-place read** — the merges pull 256-posting batches from the roaring batch iterator, no copy — *rejected because* it was slower than decoding the list whole wherever the two differed (2 × HIGH 0.927, 1 × HIGH 0.955) and faster nowhere; the excess sits in the batch machinery, not in the per-value decode, which runs the same code shape in both — bisecting arms excluded the merges' consumer side, the decode loops' field state and the refill count. **A fresh array per decoded list** (`toArray()`, shipped for a day) — *rejected because* it allocates the very copy the in-place read was meant to remove, 66–403 KiB per query, 18–50 % of a ranked query's allocation. **A decode buffer per scoring call** — *rejected because* the call's longest list is still allocated once per query, so it removed only 6–45 % of the copy's allocation. **One `nextBatch` call with a buffer as long as the list**, which needs no new roaring method — not measured, and not pursued: it allocates an iterator per list and its per-container cursors are not `toArray`'s fill loop; revisit if the vendored-roaring addition becomes a burden on a re-sync. The thread-scoped buffer reaches the no-copy allocation at the fresh array's speed (no difference resolvable within ~5 %). **The accepted cost:** every thread that has scored keeps 4 bytes per posting of the longest list it decoded — ~300 KiB typically on the CMS corpus, at most 4 bytes per entity of the collection (3.7 MiB there) — and a scoring call must never be re-entered on its thread | `FulltextPhaseOneScorer#POSTING_FEED`, its `PostingFeed`; numbers in *Verification → F1: the phase-one posting feed*; the roaring addition in `evita_roaring_bitmap/UPSTREAM_SYNC.md`; retention and re-entrancy under *Open items — the fulltext core* |
| 2026-11-02 | **Semantic search (F2) takes embeddings two ways** — design accepted, not implemented. (1) The client supplies the vectors: a vector value on write, a vector in the query constraint; the client guarantees both come from the same model. (2) evitaDB embeds itself through a named embedder defined in the catalog schema: documents asynchronously after commit, the query text synchronously. **This reverses [`research.md`](research.md) §1.2 test 3** ("model inference never in evitaDB", document embeddings assigned to Sage) for embeddings | All six engines examined offer both ways (`dense_vector` / `semantic_text`, `knn_vector` / ingest pipeline, tensor / `embed`, `DenseVectorField` / text-to-vector, `userProvided` / embedders, `float[]` / `embed.from`). The first serves whoever already has embeddings (own models, images, offline enrichment); the second removes the integration work and is the only way the engine can guarantee that document and query vectors come from one model. Test 2 of the same research — what must agree with indexing belongs in the engine — outranks test 3 here: a query vector must agree with the document vectors exactly as query terms must agree with indexed terms | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 1; [`research.md`](research.md) §1.2, §5.6 |
| 2026-11-02 | **The embedder is defined entirely in the catalog schema** — provider, address and API key included — as a named definition beside the analyzer profiles (`withEmbedder`), never inside one; a field names it. Its settings split by the cost of change: everything that shapes the stored vectors enters the field's built-with fingerprint (a change retires the field) — model and version, dimensions, metric, document prefix and chunking, and the whole document-input pipeline: the field's EvitaEL expression, the text-phase steps with their behaviour versions, and the non-secret request parameters of a generic REST provider that change the vectors (`dimensions`, `normalize`, `task_type`); provider, address, key, time limits, parallelism, request rate, batch size and the query prefix do not. A schema change that adds or changes an embedder makes one probe call — in the session, before the mutation enters the transaction, never on replay, restore or a replica — and is refused on a wrong key, an unknown model or a dimension mismatch; an unreachable provider only warns | Different catalogs use different embedders and different keys, so the server configuration — the first proposal — cannot hold them. The split is the analyzer rule: what changes stored vectors is schema and fingerprinted, what does not changes freely, so rotating a key never retires vectors. The text phase strips markup before the embedder sees the text, so a change of its steps changes the vectors as surely as a model change (cross-validation, 2026-11-02); the endpoint stays out because model and version are the declared identity. An unreachable provider must not refuse the change, because a schema-as-code application applies its schema at every start. Inside an analyzer profile, a change of analysis steps would discard the vectors and a model change the postings — two expensive rebuilds coupled for no reason. The probe keeps obvious errors with the client who can fix them (Elasticsearch validates an inference endpoint the same way when it is created); with asynchronous indexing they would otherwise surface only in the background | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 1, questions 1, 2 and 12 |
| 2026-11-02 | **The API key is write-only and encrypted at rest.** No read API returns it (Java, gRPC, GraphQL, REST, evitaLab); a mutation without a key keeps the stored one, a mutation carrying the key already stored is a no-op, and `clearApiKey()` removes it; the server encrypts it at ingress — before the traffic recorder (`recordMutation`), the WAL or the change stream (CDC) see the mutation — and never echoes it in a probe error, a log line or an exception message. The encryption key is symmetric, one per server, **never changes**, and is created **lazily** — when a schema change first brings an embedder whose provider declares a secret parameter (each provider declares which of its parameters are secret, e.g. a REST `Authorization` header) — protected by a password from the server configuration, an environment variable allowed. Without a configured password such a schema change fails with a clear error; a server that already has the key starts without the password, or with a wrong one (AES-GCM detects it), and treats its keyed embedders as unavailable. Replicas (planned — there is no replication engine yet) would take the key from the leader in wrapped form, so they need the same password. The key file lives in `evita_store`, outside the catalog directory, and is fsynced together with its directory entry **before the WAL append** that carries a key encrypted with it. WAL and backups carry the API key encrypted, and the documentation says so, as it says that keyed embedders require TLS; changing the password comes later | The schema is read by every client — evitaDB has no permission that restricts reading it — and leaves the server through CDC (schema changes carry the mutation body), the traffic recorder (whole mutations), the WAL and backups. Masking on read alone, as Typesense and Meilisearch do, still leaves a readable key in Meilisearch dumps; Solr returns the key verbatim; OpenSearch encrypts connector credentials, but under a key kept unprotected in a system index. Lazy creation means a server without keyed embedders needs no password at all. A backup restored on another server cannot decrypt the key, so re-entering it is the recovery — which also stops a test environment from calling a provider with a production key. Durable before the bootstrap is not enough: the client is acknowledged after the WAL force and before the trunk incorporates the change (`ConflictResolutionAndWalAppendingTransactionStage`), so a crash in between would replay an acknowledged mutation nobody can decrypt. Encryption at ingress, because `TrafficRecordingEngine.recordMutation` keeps the original mutation and `finishWithException` the exception message. Without the same-key no-op every deploy of a schema-as-code application would create a schema version, a WAL record and a probe call | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 1, question 2 |
| 2026-11-02 | **A field opts in with `searchableSemantically(embedder)`** (and `searchableSemanticallyInScope`) and keeps **its own vectors** — fields are never composed into one vector. A `String[]` field embeds its values as one text (fixed order, comma-separated), split on value boundaries when too long; long text is split into chunks and the entity is represented by its best chunk. **Text shared by many entities** (a category name) is never joined into the referencing entities' vectors: the vector lives on the referenced entity, which the owners reach through the reference at query time. **A reference attribute cannot be `searchableSemantically` in F2** — validation refuses it; the later route is one vector per distinct value through the value dictionary that answers `textMatches` inside `referenceHaving` | The name starts like `searchable()`, so an IDE offers both together. Per-field vectors are what lets a query-time `fieldWeight` apply to the vector leg; a composed vector fixes the balance of fields at indexing time, by text length and order — the reason fulltext keeps field weights out of the index. A shared category name joined into product vectors would re-embed every product of the category on a rename — hundreds of thousands of paid calls; on the category it is one. Best chunk is universal among the engines that chunk (Elasticsearch, OpenSearch, Vespa); Meilisearch and Typesense truncate (400 bytes, 512 tokens), which keeps only the start of an article. A reference attribute's fulltext field is the union over all the owner's references, so its vector would be re-embedded on every reference added or removed — the cost the shared-text rule exists to avoid | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) parts 1 and 3; [`prototypes/schema-design.md`](prototypes/schema-design.md) §6.8 |
| 2026-11-02 | **Documents are embedded asynchronously, and a commit keeps meaning `WAIT_FOR_CHANGES_VISIBLE` for the text alone.** The commit that changes a text drops the old vector and marks the entity pending (a bitmap per field, locale and scope, part of the published catalog state; archiving moves or drops the bit). A background task embeds pending entities in batches — one queue per embedder, parallelism, rate and batch size from the embedder definition, provider batching wherever offered — and writes the vectors back as a **dedicated system mutation** (`SetComputedVectorMutation`) carrying the embedder and source-text fingerprints. It **never causes a conflict**: its conflict keys are empty by type, and its apply is conditional, checked when the trunk applies it and again on replay — the entity still exists in the scope, and the field generation, the embedder fingerprint and the text fingerprint all match, otherwise it is a no-op. It clears the pending bit only for the matching generation, does not bump the entity version, and is marked so that CDC consumers can filter it out. Vectors reach backups, restores and (planned) replicas through the WAL, so only the writing node ever calls the model; a text is re-embedded only when the text fed to the embedder changed. Transient failures retry with backoff honouring `Retry-After`, permanent ones mark the entity; metrics and logging cover both, and the management API — not the query API — lists pending and failed entities. A purely semantic search therefore sees changes later, which the documentation states. **The workers run only in `ALIVE`**: in `WARM_UP`, whose writes bypass the transaction pipeline, every written text is marked pending and the bitmap is published with the flush; `goLive` starts the queue, and the queue is rebuilt from the persisted pending and failed bitmaps on activation and restore. Permanent failures are retried by an operator through the management API and automatically after a change of the embedder definition; jobs are fenced by catalog id, not by name, so a rename or a replace cannot misdirect them. After a bulk load semantic search fills in afterwards | No engine argued synchronous embedding against asynchronous: Elasticsearch and OpenSearch kept their transform-then-index pipelines and debated only where inference runs, Typesense embeds when it applies its Raft log, Vespa presents it as convenience, and only Solr argued it (PR #3151) — and answered with documentation: index first, vectorise later. The costs of the synchronous path are what their users report: provider errors and 429s reject writes, coordinator OOMs (Elasticsearch #125517), a timeout that is "basically never" (#141774), feed threads blocked on the model — and those users keep asking for "index now, embed later" (Typesense #1256, #2278). In evitaDB it would make every write depend on a remote service and break the write budget. The accepted price is a window no examined engine has — text visible before its vector (Meilisearch is asynchronous only because all its writes are, and publishes text and vector together). Dropping the old vector keeps results incomplete, never wrong, and a hybrid query covers the window through the text leg. The default conflict policy is catalog-wide (`ConflictPolicy.CATALOG`), so a background write with conflict keys would reject ordinary client commits; Typesense re-embeds while replaying its log and loses acknowledged writes when the model is down (#3147) — carrying vectors in the WAL rules that out. An ordinary associated-data upsert cannot be the write-back: the aged-out conflict path re-derives conflict keys under the living schema (`TransactionManager.java:1175–1236`) and would produce a catalog-wide key there, and `ConflictPolicy.NONE` is last-writer-wins, not "only if the text is unchanged" | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 2 |
| 2026-11-02 | **An embedder change retires the field; re-embedding is part of the reindex (#409).** The model version is part of the fingerprint | One mechanism for fulltext and vectors. Keeping the old vectors would compare them with queries embedded by the new model — what Elasticsearch accepts for a model of the same shape, OpenSearch for any model, Vespa and Solr for a different model under the same name; Typesense refuses the change instead. The accepted cost: semantic results stay incomplete until the reindex has re-embedded the field | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 1, question 6 |
| 2026-11-02 | **An embedder outage at query time**: a semantic constraint is skipped only where it is an optional positive branch — an `or` with a sibling, under an even number of negations — and the response says so; anywhere else (a purely semantic query, an `and`, a negation) the query fails and the error names the branch. The reorder-only `relevanceSemantic()` raises the same response flag when it cannot embed | A hybrid result without the vector leg is still meaningful, only incomplete; a semantic-only query has no result at all, and an empty response would read as "nothing found". Skipping the leg inside `and(textMatches(a), textMatchesSemantically(b))` would admit entities that fail the conjunction — wrong, not incomplete. Meilisearch behaves this way (it only logs); Elasticsearch, OpenSearch, Solr and Typesense fail every such query | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 1, question 8 |
| 2026-11-02 | **The semantic leg is a threshold filter with no K**, queried by `textMatchesSemantically(text)` (the engine embeds the text) or `vectorMatches(vector)` (the client's vector) beside `textMatches`; `relevance()` orders and selects only the top N, as for fulltext. **A query never carries a similarity number** — only the default or one of three levels, `STRICT`, `DEFAULT`, `BROAD` (more can be added later). A level is calibrated **per query**: an entity passes when its similarity is at least μ_q + z_level · σ_q, where μ_q and σ_q are estimated from the query's similarities to a deterministic reference sample of the field's stored vectors — robustly (median and MAD, so relevant entities in the sample do not move the cut) and at the entity level (the maximum over an entity's chunks and fields, with z corrected for their number by Šidák); this is the baseline estimator, and whether a level instead means an expected number of noise hits, or gets an automatic floor per embedder, is decided in P6 step 7a. The z of each level ships with evitaDB and the schema may override it per embedder. **Semantic membership is approximate and may change** between catalog versions — and between replicas, once there are any — without a write, because a background batch moves entries from the exact delta into the graph; it is therefore computed once per query and reused for the result, every count and every facet. The sample is pinned and versioned, and every cache keys on what its result depends on: the query-vector cache on the effective query configuration (query prefix included) and the embedder identity, the calibration on the sample generation, field, locale and scope, the formula cache on the sample generation, z, the embedder fingerprint and the index generation | A threshold makes the leg a predicate: membership depends on the entity, the query and the field's pinned sample, so facets and counts describe a defined set rather than "the 200 nearest"; the leg no longer depends on the other filters (with K it had to see them first, and a reduced index AND-ing its primary keys afterwards returned fewer than K); and verifying every returned entity against its raw vector keeps the result incomplete, never wrong — **under review**: with raw vectors only on disk and a small page cache this verification and P6's 1-bit heap budget cannot both hold (*Consequences*). As first written, μ_q + z·σ_q over a plain sample admitted ≈Φ(−z) of the field for every query, one with no relevant document included, and the maximum over k chunks raises that to 1 − (1 − p)^k, favouring long articles; a broad query also put relevant entities into its own sample and tightened its cut (cross-validation, 2026-11-02) — hence the robust entity-level estimator. Similarity scales differ per model and with the length of the query, so a number in a query would force clients to change and recompile their queries after a model change; a level does not, and per-query normalisation absorbs the query-length effect, so a model change needs no recalibration step at all. Estimated cost ~20–60 µs per field with the SIMD kernel, cached with the query vector — benchmarked in P6 step 3. The names: the prefix says what the client passes, `Matches` says a predicate; `vectorMatches` for a text input would name the mechanism instead | [`prototypes/p6-vector-spike.md`](prototypes/p6-vector-spike.md) steps 3 and 7a; [`prototypes/query-design.md`](prototypes/query-design.md) Q14 |
| 2026-11-02 | **Schema defaults, query overrides — the same for fulltext and vectors.** A reference declares that its target's matches count for the owner (`searchableThrough(ASSOCIATION, …)` with a weight); a query that names nothing searches the entity's own fields plus the declared references, a query that names anything (`inField`, an explicit `referenceHaving(… entityHaving(…))`) searches exactly that | Short queries for the search box, full control with slightly longer ones — the rule `inField` already follows. Explicit-only would make every client list every reference worth searching, and change its queries whenever the schema adds one | [`prototypes/schema-design.md`](prototypes/schema-design.md) §6.8 |
| 2026-11-02 | **One field-weight rule for both legs**: the best weighted field plus *t* × the other weighted fields, vector similarities normalised first (z-score with the calibration's μ_f and σ_f), *t* chosen by measurement and the rule dropped if it does not prove itself. **The aggregation order is fixed**: several items of one place collapse to the best — the chunks of a field, the values of an array, the targets of one reference type — and the places the schema or the query names (fields, reference types, and the `textMatches` constraints of one query) combine by the rule; the text leg uses the result as its strength lane, the vector leg as its whole score, and the two legs then fuse by RRF. **The text × vector fusion (RRF) takes per-leg weights**, for testing | Lexically, best field is the default in five of six engines (Elasticsearch, OpenSearch, Solr, Meilisearch, Typesense; Vespa averages fields), shipped with *t* = 0 and documented with a small bonus (Solr 0.1, Elasticsearch examples 0.3); *AI-Powered Search* uses best field with *t* = 0. Across several vector fields the engines sum or fuse (only Meilisearch ends at max) and the book joins fields into one embedding. The reason for max — a query split across fields — does not exist for vectors, but one formula with *t* covers both practices and gives developers one rule for both legs. Normalisation is needed because short and long fields sit at different similarity levels. Plain RRF drags a good leg down when the other is weak (Turnbull, "RRF is not enough", 2024); Elasticsearch and OpenSearch take per-leg RRF weights. The joined embedding is the baseline the per-field rule is measured against. The order had to be spelled out because the descriptions disagreed — one summed partial matches over word × field × referenced entity, so a product in three matching categories outranked one in a single category; the code keeps the best target (`ReferenceOwnerFulltextScoreAccessor`), and the best is what the rule keeps. The z-score reuses what the calibration already computes; min–max would need a second pass | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 3; [`prototypes/p6-vector-spike.md`](prototypes/p6-vector-spike.md) step 7a; words inside a place, array values and reference places: decision rows of 2026-11-09 |
| 2026-11-02 | **`textMatches` inside `referenceHaving` is allowed and requires every word in one reference** (in F1); `inField` there names the reference's attributes, as `attributeEquals` does. It is answered by a **value dictionary per reference type**, whose documents are the distinct values of the reference attribute: word → values → referenced entities → owners, with a per-entity value → owners map only where an entity's references carry more than one value. A top-level `textMatches` keeps the union over references | `referenceHaving` evaluates its body per referenced entity, while the fulltext field of a reference attribute is the union over all the owner's references — "zimní bundy" would match a product in "Zimní čepice" and "Letní bundy". A denormalized value repeats on every reference to the same target, so there are about as many values as targets: kilobytes, no analysis at query time, no entity body read. Reusing the reference attribute's filter index instead would tie `searchable` to `filterable`, which the schema keeps independent, and analyse values at query time; a fulltext index per referenced entity costs a dictionary per target | decided in the F1 review of 2026-11-02; implemented as the decision rows of 2026-11-10 |
| 2026-11-02 | **Where a semantic constraint stands decides what it does**, as for every other constraint: in `filterBy` it adds candidates (`or(textMatches(t), textMatchesSemantically(t))` finds documents without the query's words) — this form comes first; as `relevanceSemantic()` in `orderBy` it only reorders the result of the filter — added later | The design already puts whatever changes the result set into `filterBy` and whatever changes only the order into `orderBy`. Recall without the query's words is the main value for article search; reordering without adding candidates suits a catalogue whose results must contain the typed words. The ordering form is a constraint of its own (the row on ordering below), so it arrives without a breaking change | — |
| 2026-11-02 | **Semantic constraints compose like any filter** — `or`, `and` and `not`. **Under a negation a semantic constraint is evaluated exactly** (an exact scan of the field's vectors over the candidates the rest of the filter leaves, handed over through a deferred formula — the `FutureNotFormula` placeholder `NotTranslator` already emits); above a candidate cap, set by P6, the query is refused with "a negated semantic constraint needs a narrowing filter". **A missing vector means unknown, not non-matching**: under an odd number of negations a semantic constraint counts the unknown entities (pending, failed, or holding a misfit vector) as matching, so the negation excludes them; under an even number it does not | With a threshold every semantic constraint is a set, so the logical containers need nothing new. But the approximate search may miss a few entities above the threshold: inside `or` / `and` that makes the result incomplete, under `not` the missed entities would pass the negation — a wrong result. Exact evaluation keeps "incomplete, never wrong" under negation too. It fixes the graph's misses but not absent information: without the polarity rule a pending entity would pass `not(textMatchesSemantically(x))` and drop out once embedded. The pending bitmap is already in the published state, so the rule is cheap | — |
| 2026-11-02 | **A dimension or metric change of a client-supplied vector field retires it, never refuses it.** A metric change is rebuilt by #409 from the stored vectors; after a dimension change the stored vectors no longer fit — the index skips them (logged once, listed by the management API as incompatible) until the client writes new ones, and a new vector of the old dimension is refused on write | The rule that a schema change is never refused; [`prototypes/schema-design.md`](prototypes/schema-design.md) §6.7 said "refused", following Vespa, before that rule existed. Skipping misfit vectors keeps results incomplete, never wrong; refusing the misfit write keeps the strictness with the client, who can fix it | — |
| 2026-11-02 | **A vector field does not have to be localized**: it follows its field — a localized field has a vector and an index per locale, a non-localized one a single index, queried without `entityLocaleEquals` | Fulltext requires a locale because its analyzer is per language; vectors have no analyzer, a multilingual model compares languages, and an image has none. Requiring a locale would make users copy language-free data into every locale, multiplying vectors and embedding cost. A monolingual model over mixed-language text is the user's risk, stated in the documentation | — |
| 2026-11-02 | **A client-supplied vector is associated data of type `VectorEmbedding`** (or `VectorEmbedding[]` for several); **vectors evitaDB computes are implicit, system-owned associated data** — never a field value the client writes. `VectorEmbedding` is a **supported evitaDB data type** — registered in `EvitaDataTypes`, carried by gRPC, GraphQL and REST — which validation forbids as an attribute type and in filtering, sorting and unique constraints. **In evitaQL text it is a string of base64 over the little-endian IEEE 754 float32 values** (`"AACAPwAAAEAAAEBA"` is [1.0, 2.0, 3.0]), converted by the constraint as `entityLocaleEquals("cs")` converts a locale; in the default safe parser mode it arrives as a parameter object | All attributes of a locale are stored and loaded together (`AttributesStoragePart` per entity and locale), so a vector attribute would ride along with every attribute read — 3 KB per vector and locale. Associated data is loaded per item on request, is where evitaDB keeps large payloads, already carries a fulltext index, and lets the client read its vector back. A dedicated kind of field (the P6 plan's variant D) would repeat the schema, mutation and external-API surface associated data already has; computed vectors share the same storage path. Unregistered, the type would become a `ComplexDataObject` — 768 `BigDecimal`s per vector (`InternalEntitySchemaBuilder.java:422–424`); registered, every type is a legal attribute and query argument, so keeping it out of indexes is validation's job. A query also lives as text — `Query.toString()`, the traffic recorder that replays it, logs, the evitaLab console — and must parse back to the identical vector: base64 round-trips bit for bit in 4,096 characters for 768 dimensions, the dimension is the byte length divided by four, and numpy `tobytes()`, JavaScript's `Float32Array` and OpenAI's `encoding_format: "base64"` produce the layout | [`prototypes/p6-vector-spike.md`](prototypes/p6-vector-spike.md) §5.4 (OP6-4) |
| 2026-11-02 | **A client-supplied vector in a field evitaDB embeds comes later**, and only in a safe form: the vector arrives with the embedder fingerprint and the fingerprint of the text it was computed from, and is accepted as if evitaDB had computed it only when both match | The use is migration — loading vectors computed elsewhere (the current solution's) without paying the provider again. The fingerprints make a stale or foreign vector impossible to slip in; Meilisearch's three per-document states (pinned, seeded, generated) are not needed | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 1, question 11 |
| 2026-11-02 | **The vector graph is maintained asynchronously in batches.** The commit stores the vector (WAL) and adds it to a small delta of vectors not yet in the graph, which queries search exactly and merge with the graph's answer; a background worker inserts the delta into the graph; a bitmap of live entries handles deletions and one of visible entries keeps readers of an older catalog version from seeing newer entries — both versioned with the catalog, because a current liveness mask would hide a deletion from a reader of an older version. A batch can change the approximate answer without a write (the threshold row); the boundary between delta and graph becomes catalog state only if P6 shows that this gap matters. **One pipeline for both modes**: the vectors evitaDB computes are written back into the same delta, so the embedding batches and the graph batches chain. Details measured in P6 step 7 | An insert costs ~0.1–1 ms per vector and applying a commit to the indexes is serialized: a commit changing 10,000 vectors would stall every other commit for seconds and break the write budget. The exact delta keeps a client-supplied vector visible at commit, as `WAIT_FOR_CHANGES_VISIBLE` promises. Lucene works the same way in principle — vectors are buffered and graphs built when segments are written | [`prototypes/p6-vector-spike.md`](prototypes/p6-vector-spike.md) step 7 |
| 2026-11-02 | **Ordering: `relevanceText()` and `relevanceSemantic()`, merged by a `fusion` container.** `relevance()` is renamed `relevanceText()` (F1, still unreleased); `relevanceSemantic()` orders by meaning. Both read what they need from the filter, so the query text or vector is never repeated: from the matching filter constraint when there is one, otherwise `relevanceSemantic()` embeds the text of the filter's `textMatches` (which makes it the reorder-only form), and a client vector is written only in `relevanceSemantic(vector)` when no semantic filter carries it. Combining is an ordering container, `fusion(relevanceText(), relevanceSemantic())`: it names its inputs and always fuses by reciprocal rank (RRF); the rank constant is optional — `fusion(rankConstant(30), …)`, 60 by default — and the container also carries the fixed window and per-input weights; a `fieldWeight` at its level applies to every input; a single ordering needs no `fusion`. Beyond the fusion window the order is handed to the next sorter, as `relevance()` already does; ties break by primary key, and an input that does not rank an entity contributes 0. **With several `textMatches` in the filter, `relevanceSemantic()` mirrors `relevanceText()`**: it embeds the text of every `textMatches` that `relevanceText()` scores (never one under a negation), and an entity's similarities combine by the field-weight rule | The names follow the rule the schema and the filters already use (`searchable` / `searchableSemantically`, `textMatches` / `textMatchesSemantically`): one prefix per feature, so an IDE offers the pair together. Reading from the filter is what `relevance()` already does with `textMatches`. A container that lists its inputs replaces `relevance(fusion(…))`, which said nothing about which rankings are merged with what weight and would not scale to a third input — the shape Elasticsearch reached with its retrievers ([`prototypes/query-design.md`](prototypes/query-design.md) §11). The reorder-only form needs no construct of its own: a `textMatches` filter with `fusion(relevanceText(), relevanceSemantic())` keeps the text matches and orders them by both signals. No method argument: the text composite has no scale, so rank fusion is the only one that can work — and fusing with popularity later is rank-based too. The constant 60 is the RRF paper's (Cormack, Clarke and Büttcher, SIGIR 2009) and the default of Elasticsearch, OpenSearch, Solr and *AI-Powered Search*; a smaller one lets a single first place outweigh agreement between the inputs. It works on ranks only, so a query that sets it never needs rewriting after a model change — but per-input weights are the lever a developer should reach for, and the constant belongs in a query profile. `RelevanceSorter` already merges several text accessors, so "the text" of a query is not unique; refusing the ambiguity or binding to the first `textMatches` would make the two legs read different filters | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 3 |
| 2026-11-02 | **`fusion` will also accept other orderings as inputs** — e.g. `fusion(relevanceText(), attributeNatural("popularity", DESC))` to blend relevance with popularity. Recorded as a later add-on | A common e-shop wish, and the direction *AI-Powered Search* argues for: business signals (popularity, clicks) belong in ranking next to relevance — the book applies them by signals boosting and learns their combination with learning to rank. Fusing ranks needs no calibration between a relevance composite and an attribute value. The container takes it without a change of shape | [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 3 (the book, sections 4 and 5) |
| 2026-11-02 | **A weight on an individual `textMatches` is a possible later advancement, set in the ordering**: the filter constraint is named — `textMatches("zimní bunda", named("main"))` — and `relevanceText(matchWeight("main", 2.0))` weighs it. Several constraints may share one name and so one weight; a name no filter constraint carries fails validation, as a mismatched `fieldWeight` does. Not planned; until then several `textMatches` of one query combine by the field-weight rule — the best plus *t* × the others — and weights are positive only | The engines that weigh clauses score additively: Elasticsearch and OpenSearch (`boost` on every clause, summed by `bool`), Solr (`^`), Vespa (`{weight:…}` on a term). Meilisearch and Typesense rank in tiers, as evitaDB does (matched words, exactness, typo distance, then strength), and have only per-field weights: a weight reaches only the last tier, so it reorders ties and nothing else — little value for a third multiplier beside field and reference weights. The weight stays in `orderBy` because weights are ordering policy (`fieldWeight` is a child of `relevance()`, never of the filter), and it needs a named child because a bare number (`textMatches("bunda", 1)`) breaks the rule that a query reads as a sentence. Names: `label` is taken by the query label (`head/Label.java`); `tag` would read as a filter on tag entities; `alias` collides with GraphQL's own aliases in the mirrored API; `named` follows Elasticsearch's named queries | [`prototypes/query-design.md`](prototypes/query-design.md) §4.2 (variant V3 and the sentence rule) |
| 2026-11-02 | **The implicit associated data holding computed vectors is not exposed to clients**, not now | Nothing needs it yet; reading it pays off together with the deferred migration form (export vectors with their fingerprints, import them elsewhere), and both can come later under a reserved name | — |
| 2026-11-03 | **An analysis step's place is its type, on both sides of the wire.** On the client `AnalysisStep` is sealed: every `AnalysisSteps` factory returns the type of the places its step serves — text phase, tokenizer, further splitting, words phase, attribute normalization; `lowercase` and `ascii-folding` serve the words phase and normalization, `remove-characters` the text phase and normalization — and each schema editor accepts only the type of its slot, so a step placed where it cannot run does not compile. A description read back from storage or received over an external API carries no place (`AnalysisStep.of`) and the server checks it. On the server `FulltextAnalysisStepFactory` is sealed to four phase interfaces, so a provider cannot declare a phase its operation does not deliver; only text and words steps act per side and declare which | **A runtime check alone** — one description record, the phase checked by the server when it adopts the schema — was the cheaper option, and it is still what guards an untyped description; *rejected as the only guard because* a misplaced step then fails at schema validation on the server, far from the line that wrote it, and the aim is that a wrong declaration cannot be written at all. The cost is seven public marker interfaces and a description that is no longer a record; equality stays by name and parameters whatever the type, so a description read back equals the one its factory made | `AnalysisSteps`, `AnalysisStepDescription`, `io.evitadb.spi.analysis.FulltextAnalysisStepFactory` |
| 2026-11-03 | **The fulltext step SPI works on Lucene types** — a text step wraps a `Reader`, a tokenizer is a Lucene `Tokenizer`, splitting and words steps wrap a `TokenStream` — and its JavaDoc says so: it is a server-side contract, weaker than the client API, which never depends on Lucene and describes steps by name and parameters only | Every step acts on Lucene's term buffer anyway, and a `TokenStream` already carries what a step needs beyond one word in, one word out: positions and their gaps, offsets, the keyword flag of a protected word, several terms at one position. **An abstraction of evitaDB's own** would shield providers from Lucene releases — *rejected because* it re-models all of that and converts every token to Lucene and back on the path tuned for latency and allocation. A Lucene release that changes these types may change the SPI; worth revisiting once third-party providers exist and an upgrade breaks them | `io.evitadb.spi.analysis` |
| 2026-11-03 | **A searchable attribute or associated data carries a default ranking weight in its schema — a fractional number on the scale and of the type of the query's `fieldWeight`** — and the query overrides it item by item. The effective weight, most specific first: `fieldWeight` in the query, a query profile (#12), the schema default, the engine default (1 for the entity's own fields, lower for referenced entities, value open). It is read at ranking time only — never in the postings, the impact byte or the field's fingerprint — so changing it never retires a field; it is not scope-aware. The type is signed, the engine refuses negative weights for now: whether a negative weight may demote is open until learning-to-rank measurements. **Zero is allowed** — a learner produces it (L1 regularization zeroes a weight out), and it means: search the field, do not rank by it | It is the 2026-11-02 rule *schema defaults, query overrides* applied to fields: without a default every client lists `fieldWeight` for every field in every query, or depends on query profiles, which F1 does not have. The reading of 2026-10-09 — weights are passed in the query, profiles are only a shortcut — never rejected a schema default; it only dropped out. Now is the cheap moment: F1 is unreleased, so one more nullable value on the searchable mutations needs no backward-compatible reader. **The four-level `SearchWeight` enumeration** of schema-design §6.3 / S5 — *rejected because* the weights are meant to be learned (2026-10-15) and a learner outputs fractional numbers (*AI-Powered Search*'s linear model: 0.345 / 0.266 / 0.080 on z-normalized per-field BM25); the query's `fieldWeight`, the reference weight and the field-weight rule all multiply numbers, so an enumeration would need a mapping table and still could not hold a learned value. Caveat for the learned path: a linear model cannot express the rule's maximum, so a learner feeding a profile has to optimize the rule itself (`fieldWeight` and *t*) | [`prototypes/schema-design.md`](prototypes/schema-design.md) §6.3 (superseded); [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) part 3 §4 |
| 2026-11-03 | **A further query token narrows the matching entities term by term only while they are at most 10,000** (`FulltextFormula.NARROWING_MATCHING_LIMIT`); past that the token builds its union and intersects it once. Below the limit the walked-values estimate decides as before — narrow when `termCount × matching < summed postings` | The estimate alone underprices narrowing a wide matching set: each term's intersection is a pass of its own over many containers, which counting walked values does not weigh, so plain queries of two common words on the CMS corpus stayed 1.28× slower in the overnight forked A/B against the build before F1's query-path changes, in which every token took its union. **All unions first, intersected by their true size** (that earlier shape) — *rejected because* it wins only that one cell of the probe (0.81) and is 9–51 % slower in the seven where the matching set stays small. **A cost factor on narrowing** — *rejected because* it moves the boundary for small matching sets too and slowed the medium-frequency queries. The limit is hand-set: the measured plateau runs from 7,000 to 10,000, below it the e-commerce queries slow down, above it the CMS gain fades — a retune stays inside the plateau | Verification: *F1: the phase-one posting feed*, "The narrowing limit" |
| 2026-11-04 | **F1b implements the submitted-search rules of `textMatches`; the as-you-type mode comes with the suggester in P3.** The surface-form lane is built beside the stem dictionary | A second typing-mode filter was rejected because it would overlap `suggest` and confuse filtering with the preview requirement. The lane recovers typos that stemming puts out of reach and unfinished endings that no stem prefixes; a stem-only path cannot do either | *Verification → F1b*; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §3, §7 |
| 2026-11-05 | **The intra-leaf seek is built and used by the typo walker** (`b6e2fd80c5`, `2a4d3d78a3`): binary-search the current leaf, descend from the root only beyond it | Reopening a cursor per rejected range repeated a root descent even for a target in the current leaf. Sequential read-ahead was rejected because the earlier production-shape measurement made it slower; the seek keeps the walk strictly advancing | *Verification → F1b*; [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) §5.4.1; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §2.4 |
| 2026-11-05 | **TYPO precedes EXACTNESS, then impact, in the composite; a split word stays one mandatory OR of its original and parts**, ranked by coverage | Separate mandatory parts were rejected because a document containing only one part must still match. Counting expansions was rejected because duplicate hits inflate coverage. Summed exactness class ranks were rejected because byte saturation could let a high-impact prefix outrank an exact match on a TYPO tie; counting non-exact words preserves that order within the query-word limit | *Verification → F1b*; `FulltextPhaseOneScorer`, `FulltextWordRankingFunctionalTest`; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §8 |
| 2026-11-05 | **Typo policy is server-wide and query-side only**, in `FulltextOptions` / the `fulltext` YAML section, mapped to `FulltextTypoParameters` at startup: restart to change it, no schema setting, per-query override or reindex | The settings change matching, not stored tokens, so schema configuration would couple a free query-side change to index identity. Per-query overrides are deferred to the suggester's design because a typing-mode switch belongs with the preview requirement | *Verification → F1b*; `FulltextOptions`, `EvitaConfiguration`; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §9 |
| 2026-11-06 | **Option C lands: one walk at each variant's edit budget**, rather than the one-edit → two-edit cascade | The cascade was rejected because C returns identical results in the night run, takes 0.85–0.91 of its time in every complete-word cell (every interval below 1), is neutral on fragments and allocates 8–10 % less. The widest walk already classifies each hit's distance | *Verification → F1b*, night comparison; `FulltextSingleWalkEquivalenceTest` |
| 2026-11-06 | **Option B, the allocation-free character-bound seek, is rejected** | Identical night results and 0.44–0.50 of complete-word allocation do not pay for 1.32–1.48× time on complete words and 1.15–1.20× on fragments, slower in all six rounds. Revisit only with a profile explaining where that time goes; none was run | *Verification → F1b*, night comparison |
| 2026-11-06 | **Cap 100 terms per prefix and typo leg**, replacing the 50 of the 2026-10-20 row; exacts remain uncapped, the cap counts the union of stem and surface candidates per profile group | Keeping 50 was rejected because the e-commerce replay keeps only 98.45 % of mistyped-fragment recall against 99.86 % at 100; real phrases reach 100 % at 100 and fragment top-20 overlap reaches 99.97 %. The night cost is at most about 0.1 ms per fragment query, with intervals including 1; complete words do not need a separate lower cap. The later CMS evidence exposes the remaining unfinished-word loss | *Verification → F1b*, cap replay, real top-20 and CMS census; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §5 |
| 2026-11-06 | **`minLengthTwoTypos` stays 8** | Raising it to 9 or 10 was rejected because the by-token time gains (0.74–0.75 / 0.58–0.60) remove two-edit matches on 8- / 8- and 9-letter words; at 10 an intended two-typo word goes from 7,257 hits to none. The whole-query gain is at most about 0.4 ms, and the server setting remains available to anyone who wants that trade | *Verification → F1b*, night comparison; `FulltextTypoParameters` |
| 2026-11-06 | **The postings safety net uses predicted time: `max(25 ms, 25 ns × N)`**, with exact postings reserved first and a global stop at the first overflowing inexact stem | Wall clock was rejected because replicas, paging and load would make the same query answer differently. The proportional budget alone was rejected because it cuts harmless real searches on small catalogs; the fixed floor prevents that. Exacts survive even above the limit. Skip-and-continue was not chosen: the e-commerce drop-rule comparison was moot (under 0.1 % of fragments affected), and the owner chose to stop at the limit | *Verification → F1b*, postings budget; `FulltextPostingsBudget`; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §5, §10 |
| 2026-11-06 | **An unfinished final stop word kept only for completions leaves the query if the budget cuts all of them; the remaining words are priced again for their own count** | Keeping the emptied stop word was rejected because completions are guesses, while the exact words are what the user typed. Keeping the old word count was rejected because the allowance must describe the query that remains | *Verification → F1b*; `FulltextPostingsBudgetIntegrationTest$Planning#shouldDropUnfinishedStopWordWhenBudgetCutsItsCompletions` |
| 2026-11-09 | **Strength is a 16-bit lane below EXACTNESS, and every score source scores every candidate before the top N is taken.** Bits 39–24 of the composite hold an unsigned fixed point with scale 8 (resolution 0.125, range 0–8191.875) that saturates; the low 24 bits stay reserved. A place weight multiplies through a 256-entry table built in exact integer arithmetic over the float's mantissa and exponent (half up), and *t* applies as its exact binary rational, so equal inputs give equal bits on every replica. One `FulltextScoringPolicy` per processing schema is resolved before the empty-index shortcut and hashed into the formula. Each `textMatches` and each reference place scores all candidates; the result takes quality from the best source and strength by the 2026-11-02 rule; the top N is selected only after combining. Targets of one reference place collapse to the best, and the 0.5 reference weight applies once | An 8-bit lane holds one impact, not a weighted sum with its *t* bonus. Floating point was rejected because the composite must compare equal across replicas and stay one unsigned `long`. Selecting a top N per source (the earlier `RelevanceSorter`) drops a candidate that a second source would have lifted. A `BigDecimal` table built in every scoring call was rejected as an estimated 50 µs per place per query on the hot path; filter-only queries build no table at all. A policy taken from the owner schema was rejected because `hierarchyWithin(…, textMatches(…))` searches the hierarchy collection's fields and threw, or silently used the owner's weight on a shared field name. **Known limit:** one reference level — a target's own `entityHaving` / `groupHaving` sources (Product → Brand → Country) do not reach the owner | `FulltextScoringPolicy`, `FulltextScoreCombiner`, `FulltextPhaseOneScorer#scoreAll`, `RelevanceTextSorter`, `ReferenceOwnerFulltextScoreAccessor`; `FulltextProcessingSchemaFunctionalTest`, `FulltextPhaseOneScorerTest`, `FulltextFormulaTest`, `ReferenceOwnerFulltextScoreAccessorTest` |
| 2026-11-09 | **Inside a place the query words add up; several values of one place count by their best value; `entityHaving` and `groupHaving` of one reference are two places.** A place's strength is the sum over the query words of each word's best weighted impact there, a split word once, saturating. Each element of a `String[]`, each text an associated-data expression extracts and each pooled reference-attribute value is analyzed and normalized on its own, and a term stores the best value's impact; the length table keeps the total length. Reference places are keyed by reference, mapping kind and the originating `entityHaving` / `groupHaving` constraint **compared by value**: equal constraints are one place, as two equal top-level `textMatches` already share one memoized formula, and the copies per target scope, per reduced index and per virtual partition collapse to the best | **Maximum over the words of a place** — *rejected because* for "kožená bunda" a product with both words in the name tied at *t* = 0, and at *t* > 0 lost to one with a word in the name and a word in the description; Elasticsearch's best-fields mode also sums within a field. **One BM25 over the concatenated values** (Lucene's multi-valued field; the earlier design, recorded only in `FulltextIndex`) — *rejected because* `["green", "green!", "green?"]` outranked `["green green"]` (impact 224 against 215) and appending an unrelated long value weakened a strong match; the 2026-11-02 rule already says the values of an array collapse to the best. Per-value scoring at query time would need postings per value; the format is unreleased, so no reader is needed. **Entity and group as one place** — *rejected because* a product matching both the parameter value and its group would rank like one matching either, while distinct `textMatches` combine by the rule. **Keying a place by the constraint object's identity** — *rejected because* the ranking then depended on whether the client reused one constraint object or built two equal ones: the same printed query reversed its order on both execution plans. Consequence: at *t* = 1 with equal weights, both words in one place and the words split over two places tie | `FulltextPhaseOneScorer#scoreAll`, `FulltextIndex#analyze`, `FilterByVisitor#getAdditionalFulltextScores`; `FulltextPhaseOneScorerTest` (`shouldSumWordsWithinName`, `shouldCountSplitWordStrengthOnce`), `FulltextIndexTest` (`shouldRankAndUpdateBestArrayValue`), `FulltextFieldAnalysisFunctionalTest`, `FulltextProcessingSchemaFunctionalTest` (`shouldCombineEntityAndGroupPlaces`, `shouldIgnoreEqualChildObjectSharing`, `shouldCollapseTargetScopes`) |
| 2026-11-10 | **The reference-row dictionary stores each (value, referenced entity) link as ALL, EXCEPT or HOLDERS and keeps no owner set per referenced entity.** Beside the fulltext union of each reference-attribute field generation sits a `ReferenceFulltextValueIndex`: raw value → id, analyzed term → values, value ↔ referenced entity, the row count R(t) of each referenced entity and the count C(v,t) of rows carrying a value. A link is ALL when every row to *t* carries *v* (no set stored), EXCEPT when the stored owners lack it, HOLDERS when only the stored owners have it. A query resolves a link only against the owners of a partition it already holds — a reduced index, the owner of a virtual row, the partitions found at type-level discovery — and combines the matches of one word at one referenced entity per field first (ALL dominates, HOLDERS united, EXCEPT intersected), so the work per partition does not grow with the number of matching values. **Duplicate (owner, referenced entity) pairs share membership**: the words and sibling conditions of `referenceHaving` may combine across the two rows of such a pair, and a negation may miss the owner | **An owner set per referenced entity** (the first design of this dictionary) — *rejected because* it was the largest heap block of that design (about 2–5 MiB per field in its sizing) and nothing needs it: every write event reconciles one owner's own rows, and every query evaluates a body inside a partition whose owners it already has. The 2026-11-02 row's per-entity owner map survives as the EXCEPT / HOLDERS set, stored only where the rows to one target disagree. **Resolving each matching value separately** — *rejected because* a referenced entity with many partitions (representative attributes) and many matching values cost partitions × values bitmap operations, quadratic in a measured probe. **Row identities for duplicated pairs** — *rejected by the owner on cost against gain*: they need a row-to-representative-key map that follows representative-attribute changes, pages and rollback of their own and promotion across fields (about 0.5–1.5 MiB per field when 1 % of rows are duplicated, in the design's sizing) for an edge that needs one owner to reference one target twice with different texts. Row ids can be added later without a format break (the format is unreleased). The over-match is pinned by tests | `ReferenceFulltextValueIndex` (`reconcile`, `lookup`, `getEnrolledOwners`), `ReferenceFulltextFormula`, `FulltextIndexMutator`; `ReferenceFulltextValueIndexTest`, `ReferenceFulltextFormulaTest`, `FulltextWritePathTest$ReferenceValues`, `FulltextReferenceHavingFunctionalTest` (`shouldPinDuplicatePairLimitation`) |
| 2026-11-10 | **Direct text inside `referenceHaving` ranks by the reference attribute's own union impacts, masked to the owners whose row matched, with that attribute's `searchWeight` and no 0.5 factor; equal constraints are one place.** The place is keyed by reference name, a direct-text kind and the `textMatches` compared by value, apart from the `entityHaving` / `groupHaving` places of the same reference. A text under an odd number of negations in the body adds no positive score. The bidirectional rewriter declines a body with direct text, fetching references filtered by text stays refused, and `textMatches` stays forbidden under `userFilter` through a reference body too | **Impacts of the matching row only** — *rejected because* the union keeps one impact per (field, term, owner); per-row impacts need postings per row, the heap the dictionary was built to avoid. The mask still decides who scores, and a negated text scores nobody: otherwise `not(textMatches(x))` would rank an owner admitted through another row by the text it excluded. **The 0.5 reference weight** — *rejected because* it discounts text of another entity reached through a reference, while a reference attribute is the owner's own data with its own `searchWeight`. **One place per constraint object** — *rejected* for the reason of the 2026-11-09 row. **Answering through the counterpart reference** — *rejected because* the dictionary and the score place belong to this reference's field in the owner's global index | `TextMatchesTranslator#resolveReferenceText`, `ReferenceFulltextScoreAccessor`, `FilterByVisitor#registerOwnerFulltextScores`, `FilterByVisitor#isOutsideUserFilter`; `FulltextReferenceHavingFunctionalTest$Ranking`, `$Validation#shouldRefuseDirectTextUnderUserFilter` |
| 2026-11-10 | **A reference attribute may be searchable only in a scope where its reference is indexed, and `textMatches` directly inside `facetHaving` is refused.** `ReferenceSchema` validation refuses `searchable` beside the existing `filterable` / `sortable` / `unique` rules, per scope, and - symmetric with `filterable` - so do `SetAttributeSchemaSearchableMutation` when it is applied and `SetReferenceSchemaIndexedMutation` when it would withdraw the index; unlike the other three the validation also covers an attribute a reflected reference inherits - the fulltext write path consults the attribute alone, so the exemption that is harmless for a reduced index that never exists would still store words; `facetHaving` refuses a `textMatches` anywhere in its body outside a container that leaves the reference (`entityHaving`, `groupHaving`, the children filter of `includingChildren` / `includingChildrenExcept`), which search the entity they lead to as before | **Keeping searchable data of a reference that is not indexed** (the union and the row dictionary were maintained regardless) — *rejected because* `referenceHaving` refuses such a reference, so every write paid for rows no query could read; the owner wants nothing indexed that no search uses. Changing either flag over stored data is a reindex, which #409 owns. **Gating only the row dictionary on indexing** — *rejected because* it needs a drop or retire step when the flag changes, or a re-indexed reference reads stale rows. **Accepting text in `facetHaving`** — *rejected because* nobody designed it: it ran with partition-discovery semantics and no ranking source, and a facet is chosen by what its rows hold, not by searching them | `ReferenceSchema#validateAttributes`, `FacetHavingTranslator#translate`; `SearchableAttributeSchemaTest#shouldRefuseSearchableReferenceAttributeOfReferenceNotIndexed`, `#shouldRefuseInheritedSearchableAttributeWhereReflectedReferenceIsNotIndexed`, `#shouldRefuseWideningSearchabilityBeyondReflectedReferenceIndex`, `FulltextReferenceHavingFunctionalTest$Validation#shouldRefuseDirectTextInFacetHaving`, `#shouldAcceptFacetEntityAndGroupTextInFacetHaving` |
| 2026-11-10 | **A reference may declare `searchableThrough(ReferenceSearchMode.COMPOSITION, weight)`: the searchable text of the entities it references counts as the owner's own text, composed when the query runs.** The mode is per scope and needs the reference indexed with `REFERENCED_ENTITY` and a managed target there. A declaration, an index withdrawal or a retarget that breaks this is refused when the mutation applies; for a reflected reference whose indexing is still inherited from an unbound original, the check waits for session close. Nothing on the target side is ever refused. The weight is one value for all scopes, finite and `>= 0`, default 0.5; annotation scope entries that declare different non-default weights are refused instead of one silently winning. A reflected reference does not inherit the declaration but may declare its own. The schema builder never merges two declarations, nor an index or target change of the reference across a declaration, because the checks replay the mutations in order (`InternalSchemaBuilderHelper#isOrderedSince`). The setting is metadata only: no index stores anything for it, so declaring, removing or reweighting it applies to the next query | **Composition at index time** (the 2026-08 schema sketch, prototype design §6.8: copy the target's text into the owners' postings) - *rejected because* one edit of a block shared by N owners rewrites N owners' postings in every locale, and switching it on over existing data would wait for the reindex of #409 while results stay silently incomplete; query time costs matched targets × their owners per query instead. **The enum shipping `ASSOCIATION` refused** - *rejected because* an API value that always fails is a trap; adding the value later is additive. **A boolean instead of the enum** - *rejected because* `ASSOCIATION` would then need a second method, against the 2026-11-02 rule that the mode is visible in the API. **Inheriting it on reflected references** - *rejected because* composition has a direction: a content block is part of a product's page, the product is not part of the block's text. **Last scoped weight wins in annotations** - *rejected because* 0.2 in one scope and 0.8 in another asks for per-scope weights the model does not have, and using one of them silently produces a schema nobody declared | `ReferenceSchemaContract#getSearchableThroughInScopes`, `#getSearchableThroughWeight`, `SetReferenceSchemaSearchableThroughMutation`, `ReferenceSchema#validateSearchableThrough`; `ReferenceSearchableThroughSchemaTest`, `ReferenceSearchableThroughTest`, `ReferenceSearchableThroughSerializationTest`, `ClassSchemaAnalyzerTest$SearchableThroughAnnotations` |
| 2026-11-10 | **A plain `textMatches` composes declared references at query time by lifting the target's matching terms into owner space.** Each query word is also expanded in the target collection's own fulltext index, in every scope the query processes; each matching target is replaced by its owners from the owner's reference partitions in the formula's scope (one lookup per distinct target per reference and scope), and the lifted terms join the owner's word rows. Membership, quality lanes and place scoring are therefore unchanged: words may split across own places and several referenced entities, and the intersection is taken at the owner. Every searchable target place is its own owner place (a query-local id shared across target scopes), weighted target `searchWeight` × reference weight; the referenced entities are items of that place, so an owner takes the best impact among its targets. Selectors and text directly inside `referenceHaving` never compose; a nested plain `textMatches` on the target composes one level relative to that collection. The budget prices an inexact lifted term as target postings plus owner fan-out and keeps exact lifted terms like own exact terms; lifted impacts are computed only when scoring reads them | **A separate score source per reference** (as `entityHaving(textMatches)` is) - *rejected because* words would then have to match within one source, so "leather" in the name plus "winter" in a block would not match, against the decided flat places. **Copying target text into owner postings** - rejected in the schema row (write amplification, reindex). **Pricing only the target postings** - *rejected because* the work is target postings × their owners; a word in a block shared by thousands of owners would pass a budget it then exceeds. **Eager impact aggregation** - *rejected because* filter-only queries would pay the fan-out twice. **Composed places sharing the target's physical field id** - *rejected because* it collides with an own place of the same id and splits one target place into several across scopes (pinned by `shouldKeepComposedPlaceSeparateFromOwnPhysicalField`, `shouldKeepOneComposedPlaceAcrossTargetScopes`) | `TextMatchesTranslator#resolveSources`, `FulltextTermLifter`, `FulltextPostingsBudget#retainLifted`, `ImpactView#deferred`; `FulltextCompositionFunctionalTest`, `FulltextTermLifterTest` |
| 2026-11-10 | **The attribute selector is `inAttribute` and names one or more attributes.** `inField` is renamed after the kind of place it selects, beside the coming `inAssociatedData` and `inReference`. `inAttribute("a", "b")` searches the union of the named searchable attributes and equals `inAttribute("a"), inAttribute("b")` in matches and scores; a name repeated within or across selectors counts once; inside `referenceHaving` the names are the reference's attributes; any selector still disables composition. A selector without a name is refused, never read as "every attribute" - that is the explicit `inAttributeAll()` of the selector step. The single-name constructor stays the descriptor `@Creator`, so the external APIs can keep one name per classifier key. The Kryo registration id is kept and the format is unreleased, so there is no reader for the single-name form | **Keeping `inField`** - *rejected because* a field is any searchable place (attribute, associated data, reference attribute), so the name cannot tell the sibling selectors apart. **Several names in the weight constraints** (`attributeWeight("a", "b", 3.0)`) - *rejected because* weight constraints follow the name-first convention and a name list would have to follow the number. **`inAttribute()` meaning every attribute** - *rejected because* a dropped or empty argument would silently widen the search | `InAttributeTest`, `FulltextCompositionFunctionalTest#shouldUnionSelectedAttributesWithoutComposingTargets`, `FulltextReferenceHavingFunctionalTest#shouldUnionSeveralReferenceAttributes`, `QuerySerializationTest` |

### Query-side decisions

<table>
<thead>
<tr><th>Date</th><th>Decision</th><th>Why the alternative lost</th></tr>
</thead>
<tbody>
<tr>
<td>2026-10-09</td>
<td>Keep text in the mandatory filter. A blank input drops the constraint. A non-blank input that leaves no
searchable word matches nothing. Reject text anywhere under <code>userFilter</code>.</td>
<td>Facet counts and paging need the same base search. Treating an analyzed-empty search as absent would
make a submitted string of only punctuation or stop words select the entire remaining catalog.</td>
</tr>
<tr>
<td>2026-10-09</td>
<td>Use native EvitaEL access to complex associated data, with one optional extraction expression per place
across scopes. Keep using the stored expression for an existing field generation until #409.</td>
<td>A path-only grammar would duplicate EvitaEL access and spread. Switching immediately to the new
expression would make removals analyse different text and leave phantom postings.</td>
</tr>
<tr>
<td>2026-10-29</td>
<td>Share ASCII folding with attribute normalization. Keep English possessive, stop words and stemming
separate. Central European stemming steps that fold accents own the fold.</td>
<td>Separate folding implementations would drift. A string allocation per token would add about
229 million allocations on the CMS corpus. Bundling English stop words would hide a resource.</td>
</tr>
<tr>
<td>2026-10-31</td>
<td>Make word/number splitting opt-in at language level. Require a finished schema to resolve every
analyzer and resource a field uses. Keep explicit built-in language chains.</td>
<td>Universal splitting expands postings on prose workloads. Falling back after removal would silently
take the affected fields out of search. A single generic chain would change the built-in terms.</td>
</tr>
<tr>
<td>2026-11-03</td>
<td>Align the query on one split per locale and run the words phase per compiled analyzer group. Equal
query text phases can run before the split. Differing phases run once per word after a raw split.</td>
<td>Independent splits can disagree about which spans are the same mandatory word. A single field's
text phase would impose its word boundaries on all the other fields. The shared raw split can cost recall
where another text phase would have removed a delimiter.</td>
</tr>
<tr>
<td>2026-11-09</td>
<td>Name the searchable places by kind in the public query model. Use named selectors and weights
for attributes, associated data and references, with classified keys on the web APIs.</td>
<td>A unified field namespace needed new schema names and collision rules and hid the context that
drives editor completion. A generic name-value constraint lost the attribute and reference classifier.</td>
</tr>
<tr>
<td>2026-11-10</td>
<td>Share row-level text membership for duplicate owner/target pairs.</td>
<td>Per-row identities for duplicate pairs add state and complexity for an edge case. Words and sibling
predicates can combine across the duplicate rows. A negation can miss that owner.</td>
</tr>
<tr>
<td>2026-11-14</td>
<td>Keep the cross-place tie-breaker at 0.3. Judge catalog ranking on the product families a shopper sees.</td>
<td>Zero appeared better on raw entity keys because parents and variants were scored separately. On
families, 0.3 beat zero for submitted search and autocomplete. See <em>Verification</em>.</td>
</tr>
<tr>
<td>2026-11-17</td>
<td>Selectors behave as if only the chosen places were searchable, including analyzer and budget choices.</td>
<td>Taking a subset of the plain answer would let excluded places impose words, alter splitting and spend
the selected places' term budget. A narrowed selection can therefore add matches.</td>
</tr>
<tr id="per-ordering-fulltext-weights">
<td>2026-11-17</td>
<td>Resolve overrides per <code>relevanceText</code> in its ordering scope and apply them when scoring.
Text in segment predicates contributes. Hierarchy-only text provides no ranking source.</td>
<td>A query-wide policy would rule out different weights for different segments. A weight validated
against a hierarchy predicate could be accepted without affecting the order.</td>
</tr>
<tr>
<td>2026-11-17</td>
<td>Use bounded, non-negative <code>BigDecimal</code> for schema and query weights. Print constraint
weights in plain notation.</td>
<td>Binary floating-point loses user-entered precision. Unbounded plain conversion can allocate enormous
strings. Changing the shared decimal formatter also changed released complex-data map keys.</td>
</tr>
<tr>
<td>2026-11-18</td>
<td>Check analyzer behaviour only for changed definitions and explicitly attached fields, in their used
languages. Lower-case self-match is mandatory. Accent-free self-match applies to built-in language samples.</td>
<td>Checking all declared locales, or checking when a write first uses a locale, could refuse ordinary
writes and unrelated schema updates. Mandating accent folding of every author sample would reject supported
accent-sensitive chains.</td>
</tr>
<tr>
<td>2026-12-01</td>
<td>Make diagnostic modes children of <code>queryTelemetry</code> before the 2026.3 release.
Use <code>expandedTerms</code> as the display limit and a separate, general named-entity explanation.</td>
<td>The enum could not take per-mode arguments. Shipping it first would require compatibility shims.
A rank-only explanation could not explain a missing entity excluded by an ordinary filter.</td>
</tr>
<tr>
<td>2026-12-01</td>
<td>Trace an analyzer by catalog, declared name and locale in Java and gRPC management. Report the
fallback phase definitions and let a writer inspect its pending catalog schema.</td>
<td>A query requirement would need a collection, field and search. Accepting arbitrary unsaved definitions
would duplicate builder and validation logic. A saved analyzer can be inspected before fields use it.</td>
</tr>
<tr>
<td>2026-12-01</td>
<td>Support signed entity primary keys in the scorer and the reference-value dictionary.</td>
<td>Assuming positive keys dropped real candidates on the signed half of the key space. The fix preserves
the disk format. New references to target key zero are subject to the separate reservation below.</td>
</tr>
<tr>
<td>2026-12-03</td>
<td>Keep the shared match evaluation and opt-in server classification. Defer the public match summary,
entity provenance and full nested-reference evaluation to semantic search. Count terms lost inside each
field's cap in the query record.</td>
<td>The production response is meant to explain semantic-only results and needs both legs. The server
metric already answers an operational question. Omitting field-local truncation would under-report the cap.</td>
</tr>
<tr>
<td>2026-12-04</td>
<td>Use prefixed public telemetry type names and reserve built-in REST and GraphQL type names at collection
creation and rename.</td>
<td>Generic nested type names collide with collection types. An alias workaround would leave API type
ownership dependent on the current catalog. The accepted upgrade limits are below.</td>
</tr>
<tr>
<td>2026-12-04</td>
<td>Fail immediately on broken diagnostic and indexing premises. Use exact decimal strengths and report
nested search totals where the scorer lacks attributable per-place evidence.</td>
<td>Swallowing invariant failures can publish a plausible but false record. Floats can change the displayed
comparison. Guessing how a nested score breaks down would attribute evidence the sorter never had.</td>
</tr>
<tr>
<td>2026-12-04</td>
<td>In the future re-rank, apply one window after the full segmented order. Equal attribute values share
one position when attribute ranks enter fusion.</td>
<td>A window per segment would multiply the bound and forbid movement across segments. Breaking equal
attribute values by primary key would turn an arbitrary tie into a ranking signal.</td>
</tr>
<tr>
<td>2026-12-05</td>
<td>Build the ranking record from the score accessors of the executed ordering, including when a segment
and the main query share a search.</td>
<td>Reconstructing attribution from planner registration or forcing an index-only plan can explain the
wrong search and make the query being debugged run differently.</td>
</tr>
<tr>
<td>2026-12-05</td>
<td>After a late warm-up schema refusal, block publication and deactivate.</td>
<td>Repair at the end of a partially applied schema batch cannot undo every index and trigger side effect.</td>
</tr>
<tr id="reserve-zero-reference-targets">
<td>2026-12-05</td>
<td>Reserve zero for absent reference targets on new writes.</td>
<td>A target key zero is ambiguous with the reference sentinel, including for external types.</td>
</tr>
<tr>
<td>2026-12-10</td>
<td>Require a resolved collection for <code>explainMissingPrimaryKeys</code>. Accept old name-collision
edge cases in WAL replay and REST/GraphQL schema building.</td>
<td>A primary key alone cannot identify an entity across collections. Legacy fallbacks need a trusted
mutation reconstruction path and a second set of names for existing web API schemas.</td>
</tr>
<tr>
<td>2026-12-16</td>
<td>Keep warm-up recoverable after a refused normalization preflight that installed nothing.</td>
<td>Unconditional deactivation would discard an otherwise publishable catalog. A refusal after an accepted
schema change still needs the publication barrier.</td>
</tr>
<tr>
<td>2026-12-17</td>
<td>Keep fulltext formulas query-local.</td>
<td>Result caching has poor measured reuse inside write windows and must retain scoring state.</td>
</tr>
<tr>
<td>2026-12-17</td>
<td>Move runnable user documentation to #2351.</td>
<td>The demo catalog needs to be rebuilt with searchable places before examples can run. Waiting for that
dataset would keep the implemented query changes in draft.</td>
</tr>
<tr>
<td>2026-12-17</td>
<td>Count <code>SEARCHABLE</code> on searchable attributes, reference attributes and associated data in the
schema capability usage statistics. A request is every field the <code>textMatches</code> selection resolves,
including fields with no postings and constraint-check plans. An update is a change of the field's indexed
value, so an identical rewrite does not count.</td>
<td>Counting only fields that contributed postings would make a field the query depends on look unused
whenever the data happened not to match. Counting every write that names the field would inflate the
maintenance signal with rewrites that leave the index unchanged.</td>
</tr>
<tr>
<td>2026-12-17</td>
<td>Withhold the new <code>ASSOCIATED_DATA</code> and <code>SEARCHABLE</code> usage rows from gRPC clients
that declare a version older than 2027.1. The filter is marked <code>@Deprecated(forRemoval = true)</code>
so it can be found and removed later.</td>
<td>A released 2026.3 Java client throws on an unknown enum value, so sending the rows unconditionally would
fail its whole listing. Mapping them onto existing values would report false data. A separate RPC or field
would add permanent API surface for a transitional problem.</td>
</tr>
<tr>
<td>2026-12-28</td>
<td>Keep one surface key per word phase, folded spelling and stem. Append the contributing field generation
after the display text. A single generation uses the tree's total count. Shared spellings store sorted
<code>id:count</code> pairs. Check ownership before admitting a spelling to any expansion lane.</td>
<td>Checking only the stem accepts a spelling from an excluded or retired field. Separate keys per field
would repeat the spelling during the dictionary walk. Development snapshots with the earlier surface keys
require an index rebuild because the aggregate count cannot identify the original fields. Released catalogs
predate the surface dictionary.</td>
</tr>
</tbody>
</table>

### Why the in-house core won

The three shapes of a Lucene integration each fail on a different driver, and none of them is
recoverable by tuning:

- **Take the top-K and post-filter it in evitaDB** fails on *correctness*, not speed: facet counts
  and histograms need the complete set and cannot be derived from a top-K.
- **Let Lucene enumerate everything** is correct but switches off block-max WAND, the very algorithm
  that makes Lucene fast — what is left is a supplier of per-word document lists, with the full
  integration overhead still paid.
- **Move evitaDB's filters into Lucene** keeps the speed but means reimplementing a substantial part
  of evitaQL inside Lucene, after which there are two independent answers to "what is a valid
  product".

All three additionally pay four permanent taxes: docid↔primary-key translation that cannot be cached
across segment merges, a second storage and format-compatibility line, aligning `IndexWriter` commit
points with catalog versions, and a second replication channel (or divergent merge histories, which
make the same query return a different order on different replicas).

What would reverse this: if evitaDB ever stopped needing the full match set — no facets, no
histograms, no exact totals — the top-K shape would become viable and Lucene's strongest algorithms
would come back into play. That is not a plausible direction for this product, which is why the
decision is recorded as durable rather than provisional.

### The trigram gate constant, and the failure mode of a hand-set threshold

`REQUIRED_NARROWING_FACTOR` admits the accelerated path only while the candidate bound is at most
`distinctValueCount / D`. It shipped at `D = 4` and was retuned to `12`. Both halves of that are worth
keeping, because both will be re-derived otherwise. It shipped under the name
`CANDIDATE_SELECTIVITY_DIVISOR` and was renamed in `666a4e166`; the old name is worth knowing because
it is what an older checkout — or a stale packaged jar — will answer to, which is exactly how the
production run nearly measured the wrong constant.

**How 4 was wrong.** The constant's own JavaDoc derived the right band — "the break-even ratio somewhere
between a third and a tenth" — and then took the wrong end of it, calling `4` "the conservative end" and
arguing the asymmetry correctly: over-caution costs a speedup that was never guaranteed, over-eagerness
costs a regression on a query that used to be fine. But a **larger** factor is the strict one, so within
a band running from `D = 3` to `D = 10` the cautious end is 10, and 4 sits one step from the most
permissive end of the band the author had just written down. Nothing in the code could show it: a
too-eager cost gate produces slower correct answers, never failures. That is the failure mode of a
hand-set threshold, and it is the argument for the planner cost model the constant's last paragraph
already promises — the same paragraph that says this constant is a stand-in.

**Why 12 and not 10.5.** The bisect puts the crossover at 9.52 % posting width at n = 100 000, i.e. a
required narrowing of **10.5×**; the SCAN arm's ±8–11 % confidence intervals put the crossover at
9.5 % ± 1 pp, i.e. a factor somewhere between 9.5 and 11.7. **10 sits inside that band and 12 sits
outside it.** The step past the measurement was bought by three conservatisms the benchmark could not
measure, all argued to point the same way: the corpus produces no
false candidates at all (every candidate the intersection nominated survived the predicate, so the
trigram arm never pays for a rejected one), it is all-ASCII where verification runs ~2× slower per
candidate on decomposed Czech, and its trigram dictionary saturates at ~1 237 keys, making candidate
sets tighter than real text would. The cost of choosing 12 rather than 10 is the forfeited 8.33–10 % band, which wins
1.28–1.53× at n = 10 000 and runs 0.95–1.10× at n = 100 000 — the band where the win was smallest
anyway. That asymmetry is the constant's own argument, used in the direction its author did not: a
forfeited 1.3× is invisible, an introduced 1.3× regression is a bug report.

**The first of those three conservatisms is now measured, and it points the other way.** The
reasoning above sized it as *"30 % false candidates on production text raises the trigram arm's
verification cost ~30 % and moves the crossover from 9.5 % to roughly 7 %"* — and that sizing is
**wrong**, on production data, in direction as well as magnitude. False candidates on the production
corpus are common (median 0 %, p90 **75 %**, max 99.8 %) and the crossover nonetheless came out *higher* than the
synthetic figure, not lower: **10.85–13.09 %** at n = 116 978 real values. The reason is a cost the
sizing assumed away — a **rejected** candidate costs a directory probe and a `String#contains` and
stops there, while a **surviving** one costs a tree descent to read its record set. False candidates
are therefore cheap, and the expensive variable is survivorship. The conclusion the argument reached
(12 rather than 10) survives; the middle premise it reached it through does not, and the numbers below
replace it. The other two conservatisms remain unmeasured, and the third turns out to be
corpus-shaped rather than synthetic-versus-real: the production corpus's `ean` has **1 132** distinct
trigrams, fewer than the synthetic corpus's ~1 237, while its `catalogNumber` has 31 867.

**And not from `1 / mean f*`.** `f* = share × speedup` is the break-even share recoverable from every
cell; seven classes over a 25-fold width range agree on it within ±15 %, which is what makes the model
believable. Its **mean** is not what a threshold is set from, because `f*` is not constant across width
— at n = 100 000 it rises monotonically from 0.082 at the narrow end to 0.110 at 25 %, so the narrow
classes drag the mean down and those are exactly the cells the gate never has to adjudicate.
`1 / mean f*` gives 11.0; the curve where it crosses 1 gives 10.5. The general form of the lesson is
worth more than the constant: **when picking a threshold off a curve, use the curve where it crosses,
not its average over a range you chose.**

**One explanation the data killed, recorded because it is the first one anyone reaches for.** The
depressed `f*` at narrow widths looks like a fixed per-query overhead — planning, session, response
assembly — which would make trigram cost `A + share·n·c_t` with `A > 0`. Fitting a line through the
cells gives a slightly **negative** intercept, so there is no such floor; the curve is mildly
*super-linear* instead, and the cost of serving one unit of share rises ~10 % from the narrow end to
25 %, saturating past ~8 %. The distinction points opposite ways: a fixed overhead would mean narrow
patterns are under-served and the gate could be looser, whereas super-linearity means wide ones are
dearer than linear costing suggests and the gate should be tighter.

## Rejected outright

| Option | Rejected because | Revisit if |
|--------|------------------|------------|
| Embed Lucene as the fulltext engine | The three integration shapes fail on correctness (top-K), on performance (full enumeration) or on duplicated query semantics (filters in Lucene); plus four permanent integration taxes that duplicate subsystems evitaDB already owns | evitaDB stops needing the full match set, or a fourth integration shape appears that keeps both WAND and the complete result set |
| Fulltext in an external engine (Sage/Solr, Elasticsearch) as the runtime | Fulltext, facets, prices and hierarchy cannot be composed in one query across two systems, and the external service lands on the critical path of every search | Kept deliberately as the **fallback**: if the gate fails, this is today's state and the retreat position |
| Document BM25 with maintained corpus statistics | Requires distributed statistics to be comparable — ES and OpenSearch built that phase and leave it **off by default** because it costs an extra network round per query; and it makes the score non-deterministic across replicas | Quality on the CMS profile demands it — then BM25F is a scoring-function switch over the same structures (IDF from bitmap cardinality at query time), planned as phase F3 |
| Index term positions for phrases and proximity | The largest single cost in the index, for a signal that a top-K re-rank recovers; `match_only_text` in ES/OpenSearch ships exactly this trade-off | P4 measures the re-rank as insufficient for the CMS profile, or highlighting turns out to require positions |
| Copy the text of referenced entities into the referring document (the market's answer to interlinked content) | Multiplies data volume and turns every edit of a shared content block into a rewrite of many documents — it is what the current e-shop layer does and what hurts | Never as the primary route; index-time expansion of the *postings* (a few bytes per word–page pair) or query-time translation through the reference index are the two candidates |
| Full inline definition of the rank profile in every query (the Elasticsearch shape) | Elasticsearch is the only one of the five that sends the scoring function in every query, and the only one where ranking logic systematically settles in client applications — an empirical argument, not a preference | Never as the *main* route; the inline form nonetheless stays a fully fledged notation for tuning in the query console, because a profile has to be extractable from a tuned query |
| A dedicated `session.suggest(...)` method | Does not escape the must-match filter (a suggestion has to be intersected with it), forces two round trips per keystroke for a rich dropdown, and no engine has one at API level | P3 measures the query-pipeline overhead as fatal against the 5 ms budget — then it is added *beside* the require form as an optimisation, never instead of it |
| `float[]` added to `EvitaDataTypes` for embeddings | Breaches the principle that keeps floating-point out of indexes wholesale, not just for vectors; a dedicated `VectorEmbedding` type without `Comparable` cannot be marked filterable/sortable and skips the eight-layer schema-change cost | The vector branch needs values that must also be filterable or sortable in their own right |
| A string mini-grammar for match strictness (`"3<90%"`, Lucene syntax in the query argument) | The engine parsing its own grammar out of a user-supplied string is exactly how the old solution leaked Lucene syntax into a public HTTP API, complete with its failure modes | Never; a typed shape (enumeration or child constraints) carries the same expressiveness |
| **P1** — one catalog-wide term dictionary instead of one per (collection, locale, scope) | Only the term *strings* could be shared: postings name primary keys, which every collection numbers on its own, so a shared tree still holds one posting list per (collection, field, term). The strings are a small part of the index. On the CMS corpus the dictionary with its postings weighs 477 MB of the index's 700 MB (measurements part 2.4). Its 1.14M front-coded keys are estimated, not measured, at 10–15 MB, about 2 % of the index. Only the vocabulary the collections have in common could be saved, and in both measured corpora one collection holds nearly all of it. Against that saving: the key order (field, term) that makes a prefix expansion one contiguous cursor walk does not survive a collection component in the key, and a catalog-wide string → id table with per-collection postings turns that walk into a walk plus a probe per collection and adds an id → string directory of its own. Every fulltext write of every collection would land in one shared transactional structure, the one-namespace contention the catalog-wide value-ids analysis already declined. Dropping a collection would need a cleanup pass with per-term reference counts, where today it drops the collection's own pages. Each (collection, locale) index keeps its own analyzer under the mismatch policy, and one shared term space would tie collections to a single analyzer per locale | A catalog appears with several collections of comparable size and a largely shared vocabulary, **and** a measurement of the key column, not this estimate, puts the shared share at a level that matters. The heap is in the postings and impacts: the markup tokens of the CMS bodies and the surface-form dictionary mode (+717 MB) are the bigger levers |
| **P1** — the impact sidecar *beside* the term dictionary, keyed by P8's stable value ids (`ValueLifecycleSink` for birth and death) | Two of three investigations preferred it, for keeping the general-purpose tree free of a fulltext concept, and on latency and memory it ties with the in-tree column. It lost on what happens at a write: the two structures commit separately, so the sidecar needs an owner-sequenced commit — a second `getStateCopyWithCommittedChanges` over the same bitmap layer fails with "Item has been already discarded!" — and it is a second persisted structure whose misalignment with the postings is **silent**, where the in-tree column is aligned by construction | The leaf-column seam (open item, 2026-10-06) is built and a column behind it turns out not to fit the leaf's operations — or a second consumer needs impacts without the dictionary |
| **P8** — persist the trigram postings as paged leaf pages, at any granularity (leaf page / one record per key / hash shards) | Measured, not argued: all three rewrite *whole postings*, and the postings a write touches are the big ones — a touched key carries **30.7×** the bytes of an average key. One new `article/title/cs` value touches ~86 keys and rewrites **~4.8 MB** at the per-key floor, **4 285×** what a delta journal would append; at the current 512-key block, **94.1 % of every byte written is a bystander**, and no block size ≥ 8 comes within 2× of the floor. Granularity only sets the constant above a floor that is a fixed *share* of the whole index and grows with the corpus | The real fork is whole-posting rewrite versus delta journal, not granularity — so revisit only with a journal design, never with a different block size |
| **P8** — a delta journal for the postings | Not rejected on its numbers (it is the only scale-free row in the write-amplification table, flat at ~1.1 kB per new value at every batch size) but on what it would be: a second write-ahead structure inside an engine that already treats a flush failure between durability and merge as unrecoverable-by-retry, whose central parameter would be compaction cadence, because folding a journal into a base snapshot is a whole-index rewrite by construction. The bulk rebuild then removed the reason to persist anything at all | Catalog open becomes rebuild-dominated again — a much wider opt-in attribute set, or many collections carrying one — and the ~4 s bulk figure stops being affordable |
| **P8** — a flat open-addressing `long[]`/`Object[]` posting table | This is the spike's own §35.2 winner (1.1–1.6 ns/lookup against 4.5–28 ns boxed, 40–60× against binary search) and it still lost: an immutable published table clones both spine arrays on every commit that touches one posting, and the probe advantage is worth under a microsecond on a query whose verification phase runs tens to hundreds of microseconds | Never for the persisted/transactional structure. A flat table remains right for a **rebuilt-on-load, read-only** derived cache, which is what the spike actually measured |
| **P8** — Shape Q for reduced-index plans (cross into the reduced tree carrying values, probe by value) | **Deferred, not rejected.** It has a real per-index cost advantage — the probes are cheap exactly where Shape P's operand is largest — and an exact precedent in `AttributeInSetTranslator`. But it needs a new `InvertedIndex` accessor, a second typed memo (`computeOnlyOnce` stores `Formula`; Q's artefact is `Serializable[]`) and a hand-seeded staleness token set, which is a lot of new surface for a measurement nobody has taken. The fact that makes it *possible*, and that a re-proposal should not re-derive: a reduced index's normalizer and comparator are provably identical to the global tree's, because both are pure functions of the attribute schema and the `AttributeIndexKey`, and the normalizer is idempotent — so values recovered from the global tree probe into a reduced one with no conversion | Shape P is measured on a real fan-out and the per-index AND shows up as the dominant term. Shape P is the baseline Q has to beat |
| **P8** — defer the fold and hand back a `DeferredFormula` | Measured worth ~0 % as shipped and 5–11 % at best in the other direction, because the expensive half is spent before any formula exists. The deciding argument is therefore simplicity, not cacheability — and the ceiling on what deferring could save is the OR itself (10–17 % of the path on wide patterns, 39–44 % on rare ones), reached only when a formula is built and then never computed | The `probe`/`isWorthResolving`/`resolve` split lands, at which point deferring and memoising become the same question and the memo answers it better |
| **P8** — a shaped gate, `w ≤ n / (D₀ + D₁·log n)` | More parameters than there are measured points, fitted around one unexplained knee — and the constant's own comment already names the planner's cost model as its replacement, so a shaped gate would be a second crude stand-in built on top of the first | **The revisit condition was declared met on the synthetic ladder, and the production run has withdrawn it.** The synthetic `1/f*` of 7.8 → 11.0 → 17.8 across n = 10⁴/10⁵/10⁶ reads as a law in `n`; a production corpus's three real attributes want **7.6–9.2 at n = 116 978**, i.e. *less* narrowing at a larger `n` than the synthetic 100 000 cell asked for. A shape fitted in `n` would therefore be a curve through the wrong variable. What the two runs jointly show is that corpus character dominates `n` over this range, and neither a scalar nor a shape in `n` can see it — see the corrected reading in *Verification* |
| **P8** — `Long.hashCode` as a shard function over packed trigram keys | It discards code points 2 and 3 entirely whenever cp2 < 2048 — i.e. all Latin, Greek, Cyrillic and every NFD combining mark — so the shard *is* the first code point: S = 256 and S = 1024 come out byte-identical, and it scored worse than every other option measured | Never with `Long.hashCode`. A MurmurHash3-mixed variant behaves sanely but is then just coarser key granularity with no upside and no ordered-key locality |
| **P8** — refuse a capability *withdrawal* at the schema boundary, or clean the value-id column up live | The refusal reverses two written decisions and would leave users no way to switch an index off without deleting their data; the live cleanup is blocked outright, because `removeValueIdMinter` refuses to run inside a transaction on a populated tree. What shipped instead makes the lockstep invariant unconditional at the index level | A reindexing story exists at all — the same prerequisite that gates `searchable()`. The orphaned id column is a memory cost, not a correctness one; see *Consequences* |
| **Typo** — typo tolerance as a `TokenFilter` inside `BuiltInAnalyzers` | An analyzer is a normalizer: the same chain runs over the value and over the query and has no access to the dictionary, while typo tolerance needs one query term *and the whole dictionary* and runs at matching time. No such Lucene filter exists, and the filters that look similar (n-gram, phonetic) are index-time expansions with a different trade-off. Confirmed by the proof of concept: the typo component sits between the analyzed query and the term dictionary as a term-expansion step and needs nothing from the analyzer registry | Never; `prototypes/typo-tolerance-fulltext-dictionary.md` §3.1 |
| **Typo** — a trie walk carrying a Levenshtein DP row (the Typesense shape) | The term dictionary is a paged B+ tree of front-coded whole keys, not a character trie, and the DP walk needs per-character edges — the same reason P3 §3.6 rejected the simultaneous-descent variant T3: the tree exposes no label boundaries | Measurement shows seeks dominant *after* the intra-leaf fast path exists; `prototypes/typo-tolerance-fulltext-dictionary.md` §5.5 |
| **Typo** — index-time materialization of the typo neighbourhood (SymSpell-style deletion indexes, Meilisearch's materialized prefix databases) | Write amplification for a read-time feature — P8 measured a touched derived key at 30.7× the bytes of an average one — and it locks parameters that the configuration-cost rule says must stay free: anything baked into stored tokens makes a threshold change a reindex | Never for the main index. Re-examined on 2026-10-21 for three- and four-letter prefixes (`prototypes/typo-tolerance-fulltext-dictionary.md` §12, §9 item 1): the dictionary walk is cheap there, but the union of the postings it reaches is not, so Meilisearch's prefix databases buy something a seekable walk cannot. The rejection was kept, and no prefix leg runs below four letters instead |
| **Typo** — an intra-leaf `seek(K)` on `BucketCursor` to spare the guided walk a root descent per rejection | **Built, no longer rejected or deferred:** `b6e2fd80c5` adds the cursor seek and `2a4d3d78a3` switches the walker to it (2026-11-04 / 05). The earlier production-shape evidence stands: root descents were 55 % of walk time and 96 % of rejections stayed in the current leaf; sequential leaf reading was rejected because it made walks 3.1× slower | Closed; `BucketBPlusTreeSeekTest`, *Verification → F1b*; [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) §5.4.1; [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md) §2.4 |
| **Typo** — option B, allocation-free character-bound seeking for the dictionary walks | The night run returned identical results and cut complete-word allocation to 0.44–0.50, but took 1.32–1.48× time on complete words and 1.15–1.20× on fragments, slower in all six rounds | A profile explains the extra time and identifies a fix; that profile was never run. *Verification → F1b* |
| **Typo** — a single `u − 4d` pigeonhole threshold as *the* candidate generator of a Damerau fuzzy `contains` | Correct but dominated on every measured row: at the same semantics, swap expansion (a `u − 3d` Levenshtein query plus the `L − 1` swapped variants looked up exactly) yields 2–20× fewer candidates and is never slower end to end, and at one edit full enumeration of the neighbourhood needs no threshold at all, serves 4+ character fragments in ~1 ms where the threshold is a 30 ms scan, and its candidates are essentially the true matches (enumeration itself was then not adopted either, 2026-10-21: swap expansion is the decided generator at both edit levels) | Kept only as the simplest correct baseline the others are asserted against; `prototypes/typo-tolerance-fuzzy-contains.md` §6.2–§6.4 |
| **Semantic** — the embedder in the server configuration | Catalogs use different embedders and different keys, and the definition changes stored vectors — schema-level cost of change | A deployment-wide default connection is wanted on top of the schema definitions |
| **Semantic** — the embedder inside an analyzer profile | A change of analysis steps would discard the vectors and a model change the postings: two expensive rebuilds coupled | Never |
| **Semantic** — an API key returned on read, or only masked | The schema is read by every client and leaves the server through CDC, the traffic recorder, the WAL and backups; Meilisearch dumps and Solr's plaintext read-back show the cost | Never |
| **Semantic** — embedding in the write path (in the commit, or in the writer's transaction with a queue as fallback) | Every write would wait for, and depend on, a remote provider and be capped by its rate limit — the most-reported problem of the engines that do it; the fallback variant needs the asynchronous machinery anyway | Clients need text and vector visible atomically and supplying vectors themselves is not an option |
| **Semantic** — keeping the old vector until the new one arrives | The entity could be found by a text it no longer contains: wrong, not merely incomplete | Never |
| **Semantic** — re-embedding into a shadow version while the old one keeps serving | Two mechanisms where fulltext has one, and two vector sets in memory during the rebuild; re-embedding belongs to #409 | The window after a model change proves unacceptable in production |
| **Semantic** — one vector composed of several fields | It loses query-time field weights | P6 step 7a finds the joined baseline clearly better than per-field vectors with the weight rule |
| **Semantic** — shared text (a category name) joined into the referencing entities' vectors | A rename re-embeds every referencing entity | Never for shared text |
| **Semantic** — the K nearest as the semantic filter | Facets over an arbitrary cut, membership dependent on the other filters, and reduced indexes returning fewer than K | Threshold calibration fails to give usable result-set sizes (P6 step 7a) |
| **Semantic** — a similarity number in a query | Model-dependent: a model change would force clients to change and recompile their queries | Never |
| **Semantic** — static thresholds per model written into the schema | Someone must measure every model against relevance judgments, and a model change needs a recalibration step | Per-query calibration fails its P6 test; then a static threshold computed automatically from pseudo-queries is the next candidate |
| **Semantic** — refusing a dimension or metric change of a client-supplied vector field | The rule that a schema change is never refused; retiring keeps results incomplete, never wrong | Never |
| **Semantic** — a client-supplied vector stored as an attribute, or as a new kind of field | An attribute rides along with every attribute read of its locale (3 KB per vector); a new kind of field repeats the surface associated data already has | Vectors need to be filterable or sortable in their own right |
| **Semantic** — inserting into the vector graph inside the commit | ~0.1–1 ms per vector in the serialized index propagation stalls every other commit and breaks the write budget | P6 step 7 measures inserts cheap enough for the commit path |
| **Semantic** — one search-box constraint covering both legs (e.g. `search("…")` meaning `or(textMatches(…), textMatchesSemantically(…))`) | A second way to say what the explicit constraints already say, which confuses users and developers, and it hides the threshold that filters the semantic leg; with schema defaults the explicit form is already short | Real use shows the explicit hybrid form is a burden |
| **Semantic** — `relevance(fusion(…))`, fusion as a child of `relevance()`; and a fusion-method argument (`fusion(RRF, …)`) | As a child of `relevance()` it says nothing about which rankings are merged and with what weights, and does not scale to a third input or to other orderings; a method argument offers a choice that does not exist, because only rank fusion can merge a score without scale | A rank-based method other than RRF earns a place |
| **Semantic** — writing computed vectors back as an ordinary associated-data upsert without conflict keys | The aged-out conflict path re-derives keys under the living schema and would produce a catalog-wide key; `ConflictPolicy.NONE` is last-writer-wins and cannot say "only if the text is unchanged" — a stale vector could overwrite a newer text's state | Never; the conditional system mutation is the fix |
| **Semantic** — embedding inside `WARM_UP` through direct writes | A second write path into the phase that holds exclusive, single-threaded access, and a bulk load that waits for the provider | Semantic search complete at `goLive` becomes a requirement |
| **Semantic** — the boundary between the exact delta and the graph as catalog state (a WAL-visible record per batch) | Search paths would still change for readers of an older version unless neighbour lists are copy-on-write, and replicas would need a deterministic build or replicated graph files — cost before the gap is known. **Deferred, not rejected** | P6 shows the before/after-batch difference in results matters |
| **Semantic** — `relevanceLexical()` instead of `relevanceText()` | Breaks the one-prefix-per-feature pairing (`searchable` / `textMatches` / `relevanceText`) that lets an IDE offer the pair together | Never |
| **Semantic** — retiring a field when the provider's address changes | Model and version are the declared identity; a different endpoint serving other weights under the same name is the operator's error. Only the request parameters that change vectors enter the fingerprint | A provider is found serving different weights under one model name and version |
| **Semantic** — `VectorEmbedding` in evitaQL text as decimal numbers, or only through parameters | Decimals need nine significant digits per value to round-trip a float32 and take 7–9 KB for 768 dimensions; a parameter-only type would print a query (`toString()`, the traffic recorder, logs) that cannot be parsed back | Never |
| **Relevance** — a weight on a negated constraint to demote its matches (`not(textMatches("dětská", 0.5))`), or a weight argument on a filter constraint at all | In `filterBy` the negation removes those entities, so nothing remains to demote: "keep it, but rank it lower" is ordering, and every compared engine keeps it apart from exclusion — Elasticsearch's `must_not` adds nothing to the score while its separate `boosting` query multiplies by a `negative_boost`; Typesense buries a set with `_eval` in `sort_by`; Solr allows no negative boost. In the tiered composite a multiplier would reorder ties only, so a text demotion is a tier (`segments`) or a weighted input of `fusion` | A demotion need appears: then as an ordering, never as a filter argument |

**Query-side options rejected outright.**

- **A result cache for fulltext formulas (2026-12-17).** A fulltext formula's identity is bound to its instance.
  `FulltextFormula#identity()` wraps `IdentityToken.OPAQUE`. The key and every parent key become query-local,
  and `FormulaCacheSupervisor#eligible` rejects them before lookup or retention. Eligible sibling subtrees stay
  cacheable, as `FulltextResultCacheFunctionalTest` proves. A cached result would have to hold each match's
  scoring state, which grows with the number of matches. The head phrases have the largest results. The key is
  phrase × locale × scopes × selectors × server options, and any write to a searched field invalidates it.
  The formula cache is disabled by default (`CacheOptions.DEFAULT_ENABLED = false`).

  A production e-commerce search log, 40 days from 15 Oct to 24 Nov 2026, contained 427,414 typed searches over
  56,803 distinct phrases. Singletons were 3.4% of searches, the top 1,000 covered 45.7%, and the infinite-cache
  bound was 86.7%. Assuming random arrivals, a phrase cache could serve 0.4%, 3.3%, 12.3% and 44.5% of typed
  searches within write-invalidation windows of 1 min, 10 min, 1 h and 1 day. Automated searches (318 phrases,
  558,500 requests, 57% of all searches) reached 3.4%, 26.6%, 69.9% and 98.0%. A cache in front of the database
  can serve those identical requests more cheaply. The mean was 1.86 searches per phrase-user pair for repeats
  on the search page, with no timing evidence (internal, §1).

  A typical submitted two-edit search already costs 6.3 ms at p50 and 24.9 ms at p99. Revisit only if production
  measurement shows fulltext dominating query time and phrases repeating inside the write window. The candidate
  then is a per-word cache of merged postings, since tail phrases are built from head words. Expanding one word
  into dictionary terms costs 12–28 µs at one edit and 140–630 µs at two.
- **A second search for rank diagnostics.** Replaying membership or forcing a different plan can change which
  branches contribute and which segment placed a key. Revisit if an ordering offers a replay contract that can
  preserve all of its original inputs and decisions.
- **Unbounded exact fan-out stopped by the inexact budget.** An exact term can reach millions of owner postings
  through a composing reference. Cutting it loses true matches, and the measured catalog does not establish a
  safe refusal threshold. Revisit with production fan-out evidence and an explicit, opt-in query bound.
- **Diagnostic replay of arbitrary analyzer extensions.** A custom step can depend on private token state and
  fail on synthetic replay input. Revisit if the SPI can carry the variant origin during ordinary execution.
- **Legacy naming fallbacks for REST and GraphQL.** An ambiguous built-in name would require a compatibility
  name and a trusted path for reading historical mutations. Revisit with evidence of a real upgrade collision.
- **A single ordering weight policy and filter-side weight arguments.** Segments need different weights.
  A filter argument would put ranking policy in the part of the query that defines membership. Revisit shared
  presets through query profiles (#12), where a preset can still expand to weights per ordering.
- **A production match response folded into telemetry.** Applications need a stable response without requesting
  developer evidence. The first reason to expose it is a semantic-only result. Revisit it with semantic search
  as a minimal extra result driven by the existing match evaluation.

**If the persisted form is ever re-proposed, four properties of the existing paged-index machinery decide
its shape and none of them is visible from the outside.** Nothing bounds a leaf page by *bytes* — the only
knob is a key count, and a page of trigram postings spans six orders of magnitude of payload. A leaf split
writes **both** halves fresh, so bulk indexing is dominated by splits. `publishPreviousFlush` is
load-bearing: skip it and a warm-up flush leaves overlapping leaf pages at cold load, silently, which is
what `StaleLeafPageTwinWriterReproductionTest` exists for. And a page whose value is mutated *in place*
reads CLEAN and is never rewritten — a wrong-answer-after-restart bug that `markDirty(long)` exists to
prevent. One further gap is structural rather than a hazard: `LeafPageHandle` exposes values but never
keys, and every existing paged family gets away with it because its key is inside its value — a posting
carries no key, so a long-keyed accessor or a boxed `(trigram, posting)` entry has to be decided before
any page builder is written.

Three more of the same kind, expensive to rediscover and cheap to write down. **Removals are
mandatory**: the append-only OffsetIndex never reclaims a record that is neither superseded nor
explicitly removed, and page ids are never re-keyed, so a page left unremoved is copied forward by every
compaction forever. **`TrappedChanges` does not de-duplicate**, which makes emission order load-bearing
rather than incidental — pages, then freed-page removals, then the root, with collapse-path removals
emitted *before* `forgetPageStream`. And **the KeyCompressor entry is per stream** — per (entity index,
attribute, locale, type) — never per page and never per key, which is precisely why a per-key stream
design would be catastrophic while a per-sub-index one is free; that asymmetry is invisible unless you
already know where the compressor's entries come from.

## Key technical details

Shallow pointers only — the depth is in the supporting files.

### The fulltext core — index, schema flag, write path and persistence implemented

- **Three new structures, one of them genuinely new.** The term dictionary is an arrangement of
  (field, term) pairs over the existing `TransactionalBucketBPlusTree`; the postings are
  `TransactionalBitmap`; the impact — one byte per (field, term, document) — is the only genuinely
  new piece, and it is a column inside the dictionary's own leaves (`ImpactRecords`, decision row
  2026-10-01) rather than a sidecar beside them. Everything else (storage, WAL, transactions, filtering,
  facets, replication) already exists.
- **Postings are per (field, term), not per term.** This is what makes per-query field weights
  possible at all, and it is the direct answer to the flat blob of the existing solution. It also
  means the filter formula has to know the effective weights **at build time** so it can collapse
  per-field impacts into one weighted value in a single pass — hence the plumbing requirement below.
  **Superseded on 2026-11-17:** the postings still have the same keys, and `FulltextFormula#getFulltextScores`
  receives the effective weights when it scores (see the [per-ordering decision](#per-ordering-fulltext-weights)).
- **The filter planner reads `orderBy`.** `QueryPlanner.createFilterFormula` runs before
  `createSorter`, but the whole query is on the request from the start; the precedent is
  `FilterByVisitor.isHistogramSideOutputApplicable()`, which already reads a flag derived from the
  `require` part. The effective field weights must be mixed into the formula's
  `includeAdditionalHash()`, or the cache will serve a result computed under different weights.
  **Superseded on 2026-11-17:** `QueryPlanner#validateFulltextOrderings` validates weights before index selection,
  and `RelevanceTextSorter#rank` supplies them at scoring time, with `FulltextFormula#identity`
  making the resulting formula query-local at this revision (see the cache decision of 2026-12-17).
- **A silent-failure trap worth knowing before writing the code.** `FormulaFinder` in
  `LookUp.SHALLOW` mode does not descend into a node it has already matched, and with prefetch on,
  the engine wraps the filter tree in `SelectionFormula` / `EntityFilteringFormula`. The fulltext
  score accessor must therefore be implemented by **those wrappers too**, exactly as
  `FilteredPriceRecordAccessor` is. Without it, `relevance()` degrades to `NoSorter` precisely when
  the planner chooses prefetch — i.e. on small results and small test datasets, where nobody
  notices until production.
  **Done on 2026-10-09:** `SelectionFormula` and `EntityFilteringFormula` implement `FulltextScoreAccessor`
  and delegate to their underlying sources.
- **`orderBy` is a chain of substitutes, not a lexicographic sort.** The second order constraint
  applies only to entities the first could not sort *at all*. Multi-criteria relevance therefore has
  to be one 64-bit value; there is no other way to express "on a tie, continue with the next
  criterion". This is why the cascade is packed rather than chained.
- **Sorting cost is not in the research's budget.** There is no top-N selection anywhere in the
  `sort` package — `FilteredPricesSorter` performs a full `Arrays.sort` over all matches and slices
  the page afterwards. With full-set scoring (85–95 % of the corpus is a candidate) `relevance()`
  inherits O(N log N) per page. Partial selection to `offset + limit` would be a new precedent, not
  a following of one.
  **Superseded on 2026-10-09:** `RelevanceTextSorter` scores the full candidate set and
  `FulltextPhaseOneScorer#selectTopN` uses a heap for the first `offset + limit` places, breaking score ties
  by ascending primary key.
- **Reindexing does not exist and a schema change passes silently.** Switching an indexing flag on
  over existing data leaves the index empty and nothing back-fills it;
  `SetAttributeSchemaFilterableMutation` has no use in `evita_engine`. Fulltext did not cause this,
  but it is the first feature likely to hit it, so the minimum before `searchable()` reaches users
  is to **refuse** a change the engine cannot perform over a non-empty collection rather than accept
  it quietly. **P8 shipped that refusal for its own capability** and is the worked example — see
  below.
  **Reversed 2026-10-05 ([`2026-10-05-schema-changes-never-refused-dormant-accelerator`](../2026-10-05-schema-changes-never-refused-dormant-accelerator.md)):** no schema change is refused because the collection holds data;
  the change is accepted, the indexed data keeps its old shape, and #409 owns bringing it in line. For
  fulltext that means a withdrawn `searchable` field is retired lazily, so a re-declaration starts empty -
  incomplete, never phantom.
- **A field's id is its registry position, so a retired field never leaves the registry.** The id is the key
  prefix of every posting the field owns; `FulltextIndex#retireField` only stops its `FulltextFieldKey` from
  resolving to it, and the root part persists it with a retired flag. A query or a write resolves fields by key
  and so never reaches a retired one; code iterating field ids - a flush, a heap figure, a reindex - does, and
  must ask `isFieldRetired`.
- **The fulltext index is written at every mutation, and ahead of the reference `indexed` gate.**
  `FulltextIndexMutator` updates the global index's fulltext index of the value's locale as each local mutation
  is applied, so between any two mutations it holds exactly what the entity's storage parts hold - the invariant a
  scope change relies on when it removes the entity's values from the scope it leaves. Reconciling once per entity
  at `applyChanges` would write less, but could let a scope change in the same batch remove values that were never
  the indexed ones. A reference attribute is searchable only in a scope where its reference is indexed (decision row
  of 2026-11-10); the field lives in the global index, which the reduced-index gate in `ReferenceMutationFanOut`
  does not concern. A value is indexed
  as its **distinct** elements, so a `String[]` repeating an element counts it once - the set rule the reference
  union follows, applied to entity attributes too so that add and remove always agree. Each element is scored on
  its own and a term keeps the best element's impact (decision row of 2026-11-09). The global index is
  obtained through the mutation executor, and that is load-bearing: a warm-up flush persists only the entity
  indexes the data-store buffer registered as modified, which happens on that fetch, so an index filled from outside
  the executor — a future #409 reindex included — is never written to disk.
- **The reference-row dictionary is written with the union and read only inside a partition.** Every reference
  event reconciles the owner's complete row images before and after the mutation (the pre-image is the executor's
  references storage part) ahead of the union shortcut, a bare reference insertion included; a scope change and an
  entity removal reconcile as one batch. A fresh field generation learns only the owners written into it, so it answers
  incompletely, never wrongly, until #409 reindexes. Referenced primary keys may be zero or negative - the API accepts
  them - so nothing may assert them positive. A stored dictionary page always holds fewer keys than a leaf's
  capacity (a leaf splits when an insert fills it), so the loader refuses a full one. On the query side the
  membership is resolved during planning into content-keyed constants, so `ReferenceFulltextFormula` never enters a
  formula tree and carries only the union preparation's identity; partitions resolve in the collection that owns the
  rows, which differs from the queried one under a `hierarchyWithin` parent filter or a `histogramHaving` group
  selector.
  **Superseded on 2026-12-05:** `EntityCollection#inspectUpsertMutation` refuses new zero targets in session
  writes ([zero-target decision](#reserve-zero-reference-targets)), while `ReferenceFulltextValueIndex` still
  handles signed targets including legacy zero.
  **Superseded on 2026-12-16:** `ReferenceFulltextFormula#identity` is bound to the preparation instance,
  including its dictionary and partition lookups, and the formula still stays outside the tree.
- **The fulltext structures must be confined to the global index deliberately.** `AttributeIndex`
  lives on the common `EntityIndex` ancestor, not on `GlobalEntityIndex`, so reduced indexes have it
  too; the restriction is enforced the way `ReferencedTypeEntityIndex` does it for the sort
  structure — by overriding the method with an empty body and a comment saying why.

### The fulltext query side

- **Matching.** `TextMatchesTranslator` validates locale, scopes, selectors, context and the 255-word ceiling
  during planning, including check-only plans and empty indexes. Named places are strict in each processed scope.
  Wildcards can be empty in one scope if they resolve somewhere and the overall selection covers each scope.
  Only selected places affect the split, retained words and expansion budget. `FulltextFormula` intersects the
  unions of retained words. It uses the global index for each scope and intersects reduced-index keys against that
  scope's answer. Fulltext itself has no prefetch implementation.
- **Reference spaces.** Top-level search pools reference attribute values across an owner's references. Inside
  `referenceHaving` the query finds all words in the same target/owner partition through
  `ReferenceFulltextFormula`. Only `inAttribute` and `inAttributeAll()` apply there. The rare duplicate pair
  shares row membership. `FulltextTermLifter` maps declared `COMPOSITION` targets back to owners before word
  intersection, without copying their text into the owner's index. Composition reaches one reference level.
- **Ordering.** `FulltextWeightResolver` validates each ordering against reachable scoring places independently
  of data. `RelevanceTextSorter`, `FulltextScoreCombiner` and `FulltextPhaseOneScorer` read the filter accessors
  and score all candidates before page selection. Quality is matched words, typo distance and exactness, followed
  by strength. Per-place words sum, array values and targets collapse to their best impact, then places combine as
  best + 0.3 × the rest. A zero weight leaves membership and quality intact. Own places default to 1, referenced
  entity/group sources to 0.5. Direct reference-row scoring uses the attribute weights and a matching owner mask.
  `ReferenceOwnerFulltextScoreAccessor` carries nested reference scores in owner key space.
  A blank search with plain `relevanceText()` passes to the next sorter.
- **Identity.** The plan memo can reuse a prepared operand within its query. It distinguishes scopes,
  selectors, reference context and analyzer preparation. `FulltextFormula#identity` supplies an opaque token:
  ancestors with a query-local child are ineligible for shared caching. Eligible siblings can still be cached.
- **Analysis lifecycle.** `FulltextChainCompiler` builds the typed phases. `FulltextAnalyzerValidator` checks
  compilation and dependencies, and `FulltextAnalyzerBehaviourCheck` checks self-match, stop words, protected
  words and synonyms. Schema validation checks touched analyzer/locale pairs, including before warm-up flush.
  Loading a catalog and replaying WAL skip the behaviour check. Its limits include 100 author samples of
  1,000 UTF-16 code units each, up to 500 stop and 500 protected words, and 100 synonym groups of 8 sampled members.
  An indexed place with a stale chain or length pivot contributes nothing pending its fresh generation.
  Associated-data extraction uses the recorded expression for an existing generation.
  `SearchableTextExtractor` distinguishes a stored value mismatch from a broken engine premise.
- **API mirrors.** `ConstraintDomain.TEXT` and the schema builders expose searchable-place classifier keys in
  REST and GraphQL. Schema settings and change capture round-trip through the fulltext mutation converters,
  including associated-data expressions, scopes, reference composition, analyzers, resources and weights.
  REST and GraphQL carry decimal outputs as strings. GraphQL takes decimal weight strings and REST also
  accepts numeric inputs. `TextPlaceWeightSupport` bounds precision to 100 digits and stripped scale to ±100.
  Protobuf and the query serializers carry typed constraints. The schema wire readers retain the pre-fulltext
  defaults, as checked by `FulltextSchemaWireFallbackTest`.
- **Query record.** `queryTelemetry(textMatching(expandedTerms(n)))` requests `TextMatchingExplanation`.
  `TextMatchesOccurrences` and `TextMatchesIdRegistry` connect the plan, analyzer groups, places and words.
  `TextMatchingExplanationFactory` reports delivered, capped and budget-cut expansions, lifts and reasons.
  The display defaults to 20 inexact terms per word and execution group, keeps exact terms and counts omissions.
  Variant origin is unavailable where safe replay would require running a user extension on synthetic input.
- **Rank explanation.** `queryTelemetry(textRanking())` requests `RankingExplanation` from
  `RankingExplanationFactory`. It records the segments, orderings, page positions and comparison evidence of
  the plan that ran. Source attribution follows the score accessors. Shared searches, sliced scope copies and
  alternative-plan verification must not produce duplicate execution steps. Missing cross-record place IDs
  remain unknown in the text output.
- **Entity record.** `queryTelemetry(explainMissingPrimaryKeys(...))` requests `explainedEntities`.
  `EntityExplanationFactory` explains existence, exclusion, paging and text-source outcomes.
  `EntityTextFactory` compares the missing words with stored text analyzed through the active field chains,
  for up to 20 distinct keys in a resolved collection, 10 targets per composing reference and key,
  and 20 displayed terms per place, with omission counts. Without those bounds, 20 explained keys can fan out
  past 200 reads per reference. The index evidence distinguishes budget or completion cuts from outdated
  places. Diagnostic reads run after the normal I/O snapshot. All three query records have gRPC, REST and GraphQL
  equivalents and plain-text renderings through query telemetry.
- **Analyzer trace.** `EvitaManagementContract#traceAnalyzer` returns `AnalyzerWalkthrough` via Java and gRPC.
  `FulltextAnalyzerWalkthrough` reports resolved phase locales, both sides' step outputs, offsets, alternatives
  and self-match. It is schema-only and bounds each input to 1,000 UTF-16 code units and 255 words.
- **Capability usage.** `TextMatchesTranslator#recordSearchableRequests` records a request for each selected field
  and scope through `QueryPlanningContext`, which deduplicates per logical query. `FulltextIndexMutator` calls
  `EntityIndexLocalMutationExecutor#reportSearchableFieldTouched` only when the field's indexed value changes,
  or when an entity holding a value enters or leaves a scope. `SchemaCapabilityUsageRegistry#alignWith` seeds and
  prunes the rows from `isSearchableInScope`. A reference attribute is seeded whether or not the reference is
  indexed, which matters only during a schema change and for an unattached reflected reference.
- **Server metric.** `FulltextOptions` gates `TextMatchClassifiedEvent`, independently of response telemetry.
  `TextMatchesEvaluation` measures source membership against the complete filtered result before paging.
  It yields `none`, `noMatch`, `matched` or `unknown`. Unevaluated reference routes can cause `unknown`.
  A separate JFR series leaves the standard query duration series alone. The event is emitted once for the
  logical query, including with explicit telemetry and plan verification.
- **Warm-up publication.** `Catalog` and `EvitaSession` leave the durable schema intact after a late refusal
  and settle the refused go-live and deactivation once. A close racing deactivation preserves the refusal.
  `Evita#updateCatalogAsync` preserves an updater's original failure. A normalization preflight that changes
  nothing can be corrected and retried. See the [warm-up record][warm-up] for the publication barrier and
  settlement tests.

### F1b — typo tolerance in submitted search

`TextMatchesTranslator` delegates expansion to `FulltextTermExpansion`; `FulltextTypoParameters` supplies the
submitted-search policy. `FulltextDictionaryWalker` builds the automaton once per variant and walks each field's
range, seeking strictly forward through `BucketCursor#seek`. The surface-form lane in `FulltextIndex` maps the
profile's normalized typed spelling to stems; it is maintained and persisted with the index. Stem and surface legs
merge before each leg's cap, by smallest distance, largest per-field frequency and term order. A discarded prefix
can still compete in the typo leg. The historical algorithm is in
[the algorithm specification](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md);
the decisions above record the later cap and single-walk changes.

`FulltextPostingsBudget` reserves exact postings before admitting inexact expansions, even when exacts alone exceed
the budget. It stops globally at the first overflow: a required word may be left empty and the query then matches
nothing; dropping such a word would broaden the search. The exception is an unfinished final stop word retained
only for prefix completions: if none survive, it leaves the query and the budget is recalculated for the remaining
word count. `N` is the scope's locale-bearing entity count, before other filters. This bounds predicted postings
work, not dictionary walking or elapsed query time.

`FulltextPhaseOneScorer` packs matched words at bit 56, TYPO at 48, EXACTNESS at 40 and a 16-bit strength at 24 in
the 64-bit composite (`FulltextScoringPolicy`, decision rows of 2026-11-09); ties use ascending primary key.
TYPO is 255 minus summed best per-word edit distance, saturating at zero;
EXACTNESS is 255 minus the number of non-exact matched words. Both take the best across expansions and profile
groups. A word-number split is one required OR of original and parts, grouped by corrected offset containment;
scoring credits the original or all parts above one part, without decoding coverage while building the formula.
A typo of the original reaching its own part does not earn whole-word coverage.

### The trigram substring index — shipped

- **Entry points.** `io.evitadb.index.trigram` holds the whole structure: `TrigramCodec` (63-bit
  packing of three NFD code points), `TrigramPostings` (the hybrid), `TrigramPostingStore` (the
  `TransactionalLongBPlusTree` wrapper), `TrigramIndex` (the index and its `ValueLifecycleSink`
  implementation), `TrigramPostingAccumulator` (the bulk load-path build) and
  `TrigramSubstringSearch` (the query-side pipeline and its gate). It is hosted on
  `GlobalEntityIndex` through `TrigramIndexMapComponent`; the query side enters from
  `AbstractAttributeStringSearchTranslator`, whose `isServedByTrigramIndex()` defaults to `false` and
  is overridden `true` by the `contains` and `endsWith` translators only — `attributeStartsWith`
  extends the same base, inherits the default, and keeps its existing anchored fast path untouched.
- **The storage surface is exactly zero, and that is a decision, not an omission.**
  `TrigramIndexMapComponent` emits no storage part and announces no manifest key; the index is
  re-derived by the finalizer of `GlobalEntityIndex.reloadPlan()` from the already-loaded shared
  value trees, and `EntityIndexReloadPlanSymmetryTest` carries a stated mapping exception for it. So
  there is no `serialVersionUID`, no serializer, no Kryo BWC surface and no migration on this index —
  the value-id column on the shared value tree is the only thing P8 added to disk.
- **A posting is never mutated in place.** The tree versions the `trigram → posting` *mapping* and
  restores **references** on a savepoint rollback; it has no idea what a posting's content is. An
  in-place mutation would therefore be seen by every older index version that still shares the
  instance, and a rollback would put the reference back with the content already changed. The bitmap
  arm clones first; a mutation that changes nothing returns the very instance it was given, so the
  write path's common no-op allocates nothing.
- **A rebuild failure fails the catalog load, deliberately.** `TrigramIndex.rebuildAll` has no
  `catch` anywhere in it: a tree it cannot use means the persisted state and the schema disagree, and
  skipping it would open the catalog with the accelerator silently missing, after which every
  substring query on that attribute quietly matches fewer entities than it should.
- **Churn on an existing value costs zero trigram writes.** Births and deaths are detected from the
  tree's own transaction-aware bucket count, so a record joining or leaving a value that survives
  notifies nothing and descends nothing. This is the property the whole update model rests on.
- **The trigram path is confined to entity-level attributes by an explicit `referenceSchema == null`
  guard.** The confinement is unreachable today — three independent guards close it, including a
  schema refusal documented as liftable — but the `instanceof GlobalEntityIndex` check that used to
  close it was removed by the reduced-index work. Global reference-attribute postings would mean "on
  *some* reference of type R" where a reduced plan means one specific `R:k`, so the day the schema
  restriction lifts, this must fail loudly rather than compose over-broad answers.
- **The hoisted operand is resolved from the `GlobalEntityIndex` directly, never cloned out of the
  plan's own formula tree.** The planner may have selected a reduced target set, in which case the
  clone's leaves express a narrower primary-key universe than the composition assumes — the same trap
  `ExtraResultPlanningVisitor#canUseShortcut` documents for its own operand. Resolving the global index
  by identity makes the universe the whole collection by construction.
- **A withdrawn capability could reach an ordinary `upsertEntity` before it was fixed, from a pure
  public-API sequence**: withdraw `SUBSTRING` → delete every entity (the shared value tree is dropped,
  the trigram entry survives) → re-declare the capability, now legal because the collection is empty →
  upsert, at which point the stale entry skips the consumer attach and the write fails. Neither the
  calibrated guards nor the broad suite caught it. The fix makes the lockstep invariant unconditional
  rather than guarding the sequence: the entry is dropped on the sinkless branch of all four intercepted
  write primitives, gated on emptiness so the no-capability majority pays one boolean.
- **A third composition is available-looking and silently wrong**: handing the *reduced* tree the
  *global* candidate value ids. A reduced index mints no value ids at all
  (`InvertedIndex#getRecordsOfValueIdsMatching` returns an empty result, `getValueById` returns
  `null`), so that shape compiles, returns empty, and passes any test whose fixture is small enough.
  The note lives at the crossing site.
- **Both paths hash identically, on purpose.** The accelerated formula and the scan's produce equal
  `getHash()` for the same answer, because both fold the same bucket record sets and the bitmap ids
  are sorted before hashing — so the two paths share one cache entry instead of fragmenting it. That
  is a consequence of *eager* selection: the formula is content-addressed, which is why no
  text/kind discriminator is needed. Deferring would hash the question instead and make one
  mandatory.
- **Test fixtures derive their sizes from `accelerationThreshold(...)`, never hard-code them.** Both
  suites compare an accelerated path against a scan that agrees with it by construction, so a corpus
  that stops clearing the gate does not fail — it silently compares the scan against itself. Three
  fixtures were found that would have gone vacuous inside the range the retune was drawn from, the
  worst of them destroying the disjointness that makes a cross-scope defect observable at all. A
  dedicated assertion now reddens first, naming what to raise.

## Verification

### The fulltext core — the P1 and P2 gates are measured

**The fulltext core up to the query side merged into the integration branch on 2026-10-07 (PR #1704).**
`io.evitadb.index.fulltext` holds the transactional index, its length
tables and the phase-1 scorer, with the impacts stored in the dictionary's own leaves instead of a sidecar; an
attribute declared `searchable()` is indexed on every mutation into the global index's per-locale fulltext index,
which is persisted and reloaded with the catalog. The query constraint, the relevance sorter and the external-API
mirrors are implemented in F1 (draft PR #1833), with their verification below.
What changed on 2026-09-17 is that P1's three gate
criteria have been *measured* rather than planned — on two production corpora, with every structure
built outside the engine from an extracted corpus and thrown away afterwards. The gate remains
deliberately numeric so that the answer is not a matter of opinion:

| Prototype | What it proves | Criterion | Result |
|---|---|---|---|
| **P5 — analysers** | Lucene analysis as a dependency; Czech support; coexistence with today's NFD normalisation | today's `attributeContains` behaviour unchanged; cs/en quality | **merged 2026-09-24** (PR #1453): cs/sk/pl/ro analyzer pairs in production code |
| **P1 — index core** | dictionary, postings, impact sidecar, scorer | RAM ≤ 150 MB per 1M products and language; phase-1 scan ≤ 25 ms / 1M candidates | **measured 2026-09-17 — passes, with one required change to the plan** |
| **P2 — write path** | index maintenance while replaying a production WAL | commit throughput drop ≤ 10 % | **passed 2026-10-24**: drop 3.5 % on a daytime slice and 1.5 % on a night slice of the production e-commerce WAL (12 alternating forks each, serial commits); the batch-maintenance fallback is not needed |

**P1's verdict, in three lines.** Full numbers, method and caveats:
[`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md).

- **RAM passes with room** — 0.85 GB (re-taken on the production structures 2026-10-01: **0.70 GB**,
  measurements part 2.4) against a 2.43–3.89 GB budget on a production CMS catalogue
  (972,611 articles), counting the term dictionary, the S1 impact sidecar and the dense length tables.
  The expensive sidecar variant still lands at 1.23 GB, so the budget no longer forces that choice.
  The build completes in 1.8 GB of heap, which settles §1.1's build-peak question: **P1 needs one
  builder**, not OpenSearch's on-heap/off-heap split.
- **Phase-1 latency passes only after the prototype's own §5.3 changes.** Its linear merge steps over
  every candidate however short the posting list is, which makes the cost `tokens × width × candidates`
  and fails 11 of 36 cells. A **galloping merge** takes it to 32 of 36, up to 45.1× faster, and restores
  the cost shape §5.2 already assumed. The budget is then a three-term expression — candidates, summed
  postings, matched documents — of which two coefficients proved corpus-invariant across a
  fifty-fold difference in corpus size.
- **Quality is a genuine two-way result**, as §7.5 demanded it be reported. Fulltext answers every typo
  and missing-diacritics query that the literal baseline cannot; the baseline reaches substrings inside
  tokens that a tokenized index cannot, measured and bounded rather than argued away. **Neither absorbs
  the other.** On the CMS profile the decisive finding owes nothing to ranking: the corpus's principal
  field is *associated data*, which `attributeContains` cannot address at all, and 11.8× more literal
  matches live there than in the attributes it can reach.

**The in-tree impact column costs the tree's existing users nothing measurable (2026-10-02).** A/B of the
commit before the column (`cea827858`) against the commit after its review fixes (`019d24230`), JDK 21.0.12,
`-Xms16g -Xmx16g`, average time, production block sizes, overnight on a box that was quiet only ~7 minutes in
every ~24: each chunk started after a quiet minute, the arms alternated ABBA, and a chunk whose host load exceeded
10 % was re-run (4 of 78). The real A/B is `BucketBPlusTreePayloadBenchmark`, `FrontCodedTreeQueryBenchmark`
(bucket-tree backed) and the bucket methods of `BPlusTreeCursorAllocationBenchmark`; `InvertedIndexBlockSizeBenchmark`
builds a `TransactionalObjectBPlusTree` and served as an A/A control. Every row outside the error bars or beyond
5 % was re-run with 5 forks and landed within error: payload commit −5.5 / +1.4 / +2.7 %, point lookups within
±2.2 %, bucket insert −2.0 … +1.7 %, descend −2.3 / −1.1 %, against A/A controls spreading −3.8 … +4.2 %. The one
row outside the bars, `FrontCodedTreeQueryBenchmark.queryEqualTo_miss` (−11.2 %), is not a gain: per fork both
arms land at either ~470 or ~570 ns and only the mix differed. **A single-fork sweep is not evidence on such a
box** — the A/A control alone swung −13 % … +19.5 % with identical code, from bimodal JIT outcomes per fork.

The quality baseline turned out to need **no catalogue boot and no schema change** — the constraint's
predicate is a plain case-sensitive `value.contains(...)` and the trigram index only accelerates it —
so the comparison was run over the stored values directly. That is worth knowing before anyone
schedules a re-export for P2 or P3.

Quality at the gate is **not** measured against our own yardstick: it is a side-by-side comparison
against a Solr baseline through Sage's existing golden-set harness. For the CMS profile there is a
second, cheaper option already in production — the Atlas checks `SearchResultCheck` and
`SearchResultFromCsvCheck`, whose CSV files are real customer queries with real expected URLs and a
percentage accuracy threshold. All criteria are measured on **both** usage profiles: the e-commerce
catalogue (short fields, millions of items) and CMS content (long texts, tens to hundreds of
thousands of documents).

Later prototypes carry their own numbers: P3 suggester p99 ≤ 5 ms per keystroke including typo
expansion; P4 re-rank of the top 1000 ≤ 10 ms; P6 vector spike recall@10 ≥ 0.95 and < 10 ms / 1M as
its own mini-gate. The typo leg of the P3 criterion has its first number (2026-09-30): the automaton-guided
walk over a 241 494-key folded vocabulary costs 12–28 µs per query word at one edit with a frozen first
letter and 140–630 µs at two, against 1.1–2.3 ms for the linear scan — `LevenshteinDictionaryWalkBenchmark`
(the prototype harness was removed once the engine implementation replaced it; `abc35da8ac` is the last commit
containing it, recoverable with `git show abc35da8ac:<path>`), read in
`prototypes/typo-tolerance-fulltext-dictionary.md` §5.3. The whole-query budget was measured on the CMS corpus of
972,611 articles on 2026-10-20 (same document, §10.7 d–e): a keystroke meets it from five letters, and a
submitted search with two edits costs 6.3 ms at p50 and 24.9 ms at p99, inside the 25 ms phase-1 budget.

### F1: the phase-one posting feed

F1's query path is implemented at `9fc9ad3ae9` and recorded here for draft PR #1833. Two decisions taken on the
query-side branch were measured: how the phase-one scorer
feeds a roaring posting list to the linear and the galloping merge (decision row 2026-11-02), and when a further
query token narrows the matching entities term by term (decision row 2026-11-03).

**Conditions.** `TextMatchesQueryBenchmark`, its ranked method (match, phase-one scoring and top-N), on the CMS
corpus of 972,611 articles; a cell is a query length (1–3 words) times the words' frequency class (`MEDIUM` up to
1,000 documents, `HIGH` above), each cell up to 32 corpus-derived queries. Every fork is its own JMH invocation, the
arms alternate round by round, and a fork counts only when the 24-CPU box stayed quiet around it (busiest 30-second
window at most 15 % busy; the benchmark alone is 10–12 %). Forks land in two JIT modes about 15 % apart, so six forks
per arm resolve about 5 %, not 2 %.

**The batched in-place read against decoding each list whole** (2026-11-01; ratio whole / batched of the median
quiet-fork total, 4–6 quiet forks per arm; on 1 × HIGH of the fast-mode medians, because 5 of the batched read's 12
quiet forks there landed in the slow JIT mode, which the whole-list decode never showed in its 4):

| cell | 1 × HIGH | 2 × MEDIUM | 2 × HIGH | 3 × MEDIUM | 3 × HIGH |
|---|---|---|---|---|---|
| whole / batched | 0.955 | 0.987 | **0.927** (0.83–0.95 on every query) | 1.008 | 0.999 |

On 3 × HIGH both keep the gain over the old up-front copy of every expansion (0.59 of its time), because the skipping
merge walks part of the expansions without any decode at all.

**Allocation and time of the three decode shapes** (2026-11-02, 6 forks per arm and cell, all 54 quiet, identical
results in every fork; bytes per query from `-prof gc`, deterministic to under 0.2 %; time as the median fork total
against the fresh array, bootstrap 90 % interval in brackets):

| cell | fresh array per list | buffer per call | **buffer per thread** | no copy (batched read) |
|---|---|---|---|---|
| 1 × HIGH — bytes / query | 1,785,353 | 1,765,230 | **1,470,404** (−17.6 %) | 1,471,358 |
| 2 × HIGH — bytes / query | 821,662 | 729,545 | **408,992** (−50.2 %) | 410,490 |
| 3 × HIGH — bytes / query | 336,738 | 306,304 | **267,994** (−20.4 %) | 269,471 |
| 1 × HIGH — time | 1 | 1.030 [0.882, 1.067] | **1.004** [0.859, 1.128] | — |
| 2 × HIGH — time | 1 | 1.038 [0.968, 1.090] | **0.978** [0.937, 1.033] | — |
| 3 × HIGH — time | 1 | 0.998 [0.936, 1.080] | **0.954** [0.908, 1.048] | — |

No time interval excludes 1. The thread-scoped buffer removes all of the copy's allocation — it lands at the no-copy
floor — with no resolvable difference in time on 1 × HIGH and a lean of 2–5 % faster on 2 × HIGH and 3 × HIGH (faster
in 76–77 % of the bootstrap resamples), never slower beyond the noise. The call-scoped buffer lost because the
thread-scoped one dominates it: the same code plus a `ThreadLocal`, all of the copy's allocation removed instead of
6–45 % of it, and an equal or better estimate in every cell. A single-threaded benchmark cannot show what the
removed allocation costs under concurrent queries; the case for removing it is that cost, not a measured latency gain.
`FulltextPhaseOneScorerTest#shouldScoreAShortListAfterALongerOneOnTheSameThread` and `DecodeIntoTest` in the roaring
module pin the reuse.

**The narrowing limit** (2026-11-03). A scratch probe over the benchmark catalogs computed the match sets of whole plain
`textMatches` queries in one JVM, switching the rule at run time and rotating the rules round by round (100 warm-up
and 400 measured rounds, 32 corpus-derived queries per cell, a quiet box; a forked JMH confirmation was not run). Ratio
of the summed per-query medians to the walked-values estimate alone:

| cell | limit 10,000 | all unions first |
|---|---|---|
| CMS 2 × HIGH | **0.798** | 0.806 |
| CMS 3 × HIGH | **0.968** | 1.146 |
| CMS 2 × / 3 × MEDIUM | 0.995 / 0.997 | 1.088 / 1.228 |
| e-commerce 2 × / 3 × HIGH | 0.996 / 0.999 | 1.278 / 1.514 |
| e-commerce 2 × / 3 × MEDIUM | 0.999 / 0.998 | 1.118 / 1.184 |

A second run swept the limit over 5,000 / 7,000 / 10,000 / 15,000 / 20,000: CMS 2 × HIGH 0.768 / 0.772 / 0.789 /
0.817 / 0.855, CMS 3 × HIGH 0.959 / 0.956 / 0.965 / 0.997 / 0.999, e-commerce 2 × HIGH 1.034 / 1.000 / 1.000 / 0.999 /
1.001 (one query 1.42× at 5,000), every MEDIUM cell within a percent. 10,000 reproduced across the two runs (0.798 and
0.789 on CMS 2 × HIGH). The best route chosen per decision in hindsight would reach 0.73 there, so some headroom is
left. `FulltextFormulaTest#shouldReadEveryTermThroughTheUnionPastTheNarrowingLimit` pins the route.

### F1b: typo tolerance

The engine walker, cursor seek, stem and surface expansion, configuration and ranking landed on
`258-fulltext-query-side` on 2026-11-04 / 05; the cap, single walk and postings budget followed on 2026-11-06
(`f32d0b0b84`, test follow-up `abc35da8ac`). The measurements below are aggregates from internal working notes;
they cover work on that branch before PR #1833. `textMatches` uses submitted-search rules; the as-you-type mode
waits for P3's suggester.

**Night comparison, 2026-11-05 / 06.** `TextMatchesQueryBenchmark`, plain and ranked queries on the e-commerce
catalog (~172,000 products), 64 queries per census cohort, six alternating rounds. By-token, by-vocabulary,
name-phrase, wide-word and fragment cohorts stay separate. Ratios are median fork totals against the baseline
(cap 50, `minLengthTwoTypos = 8`), with 90 % bootstrap intervals. The catalog's own benchmark uses 18–31 % of the
box, so the clean-fork limit was 31 %, not the CMS run's 15 %; it retained 323 of 324 forks. Raising that limit to
40 % did not change the conclusions. Options B and C had identical total counts and ordered page keys to the
baseline throughout the run.

| Change | Complete words / wide words: time ratio | Fragments: time ratio | Allocation against baseline | Outcome |
|---|---|---|---|---|
| C — one walk at the variant's edit budget | 0.85–0.91; every interval below 1 | 0.97–1.01; intervals include 1 | 8–10 % less | chosen; same measured results |
| B — character-bound seek | 1.32–1.48 | 1.15–1.20 | complete words 0.44–0.50; fragments 0.65–0.72 | rejected: slower in all six rounds; no profile was run |
| A — two edits from 9 letters | by-token 0.74–0.75 | neutral; identical work and results | — | rejected: removes two-edit matches of 8-letter words |
| A — two edits from 10 letters | by-token 0.58–0.60 | neutral; identical work and results | — | rejected: also removes 9-letter two-edit matches; one intended word falls from 7,257 hits to none |
| Cap 100 against 50 — wide words | plain 1.014 [0.99, 1.04]; ranked 0.994 [0.97, 1.02] | — | 1.01 | no resolvable cost |
| Cap 100 against 50 — fragments | — | plain 1.130 [0.99, 1.15]; ranked 1.036 [0.99, 1.11] | 1.06 | +0.03–0.1 ms per query; both intervals include 1 |

Threshold changes buy speed by removing matches, not by doing the same work faster. The owner's whole-query
saving estimate was at most about 0.4 ms, so the two-edit threshold stays 8 and remains a server option. C combined
with a higher threshold was not measured. The single-walk equivalence applies to well-formed terms; on malformed
terms the widest walk can recover a validly classified hit that a narrower scalar-successor seek skipped. The
candidate containment and full-cap behavior are pinned by `FulltextSingleWalkEquivalenceTest`.

**Surface-lane write cost, 2026-11-05.** A production e-commerce WAL slice, 401 transactions covering 14 hours,
serial commits, 4 MiB buffer, 12 ABBA single-shot JMH forks, a quiet box before every fork. The comparison isolates
the lane (`2a4d3d78a3` without it, `097666609e` with it): throughput is 0.975 of baseline, a **2.5 % drop**.
This is text-light traffic; it does not price a bulk description rewrite.

**Cap census, 2026-11-05 and 2026-11-09.** `FulltextExpansionCensusMeasurementTest` calls real expansion with the
cap lifted to 10,000 and replays smaller caps. The e-commerce census has 62,558 synthetic queries and no leg
reaches that bound. The CMS corpus (972,611 articles, `html-text` on the body) has 53,718 synthetic queries, the
same harness and seed; 16 legs reach the bound, so “uncapped” is a censored reference there. No real phrases exist
for the CMS corpus. Recall means a clean target stem survives per word / split part / profile group; **kept share
is recall at the cap divided by uncapped recall**, not absolute recall. There is no blended cohort score.

| Replay cohort / kind | E-commerce cap 50: kept share | E-commerce cap 100: kept share | CMS cap 100: kept share |
|---|---|---|---|
| Complete words: by-token, by-vocabulary, name phrases | 100 % | 100 % | 100 % in every cohort |
| Wide words, fragment kind | 99.58 % | 99.86 % | 99.52 % |
| Clean fragments | 99.43 % | 99.93 % | 93.2 % |
| Mistyped fragments | 98.45 % | 99.86 % | **87.95 %** |

Replay overstates the loss: a prefix discarded by the smaller cap can return through the typo leg. The real engine
therefore also ran ranked top-20 comparisons against uncapped; the CMS comparison has the postings budget active
in both arms. Overlap is the intersection divided by the larger returned list size, up to 20; two empty results agree.

| Real engine cohort | Cap | Top-20 overlap | Identical ordering |
|---|---|---|---|
| E-commerce fragments | 50 | 99.83 % | 97.7 % |
| E-commerce fragments | 100 | 99.97 % | 99.5 % |
| E-commerce wide words, fragment kind | 100 | 99.62 % | 99.0 % |
| CMS fragments | 100 | **98.47 %** (clean 98.34 %, mistyped 98.60 %) | 85.8 % |
| CMS wide cohort | 100 | 99.88 % | 98.3 % |

On the e-commerce corpus, complete-word top-20 overlap is 100 % at caps 50 and 100. In the separate real-phrase
round on **seven production catalogs (three tenants)**, finished and open phrases, clean and one-typo controls,
kept share is at least 99.9 % at cap 50 and 100 % at cap 100; top-20 overlap is 1.0000 at both caps and click ranks
are unchanged in all 32 cells. Those smaller catalogs confirm the quality choice, rather than stressing its cost.

**Postings budget at production limits.** `FulltextPostingsBudget` solves
`F + W(k-1) + P*S + M*min(S/k, N)` against `max(25 ms, 25 ns × N)`: `S` is summed postings across the scoped
query and `k` its mandatory word count. Coefficients and the closed-form branches live in that class. For the CMS
corpus, `N = 972,611` and the 25 ms floor applies; the summed-postings limits are:

| Mandatory words | CMS summed-postings limit | Clean fragment queries cut at cap 100 | Mistyped fragment queries cut at cap 100 |
|---|---|---|---|
| 1 | 1,697,056 | 5.3 % | 3.1 % |
| 2 | 1,818,962 | 4.6 % | 2.8 % |
| 3 | 2,175,870 | 3.3 % | 1.8 % |

This is census replay using those limits, not the census harness's older, tighter proposal. At cap 100 the budget
cuts **zero** by-token or by-vocabulary complete-word queries; it cuts 0.4 % of clean and 0.06 % of one-typo name
phrases, and 0.2 % of wide fragment queries at the one-word limit. On every cut query, the intended word's recall
is unchanged: the cut removes only expansions that do not carry the target. The e-commerce one-word limit is over
3 million postings, while its largest whole-query `S` is 229,000 even uncapped; the production budget never bites
there. The earlier e-commerce comparison of drop rules affected under 0.1 % of fragments, so it could not decide
between skipping and stopping. The owner chose the global stop, with exacts kept.

**Expansion wall time is indicative, not latency.** Both censuses run in one JVM on a busy box, uncapped, without
controlled JIT or GC. Complete-word expansion p99 is 15–31 ms per word on the CMS corpus against 10–16 ms on the
e-commerce catalog. CMS fragments take p50 2.3–3.4 ms, p90 51–75 ms and p99 1.4–2.0 s, against about 7 ms p99 on
e-commerce fragments. The CMS capped top-20 run takes half the wall time of the uncapped one on the same queries,
so much of that tail belongs to the 10,000-term setting; **a timed cap-100 measurement was not run**. The postings
budget does not bound the dictionary walk.

**Behavior pinned in code.** `FuzzyDictionaryWalkTest` and `FulltextEditDistanceTest` compare the engine walk and
distances with independent scans; `BucketBPlusTreeSeekTest` compares a seek and every subsequent cursor step with a
fresh cursor. `TextMatchesExpansionTest` covers cap ordering, determinism, uncapped exacts and a discarded prefix
re-entering the typo leg. `FulltextSurfaceExpansionTest`, `FulltextSurfaceFormIndexTest` and
`GlobalEntityIndexFulltextPersistenceTest` cover shared stem/lane caps, normalization, maintenance and persistence.
`FulltextPhaseOneScorerTest`, `FulltextWordRankingFunctionalTest` and `TypoToleranceEngineBehaviourTest` pin the
ranking lanes, split coverage and the historical behavior examples through real evitaQL. `FulltextOptionsTest`,
`FulltextConfigurationFunctionalTest` and `EvitaServerTest.FulltextConfiguration` pin defaults, validation and
configuration loading.

`FulltextPostingsBudgetTest` pins exact reservation above budget, a global stop and an empty required word;
`FulltextPostingsBudgetIntegrationTest` exercises the translator, scope count, group-before-part ordering and census
agreement. Its
`FulltextPostingsBudgetIntegrationTest$Planning#shouldDropUnfinishedStopWordWhenBudgetCutsItsCompletions`
fails without either the post-cut completion check or re-pricing the remaining words. The census does not model
that post-cut stop-word check; its recall replay must not be read as proof of that special path. The implementation's
checks and counterfactual results are recorded in internal working notes.

### P8 — measured, not planned

The spike's own gate (2026-08-25) passed on all four criteria on a production CMS corpus and the
public demo corpus — latency against the actual engine scan rather than a re-implementation, memory
against the analyzer-confirmed budget; the numbers are in [`prototypes/p8-trigram-substring-index.md`](prototypes/p8-trigram-substring-index.md)
§35.1 and are not repeated here, with one exception: the **per-attribute** memory table, which is
carried below rather than left in the spike's working notes, because the aggregate cannot substitute
for it.

**Memory, per attribute — the number that decides what to flag.** Measured on a production CMS catalog
(972 611 articles), variant B (`trigram → valueId`), heap by JOL deep-retained walk
against an empty structure:

| attribute | N/V | heap | serialized | A/B serialized | verdict |
|---|---|---|---|---|---|
| `article.title` (cs) | 1.03 | **158.8 MB** | 114.3 MB | 1.02× | the attribute one would actually flag |
| `article.keywords` | 17.5 | 21.1 MB | 8.2 MB | **8.27×** | valueId compression works |
| `article.authors` | 134 | 2.6 MB | 0.4 MB | **20.99×** | valueId compression shines |
| `article.url` / `.path` | ~1.0 | ~160 MB each | ~131 MB each | 1.01× | expensive — do not flag |
| `article.contentHash` | 1.0 | 138.7 MB | 120.3 MB | 1.00× | a hex hash; never flag |
| `article.<external id>` | 1.0 | 92.6 MB | 45.9 MB | 1.00× | a structured id — `startsWith` territory |
| category / section names | ~1.0 | ~9 MB total | — | ~1.00× | cheap |

The realistic opt-in set (`title` + `keywords` + `authors` + category and section names) is **~184 MB
heap**, and ~25 MB without `title`; flagging everything would be **743 MB**, almost all of it wasted on
hashes, ids and URLs. That contrast *is* the argument for a per-attribute capability, and this table is
what a user needs to make the choice — the aggregate on its own does not say which attribute is which.

Four things must travel with these figures:

- **They are one catalog's shape, not a universal ratio.** The same measurement on two e-commerce
  corpora totals 10.5 MB and 2.4 MB serialized, at very different `N/V`.
- **`A/B` is bounded by `N/V` sub-linearly and is never equal to it** — 134 → 21×, 17.5 → 8.3×, 8.1 →
  4.0×, ~1.0 → 1.00–1.14×. Any cost model predicting the ratio from `N/V` alone is wrong in both
  directions; the residual advantage at `N/V ≈ 1` comes from dense value ids producing fewer Roaring
  containers than sparse entity primary keys.
- **Heap is 1.1×–3.2× serialized** depending on container density, so a budget stated in serialized
  bytes understates by up to three times. State budgets in heap. The JOL figures also assume the
  compressed-oops regime, which flips above a 32 GB heap (+~9 % object overhead).
- **They calibrate P1's own estimates**, which is the forward-looking reason to keep them: P1's gate
  criterion is RAM ≤ 150 MB per 1M products and language, and this is the only measurement of
  comparable structures on a real corpus at that scale.

**The replication census, and why it is kept here rather than in the working notes.** Stage 0's third
measurement asked where attribute-index heap actually sits, because the answer decides whether hosting
the trigram index globally is a saving or a restriction. It was taken with
`AttributeIndex#getHeapSizeInBytes` (the reflective read — summing the public per-family accessors
understates by ~7 %, missing map spines, keys and leaf-page snapshots), grouped by index type:

| corpus | attribute heap | in the global index | replicated across reduced indexes | reduced indexes |
|---|---|---|---|---|
| production CMS catalog (972 611 articles) | 749.0 MB | 99.8 % | **0.2 %** (1.5 MB) | 2 388 |
| e-commerce corpus A | 88.0 MB | 35.8 % | **64.2 %** (56.5 MB) | 6 317 |
| e-commerce corpus B | 169.8 MB | 3.7 % | **96.3 %** (163.5 MB) | 20 835 |

Three things it settles, none of which is derivable from the aggregate:

- **Global-only hosting is validated rather than assumed.** A per-reduced trigram structure would have
  multiplied by more than twenty thousand on corpus B, which is the fan-out profile the production
  catalog behind the write-path tuning record exhibits at ~179 000 indexes. The decision to host at the
  global level was taken before this was measured; the measurement is what makes it defensible.
- **Attribute data is 59–98 % of all index heap** across the three shapes, so this line of work targets
  the dominant term and not a corner of it.
- **The value-duplication problem is entirely a function of reference fan-out.** A CMS shape does not
  have one — 1.5 MB out of 749 MB — while a fan-out shape has almost nothing else. Any future
  deduplication has to be justified per corpus shape, never in general. Its two companion findings are
  under *Open items*: 87–88 % of reduced-index sort-family heap is owner-mode private value trees, and
  reference-type-level indexes hold ≤ 0.2 % of attribute heap, making them a free host for a shared
  dictionary.

**End-to-end query latency.** `SubstringQueryBenchmark` in `evita_performance_tests`: a real embedded
Evita, formula cache disabled, `Mode.AverageTime` in µs/op, `@Threads(1)`, `-f 3 -wi 5 -w 2s -i 5 -r 2s`
on a quiet box. Two arms over the identical corpus — TRIGRAM declares `AttributeFilterAccelerator.SUBSTRING_SEARCH`,
SCAN declares plain `filterable()`. The corpus is all-distinct (so `entityCount == distinctValueCount`,
the unit both gate constants are expressed in), the attribute is a non-localized ASCII `String`, the
query is a plain `attributeContains` with `page(1, 20)`, every answer is checked against a
corpus-derived oracle, and every TRIGRAM cell prints its exact two-sided posting width and its
`accelerated` flag — so no losing cell can be dismissed as a silent decline. The width bisect,
28 cells in one invocation:

| posting width | n = 10 000 | n = 100 000 |
|---|---|---|
| 1 % | 12.26× faster | 8.29× faster |
| 2 % | 5.60× faster | 4.16× faster |
| 4 % | 3.61× faster | 2.05× faster |
| 8 % | 1.60× faster | 1.15× faster |
| 12 % | 1.06× (tie) | **1.34× slower** |
| 15 % | 1.21× slower | 1.52× slower |
| 25 % | 1.80× slower | 2.27× slower |

Monotone in width at both sizes, sign change between 8 % and 12 %, crossover interpolated at **9.52 %
at n = 100 000**. **The n = 100 000 column is the load-bearing one and the two columns must not be
averaged**: at n = 10 000 the SCAN arm — which should be near-constant across pattern classes — scatters
by 41 % with confidence intervals up to ±21 %, against 8–11 % and monotone at n = 100 000. **This
crossover is this corpus's, and does not transfer**: a production corpus at a comparable `n` measures
10.85–13.09 %, for the reasons under *P8 on a production corpus* below.

`MINIMAL_ACCELERATED_DISTINCT_VALUE_COUNT = 256` was priced by the same sweep and kept: at 100 distinct
values every pattern class with a non-empty candidate set ties within its confidence interval — the gate
declines and the scan of a single contiguous leaf block is unbeatable, exactly as the constant claims —
while at 256 the winning classes are already 2.58–2.84× ahead. The floor sits where the wins begin. A
pattern the index proves absent wins even at 100, which does not contradict it: that answer is returned
before the gate is consulted.

The earlier five-class matrix, taken at the shipped `D = 4` on a slightly lighter corpus (so its
absolute scores must not be spliced onto the bisect's), is what condemned that constant and shows the
shape of the win: at n = 100 000 a ~1 % pattern is **9.35×** faster, a handful-of-values pattern
**730×**, and a pattern the index proves absent **1 674×** — while the 15 % and 25 % cells, both
admitted by `D = 4` and both confirmed `accelerated=true`, ran **1.52×** and **2.10×** slower. At
`D = 12` those two decline and take the scan.

**The losing cells genuinely took the accelerated path — checked, not assumed.** This table exists to
refute the one objection that would make the whole retune meaningless: that a "slower" TRIGRAM arm had
quietly declined and run the scan under a trigram label, leaving the comparison measuring nothing. The
fixture prints each cell's exact two-sided posting width and its `accelerated` flag, and for every
losing cell it reads `true`. Ratios are the five-class matrix's, so the column is one run:

| pattern class | n | posting width | width / n | `accelerated` | result |
|---|---|---|---|---|---|
| `COMMON` | 256 | 38 | 14.8 % | **true** | 1.24× slower |
| `COMMON` | 10 000 | 1 500 | 15.0 % | **true** | 1.14× slower |
| `COMMON` | 100 000 | 15 000 | 15.0 % | **true** | 1.52× slower |
| `THRESHOLD` | 256 | 64 | 25.0 % | **true** | 1.61× slower |
| `THRESHOLD` | 10 000 | 2 500 | 25.0 % | **true** | 1.79× slower |
| `THRESHOLD` | 100 000 | 25 000 | 25.0 % | **true** | 2.10× slower |

The bisect confirms it independently on its own corpus: **all fourteen** of its TRIGRAM cells reported
`accelerated=true` at exact widths, including the sign-change cell that decided the retune — 12 %
width, 12 000 postings over 100 000 values, 1.34× slower.

The same flag confirms the floor from the other side: every `n = 100` cell with a non-empty candidate
set reports `accelerated=false`, which is the distinct-value floor declining exactly as it should.

**The formula cache does not earn the eager fold.** `SubstringCacheRepeatBenchmark`, cache ENABLED at
shipped settings, 15 cells (5 pattern classes × n ∈ {1 000, 10 000, 100 000}): `admitted=false` in **all
fifteen**. The counterfactual proves that is a refusal and not a broken probe — with both admission
floors at zero the same 15 cells admit in **eleven**, one of them logging 13 715 interval hits against
0 misses on a 514-byte record. Comparing that floors-removed arm against the shipped DISABLED arm — the
honest measure of what caching is worth when it does happen — the benefit is **1.05–1.11×**, and on the
two widest pattern classes at n = 100 000 it is **0.98–1.00×**, i.e. nothing. The ceiling on
cacheability is the fold, not the query.

**What the fold itself costs** — `SubstringEagerFoldBenchmark`, `matchAndFold` minus `matchOnly`, which
is the *ceiling* on what deferring could have saved and is reached only when a formula is built and then
never computed: 10.5–16.6 % on 15 % patterns, 11.7–17.3 % on 25 % patterns, 39–44 % on rare ones. The
two largest absolute folds (1.5 ms and 2.6 ms, both at n = 100 000) belong to the cells `D = 12` no
longer admits at all.

**Catalog load.** On the real `article/title/cs` of that CMS catalog (V = 943 410 distinct values,
K = 62 079 trigram keys, E = 61.7 M memberships), driven through the production structures with values
arriving in bucket-cursor order as the load path actually delivers them: the incremental rebuild loop
costs **~77 s**, the ordered-append bulk build **4.0 s** — ~19× — and the two indexes were compared
member-for-member across all 62 079 keys before either was timed. Both figures are "accumulate and
build": the bucket-cursor walk that feeds them, ~0.1 s for 943 410 values, is excluded from each. The
catalog paid that figure **twice** (~154 s) because the global index was deserialized once serially and
again inside the async task, with
the second copy discarded; removing the second read is the other half of the win. Two side effects worth
knowing: the bulk-built store is **118 MB against the write path's 151 MB** (22 % smaller, because the
writer materializes each container once at its exact size), and the build holds a transient
`4 bytes × memberships` — **247 MB** on that attribute — that the incremental path never allocated at
once. The finalize strategy was chosen by measurement too: `bitmapOfUnordered` + `removeRunCompression`
at 4.0 s / 118 MB against sorting every buffer into `fromArray` at 6.6 s / 133 MB.

**Write amplification, counted rather than timed.** An exhaustive census over every holdout value of the
same attribute: one new value touches ~86 trigram keys and rewrites **4.77 MB** at the per-key floor —
4.3 % of the whole index — against **1 113 B** for a delta journal, a ratio of **4 285×**. By leaf-page
block size the ratio to that floor runs 512 → 16.91×, 128 → 9.38×, 32 → 4.73×, 8 → 2.23×, 1 → 1.000002
(the last of which arithmetically validates the harness). At the current 512, **94.1 % of every byte
written is a bystander**. `url` behaves the same within ~5 % at every step. The floor should be quoted
as ~3.5–4.8 MB rather than sharply, because the holdout skews long.

**Correctness.** Every increment's guards were proven red by counterfactual before being trusted: 24 of
24 across the index structure and its maintenance, 8 across the query path and the value-id directory,
and all nine of the reduced-index counterfactuals (gate priced against the global tree, no early exit,
price one partition, un-hoist, one operand for all scopes, drop the intersection, drop the confinement,
off-by-one threshold, AND the global plan too) reddened exactly the cases predicted for them, with 44
tests running each time at the shipped factor. Broad regression sweeps
`-Dgroups='(indexing | storage) & !slow & !flaky'` ended at **6 382 tests, 0 failures, 0 errors, 27
skipped**, and one full `unitAndFunctional` sweep at **22 113 tests**, whose two failures were a
pre-existing `_internalBuild` arity defect introduced by the value-id increment — Java inherits statics,
so stale 10-argument calls rebound silently to the parent overload and the mistake could not produce a
compile error — fixed later on the same branch; its three errors were environmental (no Docker, plus two
data-set setup failures under a 22 k-test parallel run).

**Two negative results, kept because they cost real time and will otherwise be re-derived.**

- **A test can be decorative for six green runs.** The reduced-index functional test declared its
  reference with `indexedInScope`, which `SetReferenceSchemaIndexedMutation` maps to `FOR_FILTERING` —
  not `FOR_FILTERING_AND_PARTITIONING`, as a neighbouring test's JavaDoc prose had suggested. Under
  `FOR_FILTERING` the entity-level attribute is never fanned into a reduced index and the planner never
  builds the reduced candidate, so the test passed on the global plan alone. A throwing probe in the
  reduced branch counted **0** hits before the fix and **5** after. The ordering that would have caught
  it: the code that *assigns* the value beats a signature, a signature beats the JavaDoc on the thing
  itself, and that beats prose in another file which merely mentions it.
- **The value-id directory's publication fix has no test, on evidence rather than on assertion.** A
  stress harness ran 10.5 M reads against the pre-fix three-non-volatile-field shape over ~15 000
  rebuilds and produced **no failure**, because `valueOf` validates every hit against the slot it lands
  on, so any mixture of two generations — or a torn read — resolves to `null`, which is also what a
  consistent read of a stale generation returns. The two shapes are observationally equivalent through
  the public surface. What the fix buys is *safe publication* of a freshly built map, which does not
  manifest on x86; the deterministic guard is the rebuild's defensive copy instead.

### P8 on a production corpus — 159 real patterns

**Every latency figure above is synthetic** — the memory and catalog-load figures come from a real
corpus, but no measurement of the gate itself did. On 2026-08-30 that question was put to a real
production e-commerce catalog — 157 410 products across 18 collections — over its three
identifier-shaped `String` attributes. **159 patterns, both arms measured for every one of them, both
arms verified element-identical for every one of them.** Patterns are real substrings drawn from the
real corpus at lengths 3, 4, 5, 6 and 8.

Four properties of the harness decide how the numbers may be read. The two arms enter at the seam the
query engine uses — SCAN is `FilterIndex#getRecordsWhoseValuesContains` then `Formula#compute()`,
TRIGRAM is `TrigramSubstringSearch#match` then `InvertedIndex#toFormula` then `Formula#compute()`,
taken verbatim from `AbstractAttributeStringSearchTranslator` — and both fold through the same
`toSortedOrFormula`, so the fold is not charged to one side. **The gate's verdict is observed, never
inferred**: each pattern is run once with the real displaced-scan counter and a `null` return is a
decline. **Both arms exist for every cell**, because the timed trigram arm passes a threshold that
satisfies the gate unconditionally while executing byte-for-byte the same path — so a cell the gate
*declined* still carries a trigram number, which is what makes every row a test of whether the gate's
call was right rather than a report of what it chose. And with no synthetic oracle available on
production data, **arm parity is the oracle**; it held 159 times out of 159.

**The corpus census — what tells a future reader which attribute shapes suit this index.** All three
attributes are indexed in `LIVE|ARCHIVED`, so the figures are all-scope:

| attribute | n (distinct) | value shape | trigrams/value | distinct trigrams | hottest trigram | verdict |
|---|---:|---|---:|---:|---:|---|
| `Product.code` | 157 410 | 93.6 % exactly 6 chars, ASCII, 99.9 % UPPER | 4.07 | 3 182 | 1 764 = **1.12 % of n** | near-ideal; cannot degenerate |
| `Product.catalogNumber` | 155 832 | 0–30 chars, separators, Czech diacritics, NBSP | 7.62 | 31 867 | 18 924 = **12.14 %** | the ordinary e-commerce identifier |
| `Product.ean` | 116 978 | 99.85 % exactly 13 digits, alphabet of 10 | 10.95 | **1 132** | 39 061 = **33.39 %** | the adversarial shape |

The shape that hurts is a **long value over a tiny alphabet**: `ean`'s 13 digits over ten symbols yield
11 trigrams per value but only 1 132 distinct trigrams, so posting lists are enormous (median 642,
p99 10 366) and a 3-character query returns a third of the corpus. `Product.code` is the opposite —
fixed width 6 over 56 ASCII symbols — and the *hottest trigram in its entire alphabet* selects 1.12 %
of `n`, which is why no pattern on it can degenerate.

**The crossover on real data, and the correction it forces.** Read off the 3-character single-trigram
rows only — the one shape where the candidate bound, the intersection and the verified set coincide,
which is the regime the synthetic corpus lived in and therefore the only apples-to-apples comparison:

| attribute | last share still winning | first share already losing | interpolated crossover | implied optimal factor |
|---|--:|--:|--:|--:|
| `code` (n = 157 410) | 1.12 % at 8.42× | — (corpus cannot produce one) | not reachable | — |
| `catalogNumber` (n = 155 832) | 6.82 % at 1.56× | 12.14 % at 0.92× | **11.29 %** | 8.9 |
| `ean` (n = 116 978), run B | 10.67 % at 1.01× | 18.88 % at 0.72× | **10.85 %** | 9.2 |
| `ean` (n = 116 978), run A | 10.67 % at 1.15× | 18.88 % at 0.72× | **13.09 %** | 7.6 |

**This falsifies the `n`-scaling reading of the synthetic ladder, and the record above has been
corrected accordingly.** That ladder — `1/f*` = 7.8 → 11.0 → 17.8 at n = 10⁴/10⁵/10⁶, roughly `n^0.18`
— predicts the crossover *falls* as `n` grows, so at n ≈ 117 000 it should sit a little **below** the
synthetic 100 000 figure of 9.5 %. The prediction registered in writing before the run, interpolating
between the synthetic 10⁵ and 10⁶ cells, was **8.3–8.7 %** — a factor of ~11.5–12, i.e. the shipped
constant almost exactly, which was the headline claim the run was designed to test. Measured, the
crossover sits **above** the synthetic figure rather than below it, at 10.85–13.09 %, wanting a factor
of **7.6–9.2**. The three synthetic points remain three honest
measurements *within their own corpus*; what is dead is treating them as a scaling law transferable
across corpora. **Over this range corpus character dominates `n` outright**, which is why the shaped
gate's revisit condition was withdrawn rather than acted on.

`ean` produces the entire sweep from 0.42 % to 33.4 % with the bound exact throughout, and it is the
cleanest single ladder in the run — 19.96× at 0.42 %, 7.19× at 1.33 %, 2.22× at 4.17 %, 1.53× at
6.53 %, 1.27× at 8.12 % (the last admitted cell), then 1.10× / 1.06× / 1.01× across the declined
9.39–10.67 % band, 0.72× at 18.88 % and 0.44× at 33.39 %. `f*` over every pure-regime row above 1 %
width across all three attributes is **0.088–0.112** — near-constant, as the model says — and its value
carries the physical reading the synthetic corpus could not supply: **a candidate costs the trigram
path roughly ten times what a bucket costs the scan**, because the scan steps a cursor through one
contiguous sorted array while each candidate costs a directory probe plus, for each survivor, a tree
descent. `1/f* ≈ 10` *is* the crossover.

**Zero regressions in 159 patterns, and a decline is free.** `admitted-but-slower-than-the-scan` = **0**
across the whole run. That is exactly the asymmetry `REQUIRED_NARROWING_FACTOR`'s JavaDoc argues from,
now upheld on real data rather than asserted. The other half of the asymmetry was measured end to end
through the public query API (a second catalog declaring plain `filterable()` as the SCAN arm, asserted
to host no accelerator): **every declined cell lands within 2 % of 1.00×**. The cardinality probes and
the threshold comparison are not measurable against the scan the gate then runs — so the only cost of a
conservative gate is the forfeited win, never a tax on the queries it declines. The index-level ratios
also survive the planner — a 4-character `code` prefix measures 13.89× at index level and 13.19× end
to end, a 3-character `catalogNumber` fragment 3.98× and 3.84×, a three-digit run 1.56× and 1.47×.
Only extreme ratios compress, because the trigram arm hits a fixed per-query floor while the scan does
not: a full-length `code` matching exactly one product is 5 898× at index level and 541× end to end.
That caps how large a reported win can get and never reverses a verdict.

What the gate forfeited: **12 wins** — 8 of them worth 1.01–1.33×, which is invisible, and **4 worth
1.93×–4.97×**, which is not. All four are the same shape, and they are the strongest evidence in the
run for a second gate input.

**The strongest evidence for a second gate input: four patterns with a bit-identical gate input and
five different answers.** A run of zeroes of any length yields the single trigram `000`, so on
`catalogNumber` these all present the gate with a bound of 18 924 = 12.14 % of `n`:

| pattern | candidates | entities matched | forced-trigram speedup |
|---|--:|--:|--:|
| `000` | 18 924 | 19 312 | 0.92× |
| `0000` | 18 924 | 5 968 | **1.93×** |
| `00000` | 18 924 | 3 533 | **2.58×** |
| `000000` | 18 924 | 2 077 | **3.25×** |
| `00000000` | 18 924 | 159 | **4.97×** |

Same candidate set, same gate input, five answers spanning 5.4×, and the gate declined all five
identically. **Survivorship decides the win and the gate cannot see it** — each survivor costs a tree
descent the scan never pays. The four are separable for free, too: they are patterns whose length
materially exceeds their trigram span, so even bare `pattern.length()` distinguishes them. That is the
cheap improvement, and it is an *input*, not a boundary.

**How loose the gate's input is.** The candidate upper bound (`TrigramIndex#pricePattern`) bounds the intersection from above without
materializing it, which is what makes it cheap; on real multi-trigram patterns it is also very nearly
uninformative:

| attribute | multi-trigram rows | bound / actual candidates, median | p90 | max |
|---|--:|--:|--:|--:|
| `code` | 24 | **15.9×** | 195× | 234× |
| `catalogNumber` | 41 | **10.2×** | 90× | 252× |
| `ean` | 52 | **13.6×** | 483× | **4 752×** |

The synthetic corpus planted one marker token, so its trigrams were perfectly correlated and the bound
was tight. Real identifiers have near-independent trigrams, so the intersection collapses far below the
smallest posting: one 6-digit `ean` fragment has a bound of 7 724 (6.6 % of `n`), resolves to **2**
candidates, and runs 1 144× faster than the scan. Every large `bound/actual` is a row where the gate
prices a cost that will not be paid.

**`Product.code` — 34 of 34 accelerated, worst case 8.42×.** The widest bound the corpus can produce is
1.12 % of `n` against a gate admitting at 8.33 %, i.e. 7.4× of headroom, and the worst measured cell —
a pattern equal to the hottest trigram in the whole alphabet — runs at **8.42×**. Typical cells run 30× (a
median-width 3-char pattern) to 2 000×–11 000× (6- and 8-char patterns, where the candidate set
collapses to single digits before verification cost can matter). The attribute exists in **17 of the
catalog's 18 collections**, is 100 % distinct in every one of them, and is the natural target of a
"search by product code" box. It is unreachable today for the schema-spelling reason recorded above.

**What was not measured, and where the numbers are soft.** The crossover is a **range, not a point**:
the sweep was run twice and the *absolute* scan cost moved by up to 25 % between runs (`ean` scan
5.13 ms in run A, 4.00 ms in run B), because the scan is a linear walk of the whole tree and is
sensitive to heap layout and GC state; within a run the ratio is stable. `Product.code` **cannot
bracket a crossover at all** — its hottest trigram covers 1.12 % of `n`, so the corpus cannot produce a
losing pattern for it. The measured catalog is a **rebuild** from the corpus's real values with the
capability declared up front (see the migration blocker under *Open items*), and it puts all 157 410
products in `LIVE`, whereas production splits them into `LIVE` (118 772) and `ARCHIVED` (38 638) —
one index per scope. That deviation makes **production safer than what was measured**, since a smaller
`n` moves every cell further from the crossover, never closer. The rebuild's fidelity is checked rather
than assumed: it refuses to emit a number unless it reproduces the phase-1 census exactly, both the
distinct value count and the distinct trigram count, per attribute — reproducing a 31 867-symbol
trigram alphabet to the unit is what says the corpus under measurement is the production one and not a
lookalike.
Not measured at all: cold-cache behaviour (both arms ran warm, which if anything *understates* the
trigram advantage, since the scan touches the whole tree and the trigram path a small working set),
concurrency, index build time and memory footprint, the formula cache (deliberately out of the loop —
`SubstringCacheRepeatBenchmark` asks that question), and `attributeEndsWith`, which shares the path but
was not swept.

### Query-side verification

These are recorded runs at the stated revisions. The query-side merge run with `-Dgroups=fulltext` covered
**3,979 tests, 0 failures, 0 errors, 0 skipped**. The first expanded tag run on 5 Dec covered 187 classes and
3,221 tests, up from 116 classes and 2,615. The whole-suite run at `65a4f3a368` reported **51,187 tests,
0 failures, 0 errors, 68 skipped** in 21 min 30 s. The later cache-order and distinct-plan regression assertions
landed at `cffd2fc6ba`. The refused implicit-collection-create case was documented at `21d7b62ed4`. The searchable usage statistics
landed at `9fc9ad3ae9`. Their whole-suite run reported **51,217 tests, 1 failure, 0 errors, 68 skipped**. The
failure was `EvitaServiceCatalogLifecycleTest#shouldNotAnnounceFailedOperationAsFinished`, which passed 19 of 19
in isolation and passed in both earlier full runs. `FulltextSchemaCapabilityUsageFunctionalTest` (10 tests) and
`EvitaManagementServiceCapabilityUsageFunctionalTest` (one test against a real gRPC server) cover the counting
rules and the client-version filter.

- `FulltextQueryFunctionalTest`, `FulltextFieldAnalysisFunctionalTest`, `FulltextWordRankingFunctionalTest`
  and `FulltextTypoQueryFunctionalTest` pin mandatory words, analyzer alignment, quality lanes and completion.
  `FulltextPostingsBudgetIntegrationTest` pins the dropped final-stop-word reprice.
- `FulltextPlaceSelectorsFunctionalTest` compares selection with the equivalent restricted schema.
  `FulltextReferenceHavingFunctionalTest`, `FulltextCompositionFunctionalTest` and
  `FulltextNegativeReferenceKeysFunctionalTest` cover pooled versus row-local semantics, lifting and signed keys.
  `FulltextAssociatedDataFunctionalTest` covers associated-data matching.
- `FulltextPlaceWeightsFunctionalTest` covers scoring by place, independent ordering policies, scopes,
  segments and validation when nothing matches. `FulltextResultCacheFunctionalTest` checks four cache-enabled
  cases, including sibling admissions/hits, stable scores and order on repeat, and new order after a write.
- `FulltextQueryApiFunctionalTest`, `FulltextSchemaValuesFunctionalTest`,
  `FulltextDecimalWeightApiValidationTest` and `GrpcFulltextMutationCdcFunctionalTest` exercise the public API
  mirrors and decimal values. `FulltextAnalyzerBehaviourSchemaTest`, `FulltextAnalyzerSamplesPersistenceTest`
  and `AnalyzerWalkthroughManagementTest` cover sample rules, lifecycle, persistence and tracing.
- `TextMatchingTelemetryFunctionalTest`, `TextMatchingTelemetryApiFunctionalTest`,
  `RankingTelemetryFunctionalTest`, `FulltextRankExplanationFunctionalTest` and the REST, GraphQL and gRPC
  entity telemetry tests cover record fidelity and transport. `TextMatchMetricFunctionalTest` checks the JFR
  event with and without explicit telemetry, on both execution paths, and across distinct verified plans.
- `WarmUpRefusedSchemaPersistenceTest`, `NormalizationAfterWarmUpSchemaRefusalTest` and the lifecycle cases
  in `FulltextAnalyzerBehaviourSchemaTest` cover restart, repair before publication, a refused go-live racing
  close, and the distinction between preflight refusal and refusal after an accepted change.

**Click replay.** Mean reciprocal rank (MRR) on the real product-family replay went from **0.3284 to 0.3487**
for submitted search and **0.4023 to 0.4241** for autocomplete with weighted places. Zero cross-place bonus
returned 0.3396 and 0.4156. Searching parent products through composed variant text gave 0.3633 and 0.4318 versus
0.3029 and 0.4072 with a parent filter alone. The content-block composition replay and its reproducible comparison
conditions are retained in [query-side measurements](query-side-measurements.md) (internal, §7–§10).

**Measured costs.** The planner-path refit found about 13 µs fixed, 4 µs per additional word and 4–7 ns per posting.
Ranking added about 13 ns per match. Sparse postings cost 6–8 ns each and dense postings 0.3–4 ns each. These
are empirical fit coefficients, not budget constants. In the 2–3 Dec CMS comparison, cap 50 was 11–16% faster
for fragments than cap 100 but changed results for 102 of 128 fragment queries. Removing the cap took 5.0×
as long on fragments (2.9× with ranking), with the slowest query rising from 0.10 s to 1.15 s. The signed-key
scorer fix returned identical results and nine of ten timing sets were within 2.3% of the previous build.
The supporting note gives the remaining cells and limits of the measurements.

**Final timed run.** On 17–18 Dec 2026 the final build was timed against the 3 Dec build those costs came from, with the
same queries, seeds and cells, each build reading a catalog it had built itself. All 80 e-commerce and 24 CMS timed
forks ran on a quiet machine. Both builds returned identical result counts and first pages in every cell. On the
e-commerce census cohorts, plain search stayed within 3% of the 3 Dec build in all five cohorts, and name phrases were
4% faster. Ranked search cost about 2% more, and ranked fragments 7% more (90% interval 1.5–9.3%). Ranking fragment
queries now adds about 0.32 ms per query instead of 0.21 ms. On the CMS corpus at cap 100, fragment queries stayed
within 1.3%, plain and ranked; wide queries were 4% slower plain and 5% faster ranked. The extra ranked cost has not
been profiled. Between the two builds, the ranked path gained ranking-explanation capture, ordering provenance and
text-matching telemetry, and allocation per query stayed the same or fell.

## Consequences & open follow-ups

**What this enables.** Fulltext, facets, prices and hierarchy in one query over one snapshot; a
deterministic, explainable order that reproduces on every replica; ranking freshness (boost tables,
synonyms, entity dictionaries) without a reindex, because in the bitmap model boosts never touch the
write path; and a closed learning loop with Sage, which exports features from the same snapshot the
query ran over.

**What it costs.** A permanent maintenance commitment for in-house structures, without Lucene's
community. The calibration is in the repository already — the vendored RoaringBitmap fork is
experience of the "manageable, we have a process, but it is not free" kind.

**What P8 delivered, and what it costs.** `attributeContains` and `attributeEndsWith` stop being a
full scan on attributes that opt in, and the four "shared hard parts" the ordering decision named are
now worked examples rather than open questions: a scoped schema capability that refuses the change the
engine cannot perform, an MVCC-safe persisted id allocator on the shared value tree, a new index
component on the global index — which, in the event, needed no persisted form at all, so that part of
the path-finding came back as a *negative* answer worth having — and the formula-cache contract for an
accelerator whose work happens during translation. The price is per-attribute memory: the realistic
opt-in set on the measured CMS catalog is ~184 MB heap on 972 K articles, +25 % over that catalog's
existing attribute-index heap, against 743 MB if everything were flagged. That is why the capability is per attribute, and why the
brief's census names the attributes never to flag (hashes, structured ids, URLs). The gate constant is
a hand-set stand-in and is known to be one; the planner's cost model is what replaces it.

**What a production corpus then said about it.** The accelerator was measured against a real
e-commerce catalog on 159 real patterns, and the two properties that decide whether an opt-in
accelerator is safe to ship both held: **zero regressions**, and a decline that costs under 2 %
end to end. The win on the shape this is for is large and not fragile — a fixed-width product code
accelerates on every pattern of three characters or more, worst case 8.42× and typically far more.
Two costs came with that. The gate is measurably conservative (it forfeits four wins of 1.93–4.97×)
and the reason is now understood to be its *input* rather than its threshold, which redirects the
follow-up work. And **no existing catalog can turn the feature on**: the two refusals that make the
capability safe compose into a lock-out with no reindex path behind it, which is a shipping question
rather than a tuning one. Both are open items below.

### Open items — the fulltext query side

- **User documentation (#2351, 2027.1).** On 17 Dec it moved out of PR #1833. Runnable examples require a demo
  dataset rebuilt with searchable places. The filtering and ordering chapters need examples for locales and
  scopes, associated-data extraction, top-level versus row-local reference search, composition, and weights.
  The existing external API links to those chapters resolve when the chapters land.
- **Searchable-place capability usage.** It reuses the schema capability registry of
  [2026-08-19][capability-usage] and inherits two counting defects of that registry, which are tracked on `dev`.
  An ALIVE commit counts each update twice (#2358), because the session and the WAL incorporation both
  flush. A rolled-back schema change can prune a still-declared row (#2359). The fix tried for #2358 was not
  enough: the session and the replay do not always update the same registry with the same work. Remove
  `EvitaManagementService#filterCapabilityUsageForClient` once 2026.3 clients are no longer served. The
  management surface still has no user documentation page.
- **Reindexing (#409).** Enabling search on existing data or changing the indexed chain, pivot or extraction
  cannot build a complete replacement on its own. Rebuild under the new definition on the catalog snapshot.
  Preserve the retired generation's identity, and make the rollout cost visible. Retune lifted-postings pricing
  when a production reference fan-out replay exists.
- **Accepted legacy collection-name collisions.** A catalog already containing a name newly reserved by
  telemetry can load, but the affected catalog's REST and GraphQL schemas fail to build when a type collides.
  Java, gRPC and other catalogs remain available. A historical create or rename to one of the reserved names
  still in WAL can fail on replay, because it invokes the same mutation constructor as a new call.
- **Diagnostic and reference limits.** Direct nested references do not yet have final-result membership
  evaluation. The query record marks unavailable evidence and the metric can be unknown. Entity text comparison
  may fetch self-target fields in the one owner read even when the self-target falls outside the 10-target cap.
  Eliminating that extra field read would require a second fetch for the common case. Reference duplicates,
  exact lift fan-out, fetched-reference filtering and deeper reference scores have the limits below.
- **Semantic search and ranking.** A production `matchSummary` with `onlySemantic`, per-entity origins,
  semantic threshold/ordering records, fusion and re-ranking diagnostics wait for the semantic leg. The
  synonym weight affects strength only and the phrase-boost table reorders the found set, if those two
  designs are implemented. The future boost policy promotes ahead of text quality, demotes within a quality
  tier, and keys by a phrase normalized for case, accents and spacing (internal, §A13–A15).
- **evitaLab.** Build Text and Ranking tabs, the separate Entity tab and the analyzer view linked from the
  schema. Numbered search, word, place and ordering IDs connect the views. Keep analyzer groups collapsible,
  list ranking evidence on the entity row, and show each missing word beside the stored-text evidence
  (internal, §3–§5, §14).
- **EvitaEL value failures (#2258).** PR #2263 established the evaluator's concrete exception contract.
  The narrower catch in the fulltext extractor remains a follow-up at this revision.
- **Final verification.** Exercise the six new 2026.3 readers against released catalog bytes. The final timed
  run (see *Query-side verification*) did not profile the extra cost of ranked fragment queries, and the timed
  comparisons left long sampled queries and reference fan-out unmeasured.

### Open items — the fulltext core

- **Exact terms reached through a composed reference stay uncapped (decided 2026-11-10).** One exact word held by
  1,000 targets, each referenced by the same 4,000 owners, costs 1,000 owner lookups and 4,000,000 produced owner
  postings (collapsing to 4,000) - above the ordinary allowance, kept like every own exact term
  (`FulltextTermLifterTest#shouldKeepCommonExactAndReportItsLiftWork`). On the production e-commerce catalog measured
  so far a block has p50 1, max 10 owners. **Dropping an over-budget lifted exact** like an inexact term - *rejected
  because* it silently loses owners whose referenced entity holds the very word searched. **A separate hard limit
  with an error** - *rejected for now because* no measured workload yields its value and it fails a query that would
  only be slow. Trading completeness for time needs an explicit new query constraint (most likely a `require`
  constraint) that sets its own time bound for owner fan-out; the engine never relaxes it implicitly. Still open:
  that constraint, and recalibrating the predicted-time coefficients for partition lookups and owner fan-out.
- **Text on fetched references is refused (2026-11-10).** `referenceContent(..., filterBy(textMatches(...)))` fails
  clearly in `ReferenceRowFilterCompiler`; supporting it means analyzing fetched row values at fetch time.
- **Reference scores reach one level only (2026-11-09).** A target's own `entityHaving` / `groupHaving` sources -
  Product -> Brand -> Country with the text on the country - filter the owner but do not rank it; only the
  target's own `textMatches` sources are carried (`ReferenceOwnerFulltextScoreAccessor`). Carrying deeper sources
  needs the target accessor to expose its own visitor's registrations; nothing asked for it yet.
- **P1's plan needs three corrections before anyone implements from it (2026-09-17).** They are
  measured, not proposed, and the detail is in
  [`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md): §5.3's linear
  merge must become a **galloping** one with a per-expansion cost selector; the phase-1 budget must be
  written as **`2.4 ns × candidates + 32 ns × summed postings + 21 ns × matched documents`** rather than
  as a single posting count, because a query matching every candidate spends 21 of its 25 ms before
  walking a posting; and typo expansion must default to **literal prefix 2**, since at prefix 1 a single
  real query token walks 811,725 postings — more than the whole-query budget. A first attempt at the
  merge binary-searched the *whole* candidate array and left the dense cases flat; gallop from the
  cursor instead.
  **Done on 2026-11-06:** `FulltextPhaseOneScorer#chooseMerge` selects the merge per expansion and
  `FulltextPostingsBudget#limit` bounds inexact expansion using the real query-path fit with a 25 ms floor and
  a default one-character non-fuzzy prefix (`FulltextOptions#DEFAULT_NON_FUZZY_PREFIX`).
- **The index is persisted, not derived on open, which pulls sidecar format versioning into P1
  (2026-09-17).** Build 325,352 ms against a measured catalogue open of ~33,000 ms — 9.9×, against P8's
  "derive" precedent, because P1 re-analyses the corpus where P8 replays value counts. §4.3.5 of the
  prototype therefore stops being optional.
- **The CMS profile needs a per-attribute analyzer seam, and P1 priced what the missing filters cost
  (2026-09-17).** §7's ruling is that a deployment strips HTML and extracts only the fulltext-relevant
  parts of the JSON the CMS corpus carries in `data-` attributes. Measured, that configuration is worth
  **46% of the index footprint and 39% of the build** — analysed raw, the paragraph tag reaches 100%
  document frequency and 19 of the 25 widest posting lists are markup rather than prose. The stripper is
  a small addition, already inside the pinned `lucene-analysis-common`. The extractor is not: the
  assignment seam is per `(entity type, locale)`, so a title and a body in one collection and locale
  share an analyzer, and a path expression meant for the body would be applied to the title. **This
  resolves P5's open question P5-4 with evidence** — the need for a per-attribute override is not a
  preference about recipes, it is a filter that is only correct on one attribute.
- **Closed 2026-10-01 — the Czech/Slovak fan-out gap is by design.** The 2× difference P1 measured
  (**cs 2.057 against sk 1.043** terms per position over a production e-commerce catalogue) re-measures
  identically on the merged analyzers, and P5's whole-lexicon sweep already accounts for it: 77–87% of
  Czech, Romanian and Polish words fork into several stem variants once diacritics are folded, against
  4.4% of Slovak ones, and Slovak coverage is machine-checked by `SlovakVariantStemmerLexiconTest` with no
  uncovered word. It was opened on the mistaken claim that P5's fixtures were Czech-only. Detail:
  [`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md) part 9.
- **The aggressive stemmer collapses unrelated lemmas, and the cost lands on phase-2 ranking
  (2026-09-17).** Among the twenty-five widest posting lists of a production CMS corpus, `muh` merges
  *můžete/můžou* with *muž/muže* and `cl` merges *celý/celé* with *čelo/čelit*. Ordinary behaviour for an
  aggressive stemmer rather than a defect, but it is a precision cost that P7's ranking inherits, and it
  is cheaper to know now than to rediscover there.
- **A searchable field must carry a locale, and one production catalogue is already locked out by it
  (2026-09-17).** The rule itself is settled — it is the last row of *Decisions taken* above, with its
  three rejected alternatives. Its consequence is not: a `keywords` attribute that is filterable and unlocalized can
  never take `searchable()` as it stands, and localizing it moves its filter index into the per-locale
  partition, breaking a downstream consumer that filters without a locale. The export side declined for
  that reason, correctly. Fulltext over that field now needs a second migration **plus** the query-side
  `entityLocaleEquals` change that was just declined. **The rule must reach F1's
  `AttributeSchemaContract#validate`, next to the `acceleratedFor(...)` refusal precedent**, and the
  migration cost must be stated to anyone planning a fulltext rollout over an existing catalogue.
  **The rule landed 2026-10-05** with the `searchable()` schema API, in `AttributeSchemaContract#validate`; the
  migration cost still has to be stated to whoever plans a rollout.
- **`searchable()` exists in the Java API only, and must not ship that way (2026-10-05).** The schema API landed
  without its gRPC, GraphQL and REST mirrors, which F1 adds together with the query constraint. Until then: a schema
  read through gRPC - the Java driver included - reports **no attribute as searchable**; the GraphQL and REST
  output of a create-attribute mutation carries a `searchableInScopes` property no descriptor declares, because that
  output is built by reflection over the mutation's constructor; and `SetAttributeSchemaSearchableMutation` has no
  external-API converter, so a change-data-capture stream reaching one through those APIs fails. The user
  documentation of `searchable()` and its schema-capability usage statistics wait for the query constraint as well.
  **Done on 2026-11-16:** `EntitySchemaConverter` and `CatalogSchemaConverter` preserve searchable settings in
  gRPC schema reads, and `CreateAttributeSchemaMutationDescriptor` and the
  `SetAttributeSchemaSearchableMutationConverter` implementations cover mutation output and CDC through gRPC,
  GraphQL and REST, with user documentation and usage statistics tracked under query-side open items above.
- **A runtime-registered analyzer does not survive a restart (2026-10-05) - closed 2026-11-03: runtime registration
  is gone.** `FulltextAnalyzerRegistry#register` never had a production caller and was removed together with the
  machinery it served - `AnalysisMode`, `AnalyzerSlot`, the assignment resolver and the phrase slot. Analyzers are
  declared in the catalog schema instead (F1c), which is persisted and replicated through the WAL and so available
  before the indexes load. The fingerprint that pins what an analyzer *does* under its name is still F1c's work.
  **Done on 2026-11-03:** `FulltextIndex#getOrAssignFieldId` records the resolved index chain's fingerprint.
- **A persisted analyzer or pivot that disagrees with the schema degrades, it is never refused (decided 2026-10-05).**
  Until F1 moves them into the schema, each fulltext index persists the analyzer that built its terms and every field's
  length pivot (the `TODO JNO … #258` sites). When the schema later says otherwise, the catalog still loads and the
  index keeps serving - consistent with the rule that no schema change is refused for stored data. The rebuild that
  would reconcile the two is #409's, and the site where an index reloaded with its persisted analyzer meets the newly
  assigned one - `GlobalEntityIndex#getOrCreateFulltextIndex`, which hands out the existing index unchanged - carries
  `TOBEDONE JNO #409`. Degrading safely has one condition: an index must keep using the analyzer and pivots it was built
  with until it is rebuilt. Removing a value re-analyzes its text to find the postings to drop, so removing with a
  different analyzer than the one that indexed it would leave stale postings behind - phantom hits, the one outcome the
  rule forbids.
  **Superseded on 2026-11-03:** `TextMatchesTranslator#prepareUnionFormula` skips mismatched generations, and
  `FulltextIndex#getOrAssignFieldId` and `removeValue` retire them without changing the catalog's loadability,
  with #409 still needed to build the complete replacement.
- **P5 merged on 2026-09-24 (PR #1453); the 2026-09-02 blockers are closed.** The two red tests
  asserted accent-stripped recall the index chain alone could not deliver; the asymmetric M7 analyzer
  pairs that graduated on 2026-09-15 deliver it on the search side, and `CzechAccentTypingTest` was
  removed in that commit (`a37950c15`). Polish now folds diacritics like the other three languages; the
  generic chain deliberately does not. The word/number split filter is decided rather than missing: off by
  default, in the chain after the tokenizer, and shipped together with the per-attribute switch
  ([`prototypes/p5-word-number-split-comparison.md`](prototypes/p5-word-number-split-comparison.md) §7) —
  until then `WordNumberSplitAnalysisTest` pins its contract. On the synced branch (2026-10-01) the
  analyzer and trigram suites ran 299 tests, none failing. Two review points of 2026-08-25 were not
  re-audited at merge: a note on `register` that JPMS consumers must require Lucene themselves, and the
  process-static set behind the unknown-language warning.
- **The incubator-module wiring is now shared, not P6's to fund (2026-09-17).** The JDK 21 baseline
  landed, but no pom in the tree carries `--add-modules jdk.incubator.vector` and no `module-info.java`
  declares it, so jVector still selects its scalar provider and reports no error while doing so — the
  measurement trap of P6 §3.1 survived the bump intact. The switches are owned by
  `2026-09-10-simd-vector-api-feasibility` (#1541, "provider and wiring"), which reaches the same module
  from the roaring containers and two query kernels and rejected a hard `requires` in favour of
  `requires static` plus self-detection. P6 must consume that wiring rather than introduce a second
  provider, and whichever lands first, the JMH fork stays P6's own problem — it inherits no launcher
  arguments. That record also lists as open a question this one answers: jVector does carry its own
  Panama provider with the same `--add-modules` requirement, verified in `p6-vector-spike.md` §4.2.
- **Semantic search is a phase dependency, not a gap.** Today's Lucene client has kNN over a
  `vector` field, document and query embeddings, and a query-vector cache, all deployed. For us it
  arrives with F2, and `float[]` is not a valid attribute type today. A customer using semantic
  search now needs either F2 finished or a temporary parallel run of both solutions.
- **Semantic search: what the 2026-11-02 design leaves open.** The decisions above settle the two embedding
  modes, the embedder definition and its key, the write path and graph maintenance, storage, localization, the
  threshold filter and its per-query calibration, composition with `or` / `and` / `not`, the names and the
  field-weight rule. The ordering (`relevanceText()`, `relevanceSemantic()`, the `fusion` container)
  is settled too. Still open: the exact syntax of per-input weights and the window inside `fusion`, and which
  orderings besides the two relevances `fusion` accepts when that add-on comes. P6 step 7a
  decides the *t* of the field-weight rule, the shipped z of the three levels, and whether per-field vectors beat the
  joined baseline at all — which, if they do not, comes back for a decision. After the cross-validation of the same
  day, these are open as well:
  - **What a level means.** The robust entity-level estimator is the baseline; step 7a measures it against "a level
    is an expected number of noise hits" (STRICT ≈ 1, DEFAULT ≈ 10, BROAD ≈ 100, z derived from the collection
    size) and against an automatic floor per embedder from pseudo-queries, on queries with no relevant document and
    on cohorts by chunk count.
  - **Where raw vectors live under a threshold (decides row 132's verification clause).** Verifying every returned
    entity against its raw vector reads as many vectors as the threshold admits — ~65,000 per query at a broad level
    (z ≈ 1.5, ~7 % of the CMS corpus of 972,611 articles), ~1,300 at z = 3. P6's budget keeps only 1-bit codes on
    the heap, and a pod whose memory is reserved for the JVM has little page cache for 3 KB raw vectors; ~140
    scattered reads per query are acceptable, tens of thousands are not, and the raw vector stays a single copy in
    associated data. Under a model (σ = 0.05, D = 768, the empirical Extended-RaBitQ error bound) a 1-bit code
    cannot decide ~172,000 entities at z = 3, an 8-bit code ~140. The candidates: membership defined on a stored
    4- or 8-bit code (a deliberate change of meaning, with the calibration on the same codes and deterministic
    quantizer state); a cascade heap code → disk code → raw vector, which models as viable only at high z; codes
    stored in similarity order (as Elasticsearch's DiskBBQ), whose reads grow with the admitted fraction;
    certified per-vector error bounds. Smaller dimensions are not an option — the model is not evitaDB's. The
    calibration sample and the delta need raw vectors too. Associated data is Kryo-serialized and
    `StorageRecord.readRaw` returns serialized, possibly compressed bytes, so a float reader is P6 work. Handed to
    the P6 owner on 2026-11-02; P6 step 7 measures it, then row 132 is decided again.
  - **A threshold-retrieval gate in P6**: recall of the whole admitted set against an exhaustive truth, facet and
    count error, cost per level including the broad one, and the expected admitted fraction (≈ Φ(−z)) as a planner
    input; the candidate cap that refuses an unnarrowed negation comes from the same measurements.
  - **The JSON form of `VectorEmbedding`** in GraphQL and REST — the evitaQL base64 string, or an array of numbers —
    decided with the external-API work. The unit of a chunk length (`chunking(sentences(400))`) is stated there too.
  - **A client-vector field names an "embedder" that embeds nothing** (`searchableSemantically("image-vectors")`);
    a definition kind `external(dimensions, metric)` beside the providers would say what it is. Minor.
  - **Operations, not yet designed**: what leaves the database for a provider (document and query texts — privacy),
    address restrictions for the generic REST provider (SSRF), quotas and a kill switch per embedder, catalogs
    sharing one provider key also sharing its rate limit, query embedding served before document batches, memory
    and threads of a local model, cold start after a restore, a deterministic test provider through `ServiceLoader`,
    backward compatibility of the schema formats, mutations and gRPC, the write-only key in evitaLab, a
    fault-injection matrix, and providers' batch APIs (half price) for #409 and bulk loads, with the pending bitmap as
    the manifest.
- **The curated promo layer is uncovered and must be decided before the gate.** The existing
  solution pins documents by editor-supplied keywords and subtracts them from the main result so
  they do not appear twice. This is merchandising, not relevance — but nowhere is it said where the
  capability lives, and the answer changes the **shape of the response** (one result set, or two
  groups?) and thereby the query API, which is a breaking change once released.
- **Two small analysis filters have no counterpart in P5**: protecting an individual token from
  analysis inside a sentence (a per-attribute analyser choice is a coarser instrument, it protects
  a whole field), and splitting a token into its word and numeric parts for catalogue numbers.
- **Issue #12 (query profiles) is now a hard dependency**, not a neighbour. It has to be designed in
  depth and implemented concurrently with F1, and unification poses five questions to its design:
  runtime updates without a schema mutation, conditional application by `location`, per-item
  collision semantics, a collection default plus a reserved "no profile", and cache keys derived
  from the query *after* enrichment.
- **The constraint name must be settled before F1 ships** — `dataMatches` is recommended,
  `textMatches` a close second; renaming a shipped constraint is a breaking change in four APIs at
  once, and the `attribute` prefix stops being true the moment searchable associated data arrives,
  which is an entry condition for the CMS profile.
- **Whether a phrase is a filter or a boost** changes what P4 measures and has to be decided with
  it: an e-shop wants a boost, a CMS user searching for a specific formulation expects a filter.
- **Refusing a schema change the engine cannot perform** is the only genuinely blocking item of the
  reindexing story; the escape hatch with an expiry, the analyser fingerprint and documenting the
  way out (`replaceCatalog`) can follow in F1. P8 shipped the refusal for `SUBSTRING`, so the shape
  exists — but only for *adding* a capability to a non-empty collection. Withdrawal stays legal and
  is where the loose end is (below).
  **Reversed 2026-10-05:** the refusal is gone - see [`2026-10-05-schema-changes-never-refused-dormant-accelerator`](../2026-10-05-schema-changes-never-refused-dormant-accelerator.md).
- **Diacritics removal is not NFD.** The existing client uses a hand-written code-point table with
  special cases (`ß→ss`, `æ→ae`); we build on evitaDB's NFD normalisation. Results agree in most
  cases but not all, and migrating an existing site means a change in search results that has to be
  flagged in advance. P5 §7 has to verify the produced terms.
- **`TransactionalBucketBPlusTree` carries two optional leaf columns as runtime modes, and should carry them behind a
  seam (open question, 2026-10-06).** The impact column (`enableImpacts`, fulltext) and the value-id column
  (`installValueIdMinter`, P8 trigram) are both switches inside one general-purpose tree: the tree knows two
  index-specific concepts, and an impact-carrying tree refuses the plain `addRecord(value, pk)` family with a runtime
  assertion while every other tree refuses `addRecord(value, pk, impact)`, so the type does not tell a caller which API
  applies. Both columns are driven through every structural operation of `BPlusLeafTreeNode` - insert and remove shifts,
  split, merge, borrowing, copy-on-write, commit merge, savepoint rollback, bulk load and heap size - and the impact
  tiers follow the record tiers of `ImpactRecords` step by step. A typed subclass (`ImpactBucketBPlusTree` exposing only
  the impact API, with a factory hook so commit copies keep their type) was considered and declined: it would still have
  to override the inherited plain inserts to throw, which moves the refusal rather than removing it, and it cannot
  express the value-id column at all, because that mode changes over the life of one tree - installed when the first
  accelerator attaches, over a populated tree on load, again on the surviving tree at commit, and removed when the last
  one detaches. The fix that removes both is a parallel-leaf-column seam: an interface the leaf drives through each of
  the operations above, with value ids and impacts as two implementations and each owning index exposing its own typed
  API, so the base tree knows neither. Revisit after F1 as a dedicated change: it rewrites the most
  transaction-sensitive code of a 9,243-line class plus value-id code already in `dev`, so it needs the long-running B+
  tree suites and a JMH run of `BucketBPlusTreePayloadBenchmark`, because the seam adds virtual calls to the leaf hot
  path.
- **The phase-one scorer keeps a decode buffer per thread (2026-11-02).** Every thread that has scored holds 4 bytes
  per posting of the longest roaring list it decoded, until the thread ends: ~300 KiB typically on the CMS corpus and
  at most 4 bytes per entity of the largest collection — 3.7 MiB there, 40 MB for a collection of ten million — times
  the threads that query. On the server those are the bounded platform-thread request pool; an embedded instance
  scores on whatever threads the embedding application queries from, so there the application's thread count is the
  multiplier. Nothing caps it; if a corpus makes that total matter, decode lists above a cap into an array of the
  call's own and keep only the shorter ones per thread. The per-thread feed rests on one invariant, stated on
  `FulltextPhaseOneScorer#POSTING_FEED`: a scoring call is never re-entered on its thread (the expansions are resolved
  before the call and the merges query nothing — a change that lets the scorer call back into a query must give the
  inner call a feed of its own). If the request executor ever moves to virtual threads, the buffer is allocated per
  request again: no leak, the saving goes (it is listed with the other per-thread caches in
  [`2026-09-10-jdk21-virtual-threads-and-scoped-values`](../2026-09-10-jdk21-virtual-threads-and-scoped-values/README.md)).
  Whether the removed allocation shows in latency under concurrent queries is not measured.

### Open items — the trigram substring index

- **Split `TrigramSubstringSearch` on the seam its own class JavaDoc already describes** —
  `probe(...)` returning a small carrier or `null` for the two genuine pre-flight declines,
  `isWorthResolving(...)` carrying the gate including the provably-empty bypass, and `resolve(...)`
  producing the buckets, with the 4-argument `match` remaining their composition so consumers are
  untouched. The supplier then always returns a `Formula`, the decline-sentinel problem dissolves
  instead of being worked around, and the expensive half — 55–87 % of the path by the class's own
  measurement — moves inside the memo without dragging the gate in with it. Deliberately not folded
  into the reduced-index increment: it changes the public API of the one class the benchmark module
  links against, and that wants a compiler and a test run available.
- **Rebuild the substring functional fixture around `hierarchyWithin`.** The end-to-end reduced-index
  test cannot observe the intersection being deleted, and that is structural rather than a defect:
  `ReferenceHavingTranslator` does not consult `isTargetIndexRepresentingConstraint` — only the two
  hierarchy translators do — so a `referenceHaving` plan re-imposes the reference restriction itself
  and ANDs the answer back down to the queried partition. The intersection is the *sole* restriction
  only under a hierarchy plan. The unit suite pins that case today; the end-to-end suite cannot.
- **The scalar gate is now known to be insufficient at a million values — RUN, and the plateau is
  refuted.** This was recorded as an open question with its prediction fixed in advance: if the
  working-set reading held, `f*` would plateau near 0.09–0.10 and 8 % width would still win by
  ~1.15–1.25×; `f*` continuing down to ~0.07 would falsify it. Measured at n = 1 000 000, both arms,
  `-f 3`, both cells confirmed `accelerated=true` at exact planted widths of 80 000 and 120 000:

  | width | speedup | `f*` |
  |---|---|---|
  | 8 % | **1.49× slower** | 0.0537 |
  | 12 % | **2.05× slower** | 0.0585 |

  `f*` ≈ **0.056**, well past the falsifying threshold. Within this corpus it does not plateau — it
  keeps falling, and the crossover at a million distinct values is ~5.6 % width, wanting a factor near
  18. `REQUIRED_NARROWING_FACTOR = 12` admits up to 8.33 %, so on a corpus of this shape at
  n = 1 000 000 it admits a 5.6–8.33 % band where the accelerator is up to 1.49× slower. It is a strict
  improvement on the 4 it replaced — which admitted 5.6–25 % at that size — but it is **not correct at
  the top of that range**.

  **The reading this originally carried has since been corrected, and the correction is the more
  useful half.** It was written up as `1/f*` = **7.8 → 11.0 → 17.8** across n = 10⁴/10⁵/10⁶, "roughly
  `n^0.18`", i.e. as a scaling law in `n` from which a factor at any size could be extrapolated. The
  production run at n = 116 978 real values wants **7.6–9.2**, less narrowing than the synthetic
  100 000 cell asked for and far less than the law predicts — so the three points describe *that
  corpus across sizes*, not a transferable function of `n`. Corpus character dominates `n` over this
  range. Two consequences follow, and they replace what stood here: the shaped gate in `log n` is a
  curve through the wrong variable and its revisit condition is **withdrawn, not met**; and a larger
  scalar as a stopgap is now a worse idea than it looked, because the production corpus wants a
  *smaller* one. The
  honest fix remains the planner cost model the constant's own comment names as its replacement — with
  a better input, per the item below.
- **An existing catalog cannot adopt the substring index at all, and that is a shipping question.**
  Two deliberate refusals compose into a hard one: `EntityCollection#verifyNoFilterCapabilityAddedToNonEmptyCollection`
  refuses any filter capability added to a collection that already holds entities, and
  `InvertedIndex#enableValueIds` refuses to switch an already-populated shared value tree into
  id-carrying mode. Each is right on its own terms and each is recorded above as a decision. Together
  they mean **every production catalog in existence is locked out of the feature**, because there is no
  reindex path; the only route today is to build a fresh catalog with the capability declared up front
  and `replaceCatalog` onto it, which is undocumented. This is not a hypothetical — the production
  measurement could not be taken on the restored production catalog at all and had to rebuild one from
  its dumped attribute values, with the capability declared before the first upsert. The general
  reindexing story is listed above as the fulltext core's only genuinely blocking item; this is that
  item arriving early, for a feature that has already shipped.
  **2026-10-05:** the refusal half is gone ([`2026-10-05-schema-changes-never-refused-dormant-accelerator`](../2026-10-05-schema-changes-never-refused-dormant-accelerator.md)) - the declaration is now accepted on a populated
  collection, but the accelerator stays dormant over a tree without value ids, so adoption by an existing
  catalog still waits for #409 (or for the `replaceCatalog` route).
- **The gate needs a second input, and the cheapest candidate is already known.** The four
  `catalogNumber` zero-runs forfeit up to 4.97× at a gate input that is bit-identical to the one cell
  that genuinely loses, so no threshold placed on that input can separate them. The distinguishing
  variable is **survivorship** — how many candidates pass the exact predicate, each survivor costing a
  tree descent the scan never pays — and the four are separable for free by a proxy the gate already
  holds: a pattern whose length materially exceeds its trigram span (a one-trigram pattern eight
  characters long) is more selective than its trigrams. Even bare `pattern.length()` splits them.
  Deriving it properly is the planner's costing of the substring path, which
  `REQUIRED_NARROWING_FACTOR`'s own JavaDoc already names as the increment that replaces it.
- **Two census findings that should reach whoever writes the opt-in guidance.** `Product.codeShort` is
  a **byte-for-byte duplicate of `Product.code`**, verified over all 157 410 products with zero
  differences — two independent filter indexes carrying identical data, and flagging both would buy a
  second trigram index for nothing. And `Product.supplierCode` is declared as a filterable `String`
  but **carries no value on any entity**, which is the schema-time-undetectable case the `countryCode`
  item below already describes, arriving from the other direction: not "values too short to produce
  trigrams" but no values at all.
- **Case sensitivity is load-bearing for identifier attributes, not cosmetic.** The census found case
  is uniform per attribute and splits by collection: `Product.code`, `PickupPoint.code`,
  `PriceList.code`, `ShippingMethod.code` and `TagCategory.code` are ~100 % upper case, while
  `Category.code`, `Group.code`, `ParameterValue.code`, `Parameter.code`, `AdjustedPricePolicy.code`
  and `Brand.code` are ~95–100 % lower case. With today's case-**sensitive** normalizer, a user typing
  a product code in lower case matches **nothing** on this catalog. Issue
  [#545](https://github.com/FgForrest/evitaDB/issues/545)'s case fold is therefore a precondition for
  the "search by product code" use case the accelerator's strongest result serves, not an independent
  nicety. The trigram index inherits whatever the shared normalization contract decides, so the two
  must land in that order.
- **A withdrawn `SUBSTRING` capability leaves the value-id column behind on a populated tree.**
  `detachValueIdConsumer` now has a production caller — `GlobalEntityIndex#reconcileTrigramIndexAbsence`
  drops the consumer with the index it dropped — so the registry no longer outlives the accelerator, and
  an EMPTY tree outside a transaction gives the column back for real. A populated one does not, and that
  is a decision rather than an omission: the drop dirties no leaf page while the root's high-water
  returns to unassigned, which is exactly the pairing `AttributeIndexLoader` refuses, so the alternative
  is re-emitting every live leaf page **inside the entity write that observes the withdrawal**. The
  residue is therefore one `int` per distinct value on disk plus a mint per newly created bucket, read by
  nobody — memory, not correctness, and the JavaDoc on `detachValueIdConsumer` says exactly that. The
  drop is also skipped while a transaction is bound, because the allocator and the tree's minter are
  owner-resident: clearing them writes through to the live index, and an abort would restore the trigram
  index around a tree that had lost the ids its postings name. Attribute *removal*
  (`RemoveAttributeSchemaMutation`, which has no `evita_engine` caller) is the second route past the
  index-level reconciliation and was not traced.
- **`CacheOptions#minimalComplexityThreshold` gates twice, in two different dimensions.** It is passed
  to `CacheAnteroom` as a **cost** floor and to `CacheEden` as `minimalSpaceToPerformanceRatio`. A cost
  and a space-to-performance ratio are not the same dimension, and one configuration number is serving
  as the floor for both. Nothing in this line of work depends on resolving it; it surfaced while
  measuring why the substring formula is never admitted.
- **Substring queries are invisible to the formula cache's admission decision, and this predates the
  trigram index.** A folded substring answer is an `OrFormula` over already-computed bitmaps, so its
  declared cost is `14 × Σ(bitmap sizes)` — a function of the *result size alone*. The candidate
  resolution and per-candidate verification that produced it contribute nothing, because they ran
  during translation rather than during formula computation. **The scan path has the identical shape**
  (`getRecordsWhoseValuesContains` → `getRecordsMatchingFormula` → the same `toSortedOrFormula`), so
  this was already true before P8 and must not be read as something P8 introduced. Memoising the match
  — keyed on index identity, attribute key, normalised pattern and predicate kind — is where the
  remaining win on this path is; the seam split above is its per-query half.
- **The transient heap of the bulk rebuild is unmeasured.** It holds `4 bytes × memberships` (247 MB on
  the flagship attribute) that the incremental path never allocated at once, and that is the peak **per
  rebuild in flight**, not a whole-server peak — archived global indexes rebuild on pool threads
  concurrently across collections, so a heap sized from the single-index figure under-provisions.
- **The duplicate-load fix has no regression test.** Returning the already-read global index instead of
  reading it a second time is observationally identical; only the cost would come back, silently. A
  test would need a counting spy on the collection persistence service, which was judged
  disproportionate — but it means a future refactor can undo the win with nothing going red.
- **Distinct values per reduced index were never counted.** The design ruling deliberately made this
  informative rather than blocking, because the summed gate self-regulates — but it is still the "how
  often does this actually fire" number, and no such statistic exists in the repository. The Stage-0
  census tooling already walks every index; one bucket-count column would answer it.
- **An attribute whose values are all shorter than three code points builds an empty trigram index.**
  The census found a real one (`countryCode`: zero trigram keys over 45 K occurrences). Every query then
  falls back to the scan, correctly but having paid for an index that can never match — and nothing
  warns, because it cannot be detected at schema time, when there is no data yet. The natural home for a
  diagnostic is the capability-usage surface.
- **A second replication layer sits next to the one this work addressed, and is not P8's.** The
  replication census found that in reduced indexes **87–88 % of sort-family heap is owner-mode private
  value trees** — very nearly a full second copy of the values beside the filter trees (12.2 of 14.0 MB
  on one catalog, 25.8 of 29.3 MB on another). A deduplication that hoists only the filter side would
  leave roughly 38 % of the replicated value bytes untouched. Recorded here because the measurement was
  taken by this line of work and would otherwise be lost; it belongs to the value-duplication line the
  brief's §34 opens, not to the substring index.

### Open items — typo tolerance

The term-dictionary path is implemented; its historical analysis and algorithm remain in
[`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md) and
[the algorithm specification](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md).
*Verification → F1b* records the later decisions and the e-commerce and CMS measurements. The Damerau metric for
fuzzy `contains` is decided. What is still open:

- **The typo-lane weights still need calibration.** Click data now exists for three tenants, and a first
  bias-corrected comparison is in internal working notes. It does not yet replace raw typo counts `(0, 1, 2)`;
  judged results or click evidence must decide how much each edit should demote a result (algorithm document §10).
- **On the CMS corpus the cap is what bites on unfinished words.** At cap 100, real top-20 overlap is about
  98.5 %, while mistyped fragments keep only 87.95 % of intended-word recall in the replay. Replay overstates
  the loss, but the engine comparison still shows a larger cut than on e-commerce. The production postings budget
  touches only a few percent of fragment queries and costs none of their intended-word recall; raising that
  budget would not address the cap's loss.
- **Time an unfinished word's dictionary walk at cap 100 on the large CMS vocabulary, on the owner's go.**
  The uncapped indicative tail and the capped top-20 run's wall time do not establish its latency. The budget bounds
  postings, not the walk, so that measurement remains necessary before claiming the unfinished-word cost is bounded.
- **Opt-outs beyond the digit rule** — per attribute, per word list — are a question of the developer-facing
  API; the algorithm's only hook is 0 edits (algorithm document §9).
- **Fuzzy `contains` owes the real corpus.** The alphabet size drives the enumeration's lookup count
  (`L · |Σ|`, 38 code points on the fixture); the dense per-value counter beat the asymptotically better
  prefix filter by 1–2.5× at 10⁵–2.5·10⁵ values and may not at production scale; the dense counter
  assumes value ids are dense `1..N`, which the shared value tree's minter and its deletions have to be
  checked against; and `TrigramIndex` exposes no range scan today, which is what would prune the
  substitution alphabet to the letters the corpus actually continues with.
- **Fuzzy `contains` semantics are product questions, not engineering ones.** Today's predicate is
  case-sensitive, and under NFD a missing diacritic costs one edit when it sits inside the matched region
  and none at its end (worked example H). Both decide whether the feature is useful for Czech input at
  all, and a user has to be told that short fragments get no tolerance — every product engine says the
  same thing for a different reason.
- **The superset assertion is mandatory in any implementation's tests**, under the metric actually used
  and with all four edit kinds: the first two versions of the benchmark produced fast, wrong answers, and
  the failure is silent — missing results, no exception.

## Related work

- [`2026-08-31-trigram-query-path-optimization`](../2026-08-31-trigram-query-path-optimization.md) — the
  optimization campaign over the query path this record's P8 section describes, and the record that carries
  the gate's current constant and the measurements behind it.
- [`2026-08-31-front-coded-column-stores-wtf8`](../2026-08-31-front-coded-column-stores-wtf8.md) — a
  pre-existing round-trip defect in the shared value tree's key column, found while reviewing P8's use of it
  and fixed rather than worked around; it is why an unpaired surrogate can now be indexed at all.
- [`2026-07-07-roaring-bitmap-vendoring`](../2026-07-07-roaring-bitmap-vendoring.md) — the vendored
  RoaringBitmap fork is both the substrate the postings are built on and the calibration for what
  maintaining an in-house structure costs.
- [`2026-07-10-more-optimized-data-structures`](../2026-07-10-more-optimized-data-structures/) — the
  paged storage-part decomposition the fulltext structures inherit; it is why the format permits
  later partial loading without a format change.
- [`2026-08-01-bplustree-cursor-free-insert-path`](../2026-08-01-bplustree-cursor-free-insert-path.md)
  — the term dictionary is built on this B+ tree, so its insert-path invariants are ours too.
- [`2026-07-27-write-path-performance-tuning`](../2026-07-27-write-path-performance-tuning/) — its
  finding that a commit re-shells every reduced index (~179 K on the catalog it measured) is why the
  trigram index's value-id allocator is scoped per shared value tree rather than being one
  catalog-global hot point.
- [`2026-10-27-string-attribute-normalization`](../2026-10-27-string-attribute-normalization.md) — starts
  the `AnalysisStep` vocabulary (`AnalysisStep`, `AnalysisSteps`, ServiceLoader `NormalizingAnalysisStepFactory`)
  that the analyzer configuration is to reuse.

- The [warm-up publication refusal record][warm-up] owns durable state, close settlement and recovery after
  analyzer or normalization validation fails.
- The [telemetry child-constraints record][telemetry-children] owns the public request shape and its release
  compatibility. PRs #2136 and #2157 established the container and GraphQL support used by #1833.
- The [dormant accelerator decision][dormant-accelerator] applies when changed search settings would require
  a rebuild of existing data.
- The [formula cache redesign][formula-cache] owns declared value identity and query-local key propagation,
  which keep the fulltext formula and its ancestors out of the shared result cache.
- The [schema capability usage record][capability-usage] owns the registry, its counting units and its
  since-load contract. Fulltext adds the `SEARCHABLE` capability and the `ASSOCIATED_DATA` element kind to it.

[formula-cache]: ../2026-11-14-formula-cache-redesign.md
[warm-up]: ../2026-09-08-warm-up-invalid-schema-refuses-to-publish.md
[capability-usage]: ../2026-08-19-per-schema-capability-usage-statistics.md
[telemetry-children]: ../2026-12-01-query-telemetry-parts-as-child-constraints.md
[dormant-accelerator]: ../2026-10-05-schema-changes-never-refused-dormant-accelerator.md

## Timeline

- **2026-08-12** — research v1 completed against the source of Meilisearch, Typesense, Vespa, Lucene
  and Solr; the query and schema designs drafted
- **2026-08-13** — Elasticsearch and OpenSearch checkouts added and the load-bearing claims
  re-verified against them; the two analyses of the existing Edee solution produced
- **2026-08-14** — sponsor review: five binding principles, unification of rank profiles with query
  profiles (#12), the suggest shape and adaptive relaxation decided
- **2026-08-24** — the research translated into English and consolidated into this record; the
  decision awaits approval of phase A
- **2026-08-24** — the trigram substring-index brief, originating from a separate discussion, verified
  against primary sources and against the codebase, and adopted as
  `prototypes/p8-trigram-substring-index.md`
- **2026-08-25** — the P8 spike measured on real corpora (a production CMS catalog, the public demo
  dataset): the performance
  gate passed on all criteria, the dictionary/positions/posting-representation/early-exit forks
  closed and the brief's falsified claims corrected — recorded as
  `prototypes/p8-trigram-substring-index.md` §35
- **2026-08-25** — P8 implementation opens on issue #1454, a sub-issue of #258: the `SUBSTRING` filter
  capability and its refusal on a non-empty collection, then the value-id column on the shared value
  tree
- **2026-08-26** — `TrigramIndex` lands as a component of `GlobalEntityIndex`; the posting store is
  migrated from a flat table onto `TransactionalLongBPlusTree` the same day
- **2026-08-27** — the persistence granularity spike measures the write amplification, the ruling
  reverses to "no persisted format" and P8 ships the bulk rebuild plus the duplicate-global-load fix
  instead
- **2026-08-29** — `attributeContains` / `attributeEndsWith` are wired to the accelerator; the
  end-to-end benchmark suite is written and the reduced-index Shape P lands
- **2026-08-30** — the width bisect pins the crossover, `REQUIRED_NARROWING_FACTOR` is retuned
  4 → 12 (and renamed from `CANDIDATE_SELECTIVITY_DIVISOR`), and the eager/lazy fork is settled with
  its original reason retired; P8 complete on branch `1454-trigram-substring-index`
- **2026-08-30** — the accelerator is measured on a real production e-commerce catalog over 159 real
  patterns: zero regressions, the `n`-scaling reading of the synthetic ladder falsified, the gate's
  *input* indicted rather than its threshold, and the `unique`-not-`filterable` refusal and the
  no-migration lock-out surfaced as the two open questions that matter for shipping
- **2026-09-02** — P8 merged (PR #1483, issue #1454 closed); the P1 plan revised in place against what
  P8 shipped and what P5 (PR #1453, unmerged) measured — the analyzer contract, the M7 query-side
  fan-out and its per-token counting rule, the derived-versus-persisted question restated as a build-time
  measurement, the CMS dataset's availability — before P1's implementation starts
- **2026-09-07** — the P6 plan revised in place against the jVector checkout (`4.0.0-rc.9` + 12,
  every web-only claim replaced by a source anchor), an assessment of hnsw-sb (set aside: no filtered
  ANN, no quantization, string ids, no licence) and an external note on filtered and quantized ANN; the
  mini-gate reframed from "jVector or in-house HNSW" to a planner-over-strategies subsystem with Lucene's
  vector packages added as a library candidate, and the verified negatives recorded — no cancellation,
  no ACORN-style widening and no scalar or RaBitQ-style code in jVector, no deletes in Lucene
- **2026-08-27 → 2026-09-04** — the accent-vs-stemming prior-art survey and its measurement campaign
  for Czech (mechanism matrix A0–A22, verdict: the asymmetric M7), then the same survey and
  per-language measurements for Slovak, Polish and Romanian — recorded as
  `prototypes/p5-prior-art-accent-vs-stemming.md`,
  `prototypes/p5-approach-measurements-accent-vs-stemming.md` and
  `prototypes/p5-prior-art-sk-pl-ro.md`
- **2026-09-07** — the M7 hypothesis sets of all four languages verified against their whole
  Hunspell lexicons (980,763 headwords, zero uncovered; every fixture-validated fork set proved
  incomplete on first sweep — SK/PL/RO record §9.8); the flat-union query chain's runtime cost
  JMH-measured (§9.9) and the Czech **branching stemmer** built, proven set-equivalent over the
  lexicon and measured within 2× of the production chain (§9.10)
- **2026-09-15** — branching stemmers for Slovak, Polish and Romanian built — each language needed
  its own walk design — proven set-equivalent to their flat unions over their whole lexicons and
  JMH-measured at 0.23–1.84 µs per 3-token query (SK/PL/RO record §9.11)
- **2026-09-24** — the typo-tolerance analysis opens on branch `258-fulltext-support-typo-tolerance`:
  requirements, pipeline map and parameter inventory mapped onto this record's prior decisions
- **2026-09-25** — the analysis split into the engine survey, the term-dictionary question and the
  `attributeContains` question; the proof of concept committed — `LevenshteinAutomata` from `lucene-core`
  proven index-free, Lucene's `AutomatonTermsEnum` walk ported over `TransactionalBucketBPlusTree<String>`
  through its public cursor API, equivalence with a linear scan and per-hit distances checked over the
  folded `cs_CZ.dic` vocabulary (241 494 keys), under 2 % of the keys read per query word
- **2026-09-30** — JMH numbers for the walk (12–28 µs per query word at one edit with a frozen first
  letter, 140–630 µs at two, against 1.1–2.3 ms for the scan); the intra-leaf seek measured for reach
  (71–98 %) and found gainless as a side read-ahead, hence deferred; the first fuzzy-`contains`
  measurement falsifies the written cost argument — a hard cut-off by pattern length, not a gradual
  collapse, and above it 40–150× under the scan
- **2026-10-02** — the fuzzy-`contains` benchmark corrected (both metrics, all four edit kinds, superset
  property asserted before timing — held in every row); **Damerau decided** as the metric; swap expansion
  and full one-edit enumeration measured against the single threshold and found to dominate it; the
  four working documents migrated into this record as `prototypes/typo-tolerance-*.md`
- **2026-10-07** — the typo-tolerance analysis merged into the integration branch (PR #1647): the proof of concept
  over the B+ tree, its JMH benchmarks and the measured examples, all test-scope
- **2026-09-17** — `dev` merged into the branch and the plans re-verified against the **JDK 21 baseline**
  that landed with it (#1518): the version half of P6's entry condition is satisfied and the
  module-wiring half is not, so P6 §3 is rewritten around that split and its measurement trap restated
  as *surviving* the bump; P5's Lucene 10.x rejection is re-opened, half of it having expired with the
  baseline; the driver's new release-17 floor is recorded as a hard placement constraint for both plans;
  and the mmap table in `bitmap-memory-optimizations.md` is re-headed with the finding that no cell moved
- **2026-09-17** — **P1 measured end to end** (K1–K7) on two production corpora, a CMS catalogue of
  972,611 articles and an e-commerce catalogue of 157,410 products in two locales: the RAM criterion
  passes at 0.85 GB against a 2.43–3.89 GB budget and the build needs 1.8 GB, so P1 ships one builder;
  the latency criterion passes only once §5.3's linear merge becomes a galloping one (25 → 32 of 36
  cells, up to 45.1×), and the budget resolves into a three-term expression whose matched-document and
  per-candidate coefficients held across a fifty-fold corpus-size difference; the quality comparison
  ran without a catalogue boot once the baseline predicate was read properly, and returned a two-way
  result in which neither path absorbs the other — with the CMS profile's decisive finding being that
  `attributeContains` cannot address associated data at all, where 11.8× more literal matches live.
  Recorded in [`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md)
- **2026-09-24** — **P5 merged** (PR #1453): the cs/sk/pl/ro analyzer pairs graduate to production code
  after its review follow-ups, among them Romanian comma-below normalization, the Polish stop list shipped as a
  resource with `lucene-analysis-stempel` dropped, a registry-closing race, `HTMLStripCharFilter` pinned by
  `HtmlMarkupStrippingAnalysisTest` with the opt-in switch designed in `prototypes/p5-analyzers.md` §13,
  and a skill for adding a language
- **2026-10-01** — P1's structures became production code under `io.evitadb.index.fulltext`, called only from
  tests: the front-coded term dictionary, the per-block dense/sparse length tables, the phase-1 scorer with the
  adaptive galloping merge, and the impact column inside the dictionary's leaves after the probe that decided it;
  then the transactional contract for all of them. The RAM figure re-taken on these structures: 0.70 GB
- **2026-10-02** — the fulltext formula and its score accessor (delegated by the prefetch wrappers), the persisted
  form (paged dictionary with impacts, length-block pages, the `FULLTEXT_INDEX` storage-part group, the manifest key
  set), the attachment to the global entity index and its heap accounting; overnight, the A/B showing the impact
  column costs the tree's other users nothing measurable
- **2026-10-05** — during the S8b schema design review the P8 refusal of an accelerator on a non-empty
  collection was replaced by dormancy, under the rule that no schema change is refused for stored data
  ([`2026-10-05-schema-changes-never-refused-dormant-accelerator`](../2026-10-05-schema-changes-never-refused-dormant-accelerator.md))
- **2026-10-05** — the `searchable()` schema API landed in the Java API: contract, data objects, builder,
  `SetAttributeSchemaSearchableMutation`, Kryo and WAL serialization and validation; external-API mirrors deferred
  to F1
- **2026-10-05** — fulltext fields got their identity: `FulltextFieldKey` (kind, reference, name) replaces the bare
  field name, and a retired field stays in the persisted registry under its id
- **2026-10-05** — the catalog owns the analyzer registry: one per catalog, carried through going live, commits and
  renames, closed when the catalog terminates, and handed to every entity index it loads, so a catalog load reads a
  persisted fulltext index back with the analyzer it names
- **2026-10-05** — the write path: entity, global and reference attributes declared `searchable()` are indexed into
  the global index's fulltext index of their locale on every entity mutation, scope changes move them, and a write to
  a withdrawn attribute retires its field - the end of P1's S8b
- **2026-10-06** — typo tolerance measured over 4.8 million generated Czech word forms: the stem length reads
  the thresholds at half the noise of the typed length, 8.3 % of typos after the first letter are out of reach on
  a stem-only dictionary, the open-ended walk finds mistyped unfinished words at 93–95 %, and fourteen behaviour
  examples pass (`prototypes/typo-tolerance-fulltext-dictionary.md` §10.1–§10.5)
- **2026-10-07** — a catalog-wide term dictionary declined: its only saving is the term strings, an estimated ~2 % of
  the index, against the per-field prefix walk, per-collection write isolation and collection-drop lifecycle (see
  *Rejected outright*)
- **2026-10-07** — **P1 merged into the integration branch** (PR #1704, still `Ref #258`): S1–S8 and the review
  round that followed — `searchable` and `acceleratedFor` on `@Attribute`, an existing index keeping its own
  analyzer when the locale's changes (`TOBEDONE JNO #409`), long-running generational proofs for the index, and a
  guard refusing to carry an unflushed fulltext index into a transaction's merged copy
- **2026-10-09** — `textMatches` and relevance enter the planner and scorer, with searchable associated data.
- **2026-10-15** — the submitted search and the as-you-type query separated, with rules per type and pattern 1
  for their consistency; precomputed short-prefix postings measured (same document, §11, §12)
- **2026-10-16** — the threshold measurement repeated for Slovak, Polish and Romanian (§10.6)
- **2026-10-20** — every measurement repeated on the CMS corpus of 972,611 articles (§10.7); Damerau, the
  frozen first letter, surface forms for display and the cap of 50 per leg decided
- **2026-10-21** — thresholds 4 / 8 on the stem and lane lengths, the surface-form lane, no prefix leg below
  four letters and the open-ended walk from five / four letters decided; the intra-leaf seek measured on the
  production tree shape as worth building (§5.4.1); the decided algorithm extracted into
  `prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`
- **2026-10-21** — fuzzy `attributeContains` measured on the titles of the same CMS corpus and decided: swap
  expansion at both edit levels, one edit from 6 code points and two from 12, no gate of its own, no diacritics
  handling, no fuzzy `attributeEndsWith` (`prototypes/typo-tolerance-fuzzy-contains.md` §6.5, §7); the decided
  algorithm extracted into `prototypes/typo-tolerance-fuzzy-contains-algorithm.md`
- **2026-10-21** — that guard removed. It existed because building an entity index captured its baseline by
  collecting every component into a discarded sink, which consumed a dirty fulltext index's changes. The same hazard
  damaged load-time repairs of the filter tree, and the fix that reached the integration branch with the `dev` merge
  makes the capture only announce keys (`IndexComponent#announceKeys`, see
  [`2026-09-04-millisecond-temporal-precision`](../2026-09-04-millisecond-temporal-precision.md)). An unflushed
  fulltext index now keeps its changes until the next flush; the guard only refused a state that is now safe. The
  fulltext component announces an index once it has dictionary pages on disk, so a baseline captured before an
  index's first flush leaves that flush to list it in the manifest
- **2026-11-01** — on the F1 query-side branch, the phase-one scorer's batched in-place read of a posting list
  replaced by a whole-list decode, after the batched read measured 5–7 % slower on posting-dense ranked queries of the
  CMS corpus and faster on none
- **2026-11-02** — that decode moved into a buffer each thread keeps across scoring calls, which removes the copy's
  allocation (18–50 % of a ranked query's) at no resolvable cost in time; `PersistentRoaringBitmap#decodeInto` added
  to the vendored roaring (*Verification → F1: the phase-one posting feed*)
- **2026-11-02** — semantic search (F2) designed with the sponsor in one session, against the prior art of six
  engines and *AI-Powered Search*: two embedding modes, the embedder and its write-only encrypted key in the
  catalog schema, asynchronous document embedding with conflict-free write-back through the WAL, the threshold filter
  calibrated per query, `textMatches` / `textMatchesSemantically` / `vectorMatches`, `relevanceText()` / `relevanceSemantic()`
  merged by a `fusion` container (RRF, optional `rankConstant`, 60 by default), schema defaults with query overrides, one field-weight rule for both legs; and, for F1, `textMatches` inside `referenceHaving` per reference.
  P6 gained step 7a (ranking and calibration, offline) and a calibration benchmark in step 3
- **2026-11-02** — the semantic design cross-validated by two independent read-only reviews (Fable 5.1 and
  gpt-6-astra); the sponsor accepted 13 corrections and decided 8 forks, folded into the rows above: the fingerprint
  of the whole input pipeline, a conditional system mutation for the write-back, the key durable before the WAL
  append and encrypted at ingress, cache identity, the robust entity-level calibration, approximate membership
  frozen per query, unknown-means-matching under negation and the outage rule, the worker lifecycle around
  `WARM_UP`, the aggregation order, `relevanceSemantic()` over several `textMatches`, `VectorEmbedding` as a
  supported type with a base64 literal, no semantic reference attributes in F2; weights on individual `textMatches`
  recorded as a later advancement and weights on filter constraints rejected. The raw-vector storage conflict was
  analysed with a third review (gpt-6-astra) and handed to the P6 owner
- **2026-11-03** — on the query-side branch, per-field analyzer chains compiled and fingerprinted, then used by
  indexing and shared query splitting; query words kept aligned with the fields' own analysis
- **2026-11-04** — F1b engine walker, stem prefix/typo expansion, surface-form lane and bucket cursor seek built;
  `textMatches` keeps submitted-search rules, with the as-you-type mode reserved for P3's suggester
- **2026-11-05** — the walker switches to the intra-leaf seek; TYPO / EXACTNESS ranking and split-word coverage,
  server-wide query-side configuration and surface-lane expansion land. Lane write cost measured as a 2.5 %
  throughput drop on the production WAL slice; e-commerce census and real-phrase round complete
- **2026-11-06** — after the night comparison, the owner chooses C, cap 100 and the two-edit threshold of 8,
  rejects B for its extra time, and chooses a predicted-time postings budget with a fixed floor and global stop;
  exacts survive, an unfinished stop word with no surviving completion leaves the query. Implemented in
  `f32d0b0b84`, followed by the test follow-up `abc35da8ac` (*Verification → F1b*)
- **2026-11-09** — CMS census and real top-20 cap comparison complete: the cap cuts unfinished-word quality more
  than the production postings budget does; timed cap-100 dictionary-walk cost remains open. The test-support typo
  harness is retired in the pre-PR cleanup after engine tests replace it; the historical prototype documents keep
  their measurements and point to `abc35da8ac` for recovery
- **2026-11-10** — `textMatches` inside `referenceHaving` lands on the query-side branch: the reference-row dictionary
  (`07a7f61d03`) and its query side, with membership, ranking, negation and the partition paths cross-checked by an
  adversarial review and three mutations of the new tests

- **2026-11-10 to 2026-11-14** — query-time composition and the product-family click replay that
  retained the 0.3 cross-place bonus.
- **2026-11-16 to 2026-11-19** — select by place, validate scoped per-ordering decimal weights, mirror the public
  APIs, and check analyzer behaviour during schema validation.
- **2026-12-01** — #2136 merged. Telemetry uses child constraints before the 2026.3 release.
- **2026-12-03 to 2026-12-05** — shared text match evaluation, JFR classification, query and ranking
  records, stage-by-stage analyzer trace, type-name reservations and late warm-up publication refusal.
- **2026-12-10 to 2026-12-13** — diagnostics folded into #1833. Ranking and explained entities reached every
  query API. Go-live and close preserve the original refusal through deactivation.
- **2026-12-16 to 2026-12-17** — reconciled the release merge at `21d7b62ed4`. Preserved recoverable preflight,
  opaque formula identity and eligible sibling caching. The December integration passes on 2, 3 and 10 Dec
  brought in telemetry and migration contracts. The 16 Dec release merge brought in the new cache contract.
- **2026-12-17** — rejected a fulltext result cache and moved executable user documentation to #2351.
- **2026-12-17** — counted searchable places in the schema capability usage statistics at `9fc9ad3ae9`, with
  rows withheld from 2026.3 gRPC clients. The two counting defects that review found on `dev` were filed as
  #2358 and #2359 for 2027.1.

## Supporting material

- [Follow-up experiments](fulltext-follow-up.md) report longer JMH comparisons of write costs, term selection,
  reference scoring and front-coded string updates, with the individual measurements for review.
- [Surface form measurements](surface-form-measurements.md) compares two changes to index writes and records
  the cost of ranking unfinished queries and following references.
- [Query-side measurements](query-side-measurements.md) preserves the anonymized click replays and timed
  comparisons on production-derived corpora, including the conditions needed to interpret their numbers.
- [`management-summary.md`](management-summary.md) — the decision basis written for management: what
  is being asked for, the investment, the risks and their cover. Read this first if you want the
  argument without the source-code anchors.
- [`research.md`](research.md) — the consolidated technical research (v2). Authoritative for the
  *architecture*: what gets computed, in what phases, and what the boundary between the engine, the
  client and Sage is. Every load-bearing claim carries a `file:line` anchor into a checkout.
- [`prototypes/p1-index-core.md`](prototypes/p1-index-core.md) — the index core prototype: the
  dictionary, the postings, the impact sidecar and the scorer, with the memory and latency criteria
  the gate is measured against.
- [`prototypes/p1-index-core-measurements.md`](prototypes/p1-index-core-measurements.md) — the
  empirical half of P1, run 2026-09-17 on two production corpora. Carries the three gate verdicts and
  the numbers behind them, the two-corpus cost model that replaces the single expansion knee, the
  measured infix regression and its lookalike, the three optimizations handed to P2, and a
  method section stating what would invalidate each figure. Read it before implementing from
  `p1-index-core.md`: three of that document's recommendations are superseded by measurement.
- [`prototypes/p2-transactional-maintenance.md`](prototypes/p2-transactional-maintenance.md) — how the
  index is maintained on the write path inside a transaction, and the batch-maintenance fallback if
  the throughput criterion is missed.
- [`prototypes/p3-suggester.md`](prototypes/p3-suggester.md) — the suggester as a query over the term
  dictionary, and why a completion that yields no results in the user's context must never be
  offered.
- [`prototypes/p4-proximity-rerank.md`](prototypes/p4-proximity-rerank.md) — how multi-word queries
  are handled without indexed positions, by re-ranking the top-K.
- [`prototypes/p5-analyzers.md`](prototypes/p5-analyzers.md) — the analyser registry, the Czech chain,
  and the coexistence of the analysis chain with today's NFD normalisation. Its §13 (2026-09-24) records
  what the missing character filter costs on a production HTML corpus (−79 % distinct terms, −49 % heap
  with `HTMLStripCharFilter`), the behaviour `HtmlMarkupStrippingAnalysisTest` pins, and the design space
  of the opt-in switch (P5-7) — including why it must never be the default.
- [`prototypes/p5-prior-art-accent-vs-stemming.md`](prototypes/p5-prior-art-accent-vs-stemming.md) —
  the 2026-08-27 prior-art survey behind P5 §12: how seven engines (plus the in-house EdeeCMS
  analyzers) reconcile diacritics folding with stemming, with `path:line` evidence; establishes that
  the co-designed folded-space stemmer is the only known fix and that the second-lane-per-term
  question must be settled before the term dictionary layout freezes.
- [`prototypes/p5-approach-measurements-accent-vs-stemming.md`](prototypes/p5-approach-measurements-accent-vs-stemming.md)
  — the empirical half of the survey: all six proposed mechanisms built and measured over one Czech
  vocabulary on five metrics. Settles that the folded-space stemmer reaches 296/298 on the real
  bare-typed cross-form query at one term per token, that the second-lane mechanism buys 3 pairs of
  72 for a 1.95x term inflation and therefore has **no** claim on the term dictionary layout, and
  that the remaining open questions are whether we own a Czech stemmer and whether the `ů→o` rule is
  worth its false merges. Its run ledger later converged on **mechanism M7** — the index side keeps
  today's chain (accented stem, then fold) unchanged, the query side emits every stem the folded
  ambiguities allow as OR'd terms at one position — with the hypothesis set verified against the
  whole cs_CZ Hunspell lexicon and implemented twice: a flat union of all 1,025 switch
  configurations serving as the executable specification, and a **branching stemmer** computing the
  identical set in one walk (~0.32 µs and 352 B per 3-token query, within 2× of the production
  chain, against the flat union's ~90 µs and 149 KB), the two pinned to each other by a
  lexicon-scale equivalence test.
- [`prototypes/p5-prior-art-sk-pl-ro.md`](prototypes/p5-prior-art-sk-pl-ro.md) — the same two
  questions answered for Slovak, Polish and Romanian: what the surveyed engines ship per language,
  and what it took to bring each to the Czech M7 quality bar (a folded Slovak stemmer pair, a folded
  port of the Snowball Polish and Romanian stemmers, per-language fixtures and matrices). Its §9.8
  verifies all four languages' M7 hypothesis sets against their whole Hunspell lexicons — 980,763
  headwords, zero uncovered after per-language correction rounds that each falsified fixture-scale
  results. Its §9.9–§9.11 carry the runtime story: the flat configuration unions are priced by
  *stemmer complexity × configuration count* (Romanian's 513-configuration union costs 234 µs and
  897 KB retained per analyzer), while the four branching walks — each demanding its own structural
  analysis, from Czech's tail-triple trick to Romanian's staged worklist with constraint cells —
  deliver the same, equivalence-tested term sets at 0.23–1.84 µs per query with ~500 B retained.
- [`prototypes/p5-word-number-split-comparison.md`](prototypes/p5-word-number-split-comparison.md) —
  the old client's word/number splitter (`UHD7800` found by `7800`) ported and measured against Lucene's
  `WordDelimiterGraphFilter` in two placements. Settles that the step must sit between the tokenizer and
  the stemmer — appended after the chain, as the old client did, the word half never meets its stemmed
  query — which in turn means the built-in chains have to be composed from components before the step
  can be switched on.
- [`prototypes/p6-vector-spike.md`](prototypes/p6-vector-spike.md) — the vector branch as a separate
  decision with its own mini-gate. Revised 2026-09-07 against the jVector and hnsw-sb checkouts: the
  gate now asks for the shape of a retrieval subsystem — a planner over four filtered-search strategies,
  a codec slot separate from the graph, exact reranking — and which graph stands behind its seam;
  the candidates are jVector, Lucene's vector packages as a library, and in-house; hnsw-sb is assessed
  and set aside. Its §4.0 lists what the checkout corrected in the earlier web-only reading, and its §12
  holds open questions OP6-1 to OP6-18.
- [`prototypes/p7-rank-profiles-and-boost-channel.md`](prototypes/p7-rank-profiles-and-boost-channel.md)
  — rank profiles, the boost channel, feature export, and the curated layer's placement.
- [`prototypes/query-design.md`](prototypes/query-design.md) — the shape of the query language and
  the planning seam: which constraints appear, where the score flows between phases, and the four
  places that can be got wrong. The eighteen open questions Q1–Q18 live at its end.
- [`prototypes/schema-design.md`](prototypes/schema-design.md) — what the schema has to know about
  fulltext, the three API shapes with a recommendation, and the reindexing problem in full. Its
  thirteen open questions S1–S13 live at its end.
- [`prototypes/bitmap-memory-optimizations.md`](prototypes/bitmap-memory-optimizations.md) — the
  memory analysis of the bitmap structures underlying the RAM estimate.
- [`prototypes/p8-trigram-substring-index.md`](prototypes/p8-trigram-substring-index.md) — a related
  spike adopted from a separate discussion: accelerating literal `attributeContains` /
  `attributeEndsWith` with a `trigram → distinct-value-id` index. It shares the substrate, the memory
  risks, the measurement harness and the valueId open question with P1/P2 and the bitmap memory
  analysis; its §32 corrects its assumptions against the code, its §33 maps the convergence, its §19
  ties issue [#545](https://github.com/FgForrest/evitaDB/issues/545) (case-insensitive attributes) to
  the shared normalization contract, and its §34 records why the valueId is also the key to the
  reduced-index value duplication. Its §35 holds the 2026-08-25 spike measurements: the gate verdict,
  the closed forks, and the corrections to the brief's own claims. **It is now a historical document**:
  the design it proposes shipped, and its status header records what the implementation confirmed, what
  it reversed, and which of its open items are closed. Read that header before treating anything in
  §5–§17 — or in §35 — as current.
- [`prototypes/semantic-search-prior-art.md`](prototypes/semantic-search-prior-art.md) — how six engines take
  embeddings in (definition, keys, timing, failures, re-embedding, chunking, hybrid), the stated reasons behind
  synchronous embedding and its reported costs, how they combine scores across fields and legs, and what the
  reference code of *AI-Powered Search* does; the evidence behind the 2026-11-02 semantic-search rows.
- [`prototypes/typo-tolerance-prior-art.md`](prototypes/typo-tolerance-prior-art.md) — what typo tolerance
  is and how seven engines do it, read from their source: the three algorithm families (automaton over a
  sorted dictionary, DP walk over a trie, n-gram candidates then verify), the four knobs every engine
  exposes and their defaults side by side, and the observation that decides who the precedents are — the
  Lucene family and Vespa are libraries that ship no opinion, Meilisearch and Typesense are products with
  tuned thresholds, opt-outs and a place in the ranking cascade. Decides nothing; the shared ground of
  the next two.
- [`prototypes/typo-tolerance-fulltext-dictionary.md`](prototypes/typo-tolerance-fulltext-dictionary.md)
  — typo tolerance in the fulltext term dictionary, as an **interim result**: which Lucene modules provide
  what and why none of it plugs into `BuiltInAnalyzers` (it is a matching-time term expansion, not an
  analyzer step); the proof of concept — `LevenshteinAutomata` without an index, Lucene's guided walk
  ported over the B+ tree, equivalence-tested over a quarter-million-word vocabulary — and its JMH numbers
  (12–630 µs per query word, inside the P3 budget before any optimisation); the intra-leaf seek measured
  for reach and, on the real corpus, as worth building (§5.4.1); the question the engines never faced
  (thresholds on a stemmed dictionary) measured on generated forms, in four languages and on a real corpus of
  972,611 articles; the prefix rules, the two query types and their consistency, precomputed short prefixes;
  and, folded from the first analysis, the requirements U1–U9 / O1–O6 with their status, the pipeline map I1–Q8
  and the parameter inventory. The source of every decision and number in the next document.
- [`prototypes/typo-tolerance-fulltext-dictionary-algorithm.md`](prototypes/typo-tolerance-fulltext-dictionary-algorithm.md)
  — the **implementation specification** of typo tolerance in the term dictionary: only the decided algorithm
  (automaton, walks, thresholds, the surface-form lane, expansion and cap, the last word, rules per query type,
  matching bands, configuration, required tests), each rule linked to the section of the analysis that justifies
  it. Read this to build it, the analysis to know why.
- [`prototypes/typo-tolerance-fuzzy-contains.md`](prototypes/typo-tolerance-fuzzy-contains.md) — whether
  the trigram index can serve a typo-tolerant `attributeContains`, written in layers: the analysis as first
  made (whose cost argument was wrong), the measurement that corrected it (a hard cut-off by pattern
  length, 40–150× under the scan above it), the rule that follows (`d_max = (u − 1) / c` over *distinct*
  trigrams, hence 6 / 9 under Levenshtein and 7 / 11 under Damerau for a single threshold), the **Damerau
  decision** and the two ways to implement it, the enumeration mechanism that removes the one-edit cut-off
  altogether (L ≥ 4, ~1 ms per pattern, candidates ≈ true matches), its measurement on a production corpus
  (not adopted: the decided shape is swap expansion at both edit levels, from 6 / 12), a worked example over
  five values, and the decided shape.
- [`prototypes/typo-tolerance-fuzzy-contains-algorithm.md`](prototypes/typo-tolerance-fuzzy-contains-algorithm.md)
  — the **implementation specification** of a typo-tolerant `attributeContains`: only the decided algorithm
  (normalization and length, the 6 / 12 limits, swap expansion at both edit levels, verification, the cascade,
  declines, configuration, required tests), each rule linked to the section of the analysis that justifies it.
  Read this to build it, the analysis to know why.
- The two analyses of today's plain-Lucene solution — the Edee CMS fulltext client and its
  e-commerce layer — are **internal and not published in this repository**. They were the yardstick:
  what today's client can do, capability by capability, so that "no step back" is a checkable claim
  rather than an assurance; and, for the e-commerce layer, the five findings that changed the design
  (the flat blob, Lucene as a mere producer of identifiers, filters outside the engine, substring
  expansion, and the 1000-hit window).
- [`lucene/lucene-primer.md`](lucene/lucene-primer.md) and
  [`lucene/lucene-under-the-hood.md`](lucene/lucene-under-the-hood.md) — what Lucene actually is and
  how its structures work, for a reader who has to judge the decision without having used it.
- [`lucene/engine-comparison.md`](lucene/engine-comparison.md) — the six engines against Lucene:
  which of them is built on it, how each orders results, and where each keeps its configuration.
- [`lucene/evitadb-the-seventh-engine.md`](lucene/evitadb-the-seventh-engine.md) — evitaDB placed in
  that same comparison, which is what makes the "engines with their own data model build their own
  search" pattern visible.
- [`lucene/evitadb-background/index-query-arch.md`](lucene/evitadb-background/index-query-arch.md) and
  [`lucene/evitadb-background/storage-engine.md`](lucene/evitadb-background/storage-engine.md) — the
  descriptions of evitaDB's index/query architecture and storage engine the comparison rests on.
- [`background/elasticsearch.md`](background/elasticsearch.md) and
  [`background/opensearch.md`](background/opensearch.md) — the verification notes from those two
  checkouts, which supply the two strongest external confirmations: distributed statistics built but
  off by default, and `match_only_text` shipping the position-less phrase evaluation we propose.
