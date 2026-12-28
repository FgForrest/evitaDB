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

package io.evitadb.core.session;

import io.evitadb.api.*;
import io.evitadb.api.CommitProgress.CommitVersions;
import io.evitadb.api.TransactionContract.CommitBehavior;
import io.evitadb.api.exception.*;
import io.evitadb.api.file.FileForFetch;
import io.evitadb.api.observability.trace.RepresentsMutation;
import io.evitadb.api.observability.trace.RepresentsQuery;
import io.evitadb.api.observability.trace.Traced;
import io.evitadb.api.proxy.EditorWriteOutcome;
import io.evitadb.api.proxy.ProxyFactory;
import io.evitadb.api.proxy.SealedEntityProxy;
import io.evitadb.api.proxy.SealedEntityProxy.Propagation;
import io.evitadb.api.proxy.SealedEntityReferenceProxy;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.DataInLocales;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.PriceContent;
import io.evitadb.api.query.require.PriceContentMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.cdc.ChangeCapturePublisher;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCapture;
import io.evitadb.api.requestResponse.cdc.ChangeCatalogCaptureRequest;
import io.evitadb.api.requestResponse.data.DeletedHierarchy;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.price.PriceMutation;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.api.requestResponse.mutation.MutationPredicate;
import io.evitadb.api.requestResponse.progress.Progress;
import io.evitadb.api.requestResponse.progress.ProgressingFuture;
import io.evitadb.api.requestResponse.schema.ClassSchemaAnalyzer;
import io.evitadb.api.requestResponse.schema.ClassSchemaAnalyzer.AnalysisResult;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaEditor.EntitySchemaBuilder;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.api.requestResponse.schema.mutation.LocalCatalogSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.CreateEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.RemoveEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.MakeCatalogAliveMutation;
import io.evitadb.api.requestResponse.schema.mutation.engine.ModifyCatalogSchemaMutation;
import io.evitadb.api.requestResponse.system.MaterializedVersionBlock;
import io.evitadb.api.requestResponse.system.WriteAheadLogVersionDescriptor;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecording;
import io.evitadb.api.requestResponse.trafficRecording.TrafficRecordingCaptureRequest;
import io.evitadb.api.task.ServerTask;
import io.evitadb.api.task.Task;
import io.evitadb.api.task.TaskStatus;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.catalog.CatalogConsumerControl;
import io.evitadb.core.cdc.ResumePositionValidator;
import io.evitadb.core.cdc.predicate.MutationPredicateFactory;
import io.evitadb.core.executor.Interruptible;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.core.metric.event.query.EntityEnrichEvent;
import io.evitadb.core.metric.event.query.EntityFetchEvent;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.traffic.TrafficRecordingEngine;
import io.evitadb.core.traffic.TrafficRecordingExportSettings;
import io.evitadb.core.traffic.TrafficRecordingSettings;
import io.evitadb.core.traffic.task.TrafficRecorderTask;
import io.evitadb.core.traffic.task.TrafficRecordingExportTask;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.TransactionWalFinalizer;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.function.Functions;
import io.evitadb.index.fulltext.analysis.FulltextAnalyzerBehaviourCheck.SessionChecks;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.ReflectionLookup;
import io.evitadb.utils.UUIDUtil;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.concurrent.NotThreadSafe;
import java.io.Serializable;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.schema.ClassSchemaAnalyzer.extractEntityTypeFromClass;
import static io.evitadb.utils.Assert.isPremiseValid;
import static io.evitadb.utils.Assert.isTrue;
import static io.evitadb.utils.ExceptionUtils.unwrapCompletionException;
import static java.util.Optional.empty;
import static java.util.Optional.of;
import static java.util.Optional.ofNullable;

/**
 * Session are created by the clients to envelope a "piece of work" with evitaDB. In web environment it's a good idea
 * to have session per request, in batch processing it's recommended to keep session per "record page" or "transaction".
 * There may be multiple {@link Transaction transaction} during single session instance life but there is no support
 * for transactional overlap - there may be at most single transaction open in single session.
 *
 * EvitaSession transaction behaves like <a href="https://en.wikipedia.org/wiki/Snapshot_isolation">Snapshot</a>
 * transaction. When no transaction is explicitly opened - each query to Evita behaves as one small transaction. Data
 * updates are not allowed without explicitly opened transaction.
 *
 * Remember to {@link #close()} when your work with Evita is finished.
 * EvitaSession contract is NOT thread safe.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@NotThreadSafe
@EqualsAndHashCode(of = "id")
@Slf4j
public final class EvitaSession implements EvitaInternalSessionContract {
	private static final Scope[] LIVE_SCOPE_ONLY = {Scope.LIVE};

	/**
	 * Evita instance this session is connected to.
	 */
	@Getter private final Evita evita;
	/**
	 * Date and time of the session creation.
	 */
	@Getter private final OffsetDateTime created = OffsetDateTime.now();
	/**
	 * Contains unique identification of this particular Evita session. The id is not currently used, but may be
	 * propagated into the logs in the future.
	 */
	private final UUID id = UUIDUtil.randomUUID();
	/**
	 * Contains commit behavior for this transaction.
	 *
	 * @see CommitBehavior
	 */
	@Getter private final CommitBehavior commitBehaviour;
	/**
	 * Contains information passed at the time session was created that defines its behaviour
	 */
	private final SessionTraits sessionTraits;
	/**
	 * Reference, which allows to access a transaction object.
	 */
	private final AtomicReference<Transaction> transactionAccessor = new AtomicReference<>();
	/**
	 * Callback that will be called when the session is closed.
	 */
	private final EvitaSessionTerminationCallback terminationCallback;
	/**
	 * Reflection lookup is used to speed up reflection operation by memoizing the results for examined classes.
	 */
	private final ReflectionLookup reflectionLookup;
	/**
	 * Contains reference to the catalog to query / update.
	 */
	private final Catalog catalog;
	/**
	 * Contains reference to a control mechanism allowing to signalize work with tha catalog in particular version
	 * to avoid purging necessary files.
	 */
	private final Function<String, CatalogConsumerControl> catalogConsumerControl;
	/**
	 * Represents the starting version of the catalog schema.
	 * This variable is used to keep track of the initial version of the catalog schema.
	 */
	private final int startCatalogSchemaVersion;
	/**
	 * Behavior baseline and last verdict for a session that can author schema changes, null for a read-only session.
	 * The engine mutation executor reads it too, through the session registry, when a warm-up DDL operation probes
	 * whether it may publish.
	 */
	@Nullable private final SessionChecks analyzerChecks;
	/**
	 * Contains reference to the proxy factory that is used to create proxies for the entities.
	 */
	@Getter private final ProxyFactory proxyFactory;
	/**
	 * Object that tracks commit progress of the transaction.
	 */
	@Nonnull private final CommitProgressRecord commitProgress;

	/**
	 * Shared by all editors in a write transaction. Warm-up writes cannot roll back.
	 */
	@Nullable private final EditorWriteOutcome editorWriteOutcome;
	/**
	 * This future is created when closing sequence is initiated and is completed when the {@link #closedFuture} is
	 * finally created.
	 */
	private final AtomicReference<CompletableFuture<CompletionStage<CommitVersions>>> closingSequenceFuture = new AtomicReference<>();
	/**
	 * Claims termination once per session across go-live and commit progress completion. The first attempt owns
	 * all cleanup even if a step throws. A later caller finds termination running or finished elsewhere.
	 */
	private final AtomicBoolean terminationStarted = new AtomicBoolean(false);
	/**
	 * Flag is set to true, when the session is being closed and only termination callback is executing. The session
	 * should still be operative until the termination callback is finished.
	 */
	private final AtomicBoolean beingClosed = new AtomicBoolean(false);
	/**
	 * The stage of {@link #commitProgress} at which a close of this session counts as done, or an already completed
	 * future when a go-live closes the session. A close assigns it before completing {@link #closingSequenceFuture},
	 * also when its flush or commit fails. The session is active while this is `null`, and afterwards only while its
	 * termination callback runs - see {@link #isActive()}.
	 */
	private volatile CompletionStage<CommitVersions> closedFuture;
	/** Thread closing this session's returned streams through the close sequence. */
	@Nullable private volatile Thread streamCloseOwner;
	/** Thread settling a refused go-live, including its synchronous progress listeners. */
	@Nullable private volatile Thread goLiveCloseOwner;
	/**
	 * Terminal failure of a refused go-live and the progress available to reentrant closes during settlement.
	 */
	@Nullable private volatile GoLiveCloseFailure goLiveCloseFailure;
	/** Updater failure captured before a deferred close can discover a go-live refusal in stream cleanup. */
	@Nullable private volatile Throwable warmUpUpdaterFailure;
	/**
	 * What the logic `Evita#updateCatalogAsync` ran in this session of a warming-up catalog threw, once it has. From
	 * then on every completion of the warm-up close ends {@link #commitProgress} with it rather than with the outcome
	 * of the close - see {@link #closeNowAfterFailure(CommitBehavior, Throwable)}. Read when the close completes, which
	 * may happen on a transaction worker, hence volatile.
	 */
	@Nullable private volatile Throwable logicFailure;
	/**
	 * Timestamp of the last session activity (call). Volatile because read-only sessions permit parallel reads
	 * from multiple threads (see `EvitaSessionProxy`), and a plain `long` write is allowed to tear under the JMM.
	 */
	private volatile long lastCall = System.currentTimeMillis();
	/**
	 * Contains a number of nested session calls.
	 *
	 * For sessions whose transaction is controlled by an external client
	 * ({@link SessionTraits#isTransactionControlledExternally()}) the base value is pinned to `1` in the constructor,
	 * so that every individual operation invoked over the wire runs as a *nested* call (level `2`) and never counts as
	 * a root-level execution. This defers the commit-or-rollback decision to the external client and prevents a single
	 * recoverable operation failure from poisoning the whole transaction.
	 *
	 * The counter is intentionally non-atomic: it is only meaningful in read-write sessions, which are enforced to be
	 * single-threaded by the concurrency guard in `EvitaSessionProxy`. Read-only sessions permit parallel reads and
	 * may race on this field, but they never consult it — {@link #isRootLevelExecution()} only influences transaction
	 * rollback semantics and read-only sessions cannot open a transaction.
	 */
	private int nestLevel;
	/**
	 * Streams returned by {@link #getMutationsHistoryForward(ChangeCatalogCaptureRequest)},
	 * {@link #getMutationsHistoryReversed(ChangeCatalogCaptureRequest)},
	 * {@link #getRecordings(TrafficRecordingCaptureRequest)} and
	 * {@link #getRecordingsReversed(TrafficRecordingCaptureRequest)} that are still open.
	 * {@link #closeInternal(CommitBehavior)} closes them, {@link #goLiveAndCloseWithProgress(IntConsumer)} does not.
	 * Read-only sessions permit parallel reads, and yet another thread can close the session.
	 */
	private final Set<WeakReference<Stream<?>>> returnedStreams = ConcurrentHashMap.newKeySet();

	/**
	 * Method creates implicit filtering constraint that contains price filtering constraints for price in case
	 * the `entityMutation` contains mutations related to prices and the require constraint require fetching prices
	 * {@link PriceContentMode#RESPECTING_FILTER}.
	 */
	@Nullable
	private static FilterConstraint createQueryForFetchAfterUpsert(@Nonnull EntityMutation entityMutation, @Nullable EntityContentRequire[] require) {
		final boolean shouldPricesRespectFilter = require != null && Arrays.stream(require)
			.filter(PriceContent.class::isInstance)
			.map(it -> ((PriceContent) it).getFetchMode() == PriceContentMode.RESPECTING_FILTER)
			.findFirst()
			.orElse(false);
		final Set<PriceKey> usedPriceKeys;
		if (shouldPricesRespectFilter) {
			usedPriceKeys = entityMutation.getLocalMutations()
				.stream()
				.filter(PriceMutation.class::isInstance)
				.map(it -> ((PriceMutation) it).getPriceKey())
				.collect(Collectors.toSet());
		} else {
			usedPriceKeys = Collections.emptySet();
		}
		return usedPriceKeys.isEmpty() ?
			null :
			and(
				priceInPriceLists(usedPriceKeys.stream().map(PriceKey::priceList).distinct().toArray(String[]::new)),
				of(usedPriceKeys.stream().map(PriceKey::currency).distinct().toArray(Currency[]::new))
					.filter(it -> it.length == 1)
					.map(it -> priceInCurrency(it[0]))
					.orElse(null)
			);
	}

	/**
	 * Returns an entity type from the given entity or throws an unified exception.
	 */
	@Nonnull
	private static <T extends Serializable> String getEntityTypeFromEntity(@Nonnull T partiallyLoadedEntity, @Nonnull ReflectionLookup reflectionLookup) {
		final String entityType;
		if (partiallyLoadedEntity instanceof EntityClassifier entityClassifier) {
			entityType = entityClassifier.getType();
		} else if (partiallyLoadedEntity instanceof SealedEntityProxy sealedEntityProxy) {
			entityType = sealedEntityProxy.entity().getType();
		} else {
			entityType = extractEntityTypeFromClass(partiallyLoadedEntity.getClass(), reflectionLookup)
				.orElseThrow(() -> new EvitaInvalidUsageException(
					"Unsupported entity type `" + partiallyLoadedEntity.getClass() + "`! The class doesn't implement EntityClassifier nor represents a SealedEntityProxy!",
					"Unsupported entity type!"
				));
		}
		return entityType;
	}

	/**
	 * Creates the request factory of `enrichEntity` and `enrichOrLimitEntity`. When `require` contains its own
	 * {@link DataInLocales}, every request uses `require` unchanged and the entity's locales are ignored. Otherwise
	 * every request appends `dataInLocales` with the locales of the entity being enriched, so the enriched entity
	 * keeps the locales of the previously fetched one; an entity without any locale is enriched in all locales.
	 *
	 * @param entityType the type of the entity for which the request is to be created
	 * @param require    the data requirements of the request; the runtime component type of the array may be narrower
	 *                   than {@link EntityContentRequire}
	 * @return a factory that creates the {@link EvitaRequest} from the locales of the entity being enriched and
	 *         the expected result type
	 */
	@Nonnull
	private static BiFunction<Set<Locale>, Class<?>, EvitaRequest> createEvitaRequestFactoryPropagatingOriginalLocale(
		@Nonnull String entityType,
		@Nonnull EntityContentRequire... require
	) {
		return Arrays.stream(require).anyMatch(DataInLocales.class::isInstance) ?
			(locales, requestedClass) -> new EvitaRequest(
				Query.query(
					collection(entityType),
					require(
						entityFetch(require)
					)
				),
				OffsetDateTime.now(),
				requestedClass,
				entityType
			) :
			(originalLocales, requestedClass) -> {
				// The caller's array may be narrower than EntityContentRequire[] and cannot hold DataInLocales.
				final EntityContentRequire[] requirements =
					Arrays.copyOf(require, require.length + 1, EntityContentRequire[].class);
				requirements[require.length] = dataInLocales(originalLocales.toArray(new Locale[0]));
				return new EvitaRequest(
					Query.query(
						collection(entityType),
						require(
							entityFetch(requirements)
						)
					),
					OffsetDateTime.now(),
					requestedClass,
					entityType
				);
			};
	}

	/**
	 * Opens a session and captures its starting schema for final analyzer dependency comparisons.
	 *
	 * @param evita owning engine
	 * @param catalog catalog version this session reads or modifies
	 * @param reflectionLookup shared lookup used by entity proxies
	 * @param terminationCallback engine cleanup invoked when this session terminates
	 * @param commitBehaviour stage at which the caller considers a commit complete
	 * @param sessionTraits session access mode and transaction ownership
	 * @param catalogConsumerControl control pinning catalog versions while they are consumed
	 */
	public EvitaSession(
		@Nonnull Evita evita,
		@Nonnull Catalog catalog,
		@Nonnull ReflectionLookup reflectionLookup,
		@Nullable EvitaSessionTerminationCallback terminationCallback,
		@Nonnull CommitBehavior commitBehaviour,
		@Nonnull SessionTraits sessionTraits,
		@Nonnull Function<String, CatalogConsumerControl> catalogConsumerControl
	) {
		this.evita = evita;
		this.catalog = catalog;
		final SealedCatalogSchema startCatalogSchema = catalog.getSchema();
		this.startCatalogSchemaVersion = startCatalogSchema.version();
		this.analyzerChecks = sessionTraits.isReadWrite() ? new SessionChecks(catalog, startCatalogSchema) : null;
		this.reflectionLookup = reflectionLookup;
		this.proxyFactory = evita.getProxyFactory();
		this.commitBehaviour = commitBehaviour;
		this.sessionTraits = sessionTraits;
		this.terminationCallback = terminationCallback;
		this.commitProgress = new CommitProgressRecord(
			(commitVersions, throwable) -> executeTerminationSteps(throwable, catalog)
		) {
			@Override
			public void completeExceptionally(@Nonnull Throwable exception) {
				// the client may react to the failure at once, so the editors must know about it first
				discardEditorWrites();
				super.completeExceptionally(exception);
			}
		};
		this.catalogConsumerControl = catalogConsumerControl;
		// when the transaction is controlled by an external client (e.g. the gRPC driver), pin the base nesting level
		// to 1 so that every individual operation runs as a nested call — a recoverable per-operation failure is then
		// reverted by the savepoint without marking the whole transaction rollback-only, and the external client
		// decides at close time whether to commit the survivors or discard the transaction (1:1 with embedded)
		if (sessionTraits.isTransactionControlledExternally()) {
			this.nestLevel = 1;
		}
		if (catalog.supportsTransaction() && sessionTraits.isReadWrite()) {
			this.editorWriteOutcome = new EditorWriteOutcome();
			this.transactionAccessor.set(createAndInitTransaction());
		} else {
			this.editorWriteOutcome = null;
		}
		catalog.getTrafficRecordingEngine()
			.createSession(this.id, catalog.getVersion(), this.created);
	}

	@Nonnull
	@Override
	public UUID getId() {
		return this.id;
	}

	@Nonnull
	@Override
	public UUID getCatalogId() {
		return this.catalog.getCatalogId();
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedCatalogSchema getCatalogSchema() {
		assertActive();
		return this.catalog.getSchema();
	}

	@Nonnull
	@Override
	public CatalogState getCatalogState() {
		assertActive();
		return this.catalog.getCatalogState();
	}

	@Override
	public long getCatalogVersion() {
		assertActive();
		return this.catalog.getVersion();
	}

	/**
	 * Returns the lock a call of this session holds while the catalog it is bound to is warming up, so that the
	 * catalog's termination cannot publish while the call is still running - see `Catalog#getWarmUpCallLock()`.
	 *
	 * @return the lock of the warming-up catalog this session is bound to, or `null` when that catalog is alive
	 */
	@Nullable
	ReentrantLock getWarmUpCallLock() {
		return this.catalog.getWarmUpCallLock();
	}

	@Override
	public boolean isActive() {
		return this.closedFuture == null || this.beingClosed.get();
	}

	/**
	 * Validates this session's final schema against its starting declarations before terminating and going live.
	 * A refusal raises the warm-up publication barrier before session termination can release the writer slot.
	 * When this go-live owns the close, it submits deactivation after termination so the registry can still resolve
	 * the warming-up catalog. When another close owns the sequence, it settles the close and deactivation is
	 * submitted immediately.
	 *
	 * @param progressObserver optional observer of the engine go-live operation
	 * @return progress of the catalog's transition and its committed versions
	 */
	@Nonnull
	@Traced
	@Override
	public Progress<CommitVersions> goLiveAndCloseWithProgress(@Nullable IntConsumer progressObserver) {
		// added read only check
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);

		if (this.catalog.getCatalogState() == CatalogState.ALIVE) {
			throw new EvitaInvalidUsageException("Catalog went live already and is currently in transactional mode!");
		} else {
			final Catalog theCatalog = this.catalog;
			isTrue(
				!theCatalog.supportsTransaction(),
				"Catalog went live already and is currently in transactional mode!"
			);
			// This session closes ITSELF before the operator's drain runs, and it must: the drain defers a forced
			// close until the running method returns, and the running method is this one, waiting on the drain -
			// a five-second stall ending in a failed go-live
			// (see MakeCatalogAliveMutationOperator, and EvitaSessionProxy's `executeWhenMethodIsNotRunning`).
			// The suspension taken below is otherwise redundant with the one the operator takes - the operator's
			// call finds this one standing, drains nothing and returns. It stays so that this session is recorded
			// as forcefully closed by the go-live (the id is added by hand, because the drain no longer sees the
			// session it would have recorded), which `Evita#wasSessionForcefullyClosedForCatalog` reports to a
			// client whose session vanished. The operator lifts this suspension on success and on failure alike.
			if (isActive()) {
				try {
					theCatalog.validateWarmUpReflectionChains();
					theCatalog.validateFinalSchema(this.analyzerChecks);
				} catch (Throwable refusal) {
					closeAfterGoLiveRefusal(theCatalog, refusal);
					throw refusal;
				}
				final boolean terminated;
				try {
					terminated = this.closingSequenceFuture.get() == null && executeTerminationSteps(null, theCatalog);
				} catch (Throwable ex) {
					closeAfterFailedGoLiveTermination(theCatalog, ex);
					throw ex;
				}
				// A lost claim means another closer, such as a registry drain, may still be running this termination:
				// refuse before `closedFuture`, the suspension or the mutation, so the catalog stays `WARMING_UP`.
				if (!terminated) {
					throw new TransactionException(
						"The session is already being closed by another caller and cannot go live."
					);
				}
				this.closedFuture = CompletableFuture.completedFuture(
					new CommitVersions(this.catalog.getVersion() + 1, this.catalog.getSchema().version())
				);
			}
			// Read before the suspension is published, and used only by the catch below. The operator's undo resumes
			// the registry it OWNS rather than whatever answers to the name later, and this path owes the same: a
			// rename or replace that hands this registry to another name shares one suspension by reference, so
			// resuming the instance always lifts it while a name-keyed lookup can miss it entirely.
			final Optional<SessionRegistry> quiescedRegistry =
				this.evita.getCatalogSessionRegistry(this.catalog.getName());
			try {
				// **Inside the `try`, and that is not tidiness.** This call publishes the suspension and only then
				// drains, so it can throw with the suspension standing - and the drain's own budget makes that
				// reachable rather than theoretical. Closing this session above frees the warm-up admission slot
				// (the rule is "no session in `activeSessions`", not "no session ever"), and until the operator
				// installs its placeholder there is nothing refusing a new one: a second warm-up session opened in
				// that window, with a method still running when the drain arrives, has its close deferred, outlasts
				// the budget and fails the drain's premise. Published outside this `try`, that throw would leak the
				// suspension for the life of the process - which is the very leak the catch below exists to close.
				this.evita.closeAllSessionsAndSuspend(this.catalog.getName(), SuspendOperation.REJECT)
				          .ifPresent(it -> it.addForcefullyClosedSession(this.id));
				return this.evita.applyMutation(
					new MakeCatalogAliveMutation(this.catalog.getName()),
					progressObserver == null ? Functions.noOpIntConsumer() : progressObserver
				);
			} catch (Throwable ex) {
				// The suspension above is published before the operator exists, so a SYNCHRONOUS rejection - the
				// drain failing its premise, the engine state lock timing out, a conflicting mutation, a wedged
				// engine - never reaches the operator's undo, and nothing else would ever lift it: the catalog is
				// still warming up and would refuse every session for the life of the process. Resume is
				// idempotent, so this also covers a failure inside the operator's own setup, whose undo has
				// already resumed.
				//
				// Synchronous escapes only, deliberately. An asynchronous failure of the returned `Progress` is the
				// operator's undo's business and must stay there - this method has already returned by then.
				quiescedRegistry.ifPresent(SessionRegistry::resumeOperations);
				throw ex;
			}
		}
	}

	/**
	 * Identifies the failure saved by a refused go-live for subsequent closes of this session.
	 *
	 * @param failure the exception the synchronous close produced
	 * @return whether the close is reporting the go-live failure
	 */
	boolean isGoLiveCloseFailure(@Nonnull CompletionException failure) {
		final GoLiveCloseFailure storedFailure = this.goLiveCloseFailure;
		return storedFailure != null &&
			(storedFailure.cause() == failure || storedFailure.cause() == failure.getCause());
	}

	/**
	 * @return whether the calling thread is cleaning up or settling this session after a refused go-live
	 */
	boolean isGoLiveCloseOwner() {
		final Thread caller = Thread.currentThread();
		return this.goLiveCloseOwner == caller || (this.streamCloseOwner == caller && this.goLiveCloseFailure != null);
	}

	/**
	 * On the thread closing this session's returned streams after a refused go-live, joins the already-failed progress
	 * that go-live recorded for reentrant closes instead of waiting for the close that very thread is running.
	 * Otherwise it behaves as {@link EvitaSessionContract#closeWhen(CommitBehavior)}. Asynchronous closes need no such
	 * special case, because they return progress without waiting on it.
	 *
	 * @param commitBehavior the milestone to await
	 * @return the versions reached at that milestone on successful close
	 * @throws CompletionException when the awaited milestone fails, which the progress a refused go-live recorded
	 *                             always does
	 */
	@Nonnull
	@Override
	public CommitVersions closeWhen(@Nonnull CommitBehavior commitBehavior) {
		final GoLiveCloseFailure refusal = this.goLiveCloseFailure;
		if (refusal != null && this.streamCloseOwner == Thread.currentThread()) {
			return refusal.progress().on(commitBehavior).toCompletableFuture().join();
		}
		return EvitaInternalSessionContract.super.closeWhen(commitBehavior);
	}

	/**
	 * A returned stream's close handler running on the closing thread must not wait for its own close.
	 * A refused go-live already supplies failed progress, so that handler can observe the refusal immediately.
	 * Other threads wait for the requested commit milestone as usual.
	 */
	@Override
	public void close() {
		if (this.streamCloseOwner != Thread.currentThread() || this.goLiveCloseFailure != null) {
			EvitaInternalSessionContract.super.close();
		}
	}

	@Nonnull
	@Override
	public CompletionStage<CommitVersions> closeNow(@Nonnull CommitBehavior commitBehaviour) {
		return closeInternal(commitBehaviour).on(commitBehaviour);
	}

	@Nonnull
	@Override
	public CommitProgress closeNowWithProgress() {
		return closeInternal(this.commitBehaviour);
	}

	@Override
	public void closeAfterUpdate(@Nonnull CommitBehavior commitBehavior) {
		closeInternal(commitBehavior, false);
	}

	/**
	 * Records the warm-up updater's exception before the proxy can run a drain's deferred close. During warm-up the
	 * failure is always remembered, but it takes precedence in shared progress at once only when publication is
	 * already barred when the updater throws; a refused go-live that the close's stream cleanup discovers later selects
	 * it as well. A barrier that a deferred close raises through its own warm-up validation leaves the validation
	 * refusal in shared progress - see
	 * {@link EvitaInternalSessionContract#closeNowAfterFailure(CommitBehavior, Throwable)}.
	 *
	 * @param failure the exception the updater is about to rethrow
	 */
	public void recordWarmUpUpdaterFailure(@Nonnull Throwable failure) {
		if (this.catalog.getCatalogState() == CatalogState.WARMING_UP) {
			this.warmUpUpdaterFailure = failure;
			if (!this.catalog.isPublishable()) {
				this.logicFailure = failure;
			}
		}
	}

	/**
	 * Closes an update's session and returns progress for reporting the updater's failure to its caller.
	 *
	 * @param commitBehavior the milestone at which the session counts as closed
	 * @param failure the updater's exception as reported by the session call
	 * @return the close progress, or separate progress failed with `failure` when a refused go-live has already ended
	 * the close progress with a failure other than the updater's
	 */
	@Nonnull
	@Override
	public CommitProgress closeNowAfterFailure(@Nonnull CommitBehavior commitBehavior, @Nonnull Throwable failure) {
		final CommitProgress refusedClose = getRefusedGoLiveCloseProgress();
		if (refusedClose != null) {
			if (this.commitProgress.isDone()) {
				final Throwable settledFailure =
					this.commitProgress.onChangesVisible().toCompletableFuture().exceptionNow();
				// A deferred close may already carry the original exception from before proxy translation.
				if (settledFailure != failure && settledFailure != this.logicFailure) {
					return failedCloseProgress(failure);
				}
			}
			return refusedClose;
		}
		if (this.catalog.getCatalogState() == CatalogState.WARMING_UP) {
			// Failing the progress here would run the termination, and free the warm-up slot, while the close below
			// still flushes the logic's earlier changes - and a next session admitted then writes into storage that
			// flush publishes. So the close completes the progress with the failure itself, once its flush is done.
			// Recorded before the close starts, so that a close already under way ends with it too: a drain's
			// deferred close runs as soon as the failed call has unwound.
			this.logicFailure = failure;
		} else {
			this.commitProgress.completeExceptionally(failure);
		}
		return closeInternal(commitBehavior);
	}

	@Nonnull
	@Override
	public ChangeCapturePublisher<ChangeCatalogCapture> registerChangeCatalogCapture(@Nonnull ChangeCatalogCaptureRequest request) {
		return this.catalog.registerChangeCatalogCapture(request);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public EntitySchemaBuilder defineEntitySchema(@Nonnull String entityType) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> this.catalog.getCollectionForEntity(entityType)
				.orElseGet(() -> {
					updateCatalogSchema(new CreateEntitySchemaMutation(entityType));
					return this.catalog.getCollectionForEntityOrThrowException(entityType);
				})
				.getSchema()
				.openForWrite()
		);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedEntitySchema defineEntitySchemaFromModelClass(@Nonnull Class<?> modelClass) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final ClassSchemaAnalyzer classSchemaAnalyzer = new ClassSchemaAnalyzer(modelClass, this.reflectionLookup);
			final AnalysisResult analysisResult = classSchemaAnalyzer.analyze(this);
			updateCatalogSchema(analysisResult.mutations());
			return getEntitySchemaOrThrowException(analysisResult.entityType());
		});
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedEntitySchema defineEntitySchemaFromModelClass(@Nonnull Class<?> modelClass, @Nonnull SchemaPostProcessor postProcessor) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final ClassSchemaAnalyzer classSchemaAnalyzer = new ClassSchemaAnalyzer(modelClass, this.reflectionLookup, postProcessor);
			final AnalysisResult analysisResult = classSchemaAnalyzer.analyze(this);
			if (postProcessor instanceof SchemaPostProcessorCapturingResult capturingResult) {
				capturingResult.captureResult(analysisResult.mutations());
			}
			updateCatalogSchema(analysisResult.mutations());
			return getEntitySchemaOrThrowException(analysisResult.entityType());
		});
	}

	@Interruptible
	@Traced
	@Override
	@Nonnull
	public Optional<SealedEntitySchema> getEntitySchema(@Nonnull String entityType) {
		assertActive();
		final Optional<EntityCollectionContract> collection = this.catalog.getCollectionForEntity(entityType);
		return collection.map(EntityCollectionContract::getSchema);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public Optional<SealedEntitySchema> getEntitySchema(@Nonnull Class<?> modelClass) throws EntityClassInvalidException {
		return getEntitySchema(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass))
		);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedEntitySchema getEntitySchemaOrThrowException(@Nonnull String entityType) {
		assertActive();
		return this.catalog.getCollectionForEntityOrThrowException(entityType).getSchema();
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedEntitySchema getEntitySchemaOrThrowException(@Nonnull Class<?> modelClass) throws CollectionNotFoundException, EntityClassInvalidException {
		return getEntitySchemaOrThrowException(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass))
		);
	}

	@Interruptible
	@Traced
	@Override
	@Nonnull
	public Set<String> getAllEntityTypes() {
		return this.catalog.getEntityTypes();
	}

	@RepresentsQuery
	@Nonnull
	@Override
	public <S extends Serializable> Optional<S> queryOne(@Nonnull Query query, @Nonnull Class<S> expectedType) throws UnexpectedResultException, UnexpectedResultCountException, InstanceTerminatedException {
		return queryOne(
			new EvitaRequest(
				query.normalizeQuery(),
				OffsetDateTime.now(),
				expectedType,
				extractEntityTypeFromClass(expectedType, this.reflectionLookup).orElse(null)
			)
		);
	}

	@Interruptible
	@RepresentsQuery
	@Nonnull
	@Override
	public <S extends Serializable> List<S> queryList(@Nonnull Query query, @Nonnull Class<S> expectedType)
		throws UnexpectedResultException, InstanceTerminatedException {
		return query(query, expectedType).getRecordData();
	}

	@Interruptible
	@RepresentsQuery
	@Nonnull
	@Override
	public <S extends Serializable, T extends EvitaResponse<S>> T query(@Nonnull Query query, @Nonnull Class<S> expectedType) throws UnexpectedResultException, InstanceTerminatedException {
		final EvitaRequest request = new EvitaRequest(
			query.normalizeQuery(),
			OffsetDateTime.now(),
			expectedType,
			extractEntityTypeFromClass(expectedType, this.reflectionLookup).orElse(null)
		);

		return query(request);
	}

	@Interruptible
	@Traced
	@RepresentsQuery
	@Nonnull
	@Override
	public Optional<SealedEntity> getEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return getEntity(entityType, primaryKey, LIVE_SCOPE_ONLY, require);
	}

	@Interruptible
	@Traced
	@RepresentsQuery
	@Nonnull
	@Override
	public Optional<SealedEntity> getEntity(@Nonnull String entityType, int primaryKey, @Nonnull Scope[] scopes, EntityContentRequire... require) {
		return getEntityInternal(
			entityType,
			SealedEntity.class,
			Function.identity(),
			ServerEntityDecorator.class::cast,
			primaryKey,
			scopes,
			require
		);
	}

	@Interruptible
	@Traced
	@RepresentsQuery
	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> getEntity(@Nonnull Class<T> expectedType, int primaryKey, @Nonnull Scope[] scopes, EntityContentRequire... require) {
		final String entityType = extractEntityTypeFromClass(expectedType, this.reflectionLookup)
			.orElseThrow(() -> new CollectionNotFoundException(expectedType));
		return getEntityInternal(
			entityType,
			expectedType,
			sealedEntity -> this.createEntityProxy(expectedType, sealedEntity),
			entity -> {
				final EntityContract theEntity = (
					entity instanceof SealedEntityProxy sealedEntityProxy ?
						sealedEntityProxy.entity() : (entity instanceof EntityContract ec ? ec : null)
				);
				return theEntity instanceof ServerEntityDecorator sed ? sed : null;
			},
			primaryKey,
			scopes,
			require
		);
	}

	@Interruptible
	@Traced
	@RepresentsQuery
	@Nonnull
	@Override
	public <T extends Serializable> T enrichEntity(@Nonnull T partiallyLoadedEntity, EntityContentRequire... require) {
		assertActive();

		final String entityType = getEntityTypeFromEntity(partiallyLoadedEntity, this.reflectionLookup);
		final EntityEnrichEvent enrichEvent = new EntityEnrichEvent(getCatalogName(), entityType);
		final EntityCollectionContract entityCollection = this.catalog.getCollectionForEntityOrThrowException(entityType);
		final BiFunction<Set<Locale>, Class<?>, EvitaRequest> evitaRequestFactory = createEvitaRequestFactoryPropagatingOriginalLocale(entityType, require);
		if (partiallyLoadedEntity instanceof SealedEntityProxy sealedEntityProxy) {
			final EntityContract innerEntity = sealedEntityProxy.entity();
			final ServerEntityDecorator enrichedEntity = (ServerEntityDecorator) entityCollection.enrichEntity(
				innerEntity,
				evitaRequestFactory.apply(
					innerEntity.getLocales(),
					sealedEntityProxy.getProxyClass()
				),
				this
			);

			// emit the event
			enrichEvent.finish(
				enrichedEntity::getIoFetchCount,
				enrichedEntity::getIoFetchedBytes
			).commit();

			//noinspection unchecked
			return (T) this.createEntityProxy(
				sealedEntityProxy.getProxyClass(),
				enrichedEntity
			);
		} else if (partiallyLoadedEntity instanceof EntityDecorator entityDecorator) {
			final ServerEntityDecorator enrichedEntity = (ServerEntityDecorator) entityCollection.enrichEntity(
				entityDecorator,
				evitaRequestFactory.apply(
					entityDecorator.getLocales(),
					partiallyLoadedEntity.getClass()
				),
				this
			);
			// emit the event
			enrichEvent.finish(
				enrichedEntity::getIoFetchCount,
				enrichedEntity::getIoFetchedBytes
			).commit();

			//noinspection unchecked
			return (T) enrichedEntity;
		} else {
			throw new EvitaInvalidUsageException("Expected entity decorator in the input.");
		}
	}

	@Interruptible
	@Traced
	@RepresentsQuery
	@Nonnull
	@Override
	public <T extends Serializable> T enrichOrLimitEntity(@Nonnull T partiallyLoadedEntity, EntityContentRequire... require) {
		assertActive();
		final String entityType = getEntityTypeFromEntity(partiallyLoadedEntity, this.reflectionLookup);
		final EntityEnrichEvent enrichEvent = new EntityEnrichEvent(getCatalogName(), entityType);

		final EntityCollectionContract entityCollection = this.catalog.getCollectionForEntity(entityType)
			.orElseThrow(() -> new CollectionNotFoundException(entityType));
		final BiFunction<Set<Locale>, Class<?>, EvitaRequest> evitaRequestFactory = createEvitaRequestFactoryPropagatingOriginalLocale(entityType, require);
		if (partiallyLoadedEntity instanceof SealedEntityProxy sealedEntityProxy) {
			final EvitaRequest evitaRequest = evitaRequestFactory.apply(
				sealedEntityProxy.entity().getLocales(),
				sealedEntityProxy.getProxyClass()
			);
			final ServerEntityDecorator enrichedEntity = (ServerEntityDecorator) entityCollection.limitEntity(
				entityCollection.enrichEntity(
					sealedEntityProxy.entity(),
					evitaRequest,
					this
				),
				evitaRequest, this
			);

			// emit the event
			enrichEvent.finish(
				enrichedEntity::getIoFetchCount,
				enrichedEntity::getIoFetchedBytes
			).commit();

			//noinspection unchecked
			return (T) this.createEntityProxy(
				sealedEntityProxy.getProxyClass(),
				enrichedEntity
			);
		} else if (partiallyLoadedEntity instanceof EntityDecorator entityDecorator) {
			final EvitaRequest evitaRequest = evitaRequestFactory.apply(
				entityDecorator.getLocales(),
				partiallyLoadedEntity.getClass()
			);
			final ServerEntityDecorator enrichedEntity = (ServerEntityDecorator) entityCollection.limitEntity(
				entityCollection.enrichEntity(entityDecorator, evitaRequest, this),
				evitaRequest, this
			);

			// emit the event
			enrichEvent.finish(
				enrichedEntity::getIoFetchCount,
				enrichedEntity::getIoFetchedBytes
			).commit();

			//noinspection unchecked
			return (T) enrichedEntity;
		} else {
			throw new EvitaInvalidUsageException("Expected entity decorator in the input.");
		}
	}

	@Interruptible
	@Traced
	@Override
	public int updateCatalogSchema(@Nonnull LocalCatalogSchemaMutation... schemaMutation) throws SchemaAlteringException {
		assertActive();
		if (ArrayUtils.isEmpty(schemaMutation)) {
			return 0;
		}

		return executeInTransactionIfPossible(
			session ->
				unwrapCompletionException(
					() -> updateSchemaInternal(session.getId(), schemaMutation).version()
				)
		);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedCatalogSchema updateAndFetchCatalogSchema(@Nonnull LocalCatalogSchemaMutation... schemaMutation) throws SchemaAlteringException {
		assertActive();
		if (ArrayUtils.isEmpty(schemaMutation)) {
			return getCatalogSchema();
		}
		return executeInTransactionIfPossible(
			session ->
				unwrapCompletionException(
					() -> updateSchemaInternal(session.getId(), schemaMutation)
				)
		);
	}

	@Interruptible
	@Traced
	@Override
	public int updateEntitySchema(@Nonnull ModifyEntitySchemaMutation schemaMutation) throws SchemaAlteringException {
		return updateAndFetchEntitySchema(schemaMutation).version();
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public SealedEntitySchema updateAndFetchEntitySchema(@Nonnull ModifyEntitySchemaMutation schemaMutation) throws SchemaAlteringException {
		assertActive();
		return executeInTransactionIfPossible(
			session ->
				unwrapCompletionException(
					() -> {
						updateSchemaInternal(session.getId(), schemaMutation);
						return this.catalog.getEntitySchema(schemaMutation.getName())
							.orElseThrow(() -> new CollectionNotFoundException(schemaMutation.getName()));
					}
				)
		);
	}

	@Interruptible
	@Traced
	@Override
	public boolean deleteCollection(@Nonnull String entityType) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				if (this.catalog.getCollectionForEntity(entityType).isPresent()) {
					updateSchemaInternal(
						session.getId(),
						new RemoveEntitySchemaMutation(entityType)
					);
					return true;
				} else {
					return false;
				}
			}
		);
	}

	@Interruptible
	@Traced
	@Override
	public boolean deleteCollection(@Nonnull Class<?> modelClass) throws EntityClassInvalidException {
		return deleteCollection(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass))
		);
	}

	@Interruptible
	@Traced
	@Override
	public boolean renameCollection(@Nonnull String entityType, @Nonnull String newName) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				if (this.catalog.getCollectionForEntity(entityType).isPresent()) {
					updateSchemaInternal(
						session.getId(),
						new ModifyEntitySchemaNameMutation(entityType, newName, false)
					);
					return true;
				} else {
					return false;
				}
			}
		);
	}

	@Interruptible
	@Traced
	@Override
	public boolean replaceCollection(@Nonnull String entityTypeToBeReplaced, @Nonnull String entityTypeToBeReplacedWith) {
		assertActive();
		return executeInTransactionIfPossible(
			session -> {
				if (this.catalog.getCollectionForEntity(entityTypeToBeReplacedWith).isPresent()) {
					updateSchemaInternal(
						session.getId(),
						new ModifyEntitySchemaNameMutation(
							entityTypeToBeReplacedWith,
							entityTypeToBeReplaced,
							this.catalog.getCollectionForEntity(entityTypeToBeReplaced).isPresent()
						)
					);
					return true;
				} else {
					return false;
				}
			}
		);
	}

	@Interruptible
	@Traced
	@RepresentsQuery
	@Override
	public int getEntityCollectionSize(@Nonnull String entityType) {
		assertActive();
		return this.catalog.getCollectionForEntityOrThrowException(entityType).size();
	}

	@Nonnull
	@Override
	public EntityBuilder createNewEntity(@Nonnull String entityType) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getOrCreateCollectionForEntity(session, entityType);
			return collection.createNewEntity();
		});
	}

	@Nonnull
	@Override
	public <S extends Serializable> S createNewEntity(@Nonnull Class<S> expectedType) {
		return this.proxyFactory.createEntityProxy(
			expectedType,
			createNewEntity(
				extractEntityTypeFromClass(expectedType, this.reflectionLookup)
					.orElseThrow(() -> new CollectionNotFoundException(expectedType))
			),
			getEntitySchemaIndex()
		);
	}

	@Nonnull
	@Override
	public EntityBuilder createNewEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getOrCreateCollectionForEntity(session, entityType);
			return collection.createNewEntity(primaryKey);
		});
	}

	@Nonnull
	@Override
	public <S extends Serializable> S createNewEntity(@Nonnull Class<S> expectedType, int primaryKey) {
		return this.proxyFactory.createEntityProxy(
			expectedType,
			createNewEntity(
				extractEntityTypeFromClass(expectedType, this.reflectionLookup)
					.orElseThrow(() -> new CollectionNotFoundException(expectedType)),
				primaryKey
			),
			getEntitySchemaIndex()
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public <S extends Serializable> EntityReferenceContract upsertEntity(@Nonnull S customEntity) {
		if (customEntity instanceof SealedEntityProxy sealedEntityProxy) {
			return sealedEntityProxy.getEntityBuilderWithCallback(Propagation.SHALLOW)
				.map(entityBuilderWithCallback -> {
					final EntityReferenceContract entityReference = upsertEntity(entityBuilderWithCallback.builder());
					entityBuilderWithCallback.entityUpserted(entityReference, this.editorWriteOutcome);
					return entityReference;
				})
				.orElseGet(() -> {
					// no modification occurred, we can return the reference to the original entity
					// the `toInstance` method should be cost-free in this case, as no modifications occurred
					final EntityContract entity = sealedEntityProxy.entity();
					return new EntityReference(entity.getType(), entity.getPrimaryKeyOrThrowException());
				});
		} else if (customEntity instanceof InstanceEditor<?> ie) {
			return ie.toMutation()
				.map(this::upsertEntity)
				.orElseGet(() -> {
					// no modification occurred, we can return the reference to the original entity
					// the `toInstance` method should be cost-free in this case, as no modifications occurred
					final Serializable instance = ie.toInstance();
					if (instance instanceof EntityContract ec) {
						return new EntityReference(ec.getType(), ec.getPrimaryKeyOrThrowException());
					} else if (instance instanceof SealedEntityProxy sep) {
						final EntityContract entity = sep.entity();
						return new EntityReference(entity.getType(), entity.getPrimaryKeyOrThrowException());
					} else if (instance instanceof SealedEntityReferenceProxy serp) {
						final EntityClassifier entityClassifier = serp.getEntityClassifier();
						return new EntityReference(entityClassifier.getType(), entityClassifier.getPrimaryKeyOrThrowException());
					} else {
						throw new GenericEvitaInternalError(
							"InstanceEditor returned instance of type `" + instance.getClass() + "` which is not supported!",
							"Unsupported instance type!"
						);
					}
				});
		} else {
			throw new EvitaInvalidUsageException(
				"Method `upsertEntity` expects an instance of InstanceEditor, " +
					"yet the provided instance is of type `" + customEntity.getClass() + "` doesn't implement it!",
				"Invalid usage of method `upsertEntity`!"
			);
		}
	}

	/**
	 * Tells the custom contract editors stored by this session that their changes are lost.
	 */
	private void discardEditorWrites() {
		if (this.editorWriteOutcome != null) {
			this.editorWriteOutcome.discard();
		}
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public <S extends Serializable> List<EntityReferenceContract> upsertEntityDeeply(@Nonnull S customEntity) {
		if (customEntity instanceof SealedEntityReferenceProxy sealedEntityReferenceProxy) {
			return Stream.concat(
					// we need first to store the referenced entities (deep wise)
					sealedEntityReferenceProxy.getReferencedEntityBuildersWithCallback(Propagation.DEEP)
						.map(entityBuilderWithCallback -> {
							final EntityReferenceContract entityReference = upsertEntity(entityBuilderWithCallback.builder());
							entityBuilderWithCallback.entityUpserted(entityReference, this.editorWriteOutcome);
							return entityReference;
						}),
					// The group upsert can initialize the reference builder and set the group on it.
					Stream.of(sealedEntityReferenceProxy)
						.flatMap(proxy -> proxy.getReferenceBuilderForUpsert().stream())
						.map(it -> {
								final EntityClassifier entityClassifier = sealedEntityReferenceProxy.getEntityClassifier();
								final EntityUpsertMutation entityUpsertMutation = new EntityUpsertMutation(
									entityClassifier.getType(),
									entityClassifier.getPrimaryKey(),
									EntityExistence.MUST_EXIST,
									it.buildChangeSet().collect(Collectors.toList())
								);
								final EntityReferenceContract entityReference = this.upsertEntity(entityUpsertMutation);
								sealedEntityReferenceProxy.notifyBuilderUpserted(
									entityReference, this.editorWriteOutcome
								);
								return entityReference;
							}
						)
				)
				.toList();
		} else if (customEntity instanceof SealedEntityProxy sealedEntityProxy) {
			return Stream.concat(
					// we need first to store the referenced entities (deep wise)
					sealedEntityProxy.getReferencedEntityBuildersWithCallback(Propagation.DEEP),
					// Collect the owner after the descendants link themselves, so group changes reach its mutation.
					Stream.of(sealedEntityProxy)
						.flatMap(proxy -> proxy.getEntityBuilderWithCallback(Propagation.DEEP).stream())
				)
				.map(entityBuilderWithCallback -> {
					final EntityReferenceContract entityReference = upsertEntity(entityBuilderWithCallback.builder());
					entityBuilderWithCallback.entityUpserted(entityReference, this.editorWriteOutcome);
					return entityReference;
				})
				.toList();
		} else if (customEntity instanceof InstanceEditor<?> ie) {
			return ie.toMutation()
				.map(this::upsertEntity)
				.map(List::of)
				.orElse(Collections.emptyList());
		} else {
			throw new EvitaInvalidUsageException(
				"Method `upsertEntity` expects an instance of InstanceEditor, " +
					"yet the provided instance is of type `" + customEntity.getClass() + "` doesn't implement it!",
				"Invalid usage of method `upsertEntity`!"
			);
		}
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public EntityReferenceContract upsertEntity(@Nonnull EntityMutation entityMutation) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getOrCreateCollectionForEntity(session, entityMutation.getEntityType());
			// and return result
			return collection.upsertEntity(session, entityMutation);
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public SealedEntity upsertAndFetchEntity(@Nonnull EntityBuilder entityBuilder, EntityContentRequire... require) {
		return entityBuilder.toMutation()
			.map(it -> upsertAndFetchEntity(it, require))
			.orElseGet(
				() -> getEntity(entityBuilder.getType(), Objects.requireNonNull(entityBuilder.getPrimaryKey()), require)
					.orElseThrow(() -> new EvitaInvalidUsageException("Entity `" + entityBuilder.getType() + "` with id `" + entityBuilder.getPrimaryKey() + "` doesn't exist!"))
			);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public SealedEntity upsertAndFetchEntity(@Nonnull EntityMutation entityMutation, EntityContentRequire... require) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getOrCreateCollectionForEntity(session, entityMutation.getEntityType());
			return collection.upsertAndFetchEntity(
				this, entityMutation,
				new EvitaRequest(
					Query.query(
						collection(entityMutation.getEntityType()),
						filterBy(
							createQueryForFetchAfterUpsert(entityMutation, require)
						),
						require(
							entityFetch(require)
						)
					),
					OffsetDateTime.now(),
					SealedEntity.class,
					null
				)
			);
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public boolean deleteEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			// there is nothing to delete without a collection, so it must not be created either
			return this.catalog.getCollectionForEntity(entityType)
				.map(collection -> collection.deleteEntity(this, primaryKey))
				.orElse(false);
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public boolean deleteEntity(@Nonnull Class<?> modelClass, int primaryKey) throws EntityClassInvalidException {
		return deleteEntity(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			primaryKey
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public Optional<SealedEntity> deleteEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return deleteEntityInternal(entityType, SealedEntity.class, primaryKey, require);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> deleteEntity(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EntityClassInvalidException {
		return deleteEntityInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, primaryKey, require
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public int deleteEntityAndItsHierarchy(@Nonnull String entityType, int primaryKey) {
		return deleteEntityAndItsHierarchyInternal(
			entityType, SealedEntity.class, primaryKey
		).deletedEntities();
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public DeletedHierarchy<SealedEntity> deleteEntityAndItsHierarchy(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return deleteEntityAndItsHierarchyInternal(entityType, SealedEntity.class, primaryKey, require);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public <T extends Serializable> DeletedHierarchy<T> deleteEntityAndItsHierarchy(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EvitaInvalidUsageException {
		return deleteEntityAndItsHierarchyInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, primaryKey, require
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public int deleteEntities(@Nonnull Query query) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EvitaResponse<EntityReference> response = query(query, EntityReference.class);
			final List<EntityReference> recordData = response.getRecordData();
			int deletedCount = 0;
			for (EntityReference entityToRemove : recordData) {
				deletedCount += deleteEntity(entityToRemove.getType(), entityToRemove.getPrimaryKey()) ? 1 : 0;
			}
			return deletedCount;
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@RepresentsQuery
	@Nonnull
	@Override
	public SealedEntity[] deleteSealedEntitiesAndReturnBodies(@Nonnull Query query) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EvitaResponse<SealedEntity> response = query(query, SealedEntity.class);
			final List<SealedEntity> recordData = response.getRecordData();
			final SealedEntity[] deletedEntities = new SealedEntity[recordData.size()];
			int index = 0;
			for (SealedEntity entityToRemove : recordData) {
				if (deleteEntity(entityToRemove.getType(), entityToRemove.getPrimaryKeyOrThrowException())) {
					deletedEntities[index++] = entityToRemove;
				}
			}
			return index == deletedEntities.length ?
				deletedEntities : Arrays.copyOf(deletedEntities, index);
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public boolean archiveEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			// there is nothing to archive without a collection, so it must not be created either
			return this.catalog.getCollectionForEntity(entityType)
				.map(collection -> collection.archiveEntity(this, primaryKey))
				.orElse(false);
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public boolean archiveEntity(@Nonnull Class<?> modelClass, int primaryKey) throws EntityClassInvalidException {
		return archiveEntity(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			primaryKey
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public Optional<SealedEntity> archiveEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return archiveEntityInternal(entityType, SealedEntity.class, primaryKey, require);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> archiveEntity(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EntityClassInvalidException {
		return archiveEntityInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, primaryKey, require
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public boolean restoreEntity(@Nonnull String entityType, int primaryKey) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			// there is nothing to restore without a collection, so it must not be created either
			return this.catalog.getCollectionForEntity(entityType)
				.map(collection -> collection.restoreEntity(this, primaryKey))
				.orElse(false);
		});
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public boolean restoreEntity(@Nonnull Class<?> modelClass, int primaryKey) throws EntityClassInvalidException {
		return restoreEntity(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			primaryKey
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public Optional<SealedEntity> restoreEntity(@Nonnull String entityType, int primaryKey, EntityContentRequire... require) {
		return restoreEntityInternal(entityType, SealedEntity.class, primaryKey, require);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Nonnull
	@Override
	public <T extends Serializable> Optional<T> restoreEntity(@Nonnull Class<T> modelClass, int primaryKey, EntityContentRequire... require) throws EntityClassInvalidException {
		return restoreEntityInternal(
			extractEntityTypeFromClass(modelClass, this.reflectionLookup)
				.orElseThrow(() -> new CollectionNotFoundException(modelClass)),
			modelClass, primaryKey, require
		);
	}

	@Interruptible
	@Traced
	@RepresentsMutation
	@Override
	public void applyMutation(@Nonnull EntityMutation mutation) throws InvalidMutationException {
		assertActive();
		executeInTransactionIfPossible(session -> {
			this.catalog.applyMutation(this, mutation);
			return null;
		});
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getFirstCatalogVersionAfter(@Nullable OffsetDateTime moment) throws TemporalDataNotAvailableException {
		assertActive();
		return this.catalog.getFirstCatalogVersionAfter(moment);
	}

	@Nonnull
	@Override
	public MaterializedVersionBlock getLastCatalogVersionBefore(
		@Nullable OffsetDateTime moment
	) throws TemporalDataNotAvailableException {
		assertActive();
		return this.catalog.getLastCatalogVersionBefore(moment);
	}

	@Nonnull
	@Override
	public List<WriteAheadLogVersionDescriptor> getCatalogVersionDescriptors(long... catalogVersion) {
		return this.catalog.getCatalogVersionDescriptors(catalogVersion);
	}

	@Nonnull
	@Override
	public LongSupplier createLiveCatalogVersionSupplier() {
		return this.catalog.createLiveVersionSupplier();
	}

	@Nonnull
	@Override
	public Stream<ChangeCatalogCapture> getMutationsHistoryForward(@Nonnull ChangeCatalogCaptureRequest criteria) {
		assertActive();
		// only the identity is checked - a forward `sinceVersion` past the newest version is documented to yield
		// an empty stream, unlike a subscription, which refuses it
		assertSameCatalogIncarnation(criteria);
		final MutationPredicate mutationPredicate = MutationPredicateFactory.createChangeCatalogCapturePredicate(
			criteria, this.catalog.getCatalogId()
		);
		final long sinceVersion = criteria.sinceVersion() != null ?
			criteria.sinceVersion() : this.catalog.getFirstCatalogVersionAfter(null).startVersion();
		return registerStreamAndReturnCloseableStream(
			this.catalog
				// `sinceVersion` came straight off the client's request, so a version that is not in the log
				// (rotated out of retention, never existed, not reached yet) is the caller's mistake and must
				// not be reported as catalog damage or counted against the engine's internal-error metric.
				// CLIENT deliberately covers the WHOLE read, not just the start bound, even though the ceiling
				// below is the engine's own version: splitting the two so that damage found on the way to the
				// ceiling reports as corruption was considered and declined, because it re-opens the door this
				// line of work exists to shut - a client-initiated request that can raise an operator alarm.
				// The cost is accepted and known: genuine damage met on this path is under-counted.
				.getCommittedLiveMutationStream(sinceVersion, this.catalog.getVersion(), VersionSource.CLIENT)
				.flatMap(it -> it.toChangeCatalogCapture(mutationPredicate, criteria.content()))
		);
	}

	@Nonnull
	@Override
	public Stream<ChangeCatalogCapture> getMutationsHistoryReversed(@Nonnull ChangeCatalogCaptureRequest criteria) {
		assertActive();
		assertSameCatalogIncarnation(criteria);
		final MutationPredicate mutationPredicate =
			MutationPredicateFactory.createReversedChangeCatalogCapturePredicate(criteria, this.catalog.getCatalogId());
		return registerStreamAndReturnCloseableStream(
			this.catalog
				.getReversedCommittedMutationStream(criteria.sinceVersion())
				.flatMap(it -> it.toChangeCatalogCapture(mutationPredicate, criteria.content()))
		);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public Task<?, FileForFetch> backupCatalog(
		@Nullable OffsetDateTime pastMoment,
		@Nullable Long catalogVersion,
		boolean includingWAL
	) throws TemporalDataNotAvailableException {
		// added read only check
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);
		final CatalogContract theCatalog = this.catalog;
		final CatalogConsumerControl ccControl = this.catalogConsumerControl.apply(theCatalog.getName());
		return theCatalog.backup(
			pastMoment, catalogVersion, includingWAL,
			// a backup holds a version against reclamation, but it is not a session at that version - registering it
			// as one makes it a phantom read-write consumer of the oldest retained version for the whole copy
			ccControl::pinCatalogVersion
		);
	}

	@Interruptible
	@Traced
	@Nonnull
	@Override
	public Task<?, FileForFetch> fullBackupCatalog() {
		// added read only check
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);
		final CatalogContract theCatalog = this.catalog;
		final CatalogConsumerControl ccControl = this.catalogConsumerControl.apply(theCatalog.getName());
		return theCatalog.fullBackup(
			// a backup holds a version against reclamation, but it is not a session at that version - registering it
			// as one makes it a phantom read-write consumer of the oldest retained version for the whole copy
			ccControl::pinCatalogVersion
		);
	}

	@Nonnull
	@Override
	public Optional<UUID> getOpenedTransactionId() {
		return ofNullable(this.transactionAccessor.get())
			.filter(it -> !it.isClosed())
			.map(Transaction::getTransactionId);
	}

	@Override
	public boolean isRollbackOnly() {
		return ofNullable(this.transactionAccessor.get())
			.map(Transaction::isRollbackOnly)
			.orElse(false);
	}

	@Override
	public void setRollbackOnly() {
		getOpenedTransaction()
			.ifPresentOrElse(
				Transaction::setRollbackOnly,
				() -> {
					throw new UnexpectedTransactionStateException("No transaction has been opened!");
				}
			);
	}

	@Override
	public boolean isReadOnly() {
		return !this.sessionTraits.isReadWrite();
	}

	@Nonnull
	@Override
	public CommitBehavior getCommitBehavior() {
		return this.commitBehaviour;
	}

	@Override
	public boolean isDryRun() {
		return this.sessionTraits.isDryRun();
	}

	@Override
	public long getInactivityDurationInSeconds() {
		return (System.currentTimeMillis() - this.lastCall) / 1000;
	}

	@Nonnull
	@Override
	public Stream<TrafficRecording> getRecordings(@Nonnull TrafficRecordingCaptureRequest request) throws TemporalDataNotAvailableException {
		assertActive();
		return registerStreamAndReturnCloseableStream(
			this.catalog.getTrafficRecordingEngine().getRecordings(request)
		);
	}

	@Nonnull
	@Override
	public Stream<TrafficRecording> getRecordingsReversed(@Nonnull TrafficRecordingCaptureRequest request) throws TemporalDataNotAvailableException, IndexNotReady {
		assertActive();
		return registerStreamAndReturnCloseableStream(
			this.catalog.getTrafficRecordingEngine().getRecordingsReversed(request)
		);
	}

	@Interruptible
	@RepresentsQuery
	@Nonnull
	@Override
	public <S extends Serializable> Optional<S> queryOne(@Nonnull EvitaRequest evitaRequest)
		throws UnexpectedResultException, UnexpectedResultCountException, InstanceTerminatedException {

		assertActive();
		final String entityType = evitaRequest.getEntityType();
		final EvitaResponse<S> response;
		if (entityType == null) {
			response = this.catalog.getEntities(evitaRequest, this);
		} else {
			final EntityCollectionContract entityCollection = this.catalog.getCollectionForEntityOrThrowException(entityType);
			response = entityCollection.getEntities(evitaRequest, this);
		}

		final List<S> recordData = response.getRecordData();
		// and return result
		if (recordData.isEmpty()) {
			return empty();
		} else if (recordData.size() > 1) {
			throw new UnexpectedResultCountException(recordData.size());
		} else {
			return of(recordData.getFirst());
		}
	}

	@Interruptible
	@RepresentsQuery
	@Nonnull
	@Override
	public <S extends Serializable> List<S> queryList(@Nonnull EvitaRequest evitaRequest) throws UnexpectedResultException, InstanceTerminatedException {
		final EvitaResponse<Serializable> response = query(evitaRequest);
		// and return result
		//noinspection unchecked
		return (List<S>) response.getRecordData();
	}

	@Interruptible
	@RepresentsQuery
	@Nonnull
	@Override
	public <S extends Serializable, T extends EvitaResponse<S>> T query(@Nonnull EvitaRequest evitaRequest) throws UnexpectedResultException, InstanceTerminatedException {
		assertActive();
		final String entityType = evitaRequest.getEntityType();
		final T response;
		final CatalogContract theCatalog = this.catalog;
		if (entityType == null) {
			response = theCatalog.getEntities(evitaRequest, this);
		} else {
			final EntityCollectionContract entityCollection = theCatalog.getCollectionForEntityOrThrowException(entityType);
			response = entityCollection.getEntities(evitaRequest, this);
		}
		// and return result
		return response;
	}

	@Interruptible
	@Traced
	@Override
	public <T> T execute(@Nonnull Function<EvitaSessionContract, T> logic) {
		return executeInTransactionIfPossible(logic);
	}

	@Interruptible
	@Traced
	@Override
	public void execute(@Nonnull Consumer<EvitaSessionContract> logic) {
		executeInTransactionIfPossible(
			evitaSessionContract -> {
				logic.accept(evitaSessionContract);
				return null;
			}
		);
	}

	@Override
	public boolean methodIsRunning() {
		// method invocation should be handled on session proxy level
		throw new UnsupportedOperationException("This method is not supported in this session!");
	}

	@Override
	public boolean isInactiveAndIdle(long allowedInactivityInSeconds) {
		// method invocation should be handled on session proxy level
		throw new UnsupportedOperationException("This method is not supported in this session!");
	}

	@Override
	public void executeWhenMethodIsNotRunning(@Nonnull Runnable lambda) {
		// method invocation should be handled on session proxy level
		throw new UnsupportedOperationException("This method is not supported in this session!");
	}

	@Nonnull
	public CommitProgressRecord getCommitProgress() {
		return this.commitProgress;
	}

	@Nonnull
	@Override
	public UUID recordSourceQuery(
		@Nonnull String sourceQuery,
		@Nonnull String queryType,
		@Nullable String finishedWithError
	) {
		final TrafficRecordingEngine trafficRecorder = this.catalog.getTrafficRecordingEngine();
		final UUID sourceQueryId = UUIDUtil.randomUUID();
		trafficRecorder.setupSourceQuery(this.id, sourceQueryId, sourceQuery, queryType, finishedWithError);
		return sourceQueryId;
	}

	@Override
	public void finalizeSourceQuery(@Nonnull UUID sourceQueryId, @Nullable String finishedWithError) {
		final TrafficRecordingEngine trafficRecorder = this.catalog.getTrafficRecordingEngine();
		trafficRecorder.closeSourceQuery(this.id, sourceQueryId, finishedWithError);
	}

	@Nonnull
	@Override
	public Collection<String> getLabelsNamesOrderedByCardinality(@Nullable String nameStartingWith, int limit) {
		final TrafficRecordingEngine trafficRecorder = this.catalog.getTrafficRecordingEngine();
		return trafficRecorder.getLabelsNamesOrderedByCardinality(nameStartingWith, limit);
	}

	@Nonnull
	@Override
	public Collection<String> getLabelValuesOrderedByCardinality(@Nonnull String labelName, @Nullable String valueStartingWith, int limit) {
		final TrafficRecordingEngine trafficRecorder = this.catalog.getTrafficRecordingEngine();
		return trafficRecorder.getLabelValuesOrderedByCardinality(labelName, valueStartingWith, limit);
	}

	@Nonnull
	@Override
	public ServerTask<TrafficRecordingSettings, FileForFetch> startRecording(
		int samplingRate,
		boolean exportFile,
		@Nullable Duration recordingDuration,
		@Nullable Long recordingSizeLimitInBytes,
		long chunkFileSizeInBytes
	) throws SingletonTaskAlreadyRunningException {
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);

		final Collection<TrafficRecorderTask> existingTaskStatus = this.evita.management().getTaskStatuses(TrafficRecorderTask.class);
		final TrafficRecorderTask runningTask = existingTaskStatus.stream().filter(it -> !it.getFutureResult().isDone()).findFirst().orElse(null);
		if (runningTask != null) {
			throw new SingletonTaskAlreadyRunningException(runningTask.getStatus().taskName());
		} else {
			final Scheduler scheduler = this.evita.getServiceExecutor();
			final ServerTask<TrafficRecordingSettings, FileForFetch> trafficRecorderTask = new TrafficRecorderTask(
				getCatalogName(), samplingRate, exportFile, recordingDuration, recordingSizeLimitInBytes,
				chunkFileSizeInBytes,
				this.catalog.getTrafficRecordingEngine(),
				this.evita.management().exportService(),
				scheduler
			);
			scheduler.submit(trafficRecorderTask);
			return trafficRecorderTask;
		}
	}

	@Nonnull
	@Override
	public TaskStatus<TrafficRecordingSettings, FileForFetch> stopRecording(@Nonnull UUID taskId) {
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);

		final Collection<TrafficRecorderTask> existingTaskStatus = this.evita.management().getTaskStatuses(TrafficRecorderTask.class);
		final TrafficRecorderTask runningTask = existingTaskStatus.stream().filter(it -> !it.getFutureResult().isDone()).findFirst().orElse(null);
		if (runningTask != null) {
			runningTask.stop();
			return runningTask.getStatus();
		} else {
			throw new EvitaInvalidUsageException(
				"Traffic recording is not running.",
				"Traffic recording is not running. You have to start it first."
			);
		}
	}

	@Nonnull
	@Override
	public ServerTask<TrafficRecordingExportSettings, FileForFetch> exportTrafficRecording(
		long chunkFileSizeInBytes
	) {
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);

		final Scheduler scheduler = this.evita.getServiceExecutor();
		final ServerTask<TrafficRecordingExportSettings, FileForFetch> trafficRecordingExportTask = new TrafficRecordingExportTask(
			getCatalogName(), chunkFileSizeInBytes,
			this.catalog.getTrafficRecordingEngine(),
			this.evita.management().exportService()
		);
		scheduler.submit(trafficRecordingExportTask);
		return trafficRecordingExportTask;
	}

	/**
	 * Returns a transaction wrapped in optional. If no transaction is bound to the session, an empty optional is returned.
	 *
	 * @return an Optional containing the transaction, if it exists; otherwise, an empty Optional.
	 */
	@Nonnull
	public Optional<Transaction> getTransaction() {
		return ofNullable(this.transactionAccessor.get());
	}

	/**
	 * Returns an opened transaction wrapped in optional. If no transaction is opened, an empty optional is returned.
	 *
	 * @return an Optional containing the opened transaction, if it exists and is not closed; otherwise, an empty Optional.
	 */
	@Nonnull
	public Optional<Transaction> getOpenedTransaction() {
		return ofNullable(this.transactionAccessor.get())
			.filter(it -> !it.isClosed());
	}

	@Override
	public String toString() {
		return (isReadOnly() ?
			"Read-only session: " :
			(getOpenedTransactionId().map(txId -> "Read-write session (tx `" + txId + "` opened): ").orElse("Read-write session: ")))
			+ this.id + (isActive() ? "" : " (terminated)");
	}

	/**
	 * Delegates call to internal {@link ProxyFactory#createEntityProxy(Class, EntityContract, Map)}.
	 *
	 * @param contract     contract of the entity to be created
	 * @param sealedEntity sealed entity to be used as a source of data
	 * @param <S>          type of the entity
	 * @return new instance of the entity proxy
	 */
	@Nonnull
	public <S> S createEntityProxy(@Nonnull Class<S> contract, @Nonnull SealedEntity sealedEntity) {
		return this.proxyFactory.createEntityProxy(contract, sealedEntity, getEntitySchemaIndex());
	}

	/**
	 * Returns traits the session was created with.
	 *
	 * @return session traits
	 */
	@Nonnull
	public SessionTraits getSessionTraits() {
		return this.sessionTraits;
	}

	/**
	 * Determines if the current execution is at the root level.
	 *
	 * @return {@code true} if the execution is at the root level, {@code false} otherwise.
	 */
	boolean isRootLevelExecution() {
		return this.nestLevel == 1;
	}

	/**
	 * Increases the session execution nest level by one.
	 *
	 * @return the incremented nest level
	 */
	int increaseNestLevel() {
		return this.nestLevel++;
	}

	/**
	 * Decreases the session execution nest level by one.
	 *
	 * @return The updated nest level.
	 */
	int decreaseNestLevel() {
		return this.nestLevel--;
	}

	/**
	 * Safely closes internal resources, commits or rolls back transactions, and handles
	 * termination callbacks. Ensures that the closing operation is executed only once
	 * and performs cleanup, validation, and transaction operations if applicable.
	 *
	 * Returned streams the session can still reach are closed first, before any flush or commit. A stream whose close
	 * fails is logged and skipped, so it neither leaves the other streams open nor stops the session from closing.
	 *
	 * A repeated call - the owner closing twice, or the session drain forcing a close on a session whose own close is
	 * still running - returns the progress of the close already under way and never completes it ahead of that close.
	 *
	 * Once this call has claimed the closing sequence, it publishes the close - assigns {@link #closedFuture}, then
	 * completes {@link #closingSequenceFuture} - also when the warm-up flush, its dispatch or the transaction cleanup
	 * fails, so that no repeated or concurrent close waits forever. Publishing does not swallow the failure.
	 *
	 * @param commitBehavior determines in which commit stage the session should be considered as closed
	 * @return A {@code CommitProgress} instance, representing the progress and
	 * completion status of the closure operation. It encapsulates version
	 * information and any issues that might occur during the process.
	 */
	@Nonnull
	private CommitProgress closeInternal(@Nonnull CommitBehavior commitBehavior) {
		return closeInternal(commitBehavior, true);
	}

	/**
	 * Sets up a close and settles its progress when cleanup and any publication work finish.
	 *
	 * @param commitBehavior the milestone at which the session counts as closed
	 * @param throwGoLiveRefusal whether a go-live refused during stream cleanup also throws synchronously
	 * @return the progress for the close
	 */
	@Nonnull
	private CommitProgress closeInternal(@Nonnull CommitBehavior commitBehavior, boolean throwGoLiveRefusal) {
		final CommitProgress refusedClose = getRefusedGoLiveCloseProgress();
		if (refusedClose != null) {
			return refusedClose;
		}
		if (this.closedFuture == null && this.closingSequenceFuture.get() == null) {
			if (this.closingSequenceFuture.compareAndSet(null, new CompletableFuture<>())) {
				closeReturnedStreams();
				final GoLiveCloseFailure refusedGoLive = this.goLiveCloseFailure;
				if (refusedGoLive != null) {
					// A stream close attempted go-live and the catalog refused publication. Settle the shared
					// progress with the updater's failure when present, and report the refusal on a direct close.
					this.goLiveCloseOwner = Thread.currentThread();
					try {
						this.commitProgress.setTerminationStage(commitBehavior);
						publishClosingSequence(commitBehavior);
						failWarmUpClose(refusedGoLive.cause());
					} finally {
						this.goLiveCloseOwner = null;
					}
					if (!throwGoLiveRefusal || this.logicFailure != null) {
						return this.commitProgress;
					}
					throw switch (refusedGoLive.cause()) {
						case Error error -> throw error;
						case RuntimeException exception -> exception;
						default -> new CompletionException(refusedGoLive.cause());
					};
				}
				// flush changes if we're not in transactional mode
				final Transaction transaction = this.transactionAccessor.get();
				this.commitProgress.setTerminationStage(commitBehavior);
				if (isDryRun()) {
					discardEditorWrites();
				}

				if (this.catalog.getCatalogState() == CatalogState.WARMING_UP) {
					if (transaction != null) {
						final GenericEvitaInternalError failure = new GenericEvitaInternalError(
							"In warming-up mode no transaction is expected to be opened!"
						);
						failWarmUpClose(failure);
						publishClosingSequence(commitBehavior);
						throw failure;
					}
					final ProgressingFuture<Void> flushFuture;
					try {
						try {
							// the schema is validated BEFORE anything is written, unlike in the transactional branch
							// below where the enclosing transaction can still be marked rollback-only after the fact.
							// A warm-up flush has no such undo: it persists the schema exactly as it stands, and
							// a reopened catalog is past the version gate in validateCatalogSchema and so never
							// revalidates - so validating after the flush would report a refusal about a schema that
							// is already on disk and from then on permanent
							validateWarmUpCatalogSchema(this.catalog);
						} catch (Throwable ex) {
							// keeping THIS session from writing is not enough. The exchange stays in the
							// running catalog - EntityCollection#updateSchema has already swapped it into
							// every collection the change reached - so every later publisher would write
							// it: the shutdown flush in Catalog#terminateInternally, and any subsequent
							// session close, a read-only one included, since this branch is taken for
							// every session regardless of its traits. Warm-up has no undo spanning those
							// collections, so the barrier is raised instead: it refuses every publication
							// route at once and hands the catalog over for deactivation, after which
							// activating it again loads the last published state - whose schema validates,
							// because it was published by a session that closed successfully.
							//
							// Caught as any exception rather than as SchemaAlteringException alone. validate()
							// refuses in two vocabularies: a rule it evaluates throws the schema-altering kind,
							// while a getter it reaches on a schema it cannot resolve simply refuses to answer -
							// ReflectedReferenceSchema#isIndexedInScope throwing
							// "the reflected reference is not available" is the demonstrated case, and it is what
							// Catalog#isWarmUpSchemaValid had to widen its own catch for. Whether a schema can still be
							// in that shape HERE, at the close, was not demonstrated: every attempt to build one
							// met a schema-altering refusal first. The wide catch is kept anyway, because the two
							// outcomes are not symmetric - a bare refusal that slipped past a narrow catch would
							// publish exactly the state this guard exists to stop, while the cost of catching one
							// that did not need catching is a deactivation of a catalog whose schema was already
							// exchanged and whose operation already failed, which is the answer this design gives
							// everywhere else.
							//
							// The same asymmetry decides an exception outside the family - an engine defect the
							// walk uncovers. It is not a refusal, but it leaves the schema unvalidated, and the
							// shutdown flush would publish it all the same; the barrier refuses that publication,
							// while the exception still propagates and surfaces the defect
							this.catalog.markUnpublishableDueToInvalidSchema(ex);
							throw ex;
						}
						// building the warm-up flush future pops the trapped changes SYNCHRONOUSLY
						// (Catalog.flush -> EntityCollection.createFlushFuture -> popTrappedChanges); a throw
						// here (e.g. a corrupted index serialized at close) must complete the close future
						// EXCEPTIONALLY instead of escaping and leaving `commitProgress` / `closingSequenceFuture`
						// pending forever, which would hang SessionRegistry.closeAllActiveSessionsAndSuspend and
						// Evita.close()
						flushFuture = this.catalog.flush();
					} catch (Throwable ex) {
						failWarmUpClose(ex);
						publishClosingSequence(commitBehavior);
						return this.commitProgress;
					}
					// register the completion callback BEFORE dispatching to the executor — otherwise a
					// synchronous RejectedExecutionException (e.g. during evitaDB shutdown) would escape
					// without the callback ever being attached, leaving `commitProgress` pending forever
					flushFuture.whenComplete(
							(__, throwable) -> {
								if (throwable == null) {
									try {
										completeWarmUpClose(
											new CommitVersions(
												this.catalog.getVersion(),
												this.catalog.getSchema().version()
											)
										);
									} catch (Throwable ex) {
										// catch Throwable, not just Exception — anything escaping
										// this callback would land on the returned CompletionStage
										// (which we discard), silently leaving commitProgress
										// pending forever. Route every escape, including Errors,
										// to completeExceptionally so waiters are unblocked
										failWarmUpClose(ex);
									}
								} else {
									failWarmUpClose(throwable);
								}
							}
						);
					try {
						flushFuture.execute(this.evita.getTransactionExecutor());
					} catch (Throwable ex) {
						// ProgressingFuture#execute dispatches nested collection flushes one at a time.
						// A later rejection can leave an earlier flush running. The failure handler raises
						// the publication barrier so writes by any running nested flush are never published,
						// and counts this flush out. Fail the close progress to release its waiters.
						flushFuture.completeExceptionally(ex);
						failWarmUpClose(ex);
						publishClosingSequence(commitBehavior);
						throw ex;
					}
				} else {
					if (transaction != null) {
						// close transaction at the end of this block
						try (transaction) {
							if (!transaction.isRollbackOnly()) {
								validateCatalogSchema(this.catalog);
							}
						} catch (Exception ex) {
							this.commitProgress.completeExceptionally(ex);
						} catch (Error error) {
							// TransactionWalFinalizer#commit closes resources before Catalog#commitWal, and
							// closeRegisteredCloseables catches only Exception. TransactionManager#commit runs
							// nothing after SubmissionPublisher#offer. If offer throws an Error, the task can
							// never be consumed. If rollback already settled the progress, its outcome is preserved.
							this.commitProgress.completeExceptionally(error);
							publishClosingSequence(commitBehavior);
							throw error;
						}
					} else {
						// immediately complete future
						this.commitProgress.complete(
							new CommitVersions(
								this.catalog.getVersion(),
								this.catalog.getSchema().version()
							)
						);
					}
				}
				publishClosingSequence(commitBehavior);
			} else {
				// wait until the closed future is finally created
				this.closingSequenceFuture.get().join();
				return this.commitProgress;
			}
		} else if (
			this.closedFuture != null && this.closingSequenceFuture.get() == null && !this.commitProgress.isDone()
		) {
			// Reached only after `goLiveAndCloseWithProgress`, which terminates the session and assigns an already
			// completed closed future without ever starting a closing sequence - so the progress is completed here,
			// with that future's value. A close that DID start a closing sequence is still under way, and its flush
			// or commit completes the progress itself: a repeated close returns that same progress and waits for it.
			// Completing it early instead would report the session closed and run its termination callback while the
			// flush is still in flight - and the session drain reads the registry that callback empties as proof that
			// nobody writes to the catalog any more, so a go-live would then publish beside the running flush.
			completeWarmUpClose(this.closedFuture.toCompletableFuture().getNow(null));
		}
		return this.commitProgress;
	}

	/**
	 * Returns shared progress for a refused go-live. A reentrant close on the settlement thread receives
	 * already-failed progress while shared milestones are still pending, so it can observe the refusal during
	 * cleanup or the selected failure during milestone notification. Once a refusal is recorded, every other thread,
	 * and the settlement thread once the shared progress is done, receives the session's shared progress.
	 *
	 * @return progress to return directly, or null to follow the normal close path
	 * @throws GenericEvitaInternalError when the calling thread settles a refused go-live that has no recorded failure
	 */
	@Nullable
	private CommitProgress getRefusedGoLiveCloseProgress() {
		final GoLiveCloseFailure settled = this.goLiveCloseFailure;
		final boolean settling = this.goLiveCloseOwner == Thread.currentThread();
		if (settled != null) {
			return settling && !this.commitProgress.isDone() ? settled.progress() : this.commitProgress;
		}
		if (settling) {
			throw new GenericEvitaInternalError("The refused go-live close owner has no recorded failure.");
		}
		return null;
	}

	/**
	 * Creates failed progress independent of the session's milestone notifications and termination callback.
	 *
	 * @param cause the reason the close failed
	 * @return progress with all milestones already failed with the supplied cause
	 */
	@Nonnull
	private static CommitProgress failedCloseProgress(@Nonnull Throwable cause) {
		final CommitProgressRecord failed = new CommitProgressRecord();
		failed.completeExceptionally(cause);
		return failed;
	}

	/**
	 * Publishes the selected close stage before releasing callers waiting for the closing sequence to be set up.
	 *
	 * @param commitBehavior the stage at which the session is considered closed
	 */
	private void publishClosingSequence(@Nonnull CommitBehavior commitBehavior) {
		this.closedFuture = this.commitProgress.on(commitBehavior);
		this.closingSequenceFuture.get().complete(this.closedFuture);
	}

	/**
	 * Completes the commit progress of a warm-up close that has finished, or that a go-live made unnecessary - with
	 * `commitVersions`, unless the logic this session ran has failed ({@link #logicFailure}). The progress then ends
	 * with that failure even when the close or the go-live has published: the caller is owed the failure of its own
	 * logic, never a success.
	 *
	 * @param commitVersions the versions the close leaves the catalog in
	 */
	private void completeWarmUpClose(@Nonnull CommitVersions commitVersions) {
		final Throwable failure = this.logicFailure;
		if (failure == null) {
			this.commitProgress.complete(commitVersions);
		} else {
			this.commitProgress.completeExceptionally(failure);
		}
	}

	/**
	 * Fails the commit progress of a warm-up close with `cause` - or, when the logic this session ran has failed
	 * ({@link #logicFailure}), with that failure, because the caller is owed the failure of its own logic. The close's
	 * failure is then logged rather than attached to it: the logic's exception belongs to the caller and can be an
	 * instance shared across the JVM, such as `SessionBusyException.INSTANCE`.
	 *
	 * A refused dispatch of the close's flush reaches this twice with the same `cause` - from the flush's completion
	 * callback and from the dispatch's own catch - and logs it once, because the progress is done by the second call.
	 *
	 * @param cause what failed the close
	 */
	private void failWarmUpClose(@Nonnull Throwable cause) {
		final Throwable failure = this.logicFailure;
		if (failure == null) {
			this.commitProgress.completeExceptionally(cause);
			return;
		}
		final GoLiveCloseFailure refusedGoLive = this.goLiveCloseFailure;
		if (refusedGoLive != null && refusedGoLive.cause() == cause &&
			this.goLiveCloseOwner == Thread.currentThread()) {
			// A synchronous listener can reenter close before the later milestones receive this same failure.
			this.goLiveCloseFailure = new GoLiveCloseFailure(cause, failedCloseProgress(failure));
		}
		if (failure != cause && !this.commitProgress.isDone()) {
			log.error(
				"Closing session `{}` of catalog `{}` failed after the logic it ran had failed. The caller receives " +
					"the logic's failure; this is the failure of the close.",
				this.id, this.catalog.getName(), cause
			);
		}
		this.commitProgress.completeExceptionally(failure);
	}

	/**
	 * Claims the close sequence and raises the barrier before releasing the warm-up slot. When this go-live owns
	 * the close, deactivation waits for termination so the registry can still resolve the catalog during removal.
	 * When another close owns the sequence, this call raises the barrier, records the refusal and returns, leaving the
	 * owning close to settle the progress; deactivation is submitted at once. When the updater has failed, its failure
	 * is recorded as what the owning close settles the progress with and what reentrant closes receive.
	 * The owning go-live makes the refusal available to stream handlers during teardown. It publishes the final
	 * failure after teardown, before shared progress notifies its listeners.
	 *
	 * @param theCatalog the warming-up catalog whose final schema was refused
	 * @param refusal the failure that prevented schema validation
	 */
	private void closeAfterGoLiveRefusal(@Nonnull Catalog theCatalog, @Nonnull Throwable refusal) {
		final CompletableFuture<CompletionStage<CommitVersions>> sequence = new CompletableFuture<>();
		final boolean ownsClose = this.closingSequenceFuture.compareAndSet(null, sequence);
		if (!ownsClose) {
			markInvalidGoLiveSchema(theCatalog, refusal, null);
			if (this.goLiveCloseFailure == null) {
				final Throwable updaterFailure =
					this.logicFailure == null ? this.warmUpUpdaterFailure : this.logicFailure;
				this.logicFailure = updaterFailure;
				this.goLiveCloseFailure = new GoLiveCloseFailure(
					refusal, failedCloseProgress(updaterFailure == null ? refusal : updaterFailure)
				);
			}
			return;
		}
		final CompletableFuture<Void> terminated = new CompletableFuture<>();
		markInvalidGoLiveSchema(theCatalog, refusal, terminated);
		this.goLiveCloseFailure = new GoLiveCloseFailure(refusal, failedCloseProgress(refusal));
		this.goLiveCloseOwner = Thread.currentThread();
		Throwable failure = refusal;
		try {
			closeReturnedStreams();
			executeTerminationSteps(null, theCatalog);
		} catch (Throwable terminationFailure) {
			failure = terminationFailure;
			if (terminationFailure != refusal) {
				terminationFailure.addSuppressed(refusal);
			}
			throw terminationFailure;
		} finally {
			try {
				terminated.complete(null);
				if (failure != refusal) {
					this.goLiveCloseFailure = new GoLiveCloseFailure(failure, failedCloseProgress(failure));
				}
				publishClosingSequence(this.commitBehaviour);
				this.commitProgress.completeExceptionally(failure);
			} finally {
				this.goLiveCloseOwner = null;
			}
		}
	}

	/**
	 * The refused go-live outcome available while the original stages are still notifying their listeners.
	 *
	 * @param cause final refusal or termination failure with the refusal suppressed
	 * @param progress fully failed progress for reentrant close calls
	 */
	private record GoLiveCloseFailure(@Nonnull Throwable cause, @Nonnull CommitProgress progress) {
	}

	/**
	 * Leaves this session closed after the termination {@link #goLiveAndCloseWithProgress(IntConsumer)} runs for it
	 * has thrown - which the termination callback can do after it has already taken the session out of its registry,
	 * as the one `Evita` installs does, and so freed the catalog for a next warm-up session.
	 *
	 * Closed here, so that a later close of this session completes its progress without a flush of its own -
	 * {@link #closeInternal(CommitBehavior)} flushes only for a session it finds not yet closed: a flush started then
	 * would publish beside the next session's writes, which the session admitted in the meantime may already be
	 * making. What this session wrote stays in the data store buffer for the next publication instead - and is
	 * validated here for that reason, as the session's own close would have done, because the next session's close
	 * validates only the schema changes made after that session started. Validating after the termination has freed
	 * the catalog still sees no other session's changes: the outermost proxied call of this go-live holds the
	 * catalog's warm-up call lock ({@link #getWarmUpCallLock()}) until it unwinds, so a next session's writes on any
	 * other thread wait for it. A refused schema raises the barrier, which refuses every later publication, and the
	 * refusal is attached to `failure` as suppressed. A failure to schedule the catalog's deactivation is attached to
	 * the refusal in turn: the barrier is raised before the scheduling, so that failure never replaces what the caller
	 * is owed.
	 *
	 * @param theCatalog the warming-up catalog this session is bound to
	 * @param failure    what the termination threw, which the caller rethrows
	 */
	private void closeAfterFailedGoLiveTermination(@Nonnull Catalog theCatalog, @Nonnull Throwable failure) {
		closeWithoutGoingLive(theCatalog);
		try {
			validateWarmUpCatalogSchema(theCatalog);
		} catch (Throwable refusal) {
			markInvalidGoLiveSchema(theCatalog, refusal, null);
			failure.addSuppressed(refusal);
		}
	}

	/**
	 * Records the current versions and prevents a later close from starting a flush after the failed go-live.
	 *
	 * @param theCatalog the warming-up catalog this session is bound to
	 */
	private void closeWithoutGoingLive(@Nonnull Catalog theCatalog) {
		this.closedFuture = CompletableFuture.completedFuture(
			new CommitVersions(theCatalog.getVersion(), theCatalog.getSchema().version())
		);
	}

	/**
	 * Raises the publication barrier and retains any deactivation scheduling failure alongside the schema refusal.
	 * Only the go-live that owns the close supplies its termination stage to defer the request.
	 *
	 * @param theCatalog the warming-up catalog whose final schema was refused
	 * @param refusal the failure that prevented schema validation
	 * @param deactivateAfter the stage that finishes after session termination, or null to submit deactivation now
	 */
	private static void markInvalidGoLiveSchema(
		@Nonnull Catalog theCatalog, @Nonnull Throwable refusal, @Nullable CompletionStage<?> deactivateAfter
	) {
		try {
			theCatalog.markUnpublishableDueToInvalidSchema(refusal, deactivateAfter);
		} catch (Throwable markingFailure) {
			refusal.addSuppressed(markingFailure);
		}
	}

	/**
	 * Closes every returned stream still held by the caller, logging individual failures.
	 */
	private void closeReturnedStreams() {
		this.streamCloseOwner = Thread.currentThread();
		try {
			// Closing a stream unregisters it, which iteration over the concurrent set tolerates.
			for (final WeakReference<Stream<?>> weakReference : this.returnedStreams) {
				final Stream<?> stream = weakReference.get();
				if (stream != null) {
					try {
						stream.close();
					} catch (Throwable ex) {
						// Like CommitProgressRecord#invokeTerminationSequence, log the failure and continue.
						log.error(
							"Failed to close a returned stream for session {} in catalog {}.",
							this.id, this.catalog.getName(), ex
						);
					}
				}
			}
		} finally {
			this.streamCloseOwner = null;
		}
	}

	/**
	 * Claims termination once per session. The first attempt runs the callback and owns all cleanup even if a step
	 * throws. The first failure propagates and every later one is only logged. A failure passed in by the caller counts
	 * as the first and stays the caller's to report: it may be an instance shared by all callers, so it is never thrown
	 * or modified here.
	 *
	 * @param throwable the transaction failure already owed to the caller, if any
	 * @param theCatalog the catalog whose traffic recording and schema notification belong to this session
	 * @return true if this call ran termination, false if termination is running or finished elsewhere
	 */
	private boolean executeTerminationSteps(
		@Nullable Throwable throwable,
		@Nonnull Catalog theCatalog
	) {
		if (!this.terminationStarted.compareAndSet(false, true)) {
			return false;
		}

		// then apply termination callbacks
		Throwable failure = throwable;
		String finishedWithError = null;
		try {
			isPremiseValid(
				this.beingClosed.compareAndSet(false, true),
				"Expectation failed!"
			);
			ofNullable(this.terminationCallback)
				.ifPresent(it -> it.onTermination(this));
		} catch (Throwable tcException) {
			finishedWithError = tcException.getClass().getName() + ": " + (tcException.getMessage() == null ? "no message" : tcException.getMessage());
			log.error(
				"Error occurred while executing termination callback of session `{}` of catalog `{}`!",
				this.id, theCatalog.getName(), tcException
			);
			if (failure == null) {
				final TransactionException callbackFailure =
					new TransactionException("Error occurred while executing termination callback!", tcException);
				failure = callbackFailure;
				throw callbackFailure;
			}
		} finally {
			try {
				theCatalog.getTrafficRecordingEngine().closeSession(this.id, finishedWithError);
			} catch (Throwable recorderFailure) {
				if (failure == null) {
					failure = recorderFailure;
					throw recorderFailure;
				}
				logLaterTerminationFailure("close its traffic recording", theCatalog, recorderFailure);
			} finally {
				// Only the termination claimant writes this flag.
				this.beingClosed.set(false);
				try {
					// Emitted in cleanup, so a throwing callback or recorder does not swallow the signal for a schema
					// already visible on this host. ALIVE sessions notify through the transaction commit
					// (`Evita#replaceCatalogReference`); sessions that changed no schema fall through.
					final int newSchemaVersion = theCatalog.getSchema().version();
					if (theCatalog.getCatalogState() != CatalogState.ALIVE
						&& newSchemaVersion > this.startCatalogSchemaVersion) {
						this.evita.notifyCatalogSchemaUpdated(theCatalog.getName(), newSchemaVersion);
					}
				} catch (Throwable notificationFailure) {
					if (failure == null) {
						throw notificationFailure;
					}
					logLaterTerminationFailure("notify its schema update", theCatalog, notificationFailure);
				}
			}
		}
		return true;
	}

	/**
	 * Logs a termination step failure that follows an earlier failure of the transaction or of another step.
	 */
	private void logLaterTerminationFailure(@Nonnull String step, @Nonnull Catalog theCatalog, @Nonnull Throwable ex) {
		log.error(
			"Terminating session `{}` of catalog `{}` failed to {} after an earlier failure.",
			this.id, theCatalog.getName(), step, ex
		);
	}

	/**
	 * Registers a stream and ensures its closure is tracked. When the stream is closed,
	 * it automatically unregisters itself from the tracked streams.
	 *
	 * @param stream the stream to be registered and tracked; must not be null
	 * @return the same stream passed as input with an added close behavior; never null
	 * @throws InstanceTerminatedException when the session started closing in the meantime, the stream is closed then
	 */
	@Nonnull
	private <T> Stream<T> registerStreamAndReturnCloseableStream(@Nonnull Stream<T> stream) {
		final WeakReference<Stream<?>> theStream = new WeakReference<>(stream);
		// the handler has to be attached first, a stream already closed by the closing session refuses it
		final Stream<T> registeredStream = stream.onClose(() -> this.returnedStreams.remove(theStream));
		this.returnedStreams.add(theStream);
		if (this.closingSequenceFuture.get() != null) {
			// the closing thread may have gone through the set before this stream was added
			registeredStream.close();
			throw new InstanceTerminatedException("session");
		}
		return registeredStream;
	}

	/**
	 * Supplies the authoring baseline to a warm-up DDL operation running on the engine mutation executor.
	 * @param theCatalog catalog that is about to publish
	 * @return this session's checks when it owns this catalog and can write, otherwise null
	 */
	@Nullable
	SessionChecks analyzerChecksFor(@Nonnull Catalog theCatalog) {
		return this.catalog == theCatalog ? this.analyzerChecks : null;
	}

	/**
	 * Validates the schema left by a closing warm-up session. Reflection chains are checked against the
	 * publication baseline before the final schema validation.
	 *
	 * @param theCatalog the warming-up catalog
	 * @throws SchemaAlteringException when validation refuses the schema or a new reflection chain
	 */
	private void validateWarmUpCatalogSchema(@Nonnull Catalog theCatalog) throws SchemaAlteringException {
		theCatalog.validateWarmUpReflectionChains();
		validateCatalogSchema(theCatalog);
	}

	/**
	 * Validates the final schema through {@link Catalog#validateFinalSchema(SessionChecks)} and marks an open
	 * transaction rollback-only on failure. Validation runs when the schema version increased or when a refused
	 * warm-up batch may have retained field edits after restoring the version.
	 *
	 * Whatever the validation throws marks it, not only a {@link SchemaAlteringException}. `validateFinalSchema()`
	 * refuses in two vocabularies (see the warm-up branch of {@link #closeInternal(CommitBehavior)}), and an exception
	 * outside both - an engine defect the walk uncovers - means the schema was never validated at all. The transaction
	 * commits when it closes unless it is marked, so a narrower catch would publish exactly the schema the validation
	 * could not vouch for. The exception still propagates, so the failure surfaces as before.
	 *
	 * @param theCatalog the catalog to be validated, must not be null
	 * @throws SchemaAlteringException when the schema or a touched analyzer is refused
	 */
	private void validateCatalogSchema(
		@Nonnull Catalog theCatalog
	) throws SchemaAlteringException {
		try {
			final int catalogVersion = theCatalog.getSchema().version();
			final boolean mayHaveRetainedChanges =
				this.analyzerChecks != null && this.analyzerChecks.hasFailedWarmUpSchemaBatch();
			if (catalogVersion > this.startCatalogSchemaVersion || mayHaveRetainedChanges) {
				theCatalog.validateFinalSchema(this.analyzerChecks);
			}
		} catch (Throwable ex) {
			/* if validation fails and transaction is available, mark it as rollback only */
			ofNullable(this.transactionAccessor.get())
				.ifPresent(it -> it.setRollbackOnlyWithException(ex));
			throw ex;
		}
	}

	/**
	 * Updates the schema of the catalog version this session works with by applying the provided schema mutations.
	 * Looking the catalog up by its name would return a newer version once another session has committed.
	 * If a transaction is available, the updates are performed directly. Otherwise, the mutations
	 * are applied and completed asynchronously.
	 *
	 * @param sessionId The unique identifier of the session in which this operation is performed.
	 * @param schemaMutation The array of schema mutations to be applied to the catalog schema.
	 * @return The updated sealed catalog schema.
	 */
	@Nonnull
	private SealedCatalogSchema updateSchemaInternal(
		@Nonnull UUID sessionId,
		@Nonnull LocalCatalogSchemaMutation... schemaMutation
	) {
		if (Transaction.isTransactionAvailable()) {
			return this.catalog.updateSchema(this.evita, sessionId, schemaMutation);
		} else {
			unwrapCompletionException(
				() -> this.evita.applyMutation(
						new ModifyCatalogSchemaMutation(
							this.catalog.getName(),
							sessionId,
							schemaMutation
						)
					)
					.onCompletion()
					.toCompletableFuture()
					.join()
			);
			return this.catalog.getSchema();
		}
	}

	/**
	 * Returns map with current {@link Catalog#getSchema() catalog} {@link EntitySchemaContract entity schema} instances
	 * indexed by their {@link EntitySchemaContract#getName() name}.
	 *
	 * @return map with current {@link Catalog#getSchema() catalog} {@link EntitySchemaContract entity schema} instances
	 */
	@Nonnull
	private Map<String, EntitySchemaContract> getEntitySchemaIndex() {
		return this.catalog.getEntitySchemaIndex();
	}

	/**
	 * Retrieves an entity of the specified type, decorated with potentially additional server-side logic.
	 * The method asserts that at least one scope parameter is provided and invokes a fetch operation
	 * within the context of an `EvitaRequest`.
	 *
	 * @param entityType                     the type of entity to retrieve.
	 * @param expectedType                   the class object corresponding to the expected type of the entity.
	 * @param transformer                    a function to transform the retrieved entity into the expected type.
	 * @param serverEntityDecoratorExtractor a function to extract a `ServerEntityDecorator` from the retrieved entity.
	 * @param primaryKey                     the primary key identifying the specific entity to be retrieved.
	 * @param scopes                         an array of scopes that define the context within which the entity is to be fetched.
	 * @param require                        an array of `EntityContentRequire` instructions specifying any additional entity content requirements.
	 * @return an `Optional` containing the entity if it exists, or an empty `Optional` if the entity does not exist.
	 */
	@Nonnull
	private <T extends Serializable> Optional<T> getEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		@Nonnull Function<SealedEntity, T> transformer,
		@Nonnull Function<T, ServerEntityDecorator> serverEntityDecoratorExtractor,
		int primaryKey,
		@Nonnull Scope[] scopes,
		@Nonnull EntityContentRequire... require
	) {
		assertActive();
		isTrue(scopes.length > 0, "At least one scope must be provided!");

		final EntityFetchEvent fetchEvent = new EntityFetchEvent(getCatalogName(), entityType);
		final EvitaRequest evitaRequest = new EvitaRequest(
			Query.query(
				collection(entityType),
				filterBy(
					scope(scopes)
				),
				require(
					entityFetch(require)
				)
			),
			OffsetDateTime.now(),
			expectedType,
			entityType
		);
		final EntityCollectionContract entityCollection = this.catalog.getCollectionForEntityOrThrowException(entityType);
		final Optional<T> resultEntity = entityCollection.getEntity(
			primaryKey,
			evitaRequest,
			this
		).map(transformer);

		// emit the event
		final Optional<ServerEntityDecorator> serverEntityDecorator = resultEntity
			.map(serverEntityDecoratorExtractor);

		fetchEvent.finish(
			() -> serverEntityDecorator.map(ServerEntityDecorator::getIoFetchCount).orElse(0),
			() -> serverEntityDecorator.map(ServerEntityDecorator::getIoFetchedBytes).orElse(0)
		).commit();

		return resultEntity;
	}

	/**
	 * Internal implementation for deleting the entity.
	 *
	 * @see #deleteEntity(String, int)
	 * @see #deleteEntity(Class, int)
	 */
	@Nonnull
	private <T> Optional<T> deleteEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		int primaryKey,
		EntityContentRequire... require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getCollectionForEntity(entityType).orElse(null);
			if (collection == null) {
				// there is nothing to delete, so the collection must not be created either
				return empty();
			}
			// and return result
			final Optional<SealedEntity> affectedEntity = collection.deleteEntity(
				this, new EvitaRequest(
					Query.query(
						collection(entityType),
						filterBy(entityPrimaryKeyInSet(primaryKey)),
						require(
							entityFetch(require)
						)
					),
					OffsetDateTime.now(),
					expectedType,
					extractEntityTypeFromClass(expectedType, this.reflectionLookup)
						.orElse(null)
				)
			);
			return affectedEntity.map(it -> toExpectedType(expectedType, it));
		});
	}

	/**
	 * Internal implementation for deleting the entity with hierarchy.
	 *
	 * @see #deleteEntityAndItsHierarchy(String, int, EntityContentRequire...)
	 * @see #deleteEntityAndItsHierarchy(Class, int, EntityContentRequire...)
	 */
	@Nonnull
	private <T> DeletedHierarchy<T> deleteEntityAndItsHierarchyInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		int primaryKey,
		EntityContentRequire... require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getCollectionForEntity(entityType).orElse(null);
			if (collection == null) {
				// there is nothing to delete, so the collection must not be created either
				return new DeletedHierarchy<>(0, ArrayUtils.EMPTY_INT_ARRAY, null);
			}
			isTrue(
				collection.getSchema().isWithHierarchy(),
				"Entity type " + entityType + " doesn't represent a hierarchical entity!"
			);
			final DeletedHierarchy<SealedEntity> deletedHierarchy = collection.deleteEntityAndItsHierarchy(
				new EvitaRequest(
					Query.query(
						collection(entityType),
						filterBy(entityPrimaryKeyInSet(primaryKey)),
						require(
							entityFetch(require)
						)
					),
					OffsetDateTime.now(),
					expectedType,
					extractEntityTypeFromClass(expectedType, this.reflectionLookup)
						.orElse(null)
				),
				this
			);
			// and return response
			return new DeletedHierarchy<>(
				deletedHierarchy.deletedEntities(),
				deletedHierarchy.deletedEntityPrimaryKeys(),
				ofNullable(deletedHierarchy.deletedRootEntity())
					.map(it -> toExpectedType(expectedType, it))
					.orElse(null)
			);
		});
	}

	/**
	 * Internal implementation for archiving of the entity.
	 *
	 * @see #archiveEntity(String, int)
	 * @see #archiveEntity(Class, int)
	 */
	@Nonnull
	private <T> Optional<T> archiveEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		int primaryKey,
		EntityContentRequire... require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getCollectionForEntity(entityType).orElse(null);
			if (collection == null) {
				// there is nothing to archive, so the collection must not be created either
				return empty();
			}
			final Optional<SealedEntity> affectedEntity = collection.archiveEntity(
				this, new EvitaRequest(
					Query.query(
						collection(entityType),
						filterBy(entityPrimaryKeyInSet(primaryKey)),
						require(
							entityFetch(require)
						)
					),
					OffsetDateTime.now(),
					expectedType,
					extractEntityTypeFromClass(expectedType, this.reflectionLookup)
						.orElse(null)
				)
			);
			return affectedEntity.map(it -> toExpectedType(expectedType, it));
		});
	}

	/**
	 * Internal implementation for restoring of the entity.
	 *
	 * @see #restoreEntity(String, int)
	 * @see #restoreEntity(Class, int)
	 */
	@Nonnull
	private <T> Optional<T> restoreEntityInternal(
		@Nonnull String entityType,
		@Nonnull Class<T> expectedType,
		int primaryKey,
		EntityContentRequire... require
	) {
		assertActive();
		return executeInTransactionIfPossible(session -> {
			final EntityCollectionContract collection = this.catalog.getCollectionForEntity(entityType).orElse(null);
			if (collection == null) {
				// there is nothing to restore, so the collection must not be created either
				return empty();
			}
			final Optional<SealedEntity> affectedEntity = collection.restoreEntity(
				this, new EvitaRequest(
					Query.query(
						collection(entityType),
						filterBy(entityPrimaryKeyInSet(primaryKey)),
						require(
							entityFetch(require)
						)
					),
					OffsetDateTime.now(),
					expectedType,
					extractEntityTypeFromClass(expectedType, this.reflectionLookup)
						.orElse(null)
				)
			);
			return affectedEntity.map(it -> toExpectedType(expectedType, it));
		});
	}

	/**
	 * Returns the entity in the form the caller asked for - unchanged when it already has the type, otherwise wrapped
	 * into a proxy of the custom contract.
	 *
	 * @param expectedType the type requested by the caller
	 * @param entity       the entity returned by the collection
	 * @return the entity of the requested type
	 */
	@Nonnull
	private <T> T toExpectedType(@Nonnull Class<T> expectedType, @Nonnull SealedEntity entity) {
		return expectedType.isInstance(entity) ?
			expectedType.cast(entity) : createEntityProxy(expectedType, entity);
	}

	/**
	 * Creates new transaction a wraps it into carrier object.
	 */
	@Nonnull
	private Transaction createTransaction() {
		isTrue(
			!isReadOnly(),
			ReadOnlyException::sessionReadOnly
		);
		final Transaction transaction = new Transaction(
			UUID.randomUUID(),
			new TransactionWalFinalizer(
				this.catalog,
				getId(),
				this.catalog::createIsolatedWalService,
				this.commitProgress
			),
			false
		);
		// when the session is marked as "dry run" we never commit the transaction but always roll-back
		if (this.sessionTraits.isDryRun()) {
			transaction.setRollbackOnly();
		}
		return transaction;
	}

	/**
	 * Verifies that the resume position of a history request was recorded on the catalog incarnation this session
	 * is bound to. Without it a position from a replaced catalog would read an unrelated version sequence - or,
	 * for a version the new incarnation has not reached, an empty stream - with nothing telling the caller why.
	 *
	 * @param request the history request whose position is checked
	 * @throws ChangeCaptureResumePositionInvalidException when the request expects another incarnation
	 */
	private void assertSameCatalogIncarnation(@Nonnull ChangeCatalogCaptureRequest request) {
		ResumePositionValidator.assertSameIncarnation(
			request,
			this.catalog.getCatalogId(),
			this.catalog.getVersion(),
			this.catalog::getFirstReplayableCatalogVersion
		);
	}

	/**
	 * Verifies this instance is still active.
	 */
	private void assertActive() {
		if (isActive()) {
			this.lastCall = System.currentTimeMillis();
		} else {
			throw new InstanceTerminatedException("session");
		}
	}

	/**
	 * Initializes transaction reference.
	 */
	@Nonnull
	private Transaction createAndInitTransaction() {
		if (!this.sessionTraits.isReadWrite()) {
			throw new TransactionNotSupportedException("Transaction cannot be opened in read only session!");
		}
		if (!this.catalog.supportsTransaction()) {
			throw new TransactionNotSupportedException("Catalog " + this.catalog.getName() + " doesn't support transaction yet. Call `goLiveAndClose()` method first!");
		}
		final Transaction tx = createTransaction();
		this.transactionAccessor.getAndUpdate(transaction -> {
			isPremiseValid(transaction == null, "Transaction unexpectedly found!");
			return tx;
		});
		return tx;
	}

	/**
	 * Executes passed lambda in existing transaction or throws exception.
	 *
	 * @throws UnexpectedTransactionStateException if transaction is not open
	 */
	private <T> T executeInTransactionIfPossible(@Nonnull Function<EvitaSessionContract, T> logic) {
		if (this.transactionAccessor.get() == null && this.catalog.supportsTransaction()) {
			try (final Transaction newTransaction = createTransaction()) {
				increaseNestLevel();
				this.transactionAccessor.set(newTransaction);
				return Transaction.executeInTransactionIfProvided(
					newTransaction,
					() -> logic.apply(this),
					isRootLevelExecution()
				);
			} catch (Throwable ex) {
				ofNullable(this.transactionAccessor.get())
					.ifPresent(tx -> {
						if (isRootLevelExecution()) {
							tx.setRollbackOnlyWithException(ex);
						}
					});
				throw ex;
			} finally {
				decreaseNestLevel();
				this.transactionAccessor.set(null);
			}
		} else {
			// the transaction might already exist
			try {
				increaseNestLevel();
				return Transaction.executeInTransactionIfProvided(
					this.transactionAccessor.get(),
					() -> logic.apply(this),
					isRootLevelExecution()
				);
			} catch (Throwable ex) {
				if (isRootLevelExecution()) {
					ofNullable(this.transactionAccessor.get())
						.ifPresentOrElse(
							tx -> tx.setRollbackOnlyWithException(ex),
							() -> this.commitProgress.completeExceptionally(ex)
						);
				}
				throw ex;
			} finally {
				decreaseNestLevel();
			}
		}
	}

}
