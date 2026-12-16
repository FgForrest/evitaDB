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
import io.evitadb.api.CatalogState;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.spi.store.catalog.exception.CatalogWriteAheadLastTransactionMismatchException;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.store.catalog.DefaultCatalogPersistenceService;
import io.evitadb.store.catalog.DefaultIsolatedWalService;
import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.compression.CompressionFactory;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.OffHeapWithFileBackupReference;
import io.evitadb.store.offsetIndex.io.WriteOnlyOffHeapWithFileBackupHandle;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.FileUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.stream.Stream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getWalFileName;
import static io.evitadb.store.wal.WalRetentionTestSupport.ATTRIBUTE_PAYLOAD;
import static io.evitadb.store.wal.WalRetentionTestSupport.PAYLOAD_LENGTH;
import static io.evitadb.store.wal.WalRetentionTestSupport.commitProduct;
import static io.evitadb.store.wal.WalRetentionTestSupport.defineProductCatalog;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.test.TestTags.WAL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

/**
 * The log stays in use after an append into it failed. The client whose commit failed was told so. The clients that
 * commit afterwards are told that their changes are durable, and they have to be.
 *
 * The storage settings are the default ones: checksums are computed and writes are synced.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Write-ahead log after an append that failed")
@Tag(STORAGE)
@Tag(WAL)
@Tag(TRANSACTION)
class FailedAppendTest implements EvitaTestSupport {

	/**
	 * Operations that can fail before rotation finishes.
	 */
	enum RotationFailure {
		TRAILER_WRITE,
		TRAILER_FORCE,
		NEXT_FILE_CREATION
	}

	@Nested
	@DisplayName("Running engine")
	class RunningEngine {
		private TestPaths paths;

		@BeforeEach
		void setUp() throws IOException {
			this.paths = createTestPaths(FailedAppendTest.class.getSimpleName());
			Files.createDirectories(this.paths.storage());
		}

		@AfterEach
		void tearDown() {
			cleanupTestPaths(this.paths);
		}

		/**
		 * Exercises acknowledged commits that follow a failed append, including across a rotation.
		 *
		 * @param walFileSizeBytes size of a log file: the default one, and one that three commits fill
		 */
		@ParameterizedTest(name = "log file of {0} bytes")
		@ValueSource(longs = {TransactionOptions.DEFAULT_WAL_SIZE_BYTES, 4L * PAYLOAD_LENGTH})
		@DisplayName("should keep commits acknowledged after a commit that did not fit on the disk")
		void shouldKeepAcknowledgedCommitsWhenCommitBeforeThemFailed(long walFileSizeBytes) {
			final List<Integer> acknowledgedProducts = List.of(10, 11, 12, 13);
			try (final Evita evita = startEvita(walFileSizeBytes)) {
				defineProductCatalog(evita);
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);

				// the disk is full for a moment: the record describing the transaction and a part of its content fit
				final FailingWalFileChannel channel = FailingWalFileChannel.install(getCatalogWal(evita));
				channel.failWritesAfter(1_000L);
				assertThrows(
					UnexpectedIOException.class, () -> commitProduct(evita, 2, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE)
				);
				channel.allowWrites();

				for (final int primaryKey : acknowledgedProducts) {
					commitProduct(evita, primaryKey, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
				}
			}

			final Evita restarted = assertDoesNotThrow(
				() -> startEvita(walFileSizeBytes), "All commits were acknowledged, and the catalog does not open."
			);
			try (restarted) {
				assertEquals(CatalogState.ALIVE, restarted.getCatalogState(TEST_CATALOG).orElseThrow());
				final List<Integer> productsFound = restarted.queryCatalog(
					TEST_CATALOG,
					session -> {
						return acknowledgedProducts.stream()
							.filter(primaryKey -> session.getEntity(Entities.PRODUCT, primaryKey).isPresent())
							.toList();
					}
				);
				assertEquals(
					acknowledgedProducts, productsFound,
					"The catalog opened without commits it had acknowledged as persisted."
				);
			}
		}

		/**
		 * Exercises a refused rotation and retries the same version through the commit pipeline.
		 *
		 * @param failure the operation to fail
		 */
		@ParameterizedTest
		@EnumSource(RotationFailure.class)
		@DisplayName("should retry rotation after a refused commit and retain acknowledged commits across restart")
		void shouldRetryRotationWhenItFailed(@Nonnull RotationFailure failure) throws IOException {
			final long walFileSizeBytes = 2L * PAYLOAD_LENGTH;
			try (final Evita evita = startEvita(walFileSizeBytes)) {
				defineProductCatalog(evita);
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				final CatalogWriteAheadLog wal = getCatalogWal(evita);
				final Path currentFile = wal.getWalFilePath();
				final byte[] before = Files.readAllBytes(currentFile);
				final String nextFileName = getWalFileName(TEST_CATALOG, wal.getWalFileIndex() + 1);
				final Path nextFile = currentFile.resolveSibling(nextFileName);
				final FailingWalFileChannel channel = FailingWalFileChannel.install(wal);
				switch (failure) {
					case TRAILER_WRITE -> channel.failWritesAfter(7);
					case TRAILER_FORCE -> channel.failNextForce();
					case NEXT_FILE_CREATION -> Files.write(nextFile, new byte[32]);
				}
				try {
					assertThrows(
						UnexpectedIOException.class,
						() -> commitProduct(evita, 2, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE)
					);
				} finally {
					channel.allowWrites();
					if (failure == RotationFailure.NEXT_FILE_CREATION) {
						Files.delete(nextFile);
					}
				}
				assertArrayEquals(before, Files.readAllBytes(currentFile));
				commitProduct(evita, 3, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE);
				assertTrue(Files.exists(nextFile));
			}
			try (final Evita evita = startEvita(walFileSizeBytes)) {
				assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
				final List<Integer> found = evita.queryCatalog(
					TEST_CATALOG,
					session -> {
						return List.of(1, 2, 3).stream()
							.filter(pk -> session.getEntity(Entities.PRODUCT, pk).isPresent())
							.toList();
					}
				);
				assertEquals(List.of(1, 3), found);
			}
		}

		/**
		 * Refuses a commit that would normally rotate a WAL whose failed append could not be removed.
		 *
		 * @throws IOException if the current WAL size cannot be read
		 */
		@Test
		@DisplayName("should report a WAL write error when a closed WAL would otherwise rotate")
		void shouldRefuseRotatingCommitWhenAnIncompleteAppendCouldNotBeRemoved() throws IOException {
			final long walFileSizeBytes = 2L * PAYLOAD_LENGTH;
			try (final Evita evita = startEvita(walFileSizeBytes)) {
				defineProductCatalog(evita);
				commitProduct(evita, 1, CommitBehavior.WAIT_FOR_CHANGES_VISIBLE);
				final CatalogWriteAheadLog wal = getCatalogWal(evita);
				assertTrue(
					Files.size(wal.getWalFilePath()) + PAYLOAD_LENGTH > walFileSizeBytes,
					"The following product commit must exceed the rotation threshold."
				);
				final FailingWalFileChannel channel = FailingWalFileChannel.install(wal);
				channel.setTruncateFails(true);
				channel.failWritesAfter(7);
				assertThrows(
					UnexpectedIOException.class,
					() -> evita.updateCatalog(
						TEST_CATALOG,
						session -> {
							session.upsertEntity(
								session.createNewEntity(Entities.PRODUCT, 2).setAttribute(ATTRIBUTE_PAYLOAD, "x")
							);
						},
						CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
					)
				);
				channel.allowWrites();
				assertThrows(
					UnexpectedIOException.class, () -> commitProduct(evita, 3, CommitBehavior.WAIT_FOR_WAL_PERSISTENCE)
				);
			}
		}

		@Nonnull
		private CatalogWriteAheadLog getCatalogWal(@Nonnull Evita evita) {
			final CatalogPersistenceService<?, ?, ?> persistenceService =
				((Catalog) evita.getCatalogInstanceOrThrowException(TEST_CATALOG)).getPersistenceService();
			return ((DefaultCatalogPersistenceService) persistenceService).getCatalogWal();
		}

		@Nonnull
		private Evita startEvita(long walFileSizeBytes) {
			final Evita evita = new Evita(
				newTestEvitaConfigurationBuilder(this.paths)
					.transaction(TransactionOptions.builder().walFileSizeBytes(walFileSizeBytes).build())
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

	/**
	 * The log on its own, through the append that is durable when it returns. The engine uses it for its own log.
	 */
	@Nested
	@DisplayName("Log on its own")
	class LogOnItsOwn {
		private final Path walDirectory = getTestDirectory().resolve(FailedAppendTest.class.getSimpleName());
		private final Pool<Kryo> kryoPool = new Pool<>(true, false, 16) {
			@Override
			protected Kryo create() {
				return KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
			}
		};
		private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
		private final Scheduler scheduler = new Scheduler(this.executor);
		private final ObservableOutputKeeper observableOutputKeeper =
			ObservableOutputKeeper._internalBuild(this.scheduler);
		private final CatalogOffHeapMemoryManager offHeapMemoryManager = new CatalogOffHeapMemoryManager(
			TEST_CATALOG, 10_000_000, 4, Crc32CChecksumFactory.INSTANCE
		);

		@BeforeEach
		void setUp() throws IOException {
			cleanTestSubDirectory(FailedAppendTest.class.getSimpleName());
			assertTrue(this.walDirectory.toFile().mkdirs());
		}

		@AfterEach
		void tearDown() throws IOException {
			this.observableOutputKeeper.close();
			this.executor.shutdownNow();
			this.offHeapMemoryManager.close();
			cleanTestSubDirectory(FailedAppendTest.class.getSimpleName());
		}

		/**
		 * An open that fails after the header is written must still sync the directory on retry.
		 */
		@Test
		@DisplayName("should sync the directory again after a failed first open")
		void shouldRetryDirectorySyncWhenTheFirstOpenFailed() throws IOException {
			final UnexpectedIOException failure = new UnexpectedIOException("Directory sync failed");
			try (final MockedStatic<FileUtils> files = mockStatic(FileUtils.class, CALLS_REAL_METHODS)) {
				files.when(() -> FileUtils.syncDirectory(this.walDirectory)).thenThrow(failure).thenCallRealMethod();
				assertSame(failure, assertThrows(UnexpectedIOException.class, this::openLog));
				try (final CatalogWriteAheadLog log = openLog()) {
					writeTransactions(log, 1);
				}
				files.verify(() -> FileUtils.syncDirectory(this.walDirectory), times(2));
			}
		}

		/**
		 * A failed directory sync must remove the successor before rolling back the predecessor's trailer.
		 */
		@Test
		@DisplayName("should restore the predecessor and permit retry when syncing the successor's directory fails")
		void shouldRetryRotationWhenSyncingDirectoryFailed() throws IOException {
			final UUID transactionId = UUID.randomUUID();
			final OffHeapWithFileBackupReference first = writeIsolatedRemoval(1L, transactionId);
			try (final CatalogWriteAheadLog log = openLog(first.getContentLength())) {
				log.append(
					new TransactionMutation(transactionId, 1L, 1, first.getContentLength(), OffsetDateTime.now()),
					first
				);
				final Path predecessor = log.getWalFilePath();
				final Path successor = predecessor.resolveSibling(getWalFileName(TEST_CATALOG, 1));
				final byte[] before = Files.readAllBytes(predecessor);
				final UnexpectedIOException failure = new UnexpectedIOException("Directory sync failed");
				try (
					final MockedStatic<FileUtils> files = mockStatic(FileUtils.class, CALLS_REAL_METHODS);
					final OffHeapWithFileBackupReference second = writeIsolatedRemoval(2L, transactionId)
				) {
					files.when(() -> FileUtils.syncDirectory(this.walDirectory))
						.thenThrow(failure).thenCallRealMethod();
					final TransactionMutation transaction = new TransactionMutation(
						transactionId, 2L, 1, second.getContentLength(), OffsetDateTime.now()
					);
					assertSame(
						failure,
						assertThrows(UnexpectedIOException.class, () -> log.append(transaction, second)).getCause()
					);
					assertFalse(Files.exists(successor));
					assertArrayEquals(before, Files.readAllBytes(predecessor));
				}
				final OffHeapWithFileBackupReference retry = writeIsolatedRemoval(2L, transactionId);
				log.append(
					new TransactionMutation(transactionId, 2L, 1, retry.getContentLength(), OffsetDateTime.now()),
					retry
				);
				assertEquals(successor, log.getWalFilePath());
				assertEquals(2L, log.getLastWrittenVersion());
			}
			try (final CatalogWriteAheadLog reopened = openLog()) {
				assertEquals(2L, reopened.getLastWrittenVersion());
			}
		}

		/**
		 * Rejects a wrong version before touching the write channel, even on an interrupted thread.
		 */
		@Test
		@DisplayName("should accept the next append after refusing a wrong version on an interrupted thread")
		void shouldKeepLogOpenWhenInterruptedAppendHasWrongVersion() throws IOException {
			try (final CatalogWriteAheadLog log = openLog()) {
				writeTransactions(log, 1);
				final UUID transactionId = UUID.randomUUID();
				try (final OffHeapWithFileBackupReference reference = writeIsolatedRemoval(7L, transactionId)) {
					final TransactionMutation transaction = new TransactionMutation(
						transactionId, 7L, 1, reference.getContentLength(), OffsetDateTime.now()
					);
					Thread.currentThread().interrupt();
					try {
						assertThrows(
							CatalogWriteAheadLastTransactionMismatchException.class,
							() -> log.append(transaction, reference)
						);
						assertTrue(Thread.currentThread().isInterrupted());
					} finally {
						Thread.interrupted();
					}
				}
				writeTransactions(log, 1);
			}
			try (
				final CatalogWriteAheadLog log = openLog();
				final Stream<CatalogBoundMutation> mutations = log.getCommittedMutationStream(1L)
			) {
				assertEquals(
					List.of(1L, 2L),
					mutations.filter(TransactionMutation.class::isInstance)
						.map(it -> ((TransactionMutation) it).getVersion()).toList()
				);
			}
		}

		/**
		 * All bytes of the transaction are in the file, but the device did not confirm them, so the client was told
		 * that the change failed. The next change takes the same version once the failed append has been removed.
		 */
		@Test
		@DisplayName("should not hold the transaction whose force failed next to the one that replaced it")
		void shouldNotKeepTransactionWhenItsForceFailed() throws IOException {
			final List<Long> expectedVersions = List.of(1L, 2L, 3L);
			final List<Integer> expectedMutationCounts = List.of(1, 1, 3);
			try (final CatalogWriteAheadLog log = openLog()) {
				writeTransactions(log, 1, 1);
				final FailingWalFileChannel channel = FailingWalFileChannel.install(log);
				channel.failNextForce();
				assertThrows(UnexpectedIOException.class, () -> writeTransactions(log, 2));
				writeTransactions(log, 3);
				try (final Stream<CatalogBoundMutation> forward =
					     log.getCommittedLiveMutationStream(1L, 3L, VersionSource.INTERNAL)) {
					assertTransactions(forward, expectedVersions, expectedMutationCounts);
				}
				try (final Stream<CatalogBoundMutation> backward = log.getCommittedReversedMutationStream(3L)) {
					assertTransactions(backward, expectedVersions.reversed(), expectedMutationCounts.reversed());
				}
			}
			try (
				final CatalogWriteAheadLog log = openLog();
				final Stream<CatalogBoundMutation> mutations = log.getCommittedLiveMutationStream(
					1L, expectedMutationCounts.size(), VersionSource.INTERNAL
				)
			) {
				assertTransactions(mutations, expectedVersions, expectedMutationCounts);
			}
		}

		/**
		 * Reads the whole stream and checks that every transaction has its expected version and mutation count.
		 *
		 * @param mutations the committed stream
		 * @param expectedVersions the transaction versions in reading order
		 * @param expectedMutationCounts the number of mutations in each transaction
		 */
		private void assertTransactions(
			@Nonnull Stream<CatalogBoundMutation> mutations,
			@Nonnull List<Long> expectedVersions,
			@Nonnull List<Integer> expectedMutationCounts
		) {
			final List<TransactionMutation> transactions = mutations
				.filter(TransactionMutation.class::isInstance).map(TransactionMutation.class::cast).toList();
			assertEquals(expectedVersions, transactions.stream().map(TransactionMutation::getVersion).toList());
			assertEquals(
				expectedMutationCounts, transactions.stream().map(TransactionMutation::getMutationCount).toList(),
				"The log holds a transaction that was refused, under a version that belongs to another one."
			);
		}

		/**
		 * When the unfinished bytes cannot be removed, nothing written behind them survives the next start.
		 *
		 * @param unchecked whether truncation throws an unchecked exception
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should refuse transactions when the unfinished bytes cannot be removed")
		void shouldRefuseTransactionsWhenUnfinishedBytesCannotBeRemoved(boolean unchecked) throws IOException {
			try (final CatalogWriteAheadLog log = openLog()) {
				writeTransactions(log, 1);
				final FailingWalFileChannel channel = FailingWalFileChannel.install(log);
				if (unchecked) {
					channel.failTruncationAtRuntime();
				} else {
					channel.setTruncateFails(true);
				}
				channel.failWritesAfter(100L);
				final UnexpectedIOException failure =
					assertThrows(UnexpectedIOException.class, () -> writeTransactions(log, 2));
				final IOException originalFailure = assertInstanceOf(IOException.class, failure.getCause());
				assertEquals("No space left on device", originalFailure.getMessage());
				final Throwable[] cleanupFailures = originalFailure.getSuppressed();
				assertEquals(1, cleanupFailures.length);
				final Class<? extends Exception> expected =
					unchecked ? UnsupportedOperationException.class : IOException.class;
				assertInstanceOf(expected, cleanupFailures[0]);
				assertFalse(channel.isOpen());
				channel.allowWrites();

				assertThrows(
					UnexpectedIOException.class, () -> writeTransactions(log, 2),
					"The log acknowledged a transaction the next start cuts off."
				);
			}
			try (final CatalogWriteAheadLog log = openLog()) {
				assertEquals(1L, log.getLastWrittenVersion());
			}
		}

		/**
		 * The first-version marker belongs to a transaction the WAL has accepted.
		 */
		@Test
		@DisplayName("should leave the first version unset when the first transaction cannot be forced")
		void shouldLeaveFirstVersionUnsetWhenFirstTransactionFails() throws IOException {
			try (final CatalogWriteAheadLog log = openLog()) {
				final FailingWalFileChannel channel = FailingWalFileChannel.install(log);
				channel.failNextForce();
				assertThrows(UnexpectedIOException.class, () -> writeTransactions(log, 1));
				assertEquals(-1L, log.getFirstVersionOfCurrentWalFile());
				writeTransactions(log, 2);
				assertEquals(1L, log.getFirstVersionOfCurrentWalFile());
			}
		}

		private void writeTransactions(@Nonnull CatalogWriteAheadLog log, int... transactionSizes) {
			CatalogWriteAheadLogIntegrationTest.writeWal(
				this.offHeapMemoryManager, transactionSizes, null, this.walDirectory.resolve("isolatedWal.tmp"),
				this.observableOutputKeeper, log
			);
		}

		@Nonnull
		private CatalogWriteAheadLog openLog() {
			return openLog(TransactionOptions.DEFAULT_WAL_SIZE_BYTES);
		}

		/**
		 * @param walFileSizeBytes the file size at which the WAL should rotate
		 * @return the active catalog WAL
		 */
		@Nonnull
		private CatalogWriteAheadLog openLog(long walFileSizeBytes) {
			return new CatalogWriteAheadLog(
				0L, TEST_CATALOG,
				new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				this.walDirectory, this.kryoPool,
				new StorageSettings(
					StorageOptions.builder().build(),
					TransactionOptions.builder().walFileSizeBytes(walFileSizeBytes).build()
				),
				this.scheduler,
				version -> {
				}
			);
		}

		/**
		 * Writes a single removal to an isolated WAL for a direct append.
		 *
		 * @param version the version of the removal
		 * @param transactionId the transaction owning the removal
		 * @return the written removal's isolated WAL reference
		 */
		@Nonnull
		private OffHeapWithFileBackupReference writeIsolatedRemoval(long version, @Nonnull UUID transactionId) {
			final DefaultIsolatedWalService isolatedWal = new DefaultIsolatedWalService(
				TEST_CATALOG, transactionId, new ConflictResolution(ConflictPolicy.NONE),
				KryoFactory.createKryo(WalKryoConfigurer.INSTANCE),
				new WriteOnlyOffHeapWithFileBackupHandle(
					this.walDirectory.resolve("refused.tmp"), StorageOptions.DEFAULT_OUTPUT_BUFFER_SIZE, false,
					this.observableOutputKeeper, this.offHeapMemoryManager, Crc32CChecksumFactory.INSTANCE,
					CompressionFactory.NO_COMPRESSION
				)
			);
			isolatedWal.write(version, new EntityRemoveMutation(Entities.PRODUCT, 1));
			return isolatedWal.getWalReference();
		}
	}
}
