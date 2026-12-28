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

package io.evitadb.api.functional.schema;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.exception.ConcurrentInitializationException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.TransactionException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.SettledStateLatch;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.exception.CatalogUnpublishableException;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.utils.ExceptionUtils.getRootCause;
import static io.evitadb.utils.ExceptionUtils.unwrapCompletionException;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises warm-up admission, failure delivery and the state published by a session close.
 */
@DisplayName("Warm-up flush publication")
@Tag(ENGINE)
@Tag(STORAGE)
@Tag(SCHEMA)
class WarmUpFlushPublicationTest implements EvitaTestSupport {

	/** Upper bound for the fixture's waits. */
	private static final long TIMEOUT_SECONDS = 30;
	/** Even the earliest milestone must wait for a warm-up close flush. */
	private static final CommitBehavior COMMIT_BEHAVIOR = CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;
	/** Collection deliberately absent from the catalog. */
	private static final String MISSING_TYPE = "missingBrand";
	/** Attribute created by the next writer through implicit schema evolution. */
	private static final String NEXT_ATTRIBUTE = "nextAttribute";
	/** Description written by the writer whose changes must be published. */
	private static final String PUBLISHED_DESCRIPTION = "First writer's description";

	/** An updater that writes and then throws, run by each entry point that owns its session. */
	@Nested
	@DisplayName("An update entry point whose updater writes and then throws")
	class FailedUpdater {

		/** Verifies admission and failure delivery while the failed updater's close is queued. */
		@ParameterizedTest
		@EnumSource(UpdateApi.class)
		@DisplayName("Keeps the session slot and withholds the updater failure until the close flush finishes")
		void shouldFinishTheCloseFlushBeforeReportingTheUpdaterFailure(@Nonnull UpdateApi api) {
			final TestPaths paths = createTestPaths("WarmUpUpdaterFailure");
			final EvitaConfiguration configuration = configuration(paths);
			final AtomicReference<UUID> firstWriter = new AtomicReference<>();
			final AtomicBoolean firstWriterTerminated = new AtomicBoolean();
			try {
				try (final Evita evita = new Evita(configuration, true, null, session -> {
					if (session.getId().equals(firstWriter.get())) {
						firstWriterTerminated.set(true);
					}
				}, false)) {
					defineProduct(evita);
					assertFailedUpdaterPublishesItsEarlierEdits(evita, api, firstWriter, firstWriterTerminated);
					refuseNextWriter(evita);
				}
				assertReopenedState(configuration);
			} finally {
				cleanupTestPaths(paths);
			}
		}
	}

	/** A session that takes its own catalog live while the engine's session termination callback throws. */
	@Nested
	@DisplayName("Session-driven go-live")
	class FailedGoLiveTermination {

		/**
		 * Verifies that after a failed go-live termination callback the session is closed, a later close of it flushes
		 * nothing, and its edits are still published by a later session's close.
		 */
		@Test
		@DisplayName("A throwing termination callback leaves the session closed and its edits publishable")
		void shouldCloseSessionDespiteGoLiveTerminationCallbackFailure() {
			final TestPaths paths = createTestPaths("WarmUpGoLiveCallbackFailure");
			final EvitaConfiguration configuration = configuration(paths);
			final IllegalStateException callbackFailure = new IllegalStateException("Termination callback failed");
			final AtomicBoolean failTermination = new AtomicBoolean();
			try {
				try (final Evita evita = evitaFailingTermination(configuration, callbackFailure, failTermination)) {
					defineProduct(evita);
					try (final EvitaSessionContract writer = evita.createReadWriteSession(TEST_CATALOG)) {
						writeFirstChanges(writer);
						final CompletableFuture<Void> releaseWorkers = new CompletableFuture<>();
						try {
							holdTransactionWorkers(evita, releaseWorkers);
							failTermination.set(true);
							final TransactionException exception = assertThrowsExactly(
								TransactionException.class, writer::goLiveAndCloseWithProgress
							);
							assertSame(callbackFailure, exception.getCause());
							final boolean activeAfterFailure = writer.isActive();
							final CompletableFuture<?> close = writer.closeNow(COMMIT_BEHAVIOR).toCompletableFuture();
							assertAll(
								() -> assertFalse(activeAfterFailure, "The session must be closed when go-live fails"),
								() -> assertTrue(
									close.isDone(), "The later close must finish with both flush workers held"
								)
							);
						} finally {
							releaseWorkers.complete(null);
						}
					}
					// The close of this query session is the flush that publishes the first writer's buffered edits:
					// in warm-up every session close flushes, a read-only one too. The lookup only shows that the
					// edits are still visible; the reopened state proves they reached the disk, because the next
					// writer's refusal bars every later publication.
					evita.queryCatalog(TEST_CATALOG, session -> {
						assertTrue(session.getEntity(Entities.PRODUCT, 1).isPresent());
					});
					refuseNextWriter(evita);
				}
				assertReopenedState(configuration);
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/** Verifies that a session closed by a failed go-live leaves no unvalidated schema to the next publication. */
		@Test
		@DisplayName("A throwing termination callback still refuses the invalid schema its session leaves behind")
		void shouldRefuseInvalidSchemaLeftByGoLiveWhoseTerminationCallbackFailed() {
			final TestPaths paths = createTestPaths("WarmUpGoLiveCallbackInvalidSchema");
			final EvitaConfiguration configuration = configuration(paths);
			final IllegalStateException callbackFailure = new IllegalStateException("Termination callback failed");
			final AtomicBoolean failTermination = new AtomicBoolean();
			try {
				try (final Evita evita = evitaFailingTermination(configuration, callbackFailure, failTermination)) {
					defineProduct(evita);
					final EvitaSessionContract writer = evita.createReadWriteSession(TEST_CATALOG);
					writer.updateCatalogSchema(
						new ModifyEntitySchemaMutation(Entities.PRODUCT, missingBrandReference())
					);
					failTermination.set(true);
					final TransactionException exception =
						CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
							evita, TEST_CATALOG, TransactionException.class, writer::goLiveAndCloseWithProgress
						);
					assertSame(callbackFailure, exception.getCause());
					assertEquals(1, exception.getSuppressed().length);
					assertInstanceOf(InvalidSchemaMutationException.class, exception.getSuppressed()[0]);
					assertSame(exception, assertThrows(CompletionException.class, writer::close).getCause());
				}
				withReopenedEngine(configuration, session -> {
					assertFalse(
						session.getEntitySchemaOrThrowException(Entities.PRODUCT).getReference("brand").isPresent()
					);
				});
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/** A new reflection chain must raise the barrier before the callback can admit a reader. */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("Refuses a new reflection chain before releasing the writer slot")
		void shouldRefuseReflectionChainBeforeReleasingWriterSlot(boolean failCallback) {
			final TestPaths paths = createTestPaths("WarmUpGoLiveCallbackReflectionChain");
			final EvitaConfiguration base = configuration(paths);
			final EvitaConfiguration configuration = EvitaConfiguration.builder(base)
				.server(ServerOptions.builder(base.server())
					.serviceThreadPool(ThreadPoolOptions.serviceThreadPoolBuilder()
						.minThreadCount(1)
						.maxThreadCount(1)
						.build())
					.build())
				.build();
			final IllegalStateException callbackFailure = new IllegalStateException("Termination callback failed");
			final AtomicReference<UUID> writerId = new AtomicReference<>();
			final AtomicReference<Catalog> catalogUnderTest = new AtomicReference<>();
			final AtomicBoolean publishableAtTermination = new AtomicBoolean(true);
			final AtomicReference<EvitaSessionContract> admittedReader = new AtomicReference<>();
			final AtomicReference<CatalogUnpublishableException> admissionRefusal = new AtomicReference<>();
			try {
				try (final Evita evita = new Evita(configuration, true, null, session -> {
					if (session.getId().equals(writerId.get())) {
						final Evita callbackEngine = (Evita) session.getEvita();
						publishableAtTermination.set(catalogUnderTest.get().isPublishable());
						assertSame(
							catalogUnderTest.get(), callbackEngine.getCatalogInstance(TEST_CATALOG).orElseThrow(),
							"Admission must run before the deactivation placeholder is published"
						);
						try {
							admittedReader.set(callbackEngine.createReadOnlySession(TEST_CATALOG));
						} catch (CatalogUnpublishableException rejected) {
							admissionRefusal.set(rejected);
						}
						if (failCallback) {
							throw callbackFailure;
						}
					}
				}, false)) {
					defineProduct(evita);
					evita.updateCatalog(TEST_CATALOG, session -> {
						session.defineEntitySchema(Entities.BRAND).updateVia(session);
						session.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
							.withReferenceToEntity(
								"brand", Entities.BRAND, Cardinality.ZERO_OR_ONE, it -> it.indexedForFiltering()
							)
							.updateVia(session);
						session.getEntitySchemaOrThrowException(Entities.BRAND).openForWrite()
							.withReflectedReferenceToEntity(
								"products", Entities.PRODUCT, "brand", it -> it.withAttributesInherited()
							)
							.updateVia(session);
					});
					catalogUnderTest.set((Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG));
					final EvitaSessionContract writer = evita.createReadWriteSession(TEST_CATALOG);
					writerId.set(writer.getId());
					try (final SettledStateLatch deactivation = CatalogUnpublishableBarrierAssertions
							.subscribeToSettledState(evita, TEST_CATALOG, CatalogState.INACTIVE)
					) {
						writer.getEntitySchemaOrThrowException(Entities.PRODUCT).openForWrite()
							.withReflectedReferenceToEntity(
								"reflectedBrand", Entities.BRAND, "products", it -> it.withAttributesInherited()
							)
							.updateVia(writer);
						writer.getCatalogSchema().validate();

						final CompletableFuture<Void> schedulerHeld = new CompletableFuture<>();
						final CompletableFuture<Void> releaseScheduler = new CompletableFuture<>();
						// Hold the scheduler through the go-live call. The deactivation request submitted after
						// termination stays queued until the call and its exception assertions finish.
						evita.getServiceExecutor().execute(() -> {
							schedulerHeld.complete(null);
							joinWithinTimeout(releaseScheduler);
						});
						final InvalidSchemaMutationException refusal;
						try {
							joinWithinTimeout(schedulerHeld);
							if (failCallback) {
								final TransactionException exception = assertThrowsExactly(
									TransactionException.class, writer::goLiveAndCloseWithProgress
								);
								assertSame(callbackFailure, exception.getCause());
								assertEquals(1, exception.getSuppressed().length);
								refusal = assertInstanceOf(
									InvalidSchemaMutationException.class, exception.getSuppressed()[0]
								);
							} else {
								refusal = assertThrowsExactly(
									InvalidSchemaMutationException.class, writer::goLiveAndClose
								);
							}
						} finally {
							releaseScheduler.complete(null);
						}
						assertEquals(
							"Reflected reference `PRODUCT.reflectedBrand` cannot reflect `BRAND.products`, " +
								"which itself reflects `PRODUCT.brand`.",
							refusal.getMessage()
						);
						assertFalse(writer.isActive());
						deactivation.await();
						assertAll(
							() -> assertFalse(publishableAtTermination.get(), "The barrier must precede termination"),
							() -> assertNull(admittedReader.get(), "A reader took the released warm-up slot"),
							() -> assertSame(refusal, assertInstanceOf(
								CatalogUnpublishableException.class, admissionRefusal.get()
							).getCause())
						);
					}
				}
				withReopenedEngine(configuration, session -> {
					assertTrue(
						session.getEntitySchemaOrThrowException(Entities.BRAND).getReference("products").isPresent()
					);
					assertTrue(
						session.getEntitySchemaOrThrowException(Entities.PRODUCT)
							.getReference("reflectedBrand").isEmpty()
					);
				});
			} finally {
				cleanupTestPaths(paths);
			}
		}
	}

	/** Implicit creation of a collection, whose mid-session flush the stopped engine cannot dispatch. */
	@Nested
	@DisplayName("Implicit collection creation in a warm-up session")
	class RejectedMidSessionFlush {

		/** Exercises a real rejected inline flush during implicit creation of a collection. */
		@Test
		@DisplayName("Bars publication when a mid-session flush cannot be dispatched")
		void shouldBarPublicationWhenAnInlineFlushCannotBeSubmitted() {
			final TestPaths paths = createTestPaths("WarmUpMidSessionRejection");
			final Evita evita = new Evita(configuration(paths));
			try {
				defineProduct(evita);
				final Catalog catalog = assertInstanceOf(
					Catalog.class, evita.getCatalogInstance(TEST_CATALOG).orElseThrow()
				);
				final EvitaSessionContract writer = evita.createReadWriteSession(TEST_CATALOG);
				try {
					evita.getTransactionExecutor().shutdown();
					final RuntimeException exception = assertThrows(
						RuntimeException.class, () -> writer.createNewEntity("newCollection", 1)
					);
					assertInstanceOf(RejectedExecutionException.class, getRootCause(exception));
					assertFalse(catalog.isPublishable(), "The rejected flush must bar the catalog from publishing");
				} finally {
					try {
						// The close also rejects on this stopped engine, before or during submission.
						final RuntimeException closeFailure = assertThrows(RuntimeException.class, writer::close);
						assertInstanceOf(RejectedExecutionException.class, getRootCause(closeFailure));
					} finally {
						// Engine-wide catalog teardown also dispatches onto the stopped executor.
						catalog.terminate();
					}
				}
			} finally {
				evita.close();
				evita.getEngineTransactionManager().close();
				cleanupTestPaths(paths);
			}
		}
	}

	/**
	 * Runs an updater that writes and then throws through `api`, holding both transaction workers so that its close
	 * flush stays queued. Until that flush runs, the caller has no outcome - the asynchronous entry points have
	 * returned their stage by then - the session is not terminated, and the warm-up slot refuses a next writer. Once
	 * the workers are released, the caller receives the updater's own exception and the session is terminated.
	 * Whether the earlier edits were published is checked after the reopen.
	 */
	private static void assertFailedUpdaterPublishesItsEarlierEdits(
		@Nonnull Evita evita,
		@Nonnull UpdateApi api,
		@Nonnull AtomicReference<UUID> firstWriter,
		@Nonnull AtomicBoolean firstWriterTerminated
	) {
		final InvalidSchemaMutationException failure = new InvalidSchemaMutationException("First updater failed");
		final CompletableFuture<Void> releaseWorkers = new CompletableFuture<>();
		final CompletableFuture<Long> submissionsBeforeClose = new CompletableFuture<>();
		final Consumer<EvitaSessionContract> updater = session -> {
			firstWriter.set(session.getId());
			writeFirstChanges(session);
			holdTransactionWorkers(evita, releaseWorkers);
			submissionsBeforeClose.complete(evita.getTransactionExecutor().getSubmittedTaskCount());
			throw failure;
		};
		final CompletableFuture<CompletionStage<Void>> call =
			CompletableFuture.supplyAsync(() -> api.update(evita, updater), evita.getRequestExecutor());
		final CompletableFuture<Void> outcome = call.thenCompose(Function.identity());
		try {
			final long submitted = joinWithinTimeout(submissionsBeforeClose);
			await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS).until(
				() -> evita.getTransactionExecutor().getSubmittedTaskCount() > submitted
			);
			if (api.isAsync()) {
				await().atMost(TIMEOUT_SECONDS, TimeUnit.SECONDS).until(call::isDone);
			}
			assertAll(
				() -> assertFalse(outcome.isDone(), "The updater failure must wait for the close flush"),
				() -> assertFalse(firstWriterTerminated.get(), "Termination must wait for the close flush"),
				() -> assertThrowsExactly(
					ConcurrentInitializationException.class, () -> evita.createReadWriteSession(TEST_CATALOG),
					"The queued close still owns the warm-up slot"
				)
			);
		} finally {
			releaseWorkers.complete(null);
		}
		assertSame(failure, assertThrows(CompletionException.class, () -> joinWithinTimeout(outcome)).getCause());
		assertTrue(firstWriterTerminated.get());
	}

	/** Holds both workers already owned by the real transaction executor. */
	private static void holdTransactionWorkers(@Nonnull Evita evita, @Nonnull CompletableFuture<Void> release) {
		final CompletableFuture<Void> first = new CompletableFuture<>();
		final CompletableFuture<Void> second = new CompletableFuture<>();
		for (final CompletableFuture<Void> arrived : List.of(first, second)) {
			evita.getTransactionExecutor().execute(() -> {
				arrived.complete(null);
				joinWithinTimeout(release);
			});
		}
		joinWithinTimeout(CompletableFuture.allOf(first, second));
	}

	/** Builds a catalog with an existing collection and no entities. */
	private static void defineProduct(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
		});
	}

	/** Writes a valid catalog and collection description plus one entity. */
	private static void writeFirstChanges(@Nonnull EvitaSessionContract session) {
		session.updateCatalogSchema(
			new ModifyCatalogSchemaDescriptionMutation(PUBLISHED_DESCRIPTION),
			new ModifyEntitySchemaMutation(
				Entities.PRODUCT, new ModifyEntitySchemaDescriptionMutation(PUBLISHED_DESCRIPTION)
			)
		);
		session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
	}

	/** Exercises real schema evolution during an upsert, followed by a schema refused on close. */
	private static void refuseNextWriter(@Nonnull Evita evita) {
		final EvitaSessionContract writer = evita.createReadWriteSession(TEST_CATALOG);
		writer.createNewEntity(Entities.PRODUCT, 2).setAttribute(NEXT_ATTRIBUTE, "value").upsertVia(writer);
		assertTrue(writer.getEntitySchemaOrThrowException(Entities.PRODUCT).getAttribute(NEXT_ATTRIBUTE).isPresent());
		assertTrue(writer.getEntity(Entities.PRODUCT, 2).isPresent());
		writer.updateCatalogSchema(
			new ModifyCatalogSchemaDescriptionMutation("Second writer's description"),
			new ModifyEntitySchemaMutation(Entities.PRODUCT, missingBrandReference())
		);
		assertTrue(writer.getEntitySchemaOrThrowException(Entities.PRODUCT).getReference("brand").isPresent());
		final InvalidSchemaMutationException refusal =
			CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
				evita, TEST_CATALOG, InvalidSchemaMutationException.class,
				() -> unwrapCompletionException(() -> writer.closeWhen(COMMIT_BEHAVIOR))
			);
		assertTrue(refusal.getMessage().contains("Referenced entity type `" + MISSING_TYPE + "` is not present"));
	}

	/** Creates a managed reference the mutation accepts and the close-time validation refuses: its target is absent. */
	@Nonnull
	private static CreateReferenceSchemaMutation missingBrandReference() {
		return new CreateReferenceSchemaMutation(
			"brand", null, null, Cardinality.ZERO_OR_ONE, MISSING_TYPE, true, null, false, false, false
		);
	}

	/**
	 * Reopens the engine and checks the published state: the first writer's descriptions with neither the refused
	 * reference nor the next writer's attribute, and entity 1 present and entity 2 absent through direct lookup,
	 * collection size and an indexed query.
	 */
	private static void assertReopenedState(@Nonnull EvitaConfiguration configuration) {
		withReopenedEngine(configuration, session -> {
			final String entityType = Entities.PRODUCT;
			final EntitySchemaContract schema = session.getEntitySchemaOrThrowException(entityType);
			assertAll(
				() -> assertEquals(PUBLISHED_DESCRIPTION, schema.getDescription()),
				() -> assertEquals(PUBLISHED_DESCRIPTION, session.getCatalogSchema().getDescription()),
				() -> assertFalse(schema.getReference("brand").isPresent()),
				() -> assertFalse(schema.getAttribute(NEXT_ATTRIBUTE).isPresent()),
				() -> assertTrue(session.getEntity(entityType, 1).isPresent()),
				() -> assertFalse(session.getEntity(entityType, 2).isPresent()),
				() -> assertEquals(1, session.getEntityCollectionSize(entityType)),
				() -> assertEquals(
					List.of(1), session.queryListOfEntityReferences(query(collection(entityType)))
						.stream().map(EntityReferenceContract::getPrimaryKey).toList()
				)
			);
		});
	}

	/**
	 * Reopens the engine over the storage `configuration` names, activates the catalog again when a refusal has
	 * deactivated it, and runs `check` in a read-only session of it.
	 */
	private static void withReopenedEngine(
		@Nonnull EvitaConfiguration configuration, @Nonnull Consumer<EvitaSessionContract> check
	) {
		try (final Evita reopened = new Evita(configuration)) {
			reopened.waitUntilFullyInitialized();
			CatalogUnpublishableBarrierAssertions.activateIfDeactivated(reopened, TEST_CATALOG);
			reopened.queryCatalog(TEST_CATALOG, check);
		}
	}

	/**
	 * Starts an engine whose session termination callback throws `failure` once, at the first termination after
	 * `armed` is set.
	 */
	@Nonnull
	private static Evita evitaFailingTermination(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull RuntimeException failure,
		@Nonnull AtomicBoolean armed
	) {
		return new Evita(configuration, null, __ -> {
			if (armed.compareAndSet(true, false)) {
				throw failure;
			}
		});
	}

	/** Builds the engine with two transaction workers and a bounded queue. */
	@Nonnull
	private EvitaConfiguration configuration(@Nonnull TestPaths paths) {
		return newTestEvitaConfigurationBuilder(paths)
			.server(ServerOptions.builder()
				.transactionThreadPool(ThreadPoolOptions.transactionThreadPoolBuilder()
					.minThreadCount(2)
					.maxThreadCount(2)
					.queueSize(8)
					.build())
				.build())
			.build();
	}

	/** Waits for a fixture signal or API result with a bounded failure time. */
	private static <T> T joinWithinTimeout(@Nonnull CompletableFuture<T> result) {
		return result.orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
	}

	/** Entry points that own a caller-provided updater and close its session. */
	enum UpdateApi {
		/** A result-bearing synchronous update. */
		SYNC_FUNCTION,
		/** A synchronous update with no result. */
		SYNC_CONSUMER,
		/** A result-bearing asynchronous update. */
		ASYNC_FUNCTION,
		/** An asynchronous update reporting progress. */
		ASYNC_CONSUMER;

		/** Whether the call must return a stage while the flush workers are held. */
		boolean isAsync() {
			return this == ASYNC_FUNCTION || this == ASYNC_CONSUMER;
		}

		/** Invokes the selected update API and adapts its outcome to the same stage type. */
		@Nonnull
		CompletionStage<Void> update(@Nonnull Evita evita, @Nonnull Consumer<EvitaSessionContract> updater) {
			final Function<EvitaSessionContract, Void> function = session -> {
				updater.accept(session);
				return null;
			};
			return switch (this) {
				case SYNC_FUNCTION -> {
					evita.updateCatalog(TEST_CATALOG, function, COMMIT_BEHAVIOR);
					yield CompletableFuture.completedFuture(null);
				}
				case SYNC_CONSUMER -> {
					evita.updateCatalog(TEST_CATALOG, updater, COMMIT_BEHAVIOR);
					yield CompletableFuture.completedFuture(null);
				}
				case ASYNC_FUNCTION -> evita.updateCatalogAsync(TEST_CATALOG, function, COMMIT_BEHAVIOR);
				case ASYNC_CONSUMER -> evita.updateCatalogAsync(TEST_CATALOG, updater, COMMIT_BEHAVIOR)
					.on(COMMIT_BEHAVIOR).thenApply(__ -> null);
			};
		}
	}
}
