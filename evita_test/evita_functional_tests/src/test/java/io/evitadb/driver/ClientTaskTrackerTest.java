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

package io.evitadb.driver;

import io.evitadb.api.EvitaManagementContract;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.api.task.TaskStatus.TaskTrait;
import io.evitadb.test.TestConstants;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.lang.ref.Reference;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.evitadb.test.TestTags.DRIVER;
import static io.evitadb.test.TestTags.MANAGEMENT;

/**
 * This test verifies the functionality of the ClientTaskTracker class.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@DisplayName("Client task tracker")
@Tag(DRIVER)
@Tag(MANAGEMENT)
class ClientTaskTrackerTest implements TestConstants {
	final EvitaManagementContract evitaClientMock = Mockito.mock(EvitaManagementContract.class);
	private final ClientTaskTracker tested = new ClientTaskTracker(this.evitaClientMock, 100, 1);

	@Test
	void shouldTrackTaskUntilFinished() throws ExecutionException, InterruptedException, TimeoutException {
		final ClientTask<Void, Boolean> task = this.tested.createTask(
			new TaskStatus<>(
				"whatever", "whatever", UUIDUtil.randomUUID(), TEST_CATALOG,
				OffsetDateTime.now(), OffsetDateTime.now(), null, null, 0,
				null, null, null, null,
				EnumSet.noneOf(TaskTrait.class)
			)
		);
		assertEquals(TaskSimplifiedState.QUEUED, task.getStatus().simplifiedState());

		Mockito.when(this.evitaClientMock.getTaskStatuses(ArgumentMatchers.any()))
			.thenReturn(List.of(
				new TaskStatus<>(
					"whatever", "whatever", task.getStatus().taskId(), TEST_CATALOG,
					OffsetDateTime.now(), OffsetDateTime.now(), OffsetDateTime.now(), OffsetDateTime.now(), 0,
					null, true, null, null,
					EnumSet.noneOf(TaskTrait.class)
				)
			));

		assertTrue(task.getFutureResult().get(10, TimeUnit.SECONDS));
	}

	@Test
	void shouldCancelTask() {
		Mockito.doAnswer(
			invocation -> List.of()
		).when(this.evitaClientMock).getTaskStatuses(ArgumentMatchers.any());

		final ClientTask<Void, Boolean> task = this.tested.createTask(
			new TaskStatus<>(
				"whatever", "whatever", UUIDUtil.randomUUID(), TEST_CATALOG,
				OffsetDateTime.now(), OffsetDateTime.now(), null, null, 0,
				null, null, null, null,
				EnumSet.noneOf(TaskTrait.class)
			)
		);
		assertEquals(TaskSimplifiedState.QUEUED, task.getStatus().simplifiedState());
		task.cancel();

		// cancelling on the client should trigger cancelling the task on the server
		Mockito.verify(this.evitaClientMock).cancelTask(task.getStatus().taskId());

		assertThrows(
			CancellationException.class,
			() -> task.getFutureResult().get(10, TimeUnit.SECONDS)
		);
	}

	/**
	 * The request thread drains the first batch while the scheduled refresh drains the last entry.
	 * Both batches are complete, so the request must finish even though its original count cannot be reached.
	 *
	 * @throws Exception when a worker fails or a synchronization point times out
	 */
	@Test
	@DisplayName("Should finish purging when the refresh drains the rest of the queue")
	void shouldFinishPurgingWhenRefreshDrainsTheRestOfTheQueue() throws Exception {
		final int batchSize = 512;
		final CountDownLatch refreshStarted = new CountDownLatch(1);
		final CountDownLatch firstBatchDrained = new CountDownLatch(1);
		final CountDownLatch lastEntryDrained = new CountDownLatch(1);
		Mockito.when(this.evitaClientMock.getTaskStatuses(ArgumentMatchers.any(UUID[].class))).thenAnswer(call -> {
			refreshStarted.countDown();
			awaitPurgeStep(firstBatchDrained);
			return List.of();
		});

		try (
			final ClientTaskTracker tracker = new ClientTaskTracker(
				this.evitaClientMock, batchSize + 1, (int) TimeUnit.DAYS.toMillis(1)
			);
			final ExecutorService caller = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon(true).factory())
		) {
			final ClientTask<String, Boolean> first = tracker.createTask(purgeGate(() -> {
				firstBatchDrained.countDown();
				awaitPurgeStep(lastEntryDrained);
			}));
			awaitPurgeStep(refreshStarted);
			final TaskStatus<String, Boolean> queued = new TaskStatus<>(
				"test", "test", UUIDUtil.randomUUID(), TEST_CATALOG, OffsetDateTime.now(), OffsetDateTime.now(),
				null, null, 0, "settings", null, null, null, EnumSet.noneOf(TaskTrait.class)
			);
			for (int i = 1; i < batchSize; i++) {
				tracker.createTask(queued).discard();
			}
			final ClientTask<String, Boolean> last = tracker.createTask(purgeGate(lastEntryDrained::countDown));

			final Future<ClientTask<String, Boolean>> request = caller.submit(() -> tracker.createTask(queued));
			try {
				awaitPurgeStep(lastEntryDrained);
				assertNotNull(request.get(30, TimeUnit.SECONDS));
			} catch (TimeoutException timeout) {
				// Give the old loop its missing entry so the timed-out worker can exit before the test does.
				final ClientTask<String, Boolean> rescue = tracker.createTask(queued);
				try {
					request.get(30, TimeUnit.SECONDS);
				} finally {
					Reference.reachabilityFence(rescue);
				}
				throw new AssertionError("The request kept purging after the refresh emptied the queue.", timeout);
			} finally {
				Reference.reachabilityFence(first);
				Reference.reachabilityFence(last);
			}
		}
	}

	/**
	 * Creates a queued status that becomes finished when the drainer checks the removed task.
	 *
	 * @param onFinished action run from the finished-time accessor, after the task leaves the queue
	 * @return the status used to coordinate the drainers
	 */
	@Nonnull
	private static TaskStatus<String, Boolean> purgeGate(@Nonnull Runnable onFinished) {
		final TaskStatus<String, Boolean> status = Mockito.mock();
		final OffsetDateTime finished = OffsetDateTime.now();
		Mockito.when(status.taskId()).thenReturn(UUIDUtil.randomUUID());
		Mockito.when(status.simplifiedState()).thenReturn(TaskSimplifiedState.QUEUED);
		Mockito.when(status.finished()).thenAnswer(call -> {
			onFinished.run();
			return finished;
		});
		return status;
	}

	/**
	 * Waits for the other caller to reach its purge step.
	 *
	 * @param step latch identifying the required step
	 */
	private static void awaitPurgeStep(@Nonnull CountDownLatch step) {
		try {
			assertTrue(step.await(30, TimeUnit.SECONDS), "The other caller did not reach its purge step.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError("Interrupted while waiting for the other purge caller.", e);
		}
	}
}
