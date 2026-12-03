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
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.io.Serial;
import java.io.Serializable;

/**
 * Lists at most the specified number of expanded terms per word and execution group in the
 * {@link QueryTelemetryTextMatching} record. Exact terms (the word, its stems and its synonyms) are always listed.
 * Omitted expanded terms are counted by fate. The search uses every term.
 *
 * [Visit detailed user documentation](https://evitadb.io/documentation/query/requirements/telemetry#text-matching)
 */
@ConstraintDefinition(
	name = "expandedTerms",
	shortDescription = "Limits the expanded terms listed per word and execution group in the text-matching record.",
	userDocsLink = "/documentation/query/requirements/telemetry#text-matching",
	supportedIn = ConstraintDomain.QUERY_TELEMETRY
)
public class QueryTelemetryExpandedTerms extends AbstractRequireConstraintLeaf
	implements QueryTelemetryTextMatchingRequireConstraint, GenericConstraint<RequireConstraint> {

	/** Java serialization version for this constraint. */
	@Serial private static final long serialVersionUID = 1L;

	/**
	 * Sets the listing limit for expanded terms.
	 *
	 * @param limit maximum number per word and execution group, with zero listing only exact terms
	 * @throws EvitaInvalidUsageException when the limit is negative
	 */
	@Creator
	public QueryTelemetryExpandedTerms(int limit) {
		super("expandedTerms", limit);
		if (limit < 0) {
			throw new EvitaInvalidUsageException("The `expandedTerms` constraint requires a non-negative limit.");
		}
	}

	/**
	 * Returns the requested listing limit.
	 *
	 * @return maximum number of expanded terms to list per word and execution group
	 */
	public int getLimit() {
		return (Integer) getArguments()[0];
	}

	/**
	 * Checks whether a single limit is present.
	 *
	 * @return true when the constraint has one non-null argument
	 */
	@Override
	public boolean isApplicable() {
		return isArgumentsNonNull() && getArguments().length == 1;
	}

	/**
	 * Copies the constraint with a replacement limit.
	 *
	 * @param newArguments the single integer listing limit
	 * @return a constraint with the validated replacement limit
	 */
	@Nonnull
	@Override
	public RequireConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
		Assert.isPremiseValid(
			newArguments.length == 1 && newArguments[0] instanceof Integer,
			"The `expandedTerms` constraint takes one integer limit."
		);
		return new QueryTelemetryExpandedTerms((Integer) newArguments[0]);
	}
}
