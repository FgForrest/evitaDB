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

package io.evitadb.core.transaction;

import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.TransactionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;

/**
 * Unit tests for {@link PendingCommitProgressRegistry}. The registry serves three purposes:
 *
 * 1. **Fan-out to greedy batches** — when a trunk-incorporation batch advances the live catalog
 *    past several transaction versions, the registry is used to complete
 *    {@link CommitBehavior#WAIT_FOR_CHANGES_VISIBLE} for every record in the range immediately
 *    instead of waiting for the publisher to re-deliver each trunk task.
 * 2. **Watchdog for lost records** — a periodic sweep fails records the pipeline made no progress
 *    towards, or moved past, for longer than a bound, surfacing a descriptive exception to clients
 *    instead of a silent hang.
 * 3. **Shutdown safety net** — [PendingCommitProgressRegistry#failAllPending] fails every still
 *    registered record when the transaction manager is closed.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("PendingCommitProgressRegistry — in-flight index and watchdog for CommitProgressRecords")
@Tag(ENGINE)
@Tag(TRANSACTION)
class PendingCommitProgressRegistryTest {

	/**
	 * Executor that runs tasks synchronously on the calling thread — simplifies assertions about
	 * async completion order.
	 */
	private static final Executor SYNCHRONOUS = Runnable::run;

	/**
	 * Pre-completes the upstream stages of a record so the chain from `onWalAppended` is ready and
	 * any later `complete(WAIT_FOR_CHANGES_VISIBLE, ...)` call resolves synchronously.
	 */
	private static void preCompleteUpstreamStages(CommitProgressRecord record, CommitVersions versions) {
		record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, SYNCHRONOUS);
		record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, SYNCHRONOUS);
	}

	@Nested
	@DisplayName("Auto-deregistration on completion")
	class AutoDeregistrationTest {

		@Test
		@DisplayName("should remove record from the registry when onChangesVisible completes")
		void shouldRemoveRecordFromRegistryOnChangesVisibleCompletion() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);

			registry.register(5L, record, versions);
			assertEquals(1, registry.size(), "record must be tracked after registration");

			// complete all stages — auto-deregister on stage 3 completion
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, SYNCHRONOUS);

			assertEquals(
				0,
				registry.size(),
				"successful completion of onChangesVisible must auto-remove the record"
			);
		}

		@Test
		@DisplayName("should remove record from the registry when record fails exceptionally")
		void shouldRemoveRecordFromRegistryOnExceptionalCompletion() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(7L, 1);

			registry.register(7L, record, versions);
			assertEquals(1, registry.size());

			record.completeExceptionally(new RuntimeException("pipeline failure"));

			assertEquals(
				0,
				registry.size(),
				"exceptional completion must also auto-remove the record from the registry"
			);
		}
	}

	@Nested
	@DisplayName("Greedy-batch fan-out via completeChangesVisibleInRange")
	class FanOutTest {

		/**
		 * The hot-path scenario: trunk incorporation has just processed a greedy batch that advanced
		 * the live catalog from `v=100` to `v=105`. Records for `v=101..105` are still in the
		 * registry and semantically visible — the fan-out must complete their
		 * {@link CommitBehavior#WAIT_FOR_CHANGES_VISIBLE} stage so clients are unblocked immediately.
		 */
		@Test
		@DisplayName("should complete WAIT_FOR_CHANGES_VISIBLE for every record in the range")
		void shouldCompleteChangesVisibleForRecordsInRange() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord r101 = new CommitProgressRecord();
			final CommitProgressRecord r105 = new CommitProgressRecord();
			final CommitVersions v101 = new CommitVersions(101L, 1);
			final CommitVersions v105 = new CommitVersions(105L, 1);

			registry.register(101L, r101, v101);
			registry.register(105L, r105, v105);
			preCompleteUpstreamStages(r101, v101);
			preCompleteUpstreamStages(r105, v105);

			// batch advanced from v=100 to v=105 — fan out to (100, 105]
			registry.completeChangesVisibleInRange(100L, 105L, SYNCHRONOUS);

			assertTrue(
				r101.isCompletedSuccessfully(),
				"record at the lower bound of the range must be completed successfully"
			);
			assertTrue(
				r105.isCompletedSuccessfully(),
				"record at the upper bound of the range (inclusive) must also be completed"
			);
			assertEquals(
				0, registry.size(),
				"all fanned-out records must auto-deregister after completion"
			);
		}

		@Test
		@DisplayName("should exclude records at the lower bound (exclusive) and above the upper bound")
		void shouldExcludeRecordsOutsideTheRange() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord lowBound = new CommitProgressRecord();
			final CommitProgressRecord inside = new CommitProgressRecord();
			final CommitProgressRecord aboveHigh = new CommitProgressRecord();
			final CommitVersions vLow = new CommitVersions(100L, 1);
			final CommitVersions vIn = new CommitVersions(103L, 1);
			final CommitVersions vHigh = new CommitVersions(110L, 1);

			registry.register(100L, lowBound, vLow);
			registry.register(103L, inside, vIn);
			registry.register(110L, aboveHigh, vHigh);
			preCompleteUpstreamStages(inside, vIn);

			registry.completeChangesVisibleInRange(100L, 105L, SYNCHRONOUS);

			assertFalse(
				lowBound.isDone(),
				"record at the exclusive lower bound must not be touched — the current trunk task's " +
					"record is completed separately and already auto-deregistered"
			);
			assertTrue(
				inside.isCompletedSuccessfully(),
				"record strictly inside the range must be completed"
			);
			assertFalse(
				aboveHigh.isDone(),
				"record above the upper bound must not be touched — those versions have not yet " +
					"been incorporated"
			);
			assertEquals(
				2, registry.size(),
				"only the inside record should have been removed; boundary records remain registered"
			);
		}

		@Test
		@DisplayName("should be a no-op when the range is empty")
		void shouldBeNoOpWhenRangeIsEmpty() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);

			registry.register(5L, record, versions);

			// identical bounds → empty range (exclusive lower == inclusive upper)
			registry.completeChangesVisibleInRange(5L, 5L, SYNCHRONOUS);
			// inverted bounds → empty range
			registry.completeChangesVisibleInRange(10L, 5L, SYNCHRONOUS);

			assertFalse(record.isDone(), "no record should be touched for an empty or inverted range");
			assertEquals(1, registry.size());
		}

		/**
		 * Idempotency matters because the publisher will still deliver trunk tasks for every version
		 * in the batch, each of which calls `complete(WAIT_FOR_CHANGES_VISIBLE, ...)` on the same
		 * record. {@link CommitProgressRecord} itself guards against double completion; the registry
		 * just has to not blow up on already-done records in the range.
		 */
		@Test
		@DisplayName("should be idempotent when the record is already completed")
		void shouldBeIdempotentWhenRecordAlreadyCompleted() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(50L, 1);

			registry.register(50L, record, versions);
			// upstream pipeline completed the record ahead of our fan-out
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, SYNCHRONOUS);
			// auto-deregister already removed the entry, but we still want the call to be a no-op

			registry.completeChangesVisibleInRange(0L, 100L, SYNCHRONOUS);

			assertTrue(
				record.isCompletedSuccessfully(),
				"already-completed record must not be overwritten by a follow-up fan-out"
			);
		}
	}

	@Nested
	@DisplayName("Visibility claim shared by trunk tasks, fan-out and failures")
	class VisibilityClaimTest {

		@Test
		@DisplayName("should settle a record the registry does not hold directly")
		void shouldSettleARecordTheRegistryDoesNotHoldDirectly() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord completed = new CommitProgressRecord();
			final CommitProgressRecord failed = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			preCompleteUpstreamStages(completed, versions);

			registry.completeChangesVisible(completed, versions, SYNCHRONOUS);
			registry.failChangesVisible(5L, failed, new TransactionException("trunk task failed"));

			assertTrue(completed.isCompletedSuccessfully(), "an unregistered record must be completed directly");
			assertTrue(failed.isCompletedExceptionally(), "an unregistered record must be failed directly");
		}

		@Test
		@DisplayName("should complete only the passed record when another record holds its version")
		void shouldCompleteOnlyThePassedRecordWhenAnotherHoldsItsVersion() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord registered = new CommitProgressRecord();
			final CommitProgressRecord passed = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, registered, versions);
			preCompleteUpstreamStages(passed, versions);

			registry.completeChangesVisible(passed, versions, SYNCHRONOUS);

			assertTrue(passed.isCompletedSuccessfully());
			assertFalse(registered.isDone(), "the record registered under the version is not the one completed");
			assertEquals(1, registry.size());
		}

		/**
		 * A publisher completes visibility by its trunk task while the range fan-out of another publisher covers the
		 * same version. Termination runs before the future completion is queued, so only the shared claim keeps the
		 * session from being terminated twice while that completion waits for the request executor.
		 */
		@Test
		@DisplayName("should run session termination once when the trunk task and the fan-out both complete")
		void shouldRunTerminationOnceWhenTheTrunkTaskAndTheFanOutBothComplete() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final AtomicInteger terminations = new AtomicInteger();
			final CommitProgressRecord record = new CommitProgressRecord(
				(committedVersions, failure) -> terminations.incrementAndGet()
			);
			final CommitVersions versions = new CommitVersions(5L, 1);
			final List<Runnable> queued = new ArrayList<>(1);
			registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);

			registry.completeChangesVisible(record, versions, queued::add);
			registry.completeChangesVisibleInRange(4L, 5L, SYNCHRONOUS);
			queued.forEach(Runnable::run);

			assertEquals(1, terminations.get(), "the second completion must find the claim taken");
			assertTrue(record.isCompletedSuccessfully());
		}

		@Test
		@DisplayName("should keep a claimed success when the trunk task reports a failure afterwards")
		void shouldKeepAClaimedSuccessWhenTheTrunkTaskReportsAFailureAfterwards() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final AtomicInteger terminations = new AtomicInteger();
			final CommitProgressRecord record = new CommitProgressRecord(
				(committedVersions, failure) -> terminations.incrementAndGet()
			);
			final CommitVersions versions = new CommitVersions(5L, 1);
			final List<Runnable> queued = new ArrayList<>(1);
			registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);

			registry.completeChangesVisible(record, versions, queued::add);
			registry.failChangesVisible(5L, record, new TransactionException("propagation failed late"));
			queued.forEach(Runnable::run);

			assertEquals(1, terminations.get(), "the failure must not terminate the session a second time");
			assertTrue(record.isCompletedSuccessfully(), "the success that claimed the record first must stand");
		}
	}

	@Nested
	@DisplayName("Watchdog for lost records via sweepStalledRecords")
	class StalledSweepTest {

		/**
		 * The bound every case sweeps with - the default `safetyDeadlineMs()` of the transaction manager.
		 */
		private static final Duration MAX_STALL = Duration.ofSeconds(100);
		/**
		 * The live view of every case that has not reached the swept records yet.
		 */
		private static final long LIVE_VERSION_BELOW = 4L;

		/**
		 * The time the registry reads, moved by each case at will.
		 */
		private long nowNanos;
		/**
		 * The registry reading {@link #nowNanos}.
		 */
		private final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry(() -> this.nowNanos);

		/**
		 * Moves the time the registry reads to the given number of seconds after its creation.
		 *
		 * @param seconds the seconds since the creation of the registry
		 */
		private void at(long seconds) {
			this.nowNanos = TimeUnit.SECONDS.toNanos(seconds);
		}

		/**
		 * The core watchdog scenario: the pipeline took nothing up for the whole bound, so every record waiting
		 * in it is lost and is failed with a descriptive exception instead of hanging its client.
		 */
		@Test
		@DisplayName("should fail every record the pipeline made no progress towards for the whole bound")
		void shouldFailRecordsThePipelineMadeNoProgressTowards() {
			final CommitProgressRecord first = new CommitProgressRecord();
			final CommitProgressRecord second = new CommitProgressRecord();
			at(0);
			this.registry.register(5L, first, new CommitVersions(5L, 1));
			at(10);
			this.registry.register(6L, second, new CommitVersions(6L, 1));

			at(110);
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, LIVE_VERSION_BELOW);

			assertEquals(2, failed, "both records waiting in the stalled pipeline must be failed");
			for (CommitProgressRecord record : new CommitProgressRecord[]{first, second}) {
				final CompletableFuture<CommitVersions> changesVisible = record.onChangesVisible().toCompletableFuture();
				final ExecutionException ex = assertThrows(
					ExecutionException.class,
					() -> changesVisible.get(1, TimeUnit.SECONDS)
				);
				assertInstanceOf(
					TransactionException.class,
					ex.getCause(),
					"the sweep must raise a TransactionException so the failure is clearly identifiable"
				);
				assertTrue(
					ex.getCause().getMessage().contains("without the transaction pipeline making any progress"),
					"the failure must name the stall: " + ex.getCause().getMessage()
				);
			}
			assertEquals(0, this.registry.size(), "swept records must be purged from the registry");
		}

		@Test
		@DisplayName("should leave records registered for less than the bound untouched")
		void shouldLeaveYoungRecordsUntouched() {
			final CommitProgressRecord record = new CommitProgressRecord();
			at(0);
			this.registry.register(5L, record, new CommitVersions(5L, 1));

			this.nowNanos = MAX_STALL.toNanos() - 1;
			// even a live view that has reached the record does not make a young record lost
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, 5L);

			assertEquals(0, failed, "nothing should be failed when all records are younger than the bound");
			assertFalse(record.isDone(), "a record younger than the bound must not be touched by the sweep");
			assertEquals(1, this.registry.size(), "young records must remain registered for the next sweep cycle");
		}

		/**
		 * A single large transaction can take longer to replay than the bound on a loaded host. Failing it would
		 * tell the client its commit was lost while the pipeline goes on to incorporate it - so every progress
		 * report restarts the bound, and only a pipeline that stops advancing fails the record.
		 */
		@Test
		@DisplayName("should spare a record for as long as the pipeline keeps making progress")
		void shouldSpareRecordsWhileThePipelineProgresses() {
			final CommitProgressRecord record = new CommitProgressRecord();
			at(0);
			this.registry.register(5L, record, new CommitVersions(5L, 1));

			for (long second = 50; second <= 500; second += 50) {
				at(second);
				this.registry.recordPipelineProgress();
				assertEquals(
					0, this.registry.sweepStalledRecords(MAX_STALL, LIVE_VERSION_BELOW),
					"a record must not be failed " + second + "s after its registration while the pipeline progresses"
				);
			}
			assertFalse(record.isDone(), "a record the pipeline keeps working towards must stay pending");

			// the pipeline stops advancing at 500s - the record is lost once the bound passes
			at(599);
			assertEquals(0, this.registry.sweepStalledRecords(MAX_STALL, LIVE_VERSION_BELOW));
			at(600);
			assertEquals(1, this.registry.sweepStalledRecords(MAX_STALL, LIVE_VERSION_BELOW));
			assertTrue(record.isCompletedExceptionally(), "a record the pipeline stopped advancing towards is lost");
		}

		/**
		 * A session creates its record when it opens, so the record's own start time includes everything the
		 * session did before it committed. The bound starts with the registration - the moment the pipeline
		 * takes the record over - or a long session would be failed as soon as its commit entered the pipeline.
		 */
		@Test
		@DisplayName("should not count the time the session spent before it committed")
		void shouldMeasureFromTheRegistrationRatherThanFromTheSessionStart() {
			final CommitProgressRecord recordOfLongSession = new CommitProgressRecord() {
				@Nonnull
				@Override
				public OffsetDateTime getCommitStartTime() {
					return OffsetDateTime.now().minusDays(1);
				}
			};
			at(1_000);
			this.registry.register(5L, recordOfLongSession, new CommitVersions(5L, 1));

			at(1_001);
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, LIVE_VERSION_BELOW);

			assertEquals(0, failed, "a record registered a second ago must not be failed");
			assertFalse(recordOfLongSession.isDone(), "the age of the session must not make its commit look lost");
		}

		/**
		 * Progress of the pipeline spares only records it is still working towards. One the live view has
		 * already reached was skipped by its completion path, and no amount of further progress repairs that.
		 */
		@Test
		@DisplayName("should fail a record the live view moved past although the pipeline keeps making progress")
		void shouldFailRecordsTheLiveViewMovedPast() {
			final CommitProgressRecord skipped = new CommitProgressRecord();
			final CommitProgressRecord waiting = new CommitProgressRecord();
			at(0);
			this.registry.register(5L, skipped, new CommitVersions(5L, 1));
			this.registry.register(8L, waiting, new CommitVersions(8L, 1));

			at(100);
			this.registry.recordPipelineProgress();
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, 6L);

			assertEquals(1, failed, "only the record the live view moved past must be failed");
			final ExecutionException ex = assertThrows(
				ExecutionException.class,
				() -> skipped.onChangesVisible().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertTrue(
				ex.getCause().getMessage().contains("the live view has already moved past it"),
				"the failure must name the skipped completion: " + ex.getCause().getMessage()
			);
			assertFalse(waiting.isDone(), "a record above the live view is still being worked towards");
			assertEquals(1, this.registry.size(), "the record still being worked towards must stay registered");
		}

		/**
		 * If a record already completed between registration and sweep, the sweep should harvest the
		 * stale entry without calling `completeExceptionally` — the record is already done, the
		 * whenComplete auto-deregister callback may not have fired yet (observed between threads), or
		 * the sweep raced with a late removal.
		 */
		@Test
		@DisplayName("should remove already-completed entries without overwriting them")
		void shouldRemoveAlreadyCompletedEntriesWithoutOverwriting() {
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			at(0);
			this.registry.register(5L, record, versions);
			// complete the record successfully before the sweep — the auto-deregister should have
			// already removed it, but the test also verifies the sweep is robust to races
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, SYNCHRONOUS);

			at(1_000);
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, LIVE_VERSION_BELOW);

			assertEquals(0, failed, "already-completed record must not be counted as failed");
			assertTrue(
				record.isCompletedSuccessfully(),
				"a record that completed successfully before the sweep must stay successful"
			);
		}

		/** Recovery measures time since publication even when the record was registered much earlier. */
		@Test
		@DisplayName("The watchdog allows a full delivery interval after publication")
		void shouldSpareAQueuedPublicationWithinTheStallBound() {
			final CommitProgressRecord record = new CommitProgressRecord();
			at(0);
			this.registry.register(5L, record, new CommitVersions(5L, 1));
			at(101);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			this.registry.claimPublication(4L, 5L, submission, ignored -> {});
			submission.complete(null);
			assertEquals(0, this.registry.sweepStalledRecords(MAX_STALL, 5L));
			assertFalse(record.isDone());
			at(202);
			assertEquals(0, this.registry.sweepStalledRecords(MAX_STALL, 5L));
			assertTrue(record.isCompletedSuccessfully());
		}

		/**
		 * A round that has just made a record visible claims its success, runs the session termination and queues the
		 * completion of the future on the request executor. A sweep landing before that executor runs it sees an old
		 * record the live view has reached - and failing it would report a visible commit, whose session already ended
		 * as successful, as lost.
		 */
		@Test
		@DisplayName("should spare a record whose visibility completion is queued")
		void shouldSpareARecordWhoseVisibilityCompletionIsQueued() {
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			final List<Runnable> queued = new ArrayList<>(1);
			at(0);
			this.registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);

			at(101);
			this.registry.completeChangesVisibleInRange(4L, 5L, queued::add);
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, 5L);

			assertEquals(0, failed, "a record whose successful completion is merely queued must not be failed");
			queued.forEach(Runnable::run);
			assertTrue(record.isCompletedSuccessfully(), "the queued completion must settle the record successfully");
		}

		/**
		 * Publication confirms the commit even when neither the WAL notification nor the queued visibility
		 * notification reaches the client. A late executor task must leave the watchdog's result intact.
		 */
		@Test
		@DisplayName("should terminate a published session successfully before failing its queued visibility")
		void shouldTerminatePublishedSessionWhenWalAndVisibilityNotificationsAreLost() {
			final CommitVersions versions = new CommitVersions(5L, 1);
			final List<Runnable> queued = new ArrayList<>(1);
			final List<String> events = new ArrayList<>(3);
			final CommitProgressRecord record = new CommitProgressRecord((committed, failure) ->
				events.add(committed == versions && failure == null ? "committed" : "unexpected outcome")
			);
			record.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions);
			record.onWalAppended().whenComplete((result, failure) -> events.add("wal"));
			record.onChangesVisible().whenComplete((result, failure) -> events.add("visibility"));

			at(0);
			this.registry.register(5L, record, versions);
			this.registry.completeChangesVisibleInRange(4L, 5L, queued::add);
			assertTrue(events.isEmpty());
			assertEquals(1, queued.size());

			at(101);
			assertEquals(1, this.registry.sweepStalledRecords(MAX_STALL, 5L));
			assertEquals(List.of("wal", "committed", "visibility"), events);
			queued.getFirst().run();
			assertEquals(3, events.size());
			assertTrue(record.onWalAppended().toCompletableFuture().isCompletedExceptionally());
			assertTrue(record.onChangesVisible().toCompletableFuture().isCompletedExceptionally());
			assertEquals(0, this.registry.size());
		}

		/**
		 * A queued completion the request executor never runs - one a shut-down executor dropped, or one stuck behind
		 * a blocked client callback - leaves the client waiting, so the sweep still fails it once it has not run for
		 * the whole bound.
		 */
		@Test
		@DisplayName("should fail a queued visibility completion that has not run for the whole bound")
		void shouldFailAQueuedVisibilityCompletionThatNeverRan() {
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			final List<Runnable> queued = new ArrayList<>(1);
			at(0);
			this.registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);
			at(101);
			this.registry.completeChangesVisibleInRange(4L, 5L, queued::add);

			at(201);
			final int failed = this.registry.sweepStalledRecords(MAX_STALL, 5L);

			assertEquals(1, failed, "a queued completion that has not run for the whole bound is stranded");
			assertTrue(record.onChangesVisible().toCompletableFuture().isCompletedExceptionally());
		}
	}

	/**
	 * Every way in which the pipeline ends its work on a registered record.
	 */
	private enum PipelineEnd {
		TRUNK_TASK((registry, record) ->
			registry.completeChangesVisible(record, new CommitVersions(5L, 1), SYNCHRONOUS)),
		FAILED_TRUNK_TASK((registry, record) ->
			registry.failChangesVisible(5L, record, new TransactionException("trunk task failed"))),
		RANGE_FAN_OUT((registry, record) -> registry.completeChangesVisibleInRange(4L, 5L, SYNCHRONOUS)),
		STALLED((registry, record) -> registry.sweepStalledRecords(Duration.ZERO, 4L)),
		PASSED_BY_LIVE_VIEW((registry, record) -> registry.sweepStalledRecords(Duration.ZERO, 5L)),
		SUSPENSION((registry, record) -> registry.failAllPending("the catalog has been suspended")),
		SHUTDOWN((registry, record) ->
			registry.failAllPendingAndLaterRegistrations("the transaction manager is being closed"));

		private final BiConsumer<PendingCommitProgressRegistry, CommitProgressRecord> action;

		PipelineEnd(@Nonnull BiConsumer<PendingCommitProgressRegistry, CommitProgressRecord> action) {
			this.action = action;
		}
	}

	/**
	 * A client may complete the stage it received, for example by `orTimeout` when it stops waiting. The commit goes
	 * on, and the registry is the only one left to end a session whose commit the pipeline has dropped.
	 */
	@Nested
	@DisplayName("Client that completed the visibility itself")
	class ClientCompletedVisibilityTest {

		private final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
		private final CommitVersions versions = new CommitVersions(5L, 1);
		private final CommitVersions clientVersions = new CommitVersions(99L, 99);
		private final AtomicInteger terminations = new AtomicInteger();
		private final CommitProgressRecord record = new CommitProgressRecord(
			(committedVersions, failure) -> this.terminations.incrementAndGet()
		);

		/**
		 * @param end the mechanism that handles the missing WAL notification
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = PipelineEnd.class, names = {"PASSED_BY_LIVE_VIEW", "SHUTDOWN"})
		@DisplayName("Publication allows a WAL-bound session to end after its WAL notification is lost")
		void shouldTerminateWalBoundSessionWhenVisibilityArrivesFirst(@Nonnull PipelineEnd end) {
			final AtomicInteger calls = new AtomicInteger();
			final CompletableFuture<CommitVersions> terminated = new CompletableFuture<>();
			final CommitProgressRecord walBound = new CommitProgressRecord((versions, failure) -> {
				calls.incrementAndGet();
				if (failure == null) {
					terminated.complete(versions);
				} else {
					terminated.completeExceptionally(failure);
				}
			});
			walBound.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			this.registry.register(5L, walBound, this.versions);
			walBound.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, this.versions);
			final CompletableFuture<CommitVersions> visible = walBound.onChangesVisible().toCompletableFuture();
			assertThrows(ExecutionException.class, () -> visible.orTimeout(1, TimeUnit.MILLISECONDS)
				.get(30, TimeUnit.SECONDS));
			this.registry.completeChangesVisibleInRange(4L, 5L, SYNCHRONOUS);
			assertEquals(0, calls.get());

			end.action.accept(this.registry, walBound);
			end.action.accept(this.registry, walBound);

			assertEquals(1, calls.get());
			assertSame(this.versions, terminated.join());
			assertEquals(0, this.registry.size());
			assertTrue(walBound.onWalAppended().toCompletableFuture().isCompletedExceptionally());
			assertTrue(visible.isCompletedExceptionally());
		}

		/**
		 * The client gives up once the pipeline has written the commit.
		 *
		 * @param end how the pipeline ends its work on the record
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PipelineEnd.class)
		@DisplayName("should terminate the session once the pipeline ends its work on the record")
		void shouldTerminateSessionWhenPipelineEnds(@Nonnull PipelineEnd end) {
			this.registry.register(5L, this.record, this.versions);
			preCompleteUpstreamStages(this.record, this.versions);
			this.record.onChangesVisible().toCompletableFuture().complete(this.clientVersions);
			assertEquals(0, this.terminations.get(), "the pipeline has not finished yet");

			end.action.accept(this.registry, this.record);

			assertEquals(1, this.terminations.get(), "calls of the session termination");
			assertSame(this.clientVersions, this.record.onChangesVisible().toCompletableFuture().join());
			assertEquals(0, this.registry.size(), "a settled record must leave the registry");
		}

		/**
		 * The client may give up before the conflict resolution has assigned a version to the commit.
		 *
		 * @param end how the pipeline ends its work on the record
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PipelineEnd.class)
		@DisplayName("should terminate the session of a client that gave up before the registration")
		void shouldTerminateSessionWhenClientGaveUpBeforeRegistration(@Nonnull PipelineEnd end) {
			this.record.onChangesVisible().toCompletableFuture().complete(this.clientVersions);
			this.registry.register(5L, this.record, this.versions);
			preCompleteUpstreamStages(this.record, this.versions);

			end.action.accept(this.registry, this.record);

			assertEquals(1, this.terminations.get(), "calls of the session termination");
			assertEquals(0, this.registry.size(), "a settled record must leave the registry");
		}

		/**
		 * Nothing is left to do for a session that ended with an earlier stage.
		 */
		@Test
		@DisplayName("should drop the record at once when its session has been terminated already")
		void shouldDropRecordWhenSessionTerminatedAlready() {
			this.record.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			this.registry.register(5L, this.record, this.versions);
			preCompleteUpstreamStages(this.record, this.versions);
			assertEquals(1, this.terminations.get());

			this.record.onChangesVisible().toCompletableFuture().complete(this.clientVersions);

			assertEquals(0, this.registry.size(), "a settled record must leave the registry");
		}
	}

	@Nested
	@DisplayName("Fail-all-pending (shutdown path)")
	class FailAllPendingTest {

		/**
		 * The shutdown scenario: the executor accepts a completion task that is later dropped by
		 * `shutdownNow`, or the transaction manager is closed while transactions are still in flight.
		 * In both cases the pipeline will never complete the affected records, so
		 * {@link PendingCommitProgressRegistry#failAllPending(String)} must fail them with a
		 * descriptive exception that surfaces the shutdown reason to waiters.
		 */
		@Test
		@DisplayName("should fail every pending record with a descriptive exception")
		void shouldFailEveryPendingRecordWithDescriptiveException() throws Exception {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord r1 = new CommitProgressRecord();
			final CommitProgressRecord r2 = new CommitProgressRecord();

			registry.register(3L, r1, new CommitVersions(3L, 1));
			registry.register(7L, r2, new CommitVersions(7L, 1));

			registry.failAllPending("the transaction manager is being closed");

			assertTrue(r1.isCompletedExceptionally());
			assertTrue(r2.isCompletedExceptionally());
			final ExecutionException ex = assertThrows(
				ExecutionException.class,
				() -> r1.onChangesVisible().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertInstanceOf(TransactionException.class, ex.getCause());
			assertTrue(
				ex.getCause().getMessage().contains("the transaction manager is being closed"),
				"the exception must surface the supplied shutdown reason to the waiter"
			);
			assertEquals(0, registry.size(), "registry must be empty after failAllPending");
		}

		@Test
		@DisplayName("should not overwrite records already completed before failAllPending runs")
		void shouldNotOverwriteRecordsAlreadyCompletedBeforeFailAllPending() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(4L, 1);

			registry.register(4L, record, versions);
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, SYNCHRONOUS);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, SYNCHRONOUS);

			registry.failAllPending("shutdown");

			assertTrue(
				record.isCompletedSuccessfully(),
				"a record that completed successfully before shutdown must stay successful"
			);
		}
	}

	@Nested
	@DisplayName("Claim of a schema round that submits its notifications after the live view moves")
	class SchemaPublicationClaimTest {

		/** Shutdown inside the first hook must be able to settle the next record in the same round. */
		@Test
		@DisplayName("Shutdown in the first hook can recover the rest of the round")
		void shouldExposeTheWholePublishedRangeBeforeCallingTheFirstHook() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord second = new CommitProgressRecord();
			final CompletableFuture<Boolean> recoveredInsideHook = new CompletableFuture<>();
			final CommitProgressRecord first = new CommitProgressRecord((versions, failure) -> {
				registry.failAllPendingAndLaterRegistrations("shutdown");
				recoveredInsideHook.complete(second.isCompletedSuccessfully());
			});
			registry.register(5L, first, new CommitVersions(5L, 1));
			registry.register(6L, second, new CommitVersions(6L, 1));
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			registry.claimPublication(4L, 6L, submission, SYNCHRONOUS);
			submission.complete(null);
			assertTrue(recoveredInsideHook.getNow(false));
			assertTrue(first.isCompletedSuccessfully());
			assertEquals(0, registry.size());
		}

		/** Client cancellation of visibility must leave lost executor work recoverable. */
		@Test
		@DisplayName("Cancelling visibility leaves a lost WAL notification recoverable")
		void shouldRecoverWalAfterClientCancelsVisibility() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			registry.claimPublication(4L, 5L, submission, ignored -> {});
			submission.complete(null);
			record.onChangesVisible().toCompletableFuture().cancel(false);
			assertEquals(1, registry.size());
			registry.failAllPendingAndLaterRegistrations("shutdown");
			assertEquals(versions, record.onWalAppended().toCompletableFuture().getNow(null));
			assertTrue(record.onChangesVisible().toCompletableFuture().isCancelled());
			assertEquals(0, registry.size());
		}

		/** The caller owns its future but the pipeline owns termination. */
		@ParameterizedTest
		@EnumSource(CommitBehavior.class)
		@DisplayName("Cancelling the termination stage cannot suppress the publication hook")
		void shouldTerminateWhenClientCancelledTheStage(@Nonnull CommitBehavior stage) {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final AtomicInteger calls = new AtomicInteger();
			final CommitProgressRecord record = new CommitProgressRecord(
				(versions, failure) -> calls.incrementAndGet()
			);
			record.setTerminationStage(stage);
			registry.register(5L, record, new CommitVersions(5L, 1));
			record.on(stage).toCompletableFuture().cancel(false);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			registry.claimPublication(4L, 5L, submission, SYNCHRONOUS);
			submission.complete(null);
			assertEquals(1, calls.get());
			assertTrue(record.on(stage).toCompletableFuture().isCancelled());
			assertEquals(0, registry.size());
		}

		/** A greedy publication may reach the second commit before the WAL worker announces it. */
		@Test
		@DisplayName("Publication supplies a WAL notification delayed by another commit in the same force")
		void shouldDeliverMissingWalBeforeVisibilityAcrossOneForce() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final List<String> events = new ArrayList<>();
			final CommitProgressRecord record = new CommitProgressRecord((versions, failure) -> events.add("hook"));
			record.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			final CommitVersions versions = new CommitVersions(6L, 1);
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions);
			record.onWalAppended().thenRun(() -> events.add("wal"));
			record.onChangesVisible().thenRun(() -> events.add("visible"));
			registry.register(6L, record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			registry.claimPublication(4L, 6L, submission, SYNCHRONOUS);
			submission.complete(null);
			assertEquals(List.of("hook", "wal", "visible"), events);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, SYNCHRONOUS);
			assertEquals(3, events.size());
			assertEquals(0, registry.size());
		}

		/** The watchdog must replay a dropped delivery with the published outcome, even without shutdown. */
		@Test
		@DisplayName("The watchdog recovers lost delivery and preserves the termination outcome")
		void shouldRecoverDroppedPublicationWithoutRepeatingTermination() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final AtomicInteger calls = new AtomicInteger();
			final CommitProgressRecord record = new CommitProgressRecord(
				(versions, failure) -> calls.incrementAndGet()
			);
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			registry.claimPublication(4L, 5L, submission, ignored -> {});
			submission.complete(null);
			assertFalse(record.isDone());
			assertEquals(0, registry.sweepStalledRecords(Duration.ZERO, 5L));
			assertTrue(record.isCompletedSuccessfully());
			assertEquals(1, calls.get());
			assertEquals(0, registry.size());
		}

		/**
		 * The pipeline stops while the round is between its live marker and its notifications: the failure waits for
		 * the round's outcome, and a submitted round reports the record visible.
		 */
		@Test
		@DisplayName("should defer a pipeline failure until the schema round has submitted its notifications")
		void shouldDeferAPipelineFailureUntilTheSchemaRoundSubmits() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();

			final CommitProgressRecord next = new CommitProgressRecord();
			registry.register(6L, next, new CommitVersions(6L, 1));
			registry.claimPublication(4L, 5L, submission, ignored -> {});
			registry.failAllPendingAndLaterRegistrations("the transaction manager is being closed");
			assertFalse(
				record.onChangesVisible().toCompletableFuture().isDone(),
				"the pipeline failure took a record its schema round still decides"
			);

			assertTrue(next.onChangesVisible().toCompletableFuture().isCompletedExceptionally());
			submission.complete(null);
			assertTrue(record.isCompletedSuccessfully(), "a submitted schema round must report its record visible");
			assertEquals(0, registry.size());
		}

		/**
		 * The pipeline stops after the round submitted its notifications but before the queued completion of the
		 * visibility ran. Shutdown must recover that success even if the task never runs.
		 */
		@Test
		@DisplayName("should not fail a submitted schema round whose visibility completion is still queued")
		void shouldNotFailASubmittedSchemaRoundWhoseCompletionIsQueued() {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			final List<Runnable> queued = new ArrayList<>();

			registry.claimPublication(4L, 5L, submission, queued::add);
			submission.complete(null);
			assertEquals(1, queued.size());
			assertFalse(record.isDone());
			registry.failAllPendingAndLaterRegistrations("the transaction manager is being closed");
			// Simulate shutdownNow discarding the accepted task.
			queued.clear();
			assertEquals(0, registry.size());
			assertTrue(record.isCompletedSuccessfully(), "a submitted schema round must report its record visible");
		}

		/**
		 * The pipeline stops while the round holds the claim, and the round's submission is then refused: the
		 * deferred failure is replayed, so the record does not wait for a pipeline that will never run again.
		 */
		@Test
		@DisplayName("should replay a deferred pipeline failure when the schema round is refused")
		void shouldReplayADeferredPipelineFailureWhenTheSchemaRoundIsRefused() throws Exception {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();

			registry.claimPublication(4L, 5L, submission, SYNCHRONOUS);
			registry.failAllPendingAndLaterRegistrations("the transaction manager is being closed");
			submission.completeExceptionally(new IllegalStateException("notification refused"));

			final ExecutionException ex = assertThrows(
				ExecutionException.class,
				() -> record.onChangesVisible().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertInstanceOf(TransactionException.class, ex.getCause());
			assertTrue(ex.getCause().getMessage().contains("the transaction manager is being closed"));
			assertEquals(0, registry.size());
		}

		/**
		 * The round's submission is refused while the pipeline keeps running: the claim is released, so the failure
		 * the round's own trunk task reports afterwards settles the record.
		 */
		@Test
		@DisplayName("should release the claim of a refused schema round to the round's own failure handling")
		void shouldReleaseTheClaimOfARefusedSchemaRound() throws Exception {
			final PendingCommitProgressRegistry registry = new PendingCommitProgressRegistry();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(5L, 1);
			registry.register(5L, record, versions);
			preCompleteUpstreamStages(record, versions);
			final CompletableFuture<Void> submission = new CompletableFuture<>();
			final IllegalStateException refusal = new IllegalStateException("notification refused");

			registry.claimPublication(4L, 5L, submission, SYNCHRONOUS);
			submission.completeExceptionally(refusal);
			assertFalse(record.onChangesVisible().toCompletableFuture().isDone());
			registry.failChangesVisible(5L, record, refusal);

			final ExecutionException ex = assertThrows(
				ExecutionException.class,
				() -> record.onChangesVisible().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertEquals(refusal, ex.getCause());
		}
	}
}
