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

package io.evitadb.externalApi.grpc.services;

import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Int32Value;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Int64Value;
import com.google.protobuf.StringValue;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.exception.IndexNotReady;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.query.parser.DefaultQueryParser;
import io.evitadb.api.query.require.AttributeContent;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.driver.interceptor.ClientSessionInterceptor.SessionIdHolder;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.GrpcTrafficRecord.BodyCase;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.UUIDUtil;
import io.evitadb.utils.VersionUtils.SemVer;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.Serializable;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.externalApi.grpc.query.QueryConverter.convertQueryParam;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a gRPC client can read recorded traffic back: the history listed forwards, in reverse and as
 * a stream, narrowed by the criteria the client sends, and the overview of the recorded labels.
 *
 * All traffic is produced over gRPC as well, so the expectations are stated in terms of what the client sent. Traffic
 * recording has to be enabled before the catalog is opened and no shared data set does that, hence the class runs its
 * own engine and server.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("gRPC traffic recording history")
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(TRAFFIC_ENGINE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EvitaTrafficRecordingServiceHistoryTest implements EvitaTestSupport {
	/**
	 * Owner of the allocated ports and label of the test directories.
	 */
	private static final String DATA_SET_NAME = "grpcTrafficRecordingHistoryTest";
	/**
	 * The only entity collection of the test catalog.
	 */
	private static final String ENTITY_TYPE = "Product";
	/**
	 * The only attribute of the entity collection.
	 */
	private static final String ATTRIBUTE_CODE = "code";
	/**
	 * Primary key of the entity that exists before the recording starts.
	 */
	private static final int EXISTING_ENTITY = 1;
	/**
	 * Primary key of the entity created by the recorded session.
	 */
	private static final int CREATED_ENTITY = 2;
	/**
	 * Description the recorded session assigns to the entity schema.
	 */
	private static final String SCHEMA_DESCRIPTION = "Things we sell.";
	/**
	 * Label with a text value attached to the recorded query.
	 */
	private static final String LABEL_TENANT = "tenant";
	/**
	 * Value of the {@link #LABEL_TENANT} label.
	 */
	private static final String LABEL_TENANT_VALUE = "acme";
	/**
	 * Label with a numeric value attached to the recorded query.
	 */
	private static final String LABEL_PAGE = "page";
	/**
	 * Value of the {@link #LABEL_PAGE} label.
	 */
	private static final int LABEL_PAGE_VALUE = 42;
	/**
	 * Result cap used where the test wants everything that matches.
	 */
	private static final int NO_LIMIT = 1_000;
	/**
	 * Longest time the tests wait for the server.
	 */
	private static final int TIMEOUT_IN_SECONDS = 30;

	/**
	 * Isolated engine directories.
	 */
	private TestPaths paths;
	/**
	 * Engine with traffic recording and source query tracking enabled.
	 */
	private Evita evita;
	/**
	 * Server exposing the gRPC API of {@link #evita}.
	 */
	private EvitaServer evitaServer;
	/**
	 * Builder of the gRPC stubs pointed at {@link #evitaServer}.
	 */
	private GrpcClientBuilder clientBuilder;
	/**
	 * Session that wrote an entity, changed its schema, queried with labels and fetched an entity.
	 */
	private GrpcUuid recordedSession;

	/**
	 * Starts the engine and the server, and records the session most of the tests read back.
	 */
	@BeforeAll
	void setUp() {
		this.paths = createTestPaths(DATA_SET_NAME);
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(
					ServerOptions.builder()
						.trafficRecording(
							TrafficRecordingOptions.builder()
								.enabled(true)
								.sourceQueryTracking(true)
								// the tests move the sessions to the history themselves, a move in the middle of a test
								// would change the history between two reads the test compares
								.trafficFlushIntervalInMilliseconds(TimeUnit.HOURS.toMillis(1))
								.build()
						)
						.build()
				)
				.build()
		);
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(ENTITY_TYPE)
					.withoutGeneratedPrimaryKey()
					.withAttribute(ATTRIBUTE_CODE, String.class)
					.updateVia(session);
				session.createNewEntity(ENTITY_TYPE, EXISTING_ENTITY)
					.setAttribute(ATTRIBUTE_CODE, "existing")
					.upsertVia(session);
				session.goLiveAndClose();
			}
		);
		this.evitaServer = new EvitaServer(
			this.evita,
			EvitaParameterResolver.createApiOptions(
				DATA_SET_NAME, this.evita, getPortManager(), GrpcProvider.CODE, SystemProvider.CODE
			)
		);
		this.evitaServer.run();
		this.clientBuilder = TestGrpcClientBuilderCreator.getBuilder(
			new ClientSessionInterceptor(
				EvitaClientConfiguration.builder().build().clientId(),
				new SemVer(2025, 4)
			),
			this.evitaServer.getExternalApiServer()
		);

		awaitRecordingIndex();
		this.recordedSession = recordSession(
			sessionStub -> {
				createEntity(sessionStub, CREATED_ENTITY);
				describeEntitySchema(sessionStub);
				queryExistingEntity(
					sessionStub,
					"label(?, ?), label(?, ?)",
					LABEL_TENANT, LABEL_TENANT_VALUE, LABEL_PAGE, LABEL_PAGE_VALUE
				);
				fetchExistingEntity(sessionStub);
			}
		);
	}

	/**
	 * Stops the server and the engine, then releases the ports and the directories.
	 *
	 * @throws Exception when the server does not stop in time
	 */
	@AfterAll
	void tearDown() throws Exception {
		if (this.evitaServer != null) {
			final CompletableFuture<Void> stopped = this.evitaServer.stop();
			getPortManager().releasePortsOnCompletion(DATA_SET_NAME, stopped);
			stopped.get(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS);
		}
		if (this.evita != null) {
			this.evita.close();
		}
		if (this.paths != null) {
			// the API options place the server certificates next to the storage directory
			FileUtils.deleteDirectory(Path.of(this.paths.storage() + "-certificates"));
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * Forgets the session the client was bound to, so that a failed test does not affect the next one.
	 */
	@AfterEach
	void forgetClientSession() {
		SessionIdHolder.reset();
	}

	/**
	 * What a client learns about the recorded operations.
	 */
	@Nested
	@DisplayName("Wire format")
	class WireFormat {

		/**
		 * Verifies that a catalog schema mutation has its own field in the mutation body.
		 *
		 * @throws InvalidProtocolBufferException if the encoded mutation cannot be parsed
		 */
		@Test
		@DisplayName("should decode a catalog schema mutation as field three")
		void shouldDecodeCatalogSchemaMutationWhenFieldThreeIsPresent() throws InvalidProtocolBufferException {
			final GrpcTrafficMutationContainer decoded =
				GrpcTrafficMutationContainer.parseFrom(new byte[]{26, 0});
			final FieldDescriptor field = decoded.getDescriptorForType().findFieldByName("catalogSchemaMutation");
			assertNotNull(field);
			assertEquals(3, field.getNumber());
			assertEquals(GrpcLocalCatalogSchemaMutation.getDefaultInstance(), decoded.getField(field));
			assertTrue(decoded.hasField(field));
			assertEquals(GrpcTrafficMutationScope.TRAFFIC_MUTATION_SCOPE_UNSPECIFIED, decoded.getScope());
		}

		/**
		 * Verifies that scope and a legacy mutation payload can coexist.
		 *
		 * @throws InvalidProtocolBufferException if the encoded mutation cannot be parsed
		 */
		@Test
		@DisplayName("should decode scope from field four alongside the entity schema payload")
		void shouldDecodeScopeAlongsideLegacyMutationPayload() throws InvalidProtocolBufferException {
			final GrpcTrafficMutationContainer decoded =
				GrpcTrafficMutationContainer.parseFrom(new byte[]{18, 0, 32, 3});
			assertTrue(decoded.hasSchemaMutation());
			assertEquals(GrpcTrafficMutationScope.TRAFFIC_MUTATION_SCOPE_CATALOG_SCHEMA, decoded.getScope());
		}

		/**
		 * Verifies that the transaction response reads the rollback flag from field three.
		 *
		 * @throws InvalidProtocolBufferException if the encoded response cannot be parsed
		 */
		@Test
		@DisplayName("should decode the rollback flag as field three")
		void shouldDecodeRollbackOnlyWhenFieldThreeIsPresent() throws InvalidProtocolBufferException {
			final GrpcTransactionResponse decoded = GrpcTransactionResponse.parseFrom(new byte[]{24, 1});
			final FieldDescriptor field = decoded.getDescriptorForType().findFieldByName("rollbackOnly");
			assertNotNull(field);
			assertEquals(3, field.getNumber());
			assertEquals(true, decoded.getField(field));
			assertEquals(false, GrpcTransactionResponse.getDefaultInstance().getField(field));
		}
	}

	@Nested
	@DisplayName("Contents of the history")
	class Contents {

		/**
		 * Records catalog settings, global attribute creation and changes, and collection lifecycle operations.
		 */
		@Test
		@DisplayName("should return every recorded schema mutation of the catalog with its body")
		void shouldReturnCatalogSchemaMutationsWhenReadingBodies() {
			final UUID sessionId;
			try (final EvitaSessionContract session = EvitaTrafficRecordingServiceHistoryTest.this.evita
				.createReadWriteSession(TEST_CATALOG)) {
				sessionId = session.getId();
				session.updateCatalogSchema(session.getCatalogSchema().openForWrite()
					.withDescription("Product catalog")
					.verifyCatalogSchemaStrictly()
					.withConflictResolution(new ConflictResolution(ConflictPolicy.CATALOG))
					.withAttribute("manufacturer", String.class));
				session.updateCatalogSchema(
					new ModifyAttributeSchemaDescriptionMutation("manufacturer", "Product manufacturer")
				);
				session.defineEntitySchema("Accessory").updateVia(session);
				assertTrue(session.renameCollection("Accessory", "Component"));
				assertTrue(session.deleteCollection("Component"));
			}
			await()
				.atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
				.until(() -> {
					moveClosedSessionsToHistory();
					return isInHistory(TrafficRecordingCaptureRequest.builder().sessionId(sessionId).build());
				});

			final List<GrpcTrafficRecord> mutations = list(
				bodiesOf(EvitaDataTypesConverter.toGrpcUuid(sessionId))
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_MUTATION).build(),
				NO_LIMIT
			);
			final List<GrpcTrafficMutationContainer> bodies = mutations.stream()
				.map(GrpcTrafficRecord::getMutation)
				.toList();
			assertEquals(
				Set.of(GrpcTrafficMutationScope.TRAFFIC_MUTATION_SCOPE_CATALOG_SCHEMA),
				bodies.stream().map(GrpcTrafficMutationContainer::getScope).collect(Collectors.toSet())
			);
			assertEquals(
				Set.of(
					GrpcLocalCatalogSchemaMutation.MutationCase.MODIFYCATALOGSCHEMADESCRIPTIONMUTATION,
					GrpcLocalCatalogSchemaMutation.MutationCase.DISALLOWEVOLUTIONMODEINCATALOGSCHEMAMUTATION,
					GrpcLocalCatalogSchemaMutation.MutationCase.MODIFYCATALOGSCHEMACONFLICTRESOLUTIONMUTATION,
					GrpcLocalCatalogSchemaMutation.MutationCase.CREATEGLOBALATTRIBUTESCHEMAMUTATION
				),
				bodies.stream()
					.filter(GrpcTrafficMutationContainer::hasCatalogSchemaMutation)
					.map(body -> body.getCatalogSchemaMutation().getMutationCase())
					.collect(Collectors.toSet())
			);
			assertEquals(
				Set.of(
					GrpcEntitySchemaMutation.MutationCase.CREATEENTITYSCHEMAMUTATION,
					GrpcEntitySchemaMutation.MutationCase.MODIFYATTRIBUTESCHEMADESCRIPTIONMUTATION,
					GrpcEntitySchemaMutation.MutationCase.MODIFYENTITYSCHEMANAMEMUTATION,
					GrpcEntitySchemaMutation.MutationCase.REMOVEENTITYSCHEMAMUTATION
				),
				bodies.stream()
					.filter(GrpcTrafficMutationContainer::hasSchemaMutation)
					.map(body -> body.getSchemaMutation().getMutationCase())
					.collect(Collectors.toSet())
			);
			final GrpcModifyAttributeSchemaDescriptionMutation globalAttributeDescription = bodies.stream()
				.map(GrpcTrafficMutationContainer::getSchemaMutation)
				.filter(GrpcEntitySchemaMutation::hasModifyAttributeSchemaDescriptionMutation)
				.map(GrpcEntitySchemaMutation::getModifyAttributeSchemaDescriptionMutation)
				.findFirst()
				.orElseThrow();
			assertEquals("manufacturer", globalAttributeDescription.getName());
			assertEquals("Product manufacturer", globalAttributeDescription.getDescription().getValue());
		}

		@Test
		@DisplayName("Should return everything the session did in the order it did it")
		void shouldReturnEverythingTheSessionDidWhenBodiesAreRequested() {
			final List<GrpcTrafficRecord> records = list(criteriaOfRecordedSession(), NO_LIMIT);

			assertEquals(
				List.of(
					BodyCase.SESSIONSTART, BodyCase.MUTATION, BodyCase.MUTATION, BodyCase.SOURCEQUERY,
					BodyCase.QUERY, BodyCase.SOURCEQUERYSTATISTICS, BodyCase.FETCH, BodyCase.SESSIONCLOSE
				),
				records.stream().map(GrpcTrafficRecord::getBodyCase).toList()
			);
			final GrpcUuid recordedSessionId = EvitaTrafficRecordingServiceHistoryTest.this.recordedSession;
			for (int i = 0; i < records.size(); i++) {
				final GrpcTrafficRecord trafficRecord = records.get(i);
				assertEquals(recordedSessionId, trafficRecord.getSessionId());
				assertEquals(i, trafficRecord.getRecordSessionOffset());
				// a client recognizes the last record of the session by this number
				assertEquals(records.size(), trafficRecord.getSessionRecordsCount());
				assertFalse(trafficRecord.hasFinishedWithError());
			}

			final GrpcTrafficMutationContainer recordedEntityMutation = records.get(1).getMutation();
			assertEquals(GrpcTrafficMutationScope.TRAFFIC_MUTATION_SCOPE_ENTITY, recordedEntityMutation.getScope());
			final GrpcEntityUpsertMutation entityMutation = recordedEntityMutation
				.getEntityMutation().getEntityUpsertMutation();
			assertEquals(ENTITY_TYPE, entityMutation.getEntityType());
			assertEquals(CREATED_ENTITY, entityMutation.getEntityPrimaryKey().getValue());
			assertEquals(
				"created",
				entityMutation.getMutations(0).getUpsertAttributeMutation().getAttributeValue().getStringValue()
			);

			final GrpcTrafficMutationContainer recordedSchemaMutation = records.get(2).getMutation();
			assertEquals(
				GrpcTrafficMutationScope.TRAFFIC_MUTATION_SCOPE_ENTITY_SCHEMA, recordedSchemaMutation.getScope()
			);
			final GrpcModifyEntitySchemaMutation schemaMutation = recordedSchemaMutation
				.getSchemaMutation().getModifyEntitySchemaMutation();
			assertEquals(ENTITY_TYPE, schemaMutation.getEntityType());
			assertEquals(
				SCHEMA_DESCRIPTION,
				schemaMutation.getEntitySchemaMutations(0)
					.getModifyEntitySchemaDescriptionMutation().getDescription().getValue()
			);

			final GrpcTrafficQueryContainer query = records.get(4).getQuery();
			assertEquals(List.of(EXISTING_ENTITY), query.getPrimaryKeysList());
			assertEquals(1, query.getTotalRecordCount());

			assertEquals(EXISTING_ENTITY, records.get(6).getFetch().getPrimaryKey());

			final GrpcTrafficSessionCloseContainer statistics = records.get(7).getSessionClose();
			assertEquals(records.size(), statistics.getTrafficRecordCount());
			assertEquals(1, statistics.getQueryCount());
			assertEquals(1, statistics.getEntityFetchCount());
			assertEquals(2, statistics.getMutationCount());
			assertEquals(0, statistics.getTrafficRecordsMissedOut());
		}

		@Test
		@DisplayName("Should find everything the server did for a single source query")
		void shouldReturnAllRelatedRecordsWhenSourceQueryLabelIsGiven() {
			final GrpcTrafficRecord sourceQuery = list(criteriaOfRecordedSession(), NO_LIMIT).get(3);
			final GrpcQueryLabel sourceQueryLabel = sourceQuery.getSourceQuery().getLabelsList()
				.stream()
				.filter(label -> Label.LABEL_SOURCE_QUERY.equals(label.getName()))
				.findFirst()
				.orElseThrow();

			final List<GrpcTrafficRecord> related = list(
				GrpcTrafficRecordingCaptureCriteria.newBuilder()
					.setContent(GrpcTrafficRecordingContent.TRAFFIC_RECORDING_BODY)
					.addLabels(sourceQueryLabel)
					.build(),
				NO_LIMIT
			);

			assertEquals(
				List.of(BodyCase.SOURCEQUERY, BodyCase.QUERY, BodyCase.SOURCEQUERYSTATISTICS),
				related.stream().map(GrpcTrafficRecord::getBodyCase).toList()
			);
			assertEquals(sourceQuery, related.get(0));
			final GrpcTrafficSourceQueryStatisticsContainer statistics = related.get(2).getSourceQueryStatistics();
			assertEquals(sourceQuery.getSourceQuery().getSourceQueryId(), statistics.getSourceQueryId());
			assertEquals(1, statistics.getReturnedRecordCount());
			assertEquals(1, statistics.getTotalRecordCount());
		}

		@Test
		@DisplayName("Should return queries a client can execute again")
		void shouldReturnExecutableQueriesWhenBodiesAreRequested() {
			final List<GrpcTrafficRecord> records = list(criteriaOfRecordedSession(), NO_LIMIT);

			final Query recordedQuery = DefaultQueryParser.getInstance()
				.parseQueryUnsafe(records.get(4).getQuery().getQuery());
			assertEquals(filterBy(entityPrimaryKeyInSet(EXISTING_ENTITY)), recordedQuery.getFilterBy());
			assertEquals(require(entityFetch(attributeContentAll())), recordedQuery.getRequire());

			final Query recordedFetch = DefaultQueryParser.getInstance()
				.parseQueryUnsafe(records.get(6).getFetch().getQuery());
			// the recorded fetch carries the primary key separately
			assertEquals(ENTITY_TYPE, recordedFetch.getCollection().getEntityType());
			assertEquals(require(entityFetch(attributeContentAll())), recordedFetch.getRequire());
		}

		@Test
		@DisplayName("Should return the enrichment made for a deleted entity the client asked to get back")
		void shouldReturnEnrichmentWhenDeletedEntityWasReturned() {
			final int deletedEntity = 3;
			final GrpcUuid sessionId = recordSession(
				sessionStub -> {
					createEntity(sessionStub, deletedEntity);
					sessionStub.deleteEntity(
						GrpcDeleteEntityRequest.newBuilder()
							.setEntityType(ENTITY_TYPE)
							.setPrimaryKey(Int32Value.of(deletedEntity))
							.setRequire("attributeContentAll()")
							.build()
					);
				}
			);

			final List<GrpcTrafficRecord> records = list(
				bodiesOf(sessionId)
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_ENRICHMENT)
					.build(),
				NO_LIMIT
			);
			assertEquals(1, records.size());
			assertEquals(deletedEntity, records.get(0).getEnrichment().getPrimaryKey());
			final Query recordedEnrichment = DefaultQueryParser.getInstance()
				.parseQueryUnsafe(records.get(0).getEnrichment().getQuery());
			assertEquals(ENTITY_TYPE, recordedEnrichment.getCollection().getEntityType());
			assertEquals(
				attributeContentAll(),
				QueryUtils.findConstraint(recordedEnrichment.getRequire(), AttributeContent.class)
			);
		}

		@Test
		@DisplayName("Should leave the bodies out when only the headers are requested")
		void shouldLeaveBodiesOutWhenOnlyHeadersAreRequested() {
			final List<GrpcTrafficRecord> headers = list(
				criteriaOfRecordedSession().toBuilder()
					.setContent(GrpcTrafficRecordingContent.TRAFFIC_RECORDING_HEADER)
					.build(),
				NO_LIMIT
			);

			assertEquals(
				list(criteriaOfRecordedSession(), NO_LIMIT)
					.stream()
					.map(trafficRecord -> trafficRecord.toBuilder().clearBody().build())
					.toList(),
				headers
			);
		}

		@Test
		@DisplayName("Should return the reason why a source query was refused")
		void shouldReturnErrorWhenSourceQueryWasRefused() {
			final GrpcUuid sessionId = recordSession(
				sessionStub -> assertThrows(
					StatusRuntimeException.class,
					() -> sessionStub.queryOne(GrpcQueryRequest.newBuilder().setQuery("query(nonsense(").build())
				)
			);

			final List<GrpcTrafficRecord> records = list(
				bodiesOf(sessionId)
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_SOURCE_QUERY)
					.build(),
				NO_LIMIT
			);
			assertEquals(1, records.size());
			assertEquals("query(nonsense(", records.get(0).getSourceQuery().getSourceQuery());
			assertFalse(records.get(0).getFinishedWithError().getValue().isBlank());
		}

		@Test
		@DisplayName("Should return the reason why a query failed during its execution")
		void shouldReturnErrorWhenQueryFailedDuringExecution() {
			final GrpcUuid sessionId = recordSession(
				sessionStub -> assertThrows(
					StatusRuntimeException.class,
					() -> sessionStub.queryOne(
						GrpcQueryRequest.newBuilder()
							.setQuery("query(collection(?), filterBy(attributeEquals(?, ?)))")
							.addPositionalQueryParams(convertQueryParam(ENTITY_TYPE))
							.addPositionalQueryParams(convertQueryParam("unknownAttribute"))
							.addPositionalQueryParams(convertQueryParam("whatever"))
							.build()
					)
				)
			);

			final List<GrpcTrafficRecord> records = list(
				bodiesOf(sessionId)
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_SOURCE_QUERY_STATISTICS)
					.build(),
				NO_LIMIT
			);
			assertEquals(1, records.size());
			assertFalse(records.get(0).getFinishedWithError().getValue().isBlank());
		}

	}

	/**
	 * How a client moves through the history in both directions.
	 */
	@Nested
	@DisplayName("Traversal of the history")
	class Traversal {

		/**
		 * Starts both reads at the recorded fetch timestamp inside its session.
		 */
		@Test
		@DisplayName("should include a record at the time bound when its session started earlier")
		void shouldIncludeRecordAtTimeBoundWhenSessionStartedEarlier() {
			final List<GrpcTrafficRecord> session = list(criteriaOfRecordedSession(), NO_LIMIT);
			final GrpcTrafficRecord fetch = session.stream()
				.filter(record -> record.getType() == GrpcTrafficRecordingType.TRAFFIC_RECORDING_FETCH)
				.findFirst().orElseThrow();
			final OffsetDateTime fetchTime = EvitaDataTypesConverter.toOffsetDateTime(fetch.getCreated());
			assertTrue(fetchTime.isAfter(EvitaDataTypesConverter.toOffsetDateTime(session.getFirst().getCreated())));
			final GrpcTrafficRecordingCaptureCriteria request = criteriaOfRecordedSession().toBuilder()
				.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_FETCH)
				.setSince(fetch.getCreated()).build();

			assertEquals(List.of(fetch), list(request, NO_LIMIT));
			assertEquals(List.of(fetch), listReversed(request, NO_LIMIT));
			assertEquals(List.of(), list(request.toBuilder()
				.setSince(EvitaDataTypesConverter.toGrpcOffsetDateTime(fetchTime.plusNanos(1))).build(), NO_LIMIT));
		}

		@Test
		@DisplayName("Should list the newest records first when reversed")
		void shouldMirrorForwardOrderWhenReversed() {
			assertEquals(
				list(criteriaOfRecordedSession(), NO_LIMIT).reversed(),
				listReversed(criteriaOfRecordedSession(), NO_LIMIT)
			);
		}

		@Test
		@DisplayName("Should stream the same records the list returns")
		void shouldStreamSameRecordsAsList() {
			final List<GrpcTrafficRecord> streamed = new ArrayList<>(8);
			readAs(
				recordingStub -> {
					final Iterator<GetTrafficHistoryResponse> responses =
						recordingStub.getTrafficRecordingHistory(
							GetTrafficHistoryRequest.newBuilder().setCriteria(criteriaOfRecordedSession()).build()
						);
					responses.forEachRemaining(response -> streamed.addAll(response.getTrafficRecordList()));
				}
			);

			assertEquals(
				list(criteriaOfRecordedSession(), NO_LIMIT),
				streamed
			);
		}

		@Test
		@DisplayName("Should continue right after the last record the client received")
		void shouldContinueAfterLastReceivedRecordWhenReadInPages() {
			final List<GrpcTrafficRecord> expected = list(criteriaOfRecordedSession(), NO_LIMIT);
			final List<GrpcTrafficRecord> collected = new ArrayList<>(expected.size());
			List<GrpcTrafficRecord> page = list(criteriaOfRecordedSession(), 3);
			// the second condition ends the loop when the server keeps returning the same page
			while (!page.isEmpty() && collected.size() <= expected.size()) {
				assertTrue(page.size() <= 3);
				collected.addAll(page);
				page = list(continueFrom(page.getLast(), 1), 3);
			}

			assertEquals(expected, collected);
		}

		@Test
		@DisplayName("Should continue towards the older records when reversed")
		void shouldContinueTowardsOlderRecordsWhenReadInReversedPages() {
			final List<GrpcTrafficRecord> expected = listReversed(criteriaOfRecordedSession(), NO_LIMIT);
			final List<GrpcTrafficRecord> collected = new ArrayList<>(expected.size());
			List<GrpcTrafficRecord> page = listReversed(criteriaOfRecordedSession(), 3);
			// the second condition ends the loop when the server keeps returning the same page
			while (!page.isEmpty() && collected.size() <= expected.size()) {
				assertTrue(page.size() <= 3);
				collected.addAll(page);
				page = listReversed(continueFrom(page.getLast(), -1), 3);
			}

			assertEquals(expected, collected);
		}

		/**
		 * Builds the criteria of the following page.
		 *
		 * @param lastReceived last record of the previous page
		 * @param step         distance to the next record in the direction of the traversal
		 * @return criteria starting at the next record
		 */
		@Nonnull
		private GrpcTrafficRecordingCaptureCriteria continueFrom(@Nonnull GrpcTrafficRecord lastReceived, int step) {
			return criteriaOfRecordedSession().toBuilder()
				.setSinceSessionSequenceId(Int64Value.of(lastReceived.getSessionSequenceOrder()))
				.setSinceRecordSessionOffset(Int32Value.of(lastReceived.getRecordSessionOffset() + step))
				.build();
		}

	}

	/**
	 * How a client narrows the history to the records it looks for.
	 */
	@Nested
	@DisplayName("Filtering of the history")
	class Filtering {

		@Test
		@DisplayName("Should return only records of the requested types")
		void shouldReturnOnlyRequestedTypesWhenTypesAreGiven() {
			final List<GrpcTrafficRecordingType> types = list(
				criteriaOfRecordedSession().toBuilder()
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_FETCH)
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_QUERY)
					.build(),
				NO_LIMIT
			).stream().map(GrpcTrafficRecord::getType).toList();

			assertEquals(
				List.of(
					GrpcTrafficRecordingType.TRAFFIC_RECORDING_QUERY,
					GrpcTrafficRecordingType.TRAFFIC_RECORDING_FETCH
				),
				types
			);
		}

		@Test
		@DisplayName("Should find the query by every label exactly as the server returned it")
		void shouldFindQueryByLabelWhenLabelIsSentBackAsReceived() {
			final GrpcTrafficRecord queryRecord = list(criteriaOfRecordedSession(), NO_LIMIT).get(4);
			final List<GrpcQueryLabel> labels = queryRecord.getQuery().getLabelsList();
			assertTrue(labels.size() > 2, "The text and the numeric label and the system labels: " + labels);

			for (final GrpcQueryLabel label : labels) {
				assertEquals(List.of(queryRecord), listQueriesLabeled(label), "Not found by " + label);
			}
		}

		@Test
		@DisplayName("Should find the query by the label value the client originally used")
		void shouldFindQueryByLabelWhenPlainValueIsSent() {
			assertEquals(1, listQueriesLabeled(label(LABEL_TENANT, LABEL_TENANT_VALUE)).size());
			assertEquals(1, listQueriesLabeled(label(LABEL_PAGE, String.valueOf(LABEL_PAGE_VALUE))).size());
		}

		@Test
		@DisplayName("Should find nothing when a label differs in its name or its value")
		void shouldFindNothingWhenLabelDiffersInNameOrValue() {
			assertEquals(List.of(), listQueriesLabeled(label(LABEL_TENANT, "other")));
			assertEquals(List.of(), listQueriesLabeled(label(LABEL_PAGE, LABEL_TENANT_VALUE)));
			// all labels have to be present, not just one of them
			assertEquals(
				List.of(),
				listQueriesLabeled(label(LABEL_TENANT, LABEL_TENANT_VALUE), label(LABEL_PAGE, "43"))
			);
		}

		/** Equal fetch sizes remain independently searchable by session. */
		@Test
		@DisplayName("The minimal fetched size must return all sessions that fetched the same amount of data")
		void shouldReturnBothSessionsWhenFetchedSizesAreEqual() {
			final GrpcUuid firstSession = recordQueries(1);
			final GrpcUuid secondSession = recordQueries(1);
			final GrpcTrafficRecordingCaptureCriteria criteria = GrpcTrafficRecordingCaptureCriteria.newBuilder()
				.addSessionId(firstSession)
				.addSessionId(secondSession)
				.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_SESSION_FINISH)
				.build();
			final List<GrpcTrafficRecord> sessions = list(criteria, NO_LIMIT);
			final int fetchedSize = sessions.get(0).getIoFetchedSizeBytes();
			assertTrue(fetchedSize > 0);
			assertEquals(List.of(fetchedSize, fetchedSize),
				sessions.stream().map(GrpcTrafficRecord::getIoFetchedSizeBytes).toList());

			assertEquals(
				sessions,
				list(criteria.toBuilder().setFetchingMoreBytesThan(Int32Value.of(fetchedSize)).build(), NO_LIMIT)
			);
		}

		@Test
		@DisplayName("Should select the same records in both directions when a minimal fetched size is given")
		void shouldSelectSameRecordsInBothDirectionsWhenMinimalFetchedSizeIsGiven() {
			final GrpcTrafficRecordingCaptureCriteria sessions = GrpcTrafficRecordingCaptureCriteria.newBuilder()
				.addSessionId(recordQueries(1))
				.addSessionId(recordQueries(2))
				.addSessionId(recordQueries(3))
				.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_SESSION_FINISH)
				.build();
			final List<GrpcTrafficRecord> all = list(sessions, NO_LIMIT);
			assertEquals(3, all.size());

			// the first session stays just below the limit, the others are above it
			final int limit = all.get(0).getIoFetchedSizeBytes() + 1;
			final GrpcTrafficRecordingCaptureCriteria criteria = sessions.toBuilder()
				.setFetchingMoreBytesThan(Int32Value.of(limit))
				.build();
			assertEquals(all.subList(1, 3), list(criteria, NO_LIMIT));
			assertEquals(all.subList(1, 3).reversed(), listReversed(criteria, NO_LIMIT));
		}

		@Test
		@DisplayName("Should select the same records in both directions when a minimal duration is given")
		void shouldSelectSameRecordsInBothDirectionsWhenMinimalDurationIsGiven() {
			final GrpcTrafficRecordingCaptureCriteria everything =
				GrpcTrafficRecordingCaptureCriteria.getDefaultInstance();
			final List<GrpcTrafficRecord> all = list(everything, NO_LIMIT);
			// taken from the recorded values, so the result does not depend on the speed of the machine
			final int limit = all.stream()
				.mapToInt(GrpcTrafficRecord::getDurationInMilliseconds)
				.max()
				.orElseThrow() - 1;
			final GrpcTrafficRecordingCaptureCriteria criteria = everything.toBuilder()
				.setLongerThanMilliseconds(Int32Value.of(limit))
				.build();

			final List<GrpcTrafficRecord> longest = list(criteria, NO_LIMIT);
			assertFalse(longest.isEmpty());
			assertTrue(longest.size() < all.size(), "There has to be something shorter than " + limit + " ms.");
			assertEquals(longest.reversed(), listReversed(criteria, NO_LIMIT));
		}

		/**
		 * Records a session that queries the {@link #EXISTING_ENTITY} repeatedly. Each query reads the entity from the
		 * storage again, so the fetched size of the session grows with their count.
		 *
		 * @param count number of the queries
		 * @return id of the recorded session
		 */
		@Nonnull
		private GrpcUuid recordQueries(int count) {
			return recordSession(
				sessionStub -> {
					for (int i = 0; i < count; i++) {
						queryExistingEntity(sessionStub, "label(?, ?)", "repeated", "yes");
					}
				}
			);
		}

		/**
		 * Lists the queries of the recorded session carrying all the labels.
		 *
		 * @param labels labels the query has to carry
		 * @return matching query records
		 */
		@Nonnull
		private List<GrpcTrafficRecord> listQueriesLabeled(@Nonnull GrpcQueryLabel... labels) {
			return list(
				criteriaOfRecordedSession().toBuilder()
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_QUERY)
					.addAllLabels(List.of(labels))
					.build(),
				NO_LIMIT
			);
		}

		/**
		 * Creates a label criterion.
		 *
		 * @param name  name of the label
		 * @param value value of the label as the client writes it
		 * @return label to be sent to the server
		 */
		@Nonnull
		private GrpcQueryLabel label(@Nonnull String name, @Nonnull String value) {
			return GrpcQueryLabel.newBuilder().setName(name).setValue(value).build();
		}

	}

	/**
	 * What a client can offer to its user when a label filter is being composed.
	 */
	@Nested
	@DisplayName("Overview of the recorded labels")
	class Labels {

		/**
		 * A parse refusal produces a source query without an executed query carrying its labels.
		 */
		@Test
		@DisplayName("should find a refused source query by its protocol in both directions")
		void shouldFindRefusedSourceQueryWhenFilteredByProtocol() {
			final GrpcUuid sessionId = recordSession(stub -> assertThrows(
				StatusRuntimeException.class,
				() -> stub.queryOne(GrpcQueryRequest.newBuilder().setQuery("query(invalid(").build())
			));
			final GrpcTrafficRecordingCaptureCriteria request = bodiesOf(sessionId)
				.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_SOURCE_QUERY).build();
			final GrpcTrafficRecord sourceQuery = list(request, NO_LIMIT).getFirst();
			final GrpcQueryLabel protocol = sourceQuery.getSourceQuery().getLabelsList().stream()
				.filter(label -> Label.LABEL_SOURCE_TYPE.equals(label.getName()))
				.findFirst().orElseThrow();
			final GrpcTrafficRecordingCaptureCriteria byProtocol = request.toBuilder().addLabels(protocol).build();
			assertEquals(List.of(sourceQuery), list(byProtocol, NO_LIMIT));
			assertEquals(List.of(sourceQuery), listReversed(byProtocol, NO_LIMIT));
			assertTrue(listLabelValues(Label.LABEL_SOURCE_TYPE, NO_LIMIT).contains(protocol.getValue()));
		}

		@Test
		@DisplayName("Should offer the most frequent names and values first")
		void shouldOfferMostFrequentNamesAndValuesFirst() {
			// the rare name and the rare value sort first alphabetically, so only the frequency puts them last
			recordQueryLabeled("zone", "south");
			recordQueryLabeled("zone", "south");
			recordQueryLabeled("zone", "north");
			recordQueryLabeled("zebra", "south");

			assertEquals(List.of("zone", "zebra"), listLabelNames("z", NO_LIMIT));
			assertEquals(List.of("zone"), listLabelNames("z", 1));

			final List<String> values = listLabelValues("zone", NO_LIMIT);
			assertEquals(2, values.size());
			assertEquals(values.subList(0, 1), listLabelValues("zone", 1));

			// an offered value is usable as a criterion without any conversion
			assertEquals(2, countQueriesLabeled("zone", values.get(0)));
			assertEquals(1, countQueriesLabeled("zone", values.get(1)));
		}

		/**
		 * Records a session with a single query carrying a single label.
		 *
		 * @param name  name of the label
		 * @param value value of the label
		 */
		private void recordQueryLabeled(@Nonnull String name, @Nonnull String value) {
			recordSession(sessionStub -> queryExistingEntity(sessionStub, "label(?, ?)", name, value));
		}

		/**
		 * Counts the recorded queries carrying the label.
		 *
		 * @param name  name of the label
		 * @param value value of the label as returned by the server
		 * @return number of matching queries in the entire history
		 */
		private int countQueriesLabeled(@Nonnull String name, @Nonnull String value) {
			return list(
				GrpcTrafficRecordingCaptureCriteria.newBuilder()
					.addType(GrpcTrafficRecordingType.TRAFFIC_RECORDING_QUERY)
					.addLabels(GrpcQueryLabel.newBuilder().setName(name).setValue(value))
					.build(),
				NO_LIMIT
			).size();
		}

		/**
		 * Asks the server for the recorded label names.
		 *
		 * @param prefix beginning of the names
		 * @param limit  maximal number of the names
		 * @return label names in the order the server returned them
		 */
		@Nonnull
		private List<String> listLabelNames(@Nonnull String prefix, int limit) {
			final List<String> names = new ArrayList<>(4);
			readAs(
				recordingStub -> names.addAll(
					recordingStub.getTrafficRecordingLabelsNamesOrderedByCardinality(
						GetTrafficRecordingLabelNamesRequest.newBuilder()
							.setNameStartsWith(StringValue.of(prefix))
							.setLimit(limit)
							.build()
					).getLabelNameList()
				)
			);
			return names;
		}

		/**
		 * Asks the server for the recorded values of a label.
		 *
		 * @param name  name of the label
		 * @param limit maximal number of the values
		 * @return label values in the order the server returned them
		 */
		@Nonnull
		private List<String> listLabelValues(@Nonnull String name, int limit) {
			final List<String> values = new ArrayList<>(4);
			readAs(
				recordingStub -> values.addAll(
					recordingStub.getTrafficRecordingLabelValuesOrderedByCardinality(
						GetTrafficRecordingValuesNamesRequest.newBuilder()
							.setLabelName(name)
							.setLimit(limit)
							.build()
					).getLabelValueList()
				)
			);
			return values;
		}

	}

	/**
	 * Waits until the server built the index the history is read through. The first read only orders the index and is
	 * refused, a client is expected to repeat it.
	 */
	private void awaitRecordingIndex() {
		await()
			.atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
			.ignoreExceptionsInstanceOf(IndexNotReady.class)
			.until(() -> !isInHistory(TrafficRecordingCaptureRequest.builder().build()));
	}

	/**
	 * Runs the traffic in a session of its own and waits until the history contains the session. The recorder learns
	 * about the end of a session a moment after the client does.
	 *
	 * @param traffic calls the client makes within the session
	 * @return id of the recorded session
	 */
	@Nonnull
	private GrpcUuid recordSession(@Nonnull Consumer<EvitaSessionServiceBlockingStub> traffic) {
		final GrpcEvitaSessionResponse session = this.clientBuilder
			.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class)
			.createReadWriteSession(GrpcEvitaSessionRequest.newBuilder().setCatalogName(TEST_CATALOG).build());
		runInSession(session, traffic);

		final UUID sessionId = UUIDUtil.uuid(session.getSessionId());
		await()
			.atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
			.until(
				() -> {
					moveClosedSessionsToHistory();
					return isInHistory(TrafficRecordingCaptureRequest.builder().sessionId(sessionId).build());
				}
			);
		return EvitaDataTypesConverter.toGrpcUuid(sessionId);
	}

	/**
	 * Moves the sessions the recorder keeps in memory to the history. The server does it on its own once in a while,
	 * an export does it before it starts. The exported contents are of no interest here.
	 *
	 * @throws IOException when the export fails
	 */
	private void moveClosedSessionsToHistory() throws IOException {
		final Catalog catalog = (Catalog) this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
		catalog.getTrafficRecordingEngine().exportTrafficRecording(
			(sequenceOrder, exportedSession) -> {
			},
			(processedSessions, totalSessions) -> {
			}
		);
	}

	/**
	 * Checks the history directly in the engine, i.e. without the gRPC API the tests verify.
	 *
	 * @param request criteria of the searched records
	 * @return true when the history contains at least one matching record
	 */
	private boolean isInHistory(@Nonnull TrafficRecordingCaptureRequest request) {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				try (
					final Stream<TrafficRecording> recordings = ((EvitaInternalSessionContract) session)
						.getRecordings(request)
				) {
					return recordings.findFirst().isPresent();
				}
			}
		);
	}

	/**
	 * Reads the recorded traffic in a read-only session of its own.
	 *
	 * @param reader calls the client makes on the traffic recording service
	 */
	private void readAs(
		@Nonnull Consumer<GrpcEvitaTrafficRecordingServiceGrpc.GrpcEvitaTrafficRecordingServiceBlockingStub> reader
	) {
		runInSession(
			this.clientBuilder
				.build(EvitaServiceGrpc.EvitaServiceBlockingStub.class)
				.createReadOnlySession(GrpcEvitaSessionRequest.newBuilder().setCatalogName(TEST_CATALOG).build()),
			sessionStub -> reader.accept(
				this.clientBuilder.build(
					GrpcEvitaTrafficRecordingServiceGrpc.GrpcEvitaTrafficRecordingServiceBlockingStub.class
				)
			)
		);
	}

	/**
	 * Binds the client to the session, makes the calls and closes the session.
	 *
	 * @param session session opened by the server
	 * @param calls   calls to be made within the session
	 */
	private void runInSession(
		@Nonnull GrpcEvitaSessionResponse session,
		@Nonnull Consumer<EvitaSessionServiceBlockingStub> calls
	) {
		final EvitaSessionServiceBlockingStub sessionStub = this.clientBuilder
			.build(EvitaSessionServiceGrpc.EvitaSessionServiceBlockingStub.class);
		SessionIdHolder.setSessionId(session.getSessionId());
		try {
			calls.accept(sessionStub);
		} finally {
			sessionStub.close(GrpcCloseRequest.newBuilder().setCatalogName(TEST_CATALOG).build());
			SessionIdHolder.reset();
		}
	}

	/**
	 * Creates criteria selecting all records of the shared session including their bodies.
	 *
	 * @return criteria of the shared session
	 */
	@Nonnull
	private GrpcTrafficRecordingCaptureCriteria criteriaOfRecordedSession() {
		return bodiesOf(this.recordedSession).build();
	}

	/**
	 * Creates criteria selecting all records of the session including their bodies.
	 *
	 * @param sessionId session to select
	 * @return builder of the criteria that can be narrowed further
	 */
	@Nonnull
	private static GrpcTrafficRecordingCaptureCriteria.Builder bodiesOf(@Nonnull GrpcUuid sessionId) {
		return GrpcTrafficRecordingCaptureCriteria.newBuilder()
			.setContent(GrpcTrafficRecordingContent.TRAFFIC_RECORDING_BODY)
			.addSessionId(sessionId);
	}

	/**
	 * Lists the history from the oldest record.
	 *
	 * @param criteria criteria the records have to match
	 * @param limit    maximal number of the records
	 * @return records in the order the server returned them
	 */
	@Nonnull
	private List<GrpcTrafficRecord> list(@Nonnull GrpcTrafficRecordingCaptureCriteria criteria, int limit) {
		final List<GrpcTrafficRecord> records = new ArrayList<>(8);
		readAs(
			recordingStub -> records.addAll(
				recordingStub.getTrafficRecordingHistoryList(
					GetTrafficHistoryListRequest.newBuilder().setCriteria(criteria).setLimit(limit).build()
				).getTrafficRecordList()
			)
		);
		return records;
	}

	/**
	 * Lists the history from the newest record.
	 *
	 * @param criteria criteria the records have to match
	 * @param limit    maximal number of the records
	 * @return records in the order the server returned them
	 */
	@Nonnull
	private List<GrpcTrafficRecord> listReversed(@Nonnull GrpcTrafficRecordingCaptureCriteria criteria, int limit) {
		final List<GrpcTrafficRecord> records = new ArrayList<>(8);
		readAs(
			recordingStub -> records.addAll(
				recordingStub.getTrafficRecordingHistoryListReversed(
					GetTrafficHistoryListRequest.newBuilder().setCriteria(criteria).setLimit(limit).build()
				).getTrafficRecordList()
			)
		);
		return records;
	}

	/**
	 * Creates an entity.
	 *
	 * @param sessionStub client bound to the session
	 * @param primaryKey  primary key of the entity
	 */
	private static void createEntity(@Nonnull EvitaSessionServiceBlockingStub sessionStub, int primaryKey) {
		sessionStub.upsertEntity(
			GrpcUpsertEntityRequest.newBuilder()
				.setEntityMutation(
					GrpcEntityMutation.newBuilder().setEntityUpsertMutation(
						GrpcEntityUpsertMutation.newBuilder()
							.setEntityType(ENTITY_TYPE)
							.setEntityPrimaryKey(Int32Value.of(primaryKey))
							.addMutations(
								GrpcLocalMutation.newBuilder().setUpsertAttributeMutation(
									GrpcUpsertAttributeMutation.newBuilder()
										.setAttributeName(ATTRIBUTE_CODE)
										.setAttributeValue(EvitaDataTypesConverter.toGrpcEvitaValue("created"))
								)
							)
					)
				)
				.build()
		);
	}

	/**
	 * Assigns the {@link #SCHEMA_DESCRIPTION} to the entity schema.
	 *
	 * @param sessionStub client bound to the session
	 */
	private static void describeEntitySchema(@Nonnull EvitaSessionServiceBlockingStub sessionStub) {
		sessionStub.updateEntitySchema(
			GrpcUpdateEntitySchemaRequest.newBuilder()
				.setSchemaMutation(
					GrpcModifyEntitySchemaMutation.newBuilder()
						.setEntityType(ENTITY_TYPE)
						.addEntitySchemaMutations(
							GrpcEntitySchemaMutation.newBuilder().setModifyEntitySchemaDescriptionMutation(
								GrpcModifyEntitySchemaDescriptionMutation.newBuilder()
									.setDescription(StringValue.of(SCHEMA_DESCRIPTION))
							)
						)
				)
				.build()
		);
	}

	/**
	 * Queries the {@link #EXISTING_ENTITY} with labels attached to the query.
	 *
	 * @param sessionStub client bound to the session
	 * @param labels      label constraints with placeholders instead of names and values
	 * @param labelParams names and values of the labels in the order of the placeholders
	 */
	private static void queryExistingEntity(
		@Nonnull EvitaSessionServiceBlockingStub sessionStub,
		@Nonnull String labels,
		@Nonnull Serializable... labelParams
	) {
		final List<GrpcQueryParam> params = new ArrayList<>(labelParams.length + 2);
		params.add(convertQueryParam(ENTITY_TYPE));
		for (final Serializable labelParam : labelParams) {
			params.add(convertQueryParam(labelParam));
		}
		params.add(convertQueryParam(EXISTING_ENTITY));
		sessionStub.queryOne(
			GrpcQueryRequest.newBuilder()
				.setQuery(
					"query(head(collection(?), " + labels + "), filterBy(entityPrimaryKeyInSet(?)), " +
						"require(entityFetch(attributeContentAll())))"
				)
				.addAllPositionalQueryParams(params)
				.build()
		);
	}

	/**
	 * Fetches the {@link #EXISTING_ENTITY} by its primary key.
	 *
	 * @param sessionStub client bound to the session
	 */
	private static void fetchExistingEntity(@Nonnull EvitaSessionServiceBlockingStub sessionStub) {
		sessionStub.getEntity(
			GrpcEntityRequest.newBuilder()
				.setEntityType(ENTITY_TYPE)
				.setPrimaryKey(EXISTING_ENTITY)
				.setRequire("attributeContentAll()")
				.build()
		);
	}

}
