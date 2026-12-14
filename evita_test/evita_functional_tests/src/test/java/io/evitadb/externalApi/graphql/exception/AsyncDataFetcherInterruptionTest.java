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

import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.GraphQLContext;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import graphql.schema.DataFetchingEnvironmentImpl;
import io.evitadb.api.observability.trace.TracingContextReference;
import io.evitadb.core.Evita;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.graphql.api.resolver.dataFetcher.AsyncDataFetcher;
import io.evitadb.externalApi.graphql.api.resolver.dataFetcher.ReadDataFetcher;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.externalApi.observability.trace.ObservabilityTracingContext;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ExceptionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.QUERY;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the exception leaving the parallel fetcher after an actual engine interruption checkpoint.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Parallel GraphQL data fetcher interruption")
@Tag(GRAPHQL)
@Tag(QUERY)
class AsyncDataFetcherInterruptionTest implements EvitaTestSupport {

	/**
	 * Observes the worker failure even if the request future completes first with Armeria's cancellation cause.
	 *
	 * @throws Exception if the fetcher fails to start or the worker failure cannot be observed
	 */
	@Test
	@DisplayName("Propagates a cancelled engine computation without constructing a GraphQL internal error")
	void shouldPropagateCancelledEngineInterruptWithoutInternalError() throws Exception {
		final Throwable failure = observeWorkerFailure(new InterruptedQuery());

		assertTrue(ExceptionUtils.causeChainContains(failure, InterruptedException.class));
		assertFalse(
			ExceptionUtils.causeChainContains(failure, GraphQLInternalError.class),
			"Cancelled engine computation entered GraphQLInternalError"
		);
	}

	/**
	 * An interrupt of a request that was never cancelled has some other origin and stays an internal error.
	 *
	 * @throws Exception if the fetcher fails to start or the worker failure cannot be observed
	 */
	@Test
	@DisplayName("Wraps an interrupt of a live request in a GraphQL internal error")
	void shouldReportInternalErrorWhenInterruptedRequestIsLive() throws Exception {
		final Throwable failure = observeWorkerFailure(
			new FailingQuery(false, new InterruptedException("Thread interrupted"))
		);

		assertInstanceOf(GraphQLInternalError.class, failure);
	}

	/**
	 * A checked failure without an interrupt may be a genuine error that merely coincided with the cancellation.
	 *
	 * @throws Exception if the fetcher fails to start or the worker failure cannot be observed
	 */
	@Test
	@DisplayName("Wraps an unrelated checked failure of a cancelled request in a GraphQL internal error")
	void shouldReportInternalErrorWhenCancelledRequestFailsWithoutInterrupt() throws Exception {
		final Throwable failure = observeWorkerFailure(new FailingQuery(true, new IOException("Read failure")));

		assertInstanceOf(GraphQLInternalError.class, failure);
	}

	/**
	 * Runs the delegate through a parallel fetcher on a fresh engine and captures the failure leaving the delegate's
	 * tracing scope on the worker.
	 *
	 * @param delegate the read fetcher the parallel fetcher hands to the request executor
	 * @return the failure that left the tracing scope
	 * @throws Exception if the fetcher fails to start or no failure is observed within the wait limit
	 */
	@Nonnull
	private Throwable observeWorkerFailure(@Nonnull DataFetcher<?> delegate) throws Exception {
		final TestPaths paths = createTestPaths("AsyncDataFetcherInterruptionTest");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			final ServiceRequestContext ctx =
				ServiceRequestContext.builder(HttpRequest.of(HttpMethod.POST, "/graphql")).build();
			final DataFetchingEnvironment environment = DataFetchingEnvironmentImpl.newDataFetchingEnvironment()
				.graphQLContext(GraphQLContext.of(builder ->
					builder.put(GraphQLContextKey.SERVICE_REQUEST_CONTEXT, ctx)
				))
				.build();
			final CompletableFuture<Throwable> workerFailure = new CompletableFuture<>();
			final AsyncDataFetcher fetcher = new AsyncDataFetcher(
				delegate, new GraphQLOptions(), new ObservabilityTracingContext() {
					/**
					 * Captures the failure passing through the tracing scope on the worker.
					 *
					 * @param contextReference parent trace
					 * @param taskName task name
					 * @param lambda the fetcher invocation
					 * @param <T> result type
					 * @return the fetched data
					 * @throws RuntimeException if the fetcher fails
					 */
					@Nullable
					@Override
					public <T> T executeWithinBlockWithParentContext(
						@Nonnull TracingContextReference<?> contextReference,
						@Nonnull String taskName,
						@Nonnull Supplier<T> lambda
					) {
						try {
							return lambda.get();
						} catch (RuntimeException exception) {
							workerFailure.complete(exception);
							throw exception;
						}
					}
				}, evita
			);

			fetcher.get(environment);
			return workerFailure.get(30, SECONDS);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Enters a woven engine method on an interrupted worker after cancellation.
	 *
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private static class InterruptedQuery implements DataFetcher<Object>, ReadDataFetcher {

		/**
		 * Cancels the request and enters the engine checkpoint with the interrupt flag set.
		 *
		 * @param environment request context for the running GraphQL field
		 * @return the result of the formula if the checkpoint does not interrupt
		 */
		@Nonnull
		@Override
		public Object get(@Nonnull DataFetchingEnvironment environment) {
			final ServiceRequestContext ctx =
				environment.getGraphQlContext().get(GraphQLContextKey.SERVICE_REQUEST_CONTEXT);
			ctx.cancel(ClosedStreamException.get());
			ctx.whenRequestCancelling().join();
			Thread.currentThread().interrupt();
			try {
				return EmptyFormula.INSTANCE.compute();
			} finally {
				Thread.interrupted();
			}
		}
	}

	/**
	 * Fails with a fixed checked exception, optionally after the request has been cancelled.
	 *
	 * @param cancelRequest whether to cancel the request, as a client disconnect does, before failing
	 * @param failure the exception the fetcher throws
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private record FailingQuery(
		boolean cancelRequest,
		@Nonnull Exception failure
	) implements DataFetcher<Object>, ReadDataFetcher {

		/**
		 * Cancels the request if asked to and throws the configured failure.
		 *
		 * @param environment request context for the running GraphQL field
		 * @return never returns normally
		 * @throws Exception always, the configured failure
		 */
		@Nonnull
		@Override
		public Object get(@Nonnull DataFetchingEnvironment environment) throws Exception {
			if (this.cancelRequest) {
				final ServiceRequestContext ctx =
					environment.getGraphQlContext().get(GraphQLContextKey.SERVICE_REQUEST_CONTEXT);
				ctx.cancel(ClosedStreamException.get());
				ctx.whenRequestCancelling().join();
			}
			throw this.failure;
		}
	}
}
