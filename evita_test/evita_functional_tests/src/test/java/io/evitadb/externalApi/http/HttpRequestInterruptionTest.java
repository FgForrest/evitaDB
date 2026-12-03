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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.armeria.common.AggregatedHttpResponse;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.graphql.io.GraphQLExceptionHandler;
import io.evitadb.externalApi.rest.io.RestExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletionException;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises HTTP classification of an interrupted request at the API error decorators and Armeria's fallback.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("HTTP request interruption")
@Tag(EXTERNAL_API)
@Tag(OBSERVABILITY)
class HttpRequestInterruptionTest {

	/**
	 * Builds a request context timed out by Armeria.
	 *
	 * @param request the request the context belongs to
	 * @return the context, with the timeout cause already published
	 * @throws Exception if the timeout is not published within the wait limit
	 */
	@Nonnull
	private static ServiceRequestContext timedOutContext(@Nonnull HttpRequest request) throws Exception {
		final ServiceRequestContext ctx = ServiceRequestContext.builder(request).build();
		ctx.timeoutNow();
		ctx.whenRequestCancelling().get(30, SECONDS);
		return ctx;
	}

	/**
	 * Builds a request context cancelled the way a client disconnect cancels it.
	 *
	 * @param request the request the context belongs to
	 * @return the context, with the disconnect cause already published
	 * @throws Exception if the cancellation is not published within the wait limit
	 */
	@Nonnull
	private static ServiceRequestContext disconnectedContext(@Nonnull HttpRequest request) throws Exception {
		final ServiceRequestContext ctx = ServiceRequestContext.builder(request).build();
		ctx.cancel(ClosedStreamException.get());
		ctx.whenRequestCancelling().get(30, SECONDS);
		return ctx;
	}

	/**
	 * Supplies the exceptional completion shape that an async request can expose to the HTTP layer.
	 *
	 * @return the wrapped interrupt
	 */
	@Nonnull
	private static CompletionException interruptedFailure() {
		return new CompletionException(new InterruptedException("Thread interrupted"));
	}

	/**
	 * Failures of the error decorator every JSON API wraps its service in. The classification is shared by all of
	 * them, so the GraphQL decorator stands for the streamed failure and the REST one for the thrown failure.
	 */
	@Nested
	@DisplayName("API error decorator")
	class ApiErrorDecorator {

		/**
		 * The GraphQL error decorator recovers a failed response using its timeout rendering.
		 *
		 * @throws Exception if the context or response fails to complete
		 */
		@Test
		@DisplayName("Renders the GraphQL timeout response for an interrupted request")
		void shouldRenderTimeoutForInterruptedGraphQLResponse() throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.POST, "/graphql");
			final ServiceRequestContext ctx = timedOutContext(request);

			final AggregatedHttpResponse response = recoverGraphQLFailure(ctx, request, interruptedFailure());

			assertEquals(HttpStatus.REQUEST_TIMEOUT, response.status());
			assertTrue(response.contentUtf8().contains("Request timed out."));
		}

		/**
		 * The REST error decorator recovers an interrupted handler using its minimal disconnect response.
		 *
		 * @throws Exception if the context or response fails to complete
		 */
		@Test
		@DisplayName("Returns the REST disconnect response for an interrupted request")
		void shouldReturnDisconnectResponseForInterruptedRestRequest() throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.GET, "/rest");
			final ServiceRequestContext ctx = disconnectedContext(request);

			final RestExceptionHandler handler = new RestExceptionHandler(new ObjectMapper(), (context, req) -> {
				throw new InterruptedException("Thread interrupted");
			});
			final AggregatedHttpResponse response = handler.serve(ctx, request).aggregate().get(30, SECONDS);

			assertEquals(HttpStatus.REQUEST_TIMEOUT, response.status());
			assertEquals("408 Request Timeout", response.contentUtf8());
		}

		/**
		 * An interrupt with no cancellation behind it is an unexpected failure, not a timeout or a disconnect.
		 *
		 * @throws Exception if the response fails to complete
		 */
		@Test
		@DisplayName("Renders an internal error for an interrupted request that was not cancelled")
		void shouldRenderInternalErrorWhenInterruptedRequestIsLive() throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.POST, "/graphql");
			final ServiceRequestContext ctx = ServiceRequestContext.builder(request).build();

			final AggregatedHttpResponse response = recoverGraphQLFailure(ctx, request, interruptedFailure());

			assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status());
		}

		/**
		 * A failure that merely coincides with a cancellation keeps its own error response.
		 *
		 * @throws Exception if the context or response fails to complete
		 */
		@Test
		@DisplayName("Renders an internal error for an unrelated failure after a disconnect")
		void shouldRenderInternalErrorWhenDisconnectedRequestFailsWithoutInterrupt() throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.POST, "/graphql");
			final ServiceRequestContext ctx = disconnectedContext(request);

			final AggregatedHttpResponse response =
				recoverGraphQLFailure(ctx, request, new IllegalStateException("Resolver failure"));

			assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status());
		}

		/**
		 * Serves the request through the GraphQL error decorator around a service whose response fails.
		 *
		 * @param ctx the request context
		 * @param request the request to serve
		 * @param failure the failure of the decorated service's response
		 * @return the response the decorator recovered
		 * @throws Exception if the response fails to complete within the wait limit
		 */
		@Nonnull
		private AggregatedHttpResponse recoverGraphQLFailure(
			@Nonnull ServiceRequestContext ctx,
			@Nonnull HttpRequest request,
			@Nonnull Throwable failure
		) throws Exception {
			final GraphQLExceptionHandler handler = new GraphQLExceptionHandler(
				new ObjectMapper(), (context, req) -> HttpResponse.ofFailure(failure)
			);
			return handler.serve(ctx, request).aggregate().get(30, SECONDS);
		}
	}

	/**
	 * Failures Armeria hands to the server-wide error handler directly.
	 */
	@Nested
	@DisplayName("Server error fallback")
	class ServerErrorFallback {

		/**
		 * Armeria can invoke the server error handler directly after an interrupted service fails.
		 *
		 * @throws Exception if the context or response fails to complete
		 */
		@Test
		@DisplayName("Renders the server timeout response for an interrupted request")
		void shouldRenderTimeoutInServerErrorHandler() throws Exception {
			final ServiceRequestContext ctx = timedOutContext(HttpRequest.of(HttpMethod.GET, "/"));

			final AggregatedHttpResponse response = handleServiceFailure(ctx, interruptedFailure());

			assertEquals(HttpStatus.REQUEST_TIMEOUT, response.status());
			assertEquals("Request timed out.", response.contentUtf8());
		}

		/**
		 * An interrupt of a disconnected request is reported as the closed stream, not as a server error.
		 *
		 * @throws Exception if the context or response fails to complete
		 */
		@Test
		@DisplayName("Renders the closed stream response for an interrupted request after a disconnect")
		void shouldRenderClosedStreamInServerErrorHandler() throws Exception {
			final ServiceRequestContext ctx = disconnectedContext(HttpRequest.of(HttpMethod.GET, "/"));

			final AggregatedHttpResponse response = handleServiceFailure(ctx, interruptedFailure());

			assertEquals(HttpStatus.REQUEST_TIMEOUT, response.status());
			assertEquals("Client closed stream.", response.contentUtf8());
		}

		/**
		 * An interrupt with no cancellation behind it is an unexpected failure, not a timeout or a disconnect.
		 *
		 * @throws Exception if the response fails to complete
		 */
		@Test
		@DisplayName("Renders an internal error for an interrupted request that was not cancelled")
		void shouldRenderInternalErrorWhenInterruptedRequestIsLive() throws Exception {
			final ServiceRequestContext ctx =
				ServiceRequestContext.builder(HttpRequest.of(HttpMethod.GET, "/")).build();

			final AggregatedHttpResponse response = handleServiceFailure(ctx, interruptedFailure());

			assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status());
		}

		/**
		 * A failure that merely coincides with a cancellation keeps its own error response.
		 *
		 * @throws Exception if the context or response fails to complete
		 */
		@Test
		@DisplayName("Renders an internal error for an unrelated failure after a disconnect")
		void shouldRenderInternalErrorWhenDisconnectedRequestFailsWithoutInterrupt() throws Exception {
			final ServiceRequestContext ctx = disconnectedContext(HttpRequest.of(HttpMethod.GET, "/"));

			final AggregatedHttpResponse response =
				handleServiceFailure(ctx, new IllegalStateException("Resolver failure"));

			assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status());
		}

		/**
		 * Passes a service failure to the server-wide error handler the way Armeria does.
		 *
		 * @param ctx the request context
		 * @param failure the failure of the service
		 * @return the response the handler produced
		 * @throws Exception if the response fails to complete within the wait limit
		 */
		@Nonnull
		private AggregatedHttpResponse handleServiceFailure(
			@Nonnull ServiceRequestContext ctx,
			@Nonnull Throwable failure
		) throws Exception {
			final HttpResponse response = LoggingServerErrorHandler.INSTANCE.onServiceException(ctx, failure);
			assertNotNull(response, "The handler left the failure to Armeria's default handling");
			return response.aggregate().get(30, SECONDS);
		}
	}
}
