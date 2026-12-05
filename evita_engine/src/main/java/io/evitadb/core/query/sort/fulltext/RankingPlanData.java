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

import io.evitadb.core.query.algebra.fulltext.FulltextFormula;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * Shared read-only ranking metadata of one plan candidate.
 *
 * @param orderings relevance orderings in query id order
 * @param sorterOrigins top-level sorter origins in plan order, followed by the fallback; empty in {@link #EMPTY}
 * @param segmentOccurrences numbered segments in ordinal order
 * @param formulaSources identity maps indexed by relevance ordering id, with the lowest surviving source id
 *                       for each scorer formula, or a null value when its scopes are excluded
 */
public record RankingPlanData(
	@Nonnull List<OrderingOccurrence> orderings,
	@Nonnull List<SorterOrigin> sorterOrigins,
	@Nonnull List<SegmentOccurrence> segmentOccurrences,
	@Nonnull List<Map<FulltextFormula, Integer>> formulaSources
) {
	/** Metadata shared by plans without ranking capture. */
	public static final RankingPlanData EMPTY = new RankingPlanData(List.of(), List.of(), List.of(), List.of());
}
