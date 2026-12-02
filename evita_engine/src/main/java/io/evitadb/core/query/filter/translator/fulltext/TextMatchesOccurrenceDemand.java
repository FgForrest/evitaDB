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

package io.evitadb.core.query.filter.translator.fulltext;

import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.Set;

/**
 * Immutable request-level selection of fulltext occurrence data.
 *
 * With no output requested, occurrence collection performs no per-request allocation, enumeration, binding or
 * retention of query-specific occurrence data. A constant number of null checks, field loads and the existing
 * constructor delegation are allowed. The two shared marker stores are constant-time.
 * A {@link QueryPlanningContext} created without an explicit demand resolves it to {@link #NONE}.
 * Each {@link QueryPlan} stores {@link TextMatchesOccurrences#EMPTY} through either construction path.
 */
public final class TextMatchesOccurrenceDemand {

	/** Shared demand for requests requiring no occurrence data. */
	public static final TextMatchesOccurrenceDemand NONE =
		new TextMatchesOccurrenceDemand(Set.of(), ArrayUtils.EMPTY_INT_ARRAY);

	/** Requested outputs; immutable, and empty only in {@link #NONE}. */
	private final Set<Output> outputs;
	/** Shared read-only primary keys, distinct and ascending in signed order. */
	@Nonnull private final int[] explainedPrimaryKeys;

	/**
	 * Retains the immutable requested outputs and their shared key array.
	 *
	 * @param outputs requested outputs
	 * @param explainedPrimaryKeys distinct named keys in signed ascending order
	 */
	private TextMatchesOccurrenceDemand(@Nonnull Set<Output> outputs, @Nonnull int[] explainedPrimaryKeys) {
		this.outputs = outputs;
		this.explainedPrimaryKeys = explainedPrimaryKeys;
	}

	/**
	 * Creates a demand for the supplied outputs.
	 *
	 * @param outputs outputs to collect
	 * @return demand containing the supplied outputs
	 */
	@Nonnull
	public static TextMatchesOccurrenceDemand of(@Nonnull Output... outputs) {
		return outputs.length == 0 ? NONE :
			new TextMatchesOccurrenceDemand(Set.copyOf(Arrays.asList(outputs)), ArrayUtils.EMPTY_INT_ARRAY);
	}

	/**
	 * Copies the signed primary keys for the explained-entities output.
	 *
	 * @param primaryKeys at least one key named for explanation
	 * @return demand with the same outputs and the distinct keys in signed ascending order
	 */
	@Nonnull
	public TextMatchesOccurrenceDemand withExplainedPrimaryKeys(@Nonnull int... primaryKeys) {
		Assert.isPremiseValid(contains(Output.EXPLAINED_ENTITIES), "Named keys require the explained-entities output!");
		Assert.isPremiseValid(primaryKeys.length > 0, "At least one primary key must be named for explanation!");
		final int[] sorted = primaryKeys.clone();
		Arrays.sort(sorted);
		int distinct = 1;
		for (int i = 1; i < sorted.length; i++) {
			if (sorted[i] != sorted[distinct - 1]) {
				sorted[distinct++] = sorted[i];
			}
		}
		return new TextMatchesOccurrenceDemand(
			this.outputs, distinct == sorted.length ? sorted : Arrays.copyOf(sorted, distinct)
		);
	}

	/**
	 * Returns the keys named for explanation.
	 *
	 * @return shared read-only array of distinct keys in signed ascending order, empty when none are named
	 */
	@Nonnull
	public int[] getExplainedPrimaryKeys() {
		return this.explainedPrimaryKeys;
	}

	/**
	 * Enables the same planning and real-execution capture for named keys as for the ranking output, including the
	 * main filter's score bindings, segment rows and page placements. Record writers check their own outputs.
	 *
	 * @return true when ranking or explained entities were requested
	 */
	public boolean capturesRanking() {
		return contains(Output.RANKING) || contains(Output.EXPLAINED_ENTITIES);
	}

	/**
	 * Reports whether occurrence data is needed.
	 *
	 * @return true when there are no requested outputs
	 */
	public boolean isEmpty() {
		return this.outputs.isEmpty();
	}

	/**
	 * Checks whether one kind of occurrence data is needed.
	 *
	 * @param output output to check
	 * @return true when the output was requested
	 */
	public boolean contains(@Nonnull Output output) {
		return this.outputs.contains(output);
	}

	/** Data the engine can collect for a request. */
	public enum Output {
		/** Query occurrences and the formulas prepared in each candidate. */
		OCCURRENCE_FORMULAS,
		/** Executed plan orderings, the occurrences feeding their slots, and each execution's ranking capture. */
		RANKING,
		/**
		 * Primary keys named for explanation and how every relevance ordering of the executed plan and every numbered
		 * segment treated each of them.
		 */
		EXPLAINED_ENTITIES
	}
}
