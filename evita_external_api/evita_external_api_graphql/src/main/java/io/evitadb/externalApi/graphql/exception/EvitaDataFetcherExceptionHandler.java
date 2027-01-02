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

package io.evitadb.externalApi.graphql.exception;

import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.RequestTimeoutException;
import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.GraphQLContext;
import graphql.execution.DataFetcherExceptionHandler;
import graphql.execution.DataFetcherExceptionHandlerParameters;
import graphql.execution.DataFetcherExceptionHandlerResult;
import io.evitadb.api.exception.InterruptedSessionCallException;
import io.evitadb.api.observability.trace.TracingBlockReference;
import io.evitadb.exception.EvitaError;
import io.evitadb.externalApi.event.ResponseStatus;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.graphql.metric.event.request.ExecutedEvent;
import io.evitadb.externalApi.http.CancellationSupport;
import io.evitadb.utils.ExceptionUtils;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Handles exceptions raised during query execution. Engine errors pass through, except for an
 * {@link InterruptedSessionCallException} of a request that was not cancelled: the engine leaves reporting an
 * interrupt to the API, so it is wrapped in a {@link GraphQLInternalError} like a failure outside the engine. GraphQL
 * internal errors are logged at ERROR. Client-initiated cancellations (e.g., HTTP/2
 * RST_STREAM CANCEL) are logged at DEBUG level and not treated as server errors. Server-enforced request timeouts
 * are logged at WARN level and reported with a `TIMEOUT` response status.
 *
 * A failure whose cause chain contains an `InterruptedException` of an already cancelled request — a fetcher whose
 * worker the cancellation interrupted — is classified by the request's cancellation cause (see
 * {@link CancellationSupport#getCancellationCauseForInterrupt}): a timeout cause is reported as a timeout, any other
 * cause as a client cancellation.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2022
 */
@Slf4j
public class EvitaDataFetcherExceptionHandler implements DataFetcherExceptionHandler {

	/**
	 * Converts a data fetcher failure to its public GraphQL error and records the request outcome.
	 *
	 * @param handlerParameters failure, field path and context of the GraphQL request
	 * @return the completed error result for the failed field
	 */
	@Override
	public CompletableFuture<DataFetcherExceptionHandlerResult> handleException(
		DataFetcherExceptionHandlerParameters handlerParameters
	) {
		final Throwable exception = unwrap(handlerParameters.getException());
		final GraphQLContext graphQlContext = handlerParameters.getDataFetchingEnvironment().getGraphQlContext();
		final ServiceRequestContext ctx = graphQlContext.get(GraphQLContextKey.SERVICE_REQUEST_CONTEXT);
		final Throwable cancellationCause = CancellationSupport.getCancellationCauseForInterrupt(ctx, exception);

		// client disconnected or cancelled the request — not a server error; an interrupted fetcher is judged by
		// the request's cancellation cause, because the interrupt itself does not say why the request was cancelled
		if (isCancelledByClient(cancellationCause, exception)) {
			log.debug("Client cancelled GraphQL request: {}", exception.getMessage());

			final ExecutedEvent requestExecutedEvent = graphQlContext.get(GraphQLContextKey.METRIC_EXECUTED_EVENT);
			if (requestExecutedEvent != null) {
				requestExecutedEvent.provideResponseStatus(ResponseStatus.CANCELLED);
			}

			final EvitaGraphQLError error = new EvitaGraphQLError(
				"Client cancelled the request.",
				handlerParameters.getSourceLocation(),
				handlerParameters.getPath().toList(),
				Map.of("errorCode", "CLIENT_CANCELLED")
			);

			return CompletableFuture.completedFuture(DataFetcherExceptionHandlerResult.newResult()
				.error(error)
				.build());
		}

		// server-enforced request timeout — expected, but worth noting; this includes an interrupted fetcher of a
		// request whose cancellation cause is a timeout
		if (cancellationCause instanceof RequestTimeoutException || isServerTimeout(exception)) {
			log.warn("GraphQL request timed out: {}", exception.getMessage());

			final ExecutedEvent timeoutExecutedEvent = graphQlContext.get(GraphQLContextKey.METRIC_EXECUTED_EVENT);
			if (timeoutExecutedEvent != null) {
				timeoutExecutedEvent.provideResponseStatus(ResponseStatus.TIMEOUT);
			}

			final EvitaGraphQLError timeoutError = new EvitaGraphQLError(
				"Request timed out.",
				handlerParameters.getSourceLocation(),
				handlerParameters.getPath().toList(),
				Map.of("errorCode", "REQUEST_TIMEOUT")
			);

			return CompletableFuture.completedFuture(DataFetcherExceptionHandlerResult.newResult()
				.error(timeoutError)
				.build());
		}

		final EvitaError evitaError;
		// an interrupt of a session call is wrapped in an internal error too, so it is logged and counted like a
		// failure outside the engine
		if (exception instanceof EvitaError existingError && !(exception instanceof InterruptedSessionCallException)) {
			evitaError = existingError;
		} else {
			evitaError = new GraphQLInternalError(
				"Unexpected internal evitaDB GraphQL API error occurred: " + exception.getMessage(),
				"Unexpected internal evitaDB GraphQL API error occurred.",
				exception
			);
		}

		// log any GraphQL internal error - a failure outside of Evita execution, or a session interrupt the engine left
		// to the API to report
		if (evitaError instanceof final GraphQLInternalError graphQLInternalError) {
			log.error(
				"Internal evitaDB GraphQL API error occurred in {}: {}",
				graphQLInternalError.getErrorCode(),
				graphQLInternalError.getPrivateMessage(),
				graphQLInternalError
			);
		}

		final TracingBlockReference operationBlockReference = graphQlContext.get(GraphQLContextKey.OPERATION_TRACING_BLOCK);
		if (operationBlockReference != null) {
			operationBlockReference.setError((Throwable) evitaError);
		}

		final UUID sourceQueryRecordingId = graphQlContext.get(GraphQLContextKey.TRAFFIC_SOURCE_QUERY_RECORDING_ID);
		if (sourceQueryRecordingId != null) {
			List<EvitaError> exceptions = graphQlContext.get(GraphQLContextKey.TRAFFIC_SOURCE_QUERY_RECORDING_EXCEPTIONS);
			if (exceptions == null) {
				exceptions = new LinkedList<>();
				graphQlContext.put(GraphQLContextKey.TRAFFIC_SOURCE_QUERY_RECORDING_EXCEPTIONS, exceptions);
			}
			exceptions.add(evitaError);
		}

		final EvitaGraphQLError error = new EvitaGraphQLError(
			evitaError.getPublicMessage(),
			handlerParameters.getSourceLocation(),
			handlerParameters.getPath().toList(),
			Map.of(
				"errorCode", evitaError.getErrorCode()
			)
		);

		final ExecutedEvent requestExecutedEvent = graphQlContext.get(GraphQLContextKey.METRIC_EXECUTED_EVENT);
		if (requestExecutedEvent != null) {
			requestExecutedEvent.provideResponseStatus(ResponseStatus.ERROR);
		}

		return CompletableFuture.completedFuture(DataFetcherExceptionHandlerResult.newResult()
			.error(error)
			.build());
	}

	/**
	 * Called to unwrap an exception to a more suitable cause if required.
	 *
	 * @param exception the exception to unwrap
	 *
	 * @return the suitable exception
	 */
	protected Throwable unwrap(Throwable exception) {
		if (exception.getCause() != null && exception instanceof CompletionException) {
			return exception.getCause();
		}
		return exception;
	}

	/**
	 * Decides whether a fetcher failure is reported as a cancellation by the client. For an interrupt of a
	 * cancelled request, any cancellation cause other than a timeout is reported as a client cancellation; any
	 * other failure is judged by its own cause chain.
	 *
	 * @param cancellationCause the request's cancellation cause if the failure is an interrupt of a cancelled
	 *                          request, otherwise null
	 * @param exception the unwrapped fetcher failure
	 * @return true if the failure is reported as a client cancellation
	 */
	private static boolean isCancelledByClient(@Nullable Throwable cancellationCause, @Nonnull Throwable exception) {
		if (cancellationCause == null) {
			return isClientCancellation(exception);
		}
		return !(cancellationCause instanceof RequestTimeoutException);
	}

	/**
	 * Checks whether the given exception represents a client-initiated cancellation
	 * (e.g., HTTP/2 RST_STREAM CANCEL or CompletableFuture cancellation).
	 *
	 * @param exception the exception to check
	 * @return true if the exception indicates client cancellation
	 */
	private static boolean isClientCancellation(@Nonnull Throwable exception) {
		return ExceptionUtils.causeChainContains(exception, ClosedStreamException.class)
			|| ExceptionUtils.causeChainContains(exception, CancellationException.class);
	}

	/**
	 * Checks whether the given exception represents a server-enforced request timeout.
	 *
	 * @param exception the exception to check
	 * @return true if the exception indicates a server-side request timeout
	 */
	private static boolean isServerTimeout(@Nonnull Throwable exception) {
		return ExceptionUtils.causeChainContains(exception, RequestTimeoutException.class);
	}
}
