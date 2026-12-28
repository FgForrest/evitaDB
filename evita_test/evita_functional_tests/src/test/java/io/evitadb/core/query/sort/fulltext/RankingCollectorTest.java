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
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.filter.translator.fulltext.TextMatchesOccurrences;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedRecordsProvider;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter.MergeMode;
import io.evitadb.core.query.sort.primaryKey.sorter.ReversedPrimaryKeySorter;
import io.evitadb.core.query.sort.segment.sorter.SegmentSorter;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static io.evitadb.api.query.QueryConstraints.attributeNatural;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyNatural;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.api.query.QueryConstraints.segment;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus.*;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives {@link RankingCollector} directly with planned orderings and invocation records. The collector reads only
 * the number of scoring slots of an ordering, so a slot that is never asked for a score stands in for a real source.
 */
@Tag(ENGINE)
@Tag(QUERY)
@Tag(ORDER)
@Tag(FULLTEXT)
@DisplayName("Ranking capture of one query execution")
class RankingCollectorTest {

	/**
	 * Creates a planned ordering with the requested number of scoring slots.
	 *
	 * @param id query id of the ordering
	 * @param slots number of scoring slots, zero for an ordering without a text source
	 * @return the planned ordering
	 */
	@Nonnull
	private static OrderingOccurrence ordering(int id, int slots) {
		return ordering(id, slots, null);
	}

	/** Creates a planned ordering with an optional enclosing segment. */
	@Nonnull
	private static OrderingOccurrence ordering(int id, int slots, @Nullable Integer segment) {
		final FulltextScoreAccessor[] accessors = new FulltextScoreAccessor[slots];
		for (int i = 0; i < slots; i++) {
			accessors[i] = UnusedScoreSource.INSTANCE;
		}
		return new OrderingOccurrence(
			id, new int[]{id}, segment, null, Map.of(), null, accessors, new Object[slots], new int[slots][]
		);
	}

	/** Reads planned and invoked orderings in id order across signed keys. */
	@Test
	@DisplayName("Assembles one immutable ranking per planned ordering")
	void shouldAssembleOneRankingPerPlannedOrderingWhenKeysAreNamed() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 0), ordering(1, 1), ordering(2, 1)), List.of(), List.of(), new int[]{-1, 0}
		);
		final OrderingInvocation invoked = new OrderingInvocation(
			2, RANKED, 0, 0, 2, 1, new int[]{-1}, new long[]{9}, 0, 1
		);
		collector.recordNamedKeyScores(2, new int[]{-1, 0}, new long[]{9, 0});
		collector.recordNamedKeyInput(2, new BaseBitmap(-1, 0));
		collector.record(invoked);

		final List<NamedKeyRanking> rankings = collector.getNamedKeyRankings(-1);
		assertEquals(List.of(
			new NamedKeyRanking(-1, 0, null, NO_TEXT_SOURCE, null, false, false, 0, null, null),
			new NamedKeyRanking(-1, 1, null, NOT_REACHED, null, false, false, 0, null, null),
			new NamedKeyRanking(-1, 2, null, RANKED, invoked, true, true, 9, 1, null)
		), rankings);
		assertEquals(
			new NamedKeyRanking(0, 2, null, RANKED, invoked, true, true, 0, null, null),
			collector.getNamedKeyRankings(0).getLast()
		);
		assertThrows(UnsupportedOperationException.class, rankings::clear);
		assertThrows(GenericEvitaInternalError.class, () -> collector.recordNamedKeyInput(2, EmptyBitmap.INSTANCE));
	}

	/** Freezes capture time for invocations and resolves unreached orderings after sorting. */
	@Test
	@DisplayName("Fixes segment attribution before invocation and excludes an unreached ordering's own segment")
	void shouldFixTakenByOnlyFromSegmentsRecordedBeforeTheOrdering() {
		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of());
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 1, 0), ordering(1, 1, 0), ordering(2, 1, 1), ordering(3, 1, 1), ordering(4, 0)),
			List.of(), List.of(occurrence), new int[]{5}
		);
		final BaseBitmap input = new BaseBitmap(5);
		collector.recordNamedKeyInput(0, input);
		collector.record(invocation(0, NO_WINDOW));
		collector.recordNamedKeySegmentOutcome(0, input, input, null, new int[]{5}, 0, 1, false, false, false);
		collector.recordNamedKeyInput(2, EmptyBitmap.INSTANCE);
		collector.record(invocation(2, NO_CANDIDATES));

		final List<NamedKeyRanking> rankings = collector.getNamedKeyRankings(5);
		assertNull(rankings.get(0).takenBy());
		assertNull(rankings.get(1).takenBy());
		assertEquals(0, rankings.get(2).takenBy());
		assertEquals(0, rankings.get(3).takenBy());
		assertNull(rankings.get(4).takenBy());
		final List<NamedKeySegmentOutcome> outcomes = collector.getNamedKeySegmentOutcomes(5);
		assertEquals(List.of(new NamedKeySegmentOutcome(5, 0, true, true, true, false, true)), outcomes);
		assertThrows(UnsupportedOperationException.class, outcomes::clear);
	}

	/** A captured prefix includes skips and writes, while an off-window rank has no global position. */
	@Test
	@DisplayName("Derives the global position only for a key inside the captured prefix")
	void shouldDerivePositionOnlyInsideTheCapturedPrefix() {
		final OrderingInvocation invocation = new OrderingInvocation(
			0, RANKED, 0, 4, 3, 3, new int[]{1, 2}, new long[]{3, 2}, 1, 1
		);
		final NamedKeyRanking skipped = new NamedKeyRanking(1, 0, null, RANKED, invocation, true, true, 3, 1, null);
		final NamedKeyRanking written = new NamedKeyRanking(2, 0, null, RANKED, invocation, true, true, 2, 2, null);
		final NamedKeyRanking beyond = new NamedKeyRanking(3, 0, null, RANKED, invocation, true, true, 1, 3, null);
		assertEquals(5, skipped.position());
		assertEquals(6, written.position());
		assertNull(beyond.position());
		assertEquals(2, beyond.lastWrittenRank());
		final OrderingInvocation skipsOnly = new OrderingInvocation(
			0, RANKED, 0, 4, 1, 1, new int[]{1}, new long[]{3}, 1, 0
		);
		assertNull(new NamedKeyRanking(1, 0, null, RANKED, skipsOnly, true, true, 3, 1, null).lastWrittenRank());
	}

	/** The actual remainder depends on the input and on whether the selected prefix kept every scored key. */
	@Test
	@DisplayName("Derives hand-off from the ordering status and the captured window")
	void shouldDeriveHandedOnFromStatusAndWindow() {
		for (final OrderingStatus status : List.of(NO_WINDOW, NOTHING_IN_SCOPE, NONE_MATCHED)) {
			final OrderingInvocation empty = invocation(0, status);
			assertTrue(new NamedKeyRanking(2, 0, null, status, empty, true, false, 0, null, null).handedOn());
			assertFalse(new NamedKeyRanking(2, 0, null, status, empty, false, false, 0, null, null).handedOn());
		}
		final OrderingInvocation complete = new OrderingInvocation(
			0, RANKED, 0, 0, 3, 1, new int[]{1}, new long[]{2}, 0, 1
		);
		final OrderingInvocation partial = new OrderingInvocation(
			0, RANKED, 0, 0, 3, 2, new int[]{1}, new long[]{2}, 0, 1
		);
		assertTrue(new NamedKeyRanking(2, 0, null, RANKED, complete, true, true, 0, null, null).handedOn());
		assertFalse(new NamedKeyRanking(1, 0, null, RANKED, complete, true, true, 2, 1, null).handedOn());
		assertFalse(new NamedKeyRanking(2, 0, null, RANKED, partial, true, true, 0, null, null).handedOn());
	}

	/** Both readers require a key explicitly named in the input. */
	@Test
	@DisplayName("Rejects requests for rankings and segment outcomes of unnamed keys")
	void shouldThrowExceptionWhenPrimaryKeyWasNotNamed() {
		final RankingCollector collector = new RankingCollector(List.of(), List.of(), List.of(), new int[]{0});
		assertThrows(GenericEvitaInternalError.class, () -> collector.getNamedKeyRankings(-1));
		assertThrows(GenericEvitaInternalError.class, () -> collector.getNamedKeySegmentOutcomes(1));
	}

	/** Two numbered segments cannot both report a take of the same key. */
	@Test
	@DisplayName("Rejects the same named key being taken by two numbered segments")
	void shouldThrowExceptionWhenTwoSegmentsTakeTheSameKey() {
		final SegmentOccurrence first = collectorSegmentOccurrence(List.of());
		final SegmentOccurrence second = new SegmentOccurrence(
			1, new int[]{0, 1}, first.segment(), new SegmentSorter(List.of(), null, 3), List.of()
		);
		final RankingCollector collector = new RankingCollector(
			List.of(), List.of(), List.of(first, second), new int[]{5}
		);
		final BaseBitmap input = new BaseBitmap(5);
		final int[] page = {5};
		collector.recordNamedKeySegmentOutcome(0, input, input, null, page, 0, 1, false, false, false);
		assertThrows(GenericEvitaInternalError.class,
			() -> collector.recordNamedKeySegmentOutcome(1, input, input, null, page, 0, 1, false, false, false));
	}

	/**
	 * Creates an invocation that ranked nothing.
	 *
	 * @param ordering query id of the invoked ordering
	 * @param status outcome of the invocation
	 * @return the invocation record
	 */
	@Nonnull
	private static OrderingInvocation invocation(int ordering, @Nonnull OrderingStatus status) {
		return new OrderingInvocation(
			ordering, status, 0, 0, 0, 0, ArrayUtils.EMPTY_INT_ARRAY, ArrayUtils.EMPTY_LONG_ARRAY, 0, 0
		);
	}

	/** An ordering is classified by its plan before any sorter runs. */
	@Test
	@DisplayName("Starts an ordering without a text source as sourceless and every other one as not reached")
	void shouldInitializeStatusesWhenCreatedFromPlannedOrderings() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 0), ordering(1, 2)), List.of(), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);

		assertEquals(OrderingStatus.NO_TEXT_SOURCE, collector.getStatus(0));
		assertEquals(OrderingStatus.NOT_REACHED, collector.getStatus(1));
		assertTrue(collector.getInvocations().isEmpty());
	}

	/** Recording changes only the invoked ordering's status. */
	@Test
	@DisplayName("Stores the outcome and the invocation of an ordering that ran")
	void shouldStoreStatusAndInvocationWhenOrderingIsRecorded() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 1), ordering(1, 1)), List.of(), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		final OrderingInvocation invocation = invocation(1, OrderingStatus.NO_CANDIDATES);

		collector.record(invocation);

		assertEquals(OrderingStatus.NOT_REACHED, collector.getStatus(0));
		assertEquals(OrderingStatus.NO_CANDIDATES, collector.getStatus(1));
		assertEquals(1, collector.getInvocations().size());
		assertSame(invocation, collector.getInvocations().getFirst());
	}

	/** Each planned sorter runs at most once per execution. */
	@Test
	@DisplayName("Rejects a second invocation of the same ordering in one execution")
	void shouldThrowExceptionWhenOrderingIsRecordedTwice() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 1)), List.of(), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		collector.record(invocation(0, OrderingStatus.NONE_MATCHED));

		final GenericEvitaInternalError error = assertThrows(
			GenericEvitaInternalError.class, () -> collector.record(invocation(0, OrderingStatus.NONE_MATCHED))
		);

		assertTrue(error.getMessage().contains("recorded only once per execution"), error.getMessage());
		assertEquals(OrderingStatus.NONE_MATCHED, collector.getStatus(0));
	}

	/** Only a planned ordering with a sorter can be invoked. */
	@Test
	@DisplayName("Rejects an invocation of an ordering without a text source or outside the plan")
	void shouldThrowExceptionWhenOrderingCannotHaveRun() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 0)), List.of(), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);

		assertThrows(
			GenericEvitaInternalError.class, () -> collector.record(invocation(0, OrderingStatus.NONE_MATCHED))
		);
		assertThrows(
			GenericEvitaInternalError.class, () -> collector.record(invocation(1, OrderingStatus.NONE_MATCHED))
		);
		assertThrows(
			GenericEvitaInternalError.class, () -> collector.record(invocation(-1, OrderingStatus.NONE_MATCHED))
		);
		assertTrue(collector.getInvocations().isEmpty());
	}

	/** The two statuses taken from the plan never describe an invocation. */
	@Test
	@DisplayName("Rejects an invocation reporting a planned-only status")
	void shouldThrowExceptionWhenInvocationCarriesPlannedOnlyStatus() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 1)), List.of(), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);

		final GenericEvitaInternalError notReached = assertThrows(
			GenericEvitaInternalError.class, () -> collector.record(invocation(0, OrderingStatus.NOT_REACHED))
		);
		assertThrows(
			GenericEvitaInternalError.class, () -> collector.record(invocation(0, OrderingStatus.NO_TEXT_SOURCE))
		);

		assertTrue(notReached.getMessage().contains("needs an execution status"), notReached.getMessage());
		assertEquals(OrderingStatus.NOT_REACHED, collector.getStatus(0));
	}

	/** A reader keeps the invocations it read, whatever the execution records afterwards. */
	@Test
	@DisplayName("Returns a detached immutable copy of the invocations recorded so far")
	void shouldDetachInvocationsWhenTheyAreRead() {
		final RankingCollector collector = new RankingCollector(
			List.of(ordering(0, 1), ordering(1, 1)), List.of(), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		collector.record(invocation(0, OrderingStatus.NO_WINDOW));

		final List<OrderingInvocation> first = collector.getInvocations();
		collector.record(invocation(1, OrderingStatus.NOTHING_IN_SCOPE));

		assertEquals(1, first.size());
		assertEquals(2, collector.getInvocations().size());
		assertThrows(UnsupportedOperationException.class, () -> first.add(invocation(1, OrderingStatus.RANKED)));
	}

	/** Builds one physical segment backed by the supplied planned sorters. */
	@Nonnull
	private static SegmentOccurrence collectorSegmentOccurrence(@Nonnull List<SorterOrigin> origins) {
		return new SegmentOccurrence(0, new int[]{0, 0}, segment(orderBy(entityPrimaryKeyNatural(ASC))),
			new SegmentSorter(origins.stream().map(SorterOrigin::sorter).toList(), null, 3), origins);
	}

	/** Resolves the embedded ranges before appending the top-level fallback. */
	@Test
	@DisplayName("Resolves embedded and fallback placements with their own ranks in page order")
	void shouldResolvePlacementsInPageOrderWhenSegmentAndTopLevelSortersWrote() {
		final SorterOrigin descending = new SorterOrigin(
			ReversedPrimaryKeySorter.INSTANCE, entityPrimaryKeyNatural(DESC), null, null
		);
		final SorterOrigin ascending = new SorterOrigin(
			NoSorter.INSTANCE, entityPrimaryKeyNatural(ASC), null, null
		);
		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of(descending, ascending));
		final SorterOrigin defaultOrder = new SorterOrigin(NoSorter.INSTANCE, null, null, null);
		final RankingCollector collector = new RankingCollector(List.of(), List.of(
			new SorterOrigin(occurrence.sorter(), null, null, null), defaultOrder
		), List.of(occurrence), ArrayUtils.EMPTY_INT_ARRAY);
		collector.setRankingPageLength(4);
		collector.record(new SegmentInvocation(0, 0, 0, 2, 1, true, List.of(
			new SorterInvocation(0, 0, 0, 1, 1),
			new SorterInvocation(1, 1, 1, 1, 0)
		)));
		collector.record(new SorterInvocation(0, 0, 0, 2, 1));
		collector.record(new SorterInvocation(1, 2, 1, 2, 0));

		assertEquals(List.of(
			new PagePlacement(0, 1, 0, descending, 2, 2, 2),
			new PagePlacement(1, 2, 0, ascending, 3, 1, 3),
			new PagePlacement(2, 4, null, defaultOrder, 4, 1, null)
		), collector.getPlacements());
	}

	/** A reached empty segment still occupies its single invocation entry. */
	@Test
	@DisplayName("Rejects recording a segment for the second time in one execution")
	void shouldThrowExceptionWhenSegmentIsRecordedTwice() {
		final RankingCollector collector = new RankingCollector(
			List.of(), List.of(), List.of(collectorSegmentOccurrence(List.of())), ArrayUtils.EMPTY_INT_ARRAY
		);
		final SegmentInvocation segment = new SegmentInvocation(0, 0, 0, 0, 0, true, List.of());
		collector.record(segment);

		assertThrows(GenericEvitaInternalError.class, () -> collector.record(segment));
		assertSame(segment, collector.getSegmentInvocation(0));
	}

	/** Only the numbered plan instance identifies its segment. */
	@Test
	@DisplayName("Finds numbered segments by identity and returns minus one for others")
	void shouldReturnMinusOneWhenSegmentSorterIsNotNumbered() {
		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of());
		final RankingCollector collector = new RankingCollector(
			List.of(), List.of(), List.of(occurrence), ArrayUtils.EMPTY_INT_ARRAY
		);

		assertEquals(0, collector.segmentOf(occurrence.sorter()));
		assertEquals(-1, collector.segmentOf(collectorSegmentOccurrence(List.of()).sorter()));
	}

	/** An uninvoked segment contributes neither a row nor a placement. */
	@Test
	@DisplayName("Leaves a planned segment absent when execution reaches no sorter")
	void shouldReturnNoSegmentInvocationWhenSegmentWasNotReached() {
		final RankingCollector collector = new RankingCollector(
			List.of(), List.of(), List.of(collectorSegmentOccurrence(List.of())), ArrayUtils.EMPTY_INT_ARRAY
		);

		assertNull(collector.getSegmentInvocation(0));
		assertTrue(collector.getPlacements().isEmpty());
	}

	@Test
	@DisplayName("Rejects a sorter that decreases the skipped count")
	void shouldRejectRegressingSorterCounters() {
		final SortingContext before = new SortingContext(null, EmptyBitmap.INSTANCE, 2, 4, 0, 2);
		final SortingContext after = new SortingContext(null, EmptyBitmap.INSTANCE, 2, 4, 0, 1);

		assertEquals("Sorter 3 decreased the execution position or skipped count.",
			assertThrows(GenericEvitaInternalError.class,
				() -> SorterInvocation.between(3, before, after)).getMessage());
	}

	@Test
	@DisplayName("Rejects a placement from a top-level segment without an ordinal")
	void shouldRejectInvokedSegmentWithoutOrdinal() {
		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of());
		final SorterOrigin origin = new SorterOrigin(occurrence.sorter(), occurrence.segment(), null, null);
		final RankingCollector collector = new RankingCollector(
			List.of(), List.of(origin), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		collector.setRankingPageLength(1);
		collector.record(new SorterInvocation(0, 0, 0, 1, 0));

		assertEquals("Invoked segment sorter at position 0 has no planned segment ordinal.",
			assertThrows(GenericEvitaInternalError.class, collector::getPlacements).getMessage());
	}

	@Test
	@DisplayName("Rejects an indexed attribute sorter with no corresponding schema attribute")
	void shouldRejectMissingIndexedSorterAttribute() {
		final Sorter sorter = new PreSortedRecordsSorter(MergeMode.APPEND_ALL, null, ASC,
			() -> new SortedRecordsProvider[0]);
		final SorterOrigin origin = new SorterOrigin(sorter, attributeNatural("name"), null, null);

		assertEquals("Indexed sorter for attribute name has no attribute in entity schema Article.",
			assertThrows(GenericEvitaInternalError.class,
				() -> origin.findAttributeValues(new int[]{1}, EntitySchema._internalBuild("Article"))).getMessage());
	}

	@Test
	@DisplayName("Rejects an untracked non-default top-level sorter")
	void shouldRejectUntrackedRootSorter() {
		final OrderingOccurrenceRegistry registry = new OrderingOccurrenceRegistry(
			OrderingOccurrences.enumerateOrderings(null, 0)
		);
		final Deque<Sorter> root = new ArrayDeque<>();
		registry.trackSorterDeque(root);
		root.add(ReversedPrimaryKeySorter.INSTANCE);

		assertEquals("Top-level sorter at position 0 has no recorded origin.",
			assertThrows(GenericEvitaInternalError.class,
				() -> registry.freeze(EmptyFormula.INSTANCE, TextMatchesOccurrences.EMPTY, root)).getMessage());
	}

	/** The reader rejects missing page coverage, gaps, and invalid sorter positions. */
	@Test
	@DisplayName("Rejects incomplete coverage, gaps and positions outside the planned list")
	void shouldThrowExceptionWhenPlacementsDoNotCoverThePage() {
		final SorterOrigin defaultOrder = new SorterOrigin(NoSorter.INSTANCE, null, null, null);
		final RankingCollector incomplete = new RankingCollector(
			List.of(), List.of(defaultOrder), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		incomplete.setRankingPageLength(2);
		incomplete.record(new SorterInvocation(0, 0, 0, 1, 0));
		assertThrows(GenericEvitaInternalError.class, incomplete::getPlacements);

		final RankingCollector gap = new RankingCollector(
			List.of(), List.of(defaultOrder), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		gap.setRankingPageLength(2);
		gap.record(new SorterInvocation(0, 1, 0, 1, 0));
		assertThrows(GenericEvitaInternalError.class, gap::getPlacements);

		final RankingCollector outside = new RankingCollector(
			List.of(), List.of(defaultOrder), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		outside.setRankingPageLength(1);
		outside.record(new SorterInvocation(1, 0, 0, 1, 0));
		assertThrows(GenericEvitaInternalError.class, outside::getPlacements);

		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of(defaultOrder));
		final SorterOrigin segmentOrigin = new SorterOrigin(occurrence.sorter(), null, null, null);
		final RankingCollector tooShort = new RankingCollector(
			List.of(), List.of(segmentOrigin), List.of(occurrence), ArrayUtils.EMPTY_INT_ARRAY
		);
		tooShort.setRankingPageLength(2);
		tooShort.record(new SorterInvocation(0, 0, 0, 2, 0));
		tooShort.record(new SegmentInvocation(0, 0, 0, 2, 0, true, List.of(new SorterInvocation(0, 0, 0, 1, 0))));
		assertThrows(GenericEvitaInternalError.class, tooShort::getPlacements);
	}

	/**
	 * With an offset of four, the descending sorter skips all its three keys, the ascending one skips one more and
	 * fills two page slots, an idle sorter places nothing, and the fallback reserved after the list fills the rest.
	 */
	@Test
	@DisplayName("Continues global and sorter positions of top-level sorters across keys skipped before the page")
	void shouldContinuePositionsWhenTopLevelSortersSkipKeys() {
		final SorterOrigin descending = new SorterOrigin(
			ReversedPrimaryKeySorter.INSTANCE, entityPrimaryKeyNatural(DESC), null, null
		);
		final SorterOrigin ascending = new SorterOrigin(NoSorter.INSTANCE, entityPrimaryKeyNatural(ASC), null, null);
		final SorterOrigin idle = new SorterOrigin(
			ReversedPrimaryKeySorter.INSTANCE, attributeNatural("code"), null, null
		);
		final SorterOrigin fallback = new SorterOrigin(NoSorter.INSTANCE, null, null, null);
		final RankingCollector collector = new RankingCollector(
			List.of(), List.of(descending, ascending, idle, fallback), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		collector.setRankingPageLength(4);

		collector.record(new SorterInvocation(0, 0, 0, 0, 3));
		collector.record(new SorterInvocation(1, 0, 3, 2, 1));
		collector.record(new SorterInvocation(2, 2, 4, 0, 0));
		collector.record(new SorterInvocation(collector.getFallbackSorterIndex(), 2, 4, 2, 0));

		assertEquals(3, collector.getFallbackSorterIndex());
		assertEquals(List.of(
			new PagePlacement(0, 2, null, ascending, 5, 2, null),
			new PagePlacement(2, 4, null, fallback, 7, 1, null)
		), collector.getPlacements());
	}

	/** A numbered segment's own counters must match the top-level range that ran it. */
	@Test
	@DisplayName("Rejects a top-level segment range the segment did not record or recorded with another length")
	void shouldThrowExceptionWhenSegmentDoesNotAccountForItsTopLevelRange() {
		final SorterOrigin defaultOrder = new SorterOrigin(NoSorter.INSTANCE, null, null, null);
		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of(defaultOrder));
		final SorterOrigin segmentOrigin = new SorterOrigin(occurrence.sorter(), null, null, null);
		final RankingCollector unrecorded = new RankingCollector(
			List.of(), List.of(segmentOrigin), List.of(occurrence), ArrayUtils.EMPTY_INT_ARRAY
		);
		unrecorded.setRankingPageLength(1);
		unrecorded.record(new SorterInvocation(0, 0, 0, 1, 0));
		final RankingCollector shorter = new RankingCollector(
			List.of(), List.of(segmentOrigin), List.of(occurrence), ArrayUtils.EMPTY_INT_ARRAY
		);
		shorter.setRankingPageLength(2);
		shorter.record(new SorterInvocation(0, 0, 0, 2, 0));
		shorter.record(new SegmentInvocation(0, 0, 0, 1, 0, true, List.of(new SorterInvocation(0, 0, 0, 1, 0))));

		final GenericEvitaInternalError missing = assertThrows(
			GenericEvitaInternalError.class, unrecorded::getPlacements
		);
		final GenericEvitaInternalError mismatch = assertThrows(
			GenericEvitaInternalError.class, shorter::getPlacements
		);

		assertTrue(missing.getMessage().contains("must account for its top-level range"), missing.getMessage());
		assertTrue(mismatch.getMessage().contains("must account for its top-level range"), mismatch.getMessage());
	}

	/** Each range must start where the previous one ended and stay within its enclosing range. */
	@Test
	@DisplayName("Rejects a top-level range past the page end and an embedded range overlapping its predecessor")
	void shouldThrowExceptionWhenSorterRangesOverlapOrOvershoot() {
		final SorterOrigin defaultOrder = new SorterOrigin(NoSorter.INSTANCE, null, null, null);
		final RankingCollector overshoot = new RankingCollector(
			List.of(), List.of(defaultOrder), List.of(), ArrayUtils.EMPTY_INT_ARRAY
		);
		overshoot.setRankingPageLength(1);
		overshoot.record(new SorterInvocation(0, 0, 0, 2, 0));
		final SegmentOccurrence occurrence = collectorSegmentOccurrence(List.of(
			new SorterOrigin(ReversedPrimaryKeySorter.INSTANCE, entityPrimaryKeyNatural(DESC), null, null),
			new SorterOrigin(NoSorter.INSTANCE, entityPrimaryKeyNatural(ASC), null, null)
		));
		final RankingCollector overlap = new RankingCollector(
			List.of(), List.of(new SorterOrigin(occurrence.sorter(), null, null, null)), List.of(occurrence),
			ArrayUtils.EMPTY_INT_ARRAY
		);
		overlap.setRankingPageLength(2);
		overlap.record(new SorterInvocation(0, 0, 0, 2, 0));
		overlap.record(new SegmentInvocation(0, 0, 0, 2, 0, true, List.of(
			new SorterInvocation(0, 0, 0, 1, 0),
			new SorterInvocation(1, 0, 0, 1, 0)
		)));

		final GenericEvitaInternalError pageEnd = assertThrows(
			GenericEvitaInternalError.class, overshoot::getPlacements
		);
		final GenericEvitaInternalError embedded = assertThrows(
			GenericEvitaInternalError.class, overlap::getPlacements
		);

		assertTrue(pageEnd.getMessage().contains("must tile the page"), pageEnd.getMessage());
		assertTrue(embedded.getMessage().contains("must tile their segment"), embedded.getMessage());
	}

	/** Scoring slot the collector counts but never asks for a score. */
	private static final class UnusedScoreSource implements FulltextScoreAccessor {
		/** The only instance; it carries no state. */
		private static final UnusedScoreSource INSTANCE = new UnusedScoreSource();

		/** Answers like a real source so the slot counts as one. */
		@Override
		public boolean providesFulltextScores() {
			return true;
		}

		/** Fails, because the collector must never score. */
		@Nonnull
		@Override
		public Result getFulltextScores(@Nonnull int[] candidates, @Nonnull Map<Place, Float> weights) {
			throw new AssertionError("The ranking collector never asks a slot for scores");
		}
	}
}
