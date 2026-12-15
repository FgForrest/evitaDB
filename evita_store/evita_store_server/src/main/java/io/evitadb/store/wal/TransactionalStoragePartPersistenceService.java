/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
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

import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.spi.store.catalog.persistence.StoragePartPersistenceService;
import io.evitadb.spi.store.catalog.persistence.storageParts.KeyCompressor;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.compressor.AggregatedKeyCompressor;
import io.evitadb.spi.store.catalog.persistence.storageParts.compressor.KeyCompressorSnapshot;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.kryo.VersionedKryo;
import io.evitadb.store.kryo.VersionedKryoKeyInputs;
import io.evitadb.store.model.header.PersistentStorageHeader;
import io.evitadb.store.offsetIndex.OffsetIndex;
import io.evitadb.store.offsetIndex.OffsetIndexDescriptor;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.io.WriteOnlyOffHeapWithFileBackupHandle;
import io.evitadb.store.offsetIndex.model.OffsetIndexRecordTypeRegistry;
import io.evitadb.store.offsetIndex.model.RecordKey;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.shared.model.FileLocation;
import io.evitadb.store.shared.model.PersistentStorageDescriptor;
import io.evitadb.utils.FileUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static java.util.Optional.ofNullable;

/**
 * This implementation of {@link StoragePartPersistenceService} wraps inner delegate of {@link StoragePartPersistenceService}
 * and adds a temporary layer of {@link OffsetIndex} that is used to store all the mutations that are performed in the
 * transaction. The layer is primarily backed by off-heap memory and is converted to file only when the transaction gets
 * too big or there is not enough memory to store all the mutations and changes in memory. The storage parts are binary
 * chunks that are not used for filtering or sorting entities and just contain the data that needs to be fetched when
 * the entity is found - but these data are natively directly written to a file and therefore this implementation allows
 * to imitate the original behavior of {@link StoragePartPersistenceService} that is used in {@link Catalog} and
 * {@link EntityCollection} persistence services.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class TransactionalStoragePartPersistenceService implements StoragePartPersistenceService<PersistentStorageDescriptor> {
	/**
	 * The original (stable) persistence service that this transactional layer wraps. All read operations fall through
	 * to this delegate when the transactional {@link #offsetIndex} does not contain the requested storage part.
	 */
	private final StoragePartPersistenceService<PersistentStorageDescriptor> delegate;
	/**
	 * Path to the temporary file backing the transactional {@link #offsetIndex}. The file is created inside
	 * the transaction work directory and is deleted when this service is {@link #close() closed}.
	 */
	private final Path targetFile;
	/**
	 * A transactional overlay {@link OffsetIndex} that captures all storage part mutations performed within
	 * the transaction. It is primarily backed by off-heap memory and spills to {@link #targetFile} when
	 * the transaction grows too large or memory is insufficient.
	 */
	private final OffsetIndex offsetIndex;
	/**
	 * Set of {@link RecordKey record keys} that have been logically removed during this transaction. These keys
	 * are used to shadow corresponding entries in the {@link #delegate} so that read operations return {@code null}
	 * for deleted storage parts even though they still exist in the stable layer.
	 */
	private final Set<RecordKey> removedStoragePartKeys = new HashSet<>(64);
	/**
	 * Set of {@link RecordKey record keys} the transactional {@link #offsetIndex} currently holds. A storage part
	 * changed in the transaction is present in both the {@link #offsetIndex} and the {@link #delegate}, and the keys
	 * are needed to count it only once. The index cannot provide them itself: {@link OffsetIndex#getEntries()} lists
	 * flushed entries only, and nothing is flushed before the transaction ends.
	 */
	private final Set<RecordKey> writtenStoragePartKeys = new HashSet<>(64);
	/**
	 * Lazily initialized read-only key compressor that aggregates keys from both the transactional
	 * {@link #offsetIndex} and the {@link #delegate}. Cached after first access to avoid repeated allocations.
	 */
	private KeyCompressor readOnlyKeyCompressor;

	public TransactionalStoragePartPersistenceService(
		long catalogVersion,
		@Nonnull UUID transactionId,
		@Nonnull String name,
		@Nonnull StoragePartPersistenceService<PersistentStorageDescriptor> delegate,
		@Nonnull StorageSettings storageSettings,
		@Nonnull CatalogOffHeapMemoryManager offHeapMemoryManager,
		@Nonnull Function<VersionedKryoKeyInputs, VersionedKryo> kryoFactory,
		@Nonnull OffsetIndexRecordTypeRegistry offsetIndexRecordTypeRegistry,
		@Nonnull ObservableOutputKeeper observableOutputKeeper
	) {
		this.delegate = delegate;
		// we create a duplicate offset index that targets temporary file in tx related directory
		this.targetFile = storageSettings.transactionWorkDirectory()
			.resolve(transactionId.toString())
			.resolve(name + ".tmp");
		// atomic snapshot under the delegate's read lock — capturing keys and peakId separately would race against
		// a concurrent trunk-side writer mutating the shared HashMap and either throw ConcurrentModificationException
		// or produce a torn (keys, peakId) pair that lets the new compressor allocate ids already present in the seed
		final KeyCompressorSnapshot trunkSnapshot = this.delegate.getKeyCompressorSnapshot();
		this.offsetIndex = new OffsetIndex(
			// Seed at the base catalog version (not base+1): the overlay operates entirely at the
			// version the transaction started from - it reads and writes at that version, and is
			// discarded on close before the post-commit version is ever assigned (WAL replay does
			// that). Keeping the seed equal to the version its writes are stamped at lets the
			// close-time flush supersede the seed instead of appending an older version onto a newer
			// one (which the versioned-roots registry forbids).
			catalogVersion,
			new OffsetIndexDescriptor(
				new PersistentStorageHeader(1L, FileLocation.EMPTY, trunkSnapshot.keys(), trunkSnapshot.peakId()),
				kryoFactory,
				// we don't care here
				1.0, 0L
			),
			storageSettings.outputBufferSize(),
			storageSettings.maxOpenedReadHandlesOrDefault(),
			storageSettings.lockTimeoutSeconds(),
			storageSettings.waitOnCloseSeconds(),
			storageSettings,
			storageSettings,
			offsetIndexRecordTypeRegistry,
			new WriteOnlyOffHeapWithFileBackupHandle(
				this.targetFile,
				storageSettings.outputBufferSize(),
				storageSettings.syncWrites(),
				observableOutputKeeper,
				offHeapMemoryManager,
				storageSettings,
				storageSettings
			),
			nonFlushedBlock -> {
				// we don't care here
			},
			oldestRecordTimestamp -> {
				// we don't care here
			}
		);
	}

	@Nonnull
	@Override
	public StoragePartPersistenceService<PersistentStorageDescriptor> createTransactionalService(@Nonnull UUID transactionId) {
		throw new UnsupportedOperationException("Transactional service cannot be created from transactional service!");
	}

	@Nullable
	@Override
	public <T extends StoragePart> T getStoragePart(long catalogVersion, long storagePartPk, @Nonnull Class<T> containerType) {
		if (this.removedStoragePartKeys.contains(new RecordKey(this.offsetIndex.getIdForRecordType(containerType), storagePartPk))) {
			return null;
		}
		return ofNullable(this.offsetIndex.get(catalogVersion, storagePartPk, containerType))
			.orElseGet(() -> this.delegate.getStoragePart(catalogVersion, storagePartPk, containerType));
	}

	@Nullable
	@Deprecated(since = "2026.3", forRemoval = true)
	@Override
	public <T extends StoragePart> byte[] getStoragePartAsBinary(long catalogVersion, long storagePartPk, @Nonnull Class<T> containerType) {
		if (this.removedStoragePartKeys.contains(new RecordKey(this.offsetIndex.getIdForRecordType(containerType), storagePartPk))) {
			return null;
		}
		return ofNullable(this.offsetIndex.getBinary(catalogVersion, storagePartPk, containerType))
			.orElseGet(() -> this.delegate.getStoragePartAsBinary(catalogVersion, storagePartPk, containerType));
	}

	@Override
	public <T extends StoragePart> long putStoragePart(long catalogVersion, @Nonnull T container) {
		// put into tx offset index
		final long storagePartPk = this.offsetIndex.put(catalogVersion, container);
		final RecordKey recordKey = new RecordKey(
			this.offsetIndex.getIdForRecordType(container.getClass()), storagePartPk
		);
		this.writtenStoragePartKeys.add(recordKey);
		// delete from removed keys (if present)
		this.removedStoragePartKeys.remove(recordKey);
		return storagePartPk;
	}

	@Override
	public <T extends StoragePart> boolean removeStoragePart(long catalogVersion, long storagePartPk, @Nonnull Class<T> containerType) {
		final boolean addedLayerContains = this.offsetIndex.contains(catalogVersion, storagePartPk, containerType);
		final boolean stableLayerContains = this.delegate.containsStoragePart(catalogVersion, storagePartPk, containerType);
		if (stableLayerContains || addedLayerContains) {
			if (stableLayerContains) {
				this.removedStoragePartKeys.add(new RecordKey(this.offsetIndex.getIdForRecordType(containerType), storagePartPk));
			}
			if (addedLayerContains) {
				this.writtenStoragePartKeys.remove(
					new RecordKey(this.offsetIndex.getIdForRecordType(containerType), storagePartPk)
				);
				return this.offsetIndex.remove(catalogVersion, storagePartPk, containerType);
			}
			return true;
		}
		return false;
	}

	@Override
	public <T extends StoragePart> boolean containsStoragePart(long catalogVersion, long primaryKey, @Nonnull Class<T> containerType) {
		return this.offsetIndex.contains(catalogVersion, primaryKey, containerType) ||
			(!this.removedStoragePartKeys.contains(new RecordKey(this.offsetIndex.getIdForRecordType(containerType), primaryKey))
				&& this.delegate.containsStoragePart(catalogVersion, primaryKey, containerType));
	}

	@Nonnull
	@Override
	public <T extends StoragePart> Stream<T> getEntryStream(@Nonnull Class<T> containerType) {
		final byte recType = this.offsetIndex.getIdForRecordType(containerType);
		final Set<Long> returnedPks = new HashSet<>(64);
		// this is going to be slow, but it's not used in production scenarios
		return Stream.concat(
			this.offsetIndex
				.getEntries()
				.stream()
				.filter(it -> it.getKey().recordType() == recType)
				.peek(it -> returnedPks.add(it.getKey().primaryKey()))
				.map(it -> this.offsetIndex.get(it.getValue(), containerType))
				.filter(Objects::nonNull),
			this.delegate.getEntryStream(containerType)
				.filter(it -> it.getStoragePartPK() != null)
				.filter(it -> !this.removedStoragePartKeys.contains(new RecordKey(recType, it.getStoragePartPK())))
				.filter(it -> !returnedPks.contains(it.getStoragePartPK()))
		);
	}

	@Override
	public int countStorageParts(long catalogVersion) {
		// this is going to be slow, but it's not used in production scenarios
		return this.offsetIndex.count(catalogVersion) + this.delegate.countStorageParts(catalogVersion) -
			this.removedStoragePartKeys.size();
	}

	@Override
	public <T extends StoragePart> int countStorageParts(long catalogVersion, @Nonnull Class<T> containerType) {
		final byte recType = this.offsetIndex.getIdForRecordType(containerType);
		// this is slow, because it walks the keys the transaction has touched. A session asking for the size of an
		// entity collection it is changing ends up here
		int count = this.offsetIndex.count(catalogVersion, containerType) +
			this.delegate.countStorageParts(catalogVersion, containerType);
		for (final RecordKey removedKey : this.removedStoragePartKeys) {
			if (removedKey.recordType() == recType) {
				count--;
			}
		}
		for (final RecordKey writtenKey : this.writtenStoragePartKeys) {
			// a part that only replaces the one in the delegate has been counted in both layers
			if (
				writtenKey.recordType() == recType &&
					this.delegate.containsStoragePart(catalogVersion, writtenKey.primaryKey(), containerType)
			) {
				count--;
			}
		}
		return count;
	}

	@Nonnull
	@Override
	public KeyCompressor getReadOnlyKeyCompressor() {
		if (this.readOnlyKeyCompressor == null) {
			this.readOnlyKeyCompressor = new AggregatedKeyCompressor(
				this.offsetIndex.getReadOnlyKeyCompressor(),
				this.delegate.getReadOnlyKeyCompressor()
			);
		}
		return this.readOnlyKeyCompressor;
	}

	@Nonnull
	@Override
	public KeyCompressorSnapshot getKeyCompressorSnapshot() {
		// matches the contract of `createTransactionalService` (line 158): a transactional service exists to be
		// written into, not snapshotted from. Snapshotting a per-transaction layer would aggregate the layer's
		// keys with the delegate's keys without a single read-lock guarantee and is therefore intentionally
		// unsupported. If a use-case ever needs this, decide the semantics first (atomic over delegate only?
		// best-effort union?) and implement explicitly.
		throw new UnsupportedOperationException(
			"Cannot snapshot a transactional persistence service — snapshot the underlying trunk delegate instead."
		);
	}

	@Override
	public long getVersion() {
		return this.delegate.getVersion() + 1;
	}

	@Nonnull
	@Override
	public PersistentStorageDescriptor flush(long catalogVersion) {
		return this.offsetIndex.flush(catalogVersion);
	}

	@Nonnull
	@Override
	public PersistentStorageDescriptor copySnapshotTo(
		long catalogVersion,
		@Nonnull OutputStream outputStream,
		@Nullable IntConsumer progressUpdater,
		@Nullable StoragePart... updatedStorageParts
	) {
		throw new UnsupportedOperationException(
			"Transactional storage part persistence service cannot copy snapshot to a new file!"
		);
	}

	@Override
	public boolean isNew() {
		return this.delegate.isNew();
	}

	@Override
	public void purgeHistoryOlderThan(long lastKnownMinimalActiveVersion) {
		// do nothing, transactional storage has always single reader
	}

	@Override
	public void forgetVolatileData() {
		this.offsetIndex.forgetVolatileData();
	}

	@Override
	public boolean isClosed() {
		return !this.offsetIndex.isOperative() || this.delegate.isClosed();
	}

	@Override
	public void close() {
		// when this service is closed the file is deleted
		this.offsetIndex.close();
		try {
			if (this.targetFile.toFile().exists()) {
				Files.delete(this.targetFile);
			}
		} catch (IOException e) {
			throw new IllegalStateException("Cannot delete temporary file (or its parent directory if empty): " + this.targetFile, e);
		}

		FileUtils.deleteFolderIfEmpty(this.targetFile.getParent());
	}

	@Override
	public String toString() {
		return "TransactionalStoragePartPersistenceService: `" + this.targetFile + '`';
	}
}
