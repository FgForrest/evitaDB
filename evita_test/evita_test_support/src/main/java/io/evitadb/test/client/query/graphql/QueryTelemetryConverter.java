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

package io.evitadb.test.client.query.graphql;

import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.QueryTelemetry;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.GenericDataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ManagedEntityTypePointer;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.EntityExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ExtraResultsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.FormulaPlanDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.QueryTelemetryDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.QueryTelemetryMetricsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.RankingExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.TextMatchingExplanationDescriptor;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypePropertyDataTypeDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.FormulaPlanNodeDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.QueryTelemetryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.QueryTelemetryNodeDescriptor;
import io.evitadb.test.client.query.graphql.GraphQLOutputFieldsBuilder.Argument;
import io.evitadb.test.client.query.graphql.GraphQLOutputFieldsBuilder.ArgumentSupplier;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Converts {@link QueryTelemetry} into GraphQL output fields.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
public class QueryTelemetryConverter extends RequireConverter {

	public QueryTelemetryConverter(@Nonnull CatalogSchemaContract catalogSchema,
	                               @Nonnull Query query) {
		super(catalogSchema, query);
	}

	/**
	 * Adds the `queryTelemetry` field for the passed constraint to the extra results.
	 *
	 * @param extraResultsBuilder builder of the extra results object
	 * @param entityType          queried entity type, which roots the data locator of the `requirements` argument
	 * @param queryTelemetry      the constraint to convert, nothing is added when null
	 */
	public void convert(@Nonnull GraphQLOutputFieldsBuilder extraResultsBuilder,
	                    @Nonnull String entityType,
	                    @Nullable QueryTelemetry queryTelemetry) {
		if (queryTelemetry == null) {
			return;
		}

		// the parts of the profile travel in the `requirements` argument, whose value is the value of the constraint
		// itself; a bare `queryTelemetry()` needs no argument at all
		final ArgumentSupplier[] arguments = queryTelemetry.getChildren().length == 0
			? new ArgumentSupplier[0]
			: new ArgumentSupplier[]{
				(offset, multipleArguments) -> new Argument(
					QueryTelemetryHeaderDescriptor.REQUIREMENTS,
					offset,
					multipleArguments,
					convertRequireConstraint(
						new GenericDataLocator(new ManagedEntityTypePointer(entityType)),
						queryTelemetry
					).orElseThrow()
				)
			};
		// the plan is requested through the argument, but it still has to be selected to come back at all
		final boolean planRequested = queryTelemetry.isPlanRequested();

		extraResultsBuilder.addObjectField(
			ExtraResultsDescriptor.QUERY_TELEMETRY,
			telemetryBuilder -> {
				telemetryBuilder
					.addPrimitiveField(QueryTelemetryNodeDescriptor.LEVEL)
					.addPrimitiveField(QueryTelemetryDescriptor.OPERATION)
					.addPrimitiveField(QueryTelemetryDescriptor.START)
					.addPrimitiveField(QueryTelemetryDescriptor.ARGUMENTS)
					.addPrimitiveField(QueryTelemetryDescriptor.SPENT_TIME)
					.addPrimitiveField(QueryTelemetryDescriptor.FORMATTED_SPENT_TIME)
					.addPrimitiveField(QueryTelemetryDescriptor.SELF_TIME)
					.addPrimitiveField(QueryTelemetryDescriptor.FORMATTED_SELF_TIME)
					.addPrimitiveField(QueryTelemetryNodeDescriptor.STEPS_COUNT)
					.addPrimitiveField(QueryTelemetryDescriptor.STARTED_AT)
					.addObjectField(
						QueryTelemetryDescriptor.METRICS,
						metricsBuilder -> metricsBuilder
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.ESTIMATED_CARDINALITY)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.ACTUAL_CARDINALITY)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.ESTIMATED_COST)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.ACTUAL_COST)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.RECORDS_RETURNED)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.IO_FETCH_COUNT)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.IO_FETCHED_SIZE_BYTES)
							.addPrimitiveField(QueryTelemetryMetricsDescriptor.PREFETCHED)
					);
				if (planRequested) {
					telemetryBuilder.addObjectField(
						QueryTelemetryNodeDescriptor.PLAN,
						planBuilder -> planBuilder
							.addPrimitiveField(FormulaPlanNodeDescriptor.LEVEL)
							.addPrimitiveField(FormulaPlanDescriptor.ID)
							.addPrimitiveField(FormulaPlanDescriptor.REF_TO)
							.addPrimitiveField(FormulaPlanDescriptor.HASH)
							.addPrimitiveField(FormulaPlanDescriptor.DESCRIPTION)
							.addPrimitiveField(FormulaPlanDescriptor.ESTIMATED_COST)
							.addPrimitiveField(FormulaPlanDescriptor.ACTUAL_COST)
							.addPrimitiveField(FormulaPlanDescriptor.RESULT_COUNT)
							.addPrimitiveField(FormulaPlanNodeDescriptor.CHILDREN_COUNT)
					);
				}
				// like the plan, the record is requested through the argument but comes back only when selected; every
				// property is selected because the tests compare the whole record with the embedded query's
				if (queryTelemetry.getTextMatching() != null) {
					telemetryBuilder.addObjectField(
						QueryTelemetryDescriptor.TEXT_MATCHING,
						recordBuilder -> selectRecordFields(recordBuilder, TextMatchingExplanationDescriptor.THIS)
					);
				}
				if (queryTelemetry.isTextRankingRequested()) {
					telemetryBuilder.addObjectField(
						QueryTelemetryDescriptor.TEXT_RANKING,
						recordBuilder -> selectRecordFields(recordBuilder, RankingExplanationDescriptor.THIS)
					);
				}
				if (queryTelemetry.getExplainMissingPrimaryKeys() != null) {
					telemetryBuilder.addObjectField(
						QueryTelemetryDescriptor.EXPLAINED_ENTITIES,
						recordBuilder -> selectRecordFields(recordBuilder, EntityExplanationDescriptor.THIS)
					);
				}
			},
			arguments
		);
	}

	/**
	 * Selects every property of this fixed-depth record, following its shared object descriptors.
	 *
	 * @param fields builder for the current record object
	 * @param descriptor describes the fields of the object being selected
	 */
	private static void selectRecordFields(
		@Nonnull GraphQLOutputFieldsBuilder fields, @Nonnull ObjectDescriptor descriptor
	) {
		for (final PropertyDescriptor property : descriptor.staticProperties()) {
			if (property.type() instanceof TypePropertyDataTypeDescriptor reference) {
				fields.addObjectField(
					property,
					nested -> selectRecordFields(nested, (ObjectDescriptor) reference.typeReference())
				);
			} else {
				fields.addPrimitiveField(property);
			}
		}
	}
}
