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

import javax.annotation.Nullable;

/**
 * Evidence for a named key in a reached numbered segment. Both boxed Booleans use null for a fact the execution did
 * not establish. An unreached segment has no outcome and is not assessed.
 *
 * Read the following cases in order, using the first match.
 *
 * 1. `!inInput`: the segment never saw the key because an earlier sorter consumed it or it was outside the result.
 * 2. `Boolean.FALSE.equals(passedFilter)`: FILTER.
 * 3. `taken`: the key was taken and this segment is its `takenBy` for later orderings.
 * 4. `Boolean.FALSE.equals(sortable)`: NOT_SORTABLE, established by the execution.
 * 5. `limitReached`: LIMIT, established when `sortable` is true. A null `sortable` means the limit was full
 *    and whether the ordering could have placed the key is unknown.
 * 6. Otherwise, the key is not assessed because the page ended inside the segment.
 *
 * @param primaryKey key named for explanation
 * @param segment ordinal of the reached segment
 * @param inInput whether the segment received the key
 * @param passedFilter whether the predicate selected the key, true when there was no predicate, null when unknown
 * @param taken whether this segment wrote or skipped the key
 * @param limitReached whether the take equals the segment's declared limit, false for unlimited segments
 * @param sortable whether the segment's ordering could place the key, null when unknown
 */
public record NamedKeySegmentOutcome(
	int primaryKey, int segment, boolean inInput, @Nullable Boolean passedFilter, boolean taken, boolean limitReached,
	@Nullable Boolean sortable
) { }
