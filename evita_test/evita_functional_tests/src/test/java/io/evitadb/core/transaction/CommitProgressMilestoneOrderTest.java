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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks notification order when a commit's WAL session hook overlaps a visibility request on the same record.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Commit progress milestone order")
@Tag(ENGINE)
@Tag(TRANSACTION)
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class CommitProgressMilestoneOrderTest {

	/** Deadline that bounds each fixture wait. */
	private static final long WAIT_SECONDS = 30L;

	/**
	 * Holds the WAL session hook while another publisher offers visibility on the same record.
	 *
	 * @throws Exception if the WAL milestone cannot be delivered
	 */
	@Test
	@DisplayName("should deliver the WAL milestone before visibility requested during its session hook")
	void shouldDeliverWalFirstWhenVisibilityIsRequestedDuringItsHook() throws Exception {
		final CountDownLatch inWalHook = new CountDownLatch(1);
		final CountDownLatch resume = new CountDownLatch(1);
		final CommitProgressRecord record = new CommitProgressRecord((versions, failure) -> {
			inWalHook.countDown();
			await(resume);
		});
		record.setTerminationStage(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
		final CommitVersions versions = new CommitVersions(2L, 1);
		record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, Runnable::run);
		final List<String> delivered = new CopyOnWriteArrayList<>();
		record.onWalAppended().thenRun(() -> delivered.add("wal"));
		record.onChangesVisible().thenRun(() -> delivered.add("visible"));
		final CompletableFuture<Void> wal = CompletableFuture.runAsync(
			() -> record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, Runnable::run)
		);
		try {
			await(inWalHook);
			record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, Runnable::run);
			assertFalse(record.onChangesVisible().toCompletableFuture().isDone(), "Visibility overtook the WAL hook");
		} finally {
			resume.countDown();
		}
		wal.get(WAIT_SECONDS, TimeUnit.SECONDS);
		assertEquals(List.of("wal", "visible"), delivered);
		assertEquals(versions, record.onWalAppended().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS));
		assertEquals(versions, record.onChangesVisible().toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS));
	}

	/** Both immediate and chained dispatch failures must preserve the outcome and release the next slot. */
	@Test
	@DisplayName("Both immediate and deferred executor failures release the next slot")
	void shouldRecoverFromDispatchFailureAtEitherEndOfTheQueue() {
		final CommitProgressRecord record = new CommitProgressRecord();
		final CommitVersions versions = new CommitVersions(2L, 1);
		final List<Runnable> queued = new ArrayList<>();
		record.complete(CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION, versions, task -> {
			throw new IllegalStateException("Executor stopped");
		});
		assertEquals(versions, record.onConflictResolved().toCompletableFuture().getNow(null));
		record.complete(CommitBehavior.WAIT_FOR_WAL_PERSISTENCE, versions, queued::add);
		record.complete(CommitBehavior.WAIT_FOR_CHANGES_VISIBLE, versions, task -> {
			throw new RejectedExecutionException();
		});
		assertFalse(record.onChangesVisible().toCompletableFuture().isDone());
		queued.getFirst().run();
		assertTrue(record.isCompletedSuccessfully());
	}

	/**
	 * Awaits a fixture gate with a bounded failure deadline.
	 *
	 * @param latch gate that must open
	 */
	private static void await(@Nonnull CountDownLatch latch) {
		try {
			assertTrue(latch.await(WAIT_SECONDS, TimeUnit.SECONDS), "Expected the pipeline gate to open");
		} catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}
}
