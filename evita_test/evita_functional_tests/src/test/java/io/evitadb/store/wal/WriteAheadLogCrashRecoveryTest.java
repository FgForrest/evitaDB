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
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.core.Evita;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.spi.store.engine.EnginePersistenceService;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.wal.InterruptedCommitTestSupport.CutPoint;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getWalFileName;
import static io.evitadb.store.wal.WalRetentionTestSupport.PAYLOAD_LENGTH;
import static io.evitadb.store.wal.WalRetentionTestSupport.commitProduct;
import static io.evitadb.store.wal.WalRetentionTestSupport.defineProductCatalog;
import static io.evitadb.test.EvitaTestSupport.catalogDirectory;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Restarts an engine after interrupted WAL writes and checks which transactions can be recovered.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Engine restart after an interrupted append to the write-ahead log")
@Tag(ENGINE)
@Tag(WAL)
@Tag(TRANSACTION)
class WriteAheadLogCrashRecoveryTest implements EvitaTestSupport {
	private static final String BACKUP_FILE_NAME = "_damaged_wal.bck";
	/**
	 * Three product commits fit and the fourth one makes the log rotate.
	 */
	private static final long CATALOG_WAL_FILE_SIZE_BYTES = 4L * PAYLOAD_LENGTH;
	private static final int PRODUCTS_IN_FILE = 3;
	/**
	 * Size of a log file a handful of engine changes fills.
	 */
	private static final long ENGINE_WAL_FILE_SIZE_BYTES = 1_024L;

	private TestPaths paths;
	/**
	 * Storage of the engine that carries out the append the killed process did not finish.
	 */
	private TestPaths committedPaths;

	private static boolean hasProduct(@Nonnull Evita evita, int primaryKey) {
		return evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.getEntity(Entities.PRODUCT, primaryKey).isPresent();
			}
		);
	}

	/**
	 * Covers a torn record both at the start of the log and after an acknowledged transaction.
	 *
	 * @return the surviving byte count and whether a transaction precedes the torn one
	 */
	@Nonnull
	static Stream<Arguments> tornRecordPrefixes() {
		return IntStream.rangeClosed(0, 12).boxed()
			.flatMap(bytes -> Stream.of(Arguments.of(bytes, false), Arguments.of(bytes, true)));
	}

	/**
	 * Models a full-sized write whose tail contains zeros where the bytes did not reach disk.
	 *
	 * @param wal the copy ending before the torn transaction's checksum
	 * @param tailOffset position where the zeros start, or a negative offset from the full transaction's end
	 * @return the bytes written to the crashed WAL
	 */
	@Nonnull
	private static byte[] zeroWalTail(@Nonnull Path wal, int tailOffset) throws IOException {
		final byte[] written = Files.readAllBytes(wal);
		final byte[] damaged = Arrays.copyOf(written, written.length + AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
		Arrays.fill(damaged, tailOffset < 0 ? damaged.length + tailOffset : tailOffset, damaged.length, (byte) 0);
		Files.write(wal, damaged);
		return damaged;
	}

	@BeforeEach
	void setUp() throws IOException {
		this.paths = createTestPaths(WriteAheadLogCrashRecoveryTest.class.getSimpleName());
		this.committedPaths = createTestPaths(WriteAheadLogCrashRecoveryTest.class.getSimpleName() + "Committed");
		Files.createDirectories(this.paths.storage());
	}

	@AfterEach
	void tearDown() {
		cleanupTestPaths(this.paths);
		cleanupTestPaths(this.committedPaths);
	}

	/**
	 * Starts an engine over the passed folders and waits until it has loaded what they hold. An engine that reports
	 * a catalog it could not load is closed before the failure is passed on.
	 */
	@Nonnull
	private Evita startEvita(@Nonnull TestPaths testPaths, long walFileSizeBytes) {
		return startEvita(configuration(testPaths, walFileSizeBytes));
	}

	/**
	 * Starts and fully initializes an engine with the supplied settings.
	 *
	 * @param configuration the engine configuration
	 * @return the initialized engine
	 */
	@Nonnull
	private Evita startEvita(@Nonnull EvitaConfiguration configuration) {
		final Evita evita = new Evita(configuration);
		try {
			evita.waitUntilFullyInitialized();
		} catch (RuntimeException e) {
			evita.close();
			throw e;
		}
		return evita;
	}

	@Nonnull
	private EvitaConfiguration configuration(@Nonnull TestPaths testPaths, long walFileSizeBytes) {
		return newTestEvitaConfigurationBuilder(testPaths)
			.transaction(TransactionOptions.builder().walFileSizeBytes(walFileSizeBytes).build())
			.build();
	}

	/**
	 * Starts the engine with the selected checksum mode and uncompressed product records.
	 *
	 * @param testPaths the engine folders
	 * @param checksums whether checksums are enabled
	 * @return the initialized engine
	 */
	@Nonnull
	private Evita startEvita(@Nonnull TestPaths testPaths, boolean checksums) {
		final EvitaConfiguration defaults = configuration(testPaths, CATALOG_WAL_FILE_SIZE_BYTES);
		return startEvita(newTestEvitaConfigurationBuilder(testPaths)
			.storage(StorageOptions.builder(defaults.storage()).computeCRC32(checksums).compress(false).build())
			.transaction(defaults.transaction())
			.build());
	}

	@Nested
	@DisplayName("Log of a catalog")
	class CatalogLog {

		/**
		 * Retains coverage for zeroing the checksum and for a longer zeroed tail.
		 *
		 * @return the prefix cases and the two tails measured from the end of the transaction
		 */
		@Nonnull
		static Stream<Arguments> catalogTornRecords() {
			return Stream.concat(tornRecordPrefixes(), Stream.of(Arguments.of(-8, false), Arguments.of(-4096, false)));
		}

		@BeforeEach
		void createCatalog() {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				defineProductCatalog(evita);
			}
		}

		/**
		 * The catalog has no transaction yet, so the log holds nothing but the interrupted one.
		 */
		@ParameterizedTest(name = "log ends {0}")
		@EnumSource(CutPoint.class)
		@DisplayName("should open the catalog when the first commit after it went live was interrupted")
		void shouldOpenCatalogWhenFirstCommitAfterGoingLiveIsInterrupted(
			@Nonnull CutPoint cutPoint
		) throws IOException {
			interruptCommitOfProduct(100, cutPoint);

			assertCatalogIsUsable(0);
		}

		/**
		 * Models a transaction whose length reached the disk while some of its later bytes did not.
		 *
		 * @param survivingBytes bytes after the length prefix, or a negative offset from the end of the write
		 * @param acknowledged whether the log already contains an acknowledged transaction
		 */
		@ParameterizedTest(name = "byte offset {0}, acknowledged predecessor: {1}")
		@MethodSource("catalogTornRecords")
		@DisplayName("should back up and trim a transaction when its tail is zeroed")
		void shouldTrimTransactionWhenItsTailIsZeroed(int survivingBytes, boolean acknowledged) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			final Path folder = catalogDirectory(outer.paths.storage(), TEST_CATALOG);
			final Path wal = folder.resolve(getWalFileName(TEST_CATALOG, 0));
			if (acknowledged) {
				try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
					commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				}
			}
			final long transactionStart = acknowledged ? Files.size(wal) : AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
			interruptCommitOfProduct(100, CutPoint.BEFORE_CHECKSUM);
			final int tailOffset = survivingBytes < 0 ? survivingBytes :
				Math.toIntExact(transactionStart) + AbstractMutationLog.TRANSACTION_PREFIX_SIZE + survivingBytes;
			final byte[] damaged = zeroWalTail(wal, tailOffset);

			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertEquals(acknowledged, hasProduct(evita, 1));
				assertFalse(hasProduct(evita, 100));
				assertEquals(transactionStart, Files.size(wal));
				assertArrayEquals(damaged, Files.readAllBytes(folder.resolve(BACKUP_FILE_NAME)));
			}
		}

		/**
		 * The commit did not fit into the log file, so it rotated the log and is the first transaction in the new
		 * file.
		 */
		@ParameterizedTest(name = "log ends {0}")
		@EnumSource(CutPoint.class)
		@DisplayName("should open the catalog when the first commit after a rotation was interrupted")
		void shouldOpenCatalogWhenFirstCommitAfterRotationIsInterrupted(@Nonnull CutPoint cutPoint) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			commitProductsFillingFirstFile();
			interruptCommitOfProduct(100, cutPoint);
			assertTrue(
				Files.exists(
					catalogDirectory(outer.paths.storage(), TEST_CATALOG).resolve(getWalFileName(TEST_CATALOG, 1))
				),
				"Precondition: the interrupted commit rotated the log."
			);

			assertCatalogIsUsable(PRODUCTS_IN_FILE);
		}

		/**
		 * Restores only the finalized predecessor to model a crash before the successor could be created.
		 */
		@Test
		@DisplayName("should retain all commits when rotation stops after forcing the trailer")
		void shouldKeepCatalogCommitsWhenRotationStopsAfterTheTrailer() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			commitProductsFillingFirstFile();
			InterruptedCommitTestSupport.copyStorage(outer.paths.storage(), outer.committedPaths.storage());
			try (final Evita evita = startEvita(outer.committedPaths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				commitProduct(evita, 100, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			final Path committedFolder = catalogDirectory(outer.committedPaths.storage(), TEST_CATALOG);
			final Path crashedFolder = catalogDirectory(outer.paths.storage(), TEST_CATALOG);
			final String successorName = getWalFileName(TEST_CATALOG, 1);
			assertTrue(Files.exists(committedFolder.resolve(successorName)));
			assertFalse(Files.exists(crashedFolder.resolve(successorName)));
			final String predecessorName = getWalFileName(TEST_CATALOG, 0);
			final byte[] finalized = Files.readAllBytes(committedFolder.resolve(predecessorName));
			final Path predecessor = crashedFolder.resolve(predecessorName);
			final int trailerOffset = Math.toIntExact(Files.size(predecessor));
			assertEquals(trailerOffset + AbstractMutationLog.WAL_TAIL_LENGTH, finalized.length);
			Files.write(
				predecessor, Arrays.copyOfRange(finalized, trailerOffset, finalized.length),
				StandardOpenOption.APPEND, StandardOpenOption.SYNC
			);

			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				try (
					final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG);
					final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
						ChangeCatalogCaptureRequest.builder()
							.sinceVersion(2L).content(ChangeCaptureContent.HEADER).build()
					)
				) {
					assertEquals(List.of(2L, 3L, 4L), history.map(ChangeCatalogCapture::version).distinct().toList());
				}
				commitProduct(evita, 50, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertTrue(hasProduct(evita, 50));
			}
		}

		/**
		 * A commit acknowledged after startup needs to survive a second restart.
		 */
		@ParameterizedTest(name = "log ends {0}")
		@EnumSource(value = CutPoint.class, names = {"INSIDE_LENGTH", "BEHIND_LENGTH"})
		@DisplayName("should keep a commit acknowledged after the recovery")
		void shouldKeepAcknowledgedCommitWhenItFollowsRecovery(@Nonnull CutPoint cutPoint) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			commitProductsFillingFirstFile();
			interruptCommitOfProduct(100, cutPoint);

			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				commitProduct(evita, 50, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
			}

			final Evita restarted = assertDoesNotThrow(
				() -> startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES),
				"The commit was acknowledged as persisted, and the catalog does not open any more."
			);
			try (restarted) {
				assertTrue(hasProduct(restarted, 50), "The acknowledged commit is lost.");
			}
		}

		@Test
		@DisplayName("should keep the damaged log of a catalog next to the repaired one")
		void shouldKeepDamagedWalFileForInspectionWhenCatalogOpens() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			interruptCommitOfProduct(2, CutPoint.INSIDE_MUTATIONS);
			final Path crashedFolder = catalogDirectory(outer.paths.storage(), TEST_CATALOG);
			final byte[] damagedContent = Files.readAllBytes(crashedFolder.resolve(getWalFileName(TEST_CATALOG, 0)));

			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			}
			final Path backupFile = crashedFolder.resolve(BACKUP_FILE_NAME);
			assertTrue(
				Files.exists(backupFile),
				"The bytes the recovery cut off are documented to remain available for inspection in `" +
					BACKUP_FILE_NAME + "`."
			);
			assertArrayEquals(damagedContent, Files.readAllBytes(backupFile));

			interruptCommitOfProduct(3, CutPoint.BEHIND_LENGTH);
			final byte[] secondDamage = Files.readAllBytes(crashedFolder.resolve(getWalFileName(TEST_CATALOG, 0)));
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
			}
			assertArrayEquals(damagedContent, Files.readAllBytes(backupFile));
			assertArrayEquals(secondDamage, Files.readAllBytes(crashedFolder.resolve("_damaged_wal_1.bck")));
		}

		/**
		 * An inaccessible backup target must leave the WAL available for a later recovery attempt.
		 */
		@Test
		@DisplayName("should leave the WAL intact when its backup cannot be written")
		void shouldPreserveWalWhenBackupCannotBeWritten() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			interruptCommitOfProduct(2, CutPoint.INSIDE_MUTATIONS);
			final Path folder = catalogDirectory(outer.paths.storage(), TEST_CATALOG);
			final Path wal = folder.resolve(getWalFileName(TEST_CATALOG, 0));
			final byte[] damaged = Files.readAllBytes(wal);
			final Path temporary = Files.createDirectory(folder.resolve("_damaged_wal.tmp"));
			final Path entry = Files.createFile(temporary.resolve("entry"));

			final CompletionException failure = assertThrows(
				CompletionException.class, () -> startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES).close()
			);
			assertInstanceOf(UnexpectedIOException.class, failure.getCause());
			assertArrayEquals(damaged, Files.readAllBytes(wal));
			assertFalse(Files.exists(folder.resolve(BACKUP_FILE_NAME)));
			Files.delete(entry);
			Files.delete(temporary);
			Files.write(temporary, new byte[] {1});

			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertTrue(hasProduct(evita, 1));
				assertFalse(hasProduct(evita, 2));
			}
			assertArrayEquals(damaged, Files.readAllBytes(folder.resolve(BACKUP_FILE_NAME)));
			assertFalse(Files.exists(temporary));
		}

		/**
		 * Restarts the catalog and reads across an older WAL whose trailer was torn.
		 */
		@Test
		@DisplayName("should open and serve all committed history when an older WAL trailer was torn")
		void shouldReadAllCatalogHistoryWhenAnOlderWalTrailerWasTorn() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			commitProductsFillingFirstFile();
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				commitProduct(evita, 4, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			final Path folder = catalogDirectory(outer.paths.storage(), TEST_CATALOG);
			final Path file = folder.resolve(getWalFileName(TEST_CATALOG, 0));
			final byte[] original = Files.readAllBytes(file);
			try (final RandomAccessFile wal = new RandomAccessFile(file.toFile(), "rw")) {
				wal.setLength(wal.length() - AbstractMutationLog.WAL_TAIL_LENGTH + 1);
			}
			final byte[] damaged = Files.readAllBytes(file);
			try (
				final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES);
				final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG);
				final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
					ChangeCatalogCaptureRequest.builder().sinceVersion(2L).content(ChangeCaptureContent.HEADER).build()
				)
			) {
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				assertEquals(List.of(2L, 3L, 4L, 5L), history.map(ChangeCatalogCapture::version).distinct().toList());
			}
			assertArrayEquals(original, Files.readAllBytes(file));
			assertArrayEquals(damaged, Files.readAllBytes(folder.resolve(BACKUP_FILE_NAME)));
		}

		private void commitProductsFillingFirstFile() {
			try (
				final Evita evita = startEvita(WriteAheadLogCrashRecoveryTest.this.paths, CATALOG_WAL_FILE_SIZE_BYTES)
			) {
				for (int primaryKey = 1; primaryKey <= PRODUCTS_IN_FILE; primaryKey++) {
					commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				}
			}
		}

		private void interruptCommitOfProduct(int primaryKey, @Nonnull CutPoint cutPoint) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			InterruptedCommitTestSupport.copyStorage(outer.paths.storage(), outer.committedPaths.storage());
			try (final Evita evita = startEvita(outer.committedPaths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			InterruptedCommitTestSupport.interruptCommit(
				catalogDirectory(outer.committedPaths.storage(), TEST_CATALOG),
				catalogDirectory(outer.paths.storage(), TEST_CATALOG),
				cutPoint
			);
		}

		/**
		 * Verifies that the catalog opens with the products committed before the interruption, accepts a commit, and
		 * opens again with it.
		 *
		 * @param committedProducts number of products committed before, with primary keys from one
		 */
		private void assertCatalogIsUsable(int committedProducts) {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			final Evita recovered = assertDoesNotThrow(
				() -> startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES),
				"Nothing but an unacknowledged commit is missing, so the catalog must open."
			);
			try (recovered) {
				for (int primaryKey = 1; primaryKey <= committedProducts; primaryKey++) {
					assertTrue(hasProduct(recovered, primaryKey), "Product " + primaryKey + " is lost.");
				}
				commitProduct(recovered, 50, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			try (final Evita restarted = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertTrue(hasProduct(restarted, 50), "The commit after the recovery must survive a restart.");
			}
		}
	}

	/**
	 * Existing unchecked transactions must survive a restart that expects checksums.
	 */
	@Nested
	@DisplayName("Checksums enabled after writing")
	class ChecksumsEnabledAfterWriting {

		/**
		 * Exercises the catalog WAL with and without a checked prefix.
		 *
		 * @param checkedPrefix whether the first product commit carries a checksum
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("should retain catalog commits when checksums are enabled again")
		void shouldKeepCatalogCommitsWhenChecksumsAreEnabled(boolean checkedPrefix) throws IOException {
			final TestPaths storage = WriteAheadLogCrashRecoveryTest.this.paths;
			// Start with a checked engine WAL so this test isolates recovery of the catalog WAL.
			try (final Evita evita = startEvita(storage, true)) {
				defineProductCatalog(evita);
				if (checkedPrefix) {
					commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				}
			}
			try (final Evita evita = startEvita(storage, false)) {
				if (!checkedPrefix) {
					commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				}
				commitProduct(evita, 2, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			final Path folder = catalogDirectory(storage.storage(), TEST_CATALOG);
			final Path wal = folder.resolve(getWalFileName(TEST_CATALOG, 0));
			final byte[] before = Files.readAllBytes(wal);
			try (final Evita evita = startEvita(storage, true)) {
				assertTrue(hasProduct(evita, 1));
				assertTrue(hasProduct(evita, 2));
				assertArrayEquals(before, Files.readAllBytes(wal));
				assertTrue(Files.notExists(folder.resolve(BACKUP_FILE_NAME)));
				commitProduct(evita, 3, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				assertProductHistory(evita, 4L);
			}
			try (final Evita evita = startEvita(storage, true)) {
				assertTrue(hasProduct(evita, 1));
				assertTrue(hasProduct(evita, 2));
				assertTrue(hasProduct(evita, 3));
				assertProductHistory(evita, 4L);
			}
			assertTrue(Files.notExists(folder.resolve(BACKUP_FILE_NAME)));
		}

		/**
		 * Exercises the engine WAL with and without a checked prefix.
		 *
		 * @param checkedPrefix whether the first catalog definition carries a checksum
		 */
		@ParameterizedTest
		@ValueSource(booleans = {true, false})
		@DisplayName("should retain engine commits when checksums are enabled again")
		void shouldKeepEngineCommitsWhenChecksumsAreEnabled(boolean checkedPrefix) throws IOException {
			final TestPaths storage = WriteAheadLogCrashRecoveryTest.this.paths;
			try (final Evita evita = startEvita(storage, checkedPrefix)) {
				evita.defineCatalog(TEST_CATALOG);
			}
			try (final Evita evita = startEvita(storage, false)) {
				evita.defineCatalog("second");
			}
			final Path wal = storage.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final byte[] before = Files.readAllBytes(wal);
			try (final Evita evita = startEvita(storage, true)) {
				assertTrue(evita.getCatalogNames().containsAll(List.of(TEST_CATALOG, "second")));
				assertArrayEquals(before, Files.readAllBytes(wal));
				assertTrue(Files.notExists(storage.storage().resolve(BACKUP_FILE_NAME)));
				evita.defineCatalog("third");
			}
			try (final Evita evita = startEvita(storage, true)) {
				assertTrue(evita.getCatalogNames().containsAll(List.of(TEST_CATALOG, "second", "third")));
			}
			assertTrue(Files.notExists(storage.storage().resolve(BACKUP_FILE_NAME)));
		}

		/**
		 * Reads past an unchecked trailer into a successor that also contains a checked transaction.
		 */
		@Test
		@DisplayName("should keep an unchecked finalized WAL and read across it in both directions")
		void shouldKeepUncheckedTrailerWhenChecksumsAreEnabled() throws IOException {
			final TestPaths storage = WriteAheadLogCrashRecoveryTest.this.paths;
			try (final Evita evita = startEvita(storage, true)) {
				defineProductCatalog(evita);
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			try (final Evita evita = startEvita(storage, false)) {
				for (int primaryKey = 2; primaryKey <= 4; primaryKey++) {
					commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				}
			}
			final Path folder = catalogDirectory(storage.storage(), TEST_CATALOG);
			final Path finishedWal = folder.resolve(getWalFileName(TEST_CATALOG, 0));
			assertTrue(Files.exists(folder.resolve(getWalFileName(TEST_CATALOG, 1))));
			final byte[] before = Files.readAllBytes(finishedWal);
			try (final Evita evita = startEvita(storage, true)) {
				assertArrayEquals(before, Files.readAllBytes(finishedWal));
				assertTrue(Files.notExists(folder.resolve(BACKUP_FILE_NAME)));
				commitProduct(evita, 5, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			try (final Evita evita = startEvita(storage, true)) {
				assertProductHistory(evita, 6L);
			}
			assertArrayEquals(before, Files.readAllBytes(finishedWal));
			assertTrue(Files.notExists(folder.resolve(BACKUP_FILE_NAME)));
		}

		/**
		 * Preserves an unchecked commit when the append immediately after it is cut short.
		 */
		@Test
		@DisplayName("should trim a torn unchecked transaction after an intact unchecked transaction")
		void shouldTrimUncheckedTransactionWhenItsTailIsMissing() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			final TestPaths storage = outer.paths;
			try (final Evita evita = startEvita(storage, false)) {
				evita.defineCatalog(TEST_CATALOG);
			}
			final Path wal = storage.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final byte[] before = Files.readAllBytes(wal);
			InterruptedCommitTestSupport.copyStorage(storage.storage(), outer.committedPaths.storage());
			try (final Evita evita = startEvita(outer.committedPaths, false)) {
				evita.defineCatalog("interrupted");
			}
			InterruptedCommitTestSupport.interruptCommit(
				outer.committedPaths.storage(), storage.storage(), CutPoint.BEFORE_CHECKSUM
			);
			final byte[] damaged = Files.readAllBytes(wal);
			try (final Evita evita = startEvita(storage, true)) {
				assertTrue(evita.getCatalogNames().contains(TEST_CATALOG));
				assertFalse(evita.getCatalogNames().contains("interrupted"));
			}
			assertArrayEquals(damaged, Files.readAllBytes(storage.storage().resolve(BACKUP_FILE_NAME)));
			assertArrayEquals(before, Files.readAllBytes(wal));
		}

		/**
		 * Checks that an unchecked predecessor does not exempt a checked transaction from verification.
		 *
		 * @param zeroChecksum whether to zero the checksum instead of flipping a byte in the transaction
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should detect corruption in a checked engine transaction after an unchecked one")
		void shouldDetectDamageWhenCheckedCommitFollowsUncheckedCommit(boolean zeroChecksum) throws IOException {
			final TestPaths storage = WriteAheadLogCrashRecoveryTest.this.paths;
			try (final Evita evita = startEvita(storage, true)) {
				evita.defineCatalog(TEST_CATALOG);
			}
			try (final Evita evita = startEvita(storage, false)) {
				evita.defineCatalog("second");
			}
			final Path wal = storage.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final byte[] before = Files.readAllBytes(wal);
			try (final Evita evita = startEvita(storage, true)) {
				evita.defineCatalog("third");
			}
			try (final RandomAccessFile file = new RandomAccessFile(wal.toFile(), "rw")) {
				if (zeroChecksum) {
					file.seek(file.length() - AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
					file.writeLong(0L);
				} else {
					final long payload = file.length() - AbstractMutationLog.CUMULATIVE_CRC32_SIZE -
						ObservableOutput.TAIL_MANDATORY_SPACE - 1L;
					file.seek(payload);
					final int value = file.readUnsignedByte();
					file.seek(payload);
					file.writeByte(value ^ 1);
				}
			}
			final byte[] damaged = Files.readAllBytes(wal);
			final GenericEvitaInternalError failure = assertThrows(
				GenericEvitaInternalError.class, () -> startEvita(storage, true).close()
			);
			assertTrue(failure.getMessage().contains("Engine state / WAL version drift"));
			assertArrayEquals(damaged, Files.readAllBytes(storage.storage().resolve(BACKUP_FILE_NAME)));
			assertArrayEquals(before, Files.readAllBytes(wal));
		}

		/**
		 * Verifies all product transaction versions in the order each reader promises.
		 *
		 * @param evita the initialized engine
		 * @param lastVersion the last product transaction version
		 */
		private void assertProductHistory(@Nonnull Evita evita, long lastVersion) {
			try (
				final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG);
				final Stream<ChangeCatalogCapture> forward = session.getMutationsHistoryForward(
					ChangeCatalogCaptureRequest.builder()
						.content(ChangeCaptureContent.HEADER).sinceVersion(2L).build()
				);
				final Stream<ChangeCatalogCapture> reverse = session.getMutationsHistoryReversed(
					ChangeCatalogCaptureRequest.builder()
						.content(ChangeCaptureContent.HEADER).sinceVersion(lastVersion).build()
				)
			) {
				final List<Long> versions = LongStream.rangeClosed(2L, lastVersion).boxed().toList();
				assertEquals(versions, forward.map(ChangeCatalogCapture::version).distinct().toList());
				assertEquals(versions.reversed(), reverse.map(ChangeCatalogCapture::version).distinct().toList());
			}
		}
	}

	@Nested
	@DisplayName("Log of the engine")
	class EngineLog {

		/**
		 * Recovers a zeroed engine transaction while keeping the state published before the interrupted append.
		 *
		 * @param survivingBytes bytes after the transaction length prefix
		 * @param acknowledged whether the log already contains an acknowledged transaction
		 */
		@ParameterizedTest(name = "{0} surviving bytes, acknowledged predecessor: {1}")
		@MethodSource("io.evitadb.store.wal.WriteAheadLogCrashRecoveryTest#tornRecordPrefixes")
		@DisplayName("should start when an engine transaction has a zeroed tail")
		void shouldTrimEngineTransactionWhenItsTailIsZeroed(int survivingBytes, boolean acknowledged)
			throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				if (acknowledged) {
					evita.defineCatalog(TEST_CATALOG);
				}
			}
			final Path folder = outer.paths.storage();
			final Path wal = folder.resolve(EnginePersistenceService.getWalFileName(0));
			final long transactionStart = acknowledged ? Files.size(wal) : AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
			interruptEngineChange("interrupted", CutPoint.BEFORE_CHECKSUM);
			final byte[] damaged = zeroWalTail(
				wal, Math.toIntExact(transactionStart) + AbstractMutationLog.TRANSACTION_PREFIX_SIZE + survivingBytes
			);

			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				assertEquals(acknowledged, evita.getCatalogNames().contains(TEST_CATALOG));
				assertFalse(evita.getCatalogNames().contains("interrupted"));
				assertEquals(transactionStart, Files.size(wal));
				assertArrayEquals(damaged, Files.readAllBytes(folder.resolve(BACKUP_FILE_NAME)));
			}
		}

		/**
		 * The first change of the engine state creates the log, and nothing else is in it yet.
		 */
		@ParameterizedTest(name = "log ends {0}")
		@EnumSource(CutPoint.class)
		@DisplayName("should start when the very first change of the engine state was interrupted")
		void shouldStartWhenFirstEngineChangeIsInterrupted(@Nonnull CutPoint cutPoint) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			startEvita(outer.paths, ENGINE_WAL_FILE_SIZE_BYTES).close();
			interruptEngineChange("interrupted", cutPoint);

			assertEngineIsUsable();
		}

		/**
		 * The engine's published state refers to the previous file while the interrupted change is in its successor.
		 */
		@ParameterizedTest(name = "log ends {0}")
		@EnumSource(CutPoint.class)
		@DisplayName("should start again after a change that follows an interrupted one in a new log file")
		void shouldStartAfterChangeFollowingInterruptedOneInNewWalFile(@Nonnull CutPoint cutPoint) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			startEvita(outer.paths, ENGINE_WAL_FILE_SIZE_BYTES).close();
			final Path secondFileOfCopy = outer.committedPaths.storage()
				.resolve(EnginePersistenceService.getWalFileName(1));
			// carry out the changes on a copy first: the one that rotates the log is the one to interrupt
			for (int i = 1; i < 100; i++) {
				InterruptedCommitTestSupport.copyStorage(outer.paths.storage(), outer.committedPaths.storage());
				try (final Evita evita = startEvita(outer.committedPaths, ENGINE_WAL_FILE_SIZE_BYTES)) {
					evita.defineCatalog("catalog" + i);
				}
				if (Files.exists(secondFileOfCopy)) {
					break;
				}
				try (final Evita evita = startEvita(outer.paths, ENGINE_WAL_FILE_SIZE_BYTES)) {
					evita.defineCatalog("catalog" + i);
				}
			}
			assertTrue(Files.exists(secondFileOfCopy), "Precondition: the interrupted change rotated the log.");
			InterruptedCommitTestSupport.interruptCommit(
				outer.committedPaths.storage(), outer.paths.storage(), cutPoint
			);

			assertEngineIsUsable();
		}

		/**
		 * Each different interrupted change has its own backup, including the third interruption.
		 */
		@Test
		@DisplayName("should retain the original bytes of three different interrupted changes")
		void shouldKeepDistinctBackupsWhenThreeEngineChangesAreInterrupted() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				evita.defineCatalog(TEST_CATALOG);
			}
			final Path wal = outer.paths.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final CutPoint[] cuts = {CutPoint.INSIDE_MUTATIONS, CutPoint.INSIDE_LENGTH, CutPoint.BEHIND_LENGTH};
			final List<byte[]> damaged = new ArrayList<>(cuts.length);
			for (int i = 0; i < cuts.length; i++) {
				interruptEngineChange("interrupted" + i, cuts[i]);
				damaged.add(Files.readAllBytes(wal));
				startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES).close();
			}
			for (int i = 0; i < cuts.length; i++) {
				final String name = i == 0 ? BACKUP_FILE_NAME : "_damaged_wal_" + i + ".bck";
				assertArrayEquals(damaged.get(i), Files.readAllBytes(outer.paths.storage().resolve(name)));
			}
		}

		/**
		 * Repeating recovery of the same file reuses its backup.
		 */
		@Test
		@DisplayName("should reuse the backup when the same damaged WAL is recovered twice")
		void shouldReuseBackupWhenTheSameWalIsRecoveredTwice() throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			try (final Evita evita = startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				evita.defineCatalog(TEST_CATALOG);
			}
			interruptEngineChange("interrupted", CutPoint.INSIDE_MUTATIONS);
			final Path wal = outer.paths.storage().resolve(EnginePersistenceService.getWalFileName(0));
			final byte[] damaged = Files.readAllBytes(wal);
			startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES).close();
			Files.write(wal, damaged);
			startEvita(outer.paths, CATALOG_WAL_FILE_SIZE_BYTES).close();
			assertArrayEquals(damaged, Files.readAllBytes(outer.paths.storage().resolve(BACKUP_FILE_NAME)));
			assertFalse(Files.exists(outer.paths.storage().resolve("_damaged_wal_1.bck")));
		}

		/**
		 * Repairs the WAL after a failed start and reopens the same storage in this JVM.
		 */
		@Test
		@DisplayName("should reopen storage after repairing the WAL that prevented startup")
		void shouldReopenStorageWhenWalThatPreventedStartupWasRepaired() throws IOException {
			final TestPaths storage = WriteAheadLogCrashRecoveryTest.this.paths;
			final Path wal = storage.storage().resolve(EnginePersistenceService.getWalFileName(0));
			try (final Evita evita = startEvita(storage, true)) {
				defineProductCatalog(evita);
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
			}
			final long firstCommitLength = Files.size(wal);
			try (final Evita evita = startEvita(storage, true)) {
				evita.defineCatalog("second");
			}
			final byte[] complete = Files.readAllBytes(wal);
			try (final RandomAccessFile file = new RandomAccessFile(wal.toFile(), "rw")) {
				file.setLength(firstCommitLength);
			}
			final GenericEvitaInternalError failure = assertThrows(
				GenericEvitaInternalError.class, () -> startEvita(storage, true).close()
			);
			assertTrue(failure.getMessage().contains("Engine state / WAL version drift"));
			Files.write(wal, complete);
			try (final Evita evita = startEvita(storage, true)) {
				assertTrue(evita.getCatalogNames().contains("second"));
				assertTrue(hasProduct(evita, 1));
			}
		}

		private void interruptEngineChange(@Nonnull String catalogName, @Nonnull CutPoint cutPoint) throws IOException {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			InterruptedCommitTestSupport.copyStorage(outer.paths.storage(), outer.committedPaths.storage());
			try (final Evita evita = startEvita(outer.committedPaths, CATALOG_WAL_FILE_SIZE_BYTES)) {
				evita.defineCatalog(catalogName);
			}
			InterruptedCommitTestSupport.interruptCommit(
				outer.committedPaths.storage(), outer.paths.storage(), cutPoint
			);
		}

		/**
		 * Verifies that the engine starts, accepts a change, and starts again with it.
		 */
		private void assertEngineIsUsable() {
			final WriteAheadLogCrashRecoveryTest outer = WriteAheadLogCrashRecoveryTest.this;
			final Evita recovered = assertDoesNotThrow(
				() -> startEvita(outer.paths, ENGINE_WAL_FILE_SIZE_BYTES),
				"Nothing but an unacknowledged change is missing, so the engine must start."
			);
			try (recovered) {
				recovered.defineCatalog(TEST_CATALOG);
			}
			final Evita restarted = assertDoesNotThrow(
				() -> startEvita(outer.paths, ENGINE_WAL_FILE_SIZE_BYTES),
				"The engine must start again after it accepted a change."
			);
			try (restarted) {
				assertTrue(restarted.getCatalogNames().contains(TEST_CATALOG), "The accepted change is lost.");
			}
		}
	}
}
