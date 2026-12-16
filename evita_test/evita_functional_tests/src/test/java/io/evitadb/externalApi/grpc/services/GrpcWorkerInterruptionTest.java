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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.protobuf.Empty;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.ThreadPoolOptions;
import io.evitadb.api.exception.InterruptedSessionCallException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.ClientCallableTask;
import io.evitadb.core.executor.ObservableThreadExecutor;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.grpc.generated.EvitaServiceGrpc;
import io.evitadb.externalApi.grpc.generated.EvitaSessionServiceGrpc;
import io.evitadb.externalApi.grpc.generated.GetMutationsHistoryRequest;
import io.evitadb.externalApi.grpc.generated.GetMutationsHistoryResponse;
import io.evitadb.externalApi.grpc.generated.GrpcFullBackupCatalogResponse;
import io.evitadb.externalApi.grpc.generated.GrpcReadyResponse;
import io.evitadb.externalApi.grpc.services.interceptors.GlobalExceptionHandlerInterceptor;
import io.evitadb.externalApi.grpc.services.interceptors.ServerSessionInterceptor;
import io.evitadb.externalApi.observability.trace.GrpcTracingContext;
import io.evitadb.test.EvitaTestSupport;
import io.grpc.Context;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.ServerCalls;
import lombok.SneakyThrows;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.GRPC;
import static io.evitadb.test.TestTags.SESSION;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Exercises how an interrupted gRPC call is classified: both cancellable service workers, run with the Armeria
 * context absent from the worker thread, the global error mapper they report to, and the backup progress poll.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("gRPC service worker interruption")
@Tag(GRPC)
@Tag(SESSION)
class GrpcWorkerInterruptionTest implements EvitaTestSupport {

	/**
	 * Uses real gRPC unary dispatch and interrupts a running service task through Armeria or directly.
	 *
	 * @param sessionService whether the worker belongs to the session service
	 * @param wrapped whether the service reports the interrupt through an internal error wrapper
	 * @param interruption how the running worker is interrupted, with the status and log level it must produce
	 * @throws Exception if the worker or cancellation does not complete
	 */
	@ParameterizedTest
	@CsvSource({
		"true, true, DISCONNECT", "true, false, DISCONNECT",
		"true, true, TIMEOUT", "true, false, TIMEOUT",
		"false, true, DISCONNECT", "false, false, DISCONNECT",
		"false, true, TIMEOUT", "false, false, TIMEOUT",
		"true, true, LIVE", "true, false, LIVE",
		"false, true, LIVE", "false, false, LIVE"
	})
	@DisplayName("Uses the request cancellation cause to classify a worker interrupt")
	void shouldClassifyWorkerInterrupt(boolean sessionService, boolean wrapped, @Nonnull Interruption interruption)
		throws Exception {
		final ServiceRequestContext ctx =
			ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/grpc")).build();
		final CompletableFuture<Thread> workerStarted = new CompletableFuture<>();
		final Metadata metadata = new Metadata();
		final RecordingServerCall<Empty, GrpcReadyResponse> call = new RecordingServerCall<>(
			EvitaServiceGrpc.getIsReadyMethod()
		);
		final Logger interceptorLogger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandlerInterceptor.class);
		final Logger executorLogger = (Logger) LoggerFactory.getLogger(ObservableThreadExecutor.class);
		final Level previousLevel = interceptorLogger.getLevel();
		final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
			/**
			 * Records logs from the tested worker while other test classes run concurrently.
			 *
			 * @param event the event logged on the current thread
			 */
			@Override
			protected void append(@Nonnull ILoggingEvent event) {
				if (Thread.currentThread() == workerStarted.getNow(null)) {
					super.append(event);
				}
			}
		};
		appender.start();
		interceptorLogger.setLevel(Level.DEBUG);
		interceptorLogger.addAppender(appender);
		executorLogger.addAppender(appender);
		try (final ObservableThreadExecutor executor = new ObservableThreadExecutor(
			"grpc-interruption", new ThreadPoolOptions(1, 1, Thread.NORM_PRIORITY, 4), false
		)) {
			final Runnable worker = () -> awaitInterrupt(workerStarted, wrapped);
			final GrpcTracingContext tracing = new GrpcTracingContext();
			final ServerCall.Listener<Empty> listener = ServerCalls.<Empty, GrpcReadyResponse>asyncUnaryCall(
				(request, observer) -> {
					if (sessionService) {
						EvitaSessionService.executeWithClientContext(
							session -> worker.run(), executor, observer, tracing
						);
					} else {
						EvitaService.executeWithClientContext(worker, executor, observer, tracing);
					}
				}
			).startCall(call, metadata);
			Context.current().withValue(ServerSessionInterceptor.METADATA, metadata).run(
				() -> ctx.run(() -> {
					listener.onMessage(Empty.getDefaultInstance());
					listener.onHalfClose();
				})
			);
			final Thread thread = workerStarted.get(30, SECONDS);
			switch (interruption) {
				case DISCONNECT -> ctx.cancel(ClosedStreamException.get());
				case TIMEOUT -> ctx.timeoutNow();
				case LIVE -> thread.interrupt();
			}
			if (interruption != Interruption.LIVE) {
				ctx.whenRequestCancelling().get(30, SECONDS);
			}
			// A second task can finish only after the interrupted worker has logged or closed its call.
			executor.submit(() -> {}).get(30, SECONDS);
		} finally {
			interceptorLogger.detachAppender(appender);
			interceptorLogger.setLevel(previousLevel);
			executorLogger.detachAppender(appender);
			appender.stop();
		}
		assertAll(
			() -> assertFalse(call.message.isDone(), "The interrupted worker sent a response"),
			() -> {
				final Status status = call.status.getNow(null);
				assertNotNull(status, "The gRPC worker did not close the call");
				assertEquals(interruption.expectedCode, status.getCode(), "gRPC worker status");
			},
			() -> assertEquals(
				List.of(interruption.expectedLevel), appender.list.stream().map(ILoggingEvent::getLevel).toList(),
				"gRPC worker log levels"
			)
		);
	}

	/**
	 * A worker failure wrapped in a `CompletionException` is classified against the same request context as an
	 * unwrapped one, so an interrupt of a timed-out request does not become an internal error.
	 *
	 * @throws Exception if the request timeout is not published within the wait limit
	 */
	@Test
	@DisplayName("Classifies an interrupt wrapped in a completion failure by the request cancellation")
	void shouldClassifyCancellationWhenCompletionFailureWrapsInterrupt() throws Exception {
		final ServiceRequestContext ctx =
			ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/grpc")).build();
		ctx.timeoutNow();
		ctx.whenRequestCancelling().get(30, SECONDS);
		final RecordingServerCall<Empty, GrpcReadyResponse> call = new RecordingServerCall<>(
			EvitaServiceGrpc.getIsReadyMethod()
		);
		final ServerCall.Listener<Empty> listener = ServerCalls.<Empty, GrpcReadyResponse>asyncUnaryCall(
			(request, observer) -> GlobalExceptionHandlerInterceptor.sendErrorToClient(
				ctx, new CompletionException(new InterruptedException("Worker interrupted")), observer
			)
		).startCall(call, new Metadata());

		listener.onMessage(Empty.getDefaultInstance());
		listener.onHalfClose();

		final Status status = call.status.getNow(null);
		assertNotNull(status, "The call was not closed");
		assertEquals(Code.CANCELLED, status.getCode(), "Wrapped interrupt status");
	}

	/**
	 * Interrupts a session worker that has started streaming progress for a pending backup.
	 *
	 * @throws Exception if the response or cancellation does not complete
	 */
	@Test
	@DisplayName("Reports cancellation when the backup progress poll is interrupted")
	void shouldReportCancellationWhenBackupProgressPollIsInterrupted() throws Exception {
		final TestPaths paths = createTestPaths("grpc-backup-interruption");
		final ServiceRequestContext ctx =
			ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/grpc")).build();
		final Metadata metadata = new Metadata();
		final EvitaInternalSessionContract session = mock(EvitaInternalSessionContract.class);
		final ClientCallableTask<String, FileForFetch> backup = new ClientCallableTask<>(
			"backup", "Paused backup", "settings", () -> fail("The test backup should stay pending")
		);
		doReturn(backup).when(session).fullBackupCatalog();
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build(), true, null, null, false)) {
			final EvitaSessionService service = new EvitaSessionService(evita, new HeaderOptions(), 30_000);
			final RecordingServerCall<Empty, GrpcFullBackupCatalogResponse> call = new RecordingServerCall<>(
				EvitaSessionServiceGrpc.getFullBackupCatalogWithProgressMethod()
			);
			final ServerCall.Listener<Empty> listener =
				ServerCalls.<Empty, GrpcFullBackupCatalogResponse>asyncServerStreamingCall(
					service::fullBackupCatalogWithProgress
				).startCall(call, metadata);
			Context.current().withValues(
				ServerSessionInterceptor.METADATA, metadata, ServerSessionInterceptor.SESSION, session
			).run(() -> ctx.run(() -> {
				listener.onMessage(Empty.getDefaultInstance());
				listener.onHalfClose();
			}));
			call.message.get(30, SECONDS);
			ctx.cancel(ClosedStreamException.get());
			assertEquals(Code.CANCELLED, call.status.get(30, SECONDS).getCode(), "Backup progress status");
		} finally {
			backup.cancel();
			cleanupTestPaths(paths);
		}
	}

	@Nested
	@DisplayName("Mutation history cancellation")
	class MutationHistoryCancellation {

		/**
		 * Cancels a call while its worker is pulling from a real history stream.
		 *
		 * @throws Exception if the worker does not reach either gate or close the stream
		 */
		@Test
		@DisplayName("should let the history worker close its stream when the client cancels")
		void shouldLetHistoryWorkerCloseItsStreamWhenClientCancels() throws Exception {
			final TestPaths paths = createTestPaths("grpc-history-cancellation");
			final CompletableFuture<Thread> reading = new CompletableFuture<>();
			final CompletableFuture<Thread> closed = new CompletableFuture<>();
			final CountDownLatch release = new CountDownLatch(1);
			final ServiceRequestContext ctx =
				ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/grpc")).build();
			final Metadata metadata = new Metadata();
			try (final Evita evita = new Evita(
				newTestEvitaConfigurationBuilder(paths).build(), true, null, null, false
			)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.makeCatalogAlive(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.defineEntitySchema("Product").updateVia(session);
				});
				try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
					final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
						ChangeCatalogCaptureRequest.builder().build()
					).peek(capture -> pauseHistoryRead(reading, release))
						.onClose(() -> closed.complete(Thread.currentThread()));
					final EvitaInternalSessionContract observedSession = (EvitaInternalSessionContract)
						Proxy.newProxyInstance(
							EvitaInternalSessionContract.class.getClassLoader(),
							new Class<?>[]{EvitaInternalSessionContract.class},
							(proxy, method, args) -> method.getName().equals("getMutationsHistoryForward") ?
								history : method.invoke(session, args)
						);
					final EvitaSessionService service = new EvitaSessionService(evita, new HeaderOptions(), 30_000);
					final RecordingServerCall<GetMutationsHistoryRequest, GetMutationsHistoryResponse> call =
						new RecordingServerCall<>(EvitaSessionServiceGrpc.getGetMutationsHistoryForwardMethod());
					final ServerCall.Listener<GetMutationsHistoryRequest> listener =
						ServerCalls.<GetMutationsHistoryRequest, GetMutationsHistoryResponse>asyncServerStreamingCall(
							service::getMutationsHistoryForward
						).startCall(call, metadata);
					Context.current().withValues(
						ServerSessionInterceptor.METADATA, metadata, ServerSessionInterceptor.SESSION, observedSession
					).run(() -> ctx.run(() -> {
						listener.onMessage(GetMutationsHistoryRequest.getDefaultInstance());
						listener.onHalfClose();
					}));
					final Thread worker;
					try {
						worker = reading.get(30, SECONDS);
						listener.onCancel();
						assertFalse(closed.isDone(), "The worker still owns the history stream");
					} finally {
						release.countDown();
					}
					assertSame(worker, closed.get(30, SECONDS));
					assertFalse(call.message.isDone());
				}
			} finally {
				release.countDown();
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Exercises the transport cancellation flag before its callback runs.
		 *
		 * @param cancelBeforeOpen whether the call is cancelled before opening the stream or during stream creation
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("should stop before opening or pulling history when the transport is already cancelled")
		@SuppressWarnings("unchecked")
		void shouldStopBeforeReadingHistoryWhenTransportIsCancelled(boolean cancelBeforeOpen) {
			final TestPaths paths = createTestPaths("grpc-history-cancelled-before-read");
			final ServiceRequestContext ctx =
				ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/grpc")).build();
			final EvitaInternalSessionContract session = mock(EvitaInternalSessionContract.class);
			final ServerCallStreamObserver<GetMutationsHistoryResponse> observer = mock(ServerCallStreamObserver.class);
			final AtomicBoolean cancelled = new AtomicBoolean(cancelBeforeOpen);
			final AtomicBoolean pulled = new AtomicBoolean();
			final AtomicBoolean closed = new AtomicBoolean();
			when(observer.isCancelled()).thenAnswer(invocation -> cancelled.get());
			when(session.getMutationsHistoryForward(any())).thenAnswer(invocation -> {
				cancelled.set(true);
				return Stream.<ChangeCatalogCapture>generate(() -> {
					pulled.set(true);
					return null;
				}).limit(1).onClose(() -> closed.set(true));
			});

			try (final Evita evita = new Evita(
				newTestEvitaConfigurationBuilder(paths).build(), true, null, null, true
			)) {
				final EvitaSessionService service = new EvitaSessionService(evita, new HeaderOptions(), 30_000);
				Context.current().withValues(
					ServerSessionInterceptor.METADATA, new Metadata(), ServerSessionInterceptor.SESSION, session
				).run(() -> ctx.run(
					() -> service.getMutationsHistoryForward(GetMutationsHistoryRequest.getDefaultInstance(), observer)
				));

				assertEquals(!cancelBeforeOpen, closed.get(), "Only an opened stream must be closed");
				assertFalse(pulled.get(), "The worker must not pull history after cancellation");
				verify(observer, never()).onNext(any());
				verify(observer, never()).onCompleted();
				verify(observer, never()).onError(any());
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Holds the iteration open until the test has fired the transport callback.
		 *
		 * @param reading records the worker that is reading the stream
		 * @param release releases the worker
		 */
		private void pauseHistoryRead(@Nonnull CompletableFuture<Thread> reading, @Nonnull CountDownLatch release) {
			reading.complete(Thread.currentThread());
			try {
				assertTrue(release.await(30, SECONDS));
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
	}

	/**
	 * Blocks until the running task is interrupted. The unchecked signature reproduces the woven checked throw.
	 *
	 * @param started the worker thread published before it waits
	 * @param wrapped whether to wrap the interrupt as a session failure
	 * @throws InterruptedException if the worker is interrupted and reports the checked exception directly
	 */
	@SneakyThrows(InterruptedException.class)
	private static void awaitInterrupt(@Nonnull CompletableFuture<Thread> started, boolean wrapped) {
		assertNull(ServiceRequestContext.currentOrNull(), "Armeria context on the worker");
		started.complete(Thread.currentThread());
		try {
			new CountDownLatch(1).await(30, SECONDS);
			fail("Expected the gRPC worker to be interrupted");
		} catch (InterruptedException exception) {
			if (wrapped) {
				throw new InterruptedSessionCallException("query", exception);
			}
			throw exception;
		}
	}

	/**
	 * How a running worker gets interrupted, and the status and log level its failure must produce. For a cancelled
	 * request the status is only the worker's proposal: Armeria closes a cancelled call itself with CANCELLED and
	 * usually wins, so the worker proposes the same status.
	 */
	private enum Interruption {
		/**
		 * The client disconnects and Armeria cancels the request.
		 */
		DISCONNECT(Code.CANCELLED, Level.DEBUG),
		/**
		 * Armeria's request timeout cancels the request.
		 */
		TIMEOUT(Code.CANCELLED, Level.WARN),
		/**
		 * The worker thread is interrupted while nobody cancelled the request.
		 */
		LIVE(Code.INTERNAL, Level.ERROR);

		private final Code expectedCode;
		private final Level expectedLevel;

		/**
		 * Creates the interruption kind.
		 *
		 * @param expectedCode status the worker must propose
		 * @param expectedLevel level the failure must be logged at
		 */
		Interruption(@Nonnull Code expectedCode, @Nonnull Level expectedLevel) {
			this.expectedCode = expectedCode;
			this.expectedLevel = expectedLevel;
		}
	}

	/**
	 * Captures messages and the status from gRPC's server-call observer.
	 *
	 * @param <R> the request message type
	 * @param <T> the response message type
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private static class RecordingServerCall<R, T> extends ServerCall<R, T> {
		private final MethodDescriptor<R, T> methodDescriptor;
		private final CompletableFuture<T> message = new CompletableFuture<>();
		private final CompletableFuture<Status> status = new CompletableFuture<>();

		/**
		 * Creates a recording call for the supplied generated descriptor.
		 *
		 * @param methodDescriptor the gRPC method descriptor
		 */
		private RecordingServerCall(@Nonnull MethodDescriptor<R, T> methodDescriptor) {
			this.methodDescriptor = methodDescriptor;
		}

		/**
		 * Accepts the handler's inbound message demand.
		 *
		 * @param numMessages number of messages requested
		 */
		@Override
		public void request(int numMessages) {
		}

		/**
		 * Accepts the response headers.
		 *
		 * @param headers response headers
		 */
		@Override
		public void sendHeaders(@Nonnull Metadata headers) {
		}

		/**
		 * Records the first response message.
		 *
		 * @param message response message
		 */
		@Override
		public void sendMessage(@Nonnull T message) {
			this.message.complete(message);
		}

		/**
		 * Records the server-side status chosen for the response observer.
		 *
		 * @param status final call status
		 * @param trailers final metadata
		 */
		@Override
		public void close(@Nonnull Status status, @Nonnull Metadata trailers) {
			this.status.complete(status);
		}

		/**
		 * Keeps the transport open so that the test can observe the worker's close status.
		 *
		 * @return false
		 */
		@Override
		public boolean isCancelled() {
			return false;
		}

		/**
		 * Provides the generated descriptor for gRPC dispatch.
		 *
		 * @return the call's descriptor
		 */
		@Nonnull
		@Override
		public MethodDescriptor<R, T> getMethodDescriptor() {
			return this.methodDescriptor;
		}
	}
}
