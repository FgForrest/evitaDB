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

import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.filter.EntityHaving;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.OrderInScope;
import io.evitadb.api.query.order.RelevanceText;
import io.evitadb.api.query.order.Segment;
import io.evitadb.api.query.order.Segments;
import io.evitadb.core.query.filter.translator.fulltext.SegmentPredicateOccurrences;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrence;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Query-level ordering and segment positions, shared by the registries of all eligible plan candidates. */
public final class OrderingOccurrences {
	/** Relevance orderings in id order. */
	@Nonnull final List<OrderingPosition> orderings;
	/** Segments in ordinal order, including those without a relevance ordering or predicate. */
	@Nonnull final List<SegmentPosition> segments;

	/**
	 * Freezes the query-level numbering.
	 *
	 * @param orderings relevance text positions in document order
	 * @param segments segment positions in document order
	 */
	private OrderingOccurrences(@Nonnull List<OrderingPosition> orderings, @Nonnull List<SegmentPosition> segments) {
		this.orderings = List.copyOf(orderings);
		this.segments = List.copyOf(segments);
	}

	/**
	 * Numbers the relevance orderings and segments of a normalized query in one traversal.
	 *
	 * @param orderBy normalized ordering root, null when the query has none
	 * @param mainFilterCount number of text occurrences in the main filter
	 * @return immutable ordering and segment enumeration
	 */
	@Nonnull
	public static OrderingOccurrences enumerateOrderings(@Nullable OrderConstraint orderBy, int mainFilterCount) {
		final List<OrderingPosition> orderings = new ArrayList<>();
		final List<SegmentPosition> segments = new ArrayList<>();
		if (orderBy != null) {
			enumerateOrderings(orderBy, new int[0], mainFilterCount, new ArrayList<>(), orderings, segments);
		}
		return new OrderingOccurrences(orderings, segments);
	}

	/**
	 * Returns the predicate metadata for a numbered segment.
	 *
	 * @param ordinal zero-based segment ordinal across all containers
	 * @return segment and predicate positions in query order
	 */
	@Nonnull
	public SegmentPredicateOccurrences getSegmentPredicateOccurrences(int ordinal) {
		return this.segments.get(ordinal).predicate();
	}

	/**
	 * Tracks child slots through the root, scope and segment containers that can hold relevance orderings.
	 *
	 * @param constraint current ordering node
	 * @param positions path of child slots from the normalized ordering root
	 * @param mainFilterCount number of text occurrences in the main filter
	 * @param occurrences cumulative occurrence ids across segment predicates
	 * @param orderings destination for relevance ordering positions
	 * @param segments destination for segment positions
	 */
	private static void enumerateOrderings(
		@Nonnull OrderConstraint constraint, @Nonnull int[] positions, int mainFilterCount,
		@Nonnull List<TextMatchesOccurrence> occurrences, @Nonnull List<OrderingPosition> orderings,
		@Nonnull List<SegmentPosition> segments
	) {
		if (constraint instanceof RelevanceText relevanceText) {
			orderings.add(new OrderingPosition(relevanceText, positions));
		} else if (constraint instanceof OrderBy || constraint instanceof OrderInScope ||
			constraint instanceof Segments || constraint instanceof Segment) {
			if (constraint instanceof Segment segment) {
				final EntityHaving predicate = segment.getEntityHaving().orElse(null);
				final int firstOccurrence = occurrences.size();
				if (predicate != null) {
					TextMatchesOccurrence.appendSegmentPredicateOccurrences(
						new FilterBy(predicate.getChildren()), mainFilterCount, occurrences
					);
				}
				segments.add(new SegmentPosition(segment, new SegmentPredicateOccurrences(
					segments.size(), positions, predicate, occurrences.subList(firstOccurrence, occurrences.size())
				)));
			}
			final OrderConstraint[] children = (OrderConstraint[]) ((ConstraintContainer<?>) constraint).getChildren();
			// A segment translates only its first orderBy, with any limit stored beside it.
			final OrderBy segmentOrderBy = constraint instanceof Segment segment ? segment.getOrderBy() : null;
			for (int i = 0; i < children.length; i++) {
				if (segmentOrderBy == null || children[i] == segmentOrderBy) {
					final int[] childPositions = Arrays.copyOf(positions, positions.length + 1);
					childPositions[positions.length] = i;
					enumerateOrderings(children[i], childPositions, mainFilterCount, occurrences, orderings, segments);
					if (segmentOrderBy != null) {
						break;
					}
				}
			}
		}
	}

	/**
	 * A relevance ordering position in the normalized query.
	 *
	 * @param constraint original ordering instance for the visitor's identity check
	 * @param positions shared read-only path of child slots
	 */
	record OrderingPosition(@Nonnull RelevanceText constraint, @Nonnull int[] positions) { }

	/**
	 * A segment's identity paired with its predicate metadata.
	 *
	 * @param constraint original segment instance for the visitor's identity check
	 * @param predicate text occurrences of this segment's predicate
	 */
	record SegmentPosition(@Nonnull Segment constraint, @Nonnull SegmentPredicateOccurrences predicate) { }
}
