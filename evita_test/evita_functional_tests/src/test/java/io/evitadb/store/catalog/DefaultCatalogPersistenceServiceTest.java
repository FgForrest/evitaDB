/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.esotericsoftware.kryo.Kryo;
import io.evitadb.api.CatalogVersionPin;
import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TrafficRecordingOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.EntityTypeAlreadyPresentInCatalogSchemaException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.observability.trace.DefaultTracingContext;
import io.evitadb.api.proxy.mock.EmptyEntitySchemaAccessor;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.mutation.EngineMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.progress.ProgressRecord;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.ModifyCatalogSchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.TimeFlow;
import io.evitadb.core.Evita;
import io.evitadb.core.buffer.WarmUpDataStoreMemoryBuffer;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.executor.ImmediateExecutorService;
import io.evitadb.core.executor.ImmediateScheduledThreadPoolExecutor;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.core.sequence.SequenceService;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.core.traffic.TrafficRecordingEngine;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.InvalidClassifierFormatException;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.TaskStatus.TaskSimplifiedState;
import io.evitadb.export.LogEventHook;
import io.evitadb.export.file.ExportFileService;
import io.evitadb.export.file.configuration.FileSystemExportOptions;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.mutation.local.MissingHistogramValueBehavior;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.CatalogSchemaStoragePart;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.catalog.task.BackupTask;
import io.evitadb.store.checksum.ChecksumFactory;
import io.evitadb.store.checksum.Crc32CChecksumFactory;
import io.evitadb.store.compression.CompressionFactory;
import io.evitadb.store.exception.BootstrapFileNotFound;
import io.evitadb.store.exception.DirectoryNotEmptyException;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.exception.CorruptedRecordException;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.OffHeapWithFileBackupReference;
import io.evitadb.store.offsetIndex.io.ReadOnlyFileHandle;
import io.evitadb.store.offsetIndex.io.ReadOnlyHandle;
import io.evitadb.store.offsetIndex.io.WriteOnlyOffHeapWithFileBackupHandle;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.wal.AbstractMutationLog;
import io.evitadb.store.wal.WalKryoConfigurer;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.TestConstants;
import io.evitadb.test.generator.DataGenerator;
import io.evitadb.test.utils.ReflectionUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.NamingConvention;
import io.evitadb.utils.UUIDUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongFunction;
import java.util.function.ObjLongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.CATALOG_FILE_SUFFIX;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.WAL_FILE_SUFFIX;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getCatalogBootstrapFileName;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getCatalogDataStoreFileNamePattern;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getIndexFromCatalogFileName;
import static io.evitadb.store.catalog.DefaultCatalogPersistenceService.countObsoletePersistenceServices;
import static io.evitadb.store.catalog.DefaultCatalogPersistenceService.deserializeCatalogBootstrapRecord;
import static io.evitadb.store.catalog.DefaultCatalogPersistenceService.getCatalogBootstrapForSpecificMoment;
import static io.evitadb.store.catalog.DefaultIsolatedWalServiceTest.DATA_MUTATION_EXAMPLE;
import static io.evitadb.store.catalog.DefaultIsolatedWalServiceTest.SCHEMA_MUTATION_EXAMPLE;
import static io.evitadb.test.Assertions.assertExactlyEquals;
import static io.evitadb.test.TestTags.MANAGEMENT;
import static io.evitadb.test.TestTags.STORAGE;
import static io.evitadb.utils.ArrayUtils.computeInsertPositionOfLongInOrderedArray;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * This test verifies contract of {@link CatalogPersistenceService}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Tag(STORAGE)
@Tag(MANAGEMENT)
@DisplayName("Catalog persistence service")
class DefaultCatalogPersistenceServiceTest implements EvitaTestSupport {
	public static final CatalogSchema CATALOG_SCHEMA = CatalogSchema._internalBuild(TEST_CATALOG, NamingConvention.generate(TestConstants.TEST_CATALOG), null, EnumSet.allOf(CatalogEvolutionMode.class), EmptyEntitySchemaAccessor.INSTANCE);
	public static final String DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST = "defaultCatalogPersistenceServiceTest";
	public static final String TX_DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST = "txDefaultCatalogPersistenceServiceTest";
	private static final String RENAMED_CATALOG = "somethingElse";
	private static final SealedCatalogSchema SEALED_CATALOG_SCHEMA = new CatalogSchemaDecorator(CATALOG_SCHEMA);
	private final DataGenerator dataGenerator = new DataGenerator();
	private final SequenceService sequenceService = new SequenceService();

	private final UUID catalogId = UUID.randomUUID();
	private final UUID transactionId = UUID.randomUUID();
	private final Path walFile = getTestDirectory().resolve(this.transactionId.toString());
	private final Kryo kryo = KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
	private final ObservableOutputKeeper observableOutputKeeper = ObservableOutputKeeper._internalBuild(
		Mockito.mock(Scheduler.class)
	);
	private final WriteOnlyOffHeapWithFileBackupHandle writeHandle = new WriteOnlyOffHeapWithFileBackupHandle(
		getTestDirectory().resolve(this.transactionId.toString()),
		StorageOptions.DEFAULT_OUTPUT_BUFFER_SIZE,
		false,
		this.observableOutputKeeper,
		new CatalogOffHeapMemoryManager(TEST_CATALOG, 512, 1, ChecksumFactory.NO_OP),
		ChecksumFactory.NO_OP,
		CompressionFactory.NO_COMPRESSION
	);
	private final DefaultIsolatedWalService walService = new DefaultIsolatedWalService(
		TEST_CATALOG,
		this.transactionId,
		new ConflictResolution(ConflictPolicy.NONE),
		this.kryo,
		this.writeHandle
	);

	@Nonnull
	private static Catalog getMockCatalog(SealedCatalogSchema catalogSchema, @Nonnull SealedEntitySchema schema) {
		final Catalog mockCatalog = mock(Catalog.class);
		when(mockCatalog.getAttributeNormalizationResolver()).thenReturn(AttributeNormalizationResolver.LEGACY_NFD);
		when(mockCatalog.getAnalysisStepRegistry()).thenReturn(new AnalysisStepRegistry());
		when(mockCatalog.getGlobalAttributeNormalizationRows()).thenReturn(Map.of());
		when(mockCatalog.getSchema()).thenReturn(catalogSchema);
		when(mockCatalog.getEntitySchema(schema.getName())).thenReturn(of(schema));
		// every session write reads the configured policy when it starts; this is the engine's default
		when(mockCatalog.getMissingHistogramValueBehavior()).thenReturn(MissingHistogramValueBehavior.REFUSE);
		when(mockCatalog.getEntityIndexIfExists(ArgumentMatchers.eq(schema.getName()), any(EntityIndexKey.class), any(Class.class))).thenReturn(empty());
		return mockCatalog;
	}

	private static void trimAndCheck(
		@Nonnull DefaultCatalogPersistenceService ioService,
		long sinceCatalogVersion,
		int expectedVersion,
		int expectedCount
	) {
		ioService.trimBootstrapFile(sinceCatalogVersion);

		final PaginatedList<MaterializedVersionBlock> catalogVersions = ioService.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 1, 20);
		final MaterializedVersionBlock firstRecord = catalogVersions.getData().getFirst();
		assertEquals(sinceCatalogVersion, firstRecord.endVersion());
		assertEquals(expectedVersion, firstRecord.endVersion());
		assertEquals(expectedCount, catalogVersions.getTotalRecordCount());
	}

	@Nonnull
	private TrafficRecordingEngine createTrafficRecordingEngine(@Nonnull SealedCatalogSchema catalogSchema) {
		final TestPaths paths = createTestPaths("DefaultCatalogPersistenceServiceTest_traffic");
		final StorageOptions storageOptions = StorageOptions.builder()
			.storageDirectory(paths.storage())
			.workDirectory(paths.work())
			.build();
		return new TrafficRecordingEngine(
			catalogSchema.getName(),
			CatalogState.WARMING_UP,
			DefaultTracingContext.INSTANCE,
			newTestEvitaConfigurationBuilder(paths)
				.storage(storageOptions)
				.server(
					ServerOptions.builder()
						.trafficRecording(
							TrafficRecordingOptions.builder()
								.build()
						).build()
				)
				.build(),
			new FileManagementService(storageOptions),
			Mockito.mock(Scheduler.class)
		);
	}

	@BeforeEach
	public void setUp() throws IOException {
		final Path resolve = getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST);
		resolve.toFile().mkdirs();
	}

	@AfterEach
	void tearDown() throws IOException {
		// `CURRENT_TIME_MILLIS` is thread-scoped, which stops a pinned clock reaching tests running *concurrently* -
		// but not tests running *later*: surefire uses one reused fork and the parallel engine hands the same worker
		// thread to test after test, so a pin left behind here is inherited by whatever runs next on this thread.
		// Clear unconditionally rather than only in the tests that currently pin it, so a future test that forgets
		// its own restore cannot leak either.
		DefaultCatalogPersistenceService.CURRENT_TIME_MILLIS.remove();
		this.walService.close();
		this.observableOutputKeeper.close();
		final File file = this.walFile.toFile();
		if (file.exists()) {
			fail("File " + file + " should not exist after close!");
		}
		cleanTestSubDirectory(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST);
	}

	@Test
	void shouldSerializeAndDeserializeCatalogHeader() {
		final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
			SEALED_CATALOG_SCHEMA.getName(),
			new CatalogFolderId(SEALED_CATALOG_SCHEMA.getName()),
			getStorageOptions(),
			getTransactionOptions(),
			Mockito.mock(Scheduler.class),
			Mockito.mock(ExportFileService.class)
		);

		ioService.getStoragePartPersistenceService(0L)
			.putStoragePart(0L, new CatalogSchemaStoragePart(CATALOG_SCHEMA));

		final EvitaSession mockSession = mock(EvitaSession.class);
		when(mockSession.getCatalogSchema()).thenReturn(SEALED_CATALOG_SCHEMA);

		final EntityCollection brandCollection = constructEntityCollectionWithSomeEntities(
			ioService, SEALED_CATALOG_SCHEMA, this.dataGenerator.getSampleBrandSchema(mockSession, EntitySchemaBuilder::toInstance), 1
		);
		final EntityCollection storeCollection = constructEntityCollectionWithSomeEntities(
			ioService, SEALED_CATALOG_SCHEMA, this.dataGenerator.getSampleStoreSchema(mockSession, EntitySchemaBuilder::toInstance), 2
		);
		final EntityCollection productCollection = constructEntityCollectionWithSomeEntities(
			ioService, SEALED_CATALOG_SCHEMA, this.dataGenerator.getSampleProductSchema(mockSession, EntitySchemaBuilder::toInstance), 3
		);

		final List<EntityCollectionFileHeader> entityHeaders = new ArrayList<>(3);
		entityHeaders.add((EntityCollectionFileHeader) productCollection.flush().header());
		entityHeaders.add((EntityCollectionFileHeader) brandCollection.flush().header());
		entityHeaders.add((EntityCollectionFileHeader) storeCollection.flush().header());

		// try to serialize
		ioService.storeHeader(
			this.catalogId,
			CatalogState.WARMING_UP,
			0,
			0,
			null,
			entityHeaders,
			new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
		);

		// try to deserialize again
		final CatalogHeader catalogHeader = ioService.getCatalogHeader(0L);

		assertNotNull(catalogHeader);
		final Map<String, CollectionFileReference> entityTypesIndex = catalogHeader.collectionFileIndex();
		assertEquals(3, entityTypesIndex.size());

		assertEntityCollectionsHaveIdenticalContent(ioService, SEALED_CATALOG_SCHEMA, brandCollection, ioService.getEntityCollectionHeader(0L, entityTypesIndex.get(Entities.BRAND).entityTypePrimaryKey()));
		assertEntityCollectionsHaveIdenticalContent(ioService, SEALED_CATALOG_SCHEMA, storeCollection, ioService.getEntityCollectionHeader(0L, entityTypesIndex.get(Entities.STORE).entityTypePrimaryKey()));
		assertEntityCollectionsHaveIdenticalContent(ioService, SEALED_CATALOG_SCHEMA, productCollection, ioService.getEntityCollectionHeader(0L, entityTypesIndex.get(Entities.PRODUCT).entityTypePrimaryKey()));

		ioService.close();
	}

	/** Collection rename allocation against an existing destination generation. */
	@Nested
	@DisplayName("Collection rename file generations")
	class CollectionRenameFileGenerationTest {
		private static final String SOURCE_NAME = "RenameSource";
		private static final String TARGET_NAME = "RenameTarget";

		/** A live rename chooses a new generation and preserves the existing file byte for byte. */
		@Test
		@DisplayName("should skip an occupied destination generation when renaming an ALIVE collection")
		void shouldUseFreeGenerationForAliveRename() throws IOException {
			final TestPaths paths = createTestPaths("CollectionRenameFileGenerationAlive");
			try (final Evita engine = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
				final OccupiedDestination occupied = occupyRenameDestination(engine, true);
				assertRenameSkipsOccupiedGeneration(
					occupied,
					() -> occupied.storage().replaceCollectionWith(
						occupied.renameVersion(), SOURCE_NAME, occupied.source().entityTypePrimaryKey(), TARGET_NAME
					).getEntityCollectionHeader()
				);
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/** A warm-up rename runs through a session and publishes the generation it picked past the occupied one. */
		@Test
		@DisplayName("should skip an occupied destination generation when renaming a WARMING_UP collection")
		void shouldUseFreeGenerationForWarmUpRename() throws IOException {
			final TestPaths paths = createTestPaths("CollectionRenameFileGenerationWarmUp");
			try (final Evita engine = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
				final OccupiedDestination occupied = occupyRenameDestination(engine, false);
				assertRenameSkipsOccupiedGeneration(
					occupied,
					() -> {
						engine.updateCatalog(TEST_CATALOG, session -> {
							assertTrue(session.renameCollection(SOURCE_NAME, TARGET_NAME));
						});
						final Catalog catalog = (Catalog) engine.getCatalogInstanceOrThrowException(TEST_CATALOG);
						assertEquals(CatalogState.WARMING_UP, catalog.getCatalogState());
						return (EntityCollectionFileHeader) catalog.getCollectionForEntityOrThrowException(TARGET_NAME)
							.getEntityCollectionHeader();
					}
				);
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Publishes one source collection with one entity and writes a foreign file at the generation its rename would
		 * take next.
		 *
		 * @param engine the engine the catalog is defined in
		 * @param goLive whether the catalog goes live before the file is placed
		 * @return the storage, the rename version and the occupied destination
		 */
		@Nonnull
		private OccupiedDestination occupyRenameDestination(@Nonnull Evita engine, boolean goLive) throws IOException {
			engine.defineCatalog(TEST_CATALOG);
			engine.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(SOURCE_NAME).updateVia(session);
				session.createNewEntity(SOURCE_NAME, 1).upsertVia(session);
				if (goLive) {
					session.goLiveAndClose();
				}
			});
			final Catalog catalog = (Catalog) engine.getCatalogInstanceOrThrowException(TEST_CATALOG);
			assertEquals(goLive ? CatalogState.ALIVE : CatalogState.WARMING_UP, catalog.getCatalogState());
			final DefaultCatalogPersistenceService storage =
				ReflectionUtils.getNonnullFieldValue(catalog, "persistenceService");
			// a live rename writes the next catalog version, a warm-up rename stays at version zero
			final long renameVersion = goLive ? catalog.getVersion() + 1 : catalog.getVersion();
			final CollectionFileReference source = storage.getCatalogHeader(renameVersion)
				.getEntityTypeFileIndexIfExists(SOURCE_NAME).orElseThrow();
			final Path file = new CollectionFileReference(
				TARGET_NAME, source.entityTypePrimaryKey(), source.fileIndex() + 1, null
			).toFilePath(storage.getCatalogStoragePath());
			final byte[] bytes = {1, 2, 3};
			Files.write(file, bytes, StandardOpenOption.CREATE_NEW);
			return new OccupiedDestination(storage, renameVersion, source, file, bytes);
		}

		/**
		 * Runs the rename and asserts that it took the generation after the occupied one, and that the foreign file
		 * kept its bytes - both reported even when the rename itself fails.
		 *
		 * @param occupied the occupied destination
		 * @param rename   performs the rename and returns the header of the renamed collection
		 */
		private void assertRenameSkipsOccupiedGeneration(
			@Nonnull OccupiedDestination occupied, @Nonnull ThrowingSupplier<EntityCollectionFileHeader> rename
		) {
			assertAll(
				() -> {
					final EntityCollectionFileHeader renamed = rename.get();
					assertEquals(TARGET_NAME, renamed.entityType());
					assertEquals(occupied.source().fileIndex() + 2, renamed.entityTypeFileIndex());
				},
				() -> assertArrayEquals(occupied.bytes(), Files.readAllBytes(occupied.file()))
			);
		}

		/**
		 * A foreign file at the generation a rename of the source collection would take next.
		 *
		 * @param storage       the catalog's storage service
		 * @param renameVersion the catalog version the rename writes
		 * @param source        the published data file of the source collection
		 * @param file          the foreign file at the next generation under the target name
		 * @param bytes         the content of the foreign file
		 */
		private record OccupiedDestination(
			@Nonnull DefaultCatalogPersistenceService storage,
			long renameVersion,
			@Nonnull CollectionFileReference source,
			@Nonnull Path file,
			@Nonnull byte[] bytes
		) {
		}
	}

	@Test
	void shouldMintFreshCatalogIdWhenRestoredUnderItsOriginalName() throws IOException {
		// The ordinary restore: a backup of `testCatalog` restored as `testCatalog`. The stored name already
		// matches, so only the restore flag distinguishes it — and it is the quadrant neither other test covers.
		// Collapsing the identity condition back to `if (nameDiffers)` passes both of those and silently gives
		// every same-name restore its source's id, which is exactly what clients key their caches on.
		final Path renamedCatalogPath = prepareInvalidCatalogContents();
		renamedCatalogPath.resolve(CatalogPersistenceService.RESTORE_FLAG).toFile().createNewFile();

		try (
			DefaultCatalogPersistenceService persistenceService = new DefaultCatalogPersistenceService(
				Mockito.mock(CatalogContract.class),
				TEST_CATALOG,
				new CatalogFolderId(RENAMED_CATALOG),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			final long lastCatalogVersion = persistenceService.getLastCatalogVersion();
			final CatalogHeader catalogHeader = persistenceService.getCatalogHeader(lastCatalogVersion);
			assertEquals(TEST_CATALOG, catalogHeader.catalogName());
			assertNotEquals(
				this.catalogId, catalogHeader.catalogId(),
				"Copied bytes are a new lineage whatever the name says — the flag alone decides this!"
			);
			// and the schema was left alone, because nothing about the name changed: keeping that gate separate
			// is what stops an ordinary restore from bumping a schema version for no reason
			CatalogSchemaStoragePart.deserializeWithCatalog(Mockito.mock(CatalogContract.class), () -> {
				final CatalogSchemaStoragePart storedSchema = persistenceService
					.getStoragePartPersistenceService(lastCatalogVersion)
					.getStoragePart(lastCatalogVersion, 1, CatalogSchemaStoragePart.class);
				assertEquals(CATALOG_SCHEMA.version(), storedSchema.catalogSchema().version());
				return null;
			});
			assertFalse(
				renamedCatalogPath.resolve(CatalogPersistenceService.RESTORE_FLAG).toFile().exists(),
				"The restore flag must be consumed, or every later load would mint another identity!"
			);
		}
	}

	@Test
	void shouldAdaptCatalogContentsStoringADifferentNameEvenWithoutRestoreFlag() throws IOException {
		// The authority flip: the name a catalog is loaded under comes from the engine state, not from
		// the folder, so a header naming something else is no longer evidence of a mistake - it is the ordinary
		// trace of a rename or replace whose header rewrite did not land. Before this it threw
		// UnexpectedCatalogContentsException unless a restore flag was present to license the adaptation.
		prepareInvalidCatalogContents();

		try (
			DefaultCatalogPersistenceService persistenceService = new DefaultCatalogPersistenceService(
				Mockito.mock(CatalogContract.class),
				RENAMED_CATALOG,
				new CatalogFolderId(RENAMED_CATALOG),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			final long lastCatalogVersion = persistenceService.getLastCatalogVersion();
			final CatalogHeader catalogHeader = persistenceService.getCatalogHeader(lastCatalogVersion);
			assertEquals(RENAMED_CATALOG, catalogHeader.catalogName());
			// A rename lands here too, and it must keep the catalog's identity: the folder holds the same
			// lineage under a new name, so a client cache keyed on the id is still valid.
			assertEquals(
				this.catalogId, catalogHeader.catalogId(),
				"Adapting a stored name must not mint a new identity - only copied bytes do that!"
			);
		}
	}

	@Test
	void shouldDetectInvalidCatalogContentsAndAutomaticallyAdaptThem() throws IOException {
		final Path renamedCatalogPath = prepareInvalidCatalogContents();
		renamedCatalogPath.resolve(CatalogPersistenceService.RESTORE_FLAG).toFile().createNewFile();

		try (
			DefaultCatalogPersistenceService persistenceService = new DefaultCatalogPersistenceService(
				Mockito.mock(CatalogContract.class),
				RENAMED_CATALOG,
				new CatalogFolderId(RENAMED_CATALOG),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			final long lastCatalogVersion = persistenceService.getLastCatalogVersion();
			final CatalogHeader catalogHeader = persistenceService.getCatalogHeader(lastCatalogVersion);
			assertNotNull(catalogHeader);
			assertEquals(RENAMED_CATALOG, catalogHeader.catalogName());
			// The restore flag says these bytes were copied from another catalog, which makes this a new
			// lineage: its version stream diverged at the moment of the copy, so a client cache keyed on the
			// source's id is already stale with respect to it. Carrying the id across would leave a duplicate
			// indistinguishable from its source by the very field clients use to check their cached view.
			assertNotEquals(
				this.catalogId, catalogHeader.catalogId(),
				"A catalog materialised from copied bytes must be given an identity of its own!"
			);

			CatalogSchemaStoragePart.deserializeWithCatalog(Mockito.mock(CatalogContract.class), () -> {
				final CatalogSchemaStoragePart catalogSchema = persistenceService.getStoragePartPersistenceService(lastCatalogVersion)
					.getStoragePart(lastCatalogVersion, 1, CatalogSchemaStoragePart.class);
				assertEquals(RENAMED_CATALOG, catalogSchema.catalogSchema().getName());
				return null;
			});
		}
	}

	@Test
	void shouldSignalizeInvalidEntityNames() {
		assertThrows(
			InvalidClassifierFormatException.class,
			() -> {
				try (
					var cps = new DefaultCatalogPersistenceService(
						SEALED_CATALOG_SCHEMA.getName(),
						new CatalogFolderId(SEALED_CATALOG_SCHEMA.getName()),
						getStorageOptions(),
						getTransactionOptions(),
						Mockito.mock(Scheduler.class),
						Mockito.mock(ExportFileService.class)
					)
				) {
					cps.verifyEntityType(
						Collections.emptyList(),
						"→"
					);
				}
			}
		);
	}

	@Test
	void shouldSignalizeConflictingEntityNames() {
		assertThrows(
			EntityTypeAlreadyPresentInCatalogSchemaException.class,
			() -> {
				try (
					var cps = new DefaultCatalogPersistenceService(
						SEALED_CATALOG_SCHEMA.getName(),
						new CatalogFolderId(SEALED_CATALOG_SCHEMA.getName()),
						getStorageOptions(),
						getTransactionOptions(),
						Mockito.mock(Scheduler.class),
						Mockito.mock(ExportFileService.class)
					)
				) {
					final EntityCollection mockCollection = mock(EntityCollection.class);
					when(mockCollection.getEntityType()).thenReturn("a");
					when(mockCollection.getSchema()).thenReturn(new EntitySchemaDecorator(() -> SEALED_CATALOG_SCHEMA, EntitySchema._internalBuild("a")));
					cps.verifyEntityType(
						List.of(mockCollection),
						"A"
					);
				}
			}
		);
	}

	@Test
	void shouldRefuseDuplicateCatalogName() {
		//noinspection EmptyTryBlock
		try (
			var ignored1 = new DefaultCatalogPersistenceService(
				SEALED_CATALOG_SCHEMA.getName(),
				new CatalogFolderId(SEALED_CATALOG_SCHEMA.getName()),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
		}

		assertThrows(
			DirectoryNotEmptyException.class,
			() -> {
				//noinspection EmptyTryBlock
				try (
					var ignored2 = new DefaultCatalogPersistenceService(
						CATALOG_SCHEMA.getName(),
						new CatalogFolderId(CATALOG_SCHEMA.getName()),
						getStorageOptions(),
						getTransactionOptions(),
						Mockito.mock(Scheduler.class),
						Mockito.mock(ExportFileService.class)
					)
				) {
				}
			}
		);
	}

	@Test
	void shouldReturnDefaultHeaderOnEmptyDirectory() {
		try (
			var cps = new DefaultCatalogPersistenceService(
				SEALED_CATALOG_SCHEMA.getName(),
				new CatalogFolderId(SEALED_CATALOG_SCHEMA.getName()),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			final CatalogHeader header = cps.getCatalogHeader(0L);
			assertNotNull(header);
			assertEquals(CatalogState.WARMING_UP, header.catalogState());
			assertEquals(TEST_CATALOG, header.catalogName());
			assertEquals(0L, header.version());
		}
	}

	@Test
	void shouldAppendWalFromByteBufferAndReadItAgain() {
		this.walService.write(1L, DATA_MUTATION_EXAMPLE);
		this.walService.write(1L, SCHEMA_MUTATION_EXAMPLE);

		final OffHeapWithFileBackupReference walReference = this.walService.getWalReference();
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();

		// first switch to the transactional mode
		try (
			var cps = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			cps.getStoragePartPersistenceService(0L)
				.putStoragePart(0L, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
			cps.storeHeader(
				this.catalogId,
				CatalogState.ALIVE,
				2L,
				0,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(cps.getStoragePartPersistenceService(0L))
			);
		}

		final TransactionMutation writtenTransactionMutation = new TransactionMutation(
			this.transactionId, 1L, 2, walReference.getContentLength(), OffsetDateTime.MIN
		);

		// and then write to the WAL
		try (
			var cps = new DefaultCatalogPersistenceService(
				Mockito.mock(CatalogContract.class),
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			cps.appendWalAndDiscardDeferringSync(
				2L,
				writtenTransactionMutation,
				walReference
			);
			// the append only writes; this test reads the file back, so make it durable first
			cps.syncWal();
		}

		// READ THE WAL AGAIN
		final Path walFile = getStorageOptions().storageDirectory()
			.resolve(catalogName)
			.resolve(CatalogPersistenceService.getWalFileName(catalogName, 0));

		try (final ReadOnlyHandle readOnlyHandle = new ReadOnlyFileHandle(walFile, Crc32CChecksumFactory.INSTANCE, CompressionFactory.NO_COMPRESSION)) {
			readOnlyHandle.execute(
				input -> {
					input.skip(AbstractMutationLog.CUMULATIVE_CRC32_SIZE); // skip leading cumulative hash
					final int transactionSize = input.readInt();
					// the 2 bytes are required to record the classId
					final int offsetDateTimeDelta = 11;
					assertEquals(walReference.getContentLength() + AbstractMutationLog.TRANSACTION_MUTATION_SIZE - offsetDateTimeDelta + 2, transactionSize);
					final Mutation loadedTransactionMutation = (Mutation) StorageRecord.read(input, (stream, length) -> this.kryo.readClassAndObject(stream)).payload();
					assertEquals(writtenTransactionMutation, loadedTransactionMutation);
					final Mutation firstMutation = (Mutation) StorageRecord.read(input, (stream, length) -> this.kryo.readClassAndObject(stream)).payload();
					assertEquals(DATA_MUTATION_EXAMPLE, firstMutation);
					final Mutation secondMutation = (Mutation) StorageRecord.read(input, (stream, length) -> this.kryo.readClassAndObject(stream)).payload();
					assertEquals(SCHEMA_MUTATION_EXAMPLE, secondMutation);
					return null;
				}
			);
		}
	}

	/**
	 * Records bootstrap records at hourly timestamps and reads them back by version page, as the oldest and the
	 * newest record, and by point-in-time lookup.
	 *
	 * @throws IOException when the temporary write-ahead log files cannot be created
	 */
	@Test
	void shouldTraverseBootstrapRecordsFromOldestToNewest() throws IOException {
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();
		final StorageSettings storageSettings = new StorageSettings(
			getStorageOptions(),
			getTransactionOptions()
		);
		final OffsetDateTime startTime = Instant.ofEpochMilli(System.currentTimeMillis() - 1_000_000_000L).atZone(ZoneId.systemDefault()).toOffsetDateTime();
		// pins this thread's clock ~11.5 days into the past - cleared in the `finally` below (and, belt and braces,
		// in `tearDown`). Leaving it pinned stamps every bootstrap record written afterwards on this worker thread
		// with a past timestamp, which silently breaks any test that relates a bootstrap timestamp to the wall clock.
		DefaultCatalogPersistenceService.CURRENT_TIME_MILLIS.set(() -> startTime.toInstant().toEpochMilli());

		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			);
		) {
			ioService.storeHeader(
				UUIDUtil.randomUUID(),
				CatalogState.ALIVE,
				0L,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);
			for (int i = 0; i < 12; i++) {
				final int catalogVersion = i + 2;
				DefaultCatalogPersistenceService.CURRENT_TIME_MILLIS.set(() -> startTime.plusHours(catalogVersion).toInstant().toEpochMilli());
				ioService.recordBootstrap(catalogVersion, 0, null);

				final File tempFile = File.createTempFile("test", ".tmp");
				final OffHeapWithFileBackupReference walReference = OffHeapWithFileBackupReference.withFilePath(
					tempFile.toPath(), 0, 0L, tempFile::delete
				);
				ioService.appendWalAndDiscardDeferringSync(
					catalogVersion,
					new TransactionMutation(UUIDUtil.randomUUID(), catalogVersion, 0, 0, OffsetDateTime.now()),
					walReference
				);
				ioService.syncWal();
			}

			final PaginatedList<MaterializedVersionBlock> catalogVersions = ioService.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 1, 5);
			assertEquals(5, catalogVersions.getData().size());
			// initial bootstrap, single header write and 12 recorded bootstraps
			assertEquals(14, catalogVersions.getTotalRecordCount());
			long startVersion = 0;
			for (int i = 0; i <= 4; i++) {
				final MaterializedVersionBlock record = catalogVersions.getData().get(i);
				assertEquals(startVersion, record.startVersion());
				assertEquals(i, record.endVersion());
				assertNotNull(record.introducedAt());
				startVersion = record.endVersion() + 1;
			}

			final PaginatedList<MaterializedVersionBlock> catalogVersionsLastPage = ioService.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 3, 5);
			assertEquals(4, catalogVersionsLastPage.getData().size());
			for (int i = 0; i < 4; i++) {
				final MaterializedVersionBlock record = catalogVersionsLastPage.getData().get(i);
				assertEquals(10 + i, record.startVersion());
				assertEquals(10 + i, record.endVersion());
				assertNotNull(record.introducedAt());
			}

			// the initial bootstrap is still the first record; without a readable one this reports the last version
			assertEquals(0, ioService.getOldestRetainedCatalogVersion());

			final CatalogBootstrap last = getLastCatalogBootstrap(catalogName, storageSettings);
			assertNotNull(last);
			assertEquals(13, last.catalogVersion());

			final Path catalogFolder = storageSettings.storageDirectory().resolve(catalogName);
			// a point-in-time lookup resolves the state AS OF the moment - the newest record whose timestamp is not
			// after it - so it may never return a record stamped later than the requested moment. Versions 2..13
			// carry the timestamp `startTime + version hours`, versions 0 and 1 both carry `startTime`.
			final CatalogBootstrap m0 = getCatalogBootstrapForSpecificMoment(
				catalogName, catalogFolder, storageSettings, startTime
			);
			assertNotNull(m0);
			assertEquals(1, m0.catalogVersion());

			final CatalogBootstrap m1 = getCatalogBootstrapForSpecificMoment(
				catalogName, catalogFolder, storageSettings, startTime.plusHours(5)
			);
			assertNotNull(m1);
			assertEquals(5, m1.catalogVersion());

			// one minute PAST the version 5 checkpoint: version 6 is still an hour in the future of the requested
			// moment and must not be handed back
			final CatalogBootstrap m2 = getCatalogBootstrapForSpecificMoment(
				catalogName, catalogFolder, storageSettings, startTime.plusHours(5).plusMinutes(1)
			);
			assertNotNull(m2);
			assertEquals(5, m2.catalogVersion());

			// one minute BEFORE the version 5 checkpoint: the state at that moment is still version 4
			final CatalogBootstrap m3 = getCatalogBootstrapForSpecificMoment(
				catalogName, catalogFolder, storageSettings, startTime.plusHours(5).minusMinutes(1)
			);
			assertNotNull(m3);
			assertEquals(4, m3.catalogVersion());

			final CatalogBootstrap m4 = getCatalogBootstrapForSpecificMoment(
				catalogName, catalogFolder, storageSettings, startTime.plusHours(15)
			);
			assertNotNull(m4);
			assertEquals(13, m4.catalogVersion());

			// a moment that precedes the whole retained history has no state to return - reporting the oldest
			// retained record instead would silently answer a different question than the one asked
			assertThrows(
				TemporalDataNotAvailableException.class,
				() -> getCatalogBootstrapForSpecificMoment(
					catalogName, catalogFolder, storageSettings, startTime.minusMinutes(1))
			);
		} finally {
			DefaultCatalogPersistenceService.CURRENT_TIME_MILLIS.remove();
		}
	}

	/**
	 * Empties the bootstrap file of an open catalog. A file too short to hold one whole record has no first record,
	 * and reading one out of it must not fail.
	 *
	 * @throws IOException when the bootstrap file cannot be measured or rewritten
	 */
	@Test
	@DisplayName("reports no first bootstrap record for a bootstrap file too short to hold one")
	void shouldReportNoFirstBootstrapForAnEmptyBootstrapFile() throws IOException {
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();
		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			ioService.storeHeader(
				UUIDUtil.randomUUID(),
				CatalogState.ALIVE,
				0L,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);
			final Path bootstrapFilePath = ioService.getCatalogStoragePath()
				.resolve(getCatalogBootstrapFileName(catalogName));
			assertTrue(CatalogBootstrap.getRecordCount(Files.size(bootstrapFilePath)) > 0);

			// an existing file with nothing whole in it is what the first-record read calls empty. Answering it with
			// a buffer underflow instead takes down `fetchOldestRetainedDataFilesInfo`, and with it every reclamation
			// sweep and every attempt to open the catalog again - the file is read at position zero either way
			Files.write(bootstrapFilePath, new byte[0]);

			final long oldestRetainedVersion = assertDoesNotThrow(ioService::getOldestRetainedCatalogVersion);
			assertEquals(
				ioService.getLastCatalogVersion(), oldestRetainedVersion,
				"An empty bootstrap file has no first record, so the oldest retained version must be the last one!"
			);
		}
	}

	@Test
	void shouldInitializeCompactionCadenceTimestampsAtConstructionTime() {
		// gate 6 (timestamp lifecycle): both the catalog-file and entity-collection compaction-cadence clocks must
		// be seeded from the (test-overridable) construction-time clock, since a compacted file is always replaced
		// by a brand-new persistence service instance rather than having its timestamp mutated in place
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();
		final long fixedNow = Instant.now().minusSeconds(3_600L).toEpochMilli();
		DefaultCatalogPersistenceService.CURRENT_TIME_MILLIS.set(() -> fixedNow);
		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			assertEquals(fixedNow, ioService.getLastCatalogCompactionAtMillis());

			ioService.storeHeader(
				UUIDUtil.randomUUID(),
				CatalogState.ALIVE,
				0L,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);

			final DefaultEntityCollectionPersistenceService entityCollectionPersistenceService =
				ioService.getOrCreateEntityCollectionPersistenceService(0L, "product", 1);
			assertEquals(fixedNow, entityCollectionPersistenceService.getLastCompactionAtMillis());
		} finally {
			DefaultCatalogPersistenceService.CURRENT_TIME_MILLIS.remove();
		}
	}

	@Test
	void shouldTraverseBootstrapRecordsFromNewestToOldest() throws IOException {
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();
		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {

			ioService.storeHeader(
				UUIDUtil.randomUUID(),
				CatalogState.ALIVE,
				0L,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);

			for (int i = 0; i < 12; i++) {
				final int catalogVersion = i + 2;
				ioService.recordBootstrap(catalogVersion, 0, null);

				final File tempFile = File.createTempFile("test", ".tmp");
				final OffHeapWithFileBackupReference walReference = OffHeapWithFileBackupReference.withFilePath(
					tempFile.toPath(), 0, 0L, tempFile::delete
				);
				ioService.appendWalAndDiscardDeferringSync(
					catalogVersion,
					new TransactionMutation(UUIDUtil.randomUUID(), catalogVersion, 0, 0, OffsetDateTime.now()),
					walReference
				);
				ioService.syncWal();
			}

			final PaginatedList<MaterializedVersionBlock> catalogVersions = ioService.getCatalogVersions(TimeFlow.FROM_NEWEST_TO_OLDEST, 1, 5);
			assertEquals(5, catalogVersions.getData().size());
			assertEquals(14, catalogVersions.getTotalRecordCount());
			for (int i = 0; i < 5; i++) {
				final MaterializedVersionBlock record = catalogVersions.getData().get(i);
				assertEquals(14 - (i + 1), record.startVersion());
				assertEquals(14 - (i + 1), record.endVersion());
				assertNotNull(record.introducedAt());
			}

			final PaginatedList<MaterializedVersionBlock> catalogVersionsLastPage = ioService.getCatalogVersions(TimeFlow.FROM_NEWEST_TO_OLDEST, 3, 5);
			assertEquals(4, catalogVersionsLastPage.getData().size());
			for (int i = 0; i < 3; i++) {
				final MaterializedVersionBlock record = catalogVersionsLastPage.getData().get(i);
				assertEquals(4 - (i + 1), record.startVersion());
				assertEquals(4 - (i + 1), record.endVersion());
				assertNotNull(record.introducedAt());
			}
		}
	}

	/**
	 * Two bootstrap records may legitimately carry the same catalog version, because some operations *materialise* a
	 * version rather than produce one: the identity reconciliation performed when a catalog is loaded under a
	 * different name, and a rename, which moves no data and appends nothing to the WAL. A version block spanning
	 * such a pair must not be reported inverted - `startVersion` is derived from the previous record's version plus
	 * one, which overshoots `endVersion` exactly when the two records share a version.
	 */
	@Test
	void shouldNotReportInvertedVersionBlockWhenTwoBootstrapRecordsShareAVersion() {
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();
		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			ioService.storeHeader(
				UUIDUtil.randomUUID(),
				CatalogState.ALIVE,
				0L,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);

			// version 2 is recorded twice - the second record materialises the version instead of producing it
			ioService.recordBootstrap(1L, 0, null);
			ioService.recordBootstrap(2L, 0, null);
			ioService.recordBootstrap(2L, 0, null);
			ioService.recordBootstrap(3L, 0, null);

			for (final TimeFlow timeFlow : TimeFlow.values()) {
				final PaginatedList<MaterializedVersionBlock> catalogVersions =
					ioService.getCatalogVersions(timeFlow, 1, 20);
				for (final MaterializedVersionBlock record : catalogVersions.getData()) {
					assertTrue(
						record.startVersion() <= record.endVersion(),
						"Block " + record.startVersion() + ".." + record.endVersion() +
							" starts after it ends (" + timeFlow + ")!"
					);
				}
			}
		}
	}

	@Test
	void shouldTrimBootstrapRecords() {
		final String catalogName = SEALED_CATALOG_SCHEMA.getName();
		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				catalogName,
				new CatalogFolderId(catalogName),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {

			final OffsetDateTime timestamp = OffsetDateTime.now();
			for (int i = 0; i < 12; i++) {
				ioService.recordBootstrap(
					i + 1, 0,
					timestamp.plusMinutes(i).toInstant().toEpochMilli(),
					null
				);
			}

			final PaginatedList<MaterializedVersionBlock> catalogVersions0 = ioService.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 1, 20);
			assertEquals(0, catalogVersions0.getData().getFirst().endVersion());
			assertEquals(13, catalogVersions0.getTotalRecordCount());

			trimAndCheck(ioService, 4, 4, 9);
			trimAndCheck(ioService, 7, 7, 6);
			trimAndCheck(ioService, 8, 8, 5);
		}
	}

	@Test
	@DisplayName("Trimming marks every generation below the history floor obsolete, but never the one serving it")
	void shouldCountObsoletePersistenceServicesBelowHistoryFloor() {
		// generations registered at these versions; the one at or below the floor still serves it, because
		// `getStoragePartPersistenceService` resolves a version to the closest registered version at or below it
		final long[] registeredVersions = {0L, 10L, 20L, 30L};

		// floor lands exactly on a registered generation -> everything strictly below it is obsolete
		assertEquals(
			2,
			countObsoletePersistenceServices(
				computeInsertPositionOfLongInOrderedArray(20L, registeredVersions))
		);

		// floor lands BETWEEN two generations - the case WAL-driven trimming produces almost every time, since the
		// floor arrives as `lastVersionInFile + 1`. Generation 20 still serves version 25 and must be kept, so only
		// the two below it are obsolete.
		assertEquals(
			2,
			countObsoletePersistenceServices(
				computeInsertPositionOfLongInOrderedArray(25L, registeredVersions))
		);

		// floor above every generation - the newest one still serves it
		assertEquals(
			3,
			countObsoletePersistenceServices(
				computeInsertPositionOfLongInOrderedArray(99L, registeredVersions))
		);

		// floor at or below the oldest generation - nothing may be dropped
		assertEquals(
			0,
			countObsoletePersistenceServices(
				computeInsertPositionOfLongInOrderedArray(0L, registeredVersions))
		);
		assertEquals(
			0,
			countObsoletePersistenceServices(
				computeInsertPositionOfLongInOrderedArray(5L, registeredVersions))
		);
	}

	@Nonnull
	private Path prepareInvalidCatalogContents() {
		final Path dataDirectory = getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST);
		final Path catalogPath = dataDirectory.resolve(TEST_CATALOG);
		final Path renamedCatalogPath = dataDirectory.resolve(RENAMED_CATALOG);

		try (
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				SEALED_CATALOG_SCHEMA.getName(),
				new CatalogFolderId(SEALED_CATALOG_SCHEMA.getName()),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			)
		) {
			ioService.getStoragePartPersistenceService(0L)
				.putStoragePart(0L, new CatalogSchemaStoragePart(CATALOG_SCHEMA));

			final EvitaSession mockSession = mock(EvitaSession.class);
			when(mockSession.getCatalogSchema()).thenReturn(SEALED_CATALOG_SCHEMA);

			final EntityCollection productCollection = constructEntityCollectionWithSomeEntities(
				ioService, SEALED_CATALOG_SCHEMA, this.dataGenerator.getSampleProductSchema(mockSession, EntitySchemaBuilder::toInstance), 1
			);
			final EntityCollection brandCollection = constructEntityCollectionWithSomeEntities(
				ioService, SEALED_CATALOG_SCHEMA, this.dataGenerator.getSampleBrandSchema(mockSession, EntitySchemaBuilder::toInstance), 2
			);
			final EntityCollection storeCollection = constructEntityCollectionWithSomeEntities(
				ioService, SEALED_CATALOG_SCHEMA, this.dataGenerator.getSampleStoreSchema(mockSession, EntitySchemaBuilder::toInstance), 3
			);

			// try to serialize
			ioService.storeHeader(
				this.catalogId,
				CatalogState.WARMING_UP,
				0L, 0, null,
				Arrays.asList(
					(EntityCollectionFileHeader) productCollection.flush().header(),
					(EntityCollectionFileHeader) brandCollection.flush().header(),
					(EntityCollectionFileHeader) storeCollection.flush().header()
				),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);
		}

		// rename catalog bootstrap file
		assertTrue(catalogPath.resolve(CatalogPersistenceService.getCatalogBootstrapFileName(TEST_CATALOG)).toFile()
			.renameTo(catalogPath.resolve(CatalogPersistenceService.getCatalogBootstrapFileName(RENAMED_CATALOG)).toFile()));

		// rename all catalog indexes
		int index = findFirstExistingFileIndex(TEST_CATALOG);
		do {
			assertTrue(catalogPath.resolve(CatalogPersistenceService.getCatalogDataStoreFileName(TEST_CATALOG, index)).toFile()
				.renameTo(catalogPath.resolve(CatalogPersistenceService.getCatalogDataStoreFileName(RENAMED_CATALOG, index)).toFile()));
			index++;
		} while (catalogPath.resolve(CatalogPersistenceService.getCatalogDataStoreFileName(TEST_CATALOG, index)).toFile().exists());

		// finally rename folder
		assertTrue(catalogPath.toFile().renameTo(renamedCatalogPath.toFile()));

		return renamedCatalogPath;
	}

	/**
	 * Opens the persistence service of the given catalog with a mocked scheduler, so that no background task touches
	 * the catalog folder behind the test's back, and a mocked export service.
	 *
	 * @param catalogName        name of the catalog, which is also the name of its folder
	 * @param storageOptions     storage the catalog lives in
	 * @param transactionOptions transaction settings of the catalog
	 * @return the open persistence service, which the caller closes
	 */
	@Nonnull
	private DefaultCatalogPersistenceService createPersistenceService(
		@Nonnull String catalogName,
		@Nonnull StorageOptions storageOptions,
		@Nonnull TransactionOptions transactionOptions
	) {
		return new DefaultCatalogPersistenceService(
			catalogName,
			new CatalogFolderId(catalogName),
			storageOptions,
			transactionOptions,
			Mockito.mock(Scheduler.class),
			Mockito.mock(ExportFileService.class)
		);
	}

	@Nonnull
	private StorageOptions getStorageOptions() {
		return new StorageOptions(
			getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST),
			getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST),
			60, 60,
			StorageOptions.DEFAULT_OUTPUT_BUFFER_SIZE, 1,
			false, false, true, 0.01, 1_000_000L, false
		);
	}

	@Nonnull
	private TransactionOptions getTransactionOptions() {
		return new TransactionOptions(
			getTestDirectory().resolve(TX_DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST),
			TransactionOptions.DEFAULT_TRANSACTION_MEMORY_BUFFER_LIMIT_SIZE,
			TransactionOptions.DEFAULT_TRANSACTION_MEMORY_REGION_COUNT,
			TransactionOptions.DEFAULT_WAL_SIZE_BYTES,
			TransactionOptions.DEFAULT_WAL_FILE_COUNT_KEPT,
			TransactionOptions.DEFAULT_WAIT_FOR_TRANSACTION_ACCEPTANCE,
			TransactionOptions.DEFAULT_FLUSH_FREQUENCY,
			TransactionOptions.DEFAULT_CHECKPOINT_INTERVAL,
			TransactionOptions.DEFAULT_CONFLICT_RING_BUFFER_SIZE,
			TransactionOptions.DEFAULT_CONFLICT_RESOLUTION
		);
	}

	/**
	 * Number of catalog versions written by {@link #writeSeveralGenerations(DefaultCatalogPersistenceService)} - each
	 * one rewrites the catalog schema part and the catalog header, so every round leaves the previous copies as waste
	 * and trips the compaction thresholds set by {@link #eagerCompactionStorageOptions(boolean, long)}.
	 */
	private static final int VERSIONS_WRITTEN = 8;

	/**
	 * Storage options that compact on every round, so that each round registers its own catalog persistence service
	 * and leaves the previous data file behind. The time-travel mode is a parameter rather than a constant because
	 * the reclamation seam is shared by both modes and its guards must hold in each.
	 *
	 * @param timeTravelEnabled        whether compacted-away files are kept as history instead of deleted
	 * @param timeTravelSizeLimitBytes the history budget - irrelevant when time travel is off
	 * @return the storage options
	 */
	@Nonnull
	private StorageOptions eagerCompactionStorageOptions(boolean timeTravelEnabled, long timeTravelSizeLimitBytes) {
		return StorageOptions.builder()
			.storageDirectory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
			.workDirectory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
			.computeCRC32(true)
			// compact whatever the file size, as soon as a single record of waste appears
			.fileSizeCompactionThresholdBytes(1L)
			.minimalActiveRecordShare(0.99)
			.maxWasteActiveShare(0.99)
			.minCompactionIntervalMilliseconds(0L)
			.timeTravelEnabled(timeTravelEnabled)
			.timeTravelSizeLimitBytes(timeTravelSizeLimitBytes)
			.build();
	}

	/**
	 * Transaction options with checkpointing at the end of every round, so each version publishes its bootstrap
	 * record immediately instead of deferring it behind the checkpoint interval.
	 *
	 * @return the transaction options
	 */
	@Nonnull
	private TransactionOptions eagerCheckpointTransactionOptions() {
		return TransactionOptions.builder()
			.transactionWorkDirectory(getTestDirectory().resolve(TX_DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
			.checkpointIntervalInMillis(0L)
			.build();
	}

	/**
	 * Writes {@link #VERSIONS_WRITTEN} catalog versions, each leaving the previous catalog data file behind.
	 *
	 * @param ioService the service under test
	 */
	private void writeSeveralGenerations(@Nonnull DefaultCatalogPersistenceService ioService) {
		final UUID catalogId = UUIDUtil.randomUUID();
		long catalogVersion = 0L;
		for (int i = 0; i < VERSIONS_WRITTEN; i++) {
			ioService.getStoragePartPersistenceService(catalogVersion)
				.putStoragePart(catalogVersion, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
			ioService.storeHeader(
				catalogId,
				CatalogState.ALIVE,
				catalogVersion,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(catalogVersion))
			);
			// the first round transitions the catalog to ALIVE and lands on version 1 internally
			catalogVersion = catalogVersion == 0L ? 2L : catalogVersion + 1L;
		}
	}

	/**
	 * Lists the catalog data files present in the catalog folder, newest index last.
	 *
	 * @return the catalog data files sorted by their file index
	 */
	@Nonnull
	private List<File> listCatalogDataFiles() {
		return listCatalogDataFiles(TEST_CATALOG);
	}

	/**
	 * Lists the catalog data files of the named catalog, newest index last.
	 *
	 * @param catalogName name of the catalog whose folder should be listed
	 * @return the catalog data files sorted by their file index
	 */
	@Nonnull
	private List<File> listCatalogDataFiles(@Nonnull String catalogName) {
		final Path catalogDirectory = getTestDirectory()
			.resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST)
			.resolve(catalogName);
		return Arrays.stream(
				Objects.requireNonNull(
					catalogDirectory.toFile().listFiles((dir, name) -> name.endsWith(CATALOG_FILE_SUFFIX))
				)
			)
			.sorted(Comparator.comparingInt(file -> getIndexFromCatalogFileName(file.getName())))
			.toList();
	}

	@Nonnull
	private EntityCollection constructEntityCollectionWithSomeEntities(
		@Nonnull CatalogPersistenceService ioService,
		@Nonnull SealedCatalogSchema catalogSchema,
		@Nonnull SealedEntitySchema entitySchema,
		int entityTypePrimaryKey
	) {
		final Catalog mockCatalog = getMockCatalog(catalogSchema, entitySchema);
		Mockito.when(mockCatalog.getTrafficRecordingEngine()).thenReturn(Mockito.mock(TrafficRecordingEngine.class));
		final CatalogSchemaContract catalogSchemaContract = Mockito.mock(CatalogSchemaContract.class);
		final String entityType = entitySchema.getName();
		final EntityCollectionPersistenceService entityCollectionPersistenceService = ioService.getOrCreateEntityCollectionPersistenceService(
			0L, entityType, entityTypePrimaryKey
		);

		final EntityCollection entityCollection = new EntityCollection(
			catalogSchema.getName(),
			0L,
			CatalogState.WARMING_UP,
			entityTypePrimaryKey,
			entityType,
			64,
			ioService,
			entityCollectionPersistenceService,
			NoCacheSupervisor.INSTANCE,
			this.sequenceService,
			createTrafficRecordingEngine(catalogSchema)
		);

		ReflectionUtils.setFieldValue(entityCollection, "initialSchema", ((EntitySchemaDecorator)entitySchema).getDelegate());
		entityCollection.attachToCatalog(null, mockCatalog);

		// Use the captor when defining the mock behavior
		@SuppressWarnings("unchecked")
		final ArgumentCaptor<EngineMutation<?>> mutationCaptor = ArgumentCaptor.forClass(EngineMutation.class);
		final Evita mockEvita = mock(Evita.class);
		Mockito.doAnswer(invocation -> {
			final ModifyCatalogSchemaMutation mutation = invocation.getArgument(0);
			for (LocalCatalogSchemaMutation schemaMutation : mutation.getSchemaMutations()) {
				if (schemaMutation instanceof ModifyEntitySchemaMutation mesm && mesm.getName().equals(entityType)) {
					entityCollection.updateSchema(null, catalogSchemaContract, mesm.getSchemaMutations());
				}
			}
			return new ProgressRecord<>(
				"mock",
				null,
				new ProgressingFuture<Void>(0, __ -> null),
				new ImmediateExecutorService()
			);
		}).when(mockEvita).applyMutation(mutationCaptor.capture());

		final EvitaSession session = mock(EvitaSession.class);
		when(session.getEvita()).thenReturn(mockEvita);
		when(session.getCatalogSchema()).thenReturn(catalogSchema);

		this.dataGenerator.generateEntities(
				entitySchema,
				(serializable, faker) -> null,
				40
			)
			.limit(10)
			.forEach(it -> it.toMutation().ifPresent(mut -> entityCollection.upsertEntity(session, mut)));

		return entityCollection;
	}

	private void assertEntityCollectionsHaveIdenticalContent(
		@Nonnull CatalogPersistenceService ioService,
		@Nonnull SealedCatalogSchema catalogSchema,
		@Nonnull EntityCollection entityCollection,
		@Nonnull EntityCollectionFileHeader collectionHeader
	) {
		assertEquals(entityCollection.size(), collectionHeader.recordCount());
		final ObservableOutputKeeper outputKeeper = ObservableOutputKeeper._internalBuild(Mockito.mock(Scheduler.class));

		final SealedEntitySchema schema = entityCollection.getSchema();
		final String entityType = schema.getName();
		final int entityTypePrimaryKey = entityCollection.getEntityTypePrimaryKey();
		final EntityCollectionPersistenceService entityCollectionPersistenceService = ioService.getOrCreateEntityCollectionPersistenceService(
			0L, entityType, entityTypePrimaryKey
		);

		final EntityCollection collection = new EntityCollection(
			catalogSchema.getName(),
			0L,
			CatalogState.WARMING_UP,
			entityTypePrimaryKey,
			entityType,
			64,
			ioService,
			entityCollectionPersistenceService,
			NoCacheSupervisor.INSTANCE,
			this.sequenceService,
			createTrafficRecordingEngine(catalogSchema)
		);

		ReflectionUtils.setFieldValue(collection, "initialSchema", ((EntitySchemaDecorator)schema).getDelegate());
		collection.attachToCatalog(null, getMockCatalog(catalogSchema, schema));

		final EvitaSession mockSession = mock(EvitaSession.class);
		for (Integer primaryKey : entityCollection.getGlobalIndex().getAllPrimaryKeys()) {
			final EvitaRequest request = new EvitaRequest(
				query(
					collection(entityCollection.getSchema().getName()),
					filterBy(entityPrimaryKeyInSet(primaryKey)),
					require(entityFetchAll())
				),
				OffsetDateTime.now(),
				EntityClassifier.class,
				null
			);
			final SealedEntity deserializedEntity = collection.getEntity(primaryKey, request, mockSession).orElseThrow();
			final SealedEntity originEntity = entityCollection.getEntity(primaryKey, request, mockSession).orElseThrow();
			assertExactlyEquals(originEntity, deserializedEntity);
		}

		outputKeeper.close();
	}

	/**
	 * Covers the separation of a catalog's storage prefix — the name its files carry inside its folder — from the
	 * catalog's own name, which is what allows a rename to stop touching the filesystem.
	 */
	@Nested
	@DisplayName("Storage prefix discovery")
	class StoragePrefixDiscovery {

		/**
		 * Renames every file of a stored catalog to another prefix and loads the catalog under its own name, which
		 * no file carries any more.
		 *
		 * @throws IOException when the catalog files cannot be listed or renamed
		 */
		@Test
		@DisplayName("Takes the prefix from the bootstrap file rather than from the catalog name")
		void shouldDiscoverStoragePrefixFromBootstrapFileRatherThanCatalogName() throws IOException {
			final String catalogName = SEALED_CATALOG_SCHEMA.getName();
			final long storedVersion;
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					catalogName,
					new CatalogFolderId(catalogName),
					getStorageOptions(),
					getTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				ioService.storeHeader(
					UUIDUtil.randomUUID(), CatalogState.ALIVE, 0L, 1, null, Collections.emptyList(),
					new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
				);
				storedVersion = ioService.getLastCatalogVersion();
			}

			// re-name every file the catalog name prefixes, so nothing in the folder carries that name any more
			final Path catalogFolder = getStorageOptions().storageDirectory().resolve(catalogName);
			final String[] prefixedFiles = Objects.requireNonNull(
				catalogFolder.toFile().list((dir, name) -> name.startsWith(catalogName))
			);
			assertTrue(prefixedFiles.length > 1, "the bootstrap file and a catalog data file must be renamed");
			for (final String fileName : prefixedFiles) {
				Files.move(
					catalogFolder.resolve(fileName),
					catalogFolder.resolve("adopted.folder" + fileName.substring(catalogName.length()))
				);
			}

			try (
				final DefaultCatalogPersistenceService loaded = new DefaultCatalogPersistenceService(
					Mockito.mock(CatalogContract.class),
					catalogName,
					new CatalogFolderId(catalogName),
					getStorageOptions(),
					getTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				assertEquals(
					storedVersion, loaded.getLastCatalogVersion(),
					"the catalog must load once its files stop carrying the catalog name"
				);
			}
		}

		/**
		 * Loads a catalog from a folder that holds a data file but no bootstrap file, which leaves no prefix to adopt.
		 *
		 * @throws IOException when the folder or the stray file cannot be created
		 */
		@Test
		@DisplayName("Refuses a folder that holds files but no bootstrap file")
		void shouldThrowExceptionWhenFolderHasFilesButNoBootstrapFile() throws IOException {
			final Path catalogFolder = getStorageOptions().storageDirectory()
				.resolve("folderWithoutBootstrap");
			Files.createDirectories(catalogFolder);
			Files.writeString(catalogFolder.resolve("stray" + CATALOG_FILE_SUFFIX), "not a bootstrap file");

			// falling back to the catalog name here would bind the service to a prefix no file on disk uses
			final GenericEvitaInternalError exception = assertThrows(
				GenericEvitaInternalError.class,
				() -> new DefaultCatalogPersistenceService(
					Mockito.mock(CatalogContract.class),
					"folderWithoutBootstrap",
					new CatalogFolderId("folderWithoutBootstrap"),
					getStorageOptions(),
					getTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			);
			assertTrue(
				exception.getMessage().contains("contains files but no bootstrap file"),
				"The load must be refused for the missing bootstrap file - got `" + exception.getMessage() + "`!"
			);
		}

		@Test
		@DisplayName("Refuses to open a catalog whose folder holds nothing but evitaDB's own markers")
		void shouldRefuseToOpenACatalogWhoseFolderHoldsNoData() throws IOException {
			// A folder wearing only its provisional marker is what a create, restore or duplicate leaves behind
			// when it dies mid-write. Loading it used to succeed against an invented `CatalogBootstrap(0, 0, now,
			// null)`, whose null file location makes the storage part service fabricate a header carrying a
			// freshly minted random catalog id - an identity conjured for data that does not exist. The load then
			// died at the schema read, blaming the user's data for an engine bookkeeping failure.
			final Path catalogFolder = getStorageOptions().storageDirectory().resolve("markerOnlyFolder");
			Files.createDirectories(catalogFolder);
			Files.createFile(catalogFolder.resolve(CatalogPersistenceService.PROVISIONAL_FLAG));

			final BootstrapFileNotFound exception = assertThrows(
				BootstrapFileNotFound.class,
				() -> new DefaultCatalogPersistenceService(
					Mockito.mock(CatalogContract.class),
					"markerOnlyFolder",
					new CatalogFolderId("markerOnlyFolder"),
					getStorageOptions(),
					getTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			);
			// the message has to separate "allocated and never written" from "data present, record lost" - they
			// are the same failure but point the reader at different causes
			assertTrue(
				exception.getMessage().contains("holds no catalog data at all"),
				"A marker-only folder must be reported as never written, not as a missing bootstrap file - got `"
					+ exception.getMessage() + "`!"
			);
		}

		@Test
		@DisplayName("Does not match a foreign prefix when the prefix contains a regex wildcard")
		void shouldNotMatchForeignFilesWhenPrefixContainsRegexWildcard() {
			// `.` is legal in a catalog name and is a regex wildcard - unquoted it matches any character at all
			final Pattern pattern = getCatalogDataStoreFileNamePattern("my.catalog");
			assertTrue(pattern.matcher("my.catalog_1" + CATALOG_FILE_SUFFIX).matches());
			assertFalse(pattern.matcher("myXcatalog_1" + CATALOG_FILE_SUFFIX).matches());
		}

	}

	/**
	 * Covers the two paths that replace the bootstrap file as a whole rather than appending to it: trimming the
	 * records that fell below the history horizon, and the version-zero write that rewrites the file to a single
	 * record on every warm-up publication.
	 *
	 * The bootstrap file is the pointer everything else on disk is reached through, so its replacement must happen in
	 * a single rename. A move from another file store cannot be one: the JDK then deletes the target and copies the
	 * source over it, which leaves no bootstrap file at all while it runs, and none whatsoever when the copy fails.
	 *
	 * The tests watch the catalog folder through a {@link WatchService}. A sentinel file created after the rewrite is
	 * queued behind every event the rewrite caused, so once the sentinel's creation arrives the recorded events are
	 * complete. That ordering is what the Linux (inotify) watch service provides; other platforms poll the folder, so
	 * the observing tests are skipped there.
	 */
	@Nested
	@DisplayName("Bootstrap file rewrite")
	class BootstrapFileRewriteTest {
		/**
		 * Name of the file created after a rewrite to mark the end of the events it caused.
		 */
		private static final String SENTINEL_FILE_NAME = "sentinel";
		/**
		 * Number of bootstrap records written before the trim: the initial version-zero record plus versions 1 to 12.
		 */
		private static final int RECORDED_VERSIONS = 12;
		/**
		 * First catalog version the trim keeps.
		 */
		private static final long FIRST_VERSION_KEPT = 4L;
		/**
		 * Number of bootstrap records the trim keeps: versions 4 to 12.
		 */
		private static final int RECORDS_KEPT = 9;

		/**
		 * Storage directory a test created outside the test directory, which the shared clean-up never reaches.
		 */
		@Nullable private Path foreignStoreDirectory;

		/**
		 * Deletes the storage directory a test created outside the test directory, if it created one.
		 */
		@AfterEach
		void removeForeignStoreDirectory() {
			if (this.foreignStoreDirectory != null) {
				FileUtils.deleteDirectory(this.foreignStoreDirectory);
			}
		}

		/**
		 * Rejects the history reconciliation submission at the end of load and checks for leaked descriptors.
		 *
		 * @throws IOException when the descriptor folder or catalog files cannot be read
		 */
		@Test
		@DisplayName("closes catalog files when the scheduler rejects history reconciliation during load")
		void shouldCloseCatalogFilesWhenLoadSubmissionIsRejected() throws IOException {
			final Path openDescriptors = Path.of("/proc/self/fd");
			assumeTrue(Files.isDirectory(openDescriptors), "the open files of the process are listed only on Linux");
			final StorageOptions storageOptions = getStorageOptions();
			final TransactionOptions transactionOptions = eagerCheckpointTransactionOptions();
			final String catalogName = "rejectedLoad";
			final Path catalogFolder;
			try (final DefaultCatalogPersistenceService created = createPersistenceService(
				catalogName, storageOptions, transactionOptions
			)) {
				catalogFolder = created.getCatalogStoragePath().toRealPath();
				assertTrue(listOpenFiles(openDescriptors).stream().anyMatch(path -> path.startsWith(catalogFolder)));
			}

			final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
			executor.shutdown();
			final Scheduler scheduler = new Scheduler(executor);
			assertThrows(RejectedExecutionException.class, () -> new DefaultCatalogPersistenceService(
				mock(CatalogContract.class), catalogName, new CatalogFolderId(catalogName), storageOptions,
				transactionOptions, scheduler, mock(ExportFileService.class)
			));

			assertEquals(
				List.of(),
				listOpenFiles(openDescriptors).stream().filter(path -> path.startsWith(catalogFolder)).toList(),
				"Failed catalog load must close every catalog file!"
			);
		}

		/**
		 * Runs both rewrite paths with the storage on `/dev/shm` - another file store than `java.io.tmpdir` - which is
		 * the layout of every deployment that mounts its data directory separately, and checks that neither of them
		 * ever removes the published bootstrap file.
		 *
		 * @throws IOException          when the storage directory cannot be created or the folder cannot be watched
		 * @throws InterruptedException when interrupted while waiting for the folder events
		 */
		@Test
		@DisplayName("never removes the published bootstrap file, even with storage on another store than the temp dir")
		void shouldNeverRemoveBootstrapFileWhileRewritingIt() throws IOException, InterruptedException {
			assumeLinuxWatchService();
			final Path sharedMemory = Path.of("/dev/shm");
			assumeTrue(
				Files.isDirectory(sharedMemory) && Files.isWritable(sharedMemory),
				"`/dev/shm` must be a writable directory"
			);
			assumeFalse(
				Files.getFileStore(sharedMemory)
					.equals(Files.getFileStore(Path.of(System.getProperty("java.io.tmpdir")))),
				"`/dev/shm` must lie on another file store than `java.io.tmpdir`"
			);
			this.foreignStoreDirectory = Files.createTempDirectory(sharedMemory, "bootstrapRewrite");
			// syncing on: it costs nothing on tmpfs, and it runs every sync the rewrite performs
			final StorageOptions storageOptions = StorageOptions.builder(getStorageOptions())
				.storageDirectory(this.foreignStoreDirectory)
				.workDirectory(this.foreignStoreDirectory)
				.syncWrites(true)
				.build();

			final List<FolderEvent> trimEvents = observeTrim(storageOptions, "trimmedCatalog");
			final List<FolderEvent> warmUpEvents = observeWarmUpPublication(storageOptions, "warmingUpCatalog");

			assertAll(
				() -> assertNeverRemoved(trimEvents, getCatalogBootstrapFileName("trimmedCatalog")),
				() -> assertNeverRemoved(warmUpEvents, getCatalogBootstrapFileName("warmingUpCatalog"))
			);
		}

		/**
		 * Runs both rewrite paths on the default test storage, a single file store on which any rename is atomic, and
		 * checks where the replacement comes from: it must be renamed in from a file staged in the catalog folder.
		 *
		 * @throws IOException          when the folder cannot be watched
		 * @throws InterruptedException when interrupted while waiting for the folder events
		 */
		@Test
		@DisplayName("stages the replacement inside the catalog folder and renames it into place")
		void shouldStageBootstrapRewriteInsideCatalogFolder() throws IOException, InterruptedException {
			assumeLinuxWatchService();
			final StorageOptions storageOptions = getStorageOptions();

			final List<FolderEvent> trimEvents = observeTrim(storageOptions, "stagedTrim");
			final List<FolderEvent> warmUpEvents = observeWarmUpPublication(storageOptions, "stagedWarmUp");

			assertAll(
				() -> assertReplacedByRenameWithinFolder(trimEvents, getCatalogBootstrapFileName("stagedTrim")),
				() -> assertReplacedByRenameWithinFolder(warmUpEvents, getCatalogBootstrapFileName("stagedWarmUp"))
			);
		}

		/**
		 * Plants a staged file of garbage, as a rewrite that died before its rename leaves it, and checks that the
		 * next trim produces a bootstrap file holding exactly the records it kept.
		 *
		 * @throws IOException when the leftover cannot be planted or the bootstrap file cannot be measured
		 */
		@Test
		@DisplayName("discards a staged replacement that a rewrite which never finished left behind")
		void shouldDiscardLeftoverStagedRewrite() throws IOException {
			final String catalogName = "leftoverStagedRewrite";
			try (final DefaultCatalogPersistenceService ioService = createServiceWithRecordedVersions(
				getStorageOptions(), catalogName
			)) {
				final Path catalogFolder = ioService.getCatalogStoragePath();
				final Path bootstrapFile = catalogFolder.resolve(getCatalogBootstrapFileName(catalogName));
				final Path stagedFile = catalogFolder.resolve(getCatalogBootstrapFileName(catalogName) + ".tmp");
				// the staged file is written by appending, so a leftover kept in place would sit in front of the new
				// records and push every one of them off its fixed-size slot
				Files.write(stagedFile, new byte[77]);

				ioService.trimBootstrapFile(FIRST_VERSION_KEPT);

				assertAll(
					() -> assertEquals(
						(long) RECORDS_KEPT * CatalogBootstrap.BOOTSTRAP_RECORD_SIZE, Files.size(bootstrapFile),
						"The trimmed bootstrap file must hold exactly the records the trim kept!"
					),
					() -> assertEquals(
						RECORDS_KEPT,
						ioService.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 1, 20).getTotalRecordCount()
					),
					// proves the planted file sat where the rewrite stages, so the two checks above saw it
					() -> assertFalse(Files.exists(stagedFile), "The staged file must have been renamed into place!")
				);
			}
		}

		/**
		 * Makes a trim fail before its rename - a bootstrap record that fails its checksum stops the copy after the
		 * staged file was opened - and checks that the staged file is not left open behind the failure. The staged file
		 * has one fixed name, so a handle left open would make every later rewrite's delete-first fail wherever an open
		 * file cannot be deleted. On Linux the leak shows in the open file descriptors of the process.
		 *
		 * @throws IOException when the bootstrap file or the descriptor folder cannot be read or written
		 */
		@Test
		@DisplayName("closes the staged file when the rewrite fails before its rename, and only that one")
		void shouldCloseStagedFileWhenRewriteFailsBeforeRename() throws IOException {
			final Path openDescriptors = Path.of("/proc/self/fd");
			assumeTrue(Files.isDirectory(openDescriptors), "the open files of the process are listed only on Linux");
			final String catalogName = "failedStagedRewrite";
			try (final DefaultCatalogPersistenceService ioService = createServiceWithRecordedVersions(
				getStorageOptions(), catalogName
			)) {
				// the kernel names an open file by its real path, without the links a temp directory may sit behind
				final Path catalogFolder = ioService.getCatalogStoragePath().toRealPath();
				final Path bootstrapFile = catalogFolder.resolve(getCatalogBootstrapFileName(catalogName));
				final Path stagedFile = catalogFolder.resolve(getCatalogBootstrapFileName(catalogName) + ".tmp");
				// precondition - the listing sees this service's files: the live writer holds the bootstrap file open
				assertTrue(
					listOpenFiles(openDescriptors).contains(bootstrapFile),
					"The live bootstrap writer must show among the open files, or the check below sees nothing!"
				);
				flipByte(
					bootstrapFile,
					CatalogBootstrap.getPositionForRecord(2) + CatalogBootstrap.BOOTSTRAP_RECORD_SIZE / 2
				);
				final byte[] publishedBefore = Files.readAllBytes(bootstrapFile);

				assertThrows(UnexpectedIOException.class, () -> ioService.trimBootstrapFile(FIRST_VERSION_KEPT));

				final List<Path> openFiles = listOpenFiles(openDescriptors);
				assertAll(
					() -> assertArrayEquals(
						publishedBefore, Files.readAllBytes(bootstrapFile),
						"A rewrite failing before its rename must leave the published file as it was!"
					),
					() -> assertFalse(
						openFiles.contains(stagedFile),
						"The staged file must be closed when the rewrite fails before its rename!"
					),
					// only the staged handle is the failed rewrite's own - the live writer must stay usable
					() -> assertTrue(openFiles.contains(bootstrapFile), "The live bootstrap writer must stay open!")
				);
			}
		}

		/**
		 * Verifies that a failed bootstrap read retains its checksum error and explains the legacy format.
		 *
		 * @throws IOException when the bootstrap file cannot be read or changed
		 */
		@Test
		@DisplayName("preserves the bootstrap checksum failure and gives legacy upgrade guidance")
		void shouldPreserveBootstrapCorruptionCauseAndGiveUpgradeGuidance() throws IOException {
			final String catalogName = "corruptedBootstrap";
			final Path bootstrapFile;
			try (final DefaultCatalogPersistenceService service = createServiceWithRecordedVersions(
				getStorageOptions(), catalogName
			)) {
				bootstrapFile = service.getCatalogStoragePath().resolve(getCatalogBootstrapFileName(catalogName));
			}
			final long latestRecord = CatalogBootstrap.getLastMeaningfulPosition(Files.size(bootstrapFile));
			flipByte(bootstrapFile, latestRecord + CatalogBootstrap.BOOTSTRAP_RECORD_SIZE / 2);
			final byte[] corruptedBytes = Files.readAllBytes(bootstrapFile);

			final CorruptedRecordException failure = assertThrows(
				CorruptedRecordException.class,
				() -> new DefaultCatalogPersistenceService(
					Mockito.mock(CatalogContract.class), catalogName, new CatalogFolderId(catalogName),
					getStorageOptions(), getTransactionOptions(), Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			);
			final CorruptedRecordException cause = assertInstanceOf(CorruptedRecordException.class, failure.getCause());
			assertTrue(cause.getMessage().contains("Invalid checksum"), cause.getMessage());
			assertTrue(failure.getMessage().contains(cause.getMessage()), failure.getMessage());
			assertTrue(failure.getMessage().contains("older than 2025.4"), failure.getMessage());
			assertTrue(
				failure.getMessage().contains("Rebuild it from source data with evitaDB 2026.1 or newer"),
				failure.getMessage()
			);
			assertArrayEquals(corruptedBytes, Files.readAllBytes(bootstrapFile));
		}

		/**
		 * Lists the files the process holds open, as the kernel names them in its descriptor folder.
		 *
		 * @param openDescriptors the descriptor folder of this process
		 * @return the paths the open descriptors point at
		 * @throws IOException when the descriptor folder cannot be listed
		 */
		@Nonnull
		private List<Path> listOpenFiles(@Nonnull Path openDescriptors) throws IOException {
			final List<Path> openFiles = new ArrayList<>(256);
			try (final DirectoryStream<Path> descriptors = Files.newDirectoryStream(openDescriptors)) {
				for (final Path descriptor : descriptors) {
					try {
						openFiles.add(Files.readSymbolicLink(descriptor));
					} catch (IOException closedMeanwhile) {
						// a descriptor closed between the listing and the read - the listing's own among them
					}
				}
			}
			return openFiles;
		}

		/**
		 * Inverts one byte of the file in place, which makes the record holding it fail its checksum.
		 *
		 * @param file     the file to damage
		 * @param position the position of the byte to invert
		 * @throws IOException when the file cannot be read or written
		 */
		private void flipByte(@Nonnull Path file, long position) throws IOException {
			try (
				final FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)
			) {
				final ByteBuffer buffer = ByteBuffer.allocate(1);
				channel.read(buffer, position);
				final byte original = buffer.get(0);
				buffer.clear();
				buffer.put((byte) ~original).flip();
				channel.write(buffer, position);
			}
		}

		/**
		 * Plants a staged file next to a file the purge does not know, and checks that the purge removes the latter
		 * and keeps the former.
		 *
		 * @throws IOException when the files cannot be planted
		 */
		@Test
		@DisplayName("keeps a staged replacement out of the obsolete-file purge")
		void shouldKeepStagedRewriteWhenPurgingObsoleteFiles() throws IOException {
			final String catalogName = "purgedStagedRewrite";
			try (final DefaultCatalogPersistenceService ioService = createServiceWithRecordedVersions(
				getStorageOptions(), catalogName
			)) {
				final Path catalogFolder = ioService.getCatalogStoragePath();
				// the purge runs at every catalog load, concurrently with the trim the load schedules: deleting the
				// staged file under that trim would fail its rename after the published file's handle was closed
				final Path stagedFile = Files.createFile(
					catalogFolder.resolve(getCatalogBootstrapFileName(catalogName) + ".tmp")
				);
				final Path strayFile = Files.createFile(catalogFolder.resolve("stray.bin"));

				ioService.purgeAllObsoleteFiles();

				assertAll(
					// the purge swallows its own failures, so only a file it did remove proves its filter ran
					() -> assertFalse(Files.exists(strayFile), "The purge must remove a file it does not know!"),
					() -> assertTrue(Files.exists(stagedFile), "The purge must not remove the staged bootstrap file!")
				);
			}
		}

		/**
		 * Creates a catalog in the passed storage and appends bootstrap records for versions 1 to
		 * {@link #RECORDED_VERSIONS}, one minute apart, behind the initial version-zero record.
		 *
		 * @param storageOptions storage the catalog is created in
		 * @param catalogName    name of the catalog, which is also the name of its folder
		 * @return the open persistence service of the catalog
		 */
		@Nonnull
		private DefaultCatalogPersistenceService createServiceWithRecordedVersions(
			@Nonnull StorageOptions storageOptions,
			@Nonnull String catalogName
		) {
			// the scheduler is mocked so that nothing rewrites the bootstrap file behind the test's back
			final DefaultCatalogPersistenceService ioService =
				createPersistenceService(catalogName, storageOptions, getTransactionOptions());
			final long timestamp = OffsetDateTime.now().toInstant().toEpochMilli();
			for (int i = 1; i <= RECORDED_VERSIONS; i++) {
				ioService.recordBootstrap(i, 0, timestamp + TimeUnit.MINUTES.toMillis(i), null);
			}
			return ioService;
		}

		/**
		 * Observes the catalog folder while the bootstrap file of a catalog with recorded history is trimmed.
		 *
		 * @param storageOptions storage the catalog is created in
		 * @param catalogName    name of the catalog, which is also the name of its folder
		 * @return the entries created in and removed from the folder by the trim, in the order they were reported
		 * @throws IOException          when the folder cannot be watched
		 * @throws InterruptedException when interrupted while waiting for the events
		 */
		@Nonnull
		private List<FolderEvent> observeTrim(
			@Nonnull StorageOptions storageOptions,
			@Nonnull String catalogName
		) throws IOException, InterruptedException {
			try (final DefaultCatalogPersistenceService ioService = createServiceWithRecordedVersions(
				storageOptions, catalogName
			)) {
				final List<FolderEvent> events = recordFolderEvents(
					ioService.getCatalogStoragePath(), () -> ioService.trimBootstrapFile(FIRST_VERSION_KEPT)
				);
				// the observation means something only if the trim really replaced the file
				assertEquals(
					RECORDS_KEPT,
					ioService.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 1, 20).getTotalRecordCount()
				);
				return events;
			}
		}

		/**
		 * Observes the catalog folder while a warming-up catalog publishes its state, which rewrites the bootstrap
		 * file to a single version-zero record.
		 *
		 * @param storageOptions storage the catalog is created in
		 * @param catalogName    name of the catalog, which is also the name of its folder
		 * @return the entries created in and removed from the folder by the publication, in the order reported
		 * @throws IOException          when the folder cannot be watched
		 * @throws InterruptedException when interrupted while waiting for the events
		 */
		@Nonnull
		private List<FolderEvent> observeWarmUpPublication(
			@Nonnull StorageOptions storageOptions,
			@Nonnull String catalogName
		) throws IOException, InterruptedException {
			try (
				final DefaultCatalogPersistenceService ioService =
					createPersistenceService(catalogName, storageOptions, getTransactionOptions())
			) {
				return recordFolderEvents(
					ioService.getCatalogStoragePath(),
					() -> ioService.storeHeader(
						UUIDUtil.randomUUID(), CatalogState.WARMING_UP, 0L, 0, null, Collections.emptyList(),
						new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
					)
				);
			}
		}

		/**
		 * Runs the rewrite and collects every entry created in or removed from the folder while it ran.
		 *
		 * A rename within the folder is reported as the source being removed and the target being created, back to
		 * back; a rename into the folder from elsewhere only as the target being created.
		 *
		 * @param folder  folder to watch
		 * @param rewrite the rewrite to observe, run synchronously
		 * @return the reported events in the order the kernel queued them, the sentinel's own creation excluded
		 * @throws IOException          when the folder cannot be watched
		 * @throws InterruptedException when interrupted while waiting for the events
		 */
		@Nonnull
		private List<FolderEvent> recordFolderEvents(
			@Nonnull Path folder,
			@Nonnull Runnable rewrite
		) throws IOException, InterruptedException {
			try (final WatchService watchService = folder.getFileSystem().newWatchService()) {
				folder.register(
					watchService, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE
				);
				rewrite.run();
				final Path sentinel = Files.createFile(folder.resolve(SENTINEL_FILE_NAME));
				try {
					final List<FolderEvent> events = new ArrayList<>(8);
					while (true) {
						// a hang guard only: the sentinel already exists, so its event is on its way
						final WatchKey key = watchService.poll(30, TimeUnit.SECONDS);
						assertNotNull(key, "The creation of the sentinel was never reported! Events so far: " + events);
						for (final WatchEvent<?> event : key.pollEvents()) {
							assertNotEquals(
								StandardWatchEventKinds.OVERFLOW, event.kind(),
								"The watch service dropped events, the record is incomplete: " + events
							);
							final String name = String.valueOf(event.context());
							if (
								event.kind() == StandardWatchEventKinds.ENTRY_CREATE
									&& SENTINEL_FILE_NAME.equals(name)
							) {
								return events;
							}
							// the watch service folds identical consecutive events into one with a count
							for (int i = 0; i < event.count(); i++) {
								events.add(new FolderEvent(event.kind(), name));
							}
						}
						key.reset();
					}
				} finally {
					Files.deleteIfExists(sentinel);
				}
			}
		}

		/**
		 * Asserts that the rewrite replaced the bootstrap file without the file ever being removed.
		 *
		 * @param events            events reported for the catalog folder during the rewrite
		 * @param bootstrapFileName name of the catalog's bootstrap file
		 */
		private void assertNeverRemoved(@Nonnull List<FolderEvent> events, @Nonnull String bootstrapFileName) {
			assertTrue(
				events.contains(new FolderEvent(StandardWatchEventKinds.ENTRY_CREATE, bootstrapFileName)),
				"The bootstrap file `" + bootstrapFileName + "` was never replaced, so nothing was observed: " + events
			);
			assertFalse(
				events.contains(new FolderEvent(StandardWatchEventKinds.ENTRY_DELETE, bootstrapFileName)),
				"The published bootstrap file `" + bootstrapFileName + "` was removed while it was being rewritten: " +
					events
			);
		}

		/**
		 * Asserts that the replacement of the bootstrap file arrived by a rename of a file staged in the same folder:
		 * its creation directly follows the removal of a sibling that the rewrite created earlier.
		 *
		 * @param events            events reported for the catalog folder during the rewrite
		 * @param bootstrapFileName name of the catalog's bootstrap file
		 */
		private void assertReplacedByRenameWithinFolder(
			@Nonnull List<FolderEvent> events,
			@Nonnull String bootstrapFileName
		) {
			final int arrival = events.lastIndexOf(
				new FolderEvent(StandardWatchEventKinds.ENTRY_CREATE, bootstrapFileName)
			);
			assertTrue(
				arrival >= 0,
				"The bootstrap file `" + bootstrapFileName + "` was never replaced, so nothing was observed: " + events
			);
			final FolderEvent departure = arrival > 0 ? events.get(arrival - 1) : null;
			assertTrue(
				departure != null
					&& departure.kind() == StandardWatchEventKinds.ENTRY_DELETE
					&& !bootstrapFileName.equals(departure.name())
					&& events.subList(0, arrival - 1)
					.contains(new FolderEvent(StandardWatchEventKinds.ENTRY_CREATE, departure.name())),
				"The replacement of `" + bootstrapFileName + "` must be renamed in from a file staged in the same " +
					"folder, but the folder reported: " + events
			);
		}

		/**
		 * Skips the test unless the watch service reports events in the order the system calls ran, which only the
		 * Linux one guarantees.
		 */
		private void assumeLinuxWatchService() {
			assumeTrue(
				System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("linux"),
				"the observation relies on the Linux watch service, which reports events in system call order"
			);
		}

		/**
		 * One entry created in or removed from the watched folder.
		 *
		 * @param kind {@link StandardWatchEventKinds#ENTRY_CREATE} or {@link StandardWatchEventKinds#ENTRY_DELETE}
		 * @param name name of the entry, relative to the folder
		 */
		private record FolderEvent(
			@Nonnull WatchEvent.Kind<?> kind,
			@Nonnull String name
		) {

			/**
			 * Renders the event the way failure messages list it.
			 *
			 * @return the kind and the entry name, for example `ENTRY_CREATE catalog.boot`
			 */
			@Nonnull
			@Override
			public String toString() {
				return this.kind.name() + " " + this.name;
			}

		}

	}

	/**
	 * Covers a bootstrap rewrite whose rename succeeds while the folder sync that makes the rename durable fails.
	 *
	 * Once the rename has happened, the new record is the one every reader and every reload sees, so a failed sync can
	 * no longer refuse publication. What it must still refuse is the confirm phase: until the folder is synced, a
	 * power loss may bring the previous bootstrap file back, and that file names the data files the parked retirements
	 * would delete.
	 *
	 * The failure needs no seam in the code under test. On POSIX a folder with mode `0300` - write and search, but no
	 * read - still lets its owner create, rename and delete entries by name, while opening the folder itself, which is
	 * how it is synced, is refused. Root is not bound by the mode, so each test checks that the folder really cannot be
	 * opened and is skipped otherwise.
	 */
	@Nested
	@DisplayName("Bootstrap rewrite in a folder that cannot be synced")
	class UnsyncableFolderTest {
		/**
		 * Mode `0300`: entries may be created, renamed and deleted by name, but the folder itself cannot be opened.
		 */
		private static final Set<PosixFilePermission> WRITE_AND_SEARCH_ONLY =
			PosixFilePermissions.fromString("-wx------");
		/**
		 * Name the relabel tests give the catalog. The folder's files keep the prefix they carry, so after the relabel
		 * the catalog's name and its storage prefix differ.
		 */
		private static final String RELABELLED_CATALOG = "relabelledCatalog";
		/**
		 * Schema of the catalog under its relabelled name.
		 */
		private static final CatalogSchema RELABELLED_CATALOG_SCHEMA = CatalogSchema._internalBuild(
			RELABELLED_CATALOG, NamingConvention.generate(RELABELLED_CATALOG), null,
			EnumSet.allOf(CatalogEvolutionMode.class), EmptyEntitySchemaAccessor.INSTANCE
		);

		/**
		 * Publishes a warm-up record while the folder cannot be synced, then an append on top of it, and finally a
		 * record once the folder can be synced again. The file the warm-up record superseded must survive the first two
		 * and be released by the third.
		 *
		 * @throws IOException when the folder permissions or the files cannot be read or changed
		 */
		@Test
		@DisplayName("publishes a warm-up record whose folder sync fails, and deletes nothing until a sync succeeds")
		void shouldPublishWarmUpRecordAndKeepRetiredFileUntilFolderSyncSucceeds() throws IOException {
			final StorageOptions storageOptions = eagerCompactionStorageOptions(
				false, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES
			);
			final TransactionOptions transactionOptions = eagerCheckpointTransactionOptions();
			final StorageSettings storageSettings = new StorageSettings(storageOptions, transactionOptions);
			try (
				final DefaultCatalogPersistenceService ioService =
					createPersistenceService(TEST_CATALOG, storageOptions, transactionOptions)
			) {
				final UUID catalogId = UUIDUtil.randomUUID();
				final Path catalogFolder = ioService.getCatalogStoragePath();
				final Path bootstrapFile = catalogFolder.resolve(getCatalogBootstrapFileName(TEST_CATALOG));
				publishWarmUpState(ioService, catalogId);
				final int fileIndexBefore = deserializeCatalogBootstrapRecord(storageSettings, bootstrapFile, 0)
					.catalogFileIndex();
				final Path retiredFile = catalogFolder.resolve(
					CatalogPersistenceService.getCatalogDataStoreFileName(TEST_CATALOG, fileIndexBefore)
				);
				assertTrue(Files.exists(retiredFile), "The published catalog data file must exist before the test!");

				final Set<PosixFilePermission> originalPermissions = takeReadPermissionAway(catalogFolder);
				try {
					// a warm-up flush compacts the catalog data file, which retires the file above, and rewrites the
					// bootstrap file - the rename succeeds, the folder sync after it does not
					assertDoesNotThrow(
						() -> publishWarmUpState(ioService, catalogId),
						"A folder sync failing after the rename must not fail a publication that has already happened!"
					);
					final CatalogBootstrap published =
						deserializeCatalogBootstrapRecord(storageSettings, bootstrapFile, 0);
					assertAll(
						() -> assertEquals(
							1, CatalogBootstrap.getRecordCount(Files.size(bootstrapFile)),
							"The warm-up rewrite must have left exactly its own record!"
						),
						// proves the flush compacted, so the file above really was retired and parked
						() -> assertEquals(fileIndexBefore + 1, published.catalogFileIndex()),
						() -> assertTrue(
							Files.exists(retiredFile),
							"A retired file must be kept while the rename that superseded it may still be lost!"
						)
					);

					// go-live appends into the renamed file; its confirm phase retries the owed sync, which still fails
					assertDoesNotThrow(() -> ioService.goLive(1L));
					assertTrue(
						Files.exists(retiredFile),
						"An append must not delete behind a rename whose folder sync is still owed!"
					);
				} finally {
					Files.setPosixFilePermissions(catalogFolder, originalPermissions);
				}

				// the next publication can sync the folder again, which pays the owed sync and releases what waited
				ioService.getStoragePartPersistenceService(2L)
					.putStoragePart(2L, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
				ioService.storeHeader(
					catalogId, CatalogState.ALIVE, 2L, 1, null, Collections.emptyList(),
					new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(2L))
				);
				assertFalse(
					Files.exists(retiredFile),
					"Once the folder sync succeeds, the retirement parked behind it must be released!"
				);
			}
		}

		/**
		 * Advances the history horizon while the folder cannot be synced, so the trim renames its replacement into
		 * place and then fails. The purge that follows the trim must not run, and a retry with a syncable folder must
		 * complete both. The retry is the decisive check: had the failed step recorded the horizon or the purge, the
		 * retry would find nothing left to do and every generation would stay on disk.
		 *
		 * @throws IOException when the folder permissions or the files cannot be read or changed
		 */
		@Test
		@DisplayName("skips the history purge behind a trim whose folder sync fails, and completes both on a retry")
		void shouldSkipHistoryPurgeWhenFolderSyncFailsAfterTrim() throws IOException {
			final StorageOptions storageOptions = eagerCompactionStorageOptions(
				true, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES
			);
			final TransactionOptions transactionOptions = eagerCheckpointTransactionOptions();
			final StorageSettings storageSettings = new StorageSettings(storageOptions, transactionOptions);
			try (
				final DefaultCatalogPersistenceService ioService =
					createPersistenceService(TEST_CATALOG, storageOptions, transactionOptions)
			) {
				writeSeveralGenerations(ioService);
				final Path catalogFolder = ioService.getCatalogStoragePath();
				final Path bootstrapFile = catalogFolder.resolve(getCatalogBootstrapFileName(TEST_CATALOG));
				final List<File> generations = listCatalogDataFiles();
				// precondition - with time travel on, every compaction left its predecessor behind as history, which
				// is what the purge would reclaim; without it "the purge did not run" would hold vacuously
				assertTrue(
					generations.size() > 2,
					"expected several catalog data files to accumulate, got " + generations.size()
				);
				final long lastVersion = ioService.getLastCatalogVersion();

				final Set<PosixFilePermission> originalPermissions = takeReadPermissionAway(catalogFolder);
				try {
					assertThrows(UnexpectedIOException.class, () -> ioService.advanceHistoryHorizon(lastVersion));
					assertAll(
						// the trim itself was published: only the record of the kept version is left
						() -> assertEquals(1, CatalogBootstrap.getRecordCount(Files.size(bootstrapFile))),
						() -> assertEquals(
							lastVersion,
							deserializeCatalogBootstrapRecord(storageSettings, bootstrapFile, 0).catalogVersion()
						),
						// every generation is still on disk - but a purge would leave them too: it lists the folder,
						// which it cannot read, and deletes nothing. The retry below proves that no purge was recorded
						() -> assertTrue(
							generations.stream().allMatch(File::exists),
							"The history purge must not run behind a trim whose folder sync failed!"
						)
					);
				} finally {
					Files.setPosixFilePermissions(catalogFolder, originalPermissions);
				}

				// a step that had recorded its progress would make this a no-op and leave every generation behind
				assertDoesNotThrow(() -> ioService.advanceHistoryHorizon(lastVersion));
				final List<File> remaining = listCatalogDataFiles();
				assertEquals(
					List.of(generations.getLast().getName()),
					remaining.stream().map(File::getName).toList(),
					"The retry must purge every generation the trimmed bootstrap file no longer reaches!"
				);
			}
		}

		/**
		 * Prevents directory listing while leaving bootstrap trim enabled, then lets a pin release retry the purge.
		 *
		 * @throws IOException when folder permissions or bootstrap records cannot be read or changed
		 */
		@Test
		@DisplayName("retries a failed history purge on pin release when directory listing becomes possible")
		void shouldRetryHistoryPurgeWhenFolderListingFails() throws IOException {
			// With sync disabled, the trim can complete while the subsequent listing is denied.
			final StorageOptions storageOptions = StorageOptions.builder(
				eagerCompactionStorageOptions(true, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES)
			).syncWrites(false).build();
			try (
				final DefaultCatalogPersistenceService ioService =
					createPersistenceService(TEST_CATALOG, storageOptions, eagerCheckpointTransactionOptions())
			) {
				writeSeveralGenerations(ioService);
				final Path catalogFolder = ioService.getCatalogStoragePath();
				final List<File> generations = listCatalogDataFiles();
				assertTrue(generations.size() > 2);
				final long lastVersion = ioService.getLastCatalogVersion();

				final Set<PosixFilePermission> originalPermissions = takeReadPermissionAway(catalogFolder);
				try {
					assertNull(catalogFolder.toFile().listFiles());
					final UnexpectedIOException failure = assertThrows(
						UnexpectedIOException.class, () -> ioService.advanceHistoryHorizon(lastVersion)
					);
					assertTrue(failure.getMessage().contains("list"), failure.getMessage());
					assertEquals(lastVersion, ioService.getOldestRetainedCatalogVersion());
				} finally {
					Files.setPosixFilePermissions(catalogFolder, originalPermissions);
				}

				ioService.catalogVersionPinned(lastVersion);
				ioService.catalogVersionReleased(lastVersion);
				assertEquals(
					List.of(generations.getLast()), listCatalogDataFiles(),
					"Releasing a pin must retry the failed history purge!"
				);
			}
		}

		/**
		 * Advances the history horizon of a relabelled catalog whose folder cannot be listed. The oldest retained
		 * bootstrap is found under the original prefix, so the sweep gets as far as listing the folder and reports that
		 * failure, rather than finding no bootstrap and having nothing to sweep.
		 *
		 * @throws IOException when folder permissions or bootstrap records cannot be read or changed
		 */
		@Test
		@DisplayName("reports a failed history sweep when a relabelled catalog folder cannot be listed")
		void shouldReportHistorySweepFailureAfterRelabelWhenFolderListingFails() throws IOException {
			checkRelabelledCatalogWhileFolderCannotBeListed(
				(relabelled, lastVersion) -> {
					final UnexpectedIOException failure = assertThrows(
						UnexpectedIOException.class, () -> relabelled.advanceHistoryHorizon(lastVersion)
					);
					assertTrue(failure.getMessage().contains("list"), failure.getMessage());
				}
			);
		}

		/**
		 * Resolves a versioned backup of a relabelled catalog whose folder cannot be listed. The bootstrap file still
		 * carries the original prefix, so a lookup that rediscovered the prefix from the new catalog name would find no
		 * bootstrap file and report the version as unavailable.
		 *
		 * @throws IOException when folder permissions or bootstrap records cannot be read or changed
		 */
		@Test
		@DisplayName(
			"finds the versioned backup record under the original prefix when a relabelled folder cannot be listed"
		)
		void shouldCreateVersionedBackupAfterRelabelWhenFolderListingFails() throws IOException {
			checkRelabelledCatalogWhileFolderCannotBeListed(
				(relabelled, lastVersion) -> assertDoesNotThrow(
					() -> relabelled.createBackupTask(null, lastVersion, false, null),
					"A versioned backup must find the bootstrap under the resolved prefix!"
				)
			);
		}

		/**
		 * Resolves a point-in-time backup of a relabelled catalog whose folder cannot be listed. The bootstrap file
		 * still carries the original prefix, so a lookup that rediscovered the prefix from the new catalog name would
		 * find no bootstrap file and report the retained history as unavailable.
		 *
		 * @throws IOException when folder permissions or bootstrap records cannot be read or changed
		 */
		@Test
		@DisplayName(
			"finds the point-in-time backup record under the original prefix when a relabelled folder cannot be listed"
		)
		void shouldCreatePointInTimeBackupAfterRelabelWhenFolderListingFails() throws IOException {
			checkRelabelledCatalogWhileFolderCannotBeListed(
				(relabelled, lastVersion) -> {
					// every record was written before this moment, so the retained history covers it
					final OffsetDateTime moment = OffsetDateTime.now();
					assertDoesNotThrow(
						() -> relabelled.createBackupTask(moment, null, false, null),
						"A point-in-time backup must find the bootstrap under the resolved prefix!"
					);
				}
			);
		}

		/**
		 * Resolves the catalog version at a moment for a relabelled catalog whose folder cannot be listed. The lookup
		 * shares its bootstrap search with the version lookups that build write-ahead log descriptors.
		 *
		 * @throws IOException when folder permissions or bootstrap records cannot be read or changed
		 */
		@Test
		@DisplayName(
			"finds the catalog version at a moment under the original prefix when a relabelled folder cannot be listed"
		)
		void shouldFindCatalogVersionAtMomentAfterRelabelWhenFolderListingFails() throws IOException {
			checkRelabelledCatalogWhileFolderCannotBeListed(
				(relabelled, lastVersion) -> {
					// every record was written before this moment, so the newest one describes it
					final OffsetDateTime moment = OffsetDateTime.now();
					final MaterializedVersionBlock versionBlock = assertDoesNotThrow(
						() -> relabelled.getFirstCatalogVersionAfter(moment),
						"A moment lookup must find the bootstrap under the resolved prefix!"
					);
					assertEquals(lastVersion, versionBlock.endVersion());
				}
			);
		}

		/**
		 * Writes several generations of {@link #TEST_CATALOG}, relabels it to {@link #RELABELLED_CATALOG} and runs the
		 * check while the folder cannot be listed. The folder keeps the bootstrap file named after the original prefix,
		 * so a lookup that rediscovered the prefix by listing the folder would see an empty folder and fall back to the
		 * new catalog name, under which no bootstrap file exists.
		 *
		 * @param check receives the relabelled service and its last catalog version while the folder cannot be listed
		 * @throws IOException when folder permissions or bootstrap records cannot be read or changed
		 */
		private void checkRelabelledCatalogWhileFolderCannotBeListed(
			@Nonnull ObjLongConsumer<DefaultCatalogPersistenceService> check
		) throws IOException {
			// with sync disabled no write opens the folder, so taking the read permission away denies only the listing
			final StorageOptions storageOptions = StorageOptions.builder(
				eagerCompactionStorageOptions(true, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES)
			).syncWrites(false).build();
			try (
				final DefaultCatalogPersistenceService original =
					createPersistenceService(TEST_CATALOG, storageOptions, eagerCheckpointTransactionOptions())
			) {
				writeSeveralGenerations(original);
				final long lastVersion = original.getLastCatalogVersion();
				try (final DefaultCatalogPersistenceService relabelled = (DefaultCatalogPersistenceService)
					original.replaceWith(
						lastVersion,
						RELABELLED_CATALOG,
						NamingConvention.generate(RELABELLED_CATALOG),
						RELABELLED_CATALOG_SCHEMA,
						new WarmUpDataStoreMemoryBuffer(original.getStoragePartPersistenceService(lastVersion)),
						(done, total) -> {
						}
					)
				) {
					final Path catalogFolder = relabelled.getCatalogStoragePath();
					assertTrue(Files.exists(catalogFolder.resolve(getCatalogBootstrapFileName(TEST_CATALOG))));
					assertFalse(Files.exists(catalogFolder.resolve(getCatalogBootstrapFileName(RELABELLED_CATALOG))));
					assertTrue(listCatalogDataFiles().size() > 2);

					final Set<PosixFilePermission> originalPermissions = takeReadPermissionAway(catalogFolder);
					try {
						check.accept(relabelled, lastVersion);
					} finally {
						Files.setPosixFilePermissions(catalogFolder, originalPermissions);
					}
				}
			}
		}

		/**
		 * Relabels a warming-up catalog while its folder cannot be synced, and takes it live on the service the relabel
		 * opened. The relabel's rewrite leaves the folder sync owed in the service it replaces, and the go-live retires
		 * the file the relabel record names - so that file must survive until the new service has paid the debt.
		 * Closing the new service right away tells withheld from released: it drops its parked retirements unrun, but
		 * purges whatever it already handed over.
		 *
		 * @throws IOException when the folder permissions or the files cannot be read or changed
		 */
		@Test
		@DisplayName("keeps the file a relabel record names while the replaced service still owes the folder sync")
		void shouldKeepFileTheRelabelRecordNamesWhileReplacedServiceOwesFolderSync() throws IOException {
			final StorageOptions storageOptions = eagerCompactionStorageOptions(
				false, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES
			);
			final TransactionOptions transactionOptions = eagerCheckpointTransactionOptions();
			try (
				final DefaultCatalogPersistenceService ioService =
					createPersistenceService(TEST_CATALOG, storageOptions, transactionOptions)
			) {
				publishWarmUpState(ioService, UUIDUtil.randomUUID());
				final RelabelledCatalog relabelled = relabelAndGoLiveWhileFolderCannotBeSynced(
					ioService, new StorageSettings(storageOptions, transactionOptions)
				);

				relabelled.service().close();
				assertTrue(
					Files.exists(relabelled.fileTheRelabelRecordNames()),
					"The service a relabel opened must not release a retirement behind the rename the service it " +
						"replaced could not sync!"
				);
			}
		}

		/**
		 * The same relabel and go-live, followed by a publication once the folder can be synced again. That
		 * publication pays the debt the new service inherited and hands the retired file over, so closing the service
		 * then purges it.
		 *
		 * @throws IOException when the folder permissions or the files cannot be read or changed
		 */
		@Test
		@DisplayName("releases that file once the service the relabel opened has synced the folder")
		void shouldReleaseFileTheRelabelRecordNamesOnceFolderSyncSucceeds() throws IOException {
			final StorageOptions storageOptions = eagerCompactionStorageOptions(
				false, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES
			);
			final TransactionOptions transactionOptions = eagerCheckpointTransactionOptions();
			try (
				final DefaultCatalogPersistenceService ioService =
					createPersistenceService(TEST_CATALOG, storageOptions, transactionOptions)
			) {
				final UUID catalogId = UUIDUtil.randomUUID();
				publishWarmUpState(ioService, catalogId);
				final RelabelledCatalog relabelled = relabelAndGoLiveWhileFolderCannotBeSynced(
					ioService, new StorageSettings(storageOptions, transactionOptions)
				);

				try (
					final CatalogPersistenceService<
						LogFileRecordReference, CollectionFileReference, EntityCollectionFileHeader
					> successor = relabelled.service()
				) {
					successor.getStoragePartPersistenceService(2L)
						.putStoragePart(2L, new CatalogSchemaStoragePart(RELABELLED_CATALOG_SCHEMA));
					successor.storeHeader(
						catalogId, CatalogState.ALIVE, 2L, 1, null, Collections.emptyList(),
						new WarmUpDataStoreMemoryBuffer(successor.getStoragePartPersistenceService(2L))
					);
				}
				assertFalse(
					Files.exists(relabelled.fileTheRelabelRecordNames()),
					"Once the folder sync succeeds, the retirement the relabelled catalog parked must be released!"
				);
			}
		}

		/**
		 * Relabels the warming-up catalog to {@link #RELABELLED_CATALOG} while its folder cannot be synced, then takes
		 * it live on the service the relabel opened, still in that folder, and restores the folder's permissions.
		 *
		 * The folder cannot be listed either, so a service that tried to find the storage prefix by listing the folder
		 * would see an empty one and fall back to the new catalog name - opening a second bootstrap file under it. The
		 * folder must therefore still hold the original bootstrap file and no other.
		 *
		 * @param ioService       the service to relabel, with its warm-up state published at least once
		 * @param storageSettings settings to read the bootstrap file with
		 * @return the live service the relabel opened, and the file the relabel record names
		 * @throws IOException when the folder permissions or the files cannot be read or changed
		 */
		@Nonnull
		private RelabelledCatalog relabelAndGoLiveWhileFolderCannotBeSynced(
			@Nonnull DefaultCatalogPersistenceService ioService,
			@Nonnull StorageSettings storageSettings
		) throws IOException {
			final Path catalogFolder = ioService.getCatalogStoragePath();
			final Path bootstrapFile = catalogFolder.resolve(getCatalogBootstrapFileName(TEST_CATALOG));
			final Set<PosixFilePermission> originalPermissions = takeReadPermissionAway(catalogFolder);
			final CatalogPersistenceService<
				LogFileRecordReference, CollectionFileReference, EntityCollectionFileHeader
			> successor;
			final int relabelledFileIndex;
			try {
				// a warming-up relabel rewrites the bootstrap file at version zero; the rename succeeds and the folder
				// sync after it fails, which the replaced service records as owed and then closes with
				successor = assertDoesNotThrow(
					() -> ioService.replaceWith(
						0L,
						RELABELLED_CATALOG,
						NamingConvention.generate(RELABELLED_CATALOG),
						RELABELLED_CATALOG_SCHEMA,
						new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L)),
						(done, total) -> {
						}
					)
				);
				relabelledFileIndex = deserializeCatalogBootstrapRecord(storageSettings, bootstrapFile, 0)
					.catalogFileIndex();
				assertDoesNotThrow(() -> successor.goLive(1L));
			} finally {
				Files.setPosixFilePermissions(catalogFolder, originalPermissions);
			}
			// the relabel renamed the catalog, not its files: the go-live appended to the one bootstrap file there is
			final String[] bootstrapFiles = Objects.requireNonNull(
				catalogFolder.toFile().list((dir, name) -> name.endsWith(CatalogPersistenceService.BOOT_FILE_SUFFIX))
			);
			assertArrayEquals(
				new String[]{getCatalogBootstrapFileName(TEST_CATALOG)}, bootstrapFiles,
				"The folder must hold exactly the bootstrap file named after its storage prefix, got " +
					Arrays.toString(bootstrapFiles)
			);
			final CatalogBootstrap liveRecord = deserializeCatalogBootstrapRecord(
				storageSettings, bootstrapFile, CatalogBootstrap.getPositionForRecord(1)
			);
			// proves the go-live compacted, so the file the relabel record names really was retired and parked
			assertEquals(relabelledFileIndex + 1, liveRecord.catalogFileIndex());
			return new RelabelledCatalog(
				successor,
				catalogFolder.resolve(
					CatalogPersistenceService.getCatalogDataStoreFileName(TEST_CATALOG, relabelledFileIndex)
				)
			);
		}

		/**
		 * The service a relabel opened, and the file the relabel record names.
		 *
		 * @param service                   the live service the relabel opened
		 * @param fileTheRelabelRecordNames the catalog data file the relabel record names, retired by the go-live
		 */
		private record RelabelledCatalog(
			@Nonnull CatalogPersistenceService<
				LogFileRecordReference, CollectionFileReference, EntityCollectionFileHeader
			> service,
			@Nonnull Path fileTheRelabelRecordNames
		) {
		}

		/**
		 * Publishes the warm-up state the way a warm-up flush does: rewrites the catalog schema part, which leaves its
		 * previous copy as waste, and stores the header at version zero.
		 *
		 * @param ioService the service under test
		 * @param catalogId identifier of the catalog, the same on every flush
		 */
		private void publishWarmUpState(@Nonnull DefaultCatalogPersistenceService ioService, @Nonnull UUID catalogId) {
			ioService.getStoragePartPersistenceService(0L)
				.putStoragePart(0L, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
			ioService.storeHeader(
				catalogId, CatalogState.WARMING_UP, 0L, 1, null, Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
			);
		}

		/**
		 * Takes the read permission away from the folder, leaving write and search, and skips the test unless the
		 * folder then really cannot be opened.
		 *
		 * @param folder the folder to restrict
		 * @return the permissions to restore afterwards
		 * @throws IOException when the permissions cannot be read or changed
		 */
		@Nonnull
		private Set<PosixFilePermission> takeReadPermissionAway(@Nonnull Path folder) throws IOException {
			assumeTrue(
				Files.getFileStore(folder).supportsFileAttributeView(PosixFileAttributeView.class),
				"POSIX permissions are needed to make a folder impossible to open"
			);
			final Set<PosixFilePermission> originalPermissions = Files.getPosixFilePermissions(folder);
			Files.setPosixFilePermissions(folder, WRITE_AND_SEARCH_ONLY);
			// checked directly, the way the folder sync opens it - inferring it from the user name proves nothing
			final boolean stillOpens = canBeOpened(folder);
			if (stillOpens) {
				Files.setPosixFilePermissions(folder, originalPermissions);
			}
			assumeFalse(stillOpens, "the folder still opens without the read permission - running as root?");
			return originalPermissions;
		}

		/**
		 * Tells whether the folder can be opened the way a folder sync opens it.
		 *
		 * @param folder the folder to open
		 * @return true when a read channel on the folder could be opened
		 */
		private boolean canBeOpened(@Nonnull Path folder) {
			try (final FileChannel ignored = FileChannel.open(folder, StandardOpenOption.READ)) {
				return true;
			} catch (IOException e) {
				return false;
			}
		}

	}

	/**
	 * Finds the index of the first existing file for a given catalog name.
	 *
	 * @param catalogName the name of the catalog
	 * @return the index of the first existing file, or 0 if no files exist
	 */
	private int findFirstExistingFileIndex(@Nonnull String catalogName) {
		final Pattern pattern = getCatalogDataStoreFileNamePattern(catalogName);
		final File[] catalogFiles = getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST)
			.resolve(catalogName)
			.toFile()
			.listFiles(
				(dir, name) -> name.endsWith(CATALOG_FILE_SUFFIX)
			);
		if (catalogFiles.length == 0) {
			return 0;
		} else {
			int maxIndex = Integer.MAX_VALUE;
			for (File catalogFile : catalogFiles) {
				final String name = catalogFile.getName();
				final Matcher matcher = pattern.matcher(name);
				if (matcher.matches()) {
					final int index = Integer.parseInt(matcher.group(1));
					if (maxIndex > index) {
						maxIndex = index;
					}
				}
			}
			return maxIndex == Integer.MAX_VALUE ? 0 : maxIndex;
		}
	}

	/**
	 * Verifies that the `timeTravelSizeLimitBytes` guard reclaims history on real files, exercising the plumbing the
	 * pure {@link TimeTravelRetention} tests cannot reach: the directory scan, the generation
	 * pins read out of real catalog headers, and the seam that trims the bootstrap file and deletes the files.
	 *
	 * The guard is invoked synchronously here rather than through its {@link Scheduler} task, which is mocked away -
	 * awaiting an asynchronous purge would only add flakiness to an otherwise deterministic assertion.
	 *
	 * The lock-order test is the one exception: it runs the guard through a real {@link Scheduler} over an inline
	 * executor, because the deadlock it reproduces exists only while the guard runs on the thread that schedules it.
	 */
	@Nested
	@DisplayName("Time travel size guard")
	class TimeTravelSizeGuardTest {

		/**
		 * The longest any single wait of the lock-order test may take before it is reported as a failure.
		 */
		private static final Duration WAIT_LIMIT = Duration.ofSeconds(30L);

		/**
		 * The states of the advancer start gate.
		 */
		private enum GateState {
			ARMED, STARTED, CANCELLED
		}

		/**
		 * Models the immediate executor with a zero-delay submission for every size guard run. The guard has no
		 * configured delay and `DelayedAsyncTask` uses its minimal scheduling gap only to throttle dispatch, so
		 * this executor can run the command inline even when the computed delay is positive.
		 * The first guard submission by the thread that {@link #arm(Thread) armed} the gate starts the history
		 * horizon advancer and waits until it returns or blocks on a lock held by the submitting thread.
		 *
		 * The guard's first submission is recognised by its call stack, because nothing else tells it apart: every
		 * {@link io.evitadb.core.executor.DelayedAsyncTask} on the shared scheduler submits the same kind of opaque
		 * lambda, and neither the guard task nor its command is reachable from a test without reflection. A
		 * submission is the guard's when the innermost frame of the service on its stack is
		 * `scheduleTimeTravelSizeGuard`; its command is then kept, and later submissions are recognised by that
		 * command's identity. If the guard goes unrecognised, {@link #awaitGate()} times out.
		 */
		private static final class GatedInlineSchedulerExecutor extends ImmediateScheduledThreadPoolExecutor {
			/**
			 * The history horizon advancer that the next guard submission of the armed thread starts.
			 */
			private final ThreadLocal<Thread> horizonAdvancer = new ThreadLocal<>();
			/**
			 * Serializes cancellation with the transition to started and the thread start itself.
			 */
			private final ReentrantLock gateLock = new ReentrantLock();
			/**
			 * The state of the gate, guarded by {@link #gateLock}.
			 */
			private GateState gateState = GateState.ARMED;
			/**
			 * Opened once the gated guard submission has let the advancer settle, or has given up on it.
			 */
			private final CountDownLatch gateReached = new CountDownLatch(1);
			/**
			 * Why the gate did not hold the guard back as intended, or `null` while it did.
			 */
			private final AtomicReference<String> gateFailure = new AtomicReference<>();
			/**
			 * The guard task's command, recognised at its first submission - the task submits the same instance on
			 * every run.
			 */
			private volatile Runnable guardCommand;

			/**
			 * Creates the executor with daemon workers for the delayed tasks.
			 */
			private GatedInlineSchedulerExecutor() {
				setThreadFactory(Thread.ofPlatform().daemon().factory());
			}

			/**
			 * Arms the gate for the next guard submission the calling thread makes.
			 *
			 * @param advancer the unstarted thread that advances the history horizon
			 */
			private void arm(@Nonnull Thread advancer) {
				this.horizonAdvancer.set(advancer);
			}

			/**
			 * Waits until the armed guard submission has passed the gate.
			 *
			 * @return whether the gate was passed within the test's `WAIT_LIMIT`
			 * @throws InterruptedException if the waiting thread is interrupted
			 */
			private boolean awaitGate() throws InterruptedException {
				return this.gateReached.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
			}

			/**
			 * Returns why the gate did not hold the guard back as intended.
			 *
			 * @return the reason, or `null` when the gate held the guard back until the advancer had settled
			 */
			@Nullable
			private String getGateFailure() {
				return this.gateFailure.get();
			}

			/**
			 * Cancels an armed gate before cleanup inspects either worker.
			 */
			private void cancelGate() {
				this.gateLock.lock();
				try {
					if (this.gateState == GateState.ARMED) {
						this.gateState = GateState.CANCELLED;
					}
				} finally {
					this.gateLock.unlock();
				}
			}

			/**
			 * Starts the advancer if cleanup has not cancelled the gate.
			 *
			 * @param advancer the unstarted thread that advances the history horizon
			 * @return whether the thread was started
			 */
			private boolean startAdvancer(@Nonnull Thread advancer) {
				this.gateLock.lock();
				try {
					if (this.gateState != GateState.ARMED) {
						return false;
					}
					this.gateState = GateState.STARTED;
					advancer.start();
					return true;
				} finally {
					this.gateLock.unlock();
				}
			}

			/**
			 * Runs the guard inline with its delay replaced by zero; every other command keeps the inherited
			 * behaviour and its own delay. When the armed submission wins the gate, it first starts the advancer and
			 * lets it settle - see {@link #letAdvancerSettle(Thread)}.
			 *
			 * A gate failure is recorded, never thrown: this runs inside the publication of the service, and an
			 * exception thrown here would unwind it with the guard's next run still planned.
			 *
			 * @param command the task to run
			 * @param delay   the delay before the task runs, ignored for the guard
			 * @param unit    the unit of the delay
			 * @return the future of the task
			 */
			@Nonnull
			@Override
			public ScheduledFuture<?> schedule(@Nonnull Runnable command, long delay, @Nonnull TimeUnit unit) {
				if (this.guardCommand == null && isSchedulingSizeGuard()) {
					this.guardCommand = command;
				}
				if (command != this.guardCommand) {
					return super.schedule(command, delay, unit);
				}
				final Thread advancer = this.horizonAdvancer.get();
				if (advancer != null) {
					this.horizonAdvancer.remove();
					if (startAdvancer(advancer)) {
						try {
							letAdvancerSettle(advancer);
						} finally {
							this.gateReached.countDown();
						}
					}
				}
				return super.schedule(command, 0L, unit);
			}

			/**
			 * Waits until the history horizon advancer has either returned or blocked on a lock the
			 * calling thread holds - the thread that is about to run the guard inline. Blocked is what a publication
			 * scheduling the guard under the bootstrap lock produces: the advancer then holds the history horizon
			 * lock and waits for the bootstrap lock. Returned is what a publication that releases the bootstrap lock
			 * first produces, and without that exit the gate would wait out its limit on correct code.
			 *
			 * The blocking is read from the lock owner the JVM reports for the advancer's wait - the information its
			 * deadlock detection uses - so the gate needs no knowledge of the method the advancer waits in.
			 *
			 * @param advancer the thread advancing the history horizon
			 */
			private void letAdvancerSettle(@Nonnull Thread advancer) {
				if (!awaitReturnOrPublisherLock(advancer)) {
					this.gateFailure.set(
						"the history horizon advancer neither returned nor blocked on a lock of the publishing " +
							"thread within " + WAIT_LIMIT
					);
				}
			}

			/**
			 * Tells whether the submission being made comes from the size guard's scheduling method.
			 *
			 * @return whether the innermost frame of the service on the current stack is `scheduleTimeTravelSizeGuard`
			 */
			private static boolean isSchedulingSizeGuard() {
				return StackWalker.getInstance().walk(
					frames -> frames
						.filter(frame -> frame.getClassName().equals(DefaultCatalogPersistenceService.class.getName()))
						.findFirst()
						.map(frame -> frame.getMethodName().equals("scheduleTimeTravelSizeGuard"))
						.orElse(false)
				);
			}
		}

		/**
		 * Waits for a worker to return or block on a lock held by the calling thread, which must be the thread
		 * publishing the bootstrap record. Blocking is reported for any lock that thread owns.
		 *
		 * @param worker the thread that needs the bootstrap lock
		 * @return whether either outcome was observed before the deadline
		 */
		private static boolean awaitReturnOrPublisherLock(@Nonnull Thread worker) {
			final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
			final long publisherId = Thread.currentThread().threadId();
			final long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
			while (worker.isAlive()) {
				final ThreadInfo threadInfo = threadBean.getThreadInfo(worker.threadId());
				if (threadInfo != null && threadInfo.getLockOwnerId() == publisherId) {
					return true;
				}
				if (System.nanoTime() - deadline >= 0L) {
					return false;
				}
				LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1L));
			}
			return true;
		}

		/**
		 * Gives each worker a bounded join even if the test thread is interrupted.
		 *
		 * @param workers the threads to join
		 * @return whether an interrupt was cleared and must be restored after teardown
		 */
		private static boolean joinWorkers(@Nonnull Thread... workers) {
			boolean interrupted = Thread.interrupted();
			for (final Thread worker : workers) {
				final long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
				long remainingNanos;
				while (worker.isAlive() && (remainingNanos = deadline - System.nanoTime()) > 0L) {
					try {
						TimeUnit.NANOSECONDS.timedJoin(worker, remainingNanos);
					} catch (InterruptedException e) {
						interrupted = true;
					}
				}
			}
			return Thread.interrupted() || interrupted;
		}

		/**
		 * Describes the deadlock the threads are caught in together, if they are.
		 *
		 * @param threads the threads that must not deadlock with each other
		 * @return the description naming each thread, the method of the service it waits in and the thread holding
		 *         the lock it waits for, or `null` when the threads are not all deadlocked
		 */
		@Nullable
		private static String describeDeadlock(@Nonnull Thread... threads) {
			final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
			final long[] deadlockedIds = threadBean.findDeadlockedThreads();
			final long[] threadIds = Arrays.stream(threads).mapToLong(Thread::threadId).toArray();
			if (deadlockedIds == null ||
				!Arrays.stream(threadIds).allMatch(id -> Arrays.stream(deadlockedIds).anyMatch(it -> it == id))) {
				return null;
			}
			final StringBuilder description = new StringBuilder(512).append("deadlock between");
			for (int i = 0; i < threads.length; i++) {
				description.append(i == 0 ? " " : " and ").append(threads[i].getName());
			}
			for (final ThreadInfo threadInfo : threadBean.getThreadInfo(threadIds, Integer.MAX_VALUE)) {
				final String waitingIn = Arrays.stream(threadInfo.getStackTrace())
					.filter(frame -> frame.getClassName().equals(DefaultCatalogPersistenceService.class.getName()))
					.findFirst()
					.map(StackTraceElement::getMethodName)
					.orElse("an unknown method");
				description.append("; ").append(threadInfo.getThreadName()).append(" waits in ").append(waitingIn)
					.append(" for a lock held by ").append(threadInfo.getLockOwnerName());
			}
			return description.toString();
		}

		/**
		 * Waits for publication to finish or for the JVM to report a deadlock involving both workers.
		 *
		 * @param publisher the thread publishing the bootstrap record
		 * @param advancer the thread advancing the history horizon
		 * @return the deadlock description, or `null` if no deadlock was detected in time
		 * @throws InterruptedException if the test thread is interrupted while waiting
		 */
		@Nullable
		private static String awaitPublication(@Nonnull Thread publisher, @Nonnull Thread advancer)
			throws InterruptedException {
			final long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
			while (publisher.isAlive()) {
				final String deadlock = describeDeadlock(publisher, advancer);
				if (deadlock != null) {
					return deadlock;
				}
				final long remainingNanos = deadline - System.nanoTime();
				if (remainingNanos <= 0L) {
					break;
				}
				TimeUnit.NANOSECONDS.timedJoin(publisher, Math.min(remainingNanos, TimeUnit.MILLISECONDS.toNanos(10L)));
			}
			return null;
		}

		/**
		 * Publishes a bootstrap record while another thread advances the history horizon. The publication schedules
		 * the size guard, and on an inline executor the guard runs at once on the publishing thread and takes the
		 * history horizon lock. That must not happen while the publication still holds the bootstrap lock, because
		 * the history horizon advance takes the same two locks the other way round.
		 *
		 * The executor's gate makes the interleaving deterministic: the advance starts when the guard is submitted
		 * and settles - blocked or returned - before the guard runs. Once both threads have been inspected, each one
		 * still alive is interrupted. The advancer waits for the bootstrap lock interruptibly, so its giving up
		 * releases the history horizon lock and a deadlock unwinds instead of outliving the test.
		 *
		 * @throws InterruptedException if the test thread is interrupted while waiting
		 */
		@Test
		@DisplayName("should not deadlock when the history horizon advances during bootstrap publication")
		void shouldNotDeadlockWhenHistoryHorizonAdvancesDuringBootstrapPublication() throws InterruptedException {
			final GatedInlineSchedulerExecutor executor = new GatedInlineSchedulerExecutor();
			final Scheduler scheduler = new Scheduler(executor);
			boolean workersStopped = true;
			boolean interrupted = false;
			try {
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(Long.MAX_VALUE),
					eagerCheckpointTransactionOptions(),
					scheduler,
					Mockito.mock(ExportFileService.class)
				);
				try {
					writeSeveralGenerations(ioService);
					final long horizon = VERSIONS_WRITTEN - 1L;
					final long nextVersion = VERSIONS_WRITTEN + 1L;
					final UUID catalogId = ioService.getCatalogHeader(VERSIONS_WRITTEN).catalogId();
					// precondition - an advance with nothing to trim never asks for the bootstrap lock at all
					assertTrue(ioService.computeRetainedHistoryBytes() > 0L, "the fixture must retain history to trim");
					assertTrue(
						ioService.getOldestRetainedCatalogVersion() < horizon, "older records must be trimmable"
					);

					final AtomicReference<Throwable> horizonFailure = new AtomicReference<>();
					final Thread horizonAdvancer = Thread.ofPlatform().daemon().name("history-horizon-advancer")
						.uncaughtExceptionHandler((thread, failure) -> horizonFailure.set(failure))
						.unstarted(() -> ioService.advanceHistoryHorizon(horizon));
					final AtomicReference<Throwable> publicationFailure = new AtomicReference<>();
					final Thread bootstrapPublisher = Thread.ofPlatform().daemon().name("bootstrap-publisher")
						.uncaughtExceptionHandler((thread, failure) -> publicationFailure.set(failure))
						.unstarted(() -> {
							final CatalogOffsetIndexStoragePartPersistenceService storage =
								ioService.getStoragePartPersistenceService(nextVersion);
							storage.putStoragePart(nextVersion, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
							executor.arm(horizonAdvancer);
							ioService.storeHeader(
								catalogId, CatalogState.ALIVE, nextVersion, 1, null, Collections.emptyList(),
								new WarmUpDataStoreMemoryBuffer(storage)
							);
						});

					final boolean gateReached;
					final boolean publicationFinished;
					final String deadlock;
					bootstrapPublisher.start();
					workersStopped = false;
					try {
						gateReached = executor.awaitGate();
						deadlock = gateReached ? awaitPublication(bootstrapPublisher, horizonAdvancer) : null;
						publicationFinished = !bootstrapPublisher.isAlive();
					} catch (InterruptedException e) {
						interrupted = true;
						throw e;
					} finally {
						executor.cancelGate();
						if (horizonAdvancer.isAlive()) {
							horizonAdvancer.interrupt();
						}
						if (bootstrapPublisher.isAlive()) {
							bootstrapPublisher.interrupt();
						}
						interrupted |= joinWorkers(bootstrapPublisher, horizonAdvancer);
						final boolean publisherStopped = !bootstrapPublisher.isAlive();
						final boolean advancerStopped = !horizonAdvancer.isAlive();
						workersStopped = publisherStopped && advancerStopped;
						assertTrue(workersStopped, "the workers survived teardown and the service was left open");
					}
					if (interrupted) {
						throw new InterruptedException("interrupted while joining the publication and horizon workers");
					}
					assertTrue(
						gateReached,
						() -> "the publication must reach the gate, publication failure: " + publicationFailure.get()
					);
					assertNull(
						executor.getGateFailure(), "the gate must hold the guard back until the advancer settles"
					);
					assertNull(deadlock, "the publication and the history horizon advance must not deadlock");
					assertTrue(publicationFinished, "the publication must finish within " + WAIT_LIMIT);
					assertNull(publicationFailure.get(), "the publication must succeed");
					assertNull(horizonFailure.get(), "the history horizon advance must succeed");
					assertEquals(
						horizon, ioService.getOldestRetainedCatalogVersion(),
						"the history horizon advance must trim the bootstrap file"
					);
				} finally {
					if (workersStopped) {
						ioService.close();
					}
				}
			} finally {
				try {
					if (workersStopped) {
						scheduler.close();
					} else {
						scheduler.shutdownNow();
					}
				} finally {
					if (interrupted) {
						Thread.currentThread().interrupt();
					}
				}
			}
		}

		/**
		 * Verifies that a durable checkpoint submits the guard with the bootstrap lock released even when retirement
		 * handover fails, and that neither the handover failure nor the guard's scheduling failure escapes the
		 * publication once its record is on disk.
		 */
		@Test
		@DisplayName("should schedule the guard when retirement handover fails after bootstrap publication")
		void shouldScheduleGuardWhenRetirementHandoverFailsAfterPublication() {
			final Scheduler scheduler = Mockito.mock(Scheduler.class);
			final StorageOptions storageOptions = timeTravelStorageOptions(Long.MAX_VALUE);
			final TransactionOptions transactionOptions = deferredCheckpointTransactionOptions();
			final StorageSettings bootstrapSettings =
				new StorageSettings(storageOptions, transactionOptions).modifyForBootstrapFile();
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					storageOptions,
					transactionOptions,
					scheduler,
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(
					getLastCatalogBootstrap(TEST_CATALOG, bootstrapSettings).catalogVersion() < VERSIONS_WRITTEN,
					"the final record must still be waiting for publication"
				);
				// Complete the initial guard run so it can accept a new submission from the checkpoint.
				final ArgumentCaptor<Runnable> initialGuard = ArgumentCaptor.forClass(Runnable.class);
				Mockito.verify(scheduler)
					.schedule(initialGuard.capture(), ArgumentMatchers.eq(0L), any(TimeUnit.class));
				final Runnable guardCommand = initialGuard.getValue();
				guardCommand.run();

				final long horizon = VERSIONS_WRITTEN - 1L;
				assertTrue(
					ioService.getOldestRetainedCatalogVersion() < horizon, "the fixture must have records to trim"
				);
				final AtomicReference<Throwable> probeFailure = new AtomicReference<>();
				final Thread bootstrapProbe = Thread.ofPlatform().daemon().name("bootstrap-lock-probe")
					.uncaughtExceptionHandler((thread, failure) -> probeFailure.set(failure))
					.unstarted(() -> ioService.trimBootstrapFile(horizon));
				final AtomicBoolean probeReturnedDuringSubmission = new AtomicBoolean();

				final AtomicInteger handoverFailures = new AtomicInteger();
				failRetirementHandover(scheduler, handoverFailures);
				final AtomicInteger guardSubmissions = new AtomicInteger();
				final AtomicInteger handoverFailuresAtGuardSubmission = new AtomicInteger(-1);
				Mockito.doAnswer(invocation -> {
					guardSubmissions.incrementAndGet();
					handoverFailuresAtGuardSubmission.set(handoverFailures.get());
					bootstrapProbe.start();
					probeReturnedDuringSubmission.set(
						awaitReturnOrPublisherLock(bootstrapProbe) && !bootstrapProbe.isAlive()
					);
					throw new IllegalStateException("guard submission failed");
				}).when(scheduler).schedule(
					ArgumentMatchers.same(guardCommand), ArgumentMatchers.anyLong(), any(TimeUnit.class)
				);

				final Throwable failure;
				try {
					failure = catchThrowable(ioService::checkpoint);
				} finally {
					if (bootstrapProbe.isAlive()) {
						bootstrapProbe.interrupt();
						try {
							bootstrapProbe.join(WAIT_LIMIT);
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
							fail("interrupted while joining the bootstrap lock probe", e);
						}
						assertFalse(bootstrapProbe.isAlive(), "the bootstrap lock probe survived teardown");
					}
				}
				final long publishedVersion = getLastCatalogBootstrap(TEST_CATALOG, bootstrapSettings).catalogVersion();
				assertAll(
					() -> assertTrue(handoverFailures.get() > 0, "the retirement handover must have failed"),
					() -> assertNull(failure, "no failure may escape the publication once its record is durable"),
					() -> assertEquals(
						VERSIONS_WRITTEN, publishedVersion,
						"the new record must be durable when retirement handover fails"
					),
					() -> assertEquals(
						1, guardSubmissions.get(), "the durable publication must still submit the guard exactly once"
					),
					() -> assertTrue(
						handoverFailuresAtGuardSubmission.get() > 0,
						"the retirement handover must have failed before the guard was submitted"
					),
					() -> assertTrue(
						probeReturnedDuringSubmission.get(),
						"the bootstrap lock probe must return during guard submission after failed retirement handover"
					),
					() -> assertNull(probeFailure.get(), "the bootstrap lock probe must succeed")
				);
			}
		}

		/**
		 * Verifies that a deferred checkpoint whose retirement handover fails after its record is durable still settles
		 * the checkpoint it published, and hands over the retirements queued behind the failed one.
		 *
		 * The handover runs once the record is on disk. A failure escaping the publication would skip the bookkeeping
		 * of its caller: the service would keep reporting the version before the record, and the checkpoint it already
		 * published would stay owed and be written again.
		 */
		@Test
		@DisplayName("should settle the checkpoint when retirement handover fails after bootstrap publication")
		void shouldSettleCheckpointWhenRetirementHandoverFailsAfterPublication() {
			final Scheduler scheduler = Mockito.mock(Scheduler.class);
			final StorageOptions storageOptions = eagerCompactionStorageOptions(false, 0L);
			final TransactionOptions transactionOptions = deferredCheckpointTransactionOptions();
			final StorageSettings bootstrapSettings =
				new StorageSettings(storageOptions, transactionOptions).modifyForBootstrapFile();
			final AtomicInteger handoverFailures = new AtomicInteger();
			final CatalogBootstrap publishedRecord;
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					storageOptions,
					transactionOptions,
					scheduler,
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(ioService.getLastCatalogVersion() < VERSIONS_WRITTEN, "the fixture must owe a checkpoint");
				// each parked retirement keeps a superseded catalog file on disk, so the published file plus two more
				// means at least one retirement waits behind the one that will fail
				assertTrue(
					listCatalogDataFiles().size() >= 3,
					"the fixture must park at least two retirements before the checkpoint"
				);
				failRetirementHandover(scheduler, handoverFailures);
				final int recordsBefore = countBootstrapRecords();

				final Throwable checkpointFailure = catchThrowable(ioService::checkpoint);
				publishedRecord = getLastCatalogBootstrap(TEST_CATALOG, bootstrapSettings);
				final long reportedVersion = ioService.getLastCatalogVersion();
				final int recordsAfterCheckpoint = countBootstrapRecords();
				ioService.checkpoint();
				final int recordsAfterRepeatedCheckpoint = countBootstrapRecords();

				assertAll(
					() -> assertTrue(handoverFailures.get() > 0, "the retirement handover must have failed"),
					() -> assertNull(checkpointFailure, "a handover failure after publication must not propagate"),
					() -> assertEquals(
						VERSIONS_WRITTEN, publishedRecord.catalogVersion(), "the checkpoint must publish its record"
					),
					() -> assertEquals(
						recordsBefore + 1, recordsAfterCheckpoint, "the checkpoint must append exactly one record"
					),
					() -> assertEquals(
						publishedRecord.catalogVersion(), reportedVersion,
						"the service must report the version of the record it published"
					),
					() -> assertEquals(
						recordsAfterCheckpoint, recordsAfterRepeatedCheckpoint,
						"a published checkpoint must not stay owed and be written again"
					)
				);
			}
			// time travel is off, so the maintainer deletes every file handed over to it when it closes - a retirement
			// left parked behind the failed one would keep its file on disk
			assertEquals(
				List.of(publishedRecord.catalogFileIndex()),
				listCatalogDataFiles().stream().map(file -> getIndexFromCatalogFileName(file.getName())).toList(),
				"every retirement the published record released must be handed over, not only the one that failed"
			);
		}

		/**
		 * Verifies that a relabel whose retirement handover fails after its record is durable still settles the
		 * checkpoint an earlier round owes. The owed record addresses the catalog as it was before the relabel, and the
		 * bootstrap file is read back by position, so publishing it on close would put it behind the relabel's record.
		 */
		@Test
		@DisplayName("should not publish the owed checkpoint behind a relabel whose retirement handover fails")
		void shouldNotPublishOwedCheckpointBehindRelabelWhenHandoverFails() {
			final Scheduler scheduler = Mockito.mock(Scheduler.class);
			final StorageOptions storageOptions = eagerCompactionStorageOptions(false, 0L);
			final TransactionOptions transactionOptions = deferredCheckpointTransactionOptions();
			final StorageSettings bootstrapSettings =
				new StorageSettings(storageOptions, transactionOptions).modifyForBootstrapFile();
			final AtomicInteger handoverFailures = new AtomicInteger();
			final AtomicReference<
				CatalogPersistenceService<LogFileRecordReference, CollectionFileReference, EntityCollectionFileHeader>
			> relabelled = new AtomicReference<>();
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				TEST_CATALOG,
				new CatalogFolderId(TEST_CATALOG),
				storageOptions,
				transactionOptions,
				scheduler,
				Mockito.mock(ExportFileService.class)
			);
			final int recordsBefore;
			final Throwable relabelFailure;
			final CatalogBootstrap relabelRecord;
			try {
				writeSeveralGenerations(ioService);
				assertTrue(
					ioService.getLastCatalogVersion() < ioService.getLastAppliedCatalogVersion(),
					"the fixture must owe a checkpoint"
				);
				failRetirementHandover(scheduler, handoverFailures);
				recordsBefore = countBootstrapRecords();

				relabelFailure = catchThrowable(
					() -> relabelled.set(
						ioService.replaceWith(
							VERSIONS_WRITTEN,
							RENAMED_CATALOG,
							NamingConvention.generate(RENAMED_CATALOG),
							CatalogSchema._internalBuild(
								RENAMED_CATALOG, NamingConvention.generate(RENAMED_CATALOG), null,
								EnumSet.allOf(CatalogEvolutionMode.class), EmptyEntitySchemaAccessor.INSTANCE
							),
							new WarmUpDataStoreMemoryBuffer(
								ioService.getStoragePartPersistenceService(VERSIONS_WRITTEN)
							),
							(done, total) -> {
							}
						)
					)
				);
				relabelRecord = getLastCatalogBootstrap(TEST_CATALOG, bootstrapSettings);
			} finally {
				// a relabel that succeeded has closed the service already; a failed one leaves closing to the caller,
				// and that close publishes whatever checkpoint is still owed
				ioService.close();
				final CatalogPersistenceService<?, ?, ?> theRelabelled = relabelled.get();
				if (theRelabelled != null) {
					theRelabelled.close();
				}
			}
			final CatalogBootstrap lastRecord = getLastCatalogBootstrap(TEST_CATALOG, bootstrapSettings);
			final int recordsAfterClose = countBootstrapRecords();

			assertAll(
				() -> assertTrue(handoverFailures.get() > 0, "the retirement handover must have failed"),
				() -> assertNull(relabelFailure, "a handover failure after publication must not fail the relabel"),
				() -> assertEquals(
					recordsBefore + 1, recordsAfterClose, "only the relabel may append a record to the bootstrap file"
				),
				() -> assertEquals(
					relabelRecord.fileLocation(), lastRecord.fileLocation(),
					"the relabel's record must stay the last one in the bootstrap file"
				)
			);
		}

		/**
		 * Makes every purge submission of the obsolete file maintainer fail while it hands over a retired data file,
		 * that is while `ObsoleteFileMaintainer#removeFileWhenNotUsed` is on the stack, and counts the failures.
		 *
		 * The maintainer registers the file before it submits the purge, so the failure loses no file; what it tests is
		 * whether the publication that released the retirement survives it.
		 *
		 * @param scheduler        the mocked scheduler of the service under test
		 * @param handoverFailures incremented by every submission made to fail
		 */
		private static void failRetirementHandover(
			@Nonnull Scheduler scheduler,
			@Nonnull AtomicInteger handoverFailures
		) {
			Mockito.doAnswer(invocation -> {
				handoverFailures.incrementAndGet();
				throw new IllegalStateException("purge submission failed");
			}).when(scheduler).schedule(
				ArgumentMatchers.<Runnable>argThat(ignored -> StackWalker.getInstance().walk(
					frames -> frames.anyMatch(
						frame -> frame.getClassName().equals(ObsoleteFileMaintainer.class.getName()) &&
							frame.getMethodName().equals("removeFileWhenNotUsed")
					)
				)),
				ArgumentMatchers.anyLong(), any(TimeUnit.class)
			);
		}

		/**
		 * Counts the records in the bootstrap file of the test catalog.
		 *
		 * @return the number of records
		 */
		private int countBootstrapRecords() {
			return CatalogBootstrap.getRecordCount(
				getTestDirectory()
					.resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST)
					.resolve(TEST_CATALOG)
					.resolve(getCatalogBootstrapFileName(TEST_CATALOG))
					.toFile()
					.length()
			);
		}

		/**
		 * Verifies that interrupting bootstrap trimming preserves the lock acquisition failure and interrupt flag.
		 */
		@Test
		@DisplayName("should preserve the interrupt when acquiring the bootstrap lock for trimming")
		void shouldPreserveInterruptWhenTrimmingBootstrap() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(Long.MAX_VALUE),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				final long horizon = VERSIONS_WRITTEN - 1L;
				assertTrue(
					ioService.getOldestRetainedCatalogVersion() < horizon, "the fixture must have records to trim"
				);

				Thread.currentThread().interrupt();
				try {
					final GenericEvitaInternalError failure = assertThrows(
						GenericEvitaInternalError.class, () -> ioService.trimBootstrapFile(horizon)
					);
					assertInstanceOf(
						InterruptedException.class, failure.getCause(), "the cause must be the lock interruption"
					);
					assertTrue(Thread.currentThread().isInterrupted(), "the interrupt flag must be preserved");
				} finally {
					Thread.interrupted();
				}
				ioService.trimBootstrapFile(horizon);
				assertEquals(horizon, ioService.getOldestRetainedCatalogVersion());
			}
		}

		/**
		 * Verifies that publishing an already prepared checkpoint preserves the lock acquisition failure
		 * and interrupt flag.
		 */
		@Test
		@DisplayName("should preserve the interrupt when acquiring the bootstrap lock for publication")
		void shouldPreserveInterruptWhenPublishingBootstrap() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(Long.MAX_VALUE),
					deferredCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(ioService.getLastCatalogVersion() < VERSIONS_WRITTEN, "the fixture must owe a checkpoint");

				Thread.currentThread().interrupt();
				try {
					final GenericEvitaInternalError failure = assertThrows(
						GenericEvitaInternalError.class, ioService::checkpoint
					);
					assertInstanceOf(
						InterruptedException.class, failure.getCause(), "the cause must be the lock interruption"
					);
					assertTrue(Thread.currentThread().isInterrupted(), "the interrupt flag must be preserved");
				} finally {
					Thread.interrupted();
				}
				ioService.checkpoint();
				assertEquals(VERSIONS_WRITTEN, ioService.getLastCatalogVersion());
			}
		}

		/**
		 * Storage options that compact on every round and keep the compacted-away file for time travel.
		 *
		 * @param timeTravelSizeLimitBytes the history budget under test
		 * @return the storage options
		 */
		@Nonnull
		private StorageOptions timeTravelStorageOptions(long timeTravelSizeLimitBytes) {
			return eagerCompactionStorageOptions(true, timeTravelSizeLimitBytes);
		}

		/**
		 * Transaction options that defer every checkpoint instead of publishing it with its round.
		 *
		 * `CheckpointCoordinator` initialises its last-completed timestamp at construction and compares it against
		 * this interval, so an interval far longer than the test can possibly take makes `isCheckpointDue()` false for
		 * every round - each one builds its bootstrap record and stashes it rather than publishing it. Publication is
		 * then entirely under the test's control through `checkpoint()`, with no wall clock involved.
		 *
		 * @return the transaction options
		 */
		@Nonnull
		private TransactionOptions deferredCheckpointTransactionOptions() {
			return TransactionOptions.builder()
				.transactionWorkDirectory(getTestDirectory().resolve(TX_DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
				.checkpointIntervalInMillis(60_000L)
				.build();
		}

		/**
		 * Writes {@link #VERSIONS_WRITTEN} warm-up flushes, each leaving the previous catalog data file behind.
		 *
		 * Warm-up rewrites the bootstrap file down to a single record on every flush, so the files left behind by its
		 * compactions are not history at all - no bootstrap record can reach them. Nothing else ever sweeps them
		 * either: the write-ahead log purge that normally would has no log to fire from here.
		 *
		 * @param ioService the service under test
		 */
		private static void writeSeveralWarmUpGenerations(@Nonnull DefaultCatalogPersistenceService ioService) {
			final UUID catalogId = UUIDUtil.randomUUID();
			for (int i = 0; i < VERSIONS_WRITTEN; i++) {
				ioService.getStoragePartPersistenceService(0L)
					.putStoragePart(0L, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
				ioService.storeHeader(
					catalogId,
					CatalogState.WARMING_UP,
					0L,
					1,
					null,
					Collections.emptyList(),
					new WarmUpDataStoreMemoryBuffer(ioService.getStoragePartPersistenceService(0L))
				);
			}
		}

		@Test
		@DisplayName("should give up every generation of history when the budget cannot hold one")
		void shouldGiveUpEveryGenerationWhenBudgetCannotHoldOne() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);

				// precondition - compaction really produced history to reclaim, else the assertions below are vacuous
				final List<File> beforeGuard = listCatalogDataFiles();
				assertTrue(
					beforeGuard.size() > 2,
					"expected several catalog data files to accumulate, got " + beforeGuard.size()
				);
				assertTrue(ioService.computeRetainedHistoryBytes() > 0L);

				ioService.enforceTimeTravelSizeLimit();

				final List<File> afterGuard = listCatalogDataFiles();
				assertEquals(
					1, afterGuard.size(),
					"a zero budget must leave only the active generation, got " + afterGuard.size() + " files"
				);
				// the surviving file must be the newest one - reclaiming from the wrong end would destroy the catalog
				assertEquals(
					beforeGuard.getLast().getName(),
					afterGuard.getFirst().getName()
				);
				assertEquals(0L, ioService.computeRetainedHistoryBytes());
			}
		}

		@Test
		@DisplayName("should reclaim a warm-up catalog's leftovers, which no bootstrap record can reach")
		void shouldReclaimWarmUpLeftovers() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralWarmUpGenerations(ioService);

				final List<File> beforeGuard = listCatalogDataFiles();
				assertTrue(
					beforeGuard.size() > 2,
					"expected several catalog data files to accumulate, got " + beforeGuard.size()
				);

				ioService.enforceTimeTravelSizeLimit();

				final List<File> afterGuard = listCatalogDataFiles();
				assertEquals(
					1, afterGuard.size(),
					"warm-up leftovers must be reclaimable too, got " + afterGuard.size() + " files"
				);
				assertEquals(
					beforeGuard.getLast().getName(),
					afterGuard.getFirst().getName()
				);
			}
		}

		@Test
		@DisplayName("should freeze the whole catalog folder while a directory read hold is open")
		void shouldFreezeTheFolderWhileADirectoryReadHoldIsOpen() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				// warm-up leftovers are the case a version cannot describe: no bootstrap record reaches them, so the
				// sweep is right to take them, and a consumer walking the folder is nonetheless reading them
				writeSeveralWarmUpGenerations(ioService);
				final List<File> beforeHold = listCatalogDataFiles();
				assertTrue(beforeHold.size() > 2);

				final CatalogDirectoryReadHold hold = ioService.acquireDirectoryReadHold();
				ioService.enforceTimeTravelSizeLimit();

				assertEquals(
					beforeHold.stream().map(File::getName).toList(),
					listCatalogDataFiles().stream().map(File::getName).toList(),
					"a directory read hold must freeze the folder, unreachable files included"
				);

				hold.close();
				ioService.enforceTimeTravelSizeLimit();
				assertEquals(
					1, listCatalogDataFiles().size(),
					"releasing the hold must let the deferred sweep through"
				);

				// closing a lease twice must not decrement the counter below zero and leave the folder permanently
				// unheld while a second consumer is still walking it
				hold.close();
				final CatalogDirectoryReadHold secondHold = ioService.acquireDirectoryReadHold();
				writeSeveralWarmUpGenerations(ioService);
				final List<File> beforeSecondSweep = listCatalogDataFiles();
				assertTrue(beforeSecondSweep.size() > 1);
				ioService.enforceTimeTravelSizeLimit();
				assertEquals(
					beforeSecondSweep.stream().map(File::getName).toList(),
					listCatalogDataFiles().stream().map(File::getName).toList(),
					"a double release of an earlier lease must not cancel a hold someone else is relying on"
				);
				secondHold.close();
			}
		}

		@Test
		@DisplayName("should still reclaim warm-up leftovers while an ordinary session holds a version")
		void shouldReclaimWarmUpLeftoversWhileAVersionIsPinned() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralWarmUpGenerations(ioService);
				assertTrue(listCatalogDataFiles().size() > 2);

				// every open session pins the version it reads, so gating the sweep on "is anything pinned" gates it on
				// "is anyone connected". Warm-up is where that bites hardest: it permits a single session at a time and
				// a bulk import holds it for the whole import, which is exactly when these leftovers pile up
				ioService.catalogVersionPinned(0L);
				ioService.enforceTimeTravelSizeLimit();

				assertEquals(
					1, listCatalogDataFiles().size(),
					"a held version must not stop the sweep - it protects data reachable from a record, and these " +
						"leftovers are reachable from none"
				);
			}
		}

		@Test
		@DisplayName("should reclaim unreachable files even when the operator asked for unlimited history")
		void shouldReclaimUnreachableFilesUnderAnUnlimitedBudget() {
			// unlike the sibling tests this one goes through the scheduler rather than calling the guard directly:
			// what is under test is precisely the wiring - an unlimited budget used to leave the guard task unbound,
			// so nothing ever called the method the other tests invoke by hand
			final Scheduler scheduler = Mockito.mock(Scheduler.class);
			final ArgumentCaptor<Runnable> scheduledTask = ArgumentCaptor.forClass(Runnable.class);
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// a negative limit means unlimited history - it switches off the budget, not the reclamation of
					// files no bootstrap record can reach. Those were never history, and an operator asking for
					// unlimited history is precisely the one who would otherwise never get them back.
					timeTravelStorageOptions(-1L),
					eagerCheckpointTransactionOptions(),
					scheduler,
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralWarmUpGenerations(ioService);

				final List<File> beforeGuard = listCatalogDataFiles();
				assertTrue(
					beforeGuard.size() > 2,
					"expected several catalog data files to accumulate, got " + beforeGuard.size()
				);

				// run whatever compaction planned on this thread instead of racing the scheduler
				Mockito.verify(scheduler, Mockito.atLeastOnce())
					.schedule(scheduledTask.capture(), ArgumentMatchers.anyLong(), any(TimeUnit.class));
				scheduledTask.getAllValues().forEach(Runnable::run);

				final List<File> afterGuard = listCatalogDataFiles();
				assertEquals(
					1, afterGuard.size(),
					"an unlimited budget is no reason to keep unreachable files, got " + afterGuard.size() + " files"
				);
				assertEquals(
					beforeGuard.getLast().getName(),
					afterGuard.getFirst().getName()
				);
			}
		}

		@Test
		@DisplayName("should keep exactly as much history as the budget affords")
		void shouldKeepAsMuchHistoryAsTheBudgetAffords() {
			// the sibling tests pin only the extremes - a zero budget and an unlimited one. This is the mode an
			// operator actually runs in, and the only one where the horizon search has to land on a record that is
			// neither the oldest nor the newest.
			//
			// The budget has to be derived from a real catalog's history size, and a service cannot be reopened on a
			// non-empty folder, so the measurement runs against a second catalog written by the identical sequence.
			final String measuredCatalog = TEST_CATALOG + "Measured";
			final long fullHistory;
			try (
				final DefaultCatalogPersistenceService measuringService = new DefaultCatalogPersistenceService(
					measuredCatalog,
					new CatalogFolderId(measuredCatalog),
					timeTravelStorageOptions(Long.MAX_VALUE),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(measuringService);
				assertTrue(listCatalogDataFiles(measuredCatalog).size() > 3);
				fullHistory = measuringService.computeRetainedHistoryBytes();
				assertTrue(fullHistory > 0L);
			}

			// a budget that can hold part of the history but not all of it
			final long budget = fullHistory / 2L;
			assertTrue(budget > 0L, "the catalog must be big enough for half its history to be a real budget");

			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(budget),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				final List<File> beforeGuard = listCatalogDataFiles();
				assertTrue(beforeGuard.size() > 3, "expected several generations, got " + beforeGuard.size());

				ioService.enforceTimeTravelSizeLimit();

				final long retained = ioService.computeRetainedHistoryBytes();
				assertTrue(retained <= budget, "history must fit the budget, was " + retained + " > " + budget);
				// and it must not have thrown the baby out - some history has to survive a budget that affords it
				assertTrue(retained > 0L, "a budget holding several generations must keep some history");

				final List<File> afterGuard = listCatalogDataFiles();
				assertTrue(
					afterGuard.size() > 1 && afterGuard.size() < beforeGuard.size(),
					"expected a horizon strictly between the extremes, kept " + afterGuard.size() +
						" of " + beforeGuard.size() + " files"
				);
				// the newest generation always survives - reclaiming from the wrong end would destroy the catalog
				assertEquals(
					beforeGuard.getLast().getName(),
					afterGuard.getLast().getName()
				);
			}
		}

		@Test
		@DisplayName("should defer giving up history that a pinned catalog version still needs")
		void shouldDeferWhenAPinnedVersionStillNeedsTheHistory() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				final List<File> beforeGuard = listCatalogDataFiles();
				assertTrue(beforeGuard.size() > 2);

				// a point-in-time consumer starts reading the oldest retained version - the budget must yield to it
				ioService.catalogVersionPinned(1L);
				ioService.enforceTimeTravelSizeLimit();

				// the reachable history survives. The file count may still drop by the files no bootstrap record can
				// reach at all - a pin cannot make an unreachable file reachable, and a consumer holding a version
				// reads through the record that serves it, never through the folder. The consumers that *do* read the
				// folder hold it directly instead, which is what keeps this sweep from being gated on pins
				assertTrue(
					listCatalogDataFiles().size() > 1,
					"a zero budget must still not pull reachable data out from under a pinned version"
				);
				assertTrue(
					ioService.computeRetainedHistoryBytes() > 0L,
					"history pinned by a live consumer must not be given up"
				);

				// once the consumer is done the very same budget reclaims everything it deferred
				ioService.catalogVersionReleased(1L);
				ioService.enforceTimeTravelSizeLimit();

				assertEquals(
					1, listCatalogDataFiles().size(),
					"the deferred reclamation must happen once the pin is released"
				);
			}
		}

		@Test
		@DisplayName("should schedule the guard when a deferred checkpoint finally publishes its bootstrap record")
		void shouldScheduleTheGuardWhenADeferredCheckpointPublishes() {
			// the only test in this class that runs with a checkpoint coordinator. Its siblings set the interval to 0,
			// which leaves the coordinator null so retirement and publication happen in the same breath - and that is
			// exactly why scheduling the guard on retirement alone looked sufficient for as long as it did
			final Scheduler scheduler = Mockito.mock(Scheduler.class);
			final ArgumentCaptor<Runnable> scheduledTask = ArgumentCaptor.forClass(Runnable.class);
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					deferredCheckpointTransactionOptions(),
					scheduler,
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);

				// The guard scheduled by `retireDataFile` runs here, before any of those records were published. It can
				// see no history at all: the newest *published* record still pins the retired data file, so the guard
				// counts that file as part of the active data set rather than as a generation it could give up.
				//
				// It has to run through the task rather than by a direct call, because what comes next depends on the
				// task's own bookkeeping: `DelayedAsyncTask` coalesces a `schedule()` into an execution that is already
				// pending, so unless this run actually happens the publication below would find the guard still armed
				// from retirement and schedule nothing - which is indistinguishable from the bug under test.
				//
				// Only the guard's own task may run here. The checkpoint ticker shares this scheduler and calls
				// `checkpointIfOwed()`, which would publish the very record this step must leave unpublished. They are
				// told apart by their delay: the guard is a zero-delay task, the ticker carries the checkpoint interval
				Mockito.verify(scheduler, Mockito.atLeastOnce())
					.schedule(scheduledTask.capture(), ArgumentMatchers.eq(0L), any(TimeUnit.class));
				scheduledTask.getAllValues().forEach(Runnable::run);

				final List<File> beforePublish = listCatalogDataFiles();
				assertEquals(
					0L, ioService.computeRetainedHistoryBytes(),
					"a deferred round has published nothing, so the guard must not see any history yet"
				);
				assertTrue(
					beforePublish.size() > 1,
					"the retired data files must still be on disk, uncounted, got " + beforePublish.size()
				);

				// from here on every scheduling is caused by the publication alone - publishing settles the debt, so
				// the ticker is not re-armed and the guard is the only task left that can reach this scheduler
				Mockito.clearInvocations(scheduler);
				final ArgumentCaptor<Runnable> afterPublish = ArgumentCaptor.forClass(Runnable.class);
				ioService.checkpoint();

				assertTrue(
					ioService.computeRetainedHistoryBytes() > 0L,
					"publishing the deferred record must make the retired generation visible as history"
				);

				// publishing is what turns the retired generation into history, and it is the only moment that can
				// notice - the compaction that retired the file is long past and will not come round again
				Mockito.verify(scheduler, Mockito.atLeastOnce())
					.schedule(afterPublish.capture(), ArgumentMatchers.anyLong(), any(TimeUnit.class));
				afterPublish.getAllValues().forEach(Runnable::run);

				assertTrue(
					listCatalogDataFiles().size() < beforePublish.size(),
					"a zero budget must reclaim the history the publication just revealed"
				);
			}
		}

		/**
		 * Interrupts the deferred checkpoint before it writes its bootstrap record and checks the publication log.
		 */
		@Test
		@DisplayName("reports an interrupted bootstrap publication and lets the same checkpoint be retried")
		void shouldReportInterruptedBootstrapPublication() {
			try (final DefaultCatalogPersistenceService ioService = createPersistenceService(
				TEST_CATALOG, timeTravelStorageOptions(StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES),
				deferredCheckpointTransactionOptions()
			)) {
				writeSeveralGenerations(ioService);
				assertEquals(0L, ioService.computeRetainedHistoryBytes());
				final Logger logger = (Logger) LoggerFactory.getLogger(DefaultCatalogPersistenceService.class);
				final Level originalLevel = logger.getLevel();
				final AtomicBoolean stored = new AtomicBoolean();
				logger.setLevel(Level.DEBUG);
				try (final LogEventHook hook = LogEventHook.attach(
					DefaultCatalogPersistenceService.class, "Catalog `" + TEST_CATALOG + "` stored to ",
					ioService.getCatalogStoragePath().toString(), () -> stored.set(true)
				)) {
					Thread.currentThread().interrupt();
					try {
						final GenericEvitaInternalError failure =
							assertThrows(GenericEvitaInternalError.class, ioService::checkpoint);
						assertInstanceOf(InterruptedException.class, failure.getCause());
						assertTrue(Thread.currentThread().isInterrupted());
					} finally {
						Thread.interrupted();
					}
					assertFalse(stored.get(), "An interrupted checkpoint must not log a successful store!");
					ioService.checkpoint();
					hook.assertActionCompleted("a successful checkpoint logs that the catalog was stored");
					assertTrue(ioService.computeRetainedHistoryBytes() > 0L);
				} finally {
					logger.setLevel(originalLevel);
				}
			}
		}

		/**
		 * Builds the acquisition a backup task is handed: it pins the version on the given service and hands back a
		 * lease that releases on **that** service, which is what production does through
		 * `CatalogConsumerControl#pinCatalogVersion`. These tests hold the service directly rather than a catalog, so
		 * the instance the lease is bound to is simply the one under test.
		 *
		 * @param ioService the persistence service the pin is taken on
		 * @return the acquisition function
		 */
		@Nonnull
		private static LongFunction<CatalogVersionPin> pinOn(@Nonnull DefaultCatalogPersistenceService ioService) {
			return version -> {
				ioService.catalogVersionPinned(version);
				return CatalogVersionPin.pinnedOn(version, ioService::catalogVersionReleased);
			};
		}

		/**
		 * Builds a real export service over a dedicated directory inside this test's storage.
		 *
		 * @return the export service, which the caller closes
		 */
		@Nonnull
		private ExportFileService realExportService() {
			return new ExportFileService(
				FileSystemExportOptions.builder()
					.directory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST).resolve("export"))
					.build(),
				Mockito.mock(Scheduler.class)
			);
		}

		@Test
		@DisplayName("should reconcile nothing when opening a catalog whose log has never been purged")
		void shouldReconcileNothingWhenTheWalWasNeverPurged() {
			final long lastWarmUpVersion;
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// unlimited budget, so nothing but the reconciliation under test could move the horizon
					timeTravelStorageOptions(-1L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(listCatalogDataFiles().size() > 3);
				lastWarmUpVersion = ioService.getLastCatalogVersion();

				// one transaction, so the catalog has a log at all - and the log begins above every generation written
				// above it, which is exactly the shape that tempts a reconciliation into giving that history up
				DefaultCatalogPersistenceServiceTest.this.walService.write(
					lastWarmUpVersion + 1, DATA_MUTATION_EXAMPLE);
				final OffHeapWithFileBackupReference walReference =
					DefaultCatalogPersistenceServiceTest.this.walService.getWalReference();
				ioService.appendWalAndDiscardDeferringSync(
					lastWarmUpVersion + 1,
					new TransactionMutation(
						DefaultCatalogPersistenceServiceTest.this.transactionId,
						lastWarmUpVersion + 1, 1, walReference.getContentLength(), OffsetDateTime.MIN
					),
					walReference
				);
				ioService.syncWal();
			}

			// nothing has ever been deleted from this log - file `0` is still there - so rotation never reported a floor
			// for it and there is nothing to recover. The version its only file begins at is not a floor: it sits above
			// the newest published bootstrap record, and giving it up would take the persistence service that record
			// needs with it, which surfaces far away as `Catalog version N not found ...` out of an observability emit
			final List<File> walFiles = listWalFiles();
			assertEquals(1, walFiles.size());
			assertEquals(0, AbstractMutationLog.getIndexFromWalFileName(walFiles.getFirst().getName()));

			final Scheduler openScheduler = Mockito.mock(Scheduler.class);
			try (
				final DefaultCatalogPersistenceService reopened = new DefaultCatalogPersistenceService(
					Mockito.mock(CatalogContract.class),
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(-1L),
					eagerCheckpointTransactionOptions(),
					openScheduler,
					Mockito.mock(ExportFileService.class)
				)
			) {
				final long horizonOnOpen = reopened.getOldestRetainedCatalogVersion();

				// opening the catalog is what schedules the reconciliation, so the task is taken off the scheduler
				// production hands it to rather than called by name - a reconciliation nothing schedules recovers nothing
				final ArgumentCaptor<Runnable> openTask = ArgumentCaptor.forClass(Runnable.class);
				Mockito.verify(openScheduler).submit(openTask.capture());
				openTask.getValue().run();

				assertEquals(
					horizonOnOpen, reopened.getOldestRetainedCatalogVersion(),
					"a log that has purged nothing implies no floor, so opening must leave the retained history alone"
				);
				assertTrue(
					reopened.getOldestRetainedCatalogVersion() <= lastWarmUpVersion,
					"the generations written before the log existed must still be reachable"
				);
			}
		}

		/**
		 * Lists the write-ahead log files present in the catalog folder.
		 *
		 * @return the log files, oldest index first
		 */
		@Nonnull
		private List<File> listWalFiles() {
			final Path catalogDirectory = getTestDirectory()
				.resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST)
				.resolve(TEST_CATALOG);
			return Arrays.stream(
					Objects.requireNonNull(
						catalogDirectory.toFile().listFiles((dir, name) -> name.endsWith(WAL_FILE_SUFFIX))
					)
				)
				.sorted(Comparator.comparingInt(file -> AbstractMutationLog.getIndexFromWalFileName(file.getName())))
				.toList();
		}

		@Test
		@DisplayName("should retry a write-ahead log horizon that a pin refused, once the pin is gone")
		void shouldRetryAHorizonRequestThatAPinRefused() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// unlimited budget, so nothing but the request under test can move the horizon
					timeTravelStorageOptions(-1L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(listCatalogDataFiles().size() > 3);

				// the horizon is first moved on its own, so that the pin taken below sits *under* it. That is what
				// makes the next request refused outright rather than merely clamped: a clamp landing above the
				// horizon still does useful work, a clamp landing at or below it returns without doing anything
				ioService.advanceHistoryHorizon(4L);
				final List<File> afterFirstAdvance = listCatalogDataFiles();
				assertTrue(
					afterFirstAdvance.size() > 1,
					"the fixture must leave room for a second advance, got " + afterFirstAdvance.size()
				);

				// now a consumer pins a version below the horizon and write-ahead log rotation reports a much newer
				// floor. The log files that floor was derived from are already deleted by the time it is reported and
				// the rotation forgets them, so a request dropped here is never made again by anyone
				ioService.catalogVersionPinned(1L);
				ioService.advanceHistoryHorizon(ioService.getLastCatalogVersion());
				assertEquals(
					afterFirstAdvance.stream().map(File::getName).toList(),
					listCatalogDataFiles().stream().map(File::getName).toList(),
					"the pin must hold the request off entirely"
				);

				// releasing the pin has to make good on the request that was refused, not merely let the next one
				// through - there is no next one
				ioService.catalogVersionReleased(1L);

				assertTrue(
					listCatalogDataFiles().size() < afterFirstAdvance.size(),
					"the horizon the pin refused must be retried once the pin is released"
				);
			}
		}

		@Test
		@DisplayName("should retry the remainder of a horizon a pin only partly allowed")
		void shouldRetryTheRemainderOfAPartiallyClampedHorizonRequest() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// unlimited budget, so nothing but the request under test can move the horizon
					timeTravelStorageOptions(-1L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(listCatalogDataFiles().size() > 3);

				// the horizon itself is the observable here rather than the file count, because a pinned version also
				// holds the unreachable-file sweep off - the trim and the sweep would otherwise be indistinguishable
				ioService.advanceHistoryHorizon(3L);
				final long afterFirstAdvance = ioService.getOldestRetainedCatalogVersion();

				// the pin sits *above* the horizon this time, which is what makes the clamp partial rather than total:
				// the request is lowered to the pin and still does real work, so the "nothing moved" branch that used
				// to be the only place a refusal was recorded is never reached
				ioService.catalogVersionPinned(5L);
				final long requestedHorizon = ioService.getLastCatalogVersion();
				ioService.advanceHistoryHorizon(requestedHorizon);

				final long afterPartialAdvance = ioService.getOldestRetainedCatalogVersion();
				assertTrue(
					afterPartialAdvance > afterFirstAdvance,
					"the clamped request must still advance the horizon as far as the pin allows, got " +
						afterPartialAdvance + " after " + afterFirstAdvance
				);
				assertTrue(
					afterPartialAdvance < requestedHorizon,
					"the pin must still be holding history back, otherwise there is no remainder to retry"
				);

				// the write-ahead log deleted the files behind that request before reporting it and has forgotten them,
				// so the part the pin refused is owed and nobody will ask for it again
				ioService.catalogVersionReleased(5L);

				assertTrue(
					ioService.getOldestRetainedCatalogVersion() > afterPartialAdvance,
					"the part of the request the pin refused must be retried once the pin is released"
				);
			}
		}

		@Test
		@DisplayName("should give the retained window back when the scheduler rejects the full backup")
		void shouldReleaseTheRetainedWindowWhenTheFullBackupIsRejected() {
			try (
				final ExportFileService exportService = realExportService();
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					exportService
				)
			) {
				writeSeveralGenerations(ioService);

				final ServerTask<?, FileForFetch> backupTask = ioService.createFullBackupTask(pinOn(ioService));
				assertTrue(
					ioService.getRetentionFloor() >= 0L,
					"the fixture must actually be holding the retained window, otherwise this asserts nothing"
				);

				// exactly what `Scheduler#addTaskToQueue` does when the queue is full and nothing can be purged to
				// make room: it fails the task *first* so it is reported as failed regardless of the rejecting
				// handler, and only then throws - which leaves `Catalog#submitBackupTask` cancelling a task whose
				// future is already done
				backupTask.fail(new IllegalStateException("Scheduler queue is full and no task could be purged."));
				backupTask.cancel();

				// a task that was constructed and then dropped still holds the pin its constructor took, and a full
				// backup pins the *oldest* retained version - so a tear-down skipped here does not delay one
				// reclamation, it stops every reclamation this catalog would ever do, silently and for good
				assertEquals(
					-1L, ioService.getRetentionFloor(),
					"a backup the scheduler refused to queue must give the retained window back"
				);

				// and the reclamation it was holding off actually runs afterwards
				ioService.enforceTimeTravelSizeLimit();
				assertEquals(
					1, listCatalogDataFiles().size(),
					"the reclamation deferred for the rejected backup must happen once its pin is gone"
				);
			}
		}

		@Test
		@DisplayName("should give the retained window back once the full backup has finished with it")
		void shouldReleaseTheRetainedWindowWhenTheFullBackupCompletes() {
			try (
				final ExportFileService exportService = realExportService();
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					exportService
				)
			) {
				writeSeveralGenerations(ioService);

				final ServerTask<?, FileForFetch> backupTask = ioService.createFullBackupTask(pinOn(ioService));
				assertTrue(
					ioService.getRetentionFloor() >= 0L,
					"the full backup must be holding the retained window while it runs"
				);

				// a freshly built task waits for a precondition until something queues it, and `execute()` silently
				// does nothing until then - the state assertion below is what keeps this test from passing on a
				// backup that never ran
				backupTask.transitionToIssued();
				backupTask.execute();
				assertEquals(
					TaskSimplifiedState.FINISHED, backupTask.getStatus().simplifiedState(),
					"the backup must have actually run, otherwise this asserts nothing about its tear-down"
				);

				// the pin is taken in the constructor and given back only by the task's own tear-down. Since a full
				// backup holds the *oldest* retained version, failing to release it does not merely delay one
				// reclamation - it freezes every reclamation the catalog would ever do, for the rest of its life
				assertEquals(
					-1L, ioService.getRetentionFloor(),
					"a finished full backup must give the retained window back"
				);

				// and the budget it was holding off now actually runs
				ioService.enforceTimeTravelSizeLimit();
				assertEquals(
					1, listCatalogDataFiles().size(),
					"the reclamation deferred for the backup must happen once the backup is done"
				);
			}
		}

		@Test
		@DisplayName("should hold the whole retained window while a full backup is copying it")
		void shouldHoldTheWholeRetainedWindowWhileAFullBackupRuns() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);
				assertTrue(listCatalogDataFiles().size() > 2);

				final AtomicLong pinnedVersion = new AtomicLong(-1L);
				ioService.createFullBackupTask(
					version -> {
						pinnedVersion.set(version);
						return pinOn(ioService).apply(version);
					}
				);

				// a full backup copies every file in the folder, historical ones included, so it has to hold the
				// oldest retained version - not the newest. A pin at the newest version clamps nothing, because the
				// retention floor is a minimum: every candidate horizon at or below it passes through untouched
				assertEquals(
					ioService.getOldestRetainedCatalogVersion(), pinnedVersion.get(),
					"a full backup must pin the oldest retained version, not the version it is nominally taken at"
				);
				assertTrue(
					pinnedVersion.get() < ioService.getLastCatalogVersion(),
					"the fixture must actually have history, otherwise this test cannot tell the two versions apart"
				);

				// with that pin held even a zero budget cannot pull the archive's contents out from under it
				ioService.enforceTimeTravelSizeLimit();
				assertTrue(
					listCatalogDataFiles().size() > 1,
					"history must not be reclaimed while a full backup is copying it"
				);
				assertTrue(
					ioService.computeRetainedHistoryBytes() > 0L,
					"the retained window must survive for the whole lifetime of the full backup"
				);
			}
		}

		/**
		 * Resolves the oldest bootstrap record, lets the size budget reclaim its history, and only then constructs the
		 * backup task for that record, which must notice that the history is gone.
		 */
		@Test
		@DisplayName("should refuse a point-in-time backup whose history was reclaimed before it could pin it")
		void shouldRefuseAPointInTimeBackupOfAlreadyReclaimedHistory() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);

				// the record a point-in-time backup would have resolved just before the budget ran
				final CatalogBootstrap staleRecord = deserializeCatalogBootstrapRecord(
					new StorageSettings(
						timeTravelStorageOptions(0L), eagerCheckpointTransactionOptions()
					).modifyForBootstrapFile(),
					ioService.getCatalogStoragePath().resolve(getCatalogBootstrapFileName(TEST_CATALOG)),
					0
				);

				// the budget gives that history up in the window between resolving the record and pinning it
				ioService.enforceTimeTravelSizeLimit();
				assertTrue(ioService.getOldestRetainedCatalogVersion() > staleRecord.catalogVersion());

				// the task must notice it lost the race rather than copy files that are no longer there
				assertThrows(
					TemporalDataNotAvailableException.class,
					() -> new BackupTask(
						TEST_CATALOG, null, staleRecord.catalogVersion(), false,
						staleRecord, Mockito.mock(ExportFileService.class), ioService,
						pinOn(ioService)
					)
				);

				// and the pin it took while checking must not be left behind, or the catalog keeps its history forever
				assertEquals(
					-1L, ioService.getRetentionFloor(),
					"the pin taken for the rejected backup must be released again"
				);

				// the same goes for the folder hold - and it is the harder half to notice. The record resolved here
				// is the version-0 go-live record, which is exactly the case the task takes a hold for, and a
				// constructor that throws leaves no task behind for `tearDown` to reach. A hold left open that way
				// is not a delayed reclamation but the end of reclamation for this catalog, with no symptom at all
				assertFalse(
					ioService.isCatalogDirectoryHeld(),
					"the folder hold taken for the rejected backup must be given back too"
				);
			}
		}

		@Test
		@DisplayName("should give the version pin back when the backup constructor throws after taking it")
		void shouldUnwindTheVersionPinWhenTheBackupConstructorThrows() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(0L),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				// warm-up, so the task takes the folder hold as well as the pin and both unwinds are exercised
				writeSeveralWarmUpGenerations(ioService);
				final DefaultCatalogPersistenceService failingService = Mockito.spy(ioService);
				// the reachability check reads the bootstrap file under the horizon lock, and it runs *after* the pin
				// has landed. A constructor that throws leaves no object behind: `tearDown` is unreachable and the
				// caller's cancel-on-rejected-submission has nothing to cancel
				Mockito.doThrow(new GenericEvitaInternalError("simulated bootstrap read failure"))
					.when(failingService).getOldestRetainedCatalogVersion();

				assertThrows(
					GenericEvitaInternalError.class,
					() -> failingService.createBackupTask(null, null, false, pinOn(failingService))
				);

				assertEquals(
					-1L, ioService.getRetentionFloor(),
					"a pin the constructor took must not outlive the constructor that threw - it would freeze " +
						"reclamation for this catalog for good"
				);
				assertFalse(
					ioService.isCatalogDirectoryHeld(),
					"and neither must the folder hold it took first"
				);
			}
		}

		@Test
		@DisplayName("should let a backup give its holds back after the catalog has already closed")
		void shouldToleratePinAndHoldReleaseAfterTheServiceClosed() {
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				TEST_CATALOG,
				new CatalogFolderId(TEST_CATALOG),
				timeTravelStorageOptions(0L),
				eagerCheckpointTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			);
			writeSeveralGenerations(ioService);

			// exactly what a full backup holds for the whole of its run
			final CatalogDirectoryReadHold directoryReadHold = ioService.acquireDirectoryReadHold();
			ioService.catalogVersionPinned(1L);
			// leave a request the floor refused outstanding, so the release below has something to drain. Draining it
			// after the close would rewrite the bootstrap file of a service that is already shut
			ioService.advanceHistoryHorizon(ioService.getLastCatalogVersion());

			// catalogs are closed *before* the scheduler cancels the tasks queued against them, so a backup task
			// cancelled during shutdown tears down against a service whose size guard is already closed - and
			// scheduling a closed task throws. That throw escapes a bare cancellation loop and takes the rest of the
			// shutdown with it, which is why tear-down here has to be silent rather than merely harmless
			ioService.close();

			assertDoesNotThrow(
				directoryReadHold::close,
				"a folder hold given back after the catalog closed must not throw out of the backup's tear-down"
			);
			assertDoesNotThrow(
				() -> ioService.catalogVersionReleased(1L),
				"a pin given back after the catalog closed must not throw out of the backup's tear-down"
			);
		}

		@Test
		@DisplayName("should keep every reachable generation when the history already fits the budget")
		void shouldKeepEveryReachableGenerationWhenHistoryFitsTheBudget() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					timeTravelStorageOptions(Long.MAX_VALUE),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);

				assertTrue(listCatalogDataFiles().size() > 2);
				final long historyBefore = ioService.computeRetainedHistoryBytes();
				assertTrue(historyBefore > 0L);

				ioService.enforceTimeTravelSizeLimit();

				// the horizon must not have moved: the reachable history is exactly what it was. The file list may
				// still shrink, because the guard also sweeps files no retained record can reach - those were never
				// history and no budget, however generous, is a reason to keep them.
				final List<File> afterGuard = listCatalogDataFiles();
				assertTrue(afterGuard.size() > 1, "the reachable history must survive a budget that fits it");
				assertEquals(historyBefore, ioService.computeRetainedHistoryBytes());

				// and it is idempotent - a second run has nothing left to reclaim
				ioService.enforceTimeTravelSizeLimit();
				assertEquals(
					afterGuard.stream().map(File::getName).toList(),
					listCatalogDataFiles().stream().map(File::getName).toList()
				);
			}
		}
	}

	@Nested
	@DisplayName("History horizon clamp")
	class HistoryHorizonClampTest {

		@Test
		@DisplayName("should keep serving a pinned version after log rotation reports a newer floor")
		void shouldClampTheHorizonToTheRetentionFloorWithTimeTravelDisabled() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// time travel OFF - the default configuration, and the one where nothing used to clamp the seam
					eagerCompactionStorageOptions(false, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);

				// precondition - the rounds really did register a generation of their own, otherwise there is nothing
				// below the floor for the trim to close and the assertion at the end would hold vacuously
				final long pinnedVersion = 2L;
				final CatalogOffsetIndexStoragePartPersistenceService servingThePin =
					ioService.getStoragePartPersistenceService(pinnedVersion);
				assertNotSame(
					servingThePin, ioService.getStoragePartPersistenceService(ioService.getLastCatalogVersion()),
					"the fixture must register more than one generation, otherwise nothing can be closed under a reader"
				);

				// a live session reads at a version well behind the head. Every session pins the version it reads -
				// that pin is the only thing standing between this reader and the trim below
				ioService.catalogVersionPinned(pinnedVersion);

				// write-ahead log rotation reports a floor far above the pin. Rotation deletes its log files *before*
				// reporting the floor they imply, so this is the only moment the floor can still be honoured
				ioService.advanceHistoryHorizon(ioService.getLastCatalogVersion());

				// the session must still resolve to the generation that serves it. Unclamped, the trim closes every
				// service below the floor and this resolution either fails outright or lands on a different generation
				assertSame(
					servingThePin, ioService.getStoragePartPersistenceService(pinnedVersion),
					"a pinned version must keep the persistence service that serves it"
				);
				// and the service must still be usable - being registered is not the same as being open
				assertNotNull(
					ioService.getStoragePartPersistenceService(pinnedVersion).getCatalogHeader(pinnedVersion),
					"the persistence service serving a pinned version must still be readable"
				);
			}
		}

		@Test
		@DisplayName("should keep the in-memory history of a pinned version when other consumers move past it")
		void shouldClampTheOffsetIndexHistoryPurgeToTheRetentionFloor() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// deliberately NOT compacting: every version then lands in one shared offset index, which is
					// exactly the arrangement a backup of the *current* data reads through
					nonCompactingStorageOptions(),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				writeSeveralGenerations(ioService);

				final long pinnedVersion = 2L;
				final long lastVersion = ioService.getLastCatalogVersion();
				final CatalogOffsetIndexStoragePartPersistenceService sharedService =
					ioService.getStoragePartPersistenceService(pinnedVersion);
				// precondition - one shared service across the versions, otherwise the per-version root history this
				// test is about does not exist and every assertion below holds vacuously
				assertSame(sharedService, ioService.getStoragePartPersistenceService(lastVersion));
				assertEquals(
					pinnedVersion, readCatalogHeaderVersionAt(sharedService, pinnedVersion),
					"the fixture must retain a distinguishable state per version"
				);

				// a consumer that reads through the shared services - a backup of the current data is the one there is
				// today - holds the version it started on
				ioService.catalogVersionPinned(pinnedVersion);

				// every other session moves on and the last of them departs, reporting a floor far above the pin
				ioService.catalogConsumersLeft(lastVersion, lastVersion);
				// the release only records a watermark; the roots are actually dropped by the next promotion, which is
				// the commit that lands while the consumer above is still reading
				writeOneMoreGeneration(ioService, lastVersion + 1L);

				// unclamped, the roots for the pinned version are dropped and the read *silently succeeds* against the
				// oldest root still retained - `Roots.floorIndex` clamps rather than failing, so the consumer gets a
				// different, newer state under the version it asked for
				assertEquals(
					pinnedVersion, readCatalogHeaderVersionAt(sharedService, pinnedVersion),
					"a pinned version must still resolve to its own state, not to a newer one"
				);
			}
		}

		@Test
		@DisplayName("should give up no history at all once the service has been closed")
		void shouldNotAdvanceTheHorizonOnAClosedService() {
			final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
				TEST_CATALOG,
				new CatalogFolderId(TEST_CATALOG),
				eagerCompactionStorageOptions(true, StorageOptions.DEFAULT_TIME_TRAVEL_SIZE_LIMIT_BYTES),
				eagerCheckpointTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			);
			writeSeveralGenerations(ioService);
			final long bootstrapSizeBeforeClose = bootstrapFileSize();
			final int dataFilesBeforeClose = listCatalogDataFiles().size();
			// precondition - there is history to give up, otherwise a no-op is indistinguishable from the fix
			assertTrue(dataFilesBeforeClose > 2, "expected several generations, got " + dataFilesBeforeClose);

			ioService.close();

			// closing the guard task is `cancel(false)`: a run that had already begun keeps going right through the
			// teardown, and this is that run arriving at the point where it decided to advance. Trimming here rewrites
			// the bootstrap file of a catalog that is gone and swaps in a write handle nothing will ever close
			assertDoesNotThrow(() -> ioService.advanceHistoryHorizon(ioService.getLastCatalogVersion()));

			assertEquals(
				bootstrapSizeBeforeClose, bootstrapFileSize(),
				"a closed service must not rewrite its bootstrap file"
			);
			assertEquals(
				dataFilesBeforeClose, listCatalogDataFiles().size(),
				"a closed service must not reclaim data files"
			);
		}

		/**
		 * Writes one further generation on top of whatever the fixture already produced, keeping the catalog identity
		 * it was created with. Promotion is what actually consumes the deferred purge watermark a departure recorded.
		 *
		 * @param ioService      the service under test
		 * @param catalogVersion the catalog version to write
		 */
		private static void writeOneMoreGeneration(
			@Nonnull DefaultCatalogPersistenceService ioService,
			long catalogVersion
		) {
			final CatalogOffsetIndexStoragePartPersistenceService service =
				ioService.getStoragePartPersistenceService(catalogVersion);
			service.putStoragePart(catalogVersion, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
			ioService.storeHeader(
				service.getCatalogHeader(catalogVersion).catalogId(),
				CatalogState.ALIVE,
				catalogVersion,
				1,
				null,
				Collections.emptyList(),
				new WarmUpDataStoreMemoryBuffer(service)
			);
		}

		/**
		 * Storage options that never compact, so every catalog version is served by one shared offset index and its
		 * per-version root history is what a reader resolves through.
		 *
		 * @return the storage options
		 */
		@Nonnull
		private StorageOptions nonCompactingStorageOptions() {
			return StorageOptions.builder()
				.storageDirectory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
				.workDirectory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
				.computeCRC32(true)
				.build();
		}

		/**
		 * Reads the catalog header the given service resolves for the given catalog version and returns the version it
		 * actually belongs to - which is the same one only while that version's roots are still retained.
		 *
		 * @param service        the persistence service to read through
		 * @param catalogVersion the catalog version to resolve
		 * @return the catalog version of the header the read resolved to
		 */
		private static long readCatalogHeaderVersionAt(
			@Nonnull CatalogOffsetIndexStoragePartPersistenceService service,
			long catalogVersion
		) {
			final CatalogHeader<?, ?> header = Objects.requireNonNull(
				service.getStoragePart(catalogVersion, 1L, CatalogHeader.class)
			);
			return header.version();
		}

		/**
		 * Size of the catalog bootstrap file on disk - the thing a trim shortens.
		 *
		 * @return the bootstrap file size in bytes
		 */
		private long bootstrapFileSize() {
			return getTestDirectory()
				.resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST)
				.resolve(TEST_CATALOG)
				.resolve(getCatalogBootstrapFileName(TEST_CATALOG))
				.toFile()
				.length();
		}
	}

	/**
	 * Verifies that the catalog header is resolved for the version it is asked for.
	 *
	 * The persistence service caches the newest header it has written, and a reader that holds an older version - a
	 * backup copying the published state while transactions keep committing - must not be handed that newest header:
	 * it would pair the collection set, WAL pointer and counters of a newer catalog with the data it reads at its own
	 * version. Both versions here are served by one shared catalog data file, which is the arrangement in which the
	 * cached header and the requested version can disagree.
	 */
	@Nested
	@DisplayName("Catalog header resolution by version")
	class CatalogHeaderByVersionTest {

		@Test
		@DisplayName("should return the header of an older version, not the newest one written")
		void shouldReturnTheHeaderOfTheRequestedVersion() {
			try (
				final DefaultCatalogPersistenceService ioService = new DefaultCatalogPersistenceService(
					TEST_CATALOG,
					new CatalogFolderId(TEST_CATALOG),
					// never compacting, so both versions are served by one shared offset index and one cached header
					StorageOptions.builder()
						.storageDirectory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
						.workDirectory(getTestDirectory().resolve(DIR_DEFAULT_CATALOG_PERSISTENCE_SERVICE_TEST))
						.computeCRC32(true)
						.build(),
					eagerCheckpointTransactionOptions(),
					Mockito.mock(Scheduler.class),
					Mockito.mock(ExportFileService.class)
				)
			) {
				final UUID theCatalogId = UUIDUtil.randomUUID();
				// the first round transitions the catalog to ALIVE and lands on version 1 internally
				storeRound(ioService, theCatalogId, 0L, List.of(new EntityCollectionFileHeader(Entities.BRAND, 1, 0)));
				final long olderVersion = 1L;
				final long newerVersion = 2L;
				// the newer version moves the brand collection to another data file and adds a collection
				storeRound(
					ioService, theCatalogId, newerVersion,
					List.of(
						new EntityCollectionFileHeader(Entities.BRAND, 1, 1),
						new EntityCollectionFileHeader(Entities.PRODUCT, 2, 0)
					)
				);
				// precondition - one shared service, otherwise each version has a cached header of its own and the
				// assertions below hold vacuously
				final CatalogOffsetIndexStoragePartPersistenceService sharedService =
					ioService.getStoragePartPersistenceService(olderVersion);
				assertSame(sharedService, ioService.getStoragePartPersistenceService(newerVersion));

				final CatalogHeader<LogFileRecordReference, CollectionFileReference> olderHeader =
					ioService.getCatalogHeader(olderVersion);
				assertEquals(
					olderVersion, olderHeader.version(),
					"the header of the requested version must be returned, not the newest one written"
				);
				assertEquals(
					Map.of(Entities.BRAND, 0),
					fileIndexesOf(olderHeader),
					"the older version must list only its own collections, addressing their files of that version"
				);

				final CatalogHeader<LogFileRecordReference, CollectionFileReference> newerHeader =
					ioService.getCatalogHeader(newerVersion);
				assertEquals(newerVersion, newerHeader.version());
				assertEquals(Map.of(Entities.BRAND, 1, Entities.PRODUCT, 0), fileIndexesOf(newerHeader));
				// and a version past the newest written one is still answered by the newest header
				assertEquals(newerVersion, ioService.getCatalogHeader(newerVersion + 10L).version());
				// asking for the older version must not have displaced the cached newest header
				assertSame(newerHeader, sharedService.getCatalogHeader(newerVersion));
			}
		}

		/**
		 * Stores one round of catalog header with the given collection headers.
		 *
		 * @param ioService      the service under test
		 * @param catalogId      identity of the catalog
		 * @param catalogVersion catalog version of the round
		 * @param entityHeaders  collection headers the round publishes
		 */
		private static void storeRound(
			@Nonnull DefaultCatalogPersistenceService ioService,
			@Nonnull UUID catalogId,
			long catalogVersion,
			@Nonnull List<EntityCollectionFileHeader> entityHeaders
		) {
			final CatalogOffsetIndexStoragePartPersistenceService service =
				ioService.getStoragePartPersistenceService(catalogVersion);
			service.putStoragePart(catalogVersion, new CatalogSchemaStoragePart(CATALOG_SCHEMA));
			ioService.storeHeader(
				catalogId,
				CatalogState.ALIVE,
				catalogVersion,
				entityHeaders.size(),
				null,
				entityHeaders,
				new WarmUpDataStoreMemoryBuffer(service)
			);
		}

		/**
		 * Projects the collections a catalog header lists to the data file index each of them addresses.
		 *
		 * @param catalogHeader the header to project
		 * @return entity type to data file index
		 */
		@Nonnull
		private static Map<String, Integer> fileIndexesOf(
			@Nonnull CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader
		) {
			final Map<String, Integer> result = CollectionUtils.createHashMap(
				catalogHeader.collectionFileIndex().size()
			);
			for (final CollectionFileReference reference : catalogHeader.getEntityTypeFileIndexes()) {
				result.put(reference.entityType(), reference.fileIndex());
			}
			return result;
		}
	}

	/**
	 * Verifies that duplicating a catalog holds its folder for the whole of the copy.
	 *
	 * The listing and the copy are two separate moments: `duplicateCatalog` walks the folder and builds the list of
	 * files synchronously, while the copy itself runs whenever somebody executes the future it returns. A duplication
	 * reads the folder the same way a full backup does - by listing it, not by following a bootstrap record - so no
	 * version can express what it needs, and only the folder hold can keep every listed file alive until the copy
	 * reaches it.
	 */
	@Nested
	@DisplayName("Catalog duplication under a directory read hold")
	class CatalogDuplicationTest {

		/**
		 * Name of the catalog the source is duplicated into.
		 */
		private static final String DUPLICATE_CATALOG = "duplicatedCatalog";

		@Test
		@DisplayName("should hold the folder from the listing until the copy has run")
		void shouldHoldTheFolderWhileTheDuplicationIsPending() {
			try (final DefaultCatalogPersistenceService ioService = duplicableService()) {
				writeSeveralGenerations(ioService);

				final ProgressingFuture<Void> duplication = ioService.duplicateCatalog(
					DUPLICATE_CATALOG, new CatalogFolderId(DUPLICATE_CATALOG), getStorageOptions()
				);

				// deliberately not executed - this is the window the files have to survive, and it is unbounded:
				// the future is queued behind whatever else the engine is doing
				assertTrue(
					ioService.isCatalogDirectoryHeld(),
					"the folder must stay held between the listing that decided what to copy and the copy itself"
				);
				assertFalse(duplication.isDone());
			}
		}

		@Test
		@DisplayName("should give the folder back once the copy is finished")
		void shouldGiveTheFolderBackWhenTheDuplicationRuns() {
			try (final DefaultCatalogPersistenceService ioService = duplicableService()) {
				writeSeveralGenerations(ioService);
				final ProgressingFuture<Void> duplication = ioService.duplicateCatalog(
					DUPLICATE_CATALOG, new CatalogFolderId(DUPLICATE_CATALOG), getStorageOptions()
				);

				// run on the calling thread, so the copy is over by the time the assertions below are reached
				duplication.execute(Runnable::run);
				duplication.join();

				assertFalse(
					ioService.isCatalogDirectoryHeld(),
					"a hold that outlives the copy it protected is the end of reclamation for this catalog"
				);
				assertFalse(
					listCatalogDataFiles(DUPLICATE_CATALOG).isEmpty(),
					"the duplicate must have received the data files the listing found"
				);
			}
		}

		@Test
		@DisplayName("should give the folder back when the copy is never run at all")
		void shouldGiveTheFolderBackWhenTheDuplicationIsCancelled() {
			try (final DefaultCatalogPersistenceService ioService = duplicableService()) {
				writeSeveralGenerations(ioService);
				final ProgressingFuture<Void> duplication = ioService.duplicateCatalog(
					DUPLICATE_CATALOG, new CatalogFolderId(DUPLICATE_CATALOG), getStorageOptions()
				);

				// the copy body never runs, so its own release never happens - the future's completion is the only
				// thing left to give the folder back, and nothing else would ever notice it had not been
				duplication.cancel(true);

				assertFalse(
					ioService.isCatalogDirectoryHeld(),
					"a duplication that was cancelled before it started must still give the folder back"
				);
			}
		}

		/**
		 * Builds a persistence service over the test storage folder, ready to be duplicated from.
		 *
		 * @return the service under test, which the caller is responsible for closing
		 */
		@Nonnull
		private DefaultCatalogPersistenceService duplicableService() {
			return new DefaultCatalogPersistenceService(
				TEST_CATALOG,
				new CatalogFolderId(TEST_CATALOG),
				getStorageOptions(),
				getTransactionOptions(),
				Mockito.mock(Scheduler.class),
				Mockito.mock(ExportFileService.class)
			);
		}

	}

	/**
	 * Retrieves the last catalog bootstrap for a given catalog. If the last bootstrap record was not fully written,
	 * the previous one is returned instead. The correctness is verified by fixed length of the bootstrap record and
	 * CRC32C checksum of the record.
	 *
	 * @param catalogName     The name of the catalog.
	 * @param storageSettings The storage options for reading the bootstrap file.
	 * @return The last catalog bootstrap.
	 * @throws UnexpectedIOException If there is an error opening the catalog bootstrap file.
	 * @throws BootstrapFileNotFound If the catalog bootstrap file is not found.
	 */
	@Nonnull
	static CatalogBootstrap getLastCatalogBootstrap(
		@Nonnull String catalogName,
		@Nonnull StorageSettings storageSettings
	) {
		final String bootstrapFileName = getCatalogBootstrapFileName(catalogName);
		final Path catalogStoragePath = storageSettings.storageDirectory().resolve(catalogName);
		final Path bootstrapFilePath = catalogStoragePath.resolve(bootstrapFileName);
		final File bootstrapFile = bootstrapFilePath.toFile();
		if (bootstrapFile.exists()) {
			final long length = bootstrapFile.length();
			final long lastMeaningfulPosition = CatalogBootstrap.getLastMeaningfulPosition(length);
			return deserializeCatalogBootstrapRecord(storageSettings, bootstrapFilePath, lastMeaningfulPosition);
		} else {
			throw new BootstrapFileNotFound(catalogStoragePath, bootstrapFile);
		}
	}

}
