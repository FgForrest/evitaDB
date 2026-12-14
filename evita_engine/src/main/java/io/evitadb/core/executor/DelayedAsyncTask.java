/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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

package io.evitadb.core.executor;

import io.evitadb.core.metric.event.system.BackgroundTaskFinishedEvent;
import io.evitadb.core.metric.event.system.BackgroundTaskStartedEvent;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.Assert;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Closeable;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * Represents a task that is executed asynchronously after a specified delay. The task is guarded to be scheduled only
 * once at a time or not at all. Task is scheduled by {@link #schedule()} method with constant delay. The task is paused
 * when the {@link #lambda} is finished and returns negative value. The task is re-scheduled when the {@link #lambda} returns
 * positive value. The task is re-scheduled with shorter delay when the {@link #lambda} returns positive value.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@Slf4j
public class DelayedAsyncTask implements Closeable {
	/**
	 * The default minimal gap between two scheduling moments.
	 */
	private static final long DEFAULT_MINIMAL_SCHEDULING_GAP = 1000L;
	/**
	 * The scheduler that is used to schedule the task.
	 */
	private final Scheduler scheduler;
	/**
	 * The delay after which the task is executed.
	 */
	private final long delay;
	/**
	 * The minimal gap between two scheduling moments.
	 */
	private final long minimalSchedulingGap;
	/**
	 * The time unit of the delay.
	 */
	private final TimeUnit delayUnits;
	/**
	 * Name of the catalog that the task belongs to (may be NULL if the task is not bound to any particular catalog).
	 */
	@Getter
	private final String catalogName;
	/**
	 * The name of the task.
	 */
	@Getter
	private final String taskName;
	/**
	 * The task that is executed asynchronously after the specified delay and returns negative value when it should be
	 * paused or positive value when it should be re-scheduled (with shortened delay).
	 */
	private final AtomicReference<Runnable> lambda;
	/**
	 * The next planned cache cut time - if there is scheduled action planned in the current scheduled executor service,
	 * the time is stored here to avoid scheduling the same action multiple times.
	 */
	private final AtomicReference<OffsetDateTime> nextPlannedExecution = new AtomicReference<>(OffsetDateTime.MIN);
	/**
	 * The time of the last finished execution.
	 */
	private final AtomicReference<OffsetDateTime> lastFinishedExecution = new AtomicReference<>(OffsetDateTime.MIN);
	/**
	 * The flag indicating whether the task is currently running.
	 */
	private final AtomicBoolean running = new AtomicBoolean();
	/**
	 * The flag indicating whether the task should be re-scheduled after it finishes run.
	 */
	private final AtomicBoolean reSchedule = new AtomicBoolean();
	/**
	 * The future representing the scheduled task.
	 */
	private final AtomicReference<ScheduledFuture<?>> scheduledFuture = new AtomicReference<>();
	/**
	 * The flag indicating whether the task has been closed. Closed task cannot be scheduled anymore.
	 */
	private final AtomicBoolean closed = new AtomicBoolean();
	/**
	 * Lock for scheduling to ensure thread-safety.
	 */
	private final ReentrantLock schedulingLock = new ReentrantLock();

	public DelayedAsyncTask(
		@Nullable String catalogName,
		@Nonnull String taskName,
		@Nonnull Scheduler scheduler,
		@Nonnull LongSupplier runnable,
		long delay,
		@Nonnull TimeUnit delayUnits
	) {
		this(
			catalogName, taskName, scheduler, runnable, delay, delayUnits, DEFAULT_MINIMAL_SCHEDULING_GAP
		);
	}

	public DelayedAsyncTask(
		@Nullable String catalogName,
		@Nonnull String taskName,
		@Nonnull Scheduler scheduler,
		@Nonnull LongSupplier runnable,
		long delay,
		@Nonnull TimeUnit delayUnits,
		long minimalSchedulingGap
	) {
		this.scheduler = scheduler;
		this.delay = delay;
		this.delayUnits = delayUnits;
		this.minimalSchedulingGap = minimalSchedulingGap;
		this.catalogName = catalogName;
		this.taskName = taskName;
		this.lambda = new AtomicReference<>(() -> runTask(runnable));
	}

	/**
	 * Schedules the execution of the task immediately if it has not been scheduled already.
	 * The task is scheduled using the scheduler's schedule method.
	 */
	public void scheduleImmediately() {
		assertNotClosed();
		this.schedulingLock.lock();
		try {
			final OffsetDateTime now = OffsetDateTime.now();
			if (this.nextPlannedExecution.compareAndExchange(OffsetDateTime.MIN, now) == OffsetDateTime.MIN) {
				scheduleTask(computeMinimalSchedulingGap(now.toInstant().toEpochMilli()));
			} else if (this.running.get()) {
				// if this task is currently running, we need to schedule it again after it finishes
				this.reSchedule.set(true);
			}
		} finally {
			this.schedulingLock.unlock();
		}
	}

	/**
	 * Schedules the execution of the task if it has not been scheduled already.
	 * It calculates the next planned execution time based on the specified delay and delay units.
	 * The task is scheduled using the scheduler's schedule method.
	 */
	public void schedule() {
		assertNotClosed();

		this.schedulingLock.lock();
		try {
			doSchedule();
		} finally {
			this.schedulingLock.unlock();
		}
	}

	/**
	 * Schedules the task the way {@link #schedule()} does, but reports a closed task instead of throwing.
	 *
	 * Every caller that schedules from a path which must not fail has to use this one. Checking a `closed` flag from
	 * the outside and then calling {@link #schedule()} is not equivalent: `close()` landing between the two turns the
	 * schedule into a `GenericEvitaInternalError` thrown out of - among others - the commit thread retiring a data
	 * file, a maintainer parking a deferred purge, and the tail of this task's own run, where it would replace the
	 * exception that actually explains the failure. Here the decision is made **under {@link #schedulingLock}**, which
	 * is the same lock `close()` tears down under, so a task observed open here is still open when it is planned - and
	 * a `close()` that wins the race simply cancels the future this call had just queued.
	 *
	 * @return true when the task was open and the scheduling request was accepted, false when it had been closed
	 */
	public boolean trySchedule() {
		this.schedulingLock.lock();
		try {
			if (this.closed.get()) {
				return false;
			}
			doSchedule();
			return true;
		} finally {
			this.schedulingLock.unlock();
		}
	}

	/**
	 * The body shared by {@link #schedule()} and {@link #trySchedule()}. Must be called with {@link #schedulingLock}
	 * held.
	 */
	private void doSchedule() {
		if (this.delay == Long.MAX_VALUE) {
			// the task is manual task and will never be scheduled
			return;
		}

		final OffsetDateTime now = OffsetDateTime.now();
		final OffsetDateTime nextTick = now.plus(this.delay, this.delayUnits.toChronoUnit());
		if (this.nextPlannedExecution.compareAndExchange(OffsetDateTime.MIN, nextTick) == OffsetDateTime.MIN) {
			final long nowMillis = now.toInstant().toEpochMilli();
			final long computedDelay = Math.max(
				nextTick.toInstant().toEpochMilli() - nowMillis,
				computeMinimalSchedulingGap(nowMillis)
			);
			scheduleTask(computedDelay);
		} else if (this.running.get()) {
			// if this task is currently running, we need to schedule it again after it finishes
			this.reSchedule.set(true);
		}
	}

	@Override
	public void close() throws IOException {
		if (this.closed.compareAndSet(false, true)) {
			this.schedulingLock.lock();
			try {
				final ScheduledFuture<?> future = this.scheduledFuture.getAndSet(null);
				if (future != null && !future.isDone()) {
					future.cancel(false);
				}
				// release the lambda to allow garbage collection
				this.lambda.set(null);
				this.nextPlannedExecution.set(OffsetDateTime.MIN);
			} finally {
				this.schedulingLock.unlock();
			}
		}
	}

	/**
	 * Ensures that the task is not closed before proceeding with its execution or scheduling.
	 * If the task is already marked as closed, this method throws a GenericEvitaInternalError
	 * to indicate that the operation cannot be performed on a closed task.
	 *
	 * @throws GenericEvitaInternalError if the task is marked as closed
	 */
	private void assertNotClosed() {
		if (this.closed.get()) {
			throw new GenericEvitaInternalError("Cannot schedule task `" + this.taskName + "` that has been closed.");
		}
	}

	/**
	 * Schedules the task for execution after the specified computed delay if the task is not already closed.
	 * The task is scheduled using the scheduler's schedule method with the computed delay and time unit specified in milliseconds.
	 *
	 * @param computedDelay the delay time in milliseconds after which the task should be executed
	 */
	private void scheduleTask(long computedDelay) {
		if (!this.closed.get()) {
			this.scheduledFuture.set(
				this.scheduler.schedule(
					this.lambda.get(),
					computedDelay,
					TimeUnit.MILLISECONDS
				)
			);
		}
	}

	/**
	 * Computes the minimal scheduling gap required based on the last finished execution time and the current time in milliseconds.
	 *
	 * @param nowMillis the current time in milliseconds
	 * @return the computed minimal scheduling gap in milliseconds; returns 0 if the last finished execution time is at its minimum value
	 */
	private long computeMinimalSchedulingGap(long nowMillis) {
		final OffsetDateTime lastFinishedExecutionTime = this.lastFinishedExecution.get();
		if (lastFinishedExecutionTime.equals(OffsetDateTime.MIN)) {
			return 0;
		} else {
			return Math.max(
				0, this.minimalSchedulingGap - (nowMillis - lastFinishedExecutionTime.toInstant()
					.toEpochMilli())
			);
		}
	}

	/**
	 * Pauses the execution of the task by setting the next planned execution time to the minimum value.
	 */
	private void pause() {
		this.nextPlannedExecution.set(OffsetDateTime.MIN);
	}

	/**
	 * Updates the next planned execution time by shortening the delay by the specified amount.
	 * It re-plans the scheduled task to the new execution time using the scheduler's schedule method.
	 *
	 * @param shorterBy The amount to shorten the delay by.
	 */
	private void scheduleWithDelayShorterBy(long shorterBy) {
		final OffsetDateTime nextTick = this.nextPlannedExecution.updateAndGet(
			offsetDateTime -> offsetDateTime.plus(Math.max(this.delay - shorterBy, 1L), this.delayUnits.toChronoUnit())
		);
		// re-plan the scheduled cut to the moment when the next entry should be cut down
		final OffsetDateTime now = OffsetDateTime.now();
		final long nowMillis = now.toInstant().toEpochMilli();
		final long computedDelay = Math.max(
			nextTick.toInstant().toEpochMilli() - nowMillis,
			computeMinimalSchedulingGap(nowMillis)
		);
		scheduleTask(computedDelay);
	}

	/**
	 * Executes the task and sets the running flag to false when the task is finished.
	 */
	private void runTask(@Nonnull LongSupplier runnable) {
		long planWithShorterDelay = -1L;
		boolean started = false;
		final BackgroundTaskFinishedEvent finishEvent = new BackgroundTaskFinishedEvent(
			this.catalogName, this.taskName
		);
		try {
			Assert.isPremiseValid(
				this.running.compareAndSet(false, true),
				"Task is already running."
			);
			started = true;
			new BackgroundTaskStartedEvent(this.catalogName, this.taskName).commit();
			planWithShorterDelay = runnable.getAsLong();
			this.lastFinishedExecution.set(OffsetDateTime.now());
		} catch (RuntimeException ex) {
			log.error("Error while running task: {}", this.taskName, ex);
			throw ex;
		} finally {
			finishEvent.commit();
			// guarded by `started`, so a run that never acquired the flag does not clear it, re-plan, or pause on
			// behalf of the invocation that actually holds it
			if (started) {
				// Clearing the flag and settling the next tick has to be atomic against `schedule()`, which is why
				// both happen under the scheduling lock rather than in the open. Without it there is a window between
				// the two in which a concurrent `schedule()` is simply lost: it finds a tick still planned so it plans
				// nothing, finds the task no longer running so it records nothing, and the `pause()` below then
				// discards the very tick it deferred to. Callers that defer work and rely on the next `schedule()` to
				// bring it back would then wait for an unrelated event that may never come.
				//
				// The flag is cleared *first* inside that block, and the order matters: re-planning a zero-delay task
				// can fire the next run before this method returns, and it would fail its own "task is already
				// running" premise if the flag were still set.
				this.schedulingLock.lock();
				try {
					this.running.set(false);
					if (planWithShorterDelay > -1L && !this.closed.get()) {
						scheduleWithDelayShorterBy(planWithShorterDelay);
					} else {
						// also reached when the run threw. A failed run must not leave its planned tick behind
						// either, or `schedule()` can never plan another one and the task stays dead for good.
						// A failed run is deliberately not planned again from here: the minimal gap is measured from
						// the last successful run, so a body that keeps failing would run again without any pause.
						// A body that only its own runs plan again must therefore catch its own failures
						pause();
					}
				} finally {
					this.schedulingLock.unlock();
				}
			}
			// never on a closed task - this runs on the way out of a failed run too, and scheduling a closed task
			// throws, which would replace the exception that actually explains the failure. `trySchedule` decides that
			// under the scheduling lock, so a `close()` arriving between the check and the plan cannot slip through
			if (started && this.reSchedule.compareAndSet(true, false)) {
				// reschedule the task if it was requested during the run
				trySchedule();
			}
		}
	}
}
