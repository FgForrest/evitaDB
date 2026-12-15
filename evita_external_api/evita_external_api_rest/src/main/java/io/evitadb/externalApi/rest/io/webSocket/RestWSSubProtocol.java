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

package io.evitadb.externalApi.rest.io.webSocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.linecorp.armeria.common.websocket.WebSocketCloseStatus;
import com.linecorp.armeria.common.websocket.WebSocketWriter;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.evitadb.exception.EvitaError;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.externalApi.http.EventLoopSubscriber;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.rest.io.RestHandlingContext;
import io.evitadb.utils.ExceptionUtils;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static io.evitadb.externalApi.http.WebSocketHandler.privateUseCloseStatus;

/**
 * Handles the REST-over-WebSocket protocol (`rest-transport-ws`), derived from GraphQL over WebSocket.
 * A socket can carry multiple subscriptions.
 *
 * Note: Inspired by Armeria's GraphQL WebSocket implementation
 */
@Slf4j
class RestWSSubProtocol<CTX extends RestHandlingContext> {

    private final HashMap<String, ExecutionResultSubscriber> graphqlSubscriptions = new HashMap<>();

	/** Public fallback that keeps internal failure details on the server. */
	private static final String UNEXPECTED_ERROR_MESSAGE =
		"Unexpected internal Evita " + RestProvider.CODE + " error occurred.";

    private static final TypeReference<Map<String, Object>> JSON_MAP = new TypeReference<>() {};

    private boolean connectionInitiated;

    private final ServiceRequestContext serviceContext;
	private final CTX restHandlingContext;
    private final RestWebSocketExecutor<CTX, ?> restWebSocketExecutor;

    public RestWSSubProtocol(
        @Nonnull ServiceRequestContext serviceContext,
		@Nonnull CTX restHandlingContext,
        @Nonnull RestWebSocketExecutor<CTX, ?> restWebSocketExecutor
    ) {
        this.serviceContext = serviceContext;
		this.restHandlingContext = restHandlingContext;
        this.restWebSocketExecutor = restWebSocketExecutor;
    }

    /**
	 * Cancels active REST operations and closes the socket when a binary frame arrives.
     */
    public void handleBinary(WebSocketWriter out) {
		cancel();
        out.close(WebSocketCloseStatus.INVALID_MESSAGE_TYPE, "Binary frames are not supported");
    }

    /**
	 * Processes a text event and writes any response to `out`.
     */
    public void handleText(String event, WebSocketWriter out) {
        if (!out.isOpen()) {
            return;
        }

        try {
            final Map<String, Object> eventMap = parseJsonString(event, JSON_MAP);
            final String type = toStringFromJson(eventMap.get("type"));
            if (type == null) {
                throw new RestWebSocketCloseException(4400, "type is required");
            }
            final String id;

            switch (type) {
                case "connection_init":
                    if (this.connectionInitiated) {
                        // Already initiated, that's an error
						throw new RestWebSocketCloseException(4429, "Too many initialisation requests");
                    }
	                this.connectionInitiated = true;
                    writeConnectionAck(out);
                    break;
                case "ping":
                    writePong(out);
                    break;
                case "pong":
                    break;
                case "subscribe":
                    ensureInitiated();
                    id = toStringFromJson(eventMap.get("id"));
                    if (id == null) {
                        throw new RestWebSocketCloseException(4400, "id is required");
                    }
                    final Map<String, Object> payload = toMapFromJson(eventMap.get("payload"));
					if (this.graphqlSubscriptions.containsKey(id)) {
						throw new RestWebSocketCloseException(4409, "Subscriber for " + id + " already exists");
					}

					try {
						handleExecutionResult(out, id, this.restWebSocketExecutor.subscribe(payload));
					} catch (Throwable e) {
						writeError(out, id, e);
					}
                    break;
                case "complete":
                    ensureInitiated();
                    // Read id and remove that subscription
                    id = toStringFromJson(eventMap.get("id"));
                    if (id == null) {
                        throw new RestWebSocketCloseException(4400, "id is required");
                    }
                    final ExecutionResultSubscriber s = this.graphqlSubscriptions.remove(id);
                    if (s != null) {
                        s.setCompleted();
                    }
                    return;
                default:
					throw new RestWebSocketCloseException(4400, "Unknown event type: " + type);
            }
        } catch (RestWebSocketCloseException e) {
            log.debug("Error while handling event", e);
			cancel();
            out.close(e.getWebSocketCloseStatus());
        } catch (Exception e) {
			log.error("Error while handling event", e);
			cancel();
			out.close(WebSocketCloseStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_ERROR_MESSAGE);
        }
    }

	/**
	 * Registers the operation before attaching to a publisher that may finish immediately.
	 *
	 * @param out the client's socket
	 * @param id the operation id
	 * @param publisher the source of events
	 */
	private void handleExecutionResult(
		@Nonnull WebSocketWriter out, @Nonnull String id, @Nonnull Publisher<?> publisher
	) {
        final ExecutionResultSubscriber executionResultSubscriber =
                new ExecutionResultSubscriber(id, new RestSubProtocol() {
                    boolean completed;

                    @Override
                    public void sendResult(@Nonnull String operationId, @Nonnull Object executionResult)
                            throws JsonProcessingException {
                        writeNext(out, operationId, executionResult);
                    }

                    @Override
                    public void completeWithError(Throwable cause) {
                        if (this.completed) {
                            return;
                        }
	                    this.completed = true;
                        writeError(out, id, cause);
	                    RestWSSubProtocol.this.graphqlSubscriptions.remove(id);
                    }

                    @Override
                    public void complete() {
                        if (this.completed) {
                            return;
                        }
	                    this.completed = true;
                        writeComplete(out, id);
	                    RestWSSubProtocol.this.graphqlSubscriptions.remove(id);
                    }
				}, out, this.serviceContext.eventLoop());

		this.graphqlSubscriptions.put(id, executionResultSubscriber);
		try {
			publisher.subscribe(new EventLoopSubscriber<>(executionResultSubscriber, this.serviceContext.eventLoop()));
		} catch (Throwable failure) {
			this.graphqlSubscriptions.remove(id);
			executionResultSubscriber.setCompleted();
			writeError(out, id, failure);
		}
    }

    void cancel() {
        for (ExecutionResultSubscriber subscriber : this.graphqlSubscriptions.values()) {
            subscriber.setCompleted();
        }
	    this.graphqlSubscriptions.clear();
    }

    private void ensureInitiated() throws Exception {
        if (!this.connectionInitiated) {
            // ConnectionAck not sent yet. Must be closed with 4401 Unauthorized.
            throw new RestWebSocketCloseException(4401, "Unauthorized");
        }
    }

    private String serializeToJson(Object object) throws JsonProcessingException {
        return this.restHandlingContext.getObjectMapper().writer().writeValueAsString(object);
    }

    @Nullable
    private static String toStringFromJson(@Nullable Object value) throws RestWebSocketCloseException {
        if (value == null) {
            return null;
        }

        if (value instanceof String) {
            return (String) value;
        } else {
            throw new RestWebSocketCloseException(4400, "Expected string value");
        }
    }

    /**
     * This only works reliably if maybeMap is from Json, as maps(objects) in Json
     * can only have string keys.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMapFromJson(@Nullable Object maybeMap)
            throws RestWebSocketCloseException {
        if (maybeMap == null) {
            return Map.of();
        }

        if (maybeMap instanceof final Map<?, ?> map) {
	        if (map.isEmpty()) {
                return Map.of();
            }
            return Collections.unmodifiableMap((Map<String, Object>) maybeMap);
        } else {
            throw new RestWebSocketCloseException(4400, "Expected map value");
        }
    }

    private <T> T parseJsonString(String content, TypeReference<T> typeReference)
            throws RestWebSocketCloseException {
        try {
			final T value = this.restHandlingContext.getObjectMapper().readValue(content, typeReference);
			if (value == null) {
				// the literal `null` is a valid JSON, but not a message
				throw new RestWebSocketCloseException(4400, "Invalid message");
			}
			return value;
        } catch (JsonProcessingException e) {
            throw new RestWebSocketCloseException(4400, "Invalid JSON");
        }
    }

    private static void writePong(WebSocketWriter out) {
        out.tryWrite("{\"type\":\"pong\"}");
    }

    private static void writeConnectionAck(WebSocketWriter out) {
        out.tryWrite("{\"type\":\"connection_ack\"}");
    }

    private void writeNext(WebSocketWriter out, String operationId, Object executionResult)
            throws JsonProcessingException {
        final Map<String, Object> payload = new HashMap<>();
		payload.put("error", null);
        payload.put("data", this.restHandlingContext.getObjectMapper().convertValue(executionResult, Map.class));

        final Map<String, Object> response = Map.of(
            "id", operationId,
            "type", "next",
            "payload", payload
        );
        final String event = serializeToJson(response);
        log.trace("NEXT: {}", event);
        out.tryWrite(event);
    }

	/**
	 * Logs the cause and sends the public evitaDB error message or a generic failure to the client.
	 *
	 * @param out the client socket
	 * @param operationId the operation that failed
	 * @param t the failure to report
	 */
	private void writeError(WebSocketWriter out, String operationId, Throwable t) {
		final Throwable cause = ExceptionUtils.unwrapCompletionWrappers(t);
		final String message;
		if (cause instanceof EvitaError evitaError) {
			if (cause instanceof EvitaInternalError) {
				log.error("Error handling subscription", cause);
			} else {
				log.debug("Error handling subscription", cause);
			}
			message = evitaError.getPublicMessage();
		} else {
			log.error("Unexpected failure handling subscription", cause);
			message = UNEXPECTED_ERROR_MESSAGE;
		}
        final Map<String, Object> errorResponse = Map.of(
                "type", "error",
                "id", operationId,
                "payload", Map.of(
					"error", Map.of(
						"message", new RestExecutionError(message).message()
					)
                ));
        try {
            final String event = serializeToJson(errorResponse);
            log.trace("ERROR: {}", event);
            out.tryWrite(event);
        } catch (JsonProcessingException e) {
			log.error("Error serializing error event", e);
			out.close(WebSocketCloseStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_ERROR_MESSAGE);
        }
    }

    private void writeComplete(WebSocketWriter out, String operationId) {
        try {
            final String json = serializeToJson(Map.of("type", "complete", "id", operationId));
            out.tryWrite(json);
        } catch (JsonProcessingException e) {
			log.error("Unexpected exception while serializing complete event. operationId: {}",
                        operationId, e);
			out.close(WebSocketCloseStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_ERROR_MESSAGE);
        }
    }

    private static final class RestWebSocketCloseException extends Exception {
        private static final long serialVersionUID = 1196626539261081709L;

        private final WebSocketCloseStatus webSocketCloseStatus;

        RestWebSocketCloseException(int code, String reason) {
	        this.webSocketCloseStatus = privateUseCloseStatus(code, reason);
        }

        WebSocketCloseStatus getWebSocketCloseStatus() {
            return this.webSocketCloseStatus;
        }

        @Override
        public Throwable fillInStackTrace() {
            return this;
        }
    }
}
