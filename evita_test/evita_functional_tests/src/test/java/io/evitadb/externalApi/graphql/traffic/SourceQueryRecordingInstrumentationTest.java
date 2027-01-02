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

package io.evitadb.externalApi.graphql.traffic;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import graphql.GraphQL;
import graphql.Scalars;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.exception.IndexNotReady;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.requestResponse.trafficRecording.QueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SessionCloseContainer;
import io.evitadb.api.requestResponse.trafficRecording.SessionStartContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryStatisticsContainer;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingContent;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.core.traffic.TrafficRecordingEngine;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.utils.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies what the traffic recording keeps about a GraphQL request: the request itself, the evitaDB queries it was
 * translated to and the summary that closes it.
 *
 * The HTTP cases use a dedicated server with source query tracking enabled. The embedded cases exercise refusals
 * with a warming-up catalog.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Traffic recording of GraphQL source queries")
@Tag(GRAPHQL)
@Tag(EXTERNAL_API)
@Tag(TRAFFIC_ENGINE)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SourceQueryRecordingInstrumentationTest implements EvitaTestSupport {
	/**
	 * Owner of the allocated ports and label of the test directories.
	 */
	private static final String DATA_SET_NAME = "graphQLSourceQueryRecordingTest";
	/**
	 * The only entity collection of the test catalog.
	 */
	private static final String ENTITY_TYPE = "Product";
	/**
	 * The only attribute of the entity collection.
	 */
	private static final String ATTRIBUTE_CODE = "code";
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
	 * Server exposing the GraphQL API of {@link #evita}.
	 */
	private EvitaServer evitaServer;
	/**
	 * Client of the GraphQL API.
	 */
	private GraphQLTester tester;

	/**
	 * Starts the engine with three entities and opens the GraphQL API over it.
	 */
	private void setUpServer() {
		if (this.evitaServer != null) {
			return;
		}
		this.paths = createTestPaths(DATA_SET_NAME);
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(
					ServerOptions.builder()
						.trafficRecording(
							TrafficRecordingOptions.builder()
								.enabled(true)
								.sourceQueryTracking(true)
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
					.withAttribute(ATTRIBUTE_CODE, String.class, thatIs -> thatIs.filterable())
					.updateVia(session);
				for (int i = 1; i <= 3; i++) {
					session.createNewEntity(ENTITY_TYPE, i)
						.setAttribute(ATTRIBUTE_CODE, "code-" + i)
						.upsertVia(session);
				}
				session.goLiveAndClose();
			}
		);
		final ApiOptions apiOptions = EvitaParameterResolver.createApiOptions(
			DATA_SET_NAME, this.evita, getPortManager(), GraphQLProvider.CODE, SystemProvider.CODE
		);
		this.evitaServer = new EvitaServer(this.evita, apiOptions);
		this.evitaServer.run();
		this.tester = new GraphQLTester(
			"https://" + apiOptions.getEndpointConfiguration(GraphQLProvider.CODE)
				.getHost()[0].hostAddressWithPort() + "/gql"
		);

		// the first read only orders the index the history is read through, a client is expected to repeat it
		await()
			.atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
			.ignoreExceptionsInstanceOf(IndexNotReady.class)
			.until(() -> readHistory(TrafficRecordingCaptureRequest.builder().build()).isEmpty());
	}

	/**
	 * Stops the server and the engine, then releases the ports and the directories.
	 *
	 * @throws Exception when the server does not stop in time
	 */
	@AfterAll
	void tearDown() throws Exception {
		if (this.tester != null) {
			this.tester.close();
		}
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

	@Test
	@DisplayName("Should record the request, all queries it was translated to and their summary")
	void shouldRecordRequestWithItsQueriesAndSummaryWhenRequestSucceeds() throws Exception {
		setUpServer();
		final String document = """
			query FindByCode($code: String!) {
				one: queryProduct(filterBy: { attributeCodeEquals: $code }) {
					recordPage { data { primaryKey } totalRecordCount }
				}
				all: queryProduct {
					recordPage(size: 2) { data { primaryKey } totalRecordCount }
				}
			}
			""";
		this.tester.test(TEST_CATALOG)
			.document(document)
			.variable("code", "code-3")
			.executeAndThen()
			.statusCode(200)
			.body("errors", nullValue())
			.body("data.one.recordPage.data", hasSize(1))
			.body("data.all.recordPage.data", hasSize(2));

		final List<TrafficRecording> session = awaitSessionOf("FindByCode");
		assertEquals(
			List.of(
				TrafficRecordingType.SESSION_START, TrafficRecordingType.SOURCE_QUERY,
				TrafficRecordingType.QUERY, TrafficRecordingType.QUERY,
				TrafficRecordingType.SOURCE_QUERY_STATISTICS, TrafficRecordingType.SESSION_CLOSE
			),
			session.stream().map(TrafficRecording::type).toList()
		);

		// the recorded request is complete, i.e. it can be sent again
		final SourceQueryContainer sourceQuery = (SourceQueryContainer) session.get(1);
		final JsonNode request = new ObjectMapper().readTree(sourceQuery.sourceQuery());
		assertEquals(document, request.path("query").asText());
		assertEquals("code-3", request.path("variables").path("code").asText());
		assertNull(sourceQuery.finishedWithError());

		for (final TrafficRecording query : session.subList(2, 4)) {
			assertEquals(
				Optional.of(sourceQuery.sourceQueryId()),
				Arrays.stream(((QueryContainer) query).labels())
					.filter(label -> Label.LABEL_SOURCE_QUERY.equals(label.name()))
					.map(io.evitadb.api.requestResponse.trafficRecording.Label::value)
					.findFirst()
			);
		}

		final SourceQueryStatisticsContainer summary = (SourceQueryStatisticsContainer) session.get(4);
		assertEquals(sourceQuery.sourceQueryId(), summary.sourceQueryId());
		assertEquals(1 + 2, summary.returnedRecordCount());
		assertEquals(1 + 3, summary.totalRecordCount());
		assertNull(summary.finishedWithError());
	}

	@Test
	@DisplayName("Should record the error the client received when the request fails")
	void shouldRecordErrorWhenRequestFails() {
		setUpServer();
		final String error = this.tester.test(TEST_CATALOG)
			.document("query FailInEngine { queryProduct { recordPage(number: -1) { data { primaryKey } } } }")
			.executeAndThen()
			.statusCode(200)
			.body("errors", hasSize(1))
			.extract()
			.path("errors[0].message");

		final TrafficRecording summary = awaitSessionOf("FailInEngine")
			.stream()
			.filter(it -> it.type() == TrafficRecordingType.SOURCE_QUERY_STATISTICS)
			.findFirst()
			.orElseThrow();
		assertNotNull(summary.finishedWithError());
		assertTrue(summary.finishedWithError().contains(error), summary.finishedWithError());
	}

	@Nested
	@DisplayName("Refused requests")
	class RefusedRequests {

		/** A parser error is recorded even though no operation runs. */
		@Test
		@DisplayName("should record the reason when the request cannot be parsed")
		void shouldRecordReasonWhenRequestCannotBeParsed() throws IOException {
			assertRecordedRefusal("query BadSyntax {", "BadSyntax");
		}

		/** A validation error is recorded even though no operation runs. */
		@Test
		@DisplayName("should record the reason when validation fails")
		void shouldRecordReasonWhenValidationFails() throws IOException {
			assertRecordedRefusal("query BadField { unknownField }", "BadField");
		}

		/**
		 * Checks the source record of a request rejected by GraphQL.
		 *
		 * @param document the refused request
		 * @param requestName an identifier unique to the request
		 * @throws IOException if the recorded request cannot be decoded
		 */
		private void assertRecordedRefusal(@Nonnull String document, @Nonnull String requestName) throws IOException {
			setUpServer();
			SourceQueryRecordingInstrumentationTest.this.tester.test(TEST_CATALOG).document(document)
				.variable("code", "sample-code").executeAndThen().statusCode(200).body("errors", hasSize(1));
			final List<TrafficRecording> records = awaitSessionOf(requestName);
			final SourceQueryContainer source = records.stream()
				.filter(SourceQueryContainer.class::isInstance)
				.map(SourceQueryContainer.class::cast)
				.findFirst().orElseThrow();
			final JsonNode request = new ObjectMapper().readTree(source.sourceQuery());
			assertEquals("sample-code", request.path("variables").path("code").asText());
			assertNotNull(source.finishedWithError());
			assertFalse(source.finishedWithError().isBlank());
			assertTrue(records.stream().anyMatch(record -> record.type() == TrafficRecordingType.SESSION_CLOSE));
		}
	}

	/** Exercises refusals independently of the HTTP listener. */
	@Nested
	@DisplayName("Refusals before opening an engine session")
	class EmbeddedRefusals {

		/**
		 * Exercises recording while the warm-up session holds the only admission slot.
		 *
		 * @throws Exception if recording cannot be drained or exported
		 */
		@Test
		@DisplayName("should record a refusal when a warm-up session already holds the slot")
		void shouldRecordRefusalWhenWarmUpSessionIsOpen() throws Exception {
			final TestPaths paths = createTestPaths("graphQLRefusalDuringWarmUp");
			final AtomicInteger opened = new AtomicInteger();
			try (final Evita evita = new Evita(
				embeddedConfiguration(paths), true, session -> opened.incrementAndGet(), null, false
			)) {
				evita.defineCatalog(TEST_CATALOG);
				final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
				assertEquals(CatalogState.WARMING_UP, catalog.getCatalogState());
				final TrafficRecordingEngine recorder = catalog.getTrafficRecordingEngine();
				recorder.startRecording(100, null);
				try (final EvitaSessionContract warmUp = evita.createReadWriteSession(TEST_CATALOG)) {
					final int before = opened.get();
					assertFalse(graphQL(evita, new ObjectMapper()).execute("{ unknownField }").getErrors().isEmpty());
					evita.getRequestExecutor().submit(() -> {}).get(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS);

					assertTrue(warmUp.isActive());
					assertEquals(before, opened.get());
					assertEquals(
						1, recorder.exportTrafficRecording((sequence, output) -> {}, (done, total) -> {})
							.exportedSessionCount()
					);
				}
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Checks timestamps after holding the only request worker past the time of refusal.
		 *
		 * @throws Exception if recording cannot be drained or exported
		 */
		@Test
		@DisplayName("should record the refusal time when recording waits for a request worker")
		void shouldRecordRefusalTimeWhenRecordingWaitsForRequestWorker() throws Exception {
			final TestPaths paths = createTestPaths("graphQLRefusalDelayedRecording");
			try (final Evita evita = new Evita(embeddedConfiguration(paths), true, null, null, false)) {
				evita.defineCatalog(TEST_CATALOG);
				final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
				final TrafficRecordingEngine recorder = catalog.getTrafficRecordingEngine();
				recorder.startRecording(100, null);
				final CompletableFuture<Void> releaseWorker = new CompletableFuture<>();
				final OffsetDateTime beforeRequest;
				final OffsetDateTime afterResponse;
				try {
					evita.getRequestExecutor().submit(() -> releaseWorker.get(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS));
					beforeRequest = OffsetDateTime.now();
					assertFalse(graphQL(evita, new ObjectMapper()).execute("{ unknownField }").getErrors().isEmpty());
					afterResponse = OffsetDateTime.now();
					final long responseMillis = afterResponse.toInstant().toEpochMilli();
					await().atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
						.until(() -> System.currentTimeMillis() > responseMillis);
				} finally {
					releaseWorker.complete(null);
				}
				evita.getRequestExecutor().submit(() -> {}).get(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS);
				assertEquals(
					1, recorder.exportTrafficRecording((sequence, output) -> {}, (done, total) -> {})
						.exportedSessionCount()
				);
				final TrafficRecordingCaptureRequest request = TrafficRecordingCaptureRequest.builder()
					.content(TrafficRecordingContent.BODY).build();
				final List<TrafficRecording> records = await()
					.atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
					.ignoreExceptionsInstanceOf(IndexNotReady.class)
					.until(() -> {
						try (final Stream<TrafficRecording> stream = recorder.getRecordings(request)) {
							return stream.toList();
						}
					}, recordings -> !recordings.isEmpty());
				assertEquals(3, records.size());
				final SessionStartContainer start = assertInstanceOf(SessionStartContainer.class, records.get(0));
				final SourceQueryContainer source = assertInstanceOf(SourceQueryContainer.class, records.get(1));
				final SessionCloseContainer close = assertInstanceOf(SessionCloseContainer.class, records.get(2));
				assertFalse(source.created().isBefore(beforeRequest));
				assertFalse(source.created().isAfter(afterResponse));
				assertEquals(start.created(), source.created());
				assertEquals(0, close.durationInMilliseconds());
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Exercises the no-recorder path with source tracking enabled.
		 *
		 * @throws Exception if the request executor cannot be drained
		 */
		@Test
		@DisplayName("should skip serialization and session admission when no recorder is active")
		void shouldSkipRecordingWhenNoRecorderIsActive() throws Exception {
			final TestPaths paths = createTestPaths("graphQLRefusalWithoutRecorder");
			final AtomicInteger opened = new AtomicInteger();
			final AtomicInteger serialized = new AtomicInteger();
			final ObjectMapper mapper = new ObjectMapper() {
				@Override
				public String writeValueAsString(Object value) throws JsonProcessingException {
					serialized.incrementAndGet();
					return super.writeValueAsString(value);
				}
			};
			try (final Evita evita = new Evita(
				embeddedConfiguration(paths), true, session -> opened.incrementAndGet(), null, false
			)) {
				evita.defineCatalog(TEST_CATALOG);
				final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
				assertFalse(catalog.getTrafficRecordingEngine().isRecordingActive());
				final int before = opened.get();
				assertFalse(graphQL(evita, mapper).execute("query Refused {").getErrors().isEmpty());
				evita.getRequestExecutor().submit(() -> {}).get(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS);

				assertEquals(0, serialized.get());
				assertEquals(before, opened.get());
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Builds the embedded engine configuration with one request worker to allow draining preceding tasks.
		 *
		 * @param paths isolated storage and work paths
		 * @return configuration with source query recording enabled
		 */
		@Nonnull
		private EvitaConfiguration embeddedConfiguration(@Nonnull TestPaths paths) {
			return newTestEvitaConfigurationBuilder(paths)
				.server(ServerOptions.builder()
					.requestThreadPool(
						ThreadPoolOptions.requestThreadPoolBuilder().minThreadCount(1).maxThreadCount(1).build()
					)
					.trafficRecording(TrafficRecordingOptions.builder()
						.enabled(true).sourceQueryTracking(true).trafficSamplingPercentage(100).build())
					.build())
				.build();
		}

		/**
		 * Builds a schema that can reject a request before any operation runs.
		 *
		 * @param evita the catalog's engine
		 * @param mapper the request serializer
		 * @return the embedded GraphQL executor
		 */
		@Nonnull
		private GraphQL graphQL(@Nonnull Evita evita, @Nonnull ObjectMapper mapper) {
			return GraphQL.newGraphQL(GraphQLSchema.newSchema()
					.query(GraphQLObjectType.newObject().name("Query")
						.field(GraphQLFieldDefinition.newFieldDefinition().name("name").type(Scalars.GraphQLString)))
					.build())
				.instrumentation(new SourceQueryRecordingInstrumentation(mapper, evita, TEST_CATALOG))
				.build();
		}
	}

	/**
	 * Waits until the history contains the session in which the server handled the request. The recorder learns about
	 * the end of a session a moment after the client receives the response.
	 *
	 * @param requestFragment text only the searched request contains
	 * @return all records of the session from the oldest one
	 */
	@Nonnull
	private List<TrafficRecording> awaitSessionOf(@Nonnull String requestFragment) {
		return await()
			.atMost(TIMEOUT_IN_SECONDS, TimeUnit.SECONDS)
			.until(
				() -> {
					moveClosedSessionsToHistory();
					return readHistory(
						TrafficRecordingCaptureRequest.builder()
							.content(TrafficRecordingContent.BODY)
							.type(TrafficRecordingType.SOURCE_QUERY)
							.build()
					)
						.stream()
						.filter(it -> ((SourceQueryContainer) it).sourceQuery().contains(requestFragment))
						.findFirst()
						.map(
							it -> readHistory(
								TrafficRecordingCaptureRequest.builder()
									.content(TrafficRecordingContent.BODY)
									.sessionId(it.sessionId())
									.build()
							)
						)
						.orElse(List.of());
				},
				records -> !records.isEmpty()
			);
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
	 * Reads the history from the oldest record.
	 *
	 * @param request criteria the records have to match
	 * @return matching records
	 */
	@Nonnull
	private List<TrafficRecording> readHistory(@Nonnull TrafficRecordingCaptureRequest request) {
		return this.evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				try (
					final Stream<TrafficRecording> recordings = ((EvitaInternalSessionContract) session)
						.getRecordings(request)
				) {
					return recordings.toList();
				}
			}
		);
	}

}
