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

package io.evitadb.store.catalog;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.core.Evita;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.STORAGE;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that a catalog renamed, or put in place of another one, while it was still warming up loads after a
 * restart once its go-live compacted the catalog data file.
 *
 * A rename or replace moves no file: the catalog keeps writing its files under the prefix they already carry, so from
 * then on the catalog name and the storage prefix differ. The go-live publishes the first `ALIVE` bootstrap record, and
 * when the thresholds say so it first compacts the catalog data file into a file with the next index. A reload derives
 * the name of the file to open from the storage prefix and the index the record names - so the compacted file must be
 * named with the prefix too, or the reload finds no file at that index and the catalog comes back corrupted.
 *
 * The prefix diverges through two different services, and both are exercised: the one the relabel itself builds in
 * the running engine, and the one a restart between the relabel and the go-live loads from disk. Every flush compacts
 * here (no size threshold, no interval, any waste suffices), no checkpoint is deferred, and time travel is off. Nothing
 * runs between the go-live and the close, so the record the restart follows is the one the go-live published.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Go-live compaction of a catalog renamed or replaced while warming up")
@Tag(STORAGE)
@Tag(MANAGEMENT)
class WarmUpRelabelGoLiveCompactionTest implements EvitaTestSupport {
	/**
	 * Name of the catalog before the relabel, and therefore the prefix its files keep carrying after it.
	 */
	private static final String SOURCE = "goLiveSource";
	/**
	 * Name of the catalog after the relabel.
	 */
	private static final String TARGET = "goLiveTarget";
	/**
	 * Entity type of the products the catalog is filled with.
	 */
	private static final String PRODUCT = "product";
	/**
	 * Attribute holding the name of a product.
	 */
	private static final String NAME = "name";
	/**
	 * Number of products the catalog is filled with.
	 */
	private static final int PRODUCT_COUNT = 10;

	/**
	 * Test directories allocated by the running test, removed after it.
	 */
	private final List<TestPaths> allocatedPaths = new ArrayList<>(1);
	/**
	 * The engine currently running, closed after the test.
	 */
	@Nullable private Evita evita;

	/**
	 * Closes the running engine and removes the test directories.
	 */
	@AfterEach
	void tearDown() {
		if (this.evita != null) {
			this.evita.close();
			this.evita = null;
		}
		this.allocatedPaths.forEach(this::cleanupTestPaths);
	}

	/**
	 * The relabel builds the service the go-live runs on, inheriting the prefix of the service it replaces.
	 */
	@Nested
	@DisplayName("When the catalog goes live in the engine that relabelled it")
	class WhenGoingLiveInTheSameEngine {

		/**
		 * Renames the warming-up catalog and takes it live in the same engine.
		 */
		@Test
		@DisplayName("should load alive after a restart when it was renamed")
		void shouldLoadAliveAfterRestartWhenRenamed() {
			assertGoLiveSurvivesRestart("goLiveRename", Relabel.RENAME, false);
		}

		/**
		 * Puts the warming-up catalog in place of another one and takes it live in the same engine.
		 */
		@Test
		@DisplayName("should load alive after a restart when it replaced an existing catalog")
		void shouldLoadAliveAfterRestartWhenReplacingExistingCatalog() {
			assertGoLiveSurvivesRestart("goLiveReplaceExisting", Relabel.REPLACE_EXISTING, false);
		}

		/**
		 * Puts the warming-up catalog in place of a catalog that does not exist and takes it live in the same engine.
		 */
		@Test
		@DisplayName("should load alive after a restart when it replaced an absent catalog")
		void shouldLoadAliveAfterRestartWhenReplacingAbsentCatalog() {
			assertGoLiveSurvivesRestart("goLiveReplaceAbsent", Relabel.REPLACE_ABSENT, false);
		}
	}

	/**
	 * The go-live runs on a service loaded from disk, which discovers the prefix from the folder's bootstrap file.
	 */
	@Nested
	@DisplayName("When the engine restarts between the relabel and the go-live")
	class WhenRestartedBeforeGoingLive {

		/**
		 * Renames the warming-up catalog, restarts the engine and takes the catalog live.
		 */
		@Test
		@DisplayName("should load alive after another restart when it was renamed")
		void shouldLoadAliveAfterRestartWhenRenamed() {
			assertGoLiveSurvivesRestart("goLiveRenameReload", Relabel.RENAME, true);
		}

		/**
		 * Puts the warming-up catalog in place of another one, restarts the engine and takes the catalog live.
		 */
		@Test
		@DisplayName("should load alive after another restart when it replaced an existing catalog")
		void shouldLoadAliveAfterRestartWhenReplacingExistingCatalog() {
			assertGoLiveSurvivesRestart("goLiveReplaceExistingReload", Relabel.REPLACE_EXISTING, true);
		}
	}

	/**
	 * Selects how the warming-up catalog takes its new name.
	 */
	private enum Relabel {
		/**
		 * The catalog is renamed to a name no catalog holds.
		 */
		RENAME(false),
		/**
		 * The catalog replaces another, warming-up catalog, which is dropped.
		 */
		REPLACE_EXISTING(true),
		/**
		 * The catalog is asked to replace a catalog that does not exist, which amounts to a rename.
		 */
		REPLACE_ABSENT(false);

		/**
		 * Whether a catalog named `TARGET` exists before the relabel.
		 */
		private final boolean targetExists;

		/**
		 * Creates the constant.
		 *
		 * @param targetExists whether a catalog named `TARGET` exists before the relabel
		 */
		Relabel(boolean targetExists) {
			this.targetExists = targetExists;
		}

		/**
		 * Gives the catalog `SOURCE` the name `TARGET`.
		 *
		 * @param evita the engine
		 */
		void apply(@Nonnull Evita evita) {
			if (this == RENAME) {
				evita.renameCatalog(SOURCE, TARGET);
			} else {
				evita.replaceCatalog(SOURCE, TARGET);
			}
		}
	}

	/**
	 * Fills a warming-up catalog, relabels it, takes it live with a compaction of the catalog data file, and asserts
	 * the compacted file is the one a reload resolves - first on disk, then by restarting the engine.
	 *
	 * @param label               a label naming the test directories
	 * @param relabel             how the catalog takes its new name
	 * @param restartBeforeGoLive whether the engine restarts between the relabel and the go-live
	 */
	private void assertGoLiveSurvivesRestart(
		@Nonnull String label,
		@Nonnull Relabel relabel,
		boolean restartBeforeGoLive
	) {
		final TestPaths paths = createTestPaths(label);
		this.allocatedPaths.add(paths);
		final EvitaConfiguration configuration = configurationOf(paths);

		final Evita relabelling = startEngine(configuration);
		if (relabel.targetExists) {
			relabelling.defineCatalog(TARGET).updateViaNewSession(relabelling);
		}
		relabelling.defineCatalog(SOURCE).updateViaNewSession(relabelling);
		relabelling.updateCatalog(
			SOURCE,
			session -> {
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withAttribute(NAME, String.class, thatIs -> thatIs.filterable())
					.updateVia(session);
				for (int pk = 1; pk <= PRODUCT_COUNT; pk++) {
					session.createNewEntity(PRODUCT, pk).setAttribute(NAME, "product-" + pk).upsertVia(session);
				}
			}
		);
		relabel.apply(relabelling);

		final Evita goingLive;
		if (restartBeforeGoLive) {
			relabelling.close();
			this.evita = null;
			goingLive = startEngine(configuration);
		} else {
			goingLive = relabelling;
		}

		final String prefix = storagePrefix(paths);
		assertEquals(
			CatalogState.WARMING_UP, settledState(goingLive, TARGET),
			"Precondition: the relabelled catalog must still be warming up. " + describeDisk(paths)
		);
		assertEquals(
			SOURCE, prefix,
			"Precondition: the relabel must leave the files under the prefix of the source catalog, or the name and " +
				"the prefix agree and this test proves nothing. " + describeDisk(paths)
		);

		goingLive.updateCatalog(TARGET, EvitaSessionContract::goLiveAndClose);

		final List<CatalogBootstrap> records = publishedRecords(paths);
		final CatalogBootstrap goLiveRecord = records.getLast();
		final CatalogBootstrap previousRecord = records.get(records.size() - 2);
		assertEquals(
			1L, goLiveRecord.catalogVersion(),
			"Precondition: the go-live record must be the last one published. " + describeDisk(paths)
		);
		assertTrue(
			goLiveRecord.catalogFileIndex() > previousRecord.catalogFileIndex(),
			"Precondition: the go-live must have compacted the catalog data file, or this test proves nothing. " +
				"The record before it names catalog file index " + previousRecord.catalogFileIndex() + ". " +
				describeDisk(paths)
		);

		// captured before the close, so a failure cannot be blamed on anything the shutdown did to the folder
		final SortedSet<String> catalogDataFiles = catalogDataFiles(paths);
		final String expectedFile = CatalogPersistenceService.getCatalogDataStoreFileName(
			prefix, goLiveRecord.catalogFileIndex()
		);
		final String afterGoLive = describeDisk(paths);
		goingLive.close();
		this.evita = null;

		// a catalog that fails to load completes the engine's initialization exceptionally but leaves the engine
		// running, so the wait is one assertion and the state of the catalog another
		final Evita reopened = new Evita(configuration);
		this.evita = reopened;
		assertAll(
			() -> assertTrue(
				catalogDataFiles.contains(expectedFile),
				"The go-live record names catalog file index " + goLiveRecord.catalogFileIndex() + ", which a reload " +
					"resolves as `" + expectedFile + "` - that file must exist. " + afterGoLive
			),
			() -> assertEquals(
				List.of(),
				catalogDataFiles.stream().filter(it -> it.startsWith(TARGET + '_')).toList(),
				"No catalog data file may be named after the catalog rather than the storage prefix. " + afterGoLive
			),
			() -> assertDoesNotThrow(
				reopened::waitUntilFullyInitialized,
				"The engine must load every catalog after a restart. " + afterGoLive
			),
			() -> assertEquals(
				CatalogState.ALIVE, settledState(reopened, TARGET),
				"The catalog must load alive after a restart. " + afterGoLive
			),
			() -> assertEquals(
				expectedNames(), readNames(reopened),
				"The reloaded catalog must serve every product. " + afterGoLive
			)
		);
	}

	/**
	 * Starts an engine, waits until it has loaded every catalog and remembers it for the clean-up.
	 *
	 * @param configuration the configuration of the engine
	 * @return the running engine
	 */
	@Nonnull
	private Evita startEngine(@Nonnull EvitaConfiguration configuration) {
		final Evita theEvita = new Evita(configuration);
		this.evita = theEvita;
		theEvita.waitUntilFullyInitialized();
		return theEvita;
	}

	/**
	 * Waits until a catalog leaves every transitional state and returns the state it settled in.
	 *
	 * @param evita       the engine
	 * @param catalogName the catalog to watch
	 * @return the settled state, or `null` when the engine does not know the catalog
	 */
	@Nullable
	private static CatalogState settledState(@Nonnull Evita evita, @Nonnull String catalogName) {
		await()
			.atMost(30, TimeUnit.SECONDS)
			.pollInterval(50, TimeUnit.MILLISECONDS)
			.until(() -> evita.getCatalogState(catalogName).map(it -> !it.isTransitional()).orElse(true));
		return evita.getCatalogState(catalogName).orElse(null);
	}

	/**
	 * Returns the name of every product as the source catalog was filled with.
	 *
	 * @return product primary key mapped to its name
	 */
	@Nonnull
	private static Map<Integer, String> expectedNames() {
		final Map<Integer, String> names = new TreeMap<>();
		for (int pk = 1; pk <= PRODUCT_COUNT; pk++) {
			names.put(pk, "product-" + pk);
		}
		return names;
	}

	/**
	 * Reads the name of every product of the relabelled catalog.
	 *
	 * @param evita the engine
	 * @return product primary key mapped to its name
	 */
	@Nonnull
	private static Map<Integer, String> readNames(@Nonnull Evita evita) {
		return evita.queryCatalog(
			TARGET,
			session -> {
				final Map<Integer, String> names = new TreeMap<>();
				for (SealedEntity product : session.queryListOfSealedEntities(
					query(
						collection(PRODUCT),
						require(entityFetch(attributeContentAll()), page(1, PRODUCT_COUNT * 2))
					)
				)) {
					names.put(product.getPrimaryKeyOrThrowException(), product.getAttribute(NAME));
				}
				return names;
			}
		);
	}

	/**
	 * Describes the catalog folder: the last bootstrap record and the catalog data files present.
	 *
	 * @param paths the directories of the engine
	 * @return a one-line description for assertion messages
	 */
	@Nonnull
	private static String describeDisk(@Nonnull TestPaths paths) {
		final CatalogBootstrap last = publishedRecords(paths).getLast();
		return "Last bootstrap record: version " + last.catalogVersion() + ", catalog file index " +
			last.catalogFileIndex() + ". Storage prefix: `" + storagePrefix(paths) + "`. Catalog data files: " +
			catalogDataFiles(paths) + ".";
	}

	/**
	 * Reads every record of the bootstrap file of the catalog folder, oldest first - the last one is the record a
	 * reload follows.
	 *
	 * @param paths the directories of the engine
	 * @return the bootstrap records
	 */
	@Nonnull
	private static List<CatalogBootstrap> publishedRecords(@Nonnull TestPaths paths) {
		final StorageOptions storageOptions = configurationOf(paths).storage();
		try (
			final Stream<CatalogBootstrap> records = DefaultCatalogPersistenceService.getCatalogBootstrapRecordStream(
				storagePrefix(paths),
				catalogFolder(paths),
				// bootstrap records are never compressed
				new StorageSettings(
					StorageOptions.builder(storageOptions).compress(false).build(),
					TransactionOptions.builder().build()
				)
			)
		) {
			return records.toList();
		}
	}

	/**
	 * Returns the prefix the catalog's files are named with - the name of its bootstrap file without the suffix.
	 *
	 * @param paths the directories of the engine
	 * @return the storage prefix
	 */
	@Nonnull
	private static String storagePrefix(@Nonnull TestPaths paths) {
		try (final Stream<Path> files = Files.list(catalogFolder(paths))) {
			final String bootstrapFileName = files
				.map(it -> it.getFileName().toString())
				.filter(it -> it.endsWith(CatalogPersistenceService.BOOT_FILE_SUFFIX))
				.findFirst()
				.orElseThrow();
			return bootstrapFileName.substring(
				0, bootstrapFileName.length() - CatalogPersistenceService.BOOT_FILE_SUFFIX.length()
			);
		} catch (IOException ex) {
			throw new IllegalStateException("Cannot list the catalog directory!", ex);
		}
	}

	/**
	 * Lists the names of the catalog data files in the catalog folder.
	 *
	 * @param paths the directories of the engine
	 * @return the file names, sorted
	 */
	@Nonnull
	private static SortedSet<String> catalogDataFiles(@Nonnull TestPaths paths) {
		try (final Stream<Path> files = Files.list(catalogFolder(paths))) {
			final SortedSet<String> names = new TreeSet<>();
			files
				.map(it -> it.getFileName().toString())
				.filter(it -> it.endsWith(CatalogPersistenceService.CATALOG_FILE_SUFFIX))
				.forEach(names::add);
			return names;
		} catch (IOException ex) {
			throw new IllegalStateException("Cannot list the catalog directory!", ex);
		}
	}

	/**
	 * Returns the folder of the relabelled catalog. A relabel moves no folder, so it keeps the name it was allocated
	 * under - the name of the source catalog.
	 *
	 * @param paths the directories of the engine
	 * @return the catalog folder
	 */
	@Nonnull
	private static Path catalogFolder(@Nonnull TestPaths paths) {
		return EvitaTestSupport.catalogDirectory(paths.storage(), SOURCE);
	}

	/**
	 * Builds the configuration described on the class.
	 *
	 * @param paths the directories of the engine
	 * @return the configuration
	 */
	@Nonnull
	private static EvitaConfiguration configurationOf(@Nonnull TestPaths paths) {
		return EvitaConfiguration.builder()
			.server(
				ServerOptions.builder()
					.closeSessionsAfterSecondsOfInactivity(-1)
					.build()
			)
			.storage(
				StorageOptions.builder()
					.storageDirectory(paths.storage())
					.workDirectory(paths.work())
					.syncWrites(true)
					// the go-live hands the file it supersedes over for deletion rather than keeping it as history
					.timeTravelEnabled(false)
					// any waste at all makes a flush compact, immediately
					.minimalActiveRecordShare(1.0)
					.maxWasteActiveShare(1.1)
					.fileSizeCompactionThresholdBytes(1L)
					.minCompactionIntervalMilliseconds(0L)
					.build()
			)
			// each engine its own export folder - the default one is shared and locked by whichever engine runs first
			.export(
				FileSystemExportOptions.builder()
					.directory(paths.export())
					.build()
			)
			.transaction(
				TransactionOptions.builder()
					.transactionWorkDirectory(paths.work().resolve("tx"))
					.checkpointIntervalInMillis(0L)
					.build()
			)
			.build();
	}

}
