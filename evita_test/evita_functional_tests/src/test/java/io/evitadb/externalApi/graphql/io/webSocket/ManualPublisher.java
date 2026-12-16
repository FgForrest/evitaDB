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

import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Source of events whose every signal is sent by the test. It stands for the change capture publisher of the engine:
 * a subscription that is neither cancelled nor terminated keeps engine resources, so the tests ask it which
 * subscriptions are still running.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class ManualPublisher implements Publisher<Object> {
	/** Every subscription ever started, in the order it was started. */
	private final List<ManualSubscription> started = Collections.synchronizedList(new ArrayList<>(4));
	/** Started subscriptions the test has not picked up yet. */
	private final BlockingQueue<ManualSubscription> startedQueue = new LinkedBlockingQueue<>();

	@Override
	public void subscribe(@Nonnull Subscriber<? super Object> subscriber) {
		final ManualSubscription subscription = new ManualSubscription(subscriber);
		this.started.add(subscription);
		subscriber.onSubscribe(subscription);
		this.startedQueue.add(subscription);
	}

	/**
	 * Waits for the next subscription that is running. The ones that ended before the test picked them up are skipped.
	 *
	 * @return the oldest running subscription not returned yet
	 * @throws InterruptedException when the waiting thread is interrupted
	 */
	@Nonnull
	public ManualSubscription awaitSubscription() throws InterruptedException {
		ManualSubscription subscription;
		do {
			subscription = this.startedQueue.poll(30, TimeUnit.SECONDS);
			assertNotNull(subscription, "The server did not subscribe to the source of events");
		} while (!subscription.isRunning());
		return subscription;
	}

	/**
	 * Returns how many subscriptions were started so far, including the ended ones.
	 *
	 * @return number of the started subscriptions
	 */
	public int countStarted() {
		return this.started.size();
	}

	/**
	 * Returns how many subscriptions still hold the source, i.e. were neither cancelled nor terminated.
	 *
	 * @return number of the running subscriptions
	 */
	public int countRunning() {
		int running = 0;
		for (ManualSubscription subscription : List.copyOf(this.started)) {
			if (subscription.isRunning()) {
				running++;
			}
		}
		return running;
	}

	/**
	 * One subscription to the source.
	 */
	public static final class ManualSubscription implements Subscription {
		/** Receiver of the signals. */
		private final Subscriber<? super Object> subscriber;
		/** Set once the subscriber cancels or the source terminates the subscription. */
		private volatile boolean ended;
		/** Outstanding demand available for the next event. */
		private final AtomicLong demand = new AtomicLong();
		/** Total demand granted across all requests. */
		private final AtomicLong requested = new AtomicLong();

		/**
		 * Creates the subscription.
		 *
		 * @param subscriber receiver of the signals
		 */
		private ManualSubscription(@Nonnull Subscriber<? super Object> subscriber) {
			this.subscriber = subscriber;
		}

		@Override
		public void request(long n) {
			this.demand.addAndGet(n);
			this.requested.addAndGet(n);
		}

		@Override
		public void cancel() {
			this.ended = true;
		}

		/**
		 * Returns whether the subscription still holds the source.
		 *
		 * @return false once it was cancelled or terminated
		 */
		public boolean isRunning() {
			return !this.ended;
		}

		/**
		 * Returns the total demand signalled to this source, including demand already fulfilled.
		 *
		 * @return total requested events
		 */
		public long requested() {
			return this.requested.get();
		}

		/**
		 * Sends an event only when the subscriber has requested one.
		 *
		 * @param event the event
		 * @return whether the event was sent
		 */
		public boolean tryEmit(@Nonnull Object event) {
			if (this.demand.getAndUpdate(value -> Math.max(0, value - 1)) == 0) {
				return false;
			}
			emit(event);
			return true;
		}

		/**
		 * Sends an event.
		 *
		 * @param event the event
		 */
		public void emit(@Nonnull Object event) {
			this.subscriber.onNext(event);
		}

		/**
		 * Ends the subscription successfully.
		 */
		public void complete() {
			this.ended = true;
			this.subscriber.onComplete();
		}

		/**
		 * Ends the subscription with a failure.
		 *
		 * @param failure the failure
		 */
		public void fail(@Nonnull Throwable failure) {
			this.ended = true;
			this.subscriber.onError(failure);
		}
	}
}
