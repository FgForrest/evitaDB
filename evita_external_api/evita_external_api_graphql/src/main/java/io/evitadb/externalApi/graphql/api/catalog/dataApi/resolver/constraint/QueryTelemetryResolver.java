/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

package io.evitadb.externalApi.graphql.api.catalog.dataApi.resolver.constraint;

import graphql.schema.SelectedField;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.descriptor.ConstraintDescriptorProvider;
import io.evitadb.api.query.require.QueryTelemetry;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ExtraResultsDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.QueryTelemetryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.resolver.SelectionSetAggregator;
import io.evitadb.externalApi.graphql.exception.GraphQLInvalidResponseUsageException;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.queryTelemetry;
import static io.evitadb.utils.CollectionUtils.createHashSet;

/**
 * Custom constraint resolver which resolves additional constraints from output fields defined by client, rather
 * than using main query.
 * Resolves {@link QueryTelemetry} from the `queryTelemetry` extra result field and its
 * {@link QueryTelemetryHeaderDescriptor#REQUIREMENTS} argument.
 *
 * The argument carries the value of the `queryTelemetry` constraint itself, so it is resolved by the generic
 * {@link RequireConstraintResolver} - the same path REST takes for `"queryTelemetry": {...}` - and a new part of the
 * profile needs no code here.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
public class QueryTelemetryResolver {

	/**
	 * Key of the `queryTelemetry` constraint. The argument is named differently from the constraint, so the key the
	 * argument value is resolved under has to be passed explicitly. `queryTelemetry` is a generic constraint without
	 * a classifier, so its key is its plain full name.
	 */
	private static final String QUERY_TELEMETRY_CONSTRAINT_KEY =
		ConstraintDescriptorProvider.getConstraint(QueryTelemetry.class).fullName();

	/**
	 * Entity type of the queried collection, which roots the data locator the argument value is resolved against.
	 */
	@Nonnull private final String entityType;
	/**
	 * Resolver of the argument value into the `queryTelemetry` constraint.
	 */
	@Nonnull private final RequireConstraintResolver requireConstraintResolver;

	/**
	 * Creates a resolver for a single queried collection.
	 *
	 * @param entitySchema              schema of the queried collection
	 * @param requireConstraintResolver resolver of the `requirements` argument value
	 */
	public QueryTelemetryResolver(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull RequireConstraintResolver requireConstraintResolver
	) {
		this.entityType = entitySchema.getName();
		this.requireConstraintResolver = requireConstraintResolver;
	}

	/**
	 * Resolves the `queryTelemetry` constraint from all occurrences of the `queryTelemetry` field in the extra
	 * results selection set.
	 *
	 * @param extraResultsSelectionSet aggregated selection set of the extra results
	 * @return the constraint, or empty if the telemetry is not selected at all
	 * @throws GraphQLInvalidResponseUsageException if several occurrences request different parts
	 */
	@Nonnull
	public Optional<RequireConstraint> resolve(@Nonnull SelectionSetAggregator extraResultsSelectionSet) {
		final List<SelectedField> queryTelemetryFields = extraResultsSelectionSet.getImmediateFields(
			ExtraResultsDescriptor.QUERY_TELEMETRY.name()
		);
		if (queryTelemetryFields.isEmpty()) {
			return Optional.empty();
		}

		final Set<RequireConstraint> requests = createHashSet(queryTelemetryFields.size());
		for (SelectedField queryTelemetryField : queryTelemetryFields) {
			requests.add(resolveQueryTelemetry(queryTelemetryField));
		}
		// a query carries a single `queryTelemetry` constraint, so aliases or fragments asking for different parts
		// cannot all be honoured - the rule the other parametrized extra results apply as well
		Assert.isTrue(
			requests.size() == 1,
			() -> new GraphQLInvalidResponseUsageException(
				"Query telemetry was requested with multiple different parameters. Only a single set of parameters " +
					"can be requested."
			)
		);
		return Optional.of(requests.iterator().next());
	}

	/**
	 * Resolves the `queryTelemetry` constraint requested by a single occurrence of the field.
	 *
	 * @param queryTelemetryField single occurrence of the `queryTelemetry` field
	 * @return the constraint, never null - an absent argument, or one that leaves every part out, still asks for
	 * the telemetry itself
	 */
	@Nonnull
	private RequireConstraint resolveQueryTelemetry(@Nonnull SelectedField queryTelemetryField) {
		final Object requirements = queryTelemetryField.getArguments().get(
			QueryTelemetryHeaderDescriptor.REQUIREMENTS.name()
		);
		if (requirements == null) {
			return queryTelemetry();
		}
		final RequireConstraint resolved = this.requireConstraintResolver.resolve(
			this.entityType,
			QUERY_TELEMETRY_CONSTRAINT_KEY,
			requirements
		);
		return resolved == null ? queryTelemetry() : resolved;
	}
}
