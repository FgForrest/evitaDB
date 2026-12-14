/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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

import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.observability.trace.TracingContext;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.ObservableExecutorServiceWithCancellationSupport;
import io.evitadb.externalApi.utils.ExternalApiTracingContext;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Context data present during entire execution of certain endpoint.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2024
 */
@Slf4j
public abstract class EndpointExecutionContext implements AutoCloseable {
	@Nonnull private final HttpRequest httpRequest;
	@Nonnull private final Evita evita;
	@Nonnull private final ServiceRequestContext serviceRequestContext;

	@Nonnull private final List<Exception> exceptions = new LinkedList<>();
	@Nonnull private final List<Consumer<EndpointExecutionContext>> closeCallbacks = new LinkedList<>();
	/**
	 * Actions undoing work the request started in the background, run when the response is not delivered.
	 * Guarded by {@link #undeliveredResponseLock}.
	 */
	@Nonnull private final List<Runnable> undeliveredResponseCallbacks = new ArrayList<>(2);
	/**
	 * Guards {@link #undeliveredResponseCallbacks} and {@link #responseUndelivered}.
	 */
	@Nonnull private final ReentrantLock undeliveredResponseLock = new ReentrantLock();
	/**
	 * Set once the response is known not to have been delivered.
	 */
	private boolean responseUndelivered;

	protected EndpointExecutionContext(
		@Nonnull HttpRequest httpRequest,
		@Nonnull Evita evita,
		@Nonnull ServiceRequestContext serviceRequestContext
	) {
		this.httpRequest = httpRequest;
		this.evita = evita;
		this.serviceRequestContext = serviceRequestContext;
	}

	/**
	 * Returns the {@link ServiceRequestContext} associated with the current endpoint execution.
	 *
	 * @return the {@link ServiceRequestContext} instance that encapsulates information about the current service request.
	 */
	@Nonnull
	public ServiceRequestContext serviceRequestContext() {
		return this.serviceRequestContext;
	}

	/**
	 * Underlying HTTP request
	 */
	@Nonnull
	public HttpRequest httpRequest() {
		return this.httpRequest;
	}

	/**
	 * Provides request body content type for the execution. Can be called only once.
	 */
	public abstract void provideRequestBodyContentType(@Nonnull String contentType);

	/**
	 * Parsed content type of request body, if any request body is present.
	 */
	@Nullable
	public abstract String requestBodyContentType();

	/**
	 * Provides preferred response body content type for the execution. Can be called only once.
	 */
	public abstract void providePreferredResponseContentType(@Nonnull String contentType);

	/**
	 * Preferred content type of response body, if any response body is will be send.
	 */
	@Nullable
	public abstract String preferredResponseContentType();

	/**
	 * Adds exception from execution. Can be used e.g. by callbacks to log it.
	 */
	public void addException(@Nonnull Exception e) {
		this.exceptions.add(e);
	}

	/**
	 * Returns all exceptions thrown during exception
	 */
	public List<Exception> exceptions() {
		return Collections.unmodifiableList(this.exceptions);
	}

	/**
	 * Adds callback that will be called when context gets closed.
	 */
	public void addCloseCallback(@Nonnull Consumer<EndpointExecutionContext> callback) {
		this.closeCallbacks.add(callback);
	}

	/**
	 * Registers an action that undoes work this request started in the background - typically cancelling a task
	 * whose id the response carries - and that runs only when the response does not reach the client: the request
	 * timed out or was cancelled before the response was written, or the transfer of the response failed.
	 *
	 * Without it a client that saw an error would retry and start the same operation a second time, while the first
	 * one runs on unobserved. Either the client receives the handle, or the work it identifies does not go on.
	 *
	 * An action registered after the response was already found undelivered runs immediately.
	 *
	 * @param callback the action to run when the response is not delivered
	 */
	public void addUndeliveredResponseCallback(@Nonnull Runnable callback) {
		final boolean runNow;
		this.undeliveredResponseLock.lock();
		try {
			runNow = this.responseUndelivered;
			if (!runNow) {
				this.undeliveredResponseCallbacks.add(callback);
			}
		} finally {
			this.undeliveredResponseLock.unlock();
		}
		if (runNow) {
			runQuietly(callback);
		}
	}

	/**
	 * Signals that the response did not reach the client and runs every action registered by
	 * {@link #addUndeliveredResponseCallback(Runnable)}. Runs them at most once.
	 */
	public void notifyResponseUndelivered() {
		final List<Runnable> callbacks;
		this.undeliveredResponseLock.lock();
		try {
			if (this.responseUndelivered) {
				return;
			}
			this.responseUndelivered = true;
			callbacks = new ArrayList<>(this.undeliveredResponseCallbacks);
			this.undeliveredResponseCallbacks.clear();
		} finally {
			this.undeliveredResponseLock.unlock();
		}
		for (Runnable callback : callbacks) {
			runQuietly(callback);
		}
	}

	/**
	 * Runs the callback, logging rather than propagating its failure - one failing callback must not prevent the
	 * others from running.
	 *
	 * @param callback callback to run
	 */
	private static void runQuietly(@Nonnull Runnable callback) {
		try {
			callback.run();
		} catch (RuntimeException ex) {
			log.error("Failed to undo the work of a request whose response was not delivered.", ex);
		}
	}

	/**
	 * Called by endpoint when error occurred. Can be used for logging.
	 * The error should not be thrown.
	 */
	public void notifyError(@Nonnull Exception e) {
		// do nothing
	}

	@Override
	public void close() {
		this.closeCallbacks.forEach(it -> it.accept(this));
	}

	/**
	 * Asynchronously executes supplier lambda in the request thread pool.
	 * @param supplier supplier to be executed
	 * @return future with result of the supplier
	 * @param <T> type of the result
	 */
	@Nonnull
	public <T> CompletableFuture<T> executeAsyncInRequestThreadPool(@Nonnull Supplier<T> supplier) {
		return executeWithCancellationSupport(supplier, this.evita.getRequestExecutor());
	}

	/**
	 * Asynchronously executes supplier lambda in the transactional thread pool.
	 * @param supplier supplier to be executed
	 * @return future with result of the supplier
	 * @param <T> type of the result
	 */
	@Nonnull
	public <T> CompletableFuture<T> executeAsyncInTransactionThreadPool(@Nonnull Supplier<T> supplier) {
		return executeWithCancellationSupport(supplier, this.evita.getTransactionExecutor());
	}

	/**
	 * Asynchronously executes supplier lambda in the transactional thread pool **without** binding it to the
	 * cancellation of the request. Use it for short work bounded by the size of the request that must not be
	 * interrupted half way - a cancelled request then merely loses the response, while the work completes or fails
	 * as a whole.
	 *
	 * @param supplier supplier to be executed
	 * @return future with result of the supplier
	 * @param <T> type of the result
	 */
	@Nonnull
	public <T> CompletableFuture<T> executeAsyncInTransactionThreadPoolDetached(@Nonnull Supplier<T> supplier) {
		return withRequestStart(() -> CompletableFuture.supplyAsync(supplier, this.evita.getTransactionExecutor()));
	}

	/**
	 * Async variant of {@link #executeAsyncInRequestThreadPool(Supplier)} for suppliers that
	 * return a {@link CompletableFuture}. The supplier's synchronous setup runs in the request
	 * thread pool, but once it returns a future, the thread is released immediately. The
	 * returned future completes when the inner async operation finishes.
	 *
	 * @param asyncSupplier supplier that performs synchronous setup and returns an async future
	 * @return future that completes when the inner async future completes
	 * @param <T> type of the result
	 */
	@Nonnull
	public <T> CompletableFuture<T> executeAsyncSupplierInRequestThreadPool(
		@Nonnull Supplier<CompletableFuture<T>> asyncSupplier
	) {
		return withRequestStart(
			() -> CancellationSupport.submitAsyncWithCancellation(
				this.serviceRequestContext, this.evita.getRequestExecutor(), asyncSupplier
			)
		);
	}

	/**
	 * Executes supplier lambda in the given executor with cancellation support wired to Armeria's
	 * request lifecycle.
	 */
	@Nonnull
	private <T> CompletableFuture<T> executeWithCancellationSupport(
		@Nonnull Supplier<T> supplier,
		@Nonnull ObservableExecutorServiceWithCancellationSupport executor
	) {
		return withRequestStart(
			() -> CancellationSupport.submitWithCancellation(this.serviceRequestContext, executor, supplier)
		);
	}

	/**
	 * Hands the work off to an executor with the start of the request being served recorded in the MDC.
	 *
	 * **The scope has to wrap the submission, not the work.** An executor task captures the tracing context when it
	 * is *constructed*, on the submitting thread, and restores that capture around its whole body - so a request
	 * start established here reaches the worker and everything the worker hands on in turn, while one established
	 * inside the task would arrive too late to be captured.
	 *
	 * The value is read from the request context this execution **holds**, never from the thread local. The two
	 * agree only while Armeria's `serve(...)` is still on the stack, and the handlers that submit here have usually
	 * left it: an endpoint that reads a request body resumes from the body-aggregation callback, which carries
	 * neither the Armeria context nor the MDC scope the entry point opened. Reading the held context is what makes
	 * the hand-off independent of when the body happened to arrive.
	 *
	 * @param submission submits the work and returns the future representing it
	 * @param <T>        the future's result type
	 * @return whatever {@code submission} returns
	 */
	@Nonnull
	private <T> T withRequestStart(@Nonnull Supplier<T> submission) {
		return TracingContext.executeWithRequestStart(
			ExternalApiTracingContext.requestStartOf(this.serviceRequestContext),
			submission
		);
	}
}
