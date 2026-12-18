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

import io.evitadb.core.query.sort.Sorter.SortingContext;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;

/**
 * One sorter invocation in an execution. Written keys occupy page positions from `incomingPeak` through
 * `incomingPeak + written - 1`. The global one-based position of its i-th written key (zero-based i) is
 * `incomingSkipped + incomingPeak + skipped + i + 1`.
 *
 * @param index sorter position within its list, or the reserved index after the planned list for the fallback
 * @param incomingPeak number of keys already written to the page
 * @param incomingSkipped number of keys already skipped before the page
 * @param written keys this sorter added to the page
 * @param skipped keys this sorter skipped before the page
 */
public record SorterInvocation(int index, int incomingPeak, int incomingSkipped, int written, int skipped) {
	/**
	 * Derives the counters of one sorter from the context it received and the context it returned.
	 *
	 * @param index sorter position within its list, or the reserved index after the planned list for the fallback
	 * @param before context the sorter received
	 * @param after context the sorter returned
	 * @return the invocation counting only the keys this sorter wrote and skipped
	 * @throws io.evitadb.exception.GenericEvitaInternalError when the sorter decreased the execution position or the
	 *                                                        skipped count
	 */
	@Nonnull
	public static SorterInvocation between(int index, @Nonnull SortingContext before, @Nonnull SortingContext after) {
		Assert.isPremiseValid(after.peak() >= before.peak() && after.skipped() >= before.skipped(),
			() -> "Sorter " + index + " decreased the execution position or skipped count.");
		return new SorterInvocation(index, before.peak(), before.skipped(),
			after.peak() - before.peak(), after.skipped() - before.skipped());
	}
}
