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

import javax.annotation.Nonnull;

/**
 * One relevance sorter's outcome and the ranked prefix through its window. Arrays are shared read-only.
 *
 * The key at index `j` has local rank `j + 1` among this invocation's scored candidates, with ties broken by
 * ascending primary key. Its global one-based position is `incomingSkipped + incomingPeak + j + 1`.
 * For the written key at zero-based index `i`, `j = localSkipped + i`. Skipped keys have `j < localSkipped`
 * and occur only when `incomingPeak == 0`. When `matched > keys.length`, more candidates scored than the
 * window reached.
 *
 * @param ordering query id of the executed ordering
 * @param status outcome of this invocation
 * @param incomingPeak number of keys already written by preceding sorters
 * @param incomingSkipped number of keys already skipped by preceding sorters
 * @param rankable size of the scoped input for a ranked invocation, zero for all other statuses
 * @param matched total number of nonzero scorer composites
 * @param keys selected keys in rank order, with locally skipped keys first, empty unless ranked
 * @param composites score composites aligned with the selected keys
 * @param localSkipped length of the skipped prefix of the selected keys
 * @param written number of selected keys written to the page
 */
public record OrderingInvocation(
	int ordering, @Nonnull OrderingStatus status, int incomingPeak, int incomingSkipped, int rankable, int matched,
	@Nonnull int[] keys, @Nonnull long[] composites, int localSkipped, int written
) { }
