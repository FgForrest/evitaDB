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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.armeria.common.AggregatedHttpResponse;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.exception.InterruptedSessionCallException;
import io.evitadb.exception.NotMonitored;
import io.evitadb.externalApi.exception.ExternalApiInternalError;
import io.evitadb.externalApi.graphql.io.GraphQLExceptionHandler;
import io.evitadb.externalApi.rest.io.RestExceptionHandler;
import io.evitadb.utils.ExceptionUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.util.List;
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
	 * Attaches an appender that keeps only the events whose logged throwable is the failure or is caused by it. The
	 * handler loggers are shared by every test class running concurrently in the same JVM, and the failure instance
	 * identifies the events of a test whichever thread logs them.
	 *
	 * @param logger the logger to capture
	 * @param failure the failure the captured events must carry
	 * @return the started appender; the caller detaches it from the logger and stops it
	 */
	@Nonnull
	private static ListAppender<ILoggingEvent> attachFailureAppender(
		@Nonnull Logger logger,
		@Nonnull Throwable failure
	) {
		final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
			/**
			 * Keeps the event only when the failure is in the cause chain of its throwable.
			 *
			 * @param event the event emitted by the handler
			 */
			@Override
			protected void append(@Nonnull ILoggingEvent event) {
				if (event.getThrowableProxy() instanceof ThrowableProxy proxy &&
					ExceptionUtils.findInCauseChain(proxy.getThrowable(), failure.getClass()) == failure) {
					event.prepareForDeferredProcessing();
					super.append(event);
				}
			}
		};
		appender.start();
		logger.addAppender(appender);
		return appender;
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
		 * A failed GraphQL HTTP response logs a monitored API error caused by the live session interrupt.
		 *
		 * @throws Exception if the response fails to complete
		 */
		@Test
		@DisplayName("Wraps and logs the session interrupt at ERROR for a live GraphQL request")
		void shouldWrapAndLogSessionInterruptWhenGraphQLRequestIsLive() throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.POST, "/graphql");
			final InterruptedSessionCallException failure =
				new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted"));
			final ObjectMapper mapper = new ObjectMapper();
			final GraphQLExceptionHandler handler = new GraphQLExceptionHandler(
				mapper, (context, req) -> HttpResponse.ofFailure(failure)
			);
			assertLiveSessionInterrupt(request, handler, failure, mapper);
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
		 * The REST decorator logs and renders a monitored API error for direct and wrapped session interrupts.
		 *
		 * @param wrapped whether the service throws a wrapper around the session interrupt
		 * @throws Exception if the response fails to complete or its body cannot be read
		 */
		@ParameterizedTest(name = "Service wraps the interrupt = {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("Wraps and logs the session interrupt at ERROR for a live REST request")
		void shouldWrapAndLogSessionInterruptWhenRestRequestIsLive(boolean wrapped) throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.GET, "/rest");
			final InterruptedSessionCallException failure =
				new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted"));
			final RuntimeException serviceFailure = wrapped ? new CompletionException(failure) : failure;
			final ObjectMapper mapper = new ObjectMapper();
			final RestExceptionHandler handler = new RestExceptionHandler(mapper, (context, req) -> {
				throw serviceFailure;
			});
			assertLiveSessionInterrupt(request, handler, failure, mapper);
		}

		/**
		 * A session interrupt of a cancelled request keeps the cancellation response and is not reported as an internal
		 * error, whether the service throws it directly or wrapped.
		 *
		 * @param timedOut whether Armeria timed the request out; otherwise the client disconnected
		 * @param wrapped whether the service throws a wrapper around the session interrupt
		 * @throws Exception if the context or response fails to complete
		 */
		@ParameterizedTest(name = "Timed out = {0}, service wraps the interrupt = {1}")
		@CsvSource({"true, false", "true, true", "false, false", "false, true"})
		@DisplayName("Keeps the cancellation response for a session interrupt of a cancelled REST request")
		void shouldSkipInternalErrorWhenCancelledRestRequestFailsWithSessionInterrupt(
			boolean timedOut,
			boolean wrapped
		) throws Exception {
			final HttpRequest request = HttpRequest.of(HttpMethod.GET, "/rest");
			final ServiceRequestContext ctx = timedOut ? timedOutContext(request) : disconnectedContext(request);
			final InterruptedSessionCallException failure =
				new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted"));
			final RuntimeException serviceFailure = wrapped ? new CompletionException(failure) : failure;
			final RestExceptionHandler handler = new RestExceptionHandler(new ObjectMapper(), (context, req) -> {
				throw serviceFailure;
			});
			final Logger logger = (Logger) LoggerFactory.getLogger(ExternalApiExceptionHandler.class);
			final ListAppender<ILoggingEvent> appender = attachFailureAppender(logger, failure);
			try {
				final AggregatedHttpResponse response = handler.serve(ctx, request).aggregate().get(30, SECONDS);

				assertEquals(HttpStatus.REQUEST_TIMEOUT, response.status());
				assertEquals(List.of(), appender.list, "The HTTP API exception handler logged the session interrupt");
			} finally {
				logger.detachAppender(appender);
				appender.stop();
			}
		}

		/**
		 * Verifies that the HTTP decorator logs and renders the same monitored API error.
		 *
		 * @param request the live request to serve
		 * @param handler the decorator around the failing service
		 * @param failure the original session interrupt
		 * @param mapper reads the JSON error response
		 * @throws Exception if the response fails to complete or its body cannot be read
		 */
		private void assertLiveSessionInterrupt(
			@Nonnull HttpRequest request,
			@Nonnull JsonApiExceptionHandler handler,
			@Nonnull InterruptedSessionCallException failure,
			@Nonnull ObjectMapper mapper
		) throws Exception {
			final ServiceRequestContext ctx = ServiceRequestContext.builder(request).build();
			final Logger logger = (Logger) LoggerFactory.getLogger(ExternalApiExceptionHandler.class);
			final ListAppender<ILoggingEvent> appender = attachFailureAppender(logger, failure);
			try {
				final AggregatedHttpResponse response = handler.serve(ctx, request).aggregate().get(30, SECONDS);

				assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status());
				assertEquals(
					List.of(Level.ERROR), appender.list.stream().map(ILoggingEvent::getLevel).toList(),
					"HTTP API exception handler log levels"
				);
				final ThrowableProxy logged =
					assertInstanceOf(ThrowableProxy.class, appender.list.getFirst().getThrowableProxy());
				final ExternalApiInternalError wrapper =
					assertInstanceOf(ExternalApiInternalError.class, logged.getThrowable());
				assertFalse(wrapper.getClass().isAnnotationPresent(NotMonitored.class));
				assertSame(failure, wrapper.getCause());
				assertEquals(
					new ErrorDto(wrapper.getErrorCode(), wrapper.getPublicMessage()),
					mapper.readValue(response.contentUtf8(), ErrorDto.class)
				);
			} finally {
				logger.detachAppender(appender);
				appender.stop();
			}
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
		 * The Armeria fallback logs the original session exception on a live request.
		 *
		 * @throws Exception if the response fails to complete
		 */
		@Test
		@DisplayName("Logs the session interrupt at ERROR and returns HTTP 500 while the request is live")
		void shouldLogInternalErrorWhenInterruptedRequestIsLive() throws Exception {
			final ServiceRequestContext ctx =
				ServiceRequestContext.builder(HttpRequest.of(HttpMethod.GET, "/")).build();
			final InterruptedSessionCallException failure =
				new InterruptedSessionCallException("query", new InterruptedException("Thread interrupted"));
			final Logger logger = (Logger) LoggerFactory.getLogger(LoggingServerErrorHandler.class);
			final ListAppender<ILoggingEvent> appender = attachFailureAppender(logger, failure);
			try {
				final AggregatedHttpResponse response = handleServiceFailure(ctx, failure);

				assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.status());
				assertEquals(List.of(Level.ERROR), appender.list.stream().map(ILoggingEvent::getLevel).toList());
				final ThrowableProxy logged =
					assertInstanceOf(ThrowableProxy.class, appender.list.getFirst().getThrowableProxy());
				assertSame(failure, logged.getThrowable());
			} finally {
				logger.detachAppender(appender);
				appender.stop();
			}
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
