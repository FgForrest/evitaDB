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
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import static io.evitadb.test.TestTags.EXTERNAL_API;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.TASK;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies the polling bridge that pushes task status changes to subscribers, driven by a management stub whose
 * answers the test controls.
 *
 * @author Lukáš Hornych, FG Forrest a.s. (c) 2026
 */
@DisplayName("Task status watcher")
@Tag(EXTERNAL_API)
@Tag(MANAGEMENT)
@Tag(TASK)
class TaskStatusWatcherTest {
	private static final long POLL_INTERVAL = 10L;

	private final UUID taskId = UUIDUtil.randomUUID();
	private final AtomicReference<Optional<TaskStatus<?, ?>>> currentStatus = new AtomicReference<>(Optional.empty());
	private final AtomicReference<RuntimeException> lookupFailure = new AtomicReference<>();
	/**
	 * Status the next lookup switches to after answering - lets a test change the status exactly between two polls.
	 */
	private final AtomicReference<Optional<TaskStatus<?, ?>>> statusAfterNextLookup = new AtomicReference<>();
	private ScheduledThreadPoolExecutor schedulerExecutor;
	private ExecutorService deliveryExecutor;
	private TaskStatusWatcher watcher;

	/**
	 * Creates a status of the watched task.
	 *
	 * @param state    simplified state
	 * @param progress progress in percent
	 * @param failure  public message of a failure, `null` when the task did not fail
	 * @return the status
	 */
	@Nonnull
	private TaskStatus<?, ?> status(@Nonnull TaskSimplifiedState state, int progress, @Nullable String failure) {
		final OffsetDateTime now = OffsetDateTime.now();
		return new TaskStatus<>(
			"BackupTask", "Backup", this.taskId, "catalog", now,
			state == TaskSimplifiedState.WAITING_FOR_PRECONDITION ? null : now,
			state == TaskSimplifiedState.RUNNING || state == TaskSimplifiedState.FINISHED ||
				state == TaskSimplifiedState.FAILED ? now : null,
			state == TaskSimplifiedState.FINISHED ? now : null,
			progress, "settings", null,
			failure, failure == null ? null : "stack trace",
			EnumSet.noneOf(TaskTrait.class)
		);
	}

	@BeforeEach
	void setUp() {
		final EvitaManagementContract management = mock(EvitaManagementContract.class);
		when(management.getTaskStatus(this.taskId)).thenAnswer(
			invocation -> {
				final RuntimeException failure = this.lookupFailure.get();
				if (failure != null) {
					throw failure;
				}
				final Optional<TaskStatus<?, ?>> answer = this.currentStatus.get();
				final Optional<TaskStatus<?, ?>> next = this.statusAfterNextLookup.getAndSet(null);
				if (next != null) {
					this.currentStatus.set(next);
				}
				return answer;
			}
		);
		this.deliveryExecutor = Executors.newSingleThreadExecutor(
			runnable -> {
				final Thread thread = new Thread(runnable, "task-status-watcher-test");
				thread.setDaemon(true);
				return thread;
			}
		);
		this.schedulerExecutor = new ScheduledThreadPoolExecutor(1);
		this.watcher = new TaskStatusWatcher(
			management, new Scheduler(this.schedulerExecutor), this.deliveryExecutor, POLL_INTERVAL
		);
	}

	@AfterEach
	void tearDown() {
		this.watcher.close();
		this.schedulerExecutor.shutdownNow();
		this.deliveryExecutor.shutdownNow();
	}

	@Nested
	@DisplayName("Delivered statuses")
	class DeliveredStatuses {

		@Test
		@DisplayName("should deliver the current status, every change and the terminal status")
		void shouldDeliverTheCurrentStatusEveryChangeAndTheTerminalStatus() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);

			subscriber.awaitItems(1);
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 50, null)));
			subscriber.awaitItems(2);
			TaskStatusWatcherTest.this.currentStatus.set(
				Optional.of(status(TaskSimplifiedState.FINISHED, 100, null))
			);
			subscriber.awaitCompletion();

			assertEquals(10, subscriber.items.get(0).progress());
			assertEquals(50, subscriber.items.get(1).progress());
			assertEquals(TaskSimplifiedState.FINISHED, subscriber.items.getLast().simplifiedState());
			assertNull(subscriber.error.get());
		}

		@Test
		@DisplayName("should deliver an unchanged status only once")
		void shouldDeliverAnUnchangedStatusOnlyOnce() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			subscriber.awaitItems(1);

			// negative wait: several polls happen in this window and none of them may publish anything
			assertFalse(subscriber.moreItems.await(100, TimeUnit.MILLISECONDS));
			assertEquals(1, subscriber.items.size());
		}

		@Test
		@DisplayName("should deliver a failed task as a terminal item rather than an error")
		void shouldDeliverAFailedTaskAsATerminalItem() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			subscriber.awaitItems(1);

			TaskStatusWatcherTest.this.currentStatus.set(
				Optional.of(status(TaskSimplifiedState.FAILED, 10, "Task was cancelled."))
			);
			subscriber.awaitCompletion();

			assertEquals(TaskSimplifiedState.FAILED, subscriber.items.getLast().simplifiedState());
			assertEquals("Task was cancelled.", subscriber.items.getLast().publicExceptionMessage());
			assertNull(subscriber.error.get());
		}

		@Test
		@DisplayName("should deliver the terminal status to a subscriber arriving after the task ended")
		void shouldDeliverTheTerminalStatusToALateSubscriber() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(
				Optional.of(status(TaskSimplifiedState.FINISHED, 100, null))
			);
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);

			subscriber.awaitCompletion();
			assertEquals(1, subscriber.items.size());
			assertEquals(TaskSimplifiedState.FINISHED, subscriber.items.getFirst().simplifiedState());
		}

		@Test
		@DisplayName("should not lose the terminal status to a subscriber that requests slowly")
		void shouldNotLoseTheTerminalStatusToASlowSubscriber() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 1, null)));
			// requests nothing beyond the first item until told to
			final RecordingSubscriber subscriber = new RecordingSubscriber(1);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			subscriber.awaitItems(1);
			for (int i = 2; i < 30; i++) {
				TaskStatusWatcherTest.this.currentStatus.set(
					Optional.of(status(TaskSimplifiedState.RUNNING, i, null))
				);
				// detection widener: lets the timer pick up each intermediate value
				Thread.sleep(POLL_INTERVAL * 2);
			}
			TaskStatusWatcherTest.this.currentStatus.set(
				Optional.of(status(TaskSimplifiedState.FINISHED, 100, null))
			);
			// negative wait: the terminal item must be buffered, not delivered, while nothing is requested
			assertFalse(subscriber.completed.await(100, TimeUnit.MILLISECONDS));

			subscriber.requestAll();
			subscriber.awaitCompletion();
			assertEquals(TaskSimplifiedState.FINISHED, subscriber.items.getLast().simplifiedState());
		}
	}

	@Nested
	@DisplayName("Unknown tasks and lifecycle")
	class UnknownTasksAndLifecycle {

		@Test
		@DisplayName("should end the subscription with an error when the task is not found")
		void shouldEndTheSubscriptionWithAnErrorWhenTheTaskIsNotFound() throws Exception {
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);

			assertTrue(subscriber.errored.await(30, TimeUnit.SECONDS));
			assertInstanceOf(TaskNotFoundException.class, subscriber.error.get());
			assertTrue(subscriber.items.isEmpty());
		}

		@Test
		@DisplayName("should survive a single poll that does not find the task")
		void shouldSurviveASinglePollThatDoesNotFindTheTask() throws Exception {
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			// the first (synchronous) poll misses and the task appears right after it, before the next poll - set
			// from within the lookup, because a test thread setting it races the poll task on a loaded machine
			TaskStatusWatcherTest.this.statusAfterNextLookup.set(
				Optional.of(status(TaskSimplifiedState.RUNNING, 10, null))
			);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);

			subscriber.awaitItems(1);
			assertNull(subscriber.error.get());
		}

		@Test
		@DisplayName("should complete open subscriptions without a terminal item when closed")
		void shouldCompleteOpenSubscriptionsWhenClosed() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			subscriber.awaitItems(1);

			TaskStatusWatcherTest.this.watcher.close();

			subscriber.awaitCompletion();
			assertEquals(TaskSimplifiedState.RUNNING, subscriber.items.getLast().simplifiedState());
		}

		@Test
		@DisplayName("should end the subscription with the error when the status cannot be read")
		void shouldEndTheSubscriptionWhenTheStatusCannotBeRead() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			subscriber.awaitItems(1);

			final IllegalStateException failure = new IllegalStateException("Evita instance is not active!");
			TaskStatusWatcherTest.this.lookupFailure.set(failure);

			assertTrue(subscriber.errored.await(30, TimeUnit.SECONDS));
			assertEquals(failure, subscriber.error.get());
		}

		@Test
		@DisplayName("should stop polling for a subscriber that cancelled")
		void shouldStopPollingForASubscriberThatCancelled() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			subscriber.awaitItems(1);

			subscriber.subscription.get().cancel();
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 50, null)));

			// negative wait: nothing more arrives after the cancellation
			assertFalse(subscriber.moreItems.await(100, TimeUnit.MILLISECONDS));
			assertEquals(1, subscriber.items.size());
		}

		@Test
		@DisplayName("should pause polling when nothing is watched and resume with the next subscription")
		void shouldPausePollingWhenNothingIsWatchedAndResumeWithTheNextSubscription() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			final RecordingSubscriber first = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(first);
			first.awaitItems(1);
			first.subscription.get().cancel();

			// a paused poll task leaves nothing planned and nothing running on the scheduler
			final ScheduledThreadPoolExecutor executor = TaskStatusWatcherTest.this.schedulerExecutor;
			await().atMost(30, TimeUnit.SECONDS)
				.until(() -> executor.getQueue().isEmpty() && executor.getActiveCount() == 0);
			final long completedPolls = executor.getCompletedTaskCount();
			// negative wait: an idle moment between two polls looks the same, but a paused task never runs again
			Thread.sleep(POLL_INTERVAL * 20);
			assertEquals(completedPolls, executor.getCompletedTaskCount());
			assertTrue(executor.getQueue().isEmpty());

			final RecordingSubscriber second = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(second);
			second.awaitItems(1);
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 50, null)));

			second.awaitItems(2);
			assertEquals(50, second.items.getLast().progress());
		}

		@Test
		@DisplayName("should complete the subscription when the scheduler is shut down")
		void shouldCompleteTheSubscriptionWhenTheSchedulerIsShutDown() throws Exception {
			TaskStatusWatcherTest.this.currentStatus.set(Optional.of(status(TaskSimplifiedState.RUNNING, 10, null)));
			TaskStatusWatcherTest.this.schedulerExecutor.shutdownNow();
			final RecordingSubscriber subscriber = new RecordingSubscriber(Long.MAX_VALUE);

			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(subscriber);
			final RecordingSubscriber later = new RecordingSubscriber(Long.MAX_VALUE);
			TaskStatusWatcherTest.this.watcher.watch(TaskStatusWatcherTest.this.taskId).subscribe(later);

			subscriber.awaitCompletion();
			later.awaitCompletion();
			assertEquals(1, subscriber.items.size());
			assertEquals(1, later.items.size());
			assertNull(subscriber.error.get());
			assertNull(later.error.get());
		}
	}

	/**
	 * Subscriber recording every signal.
	 */
	private static final class RecordingSubscriber implements Flow.Subscriber<TaskStatus<?, ?>> {
		private final long initialRequest;
		private final List<TaskStatus<?, ?>> items = new CopyOnWriteArrayList<>();
		private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();
		private final AtomicReference<Throwable> error = new AtomicReference<>();
		private final CountDownLatch completed = new CountDownLatch(1);
		private final CountDownLatch errored = new CountDownLatch(1);
		private final CountDownLatch moreItems = new CountDownLatch(1);
		private final ReentrantLock itemsLock = new ReentrantLock();
		private final Condition itemArrived = this.itemsLock.newCondition();

		RecordingSubscriber(long initialRequest) {
			this.initialRequest = initialRequest;
		}

		@Override
		public void onSubscribe(@Nonnull Flow.Subscription subscription) {
			this.subscription.set(subscription);
			subscription.request(this.initialRequest);
		}

		@Override
		public void onNext(@Nonnull TaskStatus<?, ?> item) {
			this.itemsLock.lock();
			try {
				this.items.add(item);
				this.itemArrived.signalAll();
			} finally {
				this.itemsLock.unlock();
			}
			if (this.items.size() > 1) {
				this.moreItems.countDown();
			}
		}

		@Override
		public void onError(@Nonnull Throwable throwable) {
			this.error.set(throwable);
			this.errored.countDown();
		}

		@Override
		public void onComplete() {
			this.completed.countDown();
		}

		/**
		 * Requests every further item.
		 */
		void requestAll() {
			this.subscription.get().request(Long.MAX_VALUE);
		}

		/**
		 * Waits until at least the given number of items arrived.
		 *
		 * @param count number of items
		 */
		void awaitItems(int count) throws InterruptedException {
			final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
			this.itemsLock.lock();
			try {
				while (this.items.size() < count) {
					final long remaining = deadline - System.nanoTime();
					assertTrue(remaining > 0, "Expected " + count + " items, got " + this.items);
					//noinspection ResultOfMethodCallIgnored
					this.itemArrived.awaitNanos(remaining);
				}
			} finally {
				this.itemsLock.unlock();
			}
		}

		/**
		 * Waits until the subscription completes.
		 */
		void awaitCompletion() throws InterruptedException {
			assertTrue(this.completed.await(30, TimeUnit.SECONDS), "The subscription did not complete.");
		}
	}

}
