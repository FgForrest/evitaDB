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

package io.evitadb.externalApi.observability.trace;

import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.RequestHeaders;
import io.evitadb.api.observability.trace.TracingBlockReference;
import io.evitadb.api.observability.trace.TracingContext;
import io.evitadb.api.observability.trace.TracingContextProvider;
import io.evitadb.api.query.head.Label;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.utils.ExternalApiTracingContext;
import io.netty.util.AsciiString;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static java.util.Optional.ofNullable;

/**
 * Implementation of {@link ExternalApiTracingContext} for JSON APIs (REST, GraphQL).
 *
 * @author Tomáš Pozler, FG Forrest a.s. (c) 2024
 */
public class JsonApiTracingContext implements ExternalApiTracingContext<HttpRequest> {

	/**
	 * Getter for extracting information from Armeria's {@link RequestHeaders}.
	 */
	@Nonnull
	private static final TextMapGetter<RequestHeaders> CONTEXT_GETTER =
		new TextMapGetter<>() {
			@Override
			public Iterable<String> keys(RequestHeaders headers) {
				return headers.names()
					.stream()
					.map(AsciiString::toString)
					.collect(Collectors.toList());
			}

			@Override
			public String get(@Nullable RequestHeaders headers, @Nonnull String s) {
				return ofNullable(headers)
					.map(it -> it.get(s))
					.orElse(null);
			}
		};

	/**
	 * Names of the headers the client context is read from.
	 *
	 * A context created without header options - the {@link java.util.ServiceLoader} prototype included - holds the
	 * empty builder result and recognises no forwarded-address, forwarded-URI, label or client-id header at all; the
	 * documented defaults (`X-Forwarded-Uri`, `X-EvitaDB-Label`, `X-EvitaDB-ClientID`, …) live in the
	 * {@link HeaderOptions#HeaderOptions()} constructor and reach a context only through
	 * {@link #withHeaders(HeaderOptions)}.
	 *
	 * Never replaced: a different configuration gets a new context, so request threads read the names without any
	 * synchronization.
	 */
	private final HeaderOptions headerOptions;
	/**
	 * Tracing context for handling the actual tracing logic.
	 */
	private final TracingContext tracingContext;

	/**
	 * Creates the prototype for {@link java.util.ServiceLoader} using the registered tracing context.
	 */
	public JsonApiTracingContext() {
		this(TracingContextProvider.getContext());
	}

	/**
	 * Creates a context with empty header lists - not the defaults, see {@link #headerOptions} - and the supplied
	 * tracing context.
	 *
	 * @param tracingContext the underlying tracing context
	 */
	JsonApiTracingContext(@Nonnull TracingContext tracingContext) {
		this(tracingContext, HeaderOptions.builder().build());
	}

	/**
	 * Creates a context with the supplied tracing context and header options.
	 *
	 * @param tracingContext the underlying tracing context
	 * @param headerOptions  the header names to read
	 */
	private JsonApiTracingContext(@Nonnull TracingContext tracingContext, @Nonnull HeaderOptions headerOptions) {
		this.tracingContext = tracingContext;
		this.headerOptions = headerOptions;
	}

	@Nonnull
	@Override
	public Class<HttpRequest> contextType() {
		return HttpRequest.class;
	}

	/**
	 * Creates a JSON API tracing context using the same underlying tracing context.
	 *
	 * @param headerOptions the header names to read
	 * @return a new configured JSON API tracing context
	 */
	@Nonnull
	@Override
	public JsonApiTracingContext withHeaders(@Nonnull HeaderOptions headerOptions) {
		return new JsonApiTracingContext(this.tracingContext, headerOptions);
	}

	@Override
	public void executeWithinBlock(@Nonnull String protocolName, @Nonnull HttpRequest context, @Nonnull Runnable runnable) {
		withClientContext(context, () -> {
			if (OpenTelemetryTracerSetup.isTracingEnabled()) {
				try (Scope ignored = extractContextFromHeaders(protocolName, context).makeCurrent()) {
					this.tracingContext.executeWithinBlock(
						protocolName,
						runnable
					);
				}
			} else {
				runnable.run();
			}
			return null;
		});
	}

	@Nullable
	@Override
	public <T> T executeWithinBlock(
		@Nonnull String protocolName,
		@Nonnull HttpRequest context,
		@Nonnull Supplier<T> lambda
	) {
		return withClientContext(context, () -> {
			if (!OpenTelemetryTracerSetup.isTracingEnabled()) {
				return lambda.get();
			}
			try (Scope ignored = extractContextFromHeaders(protocolName, context).makeCurrent()) {
				return this.tracingContext.executeWithinBlock(
					protocolName,
					lambda
				);
			}
		});
	}

	/**
	 * Async variant of {@link #executeWithinBlock(String, HttpRequest, Supplier)}. Opens the tracing scope
	 * and client context, calls the async supplier (which returns a `CompletableFuture`), detaches the scope
	 * immediately on the calling thread, then ends the span when the future completes.
	 *
	 * @param protocolName the protocol name for tracing (e.g. "GraphQL")
	 * @param context      the HTTP request containing tracing headers
	 * @param asyncLambda  supplier that starts async work and returns a future
	 * @param <T>          the result type of the async operation
	 * @return a future that completes with tracing properly ended
	 */
	@Nonnull
	@Override
	public <T> CompletableFuture<T> executeWithinBlockAsync(
		@Nonnull String protocolName,
		@Nonnull HttpRequest context,
		@Nonnull Supplier<CompletableFuture<T>> asyncLambda
	) {
		return withClientContext(context, () -> {
			if (!OpenTelemetryTracerSetup.isTracingEnabled()) {
				// no tracing -- withClientContext sets and restores the MDC synchronously
				return asyncLambda.get();
			}

			// All scope/thread-local operations happen synchronously on the calling thread.
			// Only span.end() is deferred to when the async future completes.
			try (Scope ignored = extractContextFromHeaders(protocolName, context).makeCurrent()) {
				// Create span and open scope (this thread)
				final TracingBlockReference block = this.tracingContext.createAndActivateBlock(protocolName);
				final CompletableFuture<T> future;
				try {
					// Call async supplier -- starts async work, returns future
					future = Objects.requireNonNull(
						asyncLambda.get(),
						"asyncLambda must return a non-null CompletableFuture"
					);
				} catch (Throwable t) {
					// sync error during setup -- full cleanup
					block.setError(t);
					block.close();
					throw t;
				}

				// Detach span scope immediately (same thread as creation)
				block.detachScope();

				// Chain span end for async completion (any thread -- thread-safe)
				return future.handle((result, error) -> {
					if (error != null) {
						block.setError(error);
					}
					block.end();
					if (error != null) {
						if (error instanceof RuntimeException re) {
							throw re;
						}
						throw new CompletionException(error);
					}
					return result;
				});
			}
		});
	}

	/**
	 * Runs {@code lambda} with the client metadata of the HTTP request published to the MDC, so that log lines and
	 * traffic recordings made underneath it can report who called, what they addressed and how far into the request
	 * they happened.
	 *
	 * **Every entry point above routes through here.** Which one a caller lands on depends only on whether its lambda
	 * returns a value and whether it completes synchronously - distinctions that say nothing about whether client
	 * metadata is wanted. Instrumenting a subset would leave whichever path happens to use another overload silently
	 * without a caller identity while looking correct, which is the shape of defect this class and
	 * {@link GrpcTracingContext} both exist to avoid.
	 *
	 * @param context the HTTP request carrying the client headers
	 * @param lambda  the work to run with the client context published
	 * @param <T>     the result type
	 * @return whatever {@code lambda} returns
	 */
	private <T> T withClientContext(@Nonnull HttpRequest context, @Nonnull Supplier<T> lambda) {
		final ClientMetadata metadata = extractClientMetadata(context.headers());
		return TracingContext.executeWithClientContext(
			ExternalApiTracingContext.currentRequestStart(),
			metadata.clientIpAddress(),
			metadata.clientUri(),
			metadata.labels(),
			lambda
		);
	}

	/**
	 * Extracts client metadata (IP address, URI, and labels) from the given request headers using
	 * the configured header options.
	 *
	 * @param headers the request headers to extract metadata from
	 * @return the extracted client metadata
	 */
	@Nonnull
	private ClientMetadata extractClientMetadata(@Nonnull RequestHeaders headers) {
		final String clientIpAddress = this.headerOptions.forwardedFor()
			.stream()
			.map(headers::get)
			.filter(Objects::nonNull)
			.findFirst()
			.orElse(null);
		final String clientUri = this.headerOptions.forwardedUri()
			.stream()
			.map(headers::get)
			.filter(Objects::nonNull)
			.findFirst()
			.orElse(null);
		final Label[] labels = this.headerOptions.label()
			.stream()
			.flatMap(name -> headers.getAll(name).stream())
			.map(ClientMetadata::parseLabel)
			.filter(Objects::nonNull)
			.toArray(Label[]::new);
		return new ClientMetadata(clientIpAddress, clientUri, labels);
	}

	/**
	 * Method for extracting information from the context received via OpenTelemetry's Context Propagation
	 * mechanism. Besides the extracted traceId, the clientId is also extracted and injected into the
	 * received context.
	 */
	@Nonnull
	private Context extractContextFromHeaders(@Nonnull String protocolName, @Nonnull HttpRequest exchange) {
		final RequestHeaders headers = exchange.headers();
		final Context context = OpenTelemetryTracerSetup.getOpenTelemetry()
			.getPropagators()
			.getTextMapPropagator()
			.extract(Context.current(), headers, CONTEXT_GETTER);
		final String clientId = convertClientId(
			protocolName,
			this.headerOptions.clientId()
				.stream()
				.map(headers::get)
				.filter(Objects::nonNull)
				.findFirst()
				.orElse(null)
		);
		return context.with(OpenTelemetryTracerSetup.CONTEXT_KEY, clientId);
	}
}
