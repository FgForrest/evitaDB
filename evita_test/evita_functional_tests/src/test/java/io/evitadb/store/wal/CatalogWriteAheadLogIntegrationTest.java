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

import com.carrotsearch.hppc.LongHashSet;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.util.Pool;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException.WalKind;
import io.evitadb.store.catalog.DefaultIsolatedWalService;
import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.compression.CompressionFactory;
import io.evitadb.store.compression.ZipCompressionFactory;
import io.evitadb.store.entity.serializer.SerialVersionBasedSerializer;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.model.reference.TransactionMutationWithWalFileReference;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.OffHeapWithFileBackupReference;
import io.evitadb.store.offsetIndex.io.WriteOnlyOffHeapWithFileBackupHandle;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.store.wal.AbstractMutationLog.FirstAndLastVersionsInWalFile;
import io.evitadb.store.wal.WalRotationCrashTestSupport.RotationCrash;
import io.evitadb.store.wal.data.EntityUpsertMutationSerializer;
import io.evitadb.store.wal.supplier.MutationSupplier;
import io.evitadb.store.wal.supplier.ReverseMutationSupplier;
import io.evitadb.store.wal.supplier.TransactionMutationWithLocation;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.generator.DataGenerator;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.UUIDUtil;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.WAL_FILE_SUFFIX;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getWalFileName;

import static io.evitadb.store.wal.CatalogWriteAheadLog.getFirstAndLastVersionsFromWalFile;
import static io.evitadb.store.wal.CatalogWriteAheadLog.getIndexFromWalFileName;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.test.TestTags.WAL;

/**
 * Integration tests for verifying the behavior of {@link CatalogWriteAheadLog}.
 *
 * These tests exercise the full WAL lifecycle including writing transactions with realistic
 * entity mutations, reading them back via mutation streams, and verifying correct behavior
 * across multiple WAL files.
 *
 * The tests are organized into nested classes by feature area:
 * - Transaction Read/Write Tests: verify basic WAL read/write operations and cache reuse
 * - Multi-File WAL Tests: verify WAL rotation and reading across multiple files
 * - Transaction Lookup Tests: verify finding transactions by UUID
 * - Timestamp Reporting Tests: verify correct timestamp reporting for WAL files
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@SuppressWarnings({"ResultOfMethodCallIgnored", "SameParameterValue"})
@Slf4j
@DisplayName("Catalog Write-Ahead Log Integration Tests")
@Tag(STORAGE)
@Tag(WAL)
public class CatalogWriteAheadLogIntegrationTest implements EvitaTestSupport {
	private final Path walDirectory = getTestDirectory().resolve(getClass().getSimpleName());

	/**
	 * Built with the same shape production uses - `new Pool<>(true, false, 16)`, a
	 * {@link java.util.concurrent.LinkedBlockingQueue} ({@code DefaultCatalogPersistenceService:505},
	 * {@code DefaultEnginePersistenceService:134}) - and not the `new Pool<>(false, false, 1)` the WAL tests
	 * carried before, which is a bare {@link java.util.ArrayDeque} with unsynchronized `poll()`/`offer()`.
	 *
	 * The writer and every reader draw their Kryo from this one pool ({@code AbstractMutationLog:1345},
	 * {@code AbstractMutationSupplier}'s constructor), so under the unsynchronized shape a racing obtain hands
	 * ONE Kryo to two threads - and a Kryo is not thread-safe. The garbage that follows is indistinguishable from
	 * a WAL read defect while proving nothing about one, and it cost this line of work a day of misattributed evidence.
	 * Nothing here needs the single-threaded shape, so no test gets to opt into it. The identity probe that caught
	 * the original double hand-out lives next to the only reader that can make it fire -
	 * {@code LongRunningConcurrentWalTailReadStressTest} in `evita_long_running_tests`.
	 */
	private final Pool<Kryo> catalogKryoPool = new Pool<>(true, false, 16) {
		@Override
		protected Kryo create() {
			return KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		}
	};
	private final Path isolatedWalFilePath = this.walDirectory.resolve("isolatedWal.tmp");
	private final ObservableOutputKeeper observableOutputKeeper = ObservableOutputKeeper._internalBuild(
		Mockito.mock(Scheduler.class)
	);
	private final CatalogOffHeapMemoryManager bigOffHeapMemoryManager = new CatalogOffHeapMemoryManager(
		TEST_CATALOG, 10_000_000, 4, Crc32CChecksumFactory.INSTANCE
	);
	private final MockCatalogVersionConsumer offsetConsumer = new MockCatalogVersionConsumer();
	private CatalogWriteAheadLog wal;

	/**
	 * Writes the Write-Ahead Log (WAL) using the provided off-heap memory manager.
	 *
	 * @param isolatedWalFilePath    the path to the isolated WAL file
	 * @param observableOutputKeeper the observable output keeper
	 * @param wal                    the Write-Ahead Log to write to
	 * @param offHeapMemoryManager   the off-heap memory manager to use
	 * @param transactionSizes       an array of transaction sizes
	 * @return a map of catalog versions to corresponding mutations
	 */
	@Nonnull
	public static Map<Long, List<Mutation>> writeWal(
		@Nonnull CatalogOffHeapMemoryManager offHeapMemoryManager,
		int[] transactionSizes,
		@Nullable OffsetDateTime initialTimestamp,
		@Nonnull Path isolatedWalFilePath,
		@Nonnull ObservableOutputKeeper observableOutputKeeper,
		@Nonnull CatalogWriteAheadLog wal
	) {
		final DataGenerator dataGenerator = new DataGenerator.Builder()
			.withPriceLists(DataGenerator.PRICE_LIST_BASIC)
			.withCurrencies(DataGenerator.CURRENCY_CZK)
			.build();
		final CatalogSchema catalogSchema = CatalogSchema._internalBuild(
			TEST_CATALOG,
			NamingConvention.generate(TEST_CATALOG),
			null,
			EnumSet.allOf(CatalogEvolutionMode.class),
			EmptyEntitySchemaAccessor.INSTANCE
		);
		final EvitaSession mockSession = Mockito.mock(EvitaSession.class);
		Mockito.when(mockSession.getCatalogSchema()).thenReturn(new CatalogSchemaDecorator(catalogSchema));

		final Kryo writeKryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		final long lastWrittenCatalogVersion = wal.getLastWrittenVersion();
		OffsetDateTime timestamp = initialTimestamp == null ? OffsetDateTime.now() : initialTimestamp;
		final Map<Long, List<Mutation>> txInMutations = CollectionUtils.createHashMap(transactionSizes.length);
		for (int i = 0; i < transactionSizes.length; i++) {
			int txSize = transactionSizes[i];
			final LinkedList<Mutation> mutations = dataGenerator
				.generateEntities(
					dataGenerator.getSampleProductSchema(
						mockSession,
						EntitySchemaBuilder::toInstance
					),
					(serializable, faker) -> null,
					42 + lastWrittenCatalogVersion
				)
				.limit(txSize)
				.map(EntityBuilder::toMutation)
				.flatMap(Optional::stream)
				.collect(Collectors.toCollection(LinkedList::new));

			final long catalogVersion = Math.max(0, lastWrittenCatalogVersion) + i + 1;
			// one isolated log per transaction, as the engine does it - a handle used for two transactions of the same
			// length keeps the checksum of the first one, and the shared log then holds a transaction that does not
			// verify
			final DefaultIsolatedWalService walPersistenceService = new DefaultIsolatedWalService(
				TEST_CATALOG,
				UUID.randomUUID(),
				new ConflictResolution(ConflictPolicy.NONE),
				writeKryo,
				new WriteOnlyOffHeapWithFileBackupHandle(
					isolatedWalFilePath,
					StorageOptions.DEFAULT_OUTPUT_BUFFER_SIZE,
					false,
					observableOutputKeeper,
					offHeapMemoryManager,
					Crc32CChecksumFactory.INSTANCE,
					CompressionFactory.NO_COMPRESSION
				)
			);
			for (Mutation mutation : mutations) {
				walPersistenceService.write(catalogVersion, mutation);
			}

			final OffHeapWithFileBackupReference walReference = walPersistenceService.getWalReference();
			final TransactionMutation transactionMutation = new TransactionMutation(
				UUIDUtil.randomUUID(),
				catalogVersion,
				mutations.size(),
				walReference.getContentLength(),
				timestamp
			);

			final long start = wal.getWalFilePath().toFile().length();
			final LogFileRecordReference reference = wal.append(
				transactionMutation,
				walReference
			);

			final TransactionMutationWithLocation txMutation = new TransactionMutationWithLocation(
				transactionMutation,
				new FileLocation(start, (int) (wal.getWalFilePath().toFile().length() - start)),
				wal.getWalFileIndex()
			);
			txMutation.withCumulativeChecksum(reference.cumulativeChecksum());
			mutations.addFirst(txMutation);
			txInMutations.put(catalogVersion, mutations);

			timestamp = timestamp.plusMinutes(1);
		}
		return txInMutations;
	}

	/**
	 * Deliberately small lie written over a transaction's 4-byte content-length prefix. It has to be small enough
	 * to satisfy the coarse pre-check that precedes deserialization, so that execution reaches the consistency
	 * check under test rather than bailing out earlier.
	 */
	private static final int LYING_CONTENT_LENGTH = 4;

	/**
	 * Overwrites the content-length prefix of the transaction starting at `startingPosition` with
	 * {@link #LYING_CONTENT_LENGTH}, leaving every other byte of the file untouched.
	 *
	 * Shared by every test that needs the lie, so the two of them cannot drift apart into two subtly different
	 * falsifications and then be read as covering the same thing.
	 *
	 * @param startingPosition byte offset of the transaction whose prefix is falsified
	 */
	private void falsifyContentLengthPrefix(long startingPosition) throws IOException {
		try (final RandomAccessFile raf = new RandomAccessFile(this.wal.getWalFilePath().toFile(), "rw")) {
			raf.seek(startingPosition);
			raf.write(
				ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
					.putInt(LYING_CONTENT_LENGTH).array()
			);
		}
	}

	/**
	 * Cuts the current WAL file down to `length` bytes, standing in for a tail that is not (yet) on disk.
	 *
	 * @param length the length the WAL file is truncated to
	 */
	private void truncateWalFileTo(long length) throws IOException {
		try (final RandomAccessFile raf = new RandomAccessFile(this.wal.getWalFilePath().toFile(), "rw")) {
			raf.setLength(length);
		}
	}

	@BeforeEach
	void setUp() throws IOException {
		cleanTestSubDirectory(getClass().getSimpleName());
		this.walDirectory.toFile().mkdirs();
		this.wal = createCatalogWriteAheadLogOfLargeEnoughSize();
	}

	@AfterEach
	void tearDown() throws IOException {
		this.observableOutputKeeper.close();
		this.wal.close();
		FileUtils.deleteDirectory(this.walDirectory);
	}

	@Nonnull
	private CatalogWriteAheadLog createCatalogWriteAheadLogOfSmallSize() {
		return new CatalogWriteAheadLog(
			0L,
			TEST_CATALOG,
			new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
			this.walDirectory,
			this.catalogKryoPool,
			new StorageSettings(
				StorageOptions.builder()
					.compress(false)
					.build(),
				TransactionOptions.builder()
					.walFileCountKept(5)
					.walFileSizeBytes(16_384)
					.build()
			),
			Mockito.mock(Scheduler.class),
			this.offsetConsumer
		);
	}

	/**
	 * Opens the log over the files in the test directory at their beginning.
	 *
	 * @param walFileSizeBytes size a file may reach before it is rotated away
	 * @return the opened log
	 */
	@Nonnull
	private CatalogWriteAheadLog createCatalogWriteAheadLog(long walFileSizeBytes) {
		return createCatalogWriteAheadLog(this.walDirectory, walFileSizeBytes, true);
	}

	/**
	 * Opens the log over the files in the passed folder at their beginning.
	 *
	 * @param storageFolder    folder with the log files
	 * @param walFileSizeBytes size a file may reach before it is rotated away
	 * @param computeChecksums whether the log computes and verifies checksums
	 * @return the opened log
	 */
	@Nonnull
	private CatalogWriteAheadLog createCatalogWriteAheadLog(
		@Nonnull Path storageFolder, long walFileSizeBytes, boolean computeChecksums
	) {
		return new CatalogWriteAheadLog(
			0L,
			TEST_CATALOG,
			new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
			storageFolder,
			this.catalogKryoPool,
			new StorageSettings(
				StorageOptions.builder()
					.compress(false)
					.computeCRC32(computeChecksums)
					.build(),
				TransactionOptions.builder()
					.walFileSizeBytes(walFileSizeBytes)
					.build()
			),
			Mockito.mock(Scheduler.class),
			this.offsetConsumer
		);
	}

	@Nonnull
	private CatalogWriteAheadLog createCatalogWriteAheadLogOfLargeEnoughSize() {
		return new CatalogWriteAheadLog(
			0L,
			TEST_CATALOG,
			new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
			this.walDirectory,
			this.catalogKryoPool,
			new StorageSettings(
				StorageOptions.builder()
					.compress(false)
					.build(),
				TransactionOptions.builder()
					.walFileSizeBytes(Long.MAX_VALUE)
					.build()
			),
			Mockito.mock(Scheduler.class),
			this.offsetConsumer
		);
	}

	private void createCachedSupplierReadAndVerifyFrom(
		Map<Long, List<Mutation>> txInMutations, int[] transactionSizes, int index
	) {
		try (
			final MutationSupplier<CatalogBoundMutation> supplier = this.wal.createSupplier(
				index + 1, null, VersionSource.INTERNAL
			)
		) {
			assertEquals(1, supplier.getTransactionsRead());
			readAndVerifyWal(txInMutations, transactionSizes, index);
		}
	}

	/**
	 * Writes the Write-Ahead Log (WAL) using the provided off-heap memory manager.
	 *
	 * @param offHeapMemoryManager the off-heap memory manager to use
	 * @param transactionSizes     an array of transaction sizes
	 * @return a map of catalog versions to corresponding mutations
	 */
	@Nonnull
	private Map<Long, List<Mutation>> writeWal(
		@Nonnull CatalogOffHeapMemoryManager offHeapMemoryManager, int[] transactionSizes
	) {
		return writeWal(
			offHeapMemoryManager, transactionSizes, null, this.isolatedWalFilePath, this.observableOutputKeeper,
			this.wal
		);
	}

	/**
	 * Reads and verifies the Write-Ahead Log (WAL) using the provided transaction mutations map.
	 *
	 * @param txInMutations    a map of catalog versions to corresponding mutations
	 * @param transactionSizes an array of transaction sizes
	 * @param startIndex       the index to start reading from
	 */
	private void readAndVerifyWal(
		@Nonnull Map<Long, List<Mutation>> txInMutations, int[] transactionSizes, int startIndex
	) {
		long lastCatalogVersion = startIndex;
		final Iterator<CatalogBoundMutation> mutationIterator = this.wal.getCommittedMutationStream(startIndex + 1)
			.iterator();
		int txRead = 0;
		while (mutationIterator.hasNext()) {
			txRead++;
			final Mutation mutation = mutationIterator.next();
			assertInstanceOf(TransactionMutation.class, mutation);

			final TransactionMutation transactionMutation = (TransactionMutation) mutation;
			final List<Mutation> mutationsInTx = txInMutations.get(transactionMutation.getVersion());
			assertTransactionMutationEquals(
				(TransactionMutation) mutationsInTx.getFirst(),
				transactionMutation
			);
			for (int i = 0; i < transactionMutation.getMutationCount(); i++) {
				final Mutation mutationInTx = mutationIterator.next();
				assertEquals(mutationsInTx.get(i + 1), mutationInTx);
			}

			lastCatalogVersion = transactionMutation.getVersion();
			log.info("Transaction {} verified.", transactionMutation.getVersion());
		}

		assertEquals(transactionSizes.length, lastCatalogVersion);
		assertEquals(txRead, transactionSizes.length - startIndex);
	}

	/**
	 * Reads and verifies the Write-Ahead Log (WAL) using the provided transaction mutations map in backward fashion.
	 *
	 * @param txInMutations    a map of catalog versions to corresponding mutations
	 * @param transactionSizes an array of transaction sizes
	 * @param startIndex       the index to start reading from
	 */
	private void readAndVerifyWalInReverse(
		@Nonnull Map<Long, List<Mutation>> txInMutations,
		int[] transactionSizes,
		int startIndex
	) {
		long firstCatalogVersion = -1L;
		long catalogVersion = startIndex + 1;
		final Iterator<CatalogBoundMutation> mutationIterator = this.wal
			.getCommittedReversedMutationStream(catalogVersion)
			.iterator();
		int txRead = 0;
		while (mutationIterator.hasNext()) {
			txRead++;
			final List<Mutation> mutationsInTx = txInMutations.get(catalogVersion);
			TransactionMutation transactionMutation = null;
			for (int i = mutationsInTx.size(); i > 0; i--) {
				final Mutation mutationInTx = mutationIterator.next();
				if (mutationInTx instanceof TransactionMutation txMut) {
					transactionMutation = txMut;
					assertTransactionMutationEquals(
						(TransactionMutation) mutationsInTx.get(i - transactionMutation.getMutationCount() - 1),
						txMut
					);
				} else {
					assertEquals(mutationsInTx.get(i), mutationInTx);
				}
			}

			assertNotNull(transactionMutation);
			if (firstCatalogVersion == -1L) {
				firstCatalogVersion = transactionMutation.getVersion();
			}
			catalogVersion--;
		}

		assertEquals(transactionSizes.length, firstCatalogVersion);
		assertEquals(transactionSizes.length - (transactionSizes.length - startIndex) + 1, txRead);
	}

	/**
	 * Reads the stream to its end and records the version of every transaction all mutations of which were read.
	 *
	 * @param stream   the stream to read, closed by this method
	 * @param versions receives the versions in the order the transactions were completed
	 */
	private static void collectVersions(@Nonnull Stream<CatalogBoundMutation> stream, @Nonnull List<Long> versions) {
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

	/**
	 * Exercises the supplier lifecycle using a real transaction in both read directions.
	 */
	@Nested
	@DisplayName("Mutation supplier lifecycle")
	class MutationSupplierLifecycleTests {
		private final StorageSettings settings = new StorageSettings(
			StorageOptions.builder().compress(false).build(), TransactionOptions.builder().build()
		);
		private final AtomicInteger callbackCalls = new AtomicInteger();

		/** Writes a transaction with an entity mutation so the second supplier call deserializes a payload. */
		@BeforeEach
		void writeTransaction() {
			writeWal(bigOffHeapMemoryManager, new int[]{1});
		}

		/**
		 * Stops the read inside the serializer and checks Kryo ownership until it can finish.
		 *
		 * @param reverse whether to read the transaction in reverse order
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should retain the Kryo while stream close waits for deserialization")
		void shouldRetainKryoWhenStreamClosesDuringDeserialization(boolean reverse) throws Exception {
			final CountDownLatch reading = new CountDownLatch(1);
			final CountDownLatch resume = new CountDownLatch(1);
			final CountDownLatch closeStarted = new CountDownLatch(1);
			final CountDownLatch closeFinished = new CountDownLatch(1);
			final Pool<Kryo> pool = createReaderPool(input -> {
				reading.countDown();
				await(resume);
			});
			final Kryo readerKryo = pool.obtain();
			pool.free(readerKryo);
			final Supplier<CatalogBoundMutation> supplier =
				openSupplier(reverse, pool, this.callbackCalls::incrementAndGet);
			try (
				final ExecutorService workers = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().factory());
				final Stream<CatalogBoundMutation> stream = Stream.generate(supplier).onClose(() -> close(supplier))
			) {
				final Iterator<CatalogBoundMutation> iterator = stream.iterator();
				assertInstanceOf(TransactionMutation.class, iterator.next());
				final Future<CatalogBoundMutation> read = workers.submit(iterator::next);
				final boolean closedDuringRead;
				final Kryo borrowedDuringRead;
				final Future<?> close;
				try {
					await(reading);
					close = workers.submit(() -> {
						closeStarted.countDown();
						stream.close();
						closeFinished.countDown();
					});
					await(closeStarted);
					closedDuringRead = closeFinished.await(250, MILLISECONDS);
					borrowedDuringRead = pool.obtain();
				} finally {
					resume.countDown();
				}
				assertAll(
					() -> assertFalse(closedDuringRead, "Close finished before deserialization"),
					() -> assertNotSame(readerKryo, borrowedDuringRead, "The active reader still owns its Kryo"),
					() -> assertInstanceOf(EntityUpsertMutation.class, read.get(30, SECONDS))
				);
				close.get(30, SECONDS);
				assertEquals(1, this.callbackCalls.get());
				assertEquals(1, pool.getFree());
				assertSame(readerKryo, pool.obtain());
			}
		}

		/** Checks that sequential closes return the same borrowed instance only once. */
		@Test
		@DisplayName("should release the Kryo and run the callback once when closed twice")
		void shouldReleaseResourcesOnceWhenClosedTwice() {
			final Pool<Kryo> pool = createReaderPool(input -> {});
			final Supplier<CatalogBoundMutation> supplier =
				openSupplier(false, pool, this.callbackCalls::incrementAndGet);
			close(supplier);
			close(supplier);
			assertAll(() -> assertEquals(1, pool.getFree()), () -> assertEquals(1, this.callbackCalls.get()));
		}

		/** A second closer can finish while the first is running the callback. */
		@Test
		@DisplayName("should close once when two close calls overlap")
		void shouldReleaseResourcesOnceWhenClosersOverlap() throws Exception {
			final Pool<Kryo> pool = createReaderPool(input -> {});
			final CountDownLatch callbackStarted = new CountDownLatch(1);
			final CountDownLatch resume = new CountDownLatch(1);
			final Supplier<CatalogBoundMutation> supplier = openSupplier(false, pool, () -> {
				if (this.callbackCalls.incrementAndGet() == 1) {
					callbackStarted.countDown();
					await(resume);
				}
			});
			try (
				final ExecutorService workers = Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().factory())
			) {
				final Future<?> firstClose = workers.submit(() -> close(supplier));
				try {
					await(callbackStarted);
					workers.submit(() -> close(supplier)).get(30, SECONDS);
					assertAll(() -> assertEquals(1, pool.getFree()), () -> assertEquals(1, this.callbackCalls.get()));
				} finally {
					resume.countDown();
					firstClose.get(30, SECONDS);
				}
			}
		}

		/**
		 * The first mutation is the transaction header loaded by the constructor.
		 *
		 * @param reverse whether to create a reverse supplier
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should reject reads after close even with a transaction header loaded")
		void shouldThrowWhenReadAfterClose(boolean reverse) {
			final Supplier<CatalogBoundMutation> supplier =
				openSupplier(reverse, createReaderPool(input -> {}), this.callbackCalls::incrementAndGet);
			close(supplier);
			assertThrows(InstanceTerminatedException.class, supplier::get);
		}

		/**
		 * Reads past the last mutation twice while the supplier is open.
		 *
		 * @param reverse whether to exhaust the transaction in reverse order
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("should return null repeatedly when the open supplier is exhausted")
		void shouldReturnNullWhenOpenSupplierIsExhausted(boolean reverse) {
			final Supplier<CatalogBoundMutation> supplier =
				openSupplier(reverse, createReaderPool(input -> {}), this.callbackCalls::incrementAndGet);
			try {
				assertInstanceOf(TransactionMutation.class, supplier.get());
				assertInstanceOf(EntityUpsertMutation.class, supplier.get());
				assertNull(supplier.get());
				assertNull(supplier.get());
			} finally {
				close(supplier);
			}
		}

		/** A bounded supplier stays exhausted when the log contains newer transactions. */
		@Test
		@DisplayName("should stay exhausted at a forward version bound with newer transactions")
		void shouldStayExhaustedWhenNewerTransactionsExist() {
			writeWal(bigOffHeapMemoryManager, new int[]{1});
			try (
				final MutationSupplier<CatalogBoundMutation> supplier =
					wal.createSupplier(1L, 1L, VersionSource.INTERNAL)
			) {
				assertInstanceOf(TransactionMutation.class, supplier.get());
				assertInstanceOf(EntityUpsertMutation.class, supplier.get());
				assertNull(supplier.get());
				assertNull(supplier.get());
			}
		}

		/** Forces the real input to close, then signals failure at the stream boundary. */
		@Test
		@DisplayName("should finish resource cleanup when closing the input fails")
		void shouldReleaseKryoAndRunCallbackWhenInputCloseFails() {
			final AtomicReference<Input> capturedInput = new AtomicReference<>();
			final Pool<Kryo> pool = createReaderPool(capturedInput::set);
			final Supplier<CatalogBoundMutation> supplier =
				openSupplier(false, pool, this.callbackCalls::incrementAndGet);
			supplier.get();
			supplier.get();
			final Input input = capturedInput.get();
			final AtomicInteger inputCloses = new AtomicInteger();
			final IllegalStateException failure = new IllegalStateException();
			input.setInputStream(new FilterInputStream(input.getInputStream()) {
				@Override
				public void close() throws IOException {
					inputCloses.incrementAndGet();
					super.close();
					throw failure;
				}
			});
			assertSame(failure, assertThrows(IllegalStateException.class, () -> close(supplier)));
			assertAll(
				() -> assertEquals(1, pool.getFree()),
				() -> assertEquals(1, this.callbackCalls.get()),
				() -> assertDoesNotThrow(() -> close(supplier)),
				() -> assertEquals(1, inputCloses.get())
			);
		}

		/**
		 * Opens a supplier directly to install a close callback and test repeated calls to the same instance.
		 *
		 * @param reverse whether to open the reverse supplier
		 * @param pool pool that supplies Kryo instances for reading
		 * @param onClose callback to invoke when the supplier closes
		 * @return the open supplier for the transaction at version 1
		 */
		@Nonnull
		private Supplier<CatalogBoundMutation> openSupplier(
			boolean reverse, @Nonnull Pool<Kryo> pool, @Nonnull Runnable onClose
		) {
			return reverse ?
				new ReverseMutationSupplier<>(
					1L, index -> getWalFileName(TEST_CATALOG, index), walDirectory, this.settings,
					0, pool, new ConcurrentHashMap<>(), onClose, WalKind.CATALOG
				) :
				new MutationSupplier<>(
					1L, null, index -> getWalFileName(TEST_CATALOG, index), walDirectory, this.settings,
					0, pool, new ConcurrentHashMap<>(), VersionSource.INTERNAL, onClose, WalKind.CATALOG
				);
		}

		/**
		 * Builds a thread-safe pool that observes entity deserialization before reading its fields.
		 *
		 * @param beforeRead action to run with the input on each entity read
		 * @return the pool used only by the test readers
		 */
		@Nonnull
		private Pool<Kryo> createReaderPool(@Nonnull Consumer<Input> beforeRead) {
			return new Pool<>(true, false, 4) {
				@Override
				protected Kryo create() {
					final Kryo kryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
					final EntityUpsertMutationSerializer serializer = new EntityUpsertMutationSerializer() {
						@Override
						public EntityUpsertMutation read(
							@Nonnull Kryo reader,
							@Nonnull Input input,
							@Nonnull Class<? extends EntityUpsertMutation> type
						) {
							beforeRead.accept(input);
							return super.read(reader, input, type);
						}
					};
					kryo.getRegistration(EntityUpsertMutation.class).setSerializer(
						new SerialVersionBasedSerializer<>(serializer, EntityUpsertMutation.class)
					);
					return kryo;
				}
			};
		}

		/**
		 * Closes the supplier created in either direction.
		 *
		 * @param supplier the supplier to close
		 */
		private void close(@Nonnull Supplier<CatalogBoundMutation> supplier) {
			switch (supplier) {
				case MutationSupplier<?> forward -> forward.close();
				case ReverseMutationSupplier<?> reverse -> reverse.close();
				default -> throw new AssertionError("Unexpected supplier");
			}
		}

		/**
		 * Fails the test if a worker does not reach the expected point.
		 *
		 * @param latch signal from the worker or test thread
		 */
		private void await(@Nonnull CountDownLatch latch) {
			try {
				assertTrue(latch.await(30, SECONDS));
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError(ex);
			}
		}
	}

	/**
	 * Nested tests for multi-file WAL operations.
	 */
	@Nested
	@DisplayName("Multi-File WAL Tests")
	class MultiFileWalTests {

		/**
		 * A descriptor read can finish its block using the open file after retention removes its path.
		 *
		 * @throws IOException if the WAL files cannot be accessed
		 */
		@Test
		@DisplayName("should describe the whole block after retention removes the open WAL file and its successor")
		void shouldDescribeBlockWhenRetentionRemovesOpenWalFileAndSuccessor() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			outer.wal.close();
			outer.wal = createCatalogWriteAheadLogOfSmallSize();
			writeWal(outer.bigOffHeapMemoryManager, new int[]{2, 2, 2, 10, 15, 20, 15, 10});
			final File[] walFiles = sortedWalFiles();
			assertEquals(3, walFiles.length);
			final long lastVersionInBlock = getFirstAndLastVersionsFromWalFile(walFiles[0], WalKind.CATALOG)
				.lastVersion();
			assertEquals(5L, lastVersionInBlock);
			final MaterializedVersionBlock block =
				new MaterializedVersionBlock(1L, lastVersionInBlock, OffsetDateTime.now());
			final List<WriteAheadLogVersionDescriptor> descriptors = outer.wal.getWriteAheadLogVersionDescriptor(
				WalRetentionTestSupport.lookUpVersionsWhileRemovingFiles(
					block, walFiles[0].toPath(), walFiles[1].toPath()
				),
				block
			);
			assertEquals(
				List.of(1L, 2L, 3L, 4L, 5L), descriptors.stream().map(WriteAheadLogVersionDescriptor::version).toList()
			);
			assertEquals(
				List.of(2, 2, 2, 10, 15),
				descriptors.stream().map(it -> it.transactionChanges().mutationCount()).toList()
			);
		}

		/**
		 * A descriptor read validates the cumulative checksum of the transaction that ends the block.
		 *
		 * @throws IOException if the WAL file cannot be modified
		 */
		@Test
		@DisplayName("should reject a descriptor block with a corrupt final transaction checksum")
		void shouldRejectDescriptorBlockWhenFinalTransactionChecksumIsCorrupt() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			writeWal(outer.bigOffHeapMemoryManager, new int[]{1, 2});
			try (final RandomAccessFile raf = new RandomAccessFile(outer.wal.getWalFilePath().toFile(), "rw")) {
				final long checksumPosition = raf.length() - AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
				raf.seek(checksumPosition);
				final int originalByte = raf.readUnsignedByte();
				raf.seek(checksumPosition);
				raf.write(originalByte ^ 1);
			}

			final LongHashSet versions = new LongHashSet(2);
			versions.add(1L);
			versions.add(2L);
			final MaterializedVersionBlock block = new MaterializedVersionBlock(1L, 2L, OffsetDateTime.now());
			assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> outer.wal.getWriteAheadLogVersionDescriptor(versions, block)
			);
		}

		/**
		 * A reverse read locating the last transaction of a finished file must cross the large earlier transaction
		 * and both short ones, even with no cached positions for that file.
		 */
		@Test
		@DisplayName("Reverse history crosses a finished file containing one large and two small transactions")
		void shouldReadAllVersionsWhenCrossingFinishedFileWithUnequalTransactionSizes() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			final Map<Long, List<Mutation>> transactions = writeWal(outer.bigOffHeapMemoryManager, new int[]{10, 1, 1});
			final TransactionMutation large = (TransactionMutation) transactions.get(1L).getFirst();
			final TransactionMutation small = (TransactionMutation) transactions.get(2L).getFirst();
			assertTrue(large.getWalSizeInBytes() > 2 * small.getWalSizeInBytes());
			final Path firstFile = outer.wal.getWalFilePath();
			assertEquals(0, outer.wal.getWalFileIndex());
			outer.wal.close();
			final long rotationLimit = Files.size(firstFile);
			outer.wal = createCatalogWriteAheadLog(rotationLimit);
			writeWal(outer.bigOffHeapMemoryManager, new int[]{1});
			assertEquals(1, outer.wal.getWalFileIndex());
			assertEquals(4, outer.wal.getFirstVersionOfCurrentWalFile());
			outer.wal.close();

			outer.wal = createCatalogWriteAheadLog(rotationLimit);
			final List<Long> versions = new ArrayList<>();
			collectVersions(outer.wal.getCommittedReversedMutationStream(4), versions);
			assertEquals(List.of(4L, 3L, 2L, 1L), versions);
		}

		/** A reverse reader that already opened a finished file can finish reading it after retention unlinks it. */
		@Test
		@DisplayName("Reverse history reads an open finished file after it is unlinked")
		void shouldReadRemainingVersionsWhenRetentionUnlinksOpenWalFile() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			writeWal(outer.bigOffHeapMemoryManager, new int[]{1, 1, 1});
			final Path firstFile = outer.wal.getWalFilePath();
			assertEquals(0, outer.wal.getWalFileIndex());
			outer.wal.close();
			outer.wal = createCatalogWriteAheadLog(Files.size(firstFile));
			writeWal(outer.bigOffHeapMemoryManager, new int[]{1});
			assertEquals(1, outer.wal.getWalFileIndex());

			try (final Stream<CatalogBoundMutation> history = outer.wal.getCommittedReversedMutationStream(3)) {
				Files.delete(firstFile);
				assertEquals(
					List.of(3L, 2L, 1L),
					history.filter(TransactionMutation.class::isInstance)
						.map(TransactionMutation.class::cast)
						.map(TransactionMutation::getVersion)
						.toList()
				);
			}
		}

		/**
		 * A version whose WAL file retention has already reclaimed must be reported, not answered with an
		 * empty stream — and this is the path on which that most often goes wrong.
		 *
		 * `AbstractMutationLog#createSupplier` resolves the file index through `resolveWalFileIndex`, which
		 * returns **-1** once the file holding the start version is gone. `-1` is a perfectly well-formed
		 * file index, so the name it produces is a file that simply does not exist, and the supplier's
		 * constructor takes its "no WAL file here" branch rather than the forward scan. The scan is where the
		 * obvious not-found guard lives, so without a second guard on the missing-file branch this case stays
		 * silent — which is how it read before, and it is the case `VersionSource` was introduced for.
		 *
		 * Silence here is not merely an under-reported error. `TransactionManager` re-derives the conflict
		 * keys of aged-out transactions by reading this range, so an empty stream lets a commit through
		 * without the conflict scan it was supposed to pass, with nothing anywhere saying so.
		 *
		 * The third read is the negative control and is the reason the other two can be trusted: on the same
		 * trimmed log, a caller whose start version sits *above* its own ceiling has asked for an empty
		 * interval and must still get an empty stream. Without it, a guard that threw on every trimmed log —
		 * including for callers who asked for nothing — would pass the first two assertions.
		 */
		@Test
		@DisplayName("a version whose WAL file retention has reclaimed must be reported, not silently empty")
		void shouldReportAVersionWhoseWalFileHasBeenReclaimedByRetention() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);

			final File[] walFiles = sortedWalFiles();
			assertTrue(
				walFiles.length > 1,
				"this test needs the WAL to have rotated, so that deleting the oldest file leaves a log whose " +
					"earliest versions are genuinely unreachable; it produced " + walFiles.length + " file(s)"
			);
			assertTrue(
				walFiles[0].delete(),
				"the oldest WAL file was supposed to be deletable, standing in for a retention sweep"
			);

			final long lastVersion = transactionSizes.length;

			// the engine asking for a version it believes it wrote: damage
			assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
							.getCommittedLiveMutationStream(1L, lastVersion, VersionSource.INTERNAL)
					) {
						stream.toList();
					}
				},
				"Version 1's WAL file is gone, and the caller named a range starting there. An empty stream " +
					"tells the engine \"nothing to process\", which is indistinguishable from \"everything is " +
					"processed\" - and on the conflict-detection path that silently accepts a commit whose " +
					"aged-out conflict scan never ran."
			);

			// a client asking for the same thing: a bad argument, and never an internal error
			assertThrows(
				EvitaInvalidUsageException.class,
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
							.getCommittedLiveMutationStream(1L, lastVersion, VersionSource.CLIENT)
					) {
						stream.toList();
					}
				},
				"A subscriber whose pointer has fallen out of retention is asking for something that is not " +
					"there. It has to be told - but it is not a fault an operator can clear, so it must not " +
					"reach the internal-error metric."
			);

			// negative control: an empty interval is not a missing version, trimmed log or not
			final List<CatalogBoundMutation> emptyInterval = assertDoesNotThrow(
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
							.getCommittedLiveMutationStream(lastVersion, 1L, VersionSource.CLIENT)
					) {
						return stream.toList();
					}
				},
				"A start version above its own ceiling describes an empty interval, which is what a " +
					"mutation-history query whose time frame begins after the last commit resolves to. There " +
					"is nothing in that range by construction, so it is an empty answer and not an error."
			);
			assertTrue(
				emptyInterval.isEmpty(),
				"An empty interval returned " + emptyInterval.size() + " mutation(s)."
			);
		}

		@Test
		@DisplayName("should write and read WAL over multiple files")
		void shouldWriteAndReadWalOverMultipleFiles() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			final Map<Long, List<Mutation>> txInMutations = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);
			readAndVerifyWal(txInMutations, transactionSizes, 0);

			createCachedSupplierReadAndVerifyFrom(txInMutations, transactionSizes, 4);
			createCachedSupplierReadAndVerifyFrom(txInMutations, transactionSizes, 3);
			createCachedSupplierReadAndVerifyFrom(txInMutations, transactionSizes, 2);
			createCachedSupplierReadAndVerifyFrom(txInMutations, transactionSizes, 1);
			createCachedSupplierReadAndVerifyFrom(txInMutations, transactionSizes, 0);
		}

		@Test
		@DisplayName("should read first and last catalog version of previous WAL files")
		void shouldReadFirstAndLastCatalogVersionOfPreviousWalFiles() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);

			final File[] walFiles = CatalogWriteAheadLogIntegrationTest.this.walDirectory.toFile().listFiles(
				(dir, name) -> name.endsWith(WAL_FILE_SUFFIX)
			);
			Arrays.sort(
				walFiles,
				Comparator.comparingInt(f -> getIndexFromWalFileName(f.getName()))
			);

			assertEquals(3, walFiles.length);
			final FirstAndLastVersionsInWalFile versionFirstFile = getFirstAndLastVersionsFromWalFile(walFiles[0], WriteAheadLogCorruptedException.WalKind.CATALOG);
			assertEquals(1, versionFirstFile.firstVersion());
			assertEquals(2, versionFirstFile.lastVersion());

			final FirstAndLastVersionsInWalFile versionsSecondFile = getFirstAndLastVersionsFromWalFile(walFiles[1], WriteAheadLogCorruptedException.WalKind.CATALOG);
			assertEquals(3, versionsSecondFile.firstVersion());
			assertEquals(3, versionsSecondFile.lastVersion());
		}

		@Test
		@DisplayName("should report the first replayable version only once rotation has actually purged a file")
		void shouldReportTheFirstReplayableVersionOnlyAfterAPurge() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);

			// nothing has been deleted yet, so no floor was ever reported and there is none to recover. Answering
			// with the first version of file `0` instead would be a floor nobody derived - and a catalog whose
			// newest published bootstrap record sits below it loses the persistence service that record needs
			assertEquals(-1L, CatalogWriteAheadLogIntegrationTest.this.wal.getFirstReplayableVersion());

			final File[] walFiles = CatalogWriteAheadLogIntegrationTest.this.walDirectory.toFile().listFiles(
				(dir, name) -> name.endsWith(WAL_FILE_SUFFIX)
			);
			Arrays.sort(
				walFiles,
				Comparator.comparingInt(f -> getIndexFromWalFileName(f.getName()))
			);
			assertEquals(3, walFiles.length);

			// what rotation leaves behind once the removal it queued is executed: the oldest file is gone, and the
			// floor it implied - `lastVersion + 1` of that file - is the first version of the one that survived
			final long expectedFirstReplayableVersion = getFirstAndLastVersionsFromWalFile(
				walFiles[0], WriteAheadLogCorruptedException.WalKind.CATALOG
			).lastVersion() + 1L;
			assertTrue(walFiles[0].delete());

			assertEquals(
				expectedFirstReplayableVersion,
				CatalogWriteAheadLogIntegrationTest.this.wal.getFirstReplayableVersion()
			);
			assertEquals(
				getFirstAndLastVersionsFromWalFile(
					walFiles[1], WriteAheadLogCorruptedException.WalKind.CATALOG
				).firstVersion(),
				CatalogWriteAheadLogIntegrationTest.this.wal.getFirstReplayableVersion(),
				"the surviving file's own first version is the floor, and it must be read from its head - the " +
					"trailer this compares against exists only because that file was rotated away in its turn"
			);
		}

		@Test
		@DisplayName("should write and read WAL over multiple files in reversed order")
		void shouldWriteAndReadWalOverMultipleFilesInReversedOrder() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			final Map<Long, List<Mutation>> txInMutations = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);
			readAndVerifyWalInReverse(txInMutations, transactionSizes, 4);
		}

		/**
		 * Pins the end-of-file guards of the FIRST record of a rotated file, which is the one record whose
		 * delivery is decided immediately after {@link MutationSupplier#get()} has swapped WAL files.
		 *
		 * Every other rotation test in this repository is a happy path, and the guards only ever make a delivery
		 * stricter - so all of them pass whether the length `get()` hands to
		 * `readAndRecordTransactionMutation` and to its own `canProceed` test describes the new file or still
		 * describes the previous one. This test separates the two, because a rotated file is shorter than the
		 * rotation threshold exactly while it is still being filled: the last file is cut back to the content
		 * end of its first transaction, so the previous file's length vouches for a trailing checksum that is
		 * not on disk while the new file's own length does not.
		 */
		@Test
		@DisplayName("must not deliver a rotated file's first transaction using the stale file length")
		void shouldNotDeliverARotatedFilesFirstTransactionUsingTheStaleFileLength() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);

			final File[] walFiles = sortedWalFiles();
			assertEquals(3, walFiles.length, "the fixture is supposed to produce three WAL files");
			final File lastWalFile = walFiles[walFiles.length - 1];
			final File previousWalFile = walFiles[walFiles.length - 2];
			final long firstVersionInLastFile = CatalogWriteAheadLogIntegrationTest.this.wal.getFirstVersionOf(
				getIndexFromWalFileName(lastWalFile.getName())
			);

			// cut the last file back to the content end of its first transaction: every byte the transaction
			// declares is on disk, its trailing cumulative checksum is not - the state a file is in between the
			// writer flushing a record and flushing the checksum that closes it
			final long contentEnd = AbstractMutationLog.CUMULATIVE_CRC32_SIZE + 4 +
				readContentLengthPrefixAt(lastWalFile, AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
			final long requiredEndPosition = contentEnd + AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
			assertTrue(
				previousWalFile.length() >= requiredEndPosition,
				"the previous WAL file is no longer long enough to vouch for the truncated transaction, so this " +
					"test can no longer tell a stale file length from a fresh one - resize the fixture"
			);
			try (final RandomAccessFile raf = new RandomAccessFile(lastWalFile, "rw")) {
				raf.setLength(contentEnd);
			}

			final List<Long> deliveredVersions = new ArrayList<>(transactionSizes.length);
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
					.getCommittedMutationStream(1L)
			) {
				stream.forEach(
					mutation -> {
						if (mutation instanceof TransactionMutation transactionMutation) {
							deliveredVersions.add(transactionMutation.getVersion());
						}
					}
				);
			}

			final List<Long> expectedVersions = new ArrayList<>(transactionSizes.length);
			for (long version = 1L; version < firstVersionInLastFile; version++) {
				expectedVersions.add(version);
			}
			assertEquals(
				expectedVersions,
				deliveredVersions,
				"A greedy read delivered transaction " + firstVersionInLastFile + " even though its trailing " +
					"cumulative checksum is not on disk. The only length that says it is complete is the " +
					"PREVIOUS WAL file's - the one the reader was looking at before it rotated - so the " +
					"end-of-file guards were answered about the wrong file, and the caller was handed a " +
					"transaction whose tail may still be being written."
			);
		}

		/**
		 * Rotation creates the next WAL file and only afterwards writes the 8-byte seed cumulative checksum into
		 * it, so a reader that crosses the boundary in that window meets a file too short to carry it - and a
		 * crash between the two leaves one behind for good. A reader decides to rotate exactly when the file it
		 * holds has its tail written, which is to say inside that window by construction rather than by
		 * coincidence.
		 *
		 * The window has to read as "the next file is not there yet", the same as no next file at all: the seed
		 * read is what would otherwise fail, and it fails as a raw Kryo buffer underflow on a supplier whose WAL
		 * file, index and position have already been swapped to the stub - a recoverable transient, reported as
		 * a hard read failure, on a half-rotated reader. Rejecting the stub before any of that is reassigned is
		 * also what keeps the input for it from being opened, and so from being leaked when the read fails.
		 */
		@Test
		@DisplayName("a next WAL file that is still an empty stub must read as no next file at all")
		void shouldNotRaiseARawKryoFailureWhenTheNextWalFileIsStillAnEmptyStub() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);

			final File[] walFiles = sortedWalFiles();
			final int stubIndex = getIndexFromWalFileName(walFiles[walFiles.length - 1].getName()) + 1;
			final File stubWalFile = CatalogWriteAheadLogIntegrationTest.this.walDirectory
				.resolve(getWalFileName(TEST_CATALOG, stubIndex)).toFile();
			assertTrue(stubWalFile.createNewFile(), "the stub WAL file was supposed to be created by this test");

			final List<CatalogBoundMutation> greedilyRead = assertDoesNotThrow(
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
							.getCommittedMutationStream(transactionSizes.length + 1L)
					) {
						return stream.toList();
					}
				},
				"A WAL file that rotation has created but not yet seeded raised a read failure instead of " +
					"reading as a file that is not there yet. The reader crosses the boundary precisely while " +
					"the writer is inside that window, so this is a transient a retry clears - and it arrives " +
					"as a raw Kryo buffer underflow, on a supplier already swapped over to the stub."
			);
			assertTrue(
				greedilyRead.isEmpty(),
				"A transaction was delivered out of a WAL file that holds no record at all."
			);

			// The live entry point is bounded by the LAST WRITTEN version, not by one past it: a caller naming a
			// version is asserting that version is durable, and `transactionSizes.length + 1` never existed, so
			// naming it would be a false assertion rather than a rotation transient (the read below pins what
			// happens then). Bounded honestly, the reader still walks off the end of the last real file and into
			// the stub - which is the boundary crossing this test is about - and must come back cleanly.
			final List<CatalogBoundMutation> liveRead = assertDoesNotThrow(
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
							.getCommittedLiveMutationStream(
								transactionSizes.length, transactionSizes.length,
								VersionSource.INTERNAL
							)
					) {
						return stream.toList();
					}
				},
				"The same rotation stub raised a read failure on the live-stream entry point, which is the one " +
					"the transaction manager and the session read a moving tail through. The bound names the " +
					"last durably written version, so the stub is reached by advancing past it - exactly as a " +
					"tailing reader reaches it in production - and must read as a file that is not there yet."
			);
			assertFalse(
				liveRead.isEmpty(),
				"The live read was bounded by version " + transactionSizes.length + ", which is durably on " +
					"disk, so it had to be delivered. An empty result means the stub swallowed a transaction " +
					"that precedes it."
			);
			assertTrue(
				liveRead.stream()
					.filter(TransactionMutation.class::isInstance)
					.map(TransactionMutation.class::cast)
					.noneMatch(it -> it.getVersion() > transactionSizes.length),
				"A transaction beyond the requested bound was delivered, which means the reader read into the " +
					"stub rather than stopping at it. Delivered versions: " + liveRead.stream()
					.filter(TransactionMutation.class::isInstance)
					.map(it -> String.valueOf(((TransactionMutation) it).getVersion()))
					.toList()
			);

			// the other half of the contract, and the reason the bound above had to be honest: a caller that
			// names a version the log does not hold is making a false assertion of durability, and that is
			// reported rather than answered with an empty stream - otherwise the caller cannot tell "your
			// version is gone" from "nothing left to process", which is the confusion this whole line of work
			// exists to remove. The stub must not turn that into a raw Kryo failure either.
			final WriteAheadLogCorruptedException corrupted = assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> {
					try (
						final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
							.getCommittedLiveMutationStream(
								transactionSizes.length + 1L, transactionSizes.length + 1L,
								VersionSource.INTERNAL
							)
					) {
						stream.toList();
					}
				},
				"A read bounded by version " + (transactionSizes.length + 1) + " - which was never written - " +
					"ended silently instead of reporting that the version it was promised is not in the log."
			);
			assertTrue(
				corrupted.getMessage().contains(String.valueOf(transactionSizes.length + 1)),
				"The failure must name the version that could not be found. Message was: " +
					corrupted.getMessage()
			);
		}

		/**
		 * The log's last written version must describe the whole log, not its active file. The active file holds no
		 * transaction right after a rotation, and indefinitely when the process crashed between rotation creating
		 * it - with only its cumulative checksum header - and the first append landing in it, a state the log opens
		 * as it is. Every caller of the last written version means the log: readers bound their reads by it, a
		 * restarted transaction manager continues after it, and startup checks the persisted state against it.
		 *
		 * The crash state is produced from a real rotation: cutting the active file back to its header leaves
		 * exactly the bytes rotation wrote before the append that triggered it.
		 */
		@Test
		@DisplayName("should report the last version of the whole log while its active file holds no transaction")
		void shouldReportTheLastVersionOfTheWholeLogWhileItsActiveFileHoldsNoTransaction() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);
			final File[] walFiles = sortedWalFiles();
			assertEquals(3, walFiles.length, "the fixture relies on the log having rotated twice");
			assertEquals(transactionSizes.length, CatalogWriteAheadLogIntegrationTest.this.wal.getLastWrittenVersion());
			final long lastVersionOfFinalizedFile = getFirstAndLastVersionsFromWalFile(
				walFiles[1], WriteAheadLogCorruptedException.WalKind.CATALOG
			).lastVersion();

			// the crash: rotation created the active file, and the append that triggered it never landed
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			try (final RandomAccessFile raf = new RandomAccessFile(walFiles[2], "rw")) {
				raf.setLength(AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
			}
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			assertEquals(
				-1L, CatalogWriteAheadLogIntegrationTest.this.wal.getLastWrittenVersionOfCurrentWalFile(),
				"precondition: the reopened active file holds no transaction"
			);
			assertEquals(
				lastVersionOfFinalizedFile, CatalogWriteAheadLogIntegrationTest.this.wal.getLastWrittenVersion(),
				"The log's last written version is the last version of the finalized file before the empty active " +
					"one - every transaction up to it is intact and readable. Reporting the active file's -1 makes " +
					"the log look empty to everyone bounding a read by it or continuing after it."
			);

			// the next append continues the log rather than starting it over
			final Map<Long, List<Mutation>> appended = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, new int[]{10}
			);
			final long nextVersion = lastVersionOfFinalizedFile + 1;
			assertEquals(List.of(nextVersion), new ArrayList<>(appended.keySet()));
			assertEquals(nextVersion, CatalogWriteAheadLogIntegrationTest.this.wal.getLastWrittenVersion());
			assertEquals(nextVersion, CatalogWriteAheadLogIntegrationTest.this.wal.getLastWrittenVersionOfCurrentWalFile());

			// and the log still opens - its files continue one another
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();
			assertEquals(nextVersion, CatalogWriteAheadLogIntegrationTest.this.wal.getLastWrittenVersion());
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
					.getCommittedLiveMutationStream(1L, nextVersion, VersionSource.INTERNAL)
			) {
				assertEquals(
					List.of(1L, 2L, 3L, nextVersion),
					stream
						.filter(TransactionMutation.class::isInstance)
						.map(it -> ((TransactionMutation) it).getVersion())
						.toList()
				);
			}
		}

		/**
		 * The retention removes several files in one sweep, oldest first, while a lagging reader looks up the first
		 * replayable version. A listing of the folder taken during that sweep may still see a file deleted after
		 * the listing passed it and miss one deleted before - leaving a gap among the files it reports. The lookup
		 * needs only the oldest file listed, and the reader it serves can still be served; failing it on the gap
		 * reports an internal error to a subscriber that is not behind the retention at all.
		 *
		 * The race cannot be timed against a real folder, so the test leaves on disk what such a listing reports.
		 */
		@Test
		@DisplayName("should resolve the first replayable version from a listing missing a file removed mid-listing")
		void shouldResolveTheFirstReplayableVersionFromAListingThatMissedAFileRemovedMidListing() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int[] transactionSizes = {10, 15, 20, 15, 10, 10, 15, 20, 15, 10};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);
			final File[] walFiles = sortedWalFiles();
			assertTrue(
				walFiles.length >= 4,
				"the fixture needs a removed file between two surviving ones; it produced " + walFiles.length +
					" file(s)"
			);
			final long expectedFirstReplayableVersion = getFirstAndLastVersionsFromWalFile(
				walFiles[1], WriteAheadLogCorruptedException.WalKind.CATALOG
			).firstVersion();

			// what the listing reports: the oldest file is gone, and so is the file after the oldest one it still saw
			assertTrue(walFiles[0].delete());
			assertTrue(walFiles[2].delete());

			assertEquals(
				expectedFirstReplayableVersion,
				CatalogWriteAheadLogIntegrationTest.this.wal.getFirstReplayableVersion(),
				"The oldest file listed survives and its first version is the floor - a gap after it says nothing " +
					"about how far back the log reaches."
			);
		}

		/**
		 * Lists the WAL files of the test directory ordered by their file index.
		 *
		 * @return the WAL files, oldest first
		 */
		@Nonnull
		private File[] sortedWalFiles() {
			final File[] walFiles = CatalogWriteAheadLogIntegrationTest.this.walDirectory.toFile().listFiles(
				(dir, name) -> name.endsWith(WAL_FILE_SUFFIX)
			);
			assertNotNull(walFiles, "the WAL directory could not be listed");
			Arrays.sort(walFiles, Comparator.comparingInt(f -> getIndexFromWalFileName(f.getName())));
			return walFiles;
		}

		/**
		 * Reads the 4-byte little-endian content-length prefix a transaction record starts with.
		 *
		 * @param walFile  the WAL file to read from
		 * @param position byte offset of the transaction record
		 * @return the declared content length
		 */
		private int readContentLengthPrefixAt(@Nonnull File walFile, long position) throws IOException {
			try (final RandomAccessFile raf = new RandomAccessFile(walFile, "r")) {
				raf.seek(position);
				final byte[] prefix = new byte[4];
				raf.readFully(prefix);
				return ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN).getInt();
			}
		}
	}

	/**
	 * Pins the lookup of the first replayable version against the retention removing files while it runs.
	 *
	 * The lookup lists the oldest file and then reads its head, and the retention removes files on the scheduler in
	 * between. The race cannot be timed against a real folder, so it is reproduced through the seam the lookup is
	 * built on: a listing that moves forward when asked again, and a reader that reports a file as gone.
	 */
	@Nested
	@DisplayName("First replayable version racing the retention")
	class FirstReplayableVersionRaceTests {

		/**
		 * Returns a listing that answers the given oldest file indexes one per call, and fails when asked more often.
		 *
		 * @param oldestWalFileIndexes the indexes the successive listings find
		 * @return the listing
		 */
		@Nonnull
		private static IntSupplier listing(int... oldestWalFileIndexes) {
			final Iterator<Integer> iterator = Arrays.stream(oldestWalFileIndexes).iterator();
			return () -> {
				assertTrue(iterator.hasNext(), "The folder was listed more often than the test expected.");
				return iterator.next();
			};
		}

		@Test
		@DisplayName("should follow the retention to the next oldest file when the listed one vanishes before it is read")
		void shouldFollowTheRetentionWhenTheOldestFileVanishesBeforeItIsRead() {
			final List<Integer> readIndexes = new ArrayList<>(2);
			final long firstReplayableVersion = AbstractMutationLog.resolveFirstReplayableVersion(
				listing(3, 4),
				walFileIndex -> {
					readIndexes.add(walFileIndex);
					// file 3 was removed between the listing and the read; file 4 is the oldest one left
					return walFileIndex == 3 ? OptionalLong.empty() : OptionalLong.of(17L);
				},
				WriteAheadLogCorruptedException.WalKind.CATALOG
			);

			assertEquals(
				17L, firstReplayableVersion,
				"The retention removed the oldest file after it was listed. The floor is the first version of the " +
					"file that is oldest now - answering -1 claims nothing was ever purged, and failing tells a " +
					"reader whose position is still in the log that it cannot be served."
			);
			assertEquals(List.of(3, 4), readIndexes);
		}

		@Test
		@DisplayName("should answer a stub as the oldest file without listing the folder again")
		void shouldAnswerAStubWithoutListingAgain() {
			assertEquals(
				-1L,
				AbstractMutationLog.resolveFirstReplayableVersion(
					listing(5), walFileIndex -> OptionalLong.of(-1L), WriteAheadLogCorruptedException.WalKind.CATALOG
				)
			);
		}

		@Test
		@DisplayName("should not read any file of a log that still has its first file")
		void shouldNotReadAnyFileOfALogThatStillHasItsFirstFile() {
			assertEquals(
				-1L,
				AbstractMutationLog.resolveFirstReplayableVersion(
					listing(0),
					walFileIndex -> {
						throw new AssertionError("No file may be read when nothing was ever purged.");
					},
					WriteAheadLogCorruptedException.WalKind.CATALOG
				)
			);
		}

		@Test
		@DisplayName("should report an oldest file that vanished without a newer one taking its place")
		void shouldReportAnOldestFileThatVanishedWithoutANewerOneTakingItsPlace() {
			final WriteAheadLogCorruptedException exception = assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> AbstractMutationLog.resolveFirstReplayableVersion(
					listing(3, 2),
					walFileIndex -> walFileIndex == 3 ? OptionalLong.empty() : OptionalLong.of(9L),
					WriteAheadLogCorruptedException.WalKind.CATALOG
				),
				"The retention removes files oldest first, so after it removed file 3 the oldest file cannot be an " +
					"older one. A listing that goes backwards is not the retention at work, and its answer must not " +
					"be passed off as the floor."
			);
			assertTrue(exception.getMessage().contains("index 3"), exception.getMessage());
		}

	}

	/**
	 * The process can die while rotation finalizes the active file. Rotation makes the trailer durable before it
	 * creates the next file, so the file with the unfinished trailer is still the newest one, and no transaction
	 * was promised to anyone after the last one it holds.
	 */
	@Nested
	@DisplayName("Crash while rotation finalizes the active file")
	class CrashInsideRotationTests {

		/**
		 * The three lengths are told apart by the scan in three different ways: two bytes are not enough for the
		 * length prefix the scan expects after a transaction, eight bytes promise a transaction that does not fit
		 * the file, and the whole trailer fits, but its bytes do not verify.
		 *
		 * @param trailerBytes how many of the 24 bytes of the trailer reached the file
		 */
		@ParameterizedTest(name = "{0} bytes of the trailer written")
		@ValueSource(ints = {2, 8, AbstractMutationLog.WAL_TAIL_LENGTH})
		@DisplayName("should cut the unfinished trailer, keep every transaction and continue the log")
		void shouldCutUnfinishedTrailerAndContinueWhenProcessDiesInsideRotation(int trailerBytes) throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			final int[] committedSizes = {2, 3, 1};
			final Map<Long, List<Mutation>> txInMutations = writeWal(outer.bigOffHeapMemoryManager, committedSizes);
			final RotationCrash rotationCrash = WalRotationCrashTestSupport.captureRotationCrash(outer.wal);
			outer.wal.close();

			final Path walFile = rotationCrash.activeWalFile();
			final byte[] committedContent = Files.readAllBytes(walFile);
			rotationCrash.writeTrailer(trailerBytes);
			final byte[] contentAfterCrash = Files.readAllBytes(walFile);

			outer.wal = assertDoesNotThrow(
				() -> createCatalogWriteAheadLog(Long.MAX_VALUE),
				"Every transaction in the file is complete - a start that refuses it turns an ordinary crash into an " +
					"unusable catalog."
			);
			assertArrayEquals(
				committedContent, Files.readAllBytes(walFile),
				"The start must remove the bytes of the unfinished trailer and nothing else."
			);
			assertArrayEquals(
				contentAfterCrash, Files.readAllBytes(walFile.resolveSibling("_damaged_wal.bck")),
				"The bytes that were cut off must remain available for inspection."
			);
			assertEquals(committedSizes.length, outer.wal.getLastWrittenVersion());
			readAndVerifyWal(txInMutations, committedSizes, 0);
			readAndVerifyWalInReverse(txInMutations, committedSizes, committedSizes.length - 1);

			txInMutations.putAll(writeWal(outer.bigOffHeapMemoryManager, new int[]{4}));
			outer.wal.close();
			final byte[] continuedContent = Files.readAllBytes(walFile);

			// the limit is the size of the file, so the next append has to rotate it away again
			outer.wal = createCatalogWriteAheadLog(continuedContent.length);
			assertArrayEquals(
				continuedContent, Files.readAllBytes(walFile),
				"The transaction appended after the recovery must verify on the next start - one written with a " +
					"wrong checksum is cut off as damage."
			);
			txInMutations.putAll(writeWal(outer.bigOffHeapMemoryManager, new int[]{2}));
			assertEquals(1, outer.wal.getWalFileIndex(), "Precondition: the append must have rotated the file away.");
			final FirstAndLastVersionsInWalFile finishedVersions = getFirstAndLastVersionsFromWalFile(
				walFile.toFile(), WriteAheadLogCorruptedException.WalKind.CATALOG
			);
			assertEquals(1L, finishedVersions.firstVersion());
			assertEquals(4L, finishedVersions.lastVersion());
			outer.wal.close();

			outer.wal = createCatalogWriteAheadLog(continuedContent.length);
			final int[] allSizes = {2, 3, 1, 4, 2};
			readAndVerifyWal(txInMutations, allSizes, 0);
			readAndVerifyWalInReverse(txInMutations, allSizes, allSizes.length - 1);
		}

		/**
		 * The scan reads the bytes following the last transaction as the length of another one. In a trailer these
		 * are the first version of the file, and a low version makes a length that fits into the trailer. Checksums
		 * expose all of them except for version twelve: twelve bytes are the whole rest of the trailer up to its
		 * checksum, which is valid.
		 *
		 * @param computeChecksums whether the log computes and verifies checksums
		 * @throws IOException if the files cannot be prepared
		 */
		@ParameterizedTest(name = "checksums computed: {0}")
		@ValueSource(booleans = {true, false})
		@DisplayName("should not take the trailer for one more transaction, whatever version the file starts with")
		void shouldNotTakeTrailerForTransactionWhenFileStartsWithLowVersion(
			boolean computeChecksums
		) throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			final List<Integer> refusedFirstVersions = new ArrayList<>();
			for (int firstVersion = 1; firstVersion <= 2 * Long.BYTES; firstVersion++) {
				final Path folder = Files.createDirectory(outer.walDirectory.resolve("first-version-" + firstVersion));
				long walFileSizeBytes = Long.MAX_VALUE;
				if (firstVersion > 1) {
					final int[] precedingSizes = new int[firstVersion - 1];
					Arrays.fill(precedingSizes, 1);
					try (
						final CatalogWriteAheadLog log = createCatalogWriteAheadLog(
							folder, Long.MAX_VALUE, computeChecksums
						)
					) {
						writeWal(
							outer.bigOffHeapMemoryManager, precedingSizes, null, outer.isolatedWalFilePath,
							outer.observableOutputKeeper, log
						);
					}
					// the file is full, so the next transaction starts another one
					walFileSizeBytes = Files.size(folder.resolve(getWalFileName(TEST_CATALOG, 0)));
				}
				final RotationCrash rotationCrash;
				try (
					final CatalogWriteAheadLog log = createCatalogWriteAheadLog(
						folder, walFileSizeBytes, computeChecksums
					)
				) {
					writeWal(
						outer.bigOffHeapMemoryManager, new int[]{1}, null, outer.isolatedWalFilePath,
						outer.observableOutputKeeper, log
					);
					assertEquals(firstVersion, log.getFirstVersionOfCurrentWalFile(), "Precondition.");
					rotationCrash = WalRotationCrashTestSupport.captureRotationCrash(log);
				}
				final byte[] committedContent = Files.readAllBytes(rotationCrash.activeWalFile());
				rotationCrash.writeTrailer(AbstractMutationLog.WAL_TAIL_LENGTH);

				try (
					final CatalogWriteAheadLog log = createCatalogWriteAheadLog(
						folder, walFileSizeBytes, computeChecksums
					)
				) {
					assertEquals(firstVersion, log.getLastWrittenVersion());
					assertArrayEquals(committedContent, Files.readAllBytes(rotationCrash.activeWalFile()));
				} catch (WriteAheadLogCorruptedException e) {
					refusedFirstVersions.add(firstVersion);
				}
			}
			assertEquals(
				List.of(), refusedFirstVersions,
				"The start refused intact logs whose newest file begins with these versions."
			);
		}
	}

	/**
	 * A finished file is never scanned when the log opens, so damage inside it waits for the first read. The log may
	 * not react the way it does to an interrupted append in its newest file: transactions after the damage were
	 * acknowledged long ago, and cutting them off would lose them.
	 */
	@Nested
	@DisplayName("Damage inside a finished WAL file")
	class DamagedFinishedFileTests {

		@Test
		@DisplayName("should fail the read that reaches the damaged transaction and leave the file alone")
		void shouldFailReadAndKeepFileWhenTransactionInFinishedFileIsDamaged() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			outer.wal.close();
			outer.wal = createCatalogWriteAheadLogOfSmallSize();
			final int[] transactionSizes = {2, 2, 2, 10, 15, 20, 15, 10};
			final Map<Long, List<Mutation>> txInMutations = writeWal(outer.bigOffHeapMemoryManager, transactionSizes);
			final long damagedVersion = 2L;
			final long lastVersion = transactionSizes.length;
			final TransactionMutationWithLocation damagedTransaction =
				(TransactionMutationWithLocation) txInMutations.get(damagedVersion).getFirst();
			assertEquals(0, damagedTransaction.getWalFileIndex(), "Precondition: it is in the first file.");
			assertTrue(outer.wal.getWalFileIndex() > 0, "Precondition: the first file was rotated away.");
			outer.wal.close();

			final Path finishedFile = outer.walDirectory.resolve(getWalFileName(TEST_CATALOG, 0));
			try (final RandomAccessFile raf = new RandomAccessFile(finishedFile.toFile(), "rw")) {
				// the first byte of the checksum closing the last mutation of the transaction: behind it is only the
				// cumulative checksum of the transaction. Damage in the payload would fail the read as well, but
				// with an exception that depends on what the damaged bytes happen to decode to
				final long damagedPosition = damagedTransaction.getTransactionSpan().endPosition()
					- AbstractMutationLog.CUMULATIVE_CRC32_SIZE - Long.BYTES;
				raf.seek(damagedPosition);
				final int originalByte = raf.read();
				raf.seek(damagedPosition);
				raf.write(originalByte ^ 0x10);
			}
			final byte[] damagedContent = Files.readAllBytes(finishedFile);

			outer.wal = createCatalogWriteAheadLogOfSmallSize();
			assertArrayEquals(
				damagedContent, Files.readAllBytes(finishedFile),
				"The start must not shorten a finished file - transactions after the damage are intact and committed."
			);

			final List<Long> readForward = new ArrayList<>();
			assertThrows(
				EvitaInternalError.class,
				() -> collectVersions(
					outer.wal.getCommittedLiveMutationStream(1L, lastVersion, VersionSource.INTERNAL), readForward
				),
				"A read that ends quietly at the damage is taken for the end of the log."
			);
			assertEquals(List.of(1L), readForward);

			final List<Long> readBackward = new ArrayList<>();
			assertThrows(
				EvitaInternalError.class,
				() -> collectVersions(outer.wal.getCommittedReversedMutationStream(lastVersion), readBackward)
			);
			assertEquals(List.of(8L, 7L, 6L, 5L, 4L, 3L), readBackward);

			final List<Long> readBehindDamage = new ArrayList<>();
			collectVersions(
				outer.wal.getCommittedLiveMutationStream(damagedVersion + 1, lastVersion, VersionSource.INTERNAL),
				readBehindDamage
			);
			assertEquals(
				List.of(3L, 4L, 5L, 6L, 7L, 8L), readBehindDamage,
				"Transactions after the damaged one must stay readable."
			);
		}

		/** A damaged length in an older file must be reported when reverse reading reaches that file. */
		@Test
		@DisplayName("Reverse history reports a length that extends outside a finished WAL file")
		void shouldReportDamagedTransactionLengthWhenReadingBackwards() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			outer.wal.close();
			outer.wal = createCatalogWriteAheadLogOfSmallSize();
			final int[] transactionSizes = {2, 2, 2, 10, 15, 20, 15, 10};
			final Map<Long, List<Mutation>> written = writeWal(outer.bigOffHeapMemoryManager, transactionSizes);
			final TransactionMutationWithLocation damaged =
				(TransactionMutationWithLocation) written.get(2L).getFirst();
			assertEquals(0, damaged.getWalFileIndex());
			assertTrue(outer.wal.getWalFileIndex() > 0);
			outer.wal.close();

			try (final RandomAccessFile file = new RandomAccessFile(
				outer.walDirectory.resolve(getWalFileName(TEST_CATALOG, 0)).toFile(), "rw"
			)) {
				file.seek(damaged.getTransactionSpan().startingPosition());
				file.write(new byte[]{0, 0, 16, 0});
			}

			outer.wal = createCatalogWriteAheadLogOfSmallSize();
			final List<Long> versions = new ArrayList<>();
			assertThrows(
				WriteAheadLogCorruptedException.class,
				() -> collectVersions(outer.wal.getCommittedReversedMutationStream(transactionSizes.length), versions),
				() -> "History ended after reading " + versions
			);
		}
	}

	/**
	 * Nested tests for transaction lookup functionality.
	 */
	@Nested
	@DisplayName("Transaction Lookup Tests")
	class TransactionLookupTests {

		@Test
		@DisplayName("should find proper transaction UUID")
		void shouldFindProperTransactionUUID() {
			final int[] aFewTransactions = {1, 2, 3, 2, 1};
			final Map<Long, List<Mutation>> txInMutations = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, aFewTransactions);

			for (int i = 1; i < aFewTransactions.length; i++) {
				final List<Mutation> mutations = txInMutations.get((long) i);
				final List<Mutation> nextMutations = txInMutations.get((long) i + 1);
				final TransactionMutationWithLocation transactionMutation =
					(TransactionMutationWithLocation) mutations.getFirst();
				final Optional<TransactionMutationWithWalFileReference> txId = CatalogWriteAheadLogIntegrationTest.this.wal.getFirstNonProcessedTransaction(
					new LogFileRecordReference(
						index -> CatalogPersistenceService.getWalFileName(TEST_CATALOG, index),
						transactionMutation.getWalFileIndex(),
						transactionMutation.getTransactionSpan(),
						transactionMutation.getCumulativeChecksumOrThrow()
					)
				);
				assertTrue(txId.isPresent());
				assertInstanceOf(TransactionMutation.class, nextMutations.getFirst());
				assertTransactionMutationEquals((TransactionMutation) nextMutations.getFirst(), txId.get().transactionMutation());
			}

			// last transaction must return empty value (there is no next transaction to transition to)
			final List<Mutation> mutations = txInMutations.get((long) aFewTransactions.length);
			final TransactionMutationWithLocation transactionMutation = (TransactionMutationWithLocation) mutations.getFirst();
			final Optional<TransactionMutationWithWalFileReference> txId = CatalogWriteAheadLogIntegrationTest.this.wal.getFirstNonProcessedTransaction(
				new LogFileRecordReference(
					index -> CatalogPersistenceService.getWalFileName(TEST_CATALOG, index),
					transactionMutation.getWalFileIndex(),
					transactionMutation.getTransactionSpan(),
					transactionMutation.getCumulativeChecksumOrThrow()
				)
			);
			assertFalse(txId.isPresent());
		}
	}

	/**
	 * Reproduces a reader advancing past an already-delivered transaction into a next transaction record
	 * that is genuinely truncated or underflowing — the same shape of failure a reader would hit if it
	 * observed a concurrent, in-progress write mid-flush. The corruption is a real Kryo-level buffer
	 * underflow during deserialization (not merely a coarse length pre-check failure), triggered while
	 * {@link MutationSupplier#get()} advances past an already-delivered transaction to look for the next
	 * one.
	 */
	@Nested
	@DisplayName("Forward-read visibility race: advancing into a genuinely underflowing transaction")
	class MisalignedReadSwallowTests {

		/**
		 * Writes two genuine transactions (real entity mutations, not synthetic bytes), then corrupts
		 * transaction 2's on-disk record surgically: its 4-byte content-length prefix is overwritten
		 * with a small LIE, and the file is truncated to exactly match that lie. This makes the coarse
		 * length pre-check that gates deserialization pass — a plausible content length, with enough raw
		 * bytes on disk per that (lying) declaration — while the REAL, unmodified leading bytes of
		 * transaction 2's serialized {@code TransactionMutation} genuinely run out mid-deserialization,
		 * because a `TransactionMutation` needs far more than a handful of bytes (a UUID alone is 16).
		 * This is a deterministic stand-in for what a torn/partially-visible concurrent write of
		 * transaction 2 would look like to a reader mid-scan.
		 *
		 * Transaction 1 is left completely untouched and must be delivered in full. Only reading
		 * PAST it — advancing into transaction 2 inside {@link MutationSupplier#get()}'s
		 * checksum-validation-and-advancement step — hits the corruption.
		 */
		@Test
		@DisplayName("must not silently end the stream when advancing into a genuinely underflowing transaction")
		void shouldNotSilentlyEndStreamWhenAdvancingIntoAGenuinelyUnderflowingTransaction() throws IOException {
			final int[] txSizes = {2, 3};
			final Map<Long, List<Mutation>> txInMutations = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, txSizes
			);

			final TransactionMutationWithLocation tx2Location =
				(TransactionMutationWithLocation) txInMutations.get(2L).getFirst();
			final long tx2Start = tx2Location.getTransactionSpan().startingPosition();

			// lie about transaction 2's declared content length so the coarse length pre-check is satisfied by a
			// handful of genuine (unmodified) leading bytes, then truncate the file to match the lie - Kryo will
			// start deserializing real bytes and run out part-way through, exactly like a torn concurrent write
			// would look
			falsifyContentLengthPrefix(tx2Start);
			truncateWalFileTo(
				tx2Start + 4 + LYING_CONTENT_LENGTH + AbstractMutationLog.CUMULATIVE_CRC32_SIZE
			);

			List<CatalogBoundMutation> mutations = null;
			Exception thrown = null;
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
					.getCommittedLiveMutationStream(1L, 2L, VersionSource.INTERNAL)
			) {
				mutations = stream.toList();
			} catch (Exception ex) {
				thrown = ex;
			}

			assertNotNull(
				thrown,
				"getCommittedLiveMutationStream(1, 2) silently ended the " +
					"stream after " + (mutations == null ? "?" : mutations.size()) + " element(s) " +
					"(transaction 1 only) instead of surfacing the read failure it hit while advancing " +
					"into transaction 2's genuinely underflowing header. A broad catch-and-return-null " +
					"around the checksum-validation-and-advancement step swallowed whatever underflow or " +
					"deserialization error the buffered input produced and reported an exhausted stream " +
					"instead of a failure. A caller that already believes the requested version was " +
					"durably written cannot distinguish this from \"nothing more to process\" and would " +
					"silently finalize at a stale version instead of retrying or failing loudly."
			);
		}

		/**
		 * The same genuine underflow as above, met one method earlier. The supplier's constructor scans forward
		 * for the version it is given, so asking to START at the corrupted transaction runs the failure inside
		 * the constructor rather than inside {@link MutationSupplier#get()}.
		 *
		 * That path used to catch `java.nio.BufferUnderflowException`, which nothing on it can raise - a short
		 * fill arrives as {@link com.esotericsoftware.kryo.KryoException}. So the raw Kryo failure escaped the
		 * constructor unconverted, and since nothing escapes a constructor that throws, it took the pooled Kryo
		 * and the open file with it. Both halves are asserted: a version the engine named must come back as this
		 * WAL's own corruption verdict, and the pool must come back whole.
		 */
		@Test
		@DisplayName("must report a named version loudly - and release the Kryo - when the constructor's scan underflows")
		void shouldReportNamedVersionAndReleaseKryoWhenConstructorScanUnderflows() throws IOException {
			final int[] txSizes = {2, 3};
			final Map<Long, List<Mutation>> txInMutations = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, txSizes
			);

			final TransactionMutationWithLocation tx2Location =
				(TransactionMutationWithLocation) txInMutations.get(2L).getFirst();
			final long tx2Start = tx2Location.getTransactionSpan().startingPosition();
			falsifyContentLengthPrefix(tx2Start);
			truncateWalFileTo(
				tx2Start + 4 + LYING_CONTENT_LENGTH + AbstractMutationLog.CUMULATIVE_CRC32_SIZE
			);

			// prime the pool so its free count is a stable, non-zero baseline - a leak shows up as one Kryo fewer
			// afterwards, which a zero baseline cannot tell apart from "never pooled in the first place"
			final Pool<Kryo> pool = CatalogWriteAheadLogIntegrationTest.this.catalogKryoPool;
			pool.free(pool.obtain());
			final int freeBefore = pool.getFree();
			assertTrue(
				freeBefore > 0,
				"The pooled-Kryo baseline is zero, so the leak assertion below could not fail however the " +
					"constructor behaved. The test would pass without testing anything."
			);

			Exception thrown = null;
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
					.getCommittedLiveMutationStream(2L, 2L, VersionSource.INTERNAL)
			) {
				stream.forEach(it -> {
				});
			} catch (Exception ex) {
				thrown = ex;
			}

			assertNotNull(
				thrown,
				"A read that named catalog version 2 ended silently although the transaction carrying that " +
					"version underflows mid-record. The caller has been told that version is durably written, so " +
					"an exhausted stream reads to it as \"nothing left to process\"."
			);
			assertInstanceOf(
				WriteAheadLogCorruptedException.class,
				thrown,
				"The constructor handed back the raw deserialization failure instead of this WAL's own " +
					"corruption verdict for a version the engine named. Observed: " + thrown
			);
			assertEquals(
				freeBefore, pool.getFree(),
				"The constructor failed without handing its Kryo back to the pool. Nothing escapes a " +
					"constructor that throws, so close() never runs for that instance: the pool then builds a " +
					"fresh one for the next read, and the leak quietly multiplies the Kryo instances a writer " +
					"and its readers are sharing."
			);
		}
	}

	/**
	 * Pins the version bound a caller names when it asks for a live mutation stream.
	 *
	 * `getCommittedLiveMutationStream(start, requested)` carries two promises at once: the requested transaction
	 * is durably written (which licenses delivering a record whose trailing checksum has not landed yet), and the
	 * stream stops at it. The second one is the easier to lose, because every other test in the repository asks
	 * for a version at or past the end of the file, where stopping at it and running out of data are the same
	 * outcome. These tests ask for one strictly short of the end, where they are not.
	 */
	@Nested
	@DisplayName("Live mutation stream: the requested version is an upper bound, not a hint")
	class LiveMutationStreamBoundsTests {

		@Test
		@DisplayName("must stop at the requested version even when later transactions are on disk")
		void shouldStopAtTheRequestedVersionWhenLaterTransactionsExist() {
			final int[] transactionSizes = {2, 3, 4, 3, 2};
			writeWal(CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes);

			final long requestedVersion = 3L;
			final List<Long> deliveredVersions = new ArrayList<>(transactionSizes.length);
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
					.getCommittedLiveMutationStream(1L, requestedVersion, VersionSource.INTERNAL)
			) {
				stream.forEach(
					mutation -> {
						if (mutation instanceof TransactionMutation transactionMutation) {
							deliveredVersions.add(transactionMutation.getVersion());
						}
					}
				);
			}

			assertEquals(
				List.of(1L, 2L, 3L),
				deliveredVersions,
				"getCommittedLiveMutationStream(1, " + requestedVersion + ") did not stop at the version it was " +
					"asked for even though transactions 4 and 5 are fully durable behind it. The requested " +
					"version is the caller's assertion about what it knows to be written, not a floor: a caller " +
					"that receives transactions past it advances its own pointer beyond what it was prepared to " +
					"process."
			);
		}
	}

	/**
	 * Tests for the content-length consistency check in
	 * {@link io.evitadb.store.wal.supplier.AbstractMutationSupplier#readAndRecordTransactionMutation(long, long)}.
	 *
	 * The check compares the transaction's 4-byte framing prefix against the leading record's own declared
	 * length plus the declared size of the individual mutations.
	 *
	 * The check was once believed to be met routinely by a reader tailing a live WAL - that such a reader had
	 * read a prefix the writer had not finished backing with bytes - and that it therefore had to learn to tell
	 * an unfinished append from real damage. It does not: the writer
	 * emits the 4-byte prefix and the whole leading record from one buffer in a single write loop, and a file
	 * too short for the transaction is rejected by an earlier guard - so a mismatch reaching this point means
	 * the bytes are all present and disagree. The real cause was a reader miscounting its own buffer, fixed in
	 * {@link io.evitadb.store.kryo.ObservableInput}. What remains to be tested here is simply that genuine
	 * corruption still fails loudly.
	 *
	 * The test drives {@link CatalogWriteAheadLog#getCommittedMutationStream(long)} positioned so the mismatch
	 * is met while the supplier's constructor scans for the requested version - the one path on which the
	 * outcome is externally observable: the constructor ends quietly only for a premature end reported as a
	 * {@link com.esotericsoftware.kryo.KryoException}, so a premise violation still escapes it, while
	 * `MutationSupplier#get()` swallows everything into a graceful end-of-stream.
	 */
	@Nested
	@DisplayName("Content-length mismatch must fail loudly")
	class ContentLengthMismatchTests {
		/**
		 * Writes three transactions and returns the on-disk span of the last one, whose prefix the tests then
		 * falsify. The last transaction is used so that truncating the file cannot damage any other.
		 */
		@Nonnull
		private TransactionMutationWithLocation writeThreeTransactionsAndReturnLastSpan() {
			final int[] txSizes = {2, 3, 4};
			final Map<Long, List<Mutation>> txInMutations = writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, txSizes
			);
			return (TransactionMutationWithLocation) txInMutations.get((long) txSizes.length).getFirst();
		}

		@Test
		@DisplayName("must still fail loudly when the whole transaction is present and the prefix disagrees")
		void shouldStillFailWhenContentLengthDisagreesOnAFullyVisibleTransaction() throws IOException {
			final TransactionMutationWithLocation lastTx = writeThreeTransactionsAndReturnLastSpan();

			// The file is left wholly intact - every byte the leading record declares is on disk - so the
			// falsified prefix contradicts a record that passed its own length and CRC32C checks, which no
			// concurrent append can explain.
			falsifyContentLengthPrefix(lastTx.getTransactionSpan().startingPosition());

			Exception thrown = null;
			try (
				final Stream<CatalogBoundMutation> stream = CatalogWriteAheadLogIntegrationTest.this.wal
					.getCommittedMutationStream(lastTx.getVersion())
			) {
				stream.forEach(it -> {
				});
			} catch (Exception ex) {
				thrown = ex;
			}

			assertNotNull(
				thrown,
				"A content-length prefix that disagrees with a fully-visible transaction was accepted " +
					"silently. This is genuine corruption - durable bytes contradicting a record that passed " +
					"its own length and checksum checks - and it must stay loud: the premise here is the only " +
					"thing standing between a damaged WAL and a clean-looking end-of-stream."
			);
			// Naming the class and the message is the whole point. Falsifying the prefix also poisons the
			// cumulative checksum, so a WriteAheadLogCorruptedException raised later by the trailing-checksum
			// comparison would satisfy a bare assertNotNull while saying nothing about the premise under test -
			// and WHICH error class a WAL read mints is precisely what is under test.
			assertInstanceOf(
				GenericEvitaInternalError.class,
				thrown,
				"The content-length premise no longer decides this read - something else failed first, so the " +
					"guard this test exists for was never reached. Observed: " + thrown
			);
			assertTrue(
				thrown.getMessage() != null && thrown.getMessage().contains("Invalid WAL file on position"),
				"The failure did not come from the content-length premise in " +
					"AbstractMutationSupplier#readAndRecordTransactionMutation. Observed message: " +
					thrown.getMessage()
			);
		}
	}

	/**
	 * Nested tests for timestamp reporting functionality.
	 */
	@Nested
	@DisplayName("Timestamp Reporting Tests")
	class TimestampReportingTests {

		@Test
		@DisplayName("should correctly report first available timestamp")
		void shouldCorrectlyReportFirstAvailableTimestamp() throws IOException {
			CatalogWriteAheadLogIntegrationTest.this.wal.close();
			CatalogWriteAheadLogIntegrationTest.this.wal = createCatalogWriteAheadLogOfSmallSize();

			final int justEnoughSize = 20;
			final int[] transactionSizes = new int[7];
			Arrays.fill(transactionSizes, justEnoughSize);

			final OffsetDateTime initialTimestamp = OffsetDateTime.now();
			writeWal(
				CatalogWriteAheadLogIntegrationTest.this.bigOffHeapMemoryManager, transactionSizes, initialTimestamp,
				CatalogWriteAheadLogIntegrationTest.this.isolatedWalFilePath,
				CatalogWriteAheadLogIntegrationTest.this.observableOutputKeeper, CatalogWriteAheadLogIntegrationTest.this.wal
			);
			CatalogWriteAheadLogIntegrationTest.this.wal.walProcessedUntil(Long.MAX_VALUE);
			CatalogWriteAheadLogIntegrationTest.this.wal.removeWalFiles();

			// only one call would occur with the latest version possible
			assertEquals(1, CatalogWriteAheadLogIntegrationTest.this.offsetConsumer.getCatalogVersions().size());
			assertEquals(3, CatalogWriteAheadLogIntegrationTest.this.offsetConsumer.getCatalogVersions().getFirst());
		}
	}

	/**
	 * Compares two {@link TransactionMutation} instances by their logical transaction
	 * fields only, ignoring location-specific fields like {@code transactionSpan} and
	 * {@code walFileIndex} that may differ between write and read.
	 */
	private static void assertTransactionMutationEquals(
		@Nonnull TransactionMutation expected,
		@Nonnull TransactionMutation actual
	) {
		assertEquals(expected.getTransactionId(), actual.getTransactionId());
		assertEquals(expected.getVersion(), actual.getVersion());
		assertEquals(expected.getMutationCount(), actual.getMutationCount());
		assertEquals(expected.getWalSizeInBytes(), actual.getWalSizeInBytes());
		assertEquals(expected.getCommitTimestamp(), actual.getCommitTimestamp());
	}

	/**
	 * Tests reading a WAL whose records are compressed.
	 *
	 * The WAL reader checks every transaction's framing prefix against the size it measured for the leading
	 * {@link TransactionMutation} record, measured as the difference of {@link io.evitadb.store.kryo.ObservableInput}
	 * stream offsets. When the compressed leading record straddles the end of the reader's raw buffer, the inflater
	 * refills that buffer in the middle of the record - and the stream offset restored after the record once
	 * forgot the bytes the refill discarded. The intact file was then refused as `Invalid WAL file on position`,
	 * which a greedy forward read (CDC catch-up) reported as a silent early end of the stream.
	 *
	 * Only a sequential advance into the next transaction can meet the straddle - a reader seeking to a
	 * transaction starts its buffer at that transaction - so the WAL must hold enough transactions for the
	 * leading records to land across the buffer's edge several times; with the fixed seed below they do.
	 */
	@Nested
	@DisplayName("Compressed WAL Tests")
	class CompressedWalTests {
		/**
		 * Words the compressible payloads are assembled from - a small vocabulary deflates well, so the mutations
		 * and the leading transaction records keep their compression bit.
		 */
		private static final String[] VOCABULARY = {
			"product", "variant", "price", "stock", "category", "brand", "attribute", "reference", "locale",
			"currency", "delivery", "warranty", "color", "material", "dimensions", "weight", "the", "and", "with"
		};
		/**
		 * Number of transactions written - enough for the leading records to straddle the reader's raw buffer edge
		 * repeatedly.
		 */
		private static final int TRANSACTION_COUNT = 1_500;

		@Test
		@DisplayName("should read every transaction forward when compressed leading records span raw buffer refills")
		void shouldReadCompressedWalForwardAcrossRawBufferRefills() throws IOException {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			outer.wal.close();
			outer.wal = new CatalogWriteAheadLog(
				0L,
				TEST_CATALOG,
				new LogFileRecordReference(index -> getWalFileName(TEST_CATALOG, index)),
				outer.walDirectory,
				outer.catalogKryoPool,
				new StorageSettings(
					StorageOptions.builder().compress(true).build(),
					TransactionOptions.builder().walFileSizeBytes(Long.MAX_VALUE).build()
				),
				Mockito.mock(Scheduler.class),
				outer.offsetConsumer
			);

			final Map<Long, List<Mutation>> txInMutations = writeCompressibleTransactions(new Random(1687L));

			// a reader that names the version it expects must deliver every transaction, or fail loudly
			final List<Long> deliveredVersions = new ArrayList<>(TRANSACTION_COUNT);
			try (
				final Stream<CatalogBoundMutation> stream = outer.wal.getCommittedLiveMutationStream(
					1L, TRANSACTION_COUNT, VersionSource.INTERNAL
				)
			) {
				final Iterator<CatalogBoundMutation> it = stream.iterator();
				while (it.hasNext()) {
					final TransactionMutation txMutation = assertInstanceOf(TransactionMutation.class, it.next());
					final List<Mutation> written = txInMutations.get(txMutation.getVersion());
					assertTransactionMutationEquals((TransactionMutation) written.getFirst(), txMutation);
					for (int i = 1; i <= txMutation.getMutationCount(); i++) {
						assertEquals(written.get(i), it.next(), "Mutation " + i + " of transaction " + txMutation.getVersion());
					}
					deliveredVersions.add(txMutation.getVersion());
				}
			}
			assertEquals(TRANSACTION_COUNT, deliveredVersions.size());
			assertEquals(TRANSACTION_COUNT, deliveredVersions.getLast());

			// the greedy read CDC catches up with must not end early either - it turns every failure into an end
			try (final Stream<CatalogBoundMutation> stream = outer.wal.getCommittedMutationStream(1L)) {
				assertEquals(
					TRANSACTION_COUNT,
					stream.filter(TransactionMutation.class::isInstance).count(),
					"The greedy forward read ended before the last transaction of an intact WAL."
				);
			}
		}

		/**
		 * Writes {@link #TRANSACTION_COUNT} transactions of one to three compressible upsert mutations each. Every
		 * transaction gets its own isolated WAL handle, as in production, and a fixed id and timestamp, so the WAL
		 * bytes - and with them the buffer edges the test depends on - are the same in every run.
		 *
		 * @param random seeded random number generator shaping the transactions
		 * @return written mutations by catalog version, the leading transaction mutation first
		 */
		@Nonnull
		private Map<Long, List<Mutation>> writeCompressibleTransactions(@Nonnull Random random) {
			final CatalogWriteAheadLogIntegrationTest outer = CatalogWriteAheadLogIntegrationTest.this;
			final Map<Long, List<Mutation>> txInMutations = CollectionUtils.createHashMap(TRANSACTION_COUNT);
			final OffsetDateTime firstTimestamp = OffsetDateTime.of(2026, 10, 1, 12, 0, 0, 0, ZoneOffset.UTC);
			for (int i = 0; i < TRANSACTION_COUNT; i++) {
				final long version = i + 1;
				final List<Mutation> mutations = new ArrayList<>(4);
				final DefaultIsolatedWalService isolatedWal = new DefaultIsolatedWalService(
					TEST_CATALOG,
					new UUID(0L, version),
					new ConflictResolution(ConflictPolicy.NONE),
					KryoFactory.createKryo(WalKryoConfigurer.INSTANCE),
					new WriteOnlyOffHeapWithFileBackupHandle(
						outer.walDirectory.resolve("isolatedWal-" + version + ".tmp"),
						StorageOptions.DEFAULT_OUTPUT_BUFFER_SIZE,
						false,
						outer.observableOutputKeeper,
						outer.bigOffHeapMemoryManager,
						Crc32CChecksumFactory.INSTANCE,
						ZipCompressionFactory.INSTANCE
					)
				);
				try {
					final int mutationCount = 1 + random.nextInt(3);
					for (int m = 1; m <= mutationCount; m++) {
						final Mutation mutation = new EntityUpsertMutation(
							"product", m, EntityExistence.MAY_EXIST,
							new UpsertAttributeMutation(
								"description", Locale.ENGLISH, generateCompressibleText(10 + random.nextInt(3_000), random)
							)
						);
						isolatedWal.write(version, mutation);
						mutations.add(mutation);
					}
					final OffHeapWithFileBackupReference walReference = isolatedWal.getWalReference();
					final TransactionMutation txMutation = new TransactionMutation(
						new UUID(1L, version), version, mutations.size(), walReference.getContentLength(),
						firstTimestamp.plusSeconds(i)
					);
					outer.wal.append(txMutation, walReference);
					mutations.addFirst(txMutation);
				} finally {
					isolatedWal.close();
				}
				txInMutations.put(version, mutations);
			}
			return txInMutations;
		}

		/**
		 * Generates text of words from {@link #VOCABULARY} that deflates well.
		 *
		 * @param length minimal length of the generated text
		 * @param random random number generator picking the words
		 * @return compressible text at least `length` characters long
		 */
		@Nonnull
		private static String generateCompressibleText(int length, @Nonnull Random random) {
			final StringBuilder sb = new StringBuilder(length + 16);
			while (sb.length() < length) {
				sb.append(VOCABULARY[random.nextInt(VOCABULARY.length)]).append(' ');
			}
			return sb.toString();
		}
	}

	/**
	 * Mock consumer for catalog version updates.
	 */
	private static class MockCatalogVersionConsumer implements LongConsumer {
		@Getter
		private final List<Long> catalogVersions = new LinkedList<>();

		@Override
		public void accept(long value) {
			this.catalogVersions.add(value);
		}
	}
}
