# Follow-up experiments on fulltext writes and queries

In the [initial measurements](surface-form-measurements.md), two slow iterations had a large
effect on the mean. Many sampled stacks also passed through the surface dictionary, leaving
open which operation mattered. These follow-up
experiments separate the cost of replacing a count, analyzing a removal and re-encoding a leaf.
The query experiments measure candidate selection and reference scoring separately.

**Main result.** For the two-field add/remove workload, C → G reduced mean time by 61.4% on
articles and 58.7% on products. Allocation fell by 50.8% and 48.0% respectively. For references,
C → J reduced mean ranked query time by 74% with one or two shared brands and by 20.6% with
1,000 brands. These results describe the fixtures below. Each comparison includes both the
baseline and candidate in the same series. Do not add percentages from different comparisons.

## How to read the results

JMH 1.37 ran on OpenJDK 21.0.13.1 on an AMD Ryzen AI 9 HX 370. The launcher and its children
were restricted to CPUs 0–3. One benchmark ran at a time with one worker and the GC profiler.
Builds, test runs, data preparation and JFR recordings were kept out of the timed runs. Other system
activity could still affect the timings. All measurements here use **average time**. The first
report used sample time for queries, so compare query results within this report only.

Each letter in a sequence denotes a separate JVM. Each block contains one run of each variant.
Each main series uses four forks per variant with six one-second warmup iterations and ten
one-second measurement iterations per fork.
The three non-fulltext controls use five warmup and eight measurement iterations, each one second.
The four-variant series rotates each variant through all four positions. Each ordered pair of
variants occurs once as neighbours within the four blocks. Three-variant series balance the mean
position of each variant. Two-variant series balance which variant goes first in a pair. This
reduces exposure to a gradual drift in machine speed. An interruption can still affect a single run.

The [iteration data](fulltext-follow-up-iterations.csv) cover 1,712 measured iterations across
176 forked JVMs. Each row gives the elapsed microseconds and
`gc.alloc.rate.norm` in bytes per operation. Compute one arithmetic mean per run, then average
the run means for each variant. Deltas use `100 × (after / before − 1)` on unrounded measurements.
Treat each fork as a replicate. Iterations share JVM state. We also report the change in the median
of fork means and the number of blocks favouring the new variant. With four forks per variant
these are descriptive comparisons. No iterations were dropped. Allocation measures the volume
of objects allocated, including memory subsequently reclaimed by GC.
The two time columns are means. A negative delta is a reduction.

## Comparing revisions

Each letter describes an isolated engine variant. Several changes share a Git branch. Only the
files named below change between the measured variants. The benchmark fixtures are common to
both sides of each comparison. The table identifies the commits for retained variants. F and K are
exploratory variants described here for context. Their source snapshots are not part of this PR.

| Arm | Start from | Engine change |
| --- | --- | --- |
| A | `79d482a21d` | Before the original two spelling optimizations |
| C | `f21e225136` | Previous PR head, including both optimizations |
| D | C | `FulltextIndex` and `TransactionalBucketBPlusTree` from `5cba71773a` |
| E | D | `FulltextIndex` from `1114bde97d` |
| G | E | `FrontCodedStringColumn` from `96204ced63` |
| Q | C | `FulltextTermHeap` and `FulltextTermExpansion` from `d26e2a9cc8` |
| F | C | Discarded next-slot prediction, described below |
| J | C | `FulltextPhaseOneScorer` and `ReferenceOwnerFulltextScoreAccessor` from `f0ee31dd8d` |
| K | J | Discarded direct bitmap return, described below |
| L | J | Single-scope loop in `HavingTranslatorHelper` from `e66263631a` |

## Document writes

The [first experiment](surface-form-measurements.md) describes the input, analyzers and operation.
Each catalog was rebuilt from a working copy with 10,000 entities from a single collection.
One thousand nonblank documents populate an in-memory index, and another 64 are added and
removed in the same order in every invocation. JMH divides by 64 to report one two-field document
cycle. Input selection uses seed 42. The catalog is closed before warmup. These numbers exclude
transactions, durable writes and extraction of source data. They cannot predict import throughput
or retained heap. The production-derived documents and query files are private.

### D. Replace the count for a spelling that keeps the same key

The sole owner of a spelling lives in the suffix of its key. Its count lives in a separate
long column. When only that count changed, the old code deleted and reinserted the same key.
Each operation decoded and re-encoded the leaf's compressed string column. Removing the first key
could also update a parent or trigger rebalancing.

The new code requires a positive remaining count and equality of the old and new encoded keys.
It looks up the existing slot and writes its payload through the tree's writable record column.
This leaves the key, bucket count and neighbouring keys alone. A missing key is an invariant
violation. The tree marks the leaf dirty for the next page emission. A transactional writer copies
the record column on first write, while warm-up rollback uses the existing leaf memento. Both
a change of owner list and deletion of the last reference still take the structural path.

The regression cases exercise a previously flushed spelling whose count changes twice, a
multi-leaf tree with updates visible only to the new committed version, and a warm-up rollback
mixing an insertion and replacements. The existing randomized surface model checks the separate
question of whether the right owners and counts survive document churn and retirement.

### E. Skip work used only when adding a document

Removal needs the set of terms and their surface pairs but consumes neither posting impacts nor
the new display spelling. Keep one map of distinct terms across all elements and skip frequency
arrays, impact arrays and materialization of the display substring. Additions still compute the
highest impact across elements. The regression test removes an array with duplicate terms and
accent variants while another document still contributes one of the spellings. The dictionary
must retain the original display until the last reference disappears.

The direct map can visit colliding term keys in a different deletion order. This can affect
physical page layout after a rebalance. It does not change the required set of postings or the
dictionary's sorted iteration order. This experiment measures the combined add/remove cycle.
It does not isolate a possible small cost of the new branch on add-only workloads.
The longer A → C comparison supports the original allocation conclusion. Both mean times moved
by less than 0.4%, with gains and losses across blocks. For C → D all eight blocks improved,
including a 42.5% time reduction in the least favourable block. D → E saved about 19 KB per CMS
cycle and 9.5 KB per shop cycle. The shop time differences ranged from a 7.7% improvement to
an 11.8% regression, so the case for E rests on lower allocation.

| Series | JVM order | Before → after | µs/op before | µs/op after | Δ mean | Δ median | Faster blocks | B/op before → after | Δ bytes |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| cms | ACEDCDAEDECAEADC | A → C | 4058.59 | 4071.83 | +0.3% | +0.3% | 1/4 | 2275590 → 2235747 | -1.8% |
| cms | ACEDCDAEDECAEADC | C → D | 4071.83 | 2064.18 | -49.3% | -47.5% | 4/4 | 2235747 → 1118210 | -50.0% |
| cms | ACEDCDAEDECAEADC | D → E | 2064.18 | 2009.63 | -2.6% | -3.5% | 4/4 | 1118210 → 1099451 | -1.7% |
| shop | EADCDECACDAEACED | A → C | 1776.82 | 1772.17 | -0.3% | +0.5% | 3/4 | 1226714 → 1203467 | -1.9% |
| shop | EADCDECACDAEACED | C → D | 1772.17 | 949.420 | -46.4% | -46.8% | 4/4 | 1203467 → 634409 | -47.3% |
| shop | EADCDECACDAEACED | D → E | 949.420 | 948.123 | -0.1% | -3.3% | 3/4 | 634409 → 624878 | -1.5% |

### G. Reuse classification of unchanged string keys

A leaf stores strings as a sequence of shared prefixes and suffixes. Two flags control whether
the search can rely on byte order and whether decoding must preserve unpaired UTF-16 surrogates.
Previously, each splice scanned every reconstructed key to compute those flags, even on a leaf
holding only ordinary BMP text.

Insertion preserves every old key. Combine the two existing flags with a classification of the
**whole new key**. Removal cannot introduce either exceptional case. When the old leaf contained
neither, both flags are already known. Otherwise classify the remaining live bytes. Range copies
and bulk loads classify the newly assembled bytes once. Every key ends on a complete WTF-8 sequence,
so concatenating complete keys cannot manufacture a surrogate sequence. Scanning only front-coded
suffixes would be unsafe because a shared prefix can end in the middle of a sequence.

The test moves a lone surrogate and a supplementary character between leaves and removes them
separately. It checks lookup, exact decoding and both flags. The spike exercises the same column
in a unique string tree outside fulltext. It maintains 16,384 fixed keys and inserts then removes
one temporary key in a shuffled gap. Setup and teardown traverse every original key and payload.
The three patterns use ASCII, multilingual BMP and a mix of supplementary characters, control
codes and a private-use BMP character.

The three-way reruns compare C, E and G within the same blocks. E → G isolates the change
to character classification. C → G measures the three write optimizations together, directly.
Every comparison favoured G on both corpora. Classification saved time while leaving allocation
almost unchanged. The large drop in bytes per cycle comes primarily from replacing counts.

| Series | JVM order | Before → after | µs/op before | µs/op after | Δ mean | Δ median | Faster blocks | B/op before → after | Δ bytes |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| cmsflags | CGEEGCGCEECG | E → G | 1983.53 | 1491.66 | -24.8% | -24.6% | 4/4 | 1099475 → 1099448 | 0.0% |
| cmsflags | CGEEGCGCEECG | C → G | 3865.66 | 1491.66 | -61.4% | -61.1% | 4/4 | 2235744 → 1099448 | -50.8% |
| shopflags | ECGGCEEGCCGE | E → G | 937.574 | 725.276 | -22.6% | -22.8% | 4/4 | 625671 → 625621 | 0.0% |
| shopflags | ECGGCEEGCCGE | C → G | 1754.47 | 725.276 | -58.7% | -58.8% | 4/4 | 1203467 → 625621 | -48.0% |
| ascii | EGGEGEEG | E → G | 8.830 | 5.984 | -32.2% | -31.9% | 4/4 | 2916 → 2900 | -0.6% |
| bmp | EGGEGEEG | E → G | 10.665 | 6.445 | -39.6% | -37.1% | 4/4 | 3946 → 3936 | -0.2% |
| extra | EGGEGEEG | E → G | 10.646 | 7.676 | -27.9% | -19.2% | 4/4 | 4759 → 4758 | 0.0% |

## Ranked queries

### F and J. Project a target score onto a run of owners

`ReferenceOwnerFulltextScoreAccessor` receives a sorted array of candidate IDs. A brand with
10,000 products used to cause 10,000 independent binary searches in that array. The first
experiment (F) checked the expected next slot and used the original full binary search for every
mismatch. It advanced to the slot after a match or to the insertion position after a miss.
A single brand benefited, but two interleaved brands defeated that prediction. Three of the four
interleaved comparisons were slower. F is included as a discarded experiment.

J reuses the scorer's existing galloping search. The first owner of a target uses a binary search.
Subsequent lookups start from the previous position and grow their search interval exponentially
before searching within it. A match advances the cursor, a miss leaves it at the insertion point.
If the new owner could be in the portion already skipped, the lookup starts over with a full
binary search. This matters when an unsigned bitmap iterator visits positive owners before
negative owners. The cursor resets between targets.

`ReferenceFanOutBenchmark.ranked` prepares 10,000 matching products, a stronger single match
and a nonmatch. It checks the count and first-page IDs before warmup. The control assigns
alternate products to two equal-strength brands. The sparse case distributes owners round-robin
across 1,000 brands, leaving ten owners per brand. Each experiment measures its own baseline
with the same benchmark code on both sides. The fixture for J generalized the original one- and
two-brand setup for arbitrary counts. Validation and the timed query are the same.

The functional test checks both signs, a filtered gap, overlap, an unrelated product and the
smaller candidate array used for explanations. All scores must match an independent
membership-based expectation.

### K. Reuse an existing set of owners (discarded)

A separate ten-iteration JFR run on the 1,000-brand case showed repeated work in the owner
lookup. For a single entity scope the lookup often resolves to exactly one partition. The scorer
needs only an iterator over that partition's owners. In this case it can use the existing bitmap
directly, skipping stream construction, a temporary array and a wrapper per matched target.
An absent partition contributes no owners. Multiple partitions, groups and multiple scopes
retain the bitmap union logic. The test exercises a target with overlapping representative
partitions and a second matching target with no owners under both query plans.

The lookup series repeats the 1,000-brand case with J as its baseline. The single series
checks the one-brand case. Neither series includes profiling overhead beyond JMH's GC profiler.

K reduced allocation by 15.3% with 1,000 brands, but was slower in all four single-brand pairs.
One slow fork amplified the mean regression. Its first seven iterations took approximately
231–292 µs/op. Even the median of fork means rose by 12.8%. We rejected K.

### L. Resolve one scope directly and keep the original bitmap representation

L fills the same array of Roaring bitmaps as J with a loop when resolving one entity scope.
It keeps the original logic for empty sets, merging multiple partitions and wrapping the result.
This avoids building nested streams for each target without changing the types the scoring
loop sees. The one and many series repeat the one- and 1,000-brand cases against fresh J runs.

With 1,000 brands, L saved 13.0% of mean time and 15.1% of allocated bytes compared to J.
All four comparisons improved. With one brand the mean and median times changed by less
than 1%. This comparison supports the change for many targets. It does not resolve a
sub-percent difference with one target.

### Q. Avoid comparing every candidate to every retained string

The prefix and typo collector already computes a String-compatible hash for the exact-term
exclusion probe. The bounded heap already stores each retained term's hash. Comparing these
integers first avoids most character comparisons during duplicate detection. Equal hashes
still require comparing the characters. When the heap is full, reject a candidate that cannot
beat its worst entry before scanning for duplicates. This is safe because the same stem in
the same field always has the same frequency. Improving a retained distance strictly beats
that entry and therefore also beats the worst one.

Tests cover distinct stems with equal hashes and the distance, frequency and lexical cutoffs.
For thousands of unique terms, the borrowed-character check must agree with actually offering
the frozen string. The ranked query workload uses the first 64 entries of the fragments cohort
on each catalog. Query text is reused in sequence, formula caching is disabled and the page holds
20 entity references. For each query, compare total hits and the first-page hash across forks
and variants. Matching these values does not prove that lower pages or every score agree.

CMS mean time fell 10.3% with an improvement in all four comparisons. The first shop series
had one slow Q fork (478 µs/op) and a 4.7% higher mean. Repeating in the opposite order gave
two slow C forks (510 and 665 µs/op) and a 22.3% lower mean. Both series are retained. Across
all eight shop pairs, Q was faster in seven. The pooled median of fork means moved from 385 to
376 µs/op (−2.3%). This supports a small typical benefit on the shop sample. The magnitude of
the mean effect is unreliable. Counts and first-page hashes agreed for every query across all
forks of each catalog.

| Series | JVM order | Before → after | µs/op before | µs/op after | Δ mean | Δ median | Faster blocks | B/op before → after | Δ bytes |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| fan | CFFCFCCF | C → F | 419.938 | 104.479 | -75.1% | -75.1% | 4/4 | 259425 → 258920 | -0.2% |
| inter | FCCFCFFC | C → F | 458.940 | 467.153 | +1.8% | +4.8% | 1/4 | 261986 → 262066 | 0.0% |
| dense | CJJCJCCJ | C → J | 425.931 | 110.782 | -74.0% | -74.0% | 4/4 | 259457 → 258797 | -0.3% |
| alternating | JCCJCJJC | C → J | 456.443 | 117.598 | -74.2% | -74.2% | 4/4 | 261939 → 261445 | -0.2% |
| sparse | CJJCJCCJ | C → J | 1527.78 | 1212.53 | -20.6% | -20.6% | 4/4 | 4195930 → 4207219 | +0.3% |
| lookup | JKKJKJJK | J → K | 1326.01 | 1355.81 | +2.2% | -5.3% | 3/4 | 4195737 → 3554536 | -15.3% |
| single | KJJKJKKJ | J → K | 115.640 | 151.407 | +30.9% | +12.8% | 0/4 | 258607 → 257214 | -0.5% |
| one | JLLJLJJL | J → L | 112.133 | 111.126 | -0.9% | -0.4% | 1/4 | 258861 → 257411 | -0.6% |
| many | LJJLJLLJ | J → L | 1218.80 | 1060.43 | -13.0% | -12.2% | 4/4 | 4195479 → 3560492 | -15.1% |
| queries | CQQCQCCQ | C → Q | 1161.67 | 1042.42 | -10.3% | -9.2% | 4/4 | 415835 → 417591 | +0.4% |
| shopq | QCCQCQQC | C → Q | 376.942 | 394.702 | +4.7% | -2.3% | 3/4 | 227238 → 226272 | -0.4% |
| repeatq | CQQCQCCQ | C → Q | 488.123 | 379.508 | -22.3% | -15.0% | 4/4 | 227263 → 226477 | -0.3% |

## Repeating the experiments

The [build and launcher instructions](surface-form-measurements.md#reproduction-protocol) apply
here too. Build each engine separately using the final benchmark fixtures. In particular use the
same version of `ReferenceFanOutBenchmark` for both sides of any comparison, including the
`matchingBrands` parameter. When building historical revisions, copy only the benchmark sources
from this PR into the performance module before packaging. The recorded runs used the reactor
classpath with the changed engine classes compiled separately by `javac` and placed first.
No local untracked spikes are needed. To repeat a sequence, run one fresh invocation for every
letter in the table from left to right with a distinct result file.

Use `-bm avgt -f 1 -t 1 -wi 6 -w 1s -i 10 -r 1s -prof gc -foe true` and these selectors.
For the three non-fulltext spike series substitute `-wi 5 -i 8`.

| Series | JMH selector and parameters |
| --- | --- |
| cms, cmsflags | `FulltextDocumentWriteBenchmark` with `-p entityType=article -p titleField=title -p bodyField=body -p documents=1000` |
| shop, shopflags | Same with `-p entityType=Product -p titleField=name -p bodyField=description -p documents=1000` |
| queries, shopq, repeatq | `TextMatchesQueryBenchmark.textMatchesByRelevanceText$` with the corresponding entity type, `-p queryFile="$FILE" -p cohort=fragments -p poolSize=64 -p tokenCount=1 -p frequencyClass=RARE -p minLengthTwoTypos=8` |
| fan, dense, single, one | `ReferenceFanOutBenchmark.ranked$` with `-p owners=10000 -p matchingBrands=1` |
| inter, alternating | Same with `-p owners=10000 -p matchingBrands=2` |
| sparse, lookup, many | Same with `-p owners=10000 -p matchingBrands=1000` |
| ascii, bmp, extra | `FrontCodedUpdateBenchmark` with `-p pattern=ASCII`, `BMP` or `SUPPLEMENTARY` respectively |

The first three rows also require `-p storageDirectory="$STORAGE" -p catalogName=sample -p locale=cs`.
Use a disposable catalog copy even for read-only access. Query file mode ignores the token count
and frequency class. For each query, compare the emitted total and ordered page hash at the same
input position. The non-fulltext spike reports nanoseconds in JMH, converted to microseconds in
the tables and CSV.

For example, to reproduce J in a disposable build directory at C, take just the scorer and
accessor from the J commit and use the benchmark source in that commit. The triple comparison
of C, E and G requires just the production changes listed in the table for each variant.
Keep all other classes fixed. For the discarded F variant start each target at slot zero.
On an unexpected owner use a full binary search, retain its insertion point on a miss and
increment the slot after a match. For K return the sole partition bitmap directly when there
is just one partition in a single non-group scope. This changes the type consumed by the
scorer. The measurements do not identify the cause of the slower single-brand results.
