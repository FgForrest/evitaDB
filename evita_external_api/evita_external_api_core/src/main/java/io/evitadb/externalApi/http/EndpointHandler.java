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

package io.evitadb.externalApi.http;

import com.esotericsoftware.kryo.util.Pool;
import com.linecorp.armeria.common.ContentDisposition;
import com.linecorp.armeria.common.HttpData;
import com.linecorp.armeria.common.HttpHeaderNames;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpResponseWriter;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.common.ResponseHeaders;
import com.linecorp.armeria.common.ResponseHeadersBuilder;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.exception.ExternalApiInternalError;
import io.evitadb.externalApi.exception.ExternalApiInvalidUsageException;
import io.evitadb.externalApi.exception.HttpExchangeException;
import io.evitadb.externalApi.utils.RequestTimeoutUtil;
import io.evitadb.utils.Assert;
import io.evitadb.utils.IOUtils;
import io.netty.channel.EventLoop;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;

import static java.util.Optional.ofNullable;

/**
 * Base implementation of {@link HttpService} for handling endpoints logic with content negotiation, request and response
 * bodies serialization and so on.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2023
 * @author Tomáš Pozler, FG Forrest a.s. (c) 2024
 */
@Slf4j
public abstract class EndpointHandler<C extends EndpointExecutionContext> implements HttpService {
	private static final int STREAM_CHUNK_SIZE = 8192;
	/**
	 * Size of a block of a streamed file response (bytes).
	 */
	private static final int FILE_STREAM_BLOCK_SIZE = 65_536;
	private static final String CONTENT_TYPE_CHARSET = "; charset=UTF-8";
	private static final Pool<byte[]> BYTE_ARRAY_POOL = new Pool<>(true, true) {
		@Override
		protected byte[] create() {
			//noinspection CheckForOutOfMemoryOnLargeArrayAllocation
			return new byte[STREAM_CHUNK_SIZE];
		}
	};

	@Nonnull
	@Override
	public HttpResponse serve(@Nonnull ServiceRequestContext ctx, @Nonnull HttpRequest req) {
		final C executionContext = createExecutionContext(req, ctx);
		validateRequest(req);

		resolveRequestBodyContentType(executionContext).ifPresent(executionContext::provideRequestBodyContentType);
		resolvePreferredResponseContentType(executionContext).ifPresent(executionContext::providePreferredResponseContentType);

		beforeRequestHandled(executionContext);

		// Return a streaming response immediately so that Armeria subscribes right away,
		// triggering CancellationScheduler.start() and enabling server-side request timeout.
		// Previously, HttpResponse.of(CompletableFuture) created a DeferredStreamMessage whose
		// onSubscribe() was delayed until the future completed, meaning the cancellation scheduler
		// never started during actual request processing.
		final HttpResponseWriter responseWriter = HttpResponse.streaming();
		// a response that is aborted - the request timed out or was cancelled before it was written, or its transfer
		// failed - never reached the client, so whatever the request started in the background must not go on
		responseWriter.whenComplete().whenComplete((ignored, throwable) -> {
			if (throwable != null) {
				executionContext.notifyResponseUndelivered();
			}
		});

		doHandleRequest(executionContext)
			.thenCompose(response -> {
				try {
					afterRequestHandled(executionContext, response);

					if (response instanceof NotFoundEndpointResponse) {
						throw new HttpExchangeException(HttpStatus.NOT_FOUND.code(), "Requested resource wasn't found.");
					} else if (response instanceof SuccessEndpointResponse successResponse) {
						final Object result = successResponse.getResult();
						if (result == null) {
							responseWriter.write(ResponseHeaders.of(HttpStatus.NO_CONTENT));
						} else {
							responseWriter.write(
								ResponseHeaders.of(
									HttpStatus.OK,
									HttpHeaderNames.CONTENT_TYPE,
									executionContext.preferredResponseContentType() + CONTENT_TYPE_CHARSET
								)
							);
							writeResponse(executionContext, responseWriter, result, ctx.eventLoop());
						}
					} else if (response instanceof AcceptedEndpointResponse acceptedResponse) {
						final ResponseHeadersBuilder headers = ResponseHeaders.builder(HttpStatus.ACCEPTED)
							.add(
								HttpHeaderNames.CONTENT_TYPE,
								executionContext.preferredResponseContentType() + CONTENT_TYPE_CHARSET
							);
						acceptedResponse.headers().forEach(headers::add);
						responseWriter.write(headers.build());
						writeResponse(executionContext, responseWriter, acceptedResponse.result(), ctx.eventLoop());
					} else if (response instanceof StreamedFileEndpointResponse fileResponse) {
						return streamFile(ctx, responseWriter, fileResponse);
					} else {
						throw createInternalError("Unsupported response `" + response.getClass().getName() + "`.");
					}
					return CompletableFuture.<Void>completedFuture(null);
				} catch (Exception e) {
					if (response instanceof StreamedFileEndpointResponse fileResponse) {
						IOUtils.closeQuietly(fileResponse.inputStream()::close);
					}
					executionContext.notifyError(e);
					throw e;
				}
			})
			.whenComplete((ignored, throwable) -> {
				try {
					if (throwable != null && responseWriter.isOpen()) {
						responseWriter.close(
							throwable instanceof CompletionException ce ? ce.getCause() : throwable
						);
					} else if (responseWriter.isOpen()) {
						responseWriter.close();
					}
				} finally {
					executionContext.close();
				}
			});

		return responseWriter;
	}

	/**
	 * Streams the file of the response to the client with backpressure: the next block is read only once the
	 * previous one was consumed, and reading happens on the blocking task executor, because the stream may be backed
	 * by object storage.
	 *
	 * The request timeout of the HTTP APIs bounds the whole request, which a download of a large file over a slow
	 * link would exceed while making perfect progress. The timeout is therefore re-armed after every block to
	 * {@link RequestTimeoutUtil#DEFAULT_STREAMING_REQUEST_TIMEOUT_IN_MILLIS} from now - a bound on a stalled
	 * transfer, not on a slow one.
	 *
	 * @param ctx            context of the request
	 * @param responseWriter writer of the response
	 * @param response       the file to stream
	 * @return future completed once the transfer ended - successfully, with an error, or by the client leaving
	 */
	@Nonnull
	private static CompletableFuture<Void> streamFile(
		@Nonnull ServiceRequestContext ctx,
		@Nonnull HttpResponseWriter responseWriter,
		@Nonnull StreamedFileEndpointResponse response
	) {
		final CompletableFuture<Void> transferred = new CompletableFuture<>();
		final InputStream inputStream = response.inputStream();
		final long budget = RequestTimeoutUtil.resolveStreamingBudgetMillis(
			ctx, RequestTimeoutUtil.DEFAULT_STREAMING_REQUEST_TIMEOUT_IN_MILLIS
		);
		// whatever ends the response - the last block, a failure, the client leaving - releases the file; closing may
		// block on object storage, so it never runs on the event loop that completes the writer
		responseWriter.whenComplete().whenCompleteAsync(
			(ignored, throwable) -> {
				IOUtils.closeQuietly(inputStream::close);
				transferred.complete(null);
			},
			ctx.blockingTaskExecutor()
		);

		final boolean headersWritten = responseWriter.tryWrite(
			ResponseHeaders.builder(HttpStatus.OK)
				.contentType(MediaType.parse(response.contentType()))
				.contentLength(response.contentLength())
				.set(
					HttpHeaderNames.CONTENT_DISPOSITION,
					// the plain (quoted and escaped) form, which every client including `curl -J` understands
					ContentDisposition.builder("attachment")
						.filename(response.fileName())
						.build()
						.asHeaderValue()
				)
				.build()
		);
		if (headersWritten) {
			RequestTimeoutUtil.reArmRequestTimeoutIfEnabled(ctx, budget);
			ctx.blockingTaskExecutor().execute(() -> streamNextBlock(ctx, responseWriter, inputStream, budget));
		}
		return transferred;
	}

	/**
	 * Reads one block of the file and writes it, then schedules the next block once the written one is consumed.
	 *
	 * @param ctx            context of the request
	 * @param responseWriter writer of the response
	 * @param inputStream    stream of the file
	 * @param budget         stall budget to re-arm the request timeout to (milliseconds)
	 */
	private static void streamNextBlock(
		@Nonnull ServiceRequestContext ctx,
		@Nonnull HttpResponseWriter responseWriter,
		@Nonnull InputStream inputStream,
		long budget
	) {
		if (!responseWriter.isOpen()) {
			return;
		}
		try {
			final byte[] buffer = new byte[FILE_STREAM_BLOCK_SIZE];
			final int read = inputStream.readNBytes(buffer, 0, buffer.length);
			if (read <= 0) {
				responseWriter.close();
				return;
			}
			if (!responseWriter.tryWrite(HttpData.wrap(buffer, 0, read))) {
				// the client left - the completion hook releases the stream
				return;
			}
			RequestTimeoutUtil.reArmRequestTimeoutIfEnabled(ctx, budget);
			responseWriter.whenConsumed()
				.thenRunAsync(
					() -> streamNextBlock(ctx, responseWriter, inputStream, budget),
					ctx.blockingTaskExecutor()
				);
		} catch (IOException | RuntimeException e) {
			if (responseWriter.isOpen()) {
				log.error("Failed to stream a file to the client, the response was cut short.", e);
				responseWriter.close(e);
			} else {
				// the client left or the transfer stalled and the stream was closed under the read - routine
				log.debug("Streaming a file ended because the response was closed: {}", e.getMessage());
			}
		}
	}

	/**
	 * Reads request body into raw bytes. The body is aggregated in memory, so this is meant for bodies bounded by
	 * `api.maxEntitySizeInBytes` - such as a chunk of an upload.
	 *
	 * @param executionContext context of the request
	 * @return future with the body
	 */
	@Nonnull
	protected CompletableFuture<byte[]> readRawRequestBodyBytes(@Nonnull C executionContext) {
		Assert.isPremiseValid(
			!getSupportedRequestContentTypes().isEmpty(),
			() -> createInternalError("Handler doesn't support reading of request body.")
		);
		return executionContext.httpRequest()
			.aggregate()
			.thenApply(r -> {
				try (HttpData data = r.content()) {
					return data.array();
				}
			});
	}

	/**
	 * Defines which HTTP methods can this particular endpoint process.
	 */
	@Nonnull
	public abstract Set<HttpMethod> getSupportedHttpMethods();

	/**
	 * Defines which mime types are supported for request body.
	 * By default, no mime types are supported.
	 */
	@Nonnull
	public Set<String> getSupportedRequestContentTypes() {
		return Set.of();
	}

	/**
	 * Defines which mime types are supported for response body.
	 * By default, no mime types are supported.
	 * Note: order of mime types is important, it defines priority of mime types by which preferred response mime type is selected.
	 */
	@Nonnull
	public LinkedHashSet<String> getSupportedResponseContentTypes() {
		return new LinkedHashSet<>(0);
	}

	/**
	 * Creates new instance of endpoint execution context for given HTTP request.
	 */
	@Nonnull
	protected abstract C createExecutionContext(@Nonnull HttpRequest httpRequest, @Nonnull ServiceRequestContext serviceRequestContext);

	/**
	 * Hook method called before actual endpoint handling logic is executed. Default implementation does nothing.
	 */
	protected void beforeRequestHandled(@Nonnull C executionContext) {
		// default implementation does nothing
	}

	/**
	 * Hook method called after actual endpoint handling logic is executed. Default implementation does nothing.
	 */
	protected void afterRequestHandled(@Nonnull C executionContext, @Nonnull EndpointResponse response) {
		// default implementation does nothing
	}

	/**
	 * Actual endpoint logic.
	 */
	@Nonnull
	protected abstract CompletableFuture<EndpointResponse> doHandleRequest(@Nonnull C executionContext);

	@Nonnull
	protected abstract <T extends ExternalApiInternalError> T createInternalError(@Nonnull String message);

	@Nonnull
	protected abstract <T extends ExternalApiInternalError> T createInternalError(@Nonnull String message, @Nonnull Throwable cause);

	@Nonnull
	protected abstract <T extends ExternalApiInvalidUsageException> T createInvalidUsageException(@Nonnull String message);

	protected void validateRequest(@Nonnull HttpRequest exchange) {
		if (!hasSupportedHttpMethod(exchange)) {
			throw new HttpExchangeException(
				HttpStatus.METHOD_NOT_ALLOWED.code(),
				"Supported methods are " + getSupportedHttpMethods().stream().map(it -> "`" + it + "`").collect(Collectors.joining(", ")) + "."
			);
		}
	}

	/**
	 * Reads request body into raw string.
	 */
	@Nonnull
	protected CompletableFuture<String> readRawRequestBody(@Nonnull C executionContext) {
		Assert.isPremiseValid(
			!getSupportedRequestContentTypes().isEmpty(),
			() -> createInternalError("Handler doesn't support reading of request body.")
		);

		final String bodyContentType = executionContext.requestBodyContentType();
		final Charset bodyCharset = ofNullable(bodyContentType)
			.map(bct -> bct.split(";"))
			.stream()
			.flatMap(Arrays::stream)
			.map(String::trim)
			.filter(part -> part.startsWith("charset"))
			.findFirst()
			.map(charsetPart -> {
				final String[] charsetParts = charsetPart.split("=");
				if (charsetParts.length != 2) {
					throw new HttpExchangeException(HttpStatus.UNSUPPORTED_MEDIA_TYPE.code(), "Charset has invalid format");
				}
				return charsetParts[1].trim();
			})
			.map(charsetName -> {
				try {
					return Charset.forName(charsetName);
				} catch (IllegalCharsetNameException | UnsupportedCharsetException ex) {
					throw new HttpExchangeException(HttpStatus.UNSUPPORTED_MEDIA_TYPE.code(), "Unsupported charset.");
				}
			})
			.orElse(StandardCharsets.UTF_8);

		return executionContext.httpRequest()
			.aggregate()
			.thenApply(r -> {
				try (HttpData data = r.content()) {
					try (InputStream inputStream = data.toInputStream()) {
						final byte[] buffer = BYTE_ARRAY_POOL.obtain();
						try {
							final StringBuilder stringBuilder = new StringBuilder(64);
							int bytesRead;
							while ((bytesRead = inputStream.read(buffer)) != -1) {
								stringBuilder.append(new String(buffer, 0, bytesRead, bodyCharset));
							}
							return stringBuilder.toString();
						} finally {
							BYTE_ARRAY_POOL.free(buffer);
						}
					} catch (IOException e) {
						throw new RuntimeException(e);
					}
				}
			});
	}

	/**
	 * Tries to parse input request body JSON into data class.
	 */
	@Nonnull
	protected <T> CompletableFuture<T> parseRequestBody(@Nonnull C executionContext, @Nonnull Class<T> dataClass) {
		throw createInternalError("Cannot parse request body because handler doesn't support it.");
	}

	/**
	 * Serializes a result object into the preferred media type.
	 *
	 * @param executionContext endpoint exchange
	 * @param responseWriter   response writer to write the response to
	 * @param result           result data from handler to serialize to the response
	 * @param eventExecutor    event executor to schedule response writing
	 */
	protected void writeResponse(@Nonnull C executionContext, @Nonnull HttpResponseWriter responseWriter, @Nonnull Object result, @Nonnull EventLoop eventExecutor) {
		throw createInternalError("Cannot serialize response body because handler doesn't support it.");
	}

	private boolean hasSupportedHttpMethod(@Nonnull HttpRequest request) {
		return getSupportedHttpMethods().contains(request.method());
	}

	/**
	 * Validates that request body (if any) has supported media type and if so, returns it.
	 */
	@Nonnull
	private Optional<String> resolveRequestBodyContentType(@Nonnull C executionContext) {
		if (getSupportedRequestContentTypes().isEmpty()) {
			// we can ignore all content type headers because we don't accept any request body
			return Optional.empty();
		}

		final String bodyContentType = ofNullable(executionContext.httpRequest().headers().contentType())
			.map(MediaType::toString)
			.orElse(null);
		Assert.isTrue(
			bodyContentType != null &&
				getSupportedRequestContentTypes().stream().anyMatch(bodyContentType::startsWith),
			() -> new HttpExchangeException(
				HttpStatus.UNSUPPORTED_MEDIA_TYPE.code(),
				"Supported request body media types are " + getSupportedRequestContentTypes().stream().map(it -> "`" + it + "`").collect(Collectors.joining(", ")) + "."
			)
		);

		return Optional.of(bodyContentType);
	}

	/**
	 * Validates that the request accepts at least one of the supported response media types and if so, picks the most
	 * preferred one by order of {@link #getSupportedResponseContentTypes().
	 */
	@Nonnull
	private Optional<String> resolvePreferredResponseContentType(@Nonnull C executionContext) {
		if (getSupportedResponseContentTypes().isEmpty()) {
			// we can ignore any accept headers because we will not return any body
			return Optional.empty();
		}

		final Set<String> acceptHeaders = parseAcceptHeaders(executionContext);
		if (acceptHeaders == null) {
			// missing accept header means that client supports all media types
			return Optional.of(getSupportedResponseContentTypes().getFirst());
		}

		for (String supportedMediaType : getSupportedResponseContentTypes()) {
			if (acceptHeaders.stream().anyMatch(it -> it.contains(supportedMediaType))) {
				return Optional.of(supportedMediaType);
			}
		}

		if (acceptHeaders.stream().anyMatch(it -> it.contains(MimeTypes.ALL))) {
			// no exact preferred media type found, but we can use this fallback at least
			return Optional.of(getSupportedResponseContentTypes().getFirst());
		}

		throw new HttpExchangeException(
			HttpStatus.NOT_ACCEPTABLE.code(),
			"Supported response body media types are " + getSupportedResponseContentTypes().stream().map(it -> "`" + it + "`").collect(Collectors.joining(", ")) + "."
		);
	}

	@Nullable
	private Set<String> parseAcceptHeaders(@Nonnull C executionContext) {
		final Set<String> acceptHeaders = executionContext.httpRequest().headers().accept()
			.stream()
			.map(MediaType::toString)
			.collect(Collectors.toUnmodifiableSet());
		return acceptHeaders.isEmpty() ? null : acceptHeaders;
	}

}
