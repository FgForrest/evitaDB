/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.api.query.require;

import io.evitadb.dataType.SupportedEnum;

/**
 * Enumerates the internal debug modes that can be activated via the {@link Debug} require constraint. These modes
 * are exclusively for use in integration tests and internal verification — they must never be used in production
 * queries because they introduce significant additional computation.
 *
 * Each value targets a specific aspect of the query engine's correctness:
 *
 * - `VERIFY_ALTERNATIVE_INDEX_RESULTS` — exercises index redundancy by computing the query result through every
 *   available alternative index (e.g. both a sorted and an inverted index for the same attribute) and asserting
 *   that all paths produce equivalent responses. Combined with `PREFER_PREFETCHING`, it also compares
 *   independent plans for a top-level query whenever the forced plan has a prefetch order.
 * - `VERIFY_POSSIBLE_CACHING_TREES` — selects bitmap-favouring planning, denies optional prefetch and compares the
 *   response of a top-level query with a baseline computed without formula sharing or caching; a difference fails
 *   the query.
 * - `PREFER_PREFETCHING` — overrides the cost of eligible optional prefetch in the ordinary plan. Together with
 *   `VERIFY_ALTERNATIVE_INDEX_RESULTS` it also enables an independent comparison of the two routes.
 * - `PREFER_TREE_SORT` — overrides the cost-based sort selector and resolves sorted pages straight from the
 *   pre-sort B+tree even when the materialized pre-sort arrays would be preferred. Exercises the tree-direct path.
 * - `PREFER_PRESORT_ARRAYS` — the mirror of `PREFER_TREE_SORT`: forces the materialized pre-sort array merge-walk
 *   even when the selection is sparse enough that the tree-direct path would be preferred.
 * - `PREFER_INDEX_SCAN` — the mirror of `PREFER_PREFETCHING`: suppresses the optional, cost-based prefetch so the
 *   query is answered by resolving the indexes, exercising the index path that a cheap prefetch would otherwise
 *   bypass entirely.
 */
@SupportedEnum
public enum DebugMode {

	/**
	 * This option triggers verification of computation results for all possible indexes. This mode allows us to verify
	 * that all alternative indexes produce the same results. These executions use the query's ordinary result-cache
	 * eligibility, admission and sampled verification; they suppress query recording.
	 *
	 * With {@link #PREFER_PREFETCHING}, an outer full-plan query also compares independent plans with optional
	 * prefetch forced and denied. Both plans bypass formula sharing and caching and use the same frozen random
	 * state during planning and execution. The comparison runs whenever the forced plan has a prefetch order.
	 * Required prefetch can occur in either plan. Requested planning telemetry reports both plan labels and
	 * indexes and counts the bodies prefetched by the forced arm before filtering. It reports whether body-side
	 * filter evaluation was observed. The outcome is indeterminate when the forced filter tree contains selections
	 * and all of their index delegates were already memoized before execution.
	 *
	 * This mode adds planning and execution work before the query's ordinary execution.
	 */
	VERIFY_ALTERNATIVE_INDEX_RESULTS,
	/**
	 * Selects bitmap-favouring planning and denies optional prefetch. For a top-level query, also compares the full
	 * response of the preferred plan with an independently planned baseline that bypasses computation keys, formula
	 * sharing and caching. Nested queries and fetched bodies are compared as part of that response, not on their own.
	 * Both verification executions use the same frozen random state, so random ordering causes no difference. A
	 * difference fails the query with an `InconsistentResultsException`. The preferred plan's verification execution
	 * uses ordinary result-cache rules; the baseline never consults or populates the result cache.
	 *
	 * BEWARE: triggering this debug mode slows down the query, because it is planned a second time and executed twice
	 * more before the normal execution.
	 */
	VERIFY_POSSIBLE_CACHING_TREES,
	/**
	 * Sets the lowest cost for optional prefetch when the ordinary plan allows it and has eligible conjunctive
	 * candidates and content requirements for prefetch. With {@link #VERIFY_ALTERNATIVE_INDEX_RESULTS}, also
	 * compares independent plans for a top-level query whenever the forced plan has a prefetch order.
	 */
	PREFER_PREFETCHING,
	/**
	 * This option forces the sorted-page resolution onto the tree-direct path (per-record `O(log N)` tree probes for a
	 * sparse selection, or a single `O(N)` tree walk for a dense one) even when the pre-sorted arrays are already
	 * materialized and the cost-based selector would prefer the array merge-walk. Used to exercise the tree-direct path
	 * deterministically regardless of selectivity or warm-array state.
	 */
	PREFER_TREE_SORT,
	/**
	 * This option forces the sorted-page resolution onto the pre-sorted array merge-walk (materializing the arrays on a
	 * cold index if necessary) even when the selection is sparse enough that the cost-based selector would prefer the
	 * tree-direct path. Used to exercise the array path deterministically regardless of selectivity.
	 */
	PREFER_PRESORT_ARRAYS,
	/**
	 * This option denies the optional prefetch, forcing the query to be answered by resolving the indexes. It is
	 * the counterpart of {@link #PREFER_PREFETCHING} and exists because a cheap prefetch silently substitutes for the
	 * index path: on a small dataset the planner satisfies the whole query from prefetched entity bodies, so an
	 * assertion aimed at index resolution never reaches the code it is meant to pin. Turning this option on makes such
	 * assertions honest regardless of dataset size.
	 *
	 * Two things this option deliberately does NOT do:
	 *
	 * - It cannot suppress the prefetch a query *requires*. When the filter addresses entities by reference (an
	 *   `MultipleEntityFormula` contributing direct entity references), prefetching is the only way to answer it and
	 *   happens regardless of this option.
	 * - It does not select a planning policy of its own. The option resolves to the same bitmap-favouring policy as
	 *   {@link #VERIFY_POSSIBLE_CACHING_TREES}, but only that option also compares the response with a baseline
	 *   computed without formula sharing or caching.
	 *
	 * When combined with {@link #PREFER_PREFETCHING}, the ordinary plan denies optional prefetch. If the query
	 * also requests {@link #VERIFY_ALTERNATIVE_INDEX_RESULTS}, the independent verification plans choose their own
	 * policies.
	 */
	PREFER_INDEX_SCAN

}
