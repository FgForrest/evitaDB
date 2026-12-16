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

package io.evitadb.index;

import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.core.exception.ReferenceNotIndexedException;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.core.transaction.memory.VoidTransactionMemoryProducer;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.analysis.AttributeNormalizationPolicy;
import io.evitadb.index.analysis.AttributeNormalizationReconciler;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.attribute.ReferenceAttributeIndex;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.TransactionalBitmap;
import io.evitadb.index.cardinality.AttributeCardinalityIndex;
import io.evitadb.index.cardinality.ReferenceTypeCardinalityIndex;
import io.evitadb.index.component.AttributeCardinalityIndexMapComponent;
import io.evitadb.index.component.HistogramIndexMapComponent;
import io.evitadb.index.component.PriceIndexComponent;
import io.evitadb.index.component.ReferenceTypeCardinalityComponent;
import io.evitadb.index.component.VirtualReferencePartitionComponent;
import io.evitadb.index.component.loader.AttributeCardinalityIndexMapLoader;
import io.evitadb.index.component.loader.AttributeIndexLoader;
import io.evitadb.index.component.loader.FacetIndexLoader;
import io.evitadb.index.component.loader.HierarchyIndexLoader;
import io.evitadb.index.component.loader.HistogramIndexMapLoader;
import io.evitadb.index.component.loader.IndexReloadPlan;
import io.evitadb.index.component.loader.LoadedComponentBundle;
import io.evitadb.index.component.loader.ReferenceTypeCardinalityLoader;
import io.evitadb.index.component.loader.VirtualReferencePartitionLoader;
import io.evitadb.index.facet.FacetIndex;
import io.evitadb.index.hierarchy.HierarchyIndex;
import io.evitadb.index.map.TransactionalMap;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.index.price.PriceIndexContract;
import io.evitadb.index.price.VoidPriceIndex;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.index.result.CardinalityChange;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.EntityIndexStoragePart;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.StringUtils;
import lombok.experimental.Delegate;
import one.edee.oss.proxycian.PredicateMethodClassification;
import one.edee.oss.proxycian.bytebuddy.ByteBuddyDispatcherInvocationHandler;
import one.edee.oss.proxycian.bytebuddy.ByteBuddyProxyGenerator;
import one.edee.oss.proxycian.util.ReflectionUtils;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.VMLayout;

import javax.annotation.Nonnull;
import java.util.function.IntConsumer;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.PrimitiveIterator.OfInt;
import java.util.Set;
import java.util.function.Function;

import static io.evitadb.core.transaction.Transaction.getTransactionalLayerMaintainer;
import static io.evitadb.index.attribute.AttributeIndex.createAttributeKey;
import static java.util.Optional.ofNullable;

/**
 * Referenced type entity index exists once per {@link EntitySchemaContract#getReference(String)} and indexes not
 * the owner entity primary key, but the primary key of the {@link AbstractReducedEntityIndex} holding the rows of
 * one referenced entity, together with attributes that lay on the reference relation. We need this index to be
 * able to navigate to those reduced indexes, which were specially created to speed up queries that involve the
 * references.
 *
 * **It stores reduced index primary keys, not referenced entity primary keys**, and the two are easy to confuse
 * because the reference relation connects them. {@link #insertPrimaryKeyIfMissing(int, int)} is handed both and
 * stores only the first; the second is tracked for cardinality alone. A filter evaluated against this index
 * therefore yields reduced index primary keys, which is why
 * {@link io.evitadb.core.query.filter.FilterByVisitor#getReferencedRecordIdFormula} translates them through
 * {@link AbstractReducedEntityIndex#getReferenceKey()} before handing them to a caller that wants referenced
 * entity primary keys.
 *
 * This index doesn't maintain the prices of entities — only the attributes present on relations.
 *
 * **Histogram support** — as of 2026 this index also implements {@link HistogramCapableEntityIndex}, which means
 * it stores per-reference histogram data in a `histogramIndexes` map ({@code Map<String, HistogramIndex>}). These
 * histogram indexes back the {@link io.evitadb.api.query.require.ReferenceHistogramStatistics} computation for
 * non-grouped references: the accumulator calls {@link #getHistogramFilterIndex(String, Locale)} to obtain the
 * source {@link FilterIndex} and runs histogram bucket computation against it. Only the
 * index of a `REFERENCED_ENTITY_TYPE` key holds histograms: those of a grouped reference live in the
 * {@link GroupHistogramEntityIndex} of each group, except a contribution that carries no group, which is written here.
 *
 * **Virtual reference partitions** — this index also carries one {@link VirtualReferencePartitionIndex}, recording
 * what is known about single-owner reference partitions that have no reduced entity index of their own: the owner
 * each partition belongs to, its representative attribute tuple, its sortable attribute and compound values, and
 * its chain predecessors. It is exposed by {@link #getVirtualReferencePartitionIndex()}, persisted as its own root
 * and leaf-page storage parts, and loaded back by
 * {@link VirtualReferencePartitionLoader}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class ReferencedTypeEntityIndex extends EntityIndex implements
	VoidTransactionMemoryProducer<ReferencedTypeEntityIndex>,
	IndexDataStructure,
	HistogramCapableEntityIndex
{
	/**
	 * Matcher for all Object.class methods that just delegates calls to super implementation.
	 */
	private static final PredicateMethodClassification<ReferencedTypeEntityIndex, Void, ReferencedTypeEntityIndexProxyStateThrowing> OBJECT_METHODS_IMPLEMENTATION = new PredicateMethodClassification<>(
		"Object methods",
		(method, proxyState) -> ReflectionUtils.isMatchingMethodPresentOn(method, Object.class),
		(method, state) -> null,
		(proxy, method, args, methodContext, proxyState, invokeSuper) -> {
			try {
				return invokeSuper.call();
			} catch (Exception e) {
				throw new InvocationTargetException(e);
			}
		}
	);
	/**
	 * Matcher for {@link EntityIndex#getId()} method that returns 0 as the index id cannot be generated for the index.
	 */
	private static final PredicateMethodClassification<ReferencedTypeEntityIndex, Void, ReferencedTypeEntityIndexProxyStateThrowing> GET_ID_IMPLEMENTATION = new PredicateMethodClassification<>(
		"getId",
		(method, proxyState) -> ReflectionUtils.isMethodDeclaredOn(method, AbstractReducedEntityIndex.class, "getId"),
		(method, state) -> null,
		(proxy, method, args, methodContext, proxyState, invokeSuper) -> 0L
	);
	/**
	 * Matcher for {@link ReferencedTypeEntityIndex#getIndexKey()} method that delegates to the super implementation
	 * returning the index key passed in constructor.
	 */
	private static final PredicateMethodClassification<ReferencedTypeEntityIndex, Void, ReferencedTypeEntityIndexProxyStateThrowing> GET_INDEX_KEY_IMPLEMENTATION = new PredicateMethodClassification<>(
		"getIndexKey",
		(method, proxyState) -> ReflectionUtils.isMethodDeclaredOn(method, ReferencedTypeEntityIndex.class, "getIndexKey"),
		(method, state) -> null,
		(proxy, method, args, methodContext, proxyState, invokeSuper) -> {
			try {
				return invokeSuper.call();
			} catch (Exception e) {
				throw new InvocationTargetException(e);
			}
		}
	);
	/**
	 * Matcher for all other methods that throws a {@link ReferenceNotIndexedException} exception.
	 */
	private static final PredicateMethodClassification<ReferencedTypeEntityIndex, Void, ReferencedTypeEntityIndexProxyStateThrowing> THROW_REFERENCE_NOT_FOUND_IMPLEMENTATION = new PredicateMethodClassification<>(
		"All other methods",
		(method, proxyState) -> true,
		(method, state) -> null,
		(proxy, method, args, methodContext, proxyState, invokeSuper) -> {
			final EntityIndexKey theIndexKey = proxy.getIndexKey();
			final Serializable discriminator = Objects.requireNonNull(theIndexKey.discriminator());
			throw new ReferenceNotIndexedException(
				(String) discriminator,
				proxyState.entitySchema(),
				theIndexKey.scope()
			);
		}
	);

	/**
	 * No prices are maintained in this index.
	 */
	@Delegate(types = PriceIndexContract.class)
	private final PriceIndexContract priceIndex = VoidPriceIndex.INSTANCE;
	/**
	 * Keeps the cardinality of each {@link AbstractReducedEntityIndex} primary key this index tracks. **No owner
	 * entity primary key is involved anywhere in it** - {@link #insertPrimaryKeyIfMissing(int, int)} is handed the
	 * reduced index primary key and the primary key that index is keyed by (the referenced entity, or the group for
	 * a group index), and those are the two numbers this structure pairs.
	 *
	 * It keeps two tallies for that pair: the overall count for the reduced index primary key, and a
	 * per-referenced-entity one that backs the reverse lookup from a referenced entity to the reduced index primary
	 * keys reaching it.
	 *
	 * What is indexed into {@link #entityIds} is the reduced index primary key, and one of them is registered once
	 * per owner row that lands in it, so the same key arrives here many times over. Knowing how many times is what
	 * tells us when it may leave {@link #entityIds}: the superclass is touched only on the 0 -> 1 crossing, and
	 * {@link #removePrimaryKey(int, int)} only on the 1 -> 0 one.
	 *
	 * In order to optimize storage we keep only cardinalities that are greater than 1. The cardinality = 1 can be
	 * determined by the presence of the reduced index primary key in {@link #entityIds}.
	 */
	@Nonnull
	private final ReferenceTypeCardinalityIndex indexPrimaryKeyCardinality;
	/**
	 * Keeps the owner, the referenced entity and the representative attribute values of the reference partitions
	 * that have no reduced entity index of their own. It is registered on both families of this index, but only a
	 * {@link EntityIndexType#REFERENCED_ENTITY_TYPE} index ever hands it out - see
	 * {@link #getVirtualReferencePartitionIndex()} - so the group family's instance stays empty and persists nothing.
	 */
	@Nonnull
	private final VirtualReferencePartitionIndex virtualReferencePartitionIndex;
	/**
	 * This transactional map (index) contains for each attribute single instance of {@link FilterIndex}
	 * (respective single instance for each attribute-locale combination in case of language specific attribute).
	 */
	@Nonnull private final TransactionalMap<AttributeIndexKey, AttributeCardinalityIndex> cardinalityIndexes;
	/**
	 * Per-histogram-name index storing bucketed histogram data (filter indexes + cardinality tracking)
	 * for all locale variants of each histogram definition.
	 */
	@Nonnull private final TransactionalMap<String, HistogramIndex> histogramIndexes;
	/**
	 * The {@link HistogramIndexMapComponent} wrapper registered over {@link #histogramIndexes}, held here **only** so
	 * {@link #getHeapSizeInBytes()} can ask it what it weighs. It is the one component carrying state of its own -
	 * the on-disk leaf-page baseline of the last flush - which nothing else can reach and which would otherwise be
	 * charged nowhere; every other wrapper is a pure adapter over fields charged at this index, priced inline there.
	 *
	 * Assigned by {@link #registerSubclassComponents()} rather than in a constructor, so it cannot be `final`.
	 */
	@Nonnull private HistogramIndexMapComponent histogramComponent;

	/**
	 * Creates a proxy instance of {@link ReferencedTypeEntityIndex} that throws a {@link ReferenceNotIndexedException}
	 * for any methods not explicitly handled within the proxy.
	 *
	 * @param entitySchema The schema contract for the entity associated with the index.
	 * @param entityIndexKey The key for the entity index.
	 * @return A proxy instance of {@link ReferencedTypeEntityIndex} that conditionally throws exceptions.
	 */
	@Nonnull
	public static ReferencedTypeEntityIndex createThrowingStub(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull EntityIndexKey entityIndexKey
	) {
		return ByteBuddyProxyGenerator.instantiate(
			new ByteBuddyDispatcherInvocationHandler<>(
				new ReferencedTypeEntityIndexProxyStateThrowing(entitySchema),
				// objects method must pass through
				OBJECT_METHODS_IMPLEMENTATION,
				// index id will be provided as 0, because this id cannot be generated for the index
				GET_ID_IMPLEMENTATION,
				// index key is known and will be used in additional code
				GET_INDEX_KEY_IMPLEMENTATION,
				// for all other methods we will throw the exception that the reference is not indexed
				THROW_REFERENCE_NOT_FOUND_IMPLEMENTATION
			),
			new Class<?>[]{
				ReferencedTypeEntityIndex.class
			},
			new Class<?>[]{
				int.class,
				String.class,
				EntityIndexKey.class
			},
			new Object[]{
				-1, entitySchema.getName(), entityIndexKey
			}
		);
	}

	public ReferencedTypeEntityIndex(
		int primaryKey,
		@Nonnull String entityType,
		@Nonnull EntityIndexKey entityIndexKey
	) {
		this(
			primaryKey, entityType, entityIndexKey, ServerOptions.DEFAULT_USAGE_STATISTICS_TRACKING,
			AttributeNormalizationResolver.LEGACY_NFD
		);
	}

	/**
	 * Creates a fresh index using the owner resolver; child structures capture String functions when they are
	 * created.
	 *
	 * @param primaryKey              the primary key of this index
	 * @param entityType              the type of entity being indexed
	 * @param entityIndexKey          the key identifying this index
	 * @param usageStatisticsTracking whether to allocate an {@link IndexActivity} holder for it
	 * @param normalizationResolver   the owner's resolver new attribute structures bind their key functions from
	 */
	public ReferencedTypeEntityIndex(
		int primaryKey,
		@Nonnull String entityType,
		@Nonnull EntityIndexKey entityIndexKey,
		boolean usageStatisticsTracking,
		@Nonnull AttributeNormalizationResolver normalizationResolver
	) {
		super(primaryKey, entityType, entityIndexKey, usageStatisticsTracking, normalizationResolver);
		this.indexPrimaryKeyCardinality = new ReferenceTypeCardinalityIndex();
		this.virtualReferencePartitionIndex = new VirtualReferencePartitionIndex();
		this.cardinalityIndexes = new TransactionalMap<>(
			CollectionUtils.createHashMap(16), AttributeCardinalityIndex.class, Function.identity()
		);
		this.histogramIndexes = new TransactionalMap<>(
			CollectionUtils.createHashMap(4), HistogramIndex.class, Function.identity()
		);
		registerSubclassComponents();
		// fresh empty index — every component contributes an empty manifest, so the baseline
		// captured here is the immutable empty set, preventing spurious manifest emits
		captureOriginalsFromComponents();
	}

	/**
	 * Reconstructs a reference-type entity index from persisted or committed state.
	 *
	 * @param activity the activity holder to keep counting into — the copied index's own instance on the commit-time
	 *                 merge copy, a fresh one when loading from disk; see {@link IndexActivity}
	 */
	public ReferencedTypeEntityIndex(
		int primaryKey,
		@Nonnull EntityIndexKey entityIndexKey,
		int version,
		@Nonnull Bitmap entityIds,
		@Nonnull Map<Locale, TransactionalBitmap> entityIdsByLanguage,
		@Nonnull ReferenceAttributeIndex attributeIndex,
		@Nonnull HierarchyIndex hierarchyIndex,
		@Nonnull FacetIndex facetIndex,
		@Nonnull ReferenceTypeCardinalityIndex indexPrimaryKeyCardinality,
		@Nonnull VirtualReferencePartitionIndex virtualReferencePartitionIndex,
		@Nonnull Map<AttributeIndexKey, AttributeCardinalityIndex> cardinalityIndexes,
		@Nonnull Map<String, HistogramIndex> histogramIndexes,
		@Nullable IndexActivity activity
	) {
		super(
			primaryKey, entityIndexKey, version,
			entityIds, entityIdsByLanguage,
			attributeIndex, hierarchyIndex, facetIndex, activity
		);
		this.indexPrimaryKeyCardinality = indexPrimaryKeyCardinality;
		this.virtualReferencePartitionIndex = virtualReferencePartitionIndex;
		this.cardinalityIndexes = new TransactionalMap<>(
			cardinalityIndexes, AttributeCardinalityIndex.class, Function.identity()
		);
		this.histogramIndexes = new TransactionalMap<>(
			histogramIndexes, HistogramIndex.class, Function.identity()
		);
		registerSubclassComponents();
		// re-capture the change-detection baseline from the components now that every subclass
		// sub-index map is populated, so the baseline includes CARDINALITY and histogram keys
		captureOriginalsFromComponents();
	}

	/**
	 * Includes cardinality-only String contributions in the schema-time population check.
	 *
	 * @param identity scope/locale-free attribute identity
	 * @param policy retained compound bindings supplemented with legacy declarations
	 * @return true if an indexed non-null String key survives
	 */
	@Override
	public boolean hasIndexedStringKeys(
		@Nonnull AttributeIndexKey identity, @Nonnull AttributeNormalizationPolicy policy
	) {
		if (super.hasIndexedStringKeys(identity, policy)) {
			return true;
		}
		return AttributeNormalizationReconciler.hasStringCardinalityKeys(this.cardinalityIndexes, identity) ||
			this.virtualReferencePartitionIndex.hasIndexedStringKeys(identity, policy);
	}

	/**
	 * Includes virtual dictionaries in compound footprint detection.
	 *
	 * @param identity scope/locale-free compound identity
	 * @return true if any materialized or virtual tuple survives
	 */
	@Override
	public boolean hasSortKeys(@Nonnull AttributeIndexKey identity) {
		return super.hasSortKeys(identity) || this.virtualReferencePartitionIndex.hasSortKeys(identity);
	}

	/**
	 * Empty virtual slots are retired at schema adoption so their next declaration captures the new policy.
	 *
	 * @param resolver new effective owner policy
	 */
	@Override
	public void useNormalizationResolver(@Nonnull AttributeNormalizationResolver resolver) {
		final AttributeNormalizationResolver previous = this.attributeIndex.getNormalizationResolver();
		super.useNormalizationResolver(resolver);
		this.virtualReferencePartitionIndex.useNormalizationResolver(previous, resolver);
	}

	/**
	 * Returns the read-side reload plan for `ReferencedTypeEntityIndex`. Unlike the reduced
	 * variants, RTEI does not carry a price sub-index (its `priceIndex` field is
	 * `VoidPriceIndex.INSTANCE`), so the plan omits any price loader. The plan adds four
	 * subclass-owned loaders: per-attribute cardinality, histogram map, the cross-reference
	 * type-cardinality bookkeeping and the virtual reference partition index.
	 *
	 * @return the immutable reload plan for this subclass
	 */
	@Nonnull
	public static IndexReloadPlan reloadPlan() {
		return REFERENCED_TYPE_RELOAD_PLAN;
	}

	private static final IndexReloadPlan REFERENCED_TYPE_RELOAD_PLAN = IndexReloadPlan.builder()
		.add(new AttributeIndexLoader())
		.add(new HierarchyIndexLoader())
		.add(new FacetIndexLoader())
		.add(new AttributeCardinalityIndexMapLoader())
		.add(new HistogramIndexMapLoader())
		.add(new ReferenceTypeCardinalityLoader())
		.add(new VirtualReferencePartitionLoader())
		.build((bundles, context) -> {
			final LoadedComponentBundle.AttributeIndexes attributes =
				(LoadedComponentBundle.AttributeIndexes) bundles.get(LoadedComponentBundle.AttributeIndexes.class);
			final LoadedComponentBundle.Hierarchy hierarchy =
				(LoadedComponentBundle.Hierarchy) bundles.get(LoadedComponentBundle.Hierarchy.class);
			final LoadedComponentBundle.Facet facet =
				(LoadedComponentBundle.Facet) bundles.get(LoadedComponentBundle.Facet.class);
			final LoadedComponentBundle.AttributeCardinalityIndexes cardinalities =
				(LoadedComponentBundle.AttributeCardinalityIndexes)
					bundles.get(LoadedComponentBundle.AttributeCardinalityIndexes.class);
			final LoadedComponentBundle.Histograms histograms =
				(LoadedComponentBundle.Histograms) bundles.get(LoadedComponentBundle.Histograms.class);
			final LoadedComponentBundle.ReferenceTypeCardinality refTypeCardinality =
				(LoadedComponentBundle.ReferenceTypeCardinality)
					bundles.get(LoadedComponentBundle.ReferenceTypeCardinality.class);
			final LoadedComponentBundle.VirtualReferencePartitions virtualReferencePartitions =
				(LoadedComponentBundle.VirtualReferencePartitions)
					bundles.get(LoadedComponentBundle.VirtualReferencePartitions.class);
			final EntityIndexStoragePart manifest =
				context.entityIndexStoragePart();
			// the histograms of an ungrouped reference live in its referenced-type index, those of a group in the
			// group's histogram store: no current writer lists histogram keys on a group-type manifest and the storage
			// migration removes the legacy ones, so keys there mean an image that bypassed that migration
			Assert.isPremiseValid(
				manifest.getEntityIndexKey().type() != EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE ||
					manifest.getHistogramIndexes().isEmpty(),
				() -> "Index " + manifest.getPrimaryKey() + " (`" + manifest.getEntityIndexKey() +
					"`) contains legacy histogram keys " + manifest.getHistogramIndexes() + " - refusing to load it."
			);
			return new ReferencedTypeEntityIndex(
				manifest.getPrimaryKey(),
				manifest.getEntityIndexKey(),
				context.version(),
				context.entityIds(),
				context.entityIdsByLanguage(),
				new ReferenceAttributeIndex(
					context.entitySchema().getName(),
					null,
					attributes.uniqueIndexes(),
					attributes.filterIndexes(),
					attributes.uniqueViewIndexes(),
					attributes.sortIndexes(),
					attributes.chainIndexes(),
					attributes.sharedValueIndexes(),
					attributes.sharedRangeIndexes(), context.normalizationResolver()
				),
				hierarchy.hierarchyIndex(),
				facet.facetIndex(),
				refTypeCardinality.referenceTypeCardinalityIndex(),
				virtualReferencePartitions.virtualReferencePartitionIndex(),
				cardinalities.cardinalityIndexes(),
				histograms.histogramIndexes(),
				// loaded from disk — the counters start over, which is what "since catalog load" means, and are
				// not opened at all when the server does not track usage statistics
				context.createActivity()
			);
		});

	/**
	 * Retrieves the reference name derived from the discriminator of the entity index key.
	 *
	 * @return the reference name as a non-null string
	 */
	@Nonnull
	public String getReferenceName() {
		return (String) Objects.requireNonNull(getIndexKey().discriminator());
	}

	@Nonnull
	@Override
	public <S extends PriceIndexContract> S getPriceIndex() {
		//noinspection unchecked
		return (S) this.priceIndex;
	}

	@Override
	public boolean isEmpty() {
		// null check required: parent constructor calls isEmpty() before subclass fields are initialized
		return super.isEmpty() && this.indexPrimaryKeyCardinality.isEmpty() && this.histogramIndexes.isEmpty() &&
			this.virtualReferencePartitionIndex.isEmpty();
	}

	@Nonnull
	@Override
	protected Class<? extends StoragePart> getPriceRootStoragePartType() {
		// a referenced-type index carries a VoidPriceIndex, so its persisted price baseline is always empty and no
		// price-root removal can ever be emitted for it — reaching this point means that invariant broke, and silently
		// answering with a plausible container type would target the wrong record on removal
		throw new GenericEvitaInternalError(
			"Referenced type entity index never persists a price sub-index, so its price root storage part type " +
				"must never be requested!"
		);
	}

	/**
	 * Returns an unmodifiable view of all referenced entity primary keys tracked by this index. For a
	 * `REFERENCED_GROUP_ENTITY_TYPE` index these are the group entity PKs; for a `REFERENCED_ENTITY_TYPE`
	 * index these are the referenced (facet) entity PKs.
	 *
	 * Used by ReevaluateExpressionExecutor to iterate all groups when resolving group PKs
	 * for {@link DependencyType#REFERENCED_ENTITY_ATTRIBUTE} dependencies on grouped references.
	 *
	 * @return unmodifiable set of all tracked referenced entity primary keys
	 */
	@Nonnull
	public Set<Integer> getAllTrackedReferencedEntityPrimaryKeys() {
		return this.indexPrimaryKeyCardinality.getAllTrackedReferencedEntityPrimaryKeys();
	}

	/**
	 * Returns all referenced entity primary keys tracked by this index as a {@link Bitmap}. This is the
	 * bitmap-typed companion to {@link #getAllTrackedReferencedEntityPrimaryKeys()}. Used at query time
	 * by histogram boundary resolution to intersect with the source attribute's
	 * {@link FilterIndex#getRecordsEqualToFormula} bitmap.
	 *
	 * @return bitmap of all tracked referenced entity primary keys
	 */
	@Nonnull
	public Bitmap getAllReferencedPrimaryKeys() {
		return this.indexPrimaryKeyCardinality.getAllTrackedReferencedEntityPrimaryKeysAsBitmap();
	}

	/**
	 * Retrieves all reference indexes associated with the given referenced entity primary key.
	 *
	 * @param referencedEntityPrimaryKey the primary key of the referenced entity for which the indexes are to be retrieved
	 * @return an array of all reference indexes primary keys associated with the specified referenced entity primary key
	 */
	@Nonnull
	public int[] getAllReferenceIndexes(int referencedEntityPrimaryKey) {
		return this.indexPrimaryKeyCardinality.getAllReferenceIndexes(referencedEntityPrimaryKey);
	}

	/**
	 * Iterates the advertised partition primary keys of one referenced entity without the `int[]` copy
	 * {@link #getAllReferenceIndexes(int)} makes. See
	 * {@link ReferenceTypeCardinalityIndex#getReferenceIndexPrimaryKeyIterator(int)} for the contract of the iterator.
	 *
	 * @param referencedEntityPrimaryKey the primary key of the referenced entity
	 * @return the partition primary key iterator, empty when the target has no advertisements
	 */
	@Nonnull
	public OfInt getReferenceIndexPrimaryKeyIterator(int referencedEntityPrimaryKey) {
		return this.indexPrimaryKeyCardinality.getReferenceIndexPrimaryKeyIterator(referencedEntityPrimaryKey);
	}

	/**
	 * Visits every reduced-index primary key this type index advertises, in a single pass.
	 * See {@link ReferenceTypeCardinalityIndex#forEachIndexPrimaryKey(IntConsumer)} for why callers that
	 * need all of them should prefer this over the per-referenced-PK accessors.
	 *
	 * @param consumer invoked once per advertised reduced-index primary key
	 */
	public void forEachReferenceIndexPrimaryKey(@Nonnull IntConsumer consumer) {
		this.indexPrimaryKeyCardinality.forEachIndexPrimaryKey(consumer);
	}

	/**
	 * Returns the referenced entity primary keys (forward-mapping keys) whose reduced-index PK bitmaps
	 * overlap with the given set of index primary keys. This is the reverse lookup of
	 * {@link #getIndexPrimaryKeys(PersistentRoaringBitmap)}.
	 *
	 * For a `REFERENCED_GROUP_ENTITY_TYPE` index this translates reduced-group-index PKs back to
	 * group entity primary keys.
	 *
	 * @param indexPrimaryKeys bitmap of reduced-index primary keys to look up
	 * @return bitmap of referenced entity primary keys whose index PKs overlap with the input
	 */
	@Nonnull
	public Bitmap getReferencedPrimaryKeysForIndexPks(@Nonnull Bitmap indexPrimaryKeys) {
		return this.indexPrimaryKeyCardinality.getReferencedPrimaryKeysForIndexPks(indexPrimaryKeys);
	}

	/**
	 * Registers the five subclass-owned {@link io.evitadb.index.component.IndexComponent}
	 * adapters into the parent {@link EntityIndex#addComponent} loop so cardinality / histogram /
	 * reference-type-cardinality / virtual-reference-partition flush, reset and remove-layer all flow through
	 * the uniform component path. The void price component preserves the parity with peer subclasses — its
	 * `getPriceListAndCurrencyIndexes()` returns the empty collection so the manifest contribution
	 * is trivially empty.
	 *
	 * Called from every constructor right after the subclass fields are populated and before
	 * {@link #captureOriginalsFromComponents()}. Registration order matters for deterministic
	 * flush sequencing.
	 */
	private void registerSubclassComponents() {
		// RTEI never has live prices, but the void price component is registered for shape
		// consistency with peer subclasses — it is a no-op on every loop step
		addComponent(new PriceIndexComponent(VoidPriceIndex.INSTANCE));
		addComponent(new AttributeCardinalityIndexMapComponent(this.cardinalityIndexes, this.indexKey));
		this.histogramComponent = new HistogramIndexMapComponent(this.histogramIndexes, this.indexKey);
		addComponent(this.histogramComponent);
		addComponent(
			new ReferenceTypeCardinalityComponent(this.indexPrimaryKeyCardinality, getReferenceName())
		);
		addComponent(
			new VirtualReferencePartitionComponent(this.virtualReferencePartitionIndex, getReferenceName())
		);
	}

	/**
	 * Returns the index of the reference partitions that have no reduced entity index of their own.
	 *
	 * Only partitions of referenced entities are kept there - a group is never a virtual partition - so the index is
	 * handed out by a {@link EntityIndexType#REFERENCED_ENTITY_TYPE} index alone, and asking the
	 * {@link EntityIndexType#REFERENCED_GROUP_ENTITY_TYPE} one is a programming error.
	 *
	 * @return the virtual reference partition index of this reference
	 */
	@Nonnull
	public VirtualReferencePartitionIndex getVirtualReferencePartitionIndex() {
		// a plain branch rather than an assertion with a message, so the valid path builds no string
		if (getIndexKey().type() != EntityIndexType.REFERENCED_ENTITY_TYPE) {
			throw new GenericEvitaInternalError(
				"Virtual reference partitions are kept only by the referenced entity type index, not by `" +
					getIndexKey().type() + "`!"
			);
		}
		return this.virtualReferencePartitionIndex;
	}

	/**
	 * Single-arg version is unsupported - use {@link #insertPrimaryKeyIfMissing(int, int)} instead.
	 *
	 * @throws UnsupportedOperationException always
	 */
	@Override
	public boolean insertPrimaryKeyIfMissing(int indexPrimaryKey) {
		throw new UnsupportedOperationException(
			"Use insertPrimaryKeyIfMissing(int indexPrimaryKey, int referencedEntityPrimaryKey) instead!"
		);
	}

	/**
	 * This method should be called instead of {@link #insertPrimaryKeyIfMissing(int)} because it tracks the cardinality
	 * both of the indexed primary key and the referenced primary key.
	 */
	public boolean insertPrimaryKeyIfMissing(int indexPrimaryKey, int referencedEntityPrimaryKey) {
		if (this.indexPrimaryKeyCardinality.addRecord(indexPrimaryKey, referencedEntityPrimaryKey) == CardinalityChange.BOUNDARY_CROSSED) {
			super.insertPrimaryKeyIfMissing(indexPrimaryKey);
		}
		return true;
	}

	/**
	 * Single-arg version is unsupported - use {@link #removePrimaryKey(int, int)} instead.
	 *
	 * @throws UnsupportedOperationException always
	 */
	@Override
	public boolean removePrimaryKey(int indexPrimaryKey) {
		throw new UnsupportedOperationException(
			"Use removePrimaryKey(int, int) instead!"
		);
	}

	/**
	 * This method should be called instead of {@link #removePrimaryKey(int)} because it tracks the cardinality
	 * both of the indexed primary key and the referenced primary key.
	 */
	public boolean removePrimaryKey(int indexPrimaryKey, int referencedEntityPrimaryKey) {
		if (this.indexPrimaryKeyCardinality.removeRecord(indexPrimaryKey, referencedEntityPrimaryKey) == CardinalityChange.BOUNDARY_CROSSED) {
			super.removePrimaryKey(indexPrimaryKey);
		}
		return true;
	}

	/**
	 * Constructs a Formula representing the intersection of the primary keys managed by this index
	 * and the referenced entity primary keys provided as input.
	 *
	 * @param referencedEntityPrimaryKeys an array of referenced entity primary keys to be intersected with
	 *                                    the primary keys managed by this index
	 * @return a Formula representing the intersection of the primary keys; returns an empty formula if
	 *         the input array is empty
	 */
	@Nonnull
	public Bitmap getIndexPrimaryKeys(
		@Nonnull PersistentRoaringBitmap referencedEntityPrimaryKeys
	) {
		return this.indexPrimaryKeyCardinality.getIndexPrimaryKeys(referencedEntityPrimaryKeys);
	}

	/**
	 * This method delegates call to {@link EntityIndex#insertFilterAttribute(ReferenceSchemaContract, AttributeSchemaContract, Set, Locale, Serializable, int, boolean)}
	 * but tracks the cardinality of the referenced primary key in {@link #cardinalityIndexes}.
	 */
	@Override
	public void insertFilterAttribute(
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeSchemaContract attributeSchema,
		@Nonnull Set<Locale> allowedLocales,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int recordId,
		boolean foldedUnique
	) {
		// first retrieve or create the cardinality index for given attribute
		final AttributeCardinalityIndex theCardinalityIndex = this.cardinalityIndexes.computeIfAbsent(
			createAttributeKey(referenceSchema, attributeSchema, allowedLocales, locale, value),
			lookupKey -> new AttributeCardinalityIndex(
				attributeSchema.getPlainType(),
				attributeSchema.getPlainType() == String.class
					? this.attributeIndex.getNormalizationResolver().resolveKeyNormalizer(
						lookupKey.referenceName(), attributeSchema, lookupKey.locale())
					: null
			)
		);
		final int indexedDecimalPlaces = attributeSchema.getIndexedDecimalPlaces();
		if (value instanceof Serializable[] valueArray) {
			// for array values we need to add only new items to the index (their former cardinality was zero)
			final Serializable[] onlyNewItemsValueArray = (Serializable[]) Array.newInstance(valueArray.getClass().getComponentType(), valueArray.length);
			int onlyNewItemsValueArrayIndex = 0;
			for (Serializable valueItem : valueArray) {
				if (theCardinalityIndex.addRecord(theCardinalityIndex.normalizeKey(valueItem, indexedDecimalPlaces), recordId) == CardinalityChange.BOUNDARY_CROSSED) {
					onlyNewItemsValueArray[onlyNewItemsValueArrayIndex++] = valueItem;
				}
			}
			if (onlyNewItemsValueArrayIndex > 0) {
				final Serializable[] delta = Arrays.copyOfRange(onlyNewItemsValueArray, 0, onlyNewItemsValueArrayIndex);
				super.addDeltaFilterAttribute(
					referenceSchema, attributeSchema, allowedLocales, locale,
					delta, recordId, foldedUnique
				);
			}
		} else {
			// for non-array values we need to call super method only if cardinality was zero
			if (theCardinalityIndex.addRecord(theCardinalityIndex.normalizeKey(value, indexedDecimalPlaces), recordId) == CardinalityChange.BOUNDARY_CROSSED) {
				super.insertFilterAttribute(
					referenceSchema, attributeSchema, allowedLocales, locale,
					value, recordId, foldedUnique
				);
			}
		}
	}

	@Override
	public void removeFilterAttribute(
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeSchemaContract attributeSchema,
		@Nonnull Set<Locale> allowedLocales,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int recordId
	) {
		// first retrieve the cardinality index for given attribute
		final AttributeIndexKey attributeKey = createAttributeKey(referenceSchema, attributeSchema, allowedLocales, locale, value);
		final AttributeCardinalityIndex theCardinalityIndex = this.cardinalityIndexes.get(attributeKey);

		Assert.isPremiseValid(
			theCardinalityIndex != null,
			() -> "Cardinality index for attribute " + attributeSchema.getName() + " not found."
		);
		final int indexedDecimalPlaces = attributeSchema.getIndexedDecimalPlaces();
		if (value instanceof Serializable[] valueArray) {
			// for array values we need to remove only items which cardinality reaches zero
			final Serializable[] onlyRemovedItemsValueArray = (Serializable[]) Array.newInstance(valueArray.getClass().getComponentType(), valueArray.length);
			int onlyRemovedItemsValueArrayIndex = 0;
			for (Serializable valueItem : valueArray) {
				if (theCardinalityIndex.removeRecord(theCardinalityIndex.normalizeKey(valueItem, indexedDecimalPlaces), recordId) == CardinalityChange.BOUNDARY_CROSSED) {
					onlyRemovedItemsValueArray[onlyRemovedItemsValueArrayIndex++] = valueItem;
				}
			}
			if (onlyRemovedItemsValueArrayIndex > 0) {
				final Serializable[] delta = Arrays.copyOfRange(onlyRemovedItemsValueArray, 0, onlyRemovedItemsValueArrayIndex);
				super.removeDeltaFilterAttribute(
					referenceSchema, attributeSchema, allowedLocales, locale,
					delta, recordId
				);
			}
		} else {
			// for non-array values we need to call super method only if cardinality reaches zero
			if (theCardinalityIndex.removeRecord(theCardinalityIndex.normalizeKey(value, indexedDecimalPlaces), recordId) == CardinalityChange.BOUNDARY_CROSSED) {
				super.removeFilterAttribute(
					referenceSchema, attributeSchema, allowedLocales, locale,
					value, recordId
				);
			}
		}

		if (theCardinalityIndex.isEmpty()) {
			final AttributeCardinalityIndex removedIndex = this.cardinalityIndexes.remove(attributeKey);
			if (removedIndex != null) {
				ofNullable(getTransactionalLayerMaintainer())
					.ifPresent(removedIndex::removeLayer);
			}
		}
	}

	@Override
	public void insertSortAttribute(
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeSchemaContract attributeSchema,
		@Nonnull Set<Locale> allowedLocales,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int recordId
	) {
		// the sort index of reference type index is not maintained, because the entity might reference multiple
		// entities and the sort index couldn't handle multiple values
	}

	@Override
	public void removeSortAttribute(
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeSchemaContract attributeSchema,
		@Nonnull Set<Locale> allowedLocales,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int recordId
	) {
		// the sort index of reference type index is not maintained, because the entity might reference multiple
		// entities and the sort index couldn't handle multiple values
	}

	@Override
	public void insertSortAttributeCompound(
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull SortableAttributeCompoundSchemaContract compoundSchemaContract,
		@Nonnull Function<String, Class<?>> attributeTypeProvider,
		@Nullable Locale locale,
		@Nonnull Serializable[] value,
		int recordId
	) {
		// the sort index of reference type index is not maintained, because the entity might reference multiple
		// entities and the sort index couldn't handle multiple values
	}

	@Override
	public void removeSortAttributeCompound(
		@Nonnull EntitySchemaContract entitySchema,
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull SortableAttributeCompoundSchemaContract compoundSchemaContract,
		@Nullable Locale locale,
		@Nonnull Serializable[] value,
		int recordId
	) {
		// the sort index of reference type index is not maintained, because the entity might reference multiple
		// entities and the sort index couldn't handle multiple values
	}

	@Nullable
	@Override
	public HistogramIndex getHistogramIndex(@Nonnull String histogramName) {
		return this.histogramIndexes.get(histogramName);
	}

	@Nullable
	@Override
	public FilterIndex getHistogramFilterIndex(@Nonnull String histogramName, @Nullable Locale locale) {
		final HistogramIndex histogramIndex = this.histogramIndexes.get(histogramName);
		return histogramIndex == null ? null : histogramIndex.getFilterIndex(locale);
	}

	/**
	 * {@inheritDoc}
	 *
	 * Only the index of a `REFERENCED_ENTITY_TYPE` key holds histograms - those of an ungrouped reference. The
	 * histograms of a grouped reference live in the histogram store of each group ({@link GroupHistogramEntityIndex}),
	 * so the group-type index refuses a value: one written there would be read by nothing and would keep the index
	 * from being dropped once the last group leaves it.
	 *
	 * @throws GenericEvitaInternalError when this is the index of a `REFERENCED_GROUP_ENTITY_TYPE` key
	 */
	@Override
	public void insertHistogramValue(
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int ownerPK,
		@Nonnull Class<? extends Serializable> valueType,
		int indexedDecimalPlaces
	) {
		if (this.indexKey.type() == EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE) {
			throw new GenericEvitaInternalError(
				"Cannot insert histogram value into the group-type index " + this.indexKey + " (primary key " +
					this.primaryKey + "): histogram `" + histogramName + "` of reference `" + getReferenceName() +
					"`, owner primary key " + ownerPK + ". The histograms of a grouped reference belong to the " +
					"histogram store of its group."
			);
		}
		HistogramIndexOperations.insertHistogramValue(
			this.histogramIndexes, this.dirty, getReferenceName(),
			histogramName, locale, value, ownerPK, valueType, indexedDecimalPlaces
		);
	}

	@Override
	public void removeHistogramValue(
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int ownerPK,
		int indexedDecimalPlaces
	) {
		HistogramIndexOperations.removeHistogramValue(
			this.histogramIndexes, this.dirty, getTransactionalLayerMaintainer(),
			histogramName, locale, value, ownerPK, indexedDecimalPlaces
		);
	}

	/**
	 * {@inheritDoc}
	 *
	 * {@link #priceIndex} is {@link VoidPriceIndex#INSTANCE} — one instance for the whole JVM
	 * that this index shares with every other reference-type index — so only its slot is charged.
	 */
	@Override
	public long getHeapSizeInBytes() {
		final VMLayout layout = VMLayout.current();
		// the reference name, attribute name and locale of an attribute key all belong to the schema
		final long attributeIndexKey = layout.sizeOfObject(3L * layout.referenceSize());
		// the priceIndex / indexPrimaryKeyCardinality / virtualReferencePartitionIndex / cardinalityIndexes /
		// histogramIndexes / histogramComponent slots
		return getBaseHeapSizeInBytes(6L * layout.referenceSize())
			+ this.indexPrimaryKeyCardinality.getHeapSizeInBytes()
			+ this.virtualReferencePartitionIndex.getHeapSizeInBytes()
			+ this.cardinalityIndexes.getHeapSizeInBytes(
				key -> attributeIndexKey, AttributeCardinalityIndex::getHeapSizeInBytes
			)
			+ this.histogramIndexes.getHeapSizeInBytes(
				histogramName -> 0L, HistogramIndex::getHeapSizeInBytes
			)
			// the five components this class registers: a price one over the void singleton, a cardinality one holding
			// its map plus the index key, and a reference-type cardinality one and a virtual reference partition one,
			// each holding its index plus the reference name. All four are pure adapters over fields charged above, so
			// their shells are all they cost
			+ layout.sizeOfObject(layout.referenceSize())
			+ 3L * layout.sizeOfObject(2L * layout.referenceSize())
			// the fifth prices itself: alongside its map and the index key it holds the on-disk leaf-page baseline of
			// the last flush, which no field of this index points at and which a shell charge would report as free
			+ this.histogramComponent.getHeapSizeInBytes();
	}

	@Override
	public String toString() {
		return "ReducedEntityTypeIndex (" + StringUtils.uncapitalize(getIndexKey().toString()) +
			", histograms=" + this.histogramIndexes.size() + ")";
	}

	@Nonnull
	@Override
	public ReferencedTypeEntityIndex createCopyWithMergedTransactionalMemory(
		@Nonnull TransactionalLayerMaintainer transactionalLayer
	) {
		// we can safely throw away dirty flag now
		final Boolean wasDirty = transactionalLayer.getStateCopyWithCommittedChanges(this.dirty);
		// safe: AttributeIndex#createCopy preserves the subclass identity established by EntityIndex#isReferenceScoped
		return new ReferencedTypeEntityIndex(
			this.primaryKey, this.indexKey, this.version + (wasDirty ? 1 : 0),
			transactionalLayer.getStateCopyWithCommittedChanges(this.entityIds),
			transactionalLayer.getStateCopyWithCommittedChanges(this.entityIdsByLanguage),
			(ReferenceAttributeIndex) transactionalLayer.getStateCopyWithCommittedChanges(this.attributeIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.hierarchyIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.facetIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.indexPrimaryKeyCardinality),
			transactionalLayer.getStateCopyWithCommittedChanges(this.virtualReferencePartitionIndex),
			transactionalLayer.getStateCopyWithCommittedChanges(this.cardinalityIndexes),
			transactionalLayer.getStateCopyWithCommittedChanges(this.histogramIndexes),
			// the very same holder, not a copy: this is one logical index carried into the next catalog version
			getActivity()
		);
	}

	@Override
	public void removeLayer(@Nonnull TransactionalLayerMaintainer transactionalLayer) {
		// drop our own diff layer (no-op for VoidTransactionMemoryProducer) and propagate the
		// recursive remove into every registered component via the base method — the base loop
		// covers the AttributeCardinality, Histogram, ReferenceTypeCardinality and VirtualReferencePartition
		// components too
		super.removeTransactionalMemoryOfReferencedProducers(transactionalLayer);
	}

	/**
	 * Immutable record representing the state and schema of a proxy for {@link ReferencedTypeEntityIndex}.
	 * This proxy state is specifically designed to throw a {@link ReferenceNotIndexedException} for unhandled methods,
	 * ensuring that any unexpected or unsupported usage is explicitly flagged during execution.
	 *
	 * This record encapsulates the {@link EntitySchemaContract}, which defines the schema of the entity
	 * associated with the proxy index. The schema is used to validate the entity structure and its associated data.
	 *
	 * This class implements {@link Serializable} to support serialization and deserialization, aiding in
	 * transferring or persisting instances of this proxy state as needed.
	 *
	 * Fields:
	 * - `entitySchema`: The schema contract for the entity that the proxy index is associated with.
	 *
	 * The record is used strictly as a supporting structure within the {@link ReferencedTypeEntityIndex} to manage
	 * scenarios where the entity index is in a "throwing" state for specific unsupported operations.
	 *
	 * See also:
	 * - {@link ReferencedTypeEntityIndex#createThrowingStub(EntitySchemaContract, EntityIndexKey)} for creating a proxy instance.
	 * - {@link ReferenceNotIndexedException} for the type of exception thrown by this proxy in unhandled cases.
	 */
	private record ReferencedTypeEntityIndexProxyStateThrowing(@Nonnull EntitySchemaContract entitySchema)
		implements Serializable {
		@Serial private static final long serialVersionUID = 5594003658214725555L;
	}

}
