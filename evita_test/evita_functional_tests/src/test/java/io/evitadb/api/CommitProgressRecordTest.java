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

package io.evitadb.api;

import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.QUERY;

/**
 * Unit tests for {@link CommitProgressRecord} focused on completion semantics and
 * resilience against callback / chaining misbehaviour.
 *
 * Tests cover:
 * - Exception propagation across chained stages
 * - Defensive handling of a throwing `terminationSequence` callback
 * - Idempotency of completion methods
 * - Termination when a caller has completed a stage itself, or when success and failure arrive together
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@DisplayName("CommitProgressRecord functionality")
@Tag(CONTRACT)
@Tag(QUERY)
class CommitProgressRecordTest implements EvitaTestSupport {

	/**
	 * Helper executor that queues tasks without running them, giving tests deterministic
	 * control over when (or whether) async completions fire.
	 */
	private static final class DeferredExecutor implements Executor {
		private final Deque<Runnable> pending = new ArrayDeque<>();

		@Override
		public void execute(@Nonnull Runnable command) {
			this.pending.addLast(command);
		}

		void runAll() {
			while (!this.pending.isEmpty()) {
				this.pending.removeFirst().run();
			}
		}
	}

	/**
	 * Versions and failure the pipeline reports in these tests.
	 */
	private static final CommitVersions VERSIONS = new CommitVersions(5L, 2);
	private static final IllegalStateException FAILURE = new IllegalStateException("The commit failed.");
	/**
	 * Versions the caller completes a stage with.
	 */
	private static final CommitVersions CALLER_VERSIONS = new CommitVersions(99L, 99);
	private static final long AWAIT_TIMEOUT_SECONDS = 30;

	/**
	 * What a caller can do with the future of a stage it has received.
	 */
	private enum CallerAction {
		OR_TIMEOUT {
			@Override
			void apply(@Nonnull CompletableFuture<CommitVersions> stage) {
				assertThrows(CompletionException.class, () -> stage.orTimeout(1, TimeUnit.MILLISECONDS).join());
			}

			@Override
			void assertResultKept(@Nonnull CompletableFuture<CommitVersions> stage) {
				final CompletionException failure = assertThrows(CompletionException.class, stage::join);
				assertInstanceOf(TimeoutException.class, failure.getCause());
			}
		},
		COMPLETE {
			@Override
			void apply(@Nonnull CompletableFuture<CommitVersions> stage) {
				assertTrue(stage.complete(CALLER_VERSIONS));
			}

			@Override
			void assertResultKept(@Nonnull CompletableFuture<CommitVersions> stage) {
				assertSame(CALLER_VERSIONS, stage.join());
			}
		},
		CANCEL {
			@Override
			void apply(@Nonnull CompletableFuture<CommitVersions> stage) {
				assertTrue(stage.cancel(false));
			}

			@Override
			void assertResultKept(@Nonnull CompletableFuture<CommitVersions> stage) {
				assertThrows(CancellationException.class, stage::join);
			}
		};

		/**
		 * Completes the stage on behalf of the caller.
		 *
		 * @param stage the stage received from the record
		 */
		abstract void apply(@Nonnull CompletableFuture<CommitVersions> stage);

		/**
		 * Verifies that the stage still has the result the caller gave it.
		 *
		 * @param stage the stage the caller has completed
		 */
		abstract void assertResultKept(@Nonnull CompletableFuture<CommitVersions> stage);
	}

	/**
	 * How the pipeline reports the outcome of the commit to the record.
	 */
	private enum PipelineOutcome {
		ALL_STAGES_AT_ONCE(true) {
			@Override
			void report(@Nonnull CommitProgressRecord record) {
				record.complete(VERSIONS);
			}
		},
		STAGE_BY_STAGE(true) {
			@Override
			void report(@Nonnull CommitProgressRecord record) {
				for (final CommitBehavior stage : CommitBehavior.values()) {
					record.complete(stage, VERSIONS);
				}
			}
		},
		STAGE_BY_STAGE_IN_EXECUTOR(true) {
			@Override
			void report(@Nonnull CommitProgressRecord record) {
				for (final CommitBehavior stage : CommitBehavior.values()) {
					record.complete(stage, VERSIONS, Runnable::run);
				}
			}
		},
		FAILURE_OF_ALL_STAGES(false) {
			@Override
			void report(@Nonnull CommitProgressRecord record) {
				record.completeExceptionally(FAILURE);
			}
		};

		private final boolean success;

		PipelineOutcome(boolean success) {
			this.success = success;
		}

		/**
		 * Reports the outcome the way the pipeline does.
		 *
		 * @param record the record of the finished commit
		 */
		abstract void report(@Nonnull CommitProgressRecord record);

		/**
		 * Verifies that the stage ended with this outcome.
		 *
		 * @param stage the stage to verify
		 */
		void assertReportedBy(@Nonnull CompletableFuture<CommitVersions> stage) {
			assertTrue(stage.isDone(), "The stage must not stay pending.");
			if (this.success) {
				assertSame(VERSIONS, stage.join());
			} else {
				assertSame(FAILURE, assertThrows(CompletionException.class, stage::join).getCause());
			}
		}
	}

	/**
	 * Records the calls of the termination callback.
	 */
	private static final class RecordedTermination implements BiConsumer<CommitVersions, Throwable> {
		private final List<PipelineOutcome> outcomes = new CopyOnWriteArrayList<>();

		@Override
		public void accept(@Nullable CommitVersions versions, @Nullable Throwable failure) {
			if (versions == null) {
				assertSame(FAILURE, failure);
				this.outcomes.add(PipelineOutcome.FAILURE_OF_ALL_STAGES);
			} else {
				assertSame(VERSIONS, versions);
				assertNull(failure);
				this.outcomes.add(PipelineOutcome.ALL_STAGES_AT_ONCE);
			}
		}

		/**
		 * Verifies that the callback was called once, with the outcome the pipeline reported.
		 *
		 * @param outcome the reported outcome
		 */
		void assertCalledOnceWith(@Nonnull PipelineOutcome outcome) {
			assertEquals(1, this.outcomes.size(), "calls of the termination");
			assertEquals(outcome.success, this.outcomes.get(0).success, "The termination received another outcome.");
		}
	}

	@Nested
	@DisplayName("Stage chaining")
	class StageChainingTest {

		/**
		 * Pins the exception-propagation contract of the stage chain: when stage 1 is still pending
		 * at the time stage 2 is asked to complete, the chain must forward any failure of stage 1 to
		 * stage 2. A naïve `previousStage.whenComplete((result, throwable) -> thisStage.complete(result))`
		 * drops the exception and completes the chained stage with `null`, silently swallowing the
		 * failure — this test guards against that regression.
		 */
		@Test
		@DisplayName("Should propagate exception to chained WAL stage when conflict resolution fails")
		void shouldPropagateExceptionToChainedWalStageWhenConflictResolutionFails()
			throws InterruptedException, TimeoutException {
			final DeferredExecutor executor = new DeferredExecutor();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(1L, 1);

			// stage 1: scheduled async but supplier has not run yet
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, executor);
			// stage 2: chains to stage 1 which is still pending
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, executor);

			// now something fails the whole record
			final RuntimeException failure = new RuntimeException("simulated failure");
			record.completeExceptionally(failure);

			// stage 2 must propagate the exception, not complete successfully with null
			final CompletableFuture<CommitVersions> stage2 = record.onWalAppended().toCompletableFuture();
			assertTrue(stage2.isDone(), "stage 2 should be done");
			assertTrue(
				stage2.isCompletedExceptionally(),
				"stage 2 must propagate the exception from stage 1 rather than complete with null"
			);
			final ExecutionException ex = assertThrows(
				ExecutionException.class,
				() -> stage2.get(1, TimeUnit.SECONDS)
			);
			assertInstanceOf(RuntimeException.class, ex.getCause());
		}

		/**
		 * Symmetrical test for the stage 2 → stage 3 chain. Reproduces the same bug at the
		 * second chaining link.
		 */
		@Test
		@DisplayName("Should propagate exception to chained visibility stage when WAL stage fails")
		void shouldPropagateExceptionToChainedVisibilityStageWhenWalStageFails()
			throws InterruptedException, TimeoutException {
			final DeferredExecutor executor = new DeferredExecutor();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(1L, 1);

			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, executor);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, executor);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, executor);

			final RuntimeException failure = new RuntimeException("simulated visibility failure");
			record.completeExceptionally(failure);

			final CompletableFuture<CommitVersions> stage3 = record.onChangesVisible().toCompletableFuture();
			assertTrue(stage3.isDone(), "stage 3 should be done");
			assertTrue(
				stage3.isCompletedExceptionally(),
				"stage 3 must propagate the exception rather than complete with null"
			);
			final ExecutionException ex = assertThrows(
				ExecutionException.class,
				() -> stage3.get(1, TimeUnit.SECONDS)
			);
			assertInstanceOf(RuntimeException.class, ex.getCause());
		}

		/**
		 * Happy path sanity check: when stage 1 eventually completes successfully, chained
		 * stages should complete with the same versions.
		 */
		@Test
		@DisplayName("Should propagate versions to chained stages on happy path")
		void shouldPropagateVersionsToChainedStagesOnHappyPath()
			throws ExecutionException, InterruptedException, TimeoutException {
			final DeferredExecutor executor = new DeferredExecutor();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(42L, 7);

			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, executor);
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, executor);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, executor);

			// now let the async supplier of stage 1 run, which cascades to stages 2 and 3
			executor.runAll();

			assertEquals(
				versions,
				record.onConflictResolved().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertEquals(
				versions,
				record.onWalAppended().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertEquals(
				versions,
				record.onChangesVisible().toCompletableFuture().get(1, TimeUnit.SECONDS)
			);
			assertTrue(record.isCompletedSuccessfully());
		}

		/**
		 * Reproduces the production bug where a gRPC bridge (or any other consumer) registers a
		 * listener on each stage up front, then the engine completes stage 2 while stage 1 is
		 * still pending. Internally this used to register a NEW "advance to stage 2" listener on
		 * stage 1's future — and since {@link CompletableFuture} fires multiple pending listeners
		 * in an unspecified (in practice most-recently-registered-first) order, that internal
		 * listener could fire before the consumer's own, earlier-registered stage 1 listener,
		 * letting the stage 2 notification win the race and fire before the stage 1 notification.
		 * `DeferredExecutor` makes the race deterministic instead of timing-dependent: stage 1's
		 * completion is queued but never run until `runAll()`, so stage 2 is guaranteed to be
		 * requested while stage 1 is still pending, every time.
		 */
		@Test
		@DisplayName("Should fire external listeners in stage order even when a later stage is completed while the earlier stage is still pending")
		void shouldFireExternalListenersInStageOrderWhenLaterStageRacesPendingEarlierStage() {
			final DeferredExecutor executor = new DeferredExecutor();
			final CommitProgressRecord record = new CommitProgressRecord();
			final CommitVersions versions = new CommitVersions(1L, 1);
			final List<String> worklog = new ArrayList<>();

			// a consumer (e.g. the gRPC bridge) subscribes to both stages up front
			record.onConflictResolved().thenAccept(v -> worklog.add("conflict resolved"));
			record.onWalAppended().thenAccept(v -> worklog.add("wal appended"));

			// stage 1 scheduled async, not yet run
			record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, executor);
			// stage 2 requested while stage 1 is still pending — the race window
			record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, executor);

			// let stage 1's async completion (and the cascade it triggers) run
			executor.runAll();

			assertEquals(List.of("conflict resolved", "wal appended"), worklog);
		}
	}

	@Nested
	@DisplayName("Termination sequence callback")
	class TerminationSequenceTest {

		/**
		 * The doc states the termination callback "must not throw", but it's user-supplied code and
		 * we cannot rely on that. If the callback does throw, the record must still complete every
		 * stage — otherwise the stage (and every stage chained off it) would stay pending forever
		 * and every client waiting on it would hang.
		 */
		@Test
		@DisplayName("Should complete stage even when terminationSequence throws on WAIT_FOR_CHANGES_VISIBLE")
		void shouldCompleteStageEvenWhenTerminationSequenceThrowsOnChangesVisible() {
			final AtomicInteger callbackInvocations = new AtomicInteger();
			final CommitProgressRecord record = new CommitProgressRecord(
				(versions, throwable) -> {
					callbackInvocations.incrementAndGet();
					throw new RuntimeException("callback blows up");
				}
			);
			record.setTerminationStage(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);

			// must not throw — defensive wrapping must isolate the callback
			record.complete(new CommitVersions(1L, 1));

			assertEquals(
				1,
				callbackInvocations.get(),
				"termination callback must be invoked exactly once at the configured stage"
			);
			assertTrue(
				record.onConflictResolved().toCompletableFuture().isDone(),
				"stage 1 must complete even if termination callback throws"
			);
			assertTrue(
				record.onWalAppended().toCompletableFuture().isDone(),
				"stage 2 must complete even if termination callback throws"
			);
			assertTrue(
				record.onChangesVisible().toCompletableFuture().isDone(),
				"stage 3 must complete even if termination callback throws"
			);
			assertTrue(
				record.isCompletedSuccessfully(),
				"record must complete successfully despite a throwing callback"
			);
		}

		/**
		 * Symmetric test for the async `complete(CommitBehavior, CommitVersions, Executor)`
		 * variant on stage 1 with a throwing termination callback.
		 */
		@Test
		@DisplayName("Should complete stage even when terminationSequence throws on async WAIT_FOR_CONFLICT_RESOLUTION")
		void shouldCompleteStageEvenWhenTerminationSequenceThrowsOnAsyncConflictResolution() {
			final DeferredExecutor executor = new DeferredExecutor();
			final CommitProgressRecord record = new CommitProgressRecord(
				(versions, throwable) -> {
					throw new RuntimeException("callback blows up");
				}
			);
			record.setTerminationStage(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION);

			final CommitVersions versions = new CommitVersions(1L, 1);
			// must not throw — defensive wrapping must isolate the callback
			try {
				record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, executor);
			} catch (Throwable t) {
				fail("complete(...) must swallow callback exceptions; got " + t);
			}
			executor.runAll();

			assertTrue(
				record.onConflictResolved().toCompletableFuture().isDone(),
				"stage 1 async completion must still fire despite a throwing callback"
			);
		}

		/** A failing dependent stage must not interrupt the ordered completion of later stages. */
		@Test
		@DisplayName("Should complete all stages when a listener and the termination callback throw")
		void shouldCompleteAllStagesWhenListenerAndTerminationThrow() {
			final CommitProgressRecord record = new CommitProgressRecord((versions, failure) -> {
				throw FAILURE;
			});
			record.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			final CompletableFuture<Void> listener = record.onConflictResolved().thenRun(() -> {
				throw new IllegalStateException("Listener failed");
			}).toCompletableFuture();

			record.complete(VERSIONS);

			assertTrue(listener.isCompletedExceptionally());
			assertTrue(record.isCompletedSuccessfully());
			assertSame(VERSIONS, record.onConflictResolved().toCompletableFuture().getNow(null));
			assertSame(VERSIONS, record.onWalAppended().toCompletableFuture().getNow(null));
			assertSame(VERSIONS, record.onChangesVisible().toCompletableFuture().getNow(null));
		}

		/**
		 * Ensures that `completeExceptionally` similarly survives a throwing callback and
		 * still propagates the exception to every pending stage.
		 */
		@Test
		@DisplayName("Should propagate exception to all stages even when terminationSequence throws")
		void shouldPropagateExceptionToAllStagesEvenWhenTerminationSequenceThrows() {
			final CommitProgressRecord record = new CommitProgressRecord(
				(versions, throwable) -> {
					throw new RuntimeException("callback blows up");
				}
			);
			record.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);

			record.completeExceptionally(new IllegalStateException("root cause"));

			assertTrue(record.onConflictResolved().toCompletableFuture().isCompletedExceptionally());
			assertTrue(record.onWalAppended().toCompletableFuture().isCompletedExceptionally());
			assertTrue(record.onChangesVisible().toCompletableFuture().isCompletedExceptionally());
			assertFalse(record.isCompletedSuccessfully());
			assertTrue(record.isCompletedExceptionally());
		}

		/**
		 * Combines every stage with everything the caller can do with it and every way the pipeline reports.
		 *
		 * @return the stage, the action of the caller and the outcome reported by the pipeline
		 */
		@Nonnull
		static Stream<Arguments> stagesCompletedByCaller() {
			return Arrays.stream(CommitBehavior.values()).flatMap(
				stage -> Arrays.stream(CallerAction.values()).flatMap(
					action -> Arrays.stream(PipelineOutcome.values()).map(
						outcome -> Arguments.of(stage, action, outcome)
					)
				)
			);
		}

		/**
		 * A caller owns the future it received and may complete it, for example when it stops waiting. The session
		 * still has to be terminated, and the result of the caller must not spread to the other stages.
		 *
		 * @param stage   the stage the termination is bound to, completed by the caller first
		 * @param action  what the caller does with the stage
		 * @param outcome how the commit ends afterwards
		 */
		@ParameterizedTest(name = "{0}, {1}, {2}")
		@MethodSource("stagesCompletedByCaller")
		@DisplayName("Should terminate once when the caller has completed the termination stage itself")
		void shouldTerminateOnceWhenCallerCompletedTerminationStage(
			@Nonnull CommitBehavior stage, @Nonnull CallerAction action, @Nonnull PipelineOutcome outcome
		) {
			final RecordedTermination termination = new RecordedTermination();
			final CommitProgressRecord record = new CommitProgressRecord(termination);
			record.setTerminationStage(stage);
			final CompletableFuture<CommitVersions> callerStage = record.on(stage).toCompletableFuture();

			action.apply(callerStage);
			assertTrue(termination.outcomes.isEmpty(), "The commit has not finished yet.");
			outcome.report(record);
			outcome.report(record);

			termination.assertCalledOnceWith(outcome);
			action.assertResultKept(callerStage);
			for (final CommitBehavior other : CommitBehavior.values()) {
				if (other != stage) {
					outcome.assertReportedBy(record.on(other).toCompletableFuture());
				}
			}
		}

		/**
		 * Completing all the stages makes the record look finished although the commit still runs.
		 *
		 * @param outcome how the commit ends afterwards
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(PipelineOutcome.class)
		@DisplayName("Should terminate once when the caller has completed all the stages itself")
		void shouldTerminateOnceWhenCallerCompletedAllStages(@Nonnull PipelineOutcome outcome) {
			final RecordedTermination termination = new RecordedTermination();
			final CommitProgressRecord record = new CommitProgressRecord(termination);
			for (final CommitBehavior stage : CommitBehavior.values()) {
				CallerAction.COMPLETE.apply(record.on(stage).toCompletableFuture());
			}

			outcome.report(record);

			termination.assertCalledOnceWith(outcome);
			for (final CommitBehavior stage : CommitBehavior.values()) {
				CallerAction.COMPLETE.assertResultKept(record.on(stage).toCompletableFuture());
			}
		}

		/**
		 * The session is terminated before the executor gets to the stage. When the executor never does, the failure
		 * still has to reach the waiting client, but without a second termination.
		 */
		@Test
		@DisplayName("Should fail a stage waiting for the executor without terminating again")
		void shouldFailStageWaitingForExecutorWithoutTerminatingAgain() {
			final DeferredExecutor executor = new DeferredExecutor();
			final RecordedTermination termination = new RecordedTermination();
			final CommitProgressRecord record = new CommitProgressRecord(termination);

			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, VERSIONS, executor);
			record.completeExceptionally(FAILURE);
			executor.runAll();

			termination.assertCalledOnceWith(PipelineOutcome.ALL_STAGES_AT_ONCE);
			for (final CommitBehavior stage : CommitBehavior.values()) {
				PipelineOutcome.FAILURE_OF_ALL_STAGES.assertReportedBy(record.on(stage).toCompletableFuture());
			}
		}

		/**
		 * Combines the termination stages with the two orders in which success and failure can meet.
		 *
		 * @return the termination stage, the outcome that arrives first and the one that arrives during termination
		 */
		@Nonnull
		static Stream<Arguments> outcomesThatMeet() {
			return Arrays.stream(CommitBehavior.values()).flatMap(
				stage -> Stream.of(
					Arguments.of(stage, PipelineOutcome.ALL_STAGES_AT_ONCE, PipelineOutcome.FAILURE_OF_ALL_STAGES),
					Arguments.of(stage, PipelineOutcome.FAILURE_OF_ALL_STAGES, PipelineOutcome.ALL_STAGES_AT_ONCE)
				)
			);
		}

		/**
		 * The second thread brings the opposite outcome while the first one still terminates the session. It must
		 * neither terminate again, nor announce the stage before the termination has finished, nor wait for it: the
		 * termination may need something that this thread holds.
		 *
		 * @param stage  the stage the termination is bound to
		 * @param first  the outcome that starts the termination
		 * @param second the outcome that arrives while the termination runs
		 */
		@ParameterizedTest(name = "{0}, {1}, {2}")
		@MethodSource("outcomesThatMeet")
		@DisplayName("Should keep the first outcome when the opposite one arrives during the termination")
		void shouldKeepFirstOutcomeWhenOppositeArrivesDuringTermination(
			@Nonnull CommitBehavior stage, @Nonnull PipelineOutcome first, @Nonnull PipelineOutcome second
		) throws Exception {
			final RecordedTermination termination = new RecordedTermination();
			final CountDownLatch terminationEntered = new CountDownLatch(1);
			final CountDownLatch terminationReleased = new CountDownLatch(1);
			final List<String> worklog = new CopyOnWriteArrayList<>();
			final CommitProgressRecord record = new CommitProgressRecord((versions, failure) -> {
				termination.accept(versions, failure);
				// a second call must not wait for itself, it only has to be counted
				if (terminationEntered.getCount() > 0) {
					terminationEntered.countDown();
					awaitLatch(terminationReleased);
				}
				worklog.add("terminated");
			});
			record.setTerminationStage(stage);
			for (final CommitBehavior observed : CommitBehavior.values()) {
				record.on(observed).whenComplete((versions, failure) -> worklog.add(observed.name()));
			}

			final CompletableFuture<Void> firstReport = CompletableFuture.runAsync(() -> first.report(record));
			try {
				awaitLatch(terminationEntered);
				CompletableFuture.runAsync(() -> second.report(record)).get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				assertFalse(
					record.on(stage).toCompletableFuture().isDone(),
					"The stage must not complete before the termination has finished."
				);
			} finally {
				terminationReleased.countDown();
				firstReport.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
			}

			termination.assertCalledOnceWith(first);
			for (final CommitBehavior observed : CommitBehavior.values()) {
				first.assertReportedBy(record.on(observed).toCompletableFuture());
			}
			final List<String> expected = new ArrayList<>(
				Arrays.stream(CommitBehavior.values()).map(Enum::name).toList()
			);
			expected.add(stage.ordinal(), "terminated");
			assertEquals(expected, worklog, "order of the termination and of the listeners");
		}

		/**
		 * Both threads can find the termination not started yet, so finding that out and starting it must be one step.
		 * The threads spin before each record, because a barrier wakes them too far apart for them to meet.
		 */
		@Test
		@DisplayName("Should terminate once when success and failure arrive at the same time")
		void shouldTerminateOnceWhenSuccessAndFailureArriveTogether() throws Exception {
			final int rounds = 2_000;
			final List<AtomicInteger> terminations = new ArrayList<>(rounds);
			final List<CommitProgressRecord> records = new ArrayList<>(rounds);
			for (int i = 0; i < rounds; i++) {
				final AtomicInteger calls = new AtomicInteger();
				terminations.add(calls);
				records.add(new CommitProgressRecord((versions, failure) -> calls.incrementAndGet()));
			}
			final AtomicInteger arrivals = new AtomicInteger();
			final CompletableFuture<Void> failing = CompletableFuture.runAsync(() -> {
				for (int i = 0; i < rounds; i++) {
					awaitBothThreads(arrivals, i);
					records.get(i).completeExceptionally(FAILURE);
				}
			});
			for (int i = 0; i < rounds; i++) {
				awaitBothThreads(arrivals, i);
				records.get(i).complete(VERSIONS);
			}
			failing.get(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);

			assertEquals(
				rounds,
				terminations.stream().filter(calls -> calls.get() == 1).count(),
				"records terminated exactly once"
			);
			assertTrue(records.stream().allMatch(CommitProgressRecord::isDone));
		}

		/**
		 * Waits for the latch with a limit.
		 *
		 * @param latch the latch to wait for
		 */
		private static void awaitLatch(@Nonnull CountDownLatch latch) {
			try {
				assertTrue(latch.await(AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS));
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}

		/**
		 * Spins with a limit until both threads have arrived at the round.
		 *
		 * @param arrivals number of arrivals of both threads in all the rounds
		 * @param round    index of the round
		 */
		private static void awaitBothThreads(@Nonnull AtomicInteger arrivals, int round) {
			final long start = System.nanoTime();
			arrivals.incrementAndGet();
			while (arrivals.get() < 2 * (round + 1)) {
				assertTrue(
					System.nanoTime() - start < TimeUnit.SECONDS.toNanos(AWAIT_TIMEOUT_SECONDS),
					"The other thread did not arrive."
				);
				Thread.onSpinWait();
			}
		}
	}
}
