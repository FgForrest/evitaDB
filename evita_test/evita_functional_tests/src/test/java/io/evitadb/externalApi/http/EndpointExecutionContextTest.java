/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.externalApi.http;

import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.observability.trace.TracingContext;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.CancellableRunnable;
import io.evitadb.core.executor.ObservableExecutorServiceWithCancellationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.slf4j.MDC;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.MANAGEMENT;

/**
 * Tests for the abstract {@link EndpointExecutionContext} base class. Uses
 * a minimal concrete implementation ({@link TestEndpointExecutionContext}) to
 * test accessor methods, exception tracking, close callbacks, async execution
 * delegation, and the no-op {@code notifyError} method.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("EndpointExecutionContext - base class behavior")
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
class EndpointExecutionContextTest {

	private HttpRequest httpRequest;
	private Evita evita;
	private ServiceRequestContext serviceRequestContext;
	private ObservableExecutorServiceWithCancellationSupport requestExecutor;
	private ObservableExecutorServiceWithCancellationSupport transactionExecutor;
	private CompletableFuture<Throwable> cancelFuture;
	private TestEndpointExecutionContext context;
	/**
	 * A genuine served-request context, standing in for the request log of the mocked one. The request start is read
	 * off that log, so a mock returning a bare null log would make every assertion below vacuous.
	 */
	private ServiceRequestContext servedRequestContext;
	/**
	 * What the MDC held at the moment the executor task was **constructed** - the moment
	 * {@link io.evitadb.core.executor.ObservableThreadExecutor} captures the tracing context to restore on its worker.
	 */
	private final AtomicReference<String> requestStartAtTaskCreation = new AtomicReference<>();

	@BeforeEach
	void setUp() {
		this.httpRequest = mock(HttpRequest.class);
		this.evita = mock(Evita.class);
		this.serviceRequestContext = mock(ServiceRequestContext.class);
		this.requestExecutor = mock(ObservableExecutorServiceWithCancellationSupport.class);
		this.transactionExecutor = mock(ObservableExecutorServiceWithCancellationSupport.class);
		this.cancelFuture = new CompletableFuture<>();

		when(this.evita.getRequestExecutor()).thenReturn(this.requestExecutor);
		when(this.evita.getTransactionExecutor()).thenReturn(this.transactionExecutor);
		when(this.serviceRequestContext.whenRequestCancelling()).thenReturn(this.cancelFuture);

		this.servedRequestContext = ServiceRequestContext.builder(
			HttpRequest.of(HttpMethod.POST, "/test")
		).build();
		when(this.serviceRequestContext.log()).thenReturn(this.servedRequestContext.log());

		this.requestStartAtTaskCreation.set(null);
		// an ambient value left by a sibling class on this surefire worker would satisfy the assertions below
		// without the code under test doing anything
		MDC.remove(TracingContext.MDC_REQUEST_START_PROPERTY);

		this.context = new TestEndpointExecutionContext(
			this.httpRequest, this.evita, this.serviceRequestContext
		);
	}

	@Nested
	@DisplayName("accessors")
	class Accessors {

		@Test
		@DisplayName("returns HTTP request")
		void shouldReturnHttpRequest() {
			assertSame(EndpointExecutionContextTest.this.httpRequest, EndpointExecutionContextTest.this.context.httpRequest());
		}

		@Test
		@DisplayName("returns service request context")
		void shouldReturnServiceRequestContext() {
			assertSame(
				EndpointExecutionContextTest.this.serviceRequestContext,
				EndpointExecutionContextTest.this.context.serviceRequestContext()
			);
		}
	}

	@Nested
	@DisplayName("undelivered response callbacks")
	class UndeliveredResponseCallbacks {

		@Test
		@DisplayName("runs the registered callbacks once when the response is not delivered")
		void shouldRunCallbacksOnceWhenResponseIsNotDelivered() {
			final AtomicInteger runs = new AtomicInteger();
			context.addUndeliveredResponseCallback(runs::incrementAndGet);
			context.addUndeliveredResponseCallback(runs::incrementAndGet);

			context.notifyResponseUndelivered();
			context.notifyResponseUndelivered();

			assertEquals(2, runs.get());
		}

		@Test
		@DisplayName("never runs the callbacks of a delivered response")
		void shouldNotRunCallbacksOfDeliveredResponse() {
			final AtomicInteger runs = new AtomicInteger();
			context.addUndeliveredResponseCallback(runs::incrementAndGet);

			context.close();

			assertEquals(0, runs.get());
		}

		@Test
		@DisplayName("runs a callback registered after the response was found undelivered right away")
		void shouldRunLateCallbackImmediately() {
			final AtomicInteger runs = new AtomicInteger();
			context.notifyResponseUndelivered();

			context.addUndeliveredResponseCallback(runs::incrementAndGet);

			assertEquals(1, runs.get());
		}

		@Test
		@DisplayName("keeps running the other callbacks when one fails")
		void shouldRunOtherCallbacksWhenOneFails() {
			final AtomicInteger runs = new AtomicInteger();
			context.addUndeliveredResponseCallback(() -> {
				throw new IllegalStateException("failing callback");
			});
			context.addUndeliveredResponseCallback(runs::incrementAndGet);

			context.notifyResponseUndelivered();

			assertEquals(1, runs.get());
		}
	}

	@Nested
	@DisplayName("exception tracking")
	class ExceptionTracking {

		@Test
		@DisplayName("returns empty list initially")
		void shouldReturnEmptyListInitially() {
			assertTrue(
				EndpointExecutionContextTest.this.context.exceptions().isEmpty(),
				"Exceptions list should be empty initially"
			);
		}

		@Test
		@DisplayName("tracks multiple exceptions in order")
		void shouldTrackMultipleExceptionsInOrder() {
			final Exception e1 = new RuntimeException("first");
			final Exception e2 = new IllegalStateException("second");
			final Exception e3 = new IllegalArgumentException("third");

			EndpointExecutionContextTest.this.context.addException(e1);
			EndpointExecutionContextTest.this.context.addException(e2);
			EndpointExecutionContextTest.this.context.addException(e3);

			final List<Exception> exceptions = EndpointExecutionContextTest.this.context.exceptions();
			assertEquals(3, exceptions.size());
			assertSame(e1, exceptions.get(0));
			assertSame(e2, exceptions.get(1));
			assertSame(e3, exceptions.get(2));
		}

		@Test
		@DisplayName("returns unmodifiable list")
		void shouldReturnUnmodifiableList() {
			EndpointExecutionContextTest.this.context.addException(new RuntimeException("test"));

			assertThrows(
				UnsupportedOperationException.class,
				() -> EndpointExecutionContextTest.this.context.exceptions().add(new RuntimeException("bad"))
			);
		}
	}

	@Nested
	@DisplayName("close callbacks")
	class CloseCallbacks {

		@Test
		@DisplayName("invokes callback on close")
		void shouldInvokeCallbackOnClose() {
			final AtomicBoolean called = new AtomicBoolean(false);
			EndpointExecutionContextTest.this.context.addCloseCallback(ctx -> called.set(true));

			EndpointExecutionContextTest.this.context.close();

			assertTrue(
				called.get(),
				"Close callback should be invoked"
			);
		}

		@Test
		@DisplayName("invokes multiple callbacks in order")
		void shouldInvokeMultipleCallbacksInOrder() {
			final List<String> order = new ArrayList<>(2);
			EndpointExecutionContextTest.this.context.addCloseCallback(ctx -> order.add("first"));
			EndpointExecutionContextTest.this.context.addCloseCallback(ctx -> order.add("second"));

			EndpointExecutionContextTest.this.context.close();

			assertEquals(
				List.of("first", "second"),
				order
			);
		}

		@Test
		@DisplayName("passes context to callback")
		void shouldPassContextToCallback() {
			final AtomicReference<EndpointExecutionContext> ref =
				new AtomicReference<>();
			EndpointExecutionContextTest.this.context.addCloseCallback(ref::set);

			EndpointExecutionContextTest.this.context.close();

			assertSame(
				EndpointExecutionContextTest.this.context, ref.get(),
				"Callback should receive the context instance"
			);
		}
	}

	@Nested
	@DisplayName("async execution")
	class AsyncExecution {

		@Test
		@DisplayName("delegates to request executor")
		void shouldDelegateToRequestExecutor() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.requestExecutor);

			final CompletableFuture<String> result =
				EndpointExecutionContextTest.this.context.executeAsyncInRequestThreadPool(
					() -> "request-result"
				);

			assertEquals(
				"request-result",
				result.get(5, TimeUnit.SECONDS)
			);
			verify(EndpointExecutionContextTest.this.requestExecutor).createTask(any(Runnable.class));
		}

		@Test
		@DisplayName("delegates to transaction executor")
		void shouldDelegateToTransactionExecutor() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.transactionExecutor);

			final CompletableFuture<String> result =
				EndpointExecutionContextTest.this.context.executeAsyncInTransactionThreadPool(
					() -> "tx-result"
				);

			assertEquals(
				"tx-result",
				result.get(5, TimeUnit.SECONDS)
			);
			verify(EndpointExecutionContextTest.this.transactionExecutor).createTask(any(Runnable.class));
		}

		@Test
		@DisplayName("delegates async supplier to request executor")
		void shouldDelegateAsyncSupplierToRequestExecutor()
			throws Exception {

			configureMockExecutor(EndpointExecutionContextTest.this.requestExecutor);

			final CompletableFuture<String> inner =
				new CompletableFuture<>();

			final CompletableFuture<String> result =
				EndpointExecutionContextTest.this.context.executeAsyncSupplierInRequestThreadPool(
					() -> inner
				);

			inner.complete("async-value");

			assertEquals(
				"async-value",
				result.get(5, TimeUnit.SECONDS)
			);
		}

		@Test
		@DisplayName("propagates exception from supplier")
		void shouldPropagateExceptionFromSupplier() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.requestExecutor);

			final CompletableFuture<String> result =
				EndpointExecutionContextTest.this.context.executeAsyncInRequestThreadPool(() -> {
					throw new RuntimeException("supplier fail");
				});

			assertTrue(
				result.isCompletedExceptionally(),
				"Result should be exceptionally completed"
			);
		}
	}

	@Nested
	@DisplayName("request start hand-off")
	class RequestStartHandOff {

		/**
		 * The condition every test here runs under, and the one that makes them worth having: the submitting thread
		 * has no Armeria context and no request start in its MDC.
		 *
		 * That is the real shape of the hand-off, not a contrived one. A handler that reads a request body chains its
		 * work onto the body-aggregation future, so it resumes from Armeria's aggregation callback - after
		 * `serve(...)` returned and the entry point's MDC scope unwound. Reading the request start from the thread
		 * local there yields null, which is why the context has to read the one it **holds**.
		 */
		private void assertSubmittingThreadIsDetached() {
			assertNull(
				ServiceRequestContext.currentOrNull(),
				"The test must submit without an Armeria context current, or it proves nothing"
			);
			assertNull(
				MDC.get(TracingContext.MDC_REQUEST_START_PROPERTY),
				"The test must submit with no request start already in the MDC, or it proves nothing"
			);
		}

		@Nonnull
		private String expectedRequestStart() {
			return Long.toString(
				EndpointExecutionContextTest.this.servedRequestContext.log().partial().requestStartTimeMillis());
		}

		@Test
		@DisplayName("carries the held request start into a request-pool submission")
		void shouldCarryRequestStartIntoRequestPoolSubmission() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.requestExecutor);
			assertSubmittingThreadIsDetached();

			EndpointExecutionContextTest.this.context.executeAsyncInRequestThreadPool(() -> "x").get(5, TimeUnit.SECONDS);

			assertEquals(
				expectedRequestStart(), EndpointExecutionContextTest.this.requestStartAtTaskCreation.get(),
				"The task was constructed without the request start, so its captured context cannot carry one"
			);
		}

		@Test
		@DisplayName("carries the held request start into a transaction-pool submission")
		void shouldCarryRequestStartIntoTransactionPoolSubmission() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.transactionExecutor);
			assertSubmittingThreadIsDetached();

			EndpointExecutionContextTest.this.context.executeAsyncInTransactionThreadPool(() -> "x").get(5, TimeUnit.SECONDS);

			assertEquals(
				expectedRequestStart(), EndpointExecutionContextTest.this.requestStartAtTaskCreation.get(),
				"The task was constructed without the request start, so its captured context cannot carry one"
			);
		}

		@Test
		@DisplayName("carries the held request start into an async-supplier submission")
		void shouldCarryRequestStartIntoAsyncSupplierSubmission() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.requestExecutor);
			assertSubmittingThreadIsDetached();

			final CompletableFuture<String> inner = new CompletableFuture<>();
			final CompletableFuture<String> result =
				EndpointExecutionContextTest.this.context.executeAsyncSupplierInRequestThreadPool(() -> inner);
			inner.complete("async-value");
			result.get(5, TimeUnit.SECONDS);

			// this is the path GraphQL takes, and the one measured to lose the request start before the fix
			assertEquals(
				expectedRequestStart(), EndpointExecutionContextTest.this.requestStartAtTaskCreation.get(),
				"The task was constructed without the request start, so its captured context cannot carry one"
			);
		}

		@Test
		@DisplayName("leaves the submitting thread's MDC as it found it")
		void shouldNotLeakRequestStartOntoTheSubmittingThread() throws Exception {
			configureMockExecutor(EndpointExecutionContextTest.this.requestExecutor);
			assertSubmittingThreadIsDetached();

			EndpointExecutionContextTest.this.context.executeAsyncInRequestThreadPool(() -> "x").get(5, TimeUnit.SECONDS);

			assertNotNull(
				EndpointExecutionContextTest.this.requestStartAtTaskCreation.get(),
				"Guard against the assertion below passing because nothing was ever set"
			);
			assertNull(
				MDC.get(TracingContext.MDC_REQUEST_START_PROPERTY),
				"The submission scope must unwind - an event loop serves many requests in turn"
			);
		}
	}

	@Nested
	@DisplayName("notifyError")
	class NotifyError {

		@Test
		@DisplayName("is no-op in base class")
		void shouldBeNoOpInBaseClass() {
			final Exception error = new RuntimeException("test");

			// should not throw and should not affect exceptions list
			EndpointExecutionContextTest.this.context.notifyError(error);

			assertTrue(
				EndpointExecutionContextTest.this.context.exceptions().isEmpty(),
				"notifyError should not add to exceptions list"
			);
		}
	}

	/**
	 * Configures a mock executor to capture and immediately run created tasks.
	 */
	private void configureMockExecutor(
		@Nonnull ObservableExecutorServiceWithCancellationSupport executor
	) {
		final AtomicReference<CancellableRunnable> capturedTask =
			new AtomicReference<>();

		when(executor.createTask(any(Runnable.class)))
			.thenAnswer((Answer<CancellableRunnable>) inv -> {
				final Runnable lambda = inv.getArgument(0);
				this.requestStartAtTaskCreation.set(MDC.get(TracingContext.MDC_REQUEST_START_PROPERTY));
				final TestCancellableRunnable task =
					new TestCancellableRunnable(lambda);
				capturedTask.set(task);
				return task;
			});

		doAnswer(inv -> {
			final CancellableRunnable task = capturedTask.get();
			task.run();
			return null;
		}).when(executor).execute(any());
	}

	/**
	 * Minimal concrete implementation of {@link EndpointExecutionContext}
	 * for testing the base class behavior.
	 */
	private static class TestEndpointExecutionContext
		extends EndpointExecutionContext {

		private String requestBodyContentType;
		private String preferredResponseContentType;

		TestEndpointExecutionContext(
			@Nonnull HttpRequest httpRequest,
			@Nonnull Evita evita,
			@Nonnull ServiceRequestContext serviceRequestContext
		) {
			super(httpRequest, evita, serviceRequestContext);
		}

		@Override
		public void provideRequestBodyContentType(
			@Nonnull String contentType
		) {
			this.requestBodyContentType = contentType;
		}

		@Nullable
		@Override
		public String requestBodyContentType() {
			return this.requestBodyContentType;
		}

		@Override
		public void providePreferredResponseContentType(
			@Nonnull String contentType
		) {
			this.preferredResponseContentType = contentType;
		}

		@Nullable
		@Override
		public String preferredResponseContentType() {
			return this.preferredResponseContentType;
		}
	}

	/**
	 * Test implementation of {@link CancellableRunnable} that wraps a
	 * delegate runnable and tracks completion state.
	 */
	private static class TestCancellableRunnable
		implements CancellableRunnable {

		private final Runnable delegate;
		private final CompletableFuture<Void> completion =
			new CompletableFuture<>();
		private volatile boolean finished = false;

		TestCancellableRunnable(@Nonnull Runnable delegate) {
			this.delegate = delegate;
		}

		@Override
		public void run() {
			try {
				this.delegate.run();
				this.finished = true;
				this.completion.complete(null);
			} catch (Throwable t) {
				this.finished = true;
				this.completion.completeExceptionally(t);
			}
		}

		@Override
		public void cancel() {
			this.finished = true;
			this.completion.complete(null);
		}

		@Override
		public boolean isFinished() {
			return this.finished;
		}

		@Nonnull
		@Override
		public CompletionStage<Void> completionStage() {
			return this.completion;
		}
	}
}
