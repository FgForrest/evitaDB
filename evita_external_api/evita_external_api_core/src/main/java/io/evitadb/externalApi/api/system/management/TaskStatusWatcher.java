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

package io.evitadb.externalApi.api.system.management;

import io.evitadb.api.EvitaManagementContract;
import io.evitadb.api.exception.TaskNotFoundException;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Closeable;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SubmissionPublisher;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Pushes changes of server task statuses (backup, restore, ...) to subscribers of the external APIs - the GraphQL
 * subscription `onTaskStatusChange` and the REST WebSocket `GET /tasks/progress`.
 *
 * Tasks of the engine publish no events, so the watcher bridges from polling: a single shared timer reads the status
 * of every watched task once per poll interval through {@link EvitaManagementContract#getTaskStatus(UUID)} and
 * publishes it to the subscriber only when it changed. The delay of up to one interval is negligible for the
 * operations watched this way, which take minutes. The same principle is used by the gRPC `BackupCatalogWithProgress`.
 * One instance serves the whole server, shared by REST and GraphQL, and is closed with it.
 *
 * ## Signals
 *
 * - every subscriber first receives the current status of the task,
 * - then every change of its state or progress,
 * - a task that ends (`FINISHED` or `FAILED`, including cancellation) is delivered as the last item followed by
 *   `onComplete`. A failure is a normal item carrying the public exception message, never `onError` - the client
 *   needs the message just as it would when polling,
 * - an unknown or expired task ends the subscription with `onError` carrying {@link TaskNotFoundException} - but only
 *   after two consecutive polls did not find it, because the scheduler's lookup is not atomic with its purge and may
 *   miss a task for a moment. A chunked upload abandoned by its client is purged from the scheduler and reported
 *   this way too, not as `FAILED`,
 * - closing the watcher with the server completes every open subscription without a terminal item.
 *
 * Every subscription gets its own JDK {@link SubmissionPublisher}, which handles demand and buffering. A slow
 * subscriber skips intermediate items rather than lose the terminal one: an intermediate item is offered only while at
 * least two buffer slots are free, so one always stays reserved for the terminal item.
 *
 * The lookup deliberately uses {@link EvitaManagementContract#getTaskStatus(UUID)} and never the lookup of waiting
 * tasks, which refreshes their activity - a subscription must not keep an abandoned upload alive.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@Slf4j
public class TaskStatusWatcher implements Closeable {
	/**
	 * Default interval of polling the watched tasks (milliseconds).
	 */
	public static final long DEFAULT_POLL_INTERVAL_MILLIS = 1000L;
	/**
	 * Requested buffer capacity of each subscriber's publisher.
	 */
	private static final int SUBSCRIBER_BUFFER_CAPACITY = 4;
	/**
	 * Number of consecutive polls that must miss a task before it is reported as not found.
	 */
	private static final int MISSES_BEFORE_NOT_FOUND = 2;

	/**
	 * Management API the statuses are read from.
	 */
	private final EvitaManagementContract management;
	/**
	 * Executor the publishers deliver signals on. Must not reject tasks.
	 */
	private final Executor deliveryExecutor;
	/**
	 * Interval of polling the watched tasks (milliseconds).
	 */
	private final long pollIntervalMillis;
	/**
	 * Currently open watches.
	 */
	private final Set<Watch> watches = ConcurrentHashMap.newKeySet();
	/**
	 * Guards the lazy start of {@link #timer} and {@link #closed}.
	 */
	private final ReentrantLock lifecycleLock = new ReentrantLock();
	/**
	 * Timer polling the watched tasks, started with the first subscription. Guarded by {@link #lifecycleLock}.
	 */
	@Nullable private ScheduledExecutorService timer;
	/**
	 * Set once the watcher is closed. Guarded by {@link #lifecycleLock} for writes.
	 */
	private volatile boolean closed;

	/**
	 * Creates the watcher.
	 *
	 * @param management         management API the statuses are read from
	 * @param deliveryExecutor   executor the publishers deliver signals on; must not reject tasks
	 * @param pollIntervalMillis interval of polling the watched tasks (milliseconds)
	 */
	public TaskStatusWatcher(
		@Nonnull EvitaManagementContract management,
		@Nonnull Executor deliveryExecutor,
		long pollIntervalMillis
	) {
		this.management = management;
		this.deliveryExecutor = deliveryExecutor;
		this.pollIntervalMillis = pollIntervalMillis;
	}

	/**
	 * Returns a publisher of the status changes of the task with the given id. See the class documentation for the
	 * signals.
	 *
	 * @param taskId id of the task to watch
	 * @return publisher of the status changes
	 */
	@Nonnull
	public Flow.Publisher<TaskStatus<?, ?>> watch(@Nonnull UUID taskId) {
		return subscriber -> subscribe(taskId, subscriber);
	}

	@Override
	public void close() {
		final ScheduledExecutorService theTimer;
		this.lifecycleLock.lock();
		try {
			if (this.closed) {
				return;
			}
			this.closed = true;
			theTimer = this.timer;
			this.timer = null;
		} finally {
			this.lifecycleLock.unlock();
		}
		if (theTimer != null) {
			theTimer.shutdownNow();
		}
		for (Watch watch : this.watches) {
			watch.complete();
		}
		this.watches.clear();
	}

	/**
	 * Subscribes the subscriber to a new publisher, delivers the current status and starts watching the task.
	 *
	 * @param taskId     id of the task
	 * @param subscriber the subscriber
	 */
	private void subscribe(@Nonnull UUID taskId, @Nonnull Flow.Subscriber<? super TaskStatus<?, ?>> subscriber) {
		Objects.requireNonNull(subscriber, "Subscriber must not be null!");
		final SubmissionPublisher<TaskStatus<?, ?>> publisher = new SubmissionPublisher<>(
			this.deliveryExecutor, SUBSCRIBER_BUFFER_CAPACITY
		);
		// the subscriber must be subscribed first - items offered with no subscriber are lost
		publisher.subscribe(subscriber);
		final Watch watch = new Watch(taskId, publisher);
		if (this.closed) {
			watch.complete();
			return;
		}
		// the snapshot is delivered right away, the timer only follows changes
		if (watch.poll(this.management)) {
			return;
		}
		this.watches.add(watch);
		ensureTimerStarted();
		if (this.closed) {
			// `close` may have swept the watches between the check above and the add
			this.watches.remove(watch);
			watch.complete();
		}
	}

	/**
	 * Starts the shared timer unless it is already running.
	 */
	private void ensureTimerStarted() {
		this.lifecycleLock.lock();
		try {
			if (this.timer == null && !this.closed) {
				final ScheduledExecutorService theTimer = Executors.newSingleThreadScheduledExecutor(
					runnable -> {
						final Thread thread = new Thread(runnable, "evita-task-status-watcher");
						thread.setDaemon(true);
						return thread;
					}
				);
				theTimer.scheduleWithFixedDelay(
					this::pollAll, this.pollIntervalMillis, this.pollIntervalMillis, TimeUnit.MILLISECONDS
				);
				this.timer = theTimer;
			}
		} finally {
			this.lifecycleLock.unlock();
		}
	}

	/**
	 * Polls every watched task and drops the watches that ended. Never throws - an exception would stop the timer.
	 */
	private void pollAll() {
		for (Watch watch : this.watches) {
			try {
				if (watch.poll(this.management)) {
					this.watches.remove(watch);
				}
			} catch (RuntimeException ex) {
				log.error("Failed to poll the status of task `{}` for its subscriber.", watch.taskId, ex);
			}
		}
	}

	/**
	 * Tells whether the status is terminal.
	 *
	 * @param status status of a task
	 * @return true for a finished or failed task
	 */
	private static boolean isTerminal(@Nonnull TaskStatus<?, ?> status) {
		return status.simplifiedState() == TaskSimplifiedState.FINISHED ||
			status.simplifiedState() == TaskSimplifiedState.FAILED;
	}

	/**
	 * One subscription to the status of one task.
	 */
	private static final class Watch {
		/**
		 * Serializes the polls of this watch - the first poll runs on the subscribing thread, the rest on the timer.
		 */
		private final ReentrantLock lock = new ReentrantLock();
		/**
		 * Id of the watched task.
		 */
		private final UUID taskId;
		/**
		 * Publisher of the subscriber.
		 */
		private final SubmissionPublisher<TaskStatus<?, ?>> publisher;
		/**
		 * Last published status, `null` before the first one.
		 */
		@Nullable private TaskStatus<?, ?> lastPublished;
		/**
		 * Number of consecutive polls that did not find the task.
		 */
		private int misses;
		/**
		 * Set once the watch ended.
		 */
		private boolean ended;

		Watch(@Nonnull UUID taskId, @Nonnull SubmissionPublisher<TaskStatus<?, ?>> publisher) {
			this.taskId = taskId;
			this.publisher = publisher;
		}

		/**
		 * Reads the status of the task and publishes it when it changed.
		 *
		 * @param management management API the status is read from
		 * @return true when the watch ended and should be dropped
		 */
		boolean poll(@Nonnull EvitaManagementContract management) {
			this.lock.lock();
			try {
				if (this.ended) {
					return true;
				}
				if (this.publisher.isClosed() || !this.publisher.hasSubscribers()) {
					// the subscriber cancelled its subscription
					endQuietly(() -> this.publisher.close());
					return true;
				}
				final Optional<TaskStatus<?, ?>> found;
				try {
					found = management.getTaskStatus(this.taskId);
				} catch (RuntimeException ex) {
					// typically the engine is no longer active - the subscription cannot continue, and must not be
					// left without a terminal signal nor polled again
					endQuietly(() -> this.publisher.closeExceptionally(ex));
					return true;
				}
				if (found.isEmpty()) {
					this.misses++;
					if (this.misses >= MISSES_BEFORE_NOT_FOUND) {
						endQuietly(() -> this.publisher.closeExceptionally(new TaskNotFoundException(this.taskId)));
						return true;
					}
					return false;
				}
				this.misses = 0;
				final TaskStatus<?, ?> status = found.get();
				if (isTerminal(status)) {
					endQuietly(
						() -> {
							// the reserved slot guarantees the terminal item a place in the buffer
							this.publisher.offer(status, (subscriber, item) -> false);
							// `close` delivers the buffered items before `onComplete`
							this.publisher.close();
						}
					);
					return true;
				}
				if (hasChanged(status) &&
					this.publisher.estimateMaximumLag() < this.publisher.getMaxBufferCapacity() - 1) {
					// a slow subscriber skips intermediate items, the next one supersedes them anyway
					this.publisher.offer(status, (subscriber, item) -> false);
					this.lastPublished = status;
				}
				return false;
			} finally {
				this.lock.unlock();
			}
		}

		/**
		 * Completes the subscription without a terminal item.
		 */
		void complete() {
			this.lock.lock();
			try {
				if (!this.ended) {
					endQuietly(this.publisher::close);
				}
			} finally {
				this.lock.unlock();
			}
		}

		/**
		 * Tells whether the status differs from the last published one in anything a client observes.
		 *
		 * @param status the current status
		 * @return true when the status should be published
		 */
		private boolean hasChanged(@Nonnull TaskStatus<?, ?> status) {
			final TaskStatus<?, ?> last = this.lastPublished;
			return last == null ||
				last.simplifiedState() != status.simplifiedState() ||
				last.progress() != status.progress() ||
				!Objects.equals(last.taskName(), status.taskName());
		}

		/**
		 * Ends the watch with the given signal. Never throws, so that one failing publisher cannot stop the others.
		 *
		 * @param signal the signal ending the publisher
		 */
		private void endQuietly(@Nonnull Runnable signal) {
			this.ended = true;
			try {
				signal.run();
			} catch (RuntimeException ex) {
				log.error("Failed to end the subscription to the status of task `{}`.", this.taskId, ex);
			}
		}
	}

}
