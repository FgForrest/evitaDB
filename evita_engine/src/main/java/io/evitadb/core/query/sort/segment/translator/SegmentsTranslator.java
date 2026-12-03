/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.core.query.sort.segment.translator;

import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.Segment;
import io.evitadb.api.query.order.Segments;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.common.translator.SelfTraversingTranslator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.fulltext.OrderingOccurrenceRegistry;
import io.evitadb.core.query.sort.segment.sorter.SegmentSorter;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.exception.EvitaInvalidUsageException;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Stream;

/**
 * This implementation of {@link OrderingConstraintTranslator} converts {@link Segments} to a chain of
 * {@link SegmentSorter} instances, one per {@link Segment}.
 *
 * A segment consists only of the entities its own ordering can sort: an entity lacking the data the ordering sorts
 * by - an attribute, a reference, a price - is excluded from the segment and left to the following segments, or to
 * the entities appended after all of them. That is why the sorters of a segment's ordering are collected by
 * {@link OrderByVisitor#collectSegmentSorters(Formula, Runnable)}, without the default {@link NoSorter}, which would
 * otherwise place every such entity at the end of the segment. An explicit ascending primary key order still sorts
 * every entity of its scope - every entity carries a primary key - because within a segment its translator registers
 * a sorter of its own at the declared position (see
 * {@link io.evitadb.core.query.sort.primaryKey.translator.EntityPrimaryKeyNaturalTranslator}).
 *
 * Nested segments - a {@link Segments} container anywhere in the ordering of a segment - are rejected with
 * {@link EvitaInvalidUsageException} when the query is planned.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class SegmentsTranslator implements OrderingConstraintTranslator<Segments>, SelfTraversingTranslator {

	/**
	 * Builds each scored predicate before exposing it to that segment's ordering only.
	 *
	 * @param segments group of independent result segments
	 * @param orderByVisitor candidate visitor that translates each segment's ordering
	 * @return segment sorters in document order
	 */
	@Nonnull
	@Override
	public Stream<Sorter> createSorter(@Nonnull Segments segments, @Nonnull OrderByVisitor orderByVisitor) {
		// a segmentation of one segment has no defined meaning - the check runs here rather than in the constraint
		// constructors, so that a stored query of this shape can still be deserialized (e.g. in a traffic recording)
		if (orderByVisitor.isWithinSegment()) {
			throw new EvitaInvalidUsageException(
				"Nested `segments` are not supported - the ordering of a `segment` must not contain another " +
					"`segments` container: " + segments
			);
		}
		// map each segment to a separate sorter
		return Arrays.stream(segments.getSegments())
			.map(segment -> {
				final QueryPlanningContext queryContext = orderByVisitor.getQueryContext();
				final OrderingOccurrenceRegistry registry = orderByVisitor.getOrderingOccurrenceRegistry();
				// Inline reference ordering can use this visitor for segments in its own ordering domain.
				final boolean bindTextOccurrences = registry != null &&
					orderByVisitor.getProcessingScope().referenceSchema() == null;
				// The ordinary predicate mapper and supplier capture only their original inputs.
				final Optional<Formula> filteringFormula = bindTextOccurrences ?
					createRecordedPredicate(segment, queryContext, orderByVisitor) :
					segment.getEntityHaving().map(it -> queryContext.computeOnlyOnce(
						Collections.emptyList(),
						it,
						() -> FilterByVisitor.createFormulaForScoredFilter(
							queryContext,
							orderByVisitor.getProcessingScope().getScopes(),
							new FilterBy(it.getChildren()),
							queryContext.getFilterBy(),
							orderByVisitor.getSchema().getName(),
							() -> "Result segment filtering: " + it,
							false
						),
						// the collection and the processed scopes keep predicates planned for another collection or
						// scope set apart; the trailing `2L` marks the entry as the scored segment carrier, whose
						// value holds the membership together with its score sources
						LongHashFunction.xx3().hashChars(orderByVisitor.getSchema().getName()),
						orderByVisitor.getProcessingScope().getScopes().stream()
							.mapToLong(scope -> 1L << scope.ordinal()).sum(),
						2L
					));
				// first, create sorter by the ordering constraint contents - the entities they cannot sort fall out of
				// the segment, unless the ordering asks for the ascending primary key order, which sorts them all
				final OrderBy orderBy = segment.getOrderBy();
				final OrderConstraint[] orderConstraints = orderBy.getChildren();
				final Runnable translate = () -> {
					for (final OrderConstraint orderConstraint : orderConstraints) {
						orderConstraint.accept(orderByVisitor);
					}
				};
				final List<Sorter> embeddedSorters = bindTextOccurrences ?
					collectSegmentSortersWithOccurrences(
						orderByVisitor, Objects.requireNonNull(registry), segment, filteringFormula.orElse(null), translate
					) :
					orderByVisitor.collectSegmentSorters(filteringFormula.orElse(null), translate);
				// optionally, retrieve the limit for the segment
				final OptionalInt limit = segment.getLimit();
				// segment sorter will delegate sorting to internal sorter, but will limit the number of sorted records
				// and also exclude records that were already sorted by previous segments
				final SegmentSorter sorter = new SegmentSorter(
					embeddedSorters,
					filteringFormula.orElse(null),
					limit.orElse(Integer.MAX_VALUE)
				);
				if (bindTextOccurrences) {
					Objects.requireNonNull(registry).bindSegmentSorter(sorter);
				}
				return sorter;
			});
	}

	/**
	 * Plans the segment predicate with its local scorer bindings under a separate memo key.
	 *
	 * @param segment segment whose predicate supplies scorer provenance
	 * @param queryContext context owning the memo
	 * @param visitor ordering visitor supplying the collection and scopes
	 * @return memoized predicate when there is one
	 */
	@Nonnull
	private static Optional<Formula> createRecordedPredicate(
		@Nonnull Segment segment, @Nonnull QueryPlanningContext queryContext, @Nonnull OrderByVisitor visitor
	) {
		return segment.getEntityHaving().map(it -> queryContext.computeOnlyOnce(
			Collections.emptyList(),
			it,
			() -> FilterByVisitor.createFormulaForScoredFilter(
				queryContext,
				visitor.getProcessingScope().getScopes(),
				new FilterBy(it.getChildren()),
				queryContext.getFilterBy(),
				visitor.getSchema().getName(),
				() -> "Result segment filtering: " + it,
				true
			),
			LongHashFunction.xx3().hashChars(visitor.getSchema().getName()),
			visitor.getProcessingScope().getScopes().stream().mapToLong(scope -> 1L << scope.ordinal()).sum(),
			// `3L` marks the scored carrier whose predicate also holds its local text bindings; it never shares an
			// entry with the unbound `2L` carrier of the ordinary path, which stays exactly as it was
			3L
		));
	}

	/**
	 * Associates predicate bindings after memo lookup, then translates the ordering in this segment's frame.
	 *
	 * @param visitor active ordering visitor
	 * @param registry recording state of this plan candidate
	 * @param segment original segment at this position
	 * @param filteringFormula resolved predicate, null when the segment has none
	 * @param translate visits the segment's embedded ordering
	 * @return embedded sorters in the order they will execute
	 */
	@Nonnull
	private static List<Sorter> collectSegmentSortersWithOccurrences(
		@Nonnull OrderByVisitor visitor, @Nonnull OrderingOccurrenceRegistry registry, @Nonnull Segment segment,
		@Nullable Formula filteringFormula, @Nonnull Runnable translate
	) {
		registry.openSegment(segment, filteringFormula);
		try {
			return visitor.collectSegmentSorters(filteringFormula, () -> {
				registry.trackSorterDeque(visitor.getProcessingScope().sorters());
				translate.run();
			});
		} finally {
			registry.closeSegment();
		}
	}

}
