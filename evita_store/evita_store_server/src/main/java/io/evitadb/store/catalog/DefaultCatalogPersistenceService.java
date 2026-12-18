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

import com.carrotsearch.hppc.LongHashSet;
import com.carrotsearch.hppc.LongSet;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.util.Pool;
import io.evitadb.api.CatalogVersionPin;
import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.CatalogRequiresUpgradeException;
import io.evitadb.api.exception.CollectionNotFoundException;
import io.evitadb.api.exception.EntityTypeAlreadyPresentInCatalogSchemaException;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.catalog.MutationEntitySchemaAccessor;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.TimeFlow;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.task.ServerTask;
import io.evitadb.core.buffer.DataStoreMemoryBuffer;
import io.evitadb.core.buffer.TrappedChanges;
import io.evitadb.core.buffer.WarmUpDataStoreMemoryBuffer;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogConsumersListener;
import io.evitadb.core.catalog.UnusableCatalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.executor.DelayedAsyncTask;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.metric.event.storage.CatalogStatisticsEvent;
import io.evitadb.core.metric.event.storage.DataFileCompactEvent;
import io.evitadb.core.metric.event.storage.FileType;
import io.evitadb.core.metric.event.storage.OffsetIndexHistoryKeptEvent;
import io.evitadb.core.metric.event.storage.OffsetIndexNonFlushedEvent;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.InvalidClassifierFormatException;
import io.evitadb.exception.ObsoleteStorageProtocolException;
import io.evitadb.exception.StoredVersionNotSupportedException;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.function.BiIntConsumer;
import io.evitadb.index.CatalogIndex;
import io.evitadb.index.IndexActivity;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.analysis.BuiltWithAttributeNormalizationResolver;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.attribute.GlobalUniqueIndex;
import io.evitadb.spi.export.ExportService;
import io.evitadb.spi.store.catalog.header.HeaderInfoSupplier;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.header.model.EntityCollectionHeader;
import io.evitadb.spi.store.catalog.persistence.CatalogHandoverFailedException;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.persistence.CatalogFragmentationSnapshot;
import io.evitadb.spi.store.catalog.persistence.CatalogStorageFootprint;
import io.evitadb.spi.store.catalog.persistence.DurabilitySnapshot;
import io.evitadb.spi.store.catalog.persistence.CatalogStorageFootprint.DataStoreGenerations;
import io.evitadb.spi.store.catalog.persistence.CompactionForecast;
import io.evitadb.spi.store.catalog.persistence.CatalogStoragePartPersistenceService;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService;
import io.evitadb.spi.store.catalog.persistence.PersistenceService;
import io.evitadb.spi.store.catalog.persistence.StoragePartFootprint;
import io.evitadb.spi.store.catalog.persistence.VolatileDataFootprint;
import io.evitadb.core.buffer.DataStoreChanges.RemovedStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.DeferredRemovalStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.CatalogIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.GlobalUniqueIndexLeafPagePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.GlobalUniqueIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.GlobalUniqueLeafStreamKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.CatalogSchemaStoragePart;
import io.evitadb.spi.store.catalog.shared.model.LogRecordReference;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.spi.store.engine.CatalogFolderOperations;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.store.catalog.ObsoleteFileMaintainer.DataFilesBulkInfo;
import io.evitadb.store.catalog.TimeTravelRetention.CatalogDataFile;
import io.evitadb.store.catalog.TimeTravelRetention.DataFileInventory;
import io.evitadb.store.catalog.TimeTravelRetention.EntityCollectionDataFile;
import io.evitadb.store.catalog.TimeTravelRetention.GenerationPin;
import io.evitadb.store.catalog.TimeTravelRetention.HorizonDecision;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.catalog.task.BackupTask;
import io.evitadb.store.catalog.task.FullBackupTask;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.engine.CatalogFolderAllocator;
import io.evitadb.store.exception.BootstrapFileNotFound;
import io.evitadb.store.exception.DirectoryNotEmptyException;
import io.evitadb.store.exception.StoredProtocolVersionNotSupportedException;
import io.evitadb.store.index.IndexStoragePartConfigurer;
import io.evitadb.store.index.SharedIndexStoragePartConfigurer;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.kryo.VersionedKryo;
import io.evitadb.store.kryo.VersionedKryoKeyInputs;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.model.reference.TransactionMutationWithWalFileReference;
import io.evitadb.store.offsetIndex.OffsetIndex;
import io.evitadb.store.offsetIndex.OffsetIndex.NonFlushedBlock;
import io.evitadb.store.offsetIndex.OffsetIndexDescriptor;
import io.evitadb.store.offsetIndex.exception.CorruptedRecordException;
import io.evitadb.store.offsetIndex.exception.InvalidStoragePathException;
import io.evitadb.store.offsetIndex.exception.UnexpectedCatalogContentsException;
import io.evitadb.store.offsetIndex.io.BootstrapWriteOnlyFileHandle;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.OffHeapWithFileBackupReference;
import io.evitadb.store.offsetIndex.io.ReadOnlyFileHandle;
import io.evitadb.store.offsetIndex.io.WriteOnlyOffHeapWithFileBackupHandle;
import io.evitadb.store.offsetIndex.model.OffsetIndexRecordTypeRegistry;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.offsetIndex.model.WasteAccumulation;
import io.evitadb.store.schema.SchemaKryoConfigurer;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.shared.kryo.SharedClassesConfigurer;
import io.evitadb.store.shared.kryo.VersionedKryoFactory;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.store.shared.model.PersistentStorageDescriptor;
import io.evitadb.store.wal.AbstractMutationLog;
import io.evitadb.store.wal.AbstractMutationLog.WalPurgeCallback;
import io.evitadb.store.wal.CatalogWriteAheadLog;
import io.evitadb.store.wal.WalKryoConfigurer;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.ArrayUtils.InsertionPosition;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.ExceptionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.IOUtils;
import io.evitadb.utils.IOUtils.ExceptionThrowingRunnable;
import io.evitadb.utils.NamingConvention;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.exception.ObsoleteStorageProtocolException.CATALOG_REBUILD_ADVICE;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getCatalogBootstrapFileName;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getCatalogDataStoreFileName;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getEntityCollectionDataStoreFileName;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getEntityCollectionDataStoreFileNamePattern;
import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.getIndexFromCatalogFileName;
import static io.evitadb.store.catalog.CatalogOffsetIndexStoragePartPersistenceService.readCatalogHeader;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * DefaultEntityCollectionPersistenceService class encapsulates main logic of {@link Catalog}
 * serialization to persistent storage and also deserializing the catalog contents back.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Slf4j
public class DefaultCatalogPersistenceService
	implements
	CatalogPersistenceService<LogFileRecordReference, CollectionFileReference, EntityCollectionFileHeader>,
	CatalogConsumersListener
{

	/**
	 * Buffer size for the {@link BufferedOutputStream} that wraps a raw compaction / snapshot output file. The
	 * snapshot copy emits three tiny writes per record (header, payload, tail); without buffering a
	 * multi-million-record collection turns the copy into millions of write syscalls. Batching them through this
	 * buffer collapses it into far fewer, larger writes.
	 */
	private static final int COMPACTION_OUTPUT_BUFFER_SIZE = 65_536;

	/**
	 * How many times {@link #advanceHistoryHorizon(long)} re-samples the retention floor within a single call before
	 * leaving the remainder of the request to the next event that lowers it.
	 *
	 * A bound rather than a `while` loop on purpose: the retry exists to catch the one interleaving in which the
	 * consumer that was blocking the request leaves *between* the sample and the record of the refusal, and every
	 * further round can only be a fresh pin arriving - which brings its own release, and with it its own drain. An
	 * unbounded loop would hand a busy catalog the ability to keep one thread inside the horizon lock indefinitely.
	 */
	private static final int MAX_HORIZON_ADVANCE_ATTEMPTS = 3;

	/**
	 * Factory function that configures new instance of the versioned kryo factory.
	 */
	static final Function<VersionedKryoKeyInputs, VersionedKryo> VERSIONED_KRYO_FACTORY = kryoKeyInputs -> VersionedKryoFactory.createKryo(
		kryoKeyInputs.version(),
		SchemaKryoConfigurer.INSTANCE
			.andThen(CatalogHeaderKryoConfigurer.INSTANCE)
			.andThen(SharedClassesConfigurer.INSTANCE)
			.andThen(SharedIndexStoragePartConfigurer.INSTANCE)
			.andThen(new IndexStoragePartConfigurer(kryoKeyInputs.keyCompressor()))
	);
	/**
	 * This constant contains suffixes of all supported extensions for the catalog files and their priority for
	 * the copying.
	 */
	static final Map<String, Integer> ALLOWED_SUFFIXES_WITH_PRIORITY = Map.of(
		BOOT_FILE_SUFFIX, 0,
		CATALOG_FILE_SUFFIX, 1,
		ENTITY_COLLECTION_FILE_SUFFIX, 2,
		WAL_FILE_SUFFIX, 3
	);
	/**
	 * Suffix of the file a rewrite of the bootstrap file is staged in: the storage prefix followed by `.boot.tmp`,
	 * next to the bootstrap file it replaces (see {@link #createBootstrapTempWriteHandle()}).
	 *
	 * It must not end in {@link CatalogPersistenceService#BOOT_FILE_SUFFIX}: storage prefix discovery, folder
	 * classification and the full backup all recognise the bootstrap file by that suffix alone.
	 */
	private static final String BOOTSTRAP_TEMP_FILE_SUFFIX = BOOT_FILE_SUFFIX + ".tmp";
	/**
	 * The real clock, and the value {@link #CURRENT_TIME_MILLIS} hands out on any thread that has not overridden it.
	 * Hoisted into a constant so the thread-local initial value costs no allocation per thread.
	 */
	private static final LongSupplier SYSTEM_TIME_MILLIS = System::currentTimeMillis;
	/**
	 * How far ahead a compaction projection is worth reporting - one year. Beyond it the extrapolation is describing
	 * the arithmetic rather than the catalog: a trickle of stranded bytes against a large live set produces dates
	 * decades out, and a date decades out on a management screen is noise that reads like information. Past this
	 * horizon the forecast is reported as absent, which is the same answer a rate of zero gives.
	 */
	private static final long MAX_PROJECTED_COMPACTION_HORIZON_MILLIS = 365L * 24L * 60L * 60L * 1000L;
	/**
	 * This supplier is overridden in tests to provide deterministic time. Do not use elsewhere.
	 *
	 * Scoped to the overriding thread on purpose. The functional test suite runs as a **single reused surefire fork**
	 * (`forkCount=1`, `reuseForks=true`) with `parallel=all`, so a process-wide override is visible to every test
	 * running concurrently with the one that installed it - and to every test that runs after it, if the override is
	 * ever left in place. Both showed up as real failures: a test pinning this clock to a past instant stamps the
	 * bootstrap records written by *unrelated* catalogs with that past instant, which silently breaks anything that
	 * relates a bootstrap timestamp to the wall clock. Thread scoping removes that coupling by construction rather
	 * than relying on every overriding test to restore the value.
	 *
	 * The override therefore only applies to writes performed on the overriding thread, which is what the tests that
	 * use it do - they drive the persistence service directly, with a mocked scheduler.
	 */
	static final ThreadLocal<LongSupplier> CURRENT_TIME_MILLIS = ThreadLocal.withInitial(() -> SYSTEM_TIME_MILLIS);
	/**
	 * Caches file outputs with open streams, closing them after inactivity. Frame buffers are borrowed only while writing.
	 */
	private final ObservableOutputKeeper observableOutputKeeper;
	/**
	 * The off-heap memory manager instance that is used for allocating off-heap memory regions for storing data.
	 */
	private final CatalogOffHeapMemoryManager offHeapMemoryManager;
	/**
	 * The export file service instance that is used for backing-up data from the catalog.
	 */
	private final ExportService exportService;
	/**
	 * The name of the catalog that maps to {@link EntitySchema#getName()}.
	 */
	@Nonnull
	private final String catalogName;
	/**
	 * Prefix shared by every file in {@link #catalogStoragePath} — the bootstrap file, the catalog data files and the
	 * WAL files are all named {@code <prefix>…}.
	 *
	 * Historically this was always the catalog name, which is why renaming a catalog required physically renaming
	 * every file in its folder. It is now discovered from the folder's own bootstrap file instead
	 * (see {@link #discoverStoragePrefix}), so the two are free to diverge — that is what lets a rename become a
	 * pointer swap rather than a filesystem walk.
	 */
	@Nonnull
	private final String storagePrefix;
	/**
	 * Contains lambda that provides name of the WAL file for given WAL file index.
	 */
	private final IntFunction<String> walFileNameProvider;
	/**
	 * Contains path to the directory that contains all files for the catalog this instance of persistence service
	 * takes care of.
	 */
	@Nonnull @Getter
	private final Path catalogStoragePath;
	/**
	 * Contains configuration of record types that could be stored into the mem-table.
	 */
	private final OffsetIndexRecordTypeRegistry recordTypeRegistry;
	/**
	 * The storage part persistence service implementation indexed by catalog version since which it can be used.
	 * Caller should always use the latest version of the storage part persistence service whose key is less or equal to
	 * the catalog version.
	 */
	@Nonnull
	private final ConcurrentHashMap<Long, CatalogOffsetIndexStoragePartPersistenceService> catalogStoragePartPersistenceService;
	/**
	 * Contains information about storage configuration options.
	 */
	@Nonnull
	private final StorageSettings storageSettings;
	/**
	 * Contains information about storage configuration options modified to match requirements of the bootstrap file.
	 * The bootstrap file requires fixed record size and thus must not be compressed.
	 */
	@Nonnull
	private final StorageSettings bootstrapStorageSettings;
	/**
	 * Wall-clock time (epoch millis, {@link #CURRENT_TIME_MILLIS}) at which the catalog data file was last compacted.
	 * Backs the {@code minCompactionIntervalMilliseconds} cadence gate for the catalog-file compaction trigger in
	 * {@link #prepareBootstrap(long, int, long, DataStoreMemoryBuffer)}.
	 */
	@Getter(AccessLevel.PACKAGE)
	private long lastCatalogCompactionAtMillis = getNowEpochMillis();
	/**
	 * The map contains index of already created {@link EntityCollectionPersistenceService entity collection services}.
	 * Instances of these services are costly and also contain references to the state, so that they must be kept as
	 * singletons.
	 */
	@Nonnull
	private final ConcurrentHashMap<CollectionFileReference, DefaultEntityCollectionPersistenceService> entityCollectionPersistenceServices;
	/**
	 * This variable is used to handle write operations in the Bootstrap class and synchronize the access to it.
	 */
	@Nonnull
	private final AtomicReference<BootstrapWriteOnlyFileHandle> bootstrapWriteHandle;
	/**
	 * Serializes bootstrap publication and trimming. Trimming takes this lock under {@link #historyHorizonLock}.
	 * Retirement handover can take {@link #cpsvLock} and the obsolete-file purge task's scheduling lock.
	 * Publication releases the bootstrap lock before scheduling the time travel size guard.
	 */
	private final ReentrantLock bootstrapWriteLock = new ReentrantLock();
	/**
	 * This lock synchronizes the access to the write ahead log file.
	 */
	private final ReentrantLock walWriteLock = new ReentrantLock();
	/**
	 * Serialises a trunk round's end-of-round processing against a checkpoint driven from any other thread - the
	 * ticker, a backup or an integrity check. Both advance the catalog offset index and may write a bootstrap record,
	 * and a record naming version `V` must not be built from an index that has already absorbed `V+1`. A relabel takes
	 * it too, so that none of those checkpoints can land behind its record: see {@link #publishRelabelledHeader}.
	 *
	 * Lives here rather than on {@link CheckpointCoordinator} because the state it serialises against an owed
	 * checkpoint is this service's - {@link #deferredCheckpointBootstrap}, {@link #bootstrapUsed} and the catalog
	 * offset index. The coordinator is handed the same instance so both paths take one lock, and it exists even when
	 * there is no coordinator, which is what lets {@link #storeHeader} lock unconditionally instead of branching.
	 *
	 * A checkpoint is owed only in ALIVE, so a warm-up publication has nothing to serialise against here:
	 * {@link #goLive(long)} writes both the index and {@link #bootstrapUsed} without this lock. The warm-up
	 * publishers - flushes, a relabel, the termination's own publication and go-live - are kept apart by the
	 * catalog's warm-up publication lock and its publication barrier instead.
	 *
	 * This is the outermost lock of this class. The publication locks beneath it are ordered
	 * {@link #bootstrapWriteLock}, {@link #cpsvLock}, then the write-handle locks when nested. Statistics,
	 * inline size guard execution and inline WAL removal can also take {@link #historyHorizonLock} beneath it.
	 * The coordinator can reacquire this lock reentrantly on the same thread.
	 */
	private final ReentrantLock checkpointLock = new ReentrantLock();
	/**
	 * Takes the device flush of the catalog and entity collection data files off the end of every trunk round and
	 * performs it on an interval instead, together with the bootstrap record that points at those files.
	 *
	 * Null when checkpointing happens at the end of every round - either because
	 * {@link TransactionOptions#checkpointIntervalInMillis()} is zero, or because
	 * {@link StorageOptions#syncWrites()} is off and there is consequently no device
	 * flush to defer in the first place.
	 */
	@Getter(AccessLevel.PACKAGE)
	@Nullable private final CheckpointCoordinator checkpointCoordinator;
	/**
	 * The catalog version most recently handed to {@link #storeHeader}, whether or not it has been checkpointed yet.
	 *
	 * {@link #getLastCatalogVersion()} deliberately keeps reporting the last **checkpointed** version, because its
	 * callers use it to tell a failure that struck before durability from one that struck after. This field answers
	 * the different question of what has already been written, which is what a caller deciding whether anything
	 * changed since the previous round needs.
	 */
	private volatile long lastAppliedCatalogVersion;
	/**
	 * The bootstrap record a deferred checkpoint still owes: already built by the round that deferred - which is what
	 * makes it safe for another thread to publish - but not yet written to the bootstrap file.
	 *
	 * Written by the round while holding the coordinator's lock and read by whoever settles the debt under that same
	 * lock. Null when nothing is owed.
	 *
	 * It doubles as the baseline the next round builds on: catalog-file compaction bumps the file index inside the
	 * record, and until the record is written {@link #bootstrapUsed} still names the file index from before the
	 * compaction.
	 */
	@Nullable private volatile CatalogBootstrap deferredCheckpointBootstrap;
	/**
	 * Scheduled executor service is used for planning maintenance tasks on the data level.
	 */
	@Nonnull private final Scheduler scheduler;
	/**
	 * Obsolete file maintainer takes care of deleting files that are no longer referenced by any of the sessions.
	 */
	private final ObsoleteFileMaintainer obsoleteFileMaintainer;
	/**
	 * Retirements of data files whose superseding bootstrap record has not been published yet, in the order they were
	 * scheduled.
	 *
	 * A file a round supersedes - by compacting it, relabelling its collection or dropping it - is still named by the
	 * CURRENTLY published bootstrap record, and that record is only replaced once the round's own record is written.
	 * That is far later than the end of the round whenever the checkpoint is deferred, and in warm-up the maintainer
	 * would purge at once. Deleting any earlier unlinks a file the published pointer chain still reaches, and a crash
	 * before publication leaves a catalog that cannot be loaded at all. Retirement is a **confirm-phase** action: it
	 * is parked here, tagged with the version of the round that scheduled it, and released by
	 * {@link #writeCatalogBootstrap} once a record at or above that version is durable. The tag matters because a
	 * checkpoint can be published from another thread while a newer round is already parked: that record does not
	 * yet supersede the newer round's files, so it must not release them.
	 *
	 * **The queue is ordered by round version, and the release depends on it**: it stops at the first entry whose round
	 * is newer than the record just written. Rounds run one after another under {@link #checkpointLock} and every
	 * retirement of a round carries that round's version, so the order holds; a caller that retired a file on behalf
	 * of an older round after a newer one would delay its release to the next publication, never release it early.
	 *
	 * A round that never publishes leaves its entries parked - the next successful publication drains them, and
	 * {@link #close()} drops them unrun once the final checkpoint has had its chance, because a file the last
	 * published record still names must survive the process that failed to supersede it.
	 */
	@Nonnull private final Queue<ParkedRetirement> unpublishedRetirements = new ConcurrentLinkedQueue<>();
	/**
	 * The version the latest retirement was handed to the {@link ObsoleteFileMaintainer} with. Touched only under
	 * {@link #bootstrapWriteLock}.
	 */
	private long lastHandedOverVersion;
	/**
	 * Set while a rewrite of the bootstrap file has renamed its replacement into place but the catalog folder has not
	 * been synced since: the rename is visible, yet a power loss may still undo it and bring back the previous
	 * bootstrap file - which names the data files the {@link #unpublishedRetirements} are waiting to delete.
	 *
	 * Both rewrite paths set it right after their rename when `syncWrites` is on, and a successful folder sync clears
	 * it. Every publication in {@link #writeCatalogBootstrap} retries the sync while it is set and releases nothing
	 * until it is clear, so this service's confirm phase never deletes behind a rename that may not survive. The
	 * service a relabel opens inherits it from the service it replaces, because both write the same bootstrap file.
	 *
	 * That confirm phase - this service's, and its relabel successor's - is all it fences. The time-travel size
	 * guard's sweep and the write-ahead log's processed watermark do not consult it, and a reload of the folder does
	 * not know it: its obsolete-file purge starts afresh, as it does after a process that exits before a sync succeeds.
	 *
	 * Read and written only under {@link #bootstrapWriteLock}, which both rewrite paths and
	 * {@link #writeCatalogBootstrap} hold - apart from the inheriting constructor, which writes it before the new
	 * service is handed to anyone, and reads the former service's value under that service's lock.
	 */
	private boolean catalogFolderSyncOwed;
	/**
	 * The single callback through which the history horizon is applied to the files on disk. It is a no-op unless
	 * {@link StorageOptions#timeTravelEnabled()} is set - without time travel the files are deleted as soon as their
	 * last reader leaves and no history accumulates to reclaim in the first place.
	 */
	private final WalPurgeCallback walPurgeCallback;
	/**
	 * The catalog version below which no history is retained any more. Guards {@link #advanceHistoryHorizon(long)}
	 * against walking backwards: WAL retention and the {@link StorageOptions#timeTravelSizeLimitBytes()} guard drive
	 * the same seam independently, so a request derived from a stale floor must not undo the other driver's work.
	 */
	private final AtomicLong historyHorizon = new AtomicLong(0L);
	/**
	 * Serializes the two independent drivers of {@link #advanceHistoryHorizon(long)}. The steps behind it - trimming
	 * the bootstrap file and reclaiming the data files below the new horizon - only make sense as one atomic unit:
	 * the purge derives its threshold by re-reading the oldest record of the freshly trimmed bootstrap file.
	 *
	 * It is also the fence every *reader* of the retention floor stands behind - {@link #catalogVersionPinned(long)},
	 * {@link #catalogConsumersLeft(long, long)} and the size guard all sample it under this lock - so a pin can never
	 * land in the middle of a decision taken against a floor that did not include it. And {@link #close()} flips
	 * {@link #closed} beneath it, which is what makes the closed checks inside the two long-running paths conclusive
	 * rather than best-effort.
	 *
	 * {@link #checkpointLock} and the WAL locks are never taken while this lock is held. Inline WAL removal
	 * can take this lock under {@link #walWriteLock}, the WAL sync lock and the remover's scheduling and pending
	 * removals locks. Trimming takes {@link #bootstrapWriteLock} and then {@link #cpsvLock} beneath this lock.
	 * A deferred purge or sweep can take the scheduling lock of the {@link ObsoleteFileMaintainer} purge task.
	 * The purge task's callbacks never acquire this lock.
	 */
	private final ReentrantLock historyHorizonLock = new ReentrantLock();
	/**
	 * The highest history-horizon request a retention floor clamped away or a failed advance left undone, or `-1`
	 * when none is outstanding.
	 *
	 * Only the write-ahead log driver needs this. It deletes its files *before* reporting the floor they imply and
	 * then forgets them, so a request refused because a consumer pinned an older version - or one whose trim or purge
	 * failed - is gone for good: nothing will ever report it again, and the bootstrap records pointing at those deleted
	 * log files would be retained for the rest of the catalog's life. Remembering it lets the next retention-state
	 * change retry it. The budget driver needs no such thing: it re-derives its horizon from scratch on every run.
	 */
	private final AtomicLong pendingHistoryHorizonRequest = new AtomicLong(-1L);
	/**
	 * Reclaims unreachable files and enforces {@link StorageOptions#timeTravelSizeLimitBytes()} through the
	 * scheduler, which may run it inline. Present even with an unlimited budget and `null` only when time travel
	 * is off.
	 */
	@Nullable private final DelayedAsyncTask timeTravelSizeGuardTask;
	/**
	 * Pool contains instances of {@link Kryo} that are used for serializing mutations in WAL.
	 */
	private final Pool<Kryo> walKryoPool = new Pool<>(true, false, 16) {
		@Override
		protected Kryo create() {
			return KryoFactory.createKryo(WalKryoConfigurer.INSTANCE);
		}
	};
	/**
	 * Lock used for synchronization to {@link #catalogPersistenceServiceVersions} array.
	 */
	private final ReentrantLock cpsvLock = new ReentrantLock();
	/**
	 * Contains sorted array of {@link #catalogStoragePartPersistenceService} keys. It is used for fast lookup of the
	 * storage part persistence service for a given catalog version.
	 */
	private long[] catalogPersistenceServiceVersions;
	/**
	 * Contains information about cardinality of the warm-up version of the catalog - i.e. zero. This version is special
	 * in the sense, it may be used repeatedly (version doesn't increment with catalog flushes) and because the array
	 * {@link #catalogPersistenceServiceVersions} cannot contain multiple zeros, this counter is used to keep track of
	 * the number of times the zero version was used.
	 */
	private int warmUpVersionCardinality;
	/**
	 * Contains the instance of {@link CatalogBootstrap} that contains the last bootstrap record that is currently used.
	 */
	private CatalogBootstrap bootstrapUsed;
	/**
	 * Contains the instance of {@link CatalogWriteAheadLog} that is used for writing mutations into shared WAL.
	 *
	 * `volatile` because {@link #syncWal()} reads it from the thread that forces the WAL, which is not the
	 * thread that appends. Every other assignment happens in a constructor, and the only runtime one is the
	 * lazy initialisation inside {@link #doAppendWalAndDiscard}; the appender's publication of that value
	 * does happen-before the syncer's read through the pending-transaction queue's lock, but relying on a
	 * chain that long to keep a field safe is exactly how it stops being safe when somebody reorders a call.
	 */
	@Nullable private volatile CatalogWriteAheadLog catalogWal;
	/**
	 * Contains the millis from the time the non-flushed block was reported.
	 */
	private long lastReportTimestamp;
	/**
	 * Contains the millis from the time when catalog statistics was reported.
	 */
	private long lastCatalogStatisticsTimestamp;
	/**
	 * Flag indicating whether the catalog is closed. This flag is set to true when the catalog is closed and
	 * should not be used anymore.
	 *
	 * Volatile because it is read off the closing thread: a backup task tearing down after its catalog went away asks
	 * this before touching anything the shutdown has already torn down.
	 */
	private volatile boolean closed;

	/**
	 * Discovers the storage prefix and streams bootstrap records for a caller without an open service.
	 *
	 * @param catalogName the name of the catalog
	 * @param catalogStoragePath the folder that holds the bootstrap file
	 * @param storageSettings the storage options for reading the bootstrap file
	 * @return the stream of catalog bootstrap records, which the caller closes
	 * @throws BootstrapFileNotFound when the bootstrap file does not exist
	 */
	@Nonnull
	public static Stream<CatalogBootstrap> getCatalogBootstrapRecordStream(
		@Nonnull String catalogName,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings storageSettings
	) {
		return readCatalogBootstrapRecordStream(
			discoverStoragePrefix(catalogStoragePath, catalogName), catalogStoragePath, storageSettings
		);
	}

	/**
	 * Streams bootstrap records from the file named by a resolved storage prefix.
	 *
	 * @param storagePrefix the prefix of the catalog's files
	 * @param catalogStoragePath the folder that holds the bootstrap file
	 * @param storageSettings the settings for reading the bootstrap file
	 * @return the stream of catalog bootstrap records, which the caller closes
	 * @throws BootstrapFileNotFound when the bootstrap file does not exist
	 */
	@Nonnull
	private static Stream<CatalogBootstrap> readCatalogBootstrapRecordStream(
		@Nonnull String storagePrefix,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings storageSettings
	) {
		final String bootstrapFileName = getCatalogBootstrapFileName(storagePrefix);
		final Path bootstrapFilePath = catalogStoragePath.resolve(bootstrapFileName);
		final File bootstrapFile = bootstrapFilePath.toFile();
		if (bootstrapFile.exists()) {
			final CatalogBootstrapSupplier supplier = new CatalogBootstrapSupplier(bootstrapFilePath, storageSettings);
			return Stream.generate(supplier)
				.takeWhile(Objects::nonNull)
				.onClose(supplier::close);
		} else {
			throw new BootstrapFileNotFound(catalogStoragePath, bootstrapFile);
		}
	}

	/**
	 * Check whether target directory exists and whether it is really directory.
	 *
	 * `requireEmpty` means *"holds no catalog data"*, not *"holds no directory entries"*. A folder handed to a
	 * create or a restore has normally just been allocated, and allocation marks it
	 * {@link CatalogPersistenceService#PROVISIONAL_FLAG} the instant it exists so a crash cannot leave
	 * unexplained litter — so the marker is present precisely on the folders this check is expected to accept.
	 * Counting it would reject every freshly allocated folder; ignoring the emptiness rule altogether would
	 * drop the protection that stops a restore from being written over a populated catalog. Excluding our own
	 * marker keeps that protection and nothing else.
	 *
	 * @param storageDirectory directory that must exist, be a directory, and optionally hold no catalog data
	 * @param requireEmpty     whether the directory must hold no catalog data besides evitaDB's own markers
	 */
	public static void verifyDirectory(@Nonnull Path storageDirectory, boolean requireEmpty) {
		final File storageDirectoryFile = storageDirectory.toFile();
		if (!storageDirectoryFile.exists()) {
			Assert.isPremiseValid(
				storageDirectoryFile.mkdirs(),
				() -> new UnexpectedIOException(
					"Unable to create directory " + storageDirectory + " for catalog restoration!",
					"Unable to create directory for catalog restoration!"
				)
			);
		}
		Assert.isTrue(
			storageDirectoryFile.exists(),
			() -> new InvalidStoragePathException("Storage path doesn't exist: " + storageDirectory)
		);
		Assert.isTrue(
			storageDirectoryFile.isDirectory(), () -> new InvalidStoragePathException(
				"Storage path doesn't represent a directory: " + storageDirectory)
		);

		if (requireEmpty) {
			Assert.isTrue(
				holdsNoCatalogData(storageDirectoryFile),
				() -> new DirectoryNotEmptyException(storageDirectory.toString())
			);
		}
	}

	/**
	 * Serializes the bootstrap record to the output and returns the {@link StorageRecord}.
	 *
	 * @param output          the output to write the record to
	 * @param bootstrapRecord the bootstrap record to serialize
	 * @return the {@link StorageRecord} with the serialized bootstrap record
	 */
	@Nonnull
	public static StorageRecord<CatalogBootstrap> serializeBootstrapRecord(
		@Nonnull ObservableOutput<?> output,
		@Nonnull CatalogBootstrap bootstrapRecord
	) {
		Assert.isPremiseValid(
			!output.isCompressionEnabled(),
			"Bootstrap record must not be compressed!"
		);
		return new StorageRecord<>(
			output, bootstrapRecord.catalogVersion(), true,
			theOutput -> {
				theOutput.writeInt(bootstrapRecord.storageProtocolVersion());
				theOutput.writeLong(bootstrapRecord.catalogVersion());
				theOutput.writeInt(bootstrapRecord.catalogFileIndex());
				theOutput.writeLong(bootstrapRecord.timestamp().toInstant().toEpochMilli());

				final FileLocation fileLocation = bootstrapRecord.fileLocation();
				Assert.isPremiseValid(
					fileLocation != null,
					"File location in the catalog bootstrap record is not expected to be NULL!"
				);
				theOutput.writeLong(fileLocation.startingPosition());
				theOutput.writeInt(fileLocation.recordLength());

				return bootstrapRecord;
			}
		);
	}

	/**
	 * Reads the first bootstrap record using the storage prefix already resolved for the catalog folder.
	 *
	 * @param storagePrefix the prefix of the catalog's files
	 * @param catalogStoragePath the folder that holds the bootstrap file
	 * @param storageSettings the settings for reading the bootstrap file
	 * @return the first bootstrap record, or an empty optional when no complete record is available
	 * @throws UnexpectedIOException when opening the bootstrap file fails
	 */
	@Nonnull
	private static Optional<CatalogBootstrap> readFirstCatalogBootstrap(
		@Nonnull String storagePrefix,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings storageSettings
	) {
		final String bootstrapFileName = getCatalogBootstrapFileName(storagePrefix);
		final Path bootstrapFilePath = catalogStoragePath.resolve(bootstrapFileName);
		final File bootstrapFile = bootstrapFilePath.toFile();
		// the record count and not merely the file's existence: an existing file too short to hold one whole record
		// is what this method's contract calls empty, and reading position zero out of it yields a Kryo buffer
		// underflow rather than an answer - on a path (`fetchOldestRetainedDataFilesInfo`) that every reclamation
		// sweep and every catalog open goes through, which turns an empty file into a catalog nobody can open again
		if (bootstrapFile.exists() && CatalogBootstrap.getRecordCount(bootstrapFile.length()) > 0) {
			return of(
				deserializeCatalogBootstrapRecord(storageSettings, bootstrapFilePath, 0));
		} else {
			return empty();
		}
	}

	/**
	 * Retrieves the catalog bootstrap that is valid for passed date and time for a given catalog.
	 *
	 * The bootstrap file is named by the storage prefix the caller has already resolved, never by a prefix discovered
	 * here again: discovery lists the folder, and a listing that fails reads as an empty folder and falls back to the
	 * catalog name, which after a relabel names no bootstrap file.
	 *
	 * @param storagePrefix      the prefix the catalog's files are named with, which names the bootstrap file
	 * @param catalogStoragePath the folder that holds the bootstrap file
	 * @param storageSettings    The storage options for reading the bootstrap file.
	 * @param pastMoment         The moment in time to search for the first catalog bootstrap.
	 * @return particular catalog bootstrap record or exception
	 * @throws UnexpectedIOException             If there is an error opening the catalog bootstrap file.
	 * @throws TemporalDataNotAvailableException If the catalog bootstrap starts with later record than the specified
	 *                                           moment or is in the future
	 */
	@Nonnull
	static CatalogBootstrap getCatalogBootstrapForSpecificMoment(
		@Nonnull String storagePrefix,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings storageSettings,
		@Nonnull OffsetDateTime pastMoment
	) {
		Assert.isTrue(
			pastMoment.isBefore(OffsetDateTime.now()),
			() -> new TemporalDataNotAvailableException()
		);

		return localizeLastCatalogBootstrapNotAfter(storagePrefix, catalogStoragePath, storageSettings, pastMoment);
	}

	/**
	 * Finds the bootstrap record of an exact retained catalog version using this service's storage prefix.
	 *
	 * @param catalogVersion the version to find
	 * @return the bootstrap record for that version
	 * @throws TemporalDataNotAvailableException when the requested version has no retained record
	 * @throws UnexpectedIOException when the bootstrap file cannot be read
	 */
	@Nonnull
	private CatalogBootstrap getCatalogBootstrapForSpecificVersion(long catalogVersion) {
		final Optional<CatalogBootstrap> firstBootstrap = readFirstCatalogBootstrap();
		final long firstCatalogVersion = firstBootstrap.map(CatalogBootstrap::catalogVersion).orElse(0L);
		Assert.isTrue(
			firstBootstrap
				.map(it -> it.catalogVersion() <= catalogVersion)
				.orElse(false),
			() -> new TemporalDataNotAvailableException(firstCatalogVersion)
		);

		try (
			final Stream<CatalogBootstrap> catalogBootstrapRecordStream = readCatalogBootstrapRecordStream(
				this.storagePrefix, this.catalogStoragePath, this.bootstrapStorageSettings
			)
		) {
			final CatalogBootstrap bootstrapRecord = catalogBootstrapRecordStream
				.takeWhile(current -> current.catalogVersion() <= catalogVersion)
				.reduce((previous, current) -> current)
				.orElseThrow(() -> new TemporalDataNotAvailableException(firstCatalogVersion));
			Assert.isTrue(
				bootstrapRecord.catalogVersion() == catalogVersion,
				() -> new TemporalDataNotAvailableException(firstCatalogVersion)
			);
			return bootstrapRecord;
		}
	}

	/**
	 * Creates a CatalogWriteAheadLog if there are any WAL files present in the catalog file path.
	 *
	 * @param catalogVersion     the version of the catalog
	 * @param catalogName        the name of the catalog
	 * @param storageSettings    the storage options
	 * @param scheduler          the executor service
	 * @param historyHorizonAdvancer callback advancing the catalog history horizon once WAL files are purged
	 * @param catalogFilePath    the path to the catalog file
	 * @param kryoPool           the Kryo pool
	 * @return a CatalogWriteAheadLog object if WAL files are present, otherwise null
	 */
	@Nullable
	static CatalogWriteAheadLog createWalIfAnyWalFilePresent(
		long catalogVersion,
		@Nonnull String catalogName,
		@Nonnull LogFileRecordReference logFileRecordReference,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler,
		@Nonnull LongConsumer historyHorizonAdvancer,
		@Nonnull Path catalogFilePath,
		@Nonnull Pool<Kryo> kryoPool
	) {
		final File[] walFiles = catalogFilePath
			.toFile()
			.listFiles((dir, name) -> name.endsWith(WAL_FILE_SUFFIX));
		if (walFiles == null || walFiles.length == 0) {
			return null;
		} else {
			return new CatalogWriteAheadLog(
				catalogVersion, catalogName, logFileRecordReference, catalogFilePath, kryoPool,
				storageSettings, scheduler, historyHorizonAdvancer
			);
		}
	}

	/**
	 * Creates a write-only file handle for the bootstrap catalog file.
	 *
	 * The file is named after the storage prefix the caller has already resolved, never after a prefix discovered
	 * here again. Discovery lists the folder, and a listing that fails reads as an empty folder, which falls back to
	 * the catalog name - after a rename or a replace that is not the prefix, and the handle would open a second
	 * bootstrap file next to the one the folder holds.
	 *
	 * @param catalogName        the name of the catalog, used to label the handle in observability events
	 * @param storagePrefix      the prefix the catalog's files are named with, which names the bootstrap file
	 * @param storageSettings    the storage options to configure the file handle
	 * @param catalogStoragePath the path to the catalog storage directory
	 * @return a new instance of {@code WriteOnlyFileHandle} configured for the catalog bootstrap file
	 */
	@Nonnull
	static BootstrapWriteOnlyFileHandle createBootstrapWriteOnlyHandle(
		@Nonnull String catalogName,
		@Nonnull String storagePrefix,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Path catalogStoragePath
	) {
		return new BootstrapWriteOnlyFileHandle(
			catalogName,
			FileType.CATALOG,
			catalogName,
			storageSettings.outputBufferSize(),
			storageSettings.syncWrites(),
			storageSettings.lockTimeoutSeconds(),
			storageSettings,
			catalogStoragePath.resolve(getCatalogBootstrapFileName(storagePrefix))
		);
	}

	/**
	 * Localizes the **newest** catalog bootstrap record whose timestamp is not after the requested moment - i.e. the
	 * record that describes the state of the catalog *as of* that moment.
	 *
	 * The search deliberately never reports an exact hit: the comparator classifies every record as either
	 * "not after" (lesser) or "after" (greater), so the binary search always returns the insertion point of the first
	 * record strictly newer than the moment. That is the **upper bound**, and the record right below it is the answer.
	 * Resolving it this way rather than by an equality hit matters because bootstrap timestamps are only
	 * millisecond-precise and are far from unique - a warm-up flush burst writes many records inside a single
	 * millisecond - and an equality hit would land on an arbitrary one of them instead of the last.
	 *
	 * @param storagePrefix   the prefix the catalog's files are named with, which names the bootstrap file
	 * @param catalogStoragePath directory the catalog data is stored in, resolved by the engine
	 * @param storageSettings The storage options containing the storage directory and configuration. Must not be null.
	 * @param moment          The moment the returned record must not be newer than. Must not be null.
	 * @return The localized catalog bootstrap record. Will never be null.
	 * @throws TemporalDataNotAvailableException If the catalog bootstrap file does not exist, is empty, or its oldest
	 *                                           retained record is already newer than the requested moment.
	 * @throws UnexpectedIOException             If there is an issue reading or accessing the catalog bootstrap file.
	 */
	@Nonnull
	private static CatalogBootstrap localizeLastCatalogBootstrapNotAfter(
		@Nonnull String storagePrefix,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings storageSettings,
		@Nonnull OffsetDateTime moment
	) {
		final String bootstrapFileName = getCatalogBootstrapFileName(storagePrefix);
		final Path bootstrapFilePath = catalogStoragePath.resolve(bootstrapFileName);
		if (!bootstrapFilePath.toFile().exists()) {
			throw new TemporalDataNotAvailableException();
		}
		final CatalogBootstrap oldestRetainedRecord;
		try (
			final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
				bootstrapFilePath, storageSettings, storageSettings
			)
		) {
			final int recordCount = CatalogBootstrap.getRecordCount(readHandle.getLastWrittenPosition());
			if (recordCount == 0) {
				throw new TemporalDataNotAvailableException();
			}
			final int localizedIndex = ArrayUtils.binarySearch(
				index -> deserializeCatalogBootstrapRecord(
					CatalogBootstrap.getPositionForRecord(index),
					readHandle
				),
				moment,
				0,
				recordCount,
				recordCount,
				(catalogBootstrap, lookedUpMoment) ->
					!catalogBootstrap.timestamp().isAfter(lookedUpMoment) ? -1 : 1
			);
			// the comparator above never reports a hit, so the result is always the negated insertion point
			final int firstRecordAfterMoment = -1 * localizedIndex - 1;
			if (firstRecordAfterMoment > 0) {
				return deserializeCatalogBootstrapRecord(
					CatalogBootstrap.getPositionForRecord(firstRecordAfterMoment - 1),
					readHandle
				);
			}
			// every retained record is newer than the requested moment - the history that covered it is gone
			oldestRetainedRecord = deserializeCatalogBootstrapRecord(
				CatalogBootstrap.getPositionForRecord(0),
				readHandle
			);
		} catch (TemporalDataNotAvailableException e) {
			throw e;
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to open catalog bootstrap file `" + bootstrapFilePath.toAbsolutePath() + "`!",
				"Failed to open catalog bootstrap file!",
				e
			);
		}
		throw new TemporalDataNotAvailableException(oldestRetainedRecord.timestamp());
	}

	/**
	 * Localizes and retrieves a pair of catalog bootstrap records based on the specified storage prefix, storage
	 * options, and a looked-up value. The method uses a binary search to locate the desired record and its adjacent
	 * record within the catalog bootstrap file.
	 *
	 * @param storagePrefix  the prefix the catalog's files are named with, which names the bootstrap file
	 * @param catalogStoragePath directory the catalog data is stored in, resolved by the engine
	 * @param storageSettings the storage options configuration, including the directory where the catalog files are stored (must not be null)
	 * @param lookedUpValue  the value to search for within the catalog bootstrap records, must be a type that extends {@code Comparable} (must not be null)
	 * @param comparator     a function that compares a catalog bootstrap record with the looked-up value to assist in locating the desired record (must not be null)
	 * @param delta          an integer value indicating the offset to apply when retrieving the located record (e.g., 0for the located record, -1 for the previous record)
	 * @return an array containing two {@code CatalogBootstrap} objects: the first is the record prior to or equal to the located record, and the second is the located record itself
	 * @throws TemporalDataNotAvailableException if the bootstrap file is missing or no retained record covers
	 *                                           the requested moment
	 * @throws UnexpectedIOException             if an error occurs while accessing or reading the catalog bootstrap file
	 */
	@Nonnull
	private static <T extends Comparable<T>> CatalogBootstrap[] localizeCatalogBootstrapPair(
		@Nonnull String storagePrefix,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings storageSettings,
		@Nonnull T lookedUpValue,
		@Nonnull ToIntBiFunction<CatalogBootstrap, T> comparator,
		int delta
	) {
		final String bootstrapFileName = getCatalogBootstrapFileName(storagePrefix);
		final Path bootstrapFilePath = catalogStoragePath.resolve(bootstrapFileName);
		if (!bootstrapFilePath.toFile().exists()) {
			throw new TemporalDataNotAvailableException();
		}
		try (
			final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
				bootstrapFilePath, storageSettings, storageSettings
			)
		) {
			final int recordCount = CatalogBootstrap.getRecordCount(readHandle.getLastWrittenPosition());
			final int localizedIndex = ArrayUtils.binarySearch(
				index -> deserializeCatalogBootstrapRecord(
					CatalogBootstrap.getPositionForRecord(index),
					readHandle
				),
				lookedUpValue,
				0,
				recordCount,
				recordCount,
				comparator
			);
			final int startIndex = localizedIndex < 0 ? -1 * (localizedIndex) - 1 : localizedIndex;
			final int alteredStartIndex = startIndex + delta;
			if (alteredStartIndex < 0) {
				final CatalogBootstrap oldestBootstrap = deserializeCatalogBootstrapRecord(
					CatalogBootstrap.getPositionForRecord(0), readHandle
				);
				throw new TemporalDataNotAvailableException(oldestBootstrap.timestamp());
			}
			final CatalogBootstrap locatedBootstrap = deserializeCatalogBootstrapRecord(
				CatalogBootstrap.getPositionForRecord(Math.min(recordCount - 1, alteredStartIndex)),
				readHandle
			);
			final CatalogBootstrap previousBootstrap = alteredStartIndex > 0 ?
				deserializeCatalogBootstrapRecord(
					CatalogBootstrap.getPositionForRecord(alteredStartIndex - 1),
					readHandle
				) : null;
			return new CatalogBootstrap[]{
				previousBootstrap, locatedBootstrap
			};
		} catch (TemporalDataNotAvailableException e) {
			throw e;
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to open catalog bootstrap file `" + bootstrapFilePath.toAbsolutePath() + "`!",
				"Failed to open catalog bootstrap file!",
				e
			);
		}
	}

	/**
	 * Deserializes the catalog bootstrap record from the file on specified position.
	 *
	 * @param storageSettings   the storage options
	 * @param bootstrapFilePath the path to the catalog bootstrap file
	 * @param fromPosition      the position in the file to read the record from
	 * @return the catalog bootstrap record
	 */
	@Nonnull
	static CatalogBootstrap deserializeCatalogBootstrapRecord(
		@Nonnull StorageSettings storageSettings,
		@Nonnull Path bootstrapFilePath,
		long fromPosition
	) {
		try (
			final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
				bootstrapFilePath, storageSettings, storageSettings
			)
		) {
			return deserializeCatalogBootstrapRecord(fromPosition, readHandle);
		} catch (CorruptedRecordException e) {
			throw e;
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to open catalog bootstrap file `" + bootstrapFilePath + "`!",
				"Failed to open catalog bootstrap file!",
				e
			);
		}
	}

	/**
	 * Internal method for reading the catalog bootstrap record from the file handle.
	 *
	 * @param fromPosition from which position to read the record
	 * @param readHandle   the file handle to read the record from
	 * @return the catalog bootstrap record
	 */
	@Nonnull
	private static CatalogBootstrap deserializeCatalogBootstrapRecord(
		long fromPosition,
		@Nonnull ReadOnlyFileHandle readHandle
	) {
		final StorageRecord<CatalogBootstrap> storageRecord = readHandle.execute(
			input -> {
				Assert.isPremiseValid(
					input.isCompressionDisabled(),
					"Bootstrap record must not be compressed!"
				);
				return StorageRecord.read(
					input,
					new FileLocation(fromPosition, CatalogBootstrap.BOOTSTRAP_RECORD_SIZE),
					(theInput, recordLength, control) -> new CatalogBootstrap(
						theInput.readInt(),
						theInput.readLong(),
						theInput.readInt(),
						Instant.ofEpochMilli(theInput.readLong()).atZone(ZoneId.systemDefault()).toOffsetDateTime(),
						new FileLocation(
							theInput.readLong(),
							theInput.readInt()
						)
					)
				);
			}
		);
		Assert.isPremiseValid(
			storageRecord != null && storageRecord.payload() != null,
			"Bootstrap record is not expected to be NULL!"
		);
		return storageRecord.payload();
	}

	/**
	 * Retrieves the instance of shared WAL service for a given catalog if the catalog is in transactional mode.
	 *
	 * BEWARE: work with {@link CatalogWriteAheadLog} is not thread safe and must be synchronized!
	 *
	 * @param catalogVersion     The version of the catalog.
	 * @param catalogName        The name of the catalog.
	 * @param catalogStoragePath The path to the storage location of the catalog.
	 * @param catalogHeader      The catalog header object.
	 * @param catalogKryoPool    The Kryo pool for serializing objects.
	 * @param storageSettings     The storage options for the catalog.
	 * @return The CatalogWriteAheadLog object for the given catalog, and creates new if it doesn't exists and catalog
	 * is in transactional mode, it returns NULL if catalog is in warm-up mode
	 */
	@Nullable
	private static CatalogWriteAheadLog getCatalogWriteAheadLog(
		long catalogVersion,
		@Nonnull String catalogName,
		@Nonnull IntFunction<String> walFileNameProvider,
		@Nonnull Path catalogStoragePath,
		@Nonnull CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader,
		@Nonnull Pool<Kryo> catalogKryoPool,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler,
		@Nonnull LongConsumer historyHorizonAdvancer
	) {
		final LogFileRecordReference currentWalFileRef;
		if (catalogHeader.catalogState() == CatalogState.ALIVE && catalogHeader.walFileReference() == null) {
			// set up new empty WAL file
			currentWalFileRef = new LogFileRecordReference(walFileNameProvider);
			final Path walFilePath = catalogStoragePath.resolve(
				walFileNameProvider.apply(currentWalFileRef.fileIndex())
			);
			Assert.isPremiseValid(
				!walFilePath.toFile().exists(),
				() -> new UnexpectedIOException(
					"WAL file `" + walFilePath + "` is not expected to exist at this point, but it does!",
					"WAL file is not expected to exist at this point, but it does!"
				)
			);
		} else {
			// same rebase as the constructors perform: a header's own provider names files after the catalog
			// name the header stores, which stopped tracking the folder's file prefix when rename became a
			// pointer swap. Doing it here too covers every caller, including any added later.
			currentWalFileRef = catalogHeader.walFileReference() == null ?
				null :
				new LogFileRecordReference(walFileNameProvider, catalogHeader.walFileReference());
		}
		return ofNullable(currentWalFileRef)
			.map(
				walFileReference -> new CatalogWriteAheadLog(
					catalogVersion, catalogName,
					currentWalFileRef,
					catalogStoragePath, catalogKryoPool,
					storageSettings, scheduler,
					historyHorizonAdvancer
				)
			)
			.orElse(null);
	}

	/**
	 * Reports changes in historical records kept.
	 *
	 * @param catalogName            name of the catalog
	 * @param oldestHistoricalRecord oldest historical record
	 */
	private static void reportOldestHistoricalRecord(
		@Nonnull String catalogName,
		@Nullable OffsetDateTime oldestHistoricalRecord
	) {
		new OffsetIndexHistoryKeptEvent(
			catalogName,
			FileType.CATALOG,
			catalogName,
			oldestHistoricalRecord
		).commit();
	}

	/**
	 * Returns current date and time in epoch milliseconds. Package-visible so that
	 * {@link DefaultEntityCollectionPersistenceService} can share the same test-overridable clock ({@link #CURRENT_TIME_MILLIS})
	 * for its own compaction-interval gate.
	 *
	 * @return current date and time in epoch milliseconds
	 */
	static long getNowEpochMillis() {
		return CURRENT_TIME_MILLIS.get().getAsLong();
	}

	/**
	 * Tells whether at least {@code minCompactionIntervalMillis} have elapsed since {@code lastCompactionAtMillis}.
	 * A {@code minCompactionIntervalMillis} of `0` (the backward-compatible default) always returns `true`, i.e.
	 * the gate is disabled and imposes no minimum interval.
	 *
	 * @param nowMillis                   current wall-clock time in epoch milliseconds
	 * @param lastCompactionAtMillis      wall-clock time of the file's last compaction, in epoch milliseconds
	 * @param minCompactionIntervalMillis configured minimal interval between compactions, in milliseconds
	 * @return `true` if the minimal interval has elapsed (or is disabled)
	 */
	static boolean isCompactionIntervalElapsed(
		long nowMillis,
		long lastCompactionAtMillis,
		long minCompactionIntervalMillis
	) {
		return (nowMillis - lastCompactionAtMillis) >= minCompactionIntervalMillis;
	}

	/**
	 * Counts how many of the registered catalog persistence services became unreachable once the retained history
	 * starts at the version whose insertion position is passed in.
	 *
	 * The service that **serves** the floor must survive: {@link #getStoragePartPersistenceService(long)} resolves
	 * a version to the closest registered version at or below it, so a service registered at {@code v <= floor} still
	 * serves everything from the floor upwards. That makes the count differ between the two branches:
	 *
	 * - **exact hit** - the insertion position is that version's own index, so all the services below it are
	 *   obsolete and the one at the position itself keeps serving;
	 * - **no hit** - the insertion position counts the versions strictly lower than the floor, and the last of them
	 *   (index `position - 1`) is the one still serving the floor, so one fewer is obsolete.
	 *
	 * Gating the cleanup on an exact hit - which is what this did before it was extracted - made it practically
	 * unreachable: the floor arrives from WAL retention as `lastVersionInFile + 1` and coincides with a version at
	 * which a compaction registered a service only by accident. Every service left behind keeps read handles open
	 * on a data file that the following purge is about to delete.
	 *
	 * @param position insertion position of the history floor within the registered service versions
	 * @return number of obsolete services, counted from the oldest
	 */
	static int countObsoletePersistenceServices(@Nonnull InsertionPosition position) {
		return position.alreadyPresent() ?
			position.position() : Math.max(0, position.position() - 1);
	}

	/**
	 * Decides whether a data file should be compacted now. This is the single decision function shared by both
	 * compaction trigger sites - entity-collection flush and catalog-file bootstrap - so the two cannot drift into
	 * disagreeing about when a file is worth rewriting.
	 *
	 * The file is compacted when it exceeds `fileSizeCompactionThresholdBytes` (`fileBigEnough`) AND either:
	 * (a) its active record share has fallen below `maxWasteActiveShare` - a hard override that forces compaction
	 *     immediately, regardless of the minimal interval, or
	 * (b) its active record share is below `minimalActiveRecordShare` (worthwhile to compact) AND the minimal
	 *     compaction interval has elapsed.
	 *
	 * With the backward-compatible defaults (`minCompactionIntervalMilliseconds = 0`, `maxWasteActiveShare =
	 * minimalActiveRecordShare`), `intervalElapsed` is always `true` and branch (a) subsumes branch (b), so this
	 * collapses to the original {@code fileBigEnough && activeRecordShare < minimalActiveRecordShare} condition.
	 *
	 * @param fileBigEnough             `true` when the file size exceeds `fileSizeCompactionThresholdBytes`
	 * @param activeRecordShare         the file's current active (non-wasted) record share
	 * @param minimalActiveRecordShare  the "worthwhile waste" threshold (`A`)
	 * @param maxWasteActiveShare       the hard override threshold - compaction is forced below this share
	 * @param minCompactionIntervalElapsed `true` when at least `minCompactionIntervalMilliseconds` have elapsed since
	 *                                      the file's last compaction (see {@link #isCompactionIntervalElapsed})
	 * @return `true` if the file should be compacted now
	 */
	static boolean shouldCompact(
		boolean fileBigEnough,
		double activeRecordShare,
		double minimalActiveRecordShare,
		double maxWasteActiveShare,
		boolean minCompactionIntervalElapsed
	) {
		return fileBigEnough && (
			activeRecordShare < maxWasteActiveShare ||
				(activeRecordShare < minimalActiveRecordShare && minCompactionIntervalElapsed)
		);
	}

	/**
	 * Reports whether {@link #shouldCompact} holds now and when it is projected to hold for a data store.
	 * These are the compaction answers used by
	 * {@link io.evitadb.api.statistics.CatalogStatisticsComponent#FRAGMENTATION}.
	 *
	 * **This is the only place the predicate is evaluated outside the trigger itself**, and it evaluates the same
	 * function against the same inputs the trigger uses at flush time: the file length the offset index writes to, the
	 * active record share derived from it, and the store's own last-compaction timestamp. Re-deriving any of that in
	 * the engine would produce a second, silently diverging notion of "due for compaction".
	 *
	 * **How the projection is derived.** Two rates drive it, and conflating them is the classic error here: the file
	 * lengthens by the bytes a flush *appends* (`g`), while the share erodes by the bytes it *strands* (`w`). A removal
	 * strands and appends nothing; a record replaced by a larger one appends more than it strands. So after `t`
	 * seconds the file holds `F + g·t` bytes of which `L + (g − w)·t` are live, an active share of
	 * `(L + (g − w)·t) / (F + g·t)`. Setting that equal to a threshold `s` gives `t = (s·F − L) / (g·(1 − s) − w)`.
	 * When `g = w` - a workload rewriting records at their own size - this reduces to `t = (L/s − F) / w`, which is
	 * the single-rate formula this used to be, so the familiar case is unchanged.
	 *
	 * A non-negative denominator means live bytes are being added at least as fast as the share erodes: that threshold
	 * is never reached and no date is produced for it. Two thresholds can fire: `maxWasteActiveShare` unconditionally,
	 * and `minimalActiveRecordShare` - which is crossed earlier, being the higher share - only once the minimum
	 * interval has elapsed. The answer is the earlier of the two, pushed out to whenever the file also grows past
	 * `fileSizeCompactionThresholdBytes`, because no share crossing triggers anything below that size - and a file
	 * that is not lengthening at all never gets there, however much of it is being wasted.
	 *
	 * A rate of zero yields no projection at all rather than a distant one: nothing is being stranded, so no crossing
	 * follows, and a rendered date would read as a commitment the engine never made.
	 *
	 * @param offsetIndex            the data store to forecast
	 * @param measuredFileSize       length of that store's file as a caller holding a directory listing already
	 *                               measured it, or `null` to read it from the store - see below
	 * @param storageSettings        the configured compaction thresholds
	 * @param lastCompactionAtMillis wall-clock time of this store's last compaction, in epoch milliseconds
	 * @param nowMillis              current wall-clock time in epoch milliseconds
	 * @return the forecast for this one data store
	 */
	@Nonnull
	static CompactionForecast forecastCompaction(
		@Nonnull OffsetIndex offsetIndex,
		@Nullable Long measuredFileSize,
		@Nonnull StorageSettings storageSettings,
		long lastCompactionAtMillis,
		long nowMillis
	) {
		// a caller that has just listed the directory passes the length it read there, so the fragmentation report
		// cannot classify a file's bytes at one length and judge its eligibility at another - see
		// `CatalogFragmentationSnapshot`. Passing nothing is not a lesser answer: `OffsetIndex#getFileSize` resolves
		// to `File#length()` on the same path for every data store, so the two agree by construction and a caller
		// with no listing to share (one collection asked about itself) simply reads it here
		final long fileSize = measuredFileSize == null ? offsetIndex.getFileSize() : measuredFileSize;
		final double activeRecordShare = offsetIndex.getActiveRecordShare(fileSize);
		final boolean eligibleNow = shouldCompact(
			fileSize > storageSettings.fileSizeCompactionThresholdBytes(),
			activeRecordShare,
			storageSettings.minimalActiveRecordShare(),
			storageSettings.maxWasteActiveShare(),
			isCompactionIntervalElapsed(
				nowMillis, lastCompactionAtMillis, storageSettings.minCompactionIntervalMilliseconds()
			)
		);
		final WasteAccumulation wasteAccumulation = offsetIndex.getWasteAccumulation();
		final double rate = wasteAccumulation.effectiveRateBytesPerSecond(nowMillis);
		// the file lengthens at its own rate, which is not the waste rate - the projection needs both, while the
		// reported figure stays the waste rate, because waste is what compaction reclaims
		final double growthRate = wasteAccumulation.effectiveGrowthRateBytesPerSecond(nowMillis);
		return new CompactionForecast(
			eligibleNow,
			wasteAccumulation.wasteBytesGenerated(),
			rate,
			eligibleNow ?
				null :
				projectCompactionTime(
					offsetIndex.getTotalActiveSize(), fileSize, rate, growthRate,
					storageSettings, lastCompactionAtMillis, nowMillis
				)
		);
	}

	/**
	 * Extrapolates when a data store will satisfy the compaction predicate - see {@link #forecastCompaction} for the
	 * derivation of the arithmetic and for why an absent answer is the honest one.
	 *
	 * @param liveBytes                bytes of active records the store holds
	 * @param fileSize                 current length of the data file
	 * @param wasteRateBytesPerSecond  rate at which waste is being stranded in it
	 * @param growthRateBytesPerSecond rate at which the file itself is lengthening, which is a different quantity -
	 *                                 see above
	 * @param storageSettings          the configured compaction thresholds
	 * @param lastCompactionAtMillis   wall-clock time of this store's last compaction, in epoch milliseconds
	 * @param nowMillis                current wall-clock time in epoch milliseconds
	 * Package-visible so that `CompactionCadenceGateTest` can pin the arithmetic directly, exactly as it does for
	 * {@link #shouldCompact} and {@link #isCompactionIntervalElapsed}. Every interesting case here is about a
	 * threshold being approached over time, which a functional test cannot reach without waiting for it.
	 *
	 * @return the projected crossing, or null when none follows from the given rates
	 */
	@Nullable
	static OffsetDateTime projectCompactionTime(
		long liveBytes,
		long fileSize,
		double wasteRateBytesPerSecond,
		double growthRateBytesPerSecond,
		@Nonnull StorageSettings storageSettings,
		long lastCompactionAtMillis,
		long nowMillis
	) {
		// nothing being stranded means nothing to reclaim, whatever the file is doing in length
		if (wasteRateBytesPerSecond <= 0.0d || liveBytes <= 0L) {
			return null;
		}
		// the hard override fires whenever the share is crossed; the softer threshold only once the cadence gate opens
		final double hardOverrideMillis = millisUntilShareFallsBelow(
			liveBytes, fileSize, wasteRateBytesPerSecond, growthRateBytesPerSecond,
			storageSettings.maxWasteActiveShare()
		);
		final double gateOpensInMillis = Math.max(
			0.0d, (double) (lastCompactionAtMillis + storageSettings.minCompactionIntervalMilliseconds() - nowMillis)
		);
		final double gatedMillis = Math.max(
			millisUntilShareFallsBelow(
				liveBytes, fileSize, wasteRateBytesPerSecond, growthRateBytesPerSecond,
				storageSettings.minimalActiveRecordShare()
			),
			gateOpensInMillis
		);
		final double crossingMillis = Math.min(hardOverrideMillis, gatedMillis);
		// nothing triggers while the file is below the size threshold, however wasteful it is - and a file that is
		// not lengthening never reaches it, which is a real outcome of a delete-only workload rather than an edge case
		final double bigEnoughInMillis;
		if (fileSize > storageSettings.fileSizeCompactionThresholdBytes()) {
			bigEnoughInMillis = 0.0d;
		} else if (growthRateBytesPerSecond <= 0.0d) {
			bigEnoughInMillis = Double.POSITIVE_INFINITY;
		} else {
			bigEnoughInMillis = (double) (storageSettings.fileSizeCompactionThresholdBytes() - fileSize)
				* 1000.0d / growthRateBytesPerSecond;
		}
		final double millisFromNow = Math.max(crossingMillis, bigEnoughInMillis);
		if (!Double.isFinite(millisFromNow) || millisFromNow > MAX_PROJECTED_COMPACTION_HORIZON_MILLIS) {
			// past this horizon the extrapolation says more about the arithmetic than about the catalog
			return null;
		}
		return Instant.ofEpochMilli(nowMillis + (long) millisFromNow)
			.atZone(ZoneId.systemDefault())
			.toOffsetDateTime();
	}

	/**
	 * Returns how many milliseconds it takes for the active record share to fall below the given threshold, given a
	 * file lengthening at `growthRateBytesPerSecond` and stranding `wasteRateBytesPerSecond` of that as waste.
	 *
	 * Live bytes are *not* held constant: they move at the difference of the two rates, which is what makes a
	 * delete-only store - lengthening by nothing while shedding live bytes - reach the threshold rather than never.
	 * See {@link #forecastCompaction} for the derivation and for why the single-rate form was wrong.
	 *
	 * @param liveBytes                bytes of active records the store holds
	 * @param fileSize                 current length of the data file
	 * @param wasteRateBytesPerSecond  rate at which waste is being stranded in it
	 * @param growthRateBytesPerSecond rate at which the file is lengthening
	 * @param targetShare              the share to fall below
	 * @return milliseconds until the crossing, `0` when it has already happened, positive infinity when the threshold
	 * is `0` or below, or when live bytes accrue fast enough that the share never reaches it
	 */
	private static double millisUntilShareFallsBelow(
		long liveBytes,
		long fileSize,
		double wasteRateBytesPerSecond,
		double growthRateBytesPerSecond,
		double targetShare
	) {
		if (targetShare <= 0.0d) {
			return Double.POSITIVE_INFINITY;
		}
		// share(t) = (L + (g - w)·t) / (F + g·t) = s  =>  t = (s·F - L) / (g·(1 - s) - w)
		final double denominator = growthRateBytesPerSecond * (1.0d - targetShare) - wasteRateBytesPerSecond;
		if (denominator >= 0.0d) {
			// live bytes are being added at least as fast as the share erodes - this threshold is never crossed
			return Double.POSITIVE_INFINITY;
		}
		final double numerator = targetShare * (double) fileSize - (double) liveBytes;
		return Math.max(0.0d, numerator / denominator * 1000.0d);
	}

	/**
	 * Reads the latest complete record from the bootstrap file named by the folder's storage prefix.
	 *
	 * @param storagePrefix            the prefix discovered in the catalog folder
	 * @param catalogStoragePath       the catalog folder
	 * @param bootstrapStorageSettings the settings for reading bootstrap records
	 * @return the latest complete bootstrap record
	 * @throws CorruptedRecordException if the bootstrap record cannot be verified
	 * @throws BootstrapFileNotFound    if the catalog has no bootstrap file
	 */
	@Nonnull
	private static CatalogBootstrap getLastCatalogBootstrap(
		@Nonnull String storagePrefix,
		@Nonnull Path catalogStoragePath,
		@Nonnull StorageSettings bootstrapStorageSettings
	) {
		final Path bootstrapFilePath = catalogStoragePath.resolve(getCatalogBootstrapFileName(storagePrefix));
		final File bootstrapFile = bootstrapFilePath.toFile();
		if (bootstrapFile.exists()) {
			final long lastMeaningfulPosition = CatalogBootstrap.getLastMeaningfulPosition(bootstrapFile.length());
			try {
				return deserializeCatalogBootstrapRecord(
					bootstrapStorageSettings, bootstrapFilePath, lastMeaningfulPosition
				);
			} catch (CorruptedRecordException ex) {
				throw new CorruptedRecordException(
					ex.getMessage() + " The file may also be a bootstrap written by evitaDB older than 2025.4, " +
						"which this version no longer reads. " + CATALOG_REBUILD_ADVICE,
					ex
				);
			}
		} else {
			// Every path that reaches here is *loading* a catalog that is supposed to exist, and none of them can
			// legitimately meet a folder with no bootstrap file: a registered catalog has committed at least its
			// schema, a restore has unpacked its archive, and `replaceWith` wrote a record into this very folder
			// moments earlier. Creating a catalog does not come through here at all - `createNew` builds its own
			// starting record inline - so there is no "brand-new catalog" case to serve.
			//
			// Inventing `CatalogBootstrap(0, 0, now, null)` here used to be that service, and it is why this
			// failed the way it did: a null `fileLocation` makes the storage part service fabricate a header with
			// a freshly minted random catalog id, so the load proceeds on an identity invented for data that does
			// not exist and dies much later, at the schema read, reporting that the user's data are corrupted.
			//
			// `holdsNoCatalogData` therefore chooses the *message*, never whether to throw - an interrupted
			// create/restore/duplicate leaves a folder wearing only its markers, which is worth saying out loud
			// rather than reporting as missing data.
			throw new BootstrapFileNotFound(
				catalogStoragePath, bootstrapFile, holdsNoCatalogData(catalogStoragePath.toFile())
			);
		}
	}

	/**
	 * Tells whether a catalog folder holds no catalog data yet.
	 *
	 * Deliberately *not* the same question as "has no directory entries". Allocation creates a folder and marks
	 * it {@link CatalogPersistenceService#PROVISIONAL_FLAG} in the same breath, so that a crash between the two
	 * cannot leave a directory nothing on disk explains. Every check that wants to know "has anything been
	 * written here" therefore has to look past that marker — counting it would make a folder report itself
	 * occupied from the instant it existed, which is the opposite of what it is for.
	 *
	 * {@link CatalogPersistenceService#CATALOG_NAME_FLAG} is excluded for the same reason: it is a label evitaDB
	 * writes about the folder, not content anybody stored in it. **Every marker this project writes belongs in
	 * this filter** — one that is missed reads as data and silently turns a fresh folder into an occupied one.
	 *
	 * @param folder folder to inspect; need not exist
	 * @return true when the folder holds nothing but, at most, evitaDB's own markers
	 */
	private static boolean holdsNoCatalogData(@Nonnull File folder) {
		final String[] entries = folder.list(
			(dir, name) -> !CatalogPersistenceService.PROVISIONAL_FLAG.equals(name)
				&& !CatalogPersistenceService.CATALOG_NAME_FLAG.equals(name)
				&& !CatalogPersistenceService.RESTORE_FLAG.equals(name)
		);
		return entries == null || entries.length == 0;
	}

	/**
	 * Determines the prefix every file in the passed catalog folder is named with, by reading the folder itself
	 * rather than assuming it equals the catalog name.
	 *
	 * The bootstrap file is the authority: exactly one `*.boot` exists per catalog folder and its name is
	 * {@code <prefix>} + {@link CatalogPersistenceService#BOOT_FILE_SUFFIX}. Discovering the prefix here — inside the
	 * storage layer — is deliberate: the engine binds catalogs to opaque folder tokens and must not learn how files
	 * inside a folder are named (see `CatalogFolderId`), so the prefix cannot be passed in from
	 * outside without re-breaching that boundary.
	 *
	 * A folder with no bootstrap file is only legitimate when nothing has been written yet, which is why an absent
	 * or empty folder falls back to the catalog name — that is a catalog being created, and its first bootstrap file
	 * will carry exactly that prefix. A folder that holds files but no bootstrap file is corruption and throws
	 * rather than silently adopting the fallback, which would bind the service to a prefix no file on disk uses.
	 *
	 * "Empty" here means *holding no catalog data*. A freshly allocated folder always carries the
	 * {@link CatalogPersistenceService#PROVISIONAL_FLAG} marker — allocation writes it before anything else, so a
	 * crash cannot leave unexplained litter — and the very first thing that happens to such a folder is this
	 * lookup. Counting our own marker as data would make every catalog creation report the folder it just
	 * allocated as corrupt.
	 *
	 * @param catalogStoragePath folder holding the catalog's files
	 * @param catalogName        name of the catalog, used as the prefix when the folder is still empty
	 * @return prefix shared by the folder's files
	 */
	@Nonnull
	private static String discoverStoragePrefix(
		@Nonnull Path catalogStoragePath,
		@Nonnull String catalogName
	) {
		final File folder = catalogStoragePath.toFile();
		if (!folder.exists()) {
			return catalogName;
		}
		final String[] bootstrapFiles = folder.list((dir, name) -> name.endsWith(BOOT_FILE_SUFFIX));
		if (bootstrapFiles == null || bootstrapFiles.length == 0) {
			Assert.isPremiseValid(
				holdsNoCatalogData(folder),
				() -> new GenericEvitaInternalError(
					"Catalog folder `" + catalogStoragePath + "` contains files but no bootstrap file - " +
						"the storage prefix of catalog `" + catalogName + "` cannot be determined!"
				)
			);
			return catalogName;
		}
		Assert.isPremiseValid(
			bootstrapFiles.length == 1,
			() -> new GenericEvitaInternalError(
				"Catalog folder `" + catalogStoragePath + "` contains " + bootstrapFiles.length +
					" bootstrap files, but exactly one is expected!"
			)
		);
		final String bootstrapFileName = bootstrapFiles[0];
		return bootstrapFileName.substring(0, bootstrapFileName.length() - BOOT_FILE_SUFFIX.length());
	}

	/**
	 * Returns the file name with renaming the files that contain original catalog name.
	 * This method is based on the logic from RestoreTask.
	 *
	 * @param fileName    the original file name
	 * @param catalogName the new catalog name
	 * @return the file name with renaming
	 */
	@Nonnull
	private static String getFileNameWithCatalogRename(
		@Nonnull String fileName,
		@Nonnull String catalogName
	) {
		if (fileName.endsWith(BOOT_FILE_SUFFIX)) {
			return CatalogPersistenceService.getCatalogBootstrapFileName(catalogName);
		} else if (fileName.endsWith(CATALOG_FILE_SUFFIX)) {
			final int catalogIndex = CatalogPersistenceService.getIndexFromCatalogFileName(fileName);
			return CatalogPersistenceService.getCatalogDataStoreFileName(catalogName, catalogIndex);
		} else if (fileName.endsWith(WAL_FILE_SUFFIX)) {
			final int walIndex = AbstractMutationLog.getIndexFromWalFileName(fileName);
			return CatalogPersistenceService.getWalFileName(catalogName, walIndex);
		} else {
			return fileName;
		}
	}

	/**
	 * Creates a new DefaultCatalogPersistenceService for an existing catalog by reading from storage.
	 * Initializes storage settings (including checksum and compression factories), reads the last bootstrap,
	 * and sets up the WAL and data storage infrastructure.
	 *
	 * @param catalogName        the name of the catalog to load
	 * @param catalogFolderId   token identifying the folder the catalog's files live in
	 * @param storageOptions     storage configuration including checksum and compression settings
	 * @param transactionOptions transaction configuration for memory buffers and WAL settings
	 * @param scheduler          scheduler for background tasks
	 * @param exportService      service for exporting catalog data
	 */
	public DefaultCatalogPersistenceService(
		@Nonnull String catalogName,
		@Nonnull CatalogFolderId catalogFolderId,
		@Nonnull StorageOptions storageOptions,
		@Nonnull TransactionOptions transactionOptions,
		@Nonnull Scheduler scheduler,
		@Nonnull ExportService exportService
	) {
		this.storageSettings = new StorageSettings(storageOptions, transactionOptions);
		this.bootstrapStorageSettings = this.storageSettings.modifyForBootstrapFile();
		this.scheduler = scheduler;
		this.checkpointCoordinator = createCheckpointCoordinator(catalogName, this.storageSettings, scheduler);
		this.exportService = exportService;
		this.offHeapMemoryManager = new CatalogOffHeapMemoryManager(
			catalogName,
			transactionOptions.transactionMemoryBufferLimitSizeBytes(),
			transactionOptions.transactionMemoryRegionCount(),
			this.storageSettings
		);
		this.catalogName = catalogName;
		this.catalogStoragePath = storageOptions.storageDirectory().resolve(catalogFolderId.id());
		// the folder's own bootstrap file names the prefix - it is not derived from the catalog name any more
		final String discoveredPrefix = discoverStoragePrefix(this.catalogStoragePath, catalogName);
		this.storagePrefix = discoveredPrefix;
		this.walFileNameProvider = index -> CatalogPersistenceService.getWalFileName(discoveredPrefix, index);
		verifyDirectory(this.catalogStoragePath, true);
		this.observableOutputKeeper = new ObservableOutputKeeper(
			catalogName,
			this.storageSettings.lockTimeoutSeconds(),
			this.storageSettings.waitOnCloseSeconds(),
			scheduler
		);
		this.recordTypeRegistry = new OffsetIndexRecordTypeRegistry();
		this.obsoleteFileMaintainer = new ObsoleteFileMaintainer(
			catalogName,
			scheduler,
			this.catalogStoragePath,
			this.storageSettings.timeTravelEnabled(),
			this::fetchOldestRetainedDataFilesInfo
		);
		this.walPurgeCallback = this.obsoleteFileMaintainer.createWalPurgeCallback();
		this.timeTravelSizeGuardTask = createTimeTravelSizeGuardTask(catalogName, this.storageSettings, scheduler);
		final CatalogBootstrap initialCatalogBootstrap = new CatalogBootstrap(
			0, 0, Instant.now().atZone(ZoneId.systemDefault()).toOffsetDateTime(), null
		);
		this.bootstrapWriteHandle = new AtomicReference<>(
			createBootstrapWriteOnlyHandle(
				catalogName, this.storagePrefix, this.bootstrapStorageSettings, this.catalogStoragePath
			)
		);

		final long catalogVersion = 0L;
		this.catalogWal = null;

		final Path catalogFilePath = this.catalogStoragePath.resolve(
			getCatalogDataStoreFileName(
				this.storagePrefix, initialCatalogBootstrap.catalogFileIndex()
			)
		);

		this.catalogStoragePartPersistenceService = CollectionUtils.createConcurrentHashMap(16);
		this.catalogStoragePartPersistenceService.put(
			catalogVersion,
			CatalogOffsetIndexStoragePartPersistenceService.create(
				this.catalogName,
				catalogFilePath,
				this.storageSettings,
				initialCatalogBootstrap,
				this.recordTypeRegistry,
				this.offHeapMemoryManager,
				this.observableOutputKeeper,
				VERSIONED_KRYO_FACTORY,
				nonFlushedBlock -> this.reportNonFlushedContents(catalogName, nonFlushedBlock),
				oldestRecordTimestamp -> reportOldestHistoricalRecord(catalogName, oldestRecordTimestamp.orElse(null)),
				this.checkpointCoordinator
			)
		);
		this.catalogPersistenceServiceVersions = new long[]{catalogVersion};
		this.warmUpVersionCardinality = 1;

		if (initialCatalogBootstrap.fileLocation() == null) {
			this.bootstrapUsed = recordBootstrap(catalogVersion, 0, null);
		} else {
			this.bootstrapUsed = initialCatalogBootstrap;
		}

		this.entityCollectionPersistenceServices = CollectionUtils.createConcurrentHashMap(16);
	}

	/**
	 * Opens the catalog on disk strictly long enough to run any outstanding storage-protocol upgrade, then closes all
	 * handles. This is the work-phase entry point used by the engine-level `UpgradeCatalogFormatMutationOperator`.
	 * Normal callers must never use it.
	 *
	 * The method constructs a {@link UnusableCatalog} stub as the nominal {@link CatalogContract}
	 * passed to the load ctor — the ctor's only use of that instance is to satisfy
	 * `reconcileStoredCatalogIdentity`, which never dereferences anything beyond `getName` unless the stored
	 * name actually differs. The `allowInlineV4ToV5Upgrade = true` flag unlocks the inline v4→v5 migration
	 * inside `verifyAndUpgradeStorageFormat` that would otherwise throw
	 * {@link CatalogRequiresUpgradeException}.
	 *
	 * @param catalogName        the catalog to upgrade
	 * @param catalogFolderId    token identifying the folder the catalog data resides in
	 * @param storageOptions     storage configuration options
	 * @param transactionOptions transaction configuration options
	 * @param scheduler          scheduler for background tasks
	 * @param exportService      service for creating the pre-migration backup archive
	 */
	public static void runStorageProtocolUpgrade(
		@Nonnull String catalogName,
		@Nonnull CatalogFolderId catalogFolderId,
		@Nonnull StorageOptions storageOptions,
		@Nonnull TransactionOptions transactionOptions,
		@Nonnull Scheduler scheduler,
		@Nonnull ExportService exportService
	) {
		final CatalogContract upgradeStub = new UnusableCatalog(
			catalogName,
			CatalogState.OUT_OF_DATE,
			catalogFolderId,
			storageOptions.storageDirectory(),
			CatalogFolderOperations.unsupported(
				"Upgrade stub for catalog `" + catalogName + "` must not perform folder operations — " +
					"it exists only for the duration of runStorageProtocolUpgrade."
			),
			(cn, folderId, root) -> new IllegalStateException(
				"Upgrade stub for catalog `" + cn + "` should not be queried — " +
					"only used internally by runStorageProtocolUpgrade."
			)
		);
		try (DefaultCatalogPersistenceService svc = new DefaultCatalogPersistenceService(
			upgradeStub, catalogName, catalogFolderId, storageOptions, transactionOptions,
			scheduler, exportService, true
		)) {
			// ctor already ran the v4→v5 migration inline — try-with-resources releases handles.
			// The body deliberately has no content; the work is a side effect of construction.
			Assert.isPremiseValid(
				svc.bootstrapUsed.storageProtocolVersion() == STORAGE_PROTOCOL_VERSION,
				"Upgrade for catalog `" + catalogName + "` completed but bootstrap still reports " +
					"storage protocol version " + svc.bootstrapUsed.storageProtocolVersion() +
					" (expected " + STORAGE_PROTOCOL_VERSION + ")."
			);
		}
	}

	/**
	 * Creates a new DefaultCatalogPersistenceService for a new or existing catalog with an in-memory instance.
	 * Initializes storage settings (including checksum and compression factories), persists the catalog schema,
	 * and sets up the WAL and data storage infrastructure.
	 *
	 * Delegates to the seven-arg overload with {@code allowInlineV4ToV5Upgrade = false} — the normal load path,
	 * which throws {@link CatalogRequiresUpgradeException} on a v4 catalog so the engine can drive the upgrade
	 * through the WAL-backed mutation flow.
	 *
	 * @param catalogInstance    the catalog instance to persist
	 * @param catalogName        the name of the catalog
	 * @param catalogFolderId   token identifying the folder the catalog's files live in
	 * @param storageOptions     storage configuration including checksum and compression settings
	 * @param transactionOptions transaction configuration for memory buffers and WAL settings
	 * @param scheduler          scheduler for background tasks
	 * @param exportService      service for exporting catalog data
	 */
	public DefaultCatalogPersistenceService(
		@Nonnull CatalogContract catalogInstance,
		@Nonnull String catalogName,
		@Nonnull CatalogFolderId catalogFolderId,
		@Nonnull StorageOptions storageOptions,
		@Nonnull TransactionOptions transactionOptions,
		@Nonnull Scheduler scheduler,
		@Nonnull ExportService exportService
	) {
		this(
			catalogInstance, catalogName, catalogFolderId, storageOptions, transactionOptions,
			scheduler, exportService, false
		);
	}

	/**
	 * Full-control ctor that additionally lets the caller opt into an inline v4→v5 storage-protocol
	 * upgrade. Used exclusively by {@link #runStorageProtocolUpgrade} (invoked by the engine-level
	 * upgrade mutation operator). All other loads must use the shorter overload and get the
	 * "throw {@link CatalogRequiresUpgradeException}" behavior.
	 *
	 * The flag name is deliberately verbose to distinguish this **inline** (same-thread, inside the
	 * load ctor) upgrade path from the **out-of-band** upgrade driven by
	 * {@link io.evitadb.api.requestResponse.schema.mutation.engine.UpgradeCatalogFormatMutation}
	 * through the engine WAL — both are "v4→v5 upgrades" but they execute in very different contexts.
	 *
	 * @param catalogInstance          the catalog instance to persist
	 * @param catalogName              the name of the catalog
	 * @param catalogFolderId         token identifying the folder the catalog's files live in
	 * @param storageOptions           storage configuration including checksum and compression settings
	 * @param transactionOptions       transaction configuration for memory buffers and WAL settings
	 * @param scheduler                scheduler for background tasks
	 * @param exportService            service for exporting catalog data
	 * @param allowInlineV4ToV5Upgrade when {@code true} the v4→v5 WAL rewrite runs inline during
	 *                                 load; when {@code false} a v4 catalog triggers
	 *                                 {@link CatalogRequiresUpgradeException}
	 * @throws UnexpectedIOException when the catalog files cannot be read, or the header and bootstrap record that
	 *                               adapt the stored identity to this catalog cannot be written
	 * @throws CatalogRequiresUpgradeException when the catalog is stored in protocol version 4 and
	 *                                         {@code allowInlineV4ToV5Upgrade} is false
	 * @throws StoredProtocolVersionNotSupportedException when the bootstrap record names a storage protocol version
	 *                                                    other than the one this build writes
	 */
	public DefaultCatalogPersistenceService(
		@Nonnull CatalogContract catalogInstance,
		@Nonnull String catalogName,
		@Nonnull CatalogFolderId catalogFolderId,
		@Nonnull StorageOptions storageOptions,
		@Nonnull TransactionOptions transactionOptions,
		@Nonnull Scheduler scheduler,
		@Nonnull ExportService exportService,
		boolean allowInlineV4ToV5Upgrade
	) {
		this.storageSettings = new StorageSettings(storageOptions, transactionOptions);
		this.bootstrapStorageSettings = this.storageSettings.modifyForBootstrapFile();
		this.scheduler = scheduler;
		this.checkpointCoordinator = createCheckpointCoordinator(catalogName, this.storageSettings, scheduler);
		this.exportService = exportService;
		this.offHeapMemoryManager = new CatalogOffHeapMemoryManager(
			catalogName,
			this.storageSettings.transactionMemoryBufferLimitSizeBytes(),
			this.storageSettings.transactionMemoryRegionCount(),
			this.storageSettings
		);
		this.catalogName = catalogName;
		this.catalogStoragePath = storageOptions.storageDirectory().resolve(catalogFolderId.id());
		// the folder's own bootstrap file names the prefix - it is not derived from the catalog name any more
		final String discoveredPrefix = discoverStoragePrefix(this.catalogStoragePath, catalogName);
		this.storagePrefix = discoveredPrefix;
		this.walFileNameProvider = index -> CatalogPersistenceService.getWalFileName(discoveredPrefix, index);
		this.observableOutputKeeper = new ObservableOutputKeeper(
			catalogName,
			this.storageSettings.lockTimeoutSeconds(),
			this.storageSettings.waitOnCloseSeconds(),
			scheduler
		);
		this.recordTypeRegistry = new OffsetIndexRecordTypeRegistry();
		this.obsoleteFileMaintainer = new ObsoleteFileMaintainer(
			catalogName,
			scheduler,
			this.catalogStoragePath,
			this.storageSettings.timeTravelEnabled(),
			this::fetchOldestRetainedDataFilesInfo
		);
		this.walPurgeCallback = this.obsoleteFileMaintainer.createWalPurgeCallback();
		this.timeTravelSizeGuardTask = createTimeTravelSizeGuardTask(catalogName, this.storageSettings, scheduler);
		// A failed load can be retried, so keep ownership of opened resources until every load step succeeds.
		try {
			verifyDirectory(this.catalogStoragePath, false);
			// The bootstrap file is named after the folder's storage prefix, NOT after the directory. The two are the
			// same string only for as long as a folder is named after its catalog, which stopped being guaranteed
			// once catalogs became bound to opaque folder tokens - a folder that outlives a rename keeps its
			// old name. Deriving the prefix from the directory sends the lookup after a `<folder>.boot` that does not
			// exist, which surfaces far downstream as "no schema found, the data are probably corrupted".
			this.bootstrapUsed = getLastCatalogBootstrap(
				this.storagePrefix, this.catalogStoragePath, this.bootstrapStorageSettings
			);
			this.bootstrapWriteHandle = new AtomicReference<>(
				createBootstrapWriteOnlyHandle(
					catalogName, this.storagePrefix, this.bootstrapStorageSettings, this.catalogStoragePath
				)
			);

			final long catalogVersion = this.bootstrapUsed.catalogVersion();
			final Path catalogFilePath = this.catalogStoragePath.resolve(
				getCatalogDataStoreFileName(this.storagePrefix, this.bootstrapUsed.catalogFileIndex())
			);

			this.catalogStoragePartPersistenceService = CollectionUtils.createConcurrentHashMap(16);
			final CatalogOffsetIndexStoragePartPersistenceService catalogStoragePartPersistenceService =
				verifyAndUpgradeStorageFormat(
					() -> CatalogOffsetIndexStoragePartPersistenceService.create(
						this.catalogName,
						catalogFilePath,
						this.storageSettings,
						this.bootstrapUsed,
						this.recordTypeRegistry,
						this.offHeapMemoryManager,
						this.observableOutputKeeper,
						VERSIONED_KRYO_FACTORY,
						nonFlushedBlock -> this.reportNonFlushedContents(catalogName, nonFlushedBlock),
						oldestRecordTimestamp ->
							reportOldestHistoricalRecord(catalogName, oldestRecordTimestamp.orElse(null)),
						this.checkpointCoordinator
					),
					this.bootstrapUsed.catalogVersion(),
					allowInlineV4ToV5Upgrade
				);
			this.catalogStoragePartPersistenceService.put(catalogVersion, catalogStoragePartPersistenceService);
			if (this.bootstrapUsed.storageProtocolVersion() != STORAGE_PROTOCOL_VERSION) {
				throw new StoredProtocolVersionNotSupportedException(
					this.bootstrapUsed.storageProtocolVersion(), STORAGE_PROTOCOL_VERSION
				);
			}

			this.catalogPersistenceServiceVersions = new long[]{catalogVersion};
			this.warmUpVersionCardinality = catalogVersion == 0 ? 1 : 0;
			final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader =
				catalogStoragePartPersistenceService.getCatalogHeader(catalogVersion);
			this.entityCollectionPersistenceServices = CollectionUtils.createConcurrentHashMap(
				catalogHeader.getEntityTypeFileIndexes().size()
			);

			// The reference is ALWAYS rebased onto the provider built from the discovered storage prefix. A header's
			// own provider is fabricated by `CatalogHeaderSerializer` from the catalog name it stored, and
			// that name and the folder's file prefix now diverge permanently: `replaceWith` writes the new name
			// into the header and deliberately leaves the files where they are. Trusting the header's provider
			// therefore addresses `<newName>_N.wal`, a file that does not exist - the WAL of every renamed catalog
			// that had committed a transaction would be silently abandoned and a fresh empty one created beside it.
			final LogFileRecordReference logFileRecordReference = catalogHeader.walFileReference() == null ?
				new LogFileRecordReference(this.walFileNameProvider) :
				new LogFileRecordReference(this.walFileNameProvider, catalogHeader.walFileReference());

			final File restoreFlagFile = this.catalogStoragePath.resolve(CatalogPersistenceService.RESTORE_FLAG)
				.toFile();
			// The name is reconciled unconditionally, in the direction the engine state dictates. That authority
			// flip is the change here: the name being loaded under no longer comes from the folder, so a
			// header naming a different catalog stopped being evidence of a mistake and became the ordinary trace of
			// a rename or replace whose post-commit header rewrite did not land. Refusing the load would turn a
			// recoverable lag into a catalog reported CORRUPTED; adapting makes the folder agree with the one
			// durable fact there is.
			//
			// The restore flag rides along as a *separate* question - it marks a folder whose bytes were copied from
			// another catalog, which is the one case that must not inherit the source's identity.
			final boolean restoreFlagExists = restoreFlagFile.exists();
			reconcileStoredCatalogIdentity(
				catalogInstance, catalogVersion, catalogStoragePartPersistenceService, this.bootstrapUsed,
				restoreFlagExists
			);
			if (restoreFlagExists) {
				// the flag still carries its second meaning - "this folder arrived from outside, regenerate the
				// naming variants" - which is why it is read here and deleted only once the reconcile has run
				Assert.isPremiseValid(
					restoreFlagFile.delete(),
					() -> new UnexpectedIOException(
						"Unable to delete restore flag file `" + restoreFlagFile.getAbsolutePath() + "`!",
						"Unable to delete restore flag file!"
					)
				);
			}

			// no restore-flag special case: the rebase above already covers it, and the restore direction (files
			// renamed, header lagging) is the mirror of the rename direction (header rewritten, files staying)
			this.catalogWal = createWalIfAnyWalFilePresent(
				catalogVersion, catalogName,
				logFileRecordReference,
				this.storageSettings, scheduler,
				this::advanceHistoryHorizon,
				this.catalogStoragePath, this.walKryoPool
			);

			// the limit may have been lowered while this catalog was down, and nothing else would notice until the next
			// compaction - which on an idle catalog may never come
			scheduleTimeTravelSizeGuard();
			// submitted rather than run inline: what it drives is a bootstrap trim followed by a sweep of the catalog
			// folder, and reclaiming disk nobody is waiting for has no business lengthening the open of a catalog
			// somebody is. Nothing later depends on it having run - every other driver re-derives its own horizon
			this.scheduler.submit(this::reconcileHistoryHorizonWithWal);
		} catch (Throwable failure) {
			closeOnConstructorFailure();
			throw failure;
		}
	}

	/**
	 * Opens the catalog in the same folder under a new name, right after {@link #replaceWith} has relabelled it.
	 *
	 * Nothing is renamed on disk, so this service inherits the storage prefix, the settings and the scheduler of the
	 * service it replaces - and the folder sync that service may still owe ({@link #catalogFolderSyncOwed}).
	 *
	 * @param catalogName        the new name of the catalog
	 * @param catalogStoragePath the folder the catalog's files live in, the same one the former service used
	 * @param formerService      the service the relabel replaces, already closed
	 */
	private DefaultCatalogPersistenceService(
		@Nonnull String catalogName,
		@Nonnull Path catalogStoragePath,
		@Nonnull DefaultCatalogPersistenceService formerService
	) {
		this.storageSettings = formerService.storageSettings;
		this.bootstrapStorageSettings = formerService.bootstrapStorageSettings;
		this.scheduler = formerService.scheduler;
		// a fresh coordinator rather than the former service's: this service writes different files, and the former
		// one still owns - and on close forces - whatever it had pending against the paths it was writing
		this.checkpointCoordinator = createCheckpointCoordinator(catalogName, this.storageSettings, this.scheduler);
		this.exportService = formerService.exportService;
		this.offHeapMemoryManager = new CatalogOffHeapMemoryManager(
			catalogName,
			this.storageSettings.transactionMemoryBufferLimitSizeBytes(),
			this.storageSettings.transactionMemoryRegionCount(),
			this.storageSettings
		);
		this.catalogName = catalogName;
		// this constructor serves `replaceWith`, which relabels a catalog without touching a single file name -
		// so the prefix is whatever the folder's files already carry, inherited rather than derived from the new
		// catalog name. Deriving it would send every read after files that do not exist, and it is precisely the
		// assumption that a folder's contents are named after its catalog that the folder decoupling removes.
		this.storagePrefix = formerService.storagePrefix;
		final String inheritedPrefix = this.storagePrefix;
		this.walFileNameProvider = index -> CatalogPersistenceService.getWalFileName(inheritedPrefix, index);
		// internal constructor - the caller is inside the storage layer and already holds a concrete
		// folder, so there is no token to resolve here
		this.catalogStoragePath = catalogStoragePath;
		this.observableOutputKeeper = new ObservableOutputKeeper(
			catalogName,
			this.storageSettings.lockTimeoutSeconds(),
			this.storageSettings.waitOnCloseSeconds(),
			this.scheduler
		);
		this.recordTypeRegistry = new OffsetIndexRecordTypeRegistry();
		this.obsoleteFileMaintainer = new ObsoleteFileMaintainer(
			catalogName,
			this.scheduler,
			this.catalogStoragePath,
			this.storageSettings.timeTravelEnabled(),
			this::fetchOldestRetainedDataFilesInfo
		);
		this.walPurgeCallback = this.obsoleteFileMaintainer.createWalPurgeCallback();
		this.timeTravelSizeGuardTask = createTimeTravelSizeGuardTask(
			catalogName, this.storageSettings, this.scheduler);
		// A folder sync the former service still owes is owed by this one too: both write the same bootstrap file
		// in the same folder, so a relabel whose rename could not be made durable leaves every file this service
		// retires exposed to that rename being undone. Read under the former service's lock, which every writer of
		// the flag held - and `replaceWith` constructs this service only after closing the former one, so no writer
		// can come after this read
		formerService.bootstrapWriteLock.lock();
		try {
			this.catalogFolderSyncOwed = formerService.catalogFolderSyncOwed;
		} finally {
			formerService.bootstrapWriteLock.unlock();
		}
		verifyDirectory(this.catalogStoragePath, false);
		// see the sibling constructor above: the bootstrap is found through the folder's storage prefix, never
		// through the directory name, which is no longer guaranteed to be the catalog's name
		this.bootstrapUsed = getLastCatalogBootstrap(
			this.storagePrefix, this.catalogStoragePath, this.bootstrapStorageSettings
		);
		this.bootstrapWriteHandle = new AtomicReference<>(
			createBootstrapWriteOnlyHandle(
				catalogName, this.storagePrefix, this.bootstrapStorageSettings, this.catalogStoragePath
			)
		);

		final long catalogVersion = this.bootstrapUsed.catalogVersion();

		final String catalogFileName = getCatalogDataStoreFileName(
			this.storagePrefix, this.bootstrapUsed.catalogFileIndex()
		);
		final Path catalogFilePath = this.catalogStoragePath.resolve(catalogFileName);

		this.catalogStoragePartPersistenceService = CollectionUtils.createConcurrentHashMap(16);
		// only a refusal or a failed migration of the storage format below, and the protocol check after it, release
		// what this constructor opened (see `closeOnConstructorFailure`); unlike the load constructor, whose guard
		// spans every step from the directory check on, no other step here is guarded
		final CatalogOffsetIndexStoragePartPersistenceService catalogStoragePartPersistenceService;
		try {
			catalogStoragePartPersistenceService = verifyAndUpgradeStorageFormat(
				() -> CatalogOffsetIndexStoragePartPersistenceService.create(
					this.catalogName,
					catalogFilePath,
					this.storageSettings,
					this.bootstrapUsed,
					this.recordTypeRegistry,
					this.offHeapMemoryManager,
					this.observableOutputKeeper,
					VERSIONED_KRYO_FACTORY,
					nonFlushedBlock -> this.reportNonFlushedContents(catalogName, nonFlushedBlock),
					oldestRecordTimestamp ->
						reportOldestHistoricalRecord(catalogName, oldestRecordTimestamp.orElse(null)),
					this.checkpointCoordinator
				),
				this.bootstrapUsed.catalogVersion(),
				false
			);
		} catch (Throwable t) {
			closeOnConstructorFailure();
			throw t;
		}

		if (this.bootstrapUsed.storageProtocolVersion() != STORAGE_PROTOCOL_VERSION) {
			closeOnConstructorFailure();
			IOUtils.closeQuietly(catalogStoragePartPersistenceService::close);
			throw new StoredProtocolVersionNotSupportedException(
				this.bootstrapUsed.storageProtocolVersion(), STORAGE_PROTOCOL_VERSION
			);
		}

		this.catalogStoragePartPersistenceService.put(
			catalogVersion,
			catalogStoragePartPersistenceService
		);
		this.catalogPersistenceServiceVersions = new long[]{catalogVersion};
		this.warmUpVersionCardinality = catalogVersion == 0 ? 1 : 0;
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader =
			catalogStoragePartPersistenceService.getCatalogHeader(catalogVersion);

		// rebased onto the discovered prefix for the reason given in the load constructor - and this is the very
		// constructor that runs immediately after `replaceWith`, so it is the first place the header's name and
		// the folder's file prefix disagree
		final LogFileRecordReference logFileRecordReference = catalogHeader.walFileReference() == null ?
			new LogFileRecordReference(this.walFileNameProvider) :
			new LogFileRecordReference(this.walFileNameProvider, catalogHeader.walFileReference());

		this.catalogWal = createWalIfAnyWalFilePresent(
			catalogVersion, catalogName, logFileRecordReference,
			this.storageSettings, this.scheduler,
			this::advanceHistoryHorizon,
			this.catalogStoragePath, this.walKryoPool
		);

		this.entityCollectionPersistenceServices = CollectionUtils.createConcurrentHashMap(
			catalogHeader.getEntityTypeFileIndexes().size()
		);

		try {
			verifyCatalogNameMatches(catalogVersion, this.catalogStoragePath, catalogStoragePartPersistenceService);
		} catch (UnexpectedCatalogContentsException ex) {
			this.close();
			throw ex;
		}

		// the limit may have been lowered while this catalog was down, and nothing else would notice until the next
		// compaction - which on an idle catalog may never come
		scheduleTimeTravelSizeGuard();
	}

	/**
	 * Publishes catalog and write-ahead log statistics.
	 */
	@Override
	public void emitObservabilityEvents() {
		// emit statistics event
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = getCatalogHeader(
			this.bootstrapUsed.catalogVersion());
		new CatalogStatisticsEvent(
			this.catalogName,
			catalogHeader.getEntityTypeFileIndexes().size(),
			FileUtils.getDirectorySize(this.catalogStoragePath),
			readFirstCatalogBootstrap()
				.map(CatalogBootstrap::timestamp)
				.orElse(null),
			computeRetainedHistoryBytes()
		).commit();
		// emit WAL events if it exists
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal != null) {
			theCatalogWal.emitObservabilityEvents();
		}
	}

	@Nonnull
	@Override
	public CatalogOffsetIndexStoragePartPersistenceService getStoragePartPersistenceService(long catalogVersion) {
		try {
			this.cpsvLock.lockInterruptibly();
			final int index = Arrays.binarySearch(this.catalogPersistenceServiceVersions, catalogVersion);
			final int lookupIndex = index >= 0 ? index : (-index - 2);
			Assert.isPremiseValid(
				lookupIndex >= 0 && lookupIndex < this.catalogPersistenceServiceVersions.length,
				() -> new GenericEvitaInternalError(
					"Catalog version " + catalogVersion + " not found in the catalog persistence service versions!")
			);
			final CatalogOffsetIndexStoragePartPersistenceService persistenceService = this.catalogStoragePartPersistenceService.get(
				this.catalogPersistenceServiceVersions[lookupIndex]
			);
			Assert.isPremiseValid(
				persistenceService != null,
				() -> new GenericEvitaInternalError(
					"Catalog persistence service not found for version " + catalogVersion + "!")
			);
			return persistenceService;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GenericEvitaInternalError(
				"Interrupted while trying to lock the catalog persistence service versions!",
				"Interrupted while trying to lock the catalog persistence service versions!",
				e
			);
		} finally {
			if (this.cpsvLock.isHeldByCurrentThread()) {
				this.cpsvLock.unlock();
			}
		}
	}

	@Override
	public long getLastCatalogVersion() {
		return this.bootstrapUsed.catalogVersion();
	}

	@Override
	public long getLastAppliedCatalogVersion() {
		// `bootstrapUsed` moves only at a checkpoint, so without a coordinator the two answers coincide; the field
		// is seeded lazily by the first storeHeader, hence the fallback for a service that has not stored one yet
		final long applied = this.lastAppliedCatalogVersion;
		return applied == 0L ? this.bootstrapUsed.catalogVersion() : applied;
	}

	@Nonnull
	@Override
	public CatalogHeader<LogFileRecordReference, CollectionFileReference> getCatalogHeader(long catalogVersion) {
		return getStoragePartPersistenceService(catalogVersion).getCatalogHeader(catalogVersion);
	}

	@Override
	public void verifyEntityType(
		@Nonnull Collection<EntityCollection> existingEntityCollections, @Nonnull String entityType)
		throws EntityTypeAlreadyPresentInCatalogSchemaException, InvalidClassifierFormatException {
		ClassifierUtils.validateClassifierFormat(ClassifierType.ENTITY, entityType);
		final Map<NamingConvention, String> nameVariants = NamingConvention.generate(entityType);
		// check the names in all naming conventions are unique in the entity schema
		existingEntityCollections
			.stream()
			.map(EntityCollection::getSchema)
			.flatMap(it -> it.getNameVariants()
				.entrySet()
				.stream()
				.filter(
					nameVariant -> nameVariant.getValue().equals(nameVariants.get(nameVariant.getKey())))
				.map(nameVariant -> new EntityNamingConventionConflict(
					it, nameVariant.getKey(),
					nameVariant.getValue()
				))
			)
			.forEach(conflict -> {
				throw new EntityTypeAlreadyPresentInCatalogSchemaException(
					this.catalogName, conflict.conflictingSchema(), entityType,
					conflict.convention(), conflict.conflictingName()
				);
			});
	}

	@Nonnull
	@Override
	public Optional<CatalogIndex> readCatalogIndex(@Nonnull Catalog catalog, @Nonnull Scope scope) {
		final long catalogVersion = catalog.getVersion();
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		final CatalogIndexStoragePart catalogIndexStoragePart = storagePartPersistenceService.getStoragePart(
			catalogVersion,
			CatalogIndexStoragePart.getStoragePartPKForScope(scope),
			CatalogIndexStoragePart.class
		);
		if (catalogIndexStoragePart == null) {
			return Optional.empty();
		} else {
			Assert.isPremiseValid(
				catalogIndexStoragePart.getCatalogIndexKey().scope() == scope,
				() -> new GenericEvitaInternalError(
					"Catalog index key scope `" + catalogIndexStoragePart.getCatalogIndexKey()
						.scope() + "` does not match the requested scope (`" + scope + "`)!")
			);
			final Set<AttributeKey> sharedAttributeUniqueIndexes = catalogIndexStoragePart.getSharedAttributeUniqueIndexes();
			final Map<AttributeKey, GlobalUniqueIndex> sharedUniqueIndexes = CollectionUtils.createHashMap(
				sharedAttributeUniqueIndexes.size());
			for (AttributeKey attributeKey : sharedAttributeUniqueIndexes) {
				final long partId = GlobalUniqueIndexStoragePart.computeUniquePartId(
					scope,
					attributeKey,
					storagePartPersistenceService.getReadOnlyKeyCompressor()
				);
				final GlobalUniqueIndexStoragePart sharedUniqueIndexStoragePart = storagePartPersistenceService.getStoragePart(
					catalogVersion, partId, GlobalUniqueIndexStoragePart.class);
				Assert.isPremiseValid(
					sharedUniqueIndexStoragePart != null,
					"Shared unique index not found for attribute `" + attributeKey + "`!"
				);
				final GlobalAttributeSchemaContract attributeSchema = catalog.getSchema().getAttribute(
					attributeKey.attributeName()).orElse(null);
				final Class<? extends Serializable> storedType = sharedUniqueIndexStoragePart.getType();
				final Class<?> plainType = storedType.isArray() ? storedType.getComponentType() : storedType;
				if (attributeSchema == null && plainType != String.class) {
					throw new EvitaInvalidUsageException(
						"Catalog index references attribute `" + attributeKey.attributeName() +
							"` but such attribute is not found in catalog schema!");
				}
				final Class<? extends Serializable> attributeType = plainType == String.class || attributeSchema == null ?
					storedType : attributeSchema.getPlainType();
				final int indexedDecimalPlaces = attributeSchema == null ? 0 : attributeSchema.getIndexedDecimalPlaces();
				final AttributeNormalizationResolver catalogResolver = catalog.getAttributeNormalizationResolver();
				final Function<Object, Serializable> rawKeyNormalizer;
				if (plainType == String.class &&
					catalogResolver instanceof BuiltWithAttributeNormalizationResolver builtWith) {
					rawKeyNormalizer = (Function) builtWith.resolve(
						null, attributeKey.attributeName(), attributeKey.locale());
				} else if (attributeSchema == null) {
					rawKeyNormalizer = FilterIndex.getNormalizer(plainType, indexedDecimalPlaces);
				} else {
					rawKeyNormalizer = catalogResolver.resolveKeyNormalizer(
						null, attributeSchema, attributeKey.locale());
				}

				final GlobalUniqueIndex globalUniqueIndex;
				if (sharedUniqueIndexStoragePart.isPaged()) {
					// PAGED: the value→tuple tree was persisted as individual leaf pages. Resolve the stream id from the
					// (scope, attributeKey) identity (registered at the first PAGED write) and read every listed leaf page
					// in ascending key order, then reassemble boundary-stable so the first post-restart commit rewrites
					// only genuinely-changed leaves.
					final int streamId = storagePartPersistenceService.getReadOnlyKeyCompressor().getId(
						new GlobalUniqueLeafStreamKey(scope, attributeKey)
					);
					final int[] orderedPageSequences = sharedUniqueIndexStoragePart.getLeafPageSequences();
					final Serializable[][] perPageValues = new Serializable[orderedPageSequences.length][];
					final long[][] perPagePayloads = new long[orderedPageSequences.length][];
					for (int i = 0; i < orderedPageSequences.length; i++) {
						final int pageSequence = orderedPageSequences[i];
						final GlobalUniqueIndexLeafPagePart leafPage = storagePartPersistenceService.getStoragePart(
							catalogVersion,
							GlobalUniqueIndexLeafPagePart.computeUniquePartId(streamId, pageSequence),
							GlobalUniqueIndexLeafPagePart.class
						);
						Assert.isPremiseValid(
							leafPage != null,
							"Global unique index leaf page " + pageSequence + " (stream " + streamId + ") for attribute `" +
								attributeKey + "` was not found in persistent storage!"
						);
						perPageValues[i] = leafPage.getValues();
						perPagePayloads[i] = leafPage.getPayloads();
					}
					globalUniqueIndex = GlobalUniqueIndex.fromPersistedPages(
						scope,
						attributeKey,
						attributeType,
						indexedDecimalPlaces,
						orderedPageSequences,
						perPageValues,
						perPagePayloads,
						sharedUniqueIndexStoragePart.getHighWaterPageSequence(),
						sharedUniqueIndexStoragePart.getLocaleIndex(),
						rawKeyNormalizer
					);
				} else {
					globalUniqueIndex = new GlobalUniqueIndex(
						scope,
						attributeKey,
						attributeType,
						indexedDecimalPlaces,
						Objects.requireNonNull(
							sharedUniqueIndexStoragePart.getValues(),
							"A SINGLE global unique part must carry the inline value column!"
						),
						Objects.requireNonNull(
							sharedUniqueIndexStoragePart.getPayloads(),
							"A SINGLE global unique part must carry the inline payload column!"
						),
						sharedUniqueIndexStoragePart.getLocaleIndex(),
						rawKeyNormalizer
					);
				}
				sharedUniqueIndexes.put(attributeKey, globalUniqueIndex);
			}
			return Optional.of(
				new CatalogIndex(
					catalogIndexStoragePart.getVersion(),
					catalogIndexStoragePart.getCatalogIndexKey(),
					sharedUniqueIndexes,
					// loaded from disk — the activity counters start over, which is what "since catalog load" means,
					// and are not opened at all when the server does not track usage statistics
					catalog.isUsageStatisticsTracked() ? new IndexActivity() : null,
					catalog.getAttributeNormalizationResolver()
				)
			);
		}
	}

	/**
	 * {@inheritDoc}
	 *
	 * @param dataStoreMemoryBuffer the buffer holding the changes to flush
	 */
	@Override
	public void storeHeader(
		@Nonnull UUID catalogId,
		@Nonnull CatalogState catalogState,
		long catalogVersion,
		int lastEntityCollectionPrimaryKey,
		@Nullable TransactionMutation lastProcessedTransaction,
		@Nonnull List<EntityCollectionFileHeader> entityHeaders,
		@Nonnull DataStoreMemoryBuffer dataStoreMemoryBuffer
	) {
		// Serialises the round's end-of-round processing against a ticker-driven or backup-driven checkpoint: both
		// advance the catalog offset index and may write a bootstrap record, and a record naming version `V` must not
		// be built from an index that has already absorbed `V+1`.
		//
		// Taken unconditionally. Without a coordinator there is no other thread that can take it, so the acquisition
		// is uncontended and costs nothing against the round's own device flushes - and making it conditional is what
		// previously forced this method to be split in two around the branch.
		this.checkpointLock.lock();
		try {
			// a checkpoint that failed can never be retried into success - the rounds it covered are long acknowledged
			// and more have been written behind it. Refuse rather than keep acknowledging commits that cannot be made
			// durable.
			if (this.checkpointCoordinator != null) {
				final Throwable checkpointFailure = this.checkpointCoordinator.getFailure();
				if (checkpointFailure != null) {
					throw new UnexpectedIOException(
						"Catalog `" + this.catalogName + "` can no longer checkpoint its data files!",
						"Catalog can no longer checkpoint its data files.",
						checkpointFailure
					);
				}
			}
			// first we need to execute transition to alive state
			if (catalogState == CatalogState.ALIVE && catalogVersion == 0L) {
				this.bootstrapUsed = recordBootstrap(
					catalogVersion, this.bootstrapUsed.catalogFileIndex(), dataStoreMemoryBuffer);
				catalogVersion = 1L;
			}
			// first store all entity collection headers if they differ
			final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService =
				getStoragePartPersistenceService(catalogVersion);
			final CatalogHeader<LogFileRecordReference, CollectionFileReference> currentCatalogHeader = storagePartPersistenceService.getCatalogHeader(
				catalogVersion);
			for (EntityCollectionFileHeader entityHeader : entityHeaders) {
				if (needsCollectionHeaderWrite(currentCatalogHeader, entityHeader)) {
					storagePartPersistenceService.putStoragePart(catalogVersion, entityHeader);
				}
			}

			storagePartPersistenceService.writeCatalogHeader(
				STORAGE_PROTOCOL_VERSION,
				catalogVersion,
				this.catalogStoragePath,
				ofNullable(this.catalogWal)
					.map(cwal -> cwal.getWalFileReference(lastProcessedTransaction))
					.orElse(null),
				entityHeaders
					.stream()
					.map(
						it -> new CollectionFileReference(
							it.entityType(),
							it.entityTypePrimaryKey(),
							it.entityTypeFileIndex(),
							it.fileLocation()
						)
					)
					.collect(
						Collectors.toMap(
							CollectionFileReference::entityType,
							Function.identity()
						)
					),
				catalogId,
				this.catalogName,
				catalogState,
				lastEntityCollectionPrimaryKey
			);
			this.lastAppliedCatalogVersion = catalogVersion;

			// Build the bootstrap record HERE, on the round's own thread, whether or not it will be published now.
			// This is what advances the catalog offset index to this version, and only the writer of those entries
			// may do it - a checkpoint arriving from the ticker or a backup would otherwise promote the entries of
			// a round already in flight. Publishing the finished record later is safe; building it later is not.
			final CatalogBootstrap deferredBootstrap = this.deferredCheckpointBootstrap;
			final CatalogBootstrap preparedBootstrap = prepareBootstrap(
				catalogVersion,
				// build on the newest record there is, written or not - a compaction inside a deferred round bumped
				// the file index in that record while `bootstrapUsed` still names the file from before it. Using
				// `bootstrapUsed` here reuses an index a previous round already took, and the compaction copy then
				// overwrites a live catalog file - which surfaces as a Kryo buffer underflow, not a clean failure.
				(deferredBootstrap == null ? this.bootstrapUsed : deferredBootstrap).catalogFileIndex(),
				getNowEpochMillis(),
				dataStoreMemoryBuffer
			);

			// everything above has written its bytes; from here on the only question is when they reach the device

			// warm-up is excluded deliberately: it has no trunk rounds to amortise a checkpoint across, and go-live
			// depends on everything written during it being addressable from disk before the first transaction runs
			if (this.checkpointCoordinator != null && catalogState == CatalogState.ALIVE &&
				!this.checkpointCoordinator.isCheckpointDue()) {
				this.deferredCheckpointBootstrap = preparedBootstrap;
				this.checkpointCoordinator.noteCheckpointDeferred();
				return;
			}

			this.bootstrapUsed = writeCatalogBootstrap(catalogVersion, preparedBootstrap);
			this.deferredCheckpointBootstrap = null;

			// notify WAL that the new version was successfully stored
			final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
			if (theCatalogWal != null) {
				theCatalogWal.walProcessedUntil(catalogVersion);
			}

			// only in ALIVE state: warm-up writes a bootstrap record on every flush, and reporting each of those as
			// a checkpoint would fill the cadence gauge with the bulk-load round rate. An operator reading a median
			// cadence of a few milliseconds during a bulk load would conclude checkpointing is healthy while looking
			// at a phase where the number means nothing at all. Warm-up flushes still force their pending files -
			// that happens at the fence inside `writeCatalogBootstrap`, independently of this bookkeeping.
			if (this.checkpointCoordinator != null && catalogState == CatalogState.ALIVE) {
				this.checkpointCoordinator.noteCheckpointCompleted();
			}

			// emit event if the number of collections has changed
			if (getNowEpochMillis() - this.lastCatalogStatisticsTimestamp > 1000) {
				new CatalogStatisticsEvent(
					this.catalogName,
					entityHeaders.size(),
					FileUtils.getDirectorySize(this.catalogStoragePath),
					readFirstCatalogBootstrap()
						.map(CatalogBootstrap::timestamp)
						.orElse(null),
					computeRetainedHistoryBytes()
				).commit();
				this.lastCatalogStatisticsTimestamp = getNowEpochMillis();
			}
		} finally {
			this.checkpointLock.unlock();
		}
	}

	/**
	 * Returns the collection header addressing the data file the published catalog header names.
	 *
	 * The whole decision - which of the two recorded copies wins, and what a disagreement between them means - lives in
	 * {@link EntityCollectionHeaderReconciler}, because the catalog load path is not the only reader that has to make
	 * it: both storage protocol migrations and the historical branch of the backup task reconstruct collections from a
	 * stored header too, and a reader that skips the reconciliation reintroduces the defect for its own path.
	 *
	 * @param catalogVersion                catalog version being opened
	 * @param storedHeader                  collection header as read from the catalog's offset index
	 * @param storagePartPersistenceService service the catalog header is read from
	 * @return the stored header, or a copy of it naming the file the catalog header addresses
	 */
	@Nonnull
	private EntityCollectionFileHeader resolveAgainstCatalogHeader(
		long catalogVersion,
		@Nonnull EntityCollectionFileHeader storedHeader,
		@Nonnull CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService
	) {
		return EntityCollectionHeaderReconciler.reconcile(
			this.catalogName,
			storagePartPersistenceService
				.getCatalogHeader(catalogVersion)
				.getEntityTypeFileIndexIfExists(storedHeader.entityType())
				.orElse(null),
			storedHeader
		);
	}

	@Nonnull
	@Override
	public DefaultEntityCollectionPersistenceService getOrCreateEntityCollectionPersistenceService(
		long catalogVersion,
		@Nonnull String entityType,
		int entityTypePrimaryKey
	) {
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		final EntityCollectionFileHeader entityCollectionHeader = ofNullable(
			storagePartPersistenceService.getStoragePart(
				catalogVersion, entityTypePrimaryKey, EntityCollectionFileHeader.class
			)
		)
			.map(it -> resolveAgainstCatalogHeader(catalogVersion, it, storagePartPersistenceService))
			.orElseGet(
				() -> new EntityCollectionFileHeader(
					entityType,
					entityTypePrimaryKey,
					findFirstAvailableFileIndex(entityType, entityTypePrimaryKey)
				)
			);
		return this.entityCollectionPersistenceServices.computeIfAbsent(
			new CollectionFileReference(
				entityType,
				entityTypePrimaryKey,
				entityCollectionHeader.entityTypeFileIndex(),
				entityCollectionHeader.fileLocation()
			),
			eType -> createEntityCollectionPersistenceService(entityCollectionHeader)
		);
	}

	@Nonnull
	@Override
	public Optional<EntityCollectionPersistenceService> flush(
		long catalogVersion,
		@Nonnull HeaderInfoSupplier headerInfoSupplier,
		@Nonnull EntityCollectionFileHeader entityCollectionHeader,
		@Nonnull DataStoreMemoryBuffer dataStoreBuffer
	) {
		final CollectionFileReference collectionFileReference =
			new CollectionFileReference(
				entityCollectionHeader.entityType(),
				entityCollectionHeader.entityTypePrimaryKey(),
				entityCollectionHeader.entityTypeFileIndex(),
				entityCollectionHeader.fileLocation()
			);
		final DefaultEntityCollectionPersistenceService entityCollectionPersistenceService = this.entityCollectionPersistenceServices.get(
			collectionFileReference);
		if (entityCollectionPersistenceService == null) {
			return empty();
		} else {
			final long previousVersion = entityCollectionPersistenceService.getEntityCollectionHeader().version();
			final OffsetIndexDescriptor newDescriptor = entityCollectionPersistenceService.flush(
				catalogVersion, headerInfoSupplier);
			final boolean intervalElapsed = isCompactionIntervalElapsed(
				getNowEpochMillis(), entityCollectionPersistenceService.getLastCompactionAtMillis(),
				this.storageSettings.minCompactionIntervalMilliseconds()
			);
			final boolean shouldCompact = shouldCompact(
				newDescriptor.getFileSize() > this.storageSettings.fileSizeCompactionThresholdBytes(),
				newDescriptor.getActiveRecordShare(),
				this.storageSettings.minimalActiveRecordShare(),
				this.storageSettings.maxWasteActiveShare(),
				intervalElapsed
			);
			if (newDescriptor.version() > previousVersion && shouldCompact) {
				// every figure here was already computed by the flush above - the message deliberately takes no
				// measurement of its own, and the size it reports is handed to `compact` so the completion message
				// can state what the rewrite actually reclaimed without reading the directory either
				log.info(
					"Compacting catalog `{}` entity collection `{}`, its data store is `{}` bytes against a `{}` " +
						"byte threshold and its active record share is `{}`%.",
					this.catalogName,
					entityCollectionHeader.entityType(),
					newDescriptor.getFileSize(),
					this.storageSettings.fileSizeCompactionThresholdBytes(),
					Math.round(newDescriptor.getActiveRecordShare() * 100.0D)
				);

				final EntityCollectionFileHeader compactedHeader = entityCollectionPersistenceService.compact(
					this.catalogName, catalogVersion, headerInfoSupplier, newDescriptor.getFileSize()
				);
				final DefaultEntityCollectionPersistenceService newPersistenceService = registerCompactedCollection(
					new CollectionFileReference(
						entityCollectionHeader.entityType(),
						entityCollectionHeader.entityTypePrimaryKey(),
						compactedHeader.entityTypeFileIndex(),
						compactedHeader.fileLocation()
					),
					catalogVersion,
					compactedHeader
				);
				if (dataStoreBuffer instanceof WarmUpDataStoreMemoryBuffer warmUpDataStoreMemoryBuffer) {
					warmUpDataStoreMemoryBuffer.setPersistenceService(
						newPersistenceService.getStoragePartPersistenceService());
				}
				retireDataFile(
					catalogVersion,
					this.catalogStoragePath.resolve(
						getEntityCollectionDataStoreFileName(
							entityCollectionHeader.entityType(),
							entityCollectionHeader.entityTypePrimaryKey(),
							entityCollectionHeader.entityTypeFileIndex()
						)
					),
					() -> removeEntityCollectionPersistenceServiceAndClose(collectionFileReference)
				);
				Assert.isPremiseValid(
					newPersistenceService.getEntityCollectionHeader().equals(compactedHeader),
					() -> new GenericEvitaInternalError("Unexpected header mismatch!")
				);
				return of(newPersistenceService);
			} else {
				return of(entityCollectionPersistenceService);
			}
		}
	}

	/**
	 * Tells whether the collection header just produced still has to be written - because nothing is persisted for
	 * this entity type yet, or because what is persisted addresses a different record.
	 *
	 * A collection header is addressed by the file it lives in **and** by its location inside that file, so the write
	 * is needed as soon as *either* of the two differs. Compaction copies the live records into a fresh file in the
	 * same order, which routinely lands the header record at the very offset and length it occupied in the file it
	 * supersedes - so comparing locations alone reports "unchanged" for precisely the rewrite that changed the file
	 * index. Skipping the write there leaves the persisted header naming a generation compaction has already retired,
	 * and since that header - not {@link CatalogHeader#collectionFileIndex()} - is what
	 * {@link #getOrCreateEntityCollectionPersistenceService(long, String, int)} resolves the data file from, the
	 * catalog becomes unloadable the moment the retired file is unlinked.
	 *
	 * {@link CollectionFileReference#equals(Object)} deliberately ignores the location, because it identifies the file
	 * rather than its contents - so neither half of this comparison can be delegated to it.
	 *
	 * @param currentCatalogHeader catalog header as published by the previous round
	 * @param entityHeader         collection header produced by the round now being written
	 * @return true when the header must be persisted, false only when the persisted one already names this file index
	 *         at this location
	 */
	private static boolean needsCollectionHeaderWrite(
		@Nonnull CatalogHeader<LogFileRecordReference, CollectionFileReference> currentCatalogHeader,
		@Nonnull EntityCollectionFileHeader entityHeader
	) {
		return currentCatalogHeader
			.getEntityTypeFileIndexIfExists(entityHeader.entityType())
			.map(
				previous -> previous.entityTypePrimaryKey() != entityHeader.entityTypePrimaryKey() ||
					previous.fileIndex() != entityHeader.entityTypeFileIndex() ||
					!Objects.equals(previous.fileLocation(), entityHeader.fileLocation())
			)
			.orElse(true);
	}

	@Nonnull
	@Override
	public EntityCollectionFileHeader getEntityCollectionHeader(
		long catalogVersion,
		int entityTypePrimaryKey
	) {
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		return Objects.requireNonNull(
			storagePartPersistenceService.getStoragePart(
				catalogVersion,
				entityTypePrimaryKey,
				EntityCollectionFileHeader.class
			)
		);
	}

	@Override
	public void goLive(long catalogVersion) {
		// no `checkpointLock`: the catalog is still warming up, so no checkpoint is owed, and the catalog's warm-up
		// publication lock and its publication barrier keep every other publisher of this service away
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> currentCatalogHeader = storagePartPersistenceService.getCatalogHeader(
			catalogVersion);
		Assert.isPremiseValid(
			currentCatalogHeader.catalogState() == CatalogState.WARMING_UP,
			() -> "Catalog `" + this.catalogName + "` is not in WARMING_UP state, cannot go live!"
		);

		storagePartPersistenceService.writeCatalogHeader(
			STORAGE_PROTOCOL_VERSION,
			catalogVersion,
			this.catalogStoragePath,
			currentCatalogHeader.walFileReference(),
			currentCatalogHeader.collectionFileIndex(),
			currentCatalogHeader.catalogId(),
			currentCatalogHeader.catalogName(),
			CatalogState.ALIVE,
			currentCatalogHeader.lastEntityCollectionPrimaryKey()
		);

		this.bootstrapUsed = recordBootstrap(
			catalogVersion,
			this.bootstrapUsed.catalogFileIndex(),
			null
		);
	}

	@Override
	public void updateEntityCollectionHeaders(
		long catalogVersion,
		@Nonnull EntityCollectionHeader[] entityCollectionHeaders
	) {
		// first store all entity collection headers if they differ
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService =
			getStoragePartPersistenceService(catalogVersion);
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> currentCatalogHeader = storagePartPersistenceService
			.getCatalogHeader(catalogVersion);
		boolean hasChanges = false;
		for (EntityCollectionHeader entityHeader : entityCollectionHeaders) {
			if (entityHeader instanceof EntityCollectionFileHeader entityFileHeader) {
				if (needsCollectionHeaderWrite(currentCatalogHeader, entityFileHeader)) {
					storagePartPersistenceService.putStoragePart(catalogVersion, entityFileHeader);
					hasChanges = true;
				}
			} else {
				throw new GenericEvitaInternalError(
					"Unsupported entity collection header type: " + entityHeader.getClass() + "!",
					"Unsupported entity collection header type!"
				);
			}
		}

		if (hasChanges) {
			final Map<String, CollectionFileReference> newEntityHeaders = Arrays.stream(entityCollectionHeaders)
				// this is safe - we checked it above
				.map(EntityCollectionFileHeader.class::cast)
				.map(
					it -> new CollectionFileReference(
						it.entityType(),
						it.entityTypePrimaryKey(),
						it.entityTypeFileIndex(),
						it.fileLocation()
					)
				)
				.collect(
					Collectors.toMap(
						CollectionFileReference::entityType,
						Function.identity()
					)
				);
			storagePartPersistenceService.writeCatalogHeader(
				STORAGE_PROTOCOL_VERSION,
				// the version of the round, not the one of the header found: the round's own header is stored only
				// after this runs, so the header found here still carries the version of the round before it
				catalogVersion,
				this.catalogStoragePath,
				currentCatalogHeader.walFileReference(),
				newEntityHeaders,
				currentCatalogHeader.catalogId(),
				currentCatalogHeader.catalogName(),
				currentCatalogHeader.catalogState(),
				currentCatalogHeader.lastEntityCollectionPrimaryKey()
			);
		}
	}

	@Nonnull
	@Override
	public IsolatedWalPersistenceService createIsolatedWalPersistenceService(
		@Nonnull UUID transactionId,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull Function<String, EntitySchemaContract> entitySchemaAccessor
	) {
		return new DefaultIsolatedWalService(
			this.catalogName,
			transactionId,
			this.storageSettings.conflictPolicy(),
			catalogSchema,
			entitySchemaAccessor,
			this.walKryoPool.obtain(),
			new WriteOnlyOffHeapWithFileBackupHandle(
				this.storageSettings.transactionWorkDirectory()
					.resolve(transactionId.toString())
					.resolve(transactionId + ".wal"),
				this.storageSettings.outputBufferSize(),
				this.storageSettings.syncWrites(),
				this.observableOutputKeeper,
				this.offHeapMemoryManager,
				this.storageSettings,
				this.storageSettings
			)
		);
	}

	@Override
	public long appendWalAndDiscardDeferringSync(
		long catalogVersion,
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull LogRecordReference walReference
	) {
		return doAppendWalAndDiscard(catalogVersion, transactionMutation, walReference);
	}

	@Override
	public void syncWal() {
		// deliberately NOT taken under `walWriteLock`: the force is the expensive part of a commit and
		// holding that lock across it would re-serialize appends behind syncs, which is exactly what the
		// deferred-sync path exists to avoid. Exclusion against rotation and channel close lives inside
		// the WAL itself.
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		// a missing WAL must NOT be treated as "nothing to sync": the only caller is the durability
		// handshake, which asks for a force precisely because it has transactions it is about to declare
		// durable. Returning quietly here would acknowledge them without anything reaching the device -
		// the one failure mode of this design that corrupts silently instead of throwing
		Assert.isPremiseValid(
			theCatalogWal != null,
			"Cannot sync the WAL of catalog `" + this.catalogName + "` - it does not exist! " +
				"A sync was requested for transactions that were supposedly appended to it."
		);
		theCatalogWal.syncWal();
	}

	/**
	 * Appends the transaction to the shared WAL and discards the isolated WAL contents.
	 *
	 * The append is left written but not durable - see {@link #appendWalAndDiscardDeferringSync} for who owes the
	 * matching {@link #syncWal()}.
	 *
	 * @param catalogVersion       the catalog version the transaction is bound to
	 * @param transactionMutation  the leading transaction mutation
	 * @param walReference         the reference to the isolated WAL contents
	 * @return the length of the written WAL contents
	 */
	private long doAppendWalAndDiscard(
		long catalogVersion,
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull LogRecordReference walReference
	) {
		if (walReference instanceof OffHeapWithFileBackupReference offHeapReference) {
			this.walWriteLock.lock();
			try {
				try (offHeapReference) {
					if (this.catalogWal == null) {
						final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = getCatalogHeader(
							catalogVersion);
						this.catalogWal = getCatalogWriteAheadLog(
							this.bootstrapUsed.catalogVersion(), this.catalogName, this.walFileNameProvider,
							this.catalogStoragePath, catalogHeader, this.walKryoPool,
							this.storageSettings,
							this.scheduler,
							this::advanceHistoryHorizon
						);
					}
					Assert.isPremiseValid(
						offHeapReference.getBuffer().isPresent() || offHeapReference.getFilePath().isPresent(),
						"Unexpected WAL reference - neither off-heap buffer nor file reference present!"
					);
					final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
					Assert.isPremiseValid(
						theCatalogWal != null,
						"Catalog WAL is unexpectedly not present!"
					);

					final LogFileRecordReference reference = theCatalogWal.appendDeferringSync(
						transactionMutation, offHeapReference
					);
					return Objects.requireNonNull(reference.fileLocation()).recordLength();
				}
			} finally {
				this.walWriteLock.unlock();
			}
		} else {
			throw new GenericEvitaInternalError(
				"Unsupported WAL reference type: " + walReference.getClass() + "!",
				"Unsupported WAL reference type!"
			);
		}
	}

	@Nonnull
	@Override
	public Optional<TransactionMutation> getFirstNonProcessedTransactionInWal(
		long catalogVersion
	) {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return Optional.empty();
		} else {
			// the reference is resolved to a path through its OWN file-name provider, so it needs the same rebase
			// the constructors perform - handed the header's provider it addresses `<newName>_N.wal` after a
			// rename, finds nothing, and reports the catalog as having no unprocessed transactions at all
			final LogFileRecordReference headerWalReference = getCatalogHeader(catalogVersion).walFileReference();
			return theCatalogWal.getFirstNonProcessedTransaction(
					headerWalReference == null ?
						null : new LogFileRecordReference(this.walFileNameProvider, headerWalReference)
				)
				.map(TransactionMutationWithWalFileReference::transactionMutation);
		}
	}

	@Nonnull
	@Override
	public CatalogPersistenceService<LogFileRecordReference, CollectionFileReference, EntityCollectionFileHeader> replaceWith(
		long catalogVersion,
		@Nonnull String catalogNameToBeReplaced,
		@Nonnull Map<NamingConvention, String> catalogNameVariationsToBeReplaced,
		@Nonnull CatalogSchema catalogSchema,
		@Nonnull DataStoreMemoryBuffer dataStoreMemoryBuffer,
		@Nonnull BiIntConsumer progressObserver
	) {
		// store the catalog that replaces the original header
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = getCatalogHeader(
			catalogVersion);
		// An ALIVE catalog keeps its version: `verifyIntegrity` asserts the WAL's last written version equals the
		// bootstrap's, which states that every version in the line was produced by a transaction. A rename moves no
		// data and appends nothing to the WAL, so consuming a version for it breaks that invariant and leaves the
		// catalog unopenable until the next commit puts the two counters back in step. Writing the header, the
		// schema part and the bootstrap record at an already-flushed version is the same thing
		// `reconcileStoredCatalogIdentity` does on the load path. WARMING_UP resets to 0 rather than bumping, so it
		// is unaffected.
		final long newCatalogVersion = catalogHeader.catalogState() == CatalogState.WARMING_UP ?
			0L : catalogHeader.version();

		// first changes and replace name of the catalog in the catalog schema in catalog that replaces the original
		CatalogSchemaStoragePart.serializeWithCatalogName(
			catalogNameToBeReplaced,
			catalogNameVariationsToBeReplaced,
			() -> {
				final CatalogSchemaStoragePart storagePart = new CatalogSchemaStoragePart(catalogSchema);
				storagePartPersistenceService.putStoragePart(newCatalogVersion, storagePart);
				return null;
			}
		);

		// **Everything from here to the end of this method is past the operation's point of no return, and the
		// wrapper is what tells the engine so.** The line falls here - not at the `close()` further down, and
		// not at the top of the method - because what makes the rename irreversible is neither losing the
		// service nor starting the work: it is the folder's stored identity ceasing to agree with engine state.
		//
		// The schema part written just above is what first commits that identity to the folder. It is not yet
		// on disk - `publishRelabelledHeader` below flushes the offset index and forces the pending syncs at its fence
		// - but it does not need to be, because the offset index keeps it as a non-flushed value that the very
		// next transaction or checkpoint will publish on our behalf. So from the moment that put *returns*,
		// the relabel is going to reach disk whether this operation finishes or not, and a failure after it
		// leaves the folder claiming a rename the engine-state commit will never make. What that costs is not
		// theoretical: any transaction accepted afterwards is appended to the write-ahead log and replayed at
		// the next boot against a name engine state has never heard of, and the catalog then fails to load.
		//
		// Nor can the engine take the queued value back once it exists. `reconcileStoredCatalogIdentity` repairs
		// a divergent schema part only when the *header* name diverges too, so a published new-name schema part
		// sitting under an old-name header is not something a restart notices - which is precisely why
		// compensating past this point had to be abandoned rather than made to work.
		//
		// A failure *inside* that put is a different thing and stays compensable, which is why the span starts
		// after it rather than before: the put streams the record before it registers the queued value
		// (`OffsetIndex#doPut` -> `StorageRecord` -> `volatileValues.putValue`), and nothing between the
		// registration and this line performs IO, so a write that fails has queued nothing and left the folder
		// untouched. Declaring such a catalog unusable would take a perfectly healthy one offline, and
		// `CatalogRenameFailurePathTest` holds this boundary from both sides.
		//
		// Only this layer knows where that line falls, so only this layer can draw it; the engine's part is to
		// stop compensating when it sees the marker and declare the catalog unusable until a restart.
		try {
			publishRelabelledHeader(
				storagePartPersistenceService, catalogHeader, newCatalogVersion, catalogNameToBeReplaced,
				dataStoreMemoryBuffer
			);

			// The operation is a fixed amount of work now that nothing is copied or moved, so there is no meaningful
			// intermediate progress to report - but the terminal tick still has to arrive, or a client tracking
			// progress waits forever on an operation that has already finished.
			progressObserver.accept(1, 1);

			// close the catalog and reopen it under its new name, in the very same folder. Past this close there
			// is additionally no service behind the catalog at all, and this method cannot make one, having just
			// failed to - so a caller resuming session admission would be admitting sessions against a catalog
			// with no persistence layer. The span already covers it.
			this.close();
			return new DefaultCatalogPersistenceService(
				catalogNameToBeReplaced, this.catalogStoragePath, this
			);
		} catch (Throwable ex) {
			// `Throwable`, not `RuntimeException`: an `Error` raised past the relabel leaves exactly the same
			// disagreement behind, and letting it through unmarked would send the engine down the compensating
			// path for the one class of failure least likely to be survivable.
			throw new CatalogHandoverFailedException(this.catalogName, catalogNameToBeReplaced, ex);
		}
	}

	/**
	 * Copies the source from the catalog header's generation, as used by the live transaction merge.
	 *
	 * @param catalogVersion version whose collection data is copied
	 * @param entityType name under which to find the stored source
	 * @param entityTypePrimaryKey primary key of the collection being copied
	 * @param newEntityType name of the new collection file
	 * @return persistence service for the copy
	 */
	@Override
	@Nonnull
	public DefaultEntityCollectionPersistenceService replaceCollectionWith(
		long catalogVersion,
		@Nonnull String entityType,
		int entityTypePrimaryKey,
		@Nonnull String newEntityType
	) {
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = getCatalogHeader(
			catalogVersion);
		final CollectionFileReference replacedEntityTypeFileReference = catalogHeader.getEntityTypeFileIndexIfExists(
				entityType)
			.orElseThrow(
				() -> new CollectionNotFoundException(
					entityType));
		return copyRelabeledCollection(
			catalogVersion,
			new CollectionFileReference(
				entityType, entityTypePrimaryKey, replacedEntityTypeFileReference.fileIndex(),
				replacedEntityTypeFileReference.fileLocation()
			),
			newEntityType
		);
	}

	/**
	 * Copies the generation named by the source header, which may have been compacted after the last publication.
	 *
	 * @param catalogVersion version whose collection data is copied
	 * @param sourceHeader header of the collection before relabeling its storage
	 * @param newEntityType name of the new collection file
	 * @return persistence service for the copy
	 */
	@Override
	@Nonnull
	public DefaultEntityCollectionPersistenceService replaceCollectionWith(
		long catalogVersion,
		@Nonnull EntityCollectionFileHeader sourceHeader,
		@Nonnull String newEntityType
	) {
		return copyRelabeledCollection(
			catalogVersion,
			new CollectionFileReference(
				sourceHeader.entityType(), sourceHeader.entityTypePrimaryKey(), sourceHeader.entityTypeFileIndex(),
				sourceHeader.fileLocation()
			),
			newEntityType
		);
	}

	/**
	 * Copies the specified source generation into a file under the new name and schedules the source for retirement.
	 *
	 * @param catalogVersion version whose collection data is copied
	 * @param sourceFile reference to the source file to copy
	 * @param newEntityType name of the new collection file
	 * @return persistence service for the copy
	 */
	@Nonnull
	private DefaultEntityCollectionPersistenceService copyRelabeledCollection(
		long catalogVersion,
		@Nonnull CollectionFileReference sourceFile,
		@Nonnull String newEntityType
	) {
		final String entityType = sourceFile.entityType();
		final int entityTypePrimaryKey = sourceFile.entityTypePrimaryKey();
		// The file is named after the collection's own primary key and continues its own generations. Deriving it from
		// whichever collection currently carries the new name - as a replace once did - names the file after a
		// different collection, which is wrong as soon as that collection is itself being renamed in the same
		// transaction (a swap, a chain) or is gone from the header already.
		final int nextFileIndex = sourceFile.fileIndex() + 1;
		// A refused batch or crash may have left an unpublished data file at this generation; the copy skips it.
		// Anything else at that path was not written by a rename, so creating the file below refuses it loudly.
		final boolean leftoverDestination = Files.isRegularFile(
			this.catalogStoragePath.resolve(getEntityCollectionDataStoreFileName(
				newEntityType, entityTypePrimaryKey, nextFileIndex
			)),
			LinkOption.NOFOLLOW_LINKS
		);
		final CollectionFileReference newEntityTypeFileIndex = new CollectionFileReference(
			newEntityType,
			entityTypePrimaryKey,
			leftoverDestination ? findFirstAvailableFileIndex(newEntityType, entityTypePrimaryKey) : nextFileIndex,
			null
		);
		final Path newFilePath = newEntityTypeFileIndex.toFilePath(this.catalogStoragePath);

		final DefaultEntityCollectionPersistenceService entityPersistenceService =
			this.entityCollectionPersistenceServices.get(sourceFile);
		Assert.isPremiseValid(
			entityPersistenceService != null,
			"Entity collection persistence service for `" + entityType +
				"` not found in catalog `" + this.catalogName + "`!"
		);

		final File newFile = newFilePath.toFile();
		final DefaultEntityCollectionPersistenceService renamedPersistenceService;
		boolean destinationCreated = false;
		try {
			destinationCreated = newFile.createNewFile();
			Assert.isPremiseValid(
				destinationCreated, "Cannot create new entity collection file: `" + newFilePath + "`!");
			final EntityCollectionFileHeader newEntityCollectionHeader;
			try (final OutputStream fos = new BufferedOutputStream(
				new FileOutputStream(newFile), COMPACTION_OUTPUT_BUFFER_SIZE
			)) {
				newEntityCollectionHeader = entityPersistenceService.copySnapshotTo(
					catalogVersion, newEntityTypeFileIndex, fos, null);
			}
			renamedPersistenceService = this.entityCollectionPersistenceServices.compute(
				newEntityTypeFileIndex,
				(eType, oldValue) -> {
					Assert.isPremiseValid(
						oldValue == null,
						"Entity collection persistence service for `" + newEntityType +
							"` already exists in catalog `" + this.catalogName + "`!"
					);
					return createEntityCollectionPersistenceService(newEntityCollectionHeader);
				}
			);
		} catch (RuntimeException | IOException | Error ex) {
			// A failed exclusive create can leave an existing file in place. Delete only the file this call created.
			if (destinationCreated) {
				Assert.isPremiseValid(newFile.delete(), "Cannot remove unfinished file: `" + newFilePath + "`!");
			}
			if (ex instanceof RuntimeException runtimeException) {
				throw runtimeException;
			} else if (ex instanceof Error error) {
				throw error;
			} else {
				throw new GenericEvitaInternalError(
					"Unexpected error during the entity collection renaming: " + ex.getMessage(),
					"Unexpected error during the entity collection renaming!",
					ex
				);
			}
		}

		retireDataFile(
			catalogVersion,
			catalogVersion - 1L,
			sourceFile.toFilePath(this.catalogStoragePath),
			() -> removeEntityCollectionPersistenceServiceAndClose(sourceFile)
		);
		return renamedPersistenceService;
	}

	@Override
	public void deleteEntityCollection(
		long catalogVersion,
		@Nonnull EntityCollectionFileHeader entityCollectionHeader
	) {
		final CollectionFileReference collectionFileReference = new CollectionFileReference(
			entityCollectionHeader.entityType(),
			entityCollectionHeader.entityTypePrimaryKey(),
			entityCollectionHeader.entityTypeFileIndex(),
			entityCollectionHeader.fileLocation()
		);
		retireDataFile(
			catalogVersion,
			catalogVersion - 1L,
			collectionFileReference.toFilePath(this.catalogStoragePath),
			() -> removeEntityCollectionPersistenceServiceAndClose(collectionFileReference)
		);
	}

	@Nonnull
	@Override
	public Stream<CatalogBoundMutation> getCommittedMutationStream(long catalogVersion) {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return Stream.empty();
		} else {
			return theCatalogWal.getCommittedMutationStream(catalogVersion);
		}
	}

	@Nonnull
	@Override
	public Stream<CatalogBoundMutation> getReversedCommittedMutationStream(@Nullable Long catalogVersion) {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return Stream.empty();
		} else {
			// Honour the requested starting version - the argument used to be discarded, which contradicted both this
			// method's own contract and its engine-side counterpart
			// (`DefaultEnginePersistenceService#getReversedCommittedMutationStream`), and made every caller asking for
			// history from an older version walk the whole write-ahead log back from the head instead. The result was
			// still correct because the change-capture predicate filters on the same version afterwards; only the
			// amount of log scanned was wrong.
			//
			// When no version is requested the walk starts at the newest APPLIED version rather than the newest
			// checkpointed one: with a checkpoint interval configured the latter lags by up to a whole interval, and
			// starting there would hide every mutation committed since. The two coincide when every round
			// checkpoints.
			return theCatalogWal.getCommittedReversedMutationStream(
				catalogVersion == null ? getLastAppliedCatalogVersion() : catalogVersion
			);
		}
	}

	@Nonnull
	@Override
	public Stream<CatalogBoundMutation> getCommittedLiveMutationStream(
		long startCatalogVersion, long requestedCatalogVersion, @Nonnull VersionSource versionSource) {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return Stream.empty();
		} else {
			return theCatalogWal.getCommittedLiveMutationStream(
				startCatalogVersion, requestedCatalogVersion, versionSource
			);
		}
	}

	@Override
	public long getLastCatalogVersionInMutationStream() {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return 0L;
		} else {
			// the whole log, not its active file - which holds nothing right after a rotation
			return theCatalogWal.getLastWrittenVersion();
		}
	}

	@Override
	public long getFirstCatalogVersionInMutationStream() {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return -1L;
		} else {
			return theCatalogWal.getFirstVersionOfCurrentWalFile();
		}
	}

	@Override
	public long getFirstReplayableCatalogVersion() {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return -1L;
		} else {
			return theCatalogWal.getFirstReplayableVersion();
		}
	}

	@Override
	public void forgetVolatileData() {
		this.catalogStoragePartPersistenceService.values()
			.forEach(OffsetIndexStoragePartPersistenceService::forgetVolatileData);
		for (DefaultEntityCollectionPersistenceService collectionPersistenceServices : this.entityCollectionPersistenceServices.values()) {
			collectionPersistenceServices.getStoragePartPersistenceService().forgetVolatileData();
		}
	}

	@Nonnull
	@Override
	public PaginatedList<MaterializedVersionBlock> getCatalogVersions(
		@Nonnull TimeFlow timeFlow, int page, int pageSize) {
		final String bootstrapFileName = getCatalogBootstrapFileName(this.storagePrefix);
		final Path bootstrapFilePath = this.catalogStoragePath.resolve(bootstrapFileName);
		final File bootstrapFile = bootstrapFilePath.toFile();
		if (bootstrapFile.exists()) {
			final long length = bootstrapFile.length();
			final int recordCount = CatalogBootstrap.getRecordCount(length);
			final int pageNumber = PaginatedList.isRequestedResultBehindLimit(page, pageSize, recordCount) ? 1 : page;
			try (
				final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
					bootstrapFilePath, this.bootstrapStorageSettings, this.bootstrapStorageSettings
				)
			) {
				final List<MaterializedVersionBlock> materializedVersionBlocks = new ArrayList<>(pageSize);
				if (timeFlow == TimeFlow.FROM_OLDEST_TO_NEWEST) {
					final int firstNumber = PaginatedList.getFirstItemNumberForPage(pageNumber, pageSize);
					CatalogBootstrap previousBootstrap = null;
					for (int i = Math.max(0, firstNumber - 1); i < Math.min(firstNumber + pageSize, recordCount); i++) {
						final CatalogBootstrap currentBootstrap = deserializeCatalogBootstrapRecord(
							CatalogBootstrap.getPositionForRecord(i), readHandle
						);
						if (i == 0) {
							materializedVersionBlocks.add(
								new MaterializedVersionBlock(
									resolveBlockStartVersionOf(currentBootstrap),
									currentBootstrap.catalogVersion(),
									currentBootstrap.timestamp()
								)
							);
						} else {
							if (previousBootstrap != null) {
								materializedVersionBlocks.add(
									new MaterializedVersionBlock(
										Math.min(
											currentBootstrap.catalogVersion(), previousBootstrap.catalogVersion() + 1),
										currentBootstrap.catalogVersion(),
										currentBootstrap.timestamp()
									)
								);
							}
						}
						previousBootstrap = currentBootstrap;
					}
				} else {
					final int firstNumber = recordCount - (((pageNumber - 1) * pageSize) + 1);
					CatalogBootstrap nextBootstrap = null;
					for (int i = firstNumber; i >= Math.max(firstNumber - pageSize, -1); i--) {
						if (i == -1) {
							if (nextBootstrap != null) {
								materializedVersionBlocks.add(
									new MaterializedVersionBlock(
										resolveBlockStartVersionOf(nextBootstrap),
										nextBootstrap.catalogVersion(),
										nextBootstrap.timestamp()
									)
								);
							}
						} else {
							final CatalogBootstrap currentBootstrap = deserializeCatalogBootstrapRecord(
								CatalogBootstrap.getPositionForRecord(i), readHandle
							);
							if (nextBootstrap != null) {
								materializedVersionBlocks.add(
									new MaterializedVersionBlock(
										// clamped for the same reason as the ascending branch above: two records may
										// carry the same version when one of them materialises a version rather than
										// producing it (a rename, or the identity reconciliation at load), and without
										// the clamp such a pair reports a block that starts after it ends
										Math.min(
											currentBootstrap.catalogVersion() + 1, nextBootstrap.catalogVersion()),
										nextBootstrap.catalogVersion(),
										nextBootstrap.timestamp()
									)
								);
							}
							nextBootstrap = currentBootstrap;
						}
					}
				}
				return new PaginatedList<>(
					pageNumber,
					pageSize,
					recordCount,
					materializedVersionBlocks
				);
			} catch (Exception e) {
				throw new UnexpectedIOException(
					"Failed to open catalog bootstrap file `" + bootstrapFile.getAbsolutePath() + "`!",
					"Failed to open catalog bootstrap file!",
					e
				);
			}
		} else {
			return PaginatedList.emptyList();
		}
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getFirstCatalogVersionAfter(
		@Nullable OffsetDateTime moment
	) throws TemporalDataNotAvailableException {
		return getCatalogVersionAt(moment, 0);
	}

	@Override
	public MaterializedVersionBlock getLastCatalogVersionBefore(
		@Nullable OffsetDateTime moment
	) throws TemporalDataNotAvailableException {
		return getCatalogVersionAt(moment, -1);
	}

	@Nonnull
	@Override
	public List<WriteAheadLogVersionDescriptor> getCatalogVersionDescriptors(long... catalogVersion) {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (catalogVersion.length == 0 || theCatalogWal == null) {
			return Collections.emptyList();
		}
		final String bootstrapFileName = getCatalogBootstrapFileName(this.storagePrefix);
		final Path bootstrapFilePath = this.catalogStoragePath.resolve(bootstrapFileName);
		final File bootstrapFile = bootstrapFilePath.toFile();
		if (bootstrapFile.exists()) {
			// try to resolve stored versions for all requested catalog versions
			final List<MaterializedVersionBlock> storedVersions = createMaterializedVersionBlocks(
				catalogVersion
			);
			final LongSet lookedUpVersions = new LongHashSet(catalogVersion.length);
			Arrays.stream(catalogVersion).forEach(lookedUpVersions::add);

			final WriteAheadLogVersionDescriptor[] result = new WriteAheadLogVersionDescriptor[catalogVersion.length];
			for (MaterializedVersionBlock materializedVersionBlock : storedVersions) {
				final List<WriteAheadLogVersionDescriptor> descriptors = theCatalogWal.getWriteAheadLogVersionDescriptor(
					lookedUpVersions,
					materializedVersionBlock
				);
				for (WriteAheadLogVersionDescriptor descriptor : descriptors) {
					// not optimal, but we don't expect many versions to be requested at once
					result[ArrayUtils.indexOf(descriptor.version(), catalogVersion)] = descriptor;
				}
				descriptors.forEach(it -> lookedUpVersions.removeAll(it.version()));
			}

			// versions unknown to history (purged, or never committed) leave their slot in `result` null - the
			// documented contract is to omit them, not to hand callers a positionally-aligned array full of holes
			return Arrays.stream(result)
				.filter(Objects::nonNull)
				.toList();
		} else {
			return Collections.emptyList();
		}
	}

	/**
	 * Reclaims data files made obsolete by write-ahead log replay.
	 */
	@Override
	public void purgeAllObsoleteFiles() {
		// A deleter in its own right, and the only one that consults neither the retention floor nor the directory
		// hold. That is a decision, not an omission: it runs once, from write-ahead log replay on a catalog that is
		// being brought up, before any session or backup can exist to hold anything. Both guards would be reading
		// state that is empty by construction.
		//
		// It also carries its own copy of the survivor rules rather than going through `TimeTravelRetention`. The two
		// agree on catalog data files; on a *dropped* collection they do not - `orElse(false)` below keeps the file
		// where `TimeTravelRetention` reclaims it - so this one is the more conservative of the pair and the drift can
		// only ever leave a file behind, never remove one that is needed. Unifying them would make replay delete more
		// than it does today, which is not a change worth making off the back of a review. See the deleter matrix in
		// `documentation/adr/2026-08-06-time-travel-disk-budget.md`, where this door is listed with that exemption
		try {
			final CatalogBootstrap catalogBootstrap = this.storageSettings.timeTravelEnabled() ?
				// if time travel is enabled we need to keep all the files that are referenced in the bootstrap file
				readFirstCatalogBootstrap()
						.orElse(this.bootstrapUsed) :
				// otherwise we can remove all the files that are not referenced in the current catalog header
				this.bootstrapUsed;

			final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = fetchCatalogHeader(
				catalogBootstrap);
			final Pattern catalogDataFilePattern = CatalogPersistenceService.getCatalogDataStoreFileNamePattern(
				this.storagePrefix);
			final File[] filesToDelete = Objects.requireNonNull(
				this.catalogStoragePath.toFile()
					.listFiles((dir, name) -> {
						// evitaDB's own markers are labels about the folder, not obsolete content - and this
						// filter's tail deletes everything it does not recognise, so a marker missing from here
						// is silently destroyed. `.catalogname` is the only record of which catalog a generated
						// folder holds, and losing it costs the operator the one way to read a storage root back.
						// Kept in step with `holdsNoCatalogData`, which excludes the same three.
						if (CatalogPersistenceService.CATALOG_NAME_FLAG.equals(name)
							|| CatalogPersistenceService.PROVISIONAL_FLAG.equals(name)
							|| CatalogPersistenceService.RESTORE_FLAG.equals(name)) {
							return false;
						}
						// bootstrap file is never removed
						if (name.equals(getCatalogBootstrapFileName(this.storagePrefix))) {
							return false;
						}
						// nor is its staged rewrite: this purge runs at every catalog load, concurrently with the
						// history trim the load schedules, and removing the staged file under that trim fails its
						// rename after the published file's handle was already closed. A leftover of a rewrite that
						// died is harmless - the next rewrite deletes it before it writes
						if (name.equals(getCatalogBootstrapTempFileName(this.storagePrefix))) {
							return false;
						}
						// Keep the WAL and any original copies made during recovery.
						if (name.endsWith(WAL_FILE_SUFFIX) || AbstractMutationLog.isDamagedWalBackup(name)) {
							return false;
						}
						// actual catalog data file is not removed
						final Matcher catalogFileMatcher = catalogDataFilePattern.matcher(name);
						if (catalogFileMatcher.matches() && Integer.parseInt(
							catalogFileMatcher.group(1)) >= catalogBootstrap.catalogFileIndex()) {
							return false;
						}
						// collection data files are not removed if they are referenced in the current catalog header
						if (name.endsWith(ENTITY_COLLECTION_FILE_SUFFIX)) {
							final EntityTypePrimaryKeyAndFileIndex parsedName = CatalogPersistenceService.getEntityPrimaryKeyAndIndexFromEntityCollectionFileName(
								name);
							return catalogHeader.getEntityTypeFileIndexes()
								.stream()
								.filter(
									it -> parsedName.entityTypePrimaryKey() == it.entityTypePrimaryKey())
								.map(it -> parsedName.fileIndex() < it.fileIndex())
								.findAny().orElse(false);
						}
						// all other files are removed
						return true;
					})
			);
			// delete and inform
			if (filesToDelete.length > 0) {
				log.info(
					"Purging obsolete files for catalog `{}`: {}",
					this.catalogName,
					Arrays.stream(filesToDelete).map(File::getName).collect(Collectors.joining(", "))
				);
				for (File file : filesToDelete) {
					Assert.isPremiseValid(file.delete(), "Failed to delete file `" + file.getAbsolutePath() + "`!");
				}
			}
		} catch (Exception ex) {
			log.warn(
				"Failed to purge obsolete files for catalog `{}`: {}",
				this.catalogName,
				ex.getMessage(),
				ex
			);
		}
	}

	/**
	 * Creates a task to export the catalog using the bootstrap record for the requested version or time.
	 *
	 * @param pastMoment the time to back up when no exact version is supplied, or null for the latest state
	 * @param catalogVersion the exact version to back up, or null to use the requested time or latest state
	 * @param includingWAL whether to include the write-ahead log
	 * @param onStart optional callback to pin the version when the backup starts
	 * @return the backup task
	 * @throws TemporalDataNotAvailableException when the requested version or time is outside the retained history
	 */
	@Nonnull
	@Override
	public ServerTask<?, FileForFetch> createBackupTask(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL,
		@Nullable LongFunction<CatalogVersionPin> onStart
	) throws TemporalDataNotAvailableException {
		// A backup is only as recent as the bootstrap record it copies, and it may be taken WITHOUT the write-ahead
		// log - in which case that record is the sole pointer to the data and a stale one silently yields an older
		// catalog rather than a broken one. Settle any outstanding checkpoint first. This also makes an explicitly
		// requested `catalogVersion` that was committed moments ago resolvable, instead of reading as not yet
		// existing.
		checkpoint();
		final CatalogBootstrap bootstrapRecord;
		if (catalogVersion != null) {
			bootstrapRecord = getCatalogBootstrapForSpecificVersion(catalogVersion);
		} else if (pastMoment != null) {
			bootstrapRecord = getCatalogBootstrapForSpecificMoment(
				this.storagePrefix, this.catalogStoragePath, this.bootstrapStorageSettings, pastMoment
			);
		} else {
			bootstrapRecord = this.bootstrapUsed;
		}
		return new BackupTask(
			this.catalogName, pastMoment, catalogVersion, includingWAL,
			bootstrapRecord, this.exportService, this,
			onStart
		);
	}

	@Nonnull
	@Override
	public ServerTask<?, FileForFetch> createFullBackupTask(
		@Nullable LongFunction<CatalogVersionPin> onStart
	) {
		// same reasoning as createBackupTask - the task captures the last checkpointed version on construction
		checkpoint();
		return new FullBackupTask(
			this.catalogName,
			this.exportService,
			this,
			onStart
		);
	}

	@Nonnull
	@Override
	public ProgressingFuture<Void> duplicateCatalog(
		@Nonnull String targetCatalogName,
		@Nonnull CatalogFolderId targetFolderId,
		@Nonnull StorageOptions storageOptions
	) throws DirectoryNotEmptyException, InvalidStoragePathException {
		// the folder was allocated by the engine and already exists, carrying nothing but its provisional
		// marker - which `holdsNoCatalogData` discounts, so the emptiness check below still passes
		final Path targetFolder = storageOptions.storageDirectory().resolve(targetFolderId.id());

		// verify target folder does not exist or is empty, create it
		verifyDirectory(targetFolder, true);

		// held from before the listing until the last file has been copied. What this reads cannot be described by
		// a version: it copies whatever `Files.walk` finds, generations no retained bootstrap record points at
		// included, and those are precisely what the deleters remove - so it holds the folder for the same reason
		// a full backup does. The two halves are also separated in time: the listing happens here, the copy runs
		// asynchronously once somebody executes the future below, and every file has to survive both moments
		final CatalogDirectoryReadHold directoryReadHold = acquireDirectoryReadHold();

		// collect all file paths into a collection and sort them
		final List<FileInfo> filesToCopy;
		try (Stream<Path> files = Files.walk(this.catalogStoragePath)) {
			filesToCopy = files
				.filter(Files::isRegularFile)
				.map(path -> {
					try {
						final String fileName = path.getFileName().toString();
						final String suffix = FileUtils.getFileExtension(fileName).orElse(null);
						final Integer suffixPriority = suffix == null ? null : ALLOWED_SUFFIXES_WITH_PRIORITY.get(
							"." + suffix);
						return suffixPriority == null ?
							null :
							new FileInfo(
								path,
								suffix,
								suffixPriority,
								Files.readAttributes(path, BasicFileAttributes.class)
									.creationTime()
									.toInstant()
							);
					} catch (IOException e) {
						throw new UnexpectedIOException(
							"Failed to read file attributes for `" + path + "`: " + e.getMessage(),
							"Failed to read file attributes!",
							e
						);
					}
				})
				.filter(Objects::nonNull)
				.sorted(
					Comparator.comparing(FileInfo::suffixPriority)
						.thenComparing(FileInfo::creationTime))
				.toList();
		} catch (IOException e) {
			// a listing that throws leaves no future behind, so this is the only place the hold can be given back.
			// Leaking it here would not delay reclamation for this catalog, it would end it - silently, because the
			// exception it rides out on looks perfectly handled to the caller
			directoryReadHold.close();
			throw new UnexpectedIOException(
				"Failed to collect files in source catalog directory: " + e.getMessage(),
				"Failed to collect files in source catalog directory!",
				e
			);
		} catch (RuntimeException e) {
			// the same, for the throw that does not come from the walk itself: reading a file's attributes fails
			// inside the mapping lambda and leaves as an `UnexpectedIOException`
			directoryReadHold.close();
			throw e;
		}

		final ProgressingFuture<Void> duplicationFuture = new ProgressingFuture<>(
			filesToCopy.size(),
			progressingFuture -> {
				try {
					int copiedFiles = 0;

					// iterate over prepared list of paths and copy files with catalog rename
					for (final FileInfo fileInfo : filesToCopy) {
						final Path sourceFile = fileInfo.path();
						final String originalFileName = sourceFile.getFileName().toString();
						final String targetFileName = getFileNameWithCatalogRename(
							originalFileName, targetCatalogName
						);
						final Path targetFile = targetFolder.resolve(targetFileName);

						Files.copy(sourceFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
						progressingFuture.updateProgress(++copiedFiles);
					}

					// create restoration flag, so that the schema name is adapted automatically after activation
					Assert.isPremiseValid(
						targetFolder.resolve(RESTORE_FLAG).toFile().createNewFile(),
						() -> new UnexpectedIOException(
							"Unexpected exception occurred while duplicating catalog " + targetCatalogName + ": unable to create restore flag file!",
							"Unexpected exception occurred while duplicating catalog - unable to create restore flag file!"
						)
					);

					return null;
				} catch (IOException e) {
					throw new UnexpectedIOException(
						"Failed to duplicate catalog: " + e.getMessage(),
						"Failed to duplicate catalog!",
						e
					);
				} finally {
					// the copy is done with the folder whether it finished it or threw half-way through
					directoryReadHold.close();
				}
			}
		);
		// and the same hold again for the future that is never executed at all - cancelled before it started, or
		// completed by a caller that gave up on it. The lease is idempotent, so the body's own release and this one
		// cannot both take effect; what must not happen is neither of them doing so
		duplicationFuture.whenComplete((result, throwable) -> directoryReadHold.close());
		return duplicationFuture;
	}

	@Override
	public void verifyIntegrity() {
		// both assertions below are "the catalog is fully checkpointed" assertions, and callers follow this method
		// with `purgeAllObsoleteFiles()` - so settle any outstanding checkpoint first. Purging write-ahead log files
		// covering versions whose bootstrap record was never written would throw away the only record of them.
		checkpoint();
		Assert.isPremiseValid(
			getCatalogHeader(this.bootstrapUsed.catalogVersion()).version() == this.bootstrapUsed.catalogVersion(),
			"Catalog version mismatch! Expected `" + this.bootstrapUsed.catalogVersion() + "` but found `" + getCatalogHeader(
				this.bootstrapUsed.catalogVersion()).version() + "`!"
		);
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		// a log without a transaction says nothing about the version as long as the published state has not processed
		// any either - the process died before the first commit after going live was written
		final boolean logNotUsedYet = theCatalogWal != null && theCatalogWal.getLastWrittenVersion() == -1L &&
			getCatalogHeader(this.bootstrapUsed.catalogVersion()).walFileReference() == null;
		if (theCatalogWal != null && !logNotUsedYet) {
			Assert.isPremiseValid(
				theCatalogWal.getLastWrittenVersion() == this.bootstrapUsed.catalogVersion(),
				"Catalog WAL version mismatch! Expected `" + this.bootstrapUsed.catalogVersion() + "` but found `" + theCatalogWal.getLastWrittenVersion() + "`!"
			);
		}
	}

	@Nonnull
	@Override
	public StoragePartFootprint[] measureStoragePartComposition() {
		// the catalog's own data store - schemas and catalog-level indexes. Collections keep their records in their
		// own data stores and are asked separately, so nothing here is summed across them
		return getStoragePartPersistenceService(this.bootstrapUsed.catalogVersion()).measureStoragePartComposition();
	}

	@Nonnull
	@Override
	public VolatileDataFootprint measureVolatileData() {
		// the catalog's own data store only - the catalog-wide figure adds every collection's, which the engine sums
		return getStoragePartPersistenceService(this.bootstrapUsed.catalogVersion()).measureVolatileData();
	}

	@Nullable
	@Override
	public DurabilitySnapshot measureDurability() {
		// null coordinator means every round checkpoints inline - there is no fence, so there is nothing to describe
		// rather than a fence of depth zero; the caller turns that into an explicit "feature disabled"
		return this.checkpointCoordinator == null ? null : this.checkpointCoordinator.describeDurability();
	}

	@Nonnull
	@Override
	public CatalogFragmentationSnapshot measureFragmentation() {
		// one snapshot of the mutable bootstrap reference drives the whole measurement - re-reading it per file or
		// per store could straddle a compaction and mix two generations' notions of "current"
		final CatalogBootstrap bootstrap = this.bootstrapUsed;
		final long catalogVersion = bootstrap.catalogVersion();
		final DataStoreGenerations generations = describeDataStoreGenerations(bootstrap);

		// ONE listing feeds both halves of this answer: the byte classification below, and the file lengths the
		// compaction predicate is evaluated against. Letting the forecast read those lengths itself would cost a
		// `stat` per data store that this listing has already paid for, and would let the reported waste and the
		// reported eligibility describe two different moments of a file that is being appended to
		final File[] files = this.catalogStoragePath.toFile().listFiles();
		// the *prefix*, not the catalog name: the two diverge after a rename or a `replaceCatalog`, and every file
		// name the measurement matches on is built from the former
		final CatalogStorageFootprint footprint = files == null ?
			CatalogStorageFootprintMeasurer.measure(this.storagePrefix, this.catalogStoragePath, generations) :
			CatalogStorageFootprintMeasurer.measure(this.storagePrefix, files, generations);
		// keyed by name, restricted to the current generation of each store - the only files a forecast applies to.
		// A directory that could not be listed leaves this empty, and every store falls back to reading its own
		// length rather than being forecast against a length of zero
		final Map<String, Long> currentFileLengths = CollectionUtils.createHashMap(
			generations.currentDataStoreFiles().size()
		);
		if (files != null) {
			for (final File file : files) {
				if (file.isFile() && generations.currentDataStoreFiles().contains(file.getName())) {
					currentFileLengths.put(file.getName(), file.length());
				}
			}
		}

		// one clock reading drives every store's cadence gate and every projection, so the forecasts cannot be
		// anchored at moments that differ by however long the loop takes
		final long nowMillis = getNowEpochMillis();
		final CompactionForecast catalogDataStoreForecast = forecastCompaction(
			getStoragePartPersistenceService(catalogVersion).getOffsetIndex(),
			currentFileLengths.get(getCatalogDataStoreFileName(this.storagePrefix, bootstrap.catalogFileIndex())),
			this.storageSettings,
			this.lastCatalogCompactionAtMillis,
			nowMillis
		);
		CompactionForecast totalForecast = catalogDataStoreForecast;
		for (final CollectionFileReference reference : getCatalogHeader(catalogVersion).getEntityTypeFileIndexes()) {
			final DefaultEntityCollectionPersistenceService collectionService =
				this.entityCollectionPersistenceServices.get(reference);
			// a collection this catalog does not hold open cannot be forecast and is left out rather than guessed at
			if (collectionService != null) {
				totalForecast = totalForecast.plus(
					collectionService.measureCompactionForecast(
						nowMillis,
						currentFileLengths.get(
							getEntityCollectionDataStoreFileName(
								reference.entityType(), reference.entityTypePrimaryKey(), reference.fileIndex()
							)
						)
					)
				);
			}
		}
		return new CatalogFragmentationSnapshot(footprint, catalogDataStoreForecast, totalForecast);
	}

	@Nonnull
	@Override
	public CatalogStorageFootprint measureStorageFootprint() {
		// the *prefix*, not the catalog name - see `measureFragmentation` for why the two cannot be used
		// interchangeably here
		return CatalogStorageFootprintMeasurer.measure(
			this.storagePrefix,
			this.catalogStoragePath,
			describeDataStoreGenerations(this.bootstrapUsed)
		);
	}

	/**
	 * Collects what a loaded catalog knows about its own data store files and cannot be recovered from the directory
	 * listing alone - which generation of each store is current, and how much of it the offset index reports as live.
	 *
	 * Shared by {@link #measureStorageFootprint()} and {@link #measureFragmentation()} so that the two cannot disagree
	 * about which generation is current; both pass in the same bootstrap snapshot for the same reason.
	 *
	 * @param bootstrap the snapshot of the mutable bootstrap reference this measurement is anchored at
	 * @return the generations, for the classifier to attribute the listing with
	 */
	@Nonnull
	private DataStoreGenerations describeDataStoreGenerations(@Nonnull CatalogBootstrap bootstrap) {
		final long catalogVersion = bootstrap.catalogVersion();
		final int currentCatalogFileIndex = bootstrap.catalogFileIndex();
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = getCatalogHeader(
			catalogVersion
		);
		final Collection<CollectionFileReference> collectionReferences = catalogHeader.getEntityTypeFileIndexes();

		// the data store files the header currently points at. Their bytes split into live and waste; every other
		// data store file of the same kind is a superseded generation
		final Set<String> currentDataStoreFiles = CollectionUtils.createHashSet(collectionReferences.size() + 1);
		// ... and the size their offset index reports as active. Only an *open* service can answer that, so
		// a collection whose service this catalog does not hold is simply absent here and its current file falls
		// through to the unaccounted remainder rather than being guessed at
		final Map<String, Long> activeSizeByCurrentFile = CollectionUtils.createHashMap(
			collectionReferences.size() + 1
		);
		// the current generation index of every collection, keyed by entity type primary key - which is what
		// a collection file name carries, so an obsolete generation can be recognised without parsing the type
		final Map<Integer, Integer> currentIndexByEntityTypePrimaryKey = CollectionUtils.createHashMap(
			collectionReferences.size()
		);

		final String currentCatalogFile = getCatalogDataStoreFileName(this.storagePrefix, currentCatalogFileIndex);
		currentDataStoreFiles.add(currentCatalogFile);
		activeSizeByCurrentFile.put(
			currentCatalogFile,
			getStoragePartPersistenceService(catalogVersion).getOffsetIndex().getTotalActiveSize()
		);
		for (final CollectionFileReference reference : collectionReferences) {
			final String currentCollectionFile = getEntityCollectionDataStoreFileName(
				reference.entityType(), reference.entityTypePrimaryKey(), reference.fileIndex()
			);
			currentDataStoreFiles.add(currentCollectionFile);
			currentIndexByEntityTypePrimaryKey.put(reference.entityTypePrimaryKey(), reference.fileIndex());
			final DefaultEntityCollectionPersistenceService collectionService =
				this.entityCollectionPersistenceServices.get(reference);
			if (collectionService != null) {
				activeSizeByCurrentFile.put(
					currentCollectionFile,
					collectionService.getStoragePartPersistenceService().getOffsetIndex().getTotalActiveSize()
				);
			}
		}

		return new DataStoreGenerations(
			currentCatalogFileIndex,
			currentDataStoreFiles,
			activeSizeByCurrentFile,
			currentIndexByEntityTypePrimaryKey,
			this.obsoleteFileMaintainer.getMaintainedFileVersions(),
			this.obsoleteFileMaintainer.getActiveReaderFloor()
		);
	}

	/**
	 * Releases whatever the load constructor has opened when one of its steps throws, so that a load the engine
	 * retries - the loop driven by {@link CatalogRequiresUpgradeException}, for one - does not leak file handles
	 * per cycle.
	 *
	 * Cannot reuse the full {@link #close()}, because some final fields (such as
	 * {@code entityCollectionPersistenceServices}) are assigned only late in the constructor and would trip a
	 * NullPointerException on an early failure. A resource that the configuration may leave out or that a failed step
	 * may not have reached yet is checked before it is closed; the obsolete file maintainer, the output keeper and the
	 * off-heap memory manager are closed unchecked, because both constructors assign them before any step that can
	 * end here.
	 */
	@SuppressWarnings("ConstantValue")
	private void closeOnConstructorFailure() {
		// A guard submitted during load may already be running. Fence it out before closing the files it uses.
		this.historyHorizonLock.lock();
		try {
			this.closed = true;
		} finally {
			this.historyHorizonLock.unlock();
		}
		// File handles take interruptible locks to close, so preserve the caller's interrupt across cleanup.
		final boolean interrupted = Thread.interrupted();
		try {
			if (this.timeTravelSizeGuardTask != null) {
				IOUtils.closeQuietly(this.timeTravelSizeGuardTask::close);
			}
			if (this.checkpointCoordinator != null) {
				IOUtils.closeQuietly(this.checkpointCoordinator::close);
			}
			final CatalogWriteAheadLog openedWal = this.catalogWal;
			if (openedWal != null) {
				IOUtils.closeQuietly(openedWal::close);
			}
			IOUtils.closeQuietly(this.obsoleteFileMaintainer::close);
			if (this.catalogStoragePartPersistenceService != null) {
				IOUtils.closeQuietly(
					this.catalogStoragePartPersistenceService
						.values()
						.stream()
						.map(service -> (ExceptionThrowingRunnable) service::close)
						.toArray(ExceptionThrowingRunnable[]::new)
				);
				this.catalogStoragePartPersistenceService.clear();
			}
			final BootstrapWriteOnlyFileHandle handle =
				this.bootstrapWriteHandle == null ? null : this.bootstrapWriteHandle.get();
			if (handle != null) {
				IOUtils.closeQuietly(handle::close);
			}
			IOUtils.closeQuietly(this.observableOutputKeeper::close, this.offHeapMemoryManager::close);
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * Opens the storage of a collection that has just been compacted and registers it, unless this service has been
	 * closed meanwhile.
	 *
	 * A compaction runs inside a collection write, and the termination of a warming-up catalog does not wait for the
	 * collection writes of a flush still in progress - so a compaction can finish after {@link #close()} has closed
	 * and dropped every registered collection storage, and a storage registered then would keep its file handles open
	 * for the life of the process. The new storage is therefore opened and registered under
	 * {@link #historyHorizonLock}, which `close()` flips {@link #closed} under: either it is registered before the
	 * flip and `close()` closes it with the rest, or the flip came first and nothing is opened at all. The refusal
	 * throws before the caller parks the retirement of the old file, which stays where the published record names
	 * it; no published record names the compacted file, so a refused compaction leaves only unreferenced bytes.
	 *
	 * The storage is opened under the lock rather than opened first and closed when it turns out not to be needed:
	 * every storage of one file shares that file's output in {@link #observableOutputKeeper}, so closing a second
	 * storage would close the output of the one already registered, even in the middle of its write. The price is
	 * that the open, which reads the offset index of the compacted file, delays the version pins and releases of
	 * sessions once per compaction. It adds no lock order: the constructor takes only locks of the objects it
	 * creates, and nothing that holds a bin of {@link #entityCollectionPersistenceServices} waits for the lock.
	 *
	 * @param compactedReference the file reference of the compacted collection storage
	 * @param catalogVersion     the catalog version the compaction ran at
	 * @param compactedHeader    the header the compaction wrote
	 * @return the registered storage - the one already registered under the same reference, when there is one
	 * @throws InstanceTerminatedException when this service has been closed meanwhile
	 */
	@Nonnull
	private DefaultEntityCollectionPersistenceService registerCompactedCollection(
		@Nonnull CollectionFileReference compactedReference,
		long catalogVersion,
		@Nonnull EntityCollectionFileHeader compactedHeader
	) {
		this.historyHorizonLock.lock();
		try {
			if (this.closed) {
				throw new InstanceTerminatedException("catalog `" + this.catalogName + "` storage");
			}
			return this.entityCollectionPersistenceServices.computeIfAbsent(
				compactedReference,
				reference -> new DefaultEntityCollectionPersistenceService(
					catalogVersion,
					this.catalogName,
					this.catalogStoragePath,
					compactedHeader,
					this.storageSettings,
					this.offHeapMemoryManager,
					this.observableOutputKeeper,
					this.recordTypeRegistry,
					this.checkpointCoordinator
				)
			);
		} finally {
			this.historyHorizonLock.unlock();
		}
	}

	@Override
	public void close() {
		// The flag is flipped under the horizon lock, and that is what makes the `closed` checks in
		// `enforceTimeTravelSizeLimit` and `advanceHistoryHorizon` conclusive rather than best-effort: both read it
		// while holding this same lock, so a run that observes an open service cannot have the service closed
		// underneath it half-way through. Closing the guard task is `cancel(false)` and does not stop a run that has
		// already begun - and a run that gets as far as trimming the bootstrap file swaps in a fresh write handle
		// that nothing will ever close, concurrently with the teardown below closing the old one.
		// Only the flag is set under the lock - no teardown work happens beneath it, so no lock order is created
		final boolean alreadyClosed;
		this.historyHorizonLock.lock();
		try {
			alreadyClosed = this.closed;
			this.closed = true;
		} finally {
			this.historyHorizonLock.unlock();
		}
		if (!alreadyClosed) {
			// Retirements still parked here name files the LAST PUBLISHED bootstrap record may still reach, because
			// the round that would have superseded them never published. Dropping them unrun leaves the compacted
			// generation as dead space and keeps the catalog loadable; running them would delete the very files a
			// reload follows.
			// the guard only ever reads and reclaims history, and the flag above has fenced it out by now
			if (this.timeTravelSizeGuardTask != null) {
				IOUtils.closeQuietly(this.timeTravelSizeGuardTask::close);
			}
			// stop the ticker and settle the debt before anything is torn down: no service may go away still owing
			// a device flush, or the bytes it wrote would depend on the operating system getting round to them.
			//
			// A checkpoint owed by the last round is published first. That round already built the bootstrap record
			// and left the index at its own version, so this publishes a state that is by construction complete -
			// it does not wait for anything, and it does not drain: `TransactionManager#close` fails pending
			// transactions rather than finishing them, so newer versions may still be missing and the write-ahead
			// log remains the authority on them. What it buys is that a clean restart resumes from here instead of
			// replaying from whichever checkpoint the ticker last happened to reach. Nothing is written when no
			// checkpoint is owed, which is the case whenever the round that just finished checkpointed itself.
			if (this.checkpointCoordinator != null) {
				try {
					// ordered before the WAL is closed: publishing also tells the log how far it has been processed
					this.checkpointCoordinator.checkpointIfOwed();
				} catch (RuntimeException ex) {
					// shutdown must not be aborted by this - the state stays crash-consistent either way, the next
					// start simply replays more of the write-ahead log than it would have needed to
					log.error(
						"Final checkpoint of catalog `{}` failed - the next start will resume from the previous " +
							"checkpoint and replay the remainder from the write-ahead log!",
						this.catalogName, ex
					);
				}
				try {
					this.checkpointCoordinator.forcePendingSyncs();
				} catch (RuntimeException ex) {
					// deliberately NOT quiet: shutdown must not be aborted by this, but a final device flush that
					// failed means bytes this service wrote may never reach the disk, and an operator who is never
					// told cannot know that the catalog needs its write-ahead log to come back whole
					log.error(
						"Final device flush of catalog `{}` failed - data written since the last checkpoint may not " +
							"have reached the disk and will have to be replayed from the write-ahead log!",
						this.catalogName, ex
					);
				}
				IOUtils.closeQuietly(this.checkpointCoordinator::close);
			}
			// dropped only now: the final checkpoint above releases the retirements its record supersedes, and what
			// is still parked after it belongs to rounds that never published
			this.unpublishedRetirements.clear();
			// close WAL
			final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
			if (theCatalogWal != null) {
				this.walWriteLock.lock();
				try {
					IOUtils.closeQuietly(theCatalogWal::close);
				} finally {
					this.walWriteLock.unlock();
				}
			}
			// close all services
			IOUtils.closeQuietly(
				this.entityCollectionPersistenceServices
					.values()
					.stream()
					.map(service -> (ExceptionThrowingRunnable) service::close)
					.toArray(ExceptionThrowingRunnable[]::new)
			);
			this.entityCollectionPersistenceServices.clear();
			// close current file offset index
			IOUtils.closeQuietly(
				this.catalogStoragePartPersistenceService
					.values()
					.stream()
					.map(service -> (ExceptionThrowingRunnable) service::close)
					.toArray(ExceptionThrowingRunnable[]::new)
			);
			this.catalogPersistenceServiceVersions = ArrayUtils.EMPTY_LONG_ARRAY;
			this.catalogStoragePartPersistenceService.clear();
			// close bootstrap file
			final BootstrapWriteOnlyFileHandle bootstrapWriteOnlyFileHandle = this.bootstrapWriteHandle.get();
			if (bootstrapWriteOnlyFileHandle != null) {
				IOUtils.closeQuietly(
					bootstrapWriteOnlyFileHandle::close
				);
			}
			// close off heap manager, maintainer and observable output keeper
			IOUtils.closeQuietly(
				// close off heap manager
				this.offHeapMemoryManager::close,
				// purge obsolete files
				this.obsoleteFileMaintainer::close,
				// close observable output keeper
				this.observableOutputKeeper::close
			);
		}
	}

	@Override
	public void catalogConsumersLeft(
		long lastKnownMinimalActiveVersionRead,
		long lastKnownMinimalActiveVersionWritten
	) {
		final long lastKnownMinimalActiveVersion = Math.min(
			lastKnownMinimalActiveVersionRead,
			lastKnownMinimalActiveVersionWritten
		);
		// recorded first, so the clamp below is computed against the floor this very departure just raised rather than
		// against the one it supersedes
		this.obsoleteFileMaintainer.catalogConsumersLeft(
			lastKnownMinimalActiveVersionRead,
			lastKnownMinimalActiveVersionWritten
		);
		// This is a **deleter too**, even though it unlinks nothing: releasing a version's offset-index roots makes
		// that version unreadable through the shared services just as surely as deleting its file would, and it does
		// so silently - `Roots.floorIndex` clamps a request below everything retained to the oldest root it still has,
		// so the read succeeds and returns a *different, newer* state. A backup of the current data resolves each
		// collection separately through those very services, so it would write an archive stitched together from
		// several versions and label it with the one it started from.
		//
		// Departure reports cannot express what has to be kept: they say "everyone at or below V has left", which only
		// ever rises, while the thing that needs protecting is a consumer that arrived on a version and is still
		// standing on it. That is exactly what the retention floor is, so this clamps by it like every other deleter.
		// It costs nothing in the ordinary case - every session pins the version it registered at, so the pin floor
		// tracks the departure floor - and it costs the roots accumulated during a backup while one is running.
		//
		// Sampled and applied under the horizon lock, the same fence `catalogVersionPinned` and `advanceHistoryHorizon`
		// use, so a pin cannot land in the middle of the release. The lock is already taken further down this same
		// call path by `retentionStateChanged`, so this adds no new blocking to session close.
		this.historyHorizonLock.lock();
		try {
			final long releasableHistoryVersion = clampToRetentionFloor(lastKnownMinimalActiveVersion);
			this.catalogStoragePartPersistenceService.values().forEach(
				it -> it.purgeHistoryOlderThan(releasableHistoryVersion));
			// both arguments are the already clamped floor - the collection services only take the minimum of the two
			// and the clamp above has already resolved it
			this.entityCollectionPersistenceServices.values()
				.forEach(
					it -> it.catalogConsumersLeft(releasableHistoryVersion, releasableHistoryVersion)
				);
		} finally {
			this.historyHorizonLock.unlock();
		}
		// the departure just published a new active-reader floor, which is the other half of the retention floor. This
		// is reported *after* the maintainer has recorded it, so the drained request is clamped against the new value
		// rather than the one that refused it
		retentionStateChanged();
	}

	@Override
	public void catalogVersionPinned(long catalogVersion) {
		// taken under the horizon lock so that a pin and a horizon advance can never interleave: either the pin lands
		// first and `advanceHistoryHorizon` observes it when it samples the retention floor, or the advance completes
		// first and the caller - which must re-verify its version is still reachable once the pin is in place - sees
		// that it lost. A pin registered outside this lock can be taken against a version whose files are being
		// deleted at that very moment, which is how a point-in-time backup loses the data underneath it.
		// The lock is uncontended unless time travel is enabled, which is opt-in and off by default.
		this.historyHorizonLock.lock();
		try {
			this.obsoleteFileMaintainer.catalogVersionPinned(catalogVersion);
		} finally {
			this.historyHorizonLock.unlock();
		}
	}

	/**
	 * Returns the lowest catalog version any consumer still holds - the floor every reclamation is clamped to, or
	 * `-1` when nothing is held at all.
	 *
	 * Package-private so a test can assert that a pin was taken and released without reaching into the maintainer.
	 *
	 * @return the current retention floor
	 */
	long getRetentionFloor() {
		return this.obsoleteFileMaintainer.getRetentionFloor();
	}

	/**
	 * Returns the catalog version of the oldest bootstrap record still retained on disk - the lower end of the window
	 * time travel can currently reach. Read under the horizon lock, because the driver that trims history replaces the
	 * very file this reads.
	 *
	 * A consumer that needs the whole retained window rather than one particular version - a full backup copies every
	 * file in the catalog folder - pins this value for its lifetime, which clamps every reclamation down to it through
	 * {@link #clampToRetentionFloor(long)} and so freezes the history the backup is walking. Reading it a moment before
	 * the pin is taken errs in the safe direction: the horizon only ever rises, so a stale value can only be lower than
	 * the truth, and pinning lower merely holds back more than necessary.
	 *
	 * @return the oldest retained catalog version, or {@link #getLastCatalogVersion()} when no bootstrap record can be
	 * read at all
	 */
	public long getOldestRetainedCatalogVersion() {
		this.historyHorizonLock.lock();
		try {
			return readFirstCatalogBootstrap()
				.map(CatalogBootstrap::catalogVersion)
				.orElseGet(this::getLastCatalogVersion);
		} finally {
			this.historyHorizonLock.unlock();
		}
	}

	@Override
	public void catalogVersionReleased(long catalogVersion) {
		this.obsoleteFileMaintainer.catalogVersionReleased(catalogVersion);
		// a released pin can only lower what is in use, so whatever the floor refused may now be affordable
		retentionStateChanged();
	}

	@Override
	public boolean isNew() {
		// if the service is new (not yet stored) there should be only one value in the map
		return this.catalogStoragePartPersistenceService.values()
			.stream()
			.anyMatch(OffsetIndexStoragePartPersistenceService::isNew);
	}

	@Override
	public boolean isClosed() {
		return this.closed;
	}

	@Override
	public void flushTrappedUpdates(
		long catalogVersion,
		@Nonnull TrappedChanges trappedChanges,
		@Nonnull IntConsumer trappedUpdatedProgress
	) {
		final int[] counter = {0};
		final int division = Math.max(200, trappedChanges.getTrappedChangesCount() / 100);

		// now store all the entity trapped updates
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		final Iterator<StoragePart> it = trappedChanges.getTrappedChangesIterator();
		while (it.hasNext()) {
			final StoragePart storagePart = it.next();
			if (storagePart instanceof RemovedStoragePart removedStoragePart) {
				storagePartPersistenceService.removeStoragePart(
					catalogVersion,
					removedStoragePart.getStoragePartPKOrElseThrowException(),
					removedStoragePart.containerType()
				);
			} else if (storagePart instanceof DeferredRemovalStoragePart deferredRemoval) {
				// a removal whose primary key can only be resolved store-side (e.g. a freed granular
				// GlobalUniqueIndex leaf page whose streamId is a compressor dictionary id) — resolve it against the
				// live compressor and remove it. The read-only view suffices: the stream was registered when the page
				// was first written. Mirrors the entity-collection flush drain.
				final long removedPartPK = deferredRemoval.computeUniquePartIdAndSet(
					storagePartPersistenceService.getReadOnlyKeyCompressor()
				);
				storagePartPersistenceService.removeStoragePart(
					catalogVersion, removedPartPK, deferredRemoval.removedContainerType()
				);
			} else {
				storagePartPersistenceService.putStoragePart(catalogVersion, storagePart);
			}

			// Increment the counter and update progress every X items
			if (++counter[0] % division == 0) {
				trappedUpdatedProgress.accept(counter[0]);
			}
		}

		// Final progress update if there are remaining items
		if (counter[0] % division != 0) {
			trappedUpdatedProgress.accept(counter[0]);
		}
	}

	/**
	 * Creates new instance of the catalog offset index storage part persistence service for the specified catalog
	 * version (header).
	 *
	 * @param catalogBootstrap the catalog header
	 * @return the new instance of the catalog offset index storage part persistence service
	 */
	@Nonnull
	public CatalogOffsetIndexStoragePartPersistenceService createCatalogOffsetIndexStoragePartService(
		@Nonnull CatalogBootstrap catalogBootstrap
	) {
		return CatalogOffsetIndexStoragePartPersistenceService.create(
			this.catalogName,
			this.catalogStoragePath.resolve(
				getCatalogDataStoreFileName(this.storagePrefix, catalogBootstrap.catalogFileIndex())),
			this.storageSettings,
			catalogBootstrap,
			this.recordTypeRegistry,
			this.offHeapMemoryManager,
			this.observableOutputKeeper,
			VERSIONED_KRYO_FACTORY,
			nonFlushedBlock -> this.reportNonFlushedContents(this.catalogName, nonFlushedBlock),
			oldestRecordTimestamp -> reportOldestHistoricalRecord(this.catalogName, oldestRecordTimestamp.orElse(null)),
			this.checkpointCoordinator
		);
	}

	/**
	 * Creates new instance of the entity collection persistence service for the specified entity type.
	 *
	 * @param entityCollectionHeader the entity collection header
	 * @return the new instance of the entity collection persistence service
	 */
	@Nonnull
	public DefaultEntityCollectionPersistenceService createEntityCollectionPersistenceService(
		@Nonnull EntityCollectionFileHeader entityCollectionHeader
	) {
		return new DefaultEntityCollectionPersistenceService(
			this.bootstrapUsed.catalogVersion(),
			this.catalogName,
			this.catalogStoragePath,
			entityCollectionHeader,
			this.storageSettings,
			this.offHeapMemoryManager,
			this.observableOutputKeeper,
			this.recordTypeRegistry,
			this.checkpointCoordinator
		);
	}

	/**
	 * Creates and returns a new Checksum instance based on the storage settings.
	 *
	 * @return a non-null Checksum object configured according to the storage settings
	 */
	@Nonnull
	public Checksum createChecksum() {
		return this.storageSettings.createChecksum();
	}

	/**
	 * Creates the coordinator that defers the data file device flush to an interval, or returns null when every
	 * round is to checkpoint on its own.
	 *
	 * There is nothing to defer when {@link StorageOptions#syncWrites()} is off - the writes never reach the device
	 * on that setting anyway - so the two options stay orthogonal instead of one silently re-enabling the other.
	 *
	 * @param catalogName     name of the catalog, for observability
	 * @param storageSettings settings carrying both the interval and the sync-writes switch
	 * @param scheduler       scheduler used to arm the ticker
	 * @return the coordinator, or null to checkpoint at the end of every round
	 */
	@Nullable
	private CheckpointCoordinator createCheckpointCoordinator(
		@Nonnull String catalogName,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler
	) {
		final long checkpointInterval = storageSettings.checkpointIntervalInMillis();
		return checkpointInterval > 0 && storageSettings.syncWrites() ?
			new CheckpointCoordinator(
				catalogName, checkpointInterval, scheduler, this.checkpointLock, this::performDeferredCheckpoint
			) :
			null;
	}

	/**
	 * Makes everything written so far durable and writes the bootstrap record that points at it, if a checkpoint is
	 * still owed. Does nothing when checkpointing happens at the end of every round.
	 *
	 * Callers are the operations that need the on-disk catalog to be **self-sufficient** rather than merely
	 * crash-consistent - notably a backup, which may be taken without the write-ahead log, leaving the bootstrap
	 * record as the only pointer to the data. A stale pointer there does not produce a corrupt backup; it produces a
	 * silently **older** one, which is worse for being plausible.
	 */
	public void checkpoint() {
		if (this.checkpointCoordinator != null) {
			this.checkpointCoordinator.checkpointIfOwed();
		}
	}

	/**
	 * Returns the write-ahead log this catalog appends to, or `null` when the catalog has never gone live and so
	 * has no log at all.
	 *
	 * Exposed for tests that need the log's own draining seam rather than a wait: reclaiming a rotated log file is
	 * scheduled work, so a test that merely commits transactions and then looks at the directory is polling for
	 * something it could instead ask for. Production code reaches the log through the fields that already hold it.
	 *
	 * @return the catalog's write-ahead log, or `null` when none exists yet
	 */
	@Nullable
	public CatalogWriteAheadLog getCatalogWal() {
		return this.catalogWal;
	}

	/**
	 * Publishes a relabel: writes the catalog header carrying the incoming name, appends a bootstrap record pointing at
	 * it and settles any checkpoint an earlier round still owes.
	 *
	 * Runs under {@link #checkpointLock}, because the record written here has to stay the last one in the bootstrap
	 * file, which is read back by position. The ticker publishes the record it owes from another thread, and without
	 * the lock a ticker arriving while this thread forces the device flushes at the fence picks that record up, queues
	 * on {@link #bootstrapWriteLock} and writes it behind this one. Both records name the same version, so the version
	 * cannot tell them apart, and the service reopened by {@link #replaceWith} finds the former name in the header.
	 * `CatalogHandoverCheckpointRaceTest` forces that interleaving and fails when the lock is dropped.
	 *
	 * The lock ends here rather than around the whole handover because no checkpoint has anything left to publish by
	 * then: the debt is settled, so a ticker or a backup that waited for the lock finds nothing owed, and so does
	 * {@link #close()}.
	 *
	 * @param storagePartPersistenceService the persistence service of the catalog offset index
	 * @param catalogHeader                 the header being relabelled
	 * @param newCatalogVersion             the version the header and the bootstrap record are written at
	 * @param catalogNameToBeReplaced       the incoming name of the catalog
	 * @param dataStoreMemoryBuffer         the buffer the catalog offset index is flushed through
	 */
	private void publishRelabelledHeader(
		@Nonnull CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService,
		@Nonnull CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader,
		long newCatalogVersion,
		@Nonnull String catalogNameToBeReplaced,
		@Nonnull DataStoreMemoryBuffer dataStoreMemoryBuffer
	) {
		this.checkpointLock.lock();
		try {
			storagePartPersistenceService.writeCatalogHeader(
				STORAGE_PROTOCOL_VERSION,
				newCatalogVersion,
				this.catalogStoragePath,
				catalogHeader.walFileReference(),
				catalogHeader.collectionFileIndex(),
				catalogHeader.catalogId(),
				catalogNameToBeReplaced,
				catalogHeader.catalogState(),
				catalogHeader.lastEntityCollectionPrimaryKey()
			);

			// the files are not renamed, so this service keeps the prefix they already carry and the record lands in
			// the same bootstrap file, under the name a reload derives from that prefix
			// Built on the newest record there is, written or deferred - a compaction inside a deferred round bumped
			// the file index in that record while `bootstrapUsed` still names the file from before it, and a record
			// built on the older one publishes that stale file index next to the new offset index location. It must
			// not compact either: the relabel moves no data, and a compaction here would copy into a file name that
			// a round at this very version (or the deferred one) already took.
			final CatalogBootstrap deferredBootstrap = this.deferredCheckpointBootstrap;
			writeCatalogBootstrap(
				newCatalogVersion,
				prepareBootstrap(
					newCatalogVersion,
					(deferredBootstrap == null ? this.bootstrapUsed : deferredBootstrap).catalogFileIndex(),
					getNowEpochMillis(),
					dataStoreMemoryBuffer,
					false
				)
			);

			// A checkpoint owed by an earlier round still holds a prepared record addressing the root as it was BEFORE
			// the header written above, and the `close()` in `replaceWith` publishes whatever is owed. The bootstrap
			// file is read back by position - `getLastCatalogBootstrap` takes the last record in
			// the file, whatever version it names - so that older pointer would land after the one just written and
			// the service reopened at the end of `replaceWith` would load the catalog under the name it had before the
			// rename. Discarding it is right on the merits rather than merely expedient: the record written above
			// already did what the owed checkpoint was for, since `prepareBootstrap` flushed the offset index and
			// `writeCatalogBootstrap` forced the pending syncs at its fence - and it scheduled the time travel size
			// guard after publishing, so the history this record reveals is still accounted for and the discard drops a
			// duplicate publication rather than the bookkeeping that rides along with it. Skipping `walProcessedUntil`
			// is harmless: the marker only decides which rotated-out log files may be deleted, so at worst they stay on
			// disk for longer, and the reopened service seeds its own marker from the version of this record. The
			// field is only ever set together with the coordinator's own debt, so it is the exact condition, and
			// settling it keeps the cadence gauge honest - reporting a completion when nothing was owed would fill it
			// with samples no checkpoint produced. Holding `checkpointLock` is what makes the discard sound: no ticker
			// or backup can have picked the record up between the write above and this line.
			if (this.deferredCheckpointBootstrap != null) {
				this.deferredCheckpointBootstrap = null;
				Objects.requireNonNull(this.checkpointCoordinator).noteCheckpointCompleted();
			}
		} finally {
			this.checkpointLock.unlock();
		}
	}

	/**
	 * Publishes the checkpoint a previous round deferred: writes the bootstrap record that round already built and
	 * lets the write-ahead log know it may stop retaining everything up to it.
	 *
	 * Deliberately does **nothing** to the catalog offset index. The round that deferred left the index at its own
	 * version and built the matching record; all that is left here is to make the bytes durable - which happens at
	 * the fence inside {@link #writeCatalogBootstrap} - and publish the pointer. That is what makes this callable
	 * from the ticker or a backup thread while another round is in flight.
	 *
	 * Runs under the coordinator's lock, and only when a checkpoint is genuinely owed.
	 */
	private void performDeferredCheckpoint() {
		final CatalogBootstrap preparedBootstrap = Objects.requireNonNull(
			this.deferredCheckpointBootstrap,
			"A checkpoint is owed but no bootstrap record was prepared for it!"
		);
		final long catalogVersion = preparedBootstrap.catalogVersion();
		this.bootstrapUsed = writeCatalogBootstrap(catalogVersion, preparedBootstrap);
		this.deferredCheckpointBootstrap = null;
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal != null) {
			theCatalogWal.walProcessedUntil(catalogVersion);
		}
		Objects.requireNonNull(this.checkpointCoordinator).noteCheckpointCompleted();
	}

	/**
	 * Records a bootstrap in the catalog.
	 *
	 * @param catalogVersion        the version of the catalog
	 * @param catalogFileIndex      the index of the catalog file
	 * @param dataStoreMemoryBuffer the data store memory buffer
	 * @return the recorded CatalogBootstrap object
	 */
	@Nonnull
	CatalogBootstrap recordBootstrap(
		long catalogVersion,
		int catalogFileIndex,
		@Nullable DataStoreMemoryBuffer dataStoreMemoryBuffer
	) {
		return recordBootstrap(catalogVersion, catalogFileIndex, getNowEpochMillis(), dataStoreMemoryBuffer);
	}

	/**
	 * Records a bootstrap in the catalog: builds the record and immediately writes it.
	 *
	 * Callers that must not publish the pointer yet - a trunk round running under a checkpoint interval - use
	 * {@link #prepareBootstrap} and {@link #writeCatalogBootstrap} separately instead. Everything ordering-sensitive
	 * lives in the former, so it has to run on the thread that wrote the storage parts being pointed at.
	 *
	 * @param catalogVersion        the version of the catalog
	 * @param catalogFileIndex      the index of the catalog file
	 * @param timestamp             the timestamp of the boot record
	 * @param dataStoreMemoryBuffer the data store memory buffer
	 * @return the recorded CatalogBootstrap object
	 */
	@Nonnull
	CatalogBootstrap recordBootstrap(
		long catalogVersion,
		int catalogFileIndex,
		long timestamp,
		@Nullable DataStoreMemoryBuffer dataStoreMemoryBuffer
	) {
		return writeCatalogBootstrap(
			catalogVersion,
			prepareBootstrap(catalogVersion, catalogFileIndex, timestamp, dataStoreMemoryBuffer)
		);
	}

	/**
	 * Builds the bootstrap record for the given version **without publishing it**: advances the catalog offset index
	 * to that version and, when the thresholds say so, compacts the catalog data file first.
	 *
	 * **This must run on the thread that wrote the storage parts the record will address.** Promotion asserts that the
	 * version being flushed is at least the newest one present in the index, so a thread doing this for version `V`
	 * while a round is midway through writing `V+1` fails that assertion - and would otherwise have produced a record
	 * naming `V` while addressing `V+1`. Deferring the *write* of the record is safe; deferring this is not.
	 *
	 * The compacted file and the file it retires are named with {@link #storagePrefix}, because that is the name a
	 * reload derives from the file index in the record. The catalog name would do only until a rename or replace
	 * parts it from the prefix - after that, a record whose compaction went by the name is unloadable.
	 *
	 * @param catalogVersion        the version of the catalog
	 * @param catalogFileIndex      the index of the catalog file to build upon
	 * @param timestamp             the timestamp of the boot record
	 * @param dataStoreMemoryBuffer the data store memory buffer
	 * @return the bootstrap record, not yet written to the bootstrap file
	 */
	@Nonnull
	private CatalogBootstrap prepareBootstrap(
		long catalogVersion,
		int catalogFileIndex,
		long timestamp,
		@Nullable DataStoreMemoryBuffer dataStoreMemoryBuffer
	) {
		return prepareBootstrap(catalogVersion, catalogFileIndex, timestamp, dataStoreMemoryBuffer, true);
	}

	/**
	 * Builds the bootstrap record, optionally forbidding the compaction of the catalog data file.
	 *
	 * @param catalogVersion        the version the record describes; the catalog offset index is flushed up to it
	 * @param catalogFileIndex      the index of the catalog data file to build upon - the one a compaction replaces
	 * @param timestamp             the time the record is stamped with, in epoch milliseconds
	 * @param dataStoreMemoryBuffer the buffer of the session the record is built for, or `null` when none takes part;
	 *                              a warm-up buffer is pointed at the compacted file when a compaction happens
	 * @param allowCompaction       `false` for a record written at an already flushed version that moves no data,
	 *                              such as a catalog relabel: compaction registers a new offset index service under
	 *                              the version, which is already taken there
	 * @return the bootstrap record, not yet written to the bootstrap file
	 * @see #prepareBootstrap(long, int, long, DataStoreMemoryBuffer)
	 */
	@Nonnull
	private CatalogBootstrap prepareBootstrap(
		long catalogVersion,
		int catalogFileIndex,
		long timestamp,
		@Nullable DataStoreMemoryBuffer dataStoreMemoryBuffer,
		boolean allowCompaction
	) {
		final OffsetDateTime bootstrapWriteTime = Instant.ofEpochMilli(timestamp)
			.atZone(ZoneId.systemDefault())
			.toOffsetDateTime();
		final CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService = getStoragePartPersistenceService(
			catalogVersion);
		final OffsetIndexDescriptor flushedDescriptor = storagePartPersistenceService.flush(catalogVersion);
		final CatalogBootstrap bootstrapRecord;
		final boolean catalogIntervalElapsed = isCompactionIntervalElapsed(
			getNowEpochMillis(), this.lastCatalogCompactionAtMillis, this.storageSettings.minCompactionIntervalMilliseconds()
		);
		if (allowCompaction && shouldCompact(
			flushedDescriptor.getFileSize() > this.storageSettings.fileSizeCompactionThresholdBytes(),
			flushedDescriptor.getActiveRecordShare(),
			this.storageSettings.minimalActiveRecordShare(),
			this.storageSettings.maxWasteActiveShare(),
			catalogIntervalElapsed
		)) {

			final DataFileCompactEvent event = new DataFileCompactEvent(
				this.catalogName,
				FileType.CATALOG,
				this.catalogName
			);

			final int newCatalogFileIndex = catalogFileIndex + 1;
			final String compactedFileName = getCatalogDataStoreFileName(this.storagePrefix, newCatalogFileIndex);
			final OffsetIndexDescriptor compactedDescriptor;
			try (
				final FileOutputStream compactedFileStream = new FileOutputStream(
					this.catalogStoragePath.resolve(compactedFileName).toFile()
				);
				final OutputStream fos = new BufferedOutputStream(
					compactedFileStream, COMPACTION_OUTPUT_BUFFER_SIZE
				)
			) {
				compactedDescriptor = storagePartPersistenceService.copySnapshotTo(catalogVersion, fos, null);
				// The bootstrap record built right below points into this file and is itself fsynced. Closing a
				// BufferedOutputStream only pushes its buffer into the page cache, so without this the durable
				// pointer could outlive the data it addresses: a crash here would leave recovery following a
				// committed bootstrap record into a file that was never written.
				fos.flush();
				if (this.storageSettings.syncWrites()) {
					compactedFileStream.getFD().sync();
				}
			} catch (IOException e) {
				throw new UnexpectedIOException(
					"Error occurred while compacting catalog data file: " + e.getMessage(),
					"Error occurred while compacting catalog data file.",
					e
				);
			}
			bootstrapRecord = new CatalogBootstrap(
				catalogVersion,
				newCatalogFileIndex,
				bootstrapWriteTime,
				compactedDescriptor.fileLocation()
			);

			try {
				this.cpsvLock.lockInterruptibly();

				final long currentVersion = this.catalogPersistenceServiceVersions[this.catalogPersistenceServiceVersions.length - 1];
				final CatalogOffsetIndexStoragePartPersistenceService newPersistenceService = CatalogOffsetIndexStoragePartPersistenceService.create(
					this.catalogName,
					this.catalogStoragePath.resolve(compactedFileName),
					this.storageSettings,
					bootstrapRecord,
					this.recordTypeRegistry,
					this.offHeapMemoryManager,
					this.observableOutputKeeper,
					VERSIONED_KRYO_FACTORY,
					nonFlushedBlock -> this.reportNonFlushedContents(this.catalogName, nonFlushedBlock),
					oldestRecordTimestamp -> DefaultCatalogPersistenceService.reportOldestHistoricalRecord(
						this.catalogName, oldestRecordTimestamp.orElse(null)),
					this.checkpointCoordinator
				);
				final CatalogOffsetIndexStoragePartPersistenceService previousService = this.catalogStoragePartPersistenceService.put(
					catalogVersion,
					newPersistenceService
				);
				if (previousService != null) {
					previousService.close();
					if (catalogVersion == 0) {
						this.warmUpVersionCardinality++;
					} else {
						throw new GenericEvitaInternalError(
							"Persistence storage instance is unexpectedly already registered!",
							"Persistence storage instance for version `" + catalogVersion + "` is unexpectedly already registered!"
						);
					}
				} else {
					this.catalogPersistenceServiceVersions = ArrayUtils.insertLongIntoOrderedArray(
						catalogVersion, this.catalogPersistenceServiceVersions);
				}

				retireDataFile(
					catalogVersion,
					this.catalogStoragePath.resolve(getCatalogDataStoreFileName(this.storagePrefix, catalogFileIndex)),
					() -> removeCatalogPersistenceServiceForVersion(currentVersion)
				);

				if (dataStoreMemoryBuffer instanceof WarmUpDataStoreMemoryBuffer warmUpDataStoreMemoryBuffer) {
					warmUpDataStoreMemoryBuffer.setPersistenceService(newPersistenceService);
				}

			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new GenericEvitaInternalError(
					"Failed to lock the catalog persistence service for catalog `" + this.catalogName + "`!",
					"Failed to lock the catalog persistence service!",
					e
				);
			} finally {
				if (this.cpsvLock.isHeldByCurrentThread()) {
					this.cpsvLock.unlock();
				}
			}

			this.lastCatalogCompactionAtMillis = getNowEpochMillis();

			// emit the event
			event.finish().commit();

		} else {
			bootstrapRecord = new CatalogBootstrap(
				catalogVersion,
				catalogFileIndex,
				bootstrapWriteTime,
				flushedDescriptor.fileLocation()
			);
		}
		return bootstrapRecord;
	}

	/**
	 * Parks a data file's handover to {@link ObsoleteFileMaintainer} until its replacement is published.
	 *
	 * With time travel enabled the maintainer runs the removal lambda and keeps the file as history. The
	 * bootstrap publication schedules the size guard after handing over all eligible retirements.
	 *
	 * @param catalogVersion the last catalog version that may still use the file
	 * @param path           path of the file being retired
	 * @param removalLambda  lambda releasing the in-memory resources bound to the file
	 */
	private void retireDataFile(long catalogVersion, @Nonnull Path path, @Nonnull Runnable removalLambda) {
		retireDataFile(catalogVersion, catalogVersion, path, removalLambda);
	}

	/**
	 * Parks the retirement of a data file until the record superseding it is published. The action hands the
	 * file to the maintainer when {@link #releaseUnpublishedRetirements(long)} runs it.
	 *
	 * @param catalogVersion       version of the round that supersedes the file; the retirement is released by the
	 *                             first record at or above it
	 * @param lastVersionUsingFile the last catalog version that may still read the file
	 * @param path                 path of the file being retired
	 * @param removalLambda        lambda releasing the in-memory resources bound to the file
	 */
	private void retireDataFile(
		long catalogVersion,
		long lastVersionUsingFile,
		@Nonnull Path path,
		@Nonnull Runnable removalLambda
	) {
		// Always parked, never handed to the maintainer directly: the record that supersedes this file is not
		// published yet, so the file is still named by the pointer chain a reload would follow. In warm-up the
		// maintainer would purge it at once; in ALIVE it would purge it as soon as the last reader of an older
		// version left - which with a deferred checkpoint is long before any record stops naming it. See
		// `unpublishedRetirements`.
		this.unpublishedRetirements.add(
			new ParkedRetirement(
				catalogVersion,
				lastVersionUsingFile,
				path,
				handedOverVersion ->
					this.obsoleteFileMaintainer.removeFileWhenNotUsed(handedOverVersion, path, removalLambda)
			)
		);
	}

	/**
	 * Releases every retirement that was waiting for a bootstrap record to supersede the file it names.
	 *
	 * Runs only after the record is durable, which is what makes the deletion safe: from that moment the published
	 * pointer chain names the file that replaced it, so nothing a reload follows can reach the retired one. A round
	 * that failed before publishing simply leaves its entries parked for the next successful one - the files it
	 * wrote are unreferenced dead space until then, which costs disk and never correctness.
	 *
	 * **A runtime failure of a handover is never thrown.** The record is already durable, so a failure escaping here
	 * would make its caller skip the bookkeeping that settles the publication: the service would keep reporting the
	 * version before it, the checkpoint it settled would stay owed and be written again, and a ticker would record
	 * checkpointing as broken. A handover failing with a `RuntimeException` is logged, and the release continues with
	 * the next entry; an `Error` still propagates.
	 *
	 * @param publishedCatalogVersion the version of the durable bootstrap record
	 */
	private void releaseUnpublishedRetirements(long publishedCatalogVersion) {
		ParkedRetirement retirement;
		while ((retirement = this.unpublishedRetirements.peek()) != null &&
			retirement.roundVersion() <= publishedCatalogVersion) {
			// only this thread removes, and it does so under the bootstrap write lock
			this.unpublishedRetirements.poll();
			// the maintainer keeps its list ordered by version, so a file that could be released a version earlier
			// than the one handed over before it waits for that one instead - never the other way round
			this.lastHandedOverVersion = Math.max(this.lastHandedOverVersion, retirement.lastVersionUsingFile());
			try {
				retirement.action().accept(this.lastHandedOverVersion);
			} catch (RuntimeException ex) {
				// Polled before the action runs, and deliberately not put back: the handover is not idempotent - the
				// maintainer registers the file before it schedules its purge, so a retry would hand the file over
				// twice - and an entry that keeps failing at the head would hold back every retirement behind it.
				// What the failure leaves depends on where it struck: an entry the maintainer already registered may
				// still be purged normally, an eager removal lambda may have run only in part, and an entry never
				// registered may leave its file on disk. Older retained records may still name the file.
				// `purgeAllObsoleteFiles`, which runs when the catalog is loaded, or the size guard's sweep in
				// `ObsoleteFileMaintainer#reclaimUnreachableFiles` may reclaim it later, but nothing guarantees it -
				// with time travel off, a dropped collection's file survives the load.
				log.error(
					"Failed to hand the data file `{}` of catalog `{}`, retired by the round of version {}, over for " +
						"removal; the bootstrap record of version {} that supersedes it stands, but the file may be " +
						"left on disk.",
					retirement.path(), this.catalogName, retirement.roundVersion(), publishedCatalogVersion, ex
				);
			}
		}
	}

	/**
	 * Syncs the catalog folder if a rewrite of the bootstrap file still owes that sync, and clears the debt once the
	 * sync succeeds. Must be called under {@link #bootstrapWriteLock}.
	 *
	 * @throws UnexpectedIOException when the folder cannot be synced - the debt then stays recorded
	 */
	private void syncCatalogFolderIfOwed() {
		if (this.catalogFolderSyncOwed) {
			FileUtils.syncDirectory(this.catalogStoragePath);
			this.catalogFolderSyncOwed = false;
		}
	}

	/**
	 * Settles an owed folder sync before a confirm phase, logging a failure instead of throwing it. Must be called
	 * under {@link #bootstrapWriteLock}.
	 *
	 * The failure is logged at error level on every attempt, because each one means another publication whose
	 * superseded files this service does not release - harmless for the data, but they accumulate until the folder can
	 * be synced.
	 *
	 * @return true when no folder sync is owed any more and the confirm phase may delete, false when it must not
	 */
	private boolean trySyncCatalogFolderIfOwed() {
		try {
			syncCatalogFolderIfOwed();
			return true;
		} catch (UnexpectedIOException e) {
			log.error(
				"Catalog `{}`: the folder `{}` could not be synced after its bootstrap file was replaced, so the " +
					"replacement may not survive a power loss. This service releases no superseded data file until " +
					"a sync of the folder succeeds.",
				this.catalogName, this.catalogStoragePath, e
			);
			return false;
		}
	}

	/**
	 * Schedules the size guard when time travel is enabled, including with an unlimited budget.
	 * Callers must leave {@link #bootstrapWriteLock} released because an inline run takes
	 * {@link #historyHorizonLock}.
	 */
	private void scheduleTimeTravelSizeGuard() {
		final DelayedAsyncTask theGuardTask = this.timeTravelSizeGuardTask;
		// `close()` closes the guard task but leaves the field set, and scheduling a closed task throws. `trySchedule`
		// is what keeps a late arrival - a task cancelled after its catalog went away - from throwing out of a
		// tear-down path that has no business failing, or out of the thread publishing a bootstrap record. Reading a
		// `closed` flag here and then calling `schedule()` would not do it: the close can land between the two
		if (theGuardTask != null) {
			theGuardTask.trySchedule();
		}
	}

	/**
	 * Takes a hold on the catalog folder for a consumer that reads it **by listing the directory** rather than by
	 * following a bootstrap record - today that is a full backup, and a point-in-time backup taken during warm-up.
	 * Acquiring the hold waits for an active maintainer deletion pass to finish. While the lease is open, the
	 * maintainer defers eager warm-up deletions, retired-file purges and sweeps of unreachable data files.
	 * WAL removal, staged bootstrap replacement and shutdown cleanup proceed independently of the hold.
	 *
	 * A version pin cannot stand in for this. The reclamation that removes unreachable files is keyed on
	 * *reachability*, and a folder walker reads files that no retained record reaches - so no value of the retention
	 * floor describes what it needs. The two guards are deliberately separate: pins are taken by every session and
	 * gating the folder on them stops reclamation for as long as anything is connected.
	 *
	 * The lease is idempotent and captures the maintainer it was taken on, so closing it twice, or after the catalog
	 * has been replaced underneath it, is a no-op rather than a counter that drifts and never recovers.
	 *
	 * @return the lease, to be closed by the consumer that took it - ideally through try-with-resources
	 */
	@Nonnull
	public CatalogDirectoryReadHold acquireDirectoryReadHold() {
		final ObsoleteFileMaintainer maintainer = this.obsoleteFileMaintainer;
		maintainer.acquireDirectoryReadHold();
		return new CatalogDirectoryReadHold(maintainer, this::retentionStateChanged);
	}

	/**
	 * Tells whether any consumer currently holds the catalog folder against reclamation.
	 *
	 * Exists for tests. A hold that leaks instead of being released has exactly one symptom - reclamation silently
	 * never happening again for the rest of this service's life - and nothing else can observe it.
	 *
	 * @return true when at least one consumer is reading the folder
	 */
	boolean isCatalogDirectoryHeld() {
		return this.obsoleteFileMaintainer.isCatalogDirectoryHeld();
	}

	/**
	 * Lowers a requested history floor to the version below which nothing may be reclaimed - the oldest version any
	 * live consumer still holds, be it an open session or a backup pinning a version in the past.
	 *
	 * This clamp is deliberately **independent of {@link StorageOptions#timeTravelEnabled()}**. It used to be reached
	 * through the write-ahead log purge callback, which is `NO_OP` whenever time travel is off - and `NO_OP` inherits
	 * an identity default, so in the default configuration the seam ran with no floor at all. That is not a
	 * time-travel concern: {@link #trimBootstrapFile(long)} closes the persistence services below the floor in **both**
	 * modes, and {@link #getStoragePartPersistenceService(long)} resolves a version to the closest service at or below
	 * it - so a service closed under a reader takes that reader's reads down with it. The maintainer tracks the floor
	 * regardless of the mode, so the clamp reads it directly and cannot be switched off by configuration.
	 *
	 * @param requestedFirstVersionToBeKept the first catalog version a driver would like to keep
	 * @return the request, lowered to the retention floor when any consumer holds an older version
	 */
	private long clampToRetentionFloor(long requestedFirstVersionToBeKept) {
		final long retentionFloor = this.obsoleteFileMaintainer.getRetentionFloor();
		// a floor of zero is a real floor and must clamp - only the negative "nothing is held" report leaves
		// the request alone. Version `0` is what a catalog goes live with and is perfectly pinnable
		return retentionFloor >= 0L ?
			Math.min(requestedFirstVersionToBeKept, retentionFloor) :
			requestedFirstVersionToBeKept;
	}

	/**
	 * Gives up, at open, history that no surviving write-ahead log file can ever replay.
	 *
	 * Rotation announces the horizon its deletions imply exactly once and then forgets it - it deletes the files
	 * *before* deriving the floor from them, so nothing can regenerate the announcement afterwards. A request refused
	 * by a backup's pin, or left undone by a failed trim or purge, is parked in {@link #pendingHistoryHorizonRequest}
	 * to be retried on the next retention-state change, and that park is in memory only: a shutdown or a crash in
	 * between drops it, and everything below it stays retained for the life of the catalog although no reader could
	 * reach it through replay. On an idle catalog with an unlimited budget nothing else ever revisits the question.
	 *
	 * Deriving the same floor from the files that are actually on disk makes the announcement recoverable rather than
	 * one-shot, and covers the crash case that no amount of orderly shutdown draining can. The value is identical to
	 * the one rotation would have reported - see {@link AbstractMutationLog#getFirstReplayableVersion()} - so this can
	 * never give up more than the running system already would, and it still passes through
	 * {@link #advanceHistoryHorizon(long)}, which clamps to the retention floor: a backup that pinned the oldest
	 * retained version moments after open is not undercut by it.
	 *
	 * A catalog with no log at all - one that never went live - has nothing to reconcile against and keeps everything
	 * it has.
	 */
	void reconcileHistoryHorizonWithWal() {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return;
		}
		final long firstReplayableVersion = theCatalogWal.getFirstReplayableVersion();
		if (firstReplayableVersion > -1L) {
			advanceHistoryHorizon(firstReplayableVersion);
		}
	}

	/**
	 * The single seam through which a lowered retention floor is acted upon. Every event that can lower the floor -
	 * a pin released, the last reader of a version leaving - routes through here.
	 *
	 * It exists because the two things that have to happen are easy to wire to only one of those events. Draining the
	 * owed request matters most for the write-ahead log driver: {@link AbstractMutationLog#removeWalFiles()} deletes
	 * its files *before* reporting the floor they imply and then forgets them, so a request the floor refused or a
	 * failed trim or purge left undone is never made again by anyone, and the bootstrap records pointing at those
	 * deleted log files would be retained for the rest of the catalog's life. The budget driver needs no such thing -
	 * it re-derives its horizon on every run - but it does need waking, because a floor that just dropped may have
	 * been the only reason it deferred.
	 */
	private void retentionStateChanged() {
		if (this.closed) {
			// a consumer can outlive the service: catalogs are closed before the scheduler cancels the tasks queued
			// against them, so a backup's tear-down - releasing its pin, closing its folder hold - lands here after
			// everything it would drive is already shut. Both halves below are actively harmful then, not merely
			// pointless: the guard task throws when scheduled after close, and draining an owed request would run
			// `trimBootstrapFile` on a closed service, rewriting the bootstrap file after shutdown and leaving behind
			// a write handle nothing will ever close. There is nothing to settle either - a closed service has given
			// up its whole history already
			return;
		}
		final long owedRequest = this.pendingHistoryHorizonRequest.getAndSet(-1L);
		if (owedRequest > -1L) {
			try {
				// if a lower pin still holds it back, `advanceHistoryHorizon` simply records it again - this converges
				// rather than losing the request on the first release that happens not to be the blocking one
				advanceHistoryHorizon(owedRequest);
			} catch (RuntimeException ex) {
				// The debt was taken out of the field *before* the attempt. `advanceHistoryHorizon` puts it back itself
				// when the retention floor refuses it or its trim or purge fails, but a failure before either step
				// would drop it for good, and nobody ever asks again: the write-ahead log driver deletes its files
				// before reporting the floor they imply and then forgets them
				this.pendingHistoryHorizonRequest.accumulateAndGet(owedRequest, Math::max);
				// and it must not propagate either. Every caller is a notification - a session closing, a pin being
				// released, a folder hold being given back - and the session-close path in particular reports the
				// consumer's departure *after* this returns, so a throw here would leave the reader floor believing
				// that session is still there for the rest of the catalog's life
				log.warn(
					"Failed to give up catalog `{}` history up to version {} - the request stays recorded and will " +
						"be retried on the next event that lowers the retention floor: {}",
					this.catalogName, owedRequest, ex.getMessage(), ex
				);
			}
		}
		scheduleTimeTravelSizeGuard();
	}

	/**
	 * The single seam through which catalog history is given up. Trims the bootstrap file down to the requested
	 * version and reclaims every data file that no retained record can reach any more.
	 *
	 * Two independent drivers call this and neither knows about the other: write-ahead log retention, which reports
	 * the first version its files can still supply, and the {@link StorageOptions#timeTravelSizeLimitBytes()} guard,
	 * which reports the oldest generation that fits the disk budget. Whichever floor is higher wins, which is what the
	 * monotone {@link #historyHorizon} expresses - a request derived from a stale view must never walk the horizon
	 * back over files the other driver already deleted. Both are additionally clamped by the active-reader floor, so
	 * neither can pull data out from under a session that is still reading it.
	 *
	 * The two steps only make sense together and under one lock: the purge does not take the version as its threshold,
	 * it re-derives the threshold from the oldest record left in the freshly trimmed bootstrap file.
	 * A request clamped by the retention floor or left incomplete by a runtime failure in either step is saved
	 * for retry on the next retention-state change.
	 *
	 * @param requestedFirstVersionToBeKept the first catalog version whose history should still be reachable
	 * @throws RuntimeException when trimming the bootstrap file or purging the obsolete files fails
	 */
	void advanceHistoryHorizon(long requestedFirstVersionToBeKept) {
		if (requestedFirstVersionToBeKept <= this.historyHorizon.get()) {
			// the horizon already sits at or above the raw request - clamping it to the retention floor can only lower
			// it further, so there is nothing left below it to reclaim and no reason to sample the floor at all
			return;
		}
		this.historyHorizonLock.lock();
		try {
			for (int attempt = 0; attempt < MAX_HORIZON_ADVANCE_ATTEMPTS; attempt++) {
				if (this.closed) {
					// read under the same lock `close()` sets it under, so this is a decision and not a guess: past
					// this point the service may be torn down at any moment, and a trim would rewrite the bootstrap
					// file of a catalog that is gone and leave a write handle behind that nothing will close
					return;
				}
				// the floor is sampled under the lock, never before it: `catalogVersionPinned` takes this same lock,
				// so a pin this sample does not observe cannot have been taken yet, and one taken afterwards blocks
				// here and then finds the horizon already moved. Sampling before the lock leaves exactly the window a
				// point-in-time backup falls into - it pins the version it resolved, the sample taken moments earlier
				// never sees the pin, and this call deletes the files the backup is about to read
				final long effectiveVersionToBeKept = clampToRetentionFloor(requestedFirstVersionToBeKept);
				// whatever the floor refused is still owed, whether this call made partial progress or none at all.
				// Recording it only on the no-progress path loses every partially clamped request: with the horizon at
				// 10, a pin at 20 and a request for 50, the horizon moves to 20 and the last 30 are never asked again
				if (effectiveVersionToBeKept < requestedFirstVersionToBeKept) {
					this.pendingHistoryHorizonRequest.accumulateAndGet(requestedFirstVersionToBeKept, Math::max);
				}
				// the competing driver may have moved past us while we were waiting for it
				if (effectiveVersionToBeKept > this.historyHorizon.get()) {
					// first trim the bootstrap records, then reclaim the files the remaining records cannot reach
					try {
						trimBootstrapFile(effectiveVersionToBeKept);
						this.walPurgeCallback.purgeFilesUpTo(effectiveVersionToBeKept);
					} catch (RuntimeException ex) {
						this.pendingHistoryHorizonRequest.accumulateAndGet(requestedFirstVersionToBeKept, Math::max);
						throw ex;
					}
					// the marker is set only once both steps have succeeded. Setting it first would make a failed trim
					// permanent: the retry arrives with the same version, the monotonicity check above swallows it,
					// and the bootstrap file stays untrimmed for the rest of the catalog's life
					this.historyHorizon.set(effectiveVersionToBeKept);
				}
				if (effectiveVersionToBeKept >= requestedFirstVersionToBeKept) {
					// nothing was refused, so there is no debt for anybody to come back and drain
					return;
				}
				// The recorded debt is drained by whoever lowers the floor next - but that release may already have
				// run its drain, in the window between this call sampling the floor and recording the refusal. It
				// found nothing owed, returned, and is not coming back: the blocker is gone and the debt is nobody's.
				// Re-sampling the floor here, still under the lock, is what closes that window - the release either
				// happened before this sample (and the sample sees it) or after the record (and its drain sees that)
				if (clampToRetentionFloor(requestedFirstVersionToBeKept) <= effectiveVersionToBeKept) {
					// still clamped by a live consumer, whose departure will drain the request recorded above
					return;
				}
			}
		} finally {
			this.historyHorizonLock.unlock();
		}
	}

	/**
	 * Creates the task that reclaims unreachable data files and keeps retained history within
	 * {@link StorageOptions#timeTravelSizeLimitBytes()}, or returns `null` when time travel is switched off entirely.
	 * Compaction is the only event that grows history - with time travel enabled the compacted-away file is kept
	 * instead of deleted - but that file becomes history only once the bootstrap record superseding it is published.
	 * So the task is not polled: every completed bootstrap publication schedules it, and so do a lowered retention
	 * floor and the opening of the catalog's storage.
	 *
	 * The task binds whenever time travel is on, including when the operator asked for an unlimited budget: the budget
	 * is only half of what it does. Reclaiming files no retained bootstrap record can reach is a correctness property
	 * of time travel rather than a budget feature, and it is needed most precisely where history is unlimited.
	 *
	 * @param catalogName     name of the catalog the task belongs to
	 * @param storageSettings settings deciding whether the task can bind at all
	 * @param scheduler       scheduler the task is planned on
	 * @return the guard task, or `null` when time travel is off
	 */
	@Nullable
	private DelayedAsyncTask createTimeTravelSizeGuardTask(
		@Nonnull String catalogName,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler
	) {
		if (!storageSettings.timeTravelEnabled()) {
			return null;
		}
		return new DelayedAsyncTask(
			catalogName, "Time travel size guard",
			scheduler,
			this::enforceTimeTravelSizeLimit,
			0L, TimeUnit.MILLISECONDS
		);
	}

	/**
	 * Moves the history horizon up until the retained history fits into
	 * {@link StorageOptions#timeTravelSizeLimitBytes()}. Reclaims unreachable files even with an unlimited
	 * budget. The scheduler may run the guard task on the submitting thread.
	 *
	 * Costs one directory listing (where `File.length()` is a stat, not a read) plus `O(log n)` catalog header reads,
	 * because the retained size is monotone non-increasing in the horizon - see {@link TimeTravelRetention}.
	 *
	 * Package-private so a test can run it synchronously instead of racing the scheduler.
	 *
	 * @return always `-1`, the guard never re-plans itself - {@link #createTimeTravelSizeGuardTask} names what does
	 */
	long enforceTimeTravelSizeLimit() {
		// held across the measurement too, not just the advance: the bootstrap file is read record by record here and
		// the competing driver replaces that very file when it trims, which on platforms without POSIX rename
		// semantics cannot happen while a reader holds it open
		this.historyHorizonLock.lock();
		try {
			if (this.closed) {
				// closing the guard task is `cancel(false)`, so a run that had already started keeps going right
				// through the shutdown. `close()` flips the flag under this very lock, which is what lets this read
				// stand for the whole run rather than for the instant it was taken - everything below either happens
				// entirely before the teardown, or not at all
				return -1L;
			}
			final long limitBytes = this.storageSettings.timeTravelSizeLimitBytes();
			// Files below what the oldest retained record pins are not history - no bootstrap record can reach them,
			// so no budget can justify keeping them. Reclaim them unconditionally, before measuring anything.
			// This is the only thing that ever reclaims a warm-up catalog's leftovers: warm-up rewrites the bootstrap
			// file down to a single record on every flush (see `getOrCreateNewBootstrapTempWriteHandle`), so a bulk
			// import compacting repeatedly with time travel on leaves every superseded data file stranded, and the
			// write-ahead log purge that would normally sweep them never runs because warm-up has no log.
			this.obsoleteFileMaintainer.reclaimUnreachableFiles();

			if (limitBytes < 0L) {
				// the operator asked for unlimited history - the sweep above still had to run, but nothing beyond it
				// applies: no budget means no horizon to compute and no reason to read a single bootstrap record
				return -1L;
			}

			final Path bootstrapFilePath = this.catalogStoragePath.resolve(
				getCatalogBootstrapFileName(this.storagePrefix));
			final int recordCount = CatalogBootstrap.getRecordCount(bootstrapFilePath.toFile().length());
			if (recordCount < 2) {
				// a single record pins the active data set only - there is no history left to give up
				return -1L;
			}

			final DataFileInventory inventory = scanDataFileInventory();
			final HorizonDecision decision;
			final long horizonCatalogVersion;
			try (
				final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
					bootstrapFilePath, this.bootstrapStorageSettings, this.bootstrapStorageSettings
				)
			) {
				decision = TimeTravelRetention.resolveHorizon(
					recordCount,
					recordIndex -> resolveGenerationPin(recordIndex, readHandle),
					inventory,
					limitBytes
				);
				horizonCatalogVersion = decision.recordIndex() == 0 ?
					-1L :
					deserializeCatalogBootstrapRecord(
						CatalogBootstrap.getPositionForRecord(decision.recordIndex()), readHandle
					).catalogVersion();
			}

			if (horizonCatalogVersion > -1L) {
				// an active reader still holding an older version outranks the budget - give it up for this round and
				// let the next compaction try again, rather than pulling data out from under a running session
				if (clampToRetentionFloor(horizonCatalogVersion) < horizonCatalogVersion) {
					log.info(
						"Retained history of catalog `{}` exceeds `timeTravelSizeLimitBytes` ({} > {} bytes) but an " +
							"active reader still needs it - deferring until the reader leaves.",
						this.catalogName, decision.historyBytesBeforeAdvance(), limitBytes
					);
					return -1L;
				}
				log.info(
					"Retained history of catalog `{}` exceeded `timeTravelSizeLimitBytes` ({} > {} bytes) - " +
						"advancing the history horizon to catalog version `{}`, which leaves {} bytes of history.",
					this.catalogName, decision.historyBytesBeforeAdvance(), limitBytes,
					horizonCatalogVersion, decision.retainedHistoryBytes()
				);
				advanceHistoryHorizon(horizonCatalogVersion);
				// reported only once the horizon has actually moved - a round deferred by an active reader gave up
				// nothing, and saying otherwise would send an operator looking for history that is still there
				if (decision.historyCollapsedToNothing()) {
					log.warn(
						"Time travel history of catalog `{}` had to be given up entirely: keeping even the oldest " +
							"generation would cost more than the configured `timeTravelSizeLimitBytes` of {} bytes. " +
							"Raise the limit above the size of a single generation, or accept that time travel is " +
							"effectively disabled for this catalog.",
						this.catalogName, limitBytes
					);
				}
			}
		} catch (Exception ex) {
			// the guard is advisory - a failure must never take down the thread that scheduled it, and the next
			// compaction will schedule it again anyway
			log.warn(
				"Failed to enforce the time travel size limit for catalog `{}`: {}",
				this.catalogName, ex.getMessage(), ex
			);
		} finally {
			this.historyHorizonLock.unlock();
		}
		return -1L;
	}

	/**
	 * Resolves the generation pinned by the bootstrap record at the given index - the tuple of data files that all have
	 * to be present for that record to be readable.
	 *
	 * @param recordIndex         index of the record in the bootstrap file
	 * @param bootstrapReadHandle open read handle over the bootstrap file
	 * @return the pinned generation
	 */
	@Nonnull
	private GenerationPin resolveGenerationPin(int recordIndex, @Nonnull ReadOnlyFileHandle bootstrapReadHandle) {
		final CatalogBootstrap bootstrapRecord = deserializeCatalogBootstrapRecord(
			CatalogBootstrap.getPositionForRecord(recordIndex), bootstrapReadHandle
		);
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = fetchCatalogHeader(
			bootstrapRecord);
		final Collection<CollectionFileReference> fileIndexes = catalogHeader.getEntityTypeFileIndexes();
		final Map<Integer, Integer> pinnedFileIndexes = CollectionUtils.createHashMap(fileIndexes.size());
		for (CollectionFileReference fileIndex : fileIndexes) {
			pinnedFileIndexes.put(fileIndex.entityTypePrimaryKey(), fileIndex.fileIndex());
		}
		return new GenerationPin(
			bootstrapRecord.catalogFileIndex(),
			pinnedFileIndexes,
			catalogHeader.lastEntityCollectionPrimaryKey()
		);
	}

	/**
	 * Measures how much disk the retained history occupies on top of the active data set - the quantity
	 * {@link StorageOptions#timeTravelSizeLimitBytes()} bounds, reported as a gauge on
	 * {@link CatalogStatisticsEvent}.
	 *
	 * Costs one directory listing plus two catalog header reads, next to the full-tree walk the same event already
	 * performs for its occupied-disk-space gauge.
	 *
	 * Package-private so a test can measure without going through a statistics event.
	 *
	 * @return retained history in bytes; `0` when time travel is off, when no history exists, or when the measurement
	 * itself failed - a statistics event must never be the thing that breaks
	 */
	long computeRetainedHistoryBytes() {
		if (!this.storageSettings.timeTravelEnabled()) {
			return 0L;
		}
		// the same lock the guard holds across its own measurement, and for the same reason it states there: this
		// opens a read handle on the bootstrap file, which the trim replaces atomically - and on platforms without
		// POSIX rename semantics a reader holding it open is what makes that replacement fail. A gauge must not be
		// able to break the driver it observes
		this.historyHorizonLock.lock();
		try {
			final Path bootstrapFilePath = this.catalogStoragePath.resolve(
				getCatalogBootstrapFileName(this.storagePrefix));
			final int recordCount = CatalogBootstrap.getRecordCount(bootstrapFilePath.toFile().length());
			if (recordCount < 2) {
				return 0L;
			}
			final DataFileInventory inventory = scanDataFileInventory();
			try (
				final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
					bootstrapFilePath, this.bootstrapStorageSettings, this.bootstrapStorageSettings
				)
			) {
				final long activeBytes = TimeTravelRetention.retainedBytes(
					inventory, resolveGenerationPin(recordCount - 1, readHandle));
				return TimeTravelRetention.retainedBytes(
					inventory, resolveGenerationPin(0, readHandle)) - activeBytes;
			}
		} catch (Exception ex) {
			log.warn(
				"Failed to measure the retained history of catalog `{}`: {}",
				this.catalogName, ex.getMessage()
			);
			return 0L;
		} finally {
			this.historyHorizonLock.unlock();
		}
	}

	/**
	 * Lists the data files present in the catalog folder together with their sizes. Neither the write-ahead log nor the
	 * bootstrap file is included - the size limit constrains historical data files, while the WAL keeps its own
	 * independent retention bound.
	 *
	 * @return the inventory of data files on disk
	 */
	@Nonnull
	private DataFileInventory scanDataFileInventory() {
		final File catalogStorageFolder = this.catalogStoragePath.toFile();
		final File[] catalogFiles = ofNullable(
			catalogStorageFolder.listFiles((dir, name) -> name.endsWith(CATALOG_FILE_SUFFIX))
		).orElse(new File[0]);
		final File[] collectionFiles = ofNullable(
			catalogStorageFolder.listFiles((dir, name) -> name.endsWith(ENTITY_COLLECTION_FILE_SUFFIX))
		).orElse(new File[0]);

		final CatalogDataFile[] catalogDataFiles = new CatalogDataFile[catalogFiles.length];
		for (int i = 0; i < catalogFiles.length; i++) {
			final File file = catalogFiles[i];
			catalogDataFiles[i] = new CatalogDataFile(
				getIndexFromCatalogFileName(file.getName()), file.length());
		}
		final EntityCollectionDataFile[] collectionDataFiles = new EntityCollectionDataFile[collectionFiles.length];
		for (int i = 0; i < collectionFiles.length; i++) {
			final File file = collectionFiles[i];
			final EntityTypePrimaryKeyAndFileIndex parsedName = CatalogPersistenceService
				.getEntityPrimaryKeyAndIndexFromEntityCollectionFileName(file.getName());
			collectionDataFiles[i] = new EntityCollectionDataFile(
				parsedName.entityTypePrimaryKey(), parsedName.fileIndex(), file.length());
		}
		return new DataFileInventory(catalogDataFiles, collectionDataFiles);
	}

	/**
	 * Trims the bootstrap file so that it holds only the records of the given catalog version and newer.
	 *
	 * The file is rewritten rather than cut in place: the kept records are copied into a file staged next to the
	 * bootstrap file ({@link #createBootstrapTempWriteHandle()}), synced, and renamed over the published file in one
	 * atomic step, after which the catalog folder is synced so that the rename itself survives a power loss. Both
	 * syncs are skipped when `syncWrites` is off, like every other bootstrap write. Until the rename the published
	 * file stays exactly as it was, so a trim that fails leaves the history untrimmed, never missing.
	 *
	 * A folder sync that fails after the rename throws: the trimmed file is already the published one, but the caller
	 * must not purge the files the dropped records reached while a power loss could still bring them back.
	 * {@link #advanceHistoryHorizon(long)} saves the failed request for retry on the next retention-state change.
	 * The sync stays owed ({@link #catalogFolderSyncOwed}) until it succeeds.
	 *
	 * @param catalogVersion the first catalog version that should remain in the bootstrap file
	 * @throws UnexpectedIOException     when the replacement cannot be staged or renamed into place, which leaves the
	 *                                   published file untouched, or when the catalog folder cannot be synced after
	 *                                   the rename, which leaves the trimmed file published and the folder sync owed
	 * @throws GenericEvitaInternalError if acquiring the bootstrap lock is interrupted; the interrupt flag is restored
	 */
	void trimBootstrapFile(long catalogVersion) {
		// create tracking event
		final DataFileCompactEvent event = new DataFileCompactEvent(
			this.catalogName,
			FileType.BOOTSTRAP,
			this.catalogName
		);

		try {
			this.bootstrapWriteLock.lockInterruptibly();
			try {
				final BootstrapWriteOnlyFileHandle originalBootstrapHandle = this.bootstrapWriteHandle.get();
				final BootstrapWriteOnlyFileHandle newBootstrapHandle = createBootstrapTempWriteHandle();
				try {
					// copy the retained bootstrap records to the new file
					copyAllNecessaryBootstrapRecords(
						catalogVersion, originalBootstrapHandle.getTargetFile(), newBootstrapHandle
					);

					// now close both handles
					originalBootstrapHandle.close();
					newBootstrapHandle.close();
				} catch (RuntimeException | Error e) {
					closeStagedBootstrapHandleQuietly(newBootstrapHandle, e);
					throw e;
				}
				// try to atomically rewrite original bootstrap file
				FileUtils.rewriteTargetFileAtomically(
					newBootstrapHandle.getTargetFile(), originalBootstrapHandle.getTargetFile()
				);
				// we should be the only writer here, so this should always pass
				Assert.isPremiseValid(
					this.bootstrapWriteHandle.compareAndSet(
						originalBootstrapHandle,
						createBootstrapWriteOnlyHandle(originalBootstrapHandle)
					),
					() -> new GenericEvitaInternalError(
						"Failed to replace the bootstrap write handle in a critical section!")
				);
				// the rename is atomic but not yet durable - until the folder is synced, a power loss may bring the
				// untrimmed file back after the caller has already purged the files only the dropped records
				// reached. A failed sync throws, so the caller skips that purge; the debt stays recorded for this
				// service's confirm phases
				if (this.bootstrapStorageSettings.syncWrites()) {
					this.catalogFolderSyncOwed = true;
				}
				syncCatalogFolderIfOwed();
				// remove the persistence services of every generation that just fell below the retained history
				final int obsoleteServiceCount = countObsoletePersistenceServices(
					ArrayUtils.computeInsertPositionOfLongInOrderedArray(
						catalogVersion, this.catalogPersistenceServiceVersions)
				);
				for (int i = 0; i < obsoleteServiceCount; i++) {
					removeCatalogPersistenceServiceForVersion(this.catalogPersistenceServiceVersions[0]);
				}
			} finally {
				this.bootstrapWriteLock.unlock();
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GenericEvitaInternalError(
				"Failed to lock the bootstrap file for catalog `" + this.catalogName + "`!",
				"Failed to lock the bootstrap file!",
				e
			);
		} finally {
			// emit the event
			event.finish().commit();
		}
	}

	/**
	 * Resolves the version at which the materialized block of the given bootstrap record starts. Used only for
	 * the **oldest** retained record, which has no predecessor to derive the block start from: its block reaches back
	 * as far as the write-ahead log can still supply, which is the first version present in the WAL file that record's
	 * catalog header points at.
	 *
	 * The WAL file index must come from the header's {@link CatalogHeader#walFileReference()}. It is emphatically
	 * **not** {@link CatalogBootstrap#catalogFileIndex()} - that counter is bumped by data file compaction while the
	 * WAL index is bumped by log rotation, so the two diverge as soon as either happens on its own. Feeding the
	 * catalog file index to the WAL made this resolve a foreign file's first version, or `-1` when no WAL file
	 * carried that index at all - and the `-1` propagated into {@link MaterializedVersionBlock#startVersion()}.
	 *
	 * @param catalogBootstrap the bootstrap record whose block start version is to be resolved.
	 * @return the first version covered by the record's block; never lower than the first version the WAL can supply
	 * and never higher than the record's own version.
	 */
	private long resolveBlockStartVersionOf(@Nonnull CatalogBootstrap catalogBootstrap) {
		final CatalogWriteAheadLog theCatalogWal = this.catalogWal;
		if (theCatalogWal == null) {
			return catalogBootstrap.catalogVersion();
		}
		final LogFileRecordReference walFileReference;
		try {
			walFileReference = fetchCatalogHeader(catalogBootstrap).walFileReference();
		} catch (Exception ex) {
			// the data file this record points at is unreadable - fall back to the record's own version rather than
			// reporting a block that starts nowhere
			log.warn(
				"Failed to read catalog header of bootstrap record for version `{}` of catalog `{}`: {}",
				catalogBootstrap.catalogVersion(), this.catalogName, ex.getMessage()
			);
			return catalogBootstrap.catalogVersion();
		}
		if (walFileReference == null) {
			return catalogBootstrap.catalogVersion();
		}
		final long firstVersionInWalFile = theCatalogWal.getFirstVersionOf(walFileReference.fileIndex());
		return firstVersionInWalFile < 0L ?
			catalogBootstrap.catalogVersion() :
			Math.min(catalogBootstrap.catalogVersion(), firstVersionInWalFile);
	}

	/**
	 * Makes the identity stored inside the folder agree with the identity the catalog is being loaded under.
	 *
	 * Three independent reconciliations, the first two deliberately in one place because both rewrite the same
	 * header:
	 *
	 * **The name.** The engine state is the sole authority on which catalog a folder holds, so this reconciles
	 * in one direction only: whatever the header says is overwritten. Historically the incoming name was itself
	 * derived from the folder's name, which made a disagreement evidence of a mistake worth refusing the load
	 * over; now that a folder is bound to a catalog by an opaque token, a header naming a different catalog is
	 * the ordinary trace of a rename or replace whose post-commit header rewrite did not land, and refusing
	 * would report a perfectly loadable catalog as corrupted.
	 *
	 * **The id.** A catalog materialised from copied bytes — a restore or a duplicate — is a *new lineage*: its
	 * version stream diverges from the source's at the moment of the copy, so a client cache keyed on the
	 * source's `catalogId` is already stale with respect to it. Carrying the id across is therefore not merely
	 * ambiguous but wrong, and it is what makes a duplicate indistinguishable from its source by the very field
	 * clients use to decide whether their cached view still holds. The two copying paths are exactly the two
	 * writers of the restore flag, which is why that flag drives this.
	 *
	 * Minting is **not** tied to the name changing, and the distinction is load-bearing: a rename must preserve
	 * the id, and it is a rename that most often lands here with a differing name.
	 *
	 * The rewrite covers the header, the catalog schema (including its naming variants, only when the name
	 * actually changed) and a fresh bootstrap record; it is deliberately not written to the WAL, since it
	 * reconciles state that predates the load.
	 *
	 * **The label.** The `.catalogname` marker is reconciled *outside* that guard, and the placement is
	 * load-bearing rather than tidy: the header is rewritten during a rename's **work** phase, so after a crash in
	 * the commit window it already carries the new name while the label — written after the commit — does not.
	 * Testing `nameDiffers` would therefore skip the one case the repair exists for. It converges **on load**: a
	 * catalog nobody opens keeps a stale label until something does open it, which is the same bound as everything
	 * else on this path and is accepted rather than chased.
	 *
	 * @param catalogInstance               the catalog contract instance
	 * @param catalogVersion                the version of the catalog
	 * @param storagePartPersistenceService the storage part persistence service
	 * @param bootstrapUsed                 the bootstrap used to load the catalog
	 * @param freshCatalogIdRequired        true when the folder's contents were copied from another catalog
	 */
	private void reconcileStoredCatalogIdentity(
		@Nonnull CatalogContract catalogInstance,
		long catalogVersion,
		@Nonnull CatalogStoragePartPersistenceService<LogFileRecordReference, CollectionFileReference, PersistentStorageDescriptor> storagePartPersistenceService,
		@Nonnull CatalogBootstrap bootstrapUsed,
		boolean freshCatalogIdRequired
	) {
		// verify that the catalog schema is the same as the one in the catalog directory
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = storagePartPersistenceService.getCatalogHeader(
			catalogVersion);
		final boolean nameDiffers = !catalogHeader.catalogName().equals(this.catalogName);
		if (nameDiffers || freshCatalogIdRequired) {
			if (nameDiffers) {
				log.info(
					"Folder `{}` stores catalog `{}` but the engine binds it to `{}` — adapting the stored name.",
					this.catalogStoragePath, catalogHeader.catalogName(), this.catalogName
				);
			}
			final UUID catalogId = freshCatalogIdRequired ? UUID.randomUUID() : catalogHeader.catalogId();
			if (freshCatalogIdRequired) {
				log.info(
					"Catalog `{}` was materialised from copied bytes — minting a fresh catalog id `{}` so it is " +
						"not mistaken for the catalog it was copied from.", this.catalogName, catalogId
				);
			}
			// update name in the catalog header
			storagePartPersistenceService.writeCatalogHeader(
				STORAGE_PROTOCOL_VERSION,
				catalogVersion,
				this.catalogStoragePath,
				ofNullable(catalogHeader.walFileReference())
					.map(it -> new LogFileRecordReference(
						this.walFileNameProvider, it.fileIndex(), it.fileLocation(),
						it.cumulativeChecksum()
					))
					.orElse(null),
				catalogHeader.collectionFileIndex(),
				catalogId,
				this.catalogName,
				catalogHeader.catalogState(),
				catalogHeader.lastEntityCollectionPrimaryKey()
			);

			// update name in the catalog schema - only when it actually changed, since rewriting it bumps the
			// schema version and a restore under the catalog's own name has nothing to reword
			if (nameDiffers) {
				final CatalogSchemaStoragePart catalogSchemaStoragePart = CatalogSchemaStoragePart.deserializeWithCatalog(
					catalogInstance,
					() -> storagePartPersistenceService.getStoragePart(catalogVersion, 1, CatalogSchemaStoragePart.class)
				);
				final CatalogSchema catalogSchema = catalogSchemaStoragePart.catalogSchema();

				// this will not be recorded in the WAL, but it's ok since this is the first time the catalog is loaded
				final CatalogSchema updateCatalogSchema = CatalogSchema._internalBuild(
					catalogSchema.version() + 1,
					this.catalogName,
					NamingConvention.generate(this.catalogName),
					catalogSchema.getDescription(),
					catalogSchema.getConflictResolution().orElse(null),
					catalogSchema.getCatalogEvolutionMode(),
					catalogSchema.getAttributes(),
					catalogSchema.getFulltextLanguages(),
					catalogSchema.getFulltextResources(),
					catalogSchema.getFulltextAnalyzers(),
					MutationEntitySchemaAccessor.INSTANCE
				);
				storagePartPersistenceService.putStoragePart(
					catalogVersion, new CatalogSchemaStoragePart(updateCatalogSchema)
				);
			}

			final PersistentStorageDescriptor flushedDescriptor = storagePartPersistenceService.flush(catalogVersion);

			writeCatalogBootstrap(
				catalogVersion,
				new CatalogBootstrap(
					catalogVersion,
					bootstrapUsed.catalogFileIndex(),
					OffsetDateTime.now(),
					flushedDescriptor.fileLocation()
				)
			);
		}

		// Deliberately unconditional - see the JavaDoc: the header can already be right while the label is still
		// naming the folder's previous occupant, which is precisely the state a crash in the commit window leaves.
		// The call reads before it writes, so a folder whose label already agrees costs one small read.
		CatalogFolderAllocator.reconcileCatalogNameMarker(this.catalogStoragePath, this.catalogName);
	}

	/**
	 * Asserts that the folder this service has just re-opened really does store the catalog it was handed.
	 *
	 * Unlike {@link #reconcileStoredCatalogIdentity} this refuses rather than adapts, and deliberately so: its
	 * only caller is the constructor that follows `replaceWith`, which wrote the new name into the header
	 * moments earlier in this same process. A disagreement here is not a stale header but a broken invariant,
	 * and adapting would paper over it.
	 *
	 * @param catalogVersion                the version of the catalog
	 * @param catalogStoragePath            the path to the catalog storage directory
	 * @param storagePartPersistenceService the storage part persistence service
	 */
	private void verifyCatalogNameMatches(
		long catalogVersion,
		@Nonnull Path catalogStoragePath,
		@Nonnull CatalogStoragePartPersistenceService<LogFileRecordReference, CollectionFileReference, PersistentStorageDescriptor> storagePartPersistenceService
	) {
		// verify that the catalog schema is the same as the one in the catalog directory
		final CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader = storagePartPersistenceService.getCatalogHeader(
			catalogVersion);
		final boolean catalogNameIsSame = catalogHeader.catalogName().equals(this.catalogName);
		Assert.isTrue(
			catalogNameIsSame,
			() -> new UnexpectedCatalogContentsException(
				"Directory " + catalogStoragePath + " contains data of " + catalogHeader.catalogName() +
					" catalog. Cannot load catalog " + this.catalogName + " from this directory!"
			)
		);
	}

	/**
	 * Method stores solely the {@link CatalogBootstrap} record to the catalog bootstrap file. You probably want to use
	 * more high-level method {@link #recordBootstrap(long, int, long, DataStoreMemoryBuffer)} or
	 * {@link #storeHeader(UUID, CatalogState, long, int, TransactionMutation, List, DataStoreMemoryBuffer)} instead.
	 *
	 * A record at catalog version zero is not appended: it replaces the whole file, which is how a warming-up catalog
	 * keeps its bootstrap file at a single record. It is written into a file staged next to the bootstrap file
	 * ({@link #createBootstrapTempWriteHandle()}), synced, and renamed over the published file in one atomic step.
	 * The catalog folder is synced right after the rename and before the confirm phase, so that the files the
	 * previous record named are unlinked only once the record superseding them has reached the device (both syncs
	 * follow `syncWrites`).
	 *
	 * **No runtime failure is thrown once the publication completes.** A failure of the fence, the write or the sync
	 * of the record propagates unchanged: the record is not durable yet, and the caller must treat the publication as
	 * failed. So does a version-0 replacement that cannot be renamed into place, which leaves the previously published
	 * record where it was, and a failure to reopen the write handle after the replacement, although the record is
	 * then in place. Once the publication completes, the caller's bookkeeping - the version it reports, the checkpoint
	 * debt it settles - has to follow the record on disk, so the work that remains logs its failure instead of
	 * throwing it: the folder sync its `UnexpectedIOException`, and the retirement handover in
	 * {@link #releaseUnpublishedRetirements(long)} and the size guard scheduling any `RuntimeException`. An `Error`
	 * still propagates.
	 *
	 * A folder sync that fails after the rename does not fail this method: the rename has already published the
	 * record, so throwing would refuse nothing and only make the callers skip their own bookkeeping - in warm-up, a
	 * flush that throws gets its catalog deactivated. The failure is logged, the sync stays owed
	 * ({@link #catalogFolderSyncOwed}), and what is withheld is this service's deletion only: this and every later
	 * confirm phase of this service keep the retirements parked until a retried sync succeeds.
	 * The success log is emitted after publication and its confirm phase finish.
	 *
	 * Once the publication completes, the time travel size guard is scheduled after {@link #bootstrapWriteLock} is
	 * released: an inline executor runs the guard on the calling thread, and the guard takes
	 * {@link #historyHorizonLock}, which {@link #advanceHistoryHorizon(long)} holds while it waits for the bootstrap
	 * lock. A publication that fails before it completes releases no retirement and schedules no guard; the
	 * retirements stay parked for the next publication that succeeds.
	 *
	 * @param catalogVersion  the version of the catalog
	 * @param bootstrapRecord the bootstrap record to store
	 * @return the stored CatalogBootstrap object
	 * @throws GenericEvitaInternalError if acquiring the bootstrap write lock is interrupted
	 */
	@Nonnull
	private CatalogBootstrap writeCatalogBootstrap(
		long catalogVersion,
		@Nonnull CatalogBootstrap bootstrapRecord
	) {
		final Kryo kryo = this.walKryoPool.obtain();
		try {
			this.bootstrapWriteLock.lockInterruptibly();
			boolean published = false;
			try {
				// THE FENCE. A bootstrap record is a pointer into the data files, and it must never become durable
				// before the bytes it addresses have. Forcing here rather than at the call sites makes that structural:
				// every writer of a bootstrap record - trunk round, compaction, go-live, rename, restore - is covered,
				// including ones added later that would never think to ask.
				if (this.checkpointCoordinator != null) {
					this.checkpointCoordinator.forcePendingSyncs();
				}
				final BootstrapWriteOnlyFileHandle originalBootstrapHandle = this.bootstrapWriteHandle.get();
				final BootstrapWriteOnlyFileHandle bootstrapHandle = getOrCreateNewBootstrapTempWriteHandle(
					catalogVersion, originalBootstrapHandle
				);
				final boolean staged = bootstrapHandle != originalBootstrapHandle;
				try {
					// append to the existing file (we will compact it when the WAL files are purged)
					bootstrapHandle.checkAndExecuteAndSync(
						"store bootstrap record",
						() -> {
						},
						output -> serializeBootstrapRecord(output, bootstrapRecord).payload(),
						(output, catalogBootstrap) -> catalogBootstrap
					);
					if (staged) {
						originalBootstrapHandle.close();
						bootstrapHandle.close();
					}
				} catch (RuntimeException | Error e) {
					// only a staged handle is this method's own to close: on the append path the handle is the live
					// writer, and it stays exactly as it was
					if (staged) {
						closeStagedBootstrapHandleQuietly(bootstrapHandle, e);
					}
					throw e;
				}

				// replace the original handle with new one
				if (staged) {
					// try to atomically rewrite original bootstrap file
					FileUtils.rewriteTargetFileAtomically(
						bootstrapHandle.getTargetFile(), originalBootstrapHandle.getTargetFile()
					);
					// we should be the only writer here, so this should always pass
					Assert.isPremiseValid(
						this.bootstrapWriteHandle.compareAndSet(
							originalBootstrapHandle,
							createBootstrapWriteOnlyHandle(originalBootstrapHandle)
						),
						() -> new GenericEvitaInternalError(
							"Failed to replace the bootstrap write handle in a critical section!")
					);
					// the rename is atomic but not yet durable - until the folder is synced, a power loss may bring
					// the previous file back, and nothing below may unlink what that file still names
					if (this.bootstrapStorageSettings.syncWrites()) {
						this.catalogFolderSyncOwed = true;
					}
				}

				published = true;
				// Settled once per publication, and before the size guard is scheduled: a guard that runs at once
				// sweeps the folder on its own, and it must find a rename that has already been made durable
				// wherever that was possible. A sync owed by an earlier rewrite is retried here as well - an append
				// lands in the renamed file, so until that rename is durable this service must not release the
				// files the previous bootstrap file names
				final boolean supersededFilesMayGo = trySyncCatalogFolderIfOwed();

				// THE CONFIRM PHASE. The record above is durable, so the pointer chain a reload follows now names the
				// files this round wrote - and only now may the generation they superseded be unlinked. Deleting any
				// earlier removes a file the previously published record still reaches, which no bootstrap write is
				// needed to turn into an unloadable catalog. A rewrite whose folder sync is still owed is the
				// exception to "durable": the previous file may come back, so the retirements stay parked until the
				// sync succeeds
				if (supersededFilesMayGo) {
					releaseUnpublishedRetirements(bootstrapRecord.catalogVersion());
				}
			} finally {
				this.bootstrapWriteLock.unlock();
				if (published) {
					// Publication exposes the retired generation to the guard.
					// An inline guard acquires the history horizon lock, so schedule only after unlocking.
					scheduleTimeTravelSizeGuardAfterPublication(bootstrapRecord.catalogVersion());
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GenericEvitaInternalError(
				"Failed to lock the bootstrap file for catalog `" + this.catalogName + "`!",
				"Failed to lock the bootstrap file!",
				e
			);
		} finally {
			this.walKryoPool.free(kryo);
		}
		log.debug("Catalog `{}` stored to `{}`.", this.storagePrefix, this.catalogStoragePath);
		return bootstrapRecord;
	}

	/**
	 * Schedules the time travel size guard after a bootstrap record was published, logging a runtime failure of the
	 * submission instead of throwing it: the record is durable, and a failure escaping the publication would make its
	 * caller skip the bookkeeping that settles it.
	 *
	 * Logging gives up nothing that could still run. {@link Scheduler} refuses a submission only once its executor is
	 * shut down, and a shut-down executor accepts no new work - so the planned tick a refusal leaves set on the task,
	 * which keeps later submissions from reaching the scheduler, holds back nothing. A guard that an inline executor
	 * runs on this thread and that fails has already reset its planned tick in the `finally` of
	 * `DelayedAsyncTask#runTask`, so the task stays schedulable.
	 *
	 * @param publishedCatalogVersion the version of the bootstrap record just published
	 */
	private void scheduleTimeTravelSizeGuardAfterPublication(long publishedCatalogVersion) {
		try {
			scheduleTimeTravelSizeGuard();
		} catch (RuntimeException ex) {
			log.error(
				"Failed to schedule the time travel size guard of catalog `{}` after publishing version {}; the " +
					"publication stands.",
				this.catalogName, publishedCatalogVersion, ex
			);
		}
	}

	/**
	 * Verifies the storage protocol version of the current {@link CatalogHeader} and either upgrades
	 * it in place or signals that a deferred upgrade is required.
	 *
	 * **Eager vs deferred migrations:** v4→v5 rewrites every WAL file on disk and can fail partway through.
	 * The engine drives it through the WAL with
	 * {@link io.evitadb.api.requestResponse.schema.mutation.engine.UpgradeCatalogFormatMutation} so a failure
	 * is observable and the next boot can retry it. A normal open of a v4 catalog throws
	 * {@link CatalogRequiresUpgradeException}. The mutation operator's work phase via
	 * {@link #runStorageProtocolUpgrade} explicitly permits the inline v4→v5 rewrite. The v5→v6 and v6→v9
	 * migrations run inline.
	 *
	 * **Refusals:** protocols 1–3 and unsupported catalog header formats require rebuilding from source data.
	 * Protocols 7 and 8 are 2026.3 development formats and require recreating the catalog. These refusals happen
	 * before any preflight or migration writes. An unknown protocol also fails immediately.
	 *
	 * **Ownership:** every storage part service this method opens is its own until it returns one - none of them is in
	 * the constructor's service map yet, so the constructor's cleanup cannot reach them. A failure of any kind - a
	 * refusal, a failed migration, the deferral of the v4→v5 upgrade - closes every service the method opened before
	 * it propagates; otherwise their read handles of the catalog data file outlive the failed open, and every retry of
	 * the open leaves another set behind. A successful migration closes every service but the one it returns: the
	 * service a migration step ran on and every one opened only to read the header a step wrote are superseded, and
	 * nothing else would close them.
	 *
	 * @param storagePartPersistenceFactory the factory for the storage part persistence service
	 * @param catalogVersion                the version of the catalog
	 * @param allowInlineV4ToV5Upgrade      when {@code true} the method runs the v4→v5 WAL rewrite
	 *                                      inline; when {@code false} (default for normal loads) it
	 *                                      throws {@link CatalogRequiresUpgradeException}
	 * @return the storage part persistence service
	 * @throws ObsoleteStorageProtocolException if the storage protocol is obsolete or unknown
	 * @throws CatalogRequiresUpgradeException  when the catalog is on v4 and inline v4→v5 is not permitted
	 */
	@Nonnull
	private CatalogOffsetIndexStoragePartPersistenceService verifyAndUpgradeStorageFormat(
		@Nonnull Supplier<CatalogOffsetIndexStoragePartPersistenceService> storagePartPersistenceFactory,
		long catalogVersion,
		boolean allowInlineV4ToV5Upgrade
	) throws ObsoleteStorageProtocolException {
		final List<CatalogOffsetIndexStoragePartPersistenceService> openedServices = new ArrayList<>(2);
		try {
			final CatalogOffsetIndexStoragePartPersistenceService currentService = migrateToCurrentStorageFormat(
				() -> {
					final CatalogOffsetIndexStoragePartPersistenceService service = storagePartPersistenceFactory.get();
					openedServices.add(service);
					return service;
				},
				catalogVersion,
				allowInlineV4ToV5Upgrade
			);
			// every migration step flushed what it wrote, so closing a superseded service writes nothing
			IOUtils.closeQuietly(
				openedServices.stream()
					.filter(service -> service != currentService)
					.map(service -> (ExceptionThrowingRunnable) service::close)
					.toArray(ExceptionThrowingRunnable[]::new)
			);
			return currentService;
		} catch (Throwable t) {
			IOUtils.closeQuietly(
				openedServices.stream()
					.map(service -> (ExceptionThrowingRunnable) service::close)
					.toArray(ExceptionThrowingRunnable[]::new)
			);
			throw t;
		}
	}

	/**
	 * Does the work of {@link #verifyAndUpgradeStorageFormat(Supplier, long, boolean)}, opening every storage part
	 * service through the given supplier, which records it for the cleanup on failure.
	 *
	 * @param openService              opens a storage part service of the catalog data file
	 * @param catalogVersion           the version of the catalog
	 * @param allowInlineV4ToV5Upgrade TRUE to run the v4→v5 WAL rewrite inline
	 * @return the storage part persistence service of the catalog at the current protocol
	 * @throws ObsoleteStorageProtocolException if the storage protocol is obsolete or unknown
	 * @throws CatalogRequiresUpgradeException  when the catalog is on v4 and inline v4→v5 is not permitted
	 */
	@Nonnull
	private CatalogOffsetIndexStoragePartPersistenceService migrateToCurrentStorageFormat(
		@Nonnull Supplier<CatalogOffsetIndexStoragePartPersistenceService> openService,
		long catalogVersion,
		boolean allowInlineV4ToV5Upgrade
	) throws ObsoleteStorageProtocolException {
		CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService;
		CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader;
		try {
			// Opening the offset index reads the header that supplies the storage protocol.
			storagePartPersistenceService = openService.get();
			catalogHeader = storagePartPersistenceService.getCatalogHeader(catalogVersion);
		} catch (RuntimeException ex) {
			if (ExceptionUtils.causeChainContains(ex, StoredVersionNotSupportedException.class)) {
				final int bootstrapProtocol = this.bootstrapUsed.storageProtocolVersion();
				if (bootstrapProtocol > STORAGE_PROTOCOL_VERSION) {
					// the header was never read, so only the bootstrap record tells which release wrote the catalog
					throw new ObsoleteStorageProtocolException(
						"Catalog `" + this.catalogName + "` is published by a bootstrap record of storage protocol " +
							bootstrapProtocol + ", newer than this version's " + STORAGE_PROTOCOL_VERSION + ", and " +
							"its catalog header uses a format this version does not read. A catalog written by a " +
							"newer version of evitaDB must be opened by that version.",
						"Catalog `" + this.catalogName + "` was written by a newer version of evitaDB.",
						ex
					);
				}
				throw new ObsoleteStorageProtocolException(
					"Catalog `" + this.catalogName + "` uses an unsupported header format. " +
						CATALOG_REBUILD_ADVICE,
					CATALOG_REBUILD_ADVICE,
					ex
				);
			}
			throw ex;
		}
		final int initialProtocol = catalogHeader.storageProtocolVersion();
		if (initialProtocol >= 1 && initialProtocol <= 3) {
			throw new ObsoleteStorageProtocolException(
				"Catalog `" + catalogHeader.catalogName() + "` uses storage protocol " + initialProtocol +
					", written by evitaDB 2025.7.0 or older. " + CATALOG_REBUILD_ADVICE,
				"Obsolete storage protocol " + initialProtocol + ". " +
					CATALOG_REBUILD_ADVICE
			);
		}
		if (catalogHeader.storageProtocolVersion() == 7 || catalogHeader.storageProtocolVersion() == 8) {
			throw new ObsoleteStorageProtocolException(
				"Catalog `" + catalogHeader.catalogName() + "` carries storage protocol " +
					catalogHeader.storageProtocolVersion() + ", written by a development build of 2026.3; " +
					"recreate it. This development format is neither read nor upgraded.",
				"Catalog `" + catalogHeader.catalogName() + "` uses an unsupported development storage format."
			);
		}
		if (catalogHeader.storageProtocolVersion() == STORAGE_PROTOCOL_VERSION) {
			return storagePartPersistenceService;
		} else {
			if (catalogHeader.storageProtocolVersion() == 4 || catalogHeader.storageProtocolVersion() == 5) {
				LegacyRepresentativeKeyPreflight.verifyBeforeMigrationChain(
					catalogHeader, this.bootstrapUsed.storageProtocolVersion(), storagePartPersistenceService,
					this::createEntityCollectionPersistenceService
				);
			}
			CatalogOffsetIndexStoragePartPersistenceService currentService = storagePartPersistenceService;
			do {
				final int catalogStorageProtocolVersion = catalogHeader.storageProtocolVersion();
				final CatalogHeader<LogFileRecordReference, CollectionFileReference> currentCatalogHeader = catalogHeader;
				if (catalogStorageProtocolVersion == 4) {
					if (!allowInlineV4ToV5Upgrade) {
						// v4→v5 rewrites every WAL file; defer to the engine-level mutation flow so
						// a partial failure is observable in the WAL and the next boot can auto-retry.
						// `loadCatalogInternal` catches this and issues `UpgradeCatalogFormatMutation`.
						throw new CatalogRequiresUpgradeException(
							catalogHeader.catalogName(),
							catalogStorageProtocolVersion,
							PersistenceService.STORAGE_PROTOCOL_VERSION
						);
					}
					Migration_2026_1.upgradeCatalogWalFiles(
						catalogHeader,
						this.catalogStoragePath,
						catalogHeader.walFileReference(),
						this.exportService,
						this.storageSettings,
						(correctedWalRef) -> {
							final LogFileRecordReference walRef = correctedWalRef != null
								? correctedWalRef
								: currentCatalogHeader.walFileReference();
							updateStorageProtocolInCatalogHeader(
								currentCatalogHeader, currentService, 5, walRef
							);
						}
					);
				} else if (catalogStorageProtocolVersion == 5) {
					Migration_2026_2.upgradeFromStorageProtocolVersion_5_to_6(
						catalogHeader,
						currentService,
						this::createEntityCollectionPersistenceService,
						newCatalogHeader -> updateStorageProtocolInCatalogHeader(newCatalogHeader, currentService, 6)
					);
				} else if (catalogStorageProtocolVersion == 6) {
					Migration_2026_3.upgradeFromStorageProtocolVersion_6_to_9(
						catalogHeader,
						this.bootstrapUsed.storageProtocolVersion(),
						currentService,
						this::createEntityCollectionPersistenceService,
						newCatalogHeader -> updateStorageProtocolInCatalogHeader(
							newCatalogHeader, currentService, STORAGE_PROTOCOL_VERSION
						)
					);
				} else {
					// no migration starts from this protocol - reading the header again would find it unchanged
					throw unknownStorageProtocolRefusal(catalogHeader.catalogName(), catalogStorageProtocolVersion);
				}
				// try to initialize the persistence service again - it should now have the correct storage protocol version
				storagePartPersistenceService = openService.get();
				catalogHeader = storagePartPersistenceService.getCatalogHeader(catalogVersion);
				// rinse and repeat
			} while (catalogHeader.storageProtocolVersion() < PersistenceService.STORAGE_PROTOCOL_VERSION);

			return storagePartPersistenceService;
		}
	}

	/**
	 * Creates the refusal of a catalog whose header carries a storage protocol no migration starts from and this
	 * version does not read.
	 *
	 * @param catalogName            the name of the catalog
	 * @param storageProtocolVersion the storage protocol of the catalog header
	 * @return the exception to throw
	 */
	@Nonnull
	private static ObsoleteStorageProtocolException unknownStorageProtocolRefusal(
		@Nonnull String catalogName,
		int storageProtocolVersion
	) {
		return new ObsoleteStorageProtocolException(
			"Catalog `" + catalogName + "` carries the storage protocol " + storageProtocolVersion + " in its " +
				"catalog header, which this version of evitaDB (storage protocol " + STORAGE_PROTOCOL_VERSION + ") " +
				"neither reads nor upgrades. A catalog written by a newer version of evitaDB must be opened by that " +
				"version.",
			"Catalog `" + catalogName + "` carries the unknown storage protocol " + storageProtocolVersion + "."
		);
	}

	/**
	 * Updates the storage protocol version in the catalog header and persists the updated information
	 * using the supplied catalog offset index storage service. It also updates the catalog bootstrap
	 * data after flushing the updated catalog header.
	 *
	 * @param catalogHeader                 The catalog header containing metadata about the catalog.
	 * @param storagePartPersistenceService The service used to manage persistence of the catalog
	 *                                      header and related storage parts.
	 * @param storageProtocolVersion        The new storage protocol version to be set in the catalog header.
	 */
	private void updateStorageProtocolInCatalogHeader(
		@Nonnull CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader,
		@Nonnull CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService,
		int storageProtocolVersion
	) {
		updateStorageProtocolInCatalogHeader(
			catalogHeader, storagePartPersistenceService, storageProtocolVersion,
			catalogHeader.walFileReference()
		);
	}

	/**
	 * Updates the storage protocol version in the catalog header and persists the updated information
	 * using the supplied catalog offset index storage service. It also updates the catalog bootstrap
	 * data after flushing the updated catalog header.
	 *
	 * This overload accepts an explicit WAL file reference, which is used instead of the one from
	 * the catalog header. This is needed during WAL migration when byte positions in the WAL file
	 * change and the stored reference needs to be corrected.
	 *
	 * @param catalogHeader                 the catalog header containing metadata about the catalog
	 * @param storagePartPersistenceService the service used to manage persistence of the catalog
	 *                                      header and related storage parts
	 * @param storageProtocolVersion        the new storage protocol version to be set
	 * @param walFileReference              the WAL file reference to store in the header
	 */
	private void updateStorageProtocolInCatalogHeader(
		@Nonnull CatalogHeader<LogFileRecordReference, CollectionFileReference> catalogHeader,
		@Nonnull CatalogOffsetIndexStoragePartPersistenceService storagePartPersistenceService,
		int storageProtocolVersion,
		@Nullable LogFileRecordReference walFileReference
	) {
		storagePartPersistenceService.writeCatalogHeader(
			storageProtocolVersion,
			catalogHeader.version(),
			this.catalogStoragePath,
			walFileReference,
			catalogHeader.collectionFileIndex(),
			catalogHeader.catalogId(),
			catalogHeader.catalogName(),
			catalogHeader.catalogState(),
			catalogHeader.lastEntityCollectionPrimaryKey()
		);
		final OffsetIndexDescriptor flushedDescriptor = storagePartPersistenceService.flush(catalogHeader.version());
		this.bootstrapUsed = writeCatalogBootstrap(
			catalogHeader.version(),
			new CatalogBootstrap(
				catalogHeader.version(),
				this.bootstrapUsed.catalogFileIndex(),
				OffsetDateTime.now(),
				flushedDescriptor.fileLocation()
			)
		);
	}

	/**
	 * Removes the persistence service from internal index and closes its resources.
	 *
	 * @param collectionFileReference the reference to the collection persistence service
	 */
	private void removeEntityCollectionPersistenceServiceAndClose(
		@Nonnull CollectionFileReference collectionFileReference
	) {
		final DefaultEntityCollectionPersistenceService persistenceService = this.entityCollectionPersistenceServices.remove(
			collectionFileReference);
		if (persistenceService != null) {
			persistenceService.close();
		}
	}

	/**
	 * Copy all necessary bootstrap records to the target bootstrap file from the input file starting from the given
	 * timestamp. The copied records are synced (when `syncWrites` is on) before the method returns, because the
	 * caller renames the target over the published bootstrap file next - and a rename of an unsynced file can surface
	 * as an empty bootstrap file after a power loss.
	 *
	 * @param sinceCatalogVersion   The catalog version from which the records should be copied (including).
	 * @param fromFile              The input file containing the bootstrap records.
	 * @param targetBootstrapHandle The handle of the target bootstrap file to copy the records to.
	 */
	private void copyAllNecessaryBootstrapRecords(
		long sinceCatalogVersion,
		@Nonnull Path fromFile,
		@Nonnull BootstrapWriteOnlyFileHandle targetBootstrapHandle
	) {
		final int recordCount = CatalogBootstrap.getRecordCount(
			fromFile.toFile().length()
		);
		try (
			final ReadOnlyFileHandle readHandle = new ReadOnlyFileHandle(
				fromFile, this.bootstrapStorageSettings, this.bootstrapStorageSettings
			)
		) {
			targetBootstrapHandle.checkAndExecuteAndSync(
				"copy bootstrap record",
				() -> {
				},
				output -> {
					for (int i = 0; i < recordCount; i++) {
						final long startPosition = CatalogBootstrap.getPositionForRecord(i);
						final CatalogBootstrap bootstrapRecord = deserializeCatalogBootstrapRecord(
							startPosition, readHandle);
						Assert.isPremiseValid(
							bootstrapRecord != null,
							() -> new GenericEvitaInternalError("Failed to read the bootstrap record from the file!")
						);

						if (bootstrapRecord.catalogVersion() >= sinceCatalogVersion) {
							// append to the new file
							serializeBootstrapRecord(output, bootstrapRecord);
						}
					}
				}
			);
		} catch (Exception e) {
			throw new UnexpectedIOException(
				"Failed to open catalog bootstrap file `" + fromFile + "`!",
				"Failed to open catalog bootstrap file!",
				e
			);
		}
	}

	/**
	 * Returns the handle a bootstrap record of the given catalog version is written through. A record at version 0
	 * replaces the whole file, so it gets a fresh staged file ({@link #createBootstrapTempWriteHandle()}) that is
	 * renamed over the published one afterwards; any other record is appended through the original handle.
	 *
	 * @param catalogVersion          The version of the catalog.
	 * @param originalBootstrapHandle The original bootstrap handle.
	 * @return The write handle for catalog persistence.
	 * @throws UnexpectedIOException If an error occurs while creating the staged bootstrap file.
	 */
	@Nonnull
	private BootstrapWriteOnlyFileHandle getOrCreateNewBootstrapTempWriteHandle(
		long catalogVersion,
		@Nonnull BootstrapWriteOnlyFileHandle originalBootstrapHandle
	) {
		if (catalogVersion == 0) {
			return createBootstrapTempWriteHandle();
		} else {
			return originalBootstrapHandle;
		}
	}

	/**
	 * Creates a new bootstrap write handle from an existing write-only file handle.
	 *
	 * @param originalBootstrapHandle the original write-only file handle used as the basis for creating the new bootstrap write handle
	 * @return a new WriteOnlyFileHandle with customized configurations based on the provided original handle
	 */
	@Nonnull
	private BootstrapWriteOnlyFileHandle createBootstrapWriteOnlyHandle(
		@Nonnull BootstrapWriteOnlyFileHandle originalBootstrapHandle
	) {
		return new BootstrapWriteOnlyFileHandle(
			originalBootstrapHandle.getTargetFile(),
			this.bootstrapStorageSettings.outputBufferSize(),
			this.bootstrapStorageSettings.syncWrites(),
			this.bootstrapStorageSettings.lockTimeoutSeconds(),
			this.bootstrapStorageSettings
		);
	}

	/**
	 * Creates the write handle of the file a rewrite of the bootstrap file is staged in: the name of the bootstrap
	 * file followed by `.tmp`, in the catalog folder.
	 *
	 * The file lives next to the bootstrap file it is going to replace, so that the replacement
	 * ({@link FileUtils#rewriteTargetFileAtomically(Path, Path)}) is a rename within one directory, which a file system
	 * performs atomically. Staged anywhere else - in `java.io.tmpdir`, say - it would sit on another file store
	 * whenever the storage directory is mounted on its own, as in the documented Docker deployment, and no atomic
	 * replacement would exist: the only move left deletes the published file and copies the new one over it.
	 *
	 * A file already under that name is the leftover of a rewrite that died before its rename, and it is deleted
	 * first: the handle appends, and the new records must start at the beginning of the file. Every rewrite runs
	 * under {@link #bootstrapWriteLock}, so no other rewrite of this service can be using the name meanwhile.
	 *
	 * @return the write handle of the empty staged file
	 * @throws UnexpectedIOException if a leftover cannot be deleted or the staged file cannot be created
	 */
	@Nonnull
	private BootstrapWriteOnlyFileHandle createBootstrapTempWriteHandle() {
		final Path stagedFile = this.catalogStoragePath.resolve(getCatalogBootstrapTempFileName(this.storagePrefix));
		FileUtils.deleteFileIfExists(stagedFile);
		return new BootstrapWriteOnlyFileHandle(
			stagedFile,
			this.bootstrapStorageSettings.outputBufferSize(),
			this.bootstrapStorageSettings.syncWrites(),
			this.bootstrapStorageSettings.lockTimeoutSeconds(),
			this.bootstrapStorageSettings
		);
	}

	/**
	 * Closes the handle of a staged bootstrap rewrite that failed before its rename, keeping the failure that stopped
	 * it as the one the caller sees.
	 *
	 * The staged file has one fixed name, so a handle left open behind a failed rewrite is not harmless: wherever an
	 * open file cannot be deleted, the delete-first of every later rewrite fails against it until the process ends. A
	 * failure to close is attached to the original failure as suppressed rather than replacing it.
	 *
	 * The handle's close waits for its lock interruptibly, and the failure may itself be an interrupt of the staged
	 * write, which leaves the thread's interrupt flag set. The flag is therefore cleared for the close and restored
	 * after it, so that an interrupted rewrite still releases its staged file.
	 *
	 * @param stagedHandle the handle of the staged file, closed or not
	 * @param failure      the failure that stopped the rewrite, rethrown by the caller
	 */
	private static void closeStagedBootstrapHandleQuietly(
		@Nonnull BootstrapWriteOnlyFileHandle stagedHandle,
		@Nonnull Throwable failure
	) {
		final boolean interrupted = Thread.interrupted();
		try {
			stagedHandle.close();
		} catch (RuntimeException | Error closeFailure) {
			failure.addSuppressed(closeFailure);
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * Returns the name of the file a rewrite of the bootstrap file is staged in.
	 *
	 * @param storagePrefix prefix the catalog's files are named with
	 * @return the bootstrap file name followed by `.tmp`
	 */
	@Nonnull
	private static String getCatalogBootstrapTempFileName(@Nonnull String storagePrefix) {
		return storagePrefix + BOOTSTRAP_TEMP_FILE_SUFFIX;
	}

	/**
	 * Removes the catalog persistence service for the specified catalog version.
	 * The service may not necessarily match exactly the passed catalog version. If the catalog version is not found,
	 * method removes the service for the closest lower version - which should be valid for entire version span.
	 *
	 * Method is not thread safe and caller must ensure it's called only from single thread.
	 *
	 * @param catalogVersion the catalog version to remove the persistence service for
	 */
	private void removeCatalogPersistenceServiceForVersion(long catalogVersion) {
		try {
			this.cpsvLock.lockInterruptibly();
			if (catalogVersion == 0) {
				if (this.warmUpVersionCardinality > 1) {
					this.warmUpVersionCardinality--;
				} else if (this.warmUpVersionCardinality == 1) {
					this.warmUpVersionCardinality = 0;
					doRemoveCatalogPersistenceServiceForVersion(catalogVersion);
				}
			} else {
				doRemoveCatalogPersistenceServiceForVersion(catalogVersion);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new GenericEvitaInternalError(
				"Failed to lock the catalog persistence service for catalog `" + this.catalogName + "`!",
				"Failed to lock the catalog persistence service!",
				e
			);
		} finally {
			if (this.cpsvLock.isHeldByCurrentThread()) {
				this.cpsvLock.unlock();
			}
		}
	}

	/**
	 * Internal method for removing catalog persistence service for the specified catalog version. No locking,
	 * no cardinality checks - just removal. Method is meant to be called from {@link #removeCatalogPersistenceServiceForVersion(long)}
	 * only.
	 *
	 * @param catalogVersion the catalog version to remove the persistence service for
	 */
	private void doRemoveCatalogPersistenceServiceForVersion(long catalogVersion) {
		final int index = Arrays.binarySearch(this.catalogPersistenceServiceVersions, catalogVersion);
		final int lookupIndex = index >= 0 ? index : (-index - 2);
		if (lookupIndex >= 0 && lookupIndex < this.catalogPersistenceServiceVersions.length) {
			final long versionToRemove = this.catalogPersistenceServiceVersions[lookupIndex];
			this.catalogPersistenceServiceVersions = ArrayUtils.removeLongFromArrayOnIndex(
				this.catalogPersistenceServiceVersions, lookupIndex);
			// remove the service and release its resources
			final CatalogOffsetIndexStoragePartPersistenceService storageService = this.catalogStoragePartPersistenceService.remove(
				versionToRemove);
			storageService.close();
		} else {
			// the version to remove might already have been removed, so we do nothing
		}
	}

	/**
	 * Creates an index of the previous catalog versions based on the specified catalog version array and bootstrap file
	 * path. It uses binary search to quickly locate min / max version indexes and then indexes all versions between
	 * them and for each version stores the previous version.
	 *
	 * @param catalogVersions an array of catalog versions
	 * @return a {@link MaterializedVersionBlock} object that contains PREVIOUS VERSION and CURRENT VERSION TIMESTAMP
	 * (this is a little bit hacky, but we avoid declaring new record type)
	 */
	@Nonnull
	private List<MaterializedVersionBlock> createMaterializedVersionBlocks(
		@Nonnull long... catalogVersions
	) {
		final List<MaterializedVersionBlock> blocks = new ArrayList<>(catalogVersions.length);
		for (long catalogVersion : catalogVersions) {
			final CatalogBootstrap[] catalogBootstraps = localizeCatalogBootstrapPair(
				this.storagePrefix,
				this.catalogStoragePath,
				this.bootstrapStorageSettings,
				catalogVersion,
				(catalogBootstrap, version) -> Long.compare(catalogBootstrap.catalogVersion(), version),
				0
			);
			blocks.add(
				new MaterializedVersionBlock(
					catalogBootstraps[0] == null ?
						resolveBlockStartVersionOf(catalogBootstraps[1]) :
						catalogBootstraps[0].catalogVersion() + 1,
					catalogBootstraps[1].catalogVersion(),
					catalogBootstraps[1].timestamp()
				)
			);
		}
		return blocks;
	}

	/**
	 * Reports changes in non-flushed record size every second.
	 *
	 * @param catalogName     name of the catalog
	 * @param nonFlushedBlock non-flushed block information
	 */
	private void reportNonFlushedContents(@Nonnull String catalogName, @Nonnull NonFlushedBlock nonFlushedBlock) {
		final long now = getNowEpochMillis();
		if (this.lastReportTimestamp < now - 1000 || nonFlushedBlock.recordCount() == 0) {
			this.lastReportTimestamp = now;
			new OffsetIndexNonFlushedEvent(
				catalogName,
				FileType.CATALOG,
				catalogName,
				nonFlushedBlock.recordCount(),
				nonFlushedBlock.estimatedMemorySizeInBytes()
			).commit();
		}
	}

	/**
	 * Finds the first available file index for the given entity type.
	 *
	 * @param entityType           the type of entity
	 * @param entityTypePrimaryKey the primary key of the entity type
	 * @return the first available file index
	 */
	private int findFirstAvailableFileIndex(@Nonnull String entityType, int entityTypePrimaryKey) {
		final Pattern pattern = getEntityCollectionDataStoreFileNamePattern(entityType, entityTypePrimaryKey);
		final File[] entityCollectionFiles = Objects.requireNonNull(
			this.catalogStoragePath.toFile()
				.listFiles(
					(dir, name) -> name.endsWith(ENTITY_COLLECTION_FILE_SUFFIX)
				)
		);
		if (entityCollectionFiles.length == 0) {
			return 0;
		} else {
			int maxIndex = -1;
			for (File entityCollectionFile : entityCollectionFiles) {
				final String name = entityCollectionFile.getName();
				final Matcher matcher = pattern.matcher(name);
				if (matcher.matches()) {
					final int index = Integer.parseInt(matcher.group(1));
					if (maxIndex < index) {
						maxIndex = index;
					}
				}
			}
			return maxIndex + 1;
		}
	}

	/**
	 * Reads the first bootstrap record from this service's resolved storage prefix.
	 *
	 * @return the first bootstrap record, or an empty optional when no complete record is available
	 */
	@Nonnull
	private Optional<CatalogBootstrap> readFirstCatalogBootstrap() {
		return readFirstCatalogBootstrap(this.storagePrefix, this.catalogStoragePath, this.bootstrapStorageSettings);
	}

	/**
	 * Returns the bootstrap record and catalog header of the oldest catalog version still retained on disk (the first
	 * record in the bootstrap file). This is the basis for the WAL-rotation purge driven by
	 * {@link ObsoleteFileMaintainer}: the catalog data file referenced by this bootstrap is the lowest index that is
	 * kept, so deleting everything strictly below it never removes a file that a retained bootstrap record still
	 * references, and - because that file is by definition not eligible for deletion - the header read itself can never
	 * target an already purged file. This mirrors the time-travel branch of {@link #purgeAllObsoleteFiles()}.
	 *
	 * @return the data files info of the oldest retained catalog version, or {@code null} when no bootstrap is available
	 */
	@Nullable
	private DataFilesBulkInfo fetchOldestRetainedDataFilesInfo() {
		return readFirstCatalogBootstrap()
			.map(it -> new DataFilesBulkInfo(it, fetchCatalogHeader(it)))
			.orElse(null);
	}

	/**
	 * Fetches the catalog header for the given catalog bootstrap record.
	 *
	 * @param bootstrap bootstrap record
	 * @return the catalog header
	 */
	@Nonnull
	private CatalogHeader<LogFileRecordReference, CollectionFileReference> fetchCatalogHeader(
		@Nonnull CatalogBootstrap bootstrap
	) {
		final String catalogFileName = getCatalogDataStoreFileName(this.storagePrefix, bootstrap.catalogFileIndex());
		final Path catalogFilePath = this.catalogStoragePath.resolve(catalogFileName);
		return readCatalogHeader(this.storageSettings, catalogFilePath, bootstrap, this.recordTypeRegistry);
	}

	/**
	 * Retrieves the materialized version block of the catalog at a given moment in time.
	 *
	 * @param moment The specific point in time to retrieve the catalog version information for.
	 *               If null, the method will consider the latest available moment and version.
	 * @param delta  The delta to apply to the resolved catalog version.
	 * @return A {@link MaterializedVersionBlock} representing the range of catalog versions and the corresponding timestamp
	 * at the specified or resolved moment.
	 * @throws TemporalDataNotAvailableException If unable to locate temporal data for the specified moment.
	 */
	@Nonnull
	private MaterializedVersionBlock getCatalogVersionAt(
		@Nullable OffsetDateTime moment,
		int delta
	) throws TemporalDataNotAvailableException {
		final CatalogBootstrap[] catalogBootstraps;
		if (moment == null) {
			final String bootstrapFileName = getCatalogBootstrapFileName(this.storagePrefix);
			final Path catalogStoragePath = this.catalogStoragePath;
			final Path bootstrapFilePath = catalogStoragePath.resolve(bootstrapFileName);
			final File bootstrapFile = bootstrapFilePath.toFile();
			if (bootstrapFile.exists()) {
				final int recordCount = CatalogBootstrap.getRecordCount(
					bootstrapFile.length()
				);
				if (recordCount >= 1) {
					catalogBootstraps = new CatalogBootstrap[]{
						null,
						deserializeCatalogBootstrapRecord(this.bootstrapStorageSettings, bootstrapFilePath, 0)
					};
				} else {
					throw new TemporalDataNotAvailableException();
				}
			} else {
				throw new TemporalDataNotAvailableException();
			}
		} else {
			catalogBootstraps = localizeCatalogBootstrapPair(
				this.storagePrefix,
				this.catalogStoragePath,
				this.bootstrapStorageSettings,
				moment,
				(catalogBootstrap, timestamp) -> catalogBootstrap.timestamp().compareTo(timestamp),
				delta
			);
		}
		final long endVersion = Math.min(catalogBootstraps[1].catalogVersion(), getLastCatalogVersion());
		return new MaterializedVersionBlock(
			Math.min(
				endVersion,
				catalogBootstraps[0] == null ?
					resolveBlockStartVersionOf(catalogBootstraps[1]) :
					catalogBootstraps[0].catalogVersion() + 1
			),
			endVersion,
			catalogBootstraps[1].timestamp()
		);
	}

	/**
	 * A data file retirement waiting for the bootstrap record that supersedes the file.
	 *
	 * @param roundVersion         catalog version of the round that scheduled the retirement; a published record
	 *                             releases the retirement once it names this version or a newer one
	 * @param lastVersionUsingFile the last catalog version that may still read the file
	 * @param path                 path of the retired file, reported when its handover fails
	 * @param action               hands the file over to the {@link ObsoleteFileMaintainer}, given the last catalog
	 *                             version that may still read the file at least; the version must not be lower than
	 *                             that of the retirement handed over before it
	 */
	private record ParkedRetirement(
		long roundVersion,
		long lastVersionUsingFile,
		@Nonnull Path path,
		@Nonnull LongConsumer action
	) {}

	/**
	 * DTO for passing the identified conflict in entity names for certain naming convention.
	 */
	record EntityNamingConventionConflict(
		@Nonnull EntitySchemaContract conflictingSchema,
		@Nonnull NamingConvention convention,
		@Nonnull String conflictingName
	) {
	}

	/**
	 * DTO for holding file information during catalog duplication.
	 */
	record FileInfo(
		@Nonnull Path path,
		@Nonnull String suffix,
		int suffixPriority,
		@Nonnull Instant creationTime
	) {
	}

	/**
	 * Supplier that reads catalog bootstrap records from the catalog bootstrap file.
	 */
	private static class CatalogBootstrapSupplier implements Supplier<CatalogBootstrap>, Closeable {
		private final ReadOnlyFileHandle readHandle;
		private int position;

		public CatalogBootstrapSupplier(
			@Nonnull Path bootstrapFilePath,
			@Nonnull StorageSettings storageSettings
		) {
			this.readHandle = new ReadOnlyFileHandle(
				bootstrapFilePath,
				storageSettings,
				storageSettings
			);
		}

		@Nullable
		@Override
		public CatalogBootstrap get() {
			if (this.position + CatalogBootstrap.BOOTSTRAP_RECORD_SIZE > this.readHandle.getLastWrittenPosition()) {
				return null;
			}
			final CatalogBootstrap catalogBootstrap = deserializeCatalogBootstrapRecord(this.position, this.readHandle);
			this.position += CatalogBootstrap.BOOTSTRAP_RECORD_SIZE;
			return catalogBootstrap;
		}

		@Override
		public void close() {
			this.readHandle.close();
		}
	}

}
