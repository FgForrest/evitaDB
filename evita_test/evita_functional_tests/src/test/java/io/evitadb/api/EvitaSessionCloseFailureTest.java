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

package io.evitadb.api;

import io.evitadb.api.exception.RollbackException;
import io.evitadb.core.Evita;
import io.evitadb.core.session.EvitaInternalSessionContract;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.api.TransactionContract.CommitBehavior.WAIT_FOR_CHANGES_VISIBLE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.SESSION;
import static io.evitadb.utils.ExceptionUtils.getRootCause;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises session close with a pending write in warm-up and transactional catalogs.
 */
@DisplayName("Session close with a pending write")
@Tag(ENGINE)
@Tag(SESSION)
class EvitaSessionCloseFailureTest implements EvitaTestSupport {

	/** Bounds the initial close and any subsequent wait on its progress. */
	private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);

	/** Rejects the real warm-up flush dispatch after all writes have returned. */
	@Test
	@DisplayName("Settles the session after the executor rejects the warm-up flush")
	void shouldSettleSessionWhenWarmUpFlushDispatchIsRejected() {
		final TestPaths paths = createTestPaths("SessionCloseRejectedFlush");
		final AtomicReference<UUID> targetSessionId = new AtomicReference<>();
		final AtomicInteger terminationCount = new AtomicInteger();
		final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build(), null, closed -> {
			if (closed.getId().equals(targetSessionId.get())) {
				terminationCount.incrementAndGet();
			}
		});
		try (evita) {
			final EvitaInternalSessionContract session = openPendingWrite(evita, CatalogState.WARMING_UP);
			targetSessionId.set(session.getId());
			final CommitProgressRecord progress = session.getCommitProgress();
			try {
				// The pending write leaves work for close to dispatch. Shut down the real executor just before close.
				evita.getTransactionExecutor().shutdown();
				final RuntimeException failure = assertTimeoutPreemptively(
					CLOSE_TIMEOUT, () -> assertThrows(RuntimeException.class, session::close)
				);
				assertInstanceOf(RejectedExecutionException.class, getRootCause(failure));
				assertAll(
					() -> assertEquals(1, terminationCount.get(), "Termination count after the rejected close"),
					() -> assertFailedClose(session, progress, getRootCause(failure)),
					() -> assertEquals(1, terminationCount.get(), "Termination count after the repeated close")
				);
			} finally {
				// Engine-wide catalog teardown also submits work to the stopped executor.
				evita.getCatalogInstanceOrThrowException(TEST_CATALOG).terminate();
			}
		} finally {
			evita.getEngineTransactionManager().close();
			cleanupTestPaths(paths);
		}
	}

	/** Exercises an Error from a real transaction's registered resources before its WAL hand-off. */
	@Test
	@DisplayName("Settles the session after transaction cleanup throws an Error")
	void shouldSettleSessionWhenTransactionCleanupThrowsError() {
		final TestPaths paths = createTestPaths("SessionCloseTransactionError");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			final EvitaInternalSessionContract session = openPendingWrite(evita, CatalogState.ALIVE);
			final CommitProgressRecord progress = session.getCommitProgress();
			final AssertionError cleanupError = new AssertionError("Transaction closeable failed");
			session.execute(ignored -> {
				Transaction.registerCloseable(() -> { throw cleanupError; });
			});
			try {
				final Throwable failure = assertTimeoutPreemptively(
					CLOSE_TIMEOUT, () -> assertThrows(Throwable.class, session::close)
				);
				assertSame(cleanupError, getRootCause(failure));
				assertAll(
					() -> assertFailedClose(session, progress, cleanupError),
					() -> assertTimeoutPreemptively(CLOSE_TIMEOUT, () -> {
						try (final EvitaSessionContract reader = evita.createReadOnlySession(TEST_CATALOG)) {
							assertTrue(reader.getEntity(Entities.PRODUCT, 1).isEmpty(), "Failed close wrote an entity");
						}
					})
				);
			} finally {
				// Let the engine tear down even when the regression leaves progress pending after the assertions.
				if (!progress.isDone()) {
					progress.completeExceptionally(cleanupError);
				}
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Verifies that a cleanup Error leaves the outcome recorded by rollback intact. */
	@Test
	@DisplayName("Preserves the rollback outcome when transaction cleanup throws an Error")
	void shouldPreserveRollbackOutcomeWhenTransactionCleanupThrowsError() {
		final TestPaths paths = createTestPaths("SessionCloseRollbackError");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			final EvitaInternalSessionContract session = openPendingWrite(evita, CatalogState.ALIVE);
			final CommitProgressRecord progress = session.getCommitProgress();
			final AssertionError cleanupError = new AssertionError("Rollback closeable failed");
			session.execute(ignored -> {
				Transaction.registerCloseable(() -> { throw cleanupError; });
			});
			session.setRollbackOnly();

			assertAll(
				() -> assertTimeoutPreemptively(CLOSE_TIMEOUT, () -> {
					assertSame(cleanupError, getRootCause(assertThrows(Throwable.class, session::close)));
				}),
				() -> assertFalse(session.isActive(), "The rolled-back session must be inactive"),
				() -> assertTimeoutPreemptively(CLOSE_TIMEOUT, () -> {
					assertInstanceOf(RollbackException.class, assertThrows(CompletionException.class, () -> {
						progress.on(WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join();
					}).getCause());
				}),
				() -> assertTimeoutPreemptively(CLOSE_TIMEOUT, () -> {
					assertThrows(RollbackException.class, session::close);
				})
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Verifies that ordinary warm-up flushes and transactional writes still complete successfully. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
	@DisplayName("Completes progress when the pending write closes normally")
	void shouldCompleteProgressWhenCloseSucceeds(@Nonnull CatalogState state) {
		final TestPaths paths = createTestPaths("SessionCloseSuccess");
		try (final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			final EvitaInternalSessionContract session = openPendingWrite(evita, state);
			final CommitProgressRecord progress = session.getCommitProgress();
			final AtomicBoolean resourceClosed = new AtomicBoolean();
			if (state == CatalogState.ALIVE) {
				session.execute(ignored -> { Transaction.registerCloseable(() -> resourceClosed.set(true)); });
			}
			assertTimeoutPreemptively(CLOSE_TIMEOUT, () -> {
				session.close();
				progress.on(WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join();
			});
			assertFalse(session.isActive());
			assertTrue(progress.isCompletedSuccessfully());
			if (state == CatalogState.ALIVE) {
				assertTrue(resourceClosed.get());
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/** Creates a catalog in the requested state and opens a writer with one pending entity mutation. */
	@Nonnull
	private static EvitaInternalSessionContract openPendingWrite(@Nonnull Evita evita, @Nonnull CatalogState state) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
		});
		if (state == CatalogState.ALIVE) {
			evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
		}
		final EvitaInternalSessionContract session =
			(EvitaInternalSessionContract) evita.createReadWriteSession(TEST_CATALOG);
		session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
		return session;
	}

	/** Checks termination, the settled progress, and bounded failure delivery to a repeated close. */
	private static void assertFailedClose(
		@Nonnull EvitaInternalSessionContract session,
		@Nonnull CommitProgressRecord progress,
		@Nonnull Throwable cause
	) {
		assertAll(
			() -> assertFalse(session.isActive(), "The session must be inactive"),
			() -> {
				assertTrue(progress.isDone(), "All commit stages must be settled");
				assertTrue(progress.isCompletedExceptionally(), "Commit progress must report failure");
				assertSame(cause, assertThrows(CompletionException.class, () -> {
					progress.on(WAIT_FOR_CHANGES_VISIBLE).toCompletableFuture().join();
				}).getCause());
			},
			() -> assertTimeoutPreemptively(CLOSE_TIMEOUT, () -> {
				assertSame(cause, getRootCause(assertThrows(Throwable.class, session::close)));
			})
		);
	}
}
