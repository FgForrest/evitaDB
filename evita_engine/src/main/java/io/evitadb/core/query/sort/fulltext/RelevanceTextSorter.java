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

package io.evitadb.core.query.sort.fulltext;

import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreCombiner;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Orders entities by the fulltext relevance of the main filter and, inside a segment, its predicate. Each
 * `relevanceText` owns its validated weight set and supplies it to every scoring request without changing the
 * prepared filter or its membership.
 *
 * ## Where the scores come from
 *
 * The scores are not entity content: the planner found the {@link FulltextScoreAccessor}s in the filter tree, and
 * the filter visitor carried over those of the `entityHaving` / `groupHaving` nested queries, already translated to
 * the owners ({@link io.evitadb.core.query.algebra.fulltext.ReferenceOwnerFulltextScoreAccessor}), whose formulas are
 * not part of the tree. This sorter asks them to rank the entities it is handed only when it sorts. Because the score
 * is keyed by primary key, the same sorter serves the index path and the prefetch path alike, so there is no prefetch
 * twin - the prefetch wrappers delegate the accessor inwards (see {@link FulltextScoreAccessor}).
 *
 * ## Top N, not a full sort
 *
 * Every accessor scores all candidates and returns a vector aligned with those primary keys. Quality comes from
 * the lexicographically best source; strength is best source strength + t × other source strengths. Each source
 * has already combined its own places by the same rule and coefficient. Scopes have disjoint entities, so their
 * vectors never add two scope contributions for one entity. Reference sources distinguish entity versus group
 * mappings and the value of the originating nested constraint; equal constraints and scope/index copies collapse.
 * Each reference place contributes its own 0.5-weighted best target strength.
 *
 * Only after combining does a heap select the best `endIndex` entities, in unsigned composite order with ascending
 * primary keys breaking ties. Per-source top N would lose candidates whose combined evidence earns them a page.
 * Entities before the page are reported as skipped; entities matching no source pass to the next sorter.
 *
 * ## Scope restriction
 *
 * Inside `inScope(...)` of the ordering only the entities of the named scopes are ranked; every other entity is handed
 * on unsorted. An entity lives in exactly one scope, so the restriction is the union of the primary keys of the global
 * indexes of those scopes.
 *
 * ## Ranking capture
 *
 * A sorter planned with a non-negative ordering id hands the outcome of each invocation to the execution's
 * {@link RankingCollector}, when the execution has one, without changing the keys, their order or their scores. The
 * ordinary construction passes -1 and does no capture work.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public class RelevanceTextSorter implements Sorter {
	/** Shared selection when scope restriction leaves no candidate. */
	private static final Result EMPTY_SELECTION =
		new Result(ArrayUtils.EMPTY_INT_ARRAY, ArrayUtils.EMPTY_LONG_ARRAY, 0, 0);

	/**
	 * The accessors providing fulltext scores, never empty. Copies of one search were already collapsed by their
	 * structural source identity or reference place key, so each entry is a distinct source.
	 */
	@Nonnull private final FulltextScoreAccessor[] accessors;
	/**
	 * Global indexes of the scopes whose entities are ranked, or null when the entities of every scope are.
	 */
	@Nullable private final EntityIndex[] scopeIndexes;
	/** Schema coefficient and impact tables shared with the score sources. */
	@Nonnull private final FulltextScoringPolicy scoringPolicy;

	/** Immutable overrides of this relevance ordering only. */
	@Nonnull private final Map<FulltextScoringPolicy.Place, Float> weights;
	/** Query ordering id, or -1 when ranking capture is disabled. */
	private final int orderingId;

	/**
	 * Creates the sorter.
	 *
	 * @param accessors    the accessors providing fulltext scores - each must answer
	 *                     {@link FulltextScoreAccessor#providesFulltextScores()} with true
	 * @param scopeIndexes global indexes of the scopes whose entities are ranked, or null to rank the entities of every
	 *                     scope
	 * @param scoringPolicy schema coefficient and shared impact tables
	 * @param weights independently validated overrides of this relevance ordering
	 * @param orderingId query ordering id, or -1 when ranking capture is disabled
	 */
	public RelevanceTextSorter(
		@Nonnull FulltextScoreAccessor[] accessors, @Nullable EntityIndex[] scopeIndexes,
		@Nonnull FulltextScoringPolicy scoringPolicy,
		@Nonnull Map<FulltextScoringPolicy.Place, Float> weights, int orderingId
	) {
		Assert.isPremiseValid(accessors.length > 0, "The relevance sorter needs at least one score accessor!");
		this.accessors = accessors;
		this.scopeIndexes = scopeIndexes;
		this.scoringPolicy = scoringPolicy;
		this.weights = Map.copyOf(weights);
		this.orderingId = orderingId;
	}

	/**
	 * Returns this sorter's captured query ordering id.
	 *
	 * @return the ordering id, or -1 when capture is disabled
	 */
	int getOrderingId() {
		return this.orderingId;
	}

	@Nonnull
	@Override
	public SortingContext sortAndSlice(
		@Nonnull SortingContext sortingContext,
		@Nonnull int[] result,
		@Nullable IntConsumer skippedRecordsConsumer
	) {
		final Bitmap nonSortedKeys = sortingContext.nonSortedKeys();
		final int recomputedStartIndex = sortingContext.recomputedStartIndex();
		final int recomputedEndIndex = sortingContext.recomputedEndIndex();
		if (nonSortedKeys.isEmpty() || recomputedEndIndex <= 0) {
			if (this.orderingId >= 0) {
				captureRanking(sortingContext, nonSortedKeys, recomputedEndIndex, null, EMPTY_SELECTION, 0, 0);
			}
			return sortingContext.createResultContext(nonSortedKeys, 0, 0);
		}

		final Bitmap rankable = restrictToScopes(nonSortedKeys);
		final Result selected;
		if (rankable.isEmpty()) {
			selected = EMPTY_SELECTION;
		} else if (this.orderingId >= 0) {
			selected = rankRecorded(sortingContext, rankable.getArray(), recomputedEndIndex);
		} else {
			selected = rank(rankable.getArray(), recomputedEndIndex);
		}
		final int[] ranked = selected.primaryKeys();
		Assert.isPremiseValid(selected.matchedDocuments() >= ranked.length,
			() -> "Relevance scorer returned " + ranked.length + " selected keys for only " +
				selected.matchedDocuments() + " matched candidates.");

		// the ranking stops at the end of the page, so everything before the page start is skipped and the rest written
		final int skippedRecords = Math.min(recomputedStartIndex, ranked.length);
		if (skippedRecordsConsumer != null) {
			for (int i = 0; i < skippedRecords; i++) {
				skippedRecordsConsumer.accept(ranked[i]);
			}
		}
		final int writtenRecords = ranked.length - skippedRecords;
		System.arraycopy(ranked, skippedRecords, result, sortingContext.peak(), writtenRecords);

		final Bitmap remainder;
		if (selected.matchedDocuments() > ranked.length) {
			// more entities matched than the page reaches - the page is full and nothing follows it
			remainder = EmptyBitmap.INSTANCE;
		} else if (ranked.length == 0) {
			remainder = nonSortedKeys;
		} else {
			if (this.orderingId >= 0) {
				return finishCapturedRanking(
					sortingContext, recomputedEndIndex, rankable, selected, skippedRecords, writtenRecords
				);
			}
			final PersistentRoaringBitmap rankedBitmap = PersistentRoaringBitmap.bitmapOfUnordered(ranked);
			final PersistentRoaringBitmap unranked = PersistentRoaringBitmap.andNot(
				RoaringBitmapBackedBitmap.getRoaringBitmap(nonSortedKeys), rankedBitmap
			);
			return sortingContext.createResultContext(
				unranked.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(unranked), writtenRecords, skippedRecords
			);
		}
		if (this.orderingId >= 0) {
			captureRanking(
				sortingContext, nonSortedKeys, recomputedEndIndex, rankable, selected, skippedRecords, writtenRecords
			);
		}
		return sortingContext.createResultContext(remainder, writtenRecords, skippedRecords);
	}

	/**
	 * Reports to the execution's ranking capture that this ordering was reached without a candidate: its segment's
	 * predicate selected none of the keys the chain handed to the segment, so the segment does not invoke its
	 * sorters. Without the report the ordering would look as if the chain had never reached it. Nothing is sorted,
	 * skipped or written, and an execution without capture does nothing at all.
	 *
	 * @param sortingContext state the segment received from the chain
	 */
	public void captureEmptySegment(@Nonnull SortingContext sortingContext) {
		if (this.orderingId >= 0) {
			captureRanking(
				sortingContext, EmptyBitmap.INSTANCE, sortingContext.recomputedEndIndex(), null, EMPTY_SELECTION, 0, 0
			);
		}
	}

	/**
	 * Completes an invocation whose selected prefix contains all scored keys.
	 * The unordered bitmap builder sorts its input in place. Use the non-mutating builder so the collector can
	 * keep the scorer's arrays by reference with their rank order and alignment intact.
	 *
	 * @param context state received from the chain
	 * @param windowEnd end of the ranking window relative to this invocation's input
	 * @param rankable candidates in the ordering's scopes
	 * @param selected non-empty selection of every scored candidate
	 * @param localSkipped length of the skipped prefix of the selection
	 * @param written number of selected keys written to the page
	 * @return sorting state carrying the unscored keys to the next sorter
	 */
	@Nonnull
	private SortingContext finishCapturedRanking(
		@Nonnull SortingContext context, int windowEnd, @Nonnull Bitmap rankable, @Nonnull Result selected,
		int localSkipped, int written
	) {
		final Bitmap input = context.nonSortedKeys();
		final PersistentRoaringBitmap unranked = PersistentRoaringBitmap.andNot(
			RoaringBitmapBackedBitmap.getRoaringBitmap(input),
			PersistentRoaringBitmap.bitmapOf(selected.primaryKeys())
		);
		captureRanking(context, input, windowEnd, rankable, selected, localSkipped, written);
		return context.createResultContext(
			unranked.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(unranked), written, localSkipped
		);
	}

	/**
	 * Hands the scorer's selected prefix and the incoming counters to the current execution, when it records ranking.
	 *
	 * @param context state received from the chain before any local skip or write
	 * @param input keys actually received by the sorter, empty when its segment predicate selected nothing
	 * @param windowEnd end of the ranking window relative to this invocation's input
	 * @param rankable input after scope restriction, null when the sorter returned before narrowing it
	 * @param selected scorer's best-first prefix, or the shared empty selection when scoring did not run
	 * @param localSkipped number of selected keys before the page start
	 * @param written number of selected keys written to the page
	 */
	private void captureRanking(
		@Nonnull SortingContext context, @Nonnull Bitmap input, int windowEnd, @Nullable Bitmap rankable,
		@Nonnull Result selected, int localSkipped, int written
	) {
		final RankingCollector collector = context.queryContext().getRankingCollector();
		if (collector == null) {
			return;
		}
		final OrderingStatus status;
		if (windowEnd <= 0) {
			status = OrderingStatus.NO_WINDOW;
		} else if (rankable == null) {
			status = OrderingStatus.NO_CANDIDATES;
		} else if (selected == EMPTY_SELECTION) {
			status = OrderingStatus.NOTHING_IN_SCOPE;
		} else if (selected.matchedDocuments() == 0) {
			status = OrderingStatus.NONE_MATCHED;
		} else {
			status = OrderingStatus.RANKED;
		}
		if (collector.hasNamedKeys()) {
			collector.recordNamedKeyInput(this.orderingId, input);
		}
		collector.record(new OrderingInvocation(
			this.orderingId, status, context.peak(), context.skipped(),
			status == OrderingStatus.RANKED ? rankable.size() : 0, selected.matchedDocuments(),
			selected.primaryKeys(), selected.composites(), localSkipped, written
		));
	}

	/**
	 * Narrows the keys to the entities of the scopes this sorter ranks.
	 *
	 * @param nonSortedKeys the keys handed to this sorter
	 * @return the keys to rank
	 */
	@Nonnull
	private Bitmap restrictToScopes(@Nonnull Bitmap nonSortedKeys) {
		if (this.scopeIndexes == null) {
			return nonSortedKeys;
		}
		final PersistentRoaringBitmap[] scopeKeys = new PersistentRoaringBitmap[this.scopeIndexes.length];
		for (int i = 0; i < this.scopeIndexes.length; i++) {
			scopeKeys[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(this.scopeIndexes[i].getAllPrimaryKeys());
		}
		final PersistentRoaringBitmap restricted = PersistentRoaringBitmap.and(
			RoaringBitmapBackedBitmap.getRoaringBitmap(nonSortedKeys),
			scopeKeys.length == 1 ? scopeKeys[0] : PersistentRoaringBitmap.or(scopeKeys)
		);
		return restricted.isEmpty() ? EmptyBitmap.INSTANCE : new BaseBitmap(restricted);
	}

	/**
	 * Ranks the candidates and returns the best `topN` of them, best first.
	 *
	 * @param candidates the candidates, ascending
	 * @param topN       how many entities the page needs from this sorter, at least one
	 * @return the ranking
	 */
	@Nonnull
	private Result rank(@Nonnull int[] candidates, int topN) {
		final Result combined = FulltextScoreCombiner.combine(
			candidates, this.accessors, this.scoringPolicy, this.weights
		);
		return FulltextPhaseOneScorer.selectTopN(candidates, combined.composites(), topN, combined.postingsWalked());
	}

	/**
	 * Captures named candidates' ranks from the combined vector before selecting the page prefix.
	 *
	 * @param context current execution and its optional ranking capture
	 * @param candidates candidates in signed ascending order
	 * @param topN number of keys needed through the end of the window
	 * @return the same top selection as the ordinary ranking
	 */
	@Nonnull
	private Result rankRecorded(@Nonnull SortingContext context, @Nonnull int[] candidates, int topN) {
		final RankingCollector collector = context.queryContext().getRankingCollector();
		if (collector == null || !collector.hasNamedKeys()) {
			// Alternative-plan dry runs have no collector, and ordinary ranking capture names no keys.
			return rank(candidates, topN);
		}
		final Result combined = FulltextScoreCombiner.combine(
			candidates, this.accessors, this.scoringPolicy, this.weights
		);
		collector.recordNamedKeyScores(this.orderingId, candidates, combined.composites());
		return FulltextPhaseOneScorer.selectTopN(candidates, combined.composites(), topN, combined.postingsWalked());
	}

}
