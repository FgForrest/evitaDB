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

import com.linecorp.armeria.common.CommonPools;
import com.linecorp.armeria.server.ServiceRequestContext;
import io.netty.util.AttributeKey;
import io.netty.util.concurrent.EventExecutor;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Delivers publisher signals through the socket event loop in publication order. Use {@link #subscribe}
 * to connect a WebSocket operation whose publisher can perform blocking work during activation or replay.
 *
 * @param <T> the type of event published
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Slf4j
public final class EventLoopSubscriber<T> implements Subscriber<T> {

	/** Optional per-socket executor for source activation and demand, independent of the service scheduler. */
	public static final AttributeKey<Executor> SUBSCRIPTION_EXECUTOR =
		AttributeKey.valueOf(EventLoopSubscriber.class, "subscriptionExecutor");

	@Nonnull private final Subscriber<? super T> target;
	@Nonnull private final EventExecutor eventLoop;
	/** The upstream subscription, visible to the publisher thread if the loop rejects a signal. */
	@Nullable private volatile Subscription subscription;

	/**
	 * Connects the socket on its event loop before attaching the source on a blocking worker. CDC can read
	 * historical mutations synchronously both during activation and on each subsequent request.
	 *
	 * @param publisher source of events
	 * @param target socket operation requesting its initial window in onSubscribe
	 * @param context socket request context
	 * @param <T> event type
	 */
	public static <T> void subscribe(
		@Nonnull Publisher<T> publisher, @Nonnull Subscriber<? super T> target, @Nonnull ServiceRequestContext context
	) {
		final EventLoopSubscriber<T> signals = new EventLoopSubscriber<>(target, context.eventLoop());
		// The server's blockingTaskExecutor runs backups too. A subscription watching a queued backup
		// must be able to attach and request its initial snapshot even when all service threads are busy.
		final Executor executor = context.attr(SUBSCRIPTION_EXECUTOR);
		final WorkerSubscription<T> worker = new WorkerSubscription<>(
			signals, context.makeContextAware(executor == null ? CommonPools.blockingTaskExecutor() : executor)
		);
		final Runnable connect = () -> {
			signals.onSubscribe(worker);
			worker.start(publisher);
		};
		if (signals.eventLoop.inEventLoop()) {
			connect.run();
		} else {
			signals.enqueue(connect, worker);
		}
	}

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
	 * Grants initial demand immediately on the loop, before the blocking worker can attach to CDC.
	 *
	 * @param subscription the upstream subscription
	 */
	@Override
	public void onSubscribe(@Nonnull Subscription subscription) {
		if (this.subscription != null) {
			subscription.cancel();
			return;
		}
		this.subscription = subscription;
		if (this.eventLoop.inEventLoop()) {
			deliver(() -> this.target.onSubscribe(subscription));
		} else {
			enqueue(() -> deliver(() -> this.target.onSubscribe(subscription)), subscription);
		}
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

	/**
	 * Serializes source calls on the blocking executor. The worker attaching the publisher owns the first
	 * drain until subscribe returns, so replenishment cannot race activation. A request arriving during
	 * a drain increments the work counter and gets picked up before the worker releases it.
	 * @param <T> event type
	 */
	private static final class WorkerSubscription<T> implements Subscription, Subscriber<T> {
		private final EventLoopSubscriber<T> signals;
		private final Executor executor;
		private final AtomicReference<Subscription> upstream = new AtomicReference<>();
		private final AtomicLong pending = new AtomicLong();
		private final AtomicInteger work = new AtomicInteger(1);
		private volatile boolean cancelled;
		@Nullable private volatile Thread attaching;

		/**
		 * @param signals ordered delivery to the socket
		 * @param executor pool for potentially blocking source calls
		 */
		private WorkerSubscription(@Nonnull EventLoopSubscriber<T> signals, @Nonnull Executor executor) {
			this.signals = signals;
			this.executor = executor;
		}

		/**
		 * @param publisher source to attach after the socket has supplied its initial demand
		 */
		private void start(@Nonnull Publisher<T> publisher) {
			try {
				this.executor.execute(() -> {
					if (this.cancelled) {
						return;
					}
					try {
						this.attaching = Thread.currentThread();
						publisher.subscribe(this);
					} catch (Throwable failure) {
						fail(failure);
					} finally {
						this.attaching = null;
					}
					drain();
				});
			} catch (RejectedExecutionException failure) {
				fail(failure);
			}
		}

		@Override
		public void onSubscribe(@Nonnull Subscription subscription) {
			if (!this.upstream.compareAndSet(null, subscription)) {
				subscription.cancel();
			} else if (this.cancelled) {
				cancelUpstream();
			} else if (Thread.currentThread() == this.attaching) {
				// CDC checks demand as soon as onSubscribe returns, before replaying any pending host event.
				requestPending(subscription);
			} else {
				// Asynchronous publishers may call back on an I/O thread, even after cancellation.
				scheduleDrain();
			}
		}

		@Override
		public void request(long n) {
			if (!this.cancelled) {
				this.pending.addAndGet(n);
				scheduleDrain();
			}
		}

		/** Dispatches the first request in a batch. Further requests join the running drain. */
		private void scheduleDrain() {
			if (this.work.getAndIncrement() == 0) {
				try {
					this.executor.execute(this::drain);
				} catch (RejectedExecutionException failure) {
					fail(failure);
				}
			}
		}

		/** Processes demand and cancellation serially, including work added during a blocking request. */
		private void drain() {
			int processed = 1;
			do {
				final Subscription current = this.upstream.get();
				if (current != null) {
					if (this.cancelled) {
						cancelUpstream();
					} else {
						try {
							requestPending(current);
						} catch (Throwable failure) {
							fail(failure);
						}
					}
				}
				processed = this.work.addAndGet(-processed);
			} while (processed != 0);
		}

		/**
		 * Forwards at most the window granted by the socket, coalescing frames consumed together.
		 *
		 * @param current active publisher subscription
		 */
		private void requestPending(@Nonnull Subscription current) {
			final long demand = this.pending.getAndSet(0);
			if (demand > 0) {
				current.request(demand);
			}
		}

		@Override
		public void cancel() {
			this.cancelled = true;
			scheduleDrain();
		}

		/** Releases the source once, even when dispatch fails during cancellation. */
		private void cancelUpstream() {
			final Subscription current = this.upstream.getAndSet(null);
			if (current != null) {
				current.cancel();
			}
		}

		/**
		 * Releases the source before signalling failure so the client can immediately reuse its operation id.
		 *
		 * @param failure failure to attach or request events
		 */
		private void fail(@Nonnull Throwable failure) {
			this.cancelled = true;
			try {
				cancelUpstream();
			} catch (RuntimeException | Error cancellationFailure) {
				if (failure != cancellationFailure) {
					failure.addSuppressed(cancellationFailure);
				}
			}
			this.signals.onError(failure);
		}

		@Override
		public void onNext(@Nonnull T event) {
			this.signals.onNext(event);
		}

		@Override
		public void onError(@Nonnull Throwable failure) {
			this.cancelled = true;
			this.upstream.set(null);
			this.signals.onError(failure);
		}

		@Override
		public void onComplete() {
			this.cancelled = true;
			this.upstream.set(null);
			this.signals.onComplete();
		}
	}
}
