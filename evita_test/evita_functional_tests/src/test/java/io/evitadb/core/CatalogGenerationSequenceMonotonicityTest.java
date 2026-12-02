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

package io.evitadb.core;

import io.evitadb.api.CatalogState;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.spi.store.engine.model.CatalogFolderBinding;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.spi.store.engine.model.EngineState;
import io.evitadb.store.engine.CatalogFolderClassification;
import io.evitadb.store.engine.CatalogFolderClassifier;
import io.evitadb.store.engine.CatalogFolderState;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.FileUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that one engine-wide sequence supplies generations for every catalog name. Folder tokens identify
 * catalog incarnations, so reusing one could let a replacement catalog satisfy an expectation recorded
 * against its predecessor. The tests read the live bindings and exercise the sources of the boot seed.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Catalog folder generation sequence monotonicity")
@Tag(ENGINE)
@Tag(MANAGEMENT)
class CatalogGenerationSequenceMonotonicityTest implements EvitaTestSupport {
	private TestPaths testPaths;
	private Path storageDirectory;

	/**
	 * Gives each test its own empty storage root, because the assertions name folders by literal generation and
	 * any directory already present would lift the boot seed.
	 *
	 * @throws IOException if the storage directory cannot be created
	 */
	@BeforeEach
	void setUp() throws IOException {
		this.testPaths = createTestPaths(CatalogGenerationSequenceMonotonicityTest.class.getSimpleName());
		this.storageDirectory = this.testPaths.storage();
		Files.createDirectories(this.storageDirectory);
	}

	/**
	 * Deletes the storage, work and export directories this test allocated.
	 */
	@AfterEach
	void tearDown() {
		cleanupTestPaths(this.testPaths);
	}

	/**
	 * Checks that discharging the last tombstone of a name does not reset the engine-wide counter, so the
	 * recreated catalog draws past the generation an unrelated catalog consumed in between.
	 */
	@Test
	@DisplayName("should not restart a catalog's generations once its last tombstone is discharged")
	void shouldNotRestartGenerationsOnceTheTombstoneIsDischarged() {
		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();

			evita.defineCatalog("products");
			assertEquals("products_1", boundFolderOf(evita, "products"));

			dropCatalog(evita, "products");
			// The drop commits the tombstone before deleting the folder. The next mutation discharges it and
			// consumes the next generation for an unrelated catalog.
			evita.defineCatalog("orders");

			evita.defineCatalog("products");
			assertEquals(
				"products_3", boundFolderOf(evita, "products"),
				"Recreation must advance the shared sequence even after the last reference to products is gone."
			);
		}
	}

	/**
	 * Checks that recreation draws past a dropped folder whose tombstone is still outstanding, and that the
	 * engine-wide counter keeps climbing across repeated drop and recreate rounds.
	 */
	@Test
	@DisplayName("should keep counting while a tombstone still names a folder the counter could redraw")
	void shouldKeepCountingWhileATombstoneIsOutstanding() {
		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();

			evita.defineCatalog("products");
			assertEquals("products_1", boundFolderOf(evita, "products"));

			dropCatalog(evita, "products");
			// No mutation in between: the recreation allocates its folder in its own work phase, which runs before
			// the commit that discharges the tombstone — so `products_1` is still under a standing order to be
			// deleted at the moment the number is drawn, and drawing it again would bind the new catalog to a
			// folder something is still instructed to destroy.
			evita.defineCatalog("products");
			assertEquals("products_2", boundFolderOf(evita, "products"));

			// Round two walks the same ground with a tombstone discharged in between, which is what makes the
			// assertion load-bearing rather than a restatement of the one above.
			dropCatalog(evita, "products");
			evita.defineCatalog("products");
			assertEquals(
				"products_3", boundFolderOf(evita, "products"),
				"The counter keeps climbing across any number of drop/recreate rounds."
			);
		}
	}

	/**
	 * Checks that allocations for different names and a recreated catalog use one sequence.
	 */
	@Test
	@DisplayName("should share folder generations across catalog names")
	void shouldShareFolderGenerationsAcrossCatalogNames() {
		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("products");
			assertEquals("products_1", boundFolderOf(evita, "products"));
			evita.defineCatalog("orders");
			assertEquals("orders_2", boundFolderOf(evita, "orders"));
			dropCatalog(evita, "products");
			evita.defineCatalog("products");
			assertEquals("products_3", boundFolderOf(evita, "products"));
		}
	}

	/**
	 * Checks that a directory can seed the allocator even when it holds no catalog.
	 *
	 * @throws IOException when the fixture directories cannot be created
	 */
	@Test
	@DisplayName("should seed above every generation carried by a directory")
	void shouldSeedAboveEveryDirectoryGeneration() throws IOException {
		Files.createDirectory(this.storageDirectory.resolve("alpha_7"));
		Files.createDirectory(this.storageDirectory.resolve("beta_3"));

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			assertEquals(
				List.of(
					new CatalogFolderClassification("alpha_7", CatalogFolderState.JUNK, null),
					new CatalogFolderClassification("beta_3", CatalogFolderState.JUNK, null)
				),
				CatalogFolderClassifier.classify(this.storageDirectory, evita.getEngineState().engineState())
			);
			evita.defineCatalog("gamma");
			assertEquals("gamma_8", boundFolderOf(evita, "gamma"));
		}
	}

	/**
	 * Checks that a renamed catalog still reserves its token after the catalog folder disappears.
	 */
	@Test
	@DisplayName("should not redraw the folder token of a missing catalog")
	void shouldNotRedrawMissingCatalogFolder() {
		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("alpha");
			assertEquals("alpha_1", boundFolderOf(evita, "alpha"));
			evita.renameCatalog("alpha", "sales");
			assertEquals("alpha_1", boundFolderOf(evita, "sales"));
		}
		FileUtils.deleteDirectory(this.storageDirectory.resolve("alpha_1"));

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			assertEquals(CatalogState.MISSING, evita.getCatalogState("sales").orElseThrow());
			assertEquals("alpha_1", boundFolderOf(evita, "sales"));
			evita.defineCatalog("alpha");
			final CatalogFolderBinding[] bindings = evita.getEngineState().engineState().catalogFolders();
			assertEquals("alpha_2", boundFolderOf(evita, "alpha"));
			assertEquals(
				bindings.length, Arrays.stream(bindings).map(CatalogFolderBinding::folderId).distinct().count(),
				"Each catalog binding must refer to a different folder."
			);
		}
	}

	/**
	 * Checks that a persisted tombstone still reserves its token after the folder has been deleted.
	 */
	@Test
	@DisplayName("should not redraw a tombstoned folder token after restart")
	void shouldNotRedrawTombstonedFolderAfterRestart() {
		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("products");
			assertEquals("products_1", boundFolderOf(evita, "products"));
			dropCatalog(evita, "products");
		}

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			assertFalse(Files.exists(this.storageDirectory.resolve("products_1")));
			assertTrue(
				Arrays.stream(evita.getEngineState().engineState().retiredFolders())
					.anyMatch(folder -> folder.folderId().id().equals("products_1")),
				"The persisted engine state must still name products_1 in a tombstone."
			);
			evita.defineCatalog("products");
			assertEquals("products_2", boundFolderOf(evita, "products"));
		}
	}

	/**
	 * Checks that deleting a retired folder during boot still leaves its generation reserved by the tombstone.
	 *
	 * @throws IOException when the retired directory cannot be recreated
	 */
	@Test
	@DisplayName("should not redraw a retired folder token after boot cleanup")
	void shouldNotRedrawRetiredFolderAfterBootCleanup() throws IOException {
		final Path retiredDirectory = this.storageDirectory.resolve("products_1");
		final EngineState<?> stateAfterDrop;
		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("products");
			assertEquals("products_1", boundFolderOf(evita, "products"));
			dropCatalog(evita, "products");
			stateAfterDrop = evita.getEngineState().engineState();
		}
		Files.createDirectory(retiredDirectory);
		assertTrue(
			CatalogFolderClassifier.classify(this.storageDirectory, stateAfterDrop)
				.contains(new CatalogFolderClassification("products_1", CatalogFolderState.RETIRED, "products"))
		);

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			assertFalse(Files.exists(retiredDirectory));
			evita.defineCatalog("products");
			assertEquals("products_2", boundFolderOf(evita, "products"));
		}
	}

	/**
	 * Checks that an allocation following the largest legacy generation advances without wrapping.
	 *
	 * @throws IOException when the fixture directory cannot be created
	 */
	@Test
	@DisplayName("should advance beyond the integer range")
	void shouldAdvanceBeyondTheIntegerRange() throws IOException {
		Files.createDirectory(this.storageDirectory.resolve("x_2147483647"));

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("x");
			assertEquals("x_2147483648", boundFolderOf(evita, "x"));
		}
	}

	/**
	 * Checks that a bound generation beyond the integer range still seeds the allocator after restart.
	 *
	 * @throws IOException when the fixture directory cannot be created
	 */
	@Test
	@DisplayName("should not redraw a bound folder generation beyond the integer range after restart")
	void shouldNotRedrawBoundFolderBeyondTheIntegerRangeAfterRestart() throws IOException {
		Files.createDirectory(this.storageDirectory.resolve("legacy_2147483647"));
		final Path productsDirectory = this.storageDirectory.resolve("products_2147483648");

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("products");
			assertEquals("products_2147483648", boundFolderOf(evita, "products"));
		}

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			assertTrue(Files.isDirectory(productsDirectory));
			assertEquals("products_2147483648", boundFolderOf(evita, "products"));
			assertTrue(
				CatalogFolderClassifier.classify(this.storageDirectory, evita.getEngineState().engineState())
					.contains(new CatalogFolderClassification("legacy_2147483647", CatalogFolderState.JUNK, null))
			);

			dropCatalog(evita, "products");
			assertFalse(Files.exists(productsDirectory));
			evita.defineCatalog("products");
			assertEquals("products_2147483649", boundFolderOf(evita, "products"));
		}
	}

	/**
	 * Checks that large numeric tails on unrelated directories cannot lift the starting generation.
	 *
	 * @throws IOException when the fixture directories cannot be created
	 */
	@Test
	@DisplayName("should ignore directory suffixes outside the integer range")
	void shouldIgnoreDirectorySuffixesOutsideTheIntegerRange() throws IOException {
		Files.createDirectory(this.storageDirectory.resolve("x_99999999999"));
		Files.createDirectory(this.storageDirectory.resolve("z_9223372036854775807"));

		try (final Evita evita = bootEvita()) {
			evita.waitUntilFullyInitialized();
			evita.defineCatalog("y");
			assertEquals("y_1", boundFolderOf(evita, "y"));
		}
	}

	/**
	 * Reads the folder token the passed catalog is bound to, through the engine state that is the sole authority
	 * on the mapping — never by joining the catalog's name onto the storage root, which has not named a folder
	 * the engine allocates since generations were introduced.
	 *
	 * @param evita       running engine to ask
	 * @param catalogName name of the catalog to resolve
	 * @return textual form of the folder token
	 */
	@Nonnull
	private static String boundFolderOf(@Nonnull Evita evita, @Nonnull String catalogName) {
		final CatalogFolderId folderId = evita.getEngineState().boundFolderIdFor(catalogName);
		assertNotNull(folderId, "Catalog `" + catalogName + "` is not bound to any folder!");
		return folderId.id();
	}

	/**
	 * Removes a catalog and waits for the removal to complete, so the tombstone and the folder deletion that
	 * follows it have both happened before the test proceeds.
	 *
	 * @param evita       running engine to ask
	 * @param catalogName name of the catalog to remove
	 */
	private static void dropCatalog(@Nonnull Evita evita, @Nonnull String catalogName) {
		evita.deleteCatalogIfExistsWithProgress(catalogName)
			.orElseThrow()
			.onCompletion()
			.toCompletableFuture()
			.join();
	}

	/**
	 * Boots an engine over this test's storage root. A second boot in the same test therefore seeds its counter
	 * from the engine state and folders the previous engine left behind.
	 *
	 * @return running engine the caller must close
	 */
	@Nonnull
	private Evita bootEvita() {
		return new Evita(
			newTestEvitaConfigurationBuilder(this.testPaths)
				.storage(
					StorageOptions.builder()
						.storageDirectory(this.storageDirectory)
						.workDirectory(this.testPaths.work())
						.build()
				)
				.transaction(
					TransactionOptions.builder()
						.transactionMemoryBufferLimitSizeBytes(1024 << 10)
						.transactionMemoryRegionCount(4)
						.build()
				)
				.build()
		);
	}

}
