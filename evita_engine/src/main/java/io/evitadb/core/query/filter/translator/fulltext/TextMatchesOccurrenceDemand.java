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

import io.evitadb.api.query.require.QueryTelemetryTextMatching;
import io.evitadb.api.query.require.QueryTelemetryTextRanking;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanningContext;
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
 * A root {@link QueryPlanningContext} without an explicit demand resolves `textMatching` to
 * {@link Output#TEXT_MATCHING} with its listing limit and `textRanking` to {@link Output#RANKING}. Both are parts
 * of `queryTelemetry`. A request with neither part uses {@link #NONE}.
 * With {@link #NONE}, each {@link QueryPlan} stores {@link TextMatchesOccurrences#EMPTY} through either construction
 * path.
 */
public final class TextMatchesOccurrenceDemand {

	/**
	 * Shared demand for requests requiring no occurrence data. It carries the default listing limit, which has no
	 * meaning without {@link Output#TEXT_MATCHING}.
	 */
	public static final TextMatchesOccurrenceDemand NONE = new TextMatchesOccurrenceDemand(
		Set.of(), QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT
	);

	/** Requested outputs; immutable, and empty only in {@link #NONE}. */
	private final Set<Output> outputs;
	/** Maximum expanded terms listed per word and execution group for {@link Output#TEXT_MATCHING}. */
	private final int expandedTermsLimit;

	/**
	 * Retains an immutable set of requested outputs and the listing limit.
	 *
	 * @param outputs requested outputs
	 * @param expandedTermsLimit maximum expanded terms listed per word and execution group
	 */
	private TextMatchesOccurrenceDemand(@Nonnull Set<Output> outputs, int expandedTermsLimit) {
		this.outputs = outputs;
		this.expandedTermsLimit = expandedTermsLimit;
	}

	/**
	 * Creates a demand for the supplied outputs. It carries the default listing limit,
	 * {@link QueryTelemetryTextMatching#DEFAULT_EXPANDED_TERMS_LIMIT}; {@link #withExpandedTermsLimit(int)} returns a
	 * copy with another one.
	 *
	 * @param outputs outputs to collect
	 * @return demand containing the supplied outputs
	 */
	@Nonnull
	public static TextMatchesOccurrenceDemand of(@Nonnull Output... outputs) {
		return outputs.length == 0 ? NONE : new TextMatchesOccurrenceDemand(
			Set.copyOf(Arrays.asList(outputs)), QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT
		);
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

	/**
	 * Copies the demand with a new limit for the text-matching record.
	 *
	 * @param expandedTermsLimit non-negative maximum expanded terms listed per word and execution group
	 * @return a demand retaining the same requested outputs
	 */
	@Nonnull
	public TextMatchesOccurrenceDemand withExpandedTermsLimit(int expandedTermsLimit) {
		Assert.isPremiseValid(contains(Output.TEXT_MATCHING), "The listing limit requires text matching telemetry.");
		Assert.isPremiseValid(expandedTermsLimit >= 0, "The expanded terms listing limit must be non-negative.");
		return new TextMatchesOccurrenceDemand(this.outputs, expandedTermsLimit);
	}

	/**
	 * Returns the reporting limit, which is meaningful only with {@link Output#TEXT_MATCHING}.
	 *
	 * @return maximum expanded terms listed per word and execution group, independent of the terms the search uses
	 */
	public int getExpandedTermsLimit() {
		return this.expandedTermsLimit;
	}

	/**
	 * Checks whether the request needs preparation evidence. Every output whose record names words, groups
	 * or places joins this predicate. Ranking needs the evidence to map places and token indexes to the place
	 * and word ids used by text matching.
	 *
	 * @return true when a requested output needs preparation evidence
	 */
	public boolean needsPreparationEvidence() {
		return this != NONE && (contains(Output.TEXT_MATCHING) || contains(Output.RANKING));
	}

	/** Data the engine can collect for a request. */
	public enum Output {
		/** Query occurrences and the formulas prepared in each candidate. */
		OCCURRENCE_FORMULAS,
		/** Record of each `textMatches` of the main filter, requested by {@link QueryTelemetryTextMatching}. */
		TEXT_MATCHING,
		/**
		 * Executed plan orderings, slot occurrences and ranking capture, requested by
		 * {@link QueryTelemetryTextRanking}.
		 */
		RANKING
	}
}
