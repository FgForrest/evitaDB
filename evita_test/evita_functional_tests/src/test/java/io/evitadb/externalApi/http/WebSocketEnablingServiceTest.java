/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026-2025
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

import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.server.Server;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.SECURITY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Exercises the handshake served by {@link WebSocketEnablingService}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Tag(EXTERNAL_API)
@Tag(SECURITY)
@DisplayName("WebSocket upgrade")
public class WebSocketEnablingServiceTest {

	/**
	 * Builds a server with the same upgrade and error handling as the external APIs.
	 *
	 * @param handler endpoint serving the WebSocket
	 * @return the server to start and close in the test
	 */
	@Nonnull
	public static Server createServer(@Nonnull WebSocketHandler handler) {
		return Server.builder().http(0)
			.errorHandler(LoggingServerErrorHandler.INSTANCE)
			.service("/", new WebSocketEnablingService(
				(ctx, request) -> HttpResponse.of(HttpStatus.NOT_FOUND), handler
			))
			.build();
	}

	/** Verifies that the upgrade enforces the socket origin policy. */
	@Nested
	@Tag(EXTERNAL_API)
	@Tag(SECURITY)
	@DisplayName("Origin policy")
	class Origin {
		/**
		 * Verifies the origin check of the WebSocket service shared by GraphQL and REST.
		 *
		 * @throws Exception when the server cannot be started or the matching origin is rejected
		 */
		@Test
		@DisplayName("WebSocket upgrade requires a matching Origin header")
		void shouldRequireMatchingOriginWhenUpgradingToWebSocket() throws Exception {
			try (
				final Server server = createServer((ctx, socket) -> socket.incomingWebSocket());
				final HttpClient client = HttpClient.newHttpClient()
			) {
				server.start().get(30, TimeUnit.SECONDS);
				final String authority = "127.0.0.1:" + server.activeLocalPort();
				final URI url = URI.create("ws://" + authority + "/");
				final WebSocket.Listener listener = new WebSocket.Listener() {};

				final ExecutionException missing = assertThrows(ExecutionException.class, () ->
					client.newWebSocketBuilder().buildAsync(url, listener).get(30, TimeUnit.SECONDS)
				);
				assertEquals(403, assertInstanceOf(WebSocketHandshakeException.class, missing.getCause())
					.getResponse().statusCode());

				final ExecutionException different = assertThrows(ExecutionException.class, () ->
					client.newWebSocketBuilder().header("Origin", "http://example.test")
						.buildAsync(url, listener).get(30, TimeUnit.SECONDS)
				);
				assertEquals(403, assertInstanceOf(WebSocketHandshakeException.class, different.getCause())
					.getResponse().statusCode());

				final WebSocket socket = client.newWebSocketBuilder().header("Origin", "http://" + authority)
					.buildAsync(url, listener).get(30, TimeUnit.SECONDS);
				socket.abort();
			}
		}
	}
}
