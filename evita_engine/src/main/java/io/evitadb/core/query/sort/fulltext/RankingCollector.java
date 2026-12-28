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

import io.evitadb.api.query.order.Segment;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Captures relevance, segment and page sorting in one real execution. Execution-confined and not thread-safe. */
public final class RankingCollector {
	/** Shared planned orderings in id order. */
	@Nonnull private final List<OrderingOccurrence> orderings;
	/** Shared read-only keys in signed ascending order. */
	@Nonnull private final int[] namedKeys;
	/** Per-key data, allocated only when the request names keys. */
	@Nullable private final NamedKeyCaptureData namedKeyCapture;
	/** One status for each planned ordering, indexed by query id. */
	@Nonnull private final OrderingStatus[] statuses;
	/** Captured invocations in execution order. */
	@Nonnull private final List<OrderingInvocation> invocations;
	/** Shared planned origins of top-level sorters, followed by the fallback; empty when the plan published none. */
	@Nonnull private final List<SorterOrigin> sorterOrigins;
	/** Shared planned segment occurrences, in ordinal order. */
	@Nonnull private final List<SegmentOccurrence> segmentOccurrences;
	/** Top-level sorter invocations in execution order. */
	@Nonnull private final List<SorterInvocation> sorterInvocations;
	/** Reached segments by ordinal, with null for an unreached segment. */
	@Nonnull private final SegmentInvocation[] segmentInvocations;
	/** The page array length, zero when the offset is at or past the total. */
	private int pageLength;

	/**
	 * Initializes the status of every planned ordering before any sorter runs.
	 *
	 * @param orderings the executed plan's relevance orderings in query id order
	 * @param sorterOrigins shared read-only top-level sorter origins with the fallback last
	 * @param segmentOccurrences shared read-only plan segments in ordinal order
	 * @param namedKeys shared read-only distinct primary keys in signed ascending order
	 */
	public RankingCollector(
		@Nonnull List<OrderingOccurrence> orderings, @Nonnull List<SorterOrigin> sorterOrigins,
		@Nonnull List<SegmentOccurrence> segmentOccurrences, @Nonnull int[] namedKeys
	) {
		this.orderings = orderings;
		this.namedKeys = namedKeys;
		if (namedKeys.length == 0) {
			this.namedKeyCapture = null;
		} else {
			final int[] keyTakingSegments = new int[namedKeys.length];
			Arrays.fill(keyTakingSegments, -1);
			this.namedKeyCapture = new NamedKeyCaptureData(
				new NamedKeyOrderingFacts[orderings.size()],
				new NamedKeySegmentOutcome[segmentOccurrences.size()][],
				keyTakingSegments
			);
		}
		this.sorterOrigins = sorterOrigins;
		this.segmentOccurrences = segmentOccurrences;
		this.sorterInvocations = new ArrayList<>(sorterOrigins.size());
		this.segmentInvocations = new SegmentInvocation[segmentOccurrences.size()];
		this.statuses = new OrderingStatus[orderings.size()];
		this.invocations = new ArrayList<>(orderings.size());
		for (final OrderingOccurrence ordering : orderings) {
			this.statuses[ordering.id()] = ordering.accessors().length == 0 ?
				OrderingStatus.NO_TEXT_SOURCE : OrderingStatus.NOT_REACHED;
		}
	}

	/**
	 * Checks whether this execution needs per-key evidence.
	 *
	 * @return true when the demand names at least one key
	 */
	public boolean hasNamedKeys() {
		return this.namedKeys.length != 0;
	}

	/**
	 * Keeps only the candidate memberships, scores and ranks of named keys in the live combined vector.
	 *
	 * @param ordering id of the relevance ordering being scored
	 * @param candidates distinct scoped candidates in signed ascending order
	 * @param composites scores parallel to those candidates
	 */
	public void recordNamedKeyScores(int ordering, @Nonnull int[] candidates, @Nonnull long[] composites) {
		Assert.isPremiseValid(candidates.length == composites.length,
			() -> "Candidates and composites are misaligned for relevance ordering " + ordering + ".");
		final NamedKeyOrderingFacts facts = getNamedKeyOrderingFacts(ordering);
		final int[] candidateIndexes = new int[this.namedKeys.length];
		final int[] namedKeyIndexes = new int[this.namedKeys.length];
		int found = 0;
		for (int i = 0; i < this.namedKeys.length; i++) {
			final int index = Arrays.binarySearch(candidates, this.namedKeys[i]);
			if (index >= 0) {
				facts.candidate()[i] = true;
				facts.composite()[i] = composites[index];
				candidateIndexes[found] = index;
				namedKeyIndexes[found++] = i;
			}
		}
		if (found > 0) {
			final int[] ranks = FulltextPhaseOneScorer.localRanks(
				candidates, composites, found == candidateIndexes.length ?
					candidateIndexes : Arrays.copyOf(candidateIndexes, found)
			);
			for (int i = 0; i < found; i++) {
				facts.localRanks()[namedKeyIndexes[i]] = ranks[i];
			}
		}
	}

	/**
	 * Captures the ordering's actual input and freezes which earlier segments took the named keys.
	 *
	 * @param ordering id of the relevance ordering about to be recorded
	 * @param input keys actually received, before scope restriction
	 */
	public void recordNamedKeyInput(int ordering, @Nonnull Bitmap input) {
		final NamedKeyOrderingFacts facts = getNamedKeyOrderingFacts(ordering);
		for (int i = 0; i < this.namedKeys.length; i++) {
			facts.inInput()[i] = input.contains(this.namedKeys[i]);
		}
		System.arraycopy(
			this.namedKeyCapture.keyTakingSegments(), 0, facts.takenBeforeOrdering(), 0, this.namedKeys.length
		);
	}

	/**
	 * Records what the reached segment established about each named key before the next sorter runs.
	 *
	 * @param ordinal ordinal of the reached numbered segment
	 * @param input keys the segment received
	 * @param selected predicate result, including the whole input with no predicate, null when unevaluated
	 * @param drained keys taken outside the supplied page range, null when there were none
	 * @param page result array holding the written keys to check in addition to the drained keys
	 * @param pageFrom inclusive start of the additional written range
	 * @param pageTo exclusive end of the additional written range
	 * @param noSorter whether the segment had no sorter that could place a key
	 * @param exhaustedBelowLimit whether the sorters ended with the page open and took less than the physical limit
	 * @param limitReached whether the take equals the effective limit, including the unlimited sentinel
	 */
	public void recordNamedKeySegmentOutcome(
		int ordinal, @Nonnull Bitmap input, @Nullable Bitmap selected, @Nullable PersistentRoaringBitmap drained,
		@Nonnull int[] page, int pageFrom, int pageTo,
		boolean noSorter, boolean exhaustedBelowLimit, boolean limitReached
	) {
		Assert.isPremiseValid(this.namedKeyCapture != null, "Named keys are required to record segment outcomes!");
		final NamedKeySegmentOutcome[][] segmentOutcomes = this.namedKeyCapture.segmentOutcomes();
		Assert.isPremiseValid(ordinal >= 0 && ordinal < segmentOutcomes.length && segmentOutcomes[ordinal] == null,
			"A planned segment can record named keys only once per execution!");
		// An explicit maximum integer limit has the same effective bound as an unlimited segment.
		final boolean declaredLimitReached =
			limitReached && this.segmentOccurrences.get(ordinal).segment().getLimit().isPresent();

		final boolean[] writtenNamedKeys = pageFrom == pageTo ? null : new boolean[this.namedKeys.length];
		for (int i = pageFrom; i < pageTo; i++) {
			final int index = Arrays.binarySearch(this.namedKeys, page[i]);
			if (index >= 0) {
				writtenNamedKeys[index] = true;
			}
		}
		final int[] keyTakingSegments = this.namedKeyCapture.keyTakingSegments();
		final NamedKeySegmentOutcome[] outcomes = new NamedKeySegmentOutcome[this.namedKeys.length];
		for (int i = 0; i < this.namedKeys.length; i++) {
			final int key = this.namedKeys[i];
			final boolean inInput = input.contains(key);
			final Boolean passedFilter = inInput && selected != null ? selected.contains(key) : null;
			final boolean taken = inInput && (
				(drained != null && drained.contains(key)) || (writtenNamedKeys != null && writtenNamedKeys[i])
			);
			final Boolean sortable;
			if (taken) {
				Assert.isPremiseValid(keyTakingSegments[i] < 0, "Only one numbered segment can take a named key!");
				keyTakingSegments[i] = ordinal;
				sortable = true;
			} else if (inInput && noSorter) {
				sortable = false;
			} else if (Boolean.TRUE.equals(passedFilter) && hasNamedKeyScore(ordinal, i)) {
				sortable = true;
			} else if (Boolean.TRUE.equals(passedFilter) && exhaustedBelowLimit) {
				sortable = false;
			} else {
				sortable = null;
			}
			outcomes[i] = new NamedKeySegmentOutcome(
				key, ordinal, inInput, passedFilter, taken, declaredLimitReached, sortable
			);
		}
		segmentOutcomes[ordinal] = outcomes;
	}

	/**
	 * Assembles the key's evidence for every planned relevance ordering in id order.
	 *
	 * @param primaryKey key named in the demand
	 * @return immutable rankings including orderings that did not run
	 */
	@Nonnull
	public List<NamedKeyRanking> getNamedKeyRankings(int primaryKey) {
		final int index = getNamedKeyIndex(primaryKey);
		final OrderingInvocation[] orderingInvocations = new OrderingInvocation[this.orderings.size()];
		for (final OrderingInvocation invocation : this.invocations) {
			orderingInvocations[invocation.ordering()] = invocation;
		}
		final List<NamedKeyRanking> rankings = new ArrayList<>(this.orderings.size());
		for (final OrderingOccurrence ordering : this.orderings) {
			final int id = ordering.id();
			final OrderingStatus status = getStatus(id);
			// An ordering without a text source or one the page never reached has no invocation to capture.
			final NamedKeyOrderingFacts facts =
				orderingInvocations[id] == null ? null : this.namedKeyCapture.orderingFacts()[id];
			final int rank = facts == null ? 0 : facts.localRanks()[index];
			final int takingSegment = getTakingSegment(ordering, status, facts, index);
			rankings.add(new NamedKeyRanking(
				primaryKey, id, ordering.segment(), status, orderingInvocations[id],
				facts != null && facts.inInput()[index], facts != null && facts.candidate()[index],
				facts == null ? 0L : facts.composite()[index], rank == 0 ? null : rank,
				takingSegment < 0 ? null : takingSegment
			));
		}
		return List.copyOf(rankings);
	}

	/**
	 * Assembles the key's outcomes for numbered segments in ordinal order.
	 *
	 * @param primaryKey key named in the demand
	 * @return immutable outcomes of reached segments
	 */
	@Nonnull
	public List<NamedKeySegmentOutcome> getNamedKeySegmentOutcomes(int primaryKey) {
		final int index = getNamedKeyIndex(primaryKey);
		final List<NamedKeySegmentOutcome> outcomes = new ArrayList<>();
		for (final NamedKeySegmentOutcome[] segment : this.namedKeyCapture.segmentOutcomes()) {
			if (segment != null) {
				outcomes.add(segment[index]);
			}
		}
		return List.copyOf(outcomes);
	}

	/**
	 * Finds a key's column in the capture.
	 *
	 * @param primaryKey key named in the demand
	 * @return its index in the shared named key array
	 */
	private int getNamedKeyIndex(int primaryKey) {
		final int index = Arrays.binarySearch(this.namedKeys, primaryKey);
		Assert.isPremiseValid(index >= 0, "The key was not named for explanation!");
		return index;
	}

	/**
	 * Resolves the numbered segment that took a named key before an ordering could rank it.
	 *
	 * @param ordering planned ordering whose evidence is being assembled
	 * @param status the ordering's outcome in this execution
	 * @param facts the ordering's captured facts, null when it has no invocation
	 * @param index column of the named key
	 * @return for an unreached ordering, the segment that took the key during the execution unless it is the
	 * ordering's own segment; otherwise the segment frozen when the ordering received its input; -1 when none
	 */
	private int getTakingSegment(
		@Nonnull OrderingOccurrence ordering, @Nonnull OrderingStatus status, @Nullable NamedKeyOrderingFacts facts,
		int index
	) {
		if (status == OrderingStatus.NOT_REACHED) {
			final int segment = this.namedKeyCapture.keyTakingSegments()[index];
			return ordering.segment() != null && ordering.segment() == segment ? -1 : segment;
		}
		return facts == null ? -1 : facts.takenBeforeOrdering()[index];
	}

	/**
	 * Returns or creates the facts of an ordering before its invocation is published.
	 *
	 * @param ordering id of the ordering being captured
	 * @return per-key storage for that ordering
	 */
	@Nonnull
	private NamedKeyOrderingFacts getNamedKeyOrderingFacts(int ordering) {
		Assert.isPremiseValid(this.namedKeyCapture != null, "Named keys are required to record ordering facts!");
		Assert.isPremiseValid(getStatus(ordering) == OrderingStatus.NOT_REACHED,
			"Named key facts must be recorded before the invocation!");
		final NamedKeyOrderingFacts[] orderingFacts = this.namedKeyCapture.orderingFacts();
		if (orderingFacts[ordering] == null) {
			final int size = this.namedKeys.length;
			orderingFacts[ordering] = new NamedKeyOrderingFacts(
				new boolean[size], new boolean[size], new long[size], new int[size], new int[size]
			);
		}
		return orderingFacts[ordering];
	}

	/**
	 * Checks whether this segment could place the key under any of its invoked relevance orderings.
	 *
	 * @param ordinal ordinal of the segment that is about to exit
	 * @param index column of the named key
	 * @return true when at least one of the segment's orderings gave the key a nonzero composite
	 */
	private boolean hasNamedKeyScore(int ordinal, int index) {
		for (final OrderingOccurrence ordering : this.orderings) {
			if (ordering.segment() != null && ordering.segment() == ordinal &&
				getStatus(ordering.id()) == OrderingStatus.RANKED &&
				this.namedKeyCapture.orderingFacts()[ordering.id()].composite()[index] != 0L) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Records the first and only invocation of this ordering in the current execution.
	 *
	 * @param invocation captured slice and the state the sorter received
	 */
	public void record(@Nonnull OrderingInvocation invocation) {
		final int id = invocation.ordering();
		Assert.isPremiseValid(id >= 0 && id < this.statuses.length && this.statuses[id] == OrderingStatus.NOT_REACHED,
			"A planned relevance sorter can be recorded only once per execution!");
		Assert.isPremiseValid(
			invocation.status() != OrderingStatus.NO_TEXT_SOURCE && invocation.status() != OrderingStatus.NOT_REACHED,
			"A relevance sorter invocation needs an execution status!"
		);
		Assert.isPremiseValid(
			this.namedKeyCapture == null || this.namedKeyCapture.orderingFacts()[id] != null,
			() -> "Relevance ordering " + id + " ran without recording facts for the named primary keys."
		);
		this.statuses[id] = invocation.status();
		this.invocations.add(invocation);
	}

	/**
	 * Sets the number of page positions the sorting pass must place.
	 *
	 * @param pageLength length of the result array allocated by the plan
	 */
	public void setRankingPageLength(int pageLength) {
		this.pageLength = pageLength;
	}

	/**
	 * Finds the ordinal of a planned segment by sorter identity.
	 *
	 * @param segmentSorter sorter running the segment
	 * @return the ordinal, or -1 when the segment is outside the numbered root ordering
	 */
	public int segmentOf(@Nonnull Sorter segmentSorter) {
		for (final SegmentOccurrence occurrence : this.segmentOccurrences) {
			if (occurrence.sorter() == segmentSorter) {
				return occurrence.ordinal();
			}
		}
		return -1;
	}

	/**
	 * Resolves the reserved fallback index from the plan's published origins.
	 *
	 * @return the index immediately after the planned top-level sorter list, -1 when the plan published no origins
	 * ({@link RankingPlanData#EMPTY})
	 */
	public int getFallbackSorterIndex() {
		return this.sorterOrigins.size() - 1;
	}

	/**
	 * Appends the counters for a top-level sorter that ran.
	 *
	 * @param invocation captured top-level sorter counters
	 */
	public void record(@Nonnull SorterInvocation invocation) {
		this.sorterInvocations.add(invocation);
	}

	/**
	 * Records the first and only invocation of a numbered segment.
	 *
	 * @param invocation the segment's result and embedded sorter counters
	 */
	public void record(@Nonnull SegmentInvocation invocation) {
		final int ordinal = invocation.segment();
		Assert.isPremiseValid(
			ordinal >= 0 && ordinal < this.segmentInvocations.length && this.segmentInvocations[ordinal] == null,
			"A planned segment can be recorded only once per execution!"
		);
		this.segmentInvocations[ordinal] = invocation;
	}

	/**
	 * Returns the counters of a numbered segment.
	 *
	 * @param ordinal segment's zero-based number in the query
	 * @return the segment's execution counters, null when it was not reached
	 */
	@Nullable
	public SegmentInvocation getSegmentInvocation(int ordinal) {
		return this.segmentInvocations[ordinal];
	}

	/**
	 * Resolves the sorter that placed each contiguous range of the page.
	 *
	 * @return immutable placements in page order covering the result array
	 */
	@Nonnull
	public List<PagePlacement> getPlacements() {
		final List<PagePlacement> placements = new ArrayList<>();
		int peak = 0;
		for (final SorterInvocation invocation : this.sorterInvocations) {
			final SorterOrigin origin = originFor(this.sorterOrigins, invocation.index());
			Assert.isPremiseValid(invocation.incomingPeak() == peak && invocation.written() >= 0 &&
				invocation.written() <= this.pageLength - peak, "Top-level sorter ranges must tile the page!");
			final int ordinal = segmentOf(origin.sorter());
			if (ordinal < 0) {
				Assert.isPremiseValid(!(origin.origin() instanceof Segment),
					() -> "Invoked segment sorter at position " + invocation.index() +
						" has no planned segment ordinal.");
				appendPlacement(placements, invocation, origin, null);
			} else {
				appendSegmentPlacements(placements, invocation, ordinal);
			}
			peak += invocation.written();
		}
		Assert.isPremiseValid(peak == this.pageLength, "Sorter ranges must cover the entire page!");
		return List.copyOf(placements);
	}

	/**
	 * Resolves the embedded placements for one numbered segment and checks that they tile its top-level range.
	 *
	 * @param placements destination in page order
	 * @param invocation the enclosing top-level sorter invocation
	 * @param ordinal ordinal of its numbered segment
	 */
	private void appendSegmentPlacements(
		@Nonnull List<PagePlacement> placements, @Nonnull SorterInvocation invocation, int ordinal
	) {
		final SegmentInvocation segment = getSegmentInvocation(ordinal);
		Assert.isPremiseValid(segment != null && segment.incomingPeak() == invocation.incomingPeak() &&
			segment.written() == invocation.written(), "The segment must account for its top-level range!");
		final List<SorterOrigin> origins = this.segmentOccurrences.get(ordinal).sorters();
		int written = 0;
		for (final SorterInvocation embedded : segment.sorters()) {
			final SorterOrigin origin = originFor(origins, embedded.index());
			Assert.isPremiseValid(embedded.incomingPeak() == invocation.incomingPeak() + written &&
				embedded.written() >= 0 && embedded.written() <= segment.written() - written,
				"Embedded sorter ranges must tile their segment!");
			appendPlacement(placements, embedded, origin, segment);
			written += embedded.written();
		}
		Assert.isPremiseValid(written == segment.written(), "Embedded sorter ranges must cover their segment!");
	}

	/**
	 * Looks up the planned origin of an invoked sorter by position.
	 *
	 * @param origins planned origins of the relevant sorter list
	 * @param index position captured during execution
	 * @return the planned origin
	 */
	@Nonnull
	private static SorterOrigin originFor(@Nonnull List<SorterOrigin> origins, int index) {
		Assert.isPremiseValid(index >= 0 && index < origins.size(), "An invocation must name a planned sorter!");
		return origins.get(index);
	}

	/**
	 * Appends the nonempty page range placed by this sorter.
	 *
	 * @param placements destination in page order
	 * @param invocation actual counters of the placing sorter
	 * @param origin planned origin of that sorter
	 * @param segment enclosing segment invocation, null for a top-level placement
	 */
	private static void appendPlacement(
		@Nonnull List<PagePlacement> placements, @Nonnull SorterInvocation invocation, @Nonnull SorterOrigin origin,
		@Nullable SegmentInvocation segment
	) {
		if (invocation.written() > 0) {
			final int from = invocation.incomingPeak();
			final int rank = invocation.skipped() + 1;
			final int position = invocation.incomingSkipped() + from + rank;
			placements.add(new PagePlacement(from, from + invocation.written(),
				segment == null ? null : segment.segment(), origin, position, rank,
				segment == null ? null : position - segment.firstPosition() + 1));
		}
	}

	/**
	 * Returns the invocations recorded in execution order.
	 *
	 * @return immutable list of the invoked orderings' outcomes
	 */
	@Nonnull
	public List<OrderingInvocation> getInvocations() {
		return List.copyOf(this.invocations);
	}

	/**
	 * Returns the outcome of an ordering, including when its sorter did not run.
	 *
	 * @param orderingId query id of the ordering
	 * @return the ordering's current status
	 */
	@Nonnull
	public OrderingStatus getStatus(int orderingId) {
		return this.statuses[orderingId];
	}

	/**
	 * Allocated only for an execution with named keys.
	 *
	 * @param orderingFacts per-ordering facts by id, with null for orderings that have no evidence
	 * @param segmentOutcomes outcomes by ordinal and key index, with a null row for each unreached segment
	 * @param keyTakingSegments segment by key index, with -1 for keys no numbered segment took
	 */
	private record NamedKeyCaptureData(
		@Nonnull NamedKeyOrderingFacts[] orderingFacts, @Nonnull NamedKeySegmentOutcome[][] segmentOutcomes,
		@Nonnull int[] keyTakingSegments
	) { }

	/**
	 * One ordering's arrays, indexed by position in the shared named key array.
	 *
	 * @param inInput whether the sorter received each named key
	 * @param candidate whether the sorter scored each named key
	 * @param composite the combined score of each named key, zero for keys that did not score
	 * @param localRanks each key's one-based rank, zero for keys that did not score
	 * @param takenBeforeOrdering segment that took each key before this ordering ran, or -1
	 */
	private record NamedKeyOrderingFacts(
		@Nonnull boolean[] inInput, @Nonnull boolean[] candidate, @Nonnull long[] composite,
		@Nonnull int[] localRanks, @Nonnull int[] takenBeforeOrdering
	) { }
}
