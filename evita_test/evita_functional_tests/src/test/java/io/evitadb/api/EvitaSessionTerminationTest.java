/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.api;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.exception.TransactionException;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureRequest;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyCatalogSchemaDescriptionMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.core.session.SuspendOperation;
import io.evitadb.core.traffic.TrafficRecordingEngine;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.spi.store.catalog.trafficRecorder.TrafficRecorder;
import io.evitadb.store.traffic.OffHeapTrafficRecorder;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.CollectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.net.URL;
import java.time.OffsetDateTime;
import java.util.Enumeration;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SESSION;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the termination effects of embedded sessions through their public lifecycle methods.
 */
@Tag(ENGINE)
@Tag(SESSION)
@DisplayName("Embedded session termination")
@Timeout(value = 60, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
class EvitaSessionTerminationTest implements EvitaTestSupport {
	private static final String TRAFFIC_CLOSE_ERROR = "Test traffic recorder close failure";
	private static final String CALLBACK_ERROR = "Test termination callback failure";
	private final Map<UUID, Integer> terminationCounts = CollectionUtils.createConcurrentHashMap(2);
	private TestPaths paths;
	private Evita evita;
	private volatile UUID failingSessionId;
	private volatile Consumer<UUID> terminationObserver = sessionId -> {};

	/**
	 * Creates a warming-up catalog with synchronous host-event delivery for counting schema notifications.
	 */
	@BeforeEach
	@Timeout(value = 60, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
	void setUp() {
		this.paths = createTestPaths("EvitaSessionTerminationTest");
		this.evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths).build(),
			true,
			null,
			session -> {
				final UUID sessionId = session.getId();
				this.terminationCounts.merge(sessionId, 1, Integer::sum);
				this.terminationObserver.accept(sessionId);
				if (sessionId.equals(this.failingSessionId)) {
					throw new IllegalStateException(CALLBACK_ERROR);
				}
			},
			true
		);
		this.evita.defineCatalog(TEST_CATALOG);
	}

	/**
	 * Releases the engine and its temporary data directories.
	 */
	@AfterEach
	@Timeout(value = 60, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
	void tearDown() {
		try {
			this.evita.close();
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * Closing after a session-driven go-live must complete without repeating either termination effect.
	 */
	@Test
	@DisplayName("Runs the callback and sends the schema notification once when closed after go-live")
	void shouldRunTerminationEffectsOnceWhenClosedAfterGoLive() {
		final SchemaUpdateSubscriber schemaUpdates = new SchemaUpdateSubscriber();
		try (
			final ChangeCapturePublisher<ChangeSystemCapture> publisher = this.evita.registerSystemChangeCapture(
				ChangeSystemCaptureRequest.builder().hostArea().content(ChangeCaptureContent.BODY).build()
			)
		) {
			publisher.subscribe(schemaUpdates);
			final UUID sessionId;
			try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
				sessionId = session.getId();
				session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("Updated during warm-up."));
				session.goLiveAndClose();
			}

			assertAll(
				() -> assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0), "termination callback count"),
				() -> assertEquals(1, schemaUpdates.count.get(), "catalog schema notification count"),
				() -> assertNull(schemaUpdates.error.get(), "schema subscription failure")
			);
		}
	}

	/**
	 * Exercises both the warm-up flush and the transactional commit before repeating the close.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Runs the callback once when a session closes normally")
	void shouldRunCallbackOnceWhenClosedNormally(@Nonnull CatalogState catalogState) {
		if (catalogState == CatalogState.ALIVE) {
			this.evita.makeCatalogAlive(TEST_CATALOG);
		}
		final UUID sessionId;
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
			assertEquals(catalogState, session.getCatalogState());
			sessionId = session.getId();
			session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("Updated before close."));
			session.close();
			assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
		}
		assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
	}

	/**
	 * A client that stops waiting completes the stage it received, for example by `orTimeout`. The close goes on, and
	 * the session must leave the engine once the close ends, or it would hold its catalog version forever. The client
	 * gives up before the close here, so that the close cannot finish first.
	 *
	 * @param catalogState state of the catalog the session writes to
	 * @param rollback whether the close ends with a rollback
	 */
	@ParameterizedTest(name = "{0}, rollback: {1}")
	@CsvSource({"WARMING_UP, false", "ALIVE, false", "ALIVE, true"})
	@DisplayName("Ends the session once although the client completed the awaited stage itself")
	void shouldTerminateSessionWhenClientCompletedStageItself(
		@Nonnull CatalogState catalogState, boolean rollback
	) throws Exception {
		if (catalogState == CatalogState.ALIVE) {
			this.evita.makeCatalogAlive(TEST_CATALOG);
		}
		final EvitaInternalSessionContract session =
			(EvitaInternalSessionContract) this.evita.createReadWriteSession(TEST_CATALOG);
		final UUID sessionId = session.getId();
		final CountDownLatch terminated = new CountDownLatch(1);
		this.terminationObserver = terminatedId -> {
			if (sessionId.equals(terminatedId)) {
				terminated.countDown();
			}
		};
		session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("Updated before close."));
		if (rollback) {
			session.setRollbackOnly();
		}
		final CommitVersions clientVersions = new CommitVersions(99L, 99);
		final CommitProgressRecord progress = session.getCommitProgress();
		assertTrue(progress.on(session.getCommitBehavior()).toCompletableFuture().complete(clientVersions));

		session.closeNowWithProgress();

		// a transactional commit becomes visible after the call above has returned
		assertTrue(terminated.await(10, SECONDS), "The session was not terminated.");
		assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0), "termination callback count");
		assertTrue(this.evita.getSessionById(sessionId).isEmpty());
		assertSame(clientVersions, progress.on(session.getCommitBehavior()).toCompletableFuture().join());
		final CompletableFuture<CommitVersions> otherStage = progress.onWalAppended().toCompletableFuture();
		if (rollback) {
			final ExecutionException failure = assertThrows(
				ExecutionException.class, () -> otherStage.get(10, SECONDS)
			);
			assertInstanceOf(RollbackException.class, failure.getCause());
		} else {
			assertNotSame(clientVersions, otherStage.get(10, SECONDS));
		}
	}

	/**
	 * A caller-supplied callback can throw after registry removal in the go-live termination path.
	 */
	@Test
	@DisplayName("Keeps the session closed after a go-live termination callback throws")
	void shouldRunCallbackOnceWhenGoLiveTerminationThrows() {
		final UUID sessionId;
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
			sessionId = session.getId();
			this.failingSessionId = sessionId;
			final TransactionException failure = assertThrows(TransactionException.class, session::goLiveAndClose);
			assertInstanceOf(IllegalStateException.class, failure.getCause());
			assertFalse(session.isActive());
			assertTrue(this.evita.getSessionById(sessionId).isEmpty());
		}
		assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
		try (final EvitaSessionContract nextSession = this.evita.createReadWriteSession(TEST_CATALOG)) {
			assertEquals(CatalogState.WARMING_UP, nextSession.getCatalogState());
		}
	}

	/**
	 * A failing traffic close still leaves the retained session closed and delivers its schema update.
	 */
	@Test
	@DisplayName("Finishes cleanup when the traffic recorder throws during go-live")
	void shouldFinishCleanupWhenTrafficRecorderThrows() throws Exception {
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final TrafficRecordingEngine recording = catalog.getTrafficRecordingEngine();
		startRecordingWithFault(recording);
		final SchemaUpdateSubscriber schemaUpdates = new SchemaUpdateSubscriber();
		try (
			final ChangeCapturePublisher<ChangeSystemCapture> publisher = this.evita.registerSystemChangeCapture(
				ChangeSystemCaptureRequest.builder().hostArea().content(ChangeCaptureContent.BODY).build()
			)
		) {
			publisher.subscribe(schemaUpdates);
			try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
				final UUID sessionId = session.getId();
				session.updateCatalogSchema(new ModifyCatalogSchemaDescriptionMutation("Before failed go-live."));
				final GenericEvitaInternalError failure =
					assertThrows(GenericEvitaInternalError.class, session::goLiveAndClose);
				final AssertionError recorderFailure = assertInstanceOf(AssertionError.class, failure.getCause());
				assertEquals(TRAFFIC_CLOSE_ERROR, recorderFailure.getMessage());
				assertTrue(this.evita.getSessionById(sessionId).isEmpty());

				final CommitProgress progress = session.closeNowWithProgress();
				for (final CommitBehavior behavior : CommitBehavior.values()) {
					progress.on(behavior).toCompletableFuture().get(30, SECONDS);
				}
				assertTrue(progress.isCompletedSuccessfully());
				try (final EvitaSessionContract nextSession = this.evita.createReadWriteSession(TEST_CATALOG)) {
					assertEquals(CatalogState.WARMING_UP, nextSession.getCatalogState());
					assertAll(
						() -> assertFalse(session.isActive(), "retained session is active after close"),
						() -> assertThrows(InstanceTerminatedException.class, () -> session.updateCatalogSchema(
							new ModifyCatalogSchemaDescriptionMutation("From a retained closed session.")
						)),
						() -> assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0)),
						() -> assertEquals(1, schemaUpdates.count.get(), "catalog schema notification count"),
						() -> assertNull(schemaUpdates.error.get(), "schema subscription failure")
					);
				}
			}
		} finally {
			recording.stopRecording();
		}
	}

	/**
	 * The failure an updater throws may be an instance shared by every caller, so the termination callback and traffic
	 * recorder failures that follow it are logged rather than attached to it.
	 */
	@Test
	@DisplayName("Logs later termination failures after a failed update without changing the update's failure")
	void shouldLogLaterTerminationFailuresWithoutChangingUpdateFailure() {
		final Catalog catalog = (Catalog) this.evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
		final TrafficRecordingEngine recording = catalog.getTrafficRecordingEngine();
		final EvitaInvalidUsageException updateFailure = new EvitaInvalidUsageException("Test update failure");
		final Logger rootLogger = assertInstanceOf(
			Logger.class, LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME),
			"Logback backend required to capture log output."
		);
		// classes run in parallel, so an unrelated event may still arrive while the errors are counted
		final Queue<ILoggingEvent> loggedErrors = new ConcurrentLinkedQueue<>();
		final AppenderBase<ILoggingEvent> logEvents = new AppenderBase<>() {
			@Override
			protected void append(@Nonnull ILoggingEvent event) {
				if (event.getLevel() == Level.ERROR && event.getThrowableProxy() != null) {
					loggedErrors.add(event);
				}
			}
		};
		logEvents.start();
		rootLogger.addAppender(logEvents);
		try {
			startRecordingWithFault(recording);
			try {
				final CommitProgress progress = this.evita.updateCatalogAsync(
					TEST_CATALOG,
					(Consumer<EvitaSessionContract>) session -> {
						this.failingSessionId = session.getId();
						throw updateFailure;
					},
					CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
				);
				for (final CommitBehavior behavior : CommitBehavior.values()) {
					final ExecutionException stageFailure = assertThrows(
						ExecutionException.class, () -> progress.on(behavior).toCompletableFuture().get(30, SECONDS)
					);
					assertSame(updateFailure, stageFailure.getCause());
				}
			} finally {
				recording.stopRecording();
			}
		} finally {
			rootLogger.detachAppender(logEvents);
			logEvents.stop();
		}
		final String sessionId = this.failingSessionId.toString();
		assertAll(
			() -> assertEquals(0, updateFailure.getSuppressed().length, "failures attached to the update's failure"),
			() -> assertEquals(
				1, countLoggedErrors(loggedErrors, CALLBACK_ERROR, sessionId), "logged callback failures"
			),
			() -> assertEquals(
				1, countLoggedErrors(loggedErrors, TRAFFIC_CLOSE_ERROR, sessionId), "logged traffic recorder failures"
			)
		);
	}

	/**
	 * Holds the registry drain in the embedded termination consumer while the session attempts to go live.
	 */
	@Test
	@DisplayName("Rejects go-live while a registry drain owns termination")
	void shouldRejectGoLiveWhileRegistryDrainOwnsTermination() throws Exception {
		try (final EvitaSessionContract session = this.evita.createReadWriteSession(TEST_CATALOG)) {
			final UUID sessionId = session.getId();
			final CountDownLatch callbackEntered = new CountDownLatch(1);
			final CountDownLatch releaseCallback = new CountDownLatch(1);
			this.terminationObserver = terminatedId -> {
				if (sessionId.equals(terminatedId)) {
					callbackEntered.countDown();
					try {
						assertTrue(releaseCallback.await(30, SECONDS), "termination callback release timed out");
					} catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new AssertionError(ex);
					}
				}
			};
			final CompletableFuture<Void> drain = CompletableFuture.runAsync(() ->
				this.evita.closeAllSessionsAndSuspend(TEST_CATALOG, SuspendOperation.REJECT).orElseThrow()
			);
			try {
				assertTrue(callbackEntered.await(30, SECONDS), "termination callback did not run");
				assertTrue(this.evita.getSessionById(sessionId).isEmpty());
				assertThrows(TransactionException.class, session::goLiveAndClose);
				assertEquals(CatalogState.WARMING_UP, this.evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertFalse(drain.isDone());
			} finally {
				releaseCallback.countDown();
				drain.get(30, SECONDS);
			}
			assertEquals(CatalogState.WARMING_UP, this.evita.getCatalogState(TEST_CATALOG).orElseThrow());
			assertEquals(1, this.terminationCounts.getOrDefault(sessionId, 0));
			assertFalse(session.isActive());
		}
	}

	/**
	 * Counts the captured errors whose throwable carries the given message and whose log line names the session and
	 * the test catalog.
	 */
	private static long countLoggedErrors(
		@Nonnull Queue<ILoggingEvent> loggedErrors,
		@Nonnull String message,
		@Nonnull String sessionId
	) {
		return loggedErrors.stream()
			.filter(event -> message.equals(event.getThrowableProxy().getMessage()))
			.filter(event -> event.getFormattedMessage().contains(sessionId))
			.filter(event -> event.getFormattedMessage().contains(TEST_CATALOG))
			.count();
	}

	/**
	 * Exposes the fault provider to the SPI only while this catalog starts recording on the test thread.
	 */
	private static void startRecordingWithFault(@Nonnull TrafficRecordingEngine recording) {
		final Thread thread = Thread.currentThread();
		final ClassLoader originalLoader = thread.getContextClassLoader();
		final String service = "META-INF/services/" + TrafficRecorder.class.getName();
		thread.setContextClassLoader(new ClassLoader(originalLoader) {
			@Override
			public Enumeration<URL> getResources(@Nonnull String name) throws IOException {
				return super.getResources(service.equals(name) ? "termination-recorder/" + name : name);
			}
		});
		try {
			recording.startRecording(100, null);
		} finally {
			thread.setContextClassLoader(originalLoader);
		}
	}

	/**
	 * Records traffic normally and fails the first recorded session's close exactly once.
	 */
	public static final class FailingTrafficRecorder extends OffHeapTrafficRecorder {
		private final AtomicReference<UUID> firstSession = new AtomicReference<>();
		private final AtomicBoolean failClose = new AtomicBoolean(true);

		/** Tracks the first session created after recording starts. */
		@Override
		public void createSession(@Nonnull UUID sessionId, long catalogVersion, @Nonnull OffsetDateTime created) {
			super.createSession(sessionId, catalogVersion, created);
			this.firstSession.compareAndSet(null, sessionId);
		}

		/** Throws after delegating the target session's first close. */
		@Override
		public void closeSession(@Nonnull UUID sessionId, @Nullable String finishedWithError) {
			super.closeSession(sessionId, finishedWithError);
			if (sessionId.equals(this.firstSession.get()) && this.failClose.compareAndSet(true, false)) {
				throw new AssertionError(TRAFFIC_CLOSE_ERROR);
			}
		}
	}

	/**
	 * Counts schema updates for the test catalog from the actual system change capture stream.
	 */
	private static final class SchemaUpdateSubscriber implements Subscriber<ChangeSystemCapture> {
		private final AtomicInteger count = new AtomicInteger();
		private final AtomicReference<Throwable> error = new AtomicReference<>();

		/** Requests the full host event stream. */
		@Override
		public void onSubscribe(@Nonnull Subscription subscription) {
			subscription.request(Long.MAX_VALUE);
		}

		/** Counts schema updates for the test catalog. */
		@Override
		public void onNext(@Nonnull ChangeSystemCapture capture) {
			if (capture.body() instanceof HostSystemEvent.CatalogSchemaUpdated update
				&& TEST_CATALOG.equals(update.catalogName())) {
				this.count.incrementAndGet();
			}
		}

		/** Records a publisher failure for assertion on the test thread. */
		@Override
		public void onError(@Nonnull Throwable throwable) {
			this.error.compareAndSet(null, throwable);
		}

		/** Completes the subscription without additional work. */
		@Override
		public void onComplete() {
		}
	}
}
