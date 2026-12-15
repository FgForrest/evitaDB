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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.UnusableCatalog;
import io.evitadb.core.exception.CatalogCorruptedException;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.ObsoleteStorageProtocolException;
import io.evitadb.exception.StoredVersionNotSupportedException;
import io.evitadb.export.file.ExportFileService;
import io.evitadb.index.CatalogIndexKey;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.persistence.PersistenceService;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.CatalogIndexStoragePart;
import io.evitadb.spi.store.engine.CatalogFolderOperations;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.store.catalog.OfflineCatalogImages.StoredFile;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.kryo.VersionedKryo;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import io.evitadb.store.model.header.PersistentStorageHeader;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.model.OffsetIndexRecordTypeRegistry;
import io.evitadb.store.offsetIndex.model.RecordKey;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ExceptionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.SortedMap;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static io.evitadb.exception.ObsoleteStorageProtocolException.CATALOG_REBUILD_ADVICE;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getCatalogDataStoreFileName;
import static io.evitadb.store.catalog.OfflineCatalogImages.appendBootstrapRecord;
import static io.evitadb.store.catalog.OfflineCatalogImages.catalogFolder;
import static io.evitadb.store.catalog.OfflineCatalogImages.filesHeldOpenIn;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.stamp;
import static io.evitadb.store.catalog.OfflineCatalogImages.storedFiles;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static io.evitadb.test.TestTags.SERIALIZATION;
import static io.evitadb.test.TestTags.STORAGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Verifies refusal of unsupported storage protocols, catalog headers and index records. The engine writes
 * each catalog before the test publishes a header or index record with the protocol or UID under test.
 * Protocol refusal preserves the published bytes and releases the resources opened to inspect them.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Refusal of a storage protocol no migration starts from")
@Tag(STORAGE)
@Tag(SERIALIZATION)
class StorageProtocolRefusalTest implements EvitaTestSupport {
	/**
	 * The catalog of every image.
	 */
	private static final String CATALOG = "refusedCatalog";
	/**
	 * The only entity type of the image - it references nothing.
	 */
	private static final String ENTITY_BRAND = "brand";
	/**
	 * The protocol of the last release, 2026.2.
	 */
	private static final int RELEASED_PROTOCOL = 6;
	/**
	 * A protocol this version of evitaDB does not know.
	 */
	private static final int UNKNOWN_PROTOCOL = PersistenceService.STORAGE_PROTOCOL_VERSION + 1;
	/**
	 * How long a refusal may take - an open of a catalog of two entities is far quicker; a dispatch that loops never
	 * ends.
	 */
	private static final Duration PROMPTLY = Duration.ofSeconds(30);
	/**
	 * The diagnosis the refusal of an unknown protocol gives.
	 */
	private static final String UNKNOWN_DIAGNOSIS = "neither reads nor upgrades";
	/**
	 * Recovery advice for catalog data written by an unsupported release.
	 */
	private static final String REBUILD_ADVICE = "Rebuild it from source data with evitaDB 2026.1 or newer";
	/**
	 * A catalog header UID no release has written, standing in for the header format of a newer release.
	 */
	private static final long NEWER_HEADER_UID = 0x7E57_C0DE_0000_0001L;
	/**
	 * What the engine logs when a catalog is refused because of its storage protocol or data format.
	 */
	private static final String UNAVAILABLE_LOG =
		"Catalog " + CATALOG + " could not be loaded by this version and remains unavailable.";
	/**
	 * What the engine logs when a catalog fails to load for any reason it does not classify.
	 */
	private static final String CORRUPTED_LOG = "Catalog " + CATALOG + " is corrupted!";

	/**
	 * The directories the test allocated, removed after it.
	 */
	private final List<TestPaths> allocatedPaths = new ArrayList<>(1);

	@AfterEach
	void tearDown() {
		this.allocatedPaths.forEach(this::cleanupTestPaths);
	}

	/**
	 * A header of a protocol newer than the current one is not below the current protocol, so the verification would
	 * not loop over it; it is refused as unknown right away, under a bootstrap record of any protocol.
	 */
	@Test
	@DisplayName("a header of a protocol newer than the current one is refused as unknown, promptly")
	void shouldRefuseHeaderOfUnknownProtocolPromptly() {
		final EvitaConfiguration configuration = writeImage("record6headerUnknown");
		stamp(configuration, CATALOG, UNKNOWN_PROTOCOL, RELEASED_PROTOCOL);
		final SortedMap<String, StoredFile> before = storedFiles(catalogFolder(configuration, CATALOG));

		final ObsoleteStorageProtocolException refusal = assertRefused(configuration);

		assertTrue(
			refusal.getPrivateMessage().contains("storage protocol " + UNKNOWN_PROTOCOL),
			refusal.getPrivateMessage()
		);
		assertEquals(before, storedFiles(catalogFolder(configuration, CATALOG)), "every byte must be kept");
	}

	/** Refuses old catalog header protocols even if the bootstrap carries a supported protocol. */
	@ParameterizedTest(name = "protocol {0}")
	@ValueSource(ints = {1, 2, 3})
	@DisplayName("obsolete protocols are refused without changing any byte")
	void shouldRefuseObsoleteProtocolsWithoutWriting(int protocol) {
		final EvitaConfiguration configuration = writeImage("obsolete" + protocol);
		stamp(configuration, CATALOG, protocol, RELEASED_PROTOCOL);
		final Path folder = catalogFolder(configuration, CATALOG);
		final SortedMap<String, StoredFile> before = storedFiles(folder);

		final ObsoleteStorageProtocolException refusal = assertRefused(configuration, REBUILD_ADVICE);

		assertTrue(refusal.getPrivateMessage().contains("storage protocol " + protocol), refusal.getPrivateMessage());
		assertTrue(
			refusal.getPrivateMessage().contains("written by evitaDB 2025.7.0 or older"), refusal.getPrivateMessage()
		);
		assertTrue(refusal.getPublicMessage().contains("storage protocol " + protocol), refusal.getPublicMessage());
		assertTrue(refusal.getPublicMessage().contains(REBUILD_ADVICE), refusal.getPublicMessage());
		assertEquals(before, storedFiles(folder), "every byte must be kept");
	}

	/** Refuses the two unsupported development formats before any write or publication. */
	@ParameterizedTest(name = "protocol {0}")
	@ValueSource(ints = {7, 8})
	@DisplayName("development protocols are refused without changing any byte")
	void shouldRefuseDevelopmentProtocolsWithoutWriting(int protocol) {
		final EvitaConfiguration configuration = writeImage("development" + protocol);
		stamp(configuration, CATALOG, protocol, protocol);
		final SortedMap<String, StoredFile> before = storedFiles(catalogFolder(configuration, CATALOG));
		final ObsoleteStorageProtocolException refusal = assertRefused(configuration, "development build of 2026.3");
		assertTrue(refusal.getPrivateMessage().contains("recreate"), refusal.getPrivateMessage());
		assertEquals(before, storedFiles(catalogFolder(configuration, CATALOG)), "every byte must be kept");
	}

	/**
	 * The old header UID is refused before the protocol can be read, without changing any byte or leaving anything
	 * open, and the engine logs the catalog as unavailable rather than corrupted.
	 */
	@Test
	@DisplayName("a catalog with an unsupported header UID is unavailable after engine startup")
	void shouldRefuseUnsupportedCatalogHeaderUid() {
		final EvitaConfiguration configuration = writeImage("unsupportedHeaderUid");
		writeUnsupportedUid(
			configuration, CatalogHeader.class, -5987715153038480011L,
			storage -> storage.getCatalogHeader(storage.getOffsetIndex().getVersion())
		);
		final Path folder = catalogFolder(configuration, CATALOG);
		final SortedMap<String, StoredFile> before = storedFiles(folder);

		assertRefused(configuration, "uses an unsupported header format");
		final LoggedFailure reopen = reopenUnavailableLogged(configuration);

		final ObsoleteStorageProtocolException refusal = assertInstanceOf(
			ObsoleteStorageProtocolException.class,
			ExceptionUtils.unwrapCompletionWrappers(reopen.failure())
		);
		assertInstanceOf(StoredVersionNotSupportedException.class, refusal.getCause());
		assertTrue(refusal.getPrivateMessage().contains("written by evitaDB 2026.1 or newer"));
		assertTrue(refusal.getPublicMessage().contains(REBUILD_ADVICE));
		assertTrue(reopen.messages().contains(UNAVAILABLE_LOG), reopen.messages().toString());
		assertFalse(reopen.messages().contains(CORRUPTED_LOG), reopen.messages().toString());
		assertEquals(before, storedFiles(folder), "every byte must be kept");
	}

	/**
	 * A bootstrap record of a protocol newer than the current one names a catalog written by a newer release, so its
	 * unreadable header is refused as the work of a newer version and the operator is not told to rebuild it.
	 */
	@Test
	@DisplayName("an unreadable header published under a newer protocol is refused as written by a newer version")
	void shouldRefuseUnreadableHeaderOfNewerReleaseAsNewerVersion() {
		final EvitaConfiguration configuration = writeImage("newerHeaderUid");
		writeUnsupportedUid(
			configuration, CatalogHeader.class, NEWER_HEADER_UID,
			storage -> storage.getCatalogHeader(storage.getOffsetIndex().getVersion()),
			UNKNOWN_PROTOCOL
		);

		final ObsoleteStorageProtocolException refusal = assertInstanceOf(
			ObsoleteStorageProtocolException.class,
			ExceptionUtils.unwrapCompletionWrappers(reopenUnavailable(configuration))
		);

		assertInstanceOf(StoredVersionNotSupportedException.class, refusal.getCause());
		assertTrue(
			refusal.getPrivateMessage().contains("written by a newer version of evitaDB"), refusal.getPrivateMessage()
		);
		assertFalse(refusal.getPrivateMessage().contains(CATALOG_REBUILD_ADVICE), refusal.getPrivateMessage());
		assertTrue(
			refusal.getPublicMessage().contains("written by a newer version of evitaDB"), refusal.getPublicMessage()
		);
	}

	/** The catalog index is read during startup and its unsupported UID is classified in the load log. */
	@Test
	@DisplayName("a catalog with an unsupported index UID is logged as unavailable due to its stored format")
	void shouldLogUnsupportedIndexUidAsUnavailable() {
		final EvitaConfiguration configuration = writeImage("unsupportedIndexUid");
		writeUnsupportedUid(
			configuration, CatalogIndexStoragePart.class, -1216381352203651969L,
			storage -> new CatalogIndexStoragePart(1, new CatalogIndexKey(Scope.LIVE), Set.of())
		);

		final LoggedFailure reopen = reopenUnavailableLogged(configuration);

		assertTrue(ExceptionUtils.causeChainContains(reopen.failure(), StoredVersionNotSupportedException.class));
		assertTrue(
			reopen.messages().stream().anyMatch(message -> message.startsWith(
				"Catalog " + CATALOG + " holds data written by a release this version no longer reads"
			)),
			reopen.messages().toString()
		);
		assertFalse(reopen.messages().contains(CORRUPTED_LOG), reopen.messages().toString());
	}

	/** The engine reports a collection fragment without a record count as an unsupported storage layout. */
	@Test
	@DisplayName("a collection offset index without a record count is logged as an unsupported storage layout")
	void shouldLogObsoleteCollectionOffsetIndexAsUnavailable() {
		final EvitaConfiguration configuration = writeImage("obsoleteCollectionOffsetIndex");
		publishObsoleteCollectionOffsetIndex(configuration);

		final LoggedFailure reopen = reopenUnavailableLogged(configuration);

		final ObsoleteStorageProtocolException refusal =
			ExceptionUtils.findInCauseChain(reopen.failure(), ObsoleteStorageProtocolException.class);
		assertNotNull(refusal, () -> reopen.failure().toString());
		assertTrue(refusal.getPrivateMessage().contains(CATALOG_REBUILD_ADVICE), refusal.getPrivateMessage());
		assertTrue(reopen.messages().contains(UNAVAILABLE_LOG), reopen.messages().toString());
		assertFalse(reopen.messages().contains(CORRUPTED_LOG), reopen.messages().toString());
	}

	/**
	 * Publishes the collection's existing index entries in a root fragment without a record count.
	 *
	 * @param configuration the configuration of the stopped engine
	 */
	private static void publishObsoleteCollectionOffsetIndex(@Nonnull EvitaConfiguration configuration) {
		final int catalogFileIndex = lastBootstrap(configuration, CATALOG).catalogFileIndex();
		withOfflineCatalog(configuration, CATALOG, service -> {
			final long catalogVersion = service.getLastCatalogVersion();
			final CatalogOffsetIndexStoragePartPersistenceService catalogParts =
				service.getStoragePartPersistenceService(catalogVersion);
			final CatalogHeader<LogFileRecordReference, CollectionFileReference> header =
				catalogParts.getCatalogHeader(catalogVersion);
			final CollectionFileReference reference = header.getEntityTypeFileIndexIfExists(ENTITY_BRAND).orElseThrow();
			final DefaultEntityCollectionPersistenceService collection =
				service.getOrCreateEntityCollectionPersistenceService(
					catalogVersion, ENTITY_BRAND, reference.entityTypePrimaryKey()
				);
			final EntityCollectionFileHeader collectionHeader = collection.getEntityCollectionHeader();
			final Collection<Entry<RecordKey, FileLocation>> entries =
				collection.getStoragePartPersistenceService().getOffsetIndex().getEntries(catalogVersion);
			final FileLocation fragment = appendObsoleteFragment(
				reference.toFilePath(service.getCatalogStoragePath()), configuration.storage().outputBufferSize(),
				catalogVersion, entries, service.createChecksum()
			);
			catalogParts.putStoragePart(catalogVersion, new EntityCollectionFileHeader(
				ENTITY_BRAND, reference.entityTypePrimaryKey(), reference.fileIndex(),
				collectionHeader.recordCount(), collectionHeader.lastPrimaryKey(),
				collectionHeader.lastEntityIndexPrimaryKey(),
				collectionHeader.lastInternalPriceId(), collectionHeader.activeRecordShare(),
				new PersistentStorageHeader(
					collectionHeader.version(), fragment, collectionHeader.compressedKeys(),
					collectionHeader.peakCompressedKeyId()
				),
				collectionHeader.globalEntityIndexPrimaryKey(), collectionHeader.usedEntityIndexPrimaryKeys(),
				collectionHeader.lastModifiedMillis()
			));
			final Map<String, CollectionFileReference> collectionFileIndex =
				new HashMap<>(header.collectionFileIndex());
			collectionFileIndex.put(ENTITY_BRAND, new CollectionFileReference(
				ENTITY_BRAND, reference.entityTypePrimaryKey(), reference.fileIndex(), fragment
			));
			catalogParts.writeCatalogHeader(
				header.storageProtocolVersion(), catalogVersion, service.getCatalogStoragePath(),
				header.walFileReference(), collectionFileIndex, header.catalogId(), header.catalogName(),
				header.catalogState(), header.lastEntityCollectionPrimaryKey()
			);
			return service.recordBootstrap(catalogVersion, catalogFileIndex, null);
		});
	}

	/**
	 * Appends an uncompressed root fragment whose entries immediately follow the previous fragment pointer.
	 *
	 * @param file the collection file to append to
	 * @param bufferSize the storage record buffer size
	 * @param catalogVersion the generation of the fragment
	 * @param entries the collection's offset-index entries
	 * @param checksum the checksum configured for the catalog
	 * @return the file location of the appended fragment
	 */
	@Nonnull
	private static FileLocation appendObsoleteFragment(
		@Nonnull Path file,
		int bufferSize,
		long catalogVersion,
		@Nonnull Collection<Entry<RecordKey, FileLocation>> entries,
		@Nonnull Checksum checksum
	) {
		try {
			final long fileSize = Files.size(file);
			try (final ObservableOutput<OutputStream> output = new ObservableOutput<>(
				Files.newOutputStream(file, StandardOpenOption.APPEND), bufferSize, fileSize, checksum, null
			)) {
				return new StorageRecord<>(output, catalogVersion, true, stream -> {
					stream.writeLong(-1L);
					stream.writeInt(0);
					for (final Entry<RecordKey, FileLocation> entry : entries) {
						stream.writeLong(entry.getKey().primaryKey());
						stream.writeByte(entry.getKey().recordType());
						stream.writeLong(entry.getValue().startingPosition());
						stream.writeInt(entry.getValue().recordLength());
					}
					return null;
				}).fileLocation();
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Waits for the catalog load to fail, then verifies that the engine is active and sessions are refused. */
	@Nonnull
	private static CompletionException reopenUnavailable(@Nonnull EvitaConfiguration configuration) {
		try (Evita evita = new Evita(configuration)) {
			final CompletionException failure = assertThrows(
				CompletionException.class, evita::waitUntilFullyInitialized
			);
			assertTrue(evita.isActive());
			assertEquals(CatalogState.CORRUPTED, evita.getCatalogState(CATALOG).orElseThrow());
			assertThrows(CatalogCorruptedException.class, () -> evita.createReadOnlySession(CATALOG));
			return failure;
		}
	}

	/**
	 * Reopens the catalog as {@link #reopenUnavailable(EvitaConfiguration)} does and captures what the engine logged
	 * meanwhile, so that a test can tell how the engine classified the failed load.
	 *
	 * @param configuration the configuration of the engine
	 * @return the load failure and the formatted messages of the engine logger
	 */
	@Nonnull
	private static LoggedFailure reopenUnavailableLogged(@Nonnull EvitaConfiguration configuration) {
		final Logger logger = (Logger) LoggerFactory.getLogger(Evita.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			final CompletionException failure = reopenUnavailable(configuration);
			return new LoggedFailure(
				failure, appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList()
			);
		} finally {
			logger.detachAppender(appender);
			appender.stop();
		}
	}

	/**
	 * Publishes a record whose Kryo version envelope carries a UID which the reader must refuse, under a bootstrap
	 * record of the storage protocol the catalog was written with.
	 *
	 * @param configuration the configuration of the stopped engine
	 * @param partType the type of the published record
	 * @param uid the UID the version envelope carries
	 * @param part creates the published record
	 */
	private static void writeUnsupportedUid(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull Class<? extends StoragePart> partType,
		long uid,
		@Nonnull Function<CatalogOffsetIndexStoragePartPersistenceService, StoragePart> part
	) {
		writeUnsupportedUid(
			configuration, partType, uid, part, lastBootstrap(configuration, CATALOG).storageProtocolVersion()
		);
	}

	/**
	 * Publishes a record whose Kryo version envelope carries a UID which the reader must refuse, under a bootstrap
	 * record of the given storage protocol.
	 *
	 * @param configuration the configuration of the stopped engine
	 * @param partType the type of the published record
	 * @param uid the UID the version envelope carries
	 * @param part creates the published record
	 * @param bootstrapProtocol the storage protocol of the bootstrap record that publishes the record
	 */
	private static void writeUnsupportedUid(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull Class<? extends StoragePart> partType,
		long uid,
		@Nonnull Function<CatalogOffsetIndexStoragePartPersistenceService, StoragePart> part,
		int bootstrapProtocol
	) {
		final CatalogBootstrap previous = lastBootstrap(configuration, CATALOG);
		final Path file = catalogFolder(configuration, CATALOG)
			.resolve(getCatalogDataStoreFileName(CATALOG, previous.catalogFileIndex()));
		final StorageSettings settings = new StorageSettings(configuration.storage(), configuration.transaction());
		final Scheduler scheduler = new Scheduler(new ScheduledThreadPoolExecutor(1));
		final FileLocation location;
		try (
			CatalogOffHeapMemoryManager offHeap = new CatalogOffHeapMemoryManager(
				CATALOG, settings.transactionMemoryBufferLimitSizeBytes(), settings.transactionMemoryRegionCount(),
				settings
			);
			ObservableOutputKeeper outputKeeper = new ObservableOutputKeeper(
				CATALOG, settings.lockTimeoutSeconds(), settings.waitOnCloseSeconds(), scheduler
			);
			CatalogOffsetIndexStoragePartPersistenceService storage =
				CatalogOffsetIndexStoragePartPersistenceService.create(
					CATALOG, file, settings, previous, new OffsetIndexRecordTypeRegistry(), offHeap, outputKeeper,
					inputs -> {
						final VersionedKryo kryo =
								DefaultCatalogPersistenceService.VERSIONED_KRYO_FACTORY.apply(inputs);
						kryo.getRegistration(partType).setSerializer(new Serializer<StoragePart>() {
							@Override
							public void write(Kryo writer, Output output, StoragePart value) {
								// Version routing rejects the record before reading a payload.
								output.writeLong(uid);
							}

							@Override
							public StoragePart read(Kryo reader, Input input, Class<? extends StoragePart> type) {
								throw new UnsupportedOperationException("The fixture serializer only writes.");
							}
						});
						return kryo;
					},
					null, null, null
				)
		) {
			storage.putStoragePart(previous.catalogVersion(), part.apply(storage));
			location = storage.flush(previous.catalogVersion()).fileLocation();
		} finally {
			scheduler.shutdownNow();
		}
		appendBootstrapRecord(
			configuration, CATALOG,
			new CatalogBootstrap(
				bootstrapProtocol, previous.catalogVersion(), previous.catalogFileIndex(),
				OffsetDateTime.now(), location
			)
		);
	}

	/**
	 * Opens the catalog with the engine stopped, through the persistence service the engine loads it with, and asserts
	 * that the open is refused promptly as an unknown protocol and leaves nothing behind: no task scheduled on the
	 * scheduler it was given and - where the platform lists the open file descriptors of the process - no file of the
	 * catalog folder held open. The bytes of the folder are compared by the caller.
	 *
	 * @param configuration the configuration of the engine
	 * @return the refusal
	 */
	@Nonnull
	private static ObsoleteStorageProtocolException assertRefused(@Nonnull EvitaConfiguration configuration) {
		return assertRefused(configuration, UNKNOWN_DIAGNOSIS);
	}

	/**
	 * Asserts a prompt refusal with the expected diagnosis and no leaked tasks or open catalog files.
	 *
	 * @param configuration the engine configuration
	 * @param diagnosis the diagnosis the refusal must give
	 * @return the refusal
	 */
	@Nonnull
	private static ObsoleteStorageProtocolException assertRefused(
		@Nonnull EvitaConfiguration configuration, @Nonnull String diagnosis
	) {
		final Path folder = catalogFolder(configuration, CATALOG);
		final CatalogFolderId folderId = new CatalogFolderId(folder.getFileName().toString());
		final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1);
		final Scheduler scheduler = new Scheduler(executor);
		try (ExportFileService exportService = new ExportFileService(configuration.export(), scheduler)) {
			// taken after the export service scheduled its own purge, so everything that differs is the open's doing
			final Set<String> heldBefore = filesHeldOpenIn(folder);
			// the scheduler counts what it was asked to schedule; the executor's own task count is approximate - it
			// counts a worker thread that has not started yet as a running task, and drops it once the thread runs
			final long tasksBefore = scheduler.getSubmittedTaskCount();
			final ObsoleteStorageProtocolException refusal = assertTimeoutPreemptively(
				PROMPTLY,
				() -> assertThrows(
					ObsoleteStorageProtocolException.class,
					() -> {
						try (
							DefaultCatalogPersistenceService service = new DefaultCatalogPersistenceService(
								new UnusableCatalog(
									CATALOG, CatalogState.ALIVE, folderId, configuration.storage().storageDirectory(),
									CatalogFolderOperations.unsupported("The test only opens the catalog."),
									(name, folderToken, root) -> new IllegalStateException("The test never queries it.")
								),
								CATALOG, folderId, configuration.storage(), configuration.transaction(), scheduler,
								exportService
							)
						) {
							fail("The catalog must be refused, but it was opened: " + service.getLastCatalogVersion());
						}
					}
				),
				"the open of the catalog must end - a verification that reads one header again and again never does"
			);
			assertTrue(refusal.getPrivateMessage().contains(diagnosis), refusal.getPrivateMessage());
			assertEquals(
				tasksBefore, scheduler.getSubmittedTaskCount(), "the refused open must leave no task scheduled"
			);
			final Set<String> heldAfter = filesHeldOpenIn(folder);
			if (heldBefore != null && heldAfter != null) {
				heldAfter.removeAll(heldBefore);
				assertTrue(
					heldAfter.isEmpty(), "the refused open must leave no file of the catalog open: " + heldAfter
				);
			}
			return refusal;
		} finally {
			scheduler.shutdownNow();
			try {
				assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS), "the offline scheduler did not stop");
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * Writes the image the case stamps: a live catalog of two brands, written by the engine, which is closed again.
	 *
	 * @param label names the directories of the image
	 * @return the configuration of an engine over the image
	 */
	@Nonnull
	private EvitaConfiguration writeImage(@Nonnull String label) {
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(allocatePaths(label)).build();
		try (Evita evita = new Evita(configuration)) {
			evita.defineCatalog(CATALOG);
			evita.updateCatalog(
				CATALOG,
				session -> {
					session.defineEntitySchema(ENTITY_BRAND);
					session.upsertEntity(session.createNewEntity(ENTITY_BRAND, 1));
					session.upsertEntity(session.createNewEntity(ENTITY_BRAND, 2));
				}
			);
			evita.updateCatalog(CATALOG, EvitaSessionContract::goLiveAndClose);
		}
		return configuration;
	}

	/**
	 * Allocates fresh test paths, removed after the test.
	 *
	 * @param label names the directories
	 * @return the paths
	 */
	@Nonnull
	private TestPaths allocatePaths(@Nonnull String label) {
		final TestPaths paths = createTestPaths("StorageProtocolRefusal_" + label);
		this.allocatedPaths.add(paths);
		return paths;
	}

	/**
	 * The failure of a catalog load and what the engine logged while the load ran.
	 *
	 * @param failure the load failure
	 * @param messages the formatted messages of the engine logger
	 */
	private record LoggedFailure(@Nonnull CompletionException failure, @Nonnull List<String> messages) {
	}

}
