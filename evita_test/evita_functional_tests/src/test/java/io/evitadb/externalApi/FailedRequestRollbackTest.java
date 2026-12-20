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

package io.evitadb.externalApi;

import io.evitadb.api.CatalogState;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.core.session.SessionRegistry;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.metric.event.request.ExecutedEvent;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import io.restassured.response.ValidatableResponse;
import jdk.jfr.EventType;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

import static io.evitadb.api.query.QueryConstraints.attributeContent;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.*;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises transaction cleanup when an API cannot construct the response to a write.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("API request transaction cleanup")
@ExtendWith(EvitaParameterResolver.class)
@Tag(EXTERNAL_API)
@Tag(TRANSACTION)
class FailedRequestRollbackTest {
	/** No other test class uses this type, so a request event of this type belongs to this class. */
	private static final String ENTITY_TRADEMARK = "trademark";
	private static final String REFERENCE_OWNER = "owner";
	private static final String DATA_SET = "transactionalTrademarks";
	private static final String WARM_UP = "warmingUpTrademarks";
	private static final String REST_REQUIRE = """
		{"entityFetch": {"referenceProductsContent": {"entityFetch": {}}}}
		""";

	/**
	 * Prepares a catalog with transactions enabled for the API requests.
	 *
	 * @param evita engine hosting the test catalog
	 */
	@DataSet(value = DATA_SET, openWebApi = {GraphQLProvider.CODE, RestProvider.CODE},
		expectedCatalogState = CatalogState.ALIVE, readOnly = false, destroyAfterClass = true)
	void setUp(@Nonnull Evita evita) {
		setUpTrademarks(evita);
	}

	/**
	 * Prepares the same catalog without enabling transactions.
	 *
	 * @param evita engine hosting the test catalog
	 */
	@DataSet(value = WARM_UP, openWebApi = {GraphQLProvider.CODE, RestProvider.CODE},
		expectedCatalogState = CatalogState.WARMING_UP, readOnly = false, destroyAfterClass = true)
	void setUpWarmUp(@Nonnull Evita evita) {
		setUpTrademarks(evita);
	}

	/**
	 * Makes each trademark's reflected reference single-valued in the API schema but populated with two products.
	 *
	 * @param evita engine in which to create the fixture
	 */
	private static void setUpTrademarks(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(ENTITY_TRADEMARK).withoutGeneratedPrimaryKey()
				.withAttribute("label", String.class, AttributeSchemaEditor::nullable).updateVia(session);
			session.defineEntitySchema("product").withoutGeneratedPrimaryKey()
				.withReferenceToEntity(REFERENCE_OWNER, ENTITY_TRADEMARK, Cardinality.ZERO_OR_ONE,
					ref -> ref.indexedForFilteringAndPartitioning()).updateVia(session);
			session.defineEntitySchema(ENTITY_TRADEMARK)
				.withReflectedReferenceToEntity("products", "product", REFERENCE_OWNER)
				.updateVia(session);
			for (int id = 1; id <= 9; id++) {
				session.createNewEntity(ENTITY_TRADEMARK, id).setAttribute("label", "original").upsertVia(session);
				session.createNewEntity("product", id * 2 - 1).setReference(REFERENCE_OWNER, id).upsertVia(session);
				session.createNewEntity("product", id * 2).setReference(REFERENCE_OWNER, id).upsertVia(session);
			}
		});
	}

	/**
	 * Covers response construction and cleanup for REST catalog requests.
	 */
	@Nested
	@Tag(REST)
	@Tag(TRANSACTION)
	@DisplayName("REST catalog requests")
	class RestRequests {
		/**
		 * Verifies that a rejected commit reaches the client before a success response is sent.
		 *
		 * @param evita engine used to verify the stored schema
		 * @param tester HTTP client for the REST schema endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rejects a REST schema update when the commit fails")
		void shouldRejectSchemaUpdateWhenCommitFails(@Nonnull Evita evita, @Nonnull RestTester tester) {
			// An existing type can be serialized. Commit validation rejects declaring it as unmanaged.
			tester.test(TEST_CATALOG)
				.urlPathSuffix("/trademark/schema")
				.httpMethod(Request.METHOD_PUT)
				.requestBody("""
					{"mutations": [{
						"createReferenceSchemaMutation": {
							"name": "externalProduct",
							"referencedEntityType": "product",
							"referencedEntityTypeManaged": false,
							"referencedGroupTypeManaged": false,
							"indexedInScopes": [{"scope": "LIVE", "indexType": "FOR_FILTERING"}]
						}
					}]}
					""")
				.executeAndThen(400)
				.body("message", containsString("Transaction changes have been rolled back"));
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(
					session.getEntitySchemaOrThrowException(ENTITY_TRADEMARK).getReference("externalProduct").isEmpty()
				);
			});
		}

		/**
		 * Verifies that an upsert is rolled back when serializing its updated entity fails.
		 *
		 * @param evita engine used to read the committed label
		 * @param tester HTTP client for the REST endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back an upsert when the response cannot be serialized")
		void shouldRollBackUpsertWhenResponseFails(@Nonnull Evita evita, @Nonnull RestTester tester)
			throws InterruptedException {
			awaitRestClose("PUT", () -> updateTrademark(tester, 1, REST_REQUIRE).executeAndExpectServerErrorAndThen());
			assertEquals("original", readLabel(evita, 1));
		}

		/**
		 * Verifies that deleting with a query rolls back when serializing the deleted body fails.
		 *
		 * @param evita engine used to check the deleted entity
		 * @param tester HTTP client for the REST endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back a delete by query when the deleted body cannot be serialized")
		void shouldRollBackDeleteWhenDeletedBodyFails(@Nonnull Evita evita, @Nonnull RestTester tester)
			throws InterruptedException {
			awaitRestClose("DELETE", () -> tester.test(TEST_CATALOG)
				.urlPathSuffix("/trademark")
				.httpMethod(Request.METHOD_DELETE)
				.requestBody("""
					{"filterBy": {"entityPrimaryKeyInSet": [2]}, "require": %s}
					""".formatted(REST_REQUIRE))
				.executeAndExpectServerErrorAndThen());
			assertEquals("original", readLabel(evita, 2));
		}

		/**
		 * Verifies that deleting by primary key rolls back when serializing the deleted body fails.
		 *
		 * @param evita engine used to check the deleted entity
		 * @param tester HTTP client for the REST endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back a delete by primary key when the deleted body cannot be serialized")
		void shouldRollBackDeleteByPrimaryKeyWhenDeletedBodyFails(@Nonnull Evita evita, @Nonnull RestTester tester)
			throws InterruptedException {
			awaitRestClose("DELETE", () -> tester.test(TEST_CATALOG)
				.urlPathSuffix("/trademark/8")
				.httpMethod(Request.METHOD_DELETE)
				.requestParam("referenceContent", "products")
				.executeAndExpectServerErrorAndThen());
			assertEquals("original", readLabel(evita, 8));
		}

		/**
		 * Verifies that an upsert with a serializable response is stored.
		 *
		 * @param evita engine used to read the committed label
		 * @param tester HTTP client for the REST endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Commits a successful upsert")
		void shouldCommitUpsertWhenResponseSucceeds(@Nonnull Evita evita, @Nonnull RestTester tester) {
			updateTrademark(tester, 3, "{}").executeAndExpectOkAndThen();
			assertEquals("updated", readLabel(evita, 3));
		}

		/**
		 * Verifies that a failed write with no transaction retains the response serialization error.
		 *
		 * @param evita engine used to verify session cleanup
		 * @param tester HTTP client for the warming-up REST catalog
		 */
		@Test
		@UseDataSet(WARM_UP)
		@DisplayName("Preserves a response serialization error during warm-up")
		void shouldPreserveErrorWhenWarmingUp(@Nonnull Evita evita, @Nonnull RestTester tester)
			throws InterruptedException {
			final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
			final int sessionsBefore = registry.countActiveSessions().activeSessions();
			awaitRestClose("PUT", () -> updateTrademark(tester, 1, REST_REQUIRE).executeAndExpectServerErrorAndThen())
				.body("message", containsString("products"));
			assertEquals(sessionsBefore, registry.countActiveSessions().activeSessions());
		}

		/**
		 * Verifies that read-only cleanup preserves the serialization error and finishes the request.
		 *
		 * @param evita engine used to verify session cleanup
		 * @param tester HTTP client for the REST endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Preserves a response serialization error for a read-only session")
		void shouldPreserveErrorWhenReadFails(@Nonnull Evita evita, @Nonnull RestTester tester)
			throws InterruptedException {
			final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
			final int sessionsBefore = registry.countActiveSessions().activeSessions();
			awaitRestClose("POST", () -> readTrademarkWithProducts(tester)).body("message", containsString("products"));
			assertEquals(sessionsBefore, registry.countActiveSessions().activeSessions());
		}
	}

	/**
	 * Covers GraphQL operation-wide rollback and partial responses.
	 */
	@Nested
	@Tag(GRAPHQL)
	@Tag(TRANSACTION)
	@DisplayName("GraphQL catalog requests")
	class GraphQLRequests {
		/**
		 * Verifies that a single failed mutation response leaves the existing entity untouched.
		 *
		 * @param evita engine used to read the committed label
		 * @param tester HTTP client for the GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back a single mutation when its response has an error")
		void shouldRollBackMutationWhenResponseFails(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG)
				.document("mutation { %s }", trademarkMutation(4, "products { referencedPrimaryKey }"))
				.executeAndExpectErrorsAndThen()
				.body("errors[0].path", contains("upsertTrademark", "products"));
			assertEquals("original", readLabel(evita, 4));
		}

		/**
		 * Verifies that a response error from the second mutation rolls back both writes.
		 *
		 * @param evita engine used to check both stored labels
		 * @param tester HTTP client for the GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back both mutations when the second response has an error")
		void shouldRollBackBothMutationsWhenSecondResponseFails(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG).document(
					"mutation { first: %s second: %s }",
					trademarkMutation(5, "primaryKey"), trademarkMutation(6, "products { referencedPrimaryKey }")
				)
				.executeAndExpectErrorsAndThen()
				.body("data.first.primaryKey", equalTo(5))
				.body("errors[0].path", contains("second", "products"));
			assertAll(
				() -> assertEquals("original", readLabel(evita, 5)),
				() -> assertEquals("original", readLabel(evita, 6))
			);
		}

		/**
		 * Verifies that an error in a nullable child field triggers rollback even with partial data.
		 *
		 * @param evita engine used to read the committed label
		 * @param tester HTTP client for the GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back a mutation even when its nullable field leaves partial data")
		void shouldRollBackMutationWhenNullableFieldFails(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG).document(
					"mutation { %s }", trademarkMutation(7, "primaryKey products { referencedPrimaryKey }")
				)
				.executeAndExpectErrorsAndThen()
				.body("data.upsertTrademark.primaryKey", equalTo(7))
				.body("data.upsertTrademark.products", nullValue())
				.body("errors[0].path", contains("upsertTrademark", "products"));
			assertEquals("original", readLabel(evita, 7));
		}

		/**
		 * Verifies that the client learns about a change which no field refused, but the commit did.
		 *
		 * @param evita engine used to read the stored schema
		 * @param tester HTTP client for the GraphQL schema endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Reports the reason when the commit refuses a change of the schema")
		void shouldReportReasonWhenCommitIsRefused(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG).urlPathSuffix("/schema").document("""
					mutation {
						updateTrademarkSchema(mutations: [{
							createReferenceSchemaMutation: {
								name: "ghost"
								referencedEntityType: "ghost"
								referencedEntityTypeManaged: true
								referencedGroupTypeManaged: false
								indexedInScopes: [{ scope: LIVE, indexType: FOR_FILTERING }]
							}
						}]) { version }
					}
					""")
				.executeAndThen()
				.statusCode(400)
				.body("message", containsString("Referenced entity type `ghost` is not present"));
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntitySchemaOrThrowException(ENTITY_TRADEMARK).getReference("ghost").isEmpty());
			});
		}

		/**
		 * Verifies the cleanup after an execution that ends with an exception instead of a result. The condition of
		 * a field does so when the client overrides the default of its variable with null.
		 *
		 * @param evita engine used to read the stored schema and the open sessions
		 * @param tester HTTP client for the GraphQL schema endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rolls back a mutation whose execution ends without a result")
		void shouldRollBackMutationWhenExecutionEndsWithoutResult(
			@Nonnull Evita evita, @Nonnull GraphQLTester tester
		) {
			final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
			final int sessionsBefore = registry.countActiveSessions().activeSessions();
			describeTrademarksWithoutResult(tester);
			assertEquals(sessionsBefore, registry.countActiveSessions().activeSessions());
			assertNull(evita.queryCatalog(TEST_CATALOG, session -> {
				return session.getEntitySchemaOrThrowException(ENTITY_TRADEMARK).getDescription();
			}));
		}

		/**
		 * Verifies that a read whose execution ends with an exception does not keep its session open.
		 *
		 * @param evita engine used to verify session cleanup
		 * @param tester HTTP client for the GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Closes the session of a query whose execution ends without a result")
		void shouldCloseSessionWhenQueryEndsWithoutResult(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
			final int sessionsBefore = registry.countActiveSessions().activeSessions();
			tester.test(TEST_CATALOG).document("""
					query($show: Boolean = true) {
						getTrademark(primaryKey: 1) @include(if: $show) { primaryKey }
					}
					""")
				.variable("show", null)
				.executeAndThen()
				.statusCode(500);
			assertEquals(sessionsBefore, registry.countActiveSessions().activeSessions());
		}

		/**
		 * Verifies that a catalog in warm-up, which admits a single session, accepts the next client.
		 *
		 * @param evita engine used to open the next session
		 * @param tester HTTP client for the warming-up GraphQL catalog
		 */
		@Test
		@UseDataSet(WARM_UP)
		@DisplayName("Releases a warming-up catalog when an execution ends without a result")
		void shouldReleaseWarmUpCatalogWhenExecutionEndsWithoutResult(
			@Nonnull Evita evita, @Nonnull GraphQLTester tester
		) {
			describeTrademarksWithoutResult(tester);
			assertEquals("original", readLabel(evita, 2));
		}

		/**
		 * Verifies that a mutation response without errors commits the upsert.
		 *
		 * @param evita engine used to read the committed label
		 * @param tester HTTP client for the GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Commits a successful mutation")
		void shouldCommitMutationWhenResponseSucceeds(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			tester.test(TEST_CATALOG).document("mutation { %s }", trademarkMutation(9, "primaryKey"))
				.executeAndExpectOkAndThen()
				.body("data.upsertTrademark.primaryKey", equalTo(9));
			assertEquals("updated", readLabel(evita, 9));
		}

		/**
		 * Verifies that a failed mutation without a transaction returns the original field error.
		 *
		 * @param evita engine used to verify session cleanup
		 * @param tester HTTP client for the warming-up GraphQL catalog
		 */
		@Test
		@UseDataSet(WARM_UP)
		@DisplayName("Preserves a mutation field error during warm-up")
		void shouldPreserveErrorWhenWarmingUp(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
			final int sessionsBefore = registry.countActiveSessions().activeSessions();
			tester.test(TEST_CATALOG)
				.document("mutation { %s }", trademarkMutation(1, "products { referencedPrimaryKey }"))
				.executeAndExpectErrorsAndThen()
				.body("errors[0].path", contains("upsertTrademark", "products"));
			assertEquals(sessionsBefore, registry.countActiveSessions().activeSessions());
		}

		/**
		 * Verifies that cleanup without a transaction returns the field error for a read.
		 *
		 * @param evita engine used to verify session cleanup
		 * @param tester HTTP client for the GraphQL endpoint
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Preserves a field error for a read-only session")
		void shouldPreserveErrorWhenReadFails(@Nonnull Evita evita, @Nonnull GraphQLTester tester) {
			final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
			final int sessionsBefore = registry.countActiveSessions().activeSessions();
			tester.test(TEST_CATALOG).document("{ getTrademark(primaryKey: 1) { products { referencedPrimaryKey } } }")
				.executeAndExpectErrorsAndThen()
				.body("errors[0].path", contains("getTrademark", "products"));
			assertEquals(sessionsBefore, registry.countActiveSessions().activeSessions());
		}
	}

	/**
	 * Changes the description of the schema in a request that fails after the change, before it has a result.
	 *
	 * @param tester HTTP client for the GraphQL schema endpoint
	 */
	private static void describeTrademarksWithoutResult(@Nonnull GraphQLTester tester) {
		tester.test(TEST_CATALOG).urlPathSuffix("/schema").document("""
				mutation($show: Boolean = true) {
					updateTrademarkSchema(mutations: [{
						modifyEntitySchemaDescriptionMutation: { description: "changed" }
					}]) { version @include(if: $show) }
				}
				""")
			.variable("show", null)
			.executeAndThen()
			.statusCode(500);
	}

	/**
	 * Reads the label in a new session after request completion.
	 *
	 * @param evita engine used to open the read session
	 * @param primaryKey trademark to read
	 * @return the stored trademark label
	 */
	@Nonnull
	private static String readLabel(@Nonnull Evita evita, int primaryKey) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntity(ENTITY_TRADEMARK, primaryKey, attributeContent("label")).orElseThrow()
				.getAttribute("label", String.class);
		});
	}

	/**
	 * Builds an upsert with the given response requirements.
	 *
	 * @param tester HTTP client for the REST endpoint
	 * @param primaryKey trademark to update
	 * @param require JSON query requirement for the response
	 * @return the deferred REST request
	 */
	@Nonnull
	private static Request updateTrademark(@Nonnull RestTester tester, int primaryKey, @Nonnull String require) {
		return tester.test(TEST_CATALOG)
			.urlPathSuffix("/trademark/" + primaryKey)
			.httpMethod(Request.METHOD_PUT)
			.requestBody("""
				{
					"entityExistence": "MUST_EXIST",
					"mutations": [{
						"upsertAttributeMutation": {"name": "label", "value": "updated", "valueType": "String"}
					}],
					"require": %s
				}
				""".formatted(require));
	}

	/**
	 * Reads a trademark with the reflected products that cannot be serialized as a single reference.
	 *
	 * @param tester HTTP client for the REST endpoint
	 * @return the failed read response
	 */
	@Nonnull
	private static ValidatableResponse readTrademarkWithProducts(@Nonnull RestTester tester) {
		return tester.test(TEST_CATALOG).post("/trademark/query")
			.requestBody("""
				{"filterBy": {"entityPrimaryKeyInSet": [1]}, "require": %s}
				""".formatted(REST_REQUIRE))
			.executeAndExpectServerErrorAndThen();
	}

	/**
	 * Waits for the event emitted after the REST request has finished closing its session.
	 *
	 * @param method HTTP method used to identify the request event
	 * @param request request to send while the event stream is active
	 * @return the HTTP response after session cleanup
	 * @throws InterruptedException if the test thread is interrupted while waiting
	 */
	@Nonnull
	private static ValidatableResponse awaitRestClose(
		@Nonnull String method, @Nonnull Supplier<ValidatableResponse> request
	) throws InterruptedException {
		final CountDownLatch finished = new CountDownLatch(1);
		try (final RecordingStream events = new RecordingStream()) {
			events.enable(ExecutedEvent.class);
			events.onEvent(EventType.getEventType(ExecutedEvent.class).getName(), event -> {
				if (TEST_CATALOG.equals(event.getString("catalogName")) &&
					ENTITY_TRADEMARK.equals(event.getString("entityType")) &&
					method.equals(event.getString("httpMethod"))) {
					finished.countDown();
				}
			});
			events.startAsync();
			final ValidatableResponse response = request.get();
			assertTrue(finished.await(30, SECONDS), "The REST request must finish closing its session");
			return response;
		}
	}

	/**
	 * Builds a mutation that sets the label and resolves the requested selection.
	 *
	 * @param primaryKey trademark to update
	 * @param selection GraphQL response selection
	 * @return a mutation field and its selection set
	 */
	@Nonnull
	private static String trademarkMutation(int primaryKey, @Nonnull String selection) {
		return """
			upsertTrademark(primaryKey: %d, entityExistence: MUST_EXIST, mutations: [{
				upsertAttributeMutation: { name: "label", value: "updated", valueType: String }
			}]) { %s }
			""".formatted(primaryKey, selection);
	}
}
