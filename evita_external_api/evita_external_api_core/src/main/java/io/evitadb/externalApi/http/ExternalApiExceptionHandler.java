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
            return handleException(exception, httpRequest);
        }

        // Use recover() to intercept errors from the streaming response without
        // aggregating/buffering it. This preserves the streaming nature of the response
        // so that Armeria's CancellationScheduler can start immediately on subscription.
        // recover() catches errors signaled before ResponseHeaders are written (i.e., errors
        // during request processing) and replaces the failed stream with a formatted error response.
        return httpResponse.recover(cause -> handleException(cause, httpRequest));
    }

    private HttpResponse handleException(Throwable exception, HttpRequest httpRequest) {
        // Armeria request timeout — convert to HttpExchangeException so that
        // API-specific renderers format a proper 408 response
        if (exception instanceof RequestTimeoutException) {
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
        // Client disconnected — no point formatting an error, return minimal response
        if (exception instanceof ClosedStreamException) {
            return HttpResponse.of(HttpStatus.REQUEST_TIMEOUT);
        }

        final EvitaError evitaError;
        if (exception instanceof EvitaError) {
            evitaError = (EvitaError) exception;
        } else if (exception.getCause() instanceof EvitaError) {
            evitaError = (EvitaError) exception.getCause();
        } else {
            // wrap any exception occurred inside some external code which was not handled before
            evitaError = new ExternalApiInternalError(
                "Unexpected internal Evita " + getExternalApiCode() + " error occurred: " + exception.getMessage(),
                "Unexpected internal Evita " + getExternalApiCode() + " error occurred.",
                exception
            );
        }

        if (evitaError instanceof final ExternalApiInternalError externalApiInternalError) {
            // log any API internal errors that Evita cannot handle because they are outside of Evita execution
            log.error(
                "Internal Evita " + getExternalApiCode() + " API error occurred in " + externalApiInternalError.getErrorCode() + ": " + externalApiInternalError.getPrivateMessage(),
                externalApiInternalError
            );
        }

        return handleError(evitaError, httpRequest);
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
