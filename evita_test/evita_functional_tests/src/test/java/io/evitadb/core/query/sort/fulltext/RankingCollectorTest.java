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

import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
		final FulltextScoreAccessor[] accessors = new FulltextScoreAccessor[slots];
		for (int i = 0; i < slots; i++) {
			accessors[i] = UnusedScoreSource.INSTANCE;
		}
		return new OrderingOccurrence(
			id, new int[]{id}, null, null, Map.of(), null, accessors, new Object[slots], new int[slots][]
		);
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
		final RankingCollector collector = new RankingCollector(List.of(ordering(0, 0), ordering(1, 2)));

		assertEquals(OrderingStatus.NO_TEXT_SOURCE, collector.getStatus(0));
		assertEquals(OrderingStatus.NOT_REACHED, collector.getStatus(1));
		assertTrue(collector.getInvocations().isEmpty());
	}

	/** Recording changes only the invoked ordering's status. */
	@Test
	@DisplayName("Stores the outcome and the invocation of an ordering that ran")
	void shouldStoreStatusAndInvocationWhenOrderingIsRecorded() {
		final RankingCollector collector = new RankingCollector(List.of(ordering(0, 1), ordering(1, 1)));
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
		final RankingCollector collector = new RankingCollector(List.of(ordering(0, 1)));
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
		final RankingCollector collector = new RankingCollector(List.of(ordering(0, 0)));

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
		final RankingCollector collector = new RankingCollector(List.of(ordering(0, 1)));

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
		final RankingCollector collector = new RankingCollector(List.of(ordering(0, 1), ordering(1, 1)));
		collector.record(invocation(0, OrderingStatus.NO_WINDOW));

		final List<OrderingInvocation> first = collector.getInvocations();
		collector.record(invocation(1, OrderingStatus.NOTHING_IN_SCOPE));

		assertEquals(1, first.size());
		assertEquals(2, collector.getInvocations().size());
		assertThrows(UnsupportedOperationException.class, () -> first.add(invocation(1, OrderingStatus.RANKED)));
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
