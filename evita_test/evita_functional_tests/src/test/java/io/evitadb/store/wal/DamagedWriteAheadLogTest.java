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

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.util.Pool;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.requestResponse.cdc.ChangeCaptureContent;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException.WalKind;
import io.evitadb.store.catalog.DefaultCatalogPersistenceService;
import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.kryo.ObservableInput;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.wal.AbstractMutationLog.FirstAndLastVersionsInWalFile;
import io.evitadb.store.wal.supplier.TransactionMutationWithLocation;
import io.evitadb.stream.RandomAccessFileInputStream;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getWalFileName;
import static io.evitadb.store.wal.WalRetentionTestSupport.commitProduct;
import static io.evitadb.store.wal.WalRetentionTestSupport.defineProductCatalog;
import static io.evitadb.store.wal.WalRetentionTestSupport.removeProcessedWalFiles;
import static io.evitadb.test.EvitaTestSupport.catalogDirectory;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reads a write-ahead log whose files are damaged or disappear, in the situations where the log gives a wrong answer
 * or refuses to open.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Write-ahead log with damaged or disappearing files")
@Tag(STORAGE)
@Tag(WAL)
class DamagedWriteAheadLogTest implements EvitaTestSupport {
	/**
	 * Size that spreads {@link #TRANSACTION_SIZES} across three WAL files. Versions 1 to 5 are in the first file,
	 * version 6 is in the second, and versions 7 and 8 are in the third.
	 */
	private static final long ROTATING_WAL_FILE_SIZE_BYTES = 16_384L;

	private static final int[] TRANSACTION_SIZES = {2, 2, 2, 10, 15, 20, 15, 10};

	private static final long LAST_VERSION = TRANSACTION_SIZES.length;

	private final Path walDirectory = getTestDirectory().resolve(getClass().getSimpleName());

	private final Pool<Kryo> kryoPool = new Pool<>(true, false, 16) {
		@Override
		protected Kryo create() {
			return KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		}
	};

	private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);

	private final Scheduler scheduler = new Scheduler(this.executor);

	private final ObservableOutputKeeper observableOutputKeeper = ObservableOutputKeeper._internalBuild(this.scheduler);

	private final CatalogOffHeapMemoryManager offHeapMemoryManager = new CatalogOffHeapMemoryManager(
		TEST_CATALOG, 10_000_000, 4, Crc32CChecksumFactory.INSTANCE
	);

	private static void flipBit(@Nonnull Path file, long position) throws IOException {
		try (final RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
			raf.seek(position);
			final int originalByte = raf.read();
			raf.seek(position);
			raf.write(originalByte ^ 0x10);
		}
	}

	private static void cut(@Nonnull Path file, long byteCount) throws IOException {
		try (final RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
			raf.setLength(raf.length() - byteCount);
		}
	}

	/**
	 * Reads the stream to its end and records the version of every transaction all mutations of which were read.
	 */
	private static void collectVersions(
		@Nonnull Stream<CatalogBoundMutation> stream, @Nonnull List<Long> versions
	) {
		try (stream) {
			final Iterator<CatalogBoundMutation> iterator = stream.iterator();
			while (iterator.hasNext()) {
				final TransactionMutation transaction = (TransactionMutation) iterator.next();
				for (int i = 0; i < transaction.getMutationCount(); i++) {
					iterator.next();
				}
				versions.add(transaction.getVersion());
			}
		}
	}

	@BeforeEach
	void setUp() throws IOException {
		cleanTestSubDirectory(getClass().getSimpleName());
		assertTrue(this.walDirectory.toFile().mkdirs());
	}

	@AfterEach
	void tearDown() throws IOException {
		this.observableOutputKeeper.close();
		this.executor.shutdownNow();
		this.offHeapMemoryManager.close();
		cleanTestSubDirectory(getClass().getSimpleName());
	}

	@Nonnull
	private CatalogWriteAheadLog openLog(long walFileSizeBytes) {
		return openLog(walFileSizeBytes, true, this.walDirectory);
	}

	/**
	 * Opens a WAL with the specified checksum setting.
	 *
	 * @param walFileSizeBytes the rotation threshold
	 * @param checksums whether checksums are enabled
	 * @param folder the WAL directory
	 * @return the open WAL
	 */
	@Nonnull
	private CatalogWriteAheadLog openLog(long walFileSizeBytes, boolean checksums, @Nonnull Path folder) {
		return new CatalogWriteAheadLog(
			0L, TEST_CATALOG,
			new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
			folder, this.kryoPool,
			new StorageSettings(
				StorageOptions.builder().compress(false).computeCRC32(checksums).build(),
				TransactionOptions.builder().walFileCountKept(10).walFileSizeBytes(walFileSizeBytes).build()
			),
			this.scheduler,
			version -> {
			}
		);
	}

	@Nonnull
	private Map<Long, List<Mutation>> writeTransactions(@Nonnull CatalogWriteAheadLog log, int... transactionSizes) {
		return CatalogWriteAheadLogIntegrationTest.writeWal(
			this.offHeapMemoryManager, transactionSizes, null, this.walDirectory.resolve("isolatedWal.tmp"),
			this.observableOutputKeeper, log
		);
	}

	@Nonnull
	private Path walFile(int index) {
		return this.walDirectory.resolve(getWalFileName(TEST_CATALOG, index));
	}

	@Nested
	@DisplayName("Reading")
	class Reading {

		/**
		 * A broken length in a finalized file cannot turn the next file into a reverse read's starting point.
		 *
		 * @param startVersion the transaction the reader requests
		 */
		@ParameterizedTest
		@ValueSource(longs = {2L, 3L})
		@DisplayName("should refuse a reverse read before delivering a newer version")
		void shouldRefuseReverseReadWhenInitialScanSkipsRequestedVersion(long startVersion) throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				final Map<Long, List<Mutation>> transactions = writeTransactions(log, TRANSACTION_SIZES);
				final TransactionMutationWithLocation second =
					(TransactionMutationWithLocation) transactions.get(2L).getFirst();
				try (final RandomAccessFile file = new RandomAccessFile(walFile(0).toFile(), "rw")) {
					file.seek(second.getTransactionSpan().startingPosition());
					file.writeInt(Integer.reverseBytes(Math.toIntExact(file.length())));
				}
			}
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				try (final Stream<CatalogBoundMutation> future = log.getCommittedReversedMutationStream(
					LAST_VERSION + 1
				)) {
					assertTrue(future.findFirst().isEmpty());
				}
				final int pooledKryos = DamagedWriteAheadLogTest.this.kryoPool.getFree();
				assertThrows(
					WriteAheadLogCorruptedException.class,
					() -> log.getCommittedReversedMutationStream(startVersion).close()
				);
				assertEquals(pooledKryos, DamagedWriteAheadLogTest.this.kryoPool.getFree());
			}
		}

		/**
		 * Reverse reads below the first retained transaction have no history to return.
		 *
		 * @param versionsBeforeFirst how far before the first retained transaction the read starts
		 * @param removeOldestFile whether retention removes the first of three files
		 * @throws IOException if the storage directory cannot be created
		 */
		@ParameterizedTest
		@CsvSource({"1, false", "2, false", "1, true", "2, true"})
		@DisplayName("should return empty reverse history before the first retained transaction")
		void shouldReturnEmptyReverseHistoryBeforeFirstRetainedTransaction(
			int versionsBeforeFirst, boolean removeOldestFile
		) throws IOException {
			final TestPaths paths = createTestPaths(DamagedWriteAheadLogTest.class.getSimpleName());
			Files.createDirectories(paths.storage());
			try (final Evita evita = new Evita(
				newTestEvitaConfigurationBuilder(paths)
					.transaction(
						TransactionOptions.builder().walFileSizeBytes(ROTATING_WAL_FILE_SIZE_BYTES)
							.walFileCountKept(2).build()
					)
					.build()
			)) {
				evita.waitUntilFullyInitialized();
				defineProductCatalog(evita);
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				final CatalogPersistenceService<?, ?, ?> persistenceService =
					((Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG)).getPersistenceService();
				final CatalogWriteAheadLog log =
					((DefaultCatalogPersistenceService) persistenceService).getCatalogWal();
				final int firstRetainedFile = removeOldestFile ? 1 : 0;
				if (removeOldestFile) {
					for (int primaryKey = 2; log.getWalFileIndex() < 2 && primaryKey <= 10; primaryKey++) {
						commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
					}
					assertEquals(2, log.getWalFileIndex());
					removeProcessedWalFiles(evita);
					final Path folder = catalogDirectory(paths.storage(), TEST_CATALOG);
					assertTrue(Files.notExists(folder.resolve(getWalFileName(TEST_CATALOG, 0))));
				} else {
					assertEquals(0, log.getWalFileIndex());
				}
				final long firstRetainedVersion = log.getFirstVersionOf(firstRetainedFile);
				assertTrue(firstRetainedVersion > 1L);
				try (final Stream<CatalogBoundMutation> history =
					     log.getCommittedReversedMutationStream(firstRetainedVersion - versionsBeforeFirst)) {
					assertTrue(history.findFirst().isEmpty());
				}
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * The retention deletes a log file as soon as its transactions are processed, no matter who reads it.
		 */
		@Test
		@DisplayName("should not skip transactions in the history when the retention deletes the file being read")
		void shouldNotSkipTransactionsWhenRetentionDeletesFileBeingRead() throws IOException {
			final TestPaths paths = createTestPaths(DamagedWriteAheadLogTest.class.getSimpleName());
			Files.createDirectories(paths.storage());
			try (
				final Evita evita = new Evita(
					newTestEvitaConfigurationBuilder(paths)
						.transaction(
							TransactionOptions.builder()
								.walFileSizeBytes(ROTATING_WAL_FILE_SIZE_BYTES)
								.walFileCountKept(2)
								.build()
						)
						.build()
				)
			) {
				evita.waitUntilFullyInitialized();
				defineProductCatalog(evita);
				// three transactions fill a file, so the fourth one sits in the second file
				for (int primaryKey = 1; primaryKey <= 4; primaryKey++) {
					commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				}
				final Path folder = catalogDirectory(paths.storage(), TEST_CATALOG);
				final Path firstFile = folder.resolve(getWalFileName(TEST_CATALOG, 0));
				final Path nextFile = folder.resolve(getWalFileName(TEST_CATALOG, 1));

				final List<Long> deliveredVersions = new ArrayList<>();
				try (
					final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG);
					final Stream<ChangeCatalogCapture> history = session.getMutationsHistoryForward(
						ChangeCatalogCaptureRequest.builder()
							.sinceVersion(2L).content(ChangeCaptureContent.HEADER).build()
					)
				) {
					final long sessionVersion = session.getCatalogVersion();
					final Iterator<ChangeCatalogCapture> iterator = history.iterator();
					deliveredVersions.add(iterator.next().version());

					for (int primaryKey = 5; Files.exists(firstFile) && primaryKey < 50; primaryKey++) {
						commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
						removeProcessedWalFiles(evita);
					}
					assertTrue(Files.notExists(firstFile), "Precondition: the retention must delete the first file.");
					assertTrue(Files.exists(nextFile), "Precondition: the next file must still be readable.");

					while (iterator.hasNext()) {
						final long version = iterator.next().version();
						if (version != deliveredVersions.getLast()) {
							deliveredVersions.add(version);
						}
					}
					assertEquals(
						LongStream.rangeClosed(2L, sessionVersion).boxed().toList(),
						deliveredVersions
					);
				}
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Exercises the file boundary after retention has removed both the current file and its successor.
		 */
		@Test
		@DisplayName("should report a gap when the adjacent WAL file is gone and later history exists")
		void shouldReportMissingAdjacentFile() throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
				assertTrue(Files.exists(walFile(2)));
				assertMissingAdjacentFile(log.getCommittedMutationStream(1L), WriteAheadLogCorruptedException.class);
			}
		}

		/**
		 * Checks the exception for a caller-supplied bound when the requested range runs into a gap.
		 */
		@Test
		@DisplayName("should report a client error when the requested version is beyond a WAL gap")
		void shouldReportClientErrorWhenRequestedVersionWasRemoved() throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
				assertMissingAdjacentFile(
					log.getCommittedLiveMutationStream(1L, LAST_VERSION, VersionSource.CLIENT),
					EvitaInvalidUsageException.class
				);
			}
		}

		/**
		 * Removes the first two files during a read and verifies the reader reports the gap after the open file.
		 *
		 * @param history the stream starting in the first WAL file
		 * @param expectedException the exception expected at the file boundary
		 * @throws IOException if a WAL file cannot be deleted
		 */
		private void assertMissingAdjacentFile(
			@Nonnull Stream<CatalogBoundMutation> history, @Nonnull Class<? extends RuntimeException> expectedException
		) throws IOException {
			try (history) {
				final Iterator<CatalogBoundMutation> iterator = history.iterator();
				assertEquals(1L, ((TransactionMutation) iterator.next()).getVersion());
				Files.delete(walFile(0));
				Files.delete(walFile(1));
				final List<Long> versions = new ArrayList<>();
				assertThrows(expectedException, () -> iterator.forEachRemaining(mutation -> {
					if (mutation instanceof TransactionMutation transaction) {
						versions.add(transaction.getVersion());
					}
				}));
				assertEquals(List.of(2L, 3L, 4L, 5L), versions);
			}
		}
	}

	@Nested
	@DisplayName("Opening")
	class Opening {

		/**
		 * Verifying an intact WAL must propagate a failed read without returning a truncation boundary.
		 *
		 * @param failedVersion the transaction whose payload encounters the read failure
		 * @throws IOException if the WAL fixture cannot be prepared or read
		 */
		@ParameterizedTest
		@ValueSource(longs = {1L, 2L})
		@DisplayName("should propagate an I/O failure while scanning an intact WAL")
		void shouldPropagateIoFailureWhenScanningIntactWal(long failedVersion) throws IOException {
			final Map<Long, List<Mutation>> transactions;
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				transactions = writeTransactions(log, 2, 2, 2);
			}
			final Path file = walFile(0);
			final byte[] original = Files.readAllBytes(file);
			final TransactionMutationWithLocation transaction =
				(TransactionMutationWithLocation) transactions.get(failedVersion).getFirst();
			final long failurePosition =
				transaction.getTransactionSpan().startingPosition() + AbstractMutationLog.TRANSACTION_PREFIX_SIZE;
			final IOException failure = new IOException("Simulated transient WAL read failure");
			final Crc32CChecksumFactory checksums = Crc32CChecksumFactory.INSTANCE;

			// Limit prefetch so the scanner can verify every transaction before the failure position.
			try (
				final RandomAccessFile wal = new RandomAccessFile(file.toFile(), "r") {
					@Override
					public int read(@Nonnull byte[] bytes, int offset, int length) throws IOException {
						final long available = failurePosition - getFilePointer();
						if (available <= 0) {
							throw failure;
						}
						return super.read(bytes, offset, (int) Math.min(length, available));
					}
				};
				final ObservableInput<RandomAccessFileInputStream> input = new ObservableInput<>(
					new RandomAccessFileInputStream(wal), checksums.createChecksum(), null
				)
			) {
				final UnexpectedIOException propagated = assertThrows(
					UnexpectedIOException.class,
					() -> AbstractMutationLog.scanWalFileForLastCompleteTransaction(
						input, checksums, original.length, file, WalKind.CATALOG
					)
				);
				assertSame(failure, propagated.getCause());
			}
			try (final CatalogWriteAheadLog reopened = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				assertEquals(3L, reopened.getLastWrittenVersion());
			}
			assertArrayEquals(original, Files.readAllBytes(file));
		}

		/**
		 * The statistics hook skips a header-only WAL and reports the first transaction after appends.
		 */
		@Test
		@DisplayName("should report WAL statistics once the log holds a transaction")
		void shouldReportFirstTransactionInWalStatistics() throws IOException {
			final DamagedWriteAheadLogTest outer = DamagedWriteAheadLogTest.this;
			final List<Long> reportedTimestamps = new ArrayList<>();
			try (final CatalogWriteAheadLog log = new CatalogWriteAheadLog(
				0L, TEST_CATALOG, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				outer.walDirectory, outer.kryoPool,
				new StorageSettings(StorageOptions.builder().build(), TransactionOptions.builder().build()),
				outer.scheduler, version -> {
				}
			) {
				/**
				 * Records the timestamp sent to observability.
				 *
				 * @param commitTimestamp timestamp of the transaction reported by the hook
				 */
				@Override
				protected void emitWalStatisticsEvent(@Nonnull OffsetDateTime commitTimestamp) {
					reportedTimestamps.add(commitTimestamp.toEpochSecond());
				}
			}) {
				assertEquals(AbstractMutationLog.CUMULATIVE_CRC32_SIZE, Files.size(walFile(0)));
				assertDoesNotThrow(log::emitObservabilityEvents);
				assertTrue(reportedTimestamps.isEmpty());
				final Map<Long, List<Mutation>> transactions = writeTransactions(log, 1, 1);
				final long expectedTimestamp = ((TransactionMutation) transactions.get(1L).getFirst())
					.getCommitTimestamp().toEpochSecond();
				reportedTimestamps.clear();
				log.emitObservabilityEvents();
				assertEquals(List.of(expectedTimestamp), reportedTimestamps);
			}
		}

		/**
		 * Every transaction in the finished file is intact.
		 *
		 * @param remainingTrailerBytes how many bytes of the trailer remain
		 */
		@ParameterizedTest
		@ValueSource(ints = {0, 1, 23})
		@DisplayName("should rebuild a missing or torn trailer on a finished file")
		void shouldRebuildTrailerWhenFinishedFileLacksIt(int remainingTrailerBytes) throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
			}
			final byte[] originalContent = Files.readAllBytes(walFile(0));
			cut(walFile(0), AbstractMutationLog.WAL_TAIL_LENGTH - remainingTrailerBytes);
			final byte[] damaged = Files.readAllBytes(walFile(0));

			try (
				final CatalogWriteAheadLog log = assertDoesNotThrow(
					() -> openLog(ROTATING_WAL_FILE_SIZE_BYTES),
					"Every transaction of the file is there, only the trailer describing them is not."
				)
			) {
				final List<Long> versions = new ArrayList<>();
				collectVersions(
					log.getCommittedLiveMutationStream(1L, LAST_VERSION, VersionSource.INTERNAL), versions
				);
				assertEquals(LongStream.rangeClosed(1L, LAST_VERSION).boxed().toList(), versions);
			}
			assertArrayEquals(
				originalContent, Files.readAllBytes(walFile(0)),
				"The rebuilt trailer must be the one the rotation wrote."
			);
			assertArrayEquals(damaged, Files.readAllBytes(walFile(0).resolveSibling("_damaged_wal.bck")));
		}

		/**
		 * A trailer whose first version is damaged passes the check that files follow one another, and the log then
		 * does not find the versions the file holds.
		 */
		@Test
		@DisplayName("should find the transactions of a finished file whose trailer is damaged")
		void shouldFindTransactionsWhenFirstVersionInTrailerIsDamaged() throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
			}
			final byte[] original = Files.readAllBytes(walFile(0));
			flipBit(walFile(0), original.length - AbstractMutationLog.WAL_TAIL_LENGTH + 2L);

			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				final List<Long> versions = new ArrayList<>();
				collectVersions(log.getCommittedReversedMutationStream(4L), versions);
				assertEquals(
					List.of(4L, 3L, 2L, 1L), versions,
					"The transactions are intact, yet the log claims to hold none of them."
				);
			}
		}

		/**
		 * Exercises the other two values in the trailer independently.
		 *
		 * @param trailerOffset the offset of the damaged value within the trailer
		 * @param expectBackup whether repairing this value requires a backup
		 */
		@ParameterizedTest
		@CsvSource({"8, true", "16, false"})
		@DisplayName("should repair a damaged last version or checksum in the trailer")
		void shouldRepairDamagedTrailerValue(int trailerOffset, boolean expectBackup) throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
			}
			final Path file = walFile(0);
			final byte[] original = Files.readAllBytes(file);
			flipBit(file, original.length - AbstractMutationLog.WAL_TAIL_LENGTH + trailerOffset);
			final byte[] damaged = Files.readAllBytes(file);
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				assertEquals(LAST_VERSION, log.getLastWrittenVersion());
			}
			assertArrayEquals(original, Files.readAllBytes(file));
			final Path backup = file.resolveSibling("_damaged_wal.bck");
			assertEquals(expectBackup, Files.exists(backup));
			if (expectBackup) {
				assertArrayEquals(damaged, Files.readAllBytes(backup));
			}
		}

		/**
		 * A checked last transaction can have a zero trailer checksum when rotation runs with checksums disabled.
		 * A rebuilt trailer can instead contain a copy of the last transaction's checksum.
		 *
		 * @param copiedTransactionChecksum whether the trailer stores the last transaction's checksum
		 */
		@ParameterizedTest(name = "trailer carries the transaction checksum: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("should replace only the trailer checksum when its version range is intact")
		void shouldReplaceOnlyChecksumWhenTrailerVersionsAreIntact(boolean copiedTransactionChecksum)
			throws IOException {
			final DamagedWriteAheadLogTest outer = DamagedWriteAheadLogTest.this;
			final Path file = walFile(0);
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, Arrays.copyOf(TRANSACTION_SIZES, 5));
			}
			try (final CatalogWriteAheadLog log = openLog(
				ROTATING_WAL_FILE_SIZE_BYTES, copiedTransactionChecksum, outer.walDirectory
			)) {
				writeTransactions(log, Arrays.copyOfRange(TRANSACTION_SIZES, 5, TRANSACTION_SIZES.length));
			}
			final byte[] original = Files.readAllBytes(file);
			final int checksumOffset = original.length - Long.BYTES;
			final ByteBuffer bytes = ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN);
			final long transactionChecksum = bytes.getLong(original.length - AbstractMutationLog.WAL_TAIL_LENGTH
				- Long.BYTES);
			assertNotEquals(0L, transactionChecksum);
			if (copiedTransactionChecksum) {
				bytes.putLong(checksumOffset, transactionChecksum);
				Files.write(file, original);
			} else {
				assertEquals(0L, bytes.getLong(checksumOffset));
			}

			final List<Long> expectedVersions = LongStream.rangeClosed(1L, LAST_VERSION).boxed().toList();
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				final List<Long> versions = new ArrayList<>();
				collectVersions(log.getCommittedLiveMutationStream(1L, LAST_VERSION, VersionSource.INTERNAL), versions);
				assertEquals(expectedVersions, versions);
			}
			final byte[] repaired = Files.readAllBytes(file);
			assertEquals(original.length, repaired.length);
			assertArrayEquals(Arrays.copyOf(original, checksumOffset), Arrays.copyOf(repaired, checksumOffset));
			assertNotEquals(
				bytes.getLong(checksumOffset),
				ByteBuffer.wrap(repaired).order(ByteOrder.LITTLE_ENDIAN).getLong(checksumOffset)
			);
			final Path backup = file.resolveSibling("_damaged_wal.bck");
			assertTrue(Files.notExists(backup));
			Files.setLastModifiedTime(file, FileTime.fromMillis(1_234_000L));
			final FileTime modified = Files.getLastModifiedTime(file);

			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				final List<Long> versions = new ArrayList<>();
				collectVersions(log.getCommittedLiveMutationStream(1L, LAST_VERSION, VersionSource.INTERNAL), versions);
				assertEquals(expectedVersions, versions);
			}
			assertArrayEquals(repaired, Files.readAllBytes(file));
			assertEquals(modified, Files.getLastModifiedTime(file));
			assertTrue(Files.notExists(backup));
		}

		/**
		 * A zero trailer checksum can accompany a torn last version that still forms a valid-looking range.
		 */
		@Test
		@DisplayName("should back up a trailer with a zero checksum and a wrong last version")
		void shouldBackUpTrailerWhenZeroChecksumAccompaniesWrongLastVersion() throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
			}
			final Path file = walFile(0);
			final byte[] original = Files.readAllBytes(file);
			final byte[] damaged = original.clone();
			final ByteBuffer bytes = ByteBuffer.wrap(damaged).order(ByteOrder.LITTLE_ENDIAN);
			bytes.putLong(damaged.length - 2 * Long.BYTES, 4L);
			bytes.putLong(damaged.length - Long.BYTES, 0L);
			Files.write(file, damaged);

			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				assertEquals(LAST_VERSION, log.getLastWrittenVersion());
			}
			assertArrayEquals(original, Files.readAllBytes(file));
			assertArrayEquals(damaged, Files.readAllBytes(file.resolveSibling("_damaged_wal.bck")));
		}

		/**
		 * A damaged transaction prevents repair. An empty successor cannot contradict a plausible but wrong
		 * last version in the trailer.
		 *
		 * @param emptySuccessor whether to leave only the next file's header and corrupt the last version
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should refuse an unverifiable finalized WAL without altering it")
		void shouldPreserveFinishedFileWhenATransactionDoesNotVerify(boolean emptySuccessor) throws IOException {
			final long transactionPosition;
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				final Map<Long, List<Mutation>> transactions = writeTransactions(log, TRANSACTION_SIZES);
				transactionPosition = ((TransactionMutationWithLocation) transactions.get(3L).getFirst())
					.getTransactionSpan().startingPosition();
			}
			final Path file = walFile(0);
			flipBit(file, transactionPosition + 10);
			if (emptySuccessor) {
				Files.delete(walFile(2));
				cut(walFile(1), Files.size(walFile(1)) - AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
				flipBit(file, Files.size(file) - 2 * Long.BYTES);
			} else {
				flipBit(file, Files.size(file) - 1);
			}
			final byte[] damaged = Files.readAllBytes(file);
			assertThrows(WriteAheadLogCorruptedException.class, () -> openLog(ROTATING_WAL_FILE_SIZE_BYTES).close());
			assertArrayEquals(damaged, Files.readAllBytes(file));
			assertTrue(Files.notExists(file.resolveSibling("_damaged_wal.bck")));
		}

		/**
		 * An unchecked trailer with valid versions is preserved when checksums are enabled.
		 */
		@Test
		@DisplayName("should preserve a finalized WAL written without checksums")
		void shouldPreserveFinishedFileWrittenWithoutChecksums() throws IOException {
			final DamagedWriteAheadLogTest outer = DamagedWriteAheadLogTest.this;
			final Path file = walFile(0);
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES, false, outer.walDirectory)) {
				writeTransactions(log, TRANSACTION_SIZES);
			}
			final byte[] original = Files.readAllBytes(file);
			try (final CatalogWriteAheadLog verifier =
				     openLog(ROTATING_WAL_FILE_SIZE_BYTES, true, outer.walDirectory.resolve("verifier"))) {
				final FirstAndLastVersionsInWalFile versions = verifier.checkFinalizedWalFile(file, outer.kryoPool);
				assertEquals(1L, versions.firstVersion());
				assertEquals(5L, versions.lastVersion());
			}
			assertArrayEquals(original, Files.readAllBytes(file));
			assertTrue(Files.notExists(file.resolveSibling("_damaged_wal.bck")));
		}

		/**
		 * A healthy trailer can be checked without modifying the file.
		 */
		@Test
		@DisplayName("should keep the bytes and modification time of an intact finalized file")
		void shouldLeaveIntactFinishedFileUntouched() throws IOException {
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				writeTransactions(log, TRANSACTION_SIZES);
			}
			final Path file = walFile(0);
			Files.setLastModifiedTime(file, FileTime.fromMillis(1_234_000L));
			final FileTime modified = Files.getLastModifiedTime(file);
			final byte[] original = Files.readAllBytes(file);
			try (final CatalogWriteAheadLog log = openLog(ROTATING_WAL_FILE_SIZE_BYTES)) {
				assertEquals(LAST_VERSION, log.getLastWrittenVersion());
			}
			assertArrayEquals(original, Files.readAllBytes(file));
			assertEquals(modified, Files.getLastModifiedTime(file));
			assertTrue(Files.notExists(file.resolveSibling("_damaged_wal.bck")));
		}
	}
}
