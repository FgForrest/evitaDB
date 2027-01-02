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

import com.linecorp.armeria.common.ContentTooLargeException;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpResponseBuilder;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.RequestTimeoutException;
import com.linecorp.armeria.server.ServiceRequestContext;
import com.linecorp.armeria.server.SimpleDecoratingHttpService;
import io.evitadb.api.exception.InterruptedSessionCallException;
import io.evitadb.exception.EvitaError;
import io.evitadb.externalApi.exception.ExternalApiInternalError;
import io.evitadb.externalApi.exception.HttpExchangeException;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Catches all exceptions thrown inside inner HTTP handlers. Internal {@link ExternalApiInternalError}s are logged, other
 * errors that should be propagated as errors to clients have to be properly handled by subclasses (this is because
 * each API will want to format and display errors differently).
 *
 * This is handler is not registered automatically, instead each API's registrar can use this as ancestor for its own
 * exception handling to not duplication common logic and also provide unified internal exception logging.
 *
 * A request timeout is rendered by the subclass as a 408 {@link HttpExchangeException}, while a client disconnect is
 * answered with Armeria's default 408 response without involving the subclass. A failure that is an interrupt of a
 * cancelled request is classified by the request's cancellation cause rather than by the failure itself, because the
 * interrupt does not say why the request was cancelled: a timeout cause is handled as a timeout, any other cause as a
 * disconnect.
 *
 * Any other failure that is, or is directly caused by, an {@link EvitaError} is rendered as that error, except for an
 * {@link InterruptedSessionCallException}: the engine leaves reporting an interrupt to the API, so on a request that
 * was not cancelled it is wrapped in an {@link ExternalApiInternalError} and logged like a failure outside the engine.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
@Slf4j
public abstract class ExternalApiExceptionHandler extends SimpleDecoratingHttpService {

    /**
     * Creates a new instance that decorates the specified {@link HttpService}.
     */
    protected ExternalApiExceptionHandler(@Nonnull HttpService next) {
        super(next);
    }

    @Nonnull
    @Override
    public HttpResponse serve(@Nonnull ServiceRequestContext ctx, @Nonnull HttpRequest httpRequest) {
        HttpResponse httpResponse;
        try {
            httpResponse = unwrap().serve(ctx, httpRequest);
        } catch (Exception exception) {
			return this.handleException(ctx, exception, httpRequest);
        }

        // Use recover() to intercept errors from the streaming response without
        // aggregating/buffering it. This preserves the streaming nature of the response
        // so that Armeria's CancellationScheduler can start immediately on subscription.
        // recover() catches errors signaled before ResponseHeaders are written (i.e., errors
        // during request processing) and replaces the failed stream with a formatted error response.
		return httpResponse.recover(cause -> this.handleException(ctx, cause, httpRequest));
    }

	/**
	 * Maps a service failure to the API's error response, using the cancellation cause for interrupted requests.
	 *
	 * @param ctx the failed request's context
	 * @param exception the failure reported by the service
	 * @param httpRequest the failed request
	 * @return the error response
	 */
	@Nonnull
	private HttpResponse handleException(
		@Nonnull ServiceRequestContext ctx, @Nonnull Throwable exception, @Nonnull HttpRequest httpRequest
	) {
		final Throwable cancellationCause = CancellationSupport.getCancellationCauseForInterrupt(ctx, exception);
        // Armeria request timeout — convert to HttpExchangeException so that
        // API-specific renderers format a proper 408 response
		if (cancellationCause instanceof RequestTimeoutException || exception instanceof RequestTimeoutException) {
            return handleError(
                new HttpExchangeException(HttpStatus.REQUEST_TIMEOUT.code(), "Request timed out."),
                httpRequest
            );
        }
        // request body over `api.maxEntitySizeInBytes` - a client error the client can fix by sending less at once,
        // e.g. smaller chunks of an upload
        // (arrives wrapped when raised by the aggregation of the body)
        final Throwable tooLargeCandidate = exception instanceof ContentTooLargeException ?
            exception : exception.getCause();
        if (tooLargeCandidate instanceof ContentTooLargeException contentTooLarge) {
            return handleError(
                new HttpExchangeException(
                    HttpStatus.REQUEST_ENTITY_TOO_LARGE.code(),
                    "The request body exceeds the maximum allowed size of " + contentTooLarge.maxContentLength() +
                        " bytes. The limit is configured by `api.maxEntitySizeInBytes`; send the data in smaller " +
                        "parts (e.g. smaller chunks of an upload) or raise the limit."
                ),
                httpRequest
            );
        }
		// Client disconnected, or a worker was interrupted because the request was cancelled for a reason other
		// than a timeout — no point formatting an error, return minimal response
		if (cancellationCause != null || exception instanceof ClosedStreamException) {
			ctx.setAttr(HttpMetricDecorator.CLIENT_DISCONNECT_RESPONSE, true);
            return HttpResponse.of(HttpStatus.REQUEST_TIMEOUT);
        }

		final Throwable evitaErrorCandidate = exception instanceof EvitaError ? exception : exception.getCause();
		final EvitaError evitaError;
		if (evitaErrorCandidate instanceof InterruptedSessionCallException) {
			// the session exception itself is the cause even when the service wrapped it, so the logged and counted
			// error names the interrupt rather than the service's wrapper
			evitaError = createInternalError(evitaErrorCandidate);
		} else if (evitaErrorCandidate instanceof EvitaError existingError) {
			evitaError = existingError;
		} else {
			evitaError = createInternalError(exception);
		}

        if (evitaError instanceof final ExternalApiInternalError externalApiInternalError) {
			// log any API internal error - a failure outside of Evita execution, or a session interrupt the engine
			// left to the API to report
            log.error(
                "Internal Evita " + getExternalApiCode() + " API error occurred in " + externalApiInternalError.getErrorCode() + ": " + externalApiInternalError.getPrivateMessage(),
                externalApiInternalError
            );
        }

        return handleError(evitaError, httpRequest);
    }

	/**
	 * Wraps a failure the API reports as its own internal error.
	 *
	 * @param failure the failure to report, used as the cause and in the private message
	 * @return the API internal error caused by the failure
	 */
	@Nonnull
	private ExternalApiInternalError createInternalError(@Nonnull Throwable failure) {
		return new ExternalApiInternalError(
			"Unexpected internal Evita " + getExternalApiCode() + " error occurred: " + failure.getMessage(),
			"Unexpected internal Evita " + getExternalApiCode() + " error occurred.",
			failure
		);
	}

    /**
     * Common way to set basic error response.
     */
    protected HttpResponse buildResponse(
        int statusCode,
        @Nonnull MediaType contentType,
        @Nullable String body
    ) {
        final HttpResponseBuilder builder = HttpResponse.builder();
        builder.status(statusCode);
        builder.content(contentType, Optional.ofNullable(body).orElse(""));
        return builder.build();
    }

    /**
     * {@link ExternalApiProvider#getCode()} for properly identifying source of exception in application log.
     */
    @Nonnull
    protected abstract String getExternalApiCode();

    private HttpResponse handleError(@Nonnull EvitaError evitaError, @Nonnull HttpRequest httpRequest) {
        return renderError(evitaError, httpRequest);
    }

    /**
     * Should render {@link EvitaError}'s public message to client in descriptive way. This method cannot throw any exception, otherwise
     * it will not be properly handled.
     */
    protected abstract HttpResponse renderError(@Nonnull EvitaError evitaError, @Nonnull HttpRequest httpRequest);
}
