/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

package io.evitadb.externalApi.graphql.io.webSocket;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.linecorp.armeria.common.HttpHeaderNames;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.RequestHeaders;
import com.linecorp.armeria.common.stream.StreamMessage;
import com.linecorp.armeria.common.websocket.WebSocketCloseStatus;
import com.linecorp.armeria.common.websocket.WebSocketFrame;
import com.linecorp.armeria.common.websocket.WebSocketFrameType;
import com.linecorp.armeria.server.Server;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.dataType.ContainerType;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.graphql.io.webSocket.ManualPublisher.ManualSubscription;
import io.evitadb.externalApi.http.WebSocketEnablingServiceTest;
import io.evitadb.externalApi.http.WebSocketHandler;
import io.evitadb.externalApi.rest.io.webSocket.DtoConvertingStreamProcessor;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.reactivestreams.FlowAdapters;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.STREAM;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Rules shared by the GraphQL subprotocol `graphql-transport-ws` and the REST subprotocol `rest-transport-ws`, which is
 * documented as based on it. A client that breaks a rule must learn it from the closing code, and no operation may
 * outlive the client that started it: a forgotten subscription holds a change capture of the engine.
 *
 * The rules come from the [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md)
 * protocol, from the user documentation of the REST protocol and from RFC 6455. The subclasses add what is specific to
 * one of the protocols.
 *
 * The tests are deliberately not nested: a nested class inherited from this class would report itself under the name of
 * this class, so a run of a single subclass would skip it.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(EXTERNAL_API)
@Tag(CDC)
@Tag(STREAM)
public abstract class AbstractTransportWsHandlerTest implements EvitaTestSupport {
	protected static final String CONNECTION_INIT = "{\"type\":\"connection_init\"}";

	/** Source of events of every operation the tests start. */
	protected ManualPublisher publisher;
	/** Client side of the tested socket; the connection is not initialised yet. */
	protected WebSocketConversation socket;

	/**
	 * Opens a new socket.
	 *
	 * @throws Exception when the handler does not accept the socket
	 */
	@BeforeEach
	void openSocket() throws Exception {
		this.publisher = new ManualPublisher();
		this.socket = new WebSocketConversation(createHandler(this.publisher), getSubprotocol());
	}

	/**
	 * Releases the socket's worker even when the test ends with an open connection.
	 *
	 * @throws Exception when pending signals cannot drain
	 */
	@AfterEach
	void closeSocket() throws Exception {
		if (this.socket != null) {
			this.socket.close();
		}
	}

	/**
	 * Checks the upgrade on the wire because an in-memory conversation bypasses the response headers.
	 *
	 * @throws Exception when the server cannot start or the handshake fails unexpectedly
	 */
	@Test
	@DisplayName("The upgrade selects only the subprotocol of the routed endpoint")
	void shouldNegotiateEndpointSubprotocol() throws Exception {
		final String expected = getSubprotocol();
		final String other = "graphql-transport-ws".equals(expected) ? "rest-transport-ws" : "graphql-transport-ws";
		try (
			final Server server = WebSocketEnablingServiceTest.createServer(createHandler(new ManualPublisher()));
			final HttpClient client = HttpClient.newHttpClient()
		) {
			server.start().get(30, TimeUnit.SECONDS);
			final String authority = "127.0.0.1:" + server.activeLocalPort();
			final URI url = URI.create("ws://" + authority + "/");
			final WebSocket.Listener listener = new WebSocket.Listener() {};

			for (final WebSocket.Builder builder : List.of(
				client.newWebSocketBuilder().subprotocols(expected),
				client.newWebSocketBuilder().subprotocols(other, expected),
				client.newWebSocketBuilder().subprotocols("*", expected)
			)) {
				final WebSocket connection = builder.header("Origin", "http://" + authority)
					.buildAsync(url, listener).get(30, TimeUnit.SECONDS);
				try {
					assertEquals(expected, connection.getSubprotocol());
				} finally {
					connection.abort();
				}
			}

			for (final WebSocket.Builder builder : List.of(
				client.newWebSocketBuilder().subprotocols(other),
				client.newWebSocketBuilder().subprotocols("*"),
				client.newWebSocketBuilder()
			)) {
				final ExecutionException failure = assertThrows(ExecutionException.class, () ->
					builder.header("Origin", "http://" + authority).buildAsync(url, listener).get(30, TimeUnit.SECONDS)
				);
				assertEquals(400, assertInstanceOf(WebSocketHandshakeException.class, failure.getCause())
					.getResponse().statusCode());
			}
		}
	}

	/** Checks the equivalent multi-header form of a comma-separated offer allowed by RFC 6455, section 11.3.4. */
	@Test
	@DisplayName("A client can offer the endpoint subprotocol in a second header field")
	void shouldNegotiateSubprotocolFromRepeatedHeader() {
		final RequestHeaders headers = RequestHeaders.builder(HttpMethod.GET, "/")
			.add(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL, "unknown")
			.add(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL, getSubprotocol())
			.build();
		final ServiceRequestContext ctx = ServiceRequestContext.builder(HttpRequest.of(headers)).build();
		createHandler(new ManualPublisher()).negotiateSubprotocol(ctx, getSubprotocol());
		assertEquals(getSubprotocol(), ctx.additionalResponseHeaders().get(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL));
	}

	@Test
	@DisplayName("Ping is answered and pong is accepted before the connection is initialised")
	void shouldAnswerPingAndAcceptPongAtAnyTime() throws Exception {
		this.socket.send("{\"type\":\"pong\"}", "{\"type\":\"ping\"}");

		assertEquals("pong", this.socket.nextMessage().path("type").asText());
		this.socket.assertSilence();
	}

	@Test
	@DisplayName("WebSocket ping is answered by a pong carrying the same data")
	void shouldEchoApplicationDataOfWebSocketPing() throws Exception {
		final byte[] applicationData = {1, 2, 3, 4};
		this.socket.send(WebSocketFrame.ofPing(applicationData));

		final WebSocketFrame answer = this.socket.nextFrame();
		assertEquals(WebSocketFrameType.PONG, answer.type());
		assertArrayEquals(applicationData, answer.array(), "The client pairs the pong with its ping by the data");
	}

	@Test
	@DisplayName("Subscribing before the connection is initialised closes the socket with 4401")
	void shouldCloseSocketWhenSubscribingBeforeConnectionIsInitialised() throws Exception {
		this.socket.send(subscribeMessage("1"));

		this.socket.awaitClose(4401);
		this.socket.settle();
		assertEquals(0, this.publisher.countStarted(), "An unauthorised operation must not start");
	}

	@Test
	@DisplayName("The second initialisation closes the socket with 4429")
	void shouldCloseSocketWhenConnectionIsInitialisedTwice() throws Exception {
		initialiseConnection();
		this.socket.send(CONNECTION_INIT);

		assertEquals("Too many initialisation requests", this.socket.awaitClose(4429));
	}

	@ParameterizedTest(name = "{0}")
	@DisplayName("A message the protocol does not know closes the socket with 4400")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = {
		"malformed JSON       | {\"type\":",
		"JSON null            | null",
		"JSON array           | []",
		"missing type         | {\"id\":\"1\"}",
		"type of a wrong kind | {\"type\":1}",
		"unknown type         | {\"type\":\"unsubscribe\",\"id\":\"1\"}",
		"subscribe without id | {\"type\":\"subscribe\",\"payload\":{}}",
		"complete without id  | {\"type\":\"complete\"}",
		"payload not a map    | {\"type\":\"subscribe\",\"id\":\"1\",\"payload\":[]}"
	})
	void shouldCloseSocketWhenMessageIsInvalid(@Nonnull String description, @Nonnull String message) throws Exception {
		initialiseConnection();
		this.socket.send(message);

		this.socket.awaitClose(4400);
	}

	@Test
	@DisplayName("A binary frame closes the socket with 1003")
	void shouldCloseSocketWhenFrameIsBinary() throws Exception {
		initialiseConnection();
		this.socket.send(WebSocketFrame.ofBinary(CONNECTION_INIT.getBytes()));

		this.socket.awaitClose(WebSocketCloseStatus.INVALID_MESSAGE_TYPE.code());
	}

	@Test
	@DisplayName("Nothing starts on a socket the server has closed")
	void shouldIgnoreMessagesAfterServerClosedSocket() throws Exception {
		initialiseConnection();
		this.socket.send("{\"type\":\"unknown\"}", subscribeMessage("1"));

		this.socket.awaitClose(4400);
		this.socket.assertSilence();
		assertEquals(0, this.publisher.countStarted(), "Nobody can receive the events of the operation");
	}

	@Test
	@DisplayName("Operations of one socket are independent of each other")
	void shouldKeepOtherOperationRunningWhenClientCompletesOne() throws Exception {
		initialiseConnection();
		final ManualSubscription first = subscribe("first");
		final ManualSubscription second = subscribe("second");

		first.emit(event(1));
		second.emit(event(2));
		assertNext(this.socket.nextMessage(), "first", 1);
		assertNext(this.socket.nextMessage(), "second", 2);

		this.socket.send(completeMessage("first"));
		second.emit(event(3));
		assertNext(this.socket.nextMessage(), "second", 3);
		this.socket.settle();
		assertFalse(first.isRunning(), "The completed operation must release its source of events");
		assertTrue(second.isRunning(), "The other operation must go on");
	}

	@Test
	@DisplayName("An operation completed by the client sends nothing more and frees its id")
	void shouldStopOperationAndFreeIdWhenClientCompletes() throws Exception {
		initialiseConnection();
		final ManualSubscription completed = subscribe("1");
		this.socket.send(completeMessage("1"));
		// the client may complete an operation the server does not know any more
		this.socket.send(completeMessage("1"));

		this.socket.settle();
		assertFalse(completed.isRunning(), "The completed operation must release its source of events");
		// an event that was on its way when the client completed the operation
		completed.emit(event(1));
		this.socket.assertSilence();

		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("An operation completed by the server sends complete and frees its id")
	void shouldSendCompleteAndFreeIdWhenSourceOfEventsEnds() throws Exception {
		initialiseConnection();
		subscribe("1").complete();

		final JsonNode message = this.socket.nextMessage();
		assertEquals("complete", message.path("type").asText());
		assertEquals("1", message.path("id").asText());
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("A failed operation sends a single error and frees its id")
	void shouldSendErrorAndFreeIdWhenSourceOfEventsFails() throws Exception {
		initialiseConnection();
		final String privateMessage = "private-path";
		subscribe("1").fail(new IllegalStateException(privateMessage));

		final String description = assertError(this.socket.nextMessage(), "1");
		assertFalse(description.isBlank());
		assertFalse(description.contains(privateMessage));
		this.socket.assertSilence();
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("A failure without a message still ends the operation with an error and frees its id")
	void shouldSendErrorAndFreeIdWhenFailureHasNoMessage() throws Exception {
		initialiseConnection();
		subscribe("1").fail(new NullPointerException());

		assertFalse(assertError(this.socket.nextMessage(), "1").isBlank(), "The error must say something");
		this.socket.assertSilence();
		assertOperationCanStart("1");
	}

	/**
	 * Verifies that an evitaDB failure uses its public message and the reporting level appropriate to its cause.
	 *
	 * @param internal whether to fail with an internal or an invalid usage exception
	 * @throws Exception when the operation does not report its failure
	 */
	@ParameterizedTest(name = "internal={0}")
	@ValueSource(booleans = {true, false})
	@DisplayName("An evitaDB error sends its public message and logs at the expected level")
	void shouldReportAndLogFailureWhenEvitaErrorOccurs(boolean internal) throws Exception {
		initialiseConnection();
		final ManualSubscription source = subscribe("1");
		final RuntimeException failure = internal
			? new GenericEvitaInternalError("private-path", "public-error")
			: new EvitaInvalidUsageException("private-path", "public-error");
		try (final LoggedEvents events = new LoggedEvents(getClass().getPackageName())) {
			source.fail(failure);
			final String message = assertError(this.socket.nextMessage(), "1");
			this.socket.settle();
			assertTrue(message.contains("public-error"));
			assertFalse(message.contains("private-path"));
			assertEquals(List.of(internal ? Level.ERROR : Level.DEBUG), events.levelsFor(failure));
		}
	}

	@Test
	@DisplayName("Subscribing with a used id closes the socket with 4409")
	void shouldCloseSocketWhenIdIsAlreadyUsed() throws Exception {
		initialiseConnection();
		subscribe("duplicate-id");
		subscribe("other-id");
		this.socket.send(subscribeMessage("duplicate-id"));

		assertEquals("Subscriber for duplicate-id already exists", this.socket.awaitClose(4409));
		// the client answers by closing its side, which ends the socket
		this.socket.close();
		assertEquals(2, this.publisher.countStarted(), "The refused operation must not start");
		assertEquals(0, this.publisher.countRunning(), "No operation may outlive the socket");
	}

	@Test
	@DisplayName("The client closing the socket is confirmed and releases all operations")
	void shouldReleaseOperationsWhenClientClosesSocket() throws Exception {
		initialiseConnection();
		subscribe("1");
		subscribe("2");
		this.socket.close();

		this.socket.awaitClose(WebSocketCloseStatus.NORMAL_CLOSURE.code());
		assertEquals(0, this.publisher.countRunning(), "No operation may outlive the socket");
	}

	@Test
	@DisplayName("A lost connection releases all operations")
	void shouldReleaseOperationsWhenConnectionIsLost() throws Exception {
		initialiseConnection();
		subscribe("1");
		subscribe("2");
		this.socket.disconnect();

		assertEquals(0, this.publisher.countRunning(), "No operation may outlive the socket");
	}

	/** Checks that a long type leaves room for the status code and preserves complete characters. */
	@ParameterizedTest
	@ValueSource(strings = {"x", "😀"})
	@DisplayName("An oversized unknown event type still sends 4400 with a valid reason")
	void shouldCloseWithValidReasonWhenEventTypeIsTooLong(@Nonnull String character) throws Exception {
		this.socket.send("{\"type\":\"" + character.repeat(200) + "\"}");

		final String reason = this.socket.awaitClose(4400);
		assertTrue(reason.getBytes(StandardCharsets.UTF_8).length <= 123);
		assertTrue(("Unknown event type: " + character.repeat(200)).startsWith(reason));
		assertTrue(reason.endsWith(character));
	}

	/** Checks the documented duplicate reason even for an id that cannot fit in a close frame. */
	@Test
	@DisplayName("An oversized duplicate id still sends 4409 with a bounded reason")
	void shouldCloseWithValidReasonWhenDuplicateIdIsTooLong() throws Exception {
		initialiseConnection();
		final String id = "x".repeat(200);
		subscribe(id);
		this.socket.send(subscribeMessage(id));

		final String reason = this.socket.awaitClose(4409);
		assertTrue(reason.getBytes(StandardCharsets.UTF_8).length <= 123);
		assertTrue(reason.startsWith("Subscriber for " + "x".repeat(100)));
	}

	/**
	 * Models a subscription reading historical captures synchronously inside a demand call.
	 *
	 * @param initial whether to block the first request or the replenishment after one frame
	 * @throws Exception when the client cannot exchange frames
	 */
	@ParameterizedTest(name = "initial request={0}")
	@ValueSource(booleans = {true, false})
	@DisplayName("The socket answers ping while an upstream request is blocked")
	void shouldAnswerPingWhenUpstreamRequestBlocks(boolean initial) throws Exception {
		final CompletableFuture<Thread> requesting = new CompletableFuture<>();
		final CompletableFuture<Void> resume = new CompletableFuture<>();
		final Publisher<Object> source = target -> target.onSubscribe(new Subscription() {
			private int requests;

			@Override
			public void request(long n) {
				if (++this.requests == (initial ? 1 : 2)) {
					requesting.complete(Thread.currentThread());
					// A regression must fail without deadlocking the socket that drives the test.
					if (!AbstractTransportWsHandlerTest.this.socket.isEventLoopThread(Thread.currentThread())) {
						resume.orTimeout(30, TimeUnit.SECONDS).join();
						target.onComplete();
					}
				} else if (this.requests == 1) {
					target.onNext(event(1));
				}
			}

			@Override
			public void cancel() {
				resume.complete(null);
			}
		});
		reopenSocketWithFrameBudget(createHandler(source), Long.MAX_VALUE);
		try {
			this.socket.send(subscribeMessage("1"));
			if (!initial) {
				assertNext(this.socket.nextMessage(), "1", 1);
			}
			assertFalse(this.socket.isEventLoopThread(requesting.get(30, TimeUnit.SECONDS)));
			this.socket.send("{\"type\":\"ping\"}");
			assertEquals("pong", this.socket.nextMessage().path("type").asText());
			assertFalse(resume.isDone(), "The request must still be blocked when the pong arrives");
		} finally {
			resume.complete(null);
		}
		assertEquals("complete", this.socket.nextMessage().path("type").asText());
	}

	/** Verifies that an unread socket stops granting upstream demand after a bounded burst. */
	@Test
	@DisplayName("An unread socket requests only the initial window of events")
	void shouldStopRequestingEventsWhenClientDoesNotRead() throws Exception {
		final ManualSubscription source = subscribeOnBudgetedSocket("1");

		int emitted = 0;
		while (emitted < 1_000 && source.tryEmit(event(emitted))) {
			emitted++;
			this.socket.settle();
		}

		assertEquals(256, emitted, "An unread client must only use the initial window");
		this.socket.disconnect();
		assertFalse(source.isRunning());
	}

	/** Verifies replenishment for every consumed frame and the order across a full window. */
	@Test
	@DisplayName("A client that resumes reading receives every event in order")
	void shouldDeliverEventsInOrderWhenClientResumesReading() throws Exception {
		final ManualSubscription source = subscribeOnBudgetedSocket("1");

		for (int i = 0; i < 256; i++) {
			assertTrue(source.tryEmit(event(i)), "The initial window must accept a burst");
		}
		this.socket.requestFrames(256);
		for (int i = 0; i < 256; i++) {
			assertNext(this.socket.nextMessage(), "1", i);
		}
		this.socket.settle();
		assertEquals(512, source.requested(), "Each consumed frame grants one event");

		this.socket.requestFrames(2);
		assertTrue(source.tryEmit(event(256)));
		source.complete();
		assertNext(this.socket.nextMessage(), "1", 256);
		assertEquals("complete", this.socket.nextMessage().path("type").asText());
		this.socket.close();
	}

	/** Verifies that frames read after cancellation do not replenish demand. */
	@Test
	@DisplayName("Reading a queued frame after cancellation does not request another event")
	void shouldNotRequestEventsWhenOperationHasCompleted() throws Exception {
		final ManualSubscription source = subscribeOnBudgetedSocket("1");
		assertTrue(source.tryEmit(event(1)));
		this.socket.settle();
		final long previouslyRequested = source.requested();

		this.socket.send(completeMessage("1"));
		this.socket.settle();
		this.socket.requestFrames(1);
		assertNext(this.socket.nextMessage(), "1", 1);
		this.socket.settle();

		assertEquals(previouslyRequested, source.requested());
		this.socket.close();
	}

	/**
	 * Checks that an event emitted from request follows the earlier events waiting on the socket loop.
	 *
	 * @throws Exception when the client cannot exchange frames
	 */
	@Test
	@DisplayName("A synchronous event follows the queued window in order")
	void shouldDeliverEventsInOrderWhenRequestedSynchronously() throws Exception {
		queueWindow(false);

		for (int i = 1; i <= 257; i++) {
			assertNext(this.socket.nextMessage(), "1", i);
		}
		assertEquals("complete", this.socket.nextMessage().path("type").asText());
	}

	/**
	 * Checks that an error emitted from request follows the earlier events waiting on the socket loop.
	 *
	 * @throws Exception when the client cannot exchange frames
	 */
	@Test
	@DisplayName("A synchronous error follows every event in the queued window")
	void shouldDeliverEventsBeforeErrorWhenRequestFailsSynchronously() throws Exception {
		queueWindow(true);

		for (int i = 1; i <= 256; i++) {
			assertNext(this.socket.nextMessage(), "1", i);
		}
		assertTrue(assertError(this.socket.nextMessage(), "1").contains("request-failure"));
	}

	/**
	 * Sends the captures from one real transaction spanning several demand windows.
	 *
	 * @throws Exception when the client cannot exchange frames
	 */
	@Test
	@DisplayName("A transaction with 1,000 entities delivers every capture in order")
	void shouldDeliverAllCapturesInOrderWhenTransactionExceedsWindow() throws Exception {
		final String catalog = "captureOrder";
		final String entityType = "Product";
		final TestPaths paths = createTestPaths(getClass().getSimpleName() + "-capture-order");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			evita.defineCatalog(catalog);
			evita.updateCatalog(catalog, session -> {
				session.defineEntitySchema(entityType).withoutGeneratedPrimaryKey().updateVia(session);
				session.goLiveAndClose();
			});
			final ChangeCatalogCaptureRequest request = ChangeCatalogCaptureRequest.builder()
				.criteria(ChangeCatalogCaptureCriteria.builder()
					.dataArea(site -> site.entityType(entityType).containerType(ContainerType.ENTITY))
					.build())
				.build();
			try (final ChangeCapturePublisher<ChangeCatalogCapture> captures = evita.queryCatalog(
				catalog, session -> {
					return session.registerChangeCatalogCapture(request);
				}
			)) {
				final Publisher<Object> events = FlowAdapters.toProcessor(
					new DtoConvertingStreamProcessor<>(captures, capture -> event(capture.entityPrimaryKey()))
				);
				reopenSocketWithFrameBudget(createHandler(events), Long.MAX_VALUE);
				this.socket.send(subscribeMessage("1"));
				this.socket.settle();

				evita.updateCatalog(catalog, session -> {
					for (int i = 1; i <= 1_000; i++) {
						session.upsertEntity(session.createNewEntity(entityType, i));
					}
				});
				for (int i = 1; i <= 1_000; i++) {
					assertNext(this.socket.nextMessage(), "1", i);
				}
				this.socket.assertSilence();
				this.socket.close();
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Queues the window so that consuming the first frame schedules a request before the remaining events.
	 *
	 * @param fail whether that request fails instead of producing the final event
	 * @throws Exception when the window cannot be queued
	 */
	private void queueWindow(boolean fail) throws Exception {
		final CompletableFuture<Subscriber<? super Object>> requested = new CompletableFuture<>();
		final Publisher<Object> reentrantPublisher = target -> target.onSubscribe(new Subscription() {
			private int requests;

			/**
			 * Delivers the last signal synchronously when the socket replenishes its window.
			 *
			 * @param n the number of events requested
			 */
			@Override
			public void request(long n) {
				if (++this.requests == 1) {
					assertEquals(256, n);
					requested.complete(target);
				} else if (this.requests == 2) {
					if (fail) {
						target.onError(new EvitaInvalidUsageException("request-failure"));
					} else {
						target.onNext(event(257));
						target.onComplete();
					}
				}
			}

			/** The test source holds no resources to release. */
			@Override
			public void cancel() {
			}
		});
		reopenSocketWithFrameBudget(createHandler(reentrantPublisher), 1);
		this.socket.send(subscribeMessage("1"));
		final Subscriber<? super Object> target = requested.get(30, TimeUnit.SECONDS);
		target.onNext(event(1));
		this.socket.settle();
		this.socket.requestFrames(1, () -> {
			// The first frame schedules replenishment. Keep the loop busy while another thread queues the burst.
			assertDoesNotThrow(() -> CompletableFuture.runAsync(() -> {
				for (int i = 2; i <= 256; i++) {
					target.onNext(event(i));
				}
			}).get(30, TimeUnit.SECONDS));
		});
		this.socket.requestFrames(257);
	}

	/**
	 * A publisher may deliver its subscription after the operation has gone away.
	 *
	 * @param completed whether the client completes the operation before the source responds
	 * @throws Exception when the worker or socket does not finish
	 */
	@ParameterizedTest(name = "completed={0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("A late subscription gets demand only while its operation is active")
	void shouldCheckOperationWhenSubscriptionArrivesAsynchronously(boolean completed) throws Exception {
		final CompletableFuture<Subscriber<? super Object>> attached = new CompletableFuture<>();
		reopenSocketWithFrameBudget(createHandler(attached::complete), Long.MAX_VALUE);
		this.socket.send(subscribeMessage("1"));
		final Subscriber<? super Object> subscriber = attached.get(30, TimeUnit.SECONDS);
		if (completed) {
			this.socket.send(completeMessage("1"));
		}
		this.socket.settle();
		final AtomicBoolean cancelled = new AtomicBoolean();
		final AtomicLong requested = new AtomicLong();
		this.socket.runOnEventLoop(() -> subscriber.onSubscribe(new Subscription() {
			@Override
			public void request(long n) {
				assertFalse(AbstractTransportWsHandlerTest.this.socket.isEventLoopThread(Thread.currentThread()));
				requested.addAndGet(n);
			}

			@Override
			public void cancel() {
				cancelled.set(true);
			}
		}));
		this.socket.assertSilence();
		assertEquals(completed, cancelled.get());
		assertEquals(completed ? 0 : WebSocketHandler.SUBSCRIPTION_WINDOW, requested.get());
	}

	/**
	 * Checks the protocol's error and id reuse when the publisher throws while attaching.
	 *
	 * @param sendSubscription whether the publisher supplied a subscription first
	 * @throws Exception when the client cannot exchange frames
	 */
	@ParameterizedTest(name = "onSubscribe sent={0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("A publisher that throws from subscribe releases the operation id")
	void shouldReleaseIdWhenPublisherThrowsFromSubscribe(boolean sendSubscription) throws Exception {
		final RuntimeException failure = new EvitaInvalidUsageException("subscribe-failure");
		final RuntimeException cancellationFailure = new IllegalStateException("cancel-failure");
		final AtomicBoolean first = new AtomicBoolean(true);
		final AtomicBoolean cancelled = new AtomicBoolean();
		final AtomicLong requested = new AtomicLong();
		final AtomicBoolean requestedAfterCancel = new AtomicBoolean();
		final Publisher<Object> publisher = target -> {
			if (first.getAndSet(false)) {
				if (sendSubscription) {
					target.onSubscribe(new Subscription() {
						/**
						 * Records any demand beyond the initial request made during registration.
						 *
						 * @param n the number of events requested
						 */
						@Override
						public void request(long n) {
							if (cancelled.get()) {
								requestedAfterCancel.set(true);
							}
							requested.addAndGet(n);
						}

						/** Records cancellation of the failed operation. */
						@Override
						public void cancel() {
							cancelled.set(true);
							throw cancellationFailure;
						}
					});
				}
				throw failure;
			}
			StreamMessage.of(event(42)).subscribe(target);
		};
		reopenSocketWithFrameBudget(createHandler(publisher), Long.MAX_VALUE);
		try (final LoggedEvents events = new LoggedEvents(getClass().getPackageName())) {
			this.socket.send(subscribeMessage("1"));
			// Ping also makes a missing error observable without waiting for a read timeout.
			this.socket.settle();
			this.socket.send("{\"type\":\"ping\"}");
			assertTrue(assertError(this.socket.nextMessage(), "1").contains("subscribe-failure"));
			assertEquals("pong", this.socket.nextMessage().path("type").asText());
			assertEquals(List.of(Level.DEBUG), events.levelsFor(failure));
			assertEquals(sendSubscription, cancelled.get());
			if (sendSubscription) {
				assertEquals(List.of(cancellationFailure), List.of(failure.getSuppressed()));
			}
			assertEquals(sendSubscription ? WebSocketHandler.SUBSCRIPTION_WINDOW : 0, requested.get());
			assertFalse(requestedAfterCancel.get());
			this.socket.send(subscribeMessage("1"));
			assertNext(this.socket.nextMessage(), "1", 42);
		}
	}

	/**
	 * Opens a fresh socket and acknowledges its connection within the given frame budget.
	 *
	 * @param handler the handler to serve the new socket
	 * @param budget maximum frames the client accepts initially
	 * @throws Exception when the socket cannot be opened
	 */
	protected final void reopenSocketWithFrameBudget(@Nonnull WebSocketHandler handler, long budget) throws Exception {
		this.socket.close();
		this.socket = new WebSocketConversation(handler, getSubprotocol(), budget);
		initialiseConnection();
	}

	/**
	 * Starts an operation on a fresh socket whose budget is exhausted by the connection acknowledgement.
	 *
	 * @param id the operation id
	 * @return the active subscription
	 * @throws Exception when the operation cannot start
	 */
	@Nonnull
	private ManualSubscription subscribeOnBudgetedSocket(@Nonnull String id) throws Exception {
		reopenSocketWithFrameBudget(createHandler(this.publisher), 1);
		final ManualSubscription source = subscribe(id);
		this.socket.settle();
		return source;
	}

	/**
	 * Captures protocol log events for the lifetime of a test assertion.
	 */
	protected static final class LoggedEvents implements AutoCloseable {
		private final Logger logger;
		private final Level previousLevel;
		private final ListAppender<ILoggingEvent> events = new ListAppender<>();

		/**
		 * Attaches an appender at debug level to the selected logger.
		 *
		 * @param loggerName the logger to capture
		 */
		public LoggedEvents(@Nonnull String loggerName) {
			this.logger = (Logger) LoggerFactory.getLogger(loggerName);
			this.previousLevel = this.logger.getLevel();
			this.events.start();
			this.logger.setLevel(Level.DEBUG);
			this.logger.addAppender(this.events);
		}

		/**
		 * Returns every level at which the given failure was logged.
		 *
		 * @param failure the failure whose events to collect
		 * @return matching levels in logging order
		 */
		@Nonnull
		public List<Level> levelsFor(@Nonnull Throwable failure) {
			return snapshot().stream()
				.filter(event -> event.getThrowableProxy() instanceof ThrowableProxy proxy &&
					proxy.getThrowable() == failure)
				.map(ILoggingEvent::getLevel)
				.toList();
		}

		/**
		 * Returns the exceptions recorded by the logger.
		 *
		 * @return logged exceptions in logging order
		 */
		@Nonnull
		public List<Throwable> failures() {
			return snapshot().stream()
				.map(ILoggingEvent::getThrowableProxy)
				.filter(ThrowableProxy.class::isInstance)
				.map(ThrowableProxy.class::cast)
				.map(ThrowableProxy::getThrowable)
				.toList();
		}

		/**
		 * Returns the events that require operator attention.
		 *
		 * @return events logged at warning level or above
		 */
		@Nonnull
		public List<ILoggingEvent> warningsAndErrors() {
			return snapshot().stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).toList();
		}

		/**
		 * Copies the recorded events. The appender adds events of other threads under its own lock.
		 *
		 * @return the events recorded so far
		 */
		@Nonnull
		private List<ILoggingEvent> snapshot() {
			synchronized (this.events) {
				return List.copyOf(this.events.list);
			}
		}

		/** Restores the logger and detaches the appender. */
		@Override
		public void close() {
			this.logger.detachAppender(this.events);
			this.logger.setLevel(this.previousLevel);
			this.events.stop();
		}
	}

	/**
	 * Creates the tested handler.
	 *
	 * @param publisher source of events every operation subscribes to
	 * @return the handler
	 */
	@Nonnull
	protected abstract WebSocketHandler createHandler(@Nonnull Publisher<Object> publisher);

	/**
	 * Returns the name of the subprotocol the tested handler speaks.
	 *
	 * @return the name
	 */
	@Nonnull
	protected abstract String getSubprotocol();

	/**
	 * Creates the message that starts an operation delivering the events of the publisher.
	 *
	 * @param id id of the operation
	 * @return the message
	 */
	@Nonnull
	protected abstract String subscribeMessage(@Nonnull String id);

	/**
	 * Creates an event for the publisher.
	 *
	 * @param value value that identifies the event
	 * @return the event
	 */
	@Nonnull
	protected abstract Object event(int value);

	/**
	 * Returns the value that identifies the event delivered in the payload of a `next` message.
	 *
	 * @param payload the payload
	 * @return the value, a missing node when the payload has a wrong shape
	 */
	@Nonnull
	protected abstract JsonNode getEventValue(@Nonnull JsonNode payload);

	/**
	 * Returns the description of the failure carried by the payload of an `error` message.
	 *
	 * @param payload the payload
	 * @return the description, a missing node when the payload has a wrong shape
	 */
	@Nonnull
	protected abstract JsonNode getErrorDescription(@Nonnull JsonNode payload);

	/**
	 * Initialises the connection.
	 *
	 * @throws Exception when the server does not acknowledge it
	 */
	protected final void initialiseConnection() throws Exception {
		this.socket.send(CONNECTION_INIT);
		assertEquals("connection_ack", this.socket.nextMessage().path("type").asText());
	}

	/**
	 * Starts an operation.
	 *
	 * @param id id of the operation
	 * @return subscription of the operation to the source of events
	 * @throws Exception when the operation does not start
	 */
	@Nonnull
	protected final ManualSubscription subscribe(@Nonnull String id) throws Exception {
		this.socket.send(subscribeMessage(id));
		return this.publisher.awaitSubscription();
	}

	/**
	 * Asserts that an operation with the id can start and delivers events, i.e. that the id is free and the socket is
	 * open.
	 *
	 * @param id id of the operation
	 * @throws Exception when the operation does not start
	 */
	protected final void assertOperationCanStart(@Nonnull String id) throws Exception {
		subscribe(id).emit(event(42));
		assertNext(this.socket.nextMessage(), id, 42);
	}

	/**
	 * Asserts that the message delivers the event.
	 *
	 * @param message       the message
	 * @param expectedId    id of the operation
	 * @param expectedValue value that identifies the event
	 */
	protected final void assertNext(@Nonnull JsonNode message, @Nonnull String expectedId, int expectedValue) {
		assertEquals("next", message.path("type").asText(), () -> "Expected an event, got " + message);
		assertEquals(expectedId, message.path("id").asText());
		assertEquals(expectedValue, getEventValue(message.path("payload")).asInt(), () -> "Wrong event " + message);
	}

	/**
	 * Asserts that the message reports a failure of the operation.
	 *
	 * @param message    the message
	 * @param expectedId id of the operation
	 * @return description of the failure
	 */
	@Nonnull
	protected final String assertError(@Nonnull JsonNode message, @Nonnull String expectedId) {
		assertEquals("error", message.path("type").asText(), () -> "Expected an error, got " + message);
		assertEquals(expectedId, message.path("id").asText());
		final JsonNode description = getErrorDescription(message.path("payload"));
		assertTrue(description.isTextual(), () -> "The error must be described by a text, got " + message);
		return description.asText();
	}

	/**
	 * Creates the message by which the client ends an operation.
	 *
	 * @param id id of the operation
	 * @return the message
	 */
	@Nonnull
	protected static String completeMessage(@Nonnull String id) {
		return "{\"type\":\"complete\",\"id\":\"" + id + "\"}";
	}
}
