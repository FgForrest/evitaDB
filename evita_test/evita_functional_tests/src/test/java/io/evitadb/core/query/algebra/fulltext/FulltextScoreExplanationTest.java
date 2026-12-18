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

import io.evitadb.api.query.require.EntityFetchRequire;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import io.evitadb.core.query.algebra.identity.ValueList;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula.ExpandedTerm;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CollapsedScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.CombinedScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.FormulaScores;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.PlaceWeight;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.SourceScores;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.core.query.algebra.prefetch.EntityFilteringFormula;
import io.evitadb.core.query.algebra.prefetch.EntityToBitmapFilter;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bPlusTree.ImpactView;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoreBreakdown.WordPlaceBreakdown;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin.SCHEMA;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the score explanation folds and their lane provenance with explicit composites. */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(FULLTEXT)
@DisplayName("Fulltext score explanation")
class FulltextScoreExplanationTest {
	private static final FulltextScoringPolicy POLICY = new FulltextScoringPolicy(Map.of(), Map.of());
	private static final long LOWER_QUALITY = 1L << 56;
	private static final long HIGHER_QUALITY = 128L << 56;

	/** Decisions for one ordering across its independent scoring slots. */
	@Nested
	@DisplayName("Combining relevance slots")
	class Combining {
		/** A matching composite with zero strength still owns both lanes in a single slot. */
		@Test
		@DisplayName("Preserves a single slot's score vector and leaves unscored keys without owners")
		void shouldKeepChildCompositesWhenOnlyOneSlotScores() {
			final int[] keys = {1, 2, 4};
			final long positiveStrength = withStrength(LOWER_QUALITY, 17);
			final FixedScores source = new FixedScores(Map.of(1, positiveStrength, 2, HIGHER_QUALITY));
			final CombinedScores combined = FulltextScoreCombiner.explain(
				keys, new FulltextScoreAccessor[]{source}, POLICY, Map.of()
			);
			final SourceScores child = assertInstanceOf(SourceScores.class, combined.slots().getFirst());
			assertSame(source, child.source());
			assertSame(keys, child.keys());
			assertSame(keys, combined.keys());
			assertSame(child.composites(), combined.composites());
			assertArrayEquals(new long[]{positiveStrength, HIGHER_QUALITY, 0}, combined.composites());
			assertArrayEquals(new int[]{0, 0, -1}, combined.qualitySlot());
			assertArrayEquals(new int[]{0, 0, -1}, combined.strengthSlot());
			assertArrayEquals(new int[]{17, 0, 0}, combined.bestStrength());
			assertArrayEquals(new long[]{17, 0, 0}, combined.strengthSum());
			assertArrayEquals(new long[3], combined.requestedBonus());
			assertArrayEquals(new int[3], combined.creditedBonus());
			assertSubset(combined, FulltextScoreCombiner.combine(
				new int[]{1, 2, 3, 4, 5}, new FulltextScoreAccessor[]{source}, POLICY, Map.of()
			));
		}

		/** The unsigned quality and strength lanes may come from different slots, even with tied copies. */
		@Test
		@DisplayName("Chooses unsigned quality and strength independently, retaining the earliest tied slots")
		void shouldRecordIndependentWinnersWhenSlotsTie() {
			final int[] keys = {2, 4, 6};
			final FulltextScoreAccessor[] slots = {
				new FixedScores(Map.of(2, withStrength(LOWER_QUALITY, 16))),
				new FixedScores(Map.of(2, withStrength(HIGHER_QUALITY, 8), 4, HIGHER_QUALITY)),
				new FixedScores(Map.of(2, withStrength(HIGHER_QUALITY, 16), 4, HIGHER_QUALITY))
			};
			final CombinedScores result = FulltextScoreCombiner.explain(keys, slots, POLICY, Map.of());
			assertArrayEquals(new int[]{1, 1, -1}, result.qualitySlot());
			assertArrayEquals(new int[]{0, 1, -1}, result.strengthSlot());
			assertArrayEquals(new int[]{16, 0, 0}, result.bestStrength());
			assertArrayEquals(new long[]{40, 0, 0}, result.strengthSum());
			assertArrayEquals(new long[]{7, 0, 0}, result.requestedBonus());
			assertArrayEquals(new int[]{7, 0, 0}, result.creditedBonus());
			assertArrayEquals(new long[]{withStrength(HIGHER_QUALITY, 23), HIGHER_QUALITY, 0}, result.composites());
			final int[] larger = {1, 2, 3, 4, 5, 6, 7};
			assertSubset(result, FulltextScoreCombiner.combine(larger, slots, POLICY, Map.of()));
			for (int i = 0; i < slots.length; i++) {
				assertSame(keys, result.slots().get(i).keys());
				assertSubset(result.slots().get(i), slots[i].getFulltextScores(larger, Map.of()));
			}
		}

		/** The 0.3 share rounds after summing the other slots. */
		@Test
		@DisplayName("Rounds two small other slots together and credits only the available strength")
		void shouldRoundOnceWhenOtherSlotsContributeAndSaturateWhenNeeded() {
			final int[] keys = {1, 2, 3};
			final FulltextScoreAccessor best = new FixedScores(Map.of(
				1, withStrength(HIGHER_QUALITY, 10), 2, withStrength(HIGHER_QUALITY, 65530),
				3, withStrength(HIGHER_QUALITY, 65535)
			));
			final FulltextScoreAccessor other = new FixedScores(Map.of(
				1, withStrength(LOWER_QUALITY, 1), 2, withStrength(LOWER_QUALITY, 100),
				3, withStrength(LOWER_QUALITY, 100)
			));
			final CombinedScores pair = FulltextScoreCombiner.explain(
				keys, new FulltextScoreAccessor[]{best, other}, POLICY, Map.of()
			);
			final CombinedScores triple = FulltextScoreCombiner.explain(
				keys, new FulltextScoreAccessor[]{best, other, other}, POLICY, Map.of()
			);
			assertArrayEquals(new long[]{0, 30, 30}, pair.requestedBonus());
			assertArrayEquals(new int[]{0, 5, 0}, pair.creditedBonus());
			assertArrayEquals(new long[]{1, 60, 60}, triple.requestedBonus());
			assertArrayEquals(new int[]{1, 5, 0}, triple.creditedBonus());
			assertArrayEquals(new long[]{
				withStrength(HIGHER_QUALITY, 11), withStrength(HIGHER_QUALITY, 65535),
				withStrength(HIGHER_QUALITY, 65535)
			}, triple.composites());
			assertEquals(0.3f, POLICY.getOtherPlacesShare());
		}
	}

	/** Best-quality, best-strength collapse of the copies of one searched source. */
	@Nested
	@DisplayName("Collapsing copies of one source")
	class Collapsing {
		/** The root keeps the nested fold, with different winners in the inner and outer copies. */
		@Test
		@DisplayName("Keeps nested copies and records the earliest winner at each level")
		void shouldKeepNestedWinnersWhenCopiesCollapse() {
			final int[] keys = {2, 4, 6};
			final int[] larger = {1, 2, 3, 4, 5, 6};
			final FixedScores first = new FixedScores(Map.of(2, withStrength(HIGHER_QUALITY, 1), 4, LOWER_QUALITY));
			final FixedScores second = new FixedScores(Map.of(2, withStrength(LOWER_QUALITY, 3), 4, LOWER_QUALITY));
			final FixedScores third = new FixedScores(Map.of(2, withStrength(LOWER_QUALITY, 9), 4, LOWER_QUALITY));
			final FulltextScoreAccessor inner = FulltextScoreCombiner.collapseSources(
				new FulltextScoreAccessor[]{first, second}
			);
			final FulltextScoreAccessor outer = FulltextScoreCombiner.collapseSources(
				new FulltextScoreAccessor[]{third, inner}
			);
			final CollapsedScores outerNode = assertInstanceOf(CollapsedScores.class, outer.explainFulltextScores(
				keys, Map.of()
			));
			final CollapsedScores innerNode = assertInstanceOf(CollapsedScores.class, outerNode.copies().get(1));
			assertArrayEquals(new int[]{1, 0, -1}, outerNode.qualityCopy());
			assertArrayEquals(new int[]{0, 0, -1}, outerNode.strengthCopy());
			assertArrayEquals(new int[]{0, 0, -1}, innerNode.qualityCopy());
			assertArrayEquals(new int[]{1, 0, -1}, innerNode.strengthCopy());
			assertSubset(outerNode, outer.getFulltextScores(larger, Map.of()));
			assertSubset(innerNode, inner.getFulltextScores(larger, Map.of()));
			assertSubset(innerNode.copies().get(0), first.getFulltextScores(larger, Map.of()));
			assertSubset(innerNode.copies().get(1), second.getFulltextScores(larger, Map.of()));
			assertSubset(outerNode.copies().get(0), third.getFulltextScores(larger, Map.of()));
			assertSame(keys, innerNode.keys());
			assertSame(keys, innerNode.copies().getFirst().keys());
		}
	}

	/** Prefetch wrappers that sit above a scoring source. */
	@Nested
	@DisplayName("Prefetch wrappers")
	class Wrappers {
		/** A body-filtering formula exposes its alternative directly, and unavailable sources fail. */
		@Test
		@DisplayName("Delegates through the body filter and rejects a source that is unable to score")
		void shouldExplainTheAlternativeWhenEntityFilteringWrapsASource() {
			final int[] keys = {1};
			final FixedScores source = new FixedScores(Map.of(1, HIGHER_QUALITY));
			final SourceScores explanation = assertInstanceOf(SourceScores.class,
				new EntityFilteringFormula("test", source).explainFulltextScores(keys, Map.of()));
			assertSame(source, explanation.source());
			assertArrayEquals(new long[]{HIGHER_QUALITY}, explanation.composites());
			final FixedScores unavailable = new FixedScores(Map.of());
			assertThrows(GenericEvitaInternalError.class, () -> unavailable.explainFulltextScores(keys, Map.of()));
			assertThrows(GenericEvitaInternalError.class,
				() -> new EntityFilteringFormula("test", unavailable).explainFulltextScores(keys, Map.of()));
		}

		/** The selection filter delegates through its scoring formula and never asks the body alternative. */
		@Test
		@DisplayName("Returns the inner source directly through a selection wrapper")
		void shouldKeepTheFormulaLeafWhenSelectionWrapsAFulltextFormula() {
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{term(1, 2)}}, null,
				POLICY, Map.of(), null);
			final FixedScores alternative = new FixedScores(Map.of(1, HIGHER_QUALITY));
			final SelectionFormula wrapper = new SelectionFormula(formula, alternative);
			final int[] keys = {1, 3};
			final FormulaScores explanation = assertInstanceOf(FormulaScores.class, wrapper.explainFulltextScores(
				keys, Map.of()
			));
			assertSame(formula, explanation.source());
			assertSame(keys, explanation.keys());
			assertSubset(explanation, wrapper.getFulltextScores(new int[]{1, 2, 3, 4}, Map.of()));
		}
	}

	/** Place, weight and term evidence of a formula leaf. */
	@Nested
	@DisplayName("Formula leaf")
	class FormulaLeaf {
		/** A formula leaf links its place rows and winning expansions to the executed formula. */
		@Test
		@DisplayName("Aligns named and anonymous places and resolves the winning term through the formula")
		void shouldResolvePlaceAndTermLinksWhenAFormulaExplainsItsScores() {
			final Place own = new Place(null, FulltextFieldKey.attribute("own"));
			final Place composed = new Place("r", FulltextFieldKey.associatedData("composed"));
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{
				term(3, 2), term(0, 3), new ExpandedTerm(4, "quarts", new BaseBitmap(1), ImpactView.of(new byte[]{2}),
					1, FulltextTermExactness.FUZZY, -2, 4), term(-2, 4)
			}}, null, POLICY, Map.of(3, own, -2, composed), null);
			final int[] keys = {1, 2};
			final Map<Place, Float> weights = Map.of(composed, 0.5f);
			final long[] expected = formula.getFulltextScores(keys, weights).composites();
			final FormulaScores leaf = formula.explainFulltextScores(keys, weights);
			assertSame(formula, leaf.source());
			assertSame(keys, leaf.keys());
			assertSame(keys, leaf.breakdown().keys());
			assertArrayEquals(expected, leaf.composites());
			assertArrayEquals(new int[]{-2, 0, 3}, leaf.breakdown().placeIds());
			assertArrayEquals(new Place[]{composed, null, own}, leaf.places());
			assertArrayEquals(new float[]{0.5f, 3f, 2f}, leaf.breakdown().placeWeights());
			final WordPlaceBreakdown wordPlace = leaf.breakdown().perKey()[0].words()[0].places()[0];
			assertEquals(0, wordPlace.place());
			assertArrayEquals(new int[]{2, 3}, wordPlace.hitExpansions());
			assertEquals("quarts", leaf.source().getTokens()[0][wordPlace.winner()].term());
			assertEquals("quartz", leaf.source().getTokens()[0][wordPlace.hitExpansions()[1]].term());
		}

		/** New weight overrides may be explained without growing the formula's rank-time memo. */
		@Test
		@DisplayName("Keeps the scoring memo unchanged when asked to explain new overrides")
		void shouldKeepTheExpansionMemoWhenExplainingUnseenWeights() throws ReflectiveOperationException {
			final Place own = new Place(null, FulltextFieldKey.attribute("own"));
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{{term(1, 2)}}, null,
				POLICY, Map.of(1, own), null);
			final Field field = FulltextFormula.class.getDeclaredField("memoizedExpansions");
			field.setAccessible(true);
			final Map<?, ?> memo = (Map<?, ?>) field.get(formula);
			final int[] keys = {1};
			formula.getFulltextScores(keys, Map.of());
			final Object original = memo.get(Map.of());
			assertNotNull(original);
			final Map<Place, Float> unseen = Map.of(own, 3f);
			final FormulaScores leaf = formula.explainFulltextScores(keys, unseen);
			assertEquals(1, memo.size());
			assertSame(original, memo.get(Map.of()));
			assertFalse(memo.containsKey(unseen));
			assertArrayEquals(formula.getFulltextScores(keys, unseen).composites(), leaf.composites());
			assertEquals(24, leaf.breakdown().perKey()[0].places()[0].units());
		}

		/** Retained weights reflect the first expansion, while unretained places can report only an override. */
		@Test
		@DisplayName("Describes resolved, unretained and anonymous places in place-id order")
		void shouldDescribeEffectiveWeightsWhenPlacesHaveDifferentExpansionAndOverrideStates() {
			final Place override = new Place(null, FulltextFieldKey.attribute("override"));
			final Place same = new Place(null, FulltextFieldKey.attribute("same"));
			final Place zero = new Place(null, FulltextFieldKey.attribute("zero"));
			final Place absentOverride = new Place(null, FulltextFieldKey.attribute("absentOverride"));
			final Place absentDefault = new Place(null, FulltextFieldKey.attribute("absentDefault"));
			final Place composed = new Place("r", FulltextFieldKey.attribute("composed"));
			final FulltextFormula formula = new FulltextFormula(new ExpandedTerm[][]{
				{term(1, 2), term(2, 3), term(3, 4), term(-1, 0.5f), term(0, 8)},
				{term(-1, 2)}
			}, null, POLICY, Map.of(1, override, 2, same, 3, zero, 4, absentOverride, 5, absentDefault, -1, composed),
				null);
			assertEquals(List.of(
				new PlaceWeight(composed, 0.5f, SCHEMA, true),
				new PlaceWeight(null, 8f, SCHEMA, true),
				new PlaceWeight(override, 6f, WeightOrigin.QUERY, true),
				new PlaceWeight(same, 3f, WeightOrigin.QUERY, true),
				new PlaceWeight(zero, 0f, WeightOrigin.QUERY, true),
				new PlaceWeight(absentOverride, 7f, WeightOrigin.QUERY, false),
				new PlaceWeight(absentDefault, null, SCHEMA, false)
			), formula.describePlaces(Map.of(override, 6f, same, 3f, zero, 0f, absentOverride, 7f)));
		}
	}

	/**
	 * Packs a fixed strength beside the quality lanes.
	 *
	 * @param quality high quality lanes of the composite
	 * @param strength unsigned strength to pack
	 * @return the combined composite
	 */
	private static long withStrength(long quality, int strength) {
		return quality | ((long) strength << FulltextScoringPolicy.STRENGTH_SHIFT);
	}

	/**
	 * Compares scores to a scoring run with extra candidates before, between or after the explained keys.
	 *
	 * @param explanation the explained subset
	 * @param larger the oracle scores over a larger input
	 */
	private static void assertSubset(@Nonnull FulltextScoreExplanation explanation, @Nonnull Result larger) {
		for (int i = 0; i < explanation.keys().length; i++) {
			final int index = Arrays.binarySearch(larger.primaryKeys(), explanation.keys()[i]);
			assertEquals(larger.composites()[index], explanation.composites()[i]);
		}
	}

	/**
	 * Creates a term whose impact table is selected from its supplied weight.
	 *
	 * @param placeId grouping identity of the term
	 * @param weight schema weight of the term
	 * @return the fixture term
	 */
	@Nonnull
	private static ExpandedTerm term(int placeId, float weight) {
		return new ExpandedTerm(placeId, "quartz", new BaseBitmap(1), ImpactView.of(new byte[]{1}), 0,
			FulltextTermExactness.EXACT, placeId, weight);
	}

	/** Supplies fixed composites for scoring and fails if asked to evaluate the body filter. */
	static final class FixedScores implements FulltextScoreAccessor, EntityToBitmapFilter {
		private static final long CLASS_ID = 5215223952992293819L;
		@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
		@Nonnull private final Map<Integer, Long> composites;

		FixedScores(@Nonnull Map<Integer, Long> composites) {
			this.composites = Map.copyOf(composites);
		}

		@Override
		public long getClassId() {
			return CLASS_ID;
		}

		@Nonnull
		@Override
		public IdentityRecord identity() {
			final Object[] pairs = new Object[this.composites.size() * 2];
			int index = 0;
			for (final int primaryKey : this.composites.keySet().stream().sorted().toList()) {
				pairs[index++] = primaryKey;
				pairs[index++] = this.composites.get(primaryKey);
			}
			return new Identity(new ValueList(pairs));
		}

		/** Candidate keys and composites in ascending key order. */
		record Identity(@Nonnull ValueList scores) implements IdentityRecord {
			@Override
			public long classId() {
				return CLASS_ID;
			}

			@Override
			public void describeTo(@Nonnull KeyAccumulator accumulator) {
				accumulator.add(this.scores);
			}
		}

		/**
		 * Reports whether this fixture was supplied a score.
		 *
		 * @return whether this accessor provides scores
		 */
		@Override
		public boolean providesFulltextScores() {
			return !this.composites.isEmpty();
		}

		/**
		 * Returns fixed composites in candidate order.
		 *
		 * @param candidates the candidate keys
		 * @param weights overrides, unused by this fixture
		 * @return the fixture composite for each candidate
		 */
		@Nonnull
		@Override
		public Result getFulltextScores(@Nonnull int[] candidates, @Nonnull Map<Place, Float> weights) {
			final long[] result = new long[candidates.length];
			for (int i = 0; i < candidates.length; i++) {
				result[i] = this.composites.getOrDefault(candidates[i], 0L);
			}
			return new Result(candidates, result, 0, 0);
		}

		/**
		 * The fixture needs no entity bodies for scoring.
		 *
		 * @return null because the fixture needs no entity content
		 */
		@Nullable
		@Override
		public EntityFetchRequire getEntityRequire() {
			return null;
		}

		/**
		 * Fails if scoring attempts to evaluate the body filter.
		 *
		 * @param context the query execution context
		 * @return never returns because body evaluation is unexpected
		 */
		@Nonnull
		@Override
		public Bitmap filter(@Nonnull QueryExecutionContext context) {
			throw new AssertionError("Explanation must use scores from the alternative.");
		}
	}
}
