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

package io.evitadb.externalApi.grpc.services;

import com.google.protobuf.Empty;
import com.linecorp.armeria.client.grpc.GrpcClientBuilder;
import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.engine.ExpandedEngineState;
import io.evitadb.core.exception.CatalogTransitioningException;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.driver.interceptor.ClientSessionInterceptor.SessionIdHolder;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.*;
import io.evitadb.externalApi.grpc.generated.EvitaServiceGrpc.EvitaServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.EvitaServiceGrpc.EvitaServiceStub;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceStub;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.Entities;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.VersionUtils.SemVer;
import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the catalog lifecycle procedures of the gRPC `EvitaService` the way a client without the Java driver uses
 * them. The driver sends every engine mutation through `ApplyMutationWithProgress`, so the dedicated procedures -
 * `MakeCatalogAlive`, `DeactivateCatalog`, `RenameCatalogWithProgress` and the others - are the contract of all the
 * other clients, and nothing else in the product calls them.
 *
 * Each procedure exists as a unary call and as a stream reporting progress. Both must lead to the same catalog state
 * and refuse the same requests with the same status, so the tests run one scenario through both variants.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("EvitaService catalog lifecycle procedures")
@ExtendWith(EvitaParameterResolver.class)
@Tag(GRPC)
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
class EvitaServiceCatalogLifecycleTest {
	private static final String LIFECYCLE_SERVER = "EvitaServiceCatalogLifecycleTest";
	/**
	 * Upper bound of every wait for a signal that must arrive - the wait returns as soon as it does.
	 */
	private static final long AWAIT_TIMEOUT_SECONDS = 30L;
	/**
	 * How long a stalled operation is left running. The service sends an intermediate progress update at most once per
	 * second, so only an operation that outlasts this interval reports its progress more than once.
	 */
	private static final long LONGER_THAN_PROGRESS_INTERVAL_MILLIS = 1_200L;

	/**
	 * Starts one server shared by all tests of this class. Each test creates its own catalogs and removes them again.
	 *
	 * @param evitaServer the running server
	 * @return the builder of gRPC clients connected to the server
	 */
	@DataSet(
		value = LIFECYCLE_SERVER, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, readOnly = false,
		destroyAfterClass = true
	)
	static DataCarrier initDataSet(@Nonnull EvitaServer evitaServer) {
		return new DataCarrier(
			"clientBuilder",
			TestGrpcClientBuilderCreator.getBuilder(
				new ClientSessionInterceptor(
					EvitaClientConfiguration.builder().build().clientId(), new SemVer(2025, 4)
				),
				evitaServer.getExternalApiServer()
			)
		);
	}

	/**
	 * Creates a warming-up catalog that holds one brand.
	 *
	 * @param evita       the engine behind the server
	 * @param catalogName the name of the new catalog
	 */
	private static void createCatalogWithOneBrand(@Nonnull Evita evita, @Nonnull String catalogName) {
		evita.defineCatalog(catalogName);
		evita.updateCatalog(
			catalogName,
			session -> {
				session.defineEntitySchema(Entities.BRAND).withoutGeneratedPrimaryKey().updateVia(session);
				session.upsertEntity(session.createNewEntity(Entities.BRAND, 1));
			}
		);
	}

	/**
	 * Counts the brands a reader of the catalog sees.
	 *
	 * @param evita       the engine behind the server
	 * @param catalogName the catalog to query
	 * @return the number of brands in the catalog
	 */
	private static int countBrands(@Nonnull Evita evita, @Nonnull String catalogName) {
		return evita.queryCatalog(catalogName, session -> {
			return session.getEntityCollectionSize(Entities.BRAND);
		});
	}

	/**
	 * Counts the messages that announce a finished operation.
	 *
	 * @param messages the messages received from a progress stream
	 * @return the number of messages carrying 100 %
	 */
	private static long countFinalMessages(@Nonnull List<GrpcApplyMutationWithProgressResponse> messages) {
		return messages.stream().filter(it -> it.getProgressInPercent() == 100).count();
	}

	/**
	 * Changes the live view after a mutation has been accepted so that its worker sees the transition.
	 *
	 * @param evita the engine carrying out the mutation
	 * @param ready the engine state that accepted the mutation
	 * @param catalog the catalog whose live view is changing
	 */
	private static void showCatalogAsTransitioning(
		@Nonnull Evita evita, @Nonnull ExpandedEngineState ready, @Nonnull String catalog
	) {
		final CatalogState transitioning = CatalogState.BEING_DEACTIVATED;
		evita.setNextEngineState(ExpandedEngineState.builder(ready)
			.withVersion(ready.version())
			.withCatalog(evita.getCatalogFolderContext().createUnusableCatalog(
				catalog, transitioning,
				(name, folder, root) -> new CatalogTransitioningException(name, folder, root, transitioning)
			))
			.build());
	}

	/**
	 * A catalog must reach the state the client asked for, whichever variant of the procedure it called.
	 */
	@Nested
	@DisplayName("accepted transitions")
	class AcceptedTransitions {

		/**
		 * Leads one catalog through every transition and checks after each of them what a client can see: the state
		 * of the catalog, whether it can be written to and the data it holds. Every step changes something, so
		 * a procedure that carries out the transition of its neighbour or none at all is found out.
		 *
		 * @param variant       the variant of the procedures to call
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@ParameterizedTest
		@EnumSource(Variant.class)
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should lead the catalog to the requested state")
		void shouldLeadCatalogToRequestedState(
			@Nonnull Variant variant, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			try (final LifecycleClient client = new LifecycleClient(variant, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "original");
				assertEquals(GrpcCatalogState.WARMING_UP, client.getCatalogState("original"));

				client.performSuccessfully(Transition.MAKE_ALIVE, "original");
				assertEquals(GrpcCatalogState.ALIVE, client.getCatalogState("original"));

				client.performSuccessfully(Transition.DUPLICATE, "original", "copy");
				assertEquals(GrpcCatalogState.INACTIVE, client.getCatalogState("copy"), "a copy is created inactive");
				assertEquals(GrpcCatalogState.ALIVE, client.getCatalogState("original"), "the original keeps serving");

				client.performSuccessfully(Transition.MAKE_IMMUTABLE, "original");
				assertEquals(
					Code.INVALID_ARGUMENT, client.openAndCloseReadWriteSession("original").getCode(),
					"a read-only catalog must refuse a read-write session"
				);

				client.performSuccessfully(Transition.MAKE_MUTABLE, "original");
				assertEquals(
					Code.OK, client.openAndCloseReadWriteSession("original").getCode(),
					"a writable catalog must accept a read-write session"
				);
				// from here on the original and its copy differ, which tells them apart in the steps below
				evita.updateCatalog(
					"original",
					session -> {
						session.upsertEntity(session.createNewEntity(Entities.BRAND, 2));
					}
				);

				client.performSuccessfully(Transition.DEACTIVATE, "original");
				assertEquals(GrpcCatalogState.INACTIVE, client.getCatalogState("original"));

				client.performSuccessfully(Transition.ACTIVATE, "original");
				assertEquals(GrpcCatalogState.ALIVE, client.getCatalogState("original"));
				assertEquals(2, countBrands(evita, "original"), "activation must load everything written before");

				client.performSuccessfully(Transition.RENAME, "original", "renamed");
				assertNull(client.getCatalogState("original"), "the old name must be free");
				assertEquals(GrpcCatalogState.ALIVE, client.getCatalogState("renamed"));
				assertEquals(2, countBrands(evita, "renamed"));

				client.performSuccessfully(Transition.ACTIVATE, "copy");
				assertEquals(1, countBrands(evita, "copy"), "the copy must hold the data of the moment it was made");

				client.performSuccessfully(Transition.REPLACE, "renamed", "copy");
				assertNull(client.getCatalogState("renamed"), "the catalog that took over must lose its former name");
				assertEquals(GrpcCatalogState.ALIVE, client.getCatalogState("copy"));
				assertEquals(2, countBrands(evita, "copy"), "the target name must serve the data of the other catalog");
			}
		}

		/**
		 * Verifies that both entry points can set the read-only flag while a catalog is unloaded.
		 *
		 * @param variant       the variant of the procedures to call
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@ParameterizedTest
		@EnumSource(Variant.class)
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should set read-only mode on an inactive catalog")
		void shouldSetReadOnlyModeWhenCatalogIsInactive(
			@Nonnull Variant variant, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			try (final LifecycleClient client = new LifecycleClient(variant, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "dormant");
				evita.deactivateCatalog("dormant");

				client.performSuccessfully(Transition.MAKE_IMMUTABLE, "dormant");
				assertTrue(evita.getEngineState().isReadOnly("dormant"));
				client.performSuccessfully(Transition.MAKE_MUTABLE, "dormant");
				client.performSuccessfully(Transition.MAKE_IMMUTABLE_BY_MUTATION, "dormant");
				assertTrue(evita.getEngineState().isReadOnly("dormant"));
				assertEquals(GrpcCatalogState.INACTIVE, client.getCatalogState("dormant"));
			}
		}

	}

	/**
	 * A request that cannot be carried out must reach the client as `INVALID_ARGUMENT` - the status that tells it to
	 * change the request - and must leave the catalogs as they were.
	 */
	@Nested
	@DisplayName("refused transitions")
	class RefusedTransitions {

		/**
		 * Sends every procedure a request it has to refuse: an unknown catalog, a catalog in a state the transition
		 * does not start from and a name that is already taken.
		 *
		 * @param variant       the variant of the procedures to call
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@ParameterizedTest
		@EnumSource(Variant.class)
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should refuse a transition the catalog cannot make and keep serving")
		void shouldRefuseImpossibleTransition(
			@Nonnull Variant variant, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			try (final LifecycleClient client = new LifecycleClient(variant, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "serving");
				evita.makeCatalogAlive("serving");
				createCatalogWithOneBrand(evita, "dormant");
				evita.deactivateCatalog("dormant");

				assertAll(
					"unknown catalog",
					() -> client.assertRefused(Transition.MAKE_ALIVE, "nonexistent", null),
					() -> client.assertRefused(Transition.MAKE_IMMUTABLE, "nonexistent", null),
					() -> client.assertRefused(Transition.MAKE_MUTABLE, "nonexistent", null),
					() -> client.assertRefused(Transition.DEACTIVATE, "nonexistent", null),
					() -> client.assertRefused(Transition.ACTIVATE, "nonexistent", null),
					() -> client.assertRefused(Transition.DUPLICATE, "nonexistent", "unclaimed"),
					() -> client.assertRefused(Transition.RENAME, "nonexistent", "unclaimed"),
					() -> client.assertRefused(Transition.REPLACE, "nonexistent", "serving")
				);
				assertAll(
					"catalog in another state",
					() -> client.assertRefused(Transition.MAKE_ALIVE, "serving", null),
					() -> client.assertRefused(Transition.ACTIVATE, "serving", null),
					() -> client.assertRefused(Transition.DEACTIVATE, "dormant", null),
					() -> client.assertRefused(Transition.DUPLICATE, "dormant", "unclaimed")
				);
				assertAll(
					"name already taken",
					() -> client.assertRefused(Transition.DUPLICATE, "serving", "dormant"),
					() -> client.assertRefused(Transition.RENAME, "serving", "dormant")
				);

				assertEquals(GrpcCatalogState.ALIVE, client.getCatalogState("serving"));
				assertEquals(1, countBrands(evita, "serving"));
				assertEquals(GrpcCatalogState.INACTIVE, client.getCatalogState("dormant"));
				assertNull(client.getCatalogState("nonexistent"));
				assertNull(client.getCatalogState("unclaimed"));
				// the refusals must not leave the catalog locked for the next request
				client.performSuccessfully(Transition.DEACTIVATE, "serving");
				assertEquals(GrpcCatalogState.INACTIVE, client.getCatalogState("serving"));
			}
		}

		/**
		 * Lets the worker encounter an unusable catalog after the server has accepted each mutation.
		 *
		 * @param variant the variant of the procedures to call
		 * @param evita the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 * @throws Exception if the client call cannot finish
		 */
		@ParameterizedTest
		@EnumSource(Variant.class)
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should explain why a mutability change failed after the engine accepted it")
		void shouldExplainFailureWhenAcceptedCatalogBecomesUnavailable(
			@Nonnull Variant variant, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) throws Exception {
			try (final LifecycleClient client = new LifecycleClient(variant, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "dormant");
				for (final Transition transition : List.of(
					Transition.MAKE_IMMUTABLE, Transition.MAKE_IMMUTABLE_BY_MUTATION
				)) {
					final ExpandedEngineState ready = evita.getEngineState();
					try {
						final CompletableFuture<Void> refused;
						try (final StalledEngine ignored = new StalledEngine(evita)) {
							refused = CompletableFuture.runAsync(
								() -> client.assertRefused(transition, "dormant", null)
							);
							await().atMost(AWAIT_TIMEOUT_SECONDS, SECONDS)
								.until(() -> evita.getEngineMutationProgress("dormant").isPresent());
							showCatalogAsTransitioning(evita, ready, "dormant");
						}
						refused.get(AWAIT_TIMEOUT_SECONDS, SECONDS);
					} finally {
						evita.setNextEngineState(ready);
					}
				}
			}
		}

		/**
		 * A request that carries no mutation is a mistake of the client.
		 *
		 * @param variant       the variant of the procedures to call
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@ParameterizedTest
		@EnumSource(Variant.class)
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should refuse a request that carries no mutation")
		void shouldRefuseRequestWithoutMutation(
			@Nonnull Variant variant, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			try (final LifecycleClient client = new LifecycleClient(variant, evita, clientBuilder)) {
				assertEquals(
					Code.INVALID_ARGUMENT, client.perform(Transition.NO_MUTATION, "unused", null).getCode()
				);
			}
		}

	}

	/** Exercises session lifecycle calls that are exempt from the interceptor's session check. */
	@Nested
	@DisplayName("Session lifecycle")
	class SessionLifecycle {

		/**
		 * Requires a descriptive unauthenticated status from both unary and streaming teardown calls.
		 *
		 * @param progress whether to call the streaming RPC
		 * @param clientBuilder the builder for clients connected to the server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("Go-live without a session reports why it was refused")
		void shouldRefuseGoLiveWhenSessionIsMissing(boolean progress, @Nonnull GrpcClientBuilder clientBuilder) {
			SessionIdHolder.reset();
			final EvitaSessionServiceBlockingStub service = clientBuilder.build(EvitaSessionServiceBlockingStub.class);
			assertUnauthenticated(() -> {
				if (progress) {
					service.goLiveAndCloseWithProgress(Empty.getDefaultInstance()).hasNext();
				} else {
					service.goLiveAndClose(Empty.getDefaultInstance());
				}
			});
		}

		/**
		 * Requires the same status from close and close with progress.
		 *
		 * @param progress whether to call the streaming RPC
		 * @param clientBuilder the builder for clients connected to the server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("Close without a session reports why it was refused")
		void shouldRefuseCloseWhenSessionIsMissing(boolean progress, @Nonnull GrpcClientBuilder clientBuilder) {
			SessionIdHolder.reset();
			final EvitaSessionServiceBlockingStub service = clientBuilder.build(EvitaSessionServiceBlockingStub.class);
			assertUnauthenticated(() -> {
				if (progress) {
					service.closeWithProgress(GrpcCloseWithProgressRequest.getDefaultInstance()).hasNext();
				} else {
					service.close(GrpcCloseRequest.getDefaultInstance());
				}
			});
		}

		/**
		 * Terminates the warming-up instance after the engine has accepted the mutation but before it executes it.
		 *
		 * @param progress whether to call the streaming RPC
		 * @param evita the engine behind the server
		 * @param clientBuilder the builder for clients connected to the server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("An accepted go-live reports the failure of its underlying operation")
		void shouldReportFailureWhenAcceptedGoLiveFails(
			boolean progress, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			final String catalogName = progress ? "failedStreamingGoLive" : "failedUnaryGoLive";
			createCatalogWithOneBrand(evita, catalogName);
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(catalogName);
			final String sessionId = openWriter(clientBuilder, catalogName);
			final EvitaSessionServiceStub service = clientBuilder.build(EvitaSessionServiceStub.class);
			final StreamRecorder<?> recorder;
			try (final StalledEngine ignored = new StalledEngine(evita)) {
				if (progress) {
					final StreamRecorder<GrpcGoLiveAndCloseWithProgressResponse> stream = new StreamRecorder<>();
					SessionIdHolder.executeInSession(sessionId, () -> {
						service.goLiveAndCloseWithProgress(Empty.getDefaultInstance(), stream);
					});
					recorder = stream;
				} else {
					final StreamRecorder<GrpcGoLiveAndCloseResponse> unary = new StreamRecorder<>();
					SessionIdHolder.executeInSession(sessionId, () -> {
						service.goLiveAndClose(Empty.getDefaultInstance(), unary);
					});
					recorder = unary;
				}
				await().atMost(AWAIT_TIMEOUT_SECONDS, SECONDS)
					.until(() -> evita.getEngineMutationProgress(catalogName).isPresent());
				catalog.terminate();
			}

			final Status failure = recorder.awaitEnd();
			assertEquals(Code.INVALID_ARGUMENT, failure.getCode());
			assertHasDescription(failure);
		}

		/**
		 * Opens a read-write session through gRPC.
		 *
		 * @param clientBuilder the builder for clients connected to the server
		 * @param catalogName the catalog to open
		 * @return the session id from the server
		 */
		@Nonnull
		private static String openWriter(@Nonnull GrpcClientBuilder clientBuilder, @Nonnull String catalogName) {
			return clientBuilder.build(EvitaServiceBlockingStub.class).createReadWriteSession(
				GrpcEvitaSessionRequest.newBuilder().setCatalogName(catalogName).build()
			).getSessionId();
		}

		/**
		 * Checks the status sent for a missing session.
		 *
		 * @param request the call made without a session
		 */
		private static void assertUnauthenticated(@Nonnull Executable request) {
			final Status status = assertThrows(StatusRuntimeException.class, request).getStatus();
			assertEquals(Code.UNAUTHENTICATED, status.getCode());
			assertHasDescription(status);
		}

		/**
		 * Checks that an error status explains why the request failed.
		 *
		 * @param status the status returned by the server
		 */
		private static void assertHasDescription(@Nonnull Status status) {
			assertNotNull(status.getDescription());
			assertFalse(status.getDescription().isBlank());
		}
	}

	/**
	 * Operations that run longer than the interval between two progress updates. The tests keep every thread the
	 * engine runs its operations on busy, so the operation is accepted but does not finish until it is released.
	 */
	@Nested
	@DisplayName("long-running operations")
	class LongRunningOperations {

		/**
		 * A client takes the message with 100 % for the result of the operation, so there must be only one, on the
		 * stream that started the operation and on the stream of a client that asked for its progress later.
		 *
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@Test
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should announce the finished operation exactly once")
		void shouldAnnounceFinishedOperationExactlyOnce(
			@Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			final StreamRecorder<GrpcApplyMutationWithProgressResponse> started = new StreamRecorder<>();
			final StreamRecorder<GrpcGetProgressResponse> attached = new StreamRecorder<>();
			try (final LifecycleClient client = new LifecycleClient(Variant.WITH_PROGRESS, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "finishing");
				try (final StalledEngine ignored = new StalledEngine(evita)) {
					client.service.deactivateCatalogWithProgress(
						GrpcDeactivateCatalogRequest.newBuilder().setCatalogName("finishing").build(), started
					);
					client.attachToRunningOperation("finishing", attached);
				}

				assertEquals(Code.OK, started.awaitEnd().getCode());
				assertEquals(1, countFinalMessages(started.messages), () -> "received: " + started.messages);
				assertEquals(Code.OK, attached.awaitEnd().getCode());
				assertEquals(
					1, attached.messages.stream().filter(it -> it.getProgressInPercent().getValue() == 100).count(),
					() -> "received: " + attached.messages
				);
			}
		}

		/**
		 * A failed operation must not be announced as finished before its error arrives, and the client that asked for
		 * its progress must learn the reason as well.
		 *
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@Test
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should not announce a failed operation as finished")
		void shouldNotAnnounceFailedOperationAsFinished(
			@Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			final StreamRecorder<GrpcApplyMutationWithProgressResponse> started = new StreamRecorder<>();
			final StreamRecorder<GrpcGetProgressResponse> attached = new StreamRecorder<>();
			try (final LifecycleClient client = new LifecycleClient(Variant.WITH_PROGRESS, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "dormant");
				final ExpandedEngineState ready = evita.getEngineState();
				final Status startedEnd;
				final Status attachedEnd;
				try {
					try (final StalledEngine ignored = new StalledEngine(evita)) {
						client.service.makeCatalogImmutableWithProgress(
							GrpcMakeCatalogImmutableRequest.newBuilder().setCatalogName("dormant").build(), started
						);
						client.attachToRunningOperation("dormant", attached);
						showCatalogAsTransitioning(evita, ready, "dormant");
					}
					startedEnd = started.awaitEnd();
					attachedEnd = attached.awaitEnd();
				} finally {
					evita.setNextEngineState(ready);
				}
				assertAll(
					() -> assertEquals(0, countFinalMessages(started.messages), "received: " + started.messages),
					() -> assertEquals(Code.INVALID_ARGUMENT, startedEnd.getCode()),
					() -> assertEquals(List.of(), attached.messages),
					() -> assertEquals(Code.INVALID_ARGUMENT, attachedEnd.getCode())
				);
			}
		}

		/**
		 * A client that lost its stream can follow the operation it started by the name of the catalog. The operation
		 * must not depend on anybody listening.
		 *
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		@Test
		@UseDataSet(LIFECYCLE_SERVER)
		@DisplayName("should finish the operation after its client cancelled the stream")
		void shouldFinishOperationAfterClientCancelledStream(
			@Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			final StreamRecorder<GrpcApplyMutationWithProgressResponse> cancelled = new StreamRecorder<>();
			final StreamRecorder<GrpcGetProgressResponse> attached = new StreamRecorder<>();
			try (final LifecycleClient client = new LifecycleClient(Variant.WITH_PROGRESS, evita, clientBuilder)) {
				createCatalogWithOneBrand(evita, "abandoned");
				try (final StalledEngine ignored = new StalledEngine(evita)) {
					client.service.deactivateCatalogWithProgress(
						GrpcDeactivateCatalogRequest.newBuilder().setCatalogName("abandoned").build(), cancelled
					);
					cancelled.awaitFirstMessage();
					cancelled.cancel();
					assertEquals(Code.CANCELLED, cancelled.awaitEnd().getCode());
					client.attachToRunningOperation("abandoned", attached);
				}

				assertEquals(Code.OK, attached.awaitEnd().getCode());
				final GrpcGetProgressResponse last = attached.messages.get(attached.messages.size() - 1);
				assertTrue(last.getFound());
				assertEquals("abandoned", last.getCatalogName());
				assertEquals(100, last.getProgressInPercent().getValue());
				assertEquals(GrpcCatalogState.INACTIVE, client.getCatalogState("abandoned"));
				client.performSuccessfully(Transition.ACTIVATE, "abandoned");
				assertEquals(1, countBrands(evita, "abandoned"));
			}
		}

	}

	/**
	 * The two variants in which every lifecycle procedure is published.
	 */
	private enum Variant {
		/**
		 * The call returns one response once the operation has finished.
		 */
		UNARY,
		/**
		 * The call returns a stream of progress messages, the last of which announces the finished operation.
		 */
		WITH_PROGRESS
	}

	/**
	 * Every lifecycle procedure with its request, its unary call and its streaming call.
	 */
	private enum Transition {
		MAKE_ALIVE(
			(catalog, target) -> GrpcMakeCatalogAliveRequest.newBuilder().setCatalogName(catalog).build(),
			(service, request) -> service.makeCatalogAlive(request).getSuccess(),
			EvitaServiceStub::makeCatalogAliveWithProgress
		),
		MAKE_IMMUTABLE(
			(catalog, target) -> GrpcMakeCatalogImmutableRequest.newBuilder().setCatalogName(catalog).build(),
			(service, request) -> service.makeCatalogImmutable(request).getSuccess(),
			EvitaServiceStub::makeCatalogImmutableWithProgress
		),
		MAKE_MUTABLE(
			(catalog, target) -> GrpcMakeCatalogMutableRequest.newBuilder().setCatalogName(catalog).build(),
			(service, request) -> service.makeCatalogMutable(request).getSuccess(),
			EvitaServiceStub::makeCatalogMutableWithProgress
		),
		DEACTIVATE(
			(catalog, target) -> GrpcDeactivateCatalogRequest.newBuilder().setCatalogName(catalog).build(),
			(service, request) -> service.deactivateCatalog(request).getSuccess(),
			EvitaServiceStub::deactivateCatalogWithProgress
		),
		ACTIVATE(
			(catalog, target) -> GrpcActivateCatalogRequest.newBuilder().setCatalogName(catalog).build(),
			(service, request) -> service.activateCatalog(request).getSuccess(),
			EvitaServiceStub::activateCatalogWithProgress
		),
		/**
		 * Copies the catalog under the target name.
		 */
		DUPLICATE(
			(catalog, target) -> GrpcDuplicateCatalogRequest.newBuilder()
				.setCatalogName(catalog).setNewCatalogName(target).build(),
			(service, request) -> service.duplicateCatalog(request).getSuccess(),
			EvitaServiceStub::duplicateCatalogWithProgress
		),
		/**
		 * Gives the catalog the target name, which must be free.
		 */
		RENAME(
			(catalog, target) -> GrpcRenameCatalogRequest.newBuilder()
				.setCatalogName(catalog).setNewCatalogName(target).build(),
			(service, request) -> service.renameCatalog(request).getSuccess(),
			EvitaServiceStub::renameCatalogWithProgress
		),
		/**
		 * Puts the catalog in the place of the target catalog, whose data are dropped.
		 */
		REPLACE(
			(catalog, target) -> GrpcReplaceCatalogRequest.newBuilder()
				.setCatalogNameToBeReplacedWith(catalog).setCatalogNameToBeReplaced(target).build(),
			(service, request) -> service.replaceCatalog(request).getSuccess(),
			EvitaServiceStub::replaceCatalogWithProgress
		),
		/**
		 * The same transition as {@link #MAKE_IMMUTABLE}, requested through the generic procedure.
		 */
		MAKE_IMMUTABLE_BY_MUTATION(
			(catalog, target) -> GrpcApplyMutationRequest.newBuilder()
				.setMutation(
					GrpcEngineMutation.newBuilder().setSetCatalogMutabilityMutation(
						GrpcSetCatalogMutabilityMutation.newBuilder().setCatalogName(catalog).setMutable(false)
					)
				)
				.build(),
			(service, request) -> service.applyMutation(request).isInitialized(),
			EvitaServiceStub::applyMutationWithProgress
		),
		/**
		 * A call of the generic procedure that does not say what to do.
		 */
		NO_MUTATION(
			(catalog, target) -> GrpcApplyMutationRequest.getDefaultInstance(),
			(service, request) -> service.applyMutation(request).isInitialized(),
			EvitaServiceStub::applyMutationWithProgress
		);

		/**
		 * Calls the unary variant with the names of both catalogs and returns the success flag of the response.
		 */
		@Nonnull private final UnaryCall unaryCall;
		/**
		 * Calls the streaming variant with the names of both catalogs.
		 */
		@Nonnull private final StreamingCall streamingCall;

		/**
		 * Creates a transition.
		 *
		 * @param requestFactory creates the request both variants share from the catalog name and the target name
		 * @param unary          calls the unary variant and returns its success flag
		 * @param streaming      calls the streaming variant
		 * @param <R>            the type of the request
		 */
		<R> Transition(
			@Nonnull BiFunction<String, String, R> requestFactory,
			@Nonnull BiPredicate<EvitaServiceBlockingStub, R> unary,
			@Nonnull StreamingProcedure<R> streaming
		) {
			this.unaryCall = (service, catalog, target) -> unary.test(service, requestFactory.apply(catalog, target));
			this.streamingCall = (service, catalog, target, responses) ->
				streaming.call(service, requestFactory.apply(catalog, target), responses);
		}

		/**
		 * Tells whether the transition ends with a catalog version and a schema version for the client to work with.
		 *
		 * @return true for the transitions that publish a catalog under its name
		 */
		boolean reachesCatalogVersion() {
			return this == MAKE_ALIVE || this == RENAME || this == REPLACE;
		}
	}

	/**
	 * A unary lifecycle call.
	 */
	@FunctionalInterface
	private interface UnaryCall {
		/**
		 * Sends the request and waits for the response.
		 *
		 * @param service the service to call
		 * @param catalog the catalog the transition starts with
		 * @param target  the name the transition gives to the catalog, if it does
		 * @return the success flag of the response
		 */
		boolean call(
			@Nonnull EvitaServiceBlockingStub service, @Nonnull String catalog, @Nullable String target
		);
	}

	/**
	 * A streaming lifecycle call.
	 */
	@FunctionalInterface
	private interface StreamingCall {
		/**
		 * Sends the request.
		 *
		 * @param service   the service to call
		 * @param catalog   the catalog the transition starts with
		 * @param target    the name the transition gives to the catalog, if it does
		 * @param responses receives the progress
		 */
		void call(
			@Nonnull EvitaServiceStub service,
			@Nonnull String catalog,
			@Nullable String target,
			@Nonnull StreamObserver<GrpcApplyMutationWithProgressResponse> responses
		);
	}

	/**
	 * A generated method of the streaming stub.
	 *
	 * @param <R> the type of the request
	 */
	@FunctionalInterface
	private interface StreamingProcedure<R> {
		/**
		 * Sends the request.
		 *
		 * @param service   the service to call
		 * @param request   the request
		 * @param responses receives the progress
		 */
		void call(
			@Nonnull EvitaServiceStub service,
			@Nonnull R request,
			@Nonnull StreamObserver<GrpcApplyMutationWithProgressResponse> responses
		);
	}

	/**
	 * A client that asks for transitions through one variant of the procedures. It checks what every progress stream
	 * promises, whatever the transition. Closing the client removes the catalogs its test has created, because the
	 * server is shared and the data set cannot be handed over to the next test while it contains an inactive catalog.
	 */
	private static final class LifecycleClient implements AutoCloseable {
		private final Variant variant;
		private final Evita evita;
		private final EvitaServiceBlockingStub blockingService;
		private final EvitaServiceStub service;

		/**
		 * Connects the client.
		 *
		 * @param variant       the variant of the procedures to call
		 * @param evita         the engine behind the server
		 * @param clientBuilder the builder of gRPC clients
		 */
		LifecycleClient(
			@Nonnull Variant variant, @Nonnull Evita evita, @Nonnull GrpcClientBuilder clientBuilder
		) {
			this.variant = variant;
			this.evita = evita;
			this.blockingService = clientBuilder.build(EvitaServiceBlockingStub.class);
			this.service = clientBuilder.build(EvitaServiceStub.class);
		}

		@Override
		public void close() {
			for (final String catalogName : Set.copyOf(this.evita.getCatalogNames())) {
				if (!TEST_CATALOG.equals(catalogName)) {
					// a failed test may leave an operation behind that still works with the catalog
					await().atMost(AWAIT_TIMEOUT_SECONDS, SECONDS)
						.until(() -> this.evita.getEngineMutationProgress(catalogName).isEmpty());
					this.evita.deleteCatalogIfExists(catalogName);
				}
			}
		}

		/**
		 * Asks for a transition of a single catalog and requires it to succeed.
		 *
		 * @param transition the transition to make
		 * @param catalog    the catalog to work with
		 */
		void performSuccessfully(@Nonnull Transition transition, @Nonnull String catalog) {
			performSuccessfully(transition, catalog, catalog);
		}

		/**
		 * Asks for a transition and requires it to succeed.
		 *
		 * @param transition the transition to make
		 * @param catalog    the catalog the transition starts with
		 * @param target     the name under which the catalog is to be found afterwards
		 */
		void performSuccessfully(
			@Nonnull Transition transition, @Nonnull String catalog, @Nonnull String target
		) {
			final Status status = perform(transition, catalog, target);
			assertEquals(Code.OK, status.getCode(), () -> transition + " of `" + catalog + "` failed: " + status);
		}

		/**
		 * Asks for a transition that has to be refused with a status that names the catalog in question.
		 *
		 * @param transition the transition to ask for
		 * @param catalog    the catalog the transition starts with
		 * @param target     the name the transition would give to the catalog, if it does
		 */
		void assertRefused(@Nonnull Transition transition, @Nonnull String catalog, @Nullable String target) {
			final Status status = perform(transition, catalog, target);
			final String request = transition + " of `" + catalog + "` to `" + target + "`";
			assertEquals(Code.INVALID_ARGUMENT, status.getCode(), () -> request + " ended with " + status);
			final String description = status.getDescription();
			assertTrue(
				description != null &&
					(description.contains(catalog) || target != null && description.contains(target)),
				() -> request + " was refused without naming the catalog: " + description
			);
		}

		/**
		 * Asks for a transition.
		 *
		 * @param transition the transition to ask for
		 * @param catalog    the catalog the transition starts with
		 * @param target     the name the transition gives to the catalog, if it does
		 * @return the status the call ended with
		 */
		@Nonnull
		Status perform(@Nonnull Transition transition, @Nonnull String catalog, @Nullable String target) {
			return switch (this.variant) {
				case UNARY -> performUnary(transition, catalog, target);
				case WITH_PROGRESS -> performStreaming(transition, catalog, target);
			};
		}

		/**
		 * Returns the state the server reports for the catalog.
		 *
		 * @param catalog the name of the catalog
		 * @return the state, or null when the server knows no such catalog
		 */
		@Nullable
		GrpcCatalogState getCatalogState(@Nonnull String catalog) {
			final GrpcGetCatalogStateResponse response = this.blockingService.getCatalogState(
				GrpcGetCatalogStateRequest.newBuilder().setCatalogName(catalog).build()
			);
			return response.hasCatalogState() ? response.getCatalogState() : null;
		}

		/**
		 * Tries to open a read-write session and closes it again.
		 *
		 * @param catalog the catalog to write to
		 * @return the status of the attempt to open the session
		 */
		@Nonnull
		Status openAndCloseReadWriteSession(@Nonnull String catalog) {
			try {
				final GrpcEvitaSessionResponse session = this.blockingService.createReadWriteSession(
					GrpcEvitaSessionRequest.newBuilder().setCatalogName(catalog).build()
				);
				this.blockingService.terminateSession(
					GrpcEvitaSessionTerminationRequest.newBuilder().setSessionId(session.getSessionId()).build()
				);
				return Status.OK;
			} catch (StatusRuntimeException ex) {
				return ex.getStatus();
			}
		}

		/**
		 * Asks for the progress of an operation the stalled engine holds and lets it run longer than the interval
		 * between two progress updates.
		 *
		 * @param catalog  the catalog the operation works with
		 * @param recorder receives the progress
		 */
		void attachToRunningOperation(
			@Nonnull String catalog, @Nonnull StreamRecorder<GrpcGetProgressResponse> recorder
		) {
			await().atMost(AWAIT_TIMEOUT_SECONDS, SECONDS)
				.until(() -> this.evita.getEngineMutationProgress(catalog).isPresent());
			this.service.getProgress(GrpcGetProgressRequest.newBuilder().setCatalogName(catalog).build(), recorder);
			assertFalse(
				recorder.endsWithin(LONGER_THAN_PROGRESS_INTERVAL_MILLIS),
				"the progress stream must stay open while the operation runs"
			);
		}

		/**
		 * Calls the unary variant.
		 *
		 * @param transition the transition to ask for
		 * @param catalog    the catalog the transition starts with
		 * @param target     the name the transition gives to the catalog, if it does
		 * @return the status the call ended with
		 */
		@Nonnull
		private Status performUnary(
			@Nonnull Transition transition, @Nonnull String catalog, @Nullable String target
		) {
			try {
				assertTrue(
					transition.unaryCall.call(this.blockingService, catalog, target),
					() -> transition + " of `" + catalog + "` reported no success"
				);
				return Status.OK;
			} catch (StatusRuntimeException ex) {
				return ex.getStatus();
			}
		}

		/**
		 * Calls the streaming variant and checks the messages: intermediate updates come first and exactly one final
		 * message with 100 % ends the stream of a successful operation, carrying the versions the catalog has reached.
		 * An operation that fails must not be announced as finished.
		 *
		 * @param transition the transition to ask for
		 * @param catalog    the catalog the transition starts with
		 * @param target     the name the transition gives to the catalog, if it does
		 * @return the status the stream ended with
		 */
		@Nonnull
		private Status performStreaming(
			@Nonnull Transition transition, @Nonnull String catalog, @Nullable String target
		) {
			final StreamRecorder<GrpcApplyMutationWithProgressResponse> progress = new StreamRecorder<>();
			transition.streamingCall.call(this.service, catalog, target, progress);
			final Status status = progress.awaitEnd();
			final List<GrpcApplyMutationWithProgressResponse> messages = progress.messages;
			if (status.isOk()) {
				assertTrue(
					messages.size() > 1, () -> transition + " reported no progress before it finished: " + messages
				);
				final GrpcApplyMutationWithProgressResponse last = messages.get(messages.size() - 1);
				assertEquals(100, last.getProgressInPercent(), () -> transition + " sent " + messages);
				assertEquals(1, countFinalMessages(messages), () -> transition + " sent " + messages);
				if (transition.reachesCatalogVersion()) {
					final CatalogContract reached = this.evita.getCatalogInstanceOrThrowException(
						target == null ? catalog : target
					);
					assertEquals(reached.getVersion(), last.getCatalogVersion().getValue());
					assertEquals(reached.getSchema().version(), last.getCatalogSchemaVersion().getValue());
				}
			} else {
				assertEquals(0, countFinalMessages(messages), () -> transition + " failed, but sent " + messages);
			}
			return status;
		}
	}

	/**
	 * Collects the messages of a response stream and its end.
	 *
	 * @param <T> the type of the messages
	 */
	private static final class StreamRecorder<T> implements ClientResponseObserver<Object, T> {
		private final List<T> messages = new CopyOnWriteArrayList<>();
		private final CompletableFuture<T> firstMessage = new CompletableFuture<>();
		private final CompletableFuture<Status> end = new CompletableFuture<>();
		private final CompletableFuture<ClientCallStreamObserver<Object>> call = new CompletableFuture<>();

		@Override
		public void beforeStart(@Nonnull ClientCallStreamObserver<Object> requestStream) {
			this.call.complete(requestStream);
		}

		@Override
		public void onNext(@Nonnull T message) {
			this.messages.add(message);
			this.firstMessage.complete(message);
		}

		@Override
		public void onError(@Nonnull Throwable throwable) {
			this.end.complete(Status.fromThrowable(throwable));
		}

		@Override
		public void onCompleted() {
			this.end.complete(Status.OK);
		}

		/**
		 * Cancels the call the way a client does that is no longer interested.
		 */
		void cancel() {
			await(this.call, "the call has not started").cancel("The client lost interest", null);
		}

		/**
		 * Waits for the first message.
		 */
		void awaitFirstMessage() {
			await(this.firstMessage, "no message has arrived");
		}

		/**
		 * Waits for the end of the stream.
		 *
		 * @return the status the stream ended with
		 */
		@Nonnull
		Status awaitEnd() {
			return await(this.end, "the server has not ended the stream");
		}

		/**
		 * Tells whether the stream ends within the time limit.
		 *
		 * @param millis how long to watch the stream
		 * @return true when the stream has ended
		 */
		boolean endsWithin(long millis) {
			try {
				this.end.get(millis, MILLISECONDS);
				return true;
			} catch (TimeoutException ex) {
				return false;
			} catch (InterruptedException | ExecutionException ex) {
				throw new AssertionError("Waiting for the stream failed", ex);
			}
		}

		/**
		 * Waits for a signal that must arrive.
		 *
		 * @param signal         the signal to wait for
		 * @param failureMessage what to report when it does not arrive
		 * @param <V>            the type of the signal
		 * @return the value of the signal
		 */
		@Nonnull
		private static <V> V await(@Nonnull CompletableFuture<V> signal, @Nonnull String failureMessage) {
			try {
				return signal.get(AWAIT_TIMEOUT_SECONDS, SECONDS);
			} catch (InterruptedException | ExecutionException | TimeoutException ex) {
				throw new AssertionError(failureMessage, ex);
			}
		}
	}

	/**
	 * Keeps all threads busy on which the engine carries out its operations. An operation accepted in the meantime
	 * waits in the queue until this object is closed.
	 */
	private static final class StalledEngine implements AutoCloseable {
		private final CountDownLatch release = new CountDownLatch(1);

		/**
		 * Occupies the threads.
		 *
		 * @param evita the engine to stall
		 */
		StalledEngine(@Nonnull Evita evita) {
			final int threadCount = evita.getConfiguration().server().transactionThreadPool().maxThreadCount();
			final CountDownLatch occupied = new CountDownLatch(threadCount);
			for (int i = 0; i < threadCount; i++) {
				evita.getTransactionExecutor().submit(
					() -> {
						occupied.countDown();
						return this.release.await(2 * AWAIT_TIMEOUT_SECONDS, SECONDS);
					}
				);
			}
			try {
				assertTrue(occupied.await(AWAIT_TIMEOUT_SECONDS, SECONDS), "the engine could not be stalled");
			} catch (InterruptedException ex) {
				close();
				throw new AssertionError("Interrupted while stalling the engine", ex);
			} catch (AssertionError ex) {
				close();
				throw ex;
			}
		}

		@Override
		public void close() {
			this.release.countDown();
		}
	}

}
