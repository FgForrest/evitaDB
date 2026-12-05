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
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Captures relevance, segment and page sorting in one real execution. Execution-confined and not thread-safe. */
public final class RankingCollector {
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
	 */
	public RankingCollector(
		@Nonnull List<OrderingOccurrence> orderings, @Nonnull List<SorterOrigin> sorterOrigins,
		@Nonnull List<SegmentOccurrence> segmentOccurrences
	) {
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
}
