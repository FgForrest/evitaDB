# Upstream Sync Ledger

This module vendors a subset of [RoaringBitmap](https://github.com/RoaringBitmap/RoaringBitmap)
(Apache-2.0). This file is the **single source of truth** for which upstream commit our
sources correspond to and which upstream changes have been reviewed and (where relevant)
incorporated. Update it on every sync — see the `roaring-bitmap-sync` skill for the procedure.

## Coordinates

| Field | Value |
|---|---|
| Upstream repo | https://github.com/RoaringBitmap/RoaringBitmap |
| Upstream default branch | `master` |
| **Base commit** (fork point our sources derive from) | `952f8ce7aef1510eff07a3f325a5f8093151d993` — release **v1.6.12** (2026-02-26) |
| **Reviewed through** (last `master` commit inspected) | `73de003a` — #971, `AGENTS.md` (2026-12-22), two editorial commits past release `1.7.2` (`1db22a19`, #969, 2026-12-21). |
| Unmerged changes reviewed separately | [PR #885](https://github.com/RoaringBitmap/RoaringBitmap/pull/885), optimization commits `241c1a44..164e36c1`. See [the port notes](#persistent-bitmap-optimizations-from-pr-885). |
| Vendored via fork | github.com/novoj/RoaringBitmap @ `f27cd538` (= v1.6.12 + CopyOnWriteRoaringBitmapV2 prototype) |

> The **base commit** is the upstream point our vendored `.java` sources branched from. The
> **reviewed-through commit** is how far up `master` we have walked and triaged. When the two
> differ, every commit between them has a disposition row below. After a sync that incorporates
> all relevant changes, advance "reviewed through" to the new tip.

## Vendored-subset exclusions

Upstream changes confined to these are **never applicable** (skip without further analysis):

- `org.roaringbitmap.buffer.*` — Mutable/Immutable/Mappeable/CopyOnWriteRoaringBitmap (not vendored).
- `org.roaringbitmap.insights.*` — bitmap insights (not vendored).
- `FrozenRoaringBitmap`, `FastRankRoaringBitmap`, `RangeBitmap`, `RoaringBitSet`, `RoaringBitmapPrivate` — not vendored.
- `longlong/Roaring64NavigableMap` — **not vendored**. Our 64-bit class
  `PersistentLongRoaringBitmap` derives from the ART-based `Roaring64Bitmap`, **not** from
  `Roaring64NavigableMap`. The two share no internal machinery; NavigableMap-only fixes
  (its `sortedHighs` / `firstHighNotValid` / `ensureCumulatives` / `ensureOne` cumulative-high
  cache) do not apply.
- **Members deleted here because nothing called them** — an upstream change to one of them is N/A, and their
  absence is not a botched port:
  - `longlong/RoaringIntPacking.unsignedComparator()`, `compareUnsigned(int, int)`, `toUnsignedString(long)` —
    deleted in Review 5 instead of taking #905's delegation to the JDK.
  - `RoaringArray.append(RoaringArray)` — removed as defect E10 (see "Local defect fixes").
  - `BitmapContainer.numberOfRunsLowerBound(int)`, `numberOfRunsAdjustment()`, `art/Node.sortSmallByteArray`,
    `longlong/IntegerUtil.fromBDBytes`, `longlong/LongUtils.fromBDBytes` — lost their last caller to #917, #966 and
    #967 in Review 6. Upstream keeps them.
- Build/release/docs files: `gradle.properties`, `build.gradle.kts`, `README.md`, `AGENTS.md`,
  `jmh/`, `fuzz-tests/`, `examples/`, `bsi/`, benchmarks.

## Class name mapping (upstream → vendored)

| upstream | vendored |
|---|---|
| `org.roaringbitmap.RoaringBitmap` (+ folded `CopyOnWriteRoaringBitmapV2`) | `io.evitadb.roaringbitmap.PersistentRoaringBitmap` |
| `org.roaringbitmap.longlong.Roaring64Bitmap` | `io.evitadb.roaringbitmap.`**`PersistentLongRoaringBitmap`** (moved up to root — see reshaping) |
| `org.roaringbitmap.*` (everything else kept) | `io.evitadb.roaringbitmap.*` (package rename only) |
| `org.roaringbitmap.longlong.*` (internal 64-bit support) | `io.evitadb.roaringbitmap.longlong.*` (kept, but package **not exported**) |
| `org.roaringbitmap.art.*` | `io.evitadb.roaringbitmap.art.*` (kept, package **not exported**) |

## JPMS encapsulation reshaping (evita-specific divergence — preserve on re-sync)

The module exports **only** `io.evitadb.roaringbitmap`. To make that package the logical public
API surface without scattering the densely package-private-coupled core, the following evitaDB
modifications were applied. When replaying upstream changes, **keep** these:

- **`ArraysShim` dropped.** Upstream's JDK8 shim was replaced by native `java.util.Arrays.equals`/
  `Arrays.mismatch` (available on the release-17 target). If upstream touches `ArraysShim`, map the
  call to `java.util.Arrays`.
- **64-bit API hoisted to root.** `PersistentLongRoaringBitmap` and the 64-bit API interfaces
  (`LongIterator`, `PeekableLongIterator`, `LongConsumer`, `ImmutableLongBitmapDataProvider`,
  `LongBitmapDataProvider`) live in `io.evitadb.roaringbitmap`, not `longlong`. Upstream changes to
  `Roaring64Bitmap` land in root `PersistentLongRoaringBitmap.java`; changes to the remaining
  `longlong` support classes (`HighLowContainer`, `LongUtils`, `IntegerUtil`, `ContainerWithIndex`,
  `LongConsumerRelativeRangeAdapter`, `RoaringIntPacking`) stay in the (non-exported) `longlong` pkg.
- **Visibility demotions.** Root classes that are neither public API nor referenced cross-package
  were demoted `public` → package-private (e.g. `RoaringArray`, the batch-iterator impls, appenders,
  `ContainerPointer`, adapters). `RoaringIntPacking` was *promoted* to `public` (test-only helper in
  the hidden `longlong` pkg). If an upstream edit re-adds `public` to a demoted class, re-drop it.
- **`TestRoaring64Bitmap` lives in the root test package** (white-box test follows its class to root).
- **Still public-but-internal (TODO Part 2):** the `Container` hierarchy, `Util`, `CharIterator`,
  `PeekableCharIterator`, plus `FastAggregation`/`BitSetUtil`/the iterator flyweights remain `public`
  in the exported package. Hiding them needs either relocation into a non-exported `internal` pkg
  (with member promotion) or confirmation they're unused by evita; deferred to the Part 2 migration.

## Local API additions (evita divergence — preserve on re-sync)

Two **additive** methods that exist only in this fork. Both were introduced for `RangeCountKernel`
(`evita_engine`, issue #1546), whose shape is thousands of tiny operands scanned together; both are
widenings of an existing contract rather than new exposure of container internals, so neither moves
the `Container`/`RoaringArray` encapsulation boundary the module is built around. On a re-sync,
**re-apply them** — upstream has no counterpart and will never conflict semantically, only textually.

### `BatchIterator.nextBatch(int[] buffer, int offset, int length)`

Upstream `BatchIterator` fills a whole caller-owned array from index `0`. The bounded form lets many
iterators share one arena array, each owning a fixed slice, instead of each allocating a buffer of
its own — at k = 7,602 operands averaging 3.8 values each, per-iterator buffers are ~240 KB of
short-lived 32-byte arrays per query, and scattering them defeats the locality of every pass over
the cursors.

- `BatchIterator.nextBatch(int[])` became a `default` delegating to the bounded form; every existing
  call site is unchanged.
- `RoaringBatchIterator` implements the bounded form and no longer declares the one-argument one.
- `ContainerBatchIterator.next(int key, int[] buffer, int offset)` gained a `limit` parameter the
  same way — `next(key, buffer, offset, limit)` is now the abstract method, the two shorter forms are
  defaults. `ArrayBatchIterator`, `BitmapBatchIterator` and `RunBatchIterator` read `limit` where
  they read `buffer.length` before. **That substitution is the whole change in those three classes**;
  an upstream diff touching their fill loops maps onto it directly.

### `RoaringBitmapWriter.addChunk(char key, long[] words, int fromWord, int toWord)`

Hands one whole 65,536-value chunk to the writer as the caller's own word bitmap. A caller that
already holds a chunk as `long[1024]` would otherwise decompose it into ints only for
`ConstantMemoryContainerAppender.add(int)` to set the very same bits again in its own word buffer of
exactly that layout — a round trip of one `numberOfTrailingZeros` plus one masked OR per set id.

- Declared as a `default` on `RoaringBitmapWriter` that loops `add(int)`, so `ContainerAppender` and
  any future implementation inherit correct behaviour with no work.
- Overridden in `ConstantMemoryContainerAppender` as a word-wise OR into its buffer. Its out-of-order
  key branch calls `RoaringBitmapWriter.super.addChunk(...)` rather than repeating the decompose loop,
  so the two are one implementation and cannot drift apart across a re-sync. It ORs rather than copies
  so a chunk handed over this way may be mixed with `add(int)` calls carrying the same key.

**Not applicable upstream.** Both are shaped by evitaDB's own call site; neither is a fix to anything
upstream does wrong, so there is nothing to report or contribute.

### Where a botched re-apply gets caught

Both additions are pinned by tests in this module, so a re-sync that reapplies them slightly wrong
fails here rather than somewhere downstream in `evita_engine`:

- `TestRoaringBitmapWriter#addChunkHonoursItsWordRange`, `#addChunkBelowTheCurrentKeyStillLands`,
  `#addChunkMergesWithSingleValueAddsOnTheSameKey` — run against every writer configuration, so they
  cover the interface default and the constant-memory override together.
- `RoaringBitmapBatchIteratorTest#testBoundedNextBatchHonoursOffsetAndLength`,
  `#testBoundedNextBatchTruncatesInsideARunContainer` — the bound holding across a container crossing
  and inside a single run, which is where `limit` replaced `buffer.length`.

## Computation kernels (evita-only files — preserve on re-sync)

Upstream has no counterpart to any of the following; they are evitaDB's own and must survive every sync.

- **`io/evitadb/roaringbitmap/kernel/`** (package deliberately **not** exported) — the word- and value-level
  loops the container operators run on, behind an interface with two implementations. `BitmapKernels` /
  `ScalarBitmapKernels` / `VectorBitmapKernels` are the 1024-word kernels (population counts, the four
  boolean operations, fused variants that store and count in one pass, and the five `extract*` kernels that
  decode set bits into a value list); `ArrayKernels` / `ScalarArrayKernels` are the sorted-`char[]` merge,
  scalar only so far; `VectorKernels` is the holder that picks an implementation once per JVM and records
  why.
- **`io/evitadb/roaringbitmap/RoaringKernels.java`** (exported) — one method, `vectorKernelsSummary()`,
  through which evitaDB's engine reads that decision and logs it at startup. It exists because the kernel
  package is not exported and this module has (and must keep) no logging dependency.
- **`module-info.java`** gains `requires static jdk.incubator.vector` (optional at run time — the incubating
  Vector API is never in the default root set, so a launcher without `--add-modules jdk.incubator.vector`
  runs the scalar kernels) and `requires java.management` (the provider reads the JVM's own command line to
  see whether an optimizing JIT is available).
- **`ScalarArrayKernels` delegates to the public `Util.unsignedIntersect2by2` dispatcher** (galloping or merge by
  the operands' sizes) rather than to the package-private merge, so no visibility of `Util` had to change for the
  sparse-container seam.

**What this means when replaying an upstream change.** `BitmapContainer`'s `and` / `andCardinality` / `andNot`
/ `iand` / `iandNot` / `or` / `ior` / `xor` / `ixor` / `rank` / `validate` / `computeCardinality` /
`fillLeastSignificant16bits`, and `Util`'s `cardinalityInBitmapRange` / `fillArray` / `fillArrayAND` /
`fillArrayANDNOT` / `fillArrayXOR`, no longer hold their loops inline — they call `VectorKernels.BITMAP`. An
upstream edit to one of those loops therefore lands in `ScalarBitmapKernels` (the reference implementation,
whose loops are those loops) **and** in `VectorBitmapKernels`, not in the container or in `Util`. An upstream
edit to the surrounding logic — a demotion threshold, a `RunContainer.full()` promotion, a lazy-cardinality
branch, the length check `fillArrayAND` throws on — still lands where it always did.

**The extraction kernels are density-gated, and every kernel signature carrying a trailing `cardinality` is
evita's.** `extract` (both forms), `extractAndNot` and `extractXor` have a second overload taking the
population count the caller already knows; `VectorBitmapKernels` skips empty blocks only up to
`SPARSE_EXTRACTION_BOUND` (512) and runs the scalar walk above it, because the skip was measured at 1.2x the
scalar walk with 256 values set and 0.50x with 1024. `Util.fillArray` / `fillArrayANDNOT` / `fillArrayXOR`
mirror the overload, `BitmapContainer`'s demotion sites and `fillLeastSignificant16bits` and
`ArrayContainer.loadData` pass the count they hold, and the hint-less forms keep the unconditional skip for
the caller that cannot count (a lazy container). An upstream edit to any of those call sites lands on
whichever overload the site already uses; the hint never changes the values written.

**Four vector kernels are deliberately delegated to the scalar ones.** `VectorBitmapKernels`'
`andCardinality` / `orCardinality` / `xorCardinality` / `andNotCardinality` call `ScalarBitmapKernels`,
because JMH measured the lane version at 0.83-0.90x of the auto-vectorized scalar reduction. They are
delegations rather than deletions so the measurement stays next to the code it condemns; re-vectorizing one
needs a new measurement, not a revert. `BitmapContainer.or` is one behavioural divergence
to keep in mind while diffing: upstream clones and unions in place, the vendored copy unions straight into a
fresh container in a single pass, with the same `RunContainer.full()` promotion at the end.

Correctness of the vector implementations is pinned two ways: `VectorKernels` self-tests every kernel against
its scalar twin at class-init and falls back on any mismatch, and `VectorKernelsDifferentialTest` /
`VectorArrayKernelsDifferentialTest` compare the two directly across densities, seeds, word-boundary and
lane-boundary bit placements, randomly drawn ranges, and value-list lengths either side of a vector block. The
module's surefire runs the whole suite twice — once as the JVM offers it, once with
`-Devita.roaring.vector=false` — so both implementations are exercised by every vendored test, not only by the
kernel tests.

`LazyArrayUnionTest` sits outside that pairing on purpose, because what it protects is the container
behaviour described in the next section rather than either kernel implementation; it runs on whichever one
the provider selected, in both surefire executions.

## Container hash codes (upstream's since Review 6; the placement differs)

`ContainerHash` is upstream's class from #954: a multilinear hash over the chunk's canonical bitset form, so the three
encodings of one set hash alike. It replaced a function of this fork that fixed the same three defects in another way.
Differences to keep on a re-sync:

- the class is package-private and has no `CharBuffer` / `LongBuffer` overloads, whose containers are not vendored;
- `hashEntry` and the SplitMix64 finalizer live in the non-exported `longlong/LongUtils`, because `HighLowContainer`
  needs them from another package;
- `hashBitmap` does not cap the length at 1,024 words, since a bitmap container here never wraps a longer array.

`ContainerHashCodeTest` checks each encoding against words materialized the slow way, the formula against an inline copy
and against values computed outside Java, and the three former defects as regressions.

**What was deliberately NOT changed: `Container.equals` is still not transitive.** `RunContainer.equals`
answers against any `Container`, while `ArrayContainer` and `BitmapContainer` know only their own type and
`RunContainer` — so `Array == Run` and `Run == Bitmap` while `Array != Bitmap`. No public API path reaches it
(a chunk's encoding is decided by its cardinality, so an array and a bitmap never hold the same set; `remove`,
`and`, `andNot`, `xor` and `FastAggregation.naive_or` were all checked and demote correctly), and the hash
agrees across all three encodings regardless. `ContainerHashCodeTest.KnownEqualsAsymmetry` records the state so
that the fixed hash is not read as evidence that container equality is sound.

## Sparse lazy union (evita-specific divergence — preserve on re-sync)

`PersistentRoaringBitmap.naivelazyor` promoted the accumulator's chunk to a `BitmapContainer` on the **first**
shared key, whatever the two cardinalities were; upstream still does. The vendored copy keeps two sparse chunks
sparse while their combined cardinality fits `PersistentRoaringBitmap.LAZY_ARRAY_UNION_BOUND`, merging them as
value lists through `ArrayContainer.ior(ArrayContainer)` and leaving the cardinality **known** rather than
lazy. This is CRoaring's `ARRAY_LAZY_LOWERBOUND` branch (`src/containers/mixed_union.c`), which the Java port
never reached from a multi-way union (the container-level `ArrayContainer.lazyor` carries the same branch with
`ARRAY_LAZY_LOWERBOUND = 1024`, but `naivelazyor` promoted the accumulator before merging, so it was bypassed); the
bound on the multi-way path is lower because the Java `ior` copies the accumulator on every fold, which makes the
array fold quadratic in the number of inputs — the input-count guard in `FastAggregation.naive_or` is the other half.

The shape of the divergence, for a diff:

- `naivelazyor` gained a `(PersistentRoaringBitmap, boolean)` overload; the one-argument form delegates with
  the policy on and is what upstream's signature maps to.
- `lazyUnionInto` is the single place the policy lives, and it is reached from both `naivelazyor`'s own
  shared-key branch **and** `mergeBulk`'s `MERGE_LAZY_OR` branch, which finishes the same fold once the
  receiver runs out of keys. `MERGE_LAZY_OR_PROMOTE` is the same merge with the policy declined.
- `FastAggregation.naive_or(PersistentRoaringBitmap...)` declines the policy above
  `LAZY_ARRAY_UNION_MAX_INPUTS` inputs; the `Iterator` form cannot count its inputs and keeps it.
- `lazyor` (the non-promoting lazy union) has no such policy — it never promoted in the first place. Its suffix goes
  through `mergeBulk` too, with `MERGE_LAZY_OR_KEEP_TYPE` (upstream #924, Review 6).

`LazyArrayUnionTest` pins all of it, including that the policy does not change the answer and that a co-owned
accumulator is cloned before it is merged into.

## Array-to-bitmap scatter helpers (structural divergence only — the loops are upstream's)

`BitmapContainer`'s four array-operand write paths — `ilazyor(ArrayContainer)`, `ior(ArrayContainer)`,
`or(ArrayContainer)` and `loadData(ArrayContainer)` — set one bit per value with `bitmap[v >>> 6] |= 1L << v`
inside the value loop, exactly as upstream does. The vendored copy merely hoists that loop into two private
statics, `scatterInto` (no cardinality bookkeeping, used by `ilazyor` and `loadData`) and `scatterIntoCounting`
(returns the number of bits the writes newly set via upstream's `(before - after) >>> 63`, used by `ior` and
`or`), so the four sites share one loop. `loadData` merges its words with `|=` rather than assigning them, as
upstream's loop does. An upstream diff of the four methods therefore shows only the extracted call.

**A word-batched variant was measured and reverted; do not reintroduce it without a per-operation
measurement.** Accumulating the bits of the current word in a register and writing once per distinct word
measured 1.42x on a JMH *batch* replay of 300 operand pairs recorded from a production e-commerce catalog
(21.8 vs 31.0 ns per pair), and then cost 7.3 % on the catalog-wide facet summaries of the same catalog end to
end (19,178 → 20,577 ms on a quiet box; back to 19,372 ms with the per-value loop, with the fuse-first
intersection change from the same commit kept). The batch weights by value and its time is dominated by the
few long operands (mean 42 values, 81 % of values sharing a word with their predecessor, 5.35x fewer writes
overall); the engine weights by operation — `ilazyor(ArrayContainer)` is 92.7 % of all container operations —
and the median operation scatters four values that each sit in their own word, where the batched loop performs
the same writes plus a data-dependent branch per value. The decision record
`documentation/adr/2026-09-19-roaring-simd-kernels-and-lazy-union/` carries both measurements.

`ScatterAndFuseFirstIntersectionTest` pins the four methods differentially against inline per-value reference
loops, so the helpers cannot drift from upstream's semantics unnoticed.

## Fuse-first bitmap intersection (evita-specific divergence — preserve on re-sync)

Upstream decides the result container type *before* it writes anything: `and(BitmapContainer)`,
`iand(BitmapContainer)` and `iandNot(BitmapContainer)` run a cardinality-only pass over both operands, then
either write the words or extract the values. The vendored copy inverts that for three of the four
bitmap-by-bitmap paths — it runs the fused kernel first (which stores the words *and* returns their population
count in a single pass) and demotes afterwards, extracting out of the already-computed words with
`Util.fillArray` instead of the two-operand `fillArrayAND` / `fillArrayANDNOT`.

| method | policy here | why |
|---|---|---|
| `and(BitmapContainer)` | **fuse first** into a fresh container, demote after | 99.94 % of real intersections stay dense, so the count pass almost never saves the 8 KiB it is there to save |
| `iand(BitmapContainer)`, non-lazy branch | **fuse first** in place, demote after | same, and the words are overwritten either way |
| `iandNot(BitmapContainer)` | **fuse first** in place, demote after | the difference is written into the receiver either way, so an early count avoids no allocation at all |
| `andNot(BitmapContainer)` | **count first** (upstream's shape, unchanged) | 47.8 % of real differences demote, so here the count pass does save the allocation |

Measured on a replay of 300 bitmap-pair intersections recorded from a production e-commerce catalog: 246 ns
per pair for the two-pass form, 257 ns for count-then-fused, 152 ns scalar / 157 ns vector for the single
fused pass (1.6x). The census behind the density figures counted 85,050 of 85,100 real bitmap-by-bitmap
intersections staying dense.

Two consequences worth keeping in view on a re-sync:

- **`iand` and `iandNot` now overwrite the receiver even when they demote.** Upstream's sparse branch left the
  receiver's words intact because it read both operands to fill the array. Every call site replaces the
  receiver with the returned container (`PersistentRoaringBitmap#and` / `#andNot` call `copyIfShared` first,
  `PersistentLongRoaringBitmap` owns its containers outright), so this is within the in-place contract — but
  a future caller that reads the receiver after a demoting `iand` would now see the intersection, not the
  original.
- **`and(BitmapContainer)`'s inclusion-exclusion shortcut is gone.** It existed to skip the count pass for a
  pair whose sizes already proved the result dense (`|a ∩ b| >= |a| + |b| - 65536`); with no count pass left
  there is nothing for it to skip.

`ScatterAndFuseFirstIntersectionTest.BitmapIntersectionPolicy` pins the container type and the values on both sides of the
demotion threshold for all three; `TestBitmapContainer`'s intersection tests cover the same ground from the
upstream side.

## Local defect fixes (evita divergence — preserve on re-sync)

Defects found while auditing the vendored code (issue #1754) and fixed here. Unless a row says otherwise,
upstream `73de003a` carries the defective code, so a re-sync that takes upstream's version of one of these
methods brings the defect back; each pinning test fails on upstream's shape. When upstream fixes one, compare
the two fixes, keep whichever is stricter, and move the row to the sync log. Rows marked *copy-on-write only*
are defects of this fork's sharing layer: upstream's code is correct there, because nothing is shared, and
must not be taken over as-is.

| # | Where | Upstream at `73de003a` | Here | Pinned by |
|---|---|---|---|---|
| E8 | `PersistentRoaringBitmap.trim()` → `RoaringArray.trim()` (*copy-on-write only*) | `RoaringArray.trim()` calls `Container.trim()` on every container, which is right upstream; here it also replaced the backing arrays of containers flagged `shared`, an in-place write to a container other bitmaps (possibly published ones) still read | `RoaringArray.trim()` trims only its own key and value arrays; `PersistentRoaringBitmap.trim()` trims the containers of owned slots (no flag, or an index beyond `shared.length`) | `TrimSharedContainersTest`; upstream #882 fixed the same defect in its own `buffer/CopyOnWriteRoaringBitmap`, not in `RoaringArray.trim()`, so this row stays |
| E10 | `RoaringArray.append(RoaringArray)` (*copy-on-write only*) | appends another array's containers by reference, which is fine upstream; here it aliased containers without any shared flag, and nothing in production called it | removed. The remaining by-reference `append(sa, from, to)` documents that its caller owns the flags; its three callers (`appendTailWithSharing`, `appendLentRange`, `appendConsumedTail`) were audited. `RunContainer.valueslength` is package-private (was `private`), like `ArrayContainer.content` and `BitmapContainer.bitmap`, so the fuzz can compare backing arrays without reflection | `SharedContainerLockstepFuzzTest` (now also checks that distinct containers never share a backing array and that a co-owned container keeps its backing array across every step), `RoaringArrayTest` |
| E14 | `RunContainerCharRankIterator.advanceIfNeeded` | overrides the method #909 fixed in its superclass and still sets the in-run offset outright, so a target behind values already consumed moves the cursor back, returns those values again and lowers `peekNextRank()` | moves only forward, and the rank grows by exactly the values skipped. No evitaDB code reaches a rank iterator (`getCharRankIterator()` has no production caller); fixed because it is the sibling #909 missed | `AdvanceIfNeededNoRewindTest$RunRankIterator` |

## Sync log

### Review 1 — base v1.6.12 (`952f8ce7`) → `2863e96d`

8 upstream commits triaged. **No functional change incorporated**: the two code commits target
classes we dropped or paths we already satisfy.

| upstream | kind | touches | disposition |
|---|---|---|---|
| `423c1e8b` Preallocate container array when converting between bitmap types (#827) | code | `RoaringBitmap`, `buffer/*` | **No-op.** Behavioral optimization (hunk 3) pre-sizes the array in the `RoaringBitmap(ImmutableRoaringBitmap)` constructor — a dropped buffer conversion path. Hunks 1+2 route `bitmapOfRange` through a new package-private `RoaringBitmap(int)` ctor; our `bitmapOfRange` already pre-sizes via `new RoaringArray(hbLast-hbStart+1)` and `append()` grows `shared[]` per call. Nothing to port. |
| `408d6bfe` Release v1.6.13 | build | `gradle.properties` | N/A — no version file vendored. |
| `6a70976f` Fix minHigh, add synchronized on cache-writing (#829) | code | `Roaring64NavigableMap` (+ its tests) | **N/A.** Fix lives entirely in NavigableMap's cumulative-high cache (`minHigh`/`firstHighNotValid`/`ensureOne`). Our `PersistentLongRoaringBitmap` is ART-based and has none of it (verified by grep). |
| `560c6a01` Release v1.6.14 | build | `gradle.properties` | N/A. |
| `458c6e4b` Add Apache Flink to README | docs | `README.md` | N/A. |
| `a3231dc6` Add Apache Paimon to README | docs | `README.md` | N/A. |
| `e830303f` AGENTS.md | docs | `AGENTS.md` | N/A. |
| `2863e96d` Update AGENTS.md | docs | `AGENTS.md` | N/A. |

**Net result:** vendored subset remains byte-for-behavior current with upstream `master` through
`2863e96d`. Effective upstream version coverage: **v1.6.14**.

### Review 2 — `2863e96d` → `ba92f497`

9 upstream commits triaged. **Three functional changes incorporated** (#840 the O(N²) union/xor fix,
#831 an ART-traversal allocation cut, #837 the reverse peekable iterators); two more were already
satisfied by pre-existing evita divergences; the rest are build/docs. Porting #837 also surfaced a
live correctness bug in the reverse array cursor — see its row.

| upstream | kind | touches | disposition |
|---|---|---|---|
| `c7bd6849` fix: ReverseIntIteratorFlyweight short overflow (>32768 containers) (#836) | code | `ReverseIntIteratorFlyweight` (+`buffer/*`, test) | **Already satisfied.** Our `ReverseIntIteratorFlyweight.pos` is already an `int` and the `>Short.MAX_VALUE` regression already ships as `TestReverseIntIteratorFlyweightManyContainers` (the fix originated here — authored by J. Novotný — and was upstreamed). No-op. |
| `593d65a1` fix: static orNot must not mutate input x1 (ior→or) (#833) | code | `RoaringBitmap` (+`buffer/*`, test) | **Already satisfied.** #833 swaps the static `orNot`'s `ior(RunContainer.rangeOfOnes(…))` for `or(…)` so it stops mutating `x1`. Our static `orNot` already clones before the in-place `ior` (`getContainerAtIndex(pos1).clone().ior(…)`) for the same reason (copy-on-write: never corrupt the input or a co-owner) — a stronger guarantee that subsumes the fix. No-op. |
| `f98b5dd3` fix the reverse iterators + update gradle (#837) | code | `ReverseIntIteratorFlyweight`, `RoaringBitmap`, `Util`, `ArrayContainer`, `BitmapContainer`, `ImmutableBitmapDataProvider` (+`buffer/*`, gradle, tests) | **Incorporated.** Widens the reverse iterators to `PeekableIntIterator`: `RoaringReverseIntIterator` and `ReverseIntIteratorFlyweight` gained `advanceIfNeeded(int)`/`peekNext()`, and `ImmutableBitmapDataProvider.getReverseIntIterator()` narrowed its return type accordingly (source-compatible — the only callers assign to `IntIterator` or consume the iterator directly). `Util.reverseUntil` lost its unused `length` parameter. The two `BitmapContainer`/`ArrayContainer` signature hunks were already satisfied: all three reverse char cursors here already implement `PeekableCharIterator`. **Ported despite evita having no caller of `getReverseIntIterator()`, and that turned out to matter** — see the reverse-cursor fix below. |
| `b40a7734` post-release bump to next dev version 1.6.15 | build | `gradle.properties` | N/A. |
| `941c09a8` Remove Stars section from README | docs | `README.md` | N/A. |
| `46d5e104` Reuse ART shuttle stack entries instead of allocating per node (#831) | code | `art/AbstractShuttle` | **Incorporated.** ART traversal (`select` / `rankLong` / ordered iteration, all used by `PersistentLongRoaringBitmap`) allocated a `NodeEntry` on every node visited. Ported the `useEntry(depth, node)` slot-reuse helper — it resets exactly the five `NodeEntry` fields a fresh entry would have (verified field parity) — replacing all 5 `new NodeEntry()` push sites. Behaviour unchanged (upstream reports −36…−65 % traversal allocation). |
| `e140aee9` Declare junit as a dependency of jmh (#839) | build | `build.gradle.kts` | N/A. |
| `ef131a71` Avoid O(N^2) operations in some cases (#840) | code | `RoaringArray`, `RoaringBitmap` (+`buffer/*`, jmh) | **Incorporated (COW-adapted).** In-place `or`/`xor`/`naivelazyor` did a per-key `insertNewKeyValueAt`/`removeAtIndex` shift that is O(N²) when the operands' keys interleave; upstream collapses the remaining suffix into a single-pass `mergeBulk` at the first structural divergence. Ported — **but as a `PersistentRoaringBitmap` method, not a `RoaringArray` one** (see divergence note below): source-only chunks are borrowed by structural sharing (not cloned), a shared receiver container is cloned before the in-place overlap op, and the parallel `shared[]` flag array is rebuilt in lockstep. Added `RoaringArray.adopt(keys, values, size)` to install the rebuilt arrays and clear `frozen`. Instance `lazyor` stayed on the per-key path, matching upstream, until #924 (Review 6). Covered by `MergeBulkCopyOnWriteTest` (interleaved keys × `clone()` COW peer, incl. the xor cancelled-pair drop and a 2000-key large-interleaved case). |
| `ba92f497` post-release bump to next dev version 1.6.16 | build | `gradle.properties` | N/A. Sets `version = 1.6.16` after the `1.6.15` release; no 1.6.16 artifact exists. |

**Net result:** incorporated #840 (O(N²) union/xor fix), #831 (ART allocation cut) and #837 (reverse
peekable iterators, plus the reverse-cursor fix it surfaced); #833 and #836 were already satisfied by
pre-existing evita divergences; the rest are build/docs. Effective upstream version coverage:
**v1.6.15** — the newest actual release, whose tag `1.6.15` points at `ef131a71` (#840, incorporated).
The reviewed-through commit sits one purely-editorial commit beyond it.

#### Reverse-cursor exhaustion fix surfaced by the #837 port (upstreamed as #841 — no longer a divergence)

> **Since Review 3** upstream carries this fix as #841 (released in `1.6.17`): its
> `ReverseArrayContainerCharIterator` re-tests `content[0]` and its `ReverseBitmapContainerCharIterator`
> descends into word 0 and exhausts on an empty result — the same logic, line for line, as below. A re-sync of
> either cursor now has nothing evita-specific to keep. The section stays as the record of why the fix exists.


`PeekableCharIterator.advanceIfNeeded` is direction-aware: after the call a reverse cursor must be
either exhausted or positioned at a value `<=` the bound. The three reverse cursors did not agree on
the case where a container holds **no** value at or below the bound:

- `ReverseBitmapContainerCharIterator` — correct here (it sets `position = -1`). Note this is already
  an evita divergence: upstream neither exhausts nor reads `bitmap[0]`, so it can both park above the
  bound and drop a value stored in word 0.
- `ReverseRunContainerCharIterator` — correct (walks `pos` down to `-1`).
- `ReverseArrayContainerCharIterator` — **was wrong.** `Util.reverseUntil` saturates at index `0`
  rather than reporting "no match", so the cursor stayed at index 0 with `hasNext() == true` and
  `peekNext()` **above** the requested bound. Fixed by re-testing `content[0]` and exhausting instead.

This was not merely a latent flaw in the newly-ported API: `PersistentLongRoaringBitmap`'s
`getReverseLongIterator()` has always been a `PeekableLongIterator` and forwards its seek straight
down to these cursors, so a reverse seek that had to cross out of an array-backed chunk returned a
value greater than the requested bound. Pinned by `ReverseAdvanceIfNeededContractTest`, which asserts
the post-condition per container shape (upstream's own tests only ever probe values that are present
in the bitmap, which is why neither upstream nor Review 1 caught it).

Deliberately **not** changed: `advanceIfNeeded` (both directions, every shape) assumes a monotonic
probe sequence, and probing backwards can re-emit already-consumed values. That is upstream's
documented intersection idiom, shared by the forward cursors, and no caller violates it.

#### Flyweight `clone()` independence fix (upstreamed as #842 — the shape still differs)

> **Since Review 3** upstream fixes the same aliasing as #842 (released in `1.6.16`), by reassigning the three
> cached cursors after `super.clone()`. The behaviour is now identical; only the shape differs, because the
> vendored fields are `final` and the fork is built from the no-arg constructor instead. **Keep the vendored
> shape on a re-sync** — matching upstream would mean dropping `final` from the three fields for no
> behavioural gain.

`IntIteratorFlyweight` and `ReverseIntIteratorFlyweight` cache one reusable char cursor per container
shape (`arrIter` / `bitmapIter` / `runIter`) so that stepping between chunks allocates nothing.
Upstream's `clone()` delegates to `Object.clone()`, a **shallow** copy — the fork and its origin end
up holding the *same* three cursor objects. The explicit `x.iter = this.iter.clone()` repairs only
the currently-active cursor, so the pair stays independent exactly until one side crosses a chunk
boundary and `nextContainer()` re-wraps a cached cursor the other is still reading through. The
victim then emits a value assembled from one chunk's low bits and another chunk's high bits — a value
not present in the bitmap at all.

Both are fixed here by building the fork from the no-arg constructor (which allocates its own cached
cursors) and copying only the position state — `roaringBitmap`, `pos`, `hs`, plus a deep copy of the
active cursor. The three cached fields are `final`, so a post-`super.clone()` reassignment would not
compile in any case. Costs three allocations per `clone()` and nothing on `next()`, the path the
flyweight exists to optimise. Covered by `IteratorCloneIndependenceTest`.

The per-bitmap `RoaringIntIterator` / `RoaringReverseIntIterator` inner classes are **not** affected —
they allocate a fresh char cursor per chunk, so `super.clone()` plus `iter.clone()` is sufficient
there. Both are covered by the same test to stop the two families from drifting apart again.

On a re-sync of these two files, take upstream's #842 behaviour as already present and keep the
fresh-instance shape described above.

#### `orNot` installs rebuilt arrays through `adopt` (evita divergence — preserve on re-sync)

`orNot` rebuilds `keys`/`values` wholesale and previously assigned the three `RoaringArray` fields
directly, which left the array-level `frozen` guard set even though the installed arrays are freshly
allocated and privately owned. That was safe — every reader of `frozen` copies defensively, so the
only cost was a redundant `Arrays.copyOf` on the next structural write — but it made `orNot` the one
rebuild path not going through the `adopt(keys, values, size)` sink. It now uses `adopt`, matching
`mergeBulk`.

#### Copy-on-write divergence introduced by the #840 port (preserve on re-sync)

Upstream added `mergeBulk` as a package-private method on **`RoaringArray`**. In the vendored copy the
port lives on **`PersistentRoaringBitmap.mergeBulk(...)`** instead, because the copy-on-write `shared[]`
flag array is owned by `PersistentRoaringBitmap` (RoaringArray "does not track container sharing
itself", per its class comment) and the merge needs both operands' flags to borrow-vs-clone correctly.
`RoaringArray` only gained a small `adopt(keys, values, size)` sink to receive the rebuilt arrays. When
a future sync touches upstream `RoaringArray.mergeBulk`, apply the change to
`PersistentRoaringBitmap.mergeBulk` here. The three op selectors (`MERGE_OR`/`MERGE_XOR`/
`MERGE_LAZY_OR`) are likewise private constants on `PersistentRoaringBitmap`, not `RoaringArray`.

#### Static `or`/`xor`/`andNot`: precise result flags, deliberately coarse operand flags (evita divergence — preserve on re-sync)

Upstream's static binary operations carry a chunk that exists in only one operand into the result with
`appendCopy`, i.e. an eager `Container.clone()`. The vendored copy carries it **by reference** and
records the co-ownership in the `shared[]` flag array instead, which is the whole point of the
persistent reshaping.

That bookkeeping used to be a blunt over-approximation on both sides: `markAllShared(x1)` /
`markAllShared(x2)` plus an all-`true` result array (`newAllSharedResult`). It was safe — a spurious
`true` only ever buys an extra clone, never corruption — but a `shared` flag is a promise to clone
before the next in-place write, so promising on a chunk nobody co-owns means paying for a clone
(8 KiB for a bitmap chunk) that buys nothing.

**The result side is now tracked per slot.** A recomputed chunk is private and left unflagged.
A borrowed chunk is flagged, including a covering run that the static union can reuse for a matching
key without calling the container operator (PR #885). The operators themselves still allocate.
`newAllSharedResult` is gone. The result is reachable only by the caller until it is published, so
per-slot tracking is unconditionally safe there.

**The operand side stays wholesale**, now as the single `lent` field described in the next section
rather than the `markAllShared` fill of `shared[]` it replaced. Narrowing it to the chunks actually lent
was measured at −32 % allocation on the diff-layer shape and is still worth revisiting, but a per-slot
record written by non-owners is exactly what the next section removes; it would need a design that
publishes those writes safely.

`andNot` still never marks its subtrahend, since no container is ever carried out of it. Sizing note:
the result flag array is allocated once at the operation's upper bound (`length1 + length2`, or
`length1` for `andNot`) and never grown — a `shared[]` longer than the container array is legal, only
shorter is not. That over-allocates by up to `length1 + length2 - resultSize` bytes versus the old
exactly-sized array; measured at +64 bytes per `or` on a 64-chunk operand pair, against a 24 % cut
where the result is written.

In the same spirit, `runOptimize()` and `removeRunCompression()` now clear the flag of any slot whose
container they re-encoded: the replacement was allocated for this bitmap alone, so the co-ownership
the slot recorded belonged to the container that was just dropped from it.

Measured A/B (two JVMs, thread-allocation counters, bit-for-bit reproducible), 64-chunk operands:

| shape | allocation | best-of-9 wall clock |
|---|---|---|
| `or(a, b)` then writes into the result | 217,095,792 → 164,417,392 bytes/cycle (**−24.3 %**) | 12.2 → 10.3 ms (best of 5 runs × 9) |
| diff-layer `andNot(or(baseline, insertions), removals)` then writes into the deltas | 325,415,688 → 325,428,488 bytes/cycle (**+0.004 %**) | unchanged |

The second row is the honest counterpart of the first: that shape's cost sits entirely in the operand
flags, which this change deliberately does not touch.

The precondition — that the out-of-place container operators never return an operand or anything
aliasing one — is pinned by `ContainerBinaryOpFreshnessTest` across all nine shape pairs in both
operand orders (identity *and* a scribble-the-result check, which catches a distinct object wrapping
an operand's backing array). The flags are pinned by `SharedFlagPrecisionTest` and by
`SharedContainerLockstepFuzzTest`, whose alias-graph check now drives the static `xor` and `andNot`
producers too; deliberately dropping a lent chunk's flag makes that fuzz fail at seed 0, step 26.

**Not applicable upstream.** `shared[]` has no upstream counterpart — upstream `RoaringBitmap` results
are freely mutable by contract, which is exactly why it clones on carry-over instead of sharing. There
is nothing to report or contribute here.

#### Operand flags are a single `lent` field (evita divergence — preserve on re-sync)

Operations that only read a bitmap used to write into its `shared[]` array: the in-place
`or`/`xor`/`lazyor`/`naivelazyor` for the argument bitmap (`borrowAndInsert`, `appendTailWithSharing`,
`mergeBulk`), the range-bounded `and`/`or`/`xor`/`andNot` (`selectRangeWithoutCopy`), `clone()` for its
source, and the static `or`/`xor`/`andNot` (`markAllShared`). Several of them wrote single slots, after
growing the array with `ensureSharedCapacity` when it was shorter than the container array. Query
threads run these operations concurrently on the same published index bitmaps, so a reallocation by one
thread could lose another thread's slot write, leaving an unflagged slot over a container that a result
still aliases.

Non-owners now write one field, `lent = true` ("every container of mine may be shared"). The write is
idempotent and reallocates nothing, so a concurrent writer cannot lose it. The owner turns it into
per-slot flags in `unlend()`, the first statement of every mutating method, and `isShared(i)` reads
`lent || shared[i]`. That ordering is sound because every operation that used a bitmap as an operand
must happen-before the bitmap's next mutation, which Java requires of any conflicting access anyway.
`RoaringArray.frozen`, set by `clone()` on both sides, was already a write of the same kind and is
unchanged.

The flag array now has a strict invariant: `shared.length >= size`, with every entry past `size` false.
It replaces the old rule that an index beyond `shared.length` means owned, together with the tolerance
branches in `copyIfShared`, `clearSharedAt`, `sharedRemoveAt`, `sharedRemoveRange`, `mergeBulk`, `trim` and
the in-place `andNot`/`orNot`. Builders that append owned containers straight into `highLowContainer` size
the array once at the end, through `sealOwned()`.

**The price:** a bitmap that lent anything clones every container it writes afterwards, not only the
ones it actually lent. Static `or`/`xor`/`andNot` and `clone()` already marked every operand slot, so
nothing changes for them. The in-place unions and the range-bounded operations become coarser for their
argument bitmaps.

Measured with JMH `-prof gc` (`RoaringOperandFlagBenchmark` in `evita_performance_tests`, 64-chunk receiver,
128-chunk operand, half of the operand's chunks disjoint from the receiver), two control and two treatment
rounds interleaved on a quiet box. The values are the means of the two rounds; the floor arm moved by 2-5 %
between rounds, which is the error bar for time. Allocation is deterministic.

| arm | containers | time | allocation per operation |
|---|---|---|---|
| in-place `or`, then the operand writes into every chunk | bitmap | 99.6 → 122.1 µs (+22.6 %) | 2,109,889 → 2,636,737 B (+25.0 %) |
| the same | array | 38.6 → 41.7 µs (+8.0 %) | 245,592 → 273,752 B (+11.5 %) |
| range-bounded `and`, then the operand writes into every chunk | bitmap | 103.8 → 126.1 µs (+21.5 %) | 2,383,345 → 2,926,601 B (+22.8 %) |
| the same | array | 21.9 → 22.8 µs (+4.2 %) | 209,720 → 238,672 B (+13.8 %) |
| the operations alone (in-place `or`, range `and`, static `or`/`xor`/`andNot`), and the receiver writing afterwards | both | within the error bar | unchanged |

The extra allocation is exactly one clone per operand chunk that was not lent (64 × 8,232 B for bitmap
chunks). No production path in evitaDB pays it today: the two in-place unions in `evita_engine`
(`BitmapChanges.restore`, which borrows every container of the memento into an empty receiver, and
`ReevaluateExpressionExecutor`, whose lending bitmap is a temporary that is never written afterwards) lend
nothing that is later written, and the transactional path clones published bitmaps instead of writing
into them.

Pinned by `OperandFlagOwnershipTest` (no non-owner writes or reallocates an operand's `shared[]`; `lent`
is set by a lending operation and expanded by the next mutation; mutations on either side stay
invisible to the other), `SharedContainerLockstepFuzzTest` (now enforces the strict invariant after every
step), and `OperandFlagConcurrencyTest` (eight threads borrowing from one published bitmap, followed by
an alias audit).

### Review 3 — `ba92f497` → `eaa61caf`

18 upstream commits triaged. **Five functional changes incorporated** (#845 `rank(0xFFFF)`, #851 and #853 in
the 64-bit bitmap, #858 and #856 in `BitSetUtil`); #842 and #841 were already satisfied — both are fixes that
originated in this fork and were upstreamed; #847 was declined; the rest are build/docs or dropped subsets.

| upstream | kind | touches | disposition |
|---|---|---|---|
| `167af565` Give flyweight iterator clones their own cached cursors (#842) | code | `IntIteratorFlyweight`, `ReverseIntIteratorFlyweight` (+`buffer/*`, tests) | **Already satisfied.** The fork's own Review 2 fix, upstreamed. Upstream reassigns the cached cursors after `super.clone()`; ours builds the fork from the no-arg constructor because the fields are `final`. Same behaviour; shape kept (see the flyweight section above). Upstream's two tests are covered by `IteratorCloneIndependenceTest`. |
| `00e3135b` new version commit 1.6.17 | build | `gradle.properties` | N/A. |
| `37ea47f7` Fix reverse advanceIfNeeded leaving the cursor above the bound (#841) | code | `ArrayContainer`, `BitmapContainer` (+`buffer/*`, tests) | **Already satisfied.** The fork's own Review 2 reverse-cursor fix, upstreamed; both cursors match ours line for line. Upstream's array-container and 64-bit tests were already covered by `ReverseAdvanceIfNeededContractTest`; its bitmap test — a value in word 0 found by the descent — was not, and is ported as `bitmapContainerSeekDescendsIntoWordZero`. |
| `c0e6a59e` new version commit 1.6.18 | build | `gradle.properties` | N/A. |
| `cd799a7e` Minor optimisations in 32 bit bit-slices (#843) | code | `bsi/*` | N/A — `bsi` is not vendored. |
| `2dfd0fb9` new version commit 1.6.19 | build | `gradle.properties` | N/A. |
| `684531c1` Optimize rank(0xFFFF) to use container cardinality (#845) | code | `ArrayContainer`, `BitmapContainer`, `RunContainer` (+`buffer/*`, tests) | **Incorporated, with one divergence.** `rank(Character.MAX_VALUE)` returns the cardinality without searching (array) or scanning 1,024 words (bitmap); `rangeCardinality` ending on a chunk boundary is the caller. In `BitmapContainer` the shortcut applies only when the cardinality is known: upstream computes and **stores** it for a lazy container, which would stop `repairAfterLazy` demoting it — see the section below. Upstream's tests ported to `TestRankIteratorsOfContainers`, the lazy case rewritten to pin the opposite outcome. |
| `c105fce5` new version commit 1.6.20 | build | `gradle.properties` | N/A. |
| `2d78571b` Add portable serialization to Roaring64Bitmap (#847) | code | `Roaring64Bitmap` (+README, tests) | **Declined.** Adds `serializePortable` / `deserializePortable` / `portableSerializedSizeInBytes`: a new cross-language interchange format, not a fix. evitaDB has no caller — the 64-bit bitmap's only production user, `TrafficRecordingIndex`, never serializes it — and the repository rule forbids production code without a production caller. Port it if evitaDB ever needs to exchange 64-bit bitmaps with another Roaring implementation. |
| `861f2525` new version commit 1.6.21 | build | `gradle.properties` | N/A. |
| `c3143731` fix for issue 850 (#851) | code | `Roaring64Bitmap` (+tests) | **Incorporated.** In-place `xor`, static `xor` and single-value `flip(long)` kept an **emptied** container registered in the ART, which breaks `first()` / `last()` and `equals` against a bitmap built from the same values. All three now drop it, as the vendored `and` / `andNot` / `flip(range)` / `removeLong` already did. Upstream's four tests ported to `TestRoaring64Bitmap` (`SymmetricDifference`, `Flip`), plus one asserting that a fully cancelling `xor` equals an empty bitmap. |
| `4bae5be3` new version commit 1.6.22 | build | `gradle.properties` | N/A. |
| `f2289086` new version commit 1.6.23 | build | `gradle.properties` | N/A. |
| `c037cc6e` Preserve replacement containers in Roaring64Bitmap.remove (#853) | code | `Roaring64Bitmap` (+tests) | **Incorporated.** `remove(long)` discarded the container `Container.remove(char)` hands back, so a bitmap chunk falling from 4,097 to 4,096 values stayed a `BitmapContainer` below its threshold — never demoted afterwards, and unequal to the array container a fresh bitmap holds for the same values. It now delegates to `removeLong`, which already stored the replacement. Upstream's test round-trips through `serializePortable` (declined above); the port asserts the same defect through `equals` instead (`Removal.testRemoveKeepsTheContainerItDemotesTo`), since `Container.equals` does not equate an array and a bitmap container. The vendored serializer writes a per-container type tag, so the defect never reached a serialized form here. |
| `7f2b0a58` new version commit 1.6.24 | build | `gradle.properties` | N/A. |
| `c1cc24ab` Update Maven badge URL in README.md (#855) | docs | `README.md` | N/A. |
| `b0a2e364` Fix BitSetUtil.toByteArray length and write it without an intermediate long[] (#858) | code | `BitSetUtil` (+`RoaringBitSetTest`, tests) | **Incorporated.** `toByteArray` sized its buffer in bits rather than bytes, returning 8x too many bytes (and overflowing for a value ≥ 2^31 - 64); it now returns `last() / 8 + 1` bytes like `BitSet.toByteArray()`, written straight from the containers with one 8 KB scratch block. Ported in full rather than only the length fix, to stay textually close to upstream. `RoaringBitSetTest` is N/A (`RoaringBitSet` is not vendored); the `TestBitSetUtil` changes are ported. evitaDB has no caller of `toByteArray`. |
| `eaa61caf` Fix BitSetUtil.toLongArray trailing zero word for bitmaps below 64 (#856) | code | `BitSetUtil` (+tests) | **Incorporated.** `toLongArray` returned a second, always-zero word whenever the last value was below 64. Word count is now `last / 64 + 1`. Tests ported; `assertEqualBitsets` now compares both arrays exactly, since `BitSet.valueOf` ignores trailing zeros and could not see either defect. |

**Net result:** incorporated #845, #851, #853, #858 and #856; #842 and #841 were the fork's own Review 2 fixes
coming back from upstream; #847 declined for want of a caller. Effective upstream version coverage: **v1.6.23**
(`c037cc6e`, #853) plus the two unreleased `BitSetUtil` fixes #858 and #856.

#### `rank(Character.MAX_VALUE)` leaves a lazy cardinality unknown (evita divergence — preserve on re-sync)

Upstream's #845 short-circuits `BitmapContainer.rank(Character.MAX_VALUE)` to the cardinality and, when the
container is lazy (`cardinality < 0`), calls `computeCardinality()` first — which **stores** the count. The
vendored copy takes the shortcut only when the cardinality is already known and otherwise falls through to the
ordinary 1,024-word scan, which writes nothing.

The `-1` is not a stale cache. It is the signal `repairAfterLazy()` acts on: it recomputes the count **and
demotes** the container if it turned out sparse, but only while the cardinality is still negative. A rank
query that fills the count in turns that repair into a no-op, and a three-value chunk stays an 8 KiB
`BitmapContainer` for good — correct values, wrong identity, the failure `LazyCardinalityProtocolTest` exists
to catch. No caller reaches `rank` on a lazy container today (lazy containers live only inside a multi-way
union or a work-shy intersection, and `rankLong` / `rangeCardinality` read `getCardinality()` of neighbouring
chunks, which would already be wrong on one), so this guards a protocol rather than fixing a live defect. It
also keeps `rank` a pure read, which matters for a container a published bitmap shares across query threads.

Pinned by `TestRankIteratorsOfContainers#rankOfMaxOnLazyContainerKeepsCardinalityUnknown` (the count stays `-1`)
and `#rankOfMaxOnSparseLazyContainerStillDemotes` (a later `repairAfterLazy` still returns an
`ArrayContainer`); both fail on upstream's shape. Not reported upstream: in upstream the same sequence is
equally unreachable, and its own test asserts the repair on purpose.

### Review 4 — `eaa61caf` → `f6643240`

26 upstream commits triaged. **Five functional changes incorporated**: #864 and #888 in the containers, #886 in
the 64-bit bitmap, #890 and #895 in deserialization. **Eight were already satisfied.** Seven of them are this fork's
own "Local defect fixes" coming back from upstream: #866 = E2, #868 = E3, #859 = E4, #861 = E5, #884 = E6,
#863 = E12 and #881 = E13. Those rows moved to the table below. The eighth, #876, was already fixed here too.
#892 was declined. Three fixes to upstream's own copy-on-write class (#874, #882, #883) have no code counterpart
here, because that class is not vendored, but they describe this fork's `shared[]` design; each now has a pinning
test, and #883's failure path was a real gap, fixed below. The rest are dropped subsets, build or docs.

| upstream | kind | touches | disposition |
|---|---|---|---|
| `2242bc0e` Fix nextAbsentValue and previousAbsentValue for keys from 32768 on (#881) | code | `RoaringBitmap` (+`buffer/*`, tests) | **Already satisfied** — E13, this fork's fix (reported as #880); upstream's three one-line changes are the same ones. Row moved below. |
| `b20370a0` Fix XOR aggregations sharing containers and keeping empty ones (#876) | code | `FastAggregation`, `RunContainer` (+`buffer/*`, tests) | **Already satisfied.** `RunContainer.lazyxor` / `lazyandNot` already return a copy for an empty operand and `horizontal_xor` already skips a block whose inputs cancel; pinned by `HorizontalXorEmptyChunkTest`. |
| `aacb84f5` Fix `CopyOnWriteRoaringBitmap` writing into its source (#874) | code | `buffer/CopyOnWriteRoaringBitmap` (+tests) | **No code counterpart; verified.** Upstream's class kept a flag per container index that nothing moved when a write inserted or removed a container, and several writers skipped the copy. Here `shared[]` moves with every insert and removal, and every writer upstream lists already goes through the copy guard: `SharedContainerLockstepFuzzTest` drives all of them. Added `CopyOnWriteEdgeCases#writesAfterContainerMovesCopyOnlyChangedContainers`, `#rangeFlipPreservesPeerValuesAndStorage` and `#resultMutationsPreserveSourcesAndBackingArrays`; all passed on the unchanged code. |
| `053a4046` CopyOnWriteRoaringBitmap.trim: leave the shared containers alone (#882) | code | `buffer/CopyOnWriteRoaringBitmap` (+tests) | **No code counterpart.** It is upstream's analog of E8, which stays a divergence: upstream's `RoaringArray.trim` still trims every container. Added `CopyOnWriteEdgeCases#trimAfterCopyingOneContainerPreservesPeerStorage`. |
| `f5791e9c` CopyOnWriteRoaringBitmap: forget the shared containers when replacing the content (#883) | code | `buffer/CopyOnWriteRoaringBitmap` (+tests) | **No code counterpart; one gap fixed.** `clear`, `deserialize` and `readExternal` already rebuilt `shared[]` after a successful read, but not after a failed one — see "A failed deserialization leaves an empty, unshared bitmap" below. Added `CopyOnWriteEdgeCases#replacementsForgetSharingAndPreservePeer`. |
| `e0ede571` Fix stale FastRankRoaringBitmap rank cache after clone and other writes (#872) | code | `FastRankRoaringBitmap` | N/A — not vendored. |
| `db7112de` Discard out-of-range containers in addOffset for multiples of 65536 (#868) | code | `RoaringBitmap` (+`buffer/*`, tests) | **Already satisfied** — E3; the same range check before the cast. Row moved below. |
| `08a78d39` Discard unflushed values in the constant-memory writer's reset() (#866) | code | `ConstantMemoryContainerAppender` (+tests) | **Already satisfied** — E2. Upstream zeroes the scratch words only when the writer is dirty, this fork always; a clean buffer is already zero, so the two are equivalent. Row moved below. |
| `ffa685e6` Size and/andNot array results by cardinality, not backing capacity (#864) | code | `ArrayContainer`, `BitmapContainer` (+`buffer/*`, tests) | **Incorporated.** `BitmapContainer.and(ArrayContainer)` and `ArrayContainer.andNot(BitmapContainer)` size the result by the input's cardinality. Tests `TestBitmapContainer#andWithArraySizesResultByCardinality`, `TestArrayContainer#andNotBitmapSizesResultByCardinality`. |
| `baea79f8` Fix contains(long, long) for ranges ending in an absent key or at the end (#863) | code | `RoaringBitmap` (+`buffer/*`, tests) | **Already satisfied** — E12, equivalent; this fork keeps a redundant `(supremum & 0xFFFF) == 0 ? 0x10000 : sup` in the single-key branch that upstream dropped. Row moved below. |
| `51fa3d6d` Fix limit() overflow when maxcardinality is near Integer.MAX_VALUE (#861) | code | `RoaringBitmap` (+`buffer/*`, tests) | **Already satisfied** — E5, equivalent: upstream counts a remaining budget down, this fork compares the sum as a `long`. Row moved below. |
| `cdf71a3a` Fix two orNot bugs: bits leaking past rangeEnd and dropped last key (#859) | code | `RoaringBitmap` (+`buffer/*`, tests) | **Already satisfied, ours stricter** — E4. Upstream fixes (a) the capacity estimate and (c) the boundary complement the same way; it does not handle (b) `rangeEnd == 0`, which still throws `NegativeArraySizeException` there. Keep ours. Row moved below. |
| `9654bf52` validate(): check that bitmaps are well formed, not that run containers are minimal (#884) | code | `RoaringBitmap`, `RunContainer` (+`buffer/*`, tests) | **Already satisfied, ours stricter** — E6. Same rules, but this fork also rejects a run container with no runs. Upstream's new `validate()` JavaDoc paragraph is ported. Row moved below. |
| `dda30fae` new version commit 1.6.25 | build | `gradle.properties` | N/A. |
| `c8e7a43a` Document that runOptimize() recovers space after mutations; fix Roaring64Bitmap.runOptimize() (#886) | code | `RoaringBitmap`, `Roaring64Bitmap`, `Roaring64NavigableMap` (+README, tests) | **Incorporated.** `PersistentLongRoaringBitmap.runOptimize()` replaced a container only when the result was a run container, so a run container that had stopped being minimal was never converted back. It now stores every changed container; the return value still says whether a run container remains. JavaDoc of both `runOptimize()` methods ported. Test `TestRoaring64Bitmap$RangeOperations#testRunOptimizeConvertsRunsThatAreNoLongerCompact`. The NavigableMap part is N/A. |
| `f3d94bdc` new version commit 1.6.26 | build | `gradle.properties` | N/A. |
| `7d480025` Fix off-by-one in BitmapContainer.contains(RunContainer) (#888) | code | `BitmapContainer` (+`buffer/*`, tests) | **Incorporated.** The last value of each run was never checked, so `contains(PersistentRoaringBitmap)` could report a non-subset. Its one production caller, `AttributeIsTranslator.subtractionMayYieldRecords`, could not hit it: the cardinality comparison before the loop rejects every strict subset, and a wrong answer needs a "carrier" record the index does not track. Tests `TestBitmapContainer#testContainsRunContainer_Issue887`, `#testContainsRunContainerEndingAtMax_Issue887`, `TestRoaringBitmap#testContainsBitmapOfRunContainer_Issue887`. |
| `3b76930a` new version commit 1.6.27 | build | `gradle.properties` | N/A. |
| `de84fdbd` Handle short skipBytes when deserializing from DataInput (#890) | code | `RoaringArray`, `Util` (+`buffer/*`, tests) | **Incorporated.** `Util.skipFully` replaces both `skipBytes` calls over the offset table. Test `TestSerialization#testDeserializeWhenSkipBytesFallsShort`. |
| `6448e487` new version commit 1.6.28 | build | `gradle.properties` | N/A. |
| `f1dd1073` Add validate() to Roaring64Bitmap and Roaring64NavigableMap (#892) | code | `art/*`, `HighLowContainer`, `Roaring64Bitmap` (+NavigableMap, tests) | **Declined.** Purely additive. The 64-bit bitmap's only production user, `TrafficRecordingIndex`, never deserializes it, and the repository rule forbids production code without a production caller — the reasoning of #847 in Review 3. Port it together with #847 if evitaDB ever reads 64-bit bitmaps from outside. |
| `1add1bd9` new version commit 1.6.29 | build | `gradle.properties` | N/A. |
| `4b39aecb` Fix equals of MutableRoaringArray and ImmutableRoaringArray (#893) | code | `buffer/*` | N/A. |
| `210b69bf` Make Roaring64NavigableMap.deserializePortable strict (#894) | code | `Roaring64NavigableMap` | N/A. |
| `1366bbaa` Port missing tests from CRoaring and the Go library (#895) | code + tests | `RoaringArray` (+`buffer/*`, `bsi`, tests, fixtures) | **Incorporated.** A failed deserialization left the array with its new size over half-read slots; a negative container count threw `NegativeArraySizeException`. Every reader now checks `size < 0`, and publishes the size only after the last container. `clear()` already used empty arrays. Tests `TestAdversarialInputs#failedDeserializationLeavesAnEmptyValidBitmap`, `#negativeContainerCountIsRejected`. 55 test scenarios for kept classes were ported, with small fixtures inlined as literals. Skipped: anything for `buffer`, `bsi`, NavigableMap, FastRank or Frozen; the 64-bit portable format (#847); fixtures above ~6 KB (`crashproneinput8.bin`, `bitmapwithruns.bin`, `bitmapwithoutruns.bin`, the `bitmaps_only`/`mixed` portable files, `issue330.txt`, `go-runs-key4272.base64.txt`, `addoffsetinput.bin`). |
| `f6643240` Add more known users to the README (#898) | docs | `README.md` | N/A. |

**Net result:** incorporated #864, #888, #886, #890 and #895; #866, #868, #859, #861, #884, #863 and #881 were
the fork's own defect fixes coming back from upstream (#859 and #884 are weaker there), and #876 was already
satisfied; #892 declined for want of a caller. Effective upstream version coverage: **v1.6.28** (`f1dd1073`, #892)
plus the unreleased #895; the other unreleased commits (#893, #894, #898) touch nothing vendored.

#### Rows moved from "Local defect fixes" (fixed upstream in this range)

| # | Upstream fix | Kept here | Pinned by |
|---|---|---|---|
| E2 | #866 | ours (always zeroes the scratch words; equivalent) | `TestRoaringBitmapWriter#resetDiscards*` |
| E3 | #868 | ours (identical) | `AddOffsetRangeTest` |
| E4 | #859 (a) and (c) | **ours — stricter**: also `rangeEnd == 0` | `OrNotRangeBoundaryTest` |
| E5 | #861 | ours (equivalent) | `LimitOverflowTest` |
| E6 | #884 | **ours — stricter**: also rejects zero runs | `RunContainerValidateTest` |
| E12 | #863 | ours (equivalent) | `ContainsRangeTest` |
| E13 | #881 | ours (identical) | `AbsentValueUnsignedKeyTest` |

#### A failed deserialization leaves an empty, unshared bitmap (evita divergence — preserve on re-sync)

Upstream #895 makes a failed read leave an empty `RoaringArray`. Here that is not enough: `PersistentRoaringBitmap`
reset its `shared[]` flags only after a successful read, so a failed one left the old flags over an emptied array.
Those flags conservatively overstate sharing — a later write copies a container it did not need to — but they break
the lockstep invariant (`SharedContainerLockstepFuzzTest#assertLockstep`). All four entry points
(`deserialize(DataInput)`, `deserialize(DataInput, byte[])`, `deserialize(ByteBuffer)`, `readExternal`) now reset
`shared[]` in a `finally`.

That `finally` made one ordering matter: `RoaringArray.deserialize(DataInput, byte[])` validated its scratch buffer
before `clear()`, so an invalid buffer would have left the OLD containers in place while the `finally` marked them
all owned — and the next write would have gone into a container another bitmap still reads. It now clears first, so
an invalid scratch buffer also leaves an empty bitmap, the same as any other failed read. Do not move `clear()` back
below the buffer check on a re-sync. Pinned by `TestAdversarialInputs#failedDeserializationResetsSharedContainers`
and `#invalidScratchBufferLeavesAnEmptyUnsharedBitmap`.

### Review 5 — `f6643240` → `0f02d33a`

13 upstream commits triaged. **Three fixes incorporated** — #902 (`RunContainer.forEach` at the ends of the unsigned
range), #909 (run iterators rewinding in `advanceIfNeeded`) and #914 (`priorityqueue_or` given a subclass-typed
array) — together with the #900 `contains` speedup and two behaviour-neutral cleanups, #905 and #910. Porting #909
surfaced the same rewind in two iterators upstream did not touch; both are fixed here as E14 and E15. Two additive
APIs, #907/#908 and #912, were declined for want of a caller. The rest are dropped subsets or build files.

| upstream | kind | touches | disposition |
|---|---|---|---|
| `0b422495` Fix run container forEach at the ends of the unsigned value range (#902) | code | `RunContainer` (+`buffer/*`, tests) | **Incorporated.** The run walk bounded a signed value, so a run in a chunk keyed `0x8000` or above whose start is below its length was skipped whole, and a single-value run at `0x7FFFFFFF` never ended. It now counts over the run's length. Tests `TestForEach#testRunAtIntegerMinValue`, `#testRunAtIntegerMaxValue`. |
| `5f1d0764` Speed up contains for all bitmap types (#900) | code | `ArrayContainer`, `RoaringBitmap`, `RunContainer`, `Util` (+`buffer/*`, jmh, tests) | **Incorporated.** Point `contains` finds the chunk key and searches an array container with `Util.searchForContains` — a lower-bound search with no early exit, finished by a linear scan of at most 32 elements — and a run container with a branchless bisection down to 16 runs, a linear scan and a single unsigned range check. Both helpers are narrower here than upstream's `public` ones — `Util.searchForContains` is package-private and the static `RunContainer.contains` is `private` — since nothing outside their callers needs them. **The speedup is upstream's `PointContainsBenchmark` measurement and was not re-measured here.** The 64-bit bitmap inherits the container half through `Container.contains`. Test `ContainsRandomisedTest`: upstream's heap scenarios plus a sweep of every container at all 65,536 values; disabling either bisection fails 11 of its 16 seeds. |
| `7a82426b` Delegate JDK 8 duplicates to the JDK methods (#905) | code | `Util`, `longlong/RoaringIntPacking` | **Incorporated, with a deletion.** `Util.toUnsignedLong` delegates to `Integer.toUnsignedLong`. `RoaringIntPacking.unsignedComparator`, `compareUnsigned` and `toUnsignedString` had no caller in main or test code, so they were **deleted** rather than modernized, under the repository's no-dead-code rule (as E10 was). They are listed among the exclusions, so an upstream change to them is N/A from now on. |
| `00cf1b95` Add compressed unsigned 64-bit bitmap offset operation (#907) | code | `Roaring64Bitmap` (+README, jmh, tests) | **Declined.** A new static `addOffset(Roaring64Bitmap, long)`; nothing in evitaDB shifts a 64-bit bitmap, and the repository rule forbids production code without a production caller — the reasoning of #847 and #892. |
| `e0c9d3c4` Roaring64Bitmap.addOffset: compact split runs, skip dropped keys, avoid lookups (#908) | code | `Roaring64Bitmap` (+tests) | **Declined** with #907: every hunk lies inside the `addOffset` / `putOffsetContainer` code that #907 added. Port the two together if a caller ever appears. This commit is release `1.6.29`. |
| `117ac93f` [Gradle Release Plugin] - new version commit: '1.6.30' | build | `gradle.properties` | N/A. |
| `5268d717` Prevent run container iterators from rewinding in advanceIfNeeded (#909) | code | `RunContainer` (+`buffer/*`, tests) | **Incorporated, and extended.** The forward and reverse run char iterators set the in-run offset outright, so a target behind values already consumed moved the cursor back and returned them again; the offset now only grows. Upstream missed two siblings with the same defect, fixed here as E14 (`RunContainerCharRankIterator`, which overrides the method) and E15 (`ReverseBitmapContainerCharIterator`, which reloads its word). Test `AdvanceIfNeededNoRewindTest`: upstream's heap scenarios plus both siblings. Its four rewind tests failed on the unchanged code and its three "still moves" guards passed on both sides, as they must; the reverse-run half, masked by the forward failure in the same test, was proven by restoring its old line alone. |
| `e3c09e9e` FastRankRoaringBitmap: fix rankLong and select beyond 2^31 values (#913) | code | `FastRankRoaringBitmap` | N/A — not vendored. |
| `ee04085c` Use clone() and ArraysShim instead of hand-rolled array code (#910) | code | `BitmapContainer`, `RunContainer`, `RoaringArray`, `FastAggregation`, `ArraysShim`, `art/*`, `HighLowContainer` (+`buffer/*`, tests) | **Incorporated where the code exists.** A full-length `Arrays.copyOf` became `clone()` in the `BitmapContainer` and `RunContainer` private constructors and in `Containers.clone()`; `Node4.remove` shifts with `System.arraycopy`; `HighLowContainer.hashCode` uses `Arrays.hashCode(byte[])`, the same formula. N/A: `ArraysShim` (dropped here), `RoaringArray.append(RoaringArray)` (removed as E10), and the `FastAggregation` line, which #914 rewrote again. |
| `49e120da` Skip redundant slices in RangeBitmap range queries (#911) | code | `RangeBitmap` (+jmh, tests) | N/A — not vendored; `RangeBitmap` is now listed among the exclusions. |
| `b4b0ba16` Fix ArrayStoreException in priorityqueue_or with subtype arrays (#914) | code | `FastAggregation` (+`buffer/*`, tests) | **Incorporated.** The merge buffer kept the varargs array's runtime type, so an array typed as a `PersistentRoaringBitmap` subclass rejected the temporary bitmaps stored into it. It is now copied into a `PersistentRoaringBitmap[]`. A single input never reaches the buffer, since E7 returns a copy first. Test `TestFastAggregation$Or#priorityQueueOrAcceptsSubtypeArray`. |
| `e9989536` Address CodeQL notes in priorityqueue_or subtype tests (#915) | tests | tests | Folded into the #914 test port (the `add(long, long)` overload). |
| `0f02d33a` Add findIndex for heap bitmaps (#912) | code | `ArrayContainer`, `Container`, `RoaringBitmap`, `RunContainer`, `FastRankRoaringBitmap` (+README, jmh, tests) | **Declined.** Purely additive. Its nearest evitaDB counterpart, `RoaringBitmapBackedBitmap.indexOf` (rank, then select), must return the insertion point on a miss, which `findIndex`'s `-1` does not give, so it is not a drop-in; nothing else would call it. |

**Net result:** incorporated #902, #900, #905, #909, #910 and #914 (with #915's test change); fixed E14 and E15,
which #909 missed; declined #907/#908 and #912 for want of a caller. Effective upstream version coverage:
**v1.6.29** (`e0c9d3c4`, #908) plus the unreleased #909, #910 and #914; the other unreleased commits (#911, #912,
#913, #915) touch nothing vendored or were declined.

#### Found while porting #909, deliberately left as is: the batch iterators move backwards too

> **Since Review 6** upstream fixes all three as #925, and the fix is ported.

`ArrayBatchIterator`, `BitmapBatchIterator` and `RunBatchIterator` reposition from scratch in `advanceIfNeeded` —
a binary search over the whole array, a jump to the target's word, an in-run offset set outright — so a target
behind the cursor moves them back, although `ContainerBatchIterator#advanceIfNeeded` documents "a no-op when
already at or past `target`". Upstream `0f02d33a` has the same three bodies. Not fixed here: it is a different
interface from the one #909 covered, and no evitaDB code calls `advanceIfNeeded` on a roaring batch iterator — the
price formulas that use them call `nextBatch` only. Decided to leave both the code and the JavaDoc unchanged while
nothing calls it; fix the code (forward-only, as #909 did) together with the first caller that seeks a batch iterator.

### Review 6 — `0f02d33a` → `73de003a`

57 upstream commits triaged, among them releases `1.6.30` to `1.7.2`. **Nineteen incorporated**: the fixes #919, #925,
#931, #932, #935, #936, #938, #939, #944, #948, #952 and #954, the speedups #896, #917, #960, #924, #966 and #967, and
the cleanup #957. Of #958 only the JavaDoc applies. Every fix had a ported or added test that failed on the
unchanged code. #899, #929, #940 and #942 were already satisfied, the last three as the fork's own E7, E15 and E1.
#922, #933 and #934 were declined for want of a caller. The rest are dropped subsets, build or docs.

| upstream | kind | touches | disposition |
|---|---|---|---|
| `55b020a5` Make mapped validate() reject bad offsets (#916) | code | `buffer/*` | N/A — not vendored. |
| `42263e27` Count bitmap container runs in one pass, skipping empty blocks (#917) | code | `BitmapContainer` (+`buffer/*`, jmh, tests) | **Incorporated.** `runOptimize()` and `numberOfRuns()` count run starts in one pass that stops past the limit. **The speedup is upstream's measurement and was not re-measured here.** The two former helpers lost their last caller and were deleted, with their tests; `numberOfRunsBruteForce` and `runOptimizeChoiceAroundThreshold` cover the replacement. |
| `d0b04dc0` [Gradle Release Plugin] - new version commit:  '1.6.31'. | build | `gradle.properties` | N/A. |
| `e1b0c205` Convert run containers that grow past 2047 runs (#919) | code | `RunContainer` (+`buffer/*`, tests) | **Incorporated.** `add`, `iadd`, `remove`, `iremove` and so `flip` return an array or bitmap container once an update leaves more than 2,047 runs; the container could grow to 128 kB before. Every caller stores the returned container (checked). Added `TestRunContainer#conversionBeyondMaxRunsPreservesClonePeer` for the copy-on-write peer. Two `runOptimize` tests that built such containers now stay below the limit, so they still exercise the conversion back. |
| `4cf7c515` Fix BSI NEQ returning wrong results for out-of-range predicates (#918) | code | `bsi/*` | N/A — `bsi` is not vendored. |
| `91c815cb` Make BSI NEQ only return columns that have a value and are in foundSet (#921) | code | `bsi/*` | N/A — not vendored. |
| `c0553359` Add reverse batch iteration (supersedes #906) (#922) | code | `BatchIterator`, `ImmutableBitmapDataProvider`, `RoaringBitmap`, new `*ReverseBatchIterator*` (+`buffer/*`, jmh, tests) | **Declined.** Purely additive (`getReverseBatchIterator()`); nothing in evitaDB iterates a bitmap backwards in batches, and the repository rule forbids production code without a production caller. A port must also carry the local bounded `nextBatch(buffer, offset, length)`. |
| `f449bd4c` Preserve signed ordering when cloning Roaring64NavigableMap (#904) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `c9a1eb0b` Remove the CodeQL workflow (#923) | build | `.github/workflows` | N/A — not vendored. |
| `9e040798` Avoid quadratic in-place lazyor and key-by-key skipping (#924) | code | `RoaringArray`, `RoaringBitmap` (+`buffer/*`, jmh, tests) | **Incorporated (COW-adapted).** `lazyor` finishes with `mergeBulk` instead of inserting key by key, and `or`, `xor`, `lazyor` and `naivelazyor` gallop over receiver keys. The new op is `MERGE_LAZY_OR_KEEP_TYPE = 4` on `PersistentRoaringBitmap` (upstream's 3 is `MERGE_LAZY_OR_PROMOTE` here); it clones a shared receiver container before the in-place union. `borrowAndInsert` lost its last caller and is gone. Tests `InPlaceMergeTest`, `MergeBulkCopyOnWriteTest#lazyOrInterleavedPreservesPeerAndSource`. |
| `e821e017` Fix buffer BSI LE ignoring foundSet and RANGE starting at zero (#926) | code | `bsi/*` | N/A — not vendored. |
| `6edd7937` Avoid redundant intersection in BSI LE/GE O'Neil compare (#927) | code | `bsi/*` | N/A — not vendored. |
| `5bfb44bd` Prevent batch iterator skips from rewinding (#925) | code | `ArrayBatchIterator`, `BitmapBatchIterator`, `RunBatchIterator` (+`buffer/*`, tests) | **Incorporated.** The defect Review 5 found and left alone: `advanceIfNeeded` moved a batch iterator backwards. Still no evitaDB caller seeks one; ported because upstream now has the fix. Test `ContainerBatchIteratorTest#testAdvanceIfNeededAfterBatch`. |
| `f35aa754` Return a copy from single-input priorityqueue_or and priorityqueue_xor (#929) | code | `FastAggregation` (+tests) | **Already satisfied** — E7. Upstream returns `clone()`; keep `fromBitmap`, because a copy-on-write `clone()` writes the operand's flags. Row moved below. |
| `d38b8c28` [Gradle Release Plugin] - new version commit:  '1.6.32'. | build | `gradle.properties` | N/A. |
| `c42e0bcc` Faster and more robust hashCode, independent of the container encoding (#954) | code | `ArrayContainer`, `BitmapContainer`, `RunContainer`, new `ContainerHash`, `RoaringArray`, `HighLowContainer`, `RoaringBitmap` (+`buffer/*`, NavigableMap, jmh, tests) | **Incorporated**, replacing this fork's own fix of the same three container defects; see "Container hash codes" for what differs. The key mixing closes a defect the fork still had: keys were added linearly, so the same containers at different keys collided (2,672 distinct hashes for 4,950 bitmaps of two single-value containers). The `hashCode()` JavaDoc that disclaimed the contract is corrected. Tests `TestRoaringBitmap#testHashDependsOnTheKeys`, `#testHashDoesNotDependOnTheEncoding`, `TestRoaring64Bitmap#testHashCodeDoesNotDependOnTheEncoding`, `#hashDependsOnTheKeys`. |
| `91c79023` Drop stale cached keys after in-place operations on Roaring64NavigableMap (#955) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `cbe99664` Avoid Objects.hash/Objects.equals in favor of primitive hashing and direct equals (#957) | code | `Roaring64Bitmap` (+`insights/*`, NavigableMap) | **Incorporated.** `equals` calls `highLowContainer.equals` directly. |
| `2cda2efe` SWAR implementation of run counting for aarch64 (#960) | code | `BitmapContainer`, new `RunCounter` (+jmh, tests) | **Incorporated.** The #917 loop moves to `RunCounter`, which picks a SWAR popcount on aarch64. **The speedup is upstream's and was not re-measured**; no aarch64 machine ran it here, but `RunCounterTest` checks both variants on any architecture. |
| `6c4b6b90` Remove the Gantt chart images from the repository root (#961) | docs | repository images | N/A — not vendored. |
| `5cb9c1a3` Avoid full cardinality repair for small array unions (#896) | code | `ArrayContainer` (+jmh, tests) | **Incorporated.** An array/array union too large for an array counts the added values as it goes when the smaller side holds at most 65. **The speedup is upstream's and was not re-measured here.** |
| `5835d0c2` Avoid copying bitmap containers during unions (#899) | code | `BitmapContainer` (+jmh, tests) | **Already satisfied.** The fused `or` kernel has always written into a fresh container and counted in the same pass. Two of the three tests ported; the third calls the new `orWithoutCopy` with arrays that are not 1,024 words. |
| `d7afd2f5` Keep static 64-bit bitmap results independent of their operands (#928) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `905bdebc` Refill BatchIntIterator on a direct next call (#931) | code | `BatchIntIterator` (+tests) | **Incorporated.** `next()` without `hasNext()` returned stale buffer content; it now refills, and throws `NoSuchElementException` at the end. |
| `ece54424` Make Roaring64Bitmap advanceIfNeeded move past the last container (#932) | code | `Roaring64Bitmap` (+tests) | **Incorporated.** A seek past the last container left the iterator where it was, in both directions. |
| `b72286fd` Add RoaringBitmap.portableDeserializeSize(ByteBuffer) (#933) | code | `RoaringArray`, `RoaringBitmap` (+tests) | **Declined.** Additive `portableDeserializeSize(ByteBuffer)`; nothing in evitaDB steps over a serialized bitmap. |
| `5ba73dfd` Add deserializePortable(ByteBuffer) to Roaring64Bitmap and Roaring64NavigableMap (#934) | code | `LongUtils`, `Roaring64Bitmap` (+NavigableMap, tests) | **Declined** with #847: an overload of the portable format that was never ported. |
| `2068f42c` Ignore empty ranges in the bitmap writers (#935) | code | `ConstantMemoryContainerAppender`, `ContainerAppender` (+tests) | **Incorporated.** An empty range flushed the buffered container, so the next value of the same key appended the key a second time. |
| `c619f776` Leave a 64-bit bitmap unchanged when deserialization fails (#936) | code | `HighLowContainer`, `Roaring64Bitmap` (+tests) | **Incorporated.** A failed read leaves the previous bitmap in place instead of a half-installed tree. The tests assert the content rather than `validate()`, which was declined with #892. |
| `664a59ee` Convert a buffer bitmap to an array at cardinality 4096 (#937) | code | `buffer/*` | N/A — not vendored. |
| `3d73e972` Report range values that cross Integer.MAX_VALUE (#938) | code | `BitmapContainer`, `IntConsumerRelativeRangeAdapter` (+tests) | **Incorporated.** `forEachInRange` dropped the values of a span ending at 2^31 or 2^32. The array and run `forAllUntil` were checked and are correct; `TestForAllInRange#encodingsAgreeWhereTheExclusiveEndWraps` compares the three encodings. |
| `ca27537a` Do not restore bits a reverse bitmap iterator already returned (#940) | code | `BitmapContainer` (+`buffer/*`, tests) | **Already satisfied** — E15, equivalent. Test ported. Row moved below. |
| `88259797` Return a run container unchanged from ior with itself (#942) | code | `RunContainer` (+`buffer/*`, tests) | **Already satisfied** — E1, identical. Test ported. Row moved below. |
| `c2d7b5a9` Rank an unsigned 64-bit map without the cardinality cache (#947) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `d99110bb` Visit 64-bit range callbacks that cross Long.MAX_VALUE (#948) | code | `Roaring64Bitmap`, `LongConsumerRelativeRangeAdapter` (+tests) | **Incorporated.** The 64-bit counterpart of #938: range callbacks compare offsets from the start, so ranges around `Long.MAX_VALUE` and the last container are right. |
| `7f594ac3` Copy a buffer difference from the first value (#949) | code | `buffer/*` | N/A — not vendored. |
| `0266c2c9` Fill 64-bit top-k when values tie or are zero (#950) | code | `bsi/*` | N/A — not vendored. |
| `897d4b36` Do not close a mapped bitmap's output (#951) | code | `buffer/*` | N/A — not vendored. |
| `e4e1f14d` Treat an empty container as empty in place (#952) | code | `ArrayContainer`, `Util` (+`buffer/*`, tests) | **Incorporated.** No bitmap stores an empty container, so only a direct container call reaches this. `TestEmptyContainerAnd#emptyOperandIsTheEmptySetForEveryEncoding` sweeps every operation and pair of encodings and found no further case. |
| `c83e79de` Fix Roaring64BitmapSliceIndex deserialization from little-endian buffers (#958) | code | `bsi/*`, `Roaring64Bitmap` (JavaDoc) | **JavaDoc incorporated** (what `deserialize(ByteBuffer)` does to the buffer position); the fix is in `bsi`. |
| `2adc7286` Remove an assertion that concurrent readers of Roaring64NavigableMap can break (#959) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `737205b7` Give stream() the real cardinality, and do not claim it is sorted (#939) | code | `ImmutableBitmapDataProvider`, `RoaringBitmap`, `HighLowContainer`, `ImmutableLongBitmapDataProvider`, `Roaring64Bitmap` (+`buffer/*`, NavigableMap, tests) | **Incorporated.** `stream()` reported a truncated size above 2^31 values and claimed `SORTED` for unsigned order, so `sorted()` left mixed signs unsorted. |
| `86370c15` Grow a bit-slice index when a batch both lowers the min and raises the max (#943) | code | `bsi/*` | N/A — not vendored. |
| `9c68ebe2` Keep a work-shy intersection inside a 1024-word bitmap (#944) | code | `ArrayContainer`, `BitmapContainer`, `FastAggregation`, `Util` (+`buffer/*`, tests) | **Incorporated in another shape.** See "A work-shy intersection wraps exactly 1,024 words" below. |
| `6853b8f2` Refresh 64-bit prefix counts after a lazy or (#945) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `abb8011a` Make deserializeLegacy strict like portable (#930) | code | `Roaring64NavigableMap` | N/A — not vendored. |
| `470eb3a7` Ignore and drop empty buckets in Roaring64NavigableMap (#962) | code | `Roaring64NavigableMap`, `RoaringBitmapPrivate` | N/A — neither is vendored. |
| `35bd5f29` Pin the 1.6.31 serialVersionUID of the 64-bit bitmaps (#963) | code | `Roaring64Bitmap` (+NavigableMap, tests) | N/A — pins the default id of a class name that does not exist here, and nothing in evitaDB Java-serializes `PersistentLongRoaringBitmap`. |
| `a164dbe8` Add the late fixes of #943, #944 and #945 (#965) | code | `BitmapContainer`, `Util` (+`buffer/*`, `bsi`, NavigableMap, tests) | **Not needed** — it clamps more loops for containers over a longer array, which cannot arise here; see #944. |
| `3d33057d` Release as 1.7.0, and publish to Maven under the tag (#964) | build | `gradle.properties`, release workflow | N/A — release `1.7.0`. |
| `f0995715` [Gradle Release Plugin] - new version commit:  '1.7.1'. | build | `gradle.properties` | N/A. |
| `e2e3d6e0` Insert packed Node4 keys in unsigned order without sorting the prefix (#966) | code | `art/Node4` (+tests) | **Incorporated.** Inserts by shifting the larger keys instead of re-sorting. **Speedup not re-measured here.** |
| `4f7b4044` Insert Node16 keys without re-sorting the existing keys (#967) | code | `art/Node16` (+tests) | **Incorporated.** The same for `Node16`; `insertByte` is `private` here. **Speedup not re-measured here.** |
| `c3ac8664` [Gradle Release Plugin] - new version commit:  '1.7.2'. | build | `gradle.properties` | N/A. |
| `1db22a19` Document how RoaringBitSet treats negative bit indices (#969) | docs | `RoaringBitSet` | N/A — not vendored. |
| `c274700d` [Gradle Release Plugin] - new version commit:  '1.7.3'. | build | `gradle.properties` | N/A. |
| `73de003a` [skip ci] AGENTS.md: documented public API only, human approval before a pull request (#971) | docs | `AGENTS.md` | N/A — not vendored. |

**Net result:** effective upstream version coverage **v1.7.2**. No evitaDB production path was found to hit the
defects fixed here. `RoaringBitmapBatchArrayIterator.advanceIfNeeded` forwards to a roaring batch iterator, but nothing
calls it; `stream()` has two callers, `BaseBitmap.toString()` and `TrafficRecordingIndex`, and neither sorts nor holds
negative values; nothing uses the range callbacks, passes a scratch buffer or deserializes a 64-bit bitmap.

#### Rows moved from "Local defect fixes" (fixed upstream in this range)

| # | Upstream fix | Kept here | Pinned by |
|---|---|---|---|
| E1 | #942 | ours (identical) | `ContainerSelfOperandTest`, `TestRunContainer#iorSelfDoesNotInventAZeroRun` |
| E7 | #929 | **ours**: `fromBitmap` writes nothing into the input, a copy-on-write `clone()` writes its flags | `SingleInputAggregationTest` |
| E15 | #940 | ours (equivalent) | `AdvanceIfNeededNoRewindTest$ReverseBitmapIterator`, `TestReverseIteratorsOfContainers#reverseBitmapSeekDoesNotRestoreConsumedBits` |

#### A work-shy intersection wraps exactly 1,024 words (evita divergence — preserve on re-sync)

`workShyAnd` and `workAndMemoryShyAnd` wrapped the caller's buffer in a `BitmapContainer`, so the spare words of a longer
buffer were read as values or threw. Upstream (#944, #965) lets a container wrap a longer array and clamps every loop
that walks one. Here those loops are the kernels, which walk the whole array they are given, so the invariant "a bitmap
container is 1,024 words" is kept and the two entry points use a separate 1,024-word workspace when the buffer has any
other length (`FastAggregation.containerWorkspace`, one allocation per call, none for a 1,024-word buffer). A shorter
buffer is refused by both methods, where upstream substitutes a per-thread workspace. No evitaDB code passes a buffer.
Pinned by the three `TestFastAggregation#workShyAnd*` tests and `LazyCardinalityProtocolTest`. Upstream's tests of
containers over 65 or 1,025 words are not ported.

### Persistent bitmap optimizations from PR #885

The five commits from 2026-12-29 apply to the PR's separate `PersistentRoaringBitmap` wrapper.
Here the bitmap already owns its containers directly and shares the key and value arrays on clone.
Keep the `master` review cursor unchanged until the next regular sync. If the PR lands, compare
the merged code with these adaptations before replaying it.

| Commit | Disposition |
|---|---|
| `ce16b81f` | Range containment already checks keys and endpoints. Range addition skips shared chunks already containing the requested low values. |
| `0573c422` | Adapted the shared run test. `runOptimize()` still reports whether any run exists. Skipping identical stores keeps frozen arrays shared too. |
| `74cbc404` | Static OR and XOR concatenate ordered ranges. OR can borrow a single covering run. A disjoint difference, including an empty subtrahend, clones the left operand. Point writes use the existing slot lookup to skip redundant copies, including checked writes. |
| `5582e19d` | Adapted the adjacent-pair replay as `RoaringPersistentReplayBenchmark`. Its `archive` parameter accepts the upstream ZIP files. `RoaringPersistentMergeBenchmark` varies the number and order of keys without external fixtures. |
| `164e36c1` | Range removal already shifts whole chunks together. Inspect the two boundary slots directly and copy only partially affected shared containers. |

`PersistentSharingOptimizationTest` checks the borrowed identities, subsequent writes and the shifted
ownership flags. Static AND retains its existing small result builder and returns owned containers.
The multi-input lazy union in `FastAggregation` is unchanged.

#### Choosing the concatenation threshold

Run `RoaringPersistentMergeBenchmark` in `evita_performance_tests` with `-prof gc`. To isolate the
decision, compare builds forcing the ordered-range shortcut off and on for nonempty disjoint operands.
The sweep used OpenJDK 21.0.13.1 on an AMD Ryzen AI 9 HX 370, JMH 1.37, one thread on CPUs 1–3,
two forks per variant in ABBA order, three warmup and four measurement iterations of 200 ms each.
Each cell gives the mean ns/op for the merge loop and bulk copy respectively.

| Total input chunks | OR, one appended key | OR, balanced | XOR, reversed | OR, difference and run optimization |
|---:|---:|---:|---:|---:|
| 4 | 20.5 / 27.9 | 21.7 / 28.5 | 21.7 / 29.5 | 32.1 / 41.0 |
| 5 | 36.7 / 30.6 | 30.8 / 30.2 | 32.5 / 32.4 | 53.8 / 45.0 |
| 6 | 41.5 / 29.1 | 36.1 / 28.7 | 35.9 / 29.6 | 56.8 / 45.7 |
| 8 | 54.6 / 29.4 | 41.6 / 29.5 | 41.4 / 31.3 | 76.4 / 51.5 |
| 16 | 104.4 / 30.7 | 76.3 / 29.9 | 79.8 / 30.0 | 150.9 / 71.8 |

Four chunks fit in `RoaringArray.INITIAL_CAPACITY`. Both OR variants allocate 136 bytes there.
At five, growing the default array costs 232 bytes per union against 152 for direct concatenation.
That saving decides the near tie for balanced operands. From six through the rest of the sweep
(7, 8, 10, 12 and 16), all four cases also favored bulk copying on time. Recheck the crossover if
the default capacity or growth policy changes.

#### Before and after the full change

The `update` benchmark follows the operations in `BitmapChanges.getMergedBitmap()` for three sparse
values per original chunk, one new highest key and no removals. The count includes the new key.
An empty subtrahend now allows a shared clone. Skipping identical stores in `runOptimize()` preserves
those shared arrays, so this case benefits even below the concatenation threshold.

| Chunks | ns/op before | ns/op after | B/op before | B/op after |
|---:|---:|---:|---:|---:|
| 2 | 34.7 | 18.5 | 272 | 216 |
| 5 | 82.6 | 42.4 | 464 | 232 |
| 32 | 353.1 | 110.1 | 1,312 | 432 |
| 1,000 | 12,305 | 2,962 | 32,821 | 8,176 |

Baseline `33700d21d8`, same JVM and CPU affinity as above, four warmup and five measurement iterations
of 300 ms, two forks per build in ABBA order. Module tests ran on separate cores during part of this
comparison. Treat timings as workload-specific estimates. An insertion into an existing sparse chunk
still allocates the same amount in the binary union. The adjacent-pair replay saved 14.5% of allocation
on `dimension_008` and less than 1% on each of `census1881`, `census-income` and `wikileaks-noquotes`.

The 32-chunk `overlapping` control was slightly slower in both comparisons. Repeating without the
module tests (five warmups and seven measurements of 400 ms, two forks per build in BAAB order)
gave 88.7 → 92.4 ns/op at 616 B/op. Removing 400 whole chunks took 562 → 570 ns/op at 7,104 B/op.
The initial 6.7% slowdown on `wikileaks-noquotes` did not repeat (198 → 197 µs per pass).
