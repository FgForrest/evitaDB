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

import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.core.metric.event.system.BackgroundTaskFinishedEvent;
import io.evitadb.core.metric.event.system.BackgroundTaskStartedEvent;
import io.evitadb.utils.UUIDUtil;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Represents a task that is executed in the background. This is a thin wrapper around {@link Runnable} that emits
 * observability events before and after the task is executed.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@Slf4j
abstract class AbstractServerTask<S, T> implements ServerTask<S, T>, InterruptibleServerTask {
	/**
	 * Upper bound on how far {@link #isCancellationDriven(Throwable)} walks a cause chain, so a self-referential or
	 * looping chain cannot spin the worker thread forever.
	 */
	private static final int MAX_CAUSE_CHAIN_DEPTH = 32;
	/**
	 * The exception handler that is called when an exception is thrown during the task execution.
	 * When the exception handler doesn't throw exception and instead returns a compatible value it's considered as a
	 * successful handling of the exception and value is returned as a result of the task.
	 */
	protected final Function<Throwable, T> exceptionHandler;
	/**
	 * This future can be returned to a client to join the future in its pipeline.
	 */
	protected final CompletableFuture<T> future;
	/**
	 * Contains the actual status of the task.
	 */
	protected final AtomicReference<TaskStatus<S, T>> status;
	/**
	 * The type of the task.
	 */
	protected final String taskType;
	/**
	 * The executor's handle for this task, attached by {@link Scheduler#submitTaskInQueue} after submission. It is the
	 * only handle capable of interrupting the worker thread — see {@link InterruptibleServerTask} for why
	 * {@link #future} cannot do it. Remains `null` for tasks that were never submitted through the scheduler (e.g.
	 * `@InternallyScheduledTask`, executed inline on the submitter's thread).
	 */
	@Nullable private volatile Future<?> executionHandle;

	protected AbstractServerTask(
		@Nonnull String taskType, @Nonnull String taskName, @Nullable S settings, @Nonnull TaskTrait... traits
	) {
		this.taskType = taskType;
		this.future = new ServerTaskCompletableFuture<>();
		this.status = new AtomicReference<>(
			new TaskStatus<>(
				this.taskType,
				taskName,
				UUIDUtil.randomUUID(),
				null,
				OffsetDateTime.now(),
				null,
				null,
				null,
				0,
				settings,
				null,
				null,
				null,
				traits.length == 0 ? EnumSet.noneOf(TaskTrait.class) : EnumSet.copyOf(Arrays.asList(traits))
			)
		);
		this.exceptionHandler = null;
	}

	protected AbstractServerTask(@Nonnull String catalogName, @Nonnull String taskType, @Nonnull String taskName, @Nonnull S settings, @Nonnull TaskTrait... traits) {
		this.taskType = taskType;
		this.future = new ServerTaskCompletableFuture<>();
		this.status = new AtomicReference<>(
			new TaskStatus<>(
				this.taskType,
				taskName,
				UUIDUtil.randomUUID(),
				catalogName,
				OffsetDateTime.now(),
				null,
				null,
				null,
				0,
				settings,
				null,
				null,
				null,
				traits.length == 0 ? EnumSet.noneOf(TaskTrait.class) : EnumSet.copyOf(Arrays.asList(traits))
			)
		);
		this.exceptionHandler = null;
	}

	protected AbstractServerTask(@Nonnull String taskType, @Nonnull String taskName, @Nonnull S settings, @Nonnull Function<Throwable, T> exceptionHandler, @Nonnull TaskTrait... traits) {
		this.taskType = taskType;
		this.future = new ServerTaskCompletableFuture<>();
		this.status = new AtomicReference<>(
			new TaskStatus<>(
				this.taskType,
				taskName,
				UUIDUtil.randomUUID(),
				null,
				OffsetDateTime.now(),
				null,
				null,
				null,
				0,
				settings,
				null,
				null,
				null,
				traits.length == 0 ? EnumSet.noneOf(TaskTrait.class) : EnumSet.copyOf(Arrays.asList(traits))
			)
		);
		this.exceptionHandler = exceptionHandler;
	}

	protected AbstractServerTask(@Nonnull String catalogName, @Nonnull String taskType, @Nonnull String taskName, @Nonnull S settings, @Nonnull Function<Throwable, T> exceptionHandler, @Nonnull TaskTrait... traits) {
		this.taskType = taskType;
		this.future = new ServerTaskCompletableFuture<>();
		this.status = new AtomicReference<>(
			new TaskStatus<>(
				this.taskType,
				taskName,
				UUIDUtil.randomUUID(),
				catalogName,
				OffsetDateTime.now(),
				null,
				null,
				null,
				0,
				settings,
				null,
				null,
				null,
				traits.length == 0 ? EnumSet.noneOf(TaskTrait.class) : EnumSet.copyOf(Arrays.asList(traits))
			)
		);
		this.exceptionHandler = exceptionHandler;
	}

	@Nonnull
	@Override
	public TaskStatus<S, T> getStatus() {
		return this.status.get();
	}

	@Nonnull
	@Override
	public CompletableFuture<T> getFutureResult() {
		return this.future;
	}

	@Override
	public void attachExecutionHandle(@Nonnull Future<?> handle) {
		// publish the handle first, then re-read the result future - the mirror image of cancel(), which cancels the
		// result future first and only then reads the handle. Both sides touch the same two volatile locations in
		// opposite order, so at least one of them observes the other and a cancel racing the attachment cannot be lost
		this.executionHandle = handle;
		if (this.future.isCancelled()) {
			handle.cancel(true);
		}
	}

	@Override
	public boolean cancel() {
		if (this.future.isDone() || this.future.isCancelled()) {
			return false;
		} else {
			// cancel the result future first, so the status carries the CancellationException before the interrupt
			// unwinds executeInternal() - otherwise execute() would report the cancellation as an ordinary failure
			final boolean cancelled = this.future.cancel(true);
			// ... and only then interrupt the worker, which the result future alone cannot do
			final Future<?> handle = this.executionHandle;
			if (handle != null) {
				handle.cancel(true);
			}
			return cancelled;
		}
	}

	@Override
	@Nullable
	public final T execute() {
		// emit the start event
		final TaskStatus<S, T> theStatus = getStatus();

		if (theStatus.simplifiedState() == TaskSimplifiedState.QUEUED) {
			new BackgroundTaskStartedEvent(theStatus.catalogName(), theStatus.taskName()).commit();

			this.status.updateAndGet(
				TaskStatus::transitionToStarted
			);

			// prepare the finish event
			final BackgroundTaskFinishedEvent finishedEvent = new BackgroundTaskFinishedEvent(theStatus.catalogName(), theStatus.taskName());
			try {
				return executeAndCompleteFuture();
			} catch (Throwable e) {
				if (this.future.isCancelled()) {
					if (isCancellationDriven(e)) {
						// the task was cancelled and the interrupt unwound it - that is the requested outcome, not a
						// failure. The status already carries the CancellationException from
						// ServerTaskCompletableFuture#cancel, and overwriting it here would report a cancelled task
						// as failed and log a stack trace for work the caller deliberately stopped.
						log.debug("Task cancelled: {}", theStatus.taskName());
						return null;
					}
					// cancelled, but this exception is not the cancellation unwinding: the body failed for its own
					// reason while a cancel happened to win the race. Trusting isCancelled() alone here would discard a
					// genuine production failure at debug level and leave the status carrying a CancellationException,
					// making a real bug read as a routine cancellation. Record the real exception - but do not run the
					// exception handler, whose only purpose is to supply a default result the cancelled future can no
					// longer accept, and return the cancelled outcome the caller asked for.
					log.error("Task failed while being cancelled: {}", theStatus.taskName(), e);
					this.status.updateAndGet(
						currentStatus -> currentStatus.transitionToFailed(e)
					);
					return null;
				}
				log.error("Task failed: {}", theStatus.taskName(), e);
				this.status.updateAndGet(
					currentStatus -> currentStatus.transitionToFailed(e)
				);
				if (this.exceptionHandler != null) {
					try {
						final T defaultResult = this.exceptionHandler.apply(e);
						this.future.complete(defaultResult);
						return defaultResult;
					} catch (Throwable e2) {
						this.future.completeExceptionally(e2);
						throw e2;
					}
				} else {
					this.future.completeExceptionally(e);
					throw e;
				}
			} finally {
				// emit the finish event
				finishedEvent.finish().commit();
			}
		} else {
			return null;
		}
	}

	/**
	 * Tells whether the given throwable is the cancellation unwinding this task, rather than an independent failure
	 * that merely coincided with one.
	 *
	 * `Future#isCancelled` answers "was a cancel requested", never "is this why the body threw" — so it cannot
	 * distinguish an interrupt tearing the task down from a genuine `IOException` raised microseconds before some
	 * other thread called `cancel()`. Both cancellation routes are recognised here: `CancellationException`, raised
	 * when the already-cancelled result future is read, and `InterruptedException`, raised by the `@Interruptible`
	 * checkpoints woven into the task body — the latter typically arrives wrapped, hence the walk down the cause
	 * chain.
	 *
	 * The chain walk is depth-bounded because a cause chain is not guaranteed acyclic: a throwable may be its own
	 * cause, and hand-assembled chains can loop.
	 *
	 * @param throwable the throwable the task body unwound with
	 * @return true when the throwable is (or wraps) the cancellation itself
	 */
	protected static boolean isCancellationDriven(@Nonnull Throwable throwable) {
		Throwable current = throwable;
		for (int depth = 0; current != null && depth < MAX_CAUSE_CHAIN_DEPTH; depth++) {
			if (current instanceof CancellationException || current instanceof InterruptedException) {
				return true;
			}
			final Throwable cause = current.getCause();
			current = cause == current ? null : cause;
		}
		return false;
	}

	@Override
	public void fail(@Nonnull Exception exception) {
		if (!(this.future.isDone() || this.future.isCancelled())) {
			this.future.completeExceptionally(exception);
			this.status.updateAndGet(
				currentStatus -> currentStatus.transitionToFailed(exception)
			);
		}
	}

	/**
	 * Method updates the progress of the task.
	 *
	 * @param progress new progress of the task in percents
	 */
	public void updateProgress(int progress) {
		if (!(this.future.isDone() || this.future.isCancelled())) {
			this.status.updateAndGet(
				currentStatus -> currentStatus.updateProgress(progress)
			);
		}
	}

	/**
	 * Updates the name of the current task if it is still in progress.
	 *
	 * @param taskName The new name to be assigned to the task. Must not be null.
	 * @param traits   The traits of the task.
	 */
	public void updateTaskNameAndTraits(@Nonnull String taskName, @Nonnull TaskTrait... traits) {
		if (!(this.future.isDone() || this.future.isCancelled())) {
			this.status.updateAndGet(
				currentStatus -> currentStatus.updateTaskNameAndTraits(taskName, traits)
			);
		}
	}

	@Override
	public void transitionToIssued() {
		if (!(this.future.isDone() || this.future.isCancelled())) {
			this.status.updateAndGet(
				TaskStatus::transitionToIssued
			);
		}
	}

	@Override
	public boolean matches(@Nonnull Predicate<ServerTask<?, ?>> taskPredicate) {
		return taskPredicate.test(this);
	}

	/**
	 * Executes the task and completes the future with the result.
	 *
	 * @return the result of the task
	 */
	@Nonnull
	protected T executeAndCompleteFuture() {
		final T result = this.executeInternal();
		if (this.future.isDone()) {
			return this.future.getNow(null);
		} else {
			this.status.updateAndGet(
				currentStatus -> currentStatus.transitionToFinished(result)
			);
			this.future.complete(result);
			return result;
		}
	}

	/**
	 * Executes the task logic.
	 *
	 * @return the result of the task
	 */
	@Nonnull
	protected abstract T executeInternal();

	/**
	 * This class is used to keep {@link ServerTask} alive as long as someone keeps a reference to the future. Task
	 * must not be ever garbage collected while the future is still referenced. That's why this inner class is not
	 * static.
	 */
	@SuppressWarnings("InnerClassMayBeStatic")
	private class ServerTaskCompletableFuture<X> extends CompletableFuture<X> {

		@Override
		public boolean cancel(boolean mayInterruptIfRunning) {
			final boolean cancelled = super.cancel(mayInterruptIfRunning);
			if (cancelled) {
				AbstractServerTask.this.status.updateAndGet(
					currentStatus -> currentStatus.transitionToFailed(
						new CancellationException("Task was canceled.")
					)
				);
			}
			return cancelled;
		}
	}

}
