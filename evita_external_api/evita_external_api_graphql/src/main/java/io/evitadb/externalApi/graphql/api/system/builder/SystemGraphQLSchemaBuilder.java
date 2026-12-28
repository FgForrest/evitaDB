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

package io.evitadb.externalApi.graphql.api.system.builder;

import com.fasterxml.jackson.databind.ObjectMapper;
import graphql.schema.DataFetcher;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLUnionType;
import graphql.schema.PropertyDataFetcher;
import graphql.schema.TypeResolver;
import io.evitadb.api.CatalogContract;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent;
import io.evitadb.api.requestResponse.mutation.EngineMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.UnusableCatalog;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.EntityRemoveMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.EntityUpsertMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.LocalMutationUnionDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.associatedData.RemoveAssociatedDataMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.associatedData.UpsertAssociatedDataMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.attribute.ApplyDeltaAttributeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.attribute.AttributeMutationUnionDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.attribute.RemoveAttributeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.attribute.UpsertAttributeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.entity.RemoveParentMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.entity.SetEntityScopeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.entity.SetParentMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.price.RemovePriceMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.price.SetPriceInnerRecordHandlingMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.price.UpsertPriceMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.reference.InsertReferenceMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.reference.ReferenceAttributeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.reference.RemoveReferenceGroupMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.reference.RemoveReferenceMutationDescriptor;
import io.evitadb.externalApi.api.catalog.dataApi.model.mutation.reference.SetReferenceGroupMutationDescriptor;
import io.evitadb.externalApi.api.catalog.model.cdc.ChangeCatalogCaptureCriteriaDescriptor;
import io.evitadb.externalApi.api.catalog.model.cdc.ChangeCatalogCaptureDescriptor;
import io.evitadb.externalApi.api.catalog.model.cdc.DataSiteDescriptor;
import io.evitadb.externalApi.api.catalog.model.cdc.SchemaSiteDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.AttributeElementDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedAttributeUniquenessTypeDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedAttributeFilterAcceleratorsDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.AnalysisStepDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedHistogramIndexDefinitionDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedBucketedPartiallyDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedFacetedPartiallyDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedGlobalAttributeUniquenessTypeDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ConflictResolutionDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedReferenceIndexTypeDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedReferenceSearchModeDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.ScopedReferenceIndexedComponentsDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.LocalCatalogSchemaMutationUnionDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.LocalEntitySchemaMutationUnionDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.CreateAssociatedDataSchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.ModifyAssociatedDataSchemaDeprecationNoticeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.ModifyAssociatedDataSchemaDescriptionMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.ModifyAssociatedDataSchemaNameMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.ModifyAssociatedDataSchemaTypeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.RemoveAssociatedDataSchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.SetAssociatedDataSchemaConflictResolutionOverrideMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.SetAssociatedDataSchemaLocalizedMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.*;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.associatedData.SetAssociatedDataSchemaNullableMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.attribute.*;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.*;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.AllowEvolutionModeInCatalogSchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.CreateEntitySchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.DisallowEvolutionModeInCatalogSchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.ModifyCatalogSchemaConflictResolutionMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.ModifyCatalogSchemaDescriptionMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.ModifyEntitySchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.ModifyEntitySchemaNameMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.catalog.RemoveEntitySchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.entity.*;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.reference.*;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.CreateSortableAttributeCompoundSchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.ModifySortableAttributeCompoundSchemaDeprecationNoticeMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.ModifySortableAttributeCompoundSchemaDescriptionMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.ModifySortableAttributeCompoundSchemaNameMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.ReferenceSortableAttributeCompoundSchemaMutationUnionDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.RemoveSortableAttributeCompoundSchemaMutationDescriptor;
import io.evitadb.externalApi.api.catalog.schemaApi.model.mutation.sortableAttributeCompound.SetSortableAttributeCompoundIndexedMutationDescriptor;
import io.evitadb.externalApi.api.model.EndpointDescriptor;
import io.evitadb.externalApi.api.model.PropertyDescriptor;
import io.evitadb.externalApi.api.model.TypeDescriptor;
import io.evitadb.externalApi.api.model.mutation.MutationDescriptor;
import io.evitadb.externalApi.api.system.model.CatalogContractDescriptor;
import io.evitadb.externalApi.api.system.model.CatalogDescriptor;
import io.evitadb.externalApi.api.system.model.CatalogUnionDescriptor;
import io.evitadb.externalApi.api.system.model.UnusableCatalogDescriptor;
import io.evitadb.externalApi.api.system.model.cdc.CatalogInstalledIntoLiveViewDescriptor;
import io.evitadb.externalApi.api.system.model.cdc.CatalogRemovedFromLiveViewDescriptor;
import io.evitadb.externalApi.api.system.model.cdc.CatalogSchemaUpdatedDescriptor;
import io.evitadb.externalApi.api.system.model.cdc.ChangeSystemCaptureCriteriaDescriptor;
import io.evitadb.externalApi.api.system.model.cdc.ChangeSystemCaptureDescriptor;
import io.evitadb.externalApi.api.system.model.cdc.HostSystemEventDescriptor;
import io.evitadb.externalApi.api.system.model.mutation.engine.*;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressChangeDescriptor;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressHandleDescriptor;
import io.evitadb.externalApi.api.system.model.progress.EngineMutationProgressStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.FileForFetchPageDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusDescriptor;
import io.evitadb.externalApi.api.system.model.task.TaskStatusPageDescriptor;
import io.evitadb.externalApi.api.system.management.TaskStatusWatcher;
import io.evitadb.externalApi.api.transaction.model.mutation.TransactionMutationDescriptor;
import io.evitadb.externalApi.graphql.api.builder.BuiltFieldDescriptor;
import io.evitadb.externalApi.graphql.api.builder.FinalGraphQLSchemaBuilder;
import io.evitadb.externalApi.graphql.api.builder.GraphQLSchemaBuildingContext;
import io.evitadb.externalApi.graphql.api.resolver.dataFetcher.AsyncDataFetcher;
import io.evitadb.externalApi.graphql.api.system.model.BackupCatalogMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.CancelTaskMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.CatalogNameMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.CatalogQueryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.DeleteFileMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.DuplicateCatalogMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.EngineMutationProgressQueryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.FileQueryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.FilesQueryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.FullBackupCatalogMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.GraphQLFileForFetchDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.OnEngineMutationProgressChangeSubscriptionHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.OnCatalogChangeCaptureSubscriptionHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.OnSystemChangeCaptureSubscriptionHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.OnTaskStatusChangeSubscriptionHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.RenameCatalogMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.ReplaceCatalogMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.RestoreCatalogFromFileMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.RestoreCatalogToVersionMutationHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.SystemRootDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.TaskQueryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.model.TasksQueryHeaderDescriptor;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.CatalogDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.CatalogReadOnlyDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.CatalogsDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.EngineMutationFailedDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.EngineMutationProgressDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.FileDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.FileDownloadUrlDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.FilesDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.LivenessDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.TaskDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.TaskResultFileDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.TaskResultTextDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.TaskSettingsDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.dataFetcher.TasksDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.ActivateCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.ActivateCatalogWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.BackupCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.CancelTaskMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.CreateNewCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DeactivateCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DeactivateCatalogWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DeleteCatalogIfExistsMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DeleteCatalogIfExistsWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DeleteFileMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DuplicateCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.DuplicateCatalogWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.FullBackupCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.MakeCatalogAliveMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.MakeCatalogAliveWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.MakeCatalogImmutableMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.MakeCatalogImmutableWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.MakeCatalogMutableMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.MakeCatalogMutableWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.RenameCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.RenameCatalogWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.ReplaceCatalogMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.ReplaceCatalogWithProgressMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.RestoreCatalogFromFileMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.mutatingDataFetcher.RestoreCatalogToVersionMutatingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher.OnEngineMutationProgressChangeSubscribingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher.ChangeCatalogCaptureUntypedBodyDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher.ChangeSystemCaptureUntypedBodyDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher.OnCatalogChangeCaptureSubscribingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher.OnSystemChangeCaptureSubscribingDataFetcher;
import io.evitadb.externalApi.graphql.api.system.resolver.subscribingDataFetcher.OnTaskStatusChangeSubscribingDataFetcher;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.utils.NamingConvention;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

import static graphql.schema.GraphQLTypeReference.typeRef;

/**
 * Implementation of {@link FinalGraphQLSchemaBuilder} for building evitaDB management manipulation schema.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
public class SystemGraphQLSchemaBuilder extends FinalGraphQLSchemaBuilder<GraphQLSchemaBuildingContext> {

	/**
	 * Name of the GraphQL union type that flat-lists every possible body of
	 * {@link io.evitadb.api.requestResponse.cdc.ChangeSystemCapture}: all engine mutation
	 * variants plus the three {@link HostSystemEvent} variants.
	 */
	private static final String CHANGE_SYSTEM_CAPTURE_BODY_UNION_NAME = "ChangeSystemCaptureBodyUnion";

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	private static final PropertyDataFetcher<Map<NamingConvention, String>> CATALOG_NAME_VARIANTS_DATA_FETCHER = PropertyDataFetcher.fetching(it -> ((Catalog) it).getSchema().getNameVariants());
	private static final PropertyDataFetcher<Boolean> CATALOG_SUPPORTS_TRANSACTION_DATA_FETCHER = PropertyDataFetcher.fetching(CatalogContract::supportsTransaction);
	private static final PropertyDataFetcher<Boolean> CATALOG_UNUSABLE_DATA_FETCHER = PropertyDataFetcher.fetching(it -> false);

	private static final PropertyDataFetcher<String> UNUSABLE_CATALOG_CAUSE_DATA_FETCHER = PropertyDataFetcher.fetching(it -> ((UnusableCatalog) it).getRepresentativeException().toString());
	private static final PropertyDataFetcher<Boolean> UNUSABLE_CATALOG_UNUSABLE_DATA_FETCHER = PropertyDataFetcher.fetching(it -> true);

	@Nonnull
	private final Evita evita;
	/**
	 * Resolves the `readOnly` field of both catalog types.
	 */
	@Nonnull
	private final CatalogReadOnlyDataFetcher catalogReadOnlyDataFetcher;

	/**
	 * Server-wide bridge pushing status changes of server tasks, used by the `onTaskStatusChange` subscription.
	 */
	@Nonnull
	private final TaskStatusWatcher taskStatusWatcher;

	public SystemGraphQLSchemaBuilder(
		@Nonnull GraphQLOptions config,
		@Nonnull Evita evita,
		@Nonnull TaskStatusWatcher taskStatusWatcher
	) {
		super(new GraphQLSchemaBuildingContext(config, evita));
		this.evita = evita;
		this.catalogReadOnlyDataFetcher = new CatalogReadOnlyDataFetcher(evita);
		this.taskStatusWatcher = taskStatusWatcher;
	}

	@Override
	@Nonnull
	public GraphQLSchema build() {
		final GraphQLEnumType scalarEnum = buildScalarEnum();
		this.buildingContext.registerType(scalarEnum);
		this.buildingContext.registerType(buildAssociatedDataScalarEnum(scalarEnum));
		this.buildingContext.registerType(buildNameVariantsObject(this.buildingContext, this.objectBuilderTransformer));

		final GraphQLObjectType catalogObject = buildCatalogObject();
		this.buildingContext.registerType(catalogObject);
		final GraphQLObjectType unusableCatalogObject = buildUnusableCatalogObject();
		this.buildingContext.registerType(unusableCatalogObject);
		this.buildingContext.registerType(buildCatalogUnion(catalogObject, unusableCatalogObject));
		this.buildingContext.registerType(ScopedAttributeUniquenessTypeDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(ScopedGlobalAttributeUniquenessTypeDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(
			ScopedAttributeFilterAcceleratorsDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
		this.buildingContext.registerType(ScopedReferenceIndexTypeDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(
			ScopedReferenceSearchModeDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
		this.buildingContext.registerType(ScopedReferenceIndexedComponentsDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(ScopedFacetedPartiallyDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(ScopedHistogramIndexDefinitionDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(ScopedBucketedPartiallyDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(AnalysisStepDescriptor.THIS.to(this.objectBuilderTransformer).build());
		registerFulltextOutputTypes();
		this.buildingContext.registerType(AttributeElementDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(ConflictResolutionDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(
			EngineMutationProgressHandleDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
		this.buildingContext.registerType(
			EngineMutationProgressChangeDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);

		registerManagementTypes();

		buildMutationInterface();
		final Map<Class<? extends Mutation>, GraphQLObjectType> registeredOutputMutations = buildOutputMutations();

		// host system event variant object types — must be registered before the
		// `HostSystemEvent` union and the `ChangeSystemCaptureBody` union refer to them
		final GraphQLObjectType catalogInstalledObject = buildCatalogInstalledIntoLiveViewObject();
		final GraphQLObjectType catalogRemovedObject = buildCatalogRemovedFromLiveViewObject();
		final GraphQLObjectType catalogSchemaUpdatedObject = buildCatalogSchemaUpdatedObject();
		this.buildingContext.registerType(catalogInstalledObject);
		this.buildingContext.registerType(catalogRemovedObject);
		this.buildingContext.registerType(catalogSchemaUpdatedObject);
		this.buildingContext.registerType(
			buildHostSystemEventUnion(catalogInstalledObject, catalogRemovedObject, catalogSchemaUpdatedObject)
		);
		this.buildingContext.registerType(
			buildChangeSystemCaptureBodyUnion(
				registeredOutputMutations,
				catalogInstalledObject,
				catalogRemovedObject,
				catalogSchemaUpdatedObject
			)
		);

		this.buildingContext.registerType(buildChangeSystemCaptureObject());
		this.buildingContext.registerType(buildGenericChangeSystemCaptureObject());
		this.buildingContext.registerType(buildChangeCatalogCaptureObject());
		this.buildingContext.registerType(buildGenericChangeCatalogCaptureObject());
		this.buildingContext.registerType(SchemaSiteDescriptor.THIS.to(this.inputObjectBuilderTransformer).build());
		this.buildingContext.registerType(DataSiteDescriptor.THIS.to(this.inputObjectBuilderTransformer).build());
		this.buildingContext.registerType(ChangeCatalogCaptureCriteriaDescriptor.THIS.to(this.inputObjectBuilderTransformer).build());
		// system criteria input — registering this also auto-registers the `SystemCaptureArea` enum
		this.buildingContext.registerType(ChangeSystemCaptureCriteriaDescriptor.THIS.to(this.inputObjectBuilderTransformer).build());
		this.buildingContext.registerType(ConflictResolutionDescriptor.THIS_INPUT.to(this.inputObjectBuilderTransformer).build());

		this.buildingContext.registerQueryField(buildLivenessField());
		this.buildingContext.registerQueryField(buildCatalogField());
		this.buildingContext.registerQueryField(buildCatalogsField());

		registerEngineMutationFields();
		registerManagementFields();

		this.buildingContext.registerSubscriptionField(buildOnSystemChangeField());
		this.buildingContext.registerSubscriptionField(buildOnSystemChangeUntypedField());
		this.buildingContext.registerSubscriptionField(buildOnCatalogChangeField());
		this.buildingContext.registerSubscriptionField(buildOnCatalogChangeUntypedField());
		this.buildingContext.registerSubscriptionField(buildOnEngineMutationProgressChangeField());
		this.buildingContext.registerSubscriptionField(buildOnTaskStatusChangeField());

		return this.buildingContext.buildGraphQLSchema();
	}

	@Nonnull
	private Map<Class<? extends Mutation>, GraphQLObjectType> buildOutputMutations() {
		final Map<Class<? extends Mutation>, GraphQLObjectType> registeredOutputMutations = registerOutputMutations(
			// infrastructure mutations

			TransactionMutationDescriptor.THIS,

			// engine mutations

			CreateCatalogSchemaMutationDescriptor.THIS,
			DuplicateCatalogMutationDescriptor.THIS,
			MakeCatalogAliveMutationDescriptor.THIS,
			MarkCatalogMissingMutationDescriptor.THIS,
			ModifyCatalogSchemaMutationDescriptor.THIS,
			ModifyCatalogSchemaNameMutationDescriptor.THIS,
			RemoveCatalogSchemaMutationDescriptor.THIS,
			RestoreCatalogSchemaMutationDescriptor.THIS,
			SetCatalogMutabilityMutationDescriptor.THIS,
			SetCatalogStateMutationDescriptor.THIS,
			UpgradeCatalogFormatMutationDescriptor.THIS,

			// schema mutations

			// entity schema mutations
			AllowCurrencyInEntitySchemaMutationDescriptor.THIS,
			AllowEvolutionModeInEntitySchemaMutationDescriptor.THIS,
			AllowLocaleInEntitySchemaMutationDescriptor.THIS,
			DisallowCurrencyInEntitySchemaMutationDescriptor.THIS,
			DisallowEvolutionModeInEntitySchemaMutationDescriptor.THIS,
			DisallowLocaleInEntitySchemaMutationDescriptor.THIS,
			ModifyEntitySchemaDeprecationNoticeMutationDescriptor.THIS,
			ModifyEntitySchemaDescriptionMutationDescriptor.THIS,
			ModifyEntitySchemaNameMutationDescriptor.THIS,
			SetEntitySchemaWithGeneratedPrimaryKeyMutationDescriptor.THIS,
			SetEntitySchemaWithHierarchyMutationDescriptor.THIS,
			SetEntitySchemaWithPriceMutationDescriptor.THIS,
			ModifyEntitySchemaConflictResolutionMutationDescriptor.THIS,

			// associated data schema mutations
			CreateAssociatedDataSchemaMutationDescriptor.THIS,
			ModifyAssociatedDataSchemaDeprecationNoticeMutationDescriptor.THIS,
			ModifyAssociatedDataSchemaDescriptionMutationDescriptor.THIS,
			ModifyAssociatedDataSchemaNameMutationDescriptor.THIS,
			ModifyAssociatedDataSchemaTypeMutationDescriptor.THIS,
			RemoveAssociatedDataSchemaMutationDescriptor.THIS,
			SetAssociatedDataSchemaLocalizedMutationDescriptor.THIS,
			SetAssociatedDataSchemaSearchableMutationDescriptor.THIS,
			SetAssociatedDataSchemaNullableMutationDescriptor.THIS,
			SetAssociatedDataSchemaConflictResolutionOverrideMutationDescriptor.THIS,

			// attribute schema mutations
			CreateAttributeSchemaMutationDescriptor.THIS,
			ModifyAttributeSchemaDefaultValueMutationDescriptor.THIS,
			ModifyAttributeSchemaDeprecationNoticeMutationDescriptor.THIS,
			ModifyAttributeSchemaDescriptionMutationDescriptor.THIS,
			ModifyAttributeSchemaNameMutationDescriptor.THIS,
			ModifyAttributeSchemaTypeMutationDescriptor.THIS,
			RemoveAttributeSchemaMutationDescriptor.THIS,
			SetAttributeSchemaFilterableMutationDescriptor.THIS,
			SetAttributeSchemaAcceleratedMutationDescriptor.THIS,
			SetAttributeSchemaNormalizedMutationDescriptor.THIS,
			SetAttributeSchemaSearchableMutationDescriptor.THIS,
			SetAttributeSchemaLocalizedMutationDescriptor.THIS,
			SetAttributeSchemaNullableMutationDescriptor.THIS,
			SetAttributeSchemaRepresentativeMutationDescriptor.THIS,
			SetAttributeSchemaSortableMutationDescriptor.THIS,
			UseGlobalAttributeSchemaMutationDescriptor.THIS,
			SetAttributeSchemaUniqueMutationDescriptor.THIS,
			SetAttributeSchemaConflictResolutionOverrideMutationDescriptor.THIS,

			// sortable attribute compound schema mutations
			CreateSortableAttributeCompoundSchemaMutationDescriptor.THIS,
			ModifySortableAttributeCompoundSchemaDeprecationNoticeMutationDescriptor.THIS,
			ModifySortableAttributeCompoundSchemaDescriptionMutationDescriptor.THIS,
			ModifySortableAttributeCompoundSchemaNameMutationDescriptor.THIS,
			SetSortableAttributeCompoundIndexedMutationDescriptor.THIS,
			RemoveSortableAttributeCompoundSchemaMutationDescriptor.THIS,

			// reference schema mutations
			CreateReferenceSchemaMutationDescriptor.THIS,
			CreateReflectedReferenceSchemaMutationDescriptor.THIS,
			ModifyReferenceAttributeSchemaMutationDescriptor.THIS,
			ModifyReferenceSchemaCardinalityMutationDescriptor.THIS,
			ModifyReferenceSchemaDeprecationNoticeMutationDescriptor.THIS,
			ModifyReferenceSchemaDescriptionMutationDescriptor.THIS,
			ModifyReferenceSchemaNameMutationDescriptor.THIS,
			ModifyReferenceSchemaRelatedEntityGroupMutationDescriptor.THIS,
			ModifyReferenceSchemaRelatedEntityMutationDescriptor.THIS,
			ModifyReferenceSortableAttributeCompoundSchemaMutationDescriptor.THIS,
			ModifyReflectedReferenceAttributeInheritanceSchemaMutationDescriptor.THIS,
			RemoveReferenceSchemaMutationDescriptor.THIS,
			SetReferenceSchemaBucketedMutationDescriptor.THIS,
			SetReferenceSchemaFacetedMutationDescriptor.THIS,
			SetReferenceSchemaIndexedMutationDescriptor.THIS,
			SetReferenceSchemaSearchableThroughMutationDescriptor.THIS,
			SetReferenceSchemaConflictResolutionOverrideMutationDescriptor.THIS,

			// catalog schema mutations
			CreateEntitySchemaMutationDescriptor.THIS,
			ModifyEntitySchemaMutationDescriptor.THIS,
			RemoveEntitySchemaMutationDescriptor.THIS,
			ModifyCatalogSchemaDescriptionMutationDescriptor.THIS,
			ModifyCatalogSchemaConflictResolutionMutationDescriptor.THIS,
			AllowEvolutionModeInCatalogSchemaMutationDescriptor.THIS,
			RemoveFulltextAnalyzerSchemaMutationDescriptor.THIS,
			ModifyFulltextAnalyzerSchemaMutationDescriptor.THIS,
			CreateFulltextAnalyzerSchemaMutationDescriptor.THIS,
			RemoveFulltextResourceSchemaMutationDescriptor.THIS,
			ModifyFulltextResourceSchemaMutationDescriptor.THIS,
			CreateFulltextResourceSchemaMutationDescriptor.THIS,
			RemoveFulltextLanguageSchemaMutationDescriptor.THIS,
			ModifyFulltextLanguageSchemaMutationDescriptor.THIS,
			CreateFulltextLanguageSchemaMutationDescriptor.THIS,
			DisallowEvolutionModeInCatalogSchemaMutationDescriptor.THIS,

			// global attribute schema mutations
			CreateGlobalAttributeSchemaMutationDescriptor.THIS,
			SetAttributeSchemaGloballyUniqueMutationDescriptor.THIS,

			// data mutations

			RemoveAssociatedDataMutationDescriptor.THIS,
			UpsertAssociatedDataMutationDescriptor.THIS,
			ApplyDeltaAttributeMutationDescriptor.THIS,
			RemoveAttributeMutationDescriptor.THIS,
			UpsertAttributeMutationDescriptor.THIS,
			RemoveParentMutationDescriptor.THIS,
			SetParentMutationDescriptor.THIS,
			SetEntityScopeMutationDescriptor.THIS,
			SetPriceInnerRecordHandlingMutationDescriptor.THIS,
			RemovePriceMutationDescriptor.THIS,
			UpsertPriceMutationDescriptor.THIS,
			InsertReferenceMutationDescriptor.THIS,
			RemoveReferenceMutationDescriptor.THIS,
			SetReferenceGroupMutationDescriptor.THIS,
			RemoveReferenceGroupMutationDescriptor.THIS,
			ReferenceAttributeMutationDescriptor.THIS,
			EntityUpsertMutationDescriptor.THIS,
			EntityRemoveMutationDescriptor.THIS
		);

		registerMutationUnion(EngineMutationUnionDescriptor.THIS, registeredOutputMutations);

		registerMutationUnion(LocalEntitySchemaMutationUnionDescriptor.THIS, registeredOutputMutations);
		registerMutationUnion(ReferenceAttributeSchemaMutationUnionDescriptor.THIS, registeredOutputMutations);
		registerMutationUnion(ReferenceSortableAttributeCompoundSchemaMutationUnionDescriptor.THIS, registeredOutputMutations);
		registerMutationUnion(LocalCatalogSchemaMutationUnionDescriptor.THIS, registeredOutputMutations);

		registerMutationUnion(AttributeMutationUnionDescriptor.THIS, registeredOutputMutations);
		registerMutationUnion(LocalMutationUnionDescriptor.THIS, registeredOutputMutations);

		return registeredOutputMutations;
	}

	@Nonnull
	private GraphQLObjectType buildCatalogObject() {
		this.buildingContext.registerDataFetcher(
			CatalogDescriptor.THIS,
			CatalogDescriptor.NAME_VARIANTS,
			CATALOG_NAME_VARIANTS_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			CatalogDescriptor.THIS,
			CatalogDescriptor.SUPPORTS_TRANSACTION,
			CATALOG_SUPPORTS_TRANSACTION_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			CatalogDescriptor.THIS,
			CatalogContractDescriptor.UNUSABLE,
			CATALOG_UNUSABLE_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			CatalogDescriptor.THIS,
			CatalogContractDescriptor.READ_ONLY,
			this.catalogReadOnlyDataFetcher
		);

		return CatalogDescriptor.THIS.to(this.objectBuilderTransformer).build();
	}

	@Nonnull
	private GraphQLObjectType buildUnusableCatalogObject() {
		this.buildingContext.registerDataFetcher(
			UnusableCatalogDescriptor.THIS,
			UnusableCatalogDescriptor.CAUSE,
			UNUSABLE_CATALOG_CAUSE_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			UnusableCatalogDescriptor.THIS,
			CatalogContractDescriptor.UNUSABLE,
			UNUSABLE_CATALOG_UNUSABLE_DATA_FETCHER
		);
		this.buildingContext.registerDataFetcher(
			UnusableCatalogDescriptor.THIS,
			CatalogContractDescriptor.READ_ONLY,
			this.catalogReadOnlyDataFetcher
		);

		return UnusableCatalogDescriptor.THIS.to(this.objectBuilderTransformer).build();
	}

	@Nonnull
	private GraphQLUnionType buildCatalogUnion(@Nonnull GraphQLObjectType catalogObject,
	                                           @Nonnull GraphQLObjectType unusableCatalogObject) {
		final GraphQLUnionType catalogUnion = CatalogUnionDescriptor.THIS
			.to(this.unionBuilderTransformer)
			.possibleType(catalogObject)
			.possibleType(unusableCatalogObject)
			.build();

		final TypeResolver catalogUnionResolver = env -> {
			if (env.getObject() instanceof UnusableCatalog) {
				return unusableCatalogObject;
			} else {
				return catalogObject;
			}
		};
		this.buildingContext.registerTypeResolver(catalogUnion, catalogUnionResolver);

		return catalogUnion;
	}

	@Nonnull
	private GraphQLObjectType buildChangeSystemCaptureObject() {
		return ChangeSystemCaptureDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.field(ChangeSystemCaptureDescriptor.BODY.to(this.fieldBuilderTransformer)
		       .type(typeRef(CHANGE_SYSTEM_CAPTURE_BODY_UNION_NAME)))
			.build();
	}

	@Nonnull
	private GraphQLObjectType buildCatalogInstalledIntoLiveViewObject() {
		return CatalogInstalledIntoLiveViewDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.build();
	}

	@Nonnull
	private GraphQLObjectType buildCatalogRemovedFromLiveViewObject() {
		return CatalogRemovedFromLiveViewDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.build();
	}

	@Nonnull
	private GraphQLObjectType buildCatalogSchemaUpdatedObject() {
		return CatalogSchemaUpdatedDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.build();
	}

	/**
	 * Builds the polymorphic union of host system event variants delivered on the
	 * `HOST` system area. Mirrors the sealed `HostSystemEvent` interface in the
	 * domain model.
	 */
	@Nonnull
	private GraphQLUnionType buildHostSystemEventUnion(
		@Nonnull GraphQLObjectType catalogInstalledObject,
		@Nonnull GraphQLObjectType catalogRemovedObject,
		@Nonnull GraphQLObjectType catalogSchemaUpdatedObject
	) {
		final GraphQLUnionType hostSystemEventUnion = HostSystemEventDescriptor.THIS
			.to(this.unionBuilderTransformer)
			.possibleType(catalogInstalledObject)
			.possibleType(catalogRemovedObject)
			.possibleType(catalogSchemaUpdatedObject)
			.build();

		final TypeResolver resolver = env -> {
			final Object source = env.getObject();
			return switch (source) {
				case HostSystemEvent.CatalogInstalledIntoLiveView ignored -> catalogInstalledObject;
				case HostSystemEvent.CatalogRemovedFromLiveView ignored -> catalogRemovedObject;
				case HostSystemEvent.CatalogSchemaUpdated ignored -> catalogSchemaUpdatedObject;
				case null, default -> throw new GenericEvitaInternalError(
					"Unsupported HostSystemEvent variant: " +
						(source == null ? "null" : source.getClass().getName())
				);
			};
		};
		this.buildingContext.registerTypeResolver(hostSystemEventUnion, resolver);

		return hostSystemEventUnion;
	}

	/**
	 * Builds the flat union covering every possible body type of `ChangeSystemCapture`:
	 * all engine mutation object types from the existing engine-mutation registry plus
	 * the three host system event variant object types. Flat-listing is required because
	 * GraphQL forbids unions of unions.
	 */
	@Nonnull
	private GraphQLUnionType buildChangeSystemCaptureBodyUnion(
		@Nonnull Map<Class<? extends Mutation>, GraphQLObjectType> registeredOutputMutations,
		@Nonnull GraphQLObjectType catalogInstalledObject,
		@Nonnull GraphQLObjectType catalogRemovedObject,
		@Nonnull GraphQLObjectType catalogSchemaUpdatedObject
	) {
		final GraphQLUnionType.Builder unionBuilder = GraphQLUnionType.newUnionType()
			.name(CHANGE_SYSTEM_CAPTURE_BODY_UNION_NAME)
			.description(
				"Union of every possible body of `ChangeSystemCapture`. Carries either an " +
					"engine mutation (durable, WAL-replicated, `ENGINE` area) or a host system " +
					"event (host-local, non-replicable, `HOST` area)."
			);

		// engine mutation variants — every type included in the existing `EngineMutationUnion`
		for (final TypeDescriptor type : EngineMutationUnionDescriptor.THIS.types()) {
			unionBuilder.possibleType(typeRef(type.name()));
		}
		// host system event variants
		unionBuilder.possibleType(catalogInstalledObject);
		unionBuilder.possibleType(catalogRemovedObject);
		unionBuilder.possibleType(catalogSchemaUpdatedObject);

		final GraphQLUnionType bodyUnion = unionBuilder.build();

		final TypeResolver resolver = env -> {
			final Object source = env.getObject();
			return switch (source) {
				case HostSystemEvent.CatalogInstalledIntoLiveView ignored -> catalogInstalledObject;
				case HostSystemEvent.CatalogRemovedFromLiveView ignored -> catalogRemovedObject;
				case HostSystemEvent.CatalogSchemaUpdated ignored -> catalogSchemaUpdatedObject;
				case EngineMutation<?> mutation -> {
					final GraphQLObjectType mutationType = registeredOutputMutations.get(mutation.getClass());
					if (mutationType == null) {
						throw new GenericEvitaInternalError(
							"No GraphQL object type registered for engine mutation `" +
								mutation.getClass().getName() + "`."
						);
					}
					yield mutationType;
				}
				case null, default -> throw new GenericEvitaInternalError(
					"Unsupported `ChangeSystemCapture#body` value: " +
						(source == null ? "null" : source.getClass().getName())
				);
			};
		};
		this.buildingContext.registerTypeResolver(bodyUnion, resolver);

		return bodyUnion;
	}

	@Nonnull
	private GraphQLObjectType buildChangeCatalogCaptureObject() {
		return ChangeCatalogCaptureDescriptor.THIS
			.to(this.objectBuilderTransformer)
			.field(ChangeCatalogCaptureDescriptor.BODY.to(this.fieldBuilderTransformer)
				// this should be scoped to CatalogBoundMutation only, but it contains almost every mutation
				// and with the current state of mutation descriptor, it is impossible to maintain correctly
		       .type(typeRef(MutationDescriptor.THIS_INTERFACE.name())))
			.build();
	}

	@Nonnull
	private GraphQLObjectType buildGenericChangeSystemCaptureObject() {
		this.buildingContext.registerDataFetcher(
			ChangeSystemCaptureDescriptor.THIS_GENERIC,
			ChangeSystemCaptureDescriptor.BODY_UNTYPED,
			ChangeSystemCaptureUntypedBodyDataFetcher.getInstance()
		);

		return ChangeSystemCaptureDescriptor.THIS_GENERIC
			.to(this.objectBuilderTransformer)
			.build();
	}

	@Nonnull
	private GraphQLObjectType buildGenericChangeCatalogCaptureObject() {
		this.buildingContext.registerDataFetcher(
			ChangeCatalogCaptureDescriptor.THIS_GENERIC,
			ChangeCatalogCaptureDescriptor.BODY_UNTYPED,
			new ChangeCatalogCaptureUntypedBodyDataFetcher(OBJECT_MAPPER)
		);

		return ChangeCatalogCaptureDescriptor.THIS_GENERIC
			.to(this.objectBuilderTransformer)
			.build();
	}

	@Nonnull
	private BuiltFieldDescriptor buildLivenessField() {
		return new BuiltFieldDescriptor(
			SystemRootDescriptor.LIVENESS.to(this.staticEndpointBuilderTransformer).build(),
			new AsyncDataFetcher(
				LivenessDataFetcher.getInstance(),
				this.buildingContext.getConfig(),
				this.buildingContext.getTracingContext(),
				this.buildingContext.getEvita()
			)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildCatalogField() {
		final GraphQLFieldDefinition catalogField = SystemRootDescriptor.CATALOG
			.to(this.staticEndpointBuilderTransformer)
			.argument(CatalogQueryHeaderDescriptor.NAME.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			catalogField,
			new AsyncDataFetcher(
				new CatalogDataFetcher(this.evita),
				this.buildingContext.getConfig(),
				this.buildingContext.getTracingContext(),
				this.buildingContext.getEvita()
			)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildCatalogsField() {
		return new BuiltFieldDescriptor(
			SystemRootDescriptor.CATALOGS.to(this.staticEndpointBuilderTransformer).build(),
			new AsyncDataFetcher(
				new CatalogsDataFetcher(this.evita),
				this.buildingContext.getConfig(),
				this.buildingContext.getTracingContext(),
				this.buildingContext.getEvita()
			)
		);
	}

	/**
	 * Registers the blocking and `...WithProgress` engine mutations. The blocking ones wait until the operation
	 * finishes and return the resulting catalog, the `...WithProgress` ones return a progress handle as soon as the
	 * engine accepts the operation. Both are wrapped in {@link AsyncDataFetcher} so they run on the transaction pool
	 * rather than on the thread executing the GraphQL request.
	 */
	private void registerEngineMutationFields() {
		final List<PropertyDescriptor> nameArgument = List.of(CatalogNameMutationHeaderDescriptor.NAME);
		final List<PropertyDescriptor> renameArguments = List.of(
			RenameCatalogMutationHeaderDescriptor.NAME, RenameCatalogMutationHeaderDescriptor.NEW_NAME
		);
		final List<PropertyDescriptor> duplicateArguments = List.of(
			DuplicateCatalogMutationHeaderDescriptor.NAME, DuplicateCatalogMutationHeaderDescriptor.NEW_NAME
		);
		final List<PropertyDescriptor> replaceArguments = List.of(
			ReplaceCatalogMutationHeaderDescriptor.NAME_TO_BE_REPLACED,
			ReplaceCatalogMutationHeaderDescriptor.NAME_TO_BE_REPLACED_WITH
		);

		registerEngineMutationField(
			SystemRootDescriptor.CREATE_NEW_CATALOG, nameArgument, new CreateNewCatalogMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.ACTIVATE_CATALOG, nameArgument, new ActivateCatalogMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.ACTIVATE_CATALOG_WITH_PROGRESS, nameArgument,
			new ActivateCatalogWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.DEACTIVATE_CATALOG, nameArgument, new DeactivateCatalogMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.DEACTIVATE_CATALOG_WITH_PROGRESS, nameArgument,
			new DeactivateCatalogWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.DELETE_CATALOG_IF_EXISTS, nameArgument,
			new DeleteCatalogIfExistsMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.DELETE_CATALOG_IF_EXISTS_WITH_PROGRESS, nameArgument,
			new DeleteCatalogIfExistsWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.DUPLICATE_CATALOG, duplicateArguments,
			new DuplicateCatalogMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.DUPLICATE_CATALOG_WITH_PROGRESS, duplicateArguments,
			new DuplicateCatalogWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.MAKE_CATALOG_ALIVE, nameArgument, new MakeCatalogAliveMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.MAKE_CATALOG_ALIVE_WITH_PROGRESS, nameArgument,
			new MakeCatalogAliveWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.MAKE_CATALOG_IMMUTABLE, nameArgument,
			new MakeCatalogImmutableMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.MAKE_CATALOG_IMMUTABLE_WITH_PROGRESS, nameArgument,
			new MakeCatalogImmutableWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.MAKE_CATALOG_MUTABLE, nameArgument,
			new MakeCatalogMutableMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.MAKE_CATALOG_MUTABLE_WITH_PROGRESS, nameArgument,
			new MakeCatalogMutableWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.RENAME_CATALOG, renameArguments, new RenameCatalogMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.RENAME_CATALOG_WITH_PROGRESS, renameArguments,
			new RenameCatalogWithProgressMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.REPLACE_CATALOG, replaceArguments, new ReplaceCatalogMutatingDataFetcher(this.evita)
		);
		registerEngineMutationField(
			SystemRootDescriptor.REPLACE_CATALOG_WITH_PROGRESS, replaceArguments,
			new ReplaceCatalogWithProgressMutatingDataFetcher(this.evita)
		);
	}

	/**
	 * Registers a mutation field with the given arguments, its data fetcher wrapped in {@link AsyncDataFetcher}.
	 */
	private void registerEngineMutationField(
		@Nonnull EndpointDescriptor endpoint,
		@Nonnull List<PropertyDescriptor> arguments,
		@Nonnull DataFetcher<?> dataFetcher
	) {
		final GraphQLFieldDefinition.Builder fieldBuilder = endpoint.to(this.staticEndpointBuilderTransformer);
		for (PropertyDescriptor argument : arguments) {
			fieldBuilder.argument(argument.to(this.argumentBuilderTransformer));
		}
		this.buildingContext.registerMutationField(
			new BuiltFieldDescriptor(
				fieldBuilder.build(),
				new AsyncDataFetcher(
					dataFetcher,
					this.buildingContext.getConfig(),
					this.buildingContext.getTracingContext(),
					this.buildingContext.getEvita()
				)
			)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildOnEngineMutationProgressChangeField() {
		final GraphQLFieldDefinition onEngineMutationProgressChangeField =
			SystemRootDescriptor.ON_ENGINE_MUTATION_PROGRESS_CHANGE
				.to(this.staticEndpointBuilderTransformer)
				.argument(
					OnEngineMutationProgressChangeSubscriptionHeaderDescriptor.PROGRESS_ID
						.to(this.argumentBuilderTransformer)
				)
				.build();

		return new BuiltFieldDescriptor(
			onEngineMutationProgressChangeField,
			new OnEngineMutationProgressChangeSubscribingDataFetcher(this.evita)
		);
	}

	/**
	 * Registers the object types of the management part of the API: task statuses, files of the export storage,
	 * their pages, and the polled status of an engine operation.
	 */
	private void registerManagementTypes() {
		this.buildingContext.registerDataFetcher(
			TaskStatusDescriptor.THIS, TaskStatusDescriptor.SETTINGS, TaskSettingsDataFetcher.getInstance()
		);
		this.buildingContext.registerDataFetcher(
			TaskStatusDescriptor.THIS, TaskStatusDescriptor.RESULT_FILE, TaskResultFileDataFetcher.getInstance()
		);
		this.buildingContext.registerDataFetcher(
			TaskStatusDescriptor.THIS, TaskStatusDescriptor.RESULT_TEXT, TaskResultTextDataFetcher.getInstance()
		);
		this.buildingContext.registerType(TaskStatusDescriptor.THIS.to(this.objectBuilderTransformer).build());
		this.buildingContext.registerType(TaskStatusPageDescriptor.THIS.to(this.objectBuilderTransformer).build());

		final GraphQLObjectType.Builder fileObjectBuilder =
			GraphQLFileForFetchDescriptor.THIS.to(this.objectBuilderTransformer);
		this.buildingContext.registerFieldToObject(
			GraphQLFileForFetchDescriptor.THIS,
			fileObjectBuilder,
			new BuiltFieldDescriptor(
				GraphQLFileForFetchDescriptor.DOWNLOAD_URL.to(this.fieldBuilderTransformer).build(),
				FileDownloadUrlDataFetcher.getInstance()
			)
		);
		this.buildingContext.registerType(fileObjectBuilder.build());
		this.buildingContext.registerType(FileForFetchPageDescriptor.THIS.to(this.objectBuilderTransformer).build());

		this.buildingContext.registerDataFetcher(
			EngineMutationProgressStatusDescriptor.THIS, EngineMutationProgressStatusDescriptor.FAILED,
			EngineMutationFailedDataFetcher.getInstance()
		);
		this.buildingContext.registerType(
			EngineMutationProgressStatusDescriptor.THIS.to(this.objectBuilderTransformer).build()
		);
	}

	/**
	 * Registers the management queries and mutations: backups, restores, server tasks and files of the export
	 * storage.
	 */
	private void registerManagementFields() {
		registerManagementMutationField(
			SystemRootDescriptor.BACKUP_CATALOG,
			List.of(
				BackupCatalogMutationHeaderDescriptor.NAME,
				BackupCatalogMutationHeaderDescriptor.PAST_MOMENT,
				BackupCatalogMutationHeaderDescriptor.CATALOG_VERSION,
				BackupCatalogMutationHeaderDescriptor.INCLUDING_WAL
			),
			new BackupCatalogMutatingDataFetcher(this.evita)
		);
		registerManagementMutationField(
			SystemRootDescriptor.FULL_BACKUP_CATALOG,
			List.of(FullBackupCatalogMutationHeaderDescriptor.NAME),
			new FullBackupCatalogMutatingDataFetcher(this.evita)
		);
		registerManagementMutationField(
			SystemRootDescriptor.RESTORE_CATALOG_FROM_FILE,
			List.of(
				RestoreCatalogFromFileMutationHeaderDescriptor.NAME,
				RestoreCatalogFromFileMutationHeaderDescriptor.FILE_ID
			),
			new RestoreCatalogFromFileMutatingDataFetcher(this.evita)
		);
		registerManagementMutationField(
			SystemRootDescriptor.RESTORE_CATALOG_TO_VERSION,
			List.of(
				RestoreCatalogToVersionMutationHeaderDescriptor.NAME,
				RestoreCatalogToVersionMutationHeaderDescriptor.PAST_MOMENT,
				RestoreCatalogToVersionMutationHeaderDescriptor.CATALOG_VERSION,
				RestoreCatalogToVersionMutationHeaderDescriptor.TARGET_CATALOG_NAME
			),
			new RestoreCatalogToVersionMutatingDataFetcher(this.evita)
		);
		registerManagementMutationField(
			SystemRootDescriptor.CANCEL_TASK,
			List.of(CancelTaskMutationHeaderDescriptor.TASK_ID),
			new CancelTaskMutatingDataFetcher(this.evita)
		);
		registerManagementMutationField(
			SystemRootDescriptor.DELETE_FILE,
			List.of(DeleteFileMutationHeaderDescriptor.FILE_ID),
			new DeleteFileMutatingDataFetcher(this.evita)
		);

		this.buildingContext.registerQueryField(
			buildManagementField(
				SystemRootDescriptor.TASKS,
				List.of(
					TasksQueryHeaderDescriptor.PAGE_NUMBER, TasksQueryHeaderDescriptor.PAGE_SIZE,
					TasksQueryHeaderDescriptor.TASK_TYPES, TasksQueryHeaderDescriptor.STATES
				),
				new TasksDataFetcher(this.evita)
			)
		);
		this.buildingContext.registerQueryField(
			buildManagementField(
				SystemRootDescriptor.TASK,
				List.of(TaskQueryHeaderDescriptor.TASK_ID),
				new TaskDataFetcher(this.evita)
			)
		);
		this.buildingContext.registerQueryField(
			buildManagementField(
				SystemRootDescriptor.FILES,
				List.of(
					FilesQueryHeaderDescriptor.PAGE_NUMBER, FilesQueryHeaderDescriptor.PAGE_SIZE,
					FilesQueryHeaderDescriptor.ORIGINS
				),
				new FilesDataFetcher(this.evita)
			)
		);
		this.buildingContext.registerQueryField(
			buildManagementField(
				SystemRootDescriptor.FILE,
				List.of(FileQueryHeaderDescriptor.FILE_ID),
				new FileDataFetcher(this.evita)
			)
		);
		this.buildingContext.registerQueryField(
			buildManagementField(
				SystemRootDescriptor.ENGINE_MUTATION_PROGRESS,
				List.of(EngineMutationProgressQueryHeaderDescriptor.PROGRESS_ID),
				new EngineMutationProgressDataFetcher(this.evita)
			)
		);
	}

	/**
	 * Registers a management mutation field.
	 */
	private void registerManagementMutationField(
		@Nonnull EndpointDescriptor endpoint,
		@Nonnull List<PropertyDescriptor> arguments,
		@Nonnull DataFetcher<?> dataFetcher
	) {
		this.buildingContext.registerMutationField(buildManagementField(endpoint, arguments, dataFetcher));
	}

	/**
	 * Builds a management field with the given arguments, its data fetcher wrapped in {@link AsyncDataFetcher}.
	 */
	@Nonnull
	private BuiltFieldDescriptor buildManagementField(
		@Nonnull EndpointDescriptor endpoint,
		@Nonnull List<PropertyDescriptor> arguments,
		@Nonnull DataFetcher<?> dataFetcher
	) {
		final GraphQLFieldDefinition.Builder fieldBuilder = endpoint.to(this.staticEndpointBuilderTransformer);
		for (PropertyDescriptor argument : arguments) {
			fieldBuilder.argument(argument.to(this.argumentBuilderTransformer));
		}
		return new BuiltFieldDescriptor(
			fieldBuilder.build(),
			new AsyncDataFetcher(
				dataFetcher,
				this.buildingContext.getConfig(),
				this.buildingContext.getTracingContext(),
				this.buildingContext.getEvita()
			)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildOnTaskStatusChangeField() {
		final GraphQLFieldDefinition field = SystemRootDescriptor.ON_TASK_STATUS_CHANGE
			.to(this.staticEndpointBuilderTransformer)
			.argument(OnTaskStatusChangeSubscriptionHeaderDescriptor.TASK_ID.to(this.argumentBuilderTransformer))
			.build();
		return new BuiltFieldDescriptor(field, new OnTaskStatusChangeSubscribingDataFetcher(this.taskStatusWatcher));
	}

	@Nonnull
	private BuiltFieldDescriptor buildOnSystemChangeField() {
		final GraphQLFieldDefinition onSystemChangeCaptureField = SystemRootDescriptor.ON_SYSTEM_CHANGE
			.to(this.staticEndpointBuilderTransformer)
			.argument(OnSystemChangeCaptureSubscriptionHeaderDescriptor.SINCE_VERSION.to(this.argumentBuilderTransformer))
			.argument(OnSystemChangeCaptureSubscriptionHeaderDescriptor.SINCE_INDEX.to(this.argumentBuilderTransformer))
			.argument(OnSystemChangeCaptureSubscriptionHeaderDescriptor.CRITERIA.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			onSystemChangeCaptureField,
			new OnSystemChangeCaptureSubscribingDataFetcher(this.evita)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildOnSystemChangeUntypedField() {
		final GraphQLFieldDefinition onSystemChangeCaptureField = SystemRootDescriptor.ON_SYSTEM_CHANGE_UNTYPED
			.to(this.staticEndpointBuilderTransformer)
			.argument(OnSystemChangeCaptureSubscriptionHeaderDescriptor.SINCE_VERSION.to(this.argumentBuilderTransformer))
			.argument(OnSystemChangeCaptureSubscriptionHeaderDescriptor.SINCE_INDEX.to(this.argumentBuilderTransformer))
			.argument(OnSystemChangeCaptureSubscriptionHeaderDescriptor.CRITERIA.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			onSystemChangeCaptureField,
			new OnSystemChangeCaptureSubscribingDataFetcher(this.evita)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildOnCatalogChangeField() {
		final GraphQLFieldDefinition onSystemChangeCaptureField = SystemRootDescriptor.ON_CATALOG_CHANGE
			.to(this.staticEndpointBuilderTransformer)
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.CATALOG_NAME.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.CATALOG_ID.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.SINCE_VERSION.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.SINCE_INDEX.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.CRITERIA.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			onSystemChangeCaptureField,
			new OnCatalogChangeCaptureSubscribingDataFetcher(this.evita)
		);
	}

	@Nonnull
	private BuiltFieldDescriptor buildOnCatalogChangeUntypedField() {
		final GraphQLFieldDefinition onSystemChangeCaptureField = SystemRootDescriptor.ON_CATALOG_CHANGE_UNTYPED
			.to(this.staticEndpointBuilderTransformer)
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.CATALOG_NAME.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.CATALOG_ID.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.SINCE_VERSION.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.SINCE_INDEX.to(this.argumentBuilderTransformer))
			.argument(OnCatalogChangeCaptureSubscriptionHeaderDescriptor.CRITERIA.to(this.argumentBuilderTransformer))
			.build();

		return new BuiltFieldDescriptor(
			onSystemChangeCaptureField,
			new OnCatalogChangeCaptureSubscribingDataFetcher(this.evita)
		);
	}
}
