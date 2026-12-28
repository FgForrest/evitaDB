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

import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreExplanation.MappedReferenceScores;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.PrimitiveIterator.OfInt;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Carries the fulltext scores of an `entityHaving` (or `groupHaving`) nested query over to the owners of the matched
 * entities, so that `relevanceText()` of the owner query orders by them.
 *
 * ## Why it is not a node of the filter tree
 *
 * The nested query computes primary keys of the **target** collection. Its formula never stays visible in the owner's
 * filter tree: the owner-side path either materializes it into the reduced indexes of the matching targets, or hides
 * it behind a terminal `DeferredFormula`, on purpose - the planned tree of another collection's namespace must not be
 * walked by the dozens of owner-side lookups that match nodes by reference name, facet or accessor type. So the
 * `relevanceText()` sorter cannot find it with {@link FormulaFinder}, and must not: a target score applied to the
 * owner of the same primary key would be a score of the wrong entity. This accessor is registered on the owner's
 * filter visitor instead (`FilterByVisitor#registerReferencedFulltextScores`), and it answers in the **owner**
 * primary-key space.
 *
 * ## How it scores
 *
 * Each target first combines its own places and sources with the query's tie breaker. Targets of this reference
 * place then collapse to their best strength; the owner receives that strength weighted by the engine default 0.5.
 * Quality remains the best raw target quality, independently of strength and weight. Multiple targets therefore
 * never accumulate extra strength. Every candidate owner receives an aligned composite, including zero for no hit;
 * the sorter combines this reference place with the owner's other sources before selecting the page.
 * Entity and group mappings of one reference are separate places, as are distinct originating nested constraints.
 * Only scope copies of the same constraint and mapping collapse, after each copy applies its own 0.5 weight.
 * Only the target's own `textMatches` sources combine here. Its registered `entityHaving` / `groupHaving`
 * sources are not carried through a second reference level: for Product -> Brand -> Country, Country scores
 * do not reach Product through Brand.
 * The cost is proportional to the matched targets times their owners, on top of scoring the targets.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public class ReferenceOwnerFulltextScoreAccessor implements FulltextScoreAccessor {
	/**
	 * The nested query's filter, computing primary keys of the target collection; initialized by its planner.
	 */
	@Nonnull private final Formula targetFilter;
	/**
	 * The score sources of the nested filter, all providing scores, in the target primary-key space.
	 */
	@Nonnull private final FulltextScoreAccessor[] targetAccessors;
	/**
	 * Expands a target primary key into the primary keys of the owners referencing it.
	 */
	@Nonnull private final IntFunction<Bitmap> ownerLookup;
	/** Query coefficient shared with target-place and owner-source combination. */
	@Nonnull private final FulltextScoringPolicy scoringPolicy;

	/**
	 * Creates the accessor over a nested query's filter, or returns null when the filter holds no score source - a
	 * nested query without `textMatches` has nothing to carry over.
	 *
	 * @param targetFilter the nested query's filter, computing target primary keys
	 * @param ownerLookup  expands a target primary key into the owners referencing it
	 * @param scoringPolicy supplies the effective policy only after a score source is found
	 * @return the accessor, or null when there is nothing to score
	 */
	@Nullable
	public static ReferenceOwnerFulltextScoreAccessor create(
		@Nonnull Formula targetFilter,
		@Nonnull IntFunction<Bitmap> ownerLookup,
		@Nonnull Supplier<FulltextScoringPolicy> scoringPolicy
	) {
		final List<FulltextScoreAccessor> accessors = new ArrayList<>(2);
		for (final FulltextScoreAccessor accessor : FormulaFinder.find(
			targetFilter, FulltextScoreAccessor.class, LookUp.SHALLOW
		)) {
			if (accessor.providesFulltextScores()) {
				accessors.add(accessor);
			}
		}
		return accessors.isEmpty() ?
			null :
			new ReferenceOwnerFulltextScoreAccessor(
				targetFilter, accessors.toArray(FulltextScoreAccessor[]::new), ownerLookup, scoringPolicy.get()
			);
	}

	/**
	 * Creates the accessor.
	 *
	 * @param targetFilter    the nested query's filter, computing target primary keys
	 * @param targetAccessors the score sources of the nested filter, never empty
	 * @param ownerLookup     expands a target primary key into the owners referencing it
	 * @param scoringPolicy effective query coefficient
	 */
	private ReferenceOwnerFulltextScoreAccessor(
		@Nonnull Formula targetFilter,
		@Nonnull FulltextScoreAccessor[] targetAccessors,
		@Nonnull IntFunction<Bitmap> ownerLookup,
		@Nonnull FulltextScoringPolicy scoringPolicy
	) {
		Assert.isPremiseValid(targetAccessors.length > 0, "At least one target score source is expected!");
		this.targetFilter = targetFilter;
		this.targetAccessors = targetAccessors;
		this.ownerLookup = ownerLookup;
		this.scoringPolicy = scoringPolicy;
	}

	/**
	 * Returns the nested query's filter this accessor carries the scores of.
	 *
	 * @return the target filter
	 */
	@Nonnull
	public Formula getTargetFilter() {
		return this.targetFilter;
	}

	@Override
	public boolean providesFulltextScores() {
		return true;
	}

	/** Scores targets with their schema defaults, keeping owner overrides out of the target namespace. */
	@Nonnull
	@Override
	public Result getFulltextScores(
		@Nonnull int[] candidates,
		@Nonnull Map<Place, Float> weights
	) {
		final long[] composites = new long[candidates.length];
		final long postingsWalked = mergeOwnerScores(candidates, composites);
		int matched = 0;
		for (int i = 0; i < composites.length; i++) {
			if (composites[i] != 0) {
				matched++;
				composites[i] = applyReferenceFactor(composites[i], FulltextScoringPolicy.strength(composites[i]));
			}
		}
		return new Result(candidates, composites, matched, postingsWalked);
	}

	/**
	 * Scores the targets with their schema defaults, as {@link #getFulltextScores(int[], Map)} does. Unlike scoring,
	 * an empty key array returns empty evidence without computing the target filter or scoring any target.
	 *
	 * @param keys ascending, distinct owner keys to explain
	 * @param weights overrides of the requesting ordering, never applied to the targets
	 * @return the owners' mapped scores with each best target strength before the reference factor
	 */
	@Nonnull
	@Override
	public MappedReferenceScores explainFulltextScores(@Nonnull int[] keys, @Nonnull Map<Place, Float> weights) {
		final long[] composites = new long[keys.length];
		final int[] strengthBeforeFactor = new int[keys.length];
		if (keys.length > 0) {
			mergeOwnerScores(keys, composites);
			for (int i = 0; i < composites.length; i++) {
				final int strength = FulltextScoringPolicy.strength(composites[i]);
				strengthBeforeFactor[i] = strength;
				composites[i] = applyReferenceFactor(composites[i], strength);
			}
		}
		return new MappedReferenceScores(this, keys, composites, strengthBeforeFactor);
	}

	/**
	 * Scores targets with schema weights and merges their best quality and strength into the owners' scores.
	 *
	 * @param candidates sorted, distinct owner primary keys
	 * @param composites zero-initialized destination aligned with the candidate keys
	 * @return the target scorer's postings count
	 */
	private long mergeOwnerScores(@Nonnull int[] candidates, @Nonnull long[] composites) {
		final int[] targets = this.targetFilter.compute().getArray();
		final Result targetScores = FulltextScoreCombiner.combine(
			targets, this.targetAccessors, this.scoringPolicy, Map.of()
		);
		for (int i = 0; i < targets.length; i++) {
			final long composite = targetScores.composites()[i];
			if (composite == 0) {
				continue;
			}
			final OfInt owners = this.ownerLookup.apply(targets[i]).iterator();
			// Owners of one target often cluster in the candidate array. Start with a binary search and
			// advance from the last position, restarting if a bitmap wraps from positive to negative ids.
			int index = -1;
			while (owners.hasNext()) {
				final int owner = owners.nextInt();
				if (index < 0 || (index > 0 && candidates[index - 1] >= owner)) {
					index = Arrays.binarySearch(candidates, owner);
					if (index < 0) {
						index = ~index;
						continue;
					}
				} else if (index < candidates.length) {
					index = FulltextPhaseOneScorer.gallopTo(candidates, index, candidates.length, owner);
				}
				if (index < candidates.length && candidates[index] == owner) {
					composites[index] = FulltextScoreCombiner.mergeBest(composite, composites[index]);
					index++;
				}
			}
		}
		return targetScores.postingsWalked();
	}

	/**
	 * Preserves the winning quality and applies the reference factor to the winning strength.
	 *
	 * @param composite the merged target score for the owner
	 * @param strength the fixed-point strength before applying the factor
	 * @return the weighted owner score
	 */
	private static long applyReferenceFactor(long composite, int strength) {
		return (composite & FulltextScoringPolicy.QUALITY_MASK) |
			((long) FulltextScoringPolicy.weightReferenceStrength(strength) << FulltextScoringPolicy.STRENGTH_SHIFT);
	}

	@Nonnull
	@Override
	public String toString() {
		return "FULLTEXT SCORES OF REFERENCED ENTITIES: " + this.targetFilter;
	}

}
