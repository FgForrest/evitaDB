/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025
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

import com.linecorp.armeria.common.HttpHeaderNames;
import com.linecorp.armeria.common.websocket.WebSocket;
import com.linecorp.armeria.common.websocket.WebSocketCloseStatus;
import com.linecorp.armeria.common.websocket.WebSocketFrame;
import com.linecorp.armeria.common.websocket.WebSocketWriter;
import com.linecorp.armeria.internal.shaded.guava.base.Splitter;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.externalApi.exception.ExternalApiInvalidUsageException;

import javax.annotation.Nonnull;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Handler of incoming routable {@link WebSocket}s.
 *
 * Usually extends an existing {@link com.linecorp.armeria.server.HttpService} with WebSocket capabilities.
 * But can be used as a standalone unit as well.
 *
 * The reason for this is because Armeria's {@link com.linecorp.armeria.server.websocket.WebSocketServiceHandler} doesn't
 * support nesting these handlers into routers.
 *
 * @see WebSocketEnablingService
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2025
 */
public interface WebSocketHandler {

	/** Caps the number of unconsumed events buffered per operation, with room for a burst of live host events. */
	int SUBSCRIPTION_WINDOW = 256;

	/** Legacy constant retained for compatibility. A client must offer the exact subprotocol even if it sends '*'. */
	String SUB_PROTOCOL_WILDCARD = "*";
	Splitter SUBPROTOCOL_SPLITTER = Splitter.on(',').trimResults().omitEmptyStrings();

	/**
	 * Creates a private-use close status, fitting the reason alongside the two-byte code in the 125-byte frame.
	 *
	 * @param code private-use close code
	 * @param reason reason to send to the peer
	 * @return the status with a reason truncated at a UTF-8 character boundary
	 */
	@Nonnull
	static WebSocketCloseStatus privateUseCloseStatus(int code, @Nonnull String reason) {
		final CharBuffer characters = CharBuffer.wrap(reason);
		StandardCharsets.UTF_8.newEncoder()
			.onMalformedInput(CodingErrorAction.REPLACE)
			.encode(characters, ByteBuffer.allocate(123), true);
		return WebSocketCloseStatus.ofPrivateUse(code, reason.substring(0, characters.position()));
	}

	/**
	 * Handles the incoming {@link RoutableWebSocket} and returns {@link WebSocket} created via
	 * {@link WebSocket#streaming()} to send {@link WebSocketFrame}s.
	 */
	@Nonnull
	WebSocket handle(@Nonnull ServiceRequestContext ctx, @Nonnull RoutableWebSocket in);

	/**
	 * Selects the routed endpoint's subprotocol for the upgrade response.
	 *
	 * @param ctx context of the upgrade request
	 * @param subprotocol required subprotocol of this endpoint
	 * @throws ExternalApiInvalidUsageException if the client did not offer the required subprotocol
	 */
	default void negotiateSubprotocol(@Nonnull ServiceRequestContext ctx, @Nonnull String subprotocol) {
		if (!isSubprotocolSupported(ctx, subprotocol)) {
			throw new ExternalApiInvalidUsageException("Expected WebSocket subprotocol `" + subprotocol + "`.");
		}
		ctx.setAdditionalResponseHeader(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL, subprotocol);
	}

	/**
	 * Checks all occurrences of the request header for a case-sensitive match.
	 *
	 * @param ctx context of the upgrade request
	 * @param subprotocol required subprotocol of this endpoint
	 * @return whether the client offered this subprotocol
	 */
	default boolean isSubprotocolSupported(@Nonnull ServiceRequestContext ctx, @Nonnull String subprotocol) {
		return ctx.request().headers().getAll(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL).stream()
			.flatMap(SUBPROTOCOL_SPLITTER::splitToStream)
			.anyMatch(subprotocol::equals);
	}

	/**
	 * Legacy helper for handlers that already opened a socket. Use
	 * {@link #negotiateSubprotocol(ServiceRequestContext, String)} during the upgrade.
	 *
	 * @return a socket closed with a protocol error
	 */
	@Nonnull
	default WebSocket subprotocolNotSupported() {
		return closeWithError(WebSocketCloseStatus.PROTOCOL_ERROR, "Subprotocol not supported.");
	}

	@Nonnull
	default WebSocket closeWithError(@Nonnull WebSocketCloseStatus status, @Nonnull String reasonPhrase) {
		final WebSocketWriter out = WebSocket.streaming();
		out.close(status, reasonPhrase);
		return out;
	}
}
