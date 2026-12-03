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

/**
 * A contiguous page range placed by one sorter. For a page index `p` in the range, add `p - from` to each
 * one-based position that applies to the range.
 *
 * @param from zero-based index into the page array where the range starts, inclusive
 * @param to zero-based index into the page array where the range ends, exclusive
 * @param segment zero-based ordinal of the enclosing segment as in {@link SegmentOccurrence#ordinal()}, null outside
 * a numbered segment
 * @param sorter planned origin of the sorter that placed the range
 * @param firstPosition one-based position at `from` in the whole result, counting the keys skipped before the page
 * @param firstRank one-based position at `from` among the keys ordered by this sorter, including those it skipped
 * before the page
 * @param firstSegmentPosition one-based position at `from` within the segment, null outside a numbered segment
 */
public record PagePlacement(
	int from, int to, @Nullable Integer segment, @Nonnull SorterOrigin sorter, int firstPosition, int firstRank,
	@Nullable Integer firstSegmentPosition
) { }
