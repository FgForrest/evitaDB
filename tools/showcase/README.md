# Rebuild the showcase catalog

Use Bash, Maven and JDK 21. Set `JAVA_HOME` to the JDK and run from the repository root.

```bash
tools/showcase/create.sh /tmp/evita-showcase
```

Choose a new directory under an existing parent. The script refuses to reuse an existing path.
Maven resolves the pinned release and its dependencies on the first run. The generator runs embedded,
publishes the catalog locally, closes the engine, reopens it and verifies the queries. It contacts no database server.

After a successful exit, `/tmp/evita-showcase/data` is the complete storage root for a **separate** evitaDB
instance of the pinned version. Keep the engine metadata alongside the catalog directory. Never merge this
directory into an existing storage root. A failed run can leave partial files. Use another fresh path for a retry.

## Fixtures

The schema, IDs, data and checks live in `ShowcaseCatalog.java`. Filter Product by its `scenario` attribute.

- `prices` includes trail shoes (1), a running kit (2, SUM) and sizes (3, LOWEST_PRICE). Use EUR and
  12 June or 12 July 2026 at noon UTC+02. The sale runs in June. With sale, trade and standard in that
  order, June returns 95, 124 and 86 EUR. The checks cover all eight combinations of date, wholesale
  access and list priority. Variant pricing does not require grouping by variant attributes.
- `menu` has two category roots, Electronics (10) and Black Friday (20). Only the latter root is private.
  Excluding its subtree hides four products. Filtering countries to DE removes the last camera from each
  visible branch, so Photography, Cameras and Mirrorless disappear together.
- `watches` uses the 269 smartwatches recorded from the public evitaDB demo on 31 December 2026.
  `watches.tsv` preserves their display order, product IDs, brand and material IDs, and gross and net EUR prices.
  A zero material means no material facet. Eight watches have a nonzero sample number and synthetic stock status
  for the bitmap illustration. The other watches have no stock attribute. The snapshot is local to this tool.
  Rebuilding the catalog requires no access to the demo server.
- `collection` has 18 headphones (500–517). Rank the three newest by descending `freshness`, then
  the remaining models by descending `sales`. Halo qualifies for both segments and appears once.
  A six-slot page with two slots reserved on odd pages has 4, 6, 4 and 4 products on successive pages.
  The storefront places its banner in the reserved space.
- `availability` has five models (520–524) with disjoint June 2026 sales periods in a `DateTimeRange[]`.
  Each period runs from midnight UTC through 23:59:59 UTC on its last day. Two models are on sale
  on June 10. Four have at least one period overlapping June 10–16. None are on sale on June 30.
- `histogram` contains 48 products with three price lists spanning 20 to 2,000 EUR. Select exactly one list.
  In `standard`, 38 products cost at most 200 EUR. In `center`, 28 products cost 900 to 1,120 EUR.
  In `edges`, 24 products cost at most 200 EUR and the other 24 cost at least 1,820 EUR.
  Both histogram modes cover all 48 prices even when the user filter falls in the empty middle.

For a new engine release, change `evita.version` in the standalone POM and run the same command with a
fresh directory. Commit the version together with any fixture or API updates. Check out the earlier revision
to reproduce an earlier dataset. IDs and query results are stable. Storage timestamps and binary files may vary.
