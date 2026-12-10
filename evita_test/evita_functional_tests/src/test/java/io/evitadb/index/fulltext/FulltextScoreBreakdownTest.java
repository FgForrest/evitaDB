/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
 *
 *   Licensed under the Business Source License, Version 1.1 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *   https://github.com/FgForrest/evitaDB/blob/master/LICENSE
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

package io.evitadb.index.fulltext;

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.SingleRecordBitmap;
import io.evitadb.index.bitmap.SortedArrayBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Expansion;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.MergeStrategy;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.KeyBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.PlaceBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.WordBreakdown;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.WordPlaceBreakdown;
import io.evitadb.roaringbitmap.PeekableIntIterator;
import io.evitadb.roaringbitmap.PeekableIntRankIterator;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.EXACT;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.FUZZY;
import static io.evitadb.api.requestResponse.extraResult.FulltextTermExactness.PREFIX;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the scorer's fixed-point fold and the posting evidence behind it. */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Fulltext score breakdown")
class FulltextScoreBreakdownTest {

	/** Compares positive-key subsets with the full candidate vector under every merge strategy. */
	@Test
	@DisplayName("Matches every merge strategy for randomized subsets and recomposes all reported lanes")
	void shouldMatchAllMergesWhenScoringRandomSubsets() {
		final Random random = new Random(52157);
		final int[] candidates = IntStream.rangeClosed(1, 96).toArray();
		final float[] weights = {0, 0.0625f, 0.3f, 1, 40, 1000};
		final FulltextTermExactness[] classes = FulltextTermExactness.values();
		for (int trial = 0; trial < 150; trial++) {
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), random.nextFloat());
			final Expansion[][] tokens = new Expansion[1 + random.nextInt(9)][];
			final int[][] partEnds = new int[tokens.length][];
			for (int word = 0; word < tokens.length; word++) {
				final int[] ends = new int[random.nextBoolean() ? 0 : 2 + random.nextInt(4)];
				final int expansionCount;
				if (ends.length == 0) {
					expansionCount = random.nextInt(9);
				} else {
					int end = 0;
					for (int part = 0; part < ends.length; part++) {
						end += random.nextInt(4);
						ends[part] = end;
					}
					expansionCount = end;
				}
				partEnds[word] = ends;
				tokens[word] = new Expansion[expansionCount];
				for (int e = 0; e < expansionCount; e++) {
					final int stride = 1 + random.nextInt(32);
					final int first = 1 + random.nextInt(115);
					final int[] pairs = new int[240];
					int size = 0;
					for (int pk = first; pk <= 120; pk += stride) {
						pairs[size++] = pk;
						pairs[size++] = random.nextInt(256);
					}
					final FulltextTermExactness exactness = classes[random.nextInt(classes.length)];
					final int distance = exactness == FUZZY ? 1 + random.nextInt(254) : 0;
					tokens[word][e] = expansion(random.nextInt(7) - 3, weights[random.nextInt(weights.length)],
						distance, exactness, Arrays.copyOf(pairs, size));
				}
			}
			final int[] keys = Arrays.stream(candidates).filter(key -> random.nextInt(5) == 0).toArray();
			final FulltextScoreBreakdown breakdown = FulltextScoreBreakdown.compute(keys, tokens, partEnds, policy);
			assertSame(keys, breakdown.keys());
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				final Result expected = FulltextPhaseOneScorer.scoreAll(candidates, tokens, strategy, partEnds, policy);
				for (int k = 0; k < keys.length; k++) {
					assertEquals(expected.composites()[keys[k] - 1], breakdown.perKey()[k].composite(),
						"Trial " + trial + ", strategy " + strategy + ", key " + keys[k]);
				}
			}
			for (final KeyBreakdown key : breakdown.perKey()) {
				assertRecomposes(key, policy);
			}
		}
	}

	/** One rank cursor serves an out-of-order page close to the tail of a large posting list. */
	@Test
	@DisplayName("Reads tail impacts through one forward rank cursor across thousands of containers")
	void shouldWalkOneRankCursorWhenPageSpansManyContainers() throws ReflectiveOperationException {
		final CountingPostingBitmap postings = new CountingPostingBitmap();
		final byte[][] chunks = new byte[4096][];
		int size = 0;
		for (int c = 0; c < chunks.length; c++) {
			final byte[] chunk = new byte[1 + c % 3];
			for (int i = 0; i < chunk.length; i++) {
				postings.add((c << 16) + 2 * i + 1);
				chunk[i] = (byte) (1 + (c * 19 + i) % 255);
			}
			chunks[c] = chunk;
			size += chunk.length;
		}
		final Method ofChunks = ImpactView.class.getDeclaredMethod("ofChunks", byte[][].class, int.class);
		ofChunks.setAccessible(true);
		final ImpactView impacts = (ImpactView) ofChunks.invoke(null, chunks, size);
		final int[] keys = new int[21];
		final int[] expected = new int[keys.length];
		for (int k = 0; k < keys.length - 1; k++) {
			final int container = chunks.length - 2 - k * 7;
			final int last = chunks[container].length - 1;
			keys[k] = (container << 16) + 2 * last + 1;
			expected[k] = Byte.toUnsignedInt(chunks[container][last]);
		}
		keys[keys.length - 1] = keys[0] + 1;
		final FulltextScoreBreakdown result = FulltextScoreBreakdown.compute(keys, new Expansion[][]{{
			new Expansion(new BaseBitmap(postings), impacts, 0, EXACT, 1, 1)
		}}, null, FulltextIndexTestSupport.defaultScoringPolicy());
		assertEquals(1, postings.rankCursorOpens);
		assertSame(keys, result.keys());
		for (int k = 0; k < keys.length; k++) {
			final WordPlaceBreakdown[] hits = result.perKey()[k].words()[0].places();
			if (expected[k] == 0) {
				assertEquals(0, hits.length);
			} else {
				assertEquals(1, hits.length);
				assertArrayEquals(new int[]{expected[k]}, hits[0].hitImpacts());
			}
		}
	}

	/** A naive scan of each posting list is the oracle for page keys of any sign, in any order, on every tier. */
	@Test
	@DisplayName("Reads every hit for zero, negative and extreme page keys on every posting tier")
	void shouldReadEveryHitWhenPageKeysSpanTheSignedRangeOnEveryPostingTier() throws ReflectiveOperationException {
		final Method ofChunks = ImpactView.class.getDeclaredMethod("ofChunks", byte[][].class, int.class);
		ofChunks.setAccessible(true);
		final Random random = new Random(26417);
		final float[] weights = {0, 0.25f, 1, 3.7f, 1000};
		final FulltextTermExactness[] classes = FulltextTermExactness.values();
		final int[] universe = signedUniverse(random);
		for (int trial = 0; trial < 300; trial++) {
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), random.nextFloat());
			final float[] placeWeights = new float[7];
			for (int p = 0; p < placeWeights.length; p++) {
				placeWeights[p] = weights[random.nextInt(weights.length)];
			}
			final Expansion[][] tokens = new Expansion[1 + random.nextInt(4)][];
			final int[][][] postings = new int[tokens.length][][];
			final byte[][][] impacts = new byte[tokens.length][][];
			for (int word = 0; word < tokens.length; word++) {
				tokens[word] = new Expansion[random.nextInt(6)];
				postings[word] = new int[tokens[word].length][];
				impacts[word] = new byte[tokens[word].length][];
				for (int e = 0; e < tokens[word].length; e++) {
					postings[word][e] = unsignedSample(random, universe);
					impacts[word][e] = new byte[postings[word][e].length];
					random.nextBytes(impacts[word][e]);
					final int placeId = random.nextInt(placeWeights.length) - 3;
					// Mostly the place's weight, sometimes a different one for the same place.
					final float weight = random.nextInt(8) == 0
						? weights[random.nextInt(weights.length)] : placeWeights[placeId + 3];
					final FulltextTermExactness exactness = classes[random.nextInt(classes.length)];
					tokens[word][e] = new Expansion(
						tieredPostings(random, postings[word][e]),
						tieredImpacts(random, ofChunks, postings[word][e], impacts[word][e]),
						exactness == FUZZY ? 1 + random.nextInt(3) : 0, exactness, placeId, weight
					);
				}
			}
			final int[] keys = shuffledPage(random, universe);

			final FulltextScoreBreakdown breakdown = FulltextScoreBreakdown.compute(keys, tokens, null, policy);

			assertSame(keys, breakdown.keys());
			assertFirstPlaceWeights(tokens, breakdown);
			for (int k = 0; k < keys.length; k++) {
				final KeyBreakdown key = breakdown.perKey()[k];
				for (int word = 0; word < tokens.length; word++) {
					assertWordHits(keys[k], tokens[word], postings[word], impacts[word], breakdown,
						key.words()[word]);
				}
				assertRecomposes(key, policy);
			}
		}
	}

	/** The first, empty expansion also determines how each later word is rounded at its place. */
	@Test
	@DisplayName("Rounds each word before summing and uses the first place weight even without postings")
	void shouldRoundBeforeSummingWhenTheFirstExpansionHasNoPostings() {
		final FulltextScoreBreakdown breakdown = FulltextScoreBreakdown.compute(new int[]{1, 2}, new Expansion[][]{
			{expansion(4, 0.0625f, 0, EXACT), expansion(4, 8, 0, EXACT, 1, 1)},
			{expansion(4, 8, 0, EXACT, 1, 1)}
		}, null, FulltextIndexTestSupport.defaultScoringPolicy());
		assertArrayEquals(new int[]{4}, breakdown.placeIds());
		assertArrayEquals(new float[]{0.0625f}, breakdown.placeWeights());
		assertEquals(2, breakdown.unitsAsked());
		final KeyBreakdown hit = breakdown.perKey()[0];
		assertEquals(new PlaceBreakdown(2, 2, 2), hit.places()[0]);
		assertEquals(1, hit.words()[0].places()[0].tableUnits());
		assertEquals(1, hit.words()[1].places()[0].tableUnits());
		assertEquals(1, FulltextScoringPolicy.weightedImpacts(0.0625f)[2]);
		final KeyBreakdown miss = breakdown.perKey()[1];
		assertEquals(0, miss.composite());
		assertEquals(new PlaceBreakdown(0, 0, 0), miss.places()[0]);
		for (final WordBreakdown word : miss.words()) {
			assertEquals(0, word.units());
			assertEquals(-1, word.distance());
			assertFalse(word.exact());
			assertNull(word.matchClass());
			assertEquals(0, word.places().length);
		}
		assertRecomposes(miss, FulltextIndexTestSupport.defaultScoringPolicy());
	}

	/** Saturation of table entries, place sums, typo penalties and combined strength is independently visible. */
	@Test
	@DisplayName("Reports the capped table entry, the wider place sum and the requested bonus")
	void shouldExposeEachCapWhenImpactsAndDistancesSaturate() {
		final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), 0.5f);
		final KeyBreakdown key = FulltextScoreBreakdown.compute(new int[]{1}, new Expansion[][]{
			{expansion(1, 1000, 200, FUZZY, 1, 255), expansion(2, 1, 200, FUZZY, 1, 1)},
			{expansion(1, 1000, 100, FUZZY, 1, 5)}
		}, null, policy).perKey()[0];
		assertEquals(new PlaceBreakdown(260, 105535, 65535), key.places()[0]);
		assertEquals(new PlaceBreakdown(1, 8, 8), key.places()[1]);
		assertEquals(65535, key.words()[0].places()[0].tableUnits());
		assertEquals(255, key.typoPenalty());
		assertEquals(2, key.exactnessPenalty());
		assertEquals(4, key.requestedBonus());
		assertEquals(0, key.creditedBonus());
		assertRecomposes(key, policy);
	}

	/** One original covers all parts, and repeated hits in one part still cover that part only once. */
	@Test
	@DisplayName("Counts original and part coverage and keeps the first impact winner with all term links")
	void shouldTrackPartCoverageAndTermLinksWhenSplitExpansionsHit() {
		final FulltextScoringPolicy policy = FulltextIndexTestSupport.defaultScoringPolicy();
		final FulltextScoreBreakdown breakdown = FulltextScoreBreakdown.compute(new int[]{1, 2, 3}, new Expansion[][]{
			{
				expansion(4, 1, 2, FUZZY, 1, 3),
				expansion(4, 1, 0, EXACT, 2, 7),
				expansion(4, 1, 1, FUZZY, 2, 7),
				expansion(-2, 1, 0, PREFIX, 3, 5),
				expansion(-2, 1, 1, FUZZY, 1, 5, 2, 6, 3, 6)
			}
		}, new int[][]{{1, 3, 5}}, policy);
		assertArrayEquals(new int[]{-2, 4}, breakdown.placeIds());
		assertEquals(2, breakdown.unitsAsked());
		final WordBreakdown original = breakdown.perKey()[0].words()[0];
		assertEquals(2, original.units());
		assertEquals(FUZZY, original.matchClass());
		assertEquals(1, original.distance());
		assertFalse(original.exact());
		final WordBreakdown parts = breakdown.perKey()[1].words()[0];
		assertEquals(2, parts.units());
		assertEquals(0, parts.distance());
		assertTrue(parts.exact());
		assertEquals(EXACT, parts.matchClass());
		assertEquals(0, parts.places()[0].place());
		final WordPlaceBreakdown tiedPlace = parts.places()[1];
		assertEquals(1, tiedPlace.place());
		assertEquals(7, tiedPlace.rawImpact());
		assertEquals(56, tiedPlace.tableUnits());
		assertEquals(1, tiedPlace.winner());
		assertArrayEquals(new int[]{1, 2}, tiedPlace.hitExpansions());
		assertArrayEquals(new int[]{7, 7}, tiedPlace.hitImpacts());
		final WordBreakdown prefix = breakdown.perKey()[2].words()[0];
		assertEquals(1, prefix.units());
		assertEquals(PREFIX, prefix.matchClass());
		assertEquals(4, prefix.places()[0].winner());
		assertArrayEquals(new int[]{3, 4}, prefix.places()[0].hitExpansions());
		assertArrayEquals(new int[]{5, 6}, prefix.places()[0].hitImpacts());
		for (final KeyBreakdown key : breakdown.perKey()) {
			assertRecomposes(key, policy);
		}
	}

	/** A later word still contributes strength and quality after the matched lane has filled. */
	@Test
	@DisplayName("Preserves later hits when split coverage fills the matched lane")
	void shouldKeepLaterHitsWhenTheMatchedLaneSaturates() {
		final int[] ends = new int[257];
		Arrays.fill(ends, 1);
		final FulltextScoringPolicy policy = FulltextIndexTestSupport.defaultScoringPolicy();
		final Expansion[][] tokens = {
			{expansion(1, 1, 0, EXACT, 1, 1)},
			{expansion(1, 1, 1, FUZZY, 1, 1)}
		};
		final int[][] partEnds = {ends, {}};
		final int[] keys = {1};
		final FulltextScoreBreakdown breakdown = FulltextScoreBreakdown.compute(keys, tokens, partEnds, policy);
		assertEquals(257, breakdown.unitsAsked());
		final KeyBreakdown key = breakdown.perKey()[0];
		assertEquals(255, key.words()[0].units());
		assertEquals(0, key.words()[1].units());
		assertEquals(FUZZY, key.words()[1].matchClass());
		assertEquals(1, key.typoPenalty());
		assertEquals(16, key.places()[0].units());
		assertEquals(FulltextPhaseOneScorer.scoreAll(keys, tokens, partEnds, policy).composites()[0], key.composite());
		assertRecomposes(key, policy);
	}

	/** Invalid lengths and split boundaries are rejected through the scorer's input contract. */
	@Test
	@DisplayName("Rejects excessive word counts and malformed split boundaries")
	void shouldRejectInputWhenWordsOrSplitBoundariesAreInvalid() {
		final FulltextScoringPolicy policy = FulltextIndexTestSupport.defaultScoringPolicy();
		assertThrows(GenericEvitaInternalError.class, () -> FulltextScoreBreakdown.compute(
			new int[0], new Expansion[FulltextPhaseOneScorer.MAX_QUERY_TOKENS + 1][], null, policy
		));
		assertThrows(GenericEvitaInternalError.class, () -> FulltextScoreBreakdown.compute(
			new int[0], new Expansion[][]{{expansion(1, 1, 0, EXACT)}}, new int[][]{{2}}, policy
		));
	}

	/** Builds real bitmap postings and unsigned impact bytes from ordered key and impact pairs. */
	@Nonnull
	private static Expansion expansion(
		int placeId, float weight, int distance, @Nonnull FulltextTermExactness exactness, @Nonnull int... pairs
	) {
		final int[] postings = new int[pairs.length / 2];
		final byte[] impacts = new byte[postings.length];
		for (int i = 0; i < postings.length; i++) {
			postings[i] = pairs[2 * i];
			impacts[i] = (byte) pairs[2 * i + 1];
		}
		final Bitmap bitmap = placeId % 2 == 0 ? new SortedArrayBitmap(postings) : new BaseBitmap(postings);
		return new Expansion(bitmap, ImpactView.of(impacts), distance, exactness, placeId, weight);
	}

	/** Builds distinct keys in unsigned order: sign and container boundaries plus clusters in six containers. */
	@Nonnull
	private static int[] signedUniverse(@Nonnull Random random) {
		final TreeSet<Integer> keys = new TreeSet<>(Integer::compareUnsigned);
		for (final int boundary : new int[]{
			0, 1, -1, 65535, 65536, -65536, Integer.MIN_VALUE, Integer.MIN_VALUE + 1, Integer.MAX_VALUE,
			Integer.MAX_VALUE - 1
		}) {
			keys.add(boundary);
		}
		for (final int container : new int[]{0, 1, 0x7FFF, 0x8000, 0xFFFE, 0xFFFF}) {
			for (int i = 0; i < 4; i++) {
				keys.add(container << 16 | random.nextInt(0x10000));
			}
		}
		return keys.stream().mapToInt(Integer::intValue).toArray();
	}

	/** Picks an empty, a single-key or a denser subset of the universe, keeping its unsigned order. */
	@Nonnull
	private static int[] unsignedSample(@Nonnull Random random, @Nonnull int[] universe) {
		final int shape = random.nextInt(5);
		if (shape == 0) {
			return new int[0];
		} else if (shape == 1) {
			return new int[]{universe[random.nextInt(universe.length)]};
		}
		final IntStream.Builder sample = IntStream.builder();
		for (final int key : universe) {
			// shapes 2 to 4 keep about a quarter, a half or three quarters of the keys
			if (random.nextInt(4) < shape - 1) {
				sample.add(key);
			}
		}
		return sample.build().toArray();
	}

	/** Picks distinct page keys from the universe plus up to three absent ones, in random order like a ranked page. */
	@Nonnull
	private static int[] shuffledPage(@Nonnull Random random, @Nonnull int[] universe) {
		final List<Integer> page = new ArrayList<>(universe.length + 3);
		for (final int key : universe) {
			if (random.nextInt(3) == 0) {
				page.add(key);
			}
		}
		for (int i = 0; i < 3; i++) {
			final int absent = random.nextInt();
			if (!page.contains(absent) && Arrays.stream(universe).noneMatch(key -> key == absent)) {
				page.add(absent);
			}
		}
		Collections.shuffle(page, random);
		return page.stream().mapToInt(Integer::intValue).toArray();
	}

	/** Wraps unsigned-sorted postings in one of the bitmap tiers an expansion can carry, empty ones included. */
	@Nonnull
	private static Bitmap tieredPostings(@Nonnull Random random, @Nonnull int[] postings) {
		final int tier = random.nextInt(3);
		if (postings.length == 0) {
			return tier == 0 ? EmptyBitmap.INSTANCE : new BaseBitmap();
		} else if (postings.length == 1 && tier == 0) {
			return new SingleRecordBitmap(postings[0]);
		} else if (tier == 1) {
			return new SortedArrayBitmap(postings);
		} else {
			return new BaseBitmap(postings);
		}
	}

	/** Wraps impacts aligned with unsigned-sorted postings flat or chunked per Roaring container. */
	@Nonnull
	private static ImpactView tieredImpacts(
		@Nonnull Random random, @Nonnull Method ofChunks, @Nonnull int[] postings, @Nonnull byte[] impacts
	) throws ReflectiveOperationException {
		if (postings.length == 0 || random.nextBoolean()) {
			return ImpactView.of(impacts);
		}
		final List<byte[]> chunks = new ArrayList<>();
		int start = 0;
		for (int i = 1; i <= postings.length; i++) {
			if (i == postings.length || postings[i] >>> 16 != postings[start] >>> 16) {
				chunks.add(Arrays.copyOfRange(impacts, start, i));
				start = i;
			}
		}
		return (ImpactView) ofChunks.invoke(null, chunks.toArray(byte[][]::new), impacts.length);
	}

	/** Checks that the places are the sorted distinct ids and carry the weight of their first expansion. */
	private static void assertFirstPlaceWeights(
		@Nonnull Expansion[][] tokens, @Nonnull FulltextScoreBreakdown breakdown
	) {
		final TreeMap<Integer, Float> first = new TreeMap<>();
		for (final Expansion[] word : tokens) {
			for (final Expansion expansion : word) {
				first.putIfAbsent(expansion.placeId(), expansion.weight());
			}
		}
		final float[] weights = new float[first.size()];
		int place = 0;
		for (final float weight : first.values()) {
			weights[place++] = weight;
		}
		assertArrayEquals(first.keySet().stream().mapToInt(Integer::intValue).toArray(), breakdown.placeIds());
		assertArrayEquals(weights, breakdown.placeWeights());
	}

	/** Checks one word's hits for one key against a naive scan of each expansion's unsigned-ordered postings. */
	private static void assertWordHits(
		int key, @Nonnull Expansion[] expansions, @Nonnull int[][] postings, @Nonnull byte[][] impacts,
		@Nonnull FulltextScoreBreakdown breakdown, @Nonnull WordBreakdown word
	) {
		final TreeMap<Integer, List<int[]>> expected = new TreeMap<>();
		for (int e = 0; e < expansions.length; e++) {
			for (int i = 0; i < postings[e].length; i++) {
				if (postings[e][i] == key) {
					final int place = Arrays.binarySearch(breakdown.placeIds(), expansions[e].placeId());
					expected.computeIfAbsent(place, ignored -> new ArrayList<>())
						.add(new int[]{e, Byte.toUnsignedInt(impacts[e][i])});
				}
			}
		}
		assertEquals(expected.isEmpty(), word.matchClass() == null);
		assertEquals(expected.size(), word.places().length);
		int index = 0;
		for (final Map.Entry<Integer, List<int[]>> entry : expected.entrySet()) {
			final WordPlaceBreakdown place = word.places()[index++];
			final int[] hitExpansions = entry.getValue().stream().mapToInt(hit -> hit[0]).toArray();
			final int[] hitImpacts = entry.getValue().stream().mapToInt(hit -> hit[1]).toArray();
			final int raw = Arrays.stream(hitImpacts).max().orElseThrow();
			final int winner = IntStream.range(0, hitImpacts.length).filter(hit -> hitImpacts[hit] == raw)
				.findFirst().orElseThrow();
			assertEquals(entry.getKey().intValue(), place.place());
			assertArrayEquals(hitExpansions, place.hitExpansions());
			assertArrayEquals(hitImpacts, place.hitImpacts());
			assertEquals(raw, place.rawImpact());
			assertEquals(hitExpansions[winner], place.winner());
			assertEquals(FulltextScoringPolicy.weightedImpacts(breakdown.placeWeights()[place.place()])[raw],
				place.tableUnits());
		}
	}

	/** Rebuilds the place strengths and the composite from the reported operands. */
	private static void assertRecomposes(@Nonnull KeyBreakdown key, @Nonnull FulltextScoringPolicy policy) {
		final int[] raw = new int[key.places().length];
		final long[] beforeCaps = new long[key.places().length];
		int matched = 0;
		int typo = 0;
		int inexact = 0;
		for (final WordBreakdown word : key.words()) {
			matched += word.units();
			if (word.matchClass() != null) {
				typo += word.distance();
				inexact += word.exact() ? 0 : 1;
			}
			for (final WordPlaceBreakdown place : word.places()) {
				raw[place.place()] += place.rawImpact();
				beforeCaps[place.place()] += place.tableUnits();
			}
		}
		for (int p = 0; p < key.places().length; p++) {
			assertEquals(new PlaceBreakdown(raw[p], beforeCaps[p], (int) Math.min(65535, beforeCaps[p])),
				key.places()[p]);
		}
		final int best = Arrays.stream(key.places()).mapToInt(PlaceBreakdown::units).max().orElse(0);
		final long sum = Arrays.stream(key.places()).mapToLong(PlaceBreakdown::units).sum();
		final long requested = policy.bonus(sum - best);
		final int credited = (int) Math.min(65535 - best, requested);
		assertEquals(matched, key.matchedUnits());
		assertEquals(Math.min(255, typo), key.typoPenalty());
		assertEquals(inexact, key.exactnessPenalty());
		assertEquals(best, key.bestPlaceUnits());
		assertEquals(sum, key.placeUnitsSum());
		assertEquals(requested, key.requestedBonus());
		assertEquals(credited, key.creditedBonus());
		final long composite = matched == 0 ? 0
			: ((long) matched << 56) | ((long) (255 - key.typoPenalty()) << 48) | ((long) (255 - inexact) << 40)
				| ((long) (best + credited) << FulltextScoringPolicy.STRENGTH_SHIFT);
		assertEquals(composite, key.composite());
	}

	/** Counts openings of the real rank cursor and rejects alternative walks over the same list. */
	private static final class CountingPostingBitmap extends PersistentRoaringBitmap {
		private int rankCursorOpens;

		/** Opens the real forward-only rank cursor. */
		@Nonnull
		@Override
		public PeekableIntRankIterator getIntRankIterator() {
			this.rankCursorOpens++;
			return super.getIntRankIterator();
		}

		/** Requires the breakdown to use cursor exhaustion for its emptiness check. */
		@Override
		public boolean isEmpty() {
			return fail("The expansion should detect empty postings through its rank cursor");
		}

		/** Rejects an additional traversal using the plain cursor. */
		@Nonnull
		@Override
		public PeekableIntIterator getIntIterator() {
			return fail("The expansion should use its single rank cursor");
		}

		/** Rejects point lookups that scan container cardinalities from the beginning. */
		@Override
		public long rankLong(int key) {
			return fail("The expansion should read each hit's rank from its cursor");
		}

		/** Rejects index-to-key lookups that bypass the cursor. */
		@Override
		public int select(int index) {
			return fail("The expansion should read each hit's key from its cursor");
		}
	}

}
