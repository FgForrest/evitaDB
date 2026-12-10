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


import com.linecorp.armeria.common.CompletableRpcResponse;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.common.websocket.WebSocket;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.RequestTimeoutException;
import com.linecorp.armeria.server.ServiceRequestContext;
import com.linecorp.armeria.server.SimpleDecoratingHttpService;
import io.evitadb.externalApi.event.RequestEvent;
import io.evitadb.externalApi.event.RequestEvent.Result;
import io.evitadb.utils.ExceptionUtils;
import io.netty.util.AttributeKey;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.channels.ClosedChannelException;
import java.util.concurrent.CompletionException;

/**
 * This decorator begins a {@link RequestEvent} when a request is served and commits it once the request log
 * completes, so the event's duration spans the whole asynchronous request. The event tracks the number of success
 * and error responses as well as the request cancellation - e.g. timed out requests.
 *
 * An RPC response is classified by its failure, any other response by its HTTP status, except where the status does
 * not tell what happened. A 408 is a timeout, unless one of the error handlers classified the failure as a client
 * disconnect and rendered it as 408 (see `CLIENT_DISCONNECT_RESPONSE`). Such a 408, and a request log completed
 * without a response status (`HttpStatus.UNKNOWN`, no response headers were logged), are classified by the recorded
 * response failure instead: a closed stream or channel is a cancellation, a request timeout is a timeout, any other
 * recorded failure is an error, and no recorded failure leaves the marked 408 a cancellation and the status-less log
 * an error.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
public class HttpMetricDecorator extends SimpleDecoratingHttpService implements WebSocketDecoratingHandler {
	/**
	 * Marks a 408 that `ExternalApiExceptionHandler` or `LoggingServerErrorHandler` rendered because they classified
	 * the failure as a client disconnect. Any other 408 - a service's own or a rendered request timeout - stays a
	 * timeout. The marker records the handler's classification only; the recorded response failure still decides.
	 */
	static final AttributeKey<Boolean> CLIENT_DISCONNECT_RESPONSE =
		AttributeKey.valueOf(HttpMetricDecorator.class, "clientDisconnectResponse");

	private final String apiCode;

	/**
	 * Classifies a response failure for which the HTTP status does not identify the outcome.
	 *
	 * @param ctx the request context
	 * @param responseCause the first response failure recorded by Armeria, if present
	 * @param fallback the result when Armeria recorded no response failure
	 * @return the request outcome
	 */
	@Nonnull
	private static Result classifyHttpFailure(
		@Nonnull ServiceRequestContext ctx, @Nullable Throwable responseCause, @Nonnull Result fallback
	) {
		if (responseCause == null) {
			return fallback;
		}
		final Throwable cancellationCause = CancellationSupport.getCancellationCauseForInterrupt(ctx, responseCause);
		if (cancellationCause != null) {
			return cancellationCause instanceof RequestTimeoutException ? Result.TIMED_OUT : Result.CANCELLED;
		}
		// only the recorded failure itself counts - a service failure that merely wraps a closed stream of some
		// upstream call is still a service failure; completion wrappers carry no meaning of their own
		Throwable recordedFailure = responseCause;
		while (recordedFailure instanceof CompletionException && recordedFailure.getCause() != null) {
			recordedFailure = recordedFailure.getCause();
		}
		if (recordedFailure instanceof ClosedStreamException || recordedFailure instanceof ClosedChannelException) {
			return Result.CANCELLED;
		}
		if (recordedFailure instanceof RequestTimeoutException) {
			return Result.TIMED_OUT;
		}
		return Result.ERROR;
	}

	/**
	 * Creates a new instance that decorates the specified {@link HttpService}.
	 */
	public HttpMetricDecorator(@Nonnull HttpService delegate, @Nonnull String apiCode) {
		super(delegate);
		this.apiCode = apiCode;
	}

	/**
	 * Begins request timing before serving and publishes the completed request log as a JFR event.
	 */
	@Nonnull
	@Override
	public HttpResponse serve(@Nonnull ServiceRequestContext ctx, @Nonnull HttpRequest req) throws Exception {
		final RequestEvent requestEvent = new RequestEvent(this.apiCode);
		requestEvent.begin();
		ctx.log()
			.whenComplete()
			.thenAccept(requestLog -> {
				final Result result;
				final HttpStatus httpStatus = requestLog.responseStatus();
				if (requestLog.responseContent() instanceof CompletableRpcResponse crr) {
					final Throwable error = crr.cause();
					if (error == null) {
						result = Result.SUCCESS;
					} else if (ExceptionUtils.causeChainContains(error, ClosedStreamException.class)) {
						result = Result.CANCELLED;
					} else if (ExceptionUtils.causeChainContains(error, RequestTimeoutException.class)) {
						result = Result.TIMED_OUT;
					} else {
						result = Result.ERROR;
					}
				} else {
					if (HttpStatus.UNKNOWN.equals(httpStatus)) {
						result = classifyHttpFailure(ctx, requestLog.responseCause(), Result.ERROR);
					} else if (httpStatus.code() == HttpStatus.REQUEST_TIMEOUT.code()) {
						result = Boolean.TRUE.equals(ctx.attr(CLIENT_DISCONNECT_RESPONSE))
							? classifyHttpFailure(ctx, requestLog.responseCause(), Result.CANCELLED)
							: Result.TIMED_OUT;
					} else if (httpStatus.isSuccess() || httpStatus.isRedirection() || httpStatus.isInformational()) {
						result = Result.SUCCESS;
					} else if (httpStatus.isClientError()) {
						result = Result.CLIENT_ERROR;
					} else {
						result = Result.ERROR;
					}
				}
				// publish the event
				final String serviceName = requestLog.serviceName();
				requestEvent.finish(
					result,
					httpStatus.code(),
					serviceName != null ? serviceName : "",
					requestLog.name(),
					requestLog.sessionProtocol().toString(),
					requestLog.totalDurationNanos(),
					requestLog.requestDurationNanos(),
					requestLog.responseDurationNanos(),
					requestLog.requestLength(),
					requestLog.responseLength()
				);
			});
		return this.unwrap().serve(ctx, req);
	}

	@Nonnull
	@Override
	public WebSocket handle(@Nonnull ServiceRequestContext ctx, @Nonnull RoutableWebSocket in) {
		// not logging is done for WebSocket connections, these are long-lived and don't have a single result state
		return this.unwrapWebSocketHandler().handle(ctx, in);
	}
}
