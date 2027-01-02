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

package io.evitadb.core.transaction;

import io.evitadb.api.configuration.ChangeDataCaptureOptions;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.configuration.ServerOptions;
import io.evitadb.api.configuration.TransactionOptions;
import io.evitadb.api.exception.ConflictingCatalogCommutativeMutationException;
import io.evitadb.api.exception.ConflictingCatalogMutationException;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.mutation.EntityRemoveMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityUpsertMutation;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.InsertReferenceMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.mutation.CatalogBoundMutation;
import io.evitadb.api.requestResponse.mutation.conflict.AssociatedDataConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.AttributeDeltaConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.CatalogConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ConflictResolution;
import io.evitadb.api.requestResponse.mutation.conflict.EntityConflictKey;
import io.evitadb.api.requestResponse.mutation.conflict.GranularConflictPolicy;
import io.evitadb.api.requestResponse.mutation.conflict.ReferenceCardinalityConflictKey;
import io.evitadb.api.requestResponse.mutation.infrastructure.TransactionMutation;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.SealedCatalogSchema;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.executor.ObservableExecutorService;
import io.evitadb.core.executor.Scheduler;
import io.evitadb.dataType.IntegerNumberRange;
import io.evitadb.spi.store.catalog.wal.IsolatedWalPersistenceService;
import io.evitadb.spi.store.catalog.wal.VersionSource;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests pinning the MVCC concurrency-window mathematics of {@link TransactionManager#identifyConflicts}.
 *
 * The contract under test: two transactions are successors when the later transaction's snapshot
 * (session) catalog version is greater than or equal to the earlier transaction's assigned commit
 * version; they are concurrent — and must be examined for write-write conflicts — exactly when the
 * earlier transaction's commit version is greater than the later transaction's snapshot version.
 * The conflict ring buffer therefore registers every accepted transaction's keys under its
 * **commit** version, never under its snapshot version.
 *
 * These tests drive a real {@link TransactionManager} (with a real conflict ring buffer) through the
 * same call sequence the conflict-resolution stage performs, with the living catalog pinned at the
 * bootstrap version so the "committed to WAL but not yet visible in the live view" window stays open.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("MVCC conflict window mathematics in TransactionManager")
@Tag(ENGINE)
@Tag(TRANSACTION)
class TransactionManagerConflictWindowTest implements EvitaTestSupport {
	private static final String CATALOG_NAME = "conflictWindowCatalog";
	private static final String ENTITY_TYPE = "Product";
	private static final long INITIAL_VERSION = 10L;
	private static final AttributeKey QUANTITY = new AttributeKey("quantity");
	private static final IntegerNumberRange ALLOWED_RANGE = IntegerNumberRange.between(0, 100);

	private TransactionManager transactionManager;

	/**
	 * Wraps the passed conflict keys in an insertion-ordered set the same way the isolated WAL
	 * persistence service hands them to the commit pipeline.
	 */
	@Nonnull
	private static Set<ConflictKey> keys(@Nonnull ConflictKey... conflictKeys) {
		return new LinkedHashSet<>(Arrays.asList(conflictKeys));
	}

	/**
	 * Creates a range-constrained commutative delta key on the shared `quantity` attribute of entity #1.
	 */
	@Nonnull
	private static AttributeDeltaConflictKey quantityDelta(int delta) {
		return quantityDeltaForEntity(1, delta);
	}

	/**
	 * Creates a range-constrained commutative delta key on the shared `quantity` attribute of the entity
	 * identified by the given primary key.
	 */
	@Nonnull
	private static AttributeDeltaConflictKey quantityDeltaForEntity(int entityPrimaryKey, int delta) {
		return new AttributeDeltaConflictKey(ENTITY_TYPE, entityPrimaryKey, QUANTITY, delta, ALLOWED_RANGE, false);
	}

	@BeforeEach
	void setUp() {
		this.transactionManager = createTransactionManager(TransactionOptions.DEFAULT_CONFLICT_RING_BUFFER_SIZE);
	}

	/**
	 * Builds a real transaction manager whose living catalog stays pinned at {@link #INITIAL_VERSION}.
	 *
	 * @param conflictRingBufferSize the number of conflict keys the manager's conflict ring buffer holds
	 * @return the transaction manager
	 */
	@Nonnull
	private static TransactionManager createTransactionManager(int conflictRingBufferSize) {
		final SealedCatalogSchema catalogSchema = mock(SealedCatalogSchema.class);
		when(catalogSchema.version()).thenReturn(1);
		when(catalogSchema.getConflictResolution()).thenReturn(Optional.empty());

		// the delta resolvers look the attribute base value up in the living catalog; the storage part
		// is absent here, so the accumulated value consists of the deltas alone
		final EntityCollection entityCollection = mock(EntityCollection.class);
		when(entityCollection.fetch(anyLong(), any(), any(), any())).thenReturn(null);

		// the living catalog stays pinned at the bootstrap version for the whole test - every commit
		// accepted below is durable in the WAL but not yet visible in the live view, which is exactly
		// the window the conflict ring buffer must cover
		final Catalog catalog = mock(Catalog.class);
		when(catalog.getName()).thenReturn(CATALOG_NAME);
		when(catalog.getVersion()).thenReturn(INITIAL_VERSION);
		when(catalog.getSchema()).thenReturn(catalogSchema);
		when(catalog.getLastCatalogVersionInMutationStream()).thenReturn(INITIAL_VERSION);
		when(catalog.getFirstCatalogVersionInMutationStream()).thenReturn(INITIAL_VERSION);
		when(catalog.getEntitySchema(anyString())).thenReturn(Optional.empty());
		when(catalog.getCollectionForEntityOrThrowException(ENTITY_TYPE)).thenReturn(entityCollection);

		final EvitaConfiguration configuration = EvitaConfiguration.builder()
			.server(
				ServerOptions.builder()
					.changeDataCapture(ChangeDataCaptureOptions.builder().enabled(false).build())
					.build()
			)
			.transaction(TransactionOptions.builder().conflictRingBufferSize(conflictRingBufferSize).build())
			.build();
		final Evita evita = mock(Evita.class);
		when(evita.getConfiguration()).thenReturn(configuration);

		final ObservableExecutorService synchronousExecutor = mock(ObservableExecutorService.class);
		doAnswer(invocation -> {
			((Runnable) invocation.getArgument(0)).run();
			return null;
		}).when(synchronousExecutor).execute(any(Runnable.class));

		return new TransactionManager(
			catalog,
			evita,
			mock(Scheduler.class),
			synchronousExecutor,
			synchronousExecutor,
			newCatalog -> {
			},
			INITIAL_VERSION
		);
	}

	/**
	 * Mimics the accept path of the conflict-resolution stage for a transaction that passed the
	 * conflict check: reserve the next catalog version for the conflict-key registration, assign it,
	 * and mark it written to the WAL (which also advances the ring buffer's visibility watermark).
	 *
	 * @return the catalog version the transaction committed at
	 */
	private long acceptTransaction(long sessionCatalogVersion, @Nonnull ConflictKey... conflictKeys) {
		final long reservedCatalogVersion = this.transactionManager.getLastAssignedCatalogVersion() + 1;
		this.transactionManager.identifyConflicts(
			sessionCatalogVersion, reservedCatalogVersion, OffsetDateTime.now(), keys(conflictKeys)
		);
		final long assignedCatalogVersion = this.transactionManager.getNextCatalogVersionToAssign();
		this.transactionManager.updateLastWrittenCatalogVersion(assignedCatalogVersion);
		return assignedCatalogVersion;
	}

	/**
	 * The long-running-writer interleaving: transaction A opens its snapshot at version 10, other
	 * transactions meanwhile commit versions 11 and 12, a competing transaction D opens its snapshot
	 * at 12, and only then A commits (to version 13) a write on entity #42. D's snapshot (12) is older
	 * than A's commit version (13), so a subsequent write of D to the same entity is concurrent with A
	 * and must be rejected — regardless of the fact that A's *snapshot* (10) predates D's.
	 */
	@Test
	@DisplayName("commit of a long-running transaction must conflict with a snapshot opened before it")
	void shouldDetectConflictOfLongRunningTransactionCommittedAfterNewerSnapshotOpened() {
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 1));
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 2));
		// the long-running transaction commits last, receiving version 13
		final long longRunningCommitVersion = acceptTransaction(
			INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 42)
		);
		assertEquals(13L, longRunningCommitVersion);

		// snapshot 12 < commit 13 → concurrent → the overlapping write must be rejected
		final ConflictingCatalogMutationException conflict = assertThrows(
			ConflictingCatalogMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				12L, 14L, OffsetDateTime.now(), keys(new EntityConflictKey(ENTITY_TYPE, 42))
			)
		);
		// the diagnostics must report the conflicting transaction's commit version, not its snapshot
		assertEquals(longRunningCommitVersion, conflict.getCatalogVersion());
	}

	/**
	 * The successor boundary of the window: a transaction whose snapshot version equals the earlier
	 * transaction's commit version saw its changes and must not conflict with it.
	 */
	@Test
	@DisplayName("snapshot equal to the earlier commit version is a successor and must not conflict")
	void shouldTreatDirectSuccessorAsNonConflicting() {
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 1));
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 2));
		final long commitVersion = acceptTransaction(
			INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 42)
		);

		// snapshot 13 == commit 13 → successor → same-entity write passes the check
		assertDoesNotThrow(
			() -> this.transactionManager.identifyConflicts(
				commitVersion, commitVersion + 1, OffsetDateTime.now(),
				keys(new EntityConflictKey(ENTITY_TYPE, 42))
			)
		);
	}

	/**
	 * A rejected transaction's rollback must remove only the keys registered under its own reserved
	 * catalog version — the committed transactions' keys must survive, so an equally old snapshot
	 * attempting the same overlapping write right after the rollback is still rejected.
	 */
	@Test
	@DisplayName("rollback of a rejected transaction must not release committed conflict keys")
	void shouldNotWipeCommittedConflictKeysWhenRejectedTransactionRollsBack() {
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 1));
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 2));
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 42));

		// first attempt conflicts; the stage then rolls back the reservation
		assertThrows(
			ConflictingCatalogMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				12L, 14L, OffsetDateTime.now(), keys(new EntityConflictKey(ENTITY_TYPE, 42))
			)
		);
		this.transactionManager.rollbackConflictKeys(14L);

		// the rollback must not have cleared the ring buffer - the same attempt must fail again
		assertThrows(
			ConflictingCatalogMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				12L, 14L, OffsetDateTime.now(), keys(new EntityConflictKey(ENTITY_TYPE, 42))
			)
		);
		// while a non-overlapping write from the same snapshot passes
		assertDoesNotThrow(
			() -> this.transactionManager.identifyConflicts(
				12L, 14L, OffsetDateTime.now(), keys(new EntityConflictKey(ENTITY_TYPE, 7))
			)
		);
	}

	/**
	 * Range-constrained commutative deltas must accumulate every delta committed after the living
	 * catalog version (i.e. durable in the WAL but not yet visible in the live view) before admitting
	 * the incoming delta. With the living catalog pinned at version 10 and a committed `+60` delta at
	 * version 11, an incoming `+60` overflows the allowed `[0, 100]` range and must be rejected, while
	 * an incoming `+40` lands exactly on the boundary and passes.
	 */
	@Test
	@DisplayName("committed in-flight deltas must count against an incoming delta's allowed range")
	void shouldAccumulateCommittedDeltasAheadOfLivingCatalogAgainstIncomingRange() {
		// committed at version 11, invisible in the living catalog which stays at version 10
		acceptTransaction(INITIAL_VERSION, quantityDelta(60));

		// 60 (committed, in-flight) + 60 (incoming) = 120 > 100 → rejected
		assertThrows(
			ConflictingCatalogCommutativeMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				INITIAL_VERSION, 12L, OffsetDateTime.now(), keys(quantityDelta(60))
			)
		);
		this.transactionManager.rollbackConflictKeys(12L);

		// 60 (committed, in-flight) + 40 (incoming) = 100 → still within the range
		assertDoesNotThrow(
			() -> this.transactionManager.identifyConflicts(
				INITIAL_VERSION, 12L, OffsetDateTime.now(), keys(quantityDelta(40))
			)
		);
	}

	/**
	 * Range-constrained delta accumulation is partitioned by the entity primary key: a delta committed on
	 * one entity must never count against an incoming delta on a *different* entity of the same type and
	 * attribute. This is what keeps two concurrently-created entities' identically range-guarded deltas in
	 * separate accumulation slots — {@link AttributeDeltaConflictKey#aggregationKey()} carries the resolved
	 * primary key precisely so the slots cannot collide. With a committed `+60` on entity #1, an incoming
	 * `+60` on entity #2 stays at its own `60` (within `[0, 100]`) and must pass, even though the very same
	 * `+60` applied again to entity #1 accumulates to `120` and is rejected.
	 */
	@Test
	@DisplayName("range-constrained deltas accumulate per entity primary key, not across entities")
	void shouldAccumulateDeltasPerEntityPrimaryKeyNotAcrossEntities() {
		// committed at version 11 on entity #1, invisible in the living catalog pinned at version 10
		acceptTransaction(INITIAL_VERSION, quantityDeltaForEntity(1, 60));

		// entity #2's slot holds only its own 60 (0 base + 60) → within [0, 100] → must pass, proving the
		// committed +60 on entity #1 does not bleed into a different entity's accumulation slot
		assertDoesNotThrow(
			() -> this.transactionManager.identifyConflicts(
				INITIAL_VERSION, 12L, OffsetDateTime.now(), keys(quantityDeltaForEntity(2, 60))
			)
		);
		this.transactionManager.rollbackConflictKeys(12L);

		// same-entity contrast: entity #1's slot already holds 60, so an incoming +60 overflows to 120
		assertThrows(
			ConflictingCatalogCommutativeMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				INITIAL_VERSION, 12L, OffsetDateTime.now(), keys(quantityDeltaForEntity(1, 60))
			)
		);
	}

	/**
	 * Releasing the conflict keys below the oldest snapshot still writing must keep the keys committed after it,
	 * also when the release empties the end of the conflict ring buffer's array the buffer wrapped away from. A
	 * three-slot buffer takes the commits of versions 11 to 15, one key each: versions 14 and 15 wrap to the start
	 * of the array while version 13 stays at its end. Releasing every key below version 14 empties that end. A
	 * transaction from snapshot 14 writing the entity version 15 wrote is concurrent with it and must be rejected -
	 * the buffer still claims to cover version 15, so a scan that finds nothing there never turns to the WAL.
	 */
	@Test
	@DisplayName("release emptying the wrapped end of the ring buffer must keep the conflict keys committed after it")
	void shouldDetectConflictCommittedAfterOldestSnapshotWhenReleaseEmptiesWrappedTail() {
		this.transactionManager = createTransactionManager(3);
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 1));
		acceptTransaction(11L, new EntityConflictKey(ENTITY_TYPE, 2));
		acceptTransaction(12L, new EntityConflictKey(ENTITY_TYPE, 3));
		acceptTransaction(13L, new EntityConflictKey(ENTITY_TYPE, 4));
		final long concurrentCommitVersion = acceptTransaction(14L, new EntityConflictKey(ENTITY_TYPE, 42));
		assertEquals(15L, concurrentCommitVersion);

		// the oldest snapshot still writing is version 14, so every key registered below it is released
		this.transactionManager.releaseConflictKeys(14L);

		// snapshot 14 < commit 15 → concurrent → the overlapping write must be rejected
		final ConflictingCatalogMutationException conflict = assertThrows(
			ConflictingCatalogMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				14L, 16L, OffsetDateTime.now(), keys(new EntityConflictKey(ENTITY_TYPE, 42))
			)
		);
		assertEquals(concurrentCommitVersion, conflict.getCatalogVersion());
	}

	/**
	 * A transaction rejected after registering some of its conflict keys must leave none of them behind, also when
	 * the rollback empties the start of the conflict ring buffer's array the buffer wrapped to. A two-slot buffer takes
	 * the commits of versions 11 and 12. The transaction reserving version 13 registers its write of entity #42 into
	 * the first slot - the buffer wraps - and is then rejected for its out-of-range delta, so the stage rolls version
	 * 13 back. Version 13 goes to a transaction producing no conflict keys. A transaction from snapshot 11 writing
	 * entity #42 is concurrent with versions 12 and 13, neither of which wrote #42, so it must be accepted.
	 */
	@Test
	@DisplayName("rollback emptying the wrapped start of the ring buffer must leave no rejected write conflicting")
	void shouldNotConflictWithRolledBackKeyWhenRollbackEmptiesWrappedHead() {
		this.transactionManager = createTransactionManager(2);
		acceptTransaction(INITIAL_VERSION, new EntityConflictKey(ENTITY_TYPE, 1));
		acceptTransaction(11L, new EntityConflictKey(ENTITY_TYPE, 2));

		// the key of #42 is registered under version 13 before the delta overflows `[0, 100]` and rejects the commit,
		// which the stage answers by rolling back every key registered under the reserved version
		assertThrows(
			ConflictingCatalogCommutativeMutationException.class,
			() -> this.transactionManager.identifyConflicts(
				12L, 13L, OffsetDateTime.now(),
				keys(new EntityConflictKey(ENTITY_TYPE, 42), quantityDelta(200))
			)
		);
		this.transactionManager.rollbackConflictKeys(13L);

		// the released version 13 is taken by a commit that produced no conflict keys
		assertEquals(13L, acceptTransaction(12L));

		// snapshot 11 < commits 12 and 13, but neither of them wrote #42 → the write must pass the check
		assertDoesNotThrow(
			() -> this.transactionManager.identifyConflicts(
				11L, 14L, OffsetDateTime.now(), keys(new EntityConflictKey(ENTITY_TYPE, 42))
			)
		);
	}

	/**
	 * Drives {@link TransactionManager#identifyConflicts} through the historical recompute path
	 * ({@code identifyConflictsInOldCommittedTransactions}) rather than the conflict ring buffer: the
	 * committing transaction's snapshot version is older than the ring buffer's effective start (seeded
	 * from the living catalog's version at construction time), so the very first scan throws the ring
	 * buffer's {@code OutsideScopeException} and the manager falls back to recomputing conflict keys from
	 * {@link Catalog#getCommittedLiveMutationStream(long, long, VersionSource)}. This is the same code path a real,
	 * genuinely aged-out ring-buffer entry would take; forcing it via the snapshot/effective-start gap
	 * avoids depending on the ring buffer's internal eviction/capacity bookkeeping.
	 *
	 * The engine default is configured with {@link GranularConflictPolicy#ASSOCIATED_DATA} carved out, so
	 * the recomputed historical mutation and the incoming granular write can disagree on scope exactly as
	 * the write-time path would.
	 */
	@Nested
	@DisplayName("Recompute path for aged-out entries")
	class RecomputePath {
		private static final long RECOMPUTE_LIVING_VERSION = 10L;
		private static final long AGED_OUT_SESSION_VERSION = 5L;

		/**
		 * Builds a {@link TransactionManager} whose ring buffer's effective start already sits ahead of
		 * {@link #AGED_OUT_SESSION_VERSION}, so any {@code identifyConflicts} call with that snapshot
		 * immediately falls back to the recompute path, replaying the given committed mutation.
		 */
		@Nonnull
		private TransactionManager recomputeTransactionManagerFor(@Nonnull CatalogBoundMutation committedMutation) {
			final SealedCatalogSchema catalogSchema = mock(SealedCatalogSchema.class);
			when(catalogSchema.version()).thenReturn(1);
			when(catalogSchema.getConflictResolution()).thenReturn(Optional.empty());

			final Catalog catalog = mock(Catalog.class);
			when(catalog.getName()).thenReturn(CATALOG_NAME);
			when(catalog.getVersion()).thenReturn(RECOMPUTE_LIVING_VERSION);
			when(catalog.getSchema()).thenReturn(catalogSchema);
			when(catalog.getLastCatalogVersionInMutationStream()).thenReturn(RECOMPUTE_LIVING_VERSION);
			when(catalog.getFirstCatalogVersionInMutationStream()).thenReturn(RECOMPUTE_LIVING_VERSION);
			when(catalog.getEntitySchema(anyString())).thenReturn(Optional.empty());
			when(catalog.getCommittedLiveMutationStream(anyLong(), anyLong(), any()))
				.thenReturn(Stream.of(committedMutation));

			final EvitaConfiguration configuration = EvitaConfiguration.builder()
				.server(
					ServerOptions.builder()
						.changeDataCapture(ChangeDataCaptureOptions.builder().enabled(false).build())
						.build()
				)
				.transaction(
					TransactionOptions.builder()
						.conflictResolution(ConflictPolicy.ENTITY, GranularConflictPolicy.ASSOCIATED_DATA)
						.build()
				)
				.build();
			final Evita evita = mock(Evita.class);
			when(evita.getConfiguration()).thenReturn(configuration);

			final ObservableExecutorService synchronousExecutor = mock(ObservableExecutorService.class);
			doAnswer(invocation -> {
				((Runnable) invocation.getArgument(0)).run();
				return null;
			}).when(synchronousExecutor).execute(any(Runnable.class));

			return new TransactionManager(
				catalog, evita, mock(Scheduler.class), synchronousExecutor, synchronousExecutor,
				newCatalog -> {
				},
				RECOMPUTE_LIVING_VERSION
			);
		}

		@Test
		@DisplayName("aged-out coarse writer recomputes to the residual key, which does not conflict with an incoming granular write")
		void shouldNotConflictAgedOutResidualWriterVsIncomingGranularWrite() {
			// the historical mutation only touches a plain, non-carved-out attribute: it recomputes to
			// EntityResidualConflictKey, a sibling of - not an ancestor of - the incoming granular key
			final TransactionManager manager = recomputeTransactionManagerFor(
				new EntityUpsertMutation(
					ENTITY_TYPE, 1, EntityExistence.MAY_EXIST, new UpsertAttributeMutation("name", "foo")
				)
			);
			assertDoesNotThrow(
				() -> manager.identifyConflicts(
					AGED_OUT_SESSION_VERSION, RECOMPUTE_LIVING_VERSION + 1, OffsetDateTime.now(),
					keys(new AssociatedDataConflictKey(ENTITY_TYPE, 1, "feed-heureka"))
				)
			);
		}

		@Test
		@DisplayName("aged-out removal recomputes to the full entity key, which conflicts with an incoming granular write")
		void shouldConflictAgedOutRemovalVsIncomingGranularWrite() {
			// the historical mutation removed the entity: it recomputes to the full EntityConflictKey, which
			// contains every carved-out item, including the incoming granular associated-data write
			final TransactionManager manager = recomputeTransactionManagerFor(new EntityRemoveMutation(ENTITY_TYPE, 1));
			assertThrows(
				ConflictingCatalogMutationException.class,
				() -> manager.identifyConflicts(
					AGED_OUT_SESSION_VERSION, RECOMPUTE_LIVING_VERSION + 1, OffsetDateTime.now(),
					keys(new AssociatedDataConflictKey(ENTITY_TYPE, 1, "feed-heureka"))
				)
			);
		}
	}

	/** Exercises eviction against the actual isolated and catalog write-ahead logs. */
	@Nested
	@DisplayName("Evicted conflict keys")
	class EvictedConflictKeys {
		private static final String FILLER = "filler";

		/** A later transaction can fill the ring with ordinary entity keys under a catalog-wide default. */
		@Test
		@DisplayName("Recovers a catalog conflict after ordinary entity keys evict it")
		void shouldRecoverCatalogConflictWhenOrdinaryKeysEvictIt() {
			withSmallRing(2, ConflictPolicy.CATALOG, catalog -> {
				final long snapshot = catalog.getVersion();
				writeTransaction(catalog, snapshot, name(ENTITY_TYPE, 1, "first"));
				writeTransaction(catalog, snapshot + 1, name(FILLER, 1, "one"), name(FILLER, 2, "two"));
				final ConflictingCatalogMutationException conflict = assertThrows(
					ConflictingCatalogMutationException.class,
					() -> writeTransaction(catalog, snapshot, name(FILLER, 3, "second"))
				);
				assertEquals(snapshot + 1, conflict.getCatalogVersion());
			});
		}

		/** A marker has no policy of its own, even when it opens the first transaction scanned in the WAL. */
		@Test
		@DisplayName("Does not infer a catalog conflict from the boundary transaction marker")
		void shouldSkipMarkerWhenBoundaryContainsOnlyEntityKeys() {
			withSmallRing(2, ConflictPolicy.CATALOG, catalog -> {
				final long snapshot = catalog.getVersion();
				writeTransaction(
					catalog, snapshot, name(FILLER, 1, "one"), name(FILLER, 2, "two"), name(FILLER, 3, "three")
				);
				assertDoesNotThrow(() -> writeTransaction(catalog, snapshot, name(FILLER, 4, "four")));
			});
		}

		/** Only the two cardinality keys survive in the ring. The first WAL record is the boundary marker. */
		@Test
		@DisplayName("Recovers the catalog fallback from the first partially retained transaction")
		void shouldRecoverCatalogFallbackWhenOnlyCardinalityKeysRemain() {
			withSmallRing(2, ConflictPolicy.CATALOG, catalog -> {
				final long snapshot = catalog.getVersion();
				writeTransactionInOrder(
					catalog, snapshot,
					keys(
						new CatalogConflictKey(CATALOG_NAME),
						new ReferenceCardinalityConflictKey(ENTITY_TYPE, 1, "supplier"),
						new ReferenceCardinalityConflictKey(FILLER, 1, "products")
					),
					new EntityUpsertMutation(
						ENTITY_TYPE, 1, EntityExistence.MUST_EXIST,
						new InsertReferenceMutation(new ReferenceKey("supplier", 1, -1))
					)
				);
				// This entity key matches neither retained claim. Only the reconstructed catalog key conflicts.
				final ConflictingCatalogMutationException conflict = assertThrows(
					ConflictingCatalogMutationException.class,
					() -> writeTransaction(catalog, snapshot, name(FILLER, 3, "second"))
				);
				assertEquals(snapshot + 1, conflict.getCatalogVersion());
			});
		}

		/** A transaction split between the ring and WAL must contribute each delta once. */
		@Test
		@DisplayName("Counts deltas once when a transaction is only partially retained")
		void shouldRefuseRangeViolationWhenRingRetainsOnlyPartOfTransaction() {
			withSmallRing(3, ConflictPolicy.NONE, catalog -> {
				final long snapshot = catalog.getVersion();
				writeTransaction(catalog, snapshot, delta(1), delta(2), delta(3));
				writeTransaction(catalog, snapshot, delta(-8));
				assertEquals(snapshot, catalog.getVersion());
				assertThrows(
					ConflictingCatalogCommutativeMutationException.class,
					() -> writeTransaction(catalog, snapshot, delta(-4))
				);
			});
		}

		/**
		 * Opens an isolated catalog with a small ring and a live quantity of five.
		 *
		 * @param capacity conflict ring capacity
		 * @param policy effective catalog policy
		 * @param action scenario using the catalog's transaction manager
		 */
		private void withSmallRing(
			int capacity, @Nonnull ConflictPolicy policy, @Nonnull Consumer<Catalog> action
		) {
			final TestPaths paths = createTestPaths("EvictedConflictKeys");
			final EvitaConfiguration.Builder builder = newTestEvitaConfigurationBuilder(paths);
			final TransactionOptions options = TransactionOptions.builder(builder.build().transaction())
				.conflictResolution(policy).conflictRingBufferSize(capacity).build();
			try (final Evita evita = new Evita(builder.transaction(options).build())) {
				evita.defineCatalog(CATALOG_NAME);
				evita.updateCatalog(CATALOG_NAME, session -> {
					session.defineEntitySchema(ENTITY_TYPE).withoutGeneratedPrimaryKey()
						.withAttribute(QUANTITY.attributeName(), Integer.class, attr -> attr.nullable())
						.withAttribute("name", String.class, attr -> attr.nullable()).updateVia(session);
					session.defineEntitySchema(FILLER).withoutGeneratedPrimaryKey()
						.withConflictResolution(new ConflictResolution(ConflictPolicy.ENTITY))
						.withAttribute("name", String.class, attr -> attr.nullable()).updateVia(session);
					session.defineEntitySchema(ENTITY_TYPE)
						.withReferenceToEntity(
							"supplier", FILLER, Cardinality.ZERO_OR_ONE, ref -> ref.indexedForFilteringAndPartitioning()
						).updateVia(session);
					session.defineEntitySchema(FILLER)
						.withReflectedReferenceToEntity(
							"products", ENTITY_TYPE, "supplier", ref -> ref.withCardinality(Cardinality.ZERO_OR_ONE)
						).updateVia(session);
					session.createNewEntity(ENTITY_TYPE, 1)
						.setAttribute(QUANTITY.attributeName(), 5).upsertVia(session);
					session.createNewEntity(FILLER, 1).upsertVia(session);
					session.createNewEntity(FILLER, 2).upsertVia(session);
					session.createNewEntity(FILLER, 3).upsertVia(session);
					session.createNewEntity(FILLER, 4).upsertVia(session);
					session.goLiveAndClose();
				});
				action.accept((Catalog) evita.getCatalogInstance(CATALOG_NAME).orElseThrow());
			} finally {
				cleanupTestPaths(paths);
			}
		}

		/**
		 * Admits and appends the transaction without advancing durability, keeping the live snapshot pinned.
		 *
		 * @param catalog catalog supplying the WAL and conflict window
		 * @param snapshot version the writer started from
		 * @param mutations records in this transaction
		 */
		private void writeTransaction(
			@Nonnull Catalog catalog, long snapshot, @Nonnull EntityUpsertMutation... mutations
		) {
			writeTransactionInOrder(catalog, snapshot, null, mutations);
		}

		/**
		 * Verifies the WAL key set before controlling which keys are evicted first.
		 *
		 * @param catalog catalog supplying the WAL and conflict window
		 * @param snapshot version the writer started from
		 * @param orderedKeys expected keys in eviction order, or null to keep the WAL iteration order
		 * @param mutations records in this transaction
		 */
		private void writeTransactionInOrder(
			@Nonnull Catalog catalog, long snapshot, @Nullable Set<ConflictKey> orderedKeys,
			@Nonnull EntityUpsertMutation... mutations
		) {
			final TransactionManager manager = catalog.getTransactionManager();
			final long version = manager.getLastAssignedCatalogVersion() + 1;
			final UUID id = UUID.randomUUID();
			final OffsetDateTime timestamp = OffsetDateTime.now();
			try (final IsolatedWalPersistenceService wal = catalog.createIsolatedWalService(id)) {
				for (final EntityUpsertMutation mutation : mutations) {
					wal.write(snapshot, mutation);
				}
				final Set<ConflictKey> actualKeys = wal.getConflictKeys();
				if (orderedKeys != null) {
					assertEquals(orderedKeys, actualKeys);
				}
				manager.identifyConflicts(snapshot, version, timestamp, orderedKeys == null ? actualKeys : orderedKeys);
				assertEquals(version, manager.getNextCatalogVersionToAssign());
				catalog.appendWalAndDiscardDeferringSync(
					new TransactionMutation(
						id, version, wal.getMutationCount(), wal.getMutationSizeInBytes(), timestamp
					),
					wal.getWalReference()
				);
				manager.updateLastWrittenCatalogVersion(version);
			}
		}

		/**
		 * Creates an ordinary attribute write.
		 *
		 * @param type type of the entity
		 * @param primaryKey identifier of the entity
		 * @param value new name
		 * @return the attribute write
		 */
		@Nonnull
		private EntityUpsertMutation name(@Nonnull String type, int primaryKey, @Nonnull String value) {
			return new EntityUpsertMutation(
				type, primaryKey, EntityExistence.MUST_EXIST, new UpsertAttributeMutation("name", value)
			);
		}

		/**
		 * Creates a range-constrained delta for the first product.
		 *
		 * @param value change to the quantity
		 * @return the delta write
		 */
		@Nonnull
		private EntityUpsertMutation delta(int value) {
			return new EntityUpsertMutation(
				ENTITY_TYPE, 1, EntityExistence.MUST_EXIST,
				new ApplyDeltaAttributeMutation<>(QUANTITY, value, ALLOWED_RANGE)
			);
		}
	}

}
