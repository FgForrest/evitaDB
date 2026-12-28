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

package io.evitadb.core.session;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import io.evitadb.api.CatalogState;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SESSION;
import static io.evitadb.test.TestTags.STREAM;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies session cleanup for streams returned by the mutation history API.
 */
@DisplayName("Closing sessions with returned streams")
@Tag(ENGINE)
@Tag(SESSION)
@Tag(STREAM)
@Timeout(value = 60, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
class EvitaSessionReturnedStreamCloseTest implements EvitaTestSupport {
	private static final ChangeCatalogCaptureRequest HISTORY = ChangeCatalogCaptureRequest.builder().build();
	private static final int CLOSE_TIMEOUT_SECONDS = 30;
	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates a catalog in warm-up mode.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths(EvitaSessionReturnedStreamCloseTest.class.getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Closes the engine and removes its test storage.
	 */
	@AfterEach
	void tearDown() {
		try {
			if (this.evita != null) {
				this.evita.close();
			}
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * The first stream close fails and the next stream and the session still close.
	 */
	@Test
	@DisplayName("should finish closing after the first stream close fails")
	void shouldFinishClosingWhenFirstStreamCloseFails() throws Exception {
		startLiveCatalog();
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final AtomicInteger closeAttempts = new AtomicInteger();
		final Runnable closeHandler = () -> {
			// The registry has no iteration order. Fail whichever stream the session closes first.
			if (closeAttempts.incrementAndGet() == 1) {
				throw new AssertionError("First stream close failed");
			}
		};

		try (
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(HISTORY).onClose(closeHandler);
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(HISTORY).onClose(closeHandler)
		) {
			session.close();
			assertEquals(2, closeAttempts.get(), "Both stream close handlers must run");
			assertFalse(session.isActive());
			closeAndAwait(session);
			session.close();
		}
	}

	/**
	 * A transactional close commits the upsert and closes the other stream.
	 */
	@Test
	@DisplayName("should commit the upsert and close the other stream when a stream close fails")
	void shouldCommitUpsertWhenStreamCloseFails() throws Exception {
		startLiveCatalog();
		final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG);
		session.createNewEntity(Entities.PRODUCT, 2).upsertVia(session);
		final AtomicInteger otherStreamCloses = new AtomicInteger();

		try (
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(HISTORY).onClose(() -> {
					throw new IllegalStateException("Transactional stream close failed");
				});
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(HISTORY).onClose(otherStreamCloses::incrementAndGet)
		) {
			closeAndAwait(session);
			session.close();
			assertEquals(1, otherStreamCloses.get());
			try (final EvitaSessionContract reader = this.evita.createReadOnlySession(TEST_CATALOG)) {
				assertTrue(reader.getEntity(Entities.PRODUCT, 2).isPresent());
			}
		}
	}

	/**
	 * A warm-up close flushes the dirty collection before a new session reads it.
	 */
	@Test
	@DisplayName("should flush the dirty warm-up collection when a stream close fails")
	void shouldFlushWarmUpChangesWhenStreamCloseFails() throws Exception {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
		});
		final Catalog catalog = assertInstanceOf(
			Catalog.class, this.evita.getCatalogInstance(TEST_CATALOG).orElseThrow()
		);
		final long collectionVersion = catalog.getCollectionForEntityOrThrowException(Entities.PRODUCT).getVersion();
		final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG);
		assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
		session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);

		try (
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(HISTORY).onClose(() -> {
					throw new IllegalStateException("Warm-up stream close failed");
				})
		) {
			closeAndAwait(session);
			assertTrue(
				catalog.getCollectionForEntityOrThrowException(Entities.PRODUCT).getVersion() > collectionVersion,
				"Closing the warm-up session must flush the collection"
			);
			try (final EvitaSessionContract reader = this.evita.createReadOnlySession(TEST_CATALOG)) {
				assertTrue(reader.getEntity(Entities.PRODUCT, 1).isPresent());
			}
		}
	}

	/**
	 * The original completion exception is logged with the session and catalog.
	 */
	@Test
	@DisplayName("should log the original completion exception when a stream close fails")
	void shouldLogCompletionExceptionWhenStreamCloseFails() {
		startLiveCatalog();
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final UUID sessionId = session.getId();
		final CompletionException failure = new CompletionException(new IllegalStateException("Stream close failed"));
		final List<ILoggingEvent> events;
		try (
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(HISTORY).onClose(() -> {
					throw failure;
				})
		) {
			events = captureSessionErrors(sessionId, session::close);
		}

		assertEquals(1, events.size());
		final ILoggingEvent event = events.getFirst();
		assertTrue(event.getFormattedMessage().contains(TEST_CATALOG));
		assertSame(failure, assertInstanceOf(ThrowableProxy.class, event.getThrowableProxy()).getThrowable());
	}

	/**
	 * Every stream close fails, each failure is logged and the session still closes.
	 */
	@Test
	@DisplayName("should log every failure and still close the session when every stream close fails")
	void shouldLogEachFailureAndStillCloseWhenEveryStreamCloseFails() throws Exception {
		startLiveCatalog();
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final IllegalStateException forwardFailure = new IllegalStateException("Forward stream close failed");
		final IllegalStateException reversedFailure = new IllegalStateException("Reversed stream close failed");
		final List<ILoggingEvent> events;

		try (
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(HISTORY).onClose(() -> {
					throw forwardFailure;
				});
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(HISTORY).onClose(() -> {
					throw reversedFailure;
				})
		) {
			events = captureSessionErrors(session.getId(), session::close);
			assertFalse(session.isActive());
			closeAndAwait(session);
		}

		// The registry has no iteration order, so the logged failures are compared as a set.
		assertEquals(2, events.size());
		assertEquals(
			Set.of(forwardFailure, reversedFailure),
			events.stream()
				.map(event -> assertInstanceOf(ThrowableProxy.class, event.getThrowableProxy()).getThrowable())
				.collect(Collectors.toSet())
		);
	}

	/**
	 * A normal close closes both streams once and allows a repeated close.
	 */
	@Test
	@DisplayName("should close both streams once when their close handlers succeed")
	void shouldCloseBothStreamsOnceWhenTheirCloseHandlersSucceed() throws Exception {
		startLiveCatalog();
		final EvitaSessionContract session = this.evita.createReadOnlySession(TEST_CATALOG);
		final AtomicInteger closeAttempts = new AtomicInteger();

		try (
			final Stream<ChangeCatalogCapture> forward =
				session.getMutationsHistoryForward(HISTORY).onClose(closeAttempts::incrementAndGet);
			final Stream<ChangeCatalogCapture> reversed =
				session.getMutationsHistoryReversed(HISTORY).onClose(closeAttempts::incrementAndGet)
		) {
			session.close();
			assertEquals(2, closeAttempts.get());
			assertFalse(session.isActive());
			closeAndAwait(session);
			session.close();
			assertEquals(2, closeAttempts.get());
		}
	}

	/**
	 * A stream handler can close its own session while the outer close still owns the commit progress.
	 *
	 * @param state the catalog state in which the writer closes
	 */
	@ParameterizedTest
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("should finish closing when a returned stream handler closes the same session")
	void shouldFinishClosingWhenStreamHandlerClosesSession(@Nonnull CatalogState state) throws Exception {
		if (state == CatalogState.ALIVE) {
			startLiveCatalog();
		} else {
			this.evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
			});
		}
		final EvitaInternalSessionContract session =
			(EvitaInternalSessionContract) this.evita.createReadWriteSession(TEST_CATALOG);
		assertEquals(state, session.getCatalogState());
		session.createNewEntity(Entities.PRODUCT, 2).upsertVia(session);
		final CommitProgressRecord progress = session.getCommitProgress();

		final FutureTask<Void> close = new FutureTask<>(() -> {
			final AtomicInteger closeAttempts = new AtomicInteger();
			try (
				final Stream<ChangeCatalogCapture> forward =
					session.getMutationsHistoryForward(HISTORY).onClose(closeAttempts::incrementAndGet);
				final Stream<ChangeCatalogCapture> reversed =
					session.getMutationsHistoryReversed(HISTORY).onClose(() -> {
						session.close();
						assertSame(progress, session.closeNowWithProgress());
						assertFalse(progress.isDone(), "The outer close must settle the progress");
						closeAttempts.incrementAndGet();
					})
			) {
				session.close();
				assertEquals(2, closeAttempts.get(), "Both stream close handlers must finish");
				assertFalse(session.isActive());
				assertTrue(progress.isCompletedSuccessfully());
			}
			return null;
		});
		// A self-wait in CompletableFuture.join() cannot be interrupted.
		Thread.ofPlatform().daemon().name("reentrant-session-close").start(close);
		close.get(CLOSE_TIMEOUT_SECONDS, SECONDS);
	}

	/**
	 * Exercises closure through a real session while its history is being traversed.
	 */
	@Nested
	@DisplayName("Closing during history traversal")
	class HistoryTraversalTests {
		/** A session close during traversal completes and the next read fails explicitly. */
		@Test
		@DisplayName("should fail history traversal when another thread closes the session")
		void shouldFailTraversalWhenAnotherThreadClosesSession() throws Exception {
			startLiveCatalog();
			final CountDownLatch consuming = new CountDownLatch(1);
			final CountDownLatch resume = new CountDownLatch(1);
			try (
				final EvitaSessionContract session = EvitaSessionReturnedStreamCloseTest.this.evita
					.createReadOnlySession(TEST_CATALOG);
				final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(HISTORY);
				final ExecutorService workers = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().factory())
			) {
				final Future<?> read = workers.submit(() -> history.forEach(capture -> {
					consuming.countDown();
					await(resume);
				}));
				try {
					await(consuming);
					workers.submit(() -> {
						closeAndAwait(session);
						return null;
					}).get(CLOSE_TIMEOUT_SECONDS, SECONDS);
					assertFalse(session.isActive());
				} finally {
					resume.countDown();
				}
				final ExecutionException failure = assertThrows(
					ExecutionException.class, () -> read.get(CLOSE_TIMEOUT_SECONDS, SECONDS)
				);
				assertInstanceOf(InstanceTerminatedException.class, failure.getCause());
			}
		}

		/**
		 * A closed session refuses its history like any other call.
		 *
		 * @param reversed whether to ask for the history in the reversed order
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should refuse the history of a closed session")
		void shouldRefuseHistoryWhenSessionIsClosed(boolean reversed) {
			startLiveCatalog();
			final EvitaSessionContract session = EvitaSessionReturnedStreamCloseTest.this.evita
				.createReadOnlySession(TEST_CATALOG);
			session.close();
			assertThrows(
				InstanceTerminatedException.class,
				() -> {
					if (reversed) {
						session.getMutationsHistoryReversed(HISTORY);
					} else {
						session.getMutationsHistoryForward(HISTORY);
					}
				}
			);
		}

		/** The closing thread is stopped while it closes the open streams, and another history is asked for. */
		@Test
		@DisplayName("should refuse a history opened while the session is closing")
		void shouldRefuseHistoryWhenSessionIsClosing() throws Exception {
			startLiveCatalog();
			final CountDownLatch closing = new CountDownLatch(1);
			final CountDownLatch resume = new CountDownLatch(1);
			final EvitaSessionContract session = EvitaSessionReturnedStreamCloseTest.this.evita
				.createReadOnlySession(TEST_CATALOG);
			try (
				// the session holds its streams weakly, so the test has to keep this one
				final Stream<ChangeCatalogCapture> ignored = session.getMutationsHistoryForward(HISTORY).onClose(() -> {
					closing.countDown();
					await(resume);
				});
				final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory())
			) {
				final Future<?> close = worker.submit(() -> {
					closeAndAwait(session);
					return null;
				});
				try {
					await(closing);
					assertThrows(
						InstanceTerminatedException.class, () -> session.getMutationsHistoryForward(HISTORY)
					);
				} finally {
					resume.countDown();
				}
				close.get(CLOSE_TIMEOUT_SECONDS, SECONDS);
			}
		}

		/** A consumer can close its own session before returning to the history traversal. */
		@Test
		@DisplayName("should complete session closure from inside the history consumer")
		void shouldCloseSessionWhenCalledByHistoryConsumer() throws Exception {
			startLiveCatalog();
			try (
				final EvitaSessionContract session = EvitaSessionReturnedStreamCloseTest.this.evita
					.createReadOnlySession(TEST_CATALOG);
				final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryReversed(HISTORY);
				final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory())
			) {
				final Future<?> read = worker.submit(() -> history.limit(1).forEach(capture -> session.close()));
				read.get(CLOSE_TIMEOUT_SECONDS, SECONDS);
				assertFalse(session.isActive());
				closeAndAwait(session);
			}
		}

		/**
		 * Waits for the other thread to reach the next step of the traversal or close.
		 *
		 * @param latch signal to wait for
		 */
		private void await(@Nonnull CountDownLatch latch) {
			try {
				assertTrue(latch.await(CLOSE_TIMEOUT_SECONDS, SECONDS));
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
	}

	/**
	 * Starts a live catalog with one committed entity mutation in its history.
	 */
	private void startLiveCatalog() {
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
			session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
		});
	}

	/**
	 * Closes the session with its own commit behavior and waits for the close to finish, bounded by the close
	 * timeout. On a session that is already closed or closing it waits for that close.
	 */
	private static void closeAndAwait(@Nonnull EvitaSessionContract session) throws Exception {
		session.closeNow(session.getCommitBehavior()).toCompletableFuture().get(CLOSE_TIMEOUT_SECONDS, SECONDS);
	}

	/**
	 * Runs the action and returns the ERROR events the session logger emitted for the given session. Other test
	 * classes log through the same logger concurrently, so events of other sessions and other levels are dropped.
	 */
	@Nonnull
	private static List<ILoggingEvent> captureSessionErrors(@Nonnull UUID sessionId, @Nonnull Runnable action) {
		final Logger logger = (Logger) LoggerFactory.getLogger(EvitaSession.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			action.run();
		} finally {
			logger.detachAppender(appender);
			appender.stop();
		}
		return appender.list.stream()
			.filter(event -> event.getLevel() == Level.ERROR)
			.filter(event -> event.getFormattedMessage().contains(sessionId.toString()))
			.toList();
	}
}
