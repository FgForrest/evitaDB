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

package io.evitadb.core.query.sort.primaryKey.sorter;

import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.Sorter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.function.IntConsumer;

/**
 * Ranks the remaining records by their ascending primary keys at a declared position in the ordering.
 * The bitmap already holds them in that order, so this sorter uses the default sorter's slicing logic.
 */
public final class AscendingPrimaryKeySorter implements Sorter {

	/** The stateless sorter shared across queries. */
	public static final AscendingPrimaryKeySorter INSTANCE = new AscendingPrimaryKeySorter();

	/** Use the shared sorter. */
	private AscendingPrimaryKeySorter() {
	}

	/**
	 * Slices the remaining keys in ascending order, ranking all keys it receives.
	 *
	 * @param sortingContext remaining records and the requested slice
	 * @param result destination for the selected keys
	 * @param skippedRecordsConsumer optional consumer of keys before the slice
	 * @return the sorting context after the explicit key order
	 */
	@Nonnull
	@Override
	public SortingContext sortAndSlice(
		@Nonnull SortingContext sortingContext,
		@Nonnull int[] result,
		@Nullable IntConsumer skippedRecordsConsumer
	) {
		return NoSorter.INSTANCE.sortAndSlice(sortingContext, result, skippedRecordsConsumer);
	}
}
