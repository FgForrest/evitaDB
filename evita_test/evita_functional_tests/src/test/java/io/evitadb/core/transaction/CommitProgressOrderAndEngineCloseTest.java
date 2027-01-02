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

package io.evitadb.core.transaction;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.SessionTraits.SessionFlags;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.exception.TransactionTimedOutException;
import io.evitadb.api.observability.trace.DefaultTracingContext;
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.mutation.EngineMutation;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.ModifyCatalogSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.engine.ExpandedEngineState;
import io.evitadb.core.engine.ExpandedEngineState.CatalogSwapOutcome;
import io.evitadb.core.transaction.stage.TrunkIncorporationTransactionStage;
import io.evitadb.core.transaction.stage.TrunkIncorporationTransactionStage.TrunkIncorporationTransactionTask;
import io.evitadb.index.mutation.local.MissingHistogramValueBehavior;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.NamingConvention;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives a real engine through the moments where a commit's progress record meets the engine's own lifecycle: a
 * slow session hook at the WAL milestone,
 * two incarnations of one catalog publishing schema rounds across a reload, and a
 * schema round whose notification was submitted just before the engine closes.
 *
 * The pipeline is held at its real milestones - session termination hooks, the live-view callback of a catalog
 * attached by the test, and log statements of the pipeline - so the tests do not depend on timing. The one
 * exception is a short negative wait in the reload test, explained where it is used.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Commit progress order and engine close")
@Tag(ENGINE)
@Tag(TRANSACTION)
@Isolated
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class CommitProgressOrderAndEngineCloseTest implements EvitaTestSupport {

	/** Catalog attached by the test with a gated live-view callback. */
	private static final String SOURCE = "orderSource";
	/** Entity schema created by the round the WAL drainer publishes. */
	private static final String DRAINED_ENTITY = "DrainedEntity";
	/** Entity schema created by the first round of a reactivated catalog. */
	private static final String SUCCESSOR_ENTITY = "AfterActivation";
	/** Entity schema created by the round published just before the engine closes. */
	private static final String PUBLISHED_ENTITY = "PublishedEntity";
	/** Number of transaction workers, which also serve as the engine executor. */
	private static final int TRANSACTION_WORKERS = 4;
	/** Deadline that bounds every positive fixture wait. */
	private static final long WAIT_SECONDS = 30L;
	/** Negative wait during which a successor must not overtake a held predecessor; see the reload test. */
	private static final long SUCCESSOR_WINDOW_MILLIS = 1000L;

	/** Holds the WAL session hook of the schema writer. */
	private final CountDownLatch releaseSchemaWal = new CountDownLatch(1);
	/** Signals that the schema round is durable and its WAL session hook is running. */
	private final CountDownLatch schemaWalReached = new CountDownLatch(1);
	/** Signals that a publisher advanced the live marker of a schema round. */
	private final CountDownLatch schemaPublished = new CountDownLatch(1);
	/** Lets a publisher leave the live-view callback of a schema round. */
	private final CountDownLatch releaseSchemaPublication = new CountDownLatch(1);

	/** Unique paths for the engine's persistence. */
	private TestPaths paths;
	/** Engine with real request, transaction and service executors. */
	private Evita evita;
	/** Session whose WAL hook holds the schema round. */
	private volatile UUID schemaWriter;

	/**
	 * Starts an engine with a fixed transaction pool and exactly one service worker.
	 *
	 * @throws IOException if the test storage directory cannot be created
	 */
	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(getClass().getSimpleName());
		Files.createDirectories(this.paths.storage());
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(ServerOptions.builder().transactionThreadPool(
					ThreadPoolOptions.transactionThreadPoolBuilder()
						.minThreadCount(TRANSACTION_WORKERS).maxThreadCount(TRANSACTION_WORKERS).build()
				).serviceThreadPool(
					ThreadPoolOptions.serviceThreadPoolBuilder().minThreadCount(1).maxThreadCount(1).build()
				).build())
				.build(),
			true, null, this::sessionTerminated, false
		);
		this.evita.waitUntilFullyInitialized();
	}

	/** Releases every held milestone, then closes the engine and removes its storage. */
	@AfterEach
	void tearDown() {
		this.releaseSchemaWal.countDown();
		this.releaseSchemaPublication.countDown();
		try {
			if (this.evita != null) {
				this.evita.close();
			}
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * Holds the retired publisher after its live marker, reactivates the catalog, lets the successor publish, and then
	 * reads both schema records of the catalog from the engine WAL.
	 *
	 * @throws Exception if activation, the commit or reading the WAL cannot finish
	 */
	@Test
	@DisplayName("should keep the engine WAL order of one catalog's schema rounds across deactivation and reactivation")
	void shouldKeepSchemaWalOrderAcrossDeactivationAndReactivation() throws Exception {
		final TransactionManager old = createCatalog(SOURCE);
		final long start = this.evita.getEngineState().version() + 1;
		final CatalogFolderId folder = this.evita.getEngineState().boundFolderIdFor(SOURCE);
		startSchemaDrain(SOURCE, old);
		final CompletableFuture<CommitVersions> successor;
		try {
			this.evita.deactivateCatalog(SOURCE);
			this.evita.activateCatalog(SOURCE);
			final Catalog reloaded = (Catalog) this.evita.getCatalogInstance(SOURCE).orElseThrow();
			assertNotSame(old, reloaded.getTransactionManager());
			assertEquals(folder, this.evita.getEngineState().boundFolderIdFor(SOURCE));
			final EvitaSessionContract session = this.evita.createSession(
				new SessionTraits(SOURCE, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, SessionFlags.READ_WRITE)
			);
			session.defineEntitySchema(SUCCESSOR_ENTITY).updateVia(session);
			final CommitProgress commit = session.closeNowWithProgress();
			awaitWal(commit);
			successor = commit.onChangesVisible().toCompletableFuture();
			try {
				// Negative wait: the successor must not finish while its predecessor is held. A build that does not
				// order the two writes the successor's engine record within this window, so the order check below
				// fails deterministically; on a loaded machine it may instead lose the race after the release.
				successor.get(SUCCESSOR_WINDOW_MILLIS, TimeUnit.MILLISECONDS);
			} catch (final TimeoutException expectedWhilePredecessorIsHeld) {
				// the successor waits for the retired publisher's engine record
			}
		} finally {
			this.releaseSchemaPublication.countDown();
			this.releaseSchemaWal.countDown();
		}
		successor.get(WAIT_SECONDS, TimeUnit.SECONDS);
		// the retired publisher runs on the only service worker, so a task queued behind it runs once it has finished
		this.evita.getServiceExecutor().submit(() -> {}).get(WAIT_SECONDS, TimeUnit.SECONDS);
		try (final Stream<EngineMutation<?>> wal = this.evita.getCommittedMutationStream(start)) {
			final List<String> records = wal.filter(ModifyCatalogSchemaMutation.class::isInstance)
				.map(Object::toString)
				.toList();
			assertEquals(2, records.size(), records.toString());
			assertTrue(records.getFirst().contains(DRAINED_ENTITY), records.toString());
			assertTrue(records.getLast().contains(SUCCESSOR_ENTITY), records.toString());
		}
	}

	/**
	 * Closes the engine after a schema round was published and its notification written to the engine WAL, while the
	 * trunk task that published it has not yet finished.
	 *
	 * @throws Exception if the commit or the shutdown cannot finish
	 */
	@Test
	@DisplayName("should report a submitted schema round as visible when the engine closes before its trunk task ends")
	void shouldKeepSubmittedSchemaVisibleDuringEngineClose() throws Exception {
		createCatalog(SOURCE);
		this.releaseSchemaPublication.countDown();
		final CountDownLatch propagated = new CountDownLatch(1);
		final CountDownLatch resume = new CountDownLatch(1);
		final CountDownLatch terminated = new CountDownLatch(1);
		try (
			final AutoCloseable trunkHeld = pauseLog(
				TrunkIncorporationTransactionStage.class,
				"Snapshot propagating task for catalog `" + SOURCE + "` completed",
				propagated, resume
			);
			final AutoCloseable catalogTerminated = onLog(
				Catalog.class, "Catalog " + SOURCE + " successfully terminated", terminated::countDown
			)
		) {
			final EvitaSessionContract writer = this.evita.createSession(
				new SessionTraits(SOURCE, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, SessionFlags.READ_WRITE)
			);
			writer.defineEntitySchema(PUBLISHED_ENTITY).updateVia(writer);
			final CommitProgress progress = writer.closeNowWithProgress();
			final CommitVersions versions = awaitWal(progress);
			await(propagated);
			try (final Stream<EngineMutation<?>> wal = this.evita.getCommittedMutationStream(1)) {
				assertTrue(wal.anyMatch(record -> record instanceof ModifyCatalogSchemaMutation &&
					record.toString().contains(PUBLISHED_ENTITY)));
			}
			final CompletableFuture<Void> closed = CompletableFuture.runAsync(this.evita::close);
			try {
				// the catalog logs its termination after its transaction manager settled every record it held
				await(terminated);
			} finally {
				resume.countDown();
			}
			closed.get(WAIT_SECONDS, TimeUnit.SECONDS);
			assertEquals(versions, assertDoesNotThrow(
				() -> progress.onChangesVisible().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS)
			));
		} finally {
			resume.countDown();
		}
	}

	/**
	 * Attaches a real catalog with a gated live-view callback to the engine's catalog binding.
	 *
	 * @param name catalog name
	 * @return the catalog's commit pipeline
	 */
	@Nonnull
	private TransactionManager createCatalog(@Nonnull String name) {
		final Catalog warmUp = new Catalog(
			CatalogSchema._internalBuild(name, NamingConvention.generate(name), null, Set.of(),
				EmptyEntitySchemaAccessor.INSTANCE),
			NoCacheSupervisor.INSTANCE, this.evita, this.evita.getProxyFactory(),
			this.evita.management().exportService(), this.evita.management().fileManagementService(),
			this::publish, DefaultTracingContext.INSTANCE, MissingHistogramValueBehavior.REFUSE
		);
		warmUp.updateSchema(this.evita, null, new CreateEntitySchemaMutation(Entities.PRODUCT));
		final Catalog alive = warmUp.goLive();
		this.evita.setNextEngineState(
			ExpandedEngineState.builder(this.evita.getEngineState())
				.withCatalog(alive, this.evita.getCatalogFolderContext().folderIdForBinding(name))
				.build()
		);
		alive.notifyCatalogPresentInLiveView();
		return alive.getTransactionManager();
	}

	/**
	 * Installs the snapshot in the live view and, for a schema round, holds the publisher after its live marker.
	 *
	 * @param snapshot finalized snapshot
	 */
	private void publish(@Nonnull Catalog snapshot) {
		final CatalogSwapOutcome outcome = this.evita.getEngineState().replaceCatalogReference(snapshot);
		assertNotEquals(CatalogSwapOutcome.SKIPPED, outcome);
		snapshot.notifyCatalogPresentInLiveView();
		if (outcome == CatalogSwapOutcome.INSTALLED_SCHEMA_ADVANCED) {
			this.evita.notifyCatalogSchemaUpdated(snapshot.getName(), snapshot.getSchema().version());
			this.schemaPublished.countDown();
			await(this.releaseSchemaPublication);
		}
	}

	/**
	 * Writes a schema round, holds it in its WAL session hook and wakes the WAL drainer exactly as a failed trunk task
	 * does, so the drainer publishes the round and stops after its live marker.
	 *
	 * @param name catalog whose schema changes
	 * @param manager transaction manager that owns its WAL
	 * @return schema commit progress
	 */
	@Nonnull
	private CommitProgress startSchemaDrain(@Nonnull String name, @Nonnull TransactionManager manager) {
		final EvitaSessionContract session = this.evita.createSession(
			new SessionTraits(name, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, SessionFlags.READ_WRITE)
		);
		this.schemaWriter = session.getId();
		session.defineEntitySchema(DRAINED_ENTITY).updateVia(session);
		final CommitProgress commit = session.closeNowWithProgress();
		await(this.schemaWalReached);
		manager.retryTransactionProcessing(
			new TrunkIncorporationTransactionTask(
				name, manager.getLastDurableCatalogVersion(), 0, UUID.randomUUID(), new CommitProgressRecord()
			),
			new TransactionTimedOutException("Send the schema round to WAL recovery")
		);
		await(this.schemaPublished);
		return commit;
	}

	/**
	 * Uses the session termination hooks of the engine as the test's synchronization points.
	 *
	 * @param session terminating session
	 */
	private void sessionTerminated(@Nonnull EvitaSessionContract session) {
		final UUID id = session.getId();
		if (id.equals(this.schemaWriter)) {
			this.schemaWalReached.countDown();
			await(this.releaseSchemaWal);
		}
	}

	/**
	 * Pauses the thread that logs a particular production milestone.
	 *
	 * @param type class that reports the milestone
	 * @param prefix message prefix to match
	 * @param reached signals arrival at the milestone
	 * @param resume releases the logging thread
	 * @return handle that restores the previous logging configuration
	 */
	@Nonnull
	private static AutoCloseable pauseLog(
		@Nonnull Class<?> type, @Nonnull String prefix, @Nonnull CountDownLatch reached, @Nonnull CountDownLatch resume
	) {
		return onLog(type, prefix, () -> {
			reached.countDown();
			await(resume);
		});
	}

	/**
	 * Runs an action on the thread that logs a particular production milestone.
	 *
	 * @param type class that reports the milestone
	 * @param prefix message prefix to match
	 * @param action action run on the logging thread
	 * @return handle that restores the previous logging configuration
	 */
	@Nonnull
	private static AutoCloseable onLog(@Nonnull Class<?> type, @Nonnull String prefix, @Nonnull Runnable action) {
		final Logger logger = (Logger) LoggerFactory.getLogger(type);
		final Level level = logger.getLevel();
		final UnsynchronizedAppenderBase<ILoggingEvent> watch = new UnsynchronizedAppenderBase<>() {
			/** @param event log event emitted by the pipeline */
			@Override
			protected void append(ILoggingEvent event) {
				if (event.getFormattedMessage().startsWith(prefix)) {
					action.run();
				}
			}
		};
		watch.start();
		logger.addAppender(watch);
		logger.setLevel(Level.DEBUG);
		return () -> {
			logger.detachAppender(watch);
			logger.setLevel(level);
			watch.stop();
		};
	}

	/**
	 * Waits for the acknowledged catalog and schema versions.
	 *
	 * @param progress commit progress
	 * @return acknowledged versions
	 * @throws Exception if WAL durability cannot be observed
	 */
	@Nonnull
	private static CommitVersions awaitWal(@Nonnull CommitProgress progress) throws Exception {
		return progress.onWalAppended().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
	}

	/**
	 * Awaits a fixture gate with a bounded failure deadline.
	 *
	 * @param latch gate that must open
	 */
	private static void await(@Nonnull CountDownLatch latch) {
		try {
			assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS), "Expected the pipeline gate to open");
		} catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}
}
