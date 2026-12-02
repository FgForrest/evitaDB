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
	public static final TextMatchesOccurrenceDemand NONE = new TextMatchesOccurrenceDemand(Set.of());

	/** Requested outputs; immutable, and empty only in {@link #NONE}. */
	private final Set<Output> outputs;

	/**
	 * Retains an immutable set of requested outputs.
	 *
	 * @param outputs requested outputs
	 */
	private TextMatchesOccurrenceDemand(@Nonnull Set<Output> outputs) {
		this.outputs = outputs;
	}

	/**
	 * Creates a demand for the supplied outputs.
	 *
	 * @param outputs outputs to collect
	 * @return demand containing the supplied outputs
	 */
	@Nonnull
	public static TextMatchesOccurrenceDemand of(@Nonnull Output... outputs) {
		return outputs.length == 0 ? NONE : new TextMatchesOccurrenceDemand(Set.copyOf(Arrays.asList(outputs)));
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
	 * Checks whether the request needs preparation evidence. Every output whose record names words, groups
	 * or places joins this predicate.
	 *
	 * @return true when a requested output needs preparation evidence
	 */
	public boolean needsPreparationEvidence() {
		return this != NONE && contains(Output.TEXT_MATCHING);
	}

	/** Data the engine can collect for a request. */
	public enum Output {
		/** Query occurrences and the formulas prepared in each candidate. */
		OCCURRENCE_FORMULAS,
		/** Record of each `textMatches` of the executed plan's main filter, attached to the telemetry root. */
		TEXT_MATCHING
	}
}
