/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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

package io.evitadb.externalApi.utils;

import com.linecorp.armeria.common.logging.RequestLogAccess;
import com.linecorp.armeria.common.logging.RequestLogProperty;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.observability.trace.TracingContext;
import io.evitadb.externalApi.configuration.HeaderOptions;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Base tracing context interface for external APIs. Its implementations should bridge trace requests from APIs to the
 * evitaDB core to allow adding additional inner traces.
 *
 * @param <C> type of the context, should be either {@link com.linecorp.armeria.common.RequestHeaders} for JSON APIs (REST, GraphQL) or
 *            gRPC Metadata type.
 * @see TracingContext
 */
public interface ExternalApiTracingContext<C> {

	/**
	 * Returns the class of the context object this implementation handles.
	 * Used by the provider to select the correct implementation for a given protocol.
	 *
	 * @return the context class (e.g. `HttpRequest.class` for JSON APIs, `Metadata.class` for gRPC)
	 */
	@Nonnull
	Class<C> contextType();

	/**
	 * Format of the client ID used by the server.
	 */
	String SERVER_CLIENT_ID_FORMAT = "%s|%s";

	/**
	 * Default client ID used when the client does not send any.
	 */
	String DEFAULT_CLIENT_ID = "unknown";

	/**
	 * Name of the ContextKey used by tracing library.
	 */
	String CLIENT_ID_CONTEXT_KEY_NAME = "client_id";

	/**
	 * Regex identifying characters that are not allowed inside client ID.
	 */
	Pattern ID_FORBIDDEN_CHARACTERS = Pattern.compile("[^a-zA-Z0-9\\-_.]");

	/**
	 * Sanitizes client-sent ID.
	 */
	@Nullable
	private static String sanitizeId(@Nullable String idFromClient) {
		if (idFromClient == null) {
			return null;
		}
		return ID_FORBIDDEN_CHARACTERS.matcher(idFromClient)
			.replaceAll("-");
	}

	/**
	 * Returns the instant the request currently being served started, as epoch milliseconds rendered to a string
	 * ready for {@link TracingContext#MDC_REQUEST_START_PROPERTY}.
	 *
	 * Returns {@code null} when this thread is not serving a request, and the caller must then leave any request
	 * start already recorded alone. It deliberately does **not** fall back to the current time: a thread that cannot
	 * see the request context is, by definition, one the request was handed to later, so "now" would record the
	 * hand-off instant as the start of the request and under-report every duration derived from it.
	 *
	 * `ServiceRequestContext.currentOrNull()` resolves to the **root** service context, so an outbound client call
	 * made from inside a served request still reports that request's start - which is what a line logged while the
	 * server talks to something else should say. Only a client call with no served request behind it yields null.
	 *
	 * @return epoch milliseconds of the request start as a string, or null when no served request is current
	 */
	@Nullable
	static String currentRequestStart() {
		final ServiceRequestContext requestContext = ServiceRequestContext.currentOrNull();
		return requestContext == null ? null : requestStartOf(requestContext);
	}

	/**
	 * Returns the instant the given request started, as epoch milliseconds rendered to a string ready for
	 * {@link TracingContext#MDC_REQUEST_START_PROPERTY}.
	 *
	 * This is the form to reach for whenever the request context is **held** rather than current. A thread serving
	 * an HTTP request only has the context in a thread local for as long as Armeria's `serve(...)` call is on its
	 * stack: a handler that chains its work onto the request body - every JSON API endpoint that reads one does -
	 * resumes from the aggregation callback *after* that call returned, on a thread where
	 * {@link #currentRequestStart()} can only answer null. The context object itself is still reachable there, and
	 * it still knows when the request started.
	 *
	 * @param requestContext the context of the request being served
	 * @return epoch milliseconds of the request start as a string, or null when the context cannot report one
	 */
	@Nullable
	static String requestStartOf(@Nonnull ServiceRequestContext requestContext) {
		final RequestLogAccess logAccess = requestContext.log();
		// REQUEST_START_TIME is set inside the ServiceRequestContext constructor, so this holds for anything that can
		// observe the context at all - the guard is what keeps `partial()` from throwing if that ever changes
		return logAccess.isAvailable(RequestLogProperty.REQUEST_START_TIME) ?
			Long.toString(logAccess.partial().requestStartTimeMillis()) : null;
	}

	/**
	 * Creates a tracing context for the supplied header options without changing this context.
	 *
	 * Implementations registered with {@link java.util.ServiceLoader} are discovered once, while header names belong
	 * to an API configuration and one JVM may run several configurations side by side. A context derived per
	 * configuration keeps one configuration's header names from reaching another's requests, and stays unchanged for
	 * the request threads that read it. A stateless implementation that ignores headers may return itself.
	 *
	 * @param headerOptions header options to use for tracing
	 * @return the context for the supplied header options
	 * @throws IllegalArgumentException if a configured header name is invalid for this protocol
	 */
	@Nonnull
	ExternalApiTracingContext<C> withHeaders(@Nonnull HeaderOptions headerOptions);

	/**
	 * Executes the given lambda within the tracing block. It requires the client ID to be provided by the client and his
	 * network address as well for the proper client identification formatting. Passed context is used as a decider for
	 * the target implementation to use, whether the request originates from a JSON based API or a gRPC one.
	 */
	void executeWithinBlock(@Nonnull String protocolName, @Nonnull C context, @Nonnull Runnable runnable);

	/**
	 * Executes the given lambda within the tracing block. It requires the client ID to be provided by the client and his
	 * network address as well for the proper client identification formatting. Passed context is used as a decider for
	 * the target implementation to use, whether the request originates from a JSON based API or a gRPC one.
	 */
	@Nullable
	<T> T executeWithinBlock(@Nonnull String protocolName, @Nonnull C context, @Nonnull Supplier<T> lambda);

	/**
	 * Async variant of {@link #executeWithinBlock(String, Object, Supplier)}. Opens the tracing
	 * scope and client context, calls the async supplier (which returns a `CompletableFuture`),
	 * closes the scope immediately on the calling thread, then ends the span when the future
	 * completes. This allows fully non-blocking execution while maintaining correct tracing
	 * lifecycle — the scope is opened and closed on the same thread, while the span duration
	 * covers the entire async operation.
	 *
	 * @param protocolName the protocol name for tracing (e.g. "GraphQL")
	 * @param context      the request context (e.g. HttpRequest or gRPC Metadata)
	 * @param asyncLambda  supplier that starts async work and returns a CompletableFuture
	 * @param <T>          the result type of the async operation
	 * @return a future that completes when the async work finishes, with tracing properly ended
	 */
	@Nonnull
	default <T> CompletableFuture<T> executeWithinBlockAsync(
		@Nonnull String protocolName,
		@Nonnull C context,
		@Nonnull Supplier<CompletableFuture<T>> asyncLambda
	) {
		// Default implementation: delegate to synchronous executeWithinBlock.
		// The scope/span will be shorter than the async operation but still correct for
		// implementations without tracing (noop) or where async-aware behavior is not critical.
		return Objects.requireNonNull(
			executeWithinBlock(protocolName, context, asyncLambda),
			"executeWithinBlock must return a non-null CompletableFuture for async execution"
		);
	}

	/**
	 * Converts client-sent ID to internal client ID.
	 *
	 * @param clientIdFromClient client-sent client ID
	 * @return more detailed client ID for internal use
	 */
	@Nonnull
	default String convertClientId(@Nonnull String protocolName, @Nullable String clientIdFromClient) {
		return String.format(
			SERVER_CLIENT_ID_FORMAT,
			protocolName,
			Optional.ofNullable(clientIdFromClient).map(ExternalApiTracingContext::sanitizeId).orElse(DEFAULT_CLIENT_ID)
		);
	}
}
