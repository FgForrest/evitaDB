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

package io.evitadb.externalApi.rest.io.webSocket;

import ch.qos.logback.classic.Level;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.api.configuration.ChangeDataCaptureOptions;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCapture;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureCriteria;
import io.evitadb.api.requestResponse.cdc.ChangeSystemCaptureRequest;
import io.evitadb.api.requestResponse.cdc.HostSystemEvent.CatalogSchemaUpdated;
import io.evitadb.api.requestResponse.cdc.SystemCaptureArea;
import io.evitadb.core.Evita;
import io.evitadb.core.cdc.SystemChangeObserver;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.graphql.io.webSocket.AbstractTransportWsHandlerTest;
import io.evitadb.externalApi.http.WebSocketHandler;
import io.evitadb.externalApi.rest.api.catalog.cdcApi.resolver.endpoint.ChangeCatalogCaptureStreamHandler;
import io.evitadb.externalApi.rest.api.catalog.resolver.endpoint.CatalogRestHandlingContext;
import io.evitadb.externalApi.rest.api.system.resolver.endpoint.ChangeSystemCaptureStreamHandler;
import io.evitadb.externalApi.rest.api.system.resolver.endpoint.SystemRestHandlingContext;
import io.evitadb.externalApi.rest.exception.RestInvalidArgumentException;
import io.evitadb.externalApi.rest.io.RestHandlingContext;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.reactivestreams.FlowAdapters;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.REST;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the `rest-transport-ws` subprotocol: the rules shared with GraphQL and those of the REST payloads.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(REST)
@DisplayName("REST change capture over WebSocket")
@TestInstance(Lifecycle.PER_CLASS)
class RestWebSocketHandlerTest extends AbstractTransportWsHandlerTest {
	private static final String CAPTURE_INPUT_CATALOG = "captureInput";

	/** Isolated storage of the engine. */
	private TestPaths paths;
	/** Engine used by the REST handling context and capture endpoints. */
	private Evita evita;
	private final AtomicReference<Thread> subscribeThread = new AtomicReference<>();

	/** Starts the engine. */
	@BeforeAll
	void startEngine() {
		this.paths = createTestPaths("RestWebSocketHandlerTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(CAPTURE_INPUT_CATALOG).updateViaNewSession(this.evita);
	}

	/** Stops the engine and removes its storage. */
	@AfterAll
	void stopEngine() {
		try {
			if (this.evita != null) {
				this.evita.close();
			}
		} finally {
			cleanupTestPaths(this.paths);
		}
	}

	@Test
	@DisplayName("An invalid payload is refused with an error, the socket and the id stay usable")
	void shouldSendErrorAndKeepSocketOpenWhenPayloadIsInvalid() throws Exception {
		initialiseConnection();
		this.socket.send("{\"type\":\"subscribe\",\"id\":\"1\",\"payload\":{\"offset\":\"abc\"}}");

		assertEquals("Invalid value of field `offset`.", assertError(this.socket.nextMessage(), "1"));
		assertOperationCanStart("1");
	}

	/** Checks a root-level conversion failure where Jackson cannot identify a field. */
	@Test
	@DisplayName("A conversion failure without a JSON path keeps diagnostics in the exception cause")
	void shouldKeepCauseWhenPayloadHasNoFieldPath() {
		final RestHandlingContext context = new RestHandlingContext(
			new ObjectMapper(), this.evita, new HeaderOptions(), new OpenAPI(), Map.of(), new Operation(), false
		);
		final ManualExecutor executor = new ManualExecutor(context, this.publisher, this.subscribeThread);
		final RestInvalidArgumentException error = assertThrows(
			RestInvalidArgumentException.class,
			() -> executor.parsePayload(Map.of("offset", 1), Integer.class)
		);
		assertEquals("Invalid subscription payload.", error.getPublicMessage());
		assertInstanceOf(IllegalArgumentException.class, error.getCause());
	}

	@Test
	@DisplayName("A request failing without a message is refused with an error, the socket and the id stay usable")
	void shouldSendErrorAndKeepSocketOpenWhenSubscribingFailsWithoutMessage() throws Exception {
		initialiseConnection();
		this.socket.send("{\"type\":\"subscribe\",\"id\":\"1\",\"payload\":{\"offset\":-1}}");

		assertFalse(assertError(this.socket.nextMessage(), "1").isBlank(), "The error must say something");
		assertOperationCanStart("1");
	}

	/** Verifies the JSON shape of a successful result. */
	@Test
	@DisplayName("A successful result carries data and an explicit null error")
	void shouldIncludeNullErrorWhenEventIsDelivered() throws Exception {
		initialiseConnection();
		subscribe("1").emit(event(42));

		final JsonNode result = this.socket.nextMessage();
		assertNext(result, "1", 42);
		assertTrue(result.path("payload").path("error").isNull());
	}

	@Test
	@DisplayName("Two subscribe messages with one id sent at once close the socket with 4409")
	void shouldCloseSocketWhenIdIsUsedTwiceAtOnce() throws Exception {
		initialiseConnection();
		this.socket.send(subscribeMessage("1"), subscribeMessage("1"));
		this.socket.close();

		assertEquals(0, this.publisher.countRunning(), "No operation may outlive the socket");
		this.socket.awaitClose(4409);
	}

	@Test
	@DisplayName("An operation completed right after it was requested does not run")
	void shouldNotRunOperationWhenClientCompletesItAtOnce() throws Exception {
		initialiseConnection();
		this.socket.send(subscribeMessage("1"), completeMessage("1"));

		this.socket.assertSilence();
		assertEquals(0, this.publisher.countRunning(), "The client has stopped listening");
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("An operation requested right before the connection is lost does not run")
	void shouldNotRunOperationWhenConnectionIsLostAtOnce() throws Exception {
		initialiseConnection();
		this.socket.sendAndDisconnect(subscribeMessage("1"));

		assertEquals(0, this.publisher.countRunning(), "No operation may outlive the socket");
	}

	/** Verifies that incoming frames and operation state use the same event loop. */
	@Test
	@DisplayName("The REST operation starts on the socket event loop")
	void shouldStartRestOperationOnSocketEventLoopWhenSubscribed() throws Exception {
		initialiseConnection();
		subscribe("1");

		assertTrue(this.socket.isEventLoopThread(this.subscribeThread.get()));
	}

	/**
	 * Publishes one live capture at activation and two more while the socket loop is busy.
	 *
	 * @throws Exception when the client cannot exchange frames or the CDC executor fails
	 */
	@Test
	@DisplayName("A live host event burst reaches a subscriber while its socket is busy")
	void shouldDeliverBothHostEventsWhenSocketLoopIsBusy() throws Exception {
		try (
			final ExecutorService cdcExecutor = Executors.newSingleThreadExecutor(
				Thread.ofPlatform().daemon().factory()
			);
			final SystemChangeObserver observer = new SystemChangeObserver(
				this.evita, ChangeDataCaptureOptions.builder().build(), cdcExecutor, this.evita.getServiceExecutor()
			);
			final ChangeCapturePublisher<ChangeSystemCapture> source = observer.registerObserver(
				new ChangeSystemCaptureRequest(
					null, null,
					new ChangeSystemCaptureCriteria[]{new ChangeSystemCaptureCriteria(SystemCaptureArea.HOST)},
					ChangeCaptureContent.BODY
				)
			)
		) {
			final Publisher<Object> events = FlowAdapters.toProcessor(new DtoConvertingStreamProcessor<>(
				source, capture -> event(((CatalogSchemaUpdated) capture.body()).newSchemaVersion())
			));
			final Publisher<Object> immediate = subscriber -> {
				events.subscribe(subscriber);
				// No socket-loop barrier here. A live-only event can arrive as soon as CDC has activated the source.
				final long version = this.evita.getEngineState().version();
				observer.processHostEvent(new CatalogSchemaUpdated("catalog", 1, version));
				assertDoesNotThrow(() -> cdcExecutor.submit(() -> {}).get(30, TimeUnit.SECONDS));
			};
			reopenSocketWithFrameBudget(createRestHandler(immediate), Long.MAX_VALUE);
			this.socket.send(subscribeMessage("1"));
			this.socket.settle();
			this.socket.send("{\"type\":\"ping\"}");
			assertNext(this.socket.nextMessage(), "1", 1);
			assertEquals("pong", this.socket.nextMessage().path("type").asText());

			this.socket.runOnEventLoop(() -> {
				final long version = this.evita.getEngineState().version();
				observer.processHostEvent(new CatalogSchemaUpdated("catalog", 2, version));
				observer.processHostEvent(new CatalogSchemaUpdated("catalog", 3, version));
				// Both deliveries run before the socket loop can turn either event into a frame.
				assertDoesNotThrow(() -> cdcExecutor.submit(() -> {}).get(30, TimeUnit.SECONDS));
			});

			assertNext(this.socket.nextMessage(), "1", 2);
			assertNext(this.socket.nextMessage(), "1", 3);
			this.socket.close();
		}
	}

	/** Exercises malformed requests against the catalog and system capture endpoints. */
	@Nested
	@Tag(REST)
	@Tag(CDC)
	@DisplayName("REST capture request input")
	class CaptureRequestInput {

		/**
		 * Verifies that a malformed field is reported as an invalid REST argument.
		 *
		 * @param stream the capture endpoint to call
		 * @param field the invalid field
		 * @param payload the request to send
		 * @throws Exception when the client cannot exchange frames
		 */
		@ParameterizedTest(name = "{0} stream, invalid {1}")
		@CsvSource(delimiter = '|', value = {
			"system | sinceVersion | {\"sinceVersion\":\"abc\"}",
			"system | sinceVersion | {\"sinceVersion\":\"9223372036854775808\"}",
			"system | criteria | {\"criteria\":[null]}",
			"system | sinceIndex | {\"sinceIndex\":\"abc\"}",
			"system | criteria[0].area | {\"criteria\":[{\"area\":\"UNKNOWN\"}]}",
			"system | content | {\"content\":\"UNKNOWN\"}",
			"catalog | sinceVersion | {\"sinceVersion\":\"abc\"}",
			"catalog | sinceVersion | {\"sinceVersion\":\"9223372036854775808\"}",
			"catalog | criteria | {\"criteria\":[null]}",
			"catalog | sinceIndex | {\"sinceIndex\":\"abc\"}",
			"catalog | criteria[0].area | {\"criteria\":[{\"area\":\"UNKNOWN\"}]}",
			"catalog | content | {\"content\":\"UNKNOWN\"}",
			"catalog | catalogId | {\"catalogId\":\"abc\"}",
			"catalog | operation | {\"criteria\":[{\"site\":{\"type\":\"DATA\",\"operation\":[\"UNKNOWN\"]}}]}",
			"catalog | operation | {\"criteria\":[{\"site\":{\"type\":\"DATA\",\"operation\":[\"UPSERT\",null]}}]}",
			"catalog | operation | {\"criteria\":[{\"site\":{\"type\":\"SCHEMA\",\"operation\":[\"UPSERT\",null]}}]}",
			"catalog | containerType | {\"criteria\":[{\"site\":{\"type\":\"DATA\"," +
				"\"containerType\":[\"ENTITY\",null]}}]}",
			"catalog | containerType | {\"criteria\":[{\"site\":{\"type\":\"SCHEMA\"," +
				"\"containerType\":[\"ENTITY\",null]}}]}",
			"catalog | containerName | {\"criteria\":[{\"site\":{\"type\":\"DATA\",\"containerName\":[null]}}]}",
			"catalog | site | {\"criteria\":[{\"site\":{\"type\":\"UNKNOWN\"}}]}",
			"catalog | site | {\"criteria\":[{\"area\":\"DATA\",\"site\":{\"type\":\"SCHEMA\"}}]}",
			"catalog | site | {\"criteria\":[{\"area\":\"SCHEMA\"}]}"
		})
		@DisplayName("An invalid capture request identifies the field without warning or error logs")
		void shouldReportInvalidFieldWhenCaptureRequestIsMalformed(
			@Nonnull String stream, @Nonnull String field, @Nonnull String payload
		) throws Exception {
			final RestWebSocketHandlerTest test = RestWebSocketHandlerTest.this;
			final ObjectMapper mapper = new ObjectMapper();
			final HeaderOptions headers = new HeaderOptions();
			final OpenAPI openAPI = new OpenAPI();
			final Operation operation = new Operation();
			final WebSocketHandler handler;
			if ("catalog".equals(stream)) {
				handler = new ChangeCatalogCaptureStreamHandler(new CatalogRestHandlingContext(
					mapper, test.evita, headers,
					test.evita.getCatalogInstanceOrThrowException(CAPTURE_INPUT_CATALOG).getSchema(),
					openAPI, Map.of(), operation, false
				));
			} else {
				handler = new ChangeSystemCaptureStreamHandler(new SystemRestHandlingContext(
					mapper, test.evita, headers, openAPI, Map.of(), operation, false
				));
			}

			reopenSocketWithFrameBudget(handler, Long.MAX_VALUE);
			try (final LoggedEvents events = new LoggedEvents(RestWebSocketHandlerTest.class.getPackageName())) {
				test.socket.send("{\"type\":\"subscribe\",\"id\":\"1\",\"payload\":" + payload + "}");
				final String message = assertError(test.socket.nextMessage(), "1");
				assertTrue(message.contains(field), () -> "Expected an error naming " + field + ", got " + message);
				assertFalse(message.contains("io.evitadb."), message);
				assertFalse(message.contains("java."), message);
				assertFalse(message.contains("UNKNOWN"), message);
				// other test classes use the same logger at the same time, so only the failure of this request counts
				final List<Throwable> failures = events.failures().stream()
					.filter(it -> it instanceof RestInvalidArgumentException failure &&
						message.equals(failure.getPublicMessage()))
					.toList();
				assertEquals(1, failures.size(), () -> "Expected the failure once, got " + events.failures());
				assertEquals(List.of(Level.DEBUG), events.levelsFor(failures.getFirst()));
			}
		}
	}

	@Nonnull
	@Override
	protected WebSocketHandler createHandler(@Nonnull Publisher<Object> publisher) {
		return createRestHandler(publisher);
	}

	/**
	 * Creates a REST socket endpoint for the given source.
	 *
	 * @param publisher the source of events
	 * @return the REST WebSocket handler
	 */
	@Nonnull
	private WebSocketHandler createRestHandler(@Nonnull Publisher<Object> publisher) {
		final RestHandlingContext context = new RestHandlingContext(
			new ObjectMapper(), this.evita, new HeaderOptions(), new OpenAPI(), Map.of(), new Operation(), false
		);
		return new RestWebSocketHandler<>(context, new ManualExecutor(context, publisher, this.subscribeThread));
	}

	@Nonnull
	@Override
	protected String getSubprotocol() {
		return "rest-transport-ws";
	}

	@Nonnull
	@Override
	protected String subscribeMessage(@Nonnull String id) {
		return "{\"type\":\"subscribe\",\"id\":\"" + id + "\",\"payload\":{\"offset\":0}}";
	}

	@Nonnull
	@Override
	protected Object event(int value) {
		return Map.of("value", value);
	}

	@Nonnull
	@Override
	protected JsonNode getEventValue(@Nonnull JsonNode payload) {
		return payload.path("data").path("value");
	}

	@Nonnull
	@Override
	protected JsonNode getErrorDescription(@Nonnull JsonNode payload) {
		return payload.path("error").path("message");
	}

	/**
	 * Payload of the tested endpoint.
	 *
	 * @param offset a negative one makes the request fail without any message
	 */
	private record ManualRequest(@Nullable Integer offset) {
	}

	/**
	 * Endpoint that delivers the events of the test.
	 */
	private static final class ManualExecutor extends RestWebSocketExecutor<RestHandlingContext, ManualRequest> {
		/** Source of the events. */
		private final Publisher<Object> publisher;
		private final AtomicReference<Thread> subscribeThread;

		/**
		 * Creates the endpoint.
		 *
		 * @param context   handling context of the endpoint
		 * @param publisher source of the events
		 * @param subscribeThread records the thread that processes the subscribe payload
		 */
		private ManualExecutor(
			@Nonnull RestHandlingContext context,
			@Nonnull Publisher<Object> publisher,
			@Nonnull AtomicReference<Thread> subscribeThread
		) {
			super(context);
			this.publisher = publisher;
			this.subscribeThread = subscribeThread;
		}

		@Nonnull
		@Override
		protected Publisher<Object> doSubscribe(@Nullable ManualRequest payload) {
			this.subscribeThread.set(Thread.currentThread());
			if (payload != null && payload.offset() != null && payload.offset() < 0) {
				throw new NullPointerException();
			}
			return this.publisher;
		}

		@Nonnull
		@Override
		protected Class<ManualRequest> getPayloadType() {
			return ManualRequest.class;
		}
	}
}
