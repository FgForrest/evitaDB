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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.evitadb.core.Evita;
import io.evitadb.externalApi.configuration.HeaderOptions;
import io.evitadb.externalApi.graphql.io.webSocket.AbstractTransportWsHandlerTest;
import io.evitadb.externalApi.graphql.io.webSocket.ManualPublisher;
import io.evitadb.externalApi.http.WebSocketHandler;
import io.evitadb.externalApi.rest.io.RestHandlingContext;
import io.evitadb.test.EvitaTestSupport;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;

import static io.evitadb.test.TestTags.REST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Verifies the `rest-transport-ws` subprotocol: the rules shared with GraphQL and those of the REST payloads.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(REST)
@DisplayName("REST change capture over WebSocket")
@TestInstance(Lifecycle.PER_CLASS)
class RestWebSocketHandlerTest extends AbstractTransportWsHandlerTest implements EvitaTestSupport {
	/** Isolated storage of the engine. */
	private TestPaths paths;
	/** Engine the handling context of REST requires; the tested operations do not touch it. */
	private Evita evita;

	/** Starts the engine. */
	@BeforeAll
	void startEngine() {
		this.paths = createTestPaths("RestWebSocketHandlerTest");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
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

		assertFalse(assertError(this.socket.nextMessage(), "1").isBlank(), "The client must learn what is wrong");
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("A request failing without a message is refused with an error, the socket and the id stay usable")
	void shouldSendErrorAndKeepSocketOpenWhenSubscribingFailsWithoutMessage() throws Exception {
		initialiseConnection();
		this.socket.send("{\"type\":\"subscribe\",\"id\":\"1\",\"payload\":{\"offset\":-1}}");

		assertFalse(assertError(this.socket.nextMessage(), "1").isBlank(), "The error must say something");
		assertOperationCanStart("1");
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

	@Nonnull
	@Override
	protected WebSocketHandler createHandler(@Nonnull ManualPublisher publisher) {
		final RestHandlingContext context = new RestHandlingContext(
			new ObjectMapper(), this.evita, new HeaderOptions(), new OpenAPI(), Map.of(), new Operation(), false
		);
		return new RestWebSocketHandler<>(context, new ManualExecutor(context, publisher));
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
		private final ManualPublisher publisher;

		/**
		 * Creates the endpoint.
		 *
		 * @param context   handling context of the endpoint
		 * @param publisher source of the events
		 */
		private ManualExecutor(@Nonnull RestHandlingContext context, @Nonnull ManualPublisher publisher) {
			super(context);
			this.publisher = publisher;
		}

		@Nonnull
		@Override
		protected Publisher<Object> doSubscribe(@Nullable ManualRequest payload) {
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
