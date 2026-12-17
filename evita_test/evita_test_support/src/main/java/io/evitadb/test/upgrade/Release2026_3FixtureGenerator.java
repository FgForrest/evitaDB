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

package io.evitadb.test.upgrade;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.exception.GenericEvitaInternalError;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator.SUBSTRING_SEARCH;
import static io.evitadb.dataType.Scope.ARCHIVED;
import static io.evitadb.dataType.Scope.LIVE;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.WAL_FILE_SUFFIX;

/** Writes the released 2026.3 attribute schemas, indexes and a transaction that must be replayed on startup. */
public final class Release2026_3FixtureGenerator {

	/** Name of the catalog and its fixture directory. */
	public static final String CATALOG = "release2026Attrs";

	/** Entry point only. */
	private Release2026_3FixtureGenerator() {
	}

	/**
	 * Writes the fixture using the engine on this process's class path.
	 *
	 * @param args output directory for the fixtures and scratch directory for the released engines
	 */
	public static void main(@Nonnull String[] args) {
		try {
			if (args.length != 2) {
				throw new IllegalArgumentException("Expected <outputDirectory> <workDirectory>.");
			}
			writeFixture(Path.of(args[0]).resolve(CATALOG), Path.of(args[1]));
		} catch (IOException | RuntimeException e) {
			e.printStackTrace();
			System.exit(1);
		}
		System.out.println("FIXTURE WRITTEN " + CATALOG + " (2026.3.0 with a WAL tail)");
		System.exit(0);
	}

	/**
	 * Copies the checkpoint before committing the final transaction, then brings back only the released WAL.
	 * The fixture keeps the earlier bootstrap and indexes even if the released writer checkpoints its transaction.
	 *
	 * @param storage storage directory to publish as the fixture
	 * @param work scratch directory for the released engine runs and the WAL-writing copy
	 * @throws IOException when the checkpoint or WAL files cannot be copied
	 */
	private static void writeFixture(@Nonnull Path storage, @Nonnull Path work) throws IOException {
		try (Evita evita = ReleaseFixtureWriter.start(storage, work.resolve("checkpoint-work"))) {
			evita.defineCatalog(CATALOG);
			try (EvitaSessionContract session = evita.createReadWriteSession(CATALOG)) {
				writeCheckpoint(session);
				session.goLiveAndClose();
			}
		}

		final Path catalogPath;
		try (Stream<Path> files = Files.list(storage)) {
			final List<Path> directories = files.filter(Files::isDirectory).toList();
			if (directories.size() != 1) {
				throw new GenericEvitaInternalError("Expected one released catalog directory in " + storage + ".");
			}
			catalogPath = directories.getFirst();
		}

		final Path walStorage = work.resolve("wal-storage");
		try (Stream<Path> files = Files.walk(storage)) {
			for (final Path file : files.toList()) {
				final Path target = walStorage.resolve(storage.relativize(file));
				if (Files.isDirectory(file)) {
					Files.createDirectories(target);
				} else {
					Files.copy(file, target);
				}
			}
		}

		try (Evita evita = ReleaseFixtureWriter.start(walStorage, work.resolve("wal-work"))) {
			if (ReleaseFixtureWriter.awaitSettled(evita, CATALOG) != CatalogState.ALIVE) {
				throw new GenericEvitaInternalError("The released attribute checkpoint did not come alive.");
			}
			evita.updateCatalog(CATALOG, Release2026_3FixtureGenerator::writeWalTransaction);
		}

		final Path walCatalogPath = walStorage.resolve(storage.relativize(catalogPath));
		try (Stream<Path> files = Files.list(walCatalogPath)) {
			final List<Path> walFiles = files.filter(it -> it.getFileName().toString().endsWith(WAL_FILE_SUFFIX))
				.toList();
			if (walFiles.isEmpty()) {
				throw new GenericEvitaInternalError("The released engine wrote no catalog WAL.");
			}
			for (final Path walFile : walFiles) {
				Files.copy(walFile, catalogPath.resolve(walFile.getFileName()), StandardCopyOption.REPLACE_EXISTING);
			}
		}
	}

	/**
	 * Persists all three attribute schema layouts and populates live filter, sort and reference indexes.
	 *
	 * @param session warming-up session that will publish the released checkpoint
	 */
	private static void writeCheckpoint(@Nonnull EvitaSessionContract session) {
		session.getCatalogSchema().openForWrite()
			.withAttribute("itemCode", String.class, attr -> attr.unique().uniqueGlobally().sortable()
				.acceleratedFor(SUBSTRING_SEARCH).withDescription("Shared item code"))
			.updateVia(session);
		session.defineEntitySchema("item")
			.withLocale(Locale.ENGLISH)
			.withAttribute("title", String.class, attr -> attr.localized().filterableInScope(LIVE, ARCHIVED)
				.sortable().representative().withDefaultValue("Untitled").acceleratedFor(SUBSTRING_SEARCH))
			.withGlobalAttribute("itemCode")
			.withReferenceTo("warehouse", "warehouse", Cardinality.ZERO_OR_ONE,
				ref -> ref.indexedForFilteringAndPartitioning()
					.withAttribute("priority", Integer.class, attr -> attr.filterable().sortable().nullable()))
			.updateVia(session);
		session.createNewEntity("item", 1)
			.setAttribute("title", Locale.ENGLISH, "Amber lamp")
			.setAttribute("itemCode", "lamp-01")
			.setReference("warehouse", 10, ref -> ref.setAttribute("priority", 2))
			.upsertVia(session);
		session.createNewEntity("item", 2)
			.setAttribute("title", Locale.ENGLISH, "Bronze bowl")
			.setAttribute("itemCode", "bowl-02")
			.setReference("warehouse", 10, ref -> ref.setAttribute("priority", 1))
			.upsertVia(session);
	}

	/**
	 * Commits the two released create-attribute mutation shapes and data that depends on both.
	 *
	 * @param session live transaction session on the copy of the released checkpoint
	 */
	private static void writeWalTransaction(@Nonnull EvitaSessionContract session) {
		session.getCatalogSchema().openForWrite()
			.withAttribute("shipmentCode", String.class,
				attr -> attr.unique().uniqueGlobally().acceleratedFor(SUBSTRING_SEARCH))
			.updateVia(session);
		session.defineEntitySchema("shipment")
			.withAttribute("label", String.class, attr -> attr.filterable().sortable().acceleratedFor(SUBSTRING_SEARCH))
			.withGlobalAttribute("shipmentCode")
			.updateVia(session);
		session.createNewEntity("shipment", 3)
			.setAttribute("label", "Morning delivery")
			.setAttribute("shipmentCode", "parcel-03")
			.upsertVia(session);
	}
}
