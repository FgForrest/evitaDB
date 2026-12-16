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
import com.linecorp.armeria.common.websocket.WebSocketWriter;
import graphql.ExecutionResult;
import io.evitadb.externalApi.http.WebSocketHandler;
import io.netty.util.concurrent.EventExecutor;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;

import static io.evitadb.externalApi.http.WebSocketHandler.SUBSCRIPTION_WINDOW;

/**
 * Delivers events for one operation with a demand window of {@link WebSocketHandler#SUBSCRIPTION_WINDOW},
 * replenishing one event per frame taken by the transport. Every signal and {@link #setCompleted()} runs on
 * the socket event loop.
 */
@NotThreadSafe
final class ExecutionResultSubscriber implements Subscriber<ExecutionResult> {
    private static final Logger logger = LoggerFactory.getLogger(ExecutionResultSubscriber.class);
	/** Sends results and terminal messages for this operation. */
	private final GraphQLSubProtocol protocol;
	/** Client-supplied id used in result frames. */
	private final String operationId;

	/** Writer whose frame consumption drives upstream demand. */
	private final WebSocketWriter outgoing;
	/** Socket loop that owns this operation and its demand. */
	private final EventExecutor eventLoop;
	/** Once set, subsequent signals are ignored and demand stops. */
	private boolean completed;

	/** Upstream subscription, absent until accepted and after termination. */
	@Nullable
	private Subscription subscription;

	/**
	 * Creates a subscriber whose signals and demand are confined to the socket event loop.
	 *
	 * @param operationId the operation id
	 * @param protocol sends the operation results
	 * @param outgoing the socket writer
	 * @param eventLoop the socket event loop
	 */
	ExecutionResultSubscriber(
		@Nonnull String operationId,
		@Nonnull GraphQLSubProtocol protocol,
		@Nonnull WebSocketWriter outgoing,
		@Nonnull EventExecutor eventLoop
	) {
		this.operationId = operationId;
		this.protocol = protocol;
		this.outgoing = outgoing;
		this.eventLoop = eventLoop;
	}

    @Override
	public void onSubscribe(@Nonnull Subscription s) {
		if (this.completed || this.subscription != null || !this.outgoing.isOpen()) {
            /*
            A Subscriber MUST call Subscription.cancel() on the given Subscription after an onSubscribe signal
            if it already has an active Subscription.
             */
            s.cancel();
            return;
        }
	    this.subscription = s;
		s.request(SUBSCRIPTION_WINDOW);
    }

    @Override
	public void onNext(@Nonnull ExecutionResult executionResult) {
		if (this.completed) {
			return;
		}
        try {
            if (executionResult.getErrors().isEmpty()) {
	            this.protocol.sendResult(this.operationId, executionResult);
				this.outgoing.whenConsumed().thenRunAsync(this::requestMore, this.eventLoop);
            } else {
	            this.protocol.sendGraphqlErrors(executionResult.getErrors());
	            setCompleted();
            }
		} catch (JsonProcessingException | RuntimeException e) {
			setCompleted();
			this.protocol.completeWithError(e);
        }
    }

    @Override
	public void onError(@Nonnull Throwable t) {
        /*
        Subscriber.onComplete() and Subscriber.onError(Throwable t) MUST consider
        the Subscription cancelled after having received the signal.
         */
        logger.trace("onError", t);
		this.subscription = null;
		if (!this.completed) {
			this.completed = true;
			this.protocol.completeWithError(t);
		}
    }

    @Override
    public void onComplete() {
        /*
        Subscriber.onComplete() and Subscriber.onError(Throwable t) MUST consider
        the Subscription cancelled after having received the signal.
         */
        logger.trace("onComplete");
		this.subscription = null;
		if (!this.completed) {
			this.completed = true;
			this.protocol.complete();
		}
    }

	/** Stops this operation and invalidates outstanding frame consumption callbacks. */
	public void setCompleted() {
		this.completed = true;
		final Subscription current = this.subscription;
		this.subscription = null;
		if (current != null) {
			current.cancel();
		}
	}

	/**
	 * Replenishes one event after Armeria takes its frame for writing. The transport controls when it takes the
	 * next frame. It can discard pending frames when the socket closes.
	 */
	private void requestMore() {
		if (this.subscription != null && this.outgoing.isOpen()) {
			this.subscription.request(1);
		}
	}
}
