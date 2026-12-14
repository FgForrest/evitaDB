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

import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies what the caller of a failing updater gets on a live catalog, through each entry point that runs an updater
 * in a session of its own: the updater's exception itself, as soon as the call returns, with the updater's writes
 * rolled back and its session closed. A warming-up catalog delivers the same exception only once the close has
 * flushed - see `WarmUpFlushPublicationTest` - while a live catalog has nothing to flush and fails at once.
 */
@DisplayName("Failed updater on a live catalog")
@Tag(ENGINE)
@Tag(TRANSACTION)
class UpdateCatalogFailureDeliveryTest implements EvitaTestSupport {

	/** The milestone every entry point is called with. */
	private static final CommitBehavior COMMIT_BEHAVIOR = CommitBehavior.WAIT_FOR_CONFLICT_RESOLUTION;

	/** Storage directories of the current test. */
	@Nullable private TestPaths paths;
	/** Embedded engine serving the current test, with its catalog already live. */
	@Nullable private Evita evita;

	/** Creates a catalog with an empty product collection and takes it live. */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("UpdateCatalogFailureDelivery");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
		});
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
	}

	/** Releases the embedded engine and its test directories. */
	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		if (this.paths != null) {
			cleanupTestPaths(this.paths);
		}
	}

	/** Verifies that the updater's exception arrives unchanged and leaves neither its write nor its session behind. */
	@ParameterizedTest
	@EnumSource(UpdateApi.class)
	@DisplayName("Delivers the updater's own exception, rolls its write back and closes its session")
	void shouldDeliverUpdaterFailureAndRollBackWhenCatalogIsLive(@Nonnull UpdateApi api) {
		final EvitaInvalidUsageException failure = new EvitaInvalidUsageException("The updater failed");
		final AtomicReference<UUID> updaterSession = new AtomicReference<>();
		final Consumer<EvitaSessionContract> updater = session -> {
			updaterSession.set(session.getId());
			session.createNewEntity(Entities.PRODUCT, 1).upsertVia(session);
			throw failure;
		};

		final Throwable delivered = api.deliverFailure(this.evita, updater);

		assertSame(failure, delivered);
		assertTrue(
			this.evita.getSessionById(updaterSession.get()).isEmpty(), "The failed updater's session must be closed"
		);
		try (final EvitaSessionContract next = this.evita.createReadWriteSession(TEST_CATALOG)) {
			assertTrue(
				next.getEntity(Entities.PRODUCT, 1).isEmpty(), "The failed updater's write must be rolled back"
			);
		}
	}

	/** Entry points that open a session for a caller-provided updater and close it. */
	private enum UpdateApi {
		/** A result-bearing blocking update. */
		SYNC_FUNCTION,
		/** A blocking update with no result. */
		SYNC_CONSUMER,
		/** A result-bearing asynchronous update, which on a live catalog rethrows instead of returning a stage. */
		ASYNC_FUNCTION,
		/** An asynchronous update reporting progress, which on a live catalog returns it already failed. */
		ASYNC_CONSUMER;

		/**
		 * Runs `updater` through this entry point and returns the exception its caller receives.
		 *
		 * @param evita   the engine whose live catalog the updater writes to
		 * @param updater the logic that writes and then throws
		 * @return the exception the caller of this entry point receives
		 */
		@Nonnull
		Throwable deliverFailure(@Nonnull Evita evita, @Nonnull Consumer<EvitaSessionContract> updater) {
			final Function<EvitaSessionContract, Void> function = session -> {
				updater.accept(session);
				return null;
			};
			return switch (this) {
				case SYNC_FUNCTION -> assertThrows(
					EvitaInvalidUsageException.class,
					() -> evita.updateCatalog(TEST_CATALOG, function, COMMIT_BEHAVIOR)
				);
				case SYNC_CONSUMER -> assertThrows(
					EvitaInvalidUsageException.class,
					() -> evita.updateCatalog(TEST_CATALOG, updater, COMMIT_BEHAVIOR)
				);
				case ASYNC_FUNCTION -> assertThrows(
					EvitaInvalidUsageException.class,
					() -> evita.updateCatalogAsync(TEST_CATALOG, function, COMMIT_BEHAVIOR)
				);
				case ASYNC_CONSUMER -> {
					final CompletableFuture<CommitVersions> stage = evita
						.updateCatalogAsync(TEST_CATALOG, updater, COMMIT_BEHAVIOR)
						.on(COMMIT_BEHAVIOR)
						.toCompletableFuture();
					assertTrue(stage.isDone(), "A live catalog must fail the progress before the call returns");
					yield assertThrows(CompletionException.class, stage::join).getCause();
				}
			};
		}
	}
}
