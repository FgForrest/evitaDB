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

package io.evitadb.externalApi.http;

import io.netty.util.concurrent.EventExecutor;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.concurrent.RejectedExecutionException;

/**
 * Delivers publisher signals through the socket's event loop. Every signal is enqueued because request on the loop
 * can call the publisher synchronously, and those signals must follow the ones already waiting in the queue.
 *
 * @param <T> the type of event published
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Slf4j
public final class EventLoopSubscriber<T> implements Subscriber<T> {

	@Nonnull private final Subscriber<? super T> target;
	@Nonnull private final EventExecutor eventLoop;
	/** The upstream subscription, visible to the publisher thread if the loop rejects a signal. */
	@Nullable private volatile Subscription subscription;

	/**
	 * Creates a subscriber that delivers signals on the given loop.
	 *
	 * @param target the subscriber that processes the signals
	 * @param eventLoop the socket event loop
	 */
	public EventLoopSubscriber(@Nonnull Subscriber<? super T> target, @Nonnull EventExecutor eventLoop) {
		this.target = target;
		this.eventLoop = eventLoop;
	}

	/**
	 * Queues the subscription so the target can accept it and request its initial demand on the loop.
	 *
	 * @param subscription the upstream subscription
	 */
	@Override
	public void onSubscribe(@Nonnull Subscription subscription) {
		if (this.subscription == null) {
			this.subscription = subscription;
		}
		enqueue(() -> deliver(() -> this.target.onSubscribe(subscription)), subscription);
	}

	/**
	 * Queues an event after the signals already waiting on the loop.
	 *
	 * @param event the event from the publisher
	 */
	@Override
	public void onNext(@Nonnull T event) {
		enqueue(() -> deliver(() -> this.target.onNext(event)), this.subscription);
	}

	/**
	 * Queues a failure after the preceding events.
	 *
	 * @param failure the failure from the publisher
	 */
	@Override
	public void onError(@Nonnull Throwable failure) {
		enqueue(() -> {
			this.subscription = null;
			this.target.onError(failure);
		}, this.subscription);
	}

	/**
	 * Queues completion after the preceding events.
	 */
	@Override
	public void onComplete() {
		enqueue(() -> {
			this.subscription = null;
			this.target.onComplete();
		}, this.subscription);
	}

	/**
	 * Contains a subscriber callback failure on the socket loop and releases the publisher.
	 *
	 * @param signal the callback to deliver
	 */
	private void deliver(@Nonnull Runnable signal) {
		try {
			signal.run();
		} catch (RuntimeException | Error failure) {
			final Subscription current = this.subscription;
			this.subscription = null;
			if (current != null) {
				current.cancel();
			}
			this.target.onError(failure);
		}
	}

	/**
	 * Enqueues the signal or releases the publisher if the socket loop has shut down.
	 *
	 * @param signal the callback to enqueue
	 * @param upstream the subscription to cancel if the callback is rejected
	 */
	private void enqueue(@Nonnull Runnable signal, @Nullable Subscription upstream) {
		try {
			this.eventLoop.execute(signal);
		} catch (RejectedExecutionException e) {
			if (upstream != null) {
				try {
					upstream.cancel();
				} catch (RuntimeException cancellationFailure) {
					e.addSuppressed(cancellationFailure);
				}
			}
			log.debug("Socket event loop rejected a subscription signal", e);
		}
	}
}
