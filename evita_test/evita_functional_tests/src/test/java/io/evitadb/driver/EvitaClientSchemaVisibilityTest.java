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

package io.evitadb.driver;

import io.evitadb.api.CommitProgress;
import io.evitadb.api.EvitaContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.mutation.attribute.CreateAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.ModifyCatalogSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.RemoveCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.driver.EvitaClientSessionFailureTest.Fault;
import io.evitadb.driver.EvitaClientSessionFailureTest.FaultInjector;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaSessionResponse;
import io.evitadb.externalApi.grpc.generated.GrpcUpsertEntityResponse;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall;
import io.grpc.ForwardingClientCallListener.SimpleForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.test.TestTags.DRIVER;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises schema visibility with the same scenarios and assertions on embedded and gRPC sessions.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Schema visibility across sessions")
@ExtendWith(EvitaParameterResolver.class)
@Tag(DRIVER)
@Tag(GRPC)
@Tag(SCHEMA)
class EvitaClientSchemaVisibilityTest {
	private static final String DATA_SET = "EvitaClientSchemaVisibilityDataSet";
	private static final String CATEGORY = "Category";
	private static final String BRAND = "Brand";
	private static final String DESCRIPTION = "description";
	private static final String HOME_PAGE = "homePage";

	/**
	 * Starts the APIs used by the scenarios.
	 *
	 * @param server dataset server
	 */
	@DataSet(
		value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, readOnly = false,
		destroyAfterClass = true
	)
	void setUp(@Nonnull EvitaServer server) {
		assertNotNull(server.getExternalApiServer());
	}

	/**
	 * Changes that affect the catalog schema state, with their corresponding visibility checks.
	 */
	private enum SchemaChange {
		ATTRIBUTE(
			session -> session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
				.withAttribute(DESCRIPTION, String.class, AttributeSchemaEditor::nullable)
				.updateVia(session),
			EvitaClientSchemaVisibilityTest::hasDescription
		),
		GLOBAL_ATTRIBUTE(
			session -> session.getCatalogSchema().openForWrite().withAttribute(HOME_PAGE, String.class)
				.updateVia(session),
			session -> session.getCatalogSchema().getAttribute(HOME_PAGE).isPresent()
		),
		COLLECTION(
			session -> session.defineEntitySchema(BRAND).updateVia(session),
			EvitaClientSchemaVisibilityTest::hasBrandCollection
		),
		UPSERT(
			session -> session.upsertEntity(descriptionUpsert(session)),
			EvitaClientSchemaVisibilityTest::hasDescription
		),
		UPSERT_AND_FETCH(
			session -> {
				final SealedEntity entity = session.upsertAndFetchEntity(
					descriptionUpsert(session), attributeContentAll()
				);
				assertEquals("sample", entity.<String>getAttribute(DESCRIPTION));
			},
			EvitaClientSchemaVisibilityTest::hasDescription
		),
		APPLY_MUTATION(
			session -> session.applyMutation(descriptionUpsert(session)),
			EvitaClientSchemaVisibilityTest::hasDescription
		),
		IMPLICIT_COLLECTION(
			session -> session.upsertEntity(
				new EntityUpsertMutation(BRAND, 1, EntityExistence.MUST_NOT_EXIST, List.of())
			),
			EvitaClientSchemaVisibilityTest::hasBrandCollection
		);

		private final Consumer<EvitaSessionContract> apply;
		private final Predicate<EvitaSessionContract> isVisible;

		/**
		 * Associates a write with the schema read that detects it.
		 *
		 * @param apply schema-changing write
		 * @param isVisible check of the affected schema
		 */
		SchemaChange(
			@Nonnull Consumer<EvitaSessionContract> apply, @Nonnull Predicate<EvitaSessionContract> isVisible
		) {
			this.apply = apply;
			this.isVisible = isVisible;
		}
	}

	/**
	 * Calls that find no entity, because its collection does not exist. The server decides whether they create it.
	 */
	private enum RemovalInMissingCollection {
		DELETE(session -> session.deleteEntity(BRAND, 1)),
		DELETE_AND_FETCH(session -> session.deleteEntity(BRAND, 1, attributeContentAll()).isPresent()),
		DELETE_HIERARCHY(session -> session.deleteEntityAndItsHierarchy(BRAND, 1) > 0),
		ARCHIVE(session -> session.archiveEntity(BRAND, 1)),
		RESTORE(session -> session.restoreEntity(BRAND, 1));

		private final Predicate<EvitaSessionContract> findsEntity;

		/**
		 * @param findsEntity makes the call and tells whether it has found the entity
		 */
		RemovalInMissingCollection(@Nonnull Predicate<EvitaSessionContract> findsEntity) {
			this.findsEntity = findsEntity;
		}
	}

	@Nested
	@DisplayName("Session schema views")
	class SessionSchemaViews {

		/**
		 * @param removal call in a collection that does not exist
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@EnumSource(RemovalInMissingCollection.class)
		@UseDataSet(DATA_SET)
		@DisplayName("The driver knows whether a removal has created the missing collection")
		void shouldKnowWhetherRemovalCreatedMissingCollection(
			@Nonnull RemovalInMissingCollection removal, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			for (final boolean live : new boolean[]{false, true}) {
				final String name = "removal_" + (live ? "live_" : "warm_") + removal.name();
				assertEquals(
					removeAndFindCollection(server.getEvita(), "embedded_" + name, live, removal),
					removeAndFindCollection(client, "driver_" + name, live, removal),
					name
				);
			}
		}

		/**
		 * @param change schema change to commit
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@EnumSource(SchemaChange.class)
		@UseDataSet(DATA_SET)
		@DisplayName("The writer sees its change and other sessions see it after commit")
		void shouldShowChangeToOtherSessionsAfterCommit(
			@Nonnull SchemaChange change, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "commit_" + change.name(), true,
				(evita, name) -> assertCommitVisibility(evita, name, change));
		}

		/**
		 * @param change schema change to commit
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@EnumSource(SchemaChange.class)
		@UseDataSet(DATA_SET)
		@DisplayName("An older session keeps its view when it reads first")
		void shouldKeepOpeningSchemaWhenOlderSessionReadsFirst(
			@Nonnull SchemaChange change, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "olderFirst_" + change.name(), true,
				(evita, name) -> assertReadOrder(evita, name, change, true));
		}

		/**
		 * @param change schema change to commit
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@EnumSource(SchemaChange.class)
		@UseDataSet(DATA_SET)
		@DisplayName("An older session keeps its view when it reads last")
		void shouldKeepOpeningSchemaWhenOlderSessionReadsLast(
			@Nonnull SchemaChange change, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "olderLast_" + change.name(), true,
				(evita, name) -> assertReadOrder(evita, name, change, false));
		}

		/**
		 * @param change write in a warming-up catalog
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@EnumSource(SchemaChange.class)
		@UseDataSet(DATA_SET)
		@DisplayName("The next warm-up session sees the change")
		void shouldShowChangeToNextSessionWhenWarmingUp(
			@Nonnull SchemaChange change, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "warm_" + change.name(), false, (evita, name) -> {
				assertFalse(evita.<Boolean>queryCatalog(name, change.isVisible::test));
				evita.updateCatalog(name, writer -> {
					change.apply.accept(writer);
					assertTrue(change.isVisible.test(writer));
				});
				assertTrue(evita.<Boolean>queryCatalog(name, change.isVisible::test));
			});
		}

		/**
		 * @param change write to roll back
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@EnumSource(SchemaChange.class)
		@UseDataSet(DATA_SET)
		@DisplayName("The next session sees the original schema after rollback")
		void shouldKeepOriginalSchemaWhenWriterRollsBack(
			@Nonnull SchemaChange change, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "rollback_" + change.name(), true,
				(evita, name) -> assertRollback(evita, name, change));
		}

		/**
		 * @param fetch whether the refused upsert also requests the entity body
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A refused insert can evolve the writer's schema before the duplicate key check")
		void shouldSeeEvolvedSchemaWhenUpsertIsRefused(
			boolean fetch, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "refused_" + fetch, true, (evita, name) -> {
				evita.updateCatalog(name, writer -> {
					writer.upsertEntity(emptyCategoryUpsert());
				});
				assertThrows(RollbackException.class, () -> evita.updateCatalog(name, writer -> {
					assertFalse(hasDescription(writer));
					final EntityMutation duplicate = writer.createNewEntity(CATEGORY, 2)
						.setAttribute(DESCRIPTION, "sample").toMutation().orElseThrow();
					assertThrows(EvitaInvalidUsageException.class, () -> {
						if (fetch) {
							writer.upsertAndFetchEntity(duplicate, attributeContentAll());
						} else {
							writer.upsertEntity(duplicate);
						}
					});
					assertTrue(hasDescription(writer));
					writer.setRollbackOnly();
				}));
			});
		}

		/**
		 * The writer fetches the catalog schema first and then refers to a collection that it has not defined yet,
		 * which is allowed until the commit.
		 *
		 * @param readsFirst whether the reader gets its catalog schema before the writer changes the collection
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A reader validates its own schema while a writer has an unfinished one")
		void shouldValidateOwnSchemaWhenWriterHasUnfinishedOne(
			boolean readsFirst, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "validate_" + readsFirst, true, (evita, name) -> {
				final EvitaSessionContract writer = evita.createReadWriteSession(name);
				try (final EvitaSessionContract reader = evita.createReadOnlySession(name)) {
					writer.getCatalogSchema();
					final SealedCatalogSchema early = reader.getCatalogSchema();
					writer.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
						.withReferenceToEntity("brand", BRAND, Cardinality.ZERO_OR_ONE)
						.updateVia(writer);
					assertDoesNotThrow((readsFirst ? early : reader.getCatalogSchema())::validate);
				} finally {
					writer.setRollbackOnly();
					assertThrows(RuntimeException.class, writer::close);
				}
			});
		}
	}

	@Nested
	@DisplayName("Schema caches across commits")
	class ClientCaches {

		/**
		 * @param embeddedWriter whether to make the change directly in the server's embedded database
		 * @param server server with the embedded database
		 * @param client client that has already cached the schema
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A new session sees a schema committed outside its client")
		void shouldLoadNewSchemaWhenAnotherClientCommits(
			boolean embeddedWriter, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			try (final EvitaClient otherClient = new EvitaClient(client.getConfiguration())) {
				final EvitaContract externalWriter = embeddedWriter ? server.getEvita() : otherClient;
				assertSameBehavior(server, client, "external_" + embeddedWriter, true, (reader, name) -> {
					assertFalse(reader.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
					externalWriter.updateCatalog(name, SchemaChange.ATTRIBUTE.apply);
					assertTrue(reader.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
				});
			}
		}

		/**
		 * @param server server with the embedded database
		 * @param client client of the same server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Catalog version stays fixed for each session")
		void shouldKeepOpeningVersionWhenAnotherSessionCommits(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertSameBehavior(server, client, "version", true, EvitaClientSchemaVisibilityTest::assertCatalogVersion);
		}

		/**
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Three read-only sessions share fetched schemas across a data-only commit")
		void shouldReuseFetchedSchemasWhenOnlyDataChanges(@Nonnull EvitaClient client) {
			final SchemaCallInterceptor interceptor = new SchemaCallInterceptor(false);
			try (final EvitaClient countingClient = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(interceptor)
			)) {
				final String catalog = "cacheReuse";
				createCatalog(countingClient, catalog, true);
				interceptor.entitySchemas.set(0);
				interceptor.catalogSchemas.set(0);
				for (int i = 0; i < 3; i++) {
					if (i == 1) {
						countingClient.updateCatalog(catalog, writer -> {
							assertFalse(hasDescription(writer));
							assertEquals(catalog, writer.getCatalogSchema().getName());
							writer.upsertEntity(emptyCategoryUpsert());
						});
					}
					countingClient.queryCatalog(catalog, session -> {
						assertFalse(hasDescription(session));
						assertEquals(catalog, session.getCatalogSchema().getName());
					});
				}
				assertEquals(1, interceptor.entitySchemas.get(), "GetEntitySchema calls");
				assertEquals(1, interceptor.catalogSchemas.get(), "GetCatalogSchema calls");
			}
		}
	}

	@Nested
	@DisplayName("Servers that omit schema version metadata")
	class OlderServer {

		/**
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A commit refreshes an entity schema cached without its catalog schema")
		void shouldRefreshEntitySchemaWhenOnlyEntitySchemaWasCached(@Nonnull EvitaClient client) {
			final SchemaCallInterceptor schemaCalls = new SchemaCallInterceptor(true);
			try (final EvitaClient legacy = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(schemaCalls)
			)) {
				final String catalog = "legacyEntityOnly";
				createCatalog(legacy, catalog, true);
				final int catalogFetches = schemaCalls.catalogSchemas.get();
				try (final EvitaSessionContract reader = legacy.createReadOnlySession(catalog)) {
					assertFalse(hasDescription(reader));
					final int entityFetches = schemaCalls.entitySchemas.get();
					legacy.updateCatalog(catalog, writer -> {
						assertFalse(hasDescription(writer));
						assertEquals(entityFetches, schemaCalls.entitySchemas.get());
						writer.upsertEntity(new EntityUpsertMutation(
							CATEGORY, 1, EntityExistence.MUST_NOT_EXIST,
							List.of(new UpsertAttributeMutation(DESCRIPTION, "sample"))
						));
					});
					assertEquals(catalogFetches, schemaCalls.catalogSchemas.get());
					assertTrue(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
					assertFalse(hasDescription(reader));
				}
			}
		}

		/**
		 * A reader learns at its close that the catalog schema is newer than the one it has cached.
		 *
		 * @param client second client that changes the schema
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("The close of a reader drops a schema that another client has changed")
		void shouldRefreshSchemaWhenAnotherClientHasChangedIt(@Nonnull EvitaClient client) {
			try (final EvitaClient legacy = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(new SchemaCallInterceptor(true))
			)) {
				final String catalog = "legacyForeignChange";
				createCatalog(legacy, catalog, true);
				legacy.queryCatalog(catalog, session -> {
					assertEquals(catalog, session.getCatalogSchema().getName());
					assertFalse(hasDescription(session));
				});
				client.updateCatalog(catalog, EvitaClientSchemaVisibilityTest::addDescription);

				legacy.queryCatalog(catalog, session -> {
					assertFalse(hasDescription(session));
				});
				assertTrue(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
			}
		}

		/**
		 * The writer does not learn that its commit has succeeded, so its failed close proves nothing.
		 *
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A commit whose answer is lost drops the schemas from before it")
		void shouldRefreshSchemaWhenAnswerToCommitIsLost(@Nonnull EvitaClient client) {
			final FaultInjector faults = new FaultInjector();
			try (final EvitaClient legacy = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(new SchemaCallInterceptor(true), faults)
			)) {
				final String catalog = "legacyLostAnswer";
				createCatalog(legacy, catalog, true);
				assertFalse(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
				final EvitaSessionContract writer = legacy.createReadWriteSession(catalog);
				addDescription(writer);
				faults.inject("CloseWithProgress", Fault.ANSWER_HELD);
				final CommitProgress progress = writer.closeNowWithProgress();
				faults.deliverEndOfHeldAnswer();

				assertTrue(progress.onChangesVisible().toCompletableFuture().isCompletedExceptionally());
				assertTrue(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
			}
		}

		/**
		 * In warm-up the applied part of a refused change persists and the catalog schema version stays the same.
		 *
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A change refused halfway in warm-up drops the schemas from before it")
		void shouldRefreshSchemaWhenWarmUpChangeIsRefusedHalfway(@Nonnull EvitaClient client) {
			try (final EvitaClient legacy = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(new SchemaCallInterceptor(true))
			)) {
				final String catalog = "legacyRefusedWarmUp";
				createCatalog(legacy, catalog, false);
				legacy.updateCatalog(catalog, session -> {
					session.getCatalogSchema().openForWrite().verifyCatalogSchemaStrictly().updateVia(session);
				});
				legacy.queryCatalog(catalog, session -> {
					assertEquals(catalog, session.getCatalogSchema().getName());
					assertFalse(hasDescription(session));
				});
				legacy.updateCatalog(catalog, session -> {
					assertThrows(EvitaInvalidUsageException.class, () -> session.updateCatalogSchema(
						new ModifyEntitySchemaMutation(CATEGORY, new CreateAttributeSchemaMutation(
							DESCRIPTION, null, null, null, false, false, false, false, false, String.class, null, 0
						)),
						new ModifyEntitySchemaMutation(
							"missing", new ModifyEntitySchemaDescriptionMutation("The collection does not exist.")
						)
					));
				});
				assertTrue(client.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
				assertTrue(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
			}
		}

		/**
		 * The catalog schema can be fetched later than the entity schemas in the same cache, so its version says
		 * nothing about them.
		 *
		 * @param client second client that changes the schema
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A commit drops entity schemas older than the cached catalog schema")
		void shouldRefreshEntitySchemaWhenCatalogSchemaWasFetchedLater(@Nonnull EvitaClient client) {
			try (final EvitaClient legacy = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(new SchemaCallInterceptor(true))
			)) {
				final String catalog = "legacyMixedVersions";
				createCatalog(legacy, catalog, true);
				assertFalse(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
				client.updateCatalog(catalog, EvitaClientSchemaVisibilityTest::addDescription);
				legacy.queryCatalog(catalog, session -> {
					assertEquals(catalog, session.getCatalogSchema().getName());
				});
				legacy.updateCatalog(catalog, session -> {
					session.upsertEntity(new EntityUpsertMutation(CATEGORY, 1, EntityExistence.MUST_NOT_EXIST));
				});
				assertTrue(legacy.<Boolean>queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasDescription));
			}
		}

		/**
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Readers keep the original schema while the rollback response is in flight")
		void shouldHideEvolvedSchemaWhenRollbackResponseIsHeld(@Nonnull EvitaClient client) {
			final FaultInjector faults = new FaultInjector();
			try (final EvitaClient legacy = new EvitaClient(
				client.getConfiguration(), builder -> builder.intercept(new SchemaCallInterceptor(true), faults)
			)) {
				final String catalog = "legacyHeldRollback";
				createCatalog(legacy, catalog, true);
				try (final EvitaSessionContract reader = legacy.createReadOnlySession(catalog)) {
					faults.inject("Close", Fault.ANSWER_HELD);
					final IllegalStateException failure = new IllegalStateException();
					final CommitProgress progress = legacy.updateCatalogAsync(
						catalog, (Consumer<EvitaSessionContract>) writer -> {
							SchemaChange.UPSERT_AND_FETCH.apply.accept(writer);
							assertTrue(hasDescription(writer));
							throw failure;
						}
					);
					try {
						assertSame(failure, assertThrows(ExecutionException.class,
							() -> progress.onChangesVisible().toCompletableFuture().get(30, TimeUnit.SECONDS))
							.getCause());
						faults.awaitHeldAnswer();
						assertFalse(hasDescription(reader));
						assertFalse(legacy.<Boolean>queryCatalog(
							catalog, EvitaClientSchemaVisibilityTest::hasDescription
						));
					} finally {
						faults.deliverHeldAnswer();
					}
				}
			}
		}

		/**
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("An uncommitted attribute remains private")
		void shouldHideUncommittedChangeWhenVersionsAreMissing(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyCommit",
				(evita, name) -> assertCommitVisibility(evita, name, SchemaChange.ATTRIBUTE));
		}

		/**
		 * @param olderFirst whether to read the older session before the newer one
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@UseDataSet(DATA_SET)
		@DisplayName("Read order leaves each session's opening schema intact")
		void shouldKeepOpeningSchemaWhenVersionsAreMissing(
			boolean olderFirst, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyOrder_" + olderFirst,
				(evita, name) -> assertReadOrder(evita, name, SchemaChange.ATTRIBUTE, olderFirst));
		}

		/**
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A rolled-back attribute stays absent in later sessions")
		void shouldKeepOriginalSchemaWhenLegacyWriterRollsBack(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyRollback",
				(evita, name) -> assertRollback(evita, name, SchemaChange.ATTRIBUTE));
		}

		/**
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("The first fetched catalog version is retained by its session")
		void shouldRememberFetchedVersionWhenSessionResponseOmitsIt(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(
				server, client, "legacyVersion", EvitaClientSchemaVisibilityTest::assertCatalogVersion
			);
		}

		/**
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("An engine-level removal evicts the cache for a reused catalog name")
		void shouldRefreshSchemaWhenEngineMutationRemovesCatalog(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyEngineRemoval", (evita, name) -> {
				assertFalse(evita.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
				evita.applyMutation(new RemoveCatalogSchemaMutation(name))
					.onCompletion().toCompletableFuture().orTimeout(30, TimeUnit.SECONDS).join();

				// Recreate directly on the server so that only the removal could have evicted the client's cache.
				createCatalog(server.getEvita(), name, true);
				server.getEvita().updateCatalog(name, SchemaChange.ATTRIBUTE.apply);
				assertTrue(evita.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
			});
		}

		/**
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A newer schema version at commit refreshes subsequent sessions")
		void shouldRefreshCachedSchemaWhenLegacyUpsertEvolvesIt(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyEvolution", (evita, name) -> {
				try (final EvitaSessionContract older = evita.createReadOnlySession(name)) {
					older.getCatalogSchema();
					assertFalse(hasDescription(older));
					evita.updateCatalog(name, SchemaChange.UPSERT.apply);
					assertTrue(evita.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
					assertFalse(hasDescription(older));
				}
			});
		}

		/**
		 * The other writer closes while the first one is open, and a reader then caches the original schema again.
		 *
		 * @param rolledBack whether the other writer is rolled back, otherwise it closes after a schema change that
		 *                   did nothing
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A committed attribute is visible after another writer closed earlier")
		void shouldShowCommittedChangeWhenAnotherWriterClosedBefore(
			boolean rolledBack, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyWriters_" + rolledBack, (evita, name) -> {
				final EvitaSessionContract writer = evita.createReadWriteSession(name);
				SchemaChange.ATTRIBUTE.apply.accept(writer);
				if (rolledBack) {
					assertThrows(RollbackException.class, () -> evita.updateCatalog(name, other -> {
						other.upsertEntity(emptyCategoryUpsert());
						other.setRollbackOnly();
					}));
				} else {
					evita.updateCatalog(name, other -> {
						assertFalse(other.deleteCollection(BRAND));
					});
				}
				try (final EvitaSessionContract older = evita.createReadOnlySession(name)) {
					assertFalse(hasDescription(older));
					writer.close();
					assertTrue(evita.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
					assertFalse(hasDescription(older));
				}
			});
		}

		/**
		 * The writer gets a stored entity back, so the driver fetches the evolved schema to read it.
		 *
		 * @param fetchedByUpsert whether the upsert returns the entity, otherwise another call reads it
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An attribute evolved by a rolled-back upsert stays absent in an open reader")
		void shouldKeepSchemaOfOpenReaderWhenLegacyUpsertRollsBack(
			boolean fetchedByUpsert, @Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyReader_" + fetchedByUpsert, (evita, name) -> {
				try (final EvitaSessionContract reader = evita.createReadOnlySession(name)) {
					assertThrows(RollbackException.class, () -> evita.updateCatalog(name, writer -> {
						if (fetchedByUpsert) {
							SchemaChange.UPSERT_AND_FETCH.apply.accept(writer);
						} else {
							SchemaChange.UPSERT.apply.accept(writer);
							writer.getEntity(CATEGORY, 1, attributeContentAll()).orElseThrow();
						}
						assertTrue(hasDescription(writer));
						writer.setRollbackOnly();
					}));
					assertFalse(hasDescription(reader));
					assertFalse(evita.<Boolean>queryCatalog(name, EvitaClientSchemaVisibilityTest::hasDescription));
				}
			});
		}

		/**
		 * Both catalogs hold the same version of the collection schema, each with another attribute.
		 *
		 * @param server server with the embedded database
		 * @param client client whose configuration connects to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A catalog replaced by an engine mutation is read with its new schemas")
		void shouldUseNewSchemasWhenEngineMutationReplacesCatalog(
			@Nonnull EvitaServer server, @Nonnull EvitaClient client
		) {
			assertLegacyBehavior(server, client, "legacyReplacement", (evita, name) -> {
				final String source = name + "_source";
				createCatalog(evita, source, true);
				evita.updateCatalog(source, SchemaChange.UPSERT.apply);
				evita.updateCatalog(name, writer -> {
					writer.createNewEntity(CATEGORY, 1).setAttribute("ean", "123").upsertVia(writer);
				});
				evita.queryCatalog(name, reader -> {
					assertEquals("123", reader.getEntity(CATEGORY, 1, attributeContentAll()).orElseThrow()
						.<String>getAttribute("ean"));
				});

				evita.applyMutation(new ModifyCatalogSchemaNameMutation(source, name, true))
					.onCompletion().toCompletableFuture().orTimeout(30, TimeUnit.SECONDS).join();

				evita.queryCatalog(name, reader -> {
					assertTrue(hasDescription(reader));
					assertEquals("sample", reader.getEntity(CATEGORY, 1, attributeContentAll()).orElseThrow()
						.<String>getAttribute(DESCRIPTION));
				});
			});
		}
	}

	/**
	 * Compares writer, parallel reader and post-commit reader visibility.
	 *
	 * @param evita connection running the scenario
	 * @param catalog name of the test catalog
	 * @param change schema change to make
	 */
	private static void assertCommitVisibility(
		@Nonnull EvitaContract evita, @Nonnull String catalog, @Nonnull SchemaChange change
	) {
		evita.updateCatalog(catalog, writer -> {
			assertFalse(change.isVisible.test(writer));
			change.apply.accept(writer);
			assertTrue(change.isVisible.test(writer));
			final boolean visibleToReader = CompletableFuture
				.supplyAsync(() -> evita.<Boolean>queryCatalog(catalog, change.isVisible::test))
				.orTimeout(30, TimeUnit.SECONDS)
				.join();
			assertFalse(visibleToReader, "The reader sees the uncommitted schema");
		});
		assertTrue(evita.<Boolean>queryCatalog(catalog, change.isVisible::test));
	}

	/**
	 * Reads two simultaneously open snapshots in the given order.
	 *
	 * @param evita connection running the scenario
	 * @param catalog name of the test catalog
	 * @param change schema change separating the two sessions
	 * @param olderFirst whether the older reader fetches first
	 */
	private static void assertReadOrder(
		@Nonnull EvitaContract evita, @Nonnull String catalog, @Nonnull SchemaChange change, boolean olderFirst
	) {
		try (final EvitaSessionContract older = evita.createReadOnlySession(catalog)) {
			evita.updateCatalog(catalog, change.apply);
			try (final EvitaSessionContract newer = evita.createReadOnlySession(catalog)) {
				if (olderFirst) {
					assertFalse(change.isVisible.test(older));
					assertTrue(change.isVisible.test(newer));
				} else {
					assertTrue(change.isVisible.test(newer));
					assertFalse(change.isVisible.test(older));
				}
			}
		}
	}

	/**
	 * Verifies that changes visible to the writer disappear on rollback.
	 *
	 * @param evita connection running the scenario
	 * @param catalog name of the test catalog
	 * @param change schema change to roll back
	 */
	private static void assertRollback(
		@Nonnull EvitaContract evita, @Nonnull String catalog, @Nonnull SchemaChange change
	) {
		assertThrows(RollbackException.class, () -> evita.updateCatalog(catalog, writer -> {
			assertFalse(change.isVisible.test(writer));
			change.apply.accept(writer);
			assertTrue(change.isVisible.test(writer));
			writer.setRollbackOnly();
		}));
		assertFalse(evita.<Boolean>queryCatalog(catalog, change.isVisible::test));
	}

	/**
	 * Verifies stable catalog versions across a data-only commit.
	 *
	 * @param evita connection running the scenario
	 * @param catalog name of the test catalog
	 */
	private static void assertCatalogVersion(@Nonnull EvitaContract evita, @Nonnull String catalog) {
		try (final EvitaSessionContract older = evita.createReadOnlySession(catalog)) {
			older.getCatalogSchema();
			final long openingVersion = older.getCatalogVersion();
			evita.updateCatalog(catalog, writer -> {
				writer.upsertEntity(emptyCategoryUpsert());
			});
			try (final EvitaSessionContract newer = evita.createReadOnlySession(catalog)) {
				assertEquals(openingVersion + 1, newer.getCatalogVersion());
				assertEquals(openingVersion, older.getCatalogVersion());
			}
		}
	}

	/**
	 * Adds the collection attribute explicitly. Entities do not need it.
	 *
	 * @param session writer of the schema
	 */
	private static void addDescription(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
			.withAttribute(DESCRIPTION, String.class, AttributeSchemaEditor::nullable).updateVia(session);
	}

	/**
	 * Checks for the evolved or explicitly defined collection attribute.
	 *
	 * @param session reader of the schema
	 * @return whether the schema includes the description attribute
	 */
	private static boolean hasDescription(@Nonnull EvitaSessionContract session) {
		return session.getEntitySchemaOrThrowException(CATEGORY).getAttribute(DESCRIPTION).isPresent();
	}

	/**
	 * Makes a call in a collection that does not exist and looks for the collection afterwards.
	 *
	 * @param evita connection under test
	 * @param catalog name of the catalog to create
	 * @param live whether to bring the catalog live
	 * @param removal call to make
	 * @return whether the collection is seen by the writing session, by a reader before the commit (only in a live
	 * catalog) and by the next session
	 */
	@Nonnull
	private static List<Boolean> removeAndFindCollection(
		@Nonnull EvitaContract evita, @Nonnull String catalog, boolean live, @Nonnull RemovalInMissingCollection removal
	) {
		createCatalog(evita, catalog, live);
		final List<Boolean> found = new ArrayList<>(3);
		evita.updateCatalog(catalog, writer -> {
			assertFalse(hasBrandCollection(writer));
			try {
				assertFalse(removal.findsEntity.test(writer));
			} catch (EvitaInvalidUsageException ex) {
				// a server that creates the collection refuses to remove a hierarchy in it, because it has none
				assertEquals(RemovalInMissingCollection.DELETE_HIERARCHY, removal);
			}
			found.add(hasBrandCollection(writer));
			if (live) {
				found.add(
					CompletableFuture
						.supplyAsync(
							() -> evita.<Boolean>queryCatalog(
								catalog, EvitaClientSchemaVisibilityTest::hasBrandCollection
							)
						)
						.orTimeout(30, TimeUnit.SECONDS)
						.join()
				);
			}
		});
		found.add(evita.queryCatalog(catalog, EvitaClientSchemaVisibilityTest::hasBrandCollection));
		return found;
	}

	/**
	 * Checks for the collection that the scenarios create.
	 *
	 * @param session reader of the schema
	 * @return whether the collection exists for the session
	 */
	private static boolean hasBrandCollection(@Nonnull EvitaSessionContract session) {
		return session.getEntitySchema(BRAND).isPresent();
	}

	/**
	 * Prepares an entity carrying a new attribute.
	 *
	 * @param session session used to build the entity
	 * @return the upsert that introduces the description attribute
	 */
	@Nonnull
	private static EntityMutation descriptionUpsert(@Nonnull EvitaSessionContract session) {
		return session.createNewEntity(CATEGORY, 1).setAttribute(DESCRIPTION, "sample").toMutation().orElseThrow();
	}

	/**
	 * Prepares a write that only changes data in an existing collection.
	 *
	 * @return the upsert of an entity without attributes
	 */
	@Nonnull
	private static EntityMutation emptyCategoryUpsert() {
		return new EntityUpsertMutation(CATEGORY, 2, EntityExistence.MUST_NOT_EXIST, List.of());
	}

	/**
	 * Runs a scenario with a client whose interceptor clears the new response fields.
	 *
	 * @param server server with the embedded database
	 * @param client client whose configuration connects to the dataset
	 * @param name scenario-specific catalog suffix
	 * @param scenario assertions executed for each connection
	 */
	private static void assertLegacyBehavior(
		@Nonnull EvitaServer server, @Nonnull EvitaClient client, @Nonnull String name,
		@Nonnull BiConsumer<EvitaContract, String> scenario
	) {
		try (final EvitaClient legacyClient = new EvitaClient(
			client.getConfiguration(), builder -> builder.intercept(new SchemaCallInterceptor(true))
		)) {
			assertSameBehavior(server, legacyClient, name, true, scenario);
		}
	}

	/**
	 * Runs a scenario with fresh catalogs on the embedded and gRPC connections.
	 *
	 * @param server server with the embedded database
	 * @param client client of the same server
	 * @param name scenario-specific catalog suffix
	 * @param live whether to bring the test catalogs live
	 * @param scenario assertions executed for each connection
	 */
	private static void assertSameBehavior(
		@Nonnull EvitaServer server, @Nonnull EvitaClient client, @Nonnull String name, boolean live,
		@Nonnull BiConsumer<EvitaContract, String> scenario
	) {
		runScenario(server.getEvita(), "embedded_" + name, live, scenario);
		runScenario(client, "driver_" + name, live, scenario);
	}

	/**
	 * Creates a catalog for a single scenario and identifies it when an assertion fails.
	 *
	 * @param evita connection under test
	 * @param catalog scenario catalog
	 * @param live whether to bring the catalog live
	 * @param scenario assertions to run
	 */
	private static void runScenario(
		@Nonnull EvitaContract evita, @Nonnull String catalog, boolean live,
		@Nonnull BiConsumer<EvitaContract, String> scenario
	) {
		createCatalog(evita, catalog, live);
		try {
			scenario.accept(evita, catalog);
		} catch (AssertionError | RuntimeException ex) {
			throw new AssertionError(catalog, ex);
		}
	}

	/**
	 * Prepares a catalog with an evolvable collection and external primary keys.
	 *
	 * @param evita connection under test
	 * @param catalog name of the catalog to create
	 * @param live whether to bring the catalog live
	 */
	private static void createCatalog(@Nonnull EvitaContract evita, @Nonnull String catalog, boolean live) {
		evita.defineCatalog(catalog);
		evita.updateCatalog(catalog, session -> {
			session.defineEntitySchema(CATEGORY).withoutGeneratedPrimaryKey().updateVia(session);
			if (live) {
				session.goLiveAndClose();
			}
		});
	}

	/**
	 * Counts schema fetches and optionally simulates responses from a server without schema metadata.
	 */
	private static final class SchemaCallInterceptor implements ClientInterceptor {
		private final boolean omitFields;
		private final AtomicInteger entitySchemas = new AtomicInteger();
		private final AtomicInteger catalogSchemas = new AtomicInteger();

		/**
		 * Configures counting and the server response shape.
		 *
		 * @param omitFields whether to strip fields added to session and upsert responses
		 */
		private SchemaCallInterceptor(boolean omitFields) {
			this.omitFields = omitFields;
		}

		@Nonnull
		@Override
		public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
			@Nonnull MethodDescriptor<ReqT, RespT> method, @Nonnull CallOptions options, @Nonnull Channel next
		) {
			final String methodName = method.getFullMethodName();
			if (methodName.equals(EvitaSessionServiceGrpc.getGetEntitySchemaMethod().getFullMethodName())) {
				this.entitySchemas.incrementAndGet();
			} else if (methodName.equals(EvitaSessionServiceGrpc.getGetCatalogSchemaMethod().getFullMethodName())) {
				this.catalogSchemas.incrementAndGet();
			}
			final ClientCall<ReqT, RespT> call = next.newCall(method, options);
			if (!this.omitFields) {
				return call;
			}
			return new SimpleForwardingClientCall<>(call) {
				@Override
				public void start(@Nonnull Listener<RespT> listener, @Nonnull Metadata headers) {
					super.start(new SimpleForwardingClientCallListener<>(listener) {
						@Override
						@SuppressWarnings("unchecked")
						public void onMessage(@Nonnull RespT message) {
							if (message instanceof GrpcEvitaSessionResponse response) {
								super.onMessage((RespT) response.toBuilder()
									.clearCatalogVersion().clearCatalogSchemaVersion().build());
							} else if (message instanceof GrpcUpsertEntityResponse response) {
								super.onMessage((RespT) response.toBuilder().clearCatalogSchemaVersion().build());
							} else {
								super.onMessage(message);
							}
						}
					}, headers);
				}
			};
		}
	}
}
