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
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.exception.TransactionTooBigException;
import io.evitadb.core.Evita;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Commits transactions that outgrow one of the configured limits: the memory reserved for transactions, which they
 * may exceed and spill to disk, and the size of a write-ahead log file, which they may not.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Transactions exceeding the configured limits")
@Tag(ENGINE)
@Tag(TRANSACTION)
@Tag(WAL)
class TransactionExceedingLimitsTest implements EvitaTestSupport {
	private static final String ATTRIBUTE_PAYLOAD = "payload";
	/**
	 * Size of a log file, and with it the largest transaction that can be committed.
	 */
	private static final long WAL_FILE_SIZE_BYTES = 1_048_576L;
	/**
	 * Memory a single transaction may use for either its log or its changes before it spills to disk.
	 */
	private static final int TRANSACTION_MEMORY_REGION_BYTES = 16_384;
	private static final int TRANSACTION_MEMORY_REGION_COUNT = 4;

	private TestPaths paths;

	/**
	 * Lists the files transactions keep in the work folder.
	 *
	 * @param workFolder the work folder of the engine
	 * @return the files in it, except for the lock the running engine holds
	 */
	@Nonnull
	private static List<Path> listTransactionFiles(@Nonnull Path workFolder) {
		try (final Stream<Path> files = Files.walk(workFolder)) {
			return files
				.filter(Files::isRegularFile)
				.filter(file -> !".lock".equals(file.getFileName().toString()))
				.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * Commits one transaction creating a single product and waits until it is visible.
	 *
	 * @param evita         the running engine
	 * @param primaryKey    the primary key of the product
	 * @param payloadLength the length of the attribute the product carries
	 */
	private static void commitProduct(@Nonnull Evita evita, int primaryKey, int payloadLength) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.upsertEntity(
					session.createNewEntity(Entities.PRODUCT, primaryKey)
						.setAttribute(ATTRIBUTE_PAYLOAD, "x".repeat(payloadLength))
				);
			},
			CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
		);
	}

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(TransactionExceedingLimitsTest.class.getSimpleName());
		Files.createDirectories(this.paths.storage());
		try (final Evita evita = startEvita()) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.defineEntitySchema(Entities.PRODUCT)
						.withoutGeneratedPrimaryKey()
						.withAttribute(ATTRIBUTE_PAYLOAD, String.class)
						.updateVia(session);
					session.goLiveAndClose();
				}
			);
		}
	}

	@AfterEach
	void tearDown() {
		cleanupTestPaths(this.paths);
	}

	@Test
	@DisplayName("should refuse a transaction larger than a log file and go on committing the others")
	void shouldRefuseTransactionLargerThanWalFileAndAcceptTheNextOne() {
		try (final Evita evita = startEvita()) {
			commitProduct(evita, 1, 10);
			final long versionBefore = evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion();

			assertThrows(
				TransactionTooBigException.class,
				() -> commitProduct(evita, 2, (int) WAL_FILE_SIZE_BYTES + 1)
			);
			assertEquals(
				versionBefore, evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion(),
				"The refused transaction must not move the catalog."
			);

			commitProduct(evita, 3, 10);
			assertEquals(
				versionBefore + 1, evita.getCatalogInstanceOrThrowException(TEST_CATALOG).getVersion(),
				"The next transaction must take the version the refused one did not use up - a gap in the log stops " +
					"the catalog from opening."
			);
		}

		try (final Evita evita = startEvita()) {
			assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					assertTrue(session.getEntity(Entities.PRODUCT, 1).isPresent());
					assertFalse(session.getEntity(Entities.PRODUCT, 2).isPresent());
					assertTrue(session.getEntity(Entities.PRODUCT, 3).isPresent());
				}
			);
		}
	}

	/**
	 * A transaction keeps its log and its changes in separate files once it outgrows its memory. Both have to go
	 * whichever way the transaction ends.
	 *
	 * @param rollback whether the transaction is rolled back instead of committed
	 */
	@ParameterizedTest(name = "rolled back: {0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("should leave no file in the work folder after a transaction that spilled to disk")
	void shouldLeaveNoWorkFilesWhenSpilledTransactionEnds(boolean rollback) {
		final int productCount = 10;
		try (final Evita evita = startEvita()) {
			final Executable transaction = () -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					for (int primaryKey = 1; primaryKey <= productCount; primaryKey++) {
						session.upsertEntity(
							session.createNewEntity(Entities.PRODUCT, primaryKey)
								.setAttribute(ATTRIBUTE_PAYLOAD, "x".repeat(TRANSACTION_MEMORY_REGION_BYTES / 2))
						);
					}
					assertFalse(
						listTransactionFiles(this.paths.work()).isEmpty(),
						"Precondition: the transaction must have outgrown its memory."
					);
					if (rollback) {
						session.setRollbackOnly();
					}
				},
				CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
			);
			if (rollback) {
				assertThrows(RollbackException.class, transaction);
			} else {
				assertDoesNotThrow(transaction);
			}

			assertEquals(
				List.of(), listTransactionFiles(this.paths.work()),
				"Files a finished transaction leaves behind pile up until the disk is full."
			);
			evita.queryCatalog(
				TEST_CATALOG,
				session -> {
					assertEquals(
						rollback ? 0 : productCount, session.getEntityCollectionSize(Entities.PRODUCT)
					);
				}
			);
		}
	}

	/**
	 * Starts an engine with narrow limits and waits until it has loaded what the storage holds.
	 *
	 * @return the running engine
	 */
	@Nonnull
	private Evita startEvita() {
		final Evita evita = new Evita(
			newTestEvitaConfigurationBuilder(this.paths)
				.transaction(
					TransactionOptions.builder()
						.transactionWorkDirectory(this.paths.work())
						.transactionMemoryBufferLimitSizeBytes(
							(long) TRANSACTION_MEMORY_REGION_BYTES * TRANSACTION_MEMORY_REGION_COUNT
						)
						.transactionMemoryRegionCount(TRANSACTION_MEMORY_REGION_COUNT)
						.walFileSizeBytes(WAL_FILE_SIZE_BYTES)
						.build()
				)
				.build()
		);
		evita.waitUntilFullyInitialized();
		return evita;
	}

}
