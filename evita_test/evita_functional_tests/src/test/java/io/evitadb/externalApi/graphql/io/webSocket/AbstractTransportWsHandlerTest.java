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

import com.fasterxml.jackson.databind.JsonNode;
import com.linecorp.armeria.common.websocket.WebSocketCloseStatus;
import com.linecorp.armeria.common.websocket.WebSocketFrame;
import com.linecorp.armeria.common.websocket.WebSocketFrameType;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.graphql.io.webSocket.ManualPublisher.ManualSubscription;
import io.evitadb.externalApi.http.WebSocketHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;

import static io.evitadb.test.TestTags.CDC;
import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.STREAM;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
public abstract class AbstractTransportWsHandlerTest {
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

		this.socket.awaitClose(4429);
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
		subscribe("1").fail(new IllegalStateException("The position is not available."));

		assertEquals("The position is not available.", assertError(this.socket.nextMessage(), "1"));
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

	@Test
	@DisplayName("An internal error reveals only its public message")
	void shouldSendOnlyPublicMessageOfInternalError() throws Exception {
		initialiseConnection();
		subscribe("1").fail(
			new GenericEvitaInternalError("File `/var/lib/evita/catalog.wal` is corrupted.", "The log is corrupted.")
		);

		assertEquals("The log is corrupted.", assertError(this.socket.nextMessage(), "1"));
	}

	@Test
	@DisplayName("Subscribing with a used id closes the socket with 4409")
	void shouldCloseSocketWhenIdIsAlreadyUsed() throws Exception {
		initialiseConnection();
		subscribe("duplicate-id");
		subscribe("other-id");
		this.socket.send(subscribeMessage("duplicate-id"));

		this.socket.awaitClose(4409);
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

	/**
	 * Creates the tested handler.
	 *
	 * @param publisher source of events every operation subscribes to
	 * @return the handler
	 */
	@Nonnull
	protected abstract WebSocketHandler createHandler(@Nonnull ManualPublisher publisher);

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
