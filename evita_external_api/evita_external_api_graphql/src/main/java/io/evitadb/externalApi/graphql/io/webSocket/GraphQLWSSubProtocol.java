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

package io.evitadb.externalApi.graphql.io.webSocket;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linecorp.armeria.common.annotation.Nullable;
import com.linecorp.armeria.common.websocket.WebSocketCloseStatus;
import com.linecorp.armeria.common.websocket.WebSocketWriter;
import com.linecorp.armeria.server.ServiceRequestContext;
import graphql.ErrorClassification;
import graphql.ErrorType;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.execution.UnknownOperationException;
import graphql.execution.preparsed.PreparsedDocumentEntry;
import graphql.execution.preparsed.PreparsedDocumentProvider;
import graphql.language.NodeUtil;
import graphql.language.OperationDefinition;
import graphql.language.SourceLocation;
import io.evitadb.exception.EvitaError;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.graphql.api.catalog.GraphQLContextKey;
import io.evitadb.externalApi.graphql.io.GraphQLInstanceType;
import io.evitadb.externalApi.graphql.metric.event.request.ExecutedEvent;
import io.evitadb.externalApi.http.EventLoopSubscriber;
import io.evitadb.utils.ExceptionUtils;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;

import javax.annotation.Nonnull;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static io.evitadb.externalApi.http.WebSocketHandler.privateUseCloseStatus;
import static java.util.Collections.emptyList;

/**
 * Handles the graphql-ws sub protocol within a web socket.
 * Handles potentially multiple subscriptions through the same web socket.
 *
 * Note: Inspired by Armeria's GraphQL WebSocket implementation
 */
@Slf4j
class GraphQLWSSubProtocol {

	/**
	 * Operations by id, including those awaiting their execution result. Accessed only from the event loop.
	 */
    private final HashMap<String, ExecutionResultSubscriber> graphqlSubscriptions = new HashMap<>();

	/** Public fallback that keeps internal failure details on the server. */
	private static final String UNEXPECTED_ERROR_MESSAGE =
		"Unexpected internal Evita " + GraphQLProvider.CODE + " error occurred.";

    private static final TypeReference<Map<String, Object>> JSON_MAP = new TypeReference<>() {};

    private boolean connectionInitiated;

    @Nonnull private final ServiceRequestContext ctx;
    @Nonnull private final AtomicReference<GraphQL> graphQL;
	@Nonnull private final GraphQLInstanceType instanceType;
    @Nonnull private final ObjectMapper objectMapper;
    @Nonnull private final Map<String, Object> upgradeCtx;

    public GraphQLWSSubProtocol(
        @Nonnull ServiceRequestContext ctx,
        @Nonnull AtomicReference<GraphQL> graphQL,
		@Nonnull GraphQLInstanceType instanceType,
	    @Nonnull ObjectMapper objectMapper
    ) {
        this.ctx = ctx;
        this.graphQL = graphQL;
		this.instanceType = instanceType;
		this.objectMapper = objectMapper;
        this.upgradeCtx = Map.of("com.linecorp.armeria.graphql.context.key", ctx);
    }

    /**
     * Called when a binary frame is received. Binary frames are not supported by the graphql-ws protocol.
     */
    public void handleBinary(WebSocketWriter out) {
		cancel();
        out.close(WebSocketCloseStatus.INVALID_MESSAGE_TYPE, "Binary frames are not supported");
    }

    /**
     * Receives an event and returns a response if one should be sent.
     */
    public void handleText(String event, WebSocketWriter out) {
        if (!out.isOpen()) {
            return;
        }

        try {
            final Map<String, Object> eventMap = parseJsonString(event, JSON_MAP);
            final String type = toStringFromJson(eventMap.get("type"));
            if (type == null) {
                throw new GraphqlWebSocketCloseException(4400, "type is required");
            }
            final String id;

            switch (type) {
                case "connection_init":
                    if (this.connectionInitiated) {
                        // Already initiated, that's an error
						throw new GraphqlWebSocketCloseException(4429, "Too many initialisation requests");
                    }
					// Validate the optional payload without exposing client keys to the execution context.
					toMapFromJson(eventMap.get("payload"));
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
                        throw new GraphqlWebSocketCloseException(4400, "id is required");
                    }
                    final Map<String, Object> payload = toMapFromJson(eventMap.get("payload"));
					if (this.graphqlSubscriptions.containsKey(id)) {
						throw new GraphqlWebSocketCloseException(4409, "Subscriber for " + id + " already exists");
					}

					final String operationName = toStringFromJson(payload.get("operationName"));
					final String query = toStringFromJson(payload.get("query"));
					if (query == null) {
						throw new GraphqlWebSocketCloseException(4400, "query is required");
					}
					final Map<String, Object> variables = toMapFromJson(payload.get("variables"));
					final Map<String, Object> extensions = toMapFromJson(payload.get("extensions"));
					try {
						final ExecutedEvent executedEvent = new ExecutedEvent(this.instanceType);
                        executedEvent.finishInputDeserialization();

                        final ExecutionInput executionInput =
                                ExecutionInput.newExecutionInput()
                                              .graphQLContext(this.upgradeCtx)
                                              .graphQLContext(Map.of(
                                                  GraphQLContextKey.METRIC_EXECUTED_EVENT, executedEvent,
                                                  // fields deriving URLs from the request path need it too
                                                  GraphQLContextKey.SERVICE_REQUEST_CONTEXT, this.ctx
                                              ))
                                              .query(query)
                                              .variables(variables)
                                              .operationName(operationName)
                                              .extensions(extensions)
                                              .build();

						final ExecutionResultSubscriber subscriber = createExecutionResultSubscriber(out, id);
						this.graphqlSubscriptions.put(id, subscriber);

                        final CompletableFuture<ExecutionResult> future =
	                        subscriptionGraphQL(this.graphQL.get()).executeAsync(executionInput);

                        future.handleAsync((executionResult, throwable) -> {
							handleExecutionResult(out, id, subscriber, executionResult, throwable);
                            executedEvent.finishResultSerialization();
                            return null;
                        }, this.ctx.eventLoop());
                    } catch (Exception e) {
                        // Unknown but possibly recoverable error
						this.graphqlSubscriptions.remove(id);
                        writeError(out, id, e);
                        return;
                    }
                    break;
                case "complete":
                    ensureInitiated();
                    // Read id and remove that subscription
                    id = toStringFromJson(eventMap.get("id"));
                    if (id == null) {
                        throw new GraphqlWebSocketCloseException(4400, "id is required");
                    }
                    final ExecutionResultSubscriber s = this.graphqlSubscriptions.remove(id);
                    if (s != null) {
                        s.setCompleted();
                    }
                    return;
                default:
					throw new GraphqlWebSocketCloseException(4400, "Unknown event type: " + type);
            }
        } catch (GraphqlWebSocketCloseException e) {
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
	 * Reuses graphql-java's parsed document and operation selection before any data fetcher can run.
	 * The check wraps the provider so its cache stays shared with HTTP and stores only normal validation results.
	 *
	 * @param graphQL the current GraphQL instance
	 * @return GraphQL limited to WebSocket subscription operations
	 */
	@Nonnull
	private static GraphQL subscriptionGraphQL(@Nonnull GraphQL graphQL) {
		final PreparsedDocumentProvider provider = graphQL.getPreparsedDocumentProvider();
		return graphQL.transform(builder -> {
			builder.valueUnboxer(graphQL.getValueUnboxer());
			if (graphQL.isDoNotAutomaticallyDispatchDataLoader()) {
				builder.doNotAutomaticallyDispatchDataLoader();
			}
			builder.preparsedDocumentProvider((input, compute) -> provider.getDocumentAsync(input, compute)
				.thenApply(entry -> {
					if (!entry.hasErrors()) {
						try {
							final NodeUtil.GetOperationResult selected =
								NodeUtil.getOperation(entry.getDocument(), input.getOperationName());
							final OperationDefinition operation = selected.operationDefinition;
							if (operation.getOperation() != OperationDefinition.Operation.SUBSCRIPTION) {
								return new PreparsedDocumentEntry(GraphqlErrorBuilder.newError()
									.errorType(ErrorType.OperationNotSupported)
									.message("Use HTTP for GraphQL queries and mutations.")
									.build());
							}
						} catch (UnknownOperationException ignored) {
							// Let graphql-java report the operation selection error.
						}
					}
					return entry;
				}));
		});
	}

	/**
	 * Delivers the outcome of an operation if it still owns the id.
	 *
	 * @param out the client's socket
	 * @param id the operation id
	 * @param subscriber the subscriber registered for the operation
	 * @param executionResult the result of execution, if available
	 * @param t the failure of execution, if any
	 */
	private void handleExecutionResult(
		@Nonnull WebSocketWriter out,
		@Nonnull String id,
		@Nonnull ExecutionResultSubscriber subscriber,
		@Nullable ExecutionResult executionResult,
		@Nullable Throwable t
	) {
		if (!this.graphqlSubscriptions.remove(id, subscriber) || !out.isOpen()) {
			return;
		}

        if (t != null) {
            writeError(out, id, t);
            return;
        }

        if (executionResult == null) {
            log.debug("ExecutionResult was null but no error was thrown");
            writeError(out, id, new IllegalArgumentException("ExecutionResult was null"));
            return;
        }

        if (!executionResult.getErrors().isEmpty()) {
            try {
                writeError(out, id, executionResult.getErrors());
            } catch (JsonProcessingException e) {
				log.error("Error serializing error event", e);
				out.close(WebSocketCloseStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_ERROR_MESSAGE);
            }
            return;
        }

        if (!(executionResult.getData() instanceof Publisher)) {
            writeError(out, id, new Exception("Result of operation was not a subscription"));
            return;
        }

        final Publisher<ExecutionResult> publisher = executionResult.getData();

		this.graphqlSubscriptions.put(id, subscriber);
		try {
			publisher.subscribe(new EventLoopSubscriber<>(subscriber, this.ctx.eventLoop()));
		} catch (Throwable failure) {
			this.graphqlSubscriptions.remove(id);
			subscriber.setCompleted();
			writeError(out, id, failure);
		}
	}

	/**
	 * Creates the subscriber that passes the events of an operation to the client. It can be cancelled even before it
	 * is subscribed to them.
	 *
	 * @param out socket of the client
	 * @param id  id of the operation
	 * @return the subscriber
	 */
	@Nonnull
	private ExecutionResultSubscriber createExecutionResultSubscriber(
		@Nonnull WebSocketWriter out, @Nonnull String id
	) {
		return new ExecutionResultSubscriber(id, new GraphQLSubProtocol() {
			private boolean completed;

			@Override
			public void sendResult(@Nonnull String operationId, @Nonnull ExecutionResult executionResult)
					throws JsonProcessingException {
				writeNext(out, operationId, executionResult);
			}

			@Override
			public void sendGraphqlErrors(@Nonnull List<GraphQLError> errors) throws JsonProcessingException {
				writeError(out, id, errors);
				this.completed = true;
				GraphQLWSSubProtocol.this.graphqlSubscriptions.remove(id);
			}

			@Override
			public void completeWithError(@Nonnull Throwable cause) {
				if (this.completed) {
					return;
				}
				this.completed = true;
				writeError(out, id, cause);
				GraphQLWSSubProtocol.this.graphqlSubscriptions.remove(id);
			}

			@Override
			public void complete() {
				if (this.completed) {
					return;
				}
				this.completed = true;
				writeComplete(out, id);
				GraphQLWSSubProtocol.this.graphqlSubscriptions.remove(id);
			}
		}, out, this.ctx.eventLoop());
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
            throw new GraphqlWebSocketCloseException(4401, "Unauthorized");
        }
    }

    private String serializeToJson(Object object) throws JsonProcessingException {
        return this.objectMapper.writer().writeValueAsString(object);
    }

    @Nullable
    private static String toStringFromJson(@Nullable Object value) throws GraphqlWebSocketCloseException {
        if (value == null) {
            return null;
        }

        if (value instanceof String) {
            return (String) value;
        } else {
            throw new GraphqlWebSocketCloseException(4400, "Expected string value");
        }
    }

    /**
     * This only works reliably if maybeMap is from Json, as maps(objects) in Json
     * can only have string keys.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMapFromJson(@Nullable Object maybeMap)
            throws GraphqlWebSocketCloseException {
        if (maybeMap == null) {
            return Map.of();
        }

        if (maybeMap instanceof final Map<?, ?> map) {
	        if (map.isEmpty()) {
                return Map.of();
            }
            return Collections.unmodifiableMap((Map<String, Object>) maybeMap);
        } else {
            throw new GraphqlWebSocketCloseException(4400, "Expected map value");
        }
    }

    private <T> T parseJsonString(String content, TypeReference<T> typeReference)
            throws GraphqlWebSocketCloseException {
        try {
			final T value = this.objectMapper.readValue(content, typeReference);
			if (value == null) {
				// the literal `null` is a valid JSON, but not a message
				throw new GraphqlWebSocketCloseException(4400, "Invalid message");
			}
			return value;
        } catch (JsonProcessingException e) {
            throw new GraphqlWebSocketCloseException(4400, "Invalid JSON");
        }
    }

    private static void writePong(WebSocketWriter out) {
        out.tryWrite("{\"type\":\"pong\"}");
    }

    private static void writeConnectionAck(WebSocketWriter out) {
        out.tryWrite("{\"type\":\"connection_ack\"}");
    }

    private void writeNext(WebSocketWriter out, String operationId, ExecutionResult executionResult)
            throws JsonProcessingException {
        final Map<String, Object> response = Map.of(
                "id", operationId,
                "type", "next",
                "payload", executionResult.toSpecification());
        final String event = serializeToJson(response);
        log.trace("NEXT: {}", event);
        out.tryWrite(event);
    }

    private void writeError(WebSocketWriter out, String operationId, List<GraphQLError> errors)
            throws JsonProcessingException {
        final List<Map<String, Object>> errorSpecifications =
                errors.stream().map(GraphQLError::toSpecification).collect(Collectors.toList());
        final Map<String, Object> errorResponse = Map.of(
                "type", "error",
                "id", operationId,
                "payload", errorSpecifications);
        final String event = serializeToJson(errorResponse);
        log.trace("ERROR: {}", event);
        out.tryWrite(event);
    }

	/**
	 * Logs the cause and sends the public evitaDB error message or a generic failure to the client.
	 * An unknown operation also exposes its message.
	 *
	 * @param out the client socket
	 * @param operationId the operation that failed
	 * @param t the failure to report
	 */
	private void writeError(WebSocketWriter out, String operationId, Throwable t) {
		final Throwable cause = ExceptionUtils.unwrapCompletionWrappers(t);
		final String message;
		if (cause instanceof UnknownOperationException) {
			log.debug("Error handling subscription", cause);
			message = cause.getMessage();
		} else if (cause instanceof EvitaError evitaError) {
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
                "payload", List.of(
                        new GraphQLError() {
                            @Override
                            public String getMessage() {
								return message;
                            }

                            @Override
                            public List<SourceLocation> getLocations() {
                                return emptyList();
                            }

                            @Override
                            public ErrorClassification getErrorType() {
                                return ErrorType.DataFetchingException;
                            }
                        }.toSpecification()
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

    private static final class GraphqlWebSocketCloseException extends Exception {
        private static final long serialVersionUID = 1196626539261081709L;

        private final WebSocketCloseStatus webSocketCloseStatus;

        GraphqlWebSocketCloseException(int code, String reason) {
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
