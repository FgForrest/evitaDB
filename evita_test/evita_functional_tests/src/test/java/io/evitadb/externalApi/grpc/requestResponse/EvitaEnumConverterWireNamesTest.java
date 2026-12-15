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

package io.evitadb.externalApi.grpc.requestResponse;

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
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.schema.AttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EvolutionMode;
import io.evitadb.api.requestResponse.schema.GlobalAttributeUniquenessType;
import io.evitadb.api.requestResponse.schema.OrderBehaviour;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingContent;
import io.evitadb.api.statistics.AttributeIndexType;
import io.evitadb.api.statistics.CatalogStatisticsComponent;
import io.evitadb.api.statistics.ComponentAvailability;
import io.evitadb.api.statistics.IndexBrowseOrdering;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.dataType.ContainerType;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.SERIALIZATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@link EvitaEnumConverter} publishes every enum constant under the wire constant of the same name and
 * reads it back as the same constant.
 *
 * A round trip alone cannot see two constants swapped in both directions at once: the Java server and the Java driver
 * share the converter, so they would agree with each other while every other client reads the opposite. The name is an
 * independent statement of what a wire constant means, which is why it is compared as well. Constants that are named
 * differently on the wire, and wire constants without a Java counterpart, are listed explicitly in the table below.
 *
 * Wire constants are walked through too. Several decoders end with a `default` branch, so a constant added to the
 * proto file and forgotten in the decoder compiles and fails only when a client sends it.
 *
 * The enums of storage parts, conflict resolution, filter accelerators, entity index types, schema capabilities and
 * schema element kinds are verified by the tests of their own converters.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("EvitaEnumConverter wire names")
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(SERIALIZATION)
class EvitaEnumConverterWireNamesTest {
	/**
	 * Name protobuf gives to the value of a constant that only a newer version of the proto file defines.
	 */
	private static final String UNRECOGNIZED = "UNRECOGNIZED";

	/**
	 * Lists the enums converted in both directions.
	 *
	 * @return one row per pair of enums
	 */
	@Nonnull
	private static Stream<EnumPair<?, ?>> enumsConvertedBothWays() {
		return Stream.of(
			EnumPair.of(
				CatalogState.class, GrpcCatalogState.class, "",
				EvitaEnumConverter::toGrpcCatalogState, EvitaEnumConverter::toCatalogState
			).withoutCounterpart(GrpcCatalogState.UNKNOWN_CATALOG_STATE),
			EnumPair.of(
				QueryPriceMode.class, GrpcQueryPriceMode.class, "",
				EvitaEnumConverter::toGrpcQueryPriceMode, EvitaEnumConverter::toQueryPriceMode
			),
			EnumPair.of(
				PriceContentMode.class, GrpcPriceContentMode.class, "",
				EvitaEnumConverter::toGrpcPriceContentMode, EvitaEnumConverter::toPriceContentMode
			).renamed(Map.of(PriceContentMode.NONE, GrpcPriceContentMode.FETCH_NONE)),
			EnumPair.of(
				OrderDirection.class, GrpcOrderDirection.class, "",
				EvitaEnumConverter::toGrpcOrderDirection, EvitaEnumConverter::toOrderDirection
			),
			EnumPair.of(
				OrderBehaviour.class, GrpcOrderBehaviour.class, "",
				EvitaEnumConverter::toGrpcOrderBehaviour, EvitaEnumConverter::toOrderBehaviour
			),
			EnumPair.of(
				EmptyHierarchicalEntityBehaviour.class, GrpcEmptyHierarchicalEntityBehaviour.class, "",
				EvitaEnumConverter::toGrpcEmptyHierarchicalEntityBehaviour,
				EvitaEnumConverter::toEmptyHierarchicalEntityBehaviour
			),
			EnumPair.of(
				StatisticsBase.class, GrpcStatisticsBase.class, "",
				EvitaEnumConverter::toGrpcStatisticsBase, EvitaEnumConverter::toStatisticsBase
			),
			EnumPair.of(
				StatisticsType.class, GrpcStatisticsType.class, "",
				EvitaEnumConverter::toGrpcStatisticsType, EvitaEnumConverter::toStatisticsType
			),
			EnumPair.of(
				HistogramBehavior.class, GrpcHistogramBehavior.class, "",
				EvitaEnumConverter::toGrpcHistogramBehavior, EvitaEnumConverter::toHistogramBehavior
			),
			EnumPair.of(
				ManagedReferencesBehaviour.class, GrpcManagedReferencesBehaviour.class, "",
				EvitaEnumConverter::toGrpcManagedReferencesBehaviour, EvitaEnumConverter::toManagedReferencesBehaviour
			),
			EnumPair.of(
				HierarchyParentsBehaviour.class, GrpcHierarchyParentsBehaviour.class, "",
				EvitaEnumConverter::toGrpcHierarchyParentsBehaviour, EvitaEnumConverter::toHierarchyParentsBehaviour
			),
			EnumPair.of(
				AttributeSpecialValue.class, GrpcAttributeSpecialValue.class, "",
				EvitaEnumConverter::toGrpcAttributeSpecialValue, EvitaEnumConverter::toAttributeSpecialValue
			),
			EnumPair.of(
				FacetStatisticsDepth.class, GrpcFacetStatisticsDepth.class, "",
				EvitaEnumConverter::toGrpcFacetStatisticsDepth, EvitaEnumConverter::toFacetStatisticsDepth
			).renamed(Map.of(FacetStatisticsDepth.NONE, GrpcFacetStatisticsDepth.STATISTICS_NONE)),
			EnumPair.of(
				FacetRelationType.class, GrpcFacetRelationType.class, "",
				EvitaEnumConverter::toGrpcFacetRelationType, EvitaEnumConverter::toFacetRelationType
			).refusingWithAnyError(),
			EnumPair.of(
				FacetGroupRelationLevel.class, GrpcFacetGroupRelationLevel.class, "",
				EvitaEnumConverter::toGrpcFacetGroupRelationLevel, EvitaEnumConverter::toFacetGroupRelationLevel
			).refusingWithAnyError(),
			EnumPair.of(
				TraversalMode.class, GrpcTraversalMode.class, "",
				EvitaEnumConverter::toGrpcTraversalMode, EvitaEnumConverter::toTraversalMode
			).refusingWithAnyError(),
			EnumPair.of(
				PriceInnerRecordHandling.class, GrpcPriceInnerRecordHandling.class, "",
				EvitaEnumConverter::toGrpcPriceInnerRecordHandling, EvitaEnumConverter::toPriceInnerRecordHandling
			),
			EnumPair.of(
				Cardinality.class, GrpcCardinality.class, "",
				EvitaEnumConverter::toGrpcCardinality, it -> EvitaEnumConverter.toCardinality(it).orElse(null)
			).withoutCounterpart(GrpcCardinality.NOT_SPECIFIED).decodingUnknownToNull(),
			EnumPair.of(
				CatalogEvolutionMode.class, GrpcCatalogEvolutionMode.class, "",
				EvitaEnumConverter::toGrpcCatalogEvolutionMode, EvitaEnumConverter::toCatalogEvolutionMode
			),
			EnumPair.of(
				EvolutionMode.class, GrpcEvolutionMode.class, "",
				EvitaEnumConverter::toGrpcEvolutionMode, EvitaEnumConverter::toEvolutionMode
			),
			EnumPair.of(
				QueryPhase.class, GrpcQueryPhase.class, "",
				EvitaEnumConverter::toGrpcQueryPhase, EvitaEnumConverter::toQueryPhase
			),
			EnumPair.of(
				EntityExistence.class, GrpcEntityExistence.class, "",
				EvitaEnumConverter::toGrpcEntityExistence, EvitaEnumConverter::toEntityExistence
			),
			EnumPair.of(
				AttributeUniquenessType.class, GrpcAttributeUniquenessType.class, "",
				EvitaEnumConverter::toGrpcAttributeUniquenessType, EvitaEnumConverter::toAttributeUniquenessType
			),
			EnumPair.of(
				GlobalAttributeUniquenessType.class, GrpcGlobalAttributeUniquenessType.class, "",
				EvitaEnumConverter::toGrpcGlobalAttributeUniquenessType,
				EvitaEnumConverter::toGlobalAttributeUniquenessType
			).renamed(
				Map.of(
					GlobalAttributeUniquenessType.NOT_UNIQUE, GrpcGlobalAttributeUniquenessType.NOT_GLOBALLY_UNIQUE
				)
			),
			EnumPair.of(
				CommitBehavior.class, GrpcCommitBehavior.class, "",
				EvitaEnumConverter::toGrpcCommitBehavior, EvitaEnumConverter::toCommitBehavior
			).renamed(
				Map.of(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, GrpcCommitBehavior.WAIT_FOR_LOG_PERSISTENCE)
			).refusingWithAnyError(),
			EnumPair.of(
				CaptureArea.class, GrpcChangeCaptureArea.class, "",
				EvitaEnumConverter::toGrpcChangeCaptureArea, EvitaEnumConverter::toCaptureArea
			).refusingWithAnyError(),
			EnumPair.of(
				Operation.class, GrpcChangeCaptureOperation.class, "",
				EvitaEnumConverter::toGrpcOperation, EvitaEnumConverter::toOperation
			).refusingWithAnyError(),
			EnumPair.of(
				ContainerType.class, GrpcChangeCaptureContainerType.class, "CONTAINER_",
				EvitaEnumConverter::toGrpcChangeCaptureContainerType, EvitaEnumConverter::toContainerType
			).refusingWithAnyError(),
			EnumPair.of(
				ChangeCaptureContent.class, GrpcChangeCaptureContent.class, "CHANGE_",
				EvitaEnumConverter::toGrpcChangeCaptureContent, EvitaEnumConverter::toCaptureContent
			).refusingWithAnyError(),
			EnumPair.of(
				TrafficRecordingContent.class, GrpcTrafficRecordingContent.class, "TRAFFIC_RECORDING_",
				EvitaEnumConverter::toGrpcChangeCaptureContent, EvitaEnumConverter::toCaptureContent
			).refusingWithAnyError(),
			EnumPair.of(
				TaskSimplifiedState.class, GrpcTaskSimplifiedState.class, "TASK_",
				EvitaEnumConverter::toGrpcSimplifiedStatus, EvitaEnumConverter::toSimplifiedStatus
			),
			EnumPair.of(
				AttributeInheritanceBehavior.class, GrpcAttributeInheritanceBehavior.class, "",
				EvitaEnumConverter::toGrpcAttributeInheritanceBehavior,
				EvitaEnumConverter::toAttributeInheritanceBehavior
			).refusingWithAnyError(),
			EnumPair.of(
				TaskTrait.class, GrpcTaskTrait.class, "TASK_",
				EvitaEnumConverter::toGrpcTaskTrait, EvitaEnumConverter::toTaskTrait
			),
			EnumPair.of(
				Scope.class, GrpcEntityScope.class, "SCOPE_",
				EvitaEnumConverter::toGrpcScope, EvitaEnumConverter::toScope
			),
			EnumPair.of(
				TrafficRecordingType.class, GrpcTrafficRecordingType.class, "TRAFFIC_RECORDING_",
				EvitaEnumConverter::toGrpcTrafficRecordingType, EvitaEnumConverter::toTrafficRecordingType
			).renamed(
				Map.of(
					TrafficRecordingType.SESSION_CLOSE, GrpcTrafficRecordingType.TRAFFIC_RECORDING_SESSION_FINISH
				)
			),
			EnumPair.of(
				ReferenceIndexType.class, GrpcReferenceIndexType.class, "REFERENCE_INDEX_TYPE_",
				EvitaEnumConverter::toGrpcReferenceIndexType, EvitaEnumConverter::toReferenceIndexType
			),
			EnumPair.of(
				ReferenceIndexedComponents.class, GrpcReferenceIndexedComponents.class,
				"REFERENCE_INDEXED_COMPONENTS_",
				EvitaEnumConverter::toGrpcReferenceIndexedComponents, EvitaEnumConverter::toReferenceIndexedComponents
			),
			EnumPair.of(
				CatalogStatisticsComponent.class, GrpcCatalogStatisticsComponent.class, "COMPONENT_",
				EvitaEnumConverter::toGrpcCatalogStatisticsComponent, EvitaEnumConverter::toCatalogStatisticsComponent
			).withoutCounterpart(GrpcCatalogStatisticsComponent.COMPONENT_UNSPECIFIED),
			EnumPair.of(
				ComponentAvailability.class, GrpcComponentAvailability.class, "AVAILABILITY_",
				EvitaEnumConverter::toGrpcComponentAvailability, EvitaEnumConverter::toComponentAvailability
			).withoutCounterpart(GrpcComponentAvailability.AVAILABILITY_UNSPECIFIED),
			EnumPair.of(
				IndexBrowseOrdering.class, GrpcIndexBrowseOrdering.class, "INDEX_BROWSE_ORDERING_",
				EvitaEnumConverter::toGrpcIndexBrowseOrdering, EvitaEnumConverter::toIndexBrowseOrdering
			),
			EnumPair.of(
				AttributeIndexType.class, GrpcAttributeIndexType.class, "ATTRIBUTE_INDEX_TYPE_",
				EvitaEnumConverter::toGrpcAttributeIndexType, EvitaEnumConverter::toAttributeIndexType
			).withoutCounterpart(GrpcAttributeIndexType.ATTRIBUTE_INDEX_TYPE_UNSPECIFIED)
		);
	}

	/**
	 * Lists the enums that are only sent. Nothing in the product reads them back, a client works with the wire
	 * constant as it is.
	 *
	 * @return one row per pair of enums
	 */
	@Nonnull
	private static Stream<EnumPair<?, ?>> enumsOnlySent() {
		return Stream.of(
			EnumPair.of(
				HealthProblem.class, GrpcHealthProblem.class, "", EvitaEnumConverter::toGrpcHealthProblem, null
			),
			EnumPair.of(
				ReadinessState.class, GrpcReadiness.class, "API_", EvitaEnumConverter::toGrpcReadinessState, null
			),
			EnumPair.of(
				ClassifierType.class, GrpcClassifierType.class, "CLASSIFIER_TYPE_",
				EvitaEnumConverter::toGrpcClassifierType, null
			),
			EnumPair.of(
				NamingConvention.class, GrpcNamingConvention.class, "",
				EvitaEnumConverter::toGrpcNamingConvention, null
			),
			// tells the client which phase its transaction has finished - the name of the phase differs from the name
			// of the behaviour that waits for it
			EnumPair.of(
				CommitBehavior.class, GrpcTransactionPhase.class, "", EvitaEnumConverter::toGrpcCommitPhase, null
			).renamed(
				Map.of(
					CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, GrpcTransactionPhase.CONFLICTS_RESOLVED,
					CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, GrpcTransactionPhase.WAL_PERSISTED,
					CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, GrpcTransactionPhase.CHANGES_VISIBLE
				)
			)
		);
	}

	/**
	 * Lists every pair of enums.
	 *
	 * @return one row per pair of enums
	 */
	@Nonnull
	private static Stream<EnumPair<?, ?>> allEnums() {
		return Stream.concat(enumsConvertedBothWays(), enumsOnlySent());
	}

	/**
	 * Sends every Java constant and compares the name of the wire constant it arrives as.
	 *
	 * @param pair the pair of enums
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("allEnums")
	@DisplayName("should send every constant under its own name")
	void shouldSendEveryConstantUnderItsOwnName(@Nonnull EnumPair<?, ?> pair) {
		pair.assertEveryJavaConstantSentUnderItsName();
	}

	/**
	 * Decodes every wire constant that means something and compares it with the Java constant of the same name.
	 *
	 * @param pair the pair of enums
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("enumsConvertedBothWays")
	@DisplayName("should read every wire constant as the constant of the same name")
	void shouldReadEveryWireConstantAsTheConstantOfTheSameName(@Nonnull EnumPair<?, ?> pair) {
		pair.assertEveryWireConstantReadAsItsNamesake();
	}

	/**
	 * Decodes the wire constants that stand for no Java value, among them the one protobuf substitutes for a value
	 * sent by a newer peer. None of them may turn into a regular value.
	 *
	 * @param pair the pair of enums
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("enumsConvertedBothWays")
	@DisplayName("should never read an unknown wire constant as a regular value")
	void shouldNeverReadUnknownWireConstantAsRegularValue(@Nonnull EnumPair<?, ?> pair) {
		pair.assertUnknownWireConstantsNotRead();
	}

	/**
	 * A catalog the server cannot describe and a reference without a declared cardinality have wire constants of
	 * their own, so that a client can tell them from the first regular value.
	 */
	@Test
	@DisplayName("should send a missing value as the constant reserved for it")
	void shouldSendMissingValueAsReservedConstant() {
		assertEquals(GrpcCatalogState.UNKNOWN_CATALOG_STATE, EvitaEnumConverter.toGrpcCatalogState(null));
		assertEquals(GrpcCardinality.NOT_SPECIFIED, EvitaEnumConverter.toGrpcCardinality(null));
	}

	/**
	 * A Java enum, the enum it is published as and both directions of their conversion.
	 *
	 * @param javaType           the Java enum
	 * @param wireType           the generated enum
	 * @param wirePrefix         what the names of the wire constants start with in addition to the Java name
	 * @param encoder            converts the Java constant to the wire constant
	 * @param decoder            converts the wire constant to the Java constant, null when the server only sends it
	 * @param renamed            the constants whose names differ
	 * @param withoutCounterpart the wire constants that stand for no Java constant
	 * @param unknownConstant    what the decoder does with a wire constant that stands for no Java constant
	 * @param <J>                the type of the Java enum
	 * @param <W>                the type of the generated enum
	 */
	private record EnumPair<J extends Enum<J>, W extends Enum<W>>(
		@Nonnull Class<J> javaType,
		@Nonnull Class<W> wireType,
		@Nonnull String wirePrefix,
		@Nonnull Function<J, W> encoder,
		@Nullable Function<W, J> decoder,
		@Nonnull Map<J, W> renamed,
		@Nonnull Set<W> withoutCounterpart,
		@Nonnull UnknownConstant unknownConstant
	) {

		/**
		 * Creates a pair whose constants differ by the prefix only.
		 *
		 * @param javaType   the Java enum
		 * @param wireType   the generated enum
		 * @param wirePrefix what the names of the wire constants start with in addition to the Java name
		 * @param encoder    converts the Java constant to the wire constant
		 * @param decoder    converts the wire constant to the Java constant, null when the server only sends it
		 * @param <J>        the type of the Java enum
		 * @param <W>        the type of the generated enum
		 * @return the pair
		 */
		@Nonnull
		static <J extends Enum<J>, W extends Enum<W>> EnumPair<J, W> of(
			@Nonnull Class<J> javaType,
			@Nonnull Class<W> wireType,
			@Nonnull String wirePrefix,
			@Nonnull Function<J, W> encoder,
			@Nullable Function<W, J> decoder
		) {
			return new EnumPair<>(
				javaType, wireType, wirePrefix, encoder, decoder, Map.of(), Set.of(), UnknownConstant.INVALID_USAGE
			);
		}

		/**
		 * States the constants whose names differ.
		 *
		 * @param constants the wire constants by the Java constants they stand for
		 * @return a copy of this pair
		 */
		@Nonnull
		EnumPair<J, W> renamed(@Nonnull Map<J, W> constants) {
			return new EnumPair<>(
				this.javaType, this.wireType, this.wirePrefix, this.encoder, this.decoder,
				constants, this.withoutCounterpart, this.unknownConstant
			);
		}

		/**
		 * States the wire constant that stands for no Java constant.
		 *
		 * @param constant the wire constant
		 * @return a copy of this pair
		 */
		@Nonnull
		EnumPair<J, W> withoutCounterpart(@Nonnull W constant) {
			return new EnumPair<>(
				this.javaType, this.wireType, this.wirePrefix, this.encoder, this.decoder,
				this.renamed, Set.of(constant), this.unknownConstant
			);
		}

		/**
		 * States that the decoder refuses an unknown wire constant, but not necessarily as a mistake of the client.
		 *
		 * @return a copy of this pair
		 */
		@Nonnull
		EnumPair<J, W> refusingWithAnyError() {
			return new EnumPair<>(
				this.javaType, this.wireType, this.wirePrefix, this.encoder, this.decoder,
				this.renamed, this.withoutCounterpart, UnknownConstant.ANY_ERROR
			);
		}

		/**
		 * States that the decoder treats an unknown wire constant as a missing value.
		 *
		 * @return a copy of this pair
		 */
		@Nonnull
		EnumPair<J, W> decodingUnknownToNull() {
			return new EnumPair<>(
				this.javaType, this.wireType, this.wirePrefix, this.encoder, this.decoder,
				this.renamed, this.withoutCounterpart, UnknownConstant.MISSING_VALUE
			);
		}

		/**
		 * Asserts that each Java constant is sent as the wire constant of its name.
		 */
		void assertEveryJavaConstantSentUnderItsName() {
			for (final J constant : this.javaType.getEnumConstants()) {
				assertEquals(getWireNamesake(constant), this.encoder.apply(constant), () -> constant + " is sent");
			}
		}

		/**
		 * Asserts that each wire constant is read as the Java constant of its name and that none is left over that
		 * this pair does not list as a constant without a counterpart.
		 */
		void assertEveryWireConstantReadAsItsNamesake() {
			final Set<W> unread = EnumSet.allOf(this.wireType);
			unread.removeAll(getUnknownConstants());
			for (final J constant : this.javaType.getEnumConstants()) {
				final W namesake = getWireNamesake(constant);
				assertEquals(constant, getDecoder().apply(namesake), () -> namesake + " is read");
				unread.remove(namesake);
			}
			assertEquals(Set.of(), unread, "these wire constants stand for no Java constant");
		}

		/**
		 * Asserts that no wire constant without a counterpart is read as a regular value.
		 */
		void assertUnknownWireConstantsNotRead() {
			for (final W constant : getUnknownConstants()) {
				switch (this.unknownConstant) {
					case INVALID_USAGE -> assertThrows(
						EvitaInvalidUsageException.class, () -> getDecoder().apply(constant),
						() -> constant + " must be refused as a mistake of the client"
					);
					case ANY_ERROR -> assertInstanceOf(
						EvitaError.class,
						assertThrows(
							RuntimeException.class, () -> getDecoder().apply(constant),
							() -> constant + " must be refused"
						)
					);
					case MISSING_VALUE -> assertNull(
						getDecoder().apply(constant), () -> constant + " must be read as a missing value"
					);
				}
			}
		}

		/**
		 * Finds the wire constant that names the Java constant.
		 *
		 * @param constant the Java constant
		 * @return the wire constant
		 */
		@Nonnull
		private W getWireNamesake(@Nonnull J constant) {
			final W differentlyNamed = this.renamed.get(constant);
			return differentlyNamed == null ?
				Enum.valueOf(this.wireType, this.wirePrefix + constant.name()) : differentlyNamed;
		}

		/**
		 * Returns the wire constants that stand for no Java constant, including the substitute for a value only
		 * a newer peer knows.
		 *
		 * @return the wire constants
		 */
		@Nonnull
		private List<W> getUnknownConstants() {
			return Stream.concat(
				this.withoutCounterpart.stream(), Stream.of(Enum.valueOf(this.wireType, UNRECOGNIZED))
			).toList();
		}

		/**
		 * Returns the decoder of a pair converted in both directions.
		 *
		 * @return the decoder
		 */
		@Nonnull
		private Function<W, J> getDecoder() {
			assertTrue(this.decoder != null, "the pair is converted in one direction only");
			return this.decoder;
		}

		@Nonnull
		@Override
		public String toString() {
			return this.javaType.getSimpleName() + " as " + this.wireType.getSimpleName();
		}
	}

	/**
	 * What a decoder does with a wire constant that stands for no Java constant.
	 */
	private enum UnknownConstant {
		/**
		 * Refuses it as a mistake of the peer that sent it.
		 */
		INVALID_USAGE,
		/**
		 * Refuses it without saying whose mistake it is.
		 */
		ANY_ERROR,
		/**
		 * Treats it as a value that has not been sent.
		 */
		MISSING_VALUE
	}

}
