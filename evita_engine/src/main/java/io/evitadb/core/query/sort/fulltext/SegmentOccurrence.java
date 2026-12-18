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
import io.evitadb.core.query.sort.Sorter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;

/**
 * A numbered segment in one plan candidate.
 *
 * @param ordinal zero-based segment number in document order
 * @param positions child indexes from the normalized ordering root, defensively copied
 * @param segment original segment constraint
 * @param sorter segment sorter in the plan
 * @param sorters shared read-only list of origins aligned with the embedded sorters
 */
public record SegmentOccurrence(
	int ordinal, @Nonnull int[] positions, @Nonnull Segment segment, @Nonnull Sorter sorter,
	@Nonnull List<SorterOrigin> sorters
) {
	/**
	 * Detaches the path and retains the shared read-only sorter origins.
	 *
	 * @param ordinal zero-based segment number in document order
	 * @param positions child indexes from the ordering root
	 * @param segment original segment constraint
	 * @param sorter segment sorter in the plan
	 * @param sorters shared read-only list of embedded sorter origins
	 */
	public SegmentOccurrence {
		positions = positions.clone();
	}

	/**
	 * Returns the path of this segment in the query.
	 *
	 * @return defensive copy of the child indexes
	 */
	@Nonnull
	@Override
	public int[] positions() {
		return this.positions.clone();
	}

	/**
	 * Compares the path by content and the remaining components by their usual equality.
	 *
	 * @param other candidate to compare
	 * @return true when all components are equal
	 */
	@Override
	public boolean equals(@Nullable Object other) {
		return this == other || other instanceof SegmentOccurrence that && this.ordinal == that.ordinal &&
			Arrays.equals(this.positions, that.positions) && this.segment.equals(that.segment) &&
			this.sorter.equals(that.sorter) && this.sorters.equals(that.sorters);
	}

	/**
	 * Hashes the path by content.
	 *
	 * @return hash consistent with {@link #equals(Object)}
	 */
	@Override
	public int hashCode() {
		int result = 31 * Integer.hashCode(this.ordinal) + Arrays.hashCode(this.positions);
		result = 31 * result + this.segment.hashCode();
		result = 31 * result + this.sorter.hashCode();
		return 31 * result + this.sorters.hashCode();
	}

	/**
	 * Renders the segment with the path displayed by content.
	 *
	 * @return record-style rendering with a readable path
	 */
	@Nonnull
	@Override
	public String toString() {
		return "SegmentOccurrence[ordinal=" + this.ordinal + ", positions=" + Arrays.toString(this.positions) +
			", segment=" + this.segment + ", sorter=" + this.sorter + ", sorters=" + this.sorters + "]";
	}
}
