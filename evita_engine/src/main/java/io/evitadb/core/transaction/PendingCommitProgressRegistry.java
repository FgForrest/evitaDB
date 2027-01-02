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
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Index of in-flight [CommitProgressRecord]s keyed by the catalog version they are bound to. The
 * registry serves three purposes in the transaction pipeline, all three driven by the fact that the
 * registry is the only place that keeps a mapping from catalog version to the client-facing
 * progress record:
 *
 * 1. **Fan-out of visibility to greedy batches** — when trunk incorporation greedily processes
 *    multiple transactions in one batch the live catalog jumps past every version in the batch.
 *    Every registered record in the batch is then semantically "visible" and
 *    [#completeChangesVisibleInRange] completes their [CommitBehavior#WAIT_FOR_CHANGES_VISIBLE]
 *    stage right away instead of waiting for the publisher to re-deliver each individual trunk
 *    task. This is the hot-path use.
 *
 * 2. **Watchdog for dangling records** — [#sweepStalledRecords] fails records the pipeline has
 *    evidently lost: those it has made no progress towards for longer than the supplied bound, and
 *    those the live view has already moved past without completing them. The client awaiting such
 *    a record benefits from a descriptive exception more than from silence. Intended to be driven
 *    by a periodic scheduler task, while the pipeline reports its progress through
 *    [#recordPipelineProgress].
 *
 * 3. **Safety net when the pipeline stops** — [#failAllPending] fails every still-registered record
 *    when the catalog suspends, and [#failAllPendingAndLaterRegistrations] also fails every later
 *    registration once the pipeline will never run again (the transaction manager closes, or its
 *    catalog incarnation leaves the live view), so clients are not left hanging on completion stages
 *    that the pipeline will never touch again.
 *
 * Every registered record auto-deregisters through its own `onChangesVisible().whenComplete(...)`
 * callback, so the registry never grows unbounded in the happy path. A client can complete that stage
 * itself, for example when it stops waiting. Its record stays registered until the pipeline ends its
 * work on it, because the session of that client has not been terminated yet.
 *
 * **Visibility claim**
 *
 * The visibility stage of a registered record is claimed once, before its session termination callback
 * runs: the first of a successful publication (the record's own trunk task or a range fan-out), a
 * failing trunk task, the sweep and the failure of the whole pipeline wins, and the others leave the
 * record alone - so the session is terminated exactly once. A successful claim queues the completion of
 * the future on an executor; the sweep and a pipeline failure may still fail a future whose queued
 * completion never ran. A confirmed publication instead replays success without repeating termination.
 *
 * A publication round claims its records before it moves the live view, because it submits its schema notifications
 * only afterwards ([#claimPublication]). Until it has submitted them, the round's outcome decides the
 * records: a pipeline failure meanwhile is deferred, replayed if the submission is refused, and dropped if it
 * succeeds - a record whose round is visible and whose notifications reached the engine WAL is never reported as
 * failed by the pipeline stopping.
 *
 * **Thread-safety**
 *
 * Backed by a [ConcurrentSkipListMap] and a volatile progress mark, so registration, auto-removal, the
 * range fan-out, progress reports and the sweep may all run concurrently on different threads without
 * external synchronisation.
 * Registration and auto-deregistration are O(log n) on the hot path; the range fan-out uses
 * [ConcurrentSkipListMap#subMap] to visit only the relevant prefix in O(log n + k) where k is the
 * number of records swept.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@Slf4j
public final class PendingCommitProgressRegistry {

	/**
	 * Map of catalog version → pending entry. [ConcurrentSkipListMap] is used so that range queries
	 * (used by [#completeChangesVisibleInRange]) only visit the interesting prefix in O(log n + k).
	 */
	private final ConcurrentSkipListMap<Long, PendingEntry> pending = new ConcurrentSkipListMap<>();
	/**
	 * Source of monotonic time in nanoseconds - [System#nanoTime] outside tests.
	 */
	private final LongSupplier nanoClock;
	/**
	 * The [#nanoClock] reading of the last [#recordPipelineProgress] call, or of the construction of
	 * the registry before the first one.
	 */
	private volatile long lastProgressNanos;

	/**
	 * Why the pipeline stopped for good, set by [#failAllPendingAndLaterRegistrations]: every later
	 * registration is failed with it. `null` while the pipeline may still run.
	 */
	@Nullable
	private volatile String terminalReason;

	/**
	 * Creates a registry measuring time by [System#nanoTime].
	 */
	public PendingCommitProgressRegistry() {
		this(System::nanoTime);
	}

	/**
	 * Creates a registry measuring time by the supplied clock, so that tests can move time at will.
	 *
	 * @param nanoClock source of monotonic time in nanoseconds
	 */
	PendingCommitProgressRegistry(@Nonnull LongSupplier nanoClock) {
		this.nanoClock = nanoClock;
		this.lastProgressNanos = nanoClock.getAsLong();
	}

	/**
	 * Registers a commit progress record under the catalog version it was bound to and stores the
	 * [CommitVersions] alongside the record so later fan-out through
	 * [#completeChangesVisibleInRange] can invoke the termination callback with the correct
	 * per-record versions.
	 *
	 * The registration is removed when visibility settles, see [#removeIfSettled]. After
	 * [#failAllPendingAndLaterRegistrations], new registrations fail immediately.
	 *
	 * @param catalogVersion the catalog version assigned by conflict resolution
	 * @param record         the progress record created by the session that is waiting for the
	 *                       transaction pipeline
	 * @param commitVersions the versions assigned to this record by conflict resolution; used when
	 *                       fanning out [CommitBehavior#WAIT_FOR_CHANGES_VISIBLE] during a greedy
	 *                       batch so the termination callback receives the correct versions
	 */
	public void register(
		long catalogVersion,
		@Nonnull CommitProgressRecord record,
		@Nonnull CommitVersions commitVersions
	) {
		final PendingEntry entry = new PendingEntry(
			record, commitVersions, this.nanoClock.getAsLong(), new AtomicReference<>(), new AtomicLong(),
			new AtomicReference<>()
		);
		this.pending.put(catalogVersion, entry);
		record.onChangesVisible().whenComplete((result, throwable) -> {
			if (record.isDone()) {
				removeIfSettled(catalogVersion, entry);
			} else {
				// A client timeout can settle visibility while an earlier notification is still queued.
				CompletableFuture.allOf(
					record.onConflictResolved().toCompletableFuture(), record.onWalAppended().toCompletableFuture()
				).whenComplete((ignored, failure) -> removeIfSettled(catalogVersion, entry));
			}
		});
		final String reason = this.terminalReason;
		if (reason != null) {
			failTerminatedEntry(catalogVersion, entry, reason);
		}
	}

	/**
	 * Completes the visibility of a trunk task's commit through the record's claim, so the session is
	 * terminated once even when a range fan-out or a failure competes for the same record. A record the
	 * registry does not hold under its version - never registered, already settled, or replaced by
	 * another record - is completed directly.
	 *
	 * @param record   the task's commit progress
	 * @param versions the versions assigned to the task
	 * @param executor executor that settles the visibility future
	 */
	public void completeChangesVisible(
		@Nonnull CommitProgressRecord record, @Nonnull CommitVersions versions, @Nonnull Executor executor
	) {
		final PendingEntry entry = this.pending.get(versions.catalogVersion());
		if (entry == null || entry.record() != record) {
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, executor);
		} else {
			completeEntry(entry, executor);
		}
	}

	/**
	 * Fails the visibility of a trunk task's commit through the record's claim. When another completion
	 * has claimed the record first the failure is discarded - after a successful claim the commit is
	 * visible and its session already terminated. A record the registry does not hold under that version
	 * is failed directly.
	 *
	 * @param catalogVersion the version assigned to the task
	 * @param record         the task's commit progress
	 * @param failure        the cause to report
	 */
	public void failChangesVisible(
		long catalogVersion, @Nonnull CommitProgressRecord record, @Nonnull Throwable failure
	) {
		final PendingEntry entry = this.pending.get(catalogVersion);
		if (entry == null || entry.record() != record) {
			record.completeExceptionally(failure);
		} else if (entry.claim().compareAndSet(null, Completion.FAILURE)) {
			record.completeExceptionally(failure);
			removeIfSettled(catalogVersion, entry);
		}
	}

	/**
	 * Completes [CommitBehavior#WAIT_FOR_CHANGES_VISIBLE] for every registered record whose catalog
	 * version lies in `(exclusiveFrom, inclusiveTo]`. Intended to be called from the trunk
	 * incorporation stage right after the live catalog has advanced through a greedy batch: every
	 * registered record in that range is semantically visible, so completing them here unblocks
	 * clients immediately instead of forcing them to wait for the publisher to re-deliver each
	 * trunk task to the "already processed" branch.
	 *
	 * Fan-out and an individual trunk task share the same claim, which precedes session termination and
	 * remains in force while asynchronous completion of the future is queued.
	 *
	 * The `commitVersions` passed to each `complete` call are the versions captured at registration
	 * time — this matters for records whose termination stage is [CommitBehavior#WAIT_FOR_CHANGES_VISIBLE]
	 * because the termination callback receives those versions.
	 *
	 * @param exclusiveFrom lower bound (exclusive) — typically the current trunk task's own version,
	 *                      which has already been completed separately and is auto-deregistered
	 * @param inclusiveTo   upper bound (inclusive) — typically the live catalog version after the
	 *                      greedy batch, i.e. the highest version whose changes are now visible
	 * @param executor      the executor used to run the completion callbacks asynchronously
	 */
	public void completeChangesVisibleInRange(
		long exclusiveFrom,
		long inclusiveTo,
		@Nonnull Executor executor
	) {
		if (exclusiveFrom >= inclusiveTo) {
			// empty or inverted range — nothing to fan out to
			return;
		}
		final Set<Entry<Long, PendingEntry>> entries = this.pending
			.subMap(exclusiveFrom, false, inclusiveTo, true)
			.entrySet();
		for (final Map.Entry<Long, PendingEntry> entry : entries) {
			completeEntry(entry.getValue(), executor);
		}
	}

	/**
	 * Claims the visibility of every unclaimed record in `(exclusiveFrom, inclusiveTo]` for a publication round that is
	 * about to move the live view and to submit its schema notifications afterwards, and lets the outcome of that
	 * submission settle them. Called under the catalog's propagation lock, before the live view moves; the
	 * submission is completed after the lock is released, which is where the settlement runs, because completing a
	 * record runs its session termination inline.
	 *
	 * - **submitted**: deliver on `executor`. On termination or a stalled executor, replay success inline.
	 *   The round is visible and any schema notifications reached the engine WAL.
	 * - **refused**: the claim is released before the round's own failure handling runs, so that handling can claim
	 *   the record; a pipeline failure that was deferred meanwhile is replayed.
	 *
	 * @param exclusiveFrom version that preceded the round
	 * @param inclusiveTo   last version of the round
	 * @param submission    completes once the round's schema notifications were submitted, or exceptionally once
	 *                      they were refused
	 * @param executor      executor that settles the visibility futures of a submitted round
	 */
	void claimPublication(
		long exclusiveFrom,
		long inclusiveTo,
		@Nonnull CompletableFuture<Void> submission,
		@Nonnull Executor executor
	) {
		final List<PendingEntry> claimed = new ArrayList<>();
		for (final PendingEntry entry : this.pending.subMap(exclusiveFrom, false, inclusiveTo, true).values()) {
			if (entry.claim().compareAndSet(null, Completion.PUBLISHING)) {
				claimed.add(entry);
			}
		}
		if (claimed.isEmpty()) {
			return;
		}
		submission.whenComplete((ignored, failure) -> {
			// Publish the outcome for the entire range before the first hook can block. In particular,
			// shutdown and the watchdog must be able to recover N+1 while N is inside a session hook.
			final long now = this.nanoClock.getAsLong();
			for (final PendingEntry entry : claimed) {
				if (failure == null) {
					entry.successQueuedAtNanos().set(now);
					entry.claim().set(Completion.PUBLISHED_QUEUED);
				} else {
					entry.claim().set(null);
				}
			}
			for (final PendingEntry entry : claimed) {
				try {
					final String reason = entry.terminationReason().get();
					if (failure == null) {
						deliverPublication(entry, executor);
					} else if (reason != null) {
						// Release before checking the reason so a racing stop sees the release or we see its reason.
						failTerminatedEntry(entry.commitVersions().catalogVersion(), entry, reason);
					}
				} catch (RuntimeException | Error ex) {
					log.error("Cannot deliver commit progress for {}.", entry.commitVersions(), ex);
				}
			}
		});
	}

	/**
	 * Publication proves both upstream milestones even when the drainer beats the WAL worker to this record.
	 * An executor shutting down may discard accepted work, so replay inline if shutdown already started.
	 *
	 * @param entry record of the published round
	 * @param executor executor that normally delivers the milestones
	 */
	private void deliverPublication(@Nonnull PendingEntry entry, @Nonnull Executor executor) {
		final CommitProgressRecord record = entry.record();
		final CommitVersions versions = entry.commitVersions();
		// A caller may have cancelled the configured stage before the pipeline ran its termination hook.
		final CommitBehavior missingHook = record.isTerminationStarted() ? null : record.getTerminationStage();
		if (entry.terminationReason().get() != null || this.terminalReason != null) {
			record.complete(versions);
		} else {
			if (!record.onConflictResolved().toCompletableFuture().isDone() ||
				missingHook == CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION) {
				record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, executor);
			}
			if (!record.onWalAppended().toCompletableFuture().isDone() ||
				missingHook == CommitBehavior.WAIT_FOR_WAL_PERSISTENCE) {
				record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, executor);
			}
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, executor);
		}
		removeIfSettled(versions.catalogVersion(), entry);
	}

	/**
	 * Claims success before session termination, then records when the completion of the future was queued, so a
	 * stranded future can later be failed without terminating the session again. After a terminal failure of the
	 * pipeline a future the queued completion has not settled yet is failed at once.
	 *
	 * @param entry record whose transaction is visible
	 * @param executor executor that settles the visibility future
	 */
	private void completeEntry(@Nonnull PendingEntry entry, @Nonnull Executor executor) {
		if (entry.claim().compareAndSet(null, Completion.SUCCESS)) {
			entry.record().complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, entry.commitVersions(), executor);
			entry.successQueuedAtNanos().set(this.nanoClock.getAsLong());
			entry.claim().set(Completion.SUCCESS_QUEUED);
			removeIfSettled(entry.commitVersions().catalogVersion(), entry);
			final String reason = this.terminalReason;
			if (reason != null) {
				failTerminatedEntry(entry.commitVersions().catalogVersion(), entry, reason);
			}
		}
	}

	/**
	 * Records that trunk incorporation has just advanced - taken up a task or replayed a mutation.
	 * [#sweepStalledRecords] spares every record it keeps advancing towards, however long it takes, so a
	 * transaction that is merely slow to incorporate is never failed as a lost one.
	 *
	 * Only work that moves registered records towards completion may report progress. Every record is
	 * registered by conflict resolution, so that stage taking up a new commit merely queues another record
	 * behind them - were it to report progress, steady traffic would hide a stalled trunk incorporation for
	 * as long as commits keep arriving.
	 *
	 * Called once per replayed mutation, so it is a single clock read and a volatile write.
	 */
	public void recordPipelineProgress() {
		this.lastProgressNanos = this.nanoClock.getAsLong();
	}

	/**
	 * Fails every registered record the pipeline has evidently lost. This is the periodic watchdog:
	 * the client awaiting a lost record (missed completion path, async task dropped by a starved or
	 * shut-down executor, etc.) benefits from a descriptive exception more than from silence. A record
	 * pending for longer than `maxStall` since its registration is considered lost when either:
	 *
	 * - the pipeline has reported no progress for longer than `maxStall` either - nothing is working
	 *   towards the record any more, or
	 * - the live view has already reached its version - the pipeline moved past it without completing
	 *   it, which no amount of further progress repairs.
	 *
	 * A record whose successful completion has been queued is lost only once that completion has not run
	 * for `maxStall` either. Confirmed publications replay success and do not count as failures.
	 *
	 * The age counts from the registration, which is the moment the pipeline took the record over, not
	 * from [CommitProgressRecord#getCommitStartTime]: a session creates its record when it opens, so
	 * that time includes everything the session did before it committed. And a pipeline that keeps
	 * progressing spares the record, because a single large transaction can take longer to replay than
	 * any fixed bound on a loaded host - failing it then would tell the client that its commit was lost
	 * while the pipeline goes on to incorporate it.
	 *
	 * The progress mark is shared by the whole pipeline of the catalog, so a stalled pipeline fails
	 * every waiting record together, while one making progress fails none it has not moved past yet.
	 * Neither condition would do alone: a sweep by version could never fail a record lost while the
	 * pipeline stands idle, and a sweep by progress would spare a skipped record for as long as the
	 * pipeline keeps incorporating others.
	 *
	 * @param maxStall           how long a record may wait without the pipeline making progress before
	 *                           it is considered lost - also the minimum time it is left alone after its
	 *                           registration
	 * @param liveCatalogVersion the version of the catalog in the live view
	 * @return the number of records failed by this sweep, useful for tests and observability
	 */
	public int sweepStalledRecords(@Nonnull Duration maxStall, long liveCatalogVersion) {
		final long now = this.nanoClock.getAsLong();
		final long maxStallNanos = maxStall.toNanos();
		final long sinceProgressNanos = now - this.lastProgressNanos;
		int failed = 0;
		for (final Map.Entry<Long, PendingEntry> entry : this.pending.entrySet()) {
			final PendingEntry pendingEntry = entry.getValue();
			if (!isSettled(pendingEntry.record())) {
				// every age is a difference of two clock readings, as the System#nanoTime contract requires
				final long sinceRegistrationNanos = now - pendingEntry.registeredAtNanos();
				if (sinceRegistrationNanos < maxStallNanos) {
					// too young to judge - the map is keyed by catalog version, not by time, so later entries
					// may be older and the iteration goes on
					continue;
				}
				final Completion claim = pendingEntry.claim().get();
				if ((claim == Completion.SUCCESS_QUEUED || claim == Completion.PUBLISHED_QUEUED) &&
					now - pendingEntry.successQueuedAtNanos().get() < maxStallNanos) {
					// a round has made the record visible and its completion waits for the request executor - only a
					// completion that has not run for the whole bound is stranded
					continue;
				}
				final boolean passedByLiveView = entry.getKey() <= liveCatalogVersion;
				if (!passedByLiveView && sinceProgressNanos < maxStallNanos) {
					// the pipeline is still working its way towards this record
					continue;
				}
				final long maxStallMillis = maxStall.toMillis();
				log.warn(
					"Sweeping dangling CommitProgressRecord for catalog version {} — {}. This indicates a " +
						"missed completion path in the pipeline, or a pipeline stalled outright, and should be " +
						"investigated.",
					entry.getKey(),
					passedByLiveView ?
						"the live view already reached version " + liveCatalogVersion + " without completing it" :
						"the transaction pipeline made no progress for more than " + maxStallMillis + "ms"
				);
				final TransactionException failure = new TransactionException(
					"Commit progress for catalog version " + entry.getKey() + " has been pending for more " +
						"than " + maxStallMillis + "ms " +
						(passedByLiveView ?
							"and the live view has already moved past it. " :
							"without the transaction pipeline making any progress. ") +
						"The transaction pipeline dropped this record; failing it to unblock waiters."
				);
				if (failStalledEntry(pendingEntry, failure)) {
					failed++;
				}
			}
			// failing the record has already deregistered it through its completion callback - this removes a
			// record that completed but whose callback has not run yet
			removeIfSettled(entry.getKey(), pendingEntry);
		}
		return failed;
	}

	/**
	 * Settles pending records, failing unclaimed records with a [TransactionException] describing the
	 * reason. Settled records leave the registry. Intended for a pipeline that will not complete the
	 * registered records - a suspended catalog, and through [#failAllPendingAndLaterRegistrations] a
	 * closed transaction manager or a retired catalog incarnation. Records registered later are not
	 * affected.
	 *
	 * A record whose successful completion is still running its session termination keeps that claim
	 * and stays registered until its completion settles it; one whose completion is only queued is
	 * replayed on confirmed publication and failed otherwise. A record claimed by a publication round that has not
	 * submitted its notifications yet is settled by that round ([#claimPublication]).
	 *
	 * @param reason human-readable description included in the exception message (e.g.
	 *               `"transaction manager is being closed"`)
	 */
	public void failAllPending(@Nonnull String reason) {
		for (final Map.Entry<Long, PendingEntry> entry : this.pending.entrySet()) {
			failTerminatedEntry(entry.getKey(), entry.getValue(), reason);
		}
	}

	/**
	 * Fails every still-registered record as [#failAllPending] does, and every record registered from now on.
	 * Meant for a pipeline that will never run again - a closed transaction manager, or one whose catalog
	 * incarnation left the live view - where a record registered concurrently would otherwise wait for nothing.
	 *
	 * A suspension must not use it: conflict resolution appends a commit to the WAL even when its registration
	 * fails, so failing a later registration would report a written commit as failed.
	 *
	 * @param reason human-readable description included in the exception message
	 */
	public void failAllPendingAndLaterRegistrations(@Nonnull String reason) {
		this.terminalReason = reason;
		failAllPending(reason);
	}

	/**
	 * Settles a record on pipeline termination or defers the decision to its publisher.
	 *
	 * @param version version assigned to the record
	 * @param entry pending record at that version
	 * @param reason why the pipeline stopped
	 */
	private void failTerminatedEntry(long version, @Nonnull PendingEntry entry, @Nonnull String reason) {
		// stored first, so that a publication round holding the claim replays this failure if its submission is refused
		entry.terminationReason().set(reason);
		if (!isSettled(entry.record()) && entry.claim().get() != Completion.PUBLISHING) {
			log.warn("Settling pending commit for catalog version {} because {}.", version, reason);
			failStalledEntry(
				entry,
				new TransactionException(
					"Commit progress for catalog version " + version + " is being failed because " + reason +
						". The transaction pipeline will no longer complete this record."
				)
			);
		}
		removeIfSettled(version, entry);
	}

	/**
	 * Removes a record the pipeline has nothing left to do for. Called when the visibility completes and again after
	 * the pipeline has reported the outcome, because either of them can come first.
	 *
	 * @param version version assigned to the record
	 * @param entry   pending record at that version
	 */
	private void removeIfSettled(long version, @Nonnull PendingEntry entry) {
		if (isSettled(entry.record())) {
			this.pending.remove(version, entry);
		}
	}

	/**
	 * Checks that termination has started and all three stages have settled. A completed visibility stage
	 * alone is not enough, the client may have completed it itself.
	 *
	 * @param record the record to check
	 * @return true if the pipeline has nothing left to do for the record
	 */
	private static boolean isSettled(@Nonnull CommitProgressRecord record) {
		return record.isTerminationStarted() && record.isDone();
	}

	/**
	 * Replays confirmed publications, leaves an active publication to its owner and fails lost records.
	 *
	 * @param entry stalled record and its claim
	 * @param failure cause to report
	 * @return whether this call failed the record
	 */
	private static boolean failStalledEntry(@Nonnull PendingEntry entry, @Nonnull Throwable failure) {
		final CommitProgressRecord record = entry.record();
		final Completion claimed = entry.claim().compareAndExchange(null, Completion.FAILURE);
		if (claimed == null) {
			record.completeExceptionally(failure);
			return true;
		} else if (claimed == Completion.PUBLISHED_QUEUED) {
			// shutdownNow may discard an accepted delivery. Replay the known outcome inline.
			record.complete(entry.commitVersions());
			return false;
		} else if (claimed == Completion.SUCCESS_QUEUED) {
			record.onConflictResolved().toCompletableFuture().completeExceptionally(failure);
			record.onWalAppended().toCompletableFuture().completeExceptionally(failure);
			if (!record.isTerminationStarted()) {
				record.complete(record.getTerminationStage(), entry.commitVersions());
			}
			return record.onChangesVisible().toCompletableFuture().completeExceptionally(failure);
		}
		return false;
	}

	/**
	 * Returns the number of records currently registered and not yet completed. Intended for tests
	 * and observability — not on a hot path.
	 *
	 * @return the count of pending entries in the registry
	 */
	public int size() {
		return this.pending.size();
	}

	/**
	 * Entry stored alongside each pending record. Keeping the [CommitVersions] here avoids having
	 * to reconstruct them at fan-out time — [CommitProgressRecord#complete] needs them to invoke
	 * the termination callback with the correct per-record versions even though the underlying
	 * future chain derives its value from the previous stage.
	 *
	 * @param record               the in-flight commit progress record waiting for pipeline completion
	 * @param commitVersions       the versions assigned to this record at conflict-resolution time
	 * @param registeredAtNanos    the [#nanoClock] reading at the registration - the moment the pipeline took
	 *                             the record over
	 * @param claim                holder of the completion that owns session termination; empty until a claim
	 * @param successQueuedAtNanos the [#nanoClock] reading when a successful claim queued the completion of the
	 *                             future, which lets the sweep tell a queued completion from a stranded one
	 * @param terminationReason    why the pipeline stopped, once it did; a publication round that held the claim at
	 *                             that moment replays the failure if its submission is refused
	 */
	private record PendingEntry(
		@Nonnull CommitProgressRecord record,
		@Nonnull CommitVersions commitVersions,
		long registeredAtNanos,
		@Nonnull AtomicReference<Completion> claim,
		@Nonnull AtomicLong successQueuedAtNanos,
		@Nonnull AtomicReference<String> terminationReason
	) {
	}

	/**
	 * The completion that owns the record's session termination callback.
	 */
	private enum Completion {
		/** A trunk task or range fan-out owns session termination while it queues visibility. */
		SUCCESS,
		/** Termination has returned and only the queued future completion may need recovery. */
		SUCCESS_QUEUED,
		/** A publication round decides the outcome once it has submitted or failed to submit its notifications. */
		PUBLISHING,
		/** A successful publication whose executor delivery can be replayed by the watchdog or at shutdown. */
		PUBLISHED_QUEUED,
		/** The failing publisher owns session termination and future completion. */
		FAILURE
	}

}
