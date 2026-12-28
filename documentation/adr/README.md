# Architectural decision records

Every substantial change to evitaDB — feature, optimization, non-trivial fix, refactor — leaves one
record here explaining **what was done, when, why, and what it relates to**. A record replaces the
assignment/plan it grew out of: plans describe intent that may never have shipped, records describe
what actually happened.

- **Writing one:** [`TEMPLATE.md`](TEMPLATE.md) — two shapes, point decision and campaign.
- **Rules** — when a record is required, which date it carries, what to keep and what to delete:
  `.claude/rules/adr.md`.
- **Starting new work?** Search here first. `rg -l "<area>" documentation/adr/` and read the
  **Consequences & open follow-ups** section of every hit — that is where the known traps and the
  deliberately-deferred work live.

## Conventions in one paragraph

A record is `YYYY-MM-DD-<slug>.md` in this folder — the date is when the decision was **accepted**,
normally the merge date of the implementing PR, so `ls` reads chronologically. When a line of work
produced several decisions *and* evidence worth keeping, it becomes `YYYY-MM-DD-<slug>/` with the
record at `README.md` and the evidence beside it — never more files than earn their place. Every
record opens with YAML front matter (`status`, `kind`, `issues`, `prs`, `areas`, `relates`,
`supersedes`), which is what makes this folder greppable — `rg -l "status: proposed"
documentation/adr/` — and the index below generated rather than hand-maintained.

## Index

Newest first. **Generated** by `tools/generate-adr-index.sh` from each record's front matter — edit
the records, then re-run it; edits made directly to the table are overwritten. `--check` fails when
the table is stale, and the script also reports records with missing front-matter fields or a
filename date that disagrees with `date:`.

<!-- ADR-INDEX:START -->

| Date | Record | Kind | Status | Refs |
|------|--------|------|--------|------|
| 2026-12-18 | [A replaced reference row is removed before its replacement is inserted, in execution order only](2026-12-18-replaced-reference-row-removed-first-in-execution-order.md) | fix | accepted | #2371, PR #2373 |
| 2026-12-14 | [Stamp every traffic recording container and query constraint with its serialVersionUID, and refuse recordings that predate the stamps](2026-12-14-versioned-traffic-recording-format.md) | feature | accepted | #2139, PR #2311 |
| 2026-12-14 | [Release a new release branch through a dispatch from CI Master, never through the push that creates it](2026-12-14-dispatch-ci-release-for-a-new-release-branch.md) | fix | accepted | #2296, PR #2299 |
| 2026-12-14 | [Build the release notes from the release pull request and let the model write only the prose, spliced in by a script](2026-12-14-release-notes-prose-spliced-by-script.md) | infrastructure | accepted | PR #2301 |
| 2026-12-14 | [A query proven empty is still checked, but over empty stand-ins only, and its remaining cost against 2026.2 is accepted](2026-12-14-empty-query-check-reads-no-data.md) | optimization | accepted | #2275, PR #2285, PR #2286, PR #2287 |
| 2026-12-10 | [Pin Netty and tcnative with the Netty BOM until Armeria catches up](2026-12-10-netty-pinned-by-bom-ahead-of-armeria.md) | infrastructure | accepted | PR #2256 |
| 2026-12-10 | [Bind reflected references through one catalog step](2026-12-10-reflected-references-bound-by-one-binder.md) | fix | accepted | #2253, #2109, #2112 |
| 2026-12-09 | [Share source-controlled contributor instructions and checks across coding agents](2026-12-09-share-agent-harness.md) | infrastructure | accepted | PR #2250 |
| 2026-12-08 | [Price sorting takes prices from the admitting `or` arm where executed filters prove it](2026-12-08-price-sorting-by-admitting-filter-arm.md) | fix | accepted | #2228, #2224, PR #2244, PR #2252 |
| 2026-12-08 | [A scope change and reference edits in one upsert reconcile the reflected ends inside that upsert, gated on the move](2026-12-08-reflected-reference-scope-change-reconciled-in-one-upsert.md) | fix | accepted | #2223, #2238, #2239, PR #2243, PR #2269, PR #2271 |
| 2026-12-06 | [A prefetched price filter is offered only when the entity body can evaluate the constraint's own criteria](2026-12-06-prefetched-price-filters-evaluate-their-own-criteria.md) | fix | accepted | #2196, #2213, #2216, PR #2197 |
| 2026-12-04 | [Entities report prices at full precision and both query routes select at indexed precision](2026-12-04-price-selection-at-indexed-precision.md) | fix | accepted | #2187, #2195, PR #2179 |
| 2026-12-03 | [A gRPC session applies the commit behaviour it requests; a warming-up session echoes the default](2026-12-03-grpc-session-applies-requested-commit-behaviour.md) | fix | accepted | #2132, #2153, PR #2141, PR #2156 |
| 2026-12-01 | [Compound elements must be comparable, checked once on the finished entity schema where a change touches them](2026-12-01-compound-elements-checked-on-finished-schema.md) | fix | accepted | #2049, PR #2128 |
| 2026-12-01 | [Ask for the parts of a query profile with child constraints of queryTelemetry, not with an enumerated level](2026-12-01-query-telemetry-parts-as-child-constraints.md) | feature | accepted | #2135, PR #2136, PR #2157 |
| 2026-11-30 | [Number catalog folders from one engine-wide counter seeded from every token the engine state names](2026-11-30-engine-global-catalog-folder-generation.md) | refactor | accepted | #1573, PR #2114 |
| 2026-11-27 | [Readiness waits until every start-up catalog is published or can no longer be, decided in the observability stack](2026-11-27-readiness-waits-for-catalog-publication.md) | fix | accepted | #2082, PR #2083 |
| 2026-11-26 | [The REST and GraphQL system APIs back up and restore catalogs as server tasks with a generic task and file API, binary transfers over plain HTTP routes and a chunked upload shared with gRPC](2026-11-26-backup-and-restore-through-rest-and-graphql.md) | feature | accepted | #627 |
| 2026-11-24 | [Self-reference work runs on the entity executor](2026-11-24-self-reference-work-runs-on-the-entity-executor.md) | fix | accepted | #2002, PR #2066 |
| 2026-11-23 | [Cross-entity dispatch reads array histogram sources from storage](2026-11-23-cross-entity-dispatch-reads-array-histogram-sources-from-storage.md) | fix | accepted | #1778, PR #2056 |
| 2026-11-21 | [A referenced-entity predecessor orders only its owner's references from the owner's rows and is never indexed](2026-11-21-referenced-entity-predecessor-owner-local-order.md) | fix | accepted | #1691, PR #2052 |
| 2026-11-20 | [Inside referenceContent an inScope ordering applies to the owners of that scope, and the ordering is one chain of links walked by both fetch sites](2026-11-20-reference-owner-scope.md) | fix | accepted | #2045, PR #2048 |
| 2026-11-19 | [One histogram store per group](2026-11-19-one-histogram-store-per-group.md) | fix | accepted | #1924, PR #2001 |
| 2026-11-19 | [Direct entity calls check the requested content against the schema, as a planned query does](2026-11-19-direct-entity-calls-check-requested-content.md) | fix | accepted | #1949, PR #2004 |
| 2026-11-18 | [Every engine mutation is tracked by its transaction id, its outcome retained as a compact record, and the GraphQL/REST system APIs expose blocking and asynchronous engine operations as a hard replace](2026-11-18-engine-mutation-progress-by-id.md) | feature | accepted | #995 |
| 2026-11-16 | [Route external API requests with own copy-on-write routers instead of the Undertow-derived tree or Armeria reconfigure](2026-11-16-copy-on-write-path-routing.md) | refactor | accepted | #1956, #1959, #1967, #1968, PR #1957, PR #1974 |
| 2026-11-16 | [A warm-up schema change refused when its expression triggers are built raises the unpublishable barrier, and the inline DDL flush waits until they build](2026-11-16-warm-up-trigger-build-refusal-raises-the-barrier.md) | fix | accepted | #1922, PR #1970 |
| 2026-11-14 | [Reuse formula results by declared value identity, inject complete tuples at execution, and disable the owning cache on a verified mismatch](2026-11-14-formula-cache-redesign.md) | refactor | accepted | #37, PR #1963 |
| 2026-11-13 | [Cache parsed and validated GraphQL documents per GraphQL instance in a Caffeine cache bounded by bytes](2026-11-13-graphql-parsed-document-cache.md) | optimization | accepted | #1191, PR #1958 |
| 2026-11-12 | [Null arguments in query constraints follow one rule set in Java, EvitaQL and REST](2026-11-12-null-arguments-in-query-constraints.md) | fix | accepted | #1943, #1964, #2013, PR #1965, PR #2016 |
| 2026-11-11 | [A reference's histogram contribution is withdrawn by the first mutation that can change it and added once per run of the deferred queue](2026-11-11-reference-histogram-net-change-per-run.md) | fix | accepted | #1911, #1916, #1918, #1922, #1923, #1948, #2029, PR #1921, PR #1954, PR #1955, PR #1970, PR #2031 |
| 2026-11-06 | [A catalog rename or replace waits for the commit pipeline on the caller's thread, then acts on the instance that wait found](2026-11-06-catalog-handover-waits-for-commit-pipeline.md) | fix | accepted | #1889, PR #1890 |
| 2026-11-05 | [An export that cannot fit the export storage stops at the limit and names the setting to raise](2026-11-05-backup-stops-at-the-export-limit.md) | fix | accepted | #1881, PR #1885 |
| 2026-11-05 | [A nested `inScope` is admitted by the requested scopes and evaluated by the processed ones, and a misplaced scope is refused up front](2026-11-05-nested-inscope-requested-scopes.md) | fix | accepted | #1880, #1883, #1897, #1915, #1917, #1920, #2035, PR #1884, PR #1913, PR #1914, PR #1919, PR #2034, PR #2043, PR #2067 |
| 2026-11-03 | [Upgrade released catalogs from surviving parts, refusing collisions and warning about loss](2026-11-03-release-catalog-upgrade-from-surviving-index-parts.md) | fix | accepted | #1696, #1699, PR #1832 |
| 2026-11-03 | [Schema builders drop the mutations that leave their level of the schema unchanged, judged by value at toMutation()](2026-11-03-schema-builder-no-op-mutation-pruning.md) | fix | accepted | #1837, #1843, #1845, #1846, #1847, #1848, #1849, #1850, #1851, #1852, #1853, #1854, #1855, #1856, #1857, #1858, #1859, #1860, #1861, #1862, #1863, #1864, #1865, #1868, #1869, #1870, PR #1841, PR #1844 |
| 2026-11-03 | [A round is published only after its merge, and a file is retired only once a record that no longer names it is published](2026-11-03-publish-a-round-after-its-merge-and-retire-files-on-publication.md) | fix | accepted | #1709, PR #1710 |
| 2026-10-29 | [Bound reference ordering by the filtered hierarchy and sort each target as one block](2026-10-29-traverse-ordering-route-parity.md) | fix | accepted | #1670, #1830, PR #1828 |
| 2026-10-27 | [String attributes declare a single-pass normalization chain, and a populated index keeps the chain it was built with](2026-10-27-string-attribute-normalization.md) | feature | accepted | #545, PR #1799 |
| 2026-10-26 | [Fit every release into Maven Central's limits; the shaded driver becomes a recipe, a BOM aligns versions](2026-10-26-maven-central-publishing-budget.md) | infrastructure | accepted | #1805, PR #1806, PR #1888 |
| 2026-10-26 | [Bulk-build the price and record-id trees each load rebuilds as full leaves; keep the other B+ tree ideas out](2026-10-26-bulk-built-int-keyed-trees-at-load.md) | optimization | accepted | #1802, #1808 |
| 2026-10-25 | [Output buffers are borrowed per frame from one JVM-wide pool, and the configured size stays a hard limit](2026-10-25-frame-scoped-output-buffers.md) | optimization | accepted | #1792, #1793, PR #1801 |
| 2026-10-21 | [A filter names one locale per entity level, and a level without one inherits from its enclosing level](2026-10-21-one-locale-per-entity-level.md) | fix | accepted | #925 |
| 2026-10-20 | [The filter of referenceContent is evaluated row by row over the fetched owners' references, and its index route is deleted](2026-10-20-reference-content-filter-row-by-row.md) | refactor | accepted | #1615, PR #1738 |
| 2026-10-20 | [Tests that pin the code's structure by scanning sources or bytecode against hand-kept lists are removed; the rule goes into the javadoc of the type it constrains, the compiler where it can, and a runtime refusal where one exists](2026-10-20-structure-guards-yield-to-javadoc-and-runtime-failures.md) | process | accepted | #1615, PR #1738 |
| 2026-10-20 | [Only the management reads of the B+ trees are session-free, so only their walks keep reader-side guards](2026-10-20-session-free-tree-reads-are-management-only.md) | refactor | accepted | #1761, PR #1764 |
| 2026-10-20 | [A single-owner partition of a filtering-only reference is a row of a per-reference registry, and an index object exists only while a partition has two or more owners](2026-10-20-single-owner-partitions-as-registry-rows.md) | optimization | accepted | #1615, #2177, PR #1738 |
| 2026-10-08 | [Standalone unique indexes key every value exactly as the filter index does](2026-10-08-unique-indexes-normalize-like-filter-indexes.md) | fix | accepted | #1712, #1713, PR #1722 |
| 2026-10-08 | [Restore the content of a trapped storage part on rollback from a pre-image journalled when the part is read inside a savepoint](2026-10-08-trapped-storage-part-content-pre-images.md) | fix | accepted | #1678, PR #1724 |
| 2026-10-08 | [Every requested scope is planned, checked and counted as if it were queried alone, and the facet summary predicts exactly what facetHaving selects](2026-10-08-scope-faithful-planning-and-facet-summary-parity.md) | fix | accepted | #1681, #1686, #1695, PR #1720 |
| 2026-10-08 | [A cross-entity condition pins a reference axis it does not read only when it needs it to tell rows apart](2026-10-08-cross-entity-condition-pins-only-what-it-reads.md) | fix | accepted | #1726, PR #1727 |
| 2026-10-08 | [A catalog CDC resume position names the catalog incarnation it belongs to, and a position the catalog cannot serve is refused with a typed reason](2026-10-08-cdc-resume-position-carries-catalog-identity.md) | fix | accepted | #1680, PR #1729 |
| 2026-10-06 | [Unique indexes keep no record-id set, and a unique value occurs once whatever the locale](2026-10-06-unique-indexes-keep-no-record-set.md) | refactor | accepted | #1658, PR #1676 |
| 2026-10-05 | [A schema change is never refused because the collection holds data; a filter accelerator declared over stored values stays dormant](2026-10-05-schema-changes-never-refused-dormant-accelerator.md) | fix | accepted | #258, #409 |
| 2026-10-01 | [A CDC subscriber catching up from the WAL is served everything it is owed or told why not](2026-10-01-cdc-catch-up-delivers-everything-owed-or-fails.md) | fix | accepted | #1687, #1446, #1690, PR #1688 |
| 2026-09-28 | [Every scope a reference is indexed in must carry REFERENCED_ENTITY; a stored catalog lacking it loads, and every query and schema change over it refuses loudly](2026-09-28-indexed-reference-scope-requires-entity-component.md) | fix | accepted | #1601, #1583, PR #1657 |
| 2026-09-25 | [attributeIsNull inside referenceHaving widens candidate discovery and is answered one reference row at a time](2026-09-25-attribute-is-null-in-reference-having.md) | fix | accepted | #1584, PR #1664 |
| 2026-09-23 | [Mark members that are public only for cross-module reach with @Internal, and enforce it from bytecode](2026-09-23-internal-member-annotation.md) | infrastructure | accepted | #1640, PR #1642 |
| 2026-09-23 | [Bound the reference decode by the referenced keys a requirement names, and let named reference content own the names only it asked for](2026-09-23-reference-decode-narrowing-by-referenced-key.md) | optimization | accepted | #1637, #1640, PR #1638, PR #1639 |
| 2026-09-23 | [A pick-first reference ordering sorts on the first row of every selected owner, resolved from the selection rather than from the filter](2026-09-23-pick-first-reference-ordering-from-selection.md) | fix | accepted | #1614, PR #1643 |
| 2026-09-21 | [One filter-index entry has one identity, and everything that describes an entry now uses it](2026-09-21-cardinality-counter-normalized-keys.md) | fix | accepted | #1620, PR #1621 |
| 2026-09-19 | [The roaring containers get an optional Vector API provider, fused word kernels and a CRoaring-style lazy array union; the all-pairs and gather kernels are measured and rejected](2026-09-19-roaring-simd-kernels-and-lazy-union/) | optimization | accepted | #1539, #1541, #1542, #1543, #1544, PR #1608 |
| 2026-09-18 | [The range index computes its signed multiplicity in one counting pass, and the JoinFormula/DisentangleFormula pair is deleted](2026-09-18-range-index-counting-kernel.md) | optimization | accepted | #1539, #1546, PR #1602 |
| 2026-09-18 | [The range counting kernel drives its merge from chunk buckets, and a finished chunk crosses into the bitmap writer whole](2026-09-18-range-counting-kernel-per-operand-overhead.md) | optimization | proposed | #1604, PR #1605 |
| 2026-09-18 | [Answer reference-planning cardinality from the owner→partition map, widened and retuned to 64](2026-09-18-reference-planning-from-owner-membership.md) | optimization | partially-implemented | #1585, #1603 |
| 2026-09-17 | [A referenceHaving body is a predicate about one reference row, evaluated by transposing the planned formula per reduced index](2026-09-17-row-scoped-reference-having-body/) | fix | partially-implemented | #1585, #1644, PR #1646, PR #1667, PR #1668 |
| 2026-09-15 | [Push release_* branches from CI as a GitHub App on the ruleset bypass list, not as GITHUB_TOKEN](2026-09-15-release-branch-pushes-as-a-github-app.md) | infrastructure | superseded | #1591, PR #1592, PR #1593 |
| 2026-09-15 | [Mark the formulas an optimiser may not collapse, rather than special-casing the container that holds them](2026-09-15-non-collapsible-formula-marker.md) | fix | accepted | #1547, PR #1548, PR #1568 |
| 2026-09-15 | [Answer a referenceHaving from whichever end of a bidirectional reference is cheaper, and stop emitting provably-empty null subtractions](2026-09-15-bidirectional-reference-counterpart-rewrite.md) | optimization | accepted | #1547, #1583, #1584, #1585, PR #1548, PR #1568 |
| 2026-09-14 | [A resource handed to a JVM-lifetime registry is released by its owner's close, never by the registry](2026-09-14-closed-engine-resource-release.md) | fix | accepted | — |
| 2026-09-13 | [Off-record number reads must not restore a buffer limit the read has invalidated](2026-09-13-off-record-reads-must-not-restore-an-invalidated-buffer-limit.md) | fix | accepted | #1551, PR #1571, PR #1572 |
| 2026-09-13 | [Define the per-entity I/O statistic as standalone cost and attribute it at the read, not by walking the returned object graph](2026-09-13-per-entity-io-statistics-attribution.md) | refactor | accepted | #1547, #1561, #1562, #1563, #1564, #1565, #1566, #1567, PR #1548 |
| 2026-09-12 | [Restore a live catalog to an earlier version by composing backup, restore, activate and replace](2026-09-12-restore-catalog-to-earlier-version.md) | feature | accepted | #1553 |
| 2026-09-12 | [Derive the enrichment shortcut from committed-snapshot provenance, not from a caller-supplied flag](2026-09-12-committed-snapshot-provenance-for-enrichment.md) | fix | accepted | #1547, #1559, PR #1548 |
| 2026-09-11 | [Decode only the reference names a projection asks for, rather than deriving reference keys from the indexes](2026-09-11-reference-name-narrowing.md) | optimization | accepted | #1547, #1554, #1972, #1976, PR #1548 |
| 2026-09-10 | [Virtual threads and ScopedValue stay out of the JDK 21 server; the executor defects the analysis exposed are fixed on their own terms](2026-09-10-jdk21-virtual-threads-and-scoped-values/) | infrastructure | accepted | #1518, #1532, #1533, #1534, #1535, #1536, #1537, #1538, PR #1519 |
| 2026-09-10 | [SIMD through the JDK Vector API is pursued in the roaring containers and two query kernels behind an optional provider, and nowhere in object-shaped code](2026-09-10-simd-vector-api-feasibility/) | optimization | proposed | #1518, #1539, #1540, #1541, #1542, #1543, #1544, #1545, #1546, PR #1519 |
| 2026-09-09 | [Bound the cross-entity facet walk with a size-thresholded owner→partition index, not a blanket one](2026-09-09-sibling-resolver-partition-cardinality.md) | optimization | accepted | #1529, PR #1557 |
| 2026-09-08 | [JDK 21 modernization is adopted only where it is provably behaviour-preserving](2026-09-08-jdk21-safe-modernization.md) | refactor | accepted | #1518, PR #1519 |
| 2026-09-08 | [Conditional histogram triggers answer per contribution, and the mutated entity's PK is pinned inside the scope container](2026-09-08-conditional-histogram-per-contribution-verdicts.md) | fix | accepted | #1470, PR #1555 |
| 2026-09-08 | [A warm-up schema change refused by validation raises the unpublishable barrier, so the catalog deactivates and recovers by reload rather than by an undo](2026-09-08-warm-up-invalid-schema-refuses-to-publish.md) | fix | accepted | #1466, #2014, #2032, #2033, #2040, PR #1520, PR #2015, PR #2037, PR #2041 |
| 2026-09-07 | [Equalized histograms bucket on the quantile function and report a kernel density, not a per-bucket ratio](2026-09-07-equalized-histogram-density-and-quantile-bucketing.md) | fix | accepted | #1501 |
| 2026-09-07 | [A storage part declares which kind of data it holds, at registration, in a closed enum](2026-09-07-storage-part-classification.md) | feature | accepted | #1500 |
| 2026-09-06 | [The engine-level go-live drains its catalog's sessions itself, and publishes the ALIVE bootstrap only behind that drain](2026-09-06-go-live-session-drain.md) | fix | accepted | #1495 |
| 2026-09-05 | [Fold duplicate content requirements once per request, refuse the pairs that contradict, widen only the prefetch](2026-09-05-duplicate-content-requirements-reduction.md) | fix | accepted | #1493, PR #1499 |
| 2026-09-04 | [Rank the index-footprint work on a production catalog, and take 4.2 GB out of its resident heap](2026-09-04-long-keyed-tree-content-sizing.md) | optimization | accepted | #1486, #1455 |
| 2026-09-04 | [Cut every temporal value to whole milliseconds as it enters, and carry every temporal index key in one long column](2026-09-04-millisecond-temporal-precision.md) | feature | accepted | #1486, #1696 |
| 2026-09-03 | [Size the value tree's leaf columns to their live content instead of adding a second array-backed representation](2026-09-03-content-sized-value-tree-columns.md) | optimization | accepted | #1486 |
| 2026-08-31 | [Store front-coded String keys as WTF-8 rather than refusing values UTF-8 cannot carry](2026-08-31-front-coded-column-stores-wtf8.md) | fix | accepted | #1454 |
| 2026-08-31 | [Gate cross-entity histogram removal on a pre-mutation condition pre-pass, not bucket membership](2026-08-31-cross-entity-histogram-removal-pre-pass.md) | fix | accepted | #1467, PR #1468, PR #1469 |
| 2026-08-31 | [Drop the netty version override instead of pinning tcnative to take netty 4.2.17](2026-08-31-netty-override-removal.md) | infrastructure | superseded | PR #1474 |
| 2026-08-31 | [Cut the trigram substring query path's per-candidate cost sixfold, and leave the selectivity gate alone](2026-08-31-trigram-query-path-optimization.md) | optimization | accepted | #1454 |
| 2026-08-28 | [Index caches memoize the bitmap, never the formula, because a formula node carries per-query state](2026-08-28-index-lifetime-formula-memoization.md) | fix | accepted | #1458, PR #1459, PR #1460 |
| 2026-08-28 | [Count each evitaDB error once, at the hierarchy root, and record where it was created](2026-08-28-attributable-internal-error-metrics.md) | fix | accepted | #1461, PR #1462, PR #1463 |
| 2026-08-26 | [Make every warm-up entity write atomic through a thread-local savepoint whose participants journal their own absolute inverses, unconditionally](2026-08-26-warm-up-per-entity-mutation-atomicity.md) | feature | accepted | #1432, PR #1494 |
| 2026-08-24 | [Prototype an in-house fulltext core over evitaDB's bitmap algebra instead of integrating Lucene](2026-08-24-fulltext-search-lucene-vs-inhouse/) | feature | partially-implemented | #258, #1454, PR #1453, PR #1483, PR #1647, PR #1704, PR #1833, PR #2136, PR #2157 |
| 2026-08-24 | [Price histogram granularity is decided per accessor, not all-or-nothing across the query](2026-08-24-price-histogram-per-accessor-granularity.md) | fix | accepted | #1433, PR #1435, PR #1436 |
| 2026-08-24 | [Pace gRPC server-streaming producers with a readiness gate, and unblock large file transfers](2026-08-24-grpc-streaming-backpressure-readiness-gate.md) | fix | accepted | #1441, PR #1450, PR #1451 |
| 2026-08-24 | [Keep the reference bundle in step with the reference collection](2026-08-24-refresh-provisional-representative-key.md) | fix | accepted | #1438, #1444, PR #1442, PR #1443 |
| 2026-08-23 | [Usage statistics are switchable off, and the absence is reported as "not measured" rather than as zero](2026-08-23-usage-statistics-tracking-switch.md) | feature | accepted | #1429, PR #1430 |
| 2026-08-19 | [Schema-capability usage is counted per schema element in a collection-carried registry, not per physical index](2026-08-19-per-schema-capability-usage-statistics.md) | feature | accepted | #1429, PR #1430 |
| 2026-08-16 | [An index's usage counters live in a holder passed by reference through every merge copy, not in the index itself](2026-08-16-per-index-usage-statistics.md) | feature | accepted | PR #1423 |
| 2026-08-14 | [Weave the interrupt poll with `visit` and a chained matcher union, and interrupt tasks through the executor's Future](2026-08-14-interruption-weaving-and-task-cancellation.md) | fix | accepted | #1416, PR #1419 |
| 2026-08-14 | [Make the scheduler's waiting interval an idle timeout renewed by lookup, linearized on the buffer lock](2026-08-14-waiting-task-idle-timeout.md) | fix | accepted | #1415, PR #1420 |
| 2026-08-10 | [Statistics are selectable components at two levels, and an exact heap figure is reached one index at a time](2026-08-10-catalog-and-collection-statistics/) | feature | accepted | #1339, PR #1418 |
| 2026-08-10 | [LocalDateTime is a first-class schema type, and its UTC-anchored Instant encoding lives in the index normalizer](2026-08-10-stored-value-normalization-split.md) | fix | accepted | #1403, PR #1404, PR #1405 |
| 2026-08-06 | [Bound time travel with an absolute per-catalog byte budget, not a ratio or a generation count](2026-08-06-time-travel-disk-budget.md) | feature | accepted | #761, PR #1402 |
| 2026-08-06 | [Bind catalogs to opaque folder tokens, and make rename and replace a pointer swap](2026-08-06-catalog-folder-decoupling.md) | refactor | partially-implemented | #649 |
| 2026-08-05 | [Share schema-derived attribute keys and resolve reference schemas once per run instead of per mutation](2026-08-05-schema-handling-write-path-optimizations.md) | optimization | accepted | #1390, PR #1395 |
| 2026-08-05 | [Never decorate a streaming gRPC channel with RetryingClient](2026-08-05-streaming-calls-must-not-be-retry-decorated.md) | fix | accepted | #1388, PR #1389 |
| 2026-08-04 | [Turn query telemetry into an actionable profile, and render the formula plan without ever computing it](2026-08-04-query-telemetry-actionable-profile.md) | feature | superseded | #1341, PR #1385 |
| 2026-08-04 | [Report HTTP/2 RST_STREAM floods instead of enforcing against them, and turn the Rapid-Reset defence off by default](2026-08-04-http2-connection-teardown-observability.md) | fix | accepted | #1369, PR #1383 |
| 2026-08-04 | [Fail fast on client pool saturation and never run consumer callbacks on the submitting thread](2026-08-04-client-pool-fail-fast-and-cdc-channel-isolation.md) | fix | accepted | #1387, PR #1389 |
| 2026-08-03 | [hierarchyContent gains HierarchyParentsBehaviour; MATCHING stays the default and COMPLETE opts into the whole chain](2026-08-03-hierarchy-content-parents-behaviour.md) | fix | accepted | #1365, PR #1370 |
| 2026-08-03 | [Readiness discovery-phase probe failures log at DEBUG; only a known-good endpoint failing logs ERROR](2026-08-03-readiness-discovery-log-level.md) | fix | proposed | #1364, PR #1366 |
| 2026-08-03 | [Enforce the test-tag policy from a JUnit PostDiscoveryFilter, because listener exceptions are swallowed](2026-08-03-test-tag-policy-gate-via-post-discovery-filter.md) | fix | accepted | #1374, PR #1382 |
| 2026-08-03 | [Align client/server keep-alive timing and always retry provably-unprocessed gRPC calls](2026-08-03-driver-connection-resilience.md) | fix | accepted | #1367, #1368, PR #1371 |
| 2026-08-02 | [Route release cuts through workflow_dispatch on the release_* branch, not workflow_run from master](2026-08-02-ci-release-pipeline-patch-versioning-fix.md) | infrastructure | superseded | #1359, #1362 |
| 2026-08-02 | [Keep IDEA and Claude formatting in step with a shared .editorconfig and a diff-scoped hook, not Spotless](2026-08-02-editorconfig-formatting-parity.md) | infrastructure | accepted | #1119 |
| 2026-08-01 | [Answer the B+ tree insert-boundary asserts from the descent instead of a captured cursor path](2026-08-01-bplustree-cursor-free-insert-path.md) | optimization | accepted | #1333, PR #1356 |
| 2026-07-31 | [Take the four contained bulk-ingest wins, reject the two that trade an invariant or add complexity, and defer the one worth more than all of them](2026-07-31-bulk-ingest-write-path.md) | optimization | accepted | #1342, PR #1348 |
| 2026-07-27 | [Cut commit-merge latency and write-path allocation by pruning the trunk merge, not inverting it](2026-07-27-write-path-performance-tuning/) | optimization | accepted | #760, PR #1317, PR #1298 |
| 2026-07-24 | [Attribute post-discard traffic to the real discard reason via a side map, not a session tombstone](2026-07-24-traffic-discard-reason-attribution.md) | fix | accepted | #1314, PR #1315 |
| 2026-07-23 | [Export operator-named query labels as Prometheus dimensions via a runtime-configured bag, not fixed compile-time fields](2026-07-23-query-label-prometheus-metrics.md) | feature | accepted | PR #1312 |
| 2026-07-18 | [Publish the previous flush's page baseline before collecting; fail fast on stale twins and suspend the catalog rather than retrying a failed flush](2026-07-18-paged-index-corruption-and-flush-failure-boundary/) | fix | accepted | PR #1293, PR #1284 |
| 2026-07-18 | [On-demand export of the buffered traffic-recording window via a bounded snapshot walk](2026-07-18-traffic-recording-on-demand-export.md) | feature | accepted | #1282, PR #1292 |
| 2026-07-16 | [Fix the gRPC session-cancellation cascade, and move the test-only executor switch off public config into a per-dataset real-pool opt-in](2026-07-16-client-session-cancellation-cascade.md) | fix | accepted | PR #1284 |
| 2026-07-16 | [Carve out granular conflict items from the coarse entity conflict scope](2026-07-16-granular-conflict-carveout.md) | fix | accepted | #503, PR #1287 |
| 2026-07-10 | [Decompose index storage into granular paged parts and slim the index data structures](2026-07-10-more-optimized-data-structures/) | optimization | accepted | #760, #1252, PR #1268 |
| 2026-07-07 | [Vendor RoaringBitmap as a full, renamed copy instead of a thin JPMS subclass](2026-07-07-roaring-bitmap-vendoring.md) | infrastructure | accepted | #1252, PR #1267, PR #1316 |
| 2026-05-27 | [Range-typed source attributes and an array-shaped bucketed() annotation for reference histograms](2026-05-27-range-and-multi-histogram-schema.md) | feature | accepted | #1161, PR #1192, PR #1247, PR #1248, PR #1249 |
| 2026-05-06 | [Expose reference histograms via ReferenceSummary plus a first-class histogramHaving constraint, with group-scoped baseline relaxation](2026-05-06-reference-histogram-statistics.md) | feature | accepted | #8, PR #1136, PR #1150 |
| 2026-04-23 | [Conditionally index per-reference attribute histograms via a dedicated HistogramIndex family](2026-04-23-bucketed-histogram-indexing.md) | feature | accepted | #8, PR #1136 |
| 2026-04-23 | [Conditional (partial) facet indexing via schema-compiled expression triggers, not per-mutation full-entity evaluation](2026-04-23-conditional-facet-indexing.md) | feature | accepted | #8, #1734, PR #1136, PR #2111 |
| 2026-03-15 | [Replace JavaDocCopy with an LLM-generated JavaDoc summarizer for QueryConstraints](2026-03-15-javadoc-summarizer.md) | infrastructure | accepted | — |

<!-- ADR-INDEX:END -->
