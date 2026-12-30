/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2024-2025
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


import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.TransactionException;
import io.evitadb.api.query.Query;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.index.mutation.ConsistencyCheckingLocalMutationExecutor.ImplicitMutationBehavior;
import io.evitadb.index.mutation.ConsistencyCheckingLocalMutationExecutor.ImplicitMutations;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutationExecutor;
import io.evitadb.api.requestResponse.data.mutation.reference.ComparableReferenceKey;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceMutation;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.spi.store.catalog.persistence.ReferenceDecodeCoverageContext;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceDecodeCoverage;
import io.evitadb.api.requestResponse.data.structure.predicate.ReferenceContractSerializablePredicate;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithAssignedPrimaryKeys;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.core.buffer.DataStoreReader;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.traffic.TrafficRecordingEngine.MutationApplicationRecord;
import io.evitadb.core.transaction.Transaction;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer;
import io.evitadb.core.transaction.memory.TransactionalLayerMaintainer.Savepoint;
import io.evitadb.core.transaction.memory.WarmUpSavepoint;
import io.evitadb.core.transaction.stage.mutation.ServerEntityMutation;
import io.evitadb.core.transaction.stage.mutation.ServerEntityUpsertMutation;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.mutation.ContributionVerdicts;
import io.evitadb.index.mutation.EntityIndexMutation;
import io.evitadb.index.mutation.IndexImplicitMutations;
import io.evitadb.index.mutation.IndexMutation;
import io.evitadb.index.mutation.ReevaluateExpressionMutation;
import io.evitadb.index.mutation.local.EntityIndexLocalMutationExecutor;
import io.evitadb.index.mutation.local.MissingHistogramValueBehavior;
import io.evitadb.index.mutation.local.PartitionReservations;
import io.evitadb.index.mutation.storagePart.ContainerizedLocalMutationExecutor;
import io.evitadb.index.mutation.storagePart.ForeignEntityStorageParts;
import io.evitadb.index.mutation.storagePart.InFlightEntityAccessorLookup;
import io.evitadb.spi.store.catalog.header.model.EntityCollectionHeader;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService;
import io.evitadb.spi.store.catalog.persistence.EntityCollectionPersistenceService.EntityWithFetchCount;
import io.evitadb.spi.store.catalog.persistence.StorageDescriptor;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation.computeLocalMutationsForEntityRemoval;

/**
 * LocalMutationExecutorCollector is responsible for collecting, executing,
 * and managing local mutations within a transactional context.
 *
 * It maintains a list of mutation executors and entity mutations, handling
 * different levels of operations, consistency checks, and potential rollbacks
 * or commits of mutations depending on the success or failure of operations.
 *
 * The `execute()` method processes mutations in two sequential phases:
 *
 * - **container implicit-mutation phase** — the existing `popImplicitMutations()`
 *   loop on the container executor produces local and external mutations (e.g.,
 *   reflected reference synchronization)
 * - **index-trigger phase** — `popIndexImplicitMutations()` on the index executor
 *   produces {@link EntityIndexMutation} envelopes routed to target collections via
 *   {@link EntityCollection#applyIndexMutations(EntityIndexMutation, EvitaSessionContract)};
 *   these are never written to WAL and are regenerated on replay
 *
 * The container implicit-mutation phase completes fully before the index-trigger
 * phase begins, ensuring storage state is consistent when cross-entity triggers
 * evaluate expressions. The consistency check runs between the two phases, so a
 * consistency violation rolls back before any cross-entity index write is dispatched.
 *
 * Index finalization (per-locale language handling, full entity removal and
 * the empty-index sweep) is deferred to {@link #finish()}: it runs once, over
 * all accumulated executors, after the whole (possibly nested) mutation
 * recursion has unwound, and before the storage promote — so a finalization
 * failure routes to rollback rather than leaving a half-committed index.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
@RequiredArgsConstructor
class LocalMutationExecutorCollector implements InFlightEntityAccessorLookup {
	/**
	 * The timestamp when the collector was created.
	 */
	private final OffsetDateTime created = OffsetDateTime.now();
	/**
	 * The catalog instance used to fetch collections for entities.
	 */
	private final Catalog catalog;
	/**
	 * The persistence service used to fetch full entities by their primary key.
	 */
	private final EntityCollectionPersistenceService<StorageDescriptor, EntityCollectionHeader> persistenceService;
	/**
	 * The data store reader used to fetch entity data from the I/O storage.
	 */
	private final DataStoreReader dataStoreReader;
	/**
	 * The policy chosen at the root mutation entry point and shared by all its nested mutations.
	 */
	@Nonnull private final MissingHistogramValueBehavior missingHistogramValueBehavior;
	/**
	 * The list of all involved local mutation executors.
	 */
	private final List<LocalMutationExecutor> executors = new ArrayList<>(16);
	/**
	 * The list of all entity mutations applied within this collector.
	 */
	private final List<EntityMutation> entityMutations = new ArrayList<>(16);
	/**
	 * The storage-part executors of every entity this root mutation mutates - the root entity's own and those of the
	 * implicit and reflected mutations it spawns, in any collection, since the nested invocations share this collector
	 * - keyed by the entity they mutate. It answers {@link #findInFlightAccessor}, the
	 * {@link InFlightEntityAccessorLookup} every executor of this root mutation is created with.
	 *
	 * The registry exists because no executor writes its storage parts into the data store buffer before the root
	 * mutation commits them all in {@link #finish()}, after every executor - nested ones included - has applied its
	 * changes. Until then an entity's applied state lives only in its executor, so a read of that entity issued from
	 * another entity's executor has to be served by it.
	 *
	 * An executor is registered when its mutation enters {@link #execute} and stays registered until the root mutation
	 * finishes, whatever the outcome: a failure at any level fails the root mutation as a whole (the nested invocation
	 * rethrows it into the enclosing one), so no level discards its executors on its own and the registry never holds
	 * an executor the root mutation does not. {@link #finish()} drops it after the commit or the rollback.
	 *
	 * Allocated by the first registration, i.e. once per root mutation.
	 */
	@Nullable private Map<EntityReference, ContainerizedLocalMutationExecutor> inFlightExecutors;
	/**
	 * The storage parts this root mutation has read of the entities it does not mutate, keyed by the entity - the
	 * answer of {@link #getForeignEntityStorageParts}, consulted by the storage-part executors only after
	 * {@link #findInFlightAccessor} found no executor of the entity. An entity the root mutation does not mutate cannot
	 * change while it runs, so a part read once serves every later read of it, however many executors and populations
	 * of reference partitions read it.
	 *
	 * The parts of an entity are dropped when the entity starts being mutated (see {@link #registerInFlightExecutor}) -
	 * its executor answers every read of it from then on - and all of them are dropped when the root mutation finishes,
	 * committed or rolled back. The map is not capped: it holds at most the entities the root mutation reads without
	 * mutating them.
	 *
	 * Allocated by the first read, which most root mutations never make.
	 */
	@Nullable private Map<EntityReference, ForeignEntityStorageParts> foreignStorageParts;
	/**
	 * The primary keys of the partitions without an index object this root mutation has vacated, reserved for an owner
	 * entering a partition of the same key again within it, and whether the root mutation is finishing - handed to
	 * every index executor created for it, as {@link #findInFlightAccessor} is to every storage-part executor. See
	 * {@link PartitionReservations}. {@link #finish()} drops the reservations after the commit or the rollback.
	 */
	@Getter @Nonnull private final PartitionReservations partitionReservations = new PartitionReservations();
	/**
	 * The current nesting level of the collector.
	 */
	private int level;
	/**
	 * The exception that occurred during the mutation execution process.
	 */
	private RuntimeException exception;
	/**
	 * The transactional-layer maintainer that owns the {@link #savepoint}. Captured when the savepoint is opened so
	 * that the matching commit / rollback is routed to the very same maintainer. {@code null} when no savepoint is
	 * active (warmup / WAL replay / non-atomic mutation).
	 */
	@Nullable private TransactionalLayerMaintainer savepointMaintainer;
	/**
	 * The savepoint bracketing the root entity mutation. While open, every diff layer touched by this mutation
	 * (including reflected-reference and index-trigger cross-collection writes that go through the same maintainer)
	 * has its pre-mutation state captured, so a failure surgically reverts only this entity's changes while the
	 * surrounding
	 * transaction continues. {@code null} when rollback is not atomic — i.e. there is no active transaction
	 * (warm-up, in-place index writes) or the mutation opted out (WAL replay). In those contexts there is no
	 * per-entity rollback: partial changes are intentionally left unreverted and a failed entity must be retried
	 * by rebuilding (warm-up), or the whole in-memory transaction is discarded on failure (WAL replay).
	 */
	@Nullable private Savepoint savepoint;
	/**
	 * The warm-up counterpart of {@link #savepoint}: the non-transactional savepoint bracketing the root entity
	 * mutation while the catalog is being bulk loaded. Warm-up writes go in place to the index delegates rather than to
	 * diff layers, so there is no maintainer to drive — the structures record the inverse of each mutation into this
	 * savepoint's journal instead, and it replays them on failure.
	 *
	 * {@code null} whenever a transaction is active (that path uses {@link #savepoint} exclusively) or when the
	 * mutation opted out of atomic rollback (WAL replay). The two savepoint kinds are mutually exclusive by
	 * construction: at most one of them is ever open.
	 */
	@Nullable private WarmUpSavepoint warmUpSavepoint;
	/**
	 * Per-histogram condition state captured by {@link #capturePreMutationConditionState} **before** a batch's
	 * local mutations were applied, keyed by the {@link ReevaluateExpressionMutation} it belongs to.
	 *
	 * This is the only surviving witness of the pre-mutation answer: the index-trigger phase deliberately runs
	 * after the container implicit-mutation phase, so by dispatch time every readable source already reflects the
	 * post-mutation state. Without it, `ReevaluateExpressionExecutor`'s remove-before-add cannot distinguish
	 * *"this reference contributed (value → owner)"* from *"somebody's contribution for (value, owner) exists"*,
	 * and its removal consumes a sibling reference's cardinality unit whenever two of an owner's references
	 * normalise to the same histogram bucket.
	 *
	 * Keying by the mutation works because {@link ReevaluateExpressionMutation}'s identity covers only the four
	 * core fields, so the pre-pass envelope and the dispatched one compare equal. **The target entity type has to
	 * be part of the key as well**, because it is deliberately *not* part of that identity: two owner entity types
	 * that declare a trigger on the same reference name, dependency type and scope produce two envelopes carrying
	 * mutations that compare equal, and their condition state is evaluated against different collections. Keyed by
	 * the mutation alone, the second envelope would silently inherit the first collection's answer and suppress
	 * removals it should perform, leaving stale histogram entries — the very failure this class exists to prevent.
	 *
	 * Entries are inserted with put-if-absent semantics: a collector is shared with the nested invocations spawned
	 * for external mutations, and the first capture within one root batch is the truly pre-batch one.
	 *
	 * **Lifetime is what makes put-if-absent safe.** A collector is constructed per root entity mutation (see
	 * `EntityCollection#applyMutations`) and its nested invocations — implicit and external mutations derived from
	 * that root — share it by design. Everything accumulated here therefore belongs to one root mutation, whose
	 * genuine pre-state is the *first* capture; entries are never carried into a second root mutation, so a later
	 * mutation of the same entity re-captures from scratch. Do not add a clear on the dispatch path: a nested
	 * invocation would wipe the enclosing one's captures before it dispatches.
	 *
	 * Lazily allocated — stays null for the overwhelming majority of mutations, which fire no histogram trigger.
	 */
	@Nullable private Map<ConditionStateKey, Map<String, ContributionVerdicts>> preMutationConditionState;

	/**
	 * Key of {@link #preMutationConditionState} — a captured condition answer belongs to one trigger *in one
	 * target collection*, and {@link ReevaluateExpressionMutation} alone cannot express that: its identity
	 * deliberately excludes the target entity type so that the pre-pass envelope and the dispatched one compare
	 * equal, which means two owner entity types sharing a reference name, dependency type and scope collide.
	 *
	 * @param entityType target collection the state was evaluated against
	 * @param mutation   the cross-entity re-evaluation signal the state belongs to
	 */
	private record ConditionStateKey(
		@Nonnull String entityType,
		@Nonnull ReevaluateExpressionMutation mutation
	) {
	}

	/**
	 * Evaluates the histogram conditions of every cross-entity trigger the supplied mutations are about to fire,
	 * and stores the answers in {@link #preMutationConditionState}. Reads only — nothing is written to any index.
	 *
	 * Must be called **before** `localMutations` are applied, because "the condition holds right now" is only the
	 * pre-mutation answer for as long as nothing has been applied. Trigger identities come from
	 * {@link EntityIndexLocalMutationExecutor#peekIndexImplicitMutations}, which may return a superset (it cannot
	 * know which attribute writes turn out to be no-ops); a surplus entry is simply never looked up.
	 *
	 * Cost is one condition evaluation per firing cross-entity histogram trigger. Mutations that fire none — the
	 * overwhelming majority — do not allocate at all: `evaluateHistogramConditionState` short-circuits on an empty
	 * trigger collection and no map is created.
	 *
	 * @param session            active session for query evaluation, may be null during WAL replay
	 * @param entityIndexUpdater the index executor of the entity being mutated
	 * @param localMutations     the mutations about to be applied
	 * @param entityRemoval      `true` when the batch removes the entity entirely
	 */
	private void capturePreMutationConditionState(
		@Nullable EvitaSessionContract session,
		@Nonnull EntityIndexLocalMutationExecutor entityIndexUpdater,
		@Nonnull List<? extends LocalMutation<?, ?>> localMutations,
		boolean entityRemoval
	) {
		final IndexImplicitMutations prospective = entityIndexUpdater.peekIndexImplicitMutations(
			localMutations, entityRemoval
		);
		for (final EntityIndexMutation indexMutation : prospective.indexMutations()) {
			for (final IndexMutation candidate : indexMutation.mutations()) {
				if (!(candidate instanceof ReevaluateExpressionMutation reevaluation)) {
					continue;
				}
				final ConditionStateKey key = new ConditionStateKey(indexMutation.entityType(), reevaluation);
				if (this.preMutationConditionState != null
					&& this.preMutationConditionState.containsKey(key)) {
					// an earlier capture in this batch is the true pre-mutation state — keep it
					continue;
				}
				// null means the reference declares no histogram trigger (a facet-only trigger, say) — there is
				// nothing to guard, and storing an empty map would wrongly suppress removals
				final Map<String, ContributionVerdicts> conditionState = this.catalog
					.getCollectionForEntityOrThrowException(indexMutation.entityType())
					.evaluateHistogramConditionState(reevaluation, session);
				if (conditionState != null) {
					if (this.preMutationConditionState == null) {
						this.preMutationConditionState = CollectionUtils.createHashMap(8);
					}
					this.preMutationConditionState.put(key, conditionState);
				}
			}
		}
	}

	/**
	 * Returns `entityIndexMutation` with every {@link ReevaluateExpressionMutation} in it carrying the condition
	 * state {@link #capturePreMutationConditionState} recorded for it, together with `changeCollector`, or the
	 * original envelope untouched when nothing was captured (no histogram trigger fired — the common case, and
	 * allocation-free).
	 *
	 * Every envelope dispatched at this level was emitted by the index executor paired with `changeCollector`, so
	 * `changeCollector` is the storage-part executor of the entity whose mutation emitted it; the histogram dispatch
	 * reads stored values of referenced entities through it, exactly as the owner's own upsert reads them. An envelope
	 * without captured state gets no executor: the dispatch fails loudly if it needs one, which can only mean the
	 * pre-pass missed an envelope the dispatch received.
	 *
	 * @param entityIndexMutation the envelope about to be dispatched
	 * @param changeCollector     the storage-part executor of the entity whose mutation emitted the envelope
	 * @return the envelope to dispatch
	 */
	@Nonnull
	private EntityIndexMutation attachPreMutationConditionState(
		@Nonnull EntityIndexMutation entityIndexMutation,
		@Nonnull ContainerizedLocalMutationExecutor changeCollector
	) {
		if (this.preMutationConditionState == null) {
			return entityIndexMutation;
		}
		final String entityType = entityIndexMutation.entityType();
		final IndexMutation[] mutations = entityIndexMutation.mutations();
		IndexMutation[] enriched = null;
		for (int i = 0; i < mutations.length; i++) {
			if (!(mutations[i] instanceof ReevaluateExpressionMutation reevaluation)) {
				continue;
			}
			final Map<String, ContributionVerdicts> conditionState = this.preMutationConditionState.get(
				new ConditionStateKey(entityType, reevaluation)
			);
			if (conditionState == null) {
				continue;
			}
			if (enriched == null) {
				enriched = mutations.clone();
			}
			enriched[i] = reevaluation.withPreMutationState(conditionState, changeCollector);
		}
		return enriched == null
			? entityIndexMutation
			: new EntityIndexMutation(entityIndexMutation.entityType(), enriched);
	}

	/**
	 * Reads the full contents of the entity mutated by `changeCollector` from the I/O storage, overlaid with every
	 * storage part the executor has changed so far
	 * (see {@link ContainerizedLocalMutationExecutor#getAllEntityStorageParts()}).
	 *
	 * **Every call reads afresh, and that is deliberate - do not memoize the result.** The image describes the entity
	 * as of the moment it is read, and each reader needs exactly that moment: an entity removal decomposes the entity
	 * before any of its local mutations is applied, and a scope change reindexes the entity off the state that every
	 * earlier local mutation of the same upsert left behind. An image remembered across local mutations goes stale with
	 * the first one that changes the storage parts: a second scope change in one upsert then found the entity still in
	 * the scope it started in, took a move back there for a no-op and left every index in the intermediate scope, or
	 * failed outright when it moved the entity on. Only an upsert with several scope changes reads more than once, and
	 * each such read follows a local mutation that may have changed the storage parts, so a correct cache would have to
	 * be dropped before every read it could serve.
	 *
	 * @param changeCollector the storage-part executor of the entity
	 * @return the full entity as of now, with the count of storage parts fetched to build it
	 */
	@Nonnull
	public EntityWithFetchCount getFullEntityContents(@Nonnull ContainerizedLocalMutationExecutor changeCollector) {
		final int entityPrimaryKey = changeCollector.getEntityPrimaryKey();
		final String entityType = changeCollector.getEntityType();
		final EvitaRequest evitaRequest = new EvitaRequest(
			Query.query(
				collection(entityType),
				filterBy(scope(Scope.LIVE, Scope.ARCHIVED)),
				require(entityFetchAll())
			),
			OffsetDateTime.now(),
			Entity.class,
			null
		);
		// this entity drives destructive work - entity removal decomposes into one RemoveReferenceMutation per
		// reference it reports, and a scope change reindexes off it - so it must be the entity's whole truth.
		// An `Entity` carries no marker saying how much of it was decoded, which is why the demand is stated
		// against the request here instead of being caught downstream: a silently under-read entity would leave
		// the reflected counterparts of the references nobody decoded dangling, with no guard firing anywhere.
		Assert.isPremiseValid(
			ReferenceDecodeCoverage.isComplete(
				new ReferenceContractSerializablePredicate(evitaRequest).getDecodeCoverage()
			),
			() -> new GenericEvitaInternalError(
				"Write path read of entity " + entityType + " with primary key " + entityPrimaryKey +
					" must not narrow its references!"
			)
		);
		// and bound explicitly, so a coverage left on the thread by an enclosing read cannot narrow this one
		final EntityWithFetchCount fullEntity = ReferenceDecodeCoverageContext.executeWithCoverage(
			null,
			() -> this.persistenceService.toEntity(
				this.catalog.getVersion(),
				entityPrimaryKey,
				evitaRequest,
				changeCollector.getEntitySchema(),
				this.dataStoreReader,
				changeCollector.getAllEntityStorageParts()
			)
		);
		Assert.notNull(
			fullEntity,
			() -> new InvalidMutationException(
				"There is no entity " + entityType + " with primary key " +
					entityPrimaryKey + " present! This means, that you're probably trying to update " +
					"entity that has been already removed!"
			)
		);
		return fullEntity;
	}

	/**
	 * Executes a given entity mutation within the context of the specified entity schema,
	 * optionally checking consistency and generating implicit mutations.
	 * Implicit mirrored writes have no separate WAL record. The root mutation supplies cardinality conflict
	 * keys for explicit reference inserts and for limited reflections that can be populated on entity creation.
	 *
	 * @param <T>                       the type of the requested result
	 * @param session                   the active session for query evaluation during index mutation
	 *                                  dispatch (index-trigger phase), may be null during WAL replay
	 * @param entitySchema              the schema of the entity to which the mutation applies
	 * @param entityMutation            the mutation to be applied to the entity
	 * @param checkConsistency          indicates whether consistency checks should be performed
	 * @param atomicRollback            when {@code true}, the root entity mutation is bracketed by a savepoint so that
	 *                                  a partial failure is surgically reverted while everything written before it
	 *                                  stays — the transactional diff-layer savepoint while a transaction is active,
	 *                                  the {@link WarmUpSavepoint} on the warm-up path otherwise; when {@code false}
	 *                                  (WAL replay) no savepoint is opened
	 * @param generateImplicitMutations flags indicating which implicit mutations should be generated
	 * @param changeCollector           executor to collect and apply local mutations
	 * @param entityIndexUpdater        executor to update the entity index with the mutations
	 * @param requestUpdatedEntity      the request specifying how to fetch the updated entity,
	 *                                  or null if no entity body is needed
	 * @param requestedResultType       the type of result requested by the caller
	 * @return the requested entity with fetch count or entity reference, or an empty optional for {@code Void}
	 * @throws GenericEvitaInternalError when the entity of `changeCollector` already has an executor in this root
	 *                                   mutation; raised before anything is applied
	 */
	@Nonnull
	public <T> Optional<T> execute(
		@Nullable EvitaSessionContract session,
		@Nonnull EntitySchema entitySchema,
		@Nonnull EntityMutation entityMutation,
		boolean checkConsistency,
		boolean atomicRollback,
		@Nonnull EnumSet<ImplicitMutationBehavior> generateImplicitMutations,
		@Nonnull ContainerizedLocalMutationExecutor changeCollector,
		@Nonnull EntityIndexLocalMutationExecutor entityIndexUpdater,
		@Nullable EvitaRequest requestUpdatedEntity,
		@Nonnull Class<T> requestedResultType
	) {
		registerInFlightExecutor(changeCollector);
		this.executors.add(entityIndexUpdater);
		this.executors.add(changeCollector);
		final LocalMutationExecutor[] orderedExecutors = {entityIndexUpdater, changeCollector};

		// add the mutation to the list of mutations, but only for root level mutations
		// mutations on lower levels are implicit mutations which should not be written to WAL (considered), because
		// are automatically generated when top level mutation is applied (replayed)
		final MutationApplicationRecord record;
		final boolean addToWAL;
		if (this.level == 0) {
			// A catalog that can no longer publish its state has nothing to gain from more writes, and after a failed
			// warm-up rollback its indexes cannot be trusted to receive them. Refusing here stops a bulk load at the
			// first entity after the failure instead of letting it pour in hours of work that can never be saved -
			// which is what happened while the refusal lived at the flush entry points alone
			this.catalog.assertPublishable();
			addToWAL = true;
			// root level changes are applied immediately
			changeCollector.setTrapChanges(false);
			// record mutation to the traffic recorder
			record = session == null ?
				null :
				this.catalog.getTrafficRecordingEngine().recordMutation(
					session.getId(),
					this.created,
					entityMutation
			);
			// bracket the whole (possibly nested) root mutation with a savepoint so that a partial failure
			// reverts exactly this entity's changes while everything written before it stays. Only meaningful when
			// atomic rollback is requested (not WAL replay); which kind of savepoint applies depends on the write
			// path: a transaction snapshots the diff layers through its maintainer, while warm-up writes go in place
			// to the index delegates and are reverted from the journal the structures record into.
			//
			// INVARIANT: nothing that can throw may sit between opening a savepoint and the try/finally below, which
			// is the only thing that closes it. This block therefore comes LAST in this branch - traffic recording
			// activates a tracing block and a tracing implementation is free to fail, and an exception thrown after
			// the open would escape without any finally to detach the savepoint. On the warm-up path that leaks the
			// thread-bound savepoint, and the next entity on this thread then fails its own open() as a nested one.
			// Ordering is safe because traffic recording touches no index, executor or storage state, so nothing
			// revertable happens before the bracket begins.
			if (atomicRollback) {
				final TransactionalLayerMaintainer maintainer = Transaction.getTransactionalLayerMaintainer();
				if (maintainer != null) {
					this.savepointMaintainer = maintainer;
					this.savepoint = maintainer.openSavepoint();
				} else {
					this.warmUpSavepoint = WarmUpSavepoint.open();
				}
			}
		} else {
			addToWAL = false;
			// while implicit mutations are trapped in memory and stored on next flush
			changeCollector.setTrapChanges(true);
			// The root mutation supplies any cardinality conflict keys for the mirrored write.
			record = null;
		}

		// apply mutations using applicators
		EntityWithFetchCount result = null;
		try {
			this.level++;
			// the root executor fetched the entity body in its constructor, before the bracket above opened, so that
			// read recorded nothing - a trapped body is the very instance the buffer keeps, and the executor is about
			// to mutate it in place. Done inside the try, because the bracket's invariant forbids anything throwable
			// between opening it and this block
			if (addToWAL && (this.savepoint != null || this.warmUpSavepoint != null)) {
				changeCollector.journalPartsHeldBeforeSavepoint();
			}

			final List<? extends LocalMutation<?, ?>> localMutations;
			final boolean entityRemoval;
			if (entityMutation instanceof EntityRemoveMutation) {
				// fetch the full entity body so the removal can be decomposed into the local mutations
				// that actually apply it — this is required to execute the removal, not to derive conflict
				// keys: conflict detection works by scope containment, so a plain entity-remove mutation
				// (emitting the coarse entity conflict key) already conflicts with any concurrent
				// finer-grained write to the same entity
				result = getFullEntityContents(changeCollector);
				localMutations = computeLocalMutationsForEntityRemoval(result.entity());
				entityRemoval = true;
			} else if (entityMutation instanceof EntityUpsertMutation) {
				// the local mutations execute in the order ReferenceReplacementOrder chooses, while the submitted
				// entityMutation keeps its order for the WAL, conflict keys, traffic recording and change capture
				localMutations = ReferenceReplacementOrder.order(entitySchema, entityMutation.getLocalMutations());
				entityRemoval = false;
			} else {
				throw new GenericEvitaInternalError(
					"Unsupported entity mutation type: " + entityMutation.getClass().getName()
				);
			}
			// Condition pre-pass: read the cross-entity histogram conditions while they still answer for the
			// PRE-mutation state. Must precede both `prepare()` (which inserts the entity into the global index,
			// and so can already flip a condition for a freshly created entity) and the apply loop below. See
			// #preMutationConditionState for why the dispatched executor cannot derive this for itself.
			capturePreMutationConditionState(session, entityIndexUpdater, localMutations, entityRemoval);
			final boolean changingExistingEntityScope = changeCollector.isChangingExistingEntityScope();
			if (!entityRemoval) {
				// the index executor needs the storage executor's answer before `prepare` and the first local
				// mutation, because the scope write may follow the reference edits it changes the indexing of
				if (changingExistingEntityScope) {
					entityIndexUpdater.prepareScopeChange();
				}
				entityIndexUpdater.prepare(localMutations);
			}
			if (addToWAL) {
				this.entityMutations.add(entityMutation);
			}

			applyBatch(orderedExecutors, localMutations);
			final LocalMutation<?, ?>[] implicitLocalMutations = applyImplicitMutations(
				session, changeCollector, entityIndexUpdater, orderedExecutors, localMutations,
				generateImplicitMutations, entityRemoval, checkConsistency
			);

			// the implicit batches above applied the replacement primaries in their owners' executors, so their
			// assigned keys are known now and rekey the replacement mirrors before the consistency check runs
			if (changingExistingEntityScope) {
				changeCollector.finishMirrorReplacements();
			}

			// Verify consistency BEFORE dispatching any cross-entity index trigger mutations (index-trigger phase).
			// The container consistency check is independent of the index-trigger phase; running it first means a
			// consistency violation surfaces before any cross-collection index write is dispatched, so those writes
			// never have to be unwound. Were they already dispatched they would still be reverted — like every other
			// diff layer touched while the savepoint is open, EntityCollection#applyIndexMutations writes go through
			// the same maintainer and are captured by it (see rollback()); checking first simply avoids the wasted work.
			if (checkConsistency) {
				changeCollector.verifyConsistency();
			}

			// Index-trigger phase: cross-entity index trigger mutations — runs after the container
			// implicit-mutation phase and the consistency check. Container mutations must finish first
			// so that storage state is fully consistent before cross-entity triggers read it. Index
			// mutations are never written to WAL — they are regenerated deterministically on replay.
			// The dispatch is synchronous and bounded by the number of affected entities.
			//
			// Trigger discovery runs over the root batch *and* the implicit local mutations derived from it: an
			// attribute written by `GENERATE_ATTRIBUTES` / `GENERATE_REFERENCE_ATTRIBUTES` is as capable of
			// invalidating another collection's histogram as one the caller wrote by hand. Both halves are
			// covered by a `capturePreMutationConditionState` call, so every dispatched envelope still has a
			// captured counterpart and none falls back on unrestricted histogram removal — the invariant this
			// pairing exists to hold. Widening either half alone would break it.
			final IndexImplicitMutations indexImplicit = entityIndexUpdater.popIndexImplicitMutations(
				localMutations, implicitLocalMutations
			);
			for (final EntityIndexMutation indexMutation : indexImplicit.indexMutations()) {
				// route each envelope to the target collection's thin dispatcher — bypasses
				// the full ServerEntityMutation pipeline (no storage, no WAL, no schema evolution)
				this.catalog.getCollectionForEntityOrThrowException(indexMutation.entityType())
					.applyIndexMutations(attachPreMutationConditionState(indexMutation, changeCollector), session);
			}

			// finish the record
			if (record != null) {
				record.finish();
			}

		} catch (RuntimeException ex) {
			// we need to catch all exceptions and store them in the exception field
			if (this.exception == null) {
				this.exception = ex;
			} else if (ex != this.exception) {
				this.exception.addSuppressed(ex);
			}
			// finish the record with exception
			if (record != null) {
				record.finishWithException(ex);
			}
		} finally {
			// we finalize this collector only on zero level
			if (--this.level == 0) {
				finish();
			}
		}

		if (this.exception != null) {
			throw this.exception;
		}

		if (requestedResultType.equals(EntityWithFetchCount.class)) {
			Assert.isPremiseValid(
				requestUpdatedEntity != null,
				"Requested result type is EntityWithFetchCount, but requestUpdatedEntity is null!"
			);
			//noinspection unchecked
			return Optional.of((T) (
					result == null ?
						this.persistenceService.toEntity(
							this.catalog.getVersion(),
							changeCollector.getEntityPrimaryKey(),
							requestUpdatedEntity,
							entitySchema,
							this.dataStoreReader,
							changeCollector.getEntityStorageParts()
						) :
						result
				)
			);
		} else if (EntityReferenceContract.class.isAssignableFrom(requestedResultType)) {
			//noinspection unchecked
			return Optional.of(
				(T) new EntityReferenceWithAssignedPrimaryKeys(
					entitySchema.getName(),
					changeCollector.getEntityPrimaryKey(),
					changeCollector.getAssignedPrimaryKeys()
				)
			);
		} else if (Void.class.equals(requestedResultType)) {
			return Optional.empty();
		} else {
			throw new GenericEvitaInternalError(
				"Unsupported requested result type: " + requestedResultType
			);
		}
	}

	/**
	 * Applies a batch and finishes its index and storage phases in that order.
	 *
	 * @param orderedExecutors index and storage executors in execution order
	 * @param mutations        local mutations to apply
	 */
	private static void applyBatch(
		@Nonnull LocalMutationExecutor[] orderedExecutors,
		@Nonnull List<? extends LocalMutation<?, ?>> mutations
	) {
		for (final LocalMutation<?, ?> mutation : mutations) {
			for (final LocalMutationExecutor executor : orderedExecutors) {
				executor.applyMutation(mutation);
			}
		}
		for (final LocalMutationExecutor executor : orderedExecutors) {
			executor.finishLocalMutationExecutionPhase();
		}
	}

	/**
	 * Applies derived local mutations, then visits the generated entity mutations in encounter order.
	 * Self-targeted upserts extend the current executor pair. Other targets execute before this level dispatches.
	 *
	 * A self-targeted upsert runs as a further batch on the same executors, without the reference inserts and
	 * removals the derived batch has already applied, and derives its own implicit work by recursing into this method -
	 * so the result concatenates the derived batch, each self batch and whatever each of them derived in turn. During
	 * a full entity removal self-targeted upserts are skipped, because the removal batch already drops the entity's
	 * references.
	 *
	 * @param session            the active session, or null during replay
	 * @param changeCollector    storage executor of the entity being written
	 * @param entityIndexUpdater index executor of the entity being written
	 * @param orderedExecutors   index and storage executors in execution order
	 * @param inputMutations     mutations identifying the references the current batch touched, including an insert
	 *                           the preceding derived batch fulfilled
	 * @param behaviors          implicit mutation behaviors of the current batch
	 * @param entityRemoval      whether the root decomposed a full entity removal
	 * @param checkConsistency   whether the originating mutation verifies consistency
	 * @return the additional local mutations for the single index trigger dispatch, or null if none were requested
	 */
	@Nullable
	private LocalMutation<?, ?>[] applyImplicitMutations(
		@Nullable EvitaSessionContract session,
		@Nonnull ContainerizedLocalMutationExecutor changeCollector,
		@Nonnull EntityIndexLocalMutationExecutor entityIndexUpdater,
		@Nonnull LocalMutationExecutor[] orderedExecutors,
		@Nonnull List<? extends LocalMutation<?, ?>> inputMutations,
		@Nonnull EnumSet<ImplicitMutationBehavior> behaviors,
		boolean entityRemoval,
		boolean checkConsistency
	) {
		if (behaviors.isEmpty()) {
			return null;
		}
		final ImplicitMutations implicitMutations = changeCollector.popImplicitMutations(inputMutations, behaviors);
		final LocalMutation<?, ?>[] implicitLocalMutations = implicitMutations.localMutations();
		final List<LocalMutation<?, ?>> localBatch = Arrays.asList(implicitLocalMutations);
		// Capture after the producing batch has applied so its writes are visible, and before the derived mutations
		// change the conditions they touch. A capture from an earlier batch still supplies the first pre-state.
		capturePreMutationConditionState(session, entityIndexUpdater, localBatch, entityRemoval);
		entityIndexUpdater.prepareFurtherBatch(localBatch);
		applyBatch(orderedExecutors, localBatch);

		List<LocalMutation<?, ?>> allImplicitLocalMutations = null;
		for (final EntityMutation externalMutation : implicitMutations.externalMutations()) {
			final ServerEntityMutation serverMutation = (ServerEntityMutation) externalMutation;
			if (targetsEntityOf(changeCollector, externalMutation)) {
				if (entityRemoval) {
					// The removal batch already drops this entity's references.
					continue;
				}
				Assert.isPremiseValid(
					externalMutation instanceof ServerEntityUpsertMutation,
					"An implicit mutation targeting its own entity must be an upsert."
				);
				final List<? extends LocalMutation<?, ?>> selfMutations = externalMutation.getLocalMutations();
				// the self batch executes in replacement order, while the recursive pop below still receives the
				// submitted selfMutations
				final List<? extends LocalMutation<?, ?>> selfBatch = ReferenceReplacementOrder.order(
					changeCollector.getEntitySchema(), omitAppliedSelfReferenceChanges(selfMutations, localBatch)
				);
				capturePreMutationConditionState(session, entityIndexUpdater, selfBatch, false);
				entityIndexUpdater.prepareFurtherBatch(selfBatch);
				applyBatch(orderedExecutors, selfBatch);
				// Keep the original self insert in the second pop to verify defaults on the locally inserted row.
				final LocalMutation<?, ?>[] derivedSelfMutations = applyImplicitMutations(
					session, changeCollector, entityIndexUpdater, orderedExecutors, selfMutations,
					serverMutation.getImplicitMutationsBehavior(), false, checkConsistency
				);
				// The shared executor includes the root's changes. WAL replay has already accepted the whole write.
				if (checkConsistency && serverMutation.shouldVerifyConsistency()) {
					changeCollector.verifyConsistency();
				}
				if (allImplicitLocalMutations == null) {
					allImplicitLocalMutations = new ArrayList<>(localBatch.size() + selfBatch.size());
					allImplicitLocalMutations.addAll(localBatch);
				}
				allImplicitLocalMutations.addAll(selfBatch);
				if (derivedSelfMutations != null) {
					allImplicitLocalMutations.addAll(Arrays.asList(derivedSelfMutations));
				}
			} else {
				this.catalog.getCollectionForEntityOrThrowException(externalMutation.getEntityType())
					.applyMutations(
						session,
						externalMutation,
						EntityCollection.NO_REQUESTED_SCOPES,
						serverMutation.shouldRollbackOnError(),
						checkConsistency && serverMutation.shouldVerifyConsistency(),
						null,
						serverMutation.getImplicitMutationsBehavior(),
						this,
						Void.class
					);
			}
		}
		return allImplicitLocalMutations == null ?
			implicitLocalMutations : allImplicitLocalMutations.toArray(LocalMutation[]::new);
	}

	/**
	 * Checks whether a generated entity mutation targets the entity a storage executor writes, so its work belongs on
	 * that executor rather than on a new one.
	 *
	 * @param changeCollector storage executor of the entity being written
	 * @param entityMutation  generated entity mutation, which always names its primary key
	 * @return true when the mutation targets the same entity type and primary key
	 */
	private static boolean targetsEntityOf(
		@Nonnull ContainerizedLocalMutationExecutor changeCollector,
		@Nonnull EntityMutation entityMutation
	) {
		return changeCollector.getEntityType().equals(entityMutation.getEntityType())
			&& changeCollector.getEntityPrimaryKey() == Objects.requireNonNull(entityMutation.getEntityPrimaryKey());
	}

	/**
	 * Drops self inserts and removals already applied by the local implicit batch. The operation and the persistent
	 * reference identity must both match, including for duplicate rows with the same name and target.
	 *
	 * @param selfBatch         mutations generated for the same entity
	 * @param appliedLocalBatch implicit local mutations that have already run
	 * @return the self batch with already applied reference inserts and removals omitted
	 */
	@Nonnull
	private static List<? extends LocalMutation<?, ?>> omitAppliedSelfReferenceChanges(
		@Nonnull List<? extends LocalMutation<?, ?>> selfBatch,
		@Nonnull List<LocalMutation<?, ?>> appliedLocalBatch
	) {
		Set<ComparableReferenceKey> appliedInserts = null;
		Set<ComparableReferenceKey> appliedRemovals = null;
		for (final LocalMutation<?, ?> mutation : appliedLocalBatch) {
			final ComparableReferenceKey insertKey = knownInsertKey(mutation);
			if (insertKey != null) {
				if (appliedInserts == null) {
					appliedInserts = CollectionUtils.createHashSet(appliedLocalBatch.size());
				}
				appliedInserts.add(insertKey);
			} else {
				final ComparableReferenceKey removalKey = knownRemovalKey(mutation);
				if (removalKey != null) {
					if (appliedRemovals == null) {
						appliedRemovals = CollectionUtils.createHashSet(appliedLocalBatch.size());
					}
					appliedRemovals.add(removalKey);
				}
			}
		}
		if (appliedInserts == null && appliedRemovals == null) {
			return selfBatch;
		}
		List<LocalMutation<?, ?>> filtered = null;
		for (int i = 0; i < selfBatch.size(); i++) {
			final LocalMutation<?, ?> mutation = selfBatch.get(i);
			final ComparableReferenceKey insertKey = appliedInserts == null ? null : knownInsertKey(mutation);
			final ComparableReferenceKey removalKey = appliedRemovals == null ? null : knownRemovalKey(mutation);
			final boolean alreadyApplied = (insertKey != null && appliedInserts.contains(insertKey))
				|| (removalKey != null && appliedRemovals.contains(removalKey));
			if (alreadyApplied) {
				if (filtered == null) {
					filtered = new ArrayList<>(selfBatch.size() - 1);
					filtered.addAll(selfBatch.subList(0, i));
				}
			} else if (filtered != null) {
				filtered.add(mutation);
			}
		}
		return filtered == null ? selfBatch : filtered;
	}

	/**
	 * Returns the identity of a reference insert that carries a known internal primary key. A temporary or unknown key
	 * does not identify the same row in another batch, so such an insert is never matched.
	 *
	 * @param mutation the local mutation to inspect
	 * @return the comparable key of the insert, or null when the mutation is not an insert with a known key
	 */
	@Nullable
	private static ComparableReferenceKey knownInsertKey(@Nonnull LocalMutation<?, ?> mutation) {
		if (mutation instanceof InsertReferenceMutation insert
			&& insert.getReferenceKey().isKnownInternalPrimaryKey()) {
			return insert.getComparableKey();
		}
		return null;
	}

	/**
	 * Returns the identity of a reference removal that carries a known internal primary key. A temporary or unknown
	 * key does not identify the same row in another batch, so such a removal is never matched.
	 *
	 * @param mutation the local mutation to inspect
	 * @return the comparable key of the removal, or null when the mutation is not a removal with a known key
	 */
	@Nullable
	private static ComparableReferenceKey knownRemovalKey(@Nonnull LocalMutation<?, ?> mutation) {
		if (mutation instanceof RemoveReferenceMutation removal
			&& removal.getReferenceKey().isKnownInternalPrimaryKey()) {
			return removal.getComparableKey();
		}
		return null;
	}

	/**
	 * Returns the accessor of the executor mutating the given entity within this root mutation - the
	 * {@link InFlightEntityAccessorLookup} handed to every executor created for it. See {@link #inFlightExecutors}.
	 *
	 * @param entityType       the entity collection name
	 * @param entityPrimaryKey the primary key of the entity
	 * @return the in-flight executor of the entity, or `null` when this root mutation does not mutate it or has already
	 *         finished
	 */
	@Nullable
	@Override
	public WritableEntityStorageContainerAccessor findInFlightAccessor(
		@Nonnull String entityType,
		int entityPrimaryKey
	) {
		return this.inFlightExecutors == null
			? null
			: this.inFlightExecutors.get(new EntityReference(entityType, entityPrimaryKey));
	}

	/**
	 * Returns the storage parts this root mutation has read so far of an entity it does not mutate, creating the
	 * holder empty when the entity is asked for first. See {@link #foreignStorageParts}.
	 *
	 * @param entityType       the entity collection name
	 * @param entityPrimaryKey the primary key of the entity
	 * @return the parts of the entity read so far
	 */
	@Nonnull
	@Override
	public ForeignEntityStorageParts getForeignEntityStorageParts(@Nonnull String entityType, int entityPrimaryKey) {
		if (this.foreignStorageParts == null) {
			this.foreignStorageParts = CollectionUtils.createHashMap(4);
		}
		return this.foreignStorageParts.computeIfAbsent(
			new EntityReference(entityType, entityPrimaryKey), key -> new ForeignEntityStorageParts()
		);
	}

	/**
	 * Registers the storage-part executor of a mutation entering {@link #execute} into {@link #inFlightExecutors}, and
	 * drops the storage parts of its entity read before it - the executor answers every read of the entity from now on,
	 * and the entity's parts change with it (see {@link #foreignStorageParts}).
	 *
	 * External mutations are merged per target entity and self work uses the existing executor. Registering a
	 * second executor for an entity (type and primary key) in the same root mutation is an internal error.
	 *
	 * @param executor the executor to register
	 * @throws GenericEvitaInternalError if the entity already has an executor in this root mutation
	 */
	private void registerInFlightExecutor(@Nonnull ContainerizedLocalMutationExecutor executor) {
		if (this.inFlightExecutors == null) {
			this.inFlightExecutors = CollectionUtils.createHashMap(4);
		}
		final EntityReference key = new EntityReference(executor.getEntityType(), executor.getEntityPrimaryKey());
		if (this.inFlightExecutors.putIfAbsent(key, executor) != null) {
			throw new GenericEvitaInternalError("An executor is already registered for " + key + ".");
		}
		if (this.foreignStorageParts != null) {
			this.foreignStorageParts.remove(key);
		}
	}

	/**
	 * Completes the local mutation execution process by determining whether to commit or rollback changes.
	 *
	 * Finalization happens in two steps. First, {@link LocalMutationExecutor#applyChanges()} is invoked on every
	 * accumulated executor (only when no exception has been recorded yet). This is the fallible step — it runs
	 * the index finalization (per-locale language upsert / removal, full entity removal, empty-index sweep) that
	 * used to live in the index executor's {@code commit()}. Because it runs here, before the commit / rollback
	 * decision, a failure is recorded and routes to {@link #rollback()} instead of leaving a half-committed
	 * index. It is performed once, over all executors, after the whole (possibly nested) mutation recursion has
	 * unwound, so the ordering guarantee "all cross-entity index dispatch completes before any index
	 * finalization" is preserved. Second, if still no exception is present, {@link #commit()} performs the pure
	 * promote (storage flush + WAL registration); otherwise {@link #rollback()} reverts the partially applied
	 * changes.
	 */
	private void finish() {
		try {
			// fallible finalization step — a throw here routes to rollback rather than a half-commit
			if (this.exception == null) {
				// no owner may enter a partition while the executors apply their changes
				this.partitionReservations.setFinishing(true);
				try {
					for (final LocalMutationExecutor executor : this.executors) {
						executor.applyChanges();
					}
				} catch (RuntimeException ex) {
					this.exception = ex;
				} finally {
					this.partitionReservations.setFinishing(false);
				}
			}
			if (this.exception == null) {
				commit();
			} else {
				rollback();
			}
		} finally {
			// the executors are committed or rolled back - none of them is in flight any longer, the parts read of
			// the other entities may be outdated by the commit, and the partitions vacated by the root mutation
			// nobody entered again are gone
			this.inFlightExecutors = null;
			this.foreignStorageParts = null;
			this.partitionReservations.clear();
		}
	}

	/**
	 * Reverts the partially applied changes of a failed root entity mutation so a caller that swallows the failure
	 * can keep writing in the same transaction.
	 *
	 * When a savepoint is open (the atomic, transaction-bound path) it is rolled back, structurally reverting every
	 * diff layer touched by this root mutation in one shot — the index executor's changes plus any reflected-reference
	 * and index-trigger cross-collection writes that went through the same maintainer. This is the single,
	 * authoritative rollback mechanism; the legacy hand-written per-executor undo actions have been removed.
	 *
	 * On the warm-up path the same happens through the {@link WarmUpSavepoint}: the structures wrote in place, so the
	 * inverses they journalled while it was open are replayed instead of diff layers being restored.
	 *
	 * When neither savepoint is open — WAL replay (which opts out via {@code atomicRollback == false}), or warm-up
	 * with the mechanism switched off — there is nothing to revert: replay discards the whole in-memory transaction on
	 * failure rather than recovering per-entity, and an unbracketed warm-up entity is intentionally left partially
	 * applied and must be retried by rebuilding.
	 */
	private void rollback() {
		// revert this root mutation's changes via whichever savepoint brackets it, while everything written before it
		// stays. With neither open (WAL replay / unbracketed warm-up) there is no per-entity rollback.
		rollbackOpenSavepoint();
	}

	/**
	 * Rolls back the currently open savepoint (if any) and clears the savepoint bookkeeping so it cannot dangle into
	 * later finalization. A failure of the rollback itself is non-fatal: it is attached to {@link #exception} as a
	 * suppressed cause rather than propagated, and the savepoint fields are cleared unconditionally in a
	 * {@code finally} block.
	 *
	 * The caller must have already set {@link #exception} to a non-null value, because a rollback failure is recorded
	 * against it.
	 */
	private void rollbackOpenSavepoint() {
		if (this.savepoint != null && this.savepointMaintainer != null) {
			try {
				this.savepointMaintainer.rollbackSavepoint(this.savepoint);
			} catch (RuntimeException rollbackEx) {
				this.exception.addSuppressed(rollbackEx);
			} finally {
				this.savepoint = null;
				this.savepointMaintainer = null;
			}
		}
		rollbackOpenWarmUpSavepoint();
	}

	/**
	 * Rolls back the currently open warm-up savepoint (if any), replaying the inverses the structures journalled while
	 * it was open, and clears the field in a {@code finally} block so it cannot dangle into later finalization.
	 *
	 * A failure of this rollback is treated far more seriously than its transactional counterpart, because warm-up
	 * writes went IN PLACE: there is no diff layer to throw away, so a rewind that fails leaves the live indexes
	 * half-mutated with no second chance. Worse, inverse replay stops at the first inverse that throws, so a shared
	 * structure can be left inconsistent for entities other than the one that failed.
	 *
	 * The catalog is therefore marked unpublishable before the rollback failure is attached to {@link #exception} as
	 * a suppressed cause — the original mutation failure stays the one thrown to the caller, while every later
	 * publication route and every later mutation refuses, and the catalog is handed over for deactivation. Nothing
	 * on disk is harmed: it still holds the last published state, and reloading recovers it completely.
	 *
	 * The caller must have already set {@link #exception} to a non-null value, because a rollback failure is recorded
	 * against it.
	 */
	private void rollbackOpenWarmUpSavepoint() {
		if (this.warmUpSavepoint != null) {
			try {
				this.warmUpSavepoint.rollback();
			} catch (RuntimeException rollbackEx) {
				this.catalog.markUnpublishable(rollbackEx);
				this.exception.addSuppressed(rollbackEx);
			} finally {
				this.warmUpSavepoint = null;
			}
		}
	}

	/**
	 * Finalizes the local mutations by committing them through each registered {@code LocalMutationExecutor}.
	 * This method iterates over all executors and invokes their {@code commit} method.
	 *
	 * If all executors successfully commit, the method registers the applied mutations
	 * to the transaction's write-ahead log if a transaction is active.
	 *
	 * In case any {@code RuntimeException} occurs during the commit process, the exception
	 * is caught and wrapped in a {@code TransactionException}, and the transaction is
	 * expected to be rolled back.
	 *
	 * **The storage parts written here are inside the bracket, not after it.** Both savepoints are still open while
	 * the executors commit, so the entity storage parts {@code ContainerizedLocalMutationExecutor#commit} pushes into
	 * the data store buffer are revertable like any other change made under the bracket — which matters because this
	 * loop can fail PART-WAY through an entity that writes several parts, having already written the earlier ones.
	 * The two write modes are rewound by different means and both are needed:
	 *
	 * - A TRAPPED write (implicit, nested mutations) only changes `DataStoreChanges`' in-memory cache, which its
	 *   memento rewinds — that memento is a journal POSITION rather than a copy, so the mark taken when the index
	 *   phase first touched the layer still covers everything written afterwards. Replaying the journal restores
	 *   which instance a slot holds; the CONTENT of a trapped part, which the executors mutate in place, is restored
	 *   from the pre-image journalled when the part was read inside the bracket — or, for the parts the root executor
	 *   fetched before the bracket opened, by `ContainerizedLocalMutationExecutor#journalPartsHeldBeforeSavepoint`.
	 * - A DIRECT write — what a root mutation does, since it runs with `trapChanges == false` — reaches the
	 *   persistence service, and no in-memory memento can undo that. `DataStoreChanges#putStoragePart` /
	 *   `removeStoragePart` therefore read the record's pre-image and push its absolute restore straight into the open
	 *   warm-up savepoint, at the point of each write.
	 *
	 * An executor failing part-way through this loop therefore leaves no storage part behind — which is what closes
	 * the orphan-primary-key gap this whole mechanism exists for, since that gap was precisely a body written (or not)
	 * out of step with the indexes.
	 *
	 * The one change that is deliberately NOT reverted is a failure of the savepoint acceptance itself: by then every
	 * executor has committed and the mutation has succeeded, so there is nothing to undo — see the comment on the
	 * warm-up acceptance below for why its reference is dropped unconditionally.
	 */
	private void commit() {
		// we do not address the situation where only one applicator fails on commit and the others succeed
		// this is unlikely situation and should cause entire transaction to be rolled back
		try {
			for (final LocalMutationExecutor executor : this.executors) {
				executor.commit();
			}
			// register the mutation to the write ahead log
			Transaction.getTransaction()
				.ifPresent(it -> {
					for (final EntityMutation mutation : this.entityMutations) {
						it.registerMutation(mutation);
					}
				});
			// the root mutation succeeded — accept the savepoint: its bookkeeping is dropped and all changes
			// made while it was open remain part of the transaction (no diff layer is modified)
			if (this.savepoint != null && this.savepointMaintainer != null) {
				this.savepointMaintainer.commitSavepoint(this.savepoint);
				this.savepoint = null;
				this.savepointMaintainer = null;
			}
			// same acceptance on the warm-up path: the journalled inverses are discarded without being replayed
			if (this.warmUpSavepoint != null) {
				try {
					this.warmUpSavepoint.commit();
				} finally {
					// the savepoint unbinds itself from the thread before it does any work, so drop the reference
					// unconditionally - otherwise a failure of the acceptance would send an already-closed savepoint
					// through the rollback below and mistake that for an unrewindable state
					this.warmUpSavepoint = null;
				}
			}
		} catch (RuntimeException ex) {
			this.exception = new TransactionException("Failed to commit local mutations!", ex);
			// the commit failed - the whole transaction will be rolled back; release the still-open savepoint so it
			// does not dangle into the transaction-level finalization (reverting its diff layers here is harmless,
			// they are discarded with the transaction anyway)
			rollbackOpenSavepoint();
		}
	}

	/**
	 * Returns the effective policy for missing histogram values throughout this root mutation.
	 *
	 * @return the behavior on a missing histogram value
	 */
	@Nonnull
	MissingHistogramValueBehavior getMissingHistogramValueBehavior() {
		return this.missingHistogramValueBehavior;
	}

}
