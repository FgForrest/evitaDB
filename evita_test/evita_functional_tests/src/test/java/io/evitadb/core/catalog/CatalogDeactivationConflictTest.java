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

package io.evitadb.core.catalog;

import io.evitadb.api.CatalogState;
import io.evitadb.api.exception.ConflictingEngineMutationException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions;
import io.evitadb.api.requestResponse.schema.mutation.engine.SetCatalogMutabilityMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.test.utils.ReflectionUtils.setFieldValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises recovery from an unpublishable catalog while an engine mutation still owns its conflict key.
 */
@DisplayName("Automatic catalog deactivation during an engine mutation conflict")
@Tag(ENGINE)
@Tag(TRANSACTION)
class CatalogDeactivationConflictTest implements EvitaTestSupport {

	/**
	 * Raises the barrier before the mutability operation finalizes, then checks recovery on the same engine.
	 */
	@Test
	@DisplayName("should deactivate and reload the catalog after the conflicting mutation finalizes")
	void shouldDeactivateAndReloadTheCatalogAfterTheConflictingMutationFinalizes() throws Exception {
		final TestPaths paths = createTestPaths("CatalogDeactivationConflictTest");
		final ScheduledThreadPoolExecutor recoveryExecutor = new ScheduledThreadPoolExecutor(
			1, Thread.ofPlatform().daemon().name("catalog-deactivation-test-", 0).factory()
		);
		final Scheduler catalogScheduler = new Scheduler(recoveryExecutor);
		try (
			final Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build());
			final AutoCloseable stopRecovery = recoveryExecutor::shutdownNow
		) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("Product");
			});
			final Catalog catalog = (Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG);
			setFieldValue(catalog, "scheduler", catalogScheduler);

			try (
				final CatalogUnpublishableBarrierAssertions.SettledStateLatch deactivation =
					CatalogUnpublishableBarrierAssertions.subscribeToSettledState(
						evita, TEST_CATALOG, CatalogState.INACTIVE
					)
			) {
				final CountDownLatch ownerAtCompletion = new CountDownLatch(1);
				final CountDownLatch releaseOwner = new CountDownLatch(1);
				final CompletableFuture<Void> gateResult = new CompletableFuture<>();
				final CompletableFuture<Void> ownerCompletion;
				try {
					ownerCompletion = evita.applyMutation(
						new SetCatalogMutabilityMutation(TEST_CATALOG, true),
						percentage -> {
							if (percentage == 100) {
								// The callback runs before finalization releases the key.
								ownerAtCompletion.countDown();
								try {
									assertTrue(
										releaseOwner.await(45, TimeUnit.SECONDS), "Test did not release the owner"
									);
									gateResult.complete(null);
								} catch (InterruptedException ex) {
									Thread.currentThread().interrupt();
									gateResult.completeExceptionally(ex);
								} catch (AssertionError ex) {
									gateResult.completeExceptionally(ex);
								}
							}
						}
					).onCompletion().toCompletableFuture();
					assertTrue(
						ownerAtCompletion.await(30, TimeUnit.SECONDS), "Conflicting mutation did not reach its gate"
					);
					assertThrows(
						ConflictingEngineMutationException.class,
						() -> evita.deactivateCatalogWithProgress(TEST_CATALOG)
					);

					catalog.markUnpublishable(new IllegalStateException("Test publication refusal"));
					// This fence runs after the first recovery task on the single worker. It must return
					// while the owner is still held, even if recovery has more attempts pending.
					final Future<?> fence = recoveryExecutor.submit(() -> {});
					try {
						fence.get(10, TimeUnit.SECONDS);
						// The retries after the 200, 400 and 800 ms delays fall inside this hold and are refused,
						// so recovery must keep the request pending across several refusals.
						assertThrows(TimeoutException.class, () -> ownerCompletion.get(2500, TimeUnit.MILLISECONDS));
					} finally {
						fence.cancel(true);
					}
				} finally {
					releaseOwner.countDown();
				}

				ownerCompletion.get(30, TimeUnit.SECONDS);
				gateResult.get(30, TimeUnit.SECONDS);
				deactivation.await();
			}

			assertEquals(CatalogState.INACTIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			// The settled event can arrive before deactivation has released its own key.
			CatalogUnpublishableBarrierAssertions.activateWithConflictRetry(evita, TEST_CATALOG);
			assertEquals(CatalogState.WARMING_UP, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			evita.queryCatalog(TEST_CATALOG, session -> {
				assertTrue(session.getEntitySchema("Product").isPresent());
			});
		} finally {
			cleanupTestPaths(paths);
		}
	}
}
