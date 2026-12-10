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

package io.evitadb.externalApi.graphql.api.resolver.dataFetcher;

import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.schema.DataFetcher;
import graphql.schema.DataFetchingEnvironment;
import io.evitadb.api.observability.trace.TracingContext;
import io.evitadb.api.observability.trace.TracingContextReference;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.CancellableRunnable;
import io.evitadb.core.executor.ObservableExecutorServiceWithCancellationSupport;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.graphql.configuration.GraphQLOptions;
import io.evitadb.externalApi.graphql.exception.GraphQLInternalError;
import io.evitadb.externalApi.http.CancellationSupport;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Hands the work of a delegate data fetcher to an evitaDB executor instead of running it on the thread that executes
 * the GraphQL request: a {@link ReadDataFetcher} goes to the request executor, a {@link WriteDataFetcher} to the
 * transaction executor, and this fetcher returns a {@link CompletableFuture} of the delegate's result. Sibling query
 * fields wrapped this way can therefore be fetched concurrently, while the GraphQL engine still executes mutation
 * fields one after another. The current tracing context is carried over into the task, and the task is cancelled
 * when the request is cancelled. When the `parallelize` option of {@link GraphQLOptions} is disabled, the delegate
 * runs synchronously on the calling thread instead. Any other delegate type is rejected at construction.
 *
 * Wrap only fetchers of root fields. The fields nested in a mutation's response are completed by the query strategy,
 * so wrapped nested fetchers would run in parallel, but they read through the mutation's read-write session, which
 * rejects a second thread calling it concurrently.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 */
@Slf4j
public class AsyncDataFetcher implements DataFetcher<Object> {

	private final boolean enabled;

	/**
	 * Underlying data fetcher with actual fetching logic.
	 */
	@Nonnull private final DataFetcher<?> delegate;
	@Nonnull private final ObservableExecutorServiceWithCancellationSupport executorService;

	/**
	 * Tracing context provider. We need to pass the current tracing context to the async data fetcher.
	 */
	@Nonnull private final TracingContext tracingContext;
	@Nonnull private final String tracingBlockDescription;

	public AsyncDataFetcher(
		@Nonnull DataFetcher<?> delegate,
		@Nonnull GraphQLOptions config,
		@Nonnull TracingContext tracingContext,
		@Nonnull Evita evita
	) {
		this.enabled = config.isParallelize();

		this.delegate = delegate;
		this.executorService = resolveExecutor(evita);

		this.tracingContext = tracingContext;
		this.tracingBlockDescription = resolveTracingBlockDescription();
	}

	@Override
	public Object get(DataFetchingEnvironment environment) throws Exception {
		if (!this.enabled) {
			// no executor, no async call
			log.debug(
				"No executor for processing data fetcher `" + getClass().getName() + "`, processing synchronously.");
			return this.delegate.get(environment);
		}

		// We need to manually pass the context, because the completable future will be detached from this call.
		final TracingContextReference<?> parentContextReference = this.tracingContext.getCurrentContext();
		final ServiceRequestContext ctx = environment.getGraphQlContext().get(GraphQLContextKey.SERVICE_REQUEST_CONTEXT);

		final CompletableFuture<Object> result = new CompletableFuture<>();
		final CancellableRunnable task = this.executorService.createTask(
			this.tracingBlockDescription,
			() -> {
				try {
					result.complete(
						this.tracingContext.executeWithinBlockWithParentContext(
							parentContextReference,
							this.tracingBlockDescription,
							() -> {
								try {
									return this.delegate.get(environment);
								} catch (Exception e) {
									if (e instanceof RuntimeException re) {
										throw re;
									} else if (CancellationSupport.getCancellationCauseForInterrupt(ctx, e) != null) {
										// the request's cancellation interrupted this fetch; `result` already holds
										// Armeria's cancellation cause, because the task's future is cancelled
										// before its worker is interrupted, so passing the interrupt on only makes
										// the tracing span record the interrupt rather than an internal error
										throw new CompletionException(e);
									} else {
										throw new GraphQLInternalError(
											"Unexpected exception occurred during data fetching.", e
										);
									}
								}
							}
						)
					);
				} catch (Throwable t) {
					result.completeExceptionally(t);
				}
			}
		);
		CancellationSupport.wireCancellation(ctx, task, result);
		this.executorService.execute(task);
		return result;
	}

	@Nonnull
	private String resolveTracingBlockDescription() {
		if (ReadDataFetcher.class.isAssignableFrom(this.delegate.getClass())) {
			return "GraphQL query fetch";
		} else if (WriteDataFetcher.class.isAssignableFrom(this.delegate.getClass())) {
			return "GraphQL mutation write";
		} else {
			throw new GraphQLInternalError(
				"Unsupported GraphQL root fetcher type on `" + this.delegate.getClass() + "`.");
		}
	}

	@Nonnull
	private ObservableExecutorServiceWithCancellationSupport resolveExecutor(@Nonnull Evita evita) {
		if (ReadDataFetcher.class.isAssignableFrom(this.delegate.getClass())) {
			return evita.getRequestExecutor();
		} else if (WriteDataFetcher.class.isAssignableFrom(this.delegate.getClass())) {
			return evita.getTransactionExecutor();
		} else {
			throw new GraphQLInternalError(
				"Unsupported GraphQL async fetcher type on `" + this.delegate.getClass() + "`.");
		}
	}
}
