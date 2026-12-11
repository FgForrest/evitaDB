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

package io.evitadb.externalApi.graphql.api.catalog.dataApi.builder.constraint;

import graphql.schema.GraphQLInputObjectField;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.descriptor.ConstraintDescriptor;
import io.evitadb.api.query.descriptor.ConstraintDescriptorProvider;
import io.evitadb.api.query.descriptor.ConstraintType;
import io.evitadb.api.query.require.DefaultAccompanyingPriceLists;
import io.evitadb.api.query.require.FacetCalculationRules;
import io.evitadb.api.query.require.FacetGroupsConjunction;
import io.evitadb.api.query.require.FacetGroupsDisjunction;
import io.evitadb.api.query.require.FacetGroupsExclusivity;
import io.evitadb.api.query.require.FacetGroupsNegation;
import io.evitadb.api.query.require.PriceType;
import io.evitadb.api.query.require.QueryTelemetryExplainMissingPrimaryKeys;
import io.evitadb.api.query.require.Require;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.externalApi.api.catalog.dataApi.builder.constraint.ConstraintSchemaBuilder;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.GenericDataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ManagedEntityTypePointer;
import io.evitadb.utils.Functions;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * Implementation of {@link GraphQLConstraintSchemaBuilder} for building require query tree starting from {@link io.evitadb.api.query.require.Require}.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
public class RequireConstraintSchemaBuilder extends GraphQLConstraintSchemaBuilder {

	/**
	 * Because most of the require constraints are resolved from client-defined output structure, we need only
	 * a few left-out constraints that cannot be resolved from the output structure because they usually change the whole Evita
	 * query behaviour.
	 *
	 * This list of allowed constraints is specific for full querying entities.
	 */
	private static final Set<Class<? extends Constraint<?>>> MAIN_QUERY_REQUIRE_ALLOWED_CONSTRAINTS = Set.of(
		FacetCalculationRules.class,
		FacetGroupsConjunction.class,
		FacetGroupsDisjunction.class,
		FacetGroupsNegation.class,
		FacetGroupsExclusivity.class,
		PriceType.class,
		DefaultAccompanyingPriceLists.class
	);

	/**
	 * Because most of the require constraints are resolved from client-defined output structure, we need only
	 * a few left-out constraints that cannot be resolved from the output structure because they usually change the whole Evita
	 * query behaviour.
	 *
	 * This list of allowed constraints is specific for listing entities.
	 */
	private static final Set<Class<? extends Constraint<?>>> MAIN_LIST_REQUIRE_ALLOWED_CONSTRAINTS = Set.of(
		PriceType.class,
		DefaultAccompanyingPriceLists.class
	);

	protected RequireConstraintSchemaBuilder(@Nonnull GraphQLConstraintSchemaBuildingContext sharedContext,
	                                         @Nonnull Map<ConstraintType, AtomicReference<? extends ConstraintSchemaBuilder<GraphQLConstraintSchemaBuildingContext, GraphQLInputType, GraphQLInputObjectType, GraphQLInputObjectField>>> additionalBuilders,
	                                         @Nonnull Set<Class<? extends Constraint<?>>> allowedConstraints) {
		super(
			sharedContext, additionalBuilders, allowedConstraints,
			// the GraphQL telemetry output has no field for the explained-entities record
			Set.of(QueryTelemetryExplainMissingPrimaryKeys.class)
		);
	}

	/**
	 * Creates schema builder for require container used in main full query. This require is limited because rest of requires
	 * are resolved from input fields.
	 */
	public static RequireConstraintSchemaBuilder forMainQueryRequire(@Nonnull GraphQLConstraintSchemaBuildingContext sharedContext,
	                                                                 @Nonnull AtomicReference<FilterConstraintSchemaBuilder> filterConstraintSchemaBuilder) {
		return new RequireConstraintSchemaBuilder(
			sharedContext,
			Map.of(ConstraintType.FILTER, filterConstraintSchemaBuilder),
			MAIN_QUERY_REQUIRE_ALLOWED_CONSTRAINTS
		);
	}

	/**
	 * Creates schema builder for require container used in main list query. This require is limited because rest of requires
	 * are resolved from input fields.
	 */
	public static RequireConstraintSchemaBuilder forMainListRequire(@Nonnull GraphQLConstraintSchemaBuildingContext sharedContext,
	                                                                @Nonnull AtomicReference<FilterConstraintSchemaBuilder> filterConstraintSchemaBuilder) {
		return new RequireConstraintSchemaBuilder(
			sharedContext,
			Map.of(ConstraintType.FILTER, filterConstraintSchemaBuilder),
			MAIN_LIST_REQUIRE_ALLOWED_CONSTRAINTS
		);
	}

	/**
	 * Creates schema builder for partial complementary require containers used in arguments.
	 */
	public static RequireConstraintSchemaBuilder forComplementaryRequire(@Nonnull GraphQLConstraintSchemaBuildingContext sharedContext,
	                                                                     @Nonnull AtomicReference<FilterConstraintSchemaBuilder> filterConstraintSchemaBuilder) {
		return new RequireConstraintSchemaBuilder(
			sharedContext,
			Map.of(ConstraintType.FILTER, filterConstraintSchemaBuilder),
			Set.of()
		);
	}

	@Nonnull
	public GraphQLInputType build(@Nonnull String rootEntityType) {
		return build(new GenericDataLocator(new ManagedEntityTypePointer(rootEntityType)));
	}

	@Nonnull
	@Override
	protected ConstraintType getConstraintType() {
		return ConstraintType.REQUIRE;
	}

	@Nonnull
	@Override
	protected ConstraintDescriptor getDefaultRootConstraintContainerDescriptor() {
		return ConstraintDescriptorProvider.getConstraint(Require.class);
	}

	@Nonnull
	@Override
	protected String getContainerObjectTypeName() {
		return "RequireContainer";
	}

	@Nonnull
	@Override
	protected Predicate<AttributeSchemaContract> getAttributeSchemaFilter() {
		return Functions.alwaysTrue();
	}
}
