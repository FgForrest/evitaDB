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

import com.carrotsearch.hppc.LongHashSet;
import com.carrotsearch.hppc.LongSet;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.store.catalog.DefaultCatalogPersistenceService;
import io.evitadb.test.Entities;

import javax.annotation.Nonnull;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Shares the product fixture and retention helpers used by write-ahead log tests.
 *
 * Removing a rotated log file is scheduled work: rotation only queues the removal, and the remover runs on the
 * scheduler at the earliest after a minimal scheduling gap, so nothing in the write path can be waited on to tell
 * that it happened. A test that needs the retention to have removed a file - to see what a reader positioned in it
 * is told - performs the removal on its own thread instead of polling the folder. The method doing that is
 * package-private on purpose, so tests in other packages reach it through here.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class WalRetentionTestSupport {
	static final String ATTRIBUTE_PAYLOAD = "payload";
	static final int PAYLOAD_LENGTH = 4_096;

	private WalRetentionTestSupport() {
	}

	/**
	 * Removes, on the calling thread, every queued log file whose versions have all been processed - what the
	 * scheduled remover would do on its next run.
	 *
	 * @param mutationLog the log to remove the files of
	 */
	public static void removeEligibleWalFiles(@Nonnull AbstractMutationLog<?> mutationLog) {
		mutationLog.removeWalFiles();
	}

	/**
	 * Publishes the product catalog's checkpoint and runs the WAL retention pass.
	 *
	 * @param evita the running engine holding the product catalog
	 */
	public static void removeProcessedWalFiles(@Nonnull Evita evita) {
		final CatalogPersistenceService<?, ?, ?> persistenceService =
			((Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG)).getPersistenceService();
		final DefaultCatalogPersistenceService persistence = (DefaultCatalogPersistenceService) persistenceService;
		persistence.checkpoint();
		removeEligibleWalFiles(persistence.getCatalogWal());
	}

	/**
	 * Defines the product catalog and takes it live so each product commit writes to the WAL.
	 *
	 * @param evita the initialized engine
	 */
	public static void defineProductCatalog(@Nonnull Evita evita) {
		evita.defineCatalog(TEST_CATALOG);
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withAttribute(ATTRIBUTE_PAYLOAD, String.class)
				.updateVia(session);
			session.goLiveAndClose();
		});
	}

	/**
	 * Writes one product with a payload in its own transaction.
	 *
	 * @param evita the running engine
	 * @param primaryKey the product key
	 * @param commitBehavior the stage to await
	 */
	public static void commitProduct(@Nonnull Evita evita, int primaryKey, @Nonnull CommitBehavior commitBehavior) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.upsertEntity(
					session.createNewEntity(Entities.PRODUCT, primaryKey)
						.setAttribute(ATTRIBUTE_PAYLOAD, "x".repeat(PAYLOAD_LENGTH))
				);
			},
			commitBehavior
		);
	}

	/**
	 * Looks up all versions in a block and deletes two WAL files on the first lookup.
	 *
	 * @param block the versions to include in the set
	 * @param firstFile the file the reader is already reading
	 * @param secondFile the successor that disappears along with it
	 * @return the set of requested versions
	 */
	@Nonnull
	static LongSet lookUpVersionsWhileRemovingFiles(
		@Nonnull MaterializedVersionBlock block, @Nonnull Path firstFile, @Nonnull Path secondFile
	) {
		final LongHashSet versions = new LongHashSet() {
			private boolean removed;

			@Override
			public boolean contains(long version) {
				if (!this.removed) {
					this.removed = true;
					assertDoesNotThrow(() -> {
						Files.delete(firstFile);
						Files.delete(secondFile);
					});
				}
				return super.contains(version);
			}
		};
		for (long version = block.startVersion(); version <= block.endVersion(); version++) {
			versions.add(version);
		}
		return versions;
	}

}
