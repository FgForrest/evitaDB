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

package io.evitadb.core.collection;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EntityCollectionContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.AttributeAlreadyPresentInEntitySchemaException;
import io.evitadb.api.exception.ConcurrentSchemaUpdateException;
import io.evitadb.api.exception.EntityAlreadyRemovedException;
import io.evitadb.api.exception.EntityMissingException;
import io.evitadb.api.exception.IdentifierOverflowException;
import io.evitadb.api.exception.IndexNotFoundException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.exception.SchemaNotFoundException;
import io.evitadb.api.exception.SortableAttributeCompoundSchemaException;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.QueryUtils;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.requestResponse.EvitaEntityReferenceResponse;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaRequest.ReferenceContentKey;
import io.evitadb.api.requestResponse.EvitaRequest.RequirementContext;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.DeletedHierarchy;
import io.evitadb.api.requestResponse.data.EntityClassifierWithParent;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.scope.SetEntityScopeMutation;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.InitialEntityBuilder;
import io.evitadb.api.requestResponse.data.structure.ParentChainEnd;
import io.evitadb.api.requestResponse.data.structure.ReferenceFetcher;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.data.structure.predicate.AssociatedDataValueSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.AttributeValueSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.HierarchySerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.LocaleSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.PriceContractSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceContractSerializablePredicate;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.*;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.EntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.ReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.associatedData.ModifyAssociatedDataSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.UseGlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSortableAttributeCompoundSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReflectedReferenceAttributeInheritanceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.sortableAttributeCompound.*;
import io.evitadb.api.statistics.*;
import io.evitadb.api.statistics.CollectionIndexSummary.IndexTypeCount;
import io.evitadb.core.buffer.DataStoreChanges;
import io.evitadb.core.buffer.DataStoreMemoryBuffer;
import io.evitadb.core.buffer.DataStoreReader;
import io.evitadb.core.buffer.StorageAccessScope;
import io.evitadb.core.buffer.TransactionalDataStoreMemoryBuffer;
import io.evitadb.core.buffer.TrappedChanges;
import io.evitadb.core.buffer.WarmUpDataStoreMemoryBuffer;
import io.evitadb.core.cache.CacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogExpressionTriggerRegistry;
import io.evitadb.core.catalog.CatalogRelatedDataStructure;
import io.evitadb.core.catalog.FragmentationProjection;
import io.evitadb.core.catalog.StoragePartProjection;
import io.evitadb.core.catalog.VolatileStateProjection;
import io.evitadb.core.expression.trigger.DependencyType;
import io.evitadb.core.expression.trigger.FacetExpressionTrigger;
import io.evitadb.core.expression.trigger.HistogramExpressionTrigger;
import io.evitadb.core.management.ManagementReads;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.extraResult.translator.reference.EntityFetchContentVerifier;
import io.evitadb.core.query.fetch.ReferencedEntityFetcher;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.sequence.SequenceService;
import io.evitadb.core.sequence.SequenceType;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.core.traffic.TrafficRecordingEngine;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.core.transaction.memory.TransactionalLayerProducer;
import io.evitadb.core.transaction.memory.TransactionalObjectVersion;
import io.evitadb.core.transaction.memory.TransactionalStateProducer;
import io.evitadb.core.transaction.stage.mutation.ServerEntityRemoveMutation;
import io.evitadb.core.transaction.stage.mutation.ServerEntityUpsertMutation;
import io.evitadb.dataType.DataChunk;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.champ.ChampMap;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.function.Functions;
import io.evitadb.index.*;
import io.evitadb.index.analysis.AttributeNormalizationPolicy;
import io.evitadb.index.analysis.AttributeNormalizationPolicyHeapSize;
import io.evitadb.index.analysis.AttributeNormalizationReconciler;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.analysis.BuiltWithAttributeNormalizationResolver;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.map.MapChanges;
import io.evitadb.index.map.MapChanges.ValueMerger;
import io.evitadb.index.map.PersistentTransactionalProducerMap;
import io.evitadb.index.membership.ReducedIndexMembership;
import io.evitadb.index.mutation.ConsistencyCheckingLocalMutationExecutor.ImplicitMutationBehavior;
import io.evitadb.index.mutation.ContributionVerdicts;
import io.evitadb.index.mutation.EntityIndexMutation;
import io.evitadb.index.mutation.IndexMutation;
import io.evitadb.index.mutation.IndexMutationExecutor;
import io.evitadb.index.mutation.IndexMutationExecutorRegistry;
import io.evitadb.index.mutation.IndexMutationTarget;
import io.evitadb.index.mutation.ReevaluateExpressionMutation;
import io.evitadb.index.mutation.local.EntityIndexLocalMutationExecutor;
import io.evitadb.index.mutation.local.MissingHistogramValueBehavior;
import io.evitadb.index.mutation.local.VirtualReferencePartitionWriter;
import io.evitadb.index.mutation.storagePart.ContainerizedLocalMutationExecutor;
import io.evitadb.index.reference.ReferenceChanges;
import io.evitadb.index.reference.TransactionalReference;
import io.evitadb.index.usage.SchemaCapabilityUsageProjection;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry;
import io.evitadb.spi.store.catalog.chunk.ServerChunkTransformerAccessor;
import io.evitadb.spi.store.catalog.header.HeaderInfoSupplier;
import io.evitadb.spi.store.catalog.header.model.CollectionReference;
import io.evitadb.spi.store.catalog.header.model.EntityCollectionHeader;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.persistence.CollectionStorageFootprint;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService.EntityWithFetchCount;
import io.evitadb.spi.store.catalog.persistence.EntitySchemaContext;
import io.evitadb.spi.store.catalog.persistence.StorageDescriptor;
import io.evitadb.spi.store.catalog.persistence.StoragePartPersistenceService;
import io.evitadb.spi.store.catalog.persistence.VolatileDataFootprint;
import io.evitadb.spi.store.catalog.persistence.storageParts.KeyCompressor;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeNormalizationStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.EntitySchemaStoragePart;
import io.evitadb.spi.store.catalog.shared.model.LogRecordReference;
import io.evitadb.spi.store.catalog.shared.model.PriceInternalIdContainer;
import io.evitadb.spi.store.catalog.trafficRecorder.TrafficRecorder;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.IOUtils;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Delegate;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.core.transaction.Transaction.getTransactionalLayerMaintainer;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Entity collection maintains all entities of same {@link Entity#getType()}. Entity collection could be imagined
 * as single table in RDBMS environment or document type in case of Elasticsearch or Mongo DB no sql databases.
 *
 * EntityCollection is set of records of the same type. In the relational world it would represent a table (or a single
 * main table with several other tables containing records referring to that main table). Entity collection maintains
 * all entities of the same type (i.e. same {@link EntitySchema}).
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Slf4j
public final class EntityCollection implements
	TransactionalLayerProducer<DataStoreChanges, EntityCollection>,
	EntityCollectionContract,
	DataStoreReader,
	CatalogRelatedDataStructure<EntityCollection> {

	/**
	 * The consequence and the remedy the warning about an attribute renamed over stored entities states, shared by
	 * the entity and the reference attribute variant of the warning.
	 */
	private static final String RENAMED_ATTRIBUTE_CONSEQUENCE =
		"The values the stored entities hold for it, and the indexes built from them, stay under the old name, so " +
			"filtering and sorting by the new name miss those entities. Index the entities again (a full reindex) to " +
			"move their values to the new name.";

	/**
	 * Explains the missing sort index entries after a sortable attribute compound rename.
	 */
	private static final String RENAMED_COMPOUND_CONSEQUENCE =
		"Ordering by the new name covers only entities written after the rename. " +
			"A full reindex is needed to populate the new sort index for stored entities.";

	/**
	 * Explains the stored value keys after an associated-data rename.
	 */
	private static final String RENAMED_ASSOCIATED_DATA_CONSEQUENCE =
		"Stored values stay under the old name. Load the entities again (a full reindex) with their values " +
			"under the new name.";

	/**
	 * Requested-scope mask of a mutation that writes no scope: entity removals and the counterpart mutations that
	 * reference propagation generates, which never carry a scope write. Such a mutation never starts scope
	 * reconciliation in the storage executor.
	 */
	static final int NO_REQUESTED_SCOPES = 0;

	@Getter private final long id = TransactionalObjectVersion.SEQUENCE.nextId();
	/**
	 * Contains a unique identifier of the entity type that is assigned on entity collection creation and never changes.
	 * The primary key can be used interchangeably to {@link EntitySchema#getName() String entity type}.
	 */
	@Getter private final int entityTypePrimaryKey;
	/**
	 * Performance optimization flag that keeps information whether the collection was empty when it was created.
	 */
	private final boolean emptyOnStart;
	/**
	 * EntityIndex factory implementation.
	 */
	private final EntityIndexMaintainer entityIndexCreator = new EntityIndexMaintainer();
	/**
	 * Contains entity schema in the form it was initialized during creation.
	 */
	private final EntitySchema initialSchema;
	/**
	 * Contains sequence that allows automatic assigning monotonic primary keys to the entities.
	 *
	 * The sequence guarantees uniqueness and monotonicity, not contiguity. A drawn value cannot be
	 * un-consumed, so when a single entity mutation is reverted while the surrounding transaction keeps
	 * going (partial rollback of one failed entity in a larger batch) the assigned key is simply skipped,
	 * leaving a harmless gap — nothing relies on the keys being consecutive.
	 */
	private final AtomicInteger pkSequence;
	/**
	 * Contains sequence that allows assigning monotonic primary keys to the entity indexes.
	 *
	 * Like {@link #pkSequence}, it only guarantees uniqueness and monotonicity; a value consumed for an
	 * index that is then rolled back is left as a harmless gap (an {@link AtomicInteger} cannot be un-consumed).
	 */
	private final AtomicInteger indexPkSequence;
	/**
	 * Contains the sequence for assigning {@link PriceInternalIdContainer#getInternalPriceId()} to a newly encountered
	 * prices in the input data. See {@link PriceInternalIdContainer} to see the reasons behind it. The price sequence
	 * is shared among live and archive scope to avoid ambiguities.
	 *
	 * Like {@link #pkSequence}, it only guarantees uniqueness and monotonicity; an internal price id consumed for
	 * a price whose entity mutation is then rolled back is left as a harmless gap.
	 */
	private final AtomicInteger pricePkSequence;
	/**
	 * Service allowing to recreate I/O collection service on-demand.
	 */
	private final CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> catalogPersistenceService;
	/**
	 * Collection of search indexes prepared to handle queries.
	 *
	 * Held as a persistent (structure-sharing) map because its commit is derived, not rebuilt: the next catalog version's
	 * map is path-copied from this one over the handful of keys the transaction touched, so the untouched remainder — in
	 * a production workload hundreds of thousands of entries — is carried across the version boundary as shared trie
	 * nodes instead of being walked entry by entry. The dirty-key set driving that walk is supplied explicitly by
	 * {@link #pruneMergeIndexes(TransactionalLayerMaintainer, Set)}; iteration order is unspecified, which no consumer
	 * relies on (`getIndexPrimaryKeys` is the only walk, and its consumers load each id independently).
	 */
	private final PersistentTransactionalProducerMap<EntityIndexKey, EntityIndex> indexes;
	/**
	 * Collection of search indexes indexed by their primary keys. Contains identical data as {@link #indexes} but
	 * the key in the map is their {@link EntityIndex#getPrimaryKey()}.
	 *
	 * Persistent for the same reason as {@link #indexes} and derived from the very same transaction delta: the two maps
	 * hold the SAME index instances under two different keys, so whatever the commit does to one it does to the other.
	 * {@link #pruneMergeIndexes(TransactionalLayerMaintainer, Set)} applies that single delta to both and returns them
	 * together, which is what keeps them from drifting apart.
	 */
	private final PersistentTransactionalProducerMap<Integer, EntityIndex> indexesByPrimaryKey;
	/**
	 * How many indexes {@link #indexes} holds, split by type and scope, maintained incrementally so that reporting the
	 * split does not walk a map whose size is a function of the catalog's data volume. See {@link IndexPopulation} for
	 * why the counts move at commit rather than at the call sites that create and drop indexes.
	 */
	private final IndexPopulation indexPopulation;
	/**
	 * True if collection was already terminated. No other termination will be allowed.
	 */
	private final AtomicBoolean terminated = new AtomicBoolean(false);
	/**
	 * This instance is used to cover changes in transactional memory and persistent storage reference.
	 *
	 * @see TransactionalDataStoreMemoryBuffer documentation
	 */
	private final DataStoreMemoryBuffer dataStoreBuffer;
	/**
	 * Contains wrapped reference to {@link #dataStoreBuffer} that allows to read data from the buffer using
	 * the {@link EntitySchema} of this collection.
	 */
	private final DataStoreReader dataStoreReader;
	/**
	 * Formula supervisor is an entry point to the Evita cache. The idea is that each {@link Formula} can be identified
	 * by its {@link Formula#getHash()} method and when the supervisor identifies that certain
	 * formula is frequently used in query formulas it moves its memoized results to the cache. The non-computed formula
	 * of the same hash will be exchanged in next query that contains it with the cached formula that already contains
	 * memoized result.
	 */
	private final CacheSupervisor cacheSupervisor;
	/**
	 * Counts, per capability this collection's schema declares, how many queries **requested** it against how many
	 * entity mutations **touched** it - the reading that says whether a `filterable()`, `sortable()` or `unique()` flag
	 * earns the indexes it costs. Unlike {@link io.evitadb.index.IndexActivity}, which reports one physical index, an
	 * entry here aggregates every index maintaining one schema element, because the remedial action - dropping the
	 * flag - removes all of them at once.
	 *
	 * Three properties of the holder, all deliberate:
	 *
	 * - **Non-transactional.** It is shared mutable telemetry, never part of the transactional diff layer, and a reader
	 *   may see a count advanced by a transaction that later rolls back - the maintenance work was performed anyway.
	 * - **Shared across collection versions by reference.** Every commit that dirties this collection rebuilds it, so
	 *   a registry allocated per instance would reset exactly on the collections worth measuring, and would do so
	 *   silently. It therefore rides the copy constructors like {@link #pkSequence} and {@link #cacheSupervisor} do,
	 *   and only a fresh collection or one loaded from disk mints a new one - which is what makes the counts "since
	 *   catalog load".
	 * - **Pruned when this collection adopts a new schema version** (see
	 *   {@link #exchangeSchema(EntitySchema, EntitySchema, boolean)}), so a capability dropped from the schema and
	 *   added back does not inherit the numbers accumulated before it was dropped.
	 */
	private final SchemaCapabilityUsageRegistry usageRegistry;
	/**
	 * Traffic recorder used for recording the traffic in the catalog.
	 */
	private final TrafficRecordingEngine trafficRecorder;
	/**
	 * Inner class that provides information for the {@link EntityCollectionHeader} when it's created in the persistence
	 * layer.
	 */
	private final HeaderInfoSupplier headerInfoSupplier = new EntityCollectionHeaderInfoSupplier();
	/**
	 * Service containing I/O related methods.
	 */
	private final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> persistenceService;
	/**
	 * Contains the default minimal query used when we need to fetch only the assigned primary key when
	 * entity is being inserted into database.
	 */
	private final EvitaRequest defaultMinimalQuery;
	/**
	 * This field contains reference to the CURRENT {@link Catalog} instance allowing to access {@link EntityCollection}
	 * for any of entity types that are known to the catalog this collection is part of. Reference to other collections
	 * is used to access their schema or their indexes from this collection.
	 *
	 * The reference pointer is used because when transaction is committed and new catalog is created to atomically swap
	 * changes and left old readers finish with old catalog, the entity collection copy is created, and we need to init
	 * the reference to this function lazily when new catalog is instantiated (existence of the new collection precedes
	 * the creation of the catalog copy).
	 */
	private Catalog catalog;
	/**
	 * Built-with step lists of this collection's local and reference attributes and its compounds: the normalization
	 * that the String keys already stored in its indexes were built with, which differs from the schema's declaration
	 * once a populated attribute changes it. It is kept outside the schema for the reasons given at the catalog's
	 * global counterpart, `Catalog#globalAttributeNormalizationRows`, and changes only during a schema change. It holds
	 * descriptions only; the executable functions are compiled from them by the catalog's analysis step registry.
	 */
	private final TransactionalReference<AttributeNormalizationPolicy> normalizationPolicy;

	/**
	 * Returns this collection snapshot's built-with policy.
	 *
	 * @return immutable built-with descriptions and retained identities
	 */
	@Nonnull
	public AttributeNormalizationPolicy getNormalizationPolicy() {
		return Objects.requireNonNull(this.normalizationPolicy.get());
	}

	/**
	 * Returns an immutable resolver borrowing collection rows and the catalog's authoritative global rows.
	 *
	 * @return resolver for this collection snapshot
	 */
	@Nonnull
	public AttributeNormalizationResolver getAttributeNormalizationResolver() {
		return createNormalizationResolver();
	}

	/**
	 * Builds the resolver of {@link #getAttributeNormalizationResolver()} with its concrete type.
	 *
	 * @return resolver over the current policy and the catalog's current global rows
	 */
	@Nonnull
	private BuiltWithAttributeNormalizationResolver createNormalizationResolver() {
		return new BuiltWithAttributeNormalizationResolver(this.catalog.getAnalysisStepRegistry(),
			getNormalizationPolicy(), this.catalog.getGlobalAttributeNormalizationRows());
	}

	/**
	 * Adopts owner descriptions and future child bindings for schema changes and failed-cascade rollback.
	 * Equal policies do nothing.
	 *
	 * @param policy immutable policy to adopt
	 */
	public void adoptNormalizationPolicy(@Nonnull AttributeNormalizationPolicy policy) {
		final AttributeNormalizationPolicy previous = getNormalizationPolicy();
		if (!previous.equals(policy)) {
			this.normalizationPolicy.set(policy);
			refreshNormalizationResolver(previous, this.catalog.getGlobalAttributeNormalizationRows());
			persistNormalizationPolicy(policy);
		}
	}

	/**
	 * Writes only an actual policy transition; empty metadata has no singleton on disk.
	 *
	 * @param policy the policy just adopted; the empty policy removes the stored part instead of writing it
	 */
	private void persistNormalizationPolicy(@Nonnull AttributeNormalizationPolicy policy) {
		if (AttributeNormalizationPolicy.EMPTY.equals(policy)) {
			this.dataStoreBuffer.removeByPrimaryKey(
				this.catalog.getVersion(), 1, AttributeNormalizationStoragePart.class);
		} else {
			this.dataStoreBuffer.update(this.catalog.getVersion(), new AttributeNormalizationStoragePart(policy));
		}
	}

	/**
	 * Prepares retained/legacy compound descriptions once for a reconciliation across both scopes and all locales.
	 *
	 * @return a transaction-visible probe; only relevant compound tuples are iterated
	 */
	@Nonnull
	public Predicate<AttributeIndexKey> createStringKeyPredicate() {
		return createStringKeyPredicate(seedCompounds(getInternalSchema(), getNormalizationPolicy()));
	}

	/**
	 * Adds the compounds `schema` declares to the bindings `policy` retains, so that legacy compounds stored without
	 * a binding can be probed too. A retained binding wins over the declaration.
	 *
	 * @param schema the schema whose compound declarations fill the missing bindings
	 * @param policy the persisted policy
	 * @return the policy with seeded compound bindings
	 */
	@Nonnull
	private static AttributeNormalizationPolicy seedCompounds(
		@Nonnull EntitySchemaContract schema, @Nonnull AttributeNormalizationPolicy policy
	) {
		final Map<AttributeIndexKey, List<AttributeNormalizationPolicy.ElementBinding>> compounds =
			AttributeNormalizationReconciler.describeCompounds(schema);
		compounds.putAll(policy.compounds());
		return new AttributeNormalizationPolicy(policy.rows(), compounds, policy.globalAttributes());
	}

	/**
	 * Reuses the prepared compound identities while probing transaction-visible indexes.
	 *
	 * @param policy policy whose compound bindings (already seeded) the probe evaluates against
	 * @return probe answering whether any index of this collection holds String keys for the given attribute identity
	 */
	@Nonnull
	private Predicate<AttributeIndexKey> createStringKeyPredicate(@Nonnull AttributeNormalizationPolicy policy) {
		return identity -> {
			for (final EntityIndex index : this.indexes.values()) {
				if (index.hasIndexedStringKeys(identity, policy)) {
					return true;
				}
			}
			return false;
		};
	}

	/**
	 * Tests retained compound tuples independently of the current schema.
	 *
	 * @param identity key identifying the compound
	 * @return `true` when any index of this collection holds sort keys for the compound
	 */
	private boolean hasCompoundKeys(@Nonnull AttributeIndexKey identity) {
		for (final EntityIndex index : this.indexes.values()) {
			if (index.hasSortKeys(identity)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Refreshes index slots after an effective row used by this owner changed. Callers compare local rows or select
	 * collections adopting or retaining a changed global name before entering this method.
	 */
	public void refreshNormalizationResolver() {
		final AttributeNormalizationResolver resolver = getAttributeNormalizationResolver();
		this.indexes.forEach((key, index) -> {
			this.dataStoreBuffer.getOrCreateIndexForModification(key, ignored -> index);
			index.useNormalizationResolver(resolver);
		});
	}

	/**
	 * Rebinds slots only for changed effective rows, never merely for changed compound descriptions.
	 *
	 * @param previousPolicy     the policy that was in effect before the change
	 * @param previousGlobalRows the catalog's global rows that were in effect before the change
	 */
	private void refreshNormalizationResolver(
		@Nonnull AttributeNormalizationPolicy previousPolicy,
		@Nonnull Map<String, List<AnalysisStep>> previousGlobalRows
	) {
		final AttributeNormalizationPolicy policy = getNormalizationPolicy();
		if (policy.rows().equals(previousPolicy.rows()) &&
			policy.globalAttributes().equals(previousPolicy.globalAttributes()) &&
			this.catalog.getGlobalAttributeNormalizationRows().equals(previousGlobalRows)) {
			return;
		}
		final BuiltWithAttributeNormalizationResolver resolver = createNormalizationResolver();
		final BuiltWithAttributeNormalizationResolver previous = new BuiltWithAttributeNormalizationResolver(
			this.catalog.getAnalysisStepRegistry(), previousPolicy, previousGlobalRows);
		// New compounds bind from their supplied schema; retained trees keep their captured functions. Changing
		// compound bindings alone therefore needs no resolver-slot refresh when the effective rows are unchanged.
		if (!resolver.hasSameRows(previous)) {
			refreshNormalizationResolver();
		}
	}

	/**
	 * Contains schema of the entity type that is used for formal verification of the data consistency and indexing
	 * prescription.
	 */
	private TransactionalReference<EntitySchemaDecorator> schema;

	/**
	 * Retrieves the last assigned internal primary key for pricing within the entity collection.
	 * The method determines the starting sequence value based on the entity header's current
	 * state and optionally fetches it from a global index if necessary.
	 *
	 * @param entityHeader The header of the entity collection containing information about pricing keys.
	 * @param entityCollectionPersistenceService A service that allows fetching data from persistent storage.
	 * @param catalogVersion The version of the catalog used for fetching the data related to pricing.
	 * @return The last assigned internal primary key for pricing. If no key is assigned, returns 0.
	 */
	private static int getLastAssignedPriceInternalPrimaryKey(
		@Nonnull EntityCollectionHeader entityHeader,
		@Nonnull EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> entityCollectionPersistenceService,
		long catalogVersion
	) {
		// if entity header has no last internal price id, initialized and there is global index available
		final Integer globalEntityIndexPrimaryKey = entityHeader.globalEntityIndexPrimaryKey();
		return entityHeader.lastInternalPriceId() == -1 && globalEntityIndexPrimaryKey != null ?
			// try to initialize sequence from deprecated storage key format
			entityCollectionPersistenceService.fetchLastAssignedInternalPriceIdFromGlobalIndex(
				catalogVersion,
				globalEntityIndexPrimaryKey
			).orElse(0) :
			// otherwise initialize from the last internal price id - when it's initialized, othewise start from 0
			entityHeader.lastInternalPriceId() == -1 ? 0 : entityHeader.lastInternalPriceId();
	}

	/**
	 * Standard constructor that loads all necessary data from the persistence service and initializes
	 * the collection.
	 */
	public EntityCollection(
		@Nonnull String catalogName,
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		int entityTypePrimaryKey,
		@Nonnull String entityType,
		int entityIndexesExpectedCount,
		@Nonnull CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> catalogPersistenceService,
		@Nonnull EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> entityCollectionPersistenceService,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nonnull SequenceService sequenceService,
		@Nonnull TrafficRecordingEngine trafficRecorder
	) {
		this.trafficRecorder = trafficRecorder;
		this.entityTypePrimaryKey = entityTypePrimaryKey;
		this.catalogPersistenceService = catalogPersistenceService;
		this.persistenceService = entityCollectionPersistenceService;
		this.cacheSupervisor = cacheSupervisor;
		// a collection created here is either brand new or restored from disk, and neither carries usage numbers - this
		// is the allocation that makes the counts "since catalog load". It is seeded further down, once the schema
		// naming the capabilities to seed has been read
		this.usageRegistry = new SchemaCapabilityUsageRegistry();

		try {
			final EntityCollectionHeader entityHeader = entityCollectionPersistenceService.getEntityCollectionHeader();
			this.pkSequence = sequenceService.getOrCreateSequence(
				catalogName, SequenceType.ENTITY, entityType, entityHeader.lastPrimaryKey()
			);
			this.indexPkSequence = sequenceService.getOrCreateSequence(
				catalogName, SequenceType.INDEX, entityType, entityHeader.lastEntityIndexPrimaryKey()
			);
			// we need to initialize the price sequence here, in order to initialize correctly the last internal price id
			// from older storage format when it was stored as a part of the global index
			this.pricePkSequence = sequenceService.getOrCreateSequence(
				catalogName, SequenceType.PRICE, entityType,
				getLastAssignedPriceInternalPrimaryKey(entityHeader, entityCollectionPersistenceService, catalogVersion)
			);

			// initialize container buffer
			final StoragePartPersistenceService<StorageDescriptor> storagePartPersistenceService = this.persistenceService.getStoragePartPersistenceService();
			this.dataStoreBuffer = catalogState == CatalogState.WARMING_UP ?
				new WarmUpDataStoreMemoryBuffer(storagePartPersistenceService, this::getInternalSchema) :
				new TransactionalDataStoreMemoryBuffer(this, storagePartPersistenceService);
			this.dataStoreReader = new DataStoreReaderBridge(
				this.dataStoreBuffer,
				this::getIndexByKeyIfExists,
				this::getIndexByPrimaryKeyIfExists,
				this::getInternalSchema
			);
			this.normalizationPolicy = new TransactionalReference<>(ofNullable(
				storagePartPersistenceService.getStoragePart(catalogVersion, 1, AttributeNormalizationStoragePart.class))
				.map(AttributeNormalizationStoragePart::policy).orElse(AttributeNormalizationPolicy.EMPTY));
			// initialize schema - still in constructor
			this.initialSchema = ofNullable(storagePartPersistenceService.getStoragePart(catalogVersion, 1, EntitySchemaStoragePart.class))
				.map(EntitySchemaStoragePart::entitySchema)
				.orElseGet(() -> {
					if (this.persistenceService.isNew()) {
						final EntitySchema newEntitySchema = EntitySchema._internalBuild(entityType);
						this.dataStoreBuffer.update(catalogVersion, new EntitySchemaStoragePart(newEntitySchema));
						return newEntitySchema;
					} else {
						throw new SchemaNotFoundException(catalogName, entityHeader.entityType());
					}
				});
			// the schema is only now known, and this is the call that opens the observation window of every capability
			// it declares at catalog load rather than at whenever a query first happens to name one
			this.usageRegistry.alignWith(this.initialSchema);
			// init entity indexes
			if (entityHeader.globalEntityIndexPrimaryKey() == null) {
				Assert.isPremiseValid(
					entityHeader.usedEntityIndexPrimaryKeys().isEmpty(),
					"Unexpected situation - global index doesn't exist but there are " +
						entityHeader.usedEntityIndexPrimaryKeys().size() + " reduced indexes!"
				);
				this.indexes = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(
					CollectionUtils.createHashMap(64),
					EntityIndex.class::cast
				);
				this.indexesByPrimaryKey = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(
					CollectionUtils.createHashMap(64),
					EntityIndex.class::cast
				);
			} else {
				this.indexes = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(
					CollectionUtils.createHashMap(entityIndexesExpectedCount),
					EntityIndex.class::cast
				);
				this.indexesByPrimaryKey = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(
					CollectionUtils.createHashMap(entityIndexesExpectedCount),
					EntityIndex.class::cast
				);
			}
			// the maps are empty at this point either way - the load path fills them through `addIndex`, which is what
			// grows this population, so seeding it with a walk here would count nothing
			this.indexPopulation = new IndexPopulation();

			// sanity check whether we deserialized the file offset index we expect to
			Assert.isTrue(
				entityHeader.entityType().equals(this.initialSchema.getName()),
				() -> "Deserialized schema name differs from expected entity type - expected " + entityHeader.entityType() + " got " + this.initialSchema.getName()
			);
			this.emptyOnStart = this.persistenceService.isEmpty(catalogVersion, this.dataStoreReader);
			this.defaultMinimalQuery = new EvitaRequest(
				Query.query(collection(entityType)),
				OffsetDateTime.MIN, // we don't care about the time
				EntityReference.class,
				null
			);
		} catch (RuntimeException ex) {
			// close persistence service in case of exception first
			this.persistenceService.close();
			throw ex;
		}
	}

	/**
	 * Optimized constructor that takes previous instance of the collection and reuses its data.
	 */
	public EntityCollection(
		@Nonnull String catalogName,
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		@Nonnull EntityCollection previousCollection,
		@Nonnull CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> catalogPersistenceService,
		@Nonnull SequenceService sequenceService
	) {
		this.trafficRecorder = previousCollection.trafficRecorder;
		this.normalizationPolicy = new TransactionalReference<>(previousCollection.getNormalizationPolicy());
		final String entityType = previousCollection.getSchema().getName();
		this.entityTypePrimaryKey = previousCollection.entityTypePrimaryKey;
		this.initialSchema = previousCollection.getInternalSchema();
		this.catalogPersistenceService = catalogPersistenceService;

		this.persistenceService = catalogPersistenceService.getOrCreateEntityCollectionPersistenceService(
			catalogVersion, entityType, this.entityTypePrimaryKey
		);

		final EntityCollectionHeader entityHeader = this.persistenceService.getEntityCollectionHeader();
		this.pkSequence = sequenceService.getOrCreateSequence(
			catalogName, SequenceType.ENTITY, entityType, entityHeader.lastPrimaryKey()
		);
		this.indexPkSequence = sequenceService.getOrCreateSequence(
			catalogName, SequenceType.INDEX, entityType, entityHeader.lastEntityIndexPrimaryKey()
		);
		// we need to initialize the price sequence here, in order to initialize correctly the last internal price id
		// from older storage format when it was stored as a part of the global index
		this.pricePkSequence = sequenceService.getOrCreateSequence(
			catalogName, SequenceType.PRICE, entityType,
			getLastAssignedPriceInternalPrimaryKey(entityHeader, this.persistenceService, catalogVersion)
		);

		this.dataStoreBuffer = catalogState == CatalogState.WARMING_UP ?
			new WarmUpDataStoreMemoryBuffer(this.persistenceService.getStoragePartPersistenceService(), this::getInternalSchema) :
			new TransactionalDataStoreMemoryBuffer(this, this.persistenceService.getStoragePartPersistenceService());
		this.dataStoreReader = new DataStoreReaderBridge(
			this.dataStoreBuffer,
			this::getIndexByKeyIfExists,
			this::getIndexByPrimaryKeyIfExists,
			this::getInternalSchema
		);
		final IndexTuple indexTuple = previousCollection.createIndexCopiesForNewCatalogAttachment();
		this.indexes = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(
			indexTuple.indexes(),
			EntityIndex.class::cast
		);
		this.indexesByPrimaryKey = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(
			indexTuple.indexesByPk(),
			EntityIndex.class::cast
		);
		this.indexPopulation = indexTuple.indexPopulation();
		this.cacheSupervisor = previousCollection.cacheSupervisor;
		// a catalog rename carries the same logical collection forward, so its usage numbers travel with it - the data
		// and the indexes did not change, and neither did the question of which capabilities the workload uses
		this.usageRegistry = previousCollection.usageRegistry;
		this.emptyOnStart = this.persistenceService.isEmpty(catalogVersion, this.dataStoreReader);
		this.defaultMinimalQuery = new EvitaRequest(
			Query.query(collection(entityType)),
			OffsetDateTime.MIN, // we don't care about the time
			EntityReference.class,
			null
		);
	}

	/**
	 * Private constructor used for creating new entity collection instance on transaction commit.
	 */
	private EntityCollection(
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		int entityTypePrimaryKey,
		@Nonnull EntitySchema entitySchema,
		@Nonnull AtomicInteger pkSequence,
		@Nonnull AtomicInteger indexPkSequence,
		@Nonnull AtomicInteger pricePkSequence,
		@Nonnull CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> catalogPersistenceService,
		@Nonnull EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> persistenceService,
		@Nonnull Map<EntityIndexKey, EntityIndex> indexes,
		@Nonnull Map<Integer, EntityIndex> indexesByPk,
		@Nonnull IndexPopulation indexPopulation,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nonnull SchemaCapabilityUsageRegistry usageRegistry,
		@Nonnull AttributeNormalizationPolicy normalizationPolicy,
		@Nonnull TrafficRecordingEngine trafficRecorder
	) {
		this.trafficRecorder = trafficRecorder;
		this.entityTypePrimaryKey = entityTypePrimaryKey;
		this.initialSchema = entitySchema;
		this.pkSequence = pkSequence;
		this.catalogPersistenceService = catalogPersistenceService;
		this.persistenceService = persistenceService;
		this.indexPkSequence = indexPkSequence;
		this.pricePkSequence = pricePkSequence;
		this.dataStoreBuffer = catalogState == CatalogState.WARMING_UP ?
			new WarmUpDataStoreMemoryBuffer(persistenceService.getStoragePartPersistenceService(), this::getInternalSchema) :
			new TransactionalDataStoreMemoryBuffer(this, persistenceService.getStoragePartPersistenceService());
		this.dataStoreReader = new DataStoreReaderBridge(
			this.dataStoreBuffer,
			this::getIndexByKeyIfExists,
			this::getIndexByPrimaryKeyIfExists,
			this::getInternalSchema
		);
		// `indexes` arrives as a ChampMap on the commit path, which the persistent map adopts sealed in O(1) - a plain
		// map (bulk load, compaction re-attach) is copied into the mutable warm-up buffer exactly as before
		this.indexes = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(indexes, EntityIndex.class::cast);
		this.indexesByPrimaryKey = PersistentTransactionalProducerMap.withExplicitDirtyKeyMerge(indexesByPk, EntityIndex.class::cast);
		this.indexPopulation = indexPopulation;
		this.cacheSupervisor = cacheSupervisor;
		// every caller of this constructor rebuilds an EXISTING collection - a commit, a compaction, a collection
		// rename - and hands over the registry it already had. Minting one here instead would reset the counters of
		// precisely the collections being written to, and nothing downstream would look wrong
		this.usageRegistry = usageRegistry;
		this.normalizationPolicy = new TransactionalReference<>(normalizationPolicy);
		this.emptyOnStart = this.persistenceService.isEmpty(catalogVersion, this.dataStoreReader);
		this.defaultMinimalQuery = new EvitaRequest(
			Query.query(collection(entitySchema.getName())),
			OffsetDateTime.MIN, // we don't care about the time
			EntityReference.class,
			null
		);
	}

	@Delegate(types = DataStoreReader.class)
	public DataStoreReader getDataStoreReader() {
		return this.dataStoreReader;
	}

	/**
	 * Returns the service this collection persists its storage parts through. Unlike {@link #getDataStoreReader()},
	 * which resolves single parts by key, this exposes the store itself — the only way to enumerate the collection's
	 * live record set, which diagnostics and storage-reclaim tests need in order to assert the ABSENCE of records they
	 * cannot name in advance. Read-only use only; mutating the store behind the collection's back corrupts it.
	 *
	 * @return the storage-part persistence service backing this collection
	 */
	@Nonnull
	public StoragePartPersistenceService<StorageDescriptor> getStoragePartPersistenceService() {
		return this.persistenceService.getStoragePartPersistenceService();
	}

	/**
	 * Creates the collector of a new root entity mutation applied to this collection. The collector is then shared by
	 * every implicit and reflected mutation the root mutation spawns, in this collection or in another one.
	 *
	 * The collector carries the catalog's configured {@link MissingHistogramValueBehavior}, which is the behavior of
	 * session writes; the replay of a committed mutation through {@link #applyMutation(EntityMutation)} uses
	 * {@link MissingHistogramValueBehavior#REPORT} instead.
	 *
	 * @return a fresh collector for one root entity mutation
	 */
	@Nonnull
	LocalMutationExecutorCollector createLocalMutationExecutorCollector() {
		return createLocalMutationExecutorCollector(this.catalog.getMissingHistogramValueBehavior());
	}

	/**
	 * Creates the root collector, which supplies the effective policy to every nested executor.
	 *
	 * @param missingHistogramValueBehavior the effective policy for missing histogram values
	 * @return a fresh collector for this root mutation
	 */
	@Nonnull
	private LocalMutationExecutorCollector createLocalMutationExecutorCollector(
		@Nonnull MissingHistogramValueBehavior missingHistogramValueBehavior
	) {
		return new LocalMutationExecutorCollector(
			this.catalog, this.persistenceService, this.dataStoreReader, missingHistogramValueBehavior
		);
	}

	/**
	 * The per-capability usage counters of this collection - see {@link #usageRegistry} for what they mean and how long
	 * they live. The registry is the same instance for every catalog version of one logical collection, so a caller may
	 * hold on to it across a commit; what it must not do is assume the numbers relate to a particular catalog version,
	 * because they do not.
	 *
	 * @return the registry counting this collection's schema capabilities
	 */
	@Nonnull
	public SchemaCapabilityUsageRegistry getUsageRegistry() {
		return this.usageRegistry;
	}

	@Override
	@Nonnull
	public <S extends Serializable, T extends EvitaResponse<S>> T getEntities(@Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		final QueryPlanningContext queryContext = createQueryContext(evitaRequest, session);
		final QueryPlan queryPlan = QueryPlanner.planQuery(queryContext);

		// record query information
		return this.trafficRecorder.recordQuery(
			"query", session.getId(), queryPlan
		);
	}

	@Override
	@Nonnull
	public Optional<SealedEntity> getEntity(int primaryKey, @Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		// a fetch is not planned, so the structural rules `QueryPlanner#planQuery` checks for a query are checked here,
		// and so are the names and the locales of the content it asks for - the reference content filters of the
		// requirements are evaluated directly by the reference fetcher
		assertScopeUsageValid(evitaRequest);
		EntityFetchContentVerifier.verifyEntityFetchContent(evitaRequest, getSchema(), this.catalog.getSchema());
		final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);

		// record query information
		return this.trafficRecorder.recordFetch(
			session.getId(),
			evitaRequest,
			() -> fetchEntity(primaryKey, evitaRequest, session, referenceFetcher)
		);
	}

	@Override
	@Nonnull
	public ServerEntityDecorator enrichEntity(@Nonnull EntityContract entity, @Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		// see `getEntity` - an enrichment is not planned either
		assertScopeUsageValid(evitaRequest);
		EntityFetchContentVerifier.verifyEntityFetchContent(evitaRequest, getSchema(), this.catalog.getSchema());
		final Map<String, RequirementContext> referenceEntityFetch = evitaRequest.getReferenceEntityFetch();
		// enrichment adds and never subtracts, so the named sets this entity already carries have to survive a
		// request that does not mention them. They are fetched again rather than carried over: this read may land on
		// a newer body, and a chunk built against the older one would answer out of it. What this request asks for
		// wins wherever the two name the same instance.
		final Map<ReferenceContentKey, RequirementContext> namedReferenceEntityFetch = mergeNamedReferenceRequirements(
			entity, evitaRequest.getNamedReferenceEntityFetch()
		);
		final QueryPlanningContext queryContext = createQueryContext(evitaRequest, session);
		final ReferenceFetcher referenceFetcher = referenceEntityFetch.isEmpty() &&
			namedReferenceEntityFetch.isEmpty() &&
			!evitaRequest.isRequiresEntityReferences() &&
			!evitaRequest.isRequiresParent() ?
			ReferenceFetcher.NO_IMPLEMENTATION :
			new ReferencedEntityFetcher(
				evitaRequest.getHierarchyContent(),
				referenceEntityFetch,
				namedReferenceEntityFetch,
				evitaRequest.getDefaultReferenceRequirement(),
				queryContext.createExecutionContext(),
				entity,
				new ServerChunkTransformerAccessor(evitaRequest)
			);

		// record query information
		return this.trafficRecorder.recordEnrichment(
			session.getId(),
			entity,
			evitaRequest,
			() -> applyReferenceFetcher(
				evitaRequest,
				enrichEntityInternal(entity, evitaRequest, namedReferenceEntityFetch),
				referenceFetcher
			)
		);
	}

	@Override
	@Nonnull
	public SealedEntity limitEntity(@Nonnull EntityContract entity, @Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		return limitEntityInternal((ServerEntityDecorator) entity, evitaRequest);
	}

	@Nonnull
	@Override
	public EntityBuilder createNewEntity() {
		return new InitialEntityBuilder(getSchema(), null);
	}

	@Nonnull
	@Override
	public EntityBuilder createNewEntity(int primaryKey) {
		return new InitialEntityBuilder(getSchema(), primaryKey);
	}

	@Override
	@Nonnull
	public EntityReferenceContract upsertEntity(@Nonnull EvitaSessionContract session, @Nonnull EntityMutation entityMutation) throws InvalidMutationException {
		return upsertEntityInternal(
			session,
			entityMutation,
			entityMutation.getEntityPrimaryKey() == null ? this.defaultMinimalQuery : null,
			EntityReferenceContract.class
		).orElseThrow(
			() -> new EntityMissingException(
				getEntityType(),
				entityMutation.getEntityPrimaryKey() == null ?
					ArrayUtils.EMPTY_INT_ARRAY :
					new int[]{entityMutation.getEntityPrimaryKey()},
				null
			)
		);
	}

	@Override
	@Nonnull
	public SealedEntity upsertAndFetchEntity(
		@Nonnull EvitaSessionContract session,
		@Nonnull EntityMutation entityMutation,
		@Nonnull EvitaRequest evitaRequest
	) {
		// refused before the mutation - the reference fetcher evaluating the requirements runs only after it; the
		// content it asks for is checked in `upsertEntityInternal`, against the schema the mutation may evolve
		assertScopeUsageValid(evitaRequest);
		final ServerEntityDecorator internalEntity =
			wrapToDecorator(
				evitaRequest,
				upsertEntityInternal(session, entityMutation, evitaRequest, EntityWithFetchCount.class)
					.orElseThrow(
						() -> new EntityMissingException(
							getEntityType(),
							entityMutation.getEntityPrimaryKey() == null ?
								ArrayUtils.EMPTY_INT_ARRAY :
								new int[]{entityMutation.getEntityPrimaryKey()},
							null
						)
					),
				false
			);
		final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);
		return applyReferenceFetcher(
			evitaRequest,
			internalEntity,
			referenceFetcher
		);
	}

	@Override
	public boolean deleteEntity(@Nonnull EvitaSessionContract session, int primaryKey) {
		if (this.getGlobalIndexIfExists().map(it -> it.contains(primaryKey)).orElse(false) ||
				this.getGlobalArchiveIndexIfExists().map(it -> it.contains(primaryKey)).orElse(false)) {
			deleteEntityInternal(primaryKey, session,null, Void.class);
			return true;
		} else {
			return false;
		}
	}

	@Override
	@Nonnull
	public <T extends Serializable> Optional<T> deleteEntity(@Nonnull EvitaSessionContract session, @Nonnull EvitaRequest evitaRequest) {
		// see `upsertAndFetchEntity` - refused before the entity is removed
		assertScopeUsageValid(evitaRequest);
		EntityFetchContentVerifier.verifyEntityFetchContent(evitaRequest, getSchema(), this.catalog.getSchema());
		final int[] primaryKeys = evitaRequest.getPrimaryKeys();
		Assert.isTrue(primaryKeys.length == 1, "Expected exactly one primary key to delete!");
		if (getGlobalIndexIfExists().map(it -> it.contains(primaryKeys[0])).orElse(false)) {
			final EntityWithFetchCount removedEntity = deleteEntityInternal(primaryKeys[0], session, evitaRequest, EntityWithFetchCount.class)
				.orElseThrow(
					() -> new EntityMissingException(getEntityType(), primaryKeys, null)
				);
			final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);
			final ServerEntityDecorator entity = wrapToDecorator(evitaRequest, removedEntity, false);
			//noinspection unchecked
			return this.trafficRecorder.recordEnrichment(
				session.getId(),
				entity,
				evitaRequest,
				() -> of(
					(T) applyReferenceFetcher(
						evitaRequest,
						entity,
						referenceFetcher
					)
				)
			);
		} else {
			return empty();
		}
	}

	@Override
	public int deleteEntityAndItsHierarchy(int primaryKey, @Nonnull EvitaSessionContract session) {
		return deleteEntityAndItsHierarchy(
			new EvitaRequest(
				Query.query(
					collection(getSchema().getName()),
					filterBy(entityPrimaryKeyInSet(primaryKey)),
					require(entityFetchAll())
				),
				OffsetDateTime.now(),
				EntityReference.class,
				null
			),
			session
		).deletedEntities();
	}

	@Override
	public <T extends Serializable> DeletedHierarchy<T> deleteEntityAndItsHierarchy(@Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		// see `upsertAndFetchEntity` - refused before any entity of the hierarchy is removed
		assertScopeUsageValid(evitaRequest);
		EntityFetchContentVerifier.verifyEntityFetchContent(evitaRequest, getSchema(), this.catalog.getSchema());
		final EntityIndex globalIndex = getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL));
		if (globalIndex != null) {
			final int[] primaryKeys = evitaRequest.getPrimaryKeys();
			Assert.isTrue(primaryKeys.length == 1, "Expected exactly one primary key to delete!");
			final int[] entityHierarchy = globalIndex.listHierarchyNodesFromParentIncludingItself(primaryKeys[0]).getArray();
			if (entityHierarchy.length == 0) {
				return new DeletedHierarchy<>(0, entityHierarchy, null);
			} else {
				ServerEntityDecorator removedRoot = null;
				for (int entityToRemove : entityHierarchy) {
					if (removedRoot == null) {
						final EntityWithFetchCount removedEntity = deleteEntityInternal(entityToRemove, session, evitaRequest, EntityWithFetchCount.class)
							.orElseThrow(() -> new EntityMissingException(getEntityType(), primaryKeys, null));
						removedRoot = wrapToDecorator(evitaRequest, removedEntity, false);
					} else {
						deleteEntityInternal(entityToRemove, session, evitaRequest, Void.class);
					}
				}

				final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);

				//noinspection unchecked
				return new DeletedHierarchy<>(
					entityHierarchy.length,
					entityHierarchy,
					ofNullable(removedRoot)
						.map(entity -> this.trafficRecorder.recordEnrichment(
								session.getId(),
								entity,
								evitaRequest,
								() -> (T) applyReferenceFetcherInternal(
									evitaRequest,
									referenceFetcher.initReferenceIndex(entity, this),
									referenceFetcher
								)
							)
						)
						.orElse(null)
				);
			}
		}
		return new DeletedHierarchy<>(0, new int[0], null);
	}

	@Override
	public int deleteEntities(@Nonnull EvitaSessionContract session, @Nonnull EvitaRequest evitaRequest) {
		final QueryPlanningContext queryContext = createQueryContext(evitaRequest, session);
		final QueryPlan queryPlan = QueryPlanner.planQuery(queryContext);

		final EvitaEntityReferenceResponse result = this.trafficRecorder.recordQuery(
			"delete",
			session.getId(),
			queryPlan
		);

		return result
			.getRecordData()
			.stream()
			.mapToInt(EntityReference::getPrimaryKey)
			.map(it -> this.deleteEntity(session, it) ? 1 : 0)
			.sum();
	}

	@Override
	public boolean archiveEntity(@Nonnull EvitaSessionContract session, int primaryKey) {
		if (this.getGlobalIndexIfExists().map(it -> it.contains(primaryKey)).orElse(false)) {
			changeEntityScopeInternal(primaryKey, Scope.ARCHIVED, session,null, Void.class);
			return true;
		} else {
			return false;
		}
	}

	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> archiveEntity(@Nonnull EvitaSessionContract session, @Nonnull EvitaRequest evitaRequest) {
		// see `upsertAndFetchEntity` - refused before the entity changes its scope
		assertScopeUsageValid(evitaRequest);
		EntityFetchContentVerifier.verifyEntityFetchContent(evitaRequest, getSchema(), this.catalog.getSchema());
		final int[] primaryKeys = evitaRequest.getPrimaryKeys();
		Assert.isTrue(primaryKeys.length == 1, "Expected exactly one primary key to delete!");
		if (getGlobalIndexIfExists().map(it -> it.contains(primaryKeys[0])).orElse(false)) {
			final EntityWithFetchCount archivedEntity = changeEntityScopeInternal(primaryKeys[0], Scope.ARCHIVED, session, evitaRequest, EntityWithFetchCount.class)
				.orElseThrow(() -> new EntityMissingException(getEntityType(), primaryKeys, null));
			final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);
			final ServerEntityDecorator entity = wrapToDecorator(evitaRequest, archivedEntity, false);
			//noinspection unchecked
			return this.trafficRecorder.recordEnrichment(
				session.getId(),
				entity,
				evitaRequest,
				() -> of((T) applyReferenceFetcher(evitaRequest, entity, referenceFetcher))
			);
		} else {
			return empty();
		}
	}

	@Override
	public boolean restoreEntity(@Nonnull EvitaSessionContract session, int primaryKey) {
		if (this.getGlobalArchiveIndexIfExists().map(it -> it.contains(primaryKey)).orElse(false)) {
			changeEntityScopeInternal(primaryKey, Scope.LIVE, session, null, Void.class);
			return true;
		} else {
			return false;
		}
	}

	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> restoreEntity(@Nonnull EvitaSessionContract session, @Nonnull EvitaRequest evitaRequest) {
		// see `upsertAndFetchEntity` - refused before the entity changes its scope
		assertScopeUsageValid(evitaRequest);
		EntityFetchContentVerifier.verifyEntityFetchContent(evitaRequest, getSchema(), this.catalog.getSchema());
		final int[] primaryKeys = evitaRequest.getPrimaryKeys();
		Assert.isTrue(primaryKeys.length == 1, "Expected exactly one primary key to delete!");
		if (getGlobalArchiveIndexIfExists().map(it -> it.contains(primaryKeys[0])).orElse(false)) {
			final EntityWithFetchCount restoredEntity = changeEntityScopeInternal(primaryKeys[0], Scope.LIVE, session, evitaRequest, EntityWithFetchCount.class)
				.orElseThrow(() -> new EntityMissingException(getEntityType(), primaryKeys, null));
			final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);
			final ServerEntityDecorator entity = wrapToDecorator(evitaRequest, restoredEntity, false);
			//noinspection unchecked
			return this.trafficRecorder.recordEnrichment(
				session.getId(),
				entity,
				evitaRequest,
				() -> of((T) applyReferenceFetcher(evitaRequest, entity, referenceFetcher))
			);
		} else {
			return empty();
		}
	}

	@Override
	public boolean isEmpty() {
		return this.persistenceService.isEmpty(this.catalog.getVersion(), this.dataStoreReader);
	}

	@Override
	public int size() {
		return this.persistenceService.countEntities(this.catalog.getVersion(), this.dataStoreReader);
	}

	@Override
	@Nonnull
	public SealedEntitySchema getSchema() {
		return Objects.requireNonNull(this.schema.get());
	}

	@Nonnull
	@Override
	public String getEntityType() {
		return getInternalSchema().getName();
	}

	/**
	 * Replays a committed entity mutation. Missing histogram values are reported so WAL incorporation can proceed.
	 *
	 * @param entityMutation the entity mutation to apply
	 * @throws InvalidMutationException when the mutation type is unsupported
	 */
	public void applyMutation(@Nonnull EntityMutation entityMutation) throws InvalidMutationException {
		applyMutationInternal(
			null, entityMutation, createLocalMutationExecutorCollector(MissingHistogramValueBehavior.REPORT)
		);
	}

	@Override
	public void applyMutation(
		@Nonnull EvitaSessionContract session, @Nonnull EntityMutation entityMutation
	) throws InvalidMutationException {
		applyMutationInternal(session, entityMutation, createLocalMutationExecutorCollector());
	}

	/**
	 * Applies the full entity mutation before validating and exchanging its schema.
	 * Rebuilds hierarchy roots when the finished schema enables hierarchy on a non-hierarchical collection.
	 *
	 * An update applied by a session is also refused, with the builder's error, when it makes an attribute and a
	 * sortable attribute compound share a name. A replayed update is not checked for such a clash, so a catalog that
	 * already holds such a pair still loads. Reference renames are followed on both paths, so a replay rebinds a
	 * renamed reflected reference exactly as the session that applied the update did.
	 *
	 * @param sessionId the originating session, or null during replay
	 * @param catalogSchema the catalog schema at this mutation's position in the batch
	 * @param schemaMutation the child mutations to apply in order
	 * @return the resulting entity schema
	 * @throws SchemaAlteringException when the schema update is refused
	 * @throws AttributeAlreadyPresentInEntitySchemaException when an update applied by a session gives an attribute
	 *                                                        and a sortable attribute compound the same name
	 */
	@Nonnull
	@Override
	public SealedEntitySchema updateSchema(
		@Nullable UUID sessionId,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull LocalEntitySchemaMutation... schemaMutation
	) throws SchemaAlteringException {
		// internal schema is expected to be produced on the server side
		final EntitySchema originalSchema = getInternalSchema();
		try {
			EntitySchema updatedSchema = originalSchema;
			final Set<String> updatedReferenceSchemas = CollectionUtils.createHashSet(originalSchema.getReferences().size());
			final boolean validateNamespace = sessionId != null;
			// renames are followed on replay too, so that the replay rebinds a renamed reflected reference exactly as
			// the session that validated it did - only the namespace checks are reserved for a session; a name renamed
			// away or removed maps to `null`, which `getOrDefault` returns as stored, so a reference created under that
			// name later in the batch is checked as new rather than against the reference it replaced
			final Map<String, String> referenceOrigins = CollectionUtils.createHashMap(0);
			for (final EntitySchemaMutation mutation : schemaMutation) {
				final EntitySchema before = updatedSchema;
				updatedSchema = (EntitySchema) mutation.mutate(catalogSchema, before);
				if (validateNamespace) {
					AttributeNamespaceValidator.checkDeclarations(before, updatedSchema);
				}
				if (mutation instanceof ReferenceSchemaMutation referenceMutation) {
					final String referenceName = referenceMutation.getName();
					updatedReferenceSchemas.add(referenceName);
					if (validateNamespace) {
						AttributeNamespaceValidator.checkDeclarations(
							before.getReferences().get(referenceName), updatedSchema.getReferences().get(referenceName)
						);
					}
					if (mutation instanceof ModifyReferenceSchemaNameMutation rename &&
						!referenceName.equals(rename.getNewName())) {
						referenceOrigins.put(
							rename.getNewName(), referenceOrigins.getOrDefault(referenceName, referenceName)
						);
						referenceOrigins.put(referenceName, null);
					} else if (mutation instanceof RemoveReferenceSchemaMutation) {
						referenceOrigins.put(referenceName, null);
					}
				}
			}

			Assert.isPremiseValid(updatedSchema != null, "Entity collection cannot be dropped by updating schema!");
			Assert.isPremiseValid(updatedSchema instanceof EntitySchema, "Mutation is expected to produce EntitySchema instance!");

			// checked before refreshing reflected references, which can exchange the schemas of other collections, so
			// that a refused update has not changed any other collection's schema yet
			SortableAttributeCompoundSchemaValidator.checkChangedCompounds(
				originalSchema, updatedSchema, schemaMutation
			);
			verifyReferenceCompoundRenames(catalogSchema, updatedSchema, schemaMutation);
			updatedSchema = refreshReflectedSchemas(
				originalSchema, updatedSchema, updatedReferenceSchemas, referenceOrigins, validateNamespace
			);

			warnAboutAcceleratorsAddedOverStoredEntities(originalSchema, updatedSchema);
			warnAboutReferenceIndexesMissingStoredEntities(originalSchema, updatedSchema);
			warnAboutSchemaRenamesOverStoredEntities(originalSchema, schemaMutation);

			if (updatedSchema.version() > originalSchema.version()) {
				exchangeSchema(originalSchema, updatedSchema);
			} else {
				this.catalog.getAnalysisStepRegistry().validateNormalizationDescriptions(updatedSchema);
				final AttributeNormalizationPolicy originalPolicy = getNormalizationPolicy();
				final AttributeNormalizationPolicy reconciled = reconcileNormalization(originalSchema, updatedSchema);
				try {
					adoptNormalizationPolicy(reconciled);
				} catch (RuntimeException ex) {
					adoptNormalizationPolicy(originalPolicy);
					throw ex;
				}
			}
		} finally {
			// finally, store the updated catalog schema to disk
			final EntitySchema updatedInternalSchema = getInternalSchema();
			this.dataStoreBuffer.update(this.catalog.getVersion(), new EntitySchemaStoragePart(updatedInternalSchema));
		}

		return getSchema();
	}

	@Override
	public long getVersion() {
		return this.persistenceService.getEntityCollectionHeader().version();
	}

	@Nonnull
	@Override
	public EntityCollectionStatistics getStatistics(@Nonnull Set<CatalogStatisticsComponent> components) {
		CatalogStatisticsComponent.assertCollectionLevel(components);
		// this.catalog is single-assign (see attachCatalogShell), so it is the catalog generation this collection
		// instance belongs to - the identity and the indexes walked below therefore describe the same version
		final EntityCollectionStatistics.Builder builder = EntityCollectionStatistics.builder(
			this.catalog.getIdentity(), getEntityType()
		);
		// STORAGE_SIZE and FRAGMENTATION are two readings of one listing of this collection's data store files: the
		// first attributes its bytes, the second turns the same live/waste split into a share. Measuring once is not
		// only cheaper - it is the only way the two components cannot describe different moments
		final CollectionStorageFootprint storageFootprint =
			components.contains(CatalogStatisticsComponent.STORAGE_SIZE) ||
				components.contains(CatalogStatisticsComponent.FRAGMENTATION) ?
				this.persistenceService.measureStorageFootprint() : null;
		for (final CatalogStatisticsComponent component : components) {
			switch (component) {
				// always recorded by the builder itself, since nothing else can be interpreted without it
				case IDENTITY -> { }
				case INDEX_SUMMARY -> builder.withIndexSummary(summarizeIndexes());
				case RECORD_COUNTS -> builder.withRecordCounts(countRecords());
				case STORAGE_SIZE -> builder.withStorageSize(
					measureStorageSize(Objects.requireNonNull(storageFootprint))
				);
				case STORAGE_COMPOSITION -> builder.withStorageComposition(composeStorageParts());
				case COLLECTIONS -> builder.withHeader(describeHeader());
				case VOLATILE_STATE -> builder.withVolatileState(describeVolatileState());
				case FRAGMENTATION -> builder.withFragmentation(
					describeFragmentation(Objects.requireNonNull(storageFootprint))
				);
				// a snapshot for the same reason `browseIndexes` takes one: the targeted lookups and the total they
				// are subtracted from have to come from ONE state of the map. Taken through
				// `ManagementReads#snapshotOf`, which retries a copy a concurrent warm-up write disturbs rather than
				// failing the statistic. Read against the live map, a warm-up
				// writer removing an index between the lookups and the count yields a NEGATIVE `omittedIndexCount`.
				// The cost is not uniform and is accepted deliberately: free once the map is sealed (transactional
				// mode hands back the existing trie), an `O(N)` throw-away build while warm-up still holds a
				// `HashMap`. A statistic that cannot be internally invalid is worth more than an `O(1)` that can
				// report a negative count, and this is a management call, not a query path
				case INDEX_CARDINALITY -> builder.withIndexCardinality(
					IndexCardinalityProjection.describe(
						ManagementReads.snapshotOf(this.indexes), getInternalSchema().getReferences().keySet()
					)
				);
				// unreachable - all of these are catalog-level only and the assertion above already rejected them
				case SESSIONS, COMMIT_PIPELINE, ACTIVITY, HISTORY, DURABILITY -> throw new GenericEvitaInternalError(
					"Catalog-level component `" + component + "` passed the collection-level check!"
				);
				// the arms above enumerate every constant the enum has today, but a switch *statement* is not checked
				// for exhaustiveness - a component added later would fall through and record nothing, which a client
				// reads as "not requested" rather than as the omission it is
				default -> throw new GenericEvitaInternalError(
					"Catalog statistics component `" + component + "` is not handled!"
				);
			}
		}
		return builder.build();
	}

	@Nonnull
	@Override
	public IndexBrowseResult browseIndexes(@Nonnull IndexBrowseCriteria criteria) {
		final Set<String> declaredReferences = getInternalSchema().getReferences().keySet();
		for (final String referenceName : criteria.referenceNames()) {
			// rejected rather than answered with an empty page: a typo would otherwise read as "this reference has no
			// indexes", which is the one answer an operator investigating index growth must not be given wrongly
			Assert.isTrue(
				declaredReferences.contains(referenceName),
				"Entity collection `" + getEntityType() + "` declares no reference named `" + referenceName + "`!"
			);
		}
		// an immutable snapshot, so the match count and the page contents cannot be taken from two different states -
		// in WARMING_UP the map is otherwise held mutably, where a concurrent bulk load could move the paging offset
		// out from under the walk.
		//
		// `snapshot()` rather than `sealed()`: the latter publishes the frozen map back into the collection's index
		// map, which is correct on the commit path but not from a read. It would make the next warm-up write thaw the
		// map again - an `O(N)` copy per browse - and, worse, publishing a view built by iterating a map another
		// thread is still writing would drop whatever landed during the iteration. A statistics call must not be able
		// to lose an index. Taken through `ManagementReads#snapshotOf`, which retries a copy such a write disturbs
		// rather than failing the browse
		return IndexBrowseProjection.browse(
			getEntityType(), ManagementReads.snapshotOf(this.indexes), criteria,
			this.catalog.getIdentity().catalogVersion()
		);
	}

	@Nonnull
	@Override
	public IndexDetail describeIndex(int indexPrimaryKey) throws IndexNotFoundException {
		// resolved through the primary-key map the engine already maintains for its own reference-index lookups, so
		// naming an index costs a hash lookup rather than the map walk a browse pays. No snapshot is taken: exactly
		// one index is read, so there is no second reading for it to be inconsistent with
		final EntityIndex index = getIndexByPrimaryKeyIfExists(indexPrimaryKey);
		if (index == null) {
			throw new IndexNotFoundException(getEntityType(), indexPrimaryKey);
		}
		return IndexDetailProjection.describe(getEntityType(), index,
			index.getIndexKey().type() == EntityIndexType.GLOBAL &&
				(index.getIndexKey().scope() == Scope.LIVE || getGlobalIndexIfExists().isEmpty()) ?
				this.normalizationPolicy.getHeapSizeInBytes(AttributeNormalizationPolicyHeapSize::estimate) : 0L);
	}

	@Nonnull
	@Override
	public List<SchemaCapabilityUsageStatistics> listCapabilityUsage() {
		// no snapshot and no seal, unlike the index browse above: the registry is a map bounded by the schema rather
		// than by the data, and it is read while the counters it holds keep moving - a reading that is current is what
		// the operator asked for, and there is no second reading here for it to be inconsistent with
		return SchemaCapabilityUsageProjection.project(
			getEntityType(), this.usageRegistry, this.catalog.isUsageStatisticsTracked()
		);
	}

	/**
	 * Returns the number of indexes this collection holds. Read from the size of the index map, so the cost does not
	 * depend on how large those indexes are - which is what lets the catalog sum it across all collections on every
	 * statistics request.
	 *
	 * @return number of indexes of this collection
	 */
	public int getIndexCount() {
		return this.indexPopulation.total();
	}

	/**
	 * Counts the records of this collection. `totalRecords` keeps the meaning it has always had - the number of entity
	 * body storage parts, which is what {@link #size()} reports - while the live/archived split is the cardinality of
	 * the global index of each scope.
	 *
	 * Archiving an entity moves it between global indexes but leaves its body storage part in place, so `totalRecords`
	 * has never distinguished the two; the split is the number a client actually wants. The three are read from
	 * separate sources and are deliberately not reconciled - a body part in neither global index counts towards
	 * `totalRecords` alone, and that difference is worth seeing rather than hiding.
	 *
	 * Both reads are counters (a storage-part count and a bitmap cardinality), never a walk, which is what allows the
	 * catalog to sum this across every collection on every statistics request.
	 *
	 * @return the {@link CatalogStatisticsComponent#RECORD_COUNTS} component of this collection
	 */
	@Nonnull
	public CollectionRecordCounts countRecords() {
		int liveRecords = 0;
		int archivedRecords = 0;
		for (final Scope scope : Scope.values()) {
			final EntityIndex globalIndex = getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, scope));
			if (globalIndex != null) {
				final int scopeRecords = globalIndex.size();
				switch (scope) {
					case LIVE -> liveRecords = scopeRecords;
					case ARCHIVED -> archivedRecords = scopeRecords;
					// a scope added without a counter here would silently vanish from the split while still counting
					// towards `totalRecords`, manufacturing the very reconciliation gap this record reports as signal
					default -> throw new GenericEvitaInternalError(
						"Scope `" + scope + "` has no record counter in the statistics component!"
					);
				}
			}
		}
		return new CollectionRecordCounts(size(), liveRecords, archivedRecords);
	}

	/**
	 * Breaks this collection's data store down by storage-part type - where its bytes actually go. Measured in bytes
	 * rather than record counts, because counts invert the answer whenever many small records share a data store with
	 * a few large ones; the counts travel alongside so the average per type stays exact.
	 *
	 * The breakdown describes the data store as it was last flushed. Records written but not yet flushed are absent
	 * from it, which is why the entity-body count here can trail
	 * {@link CatalogStatisticsComponent#RECORD_COUNTS} while writes are pending - bytes that have not reached the
	 * disk have no place in a breakdown of the disk.
	 *
	 * @return the {@link CatalogStatisticsComponent#STORAGE_COMPOSITION} component of this collection
	 */
	@Nonnull
	private CollectionStorageComposition composeStorageParts() {
		return new CollectionStorageComposition(
			StoragePartProjection.toStoragePartUsage(this.persistenceService.measureStoragePartComposition())
		);
	}

	/**
	 * Reads the counters this collection's storage header carries, plus the high-water mark of the largest record its
	 * data store has ever held.
	 *
	 * **`maxRecordSizeBytes` is *largest ever seen*, not *largest currently stored*.** It is only ever widened, so
	 * removing the biggest record never lowers it - see
	 * {@link io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService#getMaxRecordSizeBytes()}.
	 *
	 * @return the {@link CatalogStatisticsComponent#COLLECTIONS} component of this collection
	 */
	@Nonnull
	private CollectionHeaderInfo describeHeader() {
		final EntityCollectionHeader header = this.persistenceService.getEntityCollectionHeader();
		return new CollectionHeaderInfo(
			header.entityTypePrimaryKey(),
			header.version(),
			header.lastPrimaryKey(),
			header.lastEntityIndexPrimaryKey(),
			header.lastInternalPriceId(),
			header.lastKeyId(),
			this.persistenceService.getMaxRecordSizeBytes(),
			// `0` is the storage layer's "this header carries no timestamp" - a header written before 2026.3 - and it
			// becomes an explicit absence here rather than an epoch-zero instant a client would render as a date
			header.lastModifiedMillis() == 0L ?
				null :
				OffsetDateTime.ofInstant(Instant.ofEpochMilli(header.lastModifiedMillis()), ZoneId.systemDefault())
		);
	}

	/**
	 * Reports what this collection's data store holds in memory rather than on disk.
	 *
	 * @return the {@link CatalogStatisticsComponent#VOLATILE_STATE} component of this collection
	 */
	@Nonnull
	private DataStoreVolatileState describeVolatileState() {
		return VolatileStateProjection.toDataStoreVolatileState(measureVolatileData());
	}

	/**
	 * Reports what this collection's data store holds in memory rather than on disk, in the storage layer's own shape.
	 *
	 * Public rather than private because the catalog folds every collection's footprint into its own to answer
	 * {@link CatalogStatisticsComponent#VOLATILE_STATE} at catalog level and lives in another package. Folding the
	 * already-projected API records instead would put the `min` rule for the retained-history timestamp in a second
	 * place.
	 *
	 * @return what this collection's data store holds that is not on disk
	 */
	@Nonnull
	public VolatileDataFootprint measureVolatileData() {
		return this.persistenceService.measureVolatileData();
	}

	/**
	 * Projects the measured footprint of this collection's data store files onto the component that reports it.
	 *
	 * @param footprint the listing the caller measured for this request
	 * @return the {@link CatalogStatisticsComponent#STORAGE_SIZE} component of this collection
	 */
	@Nonnull
	private static CollectionStorageSize measureStorageSize(@Nonnull CollectionStorageFootprint footprint) {
		return new CollectionStorageSize(
			footprint.totalBytes(),
			footprint.liveBytes(),
			footprint.wasteBytes(),
			footprint.awaitingDeletionBytes(),
			footprint.unaccountedBytes()
		);
	}

	/**
	 * Describes how much of this collection's data store is dead weight and when the engine will reclaim it.
	 *
	 * The live and waste bytes come from the footprint the caller already measured - see the comment at that call
	 * site - while the eligibility flag and the projected time come from the persistence layer, which owns the
	 * compaction predicate and must remain the only thing that evaluates it.
	 *
	 * @param footprint the listing the caller measured for this request
	 * @return the {@link CatalogStatisticsComponent#FRAGMENTATION} component of this collection
	 */
	@Nonnull
	private DataStoreFragmentation describeFragmentation(@Nonnull CollectionStorageFootprint footprint) {
		return FragmentationProjection.toDataStoreFragmentation(
			footprint, this.persistenceService.measureCompactionForecast()
		);
	}

	/**
	 * Counts this collection's indexes per (type, scope) pair. Pairs with no index are omitted rather than reported as
	 * zero.
	 *
	 * @return the {@link CatalogStatisticsComponent#INDEX_SUMMARY} component of this collection
	 */
	@Nonnull
	private CollectionIndexSummary summarizeIndexes() {
		// read out of the maintained per-(type, scope) counters rather than walked: a production collection holds
		// hundreds of thousands of per-referenced-entity indexes and this component is polled, so the reading is over
		// a dozen cells rather than over the index map
		final EntityIndexType[] types = EntityIndexType.values();
		final Scope[] scopes = Scope.values();
		final int[][] countsByTypeAndScope = new int[types.length][scopes.length];
		int totalIndexCount = 0;
		int occupiedPairCount = 0;
		for (int type = 0; type < types.length; type++) {
			for (int scope = 0; scope < scopes.length; scope++) {
				final int count = this.indexPopulation.countOf(types[type], scopes[scope]);
				countsByTypeAndScope[type][scope] = count;
				totalIndexCount += count;
				if (count > 0) {
					occupiedPairCount++;
				}
			}
		}
		final IndexTypeCount[] byTypeAndScope = new IndexTypeCount[occupiedPairCount];
		int index = 0;
		for (int type = 0; type < types.length; type++) {
			for (int scope = 0; scope < scopes.length; scope++) {
				if (countsByTypeAndScope[type][scope] > 0) {
					byTypeAndScope[index++] = new IndexTypeCount(
						types[type], scopes[scope], countsByTypeAndScope[type][scope]
					);
				}
			}
		}
		return new CollectionIndexSummary(totalIndexCount, byTypeAndScope);
	}

	/**
	 * Checks whether the process, task, or operation has been terminated.
	 *
	 * @return true if the process is terminated, false otherwise.
	 */
	public boolean isTerminated() {
		return this.terminated.get();
	}

	@Override
	public void terminate() {
		Assert.isTrue(
			this.terminated.compareAndSet(false, true),
			"Collection was already terminated!"
		);
		Assert.isPremiseValid(
			!Transaction.isTransactionAvailable(),
			"Entity collection cannot be terminated within transaction!"
		);
		IOUtils.closeQuietly(this.persistenceService::close);
	}

	/**
	 * Notifies that other entity type in catalog has been renamed. When any of reference in this schema refers to
	 * the renamed entity schema, it needs to be automatically altered to refer to the new name.
	 *
	 * @param oldName       the old name of the entity type
	 * @param newCollection the instance of the updated (renamed) collection
	 * @return {@code true} if the schema was updated, {@code false} otherwise
	 */
	public boolean notifyEntityTypeRenamed(@Nonnull String oldName, @Nonnull EntityCollection newCollection) {
		final EntitySchema originalSchema = getInternalSchema();
		final SealedEntitySchema newSchema = newCollection.getSchema();
		final String newSchemaName = newSchema.getName();

		EntitySchema updatedSchema = originalSchema;
		for (ReferenceSchemaContract referenceSchemaContract : originalSchema.getReferences().values()) {
			if (referenceSchemaContract.isReferencedEntityTypeManaged() && referenceSchemaContract.getReferencedEntityType().equals(oldName)) {
				if (referenceSchemaContract instanceof ReflectedReferenceSchema referenceSchema) {
					final Optional<ReferenceSchemaContract> updatedReference = newSchema.getReference(referenceSchema.getReflectedReferenceName());
					if (updatedReference.isPresent()) {
						updatedSchema = updatedSchema.withReplacedReferenceSchema(
							// a rename changes no indexed scope, so the plain binding is exact
							referenceSchema.withReferencedSchema(updatedReference.get())
								.withUpdatedReferencedEntityType(newSchemaName)
						);
					} else {
						updatedSchema = updatedSchema.withReplacedReferenceSchema(
							referenceSchema.withUpdatedReferencedEntityType(newSchemaName)
						);
					}
				} else if (referenceSchemaContract instanceof ReferenceSchema referenceSchema) {
					updatedSchema = updatedSchema.withReplacedReferenceSchema(
						referenceSchema.withUpdatedReferencedEntityType(newSchemaName)
					);
				}
			}
			if (referenceSchemaContract.isReferencedGroupTypeManaged() && Objects.equals(referenceSchemaContract.getReferencedGroupType(), oldName)) {
				if (referenceSchemaContract instanceof ReferenceSchema referenceSchema) {
					updatedSchema = updatedSchema.withReplacedReferenceSchema(
						referenceSchema.withUpdatedReferencedGroupType(newSchemaName)
					);
				}
			}
		}
		if (originalSchema != updatedSchema) {
			exchangeSchema(originalSchema, updatedSchema);
			return true;
		} else {
			return false;
		}
	}

	/**
	 * Method is part of internal API and should be called at the moment entity collection is first created.
	 * It should initialize all {@link ReflectedReferenceSchemaContract} in {@link EntitySchemaContract} with copies
	 * that contain reference to the original {@link ReferenceSchemaContract} they relate to. This is necessary to
	 * properly calculate inherited properties and attributes.
	 */
	public void initSchema() {
		final EntitySchema originalSchema = getInternalSchema();
		final EntitySchema boundSchema = bindReflectedReferences(
			originalSchema,
			entityType -> this.catalog.getCollectionForEntity(entityType).map(EntityCollectionContract::getSchema)
		);
		// exchange schema if it was updated
		if (boundSchema != originalSchema) {
			exchangeSchema(originalSchema, boundSchema, false);
		}
	}

	/**
	 * Binds every reflected reference of a stored schema to the reference it reflects, so that whatever the reflected
	 * reference inherits from it - its indexing, its indexed components, its attributes - can be answered. A reflected
	 * reference whose source entity type or source reference cannot be found is left as it is. This is the binding
	 * {@link #initSchema()} performs when a catalog loads; the storage protocol migrations use it to classify the
	 * stored indexes of a collection against the very schema the loaded catalog will have.
	 *
	 * @param schema       the schema as stored
	 * @param schemaLookup finds the schema of another entity type of the catalog by its name
	 * @return the schema with its reflected references bound, or the very same instance when there is nothing to bind
	 */
	@Nonnull
	public static EntitySchema bindReflectedReferences(
		@Nonnull EntitySchema schema,
		@Nonnull Function<String, Optional<? extends EntitySchemaContract>> schemaLookup
	) {
		final Collection<ReferenceSchemaContract> referenceSchemas = schema.getReferences().values();
		final List<ReferenceSchemaContract> updatedReferenceSchemas = new ArrayList<>(referenceSchemas.size());
		for (ReferenceSchemaContract referenceSchema : referenceSchemas) {
			if (referenceSchema instanceof ReflectedReferenceSchema reflectedReferenceSchema) {
				// the plain binding, never `withReferencedSchemaAfterSchemaChange`: this runs on catalog load (and on the
				// goLive / handover rebuilds), where the schema is the stored one and nothing about it has changed - a
				// stored scope indexed without components never indexed anything, and filling it here would make it
				// claim indexes that were never built and silence the checks that refuse it
				findReflectedReference(schema, reflectedReferenceSchema, schemaLookup, new HashSet<>(4))
					.ifPresent(
						originalReference -> updatedReferenceSchemas.add(
							reflectedReferenceSchema.withReferencedSchema(originalReference)
						)
					);
			}
		}
		return updatedReferenceSchemas.isEmpty() ?
			schema :
			schema.withReplacedReferenceSchema(updatedReferenceSchemas.toArray(ReferenceSchemaContract[]::new));
	}

	/**
	 * Finds the reference a reflected reference reflects. When that reference is itself a reflected reference the
	 * lookup returns unbound, it is bound first, along the whole chain of reflections. The storage migrations look up
	 * the schemas as stored, and a catalog load binds its collections one at a time, so a schema of another entity
	 * type may not be bound yet. Binding to an unbound reflected reference fails as soon as the binding reads a
	 * property both of them inherit, such as `faceted`.
	 *
	 * In a valid schema the chain of reflections ends in a plain reference. A cycle ends the search with nothing found,
	 * and the reflected reference is then left as it is, like one whose source cannot be found.
	 *
	 * @param schema             the schema that holds the reflected reference
	 * @param reflectedReference the reflected reference whose source is looked up
	 * @param schemaLookup       finds the schema of another entity type of the catalog by its name
	 * @param visited            the reflected references already met on the chain, as entity type and reference name
	 * @return the source reference, bound when it is a reflected reference itself, or empty when it cannot be found
	 */
	@Nonnull
	private static Optional<ReferenceSchemaContract> findReflectedReference(
		@Nonnull EntitySchemaContract schema,
		@Nonnull ReflectedReferenceSchema reflectedReference,
		@Nonnull Function<String, Optional<? extends EntitySchemaContract>> schemaLookup,
		@Nonnull Set<Entry<String, String>> visited
	) {
		if (!visited.add(Map.entry(schema.getName(), reflectedReference.getName()))) {
			return empty();
		}
		final String targetEntityType = reflectedReference.getReferencedEntityType();
		// a self referenced schema is its own target
		final Optional<? extends EntitySchemaContract> targetEntitySchema = schema.getName().equals(targetEntityType) ?
			of(schema) : schemaLookup.apply(targetEntityType);
		if (targetEntitySchema.isEmpty()) {
			return empty();
		}
		final EntitySchemaContract targetSchema = targetEntitySchema.get();
		final Optional<ReferenceSchemaContract> sourceReference = targetSchema.getReference(
			reflectedReference.getReflectedReferenceName()
		);
		if (
			sourceReference.isPresent() &&
				sourceReference.get() instanceof ReflectedReferenceSchema reflectedSource &&
				!reflectedSource.isReflectedReferenceAvailable()
		) {
			return findReflectedReference(targetSchema, reflectedSource, schemaLookup, visited)
				.map(reflectedSource::withReferencedSchema);
		}
		return sourceReference;
	}

	/**
	 * Fetches a list of SealedEntity objects based on the provided primary keys, the EvitaRequest, and session
	 * information. Method is part of the internal API and is used to fetch entities from the underlying storage as
	 * a part of the larger query - thus it doesn't record data into {@link TrafficRecorder}.
	 *
	 * @param primaryKeys an array of integer values representing the primary keys of the entities to be fetched
	 * @param evitaRequest an instance of EvitaRequest that contains the request parameters
	 * @param session an instance of EvitaSessionContract that represents the current session context
	 *
	 * @return a list of SealedEntity objects matching the provided primary keys and request parameters
	 */
	@Nonnull
	public List<SealedEntity> fetchEntities(@Nonnull int[] primaryKeys, @Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);
		return fetchEntities(primaryKeys, evitaRequest, session, referenceFetcher);
	}

	/**
	 * Fetches an entity based on the provided primary key and session details. Method is part of the internal API and
	 * is used to fetch entities from the underlying storage as a part of the larger query - thus it doesn't record data
	 * into {@link TrafficRecorder}.
	 *
	 * @param primaryKey the unique identifier for the desired entity
	 * @param evitaRequest the request object containing parameters and configurations for fetching the entity
	 * @param session the session contract that manages interaction contexts for fetching entities
	 * @return an {@link Optional} containing the sealed entity if found, otherwise an empty Optional
	 */
	@Nonnull
	public Optional<SealedEntity> fetchEntity(int primaryKey, @Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		final ReferenceFetcher referenceFetcher = createReferenceFetcher(evitaRequest, session);
		return fetchEntity(primaryKey, evitaRequest, session, referenceFetcher);
	}

	/**
	 * Retrieves a list of `SealedEntity` objects based on the given primary keys, request parameters,
	 * session context, and reference fetcher. This method ensures that each entity is retrieved
	 * in its current version and applies any necessary limitations and reference fetching specified
	 * by the request.
	 *
	 * @param primaryKeys An array of primary keys used to identify the entities to be retrieved.
	 * @param evitaRequest An object containing the request parameters and options for retrieving the entities.
	 * @param session The session context in which the entities are being retrieved.
	 * @param referenceFetcher A utility for fetching additional references associated with the entities.
	 * @return A list of `SealedEntity` objects that have been retrieved according to the specified parameters.
	 */
	@Nonnull
	public List<SealedEntity> fetchEntities(
		@Nonnull int[] primaryKeys,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull EvitaSessionContract session,
		@Nonnull ReferenceFetcher referenceFetcher
	) {
		// retrieve current version of entity
		final List<ServerEntityDecorator> entityDecorators = Arrays.stream(primaryKeys)
			.mapToObj(it -> fetchEntityDecorator(it, evitaRequest, session))
			.filter(Optional::isPresent)
			.map(Optional::get)
			.toList();

		return applyReferenceFetcher(
			evitaRequest,
			entityDecorators.stream().map(it -> limitEntity(it, evitaRequest, session)).toList(),
			referenceFetcher
		);
	}

	/**
	 * Returns the entity body that reflects input request object using provided session and primary key.
	 * The method will try to fetch the entity from cache if possible, otherwise it will fetch it from the underlying
	 * storage and registers it as an cache adept.
	 *
	 * @param primaryKey the primary key of the entity to retrieve
	 * @param evitaRequest the request context containing parameters required for fetching the entity
	 * @param session the current session associated with the request
	 * @return an {@link Optional} containing the {@link ServerEntityDecorator} if the entity is found and meets
	 * the criteria, otherwise an empty {@link Optional}
	 */
	@Nonnull
	public Optional<ServerEntityDecorator> fetchEntityDecorator(
		int primaryKey,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull EvitaSessionContract session
	) {
		final SealedEntitySchema theSchema = getSchema();
		return this.cacheSupervisor.analyse(
			session,
			primaryKey,
			theSchema.getName(),
			evitaRequest.getAlignedNow(),
			evitaRequest.getEntityRequirement(),
			() -> {
				final EntityWithFetchCount internalEntity = getEntityById(primaryKey, evitaRequest);
				if (internalEntity == null) {
					return null;
				} else if (
					!ofNullable(evitaRequest.getRequiredOrImplicitLocale())
						.map(it -> !theSchema.isLocalized() || internalEntity.entity().getLocales().contains(it))
						.orElse(true)
				) {
					return null;
				} else {
					return wrapToDecorator(evitaRequest, internalEntity, null);
				}
			},
			theEntity -> enrichEntityInternal(theEntity, evitaRequest)
		);
	}

	/**
	 * Applies a reference fetcher to a sealed entity, potentially enriching entity references with complex entity objects.
	 *
	 * @param sealedEntity the entity to which the reference fetcher will be applied
	 * @param referenceFetcher an instance of ReferenceFetcher used to initialize references in the entity
	 * @return a server entity decorator with the reference fetcher's modifications applied
	 * @throws EntityAlreadyRemovedException if the entity has already been removed
	 */
	@Nonnull
	public ServerEntityDecorator applyReferenceFetcher(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull SealedEntity sealedEntity,
		@Nonnull ReferenceFetcher referenceFetcher
	) throws EntityAlreadyRemovedException {
		if (referenceFetcher == ReferenceFetcher.NO_IMPLEMENTATION) {
			return (ServerEntityDecorator) sealedEntity;
		} else {
			referenceFetcher.initReferenceIndex(sealedEntity, this);
			return applyReferenceFetcherInternal(
				evitaRequest,
				(ServerEntityDecorator) sealedEntity,
				referenceFetcher
			);
		}
	}

	/**
	 * Applies the provided {@link ReferenceFetcher} to a list of {@link SealedEntity} objects,
	 * potentially enriching its references with complex entity objects.
	 *
	 * @param sealedEntities the list of sealed entities to which the reference fetcher will be applied
	 * @param referenceFetcher the reference fetcher to be applied to the list of sealed entities
	 * @return a transformed list of sealed entities after applying the reference fetcher
	 * @throws EntityAlreadyRemovedException if an entity has already been removed
	 */
	@Nonnull
	public List<SealedEntity> applyReferenceFetcher(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull List<SealedEntity> sealedEntities,
		@Nonnull ReferenceFetcher referenceFetcher
	) throws EntityAlreadyRemovedException {
		if (referenceFetcher == ReferenceFetcher.NO_IMPLEMENTATION) {
			return sealedEntities;
		} else {
			return referenceFetcher.initReferenceIndex(sealedEntities, this)
				.stream()
				.map(it -> applyReferenceFetcherInternal(evitaRequest, (ServerEntityDecorator) it, referenceFetcher))
				.map(SealedEntity.class::cast)
				.toList();
		}
	}

	/**
	 * Method checks whether the entity is {@link ServerEntityDecorator} and verifies the decorator wraps an entity with
	 * fetched reference storage part. If it does not, new entity decorator instance is created wrapping the same entity
	 * with the reference container fetched. New instance will share same predicates to that the methods of
	 * the decorator will produce the same output as the original entity decorator in the input of this method.
	 *
	 * The caller will be able to unwrap the decorator using {@link ServerEntityDecorator#getDelegate()} and access
	 * reference data in the wrapped entity instance. This is necessary for proper operation
	 * of {@link ReferencedEntityFetcher} implementation.
	 */
	@Nonnull
	public <T extends SealedEntity> T ensureReferencesFetched(@Nonnull T entity)
		throws EntityAlreadyRemovedException {
		if (entity instanceof ServerEntityDecorator partiallyLoadedEntity) {
			if (partiallyLoadedEntity.getReferencePredicate().isRequiresEntityReferences()) {
				// if the references are already available, return the input decorator without change
				return entity;
			} else {
				// if they were not fetched, re-wrap current decorator around entity with fetched references
				// no predicates are changed in the output decorator, only inner entity is more rich
				final EntityWithFetchCount entityWithFetchCount = this.persistenceService.enrichEntity(
					this.catalog.getVersion(),
					// use all data from existing entity
					partiallyLoadedEntity,
					partiallyLoadedEntity.getHierarchyPredicate(),
					partiallyLoadedEntity.getAttributePredicate(),
					partiallyLoadedEntity.getAssociatedDataPredicate(),
					new ReferenceContractSerializablePredicate(true),
					partiallyLoadedEntity.getPricePredicate(),
					this.dataStoreReader,
					partiallyLoadedEntity.getDelegate().getReferenceChunkTransformer()
				);
				//noinspection unchecked
				return (T) ServerEntityDecorator.decorate(
					// load references if missing
					entityWithFetchCount.entity(),
					// use original schema
					getInternalSchema(),
					// carry the already resolved parent chain over verbatim - see #carryResolvedParentChain
					carryResolvedParentChain(partiallyLoadedEntity),
					// show / hide locales the entity is fetched in
					partiallyLoadedEntity.getLocalePredicate(),
					// show / hide parent the entity is fetched with
					partiallyLoadedEntity.getHierarchyPredicate(),
					// show / hide attributes information
					partiallyLoadedEntity.getAttributePredicate(),
					// show / hide associated data information
					partiallyLoadedEntity.getAssociatedDataPredicate(),
					// show / hide references information
					partiallyLoadedEntity.getReferencePredicate(),
					// show / hide price information
					partiallyLoadedEntity.getPricePredicate(),
					// propagate original date time
					partiallyLoadedEntity.getAlignedNow(),
					// provenance of the data this read produced - recordable only from a committed snapshot
					materialisedCatalogId(),
					materialisedCatalogVersion(),
					// the reads this enrichment performed itself; the ones that produced its input stay owed by the
					// input decorator and are resolved only if somebody asks for the aggregate
					entityWithFetchCount.ioFetchCount(),
					entityWithFetchCount.ioFetchedBytes(),
					partiallyLoadedEntity,
					entityWithFetchCount.readRecords()
				);
			}
		} else {
			// cannot execute enrichment for non-decorator entity
			// we cannot extract the information, whether the entity has no references whatsoever, or they just were not fetched
			return entity;
		}
	}

	/**
	 * Returns internally held {@link EntitySchema}.
	 */
	@Nonnull
	public EntitySchema getInternalSchema() {
		return this.schema == null ? this.initialSchema : Objects.requireNonNull(this.schema.get()).getDelegate();
	}

	/**
	 * Returns entity index by its key. If such index doesn't exist, NULL is returned.
	 */
	@Nullable
	public EntityIndex getIndexByKeyIfExists(@Nonnull EntityIndexKey entityIndexKey) {
		return this.dataStoreBuffer.getIndexIfExists(entityIndexKey, this.indexes::get);
	}

	/**
	 * Rebuilds the reduced-index membership lookup that the cross-entity conditional-facet trigger and reference
	 * index selection consult instead of walking every reduced index of this collection. Called once, after a
	 * load has put every index in place and every schema has been resolved.
	 *
	 * # Why this runs at load and never inside a transaction
	 *
	 * The lookup is derived state, so it is not persisted and has to be rebuilt when a collection comes back
	 * from disk. It must be rebuilt **outside** a transaction: building it inside one would record every
	 * entry into that transaction's diff layer, and merging such a diff would overwrite entries a
	 * concurrently-committed transaction had already contributed — a whole-structure write racing with
	 * entry-level ones. At load there is no transaction and no concurrency, which is what makes this the
	 * single safe moment.
	 *
	 * # Which references get a slice
	 *
	 * Every reference that advertises reduced indexes in the scope, decided by
	 * {@link ReducedIndexMembership#isMaintainedFor} — the same gate
	 * `ReferenceIndexMutator#recordOwnerEnteredReducedIndex` applies on the write path. The two must agree: a
	 * reference skipped here but maintained on write would carry a lookup whose contents begin at an arbitrary
	 * moment in its life, and one built here but not maintained on write would freeze at its load-time contents
	 * while its reduced indexes kept changing. Either way the reader consults a slice that omits indexes the
	 * reference advertises, which is a **wrong answer**, not a slow one — so the decision is stated once, in
	 * that method, and never restated at either site.
	 *
	 * A reference whose components are raised without a reindex (issue #409) is the case that makes the
	 * agreement load-bearing: it acquires reduced indexes with no slice to record them in, and
	 * `ReferenceIndexMutator#seedFromAdvertisedIndexes` is what records everything already advertised on the
	 * first write after the change.
	 */
	public void rebuildReducedIndexMembership() {
		final EntitySchema schema = getInternalSchema();
		for (final Scope scope : Scope.values()) {
			final GlobalEntityIndex typedGlobalIndex = asGlobalEntityIndexIfExists(
				getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, scope)), scope
			);
			if (typedGlobalIndex == null) {
				continue;
			}
			for (final ReferenceSchemaContract referenceSchema : schema.getReferences().values()) {
				if (!ReducedIndexMembership.isMaintainedFor(referenceSchema, scope)) {
					continue;
				}
				final ReducedIndexMembership membership =
					typedGlobalIndex.getOrCreateReducedIndexMembership(referenceSchema.getName());
				for (final EntityIndexType family : ReducedIndexMembership.REFERENCED_TYPE_INDEX_FAMILIES) {
					final EntityIndexKey typeIndexKey = new EntityIndexKey(family, scope, referenceSchema.getName());
					final ReferencedTypeEntityIndex typedTypeIndex = asReferencedTypeEntityIndexIfExists(
						getIndexByKeyIfExists(typeIndexKey), typeIndexKey
					);
					if (typedTypeIndex == null) {
						continue;
					}
					if (family == EntityIndexType.REFERENCED_ENTITY_TYPE) {
						// the type index listing the partitions carries their registry - no other one is read
						typedTypeIndex.forEachReferenceIndexPrimaryKey(
							partitionPk -> registerPartition(membership, typedTypeIndex, partitionPk)
						);
					} else {
						typedTypeIndex.forEachReferenceIndexPrimaryKey(
							reducedIndexPk -> registerReducedIndex(membership, reducedIndexPk)
						);
					}
				}
			}
		}
	}

	/**
	 * Registers one reference partition into the membership lookup - the entity-family counterpart of
	 * {@link #registerReducedIndex(ReducedIndexMembership, int)}, whose reasoning applies unchanged: a partition
	 * advertised but not resolvable is recorded as residual, a repeat surfaces as a programming error.
	 *
	 * Only the owners of the partition are read, so a partition the registry of the given type index holds a row for
	 * is registered from its row - covered, with its only owner - as a single-owner partition has no index object. It
	 * is never recorded as residual for want of one.
	 *
	 * @param membership        the lookup being built
	 * @param registryTypeIndex the referenced-type entity index listing the partition, whose registry is read
	 * @param partitionPk       primary key of the advertised partition
	 */
	private void registerPartition(
		@Nonnull ReducedIndexMembership membership,
		@Nonnull ReferencedTypeEntityIndex registryTypeIndex,
		int partitionPk
	) {
		final ReferencePartition partition = ReferencePartitions.resolveForOwnerReadIfExists(
			this::resolvePartitionIfExists, registryTypeIndex, partitionPk
		);
		if (partition == null) {
			// advertised but not resolvable - see `registerReducedIndex`
			membership.registerIndexAsResidual(partitionPk);
			return;
		}
		membership.registerIndex(partitionPk, partition.getAllPrimaryKeys());
	}

	/**
	 * Registers one reduced index of the group family into the membership lookup.
	 *
	 * The traversal cannot in fact advertise a primary key twice. A reduced index is filed in its type index
	 * under exactly one referenced (or group) primary key — `ReferenceIndexMutator#referenceInsertPerComponent`
	 * is the only writer and always pairs the index with the key it was resolved by — so
	 * {@link ReferencedTypeEntityIndex#forEachReferenceIndexPrimaryKey} emits each key once, and the entity and
	 * group families draw from one primary-key sequence and never collide.
	 *
	 * The index sharing this check was once justified by is real, but it belongs to the OWNER side: several of
	 * one owner's references resolve to a single {@link ReducedGroupEntityIndex}, which is why
	 * `ReferenceIndexMutator#forEachUniqueReferenceIndex` de-duplicates by identity. It cannot reach a walk over
	 * *advertised indexes*, which is what this one is.
	 *
	 * A repeat is therefore a programming error, and it is left to surface as one:
	 * {@link ReducedIndexMembership#registerIndex} and {@link ReducedIndexMembership#registerIndexAsResidual}
	 * both refuse a primary key they already hold. This method used to swallow the repeat with an
	 * {@link ReducedIndexMembership#isKnown} pre-check, which turned a corrupt advertisement into a silent
	 * no-op at the one moment the whole structure is built from scratch.
	 *
	 * @param membership      the lookup being built
	 * @param reducedIndexPk  primary key of the advertised reduced index
	 */
	private void registerReducedIndex(
		@Nonnull ReducedIndexMembership membership,
		int reducedIndexPk
	) {
		final EntityIndex reducedIndex = getIndexByPrimaryKeyIfExists(reducedIndexPk);
		if (reducedIndex == null) {
			// Advertised but not resolvable, so its members cannot be read and coverage cannot be decided.
			// Recording it as residual keeps `covered ∪ residual == advertised` - the invariant that lets a
			// caller tell "this index is accounted for" from "this index is unknown to the map" - and leaves
			// the index on the probe, which is exactly where it was before the map existed.
			membership.registerIndexAsResidual(reducedIndexPk);
			return;
		}
		membership.registerIndex(reducedIndexPk, reducedIndex.getAllPrimaryKeys());
	}

	/**
	 * Drops every reduced-index membership lookup this schema change stops maintaining.
	 *
	 * The lookup is maintained only while the reference advertises reduced indexes in the scope — see
	 * {@link ReducedIndexMembership#isMaintainedFor}, a pure function of the schema, so a schema change is the only
	 * event that can end maintenance. A lookup kept past it freezes while its reduced indexes go on changing.
	 * Trusted again when the components come back, it makes the reader skip every partition created in between:
	 * a **wrong answer**, not a slow one.
	 *
	 * Doing it here rather than on the write path is what makes it free. The condition is rare and discrete, so it
	 * is evaluated once per schema change instead of once per reference write, and the write path keeps the bit test
	 * it already does. What replaces the dropped lookup is nothing at all: an absent lookup puts the reference back
	 * on the full walk, and `ReferenceIndexMutator#seedFromAdvertisedIndexes` rebuilds it from the reference's own
	 * advertisement on the first write after the components return.
	 *
	 * It hangs off {@link #exchangeSchema} rather than off {@link #updateSchema} because that is where every schema
	 * change converges: a **reflected** reference inherits its index type from another collection's reference and is
	 * resolved by `notifyAboutExternalReferenceUpdate` → `exchangeSchema`, a path that never passes through
	 * `updateSchema`. Hooked one level up, that reference would keep a lookup nothing maintains.
	 *
	 * @param updatedSchema the schema this collection has just been exchanged to
	 */
	private void discardUnmaintainedReducedIndexMemberships(@Nonnull EntitySchema updatedSchema) {
		for (final Scope scope : Scope.values()) {
			final GlobalEntityIndex globalIndex = asGlobalEntityIndexIfExists(
				getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, scope)), scope
			);
			if (globalIndex == null) {
				continue;
			}
			// a copy, so the removals below cannot disturb the iteration
			final Set<String> maintainedReferences = globalIndex.getReducedIndexMembershipReferenceNames();
			if (maintainedReferences.isEmpty()) {
				continue;
			}
			GlobalEntityIndex writableGlobalIndex = null;
			for (final String referenceName : maintainedReferences) {
				final ReferenceSchemaContract referenceSchema = updatedSchema.getReferences().get(referenceName);
				if (referenceSchema != null && ReducedIndexMembership.isMaintainedFor(referenceSchema, scope)) {
					continue;
				}
				if (writableGlobalIndex == null) {
					// enrolled for modification only once there is something to drop - that registration is what gets
					// the index's transactional layer swept at commit
					writableGlobalIndex = (GlobalEntityIndex) this.dataStoreBuffer.getOrCreateIndexForModification(
						new EntityIndexKey(EntityIndexType.GLOBAL, scope), this.indexes::get
					);
				}
				writableGlobalIndex.removeReducedIndexMembership(referenceName);
			}
		}
	}

	/**
	 * Casts an index registered under a `GLOBAL` key, or returns `null` when the scope holds none.
	 *
	 * Absence is a legitimate state — a scope no entity has entered yet — while an index registered under
	 * that key and turning out to be something other than a {@link GlobalEntityIndex} is a programming error
	 * that must surface rather than be skipped.
	 *
	 * @param index the index resolved from the `GLOBAL` key, may be `null`
	 * @param scope the scope the key was read in, for the error message
	 * @return the cast index, or `null` when there is none
	 */
	@Nullable
	private GlobalEntityIndex asGlobalEntityIndexIfExists(@Nullable EntityIndex index, @Nonnull Scope scope) {
		if (index == null) {
			return null;
		}
		Assert.isPremiseValid(
			index instanceof GlobalEntityIndex,
			() -> "Invalid type of the global index (`" + index.getClass() + "`) in scope `" + scope +
				"` of entity collection `" + getSchema().getName() + "`."
		);
		return (GlobalEntityIndex) index;
	}

	/**
	 * Casts an index registered under a `REFERENCED_*_TYPE` key, or returns `null` when there is none.
	 *
	 * Absence is a legitimate state — the reference simply has no partitions of that family yet — while an
	 * index registered under such a key and turning out to be something other than a
	 * {@link ReferencedTypeEntityIndex} is a programming error that must surface rather than be skipped.
	 *
	 * @param index          the index resolved from the key, may be `null`
	 * @param entityIndexKey the key the index was read under, for the error message
	 * @return the cast index, or `null` when there is none
	 */
	@Nullable
	private ReferencedTypeEntityIndex asReferencedTypeEntityIndexIfExists(
		@Nullable EntityIndex index,
		@Nonnull EntityIndexKey entityIndexKey
	) {
		if (index == null) {
			return null;
		}
		Assert.isPremiseValid(
			index instanceof ReferencedTypeEntityIndex,
			() -> "Invalid type of the index (`" + index.getClass() + "`) registered under `" + entityIndexKey +
				"` in entity collection `" + getSchema().getName() + "`."
		);
		return (ReferencedTypeEntityIndex) index;
	}

	/**
	 * Returns entity index by its storage primary key, or null if not found. Used to resolve `int[]` storage PKs
	 * returned by `ReferencedTypeEntityIndex.getAllReferenceIndexes(int)` into actual `ReducedGroupEntityIndex` /
	 * `ReducedEntityIndex` instances.
	 */
	@Nullable
	public EntityIndex getIndexByPrimaryKeyIfExists(int entityIndexPrimaryKey) {
		return this.dataStoreBuffer.getIndexIfExists(entityIndexPrimaryKey, this.indexesByPrimaryKey::get);
	}

	/**
	 * Returns the reference partition of this collection registered under the primary key, leniently - see
	 * {@link ReferencePartitions}. Reads the dirty buffer of the current mutation first and the collection's maps
	 * second, exactly as {@link #getIndexByPrimaryKeyIfExists(int)} does.
	 *
	 * @param partitionPrimaryKey primary key of the partition in this collection
	 * @return the partition or `null` when the key names nothing or an index that is not a reference partition
	 */
	@Nullable
	public ReferencePartition resolvePartitionIfExists(int partitionPrimaryKey) {
		return ReferencePartitions.asPartition(getIndexByPrimaryKeyIfExists(partitionPrimaryKey));
	}

	/**
	 * Method returns {@link GlobalEntityIndex} or throws an exception if it hasn't yet exist.
	 */
	@Nonnull
	public GlobalEntityIndex getGlobalIndex() {
		final EntityIndex globalIndex = getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL));
		Assert.isPremiseValid(globalIndex instanceof GlobalEntityIndex, "Global index not found in entity collection of `" + getSchema().getName() + "`.");
		return (GlobalEntityIndex) globalIndex;
	}

	/**
	 * Method returns {@link GlobalEntityIndex} or returns empty result if missing.
	 */
	@Nonnull
	public Optional<GlobalEntityIndex> getGlobalIndexIfExists() {
		final Optional<EntityIndex> globalIndex = ofNullable(getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL)));
		return globalIndex
			.map(it -> {
				Assert.isPremiseValid(
					it instanceof GlobalEntityIndex,
					() -> "Invalid type of the global index (`" + it.getClass() + "`) in entity collection of `" + getSchema().getName() + "`.");
				return ofNullable((GlobalEntityIndex) it);
			})
			.orElse(empty());
	}

	/**
	 * Method returns {@link GlobalEntityIndex} of archived entities or returns empty result if missing.
	 */
	@Nonnull
	public Optional<GlobalEntityIndex> getGlobalArchiveIndexIfExists() {
		final Optional<EntityIndex> globalIndex = ofNullable(getIndexByKeyIfExists(new EntityIndexKey(EntityIndexType.GLOBAL, Scope.ARCHIVED)));
		return globalIndex
			.map(it -> {
				Assert.isPremiseValid(
					it instanceof GlobalEntityIndex,
					() -> "Invalid type of the archive global index (`" + it.getClass() + "`) in entity collection of `" + getSchema().getName() + "`.");
				return ofNullable((GlobalEntityIndex) it);
			})
			.orElse(empty());
	}

	/**
	 * Dispatches {@link IndexMutation} instances to their registered {@link IndexMutationExecutor}. Passes a
	 * {@link DispatchMaintainer} (which implements {@link IndexMutationTarget}) so executors can access indexes,
	 * schema, triggers, and query evaluation without seeing the full {@link EntityCollection} API surface.
	 * No switch/case or orchestration logic in the collection.
	 *
	 * Each call creates its own maintainer, see {@link #createDispatchMaintainer}: it carries the session, which
	 * `evaluateFilter()` needs to create a `QueryPlanningContext`, and records the histogram stores of groups the
	 * dispatch writes to. Once every mutation of the envelope is dispatched, the stores the dispatch left empty are
	 * dropped. A failed dispatch drops nothing, because its exception leaves before the drop: in a root mutation
	 * bracketed by a savepoint, the rollback of the savepoint then reverts what the dispatch changed, while WAL replay
	 * opens no savepoint and discards the whole transaction instead (see `LocalMutationExecutorCollector#rollback`).
	 * Nothing of the dispatch is kept on the shared maintainer of the collection, so concurrent dispatches into this
	 * collection never see each other's state. The cost is one small object per envelope, plus a set when the
	 * dispatch writes into a store.
	 *
	 * @param entityIndexMutation transport envelope containing mutations to dispatch
	 * @param session             active session for query evaluation during dispatch, may be null during WAL replay
	 *                            when no session context is available
	 */
	public void applyIndexMutations(
		@Nonnull EntityIndexMutation entityIndexMutation,
		@Nullable EvitaSessionContract session
	) {
		final DispatchMaintainer target = createDispatchMaintainer(session);
		for (final IndexMutation mutation : entityIndexMutation.mutations()) {
			IndexMutationExecutorRegistry.INSTANCE.dispatch(mutation, target);
		}
		target.dropEmptiedGroupHistogramStores();
	}

	/**
	 * Creates the target of one dispatch of index mutations, see {@link #applyIndexMutations}.
	 *
	 * @param session the session of the dispatch, or `null` during WAL replay
	 * @return a maintainer used by this one dispatch only
	 */
	@Nonnull
	DispatchMaintainer createDispatchMaintainer(@Nullable EvitaSessionContract session) {
		return new DispatchMaintainer(session);
	}

	/**
	 * Read-only counterpart of {@link #applyIndexMutations} used by `LocalMutationExecutorCollector`'s pre-pass:
	 * evaluates every histogram trigger's condition for the mutation's affected owners **without writing
	 * anything**, so the caller can capture the pre-mutation answer before the batch is applied. The result is
	 * handed back on the dispatched mutation as
	 * {@link ReevaluateExpressionMutation#previouslyIndexedOwnerPKs()}; see
	 * {@link io.evitadb.index.mutation.ReevaluateExpressionExecutor#evaluateHistogramConditionState} for why the
	 * executor cannot derive it itself.
	 *
	 * The session is set on the shared maintainer of the collection for the duration of the evaluation and cleared
	 * in a `finally` block, because condition evaluation goes through `evaluateFilter()` and needs a
	 * `QueryPlanningContext`.
	 *
	 * @param mutation the cross-entity re-evaluation signal about to be applied
	 * @param session  active session for query evaluation, may be null during WAL replay
	 * @return the condition's answer, keyed by histogram name, or `null` when the reference
	 *         declares no histogram trigger and there is therefore nothing to guard
	 */
	@Nullable
	public Map<String, ContributionVerdicts> evaluateHistogramConditionState(
		@Nonnull ReevaluateExpressionMutation mutation,
		@Nullable EvitaSessionContract session
	) {
		this.entityIndexCreator.setSession(session);
		try {
			return IndexMutationExecutorRegistry.INSTANCE.evaluateHistogramConditionState(
				mutation, this.entityIndexCreator
			);
		} finally {
			this.entityIndexCreator.setSession(null);
		}
	}

	/**
	 * Refuses a request using scopes in a way the engine cannot honour, before the request looks for an entity or
	 * changes it - see {@link QueryUtils#assertNoNestedScopeContainers},
	 * {@link QueryUtils#assertScopePlacementValid} and
	 * {@link QueryUtils#assertFilterScopesApplicable}.
	 *
	 * @param evitaRequest the request of the client
	 */
	private static void assertScopeUsageValid(@Nonnull EvitaRequest evitaRequest) {
		final Query query = evitaRequest.getQuery();
		QueryUtils.assertNoNestedScopeContainers(query);
		// before scope lookup, which reads through forbidden containers and fails on duplicate selections
		QueryUtils.assertScopePlacementValid(query);
		QueryUtils.assertFilterScopesApplicable(query, evitaRequest.getRequestedScopes());
	}

	/**
	 * Method creates {@link QueryPlanningContext} that is used for read operations.
	 */
	@Nonnull
	public QueryPlanningContext createQueryContext(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull EvitaSession session
	) {
		return new QueryPlanningContext(
			queryContext,
			this.catalog,
			this,
			session, evitaRequest,
			queryContext.getCurrentStep(),
			this.indexes,
			this.indexesByPrimaryKey,
			this.cacheSupervisor
		);
	}

	/**
	 * Method creates {@link QueryPlanningContext} that is used for read operations.
	 */
	@Nonnull
	public QueryPlanningContext createQueryContext(@Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		return new QueryPlanningContext(
			this.catalog,
			this,
			session, evitaRequest,
			evitaRequest.isQueryTelemetryRequested() ? QueryTelemetry.root(QueryPhase.OVERALL) : null,
			this.indexes,
			this.indexesByPrimaryKey,
			this.cacheSupervisor
		);
	}

	/**
	 * Applies limit and enrich logic on provided collection of entities fetched in unknown richness so that they
	 * conform to passed fetch request. For deep fetching of references, the reference fetcher is used.
	 *
	 * @param entities The collection of sealed entities to be processed.
	 * @param fetchRequest The request containing the parameters for fetching and limiting the entities.
	 * @param referenceFetcher The reference fetcher used to apply additional processing to the entities.
	 * @return A list of sealed entities that have been limited and processed according to the given fetch request and reference fetcher.
	 */
	@Nonnull
	public List<SealedEntity> limitAndFetchExistingEntities(
		@Nonnull Collection<? extends SealedEntity> entities,
		@Nonnull EvitaRequest fetchRequest,
		@Nonnull ReferenceFetcher referenceFetcher
	) {
		return applyReferenceFetcher(
			fetchRequest,
			entities
				.stream()
				.map(it -> enrichEntityInternal(it, fetchRequest))
				.map(it -> limitEntityInternal(it, fetchRequest))
				.map(SealedEntity.class::cast)
				.toList(),
			referenceFetcher
		);
	}

	/**
	 * Flush operation persists all information kept in non-transactional buffers to the disk asynchronously.
	 * After future is done the {@link CatalogPersistenceService} is fully synced with the disk file and will not
	 * contain any non-persisted data.
	 * Flush operation is ignored when there are no changes present in {@link CatalogPersistenceService}.
	 */
	@Nonnull
	public ProgressingFuture<EntityCollectionHeaderWithCollection> createFlushFuture() {
		final TrappedChanges trappedChanges = this.dataStoreBuffer.popTrappedChanges();
		return new ProgressingFuture<>(
			trappedChanges.getTrappedChangesCount(),
			progressingFuture -> flushInternal(
				progressingFuture::updateProgress,
				trappedChanges
			)
		);
	}

	/**
	 * Flush operation persists immediately all information kept in non-transactional buffers to the disk.
	 * At the end of this method call {@link CatalogPersistenceService} is fully synced with the disk file and will
	 * not contain any non-persisted data. Flush operation
	 * is ignored when there are no changes present in {@link CatalogPersistenceService}.
	 */
	@Nonnull
	public EntityCollectionHeaderWithCollection flush() {
		final TrappedChanges trappedChanges = this.dataStoreBuffer.popTrappedChanges();
		return flushInternal(
			Functions.noOpIntConsumer(),
			trappedChanges
		);
	}

	/**
	 * Flushes the internal state by persisting trapped changes and returning an updated
	 * entity collection header alongside an updated collection instance.
	 *
	 * @param progressObserver an {@link IntConsumer} used to observe the progress of the flush operation
	 * @param trappedChanges an instance of {@link TrappedChanges} representing changes to be persisted during the flush
	 * @return an instance of {@link EntityCollectionHeaderWithCollection} containing the updated entity collection header
	 *         and the corresponding collection state
	 */
	@Nonnull
	private EntityCollectionHeaderWithCollection flushInternal(
		@Nonnull IntConsumer progressObserver,
		@Nonnull TrappedChanges trappedChanges
	) {
		// the caller has already popped `trappedChanges` off the buffer, destructively and along with every index's
		// change-detection baseline, so nothing below can be re-collected if it fails. Both flush shapes - the
		// asynchronous `createFlushFuture` and the synchronous `flush` - run their write through here, which makes this
		// the single point where such a failure can be recorded against the collection that suffered it.
		try {
			this.persistenceService.flushTrappedUpdates(0L, trappedChanges, progressObserver);
			final EntityCollectionHeader entityCollectionHeader = this.persistenceService.getEntityCollectionHeader();
			final long previousVersion = entityCollectionHeader.version();
			return this.catalogPersistenceService.flush(
					0L,
					this.headerInfoSupplier,
					entityCollectionHeader,
					this.dataStoreBuffer
				)
				.map(
					it -> {
						final EntityCollectionHeader newHeader = it.getEntityCollectionHeader();
						return this.persistenceService == it ?
							new EntityCollectionHeaderWithCollection(
								newHeader,
								this,
								newHeader.version() > previousVersion
							) :
							new EntityCollectionHeaderWithCollection(
								newHeader,
								this.createCopyWithNewPersistenceService(newHeader.version(), CatalogState.WARMING_UP, it),
								true
							);
					}
				)
				.orElseGet(
					() -> new EntityCollectionHeaderWithCollection(
						this.getEntityCollectionHeader(), this, false
					)
				);
		} catch (Throwable ex) {
			// The collected changes are gone and the baselines they were collected against have already advanced, so
			// no later flush of this catalog can reconstruct them - it would diff against baselines claiming the lost
			// changes are on disk and publish a state silently missing them. The refusal therefore belongs to the
			// CATALOG rather than to this collection: publication is catalog-wide, and it is the only thing that has
			// to be stopped. Nothing on disk is harmed - see `.claude/rules/durability-model.md`.
			//
			// Catching Throwable rather than RuntimeException is deliberate: an Error such as an OutOfMemoryError mid
			// flush loses the changes just the same. The cause is always rethrown, so this never uses exceptions for
			// control flow
			this.catalog.markUnpublishable(ex);
			throw ex;
		}
	}

	@Override
	public void attachToCatalog(@Nullable String entityType, @Nonnull Catalog catalog) {
		attachCatalogShell(catalog);
		// wire the reduced indexes' price ref chains to the super price indexes of this collection's own GLOBAL
		// entity index (same scope) — the price chain no longer holds a catalog back-reference of its own
	}

	/**
	 * Attaches only the catalog-level shell of this collection: the catalog back-reference and the schema decorator
	 * that reads through it. Enforces single attachment (this is the one sanctioned catalog back-edge, so a second
	 * attach is a programming error). Deliberately does NOT wire the reduced indexes' price ref chains — callers that
	 * build a fresh collection sharing {@link #indexes} by reference (see {@link #createCopyWithNewPersistenceService})
	 * hold indexes that are already wired, and re-running the wiring would trip the price chain's single-assign guards.
	 *
	 * @param catalog the catalog version this collection is being attached to
	 */
	private void attachCatalogShell(@Nonnull Catalog catalog) {
		Assert.isPremiseValid(this.catalog == null, "Catalog was already attached to this collection!");
		this.catalog = catalog;
		this.schema = new TransactionalReference<>(
			new EntitySchemaDecorator(catalog::getSchema, this.initialSchema)
		);
	}

	@Override
	public DataStoreChanges createLayer() {
		// captures the dirty-index-key snapshot: this collection's merge prunes on it (see pruneMergeIndexes)
		return new DataStoreChanges(
			Transaction.createTransactionalPersistenceService(
				this.persistenceService.getStoragePartPersistenceService()
			),
			true,
			this::getInternalSchema
		);
	}

	@Override
	public void removeLayer(@Nonnull TransactionalLayerMaintainer transactionalLayer) {
		this.normalizationPolicy.removeLayer(transactionalLayer);
		transactionalLayer.removeTransactionalMemoryLayerIfExists(this);
		this.schema.removeLayer(transactionalLayer);
		this.indexes.removeLayer(transactionalLayer);
		this.indexesByPrimaryKey.removeLayer(transactionalLayer);
	}

	@Nonnull
	@Override
	public EntityCollection createCopyWithMergedTransactionalMemory(@Nullable DataStoreChanges layer, @Nonnull TransactionalLayerMaintainer transactionalLayer) {
		final AttributeNormalizationPolicy committedPolicy = transactionalLayer
			.getStateCopyWithCommittedChanges(this.normalizationPolicy).orElseThrow();
		final long catalogVersion = this.catalog.getVersion();
		final DataStoreChanges transactionalChanges = transactionalLayer.getTransactionalMemoryLayerIfExists(this);
		final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> newPersistenceService = this.catalogPersistenceService.getOrCreateEntityCollectionPersistenceService(
			catalogVersion, this.getEntityType(), this.entityTypePrimaryKey
		);
		if (transactionalChanges != null) {
			// this is the DIRTY branch, and it must stay the only route for a collection that has pending changes:
			// indexes are rebuilt here by merging their transactional layer, which yields fresh instances. The clean
			// branch below instead forwards indexes to the next catalog version BY REFERENCE
			// (createIndexCopiesForNewCatalogAttachment), which is sound only because a dirty collection never reaches
			// it — routing one through there would share a live transactional layer across two catalog versions
			transactionalLayer.removeTransactionalMemoryLayer(this);
			// this creates copy of the indexes with all changes applied - pruned: only the indexes this transaction
			// actually mutated (plus the ones its key delta added or replaced) are rebuilt, every other index is
			// carried across the catalog version by reference. Both keyings of the forest come back derived from that
			// one delta, layers disposed of
			final IndexTuple indexTuple = pruneMergeIndexes(
				transactionalLayer, transactionalChanges.popLastCommittedDirtyIndexKeys()
			);
			return new EntityCollection(
				catalogVersion,
				CatalogState.ALIVE,
				this.entityTypePrimaryKey,
				transactionalLayer.getStateCopyWithCommittedChanges(this.schema)
					.map(EntitySchemaDecorator::getDelegate)
					.orElseThrow(() -> new GenericEvitaInternalError("Schema was unexpectedly found null after transaction completion!")),
				this.pkSequence,
				this.indexPkSequence,
				this.pricePkSequence,
				this.catalogPersistenceService,
				newPersistenceService,
				indexTuple.indexes(),
				indexTuple.indexesByPk(),
				indexTuple.indexPopulation(),
				this.cacheSupervisor,
				this.usageRegistry,
				committedPolicy,
				this.trafficRecorder
			);
		} else {
			final ReferenceChanges<EntitySchemaDecorator> schemaChanges = transactionalLayer.getTransactionalMemoryLayerIfExists(this.schema);
			if (schemaChanges != null) {
				Assert.isPremiseValid(
					Objects.requireNonNull(schemaChanges.get()).version() == getSchema().version(),
					"Schema was unexpectedly modified!"
				);
				transactionalLayer.removeTransactionalMemoryLayerIfExists(this.schema);
			}
			Assert.isPremiseValid(
				transactionalLayer.getTransactionalMemoryLayerIfExists(this.indexes) == null,
				"Indexes are unexpectedly modified!"
			);
			Assert.isPremiseValid(
				transactionalLayer.getTransactionalMemoryLayerIfExists(this.indexesByPrimaryKey) == null,
				"Indexes are unexpectedly modified!"
			);
			if (this.persistenceService != newPersistenceService) {
				// if the compaction occurred, the persistence service may have changed
				// we just create a new collection with the new persistence service, but leave the rest of the state intact
				final IndexTuple indexTuple = createIndexCopiesForNewCatalogAttachment();
				return new EntityCollection(
					catalogVersion,
					CatalogState.ALIVE,
					this.entityTypePrimaryKey,
					getInternalSchema(),
					this.pkSequence,
					this.indexPkSequence,
					this.pricePkSequence,
					this.catalogPersistenceService,
					newPersistenceService,
					indexTuple.indexes(),
					indexTuple.indexesByPk(),
					indexTuple.indexPopulation(),
					this.cacheSupervisor,
					this.usageRegistry,
					committedPolicy,
					this.trafficRecorder
				);
			} else {
				// no changes were present - we return shallow copy
				return createCopyForNewCatalogAttachment(CatalogState.ALIVE);
			}
		}
	}

	/**
	 * Creates a new copy of the EntityCollection object with a new persistence service.
	 *
	 * @param newPersistenceService the new persistence service to be set
	 * @return a new EntityCollection object with the updated persistence service
	 */
	@Nonnull
	public EntityCollection createCopyWithNewPersistenceService(
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		@Nonnull EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> newPersistenceService
	) {
		final EntitySchema internalSchema = this.getInternalSchema();
		// an ALIVE collection forwards its immutable snapshots, which the target adopts in O(1); a WARMING_UP one has no
		// snapshot to forward - its backing buffers are deliberately mutable so bulk writes stay O(1) - and sealing them
		// here would only build tries that the next warm-up write immediately thaws again
		final boolean warmingUp = catalogState == CatalogState.WARMING_UP;
		final Map<EntityIndexKey, EntityIndex> forwardedIndexes = warmingUp ?
			this.indexes : this.indexes.sealed();
		final Map<Integer, EntityIndex> forwardedIndexesByPk = warmingUp ?
			this.indexesByPrimaryKey : this.indexesByPrimaryKey.sealed();
		final EntityCollection entityCollection = new EntityCollection(
			catalogVersion,
			catalogState,
			this.entityTypePrimaryKey,
			internalSchema,
			this.pkSequence,
			this.indexPkSequence,
			this.pricePkSequence,
			this.catalogPersistenceService,
			newPersistenceService,
			forwardedIndexes,
			forwardedIndexesByPk,
			// carried by value even when the maps themselves are forwarded by reference: a WARMING_UP collection hands
			// over its still-mutable buffer, and the counts must follow the collection that will be written through
			this.indexPopulation.copy(),
			this.cacheSupervisor,
			this.usageRegistry,
			getNormalizationPolicy(),
			this.trafficRecorder
		);
		// the catalog remains the same here; attach only the collection shell. The fresh copy shares this.indexes by
		// reference and they are already wired to their super price indexes, so index wiring must NOT re-run here —
		// re-wiring would trip the price chain's single-assign guards. The copy's initialSchema equals internalSchema
		// (set by the constructor above), so the shell's schema decorator is identical to the previous hand-wiring.
		entityCollection.attachCatalogShell(this.catalog);
		return entityCollection;
	}

	/**
	 * Creates a new copy of the Entity collection with the same state as the current one.
	 *
	 * @return a new EntityCollection object with the same state as the current one
	 */
	@Override
	@Nonnull
	public EntityCollection createCopyForNewCatalogAttachment(@Nonnull CatalogState catalogState) {
		final IndexTuple indexTuple = createIndexCopiesForNewCatalogAttachment();
		return new EntityCollection(
			this.catalog.getVersion(),
			catalogState,
			this.entityTypePrimaryKey,
			this.getInternalSchema(),
			this.pkSequence,
			this.indexPkSequence,
			this.pricePkSequence,
			this.catalogPersistenceService,
			this.persistenceService,
			indexTuple.indexes(),
			indexTuple.indexesByPk(),
			indexTuple.indexPopulation(),
			this.cacheSupervisor,
			this.usageRegistry,
			getNormalizationPolicy(),
			this.trafficRecorder
		);
	}

	/**
	 * Adds an index to the collection of indexes. If the provided index is catalog-related,
	 * it will also be attached to the corresponding catalog and entity type.
	 *
	 * @param entityIndex the index to be added, must not be null
	 */
	public void addIndex(@Nonnull EntityIndex entityIndex) {
		// disk load / WAL replay register GLOBAL indexes before reduced ones, so the shared price records a freshly
		// deserialized reduced index has to be repointed at are already present in this collection's GLOBAL entity index.
		// This is the ONLY attach-time price step left: the reduced index keeps no super-index pointer to refresh, it is
		// handed the GLOBAL's price index per operation instead.
		if (entityIndex instanceof AbstractReducedEntityIndex reducedIndex) {
			reducedIndex.getPriceIndex().restorePriceRecords(
				resolveGlobalIndex(reducedIndex.getIndexKey().scope()).getPriceIndex()
			);
		}
		this.indexes.put(entityIndex.getIndexKey(), entityIndex);
		this.indexesByPrimaryKey.put(entityIndex.getPrimaryKey(), entityIndex);
		// disk load and WAL replay attach indexes through here, outside any transaction, so the count moves inline -
		// there is no commit to derive it from and no layer a rollback could discard
		this.indexPopulation.recordCreated(entityIndex.getIndexKey());
	}

	/**
	 * Retrieves the entity collection header from the persistence service.
	 *
	 * @return the entity collection header
	 */
	@Nonnull
	public EntityCollectionHeader getEntityCollectionHeader() {
		return this.persistenceService.getEntityCollectionHeader();
	}

	/**
	 * This method writes all changed storage parts into the persistent storage of this {@link EntityCollection} and
	 * then returns updated {@link EntityCollectionHeader}.
	 */
	@Nonnull
	public EntityCollectionHeader flush(long catalogVersion) {
		this.persistenceService.flushTrappedUpdates(
			catalogVersion,
			this.dataStoreBuffer.popTrappedChanges(),
			Functions.noOpIntConsumer()
		);
		return this.catalogPersistenceService.flush(
				catalogVersion,
				this.headerInfoSupplier,
				this.persistenceService.getEntityCollectionHeader(),
				this.dataStoreBuffer
			)
			.map(EntityCollectionPersistenceService::getEntityCollectionHeader)
			.orElseGet(this::getEntityCollectionHeader);
	}

	/*
		PRIVATE METHODS
	 */

	/**
	 * Retrieves a single `SealedEntity` objects based on the given primary key, request parameters,
	 * session context, and reference fetcher. This method ensures that each entity is retrieved
	 * in its current version and applies any necessary limitations and reference fetching specified
	 * by the request.
	 *
	 * @param primaryKey the unique identifier for the entity.
	 * @param evitaRequest the request object containing parameters for the Evita system.
	 * @param session the session context for executing the request.
	 * @param referenceFetcher the object responsible for fetching additional references related to the entity.
	 * @return an Optional containing the SealedEntity if found; otherwise, an empty Optional.
	 */
	@Nonnull
	private Optional<SealedEntity> fetchEntity(
		int primaryKey,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull EvitaSessionContract session,
		@Nonnull ReferenceFetcher referenceFetcher
	) {
		// retrieve current version of entity
		return fetchEntityDecorator(primaryKey, evitaRequest, session)
			.map(it -> limitEntity(it, evitaRequest, session))
			.map(it -> applyReferenceFetcher(evitaRequest, it, referenceFetcher));
	}

	/**
	 * Applies the root mutation using its collector, also shared by its implicit and reflected mutations.
	 *
	 * @param session the session, or null for internal replay
	 * @param entityMutation the mutation to apply
	 * @param collector the root collector carrying the effective histogram policy
	 * @throws InvalidMutationException if the mutation type is unsupported
	 */
	private void applyMutationInternal(
		@Nullable EvitaSessionContract session,
		@Nonnull EntityMutation entityMutation,
		@Nonnull LocalMutationExecutorCollector collector
	) {
		switch (entityMutation) {
			case EntityUpsertMutation upsertMutation ->
				upsertEntityInternal(session, upsertMutation, null, Void.class, collector);
			case ServerEntityRemoveMutation removeMutation -> applyMutations(
				session,
				removeMutation,
				NO_REQUESTED_SCOPES,
				removeMutation.shouldRollbackOnError(),
				removeMutation.shouldVerifyConsistency(),
				null,
				removeMutation.getImplicitMutationsBehavior(),
				collector,
				Void.class
			);
			case EntityRemoveMutation entityRemoveMutation -> applyMutations(
				session,
				entityRemoveMutation,
				NO_REQUESTED_SCOPES,
				true,
				true,
				null,
				EnumSet.noneOf(ImplicitMutationBehavior.class),
				collector,
				Void.class
			);
			default -> throw new InvalidMutationException(
				"Unexpected mutation type: " + entityMutation.getClass().getName(),
				"Unexpected mutation type."
			);
		}
	}

	/**
	 * Deletes the entity from the indexes and storage.
	 *
	 * @param primaryKey key of the entity to delete
	 * @param session session issuing the deletion
	 * @param returnDeletedEntity content to fetch from the entity before deletion, or null
	 * @param returnType type of deletion result requested by the session
	 * @param <T> result type selected by the caller
	 * @return the requested result if the entity was deleted
	 */
	@Nonnull
	private <T> Optional<T> deleteEntityInternal(
		int primaryKey,
		@Nonnull EvitaSessionContract session,
		@Nullable EvitaRequest returnDeletedEntity,
		@Nonnull Class<T> returnType
	) {
		return applyMutations(
			session,
			new EntityRemoveMutation(getEntityType(), primaryKey),
			NO_REQUESTED_SCOPES,
			true,
			true,
			returnDeletedEntity,
			EnumSet.allOf(ImplicitMutationBehavior.class),
			createLocalMutationExecutorCollector(),
			returnType
		);
	}

	/**
	 * Changes the scope (either live/archived) of an entity identified by the given primary key and applies
	 * the specified changes.
	 *
	 * @param primaryKey the primary key of the entity whose scope is to be changed
	 * @param scope the new scope to be assigned to the entity
	 * @param session session issuing the move
	 * @param returnEntity request to return the archived entity if present, otherwise null
	 * @param returnType the class type of the object to be returned
	 * @param <T> result type selected by the caller
	 * @return the result of the mutation operation, which can be null if the operation fails or no entity is found
	 */
	@Nonnull
	private <T> Optional<T> changeEntityScopeInternal(
		int primaryKey,
		@Nonnull Scope scope,
		@Nonnull EvitaSessionContract session,
		@Nullable EvitaRequest returnEntity,
		@Nonnull Class<T> returnType
	) {
		return applyMutations(
			session,
			new EntityUpsertMutation(
				getEntityType(),
				primaryKey,
				EntityExistence.MAY_EXIST,
				new SetEntityScopeMutation(scope)
			),
			1 << scope.ordinal(),
			true,
			true,
			returnEntity,
			EnumSet.allOf(ImplicitMutationBehavior.class),
			createLocalMutationExecutorCollector(),
			returnType
		);
	}

	/**
	 * Dry-runs reflected inheritance changes and the compound element checks before the catalog registers the
	 * mutations with the transaction and before any collection exchanges its schema, so that a catalog-level change
	 * cascading into several collections is refused before the first of them is changed.
	 * Replacing a local declaration with an inherited definition can swap independently stored values, so the
	 * refusal is conclusive only while no preceding mutation changed this collection or the original owner.
	 * Other dry-run failures can depend on surrounding mutations and are left to the real pass.
	 *
	 * Compound validation uses the dry run for compounds whose inputs are current and follows names through the same
	 * renames as the ordered pass. The ordered pass handles compounds that depend on earlier changes to this entity, a
	 * reflected source, or a global attribute.
	 *
	 * @param catalogSchema the catalog schema the mutations are applied against
	 * @param entityTypesChangedEarlier entity types changed by preceding mutations of this batch
	 * @param globalAttributesChangedEarlier global attribute names earlier mutations change
	 * @param schemaMutation mutations to check without exchanging schemas
	 * @throws InvalidSchemaMutationException when inheritance replaces a reflected reference's local declaration
	 * @throws SortableAttributeCompoundSchemaException when an affected compound has an unsupported element type
	 */
	public void verifySchemaMutationsApplicable(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull Set<String> entityTypesChangedEarlier,
		@Nonnull Set<String> globalAttributesChangedEarlier,
		@Nonnull LocalEntitySchemaMutation... schemaMutation
	) {
		final EntitySchema originalSchema = getInternalSchema();
		EntitySchema updatedSchema = originalSchema;
		for (final EntitySchemaMutation theMutation : schemaMutation) {
			try {
				final EntitySchemaContract mutated = theMutation.mutate(catalogSchema, updatedSchema);
				if (!(mutated instanceof EntitySchema theSchema)) {
					// Leave mutations this preflight cannot reason about to the real pass.
					return;
				}
				updatedSchema = theSchema;
			} catch (RuntimeException ex) {
				// the inheritance refusal is conclusive only while no earlier mutation of the batch changed this
				// collection or the one owning the reflected original - see the method's javadoc
				if (ex instanceof InvalidSchemaMutationException &&
					theMutation instanceof ModifyReflectedReferenceAttributeInheritanceSchemaMutation inheritance &&
					!entityTypesChangedEarlier.contains(getEntityType()) &&
					updatedSchema.getReference(inheritance.getName())
						.map(ReferenceSchemaContract::getReferencedEntityType)
						.filter(originalOwner -> !entityTypesChangedEarlier.contains(originalOwner))
						.isPresent()) {
					throw ex;
				}
				// Other dry-run failures can depend on surrounding catalog mutations; the real pass reports them.
				return;
			}
		}
		if (!entityTypesChangedEarlier.contains(getEntityType())) {
			SortableAttributeCompoundSchemaValidator.checkChangedCompounds(
				originalSchema, updatedSchema,
				getStaleAttributeNames(originalSchema, globalAttributesChangedEarlier, schemaMutation),
				entityTypesChangedEarlier,
				schemaMutation
			);
		}
	}

	/**
	 * Identifies attributes affected by a global mutation earlier in the catalog batch.
	 *
	 * @param schema the collection schema before the batch
	 * @param globalAttributesChangedEarlier global attribute names changed earlier in the batch
	 * @param mutations the child mutations being preflighted
	 * @return names of stale attributes, including attachment and rename destinations
	 */
	@Nonnull
	private static Set<String> getStaleAttributeNames(
		@Nonnull EntitySchema schema,
		@Nonnull Set<String> globalAttributesChangedEarlier,
		@Nonnull LocalEntitySchemaMutation[] mutations
	) {
		if (globalAttributesChangedEarlier.isEmpty()) {
			return Set.of();
		}
		final Set<String> staleAttributes = CollectionUtils.createHashSet(globalAttributesChangedEarlier.size());
		for (final String name : globalAttributesChangedEarlier) {
			if (schema.getAttributes().get(name) instanceof GlobalAttributeSchemaContract) {
				staleAttributes.add(name);
			}
		}
		for (final LocalEntitySchemaMutation mutation : mutations) {
			if (mutation instanceof UseGlobalAttributeSchemaMutation attach &&
				globalAttributesChangedEarlier.contains(attach.getName())) {
				staleAttributes.add(attach.getName());
			} else if (mutation instanceof ModifyAttributeSchemaNameMutation rename &&
				staleAttributes.contains(rename.getName())) {
				staleAttributes.add(rename.getNewName());
			}
		}
		return staleAttributes;
	}

	/**
	 * Warns when a schema change newly declares a {@link AttributeFilterAccelerator} on an attribute of a collection
	 * that already holds entities.
	 *
	 * **The change is accepted, never refused.** Bringing indexes in line with a changed schema belongs to the
	 * reindexing work of issue #409; until it exists evitaDB accepts every schema change and leaves what is already
	 * indexed in its old shape. For a filter accelerator that shape is a *dormant* one: `GlobalEntityIndex` builds no
	 * accelerator over an attribute whose shared value tree already holds values, and the substring constraints keep
	 * scanning it. The answers stay correct, only slower - the accelerator becomes active once the attribute's value
	 * tree empties out, or at the next catalog load when the tree already carries value ids (see
	 * `TrigramIndex#rebuildAll`, which warns again on every load it stays dormant through). This warning is where an
	 * operator first learns that the accelerator they declared is not serving.
	 *
	 * Only entity attributes are inspected: a filter accelerator on a reference attribute is refused by the mutation
	 * itself (`AbstractAttributeSchemaMutation#verifyAcceleratorNotOnReferenceAttribute`), whatever data the collection
	 * holds. {@link #isEmpty()} is consulted only when an accelerator was actually added, and at most once, because it
	 * is a storage read and the overwhelmingly common schema change adds none.
	 *
	 * @param originalSchema the schema as it stood before the mutations were applied
	 * @param updatedSchema  the schema the mutations produced
	 */
	private void warnAboutAcceleratorsAddedOverStoredEntities(
		@Nonnull EntitySchema originalSchema,
		@Nonnull EntitySchema updatedSchema
	) {
		// null until an added accelerator makes the storage read worth paying for
		Boolean collectionEmpty = null;
		for (final EntityAttributeSchemaContract updatedAttribute : updatedSchema.getAttributes().values()) {
			final Map<Scope, Set<AttributeFilterAccelerator>> updatedAccelerators =
				updatedAttribute.getAcceleratorsInScopes();
			if (updatedAccelerators.isEmpty()) {
				continue;
			}
			final AttributeSchemaContract originalAttribute = originalSchema.getAttributes()
				.get(updatedAttribute.getName());
			for (final Entry<Scope, Set<AttributeFilterAccelerator>> entry : updatedAccelerators.entrySet()) {
				final Set<AttributeFilterAccelerator> alreadyDeclared = originalAttribute == null ?
					Set.of() : originalAttribute.getAcceleratorsInScope(entry.getKey());
				for (final AttributeFilterAccelerator accelerator : entry.getValue()) {
					if (alreadyDeclared.contains(accelerator)) {
						continue;
					}
					if (collectionEmpty == null) {
						collectionEmpty = isEmpty();
					}
					if (!collectionEmpty) {
						log.warn(
							"Filter accelerator `{}` was declared on attribute `{}` of entity `{}` in scope `{}`, " +
								"whose collection already contains entities. Values indexed before the declaration " +
								"are not accelerated: the accelerator stays dormant (queries scan, results stay " +
								"correct) until the attribute's index is emptied or rebuilt.",
							accelerator, updatedAttribute.getName(), updatedSchema.getName(), entry.getKey()
						);
					}
				}
			}
		}
	}

	/**
	 * Logs one warning for every stored reference and scope the schema change makes the reference indexed in, or
	 * faceted in, where it was not indexed, or not faceted, before - or indexed with a component it was not indexed
	 * with before - while the collection holds entities.
	 *
	 * The reference and facet indexes are filled as entity mutations are indexed, and nothing builds them for the
	 * entities already stored, so filters those indexes serve miss every entity stored before the change - the group
	 * indexes a gained {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} adds included. Like a
	 * filter accelerator, which {@link #warnAboutAcceleratorsAddedOverStoredEntities(EntitySchema, EntitySchema)}
	 * leaves dormant in the same situation, the change is accepted: applications that define their schema from model
	 * classes apply it when they start, and refusing it would stop them from starting.
	 *
	 * A reference the change creates has no stored data to miss, and a reflected reference that is not bound to its
	 * original cannot tell the settings it inherits, so neither is reported. {@link #isEmpty()} is consulted only when
	 * a reference gained such a scope, because it is a storage read.
	 *
	 * @param originalSchema the schema as it stood before the mutations were applied
	 * @param updatedSchema  the schema the mutations produced
	 */
	private void warnAboutReferenceIndexesMissingStoredEntities(
		@Nonnull EntitySchema originalSchema,
		@Nonnull EntitySchema updatedSchema
	) {
		// the storage read is made once, at the first reference that gained a scope
		boolean emptinessChecked = false;
		for (final ReferenceSchemaContract updatedReference : updatedSchema.getReferences().values()) {
			final ReferenceSchemaContract originalReference = originalSchema.getReferences()
				.get(updatedReference.getName());
			if (originalReference == null || !hasReadableIndexing(originalReference) ||
				!hasReadableIndexing(updatedReference)) {
				continue;
			}
			for (final Scope scope : Scope.values()) {
				final boolean becomesIndexed =
					updatedReference.isIndexedInScope(scope) && !originalReference.isIndexedInScope(scope);
				final boolean becomesFaceted =
					updatedReference.isFacetedInScope(scope) && !originalReference.isFacetedInScope(scope);
				// a scope that becomes indexed gains all its components, which the indexed gain already says
				final Set<ReferenceIndexedComponents> gainedComponents =
					(becomesIndexed || !updatedReference.isIndexedInScope(scope))
						? Collections.emptySet()
						: gainedComponents(originalReference, updatedReference, scope);
				if (!becomesIndexed && !becomesFaceted && gainedComponents.isEmpty()) {
					continue;
				}
				if (!emptinessChecked) {
					if (isEmpty()) {
						return;
					}
					emptinessChecked = true;
				}
				log.warn(
					"Reference `{}` of entity `{}` became {} in scope `{}` while the collection already contains " +
						"entities! Its indexes are built as entities are indexed and there is no way to build them " +
						"for entities that are already stored, so filtering by the reference will miss those " +
						"entities. Declare the setting before inserting data, or load the data into a new catalog " +
						"that declares it.",
					updatedReference.getName(), updatedSchema.getName(),
					describeIndexingGain(becomesIndexed, becomesFaceted, gainedComponents), scope
				);
			}
		}
	}

	/**
	 * Logs one warning for every attribute, sortable attribute compound or associated data of the entity or of one of
	 * its references the schema change renames while the collection holds entities.
	 *
	 * A rename moves the definition to its new name in the schema, but nothing moves the data: the values the stored
	 * entities hold for an attribute or associated data, and the indexes built from them - including the sort index
	 * of a compound - stay under the old name. Filtering, sorting and fetching by the new name therefore miss every
	 * entity stored before the rename, until the entities are indexed again. Like the gained indexing
	 * {@link #warnAboutReferenceIndexesMissingStoredEntities(EntitySchema, EntitySchema)} reports, the change is
	 * accepted rather than refused. A rename of a global attribute reaches the collection as the rename of the
	 * attribute in the entity, so it is reported here too.
	 *
	 * A rename to the name the definition already has moves nothing and is not reported. An attribute the same update
	 * creates holds no stored values, so only an attribute the original schema declares is reported - for a reflected
	 * reference, one it declares itself (see {@link #isAttributeDeclared(EntitySchema, String, String)}). Compound and
	 * associated-data renames are reported without that check. {@link #isEmpty()} is consulted only when there is such
	 * a rename, because it is a storage read.
	 *
	 * @param originalSchema the schema as it stood before the mutations were applied
	 * @param mutations      the mutations that were applied
	 */
	private void warnAboutSchemaRenamesOverStoredEntities(
		@Nonnull EntitySchema originalSchema,
		@Nonnull LocalEntitySchemaMutation[] mutations
	) {
		boolean emptinessChecked = false;
		for (final LocalEntitySchemaMutation mutation : mutations) {
			final String referenceName;
			final String oldName;
			final String newName;
			final String kind;
			final String consequence;
			if (mutation instanceof ModifyAttributeSchemaNameMutation rename) {
				referenceName = null;
				oldName = rename.getName();
				newName = rename.getNewName();
				kind = "Attribute";
				consequence = RENAMED_ATTRIBUTE_CONSEQUENCE;
				if (!isAttributeDeclared(originalSchema, null, oldName)) {
					continue;
				}
			} else if (mutation instanceof ModifyReferenceAttributeSchemaMutation wrapper &&
				wrapper.getAttributeSchemaMutation() instanceof ModifyAttributeSchemaNameMutation rename) {
				referenceName = wrapper.getName();
				oldName = rename.getName();
				newName = rename.getNewName();
				kind = "Attribute";
				consequence = RENAMED_ATTRIBUTE_CONSEQUENCE;
				if (!isAttributeDeclared(originalSchema, referenceName, oldName)) {
					continue;
				}
			} else if (mutation instanceof ModifySortableAttributeCompoundSchemaNameMutation rename) {
				referenceName = null;
				oldName = rename.getName();
				newName = rename.getNewName();
				kind = "Sortable attribute compound";
				consequence = RENAMED_COMPOUND_CONSEQUENCE;
			} else if (mutation instanceof ModifyReferenceSortableAttributeCompoundSchemaMutation wrapper &&
				wrapper.getSortableAttributeCompoundSchemaMutation()
					instanceof ModifySortableAttributeCompoundSchemaNameMutation rename) {
				referenceName = wrapper.getName();
				oldName = rename.getName();
				newName = rename.getNewName();
				kind = "Sortable attribute compound";
				consequence = RENAMED_COMPOUND_CONSEQUENCE;
			} else if (mutation instanceof ModifyAssociatedDataSchemaNameMutation rename) {
				referenceName = null;
				oldName = rename.getName();
				newName = rename.getNewName();
				kind = "Associated data";
				consequence = RENAMED_ASSOCIATED_DATA_CONSEQUENCE;
			} else {
				continue;
			}
			if (oldName.equals(newName)) {
				continue;
			}
			if (!emptinessChecked) {
				if (isEmpty()) {
					return;
				}
				emptinessChecked = true;
			}
			if (referenceName == null) {
				log.warn(
					"{} `{}` of entity `{}` was renamed to `{}` while the collection already contains entities! {}",
					kind, oldName, originalSchema.getName(), newName, consequence
				);
			} else {
				log.warn(
					"{} `{}` of reference `{}` of entity `{}` was renamed to `{}` while the collection already " +
						"contains entities! {}",
					kind, oldName, referenceName, originalSchema.getName(), newName, consequence
				);
			}
		}
	}

	/**
	 * Returns true when the schema declares the attribute - at the entity level, or in the reference when a reference
	 * name is given.
	 *
	 * @param schema        the entity schema to look the attribute up in
	 * @param referenceName the name of the reference holding the attribute, null for an attribute of the entity
	 * @param attributeName the name of the attribute
	 * @return true when the attribute is declared, false also when the schema holds no reference of that name
	 */
	private static boolean isAttributeDeclared(
		@Nonnull EntitySchema schema,
		@Nullable String referenceName,
		@Nonnull String attributeName
	) {
		if (referenceName == null) {
			return schema.getAttribute(attributeName).isPresent();
		}
		final Optional<ReferenceSchemaContract> reference = schema.getReference(referenceName);
		if (reference.isEmpty()) {
			return false;
		} else if (reference.get() instanceof final ReflectedReferenceSchema reflectedReference) {
			// a reflected reference renames only the attributes it declares, and its inherited ones cannot be read
			// before its original reference exists
			return reflectedReference.getDeclaredAttributes().containsKey(attributeName);
		} else {
			return reference.get().getAttribute(attributeName).isPresent();
		}
	}

	/**
	 * Returns the components the reference is indexed with in the scope after the change and was not indexed with
	 * before, in their declaration order.
	 *
	 * @param originalReference the reference before the change
	 * @param updatedReference  the reference after the change
	 * @param scope             the scope to compare
	 * @return the gained components, empty when there are none
	 */
	@Nonnull
	private static Set<ReferenceIndexedComponents> gainedComponents(
		@Nonnull ReferenceSchemaContract originalReference,
		@Nonnull ReferenceSchemaContract updatedReference,
		@Nonnull Scope scope
	) {
		final Set<ReferenceIndexedComponents> originalComponents = originalReference.getIndexedComponents(scope);
		EnumSet<ReferenceIndexedComponents> gained = null;
		for (final ReferenceIndexedComponents component : updatedReference.getIndexedComponents(scope)) {
			if (!originalComponents.contains(component)) {
				if (gained == null) {
					gained = EnumSet.noneOf(ReferenceIndexedComponents.class);
				}
				gained.add(component);
			}
		}
		return gained == null ? Collections.emptySet() : gained;
	}

	/**
	 * Describes what a reference gained in a scope for the warning of
	 * {@link #warnAboutReferenceIndexesMissingStoredEntities(EntitySchema, EntitySchema)}.
	 *
	 * @param becomesIndexed   whether the reference became indexed in the scope
	 * @param becomesFaceted   whether the reference became faceted in the scope
	 * @param gainedComponents the components an already indexed reference gained in the scope
	 * @return the description of the gain
	 */
	@Nonnull
	private static String describeIndexingGain(
		boolean becomesIndexed,
		boolean becomesFaceted,
		@Nonnull Set<ReferenceIndexedComponents> gainedComponents
	) {
		final StringBuilder description = new StringBuilder(64);
		if (becomesIndexed) {
			description.append("indexed");
		} else if (!gainedComponents.isEmpty()) {
			description.append("indexed with ");
			boolean first = true;
			for (final ReferenceIndexedComponents component : gainedComponents) {
				if (!first) {
					description.append(", ");
				}
				description.append('`').append(component.name()).append('`');
				first = false;
			}
		}
		if (becomesFaceted) {
			description.append(description.isEmpty() ? "faceted" : " and faceted");
		}
		return description.toString();
	}

	/**
	 * Returns true when the indexing and faceting of the given reference can be read: a reflected reference that is
	 * not bound to its original cannot tell the settings it inherits from it.
	 *
	 * @param referenceSchema the reference whose settings are to be read
	 * @return true when the indexing and faceting of the reference can be read
	 */
	private static boolean hasReadableIndexing(@Nonnull ReferenceSchemaContract referenceSchema) {
		return !(referenceSchema instanceof final ReflectedReferenceSchema reflectedReference)
			|| reflectedReference.isReflectedReferenceAvailable()
			|| !(
				reflectedReference.isIndexedInherited() || reflectedReference.isFacetedInherited()
					|| reflectedReference.isIndexedComponentsInherited()
			);
	}

	/**
	 * Returns the attributes of the given reference that can be read without knowing what the reference inherits from
	 * - all of them for an ordinary reference, and the half it declares itself for an **unresolved reflected**
	 * reference.
	 *
	 * A reflected reference does declare attributes of its own -
	 * {@link io.evitadb.api.requestResponse.schema.builder.ReflectedReferenceSchemaBuilder#withAttribute} puts them
	 * there - and presents them merged with the ones it inherits from the reference it reflects. While the target is
	 * missing that inherited half is unknowable, so {@link ReflectedReferenceSchema#getAttributes()} declines to
	 * answer at all and throws; {@link ReflectedReferenceSchema#getDeclaredAttributes()} answers the declared half
	 * without throwing.
	 *
	 * Reading only the declared half costs the caller nothing, because the inherited half is a copy of the target
	 * reference's own attributes and is vetted against the collection that declares *it*.
	 *
	 * @param referenceSchema the reference whose attributes are to be read
	 * @return the attributes readable in the reference's current resolution state
	 */
	@Nonnull
	private static Map<String, AttributeSchemaContract> getAttributesVisibleWithoutTarget(
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		// ReferenceSchema is sealed and permits only ReflectedReferenceSchema, so this narrowing covers every
		// reference an EntitySchema can hold
		return referenceSchema instanceof final ReflectedReferenceSchema reflectedReference
			&& !reflectedReference.isReflectedReferenceAvailable() ?
			reflectedReference.getDeclaredAttributes() : referenceSchema.getAttributes();
	}

	/**
	 * Checks surviving source compound rename destinations against the reflections that inherit them.
	 * This runs on the finished working schema before reflection refresh can exchange another collection's schema.
	 *
	 * @param catalogSchema the schemas of other entities at this point in the update
	 * @param updatedSchema the finished working schema of the entity being modified
	 * @param mutations the child mutations applied in order
	 * @throws InvalidSchemaMutationException when a rename would cause a collision on a reflection
	 */
	private static void verifyReferenceCompoundRenames(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntitySchema updatedSchema,
		@Nonnull LocalEntitySchemaMutation[] mutations
	) {
		final Map<String, Set<String>> destinations = getReferenceCompoundRenameDestinations(mutations);
		destinations.forEach((referenceName, names) -> {
			final ReferenceSchemaContract reference = updatedSchema.getReferences().get(referenceName);
			if (names.isEmpty() || reference == null || reference instanceof ReflectedReferenceSchema ||
				!reference.isReferencedEntityTypeManaged()) {
				return;
			}
			final EntitySchemaContract otherEnd = reference.getReferencedEntityType().equals(updatedSchema.getName()) ?
				updatedSchema : catalogSchema.getEntitySchema(reference.getReferencedEntityType()).orElse(null);
			if (otherEnd == null) {
				return;
			}
			for (final ReferenceSchemaContract candidate : otherEnd.getReferences().values()) {
				if (candidate instanceof ReflectedReferenceSchema reflection &&
					updatedSchema.getName().equals(reflection.getReferencedEntityType()) &&
					referenceName.equals(reflection.getReflectedReferenceName())) {
					for (final String name : names) {
						reflection.verifyCompoundRenameAgainstInheritance(
							reference, reference.getSortableAttributeCompounds().get(name)
						);
					}
				}
			}
		});
	}

	/**
	 * Tracks the surviving rename destinations as compounds or their owning references are renamed or removed.
	 *
	 * @param mutations the child mutations applied in order
	 * @return rename destinations by final reference name
	 */
	@Nonnull
	private static Map<String, Set<String>> getReferenceCompoundRenameDestinations(
		@Nonnull LocalEntitySchemaMutation[] mutations
	) {
		final Map<String, Set<String>> destinations = CollectionUtils.createHashMap(0);
		for (final LocalEntitySchemaMutation mutation : mutations) {
			if (mutation instanceof ModifyReferenceSortableAttributeCompoundSchemaMutation wrapper) {
				if (wrapper.getSortableAttributeCompoundSchemaMutation()
					instanceof ModifySortableAttributeCompoundSchemaNameMutation rename &&
					!rename.getName().equals(rename.getNewName())) {
					final Set<String> names = destinations.computeIfAbsent(
						wrapper.getName(), key -> CollectionUtils.createHashSet(1)
					);
					names.remove(rename.getName());
					names.add(rename.getNewName());
				} else if (wrapper.getSortableAttributeCompoundSchemaMutation()
					instanceof RemoveSortableAttributeCompoundSchemaMutation remove) {
					final Set<String> names = destinations.get(wrapper.getName());
					if (names != null) {
						names.remove(remove.getName());
					}
				}
			} else if (mutation instanceof ModifyReferenceSchemaNameMutation rename) {
				final Set<String> names = destinations.remove(rename.getName());
				if (names != null) {
					destinations.put(rename.getNewName(), names);
				}
			} else if (mutation instanceof RemoveReferenceSchemaMutation remove) {
				destinations.remove(remove.getName());
			}
		}
		return destinations;
	}

	/**
	 * Rebinds the reflected references the update touched to the current state of the references they reflect, and
	 * lets the collections whose reflected references reflect a changed reference rebind them. A reflected reference
	 * renamed in the update is rebound under its new name too, because a rename alone copies only its own
	 * declarations. A rebind that introduces an attribute and compound name clash is refused when
	 * `validateNamespace` is set.
	 *
	 * @param originalSchema          the original schema to be refreshed
	 * @param updatedSchema           the updated schema containing new references
	 * @param updatedReferenceSchemas the names the update's reference mutations addressed
	 * @param referenceOrigins        the name before the update of each reference renamed in it, keyed by its
	 *                                current name, with `null` for a name renamed away or removed
	 * @param validateNamespace       whether to refuse name clashes - set only for an update applied by a session
	 * @return the updated entity schema
	 * @throws GenericEvitaInternalError if a reference is expected to exist but is not found
	 */
	@Nonnull
	private EntitySchema refreshReflectedSchemas(
		@Nonnull EntitySchema originalSchema,
		@Nonnull EntitySchema updatedSchema,
		@Nonnull Set<String> updatedReferenceSchemas,
		@Nonnull Map<String, String> referenceOrigins,
		boolean validateNamespace
	) {
		final Function<String, ReferenceSchemaContract> referenceBeforeUpdate = validateNamespace ?
			name -> {
				final String originalName = referenceOrigins.getOrDefault(name, name);
				return originalName == null ? null : originalSchema.getReferences().get(originalName);
			} : null;
		final Collection<String> referencesToRefresh;
		if (referenceOrigins.isEmpty()) {
			referencesToRefresh = updatedReferenceSchemas;
		} else {
			// Keep the existing refresh order and add only reflected destinations the batch did not otherwise touch.
			final List<String> names = new ArrayList<>(updatedReferenceSchemas);
			for (final String name : referenceOrigins.keySet()) {
				if (!updatedReferenceSchemas.contains(name) &&
					updatedSchema.getReferences().get(name) instanceof ReflectedReferenceSchema) {
					names.add(name);
				}
			}
			referencesToRefresh = names;
		}
		for (final String referenceName : referencesToRefresh) {
			final Optional<ReferenceSchemaContract> updatedReference = updatedSchema.getReference(referenceName);
			final Optional<ReferenceSchemaContract> referenceInStakeRef = updatedReference
				.or(() -> originalSchema.getReference(referenceName));
			if (referenceInStakeRef.isEmpty()) {
				// the schema was not present before - we may skip it
				continue;
			}
			final ReferenceSchemaContract referenceInStake = referenceInStakeRef.get();
			if (referenceInStake instanceof ReflectedReferenceSchema reflectedReferenceSchema && updatedReference.isPresent()) {
				final Optional<EntitySchemaContract> referencedEntitySchema = reflectedReferenceSchema.getReferencedEntityType().equals(updatedSchema.getName()) ?
					of(updatedSchema) :
					this.catalog.getCollectionForEntity(reflectedReferenceSchema.getReferencedEntityType()).map(EntityCollectionContract::getSchema);
				final ReferenceSchemaContract originalReference = referencedEntitySchema
					.flatMap(it -> it.getReference(reflectedReferenceSchema.getReflectedReferenceName()))
					.orElse(null);
				if (originalReference != null) {
					// a schema-change path: the reflected reference itself was just mutated - and a self-referencing one
					// created in the same batch as the reference it reflects is bound here for the first time, because
					// the create mutation looked its original up in the catalog schema, which does not hold it yet
					final ReflectedReferenceSchema rebound =
						reflectedReferenceSchema.withReferencedSchemaAfterSchemaChange(originalReference);
					if (referenceBeforeUpdate != null) {
						AttributeNamespaceValidator.checkEffective(referenceBeforeUpdate.apply(referenceName), rebound);
					}
					updatedSchema = updatedSchema.withReplacedReferenceSchema(rebound);
				}
			} else if (referenceInStake.isReferencedEntityTypeManaged() && updatedReference.isPresent()) {
				if (referenceInStake.getReferencedEntityType().equals(updatedSchema.getName())) {
					// a self-referencing reference re-binds the reflected references in the schema this change is
					// about to exchange - notifying this very collection would re-bind them in the schema it holds
					// now, and the exchange of this change would silently replace that result
					updatedSchema = withReflectedReferencesReboundTo(
						updatedSchema, updatedSchema, updatedReference.get(), referenceBeforeUpdate
					);
				} else {
					// notify the target entity schema about the reference change in our schema; each target checks and
					// exchanges its rebind at once, so a later target may refuse after an earlier one has exchanged -
					// in a transaction the refusal rolls that exchange back with it, and a refused warm-up batch keeps
					// it until reload (`2026-12-01-compound-elements-checked-on-finished-schema`)
					EntitySchema finalUpdatedSchema = updatedSchema;
					this.catalog.getCollectionForEntity(referenceInStake.getReferencedEntityType())
						.ifPresent(it -> ((EntityCollection) it).notifyAboutExternalReferenceUpdate(
							finalUpdatedSchema, updatedReference.get(), validateNamespace
						));
				}
			}
		}
		return updatedSchema;
	}

	/**
	 * Notifies about an external reference update. Method will iterate over reference schemas and finds all
	 * {@link ReflectedReferenceSchemaContract} that relate to the updated reference schema and replaces them with
	 * updated instance pointing to the current version of the original reference schema it reflects.
	 *
	 * If any of such reference is found entire entity schema is updated.
	 *
	 * @param updatedReferenceEntitySchema the updated reference entity schema, must not be null
	 * @param updatedReferenceSchema       the updated reference schema, must not be null
	 * @param validateNamespace            whether to refuse a rebind that introduces an attribute and compound name
	 *                                     clash - set only for an update applied by a session
	 */
	private void notifyAboutExternalReferenceUpdate(
		@Nonnull EntitySchema updatedReferenceEntitySchema,
		@Nonnull ReferenceSchemaContract updatedReferenceSchema,
		boolean validateNamespace
	) {
		final EntitySchema originalSchema = getInternalSchema();
		final EntitySchema updatedSchema = withReflectedReferencesReboundTo(
			originalSchema, updatedReferenceEntitySchema, updatedReferenceSchema,
			validateNamespace ? originalSchema.getReferences()::get : null
		);
		if (updatedSchema != originalSchema) {
			exchangeSchema(originalSchema, updatedSchema);
			// the binding may have filled default components into a scope the reference it reflects has just gained,
			// and catalog load re-binds with the plain `withReferencedSchema`, which deliberately fills nothing - so
			// unless the schema is stored here, the filled components would exist in memory only and a restart would
			// load the scope without them, over indexes that were built with them
			this.dataStoreBuffer.update(this.catalog.getVersion(), new EntitySchemaStoragePart(updatedSchema));
		}
	}

	/**
	 * Re-binds every {@link ReflectedReferenceSchema} of `schema` that reflects `updatedReferenceSchema` of
	 * `updatedReferenceEntitySchema` to that updated reference. It is a schema-change path: the reference they reflect
	 * was just mutated, possibly gaining a scope, so the binding fills default components into newly indexed scopes
	 * (see {@link ReflectedReferenceSchema#withReferencedSchemaAfterSchemaChange}).
	 *
	 * @param schema                       the schema whose reflected references are re-bound
	 * @param updatedReferenceEntitySchema the schema owning the updated reference
	 * @param updatedReferenceSchema       the updated reference the reflected references reflect
	 * @param referenceBeforeUpdate        maps a reflected reference's current name to its state before the update,
	 *                                     or `null` to skip the name clash check, as replay does
	 * @return `schema` itself when no reflected reference reflects the updated one, otherwise a copy with them re-bound
	 */
	@Nonnull
	private static EntitySchema withReflectedReferencesReboundTo(
		@Nonnull EntitySchema schema,
		@Nonnull EntitySchema updatedReferenceEntitySchema,
		@Nonnull ReferenceSchemaContract updatedReferenceSchema,
		@Nullable Function<String, ReferenceSchemaContract> referenceBeforeUpdate
	) {
		final List<ReflectedReferenceSchema> reboundReferenceSchemas = new LinkedList<>();
		for (ReferenceSchemaContract referenceSchema : schema.getReferences().values()) {
			if (referenceSchema instanceof ReflectedReferenceSchema reflectedReferenceSchema &&
				reflectedReferenceSchema.getReferencedEntityType().equals(updatedReferenceEntitySchema.getName()) &&
				reflectedReferenceSchema.getReflectedReferenceName().equals(updatedReferenceSchema.getName())
			) {
				final ReflectedReferenceSchema rebound =
					reflectedReferenceSchema.withReferencedSchemaAfterSchemaChange(updatedReferenceSchema);
				if (referenceBeforeUpdate != null) {
					AttributeNamespaceValidator.checkEffective(referenceBeforeUpdate.apply(rebound.getName()), rebound);
				}
				reboundReferenceSchemas.add(rebound);
			}
		}
		return reboundReferenceSchemas.isEmpty() ?
			schema :
			schema.withReplacedReferenceSchema(reboundReferenceSchemas.toArray(new ReflectedReferenceSchema[0]));
	}

	/**
	 * Exchanges the schema and adopts the built-with normalization policy reconciled against it - the form every
	 * schema mutation and reflected-reference refresh uses; see
	 * {@link #exchangeSchema(EntitySchema, EntitySchema, boolean)}.
	 *
	 * @param originalSchema the original schema to be exchanged
	 * @param updatedSchema  the updated schema to replace the original
	 */
	private void exchangeSchema(@Nonnull EntitySchema originalSchema, @Nonnull EntitySchema updatedSchema) {
		exchangeSchema(originalSchema, updatedSchema, true);
	}

	/**
	 * Reconciles retained collection ownership against catalog rows, using one set of compound probe bindings.
	 *
	 * @param originalSchema the schema being replaced, whose compounds seed the probe bindings
	 * @param updatedSchema  the schema being adopted, whose declarations the policy is reconciled against
	 * @return the policy to adopt together with the updated schema
	 */
	@Nonnull
	private AttributeNormalizationPolicy reconcileNormalization(
		@Nonnull EntitySchema originalSchema, @Nonnull EntitySchema updatedSchema
	) {
		final AttributeNormalizationPolicy seededPolicy = seedCompounds(originalSchema, getNormalizationPolicy());
		return AttributeNormalizationReconciler.reconcile(getEntityType(), seededPolicy, updatedSchema,
			createStringKeyPredicate(seededPolicy), this::hasCompoundKeys,
			this.catalog.getGlobalAttributeNormalizationRows());
	}

	/**
	 * Exchanges the schema from the original to the updated schema.
	 *
	 * This is the **only** place this collection adopts a new schema version - every schema mutation, whether applied
	 * directly in warm-up or into a transaction's layer, and every reflected-reference refresh arrives here - which is
	 * what makes it the single hook for realigning {@link #usageRegistry}. Routing a new adoption path around it would
	 * leave the registry holding counters for capabilities the schema no longer declares, and leave a newly declared
	 * capability without the row whose observation window is supposed to open at this very mutation.
	 *
	 * {@link #discardUnmaintainedReducedIndexMemberships} rides on the same property, and specifically on the
	 * reflected-reference half of it: that is the adoption path `updateSchema` never sees, and a reflected reference
	 * lowered from the collection it reflects is exactly the case a hook one level up would miss.
	 *
	 * # What a rollback leaves behind, in both directions
	 *
	 * The alignment runs against the schema the exchange has just published, so it precedes the commit of a
	 * transactional change rather than following it. A rollback therefore leaves the registry describing a schema
	 * version that never became real, and since the alignment both drops and mints, it does so in both directions:
	 *
	 * - a schema update that **dropped** a capability leaves the registry having discarded that capability's counters
	 *   even though the flag survived - the window reopens at the next adoption, and
	 *   {@link io.evitadb.index.usage.SchemaCapabilityUsage#getObservedSinceMillis()} says honestly when it did;
	 * - a schema update that **added** one leaves a row for a capability the schema does not declare. It commonly reads
	 *   `0 / 0`, but that is not guaranteed: the counters measure work *performed* rather than work committed, so a
	 *   transaction that declared the flag and then wrote entities touching it before rolling back leaves that
	 *   maintenance recorded on the phantom row.
	 *
	 * The second is the newer and the more misleading of the two, because this surface teaches an operator that a
	 * zero-count row is a flag worth dropping - and here there is no flag to drop, so acting on it is a no-op rather
	 * than a mistake whichever counts it carries. Both are self-healing: the next adoption of any schema version
	 * realigns the registry against it, and a phantom row disappears at that point.
	 *
	 * Neither is corrected on rollback, for the same reason the ordering is what it is: this is the single hook every
	 * adoption path already passes through, whereas the commit boundary is not one place but several, and threading
	 * telemetry through a transaction's own lifecycle would buy an exactly-correct row on a surface whose counters are
	 * explicitly approximate, non-transactional and never persisted.
	 *
	 * # The re-insertion window, which is accepted rather than closed
	 *
	 * The alignment's removal pass is weakly consistent and {@link SchemaCapabilityUsageRegistry#resolve} is lock-free,
	 * so a query still planning against the **pre-exchange** schema version can resolve - and thereby re-insert - a key
	 * the alignment has just dropped. Such an entry then survives until the next adoption, and if the capability is
	 * re-declared in the meantime that adoption keeps it: the *"a dropped and re-added capability starts over"*
	 * guarantee has a window in which it does not hold.
	 *
	 * It is left open on purpose. The surface is non-transactional, never persisted and explicitly approximate, and the
	 * only ways to close the window - a lock around resolve, or a generation stamp checked on every resolve - would put
	 * coordination on the one path the design keeps allocation-free and lock-free, which the JMH gate exists to
	 * protect. The cost of leaving it is one stale row, for one schema version, on a capability that was being queried
	 * at the exact moment it was dropped.
	 *
	 * # Normalization policy and failure
	 *
	 * Schema mutations reconcile the built-with normalization policy against the updated schema and adopt it once
	 * the exchange has won; startup binding of reflected references restores declarations and keeps the current
	 * policy. Hierarchy enablement rebuilds the existing global index's roots after the provider validation, the
	 * policy reconciliation and the version check, and before the exchange.
	 *
	 * A failure from the exchange onward puts back the original schema, and the original policy with it, only while
	 * the candidate is still the current schema. The rebuilt roots are removed again only when no transaction is
	 * open, because the rollback of an open transaction discards them; when the roots are removed, any failure while
	 * cleaning up marks the catalog unpublishable. A failure of the rebuild itself is not undone here: the schema
	 * stays unchanged, and the index may be left cleared or partly seeded until the next enablement rebuilds it from
	 * the current keys.
	 *
	 * @param originalSchema     the original schema to be exchanged
	 * @param updatedSchema      the updated schema to replace the original
	 * @param adoptNormalization true to reconcile and adopt the built-with normalization policy, false to keep the
	 *                           current one
	 */
	private void exchangeSchema(
		@Nonnull EntitySchema originalSchema, @Nonnull EntitySchema updatedSchema, boolean adoptNormalization
	) {
		this.catalog.getAnalysisStepRegistry().validateNormalizationDescriptions(updatedSchema);
		final AttributeNormalizationPolicy originalPolicy = getNormalizationPolicy();
		final AttributeNormalizationPolicy reconciled = adoptNormalization ?
			reconcileNormalization(originalSchema, updatedSchema) : originalPolicy;
		final EntitySchemaDecorator currentSchema = Objects.requireNonNull(this.schema.get());
		Assert.isTrue(
			currentSchema.version() == originalSchema.version(),
			() -> new ConcurrentSchemaUpdateException(originalSchema, updatedSchema)
		);
		final EntitySchemaDecorator candidate = new EntitySchemaDecorator(
			() -> this.catalog.getSchema(), updatedSchema
		);

		/* TOBEDONE #409 JNO - this should be diverted to separate class and handle all necessary DDL operations */
		final GlobalEntityIndex hierarchyIndex = !originalSchema.isWithHierarchy() && updatedSchema.isWithHierarchy() ?
			getGlobalIndexIfExists().orElse(null) : null;
		final Bitmap rootNodes = hierarchyIndex == null ? EmptyBitmap.INSTANCE : hierarchyIndex.getAllPrimaryKeys();
		if (hierarchyIndex != null) {
			this.dataStoreBuffer.getOrCreateIndexForModification(hierarchyIndex.getIndexKey(), key -> hierarchyIndex)
				.rebuildRootNodes(rootNodes);
		}

		try {
			Assert.isTrue(
				this.schema.compareAndExchange(currentSchema, candidate) == currentSchema,
				() -> new ConcurrentSchemaUpdateException(originalSchema, updatedSchema)
			);
			// only after the exchange is known to have won the race - a losing exchange changed nothing to align against
			adoptNormalizationPolicy(reconciled);
			this.usageRegistry.alignWith(updatedSchema);
			discardUnmaintainedReducedIndexMemberships(updatedSchema);
			this.catalog.entitySchemaUpdated(updatedSchema);
		} catch (RuntimeException | Error ex) {
			final boolean candidateRestored = this.schema.compareAndExchange(candidate, currentSchema) == candidate;
			final boolean undoHierarchy = hierarchyIndex != null && !Transaction.isTransactionAvailable();
			try {
				if (undoHierarchy) {
					// The rebuild may have cleared stale placements. The next enablement rebuilds from current keys.
					rootNodes.forEach(hierarchyIndex::removeNode);
				}
				if (candidateRestored) {
					adoptNormalizationPolicy(originalPolicy);
				}
			} catch (RuntimeException | Error rollbackFailure) {
				if (rollbackFailure != ex) {
					ex.addSuppressed(rollbackFailure);
				}
				if (undoHierarchy) {
					this.catalog.markUnpublishable(rollbackFailure);
				}
			}
			throw ex;
		}
	}

	/**
	 * Tells whether data read from this collection right now come from a committed, immutable catalog snapshot -
	 * the only situation in which the catalog version is a token that moves whenever the data move, and therefore
	 * the only situation in which it can be recorded as an entity's provenance.
	 *
	 * Both conditions are load-bearing. A warming-up catalog never advances its version at all
	 * ({@link Catalog#setVersion(long)} asserts an open transaction and warm-up opens none), so equal versions stop
	 * implying equal bytes the moment anything is written. Inside a transaction the reader sees an overlay that no
	 * version describes: the catalog still reports the version the transaction is based on, which is exactly the
	 * version every concurrent reader of the committed snapshot sits at - and if the transaction rolls back, the
	 * data it produced never existed anywhere.
	 *
	 * @return TRUE when a read performed now yields data belonging to a committed catalog snapshot
	 */
	private boolean readsCommittedSnapshot() {
		return this.catalog.getCatalogState() == CatalogState.ALIVE && !Transaction.isTransactionAvailable();
	}

	/**
	 * Returns the identity to record as the provenance of data materialised from this collection right now, or NULL
	 * when there is no committed snapshot to attribute them to.
	 *
	 * @return catalog identity to stamp on a freshly materialised decorator
	 */
	@Nullable
	private UUID materialisedCatalogId() {
		return readsCommittedSnapshot() ? this.catalog.getCatalogId() : null;
	}

	/**
	 * Returns the version to record as the provenance of data materialised from this collection right now, or
	 * {@link ServerEntityDecorator#UNKNOWN_CATALOG_VERSION} when there is no committed snapshot to attribute them to.
	 *
	 * This is deliberately *not* the version a storage read is performed at - that one is always
	 * {@link Catalog#getVersion()}, whatever the state. The two differ precisely in the cases this method exists to
	 * catch, and collapsing them into a single local reintroduces the staleness the provenance rule prevents.
	 *
	 * @return catalog version to stamp on a freshly materialised decorator
	 */
	private long materialisedCatalogVersion() {
		return readsCommittedSnapshot() ?
			this.catalog.getVersion() : ServerEntityDecorator.UNKNOWN_CATALOG_VERSION;
	}

	/**
	 * Merges the named reference requirements an entity already carries with the ones an enriching request states.
	 *
	 * Enrichment is additive: whatever an earlier request asked for by instance name stays on the entity, so its
	 * requirement is fetched again here alongside the new ones.
	 *
	 * Naming the same instance twice is a REDEFINITION, not a union, and the enriching request wins. An instance
	 * name identifies one field of one response, so two filters for it are contradictory rather than cumulative -
	 * there is no wider set to add to, only a more recent statement of what that name means. Additivity holds
	 * across instance names, never within one. A review read the additive contract as reaching inside a single
	 * name; it does not, and `shouldRedefineTheNamedSetWhenEnrichingThroughTheSameAlias` pins that.
	 *
	 * @param entity       entity being enriched, which may carry requirements from the requests that built it
	 * @param requirements named requirements the enriching request states
	 * @return the merged requirements, or `requirements` itself when the entity carries none
	 */
	@Nonnull
	private static Map<ReferenceContentKey, RequirementContext> mergeNamedReferenceRequirements(
		@Nonnull EntityContract entity,
		@Nonnull Map<ReferenceContentKey, RequirementContext> requirements
	) {
		if (!(entity instanceof ServerEntityDecorator decorator)) {
			return requirements;
		}
		final Map<ReferenceContentKey, RequirementContext> carried = decorator.getNamedReferenceRequirements();
		if (carried.isEmpty()) {
			return requirements;
		} else if (requirements.isEmpty()) {
			return carried;
		}
		final Map<ReferenceContentKey, RequirementContext> result = CollectionUtils.createHashMap(
			carried.size() + requirements.size()
		);
		result.putAll(carried);
		result.putAll(requirements);
		return result;
	}

	/**
	 * Keeps the named reference sets the limiting request still asks for and drops the rest.
	 *
	 * @param namedReferenceSets sets the entity being narrowed carries
	 * @param evitaRequest       request stating what the narrowed entity may expose
	 * @return the retained sets, or NULL when nothing is retained
	 */
	@Nullable
	private static Map<ReferenceContentKey, DataChunk<ReferenceContract>> retainNamedReferenceSets(
		@Nullable Map<ReferenceContentKey, DataChunk<ReferenceContract>> namedReferenceSets,
		@Nonnull EvitaRequest evitaRequest
	) {
		if (namedReferenceSets == null || namedReferenceSets.isEmpty()) {
			return null;
		}
		final Set<ReferenceContentKey> retained = evitaRequest.getNamedReferenceEntityFetch().keySet();
		final Map<ReferenceContentKey, DataChunk<ReferenceContract>> result = CollectionUtils.createHashMap(
			Math.min(namedReferenceSets.size(), retained.size())
		);
		for (Map.Entry<ReferenceContentKey, DataChunk<ReferenceContract>> entry : namedReferenceSets.entrySet()) {
			if (retained.contains(entry.getKey())) {
				result.put(entry.getKey(), entry.getValue());
			}
		}
		return result.isEmpty() ? null : result;
	}

	/**
	 * Keeps the named requirements matching the sets {@link #retainNamedReferenceSets} kept, so a later enrichment
	 * re-fetches exactly what the narrowed entity still carries and nothing the narrowing removed.
	 *
	 * @param namedReferenceRequirements requirements the entity being narrowed carries
	 * @param evitaRequest               request stating what the narrowed entity may expose
	 * @return the retained requirements, or NULL when nothing is retained
	 */
	@Nullable
	private static Map<ReferenceContentKey, RequirementContext> retainNamedReferenceRequirements(
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedReferenceRequirements,
		@Nonnull EvitaRequest evitaRequest
	) {
		if (namedReferenceRequirements.isEmpty()) {
			return null;
		}
		final Set<ReferenceContentKey> retained = evitaRequest.getNamedReferenceEntityFetch().keySet();
		final Map<ReferenceContentKey, RequirementContext> result = CollectionUtils.createHashMap(
			Math.min(namedReferenceRequirements.size(), retained.size())
		);
		for (Map.Entry<ReferenceContentKey, RequirementContext> entry : namedReferenceRequirements.entrySet()) {
			if (retained.contains(entry.getKey())) {
				result.put(entry.getKey(), entry.getValue());
			}
		}
		return result.isEmpty() ? null : result;
	}

	/**
	 * Limits the server entity based on the specified request requirements. This method applies or extends various
	 * predicates to the server entity to ensure that only the required information is included in the response.
	 * The data present in the internal entity are not modified in any way.
	 *
	 * @param entity The server entity to be limited.
	 * @param evitaRequest The request containing parameters that define the limitation criteria.
	 *
	 * @return A decorated ServerEntity with applied limitations as per the EvitaRequest.
	 */
	@Nonnull
	private ServerEntityDecorator limitEntityInternal(
		@Nonnull ServerEntityDecorator entity,
		@Nonnull EvitaRequest evitaRequest
	) {
		final LocaleSerializablePredicate newLocalePredicate = new LocaleSerializablePredicate(evitaRequest, entity.getLocalePredicate());
		final HierarchySerializablePredicate newHierarchyPredicate = new HierarchySerializablePredicate(evitaRequest, entity.getHierarchyPredicate());
		final AttributeValueSerializablePredicate newAttributePredicate = new AttributeValueSerializablePredicate(evitaRequest, entity.getAttributePredicate());
		final AssociatedDataValueSerializablePredicate newAssociatedDataPredicate = new AssociatedDataValueSerializablePredicate(evitaRequest, entity.getAssociatedDataPredicate());
		final ReferenceContractSerializablePredicate newReferenceContractPredicate = new ReferenceContractSerializablePredicate(evitaRequest, entity.getReferencePredicate());
		final PriceContractSerializablePredicate newPricePredicate = new PriceContractSerializablePredicate(evitaRequest, entity.getPricePredicate());
		return ServerEntityDecorator.decorate(
			entity.getDelegate(),
			// use original schema
			getInternalSchema(),
			// carry the already resolved parent chain over verbatim - see #carryResolvedParentChain
			carryResolvedParentChain(entity),
			// show / hide locales the entity is fetched in
			newLocalePredicate,
			// show / hide parent information
			newHierarchyPredicate,
			// show / hide attributes information
			newAttributePredicate,
			// show / hide associated data information
			newAssociatedDataPredicate,
			// show / hide references information
			newReferenceContractPredicate,
			// show / hide price information
			newPricePredicate,
			// propagate original date time
			entity.getAlignedNow(),
			// narrowing reads nothing, so the data keep the provenance of the entity being narrowed
			entity.getCatalogId(),
			entity.getCatalogVersion(),
			// this decorator performs no I/O of its own - it only narrows the predicates of an entity that is
			// already in memory, so the whole statistic is owed by the entity it wraps and is resolved lazily
			0, 0, entity, null,
			// limiting is the subtractive half of the pair enrichment forms: a named set the limiting request does
			// not ask for is dropped, while the ones it still asks for are kept as they are. Nothing is re-read, so
			// the surviving sets stay exactly the chunks the request that built them produced.
			retainNamedReferenceSets(entity.getNamedReferenceSets(), evitaRequest),
			retainNamedReferenceRequirements(entity.getNamedReferenceRequirements(), evitaRequest)
		);
	}

	/**
	 * Enriches an entity using the named requirements declared by the request.
	 *
	 * @param sealedEntity the entity to be enriched
	 * @param evitaRequest the request containing parameters for enriching the entity
	 * @return an enriched decorator, or the same instance when the input already meets the request
	 * @throws EntityAlreadyRemovedException if the entity has been removed
	 */
	@Nonnull
	private ServerEntityDecorator enrichEntityInternal(
		@Nonnull EntityContract sealedEntity,
		@Nonnull EvitaRequest evitaRequest
	) throws EntityAlreadyRemovedException {
		return enrichEntityInternal(sealedEntity, evitaRequest, evitaRequest.getNamedReferenceEntityFetch());
	}

	/**
	 * Enriches a given entity based on the specified request parameters. The method fetches additional data if they
	 * are missing, but are known to exist in the underlying storage. Or it simply widens the predicate scope, if
	 * the data are present, but are hidden by predicates.
	 *
	 * @param sealedEntity the entity to be enriched
	 * @param evitaRequest the request containing parameters for enriching the entity
	 * @param namedReferenceRequirements effective named requirements the fetcher will apply
	 * @return an enriched ServerEntityDecorator instance based on the provided entity and request - possibly the very
	 * instance that was passed in, when the request widens none of its predicates and its data are known to be
	 * current
	 * @throws EntityAlreadyRemovedException if the entity has been removed
	 * @throws io.evitadb.exception.EvitaInvalidUsageException if the entity demonstrably came from another catalog -
	 * entity versions are numbered per entity, so a foreign entity cannot be enriched here at all
	 */
	@Nonnull
	private ServerEntityDecorator enrichEntityInternal(
		@Nonnull EntityContract sealedEntity,
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull Map<ReferenceContentKey, RequirementContext> namedReferenceRequirements
	) throws EntityAlreadyRemovedException {
		final ServerEntityDecorator partiallyLoadedEntity = (ServerEntityDecorator) sealedEntity;
		// an entity that demonstrably belongs to another catalog cannot be enriched here at all. The enrichment
		// reuses the parts the input decorator already holds whenever the *entity* version of the stored body
		// matches, and entity versions are numbered per entity - so two catalogs' primary key 1 routinely agree on
		// it and the foreign entity would be handed back as if it were this catalog's own
		final UUID entityCatalogId = partiallyLoadedEntity.getCatalogId();
		Assert.isTrue(
			entityCatalogId == null || entityCatalogId.equals(this.catalog.getCatalogId()),
			() -> "Entity `" + partiallyLoadedEntity.getType() + "` with primary key `" +
				partiallyLoadedEntity.getPrimaryKeyOrThrowException() + "` was fetched from a different catalog " +
				"than `" + this.catalog.getName() + "` and cannot be enriched by this session!"
		);
		// the version every storage read below is performed at - unconditional, whatever the catalog state, and
		// deliberately NOT the provenance stamped on the result; see materialisedCatalogVersion()
		final long catalogVersion = this.catalog.getVersion();
		// return decorator that hides information not requested by original query
		final LocaleSerializablePredicate newLocalePredicate = partiallyLoadedEntity.createLocalePredicateRicherCopyWith(evitaRequest);
		final HierarchySerializablePredicate newHierarchyPredicate = partiallyLoadedEntity.createHierarchyPredicateRicherCopyWith(evitaRequest);
		final AttributeValueSerializablePredicate newAttributePredicate = partiallyLoadedEntity.createAttributePredicateRicherCopyWith(evitaRequest);
		final AssociatedDataValueSerializablePredicate newAssociatedDataPredicate = partiallyLoadedEntity.createAssociatedDataPredicateRicherCopyWith(evitaRequest);
		final EntitySchema internalSchema = getInternalSchema();
		final ReferenceContractSerializablePredicate newReferenceContractPredicate =
			partiallyLoadedEntity.createReferencePredicateRicherCopyWith(
				evitaRequest, evitaRequest.getReferenceKeyNarrowing(internalSchema, namedReferenceRequirements)
			);
		final PriceContractSerializablePredicate newPriceContractPredicate = partiallyLoadedEntity.createPricePredicateRicherCopyWith(evitaRequest);

		// every `createRicherCopyWith` returns the very same instance when the request asks for nothing the entity
		// does not already carry, so identity across all six is an exact test for "this entity is already at the
		// requested scope" - provided each is compared against the predicate it was copied from, which is what
		// `appliesExactly` does. An entity a query returned is narrowed by `limitEntity` and keeps the scope it was
		// fetched at as the narrowing predicate's underlying one, so comparing against the *fetched* scope instead
		// pits a copy of the narrowing predicate against the underlying one and can never match, whatever the
		// request asks for. Enriching such an entity anyway costs a storage round trip that provably fetches
		// nothing - all it can do is re-read the body to compare versions.
		//
		// That comparison is worth skipping only when its outcome is known in advance, which is what the first
		// clause below establishes. A committed catalog snapshot is immutable, so an entity carrying the identity
		// and version of the snapshot this collection would read has, by construction, the same stored bytes that
		// read would return; and the check costs a pointer compare and a `long` compare instead of the body read it
		// replaces, which is the whole point (comparing *entity* versions would need that read). Everything that is
		// not such a snapshot - a warming-up catalog, a transaction overlay, a cache restore - carries
		// UNKNOWN_CATALOG_VERSION and fails this clause at the source, so the shortcut never sees it.
		//
		// The transaction clause covers the remaining direction: an entity materialised from the committed snapshot
		// *before* a transaction opened still carries that snapshot honestly, but a reader inside the transaction
		// must see the overlay, which no snapshot describes.
		//
		// When either clause fails the method falls through to the ordinary enrichment, which re-reads every part at
		// the version this collection reads, refetching the whole entity whenever the stored entity version has
		// moved on, and still raises EntityAlreadyRemovedException for an entity deleted meanwhile. Stale input is
		// therefore refreshed rather than rejected - deliberately not a conflict exception, which is a writer-side
		// signal and would turn any concurrent commit into a failed read.
		if (partiallyLoadedEntity.isMaterialisedFrom(this.catalog.getCatalogId(), catalogVersion) &&
			!Transaction.isTransactionAvailable() &&
			partiallyLoadedEntity.appliesExactly(
				newLocalePredicate, newHierarchyPredicate, newAttributePredicate,
				newAssociatedDataPredicate, newReferenceContractPredicate, newPriceContractPredicate
			)
		) {
			return partiallyLoadedEntity;
		}

		final EntityWithFetchCount entityWithFetchCount = this.persistenceService.enrichEntity(
			catalogVersion,
			// use all data from existing entity
			partiallyLoadedEntity,
			newHierarchyPredicate,
			newAttributePredicate,
			newAssociatedDataPredicate,
			newReferenceContractPredicate,
			newPriceContractPredicate,
			this.dataStoreReader,
			new ServerChunkTransformerAccessor(evitaRequest)
		);
		return ServerEntityDecorator.decorate(
			// load all missing data according to current evita request
			entityWithFetchCount.entity(),
			// use original schema
			internalSchema,
			// carry the already resolved parent chain over verbatim - see #carryResolvedParentChain
			carryResolvedParentChain(partiallyLoadedEntity),
			// show / hide locales the entity is fetched in
			newLocalePredicate,
			// show / hide parent information
			newHierarchyPredicate,
			// show / hide attributes information
			newAttributePredicate,
			// show / hide associated data information
			newAssociatedDataPredicate,
			// show / hide references information
			newReferenceContractPredicate,
			// show / hide price information
			newPriceContractPredicate,
			// propagate original date time
			partiallyLoadedEntity.getAlignedNow(),
			// provenance of the data this enrichment produced - recordable only from a committed snapshot
			materialisedCatalogId(),
			materialisedCatalogVersion(),
			// the reads this enrichment performed itself; the ones that produced its input stay owed by the input
			// decorator and are resolved only if somebody asks for the aggregate
			entityWithFetchCount.ioFetchCount(),
			entityWithFetchCount.ioFetchedBytes(),
			partiallyLoadedEntity,
			entityWithFetchCount.readRecords()
		);
	}

	/**
	 * Generates new UNIQUE primary key for the entity. Only keys the engine generates come from here - a key the
	 * client supplies never touches the sequence.
	 *
	 * @return new unique primary key
	 * @throws IdentifierOverflowException when the sequence has handed out its last key, before it changes
	 */
	private int getNextPrimaryKey() {
		// the draw takes care of concurrent access and refuses to wrap into the negative range
		final int primaryKey = SequenceService.nextValueOrExhausted(this.pkSequence);
		if (primaryKey == SequenceService.EXHAUSTED) {
			throw exhaustedSequence(SequenceType.ENTITY);
		}
		return primaryKey;
	}

	/**
	 * Generates new UNIQUE primary key for an entity index of this collection.
	 *
	 * @return new unique primary key
	 * @throws IdentifierOverflowException when the sequence has handed out its last key, before it changes
	 */
	private int getNextIndexPrimaryKey() {
		final int indexPrimaryKey = SequenceService.nextValueOrExhausted(this.indexPkSequence);
		if (indexPrimaryKey == SequenceService.EXHAUSTED) {
			throw exhaustedSequence(SequenceType.INDEX);
		}
		return indexPrimaryKey;
	}

	/**
	 * Builds the refusal for an exhausted sequence of this collection. Kept apart from the draws so that the names the
	 * refusal carries are resolved only when it is built.
	 *
	 * @param sequenceType type of the exhausted sequence
	 * @return the exception to throw
	 */
	@Nonnull
	private IdentifierOverflowException exhaustedSequence(@Nonnull SequenceType sequenceType) {
		return SequenceService.exhausted(sequenceType, this.catalog.getName(), getEntityType());
	}

	/**
	 * Method fetches the entity by its primary key from the I/O storage (taking advantage of modified parts in the
	 * {@link TransactionalDataStoreMemoryBuffer}).
	 */
	@Nullable
	private EntityWithFetchCount getEntityById(int primaryKey, @Nonnull EvitaRequest evitaRequest) {
		final Optional<GlobalEntityIndex> globalArchiveIndex = this.getGlobalArchiveIndexIfExists();
		final Set<Scope> requestedScopes = evitaRequest.getScopes();
		final boolean canReadWithoutConsultingIndexes = (globalArchiveIndex.isEmpty() && requestedScopes.contains(Scope.LIVE))
			|| requestedScopes.containsAll(Arrays.asList(Scope.values()));
		if (!canReadWithoutConsultingIndexes) {
			if (requestedScopes.contains(Scope.LIVE) && !getGlobalIndex().contains(primaryKey)) {
				return null;
			}
			if (requestedScopes.contains(Scope.ARCHIVED) && globalArchiveIndex.map(ix -> !ix.contains(primaryKey)).orElse(false)) {
				return null;
			}
		}

		return this.persistenceService.readEntity(
			this.catalog.getVersion(),
			primaryKey,
			evitaRequest,
			getInternalSchema(),
			this.dataStoreReader
		);
	}

	/**
	 * Creates a new {@link ReferenceFetcher} that is able to deeply load single entity.
	 */
	@Nonnull
	private ReferenceFetcher createReferenceFetcher(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull EvitaSessionContract session
	) {
		final Map<String, RequirementContext> referenceEntityFetch = evitaRequest.getReferenceEntityFetch();
		final Map<ReferenceContentKey, RequirementContext> namedReferenceEntityFetch = evitaRequest.getNamedReferenceEntityFetch();
		final QueryPlanningContext queryContext = createQueryContext(evitaRequest, session);
		return referenceEntityFetch.isEmpty() &&
			namedReferenceEntityFetch.isEmpty() &&
			!evitaRequest.isRequiresEntityReferences() &&
			!evitaRequest.isRequiresParent() ?
			ReferenceFetcher.NO_IMPLEMENTATION :
			new ReferencedEntityFetcher(
				evitaRequest.getHierarchyContent(),
				referenceEntityFetch,
				namedReferenceEntityFetch,
				evitaRequest.getDefaultReferenceRequirement(),
				queryContext.createExecutionContext(),
				new ServerChunkTransformerAccessor(evitaRequest)
			);
	}

	/**
	 * Returns the parent chain the passed decorator already carries, exactly as it stands in its slot.
	 *
	 * Every re-wrap builds a fresh decorator over a raw {@link Entity} delegate, and that delegate still carries the
	 * immediate parent primary key the entity was stored with. A NULL slot therefore does not mean "no parent" - it
	 * means "nobody resolved the parent", and {@link EntityDecorator#getParentEntity()} then falls back to that raw
	 * ancestor. Reading the slot through the interpreting getter would collapse a resolved-and-empty chain
	 * ({@link ParentChainEnd#INSTANCE}) to NULL and resurrect the very ancestor the parent fetch removed, so the raw
	 * slot travels instead - body, bodyless pointer and terminator alike.
	 *
	 * @param entity the decorator being re-wrapped
	 * @return the raw parent slot of the passed decorator, NULL when its chain was never resolved
	 */
	@Nullable
	private static EntityClassifierWithParent carryResolvedParentChain(@Nonnull EntityDecorator entity) {
		return entity.getParentEntityWithoutCheckingPredicate().orElse(null);
	}

	/**
	 * Injects referenced entity bodies into the main entity.
	 *
	 * @param sealedEntity     main entity to be enriched
	 * @param referenceFetcher reference fetcher to be used for accessing referenced entities
	 * @return enriched entity
	 */
	@Nonnull
	private ServerEntityDecorator applyReferenceFetcherInternal(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull ServerEntityDecorator sealedEntity,
		@Nonnull ReferenceFetcher referenceFetcher
	) {
		// fetch parents if requested
		final EntityClassifierWithParent parentEntity;
		final EntitySchema internalSchema = getInternalSchema();
		if (internalSchema.isWithHierarchy() && sealedEntity.getHierarchyPredicate().isRequiresHierarchy()) {
			final EntityClassifierWithParent resolvedChain = carryResolvedParentChain(sealedEntity);
			final Function<Integer, EntityClassifierWithParent> parentFetcher =
				referenceFetcher.getParentEntityFetcher();
			if (resolvedChain instanceof SealedEntity || parentFetcher == null) {
				// a chain topped by a body cannot be walked again - the bodies this fetch reuses are the ones the
				// previous one read, and only the immediate parent is among them; a fetcher resolving no parents at
				// all must not overwrite a chain either, or the raw ancestor resurfaces through the empty slot
				parentEntity = resolvedChain;
			} else {
				final OptionalInt theParent = sealedEntity.getDelegate().getParent();
				parentEntity = theParent.isPresent() ?
					parentFetcher.apply(theParent.getAsInt()) : resolvedChain;
			}
		} else {
			parentEntity = null;
		}

		return new ServerEntityDecorator(evitaRequest, sealedEntity, parentEntity, referenceFetcher);
	}

	/**
	 * Wraps the loaded entity in a decorator that fulfils the request's fetch requirements.
	 *
	 * @param evitaRequest the fetch requirements
	 * @param fullEntityWithCount loaded entity and its read statistics
	 * @param contextAvailable whether a price context is available
	 * @return decorated entity
	 */
	@Nonnull
	private ServerEntityDecorator wrapToDecorator(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull EntityWithFetchCount fullEntityWithCount,
		@Nullable Boolean contextAvailable
	) {
		return ServerEntityDecorator.decorate(
			fullEntityWithCount.entity(),
			getInternalSchema(),
			null,
			new LocaleSerializablePredicate(evitaRequest),
			new HierarchySerializablePredicate(evitaRequest),
			new AttributeValueSerializablePredicate(evitaRequest),
			new AssociatedDataValueSerializablePredicate(evitaRequest),
			new ReferenceContractSerializablePredicate(evitaRequest, getInternalSchema()),
			new PriceContractSerializablePredicate(evitaRequest, contextAvailable),
			evitaRequest.getAlignedNow(),
			// provenance of the data this read produced - recordable only from a committed snapshot, which a
			// mutation result never is: in ALIVE a write needs a transaction, and WARMING_UP is not ALIVE
			materialisedCatalogId(),
			materialisedCatalogVersion(),
			fullEntityWithCount.ioFetchCount(),
			fullEntityWithCount.ioFetchedBytes(),
			null,
			fullEntityWithCount.readRecords()
		);
	}

	/**
	 * Creates or updates entity and returns its primary key.
	 *
	 * The content an `upsertAndFetchEntity` asks for is checked against the schema after the mutation evolved it and
	 * before the mutation is applied, as a planned query checks it: a refused call writes no entity. The refusal does
	 * not revert the evolved schema, or a collection created for the entity - they share the fate of the session's
	 * transaction, which the session marks rollback-only when the refusal escapes its outermost call, and they stay
	 * in a catalog in warm-up. A plain upsert and the transactional replay fetch nothing, so they check nothing.
	 *
	 * @param <T> requested mutation result: a fetched body with I/O counts, an entity reference, or `Void`
	 * @param session active caller used for schema evolution and mutation processing; `null` during WAL replay
	 * @param entityMutation changes to validate against the current schema and apply to the entity
	 * @param returnUpdatedEntity fetch requirements for the updated body; `null` when no body is requested
	 * @param returnType selects a fetched body with I/O counts, an entity reference, or `Void` for no result
	 * @return the requested mutation result, or an empty optional when `returnType` is `Void`
	 */
	@Nonnull
	private <T> Optional<T> upsertEntityInternal(
		@Nullable EvitaSessionContract session,
		@Nonnull EntityMutation entityMutation,
		@Nullable EvitaRequest returnUpdatedEntity,
		@Nonnull Class<T> returnType
	) {
		return upsertEntityInternal(
			session, entityMutation, returnUpdatedEntity, returnType, createLocalMutationExecutorCollector()
		);
	}

	/**
	 * Validates and applies an upsert with the collector of its root mutation. Session writes validate inserted
	 * reference keys before evolving the schema. Replay can apply legacy zero-target inserts.
	 *
	 * @param session the session, or null for internal replay
	 * @param entityMutation the entity upsert
	 * @param returnUpdatedEntity the requested returned content, or null
	 * @param returnType the result type
	 * @param collector the root collector carrying the effective histogram policy
	 * @param <T> the returned result type
	 * @return the requested result when present
	 */
	@Nonnull
	private <T> Optional<T> upsertEntityInternal(
		@Nullable EvitaSessionContract session,
		@Nonnull EntityMutation entityMutation,
		@Nullable EvitaRequest returnUpdatedEntity,
		@Nonnull Class<T> returnType,
		@Nonnull LocalMutationExecutorCollector collector
	) {
		// verify mutation against schema
		// it was already executed when mutation was created, but there are two reasons to do it again
		// - we don't trust clients - in future it may be some external JS application
		// - schema may have changed between entity was provided to the client and the moment upsert was called
		final SealedCatalogSchema catalogSchema = this.catalog.getSchema();
		final String entityType = entityMutation.getEntityType();
		Assert.isPremiseValid(
			entityType.equals(this.getEntityType()),
			() -> new GenericEvitaInternalError(
				"Entity type `" + entityType + "` is not matching the entity collection type `" + this.getEntityType() + "`!"
			)
		);
		// evitaDB reserves this primary key and never assigns it to an entity, which is what lets indexes use it as a
		// "no entity" sentinel (see EvitaDataTypes#RESERVED_PRIMARY_KEY) - reference rows stored before new references
		// to it were refused may still target it. Reject it at the single point where entities enter the engine, so it
		// cannot be indexed as an entity's own primary key.
		final Integer mutatedPrimaryKey = entityMutation.getEntityPrimaryKey();
		Assert.isTrue(
			mutatedPrimaryKey == null || mutatedPrimaryKey != EvitaDataTypes.RESERVED_PRIMARY_KEY,
			() -> new InvalidMutationException(
				"Primary key `" + EvitaDataTypes.RESERVED_PRIMARY_KEY + "` is reserved by evitaDB and cannot be " +
					"assigned to an entity of type `" + entityType + "` - use a non-zero primary key, or let " +
					"evitaDB assign one automatically."
			)
		);
		final int requestedScopes = inspectUpsertMutations(entityMutation, session != null);
		entityMutation.verifyOrEvolveSchema(catalogSchema, getSchema(), this.emptyOnStart && isEmpty())
			.ifPresent(
				it -> {
					Assert.isPremiseValid(
						session != null,
						"Implicit schema evolution cannot happen during transactional replay without user session. " +
							"In this phase the implicit schema is converted to explicit schema change, " +
							"that is ought to be written in the WAL before the operations requiring such schema change."
					);
					this.catalog.updateSchema(
						session.getEvita(),
						session.getId(),
						new ModifyEntitySchemaMutation(
							this.getEntityType(),
							it
						)
					);
				}
			);

		// check the existence of the primary key and report error when unexpectedly (not) provided
		final SealedEntitySchema currentSchema = getSchema();
		// the content a fetching upsert asks for is checked here - against the schema evolved above, and before the
		// mutation is applied
		if (returnType == EntityWithFetchCount.class && returnUpdatedEntity != null) {
			EntityFetchContentVerifier.verifyEntityFetchContent(
				returnUpdatedEntity, currentSchema, this.catalog.getSchema()
			);
		}

		final EntityMutation entityMutationToUpsert;
		if (entityMutation instanceof ServerEntityUpsertMutation veum) {
			entityMutationToUpsert = entityMutation;
			return applyMutations(
				session,
				entityMutationToUpsert,
				requestedScopes,
				veum.shouldRollbackOnError(),
				veum.shouldVerifyConsistency(),
				returnUpdatedEntity,
				veum.getImplicitMutationsBehavior(),
				collector,
				returnType
			);
		} else {
			entityMutationToUpsert = verifyPrimaryKeyAssignment(entityMutation, currentSchema);
			return applyMutations(
				session,
				entityMutationToUpsert,
				requestedScopes,
				true,
				true,
				returnUpdatedEntity,
				EnumSet.allOf(ImplicitMutationBehavior.class),
				collector,
				returnType
			);
		}
	}

	/**
	 * Collects requested scopes while checking inserts to the key reserved to mean no entity.
	 * Replay still applies inserts committed before the reserved-key check was introduced.
	 *
	 * @param entityMutation the upsert whose local mutations will be executed in their submitted order
	 * @param validateInserts whether to enforce the reserved target key rule on this write
	 * @return bit mask of scopes explicitly requested anywhere in the upsert
	 * @throws InvalidMutationException when a checked insert targets the reserved primary key
	 */
	private static int inspectUpsertMutations(@Nonnull EntityMutation entityMutation, boolean validateInserts) {
		final List<? extends LocalMutation<?, ?>> localMutations = entityMutation.getLocalMutations();
		int requestedScopes = 0;
		// Indexed traversal allocates no iterator, but stays linear only on a random-access list.
		if (localMutations instanceof RandomAccess) {
			final int mutationCount = localMutations.size();
			for (int i = 0; i < mutationCount; i++) {
				requestedScopes |= inspectUpsertMutation(localMutations.get(i), validateInserts);
			}
		} else {
			for (final LocalMutation<?, ?> mutation : localMutations) {
				requestedScopes |= inspectUpsertMutation(mutation, validateInserts);
			}
		}
		return requestedScopes;
	}

	/**
	 * Reads the requested scope or checks an inserted reference target.
	 *
	 * @param mutation the local mutation to inspect
	 * @param validateInserts whether the insert is subject to session validation
	 * @return the requested scope bit, or zero for any other local mutation
	 * @throws InvalidMutationException when a checked insert targets the reserved primary key
	 */
	private static int inspectUpsertMutation(@Nonnull LocalMutation<?, ?> mutation, boolean validateInserts) {
		if (mutation instanceof SetEntityScopeMutation setScope) {
			return 1 << setScope.getScope().ordinal();
		}
		if (validateInserts && mutation instanceof InsertReferenceMutation insert) {
			final ReferenceKey referenceKey = insert.getReferenceKey();
			if (referenceKey.primaryKey() == EvitaDataTypes.RESERVED_PRIMARY_KEY) {
				throw new InvalidMutationException(
					"Reference `" + referenceKey.referenceName() + "` cannot target primary key `" +
						EvitaDataTypes.RESERVED_PRIMARY_KEY + "` because evitaDB reserves it to mean \"no entity\". " +
						"Use a non-zero primary key."
				);
			}
		}
		return 0;
	}

	/**
	 * Method checks whether entity mutation primary key is present or not, and whether it should be present or not
	 * according to the schema settings.
	 *
	 * @return primary key assigned in the mutation
	 * @throws InvalidMutationException when the expectations are not met
	 */
	@Nonnull
	private EntityMutation verifyPrimaryKeyAssignment(
		@Nonnull EntityMutation entityMutation,
		@Nonnull SealedEntitySchema currentSchema
	) throws InvalidMutationException {
		if (currentSchema.isWithGeneratedPrimaryKey()) {
			if (entityMutation instanceof EntityUpsertMutation && entityMutation.getEntityPrimaryKey() == null) {
				entityMutation = new EntityUpsertMutation(
					entityMutation.getEntityType(),
					getNextPrimaryKey(),
					entityMutation.expects(),
					entityMutation.getLocalMutations()
				);
			} else if (entityMutation.expects() == EntityExistence.MUST_NOT_EXIST) {
				throw new InvalidMutationException(
					"Entity of type `" + currentSchema.getName() +
						"` is expected to have primary key automatically generated by Evita!"
				);
			} else if (entityMutation.expects() == EntityExistence.MAY_EXIST) {
				Assert.isTrue(
					entityMutation.getEntityPrimaryKey() != null &&
						getGlobalIndex().isPrimaryKeyKnown(entityMutation.getEntityPrimaryKey()),
					() -> new InvalidMutationException(
						"Entity of type `" + currentSchema.getName() +
							"` is expected to have primary key automatically generated by Evita!"
					)
				);
			}
		} else {
			Assert.isTrue(
				entityMutation.getEntityPrimaryKey() != null,
				() -> new InvalidMutationException(
					"Entity of type " + currentSchema.getName() +
						" is expected to have primary key provided by external systems!"
				)
			);
		}
		return entityMutation;
	}

	/**
	 * Applies one entity mutation through the shared collector: creates the storage and index executors of the entity,
	 * prepares scope reconciliation when the mutation moves an existing entity, and lets the collector execute it.
	 *
	 * @param session                   session issuing the write, or null during replay
	 * @param entityMutation            entity mutation to apply
	 * @param requestedScopes           bit mask of the scopes the upsert writes: bit `n` is set when the scope with
	 *                                  ordinal `n` is requested ({@code 1 << scope.ordinal()});
	 *                                  {@link #NO_REQUESTED_SCOPES} when the mutation writes no scope
	 * @param atomicRollback            whether a failed mutation should be atomically reverted via the
	 *                                  diff-layer savepoint; only effective when a transaction
	 *                                  is active — pass {@code false} for WAL replay, where no rollback is needed
	 * @param checkConsistency          whether to check the consistency of the entity after the mutation
	 *                                  (if set to false, the consistency will not be checked)
	 * @param returnUpdatedEntity       content requested by a fetching mutation, or null for a reference result
	 * @param generateImplicitMutations set of implicit work to generate for this write
	 * @param localMutationExecutorCollector collector shared by the root and generated entity mutations
	 * @param requestedType             type of result to return to the session
	 * @param <T>                       result type selected by the caller
	 * @return the requested mutation result when one was produced
	 */
	@Nonnull
	<T> Optional<T> applyMutations(
		@Nullable EvitaSessionContract session,
		@Nonnull EntityMutation entityMutation,
		int requestedScopes,
		boolean atomicRollback,
		boolean checkConsistency,
		@Nullable EvitaRequest returnUpdatedEntity,
		@Nonnull EnumSet<ImplicitMutationBehavior> generateImplicitMutations,
		@Nonnull LocalMutationExecutorCollector localMutationExecutorCollector,
		@Nonnull Class<T> requestedType
	) {
		// prepare collectors
		final int entityPrimaryKey = Objects.requireNonNull(entityMutation.getEntityPrimaryKey());
		final ContainerizedLocalMutationExecutor changeCollector = new ContainerizedLocalMutationExecutor(
			this.dataStoreBuffer,
			this.dataStoreReader,
			this.catalog.getVersion(),
			entityPrimaryKey,
			entityMutation.expects(),
			this.catalog::getInternalSchema,
			this::getInternalSchema,
			theEntityType -> this.catalog.getCollectionForEntityInternal(theEntityType)
				.map(EntityCollection::getDataStoreReader)
				.orElse(null),
			// the collector is shared by the whole root mutation, so this finds the entities its nested mutations
			// mutate in other collections as well, and keeps the parts read of the entities none of them mutates
			localMutationExecutorCollector,
			this::nextInternalPriceId,
			entityMutation instanceof EntityRemoveMutation
		);
		if (requestedScopes != NO_REQUESTED_SCOPES) {
			changeCollector.prepareScopeChange(requestedScopes);
		}
		final String entityType = getInternalSchema().getName();
		final EntityIndexLocalMutationExecutor entityIndexUpdater = new EntityIndexLocalMutationExecutor(
			changeCollector,
			entityPrimaryKey,
			this.entityIndexCreator,
			this.catalog.getCatalogIndexMaintainer(),
			this::getInternalSchema,
			this::nextInternalPriceId,
			() -> localMutationExecutorCollector.getFullEntityContents(changeCollector).entity(),
			() -> this.catalog.getExpressionTriggerRegistry(),
			(referenceName, scope) -> this.catalog.getExpressionTriggerRegistry()
				.getLocalTrigger(entityType, referenceName, scope),
			otherEntityType -> this.catalog.getCollectionForEntityInternal(otherEntityType)
				.map(EntityCollection::getInternalSchema)
				.orElseThrow(() -> new IllegalStateException(
					"No entity collection found for entity type `" + otherEntityType + "` " +
						"while resolving schema for cross-entity expression evaluation."
				)),
			this.catalog,
			this.usageRegistry,
			// globally-unique attributes are declared by the catalog schema and maintained in the catalog index, so
			// their counters belong to the catalog rather than to whichever collection happened to write one
			this.catalog.getUsageRegistry(),
			this.catalog.getFulltextAnalyzerRegistry(),
			() -> this.catalog.getSchema(),
			getAttributeNormalizationResolver(),
			this.catalog.isUsageStatisticsTracked(),
			localMutationExecutorCollector.getMissingHistogramValueBehavior(),
			// the collector is shared by the whole root mutation, so its executors share the reservations too
			localMutationExecutorCollector.getPartitionReservations()
		);

		return localMutationExecutorCollector.execute(
			session,
			getInternalSchema(),
			entityMutation,
			checkConsistency,
			atomicRollback,
			generateImplicitMutations,
			changeCollector,
			entityIndexUpdater,
			returnUpdatedEntity,
			requestedType
		);

	}

	/**
	 * Returns new, unique {@link PriceInternalIdContainer#getInternalPriceId()} from the sequence.
	 * See {@link PriceInternalIdContainer} to see the reasons behind it.
	 *
	 * @throws IdentifierOverflowException when the sequence has handed out its last id, before it changes
	 */
	private int nextInternalPriceId() {
		final int internalPriceId = SequenceService.nextValueOrExhausted(this.pricePkSequence);
		if (internalPriceId == SequenceService.EXHAUSTED) {
			throw exhaustedSequence(SequenceType.PRICE);
		}
		return internalPriceId;
	}

	/**
	 * Casts an {@link EntityIndex} to its {@link TransactionalStateProducer} facet — every concrete entity index is one
	 * (via {@code VoidTransactionMemoryProducer}) — and returns its committed copy. This is the type reconciliation the
	 * merging {@code TransactionalMap} performs internally; the pruned merge needs it because it resolves individual
	 * indexes rather than merging the whole map.
	 *
	 * @param transactionalLayer the maintainer resolving committed state
	 * @param index              the (concrete) entity index to commit
	 * @return the committed copy of the index
	 */
	@Nonnull
	@SuppressWarnings("unchecked")
	private static EntityIndex mergeCommittedIndex(
		@Nonnull TransactionalLayerMaintainer transactionalLayer,
		@Nonnull EntityIndex index
	) {
		return transactionalLayer.getStateCopyWithCommittedChanges((TransactionalStateProducer<? extends EntityIndex>) index);
	}

	/**
	 * Commit-merge prune for {@link #indexes}. Instead of rebuilding every entity index by merging its transactional
	 * layer — a walk that is ~99% clean-discovery, since a typical transaction dirties a handful of indexes out of the
	 * whole forest — this rebuilds only the indexes that were genuinely acquired for modification this transaction (the
	 * `dirtyIndexKeys` snapshot, ground truth captured by the just-completed flush) and carries every unchanged index
	 * across the catalog version by reference.
	 *
	 * An unchanged index is now carried **without being looked at**: the next version's map is derived from the previous
	 * immutable one by path-copying just the touched keys, so a clean index is neither merged nor visited and the trie
	 * nodes holding it are shared outright. That is the difference from the earlier form of this prune, which still had
	 * to walk all N entries to discover that N−Δ of them needed nothing done — the discovery itself was the cost.
	 *
	 * A clean index owns no transactional layer anywhere in its sub-tree (it was never acquired for modification), so
	 * skipping its merge cannot orphan a diff layer — and if that invariant were ever violated,
	 * {@link TransactionalLayerMaintainer#verifyLayerWasFullySwept()} fails loudly at commit rather than silently
	 * dropping changes.
	 *
	 * Price wiring used to be the one subtlety here and no longer is: a reduced index's price chain kept a pointer to its
	 * scope's GLOBAL entity index, and because the GLOBAL is rebuilt whenever it changes (nearly every transaction),
	 * every clean reduced index of that scope had to be re-shelled and re-wired purely to refresh that pointer. The
	 * pointer is gone — the GLOBAL's price index is handed in per operation by a caller that is already pinned to
	 * a catalog version — so a clean reduced index is now shared **wholesale**, exactly like a clean referenced-type
	 * index (which holds a void price index and always was).
	 *
	 * GLOBAL indexes are still materialized first, so the merge hands back exactly one committed instance per GLOBAL key.
	 *
	 * A transaction that adds or removes an index gives the index map a diff layer of its own. That key delta is applied
	 * by {@link MapChanges} the ordinary way — including the layer bookkeeping of removed and created-then-removed
	 * values — while the values are still partitioned here, because the delta is tiny compared to the map (in a
	 * production workload a handful of keys out of hundreds of thousands) and merging the whole forest to record it
	 * would waste the entire prune.
	 *
	 * One consistency check is deliberately given up in exchange: the merge used to see every surviving key, so it could
	 * assert that a scope whose reduced index survives still has a GLOBAL. A walk that visits only touched keys cannot
	 * ask that question without re-introducing the very O(N) scan it removes. The invariant itself is unchanged — a
	 * scope's GLOBAL holds every entity of that scope, so it can only be dropped once its reduced indexes are empty and
	 * dropped in the same commit — it is simply no longer restated here.
	 *
	 * The by-primary-key map is derived here as well, from the very same delta rather than rebuilt from the merged
	 * result, which is what keeps the two views of the same index forest in step: one delta, applied twice.
	 *
	 * @param transactionalLayer the maintainer resolving committed state for the indexes that are rebuilt
	 * @param dirtyIndexKeys     keys of the indexes genuinely mutated this transaction
	 * @return the committed index maps, with unchanged indexes carried by reference
	 */
	@Nonnull
	private IndexTuple pruneMergeIndexes(
		@Nonnull TransactionalLayerMaintainer transactionalLayer,
		@Nonnull Set<IndexKey> dirtyIndexKeys
	) {
		final MapChanges<EntityIndexKey, EntityIndex> indexChanges =
			transactionalLayer.getTransactionalMemoryLayerIfExists(this.indexes);
		// an index the key delta added or replaced is a fresh instance that must be merged, not carried - fold those
		// few keys into the dirty set so the per-index decision below stays a single lookup. The set is retyped to
		// EntityIndexKey because it now DRIVES the merge walk (the keys are looked up in the map), where it used only to
		// be consulted by it - a key of any other type would silently address nothing
		final Set<EntityIndexKey> rebuiltKeys = CollectionUtils.createHashSet(
			dirtyIndexKeys.size() + (indexChanges == null ? 0 : indexChanges.getModifiedKeys().size())
		);
		for (final IndexKey dirtyIndexKey : dirtyIndexKeys) {
			Assert.isPremiseValid(
				dirtyIndexKey instanceof EntityIndexKey,
				() -> "Dirty index key `" + dirtyIndexKey + "` of an entity collection is not an EntityIndexKey!"
			);
			rebuiltKeys.add((EntityIndexKey) dirtyIndexKey);
		}
		if (indexChanges != null) {
			rebuiltKeys.addAll(indexChanges.getModifiedKeys().keySet());
		}

		// Phase 1 — materialize each scope's GLOBAL index first, by direct key lookup rather than by scanning the map, so
		// the merge hands back exactly one committed instance per GLOBAL key. Two lookups per scope, whether or not the
		// GLOBAL changed; a clean one resolves to the very instance already in the map, so carrying it costs nothing.
		final Scope[] scopes = Scope.values();
		final GlobalEntityIndex[] globalsByScope = new GlobalEntityIndex[scopes.length];
		for (final Scope scope : scopes) {
			final EntityIndexKey globalKey = new EntityIndexKey(EntityIndexType.GLOBAL, scope);
			// the transaction-visible view: a GLOBAL created this transaction is already here, a removed one is gone
			final EntityIndex globalIndex = this.indexes.get(globalKey);
			if (globalIndex != null) {
				globalsByScope[scope.ordinal()] = rebuiltKeys.contains(globalKey) ?
					(GlobalEntityIndex) mergeCommittedIndex(transactionalLayer, globalIndex) :
					(GlobalEntityIndex) globalIndex;
			}
		}

		// Phase 2 — only the touched indexes, resolved through the merger below; the map applies its own key delta around
		// them and derives the next version by path-copying just those keys onto the previous immutable snapshot
		final ChampMap<EntityIndexKey, EntityIndex> mergedIndexes =
			this.indexes.createCopyWithMergedTransactionalMemory(
				indexChanges, transactionalLayer, rebuiltKeys,
				new PrunedIndexMerger(transactionalLayer, rebuiltKeys, globalsByScope)
			);

		// Phase 3 — apply the SAME delta to the by-primary-key view. Both maps hold the same index instances, so the
		// merged forest above is already the answer; only the two maps' keys differ. Rebuilding this one from the merged
		// result instead would be the last remaining O(N) pass of the commit - and it would make the two views agree only
		// by coincidence, whereas deriving both from one delta makes them agree by construction.
		// `sealed()` deliberately reads the base snapshot even though a diff layer may exist: the delta that layer holds
		// is exactly the delta applied below, from the key map's own record of it. The seal is O(1) whenever the layer
		// exists (the layer is created over the sealed state) and O(N) exactly once on the first commit after a disk
		// load, when the map is still the mutable buffer the load filled.
		ChampMap<Integer, EntityIndex> mergedIndexesByPk = this.indexesByPrimaryKey.sealed();
		final ChampMap<EntityIndexKey, EntityIndex> previousIndexes = this.indexes.sealed();
		// Pass 1 — retire every primary key the previous version held under a key this transaction touched. Both halves
		// are needed because the key delta expresses removals of KEYS, while this map is keyed on something the delta
		// cannot express at all: the primary key of the instance behind the key.
		if (indexChanges != null) {
			for (final EntityIndexKey removedKey : indexChanges.getRemovedKeys()) {
				final EntityIndex removedIndex = previousIndexes.get(removedKey);
				if (removedIndex != null) {
					mergedIndexesByPk = mergedIndexesByPk.removed(removedIndex.getPrimaryKey());
				}
			}
		}
		for (final EntityIndexKey rebuiltKey : rebuiltKeys) {
			final EntityIndex previousIndex = previousIndexes.get(rebuiltKey);
			if (previousIndex != null) {
				final EntityIndex committedIndex = mergedIndexes.get(rebuiltKey);
				// an index dropped and re-created within ONE transaction keeps its index key but is assigned a FRESH
				// storage primary key, so the key delta reports it as merely modified while the by-PK view must both
				// retire the old key and publish the new one. Retiring by the key's PREVIOUS primary key covers that
				// case and the plain removal alike, and is a no-op whenever the instance kept its primary key
				if (committedIndex == null || committedIndex.getPrimaryKey() != previousIndex.getPrimaryKey()) {
					mergedIndexesByPk = mergedIndexesByPk.removed(previousIndex.getPrimaryKey());
				}
			}
		}
		// Pass 2 — only once every retirement is applied may the survivors be published, so that a primary key retired
		// under one key and legitimately taken by another in the same transaction is not dropped after being published
		for (final EntityIndexKey rebuiltKey : rebuiltKeys) {
			// a rebuilt key absent from the merged result was removed by this transaction (or created and removed again
			// within it) - the retirement pass above has already dropped its primary key, or it never had one in the map
			final EntityIndex committedIndex = mergedIndexes.get(rebuiltKey);
			if (committedIndex != null) {
				mergedIndexesByPk = mergedIndexesByPk.updated(committedIndex.getPrimaryKey(), committedIndex);
			}
		}

		// the pruned merge does not go through TransactionalLayerMaintainer#getStateCopyWithCommittedChanges, so both
		// maps' OWN layers have to be disposed of here. Neither may be `removeLayer(...)`, which descends into every
		// value and would restore the very walk this method exists to avoid - and for the by-PK map that walk would be
		// all-miss on top, since it holds the same instances the merge above has already swept. A forgotten disposal
		// surfaces loudly in TransactionalLayerMaintainer#verifyLayerWasFullySwept.
		transactionalLayer.removeTransactionalMemoryLayerIfExists(this.indexes);
		transactionalLayer.removeTransactionalMemoryLayerIfExists(this.indexesByPrimaryKey);
		return new IndexTuple(
			mergedIndexes, mergedIndexesByPk,
			mergePopulation(indexChanges, rebuiltKeys, previousIndexes, mergedIndexes)
		);
	}

	/**
	 * Derives the next catalog version's index population from this one plus the transaction's key delta.
	 *
	 * **This is the only place the transactional path moves those counts, and it is what makes them
	 * rollback-correct.** A rolled-back transaction never reaches this method - its diff layer is discarded with the
	 * counts untouched - whereas a counter bumped at {@link EntityIndexMaintainer#getOrCreateIndex(EntityIndexKey)}
	 * would already have moved and would stay wrong for the life of the process.
	 *
	 * The delta is read off the same two sources the map merge itself uses, so the counts cannot describe a different
	 * key set than the map they accompany: a removed key that the previous version actually held is a drop, and a
	 * touched key the previous version did not hold is a create. A key that is both created and dropped within one
	 * transaction appears in neither, which is correct - the collection never published it.
	 *
	 * Membership is decided against the two *maps* - the one this version published and the one the next version
	 * will - rather than against the diff layer, which by this point has already been disposed of a few lines above.
	 *
	 * @param indexChanges    the transaction's diff layer over the index map, null when it changed no keys
	 * @param rebuiltKeys     keys this transaction touched
	 * @param previousIndexes the index map as it stood before this transaction
	 * @param mergedIndexes   the index map the next catalog version will hold
	 * @return the population the next catalog version starts from
	 */
	@Nonnull
	private IndexPopulation mergePopulation(
		@Nullable MapChanges<EntityIndexKey, EntityIndex> indexChanges,
		@Nonnull Set<EntityIndexKey> rebuiltKeys,
		@Nonnull ChampMap<EntityIndexKey, EntityIndex> previousIndexes,
		@Nonnull ChampMap<EntityIndexKey, EntityIndex> mergedIndexes
	) {
		final IndexPopulation population = this.indexPopulation.copy();
		if (indexChanges != null) {
			for (final EntityIndexKey removedKey : indexChanges.getRemovedKeys()) {
				if (previousIndexes.containsKey(removedKey) && !mergedIndexes.containsKey(removedKey)) {
					population.recordRemoved(removedKey);
				}
			}
		}
		for (final EntityIndexKey rebuiltKey : rebuiltKeys) {
			// present now and absent before is a create; a key touched but held by both versions is a mutation of an
			// index that already existed, and one held by neither was created and dropped inside this transaction -
			// neither moves a count
			if (mergedIndexes.containsKey(rebuiltKey) && !previousIndexes.containsKey(rebuiltKey)) {
				population.recordCreated(rebuiltKey);
			}
		}
		return population;
	}

	/**
	 * Rebuilds an index the commit-time merge of {@link EntityCollection#indexes} decided to visit. Only touched keys are
	 * ever passed here — the merge walks the transaction's delta, so an index this transaction did not mutate never
	 * reaches this merger at all and is carried across the version boundary as a shared trie node. See
	 * {@link EntityCollection#pruneMergeIndexes(TransactionalLayerMaintainer, Set)} for the reasoning behind that
	 * partition.
	 *
	 * @param transactionalLayer    the maintainer resolving committed state for the indexes that are rebuilt
	 * @param rebuiltKeys           keys of the indexes that must be rebuilt - those genuinely mutated this transaction
	 *                              plus those the index map's own key delta added or replaced; this merger sees no other
	 * @param globalsByScope        the committed GLOBAL entity index of each scope, indexed by {@link Scope#ordinal()},
	 *                              resolved before the walk so no GLOBAL is ever merged twice
	 */
	private record PrunedIndexMerger(
		@Nonnull TransactionalLayerMaintainer transactionalLayer,
		@Nonnull Set<EntityIndexKey> rebuiltKeys,
		@Nonnull GlobalEntityIndex[] globalsByScope
	) implements ValueMerger<EntityIndexKey, EntityIndex> {

		@Nonnull
		@Override
		public EntityIndex mergeSurviving(@Nonnull EntityIndexKey key, @Nullable final EntityIndex index) {
			if (key.type() == EntityIndexType.GLOBAL) {
				// resolved (and possibly merged) upfront - hand back the very same instance every other resolution uses
				final Scope scope = key.scope();
				final GlobalEntityIndex newGlobal = this.globalsByScope[scope.ordinal()];
				Assert.isPremiseValid(
					newGlobal != null,
					() -> "GLOBAL entity index of scope `" + scope + "` survives the commit but was not resolved!"
				);
				return newGlobal;
			}
			Assert.isPremiseValid(
				index != null, () -> "Entity index `" + key + "` is unexpectedly NULL!"
			);
			// the merge walks the delta, and every key of that delta is in `rebuiltKeys` by construction. A key arriving
			// here that is NOT means the walk widened behind this merger's back - which would hand a clean index to
			// getStateCopyWithCommittedChanges and discard a layer it never owned, so it must fail rather than proceed
			Assert.isPremiseValid(
				this.rebuiltKeys.contains(key),
				() -> "Entity index `" + key + "` reached the commit merge without being marked as rebuilt!"
			);
			return mergeCommittedIndex(this.transactionalLayer, index);
		}

		@Override
		public void releaseRemoved(@Nonnull EntityIndexKey key, @Nonnull EntityIndex index) {
			// nothing to do - EntityIndexAccessor#removeIndex already released the whole sub-tree eagerly the moment
			// the index left the map, and every entity index implements removeLayer as exactly that same call, so the
			// ordinary commit-time release would only repeat an identical, by then all-miss descent. Should an index
			// ever leave the map without that eager release, its orphaned layer is reported by
			// TransactionalLayerMaintainer#verifyLayerWasFullySwept instead of being silently dropped.
		}

	}

	/**
	 * Creates the index maps for a new catalog attachment from a **clean** collection, carrying every index — GLOBAL,
	 * referenced-type and reduced alike — across the version boundary **by reference** inside a fresh map wrapper.
	 *
	 * Reduced indexes hold nothing that a version bump could invalidate: their price ref chain keeps no pointer to the
	 * super price indexes backing it, and is handed the GLOBAL's price index per operation by a caller that is already
	 * pinned to a catalog version. So a reduced index needs neither re-shelling nor re-wiring here - it is simply
	 * forwarded, like every other index.
	 *
	 * Carrying transactional sub-structures by reference is only sound when this collection is clean. What actually
	 * guarantees that is the routing: a dirty collection is rebuilt through the merge path and never reaches this
	 * method. The premise assertion below is a partial backstop on top of that routing, not a replacement for it — a
	 * layer on the index maps records an uncommitted change to the index *set* (an index added or removed), because a
	 * transactional map tracks its key-to-value mapping rather than mutation happening inside a mapped value. An index
	 * mutated internally therefore leaves these maps untouched and is caught by the routing, not by this check.
	 *
	 * @return the index maps whose values are the current indexes shared by reference
	 */
	@Nonnull
	private IndexTuple createIndexCopiesForNewCatalogAttachment() {
		Assert.isPremiseValid(
			Transaction.getTransactionalMemoryLayerIfExists(this.indexes) == null &&
				Transaction.getTransactionalMemoryLayerIfExists(this.indexesByPrimaryKey) == null,
			"Indexes may only be carried to a new catalog version from a clean collection, but an uncommitted change to the index set was found!"
		);
		// BOTH maps are forwarded WHOLESALE - every value is carried by reference anyway, so the previous immutable
		// snapshots already ARE the next version's maps and the target constructor adopts them in O(1). Rebuilding either
		// entry by entry would cost a full N-entry map here AND leave the next version holding a mutable buffer, which the
		// first transactional touch would then have to seal into a fresh trie: three O(N) passes for a version bump that
		// changed nothing
		// the population is carried by value: the assertion above proves no uncommitted change to the index set
		// exists, so the counts this version holds are exactly the counts the next version starts from
		return new IndexTuple(this.indexes.sealed(), this.indexesByPrimaryKey.sealed(), this.indexPopulation.copy());
	}

	/**
	 * Resolves this collection's {@link GlobalEntityIndex} of the given scope, which owns the super price indexes that
	 * back the scope's reduced indexes. The GLOBAL index is always present by the time a reduced index references it
	 * (GLOBAL indexes are registered first on load, and a reduced index cannot exist before its collection's GLOBAL) —
	 * the assertion makes that ordering assumption loud rather than silently resolving `null`.
	 *
	 * @param scope the scope whose GLOBAL entity index should be resolved
	 * @return the GLOBAL entity index of the given scope
	 */
	@Nonnull
	private GlobalEntityIndex resolveGlobalIndex(@Nonnull Scope scope) {
		final EntityIndex globalIndex = this.indexes.get(new EntityIndexKey(EntityIndexType.GLOBAL, scope));
		Assert.isPremiseValid(
			globalIndex instanceof GlobalEntityIndex,
			() -> "Global entity index of scope `" + scope + "` must exist to wire super price indexes!"
		);
		return (GlobalEntityIndex) globalIndex;
	}

	/**
	 * A bridge implementation of the DataStoreReader interface that delegates its operations to another DataStoreReader
	 * while providing additional context by setting the schema through the EntitySchemaContext. This instance should
	 * be used primarily for fetching data from the underlying storage.
	 */
	@RequiredArgsConstructor
	private static class DataStoreReaderBridge implements DataStoreReader {
		private final DataStoreReader dataStoreReader;
		private final Function<EntityIndexKey, EntityIndex> indexAccessor;
		private final IntFunction<EntityIndex> indexByPrimaryKeyAccessor;
		private final Supplier<EntitySchema> schemaSupplier;

		@Override
		public int countStorageParts(long catalogVersion, @Nonnull Class<? extends StoragePart> containerType) {
			return this.dataStoreReader.countStorageParts(catalogVersion, containerType);
		}

		@Nullable
		@Override
		public <T extends StoragePart> T fetch(long catalogVersion, long primaryKey, @Nonnull Class<T> containerType) {
			final StorageAccessScope cache = StorageAccessScope.getIfActive();
			return cache == null ?
				doFetch(catalogVersion, primaryKey, containerType) :
				cache.fetch(
					this, catalogVersion, containerType, primaryKey, null,
					() -> doFetch(catalogVersion, primaryKey, containerType)
				);
		}

		/**
		 * Performs the actual read of a storage part addressed by its numeric key.
		 *
		 * @param catalogVersion version of the catalog the record is read at
		 * @param primaryKey     numeric key of the record
		 * @param containerType  type of the requested storage part
		 * @return the record or NULL when it does not exist
		 */
		@Nullable
		private <T extends StoragePart> T doFetch(long catalogVersion, long primaryKey, @Nonnull Class<T> containerType) {
			return EntitySchemaContext.executeWithSchemaContext(
				this.schemaSupplier.get(),
				() -> this.dataStoreReader.fetch(catalogVersion, primaryKey, containerType)
			);
		}

		@Nullable
		@Override
		public <T extends StoragePart, U extends Comparable<U>> T fetch(long catalogVersion, @Nonnull U originalKey, @Nonnull Class<T> containerType, @Nonnull BiFunction<KeyCompressor, U, OptionalLong> compressedKeyComputer) {
			final StorageAccessScope cache = StorageAccessScope.getIfActive();
			return cache == null ?
				doFetch(catalogVersion, originalKey, containerType, compressedKeyComputer) :
				cache.fetch(
					this, catalogVersion, containerType, Long.MIN_VALUE, originalKey,
					() -> doFetch(catalogVersion, originalKey, containerType, compressedKeyComputer)
				);
		}

		/**
		 * Performs the actual read of a storage part addressed by a non-numeric key.
		 *
		 * @param catalogVersion         version of the catalog the record is read at
		 * @param originalKey            key of the record before compression
		 * @param containerType          type of the requested storage part
		 * @param compressedKeyComputer  translates `originalKey` into the compressed numeric key
		 * @return the record or NULL when it does not exist
		 */
		@Nullable
		private <T extends StoragePart, U extends Comparable<U>> T doFetch(
			long catalogVersion,
			@Nonnull U originalKey,
			@Nonnull Class<T> containerType,
			@Nonnull BiFunction<KeyCompressor, U, OptionalLong> compressedKeyComputer
		) {
			return EntitySchemaContext.executeWithSchemaContext(
				this.schemaSupplier.get(),
				() -> this.dataStoreReader.fetch(catalogVersion, originalKey, containerType, compressedKeyComputer)
			);
		}

		@Override
		public <IK extends IndexKey, I extends Index<IK>> I getIndexIfExists(@Nonnull IK entityIndexKey, @Nonnull Function<IK, I> accessorWhenMissing) {
			return this.dataStoreReader.getIndexIfExists(
				entityIndexKey,
				ik -> {
					// we need first to fall-back on index search in this collection index
					if (ik instanceof EntityIndexKey eik) {
						//noinspection unchecked
						final I index = (I) this.indexAccessor.apply(eik);
						// and apply accessor when missing only if no index in collection is found
						return index == null ? accessorWhenMissing.apply(ik) : index;
					} else {
						throw new GenericEvitaInternalError(
							"EntityIndexKey must be used as a key for EntityIndex, but got " + ik.getClass().getName() + "!"
						);
					}
				}
			);
		}

		@Nullable
		@Override
		public <IK extends IndexKey, I extends Index<IK>> I getIndexIfExists(
			int entityIndexPrimaryKey,
			@Nonnull IntFunction<I> accessorWhenMissing
		) {
			return this.dataStoreReader.getIndexIfExists(
				entityIndexPrimaryKey,
				pk -> {
					// we need first to fall-back on index search in this collection index
					//noinspection unchecked
					final I index = (I) this.indexByPrimaryKeyAccessor.apply(pk);
					// and apply accessor when missing only if no index in collection is found
					return index == null ? accessorWhenMissing.apply(pk) : index;
				}
			);
		}
	}

	/**
	 * This implementation manipulates the set of {@link EntityIndex} instances in the entity collection and
	 * provides a narrow {@link IndexMutationTarget} view for {@link IndexMutationExecutor} implementations.
	 *
	 * Implements both {@link IndexMaintainer} (used by {@link EntityIndexLocalMutationExecutor} for index
	 * creation/removal during entity mutation processing) and {@link IndexMutationTarget} (used by
	 * {@link IndexMutationExecutor} implementations for cross-entity trigger dispatch). Both interfaces share
	 * a common {@link IndexProvider} super-type for index lookup methods. This dual role isolates callers from
	 * the full {@link EntityCollection} API surface — passing the entire collection would be one cast away from
	 * accessing internal methods that should not be visible to mutation executors.
	 */
	private class EntityIndexMaintainer implements IndexMaintainer<EntityIndexKey, EntityIndex>, IndexMutationTarget {

		/**
		 * Active session for query evaluation. The shared maintainer of the collection gets it temporarily from
		 * `evaluateHistogramConditionState()` and clears it in a `finally` block; a {@link DispatchMaintainer} carries
		 * the session of its one dispatch. May be null during WAL replay when no session context is available.
		 */
		@Nullable
		private EvitaSessionContract session;

		/**
		 * Sets the active session for query evaluation.
		 *
		 * @param session the active session, or null to clear
		 */
		void setSession(@Nullable EvitaSessionContract session) {
			this.session = session;
		}

		/**
		 * Returns entity index by its key. If such index doesn't exist, it is automatically created.
		 *
		 * @param entityIndexKey the key of the index to look up or create
		 * @return the index the key names, existing or newly created
		 * @throws IdentifierOverflowException when the index did not exist and the collection's index sequence has
		 *                                     handed out its last primary key
		 */
		@Nonnull
		@Override
		public EntityIndex getOrCreateIndex(@Nonnull EntityIndexKey entityIndexKey) {
			return EntityCollection.this.dataStoreBuffer.getOrCreateIndexForModification(
				entityIndexKey,
				eik ->
					// if storage container buffer doesn't have index in "dirty" memory - retrieve index from collection
					EntityCollection.this.indexes.computeIfAbsent(
						eik,
						eikAgain -> {
							final EntityIndex entityIndex;
							// an index born now observes only if the whole server does - see `Catalog#isUsageStatisticsTracked`
							final boolean tracked = EntityCollection.this.catalog.isUsageStatisticsTracked();
							// if index doesn't exist even there create new one
							if (eikAgain.type() == EntityIndexType.GLOBAL) {
								entityIndex = new GlobalEntityIndex(
									EntityCollection.this.getNextIndexPrimaryKey(),
									EntityCollection.this.getEntityType(),
									eikAgain,
									tracked,
									EntityCollection.this.getAttributeNormalizationResolver()
								);
							} else if (
								eikAgain.type() == EntityIndexType.REFERENCED_ENTITY_TYPE ||
									eikAgain.type() == EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE
							) {
								assertReferenceIndexPrerequisites(
									((String) Objects.requireNonNull(eikAgain.discriminator()))
								);
								entityIndex = new ReferencedTypeEntityIndex(
									EntityCollection.this.getNextIndexPrimaryKey(),
									EntityCollection.this.getEntityType(),
									eikAgain,
									tracked,
									EntityCollection.this.getAttributeNormalizationResolver()
								);
							} else if (eikAgain.type() == EntityIndexType.REFERENCED_ENTITY) {
								final String referenceName =
									((RepresentativeReferenceKey) Objects.requireNonNull(eikAgain.discriminator()))
										.referenceName();
								assertReferenceIndexPrerequisites(referenceName);
								assertPartitionObjectMayBeCreated(eikAgain, referenceName);
								entityIndex = new ReducedEntityIndex(
									EntityCollection.this.getNextIndexPrimaryKey(),
									EntityCollection.this.getEntityType(),
									eikAgain,
									tracked,
									EntityCollection.this.getAttributeNormalizationResolver()
								);
							} else if (eikAgain.type() == EntityIndexType.REFERENCED_GROUP_ENTITY) {
								assertReferenceIndexPrerequisites(
									((RepresentativeReferenceKey) Objects.requireNonNull(eikAgain.discriminator()))
										.referenceName()
								);
								entityIndex = new ReducedGroupEntityIndex(
									EntityCollection.this.getNextIndexPrimaryKey(),
									EntityCollection.this.getEntityType(),
									eikAgain,
									tracked,
									EntityCollection.this.getAttributeNormalizationResolver()
								);
							} else if (eikAgain.type() == EntityIndexType.REFERENCED_GROUP_HISTOGRAM) {
								assertReferenceIndexPrerequisites(
									((RepresentativeReferenceKey) Objects.requireNonNull(eikAgain.discriminator()))
										.referenceName()
								);
								// the histogram-only store of one group: no partition object, never advertised in the
								// group-type index, so no prerequisite beyond the reference itself
								entityIndex = new GroupHistogramEntityIndex(
									EntityCollection.this.getNextIndexPrimaryKey(),
									EntityCollection.this.getEntityType(),
									eikAgain,
									tracked
								);
							} else {
								throw new GenericEvitaInternalError("Unsupported entity index type: " + eikAgain.type());
							}

							// register index also in the map by primary key for fast access
							EntityCollection.this.indexesByPrimaryKey.put(entityIndex.getPrimaryKey(), entityIndex);

							// only the non-transactional (warm-up / bulk-load) path moves the count here. In a
							// transaction the map write lands in a diff layer a rollback would discard, so the count
							// is derived at commit instead - see `mergePopulation`. Counting in both places would
							// double-count every committed index.
							//
							// The test is "is a transaction bound to this thread", NOT "does the index map already
							// have a diff layer": `computeIfAbsent` is the inherited Map default, so this lambda runs
							// BEFORE the `put` that creates the layer. Asking the map would answer "no layer" for the
							// first index created in each transaction and leak exactly one count per rolled-back
							// transaction - which is what it did until this was corrected
							if (!Transaction.isTransactionAvailable()) {
								EntityCollection.this.indexPopulation.recordCreated(eikAgain);
							}

							return entityIndex;
						}
					)
			);
		}

		/**
		 * Returns entity index by its storage primary key and registers it in the "dirty" memory so that its
		 * modified storage parts are captured on flush. Returns `null` when no index with the given PK exists.
		 * Used by cross-entity mutation executors that modify indexes fetched by storage PK.
		 */
		@Nonnull
		@Override
		public EntityIndex getOrCreateIndexByPrimaryKey(int indexPrimaryKey) {
			return EntityCollection.this.dataStoreBuffer.getOrCreateIndexForModification(
				indexPrimaryKey,
				EntityCollection.this.indexesByPrimaryKey::get
			);
		}

		/**
		 * Returns existing index for passed `entityIndexKey` or returns null.
		 */
		@Nullable
		@Override
		public EntityIndex getIndexIfExists(@Nonnull EntityIndexKey entityIndexKey) {
			return EntityCollection.this.getIndexByKeyIfExists(entityIndexKey);
		}

		/**
		 * Returns entity index by its storage primary key, or null if not found. Used to resolve `int[]` storage PKs
		 * returned by `ReferencedTypeEntityIndex.getAllReferenceIndexes(int)` into actual `ReducedGroupEntityIndex` /
		 * `ReducedEntityIndex` instances. Satisfies both {@link IndexProvider#getIndexByPrimaryKeyIfExists(int)} and
		 * the inherited contract on {@link IndexMaintainer} (where the throwing
		 * {@link IndexMaintainer#getIndexByPrimaryKey(int)} default delegates to this method).
		 */
		@Nullable
		@Override
		public EntityIndex getIndexByPrimaryKeyIfExists(int indexPrimaryKey) {
			return EntityCollection.this.getIndexByPrimaryKeyIfExists(indexPrimaryKey);
		}

		/**
		 * Removes entity index by its key. If such index doesn't exist, exception is thrown.
		 *
		 * @throws IllegalArgumentException when entity index doesn't exist
		 */
		@Override
		public void removeIndex(@Nonnull EntityIndexKey entityIndexKey) {
			final EntityIndex removedIndex = EntityCollection.this.dataStoreBuffer.removeIndex(
				EntityCollection.this.catalog.getVersion(),
				entityIndexKey,
				eik -> {
					final EntityIndex index = Objects.requireNonNull(EntityCollection.this.indexes.remove(eik));
					// the mirror of the create above: inline outside a transaction, derived at commit within one
					if (!Transaction.isTransactionAvailable()) {
						EntityCollection.this.indexPopulation.recordRemoved(eik);
					}
					final EntityIndex indexByPk = EntityCollection.this.indexesByPrimaryKey.remove(index.getPrimaryKey());
					Assert.isPremiseValid(
						index == indexByPk,
						() -> new GenericEvitaInternalError(
							"Index by key " + eik + " and index by primary key " + index.getPrimaryKey() + " are not the same!"
						)
					);
					return index;
				}
			);
			if (removedIndex == null) {
				throw new GenericEvitaInternalError("Entity index for key " + entityIndexKey + " doesn't exists!");
			} else {
				ofNullable(getTransactionalLayerMaintainer())
					.ifPresent(removedIndex::removeTransactionalMemoryOfReferencedProducers);
			}
		}

		/**
		 * Installs the index under a primary key the index sequence of this collection has already handed out. The
		 * registration is the one {@link #getOrCreateIndex(EntityIndexKey)} performs for a newly created index - the
		 * dirty buffer, both index maps and, outside a transaction, the index counts - so the warm-up savepoint and the
		 * transactional diff layers revert it, and the commit merge derives the counts of a transaction from the key
		 * delta, exactly as they do for a minted index.
		 *
		 * The primary key may be one whose index was retired by {@link #removeIndex(EntityIndexKey)} in the same flush
		 * window: the retirement has already dropped it from both maps and both dirty maps, and the flush emits the
		 * removals reclaiming the retired footprint before the parts of the installed index.
		 *
		 * @throws GenericEvitaInternalError when a premise of {@link IndexMaintainer#installIndex} is violated
		 */
		@Nonnull
		@Override
		public EntityIndex installIndex(
			@Nonnull EntityIndexKey entityIndexKey,
			int primaryKey,
			@Nonnull IntFunction<EntityIndex> factory
		) {
			final int lastAssignedPrimaryKey = EntityCollection.this.indexPkSequence.get();
			Assert.isPremiseValid(
				primaryKey > 0 && primaryKey <= lastAssignedPrimaryKey,
				() -> installRefusal(
					entityIndexKey, primaryKey,
					"the index sequence has handed out primary keys up to " + lastAssignedPrimaryKey + " only!"
				)
			);
			Assert.isPremiseValid(
				EntityCollection.this.getIndexByKeyIfExists(entityIndexKey) == null,
				() -> installRefusal(entityIndexKey, primaryKey, "an index is already registered under its key!")
			);
			final EntityIndex indexUnderPrimaryKey = EntityCollection.this.getIndexByPrimaryKeyIfExists(primaryKey);
			Assert.isPremiseValid(
				indexUnderPrimaryKey == null,
				() -> installRefusal(
					entityIndexKey, primaryKey,
					"index `" + Objects.requireNonNull(indexUnderPrimaryKey).getIndexKey() + "` is already registered " +
						"under that primary key!"
				)
			);
			return EntityCollection.this.dataStoreBuffer.getOrCreateIndexForModification(
				entityIndexKey,
				eik -> {
					final EntityIndex entityIndex = factory.apply(primaryKey);
					Assert.isPremiseValid(
						entityIndex.getPrimaryKey() == primaryKey && eik.equals(entityIndex.getIndexKey()),
						() -> installRefusal(
							eik, primaryKey,
							"the factory created index `" + entityIndex.getIndexKey() + "` with primary key " +
								entityIndex.getPrimaryKey() + "!"
						)
					);
					// both absences were verified above, so these puts register the index rather than replace one
					EntityCollection.this.indexes.put(eik, entityIndex);
					EntityCollection.this.indexesByPrimaryKey.put(primaryKey, entityIndex);
					// counted inline outside a transaction only, for the reason `getOrCreateIndex` gives
					if (!Transaction.isTransactionAvailable()) {
						EntityCollection.this.indexPopulation.recordCreated(eik);
					}
					return entityIndex;
				}
			);
		}

		/**
		 * Creates the error refusing to install an index - see {@link #installIndex}. Called only when the
		 * installation is refused, so the valid path builds no message.
		 *
		 * @param entityIndexKey the key of the index being installed
		 * @param primaryKey     the primary key the index was to be installed under
		 * @param reason         why it cannot be installed, completing the message
		 * @return the error to throw
		 */
		@Nonnull
		private GenericEvitaInternalError installRefusal(
			@Nonnull EntityIndexKey entityIndexKey,
			int primaryKey,
			@Nonnull String reason
		) {
			return new GenericEvitaInternalError(
				"Entity index `" + entityIndexKey + "` cannot be installed under primary key " + primaryKey +
					" in collection `" + getEntityType() + "` - " + reason
			);
		}

		/**
		 * Hands out the next primary key of the index sequence of this collection - the very sequence
		 * {@link #getOrCreateIndex(EntityIndexKey)} mints from, so a partition keeps the primary key it gets here when
		 * an index object is installed for it later.
		 *
		 * @throws IdentifierOverflowException when the index sequence has handed out its last primary key
		 */
		@Override
		public int allocatePartitionPrimaryKey() {
			return EntityCollection.this.getNextIndexPrimaryKey();
		}

		/**
		 * Returns the current entity schema for this collection. Used by mutation executors to look up
		 * `ReferenceSchemaContract` for the reference being modified.
		 */
		@Nonnull
		@Override
		public EntitySchema getEntitySchema() {
			return EntityCollection.this.getInternalSchema();
		}

		/**
		 * Returns the facet expression trigger for the given reference name, dependency type, and scope.
		 * Delegates to the catalog's {@link CatalogExpressionTriggerRegistry#getLocalTrigger} which stores
		 * one facet trigger per `(ownerEntityType, referenceName, scope)` triple.
		 */
		@Nullable
		@Override
		public FacetExpressionTrigger getFacetTrigger(
			@Nonnull String referenceName,
			@Nonnull DependencyType dependencyType,
			@Nonnull Scope scope
		) {
			return EntityCollection.this.catalog.getExpressionTriggerRegistry()
				.getLocalTrigger(EntityCollection.this.getEntityType(), referenceName, scope);
		}

		/**
		 * Evaluates a {@link FilterBy} constraint against this collection's `GlobalEntityIndex` for the specified
		 * scope and returns the matching entity PK bitmap. Uses the full query planning infrastructure
		 * (`FilterByVisitor` + `Formula`) to evaluate the filter.
		 *
		 * The session is used when available (normal session execution) for cache analysis but is **not required** —
		 * during WAL replay (trunk incorporation) no session exists and the evaluation proceeds without caching.
		 *
		 * @param filterBy the filter constraint to evaluate (typically a parameterized expression from a trigger)
		 * @param scope    the scope whose `GlobalEntityIndex` should be queried
		 * @return bitmap of entity primary keys matching the filter, never null (may be empty)
		 */
		@Nonnull
		@Override
		public Bitmap evaluateFilter(@Nonnull FilterBy filterBy, @Nonnull Scope scope) {
			// inject EntityScope into the filter so that EvitaRequest.getScopes() returns the correct scope;
			// without this, nested constraint processing (e.g., ReferenceHaving translator) would default to
			// LIVE scope and look up wrong indexes when evaluating ARCHIVED entities
			final FilterConstraint[] originalChildren = filterBy.getChildren();
			final FilterConstraint[] scopedChildren = new FilterConstraint[originalChildren.length + 1];
			scopedChildren[0] = scope(scope);
			System.arraycopy(originalChildren, 0, scopedChildren, 1, originalChildren.length);
			final FilterBy scopedFilterBy = new FilterBy(scopedChildren);

			final EvitaRequest evitaRequest = new EvitaRequest(
				Query.query(
					collection(EntityCollection.this.getEntityType()),
					scopedFilterBy
				),
				OffsetDateTime.now(),
				EntityReference.class,
				null
			);
			// use session-optional QueryPlanningContext — session may be null during WAL replay; the evaluation is
			// a part of the write, not a query, so neither the context nor its nested queries record any schema
			// capability request
			final QueryPlanningContext queryContext = new QueryPlanningContext(
				EntityCollection.this.catalog,
				EntityCollection.this,
				this.session,
				evitaRequest,
				EntityCollection.this.indexes,
				EntityCollection.this.indexesByPrimaryKey,
				EntityCollection.this.cacheSupervisor
			);
			// a scope this collection holds no entity of has nothing to match - the expression is not planned there,
			// a write must not depend on whether the expression could be evaluated in a scope with no entities
			if (queryContext.getGlobalEntityIndexIfExists(EntityCollection.this.getEntityType(), scope).isEmpty()) {
				return EmptyBitmap.INSTANCE;
			}
			final Set<Scope> requestedScopes = EnumSet.of(scope);
			final Formula formula = FilterByVisitor.createFormulaForTheFilter(
				queryContext,
				requestedScopes,
				scopedFilterBy,
				EntityCollection.this.getEntityType(),
				() -> "Evaluating conditional facet expression"
			);
			return formula.compute();
		}

		/**
		 * Returns the local histogram triggers for the given reference name and scope.
		 */
		@Nonnull
		@Override
		public Collection<HistogramExpressionTrigger> getHistogramTriggers(
			@Nonnull String referenceName,
			@Nonnull Scope scope
		) {
			return EntityCollection.this.catalog.getExpressionTriggerRegistry()
				.getLocalHistogramTriggers(EntityCollection.this.getEntityType(), referenceName, scope);
		}

		/**
		 * Returns the {@link FilterIndex} for a source attribute on another entity type's
		 * `GlobalEntityIndex`. Used for cross-collection value resolution in histogram processing.
		 */
		@Nullable
		@Override
		public FilterIndex getSourceFilterIndex(
			@Nonnull String entityType,
			@Nonnull String attributeName,
			@Nullable Locale locale,
			@Nonnull Scope scope
		) {
			final EntityCollection sourceCollection = EntityCollection.this.catalog
				.getCollectionForEntityOrThrowException(entityType);
			final EntityIndex globalIndex = sourceCollection.getIndexByKeyIfExists(
				new EntityIndexKey(EntityIndexType.GLOBAL, scope)
			);
			if (globalIndex == null) {
				return null;
			}
			return globalIndex.getFilterIndex(
				new AttributeIndexKey(null, attributeName, locale)
			);
		}

		/**
		 * Returns locales declared in the entity schema of the given entity type.
		 */
		@Nonnull
		@Override
		public Set<Locale> getEntitySchemaLocales(@Nonnull String entityType) {
			final EntityCollection sourceCollection = EntityCollection.this.catalog
				.getCollectionForEntityOrThrowException(entityType);
			return sourceCollection.getInternalSchema().getLocales();
		}

		/**
		 * Refuses to create the index object of a partition of a reference whose partitions may be virtual in the key's
		 * scope. Such a partition with a single owner is a registry row and nothing else, and one gaining its second
		 * owner receives its index object under the primary key its row carries (see
		 * `EntityIndexLocalMutationExecutor#installPartitionObject`) - a generic creation here would mint the object
		 * under a second primary key. Only the creation is refused; an index object that already exists is still
		 * returned.
		 *
		 * @param partitionKey  the key of the partition about to be created
		 * @param referenceName the reference of the partition
		 * @throws GenericEvitaInternalError when the partitions of the reference may be virtual in the key's scope
		 */
		private void assertPartitionObjectMayBeCreated(
			@Nonnull EntityIndexKey partitionKey,
			@Nonnull String referenceName
		) {
			if (
				VirtualReferencePartitionWriter.isWrittenVirtually(
					EntityCollection.this.getSchema().getReferenceOrThrowException(referenceName),
					partitionKey.scope()
				)
			) {
				throw new GenericEvitaInternalError(
					"Collection `" + getEntityType() + "` writes the single-owner partitions of reference `" +
						referenceName + "` in scope `" + partitionKey.scope() + "` virtually - the index object of " +
						"partition `" + partitionKey + "` must not be created!"
				);
			}
		}

		/**
		 * Ensures that the reference index prerequisites are satisfied before proceeding.
		 * Verifies the existence of a global index and the presence of the specified reference in the entity schema.
		 *
		 * @param referenceName the name of the reference to check in the schema; must not be null
		 */
		private void assertReferenceIndexPrerequisites(@Nonnull String referenceName) {
			final EntityIndex globalIndex = getIndexIfExists(new EntityIndexKey(EntityIndexType.GLOBAL));
			Assert.isPremiseValid(
				globalIndex instanceof GlobalEntityIndex,
				"When a reduced index is created global one must already exist!"
			);
			// check that the reference exists in the schema
			EntityCollection.this
				.getSchema()
				.getReferenceOrThrowException(referenceName);
		}

	}

	/**
	 * The {@link IndexMutationTarget} of one dispatch of index mutations, see {@link #applyIndexMutations}. It is an
	 * {@link EntityIndexMaintainer} carrying the session of the dispatch, which also records the key of every histogram
	 * store of a group ({@link GroupHistogramEntityIndex}) the dispatch registers for modification, and drops the
	 * stores the dispatch left empty once it ends - the local executor drops the indexes a local mutation empties the
	 * same way, but a dispatch never reaches it.
	 *
	 * A new instance serves each dispatch: the collection, and with it its shared maintainer, is one object for every
	 * session writing into it, so a record kept there would be shared by concurrent dispatches.
	 */
	final class DispatchMaintainer extends EntityIndexMaintainer {
		/**
		 * The keys of the histogram stores the dispatch registered for modification, created with the first one.
		 */
		@Nullable private Set<EntityIndexKey> touchedGroupHistogramStores;

		/**
		 * Creates the maintainer of one dispatch.
		 *
		 * @param session the session of the dispatch, or `null` during WAL replay
		 */
		DispatchMaintainer(@Nullable EvitaSessionContract session) {
			setSession(session);
		}

		/**
		 * Also records the key when it names the histogram store of a group, so that
		 * {@link #dropEmptiedGroupHistogramStores} drops the store if the dispatch leaves it empty.
		 */
		@Nonnull
		@Override
		public EntityIndex getOrCreateIndex(@Nonnull EntityIndexKey entityIndexKey) {
			final EntityIndex index = super.getOrCreateIndex(entityIndexKey);
			if (entityIndexKey.type() == EntityIndexType.REFERENCED_GROUP_HISTOGRAM) {
				if (this.touchedGroupHistogramStores == null) {
					this.touchedGroupHistogramStores = CollectionUtils.createHashSet(4);
				}
				this.touchedGroupHistogramStores.add(entityIndexKey);
			}
			return index;
		}

		/**
		 * Drops every recorded histogram store that holds no value any more and forgets the records. A store the
		 * dispatch filled again after emptying it is kept.
		 */
		void dropEmptiedGroupHistogramStores() {
			if (this.touchedGroupHistogramStores != null) {
				for (final EntityIndexKey storeKey : this.touchedGroupHistogramStores) {
					final EntityIndex store = getIndexIfExists(storeKey);
					if (store != null && store.isEmpty()) {
						removeIndex(storeKey);
					}
				}
				this.touchedGroupHistogramStores = null;
			}
		}

	}

	/**
	 * A private class that implements the HeaderInfoSupplier interface.
	 * It provides information about the header of an EntityCollection.
	 */
	private class EntityCollectionHeaderInfoSupplier implements HeaderInfoSupplier {

		@Override
		public int getLastAssignedPrimaryKey() {
			return EntityCollection.this.pkSequence.get();
		}

		@Override
		public int getLastAssignedIndexKey() {
			return EntityCollection.this.indexPkSequence.get();
		}

		@Override
		public int getLastAssignedInternalPriceId() {
			return EntityCollection.this.pricePkSequence.get();
		}

		@Nonnull
		@Override
		public OptionalInt getGlobalIndexPrimaryKey() {
			return ofNullable(EntityCollection.this.indexes.get(new EntityIndexKey(EntityIndexType.GLOBAL, Scope.LIVE)))
				.map(it -> OptionalInt.of(it.getPrimaryKey()))
				.orElseGet(OptionalInt::empty);
		}

		@Nonnull
		@Override
		public List<Integer> getIndexPrimaryKeys() {
			// read the keys of the by-primary-key view rather than walking the index forest and re-deriving them: those
			// keys ARE the primary keys, already boxed, so this costs one array copy instead of a walk that unboxes and
			// re-boxes every index. This runs on every flush of every collection, alongside the commit merge that was
			// itself made proportional to the transaction
			return new ArrayList<>(EntityCollection.this.indexesByPrimaryKey.keySet());
		}
	}

	/**
	 * The EntityCollectionHeaderWithCollection record encapsulates both an EntityCollectionHeader and an EntityCollection.
	 * It's used to detect whether it's needed to replace collection instance in the catalog index.
	 */
	public record EntityCollectionHeaderWithCollection(
		@Nonnull EntityCollectionHeader header,
		@Nonnull EntityCollection collection,
		boolean changeOccurred
	) {}

	/**
	 * Represents a tuple containing two mappings related to entity indexes.
	 * This class is primarily used to aggregate and organize entity index data.
	 *
	 * The `indexes` map associates {@link EntityIndexKey} objects with corresponding {@link EntityIndex} instances.
	 * The `indexesByPk` map ties primary key integers to their respective {@link EntityIndex} instances.
	 */
	private record IndexTuple(
		@Nonnull Map<EntityIndexKey, EntityIndex> indexes,
		@Nonnull Map<Integer, EntityIndex> indexesByPk,
		@Nonnull IndexPopulation indexPopulation
	) {
	}
}
