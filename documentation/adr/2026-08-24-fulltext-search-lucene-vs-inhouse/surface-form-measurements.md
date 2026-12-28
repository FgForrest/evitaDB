# Surface form maintenance during fulltext writes

Measured on 2026-12-28 for #258. The goal was to reduce transient allocation while maintaining the
dictionary that maps a spelling to the fields that contain it. **Both changes save allocation.**
The combined saving was about 2% of the bytes allocated to add and remove a real two-field document.
The larger reductions below apply to fixtures deliberately rich in shared spellings. There is too
much variation in elapsed time to promise a throughput improvement.

## What changed

| Revision | Change | Expected effect |
| --- | --- | --- |
| A · `79d482a21d` | Adds the JMH fixtures to the engine at `d8e78d8359`. | Baseline with identical timed methods. |
| B · `6fcc9d4e7a` | Merge an ownership change into the sorted suffix. | Avoid a temporary tree and its entries whenever a spelling is shared or becomes shared. |
| C · `b17d7def44` | Use the distinct pairs directly when constructing dictionary keys. | Avoid a second map and intermediate strings for each analyzed field, including unshared terms. |

### B. Update one field in order

Each dictionary key ends with either one field ID or a list of field IDs and counts in numeric
order. The tree value holds the total reference count. A built a `TreeMap<Integer, Long>` from the
shared suffix, adjusted a count, then traversed the map to encode the key again. Since the input is
already ordered, `FulltextIndex.updateSurfaceFields` can merge a single change in one pass. For *k*
owners the merge takes linear work in the encoded list length, avoiding *k* tree insertions. It
still writes a replacement string when the suffix changes.

A sole owner keeps its key if the same field changes its count. The first additional field promotes
the key to two counted entries. Removing a field's final reference drops its entry, collapsing a
singleton to the compact form. The cursor used for writes and reloads checks strictly increasing
IDs, positive counts and agreement with the stored total. Field and phase checks still run on load.

### C. Encode each prefix at the point of use

Analysis already retains a frozen pair of folded text and stem with the first display spelling
seen across the elements of a field value. A and B copied these entries into a second ordered map
keyed by encoded prefixes. A newly inserted key then needed the folded text again, so the code
extracted and decoded it. C iterates the original distinct pairs, constructs the full prefix once
and compares the display spelling to the folded text already at hand. The escaping rules, ordering,
persisted key layout and read path stay the same.

### Checks for equivalent behavior

- `FulltextSurfaceFormDerivationTest.shouldKeepNumericOwnerOrderWhenCountsChangeWidth` exercises
  out-of-order IDs 10, 0 and 2, count width changes, removal from the middle, collapse, last removal
  and a Kryo round trip. Lexicographic ordering would put 10 before 2.
- `shouldKeepFirstSpellingAcrossElements` checks that accent variants in one value contribute once
  and that the first spelling survives reload.
- The long-running `FulltextSurfaceFormModelTest` uses an independent map of counts per field
  generation, including retired generations. It compares the index to the model after mutations.
  These are equivalence checks. They should pass on the baseline as well.

The same tests from C ran against all three engines with the JUnit Platform launcher, including
the two long-running model tests. All 131 passed on each revision. To repeat this comparison
at A or B, apply only the functional and long-running test changes through C before running
the classes below. Use the same JDK and fresh reactor output each time.

```bash
tests=FulltextSurfaceFormDerivationTest,FulltextSurfaceFormIndexTest,FulltextIndexTest
mvn -PunitAndFunctional -pl evita_test/evita_functional_tests -am test \
  -Dtest="$tests,GlobalEntityIndexFulltextPersistenceTest" -Dsurefire.failIfNoSpecifiedTests=false
mvn -PlongRunning -pl evita_test/evita_long_running_tests -am test \
  -Dtest=FulltextSurfaceFormModelTest -Dsurefire.failIfNoSpecifiedTests=false
```

## Measurements

One operation is an add **and** a remove. Each cell shows the two separate JVM fork means in run
order within a revision. Deltas are `100 × (mean(after) / mean(before) − 1)` from the unrounded
scores. Allocation is JMH `gc.alloc.rate.norm` in bytes per operation. The metric includes memory
subsequently reclaimed by GC. Use a separate heap measurement to assess retention.
The [iteration data](surface-form-iterations.csv)
contain all measured write iterations, including the slow ones, rounded to three decimal places.
Group by series, method and owner count, then average the iterations per fork. The run column
identifies the chronological position of that fork in its series. Iterations in a JVM share
warmup and state.

The spike uses 20 distinct short words with the same initial letter, the root locale and the
`text` analyzer. Each initial owner contains every word. `existingOwner` changes the last owner's
counts. `newOwner` adds then removes another owner registered with an unrelated word. It also
creates and drops postings in that field. Both include two analyses, posting updates and checks
for the temporary record. Compare the same row across revisions. The one-owner existing case
controls for the unchanged singleton path in B.

### A → B. Updating the sorted list

| Cycle | Initial owners | µs before | µs after | Δ time | Bytes before | Bytes after | Δ bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| existingOwner | 1 | 90.44 / 87.40 | 94.18 / 88.94 | +3.0% | 81619 / 81683 | 81619 / 81619 | 0.0% |
| existingOwner | 2 | 113.58 / 100.21 | 106.97 / 97.88 | -4.2% | 110755 / 110755 | 98915 / 98915 | -10.7% |
| existingOwner | 16 | 185.02 / 180.39 | 166.18 / 158.29 | -11.2% | 304036 / 304060 | 216036 / 215396 | -29.1% |
| newOwner | 1 | 130.22 / 123.07 | 131.00 / 139.28 | +6.7% | 109548 / 110027 | 99764 / 99788 | -9.1% |
| newOwner | 2 | 161.91 / 150.35 | 153.21 / 147.11 | -3.8% | 130796 / 130820 | 115460 / 115460 | -11.7% |
| newOwner | 16 | 346.47 / 332.42 | 342.07 / 333.82 | -0.4% | 366638 / 366591 | 274973 / 275118 | -25.0% |
| longer newOwner | 1 | 171.84 / 126.00 | 170.31 / 124.97 | -0.9% | 109552 / 109528 | 99791 / 99791 | -8.9% |

### B → C. Reusing the pairs

| Cycle | Initial owners | µs before | µs after | Δ time | Bytes before | Bytes after | Δ bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| existingOwner | 1 | 93.22 / 88.97 | 85.14 / 84.32 | -7.0% | 81619 / 81619 | 77571 / 77571 | -5.0% |
| existingOwner | 2 | 98.59 / 97.94 | 96.54 / 94.81 | -2.6% | 98915 / 98915 | 94867 / 94867 | -4.1% |
| newOwner | 1 | 125.45 / 125.74 | 119.98 / 122.60 | -3.4% | 100203 / 99763 | 95739 / 95739 | -4.2% |
| newOwner | 2 | 148.82 / 148.83 | 145.05 / 146.80 | -1.9% | 115460 / 115436 | 111412 / 111412 | -3.5% |

For B, the shared cases allocate 10.7–29.1% less when changing counts and 11.7–25.0% less
when adding a field to an already shared spelling. Transitioning from one owner to two and
back saved about 9% in both runs. The short run took 6.7% longer and the longer run took
0.9% less time. The large spread between JVMs in the latter run makes timing inconclusive.
For C, even the singleton control saves about 4 KB per cycle. The two spike series have
independent B measurements, so their percentages should not be added.

### A → C. Combined effect on documents

The two working catalogs came from separate production-derived collections. Each contained
10,000 entities selected in primary key order by `IsolatedWarmupLoadBenchmark` with
`maxPerCollection=10000` and only that collection enabled. This selection can overrepresent
a particular period or category. Inputs are private. Another corpus can reproduce the procedure
and test the mechanism, but exact numerical replication requires the same inputs.

`FulltextDocumentWriteBenchmark` selects 1,064 nonblank title and body pairs without replacement
using Java `Random(42)`. It populates an independent index with 1,000 pairs, closes the source
and repeatedly adds and removes the remaining 64, one at a time in the same order. Each invocation
processes all 64 with `@OperationsPerInvocation(64)`. Each operation covers a Czech title
(`text`, pivot 25) and HTML body (`html-text`, pivot 100), analyzed for both add and remove.
CMS uses an attribute and associated data. Shop uses two attributes. The test reuses the same
IDs and checks for leftover records at teardown. It excludes transaction commits, I/O, other
indexes, concurrent readers and growth of the resident collection.

| Cycle | Fields | µs before | µs after | Δ time | Bytes before | Bytes after | Δ bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| CMS | 2 | 4091.42 / 4115.45 | 3979.80 / 3933.67 | -3.6% | 2276568 / 2278325 | 2235805 / 2235781 | -1.8% |
| Shop | 2 | 1861.57 / 2581.55 | 1830.41 / 1840.40 | -17.4% | 1227611 / 1227615 | 1203504 / 1200089 | -2.1% |
| Shop repeat | 2 | 1732.61 / 1844.64 | 1839.19 / 1838.73 | +2.8% | 1227610 / 1227610 | 1203456 / 1203499 | -2.0% |

The shop baseline's second fork measured 1780, 1779, 2286, 4003, 3484 and 2157 µs/op.
That makes the apparent 17.4% time saving particularly sensitive to two slow iterations.
Reversing the order on the same input changed the sign to a 2.8% increase. Both series are
included. The allocation changes (2.1% and 2.0% less) were much more stable. CMS saved
about 42 KB per cycle. Its 3.6% lower mean time also needs independent replication.

## Reproduction protocol

JMH 1.37 on Linux, AMD Ryzen AI 9 HX 370, OpenJDK 21.0.13.1. One worker, one benchmark
process at a time, CPU affinity 0–3 inherited by forked JVMs. Other host activity was possible.
No builds or test runs were scheduled alongside these measurements. Each write series used
one fork per cell per invocation in the order shown below, with fresh JVMs even for consecutive
runs of the same revision. Two forks per revision give a useful allocation check but little
power to distinguish small time differences. No confidence claim or outlier rejection is implied.

| Series | Order | Warmup | Measurement | Parameters |
| --- | --- | --- | --- | --- |
| write | ABBA | 4 × 600 ms | 5 × 600 ms | Both spike methods, 1, 2, 16 owners |
| transition | ABBA | 6 × 1 s | 7 × 1 s | Spike newOwner, 1 owner |
| pairs | BCCB | 4 × 600 ms | 5 × 600 ms | Both spike methods, 1, 2 owners |
| docs-cms, docs-shop | ACCA each | 4 × 1 s | 6 × 1 s | One collection per series |
| repeat-shop | CAAC | 4 × 1 s | 6 × 1 s | Same shop sample |

For the measurements, each revision's `FulltextIndex.java` and nested classes were compiled
separately with `javac` and placed first on the same reactor classpath with the JMH annotation
processor output. Sources were checked against the three commits. The initial `write` and `pairs`
runs preceded two extra checks in spike teardown that exercise both cycles outside the timer.
The timed methods are identical. To reproduce using standalone jars, package each revision
separately on JDK 21 and save its jar before switching revisions.

```bash
mvn -Pfull -pl evita_test/evita_performance_tests -am package -DskipTests -DreleaseFixtures.skip=true
cp evita_test/evita_performance_tests/target/benchmarks.jar "$OUT/$(git rev-parse --short=10 HEAD).jar"
```

Set `OUT` to an existing output directory and use a distinct result file per invocation.
For example, the following runs the first series.

```bash
opts="-Xms1g -Xmx5g --add-modules=jdk.incubator.vector"
for module in java.lang java.lang.invoke java.math java.util
do
  opts="$opts --add-opens=java.base/$module=ALL-UNNAMED"
done
run_jmh() {
  local revision=$1 result=$2
  shift 2
  taskset -c 0-3 java -cp "$OUT/$revision.jar" org.openjdk.jmh.Main \
    -jvmArgsAppend "$opts" -foe true -prof gc -t 1 -rf json -rff "$OUT/$result.json" "$@"
}
n=0
for revision in 79d482a21d 6fcc9d4e7a 6fcc9d4e7a 79d482a21d
do
  n=$((n+1))
  run_jmh "$revision" "write-$n" 'FulltextSurfaceFormBenchmark.(existingOwner|newOwner)' \
    -p owners=1,2,16 -f 1 -wi 4 -w 600ms -i 5 -r 600ms
done
```

For document writes, supply a **disposable working copy**. Opening even a read-only catalog can
write bootstrap metadata. Set `STORAGE` to the parent of the catalog directory. The CMS invocation
below assumes a catalog named `sample`. For the shop use `Product`, `name` and `description`.

```bash
run_jmh 79d482a21d docs-cms-1 FulltextDocumentWriteBenchmark \
  -p storageDirectory="$STORAGE" -p catalogName=sample -p entityType=article -p locale=cs \
  -p titleField=title -p bodyField=body -p documents=1000 -f 1 -wi 4 -w 1s -i 6 -r 1s
```

## How common is sharing?

A separate diagnostic walked the Czech global surface tree of each 10,000-entity catalog.
CMS indexed title, perex and HTML body. Shop indexed name, two HTML descriptions and a localized
name extracted from associated data. The timed write benchmark above uses only two fields.
A shared key has a colon in the suffix after the last NUL. References are sums of the tree's
long record values, so frequent spellings weigh more heavily than in the key count.

| Catalog | Shared keys / keys | References to shared keys / all references | Encoded bytes | Without ownership suffix |
| --- | ---: | ---: | ---: | ---: |
| CMS | 34,578 / 151,380 | 1,159,040 / 1,444,030 | 4,971,018 | 4,402,151 |
| Shop | 9,597 / 17,118 | 179,269 / 232,954 | 517,734 | 410,084 |

For each key, reset a Kryo output, write the string and `writeVarLong(total, true)`, then sum
the output positions. Repeat with the suffix and its separator removed for the last column.
That hypothetical encoding loses ownership information. It only estimates the payload cost of
retaining per-field counts. All three revisions retain that information. Neither change aims to
reduce persisted size. Page overhead, compression and retained memory are outside this calculation.

## Independent query controls

These measurements used A only. They compare two kinds of query and cannot establish a query
speedup from B or C. Each cell ran in sample mode (`-bm sample -f 2 -wi 4 -w 1s -i 6 -r 1s`),
single threaded, with formula caching disabled and a first page of 20 entity references.
Percentiles summarize sampled invocations across the two forks. The repeated query pool and
warm state limit what the tail says about live traffic.

| Workload | Order | p50 µs | p95 µs | p99 µs | B/op |
| --- | --- | ---: | ---: | ---: | ---: |
| CMS fragments | Default | 752.6 | 2859.0 | 6955.0 | 366358 |
| CMS fragments | Relevance | 897.0 | 3627.8 | 7633.0 | 425215 |
| Shop fragments | Default | 332.8 | 704.7 | 1411.1 | 211199 |
| Shop fragments | Relevance | 357.4 | 811.0 | 1570.8 | 227087 |
| 1,000 owners | Default | 42.1 | 74.9 | 108.3 | 118382 |
| 1,000 owners | Relevance | 52.1 | 83.3 | 111.5 | 136716 |
| 10,000 owners | Default | 38.4 | 67.1 | 94.2 | 132576 |
| 10,000 owners | Relevance | 427.0 | 566.3 | 672.8 | 260791 |

- Run `TextMatchesQueryBenchmark.textMatches(ByRelevanceText)?$` with the same storage, catalog,
  entity type and locale parameters as for document writes, plus `-p queryFile="$FILE" -p cohort=fragments`
  and `-p poolSize=64 -p tokenCount=1 -p frequencyClass=RARE -p minLengthTwoTypos=8`.
  File mode uses the first 64 occurrences in cohort order. The token and frequency parameters
  select a single JMH cell and do not filter the file. The two forks agreed on first-page hashes
  within each method. Total counts agreed across methods. 56 CMS and 54 shop queries found matches.
- Run `ReferenceFanOutBenchmark.(plain|ranked)` with `-p owners=1000,10000`. A completed token
  matches a brand shared by the specified number of products and another brand with one more
  strongly matching product. One control product must be excluded. Setup verifies total hits,
  tie order and the promotion of the stronger match under relevance ordering.
  The higher median at 10,000 owners warrants a profile of score projection and top-page selection.
  Two sizes and a synthetic distribution cannot identify the responsible step. Before changing
  the query path, repeat with multiple matching targets, skewed ownership and ties across pages.

## Where to look next

Two separate seven-second JFR profiles on CMS help prioritize further experiments. Each used
one fork and four one-second warmup iterations. Writes on C used JMH `-prof jfr` with seven
one-second measurements. Ranked fragments on A used a seven-second `JFR.start settings=profile`
recording during ten one-second measurements. Neither run contributed to the tables.

Count `jdk.ExecutionSample` events with an `io.evitadb` frame and attribute each to the first
such frame outside the performance package, walking from leaf to root. This can include work in
library callees. The percentages describe sampled stacks, with no adjustment for sampling bias.

- **Writes** (513 samples). `Wtf8.classify` accounted for 26.3% and
  `FrontCodedStringColumn.decodeRangeToFlatCore` for 16.2%. Counting a method anywhere in the
  stack instead, 84.0% included `FulltextIndex.updateSurfaceForms`. This includes the underlying
  tree operations. It does not imply that changing the field list alone can save 84% of CPU.
  Investigate the cost of deleting and reinserting adjacent encoded keys. Any change to that
  shared tree needs tests for splits, rollback and reload plus a non-fulltext control.
- **Ranked fragments** (380 samples). `FrontCodedStringColumn.decodeAtBytes` accounted for 16.8%,
  `FulltextTermHeap.canOffer` for 14.2% and `Wtf8.appendDecoded` for 10.8%. A follow-up should
  vary vocabulary size and prefix breadth and check result identities before tuning candidate
  selection. The measurements here leave ranking and expansion behavior unchanged.
