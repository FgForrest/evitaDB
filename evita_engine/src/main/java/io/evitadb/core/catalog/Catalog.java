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

package io.evitadb.core.catalog;

import io.evitadb.api.CatalogVersionPin;
import io.evitadb.api.CatalogContract;
import io.evitadb.api.CatalogState;
import io.evitadb.api.exception.IndexNotFoundException;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.schema.GlobalAttributeSchemaContract;
import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.api.statistics.CatalogIdentity;
import io.evitadb.api.statistics.CatalogStatistics;
import io.evitadb.api.statistics.CatalogStatisticsComponent;
import io.evitadb.api.statistics.CollectionRecordCounts;
import io.evitadb.api.statistics.CollectionsInfo;
import io.evitadb.api.statistics.CollectionsInfo.CollectionInfo;
import io.evitadb.api.statistics.CommitPipelineStatistics;
import io.evitadb.api.statistics.ComponentAvailability;
import io.evitadb.api.statistics.HistoryStatistics;
import io.evitadb.api.statistics.IndexBrowseCriteria;
import io.evitadb.api.statistics.IndexBrowseResult;
import io.evitadb.api.statistics.IndexDetail;
import io.evitadb.api.statistics.IndexSummaryStatistics;
import io.evitadb.api.statistics.RecordCounts;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics;
import io.evitadb.api.statistics.SessionStatistics;
import io.evitadb.api.statistics.StorageCompositionStatistics;
import io.evitadb.api.statistics.VolatileStateStatistics;
import io.evitadb.api.CommitProgressRecord;
import io.evitadb.api.EntityCollectionContract;
import io.evitadb.api.EvitaContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.StorageOptions;
import io.evitadb.api.exception.CatalogNotAliveException;
import io.evitadb.api.exception.CollectionNotFoundException;
import io.evitadb.api.exception.ConcurrentSchemaUpdateException;
import io.evitadb.api.exception.ConflictingEngineMutationException;
import io.evitadb.api.exception.InstanceTerminatedException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.exception.SchemaAlteringException;
import io.evitadb.api.exception.SchemaNotFoundException;
import io.evitadb.api.exception.TemporalDataNotAvailableException;
import io.evitadb.api.exception.TransactionException;
import io.evitadb.api.exception.TransactionTimedOutException;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.observability.trace.TracingContext;
import io.evitadb.api.proxy.ProxyFactory;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.EngineMutation;
import io.evitadb.api.requestResponse.mutation.Mutation;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.AttributeNamespaceValidator;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.CatalogSchemaDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.analysis.AnalyzerWalkthrough;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.api.requestResponse.schema.dto.ReflectedReferenceSchema;
import io.evitadb.api.requestResponse.schema.mutation.CatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.CatalogSchemaMutation.CatalogSchemaWithImpactOnEntitySchemas;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.LocalEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.GlobalAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.ModifyAttributeSchemaTypeMutation;
import io.evitadb.api.requestResponse.schema.mutation.attribute.RemoveAttributeSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.TimeFlow;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.task.ServerTask;
import io.evitadb.comparator.CollationKeyCache;
import io.evitadb.core.Evita;
import io.evitadb.core.buffer.DataStoreChanges;
import io.evitadb.core.buffer.DataStoreMemoryBuffer;
import io.evitadb.core.buffer.TransactionalDataStoreMemoryBuffer;
import io.evitadb.core.buffer.TrappedChanges;
import io.evitadb.core.buffer.WarmUpDataStoreMemoryBuffer;
import io.evitadb.core.cache.CacheSupervisor;
import io.evitadb.core.catalog.ReflectionChainValidator.ReflectionChains;
import io.evitadb.core.catalog.ReflectedReferenceBinder.BindingMode;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.collection.EntityCollection.EntityCollectionHeaderWithCollection;
import io.evitadb.core.exception.StorageImplementationNotFoundException;
import io.evitadb.core.exception.CatalogUnpublishableException;
import io.evitadb.core.executor.ObservableExecutorService;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.expression.trigger.FacetExpressionTriggerFactory;
import io.evitadb.core.expression.trigger.HistogramExpressionTriggerFactory;
import io.evitadb.core.expression.trigger.IndexingExpressionInputValidator;
import io.evitadb.core.management.FileManagementService;
import io.evitadb.core.query.AttributeSchemaAccessor;
import io.evitadb.core.query.QueryPlan;
import io.evitadb.core.query.QueryPlanner;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.sequence.SequenceService;
import io.evitadb.core.sequence.SequenceType;
import io.evitadb.core.session.SessionRegistry;
import io.evitadb.core.traffic.TrafficRecordingEngine;
import io.evitadb.core.traffic.TrafficRecordingEngine.MutationApplicationRecord;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.TransactionManager;
import io.evitadb.core.transaction.TransactionManager.ProcessResult;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.core.transaction.memory.TransactionalLayerProducer;
import io.evitadb.core.transaction.memory.TransactionalObjectVersion;
import io.evitadb.dataType.PaginatedList;
import io.evitadb.dataType.Scope;
import io.evitadb.dataType.set.LazyHashSet;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.function.Functions;
import io.evitadb.index.CatalogIndex;
import io.evitadb.index.CatalogIndexKey;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.EntityTypeClassifierResolver;
import io.evitadb.index.IndexMaintainer;
import io.evitadb.index.analysis.AnalysisStepRegistry;
import io.evitadb.index.analysis.AttributeNormalizationPolicy;
import io.evitadb.index.analysis.AttributeNormalizationPolicyHeapSize;
import io.evitadb.index.analysis.AttributeNormalizationReconciler;
import io.evitadb.index.analysis.AttributeNormalizationResolver;
import io.evitadb.index.analysis.BuiltWithAttributeNormalizationResolver;
import io.evitadb.index.attribute.GlobalUniqueIndex;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerBehaviourCheck;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerBehaviourCheck.SessionChecks;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerRegistry;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerValidator;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerWalkthrough;
import io.evitadb.index.fulltext.typo.FulltextTypoParameters;
import io.evitadb.index.map.MapChanges;
import io.evitadb.index.map.TransactionalMap;
import io.evitadb.core.expression.trigger.ExpressionIndexTrigger;
import io.evitadb.index.mutation.local.EntityIndexLocalMutationExecutor;
import io.evitadb.index.mutation.local.MissingHistogramValueBehavior;
import io.evitadb.index.reference.TransactionalReference;
import io.evitadb.index.usage.SchemaCapabilityUsageProjection;
import io.evitadb.index.usage.SchemaCapabilityUsageRegistry;
import io.evitadb.spi.export.ExportService;
import io.evitadb.spi.store.catalog.exception.PersistenceServiceClosed;
import io.evitadb.spi.store.catalog.header.model.CatalogHeader;
import io.evitadb.spi.store.catalog.header.model.CollectionReference;
import io.evitadb.spi.store.catalog.header.model.EntityCollectionHeader;
import io.evitadb.spi.store.catalog.persistence.CatalogFragmentationSnapshot;
import io.evitadb.spi.store.catalog.persistence.CatalogHandoverFailedException;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceService;
import io.evitadb.spi.store.catalog.persistence.DurabilitySnapshot;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceServiceFactory;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceServiceFactory.CatalogFolderAllocator;
import io.evitadb.spi.store.catalog.persistence.CatalogPersistenceServiceFactory.FileIdCarrier;
import io.evitadb.spi.store.catalog.persistence.CatalogStorageFootprint;
import io.evitadb.spi.store.catalog.persistence.CatalogStoragePartPersistenceService;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService;
import io.evitadb.spi.store.catalog.persistence.StorageDescriptor;
import io.evitadb.spi.store.catalog.persistence.StoragePartPersistenceService;
import io.evitadb.spi.store.catalog.persistence.VolatileDataFootprint;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.AttributeIndexKey;
import io.evitadb.spi.store.catalog.persistence.storageParts.index.GlobalAttributeNormalizationStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.CatalogSchemaStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.schema.EntitySchemaStoragePart;
import io.evitadb.spi.store.catalog.shared.model.LogRecordReference;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.spi.store.engine.model.CatalogFolderId;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import io.evitadb.utils.IOUtils;
import io.evitadb.utils.StringUtils;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.ThreadSafe;
import java.io.Serializable;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import static io.evitadb.core.transaction.Transaction.isTransactionAvailable;
import static io.evitadb.utils.CollectionUtils.createHashMap;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * The engine's implementation of {@link CatalogContract} - the in-memory catalog itself: its schema, its
 * {@link EntityCollection}s, its catalog-wide indexes and the persistence service that stores them.
 *
 * **An instance is bound to one catalog state and is replaced rather than mutated when that state changes.**
 * {@link #goLive()} does not turn this instance transactional; it publishes an ALIVE bootstrap record and returns
 * a **new** instance that shares these indexes, and every committed transaction likewise produces a successor
 * through {@link TransactionalLayerProducer}. The engine state names exactly one of them at a time, and the one it
 * stopped naming is terminated.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@Slf4j
@ThreadSafe
public final class Catalog
	implements CatalogContract,
	CatalogConsumersListener,
	TransactionalLayerProducer<DataStoreChanges, Catalog>,
	EntityTypeClassifierResolver
{
	/**
	 * Per-thread stack of batch frames collecting entity types whose expression trigger registry
	 * must be rebuilt once the current `updateSchema(...)` batch finishes. While a frame is on
	 * the stack, `entitySchemaUpdated` / `entitySchemaRemoved` append the affected entity type to
	 * the topmost frame instead of rebuilding immediately — cross-entity trigger validation
	 * (e.g. histogram value expressions referencing attributes on other entities) thus only sees
	 * the final, consistent schema at the end of the batch.
	 *
	 * Nesting is supported: the recursive `updateSchema` call right after a catalog mutation (which
	 * applies the `ModifyEntitySchemaMutation`s it cascades) pushes its own frame and drains it before
	 * returning, so outer / inner frames never interfere.
	 *
	 * The warm-up flush a collection-level DDL operation runs mid-batch reads every frame on the stack and is skipped
	 * while one of their entity types does not build its triggers. In a warming-up catalog a refused drain raises the
	 * unpublishable barrier.
	 */
	private static final ThreadLocal<Deque<Set<String>>> PENDING_TRIGGER_REBUILDS =
		ThreadLocal.withInitial(ArrayDeque::new);
	/**
	 * The answer for a catalog no session has ever been opened against - its session registry is created lazily and
	 * therefore does not exist yet. Three zeroes is the truthful reading of that state, not a missing measurement.
	 */
	private static final SessionStatistics NO_ACTIVE_SESSIONS = new SessionStatistics(0, 0, 0);
	/** Number of deferred attempts before logging that automatic deactivation is still waiting. */
	private static final int DEACTIVATION_ATTEMPTS_BEFORE_WARNING = 5;
	/** Initial delay between attempts to deactivate an unpublishable catalog. */
	private static final long INITIAL_DEACTIVATION_RETRY_DELAY_MILLIS = 200L;
	/**
	 * Maximum delay between attempts to deactivate an unpublishable catalog; the attempts have no count limit,
	 * because a conflicting mutation holds the catalog's conflict key for as long as it runs.
	 */
	private static final long MAX_DEACTIVATION_RETRY_DELAY_MILLIS = 3_200L;
	/**
	 * The bit of {@link #warmUpFlushState} the termination of a warming-up instance sets. The bits below it count the
	 * warm-up flushes in progress.
	 */
	private static final int WARM_UP_TERMINATION_BEGUN = 1 << 30;

	@Getter private final long id = TransactionalObjectVersion.SEQUENCE.nextId();
	/**
	 * Contains information about version of the catalog which corresponds to transaction commit sequence number.
	 */
	private final TransactionalReference<Long> versionId;
	/**
	 * CatalogIndex factory implementation.
	 */
	@Getter
	private final IndexMaintainer<CatalogIndexKey, CatalogIndex> catalogIndexMaintainer = new CatalogIndexMaintainerImpl();
	/**
	 * Memory store for catalogs.
	 */
	private final TransactionalMap<String, EntityCollection> entityCollections;
	/**
	 * Contains index of {@link EntityCollection} indexed by their primary keys.
	 */
	private final TransactionalMap<Integer, EntityCollection> entityCollectionsByPrimaryKey;
	/**
	 * Contains index of {@link EntitySchemaContract} indexed by their {@link EntitySchemaContract#getName()}.
	 */
	private final TransactionalMap<String, EntitySchemaContract> entitySchemaIndex;
	/**
	 * Service containing I/O related methods.
	 *
	 * Exposed so that a test driving a real engine can reach the storage layer's own seams - forcing an owed
	 * checkpoint, draining the write-ahead log - instead of polling the filesystem until the background work
	 * happens to have run. Nothing in production reads it through the getter; every engine path that needs the
	 * persistence service already holds it directly.
	 */
	@Getter
	private final CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> persistenceService;
	/**
	 * This instance is used to cover changes in transactional memory and persistent storage reference.
	 *
	 * @see TransactionalDataStoreMemoryBuffer documentation
	 */
	private final DataStoreMemoryBuffer dataStoreBuffer;
	/**
	 * This field contains flag with TRUE value if catalog is being switched to {@link CatalogState#ALIVE} state.
	 */
	private final AtomicBoolean goingLive = new AtomicBoolean();
	/**
	 * Supervisor that analyses the formula trees and extra-result computers of each query for reuse.
	 */
	private final CacheSupervisor cacheSupervisor;
	/**
	 * Contains sequence that allows automatic assigning monotonic primary keys to the entity collections.
	 */
	private final AtomicInteger entityTypeSequence;
	/**
	 * Contains catalog configuration.
	 */
	private final TransactionalReference<CatalogSchemaDecorator> schema;
	/**
	 * Catalog-level inverted index mapping mutated entity types to expression-based index triggers that depend
	 * on their data. Rebuilt when entity schemas change. Consulted during post-processing of mutations to
	 * discover which cross-entity triggers need to fire.
	 *
	 * Follows the same copy-on-write immutability principle as {@link #schema}: within a transaction,
	 * `set()` writes to the transactional layer; outside, it writes directly to the `AtomicReference`.
	 *
	 * @see CatalogExpressionTriggerRegistry
	 */
	private final TransactionalReference<CatalogExpressionTriggerRegistry> expressionTriggerRegistry;
	/**
	 * Contains unique catalog id that doesn't change with catalog schema changes - such as renaming.
	 * The id is assigned to the catalog when it is created and never changes.
	 */
	@Nonnull @Getter
	private final UUID catalogId;
	/**
	 * Indicates state in which Catalog operates.
	 *
	 * @see CatalogState
	 */
	private final CatalogState state;
	/**
	 * Indicates whether the catalog is read-only. If TRUE, no mutations are allowed.
	 */
	private final AtomicBoolean readOnly = new AtomicBoolean(false);
	/**
	 * Contains reference to the main catalog index that allows fast lookups for entities across all types.
	 */
	private final CatalogIndex catalogIndex;
	/**
	 * Isolated sequence service for this catalog.
	 */
	private final SequenceService sequenceService = new SequenceService();
	/**
	 * Contains reference to the proxy factory that is used to create proxies for the entities.
	 */
	private final ProxyFactory proxyFactory;
	/**
	 * Reference to the current {@link EvitaConfiguration} settings.
	 */
	private final EvitaConfiguration evitaConfiguration;
	/**
	 * What a write in this catalog does when it must withdraw a reference-histogram value the index does not hold for
	 * the entity. The engine resolves it once when it starts and hands it to the catalog it creates or loads; every
	 * later version of the catalog copies it from the version before, so it cannot change under a running catalog.
	 */
	@Nonnull private final MissingHistogramValueBehavior missingHistogramValueBehavior;
	/**
	 * Reference to the engine this catalog belongs to. Held only for the state the engine owns *about* this catalog
	 * but does not store in it - today that is the session registry, which is created lazily on the first session and
	 * therefore cannot be handed to the constructor. It is carried across catalog generations like the transaction
	 * manager is, because it identifies the engine and not the version.
	 */
	private final Evita evita;
	/**
	 * Reference to the shared transactional executor service that provides carrier threads for transaction processing.
	 */
	private final ObservableExecutorService transactionalExecutor;
	/**
	 * Reference to the shared executor service that provides carrier threads for transaction processing.
	 */
	private final Scheduler scheduler;
	/**
	 * Callback function that allows to propagate reference to the new catalog version to the {@link Evita}
	 * instance that is referring to the current version of the catalog.
	 */
	private final Consumer<Catalog> newCatalogVersionConsumer;
	/**
	 * Provides access to the entity schema in the catalog.
	 */
	@Getter private final CatalogEntitySchemaAccessor entitySchemaAccessor = new CatalogEntitySchemaAccessor();
	/**
	 * Transaction manager used for processing the transactions.
	 */
	@Getter private final TransactionManager transactionManager;
	/**
	 * Traffic recorder used for recording the traffic in the catalog.
	 */
	@Getter private final TrafficRecordingEngine trafficRecordingEngine;
	/**
	 * Contains reference to the archived catalog index that allows fast lookups for entities across all types.
	 *
	 * The archived index is initialized lazily on the first archived-scope access (see
	 * {@link #getCatalogIndex(Scope)}). It is held in an {@link AtomicReference} so that the lazy
	 * transition is safe against concurrent read queries - the reference stays {@code null} until the
	 * first archived-scope query, which preserves the "null means no archived data" semantics relied
	 * upon by the copy and persistence paths.
	 */
	private final AtomicReference<CatalogIndex> archiveCatalogIndex = new AtomicReference<>();
	/**
	 * The catalog-level twin of {@link EntityCollection#getUsageRegistry()}: it counts the capabilities of the
	 * attributes the **catalog schema** declares, which is where a globally-unique attribute's numbers belong. A query
	 * that names no collection resolves its attributes against the catalog schema and is served by the
	 * {@link GlobalUniqueIndex} inside {@link CatalogIndex}, so neither its request nor the
	 * maintenance an upsert pays for that index can be attributed to any single collection.
	 *
	 * **It holds exactly what this catalog physically maintains, and nothing else** - the `FILTERABLE` and `UNIQUE`
	 * of a `uniqueGlobally()` attribute, which is what its global unique index costs. Both recording sides are held
	 * to that: {@link EntityIndexLocalMutationExecutor#reportAttributeTouched} files
	 * only those two here, and {@link AttributeSchemaAccessor#recordRequestedTraits} drops a
	 * collection-less `SORTABLE` request rather than minting a row whose maintenance count could never leave zero. A
	 * sortable global attribute's sort index belongs to each collection declaring it, and is counted there.
	 *
	 * Its three properties are those of the collection-level registry, for the same reasons stated there:
	 * non-transactional shared telemetry, **carried by reference across catalog versions** (only a brand-new catalog
	 * and one loaded from disk mint their own, which is what makes the counts "since catalog load"), and pruned when
	 * this catalog adopts a new catalog schema version - see {@link #exchangeCatalogSchema(CatalogSchemaContract,
	 * CatalogSchema)}.
	 */
	@Nonnull private final SchemaCapabilityUsageRegistry usageRegistry;
	/**
	 * The analyzers this catalog's fulltext indexes are built and read back with: one registry per catalog, so that
	 * every collection shares the analyzer instances of a language rather than each building its own chain.
	 *
	 * **Carried by reference across catalog versions** - a commit, going live and a rename all hand it on - because the
	 * instances it holds are stateless chains with no versioned content, and a fresh registry per commit would rebuild
	 * every chain on the next write. Only a brand-new catalog and one loaded from disk mint their own. It is closed by
	 * {@link #terminate()}, together with the persistence service that shares its lifetime: a Lucene analyzer keeps its
	 * per-thread stream components reachable until it is closed.
	 */
	@Nonnull private final FulltextAnalyzerRegistry fulltextAnalyzerRegistry;
	/** Immutable providers and compiled functions shared across this catalog's snapshots. */
	@Nonnull private final AnalysisStepRegistry analysisStepRegistry;
	/**
	 * Built-with step lists of the global attributes, keyed by attribute name: the normalization that the String keys
	 * already stored for each global attribute were built with. The catalog's global unique trees (both scopes) and
	 * every collection that adopted the global attribute key their Strings with this one row, so that a value has the
	 * same key in all of them. Resolvers are built from it on demand (see {@link #getAttributeNormalizationResolver()});
	 * a missing name means type-level NFD.
	 *
	 * **Deliberately not part of the schema.** The schema holds the declaration and this map holds what the existing
	 * keys were built with, and the two differ once a populated attribute changes its declaration: the change is
	 * accepted, but stored keys cannot be rebuilt until reindexing exists (#409), so the row keeps the old steps and a
	 * warning is logged. An attribute without keys adopts the declaration at once. Whether an attribute held keys at its
	 * last schema change is a fact about the data rather than the schema - kept in the schema, the row would either
	 * replace the declaration the schema must report, or expose index state through every external API and client
	 * schema cache.
	 *
	 * The rows change only in `reconcileGlobalNormalization` during a schema change, never on a write. They are
	 * therefore transactional and roll back with a failed schema batch, and WAL replay, which carries only the
	 * declarations, reaches the same rows from the replayed mutation and the index state. They persist in
	 * {@link GlobalAttributeNormalizationStoragePart}, which loads before any value tree. The counterpart for local and
	 * reference attributes is the collection's {@link EntityCollection#getNormalizationPolicy()}.
	 */
	@Nonnull private final TransactionalReference<Map<String, List<AnalysisStep>>> globalAttributeNormalizationRows;
	/**
	 * Last persisted schema version of the catalog.
	 */
	private long lastPersistedSchemaVersion;
	/**
	 * Set when a warm-up schema batch failed and the write of the catalog schema it restored failed too. The newest
	 * catalog schema part in the catalog file may then be one the batch itself wrote - a cascade writes one - which no
	 * publication probe validated and which the next bootstrap record would publish. {@link #flush()} and
	 * {@link #terminateInternally()} therefore write the in-memory schema - the one their probes validate - before
	 * they publish ({@link #bufferCurrentSchema()}). Any later successful write of the catalog schema part clears it,
	 * because the newest part then equals memory again. Volatile, because the batch fails on the thread applying it
	 * while the publication runs on the thread closing the session or terminating the catalog.
	 */
	private volatile boolean restoredSchemaUnbuffered;
	/**
	 * Chains, outer reflection names and collection names in the warm-up schema most recently taken for publication.
	 * Warm-up writes change schemas in place, so the chain checks need a separate baseline for following renames.
	 * Set at load, carried over to a new instance of a warm-up catalog, and replaced when a flush takes its state or
	 * shutdown prepares a publication. An ALIVE catalog compares each transaction with its starting schema.
	 */
	@Nonnull private volatile ReflectionChains publishedWarmUpReflectionChains = ReflectionChainValidator.EMPTY;
	/**
	 * Headers the latest {@link #flushCollections(long)} produced, by collection primary key, waiting for the merge of
	 * the same round to consume them. The flush and the merge of a round run one after the other on the same thread
	 * and the same instance; `null` whenever no flush is pending.
	 */
	@Nullable private Map<Integer, EntityCollectionHeader> flushedHeadersByPrimaryKey;
	/**
	 * The failure that made this catalog's in-memory state impossible to publish - a warm-up flush or rollback, a
	 * warm-up collection rename or replacement that failed while applying its plan, a {@link #goLive()} that threw
	 * after publishing its ALIVE bootstrap record, or a warm-up schema change refused by validation or by the build of
	 * its expression triggers, or a warm-up schema batch refused after changing a collection.
	 * Set by {@link #recordUnpublishableCause(Throwable)}. Activation reloads the catalog from disk.
	 *
	 * Holds the cause atomically so the FIRST failure wins - it is the one that explains every refusal after it -
	 * and so that the deactivation it schedules is issued exactly once. Written from more than one thread: the
	 * flush executor's (a collection write failing inside a flush future), the thread running {@link #goLive()}
	 * inside the go-live flush future's completion lambda, and the writer thread itself (a warm-up rollback or
	 * collection rename that threw). Read on the writer thread that runs the next mutation or flush entry point.
	 */
	@Nonnull private final AtomicReference<Throwable> unpublishableCause = new AtomicReference<>();
	/**
	 * Serializes {@link #terminate()} so the idempotence {@link CatalogContract#terminate()} promises holds
	 * under the concurrency that actually produces a second call.
	 *
	 * A catalog has TWO legitimate terminators and they are not ordered with respect to one another: the
	 * deactivation {@link #recordUnpublishableCause(Throwable)} schedules, which terminates the instance it
	 * swapped out of the engine state, and engine shutdown, whose `Evita#closeCatalogs` terminates every catalog
	 * the state still names. A plain check-and-return would satisfy the letter of idempotence and still let the second
	 * caller return while the first is halfway through releasing collections - so the lock is what gives that
	 * caller a completed termination to observe rather than merely a silent no-op.
	 */
	@Nonnull private final ReentrantLock terminationLock = new ReentrantLock();
	/**
	 * Serializes the calls of this catalog's warm-up writer with the publication {@link #terminateInternally()}
	 * performs, so that termination never publishes a state a call can still be changing, or one whose session close -
	 * the point at which a warm-up schema is validated - has not run yet.
	 *
	 * A read-write session bound to a `WARMING_UP` instance holds it for its whole outermost call, including the
	 * forced close the session drain hands to the call's own thread when the call returns
	 * ({@link #getWarmUpCallLock()}, taken by `EvitaSessionProxy`). The call runs on the session's thread or, for a
	 * schema change, on the engine executor while the session's thread waits for it - holding the lock on the
	 * session's thread covers both, and the engine executor must never take it. Termination takes it without waiting
	 * before it decides whether to publish and keeps it until the collections are released; a call starting
	 * meanwhile waits for the termination and then finds the instance unable to publish, because a warm-up
	 * termination bars it from publishing before it lets the lock go.
	 *
	 * Termination does not wait for a running call. The engine's session drain has already waited for it before
	 * shutdown terminates the catalog, and a call that returns hands only its forced close to its thread - the flush
	 * that close starts runs on the transaction executor after the lock is released, and so does the flush of a close
	 * the drain runs on its own thread, which takes no lock at all. A termination taking the lock then finds that
	 * flush in progress through {@link #warmUpFlushState} and publishes nothing beside it.
	 */
	@Nonnull private final ReentrantLock warmUpCallLock = new ReentrantLock();
	/**
	 * The warm-up flushes of this instance that have started and not completed, and whether its termination has begun,
	 * in one word that changes atomically: the bits below {@link #WARM_UP_TERMINATION_BEGUN} count the flushes, and
	 * that bit says the termination has begun.
	 *
	 * A warm-up flush pops the trapped changes of every collection the moment it starts and stores the catalog header
	 * only once every collection has been written on the transaction executor - after the session that started it
	 * has let go of {@link #warmUpCallLock}, or without that session holding it at all. A termination publishing while
	 * such a flush is in progress finds nothing trapped in a collection the flush has not written yet, and stores a
	 * header naming indexes whose parts only the flush would have written: a bootstrap record the files cannot back,
	 * and a catalog that no longer loads. The word makes the two exclusive without any lock held across threads:
	 *
	 * - {@link #flush()} counts itself in with a compare-and-set that fails once termination has begun, before it pops
	 *   anything, so a flush either started before the termination began - and the termination sees it in progress -
	 *   or it is refused with nothing popped;
	 * - the termination sets its bit and reads the count in one step, and publishes nothing when a flush is in
	 *   progress ({@link #beginWarmUpTermination(String)});
	 * - a flush whose collections are written publishes only when the bit is still clear, checked and written under
	 *   {@link #warmUpPublicationLock};
	 * - every flush counts itself out exactly once: still under that lock at the end of a publication that succeeded,
	 *   after the barrier stands when it failed, and when its future completes if it was cancelled.
	 *
	 * A count rather than a flag, so that nothing here leans on warm-up admitting one session at a time.
	 */
	@Nonnull private final AtomicInteger warmUpFlushState = new AtomicInteger();
	/**
	 * Makes every bootstrap write of this warming-up instance and the beginning of its termination exclusive. The last
	 * step of a flush holds it from its check that the termination has not begun to the end of its header write;
	 * {@link #goLive()} holds it through its ALIVE bootstrap write, and {@link #replace} through the whole handover of
	 * a rename; the termination takes it to set {@link #WARM_UP_TERMINATION_BEGUN}. The termination therefore either
	 * begins first - and the write is refused before it starts - or begins once the write is over, and never closes
	 * the storage in the middle of a bootstrap write. Held within one thread at a time, never across the hand-off to
	 * the executor.
	 */
	@Nonnull private final ReentrantLock warmUpPublicationLock = new ReentrantLock();

	/**
	 * Verifies whether the catalog name could be used for a new catalog.
	 *
	 * @param catalogName        the name of the catalog
	 * @param catalogFolderAllocator allocates the folder the catalog is restored into, once the restore begins
	 * @param storageOptions     storage configuration supplying the root the token resolves against
	 * @param fileId             The ID of the file to be restored.
	 * @param pathToFile         the path to the ZIP file with the catalog content
	 * @param totalBytesExpected total bytes expected to be read from the input stream
	 * @param deleteAfterRestore whether to delete the ZIP file after restore
	 * @return future that will be completed with path where the content of the catalog was restored
	 */
	@Nonnull
	public static ServerTask<? extends FileIdCarrier, Void> createRestoreCatalogTask(
		@Nonnull String catalogName,
		@Nonnull CatalogFolderAllocator catalogFolderAllocator,
		@Nonnull StorageOptions storageOptions,
		@Nonnull UUID fileId,
		@Nonnull Path pathToFile,
		long totalBytesExpected,
		boolean deleteAfterRestore
	) {
		return ServiceLoader.load(CatalogPersistenceServiceFactory.class)
			.findFirst()
			.map(
				it -> it.restoreCatalogTo(
					catalogName, catalogFolderAllocator, storageOptions, fileId, pathToFile,
					totalBytesExpected, deleteAfterRestore
				)
			)
			.orElseThrow(() -> new IllegalStateException("IO service is unexpectedly not available!"));
	}

	/**
	 * Loads a catalog asynchronously using provided configurations and services.
	 *
	 * @param catalogName               the name of the catalog to be loaded
	 * @param readOnly                  indicates whether the catalog shouldbe loaded in read-only mode
	 * @param cacheSupervisor           the supervisor responsible for cache management within the catalog
	 * @param evita                     reference to the main Evita instance
	 * @param exportService             service used for handling file export operations
	 * @param newCatalogVersionConsumer consumer to handle actions when a new catalog version is created
	 * @param onSuccess                 callback invoked upon successful catalog load, receiving the catalog name
	 *                                  and the catalog loaded at the version its bootstrap record published; it
	 *                                  returns the instance the returned future completes with, which is the loaded
	 *                                  one or the instance its write-ahead log was replayed to
	 * @param onFailure                 callback function to be invoked upon failure, receiving the catalog name and the encountered exception
	 * @param tracingContext            tracing context used for distributed tracing and monitoring
	 * @param missingHistogramValueBehavior what a write does when it must withdraw a reference-histogram value the
	 *                                  index does not hold, as the engine resolved it when it started
	 * @return a {@link ProgressingFuture} object that tracks the progress of the catalog loading process and eventually
	 * resolves to the {@link Catalog} instance `onSuccess` settled on
	 */
	@Nonnull
	public static ProgressingFuture<Catalog> loadCatalog(
		@Nonnull String catalogName,
		boolean readOnly,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nonnull Evita evita,
		@Nonnull ProxyFactory proxyFactory,
		@Nonnull ExportService exportService,
		@Nonnull FileManagementService fileManagementService,
		@Nonnull Consumer<Catalog> newCatalogVersionConsumer,
		@Nonnull BiFunction<String, Catalog, Catalog> onSuccess,
		@Nonnull BiConsumer<String, Throwable> onFailure,
		@Nonnull TracingContext tracingContext,
		@Nonnull MissingHistogramValueBehavior missingHistogramValueBehavior
	) {
		return new ProgressingFuture<>(
			1,
			() -> {
				final Map<String, EntityCollection> collections = createHashMap(128);
				final Map<Integer, EntityCollection> collectionByPk = createHashMap(128);
				final Map<String, EntitySchemaContract> entitySchemaIndex = createHashMap(128);
				final Catalog catalog = new Catalog(
					catalogName,
					cacheSupervisor,
					evita,
					proxyFactory,
					exportService,
					fileManagementService,
					newCatalogVersionConsumer,
					tracingContext,
					collections,
					collectionByPk,
					entitySchemaIndex,
					readOnly,
					missingHistogramValueBehavior
				);

				final CatalogHeader<? extends LogRecordReference, ? extends CollectionReference> catalogHeader =
					catalog.persistenceService.getCatalogHeader(
						catalog.persistenceService.getLastCatalogVersion()
					);
				return new CatalogInitializationBulk(
					collections,
					collectionByPk,
					entitySchemaIndex,
					catalog,
					catalogHeader,
					CollectionUtils.createConcurrentHashMap(catalogHeader.getEntityTypeFileIndexes().size())
				);
			},
			initBulk -> {
				final CatalogHeader<? extends LogRecordReference, ? extends CollectionReference> catalogHeader = initBulk.catalogHeader();
				final long catalogVersion = catalogHeader.version();
				final Map<String, EntitySchema> indexSchemas = loadAttributeIndexSchemas(initBulk.catalog(), catalogHeader);
				return catalogHeader
					.getEntityTypeFileIndexes()
					.stream()
					.map(
						entityTypeFileIndex -> {
							final CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> catalogPersistenceService = initBulk.catalog().persistenceService;
							final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> entityCollectionPersistenceService = catalogPersistenceService.getOrCreateEntityCollectionPersistenceService(
								catalogVersion, entityTypeFileIndex.entityType(),
								entityTypeFileIndex.entityTypePrimaryKey()
							);
							final EntityCollectionHeader entityHeader = entityCollectionPersistenceService.getEntityCollectionHeader();

							return new ProgressingFuture<EntityCollection>(
								entityHeader.usedEntityIndexPrimaryKeys().size(),
								() -> {
									final Catalog catalog = initBulk.catalog();
									final String entityType = entityTypeFileIndex.entityType();
									final int entityTypePrimaryKey = entityHeader.entityTypePrimaryKey();
									final EntityCollection collection = new EntityCollection(
										catalogName,
										catalogVersion,
										catalogHeader.catalogState(),
										entityTypePrimaryKey,
										entityType,
										entityHeader.usedEntityIndexPrimaryKeys().size(),
										catalog.persistenceService,
										entityCollectionPersistenceService,
										catalog.cacheSupervisor,
										catalog.sequenceService,
										catalog.trafficRecordingEngine
									);
									initBulk.collections().put(entityType, collection);
									initBulk.collectionByPk().put(entityTypePrimaryKey, collection);
									collection.attachToCatalog(null, catalog);
									// Validate loaded declarations and retained policies before constructing value trees. Copies
									// already borrow validated immutable rows and must not repeat this work at every commit.
									catalog.getAnalysisStepRegistry().validateNormalizationDescriptions(collection.getInternalSchema());
									collection.getNormalizationPolicy().rows().values()
										.forEach(steps -> catalog.getAnalysisStepRegistry().compile(steps, null));
									initBulk.entitySchemaIndex().put(entityType, collection.getSchema());
									return collection;
								},
								(entityCollection) -> {
									// Attribute declarations of reflected references must be bound before any String tree is built.
									final EntitySchema indexSchema = Objects.requireNonNull(
										indexSchemas.get(entityCollection.getEntityType()));
									// backward compatibility (currently, the global index is part of used indexes)
									final Integer globalIndexPk = entityHeader.globalEntityIndexPrimaryKey();
									final EntityIndex globalIndex;
									if (globalIndexPk != null) {
										globalIndex = entityCollectionPersistenceService.readEntityIndex(
											catalogVersion, globalIndexPk, indexSchema,
											initBulk.catalog().isUsageStatisticsTracked(),
											entityCollection.getAttributeNormalizationResolver()
										);
										initBulk.addGlobalIndex(entityCollection.getEntityType(), globalIndex);
									} else {
										globalIndex = null;
									}
									return entityHeader
										.usedEntityIndexPrimaryKeys()
										.stream()
										.map(
											eid -> new ProgressingFuture<EntityIndex>(
												0,
												theFuture -> {
													// the global index is also listed among the used
													// indexes (see the note above) and has already been
													// read; reading it again would deserialize the whole
													// index a second time - and rebuild every structure
													// derived on load rather than persisted, such as the
													// trigram indexes - only for the duplicate to be
													// discarded by the combiner below
													if (globalIndex != null && Objects.equals(globalIndexPk, eid)) {
														return globalIndex;
													}
													final EntityIndex loadedIndex = entityCollectionPersistenceService
														.readEntityIndex(
															catalogVersion, eid, indexSchema,
															initBulk.catalog().isUsageStatisticsTracked(),
															entityCollection.getAttributeNormalizationResolver()
														);
													if (loadedIndex.getIndexKey().type() == EntityIndexType.GLOBAL) {
														initBulk.addGlobalIndex(
															entityCollection.getEntityType(), loadedIndex);
													}
													return loadedIndex;
												}
											)
										)
										.toList();
								},
								(theFuture, entityCollection, loadedIndexes) -> {
									// we need to add global indexes first, other indexes might look up in these indexes for data
									// we pass them via init bulk to avoid duplicate collection iteration here (collection might be large)
									final List<EntityIndex> globalIndexes = initBulk.globalIndexes(
										entityCollection.getEntityType()
									);
									for (EntityIndex entityIndex : globalIndexes) {
										entityCollection.addIndex(entityIndex);
									}
									// then we add the rest of indexes
									for (EntityIndex entityIndex : loadedIndexes) {
										if (entityIndex.getIndexKey().type() != EntityIndexType.GLOBAL) {
											entityCollection.addIndex(entityIndex);
										}
									}
									return entityCollection;
								},
								(entityCollection, exception) -> log.error(
									"Error while loading entity collection `{}` for catalog `{}`: {}",
									entityTypeFileIndex.entityType(),
									catalogName,
									exception.getMessage(),
									exception
								)

							);
						}
					)
					.toList();
			},
			(theFuture, initBulk, entityCollections) -> {
				final Catalog catalog = initBulk.catalog();
				// perform initialization of reflected schemas
				for (EntityCollection collection : initBulk.collections().values()) {
					collection.initSchema();
				}
				if (catalog.state == CatalogState.WARMING_UP) {
					catalog.publishedWarmUpReflectionChains = ReflectionChainValidator.collect(
						catalog.entitySchemaIndex, catalog.entityCollections::get
					);
				}
				// after all schemas are resolved, build the expression trigger registry
				catalog.buildInitialExpressionTriggerRegistry();
				// the published schema compiled when the session publishing it closed; it may not any more when an
				// analysis step it uses is no longer installed or now refuses its parameters - checked like the
				// normalization steps above, and only now, because the analyzers are checked in the locales of the
				// entities using them
				FulltextAnalyzerValidator.validate(catalog.getAnalysisStepRegistry(), catalog.getSchema());
				// derived state that is not persisted and has to come back with the collection: the reverse
				// lookup the cross-entity facet trigger uses instead of walking every reduced index. Built
				// here because it is the one moment that has every index in place, every schema resolved, and
				// no transaction open - and it must not be built inside one, see the method's javadoc.
				for (EntityCollection collection : initBulk.collections().values()) {
					collection.rebuildReducedIndexMembership();
				}
				// the callback may replay the write-ahead log beyond the loaded version, and the future has to
				// yield the instance it settled on - the loaded one is superseded the moment a replay ran
				final Catalog settledCatalog = onSuccess.apply(catalogName, catalog);
				theFuture.updateProgress(1);
				return settledCatalog;
			},
			(initBulk, exception) -> {
				if (initBulk != null) {
					for (EntityCollection collection : initBulk.collections().values()) {
						collection.terminate();
					}
					initBulk.catalog().terminate();
				}
				onFailure.accept(catalogName, exception);
			}
		);
	}

	/**
	 * Reads the declarations needed by attribute loaders before parallel collection-index loading begins. Reflected
	 * references inherit their String policy from another collection, whose schema may otherwise not be installed
	 * yet. These bound schemas are load-local; ordinary collection schema adoption still runs in `initSchema`.
	 * Storage access stays behind the persistence SPI and no policy or schema is written here.
	 *
	 * @param catalog the catalog being loaded, whose persistence service supplies the stored schemas
	 * @param header  the catalog header naming the collections and the version to read them at
	 * @return stored entity schemas keyed by entity type, with reflected references already bound
	 */
	@Nonnull
	private static Map<String, EntitySchema> loadAttributeIndexSchemas(
		@Nonnull Catalog catalog,
		@Nonnull CatalogHeader<? extends LogRecordReference, ? extends CollectionReference> header
	) {
		final Map<String, EntitySchema> storedSchemas = createHashMap(header.getEntityTypeFileIndexes().size());
		for (final CollectionReference collection : header.getEntityTypeFileIndexes()) {
			final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> service =
				catalog.persistenceService.getOrCreateEntityCollectionPersistenceService(
					header.version(), collection.entityType(), collection.entityTypePrimaryKey());
			final EntitySchemaStoragePart part = service.getStoragePartPersistenceService().getStoragePart(
				header.version(), 1, EntitySchemaStoragePart.class);
			if (part == null && !service.isNew()) {
				throw new SchemaNotFoundException(catalog.getName(), collection.entityType());
			}
			storedSchemas.put(collection.entityType(), part == null
				? EntitySchema._internalBuild(collection.entityType()) : part.entitySchema());
		}
		final Map<String, EntitySchema> boundSchemas = createHashMap(storedSchemas.size());
		for (final Map.Entry<String, EntitySchema> entry : storedSchemas.entrySet()) {
			boundSchemas.put(entry.getKey(), ReflectedReferenceBinder.bind(
				entry.getValue(), entityType -> ofNullable(storedSchemas.get(entityType)),
				BindingMode.STORED_STATE, Map.of()
			));
		}
		return boundSchemas;
	}

	/**
	 * Creates a brand-new, empty catalog in the warm-up state and stores its first header.
	 *
	 * @param catalogSchema                 the schema of the new catalog
	 * @param cacheSupervisor               the supervisor of the engine's cache
	 * @param evita                         the engine the catalog belongs to
	 * @param proxyFactory                  the factory of entity proxies
	 * @param exportService                 the service handling file exports
	 * @param fileManagementService         the service managing the files the engine produces for a user
	 * @param newCatalogVersionConsumer     receives every new version of the catalog
	 * @param tracingContext                the tracing context
	 * @param missingHistogramValueBehavior what a write does when it must withdraw a reference-histogram value the
	 *                                      index does not hold, as the engine resolved it when it started
	 */
	public Catalog(
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nonnull Evita evita,
		@Nonnull ProxyFactory proxyFactory,
		@Nonnull ExportService exportService,
		@Nonnull FileManagementService fileManagementService,
		@Nonnull Consumer<Catalog> newCatalogVersionConsumer,
		@Nonnull TracingContext tracingContext,
		@Nonnull MissingHistogramValueBehavior missingHistogramValueBehavior
	) {
		final String catalogName = catalogSchema.getName();
		final long catalogVersion = 0L;

		this.evita = evita;
		this.evitaConfiguration = evita.getConfiguration();
		this.missingHistogramValueBehavior = missingHistogramValueBehavior;
		this.scheduler = evita.getServiceExecutor();
		this.transactionalExecutor = evita.getTransactionExecutor();

		final CatalogSchema internalCatalogSchema = CatalogSchema._internalBuild(
			catalogName, catalogSchema.getNameVariants(), catalogSchema.getConflictResolution().orElse(null),
			catalogSchema.getCatalogEvolutionMode(), getEntitySchemaAccessor()
		);
		this.schema = new TransactionalReference<>(new CatalogSchemaDecorator(internalCatalogSchema));
		//noinspection unchecked
		this.persistenceService = (CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader>)
			ServiceLoader.load(CatalogPersistenceServiceFactory.class)
				.findFirst()
				.map(
					it -> it.createNew(
						this, this.getSchema().getName(),
						// a brand-new catalog is not in the engine state yet, so this is where its folder
						// binding is established rather than read
						evita.getCatalogFolderContext().folderIdForBinding(catalogName),
						this.evitaConfiguration.storage(),
						this.evitaConfiguration.transaction(),
						this.scheduler,
						exportService
					)
				)
				.orElseThrow(StorageImplementationNotFoundException::new);

		this.catalogId = UUID.randomUUID();
		final CatalogStoragePartPersistenceService<LogRecordReference, CollectionReference, StorageDescriptor> storagePartPersistenceService =
			this.persistenceService.getStoragePartPersistenceService(catalogVersion);
		storagePartPersistenceService.putStoragePart(catalogVersion, new CatalogSchemaStoragePart(getInternalSchema()));

		// initialize container buffer
		this.state = CatalogState.WARMING_UP;
		this.versionId = new TransactionalReference<>(catalogVersion);
		this.dataStoreBuffer = new WarmUpDataStoreMemoryBuffer(storagePartPersistenceService);
		this.cacheSupervisor = cacheSupervisor;
		this.entityCollections = new TransactionalMap<>(createHashMap(0), EntityCollection.class, Function.identity());
		this.entityCollectionsByPrimaryKey = new TransactionalMap<>(
			createHashMap(0), EntityCollection.class, Function.identity());
		this.entitySchemaIndex = new TransactionalMap<>(createHashMap(0));
		this.expressionTriggerRegistry = new TransactionalReference<>(CatalogExpressionTriggerRegistry.EMPTY);
		this.entityTypeSequence = this.sequenceService.getOrCreateSequence(
			catalogName, SequenceType.ENTITY_COLLECTION, 0
		);
		this.analysisStepRegistry = new AnalysisStepRegistry();
		this.globalAttributeNormalizationRows = new TransactionalReference<>(Map.of());
		this.catalogIndex = new CatalogIndex(Scope.LIVE, this.evitaConfiguration.server().usageStatisticsTracking(),
			getAttributeNormalizationResolver());
		// a catalog created here has no history to carry - this allocation is what makes the counts "since catalog
		// load", and the alignment against the schema published above is what opens each capability's observation
		// window there rather than at first use. A brand-new catalog declares no attribute yet, so the call mints
		// nothing today; it is here so that a future constructor accepting a populated schema cannot skip it
		this.usageRegistry = new SchemaCapabilityUsageRegistry();
		this.usageRegistry.alignWith(internalCatalogSchema);
		this.fulltextAnalyzerRegistry = new FulltextAnalyzerRegistry(this.analysisStepRegistry);
		this.proxyFactory = proxyFactory;
		this.newCatalogVersionConsumer = newCatalogVersionConsumer;
		this.lastPersistedSchemaVersion = internalCatalogSchema.version();
		this.transactionManager = new TransactionManager(
			this,
			evita,
			this.scheduler,
			evita.getRequestExecutor(),
			this.transactionalExecutor,
			newCatalogVersionConsumer,
			catalogVersion
		);
		this.trafficRecordingEngine = new TrafficRecordingEngine(
			internalCatalogSchema.getName(),
			this.state,
			tracingContext,
			this.evitaConfiguration,
			fileManagementService,
			this.scheduler
		);

		this.persistenceService.storeHeader(
			this.catalogId, CatalogState.WARMING_UP, catalogVersion, 0, null,
			Collections.emptyList(),
			this.dataStoreBuffer
		);
	}

	/**
	 * Reads the header, the schema and the catalog indexes of a stored catalog at the last catalog version its
	 * persistence service reports, without its collections: the maps are filled by {@link #loadCatalog} as the
	 * collections are read.
	 *
	 * @param catalogName                   the name of the catalog
	 * @param cacheSupervisor               the supervisor of the engine's cache
	 * @param evita                         the engine the catalog belongs to
	 * @param proxyFactory                  the factory of entity proxies
	 * @param exportService                 the service handling file exports
	 * @param fileManagementService         the service managing the files the engine produces for a user
	 * @param newCatalogVersionConsumer     receives every new version of the catalog
	 * @param tracingContext                the tracing context
	 * @param collections                   the collections by entity type, filled by the caller
	 * @param collectionByPk                the collections by entity type primary key, filled by the caller
	 * @param entitySchemaIndex             the entity schemas by entity type, filled by the caller
	 * @param readOnly                      whether the catalog refuses mutations
	 * @param missingHistogramValueBehavior what a write does when it must withdraw a reference-histogram value the
	 *                                      index does not hold, as the engine resolved it when it started
	 */
	private Catalog(
		@Nonnull String catalogName,
		@Nonnull CacheSupervisor cacheSupervisor,
		@Nonnull Evita evita,
		@Nonnull ProxyFactory proxyFactory,
		@Nonnull ExportService exportService,
		@Nonnull FileManagementService fileManagementService,
		@Nonnull Consumer<Catalog> newCatalogVersionConsumer,
		@Nonnull TracingContext tracingContext,
		@Nonnull Map<String, EntityCollection> collections,
		@Nonnull Map<Integer, EntityCollection> collectionByPk,
		@Nonnull Map<String, EntitySchemaContract> entitySchemaIndex,
		boolean readOnly,
		@Nonnull MissingHistogramValueBehavior missingHistogramValueBehavior
	) {
		this.evita = evita;
		this.evitaConfiguration = evita.getConfiguration();
		this.missingHistogramValueBehavior = missingHistogramValueBehavior;
		this.scheduler = evita.getServiceExecutor();
		this.transactionalExecutor = evita.getTransactionExecutor();
		//noinspection unchecked
		this.persistenceService = (CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader>)
			ServiceLoader
				.load(CatalogPersistenceServiceFactory.class)
				.findFirst()
				.map(
					it -> it.load(
						this, catalogName,
						evita.getCatalogFolderContext().folderIdFor(catalogName),
						this.evitaConfiguration.storage(),
						this.evitaConfiguration.transaction(),
						this.scheduler,
						exportService
					)
				)
				.orElseThrow(() -> new IllegalStateException("IO service is unexpectedly not available!"));

		final CatalogHeader<LogRecordReference, CollectionReference> catalogHeader = this.persistenceService.getCatalogHeader(
			this.persistenceService.getLastCatalogVersion()
		);
		final long catalogVersion = catalogHeader.version();
		this.catalogId = catalogHeader.catalogId();
		this.versionId = new TransactionalReference<>(catalogVersion);
		this.readOnly.set(readOnly);
		this.state = catalogHeader.catalogState();
		// initialize container buffer
		final StoragePartPersistenceService<StorageDescriptor> storagePartPersistenceService =
			this.persistenceService.getStoragePartPersistenceService(catalogVersion);
		// initialize schema - still in constructor
		final CatalogSchema catalogSchema = CatalogSchemaStoragePart.deserializeWithCatalog(
			this,
			() -> ofNullable(
				storagePartPersistenceService.getStoragePart(catalogVersion, 1, CatalogSchemaStoragePart.class))
				.map(CatalogSchemaStoragePart::catalogSchema)
				.orElseThrow(() -> new SchemaNotFoundException(catalogHeader.catalogName()))
		);
		this.schema = new TransactionalReference<>(new CatalogSchemaDecorator(catalogSchema));
		this.analysisStepRegistry = new AnalysisStepRegistry();
		this.globalAttributeNormalizationRows = new TransactionalReference<>(ofNullable(
			storagePartPersistenceService.getStoragePart(catalogVersion, 1, GlobalAttributeNormalizationStoragePart.class))
			.map(GlobalAttributeNormalizationStoragePart::rows).orElse(Map.of()));
		this.analysisStepRegistry.validateNormalizationDescriptions(catalogSchema);
		getGlobalAttributeNormalizationRows().values().forEach(steps -> this.analysisStepRegistry.compile(steps, null));
		this.catalogIndex = this.persistenceService.readCatalogIndex(this, Scope.LIVE)
			.orElseGet(() -> new CatalogIndex(Scope.LIVE, this.evitaConfiguration.server().usageStatisticsTracking(),
			getAttributeNormalizationResolver()));
		// nothing about the usage counters is persisted, so a catalog read back from disk starts its observation
		// window here - aligned against the schema just deserialized, so that every globally-unique attribute already
		// has its row before the first query arrives rather than from whenever one first names it
		this.usageRegistry = new SchemaCapabilityUsageRegistry();
		this.usageRegistry.alignWith(catalogSchema);
		this.fulltextAnalyzerRegistry = new FulltextAnalyzerRegistry(this.analysisStepRegistry);
		this.persistenceService.readCatalogIndex(this, Scope.ARCHIVED)
			.filter(it -> !it.isEmpty())
			.ifPresent(this.archiveCatalogIndex::set);
		this.cacheSupervisor = cacheSupervisor;
		this.trafficRecordingEngine = new TrafficRecordingEngine(
			catalogSchema.getName(),
			this.state,
			tracingContext,
			this.evitaConfiguration,
			fileManagementService,
			this.scheduler
		);
		this.dataStoreBuffer = catalogHeader.catalogState() == CatalogState.WARMING_UP ?
			new WarmUpDataStoreMemoryBuffer(storagePartPersistenceService) :
			new TransactionalDataStoreMemoryBuffer(this, storagePartPersistenceService);

		this.proxyFactory = proxyFactory;
		this.newCatalogVersionConsumer = newCatalogVersionConsumer;
		this.lastPersistedSchemaVersion = catalogSchema.version();
		this.transactionManager = new TransactionManager(
			this, evita,
			this.scheduler,
			evita.getRequestExecutor(),
			this.transactionalExecutor,
			newCatalogVersionConsumer,
			catalogVersion
		);
		this.entityTypeSequence = this.sequenceService.getOrCreateSequence(
			catalogName, SequenceType.ENTITY_COLLECTION, catalogHeader.lastEntityCollectionPrimaryKey()
		);
		this.entityCollections = new TransactionalMap<>(collections, EntityCollection.class, Function.identity());
		this.entityCollectionsByPrimaryKey = new TransactionalMap<>(
			collectionByPk, EntityCollection.class, Function.identity()
		);
		this.entitySchemaIndex = new TransactionalMap<>(entitySchemaIndex);
		this.expressionTriggerRegistry = new TransactionalReference<>(CatalogExpressionTriggerRegistry.EMPTY);
	}

	/**
	 * Creates a catalog version from committed transactional state, including its normalization rows.
	 *
	 * @param catalogVersion the committed version
	 * @param catalogState the state of the catalog
	 * @param catalogIndex the committed live catalog index
	 * @param archiveCatalogIndex the committed archive catalog index, if present
	 * @param entityCollections the committed entity collections
	 * @param expressionTriggerRegistry the registry merged from the transaction
	 * @param previousCatalogVersion the catalog version supplying the shared services and schema
	 * @param globalRows built-with normalization steps of global attributes for the new version
	 */
	Catalog(
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		@Nonnull CatalogIndex catalogIndex,
		@Nullable CatalogIndex archiveCatalogIndex,
		@Nonnull Collection<EntityCollection> entityCollections,
		@Nonnull CatalogExpressionTriggerRegistry expressionTriggerRegistry,
		@Nonnull Catalog previousCatalogVersion,
		@Nonnull Map<String, List<AnalysisStep>> globalRows
	) {
		this(
			catalogVersion,
			catalogState,
			catalogIndex,
			archiveCatalogIndex,
			entityCollections,
			previousCatalogVersion.persistenceService,
			expressionTriggerRegistry,
			previousCatalogVersion,
			false,
			globalRows
		);
	}

	/**
	 * Reattaches collections to a new catalog version and initializes their schemas when requested.
	 *
	 * @param catalogVersion the version of the new catalog
	 * @param catalogState the state of the new catalog
	 * @param catalogIndex the live catalog index to attach
	 * @param archiveCatalogIndex the archive catalog index to attach, if present
	 * @param entityCollections the entity collections to attach
	 * @param persistenceService the persistence service of the new version
	 * @param expressionTriggerRegistry the initial registry, rebuilt from the attached schemas when requested
	 * @param previousCatalogVersion the catalog version supplying the shared services and schema
	 * @param initSchemas whether to initialize collection schemas and rebuild the expression trigger registry
	 */
	Catalog(
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		@Nonnull CatalogIndex catalogIndex,
		@Nullable CatalogIndex archiveCatalogIndex,
		@Nonnull Collection<EntityCollection> entityCollections,
		@Nonnull CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> persistenceService,
		@Nonnull CatalogExpressionTriggerRegistry expressionTriggerRegistry,
		@Nonnull Catalog previousCatalogVersion,
		boolean initSchemas
	) {
		this(catalogVersion, catalogState, catalogIndex, archiveCatalogIndex, entityCollections,
			persistenceService, expressionTriggerRegistry, previousCatalogVersion, initSchemas,
			previousCatalogVersion.getGlobalAttributeNormalizationRows());
	}

	/**
	 * Creates the next catalog version over the supplied persistence service, with the supplied global normalization
	 * rows.
	 *
	 * @param catalogVersion          version of the new catalog instance
	 * @param catalogState            lifecycle state of the new catalog instance
	 * @param catalogIndex            index of the `LIVE` scope, carried over to the new instance
	 * @param archiveCatalogIndex     index of the `ARCHIVED` scope, `null` when nothing is archived
	 * @param entityCollections       collections to attach to the new instance
	 * @param persistenceService      persistence service the new instance reads and writes through
	 * @param expressionTriggerRegistry the initial registry, rebuilt from the attached schemas when requested
	 * @param previousCatalogVersion  catalog version this one succeeds, source of the shared services
	 * @param initSchemas             whether to initialize each collection's schema, which also rebuilds the
	 *                                expression trigger registry once all of them are resolved
	 * @param globalRows              built-with normalization steps of global attributes for the new instance
	 */
	Catalog(
		long catalogVersion,
		@Nonnull CatalogState catalogState,
		@Nonnull CatalogIndex catalogIndex,
		@Nullable CatalogIndex archiveCatalogIndex,
		@Nonnull Collection<EntityCollection> entityCollections,
		@Nonnull CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader> persistenceService,
		@Nonnull CatalogExpressionTriggerRegistry expressionTriggerRegistry,
		@Nonnull Catalog previousCatalogVersion,
		boolean initSchemas,
		@Nonnull Map<String, List<AnalysisStep>> globalRows
	) {
		this.catalogId = previousCatalogVersion.catalogId;
		this.versionId = new TransactionalReference<>(catalogVersion);
		this.state = catalogState;
		this.catalogIndex = catalogIndex;
		// every caller of this constructor rebuilds an EXISTING catalog - a commit, going live, a catalog rename - and
		// the registry travels with it exactly as the catalog index's own activity holder does. Minting one here would
		// reset the counters on every commit, which is to say on precisely the catalogs worth measuring
		this.usageRegistry = previousCatalogVersion.usageRegistry;
		this.fulltextAnalyzerRegistry = previousCatalogVersion.fulltextAnalyzerRegistry;
		this.analysisStepRegistry = previousCatalogVersion.analysisStepRegistry;
		this.globalAttributeNormalizationRows = new TransactionalReference<>(globalRows);
		this.archiveCatalogIndex.set(archiveCatalogIndex);
		this.persistenceService = persistenceService;
		this.cacheSupervisor = previousCatalogVersion.cacheSupervisor;
		this.trafficRecordingEngine = previousCatalogVersion.trafficRecordingEngine;
		this.entityTypeSequence = previousCatalogVersion.entityTypeSequence;
		this.proxyFactory = previousCatalogVersion.proxyFactory;
		this.evita = previousCatalogVersion.evita;
		this.evitaConfiguration = previousCatalogVersion.evitaConfiguration;
		this.missingHistogramValueBehavior = previousCatalogVersion.missingHistogramValueBehavior;
		this.scheduler = previousCatalogVersion.scheduler;
		this.transactionalExecutor = previousCatalogVersion.transactionalExecutor;
		this.newCatalogVersionConsumer = previousCatalogVersion.newCatalogVersionConsumer;
		this.transactionManager = previousCatalogVersion.transactionManager;

		final StoragePartPersistenceService<StorageDescriptor> storagePartPersistenceService =
			persistenceService.getStoragePartPersistenceService(catalogVersion);
		final CatalogSchema catalogSchema = CatalogSchema._internalBuildWithUpdatedEntitySchemaAccessor(
			previousCatalogVersion.getInternalSchema(),
			this.entitySchemaAccessor
		);

		this.trafficRecordingEngine.updateCatalogName(catalogSchema.getName(), this.state);
		this.schema = new TransactionalReference<>(new CatalogSchemaDecorator(catalogSchema));
		this.dataStoreBuffer = catalogState == CatalogState.WARMING_UP ?
			new WarmUpDataStoreMemoryBuffer(storagePartPersistenceService) :
			new TransactionalDataStoreMemoryBuffer(this, storagePartPersistenceService);
		// we need to switch references working with catalog (inter index relations) to new catalog
		// the collections are not yet used anywhere - we're still safe here
		final Map<String, EntityCollection> newEntityCollections = CollectionUtils.createHashMap(
			entityCollections.size());
		final Map<Integer, EntityCollection> newEntityCollectionsIndex = CollectionUtils.createHashMap(
			entityCollections.size());
		final Map<String, EntitySchemaContract> newEntitySchemaIndex = CollectionUtils.createHashMap(
			entityCollections.size());
		for (EntityCollection entityCollection : entityCollections) {
			newEntityCollections.put(entityCollection.getEntityType(), entityCollection);
			newEntityCollectionsIndex.put(entityCollection.getEntityTypePrimaryKey(), entityCollection);
		}
		this.entityCollections = new TransactionalMap<>(
			newEntityCollections, EntityCollection.class, Function.identity());
		this.entityCollectionsByPrimaryKey = new TransactionalMap<>(
			newEntityCollectionsIndex, EntityCollection.class, Function.identity());
		this.entitySchemaIndex = new TransactionalMap<>(newEntitySchemaIndex);
		this.expressionTriggerRegistry = new TransactionalReference<>(expressionTriggerRegistry);
		this.lastPersistedSchemaVersion = previousCatalogVersion.lastPersistedSchemaVersion;
		if (catalogState == CatalogState.WARMING_UP) {
			this.publishedWarmUpReflectionChains = previousCatalogVersion.publishedWarmUpReflectionChains;
		}
		// finally attach every collection to this instance of the catalog
		for (EntityCollection entityCollection : entityCollections) {
			entityCollection.attachToCatalog(null, this);
		}
		// and retrieve their schemas. `initSchema()` exchanges a collection's schema whenever it resolves a reflected
		// reference, and an exchange notifies this catalog (`entitySchemaUpdated`), which by default rebuilds that
		// entity type's index triggers on the spot. **On the spot is too early here**, because a cross-entity trigger -
		// a histogram whose value is read off an attribute of the *referenced* entity - resolves that entity type
		// through `entitySchemaIndex`, and the loop below is what fills it. An eager rebuild therefore refuses a schema
		// that is entirely valid and has been serving, for naming a collection the loop has not reached yet - and in
		// `replace(...)` that refusal lands past the point of no return, costing the target catalog its availability
		// until a restart. The frame parks those notifications exactly as a batched `updateSchema(...)` does, and they
		// are discarded rather than drained because `buildInitialExpressionTriggerRegistry()` below rebuilds every
		// entity type from the finished index anyway. The load path has never needed this: it fills the index from each
		// collection's own initialization future, so by the time it calls `initSchema()` the index is already complete.
		final Deque<Set<String>> rebuildStack = PENDING_TRIGGER_REBUILDS.get();
		rebuildStack.push(new LazyHashSet<>(entityCollections.size()));
		try {
			for (EntityCollection entityCollection : entityCollections) {
				if (initSchemas) {
					// and init its schema
					entityCollection.initSchema();
				}
				// when the collection is attached to the catalog, we can access its schema and index it
				newEntitySchemaIndex.put(entityCollection.getEntityType(), entityCollection.getSchema());
			}
		} finally {
			// discarded, not drained - see above
			rebuildStack.pop();
			if (rebuildStack.isEmpty()) {
				PENDING_TRIGGER_REBUILDS.remove();
			}
		}
		if (initSchemas) {
			// after all schemas are resolved (including reflected references), rebuild the expression
			// trigger registry from the fully-resolved schema state
			buildInitialExpressionTriggerRegistry();
		}
	}

	@Override
	@Nonnull
	public SealedCatalogSchema getSchema() {
		return Objects.requireNonNull(this.schema.get());
	}

	/**
	 * Applies all the mutations of a schema call and rebuilds its triggers before returning to the caller.
	 *
	 * In a warming-up catalog, a batch that fails after it has changed a collection - exchanged its schema, added or
	 * removed it, or changed its effective normalization - does not restore the catalog schema: warm-up has no
	 * transaction to take those changes back, so the failure raises the unpublishable barrier, the catalog is
	 * deactivated, and activating it again loads its last published state. A warm-up failure before any such change
	 * restores the catalog schema, the catalog-owned normalization rows and the collection policies, and the writer
	 * continues.
	 *
	 * @param evita the engine applying the schema changes
	 * @param sessionId the originating session, or null when the change has no session
	 * @param schemaMutation the ordered schema changes
	 * @return the resulting catalog schema
	 */
	@Nonnull
	@Override
	public SealedCatalogSchema updateSchema(
		@Nonnull EvitaContract evita,
		@Nullable UUID sessionId,
		@Nonnull LocalCatalogSchemaMutation... schemaMutation
	) throws SchemaAlteringException {
		return updateSchema(evita, sessionId, null, schemaMutation);
	}

	/**
	 * Applies one schema WAL record in sequence and collects its trigger rebuilds for the end of the schema run.
	 *
	 * @param evita the engine replaying the transaction
	 * @param mutation the WAL record to apply
	 * @param pendingTriggerRebuilds the replay transaction's pending owners
	 */
	public void replaySchemaMutation(
		@Nonnull EvitaContract evita,
		@Nonnull LocalCatalogSchemaMutation mutation,
		@Nonnull Set<String> pendingTriggerRebuilds
	) {
		updateSchema(evita, null, pendingTriggerRebuilds, mutation);
	}

	/**
	 * Applies the schema mutations in order, either rebuilding the caller's triggers on completion or collecting
	 * the owners in a replay frame shared with subsequent schema records.
	 *
	 * @param evita the engine applying the schema changes
	 * @param sessionId the originating session, or null when the change has no session
	 * @param replayFrame the shared trigger rebuild frame during replay, or null for a self-contained schema call
	 * @param schemaMutation the ordered schema changes
	 * @return the resulting catalog schema
	 */
	@Nonnull
	private SealedCatalogSchema updateSchema(
		@Nonnull EvitaContract evita,
		@Nullable UUID sessionId,
		@Nullable Set<String> replayFrame,
		@Nonnull LocalCatalogSchemaMutation... schemaMutation
	) throws SchemaAlteringException {
		final OffsetDateTime start = OffsetDateTime.now();
		// internal schema is expected to be produced on the server side
		final CatalogSchema originalSchema = getInternalSchema();
		final Map<String, List<AnalysisStep>> originalNormalizationRows = getGlobalAttributeNormalizationRows();
		final Map<String, CollectionStateAtEntry> originalCollections =
			CollectionUtils.createHashMap(this.entityCollections.size());
		this.entityCollections.forEach((name, collection) -> originalCollections.put(
			name, new CollectionStateAtEntry(collection, collection.getInternalSchema(),
				collection.getNormalizationPolicy())
		));
		final AtomicReference<MutationApplicationRecord> record = new AtomicReference<>();
		final Optional<Transaction> transactionRef = Transaction.getTransaction();
		final boolean warmUp = transactionRef.isEmpty() && getCatalogState() == CatalogState.WARMING_UP;
		// whether a mutation of the batch reached the transaction, which cannot take it back
		boolean mutationRegistered = false;
		LocalCatalogSchemaMutation refusedMutation = null;
		// collect entity types whose cross-entity trigger registry must be rebuilt, deferring
		// the rebuild until the batch finishes. In a session a cascade owns its own frame. During replay
		// even cascades contribute to the shared frame, since later records may repair a dependency.
		final Deque<Set<String>> rebuildStack = PENDING_TRIGGER_REBUILDS.get();
		final Set<String> rebuildFrame = replayFrame == null ? new LazyHashSet<>(4) : replayFrame;
		rebuildStack.push(rebuildFrame);
		try {
			// refuse the whole batch before a single schema is exchanged - see the method's own documentation for why
			// a mid-cascade refusal cannot be undone
			verifyEntitySchemaMutationsApplicable(schemaMutation);
			final Transaction transaction = transactionRef.orElse(null);
			CatalogSchema currentSchema = originalSchema;
			CatalogSchemaContract updatedSchema = originalSchema;
			for (final LocalCatalogSchemaMutation theMutation : schemaMutation) {
				refusedMutation = theMutation;
				// Registration may append WAL continuation frames before serialization fails.
				mutationRegistered = true;
				transactionRef.ifPresent(it -> it.registerMutation(theMutation));
				ModifyEntitySchemaMutation[] cascadedMutations = null;

				// record the mutation
				if (sessionId != null) {
					record.set(
						this.trafficRecordingEngine.recordMutation(sessionId, start, theMutation)
					);
				}

				// if the mutation implements entity schema mutation apply it on the appropriate schema
				if (theMutation instanceof ModifyEntitySchemaMutation modifyEntitySchemaMutation) {
					final String entityType = modifyEntitySchemaMutation.getName();
					// if the collection doesn't exist yet - create new one
					EntityCollection entityCollection = this.entityCollections.get(entityType);
					if (entityCollection == null) {
						if (!getSchema().getCatalogEvolutionMode().contains(CatalogEvolutionMode.ADDING_ENTITY_TYPES)) {
							throw new InvalidSchemaMutationException(
								entityType, CatalogEvolutionMode.ADDING_ENTITY_TYPES);
						}
						// Implicit creation is a separate catalog operation. In warm-up it can publish the empty
						// collection before the entity schema update is checked.
						updatedSchema = createEntitySchema(
							new CreateEntitySchemaMutation(entityType), transaction, updatedSchema);
						entityCollection = Objects.requireNonNull(this.entityCollections.get(entityType));
					}
					updatedSchema = modifyEntitySchema(
						sessionId,
						modifyEntitySchemaMutation, updatedSchema,
						entityCollection
					);
				} else if (theMutation instanceof RemoveEntitySchemaMutation removeEntitySchemaMutation) {
					updatedSchema = removeEntitySchema(removeEntitySchemaMutation, transaction, updatedSchema);
				} else if (theMutation instanceof CreateEntitySchemaMutation createEntitySchemaMutation) {
					updatedSchema = createEntitySchema(createEntitySchemaMutation, transaction, updatedSchema);
				} else if (theMutation instanceof ModifyEntitySchemaNameMutation renameEntitySchemaMutation) {
					updatedSchema = modifyEntitySchemaName(
						sessionId,
						renameEntitySchemaMutation, transaction, updatedSchema
					);
				} else {
					final CatalogSchemaWithImpactOnEntitySchemas schemaWithImpactOnEntitySchemas = modifyCatalogSchema(
						theMutation, updatedSchema);
					updatedSchema = schemaWithImpactOnEntitySchemas.updatedCatalogSchema();
					cascadedMutations = schemaWithImpactOnEntitySchemas.entitySchemaMutations();
				}

				// finish the recording; forget it so that a failure after this mutation cannot record it again
				if (sessionId != null) {
					record.get().finish();
					record.set(null);
				}

				// exchange the current catalog schema so that additional entity schema mutations can take advantage of
				// previous catalog mutations when validated
				currentSchema = exchangeCatalogSchema(updatedSchema, currentSchema);

				// apply what the catalog mutation cascades into the entity schemas - for example a removed global
				// attribute leaving every entity schema that uses it - right away, before the mutations that follow:
				// WAL replay applies schema mutations in the same order. A cascade delayed until the end of the
				// batch could hit an attribute or collection the batch had replaced or renamed in the meantime.
				if (!ArrayUtils.isEmpty(cascadedMutations)) {
					updateSchema(evita, sessionId, replayFrame, cascadedMutations);
					currentSchema = getInternalSchema();
					updatedSchema = currentSchema;
				}
			}
			refusedMutation = null;
			// drain deferred trigger rebuilds inside the try block; a refused build is handled like any refusal below,
			// and in warm-up the drain has already raised the unpublishable barrier, because nothing here reverts the
			// entity schemas the batch exchanged
			if (replayFrame == null) {
				drainTriggerRebuildFrame(rebuildFrame);
			}
			// store the updated catalog schema inside the try, so that a failed write is handled like any refusal
			final CatalogSchema schemaToStore = getInternalSchema();
			if (schemaToStore.version() > originalSchema.version()) {
				bufferCurrentSchema();
			}
		} catch (RuntimeException | Error ex) {
			// Earlier collection changes cannot be undone here, and registered mutations must not reach the shared WAL.
			// A preflight refusal remains recoverable unless an enclosing batch already registered its parent mutation.
			if (mutationRegistered) {
				transactionRef.ifPresent(it -> it.setRollbackOnlyWithException(ex));
			}
			try {
				// A nested frame or the trigger build may have recorded the original failure already. A filled frame
				// names an entity type whose schema this batch exchanged, created or removed - the drain leaves it
				// filled for this check - and the comparison with the state at entry catches the changes no frame
				// records.
				if (warmUp && (!isPublishable() || !rebuildFrame.isEmpty() ||
					collectionStateChanged(originalCollections, originalNormalizationRows))) {
					markUnpublishableDueToRefusedSchemaBatch(ex, refusedMutation);
				} else {
					this.schema.set(new CatalogSchemaDecorator(originalSchema));
					adoptGlobalNormalizationRows(originalNormalizationRows);
					// The collection schemas are unchanged in warm-up, or the transaction will roll them back.
					originalCollections.values().forEach(atEntry ->
						atEntry.collection().adoptNormalizationPolicy(atEntry.policy()));
					if (warmUp && mutationRegistered) {
						final SessionChecks writer = getWarmUpAnalyzerChecks();
						if (writer != null) {
							writer.markFailedWarmUpSchemaBatch();
						}
						// A mid-session flush may already have published a version the restored schema can reach again.
						if (this.lastPersistedSchemaVersion > originalSchema.version()) {
							this.lastPersistedSchemaVersion = -1L;
						}
						// The next publication retries this write if the restored schema could not be buffered.
						this.restoredSchemaUnbuffered = true;
						bufferCurrentSchema();
					}
				}
			} catch (RuntimeException | Error cleanupFailure) {
				attachSuppressed(ex, cleanupFailure);
			} finally {
				final MutationApplicationRecord recording = record.get();
				if (recording != null) {
					try {
						recording.finishWithException(ex);
					} catch (RuntimeException | Error recordingFailure) {
						attachSuppressed(ex, recordingFailure);
					}
				}
			}
			throw ex;
		} finally {
			// Replay retains the shared frame until the end of its schema run. A failed transactional batch
			// rolls back the schemas it changed. A warm-up refusal after a collection change bars publication.
			rebuildStack.pop();
			if (rebuildStack.isEmpty()) {
				PENDING_TRIGGER_REBUILDS.remove();
			}
		}
		return getSchema();
	}

	/**
	 * Attaches a failure raised while handling the primary one as suppressed, unless it is the primary failure itself,
	 * which {@link Throwable#addSuppressed(Throwable)} refuses.
	 *
	 * @param primary   the failure being propagated
	 * @param secondary the failure raised while handling it
	 */
	private static void attachSuppressed(@Nonnull Throwable primary, @Nonnull Throwable secondary) {
		if (secondary != primary) {
			primary.addSuppressed(secondary);
		}
	}

	/**
	 * Tells whether the batch changed a collection in a way the trigger rebuild frame may not record: a same-version
	 * rebind, a removal or replacement before the frame was notified, or normalization reconciled without a schema
	 * exchange. A different number of collections counts, and so does any difference, for a collection captured at
	 * entry, in its presence under its name, the identity of its internal schema, its entity type primary key, its
	 * normalization policy, or the catalog-owned normalization rows of the global attributes that policy adopts. A
	 * collection instance replaced by compaction alone keeps all of them and does not count as a change.
	 *
	 * @param originalCollections collection instances, internal schemas, and policies captured at batch entry
	 * @param originalNormalizationRows catalog-owned normalization steps captured at batch entry
	 * @return whether the batch changed a collection's schema, membership, or effective normalization policy
	 */
	private boolean collectionStateChanged(
		@Nonnull Map<String, CollectionStateAtEntry> originalCollections,
		@Nonnull Map<String, List<AnalysisStep>> originalNormalizationRows
	) {
		if (this.entityCollections.size() != originalCollections.size()) {
			return true;
		}
		final Map<String, List<AnalysisStep>> currentRows = getGlobalAttributeNormalizationRows();
		for (final Entry<String, CollectionStateAtEntry> entry : originalCollections.entrySet()) {
			final EntityCollection current = this.entityCollections.get(entry.getKey());
			final CollectionStateAtEntry original = entry.getValue();
			if (current == null || current.getInternalSchema() != original.schema() ||
				current.getEntityTypePrimaryKey() != original.collection().getEntityTypePrimaryKey() ||
				!current.getNormalizationPolicy().equals(original.policy())) {
				return true;
			}
			for (final String attribute : original.policy().globalAttributes()) {
				if (!Objects.equals(currentRows.get(attribute), originalNormalizationRows.get(attribute))) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Collection state at schema batch entry, compared with the live state when the batch fails.
	 *
	 * @param collection the collection that held this name at entry
	 * @param schema the schema delegate before any exchange
	 * @param policy the built-with policy to restore if the batch can recover in place
	 */
	private record CollectionStateAtEntry(
		@Nonnull EntityCollection collection,
		@Nonnull EntitySchema schema,
		@Nonnull AttributeNormalizationPolicy policy
	) {
	}

	/**
	 * Rebuilds expression triggers for every entity type collected in the given frame. A session drains its frame
	 * at the end of the schema call. WAL replay drains between schema and entity records and at transaction end.
	 *
	 * **In a warming-up catalog a refused build raises the unpublishable barrier** through
	 * {@link #markUnpublishableDueToInvalidSchema(Throwable)} before the exception leaves. A frame is filled only when
	 * the batch exchanged, created or removed an entity schema, so the `catch` of {@link #updateSchema} takes its
	 * barrier branch and leaves the exchanged schemas in memory, and warm-up has no transaction to discard them.
	 * Without the barrier, the next publication would write a definition the next load refuses. The build's exception
	 * is rethrown unchanged; a failure of the marking itself is attached to it as suppressed, and the barrier stands
	 * anyway, because the cause is recorded before the deactivation is scheduled. A catalog in a transaction is left
	 * to the rollback, which discards the exchanged schemas with it.
	 *
	 * The frame is not cleared after the build: the `catch` of {@link #updateSchema} reads a filled frame as proof that
	 * the batch changed an entity schema - a failure after the build, such as the write of the catalog schema, needs
	 * it - and the `finally` there discards it.
	 *
	 * @param frame the batch frame holding deferred entity type names
	 */
	public void drainTriggerRebuildFrame(@Nonnull Set<String> frame) {
		if (frame.isEmpty()) {
			return;
		}
		try {
			for (final String entityType : frame) {
				rebuildExpressionTriggerRegistryForEntityType(entityType);
			}
		} catch (RuntimeException | Error ex) {
			// the state check is defensive: a call without a transaction is expected only in warm-up, and a barrier in
			// a live catalog would deactivate it
			if (Transaction.getTransaction().isEmpty() && getCatalogState() == CatalogState.WARMING_UP) {
				try {
					markUnpublishableDueToInvalidSchema(ex);
				} catch (RuntimeException | Error markingFailure) {
					ex.addSuppressed(markingFailure);
				}
			}
			throw ex;
		}
	}

	@Override
	@Nonnull
	public CatalogState getCatalogState() {
		return this.state;
	}

	@Override
	@Nonnull
	public String getName() {
		return getInternalSchema().getName();
	}

	@Override
	public long getVersion() {
		return Objects.requireNonNull(this.versionId.get());
	}

	/**
	 * Creates a supplier of the newest version this catalog **incarnation** has reached in the live view - not the
	 * version of this particular instance, which is an immutable snapshot, and not the version of whatever catalog
	 * carries this catalog's name later.
	 *
	 * The incarnation is followed through its {@link TransactionManager}, which every catalog version derived from
	 * this one shares and a rename keeps, while a replacement, restore or duplication starts a new one. Once the
	 * incarnation leaves the live view (it was replaced, removed or the engine shut down), its transaction manager
	 * forgets the living catalog and the supplier keeps reporting the last version it saw - it never switches to
	 * another incarnation and never throws, which is what lets the change capture heartbeat call it unguarded.
	 *
	 * The supplier deliberately captures the transaction manager, never this instance: a long-lived consumer of it
	 * (a change capture stream may stay open for days) would otherwise pin this snapshot and everything it
	 * references in memory, long after the live view has moved on. The transaction manager references only the
	 * catalog currently living, and nothing once it is closed.
	 *
	 * @return the supplier, starting at the version of this instance
	 */
	@Nonnull
	public LongSupplier createLiveVersionSupplier() {
		final TransactionManager theTransactionManager = this.transactionManager;
		final AtomicLong lastKnownVersion = new AtomicLong(getVersion());
		return () -> {
			final Catalog livingCatalog = theTransactionManager.getLivingCatalog();
			return livingCatalog == null ?
				lastKnownVersion.get() :
				// never reported going backwards - a session may have been bound to a version the live view had
				// not published yet when the supplier was created
				lastKnownVersion.accumulateAndGet(livingCatalog.getVersion(), Math::max);
		};
	}

	/**
	 * This method is part of the internal API and allows to move forward the catalog version sequence number in
	 * transactional context.
	 *
	 * @param catalogVersion the new catalog version
	 */
	public void setVersion(long catalogVersion) {
		Assert.isTrue(isTransactionAvailable(), "This method is expected to be called in transactional context only.");
		this.versionId.set(catalogVersion);
	}

	@Override
	public boolean supportsTransaction() {
		return this.state == CatalogState.ALIVE;
	}

	@Override
	@Nonnull
	public Set<String> getEntityTypes() {
		return this.entityCollections.keySet();
	}

	@Override
	@Nonnull
	public <S extends Serializable, T extends EvitaResponse<S>> T getEntities(
		@Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		final QueryPlanningContext queryContext = createQueryContext(evitaRequest, session);
		final QueryPlan queryPlan = QueryPlanner.planQuery(queryContext);

		return this.trafficRecordingEngine.recordQuery(
			"query",
			session.getId(),
			queryPlan
		);
	}

	@Override
	public void applyMutation(
		@Nonnull EvitaSessionContract session, @Nonnull CatalogBoundMutation mutation) throws InvalidMutationException {
		Assert.isPremiseValid(
			!(mutation instanceof EngineMutation),
			"Engine mutations are not allowed to be applied on the catalog level! Use the `applyMutation` method on the evitaDB instance instead."
		);
		if (mutation instanceof LocalCatalogSchemaMutation schemaMutation) {
			// apply schema mutation to the catalog
			updateSchema(session.getEvita(), session.getId(), schemaMutation);
		} else if (mutation instanceof EntityMutation entityMutation) {
			getCollectionForEntityOrThrowException(entityMutation.getEntityType())
				.applyMutation(session, entityMutation);
		} else {
			throw new InvalidMutationException(
				"Unexpected mutation type: " + mutation.getClass().getName(),
				"Unexpected mutation type."
			);
		}
	}

	@Override
	@Nonnull
	public Optional<EntityCollectionContract> getCollectionForEntity(@Nonnull String entityType) {
		return ofNullable(this.entityCollections.get(entityType));
	}

	@Override
	@Nonnull
	public EntityCollection getCollectionForEntityOrThrowException(
		@Nonnull String entityType
	) throws CollectionNotFoundException {
		// plain get + null-check + throw (no Optional / capturing-lambda allocation): this runs on the
		// unique-attribute write path once per value via the EntityTypeClassifierResolver delegators below.
		final EntityCollection entityCollection = this.entityCollections.get(entityType);
		if (entityCollection == null) {
			throw new CollectionNotFoundException(entityType);
		}
		return entityCollection;
	}

	@Override
	@Nonnull
	public EntityCollection getCollectionForEntityPrimaryKeyOrThrowException(
		int entityTypePrimaryKey
	) throws CollectionNotFoundException {
		// plain get + null-check + throw (no Optional / capturing-lambda allocation): this runs on the
		// unique-attribute write path once per value via the EntityTypeClassifierResolver delegators below.
		final EntityCollection entityCollection = this.entityCollectionsByPrimaryKey.get(entityTypePrimaryKey);
		if (entityCollection == null) {
			throw new CollectionNotFoundException(entityTypePrimaryKey);
		}
		return entityCollection;
	}

	@Override
	public int toEntityTypePrimaryKey(@Nonnull String entityType) {
		return getCollectionForEntityOrThrowException(entityType).getEntityTypePrimaryKey();
	}

	@Nonnull
	@Override
	public String toEntityTypeName(int entityTypePrimaryKey) {
		return getCollectionForEntityPrimaryKeyOrThrowException(entityTypePrimaryKey).getEntityType();
	}

	@Override
	@Nonnull
	public EntityCollection getOrCreateCollectionForEntity(
		@Nonnull EvitaSessionContract session, @Nonnull String entityType) {
		return ofNullable(this.entityCollections.get(entityType))
			.orElseGet(() -> {
				if (!getSchema().getCatalogEvolutionMode().contains(CatalogEvolutionMode.ADDING_ENTITY_TYPES)) {
					throw new InvalidSchemaMutationException(entityType, CatalogEvolutionMode.ADDING_ENTITY_TYPES);
				}
				updateSchema(session.getEvita(), session.getId(), new CreateEntitySchemaMutation(entityType));
				return Objects.requireNonNull(this.entityCollections.get(entityType));
			});
	}

	/**
	 * Waits for commits in progress to finish live-view notification before a catalog handover. The contract is that
	 * of {@link TransactionManager#waitUntilPipelineDrained()}.
	 *
	 * @throws TransactionTimedOutException when the commits outlast the bounded wait
	 * @throws TransactionException when the pipeline is suspended with commits still behind it
	 */
	public void waitUntilPipelineDrained() {
		this.transactionManager.waitUntilPipelineDrained();
	}

	/**
	 * Relabels this catalog and replaces the optional target. The caller must first drain its commit pipeline:
	 * this method acts on `this`, so it must be the newest instance and no round may still have data to publish. A
	 * round in its schema notification may still be running, since that writes nothing to storage.
	 *
	 * The handover runs under {@link #warmUpPublicationLock}: a termination of a warming-up instance either begins
	 * first - and the returned future fails before anything is relabelled, with {@link InstanceTerminatedException},
	 * or with the {@link CatalogUnpublishableException} of a barrier raised earlier - or waits for the handover to
	 * finish.
	 *
	 * @param updatedSchema schema carrying the resulting name
	 * @param catalogToBeReplaced optional catalog whose contents are discarded
	 * @return progress of the handover
	 */
	@Nonnull
	@Override
	public ProgressingFuture<CatalogContract> replace(
		@Nonnull CatalogSchemaContract updatedSchema,
		@Nullable CatalogContract catalogToBeReplaced
	) {
		return new ProgressingFuture<>(
			// use "virtual" percentage to indicate progress
			100,
			theFuture -> {
				// Held to the end of the handover - see `warmUpPublicationLock`: a termination of a warming-up instance
				// either begins first, and the rename is refused before it relabels anything, or waits for the handover
				// to finish, and never closes the storage the rename is relabelling.
				this.warmUpPublicationLock.lock();
				try {
					// `replaceWith` writes a bootstrap record of its own, so a catalog whose in-memory state can no
					// longer be published must not reach it - and the refusal has to happen before the irreversible
					// handover below rather than in the middle of it. Checked before the termination for the reason
					// `goLive()` gives: the barrier's deactivation terminates this instance, and the barrier names why
					assertPublishable();
					assertWarmUpTerminationNotBegun();
					final long catalogVersion = getVersion();
					// Read before the handover, because `exchangeCatalogSchema` below rewrites what `getName()`
					// answers - so a failure past that point would otherwise report the new name as the old one.
					final String currentCatalogName = getName();
					final CatalogSchema renamedSchema = CatalogSchema._internalBuild(updatedSchema);
					final CatalogPersistenceService<LogRecordReference, CollectionReference, EntityCollectionHeader>
						newIoService = this.persistenceService.replaceWith(
							catalogVersion,
							updatedSchema.getName(),
							updatedSchema.getNameVariants(),
							renamedSchema,
							this.dataStoreBuffer,
							// recalculate to percentages
							(done, total) -> theFuture.updateProgress((int) (((double) done / total) * 100))
						);
					// **Everything below is as irreversible as `replaceWith` itself, and is marked to say so.** By
					// the time that call returns, the folder has been relabelled *and* the service that served this
					// catalog has been closed - so a failure in the rebuild that follows leaves `this` catalog, the
					// one still published under the name being renamed away from, holding a closed persistence
					// service in a folder whose stored identity no longer agrees with engine state. Left unmarked,
					// such a failure takes the operator's ordinary compensating path, which resumes session
					// admission and hands callers exactly that catalog: the failure mode the marker exists to
					// prevent, reached by a route that never enters `replaceWith`.
					try {
						final long catalogVersionAfterRename = newIoService.getLastCatalogVersion();
						final CatalogState catalogState = getCatalogState();
						final List<EntityCollection> newCollections = this.entityCollections
							.values()
							.stream()
							.map(
								it -> new EntityCollection(
									updatedSchema.getName(),
									catalogVersionAfterRename,
									catalogState,
									it,
									newIoService,
									this.sequenceService
								)
							)
							.toList();

						this.transactionManager.advanceVersion(catalogVersionAfterRename);
						// Exchanged **here**, not before the handover above, and this ordering is load-bearing. The
						// exchange mutates *this* catalog - the one still published under the name it is being
						// renamed away from - so performed early it hands a live catalog a schema naming a rename
						// that has not happened yet, and a failure between the two leaves it there. The damage is
						// not cosmetic: the commit pipeline looks a catalog up by the name its schema reports
						// (`ExpandedEngineState#replaceCatalogReference`), so a write accepted afterwards is
						// appended to the write-ahead log and then dies against a name the engine state has never
						// heard of - and the next boot fails replaying it. That matters most for the failures that
						// are *compensable*, where the catalog goes on serving; past the relabel the marker below
						// keeps it from serving at all.
						exchangeCatalogSchema(renamedSchema, getInternalSchema());
						return new Catalog(
							catalogVersionAfterRename,
							catalogState,
							this.catalogIndex.createShallowCopyWithResetDirtyFlag(),
							this.archiveCatalogIndex.get() == null ?
								null :
								this.archiveCatalogIndex.get().createShallowCopyWithResetDirtyFlag(),
							newCollections,
							newIoService,
							getExpressionTriggerRegistry(),
							this,
							true
						);
					} catch (Throwable ex) {
						// The replacement service never reached a catalog that could close it, so it is closed
						// here or its handles into the folder outlive the operation - and the folder is one a
						// later drop or replace will want to delete. Suppressed rather than propagated: the
						// failure being reported is the one worth reporting.
						try {
							newIoService.close();
						} catch (Throwable suppressed) {
							// `Throwable`, so that an `Error` raised while closing cannot *replace* the marked
							// failure below - which would send the operator down the compensating path for a
							// handover that has already relabelled the folder.
							ex.addSuppressed(suppressed);
						}
						// `Throwable` above rather than `RuntimeException` for the same reason the storage layer
						// uses it: past the relabel an `Error` leaves the identical disagreement behind, and
						// compensating for it is the wrong answer however unsurvivable it is.
						throw new CatalogHandoverFailedException(currentCatalogName, updatedSchema.getName(), ex);
					}
				} finally {
					this.warmUpPublicationLock.unlock();
				}
			}
		);
	}

	@Nonnull
	@Override
	public Map<String, EntitySchemaContract> getEntitySchemaIndex() {
		return this.entitySchemaIndex;
	}

	@Override
	@Nonnull
	public Optional<SealedEntitySchema> getEntitySchema(@Nonnull String entityType) {
		return ofNullable(this.entityCollections.get(entityType))
			.map(EntityCollection::getSchema);
	}

	@Override
	public boolean isGoingLive() {
		return this.goingLive.get();
	}

	/**
	 * Publishes an ALIVE bootstrap record for this catalog and returns a **new** instance in
	 * {@link CatalogState#ALIVE} state that shares this one's indexes. This instance is superseded by it and is
	 * never itself made alive.
	 *
	 * **The caller-visible failure contract splits at that publication**, which the interface declaration does not
	 * describe. A throw before it leaves the stored catalog warming up and this instance untouched and still
	 * usable. A throw after it leaves the stored catalog ALIVE and durable while this instance is still
	 * WARMING_UP in memory - so this method marks the instance unpublishable through
	 * {@link #recordUnpublishableCause(Throwable)} before rethrowing, and a caller that puts it back behind the
	 * catalog's name (the go-live operator's undo) therefore gets a catalog that serves readers but refuses every
	 * write and every flush, until the deactivation that mark schedules settles the name.
	 *
	 * **It runs under {@link #warmUpPublicationLock}, from the check that the termination of this instance has not
	 * begun to the end of the method**, so a termination either begins first - and the go-live is refused before it
	 * writes anything - or waits for the go-live to finish, and never closes the storage in the middle of the ALIVE
	 * bootstrap write. A go-live that finishes bars the instance it supersedes from publishing again, without
	 * scheduling a deactivation: a termination of that instance, which engine shutdown may still run, must not store a
	 * warm-up header after the ALIVE record.
	 *
	 * @return the ALIVE catalog instance that supersedes this one
	 * @throws CatalogUnpublishableException when an earlier warm-up failure already bars this instance from
	 *                                      publishing anything - even once the deactivation that failure scheduled
	 *                                      has terminated it
	 * @throws InstanceTerminatedException  when the termination of this instance has begun and nothing bars it
	 * @throws EvitaInvalidUsageException
	 *                                      when this catalog is already alive, or another `goLive` call is in
	 *                                      progress on it
	 */
	@Nonnull
	@Override
	public Catalog goLive() {
		this.warmUpPublicationLock.lock();
		try {
			Assert.isTrue(
				this.goingLive.compareAndSet(false, true),
				"Concurrent call of the `goLive` method is not supported!"
			);

			Assert.isTrue(this.state == CatalogState.WARMING_UP, "Catalog has already alive state!");
			// go-live publishes a bootstrap record of its own and then mints an ALIVE catalog that SHARES these
			// indexes, which would carry untrustworthy state past every warm-up guard there is. The flush the
			// go-live operator runs first is a no-op when nothing changed, so it cannot be relied on to refuse here.
			// Checked before the termination, because the barrier schedules a deactivation that terminates this
			// instance: a caller still holding it must be told about the failure, not only about its consequence
			assertPublishable();
			assertWarmUpTerminationNotBegun();
			final List<EntityCollection> newCollections = this.entityCollections
				.values()
				.stream()
				.map(collection -> collection.createCopyForNewCatalogAttachment(CatalogState.ALIVE))
				.toList();

			this.persistenceService.goLive(1L);

			// **Everything below is past the point of no return.** The ALIVE bootstrap record is published, so the
			// stored catalog IS alive and a reload lands on it - nothing here can damage that, and nothing here is
			// undone by failing. What a failure below DOES leave behind is this instance: still WARMING_UP in memory,
			// still publishable, and still the instance the go-live operator's undo puts back behind the catalog's
			// name, because `aliveCatalog` is only recorded once this method returns. It would then acknowledge
			// warm-up writes that no bootstrap record will ever reference and that a reload silently discards - the
			// defect of issue #1495, re-created in a narrow window. Marking this instance unpublishable closes it: the
			// restored catalog refuses every write and every flush, and the deactivation the mark schedules settles
			// the name.
			try {
				final Catalog newCatalog = new Catalog(
					1L,
					CatalogState.ALIVE,
					this.catalogIndex.createShallowCopyWithResetDirtyFlag(),
					this.archiveCatalogIndex.get() == null ?
						null :
						this.archiveCatalogIndex.get().createShallowCopyWithResetDirtyFlag(),
					newCollections,
					this.persistenceService,
					getExpressionTriggerRegistry(),
					this,
					true
				);

				this.transactionManager.advanceVersion(newCatalog.getVersion());
				// marks a sweep boundary at the end of bulk indexing, so the next periodic sweep reclaims what the
				// import stopped using. Gated because a lone sweep releases almost nothing - see
				// CollationKeyCache#sweepAll
				final int releasedCollationKeys =
					this.evitaConfiguration.server().dropCollationKeysAfterSecondsOfInactivity() > 0 ?
						CollationKeyCache.sweepAll() : 0;
				if (releasedCollationKeys > 0) {
					log.info(
						"Catalog `{}` is now alive! (released {} collation keys unused since the previous sweep)",
						newCatalog.getName(), releasedCollationKeys
					);
				} else {
					log.info("Catalog `{}` is now alive!", newCatalog.getName());
				}
				// superseded for good - see this method's documentation
				this.unpublishableCause.compareAndSet(
					null,
					new EvitaInvalidUsageException(
						"Catalog `" + newCatalog.getName() + "` went live; its warm-up instance publishes nothing more."
					)
				);
				return newCatalog;
			} catch (Throwable ex) {
				// `Throwable`, because an `Error` past the publication leaves exactly the same superseded instance
				// behind as an exception does. Rethrown unchanged - an accurate message and the refusal below are all
				// this catch adds.
				//
				// Logged here rather than left to `markUnpublishable`, whose message is written for the OTHER
				// caller: it tells an operator the stored data is intact "at the version of the last successful
				// flush" and that everything since must be replayed. On this path that recovery advice is wrong,
				// and sending someone looking for the wrong recovery is what the durability model says not to do.
				// Logged BEFORE the mark so a throw from the mark cannot cost the accurate message.
				//
				// It names the deactivation that `recordUnpublishableCause` below schedules, because that is what
				// decides the recovery: `SetCatalogStateMutationOperator` persists INACTIVE through its COMPLETION
				// updater, so once the deactivation lands a restart reloads the catalog INACTIVE and an activation
				// is what brings the published ALIVE storage back. Telling the operator "just restart" would send
				// them to a restart that looks like it lost the catalog.
				log.error(
					"Catalog `{}` published its ALIVE bootstrap record and then failed to finish going live. " +
						"The stored catalog IS alive and intact and nothing needs replaying. The superseded " +
						"in-memory instance is being barred from accepting further writes, because nothing would " +
						"ever publish them, and it is being deactivated for the same reason - so recovery is to " +
						"ACTIVATE the catalog again, which reloads it in its published ALIVE state. A restart on " +
						"its own is enough only if it beats that deactivation to the disk.",
					getName(), ex
				);
				recordUnpublishableCause(ex);
				throw ex;
			}
		} finally {
			this.goingLive.set(false);
			this.warmUpPublicationLock.unlock();
		}
	}

	@Nonnull
	@Override
	public ChangeCapturePublisher<ChangeCatalogCapture> registerChangeCatalogCapture(
		@Nonnull ChangeCatalogCaptureRequest request
	) {
		Assert.isTrue(
			getCatalogState() == CatalogState.ALIVE,
			() -> new CatalogNotAliveException(getInternalSchema().getName())
		);
		// the transaction manager verifies the resume position - it is the boundary every registration passes, and it
		// serves exactly the incarnation `this` belongs to, so the position is judged against that one incarnation
		// even when the catalog is being replaced concurrently
		return this.transactionManager.registerObserver(request);
	}

	@Override
	public void processWriteAheadLog(@Nonnull Consumer<CatalogContract> updatedCatalogConsumer) {
		final long lastTxVersionRecorded = this.persistenceService.getLastCatalogVersionInMutationStream();
		this.persistenceService.getFirstNonProcessedTransactionInWal(getVersion())
			.ifPresentOrElse(
				transactionMutation -> {
					final long start = System.nanoTime();
					final long firstNonProcessedTxVersion = transactionMutation.getVersion();
					// range [first..last] is inclusive on both ends, so the count is last - first + 1
					final long nonProcessedTxCount = lastTxVersionRecorded - firstNonProcessedTxVersion + 1;
					log.info(
						"Non-processed WAL transaction(s) found for catalog `{}`: {} (versions {}..{}). Processing it now ...",
						this.getName(), nonProcessedTxCount, firstNonProcessedTxVersion, lastTxVersionRecorded
					);
					final Optional<ProcessResult> processResult = this.transactionManager.processEntireWriteAheadLog(
						firstNonProcessedTxVersion,
						new LongConsumer() {
							private long lastPercent;
							private long lastLoggedTime = System.currentTimeMillis();

							@Override
							public void accept(long txId) {
								int percentDone = (int) ((txId - firstNonProcessedTxVersion) * 100 / Math.max(
									nonProcessedTxCount, 1));
								if (percentDone > this.lastPercent) {
									this.lastPercent = percentDone;
									if (System.currentTimeMillis() - this.lastLoggedTime >= 5000) {
										this.lastLoggedTime = System.currentTimeMillis();
										log.info(
											"Processing catalog `{}` WAL transactions: {}% done.",
											Catalog.this.getName(), percentDone
										);
									}
								}
							}
						}
					);

					processResult.ifPresent(
						pr -> {
							final Catalog newCatalog = pr.catalog();
							// post-replay state snapshot: any drift between lastAssigned/lastWritten
							// and lastFinalized/WAL head after this line is a smoking gun - new user
							// transactions will immediately collide with the WAL if lastWritten lags
							// behind either lastFinalized or the WAL's head
							log.info(
								"WAL of `{}` catalog was processed in {}. Post-replay state: " +
									"lastAssigned={}, lastWritten={}, lastFinalized={}, " +
									"walFirstVersionInCurrentFile={}, walLastWrittenVersion={}.",
								this.getName(),
								StringUtils.formatNano(System.nanoTime() - start),
								this.transactionManager.getLastAssignedCatalogVersion(),
								this.transactionManager.getLastWrittenCatalogVersion(),
								this.transactionManager.getLastFinalizedCatalogVersion(),
								newCatalog.getFirstCatalogVersionInMutationStream(),
								newCatalog.getLastCatalogVersionInMutationStream()
							);
							newCatalog.persistenceService.verifyIntegrity();
							newCatalog.persistenceService.purgeAllObsoleteFiles();
							updatedCatalogConsumer.accept(newCatalog);
						}
					);
				},
				() -> {
					this.persistenceService.verifyIntegrity();
					this.persistenceService.purgeAllObsoleteFiles();
					updatedCatalogConsumer.accept(this);
				}
			);
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getFirstCatalogVersionAfter(
		@Nullable OffsetDateTime moment
	) throws TemporalDataNotAvailableException {
		return this.persistenceService.getFirstCatalogVersionAfter(moment);
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getLastCatalogVersionBefore(
		@Nullable OffsetDateTime moment
	) throws TemporalDataNotAvailableException {
		return this.persistenceService.getLastCatalogVersionBefore(moment);
	}

	@Nonnull
	@Override
	public PaginatedList<MaterializedVersionBlock> getCatalogVersions(
		@Nonnull TimeFlow timeFlow, int page, int pageSize
	) {
		return this.persistenceService.getCatalogVersions(timeFlow, page, pageSize);
	}

	@Nonnull
	@Override
	public List<WriteAheadLogVersionDescriptor> getCatalogVersionDescriptors(long... catalogVersion) {
		return this.persistenceService.getCatalogVersionDescriptors(catalogVersion);
	}

	@Override
	@Nonnull
	public Stream<CatalogBoundMutation> getCommittedMutationStream(long catalogVersion) {
		return this.persistenceService.getCommittedMutationStream(catalogVersion);
	}

	@Nonnull
	@Override
	public Stream<CatalogBoundMutation> getReversedCommittedMutationStream(@Nullable Long catalogVersion) {
		return this.persistenceService.getReversedCommittedMutationStream(catalogVersion);
	}

	@Nonnull
	@Override
	public ServerTask<?, FileForFetch> backup(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL,
		@Nullable LongFunction<CatalogVersionPin> onStart
	) throws TemporalDataNotAvailableException {
		return submitBackupTask(
			createBackupTask(pastMoment, catalogVersion, includingWAL, onStart)
		);
	}

	@Nonnull
	@Override
	public ServerTask<?, FileForFetch> createBackupTask(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL,
		@Nullable LongFunction<CatalogVersionPin> onStart
	) throws TemporalDataNotAvailableException {
		return this.persistenceService.createBackupTask(
			pastMoment, catalogVersion, includingWAL, onStart
		);
	}

	@Nonnull
	@Override
	public ServerTask<?, FileForFetch> fullBackup(
		@Nullable LongFunction<CatalogVersionPin> onStart
	) {
		final ServerTask<?, FileForFetch> backupTask = this.persistenceService.createFullBackupTask(
			onStart
		);
		return submitBackupTask(backupTask);
	}

	/**
	 * Submits an already constructed backup task, cancelling it again if the submission itself fails.
	 *
	 * A backup task pins the catalog version it is going to read in its **constructor**, and only running it or
	 * cancelling it gives that pin back. A task that is constructed and then dropped - which is what a rejected
	 * submission leaves behind - would hold its version for the rest of the catalog's life, and since a full backup
	 * pins the oldest retained version, that permanently freezes every reclamation the catalog would otherwise do.
	 *
	 * @param backupTask the task to submit
	 * @return the very same task, now queued
	 */
	@Nonnull
	private ServerTask<?, FileForFetch> submitBackupTask(@Nonnull ServerTask<?, FileForFetch> backupTask) {
		try {
			this.scheduler.submit(backupTask);
		} catch (RuntimeException ex) {
			// releases the pin taken in the constructor by way of the task's own tear-down
			backupTask.cancel();
			throw ex;
		}
		return backupTask;
	}

	/**
	 * Copies this catalog's contents into the folder the engine allocated for the duplicate.
	 *
	 * Deliberately not on {@link CatalogContract}: the folder a duplicate lands in is engine
	 * state, and the token naming it is a storage-layer type the public contract does not expose.
	 * Duplicating is only ever driven by `DuplicateCatalogMutationOperator`, which is engine-internal and holds
	 * the allocation, so the narrower signature costs nothing and removes the only remaining way to ask for a
	 * copy into a folder named after the catalog.
	 *
	 * @param targetCatalogName name the copy will be registered under
	 * @param targetFolderId    folder the copy is written into, allocated and marked provisional by the caller
	 * @return progressing future that tracks the copy
	 */
	@Nonnull
	public ProgressingFuture<Void> duplicateTo(
		@Nonnull String targetCatalogName,
		@Nonnull CatalogFolderId targetFolderId
	) {
		return this.persistenceService.duplicateCatalog(
			targetCatalogName, targetFolderId, this.evitaConfiguration.storage()
		);
	}

	@Nonnull
	@Override
	public CatalogStatistics getStatistics(@Nonnull Set<CatalogStatisticsComponent> components) {
		CatalogStatisticsComponent.assertNotEmpty(components);
		final CatalogStatistics.Builder builder = CatalogStatistics.builder(getIdentity());
		// STORAGE_SIZE, HISTORY and FRAGMENTATION are three readings of one directory listing: the first attributes its
		// bytes, the second reports how many files each of two of those classes holds and what is pinning them, the
		// third turns the live/waste split into a share. Measuring once is not only the cheaper answer - it is the only
		// one under which the three components cannot describe different moments. The listing is flat and its sum is
		// the measured total, which is what keeps the size record's total-equals-sum invariant true by construction
		// rather than by agreement between separate measurements.
		// FRAGMENTATION needs one thing more - the compaction predicate, evaluated against those very file lengths -
		// so when it is asked for, the persistence layer measures both from the one listing and the other two read
		// their footprint back out of that snapshot. Asking for them *without* FRAGMENTATION costs no forecast at all
		final CatalogFragmentationSnapshot fragmentationSnapshot =
			components.contains(CatalogStatisticsComponent.FRAGMENTATION) ?
				this.persistenceService.measureFragmentation() : null;
		final CatalogStorageFootprint storageFootprint;
		if (fragmentationSnapshot != null) {
			storageFootprint = fragmentationSnapshot.footprint();
		} else if (components.contains(CatalogStatisticsComponent.STORAGE_SIZE) ||
			components.contains(CatalogStatisticsComponent.HISTORY)) {
			storageFootprint = this.persistenceService.measureStorageFootprint();
		} else {
			storageFootprint = null;
		}
		// COMMIT_PIPELINE and ACTIVITY both read the version watermarks, and ACTIVITY's `pipelineDepth` is by
		// definition the span between two of them. Reading them twice in one request would let the two components
		// contradict each other whenever a stage advanced in between - a client comparing them would see a depth that
		// does not match the watermarks it is derived from and would be right to call it a bug.
		// Null here means either "neither was asked for" or "this catalog has no pipeline"; inside the two arms below
		// the first is impossible, so there it reads purely as the second
		final CommitPipelineStatistics commitPipeline =
			supportsTransaction() && (components.contains(CatalogStatisticsComponent.COMMIT_PIPELINE) ||
				components.contains(CatalogStatisticsComponent.ACTIVITY)) ?
				this.transactionManager.describeCommitPipeline() : null;
		for (final CatalogStatisticsComponent component : components) {
			switch (component) {
				// always recorded by the builder itself, since nothing else can be interpreted without it
				case IDENTITY -> { }
				case COLLECTIONS -> builder.withCollections(collectCollectionInventory());
				case INDEX_SUMMARY -> builder.withIndexSummary(new IndexSummaryStatistics(countIndexes()));
				case RECORD_COUNTS -> builder.withRecordCounts(countRecords());
				case STORAGE_SIZE -> builder.withStorageSize(
					StorageSizeProjection.toStorageSizeStatistics(Objects.requireNonNull(storageFootprint))
				);
				case STORAGE_COMPOSITION -> builder.withStorageComposition(composeStorageParts());
				case SESSIONS -> builder.withSessions(countSessions());
				case COMMIT_PIPELINE -> {
					if (commitPipeline != null) {
						builder.withCommitPipeline(commitPipeline);
					} else {
						// four zeroes would render as a pipeline with nothing queued anywhere, which is the opposite of
						// the truth: in WARM_UP writes bypass the pipeline entirely and none of its watermarks move
						builder.withUnavailable(
							component, ComponentAvailability.FEATURE_DISABLED, bulkWriteModeExplanation(
								getCatalogState())
						);
					}
				}
				case HISTORY -> builder.withHistory(describeHistory(Objects.requireNonNull(storageFootprint)));
				case VOLATILE_STATE -> builder.withVolatileState(measureVolatileState());
				case FRAGMENTATION -> builder.withFragmentation(
					FragmentationProjection.toFragmentationStatistics(
						Objects.requireNonNull(fragmentationSnapshot),
						this.evitaConfiguration.storage()
					)
				);
				case ACTIVITY -> {
					if (commitPipeline != null) {
						builder.withActivity(this.transactionManager.describeActivity(commitPipeline));
					} else {
						// every counter would read zero however hard the catalog is being written, because bulk
						// ingestion never enters the pipeline that counts them - "idle and healthy" is the exact
						// inverse of the truth here, same as for COMMIT_PIPELINE above
						builder.withUnavailable(
							component, ComponentAvailability.FEATURE_DISABLED, bulkWriteModeExplanation(
								getCatalogState())
						);
					}
				}
				case DURABILITY -> {
					final DurabilitySnapshot durability = this.persistenceService.measureDurability();
					if (durability != null) {
						builder.withDurability(DurabilityProjection.toDurabilityStatistics(durability));
					} else {
						// zeroes here would read as "durability is instant and free"; with sync writes off it in fact
						// means durability is not happening at all, which is the inverse of that
						builder.withUnavailable(
							component,
							ComponentAvailability.FEATURE_DISABLED,
							"Catalog checkpoints at the end of every round, so there is no deferred-durability fence " +
								"to describe - either no checkpoint interval is configured, or writes are not synced " +
								"to the physical device."
						);
					}
				}
				case INDEX_CARDINALITY -> builder.withIndexCardinality(
					CatalogIndexCardinalityProjection.describe(collectCatalogIndexes())
				);
				// A switch *statement* is not checked for exhaustiveness the way an expression is, so a component
				// added to the enum and not to this switch would fall straight through and record nothing. The
				// resulting response is indistinguishable from one where the client never asked for it - the exact
				// ambiguity the status-and-reason model exists to remove, arrived at by omission instead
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
		// no snapshot is taken where the collection-level browse takes one: the collection seals its index map so that
		// the match count and the page cannot come from two different states, and a catalog has at most one index per
		// scope - collected here in one pass, after which nothing is read from the catalog again
		return CatalogIndexProjection.browse(
			collectCatalogIndexes(), criteria, getVersion()
		);
	}

	@Nonnull
	@Override
	public IndexDetail describeIndex(int indexPrimaryKey) throws IndexNotFoundException {
		final Scope scope = CatalogIndexProjection.toScope(indexPrimaryKey);
		// two distinct misses answered alike, deliberately: a handle that addresses no scope at all, and one that
		// addresses a scope whose index has not been created yet. Both mean "the catalog holds no such index right now",
		// and the second can start resolving later without ever denoting a different index
		final CatalogIndex catalogIndex = scope == null ? null : getCatalogIndexIfExits(scope).orElse(null);
		if (catalogIndex == null) {
			throw new IndexNotFoundException(null, indexPrimaryKey);
		}
		return CatalogIndexProjection.describe(catalogIndex, scope == Scope.LIVE ?
			this.globalAttributeNormalizationRows.getHeapSizeInBytes(AttributeNormalizationPolicyHeapSize::estimateGlobalRows) :
			0L);
	}

	@Nonnull
	@Override
	public List<SchemaCapabilityUsageStatistics> listCapabilityUsage() {
		// null owner rather than this catalog's name: the field names the entity collection a row belongs to, and these
		// rows belong to none - they describe attributes the catalog schema declares itself
		return SchemaCapabilityUsageProjection.project(null, this.usageRegistry, isUsageStatisticsTracked());
	}

	/** {@inheritDoc} */
	@Nonnull
	@Override
	public AnalyzerWalkthrough traceAnalyzer(
		@Nonnull String analyzerName,
		@Nonnull Locale locale,
		@Nonnull String indexText,
		@Nullable String searchText
	) {
		final SealedCatalogSchema schema = getSchema();
		return FulltextAnalyzerWalkthrough.analyze(
			schema, this.analysisStepRegistry, analyzerName, locale, indexText, searchText
		);
	}

	/**
	 * Sums the record counts of every collection in the catalog. `totalRecords` keeps its historical meaning - the
	 * number of entity body storage parts - while the live/archived split is read from the cardinality of the global
	 * index of each scope. Both are counter reads rather than walks, which is what allows this component to stay
	 * catalog-level.
	 *
	 * The two are *not* guaranteed to reconcile: a body part that belongs to neither global index counts towards
	 * `totalRecords` alone, and surfacing that difference is the point of reporting all three numbers.
	 *
	 * @return the {@link CatalogStatisticsComponent#RECORD_COUNTS} component
	 */
	@Nonnull
	private RecordCounts countRecords() {
		long totalRecords = 0L;
		long liveRecords = 0L;
		long archivedRecords = 0L;
		for (final EntityCollection collection : this.entityCollections.values()) {
			final CollectionRecordCounts collectionCounts = collection.countRecords();
			totalRecords += collectionCounts.totalRecords();
			liveRecords += collectionCounts.liveRecords();
			archivedRecords += collectionCounts.archivedRecords();
		}
		return new RecordCounts(totalRecords, liveRecords, archivedRecords);
	}

	/**
	 * Counts the sessions currently open against this catalog.
	 *
	 * The registry is owned by the engine rather than by the catalog, because it is created lazily on the first
	 * session and outlives every individual catalog generation. A catalog nobody has ever opened a session against
	 * has no registry at all, which is honestly reported as three zeroes rather than as an unavailable component -
	 * "no sessions" is exactly what it means.
	 *
	 * @return the {@link CatalogStatisticsComponent#SESSIONS} component
	 */
	@Nonnull
	private SessionStatistics countSessions() {
		return this.evita.getCatalogSessionRegistry(getName())
			.map(SessionRegistry::countActiveSessions)
			.orElse(NO_ACTIVE_SESSIONS);
	}

	/**
	 * Why {@link CatalogStatisticsComponent#COMMIT_PIPELINE} and {@link CatalogStatisticsComponent#ACTIVITY} are both
	 * withheld while the catalog is writing in bulk.
	 *
	 * The two components report different things but are unavailable for one and the same reason - bulk writes never
	 * enter the pipeline that either of them measures - so the sentence is written once rather than twice. Two copies
	 * of one explanation drift, and these two already had: identical in what they produced, differing in where the
	 * line was wrapped.
	 *
	 * @return the explanation handed to the client alongside {@link ComponentAvailability#FEATURE_DISABLED}
	 * @param catalogState current state of the catalog
	 */
	@Nonnull
	private static String bulkWriteModeExplanation(@Nonnull CatalogState catalogState) {
		return "Catalog is in `" + catalogState + "` state, where writes are applied in bulk and the " +
			"transactional commit pipeline is not used.";
	}

	/**
	 * Describes how far back this catalog can be read and what is keeping superseded files on disk.
	 *
	 * **The window is the honest one, not the one the bootstrap file lists.** The bootstrap file is never trimmed, so
	 * it names every version the catalog has ever had in both modes - but with time travel disabled
	 * `purgeAllObsoleteFiles` removes every data file the *current* header does not reference, so those older versions
	 * have nothing left to read. Reporting the bootstrap's oldest record as the start of the window would therefore
	 * promise history that is not there; with time travel off the window is the current version alone.
	 *
	 * The file counts, the byte classes and the reader floor all come from the footprint the caller already measured -
	 * see the comment at that call site for why they must not be measured again here. The *bootstrap* file is read
	 * separately, and with time travel on it is read once per direction: the pagination is directional, so one call
	 * cannot yield both ends of the window. Only the directory listing is shared with
	 * {@link CatalogStatisticsComponent#STORAGE_SIZE}, and that is what the one-snapshot-per-request rule is about -
	 * these are two bounded seek-reads of one small file, which is the cost {@link HistoryStatistics} documents.
	 *
	 * @param footprint the catalog directory listing the caller measured for this request
	 * @return the {@link CatalogStatisticsComponent#HISTORY} component
	 */
	@Nonnull
	private HistoryStatistics describeHistory(@Nonnull CatalogStorageFootprint footprint) {
		final boolean timeTravelEnabled = this.evitaConfiguration.storage().timeTravelEnabled();
		final List<MaterializedVersionBlock> newest = this.persistenceService
			.getCatalogVersions(TimeFlow.FROM_NEWEST_TO_OLDEST, 1, 1)
			.getData();
		final MaterializedVersionBlock newestBlock = newest.isEmpty() ? null : newest.getFirst();
		final MaterializedVersionBlock oldestBlock;
		if (timeTravelEnabled) {
			final List<MaterializedVersionBlock> oldest = this.persistenceService
				.getCatalogVersions(TimeFlow.FROM_OLDEST_TO_NEWEST, 1, 1)
				.getData();
			oldestBlock = oldest.isEmpty() ? null : oldest.getFirst();
		} else {
			// only the current version's data files survive the purge, so the window has one version in it
			oldestBlock = newestBlock;
		}
		return new HistoryStatistics(
			timeTravelEnabled,
			oldestBlock == null ? -1L : (timeTravelEnabled ? oldestBlock.startVersion() : oldestBlock.endVersion()),
			oldestBlock == null ? null : oldestBlock.introducedAt(),
			newestBlock == null ? -1L : newestBlock.endVersion(),
			newestBlock == null ? null : newestBlock.introducedAt(),
			footprint.walFileCount(),
			footprint.walBytes(),
			footprint.activeReaderFloor(),
			footprint.awaitingDeletionFileCount(),
			footprint.awaitingDeletionBytes(),
			footprint.blockedByActiveReaderBytes(),
			footprint.purgeableBytes()
		);
	}

	/**
	 * Sums what every data store of this catalog is holding in memory rather than on disk - the catalog's own store
	 * plus each collection's.
	 *
	 * **This one *is* summed across data stores, unlike {@link CatalogStatisticsComponent#STORAGE_COMPOSITION}.** The
	 * difference is not an inconsistency: bytes held in heap add up no matter which store holds them, whereas adding
	 * counts of different storage-part types out of different stores yields a number with no meaning. The retained
	 * history timestamp is folded with `min` rather than summed - the catalog is holding history back as far as its
	 * oldest retaining store.
	 *
	 * @return the {@link CatalogStatisticsComponent#VOLATILE_STATE} component
	 */
	@Nonnull
	private VolatileStateStatistics measureVolatileState() {
		// the catalog's own data store is measured on its own and *kept*, not just used to seed the fold - it is the
		// slice that lets a client tell an unflushed backlog in the metadata store from one in a collection
		final VolatileDataFootprint catalogDataStore = this.persistenceService.measureVolatileData();
		VolatileDataFootprint footprint = catalogDataStore;
		for (final EntityCollection collection : this.entityCollections.values()) {
			footprint = footprint.plus(collection.measureVolatileData());
		}
		return new VolatileStateStatistics(
			footprint.totalSizeIncludingVolatileDataBytes(),
			footprint.nonFlushedRecordCount(),
			footprint.nonFlushedSizeBytes(),
			footprint.oldestRecordKeptTimestamp(),
			VolatileStateProjection.toDataStoreVolatileState(catalogDataStore)
		);
	}

	/**
	 * Breaks the catalog's own data store down by storage-part type - the file holding the catalog schema, the
	 * headers and the catalog-level indexes. There is deliberately no sum across the entity collections: each keeps
	 * its records - its entity schema included - in its own data store, and adding records of different types out of
	 * different data stores produces a number with no operational meaning. A collection's own breakdown is fetched
	 * through its collection-level snapshot.
	 *
	 * @return the {@link CatalogStatisticsComponent#STORAGE_COMPOSITION} component
	 */
	@Nonnull
	private StorageCompositionStatistics composeStorageParts() {
		return new StorageCompositionStatistics(
			StoragePartProjection.toStoragePartUsage(this.persistenceService.measureStoragePartComposition())
		);
	}

	/**
	 * Describes who this catalog is and what mode it runs in. Shared by the catalog-level and the collection-level
	 * statistics snapshots, so a client can tell which catalog version each of them observed.
	 *
	 * @return the identity component of the statistics model
	 */
	@Nonnull
	public CatalogIdentity getIdentity() {
		final CatalogState catalogState = getCatalogState();
		return new CatalogIdentity(
			getCatalogId(),
			getName(),
			catalogState,
			getVersion(),
			this.readOnly.get(),
			!catalogState.isActive(),
			supportsTransaction(),
			isGoingLive(),
			this.entityCollections.size()
		);
	}

	/**
	 * Lists the entity collections the catalog holds. Carries no statistics - it is the inventory a client needs
	 * before it can ask any single collection for its numbers.
	 *
	 * @return the {@link CatalogStatisticsComponent#COLLECTIONS} component
	 */
	@Nonnull
	private CollectionsInfo collectCollectionInventory() {
		final CollectionInfo[] collections = new CollectionInfo[this.entityCollections.size()];
		int index = 0;
		for (final EntityCollection collection : this.entityCollections.values()) {
			collections[index++] = new CollectionInfo(
				collection.getEntityType(),
				collection.getEntityTypePrimaryKey()
			);
		}
		return new CollectionsInfo(collections);
	}

	/**
	 * Counts the indexes of the whole catalog. Each collection answers from the size of its index map, so the cost is
	 * independent of how large those indexes are - which is what allows this component to stay catalog-level.
	 *
	 * **The catalog-level index is one per {@link Scope}, not one per catalog.** `LIVE` always exists; `ARCHIVED` is
	 * created lazily by {@link #getCatalogIndex(Scope)} the first time something is indexed in that scope, so a
	 * catalog holding archived globally-unique data has two. Counting a hard-coded one undercounted every such
	 * catalog, and would undercount further the day a third scope is added - hence the loop over
	 * {@link Scope#values()} rather than a constant.
	 *
	 * The number counts index *instances*, not non-empty ones: the `LIVE` catalog index exists from the moment the
	 * catalog does, whether or not any globally-unique attribute has ever been written to it.
	 *
	 * @return number of indexes including every scope's catalog-level index
	 */
	private long countIndexes() {
		// every scope whose catalog-level index has actually been created, then every collection adds its own
		long totalIndexCount = 0L;
		for (final Scope scope : Scope.values()) {
			if (getCatalogIndexIfExits(scope).isPresent()) {
				totalIndexCount++;
			}
		}
		for (final EntityCollection collection : this.entityCollections.values()) {
			totalIndexCount += collection.getIndexCount();
		}
		return totalIndexCount;
	}

	/**
	 * Collects the catalog-level index of every scope that has actually been created.
	 *
	 * A scope whose index has never been created contributes nothing rather than an empty entry - the `ARCHIVED` index
	 * is created lazily, and reporting it as present-but-empty would be indistinguishable from a scope that exists and
	 * genuinely holds no globally-unique value.
	 *
	 * @return the existing catalog indexes, in {@link Scope#values()} order
	 */
	@Nonnull
	private List<CatalogIndex> collectCatalogIndexes() {
		final Scope[] scopes = Scope.values();
		final List<CatalogIndex> catalogIndexes = new ArrayList<>(scopes.length);
		for (final Scope scope : scopes) {
			getCatalogIndexIfExits(scope).ifPresent(catalogIndexes::add);
		}
		return catalogIndexes;
	}

	/**
	 * {@inheritDoc}
	 *
	 * For a published lineage, terminate only the current instance named by the engine state, or the instance
	 * that a lifecycle transition just detached. Successors created by go-live and ALIVE commits share the
	 * catalog persistence service, transaction manager and continuing collections' persistence services.
	 * Terminating the current instance closes these shared resources for the whole lineage.
	 *
	 * Concurrent calls on the same instance wait for the first call to finish and then return.
	 */
	@Override
	public void terminate() {
		this.terminationLock.lock();
		try {
			if (isTerminated()) {
				return;
			}
			try {
				terminateInternally();
			} finally {
				try {
					this.persistenceService.close();
				} finally {
					this.fulltextAnalyzerRegistry.close();
				}
			}
		} finally {
			this.terminationLock.unlock();
		}
	}

	@Override
	public boolean isTerminated() {
		return this.persistenceService.isClosed();
	}

	/**
	 * Returns the lock a call of this catalog's read-write session holds for its whole duration while the catalog is
	 * warming up, so that {@link #terminate()} cannot publish while the call is still running - see
	 * {@link #warmUpCallLock}.
	 *
	 * @return the lock of a `WARMING_UP` instance, or `null` for an `ALIVE` one, whose sessions change nothing in
	 *         place and therefore take no lock at all
	 */
	@Nullable
	public ReentrantLock getWarmUpCallLock() {
		return this.state == CatalogState.WARMING_UP ? this.warmUpCallLock : null;
	}

	/**
	 * Sets the read-only state of the object.
	 *
	 * @param readOnly a boolean value indicating whether the object should be set to read-only (true)
	 *                 or writable (false).
	 */
	public void setReadOnly(boolean readOnly) {
		this.readOnly.set(readOnly);
	}

	/**
	 * Applies an internal mutation: a catalog schema mutation to this catalog, an entity mutation to the collection of
	 * its entity type.
	 *
	 * This is the entry of mutations replayed from the write-ahead log, which belong to no session; session writes use
	 * {@link #applyMutation(EvitaSessionContract, CatalogBoundMutation)}. An entity mutation is applied through
	 * {@link EntityCollection#applyMutation(EntityMutation)} as an already committed one: a reference-histogram value
	 * its withdrawal misses is not refused, whatever {@link MissingHistogramValueBehavior} the engine started with.
	 *
	 * @param evita the engine applying the mutation
	 * @param mutation the mutation to apply
	 * @throws InvalidMutationException when the mutation is neither a catalog schema nor an entity mutation
	 */
	public void applyMutation(
		@Nonnull EvitaContract evita, @Nonnull Mutation mutation
	) throws InvalidMutationException {
		if (mutation instanceof LocalCatalogSchemaMutation schemaMutation) {
			// apply schema mutation to the catalog
			updateSchema(evita, null, schemaMutation);
		} else if (mutation instanceof EntityMutation entityMutation) {
			getCollectionForEntityOrThrowException(entityMutation.getEntityType())
				.applyMutation(entityMutation);
		} else {
			throw new InvalidMutationException(
				"Unexpected mutation type: " + mutation.getClass().getName(),
				"Unexpected mutation type."
			);
		}
	}

	@Nonnull
	public Optional<EntityCollection> getCollectionForEntityInternal(@Nonnull String entityType) {
		return ofNullable(this.entityCollections.get(entityType));
	}

	/**
	 * Returns reference to the main catalog index that allows fast lookups for entities across all types or empty
	 * value if the index does not exist.
	 */
	@Nonnull
	public Optional<CatalogIndex> getCatalogIndexIfExits(@Nonnull Scope scope) {
		return scope == Scope.ARCHIVED ? ofNullable(this.archiveCatalogIndex.get()) : of(this.catalogIndex);
	}

	/**
	 * Returns reference to the main catalog index that allows fast lookups for entities across all types.
	 */
	@Nonnull
	public CatalogIndex getCatalogIndex(@Nonnull Scope scope) {
		if (scope == Scope.ARCHIVED) {
			// The archived index is lazily initialized on first archived-scope access. Create the candidate before
			// publishing it, then CAS it in; a candidate that loses the race is simply discarded (and GC'd). The
			// catalog index no longer holds a catalog back-reference, so no attach step is needed here.
			CatalogIndex existing = this.archiveCatalogIndex.get();
			if (existing == null) {
				final CatalogIndex candidate = new CatalogIndex(
					Scope.ARCHIVED, this.evitaConfiguration.server().usageStatisticsTracking(),
					getAttributeNormalizationResolver()
				);
				existing = this.archiveCatalogIndex.compareAndSet(null, candidate) ?
					candidate : this.archiveCatalogIndex.get();
			}
			return existing;
		} else {
			return this.catalogIndex;
		}
	}

	/**
	 * The per-capability usage counters of the **catalog schema's own attributes** - see {@link #usageRegistry} for
	 * what they mean and how long they live. Like the collection-level registries, this is the same instance for every
	 * version of one logical catalog, so a caller may hold on to it across a commit; what it must not do is read the
	 * numbers as belonging to a particular catalog version.
	 *
	 * @return the registry counting the capabilities of this catalog's global attributes
	 */
	@Nonnull
	public SchemaCapabilityUsageRegistry getUsageRegistry() {
		return this.usageRegistry;
	}

	/**
	 * Returns the registry of the analyzers this catalog's fulltext indexes are built and read back with - shared by
	 * every collection and every version of this catalog, see {@link #fulltextAnalyzerRegistry}.
	 *
	 * @return the catalog's analyzer registry
	 */
	@Nonnull
	public FulltextAnalyzerRegistry getFulltextAnalyzerRegistry() {
		return this.fulltextAnalyzerRegistry;
	}

	/**
	 * Returns the installed analysis steps and compiled key functions, shared by collections and catalog snapshots.
	 *
	 * @return catalog-owned analysis registry
	 */
	@Nonnull
	public AnalysisStepRegistry getAnalysisStepRegistry() {
		return this.analysisStepRegistry;
	}

	/**
	 * Returns the catalog-scoped resolver binding catalog structures directly to catalog rows at creation and reload.
	 *
	 * @return resolver borrowing the authoritative global rows
	 */
	@Nonnull
	public AttributeNormalizationResolver getAttributeNormalizationResolver() {
		return new BuiltWithAttributeNormalizationResolver(this.analysisStepRegistry,
			AttributeNormalizationPolicy.EMPTY, getGlobalAttributeNormalizationRows(), true);
	}

	/**
	 * Authoritative global policy shared by catalog unique trees and every adopting collection.
	 *
	 * @return immutable non-empty built-with global rows
	 */
	@Nonnull
	public Map<String, List<AnalysisStep>> getGlobalAttributeNormalizationRows() {
		return Objects.requireNonNull(this.globalAttributeNormalizationRows.get());
	}

	/**
	 * Checks both catalog scopes and actual adopting collections, including retained orphaned global footprints.
	 *
	 * @param name   name of the global attribute
	 * @param probes per-collection key predicates, filled lazily so each collection is probed at most once per call
	 *               chain
	 * @return `true` when any scope or adopting collection holds String keys of the attribute
	 */
	private boolean hasGlobalStringKeys(
		@Nonnull String name, @Nonnull Map<EntityCollection, Predicate<AttributeIndexKey>> probes
	) {
		final AttributeIndexKey identity = new AttributeIndexKey(null, name, null);
		for (final EntityCollection collection : this.entityCollections.values()) {
			if (collection.getNormalizationPolicy().globalAttributes().contains(name) &&
				probes.computeIfAbsent(collection, EntityCollection::createStringKeyPredicate).test(identity)) {
				return true;
			}
		}
		final CatalogIndex archived = this.archiveCatalogIndex.get();
		return hasCatalogStringKeys(this.catalogIndex, name) ||
			(archived != null && hasCatalogStringKeys(archived, name));
	}

	/**
	 * Tests catalog unique trees without invoking their storage emitters.
	 *
	 * @param index the catalog index of one scope
	 * @param name  name of the global attribute
	 * @return `true` when a non-empty String unique tree of the attribute exists in the index
	 */
	private static boolean hasCatalogStringKeys(@Nonnull CatalogIndex index, @Nonnull String name) {
		for (final Map.Entry<AttributeKey, GlobalUniqueIndex> entry : index.getGlobalUniqueIndexes().entrySet()) {
			final GlobalUniqueIndex uniqueIndex = entry.getValue();
			final Class<?> type = uniqueIndex.getType();
			final Class<?> plainType = type.isArray() ? type.getComponentType() : type;
			if (entry.getKey().attributeName().equals(name) && plainType == String.class && !uniqueIndex.isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Reconciles global rows before cascading the new declaration to collections.
	 *
	 * @param updatedSchema the catalog schema whose global attribute declarations the rows are reconciled against
	 */
	private void reconcileGlobalNormalization(@Nonnull CatalogSchemaContract updatedSchema) {
		final Map<String, List<AnalysisStep>> rows = new HashMap<>(getGlobalAttributeNormalizationRows());
		final Map<EntityCollection, Predicate<AttributeIndexKey>> probes = CollectionUtils.createHashMap(
			this.entityCollections.size());
		final Set<String> names = new HashSet<>(rows.keySet());
		names.addAll(updatedSchema.getAttributes().keySet());
		for (final String name : names) {
			final GlobalAttributeSchemaContract attribute = updatedSchema.getAttribute(name).orElse(null);
			final List<AnalysisStep> effective = rows.getOrDefault(name, List.of());
			final List<AnalysisStep> declared = attribute == null ? List.of() : attribute.getNormalization();
			if (attribute == null || attribute.getPlainType() != String.class) {
				if (effective.isEmpty()) {
					continue;
				} else if (!hasGlobalStringKeys(name, probes)) {
					rows.remove(name);
				} else {
					AttributeNormalizationReconciler.warn(getName(), new AttributeIndexKey(null, name, null),
						declared, effective);
				}
			} else if (!declared.equals(effective)) {
				if (hasGlobalStringKeys(name, probes)) {
					AttributeNormalizationReconciler.warn(getName(), new AttributeIndexKey(null, name, null),
						declared, effective);
				} else if (declared.isEmpty()) {
					rows.remove(name);
				} else {
					rows.put(name, List.copyOf(declared));
				}
			}
		}
		if (!rows.equals(getGlobalAttributeNormalizationRows())) {
			adoptGlobalNormalizationRows(Map.copyOf(rows));
		}
	}

	/**
	 * Publishes changed catalog rows and refreshes actual adopters, including compensating failed schema changes.
	 *
	 * @param rows the complete set of built-with global rows to publish; nothing happens when equal to the current one
	 */
	private void adoptGlobalNormalizationRows(@Nonnull Map<String, List<AnalysisStep>> rows) {
		final Map<String, List<AnalysisStep>> previous = getGlobalAttributeNormalizationRows();
		if (!rows.equals(previous)) {
			this.globalAttributeNormalizationRows.set(rows);
			final AttributeNormalizationResolver resolver = getAttributeNormalizationResolver();
			this.catalogIndex.useNormalizationResolver(resolver);
			final CatalogIndex archived = this.archiveCatalogIndex.get();
			if (archived != null) {
				archived.useNormalizationResolver(resolver);
			}
			final Set<String> changedNames = new HashSet<>(previous.keySet());
			changedNames.addAll(rows.keySet());
			changedNames.removeIf(name -> Objects.equals(previous.get(name), rows.get(name)));
			for (final EntityCollection collection : this.entityCollections.values()) {
				if (!Collections.disjoint(changedNames, collection.getNormalizationPolicy().globalAttributes())) {
					collection.refreshNormalizationResolver();
				}
			}
			if (rows.isEmpty()) {
				this.dataStoreBuffer.removeByPrimaryKey(getVersion(), 1, GlobalAttributeNormalizationStoragePart.class);
			} else {
				this.dataStoreBuffer.update(getVersion(), new GlobalAttributeNormalizationStoragePart(rows));
			}
		}
	}

	/**
	 * Returns the engine-wide submitted-search policy shared by catalog generations.
	 * @return the policy mapped at engine startup
	 */
	@Nonnull
	public FulltextTypoParameters getFulltextTypoParameters() {
		return this.evita.getFulltextTypoParameters();
	}

	/**
	 * Reads the server-wide switch for text-match classification.
	 * @return true when finished queries can be classified for a subscriber
	 */
	public boolean isTextMatchMetricEnabled() {
		return this.evitaConfiguration.fulltext().textMatchMetric();
	}

	/**
	 * Whether this catalog counts how often its indexes and schema capabilities are queried against how often they are
	 * maintained - the server-wide `server.usageStatisticsTracking` switch, answered here so that the index-creation
	 * sites and the query and write paths all read the one value rather than each reaching for the configuration.
	 *
	 * It is deliberately **not** re-read per index: a catalog holding some indexes that observe and some that do not
	 * would report two different meanings for the same zero, and the switch cannot change under a running catalog.
	 *
	 * @return true when the usage counters are maintained
	 */
	public boolean isUsageStatisticsTracked() {
		return this.evitaConfiguration.server().usageStatisticsTracking();
	}

	/**
	 * Returns the session write policy for a missing reference-histogram value, fixed at engine start by
	 * {@link MissingHistogramValueBehavior#fromSystemProperty()}.
	 *
	 * @return the behavior on a missing histogram value
	 */
	@Nonnull
	public MissingHistogramValueBehavior getMissingHistogramValueBehavior() {
		return this.missingHistogramValueBehavior;
	}

	/**
	 * Returns {@link EntitySchema} for passed `entityType` or throws {@link IllegalArgumentException} if schema for
	 * this type is not yet known.
	 */
	@Nonnull
	public <T extends EntityIndex> Optional<T> getEntityIndexIfExists(
		@Nonnull String entityType, @Nonnull EntityIndexKey indexKey, @Nonnull Class<T> expectedType) {
		final EntityCollection targetCollection = ofNullable(this.entityCollections.get(entityType))
			.orElseThrow(() -> new CollectionNotFoundException(entityType));
		final EntityIndex entityIndex = targetCollection.getIndexByKeyIfExists(indexKey);
		if (entityIndex == null) {
			return empty();
		} else if (expectedType.isInstance(entityIndex)) {
			//noinspection unchecked
			return of((T) entityIndex);
		} else {
			throw new GenericEvitaInternalError(
				"Expected index of type " + expectedType.getName() + " but got " + entityIndex.getClass()
					.getName() + ".",
				"Expected different type of entity index."
			);
		}
	}

	/**
	 * Returns internally held {@link CatalogSchema}.
	 */
	@Nonnull
	public CatalogSchema getInternalSchema() {
		return Objects.requireNonNull(this.schema.get()).getDelegate();
	}

	/**
	 * Returns the catalog-level expression trigger registry. Used by `EntityIndexLocalMutationExecutor`
	 * post-processing to discover which cross-entity triggers need to fire when a mutation occurs.
	 *
	 * @return the current expression trigger registry (never `null`)
	 */
	@Nonnull
	public CatalogExpressionTriggerRegistry getExpressionTriggerRegistry() {
		return Objects.requireNonNull(this.expressionTriggerRegistry.get());
	}

	/**
	 * Updates schema in the map index on schema change, and rebuilds the expression trigger registry
	 * for the changed entity type.
	 *
	 * An entity schema update plans its bindings before exchanging schemas. A collection rename or replacement
	 * exchanges the planned relabels first and then installs the planned bindings. Each exchange updates this
	 * index, so the deferred trigger rebuild sees the resolved schemas of all affected collections.
	 *
	 * When called from within a batched `updateSchema(...)` call (a frame is present on
	 * {@link #PENDING_TRIGGER_REBUILDS}), the rebuild is deferred until after all mutations in the
	 * batch have been applied — cross-entity trigger validation then sees the final, consistent
	 * schema rather than a transient intermediate state.
	 *
	 * @param entitySchema updated entity schema
	 */
	public void entitySchemaUpdated(@Nonnull EntitySchemaContract entitySchema) {
		this.entitySchemaIndex.put(entitySchema.getName(), entitySchema);
		markEntityTypeForTriggerRebuild(entitySchema.getName());
	}

	/**
	 * Removes the entity schema from the map index, and purges all triggers owned by the removed
	 * entity type from the expression trigger registry. If a batched `updateSchema(...)` call is
	 * currently running, the purge is deferred like in {@link #entitySchemaUpdated}.
	 *
	 * @param entityType the type of the entity schema to be removed
	 */
	public void entitySchemaRemoved(@Nonnull String entityType) {
		this.entitySchemaIndex.remove(entityType);
		markEntityTypeForTriggerRebuild(entityType);
	}

	@Override
	public DataStoreChanges createLayer() {
		// no dirty-index-key capture: the catalog-level index map is merged whole, never pruned
		return new DataStoreChanges(
			Transaction.createTransactionalPersistenceService(
				this.persistenceService.getStoragePartPersistenceService(getVersion())
			)
		);
	}

	@Override
	public void removeLayer(@Nonnull TransactionalLayerMaintainer transactionalLayer) {
		this.globalAttributeNormalizationRows.removeLayer(transactionalLayer);
		transactionalLayer.removeTransactionalMemoryLayerIfExists(this);
		this.schema.removeLayer(transactionalLayer);
		this.entityCollections.removeLayer(transactionalLayer);
		this.catalogIndex.removeLayer(transactionalLayer);
		final CatalogIndex theArchiveCatalogIndex = this.archiveCatalogIndex.get();
		if (theArchiveCatalogIndex != null) {
			theArchiveCatalogIndex.removeLayer(transactionalLayer);
		}
		this.entityCollectionsByPrimaryKey.removeLayer(transactionalLayer);
		this.entitySchemaIndex.removeLayer(transactionalLayer);
		this.expressionTriggerRegistry.removeLayer(transactionalLayer);
	}

	/**
	 * Unlike the inherited contract, returns this catalog itself when the transaction left no layer of its own on the
	 * catalog and merging hands back the very instances this catalog already holds - catalog indexes, collections and
	 * expression trigger registry alike. The catalog resolves its layer from `transactionalLayer`.
	 *
	 * @param layer the layer supplied by the transactional memory interface
	 * @param transactionalLayer the layers to merge
	 * @return the committed catalog
	 */
	@Nonnull
	@Override
	public Catalog createCopyWithMergedTransactionalMemory(
		@Nullable DataStoreChanges layer,
		@Nonnull TransactionalLayerMaintainer transactionalLayer
	) {
		/* the version is incremented via. {@link #setVersion} method */
		final long newCatalogVersionId = transactionalLayer.getStateCopyWithCommittedChanges(this.versionId)
			.orElseThrow();
		final CatalogSchemaDecorator newSchema = transactionalLayer.getStateCopyWithCommittedChanges(this.schema)
			.orElseThrow();
		final Map<String, List<AnalysisStep>> committedRows = transactionalLayer
			.getStateCopyWithCommittedChanges(this.globalAttributeNormalizationRows).orElseThrow();
		final DataStoreChanges transactionalChanges = transactionalLayer.getTransactionalMemoryLayerIfExists(this);

		final MapChanges<String, EntityCollection> collectionChanges = transactionalLayer.getTransactionalMemoryLayerIfExists(
			this.entityCollections);
		// the headers of the flush that preceded this merge, if there was one; they alone know about a compaction
		final Map<Integer, EntityCollectionHeader> flushedHeaders = this.flushedHeadersByPrimaryKey;
		this.flushedHeadersByPrimaryKey = null;
		if (collectionChanges == null) {
			if (flushedHeaders != null) {
				// no collection was created, renamed or dropped, but a flush may still have compacted one
				final EntityCollectionHeader[] headers = new EntityCollectionHeader[this.entityCollections.size()];
				int headerIndex = 0;
				for (EntityCollection entityCollection : this.entityCollections.values()) {
					headers[headerIndex++] = flushedHeaders.getOrDefault(
						entityCollection.getEntityTypePrimaryKey(), entityCollection.getEntityCollectionHeader());
				}
				this.persistenceService.updateEntityCollectionHeaders(newCatalogVersionId, headers);
			}
		} else {
			// A collection is identified by its primary key, never by its name: names are what a transaction moves
			// around (swaps them through a temporary one, chains them, reuses a freed one for a new collection),
			// and the key is the only thing that stays with the collection throughout.
			final Map<String, EntityCollection> originalCollectionContents = collectionChanges.getMapDelegate();
			final Map<Integer, String> originalNamesByPrimaryKey = CollectionUtils.createHashMap(
				originalCollectionContents.size());
			for (Entry<String, EntityCollection> original : originalCollectionContents.entrySet()) {
				originalNamesByPrimaryKey.put(original.getValue().getEntityTypePrimaryKey(), original.getKey());
			}
			// the collections the transaction leaves behind, by name
			final Map<String, EntityCollection> survivingCollections = CollectionUtils.createHashMap(
				originalCollectionContents.size() + collectionChanges.getModifiedKeys().size());
			survivingCollections.putAll(originalCollectionContents);
			collectionChanges.getRemovedKeys().forEach(survivingCollections::remove);
			survivingCollections.putAll(collectionChanges.getModifiedKeys());
			final Set<Integer> survivingPrimaryKeys = CollectionUtils.createHashSet(survivingCollections.size());
			for (EntityCollection survivor : survivingCollections.values()) {
				survivingPrimaryKeys.add(survivor.getEntityTypePrimaryKey());
			}

			// headers of the collections whose files this merge has just produced; every other collection keeps the
			// header its last flush stored, which is the only one that names its newest data file
			final Map<String, EntityCollectionHeader> producedHeaders = CollectionUtils.createHashMap(
				collectionChanges.getModifiedKeys().size());
			for (Entry<String, EntityCollection> updatedKey : collectionChanges.getModifiedKeys().entrySet()) {
				final EntityCollection updatedCollection = updatedKey.getValue();
				final String newEntityType = updatedKey.getKey();
				final int collectionKey = updatedCollection.getEntityTypePrimaryKey();
				final String originalEntityType = originalNamesByPrimaryKey.get(collectionKey);
				// A collection created in this round has no source entry in the previous catalog header. Its flush
				// identifies the file by the name and generation under which it was originally opened.
				final EntityCollectionHeader createdHeader = originalEntityType == null ?
					lastKnownHeader(newCatalogVersionId, updatedCollection, flushedHeaders) : null;
				final String storedEntityType = createdHeader == null ? originalEntityType : createdHeader.entityType();
				if (!newEntityType.equals(storedEntityType)) {
					final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader>
						newPersistenceService = createdHeader == null ?
						this.persistenceService.replaceCollectionWith(
							newCatalogVersionId, storedEntityType, collectionKey, newEntityType
						) :
						this.persistenceService.replaceCollectionWith(
							newCatalogVersionId, createdHeader, newEntityType
						);
					final EntityCollection renamedCollection = updatedCollection.createCopyWithNewPersistenceService(
						newCatalogVersionId, CatalogState.ALIVE, newPersistenceService
					);
					this.entityCollections.put(newEntityType, renamedCollection);
					survivingCollections.put(newEntityType, renamedCollection);
					producedHeaders.put(newEntityType, renamedCollection.getEntityCollectionHeader());
				}
			}
			for (Entry<String, EntityCollection> original : originalCollectionContents.entrySet()) {
				final EntityCollection droppedCollection = original.getValue();
				if (!survivingPrimaryKeys.contains(droppedCollection.getEntityTypePrimaryKey())) {
					// the header the collection was last flushed with names its newest file; the collection object
					// may still hold the service from before a compaction
					this.persistenceService.deleteEntityCollection(
						newCatalogVersionId,
						lastKnownHeader(newCatalogVersionId, droppedCollection, flushedHeaders)
					);
					droppedCollection.removeLayer(transactionalLayer);
				}
			}

			// update catalog header with new entity collection headers
			final EntityCollectionHeader[] survivingHeaders = new EntityCollectionHeader[survivingCollections.size()];
			int headerIndex = 0;
			for (Entry<String, EntityCollection> survivor : survivingCollections.entrySet()) {
				final EntityCollectionHeader producedHeader = producedHeaders.get(survivor.getKey());
				survivingHeaders[headerIndex++] = producedHeader != null ?
					producedHeader :
					lastKnownHeader(newCatalogVersionId, survivor.getValue(), flushedHeaders);
			}
			this.persistenceService.updateEntityCollectionHeaders(newCatalogVersionId, survivingHeaders);
		}

		final Map<String, EntityCollection> possiblyUpdatedCollections = transactionalLayer.getStateCopyWithCommittedChanges(
			this.entityCollections);
		final CatalogIndex possiblyUpdatedCatalogIndex = transactionalLayer.getStateCopyWithCommittedChanges(
			this.catalogIndex);
		final CatalogIndex theArchiveCatalogIndex = this.archiveCatalogIndex.get();
		final CatalogIndex possiblyUpdatedArchiveCatalogIndex = theArchiveCatalogIndex == null ?
			null :
			of(transactionalLayer.getStateCopyWithCommittedChanges(theArchiveCatalogIndex))
				.filter(it -> !it.isEmpty())
				.orElse(null);
		transactionalLayer.removeTransactionalMemoryLayerIfExists(this.entityCollectionsByPrimaryKey);
		transactionalLayer.removeTransactionalMemoryLayerIfExists(this.entitySchemaIndex);
		// Carry forward the registry built by the transaction. A full rebuild would walk every schema
		// on every commit, and its factories could reject a definition after the WAL is durable,
		// when the commit can no longer be refused.
		final CatalogExpressionTriggerRegistry mergedExpressionTriggerRegistry =
			transactionalLayer.getStateCopyWithCommittedChanges(this.expressionTriggerRegistry).orElseThrow();

		if (transactionalChanges != null) {
			final StoragePartPersistenceService<?> storagePartPersistenceService = this.persistenceService.getStoragePartPersistenceService(
				newCatalogVersionId);
			if (newSchema.version() != this.lastPersistedSchemaVersion) {
				final CatalogSchemaStoragePart storagePart = new CatalogSchemaStoragePart(newSchema.getDelegate());
				storagePartPersistenceService.putStoragePart(storagePart.getStoragePartPK(), storagePart);
			}

			// when we register all storage parts for persisting we can now release transactional memory
			transactionalLayer.removeTransactionalMemoryLayer(this);

			return new Catalog(
				newCatalogVersionId,
				getCatalogState(),
				possiblyUpdatedCatalogIndex,
				possiblyUpdatedArchiveCatalogIndex,
				possiblyUpdatedCollections.values(),
				mergedExpressionTriggerRegistry,
				this,
				committedRows
			);
		} else {
			// A bound transaction can still see its merged registry, so compare with the committed value.
			if (possiblyUpdatedCatalogIndex != this.catalogIndex ||
				possiblyUpdatedArchiveCatalogIndex != theArchiveCatalogIndex ||
				mergedExpressionTriggerRegistry != this.expressionTriggerRegistry.get(null) ||
				possiblyUpdatedCollections
					.entrySet()
					.stream()
					.anyMatch(it -> this.entityCollections.get(it.getKey()) != it.getValue())
			) {
				return new Catalog(
					newCatalogVersionId,
					getCatalogState(),
					possiblyUpdatedCatalogIndex,
					possiblyUpdatedArchiveCatalogIndex,
					possiblyUpdatedCollections.values(),
					mergedExpressionTriggerRegistry,
					this,
					committedRows
				);
			} else {
				// no changes present we can return self
				return this;
			}
		}
	}

	/**
	 * Refuses schema changes in the transactional layer that add a reflection chain - a reflected reference whose
	 * source is itself a reflected reference - to the schema the layer started from.
	 *
	 * A live transaction is checked before its changes reach the shared WAL, against the schema it started from. Trunk
	 * incorporation checks every transaction that changed the schema again, but the transactions of one incorporation
	 * round share a single transactional memory, so there the round's cumulative schema is compared with the schema
	 * before the round. Startup replay compares each transaction with the one before it instead, see
	 * {@link #createReplayReflectionChainValidator()}. A layer that did not touch the schema index returns at once, so
	 * a data-only commit pays one lookup. Each schema graph is paired with its own collection name lookup, so a
	 * surviving primary key can be followed to its current name. The schema map contains immutable values, so reading
	 * its merged view leaves its diff layer available.
	 *
	 * @param transactionalLayer the transaction's schema changes and original schema
	 * @throws InvalidSchemaMutationException when the changes add a reflection chain
	 */
	public void validateReflectionChains(@Nonnull TransactionalLayerMaintainer transactionalLayer) {
		validateReflectionChainsAgainst(transactionalLayer, null);
	}

	/**
	 * Creates the reflection chain check for one round of startup WAL replay. The round replays every transaction
	 * beyond the checkpoint in one shared transactional memory, and the schema before the round cannot tell a
	 * collection recreated in one transaction and renamed in a later one from a removed collection and an unrelated
	 * new one. The check therefore compares each transaction that changed the schema with the chains the previous
	 * such transaction of the round left, as the live path compares each transaction with the schema it started from.
	 * The check holds only the chains it collected, and the round discards it when it ends.
	 *
	 * @return the check to run on the round's transactional layer after each transaction that changed the schema
	 */
	@Nonnull
	public Consumer<TransactionalLayerMaintainer> createReplayReflectionChainValidator() {
		return new Consumer<>() {
			/** Chains after the round's previous schema transaction, or `null` while the round has none. */
			@Nullable private ReflectionChains previousChains;

			@Override
			public void accept(@Nonnull TransactionalLayerMaintainer transactionalLayer) {
				this.previousChains = validateReflectionChainsAgainst(transactionalLayer, this.previousChains);
			}
		};
	}

	/**
	 * Refuses reflection chains that the schema changes in the transactional layer add to the supplied chains, or to
	 * the schema the layer started from when no chains are supplied.
	 *
	 * @param transactionalLayer the schema changes and original schema
	 * @param previousChains     the chains to compare with, or `null` to compare with the schema the layer started from
	 * @return the chains of the changed schema, or `previousChains` when the layer did not touch the schema index
	 * @throws InvalidSchemaMutationException when the changes add a reflection chain
	 */
	@Nullable
	private ReflectionChains validateReflectionChainsAgainst(
		@Nonnull TransactionalLayerMaintainer transactionalLayer,
		@Nullable ReflectionChains previousChains
	) {
		final MapChanges<String, EntitySchemaContract> changes =
			transactionalLayer.getTransactionalMemoryLayerIfExists(this.entitySchemaIndex);
		if (changes == null) {
			return previousChains;
		}
		final MapChanges<String, EntityCollection> collectionChanges =
			transactionalLayer.getTransactionalMemoryLayerIfExists(this.entityCollections);
		final Map<String, EntityCollection> originalCollections;
		final Function<String, EntityCollection> currentCollectionLookup;
		if (collectionChanges == null) {
			originalCollections = this.entityCollections;
			currentCollectionLookup = originalCollections::get;
		} else {
			originalCollections = collectionChanges.getMapDelegate();
			final Map<String, EntityCollection> modifiedCollections = collectionChanges.getModifiedKeys();
			final Set<String> removedCollections = collectionChanges.getRemovedKeys();
			currentCollectionLookup = name -> removedCollections.contains(name) ?
				null : modifiedCollections.getOrDefault(name, originalCollections.get(name));
		}
		final ReflectionChains currentChains = ReflectionChainValidator.collect(
			this.entitySchemaIndex.createCopyWithMergedTransactionalMemory(changes, transactionalLayer),
			currentCollectionLookup
		);
		ReflectionChainValidator.refuseNewChains(
			currentChains,
			previousChains == null ?
				ReflectionChainValidator.collect(changes.getMapDelegate(), originalCollections::get) : previousChains
		);
		return currentChains;
	}

	/**
	 * Checks the current warm-up schema against the baseline taken for its most recent publication.
	 *
	 * @throws InvalidSchemaMutationException when the schema adds a chain of reflected references
	 */
	public void validateWarmUpReflectionChains() {
		ReflectionChainValidator.refuseNewChains(
			ReflectionChainValidator.collect(this.entitySchemaIndex, this.entityCollections::get),
			this.publishedWarmUpReflectionChains
		);
	}

	/**
	 * Takes the current warm-up chains and collection names as the baseline for subsequent updates after checking
	 * them against the previous baseline. Called on the thread that takes the state for publication.
	 */
	private void captureWarmUpReflectionChains() {
		final ReflectionChains reflectionChains =
			ReflectionChainValidator.collect(this.entitySchemaIndex, this.entityCollections::get);
		ReflectionChainValidator.refuseNewChains(reflectionChains, this.publishedWarmUpReflectionChains);
		this.publishedWarmUpReflectionChains = reflectionChains;
	}

	/**
	 * Commits a Write-Ahead Log (WAL) for and processes the transaction.
	 *
	 * @param sessionCatalogVersion                  The catalog version the session is operating on (SNAPSHOT isolation version).
	 * @param transactionId                          The ID of the transaction to commit.
	 * @param catalogSchemaVersionAtTransactionStart catalog schema version valid at transaction start
	 * @param walPersistenceService                  The Write-Ahead Log persistence service.
	 * @param commitProgress                         The record that allows tracking the commit progress.
	 * @throws TransactionException If an unknown exception occurs while processing the transaction.
	 */
	public void commitWal(
		long sessionCatalogVersion,
		@Nonnull UUID transactionId,
		int catalogSchemaVersionAtTransactionStart,
		@Nonnull IsolatedWalPersistenceService walPersistenceService,
		@Nonnull CommitProgressRecord commitProgress
	) {
		try {
			this.transactionManager.commit(
				sessionCatalogVersion,
				transactionId,
				this.getSchema().version() - catalogSchemaVersionAtTransactionStart,
				walPersistenceService,
				commitProgress
			);
		} catch (Exception e) {
			if (e.getCause() instanceof TransactionException txException) {
				throw txException;
			} else {
				throw new TransactionException(
					"Unknown exception occurred while processing transaction!", e
				);
			}
		}
	}

	/**
	 * Retrieves the stream of committed mutations since the given catalogVersion. The first mutation in the stream
	 * will be {@link TransactionMutation} that evolved the catalog to the catalogVersion plus one. This method differs
	 * from {@link #getCommittedMutationStream(long)} in that it expects the WAL is being actively written to and
	 * the returned stream may be potentially infinite.
	 *
	 * @param startCatalogVersion     the catalog version to start reading from
	 * @param requestedCatalogVersion the minimal catalog version to finish reading
	 * @param versionSource           who chose those versions - {@link VersionSource#CLIENT} whenever either of
	 *                                them came in over an external API, so that a version which is not in the log
	 *                                is reported as a bad argument rather than as catalog damage
	 * @return The stream of committed mutations since the given catalogVersion
	 */
	@Nonnull
	public Stream<CatalogBoundMutation> getCommittedLiveMutationStream(
		long startCatalogVersion, long requestedCatalogVersion, @Nonnull VersionSource versionSource) {
		return this.persistenceService.getCommittedLiveMutationStream(
			startCatalogVersion, requestedCatalogVersion, versionSource
		);
	}

	/**
	 * Retrieves the last catalog version written in the WAL stream.
	 *
	 * @return the last catalog version written in the WAL stream
	 */
	public long getLastCatalogVersionInMutationStream() {
		return this.persistenceService.getLastCatalogVersionInMutationStream();
	}

	/**
	 * Retrieves the first catalog version present in the current WAL file segment. Primarily useful for diagnostic
	 * logging that needs to pin down the lower bound of the replay window reachable from the current WAL file.
	 *
	 * @return the first catalog version in the current WAL file, or `-1` if the current WAL file is empty
	 */
	public long getFirstCatalogVersionInMutationStream() {
		return this.persistenceService.getFirstCatalogVersionInMutationStream();
	}

	/**
	 * Retrieves the first catalog version the WAL can still replay once retention has removed older WAL files.
	 * See {@link CatalogPersistenceService#getFirstReplayableCatalogVersion()}.
	 *
	 * @return the first replayable catalog version, or `-1` when retention has not removed any WAL file
	 */
	public long getFirstReplayableCatalogVersion() {
		return this.persistenceService.getFirstReplayableCatalogVersion();
	}

	/**
	 * Method allows to immediately flush all information held in memory to the persistent storage. It stores
	 * an {@link EntityCollectionHeader} for every collection whose file offset index changed and, when anything
	 * changed at all, the catalog header that publishes them.
	 *
	 * **Warm-up only, and it says so by failing rather than by doing nothing.** In transactional
	 * ({@link CatalogState#ALIVE}) mode the very first statement fails its premise, because in that mode changes
	 * reach storage through a transaction and never through here. It also refuses when an earlier warm-up failure
	 * has made this instance's state unpublishable - see {@link #assertPublishable()} - and refuses **before** the
	 * destructive collect rather than after it. A failed warm-up schema batch whose restored schema could not be
	 * written has its in-memory schema written here, before the collect ({@link #restoredSchemaUnbuffered}).
	 *
	 * Callers must run {@link #validateWarmUpReflectionChains()} before calling this method, with no schema changes
	 * in between. This method captures the validated schema with the changes to publish. Its chain counts can only
	 * stay the same or shrink, so later sessions can safely compare against it while the future writes it.
	 *
	 * @return a future completing once every collection and the catalog header have been written. Its failure is
	 *         terminal for this instance: an exceptional completion raises the refusal barrier through the
	 *         future's own failure handler, before the future is observably complete, and a cancellation raises it
	 *         through the `whenComplete` backstop beside it - the changes this call popped are unreconstructible
	 *         either way. Nothing on disk is damaged in either case; the last published bootstrap record still
	 *         points at a complete state (see `.claude/rules/durability-model.md`).
	 * @throws InvalidSchemaMutationException when the captured schema adds a chain to the warm-up baseline
	 */
	@Nonnull
	public ProgressingFuture<Void> flush() {
		// if we're going live start with TRUE (force flush), otherwise start with false
		final boolean changeOccurred = getInternalSchema().version() != this.lastPersistedSchemaVersion;
		Assert.isPremiseValid(
			getCatalogState() == CatalogState.WARMING_UP,
			"Cannot flush catalog in transactional mode. Any changes could occur only in transaction!"
		);
		// refuse before the destructive collect below, not merely before the header write: collecting advances every
		// index's change-detection baseline, so a flush that is going to be refused anyway must not consume state on
		// its way to being refused
		assertPublishable();
		// counted in before anything is popped, and refused once the termination of this instance has begun: a flush
		// either started before the termination began, which then sees it in progress, or it pops nothing at all
		beginWarmUpFlush();
		// counts this flush out exactly once, on whichever completion path gets there first
		final AtomicBoolean countedOut = new AtomicBoolean();
		final Runnable countOut = () -> {
			if (countedOut.compareAndSet(false, true)) {
				this.warmUpFlushState.decrementAndGet();
			}
		};

		try {
			// repair before collecting, so a failed write leaves the changes available for the next publication
			if (this.restoredSchemaUnbuffered) {
				bufferCurrentSchema();
			}
		} catch (RuntimeException | Error ex) {
			countOut.run();
			throw ex;
		}

		final ProgressingFuture<Void> flushFuture;
		try {
			// this pops the CATALOG's own trapped changes here and now, on this thread, before a single collection
			// future is even constructed - while they are written only in the combine step below, once every
			// collection has flushed. A collection whose write fails therefore strands these already-popped changes
			// with no combine step to persist them, and the baselines they were collected against have already moved -
			// so the catalog can no longer publish anything (see the failure handler installed on the future below,
			// and the cancellation backstop beside it).
			final TrappedChanges trappedChanges = this.dataStoreBuffer.popTrappedChanges();
			// The caller checked this schema against the previous baseline on this thread. Counts can only stay
			// the same or shrink, so the early baseline is never more permissive than the published one.
			captureWarmUpReflectionChains();
			flushFuture = new ProgressingFuture<>(
				trappedChanges.getTrappedChangesCount(),
				// first flush all entity collections
				this.entityCollections
					.values()
					.stream()
					.map(EntityCollection::createFlushFuture)
					.toList(),
				// when all entity collections are flushed, we can update the catalog header
				(progress, collectionOfHeaders) -> {
					publishFlushedCollections(progress, collectionOfHeaders, changeOccurred, trappedChanges, countOut);
					return null;
				},
				// Whether a collection's write failed or the combine step itself did, this catalog's own collected
				// changes are lost either way, and the baselines they were collected against have already moved. No
				// later flush can reconstruct them, so this catalog may never publish again.
				//
				// **Installed as the future's own failure handler rather than as a `whenComplete` dependent, and the
				// difference is load-bearing.** `ProgressingFuture#completeExceptionally` runs this handler BEFORE it
				// delegates to `super.completeExceptionally`, so the refusal barrier stands before the future is
				// observably complete at all. A dependent registered here instead would run after the ones registered
				// later - `CompletableFuture` does not specify an order, and in practice pops its dependents
				// last-in-first-out - which puts it after the go-live operator's own dependent: that operator would
				// restore this catalog behind its name and resume its session registry while the barrier was still
				// missing, and a session admitted in that window would write to a catalog whose changes are already
				// lost. The handler itself can run more than once - two exceptional completions both invoke it before
				// `super.completeExceptionally` no-ops - but the mark behind it is compare-and-set guarded, so MARKING
				// twice is impossible and the first cause is the one that survives. The failed flush is counted out
				// only once the barrier stands: a termination that finds no flush in progress must never find the
				// barrier still missing for one that failed. The barrier logs a rejected deactivation dispatch
				// while the engine is active. The finally also counts out an unexpected failure while marking.
				failure -> {
					try {
						markUnpublishable(failure);
					} finally {
						countOut.run();
					}
				}
			);
		} catch (RuntimeException | Error ex) {
			// whatever was popped before the failure is lost with it, exactly as when the future fails - so the barrier
			// is raised first, and only then is the flush counted out, here, because no future exists that could
			try {
				markUnpublishable(ex);
			} finally {
				countOut.run();
			}
			throw ex;
		}
		// **The second half of the same barrier, and not a duplicate of the handler above.** The failure handler
		// covers an exceptional completion, and covers it EARLY - before the future is observably complete. It does
		// not cover CANCELLATION: `CompletableFuture#cancel` does not route through `completeExceptionally`, so the
		// handler never sees it. A cancelled warm-up flush has already popped its trapped changes and advanced the
		// baselines they were collected against, so it has exactly as much claim on the barrier as a failed one.
		// Nothing in the tree cancels this future today, and that is precisely why the dependent stays: a durability
		// barrier whose correctness rests on "nobody currently cancels this" is one refactor away from silently not
		// existing. `markUnpublishable` is compare-and-set guarded, so the pair cannot mark twice.
		//
		// The flush is counted out here only as the backstop for a cancellation, which reaches neither the last step
		// nor the failure handler - and only after the barrier stands. A flush that succeeded is counted out by its
		// last step, before the future completes: the dependents of the future run before this one, the session close
		// among them, and a termination right behind that close must not count a flush that has already published.
		flushFuture.whenComplete(
			(result, ex) -> {
				try {
					if (ex != null) {
						markUnpublishable(ex);
					}
				} finally {
					countOut.run();
				}
			}
		);
		return flushFuture;
	}

	/**
	 * Counts a warm-up flush in to {@link #warmUpFlushState}, unless the termination of this instance has begun.
	 *
	 * @throws InstanceTerminatedException when the termination has begun - the flush has popped nothing yet, so the
	 *                                     refusal costs nothing the termination does not drop anyway
	 */
	private void beginWarmUpFlush() {
		int state = this.warmUpFlushState.get();
		while (true) {
			if ((state & WARM_UP_TERMINATION_BEGUN) != 0) {
				throw new InstanceTerminatedException("catalog `" + getName() + "`");
			}
			final int witness = this.warmUpFlushState.compareAndExchange(state, state + 1);
			if (witness == state) {
				return;
			}
			state = witness;
		}
	}

	/**
	 * Refuses the caller once the termination of this warming-up instance has begun. Every step that writes a
	 * bootstrap record of a warming-up instance calls it under {@link #warmUpPublicationLock} - the last step of a
	 * flush, go-live and a rename - so that a termination either begins before the step and the step writes nothing,
	 * or waits for the step to finish.
	 *
	 * @throws InstanceTerminatedException when the termination has begun
	 */
	private void assertWarmUpTerminationNotBegun() {
		if ((this.warmUpFlushState.get() & WARM_UP_TERMINATION_BEGUN) != 0) {
			throw new InstanceTerminatedException("catalog `" + getName() + "`");
		}
	}

	/**
	 * The step {@link #flush()} ends with once every collection has been written: installs the collections whose write
	 * replaced them and, when anything changed, publishes through
	 * {@link #publishWarmUpState(TrappedChanges, List, IntConsumer, boolean)}.
	 *
	 * Runs under {@link #warmUpPublicationLock} from its check that the termination of this instance has not begun to
	 * the end of the header write, so a termination either begins first - and this step publishes nothing - or waits
	 * for the header write to end before it releases the collections and closes the storage. The check comes before
	 * the collections are installed too, so a step that lost the race touches nothing the termination is releasing.
	 * A step that succeeds counts the flush out before it lets the lock go, so the termination that waited for it
	 * finds no flush in progress; one that throws leaves that to the flush's failure handler.
	 *
	 * @param progress            the flush future, which the written trapped changes are reported to
	 * @param collectionOfHeaders the header of every collection as its write left it, with the collection to install
	 * @param changeOccurred      whether the catalog schema changed since the last publication
	 * @param catalogChanges      the catalog's own trapped changes, popped when the flush started
	 * @param countOut            counts the flush out of {@link #warmUpFlushState}, at most once
	 * @throws InstanceTerminatedException   when the termination of this instance has begun - what the flush wrote then
	 *                                       stays unreferenced, and the last published state stays the catalog's state,
	 *                                       which a reload recovers completely
	 * @throws CatalogUnpublishableException when something has made this catalog's state unpublishable since the
	 *                                       flush started
	 */
	private void publishFlushedCollections(
		@Nonnull ProgressingFuture<Void> progress,
		@Nonnull Collection<EntityCollectionHeaderWithCollection> collectionOfHeaders,
		boolean changeOccurred,
		@Nonnull TrappedChanges catalogChanges,
		@Nonnull Runnable countOut
	) {
		this.warmUpPublicationLock.lock();
		try {
			// the termination first here, unlike in `goLive()` and the rename: a barrier raised before this flush
			// began was refused at its entry, and a termination meeting it in progress raises the barrier itself
			assertWarmUpTerminationNotBegun();
			assertPublishable();
			final List<EntityCollectionHeader> entityHeaders = new ArrayList<>(collectionOfHeaders.size());
			// start with the changeOccurred flag, which is true is schema was changed or if we are going live
			boolean resolvedChangeOccurred = changeOccurred;
			for (EntityCollectionHeaderWithCollection collectionOfHeader : collectionOfHeaders) {
				// collect correct headers for each collection
				entityHeaders.add(updateIndexIfNecessary(collectionOfHeader));
				// set it to true if any of the collections changed
				resolvedChangeOccurred = resolvedChangeOccurred || collectionOfHeader.changeOccurred();
			}
			// if any of the collections changed, we need to flush the trapped changes and store the catalog header
			if (resolvedChangeOccurred) {
				publishWarmUpState(catalogChanges, entityHeaders, progress::updateProgress, false);
			}
			countOut.run();
		} finally {
			this.warmUpPublicationLock.unlock();
		}
	}

	/**
	 * Publishes the warm-up state of this catalog: writes the catalog's own trapped changes - among them the catalog
	 * index, which holds the values of globally unique attributes - and then stores the catalog header naming the
	 * given collection headers, whose bootstrap record makes that state the catalog's state.
	 *
	 * Both warm-up publishers end here, {@link #flush()} and the termination of a warming-up instance, so that what a
	 * publication consists of is written down once. A termination that stored the header without the catalog's
	 * trapped changes published entities whose globally unique values its catalog index did not hold, and kept the
	 * values of entities it no longer held. The caller pops the trapped changes rather than this method, because
	 * {@link #flush()} sizes its future by them before a single collection is written.
	 *
	 * A normal flush takes its chain baseline in {@link #flush()}, after validation at session close, go-live or
	 * mid-session DDL. It publishes here without consulting the live schema index. Shutdown holds the warm-up call
	 * lock and takes and validates its own baseline synchronously. Its check runs before the header is stored, so a
	 * refusal leaves only bytes no bootstrap record references, and the last published state stays the catalog's
	 * state.
	 *
	 * @param catalogChanges   the catalog's own trapped changes, popped from {@link #dataStoreBuffer} by the caller
	 * @param entityHeaders    the header of every entity collection, as its flush left it
	 * @param progressObserver observes how many of the trapped changes have been written
	 * @param shuttingDown     whether this publisher runs directly at shutdown, outside session validation
	 * @throws InvalidSchemaMutationException when `shuttingDown` and the schema adds a reflection chain to the last
	 *                                        published state
	 */
	private void publishWarmUpState(
		@Nonnull TrappedChanges catalogChanges,
		@Nonnull List<EntityCollectionHeader> entityHeaders,
		@Nonnull IntConsumer progressObserver,
		boolean shuttingDown
	) {
		this.persistenceService.flushTrappedUpdates(0L, catalogChanges, progressObserver);
		final CatalogHeader<LogRecordReference, CollectionReference> catalogHeader =
			this.persistenceService.getCatalogHeader(0L);
		Assert.isPremiseValid(
			catalogHeader != null && catalogHeader.catalogState() == CatalogState.WARMING_UP,
			"Catalog header is expected to be present in the storage in WARMING_UP flag!"
		);
		if (shuttingDown) {
			captureWarmUpReflectionChains();
		}
		this.persistenceService.storeHeader(
			this.catalogId,
			getCatalogState(),
			0L,
			this.entityTypeSequence.get(),
			null,
			entityHeaders,
			this.dataStoreBuffer
		);
		this.lastPersistedSchemaVersion = getInternalSchema().version();
	}

	/**
	 * Reports that a warm-up failure has left this catalog's in-memory state impossible to publish, so no bootstrap
	 * record may ever again be derived from it. The FIRST cause wins - it is the one that explains every refusal
	 * after it - and the deactivation it schedules is therefore issued exactly once.
	 *
	 * The failures that reach here leave the in-memory catalog untrustworthy as a source of a new published state:
	 *
	 * - A **flush that failed after collecting**. Collecting is destructive: it hands the pending parts over AND
	 *   advances every index's change-detection baseline, so a later flush would diff against baselines claiming the
	 *   lost changes are already on disk and publish a state silently missing them. The offset index drains its own
	 *   pending entries the same way, so records written since the last successful flush can also have become
	 *   unreachable to reads.
	 * - A **flush that was cancelled after collecting**, which has popped exactly as much and is worth exactly the
	 *   same barrier. It arrives through the `whenComplete` dependent beside the flush future's failure handler
	 *   rather than through the handler itself, because `CompletableFuture#cancel` does not route through
	 *   `completeExceptionally` and the handler therefore never sees a cancellation.
	 * - A **per-entity warm-up rollback that itself threw**. Warm-up writes go in place, so a rewind that fails
	 *   leaves the live indexes half-mutated - and because inverse replay stops at the first throw, a shared
	 *   structure can be left inconsistent for entities other than the one that failed.
	 * - A **collection rename or replacement that failed while applying its plan**. The source may already have
	 *   been exchanged and flushed with its new schema while the collection lookups still use the old name.
	 *
	 * **Nothing on disk is damaged in any of them.** Data files are append-only and the last bootstrap record still
	 * points at a complete, correct state; reloading the catalog recovers it entirely. This barrier exists so that no
	 * FUTURE publication derives a record from state that can no longer be trusted - see
	 * `.claude/rules/durability-model.md`.
	 *
	 * This is the **public entry point** for these failures. It raises the barrier and reports it in the operator's own
	 * terms. A caller that has already reported its situation accurately - the message here would contradict it -
	 * raises the same barrier through {@link #recordUnpublishableCause(Throwable)} instead, and a warm-up schema
	 * change refused by validation or by the build of its expression triggers takes
	 * {@link #markUnpublishableDueToInvalidSchema}, which is that pattern with a message of its own, as does a
	 * warm-up schema batch refused after it changed a collection ({@link #markUnpublishableDueToRefusedSchemaBatch}).
	 *
	 * @param cause the warm-up failure that made the in-memory state unpublishable
	 */
	public void markUnpublishable(@Nonnull Throwable cause) {
		if (recordUnpublishableCause(cause)) {
			log.error(
				"Catalog `{}` can no longer persist changes and will be deactivated. Its stored data is intact at the " +
					"version of the last successful flush; everything written since then must be replayed after the " +
					"catalog is activated again.",
				getName(), cause
			);
		}
	}

	/**
	 * Reports that a schema change refused by {@link CatalogSchemaContract#validate()} has left this WARMING_UP
	 * catalog holding a schema the engine itself would refuse to accept, so no bootstrap record may be derived from
	 * it. Raises the same barrier as {@link #markUnpublishable(Throwable)} and reports it in the terms of THIS
	 * situation, which is a rejected user change rather than an engine failure.
	 *
	 * The catalog schema is validated as a whole, once, when a warm-up session closes - intermediate states that do
	 * not validate are legitimate, so nothing can be checked earlier. By the time the refusal is known, the change is
	 * already applied: `EntityCollection#updateSchema` has exchanged the schema in every collection the change
	 * reached, run the structural work that goes with it (root nodes, capability usage, trigger registries), and
	 * trapped an `EntitySchemaStoragePart` for it. Warm-up has no undo that spans those collections, and a corrective
	 * mutation would exchange again ON TOP of that work rather than reverse it - so the in-memory catalog cannot be
	 * argued back into a state worth publishing.
	 *
	 * The warm-up session close and go-live compare reflection chains against the warm-up baseline beside
	 * `validate()`. A refused go-live that owns the session close passes its termination stage to
	 * {@link #markUnpublishableDueToInvalidSchema(Throwable, CompletionStage)} to defer the deactivation request.
	 * If another close owns the sequence, the request is submitted immediately because a stream-close exception can
	 * prevent that close from settling.
	 *
	 * The build of the expression triggers at the end of every schema change is the second caller
	 * ({@link #drainTriggerRebuildFrame(Set)}). Some definitions are refused only there, from inside the schema change,
	 * after the change has exchanged the schemas and before it returns - and for the same reason: warm-up has no undo
	 * that spans the collections the change reached.
	 *
	 * **Nothing on disk is damaged.** The last bootstrap record still names a complete, correct state, and the
	 * deactivation this schedules is what lets the operator get back to it: activating the catalog again loads
	 * exactly that state, with a schema that validates. What is lost is everything written since - which was never
	 * durable. A warm-up catalog publishes when a session closes and again whenever a collection-level schema
	 * operation flushes mid-session, so the state that comes back is the newest one that reached the disk rather
	 * than the newest closed session.
	 *
	 * The parameter is any {@link Throwable} rather than {@link SchemaAlteringException} alone. `validate()` refuses in
	 * two vocabularies: a rule it evaluates throws the schema-altering kind, while a getter it reaches on a half-built
	 * schema simply refuses to answer. And an exception outside both - an engine defect the walk uncovers - leaves the
	 * schema unvalidated. All of them mean the same thing here - the schema as it stands cannot be vouched for and
	 * cannot be un-applied.
	 *
	 * @param cause the validation failure that refused the schema change, the exception the validation failed with, the
	 *              refusal of a reflection chain, or the refusal of the trigger build
	 */
	public void markUnpublishableDueToInvalidSchema(@Nonnull Throwable cause) {
		markUnpublishableDueToInvalidSchema(cause, null);
	}

	/**
	 * Raises the invalid-schema publication barrier immediately. The first call that raises it submits deactivation
	 * when the supplied termination stage completes, even on failure. Without a stage, it submits deactivation
	 * immediately.
	 *
	 * A deferred request is submitted from a callback of the stage, where a thrown failure would be lost, so a
	 * failure to submit it is attached to `cause` as suppressed; without a stage, that failure propagates to the
	 * caller. A dispatch the scheduler rejects is only logged, on either path.
	 *
	 * @param cause the failure that prevented schema validation
	 * @param deactivateAfter the stage that finishes after session termination, or null to submit deactivation now;
	 *                        the caller must complete it on every path, failure included, or the catalog stays
	 *                        barred with no deactivation ever requested
	 */
	public void markUnpublishableDueToInvalidSchema(
		@Nonnull Throwable cause, @Nullable CompletionStage<?> deactivateAfter
	) {
		if (recordUnpublishableCause(cause, deactivateAfter)) {
			log.error(
				"Catalog `{}` holds a schema that did not pass validation and cannot be un-applied in the warm-up " +
					"phase, so it will be deactivated. Its stored data is intact at the last version it published; " +
					"activating the catalog again loads exactly that state, and everything written since then has " +
					"to be replayed once the schema change is corrected.",
				getName(), cause
			);
		}
	}

	/**
	 * Bars publication after a warm-up schema batch has changed a collection and then failed.
	 *
	 * @param cause the original batch refusal
	 * @param refusedMutation the mutation being applied when the batch failed, if available
	 */
	private void markUnpublishableDueToRefusedSchemaBatch(
		@Nonnull Throwable cause, @Nullable LocalCatalogSchemaMutation refusedMutation
	) {
		if (recordUnpublishableCause(cause)) {
			log.error(
				"Catalog `{}` will be deactivated because a warm-up schema batch{} was refused after changing " +
					"collections and those changes cannot be un-applied. Its stored data is intact at the last " +
					"published version. Activate the catalog again to reload that state, then correct the schema " +
					"change and rerun the load from that point.",
				getName(), describeRefusedTarget(refusedMutation), cause
			);
		}
	}

	/**
	 * Names what the refused mutation addressed, for the deactivation message.
	 *
	 * @param refusedMutation the mutation being applied when the batch failed, if available
	 * @return the rename or the collection the mutation addressed, preceded by a space, or an empty string when it
	 *         addressed no single collection
	 */
	@Nonnull
	private static String describeRefusedTarget(@Nullable LocalCatalogSchemaMutation refusedMutation) {
		if (refusedMutation instanceof ModifyEntitySchemaNameMutation rename) {
			return " for rename from `" + rename.getName() + "` to `" + rename.getNewName() + "`";
		} else if (refusedMutation instanceof ModifyEntitySchemaMutation modification) {
			return " for collection `" + modification.getName() + "`";
		} else if (refusedMutation instanceof CreateEntitySchemaMutation creation) {
			return " for collection `" + creation.getName() + "`";
		} else if (refusedMutation instanceof RemoveEntitySchemaMutation removal) {
			return " for collection `" + removal.getName() + "`";
		} else {
			return "";
		}
	}

	/**
	 * Raises the refusal {@link #markUnpublishable(Throwable)} describes, and says nothing to the operator.
	 *
	 * **The message is the part that is caller-specific, not the refusal.** The wording
	 * {@link #markUnpublishable(Throwable)} carries is written for a failed warm-up flush: it tells the operator
	 * the stored state is that of the last successful flush and that everything since must be replayed. That
	 * advice is wrong on the path {@link #goLive()} takes after publishing its ALIVE bootstrap record, where the
	 * stored state is the published ALIVE one and nothing needs replaying - and two consecutive ERROR lines that
	 * contradict each other are worse than one, because the reader has to guess which is about their situation.
	 * A caller that has already reported its own situation accurately takes this method instead.
	 *
	 * The first cause wins, exactly as it does through the public entry point, and the deactivation is therefore
	 * scheduled once. This overload submits it at once, so the deactivation is **submitted before the caller writes
	 * its own message**, and an operator can meet the deactivation's log lines ahead of the explanation for them;
	 * that ordering is by construction rather than a defect, and the alternatives - moving the scheduling out to
	 * every caller, or threading a reporter through - trade a correctness risk or machinery for a cosmetic gain. A
	 * caller that must defer the request until a termination stage completes uses
	 * {@link #recordUnpublishableCause(Throwable, CompletionStage)} instead.
	 *
	 * @param cause the failure that made this catalog's in-memory state impossible to publish
	 * @return true when this call was the one that recorded the cause, false when a cause was already recorded
	 */
	private boolean recordUnpublishableCause(@Nonnull Throwable cause) {
		return recordUnpublishableCause(cause, null);
	}

	/**
	 * Records the first publication refusal before submitting or deferring deactivation. A deferred dispatch failure
	 * is retained on that refusal.
	 *
	 * @param cause the failure that made this catalog's in-memory state impossible to publish
	 * @param deactivateAfter the stage to await before submitting deactivation, or null to submit immediately
	 * @return true when this call recorded the cause and arranged deactivation
	 */
	private boolean recordUnpublishableCause(@Nonnull Throwable cause, @Nullable CompletionStage<?> deactivateAfter) {
		if (this.unpublishableCause.compareAndSet(null, cause)) {
			if (deactivateAfter == null) {
				scheduleDeactivation();
			} else {
				deactivateAfter.whenComplete((__, ___) -> {
					try {
						scheduleDeactivation();
					} catch (Throwable schedulingFailure) {
						if (schedulingFailure != cause) {
							cause.addSuppressed(schedulingFailure);
						}
					}
				});
			}
			return true;
		}
		return false;
	}

	/**
	 * Validates the catalog schema as it currently stands: first the checks {@link CatalogSchemaContract#validate()}
	 * makes without a server, then those of {@link FulltextAnalyzerValidator}, which compile every fulltext analyzer
	 * through the installed analysis steps. Load, final validation and both warm-up publication probes share
	 * these checks. The publication routes also check against the authoring session's analyzer baseline in
	 * {@link #validateFinalSchema(SessionChecks)}.
	 *
	 * The analyzers are checked second because the first check settles what they refer to: the analyzers they are
	 * based on and the resources the built-in steps read.
	 *
	 * @throws SchemaAlteringException   when a rule of the schema is broken
	 * @throws EvitaInvalidUsageException when a half-built schema cannot even be walked
	 */
	public void validateSchema() throws SchemaAlteringException {
		final SealedCatalogSchema catalogSchema = getSchema();
		catalogSchema.validate();
		FulltextAnalyzerValidator.validate(this.analysisStepRegistry, catalogSchema);
	}

	/**
	 * Validates the current schema for publication: {@link #validateSchema()} first, then - only when an authoring
	 * baseline is given and the schema declares fulltext analyzers or languages - the behaviour check of the
	 * analyzers that baseline shows as touched ({@link FulltextAnalyzerBehaviourCheck}). Otherwise it equals
	 * {@link #validateSchema()}. Session close and go-live propagate a refusal. The warm-up DDL probe leaves pending
	 * changes available for repair, and termination logs a refusal before releasing resources.
	 *
	 * @param analyzerChecks authoring session's starting inputs and cached verdict, or null without a writer
	 * @throws SchemaAlteringException when schema rules, compilation or a touched analyzer's samples fail
	 * @throws EvitaInvalidUsageException when a half-built schema cannot even be walked
	 */
	public void validateFinalSchema(@Nullable SessionChecks analyzerChecks) throws SchemaAlteringException {
		validateSchema();
		final SealedCatalogSchema schema = getSchema();
		if (analyzerChecks != null &&
			(!schema.getFulltextAnalyzers().isEmpty() || !schema.getFulltextLanguages().isEmpty())) {
			FulltextAnalyzerBehaviourCheck.validate(
				this.analysisStepRegistry, this.fulltextAnalyzerRegistry, analyzerChecks, this
			);
		}
	}

	/**
	 * Tells whether the warm-up DDL probe may publish the current schema: it passes
	 * {@link #validateFinalSchema(SessionChecks)} with the registered writer's baseline and adds no reflection chain
	 * to the warm-up baseline. Before the writer closes, an intermediate failure defers publication until the change
	 * is repaired. The additional build condition for DDL is {@link #canBuildPendingExpressionTriggers()}.
	 *
	 * It is deliberately a question rather than an assertion. A schema that does not validate mid-session is not an
	 * error - building one across several steps whose intermediate states do not validate is supported, a reflected
	 * reference declared before the reference it reflects being the worked example. The caller therefore skips its
	 * publication and leaves the decision to the session close, which is the point at which the state is final. A new
	 * reflection chain is answered the same way: the publication is skipped here, and the session close or the
	 * go-live refuses the chain.
	 *
	 * **The catch is {@link EvitaInvalidUsageException}, not {@link SchemaAlteringException}, and the difference is
	 * load-bearing.** `validateSchema()` does not report every refusal in the schema-altering vocabulary: walking a
	 * half-built schema reaches getters that refuse to answer at all, and `ReflectedReferenceSchema#isIndexedInScope`
	 * throwing "the reflected reference is not available" for a reflected reference whose target is not wired yet is
	 * exactly the intermediate state this method exists to tolerate. Catching only the narrower type turned that
	 * legitimate state into a failed DDL operation. {@link io.evitadb.exception.EvitaInternalError} stays outside
	 * the catch deliberately - an engine bug uncovered by the walk must still surface.
	 *
	 * @return true when the schema, touched analyzers and reflection chains pass validation
	 */
	private boolean isWarmUpSchemaValid() {
		try {
			validateWarmUpReflectionChains();
			validateFinalSchema(getWarmUpAnalyzerChecks());
			return true;
		} catch (EvitaInvalidUsageException ex) {
			return false;
		}
	}

	/**
	 * Finds the baseline and verdict cache of this catalog's registered warm-up writer.
	 * @return writer checks or null after the writer has left
	 */
	@Nullable
	private SessionChecks getWarmUpAnalyzerChecks() {
		final SessionRegistry sessions = this.evita.getCatalogSessionRegistry(getName()).orElse(null);
		return sessions == null ? null : sessions.getWarmUpAnalyzerChecks(this);
	}

	/**
	 * Tells whether every entity type on the pending trigger rebuild frames of this thread builds its expression
	 * triggers as its schema currently stands. It is the build condition of {@link #flushMidSessionIfSchemaValid()}:
	 * a collection-level DDL operation publishes in the middle of a warm-up schema change, before the build at the
	 * end of the change has decided, and a definition that build refuses must not reach the disk ahead of the refusal.
	 *
	 * Every frame on the stack is read, not only the top one, so a flush inside a nested schema change also checks the
	 * entity types the enclosing change has exchanged so far. The triggers are built and discarded: nothing is
	 * registered, and the trigger factories keep no state. Only the entity types on the frames are checked - an entity
	 * type whose definition a change of another entity type broke is not among them.
	 *
	 * It is a question, never a refusal. A definition that cannot be built yet is legitimate in the middle of a
	 * change - a histogram defined before the attribute it reads, in the same change, is the worked example - so the
	 * caller skips its publication, and the build at the end of the change gives the verdict. **Every
	 * {@link RuntimeException} is caught, {@link io.evitadb.exception.EvitaInternalError} included**, unlike in
	 * {@link #isWarmUpSchemaValid()}: the factories refuse user input with several exception types, including an
	 * internal error. A defect swallowed here is thrown again by the build at the end of the change once the change
	 * reaches it, provided the entity type still has a schema then. If the batch fails after a collection change
	 * before reaching the build, {@link #updateSchema} bars subsequent publication. An {@link Error} is not a
	 * verdict on the schema and propagates.
	 *
	 * @return true when every pending entity type builds its triggers
	 */
	private boolean canBuildPendingExpressionTriggers() {
		for (final Set<String> frame : PENDING_TRIGGER_REBUILDS.get()) {
			for (final String entityType : frame) {
				try {
					buildExpressionTriggers(entityType);
				} catch (RuntimeException ex) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * Performs the warm-up flush that a collection-level DDL operation runs while its session is still open, unless
	 * the schema fails the publication probe ({@link #isWarmUpSchemaValid()}), or an entity type the running schema
	 * change has touched does not build its expression triggers yet ({@link #canBuildPendingExpressionTriggers()}).
	 * Buffers the validated catalog schema before flushing, including changes already exchanged by an enclosing
	 * schema batch or cascade whose final schema part has not been buffered yet.
	 *
	 * Skipping is not a lost write. The changes stay in the data store buffer and are published by the session
	 * close, which validates first - so a schema that is merely half-built at this moment still reaches the disk,
	 * while one that is still invalid when the session closes reaches nothing. A skip for the build condition is safe
	 * for the same reason whenever the schema change reaches its build: the build decides, and when it refuses, the
	 * unpublishable barrier it raises finds nothing of the refused definition published. A batch that fails after
	 * changing a collection before reaching its build raises the same barrier in {@link #updateSchema}.
	 */
	private void flushMidSessionIfSchemaValid() {
		if (!isWarmUpSchemaValid() || !canBuildPendingExpressionTriggers()) {
			return;
		}
		bufferCurrentSchema();
		// TOBEDONE #409 - we should execute all schema operations in asynchronous manner
		final ProgressingFuture<Void> flushFuture = this.flush();
		try {
			flushFuture.execute(ProgressingFuture.unrejectableExecutor(this.transactionalExecutor));
		} catch (Throwable ex) {
			// a refused dispatch - realistically an executor that is shutting down, which `unrejectableExecutor`
			// exempts from the queue limit but not from a shutdown - never runs the flush, and the flush has already
			// popped changes no later flush can recover. Settled here, its own failure handler raises the barrier and
			// counts it out, as the session close does with a refused dispatch of its flush
			flushFuture.completeExceptionally(ex);
			throw ex;
		}
		flushFuture.join();
	}

	/**
	 * Writes the in-memory catalog schema into the data store buffer, so that the next bootstrap record publishes the
	 * schema the publication probes validate rather than any part written before it, and clears
	 * {@link #restoredSchemaUnbuffered}. A failed write leaves the flag set, so the next publication tries again.
	 */
	private void bufferCurrentSchema() {
		this.dataStoreBuffer.update(getVersion(), new CatalogSchemaStoragePart(getInternalSchema()));
		this.restoredSchemaUnbuffered = false;
	}

	/**
	 * Tells whether this catalog may still publish its in-memory state.
	 *
	 * The non-throwing counterpart of {@link #assertPublishable()}, for termination, which has to release every
	 * resource even after a refusal: {@link #canPublishWarmUpOnTermination()} asks it before and after it validates
	 * the schema. Everything else uses {@link #assertPublishable()}.
	 *
	 * @return true when nothing - neither a warm-up engine failure, nor a schema change refused by validation or by the
	 *         build of its expression triggers, nor a warm-up schema batch refused after it changed a collection - has
	 *         made this catalog's state unpublishable
	 */
	public boolean isPublishable() {
		return this.unpublishableCause.get() == null;
	}

	/**
	 * Refuses the caller when this catalog's in-memory state can no longer be published.
	 *
	 * Guards every route that would write a bootstrap record ({@link #flush()}, {@link #goLive()}, the collection
	 * replace path) and the next root entity mutation, so a bulk load that can never be saved stops at once instead
	 * of pouring in more work. Termination deliberately does not call this - see {@link #isPublishable()}.
	 *
	 * @throws CatalogUnpublishableException when something - a warm-up engine failure, a schema change refused by
	 *                                       validation or by the build of its expression triggers, or a warm-up
	 *                                       schema batch refused after it changed a collection - has made this
	 *                                       catalog's state unpublishable
	 */
	public void assertPublishable() {
		final Throwable cause = this.unpublishableCause.get();
		if (cause != null) {
			throw new CatalogUnpublishableException(getName(), cause);
		}
	}

	/**
	 * Hands the catalog to the engine mutation pipeline via the scheduler. The pipeline quiesces sessions and
	 * serializes deactivation with other lifecycle operations. The request is scheduled rather than run inline
	 * because this runs while the failing mutation is still unwinding on the writer thread, and deactivation closes
	 * exactly the sessions that thread runs under. The publication barrier protects the catalog while a conflicting
	 * operation finalizes.
	 *
	 * Does nothing once the engine is no longer active. A rejected dispatch is logged rather than propagated: the
	 * catalog keeps refusing every write and every flush either way.
	 */
	private void scheduleDeactivation() {
		if (!this.evita.isActive() || isTerminated()) {
			return;
		}
		final String catalogName = getName();
		try {
			this.scheduler.execute(() -> attemptDeactivation(
				catalogName, DEACTIVATION_ATTEMPTS_BEFORE_WARNING, INITIAL_DEACTIVATION_RETRY_DELAY_MILLIS
			));
		} catch (RejectedExecutionException ex) {
			logFailedDeactivation(catalogName, ex);
		}
	}

	/**
	 * Attempts to deactivate the barred instance through the ordinary engine mutation path.
	 *
	 * @param catalogName name at the time the request was made
	 * @param attemptsUntilWarning deferred attempts left before the one-time warning, or zero after it
	 * @param retryDelayMillis delay before the next attempt if deactivation must wait
	 */
	private void attemptDeactivation(@Nonnull String catalogName, int attemptsUntilWarning, long retryDelayMillis) {
		if (!this.evita.isActive()) {
			return;
		}
		if (isTerminated()) {
			log.debug(
				"Stopping deactivation of catalog `{}`: the catalog instance that raised the barrier has ended.",
				catalogName
			);
			return;
		}
		try {
			final CatalogContract binding = getDeactivationBinding(catalogName);
			if (binding == null) {
				return;
			}
			if (binding != this) {
				// the go-live placeholder holds the name and its undo may put this instance back; the deactivation
				// is issued by name, so it is submitted only once the name resolves to this instance again
				scheduleDeactivationRetry(catalogName, attemptsUntilWarning, retryDelayMillis);
				return;
			}
			this.evita.deactivateCatalogWithProgress(catalogName)
				.onCompletion()
				// the mutation is accepted on this thread but applied elsewhere, so a failure past acceptance
				// surfaces only on this stage
				.whenComplete((__, failure) -> {
					if (failure != null) {
						handleFailedDeactivation(catalogName, failure, attemptsUntilWarning, retryDelayMillis);
					}
				});
		} catch (RuntimeException ex) {
			handleFailedDeactivation(catalogName, ex, attemptsUntilWarning, retryDelayMillis);
		}
	}

	/**
	 * Schedules another attempt after a transient refusal, as long as the name still resolves to this instance or to
	 * the go-live placeholder that may restore it; otherwise the request ends, with a debug record while the engine
	 * is active. Any other failure, and a failure while queueing the retry, ends the request with an error record
	 * while the engine is active.
	 *
	 * The cause chain is walked rather than only the failure itself, so that a wrapper cannot hide a transient
	 * refusal and end a request that only had to wait.
	 *
	 * @param catalogName name at the time the request was made
	 * @param failure what stopped the attempt
	 * @param attemptsUntilWarning deferred attempts left before the one-time warning, or zero after it
	 * @param retryDelayMillis delay before the next attempt
	 */
	private void handleFailedDeactivation(
		@Nonnull String catalogName, @Nonnull Throwable failure, int attemptsUntilWarning, long retryDelayMillis
	) {
		if (!this.evita.isActive()) {
			return;
		}
		if (isTransientDeactivationFailure(failure)) {
			log.debug(
				"Deactivation of catalog `{}` met an admission conflict or engine state lock timeout. " +
					"Retry delay: {} ms.", catalogName, retryDelayMillis
			);
			if (isTerminated()) {
				// Keep this diagnostic stable: a regression test synchronizes on deactivation stopping.
				log.debug(
					"Stopping deactivation of catalog `{}`: the catalog instance that raised the barrier has ended.",
					catalogName
				);
				return;
			}
			try {
				if (getDeactivationBinding(catalogName) != null) {
					scheduleDeactivationRetry(catalogName, attemptsUntilWarning, retryDelayMillis);
				}
			} catch (RuntimeException ex) {
				logFailedDeactivation(catalogName, ex);
			}
			return;
		}
		logFailedDeactivation(catalogName, failure);
	}

	/**
	 * Queues a new attempt after a transient refusal or while go-live may still restore the catalog. The delay starts
	 * at {@link #INITIAL_DEACTIVATION_RETRY_DELAY_MILLIS} and doubles with each deferral up to
	 * {@link #MAX_DEACTIVATION_RETRY_DELAY_MILLIS}; the fifth deferral logs one warning, only while the engine runs.
	 *
	 * @param catalogName name at the time the request was made
	 * @param attemptsUntilWarning deferred attempts left before the one-time warning, or zero after it
	 * @param retryDelayMillis delay before the next attempt
	 */
	private void scheduleDeactivationRetry(
		@Nonnull String catalogName, int attemptsUntilWarning, long retryDelayMillis
	) {
		if (!this.evita.isActive()) {
			return;
		}
		this.scheduler.schedule(
			() -> attemptDeactivation(
				catalogName, Math.max(0, attemptsUntilWarning - 1),
				Math.min(MAX_DEACTIVATION_RETRY_DELAY_MILLIS, retryDelayMillis * 2)
			),
			retryDelayMillis, TimeUnit.MILLISECONDS
		);
		// During shutdown the scheduler can discard a retry without throwing.
		if (attemptsUntilWarning == 1 && !this.scheduler.isShutdown() && this.evita.isActive()) {
			log.warn(
				"Automatic deactivation of catalog `{}` is still waiting for a conflicting engine operation.",
				catalogName
			);
		}
	}

	/**
	 * Resolves the name for recovery, allowing an in-flight go-live to restore the barred instance on rollback.
	 *
	 * @param catalogName name at the time the request was made
	 * @return this instance for submission, the go-live placeholder to wait for, or null to stop
	 */
	@Nullable
	private CatalogContract getDeactivationBinding(@Nonnull String catalogName) {
		if (!this.evita.isActive()) {
			return null;
		}
		final CatalogContract binding = this.evita.getCatalogInstance(catalogName).orElse(null);
		// Only GOING_ALIVE can restore the original Catalog on failure. Creation and activation install new
		// instances. Drop and deactivation never restore the original, even if a failed drain or commit
		// leaves the BEING_DELETED or BEING_DEACTIVATED placeholder in place.
		if (binding == this || (binding != null && binding.getCatalogState() == CatalogState.GOING_ALIVE)) {
			return binding;
		}
		if (this.evita.isActive()) {
			log.debug("Stopping automatic deactivation of catalog `{}` because the engine no longer serves it.",
				catalogName);
		}
		return null;
	}

	/**
	 * Reports a terminal failure while the engine is active.
	 *
	 * @param catalogName name at the time the request was made
	 * @param failure what stopped recovery
	 */
	private void logFailedDeactivation(@Nonnull String catalogName, @Nonnull Throwable failure) {
		if (this.evita.isActive()) {
			log.error(
				"Failed to deactivate catalog `{}` after it became unpublishable. It keeps refusing every write " +
					"and every flush, so no untrustworthy state can be published; restart the engine to reload it.",
				catalogName, failure
			);
		}
	}

	/**
	 * Recognizes conflicts and engine state lock timeouts, including interrupted lock acquisition.
	 *
	 * @param failure the failure to classify
	 * @return true if the cause chain contains a transient refusal
	 */
	private static boolean isTransientDeactivationFailure(@Nonnull Throwable failure) {
		for (Throwable current = failure; current != null; current = current.getCause()) {
			if (current instanceof ConflictingEngineMutationException ||
				current instanceof TransactionTimedOutException) {
				return true;
			}
			if (current.getCause() == current) {
				break;
			}
		}
		return false;
	}

	/**
	 * Returns the newest catalog version that has actually been checkpointed to disk. Tells apart a failure that
	 * struck before its version was durable from one that struck after.
	 *
	 * This lags {@link #getVersion()} by an entire checkpoint interval when one is configured - not merely for the
	 * duration of a commit in flight. Everything above it is recovered by replaying the write-ahead log, so the gap
	 * is bounded but is measured in seconds rather than milliseconds.
	 *
	 * @return the last catalog version whose checkpoint completed
	 */
	public long getLastPersistedCatalogVersion() {
		return this.persistenceService.getLastCatalogVersion();
	}

	/**
	 * Writes all changed storage parts of every {@link EntityCollection} and of the catalog itself into their file
	 * offset indexes. It is the first half of publishing a round; the second half is
	 * {@link #publishHeader(long, TransactionMutation, FlushOutcome)}.
	 *
	 * **Nothing is published here.** The catalog header and the bootstrap record are deliberately left to the second
	 * half, because the round is not finished when the data is flushed: the merge that follows it still copies
	 * the files of renamed collections, retires the files of dropped ones and rewrites the collection headers. A
	 * record published before it would name the state from before the merge while claiming to cover the round, and
	 * the write-ahead log - told the round is processed - would never repair it.
	 *
	 * @param catalogVersion the version of the round being flushed
	 * @return what the flush found out, for {@link #publishHeader(long, TransactionMutation, FlushOutcome)}
	 */
	@Nonnull
	public FlushOutcome flushCollections(long catalogVersion) {
		Assert.isPremiseValid(getCatalogState() == CatalogState.ALIVE, "Catalog is not in ALIVE state!");
		// the last APPLIED version, not the last checkpointed one: with a checkpoint interval configured the latter
		// lags by up to that interval, which would make every round in between look like a change
		boolean changeOccurred = this.persistenceService.getLastAppliedCatalogVersion() != catalogVersion ||
			getInternalSchema().version() != this.lastPersistedSchemaVersion;
		final Map<Integer, EntityCollectionHeader> flushedHeaders = CollectionUtils.createHashMap(
			this.entityCollections.size());
		for (EntityCollection entityCollection : this.entityCollections.values()) {
			final long lastSeenVersion = entityCollection.getVersion();
			flushedHeaders.put(entityCollection.getEntityTypePrimaryKey(), entityCollection.flush(catalogVersion));
			changeOccurred = changeOccurred || entityCollection.getVersion() != lastSeenVersion;
		}
		// handed to the merge of the same round, which runs next on this very instance: the headers the flush has
		// just produced are the only ones that name a compaction's target, and nothing else is stored yet
		this.flushedHeadersByPrimaryKey = flushedHeaders;

		if (changeOccurred) {
			this.persistenceService.flushTrappedUpdates(
				catalogVersion,
				this.dataStoreBuffer.popTrappedChanges(),
				Functions.noOpIntConsumer()
			);
			this.lastPersistedSchemaVersion = getInternalSchema().version();
		}
		return new FlushOutcome(changeOccurred);
	}

	/**
	 * Returns the newest header of a collection that this merge has not itself produced: the one its flush of this
	 * round returned, or - when there was no flush - the one stored for it. The collection object is no source for it,
	 * because it may still hold the persistence service from before a compaction.
	 */
	@Nonnull
	private EntityCollectionHeader lastKnownHeader(
		long catalogVersion,
		@Nonnull EntityCollection collection,
		@Nullable Map<Integer, EntityCollectionHeader> flushedHeaders
	) {
		final EntityCollectionHeader flushedHeader = flushedHeaders == null ?
			null : flushedHeaders.get(collection.getEntityTypePrimaryKey());
		return flushedHeader != null ?
			flushedHeader :
			this.persistenceService.getEntityCollectionHeader(catalogVersion, collection.getEntityTypePrimaryKey());
	}

	/**
	 * Stores the {@link CatalogHeader} that marks the catalog version as committed, and with it publishes (or defers
	 * the publication of) the bootstrap record. Called on the catalog produced by the merge of the round, so the
	 * headers it stores are those of the collections the merge left behind - renamed, created and compacted ones
	 * included.
	 *
	 * @param catalogVersion           the version of the round being published
	 * @param lastProcessedTransaction the last transaction the round incorporated
	 * @param outcome                  the outcome of {@link #flushCollections(long)} on the catalog the round started from
	 */
	public void publishHeader(
		long catalogVersion,
		@Nonnull TransactionMutation lastProcessedTransaction,
		@Nonnull FlushOutcome outcome
	) {
		if (outcome.changeOccurred()) {
			final List<EntityCollectionHeader> entityHeaders = new ArrayList<>(this.entityCollections.size());
			for (EntityCollection entityCollection : this.entityCollections.values()) {
				entityHeaders.add(entityCollection.getEntityCollectionHeader());
			}
			this.persistenceService.storeHeader(
				this.catalogId,
				CatalogState.ALIVE,
				catalogVersion,
				this.entityTypeSequence.get(),
				lastProcessedTransaction,
				entityHeaders,
				this.dataStoreBuffer
			);
		}
	}

	/**
	 * Result of {@link #flushCollections(long)}.
	 *
	 * @param changeOccurred whether the round changed anything that has to be published
	 */
	public record FlushOutcome(boolean changeOccurred) {}

	/**
	 * Creates an isolated WAL (Write-Ahead Log) service for the specified transaction ID.
	 *
	 * @param transactionId The ID of the transaction.
	 * @return The IsolatedWalPersistenceService instance for the specified transaction ID.
	 */
	@Nonnull
	public IsolatedWalPersistenceService createIsolatedWalService(@Nonnull UUID transactionId) {
		// thread the living schema so the WAL write path resolves the effective, schema-declared conflict
		// resolution per entity type
		return this.persistenceService.createIsolatedWalPersistenceService(
			transactionId,
			getInternalSchema(),
			entityType -> getEntitySchema(entityType).orElse(null)
		);
	}

	/**
	 * Appends the given transaction mutation to the write-ahead log (WAL) and appends its mutation chain taken from
	 * offHeapWithFileBackupReference. After that it discards the specified off-heap data with file backup reference.
	 *
	 * The append is left merely **written** rather than durable - the caller must pair it with {@link #syncWal()}
	 * before the transaction may be acknowledged or checkpointed. That is what allows one device sync to cover
	 * a whole batch of transactions instead of one each.
	 *
	 * @param transactionMutation The transaction mutation to append to the WAL.
	 * @param walReference        The off-heap data with file backup reference to discard.
	 * @return the number of Bytes written
	 */
	public long appendWalAndDiscardDeferringSync(
		@Nonnull TransactionMutation transactionMutation,
		@Nonnull LogRecordReference walReference
	) {
		return this.persistenceService.appendWalAndDiscardDeferringSync(
			getVersion(), transactionMutation, walReference
		);
	}

	/**
	 * Makes everything appended to this catalog's WAL so far durable.
	 */
	public void syncWal() {
		this.persistenceService.syncWal();
	}

	/**
	 * Notifies the system that a catalog is present in the live view.
	 * This method is used to indicate that a catalog is currently available in the live view.
	 */
	public void notifyCatalogPresentInLiveView() {
		this.transactionManager.notifyCatalogPresentInLiveView(this);
	}

	/**
	 * Method for internal use - allows emitting start events when observability facilities are already initialized.
	 * If we didn't postpone this initialization, events would become lost.
	 */
	public void emitObservabilityEvents() {
		try {
			this.persistenceService.emitObservabilityEvents();
			this.transactionManager.emitObservabilityEvents();
		} catch (Throwable t) {
			log.error("Emitting observability events failed!", t);
		}
	}

	/**
	 * We need to forget all volatile data when the data written to catalog aren't going to be committed (incorporated
	 * in the final state).
	 *
	 * @see CatalogPersistenceService#forgetVolatileData()
	 */
	public void forgetVolatileData() {
		if (!this.persistenceService.isClosed()) {
			try {
				this.persistenceService.forgetVolatileData();
			} catch (PersistenceServiceClosed ignored) {
				// this might be ok in race conditions when evita is getting shut down
				// but in such case we don't need to forget volatile data anymore
				log.warn("Persistence service was closed during forgetting volatile data.");
			}
		}
	}

	@Override
	public void catalogConsumersLeft(
		long lastKnownMinimalActiveVersionRead,
		long lastKnownMinimalActiveVersionWritten
	) {
		// we may now release conflict keys, there is no active transaction the census knows of that may need them -
		// a read-write session still being built is not in the census yet and may need keys released here; its commit
		// then finds them out of the ring buffer's scope and re-derives them from the WAL, which holds only as long
		// as the buffer's effective start never moves back (see `RingBuffer#clearAllUntil`)
		this.transactionManager.releaseConflictKeys(lastKnownMinimalActiveVersionWritten);
		// notify persistence service as well
		if (this.persistenceService instanceof CatalogConsumersListener cvbthl) {
			cvbthl.catalogConsumersLeft(
				lastKnownMinimalActiveVersionRead,
				lastKnownMinimalActiveVersionWritten
			);
		}
	}

	@Override
	public void catalogVersionPinned(long catalogVersion) {
		if (this.persistenceService instanceof CatalogConsumersListener cvbthl) {
			cvbthl.catalogVersionPinned(catalogVersion);
		}
	}

	@Override
	public void catalogVersionReleased(long catalogVersion) {
		if (this.persistenceService instanceof CatalogConsumersListener cvbthl) {
			cvbthl.catalogVersionReleased(catalogVersion);
		}
	}

	/**
	 * Retrieves the effective conflict resolution associated with the transaction configuration.
	 *
	 * @return a non-null {@link ConflictResolution} representing the effective conflict resolution.
	 */
	@Nonnull
	public ConflictResolution getConflictResolution() {
		return this.transactionManager.getConflictResolution();
	}

	/**
	 * Marks the given entity type as dirty for trigger-registry rebuild. If a batch frame is
	 * active on {@link #PENDING_TRIGGER_REBUILDS} the entity type is appended there and the
	 * rebuild is deferred to the end of the enclosing `updateSchema(...)` call; otherwise the
	 * rebuild runs immediately so single-mutation callers keep their existing eager semantics.
	 *
	 * @param entityType the entity type whose triggers may have become stale
	 */
	private void markEntityTypeForTriggerRebuild(@Nonnull String entityType) {
		final Set<String> frame = PENDING_TRIGGER_REBUILDS.get().peek();
		if (frame != null) {
			frame.add(entityType);
		} else {
			rebuildExpressionTriggerRegistryForEntityType(entityType);
		}
	}

	/**
	 * Rebuilds the expression trigger registry for the specified entity type. If the entity type's schema exists
	 * in the schema index, builds triggers from all its reference schemas. If the schema does not exist (entity
	 * removed), passes an empty trigger list to purge stale triggers.
	 *
	 * @param entityType the owner entity type whose triggers should be rebuilt
	 */
	private void rebuildExpressionTriggerRegistryForEntityType(@Nonnull String entityType) {
		final CatalogExpressionTriggerRegistry currentRegistry = Objects.requireNonNull(
			this.expressionTriggerRegistry.get()
		);
		final List<ExpressionIndexTrigger> newTriggers = buildExpressionTriggers(entityType);
		this.expressionTriggerRegistry.set(
			currentRegistry.rebuildForEntityType(entityType, newTriggers)
		);
	}

	/**
	 * Builds the expression triggers of the specified entity type from all its reference schemas, without registering
	 * them anywhere. Reads the entity schema index, the referenced entity types' schemas included; an entity type that
	 * has no schema there (a removed one) has no triggers.
	 *
	 * @param entityType the owner entity type whose triggers are built
	 * @return the triggers, empty when the entity type has no schema
	 * @throws RuntimeException whatever the trigger factories throw for a definition they refuse
	 */
	@Nonnull
	private List<ExpressionIndexTrigger> buildExpressionTriggers(@Nonnull String entityType) {
		final EntitySchemaContract entitySchema = this.entitySchemaIndex.get(entityType);
		if (entitySchema == null) {
			return Collections.emptyList();
		}
		final List<ExpressionIndexTrigger> collected = new ArrayList<>(4);
		for (final ReferenceSchemaContract refSchema : entitySchema.getReferences().values()) {
			collected.addAll(
				FacetExpressionTriggerFactory.buildTriggersForReference(entityType, refSchema)
			);
			collected.addAll(
				HistogramExpressionTriggerFactory.buildTriggersForReference(
					entityType, refSchema, this.entitySchemaIndex::get
				)
			);
		}
		return collected;
	}

	/**
	 * Builds the initial expression trigger registry by scanning all entity schemas in the schema index.
	 * Called after all `initSchema()` calls complete during catalog loading (cold start) or in the copy
	 * constructor when schemas are re-initialized (e.g., during `goingLive()` transition).
	 *
	 * Must be called **before** WAL replay or client mutations begin so that source-side detection in
	 * `ReferenceIndexMutator` can look up cross-entity triggers. The schema index contains resolved bindings.
	 * A reflected reference with partial faceting supplies its own expressions. Binding refuses inheritance of
	 * faceting from a source that declares partial expressions.
	 */
	private void buildInitialExpressionTriggerRegistry() {
		final CatalogExpressionTriggerRegistry registry =
			DefaultCatalogExpressionTriggerRegistry.buildFromSchemas(this.entitySchemaIndex);
		this.expressionTriggerRegistry.set(registry);
		if (registry instanceof DefaultCatalogExpressionTriggerRegistry impl) {
			final int triggerCount = impl.getTriggerCount();
			if (triggerCount > 0) {
				log.debug(
					"Expression trigger registry initialized with {} triggers for catalog '{}'.",
					triggerCount, this.getName()
				);
			}
		}
	}

	/*
		PRIVATE METHODS
	 */

	/**
	 * Method transparently updates the contents of {@link #entityCollections} map with the new collection, if the
	 * passed {@link EntityCollectionHeaderWithCollection} contains a different collection than the one stored in
	 * the index.
	 *
	 * A compacted collection replaces the same shell in both collection lookups.
	 *
	 * @param flushResult The result containing the header and the entity collection to potentially update.
	 * @return The entity collection header from the flush result.
	 */
	@Nonnull
	private EntityCollectionHeader updateIndexIfNecessary(
		@Nonnull EntityCollectionHeaderWithCollection flushResult
	) {
		final EntityCollectionHeader header = flushResult.header();
		this.entityCollections.computeIfPresent(
			header.entityType(),
			(entityType, entityCollection) -> {
				final EntityCollection flushed = flushResult.collection();
				if (flushed != entityCollection) {
					this.entityCollectionsByPrimaryKey.put(flushed.getEntityTypePrimaryKey(), flushed);
				}
				return flushed;
			}
		);
		return header;
	}

	/**
	 * Replaces reference to the catalog in this instance. The reference is stored in transactional data structure so
	 * that it doesn't affect parallel clients until committed.
	 *
	 * This is also the **only** place this catalog adopts a new catalog schema version - every catalog schema mutation
	 * and the rename handover arrive here - which is what makes it the single hook for realigning
	 * {@link #usageRegistry}. The alignment runs only after the exchange has won its race, and it carries the same two
	 * accepted errors `EntityCollection#exchangeSchema` documents in full: a rolled-back schema change that dropped a
	 * global attribute leaves the registry having discarded that attribute's counters, and a query planning against the
	 * pre-exchange schema version can re-insert a key the alignment has just dropped, which then survives until the
	 * next adoption.
	 *
	 * The normalization descriptions of the updated schema are validated against the installed step providers before
	 * anything changes, and the global normalization rows are then reconciled with its declarations. A runtime failure
	 * past the validation puts back the current schema and the previous global rows before it propagates.
	 *
	 * @param updatedSchema updated schema
	 * @param currentSchema current schema
	 * @return updated schema
	 */
	@Nonnull
	private CatalogSchema exchangeCatalogSchema(
		@Nonnull CatalogSchemaContract updatedSchema,
		@Nonnull CatalogSchema currentSchema
	) {
		final CatalogSchemaContract nextSchema = updatedSchema;
		Assert.isPremiseValid(updatedSchema != null, "Catalog cannot be dropped by updating schema!");
		Assert.isPremiseValid(
			updatedSchema instanceof CatalogSchema, "Mutation is expected to produce CatalogSchema instance!");
		this.analysisStepRegistry.validateNormalizationDescriptions(updatedSchema);
		final CatalogSchema updatedInternalSchema = (CatalogSchema) updatedSchema;

		final Map<String, List<AnalysisStep>> originalRows = getGlobalAttributeNormalizationRows();
		try {
			if (updatedSchema.version() > currentSchema.version()) {
				final CatalogSchemaDecorator currentSchemaWrapper = Objects.requireNonNull(this.schema.get());
				Assert.isPremiseValid(
					currentSchemaWrapper.getDelegate() == currentSchema,
					"Invalid current schema used!"
				);
				final CatalogSchemaDecorator originalSchemaBeforeExchange = Objects.requireNonNull(
					this.schema.compareAndExchange(
						currentSchemaWrapper,
						new CatalogSchemaDecorator(updatedInternalSchema)
					)
				);
				Assert.isTrue(
					originalSchemaBeforeExchange.version() == currentSchema.version(),
					() -> new ConcurrentSchemaUpdateException(currentSchema, nextSchema)
				);
				// only after the exchange is known to have won the race - a losing exchange changed nothing to align
				// against
				this.usageRegistry.alignWith(updatedInternalSchema);
			}
			reconcileGlobalNormalization(updatedSchema);
		} catch (RuntimeException ex) {
			this.schema.set(new CatalogSchemaDecorator(currentSchema));
			adoptGlobalNormalizationRows(originalRows);
			throw ex;
		}
		return updatedInternalSchema;
	}

	/**
	 * Modifies a catalog schema using the provided mutation and updated schema.
	 *
	 * @param theMutation   The mutation to be applied on the catalog schema.
	 * @param catalogSchema The updated catalog schema.
	 * @return The modified catalog schema along with its impact on entity schemas.
	 */
	@Nonnull
	private CatalogSchemaWithImpactOnEntitySchemas modifyCatalogSchema(
		@Nonnull CatalogSchemaMutation theMutation,
		@Nonnull CatalogSchemaContract catalogSchema
	) {
		final CatalogSchemaWithImpactOnEntitySchemas schemaWithImpactOnEntitySchemas;
		if (theMutation instanceof LocalCatalogSchemaMutation localCatalogSchemaMutation) {
			schemaWithImpactOnEntitySchemas = localCatalogSchemaMutation.mutate(
				catalogSchema, getEntitySchemaAccessor());
		} else {
			schemaWithImpactOnEntitySchemas = theMutation.mutate(catalogSchema);
		}
		Assert.isPremiseValid(
			schemaWithImpactOnEntitySchemas != null && schemaWithImpactOnEntitySchemas.updatedCatalogSchema() != null,
			"Catalog schema mutation is expected to produce CatalogSchema instance!"
		);
		return schemaWithImpactOnEntitySchemas;
	}

	/**
	 * Modifies the name of an entity schema.
	 *
	 * @param renameEntitySchemaMutation The mutation to rename the entity schema.
	 * @param transactionRef             The reference to the transaction.
	 * @param catalogSchema              The updated catalog schema.
	 * @return The modified entity schema.
	 */
	@Nonnull
	private CatalogSchemaContract modifyEntitySchemaName(
		@Nullable UUID sessionId,
		@Nonnull ModifyEntitySchemaNameMutation renameEntitySchemaMutation,
		@Nullable Transaction transactionRef,
		@Nonnull CatalogSchemaContract catalogSchema
	) {
		if (renameEntitySchemaMutation.isOverwriteTarget() && this.entityCollections.containsKey(
			renameEntitySchemaMutation.getNewName())) {
			replaceEntityCollectionInternal(
				sessionId,
				transactionRef != null,
				renameEntitySchemaMutation
			);
		} else {
			renameEntityCollectionInternal(
				sessionId,
				transactionRef != null,
				renameEntitySchemaMutation
			);
		}
		return CatalogSchema._internalBuildWithUpdatedVersion(
			catalogSchema,
			getEntitySchemaAccessor()
		);
	}

	/**
	 * Creates a new entity schema and adds it to the catalog schema.
	 *
	 * @param createEntitySchemaMutation The mutation used to create the entity schema.
	 * @param catalogSchema              The catalog schema to add the new entity schema to.
	 * @return The updated catalog schema.
	 * @throws io.evitadb.api.exception.IdentifierOverflowException when the entity collection primary keys of the
	 *                                                              catalog are exhausted, before anything changes
	 */
	@Nonnull
	private CatalogSchema createEntitySchema(
		@Nonnull CreateEntitySchemaMutation createEntitySchemaMutation,
		@Nullable Transaction transaction,
		@Nonnull CatalogSchemaContract catalogSchema
	) {
		final String entityType = createEntitySchemaMutation.getName();
		this.persistenceService.verifyEntityType(
			this.entityCollections.values(),
			entityType
		);
		final long catalogVersion = this.getVersion();
		final int entityTypePrimaryKey = SequenceService.nextValueOrExhausted(this.entityTypeSequence);
		if (entityTypePrimaryKey == SequenceService.EXHAUSTED) {
			throw SequenceService.exhausted(SequenceType.ENTITY_COLLECTION, getName(), null);
		}
		final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> entityCollectionPersistenceService = this.persistenceService
			.getOrCreateEntityCollectionPersistenceService(
				catalogVersion, entityType, entityTypePrimaryKey
			);
		if (entityCollectionPersistenceService.isNew() && Transaction.isTransactionAvailable()) {
			Transaction.registerCloseable(entityCollectionPersistenceService);
		}
		final EntityCollection newCollection = new EntityCollection(
			this.getName(),
			catalogVersion,
			this.getCatalogState(),
			entityTypePrimaryKey,
			entityType,
			64,
			this.persistenceService,
			entityCollectionPersistenceService,
			this.cacheSupervisor,
			this.sequenceService,
			this.trafficRecordingEngine
		);
		this.entityCollectionsByPrimaryKey.put(newCollection.getEntityTypePrimaryKey(), newCollection);
		this.entityCollections.put(newCollection.getEntityType(), newCollection);
		newCollection.attachToCatalog(null, this);
		final CatalogSchema newSchema = CatalogSchema._internalBuildWithUpdatedVersion(
			catalogSchema,
			getEntitySchemaAccessor()
		);
		entitySchemaUpdated(newCollection.getSchema());
		// when the catalog is in WARM-UP state we need to execute immediate flush when collection is created
		if (transaction == null) {
			flushMidSessionIfSchemaValid();
		}
		return newSchema;
	}

	/**
	 * Removes an entity schema from the catalog schema.
	 *
	 * @param removeEntitySchemaMutation The remove entity schema mutation.
	 * @param transaction                The transaction (optional).
	 * @param catalogSchema              The catalog schema (optional).
	 * @return The catalog schema contract after removing the entity schema.
	 */
	@Nonnull
	private CatalogSchemaContract removeEntitySchema(
		@Nonnull RemoveEntitySchemaMutation removeEntitySchemaMutation,
		@Nullable Transaction transaction,
		@Nonnull CatalogSchemaContract catalogSchema
	) {
		final EntityCollection collectionToRemove = this.entityCollections.remove(removeEntitySchemaMutation.getName());
		if (transaction == null && collectionToRemove != null) {
			final long catalogVersion = getVersion();
			this.persistenceService.deleteEntityCollection(
				catalogVersion,
				catalogVersion > 0L ?
					collectionToRemove.flush(catalogVersion) :
					updateIndexIfNecessary(
						// TOBEDONE #409 - we should execute all schema operations in asynchronous manner
						collectionToRemove.flush()
					)
			);
		}
		final CatalogSchemaContract result;
		if (collectionToRemove != null) {
			if (transaction != null) {
				collectionToRemove.removeLayer();
			}
			result = CatalogSchema._internalBuildWithUpdatedVersion(
				catalogSchema,
				getEntitySchemaAccessor()
			);
			entitySchemaRemoved(collectionToRemove.getEntityType());
		} else {
			result = catalogSchema;
		}
		// when the catalog is in WARM-UP state we need to execute immediate flush when collection is removed
		if (transaction == null) {
			flushMidSessionIfSchemaValid();
		}
		return result;
	}

	/**
	 * Preflights every {@link ModifyEntitySchemaMutation} in a batch against the collection it targets, so that a
	 * refusal is raised **before** any schema is exchanged. It also runs before any mutation of the batch is
	 * registered with the transaction, so its refusal leaves the transaction usable - unless an enclosing batch has
	 * already registered the catalog mutation that fanned out into this one.
	 *
	 * The problem this solves is failure atomicity, not validation coverage. A catalog-level change to a global
	 * attribute fans out into one entity mutation per consuming collection, and the loop below applies them one at a
	 * time - each exchanging its schema and writing its storage part. If the fourth collection refuses, the `catch`
	 * restores only {@link #schema}: the three collections already updated keep the change, in memory and on disk,
	 * while the catalog schema says the operation failed. Checking all of them first is what makes the cascade
	 * all-or-nothing without holding a rollback log of exchanged schemas.
	 *
	 * Collections that do not exist yet are skipped - a batch may create one and then modify it, and there is nothing
	 * to preflight against until it exists.
	 *
	 * Every collection is preflighted against the state before the batch, while the real pass applies the batch in
	 * order. Each collection therefore learns which entity types the mutations before its own create, remove, rename
	 * or modify, so that it raises a refusal depending on another collection's state only when nothing earlier in
	 * the batch changed that state. Earlier global attribute changes are also tracked so a compound preflight can
	 * recognize affected cascades and attachments.
	 *
	 * Before that dry run, the payload check follows nested renames in order and requires the final name to match
	 * the targeted collection's name. It checks every indexing expression against the reads its slot admits
	 * ({@link IndexingExpressionInputValidator}). It also covers collections the dry run skips, such as a collection
	 * the batch creates or one whose dry run ends without a verdict.
	 * The trigger factories refuse some expressions only in the deferred rebuild, after the collection has exchanged
	 * and buffered the schema; in a warming-up catalog that refusal raises the unpublishable barrier.
	 *
	 * @param schemaMutations the batch about to be applied
	 * @throws InvalidSchemaMutationException when an indexing expression, final name change or inheritance is refused
	 * @throws io.evitadb.api.exception.SortableAttributeCompoundSchemaException when a compound element is refused
	 */
	private void verifyEntitySchemaMutationsApplicable(
		@Nonnull LocalCatalogSchemaMutation[] schemaMutations
	) {
		for (final LocalCatalogSchemaMutation theMutation : schemaMutations) {
			if (theMutation instanceof ModifyEntitySchemaMutation modifyEntitySchemaMutation) {
				final String collectionName = modifyEntitySchemaMutation.getName();
				String finalName = collectionName;
				for (final LocalEntitySchemaMutation child : modifyEntitySchemaMutation.getSchemaMutations()) {
					if (child instanceof ModifyEntitySchemaNameMutation rename) {
						finalName = rename.getNewName();
					}
				}
				if (!collectionName.equals(finalName)) {
					throw new InvalidSchemaMutationException(
						"A collection rename cannot be nested inside an entity schema update. " +
							"Use a catalog-level collection rename."
					);
				}
				IndexingExpressionInputValidator.validateEntitySchemaMutation(modifyEntitySchemaMutation);
			}
		}
		final CatalogSchema currentCatalogSchema = getInternalSchema();
		final Set<String> entityTypesChangedEarlier = new HashSet<>(schemaMutations.length);
		final Set<String> globalAttributesChangedEarlier = new LazyHashSet<>(schemaMutations.length);
		for (final LocalCatalogSchemaMutation theMutation : schemaMutations) {
			if (theMutation instanceof ModifyEntitySchemaMutation modifyEntitySchemaMutation) {
				final EntityCollection entityCollection =
					this.entityCollections.get(modifyEntitySchemaMutation.getName());
				if (entityCollection != null) {
					entityCollection.verifySchemaMutationsApplicable(
						currentCatalogSchema, entityTypesChangedEarlier, globalAttributesChangedEarlier,
						modifyEntitySchemaMutation.getSchemaMutations()
					);
				}
				entityTypesChangedEarlier.add(modifyEntitySchemaMutation.getName());
			} else if (theMutation instanceof CreateEntitySchemaMutation createEntitySchemaMutation) {
				entityTypesChangedEarlier.add(createEntitySchemaMutation.getName());
			} else if (theMutation instanceof RemoveEntitySchemaMutation removeEntitySchemaMutation) {
				entityTypesChangedEarlier.add(removeEntitySchemaMutation.getName());
			} else if (theMutation instanceof ModifyEntitySchemaNameMutation renameEntitySchemaMutation) {
				entityTypesChangedEarlier.add(renameEntitySchemaMutation.getName());
				entityTypesChangedEarlier.add(renameEntitySchemaMutation.getNewName());
			} else if (theMutation instanceof GlobalAttributeSchemaMutation globalAttributeMutation &&
				(theMutation instanceof ModifyAttributeSchemaTypeMutation ||
					theMutation instanceof ModifyAttributeSchemaNameMutation ||
					theMutation instanceof RemoveAttributeSchemaMutation)) {
				globalAttributesChangedEarlier.add(globalAttributeMutation.getName());
				if (globalAttributeMutation instanceof ModifyAttributeSchemaNameMutation renameAttribute) {
					globalAttributesChangedEarlier.add(renameAttribute.getNewName());
				}
			}
		}
	}

	/**
	 * Modifies the entity schema by applying the given schema mutations.
	 *
	 * @param sessionId                  The session the modification is performed on behalf of, or null when it is
	 *                                   applied by the transactional replayer, which has no session.
	 * @param modifyEntitySchemaMutation The modifications to be applied to the entity schema.
	 * @param catalogSchema              The catalog schema associated with the entity.
	 * @param entityCollection           The collection whose schema is being modified.
	 * @return the catalog schema carrying the version bumped by this modification
	 */
	@Nonnull
	private CatalogSchemaContract modifyEntitySchema(
		@Nullable UUID sessionId,
		@Nonnull ModifyEntitySchemaMutation modifyEntitySchemaMutation,
		@Nonnull CatalogSchemaContract catalogSchema,
		@Nonnull EntityCollection entityCollection
	) {
		if (!ArrayUtils.isEmpty(modifyEntitySchemaMutation.getSchemaMutations())) {
			entityCollection.updateSchema(
				sessionId,
				catalogSchema,
				modifyEntitySchemaMutation.getSchemaMutations()
			);
		}
		return CatalogSchema._internalBuildWithUpdatedVersion(
			catalogSchema,
			getEntitySchemaAccessor()
		);
	}

	/**
	 * Method creates {@link QueryPlanningContext} that is used for read operations.
	 */
	@Nonnull
	private QueryPlanningContext createQueryContext(
		@Nonnull EvitaRequest evitaRequest, @Nonnull EvitaSessionContract session) {
		return new QueryPlanningContext(
			this,
			null,
			session, evitaRequest,
			evitaRequest.isQueryTelemetryRequested() ? QueryTelemetry.root(QueryPhase.OVERALL) : null,
			Collections.emptyMap(),
			Collections.emptyMap(),
			this.cacheSupervisor
		);
	}

	/**
	 * Renames the existing entity collection in catalog.
	 */
	private void renameEntityCollectionInternal(
		@Nullable UUID sessionId,
		boolean transactionOpen,
		@Nonnull ModifyEntitySchemaNameMutation modifyEntitySchemaNameMutation
	) {
		final String currentName = modifyEntitySchemaNameMutation.getName();
		final String newName = modifyEntitySchemaNameMutation.getNewName();
		this.persistenceService.verifyEntityType(this.entityCollections.values(), newName);

		final EntityCollection entityCollectionToBeRenamed = getCollectionForEntityOrThrowException(currentName);
		doReplaceEntityCollectionInternal(
			sessionId,
			modifyEntitySchemaNameMutation,
			entityCollectionToBeRenamed,
			transactionOpen
		);
	}

	/**
	 * Plans and applies replacement of an occupied collection name.
	 */
	private void replaceEntityCollectionInternal(
		@Nullable UUID sessionId,
		boolean transactionOpen,
		@Nonnull ModifyEntitySchemaNameMutation modifyEntitySchemaNameMutation
	) {
		final EntityCollection entityCollectionToBeReplacedWith = getCollectionForEntityOrThrowException(
			modifyEntitySchemaNameMutation.getName()
		);

		doReplaceEntityCollectionInternal(
			sessionId,
			modifyEntitySchemaNameMutation,
			entityCollectionToBeReplacedWith,
			transactionOpen
		);
	}

	/**
	 * Plans the bindings of an entity schema update, checks their effective namespaces when requested, hands the
	 * finished pending schema to `checkAndInstallPendingSchema` and only then installs the bindings of the other
	 * collections. A refusal in planning, in the namespace check or in the callback leaves the other collections
	 * untouched.
	 * A warm-up normalization refusal after planning a rebind of another collection bars publication and causes a
	 * reload of the last published version.
	 *
	 * @param pendingSchema the candidate for the collection being updated
	 * @param addressedReferences reference names addressed by the change, keyed by owner entity type
	 * @param referenceOrigins previous names of renamed references in the pending schema; a name renamed away or
	 *                         removed maps to `null`, so a reference created under it later is checked as new
	 * @param validateNamespace whether to check for new effective attribute and compound name clashes
	 * @param checkAndInstallPendingSchema checks the finished pending schema before installing it
	 */
	public void rebindReflectedReferences(
		@Nonnull EntitySchema pendingSchema,
		@Nonnull Map<String, Set<String>> addressedReferences,
		@Nonnull Map<String, String> referenceOrigins,
		boolean validateNamespace,
		@Nonnull Consumer<EntitySchema> checkAndInstallPendingSchema
	) {
		final String pendingType = pendingSchema.getName();
		final List<ReflectedReferenceRebind> rebindings = planReflectedReferenceBindings(
			this.entityCollections, entityType -> pendingType.equals(entityType) ? pendingSchema : null,
			addressedReferences
		);
		if (validateNamespace) {
			checkReflectedReferenceNamespaces(rebindings, pendingSchema, referenceOrigins);
		}
		EntitySchema finishedPendingSchema = pendingSchema;
		for (final ReflectedReferenceRebind rebind : rebindings) {
			if (rebind.proposedSchema() == pendingSchema) {
				finishedPendingSchema = rebind.boundSchema();
				break;
			}
		}
		try {
			getAnalysisStepRegistry().validateNormalizationDescriptions(finishedPendingSchema);
		} catch (InvalidSchemaMutationException refusal) {
			if (getCatalogState() == CatalogState.WARMING_UP && !Transaction.isTransactionAvailable() &&
				rebindings.stream().anyMatch(rebind -> rebind.proposedSchema() != pendingSchema)) {
				try {
					if (recordUnpublishableCause(refusal)) {
						log.error(
							"Catalog `{}` will be deactivated because a warm-up schema update for `{}` was refused " +
								"during normalization validation after planning changes to dependent reflections. " +
								"Activating the catalog again loads the last published version.",
							getName(), pendingType, refusal
						);
					}
				} catch (RuntimeException | Error schedulingFailure) {
					attachSuppressed(refusal, schedulingFailure);
				}
			}
			throw refusal;
		}
		checkAndInstallPendingSchema.accept(finishedPendingSchema);
		installReflectedReferenceBindings(rebindings, pendingSchema);
	}

	/**
	 * Computes live bindings against a single view of the proposed collection names and reference declarations.
	 *
	 * @param collections surviving collections keyed by their proposed names
	 * @param proposedSchema looks up an overriding schema, returning null when the collection schema is unchanged
	 * @param addressedReferences reference names that force a fresh binding, keyed by their proposed owner name
	 * @return the changed bindings, with their original and proposed declarations
	 */
	@Nonnull
	private static List<ReflectedReferenceRebind> planReflectedReferenceBindings(
		@Nonnull Map<String, EntityCollection> collections,
		@Nonnull Function<String, EntitySchema> proposedSchema,
		@Nonnull Map<String, Set<String>> addressedReferences
	) {
		final Function<String, Optional<? extends EntitySchemaContract>> schemaLookup = entityType -> {
			final EntitySchema proposed = proposedSchema.apply(entityType);
			return proposed == null ?
				ofNullable(collections.get(entityType)).map(EntityCollection::getInternalSchema) : of(proposed);
		};
		final List<ReflectedReferenceRebind> rebindings = new ArrayList<>();
		for (final Entry<String, EntityCollection> entry : collections.entrySet()) {
			final EntityCollection collection = entry.getValue();
			final EntitySchema original = collection.getInternalSchema();
			final EntitySchema proposed = Objects.requireNonNullElse(proposedSchema.apply(entry.getKey()), original);
			final EntitySchema bound = ReflectedReferenceBinder.bind(
				proposed, schemaLookup, BindingMode.LIVE_CHANGE, addressedReferences
			);
			if (bound != proposed) {
				rebindings.add(new ReflectedReferenceRebind(original, proposed, bound));
			}
		}
		return rebindings;
	}

	/**
	 * Checks each changed reflection against its previous effective namespace. Only the pending entity schema
	 * update can rename references themselves.
	 *
	 * @param rebindings the proposed changes to check
	 * @param pendingSchema the candidate entity schema update, or null for a collection relabel
	 * @param referenceOrigins previous names of references in the pending schema, with null for newly used names
	 */
	private static void checkReflectedReferenceNamespaces(
		@Nonnull List<ReflectedReferenceRebind> rebindings,
		@Nullable EntitySchema pendingSchema,
		@Nonnull Map<String, String> referenceOrigins
	) {
		for (final ReflectedReferenceRebind rebind : rebindings) {
			final Map<String, String> origins = rebind.proposedSchema() == pendingSchema ? referenceOrigins : Map.of();
			for (final ReferenceSchemaContract reference : rebind.boundSchema().getReferences().values()) {
				final String name = reference.getName();
				if (reference instanceof ReflectedReferenceSchema rebound &&
					reference != rebind.proposedSchema().getReferences().get(name)) {
					final String originalName = origins.getOrDefault(name, name);
					AttributeNamespaceValidator.checkEffective(
						originalName == null ? null : rebind.originalSchema().getReferences().get(originalName),
						rebound
					);
				}
			}
		}
	}

	/**
	 * Stores checked bindings on the installed collections. Resolving by the proposed name also selects the new
	 * warm-up shell when the source collection was copied to its destination file.
	 *
	 * @param rebindings the binding changes to install
	 * @param pendingSchema a schema already installed by the entity schema update, or null for a collection relabel
	 */
	private void installReflectedReferenceBindings(
		@Nonnull List<ReflectedReferenceRebind> rebindings, @Nullable EntitySchema pendingSchema
	) {
		for (final ReflectedReferenceRebind rebind : rebindings) {
			final EntitySchema proposed = rebind.proposedSchema();
			if (proposed != pendingSchema) {
				getCollectionForEntityOrThrowException(proposed.getName())
					.exchangeAndStoreSchema(proposed, rebind.boundSchema());
			}
		}
	}

	/**
	 * Relabels managed entity targets and declared managed group targets. A reflected reference gets its group
	 * from its source during binding. During replay, leave a colliding reflection at its original target so that
	 * the later records of a legacy replacement can remove it.
	 *
	 * @param schema the schema whose reference targets may need to change
	 * @param oldName the previous name of the entity type
	 * @param newName the new name of the entity type
	 * @param replay whether an accepted mutation is being reapplied outside a session
	 * @return the relabeled schema, or the input if no references were relabeled
	 */
	@Nonnull
	private static EntitySchema relabelReferenceTargets(
		@Nonnull EntitySchema schema, @Nonnull String oldName, @Nonnull String newName, boolean replay
	) {
		final List<ReferenceSchemaContract> relabeledReferences = new ArrayList<>();
		for (final ReferenceSchemaContract contract : schema.getReferences().values()) {
			if (contract instanceof ReferenceSchema reference) {
				ReferenceSchemaContract relabeled = reference;
				if (reference.isReferencedEntityTypeManaged() && oldName.equals(reference.getReferencedEntityType())) {
					if (replay && reference instanceof ReflectedReferenceSchema reflection &&
						schema.getReflectedReferenceFor(newName, reflection.getReflectedReferenceName()).isPresent()) {
						continue;
					}
					relabeled = reference.withUpdatedReferencedEntityType(newName);
				}
				if (!(reference instanceof ReflectedReferenceSchema) && reference.isReferencedGroupTypeManaged() &&
					oldName.equals(reference.getReferencedGroupType())) {
					relabeled = ((ReferenceSchema) relabeled).withUpdatedReferencedGroupType(newName);
				}
				if (reference != relabeled) {
					relabeledReferences.add(relabeled);
				}
			}
		}
		return relabeledReferences.isEmpty() ? schema :
			schema.withReplacedReferenceSchema(relabeledReferences.toArray(ReferenceSchemaContract[]::new));
	}

	/**
	 * Computes the relabeled schemas and their live bindings before storage or catalog changes. The incoming
	 * collection participates under the destination name. The displaced collection participates in neither pass.
	 *
	 * @param rename the name mutation to plan
	 * @param source the collection taking the destination name
	 * @param displaced the distinct collection that will be replaced, or null for a free destination
	 * @param fromSession whether to check reflection collisions and effective namespaces during live admission
	 * @return the relabels, bindings and destination dependencies to apply
	 */
	@Nonnull
	private CollectionRelabelPlan planCollectionRelabel(
		@Nonnull ModifyEntitySchemaNameMutation rename,
		@Nonnull EntityCollection source,
		@Nullable EntityCollection displaced,
		boolean fromSession
	) {
		final String oldName = rename.getName();
		final String newName = rename.getNewName();
		final boolean nameChanges = !oldName.equals(newName);
		final EntitySchema namedSource = (EntitySchema) rename.mutate(getSchema(), source.getInternalSchema());
		final Map<String, EntityCollection> survivors = createHashMap(this.entityCollections.size());
		final Map<String, EntitySchema> relabels = new HashMap<>();
		final Map<String, Set<String>> addressed = new HashMap<>();
		for (final Entry<String, EntityCollection> entry : this.entityCollections.entrySet()) {
			final EntityCollection collection = entry.getValue();
			if (collection == displaced) {
				continue;
			}
			final EntitySchema original = collection.getInternalSchema();
			if (nameChanges && fromSession) {
				original.assertReflectionsCanBeRetargeted(oldName, newName);
			}
			final EntitySchema named = collection == source ? namedSource : original;
			final EntitySchema relabeled =
				nameChanges ? relabelReferenceTargets(named, oldName, newName, !fromSession) : named;
			survivors.put(relabeled.getName(), collection);
			if (relabeled != original) {
				relabels.put(relabeled.getName(), relabeled);
				collectAddressedReflections(named, relabeled, addressed);
			}
		}
		final List<ReflectedReferenceRebind> rebindings =
			planReflectedReferenceBindings(survivors, relabels::get, addressed);
		if (fromSession) {
			checkReflectedReferenceNamespaces(rebindings, null, Map.of());
		}

		final Set<String> triggerOwners = displaced == null ?
			Set.of() : findTriggerOwners(survivors, relabels, newName);
		return new CollectionRelabelPlan(namedSource, relabels, rebindings, triggerOwners);
	}

	/**
	 * Records the reflections a relabel retargeted, so that binding refreshes them even when their source is equal
	 * by value.
	 *
	 * @param named the schema before its reference targets were relabeled
	 * @param relabeled the schema with relabeled reference targets
	 * @param addressed reference names that force a fresh binding, keyed by their proposed owner name
	 */
	private static void collectAddressedReflections(
		@Nonnull EntitySchema named,
		@Nonnull EntitySchema relabeled,
		@Nonnull Map<String, Set<String>> addressed
	) {
		for (final ReferenceSchemaContract reference : relabeled.getReferences().values()) {
			if (reference instanceof ReflectedReferenceSchema &&
				reference != named.getReferences().get(reference.getName())) {
				addressed.computeIfAbsent(relabeled.getName(), ignored -> new HashSet<>())
					.add(reference.getName());
			}
		}
	}

	/**
	 * Finds the surviving owners whose references can read the collection a replacement displaces. Changed bindings
	 * already schedule their owners for a trigger rebuild, but unchanged owners can still depend on the displaced
	 * schema.
	 *
	 * @param survivors surviving collections keyed by their proposed names
	 * @param relabels schemas with changed names or reference targets, keyed by proposed name
	 * @param newName the occupied destination name
	 * @return names of the owners whose expression triggers must be rebuilt
	 */
	@Nonnull
	private static Set<String> findTriggerOwners(
		@Nonnull Map<String, EntityCollection> survivors,
		@Nonnull Map<String, EntitySchema> relabels,
		@Nonnull String newName
	) {
		final Set<String> triggerOwners = new HashSet<>();
		survivors.forEach((name, collection) -> {
			final EntitySchema schema = relabels.getOrDefault(name, collection.getInternalSchema());
			if (schema.getReferences().values().stream().anyMatch(ref -> referencesCollection(ref, newName))) {
				triggerOwners.add(name);
			}
		});
		return triggerOwners;
	}

	/**
	 * Checks whether a reference points to the replaced collection as a target or as its managed group.
	 *
	 * @param reference a surviving reference declaration
	 * @param entityType the occupied destination name
	 * @return whether the reference can read the replaced collection
	 */
	private static boolean referencesCollection(
		@Nonnull ReferenceSchemaContract reference, @Nonnull String entityType
	) {
		if (entityType.equals(reference.getReferencedEntityType())) {
			return true;
		}
		return (!(reference instanceof ReflectedReferenceSchema reflection) ||
			reflection.isReflectedReferenceAvailable()) &&
			reference.isReferencedGroupTypeManaged() && entityType.equals(reference.getReferencedGroupType());
	}

	/**
	 * Applies one collection rename or replacement after its relabel, binding and session namespace checks pass.
	 * A refusal from those checks leaves both collection lookups, the schema index and pending trigger work intact.
	 * An engine failure while applying the plan raises the warm-up publication barrier or rolls back the live
	 * transaction. The expression-trigger build runs separately at the end of the catalog batch and uses the same
	 * recovery paths.
	 *
	 * In warm-up, the published source name and primary key must match the collection being renamed. A collection
	 * created or renamed earlier in the session can still be unpublished if the inline flush was skipped
	 * ({@link #flushMidSessionIfSchemaValid()}) or found no change to publish.
	 *
	 * @param sessionId the originating session, or null during WAL replay
	 * @param rename the mutation that installs the destination name on the source schema; its new name is a free name
	 *               or the name of the collection being replaced
	 * @param source the collection taking the destination name
	 * @param transactionOpen whether the operation runs in a transaction
	 */
	private void doReplaceEntityCollectionInternal(
		@Nullable UUID sessionId,
		@Nonnull ModifyEntitySchemaNameMutation rename,
		@Nonnull EntityCollection source,
		boolean transactionOpen
	) {
		final String oldName = rename.getName();
		final String newName = rename.getNewName();
		final EntityCollection destination = this.entityCollections.get(newName);
		final EntityCollection displaced = destination == source ? null : destination;
		final CollectionRelabelPlan plan = planCollectionRelabel(rename, source, displaced, sessionId != null);
		final int sourcePrimaryKey = source.getEntityTypePrimaryKey();
		final long catalogVersion = getVersion();
		if (!transactionOpen) {
			Assert.isTrue(
				this.persistenceService.getCatalogHeader(catalogVersion)
					.getEntityTypeFileIndexIfExists(oldName)
					.filter(it -> it.entityTypePrimaryKey() == sourcePrimaryKey)
					.isPresent(),
				() -> new InvalidSchemaMutationException(
					"Entity collection `" + oldName + "` cannot be renamed to `" + newName +
						"` yet: it was created or renamed earlier in this warm-up session and has not been stored " +
						"since, and a rename finds the data file of the collection it renames among the stored ones. " +
						"It can be renamed once the catalog has stored it."
				)
			);
			Assert.isPremiseValid(catalogVersion == 0L, "Catalog version is expected to be `0`!");
		}

		try {
			final EntityCollection incoming;
			if (transactionOpen) {
				incoming = source;
			} else {
				// Store the name in the copied snapshot. A name-only rename leaves no new collection part for
				// the inline flush to detect, so publication still depends on the batch's other pending changes.
				final EntitySchema original = source.getInternalSchema();
				if (plan.namedSource() != original) {
					source.exchangeAndStoreSchema(original, plan.namedSource());
				}
				final EntityCollectionHeaderWithCollection flushed = source.flush();
				final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> newService =
					this.persistenceService.replaceCollectionWith(catalogVersion, flushed.header(), newName);
				incoming = flushed.collection().createCopyWithNewPersistenceService(
					catalogVersion, getCatalogState(), newService
				);
			}

			Assert.isPremiseValid(
				this.entityCollections.remove(oldName) == source,
				"Entity collection is expected to be removed from the catalog!"
			);
			this.entityCollections.put(newName, incoming);
			if (displaced != null) {
				this.entityCollectionsByPrimaryKey.remove(displaced.getEntityTypePrimaryKey());
			}
			this.entityCollectionsByPrimaryKey.put(sourcePrimaryKey, incoming);

			plan.relabels().forEach((name, schema) -> {
				final EntityCollection collection = getCollectionForEntityOrThrowException(name);
				final EntitySchema current = collection.getInternalSchema();
				if (current != schema) {
					collection.exchangeAndStoreSchema(current, schema);
				}
			});
			installReflectedReferenceBindings(plan.rebindings(), null);
			removeRenamedSourceSchema(oldName, newName);
			plan.triggerOwners().forEach(this::markEntityTypeForTriggerRebuild);
			if (!transactionOpen) {
				flushMidSessionIfSchemaValid();
			}
		} catch (Throwable ex) {
			// A refused plan has no side effects. An interrupted install can leave the collection under its old
			// lookup key with its new schema already on disk, which warm-up cannot roll back.
			if (!transactionOpen) {
				markUnpublishable(ex);
			}
			throw ex;
		}
	}

	/**
	 * Removes the source name of a collection rename or replacement from the schema index, together with the
	 * expression triggers it owns ({@link #entitySchemaRemoved(String)}). When the source and destination names are
	 * the same, the name belongs to the surviving collection and nothing is removed.
	 *
	 * @param sourceName      the name of the renamed collection before the change
	 * @param destinationName the name the renamed collection takes
	 */
	private void removeRenamedSourceSchema(@Nonnull String sourceName, @Nonnull String destinationName) {
		if (!sourceName.equals(destinationName)) {
			entitySchemaRemoved(sourceName);
		}
	}

	/**
	 * Tests the warm-up publication barrier and validates the schema against any still-registered writer's
	 * baseline. The writer lookup comes first because a failing close raises the barrier before deregistering.
	 * A refusal or a raised barrier is only logged as a WARN: termination skips the flush and the header write and
	 * still releases every resource, and the last published bootstrap record keeps naming the state it named.
	 * @return whether this warm-up catalog may flush its changes during termination
	 */
	private boolean canPublishWarmUpOnTermination() {
		final SessionChecks writer = getWarmUpAnalyzerChecks();
		if (isPublishable()) {
			try {
				validateFinalSchema(writer);
			} catch (RuntimeException ex) {
				logSkippedWarmUpPublication(ex.getMessage(), ex);
				return false;
			}
			if (isPublishable()) {
				return true;
			}
		}
		logSkippedWarmUpPublication(this.unpublishableCause.get().getMessage(), null);
		return false;
	}

	/**
	 * Logs that termination keeps the last published state instead of publishing this catalog's warm-up changes.
	 * @param reason the message of the refusal or of the barrier's cause
	 * @param refusal the validation refusal to log with its stack trace, or null when the barrier's cause decided
	 */
	private void logSkippedWarmUpPublication(@Nullable String reason, @Nullable Throwable refusal) {
		log.warn(
			"Skipping warm-up publication for catalog `{}` during termination: {}. " +
				"The last published state is intact.",
			getName(), reason, refusal
		);
	}

	/**
	 * Releases collection resources and publishes final warm-up headers when no call of the writer is running, the
	 * publication probe passes and every collection flush succeeds. The transaction manager is closed and every
	 * collection is terminated whatever is decided. A publication writes the in-memory schema first when a failed
	 * warm-up schema batch could not write the schema it restored ({@link #restoredSchemaUnbuffered}).
	 *
	 * **A warming-up catalog is published only when no call of its writer is running.** The decision and everything
	 * after it run under {@link #warmUpCallLock}, taken without waiting: when a call holds it, the call can still be
	 * changing the state and its session close has not validated it, so nothing is published, the skip is logged as a
	 * warning, and the instance is barred from publishing at once, because the call's own session close would
	 * otherwise flush a catalog whose collections this method is releasing. The last published state stays the
	 * catalog's state, which is the state a reload finds. A termination that holds the lock bars the instance just
	 * before releasing it, for the call queued behind it. Holding the lock is also what makes the publication probe
	 * sound: the schema it validates cannot change before the header that publishes it is stored.
	 *
	 * **Nor is it published beside a warm-up flush in progress** - the flush of a session close the drain ran without
	 * the lock, or one that a returning call dispatched before releasing it. The termination begins as far as flushes
	 * are concerned before it decides anything ({@link #beginWarmUpTermination(String)}): from then on no flush
	 * starts, and one in progress publishes nothing, so when one is in progress nothing is published at all and the
	 * last published state stays the catalog's state. The collections are released and the storage closed all the
	 * same - the flush's writes that still run fail on them, which completes its future exceptionally.
	 */
	private void terminateInternally() {
		final String catalogName = getName();
		final boolean warmingUp = getCatalogState() == CatalogState.WARMING_UP;
		// taken before anything is decided and kept until the collections are released, so that a call of the
		// writer can neither be running when the termination decides nor start before it is done
		final boolean callLockHeld = warmingUp && this.warmUpCallLock.tryLock();
		try {
			// begun before anything is decided as well: from here on no warm-up flush starts, and one still in progress
			// neither publishes nor lets this termination publish beside it, having barred the instance already
			final boolean flushInProgress = warmingUp && beginWarmUpTermination(catalogName);
			// close transaction manager
			IOUtils.closeQuietly(this.transactionManager::close);
			// flush all entity collections and store their headers
			final List<EntityCollectionHeader> entityHeaders;
			boolean changeOccurred = this.lastPersistedSchemaVersion != getInternalSchema().version();
			// Only a warming-up catalog persists anything at close, and only when no call of its writer is running, the
			// barrier is clear and the schema passes the publication probe - otherwise the flush and the header write
			// are skipped, the last published state stays, and the loop goes straight to releasing the resources. This
			// is the one barrier site that must NOT throw: shutdown has to finish.
			final boolean flushBeforeTerminate = callLockHeld && !flushInProgress && canPublishWarmUpOnTermination();
			if (flushInProgress) {
				log.warn(
					"Catalog `{}` is being terminated while a warm-up flush is still writing it, so neither the " +
						"flush nor the termination publishes anything. The stored catalog stays at the last version " +
						"it published, which a reload recovers completely; what the flushing session had not yet " +
						"published is dropped.",
					catalogName
				);
			}
			if (warmingUp && !callLockHeld && isPublishable()) {
				log.warn(
					"Catalog `{}` is being terminated while a call of its warm-up session is still running, so its " +
						"in-memory state is not published: the call can still be changing it, and the session close " +
						"that validates it has not run. The stored catalog stays at the last version it published; " +
						"the changes made since then are lost.",
					catalogName
				);
				// no deactivation is scheduled - the instance is being terminated by whoever terminates it, and the
				// barrier only has to stop the running call's session close from flushing it once the call returns
				this.unpublishableCause.compareAndSet(
					null, new InstanceTerminatedException("catalog `" + catalogName + "`")
				);
			}
			// tracks whether every collection got its changes onto the disk. A header names ALL of them at once, so
			// one collection failing means the header would describe a mix of what this run wrote and what the
			// previous one did - and a single root entity mutation can write into several collections through
			// reflected references, so publishing that mix tears exactly the per-entity consistency the write path
			// guarantees. Keeping the last published state is the correct outcome instead
			boolean everyCollectionFlushed = true;
			entityHeaders = new ArrayList<>(this.entityCollections.size());
			for (EntityCollection entityCollection : this.entityCollections.values()) {
				// in warmup state try to persist all changes in volatile memory
				if (flushBeforeTerminate) {
					final long lastSeenVersion = entityCollection.getVersion();
					try {
						entityHeaders.add(
							updateIndexIfNecessary(
								// TOBEDONE #409 - we should execute all schema operations in asynchronous manner
								entityCollection.flush()
							)
						);
						changeOccurred = changeOccurred || entityCollection.getVersion() != lastSeenVersion;
					} catch (RuntimeException ex) {
						// isolated per collection deliberately: a failure here must not cost the remaining
						// collections their termination, which is the only thing this method still owes them
						everyCollectionFlushed = false;
						log.warn(
							"Skipping warm-up publication for catalog `{}` during termination: flushing entity " +
								"collection `{}` failed with {}. The last published state is intact.",
							catalogName, entityCollection.getEntityType(), ex.getMessage(), ex
						);
					}
				}
				// in all states terminate collection operations - isolated for the same reason the flush above is:
				// releasing the remaining collections is the last thing this method owes them, and one collection
				// failing must not cost the others theirs
				if (!entityCollection.isTerminated()) {
					try {
						entityCollection.terminate();
					} catch (RuntimeException ex) {
						log.error(
							"Failed to terminate entity collection `{}` of catalog `{}` - its handles stay open " +
								"until the process ends.",
							entityCollection.getEntityType(), catalogName, ex
						);
					}
				}
			}

			// if any change occurred (this may happen only in warm up state)
			if (flushBeforeTerminate && changeOccurred && everyCollectionFlushed) {
				// a failing write skips the header below, through the catch at the end of this method
				if (this.restoredSchemaUnbuffered) {
					bufferCurrentSchema();
				}
				// the publisher checks the reflection chains before writing the header
				publishWarmUpState(
					this.dataStoreBuffer.popTrappedChanges(), entityHeaders, Functions.noOpIntConsumer(), true
				);
			}
			// log info
			log.info("Catalog {} successfully terminated.", catalogName);
		} catch (RuntimeException ex) {
			// log error
			log.error("Failed to terminate catalog {} due to: {}", catalogName, ex.getMessage(), ex);
		} finally {
			// close all resources here, here we just hand all objects to GC - in the `finally`, so that a publication
			// that failed above cannot leave the collections it has just released behind
			this.entityCollections.clear();
			if (callLockHeld) {
				// a call queued on the lock resumes the moment it is released - before `terminate()` closes the
				// persistence service - and finds the collections released; it must not publish what is left of them
				this.unpublishableCause.compareAndSet(
					null, new InstanceTerminatedException("catalog `" + catalogName + "`")
				);
				this.warmUpCallLock.unlock();
			}
		}
	}

	/**
	 * Begins the termination of this warming-up instance as far as its bootstrap writes are concerned: once this
	 * returns, no flush starts and none still in progress publishes - see {@link #warmUpFlushState} - and neither a
	 * go-live nor a rename starts either.
	 *
	 * Taken under {@link #warmUpPublicationLock}, so it waits for a header write already under way rather than letting
	 * the storage be closed beneath it. When a flush is in progress the instance is barred from publishing here, under
	 * the same lock and before any write of that flush can see the bit: the flush's refusal reaches
	 * {@link #markUnpublishable(Throwable)} through its future, and must find the barrier standing rather than report
	 * an engine failure and schedule a deactivation for an instance that is being terminated anyway.
	 *
	 * @param catalogName name of the catalog, for the cause the barrier records
	 * @return true when a warm-up flush was in progress, so that the termination must publish nothing itself
	 */
	private boolean beginWarmUpTermination(@Nonnull String catalogName) {
		this.warmUpPublicationLock.lock();
		try {
			final int previousState = this.warmUpFlushState.getAndUpdate(state -> state | WARM_UP_TERMINATION_BEGUN);
			final boolean flushInProgress = (previousState & ~WARM_UP_TERMINATION_BEGUN) != 0;
			if (flushInProgress) {
				this.unpublishableCause.compareAndSet(
					null, new InstanceTerminatedException("catalog `" + catalogName + "`")
				);
			}
			return flushInProgress;
		} finally {
			this.warmUpPublicationLock.unlock();
		}
	}

	/**
	 * Holds the checked relabel and binding changes until the catalog can install them.
	 *
	 * @param namedSource the source schema with its new name, before relabeling its reference targets
	 * @param relabels schemas with changed names or reference targets, keyed by proposed name
	 * @param rebindings binding changes computed against the relabeled schemas
	 * @param triggerOwners surviving owners that reference an occupied destination
	 */
	private record CollectionRelabelPlan(
		@Nonnull EntitySchema namedSource,
		@Nonnull Map<String, EntitySchema> relabels,
		@Nonnull List<ReflectedReferenceRebind> rebindings,
		@Nonnull Set<String> triggerOwners
	) {}

	/**
	 * Holds the inputs and result of binding one collection until the catalog has validated all proposed changes.
	 *
	 * @param originalSchema the schema installed in the collection
	 * @param proposedSchema the schema before binding, including any pending edits
	 * @param boundSchema the schema returned by the binder
	 */
	private record ReflectedReferenceRebind(
		@Nonnull EntitySchema originalSchema,
		@Nonnull EntitySchema proposedSchema,
		@Nonnull EntitySchema boundSchema
	) {
	}

	/**
	 * This class represents a bulk structure for initializing a catalog. It encapsulates
	 * the necessary data required for initializing entity collections, schemas, and the catalog itself.
	 *
	 * The {@code CatalogInitializationBulk} record holds references to mappings of entity collections
	 * by name and primary key, an index of entity schemas, and metadata about the catalog.
	 *
	 * This structure is intended to be used during operations that require batch initialization
	 * or setup of catalog-related data.
	 */
	private record CatalogInitializationBulk(
		@Nonnull Map<String, EntityCollection> collections,
		@Nonnull Map<Integer, EntityCollection> collectionByPk,
		@Nonnull Map<String, EntitySchemaContract> entitySchemaIndex,
		@Nonnull Catalog catalog,
		@Nonnull CatalogHeader<? extends LogRecordReference, ? extends CollectionReference> catalogHeader,
		@Nonnull ConcurrentHashMap<String, List<EntityIndex>> globalIndexes
	) {

		/**
		 * Adds a global index to the catalog initialization bulk for a specific entity type.
		 * This method ensures that only global indexes are added and associates them with the specified entity type.
		 * If no indexes are currently associated with the given entity type, a new list is created to store them.
		 *
		 * @param entityType the name of the entity type to which the global index should be added; must not be null
		 * @param index      the global index to be added; must not be null and must have a type of {@link EntityIndexType#GLOBAL}
		 */
		public void addGlobalIndex(@Nonnull String entityType, @Nonnull EntityIndex index) {
			Assert.isPremiseValid(
				index.getIndexKey().type() == EntityIndexType.GLOBAL,
				"Only global indexes are allowed in catalog initialization bulk!"
			);
			this.globalIndexes.computeIfAbsent(entityType, it -> new CopyOnWriteArrayList<>()).add(index);
		}

		/**
		 * Retrieves a list of global indexes associated with the specified entity type.
		 * If no global indexes are found for the given entity type, an empty list is returned.
		 *
		 * @param entityType the name of the entity type for which global indexes are requested; must not be null
		 * @return a list of {@link EntityIndex} objects that represent the global indexes for the specified entity type;
		 * an empty list if no global indexes are found
		 */
		@Nonnull
		public List<EntityIndex> globalIndexes(@Nonnull String entityType) {
			return this.globalIndexes.getOrDefault(entityType, Collections.emptyList());
		}
	}

	/**
	 * This implementation just manipulates with the set of EntityIndex in entity collection.
	 */
	public class CatalogIndexMaintainerImpl implements IndexMaintainer<CatalogIndexKey, CatalogIndex> {

		/**
		 * Returns entity index by its key. If such index doesn't exist, it is automatically created.
		 */
		@Nonnull
		@Override
		public CatalogIndex getOrCreateIndex(@Nonnull CatalogIndexKey catalogIndexKey) {
			return Catalog.this.dataStoreBuffer.getOrCreateIndexForModification(
				catalogIndexKey,
				cik -> Catalog.this.getCatalogIndex(cik.scope())
			);
		}

		/**
		 * Catalog indexes are not addressable by storage primary key — always returns null.
		 */
		@Nonnull
		@Override
		public CatalogIndex getOrCreateIndexByPrimaryKey(int indexPrimaryKey) {
			return Catalog.this.dataStoreBuffer.getOrCreateIndexForModification(
				indexPrimaryKey,
				Catalog.this.catalogIndexMaintainer::getIndexByPrimaryKey
			);
		}

		/**
		 * Returns existing index for passed `catalogIndexKey` or returns null.
		 */
		@Nullable
		@Override
		public CatalogIndex getIndexIfExists(@Nonnull CatalogIndexKey catalogIndexKey) {
			return catalogIndexKey.scope() == Scope.ARCHIVED ?
				Catalog.this.archiveCatalogIndex.get() : Catalog.this.catalogIndex;
		}

		/**
		 * Catalog indexes are not addressable by storage primary key — always returns null.
		 */
		@Nullable
		@Override
		public CatalogIndex getIndexByPrimaryKeyIfExists(int indexPrimaryKey) {
			return null;
		}

		/**
		 * Removes entity index by its key. If such index doesn't exist, exception is thrown.
		 *
		 * @throws IllegalArgumentException when entity index doesn't exist
		 */
		@Override
		public void removeIndex(@Nonnull CatalogIndexKey entityIndexKey) {
			throw new GenericEvitaInternalError("Global catalog index is not expected to be removed!");
		}

		/**
		 * Catalog indexes are never retired, so there is never a primary key to install one under again.
		 *
		 * @throws GenericEvitaInternalError always
		 */
		@Nonnull
		@Override
		public CatalogIndex installIndex(
			@Nonnull CatalogIndexKey catalogIndexKey,
			int primaryKey,
			@Nonnull IntFunction<CatalogIndex> factory
		) {
			throw new GenericEvitaInternalError(
				"Catalog index `" + catalogIndexKey + "` is not expected to be installed under primary key " +
					primaryKey + "!"
			);
		}

		/**
		 * Catalog indexes are not addressable by storage primary key, so none is ever allocated for them.
		 *
		 * @throws GenericEvitaInternalError always
		 */
		@Override
		public int allocatePartitionPrimaryKey() {
			throw new GenericEvitaInternalError("Catalog indexes are not expected to allocate primary keys!");
		}

	}

	/**
	 * A class that serves as an accessor for the entity schemas in a Catalog object.
	 */
	private class CatalogEntitySchemaAccessor implements EntitySchemaProvider {
		@Nonnull
		@Override
		public Collection<EntitySchemaContract> getEntitySchemas() {
			return new ArrayList<>(Catalog.this.getEntitySchemaIndex().values());
		}

		@Nonnull
		@Override
		public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
			return Catalog.this.getEntitySchema(entityType).map(EntitySchemaContract.class::cast);
		}
	}

}
