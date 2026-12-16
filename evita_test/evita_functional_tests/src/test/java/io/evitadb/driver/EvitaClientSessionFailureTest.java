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
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.SessionTraits;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.driver.config.ClientTimeoutOptions;
import io.evitadb.driver.config.ClientTlsOptions;
import io.evitadb.driver.config.EvitaClientConfiguration;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.configuration.ApiOptions;
import io.evitadb.externalApi.configuration.HostDefinition;
import io.evitadb.externalApi.grpc.GrpcProvider;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.DRIVER;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SESSION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
	 * What the interceptor does to a call.
	 */
	private enum Fault {

		/**
		 * The call fails before it reaches the server.
		 */
		CONNECTION_REFUSED,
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
		END_WITHHELD

	}

	/**
	 * Interceptor that injects faults into chosen calls and records call deadlines, cancellations, and statuses.
	 */
	private static final class FaultInjector implements ClientInterceptor {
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

		@Override
		public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
			MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next
		) {
			final String methodName = String.valueOf(method.getBareMethodName());
			final Deadline deadline = callOptions.getDeadline();
			if (deadline != null) {
				this.timeouts.put(methodName, Duration.ofMillis(deadline.timeRemaining(TimeUnit.MILLISECONDS)));
			}
			final Fault fault = this.faults.get(methodName);
			if (fault == Fault.CONNECTION_REFUSED) {
				return new FinishedCall<>(Status.UNAVAILABLE.withDescription("The connection was refused."));
			} else if (fault == Fault.COMPLETED_WITHOUT_ANSWER) {
				return new FinishedCall<>(Status.OK);
			}
			return new SimpleForwardingClientCall<>(next.newCall(method, callOptions)) {
				@Override
				public void start(Listener<RespT> responseListener, Metadata headers) {
					super.start(
						new SimpleForwardingClientCallListener<>(responseListener) {
							@Override
							public void onClose(Status status, Metadata trailers) {
								FaultInjector.this.statuses.put(methodName, status.getCode());
								if (fault == Fault.CONNECTION_LOST_AT_THE_END) {
									super.onClose(
										Status.UNAVAILABLE.withDescription("The connection was lost."), trailers
									);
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

}
