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

import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.GenericConstraint;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.descriptor.ConstraintDomain;
import io.evitadb.api.query.descriptor.annotation.Child;
import io.evitadb.api.query.descriptor.annotation.ConstraintDefinition;
import io.evitadb.api.query.descriptor.annotation.Creator;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;

/**
 * Adds a record to the telemetry root showing how each `textMatches` was prepared, including searched places,
 * words, variants, expansions and their fates. The engine reads `textMatching` only as a direct child of
 * {@link QueryTelemetry}.
 *
 * The record lists up to {@value #DEFAULT_EXPANDED_TERMS_LIMIT} expanded terms per word and execution group by
 * default. {@link QueryTelemetryExpandedTerms} sets the listing limit. The search uses every term.
 *
 * ```evitaql
 * queryTelemetry(textMatching(expandedTerms(100)))
 * ```
 *
 * [Visit detailed user documentation](https://evitadb.io/documentation/query/requirements/telemetry#text-matching)
 */
@ConstraintDefinition(
	name = "textMatching",
	shortDescription = "Adds a record of how each textMatches search was prepared to the query telemetry.",
	userDocsLink = "/documentation/query/requirements/telemetry#text-matching",
	supportedIn = ConstraintDomain.QUERY_TELEMETRY
)
public class QueryTelemetryTextMatching extends AbstractRequireConstraintContainer
	implements QueryTelemetryRequireConstraint, GenericConstraint<RequireConstraint> {

	/** Default number of expanded terms listed per word and execution group. */
	public static final int DEFAULT_EXPANDED_TERMS_LIMIT = 20;
	/** Java serialization version for this constraint. */
	@Serial private static final long serialVersionUID = 1L;
	/** EvitaQL name of this telemetry part. */
	private static final String CONSTRAINT_NAME = "textMatching";

	/**
	 * Rebuilds the constraint with children supplied by a generic rewrite of the constraint tree.
	 *
	 * @param children rewritten requirements
	 */
	private QueryTelemetryTextMatching(@Nonnull RequireConstraint[] children) {
		super(CONSTRAINT_NAME, children);
		assertValidChildren();
	}

	/**
	 * Requests the text-matching record with the supplied options.
	 *
	 * @param requirements options for the record, each at most once, or null for the defaults
	 * @throws EvitaInvalidUsageException when an option occurs more than once
	 */
	@Creator
	public QueryTelemetryTextMatching(
		@Nullable @Child(uniqueChildren = true, domain = ConstraintDomain.QUERY_TELEMETRY)
		QueryTelemetryTextMatchingRequireConstraint... requirements
	) {
		this(requirements == null ? new RequireConstraint[0] : (RequireConstraint[]) requirements);
	}

	/**
	 * Returns the options to serialize in their original order.
	 *
	 * @return the supplied requirements, empty when the record uses the defaults
	 */
	@Nonnull
	public QueryTelemetryTextMatchingRequireConstraint[] getRequirements() {
		final RequireConstraint[] children = getChildren();
		final QueryTelemetryTextMatchingRequireConstraint[] requirements =
			new QueryTelemetryTextMatchingRequireConstraint[children.length];
		for (int i = 0; i < children.length; i++) {
			requirements[i] = (QueryTelemetryTextMatchingRequireConstraint) children[i];
		}
		return requirements;
	}

	/**
	 * Returns the maximum number of expanded terms to list per word and execution group.
	 *
	 * @return the requested limit, or {@link #DEFAULT_EXPANDED_TERMS_LIMIT} when the option was omitted
	 */
	public int getExpandedTermsLimit() {
		for (RequireConstraint child : getChildren()) {
			if (child instanceof QueryTelemetryExpandedTerms expandedTerms) {
				return expandedTerms.getLimit();
			}
		}
		return DEFAULT_EXPANDED_TERMS_LIMIT;
	}

	/**
	 * Keeps a bare request for the record during query normalization.
	 *
	 * @return always true
	 */
	@Override
	public boolean isApplicable() {
		return true;
	}

	/**
	 * Copies this constraint with its original children.
	 *
	 * @param newArguments replacement arguments, which this container ignores
	 * @return a copy with the same requirements
	 */
	@Nonnull
	@Override
	public RequireConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
		return new QueryTelemetryTextMatching(getChildren());
	}

	/**
	 * Copies this constraint with validated replacement requirements.
	 *
	 * @param children the replacement requirements
	 * @param additionalChildren the additional children, which must be empty
	 * @return a copy with the supplied requirements
	 */
	@Nonnull
	@Override
	public RequireConstraint getCopyWithNewChildren(
		@Nonnull RequireConstraint[] children,
		@Nonnull Constraint<?>[] additionalChildren
	) {
		Assert.isPremiseValid(
			additionalChildren.length == 0,
			"The `textMatching` constraint takes no additional children."
		);
		return new QueryTelemetryTextMatching(children);
	}

	/**
	 * Checks the type and uniqueness by name of every child.
	 *
	 * @throws EvitaInvalidUsageException when a child is outside the text-matching options or repeats a name
	 */
	private void assertValidChildren() {
		final RequireConstraint[] children = getChildren();
		for (int i = 0; i < children.length; i++) {
			final RequireConstraint child = children[i];
			if (!(child instanceof QueryTelemetryTextMatchingRequireConstraint)) {
				throw new EvitaInvalidUsageException(
					"The `textMatching` constraint accepts only text-matching options as its children, " +
						"but `" + child + "` was passed."
				);
			}
			for (int j = 0; j < i; j++) {
				if (children[j].getName().equals(child.getName())) {
					throw new EvitaInvalidUsageException(
						"The `textMatching` constraint accepts each option at most once, " +
							"but `" + child.getName() + "` is present more than once."
					);
				}
			}
		}
	}
}
