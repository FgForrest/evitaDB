/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.externalApi.graphql.api.catalog.dataApi.builder;

import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLInputType;
import graphql.schema.GraphQLInterfaceType;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLOutputType;
import graphql.schema.PropertyDataFetcher;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.FilterGroupBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.OrderGroupBy;
import io.evitadb.api.query.require.HierarchyNode;
import io.evitadb.api.query.require.HierarchyStopAt;
import io.evitadb.api.query.require.QueryTelemetry;
import io.evitadb.api.query.require.Spacing;
import io.evitadb.api.requestResponse.extraResult.ReferenceSummary.RequestImpact;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.dataType.Scope;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.DataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.EntityDataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ExternalEntityTypePointer;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.GenericDataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.HierarchyDataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.ManagedEntityTypePointer;
import io.evitadb.externalApi.api.catalog.dataApi.constraint.SegmentDataLocator;
import io.evitadb.externalApi.api.catalog.dataApi.model.DataChunkDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.EntityDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.EntityRecordPageDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.EntityRecordStripDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.RecordPageDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.RecordStripDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.ResponseDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.AttributeHistogramDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.EntityExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.EntityExplanationDescriptor.*;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ExtraResultsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.FacetSummaryDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.FacetSummaryDescriptor.FacetGroupStatisticsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.HierarchyDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.HistogramDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.HistogramDescriptor.BucketDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.QueryTelemetryMetricsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.RankingExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.RankingExplanationDescriptor.*;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ReferenceSummaryDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ReferenceSummaryDescriptor.EntityFacetStatisticsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ReferenceSummaryDescriptor.FacetRequestImpactDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ReferenceSummaryDescriptor.FacetStatisticsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ReferenceSummaryDescriptor.HistogramStatisticsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.ReferenceSummaryDescriptor.ReferenceGroupStatisticsDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.TextMatchingExplanationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.extraResult.TextMatchingExplanationDescriptor.*;
import io.evitadb.externalApi.api.model.ObjectDescriptor;
import io.evitadb.externalApi.graphql.api.builder.BuiltFieldDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.builder.CatalogGraphQLSchemaBuildingContext;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.builder.constraint.FilterConstraintSchemaBuilder;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.builder.constraint.GraphQLConstraintSchemaBuildingContext;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.builder.constraint.OrderConstraintSchemaBuilder;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.builder.constraint.RequireConstraintSchemaBuilder;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.builder.extraResult.ReferenceHistogramObjectBuilder;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.BucketsFieldHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.PaginatedListFieldHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.RecordPageFieldHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.RecordStripFieldHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.*;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.model.extraResult.HierarchyParentsHeaderDescriptor.HierarchyParentsSiblingsSpecification;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.resolver.dataFetcher.RecordPageDataFetcher;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.resolver.dataFetcher.RecordStripDataFetcher;
import io.evitadb.externalApi.graphql.api.catalog.dataApi.resolver.dataFetcher.extraResult.*;
import io.evitadb.externalApi.graphql.api.model.ObjectDescriptorToGraphQLInputObjectTransformer;
import io.evitadb.externalApi.graphql.api.model.ObjectDescriptorToGraphQLInterfaceTransformer;
import io.evitadb.externalApi.graphql.api.model.ObjectDescriptorToGraphQLObjectTransformer;
import io.evitadb.externalApi.graphql.api.model.PropertyDescriptorToGraphQLArgumentTransformer;
import io.evitadb.externalApi.graphql.api.model.PropertyDescriptorToGraphQLFieldTransformer;
import io.evitadb.externalApi.graphql.api.model.PropertyDescriptorToGraphQLInputFieldTransformer;
import io.evitadb.externalApi.graphql.api.resolver.dataFetcher.HelperInterfaceTypeResolver;
import io.evitadb.externalApi.graphql.exception.GraphQLSchemaBuildingError;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static graphql.schema.GraphQLFieldDefinition.newFieldDefinition;
import static graphql.schema.GraphQLList.list;
import static graphql.schema.GraphQLNonNull.nonNull;
import static graphql.schema.GraphQLTypeReference.typeRef;
import static io.evitadb.externalApi.api.ExternalApiNamingConventions.PROPERTY_NAME_NAMING_CONVENTION;

/**
 * Builds schema object representing {@link io.evitadb.api.requestResponse.EvitaResponse} with entities and extra results.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
public class FullResponseObjectBuilder {

	private static final PropertyDataFetcher<Integer> REQUEST_IMPACT_DIFFERENCE_DATA_FETCHER = PropertyDataFetcher.fetching(RequestImpact::difference);
	private static final PropertyDataFetcher<Integer> REQUEST_IMPACT_MATCH_COUNT_DATA_FETCHER = PropertyDataFetcher.fetching(RequestImpact::matchCount);
	private static final PropertyDataFetcher<Boolean> REQUEST_IMPACT_HAS_SENSE_DATA_FETCHER = PropertyDataFetcher.fetching(RequestImpact::hasSense);

	@Nonnull private final CatalogGraphQLSchemaBuildingContext buildingContext;
	@Nonnull private final PropertyDescriptorToGraphQLArgumentTransformer argumentBuilderTransformer;
	@Nonnull private final ObjectDescriptorToGraphQLObjectTransformer objectBuilderTransformer;
	@Nonnull private final ObjectDescriptorToGraphQLInterfaceTransformer interfaceBuilderTransformer;
	@Nonnull private final ObjectDescriptorToGraphQLInputObjectTransformer inputObjectBuilderTransformer;
	@Nonnull private final PropertyDescriptorToGraphQLFieldTransformer fieldBuilderTransformer;
	@Nonnull private final PropertyDescriptorToGraphQLInputFieldTransformer inputFieldBuilderTransformer;
	@Nonnull private final FilterConstraintSchemaBuilder filterConstraintSchemaBuilder;
	@Nonnull private final OrderConstraintSchemaBuilder orderConstraintSchemaBuilder;
	@Nonnull private final RequireConstraintSchemaBuilder complementaryRequireConstraintSchemaBuilder;
	@Nonnull private final ReferenceHistogramObjectBuilder referenceHistogramObjectBuilder;

	public FullResponseObjectBuilder(
		@Nonnull CatalogGraphQLSchemaBuildingContext buildingContext,
		@Nonnull PropertyDescriptorToGraphQLArgumentTransformer argumentBuilderTransformer,
		@Nonnull ObjectDescriptorToGraphQLObjectTransformer objectBuilderTransformer,
		@Nonnull ObjectDescriptorToGraphQLInterfaceTransformer interfaceBuilderTransformer,
		@Nonnull ObjectDescriptorToGraphQLInputObjectTransformer inputObjectBuilderTransformer,
		@Nonnull PropertyDescriptorToGraphQLFieldTransformer fieldBuilderTransformer,
		@Nonnull PropertyDescriptorToGraphQLInputFieldTransformer inputFieldBuilderTransformer,
		@Nonnull GraphQLConstraintSchemaBuildingContext constraintSchemaBuildingContext,
		@Nonnull FilterConstraintSchemaBuilder filterConstraintSchemaBuilder,
		@Nonnull OrderConstraintSchemaBuilder orderConstraintSchemaBuilder
	) {
		this.buildingContext = buildingContext;
		this.argumentBuilderTransformer = argumentBuilderTransformer;
		this.objectBuilderTransformer = objectBuilderTransformer;
		this.interfaceBuilderTransformer = interfaceBuilderTransformer;
		this.inputObjectBuilderTransformer = inputObjectBuilderTransformer;
		this.fieldBuilderTransformer = fieldBuilderTransformer;
		this.inputFieldBuilderTransformer = inputFieldBuilderTransformer;
		this.filterConstraintSchemaBuilder = filterConstraintSchemaBuilder;
		this.orderConstraintSchemaBuilder = orderConstraintSchemaBuilder;
		this.complementaryRequireConstraintSchemaBuilder = RequireConstraintSchemaBuilder.forComplementaryRequire(
			constraintSchemaBuildingContext,
			new AtomicReference<>(filterConstraintSchemaBuilder)
		);
		this.referenceHistogramObjectBuilder = new ReferenceHistogramObjectBuilder(
			buildingContext,
			objectBuilderTransformer,
			fieldBuilderTransformer,
			argumentBuilderTransformer
		);
	}

	/** Registers response types shared by the catalog collections. */
	public void buildCommonTypes() {
		final GraphQLInterfaceType recordPageInterface = RecordPageDescriptor.THIS_INTERFACE.to(this.interfaceBuilderTransformer)
			.build();
		this.buildingContext.registerType(recordPageInterface);
		this.buildingContext.registerTypeResolver(recordPageInterface, HelperInterfaceTypeResolver.getInstance());

		final GraphQLInterfaceType recordStripInterface = RecordStripDescriptor.THIS_INTERFACE.to(this.interfaceBuilderTransformer)
			.build();
		this.buildingContext.registerType(recordStripInterface);
		this.buildingContext.registerTypeResolver(recordStripInterface, HelperInterfaceTypeResolver.getInstance());

		this.buildingContext.registerType(BucketDescriptor.THIS.to(this.objectBuilderTransformer).build());

		// register the shared `Histogram` interface first so that the concrete BaseHistogram and
		// per-reference-entity-type histograms can implement it. The transformer emits the four
		// base fields from the descriptor's static properties; we then override just `buckets` to
		// attach the `requestedCount` / `behavior` arguments so implementing types (which declare
		// the same arguments) satisfy GraphQL's "field signature must match interface" rule.
		final GraphQLInterfaceType histogramInterface = HistogramDescriptor.THIS_INTERFACE
			.to(this.interfaceBuilderTransformer)
			.field(buildHistogramBucketsField())
			.build();
		this.buildingContext.registerType(histogramInterface);
		this.buildingContext.registerTypeResolver(histogramInterface, HelperInterfaceTypeResolver.getInstance());

		this.buildingContext.registerType(buildHistogramObject());
		this.buildingContext.registerType(buildFacetRequestImpactObject());

		// the metrics object has to be registered before the telemetry node that references it; both are static
		// (identical for every entity type and catalog), so a single shared instance serves the whole schema
		this.buildingContext.registerType(
			QueryTelemetryMetricsDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
		this.buildingContext.registerType(
			FormulaPlanNodeDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
		for (final ObjectDescriptor descriptor : List.of(
			SearchGroupDescriptor.THIS,
			SearchPlaceDescriptor.THIS,
			WordPartDescriptor.THIS,
			WordVariantDescriptor.THIS,
			TermLiftDescriptor.THIS,
			TermExpansionDescriptor.THIS,
			OmittedTermsDescriptor.THIS,
			CapOutcomeDescriptor.THIS,
			FirstCutDescriptor.THIS,
			LiftingWorkDescriptor.THIS,
			BudgetPassDescriptor.THIS,
			WordInGroupDescriptor.THIS,
			QueryWordDescriptor.THIS,
			SearchPreparationDescriptor.THIS,
			TextSearchDescriptor.THIS,
			TextMatchingExplanationDescriptor.THIS
		)) {
			this.buildingContext.registerType(descriptor.to(this.objectBuilderTransformer).build());
		}
		for (final ObjectDescriptor descriptor : List.of(
			RankingSegmentDescriptor.THIS,
			PolicyPlaceDescriptor.THIS,
			TextPolicyDescriptor.THIS,
			RankingStepDescriptor.THIS,
			RankingOrderingDescriptor.THIS,
			AttributePositionDescriptor.THIS,
			WordMatchDescriptor.THIS,
			TextQualityDescriptor.THIS,
			PlaceTermDescriptor.THIS,
			PlaceStrengthDescriptor.THIS,
			SourceStrengthDescriptor.THIS,
			TextStrengthDescriptor.THIS,
			TextRankDescriptor.THIS,
			RankingEntityDescriptor.THIS,
			RankingExplanationDescriptor.THIS
		)) {
			this.buildingContext.registerType(descriptor.to(this.objectBuilderTransformer).build());
		}
		for (final ObjectDescriptor descriptor : List.of(
			TextPlaceDescriptor.THIS,
			PlaceTextDescriptor.THIS,
			OmittedTargetsDescriptor.THIS,
			CutTermDescriptor.THIS,
			SourceWordDescriptor.THIS,
			TextSourceDescriptor.THIS,
			NotTakenByDescriptor.THIS,
			TextScoreDescriptor.THIS,
			LastOnPageDescriptor.THIS,
			OrderingRankDescriptor.THIS,
			ExcludingConstraintDescriptor.THIS,
			ExplainedEntityDescriptor.THIS,
			EntityExplanationDescriptor.THIS
		)) {
			this.buildingContext.registerType(descriptor.to(this.objectBuilderTransformer).build());
		}
		this.buildingContext.registerType(
			QueryTelemetryNodeDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
	}

	@Nonnull
	public GraphQLObjectType build(@Nonnull EntitySchemaContract entitySchema) {
		final String objectName = ResponseDescriptor.THIS.name(entitySchema);

		final GraphQLObjectType.Builder responseObjectBuilder = ResponseDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		final List<BuiltFieldDescriptor> responseFields = new LinkedList<>();

		responseFields.add(buildRecordPageField(entitySchema));
		responseFields.add(buildRecordStripField(entitySchema));
		buildExtraResultsField(entitySchema).ifPresent(responseFields::add);

		responseFields.forEach(responseField ->
			this.buildingContext.registerFieldToObject(
				objectName,
				responseObjectBuilder,
				responseField
			)
		);

		return responseObjectBuilder.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildRecordPageField(@Nonnull EntitySchemaContract entitySchema) {
		final GraphQLObjectType recordPageObject = buildRecordPageObject(entitySchema);

		final GraphQLInputType spacingConstraint = this.complementaryRequireConstraintSchemaBuilder.build(
			new SegmentDataLocator(new ManagedEntityTypePointer(entitySchema.getName())),
			Spacing.class
		);

		final GraphQLFieldDefinition recordPageField = ResponseDescriptor.RECORD_PAGE
			.to(this.fieldBuilderTransformer)
			.type(recordPageObject)
			.argument(PaginatedListFieldHeaderDescriptor.NUMBER.to(this.argumentBuilderTransformer))
			.argument(PaginatedListFieldHeaderDescriptor.SIZE.to(this.argumentBuilderTransformer))
			.argument(RecordPageFieldHeaderDescriptor.SPACING
				.to(this.argumentBuilderTransformer)
				.type(spacingConstraint))
			.build();

		return new BuiltFieldDescriptor(
			recordPageField,
			RecordPageDataFetcher.getInstance()
		);
	}

	@Nonnull
	private GraphQLObjectType buildRecordPageObject(@Nonnull EntitySchemaContract entitySchema) {
		final String objectName = EntityRecordPageDescriptor.THIS.name(entitySchema);

		return EntityRecordPageDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName)
			.description(EntityRecordPageDescriptor.THIS.description(entitySchema))
			.field(DataChunkDescriptor.DATA
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(typeRef(EntityDescriptor.THIS.name(entitySchema)))))))
			.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildRecordStripField(@Nonnull EntitySchemaContract entitySchema) {
		final GraphQLObjectType recordStripObject = buildRecordStripObject(entitySchema);

		final GraphQLFieldDefinition recordStripField = ResponseDescriptor.RECORD_STRIP
			.to(this.fieldBuilderTransformer)
			.type(recordStripObject)
			.argument(RecordStripFieldHeaderDescriptor.OFFSET.to(this.argumentBuilderTransformer))
			.argument(RecordStripFieldHeaderDescriptor.LIMIT.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			recordStripField,
			RecordStripDataFetcher.getInstance()
		);
	}

	@Nonnull
	private GraphQLObjectType buildRecordStripObject(@Nonnull EntitySchemaContract entitySchema) {
		final String objectName = EntityRecordStripDescriptor.THIS.name(entitySchema);

		return EntityRecordStripDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName)
			.description(EntityRecordStripDescriptor.THIS.description(entitySchema))
			.field(DataChunkDescriptor.DATA
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(typeRef(EntityDescriptor.THIS.name(entitySchema)))))))
			.build();
	}

	@Nonnull
	private Optional<BuiltFieldDescriptor> buildExtraResultsField(@Nonnull EntitySchemaContract entitySchema) {
		final Optional<GraphQLObjectType> extraResultsObject = buildExtraResultsObject(entitySchema);
		if (extraResultsObject.isEmpty()) {
			return Optional.empty();
		}

		final GraphQLFieldDefinition extraResultsField = ResponseDescriptor.EXTRA_RESULTS
			.to(this.fieldBuilderTransformer)
			.type(nonNull(extraResultsObject.get()))
			.build();

		return Optional.of(new BuiltFieldDescriptor(
			extraResultsField,
			ExtraResultsDataFetcher.getInstance()
		));
	}

	@Nonnull
	private Optional<GraphQLObjectType> buildExtraResultsObject(@Nonnull EntitySchemaContract entitySchema) {
		final String objectName = ExtraResultsDescriptor.THIS.name(entitySchema);

		final GraphQLObjectType.Builder extraResultsObjectBuilder = ExtraResultsDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		final List<BuiltFieldDescriptor> extraResultFields = new ArrayList<>(10);

		buildAttributeHistogramField(entitySchema).ifPresent(extraResultFields::add);
		buildPriceHistogramField(entitySchema).ifPresent(extraResultFields::add);
		buildReferenceSummaryField(entitySchema).ifPresent(extraResultFields::add);
		buildFacetSummaryField(entitySchema).ifPresent(extraResultFields::add);
		buildHierarchyField(entitySchema).ifPresent(extraResultFields::add);
		if (!extraResultFields.isEmpty()) {
			// add inScope only for fields that operate on user data
			extraResultFields.add(buildExtraResultsInScopeField(entitySchema, extraResultFields));
		}
		extraResultFields.add(buildQueryTelemetryField(entitySchema));

		extraResultFields.forEach(extraResultField ->
			this.buildingContext.registerFieldToObject(
				objectName,
				extraResultsObjectBuilder,
				extraResultField
			)
		);
		return Optional.of(extraResultsObjectBuilder.build());
	}

	@Nonnull
	private BuiltFieldDescriptor buildExtraResultsInScopeField(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull List<BuiltFieldDescriptor> extraResultFields
	) {
		final GraphQLObjectType inScopeObject = buildExtraResultsInScopeObject(entitySchema, extraResultFields);

		final GraphQLFieldDefinition inScopeField = GraphQLExtraResultsDescriptor.IN_SCOPE.to(this.fieldBuilderTransformer)
			.type(nonNull(inScopeObject))
			.argument(InScopeHeaderDescriptor.SCOPE.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			inScopeField,
			InScopeDataFetcher.getInstance()
		);
	}

	@Nonnull
	private GraphQLObjectType buildExtraResultsInScopeObject(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull List<BuiltFieldDescriptor> extraResultFields
	) {
		final String objectName = InScopeDescriptor.THIS.name(entitySchema);

		final GraphQLObjectType.Builder inScopeObjectBuilder = InScopeDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		extraResultFields.forEach(extraResultField ->
			this.buildingContext.registerFieldToObject(
				objectName,
				inScopeObjectBuilder,
				extraResultField
			)
		);

		return inScopeObjectBuilder.build();
	}

	@Nonnull
	private Optional<BuiltFieldDescriptor> buildAttributeHistogramField(@Nonnull EntitySchemaContract entitySchema) {
		final Optional<GraphQLObjectType> attributeHistogramObject = buildAttributeHistogramObject(entitySchema);
		if (attributeHistogramObject.isEmpty()) {
			return Optional.empty();
		}

		final GraphQLFieldDefinition attributeHistogramField = ExtraResultsDescriptor.ATTRIBUTE_HISTOGRAM
			.to(this.fieldBuilderTransformer)
			.type(attributeHistogramObject.get())
			.build();

		return Optional.of(new BuiltFieldDescriptor(
			attributeHistogramField,
			AttributeHistogramDataFetcher.getInstance()
		));
	}

	@Nonnull
	private Optional<GraphQLObjectType> buildAttributeHistogramObject(@Nonnull EntitySchemaContract entitySchema) {
		final List<EntityAttributeSchemaContract> attributeSchemas = entitySchema
			.getAttributes()
			.values()
			.stream()
			.filter(attributeSchema -> attributeSchema.isFilterableInAnyScope() &&
				Number.class.isAssignableFrom(attributeSchema.getPlainType()))
			.toList();

		if (attributeSchemas.isEmpty()) {
			return Optional.empty();
		}

		final String objectName = AttributeHistogramDescriptor.THIS.name(entitySchema);
		final GraphQLObjectType.Builder attributeHistogramsObjectBuilder = AttributeHistogramDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);
		attributeSchemas.forEach(attributeSchema -> {
			final BuiltFieldDescriptor fieldForSingleAttribute = buildAttributeHistogramForSingleAttributeField(attributeSchema);
			this.buildingContext.registerFieldToObject(
				objectName,
				attributeHistogramsObjectBuilder,
				fieldForSingleAttribute
			);
		});

		return Optional.of(attributeHistogramsObjectBuilder.build());
	}

	@Nonnull
	private static BuiltFieldDescriptor buildAttributeHistogramForSingleAttributeField(
		@Nonnull AttributeSchemaContract attributeSchema
	) {
		final GraphQLFieldDefinition attributeFieldForSingleAttribute = newFieldDefinition()
			.name(attributeSchema.getNameVariant(PROPERTY_NAME_NAMING_CONVENTION))
			.type(typeRef(HistogramDescriptor.THIS.name()))
			.build();
		return new BuiltFieldDescriptor(
			attributeFieldForSingleAttribute,
			new AttributeHistogramForSingleAttributeDataFetcher(attributeSchema)
		);
	}

	@Nonnull
	private Optional<BuiltFieldDescriptor> buildPriceHistogramField(@Nonnull EntitySchemaContract entitySchema) {
		if (entitySchema.getCurrencies().isEmpty()) {
			return Optional.empty();
		}

		return Optional.of(new BuiltFieldDescriptor(
			ExtraResultsDescriptor.PRICE_HISTOGRAM.to(this.fieldBuilderTransformer).build(),
			PriceHistogramDataFetcher.getInstance()
		));
	}

	@Nonnull
	private Optional<BuiltFieldDescriptor> buildReferenceSummaryField(@Nonnull EntitySchemaContract entitySchema) {
		final Optional<GraphQLObjectType> referenceSummaryObject = buildReferenceSummaryObject(entitySchema);
		if (referenceSummaryObject.isEmpty()) {
			return Optional.empty();
		}

		final GraphQLFieldDefinition referenceSummaryField = ExtraResultsDescriptor.REFERENCE_SUMMARY
			.to(this.fieldBuilderTransformer)
			.type(referenceSummaryObject.get())
			.build();

		return Optional.of(new BuiltFieldDescriptor(
			referenceSummaryField,
			ReferenceSummaryDataFetcher.getInstance()
		));
	}

	@Nonnull
	private Optional<GraphQLObjectType> buildReferenceSummaryObject(@Nonnull EntitySchemaContract entitySchema) {
		final List<ReferenceSchemaContract> referenceSchemas = entitySchema
			.getReferences()
			.values()
			.stream()
			.filter(ref -> ref.isFacetedInAnyScope() || ref.isBucketedInAnyScope())
			.toList();

		if (referenceSchemas.isEmpty()) {
			return Optional.empty();
		}

		final String objectName = ReferenceSummaryDescriptor.THIS.name(entitySchema);

		final GraphQLObjectType.Builder referenceSummaryObjectBuilder = ReferenceSummaryDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);


		referenceSchemas.forEach(referenceSchema -> {
			final BuiltFieldDescriptor referenceGroupStatisticsField = buildReferenceGroupStatisticsField(
				entitySchema,
				referenceSchema
			);

			this.buildingContext.registerFieldToObject(
				objectName,
				referenceSummaryObjectBuilder,
				referenceGroupStatisticsField
			);
		});

		return Optional.of(referenceSummaryObjectBuilder.build());
	}

	@Nonnull
	private BuiltFieldDescriptor buildReferenceGroupStatisticsField(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		final GraphQLObjectType referenceGroupStatisticsObject = buildReferenceGroupStatisticsObject(
			entitySchema,
			referenceSchema
		);

		final boolean isGrouped = referenceSchema.getReferencedGroupType() != null;

		final GraphQLFieldDefinition.Builder referenceGroupStatisticsFieldBuilder = newFieldDefinition()
			.name(referenceSchema.getNameVariant(PROPERTY_NAME_NAMING_CONVENTION));
		if (isGrouped) {
			referenceGroupStatisticsFieldBuilder.type(list(nonNull(referenceGroupStatisticsObject)));
		} else {
			// if there is no group type, then the result will always be a single virtual group covering all facet statistics
			referenceGroupStatisticsFieldBuilder.type(referenceGroupStatisticsObject);
		}

		if (referenceSchema.getReferencedGroupType() != null) {
			final DataLocator groupEntityDataLocator = new EntityDataLocator(
				referenceSchema.isReferencedGroupTypeManaged()
					? new ManagedEntityTypePointer(referenceSchema.getReferencedGroupType())
					: new ExternalEntityTypePointer(referenceSchema.getReferencedGroupType())
			);
			final GraphQLInputType filterGroupByConstraint = this.filterConstraintSchemaBuilder.build(groupEntityDataLocator, FilterGroupBy.class);
			final GraphQLInputType orderGroupByConstraint = this.orderConstraintSchemaBuilder.build(groupEntityDataLocator, OrderGroupBy.class);

			referenceGroupStatisticsFieldBuilder
				.argument(
					ReferenceGroupStatisticsHeaderDescriptor.FILTER_GROUP_BY
						.to(this.argumentBuilderTransformer)
						.type(filterGroupByConstraint)
				)
				.argument(
					ReferenceGroupStatisticsHeaderDescriptor.ORDER_GROUP_BY
						.to(this.argumentBuilderTransformer)
						.type(orderGroupByConstraint)
				);
		}

		return new BuiltFieldDescriptor(
			referenceGroupStatisticsFieldBuilder.build(),
			isGrouped ? new ReferenceGroupStatisticsDataFetcher(referenceSchema) : new NonGroupedReferenceGroupStatisticsDataFetcher(referenceSchema)
		);
	}

	@Nonnull
	private GraphQLObjectType buildReferenceGroupStatisticsObject(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		final String objectName = ReferenceGroupStatisticsDescriptor.THIS.name(entitySchema, referenceSchema);

		final GraphQLObjectType.Builder referenceGroupStatisticsBuilder = ReferenceGroupStatisticsDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		if (referenceSchema.getReferencedGroupType() != null) {
			this.buildingContext.registerFieldToObject(
				objectName,
				referenceGroupStatisticsBuilder,
				buildReferenceGroupEntityField(referenceSchema)
			);
		}

		this.buildingContext.registerFieldToObject(
			objectName,
			referenceGroupStatisticsBuilder,
			buildFacetStatisticsField(entitySchema, referenceSchema, true)
		);

		// register the histogram statistics wrapper field (if any histogram indexes are defined)
		final Set<String> histogramIndexNames = collectHistogramIndexNames(referenceSchema);
		if (!histogramIndexNames.isEmpty()) {
			this.buildingContext.registerFieldToObject(
				objectName,
				referenceGroupStatisticsBuilder,
				buildHistogramStatisticsField(entitySchema, referenceSchema, histogramIndexNames)
			);
		}

		return referenceGroupStatisticsBuilder.build();
	}

	/**
	 * Collects unique histogram index names defined on the reference schema across all scopes.
	 */
	@Nonnull
	private static Set<String> collectHistogramIndexNames(@Nonnull ReferenceSchemaContract referenceSchema) {
		final Set<String> histogramIndexNames = new LinkedHashSet<>();
		for (Scope scope : Scope.values()) {
			if (referenceSchema.isBucketedInScope(scope)) {
				histogramIndexNames.addAll(referenceSchema.getHistogramIndexDefinitions(scope).keySet());
			}
		}
		return histogramIndexNames;
	}

	/**
	 * Builds the `histogramStatistics` wrapper field on the reference group statistics object. The wrapper is a
	 * dynamically-generated type with one field per histogram index name, each typed as the common `Histogram`.
	 * The data fetcher passes through the parent {@link io.evitadb.api.requestResponse.extraResult.ReferenceSummary.ReferenceGroupStatistics}
	 * so child field fetchers can extract the named histograms from it.
	 */
	@Nonnull
	private BuiltFieldDescriptor buildHistogramStatisticsField(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Set<String> histogramIndexNames
	) {
		final GraphQLObjectType wrapperType = buildHistogramStatisticsWrapperObject(
			entitySchema, referenceSchema, histogramIndexNames
		);

		final GraphQLFieldDefinition field = ReferenceGroupStatisticsDescriptor.HISTOGRAM_STATISTICS
			.to(this.fieldBuilderTransformer)
			.type(wrapperType)
			.build();
		return new BuiltFieldDescriptor(
			field,
			HistogramStatisticsWrapperDataFetcher.getInstance()
		);
	}

	/**
	 * Builds the dynamic wrapper object type that exposes one field per named histogram index. Each
	 * index field is typed as the per-referenced-entity-type `{EntityType}Histogram` concrete type
	 * produced by {@link ReferenceHistogramObjectBuilder}, so that anchor referenced entity fields
	 * are exposed with the correct entity type.
	 */
	@Nonnull
	private GraphQLObjectType buildHistogramStatisticsWrapperObject(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Set<String> histogramIndexNames
	) {
		final String objectName = HistogramStatisticsDescriptor.THIS.name(entitySchema, referenceSchema);

		final GraphQLObjectType.Builder wrapperBuilder = HistogramStatisticsDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		// trigger/ensure the per-referenced-entity-type histogram concrete type is built and cached
		final GraphQLObjectType referenceHistogramType =
			this.referenceHistogramObjectBuilder.getOrBuild(referenceSchema);

		for (String indexName : histogramIndexNames) {
			final GraphQLFieldDefinition indexField = newFieldDefinition()
				.name(indexName)
				.type(typeRef(referenceHistogramType.getName()))
				.build();
			this.buildingContext.registerFieldToObject(
				objectName,
				wrapperBuilder,
				new BuiltFieldDescriptor(indexField, new HistogramStatisticsDataFetcher(indexName))
			);
		}

		return wrapperBuilder.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildReferenceGroupEntityField(@Nonnull ReferenceSchemaContract referenceSchema) {
		final EntitySchemaContract groupEntitySchema = referenceSchema.isReferencedGroupTypeManaged() ?
			Optional.ofNullable(referenceSchema.getReferencedGroupType())
				.map(groupType -> this.buildingContext
					.getSchema()
					.getEntitySchemaOrThrowException(groupType))
				.orElse(null) :
			null;

		final GraphQLOutputType groupEntityObject = buildReferencedEntityObject(groupEntitySchema);

		final GraphQLFieldDefinition groupEntityField = ReferenceGroupStatisticsDescriptor.GROUP_ENTITY
			.to(this.fieldBuilderTransformer)
			.type(groupEntityObject)
			.build();

		return new BuiltFieldDescriptor(groupEntityField, null);
	}

	// TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	@Nonnull
	private Optional<BuiltFieldDescriptor> buildFacetSummaryField(@Nonnull EntitySchemaContract entitySchema) {
		final Optional<GraphQLObjectType> facetSummaryObject = buildFacetSummaryObject(entitySchema);
		if (facetSummaryObject.isEmpty()) {
			return Optional.empty();
		}

		final GraphQLFieldDefinition facetSummaryField = ExtraResultsDescriptor.FACET_SUMMARY
			.to(this.fieldBuilderTransformer)
			.type(facetSummaryObject.get())
			.build();

		return Optional.of(new BuiltFieldDescriptor(
			facetSummaryField,
			FacetSummaryDataFetcher.getInstance()
		));
	}

	// TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	@Nonnull
	private Optional<GraphQLObjectType> buildFacetSummaryObject(@Nonnull EntitySchemaContract entitySchema) {
		final List<ReferenceSchemaContract> referenceSchemas = entitySchema
			.getReferences()
			.values()
			.stream()
			.filter(ReferenceSchemaContract::isFacetedInAnyScope)
			.toList();

		if (referenceSchemas.isEmpty()) {
			return Optional.empty();
		}

		final String objectName = FacetSummaryDescriptor.THIS.name(entitySchema);

		final GraphQLObjectType.Builder facetSummaryObjectBuilder = FacetSummaryDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);


		referenceSchemas.forEach(referenceSchema -> {
			final BuiltFieldDescriptor facetGroupStatisticsField = buildFacetGroupStatisticsField(
				entitySchema,
				referenceSchema
			);

			this.buildingContext.registerFieldToObject(
				objectName,
				facetSummaryObjectBuilder,
				facetGroupStatisticsField
			);
		});

		return Optional.of(facetSummaryObjectBuilder.build());
	}

	// TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	@Nonnull
	private BuiltFieldDescriptor buildFacetGroupStatisticsField(@Nonnull EntitySchemaContract entitySchema,
	                                                            @Nonnull ReferenceSchemaContract referenceSchema) {
		final GraphQLObjectType facetGroupStatisticsObject = buildFacetGroupStatisticsObject(
			entitySchema,
			referenceSchema
		);

		final boolean isGrouped = referenceSchema.getReferencedGroupType() != null;

		final GraphQLFieldDefinition.Builder facetGroupStatisticsFieldBuilder = newFieldDefinition()
			.name(referenceSchema.getNameVariant(PROPERTY_NAME_NAMING_CONVENTION));
		if (isGrouped) {
			facetGroupStatisticsFieldBuilder.type(list(nonNull(facetGroupStatisticsObject)));
		} else {
			// if there is no group type, then the result will always be a single virtual group covering all facet statistics
			facetGroupStatisticsFieldBuilder.type(facetGroupStatisticsObject);
		}

		if (referenceSchema.getReferencedGroupType() != null) {
			final DataLocator groupEntityDataLocator = new EntityDataLocator(
				referenceSchema.isReferencedGroupTypeManaged()
					? new ManagedEntityTypePointer(referenceSchema.getReferencedGroupType())
					: new ExternalEntityTypePointer(referenceSchema.getReferencedGroupType())
			);
			final GraphQLInputType filterGroupByConstraint = this.filterConstraintSchemaBuilder.build(groupEntityDataLocator, FilterGroupBy.class);
			final GraphQLInputType orderGroupByConstraint = this.orderConstraintSchemaBuilder.build(groupEntityDataLocator, OrderGroupBy.class);

			facetGroupStatisticsFieldBuilder
				.argument(ReferenceGroupStatisticsHeaderDescriptor.FILTER_GROUP_BY
					.to(this.argumentBuilderTransformer)
					.type(filterGroupByConstraint))
				.argument(ReferenceGroupStatisticsHeaderDescriptor.ORDER_GROUP_BY
					.to(this.argumentBuilderTransformer)
					.type(orderGroupByConstraint));
		}

		return new BuiltFieldDescriptor(
			facetGroupStatisticsFieldBuilder.build(),
			isGrouped ? new ReferenceGroupStatisticsDataFetcher(referenceSchema) : new NonGroupedReferenceGroupStatisticsDataFetcher(referenceSchema)
		);
	}

	// TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	@Nonnull
	private GraphQLObjectType buildFacetGroupStatisticsObject(@Nonnull EntitySchemaContract entitySchema,
	                                                          @Nonnull ReferenceSchemaContract referenceSchema) {
		final String objectName = FacetGroupStatisticsDescriptor.THIS.name(entitySchema, referenceSchema);

		final GraphQLObjectType.Builder facetGroupStatisticsBuilder = FacetGroupStatisticsDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		if (referenceSchema.getReferencedGroupType() != null) {
			this.buildingContext.registerFieldToObject(
				objectName,
				facetGroupStatisticsBuilder,
				buildFacetGroupEntityField(referenceSchema)
			);
		}

		this.buildingContext.registerFieldToObject(
			objectName,
			facetGroupStatisticsBuilder,
			buildFacetStatisticsField(entitySchema, referenceSchema, false) // do not build the object, it is being build by `referenceSummary`
		);

		return facetGroupStatisticsBuilder.build();
	}

	// TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	@Nonnull
	private BuiltFieldDescriptor buildFacetGroupEntityField(@Nonnull ReferenceSchemaContract referenceSchema) {
		final EntitySchemaContract groupEntitySchema = referenceSchema.isReferencedGroupTypeManaged() ?
			Optional.ofNullable(referenceSchema.getReferencedGroupType())
				.map(groupType -> this.buildingContext
					.getSchema()
					.getEntitySchemaOrThrowException(groupType))
				.orElse(null) :
			null;

		final GraphQLOutputType groupEntityObject = buildReferencedEntityObject(groupEntitySchema);

		final GraphQLFieldDefinition groupEntityField = FacetGroupStatisticsDescriptor.GROUP_ENTITY
			.to(this.fieldBuilderTransformer)
			.type(groupEntityObject)
			.build();

		return new BuiltFieldDescriptor(groupEntityField, null);
	}

	@Nonnull
	private BuiltFieldDescriptor buildFacetStatisticsField(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean buildObject // TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	) {
		final DataLocator facetEntityDataLocator = new EntityDataLocator(
			referenceSchema.isReferencedEntityTypeManaged()
				? new ManagedEntityTypePointer(referenceSchema.getReferencedEntityType())
				: new ExternalEntityTypePointer(referenceSchema.getReferencedEntityType())
		);
		final GraphQLInputType filterByConstraint = this.filterConstraintSchemaBuilder.build(facetEntityDataLocator, FilterBy.class);
		final GraphQLInputType orderByConstraint = this.orderConstraintSchemaBuilder.build(facetEntityDataLocator, OrderBy.class);
		final GraphQLOutputType facetStatisticsObject = buildFacetStatisticsObject(entitySchema, referenceSchema, buildObject);

		final GraphQLFieldDefinition facetStatisticsField = FacetGroupStatisticsDescriptor.FACET_STATISTICS
			.to(this.fieldBuilderTransformer)
			.type(nonNull(list(nonNull(facetStatisticsObject))))
			.argument(ReferenceStatisticsHeaderDescriptor.FILTER_BY
				.to(this.argumentBuilderTransformer)
				.type(filterByConstraint))
			.argument(ReferenceStatisticsHeaderDescriptor.ORDER_BY
				.to(this.argumentBuilderTransformer)
				.type(orderByConstraint))
			.build();

		return new BuiltFieldDescriptor(facetStatisticsField, null);
	}

	@Nonnull
	private GraphQLOutputType buildFacetStatisticsObject(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean buildObject // TOBEDONE: deprecated - remove when FacetSummary constraint is removed (https://github.com/FgForrest/evitaDB/issues/538)
	) {
		if (!buildObject) {
			return typeRef(EntityFacetStatisticsDescriptor.THIS.name(entitySchema, referenceSchema));
		}

		final EntitySchemaContract facetEntitySchema = referenceSchema.isReferencedEntityTypeManaged() ?
			this.buildingContext
				.getSchema()
				.getEntitySchemaOrThrowException(referenceSchema.getReferencedEntityType()) :
			null;
		final GraphQLOutputType facetEntityObject = buildReferencedEntityObject(facetEntitySchema);

		return EntityFacetStatisticsDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(EntityFacetStatisticsDescriptor.THIS.name(entitySchema, referenceSchema))
			.field(FacetStatisticsDescriptor.FACET_ENTITY.to(this.fieldBuilderTransformer).type(facetEntityObject))
			.build();
	}

	@Nonnull
	private Optional<BuiltFieldDescriptor> buildHierarchyField(@Nonnull EntitySchemaContract entitySchema) {
		final List<ReferenceSchemaContract> referenceSchemas = entitySchema
			.getReferences()
			.values()
			.stream()
			.filter(referenceSchema -> referenceSchema.isReferencedEntityTypeManaged() &&
				this.buildingContext.getSchema().getEntitySchema(referenceSchema.getReferencedEntityType())
					.map(EntitySchemaContract::isWithHierarchy)
					.orElseThrow(() -> new GraphQLSchemaBuildingError("Reference `" + referenceSchema.getName() + "` should have existing entity schema but no schema found.")))
			.toList();

		if (referenceSchemas.isEmpty() && !entitySchema.isWithHierarchy()) {
			return Optional.empty();
		}

		final GraphQLObjectType hierarchyObject = buildHierarchyObject(entitySchema, referenceSchemas);
		final GraphQLFieldDefinition hierarchyField = ExtraResultsDescriptor.HIERARCHY
			.to(this.fieldBuilderTransformer)
			.type(hierarchyObject)
			.build();
		return Optional.of(new BuiltFieldDescriptor(
			hierarchyField,
			new HierarchyDataFetcher(entitySchema.getReferences().values())
		));
	}

	@Nonnull
	private GraphQLObjectType buildHierarchyObject(@Nonnull EntitySchemaContract entitySchema,
	                                               @Nonnull List<ReferenceSchemaContract> referenceSchemas) {
		final String objectName = HierarchyDescriptor.THIS.name(entitySchema);
		final GraphQLObjectType.Builder hierarchyStatisticsObjectBuilder = HierarchyDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		if (entitySchema.isWithHierarchy()) {
			this.buildingContext.registerFieldToObject(
				objectName,
				hierarchyStatisticsObjectBuilder,
				buildHierarchyOfSelfField(entitySchema)
			);
		}
		referenceSchemas.forEach(referenceSchema ->
			this.buildingContext.registerFieldToObject(
				objectName,
				hierarchyStatisticsObjectBuilder,
				buildHierarchyOfReferenceField(entitySchema, referenceSchema)
			)
		);

		return hierarchyStatisticsObjectBuilder.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchyOfSelfField(@Nonnull EntitySchemaContract entitySchema) {
		final GraphQLObjectType hierarchyOfSelfObject = buildHierarchyOfSelfObject(entitySchema);

		final GraphQLInputType orderByConstraint = this.orderConstraintSchemaBuilder.build(
			new EntityDataLocator(new ManagedEntityTypePointer(entitySchema.getName()))
		);

		final GraphQLFieldDefinition hierarchyOfSelfField = HierarchyDescriptor.SELF
			.to(this.fieldBuilderTransformer)
			.type(nonNull(hierarchyOfSelfObject))
			.argument(HierarchyHeaderDescriptor.ORDER_BY
				.to(this.argumentBuilderTransformer)
				.type(orderByConstraint))
			.build();

		return new BuiltFieldDescriptor(hierarchyOfSelfField, null);
	}

	@Nonnull
	private GraphQLObjectType buildHierarchyOfSelfObject(@Nonnull EntitySchemaContract entitySchema) {
		final String objectName = HierarchyOfSelfDescriptor.THIS.name(entitySchema, entitySchema);

		final DataLocator selfHierarchyConstraintDataLocator = new HierarchyDataLocator(
			new ManagedEntityTypePointer(entitySchema.getName())
		);
		final GraphQLInputType nodeConstraint = this.complementaryRequireConstraintSchemaBuilder.build(selfHierarchyConstraintDataLocator, HierarchyNode.class);
		final GraphQLInputType stopAtConstraint = this.complementaryRequireConstraintSchemaBuilder.build(selfHierarchyConstraintDataLocator, HierarchyStopAt.class);
		final GraphQLInputObjectType parentsSiblingsSpecification = HierarchyParentsSiblingsSpecification.THIS
			.to(this.inputObjectBuilderTransformer)
			.name(HierarchyParentsSiblingsSpecification.THIS.name(entitySchema, entitySchema))
			.field(HierarchyParentsSiblingsSpecification.STOP_AT
				.to(this.inputFieldBuilderTransformer)
				.type(stopAtConstraint))
			.build();

		final GraphQLObjectType selfLevelInfoObject = buildSelfLevelInfoObject(entitySchema);

		final GraphQLObjectType.Builder hierarchyOfSelfObjectBuilder = HierarchyOfSelfDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfSelfObjectBuilder,
			buildHierarchyFromRootField(stopAtConstraint, selfLevelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfSelfObjectBuilder,
			buildHierarchyFromNodeField(nodeConstraint, stopAtConstraint, selfLevelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfSelfObjectBuilder,
			buildHierarchyChildrenField(stopAtConstraint, selfLevelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfSelfObjectBuilder,
			buildHierarchyParentsField(stopAtConstraint, parentsSiblingsSpecification, selfLevelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfSelfObjectBuilder,
			buildHierarchySiblingsField(stopAtConstraint, selfLevelInfoObject)
		);

		return hierarchyOfSelfObjectBuilder.build();
	}

	@Nonnull
	private GraphQLObjectType buildSelfLevelInfoObject(@Nonnull EntitySchemaContract entitySchema) {
		final String objectName = LevelInfoDescriptor.THIS.name(entitySchema, entitySchema);

		final GraphQLObjectType.Builder selfLevelInfoObjectBuilder = LevelInfoDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		this.buildingContext.registerFieldToObject(
			objectName,
			selfLevelInfoObjectBuilder,
			buildSelfLevelInfoEntityField(entitySchema)
		);

		return selfLevelInfoObjectBuilder.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildSelfLevelInfoEntityField(@Nonnull EntitySchemaContract entitySchema) {
		final String referencedEntityObjectName = EntityDescriptor.THIS.name(entitySchema);

		final GraphQLFieldDefinition entityField = LevelInfoDescriptor.ENTITY
			.to(this.fieldBuilderTransformer)
			.type(nonNull(typeRef(referencedEntityObjectName)))
			.build();

		return new BuiltFieldDescriptor(
			entityField,
			null
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchyOfReferenceField(@Nonnull EntitySchemaContract entitySchema,
	                                                            @Nonnull ReferenceSchemaContract referenceSchema) {
		final GraphQLObjectType hierarchyOfReferenceObject = buildHierarchyOfReferenceObject(entitySchema, referenceSchema);

		final GraphQLFieldDefinition.Builder hierarchyOfReferenceFieldBuilder = HierarchyDescriptor.REFERENCE
			.to(this.fieldBuilderTransformer)
			.name(referenceSchema.getNameVariant(PROPERTY_NAME_NAMING_CONVENTION))
			.description(HierarchyDescriptor.REFERENCE.description(referenceSchema.getReferencedEntityType()))
			.type(nonNull(hierarchyOfReferenceObject))
			.argument(HierarchyOfReferenceHeaderDescriptor.EMPTY_HIERARCHICAL_ENTITY_BEHAVIOUR
				.to(this.argumentBuilderTransformer));

		final DataLocator hierarchyDataLocator = new EntityDataLocator(
			referenceSchema.isReferencedEntityTypeManaged()
				? new ManagedEntityTypePointer(referenceSchema.getReferencedEntityType())
				: new ExternalEntityTypePointer(referenceSchema.getReferencedEntityType())
		);
		final GraphQLInputType orderByConstraint = this.orderConstraintSchemaBuilder.build(hierarchyDataLocator);
		hierarchyOfReferenceFieldBuilder.argument(HierarchyHeaderDescriptor.ORDER_BY
			.to(this.argumentBuilderTransformer)
			.type(orderByConstraint));

		return new BuiltFieldDescriptor(hierarchyOfReferenceFieldBuilder.build(), null);
	}

	@Nonnull
	private GraphQLObjectType buildHierarchyOfReferenceObject(@Nonnull EntitySchemaContract entitySchema,
	                                                          @Nonnull ReferenceSchemaContract referenceSchema) {
		final String objectName = HierarchyOfReferenceDescriptor.THIS.name(entitySchema, referenceSchema);

		final DataLocator referenceHierarchyConstraintDataLocator = new HierarchyDataLocator(
			new ManagedEntityTypePointer(entitySchema.getName()),
			referenceSchema.getName()
		);
		final GraphQLInputType nodeConstraint = this.complementaryRequireConstraintSchemaBuilder.build(referenceHierarchyConstraintDataLocator, HierarchyNode.class);
		final GraphQLInputType stopAtConstraint = this.complementaryRequireConstraintSchemaBuilder.build(referenceHierarchyConstraintDataLocator, HierarchyStopAt.class);
		final GraphQLInputObjectType parentsSiblingsSpecification = HierarchyParentsSiblingsSpecification.THIS
			.to(this.inputObjectBuilderTransformer)
			.name(HierarchyParentsSiblingsSpecification.THIS.name(entitySchema, referenceSchema))
			.field(HierarchyParentsSiblingsSpecification.STOP_AT
				.to(this.inputFieldBuilderTransformer)
				.type(stopAtConstraint))
			.build();

		final GraphQLObjectType levelInfoObject = buildLevelInfoObject(entitySchema, referenceSchema);

		final GraphQLObjectType.Builder hierarchyOfReferenceObjectBuilder = HierarchyOfReferenceDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfReferenceObjectBuilder,
			buildHierarchyFromRootField(stopAtConstraint, levelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfReferenceObjectBuilder,
			buildHierarchyFromNodeField(nodeConstraint, stopAtConstraint, levelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfReferenceObjectBuilder,
			buildHierarchyChildrenField(stopAtConstraint, levelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfReferenceObjectBuilder,
			buildHierarchyParentsField(stopAtConstraint, parentsSiblingsSpecification, levelInfoObject)
		);
		this.buildingContext.registerFieldToObject(
			objectName,
			hierarchyOfReferenceObjectBuilder,
			buildHierarchySiblingsField(stopAtConstraint, levelInfoObject)
		);

		return hierarchyOfReferenceObjectBuilder.build();
	}

	@Nonnull
	private GraphQLObjectType buildLevelInfoObject(@Nonnull EntitySchemaContract entitySchema,
	                                               @Nonnull ReferenceSchemaContract referenceSchema) {
		final String objectName = LevelInfoDescriptor.THIS.name(entitySchema, referenceSchema);

		final GraphQLObjectType.Builder levelInfoObjectBuilder = LevelInfoDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.name(objectName);

		this.buildingContext.registerFieldToObject(
			objectName,
			levelInfoObjectBuilder,
			buildLevelInfoEntityField(referenceSchema)
		);

		return levelInfoObjectBuilder.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildLevelInfoEntityField(@Nonnull ReferenceSchemaContract referenceSchema) {
		final EntitySchemaContract referencedEntitySchema = this.buildingContext
			.getSchema()
			.getEntitySchemaOrThrowException(referenceSchema.getReferencedEntityType());
		final String referencedEntityObjectName = EntityDescriptor.THIS.name(referencedEntitySchema);

		final GraphQLFieldDefinition entityField = LevelInfoDescriptor.ENTITY
			.to(this.fieldBuilderTransformer)
			.type(nonNull(typeRef(referencedEntityObjectName)))
			.build();

		return new BuiltFieldDescriptor(
			entityField,
			null
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchyFromRootField(@Nonnull GraphQLInputType stopAtConstraint,
	                                                         @Nonnull GraphQLObjectType levelInfoObject) {
		return new BuiltFieldDescriptor(
			HierarchyOfDescriptor.FROM_ROOT
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(levelInfoObject))))
				.argument(HierarchyRequireHeaderDescriptor.STOP_AT
					.to(this.argumentBuilderTransformer)
					.type(stopAtConstraint))
				.argument(HierarchyRequireHeaderDescriptor.STATISTICS_BASE
					.to(this.argumentBuilderTransformer))
				.build(),
			SpecificHierarchyDataFetcher.getInstance()
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchyFromNodeField(@Nonnull GraphQLInputType nodeConstraint,
	                                                         @Nonnull GraphQLInputType stopAtConstraint,
	                                                         @Nonnull GraphQLObjectType levelInfoObject) {
		return new BuiltFieldDescriptor(
			HierarchyOfDescriptor.FROM_NODE
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(levelInfoObject))))
				.argument(HierarchyFromNodeHeaderDescriptor.NODE
					.to(this.argumentBuilderTransformer)
					.type(nonNull(nodeConstraint)))
				.argument(HierarchyRequireHeaderDescriptor.STOP_AT
					.to(this.argumentBuilderTransformer)
					.type(stopAtConstraint))
				.argument(HierarchyRequireHeaderDescriptor.STATISTICS_BASE
					.to(this.argumentBuilderTransformer))
				.build(),
			SpecificHierarchyDataFetcher.getInstance()
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchyChildrenField(@Nonnull GraphQLInputType stopAtConstraint,
	                                                         @Nonnull GraphQLObjectType levelInfoObject) {
		return new BuiltFieldDescriptor(
			HierarchyOfDescriptor.CHILDREN
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(levelInfoObject))))
				.argument(HierarchyRequireHeaderDescriptor.STOP_AT
					.to(this.argumentBuilderTransformer)
					.type(stopAtConstraint))
				.argument(HierarchyRequireHeaderDescriptor.STATISTICS_BASE
					.to(this.argumentBuilderTransformer))
				.build(),
			SpecificHierarchyDataFetcher.getInstance()
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchyParentsField(@Nonnull GraphQLInputType stopAtConstraint,
	                                                        @Nonnull GraphQLInputObjectType parentsSiblingsSpecification,
	                                                        @Nonnull GraphQLObjectType levelInfoObject) {
		return new BuiltFieldDescriptor(
			HierarchyOfDescriptor.PARENTS
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(levelInfoObject))))
				.argument(HierarchyRequireHeaderDescriptor.STOP_AT
					.to(this.argumentBuilderTransformer)
					.type(stopAtConstraint))
				.argument(HierarchyRequireHeaderDescriptor.STATISTICS_BASE
					.to(this.argumentBuilderTransformer))
				.argument(HierarchyParentsHeaderDescriptor.SIBLINGS
					.to(this.argumentBuilderTransformer)
					.type(parentsSiblingsSpecification))
				.build(),
			SpecificHierarchyDataFetcher.getInstance()
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildHierarchySiblingsField(@Nonnull GraphQLInputType stopAtConstraint,
	                                                         @Nonnull GraphQLObjectType levelInfoObject) {
		return new BuiltFieldDescriptor(
			HierarchyOfDescriptor.SIBLINGS
				.to(this.fieldBuilderTransformer)
				.type(nonNull(list(nonNull(levelInfoObject))))
				.argument(HierarchyRequireHeaderDescriptor.STOP_AT
					.to(this.argumentBuilderTransformer)
					.type(stopAtConstraint))
				.argument(HierarchyRequireHeaderDescriptor.STATISTICS_BASE
					.to(this.argumentBuilderTransformer))
				.build(),
			SpecificHierarchyDataFetcher.getInstance()
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildQueryTelemetryField(@Nonnull EntitySchemaContract entitySchema) {
		// the parts of the profile are typed from the `QUERY_TELEMETRY` constraint domain, so a new part shows up
		// in the argument without any change here
		final DataLocator queryTelemetryDataLocator = new GenericDataLocator(
			new ManagedEntityTypePointer(entitySchema.getName())
		);
		final GraphQLInputType requirementsConstraint = this.complementaryRequireConstraintSchemaBuilder.build(
			queryTelemetryDataLocator,
			QueryTelemetry.class
		);

		return new BuiltFieldDescriptor(
			ExtraResultsDescriptor.QUERY_TELEMETRY
				.to(this.fieldBuilderTransformer)
				// the telemetry tree is of unbounded depth, and GraphQL puts the client in charge of how deep it
				// selects - so it is published flattened into a pre-order list carrying `level`, the same trade
				// `LevelInfo` makes for the hierarchy extra result, rather than as an untyped JSON scalar
				.type(nonNull(list(nonNull(typeRef(QueryTelemetryNodeDescriptor.THIS.name())))))
				.argument(QueryTelemetryHeaderDescriptor.REQUIREMENTS
					.to(this.argumentBuilderTransformer)
					.type(requirementsConstraint))
				.build(),
			QueryTelemetryDataFetcher.getInstance()
		);
	}

	@Nonnull
	private static GraphQLOutputType buildReferencedEntityObject(@Nullable EntitySchemaContract referencedEntitySchema) {
		if (referencedEntitySchema != null) {
			return typeRef(EntityDescriptor.THIS.name(referencedEntitySchema));
		} else {
			return typeRef(EntityDescriptor.THIS_REFERENCE.name());
		}
	}


	@Nonnull
	private GraphQLObjectType buildHistogramObject() {
		return HistogramDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.withInterface(typeRef(HistogramDescriptor.THIS_INTERFACE.name()))
			.field(buildHistogramBucketsField())
			.build();
	}

	/**
	 * Builds the `buckets` {@link GraphQLFieldDefinition} shared by the Histogram GraphQL interface
	 * and every concrete histogram object type. Keeping the field definition in one place guarantees
	 * identical signatures across interface + implementations — a GraphQL schema-validity requirement.
	 */
	@Nonnull
	private GraphQLFieldDefinition buildHistogramBucketsField() {
		return HistogramDescriptor.BUCKETS
			.to(this.fieldBuilderTransformer)
			.argument(BucketsFieldHeaderDescriptor.REQUESTED_COUNT.to(this.argumentBuilderTransformer))
			.argument(BucketsFieldHeaderDescriptor.BEHAVIOR.to(this.argumentBuilderTransformer))
			.build();
	}

	@Nonnull
	private GraphQLObjectType buildFacetRequestImpactObject() {
		// register custom data fetcher because of the request impact being java record
		this.buildingContext.registerDataFetcher(
			FacetRequestImpactDescriptor.THIS,
			FacetRequestImpactDescriptor.DIFFERENCE,
			REQUEST_IMPACT_DIFFERENCE_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			FacetRequestImpactDescriptor.THIS,
			FacetRequestImpactDescriptor.MATCH_COUNT,
			REQUEST_IMPACT_MATCH_COUNT_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			FacetRequestImpactDescriptor.THIS,
			FacetRequestImpactDescriptor.HAS_SENSE,
			REQUEST_IMPACT_HAS_SENSE_DATA_FETCHER
		);

		return FacetRequestImpactDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.build();
	}
}
