/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.store.engine;


import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.util.Pool;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.requestResponse.mutation.EngineMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.metric.event.storage.FileType;
import io.evitadb.dataType.ClassifierType;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.function.Functions;
import io.evitadb.spi.store.catalog.persistence.CatalogStorageFootprint;
import io.evitadb.spi.store.catalog.shared.model.TransactionMutationWithWalReference;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.engine.EnginePersistenceService;
import io.evitadb.spi.store.engine.model.AdoptableCatalogFolder;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.spi.store.engine.model.CatalogInventoryDivergence;
import io.evitadb.spi.store.engine.model.EngineState;
import io.evitadb.spi.store.engine.model.RetiredFolder;
import io.evitadb.spi.store.engine.model.UnprocessedTransactionRecord;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.model.reference.TransactionMutationWithWalFileReference;
import io.evitadb.store.offsetIndex.io.OffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.ReadOnlyFileHandle;
import io.evitadb.store.offsetIndex.io.WriteOnlyFileHandle;
import io.evitadb.store.offsetIndex.io.WriteOnlyOffHeapWithFileBackupHandle;
import io.evitadb.store.catalog.CatalogStorageFootprintMeasurer;
import io.evitadb.store.catalog.Migration_2026_1;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.kryo.KryoFactory;
import io.evitadb.store.wal.EngineMutationLog;
import io.evitadb.store.wal.WalKryoConfigurer;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ClassifierUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.FolderLock;
import io.evitadb.utils.IOUtils;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import static io.evitadb.store.offsetIndex.model.StorageRecord.read;

/**
 * Default implementation of the {@link EnginePersistenceService} interface that provides functionality
 * for managing engine state, WAL operations, and transactions.
 *
 * This service is responsible for:
 * - Reading and writing engine state to persistent storage
 * - Managing Write-Ahead Log (WAL) operations
 * - Handling transactions and mutations
 * - Providing access to committed mutations
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@Slf4j
public class DefaultEnginePersistenceService implements EnginePersistenceService<LogFileRecordReference> {
	/**
	 * First storage protocol that guarantees the cumulative-checksum framing of the engine WAL. The framing itself
	 * predates it, so an engine state stored below it may hold either WAL format and goes through the legacy
	 * converter (`Migration_2026_1`), which tells the two apart. From this protocol on the normal WAL reader validates
	 * and recovers the files itself.
	 */
	private static final int CHECKSUMMED_WAL_STORAGE_PROTOCOL_VERSION = 5;

	/**
	 * Storage configuration options.
	 */
	private final StorageSettings storageSettings;

	/**
	 * Scheduler for asynchronous operations.
	 */
	private final Scheduler scheduler;

	/**
	 * The folder lock instance that is used for safeguarding exclusive access to the catalog storage directory.
	 */
	private final FolderLock folderLock;

	/**
	 * This lock synchronizes the access to the write ahead log file.
	 */
	private final ReentrantLock walWriteLock = new ReentrantLock();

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
	 * Pool contains instances of {@link Kryo} that are used for serializing engine state data.
	 */
	private final Pool<Kryo> dataKryoPool = new Pool<>(true, false, 16) {
		@Override
		protected Kryo create() {
			return KryoFactory.createKryo(EngineKryoConfigurer.INSTANCE);
		}
	};

	/**
	 * Manager for off-heap memory allocation and deallocation.
	 */
	private final OffHeapMemoryManager offHeapMemoryManager;

	/**
	 * Path to the bootstrap file that contains the engine state.
	 */
	private final Path bootstrapFilePath;

	/**
	 * Keeper for managing observable outputs during write operations.
	 */
	private final ObservableOutputKeeper observableOutputKeeper;

	/**
	 * Write-ahead log for storing mutations before they are committed to the main storage.
	 */
	@Nullable private EngineMutationLog mutationLog;

	/**
	 * Current state of the engine.
	 */
	private EngineState<LogFileRecordReference> engineState;

	/**
	 * Boot-time divergence between the persisted {@link EngineState}'s catalog inventory and the catalog folders
	 * that are actually present on disk. Computed once during construction by `computeCatalogInventoryDivergence`,
	 * and exposed to `Evita` through {@link #getPendingCatalogInventoryDivergence()} so it can be drained as
	 * WAL-backed engine mutations once {@code EngineTransactionManager} is available. Stays at
	 * {@link CatalogInventoryDivergence#EMPTY} for fresh services or when the persisted state already matches the
	 * on-disk reality.
	 */
	@Nonnull private CatalogInventoryDivergence pendingCatalogInventoryDivergence = CatalogInventoryDivergence.EMPTY;

	/**
	 * Flag indicating whether the engine state was newly created.
	 */
	@Getter private boolean created;

	/**
	 * Flag indicating whether the service has been closed.
	 */
	@Getter private boolean closed;

	/**
	 * Creates a new instance of DefaultEnginePersistenceService.
	 * The constructor releases the acquired resources if initialization fails.
	 *
	 * An engine state stored by an older storage protocol is stamped with the current one. Below
	 * `CHECKSUMMED_WAL_STORAGE_PROTOCOL_VERSION` the legacy converter runs over the WAL first and the stamped state is
	 * published at once, so a later start does not run the converter again. From that protocol on the stamp stays in
	 * memory until the next bootstrap write - normally the first committed engine mutation - publishes it, so a
	 * catalog upgrade refused during this start leaves the released engine bootstrap on disk.
	 *
	 * @param storageOptions     configuration options for storage
	 * @param transactionOptions configuration options for transactions
	 * @param scheduler          scheduler for asynchronous operations
	 */
	public DefaultEnginePersistenceService(
		@Nonnull StorageOptions storageOptions,
		@Nonnull TransactionOptions transactionOptions,
		@Nonnull Scheduler scheduler
	) {
		this.storageSettings = new StorageSettings(storageOptions, transactionOptions);
		this.scheduler = scheduler;

		OffHeapMemoryManager memoryManager = null;
		ObservableOutputKeeper outputKeeper = null;
		FolderLock lock = null;
		try {
			this.offHeapMemoryManager = memoryManager = new OffHeapMemoryManager(
				this.storageSettings.transactionMemoryBufferLimitSizeBytes(),
				this.storageSettings.transactionMemoryRegionCount(),
				this.storageSettings
			);
			this.observableOutputKeeper = outputKeeper = new ObservableOutputKeeper(
				this.storageSettings.lockTimeoutSeconds(),
				this.storageSettings.waitOnCloseSeconds(),
				scheduler
			);
			this.folderLock = lock = new FolderLock(this.storageSettings.storageDirectory());
			this.bootstrapFilePath = this.storageSettings.storageDirectory()
				.resolve(EnginePersistenceService.getBootstrapFileName());
			initialize();
		} catch (RuntimeException | Error failure) {
			// Close the file handles before releasing the storage directory lock.
			final AutoCloseable[] acquired = {this.mutationLog, memoryManager, outputKeeper, lock};
			for (final AutoCloseable resource : acquired) {
				if (resource != null) {
					try {
						resource.close();
					} catch (Throwable closeFailure) {
						if (closeFailure != failure) {
							failure.addSuppressed(closeFailure);
						}
					}
				}
			}
			throw failure;
		}
	}

	/**
	 * Loads the engine state and verifies its WAL while the storage lock is held.
	 */
	private void initialize() {
		// We need to do this before we create the write handle, because it will create the file if it doesn't exist.
		final boolean bootstrapFileExists = this.bootstrapFilePath.toFile().exists();

		// Either read existing engine state or create a new one
		if (bootstrapFileExists) {
			this.engineState = readEngineState();
			this.created = false;
			final int storageProtocolVersion = this.engineState.storageProtocolVersion();
			if (storageProtocolVersion < STORAGE_PROTOCOL_VERSION) {
				// Keep the logical version and the other fields, including the catalog-to-folder bindings.
				final EngineState.Builder<LogFileRecordReference> upgradedState = EngineState.builder(this.engineState)
					.storageProtocolVersion(STORAGE_PROTOCOL_VERSION);
				if (storageProtocolVersion < CHECKSUMMED_WAL_STORAGE_PROTOCOL_VERSION) {
					final LogFileRecordReference correctedWalRef = Migration_2026_1.upgradeEngineWalFiles(
						this.storageSettings.storageDirectory(),
						this.engineState.walReference(),
						this.storageSettings
					);
					if (correctedWalRef != null) {
						upgradedState.walFileReference(correctedWalRef);
					}
					// Publish immediately so a later start does not run the legacy converter again.
					rewriteEngineStateInPlace(upgradedState.build());
				} else {
					// Protocol 5 and later guarantee checksum framing. Let the normal WAL reader handle recovery.
					// Defer the bootstrap stamp to the next engine write.
					this.engineState = upgradedState.build();
				}
			}
		} else {
			this.engineState = createNewEngineState(this.storageSettings);
			this.created = true;
		}

		// Initialize the write-ahead log if there are any WAL files present
		this.mutationLog = createWalIfAnyWalFilePresent(
			this.engineState.version(),
			getPublishedWalReference(),
			this.storageSettings,
			this.scheduler,
			this.walKryoPool
		);

		// Fail-loud startup invariant check.
		//
		// The engine state bootstrap file and the WAL are kept in lock-step by EngineTransactionManager: the WAL is
		// appended first, then the bootstrap file is rewritten with the matching version. Any disagreement between
		// the two on startup signals that the previous run left persistent state in an inconsistent shape —
		// typically either a crash between the two writes, or a WAL/state file that has been externally tampered
		// with. Silently recovering from drift would mask the root cause and can wedge the engine in subtle ways.
		// We surface the condition immediately.
		//
		// Legitimate non-matching cases permitted here:
		//
		// 1. `walVersion == stateVersion` — the normal post-commit steady state.
		// 2. `walVersion == 0 && stateVersion == 1` — a never-used service whose initial engine state is stored at
		//    version 1 before any WAL file exists (also covers a rebooted fresh service that never saw a committed
		//    mutation).
		// 3. `walVersion == stateVersion + 1` — an OS-level crash inside the fused critical section of
		//    `appendWalAndStoreState` between the WAL append and the bootstrap rewrite. The WAL entry is durable,
		//    the work-phase side effects already happened before the fused call, but the bootstrap still reports
		//    the old version. Forward WAL replay reconciles the bootstrap at a higher layer
		//    (`EngineTransactionManager.replayCrashedMutationIfNeeded`) without appending to the WAL.
		//
		// Any other combination still throws — those indicate actual corruption or tampering and require operator
		// intervention.
		//
		// This check runs BEFORE the classify/drain/divergence block below so a drifted state cannot be
		// silently "healed" on the way past. That block is a pure value computation and rewrites no bootstrap,
		// but the drain it runs first does delete folders — and preserving the drift on disk untouched is
		// critical for post-mortem diagnosis.
		final long walVersion = getLastVersionInMutationStream();
		final long stateVersion = this.engineState.version();
		Assert.isPremiseValid(
			walVersion == stateVersion
				|| (walVersion == 0L && stateVersion == 1L)
				|| walVersion == stateVersion + 1L,
			() -> "Engine state / WAL version drift detected on startup! " +
				"WAL lastWrittenVersion=" + walVersion + ", engineState.version=" + stateVersion + ". " +
				"Refusing to boot — the on-disk state is inconsistent and requires operator intervention. " +
				"Allowed combinations are: walVersion == stateVersion, " +
				"(walVersion == 0 && stateVersion == 1), or walVersion == stateVersion + 1 " +
				"(the single-mutation crash window recovered by forward WAL replay)."
		);

		// The reconciliation here is a pure value computation: we capture which catalogs are now
		// missing on disk, which previously-missing catalogs reappeared, and which folders are
		// brand new. The persisted bootstrap is **not** rewritten. `Evita` later drains this
		// divergence as proper WAL-backed engine mutations once `EngineTransactionManager` exists,
		// preserving the WAL-first invariant and making the boot-time reconciliation observable through CDC.
		if (!this.created) {
			// Classify once and use the verdicts twice: removing abandoned folders is a side effect and has to
			// stay out of the divergence computation, which must remain a pure value.
			final List<CatalogFolderClassification> classifications = CatalogFolderClassifier.classify(
				this.storageSettings.storageDirectory(), this.engineState
			);
			final List<String> removedFolders = CatalogFolderCleaner.drain(
				this.storageSettings.storageDirectory(), classifications
			);
			this.pendingCatalogInventoryDivergence = computeCatalogInventoryDivergence(
				classifications, removedFolders, this.engineState
			);
		}
	}

	/**
	 * Creates a CatalogWriteAheadLog if there are any WAL files present in the catalog file path.
	 *
	 * @param version            the version of the engine
	 * @param storageSettings     the storage options
	 * @param scheduler          the executor service
	 * @param kryoPool           the Kryo pool
	 * @return a EngineMutationLog object if WAL files are present, otherwise null
	 */
	@Nullable
	static EngineMutationLog createWalIfAnyWalFilePresent(
		long version,
		@Nonnull LogFileRecordReference logFileRecordReference,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler,
		@Nonnull Pool<Kryo> kryoPool
	) {
		final Path storageFolder = storageSettings.storageDirectory();
		final File[] walFiles = storageFolder
			.toFile()
			.listFiles((dir, name) -> name.endsWith(WAL_FILE_SUFFIX));
		return walFiles == null || walFiles.length == 0 ?
			null :
			new EngineMutationLog(
				version, logFileRecordReference, storageFolder, kryoPool,
				storageSettings, scheduler
			);
	}

	@Override
	public boolean isNew() {
		return this.created;
	}

	@Override
	public long getVersion() {
		return this.engineState.version();
	}

	@Nonnull
	@Override
	public EngineState<LogFileRecordReference> getEngineState() {
		return this.engineState;
	}

	@Nonnull
	@Override
	public CatalogInventoryDivergence getPendingCatalogInventoryDivergence() {
		return this.pendingCatalogInventoryDivergence;
	}

	@Nonnull
	@Override
	public List<CatalogFolderId> drainRetiredFolders() {
		// `this.engineState` is the post-replay snapshot: `rewriteEngineStateAtNextVersion` swaps the field as part
		// of writing the bootstrap, so the tombstone the replay staged is visible here without being passed in.
		final RetiredFolder[] retiredFolders = this.engineState.retiredFolders();
		if (retiredFolders.length == 0) {
			return List.of();
		}

		final List<CatalogFolderClassification> classifications = CatalogFolderClassifier.classify(
			this.storageSettings.storageDirectory(), this.engineState
		);
		// Narrowed to the tombstoned folders rather than draining everything the classifier calls expendable. The
		// construction-time pass already covered the rest against the on-disk shape the crash left, and re-deriving
		// it from a healed state would widen what this deletes on the strength of a state change it never saw the
		// disk for. Which folders are RETIRED is still the classifier's answer, so a tombstone naming a folder that
		// is bound again is ignored here exactly as it is there.
		final List<CatalogFolderClassification> retired = new ArrayList<>(retiredFolders.length);
		final Set<String> foldersOnDisk = CollectionUtils.createHashSet(classifications.size());
		for (final CatalogFolderClassification classification : classifications) {
			foldersOnDisk.add(classification.folderName());
			if (classification.state() == CatalogFolderState.RETIRED) {
				retired.add(classification);
			}
		}

		final Set<String> removedFolderNames = Set.copyOf(
			CatalogFolderCleaner.drain(this.storageSettings.storageDirectory(), retired)
		);
		// Same two terms as `computeCatalogInventoryDivergence`, and for the same reason: a folder removed a moment
		// ago and one that was already absent are equally provably gone, and only the second covers a deletion that
		// succeeded on an earlier run without a commit following it.
		final List<CatalogFolderId> drainedFolders = new ArrayList<>(retiredFolders.length);
		for (final RetiredFolder retiredFolder : retiredFolders) {
			final String folderName = retiredFolder.folderId().id();
			if (removedFolderNames.contains(folderName) || !foldersOnDisk.contains(folderName)) {
				drainedFolders.add(retiredFolder.folderId());
			}
		}
		return drainedFolders;
	}

	@Override
	public void storeEngineState(@Nonnull EngineState<LogFileRecordReference> engineState) {
		this.created = false;
		// Validate that the version is incremented by exactly one — this is the
		// public entry point for WAL-backed state transitions, so the new version
		// must correspond to exactly one appended mutation.
		Assert.isPremiseValid(
			(this.engineState == null && engineState.version() == 1) ||
				(this.engineState != null && this.engineState.version() + 1 == engineState.version()),
			this.engineState == null ?
				"Engine state version must be 1 when creating new engine state!" :
				"Engine state version must be incremented by one when storing new engine state! " +
					"Current version: " + this.engineState.version() + ", new version: " + engineState.version()
		);
		writeBootstrapFile(engineState);
	}

	/**
	 * Rewrites the bootstrap file in place without advancing the engine version counter.
	 *
	 * Its one caller is the constructor, which publishes the current protocol stamp right after the legacy WAL
	 * converter ran on an engine state stored below `CHECKSUMMED_WAL_STORAGE_PROTOCOL_VERSION`; a newer stored
	 * protocol keeps its stamp in memory until the next engine mutation publishes it. Only storage-layer metadata
	 * changes here and the change is **not** backed by a WAL entry, so bumping the version counter would drift the
	 * engine state version ahead of the WAL and permanently wedge the engine.
	 *
	 * @param engineState the reconciled engine state to persist; must have the
	 *                    same version as the current in-memory state
	 */
	private void rewriteEngineStateInPlace(@Nonnull EngineState<LogFileRecordReference> engineState) {
		Assert.isPremiseValid(
			this.engineState != null && this.engineState.version() == engineState.version(),
			() -> "In-place engine state rewrite must preserve the version counter! " +
				"Current version: " + (this.engineState == null ? "<none>" : this.engineState.version()) +
				", new version: " + engineState.version()
		);
		writeBootstrapFile(engineState);
	}

	/**
	 * Forward-replay reconciliation of the bootstrap file.
	 *
	 * Only callable during forward WAL replay. The WAL must already contain a committed mutation
	 * at `newState.version()` — this method just reconciles the bootstrap file with that committed
	 * entry without appending to WAL.
	 *
	 * This path exists to recover from the single OS-crash window inside the fused critical section
	 * of `appendWalAndStoreState`, in which the WAL entry was durably written but the bootstrap
	 * rewrite never completed. The caller (`EngineTransactionManager.replayCrashedMutationIfNeeded`)
	 * has already re-applied the committed mutation to the in-memory `ExpandedEngineState`; this
	 * method persists the reconciled snapshot.
	 *
	 * Preconditions (asserted via `Assert.isPremiseValid`):
	 *
	 * - `newState.version() == this.engineState.version() + 1`
	 * - `this.mutationLog != null && this.mutationLog.getLastWrittenVersion() == newState.version()`
	 *
	 * Holds the WAL write lock to prevent any interleaving append from observing the intermediate
	 * state; the lock is always released before returning.
	 *
	 * @param newState engine state at the next version to persist; must not be null
	 */
	@Override
	public void rewriteEngineStateAtNextVersion(@Nonnull EngineState<LogFileRecordReference> newState) {
		this.walWriteLock.lock();
		try {
			final long currentVersion = this.engineState.version();
			final long targetVersion = newState.version();
			Assert.isPremiseValid(
				currentVersion + 1L == targetVersion,
				() -> "Forward-replay bootstrap rewrite must advance engine state by exactly one version! " +
					"Current version: " + currentVersion + ", target version: " + targetVersion
			);
			Assert.isPremiseValid(
				this.mutationLog != null
					&& this.mutationLog.getLastWrittenVersion() == targetVersion,
				() -> "Forward-replay bootstrap rewrite requires the WAL to already contain a committed " +
					"mutation at the target version! Target version: " + targetVersion +
					", WAL lastWrittenVersion=" +
					(this.mutationLog == null ? "<no WAL>" : this.mutationLog.getLastWrittenVersion())
			);
			// WAL already holds the committed mutation — we just reconcile the bootstrap.
			writeBootstrapFile(newState);
		} finally {
			this.walWriteLock.unlock();
		}
	}

	/**
	 * Stages the engine state next to the bootstrap file, atomically replaces it, and updates the in-memory
	 * state. When write syncing is enabled, syncs the staged contents before the rename and the directory
	 * afterwards. A directory sync failure after publication is logged, so callers can finish bookkeeping.
	 *
	 * @param engineState the state to publish, after the caller has enforced its version invariant
	 * @throws UnexpectedIOException when the staged file cannot be written or atomically moved into place
	 */
	private void writeBootstrapFile(@Nonnull EngineState<LogFileRecordReference> engineState) {
		final Path bootstrapDirectory = this.bootstrapFilePath.getParent();
		final Path tmpFile = bootstrapDirectory.resolve(this.bootstrapFilePath.getFileName() + ".tmp");
		FileUtils.deleteFileIfExists(tmpFile);
		try (
			final WriteOnlyFileHandle writeHandle = new WriteOnlyFileHandle(
				FileType.ENGINE,
				"engine",
				tmpFile,
				this.storageSettings.outputBufferSize(),
				this.storageSettings.syncWrites(),
				this.storageSettings,
				this.storageSettings,
				this.observableOutputKeeper
			)
		) {
			// Write the engine state to persistent storage
			writeHandle.checkAndExecuteAndSync(
				"write engine state",
				Functions.noOpRunnable(),
				observableOutput -> {
					final Kryo writeKryo = this.dataKryoPool.obtain();
					try {
						// Create a storage record with the engine state
						new StorageRecord<>(
							writeKryo,
							observableOutput,
							engineState.version(),
							true,
							engineState
						);
					} finally {
						// Return Kryo instance to the pool
						this.dataKryoPool.free(writeKryo);
					}
				}
			);
		}

		FileUtils.rewriteTargetFileAtomically(tmpFile, this.bootstrapFilePath);
		if (this.storageSettings.syncWrites()) {
			try {
				FileUtils.syncDirectory(bootstrapDirectory);
			} catch (UnexpectedIOException e) {
				// The new state is already visible. Throwing here would make the caller roll back its WAL append.
				log.error(
					"Could not sync engine bootstrap directory `{}` after publishing version {}. " +
						"The replacement may be lost on power failure.",
					bootstrapDirectory, engineState.version(), e
				);
			}
		}

		// Update the current engine state
		this.engineState = engineState;

		// replay starts after the version this record publishes, so the log files holding nothing newer are no
		// longer needed by recovery - without this the log keeps the version it was opened at, and the rotated
		// files queued for removal stay on disk until a restart opens it at a later one
		final EngineMutationLog theMutationLog = this.mutationLog;
		if (theMutationLog != null) {
			try {
				theMutationLog.walProcessedUntil(engineState.version());
			} catch (RuntimeException ex) {
				// The record above is already published, so nothing after it may fail the write - a caller rolling
				// back on failure would remove WAL bytes the published record references. A closed log only records
				// the version without throwing; the refusal this catch exists for is a scheduler rejecting the
				// removal because it has been shut down. The rejection is terminal for this remover: it stays planned
				// with nothing scheduled behind it, so no later publish in this process schedules it again. The log's
				// own final removal pass at close can still delete the files that are due by then; the others wait
				// for a rotation after the next start, which lists the folder and queues the files beyond the kept
				// count again.
				log.warn(
					"Failed to schedule the removal of WAL files processed up to engine version {}.",
					engineState.version(), ex
				);
			}
		}
	}

	/**
	 * Appends a transaction mutation to the WAL **without** advancing the engine state. Test-only — production
	 * code must use {@link #appendWalAndStoreState} so the WAL append and the matching bootstrap rewrite happen
	 * atomically and the WAL-first invariant cannot be violated by mistake.
	 *
	 * Retained on the concrete implementation (and removed from the SPI) so tests exercising deliberate WAL ↔
	 * engine-state desynchronization — startup-invariant negative tests and forward-replay setup — can construct
	 * the desync state that the fused primitive prevents by construction. Any caller outside {@code src/test}
	 * is a bug.
	 */
	@Nonnull
	public TransactionMutationWithWalFileReference appendWal(
		long version,
		@Nonnull UUID transactionId,
		@Nonnull EngineMutation<?> mutation
	) {
		this.walWriteLock.lock();
		try {
			return doAppendWalLocked(version, transactionId, mutation);
		} finally {
			this.walWriteLock.unlock();
		}
	}

	/**
	 * Fused WAL-first commit.
	 *
	 * Appends the transaction mutation to the WAL AND writes the matching engine state to the bootstrap file as one
	 * indivisible critical section guarded by `walWriteLock`. This removes the window in which a caller could,
	 * through a refactoring mistake, advance engine state without a matching WAL append and silently violate the
	 * startup invariant.
	 *
	 * On success both `getLastVersionInMutationStream()` and `getEngineState().version()` equal `version` by
	 * construction.
	 *
	 * Failure semantics (all-or-nothing): if `stateFactory` throws, the WAL append is rolled back (the WAL restored
	 * to its pre-append bytes and the mutation log re-opened over it), then the throwable is rethrown.
	 */
	@Nonnull
	@Override
	public TransactionMutationWithWalReference appendWalAndStoreState(
		long version,
		@Nonnull UUID transactionId,
		@Nonnull EngineMutation<?> mutation,
		@Nonnull Function<TransactionMutationWithWalReference, EngineState<LogFileRecordReference>> stateFactory
	) {
		this.walWriteLock.lock();
		try {
			// Validate the WAL-backed version invariant BEFORE any side-effect so
			// a non-incremental call cannot leave the WAL or bootstrap file partially
			// advanced.
			final long currentVersion = this.engineState.version();
			Assert.isPremiseValid(
				currentVersion + 1 == version,
				() -> "Engine state version must be incremented by one when storing new engine state! " +
					"Current version: " + currentVersion + ", new version: " + version
			);

			// Initialize WAL up front so we can read its file path for the rollback
			// snapshot before the append touches it.
			@SuppressWarnings("resource") final EngineMutationLog log = ensureMutationLogInitialized();

			// Capture pre-append state for rollback on factory failure (Option A).
			// We remember the WAL file path and its physical size so we can
			// truncate back exactly to the pre-append offset if the state factory
			// throws. When the pre-append size is zero the WAL file was freshly
			// created by this call and will be deleted instead of truncated.
			final Path preAppendWalFilePath = log.getWalFilePath();
			final long preAppendWalFileSize = preAppendWalFilePath.toFile().length();
			final LogFileRecordReference preAppendWalReference = this.engineState.walReference();

			final TransactionMutationWithWalFileReference txRef = doAppendWalLocked(version, transactionId, mutation);

			// Invoke the state factory and store the resulting engine state. If
			// the factory throws we roll the WAL append back and rethrow.
			try {
				final EngineState<LogFileRecordReference> newEngineState = stateFactory.apply(txRef);
				Assert.isPremiseValid(
					newEngineState != null && newEngineState.version() == version,
					() -> "State factory must return a non-null engine state at version " + version +
						", but returned " + (newEngineState == null ? "<null>" : "version=" + newEngineState.version())
				);
				// We already hold walWriteLock and have already enforced the
				// `current + 1 == version` invariant up front, so bypass the
				// public storeEngineState re-check and write the bootstrap file
				// directly. This keeps the WAL append + bootstrap write as a
				// single fused critical section.
				this.created = false;
				// the publish - nothing that can fail may follow it in this block, because the catch below would
				// roll back the WAL append the published record already references
				writeBootstrapFile(newEngineState);
				return txRef;
			} catch (Throwable t) {
				rollbackWalAppend(
					preAppendWalFilePath, preAppendWalFileSize, preAppendWalReference, txRef.walReference(), t
				);
				throw t;
			}
		} finally {
			this.walWriteLock.unlock();
		}
	}

	/**
	 * Lazily initialises {@link #mutationLog} on first use and returns the non-null reference so
	 * callers can chain accesses without re-reading the field (which would force them through a
	 * nullable read again). Idempotent — subsequent calls return the existing log. Caller must
	 * hold {@code walWriteLock} so the assignment is safely published to other threads that
	 * observe the field through the lock.
	 */
	@Nonnull
	private EngineMutationLog ensureMutationLogInitialized() {
		if (this.mutationLog == null) {
			this.mutationLog = new EngineMutationLog(
				getVersion(),
				getPublishedWalReference(),
				this.storageSettings.storageDirectory(),
				this.walKryoPool,
				this.storageSettings,
				this.scheduler
			);
		}
		return this.mutationLog;
	}

	/**
	 * Returns the reference the engine WAL is opened at - the one the published engine state carries, or the start
	 * of the first WAL file while that state has processed no transaction yet. Opening the log at the first file
	 * whenever a reference exists fails once the retention has removed that file, which it does as soon as the
	 * versions in it are published.
	 *
	 * @return the reference the log continues after
	 */
	@Nonnull
	private LogFileRecordReference getPublishedWalReference() {
		final LogFileRecordReference walReference = this.engineState.walReference();
		return walReference == null ?
			new LogFileRecordReference(EnginePersistenceService::getWalFileName) : walReference;
	}

	/**
	 * Shared WAL-append primitive used by both {@link #appendWal} (test-only desync helper) and
	 * {@link #appendWalAndStoreState} (production fused commit). Serializes the mutation into an
	 * off-heap buffer, builds the {@link TransactionMutation} header and appends the pair to the
	 * mutation log. Caller must hold {@code walWriteLock}.
	 */
	@Nonnull
	private TransactionMutationWithWalFileReference doAppendWalLocked(
		long version,
		@Nonnull UUID transactionId,
		@Nonnull EngineMutation<?> mutation
	) {
		@SuppressWarnings("resource") final EngineMutationLog log = ensureMutationLogInitialized();

		// Initialize handle for writing WAL data to off-heap memory
		try (
			final WriteOnlyOffHeapWithFileBackupHandle logWriteHandle = new WriteOnlyOffHeapWithFileBackupHandle(
				this.storageSettings.transactionWorkDirectory().resolve(transactionId + ".tmp"),
				this.storageSettings.outputBufferSize(),
				this.storageSettings.syncWrites(),
				this.observableOutputKeeper,
				this.offHeapMemoryManager,
				this.storageSettings,
				this.storageSettings
			)
		) {
			// Write the mutation to the WAL and get its size in bytes
			final int mutationSizeInBytes = logWriteHandle.checkAndExecute(
				"write mutation",
				() -> {
				},
				output -> {
					final Kryo writeKryo = this.walKryoPool.obtain();
					try {
						// Create a storage record with the mutation
						final StorageRecord<Mutation> record = new StorageRecord<>(
							output, version, true,
							theOutput -> {
								// Serialize the mutation using Kryo
								writeKryo.writeClassAndObject(output, mutation);
								return mutation;
							}
						);
						// Return the size of the record
						return record.fileLocation().recordLength();
					} finally {
						// Return Kryo instance to the pool
						this.walKryoPool.free(writeKryo);
					}
				}
			);

			// Create a transaction mutation with the mutation size
			final TransactionMutation transactionMutation = new TransactionMutation(
				transactionId, version, 1, mutationSizeInBytes, OffsetDateTime.now()
			);

			// Append the transaction mutation to the WAL
			return new TransactionMutationWithWalFileReference(
				log.append(
					transactionMutation,
					// when reading is done, the off-heap memory will be released automatically
					logWriteHandle.toReadOffHeapWithFileBackupReference()
				),
				transactionMutation
			);
		}
	}

	/**
	 * Rolls the most recent WAL append back to the captured pre-append position.
	 *
	 * The rollback implements the all-or-nothing semantics of `appendWalAndStoreState`: on a failure after a
	 * successful WAL append the WAL is restored byte for byte to what it was before the call, and the mutation log
	 * is re-opened over it.
	 *
	 * - An append that rotated the WAL landed in a file of its own, created by that very rotation and holding nothing
	 *   but the transaction being rolled back. That file is deleted first, which makes the pre-append file the newest
	 *   one again.
	 * - The file the log appended to before the call is then cut back to the size it had before the call, which
	 *   removes the rolled-back transaction - or the trailer the rotation finalized the file with. The size is used
	 *   rather than the published engine state's WAL reference, because after a crash between rotation and the
	 *   first append the reference points into the finalized file before the one the append landed in, and that
	 *   file has nothing to give back. When no transaction preceded the call the file was created by it and is
	 *   deleted instead.
	 * - Finally the mutation log is re-opened from the published reference, the way startup opens it, so its
	 *   in-memory last written version and cumulative checksum match the disk. Leaving it closed until the next
	 *   append would hide a WAL that is on disk from every reader in the meantime - the system change capture
	 *   catching a lagging subscriber up would read nothing. A failure to re-open is attached to `cause` rather than
	 *   thrown over it; the next append then opens the log itself.
	 *
	 * None of the bytes removed were ever published - the bootstrap write is what failed or never ran - so the
	 * deletions are not the kind `.claude/rules/durability-model.md` forbids.
	 *
	 * This is called under `walWriteLock` so no concurrent append can observe the intermediate state.
	 *
	 * @param preAppendWalFilePath  the WAL file the log appended to before the call
	 * @param preAppendWalFileSize  the size of that file before the call
	 * @param preAppendWalReference the WAL reference of the engine state before the call
	 * @param appendedWalReference  the reference of the record the rolled-back append wrote
	 * @param cause                 the failure being rolled back, which collects a failure to re-open the log
	 */
	private void rollbackWalAppend(
		@Nonnull Path preAppendWalFilePath,
		long preAppendWalFileSize,
		@Nullable LogFileRecordReference preAppendWalReference,
		@Nonnull LogFileRecordReference appendedWalReference,
		@Nonnull Throwable cause
	) {
		// the log holds the file open and caches its last written version and checksum - close it before the files
		// change underneath it
		if (this.mutationLog != null) {
			IOUtils.closeQuietly(this.mutationLog::close);
			this.mutationLog = null;
		}
		final Path appendedWalFilePath = appendedWalReference.toFilePath(this.storageSettings.storageDirectory());
		if (!appendedWalFilePath.equals(preAppendWalFilePath)) {
			// the append rotated: the file it landed in was created for it and holds only the rolled-back transaction
			FileUtils.deleteFileIfExists(appendedWalFilePath);
		}
		if (
			preAppendWalFileSize > 0L && preAppendWalReference != null && preAppendWalReference.fileLocation() != null
		) {
			// a prior WAL record existed - restore the file the append went to, not the file the reference points into
			truncateWalFile(preAppendWalFilePath, preAppendWalFileSize);
		} else {
			// The WAL file was freshly created by the failing call; deleting it
			// leaves the service in the same shape as before the call.
			FileUtils.deleteFileIfExists(preAppendWalFilePath);
		}
		try {
			this.mutationLog = createWalIfAnyWalFilePresent(
				getVersion(), getPublishedWalReference(), this.storageSettings, this.scheduler, this.walKryoPool
			);
		} catch (RuntimeException ex) {
			cause.addSuppressed(ex);
		}
	}

	/**
	 * Cuts an engine WAL file down to the given length.
	 *
	 * @param walFilePath the WAL file to truncate
	 * @param length      the length the file is cut down to
	 * @throws UnexpectedIOException when the file cannot be truncated
	 */
	private static void truncateWalFile(@Nonnull Path walFilePath, long length) {
		try (RandomAccessFile randomAccessFile = new RandomAccessFile(walFilePath.toFile(), "rw")) {
			randomAccessFile.setLength(length);
		} catch (IOException ex) {
			throw new UnexpectedIOException(
				"Failed to truncate an engine log file: " + walFilePath,
				"Failed to truncate an engine log file!",
				ex
			);
		}
	}

	@Nonnull
	@Override
	public Optional<TransactionMutation> getFirstNonProcessedTransactionInWal(long version) {
		if (this.mutationLog == null) {
			// If WAL is not initialized, there are no transactions
			return Optional.empty();
		} else {
			// Get the first non-processed transaction from the WAL
			return this.mutationLog.getFirstNonProcessedTransaction(this.engineState.walReference())
			                       .map(TransactionMutationWithWalFileReference::transactionMutation);
		}
	}

	@Nonnull
	@Override
	public Stream<EngineMutation<?>> getCommittedMutationStream(long version) {
		if (this.mutationLog == null) {
			// If WAL is not initialized, there are no mutations
			return Stream.empty();
		} else {
			// Get stream of committed mutations from the WAL
			return this.mutationLog.getCommittedMutationStream(version);
		}
	}

	@Nonnull
	@Override
	public Stream<EngineMutation<?>> getCommittedLiveMutationStream(
		long startVersion, long requestedVersion, @Nonnull VersionSource versionSource
	) {
		if (this.mutationLog == null) {
			// If WAL is not initialized, there are no mutations
			return Stream.empty();
		} else {
			return this.mutationLog.getCommittedLiveMutationStream(startVersion, requestedVersion, versionSource);
		}
	}

	@Nonnull
	@Override
	public Optional<UnprocessedTransactionRecord<LogFileRecordReference>> getUnprocessedTransaction() {
		// Forward-replay helper. Composes `mutationLog.getFirstNonProcessedTransaction` (which returns the
		// transaction header + WAL reference past the engine state's walRef) with the engine-mutation body read
		// at the same version, so the caller gets the full replay payload (`version`, `mutation`, `walReference`)
		// in one round-trip.
		//
		// Contract: empty result is reserved for legitimate "no work to do" cases — the WAL was never
		// initialised, or the engine state's walReference already covers everything in the WAL. Detecting
		// a transaction header without a matching engine-mutation body is a structural data-integrity
		// violation (every committed `TransactionMutation` header in the engine WAL must be followed by
		// exactly one body); we surface that as `WriteAheadLogCorruptedException` (WalKind.ENGINE) so the corruption
		// is visible at the persistence boundary rather than being re-encoded as an absent return value
		// the caller would have to translate back into an error.
		if (this.mutationLog == null) {
			return Optional.empty();
		}
		final Optional<TransactionMutationWithWalFileReference> headerOpt =
			this.mutationLog.getFirstNonProcessedTransaction(this.engineState.walReference());
		if (headerOpt.isEmpty()) {
			return Optional.empty();
		}
		final TransactionMutationWithWalFileReference header = headerOpt.get();
		final long version = header.transactionMutation().getVersion();

		// Locate the first business mutation that immediately follows the transaction header. For
		// engine-level transactions there is exactly one business mutation per version, so we return the first
		// non-header mutation whose preceding header matches the target version.
		try (final Stream<EngineMutation<?>> stream = this.mutationLog.getCommittedMutationStream(version)) {
			TransactionMutation headerAtTargetVersion = null;
			for (final Iterator<EngineMutation<?>> iterator = stream.iterator(); iterator.hasNext(); ) {
				final EngineMutation<?> next = iterator.next();
				if (next instanceof TransactionMutation txMutation) {
					if (txMutation.getVersion() == version) {
						headerAtTargetVersion = txMutation;
					} else {
						// We have crossed into the next transaction without finding the body for our header
						// at `version`. The WAL is structurally malformed — header present, body absent.
						throw WriteAheadLogCorruptedException.headerWithoutBody(version, txMutation.getVersion());
					}
				} else if (headerAtTargetVersion != null) {
					return Optional.of(new UnprocessedTransactionRecord<>(version, next, header.walReference()));
				}
			}
			// Iterator exhausted before we found a body for the header at `version`. Either the WAL was
			// truncated mid-record or the body was never durably written. Either way the WAL is
			// malformed at this version.
			throw WriteAheadLogCorruptedException.truncatedMidRecord(version);
		}
	}

	@Nonnull
	@Override
	public Stream<EngineMutation<?>> getReversedCommittedMutationStream(@Nullable Long version) {
		if (this.mutationLog == null) {
			// If WAL is not initialized, there are no mutations
			return Stream.empty();
		} else {
			// Get stream of committed mutations in reverse order from the WAL
			return this.mutationLog.getCommittedReversedMutationStream(version == null ? getVersion() : version);
		}
	}

	@Override
	public void truncateWriteAheadLog(@Nonnull LogFileRecordReference walReference) {
		// A replayed state may carry a short WAL reference. With no unprocessed transaction,
		// truncating to that reference would cut committed data.
		if (getLastVersionInMutationStream() <= this.engineState.version()) {
			return;
		}
		if (walReference.fileLocation() != null) {
			final Path filePath = walReference.toFilePath(this.storageSettings.storageDirectory());
			// Only the newest WAL file can carry the unfinished tail this method discards. A file the WAL rotated away
			// from ends with the trailer rotation finalized it with, and the reference stops short of exactly that
			// whenever the last transaction it covers is the last one of the file - which is what a crash between
			// rotation and the first append into the next file leaves behind. Cutting the trailer off would make
			// the next startup read the tail of a transaction as the file's version range and refuse to boot.
			final Path nextFilePath = new LogFileRecordReference(
				walReference.walFileNameProvider(), walReference.fileIndex() + 1, null, 0L
			).toFilePath(this.storageSettings.storageDirectory());
			if (nextFilePath.toFile().exists()) {
				return;
			}
			if (filePath.toFile().length() > walReference.fileLocation().endPosition()) {
				log.info(
					"Engine log file contains more data than expected, truncating it to {} bytes: {}",
					walReference.fileLocation().endPosition(), filePath
				);
				truncateWalFile(filePath, walReference.fileLocation().endPosition());
			}
		}
	}

	@Override
	public long getLastVersionInMutationStream() {
		if (this.mutationLog == null) {
			// If WAL is not initialized, return 0 as the last version
			return 0L;
		} else {
			// Get the last written version from the WAL - the whole log, not its active file, which holds nothing
			// right after a rotation. A log without any transaction (-1) is the same as no log: the process died before
			// the first change was written
			return Math.max(0L, this.mutationLog.getLastWrittenVersion());
		}
	}

	@Override
	public long getFirstReplayableVersion() {
		if (this.mutationLog == null) {
			// If WAL is not initialized, nothing was ever removed from it
			return -1L;
		} else {
			return this.mutationLog.getFirstReplayableVersion();
		}
	}

	@Override
	public void close() {
		if (!this.closed) {
			this.closed = true;
			if (this.mutationLog != null) {
				this.walWriteLock.lock();
				try {
					IOUtils.closeQuietly(this.mutationLog::close);
				} finally {
					this.walWriteLock.unlock();
				}
			}
			// Close all resources quietly (without throwing exceptions)
			IOUtils.closeQuietly(
				this.offHeapMemoryManager::close,
				// Close cached file streams before releasing the lock on their directory.
				this.observableOutputKeeper::close,
				this.folderLock::close
			);
		}
	}

	/**
	 * Reads the engine state from the persistent storage.
	 *
	 * @return the engine state read from storage
	 */
	@Nonnull
	private EngineState<LogFileRecordReference> readEngineState() {
		final EngineState<LogFileRecordReference> engineState;
		try (
			final ReadOnlyFileHandle readOnlyFileHandle = new ReadOnlyFileHandle(
				null,
				FileType.ENGINE,
				"engine",
				this.bootstrapFilePath,
				this.storageSettings,
				this.storageSettings
			)
		) {
			//noinspection unchecked
			engineState = readOnlyFileHandle.execute(
				observableInput ->
					(EngineState<LogFileRecordReference>) read(
						observableInput,
						(theInput, recordLength) -> {
							final Kryo readKryo = this.dataKryoPool.obtain();
							try {
								// Deserialize the EngineState object from the input stream
								return readKryo.readObject(theInput, EngineState.class);
							} finally {
								// Return Kryo instance to the pool
								this.dataKryoPool.free(readKryo);
							}
						}
					).payload()
			);
		}

		return engineState;
	}

	/**
	 * Computes the divergence between the persisted engine state and the catalog folders that are actually on
	 * disk — without performing any side effects.
	 *
	 * Three categories are detected:
	 *
	 * - Catalogs registered as active or inactive whose folder is no longer present → `becomeMissing`.
	 * - Catalogs that previously sat in the `missingCatalogs` bucket whose folder has reappeared → `reappeared`.
	 * - Folders on disk that are unknown to the engine state **and offered for adoption** → `autoDiscovered`.
	 *
	 * A registered catalog is looked up through its **binding**, never by assuming its folder is named after it —
	 * that assumption is exactly what this line of work removes. An unreferenced folder is put through
	 * {@link CatalogFolderClassifier}, and only a {@link CatalogFolderState#FOREIGN} one is adoptable; everything
	 * else is reported and left where it is. Before this, *every* unknown directory was registered as a catalog,
	 * which turned an operator's stray folder into a catalog the engine claimed to own.
	 *
	 * Each list is sorted alphabetically so the resulting WAL trail is deterministic across reboots over the same
	 * on-disk shape. The persistence service does not rewrite the bootstrap here — `Evita` drains the divergence
	 * after `EngineTransactionManager` is wired by emitting one engine mutation per entry, which preserves the
	 * WAL-first invariant and makes the reconciliation observable through CDC.
	 *
	 * A fourth category is reported rather than detected: the tombstoned folders that are provably gone, either
	 * because the drain that ran just before this removed them or because they were already absent. They produce
	 * no mutation — the engine simply needs to know, so that the next engine-state commit stops carrying their
	 * tombstones.
	 *
	 * @param classifications verdicts {@link CatalogFolderClassifier} reached for the storage directory
	 * @param removedFolders  folders the drain removed, in the order it processed them
	 * @param engineState the current engine state to compare against the on-disk folder contents
	 * @return divergence record; never null, possibly {@link CatalogInventoryDivergence#EMPTY}
	 */
	@Nonnull
	private static CatalogInventoryDivergence computeCatalogInventoryDivergence(
		@Nonnull List<CatalogFolderClassification> classifications,
		@Nonnull List<String> removedFolders,
		@Nonnull EngineState<LogFileRecordReference> engineState
	) {
		final Set<String> foldersOnDisk = CollectionUtils.createHashSet(classifications.size());
		for (final CatalogFolderClassification classification : classifications) {
			foldersOnDisk.add(classification.folderName());
		}
		final Set<String> removedFolderNames = Set.copyOf(removedFolders);
		// every name the engine already knows, in any bucket - a folder whose bare name collides with one
		// of these cannot be adopted under that name, whatever folder the catalog itself lives in
		final Set<String> registeredCatalogNames = CollectionUtils.createHashSet(
			engineState.activeCatalogs().length + engineState.inactiveCatalogs().length +
				engineState.missingCatalogs().length
		);
		Collections.addAll(registeredCatalogNames, engineState.activeCatalogs());
		Collections.addAll(registeredCatalogNames, engineState.inactiveCatalogs());
		Collections.addAll(registeredCatalogNames, engineState.missingCatalogs());

		// Tombstones whose folder is provably gone. Both terms are needed and neither subsumes the other: the
		// drain covers a folder removed a moment ago, while the absence check covers one whose removal succeeded
		// on an earlier run that never got to record the fact - a crash between the delete and the next commit.
		final List<CatalogFolderId> drainedFolders = new ArrayList<>(engineState.retiredFolders().length);
		for (final RetiredFolder retiredFolder : engineState.retiredFolders()) {
			final String folderName = retiredFolder.folderId().id();
			if (removedFolderNames.contains(folderName) || !foldersOnDisk.contains(folderName)) {
				drainedFolders.add(retiredFolder.folderId());
			}
		}

		final ArrayList<String> becomeMissing = new ArrayList<>(16);
		final ArrayList<String> reappeared = new ArrayList<>(16);
		final ArrayList<AdoptableCatalogFolder> autoDiscovered = new ArrayList<>(16);

		// Active / inactive catalogs whose bound folder vanished while the engine was down.
		for (final String catalog : engineState.activeCatalogs()) {
			if (boundFolderPresent(engineState, foldersOnDisk, catalog)) {
				continue;
			}
			log.warn("Registered active catalog `{}` is missing on disk — staging MISSING transition.", catalog);
			becomeMissing.add(catalog);
		}
		for (final String catalog : engineState.inactiveCatalogs()) {
			if (boundFolderPresent(engineState, foldersOnDisk, catalog)) {
				continue;
			}
			log.warn("Registered inactive catalog `{}` is missing on disk — staging MISSING transition.", catalog);
			becomeMissing.add(catalog);
		}

		// Previously-missing catalogs whose folder reappeared — they will be demoted back to INACTIVE.
		for (final String catalog : engineState.missingCatalogs()) {
			if (boundFolderPresent(engineState, foldersOnDisk, catalog)) {
				log.info("Previously missing catalog `{}` has reappeared on disk — staging INACTIVE restoration.", catalog);
				reappeared.add(catalog);
			}
		}

		// Everything the engine state does not reference, sorted into what may be adopted and what may not.
		for (final CatalogFolderClassification classification : classifications) {
			final String folderName = classification.folderName();
			switch (classification.state()) {
				case REFERENCED -> {
					// already accounted for above, through the binding rather than through the folder name
				}
				case FOREIGN -> {
					// Checked *before* the folder is touched. Adoption renames the folder into the shape the
					// engine allocates and only then dispatches a registration mutation, which validates the
					// name - so a folder whose name is not a usable catalog name would be moved first and
					// rejected second, failing boot reconciliation outright and leaving the operator's import
					// renamed. A folder we cannot adopt must be left exactly as it was found.
					if (!isAdoptableCatalogName(folderName, registeredCatalogNames)) {
						continue;
					}
					log.info("Discovered previously unknown catalog on disk — staging INACTIVE registration: {}",
						folderName);
					// the folder name doubles as the catalog name here, and only here: a FOREIGN folder is
					// suffix-free by definition, so the two are the same string. Reading the name from the
					// catalog's own header instead — which is what would let a folder/header mismatch be
					// *detected* rather than silently accepted — needs an open offset index, and boot
					// classification has no persistence service to get one from. Recorded as a known gap.
					autoDiscovered.add(new AdoptableCatalogFolder(folderName, new CatalogFolderId(folderName)));
				}
				case UNCLAIMED -> log.warn(
					"Storage folder `{}` is shaped like one evitaDB allocated but no catalog claims it — leaving " +
						"it untouched. Rename it to a name without the `_<number>` suffix to have it adopted.",
					folderName
				);
				case JUNK -> log.warn(
					"Storage folder `{}` holds no catalog bootstrap file and is not referenced — leaving it " +
						"untouched.", folderName
				);
				case PROVISIONAL -> {
					// already removed by the drain that ran before this, or left in place for the next boot
					// because the removal failed - either way it is not part of the divergence
				}
				case RETIRED -> {
					// removed by the drain that ran before this, or left in place for the next boot because the
					// removal failed - a removed one is reported through `drainedFolders`, a surviving one keeps
					// its tombstone so the next boot tries again
				}
				// an arrow-form switch *statement* is not exhaustiveness-checked, so a seventh state would
				// otherwise be dropped on the floor here - in the one place that decides what happens to a
				// folder nobody claims
				default -> throw new GenericEvitaInternalError(
					"Unhandled catalog folder state `" + classification.state() + "` for folder `" +
						folderName + "`!"
				);
			}
		}

		if (becomeMissing.isEmpty() && reappeared.isEmpty() && autoDiscovered.isEmpty() && drainedFolders.isEmpty()) {
			return CatalogInventoryDivergence.EMPTY;
		}

		// Sort each bucket so the WAL trail is deterministic across reboots over the same on-disk shape.
		Collections.sort(becomeMissing);
		Collections.sort(reappeared);
		autoDiscovered.sort(Comparator.comparing(AdoptableCatalogFolder::catalogName));
		return new CatalogInventoryDivergence(becomeMissing, reappeared, autoDiscovered, drainedFolders);
	}

	/**
	 * Tells whether a discovered folder may be adopted under its own name.
	 *
	 * Two ways it may not. The name may not be a legal catalog name at all — a directory in the storage root is
	 * whatever an operator called it, while a catalog name has to satisfy the classifier format. Or the name may
	 * already belong to a registered catalog, which lives in a folder of its own; adopting would then be a second
	 * catalog claiming a taken name.
	 *
	 * Both are reported and the folder is left untouched, because both are situations only a human can resolve —
	 * and because the alternative is worse than doing nothing: adoption renames the folder before the mutation
	 * that would reject it ever runs, so the failure would arrive after the import had already been moved.
	 *
	 * @param folderName              name of the discovered folder, which doubles as the candidate catalog name
	 * @param registeredCatalogNames  every catalog name the engine state already knows, in any bucket
	 * @return true when the folder can be offered for adoption
	 */
	private static boolean isAdoptableCatalogName(
		@Nonnull String folderName,
		@Nonnull Set<String> registeredCatalogNames
	) {
		if (registeredCatalogNames.contains(folderName)) {
			log.warn(
				"Storage folder `{}` looks like a catalog placed here by hand, but a catalog of that name is " +
					"already registered and lives elsewhere — leaving the folder untouched. Rename it to a free " +
					"catalog name to have it adopted.",
				folderName
			);
			return false;
		}
		try {
			ClassifierUtils.validateClassifierFormat(ClassifierType.CATALOG, folderName);
			return true;
		} catch (RuntimeException ex) {
			log.warn(
				"Storage folder `{}` looks like a catalog placed here by hand, but its name cannot be a catalog " +
					"name ({}) — leaving the folder untouched. Rename it to a valid catalog name to have it " +
					"adopted.",
				folderName, ex.getMessage()
			);
			return false;
		}
	}

	/**
	 * Tells whether the folder a catalog is bound to is actually present on disk.
	 *
	 * The lookup goes through the binding rather than assuming the folder carries the catalog's name. Once a
	 * folder outlives a rename the two differ, and matching by name would report a perfectly healthy catalog as
	 * missing — which stages a MISSING transition and takes it out of service.
	 *
	 * @param engineState   state carrying the name-to-folder bindings
	 * @param foldersOnDisk names of every directory found under the storage root
	 * @param catalogName   catalog whose folder is being looked for
	 * @return true when the catalog is bound to a folder that exists
	 */
	private static boolean boundFolderPresent(
		@Nonnull EngineState<LogFileRecordReference> engineState,
		@Nonnull Set<String> foldersOnDisk,
		@Nonnull String catalogName
	) {
		final CatalogFolderId folderId = engineState.boundFolderIdFor(catalogName);
		return folderId != null && foldersOnDisk.contains(folderId.id());
	}

	/**
	 * Creates a new engine state with default values.
	 *
	 * @param storageSettings storage configuration options
	 * @return newly created engine state
	 */
	@Nonnull
	private EngineState<LogFileRecordReference> createNewEngineState(@Nonnull StorageSettings storageSettings) {
		// A directory name is NOT a catalog name. This path runs whenever the engine bootstrap is absent - a
		// storage root copied to another host, restored from a filesystem backup, or one whose bootstrap was
		// corrupted and removed - which is exactly the disaster-recovery situation, and it is the one boot path
		// that has no engine state to consult. Taking every directory name as a catalog name was correct only
		// while a folder was named after its catalog. Now that folders carry a generation, it would register
		// catalog `products_1` for a folder holding catalog `products`, and the load would then *adapt the
		// stored name to match* - permanently renaming the catalog after its own directory, silently, with no
		// way back short of restoring a backup.
		//
		// So the same classification the normal boot path uses decides here too, against an empty state: a
		// suffix-free folder holding a bootstrap is foreign and adoptable, which registers a legacy installation
		// exactly as before, while anything carrying a generation suffix is unclaimed - reported, left alone,
		// and recovered by renaming it suffix-free. Reading the catalog's real name out of the folder's
		// `.catalogname` marker would recover more of these automatically and is the natural next step; it is
		// not needed for correctness, and it must not be taken before the ambiguity of two folders claiming one
		// name is resolved.
		final List<CatalogFolderClassification> classifications = CatalogFolderClassifier.classify(
			storageSettings.storageDirectory(),
			EngineState.<LogFileRecordReference>builder().version(1L).build()
		);
		final List<String> adoptableCatalogs = new ArrayList<>(classifications.size());
		for (final CatalogFolderClassification classification : classifications) {
			if (classification.state() == CatalogFolderState.FOREIGN) {
				adoptableCatalogs.add(classification.folderName());
			} else {
				log.warn(
					"Storage folder `{}` was found without any engine state to explain it and cannot be claimed " +
						"({}) — leaving it untouched. Rename it to a name with no `_<number>` suffix to have it " +
						"registered.",
					classification.folderName(), classification.state()
				);
			}
		}
		Collections.sort(adoptableCatalogs);

		// Create new engine state with initial values
		final EngineState<LogFileRecordReference> newEngineState = new EngineState<>(
			STORAGE_PROTOCOL_VERSION,
			1L,  // Initial version
			OffsetDateTime.now(),
			null,  // No WAL file reference initially
			adoptableCatalogs.toArray(String[]::new),
			ArrayUtils.EMPTY_STRING_ARRAY,  // No inactive catalogs initially
			ArrayUtils.EMPTY_STRING_ARRAY   // No read-only catalogs initially
		);

		// Store the newly created engine state
		storeEngineState(newEngineState);
		return newEngineState;
	}

	/**
	 * Joins a catalog folder token onto the configured storage root.
	 *
	 * This is the only place the join is performed for whole-folder operations, and it is deliberately private
	 * — the engine hands down opaque tokens and must never learn the join rule. {@link CatalogFolderId}
	 * validates at construction that a token is a single path segment, so the result cannot escape the root.
	 *
	 * @param folderId token identifying the catalog folder
	 * @return directory the token denotes, which is not guaranteed to exist
	 */
	@Nonnull
	private Path pathOf(@Nonnull CatalogFolderId folderId) {
		return this.storageSettings.storageDirectory().resolve(folderId.id());
	}

	@Override
	public boolean catalogFolderExists(@Nonnull CatalogFolderId folderId) {
		return pathOf(folderId).toFile().exists();
	}

	@Override
	public void dropCatalogFolder(@Nonnull CatalogFolderId folderId) {
		// No existence pre-check. `exists` answers false both for "absent" and for "cannot be determined" - it
		// reports an AccessDeniedException as absence - so a guard here would turn a folder the operating system
		// merely refuses to talk about into a reported success, and the caller would discharge its tombstone
		// against data that is still on disk. `deleteDirectory` already returns quietly on a folder that is
		// genuinely gone, so the guard bought nothing and cost that.
		FileUtils.deleteDirectory(pathOf(folderId));
	}

	@Override
	public long catalogFolderSize(@Nonnull CatalogFolderId folderId) {
		final Path folder = pathOf(folderId);
		return folder.toFile().exists() ? FileUtils.getDirectorySize(folder) : 0L;
	}

	@Nonnull
	@Override
	public CatalogStorageFootprint catalogFolderFootprint(
		@Nonnull CatalogFolderId folderId,
		@Nonnull String catalogName
	) {
		// a folder that is not there lists as `null`, which the measurement already reports as an all-zero
		// footprint - so the missing-folder case needs no branch of its own here.
		// The name is passed as the *fallback* prefix only: this catalog would not open, so there is no
		// `storagePrefix` to hand over, and the measurement reads the real one off the folder's bootstrap file. That
		// matters here more than anywhere else - a renamed catalog is a renamed catalog whether or not it loads
		return CatalogStorageFootprintMeasurer.measure(catalogName, pathOf(folderId), null);
	}

	@Nonnull
	@Override
	public CatalogFolderId allocateCatalogFolder(
		@Nonnull String catalogName,
		@Nonnull LongSupplier generationSupplier
	) {
		return CatalogFolderAllocator.allocate(
			this.storageSettings.storageDirectory(), catalogName, generationSupplier
		);
	}

	@Nonnull
	@Override
	public CatalogFolderId adoptCatalogFolder(
		@Nonnull CatalogFolderId folderId,
		@Nonnull String catalogName,
		@Nonnull LongSupplier generationSupplier
	) {
		return CatalogFolderAllocator.adopt(
			this.storageSettings.storageDirectory(), folderId, catalogName, generationSupplier
		);
	}

	@Override
	public void recordCatalogNameInFolder(@Nonnull CatalogFolderId folderId, @Nonnull String catalogName) {
		CatalogFolderAllocator.writeCatalogNameMarker(pathOf(folderId), catalogName);
	}

	@Override
	public long observedFolderGenerationPeak() {
		return CatalogFolderAllocator.observedPeak(this.storageSettings.storageDirectory(), this.engineState);
	}

	@Override
	public void clearProvisionalCatalogFolderMarker(@Nonnull CatalogFolderId folderId) {
		CatalogFolderAllocator.clearProvisionalMarker(pathOf(folderId));
	}

}
