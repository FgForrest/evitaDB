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

package io.evitadb.store.wal;


import com.carrotsearch.hppc.LongSet;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.util.Pool;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.TransactionException;
import io.evitadb.api.exception.TransactionTooBigException;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.executor.DelayedAsyncTask;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.metric.event.storage.DataFileCompactEvent;
import io.evitadb.core.metric.event.transaction.WalRotationEvent;
import io.evitadb.exception.EvitaInternalError;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.exception.UnexpectedIOException;
import io.evitadb.store.checksum.Checksum;
import io.evitadb.store.checksum.ChecksumFactory;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException.WalKind;
import io.evitadb.store.kryo.ObservableInput;
import io.evitadb.store.kryo.ObservableOutput;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.model.reference.TransactionMutationWithWalFileReference;
import io.evitadb.store.offsetIndex.io.OffHeapWithFileBackupReference;
import io.evitadb.store.offsetIndex.model.StorageRecord;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.store.wal.supplier.MutationSupplier;
import io.evitadb.store.wal.supplier.ReverseMutationSupplier;
import io.evitadb.store.wal.supplier.TransactionLocations;
import io.evitadb.store.wal.supplier.TransactionMutationWithLocation;
import io.evitadb.store.wal.transaction.TransactionMutationSerializer;
import io.evitadb.stream.RandomAccessFileInputStream;
import io.evitadb.utils.Assert;
import io.evitadb.utils.BitUtils;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.FileUtils;
import io.evitadb.utils.IOUtils;
import io.evitadb.utils.IOUtils.ExceptionThrowingRunnable;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService.WAL_FILE_SUFFIX;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * AbstractMutationLog is a base class that provides shared functionality for implementing Write-Ahead Logging (WAL)
 * in the evitaDB system. It contains common logic used by both Catalog and Engine WAL implementations.
 *
 * A Write-Ahead Log is a durability mechanism used in database systems to ensure that transaction data is preserved
 * even in the event of system failures. The fundamental principle is that changes are written to the log before they
 * are applied to the database itself, hence the name "write-ahead".
 *
 * Databases use write-ahead logging as the first step of committed transactions for several key reasons:
 *
 * 1. Durability - By writing changes to a sequential log file before modifying the actual database structures,
 * the system ensures that committed transactions can be recovered even if a crash occurs during the actual
 * data modification process.
 *
 * 2. Atomicity - The WAL allows the database to ensure that transactions are atomic (either fully completed or
 * not applied at all) by tracking the state of each transaction.
 *
 * 3. Performance - Sequential writes to a log file are typically faster than writes to multiple database structures,
 * allowing for quicker transaction commits while maintaining durability guarantees.
 *
 * This abstract class provides functionality for:
 * - Creating and managing WAL files
 * - Appending transaction mutations to the WAL
 * - Rotating WAL files when they reach a certain size
 * - Reading mutations from the WAL for recovery purposes
 * - Cleaning up obsolete WAL files
 * - Handling WAL file corruption
 *
 * Concrete implementations of this class (CatalogWriteAheadLog and EngineMutationLog) provide specific
 * functionality for different parts of the evitaDB system.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2025
 */
@Slf4j
public abstract class AbstractMutationLog<T extends Mutation> implements AutoCloseable {
	/**
	 * The size of the prefix that contains the overall content length of a transaction in the WAL file excluding
	 * cumulative checksum.
	 */
	public static final int TRANSACTION_PREFIX_SIZE = 4;
	/**
	 * The size of a transaction mutation in the WAL file.
	 */
	public static final int TRANSACTION_MUTATION_SIZE = StorageRecord.OVERHEAD_SIZE + TransactionMutationSerializer.RECORD_SIZE;
	/**
	 * The size of a transaction mutation in the WAL file with a reserve for the class id written by Kryo automatically.
	 */
	public static final int TRANSACTION_MUTATION_SIZE_WITH_RESERVE = AbstractMutationLog.TRANSACTION_MUTATION_SIZE + 32;
	/**
	 * The size of the cumulative CRC32C checksum written after each transaction in the WAL file.
	 * The checksum is stored as a little-endian long (8 bytes).
	 *
	 * See the {@link #checksum} field for what this value does and does not detect — it is narrower than
	 * "cumulative" suggests, and the difference has been rediscovered more than once.
	 */
	public static final int CUMULATIVE_CRC32_SIZE = 8;
	/**
	 * At the end of each WAL file there is 3 longs written with start and end catalog version in the WAL:
	 *
	 * - first catalog version mutation of the WAL file
	 * - last catalog version mutation of the WAL file
	 * - final cumulative CRC32C checksum, computed over the whole file including these two versions
	 *
	 * The third long is the CRC32C of every byte before it, but it does not attest to the file as a whole —
	 * see the {@link #checksum} field.
	 */
	public static final int WAL_TAIL_LENGTH = 8 + 8 + CUMULATIVE_CRC32_SIZE;
	/** Prefix for WAL recovery backup names. */
	private static final String DAMAGED_WAL_BACKUP_PREFIX = "_damaged_wal";
	/** Suffix for WAL recovery backup names. */
	private static final String DAMAGED_WAL_BACKUP_SUFFIX = ".bck";
	private static final Pattern DAMAGED_WAL_BACKUP_NAME = Pattern.compile(
		DAMAGED_WAL_BACKUP_PREFIX + "(?:_[1-9][0-9]*)?" + Pattern.quote(DAMAGED_WAL_BACKUP_SUFFIX)
	);

	/**
	 * The time after which the WAL cache is dropped after inactivity.
	 */
	protected static final long CUT_WAL_CACHE_AFTER_INACTIVITY_MS = 300_000L; // 5 minutes
	/**
	 * The running CRC32C written after every transaction. **This is the authoritative description of what that
	 * value guarantees** — the constants above and the format documentation point here rather than restating it.
	 *
	 * In a WAL written entirely with checksums enabled, each stored value covers every byte before it.
	 * That coverage includes the previous stored checksum. Folding in that value leaves a constant CRC residue
	 * (`CRC(M ‖ CRC(M))`). The running checksum therefore carries no information about bytes before the
	 * preceding checksum.
	 *
	 * A transaction written with checksums disabled stores zero and restarts the chain from that value.
	 *
	 * What that means in practice:
	 *
	 * - **Detected:** damage inside a transaction — a torn write, a hole left by out-of-order writeback, bit rot.
	 *   This is the case recovery exists for, and it is why `computeCRC32C` and write ordering are coupled (see
	 *   {@link #openWalChannel(Path)}).
	 * - **Not detected:** damage in a transaction written with checksums disabled, a wrong per-file seed, or whole
	 *   transactions exchanged, duplicated, dropped, or spliced in from another WAL file.
	 *   `CatalogWriteAheadLogTest#shouldNotDetectReorderedTransactions` pins this.
	 * - **Covered elsewhere:** during replay, {@link io.evitadb.core.transaction.TransactionManager} checks that
	 *   every transaction carries exactly the next expected catalog version.
	 *
	 * No arrangement of this scheme can do better: a chain that survives a transaction boundary has to *exclude*
	 * the checksum bytes from its coverage. Nor would chaining defend against a forged transaction — anyone able
	 * to rewrite the bytes can recompute the checksums over them. CRC detects accidents, not tampering.
	 *
	 * Not to be confused with the record-level cumulative checksum in
	 * {@link StorageRecord}, which covers one record and is unrelated to this.
	 */
	protected final Checksum checksum;
	/**
	 * Reference to the current WAL file information record.
	 */
	protected final AtomicReference<CurrentMutationLogFile> currentWalFile = new AtomicReference<>();
	/**
	 * Contains reference to the asynchronous task executor that clears the cached WAL pointers after some
	 * time of inactivity.
	 */
	protected final DelayedAsyncTask cutWalCacheTask;
	/**
	 * The Kryo pool for serializing {@link TransactionMutation} (given by outside).
	 */
	protected final Pool<Kryo> kryoPool;
	/**
	 * Size of the Write-Ahead Log (WAL) file in bytes before it is rotated.
	 */
	protected final long maxWalFileSizeBytes;
	/**
	 * Contains information about the last catalog version that was successfully stored (and its WAL contents processed).
	 */
	protected final AtomicLong processedVersion;
	/**
	 * Serializes {@link #syncWal()} against {@link #rotateWalFile()}.
	 *
	 * Appends themselves are **not** guarded by this lock - that is the entire point of
	 * {@link #appendDeferringSync(TransactionMutation, OffHeapWithFileBackupReference)}, which lets the
	 * appending thread write the next transaction while a force is still in flight. `FileChannel` permits
	 * a concurrent `write` and `force`; the only thing that must not overlap is a force with the rotation
	 * that closes the very channel being forced, which would surface as a `ClosedChannelException` on a
	 * transaction the caller is about to acknowledge as durable.
	 *
	 * Holding this lock across the whole rotation also makes rotation's own force of the outgoing channel
	 * atomic with the swap: once a syncing thread observes the incoming channel, everything written to
	 * the outgoing one has already been forced, so a snapshot taken before the force stays covered no
	 * matter which side of the rotation the force landed on.
	 */
	private final ReentrantLock walSyncLock = new ReentrantLock();
	/**
	 * Contains reference to the asynchronous task executor that removes the obsolete WAL files.
	 */
	protected final DelayedAsyncTask removeWalFileTask;
	/**
	 * Path to the catalog storage folder where the WAL file is stored.
	 */
	protected final Path storageFolder;
	/**
	 * The storage options for the catalog.
	 */
	protected final StorageSettings storageSettings;
	/**
	 * The output stream for writing {@link TransactionMutation} to the WAL file.
	 */
	protected final ByteArrayOutputStream transactionMutationOutputStream = new ByteArrayOutputStream(
		AbstractMutationLog.TRANSACTION_MUTATION_SIZE
	);
	/**
	 * Number of WAL files to keep.
	 */
	protected final int walFileCountKept;
	/**
	 * The function that provides the name of the WAL file based on its index.
	 */
	protected final IntFunction<String> walFileNameProvider;
	/**
	 * Identifies which flavor of WAL this log instance manages — drives the {@link WalKind} stamped on
	 * every {@link WriteAheadLogCorruptedException} thrown from shared infrastructure so diagnostics
	 * attribute corruption to the correct subsystem.
	 */
	protected final WalKind walKind;
	/**
	 * Buffer used to serialize the overall content length and {@link TransactionMutation} at the front of the
	 * transaction log. Configured with {@link ByteOrder#LITTLE_ENDIAN} byte order to match the WAL file format.
	 *
	 * @see ByteBuffer
	 */
	private final ByteBuffer contentLengthBuffer = ByteBuffer.allocate(
		TRANSACTION_PREFIX_SIZE + AbstractMutationLog.TRANSACTION_MUTATION_SIZE_WITH_RESERVE
	).order(ByteOrder.LITTLE_ENDIAN);
	/**
	 * Cache of already scanned WAL files. The locations might not be complete, but they will be always cover the start
	 * of the particular WAL file, but they may be later appended with new records that are not yet scanned or gradually
	 * added to the working WAL file. The index key in this map is the {@link CurrentMutationLogFile#getWalFileIndex()} of the WAL file.
	 *
	 * For each existing file there is at least single with the last read position of the file - so that the trunk
	 * incorporation doesn't need to scan the file from the beginning.
	 */
	private final ConcurrentHashMap<Integer, TransactionLocations> transactionLocationsCache =
		CollectionUtils.createConcurrentHashMap(16);
	/**
	 * List of pending removals of WAL files that should be removed, but could not be removed yet because the WAL
	 * records in them were not yet processed.
	 */
	private final Queue<PendingRemoval> pendingRemovals = new ConcurrentLinkedDeque<>();
	/**
	 * Serializes passes that drain {@link #pendingRemovals} and publication of the first retained version.
	 * Guards {@link #closed}.
	 */
	private final ReentrantLock walRemovalLock = new ReentrantLock();
	/**
	 * Set after the final removal pass in {@link #close()}, under {@link #walRemovalLock}.
	 */
	private boolean closed;

	/**
	 * Returns the index extracted from the given Write-Ahead-Log file name.
	 *
	 * @param walFileName the name of the WAL file
	 * @return the index extracted from the WAL file name
	 */
	public static int getIndexFromWalFileName(@Nonnull String walFileName) {
		final int endIndex = walFileName.length() - WAL_FILE_SUFFIX.length();
		int startIndex = endIndex;
		while (startIndex > 0 && Character.isDigit(walFileName.charAt(startIndex - 1))) {
			startIndex--;
		}

		Assert.isPremiseValid(
			startIndex < endIndex,
			() -> new GenericEvitaInternalError(
				"Invalid WAL file name `" + walFileName + "`! Cannot extract index from it!"
			)
		);

		return Integer.parseInt(walFileName, startIndex, endIndex, 10);
	}

	/**
	 * Creates a Write-Ahead Log (WAL) file if it does not already exist.
	 *
	 * @param walFilePath The path of the WAL file.
	 * @return true if the file was created, false if it already existed.
	 * @throws IOException If an I/O error occurs.
	 */
	protected static boolean createWalFile(
		@Nonnull Path walFilePath,
		boolean mayExist,
		@Nonnull WalKind walKind
	) throws IOException {
		final File walFile = walFilePath.toFile();
		// File.length() also returns zero on an I/O failure. Only delete a file whose size we could read.
		if (!Files.notExists(walFilePath) && Files.size(walFilePath) < CUMULATIVE_CRC32_SIZE) {
			Assert.isPremiseValid(
				walFile.delete(),
				"Failed to delete corrupted WAL file `" + walFilePath + "`!"
			);
		}
		if (!walFile.exists()) {
			final File parentDirectory = walFilePath.getParent().toFile();
			if (!parentDirectory.exists()) {
				Assert.isPremiseValid(
					parentDirectory.mkdirs(),
					"Failed to create parent directory `" + parentDirectory + "` for WAL file `" + walFilePath + "`!"
				);
			}
			Assert.isPremiseValid(
				walFile.createNewFile(),
				"Failed to create WAL file `" + walFilePath + "`!"
			);
			return true;
		} else if (!mayExist) {
			throw new WriteAheadLogCorruptedException(walKind,
				"WAL file `" + walFilePath + "` already exists, and it should not!",
				"WAL file already exists, and it should not!"
			);
		} else {
			return false;
		}
	}

	/**
	 * Method finds the last WAL file index in the catalog storage path.
	 *
	 * @param catalogStoragePath the path to the catalog storage folder
	 * @return the first and last WAL file index
	 */
	protected static int[] getFirstAndLastWalFileIndex(@Nonnull Path catalogStoragePath) {
		final File[] walFiles = ofNullable(
			catalogStoragePath.toFile().listFiles((dir, name) -> name.endsWith(WAL_FILE_SUFFIX))
		).orElse(new File[0]);

		if (walFiles.length == 0) {
			return new int[]{0, 0};
		} else {
			final List<Integer> indexes = Arrays
				.stream(walFiles)
				.map(f -> AbstractMutationLog.getIndexFromWalFileName(f.getName()))
				.sorted()
				.toList();
			for (int i = 1; i < indexes.size(); i++) {
				Assert.isPremiseValid(
					indexes.get(i) == indexes.get(i - 1) + 1,
					"Missing WAL file with index `" + (indexes.get(i - 1) + 1) + "`!"
				);
			}
			return new int[]{indexes.getFirst(), indexes.getLast()};
		}
	}

	/**
	 * Returns the first catalog version this log can still replay - the first version of its **oldest surviving
	 * file**.
	 *
	 * This is the same quantity {@link #removeWalFiles()} reports through {@link #updateFirstVersionKept(long)}, only
	 * derived from the files that are actually on disk rather than from the ones just deleted: rotation records each
	 * pending removal at `lastVersion + 1` of the file it is about to delete, and WAL files are contiguous, so the
	 * highest such value among the deleted files is exactly the first version of the oldest one left. Computing it
	 * here therefore cannot advance a horizon further than the running system already would - it recovers the report,
	 * it does not invent a new policy.
	 *
	 * That recovery is needed because the live report is **one-shot**: `removeWalFiles` deletes its files *before*
	 * announcing the floor they imply and then forgets them, so a request that is refused - by a backup's pin - and
	 * then lost - to a shutdown or a crash - is never made again by anyone. Everything below it stays retained for the
	 * life of the catalog although nothing can ever replay it.
	 *
	 * The version is read from the **head** of the oldest file and emphatically not from its
	 * {@link #WAL_TAIL_LENGTH} trailer. That trailer is written when a file is rotated away, so the file this method
	 * is interested in is precisely the one that may not have one: with everything below it purged, the oldest
	 * surviving file is the active file, whose trailing bytes are the tail of its last transaction record and read
	 * back as an arbitrary version.
	 *
	 * **A log that still has file `0` answers -1**, and that gate is what makes the equivalence above true rather
	 * than merely plausible. Nothing was deleted from such a log, so no floor was ever reported for it, and the
	 * version its first file happens to start at is not one: with a deferred checkpoint the newest *published*
	 * bootstrap record can sit below it, and giving that version up would take the persistence service that record
	 * needs down with it. Indices survive a catalog rename, so file `0` being present means what it says; a restore
	 * that ever renumbered from a non-zero base would only make this keep more history than it has to.
	 *
	 * The lookup runs concurrently with the retention, which removes files on the scheduler, oldest first. The oldest
	 * file listed may therefore be gone by the time it is read - see
	 * {@link #resolveFirstReplayableVersion(IntSupplier, IntFunction, WalKind)} for how that is told apart from a
	 * failure to read it.
	 *
	 * @return the first replayable catalog version, or -1 when the log has nothing to derive one from - no file at
	 *         all, nothing ever purged, or a stub left behind by a crash between rotation and the first append
	 */
	public long getFirstReplayableVersion() {
		return resolveFirstReplayableVersion(
			// `0` when the folder holds no WAL file at all, which the gate rejects along with an unpurged log
			() -> getOldestWalFileIndex(this.storageFolder),
			this::readFirstVersionOf,
			this.walKind
		);
	}

	/**
	 * Returns the index of the oldest WAL file in the folder.
	 *
	 * Unlike {@link #getFirstAndLastWalFileIndex(Path)} it does not require the listed files to be contiguous. A
	 * listing taken while the retention removes several files in one sweep may still report a file deleted after the
	 * listing passed it and miss one deleted before - a gap that says nothing about how far back the log reaches.
	 * Only the oldest file listed matters here, and its vanishing in turn is handled by
	 * {@link #resolveFirstReplayableVersion(IntSupplier, IntFunction, WalKind)}.
	 *
	 * @param storageFolder the folder holding the WAL files
	 * @return the index of the oldest WAL file, `0` when the folder holds none
	 */
	private static int getOldestWalFileIndex(@Nonnull Path storageFolder) {
		final File[] walFiles = storageFolder.toFile().listFiles((dir, name) -> name.endsWith(WAL_FILE_SUFFIX));
		if (walFiles == null || walFiles.length == 0) {
			return 0;
		}
		int oldestWalFileIndex = Integer.MAX_VALUE;
		for (final File walFile : walFiles) {
			oldestWalFileIndex = Math.min(oldestWalFileIndex, getIndexFromWalFileName(walFile.getName()));
		}
		return oldestWalFileIndex;
	}

	/**
	 * Resolves the first version of the oldest WAL file, following the retention when it removes that file while the
	 * lookup is in progress.
	 *
	 * Listing the oldest file and reading its head are two separate steps, and the retention may remove the file in
	 * between. Neither of the two outcomes that used to follow is acceptable: the vanished file read as a stub, and
	 * the lookup answered `-1` - "nothing was ever purged" - for a log that had just been purged; or opening it
	 * failed, and a caller merely asking how far back the log reaches was told the log cannot be read. Its readers
	 * then report a position the log still holds as an error.
	 *
	 * So a vanished file sends the lookup back to the listing, which now starts one file later. The retention removes
	 * files oldest first and only ever the ones it rotated away, never the active one, so every retry has to see a
	 * strictly newer oldest file - the loop ends after at most as many steps as there are files. A retry that does
	 * not move forward means the file disappeared for some other reason, which is reported rather than retried.
	 *
	 * Package-private so the race can be reproduced deterministically: a reader that reports a file as vanished stands
	 * in for a removal landing between the two steps.
	 *
	 * @param oldestWalFileIndexSupplier lists the folder and returns the index of its oldest WAL file, `0` when the
	 *                                   log still has its first file or no file at all
	 * @param firstVersionReader         reads the first version of the file with the given index; empty when the
	 *                                   file no longer exists, `-1` when it holds no transaction, and throws when it
	 *                                   exists and cannot be read
	 * @param walKind                    flavor of the log, stamped on the exception reporting a file that vanished
	 *                                   outside the retention
	 * @return the first version of the oldest WAL file, or `-1` when the log has nothing to derive it from
	 * @throws WriteAheadLogCorruptedException when the oldest file vanished and no newer one took its place
	 */
	static long resolveFirstReplayableVersion(
		@Nonnull IntSupplier oldestWalFileIndexSupplier,
		@Nonnull IntFunction<OptionalLong> firstVersionReader,
		@Nonnull WalKind walKind
	) {
		int oldestWalFileIndex = oldestWalFileIndexSupplier.getAsInt();
		while (oldestWalFileIndex > 0) {
			final OptionalLong firstVersion = firstVersionReader.apply(oldestWalFileIndex);
			if (firstVersion.isPresent()) {
				return firstVersion.getAsLong();
			}
			final int vanishedWalFileIndex = oldestWalFileIndex;
			oldestWalFileIndex = oldestWalFileIndexSupplier.getAsInt();
			final int nextOldestWalFileIndex = oldestWalFileIndex;
			Assert.isPremiseValid(
				nextOldestWalFileIndex > vanishedWalFileIndex,
				() -> new WriteAheadLogCorruptedException(
					walKind,
					"The oldest WAL file (index " + vanishedWalFileIndex + ") disappeared while its first version " +
						"was being read, and the oldest file listed afterwards (index " + nextOldestWalFileIndex +
						") is not newer - the retention removes files oldest first and never the active one, so " +
						"something else removed it!",
					"The oldest WAL file disappeared outside the retention!"
				)
			);
		}
		return -1L;
	}

	/**
	 * Returns the first and last catalog versions found in the given WAL file.
	 * The third long in the tail is the cumulative CRC32C checksum of all transaction data in the file.
	 *
	 * Throws `WriteAheadLogCorruptedException` when the file is shorter than `WAL_TAIL_LENGTH` —
	 * such a file cannot contain a valid `(firstVersion, lastVersion, cumulativeChecksum)` tail
	 * and would otherwise produce a confusing `Negative seek offset` IOException during cleanup.
	 * This happens in practice when rotation creates a new WAL file (writing only its 8-byte
	 * cumulative-checksum header) and the previous run crashed before a transaction was
	 * appended, leaving the file as a stub.
	 *
	 * The seek uses the length of the open file because the path can disappear after the file is opened.
	 *
	 * @param walFile the WAL file to read from
	 * @param walKind which WAL flavor the file belongs to — used when constructing the
	 *                corruption exception so log/diagnostic labels stay flavor-correct
	 * @return the first and last catalog versions found in the WAL file
	 * @throws FileNotFoundException when the file cannot be opened, for example because it was removed after its
	 *                               length was checked
	 * @throws WriteAheadLogCorruptedException when the path or the open file is shorter than the tail; a path that
	 *                                         no longer exists measures zero bytes
	 */
	@Nonnull
	static FirstAndLastVersionsInWalFile getFirstAndLastVersionsFromWalFile(
		@Nonnull File walFile,
		@Nonnull WalKind walKind
	) throws FileNotFoundException {
		final long pathLength = walFile.length();
		if (pathLength < AbstractMutationLog.WAL_TAIL_LENGTH) {
			throw AbstractMutationLog.tailTooShort(walFile, pathLength, walKind);
		}
		try (
			final RandomAccessFile randomAccessOldWalFile = new RandomAccessFile(walFile, "r");
			final RandomAccessFileInputStream inputStream = new RandomAccessFileInputStream(
				randomAccessOldWalFile, true);
			final Input input = new Input(inputStream)
		) {
			final long walFileLength = randomAccessOldWalFile.length();
			if (walFileLength < AbstractMutationLog.WAL_TAIL_LENGTH) {
				throw AbstractMutationLog.tailTooShort(walFile, walFileLength, walKind);
			}
			inputStream.seek(walFileLength - AbstractMutationLog.WAL_TAIL_LENGTH);
			final long firstCatalogVersion = input.readLong();
			final long lastCatalogVersion = input.readLong();
			return new FirstAndLastVersionsInWalFile(firstCatalogVersion, lastCatalogVersion, null);
		} catch (FileNotFoundException e) {
			throw e;
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to read `" + walFile.getAbsolutePath() + "`!",
				"Failed to read WAL file!", e
			);
		}
	}

	/**
	 * Builds the verdict for a WAL file too short to hold its tail, so the check on the path and the check on the
	 * open file report it the same way.
	 *
	 * @param walFile the WAL file that failed the check
	 * @param length  the length the check compared, in bytes
	 * @param walKind which WAL flavor the file belongs to
	 * @return the exception to throw
	 */
	@Nonnull
	private static WriteAheadLogCorruptedException tailTooShort(
		@Nonnull File walFile,
		long length,
		@Nonnull WalKind walKind
	) {
		return new WriteAheadLogCorruptedException(
			walKind,
			"WAL file `" + walFile.getAbsolutePath() + "` is " + length
				+ " bytes — shorter than the " + AbstractMutationLog.WAL_TAIL_LENGTH
				+ "-byte tail; cannot contain valid version markers!",
			"WAL file is shorter than its tail!"
		);
	}

	/**
	 * Creates an ObservableInput for reading from a WAL file with appropriate settings.
	 *
	 * @param walFile        The RandomAccessFile to read from
	 * @param settings Options specifying storage behavior, such as compression and CRC32 computation
	 * @return A configured ObservableInput instance
	 */
	private static ObservableInput<RandomAccessFileInputStream> createObservableInput(
		@Nonnull RandomAccessFile walFile,
		@Nonnull StorageSettings settings
	) {
		return new ObservableInput<>(
			new RandomAccessFileInputStream(walFile, true),
			settings.createChecksum(),
			settings.createDecompressor().orElse(null)
		);
	}

	/**
	 * Recognizes permanent WAL recovery backups.
	 *
	 * @param fileName the name to check
	 * @return whether the name belongs to a WAL recovery backup
	 */
	public static boolean isDamagedWalBackup(@Nonnull String fileName) {
		return DAMAGED_WAL_BACKUP_NAME.matcher(fileName).matches();
	}

	/**
	 * Returns an existing backup with identical contents, or copies the WAL to the first free backup name.
	 * The copy is written to a temporary file and made durable before it receives its backup name.
	 *
	 * @param walFilePath the file to preserve
	 * @return the path to the backup
	 * @throws IOException if the copy cannot be made
	 */
	@Nonnull
	private static Path backUpDamagedWal(@Nonnull Path walFilePath) throws IOException {
		final Path folder = walFilePath.getParent();
		final long size = Files.size(walFilePath);
		try (final Stream<Path> entries = Files.list(folder)) {
			final Iterator<Path> backups = entries
				.filter(it -> isDamagedWalBackup(it.getFileName().toString())).iterator();
			while (backups.hasNext()) {
				final Path backup = backups.next();
				if (Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS) && Files.size(backup) == size &&
					!Files.isSameFile(walFilePath, backup) && Files.mismatch(walFilePath, backup) < 0) {
					FileUtils.syncDirectory(folder);
					return backup;
				}
			}
		}

		Path backup = folder.resolve(DAMAGED_WAL_BACKUP_PREFIX + DAMAGED_WAL_BACKUP_SUFFIX);
		for (int index = 1; Files.exists(backup, LinkOption.NOFOLLOW_LINKS); index++) {
			backup = folder.resolve(DAMAGED_WAL_BACKUP_PREFIX + "_" + index + DAMAGED_WAL_BACKUP_SUFFIX);
		}
		final Path temporary = folder.resolve(DAMAGED_WAL_BACKUP_PREFIX + ".tmp");
		try {
			Files.copy(walFilePath, temporary, StandardCopyOption.REPLACE_EXISTING);
			try (final FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
				forceDurable(channel);
			}
			Files.move(temporary, backup);
			FileUtils.syncDirectory(folder);
			return backup;
		} finally {
			if (!Files.isDirectory(temporary, LinkOption.NOFOLLOW_LINKS)) {
				Files.deleteIfExists(temporary);
			}
		}
	}

	/**
	 * Scans a WAL file to find the last complete transaction.
	 * The scan accepts transactions written with checksums disabled.
	 * Failures reading bytes within the measured file length propagate to the caller.
	 *
	 * @param input           The input stream to read from
	 * @param checksumFactory The checksum factory to create cumulative checksum instances
	 * @param fileLength      The length of the WAL file
	 * @param walFilePath     The path to the WAL file (for diagnostics)
	 * @param walKind         The type of WAL being scanned
	 * @return A WalFileScanResult containing information about the last complete transaction
	 * @throws IOException If an I/O error occurs
	 */
	@Nonnull
	static WalFileScanResult scanWalFileForLastCompleteTransaction(
		@Nonnull ObservableInput<RandomAccessFileInputStream> input,
		@Nonnull ChecksumFactory checksumFactory,
		long fileLength,
		@Nonnull Path walFilePath,
		@Nonnull WalKind walKind
	) throws IOException {
		if (fileLength < CUMULATIVE_CRC32_SIZE) {
			return new WalFileScanResult(
				0L, 0, 0L, 0L,
				new WriteAheadLogCorruptedException(
					walKind,
					"WAL file `" + walFilePath + "` is shorter than its cumulative checksum header!",
					"WAL file is shorter than its header!"
				)
			);
		}
		@SuppressWarnings("CheckForOutOfMemoryOnLargeArrayAllocation") final byte[] buffer = new byte[8192];
		int transactionSize = 0;
		int previousTransactionSize = 0;
		long previousOffset = 0;
		long offset = CUMULATIVE_CRC32_SIZE;
		long consistentChecksum = 0L;
		WriteAheadLogCorruptedException readException = null;
		input.seekWithUnknownLength(0);
		try {
			Checksum cumulativeChecksum = null;
			do {
				long remaining = transactionSize;
				while (remaining > 0) {
					final int toRead = (int) Math.min(buffer.length, remaining);
					final int bytesRead = input.read(buffer, 0, toRead);
					if (bytesRead == -1) {
						throw new IOException("Unexpected end of WAL file `" + walFilePath + "` during verification!");
					}
					cumulativeChecksum.update(buffer, 0, bytesRead);
					remaining -= bytesRead;
				}
				final long fetchedCumulativeChecksum = input.simpleLongRead();
				if (cumulativeChecksum == null) {
					cumulativeChecksum = checksumFactory.createCumulativeChecksum(fetchedCumulativeChecksum);
					// we must include fetched cumulative checksum into the cumulative checksum calculation
					cumulativeChecksum.update(fetchedCumulativeChecksum);
				} else {
					final long position = offset + transactionSize;
					final long calculatedCumulativeChecksum = cumulativeChecksum.getValue();
					Assert.isPremiseValid(
						cumulativeChecksum.equalsTo(fetchedCumulativeChecksum) ||
							acceptUncheckedTransaction(
								input, cumulativeChecksum, fetchedCumulativeChecksum, previousOffset, offset
							),
						() -> new WriteAheadLogCorruptedException(walKind,
							walFilePath,
							position,
							fetchedCumulativeChecksum,
							calculatedCumulativeChecksum
						)
					);
					cumulativeChecksum.update(fetchedCumulativeChecksum);
				}
				consistentChecksum = fetchedCumulativeChecksum;
				// A complete transaction needs more bytes than a trailer, even without any mutations.
				if (fileLength - offset <= WAL_TAIL_LENGTH) {
					break;
				}
				previousTransactionSize = transactionSize;
				previousOffset = offset;
				transactionSize = input.simpleIntRead();
				cumulativeChecksum.update(transactionSize);
				final int debugTxSize = transactionSize;
				// Every transaction starts with a record and its framing overhead.
				Assert.isPremiseValid(
					transactionSize > StorageRecord.OVERHEAD_SIZE,
					() -> new WriteAheadLogCorruptedException(walKind,
						"Transaction size must be greater than " + StorageRecord.OVERHEAD_SIZE + ", but is " +
							debugTxSize + "!",
						"Transaction size is too small!"
					)
				);
				// Full transaction size includes: 4 (length prefix) + content
				offset += (long) TRANSACTION_PREFIX_SIZE + transactionSize + CUMULATIVE_CRC32_SIZE;
			} while (offset <= fileLength);
		} catch (WriteAheadLogCorruptedException ex) {
			readException = ex;
		}

		final long lastTxStartPosition;
		final int lastTxLength;
		final long consistentLength;

		if (offset > fileLength || readException != null) {
			// previousOffset is the start of the incomplete transaction
			// The last complete transaction starts at: previousOffset - (4 + previousContentSize + 8)
			final int previousFullTxSize = TRANSACTION_PREFIX_SIZE + previousTransactionSize + CUMULATIVE_CRC32_SIZE;
			lastTxStartPosition = Math.max(0, previousOffset - previousFullTxSize);
			lastTxLength = previousTransactionSize;
			consistentLength = previousOffset;
		} else {
			// The remaining bytes are too short to hold a transaction. The last verified one starts at previousOffset.
			lastTxStartPosition = previousOffset;
			lastTxLength = transactionSize;
			consistentLength = offset;
		}

		return new WalFileScanResult(
			lastTxStartPosition, lastTxLength, consistentLength, consistentChecksum,
			readException
		);
	}

	/**
	 * Accepts a checksum mismatch only when the stored value and first record identify an unchecked transaction.
	 * Restores the input to the end of the transaction and resets the chain before the stored zero is fed into it.
	 *
	 * @param input the WAL input positioned after the stored checksum
	 * @param checksum the computed cumulative checksum
	 * @param storedChecksum the cumulative checksum read from the WAL
	 * @param transactionStart the position of the length prefix
	 * @param transactionEnd the position immediately after the stored checksum
	 * @return whether the transaction was written with checksums disabled
	 */
	public static boolean acceptUncheckedTransaction(
		@Nonnull ObservableInput<RandomAccessFileInputStream> input,
		@Nonnull Checksum checksum,
		long storedChecksum,
		long transactionStart,
		long transactionEnd
	) {
		if (storedChecksum != 0L) {
			return false;
		}

		// A torn checked transaction can have a zero checksum and control byte. A complete record carries
		// its nonzero transaction version as the generation id.
		final long firstRecordPosition = transactionStart + TRANSACTION_PREFIX_SIZE;
		final long transactionSize = transactionEnd - CUMULATIVE_CRC32_SIZE - firstRecordPosition;
		input.seekWithUnknownLength(firstRecordPosition);
		final int recordLength = input.simpleIntRead();
		final boolean unchecked = recordLength > StorageRecord.OVERHEAD_SIZE && recordLength <= transactionSize &&
			!BitUtils.isBitSet(input.readByte(), StorageRecord.CRC32_BIT) && input.simpleLongRead() != 0L;
		input.seekWithUnknownLength(transactionEnd);
		if (unchecked) {
			checksum.reset(0L);
		}
		return unchecked;
	}

	/**
	 * Reads and validates the first and last transactions from a WAL file.
	 *
	 * @param input               The input stream to read from
	 * @param kryo                The Kryo instance to use for deserialization
	 * @param lastTxStartPosition The start position of the last transaction
	 * @param lastTxLength        The length of the last transaction
	 * @param expectedCumulativeChecksum The expected cumulative checksum to validate against
	 *
	 * @return A TransactionPair containing the first and last transaction mutations
	 * @throws IOException If an I/O error occurs
	 */
	@Nonnull
	private static TransactionPair readAndValidateTransactions(
		@Nonnull ObservableInput<RandomAccessFileInputStream> input,
		@Nonnull Kryo kryo,
		long lastTxStartPosition,
		int lastTxLength,
		long expectedCumulativeChecksum,
		@Nonnull WalKind walKind
	) throws IOException {
		input.seekWithUnknownLength(CUMULATIVE_CRC32_SIZE + TRANSACTION_PREFIX_SIZE);
		final TransactionMutation firstTransactionMutation = Objects.requireNonNull(
			(TransactionMutation) StorageRecord.read(
				input, (stream, length) -> kryo.readClassAndObject(stream)
			).payload()
		);

		input.seekWithUnknownLength(lastTxStartPosition + TRANSACTION_PREFIX_SIZE);
		final TransactionMutation lastTransactionMutation = Objects.requireNonNull(
			(TransactionMutation) StorageRecord.read(
				input, (stream, length) -> kryo.readClassAndObject(stream)
			).payload()
		);

		final long calculatedTransactionSize = input.total() + lastTransactionMutation.getWalSizeInBytes();
		Assert.isPremiseValid(
			lastTxLength == calculatedTransactionSize,
			() -> new WriteAheadLogCorruptedException(walKind,
				"The transaction size `" + lastTxLength + "` does not match the actual size `" +
					calculatedTransactionSize + "`!",
				"The transaction size does not match the actual size!"
			)
		);

		// skip the rest of the transaction
		Assert.isPremiseValid(
			lastTransactionMutation.getWalSizeInBytes() == input.skip(lastTransactionMutation.getWalSizeInBytes()),
			"Failed to skip to the cumulative checksum position in WAL file!"
		);

		// read cumulative checksum
		final long cumulatedChecksum = input.readLong();
		Assert.isPremiseValid(
			cumulatedChecksum == expectedCumulativeChecksum,
			() -> new WriteAheadLogCorruptedException(walKind,
				"The cumulative checksum `" + cumulatedChecksum + "` does not match the expected checksum `" +
					expectedCumulativeChecksum + "`!",
				"The cumulative checksum does not match the expected checksum!"
			)
		);

		return new TransactionPair(firstTransactionMutation, lastTransactionMutation, cumulatedChecksum);
	}

	/**
	 * Handles exceptions that occur when reading transactions from a WAL file.
	 *
	 * @param walFilePath        The path to the WAL file
	 * @param ex                 The exception that occurred
	 * @param walKind            which write-ahead log the failure belongs to - it selects the flavor of the
	 *                           corruption exception raised when a generic exception has to be wrapped
	 * @throws EvitaInternalError Always throws — either rethrows an existing WAL-corruption exception
	 *                            (catalog or engine flavor) or wraps a generic exception in one.
	 */
	private static void handleTransactionReadException(
		@Nonnull Path walFilePath,
		@Nonnull Exception ex,
		@Nonnull WalKind walKind
	) {
		AbstractMutationLog.log.error(
			"Failed to read the last transaction from WAL file `{}`! The file is probably corrupted! The catalog will be marked as corrupted!",
			walFilePath, ex
		);
		if (ex instanceof WriteAheadLogCorruptedException) {
			// just rethrow as-is — the corruption flavor is already correct
			throw (WriteAheadLogCorruptedException) ex;
		} else {
			// wrap original exception in the appropriate flavor
			throw new WriteAheadLogCorruptedException(walKind,
				"Failed to read the last transaction from WAL file `" + walFilePath + "`! The file is probably" +
					" corrupted! The catalog will be marked as corrupted!",
				"Failed to read the last transaction from WAL file!",
				ex
			);
		}
	}

	/**
	 * Makes everything written to the given WAL channel durable on the storage device.
	 *
	 * The WAL channels are deliberately **not** opened with `StandardOpenOption.DSYNC`: that option
	 * syncs every single `write` call separately, and a single transaction append issues three of them
	 * (head, content, trailing cumulative checksum), so the transaction paid three device syncs where
	 * one suffices. Measured on a LUKS+xfs volume, dropping DSYNC in favour of one explicit force per
	 * append cuts the durability cost of an append to a third.
	 *
	 * The durability *point* is unchanged - every caller forces before it reports success - but the
	 * write *ordering* guarantee is: with DSYNC a crash always left a clean prefix, whereas now the
	 * writes since the last force may reach the device in any order. That is safe here only because
	 * each force covers everything written before it **on that channel**, so an incompletely written
	 * region can exist solely in the append that was in flight when the process died - i.e. at the
	 * tail, which recovery already truncates. Any new writer on these channels must preserve that
	 * property: force before anything may observe the write as committed, and never leave a completed
	 * record unforced.
	 *
	 * Note the qualifier: a force orders nothing on a *different* channel. Rotation therefore cannot
	 * lean on the next append's force to cover what it wrote - it spans two files - which is why it
	 * forces the outgoing file's tail before closing it and the incoming file's checksum seed straight
	 * after writing it, rather than leaving either to be swept up later.
	 *
	 * `force(true)` (metadata included) is used rather than `force(false)`, because these channels are
	 * opened in APPEND mode where the file length itself is metadata - a durable record behind a stale
	 * length is unreadable. It was measured to cost no more than `force(false)` on xfs.
	 *
	 * @param walFileChannel the WAL file channel to make durable
	 * @throws IOException if the underlying force operation fails
	 */
	private static void forceDurable(@Nonnull FileChannel walFileChannel) throws IOException {
		walFileChannel.force(true);
	}

	/**
	 * Opens a WAL channel, choosing between the two ways a crash can be survived.
	 *
	 * Surviving a crash needs **either** write ordering **or** hole detection, and the two are traded
	 * against each other here:
	 *
	 * - **Hole detection (fast, the default).** Without `DSYNC` the writes between two forces may reach
	 *   the device in any order, so a crash can leave a *hole* — bytes missing in the middle of a
	 *   transaction while later bytes landed. The file length is unchanged, so the framing still parses
	 *   and nothing about the record looks wrong; the only thing that can tell a hole from valid data is
	 *   the cumulative CRC32C, which recovery verifies per transaction and reacts to by truncating.
	 * - **Write ordering (slow, the fallback).** With `computeCRC32C` switched off that chain degrades to
	 *   {@link Checksum#NO_OP}, whose comparison always answers "matches" — so a
	 *   hole is waved straight through recovery and replayed as if it were real history. There is then no
	 *   way to detect the damage, so the damage must be made impossible instead: `DSYNC` syncs every
	 *   individual write, which restores the guarantee that a crash can only ever leave a clean prefix.
	 *
	 * This costs a device sync per write rather than per transaction, which is precisely the cost the
	 * explicit-force design exists to avoid - so it applies only to the non-default configuration that
	 * cannot pay for correctness any other way.
	 *
	 * Historically this coupling did not exist because `DSYNC` was unconditional, which silently made the
	 * checksum optional. Removing it turned hole tolerance into a correctness requirement, and the two
	 * settings became linked whether or not anyone said so.
	 *
	 * @param walFilePath path of the WAL file to open
	 * @return the opened channel
	 * @throws IOException if the file cannot be opened
	 */
	@Nonnull
	private FileChannel openWalChannel(@Nonnull Path walFilePath) throws IOException {
		return requiresWriteOrdering(this.storageSettings) ?
			FileChannel.open(
				walFilePath,
				StandardOpenOption.WRITE, StandardOpenOption.APPEND, StandardOpenOption.DSYNC
			) :
			FileChannel.open(
				walFilePath,
				StandardOpenOption.WRITE, StandardOpenOption.APPEND
			);
	}

	/**
	 * Decides which of the two crash-survival strategies described on {@link #openWalChannel(Path)} this
	 * WAL has to use: TRUE demands write ordering from the device, FALSE relies on detecting the damage
	 * afterwards.
	 *
	 * Deliberately a named predicate rather than an inline condition, because it is the one place where
	 * the two settings are tied together and the tie is not otherwise visible - `computeCRC32C` reads like
	 * an integrity/performance trade-off, and nothing about its name suggests that switching it off also
	 * changes how the WAL must be written.
	 *
	 * @param storageSettings settings the WAL is operating under
	 * @return TRUE when the WAL must be opened with `DSYNC` because holes could not otherwise be detected
	 */
	static boolean requiresWriteOrdering(@Nonnull StorageSettings storageSettings) {
		return !storageSettings.computeCRC32C();
	}

	/**
	 * Creates a new AbstractMutationLog instance by opening an existing WAL file.
	 * This constructor initializes the WAL from a previous state, restoring the cumulative
	 * checksum and continuing from the last processed version.
	 *
	 * @param version              the last processed version number
	 * @param logRecordReference   reference to the WAL file including its cumulative checksum
	 * @param storageFolder        the directory where WAL files are stored
	 * @param kryoPool             pool of Kryo instances for serialization
	 * @param storageSettings      storage configuration including checksum and compression factories
	 * @param scheduler            scheduler for background tasks like WAL cache cutting and file removal
	 * @param walKind              flavor of WAL this log manages — stamped on every corruption exception
	 */
	public AbstractMutationLog(
		long version,
		@Nonnull LogFileRecordReference logRecordReference,
		@Nonnull Path storageFolder,
		@Nonnull Pool<Kryo> kryoPool,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler,
		@Nonnull WalKind walKind
	) {
		this.walKind = walKind;
		this.walFileNameProvider = logRecordReference.walFileNameProvider();
		this.kryoPool = kryoPool;
		this.processedVersion = new AtomicLong(version);
		this.storageSettings = storageSettings;
		this.cutWalCacheTask = this.createDelayedAsyncTask(
			"WAL cache cutter",
			scheduler,
			this::cutWalCache,
			CUT_WAL_CACHE_AFTER_INACTIVITY_MS
		);
		this.removeWalFileTask = this.createDelayedAsyncTask(
			"WAL file remover",
			scheduler,
			this::removeWalFiles,
			0
		);
		this.maxWalFileSizeBytes = storageSettings.walFileSizeBytes();
		this.walFileCountKept = storageSettings.walFileCountKept();
		this.storageFolder = storageFolder;
		final int[] firstAndLastWalFileIndex = getFirstAndLastWalFileIndex(storageFolder);
		// Two different questions, and only one file index used to answer both of them. The reference says where
		// REPLAY starts; the newest file on disk says where APPENDS resume. They coincide only when nothing rotated
		// since the last published bootstrap record, which a restart cannot rely on - a catalog deliberately
		// resumes from the last checkpoint and replays the remainder (see DefaultCatalogPersistenceService#close),
		// and a crash publishes no bootstrap record at all. All that may be demanded of the reference is that the
		// file it points into still exists, which rotation guarantees: a WAL file is dropped only once every
		// version inside it has been processed (see #removeWalFiles).
		final int activeWalFileIndex = firstAndLastWalFileIndex[1];
		final int referencedWalFileIndex = logRecordReference.fileIndex();
		FileChannel walFileChannel = null;
		try {
			final Path walFilePath = storageFolder.resolve(this.walFileNameProvider.apply(activeWalFileIndex));
			Assert.isPremiseValid(
				referencedWalFileIndex >= firstAndLastWalFileIndex[0] &&
					referencedWalFileIndex <= activeWalFileIndex,
				() -> new WriteAheadLogCorruptedException(this.walKind,
					"The WAL file the log record reference points at (" +
						this.walFileNameProvider.apply(referencedWalFileIndex) + ") is not among the files present " +
						"in the storage (" + this.walFileNameProvider.apply(firstAndLastWalFileIndex[0]) + " to " +
						this.walFileNameProvider.apply(firstAndLastWalFileIndex[1]) + ") - replay cannot start " +
						"from a file that is gone!",
					"WAL file referenced by the log record reference is missing!"
				)
			);

			final Optional<FirstAndLastVersionsInWalFile> lastVersion = verifyWalFileVersionsAndReturnLastFinalized(
				storageFolder, kryoPool, firstAndLastWalFileIndex
			);

			final FirstAndLastVersionsInWalFile versions = checkAndTruncate(
				walFilePath, kryoPool, activeWalFileIndex, logRecordReference
			);

			// the WAL file has been truncated - we need to adjust the log record reference accordingly. Only when
			// the truncation touched the very file the reference points into, though: `versions` describes the
			// ACTIVE file, and adopting it while the reference lives in an older one would move replay's starting
			// point forward past transactions that were never processed.
			if (versions.logFileRecordReference() != null && activeWalFileIndex == referencedWalFileIndex) {
				logRecordReference = versions.logFileRecordReference();
			}

			// nothing to join when the active file holds no transaction yet - a crash between rotation creating
			// the next file and the first append landing in it leaves exactly that, and the finalized run before
			// it is already verified continuous by `verifyWalFileVersionsAndReturnLastFinalized`
			if (versions.firstVersion() > -1) {
				lastVersion.ifPresent(
					firstAndLastVersionsInWalFile -> Assert.isPremiseValid(
						firstAndLastVersionsInWalFile.lastVersion() + 1 == versions.firstVersion(),
						() -> new WriteAheadLogCorruptedException(this.walKind,
							activeWalFileIndex,
							firstAndLastVersionsInWalFile.lastVersion(),
							versions.firstVersion(),
							this.walFileNameProvider
						)
					)
				);
			}

			// create the WAL file if it does not exist
			final boolean created = createWalFile(walFilePath, true, this.walKind);

			walFileChannel = openWalChannel(walFilePath);

			final ObservableOutput<ByteArrayOutputStream> theOutput = new ObservableOutput<>(
				this.transactionMutationOutputStream,
				TRANSACTION_MUTATION_SIZE_WITH_RESERVE,
				TRANSACTION_MUTATION_SIZE_WITH_RESERVE,
				storageSettings.createChecksum(),
				this.storageSettings.createCompressor().orElse(null)
			);

			// Where REPLAY starts and where APPENDS resume hold the same checksum only while the reference still
			// sits in the newest file; once rotation has left it behind they diverge. Resolved from the active
			// file so the value stored alongside it describes that file rather than the reference's position.
			// Note this is bookkeeping, not a correctness guard: the value seeds nothing that is later verified
			// (see the `checksum` field for why), so getting it wrong is invisible rather than corrupting.
			final long activeFileCumulativeChecksum = resolveActiveFileCumulativeChecksum(
				versions, logRecordReference, walFilePath, created
			);

			// if the file was just created, write the initial cumulative checksum
			if (created) {
				theOutput.writeLong(activeFileCumulativeChecksum);
				this.contentLengthBuffer.clear();
				this.contentLengthBuffer.put(theOutput.getBuffer(), 0, theOutput.position());
				this.contentLengthBuffer.flip();
				Assert.isPremiseValid(
					walFileChannel.write(this.contentLengthBuffer) == CUMULATIVE_CRC32_SIZE,
					"Failed to write initial cumulative checksum to WAL file!"
				);
				// part of the file's declared format and read back by every scan, so it has to be on the
				// device before any transaction lands after it - the first append's force would cover it,
				// but this file is created once and the sync is not worth economising on
				forceDurable(walFileChannel);
			}
			// A prior open or crash may have left the file visible before its directory entry was durable.
			FileUtils.syncDirectory(storageFolder);

			this.checksum = storageSettings.createCumulativeChecksum(activeFileCumulativeChecksum);
			// we must calculate the checksum into the cumulative checksum instance
			this.checksum.update(activeFileCumulativeChecksum);

			this.currentWalFile.set(
				new CurrentMutationLogFile(
					activeWalFileIndex,
					versions.firstVersion(),
					versions.lastVersion(),
					// the active file may hold no transaction yet (see above), and the log's last written version
					// is then the last version of the finalized run before it
					lastVersion.map(FirstAndLastVersionsInWalFile::lastVersion).orElse(-1L),
					walFilePath,
					walFileChannel,
					theOutput,
					walFileChannel.size(),
					activeFileCumulativeChecksum
				)
			);
		} catch (IOException e) {
			closeFailedWalChannel(walFileChannel, e);
			throw new WriteAheadLogCorruptedException(this.walKind,
				"Failed to open WAL file `" + this.walFileNameProvider.apply(activeWalFileIndex) + "`!",
				"Failed to open the WAL file!",
				e
			);
		} catch (RuntimeException | Error e) {
			closeFailedWalChannel(walFileChannel, e);
			throw e;
		}
	}

	/**
	 * Closes an unpublished or unusable write channel while retaining the failure that triggered cleanup.
	 *
	 * @param channel the channel to close, if it was opened
	 * @param failure the failure that triggered cleanup
	 */
	private static void closeFailedWalChannel(@Nullable FileChannel channel, @Nonnull Throwable failure) {
		if (channel != null) {
			try {
				channel.close();
			} catch (IOException | RuntimeException closeFailure) {
				if (failure != closeFailure) {
					failure.addSuppressed(closeFailure);
				}
			}
		}
	}

	/**
	 * Resolves the cumulative checksum the active WAL file currently stands at.
	 *
	 * This is deliberately **not** the reference's checksum. The reference describes the last *processed*
	 * transaction and is where replay starts; this value belongs to the newest file on disk, and the two diverge
	 * the moment rotation happens after the last published bootstrap record.
	 *
	 * Be aware of what this value does and does not do — it is recorded and carried forward, but nothing verified
	 * later depends on it. See the {@link #checksum} field for why a WAL checksum cannot carry state across a
	 * transaction boundary; the practical consequence is that an error here is inert rather than corrupting.
	 *
	 * @param activeFileVersions  what scanning the active file found in it
	 * @param logRecordReference  the reference the log was opened against
	 * @param walFilePath         path of the active WAL file
	 * @param created             whether the active file had to be created by this constructor
	 * @return the cumulative checksum the active file stands at
	 * @throws IOException if the active file's seed cannot be read
	 */
	private long resolveActiveFileCumulativeChecksum(
		@Nonnull FirstAndLastVersionsInWalFile activeFileVersions,
		@Nonnull LogFileRecordReference logRecordReference,
		@Nonnull Path walFilePath,
		boolean created
	) throws IOException {
		final LogFileRecordReference scannedReference = activeFileVersions.logFileRecordReference();
		if (scannedReference != null) {
			// the scan found a chain that differs from the reference's, and it describes the active file
			return scannedReference.cumulativeChecksum();
		}
		if (activeFileVersions.firstVersion() > -1 || created) {
			// either the scan confirmed the active file's chain already equals the reference's (that is what a
			// null reference means there), or the file is brand new and is seeded from the reference
			return logRecordReference.cumulativeChecksum();
		}
		// The active file holds no transaction at all - it carries only the 8-byte cumulative checksum header that
		// rotation seeds a new file with. That header is the chain the previous file ended on, and is the only
		// correct seed here. The reference must not be used instead: it stops at the last PROCESSED transaction,
		// which can be several transactions short of the end of the previous file.
		Assert.isPremiseValid(
			walFilePath.toFile().length() >= CUMULATIVE_CRC32_SIZE,
			() -> new WriteAheadLogCorruptedException(this.walKind,
				"The newest WAL file `" + walFilePath + "` holds neither a transaction nor the cumulative " +
					"checksum header rotation seeds it with - the chain it continues cannot be established!",
				"WAL file is missing its cumulative checksum header!"
			)
		);
		// the append channel is write-only, so the seed is read through a channel of its own
		try (final FileChannel readChannel = FileChannel.open(walFilePath, StandardOpenOption.READ)) {
			final ByteBuffer seedBuffer = ByteBuffer.allocate(CUMULATIVE_CRC32_SIZE).order(ByteOrder.LITTLE_ENDIAN);
			Assert.isPremiseValid(
				readChannel.read(seedBuffer, 0) == CUMULATIVE_CRC32_SIZE,
				() -> new WriteAheadLogCorruptedException(this.walKind,
					"Failed to read the cumulative checksum header of WAL file `" + walFilePath + "`!",
					"Failed to read the WAL file cumulative checksum header!"
				)
			);
			seedBuffer.flip();
			return seedBuffer.getLong();
		}
	}

	/**
	 * Verifies the consistency of versions in Write-Ahead Log (WAL) files within the specified
	 * storage folder and identifies the last finalized version of the WAL files.
	 * This method iterates through a range of WAL files, validates their sequence continuity,
	 * and returns the versions of the last validated file.
	 *
	 * @param storageFolder the path to the storage folder containing WAL files.
	 * @param kryoPool the object pool used for Kryo serialization/deserialization tasks.
	 * @param firstAndLastWalFileIndex an array containing two integers: the first and last
	 *                                 indices of WAL files to process (inclusive of the lower bound
	 *                                 but exclusive of the upper bound).
	 * @return an {@link Optional} containing the {@link FirstAndLastVersionsInWalFile} object
	 *         for the last finalized WAL file, or an empty {@code Optional} if no files
	 *         were processed.
	 */
	@Nonnull
	private Optional<FirstAndLastVersionsInWalFile> verifyWalFileVersionsAndReturnLastFinalized(
		@Nonnull Path storageFolder, @Nonnull Pool<Kryo> kryoPool, int[] firstAndLastWalFileIndex) {
		Optional<FirstAndLastVersionsInWalFile> lastVersion = Optional.empty();
		for (int i = firstAndLastWalFileIndex[0]; i < firstAndLastWalFileIndex[1]; i++) {
			final Path walFilePath = storageFolder.resolve(this.walFileNameProvider.apply(i));
			final FirstAndLastVersionsInWalFile firstAndLastCatalogVersionsInCurrentFile = checkFinalizedWalFile(
				walFilePath, kryoPool
			);
			if (lastVersion.isPresent()) {
				// the first transaction and the last transaction must follow up
				final int walIndex = i;
				final FirstAndLastVersionsInWalFile firstAndLastVersionsInPreviousWalFile = lastVersion.get();
				Assert.isPremiseValid(
					firstAndLastVersionsInPreviousWalFile.lastVersion() + 1 ==
						firstAndLastCatalogVersionsInCurrentFile.firstVersion(),
					() -> new WriteAheadLogCorruptedException(this.walKind,
						walIndex,
						firstAndLastVersionsInPreviousWalFile.lastVersion(),
						firstAndLastCatalogVersionsInCurrentFile.firstVersion(),
						this.walFileNameProvider
					)
				);
			}
			lastVersion = Optional.of(firstAndLastCatalogVersionsInCurrentFile);
		}
		return lastVersion;
	}

	/**
	 * Returns index of the current WAL file.
	 *
	 * @return index of the current WAL file
	 */
	public int getWalFileIndex() {
		return this.currentWalFile.get().getWalFileIndex();
	}

	/**
	 * Returns the path of the current WAL file.
	 *
	 * @return the path of the current WAL file
	 */
	@Nonnull
	public Path getWalFilePath() {
		return this.currentWalFile.get().getWalFilePath();
	}

	/**
	 * Method for internal use - allows emitting start events when observability facilities are already initialized.
	 * If we didn't postpone this initialization, events would become lost.
	 */
	public void emitObservabilityEvents() {
		// emit the event with information about the first available transaction in the WAL
		final File firstWalFile = this.storageFolder.resolve(this.walFileNameProvider.apply(getWalFileIndex()))
			.toFile();
		if (firstWalFile.length() > CUMULATIVE_CRC32_SIZE) {
			final TransactionMutation firstAvailableTransaction = getFirstTransactionMutationFromWalFile(
				firstWalFile
			);
			emitWalStatisticsEvent(firstAvailableTransaction.getCommitTimestamp());
		}
	}

	/**
	 * Retrieves the first version of a record from the specified Write-Ahead Log (WAL) file index.
	 *
	 * The method attempts to locate and read a WAL file associated with the given index, and if the file exists
	 * and is valid, it extracts and returns the version of the first record stored within.
	 *
	 * @param walFileIndex the index of the WAL file to read from
	 * @return the version of the first record found in the specified WAL file, or -1 if the file does not exist or
	 * holds no transaction (a stub carrying only its cumulative checksum header)
	 * @throws UnexpectedIOException when the file exists and cannot be read
	 */
	public long getFirstVersionOf(int walFileIndex) {
		return readFirstVersionOf(walFileIndex).orElse(-1L);
	}

	/**
	 * Reads the version of the first record of the WAL file with the given index, telling a file that no longer
	 * exists apart from one that holds no transaction.
	 *
	 * The two must not be merged for {@link #getFirstReplayableVersion()}: a stub is a legitimate answer about the
	 * log, whereas a file that vanished - the retention removed it after it was listed - says nothing about the log
	 * and has to be looked up again. A file that exists and cannot be read is neither, and fails.
	 *
	 * @param walFileIndex the index of the WAL file to read from
	 * @return the version of the first record, `-1` when the file holds no transaction, or empty when the file does
	 *         not exist (any more)
	 * @throws UnexpectedIOException when the file exists and cannot be read
	 */
	@Nonnull
	private OptionalLong readFirstVersionOf(int walFileIndex) {
		final File walFile = this.storageFolder.resolve(this.walFileNameProvider.apply(walFileIndex)).toFile();
		// `length()` answers zero for a file that does not exist, so the existence check has to come after it - a
		// file removed between the two calls would otherwise read as an empty stub
		final long walFileLength = walFile.length();
		if (walFileLength == 0L && !walFile.exists()) {
			return OptionalLong.empty();
		}
		// the read below skips the cumulative checksum *and* the transaction prefix before it reaches a record, so
		// anything not longer than the two of them together is a stub - rotation writes the checksum when it creates
		// the file and a crash before the first append leaves it at exactly that. Demanding only the prefix let those
		// stubs through to a read that seeks past their end
		if (walFileLength <= CUMULATIVE_CRC32_SIZE + TRANSACTION_PREFIX_SIZE) {
			return OptionalLong.of(-1L);
		} else {
			final Kryo kryo = this.kryoPool.obtain();
			try (
				final RandomAccessFile randomWalFile = new RandomAccessFile(walFile, "r");
				final ObservableInput<RandomAccessFileInputStream> observableInput = createObservableInput(
					randomWalFile, this.storageSettings
				)
			) {
				// first 8 bytes are the initial cumulative checksum of the WAL file
				observableInput.skip(AbstractMutationLog.CUMULATIVE_CRC32_SIZE);
				// next 4 bytes are the length of the entire transaction block
				observableInput.skip(TRANSACTION_PREFIX_SIZE);
				// first record is the TransactionMutation
				return OptionalLong.of(
					Objects.requireNonNull(
						StorageRecord.read(
							observableInput, (stream, length) -> (TransactionMutation) kryo.readClassAndObject(stream)
						).payload()
					).getVersion()
				);
			} catch (FileNotFoundException e) {
				// removed between the length check above and the open - nothing about the file can be read any more
				if (!walFile.exists()) {
					return OptionalLong.empty();
				}
				throw new UnexpectedIOException(
					"Failed to open WAL file `" + walFile.getName() + "`!",
					"Failed to open WAL file!",
					e
				);
			} catch (IOException e) {
				throw new UnexpectedIOException(
					"Failed to read WAL file `" + walFile.getName() + "`!",
					"Failed to read WAL file!",
					e
				);
			} finally {
				this.kryoPool.free(kryo);
			}
		}
	}

	/**
	 * Retrieves the first catalog version of the current WAL file.
	 *
	 * @return the first catalog version of the current WAL file
	 */
	public long getFirstVersionOfCurrentWalFile() {
		return this.currentWalFile.get().getFirstVersionOfCurrentWalFile();
	}

	/**
	 * Retrieves the version of the last transaction written to the log - to any of its files, not just the active one.
	 *
	 * This is what "the last version in the mutation stream" means to everyone outside the log: the upper bound of
	 * what a reader can be served, the version a restarted transaction manager must continue after, and the version
	 * the persisted state is checked against at startup. The active file alone cannot answer it while it holds no
	 * transaction yet - briefly after every rotation, and indefinitely after a crash between rotation creating the
	 * next file (with only its cumulative checksum header) and the first append landing in it, a state the
	 * constructor accepts as it is. Answering `-1` for that stretch would have every one of those callers act on a
	 * log that looks empty while all its transactions are intact one file over.
	 *
	 * Use {@link #getLastWrittenVersionOfCurrentWalFile()} where the active file itself is meant.
	 *
	 * @return the last written version of the log, or `-1` when the log holds no transaction at all
	 */
	public long getLastWrittenVersion() {
		return this.currentWalFile.get().getLastWrittenVersionInLog();
	}

	/**
	 * Retrieves the version of the last transaction written to the active WAL file - the counterpart of
	 * {@link #getFirstVersionOfCurrentWalFile()}, describing the same file.
	 *
	 * @return the last written version of the active file, or `-1` while it holds no transaction yet
	 */
	public long getLastWrittenVersionOfCurrentWalFile() {
		return this.currentWalFile.get().getLastWrittenVersion();
	}

	/**
	 * Appends a transaction mutation to the Write-Ahead Log (WAL) file and makes it durable before
	 * returning, so the caller may report the transaction as persisted the moment this method returns.
	 *
	 * A failed append leaves the log at its last accepted length and checksum. If restoration fails,
	 * the log refuses further appends.
	 *
	 * @param transactionMutation The transaction mutation to append.
	 * @param walReference        The reference to the WAL file.
	 * @return the reference to the appended record
	 */
	@Nonnull
	public LogFileRecordReference append(
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull OffHeapWithFileBackupReference walReference
	) {
		return doAppend(transactionMutation, walReference, true);
	}

	/**
	 * Appends a transaction mutation to the WAL **without** making it durable - the bytes reach the page
	 * cache, and the caller takes over the obligation to call {@link #syncWal()} before it reports the
	 * transaction as persisted to anyone.
	 *
	 * This exists so a single-threaded appender can keep writing while a force for earlier transactions
	 * is still in flight: one later force then covers every append that accumulated meanwhile, which is
	 * what turns a per-transaction device sync into a per-batch one. It is a strictly more dangerous API
	 * than {@link #append(TransactionMutation, OffHeapWithFileBackupReference)} and is meant only for
	 * callers that own an explicit durability handshake - anything else must use the plain variant.
	 *
	 * @param transactionMutation The transaction mutation to append.
	 * @param walReference        The reference to the WAL file.
	 * @return the reference to the appended record
	 */
	@Nonnull
	public LogFileRecordReference appendDeferringSync(
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull OffHeapWithFileBackupReference walReference
	) {
		return doAppend(transactionMutation, walReference, false);
	}

	/**
	 * Makes everything appended to this WAL so far durable.
	 *
	 * The caller must sample whatever it intends to declare durable **before** invoking this method -
	 * appends that land while the force is in flight may or may not be covered by it, and crediting them
	 * afterwards would acknowledge a transaction the device has not necessarily seen.
	 *
	 * @throws UnexpectedIOException if the force fails - the WAL must then be treated as non-durable
	 */
	public void syncWal() {
		// when the channel demands write ordering it is opened with DSYNC, so every write was already
		// synced on return and there is nothing left to force. Skipping it is not a micro-optimization:
		// measured on a LUKS+xfs volume, a force with no dirty pages still costs 0.49 ms - roughly a tenth
		// of a real one - because the filesystem issues a device cache flush regardless of dirty state.
		// Paying that per batch on the path that is already the slower of the two would be pure waste
		if (requiresWriteOrdering(this.storageSettings)) {
			return;
		}
		this.walSyncLock.lock();
		try {
			forceDurable(this.currentWalFile.get().getWalFileChannel());
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to sync WAL `" + this.currentWalFile.get() + "`!",
				"Failed to sync WAL!",
				e
			);
		} finally {
			this.walSyncLock.unlock();
		}
	}

	/**
	 * Appends a transaction mutation to the Write-Ahead Log (WAL) file.
	 *
	 * A failed append leaves the log at its last accepted length and checksum. If restoration fails,
	 * the log refuses further appends.
	 *
	 * @param transactionMutation The transaction mutation to append.
	 * @param walReference        The reference to the WAL file.
	 * @param syncOnCompletion    whether the append must be durable by the time this method returns
	 * @return the reference to the appended record
	 */
	@Nonnull
	@SuppressWarnings("StringConcatenationMissingWhitespace")
	private LogFileRecordReference doAppend(
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull OffHeapWithFileBackupReference walReference,
		boolean syncOnCompletion
	) {
		Assert.isTrue(
			transactionMutation.getWalSizeInBytes() <= this.maxWalFileSizeBytes,
			() -> new TransactionTooBigException(
				"Transaction size (`" + transactionMutation.getWalSizeInBytes() + "B`) exceeds the maximum WAL file size (`" + this.maxWalFileSizeBytes + "B`)! " +
					"Transactions cannot be split into multiple WAL files, so you need to extend the limit " +
					"for maximum WAL file size in evitaDB settings.",
				"Transaction size exceeds the maximum WAL file size! " +
					"Transactions cannot be split into multiple WAL files, so you need to extend the limit " +
					"for maximum WAL file size in evitaDB settings."
			)
		);
		Assert.isPremiseValid(
			walReference.getContentLength() == transactionMutation.getWalSizeInBytes(),
			() -> new TransactionException(
				"Transaction size (`" + transactionMutation.getWalSizeInBytes() + "B`) does not match the WAL reference size (`" + walReference.getContentLength() + "B`)!",
				"Transaction size does not match the WAL reference size!"
			)
		);

		final CurrentMutationLogFile originalWalFile = this.currentWalFile.get();
		if (!originalWalFile.getWalFileChannel().isOpen()) {
			throw new UnexpectedIOException(
				"WAL file `" + originalWalFile + "` is closed after a failed write!",
				"The WAL cannot accept transactions after a failed write!",
				new ClosedChannelException()
			);
		}
		final long currentWalFileSize = originalWalFile.getCurrentWalFileSize();
		final long newWalFileSize = currentWalFileSize + transactionMutation.getWalSizeInBytes() + TRANSACTION_PREFIX_SIZE;
		// Only a file that holds a transaction can be rotated away - rotation finalizes it with the version range of
		// its transactions, and an empty one has none (see the premises in `rotateWalFileInternal`). The last written
		// version is set last in an append, so it vouches for the first version too. An empty file is a fresh log or
		// one rotation left behind, and rotating it would only produce another empty file the same transaction does
		// not fit either. A transaction cannot be split across files, so one sized up to `maxWalFileSizeBytes` is
		// appended to the empty file and overruns the limit by its prefix, its leading record and its checksum.
		if (newWalFileSize > this.maxWalFileSizeBytes && getLastWrittenVersionOfCurrentWalFile() >= 1) {
			// rotate the WAL file
			rotateWalFile();
		}

		final CurrentMutationLogFile theCurrentWalFile = this.currentWalFile.get();
		final long transactionStartPosition = theCurrentWalFile.getCurrentWalFileSize();
		final Kryo kryo = this.kryoPool.obtain();
		boolean appended = false;
		boolean writeAttempted = false;
		try {
			// write transaction mutation to memory buffer
			this.transactionMutationOutputStream.reset();
			theCurrentWalFile.checkNextVersionMatch(transactionMutation.getVersion());

			final ObservableOutput<ByteArrayOutputStream> output = theCurrentWalFile.getOutput();
			output.reset();

			// first write the transaction mutation to the memory byte array
			final StorageRecord<TransactionMutation> record = new StorageRecord<>(
				output,
				transactionMutation.getVersion(),
				false,
				theOutput -> {
					kryo.writeClassAndObject(theOutput, transactionMutation);
					return transactionMutation;
				}
			);
			output.flush();

			// write content length first
			final int contentLength = walReference.getContentLength();
			final int contentLengthWithTxMutation = contentLength + record.fileLocation().recordLength();

			this.checksum.update(contentLengthWithTxMutation);

			this.contentLengthBuffer.clear();
			this.contentLengthBuffer.putInt(contentLengthWithTxMutation);

			// then write the transaction mutation to the memory buffer as the first record of the transaction
			final byte[] transactionMutationAsByteArray = this.transactionMutationOutputStream.toByteArray();

			this.checksum.update(transactionMutationAsByteArray, 0, record.fileLocation().recordLength());
			this.contentLengthBuffer.put(transactionMutationAsByteArray, 0, record.fileLocation().recordLength());

			// first write the contents of the byte buffer as the leading information in the shared WAL
			int writtenHead = 0;
			this.contentLengthBuffer.flip(); // Switch the buffer from writing mode to reading mode
			final FileChannel walFileChannel = theCurrentWalFile.getWalFileChannel();

			writeAttempted = true;
			while (this.contentLengthBuffer.hasRemaining()) {
				writtenHead += walFileChannel.write(this.contentLengthBuffer);
			}
			Assert.isPremiseValid(
				writtenHead == record.fileLocation().recordLength() + 4,
				"Failed to write content length to WAL file!"
			);

			// then copy the contents of the isolated WAL into the shared WAL and discard the isolated WAL
			int writtenContent = 0;
			try (walReference) {
				if (walReference.getBuffer().isPresent()) {
					// write the buffer contents from the buffer in case of off heap byte buffer
					final ByteBuffer byteBuffer = walReference.getBuffer().get();
					while (byteBuffer.hasRemaining()) {
						writtenContent += walFileChannel.write(byteBuffer);// Write buffer to file
					}
				} else if (walReference.getFilePath().isPresent()) {
					// write the file contents from the file in case of file reference
					try (
						final FileChannel readChannel = FileChannel.open(
							walReference.getFilePath().get(),
							StandardOpenOption.READ
						)
					) {
						while (writtenContent < contentLength) {
							writtenContent += Math.toIntExact(readChannel.transferTo(writtenContent, contentLength, walFileChannel));
						}
					}
				}
			}

			// verify the expected length of the transaction was written
			Assert.isPremiseValid(
				writtenContent == contentLength,
				"Failed to write all bytes (" + writtenContent + " of " + contentLength + " Bytes) to WAL file!"
			);

			this.checksum.combine(walReference.getChecksum(), walReference.getContentLength());

			final long cumulativeChecksum = this.checksum.getValue();
			// write cumulative checksum after every transaction
			this.contentLengthBuffer.clear();
			this.contentLengthBuffer.putLong(cumulativeChecksum);
			this.checksum.update(cumulativeChecksum);
			this.contentLengthBuffer.flip(); // Switch the buffer from writing mode to reading mode
			Assert.isPremiseValid(
				8 == walFileChannel.write(this.contentLengthBuffer),
				"Failed to write cumulative checksum to WAL file!"
			);

			// The transaction is complete on the channel. Unless the caller has taken over the durability
			// handshake (see `appendDeferringSync`), make it durable before returning, because the caller
			// completes `WAIT_FOR_WAL_PERSISTENCE` off the back of this method and that stage promises the
			// client the change survives a crash. This single force replaces the three separate device
			// syncs that DSYNC used to perform for the writes above.
			if (syncOnCompletion) {
				forceDurable(walFileChannel);
			}

			theCurrentWalFile.initFirstVersionOfCurrentWalFileIfNecessary(
				transactionMutation.getVersion(),
				() -> {
					// emit the event with information about the first transaction in the WAL
					emitWalStatisticsEvent(transactionMutation.getCommitTimestamp());
				}
			);
			final int writtenLength = writtenHead + writtenContent + AbstractMutationLog.CUMULATIVE_CRC32_SIZE;
			theCurrentWalFile.updateLastWrittenVersion(
				transactionMutation.getVersion(),
				writtenLength,
				cumulativeChecksum
			);
			appended = true;

			// The record is already counted and durable when sync was requested.
			// A leftover empty work folder is harmless.
			walReference.getFilePath()
				.map(Path::getParent)
				.ifPresent(workFolder -> {
					try {
						FileUtils.deleteFolderIfEmpty(workFolder);
					} catch (RuntimeException e) {
						AbstractMutationLog.log.warn("Failed to clean up WAL work folder `{}`!", workFolder, e);
					}
				});

			return new LogFileRecordReference(
				this.walFileNameProvider,
				theCurrentWalFile.getWalFileIndex(),
				new FileLocation(transactionStartPosition, writtenLength),
				theCurrentWalFile.getCumulativeChecksum()
			);

		} catch (IOException e) {
			discardIncompleteAppend(theCurrentWalFile, writeAttempted, e);
			throw new UnexpectedIOException(
				"Failed to append WAL to `" + this.currentWalFile.get() + "`!",
				"Failed to append WAL!",
				e
			);
		} catch (RuntimeException | Error e) {
			if (!appended) {
				discardIncompleteAppend(theCurrentWalFile, writeAttempted, e);
			}
			throw e;
		} finally {
			this.kryoPool.free(kryo);
		}
	}

	/**
	 * Discards bytes from an append that could not be completed, including a transaction whose force failed.
	 *
	 * @param walFile the file the append was writing to
	 * @param writeAttempted whether the append reached its first channel write
	 * @param failure the original append failure
	 */
	private void discardIncompleteAppend(
		@Nonnull CurrentMutationLogFile walFile, boolean writeAttempted, @Nonnull Throwable failure
	) {
		this.walSyncLock.lock();
		try {
			if (restoreWalFile(walFile, writeAttempted)) {
				// A reader can index a complete transaction while its force is still in flight.
				this.transactionLocationsCache.remove(walFile.getWalFileIndex());
			}
		} catch (IOException | RuntimeException cleanupFailure) {
			if (failure != cleanupFailure) {
				failure.addSuppressed(cleanupFailure);
			}
			refuseFurtherAppends(walFile, cleanupFailure);
		} finally {
			this.walSyncLock.unlock();
		}
	}

	/**
	 * Restores the last accepted length and checksum. The caller holds {@link #walSyncLock}.
	 *
	 * @param walFile the file to restore
	 * @param writeAttempted whether a write may have changed the file
	 * @return whether excess bytes were removed and the restored length made durable
	 * @throws IOException if the file cannot be inspected, truncated or forced
	 */
	private boolean restoreWalFile(@Nonnull CurrentMutationLogFile walFile, boolean writeAttempted)
		throws IOException {
		final long cumulativeChecksum = walFile.getCumulativeChecksum();
		this.checksum.reset(cumulativeChecksum);
		this.checksum.update(cumulativeChecksum);
		if (!writeAttempted) {
			// A channel call on an interrupted thread can close an otherwise healthy log.
			return false;
		}
		final FileChannel channel = walFile.getWalFileChannel();
		if (channel.size() > walFile.getCurrentWalFileSize()) {
			channel.truncate(walFile.getCurrentWalFileSize());
			forceDurable(channel);
			return true;
		}
		return false;
	}

	/**
	 * Closes the write channel when its last accepted state could not be restored.
	 * The caller holds {@link #walSyncLock}.
	 *
	 * @param walFile the file whose channel must be closed
	 * @param failure the reason the file could not be restored
	 */
	private void refuseFurtherAppends(@Nonnull CurrentMutationLogFile walFile, @Nonnull Throwable failure) {
		AbstractMutationLog.log.error(
			"Failed to restore WAL file `{}` after a write failure. The log accepts no more transactions.",
			walFile, failure
		);
		closeFailedWalChannel(walFile.getWalFileChannel(), failure);
	}

	/**
	 * Gets the reference to a WAL (Write-Ahead Log) file with the last processed WAL record position.
	 *
	 * @param lastProcessedTransaction The last processed WAL record position.
	 * @return The WAL file reference with last processed WAL record position.
	 */
	@Nonnull
	public LogFileRecordReference getWalFileReference(@Nullable TransactionMutation lastProcessedTransaction) {
		Assert.isPremiseValid(
			lastProcessedTransaction instanceof TransactionMutationWithLocation,
			"Invalid last processed transaction!"
		);
		final TransactionMutationWithLocation lastProcessedTransactionWithLocation = (TransactionMutationWithLocation) lastProcessedTransaction;
		return new LogFileRecordReference(
			this.walFileNameProvider,
			lastProcessedTransactionWithLocation.getWalFileIndex(),
			lastProcessedTransactionWithLocation.getTransactionSpan(),
			lastProcessedTransactionWithLocation.getCumulativeChecksumOrThrow()
		);
	}

	/**
	 * Retrieves a stream of committed mutations starting from the given catalog version.
	 * The stream is generated by reading mutations from the Write-Ahead Log (WAL) file.
	 *
	 * @param startCatalogVersion the catalog version to start reading from
	 * @return a stream of committed mutations
	 * @throws InstanceTerminatedException if the log is found closed when the stream is opened
	 * @throws WriteAheadLogCorruptedException if the file being read and its successor are both missing
	 */
	@Nonnull
	public Stream<T> getCommittedMutationStream(long startCatalogVersion) {
		return getCommittedMutationStream(startCatalogVersion, null, VersionSource.INTERNAL);
	}

	/**
	 * Retrieves a stream of committed mutations starting from the given catalog version, for a log that is being
	 * appended to while it is read.
	 *
	 * `requestedCatalogVersion` is an assertion rather than a filter: the caller states that the transaction
	 * carrying that version is already written, and an inability to reach it surfaces as an exception instead of
	 * an exhausted stream, so the caller cannot mistake "not there" for "nothing left to process". It is
	 * additionally an upper bound - transactions beyond it are not delivered. It does **not** relax how much of a
	 * record must be on disk: every read requires the whole record, trailing cumulative checksum included.
	 *
	 * `versionSource` decides what a version that cannot be found *means*. Pass
	 * {@link VersionSource#INTERNAL} only for a version this log has actually made durable - `TransactionManager`
	 * uses the last durable catalog version for exactly this reason - because its absence is then reported as
	 * corruption and counted as an internal error. Anything a client supplied must pass
	 * {@link VersionSource#CLIENT}.
	 *
	 * @param startCatalogVersion     the catalog version to start reading from
	 * @param requestedCatalogVersion the minimal catalog version to finish reading
	 * @param versionSource           who chose those versions
	 * @return a stream of committed mutations
	 * @throws InstanceTerminatedException if the log is found closed when the stream is opened
	 */
	@Nonnull
	public Stream<T> getCommittedLiveMutationStream(
		long startCatalogVersion, long requestedCatalogVersion, @Nonnull VersionSource versionSource) {
		return getCommittedMutationStream(startCatalogVersion, requestedCatalogVersion, versionSource);
	}

	/**
	 * Retrieves a stream of committed mutations starting from the given catalog version and going backwards towards
	 * the start of the history. Each transaction mutation will have catalog version lesser than the previous one.
	 * Mutations in the transaction are also returned in reverse order.
	 * The stream is generated by reading mutations from the Write-Ahead Log (WAL) file.
	 *
	 * @param version the catalog version from which to start retrieving mutations
	 * @return a stream of committed mutations
	 * @throws InstanceTerminatedException if the log is found closed when the stream is opened
	 */
	@Nonnull
	public Stream<T> getCommittedReversedMutationStream(long version) {
		// first: a closed log has closed its current file, whose path the next statement reads
		scheduleCacheCutOrRefuseRead();
		final CurrentMutationLogFile theCurrentWalFile = this.currentWalFile.get();
		final File walFile = theCurrentWalFile.getWalFilePath().toFile();
		if (!walFile.exists() || walFile.length() < TRANSACTION_PREFIX_SIZE) {
			// WAL file does not exist or is empty, nothing to read
			return Stream.empty();
		} else {
			final int walFileIndex = resolveWalFileIndex(version);
			final ReverseMutationSupplier<T> supplier = new ReverseMutationSupplier<>(
				version, this.walFileNameProvider, this.storageFolder, this.storageSettings,
				walFileIndex, this.kryoPool, this.transactionLocationsCache,
				() -> emitCacheSizeEvent(this.transactionLocationsCache.size()),
				this.walKind
			);
			return Stream.generate(supplier)
				.takeWhile(Objects::nonNull)
				.onClose(supplier::close);
		}
	}

	/**
	 * Returns the first transaction that follows the given reference - the point replay resumes from.
	 *
	 * The search is **not** confined to the file the reference points into. A reference may name the last
	 * transaction of a file rotation has since finalized, in which case the transactions still to be replayed
	 * begin in a later file; the search walks forward until it finds one or runs out of files.
	 *
	 * A `null` reference means the published state has processed no transaction of this log at all - a catalog that
	 * has gone live and never published a checkpoint since - so every transaction in it is still to be replayed and
	 * the search starts at the beginning of the **oldest** file. Nothing can have been removed from such a log, since
	 * the retention removes only files whose versions were processed. Starting at the newest file instead skipped
	 * every file before it, and found nothing at all when the newest file held no transaction yet - a crash between
	 * rotation and the first append leaves exactly that - so the whole log went unreplayed.
	 *
	 * @param walReference the position already processed, or `null` when no transaction has been processed yet
	 * @return the first transaction after `walReference`, or empty when nothing remains to be replayed
	 */
	@Nonnull
	public Optional<TransactionMutationWithWalFileReference> getFirstNonProcessedTransaction(
		@Nullable LogFileRecordReference walReference
	) {
		final int newestWalFileIndex = getWalFileIndex();
		int walFileIndex;
		long startPosition;
		if (walReference == null) {
			walFileIndex = getFirstAndLastWalFileIndex(this.storageFolder)[0];
			startPosition = CUMULATIVE_CRC32_SIZE;
		} else {
			walFileIndex = walReference.fileIndex();
			final FileLocation fileLocation = Objects.requireNonNull(walReference.fileLocation());
			startPosition = fileLocation.endPosition();
		}

		// The reference may end the file it points into: a checkpoint that lands exactly on a rotation boundary
		// leaves the remainder in the NEXT file. Everything past the last transaction of a rotated file is its
		// `WAL_TAIL_LENGTH` trailer, which carries no transaction - reading it as one interprets the version bytes
		// as a record length and fails the whole recovery, even though the transactions are intact one file over.
		// So walk forward: a finalized file that holds nothing but its tail hands the search to its successor.
		while (walFileIndex <= newestWalFileIndex) {
			final Path walFilePath = this.storageFolder.resolve(this.walFileNameProvider.apply(walFileIndex));
			final File walFile = walFilePath.toFile();
			// a finalized file always ends with the trailer, so anything at or below it means "no transaction
			// left here"; the active file carries no trailer and only needs room for a record and its checksum
			final long minimumRemainder = walFileIndex < newestWalFileIndex ?
				WAL_TAIL_LENGTH : TRANSACTION_PREFIX_SIZE + CUMULATIVE_CRC32_SIZE;
			if (!walFile.exists() || walFile.length() <= startPosition + minimumRemainder) {
				walFileIndex++;
				startPosition = CUMULATIVE_CRC32_SIZE;
				continue;
			}
			final Kryo kryo = this.kryoPool.obtain();
			try (
				final RandomAccessFile randomAccessOldWalFile = new RandomAccessFile(walFile, "r");
				final ObservableInput<RandomAccessFileInputStream> input = createObservableInput(
					randomAccessOldWalFile, this.storageSettings
				)
			) {
				input.seekWithUnknownLength(startPosition);
				final int transactionLength = input.readInt();
				final StorageRecord<Object> storageRecord = StorageRecord.read(
					input, (stream, length) -> kryo.readClassAndObject(stream)
				);
				final TransactionMutation transactionMutation = Objects.requireNonNull(
					(TransactionMutation) storageRecord.payload()
				);
				input.seekWithUnknownLength(startPosition + TRANSACTION_PREFIX_SIZE + transactionLength);
				final long cumulativeChecksum = input.readLong();
				return of(
					new TransactionMutationWithWalFileReference(
						new LogFileRecordReference(
							this.walFileNameProvider, walFileIndex,
							new FileLocation(
								startPosition,
								Math.addExact(transactionLength, TRANSACTION_PREFIX_SIZE + CUMULATIVE_CRC32_SIZE)
							),
							cumulativeChecksum
						),
						transactionMutation
					)
				);
			} catch (Exception e) {
				throw new WriteAheadLogCorruptedException(this.walKind,
					"Failed to read `" + walFilePath + "`!",
					"Failed to read WAL file!", e
				);
			} finally {
				this.kryoPool.free(kryo);
			}
		}
		return empty();
	}

	/**
	 * Calculates descriptor for all looked up versions in materialized block starting with `materializedVersion`.
	 *
	 * @param lookedUpVersions         the catalog versions to describe
	 * @param materializedVersionBlock the block of versions introduced at once into the catalog
	 * @return the stream of descriptors for the version in history
	 */
	@Nonnull
	public abstract List<WriteAheadLogVersionDescriptor> getWriteAheadLogVersionDescriptor(
		@Nonnull LongSet lookedUpVersions,
		@Nonnull MaterializedVersionBlock materializedVersionBlock
	);

	/**
	 * Notify method that allows to track which versions of the catalog have been already processed and safe to be
	 * removed in the future.
	 *
	 * A report never fails because the log is closing or closed: a catalog publication still running while the
	 * catalog closes reports its version late, and that report must not fail a publication that is already durable.
	 * Once {@link #close()} has closed the remover task, the call only records the version. A report that arrives
	 * while `close()` still runs, after the remover task closed but before the final removal pass, can make queued
	 * files due, and that pass attempts to delete them - which is correct, because the reported version is already
	 * published.
	 * Survival is guaranteed only for files made due by a report after `close()` has returned: those stay on disk for
	 * the rest of this log instance's life.
	 *
	 * The tolerance covers the log's own closed state only: while the remover task is still open, a scheduler that
	 * has been shut down rejects the removal request, and the rejection reaches the caller with the version already
	 * recorded.
	 *
	 * @param version the catalog version that has been processed
	 * @throws java.util.concurrent.RejectedExecutionException when the removal request reaches a scheduler that has
	 *                                                        been shut down while the remover task is still open
	 */
	public void walProcessedUntil(long version) {
		this.processedVersion.set(version);
		if (!this.pendingRemovals.isEmpty()) {
			// a closed remover refuses the request, which is fine: a removal run on a closed log deletes nothing
			this.removeWalFileTask.trySchedule();
		}
	}

	/**
	 * Closes the WAL resources and tasks, then runs the final removal pass and marks the remover closed
	 * under the same lock. Once that pass has completed, a repeated call runs no further pass.
	 *
	 * After close, {@link #walProcessedUntil(long)} only records the version, and opening a committed-mutation
	 * stream throws {@link InstanceTerminatedException}.
	 *
	 * Exceptions from closing the current WAL file, output stream, or scheduled tasks are logged at debug
	 * level and swallowed so the remaining teardown can proceed. A due WAL file the final pass cannot delete
	 * is logged at error level instead and stays queued.
	 */
	@Override
	public void close() throws IOException {
		IOUtils.closeQuietly(
			// closing the channel is exclusive with `syncWal` for the same reason rotation is
			() -> {
				this.walSyncLock.lock();
				try {
					this.currentWalFile.get().close();
				} finally {
					this.walSyncLock.unlock();
				}
			},
			this.transactionMutationOutputStream::close,
			this.cutWalCacheTask::close,
			this.removeWalFileTask::close
		);
		this.walRemovalLock.lock();
		try {
			if (!this.closed) {
				drainPendingWalRemovals();
				this.closed = true;
			}
		} finally {
			this.walRemovalLock.unlock();
		}
	}

	/**
	 * Emits an event containing Write-Ahead Logging (WAL) statistics.
	 *
	 * @param commitTimestamp The timestamp representing the commit time of the transaction,
	 *                        must not be null.
	 */
	protected abstract void emitWalStatisticsEvent(@Nonnull OffsetDateTime commitTimestamp);

	/**
	 * Creates and returns a new instance of a WalRotationEvent. This method is
	 * abstract and is intended to be implemented by subclasses to provide the
	 * specific behavior for creating a write-ahead log (WAL) rotation event.
	 *
	 * @return a non-null instance of WalRotationEvent
	 */
	@Nonnull
	protected abstract WalRotationEvent createWalRotationEvent();

	/**
	 * Method fires event that actuates the cache size information in metrics.
	 *
	 * @param cacheSize the size of the cache to emit
	 */
	protected abstract void emitCacheSizeEvent(int cacheSize);

	/**
	 * Creates a delayed asynchronous task with the specified parameters.
	 *
	 * @param name             the name of the task, must not be null
	 * @param scheduler        the scheduler to use for managing the task, must not be null
	 * @param lambda           a supplier providing the delay or intervalInMillis value dynamically, must not be null
	 * @param intervalInMillis the fixed intervalInMillis for the task execution if applicable
	 * @return a configured instance of {@code DelayedAsyncTask}
	 */
	@Nonnull
	protected abstract DelayedAsyncTask createDelayedAsyncTask(
		@Nonnull String name,
		@Nonnull Scheduler scheduler,
		@Nonnull LongSupplier lambda,
		long intervalInMillis
	);

	/**
	 * Method checks if the WAL file is complete and if not, it truncates it. The non-complete WAL file record is
	 * recognized by scanning the file from the beginning and jumping from one read offset to another until the end
	 * is reached. If the last jump is ok, the last transaction consistency is verified and if it's ok, the file is
	 * assumed to be correct.
	 *
	 * If the last jump is not ok, we check the previous jump (last correctly finished transaction) and verify it
	 * instead. If it's ok, the file is backed up and truncated to the last correctly finished transaction.
	 *
	 * If the consistency of the "last" transaction is not ok, the WAL is considered as damaged and exception is thrown,
	 * which effectively leads to making the catalog as corrupted.
	 *
	 * @param walFilePath        the path to the WAL file to check and truncate
	 * @param catalogKryoPool    the Kryo object pool to use for deserialization
	 * @param logRecordReference the log record reference containing WAL file reference
	 * @return the last fully written catalog version found in the WAL file
	 */
	@Nonnull
	protected FirstAndLastVersionsInWalFile checkAndTruncate(
		@Nonnull Path walFilePath,
		@Nonnull Pool<Kryo> catalogKryoPool,
		@Nonnull LogFileRecordReference logRecordReference
	) {
		return checkAndTruncate(walFilePath, catalogKryoPool, logRecordReference.fileIndex(), logRecordReference);
	}

	/**
	 * Same as {@link #checkAndTruncate(Path, Pool, LogFileRecordReference)}, but told explicitly which WAL file
	 * index is being scanned instead of taking it from the reference.
	 *
	 * The two differ whenever a restart resumes from a reference that rotation has left behind: the file to scan
	 * and truncate is the newest one on disk, while the reference still points into an older, finalized file. Any
	 * reference this method derives describes **the file it scanned**, so passing the index separately is what
	 * keeps it from minting a reference carrying one file's index and another file's position and checksum.
	 *
	 * @param walFilePath        the path to the WAL file to check and truncate
	 * @param catalogKryoPool    the Kryo object pool to use for deserialization
	 * @param walFileIndex       index of the WAL file being scanned - stamped on any derived reference
	 * @param logRecordReference the reference whose cumulative checksum decides whether a derived one is needed
	 * @return the first and last catalog versions found in the scanned file
	 */
	@Nonnull
	protected FirstAndLastVersionsInWalFile checkAndTruncate(
		@Nonnull Path walFilePath,
		@Nonnull Pool<Kryo> catalogKryoPool,
		int walFileIndex,
		@Nonnull LogFileRecordReference logRecordReference
	) {
		if (Files.notExists(walFilePath)) {
			return FirstAndLastVersionsInWalFile.EMPTY;
		}

		final Kryo kryo = catalogKryoPool.obtain();
		try (
			final RandomAccessFile walFile = new RandomAccessFile(walFilePath.toFile(), "rw")
		) {
			// The previous process might have crashed before fsync.
			// If the DBMS doesn't fsync after opening, it may recover from data in the page cache (not yet durable),
			// and then externalize this as committed (e.g. to reads), violating Durability.
			walFile.getFD().sync();

			try (
				final ObservableInput<RandomAccessFileInputStream> input = AbstractMutationLog.createObservableInput(
					walFile, this.storageSettings
				)
			) {
				final long fileLength = walFile.length();
				if (fileLength == 0L) {
					return FirstAndLastVersionsInWalFile.EMPTY;
				}
				final WalFileScanResult scanResult = AbstractMutationLog.scanWalFileForLastCompleteTransaction(
					input, this.storageSettings, fileLength, walFilePath, this.walKind
				);

				if (scanResult.consistentLength() < fileLength) {
					backUpBeforeTruncating(walFilePath, scanResult);
				}
				if (scanResult.lastTxLength() == 0) {
					if (scanResult.consistentLength() < fileLength) {
						truncateWalFile(walFilePath, walFile, scanResult.consistentLength());
					}
					return FirstAndLastVersionsInWalFile.EMPTY;
				}

				try {
					final TransactionPair transactions = AbstractMutationLog.readAndValidateTransactions(
						input, kryo,
						scanResult.lastTxStartPosition(),
						scanResult.lastTxLength(),
						scanResult.cumulativeChecksum(),
						this.walKind
					);

					if (scanResult.consistentLength() < fileLength) {
						truncateWalFile(walFilePath, walFile, scanResult.consistentLength());
					}

					return new FirstAndLastVersionsInWalFile(
						transactions.firstTransaction().getVersion(),
						transactions.lastTransaction().getVersion(),
						// if the cumulative checksum matches
						logRecordReference.cumulativeChecksum() == scanResult.cumulativeChecksum() ?
							// we can return null, which means the original reference will be preserved (WAL file is ok)
							null :
							// otherwise we need to return a new reference with corrected checksum and position
							new LogFileRecordReference(
								this.walFileNameProvider,
								walFileIndex,
								new FileLocation(scanResult.lastTxStartPosition(), scanResult.lastTxLength()),
								scanResult.cumulativeChecksum()
							)
					);

				} catch (Exception ex) {
					AbstractMutationLog.handleTransactionReadException(walFilePath, ex, this.walKind);
					// This line is never reached as handleTransactionReadException always throws an exception
					throw new GenericEvitaInternalError("This code should never be reached");
				}
			}

		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to open WAL file `" + walFilePath + "`!",
				"Failed to open WAL file!",
				e
			);
		} finally {
			catalogKryoPool.free(kryo);
		}
	}

	/**
	 * Backs up a WAL before removing bytes beyond its last complete transaction.
	 *
	 * @param walFilePath the file to preserve
	 * @param scanResult the last verified boundary and any failure that ended the scan
	 * @throws IOException if the backup cannot be made
	 */
	private static void backUpBeforeTruncating(
		@Nonnull Path walFilePath,
		@Nonnull WalFileScanResult scanResult
	) throws IOException {
		final Path backup = backUpDamagedWal(walFilePath);
		AbstractMutationLog.log.warn(
			"WAL file `{}` has unverified bytes after offset {}. Original contents saved to `{}`.",
			walFilePath, scanResult.consistentLength(), backup, scanResult.readFailure()
		);
	}

	/**
	 * Reads the version range of a finalized WAL. With checksums enabled, repairs a failed trailer check if all
	 * transactions can be verified. If both checks fail, the version range is unknown. An empty
	 * successor relies on this range for its next version, so opening the log must fail before any append.
	 *
	 * @param walFilePath the finalized file
	 * @param catalogKryoPool the deserialization pool used when the trailer needs to be rebuilt
	 * @return the first and last versions recorded in the file
	 * @throws WriteAheadLogCorruptedException if the WAL file is missing or its version range cannot be verified
	 * @throws UnexpectedIOException if the file cannot be read or the trailer cannot be repaired
	 */
	@Nonnull
	protected FirstAndLastVersionsInWalFile checkFinalizedWalFile(
		@Nonnull Path walFilePath,
		@Nonnull Pool<Kryo> catalogKryoPool
	) {
		final File file = walFilePath.toFile();
		try {
			if (!this.storageSettings.computeCRC32C()) {
				return getFirstAndLastVersionsFromWalFile(file, this.walKind);
			}
			try (final RandomAccessFile walFile = new RandomAccessFile(file, "r")) {
				final long fileLength = walFile.length();
				final int checkedTailSize = CUMULATIVE_CRC32_SIZE + WAL_TAIL_LENGTH;
				if (fileLength < checkedTailSize) {
					throw new WriteAheadLogCorruptedException(
						this.walKind, "Finalized WAL file `" + file + "` is only " + fileLength + " bytes long!",
						"Finalized WAL file is too short to verify its version range!"
					);
				}

				final byte[] tailBytes = new byte[checkedTailSize];
				walFile.seek(fileLength - checkedTailSize);
				walFile.readFully(tailBytes);
				final ByteBuffer tail = ByteBuffer.wrap(tailBytes).order(ByteOrder.LITTLE_ENDIAN);
				final long transactionChecksum = tail.getLong();
				final long firstVersion = tail.getLong();
				final long lastVersion = tail.getLong();
				final long trailerChecksum = tail.getLong();
				final boolean uncheckedTrailer = trailerChecksum == 0L && transactionChecksum == 0L &&
					firstVersion >= 1L && lastVersion >= firstVersion;
				if (!uncheckedTrailer && trailerChecksum != computeWalTailChecksum(
					this.storageSettings.createCumulativeChecksum(transactionChecksum),
					transactionChecksum, firstVersion, lastVersion
				)) {
					return rebuildWalTail(
						walFilePath, walFile, fileLength, firstVersion, lastVersion, catalogKryoPool
					);
				}
				return new FirstAndLastVersionsInWalFile(firstVersion, lastVersion, null);
			}
		} catch (FileNotFoundException e) {
			throw new WriteAheadLogCorruptedException(
				this.walKind, "WAL file `" + walFilePath + "` not found!", "WAL file not found!", e
			);
		} catch (IOException e) {
			throw new UnexpectedIOException(
				"Failed to check finalized WAL file `" + walFilePath + "`!", "Failed to check finalized WAL file!", e
			);
		}
	}

	/**
	 * Verifies the WAL from its beginning before repairing a trailer. Backs up the file when its trailer
	 * length or version range is wrong.
	 *
	 * @param walFilePath the file to repair
	 * @param walFile the read-only handle used to verify it
	 * @param fileLength the original length
	 * @param storedFirstVersion the first version read from the trailer
	 * @param storedLastVersion the last version read from the trailer
	 * @param catalogKryoPool the pool used to read the transaction versions
	 * @return the repaired version range
	 * @throws IOException if the file cannot be backed up or the trailer cannot be made durable
	 */
	@Nonnull
	private FirstAndLastVersionsInWalFile rebuildWalTail(
		@Nonnull Path walFilePath,
		@Nonnull RandomAccessFile walFile,
		long fileLength,
		long storedFirstVersion,
		long storedLastVersion,
		@Nonnull Pool<Kryo> catalogKryoPool
	) throws IOException {
		final WalFileScanResult scan;
		final TransactionPair transactions;
		final long trailerLength;
		try (
			final ObservableInput<RandomAccessFileInputStream> input =
				createObservableInput(walFile, this.storageSettings)
		) {
			scan = scanWalFileForLastCompleteTransaction(
				input, this.storageSettings, fileLength, walFilePath, this.walKind
			);
			trailerLength = fileLength - scan.consistentLength();
			if (scan.lastTxLength() == 0 || trailerLength > WAL_TAIL_LENGTH) {
				if (scan.readFailure() != null) {
					throw scan.readFailure();
				}
				throw new WriteAheadLogCorruptedException(
					this.walKind, "Cannot verify transactions in finalized WAL file `" + walFilePath + "`!",
					"Cannot determine the version range of a finalized WAL file!"
				);
			}
			final Kryo kryo = catalogKryoPool.obtain();
			try {
				transactions = readAndValidateTransactions(
					input, kryo, scan.lastTxStartPosition(), scan.lastTxLength(),
					scan.cumulativeChecksum(), this.walKind
				);
			} catch (IOException | RuntimeException e) {
				throw new WriteAheadLogCorruptedException(
					this.walKind, "Cannot read transactions to rebuild the trailer of WAL file `" + walFilePath + "`!",
					"Cannot determine the version range of a finalized WAL file!", e
				);
			} finally {
				catalogKryoPool.free(kryo);
			}
		}

		final long firstVersion = transactions.firstTransaction().getVersion();
		final long lastVersion = transactions.lastTransaction().getVersion();
		final long checksum = computeWalTailChecksum(
			this.storageSettings.createCumulativeChecksum(scan.cumulativeChecksum()),
			scan.cumulativeChecksum(), firstVersion, lastVersion
		);
		if (trailerLength == WAL_TAIL_LENGTH &&
			storedFirstVersion == firstVersion && storedLastVersion == lastVersion) {
			final ByteBuffer checksumBytes = ByteBuffer.allocate(CUMULATIVE_CRC32_SIZE)
				.order(ByteOrder.LITTLE_ENDIAN).putLong(checksum).flip();
			try (final FileChannel channel = FileChannel.open(walFilePath, StandardOpenOption.WRITE)) {
				channel.position(fileLength - CUMULATIVE_CRC32_SIZE);
				while (checksumBytes.hasRemaining()) {
					channel.write(checksumBytes);
				}
				forceDurable(channel);
			}
			AbstractMutationLog.log.info("Repaired the trailer checksum of WAL file `{}`.", walFilePath);
		} else {
			final Path backup = backUpDamagedWal(walFilePath);
			final ByteBuffer tail = ByteBuffer.allocate(WAL_TAIL_LENGTH).order(ByteOrder.LITTLE_ENDIAN);
			try (final FileChannel channel = FileChannel.open(walFilePath, StandardOpenOption.WRITE)) {
				channel.position(scan.consistentLength());
				writeWalTailValues(channel, tail, firstVersion, lastVersion, checksum);
				forceDurable(channel);
			}
			AbstractMutationLog.log.warn(
				"Rebuilt the trailer of WAL file `{}`. Original contents are in `{}`.", walFilePath, backup
			);
		}
		return new FirstAndLastVersionsInWalFile(firstVersion, lastVersion, null);
	}

	/**
	 * Creates and returns a new instance of DataFileCompactEvent.
	 *
	 * @return a non-null instance of DataFileCompactEvent
	 */
	@Nonnull
	protected abstract DataFileCompactEvent createDataFileCompactEvent();

	/**
	 * Check the cached WAL entries whether they should be cut because of long inactivity or left intact. This method
	 * also re-plans the next cache cut if the cache is not empty.
	 */
	protected long cutWalCache() {
		final long threshold = System.currentTimeMillis() - AbstractMutationLog.CUT_WAL_CACHE_AFTER_INACTIVITY_MS;
		long oldestNotCutEntryTouchTime = -1L;
		for (TransactionLocations locations : this.transactionLocationsCache.values()) {
			// if the entry was not cut already (contains more than single / last read record)
			final int size = locations.size();
			final boolean oldestRecord = oldestNotCutEntryTouchTime == -1L || locations.getLastReadTime() < oldestNotCutEntryTouchTime;
			if (size > 1) {
				if (locations.getLastReadTime() < threshold) {
					if (!locations.cut() && oldestRecord) {
						oldestNotCutEntryTouchTime = locations.getLastReadTime();
					}
				} else if (oldestRecord) {
					oldestNotCutEntryTouchTime = locations.getLastReadTime();
				}
			} else if (size == -1 && oldestRecord) {
				// we couldn't acquire lock, try again later for this entry
				oldestNotCutEntryTouchTime = locations.getLastReadTime();
			}
		}
		emitCacheSizeEvent(this.transactionLocationsCache.size());
		// re-plan the scheduled cut to the moment when the next entry should be cut down
		return oldestNotCutEntryTouchTime > -1L ? (oldestNotCutEntryTouchTime - threshold) + 1 : -1L;
	}

	/**
	 * Updates the first version that is retained in the WAL files.
	 *
	 * @param firstVersionToBeKept The version number representing the first version available in the WAL files
	 */
	protected abstract void updateFirstVersionKept(long firstVersionToBeKept);

	/**
	 * Creates a MutationSupplier object with the specified parameters.
	 *
	 * @param startVersion     the catalog version to start reading from
	 * @param requestedVersion the minimal catalog version to finish reading
	 * @param versionSource    who chose those versions - decides whether a version that is not in the log is
	 *                         reported as damage or as a bad argument
	 * @return a new MutationSupplier object
	 */
	@Nonnull
	MutationSupplier<T> createSupplier(
		long startVersion, @Nullable Long requestedVersion, @Nonnull VersionSource versionSource
	) {
		// a requested version means we may be reading a log that is being appended to, but may rely on the
		// transaction carrying that version already being written and readable
		final int walFileIndex = resolveWalFileIndex(startVersion);

		return new MutationSupplier<>(
			startVersion, requestedVersion,
			this.walFileNameProvider, this.storageFolder, this.storageSettings,
			walFileIndex, this.kryoPool, this.transactionLocationsCache,
			versionSource,
			() -> emitCacheSizeEvent(this.transactionLocationsCache.size()),
			this.walKind
		);
	}

	/**
	 * Checks the pending removals for the WAL file index. Rotation holds {@link #walSyncLock} while checking,
	 * so the scan can overlap only with a removal pass under {@link #walRemovalLock}.
	 *
	 * @param walFileIndex index of the WAL file to look for
	 * @return whether removal of this file is still pending
	 */
	private boolean isWalFileRemovalPending(int walFileIndex) {
		for (final PendingRemoval pendingRemoval : this.pendingRemovals) {
			if (pendingRemoval.walFileIndex() == walFileIndex) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Runs a removal pass while the log is open. Closing the task via {@link DelayedAsyncTask#close()} uses
	 * `cancel(false)`, so an already-started run can reach this method after close. Checking the closed flag
	 * under the same lock as the final pass in {@link #close()} makes such a run delete no file and report
	 * nothing through {@link #updateFirstVersionKept(long)}. This mirrors the size guard in
	 * `DefaultCatalogPersistenceService#enforceTimeTravelSizeLimit`.
	 *
	 * @return always `-1` because the remover does not reschedule itself
	 */
	long removeWalFiles() {
		this.walRemovalLock.lock();
		try {
			if (!this.closed) {
				drainPendingWalRemovals();
			}
			return -1;
		} finally {
			this.walRemovalLock.unlock();
		}
	}

	/**
	 * Deletes the queued WAL files the processed version has made due, and reports the first version after the newest
	 * deleted file through {@link #updateFirstVersionKept(long)}, which is not called when nothing was deleted. A due
	 * file whose deletion fails is logged at error level and stays queued. If the file is already gone, the pass
	 * continues. Any other deletion failure ends the pass to preserve the oldest-first removal order and keep the
	 * remaining WAL files contiguous. Callers must hold {@link #walRemovalLock}.
	 */
	private void drainPendingWalRemovals() {
		final long catalogVersion = this.processedVersion.get();
		final Set<PendingRemoval> toRemove = CollectionUtils.createHashSet(64);

		long firstVersionToBeKept = -1;
		for (final PendingRemoval pendingRemoval : this.pendingRemovals) {
			if (pendingRemoval.version() <= catalogVersion) {
				try {
					pendingRemoval.removeLambda().run();
					if (pendingRemoval.version() > firstVersionToBeKept) {
						firstVersionToBeKept = pendingRemoval.version();
					}
					toRemove.add(pendingRemoval);
				} catch (NoSuchFileException ex) {
					AbstractMutationLog.log.error(
						"WAL file queued for removal is already gone: {}", ex.getMessage(), ex
					);
				} catch (Exception ex) {
					AbstractMutationLog.log.error("Failed to delete WAL file: {}", ex.getMessage(), ex);
					// Stop at the first blocked file to preserve oldest-first removal and keep the files contiguous.
					break;
				}
			} else {
				break;
			}
		}

		if (!toRemove.isEmpty()) {
			this.pendingRemovals.removeAll(toRemove);
			updateFirstVersionKept(firstVersionToBeKept);
		}
	}

	/**
	 * Truncates a WAL file to a consistent length and emits a data file compact event.
	 *
	 * @param walFilePath      The path to the WAL file
	 * @param walFile          The RandomAccessFile to truncate
	 * @param consistentLength The length to truncate the file to
	 * @throws IOException If an I/O error occurs
	 */
	private void truncateWalFile(
		@Nonnull Path walFilePath,
		@Nonnull RandomAccessFile walFile,
		long consistentLength
	) throws IOException {
		final DataFileCompactEvent event = createDataFileCompactEvent();

		log.info(
			"Unknown content at the end of WAL file `{}`! Truncating to `{}` bytes!", walFilePath, consistentLength
		);

		// truncate the WAL file to the last consistent transaction
		walFile.setLength(consistentLength);

		// emit the event
		event.finish().commit();
	}

	/**
	 * Resolves the WAL file index for the given version.
	 * Returns the current WAL file index if the version is within it, otherwise finds the appropriate older WAL file.
	 *
	 * @param version the version to resolve
	 * @return the WAL file index containing the specified version, or -1 if not found
	 */
	private int resolveWalFileIndex(long version) {
		final CurrentMutationLogFile activeFile = this.currentWalFile.get();
		final long firstVersionOfCurrentWalFile = activeFile.getFirstVersionOfCurrentWalFile();
		if (firstVersionOfCurrentWalFile != -1 && firstVersionOfCurrentWalFile <= version) {
			return activeFile.getWalFileIndex();
		} else {
			return findWalIndexFor(version);
		}
	}

	/**
	 * Finds the index of a write-ahead log (WAL) file associated with a given catalog version.
	 *
	 * @param version The catalog version to search for.
	 * @return The index of the WAL file containing the specified catalog version, or -1 if no such file is found.
	 * @throws WriteAheadLogCorruptedException If an error occurs while reading the WAL files or if the catalog version
	 *                                         is found to be invalid or inconsistent.
	 */
	private int findWalIndexFor(long version) {
		final CurrentMutationLogFile theCurrentWalFile = this.currentWalFile.get();
		// if the particular version is within current file, return it
		final long firstCatalogVersionOfCurrentWalFile = theCurrentWalFile.getFirstVersionOfCurrentWalFile();
		final int currentWalFileIndex = theCurrentWalFile.getWalFileIndex();
		if ((version >= firstCatalogVersionOfCurrentWalFile && version <= theCurrentWalFile.getLastWrittenVersion()) ||
			// of if the version is lower than the start version of current WAL and the WAL is the first one
			(version < firstCatalogVersionOfCurrentWalFile && currentWalFileIndex == 0)) {
			return currentWalFileIndex;
		}

		final int[] walIndexesToSearch =
			Arrays.stream(
					Objects.requireNonNull(
						this.storageFolder.toFile().listFiles(
							(dir, name) -> name.endsWith(WAL_FILE_SUFFIX)
						)
					)
				)
				.mapToInt(it -> AbstractMutationLog.getIndexFromWalFileName(it.getName()))
				.filter(it -> it != currentWalFileIndex)
				.sorted()
				.toArray();

		long previousLastVersion = -1;
		int foundWalIndex = -1;
		for (int indexToSearch : walIndexesToSearch) {
			final File oldWalFile = this.storageFolder.resolve(this.walFileNameProvider.apply(indexToSearch)).toFile();
			if (oldWalFile.length() > AbstractMutationLog.WAL_TAIL_LENGTH) {
				try (
					final RandomAccessFile randomAccessOldWalFile = new RandomAccessFile(oldWalFile, "r");
					final ObservableInput<RandomAccessFileInputStream> input = createObservableInput(
						randomAccessOldWalFile, this.storageSettings
					)
				) {
					input.seekWithUnknownLength(oldWalFile.length() - AbstractMutationLog.WAL_TAIL_LENGTH);
					final long firstVersion = input.simpleLongRead();
					final long lastVersion = input.simpleLongRead();

					Assert.isPremiseValid(
						firstVersion >= 1,
						() -> new WriteAheadLogCorruptedException(this.walKind,
							"Invalid first catalog version in the WAL file `" + oldWalFile.getAbsolutePath() + "` (`" + firstVersion + "`)!",
							"Invalid first catalog version in the WAL file!"
						)
					);
					Assert.isPremiseValid(
						firstVersion <= lastVersion,
						() -> new WriteAheadLogCorruptedException(this.walKind,
							"Invalid first catalog version in the WAL file `" + oldWalFile.getAbsolutePath() + "` (first: `" + firstVersion + "`, last: `" + lastVersion + "`)!",
							"Invalid first catalog version in the WAL file!"
						)
					);
					long finalPreviousLastCatalogVersion = previousLastVersion;
					Assert.isPremiseValid(
						previousLastVersion == -1 || previousLastVersion < firstVersion,
						() -> new WriteAheadLogCorruptedException(this.walKind,
							"Invalid first catalog version in the WAL file `" + oldWalFile.getAbsolutePath() + "` (first: `" + firstVersion + "`, last version of the previous file: `" + finalPreviousLastCatalogVersion + "`)!",
							"Invalid first catalog version in the WAL file!"
						)
					);

					// if the version looks for is lower than the first version ever, return the first file
					if (version < firstVersion && indexToSearch == 0) {
						foundWalIndex = indexToSearch;
						break;
					} else if (version >= firstVersion && version <= lastVersion) {
						foundWalIndex = indexToSearch;
						break;
					}

					previousLastVersion = lastVersion;
				} catch (Exception e) {
					// the file was deleted in the meantime or is being currently written to
				}
			}
		}
		return foundWalIndex;
	}

	/**
	 * Rotates the Write-Ahead Log (WAL) file under {@link #walSyncLock}, because rotation forces and then
	 * closes the very channel a concurrent {@link #syncWal()} may be forcing.
	 *
	 * @throws WriteAheadLogCorruptedException if the predecessor has an invalid version range
	 * @throws UnexpectedIOException if a WAL operation fails during rotation
	 */
	private void rotateWalFile() {
		this.walSyncLock.lock();
		try {
			rotateWalFileInternal();
		} finally {
			this.walSyncLock.unlock();
		}
	}

	/**
	 * Rotates the Write-Ahead Log (WAL) file.
	 * Increments the WAL file index and performs the necessary operations to close the current WAL file,
	 * create a new one, and delete any excess WAL files beyond the configured limit.
	 *
	 * Must be called only from {@link #rotateWalFile()}, which holds {@link #walSyncLock} around it.
	 *
	 * @throws WriteAheadLogCorruptedException if the predecessor has an invalid version range
	 * @throws UnexpectedIOException if a WAL operation fails during rotation
	 */
	private void rotateWalFileInternal() {
		final WalRotationEvent event = createWalRotationEvent();
		try {
			final CurrentMutationLogFile oldFile = this.currentWalFile.get();
			final CurrentMutationLogFile newFile = prepareNextWalFile(oldFile);
			this.currentWalFile.set(newFile);
			// The old trailer and new header are durable. A close error cannot undo the swap.
			try {
				oldFile.close();
			} catch (IOException e) {
				AbstractMutationLog.log.warn("Failed to close rotated WAL file `{}`!", oldFile, e);
			}

			// list all existing WAL files and remove the oldest ones when their count exceeds the limit
			final File[] walFiles = this.storageFolder.toFile().listFiles(
				(dir, name) -> name.endsWith(WAL_FILE_SUFFIX)
			);
			if (walFiles != null && walFiles.length > this.walFileCountKept) {
				// first sort the files from oldest to newest according to their index in the file name
				Arrays.sort(
					walFiles,
					Comparator.comparingInt(f -> AbstractMutationLog.getIndexFromWalFileName(f.getName()))
				);

				// assert that at least one file remains
				Assert.isPremiseValid(
					walFiles.length > this.walFileCountKept,
					"Failed to rotate WAL file! At least one WAL file should remain!"
				);

				// then delete all files except the last `walFileCountKept` files
				for (int i = 0; i < walFiles.length - this.walFileCountKept; i++) {
					final File walFile = walFiles[i];
					final int walFileIndex = AbstractMutationLog.getIndexFromWalFileName(walFile.getName());
					// For removals by this log instance, the remover deletes the file before dequeuing it.
					// Check the queue before opening the file. A queued file belongs to the remover, and an
					// unqueued file was either never queued or already deleted. A listed file that is already
					// gone is skipped before its length is read; a failed open is caught as FileNotFoundException.
					if (isWalFileRemovalPending(walFileIndex)) {
						// Keep the removal retry without reading the tail again.
						this.removeWalFileTask.schedule();
						continue;
					}
					if (Files.notExists(walFile.toPath(), LinkOption.NOFOLLOW_LINKS)) {
						continue;
					}
					try {
						final FirstAndLastVersionsInWalFile versionsFromWalFile =
							AbstractMutationLog.getFirstAndLastVersionsFromWalFile(walFile, this.walKind);
						final PendingRemoval pendingRemoval = new PendingRemoval(
							versionsFromWalFile.lastVersion() + 1,
							walFileIndex,
							() -> {
								Files.delete(walFile.toPath());
								AbstractMutationLog.log.debug("Deleted WAL file `{}`!", walFile);
							}
						);
						if (!this.pendingRemovals.contains(pendingRemoval)) {
							this.pendingRemovals.add(pendingRemoval);
						}
						// schedule the task to remove the file
						this.removeWalFileTask.schedule();
					} catch (FileNotFoundException ex) {
						// the file was deleted in the meantime
					} catch (WriteAheadLogCorruptedException ex) {
						// the file is too short to contain a valid tail (e.g. only a cumulative-
						// checksum header from a crashed prior rotation) — no transaction has ever
						// been observed inside it, so no reader can be waiting on it and we can
						// drop it immediately rather than queuing a version-gated removal
						if (walFile.delete()) {
							AbstractMutationLog.log.warn(
								"Deleted orphan tail-less WAL file `{}` left behind by a prior crash: {}",
								walFile, ex.getMessage()
							);
						} else {
							AbstractMutationLog.log.error(
								"Failed to delete orphan tail-less WAL file `{}`!", walFile
							);
						}
					}
				}
			}

		} finally {
			event.finish(null).commit();
		}
	}

	/**
	 * Finalizes the old file and prepares its successor while both writes can still be rolled back.
	 * Rollback removes the predecessor's trailer if rotation fails. If rollback fails, the log refuses appends.
	 *
	 * @param oldFile the active WAL file
	 * @return the new file with a durable checksum header
	 * @throws WriteAheadLogCorruptedException if the predecessor has an invalid version range
	 * @throws UnexpectedIOException if the predecessor cannot be finalized or its successor cannot be prepared
	 */
	@Nonnull
	private CurrentMutationLogFile prepareNextWalFile(@Nonnull CurrentMutationLogFile oldFile) {
		final long firstVersion = oldFile.getFirstVersionOfCurrentWalFile();
		final long lastVersion = oldFile.getLastWrittenVersion();
		Assert.isPremiseValid(
			firstVersion >= 1 && lastVersion >= firstVersion,
			() -> new WriteAheadLogCorruptedException(
				this.walKind,
				"Invalid WAL version range (" + firstVersion + " to " + lastVersion + ") in `" + oldFile + "`!",
				"Invalid WAL version range!"
			)
		);
		final int newIndex = oldFile.getWalFileIndex() + 1;
		final Path newPath = this.storageFolder.resolve(this.walFileNameProvider.apply(newIndex));
		boolean created = false;
		FileChannel newChannel = null;
		try {
			final FileChannel oldChannel = oldFile.getWalFileChannel();
			final long checksumSeed = writeWalTail(firstVersion, lastVersion, oldChannel);
			// The predecessor's trailer must be durable before its successor can reach disk.
			forceDurable(oldChannel);
			Files.createFile(newPath);
			created = true;
			newChannel = openWalChannel(newPath);
			this.contentLengthBuffer.clear();
			this.contentLengthBuffer.putLong(checksumSeed);
			this.contentLengthBuffer.flip();
			while (this.contentLengthBuffer.hasRemaining()) {
				newChannel.write(this.contentLengthBuffer);
			}
			forceDurable(newChannel);
			FileUtils.syncDirectory(this.storageFolder);
			this.checksum.reset(checksumSeed);
			this.checksum.update(checksumSeed);
			final ObservableOutput<ByteArrayOutputStream> newOutput = new ObservableOutput<>(
				this.transactionMutationOutputStream,
				TRANSACTION_MUTATION_SIZE_WITH_RESERVE,
				TRANSACTION_MUTATION_SIZE_WITH_RESERVE,
				this.storageSettings.createChecksum(),
				this.storageSettings.createCompressor().orElse(null)
			);
			return new CurrentMutationLogFile(
				newIndex, -1L, -1L, lastVersion, newPath, newChannel, newOutput, CUMULATIVE_CRC32_SIZE, checksumSeed
			);
		} catch (IOException | RuntimeException failure) {
			closeFailedWalChannel(newChannel, failure);
			try {
				if (created) {
					Files.delete(newPath);
					// The successor must stay gone after a crash before the predecessor loses its trailer.
					FileUtils.syncDirectory(this.storageFolder);
				}
				restoreWalFile(oldFile, true);
			} catch (IOException | RuntimeException cleanupFailure) {
				// Keep the finalized predecessor if the successor could not be removed.
				if (failure != cleanupFailure) {
					failure.addSuppressed(cleanupFailure);
				}
				refuseFurtherAppends(oldFile, cleanupFailure);
			}
			throw new UnexpectedIOException(
				"Failed to rotate WAL file `" + oldFile + "` to `" + newPath + "`!",
				"Failed to rotate WAL file!",
				failure
			);
		}
	}

	/**
	 * Writes the WAL (Write Ahead Log) tail information to the specified WAL file.
	 * The method writes the first and last change versions specified to the tail of the WAL file,
	 * followed by the final cumulative CRC32C checksum, computed over everything preceding it including those
	 * two versions. That value does not attest to the file as a whole — see the {@link #checksum} field.
	 *
	 * @param firstCvInFile  the first change version present in the WAL file
	 * @param lastCvInFile   the last change version present in the WAL file
	 * @param walFileChannel the file channel of the WAL file to write to
	 * @return the final cumulative CRC32C checksum of theWAL file content
	 * @throws IOException if an I/O error occurs while writing to the file channel
	 */
	private long writeWalTail(
		long firstCvInFile,
		long lastCvInFile,
		@Nonnull FileChannel walFileChannel
	) throws IOException {
		final long finalChecksum = computeWalTailChecksum(
			this.checksum, this.currentWalFile.get().getCumulativeChecksum(), firstCvInFile, lastCvInFile
		);
		writeWalTailValues(walFileChannel, this.contentLengthBuffer, firstCvInFile, lastCvInFile, finalChecksum);
		return finalChecksum;
	}

	/**
	 * Computes the trailer checksum from the last transaction's checksum and the two stored versions.
	 *
	 * @param checksum the checksum accumulator to reset
	 * @param lastTransactionChecksum the checksum closing the last transaction
	 * @param firstVersion the first version in the file
	 * @param lastVersion the last version in the file
	 * @return the checksum stored at the end of the trailer
	 */
	private static long computeWalTailChecksum(
		@Nonnull Checksum checksum,
		long lastTransactionChecksum,
		long firstVersion,
		long lastVersion
	) {
		checksum.reset(lastTransactionChecksum);
		checksum.update(lastTransactionChecksum);
		checksum.update(firstVersion);
		checksum.update(lastVersion);
		return checksum.getValue();
	}

	/**
	 * Writes the three trailer values at the current position of the channel.
	 *
	 * @param channel the channel to write to
	 * @param buffer the buffer used to encode the trailer
	 * @param firstVersion the first version stored in the WAL file
	 * @param lastVersion the last version stored in the WAL file
	 * @param checksum the checksum of the trailer
	 * @throws IOException if the trailer cannot be written
	 */
	private static void writeWalTailValues(
		@Nonnull FileChannel channel,
		@Nonnull ByteBuffer buffer,
		long firstVersion,
		long lastVersion,
		long checksum
	) throws IOException {
		buffer.clear();
		buffer.putLong(firstVersion);
		buffer.putLong(lastVersion);
		buffer.putLong(checksum);
		buffer.flip();
		while (buffer.hasRemaining()) {
			channel.write(buffer);
		}
	}

	/**
	 * Returns the first transaction mutation from the given WAL file.
	 *
	 * @param walFile the WAL file to read from
	 * @return the first transaction mutation found in the WAL file
	 * @throws IllegalArgumentException        if the given WAL file is invalid
	 * @throws WriteAheadLogCorruptedException if failed to read the first transaction from the WAL file
	 */
	@Nonnull
	private TransactionMutation getFirstTransactionMutationFromWalFile(@Nonnull File walFile) {
		Assert.isPremiseValid(
			walFile.exists() && walFile.length() > TRANSACTION_PREFIX_SIZE,
			"Invalid WAL file `" + walFile + "`!"
		);
		try (
			final MutationSupplier<T> mutationSupplier = new MutationSupplier<>(
				0L, null, this.walFileNameProvider,
				this.storageFolder, this.storageSettings,
				AbstractMutationLog.getIndexFromWalFileName(walFile.getName()),
				this.kryoPool, this.transactionLocationsCache,
				// a housekeeping read of a file this class picked itself - no client is involved
				VersionSource.INTERNAL,
				() -> emitCacheSizeEvent(this.transactionLocationsCache.size()),
				this.walKind
			)
		) {
			final Mutation mutation = mutationSupplier.get();
			if (mutation instanceof TransactionMutation transactionMutation) {
				return transactionMutation;
			} else {
				throw new WriteAheadLogCorruptedException(this.walKind,
					"Failed to read the first transaction from WAL file `" + walFile + "`!",
					"Failed to read the first transaction from WAL file!"
				);
			}
		}
	}

	/**
	 * Retrieves a stream of committed mutations starting from the given catalog version.
	 * The stream is generated by reading mutations from the Write-Ahead Log (WAL) file.
	 *
	 * @param startVersion     the version to start reading from
	 * @param requestedVersion the minimal version to finish reading
	 * @param versionSource    who chose those versions
	 * @return a stream of committed mutations
	 * @throws InstanceTerminatedException if the log is found closed when the stream is opened
	 */
	@Nonnull
	private Stream<T> getCommittedMutationStream(
		long startVersion,
		@Nullable Long requestedVersion,
		@Nonnull VersionSource versionSource
	) {
		// before the supplier is built: it takes a Kryo instance and opens a file, which a refused read would leak
		scheduleCacheCutOrRefuseRead();
		final MutationSupplier<T> supplier = createSupplier(startVersion, requestedVersion, versionSource);
		return Stream.generate(supplier)
			.takeWhile(Objects::nonNull)
			.onClose(supplier::close);
	}

	/**
	 * Plans the WAL cache cutter for a stream that is about to be opened, or refuses the read when this log is closed.
	 *
	 * {@link DelayedAsyncTask#trySchedule()} reads the task's closed flag, which {@link #close()} sets when it closes
	 * the task, so no separate flag of this log needs to be read. Both stream paths call this before they acquire
	 * anything, so a refused read leaks nothing. A read admitted just before the log closes is not protected from
	 * the close that follows. The message names the logical resource only, because it is the public message of the
	 * exception.
	 *
	 * @throws InstanceTerminatedException when the log has been closed
	 */
	private void scheduleCacheCutOrRefuseRead() {
		if (!this.cutWalCacheTask.trySchedule()) {
			throw new InstanceTerminatedException(this.walKind.name().toLowerCase(Locale.ROOT) + " write-ahead log");
		}
	}

	/**
	 * Interface that allows to look up for the active files for the given catalog version and to remove the files up to
	 * the given active files.
	 *
	 * The version reaching {@link #purgeFilesUpTo(long)} has **already** been clamped to the retention floor by the
	 * caller. Do not re-introduce a clamp here: this callback is `NO_OP` whenever time travel is off, so a guard living
	 * on it is silently absent in the default configuration - which is precisely how a persistence service came to be
	 * closed under a live reader.
	 */
	@SuppressWarnings("InterfaceWithOnlyOneDirectInheritor")
	public interface WalPurgeCallback {

		WalPurgeCallback NO_OP = __ -> {
			// do nothing
		};

		/**
		 * Purges the files up to the given active files.
		 *
		 * @param firstActiveCatalogVersion the first catalog version that needs to be kept
		 */
		void purgeFilesUpTo(long firstActiveCatalogVersion);

	}

	/**
	 * Represents the result of scanning a WAL file for the last complete transaction.
	 *
	 * @param lastTxStartPosition     The start position of the last transaction
	 * @param lastTxLength            The length of the last transaction
	 * @param consistentLength        The length of the file up to the last complete transaction
	 * @param cumulativeChecksum      The stored cumulative checksum of the last complete transaction
	 * @param readFailure             the exception that stopped the scan, or null if the scan ended without one
	 */
	private record WalFileScanResult(
		long lastTxStartPosition,
		int lastTxLength,
		long consistentLength,
		long cumulativeChecksum,
		@Nullable WriteAheadLogCorruptedException readFailure
	) {
	}

	/**
	 * Represents a pair of first and last transaction mutations from a WAL file.
	 *
	 * @param firstTransaction   the first transaction mutation in the file
	 * @param lastTransaction    the last transaction mutation in the file
	 * @param cumulativeChecksum the cumulative CRC32C checksum after the last transaction
	 */
	private record TransactionPair(
		@Nonnull TransactionMutation firstTransaction,
		@Nonnull TransactionMutation lastTransaction,
		long cumulativeChecksum
	) {
	}

	/**
	 * Contains first and last versions found in current WAL file.
	 *
	 * @param firstVersion           first version present in the file
	 * @param lastVersion            last version present in the file
	 * @param logFileRecordReference non-nullable log file reference if it's different from current one
	 */
	record FirstAndLastVersionsInWalFile(
		long firstVersion,
		long lastVersion,
		@Nullable LogFileRecordReference logFileRecordReference
	) {
		public static final FirstAndLastVersionsInWalFile EMPTY = new FirstAndLastVersionsInWalFile(
			-1L, -1L, null
		);

	}

	/**
	 * Record that holds information about pending removal of the WAL file. Equality and hash code use `version`
	 * alone, so rotation does not queue a second removal for a version that is already queued.
	 *
	 * @param version      the version that needs to be processed before the removal
	 * @param walFileIndex the index of the WAL file to remove
	 * @param removeLambda the action that removes the file
	 */
	protected record PendingRemoval(
		long version,
		int walFileIndex,
		@Nonnull ExceptionThrowingRunnable removeLambda
	) {

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (o == null || getClass() != o.getClass()) return false;

			AbstractMutationLog.PendingRemoval that = (AbstractMutationLog.PendingRemoval) o;
			return this.version == that.version;
		}

		@Override
		public int hashCode() {
			return Long.hashCode(this.version);
		}

		@Nonnull
		@Override
		public String toString() {
			return "PendingRemoval: version=" + this.version + ", walFileIndex=" + this.walFileIndex;
		}
	}
}
