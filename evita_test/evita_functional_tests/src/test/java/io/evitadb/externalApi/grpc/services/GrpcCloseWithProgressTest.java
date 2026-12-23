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

import com.linecorp.armeria.common.ContextAwareEventLoop;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.CommitProgress;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.core.Evita;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc;
import io.evitadb.externalApi.grpc.generated.GrpcCloseWithProgressRequest;
import io.evitadb.externalApi.grpc.generated.GrpcCloseWithProgressResponse;
import io.evitadb.externalApi.grpc.services.GrpcWorkerInterruptionTest.RecordingServerCall;
import io.evitadb.externalApi.grpc.services.interceptors.ServerSessionInterceptor;
import io.evitadb.test.EvitaTestSupport;
import io.grpc.Context;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.Status;
import io.grpc.stub.ServerCalls;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;
import static io.evitadb.externalApi.grpc.generated.GrpcTransactionPhase.CHANGES_VISIBLE;
import static io.evitadb.externalApi.grpc.generated.GrpcTransactionPhase.CONFLICTS_RESOLVED;
import static io.evitadb.externalApi.grpc.generated.GrpcTransactionPhase.WAL_PERSISTED;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.SESSION;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the ordering of the close progress stream through gRPC dispatch and an event-loop transport.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("gRPC session close")
@Tag(GRPC)
@Tag(SESSION)
class GrpcCloseWithProgressTest implements EvitaTestSupport {

	/**
	 * Covers stage delivery and termination after a commit completes during listener registration.
	 */
	@Nested
	@DisplayName("Commit progress")
	@Tag(GRPC)
	@Tag(SESSION)
	class CommitProgressStream {

		/**
		 * Forces the first stage to complete on another thread during listener registration.
		 *
		 * @param directExecutor whether the request executor runs on the caller
		 * @throws Exception if the request or transport does not complete
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Delivers all phases in order when the commit completes during registration")
		void shouldSendProgressInOrderWhenCommitCompletesDuringRegistration(boolean directExecutor)
			throws Exception {
			assertEquals(
				List.of("headers", CONFLICTS_RESOLVED, WAL_PERSISTED, CHANGES_VISIBLE, Status.Code.OK),
				invokeClose(directExecutor, null)
			);
		}

		/**
		 * Reports the last phase while the write-ahead log phase is still open.
		 *
		 * @param directExecutor whether the request executor runs on the caller
		 * @throws Exception if the request or transport does not complete
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Delivers the log phase before the visibility phase that completes first")
		void shouldSendProgressInOrderWhenVisibilityCompletesFirst(boolean directExecutor) throws Exception {
			final CompletableFuture<CommitVersions> walAppended = new CompletableFuture<>();
			final CompletableFuture<CommitVersions> completed = CompletableFuture.completedFuture(
				new CommitVersions(1, 1)
			);
			assertEquals(
				List.of("headers", CONFLICTS_RESOLVED, WAL_PERSISTED, CHANGES_VISIBLE, Status.Code.OK),
				invokeClose(
					directExecutor,
					new CommitProgressRecord() {
						@Nonnull
						@Override
						public CompletionStage<CommitVersions> onConflictResolved() {
							return completed;
						}

						@Nonnull
						@Override
						public CompletionStage<CommitVersions> onWalAppended() {
							return walAppended;
						}

						@Nonnull
						@Override
						public CompletionStage<CommitVersions> onChangesVisible() {
							return completed;
						}
					},
					() -> walAppended.complete(new CommitVersions(1, 1))
				)
			);
		}

		/**
		 * Fails the remaining stages after conflict resolution has completed.
		 *
		 * @throws Exception if the request or transport does not complete
		 */
		@Test
		@DisplayName("Delivers one terminal error after the completed phase when the commit fails")
		void shouldSendOneTerminalErrorWhenCommitFails() throws Exception {
			assertEquals(
				List.of("headers", CONFLICTS_RESOLVED, Status.Code.INVALID_ARGUMENT),
				invokeClose(true, new EvitaInvalidUsageException("Commit rejected"))
			);
		}
	}

	/**
	 * Closes a session whose commit completes or fails on another thread while the listeners are being registered.
	 *
	 * @param directExecutor whether the request executor runs on the caller
	 * @param failure failure of the remaining stages, or null for a successful commit
	 * @return the headers, phases, and terminal status observed by the transport, including rejected writes
	 * @throws Exception if the request or transport does not complete
	 */
	@Nonnull
	private List<Object> invokeClose(boolean directExecutor, @Nullable RuntimeException failure) throws Exception {
		try (final ExecutorService committer = Executors.newSingleThreadExecutor()) {
			return invokeClose(
				directExecutor,
				new CommitProgressRecord() {
					@Nonnull
					@Override
					public CompletionStage<CommitVersions> onWalAppended() {
						// Let completion finish before registering the second listener.
						try {
							committer.submit(() -> {
								final CommitVersions versions = new CommitVersions(1, 1);
								if (failure == null) {
									this.complete(versions);
								} else {
									this.complete(WAIT_FOR_CONFLICT_RESOLUTION, versions);
									this.completeExceptionally(failure);
								}
							}).get(30, SECONDS);
						} catch (InterruptedException ex) {
							Thread.currentThread().interrupt();
							throw new AssertionError(ex);
						} catch (ExecutionException | TimeoutException ex) {
							throw new AssertionError(ex);
						}
						return super.onWalAppended();
					}
				},
				null
			);
		}
	}

	/**
	 * Dispatches a close with both request contexts installed and drains the transport before reading its trace.
	 *
	 * @param directExecutor whether the request executor runs on the caller
	 * @param progress the progress of the commit returned by the closed session
	 * @param afterFirstMessage completes the commit once the first phase has been sent, or null when it completes alone
	 * @return the headers, phases, and terminal status observed by the transport, including rejected writes
	 * @throws Exception if the request or transport does not complete
	 */
	@Nonnull
	private List<Object> invokeClose(
		boolean directExecutor, @Nonnull CommitProgress progress, @Nullable Runnable afterFirstMessage
	) throws Exception {
		final TestPaths paths = createTestPaths("grpc-close-progress");
		final ServiceRequestContext ctx =
			ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/grpc")).build();
		final ContextAwareEventLoop eventLoop = ctx.eventLoop();
		final Metadata metadata = new Metadata();
		try (
			final Evita evita = new Evita(
				newTestEvitaConfigurationBuilder(paths).build(), true, null, null, directExecutor
			)
		) {
			evita.defineCatalog(TEST_CATALOG);
			try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
				final EvitaInternalSessionContract observedSession = (EvitaInternalSessionContract)
					Proxy.newProxyInstance(
						EvitaInternalSessionContract.class.getClassLoader(),
						new Class<?>[]{EvitaInternalSessionContract.class},
						(proxy, method, args) -> method.getName().equals("closeNowWithProgress") ?
							progress : method.invoke(session, args)
					);
				final EvitaSessionService service = new EvitaSessionService(evita, new HeaderOptions(), 30_000);
				final EventLoopServerCall call = new EventLoopServerCall(eventLoop);
				final ServerCall.Listener<GrpcCloseWithProgressRequest> listener =
					ServerCalls.<GrpcCloseWithProgressRequest, GrpcCloseWithProgressResponse>asyncServerStreamingCall(
						service::closeWithProgress
					).startCall(call, metadata);
				eventLoop.submit(() -> Context.current().withValues(
					ServerSessionInterceptor.METADATA, metadata, ServerSessionInterceptor.SESSION, observedSession
				).run(() -> ctx.run(() -> {
					listener.onMessage(GrpcCloseWithProgressRequest.getDefaultInstance());
					listener.onHalfClose();
				}))).get(30, SECONDS);
				if (afterFirstMessage != null) {
					assertTrue(call.firstMessageSent.await(30, SECONDS));
					// let the event loop send whatever else is queued by now
					eventLoop.submit(() -> {}).get(30, SECONDS);
					afterFirstMessage.run();
				}
				call.status.get(30, SECONDS);
				return eventLoop.submit(() -> List.copyOf(call.events)).get(30, SECONDS);
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Applies Armeria's streaming write rules and records the events in the order they reach the transport.
	 *
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	private static class EventLoopServerCall
		extends RecordingServerCall<GrpcCloseWithProgressRequest, GrpcCloseWithProgressResponse> {

		private final ContextAwareEventLoop eventLoop;
		private final List<Object> events = new ArrayList<>();
		private final CountDownLatch firstMessageSent = new CountDownLatch(1);
		private boolean headersSent;

		/**
		 * Creates a streaming call bound to the request event loop.
		 *
		 * @param eventLoop the loop that applies all transport writes
		 */
		EventLoopServerCall(@Nonnull ContextAwareEventLoop eventLoop) {
			super(EvitaSessionServiceGrpc.getCloseWithProgressMethod());
			this.eventLoop = eventLoop;
		}

		@Override
		public void sendHeaders(@Nonnull Metadata headers) {
			this.write(() -> {
				if (this.headersSent || this.status.isDone()) {
					throw new IllegalStateException("Cannot send headers");
				}
				this.headersSent = true;
				this.events.add("headers");
			});
		}

		@Override
		public void sendMessage(@Nonnull GrpcCloseWithProgressResponse message) {
			this.write(() -> {
				if (!this.headersSent) {
					this.events.add("missing headers for " + message.getFinishedPhase());
					throw new IllegalStateException("Cannot send message before headers");
				}
				if (this.status.isDone()) {
					throw new IllegalStateException("Cannot send message after close");
				}
				this.events.add(message.getFinishedPhase());
				this.firstMessageSent.countDown();
			});
		}

		@Override
		public void close(@Nonnull Status status, @Nonnull Metadata trailers) {
			this.write(() -> {
				if (this.status.isDone()) {
					throw new IllegalStateException("Cannot close twice");
				}
				this.events.add(status.getCode());
				super.close(status, trailers);
			});
		}

		/**
		 * Queues off-loop writes while allowing a write from the loop to run immediately.
		 *
		 * @param action the transport write
		 */
		private void write(@Nonnull Runnable action) {
			if (this.eventLoop.inEventLoop()) {
				action.run();
			} else {
				this.eventLoop.execute(action);
			}
		}
	}
}
