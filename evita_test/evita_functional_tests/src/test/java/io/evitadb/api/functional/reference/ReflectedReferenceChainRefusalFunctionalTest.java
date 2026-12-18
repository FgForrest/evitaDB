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

package io.evitadb.api.functional.reference;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import io.evitadb.api.CatalogState;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.exception.ConflictingCatalogMutationException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.SettledStateLatch;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.entity.ModifyEntitySchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaDescriptionMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.exception.CatalogUnpublishableException;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.core.session.SessionRegistry;
import io.evitadb.dataType.Scope;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ExceptionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.activateIfDeactivated;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.activateWithConflictRetry;
import static io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions.subscribeToSettledState;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.rewriteEntitySchema;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static io.evitadb.test.TestTags.SESSION;
import static io.evitadb.test.TestTags.STREAM;
import static io.evitadb.test.utils.ReflectionUtils.getNonnullFieldValue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises schema updates that can introduce a reflected reference whose source is itself reflected.
 */
@DisplayName("Reflected references cannot form new chains")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceChainRefusalFunctionalTest implements EvitaTestSupport {

	/**
	 * Bounds the wait for a concurrent update that must finish. It is generous because a loaded runner only makes the
	 * update slower, and a passing run returns as soon as the update completes.
	 */
	private static final long CONCURRENT_UPDATE_TIMEOUT_SECONDS = 30;

	/** Isolated storage that can be reopened to inspect the published schemas. */
	private TestPaths paths;
	/** The engine currently serving the test catalog. */
	private Evita evita;

	/** Starts a warm-up catalog with two collections. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ReflectedReferenceChainRefusal");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build(), true, null, null, true);
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("beta").updateVia(session);
			session.defineEntitySchema("alpha")
				.withReferenceToEntity("plain", "beta", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.updateVia(session);
		});
	}

	/** Closes the engine and deletes its isolated storage. */
	@AfterEach
	void tearDown() {
		try {
			this.evita.close();
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/** A transactional builder update is rolled back when it creates a chain. */
	@Test
	@DisplayName("Refuses a builder-created chain in a live catalog")
	void shouldRefuseBuilderCreatedChainInLiveCatalog() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, this::addOuterReflection),
			"alpha.outer", "beta.middle", "alpha.plain");

		assertSchemasUnchanged(before);
	}

	/** A raw create mutation is subject to the same publication rule as the schema builder. */
	@Test
	@DisplayName("Refuses a raw create mutation that reflects a reflected reference")
	void shouldRefuseRawCreateMutationReflectingReflectedReference() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				"alpha",
				new CreateReflectedReferenceSchemaMutation(
					"outer", null, null, null, "beta", "middle", null,
					AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
				)
			));
		}), "alpha.outer", "beta.middle", "alpha.plain");

		assertSchemasUnchanged(before);
	}

	/** The refusal names the same chain whatever order the engine visits the chains of one update in. */
	@Test
	@DisplayName("Names the chain that comes first by name when one update introduces several")
	void shouldNameFirstChainByNameWhenUpdateIntroducesSeveral() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			addReflectedPair(session, "gamma", "delta");
			addReflectedPair(session, "epsilon", "zeta");
			addReflectedPair(session, "eta", "theta");
			addReflectedPair(session, "iota", "kappa");
			session.goLiveAndClose();
		});
		final Map<String, EntitySchemaContract> before = readSchemas();

		// declared out of name order, so the first declaration cannot stand in for the first name
		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			addPairOuterReflection(session, "iota", "kappa");
			addPairOuterReflection(session, "gamma", "delta");
			addPairOuterReflection(session, "eta", "theta");
			addPairOuterReflection(session, "alpha", "beta");
			addPairOuterReflection(session, "epsilon", "zeta");
		}), "alpha.outer", "beta.middle", "alpha.plain");

		assertSchemasUnchanged(before);
	}

	/** A collection operation in the same warm-up session must not publish the chain early. */
	@Test
	@DisplayName("Refuses a builder-created chain before a warm-up flush can publish it")
	void shouldRefuseBuilderCreatedChainInWarmUp() {
		addMiddleReflection();
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			addOuterReflection(session);
			session.defineEntitySchema("extra").updateVia(session);
		}), "alpha.outer", "beta.middle", "alpha.plain");

		reopenCatalog();
		assertSchemasUnchanged(before);
	}

	/** A warm-up chain follows the ordinary invalid-schema refusal and recovery path. */
	@Test
	@DisplayName("Reports a chain as a schema refusal at warm-up close and recovers on activation")
	void shouldReportWarmUpChainAsSchemaRefusal() {
		addMiddleReflection();
		final Map<String, EntitySchemaContract> before = readSchemas();
		final Logger logger = (Logger) LoggerFactory.getLogger(Catalog.class);
		final Queue<ILoggingEvent> events = new ConcurrentLinkedQueue<>();
		final AppenderBase<ILoggingEvent> appender = new AppenderBase<>() {
			/** Records the event alongside the exception that caused it. */
			@Override
			protected void append(@Nonnull ILoggingEvent event) {
				if (event.getThrowableProxy() instanceof ThrowableProxy) {
					events.add(event);
				}
			}
		};
		appender.start();
		logger.addAppender(appender);
		try (final SettledStateLatch deactivation =
				 subscribeToSettledState(this.evita, TEST_CATALOG, CatalogState.INACTIVE)) {
			final InvalidSchemaMutationException refusal = assertRefusesChain(
				() -> this.evita.updateCatalog(TEST_CATALOG, this::addOuterReflection),
				"alpha.outer", "beta.middle", "alpha.plain"
			);
			deactivation.await();
			assertEquals(CatalogState.INACTIVE, this.evita.getCatalogState(TEST_CATALOG).orElseThrow());
			assertEquals(
				"Catalog `" + TEST_CATALOG + "` holds a schema that did not pass validation and cannot be un-applied " +
					"in the warm-up phase, so it will be deactivated. Its stored data is intact at the last version " +
					"it published; activating the catalog again loads exactly that state, and everything written " +
					"since then has to be replayed once the schema change is corrected.",
				events.stream()
					.filter(it -> ExceptionUtils.findInCauseChain(
						((ThrowableProxy) it.getThrowableProxy()).getThrowable(), InvalidSchemaMutationException.class
					) == refusal)
					.map(ILoggingEvent::getFormattedMessage)
					.findFirst()
					.orElse("")
			);
		} finally {
			logger.detachAppender(appender);
			appender.stop();
		}
		activateWithConflictRetry(this.evita, TEST_CATALOG);
		assertSchemasUnchanged(before);
	}

	/** Going live directly from the writer must also refuse publication of a chain. */
	@Test
	@DisplayName("Refuses a chain when the warm-up writer goes live")
	void shouldRefuseChainWhenGoingLive() {
		addMiddleReflection();
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			addOuterReflection(session);
			session.goLiveAndClose();
		}), "alpha.outer", "beta.middle", "alpha.plain");

		reopenCatalog();
		assertSchemasUnchanged(before);
	}

	/**
	 * A refused go-live that owns its session's close requests deactivation only after its own termination, so the
	 * last-reader lookup in that termination still resolves the warming-up catalog and the schema refusal is not
	 * replaced by the inactive placeholder's `CatalogInactiveException`.
	 */
	@Test
	@DisplayName("Keeps the schema refusal when go-live triggers deactivation")
	void shouldKeepGoLiveRefusalWhenDeactivationRuns() {
		addMiddleReflection();
		final Thread testThread = Thread.currentThread();
		final SessionRegistry registry = this.evita.obtainCatalogSessionRegistry(TEST_CATALOG).orElseThrow()
			.withDifferentCatalogSupplier(() -> {
				// The lookup runs inside the go-live's termination callback, before the go-live submits its deferred
				// deactivation. The wait guards against a request submitted before termination: the immediate
				// scheduler would already have run it inline, and waiting out the engine mutation it started lets
				// the deactivation operator's registry drain finish (removal has already cleared this session), so
				// the lookup would meet the inactive placeholder. Only the test thread waits: a lookup made by the
				// thread running that mutation would otherwise wait on itself.
				if (Thread.currentThread() == testThread) {
					this.evita.getEngineTransactionManager().getEngineMutationProgress(TEST_CATALOG).ifPresent(
						progress -> progress.onCompletion().toCompletableFuture().copy()
							.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join()
					);
				}
				return this.evita.getCatalogForSessionRegistry(TEST_CATALOG);
			});
		this.evita.registerWithReplaceCatalogSessionRegistry(TEST_CATALOG, registry);
		try (final SettledStateLatch settled = subscribeToSettledState(
			this.evita, TEST_CATALOG, CatalogState.INACTIVE
		)) {
			assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
				addOuterReflection(session);
				session.goLiveAndClose();
			}), "alpha.outer", "beta.middle", "alpha.plain");
			settled.await();
			assertEquals(CatalogState.INACTIVE, this.evita.getCatalogState(TEST_CATALOG).orElseThrow());
		}
	}

	/** A go-live that owns cleanup can tell its stream handlers why publication was refused. */
	@Test
	@Tag(SESSION)
	@Tag(STREAM)
	@DisplayName("A refused go-live reports the schema failure to its own stream handlers")
	void shouldReportGoLiveRefusalToItsOwnStreamHandlers() {
		addMiddleReflection();
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final EvitaInternalSessionContract writer =
			(EvitaInternalSessionContract) this.evita.createReadWriteSession(TEST_CATALOG);
		final CommitProgress shared = writer.getCommitProgress();
		final AtomicReference<Throwable> handlerFailure = new AtomicReference<>();
		final AtomicBoolean sharedProgressPending = new AtomicBoolean();
		addOuterReflection(writer);
		try (final Stream<ChangeCatalogCapture> history = writer.getMutationsHistoryForward(
			ChangeCatalogCaptureRequest.builder().sinceVersion(1L).build()
		).onClose(() -> {
			sharedProgressPending.set(!shared.onConflictResolved().toCompletableFuture().isDone());
			handlerFailure.set(writer.closeNow(WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().exceptionNow());
		})) {
			final InvalidSchemaMutationException refusal = assertRefusesChain(
				writer::goLiveAndClose, "alpha.outer", "beta.middle", "alpha.plain"
			);
			assertSame(refusal, handlerFailure.get());
			assertTrue(sharedProgressPending.get());
			assertEveryMilestoneFailsWith(refusal, writer::closeNow);
			assertSame(refusal, assertThrowsExactly(
				CatalogUnpublishableException.class, catalog::assertPublishable
			).getCause());
		}
	}

	/** A go-live refused by a stream close must still trigger deactivation. */
	@Test
	@DisplayName("Deactivates the catalog when a stream close triggers a refused go-live")
	void shouldDeactivateWhenStreamCloseTriggersRefusedGoLive() {
		addMiddleReflection();
		restartWithSingleServiceWorker();

		final SessionRegistry registry = this.evita.obtainCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
		final EvitaSessionContract writer = this.evita.createReadWriteSession(TEST_CATALOG);
		final EvitaSession plainWriter = getNonnullFieldValue(Proxy.getInvocationHandler(writer), "evitaSession");
		addOuterReflection(writer);
		try (
			final SettledStateLatch deactivation = subscribeToSettledState(
				this.evita, TEST_CATALOG, CatalogState.INACTIVE
			);
			final Stream<ChangeCatalogCapture> history = writer.getMutationsHistoryForward(
				ChangeCatalogCaptureRequest.builder().sinceVersion(1L).build()
			).onClose(writer::goLiveAndClose)
		) {
			final CompletableFuture<Void> releaseScheduler = holdServiceScheduler();
			try {
				assertRefusesChain(writer::closeNowWithProgress, "alpha.outer", "beta.middle", "alpha.plain");
				// The throwing stream strands the writer. Remove it before releasing the scheduler so that any
				// requested deactivation can drain the registry.
				registry.removeSession(plainWriter);
			} finally {
				releaseScheduler.complete(null);
			}
			deactivation.await();
		}
	}

	/** The stream that triggers the refusal can close its writer while the outer close still owns cleanup. */
	@ParameterizedTest(name = "deferred close = {0}")
	@ValueSource(booleans = {false, true})
	@Tag(SESSION)
	@Tag(STREAM)
	@DisplayName("Reports the refused go-live to a synchronous close inside stream cleanup")
	void shouldReportRefusedGoLiveToReentrantStreamClose(boolean deferredClose) {
		addMiddleReflection();
		restartWithSingleServiceWorker();
		final CompletableFuture<Void> releaseScheduler = holdServiceScheduler();
		try {
			final EvitaInternalSessionContract writer =
				(EvitaInternalSessionContract) this.evita.createReadWriteSession(TEST_CATALOG);
			final CommitProgressRecord sharedProgress = writer.getCommitProgress();
			addOuterReflection(writer);
			final AtomicReference<InvalidSchemaMutationException> refusal = new AtomicReference<>();
			final AtomicReference<RuntimeException> nestedFailure = new AtomicReference<>();
			final CompletableFuture<Void> nestedCloseStarted = new CompletableFuture<>();
			final AtomicInteger closedStreams = new AtomicInteger();
			final CompletionStage<Integer> streamsClosedAtSettlement = sharedProgress.on(WAIT_FOR_CHANGES_VISIBLE)
				.handle((__, failure) -> closedStreams.get());
			final Runnable closeHandler = () -> {
				// Stream iteration is unordered. The first handler runs the reentrant call.
				if (closedStreams.incrementAndGet() == 1) {
					refusal.set(assertRefusesChain(
						writer::goLiveAndClose, "alpha.outer", "beta.middle", "alpha.plain"
					));
					if (deferredClose) {
						writer.executeWhenMethodIsNotRunning(() -> writer.closeNow(WAIT_FOR_CHANGES_VISIBLE));
					}
					nestedCloseStarted.complete(null);
					try {
						writer.close();
					} catch (RuntimeException ex) {
						nestedFailure.set(ex);
					}
				}
			};
			final ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder().sinceVersion(1L).build();
			try (
				final Stream<ChangeCatalogCapture> forward =
					writer.getMutationsHistoryForward(request).onClose(closeHandler);
				final Stream<ChangeCatalogCapture> reverse =
					writer.getMutationsHistoryReversed(request).onClose(closeHandler)
			) {
				final CompletableFuture<InvalidSchemaMutationException> closing = CompletableFuture.supplyAsync(() ->
					assertRefusesChain(writer::closeNowWithProgress, "alpha.outer", "beta.middle", "alpha.plain")
				);
				try {
					nestedCloseStarted.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
					final InvalidSchemaMutationException reported = assertDoesNotThrow(
						() -> closing.get(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
						"The nested close must not wait on its own cleanup"
					);
					assertSame(refusal.get(), reported);
					final RuntimeException failure = nestedFailure.get();
					assertSame(refusal.get(), failure == null ? null : ExceptionUtils.getRootCause(failure));
					assertEquals(2, streamsClosedAtSettlement.toCompletableFuture()
						.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join());
				} finally {
					if (!closing.isDone()) {
						// Release the self-wait on a regression so the worker and engine can still shut down.
						sharedProgress.completeExceptionally(new IllegalStateException("Timed out waiting for close"));
						closing.handle((__, failure) -> null)
							.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
							.join();
					}
				}
			}
		} finally {
			releaseScheduler.complete(null);
		}
	}

	/** Restarts the catalog with a service executor whose scheduler the test can hold. */
	private void restartWithSingleServiceWorker() {
		this.evita.close();
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(this.paths)
			.server(ServerOptions.builder()
				.serviceThreadPool(ThreadPoolOptions.serviceThreadPoolBuilder()
					.minThreadCount(1)
					.maxThreadCount(1)
					.build())
				.build())
			.build();
		this.evita = new Evita(configuration, true, null, null, false);
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Parks the single service worker of {@link #restartWithSingleServiceWorker()} until the returned future completes,
	 * so tasks submitted to the service executor meanwhile, such as a deactivation, queue behind it. The caller must
	 * complete the future in a `finally`, or the worker stays parked and the engine cannot shut down; when the worker
	 * does not start in time, the future is completed here before the failure propagates.
	 *
	 * @return the future that releases the worker once completed
	 */
	@Nonnull
	private CompletableFuture<Void> holdServiceScheduler() {
		final CompletableFuture<Void> schedulerHeld = new CompletableFuture<>();
		final CompletableFuture<Void> releaseScheduler = new CompletableFuture<>();
		this.evita.getServiceExecutor().execute(() -> {
			schedulerHeld.complete(null);
			releaseScheduler.join();
		});
		try {
			schedulerHeld.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
		} catch (RuntimeException ex) {
			releaseScheduler.complete(null);
			throw ex;
		}
		return releaseScheduler;
	}

	/** Both async overloads report the updater failure even when closing its stream triggers a refused go-live. */
	@ParameterizedTest(name = "returns stage = {0}, deferred close = {1}")
	@CsvSource({"false, false", "true, false", "false, true", "true, true"})
	@Tag(SESSION)
	@Tag(STREAM)
	@DisplayName("Returns the updater failure when stream cleanup triggers a refused go-live")
	void shouldReturnUpdaterFailureWhenStreamCloseTriggersRefusedGoLive(boolean returnsStage, boolean deferredClose) {
		addMiddleReflection();
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final IllegalStateException updaterFailure = new IllegalStateException("Updater failed");
		final AtomicReference<Stream<ChangeCatalogCapture>> history = new AtomicReference<>();
		final AtomicReference<InvalidSchemaMutationException> goLiveRefusal = new AtomicReference<>();
		final AtomicReference<CommitProgress> sharedProgress = new AtomicReference<>();
		final Consumer<EvitaSessionContract> updater = session -> {
			sharedProgress.set(((EvitaInternalSessionContract) session).getCommitProgress());
			history.set(session.getMutationsHistoryForward(
				ChangeCatalogCaptureRequest.builder().sinceVersion(1L).build()
			).onClose(() -> {
				final InvalidSchemaMutationException refusal =
					assertRefusesChain(session::goLiveAndClose, "alpha.outer", "beta.middle", "alpha.plain");
				goLiveRefusal.set(refusal);
				throw refusal;
			}));
			addOuterReflection(session);
			if (deferredClose) {
				final EvitaInternalSessionContract proxy =
					(EvitaInternalSessionContract) this.evita.getSessionById(session.getId()).orElseThrow();
				assertTrue(proxy.methodIsRunning());
				assertTrue(catalog.isPublishable());
				// Run the same raw close as a registry drain before the proxy returns the updater's exception.
				proxy.executeWhenMethodIsNotRunning(() -> session.closeNow(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE));
			}
			throw updaterFailure;
		};
		try {
			final CompletionStage<?> outcome = assertDoesNotThrow(() -> returnsStage ?
				this.evita.updateCatalogAsync(TEST_CATALOG, session -> {
					updater.accept(session);
					return null;
				}, WAIT_FOR_CHANGES_VISIBLE) :
				this.evita.updateCatalogAsync(TEST_CATALOG, updater, WAIT_FOR_CHANGES_VISIBLE)
					.on(WAIT_FOR_CHANGES_VISIBLE)
			);
			final CompletionException reported = assertThrowsExactly(CompletionException.class, () ->
				outcome.toCompletableFuture().copy()
					.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join()
			);
			assertSame(updaterFailure, ExceptionUtils.getRootCause(reported));
			for (final CommitBehavior milestone : CommitBehavior.values()) {
				assertSame(updaterFailure, ExceptionUtils.getRootCause(
					sharedProgress.get().on(milestone).toCompletableFuture().exceptionNow()
				));
			}
			final Throwable barrierCause =
				assertThrowsExactly(CatalogUnpublishableException.class, catalog::assertPublishable).getCause();
			assertSame(goLiveRefusal.get(), barrierCause);
		} finally {
			// The session tracks returned streams by weak reference.
			Reference.reachabilityFence(history.get());
		}
	}

	/** Both update overloads report a failure thrown after their session has already closed. */
	@ParameterizedTest(name = "returns stage = {0}")
	@ValueSource(booleans = {false, true})
	@Tag(SESSION)
	@DisplayName("Returns the updater failure after its refused go-live has settled")
	void shouldReturnUpdaterFailureAfterRefusedGoLiveSettles(boolean returnsStage) {
		addMiddleReflection();
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final IllegalStateException updaterFailure = new IllegalStateException("Updater failed");
		final AtomicReference<InvalidSchemaMutationException> refusal = new AtomicReference<>();
		final AtomicReference<CommitProgress> shared = new AtomicReference<>();
		final Consumer<EvitaSessionContract> updater = session -> {
			shared.set(((EvitaInternalSessionContract) session).getCommitProgress());
			addOuterReflection(session);
			refusal.set(assertRefusesChain(session::goLiveAndClose, "alpha.outer", "beta.middle", "alpha.plain"));
			assertTrue(shared.get().isDone());
			throw updaterFailure;
		};
		if (returnsStage) {
			final CompletionStage<Void> result = assertDoesNotThrow(() ->
				this.evita.updateCatalogAsync(TEST_CATALOG, session -> {
					updater.accept(session);
					return null;
				}, WAIT_FOR_CHANGES_VISIBLE)
			);
			final CompletionException reported = assertThrowsExactly(
				CompletionException.class, () -> result.toCompletableFuture().join()
			);
			assertSame(updaterFailure, ExceptionUtils.getRootCause(reported));
		} else {
			final CommitProgress result = assertDoesNotThrow(() ->
				this.evita.updateCatalogAsync(TEST_CATALOG, updater, WAIT_FOR_CHANGES_VISIBLE)
			);
			for (final CommitBehavior milestone : CommitBehavior.values()) {
				assertSame(updaterFailure, ExceptionUtils.getRootCause(
					result.on(milestone).toCompletableFuture().exceptionNow()
				));
			}
		}
		assertEveryMilestoneFailsWith(refusal.get(), shared.get()::on);
		assertSame(refusal.get(), assertThrowsExactly(
			CatalogUnpublishableException.class, catalog::assertPublishable
		).getCause());
	}

	/** A listener on the first shared milestone can close again before visibility is settled. */
	@Test
	@Tag(SESSION)
	@Tag(STREAM)
	@DisplayName("An early close listener sees the same updater failure as every shared milestone")
	void shouldKeepUpdaterFailureWhenAnEarlyCloseListenerReentersClose() {
		addMiddleReflection();
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final IllegalStateException updaterFailure = new IllegalStateException("Updater failed");
		final AtomicReference<Stream<ChangeCatalogCapture>> history = new AtomicReference<>();
		final AtomicReference<InvalidSchemaMutationException> refusal = new AtomicReference<>();
		final CompletableFuture<Throwable> nestedFailure = new CompletableFuture<>();
		final AtomicReference<EvitaSessionContract> writer = new AtomicReference<>();
		try {
			final Consumer<EvitaSessionContract> updater = session -> {
				writer.set(session);
				final CommitProgress shared = ((EvitaInternalSessionContract) session).getCommitProgress();
				history.set(session.getMutationsHistoryForward(
					ChangeCatalogCaptureRequest.builder().sinceVersion(1L).build()
				).onClose(() -> {
					refusal.set(assertRefusesChain(
						session::goLiveAndClose, "alpha.outer", "beta.middle", "alpha.plain"
					));
					session.closeNow(WAIT_FOR_CONFLICT_RESOLUTION).whenComplete((__, failure) -> {
						try {
							assertSame(shared.onConflictResolved().toCompletableFuture().exceptionNow(), failure);
							assertFalse(shared.onChangesVisible().toCompletableFuture().isDone());
							final CompletableFuture<CommitVersions> nested =
								session.closeNow(WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture();
							nestedFailure.complete(nested.exceptionNow());
						} catch (Throwable ex) {
							nestedFailure.completeExceptionally(ex);
						}
					});
				}));
				addOuterReflection(session);
				throw updaterFailure;
			};
			final CommitProgress progress = this.evita.updateCatalogAsync(
				TEST_CATALOG, updater, WAIT_FOR_CHANGES_VISIBLE
			);
			final Throwable sharedFailure = progress.onConflictResolved().toCompletableFuture().exceptionNow();
			assertSame(updaterFailure, ExceptionUtils.getRootCause(sharedFailure));
			assertSame(
				sharedFailure, nestedFailure.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join()
			);
			assertEveryMilestoneFailsWith(sharedFailure, progress::on);
			assertEveryMilestoneFailsWith(sharedFailure, writer.get()::closeNow);
			assertSame(refusal.get(), assertThrowsExactly(
				CatalogUnpublishableException.class, catalog::assertPublishable
			).getCause());
		} finally {
			Reference.reachabilityFence(history.get());
		}
	}

	/** Refused go-live during cleanup reaches the caller through the chosen update API. */
	@ParameterizedTest(name = "async = {0}, returns value = {1}")
	@CsvSource({"true, false", "true, true", "false, false", "false, true"})
	@Tag(SESSION)
	@Tag(STREAM)
	@DisplayName("A successful updater observes the go-live refusal from cleanup")
	void shouldReportRefusedGoLiveDuringCleanupAfterSuccessfulUpdate(boolean async, boolean returnsValue) {
		addMiddleReflection();
		final AtomicReference<Stream<ChangeCatalogCapture>> history = new AtomicReference<>();
		final AtomicReference<InvalidSchemaMutationException> refusal = new AtomicReference<>();
		final Consumer<EvitaSessionContract> consumer = session -> {
			history.set(session.getMutationsHistoryForward(
				ChangeCatalogCaptureRequest.builder().sinceVersion(1L).build()
			).onClose(() -> {
				final InvalidSchemaMutationException failure =
					assertRefusesChain(session::goLiveAndClose, "alpha.outer", "beta.middle", "alpha.plain");
				refusal.set(failure);
				throw failure;
			}));
			addOuterReflection(session);
		};
		final Function<EvitaSessionContract, String> function = session -> {
			consumer.accept(session);
			return "updated";
		};
		try {
			if (async) {
				final CompletionStage<?> outcome = assertDoesNotThrow(
					() -> returnsValue ?
						this.evita.updateCatalogAsync(TEST_CATALOG, function, WAIT_FOR_CHANGES_VISIBLE) :
						this.evita.updateCatalogAsync(TEST_CATALOG, consumer, WAIT_FOR_CHANGES_VISIBLE)
							.on(WAIT_FOR_CHANGES_VISIBLE),
					"The async update must return an outcome"
				);
				final CompletionException reported = assertThrowsExactly(CompletionException.class, () ->
					outcome.toCompletableFuture().copy()
						.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join()
				);
				assertSame(refusal.get(), ExceptionUtils.getRootCause(reported));
			} else {
				final InvalidSchemaMutationException reported = assertThrowsExactly(
					InvalidSchemaMutationException.class, () -> {
						if (returnsValue) {
							this.evita.updateCatalog(TEST_CATALOG, function, WAIT_FOR_CHANGES_VISIBLE);
						} else {
							this.evita.updateCatalog(TEST_CATALOG, consumer, WAIT_FOR_CHANGES_VISIBLE);
						}
					}
				);
				assertSame(refusal.get(), reported);
			}
		} finally {
			Reference.reachabilityFence(history.get());
		}
	}

	/** The source can be declared after the dependent within the same schema update session. */
	@Test
	@DisplayName("Refuses a pending reflection once its source becomes a reflection")
	void shouldRefusePendingReflectionWhenSourceBecomesReflected() {
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			addOuterReflection(session);
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReflectedReferenceToEntity("middle", "alpha", "plain", it -> it.withAttributesInherited())
				.updateVia(session);
			// A reflected source does not notify its own dependents. Editing the pending declaration binds it.
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				"alpha", new ModifyReferenceSchemaDescriptionMutation("outer", "Resolve the pending source")
			));
		}), "alpha.outer", "beta.middle", "alpha.plain");

		reopenCatalog();
		assertSchemasUnchanged(before);
	}

	/** Renaming into a vacated name can make an already bound reflection point to a reflected source. */
	@Test
	@DisplayName("Refuses renaming a reflection into another reflection's source name")
	void shouldRefuseRenamingReflectionIntoSourceName() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReferenceToEntity("other", "alpha", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.updateVia(session);
			session.getEntitySchemaOrThrowException("alpha").openForWrite()
				.withReflectedReferenceToEntity("outer", "beta", "other", it -> it.withAttributesInherited())
				.updateVia(session);
			session.goLiveAndClose();
		});
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				"beta", new RemoveReferenceSchemaMutation("other"),
				new ModifyReferenceSchemaNameMutation("middle", "other")
			));
		}), "alpha.outer", "beta.other", "alpha.plain");

		assertSchemasUnchanged(before);
	}

	/** Replacing the source collection can make the same source name resolve to a reflected reference. */
	@Test
	@DisplayName("Refuses replacing a collection with one whose matching source is reflected")
	void shouldRefuseReplacingCollectionWithReflectedSource() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("gamma").updateVia(session);
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReferenceToEntity("alternate", "gamma", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.updateVia(session);
			session.getEntitySchemaOrThrowException("gamma").openForWrite()
				.withReflectedReferenceToEntity("plain", "beta", "alternate", it -> it.withAttributesInherited())
				.updateVia(session);
			session.goLiveAndClose();
		});
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, session -> {
			assertTrue(session.replaceCollection("alpha", "gamma"));
			// Reusing the vacated name replaces the old schema still present in the catalog schema index.
			session.defineEntitySchema("gamma").updateVia(session);
		}), "beta.middle", "alpha.plain", "beta.alternate");

		assertSchemasUnchanged(before);
	}

	/** Concurrent updates that would create a chain together must conflict before WAL admission. */
	@Test
	@DisplayName("Refuses a concurrent change of a newly reflected source")
	void shouldRefuseConcurrentChangeOfNewlyReflectedSource() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReferenceToEntity("middle", "alpha", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.updateVia(session);
			session.goLiveAndClose();
		});
		final EntitySchemaContract alphaBefore = readSchemas().get("alpha");

		assertThrowsExactly(ConflictingCatalogMutationException.class, () -> {
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				addOuterReflection(session);
				CompletableFuture.runAsync(() -> this.evita.updateCatalog(TEST_CATALOG, concurrent -> {
					concurrent.updateEntitySchema(new ModifyEntitySchemaMutation(
						"beta", new RemoveReferenceSchemaMutation("middle"),
						new CreateReflectedReferenceSchemaMutation(
							"middle", null, null, null, "alpha", "plain", null,
							AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
						)
					));
				})).orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
			});
		});

		final Map<String, EntitySchemaContract> schemas = readSchemas();
		assertSchemaUnchanged(alphaBefore, schemas.get("alpha"));
		assertTrue(
			schemas.get("beta").getReference("middle").orElseThrow() instanceof ReflectedReferenceSchemaContract
		);
	}

	/**
	 * Source data writes and reflection creation can commit regardless of which transaction reaches the WAL first.
	 *
	 * @param schemaCommitsFirst whether to commit reflection creation while the product writer is still open
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("Commits a product write concurrent with creating its category reflection")
	void shouldAllowSourceEntityWriteDuringReflectionCreation(boolean schemaCommitsFirst) {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema("category").updateVia(session);
			session.defineEntitySchema("product")
				.withReferenceToEntity(
					"categories", "category", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering()
				)
				.updateVia(session);
			session.goLiveAndClose();
		});

		if (schemaCommitsFirst) {
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity("product", 1).upsertVia(session);
				CompletableFuture.runAsync(() -> this.evita.updateCatalog(TEST_CATALOG, this::addProductReflection))
					.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
			});
		} else {
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				addProductReflection(session);
				CompletableFuture.runAsync(() -> this.evita.updateCatalog(TEST_CATALOG, concurrent -> {
					concurrent.createNewEntity("product", 1).upsertVia(concurrent);
				})).orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
			});
		}

		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertTrue(session.getEntity("product", 1).isPresent());
			assertTrue(session.getEntitySchemaOrThrowException("category").getReference("products").isPresent());
		});
	}

	/** A source rename conflicts through its collection key, which contains the schema key the creation emits. */
	@Test
	@DisplayName("Refuses creation concurrent with renaming a reflection into its source name")
	void shouldRefuseConcurrentRenameIntoNewlyReflectedSourceName() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReferenceToEntity("other", "alpha", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.updateVia(session);
			session.goLiveAndClose();
		});
		final EntitySchemaContract alphaBefore = readSchemas().get("alpha");

		assertThrowsExactly(ConflictingCatalogMutationException.class, () -> {
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.getEntitySchemaOrThrowException("alpha").openForWrite()
					.withReflectedReferenceToEntity("outer", "beta", "other", it -> it.withAttributesInherited())
					.updateVia(session);
				CompletableFuture.runAsync(() -> this.evita.updateCatalog(TEST_CATALOG, concurrent -> {
					concurrent.updateEntitySchema(new ModifyEntitySchemaMutation(
						"beta", new RemoveReferenceSchemaMutation("other"),
						new ModifyReferenceSchemaNameMutation("middle", "other")
					));
				})).orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
			});
		});

		final Map<String, EntitySchemaContract> schemas = readSchemas();
		assertSchemaUnchanged(alphaBefore, schemas.get("alpha"));
		assertTrue(
			schemas.get("beta").getReference("other").orElseThrow() instanceof ReflectedReferenceSchemaContract
		);
	}

	/** Adds a reflection of the concurrent writer's plain reference. */
	private void addProductReflection(@Nonnull EvitaSessionContract session) {
		session.getEntitySchemaOrThrowException("category").openForWrite()
			.withReflectedReferenceToEntity("products", "product", "categories", it -> it.withAttributesInherited())
			.updateVia(session);
	}

	/** Plain sources can support independent reflections, including within their own collection. */
	@Test
	@DisplayName("Allows reflections of two plain references and recreating a reflection in the same session")
	void shouldAllowPlainSourceReflectionsAndRecreation() {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReferenceToEntity("relatedBeta", "beta", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.withReflectedReferenceToEntity("back", "beta", "relatedBeta", it -> it.withAttributesInherited())
				.updateVia(session);
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withoutReferenceTo("middle")
				.withReflectedReferenceToEntity("middle", "alpha", "plain", it -> it.withDescription("Recreated"))
				.updateVia(session);
		});

		final EntitySchemaContract beta = readSchemas().get("beta");
		assertTrue(beta.getReference("back").orElseThrow() instanceof ReflectedReferenceSchemaContract);
		assertEquals("Recreated", beta.getReference("middle").orElseThrow().getDescription());
	}

	/**
	 * Writes a legacy chain through the storage fixture and verifies that it can still serve queries and writes.
	 *
	 * @param live whether to take the legacy catalog live before rewriting its stored schema
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("Loads a stored chain and allows an unrelated schema update")
	void shouldLoadStoredChainAndAllowUnrelatedSchemaUpdate(boolean live) {
		openStoredChain(live);
		assertStoredChainQueryable("outer");
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("alpha").openForWrite()
				.withDescription("An unrelated change")
				.updateVia(session);
		});
		reopenCatalog();
		assertEquals("An unrelated change", readSchemas().get("alpha").getDescription());
		assertStoredChainQueryable("outer");
	}

	/**
	 * Verifies that changing the outer name preserves the stored chain and permits its removal.
	 *
	 * @param live whether the stored chain is in a live catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("Renames and removes a stored reflection chain")
	void shouldRenameAndRemoveStoredChain(boolean live) {
		openStoredChain(live);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				"alpha", new ModifyReferenceSchemaNameMutation("outer", "renamedOuter")
			));
		});
		reopenCatalog();
		assertTrue(readSchemas().get("alpha").getReference("outer").isEmpty());
		assertStoredChainQueryable("renamedOuter");

		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				"alpha", new RemoveReferenceSchemaMutation("renamedOuter")
			));
		});
		reopenCatalog();
		assertTrue(readSchemas().get("alpha").getReference("renamedOuter").isEmpty());
		assertTrue(readSchemas().get("beta").getReference("middle").isPresent());
	}

	/**
	 * A warm-up publication that drops a stored chain replaces the baseline the chain checks compare against, so
	 * re-adding the chain is refused at once, without a reload.
	 */
	@Test
	@DisplayName("Refuses re-adding a stored chain that a warm-up publication removed")
	void shouldRefuseReAddingStoredChainRemovedByWarmUpPublication() {
		openStoredChain(false);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(new ModifyEntitySchemaMutation(
				"alpha", new RemoveReferenceSchemaMutation("outer")
			));
		});
		final Map<String, EntitySchemaContract> before = readSchemas();

		assertRefusesChain(() -> this.evita.updateCatalog(TEST_CATALOG, this::addOuterReflection),
			"alpha.outer", "beta.middle", "alpha.plain");

		reopenCatalog();
		assertSchemasUnchanged(before);
	}

	/** With an earlier close flush still pending, a later writer cannot grandfather its own new chain. */
	@Test
	@DisplayName("Refuses a chain added while the previous warm-up session's flush waits to publish")
	void shouldRefuseChainAddedBeforePreviousWarmUpFlushPublishes() throws ReflectiveOperationException {
		addMiddleReflection();
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths)
			.server(ServerOptions.builder()
				.transactionThreadPool(ThreadPoolOptions.transactionThreadPoolBuilder()
					.minThreadCount(2)
					.maxThreadCount(2)
					.queueSize(8)
					.build())
				.build())
			.build());
		this.evita.waitUntilFullyInitialized();

		final Catalog catalog = assertInstanceOf(
			Catalog.class, this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow()
		);
		final Field lockField = Catalog.class.getDeclaredField("warmUpPublicationLock");
		lockField.setAccessible(true);
		final ReentrantLock publicationLock = (ReentrantLock) lockField.get(catalog);
		final InvalidSchemaMutationException failedUpdate = new InvalidSchemaMutationException("End the first writer");
		final CompletableFuture<Void> releaseFlushWorkers = new CompletableFuture<>();
		final CompletableFuture<Void> firstWorkerHeld = new CompletableFuture<>();
		final CompletableFuture<Void> secondWorkerHeld = new CompletableFuture<>();
		final Consumer<EvitaSessionContract> firstUpdate = session -> {
			session.getEntitySchemaOrThrowException("alpha").openForWrite()
				.withDescription("Published by the first writer")
				.updateVia(session);
			// Queue the close flush behind both workers so its combine step cannot run inline in close.
			for (final CompletableFuture<Void> workerHeld : List.of(firstWorkerHeld, secondWorkerHeld)) {
				this.evita.getTransactionExecutor().execute(() -> {
					workerHeld.complete(null);
					releaseFlushWorkers.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
				});
			}
			CompletableFuture.allOf(firstWorkerHeld, secondWorkerHeld)
				.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
			throw failedUpdate;
		};
		final CompletableFuture<Void> spareWorkerHeld = new CompletableFuture<>();
		final CompletableFuture<Void> releaseSpareWorker = new CompletableFuture<>();
		final CompletableFuture<Void> publicationDrained = new CompletableFuture<>();
		final CommitProgress firstProgress;
		try {
			publicationLock.lock();
			try {
				// The refused updater's close still flushes its valid prior edit; that flush waits for the lock.
				firstProgress = this.evita.updateCatalogAsync(TEST_CATALOG, firstUpdate);
				// Stage the declaration in the schema index while the workers are parked, as a schema update made
				// during that flush would. A real warm-up schema update writes its schema part eagerly, which the
				// first collection flush could also pick up.
				catalog.entitySchemaUpdated(catalog.getEntitySchema("alpha").orElseThrow()
					.openForWrite()
					.withReflectedReferenceToEntity("outer", "beta", "middle", it -> it.withAttributesInherited())
					.toInstance());
				releaseFlushWorkers.complete(null);
				final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CONCURRENT_UPDATE_TIMEOUT_SECONDS);
				while (!publicationLock.hasQueuedThreads()) {
					assertTrue(System.nanoTime() < deadline, "the first close flush never queued for publication");
					LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
				}

				// Keep the spare worker parked, so the marker can only run after the first flush's combine step.
				this.evita.getTransactionExecutor().execute(() -> {
					spareWorkerHeld.complete(null);
					releaseSpareWorker.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
				});
				spareWorkerHeld.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
				this.evita.getTransactionExecutor().execute(() -> publicationDrained.complete(null));
			} finally {
				publicationLock.unlock();
			}
			publicationDrained.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
		} finally {
			releaseFlushWorkers.complete(null);
			releaseSpareWorker.complete(null);
		}

		final CompletionException refusal = assertThrowsExactly(
			CompletionException.class,
			() -> firstProgress.onChangesVisible().toCompletableFuture()
				.orTimeout(CONCURRENT_UPDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
				.join()
		);
		assertSame(failedUpdate, refusal.getCause());
		assertTrue(catalog.isPublishable(), "the first writer's flush must leave the catalog publishable");
		final EvitaSessionContract nextWriter = this.evita.createReadWriteSession(TEST_CATALOG);
		assertRefusesChain(nextWriter::close, "alpha.outer", "beta.middle", "alpha.plain");

		reopenCatalog();
		final EntitySchemaContract published = readSchemas().get("alpha");
		assertEquals("Published by the first writer", published.getDescription());
		assertTrue(published.getReference("outer").isEmpty());
	}

	/** Replays an unrelated schema mutation from a WAL tail above the stored chain's bootstrap. */
	@Test
	@DisplayName("Replays an unrelated WAL schema update over a stored chain at start-up")
	void shouldReplayUnrelatedSchemaUpdateOverStoredChain() {
		openStoredChain(true);
		final CatalogSchemaContract catalogSchema = this.evita.queryCatalog(
			TEST_CATALOG, EvitaSessionContract::getCatalogSchema
		);
		final Map<String, EntitySchemaContract> schemas = readSchemas();
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(this.paths).build();
		this.evita.close();

		final long appendedVersion = withOfflineCatalog(configuration, TEST_CATALOG, service -> {
			final long version = service.getLastCatalogVersion();
			assertEquals(version, service.getLastCatalogVersionInMutationStream());
			final UUID transactionId = UUID.randomUUID();
			final IsolatedWalPersistenceService tail = service.createIsolatedWalPersistenceService(
				transactionId, catalogSchema, schemas::get
			);
			tail.write(version, new ModifyEntitySchemaMutation(
				"alpha", new ModifyEntitySchemaDescriptionMutation("Replayed change")
			));
			service.appendWalAndDiscardDeferringSync(
				version,
				new TransactionMutation(
					transactionId, version + 1, tail.getMutationCount(), tail.getMutationSizeInBytes(),
					OffsetDateTime.now()
				),
				tail.getWalReference()
			);
			service.syncWal();
			return version + 1;
		});
		assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < appendedVersion);

		this.evita = new Evita(configuration);
		this.evita.waitUntilFullyInitialized();
		assertEquals("Replayed change", readSchemas().get("alpha").getDescription());
		assertStoredChainQueryable("outer");
	}

	/**
	 * Publishes a legacy chain through the offline storage fixture, then reopens it.
	 *
	 * @param live whether to take the catalog live and seed its WAL before rewriting its stored schema
	 */
	private void openStoredChain(boolean live) {
		addMiddleReflection();
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("alpha").openForWrite()
				.withReferenceToEntity("outer", "beta", Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
				.updateVia(session);
			session.upsertEntity(session.createNewEntity("alpha", 1));
			if (live) {
				session.goLiveAndClose();
			}
		});
		if (live) {
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity("beta", 1).upsertVia(session);
			});
		}
		this.evita.close();
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(this.paths).build();
		rewriteEntitySchema(configuration, TEST_CATALOG, "alpha", schema -> schema.withReplacedReferenceSchema(
			// This is the same declaration the raw mutation creates before binding. Bindings are rebuilt on load.
			new CreateReflectedReferenceSchemaMutation(
				"outer", null, null, null, "beta", "middle", null,
				AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
			).mutate(schema, null)
		));
		this.evita = new Evita(configuration);
		this.evita.waitUntilFullyInitialized();
	}

	/** Verifies that the stored outer reflection inherits indexing and can be requested by a query. */
	private void assertStoredChainQueryable(@Nonnull String outer) {
		this.evita.queryCatalog(TEST_CATALOG, session -> {
			assertTrue(
				session.getEntitySchemaOrThrowException("alpha").getReference(outer)
					.orElseThrow().isIndexedInScope(Scope.LIVE)
			);
			final SealedEntity entity = session.queryList(
				query(collection("alpha"), require(entityFetch(referenceContent(outer)))), SealedEntity.class
			).getFirst();
			assertEquals(1, entity.getPrimaryKey());
			assertTrue(entity.getReferences(outer).isEmpty());
			return null;
		});
	}

	/** Adds the first reflection, leaving the catalog with a legal plain/reflected pair. */
	private void addMiddleReflection() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException("beta").openForWrite()
				.withReflectedReferenceToEntity("middle", "alpha", "plain", it -> it.withAttributesInherited())
				.updateVia(session);
		});
	}

	/**
	 * Declares two new collections with the same legal plain/reflected pair the fixture builds for `alpha` and `beta`.
	 *
	 * @param session the session that declares them
	 * @param owner the collection holding the plain reference
	 * @param source the collection holding the reflection of the plain reference
	 */
	private static void addReflectedPair(
		@Nonnull EvitaSessionContract session, @Nonnull String owner, @Nonnull String source
	) {
		session.defineEntitySchema(source).updateVia(session);
		session.defineEntitySchema(owner)
			.withReferenceToEntity("plain", source, Cardinality.ZERO_OR_MORE, it -> it.indexedForFiltering())
			.updateVia(session);
		session.getEntitySchemaOrThrowException(source).openForWrite()
			.withReflectedReferenceToEntity("middle", owner, "plain", it -> it.withAttributesInherited())
			.updateVia(session);
	}

	/** Declares the outer reflection of the example chain. */
	private void addOuterReflection(@Nonnull EvitaSessionContract session) {
		addPairOuterReflection(session, "alpha", "beta");
	}

	/**
	 * Declares the outer reflection of the chain a reflected pair forms.
	 *
	 * @param session the session that declares it
	 * @param owner the collection holding the plain reference, which receives the outer reflection
	 * @param source the collection holding the reflection the outer reflection reflects
	 */
	private static void addPairOuterReflection(
		@Nonnull EvitaSessionContract session, @Nonnull String owner, @Nonnull String source
	) {
		session.getEntitySchemaOrThrowException(owner).openForWrite()
			.withReflectedReferenceToEntity("outer", source, "middle", it -> it.withAttributesInherited())
			.updateVia(session);
	}

	/** Asserts the exact schema exception and checks that it identifies every link. */
	@Nonnull
	private InvalidSchemaMutationException assertRefusesChain(
		@Nonnull Runnable update, @Nonnull String outer, @Nonnull String middle, @Nonnull String plain
	) {
		final InvalidSchemaMutationException exception = assertThrowsExactly(
			InvalidSchemaMutationException.class, update::run
		);
		assertEquals(
			"Reflected reference `" + outer + "` cannot reflect `" + middle +
				"`, which itself reflects `" + plain + "`.",
			exception.getMessage()
		);
		return exception;
	}

	/** Asserts that the stage of every commit milestone has already failed with the same `expected` instance. */
	private static void assertEveryMilestoneFailsWith(
		@Nonnull Throwable expected, @Nonnull Function<CommitBehavior, CompletionStage<?>> milestone
	) {
		for (final CommitBehavior commitBehavior : CommitBehavior.values()) {
			assertSame(expected, milestone.apply(commitBehavior).toCompletableFuture().exceptionNow());
		}
	}

	/** Compares collection membership, schema versions and reference declarations after a refusal. */
	private void assertSchemasUnchanged(@Nonnull Map<String, EntitySchemaContract> before) {
		final Map<String, EntitySchemaContract> after = readSchemas();
		assertEquals(before.keySet(), after.keySet());
		before.forEach((name, schema) -> assertSchemaUnchanged(schema, after.get(name)));
	}

	/**
	 * Compares the schema version and the reference declarations of one collection after a refusal.
	 *
	 * @param before the schema read before the refused update
	 * @param after the schema read after it
	 */
	private static void assertSchemaUnchanged(
		@Nonnull EntitySchemaContract before, @Nonnull EntitySchemaContract after
	) {
		assertEquals(before, after, before.getName());
		assertEquals(before.getReferences(), after.getReferences(), before.getName());
	}

	/** Reads all published schemas through a fresh session. */
	@Nonnull
	private Map<String, EntitySchemaContract> readSchemas() {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getAllEntityTypes().stream().collect(Collectors.toMap(
				it -> it, session::getEntitySchemaOrThrowException
			));
		});
	}

	/** Reopens the last published state, including when a warm-up refusal deactivated the catalog. */
	private void reopenCatalog() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
		activateIfDeactivated(this.evita, TEST_CATALOG);
	}
}
