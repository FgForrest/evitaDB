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

package io.evitadb.index.mutation.local;

import com.carrotsearch.hppc.IntHashSet;
import com.carrotsearch.hppc.IntObjectHashMap;
import io.evitadb.api.exception.ReferencePartitionReindexRequiredException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.data.AssociatedDataContract.AssociatedDataKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutationExecutor;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.AttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.ParentMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.RemoveParentMutation;
import io.evitadb.api.requestResponse.data.mutation.parent.SetParentMutation;
import io.evitadb.api.requestResponse.data.mutation.price.PriceMutation;
import io.evitadb.api.requestResponse.data.mutation.price.RemovePriceMutation;
import io.evitadb.api.requestResponse.data.mutation.price.SetPriceInnerRecordHandlingMutation;
import io.evitadb.api.requestResponse.data.mutation.price.UpsertPriceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ComparableReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.SetReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.AttributeFilterAccelerator;
import io.evitadb.api.requestResponse.schema.AttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.RepresentativeAttributeDefinition;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.ElementKind;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.core.expression.trigger.ExpressionIndexTrigger;
import io.evitadb.core.expression.trigger.FacetExpressionTrigger;
import io.evitadb.core.expression.trigger.HistogramExpressionTrigger;
import io.evitadb.core.expression.trigger.HistogramValueSource;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.map.LazyHashMap;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.function.TriConsumer;
import io.evitadb.index.*;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.index.mutation.ConsistencyCheckingLocalMutationExecutor;
import io.evitadb.index.mutation.EntityIndexMutation;
import io.evitadb.index.mutation.IndexImplicitMutations;
import io.evitadb.index.mutation.IndexMutation;
import io.evitadb.index.mutation.ReevaluateExpressionMutation;
import io.evitadb.index.mutation.local.dataAccess.EntityExistingDataFactory;
import io.evitadb.index.mutation.local.dataAccess.EntityIndexedReferenceSupplier;
import io.evitadb.index.mutation.local.dataAccess.EntityPriceSupplier;
import io.evitadb.index.mutation.local.dataAccess.EntityStoragePartExistingDataFactory;
import io.evitadb.index.mutation.local.dataAccess.ExistingAttributeValueSupplier;
import io.evitadb.index.mutation.local.dataAccess.ExistingDataSupplierFactory;
import io.evitadb.index.mutation.local.dataAccess.ReferenceSupplier;
import io.evitadb.index.mutation.local.handler.LocalMutationHandler;
import io.evitadb.index.mutation.local.handler.LocalMutationHandlerRegistry;
import io.evitadb.index.mutation.storagePart.ContainerizedLocalMutationExecutor;
import io.evitadb.index.price.PriceSuperIndex;
import io.evitadb.index.usage.SchemaCapabilityKey;
import io.evitadb.index.usage.SchemaCapabilityUsage;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor.LocaleScope;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor.LocaleWithScope;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.AssociatedDataStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.EntityBodyStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.PricesStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart;
import io.evitadb.spi.store.catalog.shared.model.PriceWithInternalIds;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.Functions;
import io.evitadb.utils.NumberUtils;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.io.Serializable;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntBiFunction;

import static io.evitadb.index.mutation.local.HierarchyPlacementMutator.removeParent;
import static io.evitadb.index.mutation.local.HierarchyPlacementMutator.removeParentIfPresent;
import static io.evitadb.index.mutation.local.HierarchyPlacementMutator.setParent;
import static io.evitadb.utils.Assert.isPremiseValid;
import static java.util.Optional.of;

/**
 * This class applies changes in {@link LocalMutation} to one or multiple {@link EntityIndex} so that changes
 * are reflected
 * in next filtering / sorting query.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class EntityIndexLocalMutationExecutor implements LocalMutationExecutor {
	/**
	 * Shared empty instance returned when no cross-entity triggers fire.
	 */
	private static final IndexImplicitMutations EMPTY_INDEX_IMPLICIT_MUTATIONS =
		new IndexImplicitMutations(new EntityIndexMutation[0]);
	/**
	 * Cross-entity dependency types for entity-level attribute changes. When an entity-level attribute
	 * mutates, the registry is consulted for these dependency types.
	 */
	private static final DependencyType[] CROSS_ENTITY_ATTRIBUTE_DEPENDENCY_TYPES = {
		DependencyType.REFERENCED_ENTITY_ATTRIBUTE,
		DependencyType.GROUP_ENTITY_ATTRIBUTE,
		DependencyType.PARENT_ENTITY_ATTRIBUTE
	};
	/**
	 * Cross-entity dependency types for reference-level attribute changes. When a reference attribute
	 * on the mutated entity changes, the registry is consulted for these dependency types.
	 */
	private static final DependencyType[] CROSS_ENTITY_REFERENCE_ATTRIBUTE_DEPENDENCY_TYPES = {
		DependencyType.REFERENCED_ENTITY_REFERENCE_ATTRIBUTE,
		DependencyType.GROUP_ENTITY_REFERENCE_ATTRIBUTE,
		DependencyType.PARENT_ENTITY_REFERENCE_ATTRIBUTE
	};
	/**
	 * How many {@link Scope} constants there are, read once so {@link #accessedCatalogIndexes} can be slotted by
	 * ordinal without asking the enum for its (defensively copied) value array on every entity mutation.
	 */
	private static final int SCOPE_COUNT = Scope.values().length;
	/**
	 * The {@link EntitySchemaContract#getName()} of the entity type.
	 */
	private final String entityType;
	/**
	 * The {@link WritableEntityStorageContainerAccessor} that allows to access to current and previous containers
	 * with the data of the entity.
	 */
	@Getter private final WritableEntityStorageContainerAccessor containerAccessor;
	/**
	 * List of entity primary keys that should be indexed by certain {@link IndexType}. We need sometimes to index
	 * different primary keys depending on the index type.
	 */
	private final LinkedList<ToIntBiFunction<IndexType, Target>> entityPrimaryKey = new LinkedList<>();
	/** The collection's resolver, available to bind new attribute structures before any of its indexes exists. */
	@Getter @Nonnull private final AttributeNormalizationResolver normalizationResolver;

	/**
	 * The primary key of the entity this executor mutates - the owner of every reference it indexes. Unlike
	 * {@link #getPrimaryKeyToIndex(IndexType, Target)}, it is never replaced by a primary key pushed for a nested
	 * operation (see {@link #executeWithDifferentPrimaryKeyToIndex(ToIntBiFunction, Runnable)}).
	 */
	private final int ownerPrimaryKey;
	/**
	 * The accessor that allows to create or remove {@link CatalogIndex} instances.
	 */
	private final IndexMaintainer<CatalogIndexKey, CatalogIndex> catalogIndexCreatingAccessor;
	/**
	 * The accessor that allows to create or remove {@link EntityIndex} instances.
	 */
	private final IndexMaintainer<EntityIndexKey, EntityIndex> entityIndexCreatingAccessor;
	/**
	 * The accessor that allows to retrieve current entity schema.
	 */
	private final Supplier<EntitySchema> schemaAccessor;
	/**
	 * Resolves an entity type name to its compact primary key and back. Supplied by the current catalog snapshot at
	 * construction and threaded into the global unique index (via {@link CatalogIndex#insertUniqueAttribute} /
	 * {@link CatalogIndex#removeUniqueAttribute}), which stores the compact type primary key inside its packed tuples
	 * and no longer holds a catalog back-reference of its own.
	 */
	@Nonnull private final EntityTypeClassifierResolver entityTypeClassifierResolver;
	/**
	 * The sequence service that assigns new price internal ids.
	 */
	@Nonnull private final IntSupplier priceInternalIdSupplier;
	/**
	 * Supplier that allows to retrieve full entity body. It's used only when entity changes its scope.
	 */
	private final Supplier<Entity> fullEntitySupplier;
	/**
	 * Supplier that provides the catalog-level trigger registry for cross-entity expression triggers.
	 * When non-null, enables source-side detection of attribute changes that affect facet indexing in
	 * other entity collections. Null in test scenarios or when the feature is disabled — in that case
	 * {@link #popIndexImplicitMutations} returns an empty result.
	 */
	@Nullable private final Supplier<CatalogExpressionTriggerRegistry> triggerRegistrySupplier;
	/**
	 * Supplier that provides local {@link FacetExpressionTrigger} instances for inline expression evaluation
	 * within `ReferenceIndexMutator`. When called with (referenceName, scope), returns the pre-built trigger
	 * for that reference/scope pair, or `null` if no expression is defined. Null supplier means no local
	 * expression evaluation is performed (backward-compatible default).
	 */
	@Nullable private final BiFunction<String, Scope, FacetExpressionTrigger> localFacetTriggerSupplier;
	/**
	 * Optional function resolving entity type names to their schemas across the entire catalog. When non-null,
	 * enables cross-entity expression evaluation where the expression accesses referenced/group entity attributes
	 * via `$reference.referencedEntity.attributes[...]` or `$reference.groupEntity?.attributes[...]`. When null,
	 * the schema resolver falls back to always returning this executor's own entity schema (the pre-existing
	 * behavior that only works for local expressions).
	 */
	@Nullable private final Function<String, EntitySchemaContract> crossEntitySchemaResolver;
	/**
	 * The usage counters of the collection this executor writes into — the place a *"nobody has filtered by this
	 * attribute in a month, yet every upsert maintains its index"* reading is accumulated. Held by reference: the
	 * registry outlives every catalog version, while this executor lives for exactly one entity mutation.
	 */
	@Nonnull private final SchemaCapabilityUsageRegistry usageRegistry;
	/**
	 * The usage counters of the **catalog** this executor writes into, which is where a globally-unique attribute's
	 * numbers live: the index a write of one maintains is the catalog's {@link CatalogIndex}, and the query that reads
	 * it may name no collection at all, so neither side of that attribute's reading belongs to any single collection.
	 * Held by reference for the same reason the collection's registry is - it outlives every catalog version.
	 */
	@Nonnull private final SchemaCapabilityUsageRegistry catalogUsageRegistry;
	/**
	 * The catalog's analyzer registry, which supplies the compiled analysis of every fulltext field this mutation
	 * writes - the chain its values are indexed and removed with, and the fingerprint its field is checked against.
	 */
	@Nonnull private final FulltextAnalyzerRegistry fulltextAnalyzerRegistry;
	/** Supplies the current catalog schema, including changes made earlier in this session. */
	@Nonnull private final Supplier<CatalogSchemaContract> catalogSchemaSupplier;
	/**
	 * Whether this mutation counts the index-maintenance effort it costs - the server-wide
	 * `server.usageStatisticsTracking` switch, resolved once when the executor is built.
	 *
	 * With it off nothing here resolves a capability holder and nothing stamps an index, which removes a map
	 * lookup per touched element and a CAS per touched index from every entity mutation.
	 */
	private final boolean usageStatisticsTracking;
	/**
	 * The root mutation's policy for a missing reference-histogram value, supplied when the executor is created.
	 */
	@Nonnull private final MissingHistogramValueBehavior missingHistogramValueBehavior;
	/**
	 * Whether this executor writes the registry of single-owner partitions - records the sort values and chain
	 * predecessors it writes into a partition in the partition's registry row (see
	 * {@link VirtualReferencePartitionWriter}). TRUE for every executor but one writing as another owner of a partition
	 * (see {@link #createExecutorOfOtherOwner(int)}): that executor populates the index object of a partition gaining
	 * its second owner with what the partition holds of its first owner, and the first owner's row holds those values
	 * already - recording them again would write them into the row a second time. The row is dropped once the
	 * entering owner makes the partition a shared one.
	 */
	private final boolean partitionRegistryWritten;
	/**
	 * The primary keys of the partitions without an index object the root mutation has vacated, reserved for an owner
	 * entering them again, and whether the root mutation is finishing - shared by every executor of the root mutation,
	 * see {@link PartitionReservations}.
	 */
	@Nonnull private final PartitionReservations partitionReservations;
	/**
	 * Set contains keys of indexes that were accessed in this particular entity upsert / removal.
	 */
	private final Set<EntityIndexKey> accessedIndexes = CollectionUtils.createHashSet(32);
	/**
	 * Catalog indexes this entity mutation acquired for modification, slotted by {@link Scope#ordinal()} so the same
	 * index acquired repeatedly (once per globally-unique attribute written) is counted **once** in
	 * {@link #applyChanges()} — the same per-entity-mutation dedup discipline {@link #accessedIndexes} gives the
	 * entity indexes.
	 *
	 * Allocated lazily, because most entity mutations touch no globally-unique attribute at all and would otherwise
	 * pay for an array they never fill.
	 */
	@Nullable private CatalogIndex[] accessedCatalogIndexes;
	/**
	 * The schema elements this entity mutation has already reported as touched, which is what keeps one mutation from
	 * counting an attribute once per index that maintains it. An entity attribute write reaches the global index and
	 * every reduced index carrying the attribute; a reference attribute write reaches the referenced-type index and
	 * the reduced index — all of them report, and only the first of each (element, scope) gets past this list.
	 *
	 * A linear scan rather than a hash set, deliberately: the list holds the elements **one entity mutation** writes,
	 * so it is a handful of entries, and scanning it compares four fields where probing a set would first have to
	 * allocate a key on every one of those fan-out events. Allocated lazily and only ever once per element.
	 */
	@Nullable private List<TouchedSchemaElement> touchedElements;
	/**
	 * The holders {@link #applyChanges()} will increment — resolved once, when their element is first reported, so the
	 * flush is a walk with no lookups and the fan-out events after the first cost a list scan and nothing else.
	 */
	@Nullable private List<SchemaCapabilityUsage> touchedCapabilities;
	/**
	 * Contains index of calculated {@link RepresentativeReferenceKey} that include representative attribute values
	 * for each reference that allows duplicates. This prevents from recalculating these values multiple times
	 * during a single entity upsert (calculation is quite expensive). Map contains two key variants in case any
	 * of the representative attributes changes during the upsert. An upsert that moves an existing entity to another
	 * scope clears it when the scope is re-pointed - see {@link #setMemoizedScope(Scope)}.
	 */
	private final Map<ComparableReferenceKey, RepresentativeReferenceKeys>
		memoizedRepresentativeAttributes = new LazyHashMap<>(8);
	/**
	 * Memoized factory that allows to retrieve existing attribute values from the current storage part.
	 */
	@Nullable private EntityStoragePartExistingDataFactory storagePartExistingDataFactory;
	/**
	 * Whether the prepared upsert moves an existing entity to another scope. While it does, references enter the
	 * destination indexes under partition keys taken from their rows as they are at the move, not from the lookahead
	 * over the whole batch: the representative edits that follow the move apply in the destination afterwards. The
	 * source side may reuse a partition an earlier write already selected - see
	 * {@link #getSourceRepresentativeKey(ReferenceSchema, ReferenceContract)}.
	 */
	private boolean changingExistingEntityScope;

	/**
	 * Representative keys of the duplicate-allowing references the current batch inserts, as the lookahead finds them;
	 * a reference whose current key is in this set is not migrated from its stored key. It is reset by
	 * {@link #prepareFurtherBatch(List)}, so a further batch of this executor does not inherit the previous inserts.
	 */
	@Nullable private Set<RepresentativeReferenceKey> createdReferences;
	/**
	 * The partitions of references whose partitions may be virtual that this mutation left with one owner of two
	 * (2 -> 1), each listed once, in the order they were left. Whether such a partition is a single-owner one again is
	 * known only once every mutation of the root mutation has been dispatched - another owner may join it meanwhile -
	 * so {@link #applyChanges()} demotes them (see {@link VirtualReferencePartitionWriter#partitionLeftWithOneOwner}).
	 * Only their keys and primary keys are relied upon: each is resolved anew by its key when it is demoted.
	 * Allocated lazily, because most entity mutations leave no partition with one owner.
	 */
	@Nullable private List<ReferencePartition> partitionsLeftWithOneOwner;
	/**
	 * The executors writing as other owners of reference partitions that this one has created (see
	 * {@link #createExecutorOfOtherOwner(int)}), by the primary key of the owner - only of owners the root mutation
	 * does not mutate, whose data cannot change while it runs, so the executor and everything it derives from the
	 * owner's data serve every population of a partition with that owner. Allocated lazily, because most entity
	 * mutations populate no partition with another owner.
	 */
	@Nullable private IntObjectHashMap<EntityIndexLocalMutationExecutor> otherOwnerExecutors;
	/**
	 * The primary keys of the partitions the acquisition has handed to a write taking content out of them as the rows
	 * a reference left in the registry while it was indexed for filtering only - see
	 * {@link #releaseRowOfFormerIndexing}. The write paths those rows reach accept them by this set, while a virtual
	 * partition of such a reference reaching them in any other way is a defect. Allocated lazily, because the rows
	 * exist only after the reference's indexing changed.
	 */
	@Nullable private IntHashSet rowsOfFormerIndexingReleased;
	/**
	 * List of all mutations that are being processed right now.
	 */
	@Nullable private List<? extends LocalMutation<?, ?>> localMutations;
	/**
	 * Deferred expression re-evaluation actions collected during index mutation processing. These actions
	 * are executed AFTER the corresponding storage write completes, ensuring that the expression evaluation
	 * reads the updated attribute values from storage. Without deferral, the expression would read stale
	 * (pre-mutation) values because the index updater runs before the storage writer for each mutation.
	 * Contains facet re-evaluation lambdas, all run by {@link #executeDeferredReEvaluations()}.
	 */
	@Nullable private List<Runnable> deferredExpressionReEvaluations;
	/**
	 * Memoized result of resolving the reduced indexes the entity being processed belongs to, valid for the
	 * duration of one run of the deferred re-evaluations. See {@link #getOrComputeOwnerReducedIndexes(Supplier)}.
	 */
	@Nullable private List<ReferenceIndexMutator.OwnerReducedIndex> deferredOwnerReducedIndexes;
	/**
	 * Pre-mutation entity attribute values captured during the container implicit-mutation phase (before index
	 * updates) for use in cross-entity histogram trigger mutations. Keyed by attribute name → locale → raw value, where
	 * a `null` value means the attribute was unset before the batch and a missing key means it was not captured.
	 * Keeps only the first capture, so the true pre-mutation value survives when the same attribute is mutated
	 * multiple times in one batch. Populated lazily in {@link #applyAttributeMutation}.
	 */
	@Nullable private Map<String, Map<Locale, Serializable>> capturedOldEntityAttributeValues;
	/**
	 * References whose final histogram values will be added once at the end of the current deferred run. Each identity
	 * includes the reference name, target primary key and internal primary key, distinguishing an inserted reference
	 * from an older reference to the same target. Existing values are withdrawn before recording an existing reference.
	 * Inserts are recorded without withdrawal. Scope re-indexing adds synchronously and records no references.
	 * The set is allocated only for references with histogram triggers and cleared after every deferred run.
	 */
	@Nullable private Set<HistogramReferenceIdentity> referencesAwaitingFinalHistogramAdd;

	/**
	 * Memoized scope of the current entity.
	 */
	private Scope memoizedScope;
	/**
	 * Set to TRUE once a {@link RemoveParentMutation} *belonging to this entity's own removal* has already torn its
	 * hierarchy placement out of the global index, and back to FALSE when a {@link SetParentMutation} puts a
	 * placement back. It exists solely so that {@link #removeEntity(int)} can un-index the placement of an entity
	 * that is being removed entirely without un-indexing it twice.
	 *
	 * There are two writers and one reset, and only one of the writers is the removal path:
	 * {@link #updateHierarchyPlacement(ParentMutation, EntityIndex)} sets it when a parent removal arrives while the
	 * entity is already marked as removed entirely, {@link #removeEntity(int)} sets it when it does the tear-down
	 * itself, and a {@link SetParentMutation} clears it again. A parent removal outside an entity removal is a
	 * re-rooting rather than a tear-down and deliberately leaves the flag alone, so the placement it produced is
	 * still torn down should a removal follow in the same batch.
	 *
	 * The asymmetry it compensates for: {@link #prepare(List)} places *every* hierarchical entity into the hierarchy
	 * index — a root included, as a root node — while the decomposition of an entity removal into local mutations
	 * (see
	 * {@link io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation#computeLocalMutationsForEntityRemoval})
	 * only emits a {@link RemoveParentMutation} for an entity that actually has a parent. Without the un-index in
	 * {@link #removeEntity(int)}, a removed root would stay in the hierarchy index forever, keep matching
	 * `hierarchyWithinRoot` while resolving to no entity, and keep its children attached instead of orphaning them
	 * (see #1365). The tear-down itself tolerates an absent placement, so the flag is an economy rather than
	 * a correctness guard on that side.
	 *
	 * The executor is constructed once per entity mutation in
	 * {@link io.evitadb.core.collection.EntityCollection#applyMutations}, so this flag never carries over between
	 * entities.
	 */
	private boolean hierarchyPlacementUnindexed;

	/**
	 * Converts a map of mutations-per-target-type into an {@link IndexImplicitMutations} result.
	 *
	 * @param mutationsByTargetType map of target entity type to list of index mutations, or null if empty
	 * @return the envelope result, or {@link #EMPTY_INDEX_IMPLICIT_MUTATIONS} if null/empty
	 */
	@Nonnull
	private static IndexImplicitMutations groupByTargetEntityType(
		@Nullable Map<String, List<IndexMutation>> mutationsByTargetType
	) {
		if (mutationsByTargetType == null || mutationsByTargetType.isEmpty()) {
			return EMPTY_INDEX_IMPLICIT_MUTATIONS;
		}
		final EntityIndexMutation[] envelopes = new EntityIndexMutation[mutationsByTargetType.size()];
		int i = 0;
		for (final Map.Entry<String, List<IndexMutation>> entry : mutationsByTargetType.entrySet()) {
			envelopes[i++] = new EntityIndexMutation(
				entry.getKey(),
				entry.getValue().toArray(IndexMutation[]::new)
			);
		}
		return new IndexImplicitMutations(envelopes);
	}

	/**
	 * Extracts the primary key of the active (non-dropped) group from the given reference,
	 * or returns null if no active group is assigned.
	 *
	 * @param reference the reference contract to extract the group from
	 * @return the group primary key, or null if no active group exists
	 */
	@Nullable
	private static Integer extractActiveGroupPrimaryKey(@Nonnull ReferenceContract reference) {
		return reference.getGroup()
			.filter(Droppable::exists)
			.map(GroupEntityReference::getPrimaryKey)
			.orElse(null);
	}

	/**
	 * Attempts to index an entity by inserting its primary key into the global index if it is missing.
	 *
	 * @param entityPrimaryKey the primary key of the entity to be indexed
	 * @param globalIndex      an instance of {@code GlobalEntityIndex} used to check and insert the primary key
	 * @return {@code true} if the primary key was successfully inserted;
	 * {@code false} if the primary key was already present
	 */
	private static boolean indexEntity(
		int entityPrimaryKey,
		@Nonnull GlobalEntityIndex globalIndex
	) {
		return globalIndex.insertPrimaryKeyIfMissing(entityPrimaryKey);
	}

	/**
	 * Creates the index executor of one entity's local mutations, which writes the registry of single-owner
	 * partitions.
	 *
	 * @param containerAccessor            accessor of the current and previous storage containers of the entity
	 * @param entityPrimaryKey             primary key of the mutated entity
	 * @param entityIndexCreatingAccessor  accessor that creates or removes the entity indexes of the collection
	 * @param catalogIndexCreatingAccessor accessor that creates or removes the catalog indexes
	 * @param schemaAccessor               supplies the current entity schema
	 * @param priceInternalIdSupplier      sequence assigning new price internal ids
	 * @param fullEntitySupplier           supplies the full entity body, needed when the entity changes its scope
	 * @param triggerRegistrySupplier      supplies the catalog registry of cross-entity expression triggers, or
	 *                                     `null` when cross-entity triggers are not evaluated
	 * @param localFacetTriggerSupplier    supplies the local facet expression trigger of a reference and scope, or
	 *                                     `null` when no local expression is evaluated
	 * @param crossEntitySchemaResolver    resolves an entity type to its schema across the catalog, or `null` to
	 *                                     resolve only this executor's own entity schema
	 * @param entityTypeClassifierResolver resolves an entity type name to its compact primary key and back
	 * @param usageRegistry                the usage counters of the collection written into
	 * @param catalogUsageRegistry         the usage counters of the catalog written into
	 * @param fulltextAnalyzerRegistry     the catalog-owned cache supplying each field's current compiled analysis
	 * @param catalogSchemaSupplier        supplies the current catalog schema
	 * @param normalizationResolver        the collection's resolver for new attribute index structures
	 * @param usageStatisticsTracking       whether to record capability usage
	 * @param missingHistogramValueBehavior the root mutation's policy for a missing reference-histogram value
	 * @param partitionReservations         the reservations of the root mutation the executor belongs to, shared by
	 *                                      all its executors - see {@link PartitionReservations}
	 */
	public EntityIndexLocalMutationExecutor(
		@Nonnull WritableEntityStorageContainerAccessor containerAccessor,
		int entityPrimaryKey,
		@Nonnull IndexMaintainer<EntityIndexKey, EntityIndex> entityIndexCreatingAccessor,
		@Nonnull IndexMaintainer<CatalogIndexKey, CatalogIndex> catalogIndexCreatingAccessor,
		@Nonnull Supplier<EntitySchema> schemaAccessor,
		@Nonnull IntSupplier priceInternalIdSupplier,
		@Nonnull Supplier<Entity> fullEntitySupplier,
		@Nullable Supplier<CatalogExpressionTriggerRegistry> triggerRegistrySupplier,
		@Nullable BiFunction<String, Scope, FacetExpressionTrigger> localFacetTriggerSupplier,
		@Nullable Function<String, EntitySchemaContract> crossEntitySchemaResolver,
		@Nonnull EntityTypeClassifierResolver entityTypeClassifierResolver,
		@Nonnull SchemaCapabilityUsageRegistry usageRegistry,
		@Nonnull SchemaCapabilityUsageRegistry catalogUsageRegistry,
		@Nonnull FulltextAnalyzerRegistry fulltextAnalyzerRegistry,
		@Nonnull Supplier<CatalogSchemaContract> catalogSchemaSupplier,
		@Nonnull AttributeNormalizationResolver normalizationResolver,
		boolean usageStatisticsTracking,
		@Nonnull MissingHistogramValueBehavior missingHistogramValueBehavior,
		@Nonnull PartitionReservations partitionReservations
	) {
		this(
			containerAccessor, entityPrimaryKey, entityIndexCreatingAccessor, catalogIndexCreatingAccessor,
			schemaAccessor, priceInternalIdSupplier, fullEntitySupplier, triggerRegistrySupplier,
			localFacetTriggerSupplier, crossEntitySchemaResolver, entityTypeClassifierResolver, usageRegistry,
			catalogUsageRegistry, fulltextAnalyzerRegistry, catalogSchemaSupplier, normalizationResolver,
			usageStatisticsTracking, missingHistogramValueBehavior, true,
			partitionReservations
		);
	}

	/**
	 * Creates the index executor of one entity's local mutations.
	 *
	 * @param containerAccessor            accessor of the current and previous storage containers of the entity
	 * @param entityPrimaryKey             primary key of the mutated entity
	 * @param entityIndexCreatingAccessor  accessor that creates or removes the entity indexes of the collection
	 * @param catalogIndexCreatingAccessor accessor that creates or removes the catalog indexes
	 * @param schemaAccessor               supplies the current entity schema
	 * @param priceInternalIdSupplier      sequence assigning new price internal ids
	 * @param fullEntitySupplier           supplies the full entity body, needed when the entity changes its scope
	 * @param triggerRegistrySupplier      supplies the catalog registry of cross-entity expression triggers, or
	 *                                     `null` when cross-entity triggers are not evaluated
	 * @param localFacetTriggerSupplier    supplies the local facet expression trigger of a reference and scope, or
	 *                                     `null` when no local expression is evaluated
	 * @param crossEntitySchemaResolver    resolves an entity type to its schema across the catalog, or `null` to
	 *                                     resolve only this executor's own entity schema
	 * @param entityTypeClassifierResolver resolves an entity type name to its compact primary key and back
	 * @param usageRegistry                the usage counters of the collection written into
	 * @param catalogUsageRegistry         the usage counters of the catalog written into
	 * @param fulltextAnalyzerRegistry     the catalog-owned cache supplying each field's current compiled analysis
	 * @param catalogSchemaSupplier        supplies the current catalog schema
	 * @param normalizationResolver        the collection's resolver for new attribute index structures
	 * @param usageStatisticsTracking      whether the mutation counts the index-maintenance effort it costs
	 * @param missingHistogramValueBehavior what the withdrawal of a reference-histogram value the index does not hold
	 *                                      does - see {@link #missingHistogramValueBehavior}
	 * @param partitionRegistryWritten      TRUE when the executor writes the registry of single-owner partitions,
	 *                                      FALSE only for an executor writing as another owner of a partition - see
	 *                                      {@link #partitionRegistryWritten}
	 * @param partitionReservations         the reservations of the root mutation the executor belongs to, shared by
	 *                                      all its executors - see {@link PartitionReservations}
	 */
	private EntityIndexLocalMutationExecutor(
		@Nonnull WritableEntityStorageContainerAccessor containerAccessor,
		int entityPrimaryKey,
		@Nonnull IndexMaintainer<EntityIndexKey, EntityIndex> entityIndexCreatingAccessor,
		@Nonnull IndexMaintainer<CatalogIndexKey, CatalogIndex> catalogIndexCreatingAccessor,
		@Nonnull Supplier<EntitySchema> schemaAccessor,
		@Nonnull IntSupplier priceInternalIdSupplier,
		@Nonnull Supplier<Entity> fullEntitySupplier,
		@Nullable Supplier<CatalogExpressionTriggerRegistry> triggerRegistrySupplier,
		@Nullable BiFunction<String, Scope, FacetExpressionTrigger> localFacetTriggerSupplier,
		@Nullable Function<String, EntitySchemaContract> crossEntitySchemaResolver,
		@Nonnull EntityTypeClassifierResolver entityTypeClassifierResolver,
		@Nonnull SchemaCapabilityUsageRegistry usageRegistry,
		@Nonnull SchemaCapabilityUsageRegistry catalogUsageRegistry,
		@Nonnull FulltextAnalyzerRegistry fulltextAnalyzerRegistry,
		@Nonnull Supplier<CatalogSchemaContract> catalogSchemaSupplier,
		@Nonnull AttributeNormalizationResolver normalizationResolver,
		boolean usageStatisticsTracking,
		@Nonnull MissingHistogramValueBehavior missingHistogramValueBehavior,
		boolean partitionRegistryWritten,
		@Nonnull PartitionReservations partitionReservations
	) {
		this.containerAccessor = containerAccessor;
		this.entityPrimaryKey.add((anyType, anyPurpose) -> entityPrimaryKey);
		this.ownerPrimaryKey = entityPrimaryKey;
		this.entityIndexCreatingAccessor = entityIndexCreatingAccessor;
		this.catalogIndexCreatingAccessor = catalogIndexCreatingAccessor;
		this.schemaAccessor = schemaAccessor;
		this.priceInternalIdSupplier = priceInternalIdSupplier;
		this.entityType = schemaAccessor.get().getName();
		this.fullEntitySupplier = fullEntitySupplier;
		this.triggerRegistrySupplier = triggerRegistrySupplier;
		this.localFacetTriggerSupplier = localFacetTriggerSupplier;
		this.crossEntitySchemaResolver = crossEntitySchemaResolver;
		this.entityTypeClassifierResolver = entityTypeClassifierResolver;
		this.usageRegistry = usageRegistry;
		this.catalogUsageRegistry = catalogUsageRegistry;
		this.fulltextAnalyzerRegistry = fulltextAnalyzerRegistry;
		this.catalogSchemaSupplier = catalogSchemaSupplier;
		this.normalizationResolver = normalizationResolver;
		this.usageStatisticsTracking = usageStatisticsTracking;
		this.missingHistogramValueBehavior = missingHistogramValueBehavior;
		this.partitionRegistryWritten = partitionRegistryWritten;
		this.partitionReservations = partitionReservations;
	}

	/**
	 * Returns TRUE when this executor writes the registry of single-owner partitions - FALSE only for an executor
	 * writing as another owner of a partition, see {@link #partitionRegistryWritten}.
	 *
	 * @return TRUE when the registry is written
	 */
	boolean isPartitionRegistryWritten() {
		return this.partitionRegistryWritten;
	}

	/**
	 * Returns what the withdrawal of a reference-histogram value does when the index does not hold the value for the
	 * owner - see {@link #missingHistogramValueBehavior}.
	 *
	 * @return the behavior on a missing histogram value
	 */
	@Nonnull
	MissingHistogramValueBehavior getMissingHistogramValueBehavior() {
		return this.missingHistogramValueBehavior;
	}

	/**
	 * Remembers a partition of a reference whose partitions may be virtual that this mutation has just left with one
	 * owner of two (2 -> 1), so that {@link #applyChanges()} demotes it. A partition remembered already is not
	 * remembered twice.
	 *
	 * @param partition the partition left with one owner
	 */
	void addPartitionLeftWithOneOwner(@Nonnull ReferencePartition partition) {
		if (this.partitionsLeftWithOneOwner == null) {
			this.partitionsLeftWithOneOwner = new ArrayList<>(2);
		} else {
			for (final ReferencePartition remembered : this.partitionsLeftWithOneOwner) {
				if (remembered.getPrimaryKey() == partition.getPrimaryKey()) {
					return;
				}
			}
		}
		this.partitionsLeftWithOneOwner.add(partition);
	}

	/**
	 * Returns the primary key of the entity this executor mutates - the owner of every reference it indexes - whatever
	 * primary key the indexes are currently written with (see {@link #getPrimaryKeyToIndex(IndexType, Target)}).
	 *
	 * @return the primary key of the mutated entity
	 */
	int getOwnerPrimaryKey() {
		return this.ownerPrimaryKey;
	}

	/**
	 * Creates an executor that writes as another entity of this collection - another owner of a reference partition -
	 * into the indexes it is handed, and into nothing else. It reads the other entity's data as the root mutation sees
	 * it (see {@link WritableEntityStorageContainerAccessor#getAccessorOfOtherEntity(int)}), so the indexes receive
	 * that entity's state and never this one's, and it is isolated from everything the entity mutation running it
	 * keeps:
	 *
	 * - it acquires no index - every entity or catalog index acquisition fails, so a write that would reach beyond the
	 *   indexes handed to it surfaces instead of joining this mutation's indexes, their persistence or their sweep;
	 * - it counts no usage, assigns no price identifier and resolves no full entity;
	 * - it vacates no partition and brings no owner into one, so it refuses the reservations of the root mutation;
	 * - it writes no registry of single-owner partitions (see {@link #isPartitionRegistryWritten()});
	 * - it keeps its own bookkeeping, which nothing applies or commits.
	 *
	 * It is the executor that writes a partition's existing owner into the partition when the partition is built
	 * anew (see {@link ReferenceIndexMutator#populatePartitionWithOwner}).
	 *
	 * The executor of an owner the root mutation does not mutate is created once and handed out again on every later
	 * call: the owner cannot change while the root mutation runs, so neither can anything the executor derives from its
	 * data, and the populations of many partitions with one owner share one executor. Whether the owner is mutated is
	 * asked on every call, before the remembered executor is considered - an owner the root mutation has started
	 * mutating since gets a new executor reading its staged state, never again the remembered one, which is forgotten.
	 * The executor of an owner being mutated is never remembered: its state goes on changing.
	 *
	 * @param ownerPrimaryKey the primary key of the other entity
	 * @return the executor writing as the other entity
	 */
	@Nonnull
	EntityIndexLocalMutationExecutor createExecutorOfOtherOwner(int ownerPrimaryKey) {
		if (this.containerAccessor.isOtherEntityInFlight(ownerPrimaryKey)) {
			if (this.otherOwnerExecutors != null) {
				this.otherOwnerExecutors.remove(ownerPrimaryKey);
			}
			return newExecutorOfOtherOwner(ownerPrimaryKey);
		}
		if (this.otherOwnerExecutors == null) {
			this.otherOwnerExecutors = new IntObjectHashMap<>(4);
		}
		EntityIndexLocalMutationExecutor executor = this.otherOwnerExecutors.get(ownerPrimaryKey);
		if (executor == null) {
			executor = newExecutorOfOtherOwner(ownerPrimaryKey);
			this.otherOwnerExecutors.put(ownerPrimaryKey, executor);
		}
		return executor;
	}

	/**
	 * Creates a new executor writing as another entity of this collection - see
	 * {@link #createExecutorOfOtherOwner(int)}, which decides whether a remembered one is handed out instead.
	 *
	 * @param ownerPrimaryKey the primary key of the other entity
	 * @return the new executor writing as the other entity
	 */
	@Nonnull
	private EntityIndexLocalMutationExecutor newExecutorOfOtherOwner(int ownerPrimaryKey) {
		return new EntityIndexLocalMutationExecutor(
			this.containerAccessor.getAccessorOfOtherEntity(ownerPrimaryKey),
			ownerPrimaryKey,
			new RefusingIndexMaintainer<>(ownerPrimaryKey),
			new RefusingIndexMaintainer<>(ownerPrimaryKey),
			this.schemaAccessor,
			() -> {
				throw new GenericEvitaInternalError(
					"The executor writing as entity " + ownerPrimaryKey + " must not assign a price identifier!"
				);
			},
			() -> {
				throw new GenericEvitaInternalError(
					"The executor writing as entity " + ownerPrimaryKey + " must not resolve the full entity!"
				);
			},
			this.triggerRegistrySupplier,
			this.localFacetTriggerSupplier,
			this.crossEntitySchemaResolver,
			this.entityTypeClassifierResolver,
			this.usageRegistry,
			this.catalogUsageRegistry,
			this.fulltextAnalyzerRegistry,
			this.catalogSchemaSupplier,
			this.normalizationResolver,
			false,
			this.missingHistogramValueBehavior,
			false,
			PartitionReservations.REFUSING
		);
	}

	/**
	 * Returns the scope of the current entity. If the scope has already been retrieved and memoized, it returns the
	 * memoized value. Otherwise, it fetches the scope from the main entity storage part, memoizes it, and returns it.
	 *
	 * During a `SetEntityScopeMutation` the memoized value is intentionally flipped to the target scope mid-transition
	 * (after removal from the source scope, before insertion into the target) so scope-sensitive gates consulted while
	 * re-indexing observe the target scope.
	 *
	 * @return The scope of the current entity.
	 */
	@Nonnull
	public Scope getScope() {
		if (this.memoizedScope == null) {
			this.memoizedScope = this.containerAccessor.getEntityStoragePart(
					this.entityType,
					getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING),
					EntityExistence.MUST_EXIST
				)
				.getScope();
		}
		return this.memoizedScope;
	}

	/**
	 * Re-points the memoized scope of the active entity. Must be called during a scope transition after the entity has
	 * been removed from the old scope's indexes and before it is re-added to the new scope's indexes, so that
	 * scope-sensitive gates consulted while re-indexing into the target scope observe the target scope. Calling this at
	 * the wrong moment leaves the executor pointing at the wrong indexes for the remainder of the batch.
	 *
	 * When the upsert moves an existing entity, this also drops the memoized representative keys and the existing-data
	 * factory built from them: both were derived before the move, so indexing in the target scope derives them again.
	 *
	 * @param scope the new scope of the active entity
	 */
	public void setMemoizedScope(@Nonnull Scope scope) {
		this.memoizedScope = scope;
		if (this.changingExistingEntityScope && !this.memoizedRepresentativeAttributes.isEmpty()) {
			this.memoizedRepresentativeAttributes.clear();
			this.storagePartExistingDataFactory = null;
		}
	}

	/**
	 * Tells this executor that the upsert moves an existing entity to another scope, so its references enter the
	 * destination under the partition keys of their rows as they are at the move. Must be called before the first local
	 * mutation.
	 */
	public void prepareScopeChange() {
		this.changingExistingEntityScope = true;
	}

	/**
	 * Returns the full entity body as of now, resolved via the supplier installed at construction. This executor
	 * receives each local mutation before the {@link ContainerizedLocalMutationExecutor} applies it to the storage
	 * parts, so the body reflects every local mutation of the active batch that precedes the one being dispatched, and
	 * not that one: a scope change finds the entity in the scope it is leaving, and a second scope change in one batch
	 * finds the entity where the first one left it. Required by scope-change processing, which needs the full entity
	 * state to capture pre-mutation attribute values and to drive the `removeEntityFromIndexes` /
	 * `addEntityToIndexes` calls.
	 *
	 * @return the full entity body after the local mutations preceding the one being dispatched
	 */
	@Nonnull
	public Entity getFullEntity() {
		return this.fullEntitySupplier.get();
	}

	/**
	 * Returns the entity type name (`EntitySchemaContract#getName`). Stable across the lifetime
	 * of this executor — captured at construction from the schema accessor.
	 *
	 * @return the entity type name
	 */
	@Nonnull
	public String getEntityType() {
		return this.entityType;
	}

	/**
	 * Returns the catalog's analyzer registry, which supplies the compiled analysis of each fulltext field this
	 * mutation writes.
	 *
	 * @return the analyzer registry
	 */
	@Nonnull
	public FulltextAnalyzerRegistry getFulltextAnalyzerRegistry() {
		return this.fulltextAnalyzerRegistry;
	}

	/**
	 * Returns the catalog schema current at this write, rather than the schema captured at executor construction.
	 *
	 * @return the current schema with fulltext definitions and resources
	 */
	@Nonnull
	public CatalogSchemaContract getCatalogSchema() {
		return this.catalogSchemaSupplier.get();
	}

	/**
	 * Fan-out helper used by handlers whose work is intrinsically per-reference (facets, sortable
	 * compounds — keyed by individual reference key). Thin wrapper around
	 * `ReferenceIndexMutator.forEachReferenceIndex` so the handler call site spells out the
	 * `IterationPath` exactly once and never reaches into the static method directly.
	 *
	 * @param indexType                 minimum reference-index level required for a reference to qualify; must be
	 *                                  {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}
	 * @param consumer                  callback invoked for each qualifying reference
	 * @param referencePredicate        additional predicate applied after the schema-level filter
	 * @param referencePresenceExpected whether the referenced/group primary key is expected to be
	 *                                  present in the index when resolving the representative key
	 * @param path                      which path(s) to traverse
	 * @param writeKind                 whether the consumer may put content into the partitions or only takes content
	 *                                  out of them - see {@link PartitionWriteKind}
	 */
	public void fanOutPerReference(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull ReferenceIndexConsumer consumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull ReferenceIndexMutator.IterationPath path,
		@Nonnull PartitionWriteKind writeKind
	) {
		assertPartitioningFanOut(indexType);
		ReferenceIndexMutator.forEachReferenceIndex(
			indexType, this, consumer, referencePredicate, referencePresenceExpected, path, writeKind
		);
	}

	/**
	 * Fans out the write, using the selected partitions of same-target duplicate rows.
	 *
	 * @param indexType minimum reference-index level, which must be `FOR_FILTERING_AND_PARTITIONING`
	 * @param consumer callback for each qualifying reference
	 * @param referencePredicate additional filter after the schema-level check
	 * @param referencePresenceExpected whether the reference must already exist
	 * @param path entity, group or both iteration paths
	 * @param writeKind whether the write can add to a partition or only remove from it
	 * @param duplicateTarget target whose duplicate rows use their selected partition, or `null`
	 */
	public void fanOutPerReference(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull ReferenceIndexConsumer consumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull ReferenceIndexMutator.IterationPath path,
		@Nonnull PartitionWriteKind writeKind,
		@Nullable ReferenceKey duplicateTarget
	) {
		assertPartitioningFanOut(indexType);
		ReferenceIndexMutator.forEachReferenceIndex(
			indexType, this, consumer, referencePredicate, referencePresenceExpected, path, writeKind,
			duplicateTarget, null
		);
	}

	/**
	 * Fan-out helper used by handlers whose work is entity-scoped relative to the (possibly
	 * shared) reduced index: entity-level attribute cardinality, set-semantic price leaves,
	 * locale tracking. Thin wrapper around `ReferenceIndexMutator.forEachUniqueReferenceIndex`
	 * with explicit `IterationPath` at the call site.
	 *
	 * @param indexType                 minimum reference-index level required for a reference to qualify; must be
	 *                                  {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}
	 * @param consumer                  callback invoked at most once per unique target index
	 * @param referencePredicate        additional predicate applied after the schema-level filter
	 * @param referencePresenceExpected whether the referenced/group primary key is expected to be
	 *                                  present in the index when resolving the representative key
	 * @param path                      which path(s) to traverse
	 * @param writeKind                 whether the consumer may put content into the partitions or only takes content
	 *                                  out of them - see {@link PartitionWriteKind}
	 */
	public void fanOutUniquePerIndex(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull ReferenceIndexConsumer consumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull ReferenceIndexMutator.IterationPath path,
		@Nonnull PartitionWriteKind writeKind
	) {
		assertPartitioningFanOut(indexType);
		ReferenceIndexMutator.forEachUniqueReferenceIndex(
			indexType, this, consumer, referencePredicate, referencePresenceExpected, path, writeKind
		);
	}

	/**
	 * Verifies that a fan-out helper was called with the only index type its generic write consumers support.
	 * Every handler fans out into the reduced indexes of references indexed for partitioning only - the partitions
	 * of a reference indexed for filtering must never reach the generic write consumers.
	 *
	 * @param indexType the reference-index level requested by the caller
	 * @throws GenericEvitaInternalError when the level is not
	 *                                                         {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}
	 */
	private static void assertPartitioningFanOut(@Nonnull ReferenceIndexType indexType) {
		Assert.isPremiseValid(
			indexType == ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING,
			() -> "Fan-out below FOR_FILTERING_AND_PARTITIONING is not supported, got `" + indexType + "`!"
		);
	}

	/**
	 * Returns `true` if facet expression triggers are installed, meaning that mutations should
	 * re-evaluate facet indexing expressions. The supplier is set at construction time and its
	 * presence signals that the catalog uses conditional facet indexing. When this method returns
	 * `false`, all facet re-evaluation calls can be skipped because no expressions exist
	 * to evaluate.
	 *
	 * @return `true` if facet expression re-evaluation is enabled
	 */
	public boolean hasFacetExpressionTriggers() {
		return this.localFacetTriggerSupplier != null;
	}

	/**
	 * Returns the catalog expression trigger registry if available, or `null` if the catalog does
	 * not use conditional bucket/histogram indexing. Encapsulates both the supplier presence check
	 * and the supplier invocation, so that call sites need only a single null check. When this
	 * method returns `null`, all histogram re-evaluation and cross-entity trigger checks can be
	 * skipped because no registry exists to query.
	 *
	 * @return the registry, or `null` if expression trigger processing is disabled
	 */
	@Nullable
	public CatalogExpressionTriggerRegistry getCatalogExpressionTriggerRegistry() {
		return this.triggerRegistrySupplier != null ? this.triggerRegistrySupplier.get() : null;
	}

	/**
	 * Defers an expression re-evaluation action to be executed after the corresponding storage write
	 * completes. This ensures that expression evaluation reads updated attribute/associated data values
	 * from storage, not stale pre-mutation values. The action runs in {@link #executeDeferredReEvaluations()}, at
	 * the end of the phase or before a scope change of the entity, whichever comes first - always in the scope
	 * the entity was in when the action was queued. Used for facet expression re-evaluations.
	 *
	 * @param action the re-evaluation action to defer
	 */
	public void deferExpressionReEvaluation(@Nonnull Runnable action) {
		if (this.deferredExpressionReEvaluations == null) {
			this.deferredExpressionReEvaluations = new ArrayList<>(4);
		}
		this.deferredExpressionReEvaluations.add(action);
	}

	/**
	 * Returns the reduced indexes the currently processed entity belongs to, computing them through
	 * `factory` on first use and reusing that answer for the rest of the run of the deferred re-evaluations.
	 *
	 * The deferred re-evaluations queued between two {@link #executeDeferredReEvaluations()} calls run inside
	 * the later one, after the storage write and in one scope, so the entity's reference set - and hence the set
	 * of reduced indexes holding it - is identical for all of them. Without this memo each queued action re-walks
	 * every reference of the entity, which is quadratic in the number of reference mutations: an entity carrying
	 * thirty conditionally faceted references walked its references thirty times over.
	 *
	 * The memo is dropped at the end of each such call, so implicit mutations that add references in a later
	 * phase get a freshly resolved list, and actions run after a scope change resolve the indexes of the new scope.
	 *
	 * @param factory computes the list when the memo is empty
	 * @return the reduced indexes holding the entity being processed
	 */
	@Nonnull
	public List<ReferenceIndexMutator.OwnerReducedIndex> getOrComputeOwnerReducedIndexes(
		@Nonnull Supplier<List<ReferenceIndexMutator.OwnerReducedIndex>> factory
	) {
		if (this.deferredOwnerReducedIndexes == null) {
			this.deferredOwnerReducedIndexes = factory.get();
		}
		return this.deferredOwnerReducedIndexes;
	}

	/**
	 * Returns the local {@link FacetExpressionTrigger} for the given reference name and scope, or `null` if no
	 * expression is defined for that combination. Delegates directly to the underlying supplier — the lookup is
	 * O(1) (three map gets in {@link CatalogExpressionTriggerRegistry#getLocalTrigger}).
	 *
	 * Callers that iterate sorted references should cache the result themselves across consecutive references
	 * of the same type (see `reEvaluateFacetExpressionsInAllIndexes` and `indexAllFacets` in
	 * {@link ReferenceIndexMutator}).
	 *
	 * @param referenceName the name of the reference to look up
	 * @param scope         the scope to look up
	 * @return the trigger, or `null` if no expression is defined or the trigger supplier is not installed
	 */
	@Nullable
	public FacetExpressionTrigger getTriggerFor(@Nonnull String referenceName, @Nonnull Scope scope) {
		return this.localFacetTriggerSupplier == null
			? null
			: this.localFacetTriggerSupplier.apply(referenceName, scope);
	}

	/**
	 * Returns the local histogram triggers for the given reference name and current scope. Delegates to
	 * the trigger registry supplier. Returns an empty collection if no trigger registry or no histogram
	 * triggers are defined for the given reference.
	 *
	 * @param referenceName the name of the reference to look up
	 * @param scope         the scope to look up
	 * @return histogram triggers (empty collection if none defined, never null)
	 */
	@Nonnull
	public Collection<HistogramExpressionTrigger> getLocalHistogramTriggers(
		@Nonnull String referenceName,
		@Nonnull Scope scope
	) {
		final CatalogExpressionTriggerRegistry registry = getCatalogExpressionTriggerRegistry();
		if (registry == null) {
			return Collections.emptyList();
		}
		return registry.getLocalHistogramTriggers(this.entityType, referenceName, scope);
	}

	/**
	 * Returns a schema resolver function that maps entity type names to their schemas. Used by
	 * {@link ExpressionIndexTrigger#evaluate} for resolving entity schemas during expression evaluation.
	 *
	 * When a cross-entity schema resolver was provided at construction time, it is used to resolve schemas
	 * for entity types other than this executor's own entity type. For the owner entity type, the local
	 * schema accessor is always used to ensure the most up-to-date schema is returned. When no cross-entity
	 * resolver was provided, the resolver falls back to always returning the owner entity schema (which is
	 * only correct for local-only expressions that do not access referenced or group entity data).
	 *
	 * @return a function resolving entity type name to entity schema
	 */
	@Nonnull
	public Function<String, EntitySchemaContract> getSchemaResolver() {
		if (this.crossEntitySchemaResolver != null) {
			return entityType -> this.entityType.equals(entityType)
				? this.schemaAccessor.get()
				: this.crossEntitySchemaResolver.apply(entityType);
		}
		return entityType -> this.schemaAccessor.get();
	}

	/**
	 * Returns list of engine-internal index mutations that were detected during processing of the given
	 * input mutations. This method is the index-executor analogue of
	 * {@link ConsistencyCheckingLocalMutationExecutor#popImplicitMutations}.
	 *
	 * Iterates `inputMutations` to find {@link AttributeMutation} instances, consults the
	 * {@link CatalogExpressionTriggerRegistry} for each mutated attribute name, and produces
	 * {@link ReevaluateExpressionMutation} envelopes for cross-entity dispatch. For entity
	 * removals, all registered triggers fire without per-attribute filtering.
	 *
	 * No old-vs-new value comparison is performed — any attribute mutation on a trigger-registered
	 * attribute fires the trigger. This is safe over-firing: the target-side executor performs
	 * idempotent operations, so unnecessary triggers result in a no-op rather than incorrect state.
	 *
	 * `implicitMutations` are the local mutations synthesised from `inputMutations` by
	 * `ContainerizedLocalMutationExecutor#popImplicitMutations` — a defaulted attribute is as capable of
	 * invalidating another collection's histogram as one the caller wrote. They are joined to the input list
	 * only *after* the registry check, so a catalog that declares no expression trigger — the overwhelming
	 * majority — pays no allocation for a feature it does not use.
	 *
	 * @param inputMutations    list of local mutations that were applied
	 * @param implicitMutations local mutations derived from them, or `null` when none were generated
	 * @return index mutations to dispatch to target collections
	 */
	@Nonnull
	public IndexImplicitMutations popIndexImplicitMutations(
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nullable LocalMutation<?, ?>[] implicitMutations
	) {
		// early return if no registry
		final CatalogExpressionTriggerRegistry registry = getCatalogExpressionTriggerRegistry();
		if (registry == null) {
			return EMPTY_INDEX_IMPLICIT_MUTATIONS;
		}
		final int entityPK = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.NEW);

		// branch: entity removal fires all entity-level attribute triggers without per-attribute comparison
		if (this.containerAccessor.isEntityRemovedEntirely()) {
			return buildRemovalMutations(registry, entityPK);
		}

		// branch: attribute change path — iterate input mutations directly
		return buildAttributeChangeMutations(
			registry, entityPK, concatLocalMutations(inputMutations, implicitMutations)
		);
	}

	/**
	 * Joins a batch's root local mutations with the implicit ones derived from it. Returns `first` itself
	 * when there is nothing to append, so the common case allocates nothing.
	 *
	 * @param first  the root batch's local mutations
	 * @param second the implicit local mutations derived from it, or `null` when none were generated
	 * @return the mutations trigger discovery should run over
	 */
	@Nonnull
	private static List<? extends LocalMutation<?, ?>> concatLocalMutations(
		@Nonnull List<? extends LocalMutation<?, ?>> first,
		@Nullable LocalMutation<?, ?>[] second
	) {
		if (second == null || second.length == 0) {
			return first;
		}
		final List<LocalMutation<?, ?>> combined = new ArrayList<>(first.size() + second.length);
		combined.addAll(first);
		combined.addAll(Arrays.asList(second));
		return combined;
	}

	/**
	 * Read-only sibling of {@link #popIndexImplicitMutations} used by `LocalMutationExecutorCollector`'s
	 * pre-pass to learn which cross-entity triggers a batch is *about to* fire, before any of it is applied.
	 *
	 * Only the trigger identities matter to the caller — the envelopes it returns carry no pre-mutation values
	 * (nothing has been captured yet) and are never dispatched. They are matched against the real envelopes
	 * later by {@link ReevaluateExpressionMutation}'s identity, which excludes both payload fields.
	 *
	 * The removal branch cannot be read off the container here (nothing has been applied), so the caller states
	 * it — and the two agree by construction, not by luck: {@link #popIndexImplicitMutations} branches on
	 * `containerAccessor.isEntityRemovedEntirely()`, which is a `final` field
	 * {@link ContainerizedLocalMutationExecutor} is built with from
	 * `entityMutation instanceof EntityRemoveMutation` at its single construction site in `EntityCollection`.
	 * That is the same expression the caller evaluates. **If that flag ever becomes dynamic, this peek must take
	 * the same signal instead of inferring it** — a disagreement would make the pre-pass capture a narrower
	 * trigger set than dispatch fires, and the uncaptured triggers would silently fall back to unrestricted
	 * histogram removal.
	 *
	 * Over-firing is harmless: a trigger that turns out not to fire simply leaves an unused entry.
	 *
	 * @param inputMutations the local mutations about to be applied
	 * @param entityRemoval  `true` when the batch removes the entity entirely
	 * @return the index mutations this batch is expected to produce
	 */
	@Nonnull
	public IndexImplicitMutations peekIndexImplicitMutations(
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		boolean entityRemoval
	) {
		final CatalogExpressionTriggerRegistry registry = getCatalogExpressionTriggerRegistry();
		if (registry == null) {
			return EMPTY_INDEX_IMPLICIT_MUTATIONS;
		}
		final int entityPK = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.NEW);
		return entityRemoval
			? buildRemovalMutations(registry, entityPK)
			: buildAttributeChangeMutations(registry, entityPK, inputMutations);
	}

	/**
	 * Prepares the necessary initial setup for the provided local mutations, ensuring
	 * appropriate indexes and configurations are in place for further processing. This
	 * initializes required components such as global indexes and sortable attribute compounds.
	 *
	 * @param localMutations the list of mutations that are applied locally; these mutations
	 *                       are used to make changes to the current state
	 */
	public void prepare(@Nonnull List<? extends LocalMutation<?, ?>> localMutations) {
		this.localMutations = localMutations;

		final EntityIndex globalIndex = getOrCreateIndex(new EntityIndexKey(EntityIndexType.GLOBAL, getScope()));
		final int recordId = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.NEW);
		final boolean created = globalIndex.insertPrimaryKeyIfMissing(recordId);
		if (created) {
			// we need to set-up all the entity compounds that rely on non-localized attributes
			// they will exist even if the attributes are not present (i.e. compounds contain only NULL values)
			final EntitySchema entitySchema = getEntitySchema();
			AttributeIndexMutator.insertInitialSuiteOfSortableAttributeCompounds(
				this,
				null,
				globalIndex,
				null,
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema),
				entitySchema,
				getStoragePartExistingDataFactory().getNormalizedEntityAttributeValueSupplier()
			);

			if (this.schemaAccessor.get().isWithHierarchy()) {
				setParent(
					this, globalIndex,
					getPrimaryKeyToIndex(IndexType.HIERARCHY_INDEX, Target.NEW),
					null
				);
			}
		}
	}

	/**
	 * Readies this executor for a further batch of the same entity: installs the batch as the lookahead the
	 * representative-attribute calculation peeks into, forgets the references the previous batch created, and evicts
	 * the memoized representative attributes of every reference target the batch touches - dropping the existing-data
	 * factory built over them when anything was evicted. One executor serves every batch of its entity within a root
	 * mutation, so values memoized for an earlier batch would otherwise describe a state the next batch changes.
	 * A touched target may be cached under a generic, temporary or assigned internal key; the eviction compares the
	 * reference name and target only, so it matches all three.
	 *
	 * @param localMutations the local mutations to apply in the next batch
	 */
	public void prepareFurtherBatch(@Nonnull List<? extends LocalMutation<?, ?>> localMutations) {
		this.localMutations = localMutations;
		this.createdReferences = null;
		if (localMutations.isEmpty() || this.memoizedRepresentativeAttributes.isEmpty()) {
			return;
		}
		final Set<ReferenceKey> affectedTargets = CollectionUtils.createHashSet(localMutations.size());
		for (final LocalMutation<?, ?> mutation : localMutations) {
			if (mutation instanceof ReferenceMutation<?> referenceMutation) {
				final ReferenceKey referenceKey = referenceMutation.getReferenceKey();
				affectedTargets.add(new ReferenceKey(referenceKey.referenceName(), referenceKey.primaryKey()));
			}
		}
		if (this.memoizedRepresentativeAttributes.keySet().removeIf(
			cached -> affectedTargets.contains(cached.referenceKey())
		)) {
			this.storagePartExistingDataFactory = null;
		}
	}

	@Override
	public void applyMutation(@Nonnull LocalMutation<?, ?> localMutation) {
		final GlobalEntityIndex globalIndex = (GlobalEntityIndex) getOrCreateIndex(
			new EntityIndexKey(EntityIndexType.GLOBAL, getScope())
		);
		dispatchViaRegistry(localMutation, globalIndex);
	}

	/**
	 * Captures the wildcard mutation type as a concrete `M` so the registry-returned handler can
	 * be invoked without an unchecked cast at the call site.
	 */
	private <M extends LocalMutation<?, ?>> void dispatchViaRegistry(
		@Nonnull M localMutation,
		@Nonnull GlobalEntityIndex globalIndex
	) {
		final LocalMutationHandler<M> handler = LocalMutationHandlerRegistry.resolve(localMutation);
		handler.apply(localMutation, this, globalIndex);
	}

	/**
	 * Finalizes this entity's index changes that can only be resolved once every local mutation for the entity
	 * has been applied: per-locale language upsert / removal, the full removal of the entity from the indexes
	 * (when it is removed entirely), demoting the partitions this mutation left with one owner of two in the
	 * registry of single-owner partitions, and the sweep of indexes that became empty.
	 *
	 * This work historically lived in {@code commit()}, but the collector invoked {@code commit()} from its
	 * {@code finish()} step in a way that bypassed rollback on failure, so a throw here produced a
	 * half-committed index. {@link io.evitadb.core.collection.LocalMutationExecutorCollector} now calls this
	 * method once at the end of the protected execution phase (before the commit / rollback decision and before
	 * the storage executor's promote), so any failure is caught and routed to the transaction-bound savepoint
	 * rollback; entity removal and the empty-index sweep run only after consistency checks and
	 * cross-entity index dispatch have already succeeded, exactly as before.
	 */
	@Override
	public void applyChanges() {
		final int primaryKeyToIndex = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.NEW);
		final LocaleWithScope[] entityAddedLocales = this.containerAccessor.getAddedLocales();
		final LocaleWithScope[] entityRemovedLocales = this.containerAccessor.getRemovedLocales();
		if (entityAddedLocales.length > 0 || entityRemovedLocales.length > 0) {
			final ExistingDataSupplierFactory existingAttributeFactory = getStoragePartExistingDataFactory();
			final EntitySchema entitySchema = getEntitySchema();
			for (LocaleWithScope localeWithScope : entityAddedLocales) {
				final EnumSet<LocaleScope> scope = localeWithScope.scope();
				final Locale locale = localeWithScope.locale();
				if (scope.contains(LocaleScope.ENTITY)) {
					upsertEntityLocale(locale, entitySchema, existingAttributeFactory);
				}
				if (scope.contains(LocaleScope.ATTRIBUTE)) {
					upsertEntityAttributeLocale(locale, entitySchema, existingAttributeFactory);
				}
			}
			for (LocaleWithScope localeWithScope : entityRemovedLocales) {
				final EnumSet<LocaleScope> scope = localeWithScope.scope();
				final Locale locale = localeWithScope.locale();
				if (scope.contains(LocaleScope.ENTITY)) {
					removeEntityLocale(locale, entitySchema, existingAttributeFactory);
				}
				if (scope.contains(LocaleScope.ATTRIBUTE)) {
					removeEntityAttributeLocale(locale, entitySchema, existingAttributeFactory);
				}
			}
		}

		if (this.containerAccessor.isEntityRemovedEntirely()) {
			// remove the entity itself from the indexes
			removeEntity(primaryKeyToIndex);
		}

		// the partitions this mutation left with one owner of two get their rows back in the registry of single-owner
		// partitions, filled with what each holds for its remaining owner - by now every owner the root mutation adds
		// to them or takes from them has been dispatched
		if (this.partitionsLeftWithOneOwner != null) {
			for (final ReferencePartition partition : this.partitionsLeftWithOneOwner) {
				VirtualReferencePartitionWriter.partitionLeftWithOneOwner(this, partition);
			}
			this.partitionsLeftWithOneOwner = null;
		}

		// one instant for the whole entity mutation, so a single upsert cannot stamp the indexes it touched with two
		// different moments
		final long now = System.currentTimeMillis();

		// count the index-maintenance effort this entity mutation cost, then remove all empty indexes after this
		// executor is committed
		for (EntityIndexKey accessedIndexKey : this.accessedIndexes) {
			final EntityIndex entityIndex = this.entityIndexCreatingAccessor.getIndexIfExists(accessedIndexKey);
			// an index acquired earlier in this mutation may already be gone - `removeEntity` above drops the indexes
			// an entirely removed entity emptied out
			if (entityIndex == null) {
				continue;
			}
			// counted once per index per entity mutation, never per attribute write, and counted for work performed
			// rather than work that survives - a rolled-back transaction still paid this maintenance
			final IndexActivity entityIndexActivity = entityIndex.getActivity();
			if (entityIndexActivity != null) {
				entityIndexActivity.recordUpdate(now);
			}
			// global live index is never removed and is always present (even if empty)
			if (!(accessedIndexKey.type() == EntityIndexType.GLOBAL && accessedIndexKey.scope() == Scope.LIVE)
				&& entityIndex.isEmpty()) {
				this.entityIndexCreatingAccessor.removeIndex(accessedIndexKey);
			}
		}

		// the catalog indexes this mutation maintained, if it maintained any globally-unique attribute at all
		if (this.accessedCatalogIndexes != null) {
			for (final CatalogIndex catalogIndex : this.accessedCatalogIndexes) {
				if (catalogIndex != null) {
					final IndexActivity catalogIndexActivity = catalogIndex.getActivity();
					if (catalogIndexActivity != null) {
						catalogIndexActivity.recordUpdate(now);
					}
				}
			}
		}

		// the schema capabilities this mutation maintained the indexes of - one increment each however many indexes
		// that took, and the same instant the indexes above were stamped with. Emptied on the way out so that a second
		// call could not count the same work twice
		if (this.touchedCapabilities != null) {
			for (SchemaCapabilityUsage touchedCapability : this.touchedCapabilities) {
				touchedCapability.recordUpdated(now);
			}
			this.touchedCapabilities.clear();
		}
		if (this.touchedElements != null) {
			this.touchedElements.clear();
		}
	}

	@Override
	public void commit() {
		// Index changes are finalized eagerly in applyChanges() during the protected execution phase of
		// LocalMutationExecutorCollector, so that a failure routes to the savepoint rollback instead of leaving
		// a half-committed index. On the index side commit() is therefore a pure no-op promote: the
		// transactional diff layer is published when the surrounding transaction commits.
		//
		// Note there is no per-executor rollback() counterpart: a failed entity mutation is reverted structurally
		// by the savepoint opened in LocalMutationExecutorCollector — the transactional diff-layer savepoint while
		// a transaction is active, the WarmUpSavepoint journal on the non-transactional warm-up path; the legacy
		// hand-written undo actions have been removed.
	}

	/**
	 * Runs the re-evaluations still queued at the end of the phase through {@link #executeDeferredReEvaluations()}.
	 * The storage writer must have processed every local mutation of the phase first, so that the expressions read
	 * the updated values.
	 */
	@Override
	public void finishLocalMutationExecutionPhase() {
		executeDeferredReEvaluations();
	}

	/**
	 * Executes deferred facet actions and adds each awaiting reference's final histogram values from current storage.
	 * Clears the recorded identities and drops the reduced indexes memoized for the run.
	 *
	 * Runs at the end of every local-mutation phase ({@link #finishLocalMutationExecutionPhase()}), and also before
	 * the entity changes its scope. Each action writes into the scope that was current when it was queued, while the
	 * scope change re-indexes the entity into the new scope from its stored body - so an action left queued past the
	 * scope change would write into the scope the entity has just left. Running the actions while the entity is still
	 * in that scope is equivalent to running them at the end of a phase that ended right before the scope change,
	 * because every local mutation preceding the scope change has already been written to the storage parts the
	 * actions read - the very parts the scope change re-indexes the entity from. The scope change then moves the state
	 * they produced, and the actions queued after it run in the new scope - before the next scope change, or at the
	 * end of the phase when there is none.
	 */
	public void executeDeferredReEvaluations() {
		try {
			if (this.deferredExpressionReEvaluations != null && !this.deferredExpressionReEvaluations.isEmpty()) {
				for (final Runnable action : this.deferredExpressionReEvaluations) {
					action.run();
				}
				this.deferredExpressionReEvaluations.clear();
			}
			addFinalHistogramValuesOfAwaitingReferences();
		} finally {
			if (this.referencesAwaitingFinalHistogramAdd != null) {
				this.referencesAwaitingFinalHistogramAdd.clear();
			}
			// dropped unconditionally: the next run may see a different reference set or scope, and a memo that
			// outlived its entity would silently write facets into another entity's partitions
			this.deferredOwnerReducedIndexes = null;
		}
	}

	/**
	 * Adds the final histogram values of every recorded reference once, using current storage and the current scope.
	 * Every recorded identity must resolve to an existing reference; removals cancel their recorded add beforehand.
	 */
	private void addFinalHistogramValuesOfAwaitingReferences() {
		if (this.referencesAwaitingFinalHistogramAdd == null || this.referencesAwaitingFinalHistogramAdd.isEmpty()) {
			return;
		}
		final Scope scope = getScope();
		final int ownerPK = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING);
		for (final HistogramReferenceIdentity identity : this.referencesAwaitingFinalHistogramAdd) {
			final ReferenceContract reference = identity.findReference(getReferencesStoragePart());
			if (reference == null || !reference.exists()) {
				throw new GenericEvitaInternalError(
					"Cannot perform final histogram add: " +
						describeReferenceForDiagnostics(identity, identity.internalPrimaryKey(), scope) +
						". The awaiting reference must exist in storage."
				);
			}
			final ReferenceKey referenceKey = reference.getReferenceKey();
			ReferenceIndexMutator.addHistogramToIndex(
				this, referenceKey, extractActiveGroupPrimaryKey(reference), ownerPK,
				getStoragePartExistingDataFactory().getNormalizedReferenceAttributeValueSupplier(referenceKey),
				scope
			);
		}
	}

	@Nonnull
	public CatalogIndex getCatalogIndex(@Nonnull Scope scope) {
		final CatalogIndex catalogIndex = this.catalogIndexCreatingAccessor.getOrCreateIndex(
			new CatalogIndexKey(scope)
		);
		if (this.accessedCatalogIndexes == null) {
			this.accessedCatalogIndexes = new CatalogIndex[SCOPE_COUNT];
		}
		// remember the acquisition rather than counting it here — see the field's javadoc for why it is deduplicated
		this.accessedCatalogIndexes[scope.ordinal()] = catalogIndex;
		return catalogIndex;
	}

	/**
	 * Returns the entity type name ↔ compact primary key resolver backed by the current catalog snapshot. Threaded into
	 * the global unique index by {@link AttributeIndexMutator} so the index can decode the entity type stored inside its
	 * packed tuples without holding a catalog back-reference.
	 *
	 * @return the entity type classifier resolver
	 */
	@Nonnull
	public EntityTypeClassifierResolver getEntityTypeClassifierResolver() {
		return this.entityTypeClassifierResolver;
	}

	/**
	 * Reports that this entity mutation maintained an attribute's ordinary indexes in the given scope.
	 *
	 * Callers report **every** time they touch the attribute — once per index the write fans out over — and this
	 * method throws away all but the first, because the number being accumulated is *"entity mutations that touched
	 * the element"* and not *"physical index operations performed"*. The fan-out width is a legitimately different
	 * metric and the per-index counters are where it is visible; see {@link SchemaCapabilityUsage} for why the two
	 * must not be conflated.
	 *
	 * The attribute's flags in that scope determine the counters. A unique attribute also counts as `FILTERABLE`
	 * because queries can filter by its uniqueness index. The fulltext mutator reports `SEARCHABLE` independently
	 * through {@link #reportSearchableFieldTouched}.
	 *
	 * Nothing is incremented here: the holders are only collected, and {@link #applyChanges()} increments them once,
	 * with the instant it stamps the touched indexes with.
	 *
	 * # The globally-unique attribute is counted twice, on purpose
	 *
	 * A globally-unique attribute is maintained in the collection's own indexes **and** in the catalog's
	 * {@link CatalogIndex}, and it is declared by the catalog schema rather than by this collection's. It therefore
	 * lands in both registries: the collection's, because writing this entity did maintain that collection's indexes,
	 * and the catalog's, because that is where a reader asking *"is this global attribute worth its uniqueness
	 * index?"* looks - and where the request of a query that named no collection at all was counted.
	 *
	 * @param containerName   name of the reference declaring the attribute, or null when the entity declares it - take
	 *                        this from {@link AttributeAndCompoundSchemaProvider#getContainerName()} and never from
	 *                        the reference schema of the index being written, which for an entity attribute is
	 *                        whichever reference owns the reduced index
	 * @param attributeSchema the attribute whose indexes were maintained
	 * @param scope           the scope of the index that was maintained
	 */
	public void reportAttributeTouched(
		@Nullable String containerName,
		@Nonnull AttributeSchemaContract attributeSchema,
		@Nonnull Scope scope
	) {
		final String attributeName = attributeSchema.getName();
		if (!markTouched(ElementKind.ATTRIBUTE, containerName, attributeName, null, scope)) {
			return;
		}
		final boolean unique = attributeSchema.isUniqueInScope(scope);
		if (unique || attributeSchema.isFilterableInScope(scope)) {
			rememberCapability(
				new SchemaCapabilityKey(
					ElementKind.ATTRIBUTE, containerName, attributeName, Capability.FILTERABLE, scope
				)
			);
		}
		if (attributeSchema.getAcceleratorsInScope(scope).contains(AttributeFilterAccelerator.SUBSTRING_SEARCH)) {
			// filed as its own row rather than folded into FILTERABLE, and unconditionally on the filterable flag
			// beside it, because `SchemaCapabilityUsageRegistry#declaresCapability` mints the row on exactly this
			// test - the two must agree, or the seeded row would report an update count of zero by construction and
			// read as "nothing maintains this accelerator, drop it"
			rememberCapability(
				new SchemaCapabilityKey(
					ElementKind.ATTRIBUTE, containerName, attributeName, Capability.SUBSTRING_ACCELERATED, scope
				)
			);
		}
		if (attributeSchema.isSortableInScope(scope)) {
			rememberCapability(
				new SchemaCapabilityKey(ElementKind.ATTRIBUTE, containerName, attributeName, Capability.SORTABLE, scope)
			);
		}
		if (unique) {
			rememberCapability(
				new SchemaCapabilityKey(ElementKind.ATTRIBUTE, containerName, attributeName, Capability.UNIQUE, scope)
			);
		}
		if (containerName == null && attributeSchema instanceof GlobalAttributeSchemaContract globalAttributeSchema
			&& globalAttributeSchema.isUniqueGloballyInScope(scope)
		) {
			// the catalog's copy of the same event - resolved from the catalog registry and deduplicated by the very
			// same `markTouched` call above, since a global attribute is one element however many indexes carry it
			rememberCatalogCapability(
				new SchemaCapabilityKey(ElementKind.ATTRIBUTE, null, attributeName, Capability.FILTERABLE, scope)
			);
			rememberCatalogCapability(
				new SchemaCapabilityKey(ElementKind.ATTRIBUTE, null, attributeName, Capability.UNIQUE, scope)
			);
		}
	}

	/**
	 * Tells whether this entity mutation collects maintenance counters - the `server.usageStatisticsTracking` switch,
	 * fixed when the executor is built. {@link FulltextIndexMutator} asks before the value lookups and comparisons of
	 * attributes and reference attributes that serve only the usage report.
	 *
	 * @return true when the mutation tracks usage statistics
	 */
	public boolean isUsageStatisticsTracking() {
		return this.usageStatisticsTracking;
	}

	/**
	 * Reports that this entity mutation changed what the collection's fulltext index holds for a searchable field - an
	 * attribute of the entity or of a reference, or associated data. {@link FulltextIndexMutator} reports a changed
	 * indexed value, and every value it indexes or unindexes as the entity enters or leaves a scope. The report is
	 * deduplicated per field and scope within the entity mutation. The fulltext mutator reports independently of
	 * ordinary attribute indexing, so a field is counted even when it has no filter or sort index.
	 *
	 * @param field field whose indexed value changed, with the declaring reference when applicable
	 * @param scope scope of the fulltext index that changed
	 */
	public void reportSearchableFieldTouched(@Nonnull FulltextFieldKey field, @Nonnull Scope scope) {
		if (!this.usageStatisticsTracking) {
			return;
		}
		final ElementKind kind = SchemaCapabilityKey.elementKindOf(field);
		if (markTouched(kind, field.referenceName(), field.name(), Capability.SEARCHABLE, scope)) {
			rememberCapability(
				new SchemaCapabilityKey(kind, field.referenceName(), field.name(), Capability.SEARCHABLE, scope)
			);
		}
	}

	/**
	 * Reports that this entity mutation maintained a sortable attribute compound's sort index, in the given scope.
	 * Deduplicated per entity mutation exactly like {@link #reportAttributeTouched}, which matters more here than
	 * there: a compound is rebuilt once per constituent attribute written and once per index it lives in.
	 *
	 * @param containerName name of the reference declaring the compound, or null when the entity declares it - see
	 *                      {@link #reportAttributeTouched} for where to take it from
	 * @param compoundName  name of the compound whose sort index was maintained
	 * @param scope         the scope of the index that was maintained
	 */
	public void reportSortableCompoundTouched(
		@Nullable String containerName,
		@Nonnull String compoundName,
		@Nonnull Scope scope
	) {
		if (markTouched(ElementKind.SORTABLE_COMPOUND, containerName, compoundName, null, scope)) {
			rememberCapability(SchemaCapabilityKey.sortableCompound(containerName, compoundName, scope));
		}
	}

	/**
	 * Reports that this entity mutation maintained the indexes a **reference's own** flags cost, in the given scope -
	 * the reduced entity indexes `indexed()` creates, the facet index `faceted()` adds to them, and the bucketed
	 * histogram `bucketed()` adds on top.
	 *
	 * Deduplicated per entity mutation exactly like {@link #reportAttributeTouched}, which matters here for the same
	 * reason it matters for a compound: a single upsert may write several references of the same name - one per
	 * referenced entity - and each of them maintains the same schema flags.
	 *
	 * Nothing is reported for a reference that is not indexed in this scope, because then none of the three indexes
	 * exists to be maintained. That is also why `INDEXED` needs no flag test of its own once past the guard.
	 *
	 * `BUCKETED` is tested through {@link SchemaCapabilityUsageRegistry#maintainsHistogramIn} rather than through the
	 * bare `bucketed()` flag, so that this site agrees with the two that seed and prune the same row.
	 *
	 * @param referenceSchema the reference whose indexes were maintained
	 * @param scope           the scope of the index that was maintained
	 */
	public void reportReferenceTouched(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		// `isIndexedReferenceForFiltering` rather than `isIndexedInScope`: the two decide the same fact, but the
		// former reads `getReferenceIndexType`, which `ReflectedReferenceSchema` does not override and so cannot
		// throw for a reflected reference whose target is not attached yet. The bulk indexing paths guard with the
		// same accessor, so this site cannot fail on a reference they were willing to hand it
		if (!ReferenceIndexMutator.isIndexedReferenceForFiltering(referenceSchema, scope)) {
			return;
		}
		final String referenceName = referenceSchema.getName();
		if (!markTouched(ElementKind.REFERENCE, null, referenceName, null, scope)) {
			return;
		}
		rememberCapability(SchemaCapabilityKey.reference(referenceName, Capability.INDEXED, scope));
		// readability checked rather than assumed: `isFacetedInScope` throws for a reflected reference that inherits
		// the flag from a target not attached yet, and the bulk unindex path reaches here guarded only by an
		// index-type test that tolerates exactly that state. Reporting nothing is the right answer for a reference
		// whose faceting cannot even be determined
		if (SchemaCapabilityUsageRegistry.isReadable(
				referenceSchema, ReflectedReferenceSchemaContract::isFacetedInherited
			) && referenceSchema.isFacetedInScope(scope)
		) {
			rememberCapability(SchemaCapabilityKey.reference(referenceName, Capability.FACETED, scope));
		}
		// the same predicate the registry seeds and prunes by, deliberately shared rather than restated: a histogram
		// declared without a value expression is never maintained, so filing it here would mint a row claiming
		// maintenance that never happened - and one the next alignment would then drop again
		if (SchemaCapabilityUsageRegistry.maintainsHistogramIn(referenceSchema, scope)) {
			rememberCapability(SchemaCapabilityKey.reference(referenceName, Capability.BUCKETED, scope));
		}
	}

	/**
	 * Reports that this entity mutation maintained one of the two indexes the **entity itself** declares - its
	 * hierarchy placement or its prices.
	 *
	 * This deduplicates **per capability** because both flags
	 * belong to the same element - the entity - but are maintained by different mutators reacting to different
	 * mutations, so an element-level entry would let whichever ran first swallow the other. See
	 * {@link TouchedSchemaElement}.
	 *
	 * @param capability which of the entity's own flags was maintained - `HIERARCHY_INDEXED` or `PRICE_INDEXED`
	 * @param scope      the scope of the index that was maintained
	 */
	public void reportEntityCapabilityTouched(
		@Nonnull Capability capability,
		@Nonnull Scope scope
	) {
		final EntitySchema entitySchema = getEntitySchema();
		// no `default` branch on purpose: a future entity-level flag must fail to compile here rather than go
		// uncounted, and a flag that belongs to some other element must not be silently accepted
		final boolean maintained = switch (capability) {
			case HIERARCHICAL -> entitySchema.isHierarchyIndexedInScope(scope);
			case PRICED -> entitySchema.isPriceIndexedInScope(scope);
			case FILTERABLE, SUBSTRING_ACCELERATED, SORTABLE, UNIQUE, FACETED, INDEXED, BUCKETED, SEARCHABLE ->
				throw new GenericEvitaInternalError(
					"Entity `" + entitySchema.getName() + "` cannot carry capability " + capability + " directly."
				);
		};
		if (!maintained) {
			return;
		}
		final String entityType = entitySchema.getName();
		if (markTouched(ElementKind.ENTITY, null, entityType, capability, scope)) {
			rememberCapability(SchemaCapabilityKey.entity(entityType, capability, scope));
		}
	}

	/**
	 * Records that the named element has been reported in this entity mutation, and says whether that was the first
	 * time - which is the whole of the per-entity-mutation deduplication.
	 *
	 * @param kind          kind of element, distinguishing elements that share a name
	 * @param containerName name of the declaring reference, or null when the entity declares the element
	 * @param elementName   name of the element
	 * @param capability    the single flag to deduplicate, or null to deduplicate the element as a whole - see
	 *                      {@link TouchedSchemaElement} for which kinds need which
	 * @param scope         the scope the element was maintained in
	 * @return true when this is the first report of that element in this entity mutation
	 */
	private boolean markTouched(
		@Nonnull ElementKind kind,
		@Nullable String containerName,
		@Nonnull String elementName,
		@Nullable Capability capability,
		@Nonnull Scope scope
	) {
		if (this.touchedElements == null) {
			this.touchedElements = new ArrayList<>(16);
		} else {
			for (final TouchedSchemaElement touched : this.touchedElements) {
				if (touched.kind() == kind && touched.scope() == scope &&
					touched.elementName().equals(elementName) &&
					Objects.equals(touched.containerName(), containerName) &&
					touched.capability() == capability
				) {
					return false;
				}
			}
		}
		this.touchedElements.add(new TouchedSchemaElement(kind, containerName, elementName, capability, scope));
		return true;
	}

	/**
	 * Resolves the holder counting the given capability and queues it for the flush in {@link #applyChanges()}.
	 * Called at most once per capability per entity mutation, which is what makes the registry's map lookup
	 * affordable here.
	 *
	 * @param key the capability that was maintained
	 */
	private void rememberCapability(@Nonnull SchemaCapabilityKey key) {
		if (!this.usageStatisticsTracking) {
			return;
		}
		if (this.touchedCapabilities == null) {
			this.touchedCapabilities = new ArrayList<>(16);
		}
		this.touchedCapabilities.add(this.usageRegistry.resolve(key));
	}

	/**
	 * The catalog-registry counterpart of {@link #rememberCapability}, for the capabilities of a globally-unique
	 * attribute. The queue and the flush are shared - a holder is a holder, and which registry handed it over stops
	 * mattering the moment it has been resolved.
	 *
	 * @param key the capability that was maintained, always an attribute the catalog schema declares itself
	 */
	private void rememberCatalogCapability(@Nonnull SchemaCapabilityKey key) {
		if (!this.usageStatisticsTracking) {
			return;
		}
		if (this.touchedCapabilities == null) {
			this.touchedCapabilities = new ArrayList<>(16);
		}
		this.touchedCapabilities.add(this.catalogUsageRegistry.resolve(key));
	}

	/**
	 * Ensures the specified language is added to the target index for the given entity.
	 * If the language already exists in the target index for the entity, an exception is thrown.
	 *
	 * @param locale       the locale representing the language to be added
	 * @param entitySchema the schema of the entity to which the language is being added
	 * @param targetIndex  the target index where the language should be updated
	 * @param epk          the primary key of the entity being updated
	 */
	public void upsertEntityLocaleInTargetIndex(
		@Nonnull Locale locale,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull EntityIndex targetIndex,
		int epk
	) {
		targetIndex.upsertLanguage(locale, epk, entitySchema);
	}

	/**
	 * Ensures the specified language is removed from the target index for the given entity.
	 * If the language already exists in the target index for the entity, an exception is thrown.
	 *
	 * @param locale       the locale representing the language to be removed
	 * @param entitySchema the schema of the entity to which the language is being removed
	 * @param targetIndex  the target index where the language should be removed
	 * @param epk          the primary key of the entity being updated
	 */
	public void removeEntityLocaleInTargetIndex(
		@Nonnull Locale locale,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull EntityIndex targetIndex,
		int epk
	) {
		targetIndex.removeLanguage(locale, epk);
	}

	/**
	 * Updates or inserts (upserts) the specified entity attribute locale into the target - an index object, or a
	 * virtual partition the registry of single-owner partitions alone receives the locale's compounds for.
	 *
	 * @param locale                      the locale information that needs to be updated or inserted
	 * @param entitySchema                the schema of the entity the locale information belongs to
	 * @param target                      the target where the locale data should be upserted
	 * @param existingDataSupplierFactory the factory supplying existing data supplier methods for lookups
	 */
	public void upsertEntityAttributeLocaleInTargetIndex(
		@Nonnull Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		insertInitialSuiteOfSortableAttributeCompounds(
			locale, entitySchema, target, existingDataSupplierFactory
		);
	}

	/**
	 * Updates or inserts (upserts) the specified entity attribute locale into the target,
	 * using an explicit reference key. This overload is used when the index discriminator may not
	 * contain the correct reference key (e.g. for group-level reduced indexes).
	 *
	 * @param locale                      the locale information that needs to be updated or inserted
	 * @param entitySchema                the schema of the entity the locale information belongs to
	 * @param target                      the target where the locale data should be upserted - an index object, or
	 *                                    a virtual partition
	 * @param referenceKey                the explicit reference key to use instead of extracting from the index discriminator
	 * @param existingDataSupplierFactory the factory supplying existing data supplier methods for lookups
	 */
	public void upsertEntityAttributeLocaleInTargetIndex(
		@Nonnull Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		insertInitialSuiteOfSortableAttributeCompounds(
			locale, entitySchema, target, referenceKey, existingDataSupplierFactory
		);
	}

	/**
	 * Removes a specific locale's data from the target - an index object, or a virtual partition the registry of
	 * single-owner partitions alone holds the locale's compounds for.
	 *
	 * @param locale                      the locale that should be removed from the target
	 * @param entitySchema                the schema of the entity defining its structure and constraints
	 * @param target                      the target from which the locale data should be removed
	 * @param existingDataSupplierFactory a factory for supplying existing data related to the entity
	 */
	public void removeEntityAttributeLocaleInTargetIndex(
		@Nonnull Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		removeEntireSuiteOfSortableAttributeCompounds(
			locale, entitySchema, target, existingDataSupplierFactory
		);
	}

	/**
	 * Removes a specific locale's data from the target, using an explicit reference key.
	 * This overload is used when the index discriminator may not contain the correct reference key
	 * (e.g. for group-level reduced indexes).
	 *
	 * @param locale                      the locale that should be removed from the target
	 * @param entitySchema                the schema of the entity defining its structure and constraints
	 * @param target                      the target from which the locale data should be removed - an index object,
	 *                                    or a virtual partition
	 * @param referenceKey                the explicit reference key to use instead of extracting from the index discriminator
	 * @param existingDataSupplierFactory a factory for supplying existing data related to the entity
	 */
	public void removeEntityAttributeLocaleInTargetIndex(
		@Nonnull Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		removeEntireSuiteOfSortableAttributeCompounds(
			locale, entitySchema, target, referenceKey, existingDataSupplierFactory
		);
	}

	/**
	 * Retrieves the storage part holding the associated data value of the passed key, as it stands before the local
	 * mutation being applied - the index executor runs before the storage one. The part is cached by the container
	 * accessor, so the storage executor applying the same mutation right after reuses it rather than reading it again.
	 *
	 * @param associatedDataKey the key of the associated data value
	 * @return the storage part, never `null` - an empty one when the entity holds no such value
	 */
	@Nonnull
	public AssociatedDataStoragePart getAssociatedDataStoragePart(@Nonnull AssociatedDataKey associatedDataKey) {
		return this.containerAccessor.getAssociatedDataStoragePart(
			this.entityType, getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING), associatedDataKey
		);
	}

	/**
	 * Retrieves the ReferencesStoragePart instance associated with the entity type and primary key index.
	 *
	 * @return a non-null ReferencesStoragePart instance containing reference storage data
	 */
	@Nonnull
	public ReferencesStoragePart getReferencesStoragePart() {
		return this.containerAccessor.getReferencesStoragePart(
			this.entityType, getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING)
		);
	}

	/**
	 * Retrieves the representative reference key for the given reference key. Depending on the cardinality
	 * of the reference schema, the method calculates representative attributes for all existing references
	 * of the specified type if duplicates are allowed. If no duplicates are allowed, a representative key
	 * is created directly based on the specified reference key.
	 *
	 * This method calculates a representative reference key that will be valid for the state of the entity when all
	 * local mutations has already been applied.
	 *
	 * @param entityPrimaryKey          the primary key of the entity for which the representative reference
	 *                                  key is being retrieved
	 * @param globalEntityIndex         the global index containing information about all entities
	 * @param referenceKey              the key identifying the specific referenced entity
	 * @param referenceSchema           the schema contract of the reference to provide structural details
	 * @param referencePresenceExpected a flag indicating whether the presence of the reference is expected
	 *                                  or optional
	 * @return the representative reference key, which may carry additional representative attributes
	 * if the reference supports duplicates
	 */
	@Nonnull
	public RepresentativeReferenceKey getRepresentativeReferenceKey(
		int entityPrimaryKey,
		@Nonnull GlobalEntityIndex globalEntityIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean referencePresenceExpected
	) {
		return this.memoizedRepresentativeAttributes.computeIfAbsent(
			new ComparableReferenceKey(referenceKey),
			crk -> getRepresentativeReferenceKeysAndUpdateIndexesIfNecessary(
				entityPrimaryKey, globalEntityIndex, referenceKey,
				crk, referenceSchema, referencePresenceExpected
			)
		).current();
	}

	/**
	 * Resolves the representative partition to visit without migrating the row.
	 *
	 * @param referenceKey row whose partition the fan-out will visit
	 * @param referencePresenceExpected whether the row must exist in storage
	 * @param duplicateTarget target whose sibling rows may have migrated ahead of storage, or `null`
	 * @return the selected partition for a same-target sibling, or the key resolved from storage and lookahead
	 */
	@Nonnull
	RepresentativeReferenceKey getFanOutRepresentativeKey(
		@Nonnull ReferenceKey referenceKey,
		boolean referencePresenceExpected,
		@Nullable ReferenceKey duplicateTarget
	) {
		if (duplicateTarget != null && duplicateTarget.equalsInGeneral(referenceKey)) {
			final RepresentativeReferenceKeys selected =
				this.memoizedRepresentativeAttributes.get(new ComparableReferenceKey(referenceKey));
			if (selected != null) {
				return selected.current();
			}
		}
		final RepresentativeReferenceKeys keys =
			getRepresentativeReferenceKeys(referenceKey, referencePresenceExpected);
		return referenceKey.isKnownInternalPrimaryKey() ? keys.stored() : keys.current();
	}

	/**
	 * Computes the representative keys from the stored row and from the batch lookahead. Without duplicates both
	 * are the plain reference key. With duplicates the stored key carries the stored row's representative attribute
	 * values (defaults when there is no row yet) and the current key applies the run's representative attribute edits
	 * to them; a reference the run inserts is also recorded as created.
	 *
	 * An existing reference the run edits and then removes keeps the stored key as its current key so both writes
	 * address the same partition. An intervening removal of a same-target sibling either skips this row in fan-out
	 * or reaches it through the memoized key if the reference is faceted. Other intervening mutations may read
	 * the edited key from storage, so the removal must use that key in those cases.
	 *
	 * @param referenceKey the key of the reference whose representative keys are computed
	 * @param referencePresenceExpected whether the reference must already be present in storage; an absent reference
	 *                                  then throws
	 * @return the stored and current representative keys for indexing this reference
	 */
	@Nonnull
	public RepresentativeReferenceKeys getRepresentativeReferenceKeys(
		@Nonnull ReferenceKey referenceKey,
		boolean referencePresenceExpected
	) {
		final EntitySchema entitySchema = getEntitySchema();
		final ReferenceSchema referenceSchema = entitySchema.getReferenceOrThrowException(referenceKey.referenceName());
		if (referenceSchema.getCardinality().allowsDuplicates()) {
			// representative values of this one reference: its stored row (if any), then this run's edits to it
			final RepresentativeAttributeDefinition rad = referenceSchema.getRepresentativeAttributeDefinition();
			final ReferencesStoragePart referencesStoragePart = getReferencesStoragePart();
			final Optional<ReferenceContract> reference = referencePresenceExpected ?
				of(referencesStoragePart.findReferenceOrThrowException(referenceKey)) :
				referencesStoragePart.findReference(referenceKey);

			// first fill representative attributes with default values and current values of the reference
			final Serializable[] storedRAV = rad.getRepresentativeValues(reference.orElse(null));
			Serializable[] currentRAV = storedRAV;

			// then peek into all local mutations and update values according to them
			// this prevents from reindexing data when local mutations are gradually applied one by one
			if (this.localMutations != null) {
				boolean created = false;
				// the reference is removed and no mutation that may read its edited key ran before the removal
				boolean removedInSameRun = false;
				// a mutation that may read the edited key ran after the edit changed it
				boolean referenceRunInterrupted = false;
				for (LocalMutation<?, ?> localMutation : this.localMutations) {
					if (localMutation instanceof ReferenceMutation<?> rm) {
						if (ReferenceKey.FULL_COMPARATOR.compare(rm.getReferenceKey(), referenceKey) == 0) {
							if (localMutation instanceof InsertReferenceMutation) {
								created = true;
							} else if (localMutation instanceof RemoveReferenceMutation) {
								removedInSameRun = !referenceRunInterrupted;
							} else if (localMutation instanceof ReferenceAttributeMutation ram) {
								final String attributeName = ram.getAttributeKey().attributeName();
								final OptionalInt attributeNameIndex = rad.getAttributeNameIndex(attributeName);
								if (attributeNameIndex.isPresent()) {
									final int index = attributeNameIndex.getAsInt();
									final AttributeMutation attributeMutation = ram.getAttributeMutation();
									final AttributeValue updatedValue = attributeMutation
										.mutateLocal(
											entitySchema,
											reference.flatMap(it -> it.getAttributeValue(attributeName))
												.orElse(null)
										);
									final Serializable newValue = updatedValue.exists() ? updatedValue.value() : null;
									if (!Objects.equals(newValue, storedRAV[index])) {
										//noinspection ArrayEquality
										if (currentRAV == storedRAV) {
											currentRAV = Arrays.copyOf(storedRAV, storedRAV.length);
										}
										currentRAV[index] = newValue;
									}
								}
							}
							continue;
						}
						if (localMutation instanceof RemoveReferenceMutation &&
							rm.getReferenceKey().equalsInGeneral(referenceKey)) {
							// Sibling removal either skips this row in fan-out or uses its memoized key.
							continue;
						}
					}
					// Once the edit changed the key, any other mutation may read the edited key: a scope move
					// re-indexes the owner's references, and the fan-out of a reference or entity mutation re-reads
					// every row through this non-memoized method (ReferenceIndexMutator). A later removal must not
					// rewind the key then, or the row would stay in a partition other than the one they look for.
					// currentRAV takes a copy of storedRAV on the first value change and keeps it through the loop.
					//noinspection ArrayEquality
					referenceRunInterrupted |= currentRAV != storedRAV;
				}
				if (created) {
					if (this.createdReferences == null) {
						this.createdReferences = CollectionUtils.createHashSet(16);
					}
					this.createdReferences.add(new RepresentativeReferenceKey(referenceKey, currentRAV));
				} else if (removedInSameRun) {
					// The edit and the removal must address the same partition. Moving the row first could move it
					// into a surviving sibling's partition, and the removal would then delete the sibling's entry.
					currentRAV = storedRAV;
				}
			}

			if (Arrays.equals(storedRAV, currentRAV)) {
				final RepresentativeReferenceKey singleKey = new RepresentativeReferenceKey(referenceKey, storedRAV);
				return new RepresentativeReferenceKeys(singleKey, singleKey);
			} else {
				return new RepresentativeReferenceKeys(
					new RepresentativeReferenceKey(referenceKey, storedRAV),
					new RepresentativeReferenceKey(referenceKey, currentRAV)
				);
			}
		} else {
			final RepresentativeReferenceKey singleKey = new RepresentativeReferenceKey(referenceKey);
			return new RepresentativeReferenceKeys(singleKey, singleKey);
		}
	}

	/**
	 * Returns current entity schema.
	 */
	@Nonnull
	public EntitySchema getEntitySchema() {
		return this.schemaAccessor.get();
	}

	/**
	 * Returns primary key that should be indexed by certain {@link IndexType}. Argument of index type is necessary
	 * because for example for {@link EntityIndexType#REFERENCED_ENTITY_TYPE} we need to index referenced entity id for
	 * {@link IndexType#ATTRIBUTE_FILTER_INDEX} and {@link IndexType#ATTRIBUTE_UNIQUE_INDEX}, but entity
	 * id for {@link IndexType#ATTRIBUTE_SORT_INDEX}.
	 *
	 * @param indexType the index type for which primary key should be resolved
	 * @param target    whether we want to index primary key of existing or new entity
	 * @return primary key that should be indexed
	 */
	public int getPrimaryKeyToIndex(@Nonnull IndexType indexType, @Nonnull Target target) {
		isPremiseValid(!this.entityPrimaryKey.isEmpty(), "Should not ever happen.");
		//noinspection ConstantConditions
		return this.entityPrimaryKey.peek().applyAsInt(indexType, target);
	}

	/**
	 * Method allows overloading default implementation that returns entity primary key for all {@link IndexType} values.
	 */
	void executeWithDifferentPrimaryKeyToIndex(
		@Nonnull ToIntBiFunction<IndexType, Target> entityPrimaryKeyResolver,
		@Nonnull Runnable runnable
	) {
		try {
			this.entityPrimaryKey.push(entityPrimaryKeyResolver);
			runnable.run();
		} finally {
			this.entityPrimaryKey.pop();
		}
	}

	/**
	 * Method returns existing index or creates new and adds it to the changed set of indexes that needs persisting.
	 */
	@Nonnull
	public EntityIndex getOrCreateIndex(@Nonnull EntityIndexKey entityIndexKey) {
		this.accessedIndexes.add(entityIndexKey);
		return this.entityIndexCreatingAccessor.getOrCreateIndex(entityIndexKey);
	}

	/**
	 * Returns the price index of this collection's GLOBAL entity index of the given scope - the index that owns the
	 * memory-expensive price records every reduced index of that scope merely references.
	 *
	 * Every price write is routed through it: a reduced index no longer keeps a pointer to the super index backing it,
	 * so the caller - which is by construction pinned to a single catalog version - supplies the super index for the
	 * version it is mutating. The scope is taken from the index being mutated rather than from {@link #getScope()},
	 * because a scope change moves prices between two scopes' indexes within one mutation.
	 *
	 * @param scope the scope whose GLOBAL entity index owns the super price indexes
	 * @return the price index of the GLOBAL entity index of the given scope
	 */
	@Nonnull
	public PriceSuperIndex getGlobalPriceIndex(@Nonnull Scope scope) {
		return getOrCreateIndex(new EntityIndexKey(EntityIndexType.GLOBAL, scope)).getPriceIndex();
	}

	/**
	 * Returns the existing index for the given key without creating it and without registering it for
	 * modification tracking. Returns `null` if the index does not exist. Used for read-only lookups
	 * (e.g., existence checks before calling {@link #getOrCreateIndex(EntityIndexKey)}).
	 *
	 * **Important:** do not use this method when the caller intends to mutate the returned index — use
	 * {@link #getOrCreateIndex(EntityIndexKey)} instead to ensure the index is tracked for persistence.
	 *
	 * @param entityIndexKey the key identifying the index to look up
	 * @return the existing index, or `null` if no index exists for the given key
	 */
	@Nullable
	public EntityIndex getIndexIfExists(@Nonnull EntityIndexKey entityIndexKey) {
		return this.entityIndexCreatingAccessor.getIndexIfExists(entityIndexKey);
	}

	/**
	 * Returns the existing index for the given key registered for modification tracking, so that its changed storage
	 * parts are persisted on flush, but - unlike {@link #getOrCreateIndex(EntityIndexKey)} - without adding it to the
	 * indexes the end of the mutation inspects for emptiness. Meant for an index the mutation writes into on the side,
	 * whose existence the mutation must not decide.
	 *
	 * @param entityIndexKey the key of an index known to exist
	 * @return the existing index registered for modification
	 */
	@Nonnull
	EntityIndex getIndexForSideWrite(@Nonnull EntityIndexKey entityIndexKey) {
		return this.entityIndexCreatingAccessor.getOrCreateIndex(entityIndexKey);
	}

	/**
	 * Method returns existing index by primary key and adds it to the changed set of indexes that needs persisting.
	 *
	 * The resolution MUST go through the registering accessor, not the plain read: every caller of this method mutates
	 * the index it gets back - it is the by-primary-key half of
	 * {@link #forEachPartitionOfTargetForWrite(Scope, ReferenceSchemaContract, int, PartitionWriteKind, Consumer)} and
	 * of the group-index walk in {@link #applyOnExistingReducedIndexes}, and both feed the reduced indexes an entity
	 * upsert then writes into. An index that is mutated without being registered is invisible to the
	 * flush, so its changed storage parts are never persisted — and it is invisible to the dirty-key snapshot the
	 * commit-time merge prunes on, so the merge carries it across the catalog version by reference and orphans the
	 * transactional layers its mutation created, which surfaces as a `StaleTransactionMemoryException` that suspends
	 * the catalog. {@link #accessedIndexes} does not cover this: that set drives the empty-index cleanup, not
	 * persistence.
	 *
	 * @param indexPrimaryKey the storage primary key of the index
	 * @return the existing index registered for modification, or empty when no index with the given PK exists
	 */
	@Nonnull
	Optional<EntityIndex> getIndexByPrimaryKey(int indexPrimaryKey) {
		final EntityIndex index = this.entityIndexCreatingAccessor.getOrCreateIndexByPrimaryKey(indexPrimaryKey);
		this.accessedIndexes.add(index.getIndexKey());
		return of(index);
	}

	/**
	 * Returns the reference partition of the representative reference key in the scope, acquired for writing a
	 * partition the reference already holds - see {@link #getOrCreatePartitionForInsert}, which may also bring one into
	 * existence.
	 *
	 * Unless the mutation writes the single-owner partitions of the reference in the scope virtually, the acquisition
	 * is that of {@link #getOrCreateIndex(EntityIndexKey)}: the partition is created when the collection holds none yet,
	 * registered for modification tracking so that its changed storage parts are persisted on flush, and added to the
	 * set of indexes the end-of-mutation sweep inspects. When it does, the partition is looked up and never created:
	 * its index object, registered the same way, when there is one, its virtual handle built from the registry row of
	 * the key otherwise.
	 *
	 * The one exception is a partition the reference left as a registry row while it was indexed for filtering only,
	 * before its indexing changed - see {@link #releaseRowOfFormerIndexing}.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @param writeSite                  names the write path acquiring the partition, for the error message
	 * @param writeKind                  whether the write may put content into the partition or only takes content
	 *                                   out of it
	 * @return the existing (or, off the virtual writing, newly created) partition
	 * @throws GenericEvitaInternalError when the key holds an index that is not a reference
	 *                                                         partition, or the mutation writes the partition
	 *                                                         virtually and neither its index object nor its
	 *                                                         registry row exists
	 * @throws ReferencePartitionReindexRequiredException     when the partition is a row of the former indexing of the
	 *                                                         reference and the write may put content into it
	 */
	@Nonnull
	ReferencePartition getPartitionForWrite(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		@Nonnull String writeSite,
		@Nonnull PartitionWriteKind writeKind
	) {
		if (isReferenceWrittenVirtually(scope, representativeReferenceKey)) {
			final ReferencePartition partition = findPartitionWrittenVirtually(scope, representativeReferenceKey);
			if (partition == null) {
				final int reserved = this.partitionReservations.peek(
					this.entityType, scope, representativeReferenceKey
				);
				throw new GenericEvitaInternalError(
					"The write path `" + writeSite + "` found no partition of `" + representativeReferenceKey +
						"` in scope `" + scope + "` of entity type `" + getEntitySchema().getName() + "` - neither " +
						"its index object nor its registry row exists" +
						(reserved == PartitionReservations.NO_RESERVATION ?
							"!" :
							", its last owner left it as partition " + reserved + " within this root mutation and " +
								"no owner entered it again!")
				);
			}
			return partition;
		}
		return getPartitionNotWrittenVirtually(scope, representativeReferenceKey, writeKind);
	}

	/**
	 * Returns the reference partition of the representative reference key in the scope, acquired for writing an owner
	 * into it: the partition the reference already holds, as {@link #getPartitionForWrite} finds it, or a new one when
	 * there is none.
	 *
	 * Unless the mutation writes the single-owner partitions of the reference in the scope virtually, the acquisition
	 * is that of {@link #getOrCreateIndex(EntityIndexKey)} - see {@link #getPartitionForWrite}. When it does, a
	 * partition the reference holds neither as an index object nor as a registry row is brought into existence as a
	 * virtual handle without a row: under the primary key the root mutation reserved for the key when the partition's
	 * last owner left it, or under a primary key newly allocated from the index sequence - the one an index object
	 * created here would have taken. The handle names this executor's entity as the owner; the owner's entering the
	 * partition registers its row (see {@link ReferenceIndexMutator}). No owner may enter a partition while the root
	 * mutation is finishing.
	 *
	 * The one exception is a partition the reference left as a registry row while it was indexed for filtering only,
	 * before its indexing changed - see {@link #releaseRowOfFormerIndexing}. No index object is created next to such a
	 * row: an owner entering the partition, which puts content into it, is refused.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @param writeSite                  names the write path acquiring the partition, for the error message
	 * @param writeKind                  whether the write may put content into the partition or only takes content
	 *                                   out of it
	 * @return the existing or newly created partition
	 * @throws GenericEvitaInternalError when the key holds an index that is not a reference
	 *                                                         partition, or the mutation writes the partition
	 *                                                         virtually and the root mutation is finishing or the
	 *                                                         reference has no referenced-type index in the scope
	 * @throws ReferencePartitionReindexRequiredException     when the partition is a row of the former indexing of the
	 *                                                         reference and the write may put content into it
	 */
	@Nonnull
	ReferencePartition getOrCreatePartitionForInsert(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		@Nonnull String writeSite,
		@Nonnull PartitionWriteKind writeKind
	) {
		if (isReferenceWrittenVirtually(scope, representativeReferenceKey)) {
			isPremiseValid(
				!this.partitionReservations.isFinishing(),
				() -> "The write path `" + writeSite + "` brings an owner into the partition of `" +
					representativeReferenceKey + "` in scope `" + scope + "` of entity type `" +
					getEntitySchema().getName() + "` while the root mutation is finishing - no owner may enter a " +
					"partition once the executors apply their changes!"
			);
			final ReferencePartition partition = findPartitionWrittenVirtually(scope, representativeReferenceKey);
			if (partition != null) {
				return partition;
			}
			return mintPartitionWrittenVirtually(scope, representativeReferenceKey, writeSite);
		}
		return getPartitionNotWrittenVirtually(scope, representativeReferenceKey, writeKind);
	}

	/**
	 * Returns TRUE when the mutation writes the single-owner partitions of the key's reference in the scope virtually -
	 * see {@link VirtualReferencePartitionWriter#isWrittenVirtually}.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @return TRUE when the partitions of the key's reference are written virtually in the scope
	 */
	private boolean isReferenceWrittenVirtually(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey
	) {
		return VirtualReferencePartitionWriter.isWrittenVirtually(
			getEntitySchema().getReferenceOrThrowException(representativeReferenceKey.referenceName()), scope
		);
	}

	/**
	 * Returns the partition of the representative reference key in the scope for a mutation that does not write the
	 * single-owner partitions of the reference virtually: the row the reference left for it while it was indexed for
	 * filtering only, decided as {@link #releaseRowOfFormerIndexing} decides it, when there is one, and the index
	 * object of the partition, created when the collection holds none yet, otherwise.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @param writeKind                  whether the write may put content into the partition or only takes content
	 *                                   out of it
	 * @return the row of the former indexing, or the existing or newly created index object
	 * @throws ReferencePartitionReindexRequiredException when the partition is a row of the former indexing of the
	 *                                                    reference and the write may put content into it
	 */
	@Nonnull
	private ReferencePartition getPartitionNotWrittenVirtually(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		@Nonnull PartitionWriteKind writeKind
	) {
		final VirtualReferencePartition rowOfFormerIndexing = findRowOfFormerIndexing(
			scope, representativeReferenceKey
		);
		if (rowOfFormerIndexing != null) {
			return releaseRowOfFormerIndexing(rowOfFormerIndexing, writeKind);
		}
		return createPartitionObjectIfMissing(scope, representativeReferenceKey);
	}

	/**
	 * Finds the registry row the reference left for the partition of the key while it was indexed for filtering only
	 * - a row of a reference whose partitions may no longer be virtual in the scope, because its index type or its
	 * indexed components changed since (see {@link VirtualReferencePartitionWriter#isWrittenVirtually}). The registry
	 * keeps rows of a reference only while its partitions may be virtual, and nothing converts them when that ends, so
	 * every row of such a reference is one of its former indexing. A partition with an index object is never such a
	 * row: the object wins - one the reference created since its indexing changed, or one with several owners from
	 * before.
	 *
	 * Unless the registry of the reference holds a row, the lookup costs a lookup of the referenced-type index; the
	 * scan of the target's family runs only when it does. When stored array tuples have equal contents, the row of this
	 * executor's owner takes precedence.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition, of a reference whose
	 *                                   partitions may not be virtual in the scope
	 * @return the row of the partition, or `null` when the partition has an index object or no row
	 */
	@Nullable
	private VirtualReferencePartition findRowOfFormerIndexing(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey
	) {
		final ReferencedTypeEntityIndex typeIndex = findTypeIndexWithRowsOfFormerIndexing(
			scope, representativeReferenceKey.referenceName()
		);
		if (
			typeIndex == null ||
				ReferencePartitions.resolveIfExists(this::getIndexIfExists, scope, representativeReferenceKey) != null
		) {
			return null;
		}
		return ReferencePartitions.findRegisteredForWrite(typeIndex, representativeReferenceKey, this.ownerPrimaryKey);
	}

	/**
	 * Returns the referenced-type index of the reference in the scope when its registry holds a row while the
	 * reference's partitions may not be virtual there - a row of the reference's former indexing, see
	 * {@link #findRowOfFormerIndexing}. Constant time: the type index is looked up and only its registry's emptiness is
	 * read.
	 *
	 * @param scope         the scope
	 * @param referenceName the reference of this collection's entity type, whose partitions may not be virtual in the
	 *                      scope
	 * @return the type index, or `null` when the reference has no type index in the scope or its registry holds no row
	 */
	@Nullable
	private ReferencedTypeEntityIndex findTypeIndexWithRowsOfFormerIndexing(
		@Nonnull Scope scope,
		@Nonnull String referenceName
	) {
		final ReferencedTypeEntityIndex typeIndex = getReferencedTypeIndexIfExists(scope, referenceName);
		return typeIndex == null || typeIndex.getVirtualReferencePartitionIndex().isEmpty() ? null : typeIndex;
	}

	/**
	 * Decides a write that reaches a partition the reference left as a registry row while it was indexed for filtering
	 * only (see {@link #findRowOfFormerIndexing}). The row holds only what that indexing kept of the partition, and its
	 * reference is indexed for partitioning now, so:
	 *
	 * - a write that may put content into the partition is refused - the content the reference's indexing requires
	 *   has no place in a row, and the row is never converted into an index object;
	 * - a write that only takes content out of the partition proceeds on the row alone: it takes out what the row
	 *   holds and passes over everything else, which the row never held. Its write paths accept the row by
	 *   {@link #isReleasedRowOfFormerIndexing}.
	 *
	 * @param row       the row of the partition
	 * @param writeKind whether the write may put content into the partition or only takes content out of it
	 * @return the row, released to a write taking content out of it
	 * @throws ReferencePartitionReindexRequiredException when the write may put content into the partition
	 */
	@Nonnull
	private VirtualReferencePartition releaseRowOfFormerIndexing(
		@Nonnull VirtualReferencePartition row,
		@Nonnull PartitionWriteKind writeKind
	) {
		switch (writeKind) {
			case ADDING -> throw new ReferencePartitionReindexRequiredException(
				this.entityType, row.getRepresentativeReferenceKey().referenceName(), row.getIndexKey().scope()
			);
			case REMOVING -> {
				if (this.rowsOfFormerIndexingReleased == null) {
					this.rowsOfFormerIndexingReleased = new IntHashSet(4);
				}
				this.rowsOfFormerIndexingReleased.add(row.getPrimaryKey());
			}
		}
		return row;
	}

	/**
	 * Returns TRUE when the target is a partition the acquisition of this executor released to a write taking content
	 * out of it as a row the reference left in the registry while it was indexed for filtering only - see
	 * {@link #releaseRowOfFormerIndexing}.
	 *
	 * @param target the target a write path met
	 * @return TRUE when the target is such a released row
	 */
	boolean isReleasedRowOfFormerIndexing(@Nonnull IndexWriteTarget target) {
		return this.rowsOfFormerIndexingReleased != null &&
			target instanceof VirtualReferencePartition partition &&
			this.rowsOfFormerIndexingReleased.contains(partition.getPrimaryKey());
	}

	/**
	 * Brings a partition the reference holds neither as an index object nor as a registry row into existence as a
	 * virtual handle without a row, named after this executor's entity as its owner - see
	 * {@link #getOrCreatePartitionForInsert}. The primary key reserved for the key within the root mutation is taken
	 * first, a new one is allocated from the index sequence only when there is none.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @param writeSite                  names the write path acquiring the partition, for the error message
	 * @return the virtual handle of the partition
	 * @throws GenericEvitaInternalError when the reference has no referenced-type index in the
	 *                                                         scope to carry the partition's row
	 */
	@Nonnull
	private VirtualReferencePartition mintPartitionWrittenVirtually(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		@Nonnull String writeSite
	) {
		final ReferencedTypeEntityIndex typeIndex = getReferencedTypeIndexIfExists(
			scope, representativeReferenceKey.referenceName()
		);
		if (typeIndex == null) {
			throw new GenericEvitaInternalError(
				"The write path `" + writeSite + "` brings an owner into a new partition of `" +
					representativeReferenceKey + "` in scope `" + scope + "` of entity type `" +
					getEntitySchema().getName() + "` before the referenced-type index carrying its row exists!"
			);
		}
		final int reserved = this.partitionReservations.take(this.entityType, scope, representativeReferenceKey);
		final int partitionPrimaryKey = reserved == PartitionReservations.NO_RESERVATION ?
			this.entityIndexCreatingAccessor.allocatePartitionPrimaryKey() : reserved;
		return ReferencePartitions.toWriteHandle(
			typeIndex, partitionPrimaryKey, this.ownerPrimaryKey, representativeReferenceKey
		);
	}

	/**
	 * Reserves the primary key of a partition whose last owner - this executor's entity - has just left it and that
	 * has no index object any more - its row was dropped, or its index object retired - so that an owner entering a
	 * partition of the same key within the root mutation keeps it (see {@link PartitionReservations}).
	 *
	 * @param partition the partition its last owner has just left
	 */
	void reserveVacatedPartition(@Nonnull ReferencePartition partition) {
		this.partitionReservations.reserve(
			this.entityType, partition.getIndexKey().scope(), partition.getRepresentativeReferenceKey(),
			partition.getPrimaryKey()
		);
	}

	/**
	 * Gives a partition represented by its registry row alone an index object, because the partition is about to gain
	 * its second owner (1 -> 2). The object is installed under the partition's primary key - the one its row carries
	 * and the one the partition keeps - registered for modification tracking so that its storage parts are persisted on
	 * flush, and added to the indexes the end-of-mutation sweep inspects, as the acquisition of
	 * {@link #getOrCreateIndex(EntityIndexKey)} registers an index it creates. The object is empty: the caller writes
	 * the partition's first owner into it.
	 *
	 * No owner may enter a partition while the root mutation is finishing, so no partition is promoted then.
	 *
	 * @param partition the partition gaining its second owner
	 * @param writeSite names the write path promoting the partition, for the error message
	 * @return the empty index object of the partition
	 * @throws GenericEvitaInternalError when the root mutation is finishing, or the index object cannot be installed
	 *                                   under the partition's key and primary key (see
	 *                                   {@link IndexMaintainer#installIndex(IndexKey, int, IntFunction)})
	 */
	@Nonnull
	ReducedEntityIndex installPartitionObject(
		@Nonnull VirtualReferencePartition partition,
		@Nonnull String writeSite
	) {
		final EntityIndexKey indexKey = partition.getIndexKey();
		isPremiseValid(
			!this.partitionReservations.isFinishing(),
			() -> "The write path `" + writeSite + "` promotes partition " + partition.getPrimaryKey() + " `" +
				indexKey + "` of entity type `" + this.entityType + "` while the root mutation is finishing - no " +
				"owner may enter a partition once the executors apply their changes!"
		);
		final EntityIndex installed = this.entityIndexCreatingAccessor.installIndex(
			indexKey,
			partition.getPrimaryKey(),
			primaryKey -> new ReducedEntityIndex(
				primaryKey, this.entityType, indexKey, this.usageStatisticsTracking,
				this.normalizationResolver
			)
		);
		this.accessedIndexes.add(indexKey);
		return (ReducedEntityIndex) installed;
	}

	/**
	 * Retires the index object of a partition that has become a single-owner one again (2 -> 1) and whose registry
	 * row holds everything the object holds of its only owner, or of a partition its last owner has just left (1 -> 0)
	 * - the object is removed by its key, together with its registration by primary key and its persisted footprint
	 * (see {@link IndexMaintainer#removeIndex(IndexKey)}). The partition keeps its primary key in the row, or in the
	 * reservation of the root mutation. The end-of-mutation sweep of every executor finds the object gone and
	 * passes it over.
	 *
	 * @param partition the partition whose index object is retired
	 */
	void retirePartitionObject(@Nonnull ReferencePartition partition) {
		this.entityIndexCreatingAccessor.removeIndex(partition.getIndexKey());
	}

	/**
	 * Returns the index object of the partition of the representative reference key in the scope, creating it when
	 * the collection holds none yet - the acquisition of {@link #getOrCreateIndex(EntityIndexKey)}.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @return the existing or newly created partition
	 * @throws GenericEvitaInternalError when the key holds an index that is not a reference
	 *                                                         partition
	 */
	@Nonnull
	private ReferencePartition createPartitionObjectIfMissing(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey
	) {
		return Objects.requireNonNull(
			ReferencePartitions.requireMaterialized(
				ReferencePartitions.resolveIfExists(this::getOrCreateIndex, scope, representativeReferenceKey),
				"createPartitionObjectIfMissing"
			)
		);
	}

	/**
	 * Looks up the partition of the representative reference key in the scope for a mutation that writes it virtually,
	 * creating nothing: the index object when there is one - registered for modification tracking and for the
	 * end-of-mutation sweep as {@link #getOrCreateIndex(EntityIndexKey)} registers it - and the virtual handle built
	 * from the registry row of the key otherwise. When stored array tuples have equal contents, the row of this
	 * executor's owner takes precedence.
	 *
	 * @param scope                      the scope of the partition
	 * @param representativeReferenceKey the representative reference key of the partition
	 * @return the partition, or `null` when neither its index object nor its registry row exists
	 */
	@Nullable
	private ReferencePartition findPartitionWrittenVirtually(
		@Nonnull Scope scope,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey
	) {
		if (ReferencePartitions.resolveIfExists(this::getIndexIfExists, scope, representativeReferenceKey) != null) {
			// the key holds an index - the enrolling accessor registers it and creates nothing
			return ReferencePartitions.resolveIfExists(this::getOrCreateIndex, scope, representativeReferenceKey);
		}
		final ReferencedTypeEntityIndex typeIndex = getReferencedTypeIndexIfExists(
			scope, representativeReferenceKey.referenceName()
		);
		return typeIndex == null ?
			null : ReferencePartitions.findRegisteredForWrite(
				typeIndex, representativeReferenceKey, this.ownerPrimaryKey
			);
	}

	/**
	 * Looks up the partition of a primary key the type index lists for a mutation that writes it virtually, creating
	 * nothing: the index object when there is one - registered as {@link #getIndexByPrimaryKey(int)} registers it -
	 * and the virtual handle built from the registry row of the primary key otherwise.
	 *
	 * @param typeIndex           the referenced-type entity index listing the primary key
	 * @param partitionPrimaryKey the primary key of the partition
	 * @param writeSite           names the write path acquiring the partition, for the error message
	 * @return the partition
	 * @throws GenericEvitaInternalError when neither the index object nor the registry row of the
	 *                                                         primary key exists, or the index object is not a
	 *                                                         partition of the type index's reference and scope
	 */
	@Nonnull
	private ReferencePartition getPartitionByPrimaryKeyWrittenVirtually(
		@Nonnull ReferencedTypeEntityIndex typeIndex,
		int partitionPrimaryKey,
		@Nonnull String writeSite
	) {
		final EntityIndexKey typeIndexKey = typeIndex.getIndexKey();
		final String referenceName = typeIndex.getReferenceName();
		if (this.entityIndexCreatingAccessor.getIndexByPrimaryKeyIfExists(partitionPrimaryKey) != null) {
			final EntityIndex index = getIndexByPrimaryKey(partitionPrimaryKey).orElseThrow();
			final ReferencePartition partition = ReferencePartitions.requirePartition(
				index, getEntitySchema().getName(), partitionPrimaryKey
			);
			isPremiseValid(
				ReferencePartitions.belongsTo(partition, typeIndexKey.scope(), referenceName),
				() -> "Type index `" + typeIndexKey + "` lists primary key " + partitionPrimaryKey + ", which names " +
					index + " rather than a partition of reference `" + referenceName + "` in scope `" +
					typeIndexKey.scope() + "`!"
			);
			return partition;
		}
		final ReferencePartition registered = ReferencePartitions.resolveRegisteredForWrite(
			typeIndex, partitionPrimaryKey
		);
		if (registered == null) {
			throw new GenericEvitaInternalError(
				"The write path `" + writeSite + "` found no partition of primary key " + partitionPrimaryKey +
					" listed by `" + typeIndexKey + "` of entity type `" + getEntitySchema().getName() + "` - " +
					"neither its index object nor its registry row exists!"
			);
		}
		return registered;
	}

	/**
	 * Returns the referenced-type entity index of the reference in the scope without creating it and without
	 * registering it for modification tracking.
	 *
	 * @param scope         the scope
	 * @param referenceName the reference of this collection's entity type
	 * @return the type index, or `null` when the collection holds none
	 * @throws GenericEvitaInternalError when the key holds an index that is not a
	 *                                                         referenced-type entity index
	 */
	@Nullable
	private ReferencedTypeEntityIndex getReferencedTypeIndexIfExists(
		@Nonnull Scope scope,
		@Nonnull String referenceName
	) {
		final EntityIndexKey typeIndexKey = new EntityIndexKey(
			EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName
		);
		final EntityIndex typeIndex = getIndexIfExists(typeIndexKey);
		if (typeIndex == null) {
			return null;
		}
		isPremiseValid(
			typeIndex instanceof ReferencedTypeEntityIndex,
			() -> "Expected " + ReferencedTypeEntityIndex.class.getSimpleName() + " under `" + typeIndexKey +
				"` but got " + typeIndex.getClass() + "!"
		);
		return (ReferencedTypeEntityIndex) typeIndex;
	}

	/**
	 * Passes every reference partition holding rows of the reference that point to the target entity in the scope to
	 * the consumer, each acquired for writing.
	 *
	 * Unless the mutation writes the single-owner partitions of the reference in the scope virtually, the acquisition
	 * creates what it does not find - the type index of a reference allowing duplicates, the single partition of one
	 * that does not; a primary key the type index lists must resolve. When it does, nothing is created: each partition
	 * is its index object when there is one, its virtual handle built from the registry row otherwise, a target
	 * without a partition yields none, and a primary key the type index lists must still resolve to one or the other.
	 *
	 * A partition the reference left as a registry row while it was indexed for filtering only, before its indexing
	 * changed, is decided as {@link #releaseRowOfFormerIndexing} decides it.
	 *
	 * @param scope            the scope of the partitions
	 * @param referenceSchema  the reference of this collection's entity type
	 * @param targetPrimaryKey the primary key of the referenced entity
	 * @param writeKind        whether the write may put content into the partitions or only takes content out of
	 *                         them
	 * @param consumer         receives each partition of the target, registered for modification
	 * @throws GenericEvitaInternalError when a primary key the type index lists names no
	 *                                                         partition of the reference in the scope
	 * @throws ReferencePartitionReindexRequiredException     when a partition is a row of the former indexing of the
	 *                                                         reference and the write may put content into it
	 */
	void forEachPartitionOfTargetForWrite(
		@Nonnull Scope scope,
		@Nonnull ReferenceSchemaContract referenceSchema,
		int targetPrimaryKey,
		@Nonnull PartitionWriteKind writeKind,
		@Nonnull Consumer<ReferencePartition> consumer
	) {
		final ReferencePartition[] partitions;
		if (VirtualReferencePartitionWriter.isWrittenVirtually(referenceSchema, scope)) {
			partitions = findPartitionsOfTargetWrittenVirtually(scope, referenceSchema, targetPrimaryKey);
		} else if (findTypeIndexWithRowsOfFormerIndexing(scope, referenceSchema.getName()) != null) {
			partitions = findPartitionsOfTargetWithRowsOfFormerIndexing(
				scope, referenceSchema, targetPrimaryKey, writeKind
			);
		} else {
			partitions = ReferencePartitions.requireMaterialized(
				ReferencePartitions.resolveOfTargetOrThrow(
					this::getOrCreateIndex,
					partitionPrimaryKey -> getIndexByPrimaryKey(partitionPrimaryKey).orElse(null),
					scope, referenceSchema.getName(), referenceSchema.getCardinality().allowsDuplicates(),
					targetPrimaryKey, getEntitySchema().getName()
				),
				"forEachPartitionOfTargetForWrite"
			);
		}
		for (final ReferencePartition partition : partitions) {
			consumer.accept(partition);
		}
	}

	/**
	 * Finds every partition of the target of a reference whose registry holds rows of its former indexing - see
	 * {@link #forEachPartitionOfTargetForWrite}. Each partition is its index object when there is one and its row of
	 * the former indexing otherwise, decided as {@link #releaseRowOfFormerIndexing} decides it; the single partition of
	 * a reference without duplicates that is neither is created, as the acquisition without rows creates it.
	 *
	 * @param scope            the scope of the partitions
	 * @param referenceSchema  the reference of this collection's entity type, whose partitions may not be virtual in
	 *                         the scope
	 * @param targetPrimaryKey the primary key of the referenced entity
	 * @param writeKind        whether the write may put content into the partitions or only takes content out of
	 *                         them
	 * @return the partitions of the target, possibly empty
	 * @throws ReferencePartitionReindexRequiredException when a partition is a row of the former indexing and the
	 *                                                    write may put content into it
	 */
	@Nonnull
	private ReferencePartition[] findPartitionsOfTargetWithRowsOfFormerIndexing(
		@Nonnull Scope scope,
		@Nonnull ReferenceSchemaContract referenceSchema,
		int targetPrimaryKey,
		@Nonnull PartitionWriteKind writeKind
	) {
		final ReferencePartition[] partitions = findPartitionsOfTargetWrittenVirtually(
			scope, referenceSchema, targetPrimaryKey
		);
		if (partitions.length == 0 && !referenceSchema.getCardinality().allowsDuplicates()) {
			return new ReferencePartition[]{
				createPartitionObjectIfMissing(
					scope,
					new RepresentativeReferenceKey(new ReferenceKey(referenceSchema.getName(), targetPrimaryKey))
				)
			};
		}
		for (int i = 0; i < partitions.length; i++) {
			if (partitions[i] instanceof final VirtualReferencePartition row) {
				partitions[i] = releaseRowOfFormerIndexing(row, writeKind);
			}
		}
		return partitions;
	}

	/**
	 * Finds every partition of the target for a mutation that writes the single-owner partitions of the reference in
	 * the scope virtually - see {@link #forEachPartitionOfTargetForWrite}. The lookup follows the cardinality of the
	 * reference as the object-only resolution does: the single partition of a reference without duplicates by its key,
	 * the partitions of one with duplicates through the type index.
	 *
	 * @param scope            the scope of the partitions
	 * @param referenceSchema  the reference of this collection's entity type
	 * @param targetPrimaryKey the primary key of the referenced entity
	 * @return the partitions of the target, possibly empty
	 */
	@Nonnull
	private ReferencePartition[] findPartitionsOfTargetWrittenVirtually(
		@Nonnull Scope scope,
		@Nonnull ReferenceSchemaContract referenceSchema,
		int targetPrimaryKey
	) {
		final String referenceName = referenceSchema.getName();
		if (!referenceSchema.getCardinality().allowsDuplicates()) {
			final ReferencePartition partition = findPartitionWrittenVirtually(
				scope,
				new RepresentativeReferenceKey(new ReferenceKey(referenceName, targetPrimaryKey))
			);
			return partition == null ?
				ReferencePartitions.EMPTY_PARTITIONS : new ReferencePartition[]{partition};
		}
		final ReferencedTypeEntityIndex typeIndex = getReferencedTypeIndexIfExists(scope, referenceName);
		if (typeIndex == null) {
			return ReferencePartitions.EMPTY_PARTITIONS;
		}
		final int[] partitionPrimaryKeys = typeIndex.getAllReferenceIndexes(targetPrimaryKey);
		final ReferencePartition[] result = new ReferencePartition[partitionPrimaryKeys.length];
		for (int i = 0; i < partitionPrimaryKeys.length; i++) {
			result[i] = getPartitionByPrimaryKeyWrittenVirtually(
				typeIndex, partitionPrimaryKeys[i], "forEachPartitionOfTargetForWrite"
			);
		}
		return result;
	}

	/**
	 * Method processes all mutations that targets entity attributes - e.g. {@link AttributeMutation}. The targets are
	 * index objects, or virtual partitions the registry of single-owner partitions alone receives the values for -
	 * see {@link AttributeIndexMutator}.
	 */
	public void updateAttribute(
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeMutation attributeMutation,
		@Nonnull AttributeAndCompoundSchemaProvider attributeSchemaProvider,
		@Nonnull ExistingAttributeValueSupplier existingValueSupplier,
		@Nonnull IndexWriteTarget targetForRemoval,
		@Nonnull IndexWriteTarget targetForUpsert,
		boolean updateGlobalIndex,
		boolean updateCompounds
	) {
		final AttributeKey affectedAttribute = attributeMutation.getAttributeKey();

		switch (attributeMutation) {
			case UpsertAttributeMutation upsertAttributeMutation -> {
				final Serializable attributeValue = upsertAttributeMutation.getAttributeValue();
				AttributeIndexMutator.executeAttributeUpsert(
					this, referenceSchema, attributeSchemaProvider, existingValueSupplier,
					targetForRemoval, targetForUpsert, affectedAttribute, attributeValue, updateGlobalIndex,
					updateCompounds
				);
			}
			case RemoveAttributeMutation __ -> AttributeIndexMutator.executeAttributeRemoval(
				this, referenceSchema, attributeSchemaProvider, existingValueSupplier,
				targetForRemoval, targetForUpsert, affectedAttribute, updateGlobalIndex, updateCompounds
			);
			case ApplyDeltaAttributeMutation<?> applyDeltaAttributeMutation -> {
				final Number attributeValue = applyDeltaAttributeMutation.getAttributeValue();
				AttributeIndexMutator.executeAttributeDelta(
					this, referenceSchema, attributeSchemaProvider, existingValueSupplier,
					targetForRemoval, targetForUpsert, affectedAttribute, attributeValue, updateGlobalIndex
				);
			}
			default ->
				// SHOULD NOT EVER HAPPEN
				throw new GenericEvitaInternalError("Unknown mutation: " + attributeMutation.getClass());
		}
	}

	/**
	 * Retrieves or creates an instance of ExistingDataSupplierFactory for the current storage part.
	 * If the factory is not already created, it initializes the factory using the root primary key and the type.
	 *
	 * @return An instance of ExistingDataSupplierFactory associated with the current storage part.
	 */
	@Nonnull
	public EntityStoragePartExistingDataFactory getStoragePartExistingDataFactory() {
		if (this.storagePartExistingDataFactory == null) {
			this.storagePartExistingDataFactory = new EntityStoragePartExistingDataFactory(
				this.containerAccessor,
				this.getEntitySchema(),
				this.entityPrimaryKey.getFirst().applyAsInt(IndexType.ENTITY_INDEX, Target.EXISTING),
				this.memoizedRepresentativeAttributes
			);
		}
		return this.storagePartExistingDataFactory;
	}

	/**
	 * Builds {@link IndexImplicitMutations} for the attribute change path. Iterates `inputMutations`
	 * to find {@link AttributeMutation} and {@link ReferenceAttributeMutation} instances, extracts
	 * attribute names (and reference names for reference attributes), and consults the trigger
	 * registry for each unique attribute. Duplicate attribute names within the batch are
	 * deduplicated — a single trigger firing is sufficient regardless of how many mutations touch the
	 * same attribute.
	 *
	 * Entity-level attributes are looked up against {@link #CROSS_ENTITY_ATTRIBUTE_DEPENDENCY_TYPES},
	 * while reference-level attributes are looked up against
	 * {@link #CROSS_ENTITY_REFERENCE_ATTRIBUTE_DEPENDENCY_TYPES} with an additional filter on the
	 * dependent reference name.
	 *
	 * @param registry       the trigger registry to consult
	 * @param entityPK       the primary key of the mutated entity
	 * @param inputMutations the list of applied local mutations
	 * @return index mutations to dispatch, or {@link #EMPTY_INDEX_IMPLICIT_MUTATIONS} if no triggers fire
	 */
	@Nonnull
	private IndexImplicitMutations buildAttributeChangeMutations(
		@Nonnull CatalogExpressionTriggerRegistry registry,
		int entityPK,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations
	) {
		Map<String, List<IndexMutation>> mutationsByTargetType = null;
		// track already-processed entity-level attribute names to avoid duplicate trigger firings
		Set<String> processedEntityAttributes = null;
		// track already-processed (referenceName, attributeName) pairs for reference attributes
		Set<String> processedRefAttributes = null;

		for (final LocalMutation<?, ?> mutation : inputMutations) {
			if (mutation instanceof SetEntityScopeMutation) {
				// scope change affects entity visibility in all scopes — fire all triggers
				// unconditionally, same as entity removal
				return buildRemovalMutations(registry, entityPK);
			} else if (mutation instanceof ReferenceAttributeMutation refAttrMutation) {
				final String referenceName = refAttrMutation.getReferenceKey().referenceName();
				final String attributeName = refAttrMutation.getAttributeKey().attributeName();
				// deduplicate by (referenceName + '\0' + attributeName) to avoid collisions
				final String deduplicationKey = referenceName + '\0' + attributeName;
				if (processedRefAttributes != null && processedRefAttributes.contains(deduplicationKey)) {
					continue;
				}

				mutationsByTargetType = collectReferenceAttributeTriggers(
					registry, entityPK, referenceName, attributeName, mutationsByTargetType
				);

				if (processedRefAttributes == null) {
					processedRefAttributes = CollectionUtils.createHashSet(8);
				}
				processedRefAttributes.add(deduplicationKey);
			} else if (mutation instanceof AttributeMutation attributeMutation) {
				final String attributeName = attributeMutation.getAttributeKey().attributeName();

				// deduplicate: skip if this attribute name was already processed in this batch
				if (processedEntityAttributes != null && processedEntityAttributes.contains(attributeName)) {
					continue;
				}

				mutationsByTargetType = collectEntityAttributeTriggers(
					registry, entityPK, attributeName, mutationsByTargetType
				);

				if (processedEntityAttributes == null) {
					processedEntityAttributes = CollectionUtils.createHashSet(8);
				}
				processedEntityAttributes.add(attributeName);
			}
		}

		return groupByTargetEntityType(mutationsByTargetType);
	}

	/**
	 * Consults the trigger registry for entity-level attribute dependency types and collects
	 * {@link ReevaluateExpressionMutation} instances for each matching trigger.
	 *
	 * @param registry              the trigger registry to consult
	 * @param entityPK              the primary key of the mutated entity
	 * @param attributeName         the entity-level attribute that changed
	 * @param mutationsByTargetType existing mutations map (may be null, will be lazily created)
	 * @return the mutations map (possibly newly created)
	 */
	@Nullable
	private Map<String, List<IndexMutation>> collectEntityAttributeTriggers(
		@Nonnull CatalogExpressionTriggerRegistry registry,
		int entityPK,
		@Nonnull String attributeName,
		@Nullable Map<String, List<IndexMutation>> mutationsByTargetType
	) {
		for (final DependencyType dependencyType : CROSS_ENTITY_ATTRIBUTE_DEPENDENCY_TYPES) {
			final List<ExpressionIndexTrigger> triggers =
				registry.getTriggersForAttribute(this.entityType, dependencyType, attributeName);
			for (final ExpressionIndexTrigger trigger : triggers) {
				if (mutationsByTargetType == null) {
					mutationsByTargetType = CollectionUtils.createHashMap(4);
				}
				final ReevaluateExpressionMutation mutation = new ReevaluateExpressionMutation(
					trigger.getReferenceName(), entityPK, dependencyType, trigger.getScope(),
					this.capturedOldEntityAttributeValues
				);
				final List<IndexMutation> mutations = mutationsByTargetType
					.computeIfAbsent(trigger.getOwnerEntityType(), k -> new ArrayList<>(4));
				if (!mutations.contains(mutation)) {
					mutations.add(mutation);
				}
			}
		}
		return mutationsByTargetType;
	}

	/*
		FRIENDLY METHODS
	 */

	/**
	 * Consults the trigger registry for reference-level attribute dependency types and collects
	 * {@link ReevaluateExpressionMutation} instances for each matching trigger. Only triggers
	 * whose {@link ExpressionIndexTrigger#getDependentReferenceName()} matches the mutated reference
	 * name are included — multiple references on the same entity may share attribute names.
	 *
	 * @param registry              the trigger registry to consult
	 * @param entityPK              the primary key of the mutated entity
	 * @param referenceName         the reference name on the mutated entity whose attribute changed
	 * @param attributeName         the reference-level attribute that changed
	 * @param mutationsByTargetType existing mutations map (may be null, will be lazily created)
	 * @return the mutations map (possibly newly created)
	 */
	@Nullable
	private Map<String, List<IndexMutation>> collectReferenceAttributeTriggers(
		@Nonnull CatalogExpressionTriggerRegistry registry,
		int entityPK,
		@Nonnull String referenceName,
		@Nonnull String attributeName,
		@Nullable Map<String, List<IndexMutation>> mutationsByTargetType
	) {
		for (final DependencyType dependencyType : CROSS_ENTITY_REFERENCE_ATTRIBUTE_DEPENDENCY_TYPES) {
			final List<ExpressionIndexTrigger> triggers =
				registry.getTriggersForAttribute(this.entityType, dependencyType, attributeName);
			for (final ExpressionIndexTrigger trigger : triggers) {
				// filter: only fire if the trigger depends on the same reference that was mutated
				if (!referenceName.equals(trigger.getDependentReferenceName())) {
					continue;
				}
				if (mutationsByTargetType == null) {
					mutationsByTargetType = CollectionUtils.createHashMap(4);
				}
				// reference attribute changes on the source entity cannot affect entity-level histogram
				// value sources — only condition expressions may be affected, so no old values needed
				final ReevaluateExpressionMutation mutation = ReevaluateExpressionMutation.withoutOldValues(
					trigger.getReferenceName(), entityPK, dependencyType, trigger.getScope()
				);
				final List<IndexMutation> mutations = mutationsByTargetType
					.computeIfAbsent(trigger.getOwnerEntityType(), k -> new ArrayList<>(4));
				if (!mutations.contains(mutation)) {
					mutations.add(mutation);
				}
			}
		}
		return mutationsByTargetType;
	}

	/**
	 * Builds {@link IndexImplicitMutations} for the entity removal path. Entity removal changes all
	 * properties to null, so all triggers — both entity-level attribute and reference-level attribute
	 * dependency types — fire unconditionally without per-attribute filtering or old-vs-new comparison.
	 *
	 * @param registry the trigger registry to consult
	 * @param entityPK the primary key of the removed entity
	 * @return index mutations to dispatch, or {@link #EMPTY_INDEX_IMPLICIT_MUTATIONS} if no triggers
	 */
	@Nonnull
	private IndexImplicitMutations buildRemovalMutations(
		@Nonnull CatalogExpressionTriggerRegistry registry,
		int entityPK
	) {
		Map<String, List<IndexMutation>> mutationsByTargetType = null;
		mutationsByTargetType = collectAllTriggersForRemoval(
			registry, entityPK, CROSS_ENTITY_ATTRIBUTE_DEPENDENCY_TYPES, mutationsByTargetType
		);
		mutationsByTargetType = collectAllTriggersForRemoval(
			registry, entityPK, CROSS_ENTITY_REFERENCE_ATTRIBUTE_DEPENDENCY_TYPES, mutationsByTargetType
		);
		return groupByTargetEntityType(mutationsByTargetType);
	}

	/**
	 * Iterates the given dependency types and collects all triggers registered for this entity type
	 * unconditionally (no attribute filtering). Used during entity removal where all attributes
	 * effectively become null.
	 *
	 * @param registry              the trigger registry to consult
	 * @param entityPK              the primary key of the removed entity
	 * @param dependencyTypes       the dependency types to iterate
	 * @param mutationsByTargetType existing mutations map (may be null, will be lazily created)
	 * @return the mutations map (possibly newly created)
	 */
	@Nullable
	private Map<String, List<IndexMutation>> collectAllTriggersForRemoval(
		@Nonnull CatalogExpressionTriggerRegistry registry,
		int entityPK,
		@Nonnull DependencyType[] dependencyTypes,
		@Nullable Map<String, List<IndexMutation>> mutationsByTargetType
	) {
		for (final DependencyType dependencyType : dependencyTypes) {
			final List<ExpressionIndexTrigger> triggers =
				registry.getTriggersFor(this.entityType, dependencyType);
			for (final ExpressionIndexTrigger trigger : triggers) {
				if (mutationsByTargetType == null) {
					mutationsByTargetType = CollectionUtils.createHashMap(4);
				}
				// entity removal: pass all captured old values so each trigger's value source can be resolved
				final ReevaluateExpressionMutation mutation = new ReevaluateExpressionMutation(
					trigger.getReferenceName(), entityPK, dependencyType, trigger.getScope(),
					this.capturedOldEntityAttributeValues
				);
				final List<IndexMutation> mutations = mutationsByTargetType
					.computeIfAbsent(trigger.getOwnerEntityType(), k -> new ArrayList<>(4));
				if (!mutations.contains(mutation)) {
					mutations.add(mutation);
				}
			}
		}
		return mutationsByTargetType;
	}

	/**
	 * Removes the reference's current histogram values before storage changes and schedules one final add for this run.
	 * Later mutations of the same reference do nothing for its histograms. Each trigger removes its values only when
	 * its condition holds against current storage. The executor's policy handles missing values. A reference missing
	 * from storage is a protocol error.
	 *
	 * @param referenceKey the reference, resolving an unknown internal key against current storage
	 * @param scope the scope of this run
	 */
	public void withdrawHistogramValuesAndScheduleFinalAdd(@Nonnull ReferenceKey referenceKey, @Nonnull Scope scope) {
		final Collection<HistogramExpressionTrigger> triggers =
			getLocalHistogramTriggers(referenceKey.referenceName(), scope);
		if (!triggers.isEmpty()) {
			withdrawHistogramValuesAndScheduleFinalAdd(referenceKey, scope, triggers);
		}
	}

	/**
	 * Removes current histogram values and schedules the final add using triggers already looked up by the caller.
	 * See {@link #withdrawHistogramValuesAndScheduleFinalAdd(ReferenceKey, Scope)} for the per-run protocol.
	 *
	 * @param referenceKey the reference, resolving an unknown internal key against current storage
	 * @param scope        the scope of this run
	 * @param triggers     the local histogram triggers of the reference in the scope, never empty
	 * @return the recorded identity, used to cancel the final add when the reference is removed
	 */
	@Nonnull
	private HistogramReferenceIdentity withdrawHistogramValuesAndScheduleFinalAdd(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Scope scope,
		@Nonnull Collection<HistogramExpressionTrigger> triggers
	) {
		// An internal primary key identifies the reference instance. Once its values have been withdrawn,
		// later mutations must leave the histogram unchanged until the final add.
		final HistogramReferenceIdentity requestedIdentity = referenceKey.internalPrimaryKey() == 0 ?
			null : HistogramReferenceIdentity.of(referenceKey);
		if (requestedIdentity != null && isAwaitingFinalHistogramAdd(requestedIdentity)) {
			return requestedIdentity;
		}
		final ReferenceContract reference = getReferencesStoragePart().findReference(referenceKey).orElse(null);
		if (reference == null) {
			throw new GenericEvitaInternalError(
				"Cannot withdraw histogram values: " +
					describeReferenceForDiagnostics(referenceKey, referenceKey.internalPrimaryKey(), scope) +
					". The reference must exist in storage."
			);
		}
		final ReferenceKey storedKey = reference.getReferenceKey();
		final HistogramReferenceIdentity identity = HistogramReferenceIdentity.of(storedKey);
		if (isAwaitingFinalHistogramAdd(identity)) {
			return identity;
		}
		final int ownerPK = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING);
		final Integer groupId = extractActiveGroupPrimaryKey(reference);
		final ContainerizedLocalMutationExecutor storageAccessor =
			(ContainerizedLocalMutationExecutor) getContainerAccessor();
		final ExistingAttributeValueSupplier supplier = getStoragePartExistingDataFactory()
			.getNormalizedReferenceAttributeValueSupplier(storedKey);
		for (final HistogramExpressionTrigger trigger : triggers) {
			if (trigger.evaluate(ownerPK, storedKey, storageAccessor, getSchemaResolver(), scope)) {
				ReferenceIndexMutator.removeHistogramForTrigger(
					this, storedKey, groupId, ownerPK, trigger, supplier, scope
				);
			}
		}
		recordAwaitingFinalHistogramAdd(identity);
		return identity;
	}

	/**
	 * Removes the histogram values the owner holds through a reference of an entity that is being removed entirely,
	 * without evaluating any condition. Entity removal drops the parent before the references, so a condition read
	 * here would see a state the values were never added under; and since every reference of the owner leaves,
	 * whatever the owner holds is removed as it is.
	 *
	 * Entity removal schedules no final add: the parent removal before the references withdraws nothing, the
	 * attribute removals after them find no existing reference, and this removal schedules nothing either. A
	 * reference awaiting a final add here is therefore a protocol error.
	 *
	 * @param referenceKey the removed reference, carrying its stored internal primary key
	 * @param scope        the scope of this run
	 */
	private void removeHistogramValuesPresentForOwnerOfRemovedEntity(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Scope scope
	) {
		assertNoReferencesAwaitingFinalHistogramAdd(scope, "entity removal");
		// entity removal names every stored existing reference by its stored key, so the lookup resolves exactly
		final ReferenceContract reference = getReferencesStoragePart().findReference(referenceKey).orElse(null);
		if (reference == null) {
			throw new GenericEvitaInternalError(
				"Cannot remove histogram values of a removed entity: " +
					describeReferenceForDiagnostics(referenceKey, referenceKey.internalPrimaryKey(), scope) +
					". The reference must exist in storage."
			);
		}
		ReferenceIndexMutator.removeHistogramFromIndex(
			this, reference.getReferenceKey(), extractActiveGroupPrimaryKey(reference),
			getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING), scope
		);
	}

	/**
	 * Schedules the inserted reference's final histogram values to be added once at the end of this run.
	 * No values are removed because the reference has contributed nothing yet. Recording the same identity twice
	 * is a protocol error.
	 *
	 * @param referenceKey the key of the inserted reference, possibly with a temporary internal primary key
	 * @param scope the scope of the current run
	 */
	private void scheduleFinalHistogramAddOfInsertedReference(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Scope scope
	) {
		if (!getLocalHistogramTriggers(referenceKey.referenceName(), scope).isEmpty()) {
			recordAwaitingFinalHistogramAdd(HistogramReferenceIdentity.of(referenceKey));
		}
	}

	/**
	 * Decides whether a reference mutation can change what the reference contributes to its histograms. Every
	 * mutation other than an attribute change can: a group change or the removal of the reference. An attribute
	 * change can when the attribute is a value source or a condition input of one of the triggers - and always on a
	 * reference that allows duplicates and is indexed by its group component, because there the attribute may be a
	 * representative one that moves the reference to another reduced index.
	 *
	 * @param referenceMutation the mutation being applied
	 * @param referenceSchema   the schema of the mutated reference
	 * @param triggers          the local histogram triggers of the reference in the scope, never empty
	 * @param scope             the scope of the current run
	 * @return `true` when the mutation can change the reference's histogram values
	 */
	private static boolean canMutationChangeHistogramValues(
		@Nonnull ReferenceMutation<?> referenceMutation,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Collection<HistogramExpressionTrigger> triggers,
		@Nonnull Scope scope
	) {
		if (!(referenceMutation instanceof ReferenceAttributeMutation attributeMutation)) {
			return true;
		}
		if (referenceSchema.getCardinality().allowsDuplicates() &&
			ReferenceIndexMutator.isIndexedForGroupComponent(referenceSchema, scope)) {
			return true;
		}
		final String attributeName = attributeMutation.getAttributeKey().attributeName();
		for (final HistogramExpressionTrigger trigger : triggers) {
			if (trigger.getLocalReferenceAttributes().contains(attributeName) ||
				(trigger.getValueDescriptor().source() == HistogramValueSource.REFERENCE_ATTRIBUTE &&
					trigger.getValueDescriptor().sourceAttributeName().equals(attributeName))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Returns whether the reference's final histogram values are already scheduled to be added in this run.
	 *
	 * @param identity the reference name, target primary key and internal primary key
	 * @return `true` when the final add is already scheduled
	 */
	private boolean isAwaitingFinalHistogramAdd(@Nonnull HistogramReferenceIdentity identity) {
		return this.referencesAwaitingFinalHistogramAdd != null &&
			this.referencesAwaitingFinalHistogramAdd.contains(identity);
	}

	/**
	 * Records that the reference's final histogram values must be added in this run, allocating the set on first use.
	 * Fails when the identity has already been recorded.
	 *
	 * @param identity the reference name, target primary key and internal primary key
	 */
	private void recordAwaitingFinalHistogramAdd(@Nonnull HistogramReferenceIdentity identity) {
		if (this.referencesAwaitingFinalHistogramAdd == null) {
			this.referencesAwaitingFinalHistogramAdd = CollectionUtils.createHashSet(4);
		}
		if (!this.referencesAwaitingFinalHistogramAdd.add(identity)) {
			throw new GenericEvitaInternalError(
				"Reference is already awaiting a final histogram add: " +
					describeReferenceForDiagnostics(identity, identity.internalPrimaryKey(), getScope()) +
					". Each insertion must schedule a new reference identity."
			);
		}
	}

	/**
	 * Cancels the final histogram add of a reference that is being removed: its values were withdrawn by
	 * {@link #withdrawHistogramValuesAndScheduleFinalAdd(ReferenceKey, Scope, Collection)} - now, or by an earlier
	 * mutation of this run - and a removed reference contributes nothing. Fails when the identity was not scheduled,
	 * because the caller passes the identity the withdrawal has just recorded or found scheduled.
	 *
	 * @param identity the scheduled identity: a stored, a temporary or an unknown internal primary key
	 * @param scope    the scope of the current run
	 */
	private void cancelFinalHistogramAddOfRemovedReference(
		@Nonnull HistogramReferenceIdentity identity,
		@Nonnull Scope scope
	) {
		if (this.referencesAwaitingFinalHistogramAdd == null ||
			!this.referencesAwaitingFinalHistogramAdd.remove(identity)) {
			throw new GenericEvitaInternalError(
				"Cannot cancel the final histogram add of a removed reference: " +
					describeReferenceForDiagnostics(identity, identity.internalPrimaryKey(), scope) +
					". The withdrawal must have scheduled it."
			);
		}
	}

	/**
	 * Asserts that no reference awaits a final histogram add when the whole entity is synchronously re-indexed or
	 * unindexed, or when a reference of an entity removed entirely is removed.
	 *
	 * @param scope the scope of the operation
	 * @param operation the operation requiring an empty set
	 */
	private void assertNoReferencesAwaitingFinalHistogramAdd(@Nonnull Scope scope, @Nonnull String operation) {
		if (this.referencesAwaitingFinalHistogramAdd != null && !this.referencesAwaitingFinalHistogramAdd.isEmpty()) {
			final HistogramReferenceIdentity identity = this.referencesAwaitingFinalHistogramAdd.iterator().next();
			throw new GenericEvitaInternalError(
				"Cannot execute " + operation + ": " +
					describeReferenceForDiagnostics(identity, identity.internalPrimaryKey(), scope) +
					". No reference may await a final histogram add."
			);
		}
	}

	/**
	 * Describes the reference a histogram protocol failure is about, together with its owner and scope, so every
	 * protocol message locates the broken data the same way. Called only on failing branches, so the success path
	 * builds no string.
	 *
	 * @param reference          the reference key or recorded identity, rendered by its `toString`
	 * @param internalPrimaryKey the internal primary key of the reference
	 * @param scope              the scope of the run
	 * @return the description, starting with the entity type and ending with the scope
	 */
	@Nonnull
	private String describeReferenceForDiagnostics(
		@Nonnull Object reference,
		int internalPrimaryKey,
		@Nonnull Scope scope
	) {
		return "entity type `" + this.entityType + "`, owner primary key " +
			getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING) + ", reference " + reference +
			" (internal primary key " + internalPrimaryKey + "), scope " + scope;
	}

	/*
		PRIVATE METHODS
	 */

	/**
	 * Captures the pre-mutation value of an entity attribute for deterministic cross-entity histogram
	 * removal. Only the first capture of an attribute in one batch is kept, so the true pre-mutation value
	 * survives when the same attribute is mutated multiple times.
	 *
	 * An attribute that was unset before the mutation is captured too - as `null`. The mutation is what makes
	 * the capture meaningful, and "it had no value" is the answer the executor needs: without the entry it
	 * cannot tell an unset value source from one this batch never touched.
	 *
	 * @param attributeKey the attribute key identifying the mutated attribute
	 * @param supplier     pre-mutation attribute value supplier (reads from storage parts before write)
	 */
	public void captureOldEntityAttributeValue(
		@Nonnull AttributeKey attributeKey,
		@Nonnull ExistingAttributeValueSupplier supplier
	) {
		recordCapturedOldEntityAttributeValue(
			attributeKey,
			supplier.getAttributeValue(attributeKey).map(AttributeValue::value).orElse(null)
		);
	}

	/**
	 * Captures entity attribute values into the pre-mutation map only for attributes referenced by
	 * cross-entity triggers. Used by scope change paths where captured attributes become unavailable
	 * in the source FilterIndex after the operation.
	 *
	 * @param entity         the full entity whose attribute values should be captured
	 * @param attributeNames the set of attribute names referenced by triggers (from registry)
	 */
	public void captureEntityAttributeValues(@Nonnull Entity entity, @Nonnull Set<String> attributeNames) {
		for (final AttributeValue attributeValue : entity.getAttributeValues()) {
			if (!attributeNames.contains(attributeValue.key().attributeName())) {
				continue;
			}
			recordCapturedOldEntityAttributeValue(attributeValue.key(), attributeValue.value());
		}
	}

	/**
	 * The single write boundary of {@link #capturedOldEntityAttributeValues} — every capture site funnels
	 * through here so the canonical form of a captured value is decided in exactly one place.
	 *
	 * **Why this matters.** Captured values are consumed by
	 * {@code ReevaluateExpressionExecutor.resolvePreMutationValues}, which turns them into the `remove(oldValue,
	 * ownerPK)` probe for a histogram bucket. That probe has to hit the same bucket key the matching insert
	 * created, so a captured value must carry the same `BigDecimal` canonicalisation the index-write path
	 * applies. The two capture sites reach that form by different routes —
	 * {@link #captureOldEntityAttributeValue} is fed by a supplier already wrapped in
	 * {@link ExistingAttributeValueSupplier#normalizing}, while {@link #captureEntityAttributeValues} walks a
	 * raw {@link Entity} — and nothing but this method made them agree. Applying
	 * {@link NumberUtils#normalizeIfBigDecimal} here covers both: it is idempotent, so the already-normalized
	 * route is unaffected, and a future third capture site cannot get it wrong by omission.
	 *
	 * Only the first capture of a key is kept on both levels, which preserves the *true* pre-mutation value when
	 * one attribute is mutated several times within a single batch.
	 *
	 * **A `null` is recorded, not skipped.** A present key with a `null` value says "this attribute was unset
	 * before the batch", and the executor reads it that way: the reference contributed nothing (or only the
	 * histogram's default), so there is nothing of its own to remove. A missing key says "not mutated in this
	 * batch", and the executor removes the current value instead. Skipping the `null` collapsed the first case
	 * into the second, so setting an unset value to a bucket a sibling reference already occupied removed the
	 * sibling's contribution on the mutated reference's behalf. That is also why a first-wins `containsKey` check
	 * is used rather than `putIfAbsent`, which treats a stored `null` as absent and would let a later capture
	 * overwrite it.
	 *
	 * @param attributeKey the attribute key identifying the captured attribute
	 * @param rawValue     the pre-mutation value as read from storage, or `null` when the attribute was unset
	 */
	private void recordCapturedOldEntityAttributeValue(
		@Nonnull AttributeKey attributeKey,
		@Nullable Serializable rawValue
	) {
		if (this.capturedOldEntityAttributeValues == null) {
			this.capturedOldEntityAttributeValues = CollectionUtils.createHashMap(8);
		}
		final Map<Locale, Serializable> capturedByLocale = this.capturedOldEntityAttributeValues
			.computeIfAbsent(attributeKey.attributeName(), k -> CollectionUtils.createHashMap(4));
		if (!capturedByLocale.containsKey(attributeKey.locale())) {
			capturedByLocale.put(
				attributeKey.locale(),
				rawValue == null ? null : NumberUtils.normalizeIfBigDecimal(rawValue)
			);
		}
	}

	/**
	 * Removes the entity from group-level indexes associated with the given reference key.
	 * Looks up the reference from storage and delegates to
	 * {@link #removeFromGroupIndexes(int, EntitySchema, ReferenceSchemaContract,
	 * RepresentativeReferenceKey, ReferenceKey, ReferenceContract, Scope,
	 * ExistingDataSupplierFactory)}.
	 *
	 * @param epk                 the entity primary key
	 * @param entitySchema        the entity schema
	 * @param referenceSchema     the reference schema
	 * @param rrk                 the entity-level representative reference key
	 * @param referenceKey        the reference key
	 * @param scope               the current scope
	 * @param existingDataFactory factory supplying existing data for the removal
	 */
	private void removeFromGroupIndexes(
		int epk,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull RepresentativeReferenceKey rrk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Scope scope,
		@Nonnull ExistingDataSupplierFactory existingDataFactory
	) {
		final ReferenceContract existingReference = getReferencesStoragePart()
			.findReferenceOrThrowException(referenceKey);
		removeFromGroupIndexes(
			epk, entitySchema, referenceSchema, rrk, referenceKey,
			existingReference, scope, existingDataFactory
		);
	}

	/**
	 * Removes the entity from group-level indexes associated with the given reference.
	 * Does nothing if the reference has no active group.
	 *
	 * @param epk                 the entity primary key
	 * @param entitySchema        the entity schema
	 * @param referenceSchema     the reference schema
	 * @param rrk                 the entity-level representative reference key
	 * @param referenceKey        the reference key
	 * @param existingReference   the existing reference contract (already resolved)
	 * @param scope               the current scope
	 * @param existingDataFactory factory supplying existing data for the removal
	 */
	private void removeFromGroupIndexes(
		int epk,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull RepresentativeReferenceKey rrk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceContract existingReference,
		@Nonnull Scope scope,
		@Nonnull ExistingDataSupplierFactory existingDataFactory
	) {
		final Integer groupPK = extractActiveGroupPrimaryKey(existingReference);
		if (groupPK != null) {
			final ReferencedTypeEntityIndex groupTypeIndex =
				ReferenceIndexMutator.getOrCreateReferencedGroupTypeEntityIndex(
					this, rrk.referenceName(), scope
				);
			final ReducedGroupEntityIndex groupIndex = ReferenceIndexMutator.getOrCreateReferencedGroupEntityIndex(
				this, rrk, groupPK, scope
			);
			ReferenceIndexMutator.referenceRemovalPerComponent(
				epk, entitySchema, referenceSchema, this,
				groupTypeIndex, groupIndex, referenceKey, groupPK,
				existingDataFactory
			);
		}
	}

	/**
	 * Inserts the entity into group-level indexes for the given group primary key.
	 * Creates or retrieves the group type index and group reduced index, then delegates
	 * to {@link ReferenceIndexMutator#referenceInsertPerComponent}.
	 *
	 * @param epk                         the entity primary key
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the reference schema
	 * @param rrk                         the entity-level representative reference key
	 * @param referenceKey                the reference key
	 * @param groupPK                     the group primary key
	 * @param scope                       the current scope
	 * @param existingDataSupplierFactory factory supplying existing data for the insertion
	 */
	private void insertIntoGroupIndexes(
		int epk,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull RepresentativeReferenceKey rrk,
		@Nonnull ReferenceKey referenceKey,
		int groupPK,
		@Nonnull Scope scope,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final ReferencedTypeEntityIndex groupTypeIndex =
			ReferenceIndexMutator.getOrCreateReferencedGroupTypeEntityIndex(
				this, rrk.referenceName(), scope
			);
		final ReducedGroupEntityIndex groupIndex =
			ReferenceIndexMutator.getOrCreateReferencedGroupEntityIndex(
				this, rrk, groupPK, scope
			);
		ReferenceIndexMutator.referenceInsertPerComponent(
			epk, entitySchema, referenceSchema, this,
			groupTypeIndex, groupIndex, referenceKey,
			groupPK, groupPK,
			existingDataSupplierFactory
		);
	}

	/**
	 * Retrieves the representative reference keys for the provided parameters, adjusting the relevant references
	 * within the system as necessary. This method ensures that references are properly managed between their
	 * current and stored states.
	 *
	 * @param entityPrimaryKey          the primary key of the entity for which references are being managed
	 * @param globalEntityIndex         a reference to the global index of all entities in scope
	 * @param referenceKey              the unique key identifying the specific reference being managed
	 * @param comparableReferenceKey    a comparable key that assists in identifying and differentiating references
	 * @param referenceSchema           the schema that defines the contract and structure of the reference
	 * @param referencePresenceExpected a boolean flag to indicate if the reference is expected to exist
	 * @return a {@link RepresentativeReferenceKeys} object containing both the current and stored reference keys
	 */
	@Nonnull
	private RepresentativeReferenceKeys getRepresentativeReferenceKeysAndUpdateIndexesIfNecessary(
		int entityPrimaryKey,
		@Nonnull GlobalEntityIndex globalEntityIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ComparableReferenceKey comparableReferenceKey,
		@Nonnull ReferenceSchemaContract referenceSchema,
		boolean referencePresenceExpected
	) {
		final Scope scope = getScope();
		final EntityStoragePartExistingDataFactory existingStoragePartFactory = getStoragePartExistingDataFactory();
		final RepresentativeReferenceKeys bothKeys = getRepresentativeReferenceKeys(
			comparableReferenceKey.referenceKey(),
			referencePresenceExpected
		);
		if (bothKeys.differ() && (this.createdReferences == null || !this.createdReferences.contains(
			bothKeys.current()))) {
			final EntitySchema entitySchema = getEntitySchema();
			existingStoragePartFactory.executeWithRepresentativeReferenceKeyAlias(
				bothKeys.current(), bothKeys.stored(),
				() -> {
					// global: always — migrate facet between representative keys
					// look up the reference to extract group assignment for migration
					final ReferenceContract reference = getReferencesStoragePart()
						.findReference(referenceKey)
						.orElse(null);
					final Integer groupId = reference != null
						? extractActiveGroupPrimaryKey(reference) : null;
					ReferenceIndexMutator.referenceRemovalGlobal(
						entityPrimaryKey, referenceSchema, globalEntityIndex,
						referenceKey, this
					);
					ReferenceIndexMutator.referenceInsertGlobal(
						entityPrimaryKey, referenceSchema, globalEntityIndex,
						referenceKey, groupId, this
					);
					// entity component migration (only when configured)
					if (ReferenceIndexMutator.isIndexedForEntityComponent(referenceSchema, scope)) {
						final ReferencedTypeEntityIndex referenceTypeIndex =
							ReferenceIndexMutator.getOrCreateReferencedTypeEntityIndex(
								this, referenceKey.referenceName(), scope
							);
						final ReferencePartition formerPartition =
							getPartitionForWrite(
								scope, bothKeys.stored(), "getRepresentativeReferenceKeysAndUpdateIndexesIfNecessary",
								PartitionWriteKind.REMOVING
							);
						final ReferencePartition newPartition =
							getOrCreatePartitionForInsert(
								scope, bothKeys.current(), "getRepresentativeReferenceKeysAndUpdateIndexesIfNecessary",
								PartitionWriteKind.ADDING
							);
						ReferenceIndexMutator.referenceRemovalPerComponent(
							entityPrimaryKey, entitySchema, referenceSchema, this,
							referenceTypeIndex, formerPartition, referenceKey,
							referenceKey.primaryKey(),
							existingStoragePartFactory
						);
						ReferenceIndexMutator.referenceInsertPerComponent(
							entityPrimaryKey, entitySchema, referenceSchema, this,
							referenceTypeIndex, newPartition, referenceKey,
							referenceKey.primaryKey(), groupId,
							existingStoragePartFactory
						);
					}
					// group component migration (if group indexing enabled and group exists)
					if (ReferenceIndexMutator.isIndexedForGroupComponent(referenceSchema, scope)) {
						if (reference != null) {
							final Integer groupPK = extractActiveGroupPrimaryKey(reference);
							if (groupPK != null) {
								final ReferencedTypeEntityIndex groupTypeIndex =
									ReferenceIndexMutator.getOrCreateReferencedGroupTypeEntityIndex(
										this, referenceKey.referenceName(), scope
									);
								final ReducedGroupEntityIndex formerGroupIndex =
									ReferenceIndexMutator.getOrCreateReferencedGroupEntityIndex(
										this, bothKeys.stored(), groupPK, scope
									);
								final ReducedGroupEntityIndex newGroupIndex =
									ReferenceIndexMutator.getOrCreateReferencedGroupEntityIndex(
										this, bothKeys.current(), groupPK, scope
									);
								ReferenceIndexMutator.referenceRemovalPerComponent(
									entityPrimaryKey, entitySchema, referenceSchema, this,
									groupTypeIndex, formerGroupIndex, referenceKey, groupPK,
									existingStoragePartFactory
								);
								ReferenceIndexMutator.referenceInsertPerComponent(
									entityPrimaryKey, entitySchema, referenceSchema, this,
									groupTypeIndex, newGroupIndex, referenceKey, groupPK, groupPK,
									existingStoragePartFactory
								);
							}
						}
					}
				}
			);
		}
		return bothKeys;
	}

	/**
	 * Inserts an initial suite of sortable attribute compounds into the specified target index.
	 *
	 * This method determines whether the target index is associated with a reference key or not
	 * and delegates to the appropriate mutator. It utilizes the existing data supplier factory
	 * to source any required pre-existing data.
	 *
	 * @param locale                      the locale context for the operation, which may be null;
	 *                                    if null, the operation is performed without locale-specific considerations
	 * @param target                      the target where the sortable attribute compounds will be inserted; it
	 *                                    must not be null
	 * @param existingDataSupplierFactory the factory to create suppliers that provide existing
	 *                                    data used during the insert; it must not be null
	 */
	private void insertInitialSuiteOfSortableAttributeCompounds(
		@Nullable Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		insertInitialSuiteOfSortableAttributeCompounds(
			locale, entitySchema, target, null, existingDataSupplierFactory
		);
	}

	/**
	 * Inserts an initial suite of sortable attribute compounds into the specified target index,
	 * using an explicit reference key to identify the referenced entity. This overload is used when
	 * the index discriminator may not contain the correct reference key (e.g. for group-level
	 * reduced indexes where the discriminator holds the group PK instead of the referenced entity PK).
	 *
	 * @param locale                      the locale context for the operation, which may be null;
	 *                                    if null, the operation is performed without locale-specific considerations
	 * A virtual partition receives the compounds of its own reference only, see
	 * {@link ReferenceIndexMutator#applyVirtualPartitionCompoundSuite}.
	 *
	 * @param entitySchema                the entity schema the target belongs to
	 * @param target                      the target where the sortable attribute compounds will be inserted; it
	 *                                    must not be null
	 * @param referenceKey                the explicit reference key to use for the reduced entity index lookup;
	 *                                    when non-null it overrides the key extracted from the index discriminator
	 * @param existingDataSupplierFactory the factory to create suppliers that provide existing
	 *                                    data used during the insert; it must not be null
	 */
	private void insertInitialSuiteOfSortableAttributeCompounds(
		@Nullable Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nullable ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		if (target instanceof VirtualReferencePartition partition) {
			final ReferenceKey effectiveReferenceKey =
				referenceKey != null ? referenceKey : partition.getReferenceKey();
			ReferenceIndexMutator.applyVirtualPartitionCompoundSuite(
				this,
				entitySchema.getReferenceOrThrowException(effectiveReferenceKey.referenceName()),
				partition,
				effectiveReferenceKey,
				locale,
				existingDataSupplierFactory,
				AttributeIndexMutator::insertInitialSuiteOfSortableAttributeCompounds
			);
		} else if (target instanceof AbstractReducedEntityIndex reducedEntityIndex &&
			target.getIndexKey().discriminator() instanceof RepresentativeReferenceKey representativeKey) {
			final ReferenceKey effectiveReferenceKey = referenceKey != null
				? referenceKey : representativeKey.referenceKey();
			final ReferenceSchemaContract referenceSchema = entitySchema
				.getReferenceOrThrowException(effectiveReferenceKey.referenceName());
			// every reduced index holds the reference-level compounds, whatever the indexing level - the mutator itself
			// restricts the entity-level half to references indexed for partitioning
			ReferenceIndexMutator.insertInitialSuiteOfSortableAttributeCompounds(
				this,
				referenceSchema,
				reducedEntityIndex,
				effectiveReferenceKey,
				locale,
				existingDataSupplierFactory
			);
		} else {
			AttributeIndexMutator.insertInitialSuiteOfSortableAttributeCompounds(
				this,
				null,
				target,
				locale,
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema),
				entitySchema,
				existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier()
			);
		}
	}

	/**
	 * Removes an entire suite of sortable attribute compounds from the specified entity index.
	 *
	 * @param locale                      The locale for which the attribute compounds should be removed.
	 *                                    This may be null if locale-specific processing is not required.
	 * @param target                      The target from which the sortable attribute compounds will be removed.
	 *                                    Must not be null.
	 * @param existingDataSupplierFactory A factory for creating suppliers of existing data
	 *                                    that may be used to assist in the removal process.
	 *                                    Must not be null.
	 */
	private void removeEntireSuiteOfSortableAttributeCompounds(
		@Nullable Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		removeEntireSuiteOfSortableAttributeCompounds(
			locale, entitySchema, target, null, existingDataSupplierFactory
		);
	}

	/**
	 * Removes an entire suite of sortable attribute compounds from the specified entity index,
	 * using an explicit reference key to identify the referenced entity. This overload is used when
	 * the index discriminator may not contain the correct reference key (e.g. for group-level
	 * reduced indexes where the discriminator holds the group PK instead of the referenced entity PK).
	 *
	 * @param locale                      the locale for which the attribute compounds should be removed;
	 *                                    this may be null if locale-specific processing is not required
	 * A virtual partition holds the compounds of its own reference only, see
	 * {@link ReferenceIndexMutator#applyVirtualPartitionCompoundSuite}.
	 *
	 * @param entitySchema                the entity schema the target belongs to
	 * @param target                      the target from which the sortable attribute compounds will be removed;
	 *                                    must not be null
	 * @param referenceKey                the explicit reference key to use for the reduced entity index lookup;
	 *                                    when non-null it overrides the key extracted from the index discriminator
	 * @param existingDataSupplierFactory a factory for creating suppliers of existing data
	 *                                    that may be used to assist in the removal process;
	 *                                    must not be null
	 */
	private void removeEntireSuiteOfSortableAttributeCompounds(
		@Nullable Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nullable ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		ReferenceSchemaContract referenceSchema = null;
		if (target instanceof VirtualReferencePartition partition) {
			final ReferenceKey effectiveReferenceKey =
				referenceKey != null ? referenceKey : partition.getReferenceKey();
			ReferenceIndexMutator.applyVirtualPartitionCompoundSuite(
				this,
				entitySchema.getReferenceOrThrowException(effectiveReferenceKey.referenceName()),
				partition,
				effectiveReferenceKey,
				locale,
				existingDataSupplierFactory,
				AttributeIndexMutator::removeEntireSuiteOfSortableAttributeCompounds
			);
		} else if (target instanceof AbstractReducedEntityIndex reducedEntityIndex &&
			target.getIndexKey().discriminator() instanceof RepresentativeReferenceKey representativeKey) {
			final ReferenceKey effectiveReferenceKey = referenceKey != null
				? referenceKey : representativeKey.referenceKey();
			final String referenceName = effectiveReferenceKey.referenceName();
			// same contract as the previous getReference(..).orElseThrow(..) chain, without the Optional and the lambda
			referenceSchema = entitySchema.getReferenceOrThrowException(referenceName);
			// the exact inverse of the insertion - ungated, the mutator restricts the entity-level half itself
			ReferenceIndexMutator.removeEntireSuiteOfSortableAttributeCompounds(
				this,
				referenceSchema, reducedEntityIndex,
				effectiveReferenceKey,
				locale,
				existingDataSupplierFactory
			);
		} else {
			AttributeIndexMutator.removeEntireSuiteOfSortableAttributeCompounds(
				this,
				referenceSchema,
				target,
				locale,
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema),
				entitySchema,
				existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier()
			);
		}
	}

	/**
	 * Removes entity itself from indexes. Mirror image of {@link #prepare(List)}: whatever that method sets up for
	 * an entity newly inserted into the global index, this method tears down when the entity leaves it — the suite of
	 * sortable attribute compounds, and the entity's placement in the hierarchy index.
	 *
	 * The hierarchy placement is only torn down here when this entity's own removal has not already done it through
	 * a {@link RemoveParentMutation}; see {@link #hierarchyPlacementUnindexed}. The tear-down tolerates an entity
	 * that never had a placement at all, which is a state schema evolution can leave behind.
	 *
	 * @param primaryKey primary key of the entity that is being removed from the indexes
	 */
	private void removeEntity(int primaryKey) {
		final GlobalEntityIndex globalIndex = (GlobalEntityIndex) getOrCreateIndex(
			new EntityIndexKey(EntityIndexType.GLOBAL, getScope()));
		if (globalIndex.removePrimaryKey(primaryKey)) {
			// EntityRemoveMutation emits a RemoveReferenceMutation per reference before this call.
			FulltextIndexMutator.removeEntityEnrollment(this, globalIndex);
			// we need to remove the entity compounds rely on non-localized attributes
			// they will exist even if the attributes are not present (i.e. compounds contain only NULL values)
			final EntitySchema entitySchema = getEntitySchema();
			AttributeIndexMutator.removeEntireSuiteOfSortableAttributeCompounds(
				this,
				null,
				globalIndex,
				null,
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema),
				entitySchema,
				getStoragePartExistingDataFactory().getNormalizedEntityAttributeValueSupplier()
			);
			// un-index the hierarchy placement `prepare` created - a root has no RemoveParentMutation to do it
			if (entitySchema.isWithHierarchy() && !this.hierarchyPlacementUnindexed) {
				removeParentIfPresent(this, globalIndex, primaryKey);
				this.hierarchyPlacementUnindexed = true;
			}
		}
	}

	/**
	 * Removes entity from all indexes with passed scope.
	 *
	 * @param entity entity to be removed
	 * @param scope  scope of the entity
	 */
	public void removeEntityFromIndexes(@Nonnull Entity entity, @Nonnull Scope scope) {
		final GlobalEntityIndex globalIndex = (GlobalEntityIndex) getOrCreateIndex(
			new EntityIndexKey(EntityIndexType.GLOBAL, scope)
		);
		final int entityPrimaryKey = entity.getPrimaryKeyOrThrowException();
		final EntitySchema entitySchema = this.getEntitySchema();
		final EntityExistingDataFactory existingDataSupplierFactory = new EntityExistingDataFactory(
			entity, entitySchema);
		// un-index prices first - this will remove them from global and reduced indexes
		unindexAllPrices(entity, scope, globalIndex, existingDataSupplierFactory);
		// un-index references (and their attributes) - we need to do this first - before the global attributes
		unindexReferences(entity, scope, entitySchema, globalIndex, existingDataSupplierFactory);
		// un-index attributes
		unindexAllGlobalAttributes(entity, entitySchema, globalIndex, existingDataSupplierFactory);
		// un-index hierarchy (hierarchies are only in global index)
		unindexHierarchyPlacement(entityPrimaryKey, entitySchema, globalIndex);
		// un-index searchable values from the fulltext indexes (they live in the global index only)
		FulltextIndexMutator.unindexEntity(this, globalIndex, entity);
		// remove all languages from the global indexes
		unindexLocales(entity, entitySchema, globalIndex, existingDataSupplierFactory);
		// finally, remove entity from the global index
		unindexPrimaryKey(entityPrimaryKey, scope, globalIndex);
	}

	/**
	 * Unindexes a primary key from the global entity index and potentially removes
	 * the global index if it is empty and the scope is not LIVE.
	 *
	 * @param entityPrimaryKey The primary key of the entity to be unindexed.
	 * @param scope            The scope indicating the context in which the method is called.
	 * @param globalIndex      The global entity index from which the primary key is to be removed.
	 */
	@SuppressWarnings("MethodMayBeStatic")
	private void unindexPrimaryKey(
		int entityPrimaryKey,
		@Nonnull Scope scope,
		@Nonnull GlobalEntityIndex globalIndex
	) {
		Assert.isPremiseValid(
			globalIndex.getIndexKey().scope() == scope,
			"Scope of the global index must match the provided scope! " +
				"Provided scope: " + scope + ", global index scope: " +
				globalIndex.getIndexKey().scope() + "."
		);
		globalIndex.removePrimaryKey(entityPrimaryKey);
	}

	/**
	 * Unindexes the locales associated with the provided entity from the global index - the sortable attribute
	 * compounds of every attribute locale and the language of every entity locale the global index holds for it.
	 *
	 * Those are the locales the entity had before its running mutation (see
	 * {@link ReferenceIndexMutator#getLocalesBeforeMutation}), not the locales its body has now: the body gains or loses
	 * a locale the moment the first or the last localized value lands, while the global index learns about it only in
	 * {@link #applyChanges()}. A locale the mutation removed earlier is therefore still in the source scope and must be
	 * removed from it here, and a locale it added has never reached the source scope.
	 *
	 * @param entity                      The entity whose locales are to be unindexed.
	 * @param entitySchema                The schema of the entity for which locales are being unindexed.
	 * @param globalIndex                 The global index from which the locales should be removed.
	 * @param existingDataSupplierFactory Factory to supply existing data related to the entity.
	 */
	private void unindexLocales(
		@Nonnull Entity entity,
		@Nonnull EntitySchema entitySchema,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		final int epk = entity.getPrimaryKeyOrThrowException();
		final EntityBodyStoragePart entityCnt = this.containerAccessor.getEntityStoragePart(
			this.entityType, epk, EntityExistence.MUST_EXIST
		);
		for (Locale locale : ReferenceIndexMutator.getLocalesBeforeMutation(
			this.containerAccessor, entityCnt.getAttributeLocales(), LocaleScope.ATTRIBUTE
		)) {
			removeEntityAttributeLocaleInTargetIndex(locale, entitySchema, globalIndex, existingDataSupplierFactory);
		}
		for (Locale locale : ReferenceIndexMutator.getLocalesBeforeMutation(
			this.containerAccessor, entityCnt.getLocales(), LocaleScope.ENTITY
		)) {
			removeEntityLocaleInTargetIndex(locale, entitySchema, globalIndex, epk);
		}
	}

	/**
	 * This method is responsible for removing the hierarchy placement of an entity from a global index.
	 * The operation is only performed if the entity schema has a hierarchical structure.
	 *
	 * An entity leaving a scope may never have been placed in that scope's hierarchy index in the first place, so
	 * the tear-down is the tolerant one - see
	 * {@link HierarchyPlacementMutator#removeParentIfPresent(EntityIndexLocalMutationExecutor, EntityIndex, int)}.
	 *
	 * @param entityPrimaryKey the primary key of the entity whose hierarchy placement is to be removed
	 * @param entitySchema     the schema of the entity which dictates whether the entity supports a hierarchy
	 * @param globalIndex      the global index from which the entity's hierarchy placement will be removed
	 */
	private void unindexHierarchyPlacement(
		int entityPrimaryKey,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull GlobalEntityIndex globalIndex
	) {
		if (entitySchema.isWithHierarchy()) {
			removeParentIfPresent(
				this,
				globalIndex,
				entityPrimaryKey
			);
		}
	}

	/**
	 * Unindexes all global attributes for a given entity within a specified scope.
	 * This method ensures that attribute values associated with the entity are removed
	 * from the global index and other related indexes as defined by the scope and schemas.
	 *
	 * Attributes are held in these indexes:
	 *
	 * - {@link GlobalEntityIndex}
	 * - {@link AbstractReducedEntityIndex}
	 *
	 * @param entity                      The entity whose global attributes are to be unindexed.
	 * @param entitySchema                The schema contract defining the attributes and their metadata for the entity.
	 * @param globalIndex                 The global index from which attributes are to be removed.
	 * @param existingDataSupplierFactory A factory providing access to existing data needed for attribute removal.
	 */
	private void unindexAllGlobalAttributes(
		@Nonnull Entity entity,
		@Nonnull EntitySchema entitySchema,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		for (final AttributeValue attributeValue : entity.getAttributeValues()) {
			if (!attributeValue.exists()) {
				continue;
			}
			final AttributeKey key = attributeValue.key();
			AttributeIndexMutator.executeAttributeRemoval(
				this,
				null,
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema),
				existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier(),
				globalIndex,
				globalIndex,
				key,
				true,
				true
			);
			existingDataSupplierFactory.registerRemoval(key);
		}

		// unindex all non-localized attribute compounds
		removeEntireSuiteOfSortableAttributeCompounds(
			null, entitySchema, globalIndex, existingDataSupplierFactory
		);
	}

	/**
	 * Unindexes all references and their attributes for the given entity within the specified scope. Reference
	 * attributes are held in these indexes:
	 *
	 * - {@link ReferencedTypeEntityIndex}
	 * - {@link AbstractReducedEntityIndex}
	 *
	 * @param entity                      The entity whose references are to be unindexed
	 * @param scope                       The scope in which the references are to be unindexed
	 * @param entitySchema                The schema contract of the entity
	 * @param globalIndex                 The global entity index used for unindexing
	 * @param existingDataSupplierFactory A factory for supplying existing data required for unindexing
	 */
	private void unindexReferences(
		@Nonnull Entity entity,
		@Nonnull Scope scope,
		@Nonnull EntitySchema entitySchema,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		assertNoReferencesAwaitingFinalHistogramAdd(scope, "unindexReferences");
		final int epk = entity.getPrimaryKeyOrThrowException();
		// references come in name-sorted runs, so the schema resolved for the previous reference is almost always
		// the one needed again - resolve it, and the facts derived from it, once per run instead of once per
		// reference. The scope is fixed for the whole loop and the schema is immutable, so all three facts can
		// only change where the run boundary moves. The `indexedForFiltering` guards below keep the evaluation
		// order identical to the per-reference form they replace
		ReferenceSchema lastResolvedReferenceSchema = null;
		boolean indexedForFiltering = false;
		boolean indexedForEntityComponent = false;
		boolean indexedForGroupComponent = false;
		for (ReferenceContract reference : entity.getReferences()) {
			if (reference.exists()) {
				final ReferenceKey referenceKey = reference.getReferenceKey();
				if (lastResolvedReferenceSchema == null ||
					!lastResolvedReferenceSchema.getName().equals(referenceKey.referenceName())) {
					lastResolvedReferenceSchema =
						entitySchema.getReferenceOrThrowException(referenceKey.referenceName());
					indexedForFiltering = ReferenceIndexMutator.isIndexedReferenceForFiltering(
						lastResolvedReferenceSchema, scope
					);
					indexedForEntityComponent = indexedForFiltering &&
						ReferenceIndexMutator.isIndexedForEntityComponent(lastResolvedReferenceSchema, scope);
					indexedForGroupComponent = indexedForFiltering &&
						ReferenceIndexMutator.isIndexedForGroupComponent(lastResolvedReferenceSchema, scope);
				}
				final ReferenceSchema referenceSchema = lastResolvedReferenceSchema;
				final RepresentativeReferenceKey rrk;
				if (!this.changingExistingEntityScope) {
					rrk = getRepresentativeReferenceKey(epk, globalIndex, referenceKey, referenceSchema, true);
				} else if (indexedForFiltering) {
					rrk = getSourceRepresentativeKey(referenceSchema, reference);
				} else {
					rrk = null;
				}
				if (indexedForFiltering) {
					final Integer groupId = extractActiveGroupPrimaryKey(reference);
					// histogram: remove histogram entries before facet/component cleanup
					ReferenceIndexMutator.removeHistogramFromIndex(
						this, referenceKey, groupId, epk, scope
					);
					// Every row is leaving this scope, so each stored group can be removed directly.
					if (referenceSchema.getCardinality().allowsDuplicates()) {
						if (referenceSchema.isFacetedInScope(scope)) {
							ReferenceIndexMutator.removeFacetInIndexInternal(
								globalIndex, referenceSchema, epk, reference
							);
						}
						reportReferenceTouched(referenceSchema, scope);
					} else {
						ReferenceIndexMutator.referenceRemovalGlobal(
							epk, referenceSchema, globalIndex, referenceKey, this
						);
					}
					// entity component: entity type index + entity reduced index (only when configured)
					if (indexedForEntityComponent) {
						final ReferencedTypeEntityIndex referenceTypeIndex =
							ReferenceIndexMutator.getOrCreateReferencedTypeEntityIndex(
								this, referenceKey.referenceName(), scope
							);
						final ReferencePartition partition = getPartitionForWrite(
							scope, rrk, "unindexReferences", PartitionWriteKind.REMOVING
						);
						ReferenceIndexMutator.referenceRemovalPerComponent(
							epk, entitySchema, referenceSchema, this,
							referenceTypeIndex, partition, referenceKey,
							referenceKey.primaryKey(),
							existingDataSupplierFactory
						);
					}
					// group component: independent — group type index + group reduced index
					if (indexedForGroupComponent) {
						removeFromGroupIndexes(
							epk, entitySchema, referenceSchema, rrk, referenceKey,
							reference, scope, existingDataSupplierFactory
						);
					}
				}
			}
		}
	}

	/**
	 * Unindexes all the prices associated with the given entity within the specified scope.
	 *
	 * @param entity                      the entity whose prices need to be unindexed
	 * @param scope                       the scope within which the prices should be unindexed
	 * @param globalIndex                 the global index from which prices should be removed
	 * @param existingDataSupplierFactory a factory to obtain existing data required for price removal
	 */
	private void unindexAllPrices(
		@Nonnull Entity entity,
		@Nonnull Scope scope,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		final EntityPriceSupplier priceSupplier = existingDataSupplierFactory.getPriceSupplier();
		final ReferenceSupplier referenceSupplier = new EntityIndexedReferenceSupplier(entity, scope);

		final TriConsumer<ReferenceSchemaContract, EntityIndex, PriceWithInternalIds> priceRemovalOperation =
			(referenceSchema, index, price) -> PriceIndexMutator.priceRemove(
				this,
				referenceSchema,
				index,
				price.priceKey(),
				price,
				entity.getPriceInnerRecordHandling()
			);

		priceSupplier.getExistingPrices()
			.filter(Droppable::exists)
			.forEach(
				price -> {
					// first remove from reduced indexes, because they consult the super index
					applyOnExistingReducedIndexes(
						scope,
						referenceSupplier,
						PartitionWriteKind.REMOVING,
						(referenceSchema, target) -> {
							// a row the reference left while it was indexed for filtering only holds no price
							if (
								ReferenceIndexMutator.isIndexedReferenceFor(
									referenceSchema, scope,
									ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
								) && !isReleasedRowOfFormerIndexing(target)
							) {
								priceRemovalOperation.accept(
									referenceSchema,
									ReferenceIndexMutator.requireIndexObject(
										target, referenceSchema, "unindexAllPrices"
									),
									price
								);
							}
						}
					);
					// then remove from the super index
					//noinspection DataFlowIssue
					priceRemovalOperation.accept(null, globalIndex, price);
					priceSupplier.registerRemoval(price.priceKey());
				}
			);
	}

	/**
	 * Add entity to all indexes with passed scope.
	 *
	 * @param entity entity to be added
	 * @param scope  scope of the entity
	 */
	public void addEntityToIndexes(@Nonnull Entity entity, @Nonnull Scope scope) {
		final GlobalEntityIndex globalIndex = (GlobalEntityIndex) getOrCreateIndex(
			new EntityIndexKey(EntityIndexType.GLOBAL, scope)
		);
		final int entityPrimaryKey = entity.getPrimaryKeyOrThrowException();
		final EntitySchema entitySchema = this.getEntitySchema();
		final EntityExistingDataFactory existingDataSupplierFactory = new EntityExistingDataFactory(
			entity, entitySchema);
		// add entity from to the global index
		indexEntity(entityPrimaryKey, globalIndex);
		// add all languages to the indexes
		indexAllLocales(entity, entitySchema, globalIndex, existingDataSupplierFactory);
		// index attributes
		indexAllGlobalAttributes(entity, entitySchema, globalIndex, existingDataSupplierFactory);
		// index hierarchy (hierarchies are only in global index)
		indexHierarchyPlacement(entity, entitySchema, globalIndex);
		// index prices
		indexAllPrices(entity, scope, globalIndex, existingDataSupplierFactory);
		// index references (and their attributes)
		indexAllReferences(entity, scope, entitySchema, globalIndex, existingDataSupplierFactory);
		// index searchable values into the fulltext indexes (they live in the global index only)
		FulltextIndexMutator.indexEntity(this, globalIndex, entity);
	}

	/**
	 * Indexes all locales for the given entity into the global index - the sortable attribute compounds of every
	 * attribute locale and the language of every entity locale.
	 *
	 * Those are the locales the entity had before its running mutation (see
	 * {@link ReferenceIndexMutator#getLocalesBeforeMutation}), exactly as the reduced indexes the entity enters in the
	 * target scope receive them: {@link #applyChanges()} then moves the global index and every reduced index of the
	 * entity in the target scope to the locales the mutation added or removed. Indexing the locales the body has now
	 * would make it add a locale the target scope holds already and remove one it never received.
	 *
	 * @param entity                      The entity containing locales to be indexed.
	 * @param entitySchema                The schema of the entity providing structure and constraints.
	 * @param globalIndex                 The global index where language-specific entries will be upserted.
	 * @param existingDataSupplierFactory Factory to supply existing data necessary for the upsert operation.
	 */
	private void indexAllLocales(
		@Nonnull Entity entity,
		@Nonnull EntitySchema entitySchema,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		final int epk = entity.getPrimaryKeyOrThrowException();
		final EntityBodyStoragePart entityCnt = this.containerAccessor.getEntityStoragePart(
			this.entityType, epk, EntityExistence.MUST_EXIST
		);
		for (Locale locale : ReferenceIndexMutator.getLocalesBeforeMutation(
			this.containerAccessor, entityCnt.getAttributeLocales(), LocaleScope.ATTRIBUTE
		)) {
			upsertEntityAttributeLocaleInTargetIndex(locale, entitySchema, globalIndex, existingDataSupplierFactory);
		}
		for (Locale locale : ReferenceIndexMutator.getLocalesBeforeMutation(
			this.containerAccessor, entityCnt.getLocales(), LocaleScope.ENTITY
		)) {
			upsertEntityLocaleInTargetIndex(locale, entitySchema, globalIndex, epk);
		}
	}

	/**
	 * Indexes all global attributes for a given entity. Attributes are held in these indexes:
	 *
	 * - {@link GlobalEntityIndex}
	 * - {@link AbstractReducedEntityIndex}
	 *
	 * @param entity                      The entity containing attributes to be indexed.
	 * @param entitySchema                The schema contract of the entity providing attribute definitions.
	 * @param globalIndex                 The global index where attributes will be upserted.
	 * @param existingDataSupplierFactory The factory supplying existing data for the entity.
	 */
	private void indexAllGlobalAttributes(
		@Nonnull Entity entity,
		@Nonnull EntitySchema entitySchema,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		// now index all attributes
		for (final AttributeValue attributeValue : entity.getAttributeValues()) {
			if (!attributeValue.exists()) {
				continue;
			}
			final AttributeKey key = attributeValue.key();
			AttributeIndexMutator.executeAttributeUpsert(
				this,
				null,
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema),
				ExistingAttributeValueSupplier.NO_EXISTING_VALUE_SUPPLIER,
				globalIndex,
				globalIndex,
				key,
				attributeValue.valueOrThrowException(),
				true,
				false
			);
		}

		// index all non-localized attribute compounds
		insertInitialSuiteOfSortableAttributeCompounds(
			null, entitySchema, globalIndex, existingDataSupplierFactory
		);
	}

	/**
	 * Indexes the hierarchy placement of an entity within a global entity index.
	 *
	 * A root entity is placed as well, with a `null` parent - exactly as {@link #prepare(List)} places a newly
	 * created hierarchical entity. Placing only entities that declare a parent would leave the target scope's
	 * hierarchy index without the root, so the opposite scope transition would find nothing to un-index and the
	 * root would silently stop being queryable in the scope it moved to.
	 *
	 * @param entity       the entity whose hierarchy placement needs to be indexed
	 * @param entitySchema the schema contract of the entity
	 * @param globalIndex  the global entity index where the hierarchy placement will be indexed
	 */
	private void indexHierarchyPlacement(
		@Nonnull Entity entity,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull GlobalEntityIndex globalIndex
	) {
		if (entitySchema.isWithHierarchy()) {
			final OptionalInt parent = entity.getParent();
			setParent(
				this,
				globalIndex,
				entity.getPrimaryKeyOrThrowException(),
				parent.isPresent() ? parent.getAsInt() : null
			);
		}
	}

	/**
	 * Indexes all prices using the provided scope, global index, and data supplier factory.
	 * This method retrieves the price data using the existingDataSupplierFactory and
	 * applies the price upsert operation on the global index and reduced indexes.
	 *
	 * @param scope                       The scope within which prices should be indexed.
	 * @param globalIndex                 The global index where all prices are indexed primarily.
	 * @param existingDataSupplierFactory The factory used to obtain existing data suppliers, including price suppliers.
	 */
	private void indexAllPrices(
		@Nonnull Entity entity,
		@Nonnull Scope scope,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		final EntityPriceSupplier priceSupplier = existingDataSupplierFactory.getPriceSupplier();
		final ReferenceSupplier referenceSupplier = new EntityIndexedReferenceSupplier(entity, scope);

		final TriConsumer<ReferenceSchemaContract, EntityIndex, PriceWithInternalIds> priceUpsertOperation =
			(referenceSchema, index, price) -> PriceIndexMutator.priceUpsert(
				this,
				referenceSchema,
				index,
				price.priceKey(),
				price.innerRecordId(),
				price.validity(),
				price.priceWithoutTax(),
				price.priceWithTax(),
				price.indexed(),
				null,
				priceSupplier.getPriceInnerRecordHandling(),
				PriceIndexMutator.createPriceProvider(price)
			);
		priceSupplier.getExistingPrices()
			.filter(Droppable::exists)
			.forEach(
				price -> {
					//noinspection DataFlowIssue
					priceUpsertOperation.accept(null, globalIndex, price);
					applyOnExistingReducedIndexes(
						scope,
						referenceSupplier,
						PartitionWriteKind.ADDING,
						(referenceSchema, target) -> {
							if (ReferenceIndexMutator.isIndexedReferenceFor(
								referenceSchema, scope,
								ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING
							)) {
								priceUpsertOperation.accept(
									referenceSchema,
									ReferenceIndexMutator.requireIndexObject(
										target, referenceSchema, "indexAllPrices"
									),
									price
								);
							}
						}
					);
				}
			);
	}

	/**
	 * Uses the partition already selected by an earlier write when the move leaves the sole indexed scope.
	 * That write may have looked ahead to a representative edit scheduled after the move.
	 *
	 * @param referenceSchema schema defining the representative attributes and their indexed scopes
	 * @param reference reference row as the move unindexes it from the source scope
	 * @return the partition that currently holds the owner in the source scope
	 */
	@Nonnull
	private RepresentativeReferenceKey getSourceRepresentativeKey(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull ReferenceContract reference
	) {
		if (referenceSchema.getCardinality().allowsDuplicates() && referenceSchema.getIndexedInScopes().size() == 1 &&
			!this.memoizedRepresentativeAttributes.isEmpty()) {
			final RepresentativeReferenceKeys selected = this.memoizedRepresentativeAttributes.get(
				new ComparableReferenceKey(reference.getReferenceKey())
			);
			if (selected != null) {
				return selected.current();
			}
		}
		return getScopeMoveRepresentativeKey(referenceSchema, reference);
	}

	/**
	 * Takes the partition key from the reference row the scope move migrates - the same row whose attributes it
	 * migrates. The local mutations that follow the move apply their representative edits once the row is in the
	 * destination indexes.
	 *
	 * @param referenceSchema schema defining the representative attributes
	 * @param reference reference row the scope move migrates
	 * @return the partition key of that row
	 */
	@Nonnull
	private static RepresentativeReferenceKey getScopeMoveRepresentativeKey(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull ReferenceContract reference
	) {
		final ReferenceKey key = reference.getReferenceKey();
		return referenceSchema.getCardinality().allowsDuplicates() ?
			new RepresentativeReferenceKey(
				key, referenceSchema.getRepresentativeAttributeDefinition().getRepresentativeValues(reference)
			) :
			new RepresentativeReferenceKey(key);
	}

	/**
	 * Indexes all references and reference attributes of a given entity within the specified scope and schema by
	 * updating the global index and any relevant entity indexes. Reference attributes are held in these indexes:
	 *
	 * - {@link ReferencedTypeEntityIndex}
	 * - {@link AbstractReducedEntityIndex}
	 *
	 * @param entity                      The entity containing references to be indexed.
	 * @param scope                       The scope within which indexing is to be performed.
	 * @param entitySchema                A contract that provides the structure and rules for the entity schema.
	 * @param globalIndex                 The global index that maintains references to all entities.
	 * @param existingDataSupplierFactory Factory to supply existing data needed for indexing.
	 */
	private void indexAllReferences(
		@Nonnull Entity entity,
		@Nonnull Scope scope,
		@Nonnull EntitySchema entitySchema,
		@Nonnull GlobalEntityIndex globalIndex,
		@Nonnull EntityExistingDataFactory existingDataSupplierFactory
	) {
		assertNoReferencesAwaitingFinalHistogramAdd(scope, "indexAllReferences");
		final int epk = entity.getPrimaryKeyOrThrowException();
		// references come in name-sorted runs, so the schema resolved for the previous reference is almost always
		// the one needed again - resolve it, and the facts derived from it, once per run instead of once per
		// reference. The scope is fixed for the whole loop and the schema is immutable, so all four facts can
		// only change where the run boundary moves. The guards below keep the evaluation order identical to the
		// per-reference form they replace - `faceted` in particular is only ever evaluated under the same
		// condition that guarded it before
		ReferenceSchema lastResolvedReferenceSchema = null;
		boolean indexedForFiltering = false;
		boolean indexedForEntityComponent = false;
		boolean indexedForGroupComponent = false;
		boolean faceted = false;
		for (ReferenceContract reference : entity.getReferences()) {
			if (reference.exists()) {
				final ReferenceKey referenceKey = reference.getReferenceKey();
				if (lastResolvedReferenceSchema == null ||
					!lastResolvedReferenceSchema.getName().equals(referenceKey.referenceName())) {
					lastResolvedReferenceSchema =
						entitySchema.getReferenceOrThrowException(referenceKey.referenceName());
					indexedForFiltering = ReferenceIndexMutator.isIndexedReferenceForFiltering(
						lastResolvedReferenceSchema, scope
					);
					indexedForEntityComponent = indexedForFiltering &&
						ReferenceIndexMutator.isIndexedForEntityComponent(lastResolvedReferenceSchema, scope);
					indexedForGroupComponent = indexedForFiltering &&
						ReferenceIndexMutator.isIndexedForGroupComponent(lastResolvedReferenceSchema, scope);
					faceted = indexedForEntityComponent &&
						lastResolvedReferenceSchema.isFacetedInScope(scope);
				}
				final ReferenceSchema referenceSchema = lastResolvedReferenceSchema;
				final RepresentativeReferenceKey rrk;
				if (!this.changingExistingEntityScope) {
					rrk = getRepresentativeReferenceKey(epk, globalIndex, referenceKey, referenceSchema, true);
				} else if (indexedForFiltering) {
					rrk = getScopeMoveRepresentativeKey(referenceSchema, reference);
				} else {
					rrk = null;
				}
				if (indexedForFiltering) {
					final Integer groupId = extractActiveGroupPrimaryKey(reference);
					// global: always — add facet to global index
					ReferenceIndexMutator.referenceInsertGlobal(
						epk, referenceSchema, globalIndex, referenceKey, groupId,
						this
					);
					// entity component: entity type index + entity reduced index (only when configured)
					if (indexedForEntityComponent) {
						final ReferencedTypeEntityIndex referenceTypeIndex =
							ReferenceIndexMutator.getOrCreateReferencedTypeEntityIndex(
								this, rrk.referenceName(), scope
							);
						final ReferencePartition partition = getOrCreatePartitionForInsert(
							scope, rrk, "indexAllReferences", PartitionWriteKind.ADDING
						);
						ReferenceIndexMutator.referenceInsertPerComponent(
							epk, entitySchema, referenceSchema, this,
							referenceTypeIndex, partition, referenceKey,
							referenceKey.primaryKey(), groupId,
							existingDataSupplierFactory
						);
						// cross-reference facet indexing: only when entity component is enabled
						if (faceted) {
							for (ReferenceContract otherRef : entity.getReferences()) {
								if (ReferenceKey.FULL_COMPARATOR.compare(
									rrk.referenceKey(), otherRef.getReferenceKey()
								) != 0) {
									ReferenceIndexMutator.addFacetToPartition(
										partition,
										referenceSchema,
										referenceKey,
										groupId,
										epk,
										this
									);
								}
							}
						}
					}
					// group component: independent — group type index + group reduced index
					if (groupId != null && indexedForGroupComponent) {
						insertIntoGroupIndexes(
							epk, entitySchema, referenceSchema, rrk, referenceKey,
							groupId, scope, existingDataSupplierFactory
						);
					}
					// histogram: added at once, over the locales of the reference's own values in the full entity body
					// and - for a value with a default - every locale the entity has now, read from its in-flight body,
					// by the rule the deferred final add follows (`ReferenceIndexMutator#resolveHistogramLocales`).
					// The empty awaiting set is asserted at the start of this method. No final add is scheduled here;
					// a later mutation withdraws these values and schedules its own final add in the new scope.
					ReferenceIndexMutator.addHistogramToIndex(
						this, referenceKey, groupId, epk,
						existingDataSupplierFactory.getNormalizedReferenceAttributeValueSupplier(referenceKey),
						scope
					);
				}
			}
		}
	}

	/**
	 * Applies passed consumer function on all {@link AbstractReducedEntityIndex} related to currently existing
	 * {@link ReferenceContract} of the entity, each of them exactly once.
	 *
	 * One index can be reached from several references of the entity - every partition of a target from each
	 * duplicate reference to it, every group index from each reference in the group - while the consumers insert and
	 * remove entries the index holds once per entity, so a second visit would insert an entry again or remove it from
	 * a structure the first visit already emptied. The primary keys of the visited indexes are therefore tracked, in a
	 * set created only for the references that can reach an index twice.
	 *
	 * Entity-family partitions are acquired for writing through {@link #forEachPartitionOfTargetForWrite}, and group
	 * indexes through the group type index; both are acquired before any consumer runs. An entity-family partition is
	 * handed over in the form the acquisition found it in - an index object, or the virtual partition of a mutation
	 * writing the single-owner partitions of its reference virtually, which only its registry row represents - or a
	 * row the reference left while it was indexed for filtering only, released to a write taking content out of it
	 * (see {@link #releaseRowOfFormerIndexing}).
	 *
	 * @param scope                the scope the existing references are indexed in
	 * @param referenceSupplier    supplies the entity's currently existing reference keys
	 * @param writeKind            whether the consumer may put content into the partitions or only takes content out
	 *                             of them
	 * @param entityIndexConsumer  receives each distinct reduced index or partition with the reference schema it was
	 *                             reached through
	 * @throws ReferencePartitionReindexRequiredException when a partition is a row of the former indexing of its
	 *                                                    reference and the consumer may put content into it
	 */
	private void applyOnExistingReducedIndexes(
		@Nonnull Scope scope,
		@Nonnull ReferenceSupplier referenceSupplier,
		@Nonnull PartitionWriteKind writeKind,
		@Nonnull BiConsumer<ReferenceSchemaContract, IndexWriteTarget> entityIndexConsumer
	) {
		final EntitySchema entitySchema = getEntitySchema();
		final AtomicReference<ReferenceSchemaContract> referenceSchema = new AtomicReference<>();
		final AtomicReference<IntHashSet> visitedIndexes = new AtomicReference<>();
		referenceSupplier
			.getReferenceKeys()
			.forEach(refKey -> {
				ReferenceSchemaContract theReferenceSchema = referenceSchema.get();
				if (theReferenceSchema == null || !Objects.equals(
					refKey.referenceName(), theReferenceSchema.getName())) {
					theReferenceSchema = entitySchema.getReferenceOrThrowException(refKey.referenceName());
					referenceSchema.set(theReferenceSchema);
				}
				// entity reduced indexes (only when entity component is configured)
				if (ReferenceIndexMutator.isIndexedForEntityComponent(theReferenceSchema, scope)) {
					final ReferenceSchemaContract partitionSchema = theReferenceSchema;
					// only duplicates of one reference share partitions - the partitions of a target are all
					// resolved for each of them
					final IntHashSet visitedPartitions = partitionSchema.getCardinality().allowsDuplicates() ?
						visitedIndexes.updateAndGet(it -> it == null ? new IntHashSet() : it) : null;
					forEachPartitionOfTargetForWrite(
						scope, partitionSchema, refKey.primaryKey(), writeKind,
						// a virtual partition reaches the consumers only from a mutation writing it virtually, and
						// each consumer decides what of its write the partition's registry row takes
						partition -> {
							if (visitedPartitions == null || visitedPartitions.add(partition.getPrimaryKey())) {
								switch (partition) {
									case ReducedEntityIndex reducedIndex ->
										entityIndexConsumer.accept(partitionSchema, reducedIndex);
									case VirtualReferencePartition virtual -> entityIndexConsumer.accept(
										partitionSchema,
										ReferenceIndexMutator.requireWrittenVirtually(
											this, partitionSchema, virtual, "applyOnExistingReducedIndexes"
										)
									);
								}
							}
						}
					);
				}
				// group reduced indexes
				if (ReferenceIndexMutator.isIndexedForGroupComponent(theReferenceSchema, scope)) {
					final ReferenceContract reference = getReferencesStoragePart()
						.findReference(refKey)
						.orElse(null);
					if (reference != null) {
						final Integer groupPK = extractActiveGroupPrimaryKey(reference);
						if (groupPK != null) {
							// always use type index path to locate all reduced group indexes for a given group PK -
							// one group is shared by many references, so the group key alone would find only one
							final ReferencedTypeEntityIndex groupTypeIndex =
								ReferenceIndexMutator.getOrCreateReferencedGroupTypeEntityIndex(
									this, theReferenceSchema.getName(), scope
								);
							final int[] groupIndexPrimaryKeys = groupTypeIndex.getAllReferenceIndexes(groupPK);
							// every reference in the group resolves the same group indexes
							final IntHashSet visitedGroupIndexes =
								visitedIndexes.updateAndGet(it -> it == null ? new IntHashSet() : it);
							// every group index is acquired for writing before the first consumer runs
							final List<ReducedGroupEntityIndex> groupReducedIndexes =
								new ArrayList<>(groupIndexPrimaryKeys.length);
							for (final int groupIndexPrimaryKey : groupIndexPrimaryKeys) {
								if (visitedGroupIndexes.add(groupIndexPrimaryKey)) {
									getIndexByPrimaryKey(groupIndexPrimaryKey)
										.map(ReducedGroupEntityIndex.class::cast)
										.ifPresent(groupReducedIndexes::add);
								}
							}
							for (ReducedGroupEntityIndex groupIndex : groupReducedIndexes) {
								entityIndexConsumer.accept(theReferenceSchema, groupIndex);
							}
						}
					}
				}
			});
	}

	/**
	 * Processes all mutations that target entity references - e.g. {@link ReferenceMutation}. This method
	 * alters contents of the primary indexes - i.e. global index, reference type and referenced entity index for
	 * the particular referenced entity.
	 *
	 * Dispatches to a dedicated handler per mutation type:
	 *
	 * - {@link SetReferenceGroupMutation} → {@link #updateReferenceOnSetGroup}
	 * - {@link RemoveReferenceGroupMutation} → {@link #updateReferenceOnRemoveGroup}
	 * - {@link ReferenceAttributeMutation} → {@link #updateReferenceOnAttributeChange}
	 * - {@link InsertReferenceMutation} → {@link #updateReferenceOnInsert}
	 * - {@link RemoveReferenceMutation} → {@link #updateReferenceOnRemoval}
	 *
	 * @param referenceMutation the row mutation being applied
	 * @param entityIndex the global index of the current scope
	 * @return whether the mutation should also be propagated to sibling indexes
	 */
	public boolean updateReferences(
		@Nonnull ReferenceMutation<?> referenceMutation,
		@Nonnull GlobalEntityIndex entityIndex
	) {
		final Scope scope = getScope();
		final int epk = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.NEW);
		final ReferenceKey referenceKey = referenceMutation.getReferenceKey();
		final ReferenceSchema referenceSchema = getEntitySchema().getReferenceOrThrowException(
			referenceKey.referenceName());
		// withdraw before any handler can migrate the representative key or clean up group indexes
		if (!(referenceMutation instanceof InsertReferenceMutation)) {
			final Collection<HistogramExpressionTrigger> triggers =
				getLocalHistogramTriggers(referenceKey.referenceName(), scope);
			if (!triggers.isEmpty() &&
				canMutationChangeHistogramValues(referenceMutation, referenceSchema, triggers, scope)) {
				if (referenceMutation instanceof RemoveReferenceMutation &&
					this.containerAccessor.isEntityRemovedEntirely()) {
					removeHistogramValuesPresentForOwnerOfRemovedEntity(referenceKey, scope);
				} else {
					final HistogramReferenceIdentity identity =
						withdrawHistogramValuesAndScheduleFinalAdd(referenceKey, scope, triggers);
					if (referenceMutation instanceof RemoveReferenceMutation) {
						cancelFinalHistogramAddOfRemovedReference(identity, scope);
					}
				}
			}
		}

		final boolean entityComponentEnabled = ReferenceIndexMutator.isIndexedForEntityComponent(
			referenceSchema, scope);
		final boolean groupIndexingEnabled = ReferenceIndexMutator.isIndexedForGroupComponent(referenceSchema, scope);

		switch (referenceMutation) {
			case SetReferenceGroupMutation m -> updateReferenceOnSetGroup(
				m, entityIndex, epk, referenceKey, referenceSchema,
				entityComponentEnabled, groupIndexingEnabled, scope
			);
			case RemoveReferenceGroupMutation m -> updateReferenceOnRemoveGroup(
				m, entityIndex, epk, referenceKey, referenceSchema,
				entityComponentEnabled, groupIndexingEnabled, scope
			);
			case ReferenceAttributeMutation m -> updateReferenceOnAttributeChange(
				m, entityIndex, epk, referenceKey, referenceSchema,
				entityComponentEnabled, groupIndexingEnabled, scope
			);
			case InsertReferenceMutation __ -> updateReferenceOnInsert(
				entityIndex, epk, referenceKey, referenceSchema,
				entityComponentEnabled, scope
			);
			case RemoveReferenceMutation __ -> {
				return updateReferenceOnRemoval(
					entityIndex, epk, referenceKey, referenceSchema,
					entityComponentEnabled, groupIndexingEnabled, scope
				);
			}
			default -> throw new GenericEvitaInternalError("Unknown mutation: " + referenceMutation.getClass());
		}
		return true;
	}

	/**
	 * Handles {@link SetReferenceGroupMutation}: updates the facet group assignment in global
	 * and entity-component indexes, transfers group indexes, and defers facet expression
	 * re-evaluation. Histogram values were withdrawn and their final add scheduled before dispatch.
	 */
	private void updateReferenceOnSetGroup(
		@Nonnull SetReferenceGroupMutation mutation,
		@Nonnull GlobalEntityIndex entityIndex,
		int epk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchema referenceSchema,
		boolean entityComponentEnabled,
		boolean groupIndexingEnabled,
		@Nonnull Scope scope
	) {
		final RepresentativeReferenceKey rrk = getRepresentativeReferenceKey(
			epk, entityIndex, referenceKey, referenceSchema, true
		);
		// update facet group in global index (always)
		ReferenceIndexMutator.setFacetGroupInIndex(
			epk, entityIndex, referenceSchema,
			mutation.getReferenceKey(),
			mutation.getGroupPrimaryKey(),
			this
		);
		// entity component: update facet group in entity reduced index
		if (entityComponentEnabled) {
			// the acquisition enrols the partition even when the reference holds no facets there
			final ReferencePartition partition = getPartitionForWrite(
				scope, rrk, "updateReferenceOnSetGroup", PartitionWriteKind.ADDING
			);
			switch (partition) {
				case ReducedEntityIndex referenceIndex -> ReferenceIndexMutator.setFacetGroupInIndex(
					epk, referenceIndex, referenceSchema,
					mutation.getReferenceKey(),
					mutation.getGroupPrimaryKey(),
					this
				);
				// a partition of a reference not indexed for partitioning holds no facets, the global index alone
				// moved this one to its new group
				case VirtualReferencePartition virtual -> ReferenceIndexMutator.requireWrittenVirtually(
					this, referenceSchema, virtual, "setFacetGroupInIndex"
				);
			}
		}
		// group component: remove old group index, create new group index
		if (groupIndexingEnabled) {
			final EntitySchema entitySchema = getEntitySchema();
			final EntityStoragePartExistingDataFactory existingStoragePartFactory = getStoragePartExistingDataFactory();
			// remove from old group indexes (if old group existed)
			removeFromGroupIndexes(
				epk, entitySchema, referenceSchema, rrk, referenceKey,
				scope, existingStoragePartFactory
			);
			// insert into new group indexes
			final int newGroupPK = mutation.getGroupPrimaryKey();
			insertIntoGroupIndexes(
				epk, entitySchema, referenceSchema, rrk, referenceKey,
				newGroupPK, scope, existingStoragePartFactory
			);
		}
		// defer facet expression re-evaluation
		deferFacetExpressionReEvaluation(entityIndex, epk, referenceKey.referenceName());
	}

	/**
	 * Handles {@link RemoveReferenceGroupMutation}: removes the facet group assignment from
	 * global and entity-component indexes, cleans up group indexes, and defers facet expression
	 * re-evaluation. Histogram values were withdrawn and their final add scheduled before dispatch.
	 */
	private void updateReferenceOnRemoveGroup(
		@Nonnull RemoveReferenceGroupMutation mutation,
		@Nonnull GlobalEntityIndex entityIndex,
		int epk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchema referenceSchema,
		boolean entityComponentEnabled,
		boolean groupIndexingEnabled,
		@Nonnull Scope scope
	) {
		final RepresentativeReferenceKey rrk = getRepresentativeReferenceKey(
			epk, entityIndex, referenceKey, referenceSchema, true
		);
		// update facet group in global index (always)
		ReferenceIndexMutator.removeFacetGroupInIndex(
			epk, entityIndex, referenceSchema,
			mutation.getReferenceKey(),
			this
		);
		// entity component: update facet group in entity reduced index
		if (entityComponentEnabled) {
			// the acquisition enrols the partition even when the reference holds no facets there
			final ReferencePartition partition = getPartitionForWrite(
				scope, rrk, "updateReferenceOnRemoveGroup", PartitionWriteKind.REMOVING
			);
			switch (partition) {
				case ReducedEntityIndex referenceIndex -> ReferenceIndexMutator.removeFacetGroupInIndex(
					epk, referenceIndex, referenceSchema,
					mutation.getReferenceKey(),
					this
				);
				// a partition of a reference not indexed for partitioning holds no facets, see the set counterpart
				case VirtualReferencePartition virtual -> ReferenceIndexMutator.requireWrittenVirtually(
					this, referenceSchema, virtual, "removeFacetGroupInIndex"
				);
			}
		}
		// group component: remove from group indexes
		if (groupIndexingEnabled) {
			removeFromGroupIndexes(
				epk, getEntitySchema(), referenceSchema, rrk, referenceKey,
				scope, getStoragePartExistingDataFactory()
			);
		}
		// defer facet expression re-evaluation
		deferFacetExpressionReEvaluation(entityIndex, epk, referenceKey.referenceName());
	}

	/**
	 * Handles {@link ReferenceAttributeMutation}: updates reference attributes in entity-component
	 * and group-component indexes.
	 */
	private void updateReferenceOnAttributeChange(
		@Nonnull ReferenceAttributeMutation mutation,
		@Nonnull GlobalEntityIndex entityIndex,
		int epk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchema referenceSchema,
		boolean entityComponentEnabled,
		boolean groupIndexingEnabled,
		@Nonnull Scope scope
	) {
		final AttributeMutation attributeMutation = mutation.getAttributeMutation();
		final RepresentativeReferenceKey rrk = getRepresentativeReferenceKey(
			epk, entityIndex, referenceKey, referenceSchema, true
		);
		final EntityStoragePartExistingDataFactory existingStoragePartFactory = getStoragePartExistingDataFactory();
		// entity component: attribute update on entity type index + entity reduced index
		if (entityComponentEnabled) {
			final ReferencedTypeEntityIndex referenceTypeIndex =
				ReferenceIndexMutator.getOrCreateReferencedTypeEntityIndex(
					this, referenceKey.referenceName(), scope
				);
			final ReferencePartition partition = getPartitionForWrite(
				scope, rrk, "updateReferenceOnAttributeChange",
				attributeMutation instanceof RemoveAttributeMutation ?
					PartitionWriteKind.REMOVING : PartitionWriteKind.ADDING
			);
			ReferenceIndexMutator.attributeUpdate(
				this, existingStoragePartFactory,
				referenceTypeIndex,
				// we may pass the same index for both removal and upsert, because in
				// method `getRepresentativeReferenceKey` all data are migrated already
				partition, partition,
				referenceSchema, referenceKey, attributeMutation
			);
		}
		// group component: attribute update on group type index + group reduced index
		if (groupIndexingEnabled) {
			final ReferenceContract existingReference = getReferencesStoragePart()
				.findReference(referenceKey)
				.orElse(null);
			if (existingReference != null) {
				final Integer groupPK = extractActiveGroupPrimaryKey(existingReference);
				if (groupPK != null) {
					final ReferencedTypeEntityIndex groupTypeIndex =
						ReferenceIndexMutator.getOrCreateReferencedGroupTypeEntityIndex(
							this, referenceKey.referenceName(), scope
						);
					final ReducedGroupEntityIndex groupIndex =
						ReferenceIndexMutator.getOrCreateReferencedGroupEntityIndex(
							this, rrk, groupPK, scope
						);
					ReferenceIndexMutator.attributeUpdate(
						this, existingStoragePartFactory,
						groupTypeIndex,
						groupIndex, groupIndex,
						referenceSchema, referenceKey, attributeMutation
					);
				}
			}
		}
	}

	/**
	 * Handles {@link InsertReferenceMutation}: adds the facet to global and entity-component indexes, defers facet
	 * expression re-evaluation, and schedules the final histogram values to be added at the end of the run.
	 *
	 * Group component is not handled here — group is always assigned later via
	 * {@link SetReferenceGroupMutation}.
	 */
	private void updateReferenceOnInsert(
		@Nonnull GlobalEntityIndex entityIndex,
		int epk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchema referenceSchema,
		boolean entityComponentEnabled,
		@Nonnull Scope scope
	) {
		final EntitySchema entitySchema = getEntitySchema();
		// groupId is null at insert time — group component is handled by SetReferenceGroupMutation
		final RepresentativeReferenceKey rrk = getRepresentativeReferenceKey(
			epk, entityIndex, referenceKey, referenceSchema, false
		);
		// global: always — add facet to global index
		ReferenceIndexMutator.referenceInsertGlobal(
			epk, referenceSchema, entityIndex, referenceKey, null,
			this
		);
		// entity component: entity type index + entity reduced index
		if (entityComponentEnabled) {
			final ReferencedTypeEntityIndex referenceTypeIndex =
				ReferenceIndexMutator.getOrCreateReferencedTypeEntityIndex(
					this, referenceKey.referenceName(), scope
				);
			final ReferencePartition partition = getOrCreatePartitionForInsert(
				scope, rrk, "updateReferenceOnInsert", PartitionWriteKind.ADDING
			);
			ReferenceIndexMutator.referenceInsertPerComponent(
				epk, entitySchema, referenceSchema, this,
				referenceTypeIndex, partition, referenceKey,
				referenceKey.primaryKey(), null,
				getStoragePartExistingDataFactory()
			);
		}
		// defer re-evaluation to after storage write so expression can build
		// the reference proxy from storage — during InsertReferenceMutation the
		// reference data is not yet persisted when addFacetToIndex evaluates the
		// trigger, so cross-entity expressions ($reference.referencedEntity.*,
		// $reference.groupEntity?.*) always return false at initial evaluation
		deferFacetExpressionReEvaluation(entityIndex, epk, referenceKey.referenceName());
		scheduleFinalHistogramAddOfInsertedReference(referenceKey, scope);
	}

	/**
	 * Finds the other live rows with the same target as `key`. A reference that forbids duplicates can
	 * still have such rows in data written by an older version.
	 *
	 * @param key exact key of the row being removed
	 * @return other live rows for the same target
	 */
	@Nonnull
	private List<ReferenceContract> findOtherRowsOfTarget(@Nonnull ReferenceKey key) {
		final ReferencesStoragePart storage = getReferencesStoragePart();
		final ReferenceContract[] rows = storage.getReferences();
		List<ReferenceContract> others = null;
		for (int i = storage.findReferenceGroupStart(key.referenceName(), key.primaryKey()); i < rows.length; i++) {
			final ReferenceContract row = rows[i];
			final ReferenceKey otherKey = row.getReferenceKey();
			if (!otherKey.equalsInGeneral(key)) {
				break;
			}
			if (row.exists() && otherKey.internalPrimaryKey() != key.internalPrimaryKey()) {
				if (others == null) {
					others = new ArrayList<>(2);
				}
				others.add(row);
			}
		}
		return others == null ? List.of() : others;
	}

	/**
	 * Withdraws the removed row after its histogram values have been taken out. A shared facet stays visible
	 * while any other row of the same target still belongs to that group.
	 *
	 * @param entityIndex global index of the current scope
	 * @param epk owner primary key
	 * @param referenceKey key of the removed row
	 * @param referenceSchema schema of the removed reference
	 * @param entityComponentEnabled whether the referenced entity component is indexed
	 * @param groupIndexingEnabled whether the reference group component is indexed
	 * @param scope current indexed scope
	 * @return whether the facet must also be withdrawn from sibling indexes
	 */
	private boolean updateReferenceOnRemoval(
		@Nonnull GlobalEntityIndex entityIndex,
		int epk,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchema referenceSchema,
		boolean entityComponentEnabled,
		boolean groupIndexingEnabled,
		@Nonnull Scope scope
	) {
		final EntitySchema entitySchema = getEntitySchema();
		final RepresentativeReferenceKey rrk = getRepresentativeReferenceKey(
			epk, entityIndex, referenceKey, referenceSchema, true
		);
		// Allowed duplicates have separate representative partitions. Older forbidden duplicates share one.
		final List<ReferenceContract> survivors = referenceSchema.getCardinality().allowsDuplicates() ||
			referenceKey.isUnknownReference() ? List.of() : findOtherRowsOfTarget(referenceKey);
		boolean removeFacet = true;
		if (!survivors.isEmpty()) {
			final Integer group = extractActiveGroupPrimaryKey(
				getReferencesStoragePart().findReferenceOrThrowException(referenceKey)
			);
			for (final ReferenceContract survivor : survivors) {
				if (Objects.equals(group, extractActiveGroupPrimaryKey(survivor))) {
					removeFacet = false;
					break;
				}
			}
		}
		if (removeFacet) {
			ReferenceIndexMutator.referenceRemovalGlobal(epk, referenceSchema, entityIndex, referenceKey, this);
		} else {
			reportReferenceTouched(referenceSchema, scope);
		}
		// entity component: entity type index + entity reduced index
		if (entityComponentEnabled) {
			final ReferencedTypeEntityIndex referenceTypeIndex =
				ReferenceIndexMutator.getOrCreateReferencedTypeEntityIndex(
					this, rrk.referenceName(), scope
				);
			final ReferencePartition partition = getPartitionForWrite(
				scope, rrk, "updateReferenceOnRemoval", PartitionWriteKind.REMOVING
			);
			if (survivors.isEmpty()) {
				ReferenceIndexMutator.referenceRemovalPerComponent(
					epk, entitySchema, referenceSchema, this,
					referenceTypeIndex, partition, referenceKey,
					referenceKey.primaryKey(),
					getStoragePartExistingDataFactory()
				);
			} else {
				ReferenceIndexMutator.removeSurplusReference(
					epk, referenceSchema, this, referenceTypeIndex, partition, referenceKey,
					getStoragePartExistingDataFactory(), survivors, removeFacet
				);
			}
		}
		// group component: remove from group indexes (if reference had a group)
		if (groupIndexingEnabled) {
			removeFromGroupIndexes(
				epk, entitySchema, referenceSchema, rrk, referenceKey,
				scope, getStoragePartExistingDataFactory()
			);
		}
		return removeFacet;
	}

	/**
	 * Checks for a live sibling in the deferred action after the storage write, and re-evaluates if one remains.
	 * The caller checks that the reference has a facet trigger.
	 *
	 * @param entityIndex global index of the current scope
	 * @param epk owner of the facets
	 * @param removedRow identity of the row being withdrawn
	 */
	void deferFacetExpressionReEvaluation(
		@Nonnull GlobalEntityIndex entityIndex, int epk, @Nonnull ReferenceKey removedRow
	) {
		deferExpressionReEvaluation(() -> {
			if (!findOtherRowsOfTarget(removedRow).isEmpty()) {
				ReferenceIndexMutator.reEvaluateFacetExpressionsInAllIndexes(
					entityIndex, this, epk,
					trigger -> removedRow.referenceName().equals(trigger.getReferenceName()), true
				);
			}
		});
	}

	/**
	 * Defers re-evaluation of facet expression triggers for the given reference name.
	 * The deferred action runs after storage write so expressions can read updated data.
	 *
	 * This is used by mutations that modify reference data without removing the facet
	 * index entry (SetGroup, RemoveGroup, Insert).
	 *
	 * @param entityIndex   the global entity index
	 * @param epk           entity primary key
	 * @param referenceName name of the mutated reference
	 */
	private void deferFacetExpressionReEvaluation(
		@Nonnull GlobalEntityIndex entityIndex,
		int epk,
		@Nonnull String referenceName
	) {
		if (hasFacetExpressionTriggers()) {
			deferExpressionReEvaluation(
				() -> ReferenceIndexMutator.reEvaluateFacetExpressionsInAllIndexes(
					entityIndex, this, epk,
					trigger -> referenceName.equals(trigger.getReferenceName())
				)
			);
		}
	}


	/**
	 * Method inserts language for entity if entity lacks information about used language.
	 */
	private void upsertEntityLocale(
		@Nonnull Locale locale,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final int epk = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.NEW);
		final EntityIndex globalIndex = getOrCreateIndex(new EntityIndexKey(EntityIndexType.GLOBAL, getScope()));
		upsertEntityLocaleInTargetIndex(locale, entitySchema, globalIndex, epk);
		applyOnExistingReducedIndexes(
			getScope(),
			existingDataSupplierFactory.getReferenceSupplier(),
			PartitionWriteKind.ADDING,
			(referenceSchema, target) -> {
				// a virtual partition keeps no language records - the locales of its only owner are those of the
				// owner in the global index. Every partition of the target is visited, including the siblings other
				// owners hold under another representative key, and only a partition holding the entity may take
				// its language: a sibling would keep it after the entity left and answer `entityLocaleEquals` with
				// an entity it does not hold
				if (target instanceof EntityIndex index && index.contains(epk)) {
					upsertEntityLocaleInTargetIndex(locale, entitySchema, index, epk);
				}
			}
		);
	}

	/**
	 * Method removes language for entity.
	 */
	private void removeEntityLocale(
		@Nonnull Locale locale,
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final int epk = getPrimaryKeyToIndex(IndexType.ENTITY_INDEX, Target.EXISTING);
		final EntityIndex globalIndex = getOrCreateIndex(new EntityIndexKey(EntityIndexType.GLOBAL, getScope()));
		removeEntityLocaleInTargetIndex(locale, entitySchema, globalIndex, epk);
		// a reduced index created in this mutation holds the locales before it as well (see
		// `ReferenceIndexMutator#getLocalesBeforeMutation`), so it loses the language like any other
		applyOnExistingReducedIndexes(
			getScope(),
			existingDataSupplierFactory.getReferenceSupplier(),
			PartitionWriteKind.REMOVING,
			(referenceSchema, target) -> {
				// a virtual partition keeps no language records, and a sibling the entity does not own never received
				// it, see `upsertEntityLocale`
				if (target instanceof EntityIndex index && index.contains(epk)) {
					removeEntityLocaleInTargetIndex(locale, entitySchema, index, epk);
				}
			}
		);
	}

	/**
	 * Method inserts language for entity if entity lacks information about used language.
	 */
	private void upsertEntityAttributeLocale(
		@Nonnull Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final EntityIndex globalIndex = getOrCreateIndex(new EntityIndexKey(EntityIndexType.GLOBAL, getScope()));
		upsertEntityAttributeLocaleInTargetIndex(locale, entitySchema, globalIndex, existingDataSupplierFactory);
		applyOnExistingReducedIndexes(
			getScope(),
			existingDataSupplierFactory.getReferenceSupplier(),
			PartitionWriteKind.ADDING,
			(referenceSchema, target) ->
				upsertEntityAttributeLocaleInTargetIndex(locale, entitySchema, target, existingDataSupplierFactory)
		);
	}

	/**
	 * Method removes language for entity.
	 */
	private void removeEntityAttributeLocale(
		@Nonnull Locale locale,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final EntityIndex globalIndex = getOrCreateIndex(new EntityIndexKey(EntityIndexType.GLOBAL, getScope()));
		removeEntityAttributeLocaleInTargetIndex(locale, entitySchema, globalIndex, existingDataSupplierFactory);
		// a reduced index created in this mutation holds the locales before it as well (see
		// `ReferenceIndexMutator#getLocalesBeforeMutation`), so it loses the locale like any other
		applyOnExistingReducedIndexes(
			getScope(),
			existingDataSupplierFactory.getReferenceSupplier(),
			PartitionWriteKind.REMOVING,
			(referenceSchema, target) ->
				removeEntityAttributeLocaleInTargetIndex(locale, entitySchema, target, existingDataSupplierFactory)
		);
	}

	/**
	 * Method processes all mutations that target entity references - e.g. {@link ReferenceMutation}. This method
	 * alters contents of the secondary indexes - i.e. all referenced entity indexes that are used in the main entity
	 * except the referenced entity index that directly connects to {@link ReferenceMutation#getReferenceKey()} because
	 * this is altered in {@link #updateReferences(ReferenceMutation, GlobalEntityIndex)} method.
	 */
	public void updateReferencesInReferenceIndex(
		@Nonnull ReferenceMutation<?> referenceMutation,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex indexForRemoval,
		@Nonnull AbstractReducedEntityIndex indexForUpsert
	) {
		switch (referenceMutation) {
			case SetReferenceGroupMutation upsertReferenceGroupMutation -> ReferenceIndexMutator.setFacetGroupInIndex(
				getPrimaryKeyToIndex(IndexType.FACET_INDEX, Target.NEW),
				indexForUpsert,
				referenceSchema,
				upsertReferenceGroupMutation.getReferenceKey(),
				upsertReferenceGroupMutation.getGroupPrimaryKey(),
				this
			);
			case RemoveReferenceGroupMutation removeReferenceGroupMutation ->
				ReferenceIndexMutator.removeFacetGroupInIndex(
					getPrimaryKeyToIndex(IndexType.FACET_INDEX, Target.EXISTING),
					indexForRemoval,
					referenceSchema,
					removeReferenceGroupMutation.getReferenceKey(),
					this
				);
			case ReferenceAttributeMutation __ -> {
				// do nothing - attributes are not indexed in reduced entity index
			}
			case InsertReferenceMutation __ -> ReferenceIndexMutator.addFacetToIndex(
				indexForUpsert,
				referenceSchema,
				referenceMutation.getReferenceKey(),
				null,
				getPrimaryKeyToIndex(IndexType.FACET_INDEX, Target.NEW),
				this
			);
			case RemoveReferenceMutation __ -> ReferenceIndexMutator.removeFacetInIndex(
				indexForRemoval,
				referenceSchema,
				referenceMutation.getReferenceKey(),
				getPrimaryKeyToIndex(IndexType.FACET_INDEX, Target.EXISTING),
				this
			);
			default ->
				// SHOULD NOT EVER HAPPEN
				throw new GenericEvitaInternalError("Unknown mutation: " + referenceMutation.getClass());
		}
	}

	/**
	 * Method switches inner handling strategy for the entity - e.g. {@link SetPriceInnerRecordHandlingMutation}
	 */
	public void updatePriceHandlingForEntity(
		@Nonnull SetPriceInnerRecordHandlingMutation priceHandlingMutation,
		@Nonnull GlobalEntityIndex index
	) {
		final PricesStoragePart priceStorageContainer = getContainerAccessor()
			.getPriceStoragePart(this.entityType, getPrimaryKeyToIndex(IndexType.PRICE_INDEX, Target.EXISTING));
		final PriceInnerRecordHandling originalInnerRecordHandling = priceStorageContainer.getPriceInnerRecordHandling();
		final PriceInnerRecordHandling newPriceInnerRecordHandling = priceHandlingMutation.getPriceInnerRecordHandling();

		if (originalInnerRecordHandling != newPriceInnerRecordHandling) {

			final TriConsumer<ReferenceSchemaContract, EntityIndex, EntityIndex> pricesRemoval =
				(referenceSchema, indexForRemoval, indexForUpsert) -> {
					for (PriceWithInternalIds price : priceStorageContainer.getPrices()) {
						PriceIndexMutator.priceRemove(
							this, referenceSchema, indexForRemoval, price.priceKey(),
							price,
							originalInnerRecordHandling
						);
					}
				};

			final TriConsumer<ReferenceSchemaContract, EntityIndex, EntityIndex> pricesInsertion =
				(referenceSchema, indexForRemoval, indexForUpsert) -> {
					for (PriceWithInternalIds price : priceStorageContainer.getPrices()) {
						PriceIndexMutator.priceUpsert(
							this,
							referenceSchema, indexForUpsert, price.priceKey(),
							price.innerRecordId(),
							price.validity(),
							price.priceWithoutTax(),
							price.priceWithTax(),
							price.indexed(),
							null,
							newPriceInnerRecordHandling,
							PriceIndexMutator.createPriceProvider(price)
						);
					}
				};

			// first remove data from reduced indexes (entity + group)
			// per-unique: price leaves are set-semantic — when N references share an RGEI, the per-bucket
			// `priceRemove` must fire once per unique target index, not once per reference (otherwise the
			// second reference removes from an already-destroyed bucket and throws).
			ReferenceIndexMutator.forEachUniqueReferenceIndex(
				ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING, this,
				pricesRemoval::accept, Functions.alwaysTrue(), true,
				ReferenceIndexMutator.IterationPath.BOTH, PartitionWriteKind.REMOVING
			);

			// now we can safely remove the data from a super index
			//noinspection DataFlowIssue
			pricesRemoval.accept(null, index, index);

			// next we need to add data to super index first
			//noinspection DataFlowIssue
			pricesInsertion.accept(null, index, index);

			// and then we can add data to reduced indexes (entity + group)
			// per-unique: symmetric to the removal path above — `priceUpsert` must fire once per unique
			// target bucket so a shared RGEI does not receive duplicate inserts for the same price.
			ReferenceIndexMutator.forEachUniqueReferenceIndex(
				ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING, this,
				pricesInsertion::accept, Functions.alwaysTrue(), true,
				ReferenceIndexMutator.IterationPath.BOTH, PartitionWriteKind.ADDING
			);
		}
	}

	/**
	 * Method processes all mutations that targets entity prices - e.g. {@link PriceMutation}.
	 */
	public void updatePriceIndex(
		@Nullable ReferenceSchemaContract referenceSchema,
		@Nonnull PriceMutation priceMutation,
		@Nonnull EntityIndex indexForRemoval,
		@Nonnull EntityIndex indexForUpsert
	) {
		final PriceKey priceKey = priceMutation.getPriceKey();

		if (priceMutation instanceof final UpsertPriceMutation upsertPriceMutation) {
			final int theEntityPrimaryKey = this.getPrimaryKeyToIndex(IndexType.PRICE_INDEX, Target.NEW);
			PriceIndexMutator.priceUpsert(
				this,
				referenceSchema, indexForUpsert, priceKey,
				upsertPriceMutation.getInnerRecordId(),
				upsertPriceMutation.getValidity(),
				upsertPriceMutation.getPriceWithoutTax(),
				upsertPriceMutation.getPriceWithTax(),
				upsertPriceMutation.isIndexed(),
				this.getStoragePartExistingDataFactory().getPriceSupplier(),
				(thePriceKey, theInnerRecordId) -> {
					final OptionalInt existingInternalId = this.containerAccessor.findExistingInternalId(
						this.entityType, theEntityPrimaryKey, thePriceKey
					);
					// -1 value is used of old prices that were not indexed and thus do not have internal id
					// now all prices have internal id, so we can safely use -1 as a marker for non-existing price id
					if (existingInternalId.isPresent() && existingInternalId.getAsInt() != -1) {
						return existingInternalId.getAsInt();
					} else {
						final int newlyAssignedId = this.priceInternalIdSupplier.getAsInt();
						this.containerAccessor.registerAssignedPriceId(
							theEntityPrimaryKey, thePriceKey, newlyAssignedId);
						return newlyAssignedId;
					}
				}
			);
		} else if (priceMutation instanceof RemovePriceMutation) {
			PriceIndexMutator.priceRemove(
				this,
				referenceSchema, indexForRemoval, priceKey,
				this.getStoragePartExistingDataFactory().getPriceSupplier()
			);
		} else {
			// SHOULD NOT EVER HAPPEN
			throw new GenericEvitaInternalError("Unknown mutation: " + priceMutation.getClass());
		}
	}

	/**
	 * Method processes all mutations that targets hierarchy placement - e.g. {@link SetParentMutation}
	 * and {@link RemoveParentMutation}.
	 *
	 * A {@link RemoveParentMutation} means two different things depending on why it arrived, and the two
	 * are told apart by whether the entity is being removed entirely:
	 *
	 * - **outside a removal** it is a user clearing an entity's parent, which promotes that entity to a
	 *   root. The entity stays, reports no parent afterwards, and keeps its own subtree - so the index has
	 *   to say the same thing and the node is re-placed as a root rather than un-indexed. Un-indexing it
	 *   would make a live entity stop matching `hierarchyWithinRoot` and would orphan everything below it,
	 *   which is the mirror image of the phantom root this path exists to prevent (see #1365).
	 * - **inside a removal** it is one step of the entity's own tear-down, and the placement really does go
	 *   away.
	 *
	 * Only the second case records the tear-down in {@link #hierarchyPlacementUnindexed}, so a re-rooted
	 * entity removed later in the same batch is still un-indexed exactly once by {@link #removeEntity(int)}.
	 *
	 * @param parentMutation the {@link SetParentMutation} or {@link RemoveParentMutation} to apply
	 * @param index          the entity index whose hierarchy placement is updated
	 * @throws GenericEvitaInternalError when the passed mutation is neither of the two known parent mutations
	 */
	public void updateHierarchyPlacement(@Nonnull ParentMutation parentMutation, @Nonnull EntityIndex index) {
		if (parentMutation instanceof final SetParentMutation setMutation) {
			setParent(
				this, index,
				getPrimaryKeyToIndex(IndexType.HIERARCHY_INDEX, Target.NEW),
				setMutation.getParentPrimaryKey()
			);
			this.hierarchyPlacementUnindexed = false;
		} else if (parentMutation instanceof RemoveParentMutation) {
			if (this.containerAccessor.isEntityRemovedEntirely()) {
				removeParent(
					this, index,
					getPrimaryKeyToIndex(IndexType.HIERARCHY_INDEX, Target.EXISTING)
				);
				this.hierarchyPlacementUnindexed = true;
			} else {
				// re-root: addNode drops the previous placement first and re-adopts the orphans below it,
				// so the subtree that hung under the cleared parent follows the node to its new position
				setParent(
					this, index,
					getPrimaryKeyToIndex(IndexType.HIERARCHY_INDEX, Target.NEW),
					null
				);
			}
		} else {
			// SHOULD NOT EVER HAPPEN
			throw new GenericEvitaInternalError("Unknown mutation: " + parentMutation.getClass());
		}
	}

	/**
	 * Enumeration representing the desired target of an indexing operation (either existing an index, or a new index).
	 */
	public enum Target {
		EXISTING,
		NEW
	}

	/**
	 * A record that encapsulates two {@link RepresentativeReferenceKey} objects representing
	 * a stored key and a current key. The stored key may be null, while the current key cannot
	 * be null.
	 *
	 * This class is designed to hold references that distinguish between a persisted (stored)
	 * version and an current version of a {@link RepresentativeReferenceKey} that takes current entity mutation
	 * in account.
	 *
	 * The two fields are:
	 * - {@code stored}: A nullable reference to a {@link RepresentativeReferenceKey} representing
	 * the stored state.
	 * - {@code current}: A non-null reference to a {@link RepresentativeReferenceKey} representing
	 * the current state.
	 */
	public record RepresentativeReferenceKeys(
		@Nonnull RepresentativeReferenceKey stored,
		@Nonnull RepresentativeReferenceKey current
	) {

		/**
		 * Determines whether the stored key and the current key differ.
		 *
		 * This method compares the `stored` and `current` fields to check if they reference different
		 * {@link RepresentativeReferenceKey} objects.
		 *
		 * @return {@code true} if the `stored` key is different from the `current` key,
		 * {@code false} otherwise.
		 */
		public boolean differ() {
			return !this.stored.equals(this.current);
		}
	}

	/**
	 * One schema element this entity mutation has already reported as touched, in one scope - the deduplication key
	 * of {@link #markTouched}.
	 *
	 * Ordinary attribute, compound and reference indexing report their flags together, so these sites deduplicate
	 * at element level with a null capability. Fulltext reports its field maintenance separately and deduplicates
	 * by `SEARCHABLE`. The entity's hierarchy and price flags likewise have independent reporting sites.
	 *
	 * @param kind          kind of element, distinguishing elements that share a name
	 * @param containerName name of the reference declaring the element, or null when the entity declares it
	 * @param elementName   name of the element
	 * @param capability    the single flag being deduplicated, or null to deduplicate the element as a whole
	 * @param scope         the scope whose indexes were maintained
	 */
	private record TouchedSchemaElement(
		@Nonnull ElementKind kind,
		@Nullable String containerName,
		@Nonnull String elementName,
		@Nullable Capability capability,
		@Nonnull Scope scope
	) {
	}

	/**
	 * The index accessor of an executor writing as another owner of a partition (see
	 * {@link #createExecutorOfOtherOwner(int)}): it refuses every acquisition and every lookup, so an index write that
	 * reaches beyond the indexes the executor was handed fails loudly instead of touching the indexes of the running
	 * mutation.
	 *
	 * @param <K> the type of the index key
	 * @param <T> the type of the index
	 */
	private static final class RefusingIndexMaintainer<K extends IndexKey, T extends Index<K>>
		implements IndexMaintainer<K, T> {
		/**
		 * The primary key of the entity the executor writes as, for the failure message.
		 */
		private final int ownerPrimaryKey;

		/**
		 * Creates the accessor.
		 *
		 * @param ownerPrimaryKey the primary key of the entity the executor writes as
		 */
		RefusingIndexMaintainer(int ownerPrimaryKey) {
			this.ownerPrimaryKey = ownerPrimaryKey;
		}

		@Nonnull
		@Override
		public T getOrCreateIndex(@Nonnull K entityIndexKey) {
			throw refusal(entityIndexKey);
		}

		@Nonnull
		@Override
		public T getOrCreateIndexByPrimaryKey(int indexPrimaryKey) {
			throw refusal("primary key " + indexPrimaryKey);
		}

		@Nullable
		@Override
		public T getIndexIfExists(@Nonnull K entityIndexKey) {
			throw refusal(entityIndexKey);
		}

		@Nullable
		@Override
		public T getIndexByPrimaryKeyIfExists(int indexPrimaryKey) {
			throw refusal("primary key " + indexPrimaryKey);
		}

		@Override
		public void removeIndex(@Nonnull K entityIndexKey) {
			throw refusal(entityIndexKey);
		}

		@Nonnull
		@Override
		public T installIndex(@Nonnull K indexKey, int primaryKey, @Nonnull IntFunction<T> factory) {
			throw refusal(indexKey);
		}

		@Override
		public int allocatePartitionPrimaryKey() {
			throw refusal("a newly allocated primary key");
		}

		/**
		 * Creates the failure of a refused access.
		 *
		 * @param index the index asked for
		 * @return the failure
		 */
		@Nonnull
		private GenericEvitaInternalError refusal(@Nonnull Object index) {
			return new GenericEvitaInternalError(
				"The executor writing as entity " + this.ownerPrimaryKey + " into the indexes it was handed must " +
					"not reach the index `" + index + "`!"
			);
		}
	}

}
