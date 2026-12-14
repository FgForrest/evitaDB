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
import com.linecorp.armeria.client.WebClient;
import com.linecorp.armeria.common.HttpData;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpResponseWriter;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.ResponseHeaders;
import com.linecorp.armeria.common.logging.RequestLog;
import com.linecorp.armeria.common.stream.ClosedStreamException;
import com.linecorp.armeria.server.HttpService;
import com.linecorp.armeria.server.RequestTimeoutException;
import com.linecorp.armeria.server.Server;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.event.RequestEvent;
import io.evitadb.externalApi.event.RequestEvent.Result;
import io.evitadb.externalApi.rest.io.RestExceptionHandler;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.OBSERVABILITY;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises recorded request results against real HTTP/2 request logs.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("HTTP request metric classification")
@Tag(EXTERNAL_API)
@Tag(OBSERVABILITY)
class HttpMetricDecoratorTest {
	@TempDir Path directory;

	/**
	 * A closed stream handled before headers produces a 408 for compatibility and a cancellation metric.
	 *
	 * @param apiHandler whether the failure is handled by the API decorator or the server fallback
	 * @throws Exception if the response or recording cannot be read
	 */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Records cancellation when an error handler renders a disconnect as HTTP 408")
	void shouldRecordCancellationWhenHandlerRendersDisconnect(boolean apiHandler) throws Exception {
		final HttpService failingService = (ctx, req) -> HttpResponse.ofFailure(ClosedStreamException.get());
		final HttpService service = apiHandler
			? new RestExceptionHandler(new ObjectMapper(), failingService)
			: failingService;

		final RecordedRequest recorded = recordRequest(service, false, false);

		assertEquals(HttpStatus.REQUEST_TIMEOUT, recorded.log().responseStatus());
		assertEquals(Result.CANCELLED.name(), recorded.event().getString("requestResult"), "Handler disconnect");
	}

	/**
	 * A disconnect rendered as 408 stays a cancellation when the transport then records a failure of its own, as when
	 * writing the 408 fails on the closed channel. The decorator reads the cause only once the log completes, so
	 * recording it before the handler runs is equivalent to a write failure recorded after it.
	 *
	 * @param apiHandler whether the failure is handled by the API decorator or the server fallback
	 * @throws Exception if the response or recording cannot be read
	 */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Records cancellation when a rendered disconnect also records a transport failure")
	void shouldRecordCancellationWhenMarkedDisconnectRecordsTransportFailure(boolean apiHandler) throws Exception {
		final HttpService failingService = (ctx, req) -> {
			ctx.logBuilder().responseCause(new ClosedChannelException());
			return HttpResponse.ofFailure(ClosedStreamException.get());
		};
		final HttpService service = apiHandler
			? new RestExceptionHandler(new ObjectMapper(), failingService)
			: failingService;

		final RecordedRequest recorded = recordRequest(service, false, false);

		assertEquals(HttpStatus.REQUEST_TIMEOUT, recorded.log().responseStatus());
		assertInstanceOf(ClosedChannelException.class, recorded.log().responseCause());
		assertEquals(
			Result.CANCELLED.name(), recorded.event().getString("requestResult"), "Disconnect with transport failure"
		);
	}

	/**
	 * A disconnect rendered as 408 does not hide a service failure recorded before the stream closed.
	 *
	 * @param apiHandler whether the failure is handled by the API decorator or the server fallback
	 * @throws Exception if the response or recording cannot be read
	 */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Keeps an error when a rendered disconnect follows a recorded service failure")
	void shouldKeepRecordedServiceFailureWhenDisconnectIsRendered(boolean apiHandler) throws Exception {
		final Throwable failure = new IllegalStateException("Response preparation failed");
		final HttpService failingService = (ctx, req) -> {
			ctx.logBuilder().responseCause(failure);
			return HttpResponse.ofFailure(ClosedStreamException.get());
		};
		final HttpService service = apiHandler
			? new RestExceptionHandler(new ObjectMapper(), failingService)
			: failingService;

		final RecordedRequest recorded = recordRequest(service, false, false);

		assertEquals(HttpStatus.REQUEST_TIMEOUT, recorded.log().responseStatus());
		assertSame(failure, recorded.log().responseCause());
		assertEquals(Result.ERROR.name(), recorded.event().getString("requestResult"), "Recorded service failure");
	}

	/**
	 * The server fallback renders a service failure whose root cause is a closed stream of some other call as a
	 * disconnect; the metric still reports the service failure Armeria recorded.
	 *
	 * @throws Exception if the response or recording cannot be read
	 */
	@Test
	@DisplayName("Keeps an error when the server fallback renders a wrapped upstream closed stream")
	void shouldKeepServiceFailureWrappingUpstreamClosedStream() throws Exception {
		final Throwable failure = new IllegalStateException("Upstream request failed", ClosedStreamException.get());

		final RecordedRequest recorded = recordRequest((ctx, req) -> HttpResponse.ofFailure(failure), false, false);

		assertEquals(HttpStatus.REQUEST_TIMEOUT, recorded.log().responseStatus());
		assertSame(failure, recorded.log().responseCause());
		assertEquals(Result.ERROR.name(), recorded.event().getString("requestResult"), "Wrapped upstream failure");
	}

	/**
	 * Resetting an HTTP/2 stream before response headers logs a closed stream with status zero.
	 *
	 * @throws Exception if the reset or recording cannot be read
	 */
	@Test
	@DisplayName("Records cancellation when the client resets the stream before headers")
	void shouldRecordCancellationWhenClientResetsBeforeHeaders() throws Exception {
		final RecordedRequest recorded = recordRequest((ctx, req) -> HttpResponse.streaming(), true, false);

		assertEquals(0, recorded.log().responseStatus().code());
		assertInstanceOf(ClosedStreamException.class, recorded.log().responseCause());
		assertEquals(Result.CANCELLED.name(), recorded.event().getString("requestResult"), "Reset before headers");
	}

	/**
	 * A 408 the service returns itself, with no error handler involved, is a timeout.
	 *
	 * @throws Exception if the response or recording cannot be read
	 */
	@Test
	@DisplayName("Keeps a service-generated HTTP 408 as a timeout")
	void shouldKeepServiceTimeoutWhenServiceReturns408() throws Exception {
		final RecordedRequest recorded = recordRequest(
			(ctx, req) -> HttpResponse.of(HttpStatus.REQUEST_TIMEOUT), false, false
		);

		assertEquals(HttpStatus.REQUEST_TIMEOUT, recorded.log().responseStatus());
		assertEquals(Result.TIMED_OUT.name(), recorded.event().getString("requestResult"), "Service timeout");
	}

	/**
	 * A service-generated 408 retains its status classification when its body is still open at reset.
	 *
	 * @throws Exception if the reset or recording cannot be read
	 */
	@Test
	@DisplayName("Keeps a service-generated HTTP 408 when the client resets after headers")
	void shouldKeepServiceTimeoutWhenClientResetsAfterHeaders() throws Exception {
		final RecordedRequest recorded = recordRequest((ctx, req) -> {
			final HttpResponseWriter response = HttpResponse.streaming();
			response.write(ResponseHeaders.of(HttpStatus.REQUEST_TIMEOUT));
			response.write(HttpData.ofUtf8("partial response"));
			return response;
		}, true, true);

		assertEquals(HttpStatus.REQUEST_TIMEOUT, recorded.log().responseStatus());
		assertInstanceOf(ClosedStreamException.class, recorded.log().responseCause());
		assertEquals(Result.TIMED_OUT.name(), recorded.event().getString("requestResult"));
	}

	/**
	 * A recorded response failure has priority over the later cancellation of the request context.
	 *
	 * @param timeout whether the response failure is a request timeout
	 * @throws Exception if the reset or recording cannot be read
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@DisplayName("Keeps a recorded response failure when the client resets before headers")
	void shouldKeepResponseFailureWhenClientResets(boolean timeout) throws Exception {
		final Throwable failure = timeout
			? RequestTimeoutException.get()
			: new IllegalStateException("Independent response failure");
		final RecordedRequest recorded = recordRequest((ctx, req) -> {
			ctx.logBuilder().responseCause(failure);
			return HttpResponse.streaming();
		}, true, false);

		assertEquals(0, recorded.log().responseStatus().code());
		assertSame(failure, recorded.log().responseCause());
		assertInstanceOf(ClosedStreamException.class, recorded.log().context().cancellationCause());
		assertEquals(
			(timeout ? Result.TIMED_OUT : Result.ERROR).name(), recorded.event().getString("requestResult"),
			"Recorded response failure"
		);
	}

	/**
	 * Completion wrappers around a recorded request timeout do not hide it.
	 *
	 * @throws Exception if the reset or recording cannot be read
	 */
	@Test
	@DisplayName("Keeps a recorded timeout wrapped in nested completion exceptions")
	void shouldKeepTimeoutWrappedInNestedCompletionExceptions() throws Exception {
		final Throwable failure = new CompletionException(new CompletionException(RequestTimeoutException.get()));
		final RecordedRequest recorded = recordRequest((ctx, req) -> {
			ctx.logBuilder().responseCause(failure);
			return HttpResponse.streaming();
		}, true, false);

		assertEquals(0, recorded.log().responseStatus().code());
		assertSame(failure, recorded.log().responseCause());
		assertEquals(Result.TIMED_OUT.name(), recorded.event().getString("requestResult"), "Nested completion");
	}

	/**
	 * A recorded service failure stays an error even if it wraps a closed stream of some other call.
	 *
	 * @throws Exception if the reset or recording cannot be read
	 */
	@Test
	@DisplayName("Keeps a service failure that wraps a closed stream as an error")
	void shouldKeepServiceFailureWrappingClosedStream() throws Exception {
		final Throwable failure = new IllegalStateException("Upstream request failed", ClosedStreamException.get());
		final RecordedRequest recorded = recordRequest((ctx, req) -> {
			ctx.logBuilder().responseCause(failure);
			return HttpResponse.streaming();
		}, true, false);

		assertEquals(0, recorded.log().responseStatus().code());
		assertSame(failure, recorded.log().responseCause());
		assertEquals(Result.ERROR.name(), recorded.event().getString("requestResult"), "Wrapped closed stream");
	}

	/**
	 * Serves one request and waits for the server event loop to finish logging before reading its JFR event.
	 *
	 * @param service the decorated service
	 * @param reset whether the client should reset the response stream
	 * @param waitForHeaders whether to wait for response headers before the reset
	 * @return the completed request log and emitted event
	 * @throws Exception if the request, event loop or recording cannot be read
	 */
	@Nonnull
	private RecordedRequest recordRequest(
		@Nonnull HttpService service, boolean reset, boolean waitForHeaders
	) throws Exception {
		final String apiCode = UUID.randomUUID().toString();
		final Path dump = this.directory.resolve("requests.jfr");
		final CompletableFuture<ServiceRequestContext> served = new CompletableFuture<>();
		final Server server = Server.builder()
			.http(0)
			.errorHandler(LoggingServerErrorHandler.INSTANCE)
			.service("/metric", new HttpMetricDecorator((ctx, req) -> {
				final HttpResponse response = service.serve(ctx, req);
				served.complete(ctx);
				return response;
			}, apiCode))
			.build();
		final RequestLog log;
		try (final Recording recording = new Recording()) {
			recording.enable(RequestEvent.class).withThreshold(Duration.ZERO);
			recording.start();
			try {
				server.start().get(30, SECONDS);
				final HttpResponse response = WebClient.of("h2c://127.0.0.1:" + server.activeLocalPort())
					.get("/metric");
				final ServiceRequestContext ctx = served.get(30, SECONDS);
				if (reset) {
					if (waitForHeaders) {
						assertEquals(HttpStatus.REQUEST_TIMEOUT, response.split().headers().get(30, SECONDS).status());
					}
					response.abort();
					ctx.whenRequestCancelling().get(30, SECONDS);
				} else {
					assertEquals(HttpStatus.REQUEST_TIMEOUT, response.aggregate().get(30, SECONDS).status());
				}
				log = ctx.log().whenComplete().get(30, SECONDS);
				ctx.eventLoop().submit(() -> {}).get(30, SECONDS);
			} finally {
				server.stop().get(30, SECONDS);
			}
			recording.stop();
			recording.dump(dump);
		}
		final List<RecordedEvent> events = RecordingFile.readAllEvents(dump).stream()
			.filter(event -> event.hasField("api") && apiCode.equals(event.getString("api")))
			.toList();
		assertEquals(1, events.size(), "Request events for the test API");
		return new RecordedRequest(log, events.getFirst());
	}

	/**
	 * The server request log and the resulting JFR event.
	 *
	 * @param log completed Armeria request log
	 * @param event request metric emitted by the decorator
	 * @author Jan Novotný, FG Forrest a.s. (c) 2026
	 */
	private record RecordedRequest(@Nonnull RequestLog log, @Nonnull RecordedEvent event) {
	}
}
