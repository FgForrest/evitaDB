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

import com.carrotsearch.hppc.LongSet;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.util.Pool;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.core.executor.DelayedAsyncTask;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.metric.event.storage.DataFileCompactEvent;
import io.evitadb.core.metric.event.storage.FileType;
import io.evitadb.core.metric.event.transaction.WalCacheSizeChangedEvent;
import io.evitadb.core.metric.event.transaction.WalRotationEvent;
import io.evitadb.core.metric.event.transaction.WalStatisticsEvent;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.spi.store.catalog.wal.model.CatalogTransactionChanges;
import io.evitadb.spi.store.catalog.wal.model.EntityCollectionChanges;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.engine.exception.WriteAheadLogCorruptedException.WalKind;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.settings.StorageSettings;
import io.evitadb.store.wal.supplier.MutationSupplier;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * CatalogWriteAheadLog is a class for managing a Write-Ahead Log (WAL) file for a catalog.
 * It allows appending transaction mutations to the WAL file. The class also provides a method to check and truncate
 * incomplete WAL files at the time it's created.
 *
 * The WAL file is used for durability, ensuring that changes made to the catalog are durable
 * and can be recovered in the case of crashes or failures.
 *
 * The class is not thread-safe and should be used from a single thread.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@Slf4j
@NotThreadSafe
public class CatalogWriteAheadLog extends AbstractMutationLog<CatalogBoundMutation> {
	/**
	 * The name of the catalog.
	 */
	private final String catalogName;
	/**
	 * Advances the history horizon of the catalog - trims the bootstrap file and reclaims the data files that fall
	 * below the given catalog version. WAL retention is one of two independent drivers of that seam (the other being
	 * the `timeTravelSizeLimitBytes` guard), which is why the log only reports the floor it needs and leaves clamping,
	 * ordering and idempotency to the seam itself.
	 *
	 * `null` only for a WAL opened through the internal-use constructor, which is never wired into a live catalog
	 * and is therefore never expected to rotate a file out - see {@link #updateFirstVersionKept(long)}.
	 */
	@Nullable
	protected final LongConsumer historyHorizonAdvancer;

	/**
	 * Creates a new instance of CatalogTransactionChanges based on the given parameters.
	 *
	 * @param txMutation           the transaction mutation.
	 * @param catalogSchemaChanges the number of catalog schema changes.
	 * @param aggregations         the map of entity collection changes.
	 * @return a new instance of CatalogTransactionChanges.
	 */
	@Nonnull
	private static CatalogTransactionChanges createTransactionChanges(
		@Nonnull TransactionMutation txMutation,
		int catalogSchemaChanges,
		@Nonnull Map<String, EntityCollectionChangesTriple> aggregations
	) {
		return new CatalogTransactionChanges(
			txMutation.getVersion(),
			txMutation.getCommitTimestamp(),
			catalogSchemaChanges,
			txMutation.getMutationCount(),
			txMutation.getWalSizeInBytes(),
			aggregations
				.entrySet()
				.stream()
				.map(
					it -> new EntityCollectionChanges(
						it.getKey(),
						it.getValue().getSchemaChanges(),
						it.getValue().getUpserted(),
						it.getValue().getRemoved()
					)
				)
				.sorted(Comparator.comparing(EntityCollectionChanges::entityName))
				.toArray(EntityCollectionChanges[]::new)
		);
	}

	/**
	 * Creates a new CatalogWriteAheadLog by opening an existing WAL file.
	 * Initializes the WAL from a previous state, restoring the cumulative checksum and continuing
	 * from the last processed version.
	 *
	 * @param catalogVersion         the last processed catalog version number
	 * @param catalogName            the name of the catalog, or null for system catalog
	 * @param logFileRecordReference reference to the WAL file including its cumulative checksum
	 * @param storageFolder          the directory where WAL files are stored
	 * @param kryoPool               pool of Kryo instances for serialization
	 * @param storageSettings        storage configuration including checksum and compression factories
	 * @param scheduler              scheduler for background tasks
	 * @param historyHorizonAdvancer callback advancing the catalog history horizon once WAL files are purged
	 */
	public CatalogWriteAheadLog(
		long catalogVersion,
		@Nullable String catalogName,
		@Nonnull LogFileRecordReference logFileRecordReference,
		@Nonnull Path storageFolder,
		@Nonnull Pool<Kryo> kryoPool,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler,
		@Nonnull LongConsumer historyHorizonAdvancer
	) {
		super(
			catalogVersion,
			logFileRecordReference,
			storageFolder,
			kryoPool,
			storageSettings,
			scheduler,
			WalKind.CATALOG
		);
		this.catalogName = catalogName;
		this.historyHorizonAdvancer = historyHorizonAdvancer;
	}

	/**
	 * Creates a new CatalogWriteAheadLog for internal use only.
	 * This constructor creates a WAL without a history horizon advancer, for read-only scenarios (testing or
	 * post-mortem analysis of an existing WAL) that never append to it and therefore never rotate a file out of it.
	 * {@link #updateFirstVersionKept(long)} throws if that assumption is ever violated.
	 *
	 * @param catalogVersion         the last processed catalog version number
	 * @param catalogName            the name of the catalog, or null for system catalog
	 * @param logFileRecordReference reference to the WAL file including its cumulative checksum
	 * @param storageFolder          the directory where WAL files are stored
	 * @param kryoPool               pool of Kryo instances for serialization
	 * @param storageSettings        storage configuration including checksum and compression factories
	 * @param scheduler              scheduler for background tasks
	 */
	public CatalogWriteAheadLog(
		long catalogVersion,
		@Nullable String catalogName,
		@Nonnull LogFileRecordReference logFileRecordReference,
		@Nonnull Path storageFolder,
		@Nonnull Pool<Kryo> kryoPool,
		@Nonnull StorageSettings storageSettings,
		@Nonnull Scheduler scheduler
	) {
		super(
			catalogVersion,
			logFileRecordReference,
			storageFolder,
			kryoPool,
			storageSettings,
			scheduler,
			WalKind.CATALOG
		);
		this.catalogName = catalogName;
		this.historyHorizonAdvancer = null;
	}

	@Override
	@Nonnull
	public List<WriteAheadLogVersionDescriptor> getWriteAheadLogVersionDescriptor(
		@Nonnull LongSet lookedUpVersions,
		@Nonnull MaterializedVersionBlock materializedVersionBlock
	) {
		try (
			final MutationSupplier<?> supplier = createSupplier(
				// version descriptors are a greedy scan over a block this class resolved itself
				materializedVersionBlock.startVersion(), null, VersionSource.INTERNAL
			)
		) {
			TransactionMutation txMutation = (TransactionMutation) supplier.get();
			if (txMutation == null) {
				return Collections.emptyList();
			} else {
				final Map<String, EntityCollectionChangesTriple> aggregations = CollectionUtils.createHashMap(16);
				int catalogSchemaChanges = 0;
				int mutationsRead = 0;
				final List<WriteAheadLogVersionDescriptor> result = new LinkedList<>();
				while (true) {
					if (txMutation.getVersion() == materializedVersionBlock.endVersion() &&
						mutationsRead == txMutation.getMutationCount()) {
						supplier.finishCurrentTransaction();
						break;
					}
					final Mutation nextMutation = supplier.get();
					if (nextMutation == null) {
						break;
					}
					mutationsRead++;
					if (nextMutation instanceof TransactionMutation anotherTxMutation) {
						if (lookedUpVersions.contains(txMutation.getVersion())) {
							result.add(
								new WriteAheadLogVersionDescriptor(
									txMutation.getVersion(),
									txMutation.getTransactionId(),
									materializedVersionBlock.introducedAt(),
									createTransactionChanges(txMutation, catalogSchemaChanges, aggregations),
									materializedVersionBlock.startVersion() == txMutation.getVersion()
								)
							);
						}
						txMutation = anotherTxMutation;
						aggregations.clear();
						catalogSchemaChanges = 0;
						mutationsRead = 0;
						// materialized block was completely processed
						if (anotherTxMutation.getVersion() > materializedVersionBlock.endVersion()) {
							return result;
						}
					} else if (lookedUpVersions.contains(txMutation.getVersion())) {
						if (nextMutation instanceof ModifyEntitySchemaMutation schemaMutation) {
							aggregations
								.computeIfAbsent(schemaMutation.getName(), s -> new EntityCollectionChangesTriple())
								.recordSchemaChange();
						} else if (nextMutation instanceof LocalCatalogSchemaMutation) {
							catalogSchemaChanges++;
						} else if (nextMutation instanceof EntityUpsertMutation entityMutation) {
							aggregations
								.computeIfAbsent(entityMutation.getEntityType(), s -> new EntityCollectionChangesTriple())
								.recordUpsert();
						} else if (nextMutation instanceof EntityRemoveMutation entityMutation) {
							aggregations
								.computeIfAbsent(entityMutation.getEntityType(), s -> new EntityCollectionChangesTriple())
								.recordRemoval();
						} else {
							throw new InvalidMutationException(
								"Unexpected mutation type: " + nextMutation.getClass().getName(),
								"Unexpected mutation type."
							);
						}
					}
				}

				// if we reach here, we have to process also the last transaction
				if (lookedUpVersions.contains(txMutation.getVersion())) {
					result.add(
						new WriteAheadLogVersionDescriptor(
							txMutation.getVersion(),
							txMutation.getTransactionId(),
							materializedVersionBlock.introducedAt(),
							createTransactionChanges(txMutation, catalogSchemaChanges, aggregations),
							materializedVersionBlock.startVersion() == txMutation.getVersion()
						)
					);
				}

				// return collected transactions
				return result;
			}
		}
	}

	@Override
	protected void updateFirstVersionKept(long firstVersionToBeKept) {
		if (this.historyHorizonAdvancer == null) {
			// this WAL was opened through the internal-use constructor precisely because it is never wired into a
			// live catalog - a file rotating out of it means it is being appended to like a live one, which is a
			// misuse of that constructor. A no-op here would silently reintroduce the retention leak this seam
			// exists to close, so it fails loudly instead.
			throw new GenericEvitaInternalError(
				"WAL file rotated out on a `" + CatalogWriteAheadLog.class.getSimpleName() + "` opened without a " +
					"history horizon advancer - this constructor variant must never be used for a WAL that appends " +
					"and rotates."
			);
		}
		// WAL retention is only one of the floors the history horizon obeys - the seam clamps the request by the
		// active-reader floor, trims the bootstrap file and reclaims the unreachable data files in one serialized step
		this.historyHorizonAdvancer.accept(firstVersionToBeKept);
	}

	@Override
	protected @Nonnull DelayedAsyncTask createDelayedAsyncTask(
		@Nonnull String name,
		@Nonnull Scheduler scheduler,
		@Nonnull LongSupplier lambda,
		long intervalInMillis
	) {
		return new DelayedAsyncTask(
			this.catalogName,
			name,
			scheduler,
			lambda,
			intervalInMillis, TimeUnit.MILLISECONDS
		);
	}

	@Nonnull
	@Override
	protected DataFileCompactEvent createDataFileCompactEvent() {
		return new DataFileCompactEvent(
			this.catalogName,
			FileType.WAL,
			FileType.WAL.name()
		);
	}

	@Override
	protected void emitWalStatisticsEvent(@Nonnull OffsetDateTime commitTimestamp) {
		new WalStatisticsEvent(this.catalogName, commitTimestamp).commit();
	}

	@Nonnull
	@Override
	protected WalRotationEvent createWalRotationEvent() {
		return new WalRotationEvent(this.catalogName);
	}

	@Override
	protected void emitCacheSizeEvent(int cacheSize) {
		// emit the event
		new WalCacheSizeChangedEvent(
			this.catalogName,
			cacheSize
		).commit();
	}

	/**
	 * Represents a triplet of recorded changes in an entity collection.
	 */
	@Getter
	private static class EntityCollectionChangesTriple {
		/**
		 * The number of schema mutations.
		 */
		private int schemaChanges;
		/**
		 * The number of upserted entities.
		 */
		private int upserted;
		/**
		 * The number of removed entities.
		 */
		private int removed;

		/**
		 * Increments the count of upserted entities in the entity collection changes.
		 */
		public void recordUpsert() {
			this.upserted++;
		}

		/**
		 * Records the removal of an entity in the entity collection changes.
		 */
		public void recordRemoval() {
			this.removed++;
		}

		/**
		 * Increments the count of schema changes in the entity collection changes.
		 */
		public void recordSchemaChange() {
			this.schemaChanges++;
		}

	}

}
