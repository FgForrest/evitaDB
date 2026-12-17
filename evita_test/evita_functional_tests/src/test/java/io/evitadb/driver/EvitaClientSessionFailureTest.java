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

import com.google.protobuf.Empty;
import com.linecorp.armeria.client.ClientFactory;
import com.linecorp.armeria.client.ClientRequestContext;
import com.linecorp.armeria.client.grpc.GrpcClients;
import com.linecorp.armeria.common.util.SafeCloseable;
import com.linecorp.armeria.server.Server;
import com.linecorp.armeria.server.grpc.GrpcService;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.SessionTraits.SessionFlags;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.Entity;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKey;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.mutation.engine.MakeCatalogAliveMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.driver.config.ClientTimeoutOptions;
import io.evitadb.driver.config.ClientTlsOptions;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.driver.exception.EvitaClientServerCallException;
import io.evitadb.driver.exception.TransportException;
import io.evitadb.driver.interceptor.ClientSessionInterceptor;
import io.evitadb.driver.interceptor.ClientSessionInterceptor.SessionIdHolder;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.HostDefinition;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.grpc.TestGrpcClientBuilderCreator;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceBlockingStub;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc.EvitaSessionServiceImplBase;
import io.evitadb.externalApi.grpc.generated.GrpcCloseRequest;
import io.evitadb.externalApi.grpc.generated.GrpcCloseResponse;
import io.evitadb.externalApi.grpc.services.interceptors.GlobalExceptionHandlerInterceptor;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.server.EvitaServer;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.CertificateUtils;
import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.Deadline;
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall;
import io.grpc.ForwardingClientCallListener.SimpleForwardingClientCallListener;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.StreamObserver;
import lombok.SneakyThrows;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.Serializable;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.DRIVER;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SESSION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies what the application sees when the server does not answer a session call the usual way: the connection is
 * lost while the history is read or the session closed, the server ends the call without an answer, or the call needs
 * more time than the configuration allows. Whatever happens, the application has to learn about it - a thread waiting
 * for an answer that will never come, or a history that looks complete, are the failures these tests guard against.
 *
 * The faults are injected by a client interceptor, so they arrive at a known moment and the server stays healthy.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Driver session when the server does not answer as usual")
@ExtendWith(EvitaParameterResolver.class)
@Tag(DRIVER)
@Tag(GRPC)
@Tag(SESSION)
class EvitaClientSessionFailureTest implements EvitaTestSupport {
	private static final String DATA_SET = "EvitaClientSessionFailureDataSet";
	/**
	 * Timeout of a single call configured for the clients of this test.
	 */
	private static final Duration CONFIGURED_TIMEOUT = Duration.ofMinutes(1);
	/**
	 * Upper bound of a wait for the outcome of a call - it returns as soon as the outcome is known.
	 */
	private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(30);
	/**
	 * Every form of closing a session, each of which is a separate call to the server.
	 */
	private static final Map<String, Consumer<EvitaSessionContract>> CLOSE_FORMS = Map.of(
		"CloseWithProgress", EvitaSessionContract::close,
		"Close", session -> session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join()
	);

	/**
	 * Creates a live catalog with three products, each stored in a transaction of its own.
	 *
	 * @param evitaServer the started server
	 * @return the configuration of a client connecting to it
	 */
	@DataSet(
		value = DATA_SET, openWebApi = {GrpcProvider.CODE, SystemProvider.CODE}, readOnly = false,
		destroyAfterClass = true
	)
	static EvitaClientConfiguration setUp(@Nonnull EvitaServer evitaServer) {
		evitaServer.getEvita().defineCatalog(TEST_CATALOG);
		evitaServer.getEvita().updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.PRODUCT)
					.withReferenceTo("supplier", "supplier", Cardinality.ZERO_OR_ONE)
					.updateVia(session);
				session.goLiveAndClose();
			}
		);
		for (int i = 1; i <= 3; i++) {
			final int primaryKey = i;
			evitaServer.getEvita().updateCatalog(
				TEST_CATALOG,
				session -> {
					session.createNewEntity(Entities.PRODUCT, primaryKey).upsertVia(session);
				}
			);
		}

		final ApiOptions apiOptions = evitaServer.getExternalApiServer().getApiOptions();
		final HostDefinition grpcHost = apiOptions.getEndpointConfiguration(GrpcProvider.CODE).getHost()[0];
		final HostDefinition systemHost = apiOptions.getEndpointConfiguration(SystemProvider.CODE).getHost()[0];
		final String serverCertificates = apiOptions.certificate().getFolderPath().toString();
		final Path clientCertificates = Path.of(
			serverCertificates.substring(0, serverCertificates.lastIndexOf('-')) + "-client"
		);
		return EvitaClientConfiguration.builder()
			.host(grpcHost.hostAddress())
			.port(grpcHost.port())
			.systemApiPort(systemHost.port())
			.tls(
				ClientTlsOptions.builder()
					.mtlsEnabled(false)
					.certificateFolderPath(clientCertificates)
					.certificateFileName(Path.of(CertificateUtils.getGeneratedClientCertificateFileName()))
					.certificateKeyFileName(Path.of(CertificateUtils.getGeneratedClientCertificatePrivateKeyFileName()))
					.build()
			)
			.timeouts(
				ClientTimeoutOptions.builder()
					.timeout(CONFIGURED_TIMEOUT.toSeconds(), TimeUnit.SECONDS)
					.streamingTimeout(CONFIGURED_TIMEOUT.toSeconds(), TimeUnit.SECONDS)
					.build()
			)
			.build();
	}

	/**
	 * Checks both the status on the wire and the reference name exposed by the Java driver.
	 *
	 * @param configuration connection to the test server
	 */
	@Test
	@Tag(REFERENCE)
	@UseDataSet(DATA_SET)
	@DisplayName("Returns INVALID_ARGUMENT naming the reference when a raw upsert exceeds cardinality")
	void shouldReportInvalidArgumentWhenReferenceCardinalityIsExceeded(
		@Nonnull EvitaClientConfiguration configuration
	) {
		final FaultInjector interceptor = new FaultInjector();
		try (final EvitaClient client = createClient(configuration, interceptor)) {
			final EvitaInvalidUsageException exception = assertThrows(
				EvitaInvalidUsageException.class,
				() -> client.updateCatalog(TEST_CATALOG, session -> {
					session.upsertEntity(new EntityUpsertMutation(
						Entities.PRODUCT, 1, EntityExistence.MUST_EXIST,
						new InsertReferenceMutation(new ReferenceKey("supplier", 1, -1)),
						new InsertReferenceMutation(new ReferenceKey("supplier", 2, -2))
					));
				})
			);
			assertTrue(exception.getMessage().contains("supplier"));
			assertEquals(Status.Code.INVALID_ARGUMENT, interceptor.statuses.get("UpsertEntity"));
		}
	}

	/**
	 * Creates a client whose calls pass through the interceptor.
	 *
	 * @param configuration the configuration of the client
	 * @param interceptor   the interceptor injecting the faults
	 * @return the client
	 */
	@Nonnull
	private static EvitaClient createClient(
		@Nonnull EvitaClientConfiguration configuration,
		@Nonnull FaultInjector interceptor
	) {
		return new EvitaClient(configuration, builder -> builder.intercept(interceptor));
	}

	/**
	 * Giving a single call more time than the configuration does.
	 */
	@Nested
	@DisplayName("Extended timeout")
	class ExtendedTimeout {

		/**
		 * The extension covers the calls made inside the block, and ends with it even when the block fails.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should apply to the session calls made inside the block only")
		void shouldExtendTimeoutOfSessionCallsInsideBlock(EvitaClientConfiguration configuration) {
			final String call = "GetEntityCollectionSize";
			final FaultInjector interceptor = new FaultInjector();
			try (
				final EvitaClient client = createClient(configuration, interceptor);
				final EvitaClientSession session = client.createSession(new SessionTraits(TEST_CATALOG))
			) {
				final int size = session.executeWithExtendedTimeout(
					() -> session.getEntityCollectionSize(Entities.PRODUCT), 1, TimeUnit.HOURS
				);
				assertEquals(3, size);
				assertTrue(interceptor.getTimeoutOf(call).compareTo(CONFIGURED_TIMEOUT) > 0);

				assertThrows(
					IllegalStateException.class,
					() -> session.executeWithExtendedTimeout(
						(Runnable) () -> {
							throw new IllegalStateException("The application failed inside the block.");
						},
						1, TimeUnit.HOURS
					)
				);
				session.getEntityCollectionSize(Entities.PRODUCT);
				assertTrue(interceptor.getTimeoutOf(call).compareTo(CONFIGURED_TIMEOUT) <= 0);
			}
		}

		/**
		 * The same applies to the calls of the client itself.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should apply to the client calls made inside the block only")
		void shouldExtendTimeoutOfClientCallsInsideBlock(EvitaClientConfiguration configuration) {
			final String call = "GetCatalogNames";
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final Set<String> catalogNames = client.executeWithExtendedTimeout(
					client::getCatalogNames, 1, TimeUnit.HOURS
				);
				assertTrue(catalogNames.contains(TEST_CATALOG));
				assertTrue(interceptor.getTimeoutOf(call).compareTo(CONFIGURED_TIMEOUT) > 0);

				assertThrows(
					IllegalStateException.class,
					() -> client.executeWithExtendedTimeout(
						(Runnable) () -> {
							throw new IllegalStateException("The application failed inside the block.");
						},
						1, TimeUnit.HOURS
					)
				);
				client.getCatalogNames();
				assertTrue(interceptor.getTimeoutOf(call).compareTo(CONFIGURED_TIMEOUT) <= 0);
			}
		}

	}

	/**
	 * Reading the history of the catalog, which the server sends piece by piece.
	 */
	@Nested
	@DisplayName("History stream")
	@Tag(CDC)
	class HistoryStream {

		/**
		 * An interruption while taking the next record cannot be mistaken for the end of the stream.
		 *
		 * @param forward whether to use the forward history RPC
		 * @param client the driver connected to the running server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("An interrupted history read fails and preserves the interrupt flag")
		void shouldFailWhenHistoryReadIsInterrupted(boolean forward, @Nonnull EvitaClient client) {
			try (
				final EvitaSessionContract session = client.createReadOnlySession(TEST_CATALOG);
				final Stream<ChangeCatalogCapture> history = historyReaders(session).get(forward ? 1 : 0)
					.apply(ChangeCatalogCaptureRequest.builder().build())
			) {
				final Iterator<ChangeCatalogCapture> iterator = history.iterator();
				Thread.currentThread().interrupt();
				try {
					final EvitaClientServerCallException failure =
						assertThrows(EvitaClientServerCallException.class, iterator::hasNext);
					assertInstanceOf(InterruptedException.class, failure.getCause());
					assertTrue(Thread.currentThread().isInterrupted());
				} finally {
					Thread.interrupted();
				}
			}
		}

		/**
		 * A consumer that replays the history elsewhere must not take a torn stream for a complete one, and asking
		 * a torn stream again must not block.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should fail when the connection is lost before the end of the history")
		void shouldFailWhenConnectionIsLostBeforeEnd(EvitaClientConfiguration configuration) {
			final FaultInjector interceptor = new FaultInjector();
			interceptor.inject("GetMutationsHistory", Fault.CONNECTION_LOST_AT_THE_END);
			interceptor.inject("GetMutationsHistoryForward", Fault.CONNECTION_LOST_AT_THE_END);
			try (
				final EvitaClient client = createClient(configuration, interceptor);
				final EvitaSessionContract session = client.createReadOnlySession(TEST_CATALOG)
			) {
				for (
					final Function<ChangeCatalogCaptureRequest, Stream<ChangeCatalogCapture>> reader :
					historyReaders(session)
				) {
					try (
						final Stream<ChangeCatalogCapture> history = reader.apply(
							ChangeCatalogCaptureRequest.builder().build()
						)
					) {
						final Iterator<ChangeCatalogCapture> iterator = history.iterator();
						assertTimeoutPreemptively(
							AWAIT_TIMEOUT,
							() -> {
								assertTrue(iterator.hasNext(), "What arrived before the failure is delivered.");
								assertThrows(EvitaInternalError.class, () -> iterator.forEachRemaining(it -> { }));
								assertThrows(EvitaInternalError.class, iterator::hasNext);
							}
						);
					}
				}
			}
		}

		/**
		 * The server would otherwise go on reading its log and sending what nobody wants.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should cancel the server call when it is closed before the end")
		void shouldCancelServerCallWhenClosedBeforeEnd(EvitaClientConfiguration configuration) {
			final FaultInjector interceptor = new FaultInjector();
			interceptor.inject("GetMutationsHistory", Fault.END_WITHHELD);
			interceptor.inject("GetMutationsHistoryForward", Fault.END_WITHHELD);
			try (
				final EvitaClient client = createClient(configuration, interceptor);
				final EvitaSessionContract session = client.createReadOnlySession(TEST_CATALOG)
			) {
				for (
					final Function<ChangeCatalogCaptureRequest, Stream<ChangeCatalogCapture>> reader :
					historyReaders(session)
				) {
					try (
						final Stream<ChangeCatalogCapture> history = reader.apply(
							ChangeCatalogCaptureRequest.builder().build()
						)
					) {
						assertTimeoutPreemptively(AWAIT_TIMEOUT, () -> history.iterator().next());
					}
				}

				assertEquals(
					Set.of("GetMutationsHistory", "GetMutationsHistoryForward"), interceptor.getCancelledCalls()
				);
				assertEquals(3, session.getEntityCollectionSize(Entities.PRODUCT), "The session is still usable.");
			}
		}

		/**
		 * Returns both directions of reading the history, each of which is a separate call to the server.
		 *
		 * @param session the session to read in
		 * @return the two methods of the session
		 */
		@Nonnull
		private static List<Function<ChangeCatalogCaptureRequest, Stream<ChangeCatalogCapture>>> historyReaders(
			@Nonnull EvitaSessionContract session
		) {
			return List.of(session::getMutationsHistoryReversed, session::getMutationsHistoryForward);
		}

	}

	/**
	 * Closing the session, after which nothing may be left waiting or registered.
	 */
	@Nested
	@DisplayName("Session close")
	class SessionClose {

		/**
		 * @param configuration connection to the test server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("An unsent upsert fails every commit milestone")
		void shouldFailAllMilestonesWhenUpsertCannotReachServer(@Nonnull EvitaClientConfiguration configuration) {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				interceptor.inject("UpsertEntity", Fault.CONNECTION_REFUSED);
				final CommitProgress progress = client.updateCatalogAsync(
					TEST_CATALOG, (Consumer<EvitaSessionContract>) session -> {
						session.upsertEntity(new EntityUpsertMutation(
							Entities.PRODUCT, 101, EntityExistence.MUST_NOT_EXIST, List.of()
						));
					}
				);
				for (final CommitBehavior behavior : CommitBehavior.values()) {
					assertInstanceOf(TransportException.class, assertThrows(ExecutionException.class,
						() -> progress.on(behavior).toCompletableFuture().get(30, TimeUnit.SECONDS)).getCause());
				}
				assertFalse(interceptor.timeouts.containsKey("Close"));
				assertFalse(interceptor.timeouts.containsKey("CloseWithProgress"));
				client.queryCatalog(TEST_CATALOG, session -> {
					assertTrue(session.getEntity(Entities.PRODUCT, 101).isEmpty());
				});
			}
		}

		/**
		 * @param configuration connection to the test server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("An early close confirms only conflict resolution")
		void shouldKeepOnlyConfirmedMilestoneWhenConsumerClosesEarly(
			@Nonnull EvitaClientConfiguration configuration
		) throws Exception {
			final IllegalStateException failure = new IllegalStateException();
			final AtomicReference<CommitVersions> confirmed = new AtomicReference<>();
			try (final EvitaClient client = createClient(configuration, new FaultInjector())) {
				final CommitProgress progress = client.updateCatalogAsync(
					TEST_CATALOG, (Consumer<EvitaSessionContract>) session -> {
						session.upsertEntity(new EntityUpsertMutation(
							Entities.PRODUCT, 102, EntityExistence.MUST_NOT_EXIST, List.of()
						));
						confirmed.set(session.closeNow(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION)
							.toCompletableFuture().orTimeout(30, TimeUnit.SECONDS).join());
						throw failure;
					}
				);
				assertEquals(confirmed.get(), progress.onConflictResolved().toCompletableFuture()
					.get(30, TimeUnit.SECONDS));
				assertSame(failure, assertThrows(ExecutionException.class,
					() -> progress.onWalAppended().toCompletableFuture().get(30, TimeUnit.SECONDS)).getCause());
				assertSame(failure, assertThrows(ExecutionException.class,
					() -> progress.onChangesVisible().toCompletableFuture().get(30, TimeUnit.SECONDS)).getCause());
			}
		}

		/**
		 * @param rollback whether the server refuses the close
		 * @param configuration connection to the test server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@UseDataSet(DATA_SET)
		@DisplayName("The server determines commit progress after the caller completes its WAL stage")
		void shouldUseServerMilestonesWhenConsumerCompletesWalStage(
			boolean rollback, @Nonnull EvitaClientConfiguration configuration
		) throws Exception {
			final FaultInjector interceptor = new FaultInjector();
			final IllegalStateException failure = new IllegalStateException();
			final CommitVersions fallback = new CommitVersions(9999L, 9999);
			final AtomicReference<CommitProgress> ownClose = new AtomicReference<>();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				interceptor.inject("CloseWithProgress", Fault.ANSWER_HELD);
				final CommitProgress progress = client.updateCatalogAsync(
					TEST_CATALOG, (Consumer<EvitaSessionContract>) session -> {
						session.upsertEntity(new EntityUpsertMutation(
							Entities.PRODUCT, 103, EntityExistence.MAY_EXIST, List.of()
						));
						if (rollback) {
							session.setRollbackOnly();
						}
						final CommitProgress close = session.closeNowWithProgress();
						ownClose.set(close);
						final CompletableFuture<CommitVersions> wal = close.onWalAppended().toCompletableFuture();
						if (rollback) {
							wal.complete(fallback);
						} else {
							assertInstanceOf(TimeoutException.class, assertThrows(CompletionException.class,
								() -> wal.orTimeout(1, TimeUnit.MILLISECONDS).join()).getCause());
						}
						interceptor.deliverHeldAnswer();
						throw failure;
					}
				);
				final CommitProgress close = ownClose.get();
				if (rollback) {
					assertSame(fallback, close.onWalAppended().toCompletableFuture().get(30, TimeUnit.SECONDS));
					assertThrows(ExecutionException.class,
						() -> close.onChangesVisible().toCompletableFuture().get(30, TimeUnit.SECONDS));
					for (final CommitBehavior behavior : CommitBehavior.values()) {
						assertSame(failure, assertThrows(ExecutionException.class,
							() -> progress.on(behavior).toCompletableFuture().get(30, TimeUnit.SECONDS)).getCause());
					}
				} else {
					final CommitVersions visible = close.onChangesVisible().toCompletableFuture()
						.get(30, TimeUnit.SECONDS);
					assertTrue(close.onWalAppended().toCompletableFuture().isCompletedExceptionally());
					for (final CommitBehavior behavior : CommitBehavior.values()) {
						assertEquals(visible, progress.on(behavior).toCompletableFuture().get(30, TimeUnit.SECONDS));
					}
				}
			}
		}

		/**
		 * @param configuration connection to the test server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Close listeners can await another caller's close stage")
		void shouldCompleteBothListenersWhenTheyAwaitEachOthersClose(
			@Nonnull EvitaClientConfiguration configuration
		) throws Exception {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final AtomicInteger terminations = new AtomicInteger();
				final EvitaClientSession session = client.createSession(new SessionTraits(
					TEST_CATALOG, closed -> terminations.incrementAndGet(), SessionFlags.READ_WRITE
				));
				session.upsertEntity(new EntityUpsertMutation(
					Entities.PRODUCT, 104, EntityExistence.MUST_NOT_EXIST, List.of()
				));
				interceptor.inject("Close", Fault.ANSWER_HELD);
				final CompletableFuture<CommitVersions> first =
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture();
				final CompletableFuture<CommitVersions> second =
					session.closeNow(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE).toCompletableFuture();
				final CompletableFuture<CommitVersions> firstListener = first.thenApply(versions -> second.join());
				final CompletableFuture<CommitVersions> secondListener = second.thenApply(versions -> first.join());
				interceptor.awaitHeldAnswer();
				final CompletableFuture<Void> delivery = CompletableFuture.runAsync(interceptor::deliverHeldAnswer);
				try {
					delivery.get(30, TimeUnit.SECONDS);
					assertEquals(firstListener.get(30, TimeUnit.SECONDS), secondListener.get(30, TimeUnit.SECONDS));
					assertSame(first, second);
					assertEquals(1, terminations.get());
				} finally {
					first.cancel(false);
					second.cancel(false);
				}
			}
		}

		/**
		 * @param configuration connection to the test server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("A close listener can await the progress of the same close")
		void shouldCompleteProgressWhenCloseListenerAwaitsIt(
			@Nonnull EvitaClientConfiguration configuration
		) throws Exception {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final EvitaClientSession session = client.createSession(new SessionTraits(
					TEST_CATALOG, SessionFlags.READ_WRITE
				));
				interceptor.inject("Close", Fault.ANSWER_HELD);
				final CompletableFuture<CommitVersions> close =
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture();
				final CompletableFuture<CommitVersions> visible =
					session.closeNowWithProgress().onChangesVisible().toCompletableFuture();
				final CompletableFuture<CommitVersions> listener = close.thenApply(versions -> visible.join());
				final CompletableFuture<Void> delivery = CompletableFuture.runAsync(interceptor::deliverHeldAnswer);
				try {
					delivery.get(30, TimeUnit.SECONDS);
					assertEquals(close.join(), listener.get(30, TimeUnit.SECONDS));
				} finally {
					visible.cancel(false);
				}
			}
		}

		/**
		 * Even a checked updater exception releases both session registrations.
		 *
		 * @param warmingUp whether to update a catalog that has yet to go live
		 * @param evita the engine behind the running server
		 * @param configuration the configuration of a client connecting to the server
		 * @throws Exception if the termination callback does not arrive
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("A checked exception from an async function preserves the failure and closes its session")
		void shouldCloseUpdateSessionWhenFunctionThrowsCheckedException(
			boolean warmingUp, @Nonnull Evita evita, @Nonnull EvitaClientConfiguration configuration
		) throws Exception {
			final String catalog = warmingUp ? "checkedUpdateWarmUp" : TEST_CATALOG;
			if (warmingUp) {
				evita.defineCatalog(catalog);
			}
			final IOException expected = new IOException();
			final AtomicReference<EvitaSessionContract> updaterSession = new AtomicReference<>();
			final CompletableFuture<EvitaSessionContract> terminated = new CompletableFuture<>();
			try (final EvitaClient client = new EvitaClient(configuration, null, terminated::complete)) {
				assertSame(expected, assertThrows(IOException.class, () -> client.updateCatalogAsync(
					catalog,
					(Function<EvitaSessionContract, Void>) session -> {
						updaterSession.set(session);
						return throwCheckedUpdateFailure(expected);
					},
					CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
				)));
				final EvitaSessionContract session = updaterSession.get();
				assertFalse(session.isActive());
				assertSame(session, terminated.get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS));
				assertTrue(client.getSessionById(session.getId()).isEmpty());
				assertTrue(evita.getSessionById(session.getId()).isEmpty());
			}
		}

		/**
		 * Delivers the checked exception through a function that declares no checked exceptions.
		 *
		 * @param failure the updater's exception
		 * @return never returns
		 */
		@Nullable
		@SneakyThrows(IOException.class)
		private static Void throwCheckedUpdateFailure(@Nonnull IOException failure) {
			throw failure;
		}

		/**
		 * Unreadable details must leave the original gRPC failure on whichever close stage the caller awaits.
		 *
		 * @param call the RPC that closes the session
		 * @param configuration the configuration of a client connecting to the server
		 */
		@ParameterizedTest
		@ValueSource(strings = {"Close", "CloseWithProgress", "GoLiveAndCloseWithProgress"})
		@UseDataSet(DATA_SET)
		@DisplayName("A malformed error detail leaves the original failure on the close stage")
		void shouldCompleteCloseWhenErrorDetailIsMalformed(
			@Nonnull String call, @Nonnull EvitaClientConfiguration configuration
		) {
			final FaultInjector interceptor = new FaultInjector();
			interceptor.inject(call, Fault.MISMATCHED_STATUS_DETAIL);
			final EvitaClient client = createClient(configuration, interceptor);
			try {
				final EvitaSessionContract session = client.createReadWriteSession(TEST_CATALOG);
				session.setRollbackOnly();
				final CompletableFuture<?> result = switch (call) {
					case "Close" -> session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture();
					case "CloseWithProgress" -> session.closeNowWithProgress().onChangesVisible().toCompletableFuture();
					case "GoLiveAndCloseWithProgress" ->
						session.goLiveAndCloseWithProgress().onCompletion().toCompletableFuture();
					default -> throw new IllegalArgumentException(call);
				};
				final ExecutionException failure = assertThrows(
					ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS)
				);
				final StatusRuntimeException status =
					assertInstanceOf(StatusRuntimeException.class, failure.getCause());
				assertEquals(Status.Code.INTERNAL, status.getStatus().getCode());
				assertTrue(status.getTrailers() != null && !status.getTrailers().keys().isEmpty());
			} finally {
				closeWithoutBlocking(client);
			}
		}

		/**
		 * Both go-live RPCs report the same refusal even if rolling back the transaction fails during cleanup.
		 *
		 * @param progress whether to use the streaming RPC
		 * @param server the running server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("The go-live refusal reaches the client when rollback cleanup throws")
		void shouldReportGoLiveRefusalWhenRollbackCleanupThrows(boolean progress, @Nonnull EvitaServer server) {
			final EvitaInternalSessionContract session = (EvitaInternalSessionContract)
				server.getEvita().createReadWriteSession(TEST_CATALOG);
			final EvitaInvalidUsageException refusal =
				assertThrows(EvitaInvalidUsageException.class, session::goLiveAndCloseWithProgress);
			session.execute((Consumer<EvitaSessionContract>) ignored ->
				Transaction.registerCloseable(() -> { throw new AssertionError("Rollback cleanup failed"); })
			);
			final EvitaSessionServiceBlockingStub grpc = TestGrpcClientBuilderCreator
				.getBuilder(new ClientSessionInterceptor(), server.getExternalApiServer())
				.build(EvitaSessionServiceBlockingStub.class)
				.withDeadlineAfter(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
			SessionIdHolder.setSessionId(session.getId().toString());
			try {
				final StatusRuntimeException failure = assertThrows(StatusRuntimeException.class, () -> {
					if (progress) {
						grpc.goLiveAndCloseWithProgress(Empty.getDefaultInstance()).hasNext();
					} else {
						grpc.goLiveAndClose(Empty.getDefaultInstance());
					}
				});
				assertEquals(Status.Code.INVALID_ARGUMENT, failure.getStatus().getCode());
				assertTrue(failure.getStatus().getDescription().startsWith(refusal.getErrorCode() + ": "));
			} finally {
				SessionIdHolder.reset();
			}
		}

		/**
		 * A refused go-live releases the server session, along with any pending writes it held.
		 *
		 * @param evita the engine behind the running server
		 * @param client the driver connected to it
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Refusing to go live a second time closes the session and discards its changes")
		void shouldCloseServerSessionWhenGoLiveIsRefused(@Nonnull Evita evita, @Nonnull EvitaClient client) {
			final EvitaSessionContract session = client.createReadWriteSession(TEST_CATALOG);
			session.createNewEntity(Entities.PRODUCT, 100).upsertVia(session);
			final EvitaSessionContract serverSession = evita.getSessionById(session.getId()).orElseThrow();
			try {
				assertThrows(CompletionException.class, session::goLiveAndClose);
				assertFalse(session.isActive());
				assertTrue(evita.getSessionById(session.getId()).isEmpty());
				try (final EvitaSessionContract reader = client.createReadOnlySession(TEST_CATALOG)) {
					assertTrue(reader.getEntity(Entities.PRODUCT, 100).isEmpty());
				}
			} finally {
				if (serverSession.isActive()) {
					serverSession.setRollbackOnly();
					serverSession.closeNowWithProgress();
				}
			}
		}

		/**
		 * Both go-live forms report that a session which the server already removed has terminated.
		 *
		 * @param progress whether to await the progress explicitly
		 * @param evita the engine behind the running server
		 * @param client the driver connected to it
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Go-live reports termination when the server already closed the session")
		void shouldReportTerminationWhenGoLiveSessionIsGone(
			boolean progress, @Nonnull Evita evita, @Nonnull EvitaClient client
		) {
			final EvitaSessionContract session = client.createReadOnlySession(TEST_CATALOG);
			evita.terminateSession(evita.getSessionById(session.getId()).orElseThrow());

			final CompletionException failure = assertThrows(CompletionException.class, () -> {
				if (progress) {
					session.goLiveAndCloseWithProgress().onCompletion().toCompletableFuture().join();
				} else {
					session.goLiveAndClose();
				}
			});
			assertInstanceOf(InstanceTerminatedException.class, failure.getCause());
			assertFalse(session.isActive());
		}

		/**
		 * An old server's status without typed rollback detail is still reported as a gRPC failure.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("An untyped rollback status retains its gRPC status")
		void shouldKeepStatusWhenRollbackDetailIsAbsent(@Nonnull EvitaClientConfiguration configuration) {
			final FaultInjector interceptor = new FaultInjector();
			interceptor.inject("CloseWithProgress", Fault.UNTYPED_INVALID_ARGUMENT);
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final EvitaSessionContract session = client.createReadWriteSession(TEST_CATALOG);
				session.setRollbackOnly();
				final CompletionException failure = assertThrows(CompletionException.class, session::close);
				assertEquals(Status.Code.INVALID_ARGUMENT,
					assertInstanceOf(StatusRuntimeException.class, failure.getCause()).getStatus().getCode());
			}
		}

		/**
		 * Exercises both close RPCs after the server lost the session while the client still held it.
		 *
		 * @param progress whether to use the streaming close
		 * @param evita the embedded engine behind the server
		 * @param client the driver connected to the server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Closing a session removed by the server reports that it terminated")
		void shouldReportTerminationWhenServerAlreadyClosedSession(
			boolean progress, @Nonnull Evita evita, @Nonnull EvitaClient client
		) {
			final EvitaSessionContract session = client.createReadOnlySession(TEST_CATALOG);
			evita.terminateSession(evita.getSessionById(session.getId()).orElseThrow());

			final CompletionException failure = assertThrows(CompletionException.class, () -> {
				if (progress) {
					session.closeNowWithProgress().onChangesVisible().toCompletableFuture().join();
				} else {
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join();
				}
			});
			assertInstanceOf(InstanceTerminatedException.class, failure.getCause());
			assertFalse(session.isActive());
		}

		/**
		 * The application has to learn that the outcome of its transaction is not known.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should fail and release the session when the connection is lost")
		void shouldFailAndReleaseSessionWhenConnectionIsLost(EvitaClientConfiguration configuration) {
			assertFailedCloseReleasesSession(configuration, Fault.CONNECTION_REFUSED);
		}

		/**
		 * The answer carries the committed versions; a close that ends without it must not be taken for a commit.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should fail and release the session when the server ends the call without an answer")
		void shouldFailAndReleaseSessionWhenAnswerIsMissing(EvitaClientConfiguration configuration) {
			assertFailedCloseReleasesSession(configuration, Fault.COMPLETED_WITHOUT_ANSWER);
		}

		/**
		 * The application learns about its failure at once, before the server confirms the rollback.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should hide the schema of a failed update before the server answers the close")
		void shouldHideSchemaOfFailedUpdateWhenCloseIsNotAnswered(@Nonnull EvitaClientConfiguration configuration) {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				interceptor.inject("Close", Fault.ANSWER_HELD);
				final CommitProgress progress = client.updateCatalogAsync(
					TEST_CATALOG,
					(Consumer<EvitaSessionContract>) session -> {
						session.defineEntitySchema(Entities.BRAND);
						throw new IllegalStateException("The application failed.");
					}
				);
				try {
					assertThrows(ExecutionException.class, () -> progress.onChangesVisible().toCompletableFuture()
						.get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS));
					client.queryCatalog(TEST_CATALOG, session -> {
						assertTrue(session.getEntitySchema(Entities.BRAND).isEmpty());
					});
				} finally {
					interceptor.deliverHeldAnswer();
				}
			}
		}

		/**
		 * The limit set by the caller must not stop the driver from finishing the close. The editor takes its change
		 * for stored, so it has to be refused once the server reports the conflict.
		 *
		 * @param withProgress  whether the caller asks for the progress of the close or only for its end
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@ParameterizedTest(name = "with progress: {0}")
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("should finish a close whose caller stopped waiting before the server refused it")
		void shouldFinishCloseWhenCallerStoppedWaiting(
			boolean withProgress, @Nonnull EvitaClientConfiguration configuration
		) {
			final String catalogName = withProgress ? "callerTimeoutOfProgress" : "callerTimeout";
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				client.defineCatalog(catalogName);
				client.updateCatalog(catalogName, session -> {
					session.defineEntitySchemaFromModelClass(Brand.class);
					session.createNewEntity(Entities.BRAND, 1).upsertVia(session);
					session.goLiveAndClose();
				});
				final AtomicInteger terminations = new AtomicInteger();
				final EvitaClientSession session = client.createSession(new SessionTraits(
					catalogName, closed -> terminations.incrementAndGet(), SessionFlags.READ_WRITE
				));
				final BrandEditor editor = session.getEntity(Brand.class, 1, attributeContentAll()).orElseThrow()
					.openForWrite().setCode("refused");
				editor.upsertVia(session);
				client.updateCatalog(catalogName, other -> {
					other.getEntity(Entities.BRAND, 1, attributeContentAll()).orElseThrow()
						.openForWrite().setAttribute("code", "stored").upsertVia(other);
				});

				interceptor.inject(withProgress ? "CloseWithProgress" : "Close", Fault.ANSWER_HELD);
				final CompletionStage<CommitVersions> visible = withProgress ?
					session.closeNowWithProgress().onChangesVisible() :
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				final CompletableFuture<CommitVersions> close = visible.toCompletableFuture();
				assertThrows(CompletionException.class, () -> close.orTimeout(1, TimeUnit.MILLISECONDS).join());
				interceptor.deliverHeldAnswer();

				assertEquals(1, terminations.get(), "The application is told once that the session ended.");
				assertTrue(client.getSessionById(session.getId()).isEmpty());
				client.updateCatalog(catalogName, retry -> {
					assertThrows(EvitaInvalidUsageException.class, () -> editor.upsertVia(retry));
				});
			}
		}

		/**
		 * The stages look complete to the driver, but only because the caller has completed them itself. The session
		 * still has to end when the server finishes the call without telling how the commit ended.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should end the session when the caller completed all the stages and the answer never came")
		void shouldEndSessionWhenCallerCompletedAllStagesAndAnswerIsMissing(
			@Nonnull EvitaClientConfiguration configuration
		) {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final AtomicInteger terminations = new AtomicInteger();
				final EvitaClientSession session = client.createSession(new SessionTraits(
					TEST_CATALOG, closed -> terminations.incrementAndGet(), SessionFlags.READ_WRITE
				));
				interceptor.inject("CloseWithProgress", Fault.ANSWER_HELD);
				final CommitProgress progress = session.closeNowWithProgress();
				final CommitVersions callerVersions = new CommitVersions(99L, 99);
				for (final CommitBehavior stage : CommitBehavior.values()) {
					assertTrue(progress.on(stage).toCompletableFuture().complete(callerVersions));
				}
				interceptor.deliverEndOfHeldAnswer();

				assertEquals(1, terminations.get(), "The application is told once that the session ended.");
				assertTrue(client.getSessionById(session.getId()).isEmpty());
				for (final CommitBehavior stage : CommitBehavior.values()) {
					assertSame(callerVersions, progress.on(stage).toCompletableFuture().join());
				}
			}
		}

		/**
		 * The session is closed along with the request, so a lost connection leaves only the progress to ask.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("should fail the go-live progress and release the session when the connection is lost")
		void shouldFailGoLiveWhenConnectionIsLost(EvitaClientConfiguration configuration) {
			final String catalogName = "goLiveFailure";
			final FaultInjector interceptor = new FaultInjector();
			interceptor.inject("GoLiveAndCloseWithProgress", Fault.CONNECTION_REFUSED);
			final EvitaClient client = createClient(configuration, interceptor);
			try {
				client.defineCatalog(catalogName);
				final EvitaSessionContract session = client.createReadWriteSession(catalogName);

				assertThrows(
					ExecutionException.class,
					() -> session.goLiveAndCloseWithProgress()
						.onCompletion()
						.toCompletableFuture()
						.get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS)
				);
				assertFalse(session.isActive());
				assertTrue(client.getSessionById(session.getId()).isEmpty());
			} finally {
				closeWithoutBlocking(client);
			}
		}

		/**
		 * Closes a session in every form while the server fails the call, and verifies that the failure is reported
		 * and the client forgets the session.
		 *
		 * @param configuration the configuration of a client connecting to the running server
		 * @param fault         the fault to inject into the closing call
		 */
		private static void assertFailedCloseReleasesSession(
			@Nonnull EvitaClientConfiguration configuration,
			@Nonnull Fault fault
		) {
			CLOSE_FORMS.forEach(
				(call, closeForm) -> {
					final FaultInjector interceptor = new FaultInjector();
					interceptor.inject(call, fault);
					final EvitaClient client = createClient(configuration, interceptor);
					try {
						final AtomicInteger terminations = new AtomicInteger();
						final EvitaClientSession session = client.createSession(
							new SessionTraits(TEST_CATALOG, closed -> terminations.incrementAndGet())
						);

						assertTimeoutPreemptively(
							AWAIT_TIMEOUT,
							() -> assertThrows(CompletionException.class, () -> closeForm.accept(session)),
							() -> "The call `" + call + "` left the caller waiting."
						);
						assertFalse(session.isActive());
						assertTrue(client.getSessionById(session.getId()).isEmpty());
						assertEquals(1, terminations.get(), "The application is told once that the session ended.");

						// a repeated close has no other outcome to offer
						final CommitProgress progress = session.closeNowWithProgress();
						assertThrows(
							ExecutionException.class,
							() -> progress.onChangesVisible()
								.toCompletableFuture()
								.get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS)
						);
					} finally {
						closeWithoutBlocking(client);
					}
				}
			);
		}

		/**
		 * Closes the client, which waits for its sessions to be closed, but gives up on it after a while. A session
		 * whose close never ends is the failure these tests look for, and it must not stop the whole test run.
		 *
		 * @param client the client to close
		 */
		private static void closeWithoutBlocking(@Nonnull EvitaClient client) {
			CompletableFuture.runAsync(client::close)
				.completeOnTimeout(null, AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS)
				.join();
		}

	}

	/**
	 * Rollback status from the server and progress reported to the application.
	 */
	@Nested
	@DisplayName("Server responses")
	class ServerResponses {

		/**
		 * The rollback type and its full public message fit within the HTTP/2 header budget.
		 *
		 * @throws Exception if the gRPC server does not start or stop in time
		 */
		@Test
		@DisplayName("A 1,500-byte rollback message arrives as a typed failure under an 8 KiB header limit")
		void shouldRestoreRollbackWhenMessageUsesHeaderBudget() throws Exception {
			final String message = "x".repeat(1_500);
			final Server server = Server.builder().http(0)
				.service(GrpcService.builder().addService(new EvitaSessionServiceImplBase() {
					@Override
					public void close(GrpcCloseRequest request, StreamObserver<GrpcCloseResponse> observer) {
						GlobalExceptionHandlerInterceptor.sendErrorToClient(new RollbackException(message), observer);
					}
				}).build())
				.build();
			server.start().get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
			try (final ClientFactory factory = ClientFactory.builder().http2MaxHeaderListSize(8_192).build()) {
				final EvitaSessionServiceBlockingStub grpc = GrpcClients
					.builder("gproto+h2c://127.0.0.1:" + server.activeLocalPort())
					.factory(factory)
					.build(EvitaSessionServiceBlockingStub.class)
					.withDeadlineAfter(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
				final StatusRuntimeException status = assertThrows(
					StatusRuntimeException.class, () -> grpc.close(GrpcCloseRequest.getDefaultInstance())
				);
				final RollbackException rollback = assertInstanceOf(
					RollbackException.class, EvitaClient.transformStatusRuntimeException(status, () -> { })
				);
				assertEquals(message, rollback.getPublicMessage());
			} finally {
				server.stop().get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
			}
		}

		/**
		 * Reading the flag leaves the transaction lookup for the first operation that needs the transaction.
		 *
		 * @param configuration the configuration of a client connecting to the server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Reading rollback-only before fetching a transaction stays local")
		void shouldKeepRollbackOnlyLocalWhenTransactionIsUnfetched(@Nonnull EvitaClientConfiguration configuration) {
			final FaultInjector interceptor = new FaultInjector();
			try (
				final EvitaClient client = createClient(configuration, interceptor);
				final EvitaSessionContract session = client.createReadWriteSession(TEST_CATALOG)
			) {
				assertFalse(session.isRollbackOnly());
				assertEquals(0, interceptor.transactionLookups.get());
			}
		}

		/**
		 * A server-side rollback is fetched on demand and remembered by the client.
		 *
		 * @param evita the engine behind the running server
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@Test
		@UseDataSet(DATA_SET)
		@DisplayName("Rollback-only is retrieved on demand and retained once the server reports it")
		void shouldRetainRollbackOnlyWhenServerReportsIt(
			@Nonnull Evita evita, @Nonnull EvitaClientConfiguration configuration
		) {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final EvitaSessionContract session = client.createReadWriteSession(TEST_CATALOG);
				session.createNewEntity(Entities.PRODUCT, 100).upsertVia(session);
				assertFalse(session.isRollbackOnly());
				evita.getSessionById(session.getId()).orElseThrow().setRollbackOnly();
				try {
					assertTrue(session.isRollbackOnly());
					assertEquals(3, interceptor.transactionLookups.get());
					assertTrue(session.isRollbackOnly());
					assertEquals(3, interceptor.transactionLookups.get());
					final CompletionException failure = assertThrows(CompletionException.class, session::close);
					assertInstanceOf(RollbackException.class, failure.getCause());
					assertEquals(3, interceptor.transactionLookups.get());
				} finally {
					if (session.isActive()) {
						session.closeNowWithProgress().onChangesVisible().toCompletableFuture()
							.handle((versions, failure) -> null).join();
					}
				}
			}
		}

		/**
		 * Closing without a rollback request never fetches the status of the transaction again.
		 *
		 * @param progress whether to use the streaming close
		 * @param configuration the configuration of a client connecting to the running server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Both close forms use local rollback state")
		void shouldSkipTransactionLookupWhenClosing(
			boolean progress, @Nonnull EvitaClientConfiguration configuration
		) {
			final FaultInjector interceptor = new FaultInjector();
			try (final EvitaClient client = createClient(configuration, interceptor)) {
				final EvitaSessionContract session = client.createReadWriteSession(TEST_CATALOG);
				assertTrue(session.isTransactionOpen());
				if (progress) {
					session.close();
				} else {
					session.closeNow(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join();
				}
				assertEquals(1, interceptor.transactionLookups.get());
			}
		}

		/**
		 * Progress percentages reach the application once in both engine operation paths.
		 *
		 * @param viaSession whether to invoke go-live on a session instead of applying an engine mutation
		 * @param client the driver connected to the running server
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(DATA_SET)
		@DisplayName("Go-live and engine mutation progress deliver each percentage once")
		void shouldNotifyObserverOnceWhenProgressArrives(boolean viaSession, @Nonnull EvitaClient client)
			throws Exception {
			final String catalog = viaSession ? "sessionProgress" : "mutationProgress";
			client.defineCatalog(catalog);
			final List<Integer> percentages = new ArrayList<>();
			if (viaSession) {
				try (final EvitaSessionContract session = client.createReadWriteSession(catalog)) {
					session.goLiveAndCloseWithProgress(percentages::add).onCompletion().toCompletableFuture()
						.get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
				}
			} else {
				client.applyMutation(new MakeCatalogAliveMutation(catalog), percentages::add)
					.onCompletion().toCompletableFuture().get(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
			}
			assertTrue(percentages.contains(100));
			assertEquals(percentages.stream().distinct().toList(), percentages);
		}
	}

	/**
	 * What the interceptor does to a call.
	 */
	enum Fault {

		/**
		 * The call fails before it reaches the server.
		 */
		CONNECTION_REFUSED,
		/**
		 * The call ends with a legacy invalid-argument status.
		 */
		UNTYPED_INVALID_ARGUMENT,
		/**
		 * The transport status and rich status disagree on the error code.
		 */
		MISMATCHED_STATUS_DETAIL,
		/**
		 * The call ends successfully, but without any message, and never reaches the server.
		 */
		COMPLETED_WITHOUT_ANSWER,
		/**
		 * All the messages arrive, but the end of the call is replaced by a lost connection.
		 */
		CONNECTION_LOST_AT_THE_END,
		/**
		 * All the messages arrive, but the end of the call does not, as if the server had more to send.
		 */
		END_WITHHELD,
		/**
		 * The answer to the next call waits in the interceptor until the test delivers it.
		 */
		ANSWER_HELD

	}

	/**
	 * Interceptor that injects faults into chosen calls and records call deadlines, cancellations, and statuses.
	 */
	static final class FaultInjector implements ClientInterceptor {
		/**
		 * Faults to inject, by the name of the called method.
		 */
		private final Map<String, Fault> faults = new ConcurrentHashMap<>();
		/**
		 * Time the last call of the method had to finish, by the name of the method.
		 */
		private final Map<String, Duration> timeouts = new ConcurrentHashMap<>();
		/**
		 * Last status received for each method.
		 */
		private final Map<String, Status.Code> statuses = new ConcurrentHashMap<>();
		/**
		 * Names of the methods whose call the driver cancelled.
		 */
		private final Set<String> cancelledCalls = ConcurrentHashMap.newKeySet();
		/**
		 * Number of transaction lookups sent by this client.
		 */
		private final AtomicInteger transactionLookups = new AtomicInteger();
		/**
		 * Events of the held answer in the order of their arrival.
		 */
		private final List<Runnable> heldEvents = new CopyOnWriteArrayList<>();
		/**
		 * Completes when the server has finished the call whose answer is held.
		 */
		private final CompletableFuture<Void> heldAnswerComplete = new CompletableFuture<>();

		/**
		 * Injects the fault into every following call of the method.
		 *
		 * @param methodName the name of the method without its service
		 * @param fault      the fault to inject
		 */
		void inject(@Nonnull String methodName, @Nonnull Fault fault) {
			this.faults.put(methodName, fault);
		}

		/**
		 * Returns the time the last call of the method had to finish.
		 *
		 * @param methodName the name of the method without its service
		 * @return the time between the start of the call and its deadline
		 */
		@Nonnull
		Duration getTimeoutOf(@Nonnull String methodName) {
			final Duration timeout = this.timeouts.get(methodName);
			assertTrue(timeout != null, () -> "The method `" + methodName + "` has not been called with a deadline.");
			return timeout;
		}

		/**
		 * Returns the names of the methods whose call the driver cancelled.
		 *
		 * @return the names of the methods without their service
		 */
		@Nonnull
		Set<String> getCancelledCalls() {
			return this.cancelledCalls;
		}

		/**
		 * Waits until the held answer is complete and passes it to the driver on this thread.
		 */
		void deliverHeldAnswer() {
			awaitHeldAnswer();
			this.heldEvents.forEach(Runnable::run);
		}

		/**
		 * Waits until the server has finished the call without delivering the held response.
		 */
		void awaitHeldAnswer() {
			this.heldAnswerComplete.orTimeout(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
		}

		/**
		 * Waits until the held answer is complete and passes only its end to the driver, as if the server had finished
		 * the call without any message.
		 */
		void deliverEndOfHeldAnswer() {
			this.heldAnswerComplete.orTimeout(AWAIT_TIMEOUT.toSeconds(), TimeUnit.SECONDS).join();
			this.heldEvents.get(this.heldEvents.size() - 1).run();
		}

		/**
		 * Remembers an event together with the request context that the driver reads when it handles the event.
		 *
		 * @param event delivery of the event to the driver
		 */
		private void hold(@Nonnull Runnable event) {
			final ClientRequestContext context = ClientRequestContext.current();
			this.heldEvents.add(() -> {
				try (final SafeCloseable ignored = context.push()) {
					event.run();
				}
			});
		}

		@Override
		public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
			MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next
		) {
			final String methodName = String.valueOf(method.getBareMethodName());
			if ("GetTransactionId".equals(methodName)) {
				this.transactionLookups.incrementAndGet();
			}
			final Deadline deadline = callOptions.getDeadline();
			if (deadline != null) {
				this.timeouts.put(methodName, Duration.ofMillis(deadline.timeRemaining(TimeUnit.MILLISECONDS)));
			}
			final Fault fault = this.faults.get(methodName);
			if (fault == Fault.ANSWER_HELD) {
				this.faults.remove(methodName);
			}
			if (fault == Fault.CONNECTION_REFUSED) {
				return new FinishedCall<>(Status.UNAVAILABLE.withDescription("The connection was refused."));
			} else if (fault == Fault.UNTYPED_INVALID_ARGUMENT) {
				return new FinishedCall<>(Status.INVALID_ARGUMENT);
			} else if (fault == Fault.COMPLETED_WITHOUT_ANSWER) {
				return new FinishedCall<>(Status.OK);
			}
			return new SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
				@Override
				public void start(Listener<RespT> responseListener, Metadata headers) {
					super.start(
						new SimpleForwardingClientCallListener<>(responseListener) {
							@Override
							public void onMessage(RespT message) {
								if (fault == Fault.ANSWER_HELD) {
									hold(() -> delegate().onMessage(message));
									// the driver asks for the next message only after it has received this one
									request(1);
								} else {
									super.onMessage(message);
								}
							}

							@Override
							public void onClose(Status status, Metadata trailers) {
								FaultInjector.this.statuses.put(methodName, status.getCode());
								if (fault == Fault.ANSWER_HELD) {
									hold(() -> delegate().onClose(status, trailers));
									FaultInjector.this.heldAnswerComplete.complete(null);
								} else if (fault == Fault.CONNECTION_LOST_AT_THE_END) {
									super.onClose(
										Status.UNAVAILABLE.withDescription("The connection was lost."), trailers
									);
								} else if (fault == Fault.MISMATCHED_STATUS_DETAIL) {
									final StatusRuntimeException richStatus = StatusProto.toStatusRuntimeException(
										com.google.rpc.Status.newBuilder().setCode(Status.Code.INVALID_ARGUMENT.value())
											.build()
									);
									super.onClose(Status.INTERNAL, richStatus.getTrailers());
								} else if (fault != Fault.END_WITHHELD) {
									super.onClose(status, trailers);
								}
							}
						},
						headers
					);
				}

				@Override
				public void cancel(@Nullable String message, @Nullable Throwable cause) {
					FaultInjector.this.cancelledCalls.add(methodName);
					super.cancel(message, cause);
				}
			};
		}
	}

	/**
	 * Call that ends with the given status as soon as it is started, without contacting the server.
	 *
	 * @param <ReqT>  the type of the request
	 * @param <RespT> the type of the response
	 */
	private static final class FinishedCall<ReqT, RespT> extends ClientCall<ReqT, RespT> {
		/**
		 * Status the call ends with.
		 */
		private final Status status;

		/**
		 * Creates the call.
		 *
		 * @param status the status the call ends with
		 */
		FinishedCall(@Nonnull Status status) {
			this.status = status;
		}

		@Override
		public void start(Listener<RespT> responseListener, Metadata headers) {
			responseListener.onClose(this.status, new Metadata());
		}

		@Override
		public void request(int numMessages) {
			// there is nothing to receive
		}

		@Override
		public void cancel(@Nullable String message, @Nullable Throwable cause) {
			// the call is over already
		}

		@Override
		public void halfClose() {
			// there is nobody to send to
		}

		@Override
		public void sendMessage(ReqT message) {
			// there is nobody to send to
		}
	}

	/**
	 * Read contract of a brand.
	 */
	@Entity(name = Entities.BRAND)
	public interface Brand extends SealedInstance<Brand, BrandEditor>, Serializable {

		@PrimaryKey(autoGenerate = false)
		int getId();

		@Attribute(name = "code", nullable = true)
		@Nullable
		String getCode();

	}

	/**
	 * Write contract of a brand.
	 */
	public interface BrandEditor extends Brand, InstanceEditor<Brand> {

		@Nonnull
		BrandEditor setCode(@Nonnull String code);

	}

}
