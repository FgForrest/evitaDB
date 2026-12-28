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

package io.evitadb.core.query.algebra.fulltext;

import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.MappedReferenceScores;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import io.evitadb.core.query.algebra.identity.ValueList;
import io.evitadb.index.bitmap.ArrayBitmap;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import static io.evitadb.index.fulltext.FulltextIndexTestSupport.defaultScoringPolicy;
import static io.evitadb.index.fulltext.FulltextIndexTestSupport.rankedScores;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Verifies {@link ReferenceOwnerFulltextScoreAccessor} - how the scores of referenced entities are carried over to
 * the owners referencing them - over stub score sources, independently of any dataset.
 *
 * The targets of the fixture are 1, 2 and 3: target 1 is owned by 10 and 11, target 2 by 11 and 12, target 3 by
 * nobody. Target 2 scores better than target 1.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Fulltext scores of referenced entities carried over to their owners")
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
class ReferenceOwnerFulltextScoreAccessorTest {

	private static final long WORSE = 1L << 56;
	private static final long BETTER = 2L << 56;
	private static final long BEST = 3L << 56;
	private static final IntFunction<Bitmap> OWNERS = target -> switch (target) {
		case 1 -> new BaseBitmap(10, 11);
		case 2 -> new BaseBitmap(11, 12);
		default -> EmptyBitmap.INSTANCE;
	};

	/** Three matching categories count as one reference-type place, weighted 0.5. */
	@Test
	@DisplayName("Multiple targets collapse before the engine reference weight is applied")
	void shouldCollapseTargetsBeforeWeighting() {
		final FulltextFormula targets = new FulltextFormula(new FulltextFormula.ExpandedTerm[][]{{
			new FulltextFormula.ExpandedTerm(0, "green", new BaseBitmap(1, 2, 3, 4),
				ImpactView.of(new byte[]{(byte) 200, (byte) 200, (byte) 200, (byte) 210}),
				0, FulltextTermExactness.EXACT, 0, 1.0f)
		}}, null, defaultScoringPolicy(), Map.of(), null);
		final ReferenceOwnerFulltextScoreAccessor accessor = ReferenceOwnerFulltextScoreAccessor.create(
			targets, target -> new BaseBitmap(target == 4 ? 11 : 10), () -> defaultScoringPolicy());
		assertNotNull(accessor);
		final Result all = accessor.getFulltextScores(new int[]{10, 11, 12}, Map.of());
		assertArrayEquals(new int[]{10, 11, 12}, all.primaryKeys());
		assertEquals(100 * 8, FulltextScoringPolicy.strength(all.composites()[0]));
		assertEquals(105 * 8, FulltextScoringPolicy.strength(all.composites()[1]));
		assertEquals(0, all.composites()[2]);
		assertArrayEquals(new int[]{11, 10}, rankedScores(accessor, new int[]{10, 11, 12}, 3).primaryKeys());
		final FulltextScoreAccessor collapsed = FulltextScoreCombiner.collapseSources(
			new FulltextScoreAccessor[]{accessor, accessor, accessor});
		assertArrayEquals(all.composites(), collapsed.getFulltextScores(new int[]{10, 11, 12}, Map.of()).composites(),
			"Repeated scope/query accessors of the same reference type must also collapse");
	}

	/** Checks target scoring and projection using independent owner-to-target membership. */
	@Test
	@DisplayName("Projects mixed-sign target scores to mixed-sign owners like a per-owner lookup")
	void shouldScoreMixedSignOwnersLikeNaiveLookup() {
		final Map<Integer, Integer> targetImpacts = Map.of(Integer.MIN_VALUE, 200, -1, 80, 0, 50, 7, 100);
		final FulltextFormula targets = new FulltextFormula(new FulltextFormula.ExpandedTerm[][]{{
			new FulltextFormula.ExpandedTerm(0, "green", new BaseBitmap(Integer.MIN_VALUE, -1, 0, 7),
				ImpactView.of(new byte[]{50, 100, (byte) 200, 80}), 0, FulltextTermExactness.EXACT, 0, 1.0f)
		}}, null, defaultScoringPolicy(), Map.of(), null);
		final ReferenceOwnerFulltextScoreAccessor accessor = ReferenceOwnerFulltextScoreAccessor.create(
			targets, target -> switch (target) {
				case Integer.MIN_VALUE -> new BaseBitmap(-9, 3);
				case -1 -> new BaseBitmap(Integer.MIN_VALUE, 3);
				case 0 -> new BaseBitmap(-9, 2);
				case 7 -> new BaseBitmap(Integer.MIN_VALUE, 2);
				default -> EmptyBitmap.INSTANCE;
			}, () -> defaultScoringPolicy()
		);
		assertNotNull(accessor);
		final int[] owners = {Integer.MIN_VALUE, -9, -1, 2, 3, Integer.MAX_VALUE};
		final int[][] ownedTargets = {{-1, 7}, {Integer.MIN_VALUE, 0}, {}, {0, 7}, {Integer.MIN_VALUE, -1}, {}};
		final long[] expected = new long[owners.length];
		final long exactWordQuality = (1L << 56) | (255L << 48) | (255L << 40);
		for (int i = 0; i < owners.length; i++) {
			int maxImpact = 0;
			for (final int target : ownedTargets[i]) {
				maxImpact = Math.max(maxImpact, targetImpacts.get(target));
			}
			if (maxImpact > 0) {
				// Impact contributes eight fixed-point units, then the reference weight halves the strength.
				expected[i] = exactWordQuality | ((long) (maxImpact * 4) << FulltextScoringPolicy.STRENGTH_SHIFT);
			}
		}

		final Result result = accessor.getFulltextScores(owners, Map.of());
		assertArrayEquals(owners, result.primaryKeys());
		assertArrayEquals(expected, result.composites());
		assertEquals(4, result.matchedDocuments());
	}

	@Nested
	@DisplayName("Creation")
	class Creation {

		@Test
		@DisplayName("a filter without a score source has nothing to carry over")
		void shouldCreateNothingWithoutScoreSource() {
			assertNull(ReferenceOwnerFulltextScoreAccessor.create(new ConstantFormula(new ArrayBitmap(1, 2)), OWNERS,
				() -> { throw new AssertionError("A non-scoring filter must not resolve a fulltext policy"); }));
		}

		@Test
		@DisplayName("a score source that provides no scores has nothing to carry over")
		void shouldCreateNothingWhenNoSourceProvidesScores() {
			final ScoringFormula silent = new ScoringFormula(new ArrayBitmap(1, 2), Map.of(1, WORSE), false);

			assertNull(ReferenceOwnerFulltextScoreAccessor.create(silent, OWNERS, () -> defaultScoringPolicy()));
		}

	}

	@Nested
	@DisplayName("Scoring")
	class Scoring {

		@Test
		@DisplayName("an owner keeps the best score of the targets it references, ties ordered by primary key")
		void shouldKeepBestScoreOfReferencedTargets() {
			final ReferenceOwnerFulltextScoreAccessor accessor = createAccessor(Map.of(1, WORSE, 2, BETTER, 3, BEST));

			final Result result = rankedScores(accessor, new int[]{10, 11, 12, 13}, 4);

			// 11 references both targets and keeps the better one; target 3 scores best but has no owner
			assertArrayEquals(new int[]{11, 12, 10}, result.primaryKeys());
			assertArrayEquals(new long[]{BETTER, BETTER, WORSE}, result.composites());
		}

		@Test
		@DisplayName("owners outside the candidates are dropped and only the top N are returned")
		void shouldReturnTopNOfCandidatesOnly() {
			final ReferenceOwnerFulltextScoreAccessor accessor = createAccessor(Map.of(1, WORSE, 2, BETTER));

			final Result result = rankedScores(accessor, new int[]{10, 12}, 1);

			assertArrayEquals(new int[]{12}, result.primaryKeys());
		}

		/** A popular target spans both signs, with holes in the filter and a stronger overlapping target. */
		@Test
		@DisplayName("Projects dense owner runs across filtered keys and the unsigned bitmap boundary")
		void shouldResumeProjectionAcrossGapsAndNegativeKeys() {
			final Bitmap common = new BaseBitmap(IntStream.rangeClosed(-5_000, 5_000).toArray());
			final Bitmap rare = new BaseBitmap(-4_999, -7, 0, 4_999, 5_001);
			final ReferenceOwnerFulltextScoreAccessor accessor = ReferenceOwnerFulltextScoreAccessor.create(
				new ScoringFormula(new ArrayBitmap(1, 2), Map.of(1, WORSE, 2, BETTER), true),
				target -> target == 1 ? common : rare, () -> defaultScoringPolicy()
			);
			assertNotNull(accessor);
			// Drop -7, include an unrelated owner before the run and a rare-only owner at its end.
			final int[] candidates = IntStream.rangeClosed(-5_001, 5_001).filter(id -> id != -7).toArray();
			final long[] expected = new long[candidates.length];
			for (int i = 0; i < candidates.length; i++) {
				final int owner = candidates[i];
				expected[i] = rare.contains(owner) ? BETTER : common.contains(owner) ? WORSE : 0L;
			}
			final Result result = accessor.getFulltextScores(candidates, Map.of());
			assertArrayEquals(expected, result.composites());
			assertEquals(candidates.length - 1, result.matchedDocuments());
			assertEquals(2L, result.postingsWalked());
			final int[] selected = {-5_001, -4_999, -8, 0, 5_001};
			assertArrayEquals(new long[]{0L, BETTER, WORSE, BETTER, BETTER},
				accessor.explainFulltextScores(selected, Map.of()).composites());
		}

		@Test
		@DisplayName("a matched target the source does not score contributes nothing")
		void shouldIgnoreUnscoredTarget() {
			final ReferenceOwnerFulltextScoreAccessor accessor = createAccessor(Map.of(2, BETTER));

			final Result result = rankedScores(accessor, new int[]{10, 11, 12}, 3);

			assertArrayEquals(new int[]{11, 12}, result.primaryKeys());
		}

		/** A single owner can take its best quality and best strength from different targets. */
		@Test
		@DisplayName("Retains the odd strength before rounding and the better quality from another target")
		void shouldKeepPreFactorStrengthWhenTwoTargetsWinDifferentLanes() {
			final ReferenceOwnerFulltextScoreAccessor accessor = createAccessor(Map.of(
				1, WORSE | (9L << FulltextScoringPolicy.STRENGTH_SHIFT), 2, BETTER
			));
			final int[] keys = {11, 13};
			final MappedReferenceScores explanation = accessor.explainFulltextScores(keys, Map.of());
			final long expected = BETTER | (5L << FulltextScoringPolicy.STRENGTH_SHIFT);
			assertSame(keys, explanation.keys());
			assertSame(accessor, explanation.source());
			assertArrayEquals(new int[]{9, 0}, explanation.strengthBeforeFactor());
			assertArrayEquals(new long[]{expected, 0}, explanation.composites());
			final Result larger = accessor.getFulltextScores(new int[]{10, 11, 12, 13}, Map.of());
			assertArrayEquals(new long[]{larger.composites()[1], larger.composites()[3]}, explanation.composites());
			assertEquals(0.5f, FulltextScoringPolicy.REFERENCE_TARGET_FACTOR);
		}

		/** Empty explanation and ordinary scoring retain their distinct target traversal behavior. */
		@Test
		@DisplayName("Empty explanations skip target scoring and empty ordinary scoring retains target work")
		void shouldSkipTargetScoringWhenThereAreNoExplainedKeys() {
			final ScoringFormula targets = new ScoringFormula(new ArrayBitmap(1), Map.of(1, WORSE), true);
			final ReferenceOwnerFulltextScoreAccessor accessor = ReferenceOwnerFulltextScoreAccessor.create(
				targets, OWNERS, () -> defaultScoringPolicy()
			);
			assertNotNull(accessor);
			final int[] keys = {};
			final MappedReferenceScores explanation = accessor.explainFulltextScores(keys, Map.of());
			assertSame(keys, explanation.keys());
			assertArrayEquals(new long[0], explanation.composites());
			assertArrayEquals(new int[0], explanation.strengthBeforeFactor());
			assertEquals(0, targets.scoringCalls);

			final Result scored = accessor.getFulltextScores(keys, Map.of());
			assertSame(keys, scored.primaryKeys());
			assertArrayEquals(new long[0], scored.composites());
			assertEquals(0, scored.matchedDocuments());
			assertEquals(1, targets.scoringCalls);
			assertEquals(1L, scored.postingsWalked());
		}

		/**
		 * Creates the accessor over a target filter matching targets 1, 2 and 3 and scoring them as passed.
		 *
		 * @param composites the composite of each scored target
		 * @return the accessor
		 */
		@Nonnull
		private static ReferenceOwnerFulltextScoreAccessor createAccessor(@Nonnull Map<Integer, Long> composites) {
			final ReferenceOwnerFulltextScoreAccessor accessor = ReferenceOwnerFulltextScoreAccessor.create(
				new ScoringFormula(new ArrayBitmap(1, 2, 3), composites, true), OWNERS,
				() -> defaultScoringPolicy()
			);
			assertNotNull(accessor);
			return accessor;
		}

	}

	/**
	 * A constant formula standing for the fulltext formula of a nested query: it matches the passed targets and scores
	 * them with fixed composites.
	 */
	static final class ScoringFormula extends ConstantFormula implements FulltextScoreAccessor {
		private static final long CLASS_ID = 1695768524208631722L;
		/**
		 * The composite of each scored target; a target without one is not scored.
		 */
		@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
		@Nonnull private final Map<Integer, Long> composites;
		/**
		 * The answer to {@link #providesFulltextScores()}.
		 */
		private final boolean providesScores;
		/** Number of target scoring requests. */
		@IdentityExempt(IdentityExempt.Reason.STATE)
		private int scoringCalls;

		/**
		 * Creates the formula.
		 *
		 * @param targets        the targets the formula matches
		 * @param composites     the composite of each scored target
		 * @param providesScores whether the formula has scores to give
		 */
		ScoringFormula(@Nonnull Bitmap targets, @Nonnull Map<Integer, Long> composites, boolean providesScores) {
			super(targets);
			this.composites = Map.copyOf(composites);
			this.providesScores = providesScores;
		}

		@Override
		protected long getClassId() {
			return CLASS_ID;
		}

		@Nonnull
		@Override
		protected IdentityRecord identity() {
			final Object[] pairs = new Object[this.composites.size() * 2];
			int index = 0;
			for (final int targetKey : this.composites.keySet().stream().sorted().toList()) {
				pairs[index++] = targetKey;
				pairs[index++] = this.composites.get(targetKey);
			}
			return new Identity(getDelegateIdentityToken(), new ValueList(pairs), this.providesScores);
		}

		/** Matches the target set, the composite of each target in key order and score availability. */
		record Identity(@Nonnull IdentityToken targets, @Nonnull ValueList scores, boolean providesScores)
			implements IdentityRecord {
			@Override
			public long classId() {
				return CLASS_ID;
			}

			@Override
			public void describeTo(@Nonnull KeyAccumulator accumulator) {
				accumulator.add(this.targets);
				accumulator.add(this.scores);
				accumulator.add(this.providesScores);
			}
		}

		@Override
		public boolean providesFulltextScores() {
			return this.providesScores;
		}

		/** Supplies the fixture's aligned score vector through the production scoring contract. */
		@Nonnull
		@Override
		public Result getFulltextScores(
			@Nonnull int[] candidates,
			@Nonnull Map<FulltextScoringPolicy.Place, Float> weights
		) {
			this.scoringCalls++;
			final long[] candidateComposites = new long[candidates.length];
			for (int i = 0; i < candidates.length; i++) {
				candidateComposites[i] = this.composites.getOrDefault(candidates[i], 0L);
			}
			// The fixture accounts for one walked posting per target key.
			return new Result(candidates, candidateComposites, 0, candidates.length);
		}
	}

}
