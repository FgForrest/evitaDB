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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.armeria.common.stream.StreamMessage;
import graphql.GraphQL;
import graphql.execution.ExecutionId;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import io.evitadb.externalApi.graphql.io.GraphQLInstanceType;
import io.evitadb.externalApi.graphql.io.webSocket.ManualPublisher.ManualSubscription;
import io.evitadb.externalApi.http.WebSocketHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.test.TestTags.GRAPHQL;
import static io.evitadb.test.TestTags.STREAM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the `graphql-transport-ws` subprotocol: the rules shared with REST and those of the GraphQL payloads. The
 * operations are executed by a real GraphQL instance over a minimal schema.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(GRAPHQL)
@DisplayName("GraphQL subscriptions over WebSocket")
class GraphQLWebSocketHandlerTest extends AbstractTransportWsHandlerTest {
	private static final String SCHEMA = """
		type Query { tick: Int }
		type Mutation { change: Int }
		type Subscription { tick(multiplier: Int = 1): Tick }
		type Tick { value: Int, failing: Int }
		""";

	private final AtomicInteger executed = new AtomicInteger();

	/**
	 * Verifies that the selected operation is refused without calling a query or mutation data fetcher.
	 *
	 * @param query the operation document
	 * @param operationName operation selected from the document, if given
	 * @throws Exception when the frames cannot be processed
	 */
	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"{ tick } |",
		"mutation { change } |",
		"subscription A { tick { value } } mutation B { change } | B"
	})
	@DisplayName("A query or mutation is refused before execution and frees its id")
	void shouldRejectOperationWhenItIsNotASubscription(
		@Nonnull String query, @Nullable String operationName
	) throws Exception {
		initialiseConnection();
		final String request = operationName == null
			? subscribeMessage("1", query)
			: "{\"type\":\"subscribe\",\"id\":\"1\",\"payload\":{\"operationName\":\"" +
				operationName + "\",\"query\":\"" + query + "\"}}";
		this.socket.send(request);

		assertError(this.socket.nextMessage(), "1");
		assertEquals(0, this.executed.get());
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("An event that cannot be resolved ends the operation with an error and frees its id")
	void shouldSendErrorAndFreeIdWhenEventCannotBeResolved() throws Exception {
		initialiseConnection();
		this.socket.send(subscribeMessage("1", "subscription { tick { failing } }"));
		final ManualSubscription failing = this.publisher.awaitSubscription();
		failing.emit(event(1));

		assertError(this.socket.nextMessage(), "1");
		this.socket.assertSilence();
		assertEquals(0, this.publisher.countRunning(), "The failed operation must release its source of events");
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("An invalid query is refused with an error, the socket and the id stay usable")
	void shouldSendErrorAndKeepSocketOpenWhenQueryIsInvalid() throws Exception {
		initialiseConnection();
		this.socket.send(subscribeMessage("1", "subscription { unknownField }"));

		assertError(this.socket.nextMessage(), "1");
		assertOperationCanStart("1");
	}

	/** The operation id is reusable when execution throws before returning a future. */
	@Test
	@DisplayName("A synchronous execution failure releases the operation id")
	void shouldReleaseIdWhenExecutionThrows() throws Exception {
		initialiseConnection();
		this.socket.send(subscribeMessage("1", "subscription Failing { tick { value } }"));

		assertError(this.socket.nextMessage(), "1");
		assertOperationCanStart("1");
	}

	@Test
	@DisplayName("The named operation is executed with the variables of the client")
	void shouldExecuteNamedOperationWithVariables() throws Exception {
		initialiseConnection();
		this.socket.send("""
			{"type":"subscribe","id":"1","payload":{
				"query":"subscription A { tick { value } } subscription B($x: Int) { tick(multiplier: $x) { value } }",
				"operationName":"B",
				"variables":{"x":10}
			}}
			""");
		this.publisher.awaitSubscription().emit(event(2));

		assertNext(this.socket.nextMessage(), "1", 20);
	}

	@Test
	@DisplayName("A connection parameter without a value does not break the operations")
	void shouldStartOperationWhenConnectionParameterIsNull() throws Exception {
		this.socket.send("{\"type\":\"connection_init\",\"payload\":{\"token\":null,\"client\":\"shop\"}}");
		assertEquals("connection_ack", this.socket.nextMessage().path("type").asText());

		this.socket.send(subscribeMessage("1"));
		this.socket.settle();
		assertEquals(1, this.publisher.countRunning(), "The operation must start");
	}

	/** Exercises operations that end while their execution result is still pending. */
	@Nested
	@DisplayName("Operations ended before their execution result arrives")
	class PendingOperations {

		/** A pending subscription reserves its id as soon as the server receives it. */
		@Test
		@DisplayName("A duplicate pending id closes the socket and releases all operations")
		void shouldCloseSocketWhenIdIsUsedTwiceAtOnce() throws Exception {
			initialiseConnection();
			subscribe("other");
			final String subscribe = subscribeMessage("1");
			GraphQLWebSocketHandlerTest.this.socket.send(subscribe, subscribe);
			GraphQLWebSocketHandlerTest.this.socket.settle();

			assertEquals(0, GraphQLWebSocketHandlerTest.this.publisher.countRunning());
			GraphQLWebSocketHandlerTest.this.socket.awaitClose(4409);
		}

		/** A completion cancels the pending operation and makes its id reusable. */
		@Test
		@DisplayName("An immediate complete releases the id for another operation")
		void shouldReleaseIdWhenClientCompletesPendingOperation() throws Exception {
			initialiseConnection();
			GraphQLWebSocketHandlerTest.this.socket.send(
				subscribeMessage("1"), "{\"type\":\"complete\",\"id\":\"1\"}"
			);

			GraphQLWebSocketHandlerTest.this.socket.assertSilence();
			assertEquals(0, GraphQLWebSocketHandlerTest.this.publisher.countStarted());
			assertOperationCanStart("1");
		}

		/** The connection can disappear before the pending operation attaches to its publisher. */
		@Test
		@DisplayName("A pending operation stops when the client disconnects")
		void shouldReleasePendingOperationWhenClientDisconnects() throws Exception {
			initialiseConnection();
			GraphQLWebSocketHandlerTest.this.socket.sendAndDisconnect(subscribeMessage("1"));

			assertEquals(0, GraphQLWebSocketHandlerTest.this.publisher.countRunning());
		}

		/** A protocol error releases subscriptions as soon as the server closes its side. */
		@Test
		@DisplayName("A malformed message releases an operation while the client is still connected")
		void shouldReleasePendingOperationWhenProtocolClosesSocket() throws Exception {
			initialiseConnection();
			GraphQLWebSocketHandlerTest.this.socket.send(subscribeMessage("1"), "{");
			GraphQLWebSocketHandlerTest.this.socket.awaitClose(4400);
			GraphQLWebSocketHandlerTest.this.socket.settle();

			assertEquals(0, GraphQLWebSocketHandlerTest.this.publisher.countRunning());
		}
	}

	/** Checks that malformed operation messages close the socket without logging a server failure. */
	@Nested
	@Tag(GRAPHQL)
	@Tag(STREAM)
	@DisplayName("GraphQL WebSocket input")
	class InputMessages {

		/**
		 * Sends a malformed subscribe message after the handshake.
		 *
		 * @param payload the malformed payload
		 * @throws Exception when the client cannot exchange frames
		 */
		@ParameterizedTest
		@ValueSource(strings = {
			"{}",
			"{\"query\":null}",
			"{\"query\":1}",
			"{\"query\":\"subscription { tick { value } }\",\"operationName\":1}",
			"{\"query\":\"subscription { tick { value } }\",\"variables\":[]}"
		})
		@DisplayName("A malformed subscription closes the socket with 4400")
		void shouldCloseSocketWhenSubscribePayloadIsMalformed(@Nonnull String payload) throws Exception {
			initialiseConnection();
			try (final LoggedEvents events = new LoggedEvents(GraphQLWebSocketHandlerTest.class.getPackageName())) {
				final WebSocketConversation conversation = GraphQLWebSocketHandlerTest.this.socket;
				conversation.send("{\"type\":\"subscribe\",\"id\":\"1\",\"payload\":" + payload + "}");
				conversation.awaitClose(4400);
				assertTrue(events.warningsAndErrors().isEmpty());
			}
		}

		/**
		 * Verifies that connection payload entries cannot change GraphQL execution.
		 *
		 * @param key the GraphQL context entry to send in the handshake
		 * @throws Exception when the client cannot exchange frames
		 */
		@ParameterizedTest
		@ValueSource(strings = {"KEEP_SUBSCRIPTION_EVENTS_ORDERED", "graphql.ParseAndValidate.Predicate"})
		@DisplayName("Connection initialization data cannot affect the execution context")
		void shouldRunSubscriptionWhenConnectionPayloadNamesContextKey(@Nonnull String key) throws Exception {
			GraphQLWebSocketHandlerTest.this.socket.close();
			final Publisher<Object> source = StreamMessage.of(event(42));
			final WebSocketConversation conversation =
				new WebSocketConversation(createHandler(source), getSubprotocol());
			GraphQLWebSocketHandlerTest.this.socket = conversation;
			try (final LoggedEvents events = new LoggedEvents(GraphQLWebSocketHandlerTest.class.getPackageName())) {
				conversation.send("{\"type\":\"connection_init\",\"payload\":{\"" + key + "\":\"invalid\"}}");
				assertEquals("connection_ack", conversation.nextMessage().path("type").asText());
				conversation.send(subscribeMessage("1"));
				assertNext(conversation.nextMessage(), "1", 42);
				assertTrue(events.warningsAndErrors().isEmpty());
			}
		}
	}

	@Nonnull
	@Override
	protected WebSocketHandler createHandler(@Nonnull Publisher<Object> publisher) {
		final RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
			.type("Query", type -> type.dataFetcher("tick", environment -> this.executed.incrementAndGet()))
			.type("Mutation", type -> type.dataFetcher("change", environment -> this.executed.incrementAndGet()))
			.type("Subscription", type -> type.dataFetcher("tick", environment -> publisher))
			.type("Tick", type -> type
				.dataFetcher("value", environment -> {
					final Map<String, Integer> tick = environment.getSource();
					final Map<String, Object> arguments =
						environment.getExecutionStepInfo().getParent().getArguments();
					return tick.get("value") * (Integer) arguments.get("multiplier");
				})
				.dataFetcher("failing", environment -> {
					throw new IllegalStateException("The event cannot be resolved.");
				}))
			.build();
		final GraphQL graphQL = GraphQL.newGraphQL(
			new SchemaGenerator().makeExecutableSchema(new SchemaParser().parse(SCHEMA), wiring)
		)
			.executionIdProvider((query, operationName, context) -> {
				if (query.startsWith("subscription Failing")) {
					throw new IllegalStateException("Execution could not start.");
				}
				return ExecutionId.generate();
			})
			.build();
		return new GraphQLWebSocketHandler(
			new AtomicReference<>(graphQL), GraphQLInstanceType.SYSTEM, new ObjectMapper(), null
		);
	}

	@Nonnull
	@Override
	protected String getSubprotocol() {
		return "graphql-transport-ws";
	}

	@Nonnull
	@Override
	protected String subscribeMessage(@Nonnull String id) {
		return subscribeMessage(id, "subscription { tick { value } }");
	}

	@Nonnull
	@Override
	protected Object event(int value) {
		return Map.of("value", value);
	}

	@Nonnull
	@Override
	protected JsonNode getEventValue(@Nonnull JsonNode payload) {
		return payload.path("data").path("tick").path("value");
	}

	@Nonnull
	@Override
	protected JsonNode getErrorDescription(@Nonnull JsonNode payload) {
		return payload.path(0).path("message");
	}

	/**
	 * Creates the message that starts an operation.
	 *
	 * @param id    id of the operation
	 * @param query text of the operation
	 * @return the message
	 */
	@Nonnull
	private static String subscribeMessage(@Nonnull String id, @Nonnull String query) {
		return "{\"type\":\"subscribe\",\"id\":\"" + id + "\",\"payload\":{\"query\":\"" + query + "\"}}";
	}
}
