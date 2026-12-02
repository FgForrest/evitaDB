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

import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

/** Captures relevance sorting within one real execution. Execution-confined and not thread-safe. */
public final class RankingCollector {
	/** One status for each planned ordering, indexed by query id. */
	@Nonnull private final OrderingStatus[] statuses;
	/** Captured invocations in execution order. */
	@Nonnull private final List<OrderingInvocation> invocations;

	/**
	 * Initializes the status of every planned ordering before any sorter runs.
	 *
	 * @param orderings the executed plan's relevance orderings in query id order
	 */
	public RankingCollector(@Nonnull List<OrderingOccurrence> orderings) {
		this.statuses = new OrderingStatus[orderings.size()];
		this.invocations = new ArrayList<>(orderings.size());
		for (final OrderingOccurrence ordering : orderings) {
			this.statuses[ordering.id()] = ordering.accessors().length == 0 ?
				OrderingStatus.NO_TEXT_SOURCE : OrderingStatus.NOT_REACHED;
		}
	}

	/**
	 * Records the first and only invocation of this ordering in the current execution.
	 *
	 * @param invocation captured slice and the state the sorter received
	 */
	public void record(@Nonnull OrderingInvocation invocation) {
		final int id = invocation.ordering();
		Assert.isPremiseValid(id >= 0 && id < this.statuses.length && this.statuses[id] == OrderingStatus.NOT_REACHED,
			"A planned relevance sorter can be recorded only once per execution!");
		Assert.isPremiseValid(
			invocation.status() != OrderingStatus.NO_TEXT_SOURCE && invocation.status() != OrderingStatus.NOT_REACHED,
			"A relevance sorter invocation needs an execution status!"
		);
		this.statuses[id] = invocation.status();
		this.invocations.add(invocation);
	}

	/**
	 * Returns the invocations recorded in execution order.
	 *
	 * @return immutable list of the invoked orderings' outcomes
	 */
	@Nonnull
	public List<OrderingInvocation> getInvocations() {
		return List.copyOf(this.invocations);
	}

	/**
	 * Returns the outcome of an ordering, including when its sorter did not run.
	 *
	 * @param orderingId query id of the ordering
	 * @return the ordering's current status
	 */
	@Nonnull
	public OrderingStatus getStatus(int orderingId) {
		return this.statuses[orderingId];
	}
}
