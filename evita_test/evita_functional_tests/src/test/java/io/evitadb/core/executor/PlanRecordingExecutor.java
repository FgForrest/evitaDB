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

package io.evitadb.core.executor;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Real executor that records every task planned through it and never lets one fire on its own, so a test can run a
 * planned task at the moment it chooses, on its own thread, and then see what the task planned next.
 *
 * Both one-shot plans ({@link #schedule(Runnable, long, TimeUnit)}) and fixed-rate plans
 * ({@link #scheduleAtFixedRate(Runnable, long, long, TimeUnit)}) are recorded. The superclass receives each of them
 * with a delay - and a period - of one day instead of the requested ones, which no test outlives. Tasks are told
 * apart by identity: a {@link DelayedAsyncTask} hands the scheduler the same runnable instance on every plan, so
 * counting the occurrences of that instance counts how often the task was planned. The superclass routes `execute`
 * and `submit` of a runnable through {@link #schedule(Runnable, long, TimeUnit)}, so those are recorded and held back
 * as well.
 *
 * The threads are daemons, and the executor is shut down by the test that creates it.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class PlanRecordingExecutor extends ScheduledThreadPoolExecutor {
	/**
	 * Delay and period handed to the superclass in place of the requested ones, long enough to never elapse in a test.
	 */
	private static final long NEVER_IN_A_TEST_DAYS = 1L;
	/**
	 * Every task planned so far, in the order of planning, including repeated plans of the same instance.
	 */
	private final List<Runnable> planned = new CopyOnWriteArrayList<>();

	/**
	 * Runs a planned task on the calling thread and keeps whatever it throws inside the run, the way a pool keeps it
	 * inside the task's future, where nobody reads it. A test asserting what the run planned next therefore does not
	 * depend on whether, or how, the run failed.
	 *
	 * @param task the planned task to run
	 */
	public static void runAsScheduled(@Nonnull Runnable task) {
		try {
			task.run();
		} catch (RuntimeException ignored) {
			// the caller asserts what the run planned next, not what it threw
		}
	}

	/**
	 * Creates the executor with one daemon thread, matching the shutdown policies of the production pool.
	 */
	public PlanRecordingExecutor() {
		super(1, Thread.ofPlatform().name("plan-recording-executor").daemon(true).factory());
		setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
		setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
		setRemoveOnCancelPolicy(true);
	}

	/**
	 * Returns the task that was planned first.
	 *
	 * @return the first planned task
	 * @throws IllegalStateException when nothing has been planned yet
	 */
	@Nonnull
	public Runnable getFirstPlanned() {
		if (this.planned.isEmpty()) {
			throw new IllegalStateException("No task has been planned yet.");
		}
		return this.planned.getFirst();
	}

	/**
	 * Returns a task by its zero-based position in the sequence of plans, including any repeated plans.
	 *
	 * @param index the position of the plan to retrieve
	 * @return the runnable originally submitted at that position
	 * @throws IndexOutOfBoundsException when that position has not been planned
	 */
	@Nonnull
	public Runnable getPlanned(int index) {
		return this.planned.get(index);
	}

	/**
	 * Counts how many times exactly this task instance has been planned.
	 *
	 * @param task the task instance to look for, compared by identity
	 * @return the number of plans of the task, zero when it has never been planned
	 */
	public int countPlans(@Nonnull Runnable task) {
		int count = 0;
		for (final Runnable plannedTask : this.planned) {
			if (plannedTask == task) {
				count++;
			}
		}
		return count;
	}

	/**
	 * Records the command and plans it one day ahead; the requested delay is replaced, so the command never fires
	 * within a test unless the test runs it itself.
	 *
	 * @param command the task to plan
	 * @param delay   the requested delay, ignored
	 * @param unit    the unit of the requested delay, ignored
	 * @return the future of the command, planned one day ahead
	 */
	@Nonnull
	@Override
	public ScheduledFuture<?> schedule(@Nonnull Runnable command, long delay, @Nonnull TimeUnit unit) {
		this.planned.add(command);
		return super.schedule(command, NEVER_IN_A_TEST_DAYS, TimeUnit.DAYS);
	}

	/**
	 * Records the command and plans it at a fixed rate of one day, first one day ahead; the requested initial delay
	 * and period are both replaced, so the command never fires within a test unless the test runs it itself.
	 *
	 * @param command      the task to plan
	 * @param initialDelay the requested delay of the first run, ignored
	 * @param period       the requested period, ignored
	 * @param unit         the unit of the requested delay and period, ignored
	 * @return the future of the command, planned one day ahead with a period of one day
	 */
	@Nonnull
	@Override
	public ScheduledFuture<?> scheduleAtFixedRate(
		@Nonnull Runnable command, long initialDelay, long period, @Nonnull TimeUnit unit
	) {
		this.planned.add(command);
		return super.scheduleAtFixedRate(command, NEVER_IN_A_TEST_DAYS, NEVER_IN_A_TEST_DAYS, TimeUnit.DAYS);
	}
}
