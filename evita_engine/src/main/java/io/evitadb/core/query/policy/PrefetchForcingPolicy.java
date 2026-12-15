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

package io.evitadb.core.query.policy;

import io.evitadb.api.query.require.EntityFetchRequire;

import javax.annotation.Nonnull;

/**
 * Gives eligible optional prefetch the lowest possible cost in the forced arm of route verification.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class PrefetchForcingPolicy implements PlanningPolicy {
	public static final PrefetchForcingPolicy INSTANCE = new PrefetchForcingPolicy();

	/**
	 * Use the shared instance because the policy has no state.
	 */
	private PrefetchForcingPolicy() {
	}

	/**
	 * Allows optional prefetch while the planner checks candidate and content eligibility.
	 *
	 * @return always {@link PrefetchPolicy#ALLOW}
	 */
	@Nonnull
	@Override
	public PrefetchPolicy getPrefetchPolicy() {
		return PrefetchPolicy.ALLOW;
	}

	/**
	 * Returns the lowest cost, so every eligible optional prefetch wins the planner's cost comparison.
	 *
	 * @param prefetchedEntityCount number of entities the prefetch would load
	 * @param requirements content the prefetched bodies would carry
	 * @param preferredByUser whether the request prefers prefetching
	 * @return always {@link Long#MIN_VALUE}
	 */
	@Override
	public long estimatePrefetchCost(
		int prefetchedEntityCount,
		@Nonnull EntityFetchRequire requirements,
		boolean preferredByUser
	) {
		return Long.MIN_VALUE;
	}
}
