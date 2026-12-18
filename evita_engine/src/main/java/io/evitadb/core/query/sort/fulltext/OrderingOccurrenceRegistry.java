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

import io.evitadb.api.query.OrderConstraint;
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
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences.OrderingPosition;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrences.SegmentPosition;
import io.evitadb.core.query.sort.primaryKey.sorter.TranslatedPrimaryKeySorter;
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
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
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
	/** Origins appended positionally to each tracked deque, keyed by deque identity. */
	@Nonnull private final Map<Deque<Sorter>, List<SorterOrigin>> trackedDeques = new IdentityHashMap<>();
	/** The isolated sorter deque of each numbered segment, in ordinal order. */
	@Nonnull private final List<Deque<Sorter>> segmentDeques;
	/** The sorter of each numbered segment, in ordinal order. */
	@Nonnull private final List<Sorter> segmentSorters;
	/** Root deque of the candidate's visitor. */
	@Nullable private Deque<Sorter> rootDeque;
	/** Frozen candidate metadata, reused by subsequent builds. */
	@Nullable private RankingPlanData frozen;

	/**
	 * Starts tracking an eligible candidate.
	 *
	 * @param enumeration query positions in document order
	 */
	public OrderingOccurrenceRegistry(@Nonnull OrderingOccurrences enumeration) {
		this.enumeration = enumeration;
		this.orderings = new ArrayList<>(enumeration.orderings.size());
		this.scoredPredicates = new ScoredFilterFormula[enumeration.segments.size()];
		this.segmentDeques = new ArrayList<>(enumeration.segments.size());
		this.segmentSorters = new ArrayList<>(enumeration.segments.size());
	}

	/**
	 * Tracks the empty root deque or the isolated deque of the segment currently being translated.
	 *
	 * @param deque the current processing scope's empty sorter deque
	 */
	public void trackSorterDeque(@Nonnull Deque<Sorter> deque) {
		Assert.isPremiseValid(deque.isEmpty() && !this.trackedDeques.containsKey(deque),
			"A sorter deque must be tracked once before adding sorters!");
		if (this.activeSegment == null) {
			Assert.isPremiseValid(this.rootDeque == null, "The root sorter deque is already tracked!");
			this.rootDeque = deque;
		} else {
			Assert.isPremiseValid(this.activeSegment == this.segmentDeques.size(),
				"Segment sorter deques must be tracked in ordinal order!");
			this.segmentDeques.add(deque);
		}
		this.trackedDeques.put(deque, new ArrayList<>());
	}

	/**
	 * Associates the latest append to a tracked deque with the constraint that produced it.
	 *
	 * @param deque queue receiving the sorter, possibly an untracked isolated reference ordering
	 * @param sorter element just appended, including any scope wrapper
	 * @param origin constraint whose translator returned the sorter
	 * @param referenceName reference of the inline pick-first ordering that emitted the sorter, null when no such
	 * marker applies - including the sorter a reference traversal ordering emits
	 */
	public void recordSorterOrigin(
		@Nonnull Deque<Sorter> deque, @Nonnull Sorter sorter, @Nonnull OrderConstraint origin,
		@Nullable String referenceName
	) {
		final List<SorterOrigin> origins = this.trackedDeques.get(deque);
		if (origins != null) {
			origins.add(new SorterOrigin(sorter, origin, referenceName, null));
			Assert.isPremiseValid(origins.size() == deque.size(), "Every sorter needs an origin at its position!");
		}
	}

	/**
	 * Associates the newly created sorter with the numbered segment whose ordering just finished.
	 *
	 * @param sorter sorter of the most recently closed segment
	 */
	public void bindSegmentSorter(@Nonnull Sorter sorter) {
		Assert.isPremiseValid(
			this.activeSegment == null && this.segmentDeques.size() == this.nextSegment &&
				this.segmentSorters.size() == this.nextSegment - 1,
			"Every numbered segment must bind one sorter in ordinal order!"
		);
		this.segmentSorters.add(sorter);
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
	 * @param sorters final top-level sorters, after the planner's default sorter selection
	 * @return immutable ranking metadata of this candidate
	 */
	@Nonnull
	public RankingPlanData freeze(
		@Nonnull Formula mainFilter, @Nonnull TextMatchesOccurrences mainBindings, @Nonnull Collection<Sorter> sorters
	) {
		if (this.frozen == null) {
			Assert.isPremiseValid(
				this.activeSegment == null && this.nextSegment == this.enumeration.segments.size() &&
					this.orderings.size() == this.enumeration.orderings.size(),
				"The ordering visitor did not consume the query enumeration!"
			);
			final List<OrderingOccurrence> resolved = new ArrayList<>(this.orderings.size());
			final List<Map<FulltextFormula, Integer>> formulaSources = new ArrayList<>(this.orderings.size());
			final Map<FulltextFormula, List<ScoringOccurrence>> mainScorers =
				mainBindings.findScoringOccurrences(mainFilter);
			final Map<ScoredFilterFormula, Map<FulltextFormula, List<ScoringOccurrence>>> segmentScorers =
				new IdentityHashMap<>();
			for (final OrderingSources sources : this.orderings) {
				final OrderingOccurrence ordering = sources.ordering();
				final Map<FulltextFormula, Integer> scorerSources = new IdentityHashMap<>();
				final Integer segment = ordering.segment();
				final ScoredFilterFormula scored = segment == null ? null : this.scoredPredicates[segment];
				final SegmentPredicateOccurrences predicate = segment == null ?
					null : this.enumeration.getSegmentPredicateOccurrences(segment);
				for (int i = 0; i < ordering.slotKeys().length; i++) {
					final Object key = ordering.slotKeys()[i];
					final IntStream.Builder occurrenceIds = IntStream.builder();
					if (sources.mainSources().contains(key)) {
						collectSlotIds(key, ordering.scopes(), mainScorers, mainBindings,
							mainBindings.occurrences(), occurrenceIds, scorerSources);
					}
					if (sources.segmentSources().contains(key)) {
						if (scored == null || predicate == null) {
							throw new GenericEvitaInternalError("Relevance ordering " + ordering.id() +
								", slot " + i + " has a segment score source without its captured predicate.");
						}
						final Map<FulltextFormula, List<ScoringOccurrence>> local = segmentScorers.computeIfAbsent(
							scored, filter -> filter.getTextMatchesOccurrences()
								.findScoringOccurrences(filter.getInnerFormulas()[0])
						);
						collectSlotIds(key, ordering.scopes(), local, scored.getTextMatchesOccurrences(),
							predicate.occurrences(), occurrenceIds, scorerSources);
					}
					// Each contributing filter has a disjoint, ascending id range.
					ordering.slotOccurrenceIds()[i] = occurrenceIds.build().toArray();
				}
				resolved.add(ordering);
				formulaSources.add(Collections.unmodifiableMap(scorerSources));
			}
			this.frozen = new RankingPlanData(
				List.copyOf(resolved), freezeSorterOrigins(sorters), freezeSegmentOccurrences(),
				List.copyOf(formulaSources)
			);
		}
		return this.frozen;
	}

	/**
	 * Aligns the recorded origins with the final list and adds the implicit fallback.
	 *
	 * @param sorters final top-level sorters in execution order
	 * @return shared read-only list of top-level origins with the fallback last
	 * @throws GenericEvitaInternalError when a top-level sorter other than the two built-in fallbacks has no recorded
	 *                                   origin, or more origins were recorded than sorters planned
	 */
	@Nonnull
	private List<SorterOrigin> freezeSorterOrigins(@Nonnull Collection<Sorter> sorters) {
		final List<SorterOrigin> recorded = this.trackedDeques.get(this.rootDeque);
		Assert.isPremiseValid(recorded != null && recorded.size() <= sorters.size(),
			"The planned top-level sorter list must contain every recorded position!");
		final List<SorterOrigin> origins = new ArrayList<>(sorters.size() + 1);
		for (final Sorter sorter : sorters) {
			final int index = origins.size();
			final boolean hasOrigin = index < recorded.size();
			Assert.isPremiseValid(
				hasOrigin || sorter == NoSorter.INSTANCE || sorter == TranslatedPrimaryKeySorter.INSTANCE,
				() -> "Top-level sorter at position " + index + " has no recorded origin."
			);
			origins.add(originFor(sorter, hasOrigin ? recorded.get(index) : null));
		}
		origins.add(originFor(NoSorter.INSTANCE, null));
		return List.copyOf(origins);
	}

	/**
	 * Publishes each numbered segment together with the origins of its embedded sorters.
	 *
	 * @return shared read-only list of segments in ordinal order
	 */
	@Nonnull
	private List<SegmentOccurrence> freezeSegmentOccurrences() {
		Assert.isPremiseValid(this.segmentSorters.size() == this.nextSegment &&
			this.segmentDeques.size() == this.nextSegment, "Every numbered segment must have been translated!");
		final List<SegmentOccurrence> segments = new ArrayList<>(this.nextSegment);
		for (int ordinal = 0; ordinal < this.nextSegment; ordinal++) {
			final Deque<Sorter> deque = this.segmentDeques.get(ordinal);
			final List<SorterOrigin> recorded = this.trackedDeques.get(deque);
			Assert.isPremiseValid(recorded.size() == deque.size(), "Every embedded sorter needs an origin!");
			final List<SorterOrigin> origins = new ArrayList<>(recorded.size());
			for (final Sorter sorter : deque) {
				origins.add(originFor(sorter, recorded.get(origins.size())));
			}
			final SegmentPosition position = this.enumeration.segments.get(ordinal);
			segments.add(new SegmentOccurrence(ordinal, position.predicate().positions(), position.constraint(),
				this.segmentSorters.get(ordinal), List.copyOf(origins)));
		}
		return List.copyOf(segments);
	}

	/**
	 * Resolves the relevance id and the final sorter instance at a recorded position.
	 *
	 * @param sorter final sorter at this position
	 * @param recorded original association, null for default order
	 * @return origin referencing the final planned sorter
	 */
	@Nonnull
	private static SorterOrigin originFor(@Nonnull Sorter sorter, @Nullable SorterOrigin recorded) {
		if (recorded == null) {
			return new SorterOrigin(sorter, null, null, null);
		}
		final int ordering = sorter instanceof RelevanceTextSorter relevance ? relevance.getOrderingId() : -1;
		if (recorded.sorter() == sorter && ordering < 0) {
			return recorded;
		}
		final Integer relevanceId = ordering < 0 ? null : ordering;
		return new SorterOrigin(sorter, recorded.origin(), recorded.referenceName(), relevanceId);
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
	 * @param formulaSources lowest surviving source per formula across the ordering's contributing filters
	 */
	private static void collectSlotIds(
		@Nonnull Object key, @Nullable Set<Scope> scopes,
		@Nonnull Map<FulltextFormula, List<ScoringOccurrence>> scorers,
		@Nonnull TextMatchesOccurrences bindings, @Nonnull List<TextMatchesOccurrence> occurrences,
		@Nonnull IntStream.Builder destination, @Nonnull Map<FulltextFormula, Integer> formulaSources
	) {
		final BitSet ids = new BitSet(occurrences.size());
		if (key instanceof SourceIdentity) {
			for (final Map.Entry<FulltextFormula, List<ScoringOccurrence>> scorer : scorers.entrySet()) {
				final FulltextFormula formula = scorer.getKey();
				if (key.equals(formula.getFulltextSourceIdentity())) {
					Assert.isPremiseValid(!scorer.getValue().isEmpty(),
						"A surviving relevance formula must have an occurrence binding.");
					// A null source marks a surviving formula whose occurrences all lie outside the ordering's
					// scopes, which the ranking writer tells apart from a formula without any binding.
					formulaSources.putIfAbsent(formula, null);
					for (final ScoringOccurrence occurrence : scorer.getValue()) {
						if (scopes == null || scopes.contains(occurrence.scope())) {
							ids.set(occurrence.id());
							// Main-filter ids precede predicate ids. A shared formula credits its lowest surviving id.
							formulaSources.merge(formula, occurrences.get(occurrence.id()).id(), Math::min);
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
