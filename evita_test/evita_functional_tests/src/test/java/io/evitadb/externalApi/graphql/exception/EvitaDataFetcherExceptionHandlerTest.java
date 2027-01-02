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

package io.evitadb.externalApi.graphql.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.RequestTimeoutException;
import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.ExceptionWhileDataFetching;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import io.evitadb.api.EvitaContract;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.exception.InterruptedSessionCallException;
import io.evitadb.api.exception.TransactionTimedOutException;
import io.evitadb.api.observability.trace.DefaultTracingBlockReference;
import io.evitadb.api.requestResponse.schema.mutation.engine.CreateCatalogSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.exception.NotMonitored;
import io.evitadb.externalApi.event.ResponseStatus;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.graphql.io.GraphQLInstanceType;
import io.evitadb.externalApi.graphql.metric.event.request.ExecutedEvent;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.QUERY;
import static io.evitadb.test.TestTags.TRANSACTION;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises the GraphQL field error and request metric produced when a fetcher fails.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("GraphQL data fetcher errors")
@Tag(GRAPHQL)
@Tag(QUERY)
class EvitaDataFetcherExceptionHandlerTest implements EvitaTestSupport {

	/**
	 * Preserves the resolver's original error and request status when there is no operation span.
	 */
	@Test
	@DisplayName("Preserves a resolver argument error with no operation span")
	void shouldPreserveResolverErrorWhenOperationHasNoTrace() {
		final GraphQLInvalidArgumentException failure =
			new GraphQLInvalidArgumentException("The product identifier must be supplied.");
		final GraphQL graphQL = GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(
			new SchemaParser().parse("type Query { product: String }"),
			RuntimeWiring.newRuntimeWiring()
				.type("Query", type -> type.dataFetcher("product", environment -> {
					throw failure;
				}))
				.build()
		)).defaultDataFetcherExceptionHandler(new EvitaDataFetcherExceptionHandler()).build();

		final ExecutedEvent event = new ExecutedEvent(GraphQLInstanceType.DATA);
		final ExecutionInput input = ExecutionInput.newExecutionInput("{ product }")
			.graphQLContext(builder -> builder
				.put(GraphQLContextKey.SERVICE_REQUEST_CONTEXT, liveContext())
				.put(GraphQLContextKey.METRIC_EXECUTED_EVENT, event))
			.build();

		final ExecutionResult result = graphQL.execute(input);
		assertEquals(1, result.getErrors().size());
		final GraphQLError error = result.getErrors().getFirst();
		if (error instanceof ExceptionWhileDataFetching fallbackError) {
			fail("GraphQL used its fallback error handler", fallbackError.getException());
		}
		assertAll(
			() -> assertEquals(failure.getPublicMessage(), error.getMessage()),
			() -> assertEquals(List.of("product"), error.getPath()),
			() -> assertEquals(failure.getErrorCode(), error.getExtensions().get("errorCode")),
			() -> assertEquals(ResponseStatus.ERROR.name(), event.getResponseStatus())
		);
	}

	/**
	 * Competing mutations enter the real engine state lock and deliver its interruption to the GraphQL handler.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	@Nested
	@DisplayName("Engine state lock")
	@Tag(TRANSACTION)
	class EngineStateLock {

		/**
		 * Cancelling a waiting mutation preserves the lock's interrupt and the GraphQL cancellation result.
		 *
		 * @param timeout whether Armeria times out the request or the client disconnects
		 * @throws Exception if the context or a worker does not finish within the wait limit
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("Classifies a cancelled request waiting for the engine state lock")
		void shouldClassifyCancellationWhenMutationWaitIsInterrupted(boolean timeout) throws Exception {
			final TestPaths paths = createTestPaths("engine-mutation-interruption");
			final LockHoldingMutation holder = new LockHoldingMutation();
			try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths)
				.server(ServerOptions.builder().transactionTimeoutInMilliseconds(60_000).build())
				.build())) {
				final CompletableFuture<Void> holderResult = CompletableFuture.runAsync(() -> assertSame(
					holder.released,
					assertThrows(IllegalStateException.class, () -> evita.applyMutation(holder, null))
				));
				final CompletableFuture<TransactionTimedOutException> failure = new CompletableFuture<>();
				final AtomicBoolean interruptRestored = new AtomicBoolean();
				final Thread waiter = newWaiter(evita, failure, interruptRestored);
				try {
					holder.lockHeld.get(30, SECONDS);
					waiter.start();
					await().atMost(30, SECONDS).until(() -> waiter.getState() == Thread.State.TIMED_WAITING);
					final ServiceRequestContext ctx = timeout ? timedOutContext() : disconnectedContext();
					waiter.interrupt();
					final TransactionTimedOutException exception = failure.get(30, SECONDS);
					assertAll(
						() -> assertInstanceOf(
							InterruptedException.class, exception.getCause(), "Engine mutation interrupt cause"
						),
						() -> assertTrue(interruptRestored.get(), "Engine mutation interrupt flag"),
						() -> assertFetchFailure(
							ctx, exception, timeout ? "REQUEST_TIMEOUT" : "CLIENT_CANCELLED",
							timeout ? ResponseStatus.TIMEOUT : ResponseStatus.CANCELLED
						)
					);
				} finally {
					waiter.interrupt();
					holder.releaseLock.complete(null);
					assertTrue(waiter.join(Duration.ofSeconds(30)), "Engine mutation waiter did not finish");
					holderResult.get(30, SECONDS);
				}
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Creates an unstarted thread that applies a competing mutation and reports how it failed.
		 *
		 * @param evita engine whose state lock the mutation waits for
		 * @param failure completed with the mutation's timeout failure, or exceptionally with any other outcome
		 * @param interruptRestored set to whether the thread's interrupt flag is set after the failure
		 * @return the unstarted waiter thread
		 */
		@Nonnull
		private static Thread newWaiter(
			@Nonnull Evita evita,
			@Nonnull CompletableFuture<TransactionTimedOutException> failure,
			@Nonnull AtomicBoolean interruptRestored
		) {
			return Thread.ofPlatform().daemon().unstarted(() -> {
				try {
					final TransactionTimedOutException exception = assertThrows(
						TransactionTimedOutException.class,
						() -> evita.applyMutation(new CreateCatalogSchemaMutation("waiter"), null)
					);
					interruptRestored.set(Thread.currentThread().isInterrupted());
					failure.complete(exception);
				} catch (Throwable unexpected) {
					failure.completeExceptionally(unexpected);
				}
			});
		}

		/**
		 * A catalog creation that holds the engine state lock in its applicability check until the test releases
		 * it, and then fails, so that no catalog is created.
		 *
		 * @author Jan Novotný, FG Forrest a.s. (c) 2026
		 */
		private static class LockHoldingMutation extends CreateCatalogSchemaMutation {
			/**
			 * Completed once the mutation holds the engine state lock.
			 */
			private final CompletableFuture<Void> lockHeld = new CompletableFuture<>();
			/**
			 * Completed by the test to let the mutation release the engine state lock.
			 */
			private final CompletableFuture<Void> releaseLock = new CompletableFuture<>();
			/**
			 * The failure the mutation ends with once released.
			 */
			private final IllegalStateException released = new IllegalStateException("Release the test lock");

			/**
			 * Creates the mutation for a catalog that is never created.
			 */
			private LockHoldingMutation() {
				super("holder");
			}

			/**
			 * Holds the engine lock during the mutation's applicability check.
			 *
			 * @param engine engine performing the mutation
			 * @throws IllegalStateException when the test releases the lock
			 */
			@Override
			public void verifyApplicability(@Nonnull EvitaContract engine) {
				this.lockHeld.complete(null);
				this.releaseLock.join();
				throw this.released;
			}
		}
	}

	/**
	 * Builds a request context timed out by Armeria.
	 *
	 * @return the context, with the timeout cause already published
	 * @throws Exception if the timeout is not published within the wait limit
	 */
	@Nonnull
	private static ServiceRequestContext timedOutContext() throws Exception {
		final ServiceRequestContext ctx = liveContext();
		ctx.timeoutNow();
		ctx.whenRequestCancelling().get(30, SECONDS);
		return ctx;
	}

	/**
	 * Builds a request context cancelled the way a client disconnect cancels it.
	 *
	 * @return the context, with the disconnect cause already published
	 * @throws Exception if the cancellation is not published within the wait limit
	 */
	@Nonnull
	private static ServiceRequestContext disconnectedContext() throws Exception {
		final ServiceRequestContext ctx = liveContext();
		ctx.cancel(ClosedStreamException.get());
		ctx.whenRequestCancelling().get(30, SECONDS);
		return ctx;
	}

	/**
	 * Builds a request context that has not been cancelled.
	 *
	 * @return the context of a running GraphQL request
	 */
	@Nonnull
	private static ServiceRequestContext liveContext() {
		return ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/graphql")).build();
	}

	/**
	 * Failures reported as a server-enforced request timeout.
	 */
	@Nested
	@DisplayName("Request timeout")
	class Timeout {

		/**
		 * A checked interrupt from a fetcher becomes a request timeout when Armeria times out the request.
		 *
		 * @throws Exception if the context fails to publish the timeout
		 */
		@Test
		@DisplayName("Reports a request timeout after Armeria times out")
		void shouldReportTimeoutWhenRequestTimedOut() throws Exception {
			assertFetchFailure(
				timedOutContext(), new InterruptedException("Thread interrupted"),
				"REQUEST_TIMEOUT", ResponseStatus.TIMEOUT
			);
		}

		/**
		 * A session call interrupt of a timed-out request is a request timeout, not an internal error.
		 *
		 * @throws Exception if the context fails to publish the timeout
		 */
		@Test
		@DisplayName("Reports a request timeout for a session call interrupt after Armeria times out")
		void shouldReportTimeoutWhenSessionCallInterruptedAfterTimeout() throws Exception {
			assertFetchFailure(
				timedOutContext(),
				new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted")),
				"REQUEST_TIMEOUT",
				ResponseStatus.TIMEOUT
			);
		}

		/**
		 * Armeria's timeout exception reaching the fetcher is classified by its own type.
		 */
		@Test
		@DisplayName("Reports a request timeout for a timeout failure while the request is live")
		void shouldReportTimeoutWhenFailureIsRequestTimeout() {
			assertFetchFailure(liveContext(), RequestTimeoutException.get(), "REQUEST_TIMEOUT", ResponseStatus.TIMEOUT);
		}
	}

	/**
	 * Failures reported as a cancellation by the client.
	 */
	@Nested
	@DisplayName("Client cancellation")
	class ClientCancellation {

		/**
		 * A session call interrupt inside an asynchronous failure is a client
		 * cancellation after disconnect.
		 *
		 * @throws Exception if the context fails to publish the disconnect
		 */
		@Test
		@DisplayName("Reports client cancellation after a disconnect")
		void shouldReportCancellationWhenClientDisconnected() throws Exception {
			assertFetchFailure(
				disconnectedContext(),
				new CompletionException(
					new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted"))
				),
				"CLIENT_CANCELLED",
				ResponseStatus.CANCELLED
			);
		}

		/**
		 * Armeria's closed stream exception reaching the fetcher is classified by its own type.
		 */
		@Test
		@DisplayName("Reports client cancellation for a closed stream failure while the request is live")
		void shouldReportCancellationWhenFailureIsClosedStream() {
			assertFetchFailure(
				liveContext(), ClosedStreamException.get(), "CLIENT_CANCELLED", ResponseStatus.CANCELLED
			);
		}
	}

	/**
	 * Failures that stay internal errors although they look related to a cancellation.
	 */
	@Nested
	@DisplayName("Internal error")
	class UnexpectedFailure {

		/** An interrupt on a live request retains the normal internal-error handling. */
		@Test
		@DisplayName("Reports an internal error while the request is live")
		void shouldReportInternalErrorWhenRequestWasNotCancelled() {
			assertFetchFailure(
				liveContext(), new InterruptedException("Thread interrupted"),
				null, ResponseStatus.ERROR
			);
		}

		/**
		 * A live request logs and records a monitored GraphQL error caused by the session interrupt.
		 */
		@Test
		@DisplayName("Wraps and logs the session interrupt at ERROR while the request is live")
		void shouldWrapAndLogSessionInterruptWhenRequestIsLive() {
			assertFetchFailure(
				liveContext(),
				new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted")),
				null,
				ResponseStatus.ERROR
			);
		}

		/**
		 * A resolver failure keeps its internal-error classification if cancellation happens independently.
		 *
		 * @throws Exception if the context fails to publish the disconnect
		 */
		@Test
		@DisplayName("Keeps an unrelated internal error after a disconnect")
		void shouldKeepUnrelatedErrorWhenRequestWasCancelled() throws Exception {
			assertFetchFailure(
				disconnectedContext(), new IllegalStateException("Resolver failure"), null, ResponseStatus.ERROR
			);
		}
	}

	/**
	 * Executes a real GraphQL field and checks its error extension, metric and traffic recording.
	 *
	 * @param ctx Armeria request context exposed to the fetcher
	 * @param failure failure reported by the fetcher
	 * @param errorCode expected public error code, or null for a code generated from the internal error
	 * @param status expected metric status
	 */
	private static void assertFetchFailure(
		@Nonnull ServiceRequestContext ctx,
		@Nonnull Throwable failure,
		@Nullable String errorCode,
		@Nonnull ResponseStatus status
	) {
		final GraphQL graphQL = GraphQL.newGraphQL(new SchemaGenerator().makeExecutableSchema(
			new SchemaParser().parse("type Query { field: String }"),
			RuntimeWiring.newRuntimeWiring()
				.type("Query", type -> type.dataFetcher("field", environment -> {
					if (failure instanceof InterruptedException interrupted) {
						throw interrupted;
					}
					return CompletableFuture.failedFuture(failure);
				}))
				.build()
		)).defaultDataFetcherExceptionHandler(new EvitaDataFetcherExceptionHandler()).build();

		final ExecutedEvent event = new ExecutedEvent(GraphQLInstanceType.DATA);
		final ExecutionInput input = ExecutionInput.newExecutionInput("{ field }")
			.graphQLContext(builder -> builder
				.put(GraphQLContextKey.SERVICE_REQUEST_CONTEXT, ctx)
				.put(GraphQLContextKey.METRIC_EXECUTED_EVENT, event)
				.put(GraphQLContextKey.OPERATION_TRACING_BLOCK, DefaultTracingBlockReference.INSTANCE)
				.put(GraphQLContextKey.TRAFFIC_SOURCE_QUERY_RECORDING_ID, UUID.randomUUID()))
			.build();

		final Logger logger = (Logger) LoggerFactory.getLogger(EvitaDataFetcherExceptionHandler.class);
		final Level previousLevel = logger.getLevel();
		final Thread executionThread = Thread.currentThread();
		final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
			/**
			 * Captures logs from this execution: the fetcher throws or returns an already failed future.
			 *
			 * @param event the event emitted by the shared GraphQL handler logger
			 */
			@Override
			protected void append(@Nonnull ILoggingEvent event) {
				if (Thread.currentThread() == executionThread) {
					super.append(event);
				}
			}
		};
		final GraphQLError error;
		appender.start();
		logger.setLevel(Level.DEBUG);
		logger.addAppender(appender);
		try {
			error = graphQL.execute(input).getErrors().getFirst();
		} finally {
			logger.detachAppender(appender);
			logger.setLevel(previousLevel);
			appender.stop();
		}

		final Level expectedLevel = switch (status) {
			case TIMEOUT -> Level.WARN;
			case CANCELLED -> Level.DEBUG;
			case ERROR -> Level.ERROR;
			case OK -> throw new IllegalArgumentException("Expected a failed fetch");
		};
		final List<?> recordedErrors =
			input.getGraphQLContext().get(GraphQLContextKey.TRAFFIC_SOURCE_QUERY_RECORDING_EXCEPTIONS);
		assertAll(
			() -> {
				if (errorCode == null) {
					assertNotNull(recordedErrors);
					assertEquals(1, recordedErrors.size(), "Traffic recording exceptions");
					final GraphQLInternalError internalError =
						assertInstanceOf(GraphQLInternalError.class, recordedErrors.getFirst());
					assertEquals(internalError.getErrorCode(), error.getExtensions().get("errorCode"));
					assertEquals(internalError.getPublicMessage(), error.getMessage());
				} else {
					assertEquals(errorCode, error.getExtensions().get("errorCode"), "GraphQL error code");
					assertNull(recordedErrors, "Traffic recording contains an exception");
				}
			},
			() -> assertEquals(status.name(), event.getResponseStatus(), "GraphQL request metric status"),
			() -> {
				assertEquals(
					List.of(expectedLevel), appender.list.stream().map(ILoggingEvent::getLevel).toList(),
					"GraphQL handler log levels"
				);
				if (status == ResponseStatus.ERROR && failure instanceof InterruptedSessionCallException) {
					final ThrowableProxy logged =
						assertInstanceOf(ThrowableProxy.class, appender.list.getFirst().getThrowableProxy());
					final GraphQLInternalError wrapper =
						assertInstanceOf(GraphQLInternalError.class, logged.getThrowable());
					assertFalse(wrapper.getClass().isAnnotationPresent(NotMonitored.class));
					assertSame(failure, wrapper.getCause());
					assertSame(wrapper, recordedErrors.getFirst());
				}
			}
		);
	}
}
