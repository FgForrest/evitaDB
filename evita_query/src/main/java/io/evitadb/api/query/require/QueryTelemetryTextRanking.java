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

package io.evitadb.api.query.require;

import io.evitadb.api.query.GenericConstraint;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.descriptor.ConstraintDomain;
import io.evitadb.api.query.descriptor.annotation.ConstraintDefinition;
import io.evitadb.api.query.descriptor.annotation.Creator;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.io.Serial;
import java.io.Serializable;

/**
 * The `textRanking` constraint asks the {@link QueryTelemetry} profile for the ranking record. The record
 * explains how the query's `relevanceText` orderings ranked the entities they placed on the page. Asking for
 * it leaves the returned entities and their order unchanged. Only queries that ask for it pay the cost.
 *
 * The constraint takes effect as a direct child of `queryTelemetry`. Elsewhere it is accepted and ignored.
 *
 * ```evitaql
 * queryTelemetry(textRanking())
 * queryTelemetry(textMatching(), textRanking())
 * ```
 *
 * [Visit detailed user documentation](https://evitadb.io/documentation/query/requirements/telemetry#text-ranking)
 *
 * @see QueryTelemetry
 */
@ConstraintDefinition(
	name = "textRanking",
	shortDescription = "Adds the ranking record for the query's relevance orderings to query telemetry.",
	userDocsLink = "/documentation/query/requirements/telemetry#text-ranking",
	supportedIn = ConstraintDomain.QUERY_TELEMETRY
)
public class QueryTelemetryTextRanking extends AbstractRequireConstraintLeaf
	implements QueryTelemetryRequireConstraint, GenericConstraint<RequireConstraint> {
	/** Java serialization identifier for the ranking telemetry constraint. */
	@Serial private static final long serialVersionUID = 7796753145819144282L;
	/**
	 * The EvitaQL name of the ranking telemetry part.
	 */
	private static final String CONSTRAINT_NAME = "textRanking";

	/**
	 * Creates the `textRanking()` constraint.
	 */
	@Creator
	public QueryTelemetryTextRanking() {
		super(CONSTRAINT_NAME);
	}

	/**
	 * Creates a copy of this constraint, as every constraint is required to. The constraint takes no arguments, so
	 * the only copy there is is a plain `textRanking()`.
	 *
	 * @param newArguments the new arguments, which must be empty
	 * @return a new `textRanking` constraint instance
	 */
	@Nonnull
	@Override
	public RequireConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
		Assert.isPremiseValid(
			newArguments.length == 0,
			"The `textRanking` constraint takes no arguments."
		);
		return new QueryTelemetryTextRanking();
	}

}
