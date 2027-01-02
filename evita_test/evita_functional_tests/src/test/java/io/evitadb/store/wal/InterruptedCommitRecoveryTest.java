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

package io.evitadb.store.wal;

import io.evitadb.api.CatalogState;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.core.Evita;
import io.evitadb.store.wal.InterruptedCommitTestSupport.CutPoint;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;

import static io.evitadb.test.EvitaTestSupport.catalogDirectory;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Restarts an engine whose process was killed while a commit was being appended to the write-ahead log.
 *
 * Nobody was told that the interrupted commit succeeded, so it has to disappear without a trace, and everything
 * committed before it has to be there. The state the killed process leaves behind is produced by
 * {@link InterruptedCommitTestSupport} from a real commit of a second engine.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Engine restart after a commit was interrupted")
@Tag(ENGINE)
@Tag(WAL)
@Tag(TRANSACTION)
class InterruptedCommitRecoveryTest implements EvitaTestSupport {
	private TestPaths paths;
	/**
	 * Storage of the engine that carries out the commit the killed process did not finish.
	 */
	private TestPaths committedPaths;

	/**
	 * Creates the only entity type the tests write and turns the catalog transactional.
	 *
	 * @param evita the running engine
	 */
	private static void defineCatalogAndGoLive(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().updateVia(session);
				session.goLiveAndClose();
			}
		);
	}

	/**
	 * Commits one transaction creating a single product and waits until it is visible.
	 *
	 * @param evita      the running engine
	 * @param primaryKey the primary key of the product
	 */
	private static void commitProduct(@Nonnull Evita evita, int primaryKey) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.upsertEntity(session.createNewEntity(Entities.PRODUCT, primaryKey));
			},
			CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
		);
	}

	/**
	 * Tells whether the catalog holds the product.
	 *
	 * @param evita      the running engine
	 * @param primaryKey the primary key of the product
	 * @return true when the product is there
	 */
	private static boolean hasProduct(@Nonnull Evita evita, int primaryKey) {
		return evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntity(Entities.PRODUCT, primaryKey).isPresent();
			}
		);
	}

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(InterruptedCommitRecoveryTest.class.getSimpleName());
		this.committedPaths = createTestPaths(InterruptedCommitRecoveryTest.class.getSimpleName() + "Committed");
		Files.createDirectories(this.paths.storage());
	}

	@AfterEach
	void tearDown() {
		cleanupTestPaths(this.paths);
		cleanupTestPaths(this.committedPaths);
	}

	/**
	 * A storage folder lives through many crashes. Each recovery sets the damaged log aside before it cuts it, and
	 * what one recovery leaves behind must not stand in the way of the next one - hence the second round.
	 *
	 * @param cutPoint how much of the interrupted transactions reached the log
	 */
	@ParameterizedTest(name = "log ends {0}")
	@EnumSource(CutPoint.class)
	@DisplayName("should open the catalog with everything committed before, after every interrupted commit")
	void shouldOpenCatalogWithCommittedDataWhenCommitsAreInterruptedRepeatedly(
		@Nonnull CutPoint cutPoint
	) throws IOException {
		try (final Evita evita = startEvita(this.paths)) {
			defineCatalogAndGoLive(evita);
			commitProduct(evita, 1);
		}

		for (int committedProducts = 1; committedProducts <= 2; committedProducts++) {
			final int interruptedProduct = 100 + committedProducts;
			interruptCommitOfProduct(interruptedProduct, cutPoint);

			try (final Evita evita = startEvita(this.paths)) {
				assertEquals(
					CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow(),
					"Only an unacknowledged commit was interrupted, so the catalog must open (interruption no. " +
						committedProducts + ")."
				);
				for (int primaryKey = 1; primaryKey <= committedProducts; primaryKey++) {
					assertTrue(hasProduct(evita, primaryKey), "Product " + primaryKey + " was committed and is lost.");
				}
				assertFalse(hasProduct(evita, interruptedProduct), "The interrupted commit must not take effect.");

				final long versionAfterRestart = evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion();
				commitProduct(evita, committedProducts + 1);
				assertEquals(
					versionAfterRestart + 1, evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion(),
					"The next commit must take the version the interrupted one did not use up."
				);
			}
		}

		try (final Evita evita = startEvita(this.paths)) {
			assertTrue(hasProduct(evita, 3), "The product committed after the last recovery must survive a restart.");
		}
	}

	/**
	 * Leaves the stopped storage as a process killed in the middle of committing the product would.
	 *
	 * @param primaryKey the primary key of the product whose commit is interrupted
	 * @param cutPoint   how much of the transaction reached the log
	 * @throws IOException when the storage cannot be copied
	 */
	private void interruptCommitOfProduct(int primaryKey, @Nonnull CutPoint cutPoint) throws IOException {
		InterruptedCommitTestSupport.copyStorage(this.paths.storage(), this.committedPaths.storage());
		try (final Evita evita = startEvita(this.committedPaths)) {
			commitProduct(evita, primaryKey);
		}
		InterruptedCommitTestSupport.interruptCommit(
			catalogDirectory(this.committedPaths.storage(), TEST_CATALOG),
			catalogDirectory(this.paths.storage(), TEST_CATALOG),
			cutPoint
		);
	}

	/**
	 * Starts an engine over the passed folders and waits until it has loaded what they hold. An engine that reports
	 * a catalog it could not load is closed before the failure is passed on.
	 *
	 * @param testPaths the folders to start over
	 * @return the running engine
	 */
	@Nonnull
	private Evita startEvita(@Nonnull TestPaths testPaths) {
		final Evita evita = new Evita(
			newTestEvitaConfigurationBuilder(testPaths)
				.transaction(TransactionOptions.builder().build())
				.build()
		);
		try {
			evita.waitUntilFullyInitialized();
		} catch (RuntimeException e) {
			evita.close();
			throw e;
		}
		return evita;
	}

}
