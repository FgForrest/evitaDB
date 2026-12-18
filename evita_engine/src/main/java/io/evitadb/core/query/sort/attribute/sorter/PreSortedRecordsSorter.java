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

package io.evitadb.core.query.sort.attribute.sorter;

import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedComparableForwardSeeker;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedRecordsProvider;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.attribute.MergedSortedRecordsSupplierContract;
import io.evitadb.utils.NumberUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import static io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedRecordsProvider.POSITION_NOT_FOUND;

/**
 * This sorter sorts {@link Formula#compute()} result according to {@link SortedRecordsProvider} that contains information
 * about record ids in already sorted fashion. This sorter executes following operation:
 *
 * - creates mask of positions in presorted array that refer to the {@link Formula#compute()} result
 * - copies slice of record ids in the presorted array that conform to the mask (in the order of presorted array)
 * the slice respects requested start and end index
 * - if the result is complete it is returned, if there is space left and there were record ids that were not found
 * in presorted array append these to the tail of the result until end index is reached or the set is exhausted
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PreSortedRecordsSorter implements Sorter {
	/**
	 * Contains the mode for combining multiple {@link SortedRecordsProvider} together.
	 */
	private final MergeMode mergeMode;
	/**
	 * This instance will be used by this sorter to access pre sorted arrays of entities.
	 */
	private final Supplier<SortedRecordsProvider[]> sortedRecordsSupplier;
	/**
	 * The {@link Comparator} instance used for sorting records when {@link MergeMode#APPEND_FIRST} is used and multiple
	 * {@link SortedRecordsProvider} are provided and needs to be merged together. With {@link MergeMode#APPEND_ALL} it
	 * merges the providers of one traversal block; `null` there appends them one after another (a chain).
	 */
	@SuppressWarnings("rawtypes") private final Comparator comparator;
	/**
	 * Direction of the ordering, applied to the primary keys of records whose values compare equal when multiple
	 * {@link SortedRecordsProvider} are merged with {@link MergeMode#APPEND_FIRST}.
	 */
	private final OrderDirection primaryKeyOrder;
	/**
	 * Field contains memoized value of {@link #getSortedRecordsProviders()} method.
	 */
	private SortedRecordsProvider[] memoizedSortedRecordsProviders;
	/**
	 * Contains memoized value of {@link #getSortedRecordsProviders()} method.
	 */
	private MergedSortedRecordsSupplierContract memoizedResult;

	/**
	 * Creates the sorter.
	 *
	 * @param mergeMode             the mode of combining multiple providers
	 * @param comparator            comparator of the provider values in the ordering direction, required for
	 *                              {@link MergeMode#APPEND_FIRST}
	 * @param primaryKeyOrder       direction of the ordering, applied to the primary keys of records with equal values
	 * @param sortedRecordsSupplier supplier of the providers in the order in which they claim records
	 */
	public PreSortedRecordsSorter(
		@Nonnull MergeMode mergeMode,
		@SuppressWarnings("rawtypes") @Nullable Comparator comparator,
		@Nonnull OrderDirection primaryKeyOrder,
		@Nonnull Supplier<SortedRecordsProvider[]> sortedRecordsSupplier
	) {
		this.mergeMode = mergeMode;
		this.comparator = comparator;
		this.primaryKeyOrder = primaryKeyOrder;
		this.sortedRecordsSupplier = sortedRecordsSupplier;
	}

	/**
	 * Applies the indexed order when the sorting stage needs index records.
	 *
	 * @param sortingContext candidate keys and page window
	 * @param result destination for sorted keys
	 * @param skippedRecordsConsumer optional consumer of the keys skipped before the window
	 * @return the sorting state after this stage
	 */
	@Nonnull
	@Override
	public SortingContext sortAndSlice(
		@Nonnull SortingContext sortingContext,
		@Nonnull int[] result,
		@Nullable IntConsumer skippedRecordsConsumer
	) {
		if (!sortingContext.queryContext().hasPrefetchedEntitiesForSorting()) {
			return getMemoizedResult()
				.sortAndSlice(sortingContext, result, skippedRecordsConsumer);
		} else {
			return sortingContext;
		}
	}

	/**
	 * Reads the stored comparison keys for ranking explanation. The first resolved provider in array order that
	 * holds a record supplies its key, following the claim rule of a merge over the whole provider array. A sort
	 * inside a reference traversal block reads only that block's slice of the providers, which this method does not
	 * follow; `SorterOrigin#findAttributeValues` never reaches such placements. Each provider's forward seeker is
	 * shared with sorting, so this method must run outside sorting and leaves each seeker it reads reset.
	 *
	 * @param placedKeys page keys placed by this sorter in the last execution, excluding keys skipped before the page
	 * @return stored keys aligned with `placedKeys`, with null entries for unresolved providers, chain orders or keys
	 * absent from all providers
	 */
	@Nonnull
	public Serializable[] findSortValues(@Nonnull int[] placedKeys) {
		final Serializable[] values = new Serializable[placedKeys.length];
		final SortedRecordsProvider[] providers = this.memoizedSortedRecordsProviders;
		if (providers == null || this.comparator == null || placedKeys.length == 0) {
			return values;
		}

		final long[] positions = new long[placedKeys.length];
		for (final SortedRecordsProvider provider : providers) {
			int count = 0;
			for (int i = 0; i < placedKeys.length; i++) {
				if (values[i] == null) {
					final int position = provider.positionOf(placedKeys[i]);
					if (position != POSITION_NOT_FOUND) {
						// Sort by provider position while keeping the destination in the page slice.
						positions[count++] = NumberUtils.pack(position, i);
					}
				}
			}
			if (count > 0) {
				Arrays.sort(positions, 0, count);
				final SortedComparableForwardSeeker seeker = provider.getSortedComparableForwardSeeker();
				seeker.reset();
				try {
					for (int i = 0; i < count; i++) {
						final long packed = positions[i];
						values[NumberUtils.unpackLow(packed)] =
							seeker.getValueToCompareOn(NumberUtils.unpackHigh(packed));
					}
				} finally {
					seeker.reset();
				}
			}
		}
		return values;
	}

	/**
	 * Retrieves the memoized result of the merged sorted records supplier. If the result is not memoized yet,
	 * it initializes the memoized result based on the specified merge mode. When {@code MergeMode.APPEND_ALL}
	 * is used, it creates a {@link MergedSortedRecordsSupplierSorter}, which merges the providers of one traversal
	 * block by the comparator when there is one and appends them otherwise. Otherwise, it initializes a
	 * {@link MergedComparableSortedRecordsSupplierSorter} with the provided comparator, the ordering direction that
	 * breaks ties by primary key, and the sorted records providers.
	 *
	 * @return a {@link MergedSortedRecordsSupplierContract} representing the memoized merged sorted records supplier.
	 */
	@Nonnull
	private MergedSortedRecordsSupplierContract getMemoizedResult() {
		if (this.memoizedResult == null) {
			this.memoizedResult = this.mergeMode == MergeMode.APPEND_ALL ?
				new MergedSortedRecordsSupplierSorter(
					getSortedRecordsProviders(),
					this.comparator,
					this.primaryKeyOrder
				) :
				new MergedComparableSortedRecordsSupplierSorter(
					Objects.requireNonNull(this.comparator),
					this.primaryKeyOrder,
					getSortedRecordsProviders()
				);
		}
		return this.memoizedResult;
	}

	/**
	 * Retrieves an array of sorted records providers. The result is memoized to ensure the sorted records
	 * are only loaded once and reused on subsequent invocations.
	 *
	 * @return an array of {@link SortedRecordsProvider} containing the sorted records providers.
	 */
	@Nonnull
	private SortedRecordsProvider[] getSortedRecordsProviders() {
		if (this.memoizedSortedRecordsProviders == null) {
			this.memoizedSortedRecordsProviders = this.sortedRecordsSupplier.get();
		}
		return this.memoizedSortedRecordsProviders;
	}

	/**
	 * Enum representing the modes of merging sorted records in the {@code PreSortedRecordsSorter}.
	 * This enum defines the strategies for combining multiple sorted records from different providers
	 * with behavior determined by the mode selected.
	 */
	public enum MergeMode {

		/**
		 * This mode will append all sorted records from first {@link SortedRecordsProvider}, then second, etc. until all
		 * sorted records are consumed. Duplicate record records are eliminated from the result. Within one traversal
		 * block, the providers of comparable values are merged by value instead (see
		 * {@link MergedSortedRecordsSupplierSorter}).
		 */
		APPEND_ALL,
		/**
		 * This mode will append sorted record one by one from each {@link SortedRecordsProvider} selecting next one
		 * using provided {@link Comparator} instance applied on first element from each provider.
		 * Duplicate record records are eliminated from the result.
		 */
		APPEND_FIRST

	}

}
