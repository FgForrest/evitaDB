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

package io.evitadb.index.component.loader;

import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.dataType.BigDecimalNumberRange;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.attribute.ChainIndex;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.attribute.FilterIndexView;
import io.evitadb.index.attribute.OwnerSortIndex;
import io.evitadb.index.attribute.OwnerUniqueIndex;
import io.evitadb.index.attribute.SortIndex;
import io.evitadb.index.attribute.SortIndexView;
import io.evitadb.index.attribute.UniqueIndex;
import io.evitadb.index.invertedIndex.InvertedIndex;
import io.evitadb.index.invertedIndex.ValueIdAllocator;
import io.evitadb.index.invertedIndex.ValueToRecord;
import io.evitadb.index.range.RangeIndex;
import io.evitadb.index.range.TransactionalRangePoint;
import io.evitadb.spi.store.catalog.persistence.StoragePartPersistenceService;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.*;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexStoragePart.AttributeIndexType;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.LeafStreamKey.StreamKind;
import io.evitadb.utils.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static io.evitadb.utils.Assert.isPremiseValid;

/**
 * Reloads the four flat per-attribute maps owned by `AttributeIndex` (UNIQUE / FILTER / SORT /
 * CHAIN) from persistent storage in a single pass — all four maps are driven by the same
 * `EntityIndexStoragePart.getAttributeIndexes()` set.
 *
 * The CARDINALITY type — also stored under the same `AttributeIndexStorageKey` namespace — is
 * intentionally **not** handled here; it lives in {@link AttributeCardinalityIndexMapLoader} so
 * that subclasses without cardinality (`GlobalEntityIndex`, `ReducedEntityIndex`) need not
 * declare an empty cardinality bundle.
 */
public final class AttributeIndexLoader implements ComponentLoader {

	/**
	 * Rehydrates all four per-attribute maps in two ordered passes over the same
	 * `manifest.getAttributeIndexes()` set, returning them in a
	 * {@link LoadedComponentBundle.AttributeIndexes} bundle alongside the shared value/range trees
	 * that back the owner/view split.
	 *
	 * Order matters because SORT and UNIQUE detect "view mode" by the presence of a FILTER part
	 * under the same key:
	 *
	 * - A preliminary count pass pre-sizes each target map to avoid rehash churn.
	 * - FIRST pass — restore every FILTER part: build the owned shared value→`ValueToRecord`
	 *   tree (plus shared range) and wrap it in a {@link FilterIndexView}. This must complete
	 *   before the second pass so SORT/UNIQUE can find the shared tree and view for their key.
	 * - SECOND pass — restore UNIQUE (folded VIEW when a FILTER part exists for the key,
	 *   otherwise standalone {@link OwnerUniqueIndex}), SORT (view mode vs. standalone) and CHAIN.
	 *
	 * CARDINALITY parts share the same key namespace but are skipped here — see the class JavaDoc.
	 *
	 * @param context immutable per-call bundle of fetch dependencies
	 * @return the populated {@link LoadedComponentBundle.AttributeIndexes} bundle
	 */
	@Override
	@Nonnull
	public LoadedComponentBundle load(@Nonnull LoadContext context) {
		final EntityIndexStoragePart manifest = context.entityIndexStoragePart();
		// pre-size each map by counting per-type entries — two-pass to avoid resize overhead. UNIQUE is a standalone
		// structure (keyed by createUniqueAttributeKey): folding global-unique into the per-locale filter tree is
		// semantically impossible.
		int uniqueCount = 0;
		int filterCount = 0;
		int sortCount = 0;
		int chainCount = 0;
		for (final AttributeIndexStorageKey key : manifest.getAttributeIndexes()) {
			switch (key.indexType()) {
				case UNIQUE -> uniqueCount++;
				case FILTER -> filterCount++;
				case SORT -> sortCount++;
				case CHAIN -> chainCount++;
				case CARDINALITY -> {
					// handled by AttributeCardinalityIndexMapLoader
				}
				default -> throw new GenericEvitaInternalError(
					"Unknown attribute index type: " + key.indexType()
				);
			}
		}

		final Map<AttributeIndexKey, UniqueIndex> uniqueIndexes = CollectionUtils.createHashMap(uniqueCount);
		final Map<AttributeIndexKey, FilterIndex> filterIndexes = CollectionUtils.createHashMap(filterCount);
		final Map<AttributeIndexKey, UniqueIndex> uniqueViewIndexes = CollectionUtils.createHashMap(uniqueCount);
		final Map<AttributeIndexKey, SortIndex> sortIndexes = CollectionUtils.createHashMap(sortCount);
		final Map<AttributeIndexKey, ChainIndex> chainIndexes = CollectionUtils.createHashMap(chainCount);
		final Map<AttributeIndexKey, InvertedIndex> sharedValueIndexes = CollectionUtils.createHashMap(filterCount);
		final Map<AttributeIndexKey, RangeIndex> sharedRangeIndexes = CollectionUtils.createHashMap(filterCount);

		final StoragePartPersistenceService<?> service = context.storagePartService();
		final int entityIndexId = context.entityIndexId();
		final long catalogVersion = context.catalogVersion();

		// FIRST pass: build the shared trees + filter views from FILTER parts (so SORT can discover view mode)
		for (final AttributeIndexStorageKey key : manifest.getAttributeIndexes()) {
			if (key.indexType() == AttributeIndexType.FILTER) {
				fetchFilter(
					catalogVersion, entityIndexId, service, filterIndexes,
					sharedValueIndexes, sharedRangeIndexes, key, context
				);
			}
		}
		// SECOND pass: UNIQUE (owner standalone, or folded VIEW when a FILTER part exists for the key) + SORT (view mode
		// when a FILTER part exists for the key) + CHAIN
		for (final AttributeIndexStorageKey key : manifest.getAttributeIndexes()) {
			switch (key.indexType()) {
				case UNIQUE -> fetchUnique(
					catalogVersion, entityIndexId, context.entitySchema(), service,
					uniqueIndexes, uniqueViewIndexes, filterIndexes, sharedValueIndexes, key, context
				);
				case FILTER, CARDINALITY -> {
					// FILTER handled above; CARDINALITY handled by AttributeCardinalityIndexMapLoader
				}
				case SORT -> fetchSort(catalogVersion, entityIndexId, service, sortIndexes, sharedValueIndexes, key, context);
				case CHAIN -> fetchChain(catalogVersion, entityIndexId, service, chainIndexes, key, context);
				default -> throw new GenericEvitaInternalError(
					"Unknown attribute index type: " + key.indexType()
				);
			}
		}

		return new LoadedComponentBundle.AttributeIndexes(
			uniqueIndexes, filterIndexes, uniqueViewIndexes, sortIndexes, chainIndexes, sharedValueIndexes, sharedRangeIndexes
		);
	}

	/**
	 * Restores a single UNIQUE part and routes it to the right target map. When a shared FILTER
	 * tree already exists under the same key (foldable unique — its unique key equals its filter
	 * key), a view-mode {@link UniqueIndex} is built over the first-pass filter view and pushed
	 * into `uniqueViewIndexes`; any persisted value map / record bitmap is ignored (self-healing
	 * to a slim part on reflush). Otherwise a standalone {@link OwnerUniqueIndex} is restored into
	 * `uniqueIndexes` in one of two shapes: PAGED, where the value tree's leaf pages are read in
	 * ascending key order and reassembled boundary-stable via {@link OwnerUniqueIndex#fromPersistedPages},
	 * or SINGLE, restored from the full inline part. A standalone index keys its values at the scale
	 * {@link #resolveUniqueIndexedDecimalPlaces} reads from the schema.
	 *
	 * @param entitySchema      schema of the entity type, whose name is passed to the rebuilt index
	 * @param uniqueIndexes     owner (standalone) target map, populated for non-foldable keys
	 * @param uniqueViewIndexes folded-view target map, populated for foldable keys
	 * @param filterIndexes     first-pass filter views, source of the wrapped view for foldable keys
	 * @param sharedValueIndexes first-pass shared trees, probed to detect the foldable case
	 * @param key               manifest key identifying the UNIQUE part to fetch
	 * @param context           the load context carrying the owner's resolver
	 */
	private static void fetchUnique(
		long catalogVersion,
		int entityIndexId,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull StoragePartPersistenceService<?> service,
		@Nonnull Map<AttributeIndexKey, UniqueIndex> uniqueIndexes,
		@Nonnull Map<AttributeIndexKey, UniqueIndex> uniqueViewIndexes,
		@Nonnull Map<AttributeIndexKey, FilterIndex> filterIndexes,
		@Nonnull Map<AttributeIndexKey, InvertedIndex> sharedValueIndexes,
		@Nonnull AttributeIndexStorageKey key,
		@Nonnull LoadContext context
	) {
		final long primaryKey = AttributeIndexStoragePart.computeUniquePartId(
			entityIndexId, AttributeIndexType.UNIQUE, key.attribute(), service.getReadOnlyKeyCompressor()
		);
		final UniqueIndexStoragePart part = service.getStoragePart(
			catalogVersion, primaryKey, UniqueIndexStoragePart.class
		);
		isPremiseValid(
			part != null,
			"Unique index with id " + entityIndexId + " with key " + key.attribute() +
				" was not found in persistent storage!"
		);
		final AttributeIndexKey attributeIndexKey = part.getAttributeIndexKey();
		final String entityType = entitySchema.getName();
		// structural view detection: a FILTER (shared) tree under the SAME key means this is a FOLDABLE unique attribute
		// (its unique key equals its filter key). Build a VIEW and ignore any persisted value map / record-id bitmap —
		// a slim part carries none, and a legacy full part is intentionally discarded (self-healing to slim on reflush).
		if (sharedValueIndexes.containsKey(attributeIndexKey)) {
			uniqueViewIndexes.put(
				attributeIndexKey,
				UniqueIndex.createView(
					entityType, attributeIndexKey, part.getType(),
					// the FIRST pass already built every FILTER view, so the shared filter view for this key is present
					filterIndexes.get(attributeIndexKey)
				)
			);
		} else if (part.isPaged()) {
			// OWNER, PAGED: standalone unique index whose value tree was persisted as individual leaf pages. Resolve the
			// stream id from the sub-index identity (registered at the first PAGED write) and read every listed leaf page
			// in ascending key order, then reassemble boundary-stable so the first post-restart commit rewrites only
			// genuinely-changed leaves.
			final int streamId = service.getReadOnlyKeyCompressor().getId(
				new LeafStreamKey(entityIndexId, new AttributeKeyWithIndexType(attributeIndexKey, AttributeIndexType.UNIQUE))
			);
			final int[] orderedPageSequences = part.getLeafPageSequences();
			final Serializable[][] perPageValues = new Serializable[orderedPageSequences.length][];
			final int[][] perPageRecordIds = new int[orderedPageSequences.length][];
			for (int i = 0; i < orderedPageSequences.length; i++) {
				final int pageSequence = orderedPageSequences[i];
				final UniqueIndexLeafPagePart leafPage = service.getStoragePart(
					catalogVersion, AbstractLeafPagePart.computeUniquePartId(streamId, pageSequence),
					UniqueIndexLeafPagePart.class
				);
				isPremiseValid(
					leafPage != null,
					"Unique index leaf page " + pageSequence + " (stream " + streamId + ") for key " + key.attribute() +
						" was not found in persistent storage!"
				);
				perPageValues[i] = leafPage.getValues();
				perPageRecordIds[i] = leafPage.getRecordIds();
			}
			uniqueIndexes.put(
				attributeIndexKey,
				OwnerUniqueIndex.fromPersistedPages(
					entityType, attributeIndexKey, part.getType(),
					resolveUniqueIndexedDecimalPlaces(entitySchema, attributeIndexKey, part.getType()),
					orderedPageSequences, perPageValues, perPageRecordIds, part.getHighWaterPageSequence(),
					uniqueKeyNormalizer(context, entitySchema, attributeIndexKey, part)
				)
			);
		} else {
			// OWNER, SINGLE: standalone (global-unique-localized) unique index restored from its full inline part
			uniqueIndexes.put(
				attributeIndexKey,
				new OwnerUniqueIndex(
					entityType,
					attributeIndexKey,
					part.getType(),
					resolveUniqueIndexedDecimalPlaces(entitySchema, attributeIndexKey, part.getType()),
					Objects.requireNonNull(
						part.getValues(),
						"Owner unique part must carry the inline value column!"
					),
					Objects.requireNonNull(
						part.getRecordIds(),
						"Owner unique part must carry the inline payload column!"
					),
					uniqueKeyNormalizer(context, entitySchema, attributeIndexKey, part)
				)
			);
		}
	}

	/**
	 * Binds the key function a standalone unique index restores its persisted values with: the owner-resolved
	 * function for a String, the type-level function at the attribute's scale otherwise.
	 *
	 * @param context           the load context carrying the owner's resolver
	 * @param entitySchema      schema of the entity type the index belongs to
	 * @param attributeIndexKey the key of the restored unique index
	 * @param part              the restored unique part
	 * @return the raw-input key function of the index
	 */
	@Nonnull
	private static Function<Object, Serializable> uniqueKeyNormalizer(
		@Nonnull LoadContext context,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull AttributeIndexKey attributeIndexKey,
		@Nonnull UniqueIndexStoragePart part
	) {
		final Class<?> type = part.getType();
		return context.resolveKeyNormalizer(
			attributeIndexKey, type.isArray() ? type.getComponentType() : type,
			resolveUniqueIndexedDecimalPlaces(entitySchema, attributeIndexKey, type)
		);
	}

	/**
	 * Resolves the scale a standalone unique index of `attributeIndexKey` keys its values at: the
	 * `indexedDecimalPlaces` of the attribute schema.
	 *
	 * A unique part persists no scale of its own - unlike a filter part, which freezes it - because its values are
	 * written as `BigDecimal`s at that very scale (see `UniqueIndexBPlusTreeSupport#toDeclaredValue`), so re-keying them
	 * at the schema's scale on load reproduces the keys they were written from. Only `BigDecimal` and
	 * `BigDecimalNumberRange` read the scale at all, so every other type answers `0` without consulting the schema.
	 * The key's reference name says where the attribute is declared: `null` for an entity attribute, the reference
	 * otherwise (see `AttributeIndex#createUniqueAttributeKey`).
	 *
	 * @param entitySchema      schema of the entity type the index belongs to
	 * @param attributeIndexKey the key of the restored unique index
	 * @param attributeType     the type the part declares (possibly an array type)
	 * @return the scale to key the restored values at
	 * @throws GenericEvitaInternalError when the schema does not declare a scale-dependent attribute the index exists for
	 */
	static int resolveUniqueIndexedDecimalPlaces(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull AttributeIndexKey attributeIndexKey,
		@Nonnull Class<?> attributeType
	) {
		final Class<?> plainType = attributeType.isArray() ? attributeType.getComponentType() : attributeType;
		if (!BigDecimal.class.isAssignableFrom(plainType) && !BigDecimalNumberRange.class.isAssignableFrom(plainType)) {
			return 0;
		}
		final String referenceName = attributeIndexKey.referenceName();
		final Optional<AttributeSchemaContract> attributeSchema = referenceName == null
			? entitySchema.getAttribute(attributeIndexKey.attributeName()).map(AttributeSchemaContract.class::cast)
			: entitySchema.getReference(referenceName)
				.flatMap(reference -> reference.getAttribute(attributeIndexKey.attributeName()));
		return attributeSchema
			.orElseThrow(
				() -> new GenericEvitaInternalError(
					"The unique index of attribute `" + attributeIndexKey.attributeName() + "`" +
						(referenceName == null ? "" : " of reference `" + referenceName + "`") +
						" of entity `" + entitySchema.getName() + "` keys its values at the attribute's indexed " +
						"decimal places, but the entity schema declares no such attribute!"
				)
			)
			.getIndexedDecimalPlaces();
	}

	/**
	 * Restores a single FILTER part (first pass). Rebuilds the owned shared value→`ValueToRecord`
	 * tree from persisted histogram points using the legacy canonicalizer, binding the raw-input function
	 * for future writes and probes. Keeps the optional shared range and wraps both in a
	 * {@link FilterIndexView}. Populates `sharedValueIndexes`, `sharedRangeIndexes` and
	 * `filterIndexes` so the second pass can detect view mode for SORT/UNIQUE under the same key.
	 *
	 * @param filterIndexes      filter-view target map
	 * @param sharedValueIndexes shared value-tree target map (the owned tree the view wraps)
	 * @param sharedRangeIndexes shared range target map (populated only when the part carries a range)
	 * @param key                manifest key identifying the FILTER part to fetch
	 * @param context            the load context carrying the owner's resolver
	 */
	private static void fetchFilter(
		long catalogVersion,
		int entityIndexId,
		@Nonnull StoragePartPersistenceService<?> service,
		@Nonnull Map<AttributeIndexKey, FilterIndex> filterIndexes,
		@Nonnull Map<AttributeIndexKey, InvertedIndex> sharedValueIndexes,
		@Nonnull Map<AttributeIndexKey, RangeIndex> sharedRangeIndexes,
		@Nonnull AttributeIndexStorageKey key,
		@Nonnull LoadContext context
	) {
		final long primaryKey = AttributeIndexStoragePart.computeUniquePartId(
			entityIndexId, AttributeIndexType.FILTER, key.attribute(), service.getReadOnlyKeyCompressor()
		);
		final FilterIndexStoragePart part = service.getStoragePart(
			catalogVersion, primaryKey, FilterIndexStoragePart.class
		);
		isPremiseValid(
			part != null,
			"Filter index with id " + entityIndexId + " with key " + key.attribute() +
				" was not found in persistent storage!"
		);
		final AttributeIndexKey attributeIndexKey = part.getAttributeIndexKey();
		final Class<?> attributeType = part.getAttributeType();
		final Class<?> plainType = attributeType.isArray() ? attributeType.getComponentType() : attributeType;
		// the scale is frozen into the part at write time and read back verbatim (0 for non-BigDecimal attributes), so
		// reloaded keys are always interpreted at the scale they were written with — no schema re-derivation at load (see
		// the freeze rationale on FilterIndexStoragePart#indexedDecimalPlaces). A later schema change to the scale is
		// surfaced as drift on the next modification rather than silently reinterpreting the persisted keys.
		final int indexedDecimalPlaces = part.getIndexedDecimalPlaces();
		final Function<Object, Serializable> normalizer =
			context.resolveKeyNormalizer(attributeIndexKey, plainType, indexedDecimalPlaces);
		final Comparator<?> comparator = FilterIndex.getComparator(attributeIndexKey, plainType);

		// the OWNED shared value→ValueToRecord tree (bucket axis) and the optional shared range companion (range axis)
		// are reloaded independently of each other, then wrapped together in a FilterIndexView
		final InvertedIndex shared;
		try {
			shared = loadInvertedIndex(
				catalogVersion, entityIndexId, service, part, attributeIndexKey, key,
				plainType, normalizer, comparator, indexedDecimalPlaces
			);
		} catch (GenericEvitaInternalError ex) {
			throw new GenericEvitaInternalError(
				"Cannot load filter index " + key.attribute() + ": " + ex.getMessage(), ex
			);
		}
		sharedValueIndexes.put(attributeIndexKey, shared);
		final RangeIndex rangeIndex = loadRangeIndex(
			catalogVersion, entityIndexId, service, part, attributeIndexKey, key, plainType
		);
		if (rangeIndex != null) {
			sharedRangeIndexes.put(attributeIndexKey, rangeIndex);
		}
		// the filter view wraps the shared tree (and shared range)
		filterIndexes.put(
			attributeIndexKey,
			new FilterIndexView(attributeIndexKey, shared, rangeIndex, attributeType, indexedDecimalPlaces)
		);
	}

	/**
	 * Re-canonicalizing here heals keys written by older versions and must use the legacy function only.
	 * Loads the OWNED shared value→`ValueToRecord` tree (the bucket axis) of a FILTER part. A `SINGLE` part carries its
	 * buckets inline and is rebuilt via the standard buckets constructor; a `PAGED` part reads every listed leaf page in
	 * order — keyed by `pack(streamId, pageSequence)`, the stream id recomputed from the sub-index identity via the read-only
	 * compressor (it was registered at the first `PAGED` write) — and reassembles boundary-stable (one leaf per persisted
	 * page, page identities + change-detection baseline restored), so the first post-restart commit rewrites only
	 * genuinely-changed leaves rather than re-paginating the whole index.
	 *
	 * @param catalogVersion       the catalog version to read pages at
	 * @param entityIndexId        the owning entity index pk (part of the page-stream key)
	 * @param service              the storage-part persistence service to read from
	 * @param part                 the already-fetched FILTER root part
	 * @param attributeIndexKey    the sub-index identity (part of the page-stream key)
	 * @param key                  the manifest key, used only for failure messages
	 * @param plainType            the non-array value type used to build the tree
	 * @param normalizer           the raw-input key function retained for subsequent writes and probes
	 * @param comparator           the value ordering comparator
	 * @param indexedDecimalPlaces the frozen scale for `BigDecimal` keys (0 otherwise)
	 * @return the reloaded owned value tree
	 */
	@Nonnull
	private static InvertedIndex loadInvertedIndex(
		long catalogVersion,
		int entityIndexId,
		@Nonnull StoragePartPersistenceService<?> service,
		@Nonnull FilterIndexStoragePart part,
		@Nonnull AttributeIndexKey attributeIndexKey,
		@Nonnull AttributeIndexStorageKey key,
		@Nonnull Class<?> plainType,
		@Nonnull Function<Object, Serializable> normalizer,
		@Nonnull Comparator<?> comparator,
		int indexedDecimalPlaces
	) {
		final Function<Object, Serializable> legacyCanonicalizer =
			FilterIndex.getNormalizer(plainType, indexedDecimalPlaces);
		if (!part.isPaged()) {
			// Some legacy temporal keys have already converged by the time the part is loaded.
			final Set<Serializable> storedKeys = CollectionUtils.createHashSet(part.getHistogramPoints().length);
			for (final ValueToRecord bucket : part.getHistogramPoints()) {
				final Serializable value = bucket.getValue();
				isPremiseValid(
					storedKeys.add(value) || canBeLegacyTemporalCollision(value),
					() -> "Corrupted persisted inverted index: duplicate stored key '" + value + "'."
				);
			}
			final InvertedIndex inlineIndex = new InvertedIndex(
				plainType, part.getHistogramPoints(), normalizer, legacyCanonicalizer, comparator, indexedDecimalPlaces
			);
			// the root's high-water mark and its inline column must agree about whether the tree carries ids at all,
			// exactly as the root and the leaf pages must in the PAGED branch below. A column under a root claiming
			// none would otherwise fail deep inside the allocator with a message naming neither the attribute nor the
			// cause, and a root claiming ids its column does not carry would load SILENTLY without them - after which
			// the populated tree can never be switched back on, the next flush persists no mark, and the record of
			// which ids were already handed out is gone for good
			isPremiseValid(
				(part.getInlineValueIds() != null) ==
					(part.getNextValueId() != ValueIdAllocator.UNASSIGNED_VALUE_ID),
				"The root of filter index " + key.attribute() + " and its inline buckets disagree about value ids - " +
					"the root's high-water mark is " + part.getNextValueId() + " while its buckets " +
					(part.getInlineValueIds() != null ? "carry" : "do not carry") + " an id column."
			);
			// the inline shape replays its buckets through the ordinary insert path, which carries no ids - so the
			// persisted column is stamped back on afterwards, in the ascending key order it was written in. The
			// column is realigned first: the replay can legitimately end up with fewer buckets than were written when
			// two persisted values collapse onto one tree key, and the stamping refuses a column that does not align
			if (part.getInlineValueIds() != null) {
				inlineIndex.restoreValueIds(
					part.getNextValueId(),
					InvertedIndex.alignPersistedValueIds(
						part.getHistogramPoints(), part.getInlineValueIds(), legacyCanonicalizer, comparator
					)
				);
			}
			return inlineIndex;
		}
		final int streamId = service.getReadOnlyKeyCompressor().getId(
			new LeafStreamKey(entityIndexId, new AttributeKeyWithIndexType(attributeIndexKey, AttributeIndexType.FILTER))
		);
		final int[] orderedPageSequences = part.getLeafPageSequences();
		final ValueToRecord[][] perPageBuckets = new ValueToRecord[orderedPageSequences.length][];
		final int[][] perPageValueIds = new int[orderedPageSequences.length][];
		int pagesWithValueIds = 0;
		Serializable previousValue = null;
		for (int i = 0; i < orderedPageSequences.length; i++) {
			final int pageSequence = orderedPageSequences[i];
			final FilterIndexLeafPagePart leafPage = service.getStoragePart(
				catalogVersion, AbstractLeafPagePart.computeUniquePartId(streamId, pageSequence),
				FilterIndexLeafPagePart.class
			);
			isPremiseValid(
				leafPage != null,
				"Filter index leaf page " + pageSequence + " (stream " + streamId + ") for key " + key.attribute() +
					" was not found in persistent storage!"
			);
			final ValueToRecord[] buckets = leafPage.getBuckets();
			for (final ValueToRecord bucket : buckets) {
				final Serializable value = bucket.getValue();
				isPremiseValid(
					!Objects.equals(previousValue, value) || canBeLegacyTemporalCollision(value),
					() -> "Corrupted persisted inverted index on leaf page " + pageSequence +
						": duplicate stored key '" + value + "' is index corruption."
				);
				previousValue = value;
			}
			perPageBuckets[i] = buckets;
			final int[] pageValueIds = leafPage.getValueIds();
			perPageValueIds[i] = pageValueIds;
			if (pageValueIds != null) {
				pagesWithValueIds++;
			}
		}
		// the id column is an all-or-nothing property of a persisted generation: a tree carries it on every leaf or on
		// none. A mixture means a run switched the ids on or off without rewriting every page, and loading it would
		// mint replacement ids over the pages that lost theirs - silently handing already-published ids to different
		// values. Refuse it here, where the attribute can still be named, rather than repairing it by invention
		isPremiseValid(
			pagesWithValueIds == 0 || pagesWithValueIds == orderedPageSequences.length,
			"The leaf pages of filter index " + key.attribute() + " disagree about value ids - " + pagesWithValueIds +
				" of " + orderedPageSequences.length + " pages carry the id column. The column is written for every " +
				"page of a generation or for none, so this index was persisted by a run that changed its " +
				"id-carrying mode without rewriting the pages it had already written."
		);
		final boolean anyValueIds = pagesWithValueIds > 0;
		// the root's high-water mark and the pages must agree about whether the tree carries ids at all: a root that
		// claims ids its pages do not hold would reload without them (silently dropping a consumer's addressing), and
		// pages carrying ids under a root that claims none would fail deep inside the allocator with a message naming
		// neither the attribute nor the real cause
		isPremiseValid(
			anyValueIds == (part.getNextValueId() != ValueIdAllocator.UNASSIGNED_VALUE_ID),
			"The root of filter index " + key.attribute() + " and its leaf pages disagree about value ids - the " +
				"root's high-water mark is " + part.getNextValueId() + " while its pages " +
				(anyValueIds ? "carry" : "do not carry") + " an id column."
		);
		final InvertedIndex pagedIndex = InvertedIndex.fromPersistedPages(
			plainType, orderedPageSequences, perPageBuckets, anyValueIds ? perPageValueIds : null,
			part.getHighWaterPageSequence(), normalizer, legacyCanonicalizer, comparator, indexedDecimalPlaces
		);
		if (anyValueIds) {
			// the ids came back inside the pages; this only re-attaches the allocator at the persisted high-water so
			// the sequence continues where the previous run left off
			pagedIndex.restoreValueIds(part.getNextValueId());
		}
		return pagedIndex;
	}

	/**
	 * Identifies identical keys that a released temporal format can produce during upgrade. Legacy open ranges can
	 * converge when their offset-derived thresholds are recalculated. Values beyond the scalar time window can
	 * already have been clamped to its edges before the loader sees the buckets.
	 *
	 * @param value decoded duplicate key
	 * @return whether the existing legacy bucket merge can accept the key
	 */
	private static boolean canBeLegacyTemporalCollision(@Nonnull Serializable value) {
		if (value instanceof DateTimeRange range) {
			return range.getPreciseFrom() == null || range.getPreciseTo() == null;
		}
		final Instant instant = switch (value) {
			case Instant it -> it;
			case LocalDateTime local -> local.toInstant(ZoneOffset.UTC);
			case OffsetDateTime offset -> offset.toInstant();
			default -> null;
		};
		return instant != null && (instant.equals(EvitaDataTypes.clampToSupportedWindow(Instant.MIN)) ||
			instant.equals(EvitaDataTypes.clampToSupportedWindow(Instant.MAX)));
	}

	/**
	 * Loads the optional shared range companion (the range axis) of a FILTER part, mirroring {@link #loadInvertedIndex}.
	 * A non-range-paged part carries the range inline (or has none at all → `null`); a range-`PAGED` part reads every
	 * listed {@link RangeIndexLeafPagePart} in order — keyed by `join(rangeStreamId, pageSequence)`, the stream id resolved
	 * with {@link StreamKind#RANGE} — and reassembles boundary-stable.
	 *
	 * ## Where an attribute filter index's legacy threshold scale is repaired
	 *
	 * A range threshold is an untyped `long`: the same {@link RangeIndex} serves `DateTimeRange` and all five
	 * `NumberRange` subtypes, and only for `DateTimeRange` did the scale ever change (epoch seconds → epoch
	 * milliseconds). Rescaling the wrong type would inflate a numeric range's bounds by a thousand and answer every
	 * `attributeInRange` over it with the wrong records — silently. Two independent facts must therefore meet, and for
	 * a filter index this method is the only place both are known: **which reader produced the part**
	 * ({@link FilterIndexStoragePart#isSecondGranularityRangeThresholds()}, set by every backward-compatible
	 * serializer and by none other) and **the declared attribute type** the part persists.
	 *
	 * Both shapes are repaired here rather than inside the serializers, because a range-`PAGED` axis keeps its
	 * thresholds in leaf-page records the root's serializer never reads.
	 *
	 * A histogram's RANGE axis uses the same repair in {@code HistogramIndexMapLoader#reloadOwnerFilterIndex}.
	 * {@code PriceIndexHeaderSerializer#readWithSecondGranularityValidity} always rescales legacy price validity
	 * thresholds because they always represent a `DateTimeRange`.
	 *
	 * @param catalogVersion    the catalog version to read pages at
	 * @param entityIndexId     the owning entity index pk (part of the page-stream key)
	 * @param service           the storage-part persistence service to read from
	 * @param part              the already-fetched FILTER root part
	 * @param attributeIndexKey the sub-index identity (part of the page-stream key)
	 * @param key               the manifest key, used only for failure messages
	 * @param plainType         the declared (non-array) attribute type, which decides whether a legacy threshold
	 *                          scale applies to this index at all
	 * @return the reloaded range companion, or `null` when the attribute has none
	 */
	@Nullable
	private static RangeIndex loadRangeIndex(
		long catalogVersion,
		int entityIndexId,
		@Nonnull StoragePartPersistenceService<?> service,
		@Nonnull FilterIndexStoragePart part,
		@Nonnull AttributeIndexKey attributeIndexKey,
		@Nonnull AttributeIndexStorageKey key,
		@Nonnull Class<?> plainType
	) {
		// a part read by a backward-compatible serializer carries second-granularity thresholds, but only a
		// `DateTimeRange` index ever measured its thresholds in seconds - every NumberRange threshold is the bound's
		// own numeric value and must be left exactly as persisted
		final boolean rescaleThresholds =
			part.isSecondGranularityRangeThresholds() && DateTimeRange.class.equals(plainType);
		if (!part.isRangePaged()) {
			final RangeIndex inlineRange = part.getRangeIndex();
			return rescaleThresholds && inlineRange != null
				? RangeIndex.rescaledFromSecondGranularity(inlineRange)
				: inlineRange;
		}
		final int rangeStreamId = service.getReadOnlyKeyCompressor().getId(
			new LeafStreamKey(
				entityIndexId,
				new AttributeKeyWithIndexType(attributeIndexKey, AttributeIndexType.FILTER),
				StreamKind.RANGE
			)
		);
		final int[] rangePageSequences = part.getRangeLeafPageSequences();
		final TransactionalRangePoint[][] perPagePoints = new TransactionalRangePoint[rangePageSequences.length][];
		for (int i = 0; i < rangePageSequences.length; i++) {
			final int pageSequence = rangePageSequences[i];
			final RangeIndexLeafPagePart leafPage = service.getStoragePart(
				catalogVersion, AbstractLeafPagePart.computeUniquePartId(rangeStreamId, pageSequence),
				RangeIndexLeafPagePart.class
			);
			isPremiseValid(
				leafPage != null,
				"Range index leaf page " + pageSequence + " (stream " + rangeStreamId + ") for key " + key.attribute() +
					" was not found in persistent storage!"
			);
			perPagePoints[i] = leafPage.getPoints();
		}
		// the rescaled reload is deliberately NOT boundary-stable - see the method's javadoc for why root and pages
		// have to move to the millisecond form in one commit
		return rescaleThresholds
			? RangeIndex.rescaledFromSecondGranularityPages(
				rangePageSequences, perPagePoints, part.getRangeHighWaterPageSequence()
			)
			: RangeIndex.fromPersistedPages(
				"attribute " + attributeIndexKey, rangePageSequences, perPagePoints,
				part.getRangeHighWaterPageSequence()
			);
	}

	/**
	 * Restores a single SORT part (second pass) into `sortIndexes`. Runs in view mode when a FILTER
	 * part exists for the same key (both-flagged attribute): the persisted values/cardinalities are
	 * ignored (the slim part omits them) and cardinality is resolved from the shared tree via a
	 * supplier bound here; otherwise the standalone {@link SortIndex} keeps its own persisted data.
	 *
	 * @param sortIndexes        SORT target map
	 * @param sharedValueIndexes first-pass shared trees, probed for view mode and bound as the supplier
	 * @param key                manifest key identifying the SORT part to fetch
	 */
	private static void fetchSort(
		long catalogVersion,
		int entityIndexId,
		@Nonnull StoragePartPersistenceService<?> service,
		@Nonnull Map<AttributeIndexKey, SortIndex> sortIndexes,
		@Nonnull Map<AttributeIndexKey, InvertedIndex> sharedValueIndexes,
		@Nonnull AttributeIndexStorageKey key,
		@Nonnull LoadContext context
	) {
		final long primaryKey = AttributeIndexStoragePart.computeUniquePartId(
			entityIndexId, AttributeIndexType.SORT, key.attribute(), service.getReadOnlyKeyCompressor()
		);
		final SortIndexStoragePart part = service.getStoragePart(
			catalogVersion, primaryKey, SortIndexStoragePart.class
		);
		isPremiseValid(
			part != null,
			"Sort index with id " + entityIndexId + " with key " + key.attribute() +
				" was not found in persistent storage!"
		);
		final AttributeIndexKey attributeIndexKey = part.getAttributeIndexKey();
		// the scale is frozen into the part at write time and read back verbatim — 0 for non-BigDecimal attributes and
		// for compound sorts (which keep their exact BigDecimal natural order and are never scaled). No schema
		// re-derivation at load (see the freeze rationale on SortIndexStoragePart#indexedDecimalPlaces).
		final SortIndex.ComparatorSource[] comparatorBase = part.getComparatorBase();
		final int indexedDecimalPlaces = part.getIndexedDecimalPlaces();
		// view mode when a FILTER part exists for the same key (both-flagged single attribute): ignore the persisted
		// values/cardinalities (the slim part omits them) and resolve cardinality from the shared tree.
		// The supplier is resolved ONCE here to bind the view's direct shared-tree reference; the loaded map is stable and
		// AttributeIndex's constructor re-binds every view to its committed shared tree anyway (deriveSortViews).
		final boolean viewMode = sharedValueIndexes.containsKey(attributeIndexKey);
		final SortIndex sortIndex;
		if (viewMode) {
			// view mode: the slim part omits the positional sortedRecords; rebuild it byte-for-byte from the shared FILTER
			// tree (buckets in comparator order, ascending ids within each value). The persisted array is ignored even when
			// a legacy full part still carries one, so the index self-heals to the slim shape on the next reflush.
			final int[] sortedRecords =
				SortIndexView.reconstructSortedRecords(sharedValueIndexes.get(attributeIndexKey));
			sortIndex = SortIndex.create(
				comparatorBase, context.referenceKey(), attributeIndexKey, indexedDecimalPlaces,
				sortedRecords, part.getSortedRecordsValues(), part.getValueCardinalities(),
				() -> sharedValueIndexes.get(attributeIndexKey),
				context.resolveSortNormalizer(attributeIndexKey, comparatorBase, indexedDecimalPlaces)
			);
		} else if (part.isPaged()) {
			// OWNER, PAGED: standalone (sort-only / compound) sort index whose owned value tree was persisted as individual
			// leaf pages. Resolve the SORT-typed stream id from the sub-index identity (registered at the first PAGED write)
			// and read every listed leaf page in ascending key order, then reassemble boundary-stable and reconstruct the
			// positional sortedRecords from the reloaded tree.
			final int streamId = service.getReadOnlyKeyCompressor().getId(
				new LeafStreamKey(entityIndexId, new AttributeKeyWithIndexType(attributeIndexKey, AttributeIndexType.SORT))
			);
			final int[] orderedPageSequences = part.getLeafPageSequencesOrThrowException();
			final ValueToRecord[][] perPageBuckets = new ValueToRecord[orderedPageSequences.length][];
			for (int i = 0; i < orderedPageSequences.length; i++) {
				final int pageSequence = orderedPageSequences[i];
				final SortIndexLeafPagePart leafPage = service.getStoragePart(
					catalogVersion, AbstractLeafPagePart.computeUniquePartId(streamId, pageSequence),
					SortIndexLeafPagePart.class
				);
				isPremiseValid(
					leafPage != null,
					"Sort index leaf page " + pageSequence + " (stream " + streamId + ") for key " + key.attribute() +
						" was not found in persistent storage!"
				);
				perPageBuckets[i] = leafPage.getBuckets();
			}
			sortIndex = OwnerSortIndex.fromPersistedPages(
				comparatorBase, context.referenceKey(), attributeIndexKey, indexedDecimalPlaces,
				orderedPageSequences, perPageBuckets, part.getHighWaterPageSequence(),
				context.resolveSortNormalizer(attributeIndexKey, comparatorBase, indexedDecimalPlaces)
			);
		} else {
			// OWNER, SINGLE / legacy: standalone sort index restored from its full inline part - adopt the persisted
			// sortedRecords directly (a migration-collapsed legacy part must NOT be reconstructed from the tree — its
			// blocks may be non-ascending)
			sortIndex = SortIndex.create(
				comparatorBase, context.referenceKey(), attributeIndexKey, indexedDecimalPlaces,
				part.getSortedRecords(), part.getSortedRecordsValues(), part.getValueCardinalities(), null,
				context.resolveSortNormalizer(attributeIndexKey, comparatorBase, indexedDecimalPlaces)
			);
		}
		sortIndexes.put(attributeIndexKey, sortIndex);
	}

	/**
	 * Restores a single CHAIN part (second pass) into `chainIndexes`. CHAIN has no owner/view split, so the
	 * {@link ChainIndex} is always rebuilt standalone in one of two shapes: PAGED, where the element tree's leaf pages are
	 * read in ascending logical order and reassembled boundary-stable via {@link ChainIndex#fromPersistedPages} (chain
	 * state / element order reconstructed from the reloaded pages), or SINGLE / legacy, restored from the full inline part.
	 *
	 * @param chainIndexes CHAIN target map
	 * @param key          manifest key identifying the CHAIN part to fetch
	 */
	private static void fetchChain(
		long catalogVersion,
		int entityIndexId,
		@Nonnull StoragePartPersistenceService<?> service,
		@Nonnull Map<AttributeIndexKey, ChainIndex> chainIndexes,
		@Nonnull AttributeIndexStorageKey key,
		@Nonnull LoadContext context
	) {
		final long primaryKey = AttributeIndexStoragePart.computeUniquePartId(
			entityIndexId, AttributeIndexType.CHAIN, key.attribute(), service.getReadOnlyKeyCompressor()
		);
		final ChainIndexStoragePart part = service.getStoragePart(
			catalogVersion, primaryKey, ChainIndexStoragePart.class
		);
		isPremiseValid(
			part != null,
			"Chain index with id " + entityIndexId + " with key " + key.attribute() +
				" was not found in persistent storage!"
		);
		final AttributeIndexKey attributeIndexKey = part.getAttributeIndexKey();
		final ChainIndex chainIndex;
		if (part.isPaged()) {
			// PAGED: standalone chain index whose element tree was persisted as individual leaf pages. Resolve the
			// CHAIN-typed stream id from the sub-index identity (registered at the first PAGED write) and read every listed
			// leaf page in ascending logical order, then reassemble boundary-stable via ChainIndex.fromPersistedPages (one
			// tree leaf per persisted page - so the first post-restart commit rewrites only genuinely-changed leaves).
			final int streamId = service.getReadOnlyKeyCompressor().getId(
				new LeafStreamKey(entityIndexId, new AttributeKeyWithIndexType(attributeIndexKey, AttributeIndexType.CHAIN))
			);
			final int[] orderedPageSequences = part.getPageSequencesOrThrowException();
			final List<ChainIndexLeafPagePart> pages = new ArrayList<>(orderedPageSequences.length);
			for (final int pageSequence : orderedPageSequences) {
				final ChainIndexLeafPagePart leafPage = service.getStoragePart(
					catalogVersion, AbstractLeafPagePart.computeUniquePartId(streamId, pageSequence),
					ChainIndexLeafPagePart.class
				);
				isPremiseValid(
					leafPage != null,
					"Chain index leaf page " + pageSequence + " (stream " + streamId + ") for key " + key.attribute() +
						" was not found in persistent storage!"
				);
				pages.add(leafPage);
			}
			chainIndex = ChainIndex.fromPersistedPages(
				context.referenceKey(), attributeIndexKey, pages, part.getHighWaterPageSequence()
			);
		} else {
			// SINGLE / legacy: standalone chain index restored from its full inline part (chains + element states)
			chainIndex = new ChainIndex(
				context.referenceKey(), attributeIndexKey, part.getChains(), part.getElementStates()
			);
		}
		chainIndexes.put(attributeIndexKey, chainIndex);
	}

}
