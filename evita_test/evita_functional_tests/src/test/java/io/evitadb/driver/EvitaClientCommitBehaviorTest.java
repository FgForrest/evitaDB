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

import com.linecorp.armeria.client.ClientRequestContext;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import com.linecorp.armeria.common.util.SafeCloseable;
import io.evitadb.api.CatalogState;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.SessionTraits.SessionFlags;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.core.Evita;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.core.session.SessionRegistry;
import io.evitadb.core.session.SuspendOperation;
import io.evitadb.driver.config.ClientTimeoutOptions;
import io.evitadb.driver.config.ClientTlsOptions;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.HostDefinition;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.EvitaServiceGrpc;
import io.evitadb.externalApi.grpc.generated.EvitaServiceGrpc.EvitaServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc;
import io.evitadb.externalApi.grpc.generated.GrpcCloseWithProgressResponse;
import io.evitadb.externalApi.grpc.generated.GrpcCommitBehavior;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaSessionRequest;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaSessionResponse;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaSessionTerminationRequest;
import io.evitadb.externalApi.grpc.generated.GrpcTransactionPhase;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.TestConstants;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.CertificateUtils;
import io.evitadb.utils.ExceptionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.StringUtils;
import io.evitadb.utils.UUIDUtil;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall;
import io.grpc.ForwardingClientCallListener.SimpleForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.DRIVER;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.SESSION;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the configured commit behaviour on the Java client and in raw gRPC session creation. The close tests
 * control delivery of progress phases and exercise implicit closure after go-live.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("EvitaClient — session commit behaviour")
@Tag(DRIVER)
@Tag(GRPC)
@Tag(SESSION)
@Tag(TRANSACTION)
@ExtendWith(EvitaParameterResolver.class)
class EvitaClientCommitBehaviorTest implements TestConstants, EvitaTestSupport {
	private static final String DATA_SET_COMMIT_BEHAVIOR = "clientSessionCommitBehavior";
	private static final String ATTRIBUTE_CODE = "code";
	/**
	 * Upper bound for an asynchronous signal, in seconds. It must exceed the client's one-minute call timeout so
	 * a stalled call can surface its own error through the commit before the test times out.
	 */
	private static final long AWAIT_TIMEOUT_SECONDS = 120L;
	/**
	 * How long the control waits for an implicit close that must not return while its phase is withheld. The close
	 * cannot return in that state at all, so the window only bounds how long the test looks.
	 */
	private static final long CONTROL_WINDOW_MILLIS = 500L;
	/**
	 * Source of unique product primary keys, so that every committed transaction carries a real change.
	 */
	private static final AtomicInteger PRIMARY_KEY_SEQUENCE = new AtomicInteger();

	/**
	 * Builds a catalog with a product collection and lets it go live. Only a live catalog runs the transactional
	 * pipeline whose phases complete one after another - a warming-up catalog completes all of them at once, which
	 * would make every commit behaviour indistinguishable from the others.
	 *
	 * @param evitaServer running gRPC server
	 * @return the client for tests that share this catalog
	 */
	@DataSet(
		value = DATA_SET_COMMIT_BEHAVIOR, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, readOnly = false,
		destroyAfterClass = true
	)
	static EvitaClient initDataSet(@Nonnull EvitaServer evitaServer) {
		final EvitaClient setupClient = new EvitaClient(
			clientConfiguration(evitaServer), builder -> builder.intercept(new DefaultCommitBehaviorEchoInterceptor())
		);
		setupClient.defineCatalog(TEST_CATALOG);
		try {
			setupClient.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.PRODUCT)
						.withoutGeneratedPrimaryKey()
						.withAttribute(ATTRIBUTE_CODE, String.class)
						.updateVia(session);
					session.goLiveAndClose();
				}
			);
		} catch (RuntimeException ex) {
			final String catalogState = evitaServer.getEvita().getCatalogState(TEST_CATALOG)
				.map(CatalogState::name)
				.orElse("absent");
			throw new IllegalStateException(
				"Failed to go live for catalog `" + TEST_CATALOG + "`. Server-side catalog state: " + catalogState, ex
			);
		}
		return setupClient;
	}

	/**
	 * Covers what a session created through {@link EvitaClient} reports as its own commit behaviour - the value its
	 * implicit `close()` passes to `closeWhen`.
	 */
	@Nested
	@DisplayName("client session")
	class ClientSession {

		/**
		 * Verifies that a read-write session reports the commit behaviour it was created with, even though the server
		 * echoes its default.
		 *
		 * @param commitBehavior the commit behaviour the session is created with
		 * @param evitaClient the client connected to the dataset
		 */
		@ParameterizedTest
		@EnumSource(CommitBehavior.class)
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should report the commit behaviour the session was created with")
		void shouldReportCommitBehaviorTheSessionWasCreatedWith(
			@Nonnull CommitBehavior commitBehavior,
			@Nonnull EvitaClient evitaClient
		) {
			assertEquals(
				commitBehavior,
				commitBehaviorReportedBySession(evitaClient, commitBehavior),
				"the client session reports a commit behaviour other than the one it was created with"
			);
		}

	}

	/**
	 * Observes what a synchronous close - implicit or explicit - waits for by withholding its requested phase and then
	 * the next phase, and what a close waits for after go-live.
	 */
	@Nested
	@DisplayName("session close")
	class SessionClose {

		/**
		 * Verifies conflict resolution releases implicit close while WAL persistence is still withheld.
		 *
		 * @param evitaServer running gRPC server
		 * @throws Exception if the asynchronous commit cannot be observed
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should return after conflict resolution and before WAL persistence")
		void shouldReturnAtConflictResolutionWhenSessionCreatedWithIt(@Nonnull EvitaServer evitaServer)
			throws Exception {
			assertCloseAtPhase(
				evitaServer,
				client -> updateCatalogClosingImplicitly(client, CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION),
				GrpcTransactionPhase.CONFLICTS_RESOLVED, GrpcTransactionPhase.WAL_PERSISTED
			);
		}

		/**
		 * Verifies implicit close waits for WAL persistence and returns while visibility is withheld.
		 *
		 * @param evitaServer running gRPC server
		 * @throws Exception if the asynchronous commit cannot be observed
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should return after WAL persistence and before visibility")
		void shouldReturnAtWalPersistenceWhenSessionCreatedWithIt(@Nonnull EvitaServer evitaServer) throws Exception {
			assertCloseAtPhase(
				evitaServer,
				client -> updateCatalogClosingImplicitly(client, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE),
				GrpcTransactionPhase.WAL_PERSISTED, GrpcTransactionPhase.CHANGES_VISIBLE
			);
		}

		/**
		 * Verifies that implicit close waits until the visibility phase is delivered.
		 *
		 * @param evitaServer running gRPC server
		 * @throws Exception if the asynchronous commit cannot be observed
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should wait for changes visible when the session was created with it")
		void shouldWaitForChangesVisibleWhenSessionCreatedWithIt(@Nonnull EvitaServer evitaServer) throws Exception {
			assertCloseAtPhase(
				evitaServer,
				client -> updateCatalogClosingImplicitly(client, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE),
				GrpcTransactionPhase.CHANGES_VISIBLE, null
			);
		}

		/**
		 * Verifies that an explicit close waits for its own phase even when the session defaults to visibility.
		 *
		 * @param evitaServer running gRPC server
		 * @throws Exception if the asynchronous commit cannot be observed
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should return before changes are visible when closed explicitly with WAL persistence")
		void shouldReturnBeforeChangesVisibleWhenClosedExplicitlyWithWalPersistence(@Nonnull EvitaServer evitaServer)
			throws Exception {
			assertCloseAtPhase(
				evitaServer,
				client -> {
					final EvitaClientSession session = client.createSession(
						new SessionTraits(TEST_CATALOG, SessionFlags.READ_WRITE)
					);
					upsertProduct(session);
					session.closeWhen(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
				},
				GrpcTransactionPhase.WAL_PERSISTED, GrpcTransactionPhase.CHANGES_VISIBLE
			);
		}

		/**
		 * Verifies that the catalog's warm-up slot is free when the server publishes the client's WAL milestone.
		 * A dedicated server has one transaction worker so the test can hold the flush through listener registration.
		 *
		 * @throws Exception if server shutdown or commit progress fails or times out
		 */
		@Test
		@DisplayName("should release the warm-up session slot before publishing WAL persistence")
		void shouldReleaseWarmUpSlotBeforeWalMilestone() throws Exception {
			final String fixtureName = "warmUpWalMilestone";
			final TestPaths paths = createTestPaths(fixtureName);
			try (
				final Evita evita = new Evita(
					newTestEvitaConfigurationBuilder(paths)
						.server(
							ServerOptions.builder()
								.transactionThreadPool(
									ThreadPoolOptions.transactionThreadPoolBuilder()
										.minThreadCount(1)
										.maxThreadCount(1)
										.build()
								)
								.build()
						)
						.build()
				)
			) {
				final EvitaServer server = new EvitaServer(
					evita, EvitaParameterResolver.createApiOptions(
						fixtureName, evita, getPortManager(), GrpcProvider.CODE, SystemProvider.CODE
					)
				);
				try {
					server.run();
					try (final EvitaClient client = new EvitaClient(clientConfiguration(server))) {
						client.defineCatalog(TEST_CATALOG);
						assertWarmUpSlotReleasedBeforeWal(evita, client);
					}
				} finally {
					final CompletableFuture<Void> stopped = server.stop();
					getPortManager().releasePortsOnCompletion(fixtureName, stopped);
					stopped.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				}
			} finally {
				FileUtils.deleteDirectory(Path.of(paths.storage() + "-certificates"));
				FileUtils.deleteDirectory(Path.of(paths.storage() + "-client"));
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Samples admission during WAL completion, with the flush queued until gRPC has attached all listeners.
		 *
		 * @param evita embedded engine serving the catalog
		 * @param client client connected to the server
		 * @throws Exception if a test gate or milestone fails or times out
		 */
		private void assertWarmUpSlotReleasedBeforeWal(@Nonnull Evita evita, @Nonnull EvitaClient client)
			throws Exception {
			try (
				final EvitaClientSession session = client.createSession(
					new SessionTraits(TEST_CATALOG, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, SessionFlags.READ_WRITE)
				)
			) {
				assertEquals(CatalogState.WARMING_UP, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				session.upsertEntity(session.createNewEntity(Entities.PRODUCT, 1));
				final EvitaInternalSessionContract serverSession = assertInstanceOf(
					EvitaInternalSessionContract.class, evita.getSessionById(session.getId()).orElseThrow()
				);
				final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
				assertEquals(1, registry.countActiveSessions().activeSessions());

				final CommitProgress serverProgress = serverSession.getCommitProgress();
				final CompletableFuture<Integer> activeAtWal = serverProgress.onWalAppended()
					.thenApply(ignored -> registry.countActiveSessions().activeSessions())
					.toCompletableFuture();
				final CompletableFuture<CommitVersions> visibility = serverProgress.onChangesVisible()
					.toCompletableFuture();
				assertEquals(0, visibility.getNumberOfDependents());

				final CountDownLatch workerHeld = new CountDownLatch(1);
				final CountDownLatch releaseFlush = new CountDownLatch(1);
				final Future<?> flushGate = evita.getTransactionExecutor().submit(() -> {
					workerHeld.countDown();
					assertTrue(
						releaseFlush.await(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS), "the flush gate was not released"
					);
					return null;
				});
				final CommitProgress clientProgress;
				try {
					assertTrue(workerHeld.await(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS));
					clientProgress = session.closeNowWithProgress();
					// The service registers visibility last. While the worker is held, no dependent can be drained.
					await().atMost(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
						.until(() -> visibility.getNumberOfDependents() > 0);
				} finally {
					releaseFlush.countDown();
				}
				flushGate.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				clientProgress.onWalAppended().toCompletableFuture().get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				clientProgress.onChangesVisible().toCompletableFuture().get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				assertEquals(
					0, activeAtWal.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS),
					"the warm-up session slot was still held when the server published the client's WAL milestone"
				);
			}
		}

		/**
		 * Verifies implicit close finishes after go-live for a session configured to wait for an early phase.
		 *
		 * @param commitBehavior the session's configured phase
		 * @param evitaClient the client connected to the dataset
		 * @throws Exception if go-live or implicit close fails
		 */
		@ParameterizedTest
		@EnumSource(value = CommitBehavior.class, names = {"WAIT_FOR_WAL_PERSISTENCE", "WAIT_FOR_CONFLICT_RESOLUTION"})
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should finish implicit close after going live with an early commit phase")
		void shouldFinishImplicitCloseAfterGoingLive(
			@Nonnull CommitBehavior commitBehavior,
			@Nonnull EvitaClient evitaClient
		) throws Exception {
			final String catalogName = "goLiveAt" + StringUtils.toPascalCase(commitBehavior.name());
			evitaClient.defineCatalog(catalogName);
			// A stalled CompletableFuture.join() ignores interruption, so the worker must be a daemon.
			final ExecutorService committer = Executors.newSingleThreadExecutor(
				Thread.ofPlatform().daemon().name("test-go-live").factory()
			);
			try {
				assertEquals(CatalogState.WARMING_UP, evitaClient.getCatalogState(catalogName).orElseThrow());
				final Future<?> closeResult = committer.submit(() -> {
					try (
						final EvitaClientSession session = evitaClient.createSession(
							new SessionTraits(catalogName, commitBehavior, SessionFlags.READ_WRITE)
						)
					) {
						session.goLiveAndClose();
					}
				});
				try {
					closeResult.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				} catch (TimeoutException ex) {
					throw new AssertionError("Implicit close after go-live did not finish for " + commitBehavior, ex);
				}
				assertEquals(CatalogState.ALIVE, evitaClient.getCatalogState(catalogName).orElseThrow());
			} finally {
				committer.shutdownNow();
				evitaClient.deleteCatalogIfExists(catalogName);
			}
		}

		/**
		 * Verifies that go-live resolves every commit milestone of the session with the versions the go-live reports,
		 * so a close waiting for any phase after go-live gets the go-live result.
		 *
		 * @param evitaClient the client connected to the dataset
		 * @throws Exception if go-live does not finish
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should resolve every commit milestone with the go-live versions")
		void shouldResolveEveryCommitMilestoneWithGoLiveVersions(@Nonnull EvitaClient evitaClient) throws Exception {
			final String catalogName = "goLiveMilestones";
			evitaClient.defineCatalog(catalogName);
			try {
				final EvitaClientSession session = evitaClient.createSession(
					new SessionTraits(catalogName, CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, SessionFlags.READ_WRITE)
				);
				final CommitVersions goLiveVersions = session.goLiveAndCloseWithProgress(null)
					.onCompletion()
					.toCompletableFuture()
					.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);

				final CommitProgress commitProgress = session.closeNowWithProgress();

				for (final CommitBehavior behavior : CommitBehavior.values()) {
					assertEquals(
						goLiveVersions,
						commitProgress.on(behavior).toCompletableFuture().getNow(null),
						() -> "the " + behavior + " milestone was not resolved with the go-live versions"
					);
				}
			} finally {
				evitaClient.deleteCatalogIfExists(catalogName);
			}
		}

	}

	/**
	 * Exercises close after catalog suspension has already terminated the server-side session.
	 */
	@Nested
	@DisplayName("force-closed session")
	class ForceClosedSession {

		/**
		 * Verifies implicit close reports termination instead of acknowledging a discarded write.
		 *
		 * @param evitaServer running gRPC server
		 * @param evitaClient client connected to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should reject implicit conflict-resolution close after rolling back a pending write")
		void shouldRejectImplicitCloseAfterForcedRollback(
			@Nonnull EvitaServer evitaServer,
			@Nonnull EvitaClient evitaClient
		) {
			final EvitaClientSession session = openWriteSession(
				evitaClient, CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION
			);
			final int primaryKey = upsertProduct(session);
			forceClose(evitaServer, session);

			assertFailsWithTermination("the implicit close", session::close);
			try (final EvitaSessionContract reader = evitaClient.createReadOnlySession(TEST_CATALOG)) {
				assertTrue(reader.getEntity(Entities.PRODUCT, primaryKey).isEmpty());
			}
		}

		/**
		 * Verifies the progress RPC supplies no milestones after a read-only session is terminated.
		 *
		 * @param evitaServer running gRPC server
		 * @param evitaClient client connected to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should fail all progress milestones of a force-closed read-only session")
		void shouldRejectProgressCloseOfForceClosedReadOnlySession(
			@Nonnull EvitaServer evitaServer,
			@Nonnull EvitaClient evitaClient
		) {
			final EvitaSessionContract session = evitaClient.createReadOnlySession(TEST_CATALOG);
			forceClose(evitaServer, session);
			final CommitProgress progress = session.closeNowWithProgress();
			for (final CommitBehavior behavior : CommitBehavior.values()) {
				assertFailsWithTermination(
					"the " + behavior + " milestone", () -> progress.on(behavior).toCompletableFuture().join()
				);
			}
		}

		/**
		 * Verifies close without progress reports termination for a write session without pending writes.
		 *
		 * @param evitaServer running gRPC server
		 * @param evitaClient client connected to the dataset
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should reject a single-response close of a force-closed change-free session")
		void shouldRejectSingleResponseCloseOfForceClosedChangeFreeSession(
			@Nonnull EvitaServer evitaServer,
			@Nonnull EvitaClient evitaClient
		) {
			final EvitaClientSession session = openWriteSession(evitaClient, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			forceClose(evitaServer, session);
			assertFailsWithTermination(
				"the single-response close",
				() -> session.closeNow(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE).toCompletableFuture().join()
			);
		}

	}

	/**
	 * Covers the server side of the contract with a session request built by hand, as any non-Java gRPC client builds
	 * it - the response echo and the commit behaviour of the session the server actually created.
	 */
	@Nested
	@DisplayName("gRPC session request")
	class SessionRequest {

		/**
		 * Verifies that the wire log persistence value configures WAL persistence in the server session.
		 *
		 * @param evitaServer running gRPC server
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should apply log persistence when the session request carries it")
		void shouldApplyLogPersistenceWhenSessionRequestCarriesIt(@Nonnull EvitaServer evitaServer) {
			final RawSessionObservation observation = createRawReadWriteSession(
				evitaServer,
				GrpcEvitaSessionRequest.newBuilder()
					.setCatalogName(TEST_CATALOG)
					.setCommitBehavior(GrpcCommitBehavior.WAIT_FOR_LOG_PERSISTENCE)
					.build()
			);
			assertAll(
				() -> assertEquals(
					GrpcCommitBehavior.WAIT_FOR_LOG_PERSISTENCE, observation.echoedInResponse(),
					"the session response echoes a commit behaviour other than the requested one"
				),
				() -> assertEquals(
					CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, observation.heldByServerSession(),
					"the server session was created with a commit behaviour other than the requested one"
				)
			);
		}

		/**
		 * Verifies that a session of a warming-up catalog applies the requested behaviour but echoes the server default.
		 * Released clients adopt the echo, and their go-live completes only the visibility milestone, so any other
		 * echo would leave such a client waiting after go-live.
		 *
		 * @param evitaServer running gRPC server
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should apply the requested behaviour but echo changes visible when the catalog is warming up")
		void shouldApplyRequestedBehaviorButEchoChangesVisibleWhenCatalogIsWarmingUp(@Nonnull EvitaServer evitaServer) {
			final String catalogName = "warmingUpCommitBehavior";
			final Evita evita = evitaServer.getEvita();
			evita.defineCatalog(catalogName);
			try {
				assertEquals(CatalogState.WARMING_UP, evita.getCatalogState(catalogName).orElseThrow());
				final RawSessionObservation observation = createRawReadWriteSession(
					evitaServer,
					GrpcEvitaSessionRequest.newBuilder()
						.setCatalogName(catalogName)
						.setCommitBehavior(GrpcCommitBehavior.WAIT_FOR_LOG_PERSISTENCE)
						.build()
				);
				assertAll(
					() -> assertEquals(
						GrpcCommitBehavior.WAIT_FOR_CHANGES_VISIBLE, observation.echoedInResponse(),
						"the session response of a warming-up catalog echoes a commit behaviour other than the default"
					),
					() -> assertEquals(
						CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, observation.heldByServerSession(),
						"the server session of a warming-up catalog does not hold the requested commit behaviour"
					)
				);
			} finally {
				evita.deleteCatalogIfExists(catalogName);
			}
		}

		/**
		 * Verifies the engine default for a request without the field.
		 *
		 * @param evitaServer running gRPC server
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should apply changes visible when the session request carries no commit behaviour")
		void shouldApplyChangesVisibleWhenSessionRequestCarriesNoCommitBehavior(@Nonnull EvitaServer evitaServer) {
			final RawSessionObservation observation = createRawReadWriteSession(
				evitaServer,
				GrpcEvitaSessionRequest.newBuilder()
					.setCatalogName(TEST_CATALOG)
					.build()
			);
			assertAll(
				() -> assertEquals(GrpcCommitBehavior.WAIT_FOR_CHANGES_VISIBLE, observation.echoedInResponse()),
				() -> assertEquals(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, observation.heldByServerSession())
			);
		}

		/**
		 * Verifies that an explicitly selected zero enum value has its own wire representation.
		 */
		@Test
		@DisplayName("should encode explicit conflict resolution differently from absent commit behaviour")
		void shouldEncodeExplicitConflictResolutionDifferentlyFromAbsentCommitBehavior() {
			final GrpcEvitaSessionRequest absent = GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.build();
			final GrpcEvitaSessionRequest explicitZero = absent.toBuilder()
				.setCommitBehavior(GrpcCommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION)
				.build();
			assertFalse(Arrays.equals(absent.toByteArray(), explicitZero.toByteArray()));
		}

		/**
		 * Verifies that the server applies and echoes the explicit zero enum value.
		 *
		 * @param evitaServer running gRPC server
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should apply explicit conflict resolution when the session request carries it")
		void shouldApplyConflictResolutionWhenSessionRequestCarriesIt(@Nonnull EvitaServer evitaServer) {
			final RawSessionObservation observation = createRawReadWriteSession(
				evitaServer,
				GrpcEvitaSessionRequest.newBuilder()
					.setCatalogName(TEST_CATALOG)
					.setCommitBehavior(GrpcCommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION)
					.build()
			);
			assertAll(
				() -> assertEquals(GrpcCommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, observation.echoedInResponse()),
				() -> assertEquals(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, observation.heldByServerSession())
			);
		}

		/**
		 * Verifies that an unknown numeric enum value is rejected by both session creation endpoints.
		 *
		 * @param evitaServer running gRPC server
		 */
		@Test
		@UseDataSet(DATA_SET_COMMIT_BEHAVIOR)
		@DisplayName("should reject an unknown commit behaviour in session requests")
		void shouldRejectUnrecognizedCommitBehavior(@Nonnull EvitaServer evitaServer) {
			final EvitaServiceBlockingStub service = rawSessionService(evitaServer);
			final GrpcEvitaSessionRequest request = GrpcEvitaSessionRequest.newBuilder()
				.setCatalogName(TEST_CATALOG)
				.setCommitBehaviorValue(99)
				.build();
			assertAll(
				() -> assertEquals(
					Status.Code.INVALID_ARGUMENT,
					assertThrows(StatusRuntimeException.class, () -> service.createReadWriteSession(request))
						.getStatus().getCode()
				),
				() -> assertEquals(
					Status.Code.INVALID_ARGUMENT,
					assertThrows(StatusRuntimeException.class, () -> service.createReadOnlySession(request))
						.getStatus().getCode()
				)
			);
		}
	}

	/**
	 * Opens a read-write session with the specified default commit phase.
	 *
	 * @param client client connected to the dataset
	 * @param behavior default commit phase
	 * @return the new session
	 */
	@Nonnull
	private static EvitaClientSession openWriteSession(@Nonnull EvitaClient client, @Nonnull CommitBehavior behavior) {
		return client.createSession(new SessionTraits(TEST_CATALOG, behavior, SessionFlags.READ_WRITE));
	}

	/**
	 * Force-closes the server session through the catalog suspension path and reopens catalog admission.
	 *
	 * @param evitaServer running gRPC server
	 * @param session client session whose server counterpart is expected to be terminated
	 */
	private static void forceClose(@Nonnull EvitaServer evitaServer, @Nonnull EvitaSessionContract session) {
		final Evita evita = evitaServer.getEvita();
		final SessionRegistry registry = evita.getCatalogSessionRegistry(TEST_CATALOG).orElseThrow();
		try {
			evita.closeAllSessionsAndSuspend(TEST_CATALOG, SuspendOperation.REJECT);
			assertTrue(evita.wasSessionForcefullyClosedForCatalog(TEST_CATALOG, session.getId()));
		} finally {
			registry.resumeOperations();
		}
	}

	/**
	 * Asserts that the operation fails because the session was terminated.
	 *
	 * @param operation what the operation is, for the failure message
	 * @param call the operation, expected to throw a {@link CompletionException} caused by session termination
	 */
	private static void assertFailsWithTermination(@Nonnull String operation, @Nonnull Executable call) {
		final CompletionException failure = assertThrows(
			CompletionException.class, call, () -> operation + " did not fail"
		);
		assertInstanceOf(
			InstanceTerminatedException.class, failure.getCause(),
			() -> operation + " failed for a reason other than session termination"
		);
	}

	/**
	 * Creates a read-write session through the client with the passed commit behaviour and returns the commit
	 * behaviour the session reports.
	 *
	 * @param evitaClient the client to create the session with
	 * @param requested   the commit behaviour the session is created with
	 * @return the commit behaviour the created session reports
	 */
	@Nonnull
	private static CommitBehavior commitBehaviorReportedBySession(
		@Nonnull EvitaClient evitaClient,
		@Nonnull CommitBehavior requested
	) {
		// READ_WRITE explicitly - the client puts the commit behaviour on the wire for read-write sessions only
		try (
			final EvitaSessionContract session = evitaClient.createSession(
				new SessionTraits(TEST_CATALOG, requested, SessionFlags.READ_WRITE)
			)
		) {
			return session.getCommitBehavior();
		}
	}

	/**
	 * Commits one product through synchronous `updateCatalog`, which closes its session implicitly.
	 *
	 * @param client the client to commit through
	 * @param requested the commit behaviour passed to `updateCatalog`
	 */
	private static void updateCatalogClosingImplicitly(
		@Nonnull EvitaClient client,
		@Nonnull CommitBehavior requested
	) {
		// typed as a Consumer, so the method reference binds the overload that returns no result
		final Consumer<EvitaSessionContract> updater = EvitaClientCommitBehaviorTest::upsertProduct;
		client.updateCatalog(TEST_CATALOG, updater, requested);
	}

	/**
	 * Upserts a product with a primary key no other commit of this class uses, so the transaction carries a change.
	 *
	 * @param session the read-write session to upsert in
	 * @return the primary key of the upserted product
	 */
	private static int upsertProduct(@Nonnull EvitaSessionContract session) {
		final int primaryKey = PRIMARY_KEY_SEQUENCE.incrementAndGet();
		session.upsertEntity(
			session.createNewEntity(Entities.PRODUCT, primaryKey)
				.setAttribute(ATTRIBUTE_CODE, "product-" + primaryKey)
		);
		return primaryKey;
	}

	/**
	 * Checks that synchronous close blocks while its phase is withheld and returns with the next phase still held.
	 *
	 * @param evitaServer running gRPC server
	 * @param commit synchronous commit to run
	 * @param requestedPhase the phase that releases the close
	 * @param nextPhase the following phase, or null when the requested phase is final
	 * @throws Exception if the asynchronous commit cannot be observed
	 */
	private static void assertCloseAtPhase(
		@Nonnull EvitaServer evitaServer,
		@Nonnull Consumer<EvitaClient> commit,
		@Nonnull GrpcTransactionPhase requestedPhase,
		@Nullable GrpcTransactionPhase nextPhase
	) throws Exception {
		final CompletableFuture<Void> commitResult = new CompletableFuture<>();
		final PhaseWithholdingInterceptor requested =
			new PhaseWithholdingInterceptor(requestedPhase, commitResult, nextPhase != null);
		final PhaseWithholdingInterceptor next =
			nextPhase == null ? null : new PhaseWithholdingInterceptor(nextPhase, commitResult, false);
		final PhaseWithholdingInterceptor stream = next == null ? requested : next;
		final AtomicReference<Thread> committerThread = new AtomicReference<>();
		final ExecutorService committer = Executors.newSingleThreadExecutor(task -> {
			final Thread thread = Thread.ofPlatform().daemon().name("test-committer").unstarted(task);
			committerThread.set(thread);
			return thread;
		});
		try (
			final EvitaClient client = new EvitaClient(
				clientConfiguration(evitaServer),
				builder -> {
					builder.intercept(new DefaultCommitBehaviorEchoInterceptor());
					// Inbound callbacks reach the first registered gate first.
					if (next != null) {
						builder.intercept(next);
					}
					builder.intercept(requested);
				}
			)
		) {
			commitResult.completeAsync(() -> {
				commit.accept(client);
				return null;
			}, committer);
			final Thread thread = committerThread.get();
			try {
				requested.awaitWithheld(stream, thread);
				assertThrows(
					TimeoutException.class,
					() -> commitResult.get(CONTROL_WINDOW_MILLIS, TimeUnit.MILLISECONDS),
					() -> "close returned before " + requestedPhase + " was delivered"
				);
				if (next != null) {
					next.awaitWithheld(stream, thread);
				}
				requested.release();
				try {
					commitResult.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				} catch (TimeoutException ex) {
					throw new AssertionError("close did not return after " + requestedPhase, ex);
				} catch (ExecutionException ex) {
					if (ex.getCause() instanceof AssertionError assertion) {
						throw assertion;
					}
					throw ex;
				}
			} finally {
				requested.release();
				if (next != null) {
					next.release();
				}
			}
		} finally {
			committer.shutdownNow();
		}
	}

	/**
	 * Creates a read-write session with a hand-built request, reads the commit behaviour the server echoed and the one
	 * its session holds, and terminates the session.
	 *
	 * @param evitaServer the server to call
	 * @param request     the session request to send
	 * @return what was observed
	 * @throws StatusRuntimeException if the gRPC request fails
	 */
	@Nonnull
	private static RawSessionObservation createRawReadWriteSession(
		@Nonnull EvitaServer evitaServer,
		@Nonnull GrpcEvitaSessionRequest request
	) {
		final EvitaServiceBlockingStub evitaService = rawSessionService(evitaServer);
		final GrpcEvitaSessionResponse response = evitaService.createReadWriteSession(request);
		try {
			return new RawSessionObservation(
				response.getCommitBehaviour(),
				evitaServer.getEvita()
					.getSessionById(UUIDUtil.uuid(response.getSessionId()))
					.map(EvitaSessionContract::getCommitBehavior)
					.orElse(null)
			);
		} finally {
			evitaService.terminateSession(
				GrpcEvitaSessionTerminationRequest.newBuilder()
					.setSessionId(response.getSessionId())
					.build()
			);
		}
	}

	/**
	 * Builds a blocking stub for sending session requests directly to the running server.
	 *
	 * @param evitaServer running gRPC server
	 * @return the session creation service stub
	 */
	@Nonnull
	private static EvitaServiceBlockingStub rawSessionService(@Nonnull EvitaServer evitaServer) {
		final GrpcClientBuilder clientBuilder = TestGrpcClientBuilderCreator.getBuilder(
			new ClientSessionInterceptor(EvitaClientConfiguration.builder().build().clientId(), null),
			evitaServer.getExternalApiServer()
		);
		return clientBuilder.build(EvitaServiceBlockingStub.class);
	}

	/**
	 * Builds an {@link EvitaClientConfiguration} pointing at the running server's gRPC endpoint.
	 *
	 * @param evitaServer the server to connect to
	 * @return the configuration
	 */
	@Nonnull
	private static EvitaClientConfiguration clientConfiguration(@Nonnull EvitaServer evitaServer) {
		final ApiOptions apiOptions = evitaServer.getExternalApiServer().getApiOptions();
		final HostDefinition grpcHost = apiOptions.getEndpointConfiguration(GrpcProvider.CODE).getHost()[0];
		final HostDefinition systemHost = apiOptions.getEndpointConfiguration(SystemProvider.CODE).getHost()[0];

		final String serverCertificates = apiOptions.certificate().getFolderPath().toString();
		final int lastDash = serverCertificates.lastIndexOf('-');
		final Path clientCertificates = Path.of(serverCertificates.substring(0, lastDash) + "-client");

		return EvitaClientConfiguration
			.builder()
			.host(grpcHost.hostAddress())
			.port(grpcHost.port())
			.systemApiPort(systemHost.port())
			.tls(
				ClientTlsOptions.builder()
					.mtlsEnabled(false)
					.certificateFolderPath(clientCertificates)
					.certificateFileName(Path.of(CertificateUtils.getGeneratedClientCertificateFileName()))
					.certificateKeyFileName(
						Path.of(CertificateUtils.getGeneratedClientCertificatePrivateKeyFileName())
					)
					.build()
			)
			.timeouts(
				ClientTimeoutOptions.builder()
					.timeout(1, TimeUnit.MINUTES)
					.build()
			)
			.build();
	}

	/**
	 * The commit behaviour of a session created with a hand-built request, as seen from both ends.
	 *
	 * @param echoedInResponse    the commit behaviour echoed in the session response
	 * @param heldByServerSession the commit behaviour of the session the server created, or null when the server
	 *                            holds no session with the returned id
	 */
	private record RawSessionObservation(
		@Nonnull GrpcCommitBehavior echoedInResponse,
		@Nullable CommitBehavior heldByServerSession
	) {
	}

	/**
	 * Withholds a selected progress phase and every subsequent event until {@link #release()} is called.
	 *
	 * The events are queued and replayed rather than blocked in place, so no transport thread is parked while the
	 * test looks. The replay pushes the request context the events arrived in, because the client's stream observer
	 * reads it to restart the response deadline.
	 */
	private static final class PhaseWithholdingInterceptor implements ClientInterceptor {
		private static final String CLOSE_WITH_PROGRESS_METHOD =
			EvitaSessionServiceGrpc.getCloseWithProgressMethod().getFullMethodName();
		/**
		 * The phase whose progress message starts withholding.
		 */
		private final GrpcTransactionPhase phase;
		/**
		 * Whether to request an extra message so the next phase can arrive while this phase is withheld.
		 */
		private final boolean requestAhead;
		/**
		 * Guards the withheld deliveries and stream observations shared by the transport and test threads.
		 */
		private final ReentrantLock lock = new ReentrantLock();
		/**
		 * Completes with {@link #phase} once its message is withheld.
		 */
		private final CompletableFuture<GrpcTransactionPhase> withheld = new CompletableFuture<>();
		/**
		 * Completes when the worker running the synchronous commit returns or throws.
		 */
		private final CompletableFuture<Void> commitResult;
		/**
		 * Resolves to the withheld phase or the commit's outcome, whichever occurs first.
		 */
		private final CompletableFuture<Object> withheldOrCommit;
		/**
		 * All progress phases received by this gate in order, guarded by {@link #lock}.
		 */
		private final List<GrpcTransactionPhase> receivedPhases = new ArrayList<>(3);
		/**
		 * The stream's final status, or `null` until it arrives. Guarded by {@link #lock}.
		 */
		@Nullable private Status closeStatus;
		/**
		 * Deliveries withheld so far, in arrival order; guarded by {@link #lock}.
		 */
		private final List<Runnable> heldEvents = new ArrayList<>(2);
		/**
		 * Whether {@link #release()} has run - from then on every event is delivered at once; guarded by {@link #lock}.
		 */
		private boolean released;

		/**
		 * Creates a gate for one message in the progress stream.
		 *
		 * @param phase the phase to withhold
		 * @param commitResult completion of the synchronous commit
		 * @param requestAhead whether to permit one more message while this phase is withheld
		 */
		PhaseWithholdingInterceptor(
			@Nonnull GrpcTransactionPhase phase, @Nonnull CompletableFuture<Void> commitResult, boolean requestAhead
		) {
			this.phase = phase;
			this.commitResult = commitResult;
			this.requestAhead = requestAhead;
			this.withheldOrCommit = CompletableFuture.anyOf(this.withheld, this.commitResult);
		}

		/**
		 * Waits for the configured phase to be withheld, reporting an early commit or a timeout.
		 *
		 * @param stream first gate to receive stream events, providing the full stream observations
		 * @param committer worker running the synchronous commit
		 * @throws InterruptedException if interrupted while waiting
		 * @throws AssertionError if the commit completes first or the wait times out
		 */
		void awaitWithheld(@Nonnull PhaseWithholdingInterceptor stream, @Nonnull Thread committer)
			throws InterruptedException {
			try {
				if (this.withheldOrCommit.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS) == null) {
					throw new AssertionError(
						"close returned before " + this.phase + " was delivered. " + stream.describeStream()
					);
				}
			} catch (ExecutionException ex) {
				throw new AssertionError(
					"commit failed while waiting for " + this.phase + ". " + stream.describeStream(),
					ExceptionUtils.unwrapCompletionWrappers(ex)
				);
			} catch (TimeoutException ex) {
				final boolean commitRunning = !this.commitResult.isDone();
				final StringBuilder stack = new StringBuilder(512);
				for (final StackTraceElement frame : committer.getStackTrace()) {
					stack.append("\n\tat ").append(frame);
				}
				throw new AssertionError(
					"timed out waiting for " + this.phase + ". " + stream.describeStream() +
						" Commit still running: " + commitRunning + ". " + committer.getName() + " stack:" + stack,
					ex
				);
			}
		}

		/**
		 * Takes a snapshot of the stream observations for an assertion message.
		 *
		 * @return the received phases and the close status, including whether it has arrived
		 */
		@Nonnull
		private String describeStream() {
			this.lock.lock();
			try {
				return "Phases received: " + this.receivedPhases + ". Stream close status: " +
					(this.closeStatus == null ? "not received" : this.closeStatus) + ".";
			} finally {
				this.lock.unlock();
			}
		}

		/**
		 * Delivers every withheld event in its original order and lets all later events through. Idempotent.
		 */
		void release() {
			this.lock.lock();
			try {
				if (!this.released) {
					this.released = true;
					for (Runnable heldEvent : this.heldEvents) {
						heldEvent.run();
					}
					this.heldEvents.clear();
				}
			} finally {
				this.lock.unlock();
			}
		}

		/**
		 * Routes the close progress stream through this gate.
		 *
		 * @param method the call descriptor
		 * @param callOptions the call options
		 * @param next the next channel in the interceptor chain
		 * @param <ReqT> the request type
		 * @param <RespT> the response type
		 * @return the call, routed through the gate for close progress
		 */
		@Nonnull
		@Override
		public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
			@Nonnull MethodDescriptor<ReqT, RespT> method, @Nonnull CallOptions callOptions, @Nonnull Channel next
		) {
			final ClientCall<ReqT, RespT> call = next.newCall(method, callOptions);
			if (!CLOSE_WITH_PROGRESS_METHOD.equals(method.getFullMethodName())) {
				return call;
			}
			return new SimpleForwardingClientCall<>(call) {
				/**
				 * Installs the listener that routes stream events through the gate.
				 *
				 * @param responseListener the original response listener
				 * @param headers the call headers
				 */
				@Override
				public void start(@Nonnull Listener<RespT> responseListener, @Nonnull Metadata headers) {
					super.start(new WithholdingListener<>(responseListener), headers);
					if (PhaseWithholdingInterceptor.this.requestAhead) {
						// The stub ordinarily requests its next message only after the listener gets this one.
						super.request(1);
					}
				}
			};
		}

		/**
		 * Either queues the event - when it carries the selected phase or follows an event already queued - or
		 * delivers it at once.
		 *
		 * @param receivedPhase the progress phase, or null for an event without a phase
		 * @param status the stream's final status, or null for a message event
		 * @param delivery the delivery of the event to the original listener
		 */
		private void withholdOrDeliver(
			@Nullable GrpcTransactionPhase receivedPhase, @Nullable Status status, @Nonnull Runnable delivery
		) {
			final ClientRequestContext context = ClientRequestContext.currentOrNull();
			final boolean startsWithholding = receivedPhase == this.phase;
			final boolean deliverNow;
			this.lock.lock();
			try {
				if (receivedPhase != null) {
					this.receivedPhases.add(receivedPhase);
				}
				if (status != null) {
					this.closeStatus = status;
				}
				if (!this.released && (startsWithholding || !this.heldEvents.isEmpty())) {
					this.heldEvents.add(
						() -> {
							if (context == null) {
								delivery.run();
							} else {
								try (final SafeCloseable ignored = context.push()) {
									delivery.run();
								}
							}
						}
					);
					deliverNow = false;
				} else {
					deliverNow = true;
				}
			} finally {
				this.lock.unlock();
			}
			if (deliverNow) {
				delivery.run();
			} else if (startsWithholding) {
				this.withheld.complete(this.phase);
			}
		}

		/**
		 * Listener routing every message and the close of the stream through
		 * {@link #withholdOrDeliver(GrpcTransactionPhase, Status, Runnable)}.
		 *
		 * @param <RespT> type of the stream messages
		 */
		private final class WithholdingListener<RespT> extends SimpleForwardingClientCallListener<RespT> {

			/**
			 * Creates a listener around the original response listener.
			 *
			 * @param delegate the original response listener
			 */
			WithholdingListener(@Nonnull ClientCall.Listener<RespT> delegate) {
				super(delegate);
			}

			/**
			 * Routes each progress message through the gate.
			 *
			 * @param message the received stream message
			 */
			@Override
			public void onMessage(@Nonnull RespT message) {
				withholdOrDeliver(
					message instanceof GrpcCloseWithProgressResponse response ? response.getFinishedPhase() : null,
					null,
					() -> delegate().onMessage(message)
				);
			}

			/**
			 * Routes the end of the stream behind any withheld messages.
			 *
			 * @param status the stream's final status
			 * @param trailers the stream's trailing metadata
			 */
			@Override
			public void onClose(@Nonnull Status status, @Nonnull Metadata trailers) {
				withholdOrDeliver(null, status, () -> delegate().onClose(status, trailers));
			}
		}
	}

	/**
	 * Simulates the default echo returned by a server that ignores the request's commit behaviour.
	 */
	private static final class DefaultCommitBehaviorEchoInterceptor implements ClientInterceptor {

		/**
		 * Replaces the read-write session response's commit behaviour with the server default.
		 *
		 * @param method the call descriptor
		 * @param callOptions the call options
		 * @param next the next channel in the interceptor chain
		 * @param <ReqT> the request type
		 * @param <RespT> the response type
		 * @return the call with the default echo when it creates a read-write session
		 */
		@Nonnull
		@Override
		public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
			@Nonnull MethodDescriptor<ReqT, RespT> method, @Nonnull CallOptions callOptions, @Nonnull Channel next
		) {
			final ClientCall<ReqT, RespT> call = next.newCall(method, callOptions);
			final String createSessionMethod = EvitaServiceGrpc.getCreateReadWriteSessionMethod().getFullMethodName();
			if (!createSessionMethod.equals(method.getFullMethodName())) {
				return call;
			}
			return new SimpleForwardingClientCall<>(call) {
				/**
				 * Installs the listener that rewrites the response.
				 *
				 * @param responseListener the original response listener
				 * @param headers the call headers
				 */
				@Override
				public void start(@Nonnull Listener<RespT> responseListener, @Nonnull Metadata headers) {
					super.start(new SimpleForwardingClientCallListener<>(responseListener) {
						/**
						 * Delivers the created session response with the default commit behaviour.
						 *
						 * @param message the session creation response
						 */
						@Override
						@SuppressWarnings("unchecked")
						public void onMessage(@Nonnull RespT message) {
							final GrpcEvitaSessionResponse response = (GrpcEvitaSessionResponse) message;
							super.onMessage(
								(RespT) response.toBuilder()
									.setCommitBehaviour(GrpcCommitBehavior.WAIT_FOR_CHANGES_VISIBLE)
									.build()
							);
						}
					}, headers);
				}
			};
		}
	}

}
