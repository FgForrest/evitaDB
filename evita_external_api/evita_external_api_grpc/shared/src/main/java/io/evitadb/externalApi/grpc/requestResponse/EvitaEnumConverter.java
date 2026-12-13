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

package io.evitadb.externalApi.grpc.requestResponse;

import io.evitadb.api.requestResponse.schema.ReferenceSearchMode;
import io.evitadb.api.requestResponse.schema.mutation.reference.ScopedReferenceSearchMode;
import io.evitadb.externalApi.grpc.generated.GrpcReferenceSearchMode;
import io.evitadb.externalApi.grpc.generated.GrpcReferenceSearchModes;
import io.evitadb.externalApi.grpc.generated.GrpcScopedReferenceSearchMode;
import io.evitadb.api.CatalogState;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.observability.HealthProblem;
import io.evitadb.api.observability.ReadinessState;
import io.evitadb.api.query.filter.AttributeSpecialValue;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.TraversalMode;
import io.evitadb.api.query.require.*;
import io.evitadb.api.requestResponse.cdc.CaptureArea;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.Operation;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.*;
import io.evitadb.api.requestResponse.extraResult.FulltextTermExactness;
import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.OrderingStatus;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.StepKind;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.WeightOrigin;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolutionOverride;
import io.evitadb.api.requestResponse.mutation.conflict.GranularConflictPolicy;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EntityAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.OrderBehaviour;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough.WordMatch;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedAttributeFilterAccelerators;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ScopedGlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingContent;
import io.evitadb.api.statistics.CatalogStatisticsComponent;
import io.evitadb.api.statistics.ComponentAvailability;
import io.evitadb.api.statistics.AttributeIndexType;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.statistics.IndexBrowseOrdering;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.api.statistics.StoragePartGroup;
import io.evitadb.api.statistics.StoragePartKind;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.dataType.ContainerType;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.generated.GrpcEntityExplanation.*;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.GrpcRankingOrderingStatus;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.GrpcRankingStepKind;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.GrpcRankingWeightOrigin;
import io.evitadb.externalApi.grpc.generated.GrpcTextMatchingExplanation.*;
import io.evitadb.utils.NamingConvention;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static io.evitadb.externalApi.grpc.generated.GrpcTaskSimplifiedState.*;
import static io.evitadb.externalApi.grpc.generated.GrpcTrafficRecordingContent.TRAFFIC_RECORDING_BODY;
import static io.evitadb.externalApi.grpc.generated.GrpcTrafficRecordingContent.TRAFFIC_RECORDING_HEADER;
import static java.util.Optional.empty;
import static java.util.Optional.of;

/**
 * Class contains static methods for converting enums from and to gRPC representation.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class EvitaEnumConverter {

	/**
	 * Converts {@link GrpcCatalogState} to {@link CatalogState}.
	 */
	@Nonnull
	public static CatalogState toCatalogState(@Nonnull GrpcCatalogState grpcCatalogState) {
		return switch (grpcCatalogState) {
			case WARMING_UP -> CatalogState.WARMING_UP;
			case ALIVE -> CatalogState.ALIVE;
			case CORRUPTED -> CatalogState.CORRUPTED;
			case INACTIVE -> CatalogState.INACTIVE;
			case GOING_ALIVE -> CatalogState.GOING_ALIVE;
			case BEING_ACTIVATED -> CatalogState.BEING_ACTIVATED;
			case BEING_DEACTIVATED -> CatalogState.BEING_DEACTIVATED;
			case BEING_CREATED -> CatalogState.BEING_CREATED;
			case BEING_DELETED -> CatalogState.BEING_DELETED;
			case MISSING -> CatalogState.MISSING;
			case OUT_OF_DATE -> CatalogState.OUT_OF_DATE;
			case BEING_UPGRADED -> CatalogState.BEING_UPGRADED;
			case UNKNOWN_CATALOG_STATE, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote catalog state: " + grpcCatalogState);
		};
	}

	/**
	 * Converts {@link CatalogState} to {@link GrpcCatalogState}.
	 */
	@Nonnull
	public static GrpcCatalogState toGrpcCatalogState(@Nullable CatalogState catalogState) {
		if (catalogState == null) {
			return GrpcCatalogState.UNKNOWN_CATALOG_STATE;
		}
		return switch (catalogState) {
			case WARMING_UP -> GrpcCatalogState.WARMING_UP;
			case ALIVE -> GrpcCatalogState.ALIVE;
			case INACTIVE -> GrpcCatalogState.INACTIVE;
			case CORRUPTED -> GrpcCatalogState.CORRUPTED;
			case GOING_ALIVE -> GrpcCatalogState.GOING_ALIVE;
			case BEING_ACTIVATED -> GrpcCatalogState.BEING_ACTIVATED;
			case BEING_DEACTIVATED -> GrpcCatalogState.BEING_DEACTIVATED;
			case BEING_DELETED -> GrpcCatalogState.BEING_DELETED;
			case BEING_CREATED -> GrpcCatalogState.BEING_CREATED;
			case MISSING -> GrpcCatalogState.MISSING;
			case OUT_OF_DATE -> GrpcCatalogState.OUT_OF_DATE;
			case BEING_UPGRADED -> GrpcCatalogState.BEING_UPGRADED;
		};
	}

	/**
	 * Converts {@link GrpcQueryPriceMode} to {@link QueryPriceMode}.
	 *
	 * @param grpcQueryPriceMode the {@link GrpcQueryPriceMode} to be converted
	 * @return the converted {@link QueryPriceMode}
	 * @throws EvitaInvalidUsageException if the remote query price mode is unrecognized
	 */
	@Nonnull
	public static QueryPriceMode toQueryPriceMode(@Nonnull GrpcQueryPriceMode grpcQueryPriceMode) {
		return switch (grpcQueryPriceMode) {
			case WITH_TAX -> QueryPriceMode.WITH_TAX;
			case WITHOUT_TAX -> QueryPriceMode.WITHOUT_TAX;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote query price mode: " + grpcQueryPriceMode);
		};
	}

	/**
	 * Converts {@link QueryPriceMode} to {@link GrpcQueryPriceMode}.
	 *
	 * @param queryPriceMode the {@link QueryPriceMode} to be converted
	 * @return the converted {@link GrpcQueryPriceMode}
	 */
	@Nonnull
	public static GrpcQueryPriceMode toGrpcQueryPriceMode(@Nonnull QueryPriceMode queryPriceMode) {
		return switch (queryPriceMode) {
			case WITH_TAX -> GrpcQueryPriceMode.WITH_TAX;
			case WITHOUT_TAX -> GrpcQueryPriceMode.WITHOUT_TAX;
		};
	}

	/**
	 * Converts {@link GrpcPriceContentMode} to {@link PriceContentMode}.
	 *
	 * @param grpcPriceContentMode the {@link GrpcPriceContentMode} to be converted
	 * @return the converted {@link PriceContentMode}
	 * @throws EvitaInvalidUsageException if an unrecognized remote price content mode is encountered
	 */
	@Nonnull
	public static PriceContentMode toPriceContentMode(@Nonnull GrpcPriceContentMode grpcPriceContentMode) {
		return switch (grpcPriceContentMode) {
			case FETCH_NONE -> PriceContentMode.NONE;
			case RESPECTING_FILTER -> PriceContentMode.RESPECTING_FILTER;
			case ALL -> PriceContentMode.ALL;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote price content mode: " + grpcPriceContentMode);
		};
	}

	/**
	 * Converts {@link PriceContentMode} to {@link GrpcPriceContentMode}.
	 *
	 * @param priceContentMode the {@link PriceContentMode} to be converted
	 * @return the converted {@link GrpcPriceContentMode}
	 */
	@Nonnull
	public static GrpcPriceContentMode toGrpcPriceContentMode(@Nonnull PriceContentMode priceContentMode) {
		return switch (priceContentMode) {
			case NONE -> GrpcPriceContentMode.FETCH_NONE;
			case RESPECTING_FILTER -> GrpcPriceContentMode.RESPECTING_FILTER;
			case ALL -> GrpcPriceContentMode.ALL;
		};
	}

	/**
	 * Converts {@link GrpcOrderDirection} to {@link OrderDirection}.
	 *
	 * @param grpcOrderDirection the {@link GrpcOrderDirection} to be converted
	 * @return the converted {@link OrderDirection}
	 * @throws EvitaInvalidUsageException if the remote order direction is unrecognized
	 */
	@Nonnull
	public static OrderDirection toOrderDirection(@Nonnull GrpcOrderDirection grpcOrderDirection) {
		return switch (grpcOrderDirection) {
			case ASC -> OrderDirection.ASC;
			case DESC -> OrderDirection.DESC;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote order direction: " + grpcOrderDirection);
		};
	}

	/**
	 * Converts {@link OrderDirection} to {@link GrpcOrderDirection}.
	 *
	 * @param orderDirection the {@link OrderDirection} to be converted
	 * @return the converted {@link GrpcOrderDirection}
	 */
	@Nonnull
	public static GrpcOrderDirection toGrpcOrderDirection(@Nonnull OrderDirection orderDirection) {
		return switch (orderDirection) {
			case ASC -> GrpcOrderDirection.ASC;
			case DESC -> GrpcOrderDirection.DESC;
		};
	}

	/**
	 * Converts {@link GrpcOrderBehaviour} to {@link OrderBehaviour}.
	 *
	 * @param grpcOrderBehaviour the {@link GrpcOrderBehaviour} to be converted
	 * @return the converted {@link OrderBehaviour}
	 * @throws EvitaInvalidUsageException if the remote order behaviour is unrecognized
	 */
	@Nonnull
	public static OrderBehaviour toOrderBehaviour(@Nonnull GrpcOrderBehaviour grpcOrderBehaviour) {
		return switch (grpcOrderBehaviour) {
			case NULLS_FIRST -> OrderBehaviour.NULLS_FIRST;
			case NULLS_LAST -> OrderBehaviour.NULLS_LAST;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote order behaviour: " + grpcOrderBehaviour);
		};
	}

	/**
	 * Converts {@link OrderBehaviour} to {@link GrpcOrderBehaviour}.
	 *
	 * @param orderBehaviour the {@link OrderBehaviour} to be converted
	 * @return the converted {@link GrpcOrderBehaviour}
	 * @throws IllegalArgumentException if the order behaviour is unrecognized
	 */
	@Nonnull
	public static GrpcOrderBehaviour toGrpcOrderBehaviour(@Nonnull OrderBehaviour orderBehaviour) {
		return switch (orderBehaviour) {
			case NULLS_FIRST -> GrpcOrderBehaviour.NULLS_FIRST;
			case NULLS_LAST -> GrpcOrderBehaviour.NULLS_LAST;
		};
	}

	/**
	 * Converts {@link GrpcEmptyHierarchicalEntityBehaviour} to {@link EmptyHierarchicalEntityBehaviour}.
	 *
	 * @param grpcEmptyHierarchicalEntityBehaviour the {@link GrpcEmptyHierarchicalEntityBehaviour} to be converted
	 * @return the converted {@link EmptyHierarchicalEntityBehaviour}
	 * @throws EvitaInvalidUsageException if the remote empty hierarchical entity behaviour is unrecognized
	 */
	@Nonnull
	public static EmptyHierarchicalEntityBehaviour toEmptyHierarchicalEntityBehaviour(@Nonnull GrpcEmptyHierarchicalEntityBehaviour grpcEmptyHierarchicalEntityBehaviour) {
		return switch (grpcEmptyHierarchicalEntityBehaviour) {
			case LEAVE_EMPTY -> EmptyHierarchicalEntityBehaviour.LEAVE_EMPTY;
			case REMOVE_EMPTY -> EmptyHierarchicalEntityBehaviour.REMOVE_EMPTY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote empty hierarchical entity behaviour: " + grpcEmptyHierarchicalEntityBehaviour);
		};
	}

	/**
	 * Converts {@link EmptyHierarchicalEntityBehaviour} to {@link GrpcEmptyHierarchicalEntityBehaviour}.
	 *
	 * @param emptyHierarchicalEntityBehaviour the {@link EmptyHierarchicalEntityBehaviour} to be converted
	 * @return the converted {@link GrpcEmptyHierarchicalEntityBehaviour}
	 */
	@Nonnull
	public static GrpcEmptyHierarchicalEntityBehaviour toGrpcEmptyHierarchicalEntityBehaviour(@Nonnull EmptyHierarchicalEntityBehaviour emptyHierarchicalEntityBehaviour) {
		return switch (emptyHierarchicalEntityBehaviour) {
			case LEAVE_EMPTY -> GrpcEmptyHierarchicalEntityBehaviour.LEAVE_EMPTY;
			case REMOVE_EMPTY -> GrpcEmptyHierarchicalEntityBehaviour.REMOVE_EMPTY;
		};
	}

	/**
	 * Converts {@link GrpcStatisticsBase} to {@link StatisticsBase}.
	 *
	 * @param grpcStatisticsBase the {@link GrpcStatisticsBase} to be converted
	 * @return the converted {@link StatisticsBase}
	 * @throws EvitaInvalidUsageException if the remote statistics base is unrecognized
	 */
	@Nonnull
	public static StatisticsBase toStatisticsBase(@Nonnull GrpcStatisticsBase grpcStatisticsBase) {
		return switch (grpcStatisticsBase) {
			case COMPLETE_FILTER -> StatisticsBase.COMPLETE_FILTER;
			case WITHOUT_USER_FILTER -> StatisticsBase.WITHOUT_USER_FILTER;
			case COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER -> StatisticsBase.COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote statistics base: " + grpcStatisticsBase);
		};
	}

	/**
	 * Converts {@link StatisticsBase} to {@link GrpcStatisticsBase}.
	 *
	 * @param statisticsBase the {@link StatisticsBase} to be converted
	 * @return the converted {@link GrpcStatisticsBase}
	 */
	@Nonnull
	public static GrpcStatisticsBase toGrpcStatisticsBase(@Nonnull StatisticsBase statisticsBase) {
		return switch (statisticsBase) {
			case COMPLETE_FILTER -> GrpcStatisticsBase.COMPLETE_FILTER;
			case WITHOUT_USER_FILTER -> GrpcStatisticsBase.WITHOUT_USER_FILTER;
			case COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER -> GrpcStatisticsBase.COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER;
		};
	}

	/**
	 * Converts {@link GrpcStatisticsType} to {@link StatisticsType}.
	 *
	 * @param grpcStatisticsType the {@link GrpcStatisticsType} to be converted
	 * @return the converted {@link StatisticsType}
	 * @throws EvitaInvalidUsageException if the given grpcStatisticsType is unrecognized
	 */
	@Nonnull
	public static StatisticsType toStatisticsType(@Nonnull GrpcStatisticsType grpcStatisticsType) {
		return switch (grpcStatisticsType) {
			case CHILDREN_COUNT -> StatisticsType.CHILDREN_COUNT;
			case QUERIED_ENTITY_COUNT -> StatisticsType.QUERIED_ENTITY_COUNT;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote statistics type: " + grpcStatisticsType);
		};
	}

	/**
	 * Converts {@link StatisticsType} to {@link GrpcStatisticsType}.
	 *
	 * @param statisticsType the {@link StatisticsType} to be converted
	 * @return the converted {@link GrpcStatisticsType}
	 */
	@Nonnull
	public static GrpcStatisticsType toGrpcStatisticsType(@Nonnull StatisticsType statisticsType) {
		return switch (statisticsType) {
			case CHILDREN_COUNT -> GrpcStatisticsType.CHILDREN_COUNT;
			case QUERIED_ENTITY_COUNT -> GrpcStatisticsType.QUERIED_ENTITY_COUNT;
		};
	}

	/**
	 * Converts {@link GrpcHistogramBehavior} to {@link HistogramBehavior}.
	 *
	 * @param grpcHistogramBehavior the {@link GrpcHistogramBehavior} to be converted
	 * @return the converted {@link HistogramBehavior}
	 * @throws EvitaInvalidUsageException if the given grpcHistogramBehavior is unrecognized
	 */
	@Nonnull
	public static HistogramBehavior toHistogramBehavior(@Nonnull GrpcHistogramBehavior grpcHistogramBehavior) {
		return switch (grpcHistogramBehavior) {
			case STANDARD -> HistogramBehavior.STANDARD;
			case OPTIMIZED -> HistogramBehavior.OPTIMIZED;
			case EQUALIZED -> HistogramBehavior.EQUALIZED;
			case EQUALIZED_OPTIMIZED -> HistogramBehavior.EQUALIZED_OPTIMIZED;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote histogram behavior: " + grpcHistogramBehavior);
		};
	}

	/**
	 * Converts {@link HistogramBehavior} to {@link GrpcHistogramBehavior}.
	 *
	 * @param histogramBehavior the {@link HistogramBehavior} to be converted
	 * @return the converted {@link GrpcHistogramBehavior}
	 */
	@Nonnull
	public static GrpcHistogramBehavior toGrpcHistogramBehavior(@Nonnull HistogramBehavior histogramBehavior) {
		return switch (histogramBehavior) {
			case STANDARD -> GrpcHistogramBehavior.STANDARD;
			case OPTIMIZED -> GrpcHistogramBehavior.OPTIMIZED;
			case EQUALIZED -> GrpcHistogramBehavior.EQUALIZED;
			case EQUALIZED_OPTIMIZED -> GrpcHistogramBehavior.EQUALIZED_OPTIMIZED;
		};
	}

	/**
	 * Converts {@link GrpcManagedReferencesBehaviour} to {@link ManagedReferencesBehaviour}.
	 *
	 * @param grpcManagedReferencesBehaviour the {@link GrpcManagedReferencesBehaviour} to be converted
	 * @return the converted {@link ManagedReferencesBehaviour}
	 * @throws EvitaInvalidUsageException if the given grpcManagedReferencesBehaviour is unrecognized
	 */
	@Nonnull
	public static ManagedReferencesBehaviour toManagedReferencesBehaviour(@Nonnull GrpcManagedReferencesBehaviour grpcManagedReferencesBehaviour) {
		return switch (grpcManagedReferencesBehaviour) {
			case ANY -> ManagedReferencesBehaviour.ANY;
			case EXISTING -> ManagedReferencesBehaviour.EXISTING;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote managed references behaviour: " + grpcManagedReferencesBehaviour);
		};
	}

	/**
	 * Converts {@link ManagedReferencesBehaviour} to {@link GrpcManagedReferencesBehaviour}.
	 *
	 * @param managedReferencesBehaviour the {@link ManagedReferencesBehaviour} to be converted
	 * @return the converted {@link GrpcManagedReferencesBehaviour}
	 */
	@Nonnull
	public static GrpcManagedReferencesBehaviour toGrpcManagedReferencesBehaviour(@Nonnull ManagedReferencesBehaviour managedReferencesBehaviour) {
		return switch (managedReferencesBehaviour) {
			case ANY -> GrpcManagedReferencesBehaviour.ANY;
			case EXISTING -> GrpcManagedReferencesBehaviour.EXISTING;
		};
	}

	/**
	 * Converts {@link GrpcHierarchyParentsBehaviour} to {@link HierarchyParentsBehaviour}.
	 *
	 * @param grpcHierarchyParentsBehaviour the {@link GrpcHierarchyParentsBehaviour} to be converted
	 * @return the converted {@link HierarchyParentsBehaviour}
	 * @throws EvitaInvalidUsageException if the given grpcHierarchyParentsBehaviour is unrecognized
	 */
	@Nonnull
	public static HierarchyParentsBehaviour toHierarchyParentsBehaviour(@Nonnull GrpcHierarchyParentsBehaviour grpcHierarchyParentsBehaviour) {
		return switch (grpcHierarchyParentsBehaviour) {
			case MATCHING -> HierarchyParentsBehaviour.MATCHING;
			case COMPLETE -> HierarchyParentsBehaviour.COMPLETE;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote hierarchy parents behaviour: " + grpcHierarchyParentsBehaviour);
		};
	}

	/**
	 * Converts {@link HierarchyParentsBehaviour} to {@link GrpcHierarchyParentsBehaviour}.
	 *
	 * @param hierarchyParentsBehaviour the {@link HierarchyParentsBehaviour} to be converted
	 * @return the converted {@link GrpcHierarchyParentsBehaviour}
	 */
	@Nonnull
	public static GrpcHierarchyParentsBehaviour toGrpcHierarchyParentsBehaviour(@Nonnull HierarchyParentsBehaviour hierarchyParentsBehaviour) {
		return switch (hierarchyParentsBehaviour) {
			case MATCHING -> GrpcHierarchyParentsBehaviour.MATCHING;
			case COMPLETE -> GrpcHierarchyParentsBehaviour.COMPLETE;
		};
	}

	/**
	 * Converts {@link GrpcAttributeSpecialValue} to {@link AttributeSpecialValue}.
	 *
	 * @param grpcAttributeSpecialValue the {@link GrpcAttributeSpecialValue} to be converted
	 * @return the converted {@link AttributeSpecialValue}
	 * @throws EvitaInvalidUsageException if the remote attribute special value is unrecognized
	 */
	@Nonnull
	public static AttributeSpecialValue toAttributeSpecialValue(@Nonnull GrpcAttributeSpecialValue grpcAttributeSpecialValue) {
		return switch (grpcAttributeSpecialValue) {
			case NULL -> AttributeSpecialValue.NULL;
			case NOT_NULL -> AttributeSpecialValue.NOT_NULL;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote attribute special value: " + grpcAttributeSpecialValue);
		};
	}

	/**
	 * Converts {@link AttributeSpecialValue} to {@link GrpcAttributeSpecialValue}.
	 *
	 * @param attributeSpecialValue the {@link AttributeSpecialValue} to be converted
	 * @return the converted {@link GrpcAttributeSpecialValue}
	 */
	@Nonnull
	public static GrpcAttributeSpecialValue toGrpcAttributeSpecialValue(@Nonnull AttributeSpecialValue attributeSpecialValue) {
		return switch (attributeSpecialValue) {
			case NULL -> GrpcAttributeSpecialValue.NULL;
			case NOT_NULL -> GrpcAttributeSpecialValue.NOT_NULL;
		};
	}

	/**
	 * Converts {@link GrpcFacetStatisticsDepth} to {@link FacetStatisticsDepth}.
	 *
	 * @param grpcFacetStatisticsDepth the {@link GrpcFacetStatisticsDepth} to be converted
	 * @return the converted {@link FacetStatisticsDepth}
	 */
	@Nonnull
	public static FacetStatisticsDepth toFacetStatisticsDepth(@Nonnull GrpcFacetStatisticsDepth grpcFacetStatisticsDepth) {
		return switch (grpcFacetStatisticsDepth) {
			case COUNTS -> FacetStatisticsDepth.COUNTS;
			case IMPACT -> FacetStatisticsDepth.IMPACT;
			case STATISTICS_NONE -> FacetStatisticsDepth.NONE;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote facet statistics depth: " + grpcFacetStatisticsDepth);
		};
	}

	/**
	 * Converts {@link FacetRelationType} to {@link GrpcFacetRelationType}.
	 *
	 * @param facetRelationType the {@link FacetRelationType} to be converted
	 * @return the converted {@link GrpcFacetRelationType}
	 */
	@Nonnull
	public static GrpcFacetRelationType toGrpcFacetRelationType(@Nonnull FacetRelationType facetRelationType) {
		return switch (facetRelationType) {
			case CONJUNCTION -> GrpcFacetRelationType.CONJUNCTION;
			case DISJUNCTION -> GrpcFacetRelationType.DISJUNCTION;
			case NEGATION -> GrpcFacetRelationType.NEGATION;
			case EXCLUSIVITY -> GrpcFacetRelationType.EXCLUSIVITY;
		};
	}

	/**
	 * Converts {@link GrpcFacetRelationType} to {@link FacetRelationType}.
	 *
	 * @param grpcFacetRelationType the {@link GrpcFacetRelationType} to be converted
	 * @return the converted {@link FacetRelationType}
	 */
	@Nonnull
	public static FacetRelationType toFacetRelationType(@Nonnull GrpcFacetRelationType grpcFacetRelationType) {
	    return switch (grpcFacetRelationType) {
	        case CONJUNCTION -> FacetRelationType.CONJUNCTION;
	        case DISJUNCTION -> FacetRelationType.DISJUNCTION;
	        case NEGATION -> FacetRelationType.NEGATION;
	        case EXCLUSIVITY -> FacetRelationType.EXCLUSIVITY;
	        default -> throw new GenericEvitaInternalError("Unrecognized remote facet relation type: " + grpcFacetRelationType);
	    };
	}

	/**
	 * Converts {@link FacetGroupRelationLevel} to {@link GrpcFacetGroupRelationLevel}.
	 *
	 * @param facetGroupRelationLevel the {@link FacetGroupRelationLevel} to be converted
	 * @return the converted {@link GrpcFacetGroupRelationLevel}
	 */
	@Nonnull
	public static GrpcFacetGroupRelationLevel toGrpcFacetGroupRelationLevel(@Nonnull FacetGroupRelationLevel facetGroupRelationLevel) {
		return switch (facetGroupRelationLevel) {
			case WITH_DIFFERENT_GROUPS -> GrpcFacetGroupRelationLevel.WITH_DIFFERENT_GROUPS;
			case WITH_DIFFERENT_FACETS_IN_GROUP -> GrpcFacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP;
		};
	}

	/**
	 * Converts {@link GrpcFacetGroupRelationLevel} to {@link FacetGroupRelationLevel}.
	 *
	 * @param grpcFacetGroupRelationLevel the {@link GrpcFacetGroupRelationLevel} to be converted
	 * @return the converted {@link FacetGroupRelationLevel}
	 */
	@Nonnull
	public static FacetGroupRelationLevel toFacetGroupRelationLevel(@Nonnull GrpcFacetGroupRelationLevel grpcFacetGroupRelationLevel) {
	    return switch (grpcFacetGroupRelationLevel) {
	        case WITH_DIFFERENT_GROUPS -> FacetGroupRelationLevel.WITH_DIFFERENT_GROUPS;
	        case WITH_DIFFERENT_FACETS_IN_GROUP -> FacetGroupRelationLevel.WITH_DIFFERENT_FACETS_IN_GROUP;
	        default -> throw new GenericEvitaInternalError("Unrecognized remote facet group relation level: " + grpcFacetGroupRelationLevel);
	    };
	}

	/**
	 * Converts {@link FacetStatisticsDepth} to {@link GrpcFacetStatisticsDepth}.
	 *
	 * @param facetStatisticsDepth the {@link FacetStatisticsDepth} to be converted
	 * @return the converted {@link GrpcFacetStatisticsDepth}
	 */
	@Nonnull
	public static GrpcFacetStatisticsDepth toGrpcFacetStatisticsDepth(@Nonnull FacetStatisticsDepth facetStatisticsDepth) {
		return switch (facetStatisticsDepth) {
			case NONE -> GrpcFacetStatisticsDepth.STATISTICS_NONE;
			case COUNTS -> GrpcFacetStatisticsDepth.COUNTS;
			case IMPACT -> GrpcFacetStatisticsDepth.IMPACT;
		};
	}

	/**
	 * Converts {@link TraversalMode} to {@link GrpcTraversalMode}.
	 *
	 * @param traversalMode the {@link TraversalMode} to be converted
	 * @return the converted {@link GrpcTraversalMode}
	 */
	@Nonnull
	public static GrpcTraversalMode toGrpcTraversalMode(@Nonnull TraversalMode traversalMode) {
		return switch (traversalMode) {
			case DEPTH_FIRST -> GrpcTraversalMode.DEPTH_FIRST;
			case BREADTH_FIRST -> GrpcTraversalMode.BREADTH_FIRST;
		};
	}

	/**
	 * Converts {@link GrpcTraversalMode} to {@link TraversalMode}.
	 *
	 * @param grpcTraversalMode the {@link GrpcTraversalMode} to be converted
	 * @return the converted {@link TraversalMode}
	 */
	@Nonnull
	public static TraversalMode toTraversalMode(@Nonnull GrpcTraversalMode grpcTraversalMode) {
		return switch (grpcTraversalMode) {
			case DEPTH_FIRST -> TraversalMode.DEPTH_FIRST;
			case BREADTH_FIRST -> TraversalMode.BREADTH_FIRST;
			default -> throw new GenericEvitaInternalError("Unrecognized remote traversal mode: " + grpcTraversalMode);
		};
	}

	/**
	 * Converts {@link GrpcPriceInnerRecordHandling} to {@link PriceInnerRecordHandling}.
	 *
	 * @param grpcPriceInnerRecordHandling the {@link GrpcPriceInnerRecordHandling} to be converted
	 * @return the converted {@link PriceInnerRecordHandling}
	 * @throws EvitaInvalidUsageException if the remote price inner record handling is unrecognized
	 */
	@Nonnull
	public static PriceInnerRecordHandling toPriceInnerRecordHandling(@Nonnull GrpcPriceInnerRecordHandling grpcPriceInnerRecordHandling) {
		return switch (grpcPriceInnerRecordHandling) {
			case NONE -> PriceInnerRecordHandling.NONE;
			case LOWEST_PRICE -> PriceInnerRecordHandling.LOWEST_PRICE;
			case SUM -> PriceInnerRecordHandling.SUM;
			case UNKNOWN -> PriceInnerRecordHandling.UNKNOWN;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote price inner record handling: " + grpcPriceInnerRecordHandling);
		};
	}

	/**
	 * Converts {@link PriceInnerRecordHandling} to {@link GrpcPriceInnerRecordHandling}.
	 *
	 * @param priceInnerRecordHandling the {@link PriceInnerRecordHandling} to be converted
	 * @return the converted {@link GrpcPriceInnerRecordHandling}
	 */
	@Nonnull
	public static GrpcPriceInnerRecordHandling toGrpcPriceInnerRecordHandling(@Nonnull PriceInnerRecordHandling priceInnerRecordHandling) {
		return switch (priceInnerRecordHandling) {
			case NONE -> GrpcPriceInnerRecordHandling.NONE;
			case LOWEST_PRICE -> GrpcPriceInnerRecordHandling.LOWEST_PRICE;
			case SUM -> GrpcPriceInnerRecordHandling.SUM;
			case UNKNOWN -> GrpcPriceInnerRecordHandling.UNKNOWN;
		};
	}

	/**
	 * Converts {@link GrpcCardinality} to {@link Cardinality}.
	 *
	 * @param grpcCardinality the {@link GrpcCardinality} to be converted
	 * @return the converted {@link Cardinality}, or empty if grpcCardinality is NOT_SPECIFIED or UNRECOGNIZED
	 */
	@Nonnull
	public static Optional<Cardinality> toCardinality(@Nonnull GrpcCardinality grpcCardinality) {
		return switch (grpcCardinality) {
			case ZERO_OR_ONE -> of(Cardinality.ZERO_OR_ONE);
			case EXACTLY_ONE -> of(Cardinality.EXACTLY_ONE);
			case ZERO_OR_MORE -> of(Cardinality.ZERO_OR_MORE);
			case ONE_OR_MORE -> of(Cardinality.ONE_OR_MORE);
			case ZERO_OR_MORE_WITH_DUPLICATES -> of(Cardinality.ZERO_OR_MORE_WITH_DUPLICATES);
			case ONE_OR_MORE_WITH_DUPLICATES -> of(Cardinality.ONE_OR_MORE_WITH_DUPLICATES);
			case NOT_SPECIFIED, UNRECOGNIZED -> empty();
		};
	}

	/**
	 * Converts {@link Cardinality} to {@link GrpcCardinality}.
	 *
	 * @param cardinality the {@link Cardinality} to be converted
	 * @return the converted {@link GrpcCardinality}, or {@link GrpcCardinality#NOT_SPECIFIED} if cardinality is null
	 */
	@Nonnull
	public static GrpcCardinality toGrpcCardinality(@Nullable Cardinality cardinality) {
		if (cardinality == null) {
			return GrpcCardinality.NOT_SPECIFIED;
		}
		return switch (cardinality) {
			case ZERO_OR_ONE -> GrpcCardinality.ZERO_OR_ONE;
			case EXACTLY_ONE -> GrpcCardinality.EXACTLY_ONE;
			case ZERO_OR_MORE -> GrpcCardinality.ZERO_OR_MORE;
			case ONE_OR_MORE -> GrpcCardinality.ONE_OR_MORE;
			case ZERO_OR_MORE_WITH_DUPLICATES -> GrpcCardinality.ZERO_OR_MORE_WITH_DUPLICATES;
			case ONE_OR_MORE_WITH_DUPLICATES -> GrpcCardinality.ONE_OR_MORE_WITH_DUPLICATES;
		};
	}

	/**
	 * Converts {@link GrpcCatalogEvolutionMode} to {@link CatalogEvolutionMode}.
	 *
	 * @param grpcEvolutionMode the {@link GrpcCatalogEvolutionMode} to be converted
	 * @return the converted {@link CatalogEvolutionMode}
	 * @throws EvitaInvalidUsageException if the remote evolution mode is unrecognized
	 */
	@Nonnull
	public static CatalogEvolutionMode toCatalogEvolutionMode(@Nonnull GrpcCatalogEvolutionMode grpcEvolutionMode) {
		return switch (grpcEvolutionMode) {
			case ADDING_ENTITY_TYPES -> CatalogEvolutionMode.ADDING_ENTITY_TYPES;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote evolution mode: " + grpcEvolutionMode);
		};
	}

	/**
	 * Converts {@link CatalogEvolutionMode} to {@link GrpcCatalogEvolutionMode}.
	 *
	 * @param evolutionMode the {@link CatalogEvolutionMode} to be converted
	 * @return the converted {@link GrpcCatalogEvolutionMode}
	 */
	@Nonnull
	public static GrpcCatalogEvolutionMode toGrpcCatalogEvolutionMode(@Nonnull CatalogEvolutionMode evolutionMode) {
		return switch (evolutionMode) {
			case ADDING_ENTITY_TYPES -> GrpcCatalogEvolutionMode.ADDING_ENTITY_TYPES;
		};
	}

	/**
	 * Converts {@link GrpcEvolutionMode} to {@link EvolutionMode}.
	 *
	 * @param grpcEvolutionMode the {@link GrpcEvolutionMode} to be converted
	 * @return the converted {@link EvolutionMode}
	 * @throws EvitaInvalidUsageException if the remote evolution mode is unrecognized
	 */
	@Nonnull
	public static EvolutionMode toEvolutionMode(@Nonnull GrpcEvolutionMode grpcEvolutionMode) {
		return switch (grpcEvolutionMode) {
			case ADAPT_PRIMARY_KEY_GENERATION -> EvolutionMode.ADAPT_PRIMARY_KEY_GENERATION;
			case ADDING_ATTRIBUTES -> EvolutionMode.ADDING_ATTRIBUTES;
			case ADDING_ASSOCIATED_DATA -> EvolutionMode.ADDING_ASSOCIATED_DATA;
			case ADDING_REFERENCES -> EvolutionMode.ADDING_REFERENCES;
			case ADDING_PRICES -> EvolutionMode.ADDING_PRICES;
			case ADDING_LOCALES -> EvolutionMode.ADDING_LOCALES;
			case ADDING_CURRENCIES -> EvolutionMode.ADDING_CURRENCIES;
			case ADDING_HIERARCHY -> EvolutionMode.ADDING_HIERARCHY;
			case UPDATING_REFERENCE_CARDINALITY -> EvolutionMode.UPDATING_REFERENCE_CARDINALITY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote evolution mode: " + grpcEvolutionMode);
		};
	}

	/**
	 * Converts {@link EvolutionMode} to {@link GrpcEvolutionMode}.
	 *
	 * @param evolutionMode the {@link EvolutionMode} to be converted
	 * @return the converted {@link GrpcEvolutionMode}
	 */
	@Nonnull
	public static GrpcEvolutionMode toGrpcEvolutionMode(@Nonnull EvolutionMode evolutionMode) {
		return switch (evolutionMode) {
			case ADAPT_PRIMARY_KEY_GENERATION -> GrpcEvolutionMode.ADAPT_PRIMARY_KEY_GENERATION;
			case ADDING_ATTRIBUTES -> GrpcEvolutionMode.ADDING_ATTRIBUTES;
			case ADDING_ASSOCIATED_DATA -> GrpcEvolutionMode.ADDING_ASSOCIATED_DATA;
			case ADDING_REFERENCES -> GrpcEvolutionMode.ADDING_REFERENCES;
			case ADDING_PRICES -> GrpcEvolutionMode.ADDING_PRICES;
			case ADDING_LOCALES -> GrpcEvolutionMode.ADDING_LOCALES;
			case ADDING_CURRENCIES -> GrpcEvolutionMode.ADDING_CURRENCIES;
			case ADDING_HIERARCHY -> GrpcEvolutionMode.ADDING_HIERARCHY;
			case UPDATING_REFERENCE_CARDINALITY -> GrpcEvolutionMode.UPDATING_REFERENCE_CARDINALITY;
		};
	}

	/**
	 * Converts {@link GrpcQueryPhase} to {@link QueryPhase}.
	 *
	 * @param grpcQueryPhase the {@link GrpcQueryPhase} to be converted
	 * @return the converted {@link QueryPhase}
	 * @throws EvitaInvalidUsageException if the remote query phase is unrecognized
	 */
	@Nonnull
	public static QueryPhase toQueryPhase(@Nonnull GrpcQueryPhase grpcQueryPhase) {
		return switch (grpcQueryPhase) {
			case OVERALL -> QueryPhase.OVERALL;
			case PLANNING -> QueryPhase.PLANNING;
			case PLANNING_NESTED_QUERY -> QueryPhase.PLANNING_NESTED_QUERY;
			case PLANNING_INDEX_USAGE -> QueryPhase.PLANNING_INDEX_USAGE;
			case PLANNING_FILTER -> QueryPhase.PLANNING_FILTER;
			case PLANNING_FILTER_NESTED_QUERY -> QueryPhase.PLANNING_FILTER_NESTED_QUERY;
			case PLANNING_FILTER_ALTERNATIVE -> QueryPhase.PLANNING_FILTER_ALTERNATIVE;
			case PLANNING_SORT -> QueryPhase.PLANNING_SORT;
			case PLANNING_SORT_ALTERNATIVE -> QueryPhase.PLANNING_SORT_ALTERNATIVE;
			case PLANNING_EXTRA_RESULT_FABRICATION -> QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION;
			case PLANNING_EXTRA_RESULT_FABRICATION_ALTERNATIVE -> QueryPhase.PLANNING_EXTRA_RESULT_FABRICATION_ALTERNATIVE;
			case EXECUTION -> QueryPhase.EXECUTION;
			case EXECUTION_PREFETCH -> QueryPhase.EXECUTION_PREFETCH;
			case EXECUTION_FILTER -> QueryPhase.EXECUTION_FILTER;
			case EXECUTION_FILTER_NESTED_QUERY -> QueryPhase.EXECUTION_FILTER_NESTED_QUERY;
			case EXECUTION_SORT_AND_SLICE -> QueryPhase.EXECUTION_SORT_AND_SLICE;
			case EXTRA_RESULTS_FABRICATION -> QueryPhase.EXTRA_RESULTS_FABRICATION;
			case EXTRA_RESULT_ITEM_FABRICATION -> QueryPhase.EXTRA_RESULT_ITEM_FABRICATION;
			case FETCHING -> QueryPhase.FETCHING;
			case FETCHING_REFERENCES -> QueryPhase.FETCHING_REFERENCES;
			case FETCHING_PARENTS -> QueryPhase.FETCHING_PARENTS;
			case FETCHING_REFERENCE_BODIES -> QueryPhase.FETCHING_REFERENCE_BODIES;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote query phase: " + grpcQueryPhase);
		};
	}

	/**
	 * Converts {@link QueryPhase} to {@link GrpcQueryPhase}.
	 *
	 * @param queryPhase the {@link QueryPhase} to be converted
	 * @return the converted {@link GrpcQueryPhase}
	 */
	@Nonnull
	public static GrpcQueryPhase toGrpcQueryPhase(@Nonnull QueryPhase queryPhase) {
		return switch (queryPhase) {
			case OVERALL -> GrpcQueryPhase.OVERALL;
			case PLANNING -> GrpcQueryPhase.PLANNING;
			case PLANNING_NESTED_QUERY -> GrpcQueryPhase.PLANNING_NESTED_QUERY;
			case PLANNING_INDEX_USAGE -> GrpcQueryPhase.PLANNING_INDEX_USAGE;
			case PLANNING_FILTER -> GrpcQueryPhase.PLANNING_FILTER;
			case PLANNING_FILTER_NESTED_QUERY -> GrpcQueryPhase.PLANNING_FILTER_NESTED_QUERY;
			case PLANNING_FILTER_ALTERNATIVE -> GrpcQueryPhase.PLANNING_FILTER_ALTERNATIVE;
			case PLANNING_SORT -> GrpcQueryPhase.PLANNING_SORT;
			case PLANNING_SORT_ALTERNATIVE -> GrpcQueryPhase.PLANNING_SORT_ALTERNATIVE;
			case PLANNING_EXTRA_RESULT_FABRICATION -> GrpcQueryPhase.PLANNING_EXTRA_RESULT_FABRICATION;
			case PLANNING_EXTRA_RESULT_FABRICATION_ALTERNATIVE ->
				GrpcQueryPhase.PLANNING_EXTRA_RESULT_FABRICATION_ALTERNATIVE;
			case EXECUTION -> GrpcQueryPhase.EXECUTION;
			case EXECUTION_PREFETCH -> GrpcQueryPhase.EXECUTION_PREFETCH;
			case EXECUTION_FILTER -> GrpcQueryPhase.EXECUTION_FILTER;
			case EXECUTION_FILTER_NESTED_QUERY -> GrpcQueryPhase.EXECUTION_FILTER_NESTED_QUERY;
			case EXECUTION_SORT_AND_SLICE -> GrpcQueryPhase.EXECUTION_SORT_AND_SLICE;
			case EXTRA_RESULTS_FABRICATION -> GrpcQueryPhase.EXTRA_RESULTS_FABRICATION;
			case EXTRA_RESULT_ITEM_FABRICATION -> GrpcQueryPhase.EXTRA_RESULT_ITEM_FABRICATION;
			case FETCHING -> GrpcQueryPhase.FETCHING;
			case FETCHING_REFERENCES -> GrpcQueryPhase.FETCHING_REFERENCES;
			case FETCHING_PARENTS -> GrpcQueryPhase.FETCHING_PARENTS;
			case FETCHING_REFERENCE_BODIES -> GrpcQueryPhase.FETCHING_REFERENCE_BODIES;
		};
	}

	/**
	 * Converts {@link GrpcEntityExistence} to {@link EntityExistence}.
	 *
	 * @param grpcEntityExistence the {@link GrpcEntityExistence} to be converted
	 * @return the converted {@link EntityExistence}
	 * @throws EvitaInvalidUsageException if the remote entity existence is unrecognized
	 */
	@Nonnull
	public static EntityExistence toEntityExistence(@Nonnull GrpcEntityExistence grpcEntityExistence) {
		return switch (grpcEntityExistence) {
			case MAY_EXIST -> EntityExistence.MAY_EXIST;
			case MUST_NOT_EXIST -> EntityExistence.MUST_NOT_EXIST;
			case MUST_EXIST -> EntityExistence.MUST_EXIST;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote entity existence: " + grpcEntityExistence);
		};
	}

	/**
	 * Converts {@link EntityExistence} to {@link GrpcEntityExistence}.
	 *
	 * @param entityExistence the {@link EntityExistence} to be converted
	 * @return the converted {@link GrpcEntityExistence}
	 */
	@Nonnull
	public static GrpcEntityExistence toGrpcEntityExistence(@Nonnull EntityExistence entityExistence) {
		return switch (entityExistence) {
			case MAY_EXIST -> GrpcEntityExistence.MAY_EXIST;
			case MUST_NOT_EXIST -> GrpcEntityExistence.MUST_NOT_EXIST;
			case MUST_EXIST -> GrpcEntityExistence.MUST_EXIST;
		};
	}

	/**
	 * Converts a subclass of {@link AttributeSchemaContract} to {@link GrpcAttributeSchemaType}.
	 *
	 * @param attributeSchemaClass the class of the attribute schema to be converted
	 * @return the converted {@link GrpcAttributeSchemaType}
	 * @throws GenericEvitaInternalError if the attribute schema type is unrecognized
	 */
	@Nonnull
	public static GrpcAttributeSchemaType toGrpcAttributeSchemaType(@Nonnull Class<? extends AttributeSchemaContract> attributeSchemaClass) {
		if (GlobalAttributeSchemaContract.class.isAssignableFrom(attributeSchemaClass)) {
			return GrpcAttributeSchemaType.GLOBAL_SCHEMA;
		} else if (EntityAttributeSchemaContract.class.isAssignableFrom(attributeSchemaClass)) {
			return GrpcAttributeSchemaType.ENTITY_SCHEMA;
		} else if (AttributeSchemaContract.class.isAssignableFrom(attributeSchemaClass)) {
			return GrpcAttributeSchemaType.REFERENCE_SCHEMA;
		} else {
			throw new GenericEvitaInternalError("Unrecognized attribute schema type: " + attributeSchemaClass);
		}
	}

	/**
	 * Converts {@link GrpcAttributeUniquenessType} to {@link AttributeUniquenessType}.
	 *
	 * @param type the {@link GrpcAttributeUniquenessType} to convert
	 * @return the converted {@link AttributeUniquenessType}
	 */
	@Nonnull
	public static AttributeUniquenessType toAttributeUniquenessType(@Nonnull GrpcAttributeUniquenessType type) {
		return switch (type) {
			case NOT_UNIQUE -> AttributeUniquenessType.NOT_UNIQUE;
			case UNIQUE_WITHIN_COLLECTION -> AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION;
			case UNIQUE_WITHIN_COLLECTION_LOCALE -> AttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote attribute uniqueness type: " + type);
		};
	}

	/**
	 * Converts {@link AttributeUniquenessType} to {@link GrpcAttributeUniquenessType}.
	 *
	 * @param type the {@link AttributeUniquenessType} to convert
	 * @return the converted {@link GrpcAttributeUniquenessType}
	 */
	@Nonnull
	public static GrpcAttributeUniquenessType toGrpcAttributeUniquenessType(@Nonnull AttributeUniquenessType type) {
		return switch (type) {
			case NOT_UNIQUE -> GrpcAttributeUniquenessType.NOT_UNIQUE;
			case UNIQUE_WITHIN_COLLECTION -> GrpcAttributeUniquenessType.UNIQUE_WITHIN_COLLECTION;
			case UNIQUE_WITHIN_COLLECTION_LOCALE -> GrpcAttributeUniquenessType.UNIQUE_WITHIN_COLLECTION_LOCALE;
		};
	}

	/**
	 * Converts {@link GrpcGlobalAttributeUniquenessType} to {@link GlobalAttributeUniquenessType}.
	 *
	 * @param type the {@link GrpcGlobalAttributeUniquenessType} to convert
	 * @return the converted {@link GlobalAttributeUniquenessType}
	 */
	@Nonnull
	public static GlobalAttributeUniquenessType toGlobalAttributeUniquenessType(@Nonnull GrpcGlobalAttributeUniquenessType type) {
		return switch (type) {
			case NOT_GLOBALLY_UNIQUE -> GlobalAttributeUniquenessType.NOT_UNIQUE;
			case UNIQUE_WITHIN_CATALOG -> GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG;
			case UNIQUE_WITHIN_CATALOG_LOCALE -> GlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote global attribute uniqueness type: " + type);
		};
	}

	/**
	 * Converts {@link GlobalAttributeUniquenessType} to {@link GrpcGlobalAttributeUniquenessType}.
	 *
	 * @param type the {@link GlobalAttributeUniquenessType} to convert
	 * @return the converted {@link GrpcGlobalAttributeUniquenessType}
	 */
	@Nonnull
	public static GrpcGlobalAttributeUniquenessType toGrpcGlobalAttributeUniquenessType(@Nonnull GlobalAttributeUniquenessType type) {
		return switch (type) {
			case NOT_UNIQUE -> GrpcGlobalAttributeUniquenessType.NOT_GLOBALLY_UNIQUE;
			case UNIQUE_WITHIN_CATALOG -> GrpcGlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG;
			case UNIQUE_WITHIN_CATALOG_LOCALE -> GrpcGlobalAttributeUniquenessType.UNIQUE_WITHIN_CATALOG_LOCALE;
		};
	}

	/**
	 * Converts a gRPC scoped attribute uniqueness type list to a domain model array. When the scoped list is empty
	 * (backward compatibility), falls back to the legacy single-value field wrapped in a default-scope array.
	 *
	 * @param scopedList   the gRPC scoped list (may be empty for legacy messages)
	 * @param defaultValue the legacy single-value field used as fallback
	 * @return array of scoped attribute uniqueness types
	 */
	@Nonnull
	public static ScopedAttributeUniquenessType[] toScopedAttributeUniquenessTypes(
		@Nonnull List<GrpcScopedAttributeUniquenessType> scopedList,
		@Nonnull GrpcAttributeUniquenessType defaultValue
	) {
		return scopedList.isEmpty() ?
			new ScopedAttributeUniquenessType[]{
				new ScopedAttributeUniquenessType(Scope.DEFAULT_SCOPE, toAttributeUniquenessType(defaultValue))
			}
			:
			scopedList
				.stream()
				.map(it -> new ScopedAttributeUniquenessType(toScope(it.getScope()), toAttributeUniquenessType(it.getUniquenessType())))
				.toArray(ScopedAttributeUniquenessType[]::new);
	}

	/**
	 * Converts a gRPC scoped global attribute uniqueness type list to a domain model array. When the scoped list
	 * is empty (backward compatibility), falls back to the legacy single-value field wrapped in a default-scope array.
	 *
	 * @param scopedList   the gRPC scoped list (may be empty for legacy messages)
	 * @param defaultValue the legacy single-value field used as fallback
	 * @return array of scoped global attribute uniqueness types
	 */
	@Nonnull
	public static ScopedGlobalAttributeUniquenessType[] toScopedGlobalAttributeUniquenessTypes(
		@Nonnull List<GrpcScopedGlobalAttributeUniquenessType> scopedList,
		@Nonnull GrpcGlobalAttributeUniquenessType defaultValue
	) {
		return scopedList.isEmpty() ?
			new ScopedGlobalAttributeUniquenessType[]{
				new ScopedGlobalAttributeUniquenessType(Scope.DEFAULT_SCOPE, toGlobalAttributeUniquenessType(defaultValue))
			}
			:
			scopedList
				.stream()
				.map(it -> new ScopedGlobalAttributeUniquenessType(toScope(it.getScope()), toGlobalAttributeUniquenessType(it.getUniquenessType())))
				.toArray(ScopedGlobalAttributeUniquenessType[]::new);
	}

	/**
	 * Converts {@link GrpcAttributeFilterAccelerator} to {@link AttributeFilterAccelerator}.
	 *
	 * @param accelerator the {@link GrpcAttributeFilterAccelerator} to convert
	 * @return the converted {@link AttributeFilterAccelerator}
	 * @throws EvitaInvalidUsageException when the accelerator is unknown to this side of the wire, or when the
	 *                                    unspecified default leaked into an `accelerators` list
	 */
	@Nonnull
	public static AttributeFilterAccelerator toAttributeFilterAccelerator(
		@Nonnull GrpcAttributeFilterAccelerator accelerator
	) {
		return switch (accelerator) {
			case ATTRIBUTE_FILTER_ACCELERATOR_SUBSTRING_SEARCH -> AttributeFilterAccelerator.SUBSTRING_SEARCH;
			case ATTRIBUTE_FILTER_ACCELERATOR_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote filter accelerator: " + accelerator);
		};
	}

	/**
	 * Converts {@link AttributeFilterAccelerator} to {@link GrpcAttributeFilterAccelerator}.
	 *
	 * @param accelerator the {@link AttributeFilterAccelerator} to convert
	 * @return the converted {@link GrpcAttributeFilterAccelerator}
	 */
	@Nonnull
	public static GrpcAttributeFilterAccelerator toGrpcAttributeFilterAccelerator(
		@Nonnull AttributeFilterAccelerator accelerator
	) {
		return switch (accelerator) {
			case SUBSTRING_SEARCH -> GrpcAttributeFilterAccelerator.ATTRIBUTE_FILTER_ACCELERATOR_SUBSTRING_SEARCH;
		};
	}

	/**
	 * Converts a gRPC scoped accelerator list to the domain model carriers. The field is optional on the wire - an
	 * older client or server simply never sends it - and proto3 renders that absence as an empty list, which is
	 * indistinguishable from "no acceleration anywhere". Both therefore map to `null`, the value every consumer
	 * already reads as "not provided".
	 *
	 * @param scopedList the gRPC scoped list, empty when the peer did not send the field
	 * @return array of scoped accelerators, or `null` when nothing was declared
	 */
	@Nullable
	public static ScopedAttributeFilterAccelerators[] toScopedAttributeFilterAccelerators(
		@Nonnull List<GrpcScopedAttributeFilterAccelerators> scopedList
	) {
		if (scopedList.isEmpty()) {
			return null;
		}
		final ScopedAttributeFilterAccelerators[] result = new ScopedAttributeFilterAccelerators[scopedList.size()];
		for (int i = 0; i < result.length; i++) {
			final GrpcScopedAttributeFilterAccelerators scopedAccelerators = scopedList.get(i);
			final List<GrpcAttributeFilterAccelerator> accelerators = scopedAccelerators.getAcceleratorsList();
			final AttributeFilterAccelerator[] converted = accelerators.isEmpty() ?
				ScopedAttributeFilterAccelerators.NO_ACCELERATORS :
				new AttributeFilterAccelerator[accelerators.size()];
			for (int j = 0; j < accelerators.size(); j++) {
				converted[j] = toAttributeFilterAccelerator(accelerators.get(j));
			}
			result[i] = new ScopedAttributeFilterAccelerators(toScope(scopedAccelerators.getScope()), converted);
		}
		return result;
	}

	/**
	 * Converts the domain model carriers to their gRPC form, one message per carrier. A carrier listing no accelerator
	 * at all is kept rather than dropped, so that a mutation carrying one round-trips through the wire unchanged. The
	 * *schema* direction never produces them - {@link
	 * io.evitadb.api.requestResponse.schema.dto.AttributeSchema#toAcceleratorsArray} omits scopes declaring nothing -
	 * so an attribute with no acceleration still serializes identically everywhere.
	 *
	 * @param acceleratorsInScopes the carriers to convert, may be null
	 * @return the gRPC form, empty when nothing is declared
	 */
	@Nonnull
	public static List<GrpcScopedAttributeFilterAccelerators> toGrpcScopedAttributeFilterAccelerators(
		@Nullable ScopedAttributeFilterAccelerators[] acceleratorsInScopes
	) {
		if (acceleratorsInScopes == null || acceleratorsInScopes.length == 0) {
			return List.of();
		}
		final List<GrpcScopedAttributeFilterAccelerators> result = new ArrayList<>(acceleratorsInScopes.length);
		for (final ScopedAttributeFilterAccelerators scopedAccelerators : acceleratorsInScopes) {
			final GrpcScopedAttributeFilterAccelerators.Builder builder =
				GrpcScopedAttributeFilterAccelerators.newBuilder()
					.setScope(toGrpcScope(scopedAccelerators.scope()));
			for (final AttributeFilterAccelerator accelerator : scopedAccelerators.accelerators()) {
				builder.addAccelerators(toGrpcAttributeFilterAccelerator(accelerator));
			}
			result.add(builder.build());
		}
		return result;
	}

	/**
	 * Converts a gRPC scope list to a domain model scope array. When the scoped list is empty
	 * (backward compatibility), falls back to the legacy boolean field: `true` yields default scopes,
	 * `false` yields no scopes.
	 *
	 * @param scopesList   the gRPC scope list (may be empty for legacy messages)
	 * @param defaultValue the legacy boolean field used as fallback
	 * @return array of scopes
	 */
	@Nonnull
	public static Scope[] toBooleanScopes(
		@Nonnull List<GrpcEntityScope> scopesList,
		boolean defaultValue
	) {
		return scopesList.isEmpty() ?
			(defaultValue ? Scope.DEFAULT_SCOPES : Scope.NO_SCOPE)
			:
			scopesList
				.stream()
				.map(EvitaEnumConverter::toScope)
				.toArray(Scope[]::new);
	}

	/**
	 * Converts the given CommitBehavior to GrpcCommitBehaviour.
	 *
	 * @param commitBehavior the CommitBehavior to convert
	 * @return the corresponding GrpcCommitBehaviour
	 */
	@Nonnull
	public static GrpcCommitBehavior toGrpcCommitBehavior(@Nonnull CommitBehavior commitBehavior) {
		return switch (commitBehavior) {
			case WAIT_FOR_CONFLICT_RESOLUTION -> GrpcCommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;
			case WAIT_FOR_WAL_PERSISTENCE -> GrpcCommitBehavior.WAIT_FOR_LOG_PERSISTENCE;
			case WAIT_FOR_CHANGES_VISIBLE -> GrpcCommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
		};
	}

	/**
	 * Converts a GrpcCommitBehaviour to a CommitBehavior.
	 *
	 * @param commitBehaviour The GrpcCommitBehavior to convert.
	 * @return The converted CommitBehavior.
	 * @throws GenericEvitaInternalError if the given commitBehaviour is unrecognized.
	 */
	@Nonnull
	public static CommitBehavior toCommitBehavior(@Nonnull GrpcCommitBehavior commitBehaviour) {
		return switch (commitBehaviour) {
			case WAIT_FOR_CONFLICT_RESOLUTION -> CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;
			case WAIT_FOR_LOG_PERSISTENCE -> CommitBehavior.WAIT_FOR_WAL_PERSISTENCE;
			case WAIT_FOR_CHANGES_VISIBLE -> CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
			default -> throw new GenericEvitaInternalError("Unrecognized remote commit behavior: " + commitBehaviour);
		};
	}

	/**
	 * Converts a GrpcNamingConvention to a NamingConvention.
	 *
	 * @param namingConvention The GrpcNamingConvention to convert.
	 * @return The converted NamingConvention.
	 */
	@Nonnull
	public static GrpcNamingConvention toGrpcNamingConvention(@Nonnull NamingConvention namingConvention) {
		return switch (namingConvention) {
			case SNAKE_CASE -> GrpcNamingConvention.SNAKE_CASE;
			case CAMEL_CASE -> GrpcNamingConvention.CAMEL_CASE;
			case UPPER_SNAKE_CASE -> GrpcNamingConvention.UPPER_SNAKE_CASE;
			case PASCAL_CASE -> GrpcNamingConvention.PASCAL_CASE;
			case KEBAB_CASE -> GrpcNamingConvention.KEBAB_CASE;
		};
	}

	/**
	 * Converts a NamingConvention to a GrpcNamingConvention.
	 *
	 * @param namingConvention The NamingConvention to convert.
	 * @return The converted GrpcNamingConvention.
	 */
	@Nonnull
	public static NamingConvention toNamingConvention(@Nonnull GrpcNamingConvention namingConvention) {
		return switch (namingConvention) {
			case SNAKE_CASE -> NamingConvention.SNAKE_CASE;
			case CAMEL_CASE -> NamingConvention.CAMEL_CASE;
			case UPPER_SNAKE_CASE -> NamingConvention.UPPER_SNAKE_CASE;
			case PASCAL_CASE -> NamingConvention.PASCAL_CASE;
			case KEBAB_CASE -> NamingConvention.KEBAB_CASE;
			default -> throw new GenericEvitaInternalError("Unrecognized naming convention: " + namingConvention);
		};
	}

	/**
	 * Converts a {@link GrpcChangeCaptureArea} to a {@link CaptureArea}.
	 *
	 * @param area The GrpcChangeCaptureArea to convert.
	 * @return The converted CaptureArea.
	 */
	@Nonnull
	public static CaptureArea toCaptureArea(@Nonnull GrpcChangeCaptureArea area) {
		return switch (area) {
			case DATA -> CaptureArea.DATA;
			case SCHEMA -> CaptureArea.SCHEMA;
			case INFRASTRUCTURE -> CaptureArea.INFRASTRUCTURE;
			default -> throw new GenericEvitaInternalError("Unrecognized capture area: " + area);
		};
	}

	/**
	 * Converts a {@link CaptureArea} to a {@link GrpcChangeCaptureArea}.
	 *
	 * @param area The CaptureArea to convert.
	 * @return The converted GrpcChangeCaptureArea.
	 */
	@Nonnull
	public static GrpcChangeCaptureArea toGrpcChangeCaptureArea(@Nonnull CaptureArea area) {
		return switch (area) {
			case DATA -> GrpcChangeCaptureArea.DATA;
			case SCHEMA -> GrpcChangeCaptureArea.SCHEMA;
			case INFRASTRUCTURE -> GrpcChangeCaptureArea.INFRASTRUCTURE;
		};
	}

	/**
	 * Converts a {@link GrpcChangeCaptureOperation} to an {@link Operation}.
	 *
	 * @param grpcOperation The {@link GrpcChangeCaptureOperation} to convert.
	 * @return The converted {@link Operation}.
	 */
	@Nonnull
	public static Operation toOperation(@Nonnull GrpcChangeCaptureOperation grpcOperation) {
		return switch (grpcOperation) {
			case UPSERT -> Operation.UPSERT;
			case REMOVE -> Operation.REMOVE;
			case TRANSACTION -> Operation.TRANSACTION;
			default -> throw new GenericEvitaInternalError("Unrecognized operation: " + grpcOperation);
		};
	}

	/**
	 * Converts an {@link Operation} to a {@link GrpcChangeCaptureOperation}.
	 *
	 * @param operation The Operation to convert.
	 * @return The converted GrpcOperation.
	 */
	@Nonnull
	public static GrpcChangeCaptureOperation toGrpcOperation(@Nonnull Operation operation) {
		return switch (operation) {
			case UPSERT -> GrpcChangeCaptureOperation.UPSERT;
			case REMOVE -> GrpcChangeCaptureOperation.REMOVE;
			case TRANSACTION -> GrpcChangeCaptureOperation.TRANSACTION;
		};
	}

	/**
	 * Converts a {@link GrpcChangeCaptureContainerType} to a {@link ContainerType}.
	 *
	 * @param GrpcChangeCaptureContainerType The {@link GrpcChangeCaptureContainerType} to convert.
	 * @return The converted {@link ContainerType}.
	 */
	@Nonnull
	public static ContainerType toContainerType(@Nonnull GrpcChangeCaptureContainerType GrpcChangeCaptureContainerType) {
		return switch (GrpcChangeCaptureContainerType) {
			case CONTAINER_CATALOG -> ContainerType.CATALOG;
			case CONTAINER_ENTITY -> ContainerType.ENTITY;
			case CONTAINER_ATTRIBUTE -> ContainerType.ATTRIBUTE;
			case CONTAINER_ASSOCIATED_DATA -> ContainerType.ASSOCIATED_DATA;
			case CONTAINER_REFERENCE -> ContainerType.REFERENCE;
			case CONTAINER_PRICE -> ContainerType.PRICE;
			default -> throw new GenericEvitaInternalError("Unrecognized container type: " + GrpcChangeCaptureContainerType);
		};
	}

	/**
	 * Converts a {@link ContainerType} to a {@link GrpcChangeCaptureContainerType}.
	 *
	 * @param containerType The ContainerType to convert.
	 * @return The converted GrpcChangeCaptureContainerType.
	 */
	@Nonnull
	public static GrpcChangeCaptureContainerType toGrpcChangeCaptureContainerType(@Nonnull ContainerType containerType) {
		return switch (containerType) {
			case CATALOG -> GrpcChangeCaptureContainerType.CONTAINER_CATALOG;
			case ENTITY -> GrpcChangeCaptureContainerType.CONTAINER_ENTITY;
			case ATTRIBUTE -> GrpcChangeCaptureContainerType.CONTAINER_ATTRIBUTE;
			case ASSOCIATED_DATA -> GrpcChangeCaptureContainerType.CONTAINER_ASSOCIATED_DATA;
			case REFERENCE -> GrpcChangeCaptureContainerType.CONTAINER_REFERENCE;
			case PRICE -> GrpcChangeCaptureContainerType.CONTAINER_PRICE;
		};
	}

	/**
	 * Converts a {@link GrpcChangeCaptureContent} to a {@link ChangeCaptureContent}.
	 *
	 * @param content The {@link GrpcChangeCaptureContent} to convert.
	 * @return The converted {@link ChangeCaptureContent}.
	 */
	@Nonnull
	public static ChangeCaptureContent toCaptureContent(@Nonnull GrpcChangeCaptureContent content) {
		return switch (content) {
			case CHANGE_HEADER -> ChangeCaptureContent.HEADER;
			case CHANGE_BODY -> ChangeCaptureContent.BODY;
			default -> throw new GenericEvitaInternalError("Unrecognized capture content: " + content);
		};
	}

	/**
	 * Converts a {@link TrafficRecordingContent} to a {@link GrpcTrafficRecordingContent}.
	 *
	 * @param content The {@link TrafficRecordingContent} to convert.
	 * @return The converted {@link GrpcTrafficRecordingContent}.
	 */
	@Nonnull
	public static GrpcTrafficRecordingContent toGrpcChangeCaptureContent(@Nonnull TrafficRecordingContent content) {
		return switch (content) {
			case HEADER -> TRAFFIC_RECORDING_HEADER;
			case BODY -> TRAFFIC_RECORDING_BODY;
		};
	}

	/**
	 * Converts a {@link GrpcTrafficRecordingContent} to a {@link TrafficRecordingContent}.
	 *
	 * @param content The {@link GrpcTrafficRecordingContent} to convert.
	 * @return The converted {@link TrafficRecordingContent}.
	 */
	@Nonnull
	public static TrafficRecordingContent toCaptureContent(@Nonnull GrpcTrafficRecordingContent content) {
		return switch (content) {
			case TRAFFIC_RECORDING_HEADER -> TrafficRecordingContent.HEADER;
			case TRAFFIC_RECORDING_BODY -> TrafficRecordingContent.BODY;
			default -> throw new GenericEvitaInternalError("Unrecognized capture content: " + content);
		};
	}

	/**
	 * Converts a {@link ChangeCaptureContent} to a {@link GrpcChangeCaptureContent}.
	 *
	 * @param content The ChangeCaptureContent to convert.
	 * @return The converted GrpcChangeCaptureContent.
	 */
	@Nonnull
	public static GrpcChangeCaptureContent toGrpcChangeCaptureContent(@Nonnull ChangeCaptureContent content) {
		return switch (content) {
			case HEADER -> GrpcChangeCaptureContent.CHANGE_HEADER;
			case BODY -> GrpcChangeCaptureContent.CHANGE_BODY;
		};
	}

	/**
	 * Converts a {@link HealthProblem} to a {@link GrpcHealthProblem}.
	 *
	 * @param problem The HealthProblem to convert.
	 * @return The converted GrpcHealthProblem.
	 */
	@Nonnull
	public static GrpcHealthProblem toGrpcHealthProblem(@Nonnull HealthProblem problem) {
		return switch (problem) {
			case MEMORY_SHORTAGE -> GrpcHealthProblem.MEMORY_SHORTAGE;
			case EXTERNAL_API_UNAVAILABLE -> GrpcHealthProblem.EXTERNAL_API_UNAVAILABLE;
			case INPUT_QUEUES_OVERLOADED -> GrpcHealthProblem.INPUT_QUEUES_OVERLOADED;
			case JAVA_INTERNAL_ERRORS -> GrpcHealthProblem.JAVA_INTERNAL_ERRORS;
		};
	}

	/**
	 * Converts a {@link ReadinessState} to a {@link GrpcReadiness}.
	 *
	 * @param readinessState The ReadinessState to convert.
	 * @return The converted GrpcReadiness.
	 */
	@Nonnull
	public static GrpcReadiness toGrpcReadinessState(@Nonnull ReadinessState readinessState) {
		return switch (readinessState) {
			case STARTING -> GrpcReadiness.API_STARTING;
			case READY -> GrpcReadiness.API_READY;
			case STALLING -> GrpcReadiness.API_STALLING;
			case SHUTDOWN -> GrpcReadiness.API_SHUTDOWN;
			case UNKNOWN -> GrpcReadiness.API_UNKNOWN;
		};
	}

	/**
	 * Converts a {@link TaskSimplifiedState} to a {@link GrpcTaskSimplifiedState}.
	 *
	 * @param state the simplified state of the task
	 * @return the corresponding gRPC task simplified state
	 */
	@Nonnull
	public static GrpcTaskSimplifiedState toGrpcSimplifiedStatus(@Nonnull TaskSimplifiedState state) {
		return switch (state) {
			case QUEUED -> TASK_QUEUED;
			case RUNNING -> TASK_RUNNING;
			case FAILED -> TASK_FAILED;
			case FINISHED -> TASK_FINISHED;
			case WAITING_FOR_PRECONDITION -> TASK_WAITING_FOR_PRECONDITION;
		};
	}

	/**
	 * Converts a {@link GrpcTaskSimplifiedState} to a {@link TaskSimplifiedState}.
	 *
	 * @param grpcState the gRPC task simplified state
	 * @return the corresponding simplified state of the task
	 */
	@Nonnull
	public static TaskSimplifiedState toSimplifiedStatus(@Nonnull GrpcTaskSimplifiedState grpcState) {
		return switch (grpcState) {
			case TASK_QUEUED -> TaskSimplifiedState.QUEUED;
			case TASK_RUNNING -> TaskSimplifiedState.RUNNING;
			case TASK_FAILED -> TaskSimplifiedState.FAILED;
			case TASK_FINISHED -> TaskSimplifiedState.FINISHED;
			case TASK_WAITING_FOR_PRECONDITION -> TaskSimplifiedState.WAITING_FOR_PRECONDITION;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized task simplified state: " + grpcState);
		};
	}

	/**
	 * Converts an {@link AttributeInheritanceBehavior} to a {@link GrpcAttributeInheritanceBehavior}.
	 *
	 * @param attributeInheritanceBehavior The {@link AttributeInheritanceBehavior} to convert.
	 * @return The converted {@link GrpcAttributeInheritanceBehavior}.
	 * @throws GenericEvitaInternalError if the conversion cannot be performed.
	 */
	@Nonnull
	public static GrpcAttributeInheritanceBehavior toGrpcAttributeInheritanceBehavior(@Nonnull AttributeInheritanceBehavior attributeInheritanceBehavior) {
		return switch (attributeInheritanceBehavior) {
			case INHERIT_ALL_EXCEPT -> GrpcAttributeInheritanceBehavior.INHERIT_ALL_EXCEPT;
			case INHERIT_ONLY_SPECIFIED -> GrpcAttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED;
		};
	}

	/**
	 * Converts a {@link GrpcAttributeInheritanceBehavior} to an {@link AttributeInheritanceBehavior}.
	 *
	 * @param attributeInheritanceBehavior The {@link GrpcAttributeInheritanceBehavior} to convert.
	 * @return The converted {@link AttributeInheritanceBehavior}.
	 * @throws GenericEvitaInternalError if the conversion cannot be performed.
	 */
	@Nonnull
	public static AttributeInheritanceBehavior toAttributeInheritanceBehavior(@Nonnull GrpcAttributeInheritanceBehavior attributeInheritanceBehavior) {
		return switch (attributeInheritanceBehavior) {
			case INHERIT_ALL_EXCEPT -> AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT;
			case INHERIT_ONLY_SPECIFIED -> AttributeInheritanceBehavior.INHERIT_ONLY_SPECIFIED;
			default ->
				throw new GenericEvitaInternalError("Unrecognized attribute inheritance behavior: " + attributeInheritanceBehavior);
		};
	}

	/**
	 * Converts a {@link TaskTrait} to a {@link GrpcTaskTrait}.
	 *
	 * @param taskTrait The TaskTrait to convert.
	 * @return The converted GrpcTaskTrait.
	 */
	@Nonnull
	public static GrpcTaskTrait toGrpcTaskTrait(@Nonnull TaskTrait taskTrait) {
		return switch (taskTrait) {
			case CAN_BE_STARTED -> GrpcTaskTrait.TASK_CAN_BE_STARTED;
			case CAN_BE_CANCELLED -> GrpcTaskTrait.TASK_CAN_BE_CANCELLED;
			case NEEDS_TO_BE_STOPPED -> GrpcTaskTrait.TASK_NEEDS_TO_BE_STOPPED;
			default -> throw new GenericEvitaInternalError("Unrecognized task trait: " + taskTrait);
		};
	}

	/**
	 * Converts a {@link GrpcTaskTrait} to a {@link TaskTrait}.
	 *
	 * @param grpcTaskTrait The GrpcTaskTrait to convert.
	 * @return The converted TaskTrait.
	 */
	@Nonnull
	public static TaskTrait toTaskTrait(@Nonnull GrpcTaskTrait grpcTaskTrait) {
		return switch (grpcTaskTrait) {
			case TASK_CAN_BE_STARTED -> TaskTrait.CAN_BE_STARTED;
			case TASK_CAN_BE_CANCELLED -> TaskTrait.CAN_BE_CANCELLED;
			case TASK_NEEDS_TO_BE_STOPPED -> TaskTrait.NEEDS_TO_BE_STOPPED;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized grpc task trait: " + grpcTaskTrait);
		};
	}

	/**
	 * Converts a {@link ClassifierType} to a {@link GrpcClassifierType}.
	 *
	 * @param key The ClassifierType to convert.
	 * @return The converted GrpcClassifierType.
	 * @throws GenericEvitaInternalError if the conversion cannot be performed.
	 */
	@Nonnull
	public static GrpcClassifierType toGrpcClassifierType(@Nonnull ClassifierType key) {
		return switch (key) {
			case SERVER_NAME -> GrpcClassifierType.CLASSIFIER_TYPE_SERVER_NAME;
			case CATALOG -> GrpcClassifierType.CLASSIFIER_TYPE_CATALOG;
			case ENTITY -> GrpcClassifierType.CLASSIFIER_TYPE_ENTITY;
			case ATTRIBUTE -> GrpcClassifierType.CLASSIFIER_TYPE_ATTRIBUTE;
			case ASSOCIATED_DATA -> GrpcClassifierType.CLASSIFIER_TYPE_ASSOCIATED_DATA;
			case REFERENCE -> GrpcClassifierType.CLASSIFIER_TYPE_REFERENCE;
			case REFERENCE_ATTRIBUTE -> GrpcClassifierType.CLASSIFIER_TYPE_REFERENCE_ATTRIBUTE;
		};
	}

	/**
	 * Converts an {@link Scope} to a {@link GrpcEntityScope}.
	 *
	 * @param scope the scope to convert.
	 * @return the corresponding gRPC scope.
	 * @throws GenericEvitaInternalError if the conversion cannot be performed.
	 */
	@Nonnull
	public static GrpcEntityScope toGrpcScope(@Nonnull Scope scope) {
		return switch (scope) {
			case LIVE -> GrpcEntityScope.SCOPE_LIVE;
			case ARCHIVED -> GrpcEntityScope.SCOPE_ARCHIVED;
		};
	}

	/**
	 * Converts a {@link GrpcEntityScope} to an {@link Scope}.
	 *
	 * @param grpcScope the gRPC scope to convert.
	 * @return the corresponding scope.
	 * @throws GenericEvitaInternalError if the conversion cannot be performed.
	 */
	@Nonnull
	public static Scope toScope(@Nonnull GrpcEntityScope grpcScope) {
		return switch (grpcScope) {
			case SCOPE_LIVE -> Scope.LIVE;
			case SCOPE_ARCHIVED -> Scope.ARCHIVED;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized gRPC scope: " + grpcScope);
		};
	}

	/**
	 * Converts a {@link GrpcTrafficRecordingType} to a {@link TrafficRecordingType}.
	 * @param recordingType the recording type to convert
	 * @return the corresponding traffic recording type
	 */
	@Nonnull
	public static TrafficRecordingType toTrafficRecordingType(@Nonnull GrpcTrafficRecordingType recordingType) {
		return switch (recordingType) {
			case TRAFFIC_RECORDING_SESSION_START -> TrafficRecordingType.SESSION_START;
			case TRAFFIC_RECORDING_SESSION_FINISH -> TrafficRecordingType.SESSION_CLOSE;
			case TRAFFIC_RECORDING_SOURCE_QUERY -> TrafficRecordingType.SOURCE_QUERY;
			case TRAFFIC_RECORDING_SOURCE_QUERY_STATISTICS -> TrafficRecordingType.SOURCE_QUERY_STATISTICS;
			case TRAFFIC_RECORDING_QUERY -> TrafficRecordingType.QUERY;
			case TRAFFIC_RECORDING_ENRICHMENT -> TrafficRecordingType.ENRICHMENT;
			case TRAFFIC_RECORDING_FETCH -> TrafficRecordingType.FETCH;
			case TRAFFIC_RECORDING_MUTATION -> TrafficRecordingType.MUTATION;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized traffic recording type: " + recordingType);
		};
	}

	/**
	 * Converts a {@link TrafficRecordingType} to a {@link GrpcTrafficRecordingType}.
	 *
	 * @param recordingType the traffic recording type to convert
	 * @return the corresponding gRPC traffic recording type
	 */
	@Nonnull
	public static GrpcTrafficRecordingType toGrpcTrafficRecordingType(@Nonnull TrafficRecordingType recordingType) {
		return switch (recordingType) {
			case SESSION_START -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_SESSION_START;
			case SESSION_CLOSE -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_SESSION_FINISH;
			case SOURCE_QUERY -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_SOURCE_QUERY;
			case SOURCE_QUERY_STATISTICS -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_SOURCE_QUERY_STATISTICS;
			case QUERY -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_QUERY;
			case ENRICHMENT -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_ENRICHMENT;
			case FETCH -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_FETCH;
			case MUTATION -> GrpcTrafficRecordingType.TRAFFIC_RECORDING_MUTATION;
		};
	}

	/**
	 * Converts a given CommitBehavior to its corresponding GrpcTransactionPhase.
	 *
	 * @param commitBehavior the commit behavior to be converted, must not be null
	 * @return the corresponding GrpcTransactionPhase based on the provided commit behavior
	 */
	@Nonnull
	public static GrpcTransactionPhase toGrpcCommitPhase(@Nonnull CommitBehavior commitBehavior) {
		return switch (commitBehavior) {
			case WAIT_FOR_CONFLICT_RESOLUTION -> GrpcTransactionPhase.CONFLICTS_RESOLVED;
			case WAIT_FOR_WAL_PERSISTENCE -> GrpcTransactionPhase.WAL_PERSISTED;
			case WAIT_FOR_CHANGES_VISIBLE -> GrpcTransactionPhase.CHANGES_VISIBLE;
		};
	}

	/**
	 * Converts a {@link GrpcReferenceIndexType} to a {@link ReferenceIndexType}.
	 *
	 * @param grpcReferenceIndexType the gRPC reference index type to convert.
	 * @return the corresponding reference index type.
	 * @throws GenericEvitaInternalError if the conversion cannot be performed.
	 */
	@Nonnull
	public static ReferenceIndexType toReferenceIndexType(@Nonnull GrpcReferenceIndexType grpcReferenceIndexType) {
		return switch (grpcReferenceIndexType) {
			case REFERENCE_INDEX_TYPE_NONE -> ReferenceIndexType.NONE;
			case REFERENCE_INDEX_TYPE_FOR_FILTERING -> ReferenceIndexType.FOR_FILTERING;
			case REFERENCE_INDEX_TYPE_FOR_FILTERING_AND_PARTITIONING -> ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized gRPC reference index type: " + grpcReferenceIndexType);
		};
	}

	/**
	 * Converts a {@link ReferenceIndexType} to a {@link GrpcReferenceIndexType}.
	 *
	 * @param referenceIndexType the reference index type to convert.
	 * @return the corresponding gRPC reference index type.
	 */
	@Nonnull
	public static GrpcReferenceIndexType toGrpcReferenceIndexType(@Nonnull ReferenceIndexType referenceIndexType) {
		return switch (referenceIndexType) {
			case NONE -> GrpcReferenceIndexType.REFERENCE_INDEX_TYPE_NONE;
			case FOR_FILTERING -> GrpcReferenceIndexType.REFERENCE_INDEX_TYPE_FOR_FILTERING;
			case FOR_FILTERING_AND_PARTITIONING -> GrpcReferenceIndexType.REFERENCE_INDEX_TYPE_FOR_FILTERING_AND_PARTITIONING;
		};
	}

	/**
	 * Converts a {@link GrpcReferenceIndexedComponents} to a {@link ReferenceIndexedComponents}.
	 *
	 * @param grpcComponents the gRPC reference indexed components to convert.
	 * @return the corresponding reference indexed components.
	 * @throws EvitaInvalidUsageException if the conversion cannot be performed.
	 */
	@Nonnull
	public static ReferenceIndexedComponents toReferenceIndexedComponents(@Nonnull GrpcReferenceIndexedComponents grpcComponents) {
		return switch (grpcComponents) {
			case REFERENCE_INDEXED_COMPONENTS_REFERENCED_ENTITY -> ReferenceIndexedComponents.REFERENCED_ENTITY;
			case REFERENCE_INDEXED_COMPONENTS_REFERENCED_GROUP_ENTITY -> ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized gRPC reference indexed components: " + grpcComponents);
		};
	}

	/**
	 * Converts a {@link ReferenceIndexedComponents} to a {@link GrpcReferenceIndexedComponents}.
	 *
	 * @param components the reference indexed components to convert.
	 * @return the corresponding gRPC reference indexed components.
	 */
	@Nonnull
	public static GrpcReferenceIndexedComponents toGrpcReferenceIndexedComponents(@Nonnull ReferenceIndexedComponents components) {
		return switch (components) {
			case REFERENCED_ENTITY -> GrpcReferenceIndexedComponents.REFERENCE_INDEXED_COMPONENTS_REFERENCED_ENTITY;
			case REFERENCED_GROUP_ENTITY -> GrpcReferenceIndexedComponents.REFERENCE_INDEXED_COMPONENTS_REFERENCED_GROUP_ENTITY;
		};
	}

	/**
	 * Converts {@link GrpcConflictResolutionOverride} to {@link ConflictResolutionOverride}.
	 *
	 * @param grpcOverride the {@link GrpcConflictResolutionOverride} to be converted
	 * @return the converted {@link ConflictResolutionOverride}
	 * @throws EvitaInvalidUsageException if the remote override is unrecognized
	 */
	@Nonnull
	public static ConflictResolutionOverride toConflictResolutionOverride(@Nonnull GrpcConflictResolutionOverride grpcOverride) {
		return switch (grpcOverride) {
			case CONFLICT_RESOLUTION_OVERRIDE_INHERITED -> ConflictResolutionOverride.INHERITED;
			case CONFLICT_RESOLUTION_OVERRIDE_GRANULAR -> ConflictResolutionOverride.GRANULAR;
			case CONFLICT_RESOLUTION_OVERRIDE_ENTITY -> ConflictResolutionOverride.ENTITY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote conflict resolution override: " + grpcOverride);
		};
	}

	/**
	 * Converts {@link ConflictResolutionOverride} to {@link GrpcConflictResolutionOverride}.
	 *
	 * @param override the {@link ConflictResolutionOverride} to be converted
	 * @return the converted {@link GrpcConflictResolutionOverride}
	 */
	@Nonnull
	public static GrpcConflictResolutionOverride toGrpcConflictResolutionOverride(@Nonnull ConflictResolutionOverride override) {
		return switch (override) {
			case INHERITED -> GrpcConflictResolutionOverride.CONFLICT_RESOLUTION_OVERRIDE_INHERITED;
			case GRANULAR -> GrpcConflictResolutionOverride.CONFLICT_RESOLUTION_OVERRIDE_GRANULAR;
			case ENTITY -> GrpcConflictResolutionOverride.CONFLICT_RESOLUTION_OVERRIDE_ENTITY;
		};
	}

	/**
	 * Converts {@link GrpcConflictPolicy} to {@link ConflictPolicy}.
	 *
	 * @param grpcPolicy the {@link GrpcConflictPolicy} to be converted
	 * @return the converted {@link ConflictPolicy}
	 * @throws EvitaInvalidUsageException if the remote policy is unrecognized
	 */
	@Nonnull
	public static ConflictPolicy toConflictPolicy(@Nonnull GrpcConflictPolicy grpcPolicy) {
		return switch (grpcPolicy) {
			case CONFLICT_POLICY_NONE -> ConflictPolicy.NONE;
			case CONFLICT_POLICY_CATALOG -> ConflictPolicy.CATALOG;
			case CONFLICT_POLICY_COLLECTION -> ConflictPolicy.COLLECTION;
			case CONFLICT_POLICY_ENTITY -> ConflictPolicy.ENTITY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote conflict policy: " + grpcPolicy);
		};
	}

	/**
	 * Converts the coarse {@link ConflictPolicy} to {@link GrpcConflictPolicy}. The coarse scopes (NONE, CATALOG,
	 * COLLECTION, ENTITY) map one-to-one over the wire; sub-entity refinements are carried separately by
	 * {@link GrpcGranularConflictPolicy}.
	 *
	 * @param policy the coarse {@link ConflictPolicy} to be converted
	 * @return the converted {@link GrpcConflictPolicy}
	 */
	@Nonnull
	public static GrpcConflictPolicy toGrpcConflictPolicy(@Nonnull ConflictPolicy policy) {
		return switch (policy) {
			case NONE -> GrpcConflictPolicy.CONFLICT_POLICY_NONE;
			case CATALOG -> GrpcConflictPolicy.CONFLICT_POLICY_CATALOG;
			case COLLECTION -> GrpcConflictPolicy.CONFLICT_POLICY_COLLECTION;
			case ENTITY -> GrpcConflictPolicy.CONFLICT_POLICY_ENTITY;
		};
	}

	/**
	 * Converts {@link GrpcGranularConflictPolicy} to {@link GranularConflictPolicy}.
	 *
	 * @param grpcPolicy the {@link GrpcGranularConflictPolicy} to be converted
	 * @return the converted {@link GranularConflictPolicy}
	 * @throws EvitaInvalidUsageException if the remote policy is unrecognized
	 */
	@Nonnull
	public static GranularConflictPolicy toGranularConflictPolicy(@Nonnull GrpcGranularConflictPolicy grpcPolicy) {
		return switch (grpcPolicy) {
			case GRANULAR_CONFLICT_POLICY_ENTITY_ATTRIBUTE -> GranularConflictPolicy.ENTITY_ATTRIBUTE;
			case GRANULAR_CONFLICT_POLICY_REFERENCE -> GranularConflictPolicy.REFERENCE;
			case GRANULAR_CONFLICT_POLICY_REFERENCE_ATTRIBUTE -> GranularConflictPolicy.REFERENCE_ATTRIBUTE;
			case GRANULAR_CONFLICT_POLICY_ASSOCIATED_DATA -> GranularConflictPolicy.ASSOCIATED_DATA;
			case GRANULAR_CONFLICT_POLICY_PRICE -> GranularConflictPolicy.PRICE;
			case GRANULAR_CONFLICT_POLICY_HIERARCHY -> GranularConflictPolicy.HIERARCHY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote granular conflict policy: " + grpcPolicy);
		};
	}

	/**
	 * Converts {@link GranularConflictPolicy} to {@link GrpcGranularConflictPolicy}.
	 *
	 * @param policy the {@link GranularConflictPolicy} to be converted
	 * @return the converted {@link GrpcGranularConflictPolicy}
	 */
	@Nonnull
	public static GrpcGranularConflictPolicy toGrpcGranularConflictPolicy(@Nonnull GranularConflictPolicy policy) {
		return switch (policy) {
			case ENTITY_ATTRIBUTE -> GrpcGranularConflictPolicy.GRANULAR_CONFLICT_POLICY_ENTITY_ATTRIBUTE;
			case REFERENCE -> GrpcGranularConflictPolicy.GRANULAR_CONFLICT_POLICY_REFERENCE;
			case REFERENCE_ATTRIBUTE -> GrpcGranularConflictPolicy.GRANULAR_CONFLICT_POLICY_REFERENCE_ATTRIBUTE;
			case ASSOCIATED_DATA -> GrpcGranularConflictPolicy.GRANULAR_CONFLICT_POLICY_ASSOCIATED_DATA;
			case PRICE -> GrpcGranularConflictPolicy.GRANULAR_CONFLICT_POLICY_PRICE;
			case HIERARCHY -> GrpcGranularConflictPolicy.GRANULAR_CONFLICT_POLICY_HIERARCHY;
		};
	}

	/**
	 * Converts {@link GrpcCatalogStatisticsComponent} to {@link CatalogStatisticsComponent}.
	 *
	 * `COMPONENT_UNSPECIFIED` is a client error rather than a value: the component list selects what the engine
	 * computes, so silently dropping an unspecified entry would answer a different question than the one asked.
	 *
	 * @param grpcComponent the component to convert
	 * @return the corresponding statistics component
	 * @throws EvitaInvalidUsageException when the component is unspecified or unknown to this server
	 */
	@Nonnull
	public static CatalogStatisticsComponent toCatalogStatisticsComponent(
		@Nonnull GrpcCatalogStatisticsComponent grpcComponent
	) {
		return switch (grpcComponent) {
			case COMPONENT_IDENTITY -> CatalogStatisticsComponent.IDENTITY;
			case COMPONENT_RECORD_COUNTS -> CatalogStatisticsComponent.RECORD_COUNTS;
			case COMPONENT_COLLECTIONS -> CatalogStatisticsComponent.COLLECTIONS;
			case COMPONENT_SESSIONS -> CatalogStatisticsComponent.SESSIONS;
			case COMPONENT_COMMIT_PIPELINE -> CatalogStatisticsComponent.COMMIT_PIPELINE;
			case COMPONENT_ACTIVITY -> CatalogStatisticsComponent.ACTIVITY;
			case COMPONENT_STORAGE_SIZE -> CatalogStatisticsComponent.STORAGE_SIZE;
			case COMPONENT_STORAGE_COMPOSITION -> CatalogStatisticsComponent.STORAGE_COMPOSITION;
			case COMPONENT_FRAGMENTATION -> CatalogStatisticsComponent.FRAGMENTATION;
			case COMPONENT_HISTORY -> CatalogStatisticsComponent.HISTORY;
			case COMPONENT_DURABILITY -> CatalogStatisticsComponent.DURABILITY;
			case COMPONENT_INDEX_SUMMARY -> CatalogStatisticsComponent.INDEX_SUMMARY;
			case COMPONENT_INDEX_CARDINALITY -> CatalogStatisticsComponent.INDEX_CARDINALITY;
			case COMPONENT_VOLATILE_STATE -> CatalogStatisticsComponent.VOLATILE_STATE;
			case COMPONENT_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized statistics component: " + grpcComponent);
		};
	}

	/**
	 * Converts {@link CatalogStatisticsComponent} to {@link GrpcCatalogStatisticsComponent}.
	 *
	 * @param component the component to convert
	 * @return the corresponding gRPC statistics component
	 */
	@Nonnull
	public static GrpcCatalogStatisticsComponent toGrpcCatalogStatisticsComponent(
		@Nonnull CatalogStatisticsComponent component
	) {
		return switch (component) {
			case IDENTITY -> GrpcCatalogStatisticsComponent.COMPONENT_IDENTITY;
			case RECORD_COUNTS -> GrpcCatalogStatisticsComponent.COMPONENT_RECORD_COUNTS;
			case COLLECTIONS -> GrpcCatalogStatisticsComponent.COMPONENT_COLLECTIONS;
			case SESSIONS -> GrpcCatalogStatisticsComponent.COMPONENT_SESSIONS;
			case COMMIT_PIPELINE -> GrpcCatalogStatisticsComponent.COMPONENT_COMMIT_PIPELINE;
			case ACTIVITY -> GrpcCatalogStatisticsComponent.COMPONENT_ACTIVITY;
			case STORAGE_SIZE -> GrpcCatalogStatisticsComponent.COMPONENT_STORAGE_SIZE;
			case STORAGE_COMPOSITION -> GrpcCatalogStatisticsComponent.COMPONENT_STORAGE_COMPOSITION;
			case FRAGMENTATION -> GrpcCatalogStatisticsComponent.COMPONENT_FRAGMENTATION;
			case HISTORY -> GrpcCatalogStatisticsComponent.COMPONENT_HISTORY;
			case DURABILITY -> GrpcCatalogStatisticsComponent.COMPONENT_DURABILITY;
			case INDEX_SUMMARY -> GrpcCatalogStatisticsComponent.COMPONENT_INDEX_SUMMARY;
			case INDEX_CARDINALITY -> GrpcCatalogStatisticsComponent.COMPONENT_INDEX_CARDINALITY;
			case VOLATILE_STATE -> GrpcCatalogStatisticsComponent.COMPONENT_VOLATILE_STATE;
		};
	}

	/**
	 * Converts {@link GrpcComponentAvailability} to {@link ComponentAvailability}.
	 *
	 * `AVAILABILITY_UNSPECIFIED` is never sent by a server; receiving it means the status message was
	 * default-constructed, and reading that as `DELIVERED` would report a component as computed when it was not.
	 *
	 * @param grpcAvailability the availability to convert
	 * @return the corresponding component availability
	 * @throws EvitaInvalidUsageException when the availability is unspecified or unknown to this client
	 */
	@Nonnull
	public static ComponentAvailability toComponentAvailability(@Nonnull GrpcComponentAvailability grpcAvailability) {
		return switch (grpcAvailability) {
			case AVAILABILITY_DELIVERED -> ComponentAvailability.DELIVERED;
			case AVAILABILITY_CATALOG_UNUSABLE -> ComponentAvailability.CATALOG_UNUSABLE;
			case AVAILABILITY_FEATURE_DISABLED -> ComponentAvailability.FEATURE_DISABLED;
			case AVAILABILITY_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized component availability: " + grpcAvailability);
		};
	}

	/**
	 * Converts {@link ComponentAvailability} to {@link GrpcComponentAvailability}.
	 *
	 * @param availability the availability to convert
	 * @return the corresponding gRPC component availability
	 */
	@Nonnull
	public static GrpcComponentAvailability toGrpcComponentAvailability(@Nonnull ComponentAvailability availability) {
		return switch (availability) {
			case DELIVERED -> GrpcComponentAvailability.AVAILABILITY_DELIVERED;
			case CATALOG_UNUSABLE -> GrpcComponentAvailability.AVAILABILITY_CATALOG_UNUSABLE;
			case FEATURE_DISABLED -> GrpcComponentAvailability.AVAILABILITY_FEATURE_DISABLED;
		};
	}

	/**
	 * Converts {@link GrpcEntityIndexType} to {@link EntityIndexType}.
	 *
	 * @param grpcIndexType the index kind to convert
	 * @return the corresponding entity index type
	 * @throws EvitaInvalidUsageException when the kind is unspecified or unknown to this client
	 */
	@Nonnull
	public static EntityIndexType toEntityIndexType(@Nonnull GrpcEntityIndexType grpcIndexType) {
		return switch (grpcIndexType) {
			case INDEX_TYPE_GLOBAL -> EntityIndexType.GLOBAL;
			case INDEX_TYPE_REFERENCED_ENTITY_TYPE -> EntityIndexType.REFERENCED_ENTITY_TYPE;
			case INDEX_TYPE_REFERENCED_ENTITY -> EntityIndexType.REFERENCED_ENTITY;
			case INDEX_TYPE_REFERENCED_GROUP_ENTITY_TYPE -> EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE;
			case INDEX_TYPE_REFERENCED_GROUP_ENTITY -> EntityIndexType.REFERENCED_GROUP_ENTITY;
			case INDEX_TYPE_REFERENCED_GROUP_HISTOGRAM -> EntityIndexType.REFERENCED_GROUP_HISTOGRAM;
			case INDEX_TYPE_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized entity index type: " + grpcIndexType);
		};
	}

	/**
	 * Converts {@link EntityIndexType} to {@link GrpcEntityIndexType}.
	 *
	 * @param indexType the index kind to convert
	 * @return the corresponding gRPC entity index type
	 */
	@Nonnull
	public static GrpcEntityIndexType toGrpcEntityIndexType(@Nonnull EntityIndexType indexType) {
		return switch (indexType) {
			case GLOBAL -> GrpcEntityIndexType.INDEX_TYPE_GLOBAL;
			case REFERENCED_ENTITY_TYPE -> GrpcEntityIndexType.INDEX_TYPE_REFERENCED_ENTITY_TYPE;
			case REFERENCED_ENTITY -> GrpcEntityIndexType.INDEX_TYPE_REFERENCED_ENTITY;
			case REFERENCED_GROUP_ENTITY_TYPE -> GrpcEntityIndexType.INDEX_TYPE_REFERENCED_GROUP_ENTITY_TYPE;
			case REFERENCED_GROUP_ENTITY -> GrpcEntityIndexType.INDEX_TYPE_REFERENCED_GROUP_ENTITY;
			case REFERENCED_GROUP_HISTOGRAM -> GrpcEntityIndexType.INDEX_TYPE_REFERENCED_GROUP_HISTOGRAM;
		};
	}

	/**
	 * Converts {@link GrpcIndexBrowseOrdering} to {@link IndexBrowseOrdering}.
	 *
	 * This carries only the *key* half of an order; the direction it is read in travels beside it and is converted by
	 * {@link #toOrderDirection(GrpcOrderDirection)}, which the browse surface shares with the query language rather
	 * than restating.
	 *
	 * @param grpcOrdering the ordering key to convert
	 * @return the corresponding index browse ordering key
	 * @throws EvitaInvalidUsageException when the ordering key is unknown to this client
	 */
	@Nonnull
	public static IndexBrowseOrdering toIndexBrowseOrdering(@Nonnull GrpcIndexBrowseOrdering grpcOrdering) {
		return switch (grpcOrdering) {
			case INDEX_BROWSE_ORDERING_MAP_ORDER -> IndexBrowseOrdering.MAP_ORDER;
			case INDEX_BROWSE_ORDERING_ENTITY_COUNT -> IndexBrowseOrdering.ENTITY_COUNT;
			case INDEX_BROWSE_ORDERING_QUERY_COUNT -> IndexBrowseOrdering.QUERY_COUNT;
			case INDEX_BROWSE_ORDERING_UPDATE_COUNT -> IndexBrowseOrdering.UPDATE_COUNT;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized index browse ordering: " + grpcOrdering);
		};
	}

	/**
	 * Converts {@link IndexBrowseOrdering} to {@link GrpcIndexBrowseOrdering}.
	 *
	 * @param ordering the ordering key to convert
	 * @return the corresponding gRPC index browse ordering key
	 */
	@Nonnull
	public static GrpcIndexBrowseOrdering toGrpcIndexBrowseOrdering(@Nonnull IndexBrowseOrdering ordering) {
		return switch (ordering) {
			case MAP_ORDER -> GrpcIndexBrowseOrdering.INDEX_BROWSE_ORDERING_MAP_ORDER;
			case ENTITY_COUNT -> GrpcIndexBrowseOrdering.INDEX_BROWSE_ORDERING_ENTITY_COUNT;
			case QUERY_COUNT -> GrpcIndexBrowseOrdering.INDEX_BROWSE_ORDERING_QUERY_COUNT;
			case UPDATE_COUNT -> GrpcIndexBrowseOrdering.INDEX_BROWSE_ORDERING_UPDATE_COUNT;
		};
	}

	/**
	 * Converts {@link GrpcAttributeIndexType} to {@link AttributeIndexType}.
	 *
	 * @param grpcIndexType the received attribute index structure
	 * @return its Java form
	 */
	@Nonnull
	public static AttributeIndexType toAttributeIndexType(@Nonnull GrpcAttributeIndexType grpcIndexType) {
		return switch (grpcIndexType) {
			case ATTRIBUTE_INDEX_TYPE_UNIQUE -> AttributeIndexType.UNIQUE;
			case ATTRIBUTE_INDEX_TYPE_FILTER -> AttributeIndexType.FILTER;
			case ATTRIBUTE_INDEX_TYPE_SORT -> AttributeIndexType.SORT;
			case ATTRIBUTE_INDEX_TYPE_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized attribute index type: " + grpcIndexType);
		};
	}

	/**
	 * Converts {@link AttributeIndexType} to {@link GrpcAttributeIndexType}.
	 *
	 * @param indexType the attribute index structure to convert
	 * @return its gRPC form
	 */
	@Nonnull
	public static GrpcAttributeIndexType toGrpcAttributeIndexType(@Nonnull AttributeIndexType indexType) {
		return switch (indexType) {
			case UNIQUE -> GrpcAttributeIndexType.ATTRIBUTE_INDEX_TYPE_UNIQUE;
			case FILTER -> GrpcAttributeIndexType.ATTRIBUTE_INDEX_TYPE_FILTER;
			case SORT -> GrpcAttributeIndexType.ATTRIBUTE_INDEX_TYPE_SORT;
		};
	}

	/**
	 * Converts {@link GrpcStoragePartGroup} to {@link StoragePartGroup}.
	 *
	 * @param grpcGroup the received storage-part group
	 * @return its Java form
	 * @throws EvitaInvalidUsageException when the group is unknown to this client - a server newer than this client
	 *                                    has classified a storage part into a group that did not exist when this
	 *                                    client was built
	 */
	@Nonnull
	public static StoragePartGroup toStoragePartGroup(@Nonnull GrpcStoragePartGroup grpcGroup) {
		return switch (grpcGroup) {
			case STORAGE_PART_GROUP_ENTITY_BODY -> StoragePartGroup.ENTITY_BODY;
			case STORAGE_PART_GROUP_ATTRIBUTE_DATA -> StoragePartGroup.ATTRIBUTE_DATA;
			case STORAGE_PART_GROUP_ASSOCIATED_DATA -> StoragePartGroup.ASSOCIATED_DATA;
			case STORAGE_PART_GROUP_PRICE_DATA -> StoragePartGroup.PRICE_DATA;
			case STORAGE_PART_GROUP_REFERENCE_DATA -> StoragePartGroup.REFERENCE_DATA;
			case STORAGE_PART_GROUP_INDEX_MANIFEST -> StoragePartGroup.INDEX_MANIFEST;
			case STORAGE_PART_GROUP_ATTRIBUTE_INDEX -> StoragePartGroup.ATTRIBUTE_INDEX;
			case STORAGE_PART_GROUP_PRICE_INDEX -> StoragePartGroup.PRICE_INDEX;
			case STORAGE_PART_GROUP_REFERENCE_INDEX -> StoragePartGroup.REFERENCE_INDEX;
			case STORAGE_PART_GROUP_FACET_INDEX -> StoragePartGroup.FACET_INDEX;
			case STORAGE_PART_GROUP_HIERARCHY_INDEX -> StoragePartGroup.HIERARCHY_INDEX;
			case STORAGE_PART_GROUP_REFERENCE_HISTOGRAM_INDEX -> StoragePartGroup.REFERENCE_HISTOGRAM_INDEX;
			case STORAGE_PART_GROUP_FULLTEXT_INDEX -> StoragePartGroup.FULLTEXT_INDEX;
			case STORAGE_PART_GROUP_SCHEMA -> StoragePartGroup.SCHEMA;
			case STORAGE_PART_GROUP_HEADER -> StoragePartGroup.HEADER;
			case STORAGE_PART_GROUP_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized storage part group: " + grpcGroup);
		};
	}

	/**
	 * Converts {@link StoragePartGroup} to {@link GrpcStoragePartGroup}.
	 *
	 * @param group the storage-part group to convert
	 * @return its gRPC form
	 */
	@Nonnull
	public static GrpcStoragePartGroup toGrpcStoragePartGroup(@Nonnull StoragePartGroup group) {
		return switch (group) {
			case ENTITY_BODY -> GrpcStoragePartGroup.STORAGE_PART_GROUP_ENTITY_BODY;
			case ATTRIBUTE_DATA -> GrpcStoragePartGroup.STORAGE_PART_GROUP_ATTRIBUTE_DATA;
			case ASSOCIATED_DATA -> GrpcStoragePartGroup.STORAGE_PART_GROUP_ASSOCIATED_DATA;
			case PRICE_DATA -> GrpcStoragePartGroup.STORAGE_PART_GROUP_PRICE_DATA;
			case REFERENCE_DATA -> GrpcStoragePartGroup.STORAGE_PART_GROUP_REFERENCE_DATA;
			case INDEX_MANIFEST -> GrpcStoragePartGroup.STORAGE_PART_GROUP_INDEX_MANIFEST;
			case ATTRIBUTE_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_ATTRIBUTE_INDEX;
			case PRICE_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_PRICE_INDEX;
			case REFERENCE_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_REFERENCE_INDEX;
			case FACET_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_FACET_INDEX;
			case HIERARCHY_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_HIERARCHY_INDEX;
			case REFERENCE_HISTOGRAM_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_REFERENCE_HISTOGRAM_INDEX;
			case FULLTEXT_INDEX -> GrpcStoragePartGroup.STORAGE_PART_GROUP_FULLTEXT_INDEX;
			case SCHEMA -> GrpcStoragePartGroup.STORAGE_PART_GROUP_SCHEMA;
			case HEADER -> GrpcStoragePartGroup.STORAGE_PART_GROUP_HEADER;
		};
	}

	/**
	 * Converts {@link StoragePartKind} to {@link GrpcStoragePartKind}.
	 *
	 * There is deliberately no inverse. The kind is a property of {@link StoragePartGroup}, so the Java side derives
	 * it from the decoded group and a peer cannot make the two contradict each other; the wire carries it only because
	 * a generated client enum has no behaviour to derive it with.
	 *
	 * @param kind the storage-part kind to convert
	 * @return its gRPC form
	 */
	@Nonnull
	public static GrpcStoragePartKind toGrpcStoragePartKind(@Nonnull StoragePartKind kind) {
		return switch (kind) {
			case ENTITY_DATA -> GrpcStoragePartKind.STORAGE_PART_KIND_ENTITY_DATA;
			case INDEX -> GrpcStoragePartKind.STORAGE_PART_KIND_INDEX;
			case METADATA -> GrpcStoragePartKind.STORAGE_PART_KIND_METADATA;
		};
	}

	/**
	 * Decodes the exact-match outcome reported for an original search word.
	 *
	 * @param match the outcome received on the wire
	 * @return the search word's exact-match outcome
	 * @throws EvitaInvalidUsageException when the outcome is unspecified or unrecognized
	 */
	@Nonnull
	public static WordMatch toWordMatch(@Nonnull GrpcWordMatch match) {
		return switch (match) {
			case WORD_MATCH_FOUND -> WordMatch.FOUND;
			case WORD_MATCH_NOT_FOUND -> WordMatch.NOT_FOUND;
			case WORD_MATCH_DROPPED -> WordMatch.DROPPED;
			case WORD_MATCH_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unsupported walkthrough word match: " + match);
		};
	}

	/**
	 * Encodes a search word's exact-match outcome for the response.
	 *
	 * @param match the outcome computed for the search word
	 * @return the corresponding wire outcome
	 */
	@Nonnull
	public static GrpcWordMatch toGrpcWordMatch(@Nonnull WordMatch match) {
		return switch (match) {
			case FOUND -> GrpcWordMatch.WORD_MATCH_FOUND;
			case NOT_FOUND -> GrpcWordMatch.WORD_MATCH_NOT_FOUND;
			case DROPPED -> GrpcWordMatch.WORD_MATCH_DROPPED;
		};
	}

	/**
	 * Converts {@link GrpcSchemaElementKind} to {@link ElementKind}.
	 *
	 * @param grpcElementKind the kind of schema element to convert
	 * @return the corresponding schema element kind
	 * @throws EvitaInvalidUsageException when the kind is unknown to this client
	 */
	@Nonnull
	public static ElementKind toSchemaElementKind(@Nonnull GrpcSchemaElementKind grpcElementKind) {
		return switch (grpcElementKind) {
			case SCHEMA_ELEMENT_KIND_ATTRIBUTE -> ElementKind.ATTRIBUTE;
			case SCHEMA_ELEMENT_KIND_SORTABLE_COMPOUND -> ElementKind.SORTABLE_COMPOUND;
			case SCHEMA_ELEMENT_KIND_REFERENCE -> ElementKind.REFERENCE;
			case SCHEMA_ELEMENT_KIND_ENTITY -> ElementKind.ENTITY;
			case SCHEMA_ELEMENT_KIND_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized schema element kind: " + grpcElementKind);
		};
	}

	/**
	 * Converts {@link ElementKind} to {@link GrpcSchemaElementKind}.
	 *
	 * @param elementKind the kind of schema element to convert
	 * @return its gRPC form
	 */
	@Nonnull
	public static GrpcSchemaElementKind toGrpcSchemaElementKind(@Nonnull ElementKind elementKind) {
		return switch (elementKind) {
			case ATTRIBUTE -> GrpcSchemaElementKind.SCHEMA_ELEMENT_KIND_ATTRIBUTE;
			case SORTABLE_COMPOUND -> GrpcSchemaElementKind.SCHEMA_ELEMENT_KIND_SORTABLE_COMPOUND;
			case REFERENCE -> GrpcSchemaElementKind.SCHEMA_ELEMENT_KIND_REFERENCE;
			case ENTITY -> GrpcSchemaElementKind.SCHEMA_ELEMENT_KIND_ENTITY;
		};
	}

	/**
	 * Converts {@link GrpcSchemaCapability} to {@link Capability}.
	 *
	 * Not interchangeable with {@link #toAttributeIndexType(GrpcAttributeIndexType)} despite the matching value names:
	 * that one names a physical index structure, this one a schema flag an operator can drop.
	 *
	 * @param grpcCapability the schema capability to convert
	 * @return the corresponding schema capability
	 * @throws EvitaInvalidUsageException when the capability is unknown to this client
	 */
	@Nonnull
	public static Capability toSchemaCapability(@Nonnull GrpcSchemaCapability grpcCapability) {
		return switch (grpcCapability) {
			case SCHEMA_CAPABILITY_FILTERABLE -> Capability.FILTERABLE;
			case SCHEMA_CAPABILITY_SUBSTRING_ACCELERATED -> Capability.SUBSTRING_ACCELERATED;
			case SCHEMA_CAPABILITY_SORTABLE -> Capability.SORTABLE;
			case SCHEMA_CAPABILITY_UNIQUE -> Capability.UNIQUE;
			case SCHEMA_CAPABILITY_FACETED -> Capability.FACETED;
			case SCHEMA_CAPABILITY_INDEXED -> Capability.INDEXED;
			case SCHEMA_CAPABILITY_BUCKETED -> Capability.BUCKETED;
			case SCHEMA_CAPABILITY_HIERARCHY_INDEXED -> Capability.HIERARCHICAL;
			case SCHEMA_CAPABILITY_PRICE_INDEXED -> Capability.PRICED;
			case SCHEMA_CAPABILITY_UNSPECIFIED, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized schema capability: " + grpcCapability);
		};
	}

	/**
	 * Converts {@link Capability} to {@link GrpcSchemaCapability}.
	 *
	 * @param capability the schema capability to convert
	 * @return its gRPC form
	 */
	@Nonnull
	public static GrpcSchemaCapability toGrpcSchemaCapability(@Nonnull Capability capability) {
		return switch (capability) {
			case FILTERABLE -> GrpcSchemaCapability.SCHEMA_CAPABILITY_FILTERABLE;
			case SUBSTRING_ACCELERATED -> GrpcSchemaCapability.SCHEMA_CAPABILITY_SUBSTRING_ACCELERATED;
			case SORTABLE -> GrpcSchemaCapability.SCHEMA_CAPABILITY_SORTABLE;
			case UNIQUE -> GrpcSchemaCapability.SCHEMA_CAPABILITY_UNIQUE;
			case FACETED -> GrpcSchemaCapability.SCHEMA_CAPABILITY_FACETED;
			case INDEXED -> GrpcSchemaCapability.SCHEMA_CAPABILITY_INDEXED;
			case BUCKETED -> GrpcSchemaCapability.SCHEMA_CAPABILITY_BUCKETED;
			case HIERARCHICAL -> GrpcSchemaCapability.SCHEMA_CAPABILITY_HIERARCHY_INDEXED;
			case PRICED -> GrpcSchemaCapability.SCHEMA_CAPABILITY_PRICE_INDEXED;
		};
	}
	/**
	 * Converts a declared reference composition mode to its wire representation.
	 *
	 * @param mode the composition mode to convert
	 * @return the wire representation of the mode
	 */
	@Nonnull
	public static GrpcReferenceSearchMode toGrpcReferenceSearchMode(@Nonnull ReferenceSearchMode mode) {
		return switch (mode) {
			case COMPOSITION -> GrpcReferenceSearchMode.REFERENCE_SEARCH_COMPOSITION;
		};
	}

	/**
	 * Converts a wire composition mode, refusing values this version does not know.
	 *
	 * @param mode the wire composition mode
	 * @return the composition mode
	 * @throws EvitaInvalidUsageException when the wire value is unrecognized, e.g. one a newer peer added
	 */
	@Nonnull
	public static ReferenceSearchMode toReferenceSearchMode(@Nonnull GrpcReferenceSearchMode mode) {
		return switch (mode) {
			case REFERENCE_SEARCH_COMPOSITION -> ReferenceSearchMode.COMPOSITION;
			case UNRECOGNIZED -> throw new EvitaInvalidUsageException("Unrecognized reference search mode: " + mode);
		};
	}

	/**
	 * Converts the search outcome recorded by the engine.
	 *
	 * @param value recorded search outcome
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcSearchOutcome toGrpcSearchOutcome(@Nonnull SearchOutcome value) {
		return switch (value) {
			case PREPARED -> GrpcSearchOutcome.SEARCH_OUTCOME_PREPARED;
			case MATCHES_NOTHING -> GrpcSearchOutcome.SEARCH_OUTCOME_MATCHES_NOTHING;
			case NOT_TRANSLATED -> GrpcSearchOutcome.SEARCH_OUTCOME_NOT_TRANSLATED;
			case NO_DATA -> GrpcSearchOutcome.SEARCH_OUTCOME_NO_DATA;
			case DETAIL_UNAVAILABLE -> GrpcSearchOutcome.SEARCH_OUTCOME_DETAIL_UNAVAILABLE;
		};
	}

	/**
	 * Reads the search outcome from a peer.
	 *
	 * @param value search outcome received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown search outcome
	 */
	@Nonnull
	public static SearchOutcome toSearchOutcome(@Nonnull GrpcSearchOutcome value) {
		return switch (value) {
			case SEARCH_OUTCOME_PREPARED -> SearchOutcome.PREPARED;
			case SEARCH_OUTCOME_MATCHES_NOTHING -> SearchOutcome.MATCHES_NOTHING;
			case SEARCH_OUTCOME_NOT_TRANSLATED -> SearchOutcome.NOT_TRANSLATED;
			case SEARCH_OUTCOME_NO_DATA -> SearchOutcome.NO_DATA;
			case SEARCH_OUTCOME_DETAIL_UNAVAILABLE -> SearchOutcome.DETAIL_UNAVAILABLE;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote search outcome: " + value);
		};
	}

	/**
	 * Converts the empty search reason recorded by the engine.
	 *
	 * @param value recorded empty search reason
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcEmptyReason toGrpcEmptyReason(@Nonnull EmptyReason value) {
		return switch (value) {
			case LOCALE_NOT_IN_SCHEMA -> GrpcEmptyReason.EMPTY_REASON_LOCALE_NOT_IN_SCHEMA;
			case NO_SEARCHABLE_PLACE -> GrpcEmptyReason.EMPTY_REASON_NO_SEARCHABLE_PLACE;
			case NO_ENTITIES_IN_SCOPE -> GrpcEmptyReason.EMPTY_REASON_NO_ENTITIES_IN_SCOPE;
			case NO_TEXT_IN_LOCALE -> GrpcEmptyReason.EMPTY_REASON_NO_TEXT_IN_LOCALE;
			case NO_WORDS -> GrpcEmptyReason.EMPTY_REASON_NO_WORDS;
			case NO_CURRENT_PLACE -> GrpcEmptyReason.EMPTY_REASON_NO_CURRENT_PLACE;
			case ALL_WORDS_DROPPED -> GrpcEmptyReason.EMPTY_REASON_ALL_WORDS_DROPPED;
			case FINAL_WORD_WITHDRAWN -> GrpcEmptyReason.EMPTY_REASON_FINAL_WORD_WITHDRAWN;
		};
	}

	/**
	 * Reads the empty search reason from a peer.
	 *
	 * @param value empty search reason received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown empty search reason
	 */
	@Nonnull
	public static EmptyReason toEmptyReason(@Nonnull GrpcEmptyReason value) {
		return switch (value) {
			case EMPTY_REASON_LOCALE_NOT_IN_SCHEMA -> EmptyReason.LOCALE_NOT_IN_SCHEMA;
			case EMPTY_REASON_NO_SEARCHABLE_PLACE -> EmptyReason.NO_SEARCHABLE_PLACE;
			case EMPTY_REASON_NO_ENTITIES_IN_SCOPE -> EmptyReason.NO_ENTITIES_IN_SCOPE;
			case EMPTY_REASON_NO_TEXT_IN_LOCALE -> EmptyReason.NO_TEXT_IN_LOCALE;
			case EMPTY_REASON_NO_WORDS -> EmptyReason.NO_WORDS;
			case EMPTY_REASON_NO_CURRENT_PLACE -> EmptyReason.NO_CURRENT_PLACE;
			case EMPTY_REASON_ALL_WORDS_DROPPED -> EmptyReason.ALL_WORDS_DROPPED;
			case EMPTY_REASON_FINAL_WORD_WITHDRAWN -> EmptyReason.FINAL_WORD_WITHDRAWN;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote empty search reason: " + value);
		};
	}

	/**
	 * Converts the search place skip reason recorded by the engine.
	 *
	 * @param value recorded search place skip reason
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcSkipReason toGrpcSkipReason(@Nonnull SkipReason value) {
		return switch (value) {
			case NO_INDEX -> GrpcSkipReason.SKIP_REASON_NO_INDEX;
			case UNKNOWN_FIELD -> GrpcSkipReason.SKIP_REASON_UNKNOWN_FIELD;
			case OUTDATED -> GrpcSkipReason.SKIP_REASON_OUTDATED;
		};
	}

	/**
	 * Reads the search place skip reason from a peer.
	 *
	 * @param value search place skip reason received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown search place skip reason
	 */
	@Nonnull
	public static SkipReason toSkipReason(@Nonnull GrpcSkipReason value) {
		return switch (value) {
			case SKIP_REASON_NO_INDEX -> SkipReason.NO_INDEX;
			case SKIP_REASON_UNKNOWN_FIELD -> SkipReason.UNKNOWN_FIELD;
			case SKIP_REASON_OUTDATED -> SkipReason.OUTDATED;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote search place skip reason: " + value);
		};
	}

	/**
	 * Converts the word preparation outcome recorded by the engine.
	 *
	 * @param value recorded word preparation outcome
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcWordOutcome toGrpcWordOutcome(@Nonnull WordOutcome value) {
		return switch (value) {
			case SEARCHED -> GrpcWordOutcome.WORD_OUTCOME_SEARCHED;
			case CHAIN_EMPTY -> GrpcWordOutcome.WORD_OUTCOME_CHAIN_EMPTY;
			case STOP_WORD -> GrpcWordOutcome.WORD_OUTCOME_STOP_WORD;
			case KEPT_FOR_COMPLETION -> GrpcWordOutcome.WORD_OUTCOME_KEPT_FOR_COMPLETION;
			case WITHDRAWN -> GrpcWordOutcome.WORD_OUTCOME_WITHDRAWN;
		};
	}

	/**
	 * Reads the word preparation outcome from a peer.
	 *
	 * @param value word preparation outcome received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown word preparation outcome
	 */
	@Nonnull
	public static WordOutcome toWordOutcome(@Nonnull GrpcWordOutcome value) {
		return switch (value) {
			case WORD_OUTCOME_SEARCHED -> WordOutcome.SEARCHED;
			case WORD_OUTCOME_CHAIN_EMPTY -> WordOutcome.CHAIN_EMPTY;
			case WORD_OUTCOME_STOP_WORD -> WordOutcome.STOP_WORD;
			case WORD_OUTCOME_KEPT_FOR_COMPLETION -> WordOutcome.KEPT_FOR_COMPLETION;
			case WORD_OUTCOME_WITHDRAWN -> WordOutcome.WITHDRAWN;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote word preparation outcome: " + value);
		};
	}

	/**
	 * Converts the variant lane recorded by the engine.
	 *
	 * @param value recorded variant lane
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcVariantLane toGrpcVariantLane(@Nonnull VariantLane value) {
		return switch (value) {
			case ANALYZED -> GrpcVariantLane.VARIANT_LANE_ANALYZED;
			case SURFACE_FORM -> GrpcVariantLane.VARIANT_LANE_SURFACE_FORM;
			case FRAGMENT -> GrpcVariantLane.VARIANT_LANE_FRAGMENT;
		};
	}

	/**
	 * Reads the variant lane from a peer.
	 *
	 * @param value variant lane received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown variant lane
	 */
	@Nonnull
	public static VariantLane toVariantLane(@Nonnull GrpcVariantLane value) {
		return switch (value) {
			case VARIANT_LANE_ANALYZED -> VariantLane.ANALYZED;
			case VARIANT_LANE_SURFACE_FORM -> VariantLane.SURFACE_FORM;
			case VARIANT_LANE_FRAGMENT -> VariantLane.FRAGMENT;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote variant lane: " + value);
		};
	}

	/**
	 * Converts the expanded term fate recorded by the engine.
	 *
	 * @param value recorded expanded term fate
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcTermFate toGrpcTermFate(@Nonnull TermFate value) {
		return switch (value) {
			case KEPT -> GrpcTermFate.TERM_FATE_KEPT;
			case CUT_BY_BUDGET -> GrpcTermFate.TERM_FATE_CUT_BY_BUDGET;
			case COMPLETION_WITHDRAWN -> GrpcTermFate.TERM_FATE_COMPLETION_WITHDRAWN;
			case EXACT_PART_DROP -> GrpcTermFate.TERM_FATE_EXACT_PART_DROP;
		};
	}

	/**
	 * Reads the expanded term fate from a peer.
	 *
	 * @param value expanded term fate received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown expanded term fate
	 */
	@Nonnull
	public static TermFate toTermFate(@Nonnull GrpcTermFate value) {
		return switch (value) {
			case TERM_FATE_KEPT -> TermFate.KEPT;
			case TERM_FATE_CUT_BY_BUDGET -> TermFate.CUT_BY_BUDGET;
			case TERM_FATE_COMPLETION_WITHDRAWN -> TermFate.COMPLETION_WITHDRAWN;
			case TERM_FATE_EXACT_PART_DROP -> TermFate.EXACT_PART_DROP;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote expanded term fate: " + value);
		};
	}

	/**
	 * Converts the retention budget unit recorded by the engine.
	 *
	 * @param value recorded retention budget unit
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcBudgetUnit toGrpcBudgetUnit(@Nonnull BudgetUnit value) {
		return switch (value) {
			case POSTINGS -> GrpcBudgetUnit.BUDGET_UNIT_POSTINGS;
			case TARGET_AND_OWNER_POSTINGS -> GrpcBudgetUnit.BUDGET_UNIT_TARGET_AND_OWNER_POSTINGS;
		};
	}

	/**
	 * Reads the retention budget unit from a peer.
	 *
	 * @param value retention budget unit received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown retention budget unit
	 */
	@Nonnull
	public static BudgetUnit toBudgetUnit(@Nonnull GrpcBudgetUnit value) {
		return switch (value) {
			case BUDGET_UNIT_POSTINGS -> BudgetUnit.POSTINGS;
			case BUDGET_UNIT_TARGET_AND_OWNER_POSTINGS -> BudgetUnit.TARGET_AND_OWNER_POSTINGS;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote retention budget unit: " + value);
		};
	}

	/**
	 * Converts the retention budget stop recorded by the engine.
	 *
	 * @param value recorded retention budget stop
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcBudgetStop toGrpcBudgetStop(@Nonnull BudgetStop value) {
		return switch (value) {
			case WITHIN_LIMIT -> GrpcBudgetStop.BUDGET_STOP_WITHIN_LIMIT;
			case LIMIT_REACHED -> GrpcBudgetStop.BUDGET_STOP_LIMIT_REACHED;
			case RESERVATION_OVER_LIMIT -> GrpcBudgetStop.BUDGET_STOP_RESERVATION_OVER_LIMIT;
		};
	}

	/**
	 * Reads the retention budget stop from a peer.
	 *
	 * @param value retention budget stop received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown retention budget stop
	 */
	@Nonnull
	public static BudgetStop toBudgetStop(@Nonnull GrpcBudgetStop value) {
		return switch (value) {
			case BUDGET_STOP_WITHIN_LIMIT -> BudgetStop.WITHIN_LIMIT;
			case BUDGET_STOP_LIMIT_REACHED -> BudgetStop.LIMIT_REACHED;
			case BUDGET_STOP_RESERVATION_OVER_LIMIT -> BudgetStop.RESERVATION_OVER_LIMIT;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote retention budget stop: " + value);
		};
	}

	/**
	 * Converts the fulltext field kind recorded by the engine.
	 *
	 * @param value recorded fulltext field kind
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcFulltextFieldKind toGrpcFulltextFieldKind(@Nonnull FulltextFieldKind value) {
		return switch (value) {
			case ATTRIBUTE -> GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_ATTRIBUTE;
			case ASSOCIATED_DATA -> GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_ASSOCIATED_DATA;
			case REFERENCE_ATTRIBUTE -> GrpcFulltextFieldKind.FULLTEXT_FIELD_KIND_REFERENCE_ATTRIBUTE;
		};
	}

	/**
	 * Reads the fulltext field kind from a peer.
	 *
	 * @param value fulltext field kind received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown fulltext field kind
	 */
	@Nonnull
	public static FulltextFieldKind toFulltextFieldKind(@Nonnull GrpcFulltextFieldKind value) {
		return switch (value) {
			case FULLTEXT_FIELD_KIND_ATTRIBUTE -> FulltextFieldKind.ATTRIBUTE;
			case FULLTEXT_FIELD_KIND_ASSOCIATED_DATA -> FulltextFieldKind.ASSOCIATED_DATA;
			case FULLTEXT_FIELD_KIND_REFERENCE_ATTRIBUTE -> FulltextFieldKind.REFERENCE_ATTRIBUTE;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote fulltext field kind: " + value);
		};
	}

	/**
	 * Converts the fulltext term exactness recorded by the engine.
	 *
	 * @param value recorded fulltext term exactness
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcFulltextTermExactness toGrpcFulltextTermExactness(@Nonnull FulltextTermExactness value) {
		return switch (value) {
			case EXACT -> GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_EXACT;
			case PREFIX -> GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_PREFIX;
			case FUZZY -> GrpcFulltextTermExactness.FULLTEXT_TERM_EXACTNESS_FUZZY;
		};
	}

	/**
	 * Reads the fulltext term exactness from a peer.
	 *
	 * @param value fulltext term exactness received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown fulltext term exactness
	 */
	@Nonnull
	public static FulltextTermExactness toFulltextTermExactness(@Nonnull GrpcFulltextTermExactness value) {
		return switch (value) {
			case FULLTEXT_TERM_EXACTNESS_EXACT -> FulltextTermExactness.EXACT;
			case FULLTEXT_TERM_EXACTNESS_PREFIX -> FulltextTermExactness.PREFIX;
			case FULLTEXT_TERM_EXACTNESS_FUZZY -> FulltextTermExactness.FUZZY;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote fulltext term exactness: " + value);
		};
	}

	/**
	 * Converts the fulltext variant origin recorded by the engine.
	 *
	 * @param value recorded fulltext variant origin
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcFulltextVariantOrigin toGrpcFulltextVariantOrigin(@Nonnull FulltextVariantOrigin value) {
		return switch (value) {
			case WORD -> GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_WORD;
			case STEM -> GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_STEM;
			case SYNONYM -> GrpcFulltextVariantOrigin.FULLTEXT_VARIANT_ORIGIN_SYNONYM;
		};
	}

	/**
	 * Reads the fulltext variant origin from a peer.
	 *
	 * @param value fulltext variant origin received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown fulltext variant origin
	 */
	@Nonnull
	public static FulltextVariantOrigin toFulltextVariantOrigin(@Nonnull GrpcFulltextVariantOrigin value) {
		return switch (value) {
			case FULLTEXT_VARIANT_ORIGIN_WORD -> FulltextVariantOrigin.WORD;
			case FULLTEXT_VARIANT_ORIGIN_STEM -> FulltextVariantOrigin.STEM;
			case FULLTEXT_VARIANT_ORIGIN_SYNONYM -> FulltextVariantOrigin.SYNONYM;
			case UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote fulltext variant origin: " + value);
		};
	}

	/**
	 * Writes a present declaration, including an explicitly empty replacement, which stays a present message.
	 *
	 * @param modes the scoped composition modes, possibly empty
	 * @return the wire message carrying every scope and mode pair
	 */
	@Nonnull
	public static GrpcReferenceSearchModes toGrpcReferenceSearchModes(@Nonnull ScopedReferenceSearchMode[] modes) {
		final GrpcReferenceSearchModes.Builder builder = GrpcReferenceSearchModes.newBuilder();
		for (final ScopedReferenceSearchMode mode : modes) {
			builder.addModes(GrpcScopedReferenceSearchMode.newBuilder()
				.setScope(toGrpcScope(mode.scope()))
				.setMode(toGrpcReferenceSearchMode(mode.mode())));
		}
		return builder.build();
	}

	/**
	 * Reads the complete present replacement declaration without discarding an empty list.
	 *
	 * @param modes the wire message of a present declaration
	 * @return the scoped composition modes, empty when the message carries none
	 * @throws EvitaInvalidUsageException when a mode on the wire is unrecognized
	 */
	@Nonnull
	public static ScopedReferenceSearchMode[] toScopedReferenceSearchModes(@Nonnull GrpcReferenceSearchModes modes) {
		return modes.getModesList().stream()
			.map(mode -> new ScopedReferenceSearchMode(toScope(mode.getScope()), toReferenceSearchMode(mode.getMode())))
			.toArray(ScopedReferenceSearchMode[]::new);
	}

	/**
	 * Converts the ranking step kind to its protobuf representation.
	 *
	 * @param value step kind reported by the engine
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcRankingStepKind toGrpcRankingStepKind(@Nonnull StepKind value) {
		return switch (value) {
			case TEXT -> GrpcRankingStepKind.RANKING_STEP_KIND_TEXT;
		};
	}

	/**
	 * Restores the ranking step kind received from a peer.
	 *
	 * @param value step kind received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown step kind
	 */
	@Nonnull
	public static StepKind toRankingStepKind(@Nonnull GrpcRankingStepKind value) {
		return switch (value) {
			case RANKING_STEP_KIND_TEXT -> StepKind.TEXT;
			case RANKING_STEP_KIND_UNKNOWN, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote ranking step kind: " + value);
		};
	}

	/**
	 * Converts the ranking ordering status to its protobuf representation.
	 *
	 * @param value ordering status reported by the engine
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcRankingOrderingStatus toGrpcRankingOrderingStatus(@Nonnull OrderingStatus value) {
		return switch (value) {
			case NO_TEXT_SOURCE -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_NO_TEXT_SOURCE;
			case NOT_REACHED -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_NOT_REACHED;
			case NO_WINDOW -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_NO_WINDOW;
			case NO_CANDIDATES -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_NO_CANDIDATES;
			case NOTHING_IN_SCOPE -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_NOTHING_IN_SCOPE;
			case NONE_MATCHED -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_NONE_MATCHED;
			case RANKED -> GrpcRankingOrderingStatus.RANKING_ORDERING_STATUS_RANKED;
		};
	}

	/**
	 * Restores the ranking ordering status received from a peer.
	 *
	 * @param value ordering status received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown ordering status
	 */
	@Nonnull
	public static OrderingStatus toRankingOrderingStatus(@Nonnull GrpcRankingOrderingStatus value) {
		return switch (value) {
			case RANKING_ORDERING_STATUS_NO_TEXT_SOURCE -> OrderingStatus.NO_TEXT_SOURCE;
			case RANKING_ORDERING_STATUS_NOT_REACHED -> OrderingStatus.NOT_REACHED;
			case RANKING_ORDERING_STATUS_NO_WINDOW -> OrderingStatus.NO_WINDOW;
			case RANKING_ORDERING_STATUS_NO_CANDIDATES -> OrderingStatus.NO_CANDIDATES;
			case RANKING_ORDERING_STATUS_NOTHING_IN_SCOPE -> OrderingStatus.NOTHING_IN_SCOPE;
			case RANKING_ORDERING_STATUS_NONE_MATCHED -> OrderingStatus.NONE_MATCHED;
			case RANKING_ORDERING_STATUS_RANKED -> OrderingStatus.RANKED;
			case RANKING_ORDERING_STATUS_UNKNOWN, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote ranking ordering status: " + value);
		};
	}

	/**
	 * Converts the ranking weight origin to its protobuf representation.
	 *
	 * @param value weight origin reported by the engine
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcRankingWeightOrigin toGrpcRankingWeightOrigin(@Nonnull WeightOrigin value) {
		return switch (value) {
			case QUERY -> GrpcRankingWeightOrigin.RANKING_WEIGHT_ORIGIN_QUERY;
			case SCHEMA -> GrpcRankingWeightOrigin.RANKING_WEIGHT_ORIGIN_SCHEMA;
		};
	}

	/**
	 * Restores the ranking weight origin received from a peer.
	 *
	 * @param value weight origin received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown weight origin
	 */
	@Nonnull
	public static WeightOrigin toRankingWeightOrigin(@Nonnull GrpcRankingWeightOrigin value) {
		return switch (value) {
			case RANKING_WEIGHT_ORIGIN_QUERY -> WeightOrigin.QUERY;
			case RANKING_WEIGHT_ORIGIN_SCHEMA -> WeightOrigin.SCHEMA;
			case RANKING_WEIGHT_ORIGIN_UNKNOWN, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote ranking weight origin: " + value);
		};
	}

	/**
	 * Converts the entity text source status to its protobuf representation.
	 *
	 * @param value entity text source status reported by the engine
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcEntityExplanationTextSourceStatus toGrpcEntityExplanationTextSourceStatus(
		@Nonnull TextSourceStatus value
	) {
		return switch (value) {
			case MATCHED -> GrpcEntityExplanationTextSourceStatus.GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_MATCHED;
			case WORDS_MISSING ->
				GrpcEntityExplanationTextSourceStatus.GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_WORDS_MISSING;
			case MATCHES_NOTHING ->
				GrpcEntityExplanationTextSourceStatus.GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_MATCHES_NOTHING;
			case NOT_EVALUATED ->
				GrpcEntityExplanationTextSourceStatus.GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_NOT_EVALUATED;
		};
	}

	/**
	 * Restores the entity text source status received from a peer.
	 *
	 * @param value entity text source status received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown entity text source status
	 */
	@Nonnull
	public static TextSourceStatus toTextSourceStatus(@Nonnull GrpcEntityExplanationTextSourceStatus value) {
		return switch (value) {
			case GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_MATCHED -> TextSourceStatus.MATCHED;
			case GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_WORDS_MISSING -> TextSourceStatus.WORDS_MISSING;
			case GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_MATCHES_NOTHING -> TextSourceStatus.MATCHES_NOTHING;
			case GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_NOT_EVALUATED -> TextSourceStatus.NOT_EVALUATED;
			case GRPC_ENTITY_EXPLANATION_TEXT_SOURCE_STATUS_UNKNOWN, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote entity text source status: " + value);
		};
	}

	/**
	 * Converts the segment reason to its protobuf representation.
	 *
	 * @param value segment reason reported by the engine
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcEntityExplanationNotTakenReason toGrpcEntityExplanationNotTakenReason(
		@Nonnull NotTakenReason value
	) {
		return switch (value) {
			case FILTER -> GrpcEntityExplanationNotTakenReason.GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_FILTER;
			case LIMIT -> GrpcEntityExplanationNotTakenReason.GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_LIMIT;
			case NOT_SORTABLE ->
				GrpcEntityExplanationNotTakenReason.GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_SORTABLE;
			case NOT_RECEIVED ->
				GrpcEntityExplanationNotTakenReason.GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_RECEIVED;
			case NOT_ASSESSED ->
				GrpcEntityExplanationNotTakenReason.GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_ASSESSED;
		};
	}

	/**
	 * Restores the segment reason received from a peer.
	 *
	 * @param value segment reason received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown segment reason
	 */
	@Nonnull
	public static NotTakenReason toNotTakenReason(@Nonnull GrpcEntityExplanationNotTakenReason value) {
		return switch (value) {
			case GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_FILTER -> NotTakenReason.FILTER;
			case GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_LIMIT -> NotTakenReason.LIMIT;
			case GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_SORTABLE -> NotTakenReason.NOT_SORTABLE;
			case GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_RECEIVED -> NotTakenReason.NOT_RECEIVED;
			case GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_NOT_ASSESSED -> NotTakenReason.NOT_ASSESSED;
			case GRPC_ENTITY_EXPLANATION_NOT_TAKEN_REASON_UNKNOWN, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote segment reason: " + value);
		};
	}

	/**
	 * Converts the explained entity state to its protobuf representation.
	 *
	 * @param value explained entity state reported by the engine
	 * @return the corresponding protobuf constant
	 */
	@Nonnull
	public static GrpcEntityExplanationEntityState toGrpcEntityExplanationEntityState(@Nonnull EntityState value) {
		return switch (value) {
			case PRIMARY_KEY_ABSENT ->
				GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_PRIMARY_KEY_ABSENT;
			case NOT_IN_SCOPE -> GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_NOT_IN_SCOPE;
			case NO_VALUES_IN_LOCALE ->
				GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_NO_VALUES_IN_LOCALE;
			case EXCLUDED_BY_FILTER ->
				GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_EXCLUDED_BY_FILTER;
			case ON_PAGE -> GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_ON_PAGE;
			case IN_RESULT_OFF_PAGE ->
				GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_IN_RESULT_OFF_PAGE;
			case FILTER_RESULT_MISMATCH ->
				GrpcEntityExplanationEntityState.GRPC_ENTITY_EXPLANATION_ENTITY_STATE_FILTER_RESULT_MISMATCH;
		};
	}

	/**
	 * Restores the explained entity state received from a peer.
	 *
	 * @param value explained entity state received in the response
	 * @return the corresponding Java constant
	 * @throws EvitaInvalidUsageException when the peer sends an unknown explained entity state
	 */
	@Nonnull
	public static EntityState toEntityState(@Nonnull GrpcEntityExplanationEntityState value) {
		return switch (value) {
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_PRIMARY_KEY_ABSENT -> EntityState.PRIMARY_KEY_ABSENT;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_NOT_IN_SCOPE -> EntityState.NOT_IN_SCOPE;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_NO_VALUES_IN_LOCALE -> EntityState.NO_VALUES_IN_LOCALE;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_EXCLUDED_BY_FILTER -> EntityState.EXCLUDED_BY_FILTER;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_ON_PAGE -> EntityState.ON_PAGE;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_IN_RESULT_OFF_PAGE -> EntityState.IN_RESULT_OFF_PAGE;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_FILTER_RESULT_MISMATCH -> EntityState.FILTER_RESULT_MISMATCH;
			case GRPC_ENTITY_EXPLANATION_ENTITY_STATE_UNKNOWN, UNRECOGNIZED ->
				throw new EvitaInvalidUsageException("Unrecognized remote explained entity state: " + value);
		};
	}
}
