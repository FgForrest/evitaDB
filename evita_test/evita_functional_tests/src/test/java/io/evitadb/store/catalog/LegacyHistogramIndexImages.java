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

import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.EntityIndexStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramIndexStorageKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.HistogramIndexStoragePart;
import io.evitadb.store.catalog.model.CatalogBootstrap;
import io.evitadb.store.index.serializer.HistogramIndexStoragePartSerializer;
import io.evitadb.store.kryo.ObservableOutputKeeper;
import io.evitadb.store.kryo.VersionedKryo;
import io.evitadb.store.kryo.VersionedKryoKeyInputs;
import io.evitadb.store.model.header.CollectionFileReference;
import io.evitadb.store.model.header.EntityCollectionFileHeader;
import io.evitadb.store.model.reference.LogFileRecordReference;
import io.evitadb.store.offsetIndex.OffsetIndexDescriptor;
import io.evitadb.store.offsetIndex.io.CatalogOffHeapMemoryManager;
import io.evitadb.store.offsetIndex.model.OffsetIndexRecordTypeRegistry;
import io.evitadb.store.settings.StorageSettings;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static io.evitadb.store.catalog.OfflineCatalogImages.appendBootstrapRecord;
import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.store.catalog.OfflineCatalogImages.withOfflineCatalog;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Installs a released histogram root and its pages in a protocol-6 catalog image. */
public final class LegacyHistogramIndexImages {
	private static final int LEGACY_PROTOCOL = 6;
	private static final long LEGACY_HISTOGRAM_UID = 5083172946028471653L;

	/** The fixture only exposes static operations. */
	private LegacyHistogramIndexImages() {
	}

	/** Publishes a histogram and its manifest entry into the named collection with the engine stopped. */
	public static void writeProtocolSixHistogram(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull String catalogName,
		@Nonnull String entityType,
		@Nonnull HistogramIndexStoragePart root,
		@Nonnull List<? extends StoragePart> pages
	) {
		final int catalogFile = lastBootstrap(configuration, catalogName).catalogFileIndex();
		final CatalogBootstrap bootstrap = withOfflineCatalog(configuration, catalogName, service -> {
			final long version = service.getLastCatalogVersion();
			final CatalogOffsetIndexStoragePartPersistenceService catalogParts =
				service.getStoragePartPersistenceService(version);
			final CatalogHeader<LogFileRecordReference, CollectionFileReference> header =
				catalogParts.getCatalogHeader(version);
			final CollectionFileReference reference =
				Objects.requireNonNull(header.collectionFileIndex().get(entityType));
			final EntityCollectionFileHeader collectionHeader = EntityCollectionHeaderReconciler.reconcile(
				catalogName, reference,
				catalogParts.getStoragePart(version, reference.entityTypePrimaryKey(), EntityCollectionFileHeader.class)
			);
			final CollectionFileReference replacement = writeCollection(
				configuration, catalogName, service.getCatalogStoragePath(), collectionHeader, catalogParts,
				version, reference, root, pages
			);
			final Map<String, CollectionFileReference> references = new HashMap<>(header.collectionFileIndex());
			references.put(entityType, replacement);
			catalogParts.writeCatalogHeader(
				LEGACY_PROTOCOL, version, service.getCatalogStoragePath(), header.walFileReference(), references,
				header.catalogId(), header.catalogName(), header.catalogState(), header.lastEntityCollectionPrimaryKey()
			);
			return new CatalogBootstrap(
				LEGACY_PROTOCOL, version, catalogFile, OffsetDateTime.now(), catalogParts.flush(version).fileLocation()
			);
		});
		appendBootstrapRecord(configuration, catalogName, bootstrap);
	}

	/** Writes the historical root and its pages, then returns the updated collection reference for publication. */
	@Nonnull
	private static CollectionFileReference writeCollection(
		@Nonnull EvitaConfiguration configuration,
		@Nonnull String catalogName,
		@Nonnull Path catalogStoragePath,
		@Nonnull EntityCollectionFileHeader collectionHeader,
		@Nonnull CatalogOffsetIndexStoragePartPersistenceService catalogParts,
		long version,
		@Nonnull CollectionFileReference reference,
		@Nonnull HistogramIndexStoragePart root,
		@Nonnull List<? extends StoragePart> pages
	) {
		final StorageSettings settings = new StorageSettings(configuration.storage(), configuration.transaction());
		final Scheduler scheduler = new Scheduler(new ScheduledThreadPoolExecutor(1));
		try (
			CatalogOffHeapMemoryManager offHeap = new CatalogOffHeapMemoryManager(
				catalogName, settings.transactionMemoryBufferLimitSizeBytes(), settings.transactionMemoryRegionCount(),
				settings
			);
			ObservableOutputKeeper outputKeeper = new ObservableOutputKeeper(
				catalogName, settings.lockTimeoutSeconds(), settings.waitOnCloseSeconds(), scheduler
			);
			DefaultEntityCollectionPersistenceService collection = new DefaultEntityCollectionPersistenceService(
				version, catalogName, catalogStoragePath, collectionHeader, settings, offHeap, outputKeeper,
				new OffsetIndexRecordTypeRegistry(), null
			) {
				@Override
				@Nonnull
				public Function<VersionedKryoKeyInputs, VersionedKryo> createTypeKryoInstance() {
					final Function<VersionedKryoKeyInputs, VersionedKryo> production = super.createTypeKryoInstance();
					return inputs -> legacyHistogramKryo(production.apply(inputs), inputs);
				}
			}
		) {
			final OffsetIndexStoragePartPersistenceService parts = collection.getStoragePartPersistenceService();
			final int indexPk = root.getEntityIndexPrimaryKey();
			final EntityIndexStoragePart manifest = Objects.requireNonNull(
				parts.getStoragePart(version, indexPk, EntityIndexStoragePart.class)
			);
			final HistogramIndexStorageKey key =
				new HistogramIndexStorageKey(manifest.getEntityIndexKey(), root.getHistogramName(), root.getLocale());
			parts.putStoragePart(version, new EntityIndexStoragePart(
				indexPk, manifest.getVersion(), manifest.getEntityIndexKey(), manifest.getAttributeIndexes(),
				manifest.getPriceIndexes(), manifest.isHierarchyIndex(), manifest.getFacetIndexes(), Set.of(key),
				manifest.getFulltextIndexes()
			));
			for (final StoragePart page : pages) {
				parts.putStoragePart(version, page);
			}
			parts.putStoragePart(version, root);
			final OffsetIndexDescriptor descriptor = collection.flush(
				version, new NoChangeHeaderInfoSupplier(collection.getEntityCollectionHeader())
			);
			catalogParts.putStoragePart(version, collection.getEntityCollectionHeader());
			return new CollectionFileReference(
				collectionHeader.entityType(), reference.entityTypePrimaryKey(), reference.fileIndex(),
				descriptor.fileLocation()
			);
		} finally {
			scheduler.shutdownNow();
			try {
				assertTrue(scheduler.awaitTermination(30, TimeUnit.SECONDS), "The offline scheduler must stop.");
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError("Interrupted while closing the offline scheduler.", ex);
			}
		}
	}

	/** Retains the production readers and writes the unchanged histogram payload under its released 2026.2 UID. */
	@Nonnull
	private static VersionedKryo legacyHistogramKryo(
		@Nonnull VersionedKryo kryo, @Nonnull VersionedKryoKeyInputs inputs
	) {
		final Serializer<HistogramIndexStoragePart> reader = kryo.getSerializer(HistogramIndexStoragePart.class);
		final Serializer<HistogramIndexStoragePart> writer = new HistogramIndexStoragePartSerializer(
			inputs.keyCompressor()
		);
		kryo.register(HistogramIndexStoragePart.class, new Serializer<HistogramIndexStoragePart>() {
			@Override
			public void write(Kryo target, Output output, HistogramIndexStoragePart part) {
				output.writeLong(LEGACY_HISTOGRAM_UID);
				writer.write(target, output, part);
			}

			@Override
			public HistogramIndexStoragePart read(
				Kryo target, Input input, Class<? extends HistogramIndexStoragePart> type
			) {
				return reader.read(target, input, type);
			}
		}, kryo.getRegistration(HistogramIndexStoragePart.class).getId());
		return kryo;
	}
}
