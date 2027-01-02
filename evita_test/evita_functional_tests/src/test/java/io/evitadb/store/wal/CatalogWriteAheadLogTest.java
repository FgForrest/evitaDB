/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2026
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
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException.WalKind;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.OffHeapWithFileBackupReference;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.Crc32CWrapper;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getWalFileName;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;

/**
 * This test class verifies the behavior of the {@link CatalogWriteAheadLog} component, which is responsible
 * for managing the Write-Ahead Log (WAL) for catalog data.
 *
 * The Write-Ahead Log is a critical component for ensuring data durability and recovery in case of system failures.
 * It records all transaction mutations before they are applied to the main data store, allowing for recovery
 * in case of unexpected shutdowns or crashes.
 *
 * The tests are organized into nested classes by feature area:
 * - WAL Integrity Tests: verify checkAndTruncate, corruption handling, and truncation
 * - WAL File Name Parsing Tests: verify static filename parsing methods
 * - First Version Retrieval Tests: verify getFirstVersionOf functionality
 * - Cumulative CRC32 Tests: verify checksum computation and storage
 *
 * Each test sets up a temporary WAL file with predefined transaction data and then tests different
 * aspects of the WAL functionality.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@SuppressWarnings({"ResultOfMethodCallIgnored", "SameParameterValue"})
@DisplayName("Catalog Write-Ahead Log functionality tests")
@Tag(STORAGE)
@Tag(WAL)
class CatalogWriteAheadLogTest implements EvitaTestSupport {
	/**
	 * History horizon advancer that records nothing. `updateFirstVersionKept` dereferences the advancer
	 * unconditionally and throws when it is missing, so a test WAL that may rotate has to supply one even when the
	 * advance itself is of no interest to it.
	 */
	private static final LongConsumer NO_HISTORY_HORIZON_ADVANCE = catalogVersion -> {
	};
	/**
	 * Name of the file that keeps the directory {@link #blockWalFileDeletion(Path)} puts at a WAL file's path
	 * non-empty, so deleting that path fails.
	 */
	private static final String DELETION_BLOCKER_FILE_NAME = "keep";

	private final Path walDirectory = getTestDirectory().resolve(getClass().getSimpleName());
	private final Pool<Kryo> catalogKryoPool = new Pool<>(false, false, 1) {
		@Override
		protected Kryo create() {
			return KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		}
	};
	private final LogFileRecordReference walFileReference = new LogFileRecordReference(
		index -> CatalogPersistenceService.getWalFileName(TEST_CATALOG, index)
	);
	private final int[] txSizes = new int[]{55, 152, 199, 46};
	private CatalogWriteAheadLog tested;
	private Path walFilePath;

	/**
	 * Creates a transaction mutation with test data of specified size.
	 *
	 * @param transactionIndex index of the transaction (used for transaction ID)
	 * @param dataSize         size of the test data in bytes
	 * @return a pair containing the transaction mutation and its data buffer
	 */
	@Nonnull
	private static TransactionWithData createTestTransaction(int transactionIndex, int dataSize) {
		final ByteBuffer dataBuffer = ByteBuffer.allocate(200);
		final Checksum checksum = Crc32CChecksumFactory.INSTANCE.createChecksum();
		dataBuffer.clear();

		for (int j = 0; j < dataSize; j++) {
			final byte theByte = (byte) j;
			dataBuffer.put(theByte);
			checksum.update(theByte);
		}
		dataBuffer.flip();

		final TransactionMutation transactionMutation = new TransactionMutation(
			UUIDUtil.randomUUID(),
			1L + transactionIndex,
			2,
			dataSize,
			OffsetDateTime.MIN
		);

		return new TransactionWithData(
			transactionMutation,
			OffHeapWithFileBackupReference.withByteBuffer(
				dataBuffer, dataSize, checksum.getValue(), dataBuffer::clear
			)
		);
	}

	/**
	 * Reads an 8-byte little-endian long from the given byte array.
	 */
	private static long readLittleEndianLong(@Nonnull byte[] bytes) {
		return (bytes[0] & 0xFFL)
			| ((bytes[1] & 0xFFL) << 8)
			| ((bytes[2] & 0xFFL) << 16)
			| ((bytes[3] & 0xFFL) << 24)
			| ((bytes[4] & 0xFFL) << 32)
			| ((bytes[5] & 0xFFL) << 40)
			| ((bytes[6] & 0xFFL) << 48)
			| ((bytes[7] & 0xFFL) << 56);
	}

	@BeforeEach
	void setUp() throws IOException {
		cleanTestSubDirectory(getClass().getSimpleName());
		this.walDirectory.toFile().mkdirs();
		this.tested = createTestWal();
		this.walFilePath = this.walDirectory.resolve(
			getWalFileName(TEST_CATALOG, this.walFileReference.fileIndex())
		);

		// Initialize the WAL file with multiple test transactions
		for (int i = 0; i < this.txSizes.length; i++) {
			final int txSize = this.txSizes[i];
			final TransactionWithData transaction = createTestTransaction(i, txSize);
			this.tested.append(transaction.mutation(), transaction.data());
		}
	}

	@AfterEach
	void tearDown() throws IOException {
		this.tested.close();
		FileUtils.deleteDirectory(this.walDirectory);
	}

	/**
	 * Creates a test instance of CatalogWriteAheadLog with default settings.
	 */
	@Nonnull
	private CatalogWriteAheadLog createTestWal() {
		return new CatalogWriteAheadLog(
			0L,
			TEST_CATALOG,
			this.walFileReference,
			this.walDirectory,
			this.catalogKryoPool,
			new StorageSettings(
				StorageOptions.builder().build(),
				TransactionOptions.builder().build()
			),
			Mockito.mock(Scheduler.class),
			NO_HISTORY_HORIZON_ADVANCE
		);
	}

	/**
	 * Creates a test instance of CatalogWriteAheadLog with a custom WAL file size limit.
	 *
	 * @param walFileSizeBytes the maximum size of each WAL file in bytes
	 * @return a configured CatalogWriteAheadLog instance
	 */
	@Nonnull
	private CatalogWriteAheadLog createTestWalWithCustomSize(long walFileSizeBytes) {
		return createTestWal(
			0L,
			new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
			walFileSizeBytes,
			10,
			NO_HISTORY_HORIZON_ADVANCE
		);
	}

	/**
	 * Creates a test instance of CatalogWriteAheadLog opened against an explicit log record reference. This is the
	 * shape a restart takes: the reference is whatever the catalog header found through the last published bootstrap
	 * record, and the WAL directory holds whatever rotation left behind since.
	 *
	 * @param catalogVersion         the catalog version the log resumes from
	 * @param logFileRecordReference the reference the log is opened against
	 * @param walFileSizeBytes       the maximum size of each WAL file in bytes
	 * @param walFileCountKept       how many WAL files rotation leaves unqueued for removal
	 * @param historyHorizonAdvancer invoked with the first version rotation leaves reachable; `updateFirstVersionKept`
	 *                               dereferences it unconditionally and throws when it is missing, so a test that
	 *                               never inspects the advance still passes {@link #NO_HISTORY_HORIZON_ADVANCE}
	 *                               rather than `null`
	 * @return a configured CatalogWriteAheadLog instance
	 */
	@Nonnull
	private CatalogWriteAheadLog createTestWal(
		long catalogVersion,
		@Nonnull LogFileRecordReference logFileRecordReference,
		long walFileSizeBytes,
		int walFileCountKept,
		@Nonnull LongConsumer historyHorizonAdvancer
	) {
		return createTestWal(
			this.walDirectory, catalogVersion, logFileRecordReference, walFileSizeBytes, walFileCountKept,
			historyHorizonAdvancer
		);
	}

	/**
	 * Creates a test WAL in a separate storage folder so it can rotate independently of the default fixture.
	 *
	 * @param storageFolder          the folder the log writes its WAL files to
	 * @param catalogVersion         the catalog version the log resumes from
	 * @param logFileRecordReference the reference the log is opened against
	 * @param walFileSizeBytes       the maximum size of each WAL file in bytes
	 * @param walFileCountKept       how many WAL files rotation leaves unqueued for removal
	 * @param historyHorizonAdvancer invoked with the first version rotation leaves reachable; pass
	 *                               {@link #NO_HISTORY_HORIZON_ADVANCE} rather than `null`
	 * @return a configured CatalogWriteAheadLog instance, which the caller closes
	 */
	@Nonnull
	private CatalogWriteAheadLog createTestWal(
		@Nonnull Path storageFolder,
		long catalogVersion,
		@Nonnull LogFileRecordReference logFileRecordReference,
		long walFileSizeBytes,
		int walFileCountKept,
		@Nonnull LongConsumer historyHorizonAdvancer
	) {
		return createTestWal(
			storageFolder, catalogVersion, logFileRecordReference, walFileSizeBytes, walFileCountKept,
			historyHorizonAdvancer, Mockito.mock(Scheduler.class)
		);
	}

	/**
	 * Creates a test WAL in a separate storage folder with a caller-supplied scheduler for its background tasks.
	 *
	 * @param storageFolder          the folder the log writes its WAL files to
	 * @param catalogVersion         the catalog version the log resumes from
	 * @param logFileRecordReference the reference the log is opened against
	 * @param walFileSizeBytes       the maximum size of each WAL file in bytes
	 * @param walFileCountKept       how many WAL files rotation leaves unqueued for removal
	 * @param historyHorizonAdvancer callback for the first retained version
	 * @param scheduler              scheduler for WAL background tasks, owned by the caller
	 * @return a configured CatalogWriteAheadLog instance, which the caller closes
	 */
	@Nonnull
	private CatalogWriteAheadLog createTestWal(
		@Nonnull Path storageFolder,
		long catalogVersion,
		@Nonnull LogFileRecordReference logFileRecordReference,
		long walFileSizeBytes,
		int walFileCountKept,
		@Nonnull LongConsumer historyHorizonAdvancer,
		@Nonnull Scheduler scheduler
	) {
		return new CatalogWriteAheadLog(
			catalogVersion,
			TEST_CATALOG,
			logFileRecordReference,
			storageFolder,
			this.catalogKryoPool,
			new StorageSettings(
				StorageOptions.builder()
					.compress(false)
					.build(),
				TransactionOptions.builder()
					.walFileSizeBytes(walFileSizeBytes)
					.walFileCountKept(walFileCountKept)
					.build()
			),
			scheduler,
			historyHorizonAdvancer
		);
	}

	/**
	 * Parks a scheduled command inside its future so cancelling the future cannot prevent the command from running.
	 */
	private static final class GatedScheduledExecutor extends ScheduledThreadPoolExecutor {
		/**
		 * Counted down when a gated run begins, before it waits on {@link #gate}.
		 */
		private final CountDownLatch started = new CountDownLatch(1);
		/**
		 * Released by the test to let the parked run go on to its command.
		 */
		private final CountDownLatch gate = new CountDownLatch(1);
		/**
		 * Counted down when the gated run ends, whether its command completed, threw, or never ran.
		 */
		private final CountDownLatch finished = new CountDownLatch(1);
		/**
		 * Set when the gated command returned normally.
		 */
		private final AtomicBoolean commandCompleted = new AtomicBoolean();
		/**
		 * Holds what a gated run threw, including the timeout of waiting on {@link #gate}.
		 */
		private final AtomicReference<Throwable> commandFailure = new AtomicReference<>();
		/**
		 * Switches {@link #schedule(Runnable, long, TimeUnit)} from zero-delay setup runs to gated runs. Volatile
		 * because the test thread sets it while the worker may schedule the follow-up of a finishing run.
		 */
		private volatile boolean armed;

		/**
		 * Creates a single daemon worker so an immediate submission can drain earlier remover runs.
		 */
		private GatedScheduledExecutor() {
			super(1, runnable -> {
				final Thread thread = new Thread(runnable, "test-wal-remover");
				thread.setDaemon(true);
				return thread;
			});
		}

		/**
		 * Runs setup submissions without delay and wraps submissions made after the test arms the gate.
		 *
		 * @param command the scheduled command
		 * @param delay   the delay before the future starts
		 * @param unit    the unit of the delay
		 * @return the future which runs the command, including the gate when armed
		 */
		@Nonnull
		@Override
		public ScheduledFuture<?> schedule(@Nonnull Runnable command, long delay, @Nonnull TimeUnit unit) {
			if (!this.armed) {
				return super.schedule(command, 0, unit);
			}
			return super.schedule(() -> {
				try {
					this.started.countDown();
					if (!this.gate.await(30, TimeUnit.SECONDS)) {
						throw new TimeoutException("The test did not release the WAL remover");
					}
					command.run();
					this.commandCompleted.set(true);
				} catch (Throwable ex) {
					this.commandFailure.set(ex);
					if (ex instanceof InterruptedException) {
						Thread.currentThread().interrupt();
					}
				} finally {
					this.finished.countDown();
				}
			}, delay, unit);
		}
	}

	/**
	 * Makes deleting a WAL file fail: the file moves aside and a non-empty directory takes its path. A directory is
	 * used rather than file permissions, which a test running on Windows or as root cannot rely on.
	 * {@link #restoreBlockedWalFile(Path)} undoes it.
	 *
	 * @param walFile the WAL file whose deletion must fail
	 * @throws IOException if the file cannot be moved aside or the directory cannot be created
	 */
	private static void blockWalFileDeletion(@Nonnull Path walFile) throws IOException {
		Files.move(walFile, getMovedAsidePath(walFile));
		Files.createDirectory(walFile);
		Files.createFile(walFile.resolve(DELETION_BLOCKER_FILE_NAME));
	}

	/**
	 * Undoes {@link #blockWalFileDeletion(Path)}: removes the directory and moves the WAL file back. Does nothing when
	 * the file was never moved aside, so a `finally` block may call it whether or not the block was reached.
	 *
	 * @param walFile the WAL file whose deletion was blocked
	 * @throws IOException if the directory cannot be removed or the file cannot be moved back
	 */
	private static void restoreBlockedWalFile(@Nonnull Path walFile) throws IOException {
		final Path movedWalFile = getMovedAsidePath(walFile);
		if (Files.exists(movedWalFile)) {
			Files.deleteIfExists(walFile.resolve(DELETION_BLOCKER_FILE_NAME));
			Files.deleteIfExists(walFile);
			Files.move(movedWalFile, walFile);
		}
	}

	/**
	 * Returns where {@link #blockWalFileDeletion(Path)} keeps a WAL file. Both index discovery and rotation list only
	 * names ending in the WAL suffix, so the log does not see the moved file.
	 *
	 * @param walFile the WAL file to move aside
	 * @return the sibling path the file is moved to
	 */
	@Nonnull
	private static Path getMovedAsidePath(@Nonnull Path walFile) {
		return walFile.resolveSibling(walFile.getFileName() + ".aside");
	}

	/**
	 * Appends 200-byte transactions, one catalog version each starting at 1, until the given WAL file appears -
	 * i.e. until rotation has happened as many times as that file's index. Deterministic: the file size limit and
	 * the transaction size decide the count, nothing timing-dependent.
	 *
	 * @param wal            the log to append to
	 * @param awaitedWalFile the WAL file whose appearance ends the loop
	 * @param referenceAt    catalog version whose append reference is captured and returned
	 * @return the reference returned by the append of `referenceAt`, plus the last version written
	 */
	@Nonnull
	private RotatedWal appendUntilWalFileAppears(
		@Nonnull CatalogWriteAheadLog wal,
		@Nonnull Path awaitedWalFile,
		long referenceAt
	) {
		LogFileRecordReference capturedReference = null;
		long transactionVersion = 1;
		while (!Files.exists(awaitedWalFile)) {
			final TransactionWithData txData = createTestTransaction((int) (transactionVersion - 1), 200);
			final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());
			if (transactionVersion == referenceAt) {
				capturedReference = reference;
			}
			transactionVersion++;
			if (transactionVersion > 500) {
				throw new AssertionError(
					"WAL did not rotate up to `" + awaitedWalFile + "` within the expected number of transactions!"
				);
			}
		}
		return new RotatedWal(
			Objects.requireNonNull(capturedReference, "No reference was captured for version " + referenceAt + "!"),
			transactionVersion - 1
		);
	}

	/**
	 * Outcome of {@link #appendUntilWalFileAppears(CatalogWriteAheadLog, Path, long)}.
	 *
	 * @param capturedReference reference of the append that was singled out as "the last checkpointed one"
	 * @param lastVersion       the last catalog version actually written
	 */
	private record RotatedWal(
		@Nonnull LogFileRecordReference capturedReference,
		long lastVersion
	) {
	}

	/**
	 * Helper method to modify WAL file for testing purposes.
	 *
	 * @param modificationFunction function that performs the actual modification on the RandomAccessFile
	 * @return the original length of the WAL file before modification
	 * @throws IOException if an I/O error occurs
	 */
	private long modifyWalFile(@Nonnull IOFunction<RandomAccessFile, Void> modificationFunction) throws IOException {
		final File walFile = this.walFilePath.toFile();
		final long originalWalFileLength = walFile.length();

		try (final RandomAccessFile raf = new RandomAccessFile(walFile, "rw")) {
			modificationFunction.apply(raf);
		}

		return originalWalFileLength;
	}

	/**
	 * Nested tests for WAL integrity checking functionality.
	 */
	@Nested
	@DisplayName("WAL Integrity Tests")
	class WalIntegrityTests {

		@Test
		@DisplayName("should verify WAL is OK for valid file")
		void shouldVerifyWalIsOk() {
			// Should not throw any exception when WAL file is valid
			CatalogWriteAheadLogTest.this.tested.checkAndTruncate(CatalogWriteAheadLogTest.this.walFilePath, CatalogWriteAheadLogTest.this.catalogKryoPool, CatalogWriteAheadLogTest.this.walFileReference);
		}

		@Test
		@DisplayName("should truncate partially written WAL file")
		void shouldTruncatePartiallyWrittenWal() throws IOException {
			// Truncate the WAL to simulate a partially written WAL file
			final int lastTxSize = CatalogWriteAheadLogTest.this.txSizes[CatalogWriteAheadLogTest.this.txSizes.length - 1];
			final long originalWalFileLength = modifyWalFile(raf -> {
				raf.setLength(raf.length() - (lastTxSize / 2));
				return null;
			});

			// Should not throw any exception, but truncate the file properly
			CatalogWriteAheadLogTest.this.tested.checkAndTruncate(CatalogWriteAheadLogTest.this.walFilePath, CatalogWriteAheadLogTest.this.catalogKryoPool, CatalogWriteAheadLogTest.this.walFileReference);

			// Verify the file was truncated to the correct size
			final File walFile = CatalogWriteAheadLogTest.this.walFilePath.toFile();
			final int txLengthBytes = 4;
			final int classIdBytes = 2;
			final int offsetDateTimeBytesDelta = 11;
			final int checksumBytes = AbstractMutationLog.CUMULATIVE_CRC32_SIZE;

			final long expectedSize = originalWalFileLength - lastTxSize
				- (AbstractMutationLog.TRANSACTION_MUTATION_SIZE - offsetDateTimeBytesDelta)
				- txLengthBytes - classIdBytes - checksumBytes;

			assertEquals(expectedSize, walFile.length(), "WAL file should be truncated to remove incomplete transaction");
		}

		@Test
		@DisplayName("should return new log file reference when WAL file is damaged")
		void shouldReturnNewLogFileReferenceWhenWalFileIsDamaged() throws IOException {
			// Damage the WAL file by overwriting part of a transaction record
			modifyWalFile(raf -> {
				final int checksumBytes = AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
				final long leadPosition = raf.length() - (CatalogWriteAheadLogTest.this.txSizes[CatalogWriteAheadLogTest.this.txSizes.length - 1] + checksumBytes + 10);
				raf.seek(leadPosition);
				raf.write(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
				return null;
			});

			// Should return a new log file reference indicating corruption was detected
			assertNotNull(
				CatalogWriteAheadLogTest.this.tested.checkAndTruncate(CatalogWriteAheadLogTest.this.walFilePath, CatalogWriteAheadLogTest.this.catalogKryoPool, CatalogWriteAheadLogTest.this.walFileReference).logFileRecordReference(),
				"Corrupted WAL file should be detected and return new reference"
			);
		}

		/**
		 * The WAL channel is not opened with `DSYNC`; durability comes from one explicit `force` per
		 * append instead. That trades away write *ordering*: previously each `write` was synced on its
		 * own, so a crash could only ever leave a clean prefix, whereas now the writes of the append
		 * that was in flight may reach the device in any order and leave a **hole** — bytes missing in
		 * the middle of the last transaction while later bytes made it.
		 *
		 * Such a hole is confined to the last transaction (every force covers everything written before
		 * it), and that transaction was never acknowledged to a client, so losing it is correct. What
		 * must not happen is recovery reporting it as corruption: `WriteAheadLogCorruptedException` here
		 * is precisely the signature of the lost ordering guarantee and would turn a routine crash into
		 * an unopenable catalog. Recovery has to truncate instead.
		 *
		 * The hole is punched without changing the file length — a shortened file is the old, already
		 * covered torn-tail shape, whereas out-of-order writeback preserves the length.
		 *
		 * @param bytesBackFromEnd where the 8-byte hole starts, counted back from the end of the file
		 */
		@ParameterizedTest(name = "hole {0} bytes back from the end of the WAL")
		@ValueSource(ints = {9, 12, 16, 20, 24, 30, 36, 42, 48, 54, 60})
		@DisplayName("should truncate rather than report corruption when the last transaction has a hole")
		void shouldTruncateWhenLastTransactionHasHole(int bytesBackFromEnd) throws IOException {
			final long originalLength = modifyWalFile(raf -> {
				raf.seek(raf.length() - bytesBackFromEnd);
				raf.write(new byte[]{0, 0, 0, 0, 0, 0, 0, 0});
				return null;
			});

			assertEquals(
				originalLength, CatalogWriteAheadLogTest.this.walFilePath.toFile().length(),
				"Precondition: the hole must preserve the file length, otherwise this degenerates into " +
					"the torn-tail case already covered by shouldTruncatePartiallyWrittenWal"
			);

			assertDoesNotThrow(
				() -> CatalogWriteAheadLogTest.this.tested.checkAndTruncate(
					CatalogWriteAheadLogTest.this.walFilePath,
					CatalogWriteAheadLogTest.this.catalogKryoPool,
					CatalogWriteAheadLogTest.this.walFileReference
				),
				"A hole in the last (unacknowledged) transaction must be truncated, not surfaced as " +
					"corruption — throwing here means a crash mid-append leaves an unopenable catalog"
			);

			// without this the test would pass even if recovery never looked at the file: the damaged
			// transaction has to actually be gone, otherwise a corrupt record stays readable
			assertTrue(
				CatalogWriteAheadLogTest.this.walFilePath.toFile().length() < originalLength,
				"The holed transaction must actually be truncated away — file length stayed at " +
					originalLength + ", so the damage went undetected"
			);
		}

		/**
		 * Group commit widened the window the test above covers. With one force per append the unforced
		 * region was a single transaction, so a hole could only ever land in the last one. Now a force
		 * covers a whole *batch*, and every transaction appended since the previous force is unforced at
		 * once — so out-of-order writeback can leave a hole several transactions back from the end while
		 * the transactions after it landed intact.
		 *
		 * That is still safe, but for a reason worth stating: nothing in the unforced batch was ever
		 * acknowledged (clients are notified only after the force that covers them), so discarding the
		 * hole *and everything behind it* loses nothing a client was promised. What recovery must not do
		 * is throw, and it must not keep the transactions that follow the damage — those sit behind a gap
		 * in the cumulative checksum chain and would be read as valid history that never happened.
		 *
		 * @param bytesBackFromEnd where the 8-byte hole starts, counted back from the end of the file —
		 *                         far enough back to land in a transaction that is not the last one
		 */
		@ParameterizedTest(name = "hole {0} bytes back from the end, several transactions deep")
		@ValueSource(ints = {150, 250, 350, 450})
		@DisplayName("should truncate the whole unforced batch when a hole lands before its last transaction")
		void shouldTruncateWhenAnEarlierTransactionOfTheBatchHasHole(int bytesBackFromEnd) throws IOException {
			final long originalLength = modifyWalFile(raf -> {
				raf.seek(raf.length() - bytesBackFromEnd);
				raf.write(new byte[]{0, 0, 0, 0, 0, 0, 0, 0});
				return null;
			});
			final long holeOffset = originalLength - bytesBackFromEnd;

			assertEquals(
				originalLength, CatalogWriteAheadLogTest.this.walFilePath.toFile().length(),
				"Precondition: the hole must preserve the file length, otherwise this degenerates into " +
					"the torn-tail case already covered by shouldTruncatePartiallyWrittenWal"
			);
			assertTrue(
				holeOffset > 0,
				"Precondition: the fixture WAL must be long enough for the hole to land inside it"
			);

			assertDoesNotThrow(
				() -> CatalogWriteAheadLogTest.this.tested.checkAndTruncate(
					CatalogWriteAheadLogTest.this.walFilePath,
					CatalogWriteAheadLogTest.this.catalogKryoPool,
					CatalogWriteAheadLogTest.this.walFileReference
				),
				"A hole anywhere in the unforced batch must be truncated, not surfaced as corruption — " +
					"throwing here means a crash mid-batch leaves an unopenable catalog"
			);

			final long recoveredLength = CatalogWriteAheadLogTest.this.walFilePath.toFile().length();
			assertTrue(
				recoveredLength <= holeOffset,
				"Recovery must drop the damaged transaction AND every transaction appended after it — " +
					"the file was truncated to " + recoveredLength + " but the damage starts at " +
					holeOffset + ", so records sitting behind a gap in the checksum chain survived"
			);
		}

		/**
		 * Hole tolerance rests entirely on the cumulative CRC32C chain — it is the only thing that can tell
		 * a hole apart from valid data, because a hole preserves the file length and so leaves the
		 * transaction framing intact.
		 *
		 * That chain is optional. With {@link StorageOptions#computeCRC32C()} off, the storage layer swaps
		 * in `Checksum.NO_OP`, whose `equalsTo` unconditionally returns TRUE — so the scan waves every
		 * transaction through, and the damage surfaces only when the last transaction is deserialized,
		 * where `handleTransactionReadException` turns it into a hard failure instead of a truncation.
		 *
		 * This was harmless while the WAL was opened with `DSYNC`, because every write was synced in order
		 * and a crash could only ever leave a clean prefix — holes were not physically possible, so nothing
		 * depended on detecting them. Dropping DSYNC made hole tolerance a correctness requirement, and
		 * batching the force across several transactions widened the window it has to cover. The checksum
		 * therefore stopped being an integrity nicety and became load-bearing, and it must not be possible
		 * to switch it off.
		 */
		@Test
		@DisplayName("should demand write ordering from the device when CRC32C computation is switched off")
		void shouldRequireWriteOrderingWhenChecksumsAreDisabled() {
			assertTrue(
				AbstractMutationLog.requiresWriteOrdering(
					new StorageSettings(
						StorageOptions.builder().computeCRC32(false).build(),
						TransactionOptions.builder().build()
					)
				),
				"With no checksum chain a hole cannot be detected — verified by experiment: recovery does " +
					"not throw and does not truncate, it accepts the damaged transaction and replays it as " +
					"real history. The damage must therefore be made impossible instead, by syncing every " +
					"individual write so a crash can only leave a clean prefix"
			);
			assertFalse(
				AbstractMutationLog.requiresWriteOrdering(
					new StorageSettings(
						StorageOptions.builder().computeCRC32(true).build(),
						TransactionOptions.builder().build()
					)
				),
				"With the checksum chain present holes are detected and truncated, so the WAL may take the " +
					"fast path of one force per batch instead of one device sync per write"
			);
		}

		/**
		 * Regression test for the `Negative seek offset` crash observed in
		 * `LongRunningEvitaTransactionalFunctionalTest.shouldCorrectlyRotateAllFiles` on
		 * GitHub Actions run 25644343839: rotation cleanup invoked
		 * `getFirstAndLastVersionsFromWalFile` on a WAL file shorter than `WAL_TAIL_LENGTH`
		 * (e.g. a freshly created file that only received the 8-byte cumulative-checksum
		 * header but no transaction record yet), causing `walFile.length() - WAL_TAIL_LENGTH`
		 * to go negative and aborting the entire `append` call. The fix treats such files
		 * as corrupt by surfacing `WriteAheadLogCorruptedException` instead of letting the
		 * negative seek through.
		 */
		@Test
		@DisplayName("should reject too-short WAL file with corruption exception instead of negative seek")
		void shouldRejectTooShortWalFileWithCorruptionException() throws IOException {
			final Path orphanWalPath = CatalogWriteAheadLogTest.this.walDirectory.resolve(
				getWalFileName(TEST_CATALOG, 999)
			);
			// only the 8-byte cumulative-checksum header — no transactions, no tail
			Files.write(orphanWalPath, new byte[]{0, 0, 0, 0, 0, 0, 0, 0});
			assertTrue(
				orphanWalPath.toFile().length() < AbstractMutationLog.WAL_TAIL_LENGTH,
				"Precondition: file must be shorter than the tail length to exercise the bug"
			);

			final WriteAheadLogCorruptedException exception = assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> AbstractMutationLog.getFirstAndLastVersionsFromWalFile(
					orphanWalPath.toFile(), WriteAheadLogCorruptedException.WalKind.CATALOG
				),
				"Too-short WAL file should surface as corruption, not a negative-seek IOException"
			);
			assertTrue(
				exception.getMessage().contains(orphanWalPath.toFile().getName()),
				"Exception message should identify the offending file: " + exception.getMessage()
			);
		}

		/**
		 * Verifies that the open file supplies the tail position when the path length is overstated by
		 * eight bytes on the first lookup and zero on later lookups.
		 */
		@Test
		@DisplayName("should take the tail position from the open WAL file when the path length changes")
		void shouldTakeTailPositionFromOpenFileWhenPathLengthChanges() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("tail-position")
			);

			try (final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 10, NO_HISTORY_HORIZON_ADVANCE
			)) {
				appendUntilWalFileAppears(wal, walDirectory.resolve(getWalFileName(TEST_CATALOG, 1)), 3L);

				final File firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0)).toFile();
				final AbstractMutationLog.FirstAndLastVersionsInWalFile expected =
					AbstractMutationLog.getFirstAndLastVersionsFromWalFile(firstWalFile, WalKind.CATALOG);
				final File disappearingPath = new File(firstWalFile.getPath()) {
					private boolean lengthRead;

					/**
					 * Reports the real length plus eight bytes on the first lookup and zero on later lookups.
					 */
					@Override
					public long length() {
						if (this.lengthRead) {
							return 0L;
						}
						this.lengthRead = true;
						return super.length() + 8L;
					}
				};

				assertEquals(
					expected,
					AbstractMutationLog.getFirstAndLastVersionsFromWalFile(disappearingPath, WalKind.CATALOG)
				);
			}
		}
	}

	/**
	 * Reproduces a same-JVM visibility race between a WAL writer and a reader that already believes a
	 * given catalog version was durably written.
	 *
	 * A transaction-processing caller that treats {@code lastWrittenCatalogVersion == N} as a durable
	 * promise that transaction {@code N} is fully readable will ask the mutation stream for exactly that
	 * version. If that call returns a dry stream, such a caller can misread "nothing visible yet" as
	 * "already processed everything" and stop without retrying — which in turn leaves anything waiting for
	 * transaction {@code N} to be finalized spinning forever, since nothing will ever finalize it.
	 *
	 * These tests freeze the exact window deterministically: a transaction is appended through the
	 * real {@link CatalogWriteAheadLog#append} API (so it is genuinely, legitimately written — no
	 * mock WAL layer), then its trailing cumulative checksum alone is stripped off — the very last thing
	 * {@link AbstractMutationLog#append} writes, strictly after the header and content. This reproduces
	 * the on-disk state a torn/partially-visible flush would leave behind without depending on real
	 * thread timing.
	 *
	 * Unlike the sibling nested classes, these tests **consume the transaction content as mutations**.
	 * The shared {@link #setUp()} fixture fills transaction content with opaque test bytes — fine for
	 * header/positioning tests, but unreadable by Kryo — so the fixture below replaces the WAL with
	 * one whose content consists of genuinely serialized entity mutations written through the real
	 * isolated-WAL pipeline (see {@link CatalogWriteAheadLogIntegrationTest#writeWal}).
	 */
	@Nested
	@DisplayName("Dry-read visibility race: requested version durable but trailing checksum not yet visible")
	class DryReadVisibilityRaceTests {
		/**
		 * Off-heap memory manager backing the isolated-WAL writes of the real-mutation fixture.
		 */
		private final CatalogOffHeapMemoryManager offHeapMemoryManager = new CatalogOffHeapMemoryManager(
			TEST_CATALOG, 10_000_000, 4, Crc32CChecksumFactory.INSTANCE
		);
		/**
		 * Keeper of observable outputs used by the isolated-WAL write handle.
		 */
		private final ObservableOutputKeeper observableOutputKeeper = ObservableOutputKeeper._internalBuild(
			Mockito.mock(Scheduler.class)
		);

		/**
		 * Replaces the WAL created by the outer {@link #setUp()} with one holding the same number of
		 * transactions (catalog versions `1..txSizes.length`) whose content is real serialized entity
		 * mutations, so the mutation stream under test can deserialize what it reads.
		 */
		@BeforeEach
		void rebuildWalWithRealMutationContent() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
			CatalogWriteAheadLogIntegrationTest.writeWal(
				this.offHeapMemoryManager,
				CatalogWriteAheadLogTest.this.txSizes,
				null,
				CatalogWriteAheadLogTest.this.walDirectory.resolve("isolatedWal.tmp"),
				this.observableOutputKeeper,
				CatalogWriteAheadLogTest.this.tested
			);
		}

		@AfterEach
		void releaseWriteInfrastructure() {
			this.observableOutputKeeper.close();
		}

		/**
		 * A named version whose trailing cumulative checksum is missing must be refused, and refused **loudly**.
		 *
		 * This test used to assert the opposite - that such a record was delivered - on the theory that a caller
		 * naming a version had promised it was durable, so only the reader's file-length view could be lagging
		 * behind the trailing checksum. That theory does not survive reading the writer:
		 * `AbstractMutationLog#doAppend` writes the trailing checksum *before* the force that makes the
		 * transaction durable, and `appendDeferringSync` defers only the force, never the bytes. The interval in
		 * which content is on disk and checksum is not therefore belongs to an append that has not returned, so
		 * the version it carries has not been handed to anybody and nobody is in a position to name it. The file
		 * shape this test builds is reachable only by a crash mid-append or by deliberate truncation - in both
		 * cases genuine damage, not a visibility lag.
		 *
		 * Going **dry** is the one answer that is not acceptable, whichever way the delivery question is settled:
		 * a caller holding a version it believes is written cannot tell an empty stream apart from "nothing left
		 * to process", which is how the trunk-incorporation stage came to spin forever. That is what the
		 * assertion below actually pins.
		 */
		@Test
		@DisplayName("getCommittedLiveMutationStream(N,N) must refuse a version whose trailing checksum is " +
			"missing, and say so rather than going dry")
		void shouldRaiseRatherThanGoDryForLastAppendedVersionMissingOnlyTrailingChecksum() throws IOException {
			// version = 1 + transactionIndex in setUp(), so the last transaction appended is at this version
			final long lastAppendedVersion = CatalogWriteAheadLogTest.this.txSizes.length;

			// strip only the trailing 8-byte cumulative checksum of the last transaction - its header and
			// content remain wholly on disk, which is what a crash between the content write and the checksum
			// write leaves behind
			modifyWalFile(raf -> {
				raf.setLength(raf.length() - AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
				return null;
			});

			final WriteAheadLogCorruptedException corrupted = assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogTest.this.tested
							.getCommittedLiveMutationStream(
								lastAppendedVersion, lastAppendedVersion, VersionSource.INTERNAL
							)
					) {
						stream.toList();
					}
				},
				"A read bounded by version " + lastAppendedVersion + " - a bound the ENGINE chose, so one it " +
					"had already observed to be durable - found that version's record short of its trailing " +
					"cumulative checksum. That is damage, and it has to be reported as damage. Returning an " +
					"empty stream instead leaves the caller unable to distinguish \"your version is gone\" from " +
					"\"nothing left to process\", which is exactly how trunk incorporation came to spin forever."
			);
			assertTrue(
				corrupted.getMessage().contains(String.valueOf(lastAppendedVersion)),
				"The exception must name the version that could not be read, otherwise an operator cannot tell " +
					"which transaction is missing. Message was: " + corrupted.getMessage()
			);
		}

		/**
		 * The same on-disk damage, reached through a bound the **client** supplied, must not be reported as
		 * damage at all.
		 *
		 * Nobody promised a client-supplied version exists, so its absence is a bad argument rather than a fault:
		 * it is an {@link EvitaInvalidUsageException}, which - unlike
		 * {@link io.evitadb.exception.EvitaInternalError} - the observability layer does not count. That
		 * distinction is the whole point of {@link VersionSource}, and it has to be made before the exception is
		 * constructed, because constructing an `EvitaInternalError` is itself what moves the error counter.
		 *
		 * Pairing this with the test above is what makes either of them meaningful: the on-disk state is
		 * identical and only the declared source differs, so a change that collapsed the two arms would fail one
		 * of them.
		 */
		@Test
		@DisplayName("the same missing checksum reported to a CLIENT-supplied bound is invalid usage, " +
			"never an internal error")
		void shouldReportAClientSuppliedBoundAsInvalidUsageRatherThanCorruption() throws IOException {
			final long lastAppendedVersion = CatalogWriteAheadLogTest.this.txSizes.length;

			modifyWalFile(raf -> {
				raf.setLength(raf.length() - AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
				return null;
			});

			final EvitaInvalidUsageException invalidUsage = assertThrows(
				EvitaInvalidUsageException.class,
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogTest.this.tested
							.getCommittedLiveMutationStream(
								lastAppendedVersion, lastAppendedVersion, VersionSource.CLIENT
							)
					) {
						stream.toList();
					}
				},
				"A bound that arrived from a client must not be able to raise an internal error, however the " +
					"log looks. A subscriber asking for a version that has been rotated out of retention is " +
					"not a fault an operator can clear, and counting it in io_evitadb_errors_total is what " +
					"made a recoverable condition set the health probe in production."
			);
			// that this cannot be an EvitaInternalError is settled by the type system - EvitaInvalidUsageException
			// extends IllegalArgumentException, and a compiler rejects the instanceof outright - so asserting it
			// here would prove nothing the signature does not already guarantee. What is NOT guaranteed is that
			// the message a client ends up seeing stays free of internal detail, so pin that instead.
			assertFalse(
				invalidUsage.getPublicMessage().contains(CatalogWriteAheadLogTest.this.walDirectory.toString()),
				"The client-facing message leaks the server's WAL directory. Private diagnostics belong in " +
					"getMessage(); getPublicMessage() is what crosses the API boundary. Was: " +
					invalidUsage.getPublicMessage()
			);
		}

		/**
		 * The greedy counterpart of the two tests above, on exactly the same on-disk state.
		 *
		 * A record whose trailing cumulative checksum is not on disk is not there yet, and that is now true of
		 * **every** read - naming a version buys a louder failure, never a lower bar. So this test no longer
		 * documents a difference in what is delivered; it pins the other half of the contract, that a greedy
		 * read stays *silent* about it. Recovery, replay and change-data-capture promise nothing about where the
		 * log ends, so for them a torn tail is simply the end of the data and must not raise.
		 *
		 * The two reads below take two different entry points into that silence:
		 *
		 * - **from version 1** the reader walks into the torn transaction through {@link MutationSupplier#get()},
		 *   where `readAndRecordTransactionMutation`'s full-record length check declines it and `get()`'s
		 *   `mayEndGracefully` arm - true because no version was named - turns that into a clean end of stream;
		 * - **from the torn version itself** the reader never reaches `get()` at all: the supplier's constructor
		 *   scans forward, `AbstractMutationSupplier#requiredEndPosition` declines the record, and the
		 *   constructor's `requestedVersion != null` guard does **not** fire, so it ends empty instead of
		 *   throwing. That guard's greedy arm is pinned by this read and by nothing else in the repository -
		 *   break it and a greedy CDC tail starts raising on every torn tail it meets, which is precisely the
		 *   production symptom this line of work removed.
		 */
		@Test
		@DisplayName("getCommittedMutationStream(N) must NOT deliver a version whose trailing checksum is missing")
		void shouldNotDeliverTheLastAppendedVersionToAGreedyReadWhenItsTrailingChecksumIsMissing() throws IOException {
			final long lastAppendedVersion = CatalogWriteAheadLogTest.this.txSizes.length;

			// same surgery as the sibling test: only the last transaction's trailing cumulative checksum is
			// removed, so its header and content are wholly present
			modifyWalFile(raf -> {
				raf.setLength(raf.length() - AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
				return null;
			});

			final List<CatalogBoundMutation> mutations;
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogTest.this.tested
					.getCommittedMutationStream(1L)
			) {
				mutations = stream.toList();
			}

			final List<Long> delivered = deliveredVersions(mutations);
			assertFalse(
				delivered.contains(lastAppendedVersion),
				"A greedy read delivered transaction " + lastAppendedVersion + " even though its trailing " +
					"cumulative checksum is not on disk. Nobody promised this greedy reader that the " +
					"transaction was written, so a record whose tail is still missing must be treated as not " +
					"there yet - delivering it hands a recovery a transaction it cannot verify. Delivered: " +
					delivered
			);
			assertFalse(
				delivered.isEmpty(),
				"A greedy read delivered nothing at all - the earlier transactions are intact and must still " +
					"come through. Delivered: " + delivered
			);

			// Starting AT the torn version takes the other entry point: the supplier's constructor scans forward
			// to it and never reaches get(), so this is the only read that exercises the greedy required-end
			// position and required-record-length arms.
			final List<CatalogBoundMutation> mutationsFromTornVersion;
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogTest.this.tested
					.getCommittedMutationStream(lastAppendedVersion)
			) {
				mutationsFromTornVersion = stream.toList();
			}

			assertTrue(
				mutationsFromTornVersion.isEmpty(),
				"A greedy read positioned directly at transaction " + lastAppendedVersion + " delivered it even " +
					"though its trailing cumulative checksum is not on disk. The supplier's forward scan is the " +
					"only thing that can decline it here, and declining a record whose tail has not landed is " +
					"exactly what separates a greedy read from one whose caller has promised the version is " +
					"durable. Delivered: " + deliveredVersions(mutationsFromTornVersion)
			);
		}

		/**
		 * Extracts the catalog versions of the transaction headers in a delivered mutation list.
		 *
		 * @param mutations the mutations the stream delivered
		 * @return the versions of the transactions among them, in delivery order
		 */
		@Nonnull
		private List<Long> deliveredVersions(@Nonnull List<CatalogBoundMutation> mutations) {
			return mutations.stream()
				.filter(TransactionMutation.class::isInstance)
				.map(it -> ((TransactionMutation) it).getVersion())
				.toList();
		}
	}

	/**
	 * Nested tests for WAL file name parsing functionality.
	 */
	@Nested
	@DisplayName("WAL File Name Parsing Tests")
	class WalFileNameParsingTests {

		@Test
		@DisplayName("should extract index from valid WAL file names")
		void shouldExtractIndexFromValidWalFileNames() {
			assertEquals(
				123, AbstractMutationLog.getIndexFromWalFileName("testCatalog_123.wal"),
				"Should extract index 123 from WAL filename"
			);
			assertEquals(
				1, AbstractMutationLog.getIndexFromWalFileName("testCatalog_1.wal"),
				"Should extract index 1 from WAL filename"
			);
			assertEquals(
				456789, AbstractMutationLog.getIndexFromWalFileName("testCatalog_456789.wal"),
				"Should extract index 456789 from WAL filename"
			);
		}

		@Test
		@DisplayName("should throw exception for invalid WAL file names")
		void shouldThrowExceptionForInvalidWalFileNames() {
			GenericEvitaInternalError exception = assertThrows(
				GenericEvitaInternalError.class,
				() -> AbstractMutationLog.getIndexFromWalFileName("invalid_name.wal"),
				"Should throw exception for invalid WAL filename format"
			);
			assertTrue(exception.getMessage().contains("Invalid WAL file name"));

			exception = assertThrows(
				GenericEvitaInternalError.class,
				() -> AbstractMutationLog.getIndexFromWalFileName(".wal"),
				"Should throw exception for WAL filename without catalog and index"
			);
			assertTrue(exception.getMessage().contains("Invalid WAL file name"));

			exception = assertThrows(
				GenericEvitaInternalError.class,
				() -> AbstractMutationLog.getIndexFromWalFileName("testCatalog_.wal"),
				"Should throw exception for WAL filename without index"
			);
			assertTrue(exception.getMessage().contains("Invalid WAL file name"));
		}
	}

	/**
	 * Nested tests for first version retrieval functionality.
	 */
	@Nested
	@DisplayName("First Version Retrieval Tests")
	class FirstVersionRetrievalTests {

		@Test
		@DisplayName("should get first version from existing WAL file")
		void shouldGetFirstVersionOfExistingWalFile() {
			final long firstVersion = CatalogWriteAheadLogTest.this.tested.getFirstVersionOf(CatalogWriteAheadLogTest.this.walFileReference.fileIndex());
			assertEquals(1L, firstVersion, "Should return version 1 as the first version in the WAL file");
		}

		@Test
		@DisplayName("should return -1 for non-existing WAL file")
		void shouldReturnMinusOneForNonExistingWalFile() {
			final long firstVersion = CatalogWriteAheadLogTest.this.tested.getFirstVersionOf(999);
			assertEquals(-1L, firstVersion, "Should return -1 when WAL file does not exist");
		}

		@Test
		@DisplayName("should return -1 for empty WAL file")
		void shouldReturnMinusOneForEmptyWalFile() throws IOException {
			final int emptyWalIndex = 1;
			final Path emptyWalPath = CatalogWriteAheadLogTest.this.walDirectory.resolve(getWalFileName(TEST_CATALOG, emptyWalIndex));
			assertTrue(emptyWalPath.toFile().createNewFile());

			try {
				final long firstVersion = CatalogWriteAheadLogTest.this.tested.getFirstVersionOf(emptyWalIndex);
				assertEquals(-1L, firstVersion, "Should return -1 when WAL file is empty");
			} finally {
				assertTrue(emptyWalPath.toFile().delete());
			}
		}
	}

	/**
	 * Nested tests for cumulative CRC32 checksum functionality.
	 * These tests verify the checksum computation and storage in the WAL file.
	 *
	 * Before reading anything here as an integrity guarantee, see the `checksum` field of
	 * {@link AbstractMutationLog} - it is the authoritative account of what these values detect, which is
	 * narrower than "cumulative" suggests. In short: damage inside a transaction, and nothing about ordering.
	 */
	@Nested
	@DisplayName("Cumulative CRC32 Tests")
	class CumulativeCrc32Tests {

		@Test
		@DisplayName("should compute and store checksum for each transaction")
		void shouldComputeAndStoreChecksumForEachTransaction() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			try (CatalogWriteAheadLog wal = createTestWal()) {
				long previousChecksum = 0;
				for (int i = 1; i <= 3; i++) {
					final TransactionWithData txData = createTestTransaction(i - 1, 100 + i * 10);
					final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());

					assertNotEquals(
						previousChecksum, reference.cumulativeChecksum(),
						"Checksum should change after each transaction"
					);
					assertNotEquals(
						0L, reference.cumulativeChecksum(),
						"Checksum should not be zero after writing data"
					);

					previousChecksum = reference.cumulativeChecksum();
				}
			}

			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		@Test
		@DisplayName("should include checksum in LogFileRecordReference")
		void shouldIncludeChecksumInReference() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			try (CatalogWriteAheadLog wal = createTestWal()) {
				final TransactionWithData txData = createTestTransaction(0, 100);
				final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());

				assertEquals(0, reference.fileIndex(), "File index should be 0");
				assertNotEquals(0L, reference.cumulativeChecksum(), "Checksum should not be zero");
				assertNotNull(reference.fileLocation(), "File location should not be null");
				assertTrue(reference.fileLocation().recordLength() > 0, "Record length should be positive");
			}

			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		@Test
		@DisplayName("should handle checksum with multiple transactions")
		void shouldHandleChecksumWithMultipleTransactions() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			try (CatalogWriteAheadLog wal = createTestWal()) {
				final long[] checksums = new long[5];
				for (int i = 0; i < 5; i++) {
					final TransactionWithData txData = createTestTransaction(i, 50 + i * 25);
					final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());
					checksums[i] = reference.cumulativeChecksum();
				}

				for (int i = 1; i < checksums.length; i++) {
					assertNotEquals(
						checksums[i - 1], checksums[i],
						"Each transaction should have a different cumulative checksum"
					);
				}
			}

			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		/**
		 * Proves the stored checksum equals an independently computed CRC32C over every byte preceding it, which
		 * is exactly what the format specifies.
		 *
		 * It does **not** prove that the file is tamper-evident or that its transactions are pinned in place, and
		 * it must not be cited for either - `shouldNotDetectReorderedTransactions` below shows why. The two tests
		 * are deliberately adjacent: this one is the reason the misreading is tempting, that one is the correction.
		 */
		@Test
		@DisplayName("should write correct cumulative CRC32C checksum to WAL file")
		void shouldWriteCorrectCumulativeCrc32ChecksumToWalFile() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final Path walPath = CatalogWriteAheadLogTest.this.walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));

			final long reportedChecksum;
			final long recordLength;
			try (CatalogWriteAheadLog wal = createTestWal()) {
				final TransactionWithData txData = createTestTransaction(0, 100);
				final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());
				reportedChecksum = reference.cumulativeChecksum();
				recordLength = reference.fileLocation().recordLength();
			}

			try (final RandomAccessFile raf = new RandomAccessFile(walPath.toFile(), "r")) {
				final long fileSize = raf.length();

				raf.seek(fileSize - 8);
				final byte[] checksumBytes = new byte[8];
				raf.readFully(checksumBytes);
				final long storedChecksum = readLittleEndianLong(checksumBytes);

				assertEquals(
					reportedChecksum, storedChecksum,
					"Stored checksum should match reported (fileSize=" + fileSize + ", recordLength=" + recordLength + ")"
				);

				// Independently verify by computing CRC32C of all preceding bytes
				final int dataLength = (int) (fileSize - 8);
				raf.seek(0);
				final byte[] allDataBytes = new byte[dataLength];
				raf.readFully(allDataBytes);

				final Crc32CWrapper checksumCalculator = new Crc32CWrapper();
				checksumCalculator.withByteArray(allDataBytes);
				final long computedChecksum = checksumCalculator.getValue();

				assertEquals(
					reportedChecksum, computedChecksum,
					"Computed CRC32C of all file bytes should match reported checksum"
				);
			}

			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		/**
		 * Pins what the cumulative checksum actually detects, which is less than the chain suggests.
		 *
		 * Each stored checksum genuinely is the CRC32C of every byte preceding it - `shouldWriteCorrectCumulativeCrc32
		 * ChecksumToWalFile` verifies exactly that against an independently computed CRC. The catch is that this
		 * coverage includes the previous stored checksums, and `CRC(M ‖ CRC(M))` is the CRC residue: a constant,
		 * whatever `M` was. The running register therefore returns to that same constant at every stored checksum, so
		 * each value ends up determined by the constant plus its own transaction's bytes and nothing earlier.
		 *
		 * What that catches: damage **inside** a transaction whose stored checksum was not also rewritten. What it
		 * cannot catch is below - whole transactions exchanged, duplicated, or spliced in from another file, since
		 * each carries a checksum that verifies from the same constant wherever it is placed.
		 *
		 * **That gap is closed elsewhere, not here.** Every transaction carries the catalog version it produces, and
		 * trunk incorporation asserts each one is exactly the next expected version
		 * ({@link io.evitadb.core.transaction.TransactionManager}, "Unexpected catalog version!"). Exchanged,
		 * duplicated, dropped and cross-file-spliced transactions all break that sequence and are rejected loudly.
		 * So this test pins where the *checksum's* reach ends, not a hole in the engine - and the reason it asserts
		 * acceptance rather than rejection is that the WAL layer is not the layer that says no.
		 */
		@Test
		@DisplayName("should not detect two whole transactions exchanged - the chain resets at every checksum")
		void shouldNotDetectReorderedTransactions() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final Path walPath = CatalogWriteAheadLogTest.this.walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));

			// three transactions with identical payload sizes, so each occupies exactly the same number of bytes and
			// two of them can be exchanged without disturbing a single length prefix
			try (CatalogWriteAheadLog wal = createTestWal()) {
				for (int i = 0; i < 3; i++) {
					final TransactionWithData txData = createTestTransaction(i, 200);
					wal.append(txData.mutation(), txData.data());
				}
			}

			final byte[] original = Files.readAllBytes(walPath);
			final int header = AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
			final int blockLength = (original.length - header) / 3;
			assertEquals(
				header + blockLength * 3, original.length,
				"Precondition: the three transactions must be equally long for the exchange to be byte-neutral."
			);

			// exchange the first two transactions, each carried over whole - its length prefix, its records and its
			// own trailing cumulative checksum
			final byte[] tampered = original.clone();
			System.arraycopy(original, header + blockLength, tampered, header, blockLength);
			System.arraycopy(original, header, tampered, header + blockLength, blockLength);
			Files.write(walPath, tampered);

			// reopening runs `checkAndTruncate`, which verifies every transaction's cumulative checksum in turn
			try (CatalogWriteAheadLog ignored = createTestWal(
				0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)), 1_048_576L, 10,
				NO_HISTORY_HORIZON_ADVANCE
			)) {
				// nothing to do - construction is what scans the file
			}

			assertFalse(
				Files.exists(CatalogWriteAheadLogTest.this.walDirectory.resolve("_damaged_wal.bck")),
				"The swap is currently accepted, so no damaged-file backup may be produced - a backup here means " +
					"the chain started detecting reordering and this test is now the one that is out of date."
			);
			assertEquals(
				original.length, walPath.toFile().length(),
				"The swap is currently accepted, so nothing may be truncated off the file."
			);

			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		@Test
		@DisplayName("should write correct WAL tail with cumulative checksum on rotation")
		void shouldWriteCorrectWalTailWithCumulativeChecksumOnRotation() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final long walFileSizeLimit = 4096L;
			final Path firstWalFilePath = CatalogWriteAheadLogTest.this.walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFilePath = CatalogWriteAheadLogTest.this.walDirectory.resolve(getWalFileName(TEST_CATALOG, 1));

			long firstCatalogVersionInFile0 = -1;
			long lastCatalogVersionBeforeRotation = -1;

			try (CatalogWriteAheadLog wal = createTestWalWithCustomSize(walFileSizeLimit)) {
				int transactionVersion = 1;

				while (!Files.exists(secondWalFilePath)) {
					final TransactionWithData txData = createTestTransaction(transactionVersion - 1, 200);
					wal.append(txData.mutation(), txData.data());

					if (firstCatalogVersionInFile0 == -1) {
						firstCatalogVersionInFile0 = transactionVersion;
					}
					lastCatalogVersionBeforeRotation = transactionVersion;
					transactionVersion++;

					if (transactionVersion > 100) {
						throw new AssertionError("WAL rotation did not occur within expected number of transactions");
					}
				}

				lastCatalogVersionBeforeRotation = transactionVersion - 2;
			}

			assertTrue(Files.exists(firstWalFilePath), "First WAL file should exist after rotation");

			try (RandomAccessFile raf = new RandomAccessFile(firstWalFilePath.toFile(), "r")) {
				final long fileSize = raf.length();

				final int walTailLength = 24;
				assertTrue(fileSize > walTailLength, "WAL file should be larger than tail length");

				raf.seek(fileSize - walTailLength);
				final byte[] tailBytes = new byte[walTailLength];
				raf.readFully(tailBytes);

				final byte[] firstCvBytes = new byte[8];
				System.arraycopy(tailBytes, 0, firstCvBytes, 0, 8);
				final long storedFirstCv = readLittleEndianLong(firstCvBytes);

				final byte[] lastCvBytes = new byte[8];
				System.arraycopy(tailBytes, 8, lastCvBytes, 0, 8);
				final long storedLastCv = readLittleEndianLong(lastCvBytes);

				final byte[] checksumBytesFromTail = new byte[8];
				System.arraycopy(tailBytes, 16, checksumBytesFromTail, 0, 8);
				final long storedChecksum = readLittleEndianLong(checksumBytesFromTail);

				assertEquals(
					firstCatalogVersionInFile0, storedFirstCv,
					"Stored firstCv should match first transaction version written to file 0"
				);
				assertEquals(
					lastCatalogVersionBeforeRotation, storedLastCv,
					"Stored lastCv should match last transaction version before rotation"
				);

				// Independently verify checksum
				raf.seek(0);
				final byte[] initialChecksumBytes = new byte[8];
				raf.readFully(initialChecksumBytes);
				final long initialChecksum = readLittleEndianLong(initialChecksumBytes);

				final int dataLengthForChecksum = (int) (fileSize - 8);
				final byte[] transactionDataBytes = new byte[dataLengthForChecksum];
				raf.seek(0);
				raf.readFully(transactionDataBytes);

				final Crc32CWrapper checksumCalculator = new Crc32CWrapper(initialChecksum);
				checksumCalculator.withByteArray(transactionDataBytes);
				final long computedChecksum = checksumCalculator.getValue();

				assertEquals(
					computedChecksum, storedChecksum,
					"Stored checksum should match independently computed CRC32C"
				);
			}

			// Clean directory and recreate WAL for tearDown
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}
	}

	/**
	 * Restart behaviour when the log has moved past the position a restart resumes from - either by rotating into
	 * later files, or by appending transactions the trunk never incorporated.
	 *
	 * A catalog resumes from the last **published bootstrap record**, not from the newest state it had in memory:
	 * `DefaultCatalogPersistenceService#close` deliberately leaves that pointer at the last checkpoint, "which
	 * simply means restart resumes from there and replays the rest from the WAL". Everything appended since is the
	 * tail replay consumes, and it may span several files.
	 *
	 * These tests pin the parts of that contract independently: rotation must never drop the file the reference
	 * needs (which would leave an unbridgeable gap), reopening against such a reference must work, and a
	 * transaction appended after the restart must survive the next restart intact.
	 *
	 * Note what is deliberately **not** claimed here: that appends continue a checksum chain. Each transaction's
	 * trailing checksum covers only its own bytes - the running value returns to a fixed constant after every
	 * record, so no test in this class can distinguish one append-chain seed from another. The authoritative
	 * account of what that checksum does and does not cover is on `AbstractMutationLog#checksum`.
	 */
	@Nested
	@DisplayName("Restart from a position the log has moved past")
	class RestartAfterRotation {

		@Test
		@DisplayName("should resume replay when the reference is the last transaction of a rotated file")
		void shouldResumeReplayWhenReferenceIsLastTransactionOfRotatedFile() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			// small enough that a handful of 200-byte transactions rotate the file more than once
			final long walFileSizeLimit = 1_000L;

			LogFileRecordReference lastInFirstFile = null;
			long lastVersionInFirstFile = -1L;
			try (CatalogWriteAheadLog wal = createTestWal(
				0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)), walFileSizeLimit, 10,
				NO_HISTORY_HORIZON_ADVANCE
			)) {
				for (int version = 1; version <= 8; version++) {
					final TransactionWithData txData = createTestTransaction(version - 1, 200);
					final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());
					if (reference.fileIndex() == 0) {
						lastInFirstFile = reference;
						lastVersionInFirstFile = version;
					}
				}
			}
			final LogFileRecordReference processedReference = Objects.requireNonNull(lastInFirstFile);
			assertTrue(
				CatalogWriteAheadLogTest.this.walDirectory.resolve(getWalFileName(TEST_CATALOG, 1)).toFile().exists(),
				"Precondition: rotation must have produced a second WAL file."
			);

			// the checkpoint landed exactly on the rotation boundary: everything in file 0 is processed and the
			// remainder lives in file 1. Replay must cross that boundary rather than read into the finalized tail
			try (CatalogWriteAheadLog reopened = createTestWal(
				lastVersionInFirstFile, processedReference, walFileSizeLimit, 10,
				NO_HISTORY_HORIZON_ADVANCE
			)) {
				assertEquals(
					lastVersionInFirstFile + 1,
					reopened.getFirstNonProcessedTransaction(processedReference)
						.orElseThrow(() -> new AssertionError("Replay found nothing after the reference!"))
						.transactionMutation()
						.getVersion(),
					"replay must continue into the next WAL file when the reference ends the previous one"
				);
			}
		}

		@Test
		@DisplayName("should resume replay and keep appending when the reference lags inside the active file")
		void shouldResumeReplayAndAppendWhenReferenceLagsInsideActiveFile() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final Path walFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 0));
			final long walFileSizeLimit = 1_048_576L;

			// four transactions land in one file, but only the second was ever incorporated - which is what a
			// crash leaves behind whenever appends outran the trunk rounds processing them
			LogFileRecordReference afterSecond = null;
			LogFileRecordReference afterFourth = null;
			try (CatalogWriteAheadLog wal = createTestWal(
				0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)), walFileSizeLimit, 10,
				NO_HISTORY_HORIZON_ADVANCE
			)) {
				for (int version = 1; version <= 4; version++) {
					final TransactionWithData txData = createTestTransaction(version - 1, 200);
					final LogFileRecordReference reference = wal.append(txData.mutation(), txData.data());
					if (version == 2) {
						afterSecond = reference;
					} else if (version == 4) {
						afterFourth = reference;
					}
				}
			}
			final LogFileRecordReference processedReference = Objects.requireNonNull(afterSecond);
			final LogFileRecordReference lastAppendedReference = Objects.requireNonNull(afterFourth);

			// the restart resumes from transaction 2; transactions 3 and 4 are the tail replay consumes
			final LogFileRecordReference postRestartReference;
			try (CatalogWriteAheadLog reopened = createTestWal(
				2L, processedReference, walFileSizeLimit, 10, NO_HISTORY_HORIZON_ADVANCE
			)) {
				assertEquals(
					3L,
					reopened.getFirstNonProcessedTransaction(processedReference)
						.orElseThrow(() -> new AssertionError("Replay found nothing after the reference!"))
						.transactionMutation()
						.getVersion(),
					"replay must resume at the first transaction the trunk never incorporated"
				);

				final TransactionWithData txData = createTestTransaction(4, 200);
				postRestartReference = reopened.append(txData.mutation(), txData.data());
			}
			final long walFileLengthAfterRestart = walFile.toFile().length();

			// A third open is what would discover a transaction 5 the reopen wrote wrongly - a scan rejects the
			// file outright, or quietly truncates the offending transaction back off it. Both assertions below
			// are therefore needed: either outcome alone would let the other pass unnoticed. This covers the
			// reopen path where `checkAndTruncate` mints a corrected reference and the constructor adopts it,
			// which no other test in this class exercises.
			try (CatalogWriteAheadLog reopenedAgain = createTestWal(
				5L, postRestartReference, walFileSizeLimit, 10, NO_HISTORY_HORIZON_ADVANCE
			)) {
				assertEquals(
					5L,
					reopenedAgain.getFirstNonProcessedTransaction(lastAppendedReference)
						.orElseThrow(() -> new AssertionError("The transaction appended after the restart is gone!"))
						.transactionMutation()
						.getVersion(),
					"the transaction appended after the restart must still be readable"
				);
			}
			assertEquals(
				walFileLengthAfterRestart, walFile.toFile().length(),
				"reopening must not truncate the transaction appended after the restart - a shorter file means " +
					"the scan rejected it and silently repaired the file"
			);

			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		@Test
		@DisplayName("should keep the WAL file holding the first non-processed transaction")
		void shouldKeepWalFileHoldingFirstNonProcessedTransaction() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final Path firstWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path fourthWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 3));

			// only two files are kept, so rotation queues files 0 and 1 for removal - but the queue is
			// version-gated, and version 4 (still unprocessed) lives in file 0
			final CatalogWriteAheadLog wal = createTestWal(
				0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)), 4_096L, 2,
				NO_HISTORY_HORIZON_ADVANCE
			);
			try {
				appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				assertTrue(
					wal.getFirstVersionOf(1) > 4L,
					"test setup: version 4 must still live in file 0 for this assertion to mean anything"
				);

				wal.walProcessedUntil(3L);
			} finally {
				// close() runs the purge (AbstractMutationLog#close), so the assertions come after it
				wal.close();
			}

			assertTrue(
				Files.exists(firstWalFile),
				"file 0 holds version 4, the first non-processed transaction - purging it would leave a gap " +
					"that replay after a restart could never bridge"
			);

			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		@Test
		@DisplayName("should purge rotated WAL files once every transaction in them is processed")
		void shouldPurgeWalFilesOnceEveryTransactionInThemIsProcessed() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final Path firstWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 1));
			final Path fourthWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 3));

			// the calibration of the test above: with the same rotation and the same kept-count, the two queued
			// files DO disappear once nothing unprocessed is left in them. Without this, that test would pass
			// just as happily if the purge never ran at all.
			final CatalogWriteAheadLog wal = createTestWal(
				0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)), 4_096L, 2,
				NO_HISTORY_HORIZON_ADVANCE
			);
			try {
				appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				// every version below the first one in file 2 is contained in files 0 and 1
				wal.walProcessedUntil(wal.getFirstVersionOf(2));
			} finally {
				wal.close();
			}

			assertFalse(Files.exists(firstWalFile), "file 0 is fully processed and must be purged");
			assertFalse(Files.exists(secondWalFile), "file 1 is fully processed and must be purged");

			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}

		/** The append position is relative to the file that actually received the transaction. */
		@Test
		@DisplayName("An append that rotates the log returns its position in the new file")
		void shouldReturnPositionInNewFileWhenAppendRotatesLog() throws IOException {
			final CatalogWriteAheadLogTest outer = CatalogWriteAheadLogTest.this;
			outer.tested.close();
			final long rotationLimit = Files.size(outer.walFilePath);
			outer.tested = createTestWalWithCustomSize(rotationLimit);
			final TransactionWithData transaction = createTestTransaction(outer.txSizes.length, 100);
			final LogFileRecordReference reference = outer.tested.append(transaction.mutation(), transaction.data());

			assertEquals(1, reference.fileIndex());
			assertEquals(AbstractMutationLog.CUMULATIVE_CRC32_SIZE, reference.fileLocation().startingPosition());
			assertEquals(Files.size(outer.tested.getWalFilePath()), reference.fileLocation().endPosition());
		}

		/**
		 * Verifies that a processed version reported after the log closed is accepted, deletes no file inline and
		 * submits no removal to the scheduler. Files 0 and 1 are queued but not yet due when the log closes, so they
		 * survive its final removal pass and stay queued. The version that makes them due arrives only afterwards, the
		 * way a catalog publication still in flight while the catalog closes reports it. The scheduler is a mock that
		 * runs nothing, so the existence checks catch only a deletion made inside the call itself; the check that the
		 * call left the scheduler untouched catches a removal submitted to run later.
		 *
		 * @throws IOException if fixture setup or closing the log fails
		 */
		@Test
		@DisplayName("should accept a processed version after close without deleting or submitting a removal")
		void shouldDeleteNoWalFileWhenProcessedVersionArrivesAfterClose() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("processed-after-close")
			);
			final Path firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 1));
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));
			final Scheduler scheduler = Mockito.mock(Scheduler.class);
			final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 2, NO_HISTORY_HORIZON_ADVANCE, scheduler
			);
			final long firstVersionOfThirdFile;
			// the processed version is still 0 at close, so the final removal pass finds neither queued file due
			try (wal) {
				appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				// each removal is due at its file's last version plus one, so this version makes files 0 and 1 due
				firstVersionOfThirdFile = wal.getFirstVersionOf(2);
			}
			assertTrue(Files.exists(firstWalFile), "test setup: file 0 must survive close while it is not due");
			assertTrue(Files.exists(secondWalFile), "test setup: file 1 must survive close while it is not due");
			// rotation submitted the remover through this mock, so it is the scheduler the log submits to
			Mockito.verify(scheduler, Mockito.atLeastOnce())
				.schedule(Mockito.any(Runnable.class), Mockito.anyLong(), Mockito.any(TimeUnit.class));
			Mockito.clearInvocations(scheduler);

			assertDoesNotThrow(
				() -> wal.walProcessedUntil(firstVersionOfThirdFile),
				"A processed version reported after close must be accepted"
			);
			assertAll(
				() -> assertTrue(Files.exists(firstWalFile), "A closed log deleted file 0"),
				() -> assertTrue(Files.exists(secondWalFile), "A closed log deleted file 1"),
				() -> Mockito.verifyNoInteractions(scheduler)
			);
		}

		/**
		 * Verifies that a closed log refuses to open a committed-mutation stream in either direction with
		 * {@link InstanceTerminatedException}, which is what a change-capture catch-up that passed its activity check
		 * before the catalog closed must receive. The refusal must also come before the stream acquires anything: the
		 * caller gets no stream to close, so a Kryo taken before the refusal never returns to the pool.
		 *
		 * @throws IOException if fixture setup or closing the log fails
		 */
		@Test
		@DisplayName("should refuse to open a committed-mutation stream once the log is closed")
		void shouldRefuseCommittedMutationStreamWhenLogIsClosed() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("stream-after-close")
			);
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));
			final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 2, NO_HISTORY_HORIZON_ADVANCE
			);
			final RotatedWal rotated;
			try (wal) {
				rotated = appendUntilWalFileAppears(wal, fourthWalFile, 3L);
			}
			// prime the pool so a leaked Kryo shows as one free instance fewer, which a zero baseline cannot show
			final Pool<Kryo> pool = CatalogWriteAheadLogTest.this.catalogKryoPool;
			pool.free(pool.obtain());
			final int freeKryoBeforeRefusal = pool.getFree();
			assertTrue(freeKryoBeforeRefusal > 0, "test setup: the pool must hold a free Kryo for a leak to show");

			assertAll(
				() -> assertThrows(
					InstanceTerminatedException.class,
					() -> wal.getCommittedMutationStream(1L),
					"A closed log must refuse a forward stream"
				),
				() -> assertThrows(
					InstanceTerminatedException.class,
					() -> wal.getCommittedLiveMutationStream(1L, 3L, VersionSource.INTERNAL),
					"A closed log must refuse a live forward stream"
				),
				() -> assertThrows(
					InstanceTerminatedException.class,
					() -> wal.getCommittedReversedMutationStream(rotated.lastVersion()),
					"A closed log must refuse a reverse stream"
				)
			);
			assertEquals(
				freeKryoBeforeRefusal, pool.getFree(),
				"A refused read kept a Kryo from the pool: the refusal must come before the stream acquires one"
			);
		}

		/**
		 * Verifies that later rotations leave a queued file to the version-gated remover.
		 */
		@Test
		@DisplayName("should keep a queued WAL file until its transactions are processed even after another rotation")
		void shouldKeepQueuedWalFileWhenLogRotatesAgain() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("queued-removal")
			);
			final Path firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path thirdWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 2));
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));

			try (final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 2, NO_HISTORY_HORIZON_ADVANCE
			)) {
				final RotatedWal rotated = appendUntilWalFileAppears(wal, thirdWalFile, 3L);
				final long firstVersionInSecondFile = wal.getFirstVersionOf(1);
				// File 0 is queued. Make a repeated tail read see a stub and take the orphan deletion path.
				Files.write(firstWalFile, new byte[8]);

				for (long version = rotated.lastVersion() + 1; version <= rotated.lastVersion() + 500; version++) {
					final TransactionWithData txData = createTestTransaction((int) (version - 1), 200);
					wal.append(txData.mutation(), txData.data());
					if (Files.exists(fourthWalFile)) {
						break;
					}
				}
				assertTrue(Files.exists(fourthWalFile), "The log must rotate again after file 0 is queued");
				assertTrue(Files.exists(firstWalFile), "File 0 must stay on disk until its transactions are processed");

				wal.walProcessedUntil(firstVersionInSecondFile);
			}

			assertFalse(Files.exists(firstWalFile), "The queued removal must purge file 0 once it is fully processed");
		}

		/**
		 * Verifies that the WAL can reopen when both removal passes fail to delete the oldest file.
		 *
		 * @throws IOException if fixture setup or cleanup fails
		 */
		@Test
		@DisplayName("should reopen the log after the removal of its oldest rotated file failed")
		void shouldReopenWalWhenRemovalOfOldestRotatedFileFails() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("failed-oldest-removal")
			);
			final Path firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 1));
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));
			final RotatedWal rotated;
			try (final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 2, NO_HISTORY_HORIZON_ADVANCE
			)) {
				rotated = appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				// The first version of file 2 makes files 0 and 1 due.
				wal.walProcessedUntil(wal.getFirstVersionOf(2));
				blockWalFileDeletion(firstWalFile);
				wal.removeWalFiles();
				// Closing the log runs a second pass while file 0's deletion is still blocked.
			} finally {
				restoreBlockedWalFile(firstWalFile);
			}

			assertAll(
				() -> assertDoesNotThrow(() -> {
					try (final CatalogWriteAheadLog reopened = createTestWal(
						walDirectory, 3L, rotated.capturedReference(), 4_096L, 2, NO_HISTORY_HORIZON_ADVANCE
					)) {
						assertNotNull(reopened);
					}
				}, "The log must reopen after the removal of its oldest rotated file failed"),
				() -> assertTrue(Files.exists(secondWalFile), "File 1 must survive both removal passes")
			);
		}

		/**
		 * A due file can be gone before the remover gets to it - an operator short of disk space deletes the oldest
		 * log files by hand. The files behind it are due all the same, so the retention must go on with them.
		 *
		 * @throws IOException if fixture setup fails
		 */
		@Test
		@DisplayName("should remove the following due WAL files when the oldest one was already deleted by hand")
		void shouldRemoveFollowingWalFilesWhenOldestOneIsAlreadyGone() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("oldest-already-gone")
			);
			final Path firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 1));
			final Path thirdWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 2));
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));
			final AtomicLong historyHorizon = new AtomicLong(-1L);

			try (final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 2, historyHorizon::set
			)) {
				appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				final long firstVersionInThirdFile = wal.getFirstVersionOf(2);
				Files.delete(firstWalFile);

				wal.walProcessedUntil(firstVersionInThirdFile);
				wal.removeWalFiles();

				assertFalse(
					Files.exists(secondWalFile),
					"File 1 is due as well. Keeping it because file 0 is missing stops the retention for good and " +
						"the log grows until the disk is full."
				);
				assertTrue(Files.exists(thirdWalFile), "File 2 is one of the two files to keep.");
				assertEquals(
					firstVersionInThirdFile, historyHorizon.get(),
					"History older than the oldest file left cannot be replayed any more and has to be given up."
				);
			}
		}

		/**
		 * Verifies that a remover already running when the WAL closes cannot delete files or advance the history
		 * horizon after close returns. Files 0 and 1 are due, and a non-empty directory at file 1's path makes the
		 * final synchronous pass delete file 0 and fail at file 1. The test restores file 1 before releasing the
		 * parked remover.
		 *
		 * @throws Exception if fixture setup or a bounded wait fails
		 */
		@Test
		@DisplayName("should leave WAL files and the history horizon alone after the log closes")
		void shouldLeaveWalFilesAndHistoryHorizonAloneWhenRemoverResumesAfterClose() throws Exception {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("removal-after-close")
			);
			final Path firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 1));
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));
			final AtomicInteger historyHorizonAdvances = new AtomicInteger();
			final GatedScheduledExecutor executor = new GatedScheduledExecutor();
			try {
				try {
					try (final CatalogWriteAheadLog wal = createTestWal(
						walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
						4_096L, 2, ignored -> historyHorizonAdvances.incrementAndGet(), new Scheduler(executor)
					)) {
						appendUntilWalFileAppears(wal, fourthWalFile, 3L);
						// With setup delays disabled, a barrier on the single worker drains rotation's remover runs.
						// A run still executing when rotation last scheduled the remover enqueues one more behind
						// the barrier, so the barrier repeats until the worker finds the queue empty while running it.
						boolean drained = false;
						for (int attempt = 0; attempt < 10 && !drained; attempt++) {
							drained = executor.submit(() -> executor.getQueue().isEmpty()).get(30, TimeUnit.SECONDS);
						}
						assertTrue(drained, "Earlier remover runs must be drained before arming");
						executor.armed = true;
						// Each removal is due at its file's last version plus one, so the first version of file 2
						// makes files 0 and 1 due.
						wal.walProcessedUntil(wal.getFirstVersionOf(2));
						assertTrue(executor.started.await(30, TimeUnit.SECONDS), "The due WAL remover must start");
						assertTrue(Files.exists(firstWalFile), "File 0 must be queued and still exist before close");
						assertTrue(Files.exists(secondWalFile), "File 1 must be queued and still exist before close");
						// Close's own removal pass must fail at file 1.
						blockWalFileDeletion(secondWalFile);
					}
					assertFalse(Files.exists(firstWalFile), "Close's final removal pass must delete file 0");
					assertTrue(Files.isDirectory(secondWalFile), "Close must fail to delete the directory at file 1");
				} finally {
					restoreBlockedWalFile(secondWalFile);
				}

				final int advancesAtClose = historyHorizonAdvances.get();
				executor.gate.countDown();
				assertTrue(executor.finished.await(30, TimeUnit.SECONDS), "The late WAL remover wrapper must finish");
				assertNull(executor.commandFailure.get(), "The late WAL remover must not throw");
				assertTrue(executor.commandCompleted.get(), "The late WAL remover command must complete");
				assertAll(
					() -> assertTrue(Files.exists(secondWalFile), "File 1 was deleted after close returned"),
					() -> assertEquals(
						advancesAtClose, historyHorizonAdvances.get(),
						"The history horizon advanced after close returned"
					)
				);
			} finally {
				executor.shutdownNow();
				assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS), "The WAL remover executor must stop");
			}
		}

		/**
		 * Verifies that closing the WAL a second time runs no removal pass: a due file the first close failed to
		 * delete survives the second close, and the history horizon does not move again.
		 *
		 * @throws IOException if fixture setup or closing the log fails
		 */
		@Test
		@DisplayName("should run no removal pass when the log is closed a second time")
		void shouldNotRunRemovalPassWhenLogIsClosedTwice() throws IOException {
			final Path walDirectory = Files.createDirectory(
				CatalogWriteAheadLogTest.this.walDirectory.resolve("repeated-close")
			);
			final Path firstWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path secondWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 1));
			final Path fourthWalFile = walDirectory.resolve(getWalFileName(TEST_CATALOG, 3));
			final AtomicInteger historyHorizonAdvances = new AtomicInteger();
			final int advancesAtFirstClose;
			try (final CatalogWriteAheadLog wal = createTestWal(
				walDirectory, 0L, new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				4_096L, 2, ignored -> historyHorizonAdvances.incrementAndGet()
			)) {
				appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				// Files 0 and 1 are queued, and the first version of file 2 makes both due.
				wal.walProcessedUntil(wal.getFirstVersionOf(2));
				try {
					blockWalFileDeletion(secondWalFile);
					wal.close();
					assertFalse(Files.exists(firstWalFile), "The first close's removal pass must delete file 0");
					assertTrue(Files.isDirectory(secondWalFile), "The first close must fail to delete file 1");
				} finally {
					restoreBlockedWalFile(secondWalFile);
				}
				advancesAtFirstClose = historyHorizonAdvances.get();
				// Leaving the block closes the log a second time, with file 1 deletable again.
			}

			assertAll(
				() -> assertTrue(Files.exists(secondWalFile), "The second close deleted file 1"),
				() -> assertEquals(
					advancesAtFirstClose, historyHorizonAdvances.get(),
					"The second close advanced the history horizon"
				)
			);
		}

		@Test
		@DisplayName("should reopen against a reference that sits several rotations back")
		void shouldReopenAgainstReferenceSeveralRotationsBack() throws IOException {
			CatalogWriteAheadLogTest.this.tested.close();
			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();

			final Path firstWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 0));
			final Path fourthWalFile = CatalogWriteAheadLogTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, 3));

			final LogFileRecordReference checkpointedReference;
			final long lastWrittenVersion;
			final long firstWalFileLengthBeforeRestart;

			// nothing is purged here - the point is the reference's distance from the newest file, not its absence
			try (CatalogWriteAheadLog wal = createTestWalWithCustomSize(4_096L)) {
				final RotatedWal rotated = appendUntilWalFileAppears(wal, fourthWalFile, 3L);
				checkpointedReference = rotated.capturedReference();
				lastWrittenVersion = rotated.lastVersion();
			}
			firstWalFileLengthBeforeRestart = firstWalFile.toFile().length();

			// this is what a restart does: open against the reference the last checkpoint left behind
			final LogFileRecordReference postRestartReference;
			try (CatalogWriteAheadLog reopened = createTestWal(
				3L, checkpointedReference, 4_096L, 10, NO_HISTORY_HORIZON_ADVANCE
			)) {
				assertEquals(
					4L,
					reopened.getFirstNonProcessedTransaction(checkpointedReference)
						.orElseThrow(() -> new AssertionError("Replay found nothing after the reference!"))
						.transactionMutation()
						.getVersion(),
					"replay must resume at the transaction right after the checkpointed one"
				);

				final TransactionWithData txData = createTestTransaction((int) lastWrittenVersion, 200);
				postRestartReference = reopened.append(txData.mutation(), txData.data());
			}

			assertEquals(
				firstWalFileLengthBeforeRestart, firstWalFile.toFile().length(),
				"a restart must not truncate or append to an already rotated-away WAL file - appends belong in " +
					"the newest file, and file 0's tail record is not a partially written transaction"
			);
			assertEquals(
				3, postRestartReference.fileIndex(),
				"the post-restart append belongs in the newest WAL file, not in the one the reference points at"
			);

			// Opening a third time is what proves the APPEND chain was seeded correctly: the scan recomputes each
			// transaction's cumulative checksum from the file's stored seed and rejects the file when one does not
			// match. A restart that continued the reference's chain instead of the active file's would write a
			// transaction whose checksum is wrong, and this is the open that finds it.
			try (CatalogWriteAheadLog reopenedAgain = createTestWal(
				lastWrittenVersion + 1, postRestartReference, 4_096L, 10, NO_HISTORY_HORIZON_ADVANCE
			)) {
				assertTrue(
					reopenedAgain.getFirstNonProcessedTransaction(postRestartReference).isEmpty(),
					"nothing follows the transaction appended after the restart"
				);
			}

			cleanTestSubDirectory(CatalogWriteAheadLogTest.class.getSimpleName());
			CatalogWriteAheadLogTest.this.walDirectory.toFile().mkdirs();
			CatalogWriteAheadLogTest.this.tested = createTestWal();
		}
	}

	/**
	 * Functional interface for operations that can throw IOException.
	 */
	@FunctionalInterface
	private interface IOFunction<T, R> {
		R apply(T t) throws IOException;
	}

	/**
	 * Simple container for a transaction mutation and its associated data.
	 */
	private record TransactionWithData(
		@Nonnull TransactionMutation mutation,
		@Nonnull OffHeapWithFileBackupReference data
	) {
	}
}
