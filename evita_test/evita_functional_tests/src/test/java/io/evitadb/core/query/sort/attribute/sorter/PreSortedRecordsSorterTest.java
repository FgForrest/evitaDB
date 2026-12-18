/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.core.query.sort.attribute.sorter;

import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.SharedBufferPool;
import io.evitadb.core.query.sort.NestedContextSorter;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedComparableForwardSeeker;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedRecordsProvider;
import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter.MergeMode;
import io.evitadb.core.query.sort.utils.MockSortedRecordsSupplier;
import io.evitadb.core.query.sort.utils.SortUtilsTest;
import io.evitadb.index.attribute.SortedRecordsSupplier;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.utils.Assert;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;

/**
 * This test verifies {@link PreSortedRecordsSorter} behaviour.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Tag(ENGINE)
@Tag(ORDER)
class PreSortedRecordsSorterTest {
	private PreSortedRecordsSorterWithContext bitmapSorter;

	private static int findPosition(int[] sortedRecordIds, int recId) {
		for (int i = 0; i < sortedRecordIds.length; i++) {
			int sortedRecordId = sortedRecordIds[i];
			if (sortedRecordId == recId) {
				return i;
			}
		}
		return -1;
	}

	private static int[] pickRandomResults(int[] sortedRecordIds, int count) {
		final Random random = new Random();
		final int[] recs = new int[count];
		final Set<Integer> picked = new HashSet<>(count);
		int peak = 0;
		do {
			final int randomRecordId = sortedRecordIds[random.nextInt(sortedRecordIds.length)];
			if (picked.add(randomRecordId)) {
				recs[peak++] = randomRecordId;
			}
		} while (peak < count);
		Arrays.sort(recs);
		return recs;
	}

	private static int[] generateRandomSortedRecords(int recCount) {
		final Random random = new Random();
		final Set<Integer> randomRecordIds = new TreeSet<>();
		final int[] sortedRecordIds = new int[recCount];
		int peak = 0;
		do {
			final int rndRecId = random.nextInt(recCount * 2);
			if (randomRecordIds.add(rndRecId)) {
				sortedRecordIds[peak++] = rndRecId;
			}
		} while (peak < recCount);
		return sortedRecordIds;
	}

	@Nonnull
	private static BaseBitmap makeBitmap(int... recordIds) {
		return new BaseBitmap(recordIds);
	}

	/**
	 * Creates a provider holding records with explicit values, laid out as a real sort index lays them out: in the
	 * order of the values in the ordering direction, and records with equal values by their primary key in the same
	 * direction. Unlike {@link MockSortedRecordsSupplier}, which reports each record's position as its value, it can
	 * express equal values.
	 *
	 * @param id             identity of the provider
	 * @param direction      the ordering direction
	 * @param recordValues   pairs of record primary key and value
	 * @return the provider
	 */
	@Nonnull
	private static SortedRecordsSupplier createValueProvider(
		long id,
		@Nonnull OrderDirection direction,
		@Nonnull int... recordValues
	) {
		final List<int[]> pairs = new ArrayList<>(recordValues.length / 2);
		for (int i = 0; i < recordValues.length; i += 2) {
			pairs.add(new int[]{recordValues[i], recordValues[i + 1]});
		}
		final Comparator<int[]> ascending = Comparator.<int[]>comparingInt(it -> it[1]).thenComparingInt(it -> it[0]);
		pairs.sort(direction == OrderDirection.ASC ? ascending : ascending.reversed());
		final int[] sortedRecords = pairs.stream().mapToInt(it -> it[0]).toArray();
		final Integer[] values = pairs.stream().map(it -> it[1]).toArray(Integer[]::new);
		final int[] recordsAscending = Arrays.stream(sortedRecords).sorted().toArray();
		final int[] positions = new int[recordsAscending.length];
		for (int i = 0; i < recordsAscending.length; i++) {
			for (int j = 0; j < sortedRecords.length; j++) {
				if (sortedRecords[j] == recordsAscending[i]) {
					positions[i] = j;
				}
			}
		}
		return new SortedRecordsSupplier(
			id, sortedRecords, positions, makeBitmap(recordsAscending), position -> values[position]
		);
	}

	/**
	 * Sorts all passed records by merging the providers with {@link MergeMode#APPEND_FIRST} in the direction.
	 */
	@Nonnull
	private int[] mergeProviders(
		@Nonnull OrderDirection direction,
		@Nonnull int[] recordIds,
		@Nonnull SortedRecordsProvider... providers
	) {
		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_FIRST,
			direction == OrderDirection.ASC ? Comparator.<Integer>naturalOrder() : Comparator.<Integer>reverseOrder(),
			direction,
			() -> providers
		);
		final QueryExecutionContext executionContext = this.bitmapSorter.context().createExecutionContext();
		return SortUtilsTest.asResult(
			theArray -> sorter.sortAndSlice(
				new SortingContext(executionContext, makeBitmap(recordIds), 0, recordIds.length, 0, 0),
				theArray,
				null
			)
		);
	}

	private static void assertPageIsConsistent(int[] sortedRecordIds, PreSortedRecordsSorter sorter, QueryExecutionContext queryContext, int[] recIds, int startIndex, int endIndex) {
		final int[] sortedSlice = SortUtilsTest.asResult(
			theArray -> sorter.sortAndSlice(
				new SortingContext(
					queryContext, makeBitmap(recIds), startIndex, endIndex, 0, 0
				),
				theArray,
				null
			)
		);
		assertEquals(endIndex - startIndex, sortedSlice.length);
		int lastPosition = -1;
		for (int recId : sortedSlice) {
			assertTrue(Arrays.binarySearch(recIds, recId) >= 0, "Record must be part of filter result!");
			int positionInSortedSet = findPosition(sortedRecordIds, recId);
			assertTrue(positionInSortedSet >= lastPosition, "Order must be monotonic!");
		}
	}

	@BeforeEach
	void setUp() {
		final QueryPlanningContext planningContext = Mockito.mock(QueryPlanningContext.class);
		final QueryExecutionContext executionContext = Mockito.mock(QueryExecutionContext.class);
		when(planningContext.createExecutionContext()).thenReturn(executionContext);
		// the sorter reads the planning context for the debug sort override / telemetry; the unstubbed mock returns
		// false for isDebugModeEnabled and null for getCurrentStep -> cost-based selection with telemetry off
		when(executionContext.getQueryContext()).thenReturn(planningContext);
		when(executionContext.getPrefetchedEntities()).thenReturn(null);
		Mockito.doAnswer(invocation -> SharedBufferPool.INSTANCE.obtain()).when(executionContext).borrowBuffer();
		Mockito.doNothing().when(executionContext).returnBuffer(any());
		this.bitmapSorter = new PreSortedRecordsSorterWithContext(
			new PreSortedRecordsSorter(
				MergeMode.APPEND_FIRST,
				Comparator.naturalOrder(),
				OrderDirection.ASC,
				() -> new SortedRecordsProvider[]{new MockSortedRecordsSupplier(7, 2, 4, 1, 3, 8, 5, 9, 6)}
			),
			planningContext
		);
	}

	@Test
	void shouldReturnFullResultInExpectedOrderOnSmallData() {
		final QueryExecutionContext executionContext = this.bitmapSorter.context().createExecutionContext();
		assertArrayEquals(
			new int[]{2, 4, 1, 3},
			SortUtilsTest.asResult(
				theArray -> this.bitmapSorter.sorter().sortAndSlice(
					new SortingContext(
						executionContext,
						makeBitmap(1, 2, 3, 4),
						0, 100,
						0, 0
					),
					theArray,
					null
				)
			)
		);
		assertArrayEquals(
			new int[]{1, 3},
			SortUtilsTest.asResult(
				theArray -> this.bitmapSorter.sorter().sortAndSlice(
					new SortingContext(
						executionContext,
						makeBitmap(1, 2, 3, 4, 5, 6, 7, 8, 9), 3, 5,
						0, 0
					),
					theArray,
					null
				)
			)
		);
		assertArrayEquals(
			new int[]{7, 8, 9},
			SortUtilsTest.asResult(
				theArray -> this.bitmapSorter.sorter().sortAndSlice(
					new SortingContext(
						executionContext,
						makeBitmap(7, 8, 9),
						0, 3, 0, 0
					),
					theArray,
					null
				)
			)
		);
	}

	@Test
	void shouldReturnSortedResultEvenForMissingData() {
		final int[] actual = new NestedContextSorter(
			this.bitmapSorter.context().createExecutionContext(),
			() -> "whatever",
			List.of(this.bitmapSorter.sorter())
		).sortAndSlice(makeBitmap(0, 1, 2, 3, 4, 12, 13));
		assertArrayEquals(
			new int[]{2, 4, 1, 3, 0, 12, 13},
			actual
		);
	}

	@Test
	void shouldReturnSortedResultEvenForMissingDataWithAdditionalSorter() {
		final int[] actual = new NestedContextSorter(
			this.bitmapSorter.context().createExecutionContext(),
			() -> "whatever",
			List.of(
				this.bitmapSorter.sorter(),
				new PreSortedRecordsSorter(
					MergeMode.APPEND_FIRST,
					Comparator.naturalOrder(),
					OrderDirection.ASC,
					() -> new SortedRecordsProvider[]{new MockSortedRecordsSupplier(13, 0, 12)}
				)
			)
		).sortAndSlice(makeBitmap(0, 1, 2, 3, 4, 12, 13));

		assertArrayEquals(
			new int[]{2, 4, 1, 3, 13, 0, 12},
			actual
		);
	}

	@Test
	void shouldReturnFullResultInExpectedOrderOnLargeData() {
		final int[] sortedRecordIds = generateRandomSortedRecords(2500);
		final MockSortedRecordsSupplier sortedRecordsSupplier = new MockSortedRecordsSupplier(sortedRecordIds);

		assertArrayEquals(
			sortedRecordIds,
			sortedRecordsSupplier.getSortedRecordIds()
		);

		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_FIRST,
			Comparator.naturalOrder(),
			OrderDirection.ASC,
			() -> new SortedRecordsProvider[]{sortedRecordsSupplier}
		);
		final QueryExecutionContext queryContext = Mockito.mock(QueryExecutionContext.class);
		// the sorter reads the planning context for the debug sort override / telemetry; the unstubbed mock returns
		// false for isDebugModeEnabled and null for getCurrentStep -> cost-based selection with telemetry off
		when(queryContext.getQueryContext()).thenReturn(Mockito.mock(QueryPlanningContext.class));
		when(queryContext.getPrefetchedEntities()).thenReturn(null);
		Mockito.doAnswer(invocation -> SharedBufferPool.INSTANCE.obtain()).when(queryContext).borrowBuffer();
		Mockito.doNothing().when(queryContext).returnBuffer(any());

		for (int i = 0; i < 5; i++) {
			int[] recIds = pickRandomResults(sortedRecordIds, 500);
			assertPageIsConsistent(sortedRecordIds, sorter, queryContext, recIds, 0, 50);
			assertPageIsConsistent(sortedRecordIds, sorter, queryContext, recIds, 75, 125);
			assertPageIsConsistent(sortedRecordIds, sorter, queryContext, recIds, 100, 500);
		}
	}

	@Test
	void shouldBreakTiesAcrossProvidersByPrimaryKeyInOrderingDirection() {
		// value 10 is held by records 1 (first provider) and 2 (second provider), value 20 by record 4 (first) and
		// records 3 and 6 (second), so the ties span both providers and one provider at the same time
		final int[] records = {1, 2, 3, 4, 5, 6};
		for (OrderDirection direction : OrderDirection.values()) {
			final int[] actual = mergeProviders(
				direction, records,
				createValueProvider(1, direction, 1, 10, 4, 20, 5, 30),
				createValueProvider(2, direction, 2, 10, 3, 20, 6, 20)
			);
			final int[] expected = direction == OrderDirection.ASC ?
				new int[]{1, 2, 3, 4, 6, 5} : new int[]{5, 6, 4, 3, 2, 1};
			assertArrayEquals(
				expected, actual,
				() -> direction + ": expected " + Arrays.toString(expected) + " but was " + Arrays.toString(actual)
			);
		}
	}

	@Test
	void shouldCompareRecordOnValueOfFirstProviderHoldingIt() {
		// record 1 is claimed by the first provider with value 30, so its value 5 in the second one never counts
		assertArrayEquals(
			new int[]{2, 1},
			mergeProviders(
				OrderDirection.ASC, new int[]{1, 2},
				createValueProvider(1, OrderDirection.ASC, 1, 30),
				createValueProvider(2, OrderDirection.ASC, 1, 5, 2, 10)
			)
		);
	}

	/** The first provider's key wins when multiple providers hold a record. */
	@Test
	@DisplayName("Reads the compared key from the first provider that held each placed record")
	void shouldReturnValueOfFirstProviderHoldingEachKeyWhenSorterRan() {
		final SortedRecordsProvider[] providers = {
			createValueProvider(1, OrderDirection.ASC, 1, 30),
			createValueProvider(2, OrderDirection.ASC, 1, 5, 2, 10)
		};
		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_FIRST, Comparator.<Integer>naturalOrder(), OrderDirection.ASC, () -> providers
		);
		assertArrayEquals(new int[]{2, 1}, sortForValueLookup(sorter, 1, 2));
		assertArrayEquals(new Serializable[]{10, 30}, sorter.findSortValues(new int[]{2, 1}));
	}

	/** Explanation may only use providers already resolved during sorting. */
	@Test
	@DisplayName("Leaves the provider supplier untouched when the sorter has not resolved it")
	void shouldReturnNoValuesWhenSorterNeverResolvedItsProviders() {
		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_FIRST, Comparator.<Integer>naturalOrder(), OrderDirection.ASC,
			() -> { throw new AssertionError("Explanation resolved a provider supplier"); }
		);
		assertArrayEquals(new Serializable[2], sorter.findSortValues(new int[]{1, 2}));
	}

	/** The result stays aligned even when a requested key is absent. */
	@Test
	@DisplayName("Returns a null entry for a key absent from all resolved providers")
	void shouldReturnNoValueWhenNoProviderHoldsTheKey() {
		final SortedRecordsProvider provider = createValueProvider(1, OrderDirection.ASC, 1, 10);
		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_FIRST, Comparator.<Integer>naturalOrder(), OrderDirection.ASC,
			() -> new SortedRecordsProvider[]{provider}
		);
		assertArrayEquals(new int[]{1}, sortForValueLookup(sorter, 1));
		assertArrayEquals(new Serializable[]{null, 10}, sorter.findSortValues(new int[]{2, 1}));
		assertArrayEquals(new Serializable[0], sorter.findSortValues(new int[0]));
	}

	/** Appending chains uses positions exclusively and does not support seeking values. */
	@Test
	@DisplayName("Leaves a chain provider's unsupported value seeker untouched")
	void shouldReturnNoValuesWhenProvidersAreAppendedWithoutComparator() {
		final SortedRecordsProvider provider = new SortedRecordsSupplier(
			1, new int[]{1}, new int[]{0}, makeBitmap(1),
			position -> { throw new UnsupportedOperationException("Chain records have no comparable keys"); }
		);
		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_ALL, null, OrderDirection.ASC, () -> new SortedRecordsProvider[]{provider}
		);
		assertArrayEquals(new int[]{1}, sortForValueLookup(sorter, 1));
		assertArrayEquals(new Serializable[1], sorter.findSortValues(new int[]{1}));
	}

	/** Each participating seeker starts fresh, moves forward in its own order, and is reset again. */
	@Test
	@DisplayName("Reads out-of-order page keys by ascending provider position in both sort directions")
	void shouldReadEachProviderInAscendingPositionsWhenKeysArriveOutOfOrder() {
		for (final OrderDirection direction : OrderDirection.values()) {
			final SortedRecordsProvider[] providers = {
				createValueProvider(1, direction, 1, 10, 3, 30),
				createValueProvider(2, direction, 2, 20, 4, 40)
			};
			final MonotonicValueSeeker[] seekers = new MonotonicValueSeeker[providers.length];
			for (int i = 0; i < providers.length; i++) {
				final SortedRecordsProvider provider = providers[i];
				final MonotonicValueSeeker seeker =
					new MonotonicValueSeeker(provider.getSortedComparableForwardSeeker());
				seekers[i] = seeker;
				providers[i] = new SortedRecordsSupplier(
					i + 1, provider.getSortedRecordIds(), provider.getRecordPositions(),
					provider.getAllRecords(), seeker
				);
			}
			final boolean ascending = direction == OrderDirection.ASC;
			final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
				MergeMode.APPEND_FIRST,
				ascending ? Comparator.<Integer>naturalOrder() : Comparator.<Integer>reverseOrder(),
				direction, () -> providers
			);
			assertArrayEquals(
				ascending ? new int[]{1, 2, 3, 4} : new int[]{4, 3, 2, 1},
				sortForValueLookup(sorter, 1, 2, 3, 4)
			);
			for (final MonotonicValueSeeker seeker : seekers) {
				assertEquals(1, seeker.resetCount);
				assertEquals(1, seeker.lastPosition);
			}
			assertArrayEquals(
				ascending ? new Serializable[]{40, 30, 20, 10} : new Serializable[]{10, 20, 30, 40},
				sorter.findSortValues(ascending ? new int[]{4, 3, 2, 1} : new int[]{1, 2, 3, 4})
			);
			for (final MonotonicValueSeeker seeker : seekers) {
				assertEquals(3, seeker.resetCount);
				assertEquals(-1, seeker.lastPosition);
			}
		}
	}

	/** A failed read must not leave the seeker it shares with sorting advanced for the next sort of the plan. */
	@Test
	@DisplayName("Resets the shared seeker when reading a stored key fails")
	void shouldResetSeekerWhenReadingStoredKeyFails() {
		final SortedRecordsProvider provider = createValueProvider(1, OrderDirection.ASC, 1, 10, 2, 20);
		final SortedComparableForwardSeeker values = provider.getSortedComparableForwardSeeker();
		final IllegalStateException failure = new IllegalStateException("Stored key cannot be read");
		final MonotonicValueSeeker seeker = new MonotonicValueSeeker(position -> {
			if (position == 1) {
				throw failure;
			}
			return values.getValueToCompareOn(position);
		});
		final PreSortedRecordsSorter sorter = new PreSortedRecordsSorter(
			MergeMode.APPEND_FIRST, Comparator.<Integer>naturalOrder(), OrderDirection.ASC,
			() -> new SortedRecordsProvider[]{
				new SortedRecordsSupplier(
					1, provider.getSortedRecordIds(), provider.getRecordPositions(), provider.getAllRecords(), seeker
				)
			}
		);
		assertArrayEquals(new int[]{1, 2}, sortForValueLookup(sorter, 1, 2));
		final int resetsBeforeLookup = seeker.resetCount;

		assertSame(failure, assertThrows(IllegalStateException.class, () -> sorter.findSortValues(new int[]{2, 1})));

		assertEquals(resetsBeforeLookup + 2, seeker.resetCount);
		assertEquals(-1, seeker.lastPosition);
	}

	/**
	 * Runs a sorter against all supplied record keys before inspecting its resolved providers.
	 *
	 * @param sorter sorter under test
	 * @param recordIds input keys
	 * @return the keys placed in sorter order
	 */
	@Nonnull
	private int[] sortForValueLookup(@Nonnull PreSortedRecordsSorter sorter, @Nonnull int... recordIds) {
		try (final QueryExecutionContext context = this.bitmapSorter.context().createExecutionContext()) {
			return SortUtilsTest.asResult(
				array -> sorter.sortAndSlice(
					new SortingContext(context, makeBitmap(recordIds), 0, recordIds.length, 0, 0), array, null
				)
			);
		}
	}

	/** Wraps a provider's seeker with the forward-only cursor discipline of the sort index. */
	private static final class MonotonicValueSeeker implements SortedComparableForwardSeeker {
		private final SortedComparableForwardSeeker delegate;
		private int lastPosition = -1;
		private int resetCount;

		/**
		 * Tracks the seeker over the provider's directional order.
		 *
		 * @param delegate seeker of the real provider used by the test
		 */
		private MonotonicValueSeeker(@Nonnull SortedComparableForwardSeeker delegate) {
			this.delegate = delegate;
		}

		/** Resets the cursor and counts the reset so the test can verify both calls. */
		@Override
		public void reset() {
			this.delegate.reset();
			this.lastPosition = -1;
			this.resetCount++;
		}

		/**
		 * Reads a key after enforcing the provider's forward-only positions.
		 *
		 * @param position position in the provider's sort order
		 * @return the stored key for that position
		 */
		@Nonnull
		@Override
		public Serializable getValueToCompareOn(int position) {
			Assert.isPremiseValid(position >= this.lastPosition, "A forward seeker cannot move backwards");
			this.lastPosition = position;
			return this.delegate.getValueToCompareOn(position);
		}
	}

	private record PreSortedRecordsSorterWithContext(
		@Nonnull PreSortedRecordsSorter sorter,
		@Nonnull QueryPlanningContext context
	) {
	}

}
