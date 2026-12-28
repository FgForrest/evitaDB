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
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import static io.evitadb.api.query.require.QueryTelemetryExplainMissingPrimaryKeys.MAX_DISTINCT_PRIMARY_KEYS;

/**
 * Immutable request-level selection of fulltext occurrence data.
 *
 * With no output requested, occurrence collection performs no per-request allocation, enumeration, binding or
 * retention of query-specific occurrence data. A constant number of null checks, field loads and the existing
 * constructor delegation are allowed. The two shared marker stores are constant-time.
 * A root {@link QueryPlanningContext} without an explicit demand resolves `textMatching` to
 * {@link Output#TEXT_MATCHING} with its listing limit, `textRanking` to {@link Output#RANKING}, and
 * `explainMissingPrimaryKeys` to {@link Output#EXPLAINED_ENTITIES} with its named keys. These outputs can
 * accompany {@link Output#OCCURRENCE_FORMULAS} for a subscribed text-match metric.
 * With {@link #NONE}, each {@link QueryPlan} stores {@link TextMatchesOccurrences#EMPTY} through either
 * construction path.
 */
public final class TextMatchesOccurrenceDemand {

	/**
	 * Shared demand for requests requiring no occurrence data. It carries the default listing limit, which has no
	 * meaning without {@link Output#TEXT_MATCHING}.
	 */
	public static final TextMatchesOccurrenceDemand NONE = new TextMatchesOccurrenceDemand(
		Set.of(), QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT, ArrayUtils.EMPTY_INT_ARRAY
	);

	/** Requested outputs; immutable, and empty only in {@link #NONE}. */
	private final Set<Output> outputs;
	/** Maximum expanded terms listed per word and execution group for {@link Output#TEXT_MATCHING}. */
	private final int expandedTermsLimit;
	/** Shared read-only primary keys, distinct and ascending in signed order. */
	@Nonnull private final int[] explainedPrimaryKeys;

	/**
	 * Retains the immutable requested outputs, listing limit and shared key array.
	 *
	 * @param outputs requested outputs
	 * @param expandedTermsLimit maximum expanded terms listed per word and execution group
	 * @param explainedPrimaryKeys distinct named keys in signed ascending order
	 */
	private TextMatchesOccurrenceDemand(
		@Nonnull Set<Output> outputs,
		int expandedTermsLimit,
		@Nonnull int[] explainedPrimaryKeys
	) {
		this.outputs = outputs;
		this.expandedTermsLimit = expandedTermsLimit;
		this.explainedPrimaryKeys = explainedPrimaryKeys;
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
			Set.copyOf(Arrays.asList(outputs)),
			QueryTelemetryTextMatching.DEFAULT_EXPANDED_TERMS_LIMIT,
			ArrayUtils.EMPTY_INT_ARRAY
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
		return new TextMatchesOccurrenceDemand(this.outputs, expandedTermsLimit, this.explainedPrimaryKeys);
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
	 * Copies the signed primary keys for the explained-entities output.
	 *
	 * @param primaryKeys at least one key named for explanation
	 * @return demand with the same outputs and the distinct keys in signed ascending order
	 * @throws EvitaInvalidUsageException when the number of distinct keys exceeds the limit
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
		if (distinct > MAX_DISTINCT_PRIMARY_KEYS) {
			throw new EvitaInvalidUsageException(
				"`explainMissingPrimaryKeys` accepts at most " + MAX_DISTINCT_PRIMARY_KEYS +
					" distinct primary keys, but received " + distinct + "."
			);
		}
		return new TextMatchesOccurrenceDemand(
			this.outputs, this.expandedTermsLimit, distinct == sorted.length ? sorted : Arrays.copyOf(sorted, distinct)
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
	 * Checks whether the request needs preparation evidence. Every output whose record names words, groups
	 * or places joins this predicate. Ranking needs the evidence to map places and token indexes to the place
	 * and word ids used by text matching. The entity record uses it to explain the named keys' text searches.
	 *
	 * @return true when a requested output needs preparation evidence
	 */
	public boolean needsPreparationEvidence() {
		return this != NONE &&
			(contains(Output.TEXT_MATCHING) || contains(Output.RANKING) || contains(Output.EXPLAINED_ENTITIES));
	}

	/**
	 * Enables planning and execution to capture ordering and segment evidence for ranking or named keys.
	 * Each telemetry writer checks whether its own output was requested.
	 *
	 * @return true when ranking or explained entities were requested
	 */
	public boolean capturesRanking() {
		return contains(Output.RANKING) || contains(Output.EXPLAINED_ENTITIES);
	}

	/**
	 * Adds formula collection for text-match classification while preserving the requested telemetry inputs.
	 *
	 * @return demand with occurrence formulas enabled
	 */
	@Nonnull
	public TextMatchesOccurrenceDemand withOccurrenceFormulas() {
		if (this == NONE) {
			return of(Output.OCCURRENCE_FORMULAS);
		}
		if (contains(Output.OCCURRENCE_FORMULAS)) {
			return this;
		}
		final Set<Output> combined = EnumSet.copyOf(this.outputs);
		combined.add(Output.OCCURRENCE_FORMULAS);
		return new TextMatchesOccurrenceDemand(
			Set.copyOf(combined), this.expandedTermsLimit, this.explainedPrimaryKeys
		);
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
		RANKING,
		/**
		 * Existence, filter and page record of the primary keys named through
		 * {@link TextMatchesOccurrenceDemand#withExplainedPrimaryKeys(int...)}, together with capture of how
		 * the executed plan's relevance orderings and numbered segments treated them, and the index evidence of the
		 * main filter's text searches for them, which turns on preparation evidence and expansion recording.
		 */
		EXPLAINED_ENTITIES
	}
}
