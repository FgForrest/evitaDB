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

import io.evitadb.api.query.order.RelevanceText;
import io.evitadb.api.query.order.Segment;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor.SourceIdentity;
import io.evitadb.core.query.algebra.fulltext.ScoredFilterFormula;
import io.evitadb.core.query.filter.ReferencedFulltextPlace;
import io.evitadb.core.query.filter.translator.fulltext.SegmentPredicateOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScorerBinding;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences.ScoringOccurrence;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences.OrderingPosition;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences.SegmentPosition;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextScoringPolicy;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** Associates one plan candidate's visited orderings with the query's positions. Confined to planning. */
public final class OrderingOccurrenceRegistry {
	/** Positions shared by all candidates. */
	@Nonnull private final OrderingOccurrences enumeration;
	/** Orderings and contributing source keys in visit order. */
	@Nonnull private final List<OrderingSources> orderings;
	/** Scored predicates by segment ordinal, null when the segment has no translated predicate. */
	@Nonnull private final ScoredFilterFormula[] scoredPredicates;
	/** Next segment expected in the visit. */
	private int nextSegment;
	/** Ordinal of the current segment, null outside its ordering. */
	@Nullable private Integer activeSegment;
	/** Frozen candidate metadata, reused by subsequent builds. */
	@Nullable private List<OrderingOccurrence> frozen;

	/**
	 * Starts tracking an eligible candidate.
	 *
	 * @param enumeration query positions in document order
	 */
	public OrderingOccurrenceRegistry(@Nonnull OrderingOccurrences enumeration) {
		this.enumeration = enumeration;
		this.orderings = new ArrayList<>(enumeration.orderings.size());
		this.scoredPredicates = new ScoredFilterFormula[enumeration.segments.size()];
	}

	/**
	 * Associates a translated predicate with the current segment, including when it came from the planning memo.
	 *
	 * @param segment segment about to translate its ordering
	 * @param formula memoized scored predicate, empty formula for missing indexes, or null for no predicate
	 */
	public void openSegment(@Nonnull Segment segment, @Nullable Formula formula) {
		Assert.isPremiseValid(
			this.activeSegment == null && this.nextSegment < this.enumeration.segments.size(),
			"Unexpected segment visit while recording relevance orderings!"
		);
		final SegmentPosition position = this.enumeration.segments.get(this.nextSegment);
		Assert.isPremiseValid(position.constraint() == segment, "Segments must be visited in document order!");
		final int ordinal = this.nextSegment++;
		if (formula instanceof ScoredFilterFormula scored) {
			final TextMatchesOccurrences local = scored.getTextMatchesOccurrences();
			final List<TextMatchesOccurrence> expected = position.predicate().occurrences();
			Assert.isPremiseValid(local.occurrences().size() == expected.size(),
				"The memoized segment predicate must have the enumerated occurrence count!");
			for (int k = 0; k < expected.size(); k++) {
				final TextMatchesOccurrence occurrence = local.occurrences().get(k);
				Assert.isPremiseValid(
					occurrence.id() == k && Arrays.equals(occurrence.positions(), expected.get(k).positions()),
					"The memoized segment predicate must have the enumerated occurrence positions!"
				);
			}
			this.scoredPredicates[ordinal] = scored;
		} else {
			Assert.isPremiseValid(formula == null || formula == EmptyFormula.INSTANCE,
				"Unexpected segment predicate formula while recording relevance orderings!");
		}
		this.activeSegment = ordinal;
	}

	/** Leaves the segment after its ordering has been translated. */
	public void closeSegment() {
		this.activeSegment = null;
	}

	/**
	 * Records the ordering's actual scorer slots and their contributing filters.
	 *
	 * @param relevanceText original constraint visited at this position
	 * @param scopes scopes ranked by the sorter, null when unrestricted
	 * @param weights validated overrides of this ordering
	 * @param policy schema scoring policy, null for a catalog-wide source-free ordering
	 * @param accessors exact scorer slots, empty when no sorter is emitted
	 * @param slotKeys structural keys of the merged sources, aligned with the accessors
	 * @param mainSources keys contributed by the main filter
	 * @param segmentSources keys contributed by the current segment predicate
	 * @return the ordering id, recorded even when no sorter is emitted
	 */
	public int recordOrdering(
		@Nonnull RelevanceText relevanceText, @Nullable Set<Scope> scopes, @Nonnull Map<Place, Float> weights,
		@Nullable FulltextScoringPolicy policy, @Nonnull FulltextScoreAccessor[] accessors, @Nonnull Object[] slotKeys,
		@Nonnull Set<?> mainSources, @Nonnull Set<?> segmentSources
	) {
		final int id = this.orderings.size();
		Assert.isPremiseValid(id < this.enumeration.orderings.size(),
			"Unexpected relevance ordering visit!");
		final OrderingPosition position = this.enumeration.orderings.get(id);
		Assert.isPremiseValid(position.constraint() == relevanceText,
			"Relevance orderings must be visited in document order!");
		this.orderings.add(new OrderingSources(
			new OrderingOccurrence(id, position.positions(), this.activeSegment, scopes, weights, policy, accessors,
				slotKeys, new int[accessors.length][]),
			mainSources, segmentSources
		));
		return id;
	}

	/**
	 * Resolves the occurrence ids feeding the exact slots of each recorded ordering.
	 *
	 * @param mainFilter optimized main filter supplying the actual formula-tree scorers
	 * @param mainBindings immutable main-filter bindings of this candidate
	 * @return immutable list in ordering id order
	 */
	@Nonnull
	public List<OrderingOccurrence> freeze(
		@Nonnull Formula mainFilter, @Nonnull TextMatchesOccurrences mainBindings
	) {
		if (this.frozen == null) {
			Assert.isPremiseValid(
				this.activeSegment == null && this.nextSegment == this.enumeration.segments.size() &&
					this.orderings.size() == this.enumeration.orderings.size(),
				"The ordering visitor did not consume the query enumeration!"
			);
			final List<OrderingOccurrence> resolved = new ArrayList<>(this.orderings.size());
			final Map<FulltextFormula, List<ScoringOccurrence>> mainScorers = mainBindings.findScoringOccurrences(mainFilter);
			final Map<ScoredFilterFormula, Map<FulltextFormula, List<ScoringOccurrence>>> segmentScorers =
				new IdentityHashMap<>();
			for (final OrderingSources sources : this.orderings) {
				final OrderingOccurrence ordering = sources.ordering();
				final Integer segment = ordering.segment();
				final ScoredFilterFormula scored = segment == null ? null : this.scoredPredicates[segment];
				final SegmentPredicateOccurrences predicate = segment == null ?
					null : this.enumeration.getSegmentPredicateOccurrences(segment);
				for (int i = 0; i < ordering.slotKeys().length; i++) {
					final Object key = ordering.slotKeys()[i];
					final IntStream.Builder occurrenceIds = IntStream.builder();
					if (sources.mainSources().contains(key)) {
						collectSlotIds(key, ordering.scopes(), mainScorers, mainBindings,
							mainBindings.occurrences(), occurrenceIds);
					}
					if (sources.segmentSources().contains(key) && scored != null && predicate != null) {
						final Map<FulltextFormula, List<ScoringOccurrence>> local = segmentScorers.computeIfAbsent(
							scored, filter -> filter.getTextMatchesOccurrences()
								.findScoringOccurrences(filter.getInnerFormulas()[0])
						);
						collectSlotIds(key, ordering.scopes(), local, scored.getTextMatchesOccurrences(),
							predicate.occurrences(), occurrenceIds);
					}
					// Each contributing filter has a disjoint, ascending id range.
					ordering.slotOccurrenceIds()[i] = occurrenceIds.build().toArray();
				}
				resolved.add(ordering);
			}
			this.frozen = List.copyOf(resolved);
		}
		return this.frozen;
	}

	/**
	 * Adds ids from the scorers of one participating filter. The production slot key selects a group of
	 * scorers. Positions inside that group come from identity-keyed preparations or retained reference registrations.
	 *
	 * @param key key of the actual scorer group in the sorter
	 * @param scopes ranked owner scopes, null when unrestricted
	 * @param scorers positions keyed by surviving prepared scorer identity
	 * @param bindings filter-local reference scorer registrations
	 * @param occurrences filter occurrences with their global ids
	 * @param destination ids accumulated in ascending order
	 */
	private static void collectSlotIds(
		@Nonnull Object key, @Nullable Set<Scope> scopes,
		@Nonnull Map<FulltextFormula, List<ScoringOccurrence>> scorers,
		@Nonnull TextMatchesOccurrences bindings, @Nonnull List<TextMatchesOccurrence> occurrences,
		@Nonnull IntStream.Builder destination
	) {
		final BitSet ids = new BitSet(occurrences.size());
		if (key instanceof SourceIdentity) {
			for (final Map.Entry<FulltextFormula, List<ScoringOccurrence>> scorer : scorers.entrySet()) {
				if (key.equals(scorer.getKey().getFulltextSourceIdentity())) {
					for (final ScoringOccurrence occurrence : scorer.getValue()) {
						if (scopes == null || scopes.contains(occurrence.scope())) {
							ids.set(occurrence.id());
						}
					}
				}
			}
		} else if (key instanceof ReferencedFulltextPlace) {
			for (final List<ScorerBinding> registrations : bindings.scorerBindings()) {
				for (final ScorerBinding binding : registrations) {
					if ((scopes == null || scopes.contains(binding.scope())) && key.equals(binding.place())) {
						ids.set(binding.id());
					}
				}
			}
		} else {
			throw new GenericEvitaInternalError("Unexpected relevance score slot key: " + key.getClass());
		}
		ids.stream().forEach(id -> destination.add(occurrences.get(id).id()));
	}

	/**
	 * One planned ordering and the filters that contributed its score slots.
	 *
	 * @param ordering unpublished ordering with its slot ids still unfilled
	 * @param mainSources structural keys contributed by the main filter
	 * @param segmentSources structural keys contributed by this ordering's segment predicate
	 */
	private record OrderingSources(
		@Nonnull OrderingOccurrence ordering, @Nonnull Set<?> mainSources, @Nonnull Set<?> segmentSources
	) { }
}
