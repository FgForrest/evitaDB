/*
 * Copyright (c) 2026
 * Licensed under the Business Source License, Version 1.1. See LICENSE for details.
 */

package io.evitadb.core.query;

import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SealedEntitySchema;
import io.evitadb.core.cache.NoCacheSupervisor;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.core.collection.EntityCollection;
import io.evitadb.core.exception.ReferenceComponentNotIndexedException;
import io.evitadb.core.query.filter.SplitTargetPartitions;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencePartitionSplit;
import io.evitadb.index.ReferencePartitions;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.scope;
import static io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents.REFERENCED_ENTITY;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.TRANSACTION;
import static io.evitadb.utils.AssertionUtils.assertStateAfterRollback;
import static io.evitadb.utils.CollectionUtils.createHashMap;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Verifies the split of a target set over scoped index maps, including changes to the type index and its registry
 * visible through a transaction layer.
 */
@DisplayName("Target partition resolution")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(TRANSACTION)
class TargetPartitionResolutionTest {

	private static final String OWNER_TYPE = "owner";
	private static final String REFERENCE_NAME = "target";
	private static final List<Scope> SCOPES = List.of(Scope.ARCHIVED, Scope.LIVE);
	private static final int[] NO_KEYS = new int[0];

	private final Map<EntityIndexKey, EntityIndex> indexesByKey = createHashMap(6);
	private final Map<Integer, EntityIndex> indexesByPrimaryKey = createHashMap(6);
	private final SealedEntitySchema entitySchema = mock(SealedEntitySchema.class);
	private final ReferenceSchemaContract referenceSchema = mock(ReferenceSchemaContract.class);
	private final ReferencedTypeEntityIndex archived = createTypeIndex(101, Scope.ARCHIVED);
	private final ReferencedTypeEntityIndex live = createTypeIndex(102, Scope.LIVE);
	private QueryPlanningContext context;

	/**
	 * Builds the planning context over the fixture's indexes and declares the reference indexed in both scopes.
	 */
	@BeforeEach
	void setUp() {
		when(this.entitySchema.getName()).thenReturn(OWNER_TYPE);
		when(this.referenceSchema.getName()).thenReturn(REFERENCE_NAME);
		when(this.referenceSchema.isIndexedInScope(any(Scope.class))).thenReturn(true);
		when(this.referenceSchema.getIndexedComponents(any(Scope.class))).thenReturn(Set.of(REFERENCED_ENTITY));
		final EntityCollection entityCollection = mock(EntityCollection.class);
		when(entityCollection.getSchema()).thenReturn(this.entitySchema);
		this.context = new QueryPlanningContext(
			mock(Catalog.class), entityCollection, null,
			new EvitaRequest(
				query(collection(OWNER_TYPE), filterBy(scope(Scope.ARCHIVED, Scope.LIVE))),
				OffsetDateTime.now(), EntityReference.class, null
			),
			this.indexesByKey, this.indexesByPrimaryKey, NoCacheSupervisor.INSTANCE
		);
	}

	/**
	 * Checks fixture-derived partition keys and rows before, during and after a transaction. The materialized keys
	 * deliberately run in a different order from their target keys, and two virtual rows can share an owner.
	 *
	 * @param cardinality the reference cardinality
	 */
	@ParameterizedTest
	@EnumSource(value = Cardinality.class, names = {"ZERO_OR_MORE", "ZERO_OR_MORE_WITH_DUPLICATES"})
	@DisplayName("preserves empty, sparse and mixed splits across scopes and transaction layers")
	void shouldPreserveSplitsAcrossScopesAndTransactionLayers(@Nonnull Cardinality cardinality) {
		when(this.referenceSchema.getCardinality()).thenReturn(cardinality);
		final int virtualTarget = cardinality.allowsDuplicates() ? 2 : 5;
		final int addedTarget = cardinality.allowsDuplicates() ? 2 : 11;
		final ReducedEntityIndex archivedIndex = addMaterialized(this.archived, 40, 8, 41, 42);
		final ReducedEntityIndex firstLiveIndex = addMaterialized(this.live, 13, 8, 51, 52);
		final ReducedEntityIndex secondLiveIndex = addMaterialized(this.live, 31, 2, 52, 53);
		addVirtual(this.archived, 15, 2, 9);
		addVirtual(this.live, 22, virtualTarget, 7);
		final List<ReducedEntityIndex> materialized = List.of(archivedIndex, firstLiveIndex, secondLiveIndex);
		final Bitmap targets = new BaseBitmap(2, 5, 8, 11, 97);

		assertEmptyAndSparse(archivedIndex, firstLiveIndex);
		assertMixedSplit(targets, materialized, virtualTarget, null);
		assertStateAfterRollback(
			this.live,
			index -> {
				addVirtual(index, 18, addedTarget, 7);
				assertEmptyAndSparse(archivedIndex, firstLiveIndex);
				assertMixedSplit(targets, materialized, virtualTarget, addedTarget);
			},
			(index, discarded) -> assertMixedSplit(targets, materialized, virtualTarget, null)
		);
	}

	/**
	 * A type index advertisement without a materialized object or registry row still fails strict lookup.
	 */
	@Test
	@DisplayName("refuses a dangling partition advertisement")
	void shouldRefuseDanglingAdvertisement() {
		this.live.insertPrimaryKeyIfMissing(71, 2);
		final GenericEvitaInternalError error = assertThrows(
			GenericEvitaInternalError.class, () -> resolve(new BaseBitmap(2))
		);
		assertTrue(error.getPrivateMessage().contains("71"), error.getPrivateMessage());
	}

	/**
	 * The resolver checks the type-index lookup even for an empty target set.
	 */
	@Test
	@DisplayName("refuses a wrong index kind with no targets")
	void shouldRefuseWrongIndexKindWhenTargetsAreEmpty() {
		this.indexesByKey.put(
			this.live.getIndexKey(), new GlobalEntityIndex(103, OWNER_TYPE, new EntityIndexKey(EntityIndexType.GLOBAL))
		);
		final GenericEvitaInternalError error = assertThrows(
			GenericEvitaInternalError.class, () -> resolve(EmptyBitmap.INSTANCE)
		);
		assertTrue(error.getPrivateMessage().contains(GlobalEntityIndex.class.getName()), error.getPrivateMessage());
	}

	/**
	 * The component guard is reached only when the resolver visits a target.
	 */
	@Test
	@DisplayName("checks the entity component when targets are present")
	void shouldCheckEntityComponentWhenTargetsArePresent() {
		when(this.referenceSchema.getIndexedComponents(Scope.LIVE)).thenReturn(Set.of());
		assertUnmixedSplit(resolve(EmptyBitmap.INSTANCE), List.of(), NO_KEYS, 0);
		assertThrows(ReferenceComponentNotIndexedException.class, () -> resolve(new BaseBitmap(2)));
	}

	/**
	 * A scope whose registry holds no row for the targets leaves the owner rows of a later scope intact.
	 */
	@Test
	@DisplayName("collects virtual owners registered only in the later scope")
	void shouldSplitWhenOnlyLaterScopeHoldsVirtualPartitions() {
		addVirtual(this.live, 22, 5, 7);

		final SplitTargetPartitions split = resolve(new BaseBitmap(5));

		assertEquals(List.of(), split.materializedIndexes());
		assertArrayEquals(new int[]{7}, split.virtualOwners().getArray());
		assertEquals(1, split.virtualCount());
		assertArrayEquals(new int[]{0, 0}, split.scopeMaterializedStarts());
		assertEquals(2, split.scopeSplits().length);
		assertScopeSplit(split.scopeSplits()[0], this.archived, NO_KEYS);
		assertScopeSplit(split.scopeSplits()[1], this.live, NO_KEYS, new int[]{22, 7, 5});
		assertEquals(List.of(22), split.getPartitions().stream().map(ReferencePartition::getPrimaryKey).toList());
		assertArrayEquals(new int[]{7}, split.createOwnersFormula(null).compute().getArray());
		assertEquals(1, split.getOwnerRowCount());
	}

	/**
	 * Verifies empty input, missing targets and a sparse selection with materialized partitions only.
	 *
	 * @param archivedIndex the archived partition of the sparse selection
	 * @param liveIndex     the live partition of the sparse selection
	 */
	private void assertEmptyAndSparse(
		@Nonnull ReducedEntityIndex archivedIndex, @Nonnull ReducedEntityIndex liveIndex
	) {
		for (final Bitmap targets : List.of(EmptyBitmap.INSTANCE, new BaseBitmap(97, 99))) {
			assertUnmixedSplit(resolve(targets), List.of(), NO_KEYS, 0);
		}
		assertUnmixedSplit(
			resolve(new BaseBitmap(8, 97)), List.of(archivedIndex, liveIndex), new int[]{41, 42, 51, 52}, 4
		);
	}

	/**
	 * Verifies the result fields for an empty split or one made up of materialized objects.
	 *
	 * @param split        the resolved split
	 * @param materialized expected materialized objects in order
	 * @param owners       expected owner formula bitmap
	 * @param ownerRows    expected number of owner rows
	 */
	private static void assertUnmixedSplit(
		@Nonnull SplitTargetPartitions split,
		@Nonnull List<ReducedEntityIndex> materialized,
		@Nonnull int[] owners,
		int ownerRows
	) {
		assertEquals(materialized, split.materializedIndexes());
		assertEquals(materialized, split.getPartitions());
		assertArrayEquals(NO_KEYS, split.virtualOwners().getArray());
		assertEquals(0, split.virtualCount());
		assertEquals(0, split.scopeSplits().length);
		assertArrayEquals(NO_KEYS, split.scopeMaterializedStarts());
		assertArrayEquals(owners, split.createOwnersFormula(null).compute().getArray());
		assertEquals(ownerRows, split.getOwnerRowCount());
	}

	/**
	 * Verifies materialized objects, per-scope registry rows and bitmaps, offsets and merged partition order.
	 *
	 * @param targets       the target keys to resolve
	 * @param materialized  expected materialized objects in order
	 * @param virtualTarget target of the committed live registry row
	 * @param addedTarget   target of the live row added by the transaction, or null outside it
	 */
	private void assertMixedSplit(
		@Nonnull Bitmap targets,
		@Nonnull List<ReducedEntityIndex> materialized,
		int virtualTarget,
		@Nullable Integer addedTarget
	) {
		final SplitTargetPartitions split = resolve(targets);
		assertEquals(materialized, split.materializedIndexes());
		assertArrayEquals(new int[]{7, 9}, split.virtualOwners().getArray());
		assertEquals(addedTarget == null ? 2 : 3, split.virtualCount());
		assertArrayEquals(new int[]{0, 1}, split.scopeMaterializedStarts());
		assertEquals(2, split.scopeSplits().length);
		assertScopeSplit(split.scopeSplits()[0], this.archived, new int[]{40}, new int[]{15, 9, 2});
		if (addedTarget == null) {
			assertScopeSplit(split.scopeSplits()[1], this.live, new int[]{13, 31}, new int[]{22, 7, virtualTarget});
		} else {
			assertScopeSplit(
				split.scopeSplits()[1], this.live, new int[]{13, 31}, new int[]{18, 7, addedTarget},
				new int[]{22, 7, virtualTarget}
			);
		}
		assertEquals(
			addedTarget == null ? List.of(15, 40, 13, 22, 31) : List.of(15, 40, 13, 18, 22, 31),
			split.getPartitions().stream().map(ReferencePartition::getPrimaryKey).toList()
		);
		assertArrayEquals(new int[]{7, 9, 41, 42, 51, 52, 53}, split.createOwnersFormula(null).compute().getArray());
		assertEquals(addedTarget == null ? 8 : 9, split.getOwnerRowCount());
	}

	/**
	 * Verifies the materialized bitmap and the aligned virtual columns of one scope.
	 *
	 * @param split        the resolved scope split
	 * @param typeIndex    expected registry holder
	 * @param materialized expected materialized primary keys
	 * @param virtualRows  expected rows in partition, owner and target order
	 */
	private static void assertScopeSplit(
		@Nonnull ReferencePartitionSplit split,
		@Nonnull ReferencedTypeEntityIndex typeIndex,
		@Nonnull int[] materialized,
		@Nonnull int[]... virtualRows
	) {
		assertArrayEquals(materialized, split.getMaterializedPrimaryKeys().getArray());
		assertEquals(virtualRows.length, split.getVirtualCount());
		for (int i = 0; i < virtualRows.length; i++) {
			assertEquals(virtualRows[i][0], split.getVirtualPrimaryKey(i));
			assertEquals(virtualRows[i][1], split.getVirtualOwnerPrimaryKey(i));
			assertEquals(virtualRows[i][2], split.getVirtualTargetPrimaryKey(i));
			assertSame(typeIndex, split.getVirtualTypeIndex(i));
		}
	}

	/**
	 * Resolves the reference partitions of the supplied targets over both scopes.
	 *
	 * @param targets the target primary keys
	 * @return the split
	 */
	@Nonnull
	private SplitTargetPartitions resolve(@Nonnull Bitmap targets) {
		return this.context.resolvePartitionsOfTargetsForRead(this.entitySchema, this.referenceSchema, SCOPES, targets);
	}

	/**
	 * Registers a type index in the query's index maps.
	 *
	 * @param primaryKey index primary key
	 * @param scope      index scope
	 * @return the registered type index
	 */
	@Nonnull
	private ReferencedTypeEntityIndex createTypeIndex(int primaryKey, @Nonnull Scope scope) {
		final EntityIndexKey key = new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, REFERENCE_NAME);
		final ReferencedTypeEntityIndex index = new ReferencedTypeEntityIndex(primaryKey, OWNER_TYPE, key);
		this.indexesByKey.put(key, index);
		this.indexesByPrimaryKey.put(primaryKey, index);
		return index;
	}

	/**
	 * Registers and advertises a materialized partition with the given owners.
	 *
	 * @param typeIndex     type index advertising the partition
	 * @param partitionKey  partition primary key
	 * @param target        target primary key
	 * @param owners        owner primary keys
	 * @return the registered partition
	 */
	@Nonnull
	private ReducedEntityIndex addMaterialized(
		@Nonnull ReferencedTypeEntityIndex typeIndex, int partitionKey, int target, @Nonnull int... owners
	) {
		final EntityIndexKey key = ReferencePartitions.createKey(
			typeIndex.getIndexKey().scope(), new RepresentativeReferenceKey(new ReferenceKey(REFERENCE_NAME, target))
		);
		final ReducedEntityIndex index = new ReducedEntityIndex(partitionKey, OWNER_TYPE, key);
		for (final int owner : owners) {
			index.insertPrimaryKeyIfMissing(owner);
		}
		this.indexesByKey.put(key, index);
		this.indexesByPrimaryKey.put(partitionKey, index);
		typeIndex.insertPrimaryKeyIfMissing(partitionKey, target);
		return index;
	}

	/**
	 * Advertises a single-owner partition and stores its registry row.
	 *
	 * @param typeIndex    type index holding the registry
	 * @param partitionKey partition primary key
	 * @param target       target primary key
	 * @param owner        owner primary key
	 */
	private static void addVirtual(
		@Nonnull ReferencedTypeEntityIndex typeIndex, int partitionKey, int target, int owner
	) {
		typeIndex.insertPrimaryKeyIfMissing(partitionKey, target);
		typeIndex.getVirtualReferencePartitionIndex().putPartitionOwner(partitionKey, owner, target);
	}
}
