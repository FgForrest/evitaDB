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

import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.core.query.algebra.base.OrFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor.SourceIdentity;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreCombiner;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.FormulaScores;
import io.evitadb.core.query.algebra.fulltext.ReferenceOwnerFulltextScoreAccessor;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree;
import io.evitadb.index.bPlusTree.TransactionalBucketBPlusTree.BucketCursor;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.bitmap.SingleRecordBitmap;
import io.evitadb.index.bitmap.SortedArrayBitmap;
import io.evitadb.index.bitmap.TransactionalBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Expansion;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.MergeStrategy;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PrimitiveIterator.OfInt;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.textMatches;
import static io.evitadb.index.fulltext.FulltextIndexTestSupport.defaultScoringPolicy;
import static io.evitadb.index.fulltext.FulltextIndexTestSupport.rankedScores;
import static io.evitadb.index.fulltext.FulltextIndexTestSupport.scoreTopN;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the phase-1 scorer: the counting rule, the lane composition and ordering, the top-N selection, that the
 * linear, the galloping and the skipping merge all score exactly like a naive lookup on every tier of posting list, and
 * which merge the adaptive choice picks.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Fulltext phase-1 scorer")
class FulltextPhaseOneScorerTest {

	/** Checks listed ranks against a full selection across both signs of keys and composites. */
	@Test
	@DisplayName("Ranks listed candidates in top-N order across unsigned scores and signed primary-key ties")
	void shouldRankListedCandidatesInTopNSelectionOrder() {
		final int[] candidates = {Integer.MIN_VALUE, -2, -1, 0, 2, 5, Integer.MAX_VALUE};
		final long[] composites = {0, Long.MIN_VALUE, 0, 0x7fL << 56, Long.MIN_VALUE, 0x81L << 56, 1};
		final int[] selected = FulltextPhaseOneScorer.selectTopN(candidates, composites, candidates.length, 0)
			.primaryKeys();
		final int[] listed = {4, 0, 1, 6, 3};
		final int[] expected = Arrays.stream(listed)
			.map(index -> ArrayUtils.indexOf(candidates[index], selected) + 1)
			.toArray();
		assertArrayEquals(new int[]{3, 0, 2, 5, 4}, expected);
		assertArrayEquals(expected, FulltextPhaseOneScorer.localRanks(candidates, composites, listed));
		assertArrayEquals(new int[]{0, 0},
			FulltextPhaseOneScorer.localRanks(candidates, composites, new int[]{0, 2}));
		assertArrayEquals(ArrayUtils.EMPTY_INT_ARRAY,
			FulltextPhaseOneScorer.localRanks(candidates, composites, ArrayUtils.EMPTY_INT_ARRAY));
	}

	/** Seeded vectors with many ties and composites on both sides of the sign bit cross-check every listed rank. */
	@Test
	@DisplayName("Ranks random listed candidates exactly as the top-N selection orders them")
	void shouldRankRandomListedCandidatesInTopNSelectionOrder() {
		final Random random = new Random(258);
		final long[] scores = {0L, 1L, 0x7fL << 56, Long.MIN_VALUE, 0x81L << 56, -1L};
		for (int round = 0; round < 20; round++) {
			final int[] candidates = random.ints(-1_000, 1_000).distinct().limit(200).sorted().toArray();
			final long[] composites = new long[candidates.length];
			for (int i = 0; i < composites.length; i++) {
				composites[i] = scores[random.nextInt(scores.length)];
			}
			final int[] listed = random.ints(0, candidates.length).distinct().limit(1 + random.nextInt(40)).toArray();
			final int[] selected = FulltextPhaseOneScorer.selectTopN(candidates, composites, candidates.length, 0)
				.primaryKeys();

			final int[] ranks = FulltextPhaseOneScorer.localRanks(candidates, composites, listed);

			for (int i = 0; i < listed.length; i++) {
				assertEquals(ArrayUtils.indexOf(candidates[listed[i]], selected) + 1, ranks[i]);
			}
		}
	}

	/** Creates a finite expansion whose zero distance denotes an exact match. */
	private static Expansion finiteExpansion(Bitmap postings, ImpactView impacts, int distance) {
		return new Expansion(postings, impacts, distance, distance == 0
			? FulltextTermExactness.EXACT : FulltextTermExactness.FUZZY, 0, 1.0f);
	}

	/**
	 * Builds an expansion from postings and their impacts given as ints.
	 *
	 * @param distance the edit distance
	 * @param pairs    posting, impact, posting, impact, ...
	 * @return the expansion
	 */
	@Nonnull
	private static Expansion expansion(int distance, @Nonnull int... pairs) {
		final int[] postings = new int[pairs.length / 2];
		final byte[] impacts = new byte[pairs.length / 2];
		for (int i = 0; i < postings.length; i++) {
			postings[i] = pairs[2 * i];
			impacts[i] = (byte) pairs[2 * i + 1];
		}
		return finiteExpansion(new BaseBitmap(postings), ImpactView.of(impacts), distance);
	}

	/**
	 * Reads one lane out of a composite.
	 *
	 * @param composite the composite
	 * @param shift     the lane's bit offset
	 * @return the lane's unsigned byte value
	 */
	private static int lane(long composite, int shift) {
		return (int) ((composite >>> shift) & 0xFFL);
	}

	/**
	 * Posting-list shapes built from the keys of {@link #mixedSignKeys()}: lists
	 * holding keys of both signs or of one sign only, single records from one integer extreme to the other, and no
	 * posting at all.
	 */
	enum PostingTier {

		/** A roaring bitmap holding every key. */
		ROARING(keys -> new BaseBitmap(keys)),
		/** A sorted array holding every key, in the unsigned order it keeps its records in. */
		SORTED_ARRAY(keys -> new SortedArrayBitmap(unsignedOrder(keys))),
		/** A generic bitmap in unsigned record order whose lookup misses at the negative boundary. */
		GENERIC_ARRAY(keys -> new ArrayBitmap(
			Arrays.stream(unsignedOrder(keys)).filter(key -> key != Integer.MIN_VALUE).toArray()
		)),
		/** A roaring bitmap holding the negative keys only. */
		NEGATIVE_ROARING(keys -> new BaseBitmap(Arrays.copyOf(keys, firstNonNegative(keys)))),
		/** A sorted array holding the negative keys only, whose unsigned order is their signed order. */
		NEGATIVE_SORTED_ARRAY(keys -> new SortedArrayBitmap(Arrays.copyOf(keys, firstNonNegative(keys)))),
		/** A roaring bitmap holding the non-negative keys only. */
		NON_NEGATIVE_ROARING(keys -> new BaseBitmap(Arrays.copyOfRange(keys, firstNonNegative(keys), keys.length))),
		/** A sorted array holding the non-negative keys only. */
		NON_NEGATIVE_SORTED_ARRAY(keys ->
			new SortedArrayBitmap(Arrays.copyOfRange(keys, firstNonNegative(keys), keys.length))),
		/** A single record holding the smallest integer. */
		MIN_VALUE_RECORD(keys -> new SingleRecordBitmap(Integer.MIN_VALUE)),
		/** A single record holding a negative key. */
		NEGATIVE_RECORD(keys -> new SingleRecordBitmap(-1)),
		/** A single record holding zero. */
		ZERO_RECORD(keys -> new SingleRecordBitmap(0)),
		/** A single record holding a positive key. */
		NON_NEGATIVE_RECORD(keys -> new SingleRecordBitmap(1)),
		/** A single record holding the largest integer. */
		MAX_VALUE_RECORD(keys -> new SingleRecordBitmap(Integer.MAX_VALUE)),
		/** No posting at all. */
		EMPTY(keys -> EmptyBitmap.INSTANCE);

		/**
		 * Builds the posting list of this tier from the fixture keys.
		 */
		@Nonnull private final Function<int[], Bitmap> factory;

		/**
		 * Creates the tier.
		 *
		 * @param factory builds the posting list from the fixture keys
		 */
		PostingTier(@Nonnull Function<int[], Bitmap> factory) {
			this.factory = factory;
		}

		/**
		 * Builds the posting list of this tier.
		 *
		 * @param keys distinct keys ascending in signed order, mixing negative and non-negative ones
		 * @return the posting list
		 */
		@Nonnull
		Bitmap postingsOf(@Nonnull int[] keys) {
			return this.factory.apply(keys);
		}

	}

	/** Real formulas exercise the decided two-level rule without adding a public coefficient API. */
	@Nested
	@DisplayName("Weighted places and sources")
	class WeightedPlaces {
		/** Integer tables preserve the exact binary float value, including subnormal and halfway inputs. */
		@Test
		@DisplayName("should match exact decimal quantization for every impact and representative weight")
		void shouldMatchExactWeightTables() {
			final float[] weights = {0, Float.MIN_VALUE, 0.0625f, 0.1f, 0.3f, 1, 3, 15, 31.99f, 32,
				1e6f, Float.MAX_VALUE};
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), Map.of());
			for (final float weight : weights) {
				final char[] actual = policy.getWeightedImpacts(weight);
				assertSame(actual, policy.getWeightedImpacts(weight), "Tables must be shared by weight bits");
				assertEquals(0, actual[0]);
				final BigDecimal multiplier = new BigDecimal((double) weight).multiply(BigDecimal.valueOf(8));
				for (int impact = 1; impact < 256; impact++) {
					final int expected = multiplier.multiply(BigDecimal.valueOf(impact))
						.min(BigDecimal.valueOf(65535)).setScale(0, RoundingMode.HALF_UP).intValueExact();
					assertEquals(expected, actual[impact], "weight=" + weight + ", impact=" + impact);
				}
			}
			assertEquals(1, policy.getWeightedImpacts(0.0625f)[1]);
		}

		/** A half fixed-point unit rounds upward at both combination boundaries. */
		@Test
		@DisplayName("should round halfway bonuses and reference strengths upward")
		void shouldRoundHalfwayStrengthsUp() {
			assertEquals(2, new FulltextScoringPolicy(Map.of(), 0.5f).combine(1, 2));
			assertEquals(1, FulltextScoringPolicy.weightReferenceStrength(1));
		}

		/** Schema defaults name=3 and description=1 combine before the category place weighted 0.5. */
		@ParameterizedTest
		@CsvSource({"0, 600", "0.1, 620", "0.3, 660", "1, 800"})
		@DisplayName("Combines schema-weighted name and description, then the category source")
		void shouldCombineWeightedPlacesAtBothLevels(float t, int expected) {
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), t);
			final FulltextFormula own = formula(policy,
				weightedTerm(0, 3, 0, 1, 200), weightedTerm(1, 1, 0, 1, 100));
			final FulltextFormula target = formula(policy, weightedTerm(0, 1, 0, 9, 200));
			final ReferenceOwnerFulltextScoreAccessor reference = ReferenceOwnerFulltextScoreAccessor.create(
				target, ignored -> new BaseBitmap(1), () -> policy);
			assertNotNull(reference);
			final Result combined = FulltextScoreCombiner.combine(new int[]{1},
				new FulltextScoreAccessor[]{own, reference}, policy, Map.of());
			assertEquals(expected * 8, FulltextScoringPolicy.strength(combined.composites()[0]));
		}

		/** Expansions of one word collapse, while different words add within a place. */
		@Test
		@DisplayName("Collapses expansions of one word before adding different words")
		void shouldCollapsePlaceBeforeWeighting() {
			final ExpandedTerm a = weightedTerm(0, 3, 0, 1, 100);
			final ExpandedTerm b = weightedTerm(0, 3, 0, 1, 200);
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{a, b}, {a, b}}, null,
				defaultScoringPolicy(), Map.of(), null);
			assertEquals(1200 * 8, FulltextScoringPolicy.strength(formula.getFulltextScores(new int[]{1}, Map.of())
				.composites()[0]));
		}

		/** Dense early words must not leave raw impacts behind when later words hit only one place. */
		@Test
		@DisplayName("should match a candidate-first reference when later words touch fewer places")
		void shouldFoldOnlyCurrentWordPlaces() {
			final int placeCount = 12;
			final Expansion[] dense = new Expansion[placeCount];
			for (int place = 0; place < placeCount; place++) {
				dense[place] = new Expansion(new BaseBitmap(1, 2),
					ImpactView.of(new byte[]{(byte) (30 + place), (byte) (90 - place)}),
					0, FulltextTermExactness.EXACT, place, 1.25f);
			}
			final Expansion sparse = new Expansion(new BaseBitmap(2, 3), ImpactView.of(new byte[]{100, 50}),
				0, FulltextTermExactness.EXACT, 2, 1.25f);
			final Expansion miss = new Expansion(new BaseBitmap(9), ImpactView.of(new byte[]{120}),
				0, FulltextTermExactness.EXACT, 9, 1.25f);
			final Expansion last = new Expansion(new BaseBitmap(1), ImpactView.of(new byte[]{80}),
				0, FulltextTermExactness.EXACT, 2, 1.25f);
			final Expansion[][] words = {dense, {sparse, sparse}, {miss}, {last}};
			final int[] candidates = {1, 2, 3, 4};
			final long[] expected = new long[candidates.length];
			// Deliberately traverse candidates, then words and every place, with no reusable raw lanes or stamps.
			for (int c = 0; c < candidates.length; c++) {
				final int[] sums = new int[placeCount];
				int matched = 0;
				for (final Expansion[] word : words) {
					boolean hit = false;
					for (int place = 0; place < placeCount; place++) {
						int raw = 0;
						for (final Expansion expansion : word) {
							if (expansion.placeId() == place) {
								final int position = Arrays.binarySearch(
									expansion.postings().getArray(), candidates[c]);
								if (position >= 0) {
									hit = true;
									raw = Math.max(raw, Byte.toUnsignedInt(expansion.impacts().toArray()[position]));
								}
							}
						}
						final int weighted = BigDecimal.valueOf(raw).multiply(BigDecimal.TEN)
							.setScale(0, RoundingMode.HALF_UP).intValueExact();
						sums[place] = Math.min(65535, sums[place] + weighted);
					}
					matched += hit ? 1 : 0;
				}
				if (matched > 0) {
					final int best = Arrays.stream(sums).max().orElseThrow();
					final long others = Arrays.stream(sums).asLongStream().sum() - best;
					final int bonus = new BigDecimal((double) 0.3f).multiply(BigDecimal.valueOf(others))
						.setScale(0, RoundingMode.HALF_UP).intValueExact();
					expected[c] = ((long) matched << 56) | (255L << 48) | (255L << 40)
						| ((long) Math.min(65535, best + bonus) << FulltextScoringPolicy.STRENGTH_SHIFT);
				}
			}
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				assertArrayEquals(expected, FulltextPhaseOneScorer.scoreAll(candidates, words, strategy, null,
					defaultScoringPolicy()).composites(), strategy.name());
			}
		}

		/** Both words in the stronger name beat words spread over name and description at equal raw quality. */
		@ParameterizedTest
		@CsvSource({"0", "0.3", "1"})
		@DisplayName("should prefer kozena bunda together in name to a name and description split")
		void shouldSumWordsWithinName(float t) {
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), t);
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{
				{weightedTerm(0, 3, 0, 1, 100, 2, 100)},
				{weightedTerm(0, 3, 0, 1, 100), weightedTerm(1, 1, 0, 2, 100)}
			}, null, policy, Map.of(), null);
			final long[] scores = formula.getFulltextScores(new int[]{1, 2}, Map.of()).composites();
			assertEquals(scores[0] & FulltextScoringPolicy.QUALITY_MASK,
				scores[1] & FulltextScoringPolicy.QUALITY_MASK);
			assertEquals(600 * 8, FulltextScoringPolicy.strength(scores[0]));
			assertTrue(Long.compareUnsigned(scores[0], scores[1]) > 0);
		}

		/** An original and both parts share one word fold even when all three hit. */
		@Test
		@DisplayName("should count a split word once for place strength")
		void shouldCountSplitWordStrengthOnce() {
			final ExpandedTerm original = weightedTerm(0, 3, 0, 1, 100);
			final ExpandedTerm part = weightedTerm(0, 3, 0, 1, 200);
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{original, part, part}},
				new int[][]{{1, 2, 3}}, defaultScoringPolicy(), Map.of(), null);
			final long score = formula.getFulltextScores(new int[]{1}, Map.of()).composites()[0];
			assertEquals(600 * 8, FulltextScoringPolicy.strength(score));
			assertEquals(2, lane(score, 56));
		}

		/** Halfway weights round each word with the shared exact table before the place adds them. */
		@Test
		@DisplayName("should quantize each word before adding its place strength")
		void shouldQuantizeEachWordBeforeAdding() {
			final ExpandedTerm term = weightedTerm(0, 0.0625f, 0, 1, 1);
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{term}, {term}}, null,
				defaultScoringPolicy(), Map.of(), null);
			assertEquals(2,
				FulltextScoringPolicy.strength(formula.getFulltextScores(new int[]{1}, Map.of()).composites()[0]));
		}

		/** Each contribution is below the ceiling; their sum saturates without spilling into quality. */
		@Test
		@DisplayName("should saturate the place sum across query words")
		void shouldSaturatePlaceWordSum() {
			final ExpandedTerm term = weightedTerm(0, 20, 0, 1, 255);
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{term}, {term}}, null,
				defaultScoringPolicy(), Map.of(), null);
			final long score = formula.getFulltextScores(new int[]{1}, Map.of()).composites()[0];
			assertEquals(65535, FulltextScoringPolicy.strength(score));
			assertEquals(2, lane(score, 56));
			assertEquals(255, lane(score, 40));
		}

		/** Zero weight retains membership and every raw quality lane. */
		@Test
		@DisplayName("Zero weight keeps membership and quality but contributes no strength")
		void shouldKeepZeroWeightMembershipAndQuality() {
			final FulltextFormula zero = formula(defaultScoringPolicy(), weightedTerm(0, 0, 0, 1, 200));
			final FulltextFormula normal = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 1, 200));
			assertArrayEquals(new int[]{1}, zero.compute().getArray());
			final long score = zero.getFulltextScores(new int[]{1, 2}, Map.of()).composites()[0];
			assertEquals(0, FulltextScoringPolicy.strength(score));
			assertEquals(
				normal.getFulltextScores(new int[]{1}, Map.of()).composites()[0] & FulltextScoringPolicy.QUALITY_MASK,
				score & FulltextScoringPolicy.QUALITY_MASK);
			assertEquals(0, zero.getFulltextScores(new int[]{1, 2}, Map.of()).composites()[1]);
		}

		/** Quality always dominates even when the lower-quality place saturates strength. */
		@Test
		@DisplayName("An exact zero-weight match beats a typo with the largest possible weight")
		void shouldKeepQualityAboveAnyWeight() {
			final FulltextFormula formula = formula(defaultScoringPolicy(),
				weightedTerm(0, 0, 0, 1, 1), weightedTerm(1, Float.MAX_VALUE, 1, 2, 255));
			final Result scores = formula.getFulltextScores(new int[]{1, 2}, Map.of());
			assertEquals(65535, FulltextScoringPolicy.strength(scores.composites()[1]));
			assertTrue(Long.compareUnsigned(scores.composites()[0], scores.composites()[1]) > 0);
		}

		/** Independent repetitions, monotonic boosts, saturation and unsigned quality boundaries. */
		@Test
		@DisplayName("Strength is deterministic, monotonic and saturating below all quality bits")
		void shouldQuantizeDeterministically() {
			long previous = 0;
			for (final float weight : new float[]{0, 0.1f, 1, 3, 15, 31, 32, 100, Float.MAX_VALUE}) {
				final FulltextFormula first = formula(defaultScoringPolicy(), weightedTerm(0, weight, 0, 1, 255));
				final FulltextFormula replica = formula(defaultScoringPolicy(), weightedTerm(0, weight, 0, 1, 255));
				final long composite = first.getFulltextScores(new int[]{1}, Map.of()).composites()[0];
				assertEquals(composite, replica.getFulltextScores(new int[]{1}, Map.of()).composites()[0]);
				assertTrue(Long.compareUnsigned(composite, previous) >= 0);
				assertEquals(0, composite & 0xFFFFFFL);
				previous = composite;
			}
			assertEquals(65535, FulltextScoringPolicy.strength(previous));
			for (final long qualityBit : new long[]{1L << 40, 1L << 48, 1L << 56, Long.MIN_VALUE}) {
				assertTrue(Long.compareUnsigned(qualityBit, qualityBit - (1L << 24)) > 0);
			}
			final FulltextScoringPolicy policy = defaultScoringPolicy();
			assertEquals(52000, policy.combine(40000, 80000), "The sum cannot saturate before applying t");
			assertEquals(65535, policy.combine(60000, 120000));
			assertEquals(1, new FulltextScoringPolicy(Map.of(), Float.MIN_VALUE).combine(1, 100000));
		}

		/** The reference bonus changes order only when t admits evidence from another source. */
		@ParameterizedTest
		@CsvSource({"0, 2", "0.1, 1", "0.3, 1", "1, 1"})
		@DisplayName("A name impact 200 plus a category beats 210 only with a sufficient source bonus")
		void shouldCombineOwnAndCategoryStrength(float t, int firstPk) {
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), t);
			final FulltextFormula own = formula(policy, weightedTerm(0, 1, 0, 1, 200, 2, 210));
			final FulltextFormula target = formula(policy, weightedTerm(0, 1, 0, 9, 200));
			final ReferenceOwnerFulltextScoreAccessor reference = ReferenceOwnerFulltextScoreAccessor.create(
				target, ignored -> new BaseBitmap(1), () -> policy);
			assertNotNull(reference);
			final Result result = FulltextScoreCombiner.combine(new int[]{1, 2},
				new FulltextScoreAccessor[]{own, reference}, policy, Map.of());
			assertEquals(firstPk, FulltextPhaseOneScorer.selectTopN(new int[]{1, 2}, result.composites(), 1, 0)
				.primaryKeys()[0]);
		}

		/** Quality comes from the best source alone, while every source contributes its strength. */
		@Test
		@DisplayName("should take quality from the best source and strength from every source")
		void shouldTakeQualityFromBestSourceAndStrengthFromAllSources() {
			final FulltextFormula exact = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 1, 50));
			final FulltextFormula typo = formula(defaultScoringPolicy(), weightedTerm(0, 1, 1, 1, 200, 2, 100));
			final int[] candidates = {1, 2, 3};
			final Result exactScores = exact.getFulltextScores(candidates, Map.of());
			final Result typoScores = typo.getFulltextScores(candidates, Map.of());
			assertTrue(Long.compareUnsigned(exactScores.composites()[0] & FulltextScoringPolicy.QUALITY_MASK,
				typoScores.composites()[0] & FulltextScoringPolicy.QUALITY_MASK) > 0);
			final Result combined = FulltextScoreCombiner.combine(candidates,
				new FulltextScoreAccessor[]{exact, typo}, defaultScoringPolicy(), Map.of());
			assertEquals(exactScores.composites()[0] & FulltextScoringPolicy.QUALITY_MASK,
				combined.composites()[0] & FulltextScoringPolicy.QUALITY_MASK);
			assertEquals(defaultScoringPolicy().combine(200 * 8, (200 + 50) * 8),
				FulltextScoringPolicy.strength(combined.composites()[0]));
			assertEquals(typoScores.composites()[1], combined.composites()[1]);
			assertEquals(0, combined.composites()[2]);
			assertEquals(2, combined.matchedDocuments());
			assertEquals(exactScores.postingsWalked() + typoScores.postingsWalked(), combined.postingsWalked());
		}

		/** Copies of one reference place keep their best quality and best strength separately, never a sum. */
		@Test
		@DisplayName("should collapse distinct copies to their best quality and best strength")
		void shouldCollapseDistinctSourcesToBestQualityAndBestStrength() {
			final FulltextFormula exact = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 1, 50));
			final FulltextFormula typo = formula(defaultScoringPolicy(), weightedTerm(0, 1, 1, 1, 200, 2, 100));
			final int[] candidates = {1, 2, 3};
			final Result exactScores = exact.getFulltextScores(candidates, Map.of());
			final Result typoScores = typo.getFulltextScores(candidates, Map.of());
			for (final FulltextScoreAccessor[] copies : new FulltextScoreAccessor[][]{{exact, typo}, {typo, exact}}) {
				final Result collapsed = FulltextScoreCombiner.collapseSources(copies)
					.getFulltextScores(candidates, Map.of());
				assertEquals((exactScores.composites()[0] & FulltextScoringPolicy.QUALITY_MASK)
					| ((long) (200 * 8) << FulltextScoringPolicy.STRENGTH_SHIFT), collapsed.composites()[0]);
				assertEquals(typoScores.composites()[1], collapsed.composites()[1]);
				assertEquals(0, collapsed.composites()[2]);
				assertEquals(2, collapsed.matchedDocuments());
				assertEquals(exactScores.postingsWalked() + typoScores.postingsWalked(), collapsed.postingsWalked());
			}
			assertSame(exact, FulltextScoreCombiner.collapseSources(new FulltextScoreAccessor[]{exact}));
			assertThrows(GenericEvitaInternalError.class,
				() -> FulltextScoreCombiner.collapseSources(new FulltextScoreAccessor[0]));
		}

		/** One source, several sources and a collapsed source all score with the requesting ordering's weights. */
		@Test
		@DisplayName("should score every combined source with the weights of the requesting ordering")
		void shouldScoreEverySourceWithOrderingWeights() {
			final Place name = new Place(null, FulltextFieldKey.attribute("name"));
			final Map<Place, Float> weights = Map.of(name, 3f);
			final FulltextFormula first = placed(name, weightedTerm(0, 1, 0, 1, 200));
			final FulltextFormula second = placed(name, weightedTerm(0, 1, 0, 2, 100));
			final FulltextScoreAccessor[] both = {first, second};
			final int[] candidates = {1, 2};

			final Result unweighted = FulltextScoreCombiner.combine(candidates, new FulltextScoreAccessor[]{first},
				defaultScoringPolicy(), Map.of());
			final Result single = FulltextScoreCombiner.combine(candidates, new FulltextScoreAccessor[]{first},
				defaultScoringPolicy(), weights);
			final Result several = FulltextScoreCombiner.combine(candidates, both, defaultScoringPolicy(), weights);
			final Result collapsed = FulltextScoreCombiner.collapseSources(both).getFulltextScores(candidates, weights);

			assertEquals(200 * 8, FulltextScoringPolicy.strength(unweighted.composites()[0]));
			assertEquals(600 * 8, FulltextScoringPolicy.strength(single.composites()[0]));
			for (final Result result : new Result[]{several, collapsed}) {
				assertEquals(600 * 8, FulltextScoringPolicy.strength(result.composites()[0]));
				assertEquals(300 * 8, FulltextScoringPolicy.strength(result.composites()[1]));
			}
		}

		/** A key present on both sides keeps its best copy, other keys stay apart and the merged copies stay intact. */
		@Test
		@DisplayName("should merge equally keyed sources to their best copy and keep other keys apart")
		void shouldMergeEquallyKeyedSourcesToTheirBestCopy() {
			final FulltextFormula exact = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 1, 50));
			final FulltextFormula typo = formula(defaultScoringPolicy(), weightedTerm(0, 1, 1, 1, 200, 2, 100));
			final FulltextFormula other = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 3, 100));
			final int[] candidates = {1, 2, 3};
			final Map<Object, FulltextScoreAccessor> sources = new LinkedHashMap<>();
			sources.put("place", exact);
			final Map<String, FulltextScoreAccessor> copies = new LinkedHashMap<>();
			copies.put("place", typo);
			copies.put("other", other);

			FulltextScoreCombiner.mergeSources(sources, copies);

			assertEquals(List.of("place", "other"), List.copyOf(sources.keySet()));
			assertSame(other, sources.get("other"));
			assertEquals(Map.of("place", typo, "other", other), copies);
			final long[] merged = sources.get("place").getFulltextScores(candidates, Map.of()).composites();
			final long exactFirst = exact.getFulltextScores(candidates, Map.of()).composites()[0];
			assertEquals((exactFirst & FulltextScoringPolicy.QUALITY_MASK)
				| ((long) (200 * 8) << FulltextScoringPolicy.STRENGTH_SHIFT), merged[0]);
			assertEquals(typo.getFulltextScores(candidates, Map.of()).composites()[1], merged[1]);
			assertEquals(0, merged[2]);
		}

		/** Copies of one search in a formula tree collapse by identity; a scoring search without one is refused. */
		@Test
		@DisplayName("should group formula-tree sources by their structural search identity")
		void shouldGroupFormulaTreeSourcesBySearchIdentity() {
			final TextMatches text = textMatches("quartz");
			final SourceIdentity entity = new SourceIdentity(text, "product", Locale.ENGLISH, null);
			final SourceIdentity reference = new SourceIdentity(text, "product", Locale.ENGLISH, "brand");
			final FulltextFormula exact = identified(entity, weightedTerm(0, 1, 0, 1, 50));
			final FulltextFormula typo = identified(entity, weightedTerm(0, 1, 1, 1, 200, 2, 100));
			final FulltextFormula referenced = identified(reference, weightedTerm(0, 1, 0, 3, 100));
			final FulltextFormula anonymous = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 4, 10));
			final int[] candidates = {1, 2, 3};

			final Map<SourceIdentity, FulltextScoreAccessor> sources =
				FulltextScoreCombiner.findSources(new OrFormula(exact, typo, referenced));

			assertEquals(List.of(entity, reference), List.copyOf(sources.keySet()));
			assertSame(referenced, sources.get(reference));
			assertArrayEquals(
				FulltextScoreCombiner.collapseSources(new FulltextScoreAccessor[]{exact, typo})
					.getFulltextScores(candidates, Map.of()).composites(),
				sources.get(entity).getFulltextScores(candidates, Map.of()).composites());
			assertThrows(GenericEvitaInternalError.class,
				() -> FulltextScoreCombiner.findSources(new OrFormula(exact, anonymous)));
		}

		/** Scores reflect the policy applied to the same posting in two places. */
		@Test
		@DisplayName("Keeps formulas opaque and follows effective weights, grouping and the scoring coefficient")
		void shouldApplyEffectiveScoringPolicyToTheSamePosting() {
			final FulltextFieldKey name = FulltextFieldKey.attribute("name");
			final FulltextScoringPolicy schema = new FulltextScoringPolicy(Map.of(name, 1f), Map.of());
			final FulltextScoringPolicy changed = new FulltextScoringPolicy(Map.of(name, 4f), Map.of());
			// Preparation resolves the schema weight into the expansion before constructing the formula.
			final ExpandedTerm base = weightedTerm(0, schema.weight(name), 0, 1, 200);
			final ExpandedTerm other = new ExpandedTerm(1, base.term(), base.postings(), base.impacts(),
				base.distance(), base.exactness(), 1, 1);
			final ExpandedTerm weight = new ExpandedTerm(base.fieldId(), base.term(), base.postings(), base.impacts(),
				base.distance(), base.exactness(), base.placeId(), 3);
			final ExpandedTerm grouping = new ExpandedTerm(base.fieldId(), base.term(), base.postings(), base.impacts(),
				base.distance(), base.exactness(), 1, base.weight());
			final ExpandedTerm schemaWeight = new ExpandedTerm(
				base.fieldId(), base.term(), base.postings(), base.impacts(),
				base.distance(), base.exactness(), base.placeId(), changed.weight(name)
			);
			final FulltextFormula original = formula(schema, base, other);
			final FulltextFormula control = formula(schema, base, other);
			assertTrue(original.getKey().isOpaque());
			assertNotEquals(original.getKey(), control.getKey());
			final int[] keys = {1};
			final long score = original.getFulltextScores(keys, Map.of()).composites()[0];
			final FormulaScores explanation = original.explainFulltextScores(keys, Map.of());
			assertEquals(score, control.getFulltextScores(keys, Map.of()).composites()[0]);
			assertThat(control.explainFulltextScores(keys, Map.of())).usingRecursiveComparison()
				.ignoringFields("source").isEqualTo(explanation);
			assertNotEquals(score, formula(schema, weight, other).getFulltextScores(keys, Map.of()).composites()[0],
				"effective place weight");
			assertNotEquals(score, formula(schema, grouping, other).getFulltextScores(keys, Map.of()).composites()[0],
				"place grouping");
			assertNotEquals(score, formula(new FulltextScoringPolicy(Map.of(name, 1f), 0), base, other)
				.getFulltextScores(keys, Map.of()).composites()[0], "scoring coefficient");
			assertNotEquals(score, formula(changed, schemaWeight, other)
				.getFulltextScores(keys, Map.of()).composites()[0], "schema weight");
			for (final LongHashFunction function : new LongHashFunction[]{
				LongHashFunction.xx3(), LongHashFunction.xx(), LongHashFunction.city_1_1()}) {
				final long first = schema.computeHash(function);
				assertEquals(first, schema.computeHash(function));
				assertNotEquals(first, changed.computeHash(function));
			}
		}

		/** Weights inserted in opposite orders hash alike, while a weight under another reference name does not. */
		@Test
		@DisplayName("should hash schema weights independently of their insertion order")
		void shouldHashWeightsIndependentlyOfInsertionOrder() {
			final FulltextFieldKey name = FulltextFieldKey.attribute("name");
			final FulltextFieldKey body = FulltextFieldKey.associatedData("body");
			final FulltextFieldKey label = FulltextFieldKey.referenceAttribute("brand", "label");
			final Map<FulltextFieldKey, Float> forward = new LinkedHashMap<>();
			forward.put(name, 3f);
			forward.put(body, 1f);
			forward.put(label, 2f);
			final Map<FulltextFieldKey, Float> backward = new LinkedHashMap<>();
			backward.put(label, 2f);
			backward.put(body, 1f);
			backward.put(name, 3f);
			final Map<FulltextFieldKey, Float> renamed = new LinkedHashMap<>(forward);
			renamed.remove(label);
			renamed.put(FulltextFieldKey.referenceAttribute("category", "label"), 2f);

			for (final LongHashFunction function : new LongHashFunction[]{
				LongHashFunction.xx3(), LongHashFunction.xx(), LongHashFunction.city_1_1()}) {
				final long hash = new FulltextScoringPolicy(forward, Map.of()).computeHash(function);
				assertEquals(hash, new FulltextScoringPolicy(backward, Map.of()).computeHash(function));
				assertNotEquals(hash, new FulltextScoringPolicy(renamed, Map.of()).computeHash(function));
			}
		}
	}

	/** Creates one weighted real posting source. */
	private static ExpandedTerm weightedTerm(int place, float weight, int distance, int... pairs) {
		final Expansion raw = expansion(distance, pairs);
		return new ExpandedTerm(place, "word", raw.postings(), raw.impacts(), distance, raw.exactness(), place, weight);
	}

	/** Creates a one-word formula retaining explicit effective policy and real postings. */
	private static FulltextFormula formula(FulltextScoringPolicy policy, ExpandedTerm... expansions) {
		return new FulltextFormula(new ExpandedTerm[][]{expansions}, null, policy, Map.of(), null);
	}

	/** Creates a one-word formula whose terms belong to `place`, so an ordering weight of that place applies. */
	private static FulltextFormula placed(Place place, ExpandedTerm... expansions) {
		return new FulltextFormula(new ExpandedTerm[][]{expansions}, null, defaultScoringPolicy(),
			Map.of(0, place), null);
	}

	/** Creates a one-word formula carrying the structural identity of the search it was prepared for. */
	private static FulltextFormula identified(SourceIdentity identity, ExpandedTerm... expansions) {
		final String reference = identity.referenceContext();
		final FulltextFieldKey field = reference == null ?
			FulltextFieldKey.attribute("name") : FulltextFieldKey.referenceAttribute(reference, "name");
		return new FulltextFormula(
			new ExpandedTerm[][]{expansions}, null, defaultScoringPolicy(), Map.of(0, new Place(null, field)), identity
		);
	}

	@Nested
	@DisplayName("Counting rule")
	class CountingRule {

		@Test
		@DisplayName("A token counts once however many of its expansions hit, keeping the best lanes")
		void shouldCountTokenOnceAcrossItsExpansions() {
			for (MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(
					new int[]{3, 7, 11},
					new Expansion[][]{{expansion(1, 7, 200), expansion(0, 7, 100, 11, 90)}},
					10,
					strategy
				);
				assertArrayEquals(new int[]{7, 11}, result.primaryKeys(), strategy.name());
				final long seven = result.composites()[0];
				assertEquals(1, lane(seven, 56), "matched tokens of 7");
				assertEquals(255, lane(seven, 48), "7 matched at distance zero");
				assertEquals(255, lane(seven, 40), "7 matched the exact class");
				assertEquals(200 * 8, FulltextScoringPolicy.strength(seven),
					"impact of 7 is the maximum across expansions");
				assertEquals(1, lane(result.composites()[1], 56), "matched tokens of 11");
				assertEquals(2, result.matchedDocuments());
			}
		}

		@Test
		@DisplayName("Two tokens hitting one entity count twice")
		void shouldCountDistinctTokens() {
			for (MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(
					new int[]{3, 7, 11},
					new Expansion[][]{{expansion(0, 7, 200)}, {expansion(0, 7, 10)}},
					10,
					strategy
				);
				assertArrayEquals(new int[]{7}, result.primaryKeys());
				assertEquals(2, lane(result.composites()[0], 56), strategy.name());
				assertEquals(210 * 8, FulltextScoringPolicy.strength(result.composites()[0]), strategy.name());
			}
		}

		@Test
		@DisplayName("An expansion at a distance of 127 or more never overrides a closer one of the same token")
		void shouldKeepTheBestTypoLaneWhenADistantExpansionAlsoHits() {
			final Expansion exact = expansion(0, 1, 10);
			final Expansion distant = expansion(200, 1, 10);
			for (MergeStrategy strategy : MergeStrategy.values()) {
				for (Expansion[] expansions : new Expansion[][]{{exact, distant}, {distant, exact}}) {
					final Result result = scoreTopN(
						new int[]{1}, new Expansion[][]{expansions}, 1, strategy
					);
					final long composite = result.composites()[0];
					final String message = strategy.name() + ", distance " + expansions[0].distance() + " first";
					assertEquals(255, lane(composite, 48), message);
					assertEquals(255, lane(composite, 40), message);
					assertEquals(1L << 56 | 255L << 48 | 255L << 40 | 80L << 24, composite, message);
				}
			}
		}

		@Test
		@DisplayName("A distant matched word contributes its unsigned distance to the sum")
		void shouldSumUnsignedDistancesAcrossTokens() {
			final Expansion[] exact = {expansion(0, 1, 10)};
			final Expansion[] distant = {expansion(200, 1, 10)};
			for (MergeStrategy strategy : MergeStrategy.values()) {
				for (Expansion[][] tokens : new Expansion[][][]{{exact, distant}, {distant, exact}}) {
					final Result result = scoreTopN(new int[]{1}, tokens, 1, strategy);
					final long composite = result.composites()[0];
					final String message = strategy.name() + ", distance " + tokens[0][0].distance() + " first";
					assertEquals(2, lane(composite, 56), message);
					assertEquals(55, lane(composite, 48), message);
					assertEquals(254, lane(composite, 40), message);
				}
			}
		}

	}

	@Nested
	@DisplayName("Ranking")
	class Ranking {
		/** Additive exactness uses the matching class, including when a prefix has zero distance. */
		@Test
		@DisplayName("Keeps exactness independent of zero prefix distance in every merge")
		void shouldUseExplicitExactness() {
			// the roaring-backed and the sorted-array tier take the two different paths of the skipping merge
			final Bitmap[][] tiers = {
				{new BaseBitmap(1), new BaseBitmap(2, 3), new BaseBitmap(2)},
				{new SortedArrayBitmap(1), new SortedArrayBitmap(2, 3), new SortedArrayBitmap(2)}
			};
			for (final Bitmap[] postings : tiers) {
				final Expansion exact = new Expansion(postings[0], ImpactView.of(new byte[]{1}), 0,
					FulltextTermExactness.EXACT, 0, 1.0f);
				final Expansion prefix = new Expansion(postings[1], ImpactView.of(new byte[]{100, 100}), 0,
					FulltextTermExactness.PREFIX, 0, 1.0f);
				final Expansion fuzzy = new Expansion(postings[2], ImpactView.of(new byte[]{120}), 1,
					FulltextTermExactness.FUZZY, 0, 1.0f);
				for (final MergeStrategy strategy : MergeStrategy.values()) {
					final String scenario = postings[0].getClass().getSimpleName() + " / " + strategy.name();
					final Result result = scoreTopN(new int[]{1, 2, 3},
						new Expansion[][]{{prefix, fuzzy, exact}}, 3, strategy);
					assertArrayEquals(new int[]{1, 2, 3}, result.primaryKeys(), scenario);
					assertEquals(255, lane(result.composites()[0], 48), scenario);
					assertEquals(254, lane(result.composites()[1], 40), scenario);
					assertEquals(254, lane(result.composites()[2], 40), scenario);
					assertEquals(255, lane(result.composites()[1], 48), scenario);
				}
			}
		}

		@Test
		@DisplayName("Lanes rank in order: matched words, total typo distance, total exactness, impact")
		void shouldRankByLanesInOrder() {
			// expected order, computed by hand:
			// 1 - both tokens, exact                      -> first
			// 2 - both tokens, but only through typos      -> second (matched tokens beat exactness)
			// 3 - one token, exact, low impact             -> third
			// 4 - one token, distance 1, high impact       -> fourth (exactness beats impact)
			// 5 - one token, distance 2, high impact       -> fifth  (smaller distance wins among typo-only)
			// 6 - nothing                                 -> absent
			final Result result = scoreTopN(
				new int[]{1, 2, 3, 4, 5, 6},
				new Expansion[][]{
					{expansion(0, 1, 10, 3, 5), expansion(1, 2, 250, 4, 250), expansion(2, 5, 250)},
					{expansion(0, 1, 10), expansion(1, 2, 250)}
				},
				10, (int[][]) null
			);
			assertArrayEquals(new int[]{1, 2, 3, 4, 5}, result.primaryKeys());
			assertEquals(5, result.matchedDocuments());
			assertEquals(7, result.postingsWalked());
			for (int i = 1; i < result.composites().length; i++) {
				assertTrue(result.composites()[i - 1] > result.composites()[i], "composites not descending at " + i);
			}
		}

		@Test
		@DisplayName("A candidate matching 128 or more tokens ranks above one matching fewer")
		void shouldRankByMatchedTokensBeyond127() {
			// 128 tokens hit candidate 1; only the first one hits candidate 2 - the matched-token lane of candidate 1
			// sets the composite's top bit
			final Expansion[][] tokens = new Expansion[128][];
			tokens[0] = new Expansion[]{expansion(0, 1, 10, 2, 10)};
			for (int i = 1; i < tokens.length; i++) {
				tokens[i] = new Expansion[]{expansion(0, 1, 10)};
			}
			for (MergeStrategy strategy : MergeStrategy.values()) {
				final Result top = scoreTopN(new int[]{1, 2}, tokens, 1, strategy);
				assertArrayEquals(new int[]{1}, top.primaryKeys(), strategy.name());
				assertEquals(128, lane(top.composites()[0], 56), strategy.name());
				final Result both = scoreTopN(new int[]{1, 2}, tokens, 2, strategy);
				assertArrayEquals(new int[]{1, 2}, both.primaryKeys(), strategy.name());
			}
		}

		@Test
		@DisplayName("Equal composites are ordered by ascending primary key")
		void shouldBreakTiesByPrimaryKey() {
			final Result result = scoreTopN(
				new int[]{4, 8, 15, 16, 23, 42},
				new Expansion[][]{{expansion(0, 4, 9, 8, 9, 15, 9, 16, 9, 23, 9, 42, 9)}},
				3, (int[][]) null
			);
			assertArrayEquals(new int[]{4, 8, 15}, result.primaryKeys());
			assertEquals(6, result.matchedDocuments());
		}

		@Test
		@DisplayName("Fewer matches than requested returns only the matches; no candidates returns nothing")
		void shouldReturnOnlyMatches() {
			final Result some = scoreTopN(
				new int[]{1, 2, 3}, new Expansion[][]{{expansion(0, 2, 7)}, {}}, 10, (int[][]) null
			);
			assertArrayEquals(new int[]{2}, some.primaryKeys());
			final Result none = scoreTopN(
				new int[0], new Expansion[][]{{expansion(0, 2, 7)}}, 10, (int[][]) null
			);
			assertEquals(0, none.primaryKeys().length);
			assertEquals(0, none.matchedDocuments());
		}

	}

	@Nested
	@DisplayName("Merge strategies")
	class MergeStrategies {

		@Test
		@DisplayName("Every merge scores exactly like a naive lookup, on every tier of posting list")
		void shouldScoreLikeNaiveLookupWithEveryStrategy() {
			final Random random = new Random(2026);
			// several roaring containers, so the whole-list decode and the ranks cross container boundaries
			final int bound = 300_000;
			for (int round = 0; round < 120; round++) {
				final int[] candidates = randomCandidates(random, bound);
				final int tokenCount = 1 + random.nextInt(4);
				final Expansion[][] tokens = new Expansion[tokenCount][];
				for (int t = 0; t < tokenCount; t++) {
					final int expansionCount = random.nextInt(4);
					tokens[t] = new Expansion[expansionCount];
					for (int e = 0; e < expansionCount; e++) {
						final Bitmap postings = randomPostings(random, bound);
						final byte[] impacts = new byte[postings.size()];
						random.nextBytes(impacts);
						tokens[t][e] = finiteExpansion(postings, ImpactView.of(impacts), random.nextInt(3));
					}
				}
				final int topN = 1 + random.nextInt(50);
				final Result expected = naiveScore(candidates, tokens, topN);
				for (MergeStrategy strategy : MergeStrategy.values()) {
					final Result actual = scoreTopN(candidates, tokens, topN, strategy);
					final String message = "round " + round + " " + strategy;
					assertArrayEquals(expected.primaryKeys(), actual.primaryKeys(), message);
					assertArrayEquals(expected.composites(), actual.composites(), message);
					assertEquals(expected.matchedDocuments(), actual.matchedDocuments(), message);
				}
			}
		}

		@Test
		@DisplayName("Every merge reads the right impact on lists around the batch size, roaring or positional")
		void shouldScoreLikeNaiveLookupAroundBatchSize() {
			final Random random = new Random(256);
			// one posting short of a full batch, exactly one batch, one posting over, and two full batches
			for (final int postingCount : new int[]{255, 256, 257, 512}) {
				final int[] postings = new int[postingCount];
				for (int i = 0; i < postingCount; i++) {
					// several roaring containers, so the whole-list decode and the ranks cross container boundaries
					postings[i] = i * 300;
				}
				// random bytes rather than a pattern: a pattern repeating every 256 postings would hide an impact read
				// one whole batch off
				final byte[] impacts = new byte[postingCount];
				random.nextBytes(impacts);
				// every other candidate is a posting, and the last one lies past the last posting, so hits and misses
				// interleave and the postings run out first
				final int[] candidates = new int[2 * postingCount];
				for (int i = 0; i < candidates.length; i++) {
					candidates[i] = i * 150;
				}
				for (final Bitmap tier : new Bitmap[]{new BaseBitmap(postings), new SortedArrayBitmap(postings)}) {
					final Expansion[][] tokens = {{finiteExpansion(tier, ImpactView.of(impacts), 0)}};
					final Result expected = naiveScore(candidates, tokens, postingCount);
					for (final MergeStrategy strategy : MergeStrategy.values()) {
						final Result actual = scoreTopN(candidates, tokens, postingCount, strategy);
						final String message = postingCount + " " + tier.getClass().getSimpleName() + " " + strategy;
						assertEquals(postingCount, actual.matchedDocuments(), message);
						assertArrayEquals(expected.primaryKeys(), actual.primaryKeys(), message);
						assertArrayEquals(expected.composites(), actual.composites(), message);
					}
				}
			}
		}

		@Test
		@DisplayName("Every merge reads a posting's impact in the posting list's unsigned record order")
		void shouldReadImpactsInUnsignedRecordOrder() {
			// a roaring list orders -1 after 1 (unsigned) and its impacts follow that order; a signed decode would put
			// -1 first and hand candidate 1 the impact of -1
			final Expansion[][] tokens = {
				{finiteExpansion(new BaseBitmap(1, -1), ImpactView.of(new byte[]{10, (byte) 200}), 0)}
			};
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(new int[]{1}, tokens, 1, strategy);
				assertArrayEquals(new int[]{1}, result.primaryKeys(), strategy.name());
				assertEquals(10 * 8, FulltextScoringPolicy.strength(result.composites()[0]), strategy.name());
			}
		}

		@Test
		@DisplayName("Posting-driven merges reuse the scratch buffer and request no iterator from either small tier")
		void shouldReadSmallTiersWithoutAllocatingIterators() {
			final AtomicReference<int[]> scratch = new AtomicReference<>();
			final Bitmap single = new SingleRecordBitmap(3) {
				@Override
				public OfInt iterator() {
					return fail("A single posting should be read directly");
				}

				@Override
				public int[] getArray() {
					return fail("A single posting should not need a new array");
				}
			};
			final Bitmap array = new SortedArrayBitmap(new int[]{1, 2, -1}) {
				@Override
				public OfInt iterator() {
					return fail("Array postings should be copied directly");
				}

				@Override
				public int copyRecordsTo(int start, @Nonnull int[] destination) {
					final int[] previous = scratch.getAndSet(destination);
					if (previous != null) {
						assertSame(previous, destination, "Across expansions and scoring calls");
					}
					return super.copyRecordsTo(start, destination);
				}
			};
			final Expansion[][] tokens = {
				{finiteExpansion(single, ImpactView.of(new byte[]{45}), 0)},
				{finiteExpansion(array, ImpactView.of(new byte[]{10, 20, (byte) 200}), 0)}
			};
			for (final MergeStrategy strategy : new MergeStrategy[]{MergeStrategy.LINEAR, MergeStrategy.GALLOPING}) {
				final Result result = scoreTopN(new int[]{1, 2, 3, 4}, tokens, 4, strategy);
				assertArrayEquals(new int[]{3, 2, 1}, result.primaryKeys(), strategy.name());
				assertEquals(45 * 8, FulltextScoringPolicy.strength(result.composites()[0]), strategy.name());
				assertEquals(20 * 8, FulltextScoringPolicy.strength(result.composites()[1]), strategy.name());
				assertEquals(10 * 8, FulltextScoringPolicy.strength(result.composites()[2]), strategy.name());
				final Result mixed = scoreTopN(new int[]{-1, 1, 2, 3}, tokens, 4, strategy);
				assertArrayEquals(new int[]{-1, 3, 2, 1}, mixed.primaryKeys(), strategy.name());
				assertEquals(200 * 8, FulltextScoringPolicy.strength(mixed.composites()[0]), strategy.name());
			}
			assertNotNull(scratch.get(), "The sorted tier should copy into the reusable scratch buffer");
		}

		/**
		 * Checks both impact positions when the generic bitmap reports a miss for the first possible negative key.
		 *
		 * @param strategy requested strategy for each merge
		 */
		@ParameterizedTest
		@EnumSource(MergeStrategy.class)
		@DisplayName("Scores both signs when generic bitmap lookup misses at the sign boundary")
		void shouldScoreBothSignsWhenGenericBitmapLacksMinimumKey(@Nonnull MergeStrategy strategy) {
			final Expansion[][] tokens = {
				{finiteExpansion(new ArrayBitmap(1, -1), ImpactView.of(new byte[]{10, (byte) 200}), 0)}
			};
			final Result result = scoreTopN(new int[]{-1, 1}, tokens, 2, strategy);
			assertEquals(2, result.matchedDocuments());
			assertArrayEquals(new int[]{-1, 1}, result.primaryKeys());
			assertEquals(200 * 8, FulltextScoringPolicy.strength(result.composites()[0]));
			assertEquals(10 * 8, FulltextScoringPolicy.strength(result.composites()[1]));
		}

		/**
		 * Counts decodes of one expansion while forcing both sign runs to read the posting feed.
		 *
		 * @param strategy posting-driven merge forced for both runs
		 */
		@ParameterizedTest
		@EnumSource(value = MergeStrategy.class, names = {"LINEAR", "GALLOPING"})
		@DisplayName("Reuses one Roaring decode when both sign runs read the posting feed")
		void shouldDecodeOnceWhenBothSignRunsReadTheFeed(@Nonnull MergeStrategy strategy) {
			final AtomicInteger decodes = new AtomicInteger();
			final PersistentRoaringBitmap postings = new PersistentRoaringBitmap() {
				/** Counts bulk decodes while preserving the original posting order. */
				@Override
				public int decodeInto(@Nonnull int[] target) {
					decodes.incrementAndGet();
					return super.decodeInto(target);
				}
			};
			postings.add(1, 2, -2, -1);
			final Expansion[][] tokens = {
				{finiteExpansion(new BaseBitmap(postings), ImpactView.of(new byte[]{10, 20, 30, 40}), 0)}
			};
			final int[] candidates = {-2, -1, 1, 2};
			final Result expected = naiveScore(candidates, tokens, candidates.length);
			final Result actual = scoreTopN(candidates, tokens, candidates.length, strategy);
			assertArrayEquals(expected.primaryKeys(), actual.primaryKeys());
			assertArrayEquals(expected.composites(), actual.composites());
			assertEquals(1, decodes.get());
		}

		/**
		 * Compares full scores across sign boundaries and adaptive strategy transitions.
		 *
		 * @param strategy requested strategy for each merge
		 * @param tier shape of the posting list
		 */
		@ParameterizedTest(name = "{0} merge, {1} posting list")
		@MethodSource("io.evitadb.index.fulltext.FulltextPhaseOneScorerTest#mergesAndTiers")
		@DisplayName("Every merge scores negative primary keys beside non-negative ones like a naive lookup")
		void shouldScoreMixedSignKeysLikeNaiveLookup(@Nonnull MergeStrategy strategy, @Nonnull PostingTier tier) {
			// candidates ascend signed, so the negative keys lead them; a posting list keeps its records unsigned, so
			// the negative keys trail it
			final int[] keys = mixedSignKeys();
			final Bitmap postings = tier.postingsOf(keys);
			// the oracle reads the impacts in the list's iterator order, which the generic tier's feed reads too, so
			// that order is pinned to the unsigned order of the list's keys, computed without the iterator
			assertArrayEquals(unsignedOrder(signedAscending(postings.getArray())), recordOrder(postings));
			final byte[] impacts = new byte[postings.size()];
			new Random(-1).nextBytes(impacts);
			final Expansion[][] tokens = {{finiteExpansion(postings, ImpactView.of(impacts), 0)}};
			final int[] negativeKeys = Arrays.copyOf(keys, firstNonNegative(keys));
			final int[] nonNegativeKeys = Arrays.copyOfRange(keys, negativeKeys.length, keys.length);
			final int[][] candidateSets = {
				// every key: each run is priced by its own candidates against the postings it may walk - the 303
				// non-negative ones against the whole list of 5,305, the 5,002 negative ones against its negative tail
				// - and on the lists of both signs both runs merge linearly
				keys,
				// a negative key beside one non-negative key: both runs skip through the long list
				{-1, 1},
				// hits and misses at both integer extremes, around zero and at every container boundary
				{
					Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -70_001, -70_000, -5_001, -5_000, -2, -1, 0, 1, 2, 300,
					65_535, 70_000, 70_001, 70_002, Integer.MAX_VALUE - 1, Integer.MAX_VALUE
				},
				// one sign only, and no candidate at all
				{Integer.MIN_VALUE, -70_000, -4_000, -1},
				{0, 1, 299, 70_001, Integer.MAX_VALUE},
				{},
				// on the lists of both signs the two runs choose unlike merges, so the posting feed passes between
				// them: linear, then skipping (303 against 5,305, then 1 against 5,002)
				signedAscending(nonNegativeKeys, new int[]{-1}),
				// skipping, then linear on a feed the first run never read (1 against 5,305, then 5,002 against 5,002)
				signedAscending(negativeKeys, new int[]{1}),
				// galloping, then linear on the same feed (50,001 against 5,305, then 5,002 against 5,002)
				signedAscending(negativeKeys, IntStream.rangeClosed(0, 50_000).toArray()),
				// skipping, then galloping (1 against 5,305, then 60,001 against 5,002)
				signedAscending(
					new int[]{Integer.MIN_VALUE, 1}, IntStream.rangeClosed(-60_000, -1).toArray()
				)
			};
			for (int set = 0; set < candidateSets.length; set++) {
				final int[] candidates = candidateSets[set];
				final int topN = Math.max(1, candidates.length);
				final Result expected = naiveScore(candidates, tokens, topN);
				final Result actual = scoreTopN(candidates, tokens, topN, strategy);
				final String message = "candidate set " + set;
				assertArrayEquals(expected.primaryKeys(), actual.primaryKeys(), message);
				assertArrayEquals(expected.composites(), actual.composites(), message);
				assertEquals(expected.matchedDocuments(), actual.matchedDocuments(), message);
			}
		}

		/**
		 * Several expansions of each word write the same per-candidate typo, exactness and impact lanes from both sign
		 * runs, while the posting feed moves from one tier of list to another between them.
		 *
		 * @param strategy requested strategy for each merge
		 */
		@ParameterizedTest
		@EnumSource(MergeStrategy.class)
		@DisplayName("Every merge keeps each word's best lanes across both sign runs of several expansions")
		void shouldKeepWordLanesAcrossSignRunsOfSeveralExpansions(@Nonnull MergeStrategy strategy) {
			final int[] keys = mixedSignKeys();
			final Random random = new Random(11);
			// each word holds a list of both signs, one of negative keys only and one of non-negative keys only, each
			// with its own distance and exactness, and consecutive expansions alternate the tier the feed reads
			final Expansion[][] tokens = {
				{
					randomExpansion(random, new TransactionalBitmap(sample(random, keys, 2)), 2,
						FulltextTermExactness.FUZZY),
					randomExpansion(random, PostingTier.NEGATIVE_SORTED_ARRAY.postingsOf(sample(random, keys, 40)), 0,
						FulltextTermExactness.EXACT),
					randomExpansion(random, PostingTier.NON_NEGATIVE_ROARING.postingsOf(sample(random, keys, 3)), 0,
						FulltextTermExactness.PREFIX)
				},
				{
					randomExpansion(random, PostingTier.GENERIC_ARRAY.postingsOf(sample(random, keys, 30)), 1,
						FulltextTermExactness.FUZZY),
					randomExpansion(random, PostingTier.SORTED_ARRAY.postingsOf(sample(random, keys, 50)), 0,
						FulltextTermExactness.EXACT),
					randomExpansion(random, PostingTier.NEGATIVE_RECORD.postingsOf(keys), 3,
						FulltextTermExactness.FUZZY)
				}
			};
			final int[][] candidateSets = {
				keys,
				{-1, 1},
				{Integer.MIN_VALUE, -70_000, -2, -1, 0, 1, 2, 70_000, Integer.MAX_VALUE},
				signedAscending(Arrays.copyOf(keys, firstNonNegative(keys)), IntStream.rangeClosed(0, 50_000).toArray())
			};
			for (int set = 0; set < candidateSets.length; set++) {
				final int[] candidates = candidateSets[set];

				final Result expected = naiveScore(candidates, tokens, candidates.length);
				final Result actual = scoreTopN(candidates, tokens, candidates.length, strategy);

				final String message = "candidate set " + set;
				assertArrayEquals(expected.primaryKeys(), actual.primaryKeys(), message);
				assertArrayEquals(expected.composites(), actual.composites(), message);
				assertEquals(expected.matchedDocuments(), actual.matchedDocuments(), message);
			}
		}

		/**
		 * Reads the impacts of a bucket the way the dictionary hands them out - chunked by roaring container - so the
		 * run of negative candidates enters the impact reader two chunks past the one the first run left it in.
		 *
		 * @param strategy requested strategy for each merge
		 */
		@ParameterizedTest
		@EnumSource(MergeStrategy.class)
		@DisplayName("Every merge reads both sign runs from a bucket whose impacts are chunked by container")
		void shouldScoreBothSignRunsFromChunkedBucketImpacts(@Nonnull MergeStrategy strategy) {
			final TransactionalBucketBPlusTree<Integer> tree =
				new TransactionalBucketBPlusTree<>(5, Integer.class, null);
			tree.enableImpacts();
			final Map<Integer, Integer> impactOf = CollectionUtils.createHashMap(200);
			final Random random = new Random(5);
			// two containers of each sign, 200 records in all - more than a bucket's array tier holds, so the bucket is
			// a roaring bitmap whose impacts are kept as one chunk per container
			for (final int container : new int[]{0, 1, 0xFFFE, 0xFFFF}) {
				for (int i = 0; i < 50; i++) {
					final int key = (container << 16) | (i * 7);
					final int impact = random.nextInt(256);
					tree.addRecord(1, key, (byte) impact);
					impactOf.put(key, impact);
				}
			}
			final BucketCursor<Integer> cursor = tree.cursor();
			assertTrue(cursor.next());
			final Bitmap postings = cursor.records();
			assertInstanceOf(RoaringBitmapBackedBitmap.class, postings);
			final Expansion[][] tokens = {{finiteExpansion(postings, cursor.impacts(), 0)}};
			// a hit and a miss for every other record of the first container and of both negative ones, none in the
			// second container, so the first run leaves the reader in the first chunk
			final int[] candidates = IntStream.of(0, 0xFFFE, 0xFFFF)
				.flatMap(container -> IntStream.range(0, 25)
					.flatMap(i -> IntStream.of((container << 16) | (i * 14), (container << 16) | (i * 14 + 1))))
				.sorted()
				.toArray();

			final long[] composites = FulltextPhaseOneScorer.scoreAll(
				candidates, tokens, strategy, null, defaultScoringPolicy()
			).composites();

			for (int i = 0; i < candidates.length; i++) {
				final Integer impact = impactOf.get(candidates[i]);
				if (impact == null) {
					assertEquals(0L, composites[i], "miss " + candidates[i]);
				} else {
					assertEquals(impact * 8, FulltextScoringPolicy.strength(composites[i]), "hit " + candidates[i]);
				}
			}
		}

		/** Projects the strongest target score to its positive owner from the tail of the posting list. */
		@Test
		@DisplayName("A negative referenced entity key passes its score to its owners like a non-negative one")
		void shouldScoreOwnersOfNegativeReferencedEntityKey() {
			// the targets are scored as candidates of their own: target -1 leads them in signed order but trails its
			// posting list, whose impacts are therefore given in unsigned order
			final FulltextFormula targets = formula(defaultScoringPolicy(),
				weightedTerm(0, 1, 0, 1, 100, 2, 50, -1, 200));
			final ReferenceOwnerFulltextScoreAccessor owners = ReferenceOwnerFulltextScoreAccessor.create(
				targets, target -> new BaseBitmap(target == -1 ? 3 : target), () -> defaultScoringPolicy()
			);
			assertNotNull(owners);
			assertArrayEquals(new int[]{3, 1, 2}, rankedScores(owners, new int[]{1, 2, 3}, 3).primaryKeys());
		}

		@Test
		@DisplayName("A call reads only its own list from the decode buffer a longer list of an earlier call filled")
		void shouldScoreAShortListAfterALongerOneOnTheSameThread() {
			// the thread's decode buffer keeps the longer list past the shorter one's prefix: every even number up
			// to 2,000, so a read past the prefix would hit the even candidates below
			final int[] longPostings = new int[1_000];
			for (int i = 0; i < longPostings.length; i++) {
				longPostings[i] = 2 * i;
			}
			final Expansion[][] longTokens = {
				{finiteExpansion(new BaseBitmap(longPostings), ImpactView.of(new byte[longPostings.length]), 0)}
			};
			final Expansion[][] shortTokens = {{expansion(0, 5, 50, 7, 70)}};
			final int[] candidates = {2, 4, 5, 6, 7, 8};
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				scoreTopN(candidates, longTokens, candidates.length, strategy);
				final Result result = scoreTopN(
					candidates, shortTokens, candidates.length, strategy
				);
				final Result expected = naiveScore(candidates, shortTokens, candidates.length);
				assertArrayEquals(new int[]{7, 5}, result.primaryKeys(), strategy.name());
				assertArrayEquals(expected.composites(), result.composites(), strategy.name());
				assertEquals(2, result.matchedDocuments(), strategy.name());
			}
		}

		@Test
		@DisplayName("Every posting counts as walked, whichever merge runs and however early the candidates run out")
		void shouldCountEveryPostingAsWalkedWhicheverMergeRuns() {
			final int[] postings = new int[1_000];
			for (int i = 0; i < postings.length; i++) {
				postings[i] = i * 3;
			}
			final Expansion[][] tokens = {
				{
					finiteExpansion(new BaseBitmap(postings), ImpactView.of(new byte[postings.length]), 0),
					finiteExpansion(new SingleRecordBitmap(7), ImpactView.of(new byte[1]), 0)
				},
				{finiteExpansion(new SortedArrayBitmap(2, 4, 6), ImpactView.of(new byte[3]), 1)}
			};
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				// the candidates run out at the third posting of the long list: 0 hits it, 4 misses it below 6
				final Result early = scoreTopN(new int[]{0, 4}, tokens, 10, strategy);
				assertEquals(1_004L, early.postingsWalked(), strategy.name());
				assertEquals(2, early.matchedDocuments(), strategy.name());
				final Result none = scoreTopN(new int[0], tokens, 10, strategy);
				assertEquals(1_004L, none.postingsWalked(), strategy.name());
				assertEquals(0, none.matchedDocuments(), strategy.name());
			}
		}

		@ParameterizedTest(name = "{0} candidates, {1} postings -> {2}")
		@CsvSource({
			// comparable lengths walk linearly - a posting list just shorter than the candidates must not gallop
			"236000, 200000, LINEAR",
			"1000, 1000, LINEAR",
			"1000, 1001, LINEAR",
			// a gap of 1.9 rounds up to two probes: 4,000 against a linear 2,900, where one probe would gallop at 2,000
			"1900, 1000, LINEAR",
			"2000, 1000, LINEAR",
			// galloping meets the linear cost exactly, 8,000 each, and a tie stays linear
			"7000, 1000, LINEAR",
			"1000, 16000, LINEAR",
			"1, 10, LINEAR",
			// a short posting list against many candidates gallops over the candidates
			"8000, 1000, GALLOPING",
			"1000000, 10, GALLOPING",
			"10, 1, GALLOPING",
			// a few candidates against a long posting list skip through the postings
			"401, 63000, SKIPPING",
			"1000, 24000, SKIPPING",
			"0, 5, SKIPPING"
		})
		@DisplayName("The adaptive choice takes the cheapest merge for the two lengths")
		void shouldChooseCheapestMergeForTheLengths(int candidateCount, int postingCount, MergeStrategy expected) {
			assertEquals(
				expected, FulltextPhaseOneScorer.chooseMerge(MergeStrategy.ADAPTIVE, candidateCount, postingCount)
			);
		}

		/** Reference projection can resume after a miss and cross from negative to positive candidate keys. */
		@Test
		@DisplayName("Finds the first remaining candidate across gaps and respects the exclusive upper bound")
		void shouldGallopWithinTheRemainingCandidateRange() {
			final int[] candidates = {Integer.MIN_VALUE, -9, -4, 1, 7, 42, Integer.MAX_VALUE};
			assertEquals(1, FulltextPhaseOneScorer.gallopTo(candidates, 1, 6, Integer.MIN_VALUE));
			assertEquals(3, FulltextPhaseOneScorer.gallopTo(candidates, 1, 6, 0));
			assertEquals(3, FulltextPhaseOneScorer.gallopTo(candidates, 3, 6, 1));
			assertEquals(5, FulltextPhaseOneScorer.gallopTo(candidates, 1, 6, 42));
			assertEquals(6, FulltextPhaseOneScorer.gallopTo(candidates, 4, 6, Integer.MAX_VALUE));
		}

		/** Covers the exclusive end of a run even when the probe position would exceed the int range. */
		@Test
		@DisplayName("A galloping probe past the end of a run stays outside it even where the index would overflow")
		void shouldKeepGallopingProbeOutsideRunWhereIndexWouldOverflow() {
			// a search from index 1 over a run ending at 2^30 + 1 probes 2^30 last; the next probe, 2^30 past it, is
			// beyond the run, and beyond the int range too
			assertFalse(FulltextPhaseOneScorer.probeInRun(1 << 30, 1 << 30, (1 << 30) + 1));
			assertFalse(FulltextPhaseOneScorer.probeInRun(1 << 30, 1 << 30, Integer.MAX_VALUE));
			// at the top of the int range the last index of the run is inside, the end itself is not
			assertTrue(FulltextPhaseOneScorer.probeInRun((1 << 30) - 2, 1 << 30, Integer.MAX_VALUE));
			assertFalse(FulltextPhaseOneScorer.probeInRun((1 << 30) - 1, 1 << 30, Integer.MAX_VALUE));
			assertTrue(FulltextPhaseOneScorer.probeInRun(Integer.MAX_VALUE - 2, 1, Integer.MAX_VALUE));
			assertFalse(FulltextPhaseOneScorer.probeInRun(Integer.MAX_VALUE - 1, 1, Integer.MAX_VALUE));
			// ordinary runs: the probe is inside up to the run's last candidate, and outside from its end on
			assertTrue(FulltextPhaseOneScorer.probeInRun(5, 4, 10));
			assertFalse(FulltextPhaseOneScorer.probeInRun(5, 5, 10));
			assertFalse(FulltextPhaseOneScorer.probeInRun(5, 8, 10));
		}

		@Test
		@DisplayName("A forced strategy is taken as it is")
		void shouldTakeAForcedStrategyAsItIs() {
			final MergeStrategy[] forced = {MergeStrategy.LINEAR, MergeStrategy.GALLOPING, MergeStrategy.SKIPPING};
			for (final MergeStrategy strategy : forced) {
				assertEquals(strategy, FulltextPhaseOneScorer.chooseMerge(strategy, 401, 63_000));
			}
		}

	}

	@Nested
	@DisplayName("Additive quality lanes")
	class AdditiveQuality {
		/** Equal total edit cost is resolved by the number of non-exact words, independently of impact. */
		@Test
		@DisplayName("Sums best distances per word and resolves ties with exactness")
		void shouldSumDistancesAndClasses() {
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(new int[]{1, 2}, new Expansion[][]{
					{expansion(1, 1, 250), expansion(2, 2, 1)},
					{expansion(1, 1, 250), expansion(0, 2, 1)}
				}, 2, strategy);
				assertArrayEquals(new int[]{2, 1}, result.primaryKeys());
				assertEquals(253, lane(result.composites()[0], 48));
				assertEquals(253, lane(result.composites()[1], 48));
				assertEquals(254, lane(result.composites()[0], 40));
				assertEquals(253, lane(result.composites()[1], 40));
			}
		}

		/** A common exact word must not make exactness binary for the rest of the query. */
		@Test
		@DisplayName("Ranks every exact word above a prefix despite a shared exact word and higher impact")
		void shouldRankExactWordsAbovePrefixesDespiteImpact() {
			final Expansion prefix = new Expansion(new BaseBitmap(2), ImpactView.of(new byte[]{(byte) 255}), 0,
				FulltextTermExactness.PREFIX, 0, 1.0f);
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(new int[]{1, 2}, new Expansion[][]{
					{expansion(0, 1, 1, 2, 255)}, {expansion(0, 1, 1), prefix}
				}, 2, strategy);
				assertArrayEquals(new int[]{1, 2}, result.primaryKeys());
			}
		}

		/** Total typo cost wins before exactness and impact. */
		@Test
		@DisplayName("Ranks a one-edit query above a two-edit query even when their minimum distances tie")
		void shouldRankByTotalDistanceBeforeImpact() {
			final Expansion prefix = new Expansion(new BaseBitmap(1), ImpactView.of(new byte[]{1}), 0,
				FulltextTermExactness.PREFIX, 0, 1.0f);
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(new int[]{1, 2}, new Expansion[][]{
					{prefix, expansion(0, 2, 255)}, {expansion(1, 1, 1), expansion(2, 2, 255)}
				}, 2, strategy);
				assertArrayEquals(new int[]{1, 2}, result.primaryKeys());
			}
		}

		/** TYPO saturates while EXACTNESS retains the bounded non-exact word count. */
		@Test
		@DisplayName("Saturates TYPO while retaining the non-exact word count")
		void shouldSaturateQualityLanes() {
			final Expansion[][] tokens = new Expansion[200][];
			Arrays.fill(tokens, new Expansion[]{expansion(2, 1, 9)});
			final long composite = scoreTopN(new int[]{1}, tokens, 1, (int[][]) null)
				.composites()[0];
			assertEquals(200, lane(composite, 56));
			assertEquals(0, lane(composite, 48));
			assertEquals(55, lane(composite, 40));
			assertEquals(0, composite & 0xFFFFFFL);
		}

		/** Bitmap bands OR all profile groups before subtracting better classes. */
		@Test
		@DisplayName("Agrees with bitmap distance and class bands across overlapping profile groups")
		void shouldAgreeWithBitmapBands() {
			final Random random = new Random(96311003L);
			final int[] candidates = java.util.stream.IntStream.rangeClosed(1, 80).toArray();
			for (int round = 0; round < 40; round++) {
				final Expansion[] expansions = new Expansion[24];
				final PersistentRoaringBitmap[] distanceBands = new PersistentRoaringBitmap[3];
				final PersistentRoaringBitmap[] classBands = new PersistentRoaringBitmap[4];
				Arrays.setAll(distanceBands, i -> new PersistentRoaringBitmap());
				Arrays.setAll(classBands, i -> new PersistentRoaringBitmap());
				for (int group = 0; group < 3; group++) {
					for (int leg = 0; leg < 8; leg++) {
						final int rank = random.nextInt(4);
						final int distance = Math.max(0, rank - 1);
						final PersistentRoaringBitmap postings = new PersistentRoaringBitmap();
						for (final int candidate : candidates) {
							if (random.nextInt(5) == 0) {
								postings.add(candidate);
							}
						}
						final byte[] impacts = new byte[postings.getCardinality()];
						random.nextBytes(impacts);
						expansions[group * 8 + leg] = new Expansion(new BaseBitmap(postings), ImpactView.of(impacts),
							distance, rank == 0 ? FulltextTermExactness.EXACT : rank == 1
								? FulltextTermExactness.PREFIX : FulltextTermExactness.FUZZY, 0, 1.0f);
						distanceBands[distance].or(postings);
						classBands[rank].or(postings);
					}
				}
				for (int band = distanceBands.length - 1; band > 0; band--) {
					for (int better = 0; better < band; better++) {
						distanceBands[band].andNot(distanceBands[better]);
					}
				}
				for (int band = classBands.length - 1; band > 0; band--) {
					for (int better = 0; better < band; better++) {
						classBands[band].andNot(classBands[better]);
					}
				}
				final int expectedMatches = PersistentRoaringBitmap.or(distanceBands).getCardinality();
				for (final MergeStrategy strategy : MergeStrategy.values()) {
					final Result result = scoreTopN(
						candidates, new Expansion[][]{expansions}, 80, strategy
					);
					assertEquals(expectedMatches, result.matchedDocuments());
					for (int hit = 0; hit < result.primaryKeys().length; hit++) {
						final int pk = result.primaryKeys()[hit];
						for (int band = 0; band < distanceBands.length; band++) {
							assertEquals(
								distanceBands[band].contains(pk), lane(result.composites()[hit], 48) == 255 - band
							);
						}
						int nonExact = 0;
						for (int band = 1; band < classBands.length; band++) {
							if (classBands[band].contains(pk)) {
								nonExact++;
							}
						}
						assertEquals(255 - nonExact, lane(result.composites()[hit], 40));
					}
				}
			}
		}
	}

	@Nested
	@DisplayName("Quality boundaries")
	class QualityBoundaries {
		/** A long query must retain the final exact/prefix distinction at equal total typo cost. */
		@Test
		@DisplayName("Preserves exact-before-prefix after 85 fuzzy two-edit words")
		void shouldPreserveExactnessAtLargeTypoTie() {
			final Expansion[][] words = new Expansion[86][];
			Arrays.fill(words, new Expansion[]{expansion(2, 1, 1, 2, 255)});
			words[85] = new Expansion[]{expansion(0, 1, 1), new Expansion(
				new BaseBitmap(2), ImpactView.of(new byte[]{(byte) 255}), 0, FulltextTermExactness.PREFIX, 0, 1.0f)};
			for (final MergeStrategy strategy : MergeStrategy.values()) {
				final Result result = scoreTopN(new int[]{1, 2}, words, 2, strategy);
				assertArrayEquals(new int[]{1, 2}, result.primaryKeys());
				assertEquals(85, lane(result.composites()[0], 48));
				assertEquals(170, lane(result.composites()[0], 40));
				assertEquals(169, lane(result.composites()[1], 40));
			}
		}

		/** The largest accepted distance still contributes just one non-exact word. */
		@Test
		@DisplayName("Keeps exactness independent of the maximum accepted edit distance")
		void shouldCountMaximumDistanceAsOneNonExactWord() {
			final long composite = scoreTopN(new int[]{1},
				new Expansion[][]{{expansion(254, 1, 1)}}, 1, (int[][]) null).composites()[0];
			assertEquals(1, lane(composite, 48));
			assertEquals(254, lane(composite, 40));
		}

		/** The non-exact count reaches zero exactly at the query-word limit. */
		@Test
		@DisplayName("Counts all 255 non-exact words without wrapping")
		void shouldCountAllNonExactWordsAtLimit() {
			final Expansion[][] words = new Expansion[255][];
			Arrays.fill(words, new Expansion[]{expansion(2, 1, 1)});
			final long composite = scoreTopN(new int[]{1}, words, 1, (int[][]) null).composites()[0];
			assertEquals(255, lane(composite, 56));
			assertEquals(0, lane(composite, 48));
			assertEquals(0, lane(composite, 40));
		}
	}

	@Nested
	@DisplayName("Split-word coverage")
	class SplitWordCoverage {

		/**
		 * Coverage is counted while the postings merge, so every merge has to count it alike. Filler that neither an
		 * expansion nor the candidates share sizes the lists until the adaptive choice takes the merge under test for
		 * every expansion of the word.
		 */
		@ParameterizedTest(name = "{0} candidate fillers, {1} posting fillers -> {2}")
		@CsvSource({"1000, 1000, LINEAR", "8000, 0, GALLOPING", "0, 10000, SKIPPING"})
		@DisplayName("Counts covered parts alike whichever merge the adaptive choice takes")
		void shouldCountCoverageAlikeWhicheverMergeRuns(
			int candidateFillers, int postingFillers, MergeStrategy expected
		) {
			// 10 holds the whole word, 20 and 30 one part each, 40 both parts; both expansions of part one hit 20
			final int[][] hits = {{10}, {10, 20, 40}, {20}, {10, 30, 40}};
			final int[] candidates = withFillers(new int[]{10, 20, 30, 40}, candidateFillers, 1_000);
			final Expansion[] word = new Expansion[hits.length];
			for (int e = 0; e < hits.length; e++) {
				final int[] postings = withFillers(hits[e], postingFillers, 1_000_000);
				word[e] = finiteExpansion(new BaseBitmap(postings), ImpactView.of(new byte[postings.length]), 0);
				assertEquals(expected, FulltextPhaseOneScorer.chooseMerge(
					MergeStrategy.ADAPTIVE, candidates.length, postings.length), "expansion " + e);
			}

			final Result result = scoreTopN(
				candidates, new Expansion[][]{word}, 10, new int[][]{{1, 3, 4}}
			);

			assertArrayEquals(new int[]{10, 40, 20, 30}, result.primaryKeys());
			final int[] coveredParts = {2, 2, 1, 1};
			for (int i = 0; i < coveredParts.length; i++) {
				assertEquals(coveredParts[i], lane(result.composites()[i], 56), "covered parts of " +
					result.primaryKeys()[i]);
			}
			assertEquals(4, result.matchedDocuments());
		}

		/**
		 * Each expansion of a split word reaches the coverage from two sign runs. Every negative key is hit exactly
		 * like a non-negative twin, so both must count the same parts, on every tier of list that keeps both signs.
		 *
		 * @param strategy requested strategy for each merge
		 */
		@ParameterizedTest
		@EnumSource(MergeStrategy.class)
		@DisplayName("Counts the covered parts of a negative key like those of its non-negative twin")
		void shouldCountCoverageOfNegativeKeysLikeTheirTwins(@Nonnull MergeStrategy strategy) {
			// the twins hold the whole word, both parts, part one twice and part two, in this order
			final int[][] twins = {{-70_000, 70_000}, {-2, 2}, {-1, 1}, {-65_537, 65_537}};
			final int[] coveredParts = {2, 2, 1, 1};
			// the twins each expansion hits: the original, two expansions of part one and one of part two
			final int[][] hits = {{0}, {0, 1, 2}, {2}, {0, 1, 3}};
			final int[] candidates = {-70_000, -65_537, -3, -2, -1, 0, 1, 2, 65_537, 70_000};
			for (final PostingTier tier : new PostingTier[]{
				PostingTier.ROARING, PostingTier.SORTED_ARRAY, PostingTier.GENERIC_ARRAY
			}) {
				final Expansion[] word = new Expansion[hits.length];
				for (int e = 0; e < hits.length; e++) {
					final Bitmap postings = tier.postingsOf(
						signedAscending(Arrays.stream(hits[e]).mapToObj(twin -> twins[twin]).toArray(int[][]::new))
					);
					word[e] = finiteExpansion(postings, ImpactView.of(new byte[postings.size()]), 0);
				}

				final Result result = FulltextPhaseOneScorer.scoreAll(
					candidates, new Expansion[][]{word}, strategy, new int[][]{{1, 3, 4}}, defaultScoringPolicy()
				);

				for (int twin = 0; twin < twins.length; twin++) {
					for (final int key : twins[twin]) {
						assertEquals(coveredParts[twin],
							lane(result.composites()[Arrays.binarySearch(candidates, key)], 56), tier + " key " + key);
					}
				}
				assertEquals(8, result.matchedDocuments(), tier.name());
			}
		}

		/** A row holding only the original's end describes a word without parts, which counts once like any other. */
		@Test
		@DisplayName("Scores a word whose row holds only the original's end like an ordinary word")
		void shouldScoreOriginalOnlyRowAsOrdinaryWord() {
			final Expansion[][] words = {{expansion(0, 1, 10, 2, 20)}, {expansion(1, 2, 30)}};

			final Result originalOnly = scoreTopN(new int[]{1, 2}, words, 2, new int[][]{{1}, {}});
			final Result ordinary = scoreTopN(new int[]{1, 2}, words, 2, (int[][]) null);

			assertArrayEquals(new int[]{2, 1}, originalOnly.primaryKeys());
			assertEquals(1, lane(originalOnly.composites()[1], 56));
			assertArrayEquals(ordinary.composites(), originalOnly.composites());
		}

	}

	@Nested
	@DisplayName("Validation")
	class Validation {

		/** Direct callers must receive a domain assertion before malformed ranges reach the posting merge. */
		@Test
		@DisplayName("Rejects null, negative, decreasing, excessive and incomplete split boundaries")
		void shouldRejectMalformedPartEnds() {
			final Expansion[][] words = {{expansion(0, 1, 1)}};
			final int[][][] invalid = {
				new int[0][], {null}, {{-1, 1}}, {{1, 0, 1}}, {{0, 2}}, {{0, 0}}, {{0, 1, 0}}
			};
			for (final int[][] ends : invalid) {
				assertThrows(GenericEvitaInternalError.class,
					() -> scoreTopN(new int[]{1}, words, 1, ends), Arrays.deepToString(ends));
			}
		}

		@Test
		@DisplayName("Malformed input is refused")
		void shouldRefuseMalformedInput() {
			assertThrows(
				GenericEvitaInternalError.class, () -> finiteExpansion(new BaseBitmap(1), ImpactView.of(new byte[0]), 0)
			);
			assertThrows(
				GenericEvitaInternalError.class, () -> finiteExpansion(new BaseBitmap(), ImpactView.of(new byte[0]), -1)
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> finiteExpansion(
					new BaseBitmap(), ImpactView.of(new byte[0]), FulltextPhaseOneScorer.MAX_DISTANCE + 1
				)
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> scoreTopN(
					new int[]{1}, new Expansion[][]{{expansion(0, 1, 1)}}, 0, (int[][]) null
				)
			);
			assertThrows(
				GenericEvitaInternalError.class,
				() -> scoreTopN(
					new int[]{1}, new Expansion[FulltextPhaseOneScorer.MAX_QUERY_TOKENS + 1][0], 1, (int[][]) null
				)
			);
		}

		/** Weights and tie breakers outside the policy's arithmetic, and lookups of unresolved places, are refused. */
		@Test
		@DisplayName("Invalid policy weights, tie breakers and unresolved places are refused")
		void shouldRejectInvalidPolicyInputs() {
			final FulltextFieldKey name = FulltextFieldKey.attribute("name");
			for (final float weight : new float[]{Float.NaN, -1f, Float.POSITIVE_INFINITY}) {
				assertThrows(GenericEvitaInternalError.class,
					() -> new FulltextScoringPolicy(Map.of(name, weight), Map.of()), "weight=" + weight);
				assertThrows(GenericEvitaInternalError.class, () -> FulltextScoringPolicy.weightedImpacts(weight),
					"weight=" + weight);
			}
			for (final float tieBreaker : new float[]{-0.1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY}) {
				assertThrows(GenericEvitaInternalError.class, () -> new FulltextScoringPolicy(Map.of(), tieBreaker),
					"tieBreaker=" + tieBreaker);
			}
			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(name, 2.5f), Map.of());
			assertEquals(2.5f, policy.weight(name));
			assertThrows(GenericEvitaInternalError.class, () -> policy.weight(FulltextFieldKey.attribute("missing")));
		}

		/** Composition weights follow the place-weight rules and are fixed when the planner builds the policy. */
		@Test
		@DisplayName("Reference weights are validated, kept as supplied and unresolved references are refused")
		void shouldValidateAndRetainReferenceWeights() {
			for (final float weight : new float[]{Float.NaN, -1f, Float.POSITIVE_INFINITY}) {
				assertThrows(GenericEvitaInternalError.class,
					() -> new FulltextScoringPolicy(Map.of(), Map.of("links", weight)), "weight=" + weight);
			}
			final Map<String, Float> referenceWeights = new LinkedHashMap<>();
			referenceWeights.put("links", 0f);
			referenceWeights.put("brand", 1.5f);

			final FulltextScoringPolicy policy = new FulltextScoringPolicy(Map.of(), referenceWeights);
			referenceWeights.put("links", 3f);

			assertEquals(0f, policy.referenceWeight("links"));
			assertEquals(1.5f, policy.referenceWeight("brand"));
			assertThrows(GenericEvitaInternalError.class, () -> policy.referenceWeight("missing"));
		}

		/** A source answering for fewer candidates than asked must never be combined position by position. */
		@Test
		@DisplayName("A source vector misaligned with the candidates is refused")
		void shouldRejectMisalignedSourceScores() {
			final FulltextScoreAccessor misaligned = new FulltextScoreAccessor() {
				@Override
				public boolean providesFulltextScores() {
					return true;
				}

				/** Supplies the fixture's aligned score vector through the production scoring contract. */
				@Nonnull
				@Override
				public Result getFulltextScores(
					@Nonnull int[] candidates,
					@Nonnull Map<FulltextScoringPolicy.Place, Float> weights
				) {
					return new Result(candidates, new long[candidates.length - 1], 0, 0);
				}
			};
			final FulltextFormula aligned = formula(defaultScoringPolicy(), weightedTerm(0, 1, 0, 1, 50));
			assertThrows(GenericEvitaInternalError.class, () -> FulltextScoreCombiner.combine(new int[]{1, 2},
				new FulltextScoreAccessor[]{aligned, misaligned}, defaultScoringPolicy(), Map.of()));
		}

	}

	/**
	 * Scores the candidates by looking every candidate up in every posting list - the definition the merges must
	 * reproduce, computed without any of them. A posting's impact is found at its position in the posting list's own
	 * record order, which is unsigned, so a negative posting is found after every non-negative one.
	 *
	 * @param candidates the candidates, ascending
	 * @param tokens     the query tokens
	 * @param topN       how many entities to return
	 * @return the expected result
	 */
	@Nonnull
	private static Result naiveScore(@Nonnull int[] candidates, @Nonnull Expansion[][] tokens, int topN) {
		final int[][][] postings = new int[tokens.length][][];
		final byte[][][] impacts = new byte[tokens.length][][];
		for (int t = 0; t < tokens.length; t++) {
			postings[t] = new int[tokens[t].length][];
			impacts[t] = new byte[tokens[t].length][];
			for (int e = 0; e < tokens[t].length; e++) {
				postings[t][e] = recordOrder(tokens[t][e].postings());
				impacts[t][e] = tokens[t][e].impacts().toArray();
			}
		}
		final long[] composites = new long[candidates.length];
		int matchedDocuments = 0;
		for (int c = 0; c < candidates.length; c++) {
			int matched = 0;
			int exactness = 0;
			int typoPenalty = 0;
			int summedImpact = 0;
			for (int t = 0; t < tokens.length; t++) {
				int tokenTypo = 0;
				int tokenImpact = 0;
				boolean exact = false;
				for (int e = 0; e < tokens[t].length; e++) {
					final int position = SortedArrayBitmap.unsignedBinarySearch(postings[t][e], candidates[c]);
					if (position >= 0) {
						final int typo = tokens[t][e].distance() + 1;
						exact |= tokens[t][e].exactness() == FulltextTermExactness.EXACT;
						tokenTypo = tokenTypo == 0 ? typo : Math.min(tokenTypo, typo);
						tokenImpact = Math.max(tokenImpact, Byte.toUnsignedInt(impacts[t][e][position]));
					}
				}
				if (tokenTypo != 0) {
					matched++;
					summedImpact += tokenImpact;
					typoPenalty = Math.min(255, typoPenalty + tokenTypo - 1);
					exactness += exact ? 0 : 1;
				}
			}
			if (matched > 0) {
				matchedDocuments++;
				composites[c] = ((long) matched << 56) | ((long) (255 - typoPenalty) << 48)
					| ((long) (255 - exactness) << 40)
					| ((long) Math.min(65535, summedImpact * 8) << 24);
			}
		}
		// only a matched candidate can be selected, so only the matched ones are ordered
		final Integer[] order = new Integer[matchedDocuments];
		int matchedIndex = 0;
		for (int c = 0; c < candidates.length; c++) {
			if (composites[c] != 0L) {
				order[matchedIndex++] = c;
			}
		}
		Arrays.sort(order, (a, b) -> {
			final int byComposite = Long.compareUnsigned(composites[b], composites[a]);
			return byComposite != 0 ? byComposite : Integer.compare(candidates[a], candidates[b]);
		});
		final int selected = Math.min(topN, matchedDocuments);
		final int[] primaryKeys = new int[selected];
		final long[] selectedComposites = new long[selected];
		for (int i = 0; i < selected; i++) {
			primaryKeys[i] = candidates[order[i]];
			selectedComposites[i] = composites[order[i]];
		}
		return new Result(primaryKeys, selectedComposites, matchedDocuments, 0L);
	}

	/**
	 * Reads a posting list in its own record order - the unsigned order its impacts are aligned with, unlike
	 * {@link Bitmap#getArray()}, which answers in signed order.
	 *
	 * @param postings the posting list
	 * @return its postings, sorted by unsigned comparison
	 */
	@Nonnull
	private static int[] recordOrder(@Nonnull Bitmap postings) {
		final int[] values = new int[postings.size()];
		final OfInt iterator = postings.iterator();
		for (int i = 0; i < values.length; i++) {
			values[i] = iterator.nextInt();
		}
		return values;
	}

	/**
	 * Returns signed-ascending keys in the unsigned order a sorted-array posting list keeps them in: the negative keys,
	 * which lead in signed order, move behind the non-negative ones.
	 *
	 * @param signedAscending distinct keys, ascending in signed order
	 * @return the same keys, ascending in unsigned order
	 */
	@Nonnull
	private static int[] unsignedOrder(@Nonnull int[] signedAscending) {
		final int negativeCount = firstNonNegative(signedAscending);
		final int nonNegativeCount = signedAscending.length - negativeCount;
		final int[] unsigned = new int[signedAscending.length];
		System.arraycopy(signedAscending, negativeCount, unsigned, 0, nonNegativeCount);
		System.arraycopy(signedAscending, 0, unsigned, nonNegativeCount, negativeCount);
		return unsigned;
	}

	/**
	 * Returns the index of the first non-negative key of signed-ascending keys - the number of negative ones.
	 *
	 * @param signedAscending distinct keys, ascending in signed order
	 * @return the index of the first non-negative key, or the length when every key is negative
	 */
	private static int firstNonNegative(@Nonnull int[] signedAscending) {
		final int position = Arrays.binarySearch(signedAscending, 0);
		return position >= 0 ? position : -position - 1;
	}

	/**
	 * Merges key arrays into one, distinct and ascending in signed order - the order candidates come in.
	 *
	 * @param parts the keys, in any order
	 * @return the distinct keys of every part, ascending in signed order
	 */
	@Nonnull
	private static int[] signedAscending(@Nonnull int[]... parts) {
		return Arrays.stream(parts).flatMapToInt(IntStream::of).sorted().distinct().toArray();
	}

	/**
	 * Keeps each key with a probability of one in `oneIn`, preserving the order of the keys.
	 *
	 * @param random the source of randomness
	 * @param keys   the keys to draw from
	 * @param oneIn  the inverse of the probability a key is kept
	 * @return the kept keys
	 */
	@Nonnull
	private static int[] sample(@Nonnull Random random, @Nonnull int[] keys, int oneIn) {
		return Arrays.stream(keys).filter(key -> random.nextInt(oneIn) == 0).toArray();
	}

	/**
	 * Builds an expansion of the only place, weighted 1, with random impacts.
	 *
	 * @param random    the source of the impacts
	 * @param postings  the posting list
	 * @param distance  the edit distance
	 * @param exactness the matching class
	 * @return the expansion
	 */
	@Nonnull
	private static Expansion randomExpansion(
		@Nonnull Random random, @Nonnull Bitmap postings, int distance, @Nonnull FulltextTermExactness exactness
	) {
		final byte[] impacts = new byte[postings.size()];
		random.nextBytes(impacts);
		return new Expansion(postings, ImpactView.of(impacts), distance, exactness, 0, 1.0f);
	}

	/**
	 * Builds the keys of the mixed-sign fixture, ascending in signed order: both integer extremes, zero, a sparse and a
	 * dense negative container and two non-negative containers - 5,002 negative keys and 303 non-negative ones.
	 *
	 * @return the keys
	 */
	@Nonnull
	private static int[] mixedSignKeys() {
		return signedAscending(
			new int[]{Integer.MIN_VALUE, -70_000, 70_000, 70_001, Integer.MAX_VALUE},
			IntStream.range(-5_000, 300).toArray()
		);
	}

	/**
	 * Supplies every merge strategy against every tier of posting list.
	 *
	 * @return the strategy and tier pairs
	 */
	@Nonnull
	static Stream<Arguments> mergesAndTiers() {
		return Arrays.stream(MergeStrategy.values())
			.flatMap(strategy -> Arrays.stream(PostingTier.values()).map(tier -> Arguments.of(strategy, tier)));
	}

	/**
	 * Draws candidates from a handful to a hundred thousand, so that against the posting lists below every merge
	 * gets chosen.
	 *
	 * @param random the source of randomness
	 * @param bound  exclusive upper bound of the values
	 * @return the candidates, ascending
	 */
	@Nonnull
	private static int[] randomCandidates(@Nonnull Random random, int bound) {
		return switch (random.nextInt(4)) {
			case 0 -> randomSorted(random, 1 + random.nextInt(50), bound);
			case 1 -> randomSorted(random, 500, bound);
			case 2 -> randomSorted(random, 5_000, bound);
			default -> randomSorted(random, 100_000, bound);
		};
	}

	/**
	 * Draws a posting list of one of the tiers a dictionary bucket takes: a single record, a sorted array of a few,
	 * or a roaring bitmap whose containers are arrays (sparse), bitmaps (dense) or runs.
	 *
	 * @param random the source of randomness
	 * @param bound  exclusive upper bound of the values
	 * @return the posting list, not empty
	 */
	@Nonnull
	private static Bitmap randomPostings(@Nonnull Random random, int bound) {
		return switch (random.nextInt(5)) {
			case 0 -> new SingleRecordBitmap(random.nextInt(bound));
			case 1 -> new SortedArrayBitmap(randomSorted(random, 2 + random.nextInt(127), bound));
			case 2 -> new BaseBitmap(randomSorted(random, 4_000, bound));
			case 3 -> new BaseBitmap(randomSorted(random, 40_000, bound));
			default -> {
				final PersistentRoaringBitmap runs = new PersistentRoaringBitmap();
				for (int i = 0; i < 3; i++) {
					final long start = random.nextInt(bound - 20_000);
					runs.add(start, start + 1_000 + random.nextInt(19_000));
				}
				runs.runOptimize();
				yield new BaseBitmap(runs);
			}
		};
	}

	/**
	 * Appends consecutive filler values to ascending keys, so that a list reaches the length a merge choice needs
	 * without adding a hit.
	 *
	 * @param keys        the values that matter, ascending and below `fillerStart`
	 * @param fillerCount how many filler values to append
	 * @param fillerStart the first filler value
	 * @return the keys followed by the fillers, ascending
	 */
	@Nonnull
	private static int[] withFillers(@Nonnull int[] keys, int fillerCount, int fillerStart) {
		final int[] values = Arrays.copyOf(keys, keys.length + fillerCount);
		for (int i = 0; i < fillerCount; i++) {
			values[keys.length + i] = fillerStart + i;
		}
		return values;
	}

	/**
	 * Draws about `count` distinct values below `bound`, ascending, with exponentially distributed gaps; at least one
	 * value is always drawn.
	 *
	 * @param random the source of randomness
	 * @param count  how many values to draw on average, at most `bound`
	 * @param bound  exclusive upper bound of the values
	 * @return the sorted values
	 */
	@Nonnull
	private static int[] randomSorted(@Nonnull Random random, int count, int bound) {
		final double meanExtraGap = Math.max(0.0, (double) bound / count - 1.0);
		int[] values = new int[count + count / 2 + 8];
		int size = 0;
		long value = (long) (random.nextDouble() * (meanExtraGap + 1.0));
		while (value < bound) {
			if (size == values.length) {
				values = Arrays.copyOf(values, size * 2);
			}
			values[size++] = (int) value;
			value += 1 + (long) (-Math.log(1.0 - random.nextDouble()) * meanExtraGap);
		}
		if (size == 0) {
			values[size++] = random.nextInt(bound);
		}
		return Arrays.copyOf(values, size);
	}

}
