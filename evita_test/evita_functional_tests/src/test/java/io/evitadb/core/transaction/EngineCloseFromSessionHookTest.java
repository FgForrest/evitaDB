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

import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.requestResponse.schema.mutation.engine.CreateCatalogSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.ShutdownResult;
import io.evitadb.exception.FolderAlreadyUsedException;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.FolderLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises engine shutdown requested by a termination hook on a worker or under the engine lock.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Engine close from a session hook")
@Tag(ENGINE)
@Tag(TRANSACTION)
@Isolated
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class EngineCloseFromSessionHookTest implements EvitaTestSupport {

	/** Catalog whose reader the rename closes. */
	private static final String SOURCE = "orderSource";
	/** New name for the source catalog. */
	private static final String TARGET = "orderTarget";
	/** Catalog created by an independent engine operation. */
	private static final String OTHER = "orderOther";
	/** Number of transaction workers, which also serve as the engine executor. */
	private static final int TRANSACTION_WORKERS = 4;
	/** Deadline that bounds each fixture wait. */
	private static final long WAIT_SECONDS = 30L;

	/** Signals that the rename is closing the reader session under the engine lock. */
	private final CountDownLatch renameStarted = new CountDownLatch(1);

	/** Unique paths for the engine's persistence. */
	private TestPaths paths;
	/** Engine with real request, transaction and service executors. */
	private Evita evita;
	/** Session whose termination callback requests shutdown. */
	private volatile UUID renameReader;
	/** Action run from the selected reader’s termination hook. */
	private volatile Runnable readerClosed = () -> {};

	/**
	 * Starts an engine with a fixed transaction pool and exactly one service worker.
	 *
	 * @throws IOException if the test storage directory cannot be created
	 */
	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(getClass().getSimpleName());
		Files.createDirectories(this.paths.storage());
		startEngine(ServerOptions.DEFAULT_SHUTDOWN_TIMEOUT_IN_MILLISECONDS);
	}

	/** @param budget total shutdown timeout in milliseconds */
	private void startEngine(long budget) {
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.server(ServerOptions.builder().shutdownTimeoutInMilliseconds(budget).transactionThreadPool(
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

	/**
	 * Removes storage only after teardown has finished, including on an assertion failure.
	 *
	 * @throws Exception if shutdown does not finish in time
	 */
	@AfterEach
	void tearDown() throws Exception {
		if (this.evita != null) {
			CompletableFuture.runAsync(this.evita::close).get(WAIT_SECONDS, TimeUnit.SECONDS);
			awaitExecutorsTerminated();
		}
		cleanupTestPaths(this.paths);
	}

	/**
	 * A blocked callback must leave both the caller and the independent deadline observer free to return.
	 *
	 * @throws Exception if the observer misses the deadline or cleanup cannot resume
	 */
	@Test
	void shouldTimeOutDuringSessionTerminationAndFinishLater() throws Exception {
		this.evita.close();
		startEngine(500);
		this.evita.defineCatalog(SOURCE);
		this.renameReader = this.evita.createReadOnlySession(SOURCE).getId();
		final CountDownLatch resume = new CountDownLatch(1);
		this.readerClosed = () -> await(resume);
		try {
			final CompletableFuture<Void> caller = CompletableFuture.runAsync(
				() -> assertThrows(IllegalStateException.class, this.evita::close)
			);
			await(this.renameStarted);
			caller.get(5, TimeUnit.SECONDS);
			final ShutdownResult result = this.evita.closeAsync().toCompletableFuture().get(5, TimeUnit.SECONDS);
			assertEquals(ShutdownResult.Status.TIMED_OUT, result.status());
			assertEquals(ShutdownResult.Phase.SESSIONS, result.phase());
			assertFalse(this.evita.awaitClosed(Duration.ZERO));
			assertThrows(FolderAlreadyUsedException.class, () -> new FolderLock(this.paths.storage()));
		} finally {
			resume.countDown();
		}
		awaitExecutorsTerminated();
		assertEquals(ShutdownResult.Status.TIMED_OUT, this.evita.closeAsync().toCompletableFuture().join().status());
		try (final Evita reopened = new Evita(this.evita.getConfiguration())) {
			reopened.waitUntilFullyInitialized();
			assertTrue(reopened.getCatalogInstance(SOURCE).isPresent());
		}
	}

	/**
	 * Even after forced interruption a surviving worker retains storage ownership.
	 *
	 * @throws Exception if the observer depends on a worker or releasing the worker does not finish cleanup
	 */
	@Test
	void shouldKeepStorageLockedWhileWorkerIgnoresInterruption() throws Exception {
		this.evita.close();
		startEngine(1000);
		final CompletableFuture<Void> resume = new CompletableFuture<>();
		final CountDownLatch started = new CountDownLatch(1);
		this.evita.getRequestExecutor().execute(() -> {
			started.countDown();
			resume.join();
		});
		await(started);
		try {
			this.evita.closeAsync().toCompletableFuture().cancel(true);
			final ShutdownResult result = this.evita.closeAsync().toCompletableFuture().get(5, TimeUnit.SECONDS);
			assertEquals(ShutdownResult.Status.TIMED_OUT, result.status());
			assertEquals(ShutdownResult.Phase.EXECUTORS, result.phase());
			assertFalse(this.evita.awaitClosed(Duration.ZERO));
			assertThrows(FolderAlreadyUsedException.class, () -> new FolderLock(this.paths.storage()));
		} finally {
			resume.complete(null);
		}
		awaitExecutorsTerminated();
		try (final FolderLock ignored = new FolderLock(this.paths.storage())) {
			assertTrue(this.evita.awaitClosed(Duration.ZERO));
		}
	}

	/**
	 * @throws Exception if any observer fails to receive the same successful outcome
	 */
	@Test
	void shouldPublishSuccessAfterReleasingStorage() throws Exception {
		assertFalse(this.evita.awaitClosed(Duration.ZERO));
		final ShutdownResult result = this.evita.closeAsync().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
		assertEquals(ShutdownResult.Status.CLOSED, result.status());
		assertEquals(result, this.evita.closeAsync().toCompletableFuture().join());
		assertTrue(this.evita.awaitClosed(Duration.ZERO));
	}

	/**
	 * A callback on a transaction worker cannot synchronously wait for shutdown of its own pool.
	 *
	 * @throws Exception if the callback or the subsequent ordinary close fails to return
	 */
	@Test
	@DisplayName("A worker can request shutdown without waiting for its own pool")
	void shouldHandOffCloseFromTransactionWorkerWithoutEngineLock() throws Exception {
		this.evita.defineCatalog(SOURCE);
		final EvitaSessionContract reader = this.evita.createReadOnlySession(SOURCE);
		this.renameReader = reader.getId();
		final CountDownLatch returned = new CountDownLatch(1);
		this.readerClosed = () -> {
			this.evita.close();
			returned.countDown();
		};
		this.evita.getTransactionExecutor().execute(reader::close);
		await(returned);
		CompletableFuture.runAsync(this.evita::close).get(WAIT_SECONDS, TimeUnit.SECONDS);
		awaitExecutorsTerminated();
	}

	/**
	 * Nested termination must preserve the outer hook marker. Repeated close must return even if
	 * shutdown is waiting for transaction workers.
	 *
	 * @throws Exception if either close call blocks on the occupied pool
	 */
	@Test
	@DisplayName("Closing from a nested hook and closing again both return while workers are occupied")
	void shouldReturnFromNestedHookAndRepeatedCloseBeforeShutdownCompletes() throws Exception {
		this.evita.defineCatalog(SOURCE);
		try (final EvitaSessionContract writer = this.evita.createReadWriteSession(SOURCE)) {
			writer.goLiveAndClose();
		}
		final EvitaSessionContract outer = this.evita.createReadOnlySession(SOURCE);
		final EvitaSessionContract inner = this.evita.createReadOnlySession(SOURCE);
		this.renameReader = outer.getId();
		final CountDownLatch resume = new CountDownLatch(1);
		final CountDownLatch returned = new CountDownLatch(1);
		try {
			occupyWorkers(resume);
			this.readerClosed = () -> {
				inner.close();
				this.evita.close();
				returned.countDown();
			};
			CompletableFuture.runAsync(outer::close).get(WAIT_SECONDS, TimeUnit.SECONDS);
			await(returned);
			CompletableFuture.runAsync(this.evita::close).get(WAIT_SECONDS, TimeUnit.SECONDS);
		} finally {
			resume.countDown();
		}
		awaitExecutorsTerminated();
	}

	/**
	 * A stalled rename must retain ownership until its private completion signal arrives.
	 *
	 * @throws Exception if shutdown depends on the occupied pool to report a timeout
	 */
	@Test
	void shouldTimeOutWhileAcceptedRenameWaitsForWorkers() throws Exception {
		this.evita.defineCatalog(SOURCE);
		final CountDownLatch resume = new CountDownLatch(1);
		try {
			occupyWorkers(resume);
			this.evita.renameCatalogWithProgress(SOURCE, TARGET).onCompletion().toCompletableFuture().cancel(false);
			this.evita.closeAsync(Duration.ofMillis(500));
			final ShutdownResult result = this.evita.closeAsync().toCompletableFuture().get(5, TimeUnit.SECONDS);
			assertEquals(ShutdownResult.Status.TIMED_OUT, result.status());
			assertEquals(ShutdownResult.Phase.HANDOVERS, result.phase());
			assertFalse(this.evita.awaitClosed(Duration.ZERO));
		} finally {
			resume.countDown();
		}
		awaitExecutorsTerminated();
		try (final Evita reopened = new Evita(this.evita.getConfiguration())) {
			reopened.waitUntilFullyInitialized();
			assertTrue(reopened.getCatalogInstance(TARGET).isPresent());
		}
	}

	/**
	 * A client can cancel its copy of progress while the real rename is queued behind busy workers.
	 *
	 * @throws Exception if shutdown does not observe the completed rename after the workers resume
	 */
	@Test
	@DisplayName("Shutdown drains a rename whose caller cancelled progress and refuses new operations")
	void shouldAwaitRenameDespiteCancelledProgress() throws Exception {
		this.evita.defineCatalog(SOURCE);
		final CountDownLatch resume = new CountDownLatch(1);
		final CompletableFuture<Void> drained;
		try {
			occupyWorkers(resume);
			assertTrue(
				this.evita.renameCatalogWithProgress(SOURCE, TARGET).onCompletion().toCompletableFuture().cancel(false)
			);
			drained = CompletableFuture.runAsync(
				this.evita.getEngineTransactionManager()::stopAdmissionAndAwaitHandovers
			);
			assertThrows(TimeoutException.class, () -> drained.get(250, TimeUnit.MILLISECONDS));
		} finally {
			resume.countDown();
		}
		drained.get(WAIT_SECONDS, TimeUnit.SECONDS);
		assertTrue(this.evita.getCatalogInstance(TARGET).isPresent());
		assertThrows(
			InstanceTerminatedException.class,
			() -> this.evita.applyMutation(new CreateCatalogSchemaMutation(OTHER))
		);
	}

	/**
	 * A reader closed under the rename's engine lock closes the engine while an independent catalog creation, accepted
	 * before the rename, still needs that lock to finish.
	 *
	 * @throws Exception if the lifecycle gates cannot be reached
	 */
	@Test
	@DisplayName("should return from a session hook closing the engine while another operation needs the engine lock")
	void shouldReturnFromCloseWhenSessionHookHoldsTheEngineLock() throws Exception {
		this.evita.defineCatalog(SOURCE);
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(SOURCE)) {
			session.goLiveAndClose();
		}
		final CountDownLatch resume = new CountDownLatch(1);
		final CountDownLatch returned = new CountDownLatch(1);
		try {
			occupyWorkers(resume);
			// the engine executor is the transaction pool, so the creation is accepted and waits behind its workers
			this.evita.applyMutation(new CreateCatalogSchemaMutation(OTHER));
			this.readerClosed = () -> {
				resume.countDown();
				this.evita.close();
				returned.countDown();
			};
			final CompletableFuture<CommitVersions> rename = startRename();
			assertTrue(
				returned.await(WAIT_SECONDS, TimeUnit.SECONDS),
				"Session hook waited for the operator behind its lock"
			);
			rename.get(WAIT_SECONDS, TimeUnit.SECONDS);
			awaitExecutorsTerminated();
		} finally {
			resume.countDown();
		}
	}

	/**
	 * Occupies the entire engine executor until the caller opens the gate.
	 *
	 * @param resume release gate opened by the test in its finally block
	 */
	private void occupyWorkers(@Nonnull CountDownLatch resume) {
		final CountDownLatch occupied = new CountDownLatch(TRANSACTION_WORKERS);
		for (int i = 0; i < TRANSACTION_WORKERS; i++) {
			this.evita.getTransactionExecutor().execute(() -> {
				occupied.countDown();
				await(resume);
			});
		}
		await(occupied);
	}

	/**
	 * Starts the rename and waits until it holds the engine lock and closes the reader session.
	 *
	 * @return rename completion future
	 */
	@Nonnull
	private CompletableFuture<CommitVersions> startRename() {
		this.renameReader = this.evita.createReadOnlySession(SOURCE).getId();
		final CompletableFuture<CommitVersions> rename = CompletableFuture
			.supplyAsync(() -> this.evita.renameCatalogWithProgress(SOURCE, TARGET))
			.thenCompose(progress -> progress.onCompletion().toCompletableFuture());
		await(this.renameStarted);
		return rename;
	}

	/**
	 * Runs the close action when the rename terminates the reader session.
	 *
	 * @param session terminating session
	 */
	private void sessionTerminated(@Nonnull EvitaSessionContract session) {
		if (session.getId().equals(this.renameReader)) {
			this.renameStarted.countDown();
			this.readerClosed.run();
		}
	}

	/**
	 * Waits until a close handed off to another thread has shut down every executor of the engine, so that the
	 * storage is no longer in use when the test removes it.
	 *
	 * @throws InterruptedException if the wait is interrupted
	 */
	private void awaitExecutorsTerminated() throws InterruptedException {
		assertTrue(this.evita.awaitClosed(Duration.ofSeconds(WAIT_SECONDS)));
		assertTrue(this.evita.getRequestExecutor().awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
		assertTrue(this.evita.getTransactionExecutor().awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
		assertTrue(this.evita.getServiceExecutor().awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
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
