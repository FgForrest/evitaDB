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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * One reached segment, with the counts it reported to the enclosing sorter list. Completeness is conservative when
 * the page fills before the segment limit or candidate count is reached. Even a page ending at the last sortable
 * key reports a partial count when the segment has candidates its ordering cannot place.
 *
 * @param segment ordinal of the planned segment
 * @param incomingPeak number of keys already written to the page
 * @param incomingSkipped number of keys already skipped before the page
 * @param written keys this segment added to the page
 * @param skipped keys this segment skipped before the page
 * @param complete whether the segment's take is final
 * @param sorters shared read-only list of invoked embedded sorters in execution order
 */
public record SegmentInvocation(
	int segment, int incomingPeak, int incomingSkipped, int written, int skipped, boolean complete,
	@Nonnull List<SorterInvocation> sorters
) {
	/**
	 * Counts keys consumed by this segment, including keys skipped before the page.
	 *
	 * @return the number taken so far
	 */
	public int taken() {
		return this.written + this.skipped;
	}

	/**
	 * Locates the first key consumed by this segment in the full result.
	 *
	 * @return global one-based position of the first key taken, null for a reached empty segment
	 */
	@Nullable
	public Integer firstPosition() {
		return taken() > 0 ? this.incomingSkipped + this.incomingPeak + 1 : null;
	}
}
