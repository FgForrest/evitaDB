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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.exception.IndexNotReady;
import io.evitadb.api.query.head.Label;
import io.evitadb.api.requestResponse.trafficRecording.QueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryContainer;
import io.evitadb.api.requestResponse.trafficRecording.SourceQueryStatisticsContainer;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest.TrafficRecordingType;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingContent;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.utils.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.TRAFFIC_ENGINE;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies what the traffic recording keeps about a GraphQL request: the request itself, the evitaDB queries it was
 * translated to and the summary that closes it.
 *
 * Source query tracking has to be enabled before the server starts and no shared data set does that, hence the class
 * runs its own engine and server.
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
