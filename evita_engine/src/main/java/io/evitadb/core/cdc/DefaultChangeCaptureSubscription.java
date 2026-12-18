/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureSubscription;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.function.BiLongConsumer;
import io.evitadb.function.TriConsumer;
import io.evitadb.utils.Assert;
import io.evitadb.utils.IOUtils;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Flow;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Implementation of {@link Flow.Subscription} that manages the subscription between a publisher and a subscriber
 * in the Change Data Capture (CDC) system. This class is responsible for handling the flow control (backpressure)
 * by tracking requested items and filling a queue with catalog changes.
 *
 * The subscription maintains a buffer of {@link ChangeCatalogCapture} events and delivers them to the subscriber
 * based on demand. It tracks the last processed version and index to ensure continuity of the event stream.
 *
 * This class implements the reactive streams specification and provides mechanisms for:
 * - Flow control (backpressure) through the request mechanism
 * - Asynchronous processing of catalog change events
 * - Error handling and propagation
 * - Subscription lifecycle management (cancellation, completion)
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@Slf4j
public class DefaultChangeCaptureSubscription<T extends ChangeCapture> implements ChangeCaptureSubscription {
	/**
	 * Unique identifier for this subscription.
	 */
	@Nonnull @Getter private final UUID subscriptionId;

	/**
	 * Defines the content of the catalog change events.
	 */
	@Nonnull private final ChangeCaptureContent content;

	/**
	 * Executor service used for asynchronous processing of catalog change events.
	 */
	@Nonnull private final ExecutorService executorService;

	/**
	 * Function that fills the queue with catalog change events starting from a specific WAL pointer.
	 */
	@Nonnull private final TriConsumer<WalPointer, DefaultChangeCaptureSubscription<T>, Queue<T>> queueFiller;

	/**
	 * Consumer that is called when the subscription is cancelled.
	 */
	@Nonnull private final Consumer<UUID> onCancellation;

	/**
	 * The subscriber that receives catalog change events from this subscription.
	 */
	@Nonnull private final Subscriber<? super T> subscriber;

	/**
	 * Consumer that updates statistics of captures sent to the subscriber.
	 */
	@Nonnull private final Consumer<T> onNextConsumer;

	/**
	 * Queue that buffers catalog change events before they are delivered to the subscriber.
	 */
	@Nonnull private final ArrayBlockingQueue<T> queue;

	/**
	 * Flag indicating whether this subscription has been completed or cancelled.
	 */
	@Nonnull private final AtomicBoolean finished = new AtomicBoolean(false);

	/**
	 * Flag indicating whether {@link #releaseRegistration()} has already run. Distinct from {@link #finished}: a
	 * subscription is finished the moment a terminal signal wins the CAS, but its registration may be released
	 * later - or, when the capture executor refuses the deferred task, only by the publisher's periodic sweep.
	 */
	@Nonnull private final AtomicBoolean released = new AtomicBoolean(false);

	/** The winning terminal callback, published after the finished CAS and cleared under the delivery lock. */
	@Nullable private volatile Runnable terminalSignal;

	/** Allows the sweep to release the registration once the terminal callback has returned or thrown. */
	private volatile boolean terminalDelivered;

	/** Tells a terminal delivery to release inline when the publisher can no longer sweep. */
	private volatile boolean publisherClosed;

	/** Immediate captures reserved during a delivery pass, in arrival order. Guarded by the delivery lock. */
	@Nullable private Queue<T> pendingImmediateCaptures;

	/**
	 * Flag indicating that the subscriber's {@code onSubscribe} callback returned normally. All other Flow
	 * callbacks wait for activation.
	 */
	@Nonnull private final AtomicBoolean activated = new AtomicBoolean(false);

	/**
	 * Latest host capture received before activation. Insertion and transfer use the delivery lock.
	 * Termination can clear the slot without waiting for that lock.
	 */
	@Nullable private volatile T pendingActivationCapture;

	/**
	 * Counter tracking the number of items requested by the subscriber but not yet delivered.
	 */
	@Nonnull private final AtomicLong requested = new AtomicLong(0L);

	/**
	 * Signals demand or a wake-up that the delivery loop may not yet have observed.
	 */
	@Nonnull private final AtomicBoolean demandRaised = new AtomicBoolean(false);

	/**
	 * Tells that the delivery thread woke this subscription from within its own pass, after the running queue fill
	 * may have looked at the available captures. Guarded by the delivery lock.
	 */
	private boolean wokenDuringPass;

	/**
	 * Serializes delivery passes and subscriber signals after activation.
	 *
	 * **Lock order.** A holder of this lock may take the lock of the shared publisher: a queue fill does so to trim
	 * the ring buffer, and so does a subscriber that cancels from `onNext`. Code that holds the publisher's lock must
	 * therefore never wait for this one.
	 */
	@Nonnull private final ReentrantLock lock = new ReentrantLock();

	/**
	 * The version used to track this subscriber in an external cache.
	 */
	private long trackedVersion;

	/**
	 * Whether this subscription's single unit of version accounting has already been given back to the
	 * publisher. Guarded by {@link #accountingLock}, together with {@link #trackedVersion}.
	 */
	private boolean accountingReleased;

	/**
	 * Guards {@link #trackedVersion} and {@link #accountingReleased}, and nothing else.
	 *
	 * Deliberately not {@link #lock}. That one is held by {@link #consumeQueue()} across a queue fill - a
	 * write-ahead-log scan that keeps reading until it has a bufferful of *matching* captures, so a selective
	 * filter makes it unbounded by the buffer size - and across every `onNext`. Reclaiming the accounting from
	 * `unsubscribe` under that lock would make `cancel()` block for a whole delivery iteration, on threads that
	 * never blocked before it: the gRPC transport-termination handler, and the heartbeat and capture sweep that
	 * share the scheduler's service pool. Mutual exclusion is only ever needed between the two methods below,
	 * so it gets a lock of its own that is never held across I/O.
	 */
	@Nonnull private final ReentrantLock accountingLock = new ReentrantLock();

	/**
	 * The version of the last delivered event.
	 */
	private long lastVersion;

	/**
	 * The index within the version of the last delivered event.
	 */
	private int lastIndex;

	/**
	 * The newest version whose every capture the queue filler has examined and - where it matched - queued, or `-1`
	 * when no fill has vouched for one yet. Guarded by {@link #lock}.
	 *
	 * {@link #lastVersion} moves only when a capture is delivered, so a subscriber whose criteria match nothing for
	 * a while would otherwise keep asking for the same old position: every fill re-reads an ever longer stretch of
	 * the write-ahead log, and once retention removes the file that position lies in, the subscriber is reported
	 * as having lost history although it never missed a capture. The next fill therefore starts after this version
	 * whenever it lies ahead of the last delivered capture.
	 */
	private long examinedThroughVersion = -1L;

	/**
	 * The failure of a queue fill that has not been reported to the subscriber yet, or `null`. Guarded by
	 * {@link #lock}.
	 *
	 * A fill offers captures to the queue as it reads them, so when it fails part-way the queue may already hold
	 * intact captures that precede the damage. Those are owed to the subscriber: dropping them with the error would
	 * make them unreachable, because a resubscription from the last delivered position reads the same stretch and
	 * fails at the same place again. The failure therefore waits here until the queue is drained, and only then
	 * reaches {@link #onError(Throwable)}.
	 */
	@Nullable private Throwable pendingFillFailure;

	/**
	 * Creates a new subscription for catalog change events.
	 *
	 * @param subscriptionId    unique identifier for this subscription
	 * @param bufferSize      size of the buffer queue for catalog change events
	 * @param specification   specification containing the starting point for the subscription and the requested content
	 * @param subscriber      the subscriber that will receive catalog change events
	 * @param queueFiller     function that fills the queue with catalog change events
	 * @param executorService executor service for asynchronous processing
	 */
	public DefaultChangeCaptureSubscription(
		@Nonnull UUID subscriptionId,
		int bufferSize,
		@Nonnull WalPointerWithContent specification,
		@Nonnull Subscriber<? super T> subscriber,
		@Nonnull ExecutorService executorService,
		@Nonnull TriConsumer<WalPointer, DefaultChangeCaptureSubscription<T>, Queue<T>> queueFiller,
		@Nonnull Consumer<T> onNextConsumer,
		@Nonnull Consumer<UUID> onCancellation
	) {
		this.subscriptionId = subscriptionId;
		this.subscriber = subscriber;
		this.queue = new ArrayBlockingQueue<>(bufferSize);
		this.trackedVersion = specification.version();
		this.lastVersion = specification.version();
		this.lastIndex = specification.index() - 1;
		this.content = specification.content();
		this.queueFiller = queueFiller;
		this.onNextConsumer = onNextConsumer;
		this.onCancellation = onCancellation;
		this.executorService = executorService;
	}

	/**
	 * Hands this subscription to the subscriber through {@code Subscriber#onSubscribe}.
	 *
	 * Deliberately not done by the constructor. The constructor runs inside the publisher's
	 * {@code subscribers.computeIfAbsent(...)}. Activating after the entry is published lets a subscriber
	 * cancel from `onSubscribe` through the ordinary unregister path and gives the caller a registration
	 * to roll back if the callback throws. Requests made in `onSubscribe` record demand for activation.
	 *
	 * **Ordering.** The subscription is visible to concurrent publishers before this method runs. An immediate host
	 * capture arriving while {@code onSubscribe} is running is retained in a single pending slot rather than delivered
	 * or made to wait. Once the callback returns, this method takes the delivery lock, enables delivery, drains WAL
	 * captures for demand raised inside the callback, and only then flushes the pending host capture. Thus the host
	 * capture cannot overtake an earlier WAL capture or overlap {@code onSubscribe}. If a terminal signal was
	 * recorded, it replaces capture delivery. A subscription cancelled before activation still receives
	 * `onSubscribe`. Cancellation suppresses later signals. A failed callback releases the registration.
	 */
	void activate() {
		try {
			this.subscriber.onSubscribe(this);
		} catch (Throwable activationException) {
			this.finished.set(true);
			this.pendingActivationCapture = null;
			try {
				releaseRegistration();
			} catch (Throwable releaseException) {
				activationException.addSuppressed(releaseException);
			} finally {
				this.terminalSignal = null;
			}
			throw activationException;
		}

		this.lock.lock();
		try {
			this.activated.set(true);
			final T pendingCapture = this.pendingActivationCapture;
			this.pendingActivationCapture = null;
			if (this.requested.get() > 0L) {
				consumeQueue();
			}
			if (pendingCapture != null && reserveImmediateDemand()) {
				emitCapture(pendingCapture);
				drainImmediateCaptures();
			}
		} finally {
			this.lock.unlock();
			serveSignals();
		}
	}

	/**
	 * Wakes delivery when this subscription is activated, unfinished, has outstanding demand and an empty queue.
	 * A wake-up from the delivery thread sets the flag for its current pass. Otherwise the capture executor
	 * handles the wake-up.
	 *
	 * A wake-up the capture executor refuses never escapes this method. It is called while a catalog or engine
	 * version is published, while a new shared publisher catches up, when a subscription registers during a
	 * publication, and on every tick of the observer's cleaner. The first two walk every subscription of a shared
	 * publisher, and a throw would skip the rest of that walk and fail the publication of a version that is already
	 * durable and visible; the third would fail a registration that has already activated its subscriber. The capture
	 * executor refuses the wake-up at shutdown and whenever its bounded queue is full. The subscription then keeps
	 * its outstanding demand and its empty queue, so the next notification or cleaner tick wakes it again.
	 * Delivering inline instead would run a write-ahead-log scan and subscriber code on the publishing thread, and
	 * failing the subscription would end a healthy subscriber because the executor was busy.
	 */
	public void notifySubscriber() {
		if (this.activated.get() && !this.finished.get() && this.requested.get() > 0 && this.queue.isEmpty()) {
			if (this.lock.isHeldByCurrentThread()) {
				this.wokenDuringPass = true;
				this.demandRaised.set(true);
				return;
			}
			try {
				this.executorService.submit(() -> {
					// Queue a pass behind any scan already in flight so it cannot consume this wake-up.
					this.lock.lock();
					try {
						this.demandRaised.set(true);
					} finally {
						this.lock.unlock();
					}
					serveSignals();
				});
			} catch (RejectedExecutionException ex) {
				log.debug(
					"Capture subscription `{}` could not hand its wake-up to the capture executor; the next " +
						"notification wakes it again.",
					this.subscriptionId
				);
			}
		}
	}

	/**
	 * Requests a specified number of catalog change events to be delivered to the subscriber.
	 * This method is part of the reactive streams specification for handling backpressure.
	 *
	 * The caller may serve demand after activation. Requests made during delivery are picked up by
	 * the current delivery loop or by a new pass once the delivery lock is released.
	 *
	 * A non-positive {@code n} is a protocol violation on the subscriber's side, and it is reported rather than
	 * thrown: an {@link EvitaInvalidUsageException} is handed to {@link #onError(Throwable)}, which terminates
	 * the subscription. {@link Flow.Subscription#request(long)} must never throw, so this method does not.
	 *
	 * @param n the number of items to request; must be > 0
	 */
	@Override
	public void request(long n) {
		if (n <= 0) {
			onError(new EvitaInvalidUsageException("Non-positive request"));
		} else {
			// Safely add the requested count, handling potential overflow by capping at Long.MAX_VALUE
			this.requested.accumulateAndGet(
				n, (left, right) -> {
					try {
						return Math.addExact(left, right);
					} catch (ArithmeticException e) {
						return Long.MAX_VALUE;
					}
				});

			this.demandRaised.set(true);
			serveSignals();
		}
	}

	/**
	 * Serves demand and terminal signals after activation. The unlocked check and the check under the lock
	 * cover signals published during the preceding pass, including between its final check and unlock.
	 */
	private void serveSignals() {
		if (!this.activated.get() || this.lock.isHeldByCurrentThread()) {
			return;
		}
		while (
			(this.terminalSignal != null || (!this.finished.get() && this.demandRaised.get())) &&
				this.lock.tryLock()
		) {
			final Runnable terminal;
			try {
				if (!this.finished.get() && this.demandRaised.get()) {
					consumeQueue();
				}
				terminal = this.terminalSignal;
				if (terminal != null) {
					this.queue.clear();
					this.pendingFillFailure = null;
					try {
						terminal.run();
					} catch (Throwable callbackException) {
						log.error("Error while delivering a terminal capture signal.", callbackException);
					} finally {
						this.terminalSignal = null;
					}
				}
			} finally {
				this.lock.unlock();
			}
			if (terminal != null) {
				this.terminalDelivered = true;
				releaseRegistrationLater();
			}
		}
	}

	/**
	 * Cancels the subscription, preventing any further events from being delivered to the subscriber.
	 * This method is part of the reactive streams specification.
	 */
	@Override
	public void cancel() {
		// Atomically set the finished flag to true if it was false
		if (this.finished.compareAndSet(false, true)) {
			this.pendingActivationCapture = null;
			this.queue.clear();
			// cancel() is invoked by whoever owns the subscription, so the release runs on the calling thread -
			// unlike the two terminal signals, see #releaseRegistrationLater(). Called from the subscriber's own
			// onNext it runs under the delivery lock, taking the publisher lock in the same order a fill does.
			releaseRegistration();
		}
	}

	/**
	 * Checks whether completion, failure or cancellation has taken effect.
	 *
	 * @return whether the subscription has ended, including while its terminal callback is pending
	 */
	public boolean isFinished() {
		return this.finished.get();
	}

	/**
	 * Records normal completion. Delivery waits for activation and for any running delivery pass to finish.
	 */
	public void onComplete() {
		recordTerminalSignal(this.subscriber::onComplete);
	}

	/**
	 * Records a terminal error. Delivery waits for activation and for any running delivery pass to finish.
	 *
	 * @param ex the exception that occurred
	 */
	public void onError(@Nonnull Throwable ex) {
		recordTerminalSignal(() -> this.subscriber.onError(ex));
	}

	/**
	 * Publishes the winning terminal callback and tries delivery without waiting for the delivery lock.
	 *
	 * @param signal callback for normal completion or failure
	 */
	private void recordTerminalSignal(@Nonnull Runnable signal) {
		if (this.finished.compareAndSet(false, true)) {
			this.pendingActivationCapture = null;
			this.terminalSignal = signal;
			if (this.released.get()) {
				// A failed activation or a retraction can suppress a signal while it is being recorded.
				this.terminalSignal = null;
			} else {
				serveSignals();
			}
		}
	}

	/**
	 * Cancels on shared publisher shutdown. If a terminal signal already won, its delivery still owns
	 * the release. The publisher and the delivery thread both check in case they cross during shutdown.
	 *
	 * A failed release is logged. The publisher ends its subscriptions one after another and does so only once,
	 * so a throw would leave the remaining ones registered.
	 */
	void cancelOnPublisherClose() {
		this.publisherClosed = true;
		try {
			cancel();
			releaseIfTerminated();
		} catch (Throwable releaseException) {
			log.error(
				"Failed to release the capture subscription `{}` while its publisher was closing.",
				this.subscriptionId, releaseException
			);
		}
	}

	/**
	 * Checks whether deregistration can proceed. The release callback re-enters the shared publisher
	 * after cancellation, completed terminal delivery or failed activation.
	 *
	 * @return whether the release has started
	 */
	boolean isRegistrationReleasing() {
		return this.released.get();
	}

	/**
	 * Releases everything this subscription holds outside itself: its registration with the publisher - which is
	 * what keeps the WAL version it last read pinned in the publisher's ring buffer - and the subscriber, when
	 * that owns a closeable resource such as a transport stream.
	 *
	 * A winning cancellation releases immediately. Completion and failure release after delivery, when
	 * the subscriber has had a chance to send its terminal status before its transport closes.
	 */
	private void releaseRegistration() {
		// Deferred delivery, the sweep and publisher shutdown can all attempt the same release.
		if (this.released.compareAndSet(false, true)) {
			// The CAS is flipped before either half runs, so whatever happens here happens once and never
			// again - `cancel()`, the deferred task and the sweep all short-circuit on it afterwards. Closing
			// the subscriber therefore cannot sit after the deregistration and depend on it returning: a throw
			// from `onCancellation` - which reaches the publisher's `checkSubscribersLeft`, `close()` and the
			// observer's `onClose` lambda, none of them throw-free by construction - would strand the
			// subscriber's transport for the lifetime of the process, with no caller able to retry it.
			try {
				this.onCancellation.accept(this.subscriptionId);
			} finally {
				if (this.subscriber instanceof AutoCloseable closeable) {
					IOUtils.closeQuietly(closeable::close);
				}
			}
		}
	}

	/**
	 * Releases a finished registration once its terminal callback has run. The sweep skips finished
	 * subscriptions for the current tick even when their callbacks are still pending.
	 *
	 * @return whether the subscription has finished
	 */
	boolean releaseIfTerminated() {
		if (this.terminalDelivered) {
			releaseRegistration();
			return true;
		}
		return this.finished.get();
	}

	/**
	 * Hands the release to the capture executor after delivering the terminal callback. The periodic sweep
	 * provides a fallback for refused tasks. After shared publisher shutdown, delivery releases inline
	 * because the sweep may have stopped.
	 */
	private void releaseRegistrationLater() {
		if (this.publisherClosed) {
			releaseRegistrationSafely();
			return;
		}
		try {
			this.executorService.submit(this::releaseRegistrationSafely);
		} catch (RejectedExecutionException ex) {
			// A full capture executor can refuse the task. The next sweep checks terminal delivery before releasing.
			log.debug(
				"Capture subscription `{}` could not hand its release to the capture executor; it will be " +
					"released by the publisher's periodic sweep.",
				this.subscriptionId
			);
		}
	}

	/** Logs a failed release on the terminal delivery path, where there is no caller to handle it. */
	private void releaseRegistrationSafely() {
		try {
			releaseRegistration();
		} catch (Throwable releaseException) {
			log.error(
				"Failed to release the terminated capture subscription `{}`.", this.subscriptionId, releaseException
			);
		}
	}

	/**
	 * Delivers a single capture to the subscriber out-of-band — without affecting the WAL pointer
	 * tracking (`lastVersion` / `lastIndex`) or interleaving with the ring-buffer-driven queue
	 * fill cycle. Used by the system stream to dispatch host events that
	 * are emitted independently of the engine WAL: they carry a snapshot engine version for
	 * correlation only and must NOT advance the subscriber's replay pointer.
	 *
	 * **Backpressure.** Honors the reactive-streams demand counter — if `requested == 0` at the
	 * moment of delivery the capture is silently dropped (host events are live-tail only and
	 * have no replay path). Otherwise the demand is decremented exactly once.
	 *
	 * **Ordering.** Uses the delivery lock. Before activation, a capture replaces the pending slot.
	 * During a callback on this thread, it reserves demand and joins the FIFO for the outer pass.
	 *
	 * @param capture the capture to deliver immediately; never `null`
	 */
	public void deliverImmediate(@Nonnull T capture) {
		final boolean nested = this.lock.isHeldByCurrentThread();
		this.lock.lock();
		try {
			if (!this.activated.get()) {
				if (!this.finished.get()) {
					this.pendingActivationCapture = capture;
					if (this.finished.get()) {
						this.pendingActivationCapture = null;
					}
				}
			} else if (reserveImmediateDemand()) {
				if (nested) {
					if (this.pendingImmediateCaptures == null) {
						this.pendingImmediateCaptures = new ArrayDeque<>();
					}
					this.pendingImmediateCaptures.add(capture);
				} else {
					emitCapture(capture);
					drainImmediateCaptures();
				}
			}
		} finally {
			this.lock.unlock();
			if (!nested) {
				serveSignals();
			}
		}
	}

	/**
	 * Reserves one unit of demand for an immediate capture under the delivery lock.
	 *
	 * @return whether the capture can be delivered
	 */
	private boolean reserveImmediateDemand() {
		if (this.finished.get() || this.requested.get() <= 0L) {
			return false;
		}
		this.requested.decrementAndGet();
		return true;
	}

	/**
	 * Delivers the immediate captures reserved by this pass and discards any still queued upon termination.
	 */
	private void drainImmediateCaptures() {
		if (this.pendingImmediateCaptures != null) {
			while (!this.finished.get() && !this.pendingImmediateCaptures.isEmpty()) {
				emitCapture(this.pendingImmediateCaptures.remove());
			}
			this.pendingImmediateCaptures = null;
		}
	}

	/**
	 * Sends a capture with the requested content and records a callback failure for the outer delivery pass.
	 *
	 * @param capture the capture selected for delivery
	 */
	private void emitCapture(@Nonnull T capture) {
		if (!this.finished.get()) {
			try {
				final T finalCapture = capture.as(this.content);
				this.onNextConsumer.accept(finalCapture);
				if (!this.finished.get()) {
					this.subscriber.onNext(finalCapture);
				}
			} catch (Throwable onNextException) {
				onError(onNextException);
			}
		}
	}

	/**
	 * Marks this subscription dead without signalling the subscriber in any way.
	 *
	 * For a registration the publisher is retracting before {@link #activate()} ever ran. The subscriber was
	 * never handed this subscription, so there is nothing it may legitimately be told - and telling it is not
	 * harmless: the gRPC subscriber is {@link AutoCloseable} and its `close()` sends the client
	 * `UNAVAILABLE`, which would end the very stream the caller is about to retry on a renewed publisher.
	 * Rolling back through {@code unsubscribe} does exactly that, so retraction must not go near it.
	 *
	 * Setting both flags is what makes the retraction final: every terminal signal and every release path
	 * short-circuits on them, so a publisher close racing this cannot signal the subscriber either.
	 */
	void retract() {
		this.finished.set(true);
		this.released.set(true);
		this.terminalSignal = null;
		this.pendingActivationCapture = null;
		this.queue.clear();
	}

	/**
	 * Records that the queue filler has examined every capture up to and including `version` and queued each one
	 * this subscription accepts, so that the next fill may continue after it even when nothing matched. Must be
	 * called from the queue filler - it relies on {@link #lock} being held by {@link #consumeQueue()}.
	 *
	 * The caller vouches for completeness: a fill cut short by a full queue must not call this, because the
	 * captures it did not get to would be skipped.
	 *
	 * @param version the newest version examined in full
	 */
	void markExaminedThrough(long version) {
		Assert.isPremiseValid(
			this.lock.isHeldByCurrentThread(),
			"The examined version may only be moved by the queue filler!"
		);
		if (version > this.examinedThroughVersion) {
			this.examinedThroughVersion = version;
		}
	}

	/**
	 * Returns true when the delivery queue can still accept a capture - after a fill, it tells a fill that ran out
	 * of captures from one that ran out of room. A fill that filled the queue exactly reads as cut short, which
	 * costs only a repeated scan.
	 *
	 * @return true when the queue is not full
	 */
	boolean hasQueueCapacity() {
		return this.queue.remainingCapacity() > 0;
	}

	/**
	 * Returns the position the next fill starts at: right after the last delivered capture, or after the newest
	 * version a previous fill examined in full, whichever lies further ahead. Guarded by {@link #lock}.
	 *
	 * @return the position the next fill starts at
	 */
	@Nonnull
	private WalPointer getNextFillPointer() {
		final WalPointer afterLastDelivered = new WalPointer(this.lastVersion, this.lastIndex + 1);
		return this.examinedThroughVersion >= this.lastVersion ?
			new WalPointer(this.examinedThroughVersion + 1, 0) : afterLastDelivered;
	}

	/**
	 * Moves the version used for the last pull of catalog data, reporting the move so the publisher can
	 * follow it in the map that gates ring-buffer trimming.
	 *
	 * A subscription owns exactly one unit of that accounting, and exactly one code path may release it.
	 * This runs on the delivery thread, from {@link #consumeQueue()} by way of the queue filler, and the
	 * fill it follows reads the write-ahead log - so it can still be in flight long after another thread
	 * cancelled this subscription and {@link #releaseAccounting(LongConsumer)} gave the unit back. Moving it
	 * afterwards would hand a second subscriber's slot away: the decrement lands on a version this
	 * subscription no longer holds, and the publisher then trims the ring buffer past captures a live
	 * subscriber still needs. Both halves therefore run under the same lock and the flag settles which won.
	 *
	 * @param trackedVersion the version number representing this subscriber in the publisher's cache
	 * @param onChange       invoked with (previous, next) when the move is accepted; never after release
	 */
	void setTrackedVersion(long trackedVersion, @Nonnull BiLongConsumer onChange) {
		this.accountingLock.lock();
		try {
			if (!this.accountingReleased && this.trackedVersion != trackedVersion) {
				onChange.accept(this.trackedVersion, trackedVersion);
				this.trackedVersion = trackedVersion;
			}
		} finally {
			this.accountingLock.unlock();
		}
	}

	/**
	 * Gives back this subscription's single unit of version accounting, exactly once.
	 *
	 * Called by the publisher's {@code unsubscribe} once it has won the removal from the subscribers map.
	 * The release and {@link #setTrackedVersion(long, BiLongConsumer)} share {@link #accountingLock}, so the
	 * version reported here is the one the subscription actually held: an in-flight fill either completed its
	 * move before this ran - in which case the later version is reported - or finds the flag set and makes no
	 * move at all. A second call does nothing, which is what makes the sweep and an explicit cancel safe to
	 * race. It never takes the delivery lock, so `cancel()` stays non-blocking.
	 *
	 * @param onRelease invoked with the version this subscription held, and only on the first call
	 */
	void releaseAccounting(@Nonnull LongConsumer onRelease) {
		this.accountingLock.lock();
		try {
			if (!this.accountingReleased) {
				this.accountingReleased = true;
				onRelease.accept(this.trackedVersion);
			}
		} finally {
			this.accountingLock.unlock();
		}
	}

	/**
	 * Processes the queue of catalog change events and delivers them to the subscriber.
	 * This method is responsible for:
	 * 1. Fetching events from the queue
	 * 2. Filling the queue with new events when it's empty
	 * 3. Delivering events to the subscriber
	 * 4. Tracking the last processed version and index
	 * 5. Reporting a failure of either the fill or the delivery to the subscriber through
	 *    {@link #onError(Throwable)} and leaving the loop - a failed fill only after the captures it had already
	 *    queued were delivered, see {@link #pendingFillFailure}
	 *
	 * The caller holds the delivery lock. Queue fill and delivery failures reach the subscriber through
	 * {@link #onError(Throwable)}. This keeps failures inside the subscription when {@link #serveSignals()}
	 * runs on a requesting thread or {@link #notifySubscriber()} schedules delivery on the capture executor.
	 */
	private void consumeQueue() {
		while (!this.finished.get()) {
			// Clear the signal before reading demand so a request racing the final check can wake us after unlock.
			this.demandRaised.set(false);
			if (this.requested.get() <= 0L) {
				break;
			}
			// Try to get the next event from the queue
			T capture = this.queue.poll();
			if (capture == null) {
				if (this.pendingFillFailure != null) {
					// everything the failed fill queued has been delivered, the failure is next
					onError(this.pendingFillFailure);
					break;
				}
				// If the queue is empty, fill it with new events starting from the last processed position
				this.wokenDuringPass = false;
				try {
					this.queueFiller.accept(getNextFillPointer(), this, this.queue);
				} catch (Throwable fillException) {
					// The filler reads the write-ahead log, so it can fail for reasons that have nothing to
					// do with the subscriber - and that failure has to reach the subscriber all the same.
					// Left uncaught it escapes this method entirely: `finished` stays false, so the
					// subscription is never removed from the publisher, the WAL version it pins is never
					// released, and the subscriber is told neither onError nor onComplete - it simply stops
					// receiving events for the lifetime of the process. On the `request(n)` path the same
					// throw also propagates out of Flow.Subscription#request(long), which reactive-streams
					// forbids from throwing, into the gRPC producer loop or into embedded caller code.
					// The captures this fill queued before failing are delivered first - see
					// `pendingFillFailure`.
					this.pendingFillFailure = fillException;
				}
				drainImmediateCaptures();
				if (this.finished.get() || this.requested.get() <= 0L) {
					break;
				}
				// Try again to get an event from the now-filled queue
				capture = this.queue.poll();
				if (capture == null) {
					if (this.pendingFillFailure != null) {
						onError(this.pendingFillFailure);
					} else if (this.wokenDuringPass) {
						// the fill may have missed the captures this wake-up announced
						continue;
					}
					// If the queue is still empty, we've reached the end of available events
					// and need to wait for more to be generated in the system. An executor wake-up takes
					// the delivery lock before raising its flag, so only demand can be cleared here.
					this.demandRaised.set(false);
					break;
				}
			}

			// Decrement the requested count as we're about to deliver an event
			this.requested.decrementAndGet();
			this.lastVersion = capture.version();
			this.lastIndex = capture.index();
			emitCapture(capture);
			drainImmediateCaptures();
		}
		if (this.finished.get()) {
			this.queue.clear();
			this.pendingFillFailure = null;
		}
		if (this.pendingFillFailure != null && this.queue.isEmpty()) {
			// the demand ran out exactly at the last capture the failed fill queued - nothing is owed any
			// more, and reactive-streams lets the error go out without demand
			onError(this.pendingFillFailure);
		}
	}

}
