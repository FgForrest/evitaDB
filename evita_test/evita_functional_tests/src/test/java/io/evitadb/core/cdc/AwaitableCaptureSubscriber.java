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

package io.evitadb.core.cdc;

import io.evitadb.api.requestResponse.cdc.ChangeCapture;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * Subscriber recording every signal it receives, safe to read from a thread other than the one delivering them.
 *
 * Captures of a catalog that is being written to are delivered on whichever thread publishes the new catalog
 * version, which need not be the test thread. Every state change therefore wakes up {@link #awaitUntil}, which
 * waits - bounded - for a condition over the received captures or for a terminal signal, whichever comes first.
 * A terminal signal ends the wait at once, so a test that expects a capture but receives an error fails on the
 * error immediately instead of on the timeout.
 *
 * @param <T> type of the change capture
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
final class AwaitableCaptureSubscriber<T extends ChangeCapture> implements Subscriber<T> {
	/**
	 * Number of captures requested when the subscription starts.
	 */
	private final long initialDemand;
	/**
	 * Guards the received captures and the terminal state.
	 */
	private final ReentrantLock lock = new ReentrantLock();
	/**
	 * Signalled on every state change, so that {@link #awaitUntil} re-evaluates its condition.
	 */
	private final Condition stateChanged = this.lock.newCondition();
	/**
	 * Captures received so far, in delivery order. Guarded by {@link #lock}.
	 */
	private final List<T> items = new ArrayList<>(64);
	/**
	 * The error the publisher terminated the stream with, if any. Guarded by {@link #lock}.
	 */
	@Nullable private Throwable error;
	/**
	 * Whether the publisher completed the stream. Guarded by {@link #lock}.
	 */
	private boolean completed;
	/**
	 * The subscription handed over by the publisher, kept so that a test can raise the demand later.
	 */
	@Nullable private volatile Subscription subscription;

	/**
	 * Creates a subscriber that requests the given number of captures once subscribed and nothing more unless the test
	 * calls {@link #request(long)}.
	 *
	 * @param initialDemand the number of captures to request, `Long.MAX_VALUE` for an unbounded demand, zero for none
	 */
	AwaitableCaptureSubscriber(long initialDemand) {
		this.initialDemand = initialDemand;
	}

	/**
	 * Creates a subscriber that requests every capture the publisher has.
	 *
	 * @param <T> type of the change capture
	 * @return a subscriber with an unbounded demand
	 */
	@Nonnull
	static <T extends ChangeCapture> AwaitableCaptureSubscriber<T> unbounded() {
		return new AwaitableCaptureSubscriber<>(Long.MAX_VALUE);
	}

	@Override
	public void onSubscribe(@Nonnull Subscription subscription) {
		this.subscription = subscription;
		// a non-positive request is a protocol violation the publisher answers with `onError`
		if (this.initialDemand > 0L) {
			subscription.request(this.initialDemand);
		}
	}

	/**
	 * Raises the demand by the passed number of captures. The publisher may deliver them on the calling thread before
	 * this method returns.
	 *
	 * @param demand the number of further captures to request, positive
	 */
	void request(long demand) {
		final Subscription theSubscription = this.subscription;
		if (theSubscription == null) {
			throw new AssertionError("The publisher has not handed over the subscription yet.");
		}
		theSubscription.request(demand);
	}

	@Override
	public void onNext(@Nonnull T item) {
		this.lock.lock();
		try {
			this.items.add(item);
			this.stateChanged.signalAll();
		} finally {
			this.lock.unlock();
		}
	}

	@Override
	public void onError(@Nonnull Throwable throwable) {
		this.lock.lock();
		try {
			this.error = throwable;
			this.stateChanged.signalAll();
		} finally {
			this.lock.unlock();
		}
	}

	@Override
	public void onComplete() {
		this.lock.lock();
		try {
			this.completed = true;
			this.stateChanged.signalAll();
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Returns a copy of the captures received so far.
	 *
	 * @return the received captures in delivery order
	 */
	@Nonnull
	List<T> getItems() {
		this.lock.lock();
		try {
			return new ArrayList<>(this.items);
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Returns the error the stream was terminated with.
	 *
	 * @return the error, or `null` when the stream has not failed
	 */
	@Nullable
	Throwable getError() {
		this.lock.lock();
		try {
			return this.error;
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Returns whether the publisher completed the stream.
	 *
	 * @return true when `onComplete` was received
	 */
	boolean isCompleted() {
		this.lock.lock();
		try {
			return this.completed;
		} finally {
			this.lock.unlock();
		}
	}

	/**
	 * Waits until the received captures satisfy the condition, the stream terminates, or the timeout elapses.
	 *
	 * @param condition condition over the captures received so far
	 * @param timeout   the longest time to wait
	 * @param unit      unit of `timeout`
	 * @return true when the condition holds on return
	 * @throws InterruptedException when the waiting thread is interrupted
	 */
	boolean awaitUntil(
		@Nonnull Predicate<List<T>> condition,
		long timeout,
		@Nonnull TimeUnit unit
	) throws InterruptedException {
		this.lock.lock();
		try {
			long remainingNanos = unit.toNanos(timeout);
			while (!condition.test(this.items) && this.error == null && !this.completed && remainingNanos > 0L) {
				remainingNanos = this.stateChanged.awaitNanos(remainingNanos);
			}
			return condition.test(this.items);
		} finally {
			this.lock.unlock();
		}
	}

}
