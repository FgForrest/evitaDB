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

import io.evitadb.api.exception.ReferencePartitionReindexRequiredException;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeKey;
import io.evitadb.api.requestResponse.data.AttributesContract.AttributeValue;
import io.evitadb.api.requestResponse.data.Droppable;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceContract.GroupEntityReference;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation.EntityExistence;
import io.evitadb.api.requestResponse.data.mutation.attribute.AttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceKey;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.ReferenceIndexType;
import io.evitadb.api.requestResponse.schema.ReferenceIndexedComponents;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaContract;
import io.evitadb.api.requestResponse.schema.SortableAttributeCompoundSchemaProvider;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.core.expression.trigger.FacetExpressionTrigger;
import io.evitadb.core.expression.trigger.HistogramExpressionTrigger;
import io.evitadb.core.expression.trigger.HistogramValueDescriptor;
import io.evitadb.core.expression.trigger.HistogramValueSource;
import io.evitadb.dataType.Range;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.AbstractReducedEntityIndex;
import io.evitadb.index.EntityIndex;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.index.GroupHistogramEntityIndex;
import io.evitadb.index.HistogramCapableEntityIndex;
import io.evitadb.index.HistogramIndex;
import io.evitadb.index.IndexWriteTarget;
import io.evitadb.index.ReducedEntityIndex;
import io.evitadb.index.ReducedGroupEntityIndex;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencePartitions;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.VirtualReferencePartition;
import io.evitadb.index.VirtualReferencePartitionIndex;
import io.evitadb.index.attribute.FilterIndex;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.facet.FacetGroupIndex;
import io.evitadb.index.facet.FacetIdIndex;
import io.evitadb.index.facet.FacetReferenceIndex;
import io.evitadb.index.membership.ReducedIndexMembership;
import io.evitadb.index.mutation.local.dataAccess.ExistingAttributeValueSupplier;
import io.evitadb.index.mutation.local.dataAccess.ExistingDataSupplierFactory;
import io.evitadb.index.mutation.local.dataAccess.ExistingPriceSupplier;
import io.evitadb.index.mutation.storagePart.ContainerizedLocalMutationExecutor;
import io.evitadb.index.result.CardinalityChange;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor.LocaleScope;
import io.evitadb.spi.store.catalog.persistence.accessor.WritableEntityStorageContainerAccessor.LocaleWithScope;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.EntityBodyStoragePart;
import io.evitadb.spi.store.catalog.persistence.storageParts.entity.ReferencesStoragePart;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NumberUtils;
import org.slf4j.LoggerFactory;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Consumer;

import static io.evitadb.index.mutation.local.dataAccess.ExistingAttributeValueSupplier.NO_EXISTING_VALUE_SUPPLIER;
import static io.evitadb.utils.Assert.isPremiseValid;

/**
 * A static-method interface that co-locates all reference index mutation logic, extracted from
 * {@link EntityIndexLocalMutationExecutor} to keep that class at a manageable size. All methods are
 * `static` — the interface serves purely as a namespace and grouping device, not a polymorphic contract.
 *
 * ## Index taxonomy
 *
 * References are maintained in three interconnected index types, each serving a different query pattern:
 *
 * ### Reference-type entity index (`REFERENCED_ENTITY_TYPE`)
 *
 * One index per referenced entity type (e.g. `brand`, `category`). Stores all entity attributes that appear
 * in combination with that reference type, keyed by the **referenced entity's** primary key rather than the
 * owning entity's primary key. This index powers `referenceHaving` filter look-ups across an entire
 * referenced type without scanning per-entity indexes.
 *
 * ### Referenced-entity index (`REFERENCED_ENTITY`)
 *
 * One index per (referenced entity type + referenced primary key) combination (e.g. brand #42). Holds
 * all owning-entity data (attributes, prices, facets, locales) for every entity that points at that
 * particular referenced entity instance. Optimal for queries that list all entities of a particular
 * brand or category, because the index already partitions data along those boundaries.
 *
 * ### Referenced-group indexes (`REFERENCED_GROUP_ENTITY_TYPE`, `REFERENCED_GROUP_ENTITY`)
 *
 * Mirrors of the two indexes above but keyed by the **group** primary key instead of the referenced
 * entity primary key. Only maintained when the reference schema has
 * {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY} enabled for the given scope.
 *
 * ## Method groups
 *
 * **Index traversal helpers** — `forEachReferenceIndex`, `forEachUniqueReferenceIndex`: iterate all
 * existing references of the current entity and invoke a {@link ReferenceIndexConsumer} callback
 * with the appropriate {@link AbstractReducedEntityIndex}. Both modes accept an
 * {@link IterationPath} that selects whether the entity-level path (`REFERENCED_ENTITY`), the
 * group-level path (`REFERENCED_GROUP_ENTITY`), or both are traversed. The "unique" mode dedups
 * consumer invocations by {@link AbstractReducedEntityIndex} identity, so callers performing
 * per-target-index work fire exactly once per unique target index even when N references share a
 * single underlying {@link ReducedGroupEntityIndex}.
 *
 * **Index accessor helpers** — `getOrCreate*Index`, `get*IndexKey`: return (creating if absent) the
 * specific {@link EntityIndex} for a given reference name, scope, and primary key.
 *
 * **Lifecycle operations** — `referenceInsert*`, `referenceRemoval*`: wire together all lower-level
 * operations needed when a reference is created or deleted. The `*Global` variants handle the global entity
 * index (facet only, called once per reference); the `*PerComponent` variants handle the type index plus
 * the reduced index (called once per indexed component — entity and/or group).
 *
 * **Facet management** — `addFacetToIndex`, `removeFacetInIndex`, `setFacetGroupInIndex`,
 * `removeFacetGroupInIndex`: add, remove or reassign facet membership for a single reference, guarded by
 * the facet schema and target index configuration.
 *
 * **Attribute / compound operations** — `attributeUpdate`, `insertInitialSuiteOfSortableAttributeCompounds`,
 * `removeEntireSuiteOfSortableAttributeCompounds`: propagate attribute mutations and sortable compound
 * maintenance into the type index and the reduced entity index, handling both entity-level and
 * reference-level attribute schemas.
 *
 * **Schema predicate helpers** — `isIndexedReferenceFor`, `isIndexedReferenceForFiltering`,
 * `isIndexedReferenceForFilteringAndPartitioning`, `isIndexedForEntityComponent`,
 * `isIndexedForGroupComponent`: evaluate whether a reference schema is configured for the requested
 * indexing level or component in the given scope, used heavily as guards throughout the other methods.
 *
 * **Reduced-index membership maintenance** — `recordOwnerEnteredReducedIndex`,
 * `recordOwnerLeftReducedIndex`, `isReducedIndexMembershipUnmaintained`, `seedFromAdvertisedIndexes`,
 * `hasReducedIndexMembership`: keep the reverse lookup that the cross-entity conditional-facet trigger and
 * reference index selection consult ({@link ReducedIndexMembership}) in step with
 * the reduced indexes the lifecycle operations above have just changed. Both boundaries are gated on
 * {@link ReducedIndexMembership#isMaintainedFor}, so a reference that advertises no
 * reduced index pays a single set test here and nothing else.
 *
 * ## Thread safety
 *
 * All methods are stateless and operate on data provided via their parameters. Thread safety is delegated
 * to the {@link EntityIndexLocalMutationExecutor} and the {@link EntityIndex} implementations passed in.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public interface ReferenceIndexMutator {

	/**
	 * Selects which reduced-index family the traversal helpers visit.
	 *
	 * The enum constant names describe the iteration **scope** (which family of reduced indexes is
	 * walked); the `{@link EntityIndexType}` links in the per-constant docs identify the underlying
	 * index type the iteration produces. The two vocabularies intentionally differ — scope-level
	 * names are easier to reason about at call sites, while the storage type links are kept for
	 * cross-reference.
	 *
	 * `BOTH` traverses the entity path before the group path; the order is part of the contract.
	 */
	enum IterationPath {
		/** Per-reference {@link EntityIndexType#REFERENCED_ENTITY} indexes only. */
		REDUCED_ENTITY,
		/** Per-group {@link EntityIndexType#REFERENCED_GROUP_ENTITY} indexes only. */
		GROUP,
		/** Entity path then group path, in that order. */
		BOTH
	}

	/**
	 * Iterates all currently stored references on the active entity and fires the consumer **once per
	 * qualifying reference**, even when N references resolve to the same shared
	 * {@link ReducedGroupEntityIndex} (RGEI). Use this mode when the work performed by the consumer is
	 * intrinsically per-reference — facet add/remove keyed by individual reference key, sortable
	 * attribute compounds, and similar bookkeeping that is parameterised by the iterating reference.
	 *
	 * Callers whose work targets entity-level state on a shared RGEI (entity-level attribute
	 * cardinality, price set-semantic leaves, locale tracking) must use
	 * {@link #forEachUniqueReferenceIndex} instead — otherwise N sibling references would underflow
	 * counters or destroy buckets on second iteration.
	 *
	 * The consumer is invoked with the resolved {@link AbstractReducedEntityIndex} passed as both
	 * `indexForRemoval` and `indexForUpsert` (the iterators never perform a representative-key
	 * migration; only `attributeUpdate` does that, outside this iterator API).
	 *
	 * @param indexType                 minimum {@link ReferenceIndexType} level required for a
	 *                                  reference to qualify
	 * @param executor                  the mutation executor providing entity state and index access
	 * @param referenceIndexConsumer    callback invoked for each qualifying reference
	 * @param referencePredicate        additional filter applied after the schema-level check; use
	 *                                  `Functions.alwaysTrue()` to accept all matching references
	 * @param referencePresenceExpected whether the referenced/group primary key is expected to already
	 *                                  be present in the index (used to resolve the correct
	 *                                  {@link RepresentativeReferenceKey})
	 * @param path                      which path(s) to traverse — see {@link IterationPath}
	 * @param writeKind                 whether the consumer may put content into the partitions of the entity path
	 *                                  or only takes content out of them - see {@link PartitionWriteKind}
	 */
	static void forEachReferenceIndex(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceIndexConsumer referenceIndexConsumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull IterationPath path,
		@Nonnull PartitionWriteKind writeKind
	) {
		forEachReferenceIndex(
			indexType, executor, referenceIndexConsumer, referencePredicate, referencePresenceExpected, path,
			writeKind, null, null
		);
	}

	/**
	 * The iteration of {@link #forEachReferenceIndex(ReferenceIndexType, EntityIndexLocalMutationExecutor,
	 * ReferenceIndexConsumer, Predicate, boolean, IterationPath, PartitionWriteKind)}.
	 * A consumer can also receive rows released by the former indexing of a reference when a write takes
	 * content out of them. See {@link #iterateReducedEntityPath}.
	 *
	 * @param indexType                 minimum {@link ReferenceIndexType} level required for a reference to qualify
	 * @param executor                  the mutation executor providing entity state and index access
	 * @param referenceIndexConsumer    callback invoked for each qualifying reference
	 * @param referencePredicate        additional filter applied after the schema-level check
	 * @param referencePresenceExpected whether the referenced/group primary key is expected to already be present
	 *                                  in the index
	 * @param path                      which path(s) to traverse — see {@link IterationPath}
	 * @param writeKind                 whether the consumer may put content into the partitions of the entity path
	 *                                  or only takes content out of them - see {@link PartitionWriteKind}
	 * @param duplicateTarget           target whose duplicate rows use their selected partition, or `null`
	 * @param releasedRowConsumer       receives every released row of the former indexing the entity path meets,
	 *                                  `null` to pass them over
	 */
	static void forEachReferenceIndex(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceIndexConsumer referenceIndexConsumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull IterationPath path,
		@Nonnull PartitionWriteKind writeKind,
		@Nullable ReferenceKey duplicateTarget,
		@Nullable Consumer<VirtualReferencePartition> releasedRowConsumer
	) {
		switch (path) {
			case REDUCED_ENTITY -> iterateReducedEntityPath(
				indexType, executor, referenceIndexConsumer, referencePredicate, referencePresenceExpected, writeKind,
				duplicateTarget, releasedRowConsumer
			);
			case GROUP -> iterateGroupPath(
				indexType, executor, referenceIndexConsumer, referencePredicate, referencePresenceExpected,
				duplicateTarget
			);
			case BOTH -> {
				iterateReducedEntityPath(
					indexType, executor, referenceIndexConsumer, referencePredicate, referencePresenceExpected,
					writeKind, duplicateTarget, releasedRowConsumer
				);
				iterateGroupPath(
					indexType, executor, referenceIndexConsumer, referencePredicate, referencePresenceExpected,
					duplicateTarget
				);
			}
		}
	}

	/**
	 * Iterates all currently stored references and fires the consumer **at most once per unique
	 * {@link AbstractReducedEntityIndex} Java instance**. When N references on the same entity resolve
	 * to the same shared {@link ReducedGroupEntityIndex} (typical for ZERO_OR_MORE references sharing
	 * a group + representative attribute values), the consumer fires exactly once for that target
	 * index — not N times. The iterator owns the identity dedup; callers no longer need a defensive
	 * `IdentityHashMap` wrapper.
	 *
	 * Use this mode when the work performed by the consumer is entity-scoped relative to the shared
	 * RGEI: entity-level attribute cardinality bookkeeping (set-semantic leaves), entity-level price
	 * index entries (single bucket per price list), locale tracking, and similar one-shot operations.
	 * Per-reference work (facets, reference-level attributes, sortable compounds) must use
	 * {@link #forEachReferenceIndex} instead so each reference gets its own invocation.
	 *
	 * Identity is established by {@link System#identityHashCode} via an internal
	 * {@link IdentityHashMap}; the dedup spans both paths when `path == BOTH`, so an REI visited first
	 * and a shared RGEI visited later both contribute one invocation per unique instance.
	 *
	 * Apart from the dedup wrapper, the semantics — including the predicate filter, group-presence
	 * filter, and entity-path-before-group-path ordering — match {@link #forEachReferenceIndex}
	 * exactly.
	 *
	 * @param indexType                 minimum {@link ReferenceIndexType} level required for a
	 *                                  reference to qualify
	 * @param executor                  the mutation executor providing entity state and index access
	 * @param referenceIndexConsumer    callback invoked for each unique target index
	 * @param referencePredicate        additional filter applied after the schema-level check
	 * @param referencePresenceExpected whether the referenced/group primary key is expected to already
	 *                                  be present in the index
	 * @param path                      which path(s) to traverse — see {@link IterationPath}
	 * @param writeKind                 whether the consumer may put content into the partitions of the entity path
	 *                                  or only takes content out of them - see {@link PartitionWriteKind}
	 */
	static void forEachUniqueReferenceIndex(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceIndexConsumer referenceIndexConsumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull IterationPath path,
		@Nonnull PartitionWriteKind writeKind
	) {
		forEachUniqueReferenceIndex(
			indexType, executor, referenceIndexConsumer, referencePredicate, referencePresenceExpected, path,
			writeKind, null
		);
	}

	/**
	 * The iteration of {@link #forEachUniqueReferenceIndex(ReferenceIndexType, EntityIndexLocalMutationExecutor,
	 * ReferenceIndexConsumer, Predicate, boolean, IterationPath, PartitionWriteKind)}, which may also hand the rows
	 * of the former indexing of a reference, released to a write taking content out of them, to a consumer of their
	 * own - see {@link #iterateReducedEntityPath}. The rows are not deduplicated.
	 *
	 * @param indexType                 minimum {@link ReferenceIndexType} level required for a reference to qualify
	 * @param executor                  the mutation executor providing entity state and index access
	 * @param referenceIndexConsumer    callback invoked for each unique target index
	 * @param referencePredicate        additional filter applied after the schema-level check
	 * @param referencePresenceExpected whether the referenced/group primary key is expected to already be present
	 *                                  in the index
	 * @param path                      which path(s) to traverse — see {@link IterationPath}
	 * @param writeKind                 whether the consumer may put content into the partitions of the entity path
	 *                                  or only takes content out of them - see {@link PartitionWriteKind}
	 * @param releasedRowConsumer       receives every released row of the former indexing the entity path meets,
	 *                                  `null` to pass them over
	 */
	private static void forEachUniqueReferenceIndex(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceIndexConsumer referenceIndexConsumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull IterationPath path,
		@Nonnull PartitionWriteKind writeKind,
		@Nullable Consumer<VirtualReferencePartition> releasedRowConsumer
	) {
		// dedup by AbstractReducedEntityIndex identity — single map spans both paths
		final int referenceCount = executor.getReferencesStoragePart().getReferences().length;
		final int upperBound = path == IterationPath.BOTH ? referenceCount << 1 : referenceCount;
		final IdentityHashMap<AbstractReducedEntityIndex, Boolean> visited =
			new IdentityHashMap<>(Math.max(2, upperBound));
		final ReferenceIndexConsumer dedupConsumer =
			(referenceSchema, indexForRemoval, indexForUpsert) -> {
				Assert.isPremiseValid(
					indexForRemoval == indexForUpsert,
					"iterator path must not migrate"
				);
				if (visited.put(indexForUpsert, Boolean.TRUE) == null) {
					referenceIndexConsumer.accept(referenceSchema, indexForRemoval, indexForUpsert);
				}
			};
		forEachReferenceIndex(
			indexType, executor, dedupConsumer, referencePredicate, referencePresenceExpected, path, writeKind, null,
			releasedRowConsumer
		);
	}

	/**
	 * Internal helper that drives the per-reference entity-level path. Extracted so both
	 * `forEachReferenceIndex` and `forEachUniqueReferenceIndex` share a single iteration loop.
	 *
	 * A partition its reference left as a registry row while it was indexed for filtering only, before it became
	 * indexed for partitioning, is decided by its acquisition (see {@link PartitionWriteKind}): a consumer that may put
	 * content into it is refused there, and one that only takes content out of it passes the row over - the row never
	 * held anything the fan-out writes - unless a consumer of the released rows is given, which then receives it.
	 *
	 * @param duplicateTarget target whose duplicate rows use their selected partition, or `null`
	 */
	private static void iterateReducedEntityPath(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceIndexConsumer referenceIndexConsumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nonnull PartitionWriteKind writeKind,
		@Nullable ReferenceKey duplicateTarget,
		@Nullable Consumer<VirtualReferencePartition> releasedRowConsumer
	) {
		final Scope scope = executor.getScope();
		final ReferencesStoragePart referencesStorageContainer = executor.getReferencesStoragePart();
		ReferenceSchemaContract referenceSchema = null;
		for (ReferenceContract reference : referencesStorageContainer.getReferences()) {
			referenceSchema = referenceSchema == null || !Objects.equals(
				referenceSchema.getName(), reference.getReferenceName()) ?
				reference.getReferenceSchemaOrThrow() : referenceSchema;
			if (
				reference.exists() &&
					isIndexedReferenceFor(referenceSchema, scope, indexType) &&
					isIndexedForEntityComponent(referenceSchema, scope) &&
					referencePredicate.test(reference)
			) {
				final ReferenceKey referenceKey = reference.getReferenceKey();
				final RepresentativeReferenceKey partitionKey = executor.getFanOutRepresentativeKey(
					referenceKey, referencePresenceExpected, duplicateTarget
				);
				final ReferencePartition partition = executor.getOrCreatePartitionForInsert(
					scope, partitionKey,
					"iterateReducedEntityPath", writeKind
				);
				// the fan-out consumers write through the generic index API, which only a materialized partition
				// offers - only the fan-out over references indexed for partitioning reaches this, and the partitions
				// of such a reference are virtual only as the rows of its former indexing
				switch (partition) {
					case ReducedEntityIndex indexToUse ->
						referenceIndexConsumer.accept(referenceSchema, indexToUse, indexToUse);
					case VirtualReferencePartition virtual -> {
						if (!executor.isReleasedRowOfFormerIndexing(virtual)) {
							throw ReferencePartitions.virtualPartitionOnWritePath(virtual, "forEachReferenceIndex");
						}
						if (releasedRowConsumer != null) {
							releasedRowConsumer.accept(virtual);
						}
					}
				}
			}
		}
	}

	/**
	 * Internal helper that drives the per-reference group-level path. Extracted so both
	 * `forEachReferenceIndex` and `forEachUniqueReferenceIndex` share a single iteration loop.
	 */
	private static void iterateGroupPath(
		@Nonnull ReferenceIndexType indexType,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceIndexConsumer referenceIndexConsumer,
		@Nonnull Predicate<ReferenceContract> referencePredicate,
		boolean referencePresenceExpected,
		@Nullable ReferenceKey duplicateTarget
	) {
		final Scope scope = executor.getScope();
		final ReferencesStoragePart referencesStorageContainer = executor.getReferencesStoragePart();
		ReferenceSchemaContract referenceSchema = null;
		for (ReferenceContract reference : referencesStorageContainer.getReferences()) {
			referenceSchema = referenceSchema == null || !Objects.equals(
				referenceSchema.getName(), reference.getReferenceName()) ?
				reference.getReferenceSchemaOrThrow() : referenceSchema;
			if (
				reference.exists() &&
					isIndexedReferenceFor(referenceSchema, scope, indexType) &&
					isIndexedForGroupComponent(referenceSchema, scope) &&
					referencePredicate.test(reference)
			) {
				// only process references with a group assigned
				final Optional<GroupEntityReference> groupRef = reference.getGroup()
					.filter(Droppable::exists);
				if (groupRef.isPresent()) {
					final int groupPK = groupRef.get().getPrimaryKey();
					final ReferenceKey referenceKey = reference.getReferenceKey();
					// the entity RRK supplies the reference name and representative values of the group index key;
					// getOrCreateReferencedGroupEntityIndex replaces its referenced entity PK with the group PK
					final RepresentativeReferenceKey entityRRK = executor.getFanOutRepresentativeKey(
						referenceKey, referencePresenceExpected, duplicateTarget
					);

					final ReducedGroupEntityIndex groupIndex = getOrCreateReferencedGroupEntityIndex(
						executor, entityRRK, groupPK, scope
					);
					referenceIndexConsumer.accept(referenceSchema, groupIndex, groupIndex);
				}
			}
		}
	}

	/**
	 * Returns (or lazily creates) the {@link ReducedGroupEntityIndex} of type
	 * {@link EntityIndexType#REFERENCED_GROUP_ENTITY} for the given group PK and scope.
	 *
	 * The method constructs a new {@link RepresentativeReferenceKey} by combining the reference name and
	 * representative attribute values from `entityLevelKey` with the provided `groupPK`. The resulting
	 * discriminator therefore contains the **group PK** (not the referenced entity PK).
	 *
	 * @param executor       the mutation executor that manages index lifecycle
	 * @param entityLevelKey the entity-level representative key supplying reference name and attribute values
	 * @param groupPK        the primary key of the group entity
	 * @param scope          the scope in which the index is maintained
	 * @return the existing or newly created group reduced entity index
	 */
	@Nonnull
	static ReducedGroupEntityIndex getOrCreateReferencedGroupEntityIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull RepresentativeReferenceKey entityLevelKey,
		int groupPK,
		@Nonnull Scope scope
	) {
		final RepresentativeReferenceKey groupScopedKey = new RepresentativeReferenceKey(
			new ReferenceKey(entityLevelKey.referenceName(), groupPK),
			entityLevelKey.representativeAttributeValues()
		);
		final EntityIndexKey entityIndexKey = new EntityIndexKey(
			EntityIndexType.REFERENCED_GROUP_ENTITY, scope,
			groupScopedKey
		);
		return (ReducedGroupEntityIndex) executor.getOrCreateIndex(entityIndexKey);
	}

	/**
	 * Returns (or lazily creates) the {@link ReferencedTypeEntityIndex} of type
	 * {@link EntityIndexType#REFERENCED_ENTITY_TYPE} for the given reference name and scope.
	 *
	 * There is exactly one such index per (reference name, scope) pair. It aggregates attribute data keyed by the
	 * referenced entity's primary key across all owning entities that carry this reference.
	 *
	 * @param executor      the mutation executor that manages index lifecycle
	 * @param referenceName the name of the reference type (e.g. `"brand"`, `"category"`)
	 * @param scope         the scope in which the index is maintained
	 * @return the existing or newly created reference-type entity index
	 */
	@Nonnull
	static ReferencedTypeEntityIndex getOrCreateReferencedTypeEntityIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull String referenceName,
		@Nonnull Scope scope
	) {
		final EntityIndexKey entityIndexKey = getReferencedTypeIndexKey(referenceName, scope);
		return getOrCreateReferencedTypeEntityIndex(executor, entityIndexKey);
	}

	/**
	 * Returns (or lazily creates) the {@link ReferencedTypeEntityIndex} of type
	 * {@link EntityIndexType#REFERENCED_GROUP_ENTITY_TYPE} for the given reference name and scope.
	 *
	 * This is the group-level counterpart of
	 * {@link #getOrCreateReferencedTypeEntityIndex(EntityIndexLocalMutationExecutor,
	 * String, Scope)}: one index per (reference name, scope) pair, keyed by group primary keys.
	 *
	 * @param executor      the mutation executor that manages index lifecycle
	 * @param referenceName the name of the reference type
	 * @param scope         the scope in which the index is maintained
	 * @return the existing or newly created reference-group-type entity index
	 */
	@Nonnull
	static ReferencedTypeEntityIndex getOrCreateReferencedGroupTypeEntityIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull String referenceName,
		@Nonnull Scope scope
	) {
		final EntityIndexKey entityIndexKey = getReferencedGroupTypeIndexKey(referenceName, scope);
		return getOrCreateReferencedTypeEntityIndex(executor, entityIndexKey);
	}

	/**
	 * Returns (or lazily creates) the {@link ReferencedTypeEntityIndex} for the given pre-constructed
	 * {@link EntityIndexKey}. Convenience overload used in functional contexts where the key was already
	 * built (e.g. via {@link #getReferencedTypeIndexKey} or {@link #getReferencedGroupTypeIndexKey}).
	 *
	 * @param executor       the mutation executor that manages index lifecycle
	 * @param entityIndexKey the fully-constructed index key
	 * @return the existing or newly created referenced-type entity index
	 */
	@Nonnull
	static ReferencedTypeEntityIndex getOrCreateReferencedTypeEntityIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull EntityIndexKey entityIndexKey
	) {
		return (ReferencedTypeEntityIndex) executor.getOrCreateIndex(entityIndexKey);
	}

	/**
	 * Constructs the {@link EntityIndexKey} for the {@link EntityIndexType#REFERENCED_ENTITY_TYPE} index
	 * corresponding to the given reference name and scope. The discriminator of the returned key is the
	 * reference name string.
	 *
	 * @param referenceName the name of the reference type (e.g. `"brand"`)
	 * @param scope         the scope in which the index resides
	 * @return a fully-constructed entity index key ready to be passed to
	 * {@link EntityIndexLocalMutationExecutor#getOrCreateIndex(EntityIndexKey)}
	 */
	@Nonnull
	static EntityIndexKey getReferencedTypeIndexKey(
		@Nonnull String referenceName,
		@Nonnull Scope scope
	) {
		return new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName);
	}

	/**
	 * Constructs the {@link EntityIndexKey} for the {@link EntityIndexType#REFERENCED_GROUP_ENTITY_TYPE} index
	 * corresponding to the given reference name and scope. The discriminator of the returned key is the
	 * reference name string.
	 *
	 * @param referenceName the name of the reference type (e.g. `"brand"`)
	 * @param scope         the scope in which the index resides
	 * @return a fully-constructed entity index key ready to be passed to
	 * {@link EntityIndexLocalMutationExecutor#getOrCreateIndex(EntityIndexKey)}
	 */
	@Nonnull
	static EntityIndexKey getReferencedGroupTypeIndexKey(
		@Nonnull String referenceName,
		@Nonnull Scope scope
	) {
		return new EntityIndexKey(EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE, scope, referenceName);
	}

	/**
	 * Returns `true` if the reference schema has {@link ReferenceIndexedComponents#REFERENCED_GROUP_ENTITY}
	 * enabled for the given scope, meaning that group-level reduced indexes
	 * ({@link EntityIndexType#REFERENCED_GROUP_ENTITY} and {@link EntityIndexType#REFERENCED_GROUP_ENTITY_TYPE})
	 * should be maintained for this reference.
	 *
	 * @param referenceSchema the reference schema to evaluate
	 * @param scope           the scope in which group indexing is checked
	 * @return `true` if group-level indexes should be maintained, `false` otherwise
	 */
	static boolean isIndexedForGroupComponent(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		return referenceSchema.getIndexedComponents(scope)
			.contains(ReferenceIndexedComponents.REFERENCED_GROUP_ENTITY);
	}

	/**
	 * Returns `true` if the reference schema has {@link ReferenceIndexedComponents#REFERENCED_ENTITY}
	 * enabled for the given scope, meaning that entity-level reduced indexes
	 * ({@link EntityIndexType#REFERENCED_ENTITY} and {@link EntityIndexType#REFERENCED_ENTITY_TYPE})
	 * should be maintained for this reference.
	 *
	 * @param referenceSchema the reference schema to evaluate
	 * @param scope           the scope in which entity indexing is checked
	 * @return `true` if entity-level indexes should be maintained, `false` otherwise
	 */
	static boolean isIndexedForEntityComponent(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		return referenceSchema.getIndexedComponents(scope)
			.contains(ReferenceIndexedComponents.REFERENCED_ENTITY);
	}

	/**
	 * Returns `true` if the reference schema's configured {@link ReferenceIndexType} in the given scope has an ordinal
	 * at least as large as the requested `referenceIndexType`. This implements a "minimum level" check across
	 * the ordered enum: `NONE` < `FOR_FILTERING` < `FOR_FILTERING_AND_PARTITIONING`.
	 *
	 * @param referenceSchema    the reference schema to evaluate
	 * @param scope              the scope in which to check the index type
	 * @param referenceIndexType the minimum required index level
	 * @return `true` if the configured level is equal to or above the requested level
	 */
	static boolean isIndexedReferenceFor(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope,
		@Nonnull ReferenceIndexType referenceIndexType
	) {
		return referenceSchema.getReferenceIndexType(scope).ordinal() >= referenceIndexType.ordinal();
	}

	/**
	 * Returns `true` if the reference schema is configured for at least basic filtering indexing
	 * ({@link ReferenceIndexType#FOR_FILTERING} or higher) in the given scope. When `false`, the reference
	 * cannot participate in `referenceHaving` filter constraints and no reference indexes exist for it.
	 *
	 * @param referenceSchema the reference schema to evaluate
	 * @param scope           the scope in which to check the index type
	 * @return `true` if any indexing level other than {@link ReferenceIndexType#NONE} is configured
	 */
	static boolean isIndexedReferenceForFiltering(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		return referenceSchema.getReferenceIndexType(scope) != ReferenceIndexType.NONE;
	}

	/**
	 * Returns `true` if the reference schema is configured for the highest indexing level
	 * ({@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}) in the given scope. At this level, entity
	 * attributes and prices are also copied into the per-referenced-entity reduced indexes, enabling efficient
	 * partitioned query execution.
	 *
	 * @param referenceSchema the reference schema to evaluate
	 * @param scope           the scope in which to check the index type
	 * @return `true` if partitioning indexes are enabled for this reference in the given scope
	 */
	static boolean isIndexedReferenceForFilteringAndPartitioning(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		return referenceSchema.getReferenceIndexType(scope) == ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING;
	}

	/**
	 * Propagates a single reference-attribute mutation into both the type-level index and the reference partition
	 * the reference belongs to.
	 *
	 * The attribute is looked up via the reference schema (not the entity schema), since reference attributes are
	 * scoped to the reference, not to the owning entity. The method delegates to
	 * {@link EntityIndexLocalMutationExecutor#updateAttribute(ReferenceSchemaContract, AttributeMutation,
	 * AttributeAndCompoundSchemaProvider, ExistingAttributeValueSupplier, IndexWriteTarget, IndexWriteTarget, boolean,
	 * boolean)}
	 * twice: once for the type index (keyed by the partition primary key) and once for the partition itself (keyed by
	 * the owning entity's primary key). The type index half is written for every partition whatever its form; the
	 * partition half is a dispatch over the form of each partition of the pair: an index object receives its half of
	 * the write, a virtual partition of a mutation writing it virtually receives it into its registry row only.
	 *
	 * @param executor                 the mutation executor coordinating the index updates
	 * @param attributeSupplierFactory factory for reading existing reference attribute values from storage
	 * @param referenceTypeIndex       the type-level index receiving the attribute change (keyed by referenced PK)
	 * @param partitionForRemoval      the partition from which old attribute data is removed; typically the same
	 *                                 partition as `partitionForUpsert` but passed separately for correct ordering
	 * @param partitionForUpsert       the partition into which updated attribute data is inserted
	 * @param referenceSchema          the schema describing the reference and its attributes
	 * @param referenceKey             identifies the specific reference instance being updated
	 * @param attributeMutation        the attribute-level mutation to apply (upsert, remove, or delta)
	 */
	static void attributeUpdate(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ExistingDataSupplierFactory attributeSupplierFactory,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull ReferencePartition partitionForRemoval,
		@Nonnull ReferencePartition partitionForUpsert,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull AttributeMutation attributeMutation
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		// use different existing attribute value accessor - attributes needs to be looked up in ReferencesStoragePart
		final ExistingAttributeValueSupplier existingValueAccessorFactory = attributeSupplierFactory
			.getNormalizedReferenceAttributeValueSupplier(referenceKey);
		// we access attributes and sortable compounds from the reference schema
		final ReferenceSchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(entitySchema, referenceSchema);

		// the type index half: its records are partition primary keys
		updateAttributeInTypeIndex(
			executor, referenceTypeIndex,
			partitionForRemoval.getPrimaryKey(), partitionForUpsert.getPrimaryKey(),
			referenceSchema, attributeMutation, attributeSchemaProvider, existingValueAccessorFactory
		);
		// partition-local: the pair form - both partitions carry the same reference, before and after a change of
		// its representative attribute values moves the row; each half is written in its own form, so the old value
		// may leave a registry row while the new one enters an index object, or the other way round
		updateAttributeInPartitions(
			executor,
			toWriteTarget(executor, referenceSchema, partitionForRemoval, "attributeUpdate"),
			toWriteTarget(executor, referenceSchema, partitionForUpsert, "attributeUpdate"),
			referenceSchema, attributeMutation,
			attributeSchemaProvider, existingValueAccessorFactory
		);
	}

	/**
	 * Returns the partition as the target of a partition-local write: an index object as it is, a virtual partition
	 * when the mutation writes the single-owner partitions of the reference virtually - see
	 * {@link #requireWrittenVirtually}.
	 *
	 * @param executor        the mutation executor
	 * @param referenceSchema the schema of the partition's reference
	 * @param partition       the partition written into
	 * @param writeSite       names the write path, for the error message
	 * @return the partition as a write target
	 * @throws GenericEvitaInternalError when the partition is virtual and the mutation does not write it virtually
	 */
	@Nonnull
	private static IndexWriteTarget toWriteTarget(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferencePartition partition,
		@Nonnull String writeSite
	) {
		return switch (partition) {
			case ReducedEntityIndex index -> index;
			case VirtualReferencePartition virtual ->
				requireWrittenVirtually(executor, referenceSchema, virtual, writeSite);
		};
	}

	/**
	 * Propagates a single reference-attribute mutation into both the group type-level index and the reduced group
	 * entity indexes. The group family counterpart of
	 * {@link #attributeUpdate(EntityIndexLocalMutationExecutor, ExistingDataSupplierFactory, ReferencedTypeEntityIndex,
	 * ReferencePartition, ReferencePartition, ReferenceSchemaContract, ReferenceKey, AttributeMutation)}: on a group
	 * index the reference-attribute filter index is keyed on the referenced entity primary key, mirroring the initial
	 * population in `indexAllReferenceLevelAttributes`, so subsequent attribute updates follow the same keying rule.
	 *
	 * @param executor                 the mutation executor coordinating the index updates
	 * @param attributeSupplierFactory factory for reading existing reference attribute values from storage
	 * @param groupTypeIndex           the group type-level index receiving the attribute change
	 * @param indexForRemoval          the group index from which old attribute data is removed
	 * @param indexForUpsert           the group index into which updated attribute data is inserted
	 * @param referenceSchema          the schema describing the reference and its attributes
	 * @param referenceKey             identifies the specific reference instance being updated
	 * @param attributeMutation        the attribute-level mutation to apply (upsert, remove, or delta)
	 */
	static void attributeUpdate(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ExistingDataSupplierFactory attributeSupplierFactory,
		@Nonnull ReferencedTypeEntityIndex groupTypeIndex,
		@Nonnull ReducedGroupEntityIndex indexForRemoval,
		@Nonnull ReducedGroupEntityIndex indexForUpsert,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull AttributeMutation attributeMutation
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		// use different existing attribute value accessor - attributes needs to be looked up in ReferencesStoragePart
		final ExistingAttributeValueSupplier existingValueAccessorFactory = attributeSupplierFactory
			.getNormalizedReferenceAttributeValueSupplier(referenceKey);
		// we access attributes and sortable compounds from the reference schema
		final ReferenceSchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(entitySchema, referenceSchema);

		updateAttributeInTypeIndex(
			executor, groupTypeIndex,
			indexForRemoval.getPrimaryKey(), indexForUpsert.getPrimaryKey(),
			referenceSchema, attributeMutation, attributeSchemaProvider, existingValueAccessorFactory
		);
		// mirror the initial-population logic in `indexAllReferenceLevelAttributes`: on grouped
		// reduced indexes the reference-attribute FilterIndex is keyed on the referenced entity PK,
		// so subsequent attribute updates must follow the same keying rule
		executor.executeWithDifferentPrimaryKeyToIndex(
			(indexType, target) -> referenceKey.primaryKey(),
			() -> updateAttributeInPartitions(
				executor, indexForRemoval, indexForUpsert,
				referenceSchema, attributeMutation,
				attributeSchemaProvider, existingValueAccessorFactory
			)
		);
	}

	/**
	 * Writes a reference-attribute mutation into a type-level index, where the records are the primary keys of the
	 * reduced indexes (partitions or group indexes) the type index advertises.
	 *
	 * @param executor                     the mutation executor coordinating the index updates
	 * @param referenceTypeIndex           the type-level index receiving the attribute change
	 * @param primaryKeyForRemoval         primary key of the reduced index the old value belonged to
	 * @param primaryKeyForUpsert          primary key of the reduced index the new value belongs to
	 * @param referenceSchema              the schema describing the reference and its attributes
	 * @param attributeMutation            the attribute-level mutation to apply
	 * @param attributeSchemaProvider      provider of the reference's attribute and compound schemas
	 * @param existingValueAccessorFactory supplier of the reference's existing attribute values
	 */
	private static void updateAttributeInTypeIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		int primaryKeyForRemoval,
		int primaryKeyForUpsert,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeMutation attributeMutation,
		@Nonnull ReferenceSchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider,
		@Nonnull ExistingAttributeValueSupplier existingValueAccessorFactory
	) {
		executor.executeWithDifferentPrimaryKeyToIndex(
			(indexType, target) ->
				switch (target) {
					case EXISTING -> primaryKeyForRemoval;
					case NEW -> primaryKeyForUpsert;
				},
			() -> executor.updateAttribute(
				referenceSchema,
				attributeMutation,
				attributeSchemaProvider,
				existingValueAccessorFactory,
				referenceTypeIndex,
				referenceTypeIndex,
				false,
				false
			)
		);
	}

	/**
	 * Writes a reference-attribute mutation into a pair of reduced indexes or partitions - the one the old value is
	 * removed from and the one the new value is inserted into. Either half may be a virtual partition, whose registry
	 * row alone receives its half of the write (see {@link AttributeIndexMutator}).
	 *
	 * @param executor                     the mutation executor coordinating the index updates
	 * @param targetForRemoval             the reduced index or partition the old value is removed from
	 * @param targetForUpsert              the reduced index or partition the new value is inserted into
	 * @param referenceSchema              the schema describing the reference and its attributes
	 * @param attributeMutation            the attribute-level mutation to apply
	 * @param attributeSchemaProvider      provider of the reference's attribute and compound schemas
	 * @param existingValueAccessorFactory supplier of the reference's existing attribute values
	 */
	private static void updateAttributeInPartitions(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull IndexWriteTarget targetForRemoval,
		@Nonnull IndexWriteTarget targetForUpsert,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AttributeMutation attributeMutation,
		@Nonnull ReferenceSchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider,
		@Nonnull ExistingAttributeValueSupplier existingValueAccessorFactory
	) {
		executor.updateAttribute(
			referenceSchema,
			attributeMutation,
			attributeSchemaProvider,
			existingValueAccessorFactory,
			targetForRemoval,
			targetForUpsert,
			false,
			true
		);
	}

	/**
	 * Updates the global facet memberships for a reference insertion.
	 * Call this once per row, regardless of how many indexed components are configured.
	 *
	 * @param entityPrimaryKey   the primary key of the entity being indexed
	 * @param referenceSchema    the schema of the reference being inserted
	 * @param globalIndex        the global entity index to add the facet to
	 * @param referenceKey       the reference key identifying the reference
	 * @param groupId            the group primary key, or null if not grouped
	 * @param executor           the mutation executor
	 */
	static void referenceInsertGlobal(
		int entityPrimaryKey,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndex globalIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		addFacetToIndex(
			globalIndex, referenceSchema, referenceKey, groupId, entityPrimaryKey, executor);
		// reported here rather than per component because this runs exactly once per reference, which is the
		// granularity the capability counts use - the fan-out over components is the per-index metric, not this one
		executor.reportReferenceTouched(referenceSchema, globalIndex.getIndexKey().scope());
	}

	/**
	 * Performs the entity-component indexing of a reference insertion. This registers the partition's primary key in
	 * the type index and indexes the reference attributes there (written for every partition, whatever its
	 * form), adds the owner to the partition and populates it with the owner's data, records the membership boundary
	 * and adds the facet to the partition. A partition kept as the registry row of another owner becomes an index
	 * object holding that owner before the owner enters it (see {@link #promoteWhenJoiningAnotherOwner}).
	 *
	 * @param entityPrimaryKey            the primary key of the entity being indexed
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the schema of the reference being inserted
	 * @param executor                    the mutation executor
	 * @param referenceTypeIndex          the `REFERENCED_ENTITY_TYPE` index of the reference
	 * @param partition                   the partition the reference belongs to
	 * @param referenceKey                the original reference key — used for facets and reference attribute lookup
	 * @param referencedPrimaryKey        the target primary key for type index mapping
	 * @param groupId                     the group primary key, or null if not grouped
	 * @param existingDataSupplierFactory factory to supply existing data needed for indexing
	 */
	static void referenceInsertPerComponent(
		int entityPrimaryKey,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull ReferencePartition partition,
		@Nonnull ReferenceKey referenceKey,
		int referencedPrimaryKey,
		@Nullable Integer groupId,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		advertiseInTypeIndex(
			entitySchema, referenceSchema, executor, referenceTypeIndex, partition.getPrimaryKey(),
			referenceKey, referencedPrimaryKey, existingDataSupplierFactory
		);
		// a partition kept as the registry row of another owner gains its second owner here, which takes an index
		// object holding that owner - the owner then enters the object as it enters any other
		final ReferencePartition target = partition instanceof final VirtualReferencePartition virtual ?
			promoteWhenJoiningAnotherOwner(
				executor, referenceSchema, referenceTypeIndex,
				requireWrittenVirtually(executor, referenceSchema, virtual, "referenceInsertPerComponent"),
				entityPrimaryKey
			) :
			partition;
		// partition-local: the owner's row and the owner's data replicated into the partition
		final boolean entityFirstIndexedInTargetIndex = switch (target) {
			case ReducedEntityIndex referenceIndex -> {
				final boolean firstIndexed = referenceIndex.insertPrimaryKeyIfMissing(entityPrimaryKey);
				// REI indexes are keyed per-reference so no duplicate refs can land here; always run the
				// full entity-level + reference-level population when the entity is freshly inserted
				if (firstIndexed) {
					// the registry of single-owner partitions follows the owner count before the owner's data is
					// replicated into the partition, so a partition that has just become a single-owner one has its
					// row while that data is written
					ownerAddedToPartition(referenceSchema, referenceTypeIndex, referenceIndex);
					indexAllExistingData(
						executor, referenceIndex,
						entitySchema, referenceSchema,
						referenceKey,
						entityPrimaryKey,
						true,
						existingDataSupplierFactory
					);
				}
				yield firstIndexed;
			}
			case VirtualReferencePartition virtual -> ownerEnteredVirtualPartition(
				executor, referenceSchema, referenceTypeIndex,
				requireWrittenVirtually(executor, referenceSchema, virtual, "referenceInsertPerComponent"),
				referenceKey, entityPrimaryKey, existingDataSupplierFactory
			);
		};
		// the owner-membership boundary the cross-entity facet trigger's reverse lookup is maintained from -
		// exactly the 0 -> 1 transition, for both index families, and for no other event; a promoted partition reports
		// the owners its index object holds, never the single owner its row named
		if (entityFirstIndexedInTargetIndex) {
			recordOwnerEnteredReducedIndex(
				executor, referenceSchema, target.getPrimaryKey(), target.getAllPrimaryKeys(), entityPrimaryKey
			);
		}
		// add facet to the partition
		addFacetToPartition(target, referenceSchema, referenceKey, groupId, entityPrimaryKey, executor);
	}

	/**
	 * Promotes a partition represented by the registry row of another owner - its first owner - which the entering
	 * owner is about to join (1 -> 2). A partition with two owners is an index object, so one is installed under the
	 * partition's primary key (see {@link EntityIndexLocalMutationExecutor#installPartitionObject}) and filled with what
	 * it holds of the first owner (see {@link #populatePartitionWithOwner}): read as the root mutation sees that owner,
	 * from the locales it had before the running root mutation, and written by an executor writing as the first owner
	 * that writes no registry (see {@link EntityIndexLocalMutationExecutor#isPartitionRegistryWritten()}) - the row
	 * holds the first owner's values already, and is dropped once the entering owner makes the partition a shared one.
	 *
	 * Nothing outside the partition learns of the first owner again: the referenced-type index advertised the
	 * partition and the membership of the reduced indexes recorded its owner when the first owner entered it.
	 *
	 * A partition without a row - one the entering owner brings into existence - and one whose row names the entering
	 * owner are returned as they are, for the virtual arm.
	 *
	 * @param executor           the mutation executor writing as the entering owner
	 * @param referenceSchema    the schema of the reference
	 * @param referenceTypeIndex the `REFERENCED_ENTITY_TYPE` index of the reference, carrying the registry
	 * @param partition          the virtual partition the owner enters
	 * @param entityPrimaryKey   the primary key of the entering owner
	 * @return the index object of the promoted partition holding its first owner, or the virtual partition when it is
	 * not promoted
	 * @throws GenericEvitaInternalError when the root mutation is finishing, or the index object cannot be installed
	 */
	@Nonnull
	private static ReferencePartition promoteWhenJoiningAnotherOwner(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull VirtualReferencePartition partition,
		int entityPrimaryKey
	) {
		final OptionalLong row = referenceTypeIndex.getVirtualReferencePartitionIndex()
			.getPartitionOwner(partition.getPrimaryKey());
		if (row.isEmpty()) {
			return partition;
		}
		final int firstOwner = NumberUtils.unpackHigh(row.getAsLong());
		if (firstOwner == entityPrimaryKey) {
			return partition;
		}
		final ReducedEntityIndex partitionIndex = executor.installPartitionObject(
			partition, "referenceInsertPerComponent"
		);
		populatePartitionWithOwner(executor.createExecutorOfOtherOwner(firstOwner), partitionIndex, referenceSchema);
		return partitionIndex;
	}

	/**
	 * Keeps the registry of single-owner partitions in step with a partition that has just gained an owner: a
	 * partition with its only owner now (0 -> 1) gets its row registered, one with its second owner now (1 -> 2) gets
	 * its row dropped. Any other owner count leaves the registry alone. Only partitions of a reference whose partitions
	 * may be virtual are concerned - see {@link VirtualReferencePartitionWriter}.
	 *
	 * @param referenceSchema    the schema of the partition's reference
	 * @param referenceTypeIndex the `REFERENCED_ENTITY_TYPE` index of the reference, carrying the registry
	 * @param partition          the partition that has just gained an owner
	 */
	private static void ownerAddedToPartition(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull ReferencePartition partition
	) {
		final Scope scope = referenceTypeIndex.getIndexKey().scope();
		if (!VirtualReferencePartitionWriter.isWrittenVirtually(referenceSchema, scope)) {
			return;
		}
		final int ownerCount = partition.size();
		if (ownerCount == 1) {
			VirtualReferencePartitionWriter.partitionEntered(
				referenceTypeIndex.getVirtualReferencePartitionIndex(),
				partition.getPrimaryKey(),
				partition.getAllPrimaryKeys().getFirst(),
				partition.getRepresentativeReferenceKey()
			);
		} else if (ownerCount == 2) {
			VirtualReferencePartitionWriter.partitionShared(
				referenceTypeIndex.getVirtualReferencePartitionIndex(), partition.getPrimaryKey()
			);
		}
	}

	/**
	 * Keeps the registry of single-owner partitions in step with a partition that has just lost an owner: a partition
	 * left without any owner (1 -> 0) gets its row dropped, its emptied index object retired and its primary key
	 * reserved for the root mutation, exactly as for a vacated row. A partition left with one owner (2 -> 1) is handed
	 * to the executor, which demotes it when it applies its changes - whether it is a single-owner one again is known
	 * only once the mutation has finished (see {@link VirtualReferencePartitionWriter#partitionLeftWithOneOwner}). Any
	 * other owner count leaves the registry alone. Only partitions of a reference whose partitions may be virtual are
	 * concerned - see {@link VirtualReferencePartitionWriter}.
	 *
	 * @param executor           the mutation executor
	 * @param referenceSchema    the schema of the partition's reference
	 * @param referenceTypeIndex the `REFERENCED_ENTITY_TYPE` index of the reference, carrying the registry
	 * @param partition          the partition that has just lost an owner
	 */
	private static void ownerRemovedFromPartition(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull ReferencePartition partition
	) {
		final Scope scope = referenceTypeIndex.getIndexKey().scope();
		if (!VirtualReferencePartitionWriter.isWrittenVirtually(referenceSchema, scope)) {
			return;
		}
		final int ownerCount = partition.size();
		if (ownerCount == 1) {
			executor.addPartitionLeftWithOneOwner(partition);
		}
		if (ownerCount != 0) {
			return;
		}
		VirtualReferencePartitionWriter.partitionVacated(
			referenceTypeIndex.getVirtualReferencePartitionIndex(), partition.getPrimaryKey()
		);
		// a single-owner partition is never kept as an index object, an emptied one neither - typically one the former
		// indexing for partitioning left, whose content of that indexing keeps it from the sweep of empty indexes; it
		// is retired and its primary key reserved as a vacated row's, so an owner entering the partition again within
		// the root mutation enters its row under the same primary key
		executor.retirePartitionObject(partition);
		executor.reserveVacatedPartition(partition);
	}

	/**
	 * Performs the group-component indexing of a reference insertion - the group family counterpart of
	 * {@link #referenceInsertPerComponent(int, EntitySchema, ReferenceSchemaContract, EntityIndexLocalMutationExecutor,
	 * ReferencedTypeEntityIndex, ReferencePartition, ReferenceKey, int, Integer, ExistingDataSupplierFactory)}.
	 *
	 * @param entityPrimaryKey            the primary key of the entity being indexed
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the schema of the reference being inserted
	 * @param executor                    the mutation executor
	 * @param groupTypeIndex              the `REFERENCED_GROUP_ENTITY_TYPE` index of the reference
	 * @param groupIndex                  the reduced group entity index of the group
	 * @param referenceKey                the original reference key — used for facets and reference attribute lookup
	 * @param referencedPrimaryKey        the target primary key for type index mapping (the group PK)
	 * @param groupId                     the group primary key, or null if not grouped
	 * @param existingDataSupplierFactory factory to supply existing data needed for indexing
	 */
	static void referenceInsertPerComponent(
		int entityPrimaryKey,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex groupTypeIndex,
		@Nonnull ReducedGroupEntityIndex groupIndex,
		@Nonnull ReferenceKey referenceKey,
		int referencedPrimaryKey,
		@Nullable Integer groupId,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		advertiseInTypeIndex(
			entitySchema, referenceSchema, executor, groupTypeIndex, groupIndex.getPrimaryKey(),
			referenceKey, referencedPrimaryKey, existingDataSupplierFactory
		);
		// group indexes need cardinality tracking — use two-arg version
		// `entityFirstIndexedInTargetIndex` is true only when this insert causes the entity to
		// enter this group reduced index for the first time (cardinality 0 -> 1); subsequent
		// references contributing to the same group still need per-reference indexing (facets,
		// reference attributes) but must skip entity-level data that was already populated
		final boolean entityFirstIndexedInTargetIndex =
			groupIndex.insertPrimaryKeyIfMissing(entityPrimaryKey, referenceKey.primaryKey())
				== CardinalityChange.BOUNDARY_CROSSED;
		indexAllExistingData(
			executor, groupIndex,
			entitySchema, referenceSchema,
			referenceKey,
			entityPrimaryKey,
			entityFirstIndexedInTargetIndex,
			existingDataSupplierFactory
		);
		// the owner-membership boundary - see the entity-family counterpart
		if (entityFirstIndexedInTargetIndex) {
			recordOwnerEnteredReducedIndex(
				executor, referenceSchema, groupIndex.getPrimaryKey(), groupIndex.getAllPrimaryKeys(), entityPrimaryKey
			);
		}
		// add facet to reduced index
		addFacetToIndex(
			groupIndex, referenceSchema, referenceKey, groupId, entityPrimaryKey, executor
		);
	}

	/**
	 * Registers a reduced index in the type index of its component and indexes the reference attributes there - the
	 * type-index half of a reference insertion, written for the reduced index's primary key whatever the index's form.
	 *
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the schema of the reference being inserted
	 * @param executor                    the mutation executor
	 * @param referenceTypeIndex          the type-level index of the component
	 * @param reducedIndexPrimaryKey      primary key of the reduced index (partition or group index)
	 * @param referenceKey                the original reference key — used for the reference attribute lookup
	 * @param referencedPrimaryKey        the target primary key for type index mapping (entity PK or group PK)
	 * @param existingDataSupplierFactory factory to supply existing data needed for indexing
	 */
	private static void advertiseInTypeIndex(
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		int reducedIndexPrimaryKey,
		@Nonnull ReferenceKey referenceKey,
		int referencedPrimaryKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		// register reduced index PK → referenced primary key mapping in the type index
		referenceTypeIndex.insertPrimaryKeyIfMissing(reducedIndexPrimaryKey, referencedPrimaryKey);

		// we access attributes and sortable compounds from the reference schema
		final ReferenceSchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(
				entitySchema, referenceSchema
			);

		// index all reference attributes to the reference type index
		final ExistingAttributeValueSupplier referenceAttributeValueSupplier = existingDataSupplierFactory
			.getNormalizedReferenceAttributeValueSupplier(referenceKey);

		executor.executeWithDifferentPrimaryKeyToIndex(
			(indexType, target) -> reducedIndexPrimaryKey,
			() -> referenceAttributeValueSupplier
				.getAttributeValues()
				.forEach(attributeValue -> AttributeIndexMutator.executeAttributeUpsert(
					executor,
					referenceSchema,
					attributeSchemaProvider,
					NO_EXISTING_VALUE_SUPPLIER,
					referenceTypeIndex,
					referenceTypeIndex,
					attributeValue.key(),
					Objects.requireNonNull(attributeValue.value()),
					false,
					false
				))
		);
	}

	/**
	 * Adds the facet of a reference to the partition - see {@link #addFacetToIndex}, which keeps facets out of every
	 * partition of a reference not indexed for partitioning. A virtual partition is a partition of such a reference,
	 * so it receives nothing.
	 *
	 * @param partition        the partition receiving the facet
	 * @param referenceSchema  the schema of the partition's reference
	 * @param referenceKey     identifies the specific referenced entity for the facet entry
	 * @param groupId          the group primary key for this facet, or `null` if no group is assigned
	 * @param entityPrimaryKey the primary key of the entity owning the reference
	 * @param executor         the mutation executor
	 */
	static void addFacetToPartition(
		@Nonnull ReferencePartition partition,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int entityPrimaryKey,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		switch (partition) {
			case ReducedEntityIndex referenceIndex -> addFacetToIndex(
				referenceIndex, referenceSchema, referenceKey, groupId, entityPrimaryKey, executor
			);
			// a reference whose partitions may be virtual is not indexed for partitioning, so its partitions hold no
			// facets - the global index alone received this one
			case VirtualReferencePartition virtual ->
				requireWrittenVirtually(executor, referenceSchema, virtual, "addFacetToPartition");
		}
	}

	/**
	 * Returns the virtual partition a write path met, provided the mutation writes the single-owner partitions of the
	 * partition's reference virtually: the partition belongs to the reference and either the reference's partitions
	 * may be virtual in the partition's scope - so the reference is not indexed for
	 * partitioning there and the partition holds nothing but what its registry row keeps - or the acquisition released
	 * the partition to a write taking content out of it as a row the reference left while it was indexed for filtering
	 * only (see {@link EntityIndexLocalMutationExecutor#isReleasedRowOfFormerIndexing}). Any other virtual partition on
	 * a write path means a read resolver leaked into it, which fails before anything is written.
	 *
	 * @param executor        the mutation executor
	 * @param referenceSchema the schema of the reference the write belongs to
	 * @param partition       the virtual partition the write path met
	 * @param writeSite       names the write path, for the error message
	 * @return the partition
	 * @throws GenericEvitaInternalError when the mutation does not write the partition virtually
	 */
	@Nonnull
	static VirtualReferencePartition requireWrittenVirtually(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull VirtualReferencePartition partition,
		@Nonnull String writeSite
	) {
		if (VirtualReferencePartitionWriter.isPartitionWrittenVirtually(executor, referenceSchema, partition)) {
			return partition;
		}
		throw ReferencePartitions.virtualPartitionOnWritePath(partition, writeSite);
	}

	/**
	 * Returns the target of a write only an index object takes - the prices and the entity attributes a partition of a
	 * reference indexed for partitioning replicates from its owner. A virtual partition is a partition of a reference
	 * indexed for filtering only and has no place for them, so meeting one here means the reference's indexing and its
	 * partitions disagree.
	 *
	 * @param target          the target of the write
	 * @param referenceSchema the schema of the reference the target belongs to, indexed for partitioning in the
	 *                        target's scope
	 * @param writeSite       names the write path, for the error message
	 * @return the target as an index object
	 * @throws GenericEvitaInternalError when the target is a virtual partition
	 */
	@Nonnull
	static EntityIndex requireIndexObject(
		@Nonnull IndexWriteTarget target,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String writeSite
	) {
		return switch (target) {
			case EntityIndex index -> index;
			case VirtualReferencePartition virtual -> throw new GenericEvitaInternalError(
				"The write path `" + writeSite + "` met virtual partition " + virtual.getPrimaryKey() + " (`" +
					virtual.getIndexKey() + "`) of reference `" + referenceSchema.getName() + "`, which is " +
					"indexed for partitioning in scope `" + virtual.getIndexKey().scope() + "` - a virtual partition " +
					"holds no partitioning content!"
			);
		};
	}

	/**
	 * Updates the global facet memberships for a reference removal.
	 * Call this once per row, regardless of how many indexed components are configured.
	 *
	 * @param entityPrimaryKey   the primary key of the entity being removed
	 * @param referenceSchema    the schema of the reference being removed
	 * @param globalIndex        the global entity index to remove the facet from
	 * @param referenceKey       the reference key identifying the reference
	 * @param executor           the mutation executor
	 */
	static void referenceRemovalGlobal(
		int entityPrimaryKey,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndex globalIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		removeFacetInIndex(globalIndex, referenceSchema, referenceKey, entityPrimaryKey, executor);
		// see referenceInsertGlobal - the removal is the same one-per-reference event, and costs the same maintenance
		executor.reportReferenceTouched(referenceSchema, globalIndex.getIndexKey().scope());
	}

	/**
	 * Performs the entity-component removal of a reference: un-advertises the partition in the type index and removes
	 * the reference attributes there, removes the owner and its data from the partition, and records the
	 * membership boundary.
	 *
	 * @param entityPrimaryKey            the primary key of the entity being removed
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the schema of the reference being removed
	 * @param executor                    the mutation executor
	 * @param referenceTypeIndex          the `REFERENCED_ENTITY_TYPE` index of the reference
	 * @param partition                   the partition the reference belongs to
	 * @param referenceKey                the original reference key — for attribute lookup
	 * @param referencedPrimaryKey        the target primary key for type index mapping
	 * @param existingDataSupplierFactory factory to supply existing data
	 */
	static void referenceRemovalPerComponent(
		int entityPrimaryKey,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull ReferencePartition partition,
		@Nonnull ReferenceKey referenceKey,
		int referencedPrimaryKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		unadvertiseFromTypeIndex(
			entitySchema, referenceSchema, executor, referenceTypeIndex, partition.getPrimaryKey(),
			referenceKey, referencedPrimaryKey, existingDataSupplierFactory
		);
		// partition-local: the owner's row and the owner's data replicated into the partition; the owners the
		// partition holds after the removal, `null` when the entity was not one of them
		final Bitmap ownersAfterRemoval = switch (partition) {
			case ReducedEntityIndex referenceIndex -> {
				if (!referenceIndex.removePrimaryKey(entityPrimaryKey)) {
					yield null;
				}
				removeAllExistingData(
					executor, referenceIndex,
					entitySchema, referenceSchema,
					referenceKey,
					entityPrimaryKey,
					true,
					existingDataSupplierFactory
				);
				// read before the registry follows: an emptied index object is retired there, and within a transaction
				// the retirement discards the layer of its owners, so a read after it would see the committed owners
				final Bitmap remainingOwners = referenceIndex.getAllPrimaryKeys();
				final Bitmap ownersLeft = remainingOwners.isEmpty() ? EmptyBitmap.INSTANCE : remainingOwners;
				// the owner's data is gone from the partition, the registry follows the owner count
				ownerRemovedFromPartition(executor, referenceSchema, referenceTypeIndex, referenceIndex);
				yield ownersLeft;
			}
			case VirtualReferencePartition virtual -> {
				ownerLeftVirtualPartition(
					executor, referenceTypeIndex,
					requireWrittenVirtually(executor, referenceSchema, virtual, "referenceRemovalPerComponent"),
					entityPrimaryKey
				);
				// a virtual partition has one owner, so it holds none once that owner has left - not the owner its
				// handle still names
				yield EmptyBitmap.INSTANCE;
			}
		};
		// the symmetric 1 -> 0 boundary; see the insert counterpart
		if (ownersAfterRemoval != null) {
			recordOwnerLeftReducedIndex(
				executor, referenceSchema, partition.getPrimaryKey(), ownersAfterRemoval, entityPrimaryKey
			);
		}
	}

	/**
	 * Withdraws a surplus row from a partition shared by forbidden duplicates. The type index counts rows.
	 * The partition counts owners, so its owner, replicated entity data and other facets must stay in place.
	 *
	 * @param owner primary key of the entity being repaired
	 * @param schema reference schema forbidding duplicates
	 * @param executor current index writer
	 * @param typeIndex reference type index tracking the partition
	 * @param partition partition shared by the removed row and its surviving siblings
	 * @param key exact key of the removed row
	 * @param factory supplier of the stored row's attribute values
	 * @param survivors remaining live rows to the same target
	 * @param removeFacet whether the removed row was the last one in its facet group
	 */
	static void removeSurplusReference(
		int owner,
		@Nonnull ReferenceSchemaContract schema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex typeIndex,
		@Nonnull ReferencePartition partition,
		@Nonnull ReferenceKey key,
		@Nonnull ExistingDataSupplierFactory factory,
		@Nonnull List<ReferenceContract> survivors,
		boolean removeFacet
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		unadvertiseFromTypeIndex(
			entitySchema, schema, executor, typeIndex, partition.getPrimaryKey(), key, key.primaryKey(), factory
		);
		if (removeFacet && partition instanceof ReducedEntityIndex index) {
			removeFacetInIndex(index, schema, key, owner, executor);
		}
		final IndexWriteTarget target = toWriteTarget(executor, schema, partition, "removeSurplusReference");
		final ReferenceSchemaAttributeAndCompoundSchemaProvider provider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(entitySchema, schema);
		// The representative key would resolve to the first row, which can be the survivor.
		final ExistingAttributeValueSupplier values = factory.getNormalizedReferenceAttributeValueSupplier(key);
		values.getAttributeValues().forEach(attribute -> {
			final int scale = provider.getAttributeSchema(attribute.key().attributeName()).getIndexedDecimalPlaces();
			final Serializable value = NumberUtils.normalizeForIndexing(
				Objects.requireNonNull(attribute.value()), scale
			);
			for (final ReferenceContract survivor : survivors) {
				final AttributeValue other = survivor.getAttributeValue(attribute.key()).orElse(null);
				if (other != null && other.exists() && Objects.deepEquals(
					NumberUtils.normalizeForIndexing(Objects.requireNonNull(other.value()), scale), value
				)) {
					return;
				}
			}
			AttributeIndexMutator.executeAttributeRemoval(
				executor, schema, provider, values, target, target, attribute.key(), false, false
			);
		});
	}

	/**
	 * Brings an owner into a partition represented by its registry row only - the virtual arm of the partition-local
	 * half of a reference insertion. Three cases, by the partition's row:
	 *
	 * - **no row** - the partition is new, or its last owner left it within the running root mutation, and the owner
	 *   is its first one (0 -> 1): the row is registered for the owner first, as the materialized arm registers it
	 *   before the owner's data is replicated, and filled with what a partition of a reference indexed for filtering
	 *   holds of its owner (see {@link #populateFilteringPartitionWithOwner}) - from the locales the owner had before
	 *   the running mutation, which its own finalization moves to the locales it has after it, exactly as it moves
	 *   every other partition of the owner;
	 * - **a row of the owner** - the owner is in the partition already, through another reference of the same key, and
	 *   nothing is written, as the materialized arm writes nothing for an owner the partition holds;
	 * - **a row of another owner** - never: a partition gaining its second owner is promoted to an index object before
	 *   the owner enters it (see {@link #promoteWhenJoiningAnotherOwner}), so meeting one here is refused.
	 *
	 * @param executor                    the mutation executor writing as the owner
	 * @param referenceSchema             the schema of the reference
	 * @param referenceTypeIndex          the `REFERENCED_ENTITY_TYPE` index of the reference, carrying the registry
	 * @param partition                   the virtual partition the owner enters, naming the owner when it has no row
	 * @param referenceKey                the reference key whose attributes are replicated into the partition
	 * @param entityPrimaryKey            the primary key of the owner
	 * @param existingDataSupplierFactory factory supplying the owner's existing data
	 * @return TRUE when the owner entered the partition, FALSE when the partition held it already
	 * @throws GenericEvitaInternalError when the partition's row names another owner, or the handle of a partition
	 *                                   without a row names another owner than the entering one
	 */
	private static boolean ownerEnteredVirtualPartition(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull VirtualReferencePartition partition,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final int partitionPrimaryKey = partition.getPrimaryKey();
		final VirtualReferencePartitionIndex registry = referenceTypeIndex.getVirtualReferencePartitionIndex();
		final OptionalLong row = registry.getPartitionOwner(partitionPrimaryKey);
		if (row.isPresent()) {
			final int rowOwner = NumberUtils.unpackHigh(row.getAsLong());
			if (rowOwner == entityPrimaryKey) {
				return false;
			}
			throw new GenericEvitaInternalError(
				"Entity " + entityPrimaryKey + " enters partition " + partitionPrimaryKey + " `" +
					partition.getIndexKey() + "` owned by entity " + rowOwner + " only without promoting it - a " +
					"partition gaining its second owner must be an index object!"
			);
		}
		isPremiseValid(
			partition.ownerPrimaryKey() == entityPrimaryKey,
			() -> "Partition " + partitionPrimaryKey + " `" + partition.getIndexKey() + "` has no row, but its " +
				"handle names entity " + partition.ownerPrimaryKey() + " rather than the entering entity " +
				entityPrimaryKey + "!"
		);
		// the row first - the population below writes every value into it, and only into a row of the owner
		VirtualReferencePartitionWriter.partitionEntered(
			registry, partitionPrimaryKey, entityPrimaryKey, partition.getRepresentativeReferenceKey()
		);
		populateFilteringPartitionWithOwner(
			executor, partition, referenceSchema,
			new RepresentativeReferenceKey(
				referenceKey, partition.getRepresentativeReferenceKey().representativeAttributeValues()
			),
			true, existingDataSupplierFactory
		);
		return true;
	}

	/**
	 * Takes the last owner out of a partition represented by its registry row only - the virtual arm of the
	 * partition-local half of a reference removal (1 -> 0). The row is dropped together with every sort value and
	 * chain predecessor the registry holds of the partition, and the primary key is reserved for an owner entering a
	 * partition of the same key within the running root mutation, as the materialized arm leaves its emptied index
	 * object in place until the root mutation sweeps it.
	 *
	 * @param executor           the mutation executor writing as the owner
	 * @param referenceTypeIndex the `REFERENCED_ENTITY_TYPE` index of the reference, carrying the registry
	 * @param partition          the virtual partition the owner leaves
	 * @param entityPrimaryKey   the primary key of the owner
	 * @throws GenericEvitaInternalError when the partition has no row, or its row names another owner
	 */
	private static void ownerLeftVirtualPartition(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		@Nonnull VirtualReferencePartition partition,
		int entityPrimaryKey
	) {
		final int partitionPrimaryKey = partition.getPrimaryKey();
		final VirtualReferencePartitionIndex registry = referenceTypeIndex.getVirtualReferencePartitionIndex();
		final OptionalLong row = registry.getPartitionOwner(partitionPrimaryKey);
		isPremiseValid(
			row.isPresent() && NumberUtils.unpackHigh(row.getAsLong()) == entityPrimaryKey,
			() -> "Entity " + entityPrimaryKey + " leaves partition " + partitionPrimaryKey + " `" +
				partition.getIndexKey() + "`, whose registry row " +
				(row.isPresent() ? "names entity " + NumberUtils.unpackHigh(row.getAsLong()) : "does not exist") +
				" - only the only owner of a partition without an index object can leave it!"
		);
		VirtualReferencePartitionWriter.partitionVacated(registry, partitionPrimaryKey);
		executor.reserveVacatedPartition(partition);
	}

	/**
	 * Performs the group-component removal of a reference - the group family counterpart of
	 * {@link #referenceRemovalPerComponent(int, EntitySchema, ReferenceSchemaContract,
	 * EntityIndexLocalMutationExecutor, ReferencedTypeEntityIndex, ReferencePartition, ReferenceKey, int,
	 * ExistingDataSupplierFactory)}.
	 *
	 * @param entityPrimaryKey            the primary key of the entity being removed
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the schema of the reference being removed
	 * @param executor                    the mutation executor
	 * @param groupTypeIndex              the `REFERENCED_GROUP_ENTITY_TYPE` index of the reference
	 * @param groupIndex                  the reduced group entity index of the group
	 * @param referenceKey                the original reference key — for attribute lookup
	 * @param referencedPrimaryKey        the target primary key for type index mapping (the group PK)
	 * @param existingDataSupplierFactory factory to supply existing data
	 */
	static void referenceRemovalPerComponent(
		int entityPrimaryKey,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex groupTypeIndex,
		@Nonnull ReducedGroupEntityIndex groupIndex,
		@Nonnull ReferenceKey referenceKey,
		int referencedPrimaryKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		unadvertiseFromTypeIndex(
			entitySchema, referenceSchema, executor, groupTypeIndex, groupIndex.getPrimaryKey(),
			referenceKey, referencedPrimaryKey, existingDataSupplierFactory
		);
		// group indexes need cardinality tracking — use two-arg version
		// `entityFullyRemovedFromTargetIndex` is true only when this removal causes the entity
		// to leave this group reduced index entirely (cardinality 1 -> 0); earlier removals on
		// the same (entity, RGEI) pair still need per-reference cleanup (facets, reference
		// attributes) but must skip entity-level data that other references still rely on
		final boolean entityFullyRemovedFromTargetIndex =
			groupIndex.removePrimaryKey(entityPrimaryKey, referenceKey.primaryKey())
				== CardinalityChange.BOUNDARY_CROSSED;
		removeAllExistingData(
			executor, groupIndex,
			entitySchema, referenceSchema,
			referenceKey,
			entityPrimaryKey,
			entityFullyRemovedFromTargetIndex,
			existingDataSupplierFactory
		);
		// the symmetric 1 -> 0 boundary; see the insert counterpart
		if (entityFullyRemovedFromTargetIndex) {
			recordOwnerLeftReducedIndex(
				executor, referenceSchema, groupIndex.getPrimaryKey(), groupIndex.getAllPrimaryKeys(), entityPrimaryKey
			);
		}
	}

	/**
	 * Un-advertises a reduced index in the type index of its component and removes the reference attributes there -
	 * the type-index half of a reference removal, written for the reduced index's primary key whatever the index's
	 * form.
	 *
	 * @param entitySchema                the entity schema
	 * @param referenceSchema             the schema of the reference being removed
	 * @param executor                    the mutation executor
	 * @param referenceTypeIndex          the type-level index of the component
	 * @param reducedIndexPrimaryKey      primary key of the reduced index (partition or group index)
	 * @param referenceKey                the original reference key — for attribute lookup
	 * @param referencedPrimaryKey        the target primary key for type index mapping (entity PK or group PK)
	 * @param existingDataSupplierFactory factory to supply existing data
	 */
	private static void unadvertiseFromTypeIndex(
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferencedTypeEntityIndex referenceTypeIndex,
		int reducedIndexPrimaryKey,
		@Nonnull ReferenceKey referenceKey,
		int referencedPrimaryKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		// Remove reduced index PK → referenced primary key mapping from the type index. This is unconditional
		// and it happens FIRST, which is what `ReducedIndexMembership#ownerRemoved` relies on: the counter
		// behind it drops the index from the reference's advertisement on the 1 -> 0 crossing, in the same
		// synchronous step in which the membership map forgets it below, so `covered ∪ residual == advertised`
		// holds across the removal. Deferring or conditioning this un-advertise would leave an advertised index
		// in neither of that map's sets - a reduced index the cross-entity facet trigger then never visits.
		referenceTypeIndex.removePrimaryKey(reducedIndexPrimaryKey, referencedPrimaryKey);

		// we access attributes and sortable compounds from the reference schema
		final ReferenceSchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(
				entitySchema, referenceSchema
			);

		// remove all reference attributes from the reference type index
		final ExistingAttributeValueSupplier referenceAttributeValueSupplier = existingDataSupplierFactory
			.getNormalizedReferenceAttributeValueSupplier(referenceKey);
		executor.executeWithDifferentPrimaryKeyToIndex(
			(indexType, target) -> reducedIndexPrimaryKey,
			() -> referenceAttributeValueSupplier
				.getAttributeValues()
				.forEach(attributeValue -> AttributeIndexMutator.executeAttributeRemoval(
					executor,
					referenceSchema,
					attributeSchemaProvider,
					referenceAttributeValueSupplier,
					referenceTypeIndex,
					referenceTypeIndex,
					attributeValue.key(),
					false,
					false
				))
		);
	}

	/**
	 * Resolves the faceted reference schema for a target index.
	 *
	 * @param index target index
	 * @param referenceSchema schema to reuse if its name matches the reference supplying the facet or the index
	 * @param referenceKey identifies the reference supplying the facet
	 * @param scope scope of the target index
	 * @param executor provides schema access
	 * @return the faceted schema, or null if the index keeps no facets or the reference is not faceted in the scope
	 */
	@Nullable
	private static ReferenceSchemaContract getFacetedSchema(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Scope scope,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		if (!shouldIndexFacetToTargetIndex(index, referenceSchema, scope, executor)) {
			return null;
		}
		final ReferenceSchemaContract facetSchema = getReferenceSchemaFor(referenceKey, referenceSchema, executor);
		return facetSchema.isFacetedInScope(scope) ? facetSchema : null;
	}

	/**
	 * Updates facet memberships for an incoming row when both of the following conditions hold:
	 *
	 * 1. The target index should receive facet data for this reference (governed by
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} for reduced indexes; always `true` for the
	 * global entity index).
	 * 2. The reference schema marks the reference as faceted in the index's scope.
	 *
	 * @param index              the target entity index (global or reduced)
	 * @param referenceSchema    the schema of the reference; used to check faceting and schema name resolution
	 * @param referenceKey       identifies the specific referenced entity for the facet entry
	 * @param groupId            the group primary key for this facet, or `null` if no group is assigned
	 * @param entityPrimaryKey   the primary key of the entity owning the reference
	 * @param executor           the mutation executor; used for schema look-ups and scope access
	 */
	static void addFacetToIndex(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int entityPrimaryKey,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		final Scope scope = index.getIndexKey().scope();
		final ReferenceSchemaContract facetSchema =
			getFacetedSchema(index, referenceSchema, referenceKey, scope, executor);
		if (facetSchema != null) {
			if (facetSchema.getCardinality().allowsDuplicates()) {
				upsertDuplicateFacetGroup(index, referenceSchema, referenceKey, groupId, entityPrimaryKey, executor);
				return;
			}
			// evaluate facet expression if one exists — skip facet add when expression returns false
			final FacetExpressionTrigger trigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
			final boolean shouldBeIndexed = trigger == null || trigger.evaluate(
				entityPrimaryKey, referenceKey,
				executor.getContainerAccessor(), executor.getSchemaResolver(),
				scope
			);
			if (shouldBeIndexed) {
				index.addFacet(referenceSchema, referenceKey, groupId, entityPrimaryKey);
			}
		}
	}

	/**
	 * For a reference without duplicates, atomically replaces an existing facet entry's group in `index`.
	 * The entry is removed from its stored group and re-added with the new `groupId`.
	 *
	 * This method is a no-op when the reference schema does not mark the reference as faceted in the index's scope,
	 * or when the target index is an {@link AbstractReducedEntityIndex} for a different reference schema that is not
	 * configured for {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}.
	 *
	 * During cross-reference propagation, the facet may have already been added with the new group by
	 * direct processing (e.g. via {@link #referenceInsertPerComponent}). In that case, the storage-derived
	 * old group is stale and the facet does not exist in the old group bucket. The method handles this
	 * gracefully by checking facet presence before removal.
	 *
	 * For a reference that allows duplicates, it preserves groups supported by live siblings.
	 *
	 * @param entityPrimaryKey the primary key of the entity owning the reference
	 * @param index            the target entity index (global or reduced)
	 * @param referenceSchema  the schema of the reference; used to check faceting
	 * @param referenceKey     identifies the specific referenced entity
	 * @param groupId          the new group primary key to assign
	 * @param executor         the mutation executor; used for reading the existing reference and schema access
	 */
	static void setFacetGroupInIndex(
		int entityPrimaryKey,
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull Integer groupId,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		final Scope scope = index.getIndexKey().scope();
		final ReferenceSchemaContract facetSchema =
			getFacetedSchema(index, referenceSchema, referenceKey, scope, executor);
		if (facetSchema != null) {
			if (facetSchema.getCardinality().allowsDuplicates()) {
				upsertDuplicateFacetGroup(index, referenceSchema, referenceKey, groupId, entityPrimaryKey, executor);
				return;
			}
			// evaluate facet expression if one exists — apply decision matrix for group change
			final FacetExpressionTrigger trigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
			if (trigger != null) {
				final boolean nowFaceted = trigger.evaluate(
					entityPrimaryKey, referenceKey, executor.getContainerAccessor(), executor.getSchemaResolver(),
					scope
				);
				applyFacetDecisionMatrix(
					index, referenceSchema, referenceKey, groupId, entityPrimaryKey, nowFaceted
				);
			} else {
				// no expression — unconditionally move the facet to the new group
				applyFacetDecisionMatrix(
					index, referenceSchema, referenceKey, groupId, entityPrimaryKey, true
				);
			}
		}
	}

	/**
	 * Adds the edited row's group if its condition holds, keeps groups supported by other live rows,
	 * and removes unsupported groups.
	 *
	 * @param index target index
	 * @param indexSchema schema used to write the facet
	 * @param referenceKey key of the edited row
	 * @param groupId edited row's group, or null for an ungrouped row
	 * @param owner primary key of the owner
	 * @param executor provides stored rows and facet triggers
	 */
	private static void upsertDuplicateFacetGroup(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract indexSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int owner,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		final Scope scope = index.getIndexKey().scope();
		final FacetExpressionTrigger trigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
		final ReferenceContract storedRow = executor.getReferencesStoragePart()
			.findReferenceIncludingDropped(referenceKey);
		final Set<Integer> groups = collectFacetGroups(executor, referenceKey, row -> row != storedRow);
		// With a trigger, keep sibling groups already present. The deferred pass removes groups without
		// a qualifying row.
		final Set<Integer> incoming = trigger == null || trigger.evaluate(
			owner, storedRow == null ? referenceKey : storedRow.getReferenceKey(),
			executor.getContainerAccessor(), executor.getSchemaResolver(), scope
		) ? Collections.singleton(groupId) : Set.of();
		groups.addAll(incoming);
		reconcileFacetGroups(index, indexSchema, referenceKey, owner, groups, trigger == null ? groups : incoming);
	}

	/**
	 * Removes facet groups unsupported by the rows that survive this withdrawal.
	 *
	 * @param index target index
	 * @param referenceSchema schema used to write the facet
	 * @param referenceKey exact key of the row being withdrawn
	 * @param entityPrimaryKey primary key of the owner
	 * @param executor provides stored rows and defers conditional evaluation
	 * @param scope scope of the target index
	 */
	private static void removeDuplicateFacetGroups(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull Scope scope
	) {
		final ReferenceContract removedRow = executor.getReferencesStoragePart()
			.findReferenceOrThrowException(referenceKey);
		final Set<Integer> groups = collectFacetGroups(executor, referenceKey, row -> row != removedRow);
		reconcileFacetGroups(index, referenceSchema, referenceKey, entityPrimaryKey, groups, Set.of());
		if (!groups.isEmpty() && index instanceof GlobalEntityIndex globalIndex &&
			!executor.getContainerAccessor().isEntityRemovedEntirely() &&
			executor.getTriggerFor(referenceKey.referenceName(), scope) != null) {
			executor.deferFacetExpressionReEvaluation(globalIndex, entityPrimaryKey, referenceKey);
		}
	}

	/**
	 * Collects the groups supplied by selected live rows of one target.
	 *
	 * @param executor source of the stored rows
	 * @param target facet target to scan
	 * @param include selects which live rows supply groups
	 * @return the supported groups, including null for an ungrouped row
	 */
	@Nonnull
	private static Set<Integer> collectFacetGroups(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey target,
		@Nonnull Predicate<ReferenceContract> include
	) {
		final ReferencesStoragePart storage = executor.getReferencesStoragePart();
		final ReferenceContract[] rows = storage.getReferences();
		final Set<Integer> groups = new HashSet<>();
		final int start = storage.findReferenceGroupStart(target.referenceName(), target.primaryKey());
		for (int i = start; i < rows.length; i++) {
			final ReferenceContract row = rows[i];
			if (!target.equalsInGeneral(row.getReferenceKey())) {
				break;
			}
			if (row.exists() && include.test(row)) {
				groups.add(
					row.getGroup().filter(Droppable::exists).map(GroupEntityReference::getPrimaryKey).orElse(null)
				);
			}
		}
		return groups;
	}

	/**
	 * Removes unsupported memberships and adds memberships in the supplied groups.
	 *
	 * @param index global or reduced index receiving the update
	 * @param indexSchema schema of the index's reference
	 * @param key target whose memberships are updated
	 * @param owner primary key of the affected entity
	 * @param groups groups to retain, including null for an ungrouped row
	 * @param groupsToAdd groups whose memberships may be added
	 */
	private static void reconcileFacetGroups(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract indexSchema,
		@Nonnull ReferenceKey key,
		int owner,
		@Nonnull Set<Integer> groups,
		@Nonnull Set<Integer> groupsToAdd
	) {
		final FacetReferenceIndex facets = index.getFacetingEntities().get(key.referenceName());
		if (facets != null) {
			for (final Integer group : facets.getGroupsOfFacet(key.primaryKey())) {
				if (!groups.contains(group) && isFacetPresentInGroup(index, key, group, owner)) {
					index.removeFacet(indexSchema, key, group, owner);
				}
			}
		}
		for (final Integer group : groupsToAdd) {
			if (!isFacetPresentInGroup(index, key, group, owner)) {
				index.addFacet(indexSchema, key, group, owner);
			}
		}
	}

	/**
	 * Applies the facet was/now decision matrix, handling both facet presence changes **and** group transitions
	 * in a single method. Every facet operation inherently involves a group (or `null` for ungrouped), and every
	 * group change may affect whether the facet should exist at all — so both concerns are handled together.
	 *
	 * Decision matrix:
	 *
	 * | Was faceted? | Now faceted? | In target group? | Action                              |
	 * |--------------|--------------|------------------|-------------------------------------|
	 * | yes          | no           | —                | Remove from current group           |
	 * | no           | yes          | —                | Add with target group               |
	 * | yes          | yes          | yes              | no-op                               |
	 * | yes          | yes          | no               | Move (remove current + add target)  |
	 * | no           | no           | —                | no-op                               |
	 *
	 * @param index              the target entity index
	 * @param referenceSchema    the reference schema
	 * @param referenceKey       the reference key
	 * @param targetGroupId      the group the facet should end up in (null for ungrouped)
	 * @param entityPrimaryKey   the entity PK
	 * @param nowFaceted         result of the expression evaluation
	 */
	static void applyFacetDecisionMatrix(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer targetGroupId,
		int entityPrimaryKey,
		boolean nowFaceted
	) {
		// Fast path for the overwhelmingly common steady state - the facet is already exactly where it
		// belongs. Presence in the target bucket implies the facet is present at all, so this is precisely
		// the `was && now && in target group` no-op below, reached without the scan over every group of the
		// reference that `wasFaceted` performs. It matters because the deferred re-evaluation applies this
		// matrix once per (faceted reference, reduced index) pair on every relevant mutation, and nearly
		// every one of those is a no-op.
		if (nowFaceted && isFacetPresentInGroup(index, referenceKey, targetGroupId, entityPrimaryKey)) {
			return;
		}
		final boolean wasFaceted = wasFaceted(index, referenceKey, entityPrimaryKey);
		if (wasFaceted && !nowFaceted) {
			// was faceted, now not — remove from whichever group it currently resides in
			removeFromCurrentGroup(index, referenceSchema, referenceKey, entityPrimaryKey);
		} else if (!wasFaceted && nowFaceted) {
			// was not faceted, now is — add under target group
			index.addFacet(referenceSchema, referenceKey, targetGroupId, entityPrimaryKey);
		} else if (wasFaceted && !isFacetPresentInGroup(index, referenceKey, targetGroupId, entityPrimaryKey)) {
			// was faceted, still faceted, but in a different group — move to target group
			removeFromCurrentGroup(index, referenceSchema, referenceKey, entityPrimaryKey);
			index.addFacet(referenceSchema, referenceKey, targetGroupId, entityPrimaryKey);
		}
		// was==now and already in target group → no-op
	}

	/**
	 * Re-evaluates facet expressions affected by a change that can add memberships.
	 *
	 * @param globalIndex global index of the owner's scope
	 * @param executor provides reference storage and schema access
	 * @param entityPrimaryKey primary key of the owner
	 * @param triggerRelevancePredicate selects triggers that depend on the changed data
	 */
	static void reEvaluateFacetExpressionsInAllIndexes(
		@Nonnull EntityIndex globalIndex,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		int entityPrimaryKey,
		@Nonnull Predicate<FacetExpressionTrigger> triggerRelevancePredicate
	) {
		reEvaluateFacetExpressionsInAllIndexes(
			globalIndex, executor, entityPrimaryKey, triggerRelevancePredicate, false
		);
	}

	/**
	 * Re-evaluates facet expressions for all references of the owning entity on **both** the
	 * {@link EntityIndex global index} and all applicable {@link ReducedEntityIndex} instances. Used from
	 * all deferred facet re-evaluation call sites to keep both index levels consistent.
	 *
	 * For a relevant trigger, evaluates the stored rows and updates the global index before the owner's reduced
	 * indexes for each target it processes. Duplicate rows to the same target contribute their qualifying groups
	 * together.
	 * A reduced index configured for partitioning holds all the owner's facets, as populated by
	 * {@link #indexAllFacets}. An incoming conditional facet whose expression needs its stored row is
	 * skipped during insertion. The deferred pass is the only writer on that path, so it must reach
	 * the reduced indexes of the owner's other references as well.
	 *
	 * A partition the owner belongs to through a reference that was indexed for filtering only when the owner
	 * entered it may still be a registry row after the reference is configured for partitioning. The pass skips that
	 * row for withdrawals or when no facet qualifies. Otherwise it throws
	 * {@link ReferencePartitionReindexRequiredException}.
	 *
	 * @param globalIndex               the global entity index (must be a global-scoped index)
	 * @param executor                  the mutation executor; provides references storage and schema access
	 * @param entityPrimaryKey          the primary key of the entity owning the references
	 * @param triggerRelevancePredicate predicate that returns `true` when a trigger depends on the changed data
	 * @param withdrawing               whether a row withdrawal queued this pass, so registry rows are skipped
	 */
	static void reEvaluateFacetExpressionsInAllIndexes(
		@Nonnull EntityIndex globalIndex,
		@Nonnull EntityIndexLocalMutationExecutor executor,
		int entityPrimaryKey,
		@Nonnull Predicate<FacetExpressionTrigger> triggerRelevancePredicate,
		boolean withdrawing
	) {
		final Scope scope = globalIndex.getIndexKey().scope();
		final ReferencesStoragePart referencesStoragePart = executor.getReferencesStoragePart();

		ReferenceKey lastDuplicateTarget = null;
		ReferenceSchemaContract cachedSchema = null;
		FacetExpressionTrigger cachedTrigger = null;
		boolean cachedTriggerResolved = false;
		// every reduced index the owner belongs to, resolved lazily on the first reference that actually
		// needs it - the majority of invocations find no relevant trigger at all and must not pay for the
		// traversal
		List<OwnerReducedIndex> ownerReducedIndexes = null;
		for (final ReferenceContract reference : referencesStoragePart.getReferences()) {
			if (!reference.exists()) {
				continue;
			}
			final ReferenceKey referenceKey = reference.getReferenceKey();
			// cache schema and trigger lookups across consecutive references of the same type
			// (references are sorted by name in storage part)
			if (cachedSchema == null || !cachedSchema.getName().equals(referenceKey.referenceName())) {
				cachedSchema = executor.getEntitySchema()
					.getReferenceOrThrowException(referenceKey.referenceName());
				cachedTriggerResolved = false;
			}
			if (!cachedSchema.isFacetedInScope(scope)) {
				continue;
			}
			if (!cachedTriggerResolved) {
				cachedTrigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
				cachedTriggerResolved = true;
			}
			if (cachedTrigger == null || !triggerRelevancePredicate.test(cachedTrigger)) {
				continue;
			}
			final Set<Integer> groups;
			final boolean nowFaceted;
			final Integer groupId;
			if (cachedSchema.getCardinality().allowsDuplicates()) {
				if (referenceKey.equalsInGeneral(lastDuplicateTarget)) {
					continue;
				}
				lastDuplicateTarget = referenceKey;
				final FacetExpressionTrigger trigger = cachedTrigger;
				groups = collectFacetGroups(executor, referenceKey, sibling -> trigger.evaluate(
					entityPrimaryKey, sibling.getReferenceKey(), executor.getContainerAccessor(),
					executor.getSchemaResolver(), scope
				));
				nowFaceted = !groups.isEmpty();
				groupId = null;
				reconcileFacetGroups(globalIndex, cachedSchema, referenceKey, entityPrimaryKey, groups, groups);
			} else {
				groups = null;
				nowFaceted = cachedTrigger.evaluate(
					entityPrimaryKey, referenceKey, executor.getContainerAccessor(), executor.getSchemaResolver(),
					scope
				);
				groupId = reference.getGroup()
					.filter(Droppable::exists)
					.map(GroupEntityReference::getPrimaryKey)
					.orElse(null);
				applyFacetDecisionMatrix(
					globalIndex, cachedSchema, referenceKey, groupId, entityPrimaryKey, nowFaceted
				);
			}

			// Include every partition to pick up conditional facets skipped at insertion, as described above.
			if (ownerReducedIndexes == null) {
				// memoized on the executor for the whole deferred phase - every action queued for this
				// entity resolves the same set, and re-walking the references per action is quadratic
				ownerReducedIndexes = executor.getOrComputeOwnerReducedIndexes(
					() -> collectOwnerReducedIndexes(executor, scope)
				);
			}
			for (int i = 0; i < ownerReducedIndexes.size(); i++) {
				final OwnerReducedIndex ownerIndex = ownerReducedIndexes.get(i);
				switch (ownerIndex.index()) {
					case EntityIndex index -> {
						if (groups == null) {
							applyFacetDecisionMatrix(
								index, ownerIndex.indexSchema(), referenceKey, groupId, entityPrimaryKey, nowFaceted
							);
						} else {
							reconcileFacetGroups(
								index, ownerIndex.indexSchema(), referenceKey, entityPrimaryKey, groups, groups
							);
						}
					}
					// a row of the former indexing holds no facet - a facet leaving it or staying out of it leaves it
					// as it is, a facet entering it has no place there
					case VirtualReferencePartition row -> {
						if (nowFaceted && !withdrawing) {
							throw new ReferencePartitionReindexRequiredException(
								executor.getEntityType(), row.getRepresentativeReferenceKey().referenceName(),
								row.getIndexKey().scope()
							);
						}
					}
				}
			}
		}
	}

	/**
	 * Records that an owner entity has entered a reduced index, into the reverse lookup that the cross-entity
	 * conditional-facet trigger and reference index selection consult instead of walking every reduced index of
	 * the collection.
	 *
	 * Maintained for every reference that advertises reduced indexes in the scope — see
	 * {@link ReducedIndexMembership#isMaintainedFor}, which is the same gate
	 * `EntityCollection#rebuildReducedIndexMembership` applies at load. The two must agree: a reference skipped
	 * at load and maintained on write would carry a lookup whose contents begin at an arbitrary moment in its
	 * life, which is why the decision lives in one place rather than being restated here.
	 *
	 * A reference whose components are *lowered* does have a slice, built while it was still maintained, and it
	 * must not be trusted if the reference is raised again. Nothing is done about that here: the gate reads the
	 * schema and nothing else, so maintenance can only ever stop at a **schema change**, and that is where such a
	 * lookup is dropped — `EntityCollection#discardUnmaintainedReducedIndexMemberships`, hung off `exchangeSchema`
	 * so that a reflected reference resolved without passing through `updateSchema` is covered too. Keeping the
	 * write path free of that removal is deliberate: it costs a lookup per reference write, and a structural
	 * removal from a transactional map is work worth confining to a rare, discrete event.
	 *
	 * The boundary is type-index-level state: it is described by the reduced index's primary key and owners alone,
	 * never by the index object, so it applies to a partition whatever its form and to the group family alike.
	 *
	 * @param executor               the mutation executor, which owns the global index the lookup hangs off
	 * @param referenceSchema        schema of the reference whose reduced index was joined
	 * @param reducedIndexPrimaryKey primary key of the reduced index the owner entered
	 * @param reducedIndexOwners     the owners of that reduced index, the owner included
	 * @param entityPrimaryKey       primary key of the owner entity
	 */
	private static void recordOwnerEnteredReducedIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		int reducedIndexPrimaryKey,
		@Nonnull Bitmap reducedIndexOwners,
		int entityPrimaryKey
	) {
		final Scope scope = executor.getScope();
		if (isReducedIndexMembershipUnmaintained(referenceSchema, scope)) {
			return;
		}
		final GlobalEntityIndex globalIndex = resolveGlobalIndex(executor, scope);
		ReducedIndexMembership membership =
			globalIndex.getReducedIndexMembership(referenceSchema.getName());
		if (membership == null) {
			membership = globalIndex.getOrCreateReducedIndexMembership(referenceSchema.getName());
			seedFromAdvertisedIndexes(executor, referenceSchema, scope, membership);
		}
		membership.ownerAdded(reducedIndexPrimaryKey, entityPrimaryKey, reducedIndexOwners);
	}

	/**
	 * Tells whether the reverse lookup of this reference is **not** kept current in this scope — the bail-out both
	 * maintenance boundaries open with.
	 *
	 * Stated negatively because that is the only way either call site asks it: a reference advertising no reduced
	 * index has nothing to record, and the boundary returns at once. It reads the schema and nothing else, which is
	 * what makes maintenance stoppable only at a schema change — see {@link #recordOwnerEnteredReducedIndex} for
	 * where a lookup nothing maintains any more is dropped.
	 *
	 * The decision itself belongs to {@link ReducedIndexMembership#isMaintainedFor}, shared with
	 * `EntityCollection`'s load-time build and schema-change discard so the three cannot drift apart. This method is
	 * that predicate negated and nothing besides — the polarity is local to the two guards below, never a second
	 * opinion about which references are maintained.
	 *
	 * @param referenceSchema schema of the reference whose lookup would be maintained
	 * @param scope           the scope the write lands in
	 * @return `true` when a write to this reference need not be recorded into the lookup
	 */
	private static boolean isReducedIndexMembershipUnmaintained(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		return !ReducedIndexMembership.isMaintainedFor(referenceSchema, scope);
	}

	/**
	 * Seeds a freshly created membership map with every reduced index the reference already advertises,
	 * recorded as residual.
	 *
	 * This is what keeps the map honest when a slice is created outside the load-time build — a reference that
	 * only became partitioned after the collection was loaded, say. Without it the slice would know about the
	 * one index being written and nothing else, and the trigger would skip every index that already existed:
	 * a **wrong facet**, not a slow one. Recording them as residual instead leaves them on the walk, which is
	 * exactly where they were before the map existed.
	 *
	 * Seeding cannot decide coverage, because it has no way to resolve a reduced index from its primary key
	 * here. It does not need to: {@link ReducedIndexMembership#ownerAdded} demotes a small residual index into
	 * coverage the next time it is written, so a seeded slice acquires coverage as its indexes are touched.
	 *
	 * Each advertised key is registered unguarded. The map is empty — the sole caller
	 * {@link #recordOwnerEnteredReducedIndex} seeds only on the branch that just created it, and applies
	 * `ownerAdded` afterwards — and a reduced index is filed in its type index under exactly one referenced or
	 * group primary key, so no key arrives twice. A repeat would be a corrupt advertisement, and
	 * {@link ReducedIndexMembership#registerIndexAsResidual} refuses one rather than letting it pass unnoticed.
	 *
	 * @param executor        the mutation executor
	 * @param referenceSchema schema of the reference being seeded
	 * @param scope           the scope whose indexes are inspected
	 * @param membership      the freshly created map to seed
	 */
	private static void seedFromAdvertisedIndexes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope,
		@Nonnull ReducedIndexMembership membership
	) {
		for (final EntityIndexType family : ReducedIndexMembership.REFERENCED_TYPE_INDEX_FAMILIES) {
			final EntityIndexKey typeIndexKey = new EntityIndexKey(family, scope, referenceSchema.getName());
			// absence is legitimate - the reference has no partitions of this family yet - but an index
			// registered under a REFERENCED_*_TYPE key is a ReferencedTypeEntityIndex by construction, so any
			// other type is a programming error and must not be skipped silently
			final EntityIndex typeIndex = executor.getIndexIfExists(typeIndexKey);
			if (typeIndex == null) {
				continue;
			}
			isPremiseValid(
				typeIndex instanceof ReferencedTypeEntityIndex,
				() -> "Invalid type of the index (`" + typeIndex.getClass() + "`) registered under `" +
					typeIndexKey + "`."
			);
			((ReferencedTypeEntityIndex) typeIndex).forEachReferenceIndexPrimaryKey(
				membership::registerIndexAsResidual
			);
		}
	}

	/**
	 * Tells whether the reference carries a reverse lookup in this scope, **without** enrolling the global
	 * index for modification, so a reference that holds no lookup pays two map lookups and nothing at commit.
	 * That is the state of every partitioned reference of a conditional-facet collection until its first
	 * recorded insert, and again after a schema change discards its lookup.
	 *
	 * Deliberately answers `boolean` rather than handing back the lookup itself. The index was read through
	 * {@link EntityIndexLocalMutationExecutor#getIndexIfExists(EntityIndexKey)}, which does **not** enrol it
	 * in the dirty set, so nothing would sweep its transactional layer at commit; writing through an object
	 * obtained here would strand that layer and fail the commit with a `StaleTransactionMemoryException`
	 * after the version already reached disk. Returning a boolean makes that mistake unavailable rather than
	 * merely forbidden — a caller that needs to write must re-read through {@link #resolveGlobalIndex}.
	 *
	 * @param executor        the mutation executor, which owns the global index the lookup hangs off
	 * @param referenceSchema schema of the reference whose lookup is probed
	 * @param scope           the scope whose lookup is probed
	 * @return `true` when the reference carries a lookup in this scope
	 */
	private static boolean hasReducedIndexMembership(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope
	) {
		final EntityIndexKey globalIndexKey = new EntityIndexKey(EntityIndexType.GLOBAL, scope);
		// absence is legitimate - the scope holds no entity yet - but an index registered under a GLOBAL key is
		// a GlobalEntityIndex by construction, so any other type is a programming error
		final EntityIndex globalIndex = executor.getIndexIfExists(globalIndexKey);
		if (globalIndex == null) {
			return false;
		}
		isPremiseValid(
			globalIndex instanceof GlobalEntityIndex,
			() -> "Invalid type of the index (`" + globalIndex.getClass() + "`) registered under `" +
				globalIndexKey + "`."
		);
		return ((GlobalEntityIndex) globalIndex).getReducedIndexMembership(referenceSchema.getName()) != null;
	}

	/**
	 * Records that an owner entity has left a reduced index. Symmetric counterpart of
	 * {@link #recordOwnerEnteredReducedIndex}; see that method for which references are maintained, and where a
	 * lookup that maintenance has stopped following is dropped instead.
	 *
	 * @param executor               the mutation executor, which owns the global index the lookup hangs off
	 * @param referenceSchema        schema of the reference whose reduced index was left
	 * @param reducedIndexPrimaryKey primary key of the reduced index the owner left
	 * @param reducedIndexOwners     the owners of that reduced index, the owner no longer among them
	 * @param entityPrimaryKey       primary key of the owner entity
	 */
	private static void recordOwnerLeftReducedIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		int reducedIndexPrimaryKey,
		@Nonnull Bitmap reducedIndexOwners,
		int entityPrimaryKey
	) {
		final Scope scope = executor.getScope();
		if (isReducedIndexMembershipUnmaintained(referenceSchema, scope)) {
			return;
		}
		if (!hasReducedIndexMembership(executor, referenceSchema, scope)) {
			// Nothing was ever recorded for this reference - the index is walked, so there is nothing to undo.
			// Probed through the non-registering accessor on purpose: a removal is the one boundary that can
			// arrive before any insert has created the lookup, and it arrives again for every reference of a
			// collection whose lookups a schema change has just discarded. Enrolling the global index for
			// modification on those would buy nothing and cost its merge at commit.
			return;
		}
		// re-read through the registering accessor - that registration is what enrols the global index in the
		// dirty set, and hence what gets its transactional layer swept at commit
		final ReducedIndexMembership membership = resolveGlobalIndex(executor, scope)
			.getReducedIndexMembership(referenceSchema.getName());
		isPremiseValid(
			membership != null,
			() -> "The reduced-index membership lookup of `" + referenceSchema.getName() +
				"` disappeared between the probe and the registration."
		);
		membership.ownerRemoved(reducedIndexPrimaryKey, entityPrimaryKey, reducedIndexOwners);
	}

	/**
	 * Resolves the collection's global index for the given scope, which is where the reduced-index membership
	 * lookup lives.
	 *
	 * @param executor the mutation executor
	 * @param scope    the scope whose global index is resolved
	 * @return the global index, never `null`
	 */
	@Nonnull
	private static GlobalEntityIndex resolveGlobalIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull Scope scope
	) {
		return (GlobalEntityIndex) executor.getOrCreateIndex(
			new EntityIndexKey(EntityIndexType.GLOBAL, scope)
		);
	}

	/**
	 * Collects every {@link AbstractReducedEntityIndex} the owning entity is currently a member of - one entry
	 * per unique index instance, across both the entity and the group path, restricted to references indexed at
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} level - the only ones whose reduced indexes carry
	 * facets. Reduced indexes themselves exist for every reference indexed at {@link ReferenceIndexType#FOR_FILTERING}
	 * or above, so this restriction narrows the collected set and does not merely describe what is there.
	 *
	 * Resolution is delegated to {@link #forEachUniqueReferenceIndex} so this shares one traversal - including
	 * its representative-key resolution and its identity dedup of shared
	 * {@link ReducedGroupEntityIndex} instances - with the synchronous indexing path.
	 *
	 * @param executor the mutation executor providing the entity's stored references and index access
	 * @param scope    the scope whose indexes are collected; must match the executor's own scope
	 * @return the reduced indexes holding this entity, empty when the entity has no partitioned references
	 */
	@Nonnull
	private static List<OwnerReducedIndex> collectOwnerReducedIndexes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull Scope scope
	) {
		isPremiseValid(
			scope == executor.getScope(),
			"Facet re-evaluation scope must match the executor scope!"
		);
		final List<OwnerReducedIndex> collected = new ArrayList<>(8);
		final EntitySchema entitySchema = executor.getEntitySchema();
		forEachUniqueReferenceIndex(
			ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING, executor,
			(referenceSchema, indexForRemoval, indexForUpsert) ->
				collected.add(new OwnerReducedIndex(indexForUpsert, referenceSchema)),
			reference -> true, true, IterationPath.BOTH,
			// whether the re-evaluation adds a facet is known per index only once the expression is evaluated, so a
			// row of the former indexing is collected as released and refused only when a facet would enter it
			PartitionWriteKind.REMOVING,
			row -> collected.add(
				new OwnerReducedIndex(
					row, entitySchema.getReferenceOrThrowException(row.getRepresentativeReferenceKey().referenceName())
				)
			)
		);
		return collected;
	}

	/**
	 * A reduced index the owning entity belongs to, paired with the schema of the reference that index was
	 * built for.
	 *
	 * The schema has to travel with the index because
	 * {@link AbstractReducedEntityIndex#addFacet(ReferenceSchemaContract, ReferenceKey, Integer, int)} reads it
	 * as *the index's own* reference - it asserts that reference is
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} - while the facet being written is identified
	 * solely by its {@link ReferenceKey}. Passing the mutated reference's schema instead trips that assertion
	 * for every conditionally faceted reference, which is exactly the case this fan-out exists to serve.
	 *
	 * A partition its reference left as a registry row while it was indexed for filtering only, before it became
	 * indexed for partitioning, is collected too: it holds no facet, so the re-evaluation passes it over unless a facet
	 * would enter it, which is refused (see {@link #reEvaluateFacetExpressionsInAllIndexes}).
	 *
	 * @param index       the reduced index holding the owning entity, or the row of the former indexing of its
	 *                    reference released to the re-evaluation
	 * @param indexSchema the schema of the reference the index was created for
	 */
	record OwnerReducedIndex(
		@Nonnull IndexWriteTarget index,
		@Nonnull ReferenceSchemaContract indexSchema
	) {
	}

	/**
	 * For a reference without duplicates, removes the facet entry for the given entity from `index`. It reads the
	 * group from {@link ReferencesStoragePart} so the removal uses the current group primary key.
	 *
	 * This method is a no-op when the reference schema does not mark the reference as faceted in the index's scope,
	 * or when the target index is an {@link AbstractReducedEntityIndex} for a different reference schema that is not
	 * configured for {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}.
	 *
	 * Cross-reference propagation can encounter a stale stored group if direct processing moved the facet.
	 * {@link #removeFacetInIndexInternal} checks membership in that group before removing it.
	 *
	 * For a reference that allows duplicates, it only removes groups with no live sibling.
	 * If the owner and a sibling remain, the global removal defers conditional re-evaluation until after the write.
	 *
	 * @param index              the target entity index (global or reduced)
	 * @param referenceSchema    the schema of the reference; used to check faceting and schema name resolution
	 * @param referenceKey       identifies the specific referenced entity whose facet is to be removed
	 * @param entityPrimaryKey   the primary key of the entity owning the reference
	 * @param executor           the mutation executor; used for reading the existing reference and schema access
	 */
	static void removeFacetInIndex(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		final Scope scope = index.getIndexKey().scope();
		final ReferenceSchemaContract facetSchema =
			getFacetedSchema(index, referenceSchema, referenceKey, scope, executor);
		if (facetSchema != null) {
			if (facetSchema.getCardinality().allowsDuplicates()) {
				removeDuplicateFacetGroups(index, referenceSchema, referenceKey, entityPrimaryKey, executor, scope);
				return;
			}
			// when expression is defined, only remove if the entity was actually faceted
			// (expression may have evaluated to false at insert time, so no facet was ever added)
			final FacetExpressionTrigger trigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
			if (trigger != null) {
				if (wasFaceted(index, referenceKey, entityPrimaryKey)) {
					final ReferenceContract existingReference = executor.getReferencesStoragePart()
						.findReferenceOrThrowException(referenceKey);
					removeFacetInIndexInternal(
						index, referenceSchema, entityPrimaryKey, existingReference
					);
				}
			} else {
				final ReferenceContract existingReference = executor.getReferencesStoragePart()
					.findReferenceOrThrowException(referenceKey);
				removeFacetInIndexInternal(
					index, referenceSchema, entityPrimaryKey, existingReference
				);
			}
		}
	}

	/**
	 * For a reference without duplicates, atomically clears the group assignment of an existing facet entry in `index`.
	 * The entry is removed from its stored group and re-added with a `null` group (ungrouped).
	 *
	 * For an unconditional facet without duplicates, {@link Assert#isPremiseValid} checks that the stored
	 * reference has a non-null group. A missing group is a programming error.
	 *
	 * This method is a no-op when the reference schema does not mark the reference as faceted in the index's scope,
	 * or when the target index is an {@link AbstractReducedEntityIndex} for a reference not configured for
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}.
	 *
	 * During cross-reference propagation, the facet may have already been moved to a different group by
	 * direct processing (e.g. via {@link #referenceInsertPerComponent}). In that case, the storage-derived
	 * group is stale and the facet does not exist in the old group bucket. The method handles this
	 * gracefully by checking facet presence before removal via {@link #isFacetPresentInGroup}.
	 *
	 * For a reference that allows duplicates, it preserves groups supported by live siblings.
	 *
	 * @param entityPrimaryKey the primary key of the entity owning the reference
	 * @param index            the target entity index (global or reduced)
	 * @param referenceSchema  the schema of the reference; used to check faceting
	 * @param referenceKey     identifies the specific referenced entity
	 * @param executor         the mutation executor; used for reading the existing reference and schema access
	 * @throws GenericEvitaInternalError if an unconditional facet without duplicates has no active stored group
	 */
	static void removeFacetGroupInIndex(
		int entityPrimaryKey,
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		final Scope scope = index.getIndexKey().scope();
		final ReferenceSchemaContract facetSchema =
			getFacetedSchema(index, referenceSchema, referenceKey, scope, executor);
		if (facetSchema != null) {
			if (facetSchema.getCardinality().allowsDuplicates()) {
				upsertDuplicateFacetGroup(index, referenceSchema, referenceKey, null, entityPrimaryKey, executor);
				return;
			}
			// evaluate facet expression if one exists — apply decision matrix for group removal
			final FacetExpressionTrigger trigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
			if (trigger != null) {
				final boolean nowFaceted = trigger.evaluate(
					entityPrimaryKey, referenceKey, executor.getContainerAccessor(), executor.getSchemaResolver(),
					scope
				);
				applyFacetDecisionMatrix(
					index, referenceSchema, referenceKey, null, entityPrimaryKey, nowFaceted
				);
			} else {
				// no expression — unconditionally move the facet to ungrouped
				final ReferenceContract existingReference = executor.getReferencesStoragePart()
					.findReferenceOrThrowException(referenceKey);
				isPremiseValid(
					existingReference.getGroup().filter(Droppable::exists).isPresent(),
					"Group is expected to be non-null when RemoveReferenceGroupMutation is about to be executed."
				);
				applyFacetDecisionMatrix(
					index, referenceSchema, referenceKey, null, entityPrimaryKey, true
				);
			}
		}
	}

	/**
	 * Builds and inserts the full suite of sortable attribute compounds for the entity–reference combination
	 * represented by `targetIndex`.
	 *
	 * When `locale` is non-null, only compounds that include at least one attribute for that locale are created.
	 * When `locale` is `null`, only locale-independent (non-localized) compounds are created.
	 *
	 * The method processes two attribute scopes:
	 *
	 * - **Entity-level** compound schemas (from the owning entity schema) — only when the reference schema is
	 * configured for {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}.
	 * - **Reference-level** compound schemas (from the reference schema) — always, regardless of index type.
	 *
	 * @param executor                    the mutation executor providing entity schema and index access
	 * @param referenceSchema             the schema describing the reference (determines attribute scope and index level)
	 * @param targetIndex                 the reduced entity index into which compounds are inserted
	 * @param referenceKey                the actual reference key identifying the referenced entity (used instead of the
	 *                                    index discriminator, which may contain the group PK for group-level indexes)
	 * @param locale                      if non-null, restrict insertion to compounds for this locale only
	 * @param existingDataSupplierFactory factory for reading existing attribute values from storage
	 */
	static void insertInitialSuiteOfSortableAttributeCompounds(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Locale locale,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		applySortableAttributeCompoundSuite(
			executor, referenceSchema, targetIndex, referenceKey, locale,
			existingDataSupplierFactory,
			AttributeIndexMutator::insertInitialSuiteOfSortableAttributeCompounds
		);
	}

	/**
	 * Removes the full suite of sortable attribute compounds for the entity–reference combination represented by
	 * `targetIndex`. This is the exact inverse of
	 * {@link #insertInitialSuiteOfSortableAttributeCompounds(EntityIndexLocalMutationExecutor, ReferenceSchemaContract,
	 * AbstractReducedEntityIndex, ReferenceKey, Locale, ExistingDataSupplierFactory)}.
	 *
	 * When `locale` is non-null, only compounds that include at least one attribute for that locale are removed.
	 * When `locale` is `null`, only locale-independent (non-localized) compounds are removed.
	 *
	 * @param executor                    the mutation executor providing entity schema and index access
	 * @param referenceSchema             the schema describing the reference
	 * @param targetIndex                 the reduced entity index from which compounds are removed
	 * @param referenceKey                the actual reference key identifying the referenced entity (used instead of the
	 *                                    index discriminator, which may contain the group PK for group-level indexes)
	 * @param locale                      if non-null, restrict removal to compounds for this locale only
	 * @param existingDataSupplierFactory factory for reading existing attribute values from storage
	 */
	static void removeEntireSuiteOfSortableAttributeCompounds(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Locale locale,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		applySortableAttributeCompoundSuite(
			executor, referenceSchema, targetIndex, referenceKey, locale,
			existingDataSupplierFactory,
			AttributeIndexMutator::removeEntireSuiteOfSortableAttributeCompounds
		);
	}

	/**
	 * Evaluates all local histogram triggers of a reference once and adds their contributions to the histogram store
	 * of its group or to the type index. Called for every reference awaiting its final add at the end of a deferred
	 * run, after storage has received all its mutations, and for every reference the scope change re-indexes into the
	 * new scope, from the full entity body.
	 *
	 * For each histogram trigger whose condition evaluates to `true`, reads the source attribute value and inserts it
	 * into the histogram store of the group or the type index using the attribute's original numeric type. Handles both
	 * `REFERENCE_ATTRIBUTE` (read from reference storage) and `REFERENCED_ENTITY_ATTRIBUTE` (read from the
	 * referenced entity's global attribute storage) value sources.
	 *
	 * For localized source attributes, iterates the locales `resolveHistogramLocales` resolves for the source - for a
	 * reference attribute the locales of the reference's values, and every locale of the entity when the value has a
	 * default - and inserts a separate histogram entry per locale. For non-localized attributes, a single entry with
	 * `locale = null` is inserted.
	 *
	 * @param executor             the mutation executor providing schema, storage access, and index operations
	 * @param referenceKey         identifies the specific referenced entity
	 * @param groupId              the group primary key, or null if not grouped
	 * @param entityPrimaryKey     the primary key of the owner entity
	 * @param existingDataSupplier supplies existing reference attribute values
	 * @param scope                the current scope
	 */
	static void addHistogramToIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int entityPrimaryKey,
		@Nonnull ExistingAttributeValueSupplier existingDataSupplier,
		@Nonnull Scope scope
	) {
		final Collection<HistogramExpressionTrigger> histogramTriggers =
			executor.getLocalHistogramTriggers(referenceKey.referenceName(), scope);
		if (!histogramTriggers.isEmpty()) {
			final ContainerizedLocalMutationExecutor storageAccessor =
				(ContainerizedLocalMutationExecutor) executor.getContainerAccessor();
			for (final HistogramExpressionTrigger trigger : histogramTriggers) {
				final HistogramValueDescriptor resolution = trigger.getValueDescriptor();

				// evaluate condition (proxy instantiation + expression computation)
				final boolean conditionMet = trigger.evaluate(
					entityPrimaryKey, referenceKey,
					storageAccessor, executor.getSchemaResolver(),
					scope
				);
				if (!conditionMet) {
					continue;
				}

				if (resolution.localized()) {
					// localized source: iterate the locales resolved for the value source and insert per-locale entries
					if (resolution.source() == HistogramValueSource.REFERENCE_ATTRIBUTE) {
						final Set<Locale> locales = resolveHistogramLocales(
							executor, referenceKey, resolution, existingDataSupplier
						);
						for (final Locale locale : locales) {
							final Serializable rawValue = readReferenceAttributeValue(
								existingDataSupplier, resolution.sourceAttributeName(), locale
							);
							insertHistogramValues(
								executor, referenceKey.referenceName(), trigger.getHistogramIndexName(),
								locale, resolution, rawValue, entityPrimaryKey, groupId, scope
							);
						}
					} else if (resolution.source() == HistogramValueSource.REFERENCED_ENTITY_ATTRIBUTE) {
						final String sourceEntityType = Objects.requireNonNull(resolution.sourceEntityType());
						final Set<Locale> locales = storageAccessor.getReferencedEntityAttributeLocales(
							sourceEntityType, referenceKey.primaryKey()
						);
						for (final Locale locale : locales) {
							final Serializable rawValue = storageAccessor.readReferencedEntityAttribute(
								sourceEntityType,
								referenceKey.primaryKey(),
								resolution.sourceAttributeName(),
								locale,
								scope
							);
							insertHistogramValues(
								executor, referenceKey.referenceName(), trigger.getHistogramIndexName(),
								locale, resolution, rawValue, entityPrimaryKey, groupId, scope
							);
						}
					} else {
						throw new GenericEvitaInternalError(
							"Unexpected histogram value source: " + resolution.source()
						);
					}
				} else {
					// non-localized: single read, single insert with locale = null
					final Serializable rawValue;
					if (resolution.source() == HistogramValueSource.REFERENCE_ATTRIBUTE) {
						rawValue = readReferenceAttributeValue(
							existingDataSupplier, resolution.sourceAttributeName(), null
						);
					} else if (resolution.source() == HistogramValueSource.REFERENCED_ENTITY_ATTRIBUTE) {
						rawValue = storageAccessor.readReferencedEntityAttribute(
							Objects.requireNonNull(resolution.sourceEntityType()),
							referenceKey.primaryKey(),
							resolution.sourceAttributeName(),
							null,
							scope
						);
					} else {
						throw new GenericEvitaInternalError(
							"Unexpected histogram value source: " + resolution.source()
						);
					}

					insertHistogramValues(
						executor, referenceKey.referenceName(), trigger.getHistogramIndexName(),
						null, resolution, rawValue, entityPrimaryKey, groupId, scope
					);
				}
			}
		}
	}


	/**
	 * Removes histogram entries contributed by a single trigger for the given reference. Reads the
	 * current attribute value, resolves to the histogram-value array (typed to the descriptor's
	 * `plainType`), and checks that each value is present for the owner before removing it - a missing value fails
	 * the write or is logged and skipped according to the executor's {@link MissingHistogramValueBehavior}.
	 *
	 * Extracted as a separate method so that callers needing per-trigger condition evaluation (the withdrawal
	 * before a storage change) can iterate triggers themselves, evaluate conditions, and call this method only for
	 * triggers whose condition is met.
	 *
	 * @param executor        the mutation executor
	 * @param referenceKey    identifies the specific referenced entity
	 * @param groupId         the group primary key, or null if not grouped
	 * @param ownerPK         the primary key of the owner entity
	 * @param trigger         the histogram trigger to process
	 * @param refAttrSupplier supplier for reading reference attribute values
	 * @param scope           the current scope
	 */
	static void removeHistogramForTrigger(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int ownerPK,
		@Nonnull HistogramExpressionTrigger trigger,
		@Nonnull ExistingAttributeValueSupplier refAttrSupplier,
		@Nonnull Scope scope
	) {
		final HistogramValueDescriptor resolution = trigger.getValueDescriptor();
		final Set<Locale> locales = resolveHistogramLocales(
			executor, referenceKey, resolution, refAttrSupplier
		);
		for (final Locale locale : locales) {
			final Serializable rawValue = readHistogramSourceValue(
				executor, referenceKey, resolution, refAttrSupplier, locale, scope
			);
			final Serializable[] values = resolveHistogramValues(rawValue, resolution);
			if (values.length > 0) {
				removeHistogramValuesAssertingPresence(
					executor, referenceKey, trigger.getHistogramIndexName(),
					locale, values, ownerPK, groupId, scope, resolution.indexedDecimalPlaces()
				);
			}
		}
	}

	/**
	 * Removes histogram entries of a reference whose whole entity leaves the indexes of the scope: the removal of the
	 * entity (a `RemoveReferenceMutation` while the entity is removed entirely) and the unindexing of the entity from
	 * the scope it leaves. Removes the current values present for this owner, because every reference of the owner
	 * leaves together. No condition is evaluated and presence is not asserted: asserting would require evaluating
	 * each reference's condition on every such removal, and entity removal drops the parent a condition may read
	 * before the references.
	 *
	 * Reference data is still available at this synchronous call point (storage has pre-mutation data).
	 *
	 * @param executor         the mutation executor
	 * @param referenceKey     identifies the specific referenced entity
	 * @param groupId          the group primary key, or null if not grouped
	 * @param entityPrimaryKey the primary key of the owner entity
	 * @param scope            the current scope
	 */
	static void removeHistogramFromIndex(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int entityPrimaryKey,
		@Nonnull Scope scope
	) {
		final Collection<HistogramExpressionTrigger> histogramTriggers =
			executor.getLocalHistogramTriggers(referenceKey.referenceName(), scope);
		if (!histogramTriggers.isEmpty()) {
			final ExistingAttributeValueSupplier refAttrSupplier =
				executor.getStoragePartExistingDataFactory()
					.getNormalizedReferenceAttributeValueSupplier(referenceKey);
			for (final HistogramExpressionTrigger trigger : histogramTriggers) {
				final HistogramValueDescriptor resolution = trigger.getValueDescriptor();
				final Set<Locale> locales = resolveHistogramLocales(
					executor, referenceKey, resolution, refAttrSupplier
				);
				for (final Locale locale : locales) {
					final Serializable rawValue = readHistogramSourceValue(
						executor, referenceKey, resolution, refAttrSupplier, locale, scope
					);
					final Serializable[] values = resolveHistogramValues(rawValue, resolution);
					if (values.length > 0) {
						removeHistogramValuesPresentForOwner(
							executor, referenceKey.referenceName(), trigger.getHistogramIndexName(),
							locale, values, entityPrimaryKey, groupId, scope, resolution.indexedDecimalPlaces()
						);
					}
				}
			}
		}
	}

	/**
	 * Reads a reference attribute value from the existing data supplier by attribute name and optional locale.
	 *
	 * @param existingDataSupplier the supplier of existing reference attribute values
	 * @param attributeName        the name of the attribute to read
	 * @param locale               the locale for localized attributes, or `null` for non-localized
	 * @return the raw attribute value, or null if not present
	 */
	@Nullable
	static Serializable readReferenceAttributeValue(
		@Nonnull ExistingAttributeValueSupplier existingDataSupplier,
		@Nonnull String attributeName,
		@Nullable Locale locale
	) {
		final AttributeKey key = locale != null
			? new AttributeKey(attributeName, locale)
			: new AttributeKey(attributeName);
		return existingDataSupplier.getAttributeValue(key)
			.map(AttributeValue::value)
			.orElse(null);
	}

	/**
	 * Resolves raw attribute value to an array of histogram values for histogram operations.
	 * Returns either `Number` instances (for plain-numeric source attributes) or `Range` instances
	 * (when the descriptor's `innerNumericType()` is non-null, i.e. the source attribute is a
	 * `NumberRange` subtype). Handles scalar values, array-typed attributes, null values with
	 * defaults, and null values without defaults (returns empty array). Null array elements contribute nothing.
	 *
	 * For range-typed sources `defaultValue` is always `null` by descriptor invariant, so a
	 * missing raw value yields an empty result without consulting the default.
	 *
	 * Fails when the value contradicts the descriptor - an array where a single value is declared or vice versa, or
	 * a value or element that is not of the declared number or range kind - because a value dropped here would let
	 * the withdrawal skip the presence assertion for it.
	 *
	 * @param rawValue   the raw attribute value (may be null)
	 * @param resolution the value resolution metadata
	 * @return array of histogram values typed to {@link HistogramValueDescriptor#plainType()};
	 *         empty if the value is missing and has no default
	 */
	@Nonnull
	static Serializable[] resolveHistogramValues(
		@Nullable Serializable rawValue,
		@Nonnull HistogramValueDescriptor resolution
	) {
		final boolean rangeSource = resolution.innerNumericType() != null;
		if (rawValue == null) {
			if (resolution.defaultValue() != null) {
				return new Serializable[]{resolution.defaultValue()};
			}
			return new Serializable[0];
		}
		// values are returned raw — scale normalization happens once at the histogram-index write
		// boundary (HistogramIndexOperations); the removal existence guards normalize their probe
		// with the same scale (see removeHistogramValuesPresentForOwner)
		final boolean rawValueIsArray = rawValue instanceof Serializable[];
		if (resolution.arrayType() != rawValueIsArray) {
			throw new GenericEvitaInternalError(
				"Histogram value of source attribute `" + resolution.sourceAttributeName() + "` declares " +
					(resolution.arrayType() ? "an array" : "a single value") + " of " +
					resolution.plainType().getSimpleName() + ", but the value is " +
					(rawValueIsArray ? "an array" : "a single value") + " (class: " +
					rawValue.getClass().getName() + ")."
			);
		}
		if (rawValueIsArray) {
			final Serializable[] array = (Serializable[]) rawValue;
			int count = 0;
			for (final Serializable element : array) {
				// a null element contributes nothing, every other one must be of the declared kind
				if (element != null) {
					assertDeclaredHistogramValueKind(element, rangeSource, resolution);
					count++;
				}
			}
			final Serializable[] result = new Serializable[count];
			int idx = 0;
			for (final Serializable element : array) {
				if (element != null) {
					result[idx++] = element;
				}
			}
			return result;
		}
		assertDeclaredHistogramValueKind(rawValue, rangeSource, resolution);
		return new Serializable[]{rawValue};
	}

	/**
	 * Asserts that a histogram value is of the kind its descriptor declares: a `Range` for a range-typed source
	 * attribute, a `Number` otherwise.
	 *
	 * @param value       the single value or array element, never `null`
	 * @param rangeSource TRUE when the descriptor declares a range-typed source attribute
	 * @param resolution  the descriptor, named in the failure
	 */
	private static void assertDeclaredHistogramValueKind(
		@Nonnull Serializable value,
		boolean rangeSource,
		@Nonnull HistogramValueDescriptor resolution
	) {
		if (rangeSource ? !(value instanceof Range<?>) : !(value instanceof Number)) {
			throw new GenericEvitaInternalError(
				"Histogram value of source attribute `" + resolution.sourceAttributeName() + "` declares " +
					(rangeSource ? "range" : "number") + " values of " + resolution.plainType().getSimpleName() +
					", but holds a value of class " + value.getClass().getName() + "."
			);
		}
	}

	/**
	 * Extracts and returns the {@link RepresentativeReferenceKey} discriminator from the given
	 * reduced entity index, asserting that the discriminator has the expected type.
	 *
	 * @param targetIndex the reduced entity index whose discriminator is extracted
	 * @return the representative reference key discriminator
	 */
	@Nonnull
	private static RepresentativeReferenceKey extractRepresentativeReferenceKey(
		@Nonnull AbstractReducedEntityIndex targetIndex
	) {
		final Serializable discriminator = targetIndex.getIndexKey().discriminator();
		Assert.isPremiseValid(
			discriminator instanceof RepresentativeReferenceKey,
			"Entity index key discriminator must be RepresentativeReferenceKey!"
		);
		return (RepresentativeReferenceKey) discriminator;
	}

	/**
	 * Returns `true` if facet data should be written into `index` for the given reference schema and scope.
	 *
	 * For the **global** entity index this always returns `true` — facets are always tracked globally.
	 * For an {@link AbstractReducedEntityIndex} the decision depends on the index type of the **indexed** reference
	 * schema (the one the reduced index was created for, which may differ from `referenceSchema`):
	 * facets are written into a reduced index only when its owning reference schema is configured for
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING}.
	 *
	 * The `referenceSchema` parameter is an optimization hint: if its name matches the reduced index's reference name,
	 * it is reused directly without an additional schema look-up from the entity schema.
	 *
	 * @param index           the target index; may be a global {@link EntityIndex} or an
	 *                        {@link AbstractReducedEntityIndex}
	 * @param referenceSchema the schema for the reference being mutated (used as a schema look-up hint)
	 * @param scope           the scope in which the decision is evaluated
	 * @param executor        the mutation executor; used to look up the reduced index's own reference schema when needed
	 * @return `true` if a facet should be added to/removed from this index
	 */
	private static boolean shouldIndexFacetToTargetIndex(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope scope,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		if (index instanceof AbstractReducedEntityIndex rei) {
			final ReferenceSchemaContract indexSchema;
			if (referenceSchema.getName().equals(rei.getReferenceKey().referenceName())) {
				indexSchema = referenceSchema;
			} else {
				indexSchema = executor
					.getEntitySchema()
					.getReferenceOrThrowException(rei.getReferenceKey().referenceName());
			}
			return isIndexedReferenceForFilteringAndPartitioning(indexSchema, scope);
		} else {
			return true;
		}
	}

	/**
	 * Resolves and returns the corresponding {@link ReferenceSchemaContract} for the provided {@link ReferenceKey}.
	 * If the reference name within the given {@code referenceKey} matches the name of the provided
	 * {@code referenceSchema},
	 * the {@code referenceSchema} is returned. Otherwise, the method retrieves the appropriate schema from
	 * the {@link EntityIndexLocalMutationExecutor}.
	 *
	 * @param referenceKey    the key that specifies the reference name to locate the schema for
	 * @param referenceSchema the current schema to compare against the reference key
	 * @param executor        the executor used to fetch the entity schema in case the provided schema name does not match
	 * @return the resolved {@link ReferenceSchemaContract} corresponding to the specified {@link ReferenceKey}
	 */
	@Nonnull
	private static ReferenceSchemaContract getReferenceSchemaFor(
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull EntityIndexLocalMutationExecutor executor
	) {
		return referenceKey.referenceName().equals(referenceSchema.getName()) ?
			referenceSchema :
			executor.getEntitySchema().getReferenceOrThrowException(referenceKey.referenceName());
	}

	/**
	 * Checks whether a specific **entity** (identified by `entityPrimaryKey`) has its facet entry
	 * (identified by `referenceKey`) in the given `groupId` bucket of the `index`'s facet index.
	 * Returns `true` only if the entity PK is present in the bitmap of that facet within the specified group.
	 *
	 * For grouped facets (non-null `groupId`), iterates the grouped facet indexes to find the matching group,
	 * then checks the facet's bitmap for the entity PK. For ungrouped facets (null `groupId`), checks the
	 * not-grouped bucket via {@link FacetReferenceIndex#getNotGroupedFacets()}.
	 *
	 * This guard is necessary because index mutations are applied **before** storage mutations
	 * (see `LocalMutationExecutorCollector.execute`). When a facet's group changes via
	 * `SetReferenceGroupMutation`, the direct processing path creates the new group's reduced index
	 * via {@link #referenceInsertPerComponent}, which calls `indexAllFacets`. Since the storage part
	 * has not yet been updated, `indexAllFacets` reads the **stale old group** and inserts the facet
	 * under it. The direct path then adds the facet again under the **correct new group**, leaving
	 * the facet in both groups within the index.
	 *
	 * When cross-reference propagation subsequently tries to move the facet (reading the old group
	 * from the still-unmodified storage part), the facet may no longer reside in the old group bucket.
	 * Without this guard, calling `removeFacet` with a stale group would trigger assertion errors in
	 * {@link io.evitadb.index.facet.FacetIndex} or {@link FacetReferenceIndex}. All three call sites
	 * ({@link #setFacetGroupInIndex}, {@link #removeFacetGroupInIndex}, and
	 * {@link #removeFacetInIndexInternal}) use this check to silently skip the removal when the facet
	 * is not present in the expected group bucket.
	 *
	 * @param index            the entity index to check
	 * @param referenceKey     the reference key identifying the facet
	 * @param groupId          the group to check in, or `null` for ungrouped facets
	 * @param entityPrimaryKey the primary key of the entity whose membership is being verified
	 * @return `true` if the entity PK is present in the facet's bitmap within the specified group bucket
	 */
	private static boolean isFacetPresentInGroup(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Integer groupId,
		int entityPrimaryKey
	) {
		final FacetReferenceIndex facetRefIndex = index.getFacetingEntities().get(referenceKey.referenceName());
		if (facetRefIndex == null) {
			return false;
		}
		// `getFacetsInGroup` is a map lookup and resolves the not-grouped bucket for a null group, so the
		// whole check is O(1) - it used to walk every group of the reference to find the matching one, and
		// the facet decision matrix calls it once per (reference, index) pair
		final FacetGroupIndex groupIndex = facetRefIndex.getFacetsInGroup(groupId);
		if (groupIndex == null) {
			return false;
		}
		final FacetIdIndex facetIdIndex = groupIndex.getFacetIdIndex(referenceKey.primaryKey());
		return facetIdIndex != null && facetIdIndex.getRecords().contains(entityPrimaryKey);
	}

	/**
	 * Determines whether the given entity was previously faceted for the specified reference in the given index.
	 * Checks both ungrouped and grouped facet buckets. This is used by the re-evaluation decision matrix:
	 *
	 * - `was=true, now=false` -> remove from facet index
	 * - `was=false, now=true` -> add to facet index
	 * - otherwise -> no-op
	 *
	 * @param index            the entity index to check
	 * @param referenceKey     the reference key identifying the facet
	 * @param entityPrimaryKey the entity primary key to look for in the facet bitmap
	 * @return `true` if the entity PK is present in any facet bucket for the given reference
	 */
	private static boolean wasFaceted(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey
	) {
		final FacetReferenceIndex facetRefIndex = index.getFacetingEntities().get(referenceKey.referenceName());
		if (facetRefIndex == null) {
			return false;
		}
		// check ungrouped bucket
		final FacetGroupIndex notGrouped = facetRefIndex.getNotGroupedFacets();
		if (notGrouped != null) {
			final FacetIdIndex facetIdIndex = notGrouped.getFacetIdIndex(referenceKey.primaryKey());
			if (facetIdIndex != null && facetIdIndex.getRecords().contains(entityPrimaryKey)) {
				return true;
			}
		}
		// check grouped buckets
		for (final FacetGroupIndex groupIndex : facetRefIndex.getGroupedFacets()) {
			final FacetIdIndex facetIdIndex = groupIndex.getFacetIdIndex(referenceKey.primaryKey());
			if (facetIdIndex != null && facetIdIndex.getRecords().contains(entityPrimaryKey)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Removes the entity from the facet index for the given reference, regardless of which group it is currently in.
	 * Scans both the ungrouped bucket and all grouped buckets to find and remove the entity. This is necessary during
	 * group transitions with expression evaluation, where the old group is not known from the storage part (it may
	 * have already been updated).
	 *
	 * @param index            the entity index containing the facet data
	 * @param referenceSchema  the schema of the reference
	 * @param referenceKey     the reference key identifying the facet
	 * @param entityPrimaryKey the entity PK to remove
	 */
	private static void removeFromCurrentGroup(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey
	) {
		final FacetReferenceIndex facetRefIndex = index.getFacetingEntities().get(referenceKey.referenceName());
		if (facetRefIndex == null) {
			return;
		}
		// check ungrouped bucket
		final FacetGroupIndex notGrouped = facetRefIndex.getNotGroupedFacets();
		if (notGrouped != null) {
			final FacetIdIndex facetIdIndex = notGrouped.getFacetIdIndex(referenceKey.primaryKey());
			if (facetIdIndex != null && facetIdIndex.getRecords().contains(entityPrimaryKey)) {
				index.removeFacet(referenceSchema, referenceKey, null, entityPrimaryKey);
				return;
			}
		}
		// check grouped buckets
		for (final FacetGroupIndex groupIndex : facetRefIndex.getGroupedFacets()) {
			final FacetIdIndex facetIdIndex = groupIndex.getFacetIdIndex(referenceKey.primaryKey());
			if (facetIdIndex != null && facetIdIndex.getRecords().contains(entityPrimaryKey)) {
				index.removeFacet(referenceSchema, referenceKey, groupIndex.getGroupId(), entityPrimaryKey);
				return;
			}
		}
	}

	/**
	 * Common skeleton for both inserting and removing sortable attribute compound suites.
	 * Applies `primaryOp` to both entity-level and reference-level attribute compound schemas.
	 */
	private static void applySortableAttributeCompoundSuite(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Locale locale,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory,
		@Nonnull SortableCompoundOperation primaryOp
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		final RepresentativeReferenceKey indexRrk = extractRepresentativeReferenceKey(targetIndex);
		final RepresentativeReferenceKey rrk = new RepresentativeReferenceKey(
			referenceKey, indexRrk.representativeAttributeValues()
		);

		// if the reference is indexed for filtering and partitioning, index attributes from the entity schema
		final Scope scope = targetIndex.getIndexKey().scope();
		if (isIndexedReferenceFor(referenceSchema, scope, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)) {
			final EntitySchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema);
			final ExistingAttributeValueSupplier entityAttributeValueSupplier =
				existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier();

			primaryOp.apply(
				executor, referenceSchema, targetIndex, locale, attributeSchemaProvider,
				entitySchema, entityAttributeValueSupplier
			);
		}

		// then apply to reference-level attributes and sortable compounds
		applyReferenceSortableAttributeCompoundSuite(
			executor, referenceSchema, targetIndex, rrk, locale, existingDataSupplierFactory, primaryOp
		);
	}

	/**
	 * Applies `primaryOp` to the sortable attribute compounds of the reference itself - the reference-level half of
	 * {@link #applySortableAttributeCompoundSuite}, reading the values of the reference the representative reference
	 * key identifies.
	 *
	 * @param executor                    the mutation executor
	 * @param referenceSchema             the schema describing the reference
	 * @param target                      the target the compounds are written into or removed from - an index object,
	 *                                    or a virtual partition the registry of single-owner partitions alone
	 *                                    receives them for
	 * @param representativeReferenceKey  the reference whose attribute values build the compounds, with the
	 *                                    representative attribute values of the index it belongs to
	 * @param locale                      if non-null, restrict the operation to compounds for this locale
	 * @param existingDataSupplierFactory factory for reading existing attribute values from storage
	 * @param primaryOp                   the insertion or the removal of the compounds
	 */
	private static void applyReferenceSortableAttributeCompoundSuite(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		@Nullable Locale locale,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory,
		@Nonnull SortableCompoundOperation primaryOp
	) {
		final ReferenceSchemaAttributeAndCompoundSchemaProvider referenceSchemaAttributeProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(executor.getEntitySchema(), referenceSchema);
		final ExistingAttributeValueSupplier referenceAttributeValueSupplier =
			existingDataSupplierFactory.getNormalizedReferenceAttributeValueSupplier(representativeReferenceKey);

		primaryOp.apply(
			executor, referenceSchema, target, locale, referenceSchemaAttributeProvider,
			referenceSchema, referenceAttributeValueSupplier
		);
	}

	/**
	 * Applies `primaryOp` to the sortable attribute compounds a virtual partition holds for its owner - the
	 * counterpart of {@link #insertInitialSuiteOfSortableAttributeCompounds} and
	 * {@link #removeEntireSuiteOfSortableAttributeCompounds} for a partition without an index object. A partition may
	 * be virtual only for a reference indexed for filtering, so only the reference-level half of the suite applies: the
	 * entity-level compounds are indexed in the partitions of references indexed for partitioning only. A row the
	 * reference left while it was indexed for filtering only, released to a write taking content out of it, holds the
	 * reference-level half as well and never held the other.
	 *
	 * @param executor                    the mutation executor writing as the partition's owner
	 * @param referenceSchema             the schema describing the reference
	 * @param partition                   the virtual partition the compounds are written into or removed from
	 * @param referenceKey                the reference whose attribute values build the compounds
	 * @param locale                      if non-null, restrict the operation to compounds for this locale
	 * @param existingDataSupplierFactory factory for reading existing attribute values from storage
	 * @param primaryOp                   the insertion or the removal of the compounds
	 * @throws GenericEvitaInternalError when the partition is not one of the reference, or the
	 *                                                         reference's partitions may not be virtual in its scope
	 *                                                         and the partition is not a released row of its former
	 *                                                         indexing
	 */
	static void applyVirtualPartitionCompoundSuite(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull VirtualReferencePartition partition,
		@Nonnull ReferenceKey referenceKey,
		@Nullable Locale locale,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory,
		@Nonnull SortableCompoundOperation primaryOp
	) {
		final RepresentativeReferenceKey partitionKey = partition.getRepresentativeReferenceKey();
		isPremiseValid(
			VirtualReferencePartitionWriter.isPartitionWrittenVirtually(executor, referenceSchema, partition),
			() -> "Virtual partition `" + partition.getIndexKey() + "` is not a partition of `" +
				referenceSchema.getName() + "` that may be virtual, nor a row of its former indexing released to a " +
				"removal!"
		);
		applyReferenceSortableAttributeCompoundSuite(
			executor, referenceSchema, partition,
			new RepresentativeReferenceKey(referenceKey, partitionKey.representativeAttributeValues()),
			locale, existingDataSupplierFactory, primaryOp
		);
	}

	/**
	 * Writes one owner of a partition into an empty partition of the same key, exactly as the partition-local half of
	 * the owner's entering a partition writes it: the owner's primary key, then every piece of the owner's existing
	 * data the partition indexes (see {@link #indexAllExistingData}). Nothing outside the partition is written - not
	 * the referenced-type index advertising the partition, not the facets of the global index, not the membership of
	 * the owner's reduced indexes, not the registry of single-owner partitions - so the partition receives the owner's
	 * representation and nothing else learns that it did.
	 *
	 * This is the write a partition needs when it is built anew for an owner that is already counted everywhere else -
	 * a single-owner partition of a reference whose partitions may be virtual, materialized when it gains its second
	 * owner. Only such partitions are accepted.
	 *
	 * The executor must write as the owner and acquire no index (see
	 * {@link EntityIndexLocalMutationExecutor#createExecutorOfOtherOwner(int)}), so that the owner's data is read from
	 * the owner's own state - its staged state when the root mutation mutates it too - and so that a write reaching
	 * beyond the partition fails rather than lands.
	 *
	 * The partition receives the locales the owner had before the running root mutation - the locales the root
	 * mutation has added to the owner left out, those it has removed from it kept - exactly as every other partition of
	 * the owner holds them until the owner's own mutation applies its changes and moves all of them, this one included,
	 * to the locales the owner has after it. The finalization of the owner's mutation therefore finds the partition
	 * where it finds the others: it adds to it no locale it holds already and removes from it no locale it never
	 * received. An owner the root mutation does not mutate has no pending locale change, and receives the locales it
	 * has.
	 *
	 * @param ownerExecutor   the executor writing as the owner
	 * @param partitionIndex  the empty partition to write the owner into
	 * @param referenceSchema the reference the partition belongs to, as this collection declares it
	 * @throws GenericEvitaInternalError when the index is not a partition of the reference, when
	 *                                                         the reference is not one whose partitions may be
	 *                                                         virtual in the partition's scope or when the partition
	 *                                                         already has the owner
	 */
	static void populatePartitionWithOwner(
		@Nonnull EntityIndexLocalMutationExecutor ownerExecutor,
		@Nonnull EntityIndex partitionIndex,
		@Nonnull ReferenceSchemaContract referenceSchema
	) {
		final ReferencePartition partition = ReferencePartitions.asPartition(partitionIndex);
		isPremiseValid(
			partition != null &&
				referenceSchema.getName().equals(partition.getRepresentativeReferenceKey().referenceName()) &&
				VirtualReferencePartitionWriter.isWrittenVirtually(referenceSchema, partition.getIndexKey().scope()),
			() -> "Index `" + partitionIndex.getIndexKey() + "` is not a partition of `" + referenceSchema.getName() +
				"` that may be virtual!"
		);
		final int ownerPrimaryKey = ownerExecutor.getOwnerPrimaryKey();
		isPremiseValid(
			partitionIndex.insertPrimaryKeyIfMissing(ownerPrimaryKey),
			() -> "Partition " + partitionIndex.getPrimaryKey() + " already has the owner " + ownerPrimaryKey + "!"
		);
		// the locales before the root mutation - the owner's finalization moves the partition to those after it
		populateFilteringPartitionWithOwner(
			ownerExecutor, partitionIndex, referenceSchema, partition.getRepresentativeReferenceKey(), true,
			ownerExecutor.getStoragePartExistingDataFactory()
		);
	}

	/**
	 * Writes what a partition of a reference indexed for filtering only holds of one owner into the partition - the
	 * write set of {@link #indexAllExistingData} for such a reference, whose facets, prices and entity attributes are
	 * indexed only in partitions of references indexed for partitioning: the attributes of the owner's reference, the
	 * sortable attribute compounds of the reference, and the localized compounds of every locale of the owner's
	 * attributes. The owner's primary key is not written - the caller has entered it already, into the index object or
	 * as the partition's registry row.
	 *
	 * @param executor                    the executor writing as the owner
	 * @param target                      the partition - its index object, or a virtual partition whose registry row
	 *                                    alone receives the values
	 * @param referenceSchema             the reference the partition belongs to
	 * @param representativeReferenceKey  the owner's reference whose attributes are written, with the representative
	 *                                    attribute values of the partition
	 * @param localesBeforeMutation       TRUE to write the locales the owner had before the running mutation, FALSE to
	 *                                    write the locales its body has now
	 * @param existingDataSupplierFactory factory supplying the owner's existing data
	 */
	private static void populateFilteringPartitionWithOwner(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull IndexWriteTarget target,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		boolean localesBeforeMutation,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		indexReferenceAttributes(
			executor, referenceSchema, target, representativeReferenceKey, existingDataSupplierFactory
		);
		applyReferenceSortableAttributeCompoundSuite(
			executor, referenceSchema, target, representativeReferenceKey, null,
			existingDataSupplierFactory, AttributeIndexMutator::insertInitialSuiteOfSortableAttributeCompounds
		);
		indexAllLocales(
			executor, executor.getEntitySchema(), target, representativeReferenceKey.referenceKey(),
			executor.getOwnerPrimaryKey(), localesBeforeMutation, existingDataSupplierFactory
		);
	}

	/**
	 * Populates a newly created reduced entity index with all existing indexable data for the owning entity. Called
	 * when an entity's primary key is inserted into the reduced index for the first time — i.e. the first time a
	 * reference to this particular referenced entity is added to the owning entity.
	 *
	 * The method iterates and indexes:
	 * - all facets (all references on the entity that are configured as faceted in the index's scope),
	 * - all locales and attribute locales from the entity body,
	 * - all indexed prices (only when the reference schema is `FOR_FILTERING_AND_PARTITIONING`),
	 * - all indexed entity-level and reference-level attributes, and
	 * - all sortable attribute compounds.
	 *
	 * @param executor                    the mutation executor providing entity schema, container access and index ops
	 * @param targetIndex                 the newly populated reduced entity index
	 * @param entitySchema                the entity schema of the owning entity
	 * @param referenceSchema             the schema of the reference being inserted
	 * @param referenceKey                the actual reference key identifying the referenced entity (used instead of the
	 *                                    index discriminator, which may contain the group PK for group-level indexes)
	 * @param entityPrimaryKey            the primary key of the owning entity being indexed into the reduced index
	 * @param existingDataSupplierFactory factory that supplies the entity's current attributes, prices and references
	 */
	private static void indexAllExistingData(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey,
		boolean entityFirstIndexedInTargetIndex,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		// per-reference fanout: facets are keyed by (referenceKey, entityPrimaryKey) and the
		// idempotency check in `indexAllFacets` ensures duplicates do not pile up when multiple
		// references on the same entity resolve to the same group reduced index
		indexAllFacets(executor, referenceSchema, targetIndex, entityPrimaryKey);

		// per-reference fanout: reference attributes and reference-attribute sortable compounds
		// are keyed by the reference's primary key — each reference contributes its own keys, so
		// every reference must run this branch regardless of whether the entity is already present
		indexAllReferenceLevelAttributes(
			executor, referenceSchema, targetIndex, referenceKey, existingDataSupplierFactory
		);
		insertInitialSuiteOfSortableAttributeCompounds(
			executor, referenceSchema, targetIndex, referenceKey, null, existingDataSupplierFactory
		);

		// entity-level data (locales, prices, entity attributes) is shared across all references
		// resolving to this reduced index — index it exactly once, on the first reference that
		// causes the entity to enter the index. Set-semantic leaves (price indexes) would otherwise
		// either accumulate the same record once (idempotent insert) and then collapse to zero on
		// the first remove leaving subsequent references with a corrupt view
		if (entityFirstIndexedInTargetIndex) {
			// the end of the entity mutation moves the indexes of all references the entity has then to the locales
			// it gained or lost - this index included, so it must start where the others are: at the locales before
			indexAllLocales(
				executor, entitySchema, targetIndex, referenceKey, entityPrimaryKey, true, existingDataSupplierFactory
			);

			indexAllPrices(
				executor, referenceSchema, targetIndex, existingDataSupplierFactory.getPriceSupplier());
			indexAllEntityLevelAttributes(
				executor, referenceSchema, targetIndex, referenceKey, existingDataSupplierFactory
			);
		}
	}

	/**
	 * Indexes the owning entity's locales into `target`: the entity's language for every locale of its body, and
	 * the sortable attribute compounds of every locale its attributes have - either the locales the body has now, or
	 * those it had before the running mutation (see {@link #getLocalesBeforeMutation}).
	 *
	 * A virtual partition receives the compounds only: it keeps no language records - the locales of its only owner
	 * are those of the owner's entity in the global index.
	 *
	 * @param executor                    the mutation executor
	 * @param entitySchema                the entity schema of the owning entity
	 * @param target                      the target the locales are written into
	 * @param referenceKey                the reference key the index belongs to
	 * @param entityPrimaryKey            the primary key of the owning entity
	 * @param localesBeforeMutation       true to index the locales before the running mutation, false to index the
	 *                                    locales the body has now
	 * @param existingDataSupplierFactory factory that supplies the entity's current attributes
	 */
	private static void indexAllLocales(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull EntitySchema entitySchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey,
		boolean localesBeforeMutation,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final WritableEntityStorageContainerAccessor containerAccessor = executor.getContainerAccessor();
		final EntityBodyStoragePart entityCnt = containerAccessor.getEntityStoragePart(
			entitySchema.getName(), entityPrimaryKey, EntityExistence.MUST_EXIST
		);
		final Set<Locale> entityLocales = localesBeforeMutation
			? getLocalesBeforeMutation(containerAccessor, entityCnt.getLocales(), LocaleScope.ENTITY)
			: entityCnt.getLocales();
		final Set<Locale> attributeLocales = localesBeforeMutation
			? getLocalesBeforeMutation(containerAccessor, entityCnt.getAttributeLocales(), LocaleScope.ATTRIBUTE)
			: entityCnt.getAttributeLocales();
		if (target instanceof EntityIndex targetIndex) {
			for (Locale locale : entityLocales) {
				executor.upsertEntityLocaleInTargetIndex(locale, entitySchema, targetIndex, entityPrimaryKey);
			}
		}
		for (Locale locale : attributeLocales) {
			executor.upsertEntityAttributeLocaleInTargetIndex(
				locale, entitySchema, target, referenceKey, existingDataSupplierFactory
			);
		}
	}

	/**
	 * Indexes all faceted references of the owning entity into `targetIndex`. Only references that are currently
	 * stored (not dropped) and whose schema marks them as faceted in the index's scope are processed.
	 *
	 * To avoid redundant schema and trigger lookups the method takes advantage of the fact that references in
	 * {@link ReferencesStoragePart} are stored sorted by reference name — both the schema and the expression trigger
	 * are re-fetched only when the reference name changes between iterations.
	 *
	 * This method is called from {@link #indexAllExistingData} when an entity is first inserted into a reduced index.
	 *
	 * @param executor           the mutation executor; provides the references storage part and schema access
	 * @param referenceSchema    the reference schema for which the reduced index was just created; used as a hint
	 *                           to avoid re-fetching when the current reference name matches
	 * @param targetIndex        the reduced entity index receiving the facet entries
	 * @param entityPrimaryKey   the primary key of the owning entity
	 */
	private static void indexAllFacets(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		int entityPrimaryKey
	) {
		final Scope scope = targetIndex.getIndexKey().scope();
		if (shouldIndexFacetToTargetIndex(targetIndex, referenceSchema, scope, executor)) {
			final ReferencesStoragePart referencesStorageContainer = executor.getReferencesStoragePart();

			ReferenceSchemaContract referenceKeySchema = null;
			FacetExpressionTrigger cachedTrigger = null;
			boolean cachedTriggerResolved = false;
			for (ReferenceContract reference : referencesStorageContainer.getReferences()) {
				final ReferenceKey referenceKey = reference.getReferenceKey();
				final Optional<GroupEntityReference> groupReference = reference.getGroup();

				// we gain advantage of sorted references in the storage container to avoid unnecessary schema lookups
				if (referenceKeySchema == null ||
					!referenceKeySchema.getName().equals(referenceKey.referenceName())) {
					referenceKeySchema = getReferenceSchemaFor(referenceKey, referenceSchema, executor);
					cachedTriggerResolved = false;
				}
				if (reference.exists() && referenceKeySchema.isFacetedInScope(scope)) {
					// cache trigger lookup across consecutive references of the same type
					if (!cachedTriggerResolved) {
						cachedTrigger = executor.getTriggerFor(referenceKey.referenceName(), scope);
						cachedTriggerResolved = true;
					}
					if (cachedTrigger != null && !cachedTrigger.evaluate(
						entityPrimaryKey, referenceKey, executor.getContainerAccessor(),
						executor.getSchemaResolver(), scope
					)) {
						continue;
					}
					final Integer groupId = groupReference
						.filter(Droppable::exists)
						.map(GroupEntityReference::getPrimaryKey)
						.orElse(null);
					targetIndex.addFacet(referenceSchema, referenceKey, groupId, entityPrimaryKey);
				}
			}
		}
	}

	/**
	 * Indexes all existing prices of the owning entity into `targetIndex`. Prices are only indexed when the reference
	 * schema is configured for {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} in the index's scope;
	 * for {@link ReferenceIndexType#FOR_FILTERING} references this method is a no-op.
	 *
	 * Called from {@link #indexAllExistingData} when an entity is first inserted into a reduced index.
	 *
	 * @param executor              the mutation executor coordinating the price index updates
	 * @param referenceSchema       the reference schema; determines whether price indexing applies
	 * @param targetIndex           the reduced entity index into which prices are inserted
	 * @param existingPriceSupplier supplies the entity's current prices and price inner-record handling
	 */
	private static void indexAllPrices(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ExistingPriceSupplier existingPriceSupplier
	) {
		final Scope scope = targetIndex.getIndexKey().scope();
		if (isIndexedReferenceFor(referenceSchema, scope, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)) {
			existingPriceSupplier
				.getExistingPrices()
				.forEach(price ->
					         PriceIndexMutator.priceUpsert(
						         executor,
						         referenceSchema,
						         targetIndex,
						         price.priceKey(),
						         price.innerRecordId(),
						         price.validity(),
						         price.priceWithoutTax(),
						         price.priceWithTax(),
						         price.indexed(),
						         null,
						         existingPriceSupplier.getPriceInnerRecordHandling(),
						         PriceIndexMutator.createPriceProvider(price)
					         )
				);
		}
	}

	/**
	 * Indexes the entity-level (owning-entity) attributes of the given entity into `targetIndex`. The
	 * one-shot half of the attribute fanout: entity attributes are keyed by the owner entity's PK and
	 * are shared across all references resolving to the same reduced index, so this branch fires
	 * exactly once per (entity, index) pair when the entity first enters the index.
	 *
	 * Entity-level attributes are only indexed when the reference schema is configured for
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} in the index's scope; otherwise the
	 * reduced index does not expose entity attribute lookups.
	 */
	private static void indexAllEntityLevelAttributes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		// only index entity-level attributes when the reference is configured for filtering and partitioning;
		// otherwise the reduced index does not expose entity attribute lookups and we can skip the work
		final Scope scope = targetIndex.getIndexKey().scope();
		if (isIndexedReferenceFor(referenceSchema, scope, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)) {
			final EntitySchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema);

			existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier()
				.getAttributeValues()
				.forEach(
					attribute ->
						AttributeIndexMutator.executeAttributeUpsert(
							executor,
							referenceSchema,
							attributeSchemaProvider,
							NO_EXISTING_VALUE_SUPPLIER,
							targetIndex,
							targetIndex,
							attribute.key(),
							Objects.requireNonNull(attribute.value()),
							false,
							false
						)
				);
		}
	}

	/**
	 * Indexes the reference-level attributes of the given reference into `targetIndex`. Reference-level
	 * attributes are keyed by the reference's primary key (the referenced entity's PK), not the owner
	 * entity's PK, so two different references on the same owner contribute under different cardinality
	 * keys and must be indexed independently — this is the per-reference half of
	 * {@link #indexAllEntityLevelAttributes} that {@link #indexAllExistingData} fires for every
	 * reference resolving to a given group reduced index.
	 */
	private static void indexAllReferenceLevelAttributes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final RepresentativeReferenceKey indexRrk = extractRepresentativeReferenceKey(targetIndex);
		final RepresentativeReferenceKey rrk = new RepresentativeReferenceKey(
			referenceKey, indexRrk.representativeAttributeValues()
		);

		// for grouped references (RGEI), key the reference-attribute FilterIndex records on the
		// referenced entity PK instead of the owner PK — this is what enables REFERENCE_ATTRIBUTE
		// histogram boundary resolution on grouped references (matches the RTEI scheme established
		// in `referenceInsertPerComponent` where `executeWithDifferentPrimaryKeyToIndex` swaps the
		// recordId to the reduced-index PK before inserting into the RTEI attribute FilterIndex)
		final Runnable indexReferenceAttributes = () -> indexReferenceAttributes(
			executor, referenceSchema, targetIndex, rrk, existingDataSupplierFactory
		);
		if (targetIndex instanceof ReducedGroupEntityIndex) {
			executor.executeWithDifferentPrimaryKeyToIndex(
				(indexType, target) -> rrk.primaryKey(), indexReferenceAttributes
			);
		} else {
			indexReferenceAttributes.run();
		}
	}

	/**
	 * Indexes the attributes of the reference the representative reference key identifies into `target`.
	 * Owner-local reference ordering stays in the reference rows.
	 *
	 * @param executor                    the mutation executor
	 * @param referenceSchema             the schema of the reference
	 * @param target                      the target the attributes are written into - an index object, or a virtual
	 *                                    partition the registry of single-owner partitions alone receives them for
	 * @param representativeReferenceKey  the reference whose attributes are indexed, with the representative attribute
	 *                                    values of the index it belongs to
	 * @param existingDataSupplierFactory factory that supplies the entity's current reference attributes
	 */
	private static void indexReferenceAttributes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull IndexWriteTarget target,
		@Nonnull RepresentativeReferenceKey representativeReferenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final ReferenceSchemaAttributeAndCompoundSchemaProvider referenceSchemaAttributeProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(executor.getEntitySchema(), referenceSchema);
		existingDataSupplierFactory
			.getNormalizedReferenceAttributeValueSupplier(representativeReferenceKey)
			.getAttributeValues()
			.forEach(attribute -> AttributeIndexMutator.executeAttributeUpsert(
				executor, referenceSchema, referenceSchemaAttributeProvider, NO_EXISTING_VALUE_SUPPLIER,
				target, target, attribute.key(), Objects.requireNonNull(attribute.value()), false, false
			));
	}

	/**
	 * Removes data for a reference leaving a reduced index, including shared entity data if the owner leaves too.
	 *
	 * This is the symmetric counterpart of {@link #indexAllExistingData} and follows the same ordering in reverse:
	 * facets, locales, prices, entity-level and reference-level attributes, and sortable attribute compounds.
	 *
	 * @param executor                    the mutation executor providing entity schema, container access and index ops
	 * @param targetIndex                 the reduced entity index from which data is removed
	 * @param entitySchema                the entity schema of the owning entity
	 * @param referenceSchema             the schema of the reference being removed
	 * @param referenceKey                the actual reference key identifying the referenced entity (used instead of the
	 *                                    index discriminator, which may contain the group PK for group-level indexes)
	 * @param entityPrimaryKey            the primary key of the owning entity being de-indexed from the reduced index
	 * @param entityFullyRemovedFromTargetIndex whether the owner leaves this index with the reference
	 * @param existingDataSupplierFactory factory supplying the entity's current attributes, prices and references
	 */
	private static void removeAllExistingData(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull EntitySchema entitySchema,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull ReferenceKey referenceKey,
		int entityPrimaryKey,
		boolean entityFullyRemovedFromTargetIndex,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final String entityType = entitySchema.getName();

		// For duplicate-capable references, keep the owner's facets while another row keeps it in this index.
		if (entityFullyRemovedFromTargetIndex || !referenceSchema.getCardinality().allowsDuplicates()) {
			// removeAllFacets skips absent memberships, so repeated removals from the same index are safe.
			removeAllFacets(executor, referenceSchema, targetIndex, entityPrimaryKey);
		}

		// per-reference fanout: reference attributes and reference-attribute sortable compounds are
		// keyed by this reference's primary key — each reference owns its own keys, so every
		// reference removal must run this branch regardless of whether other references keep the
		// entity present in the target index
		removeAllReferenceLevelAttributes(
			executor, referenceSchema, targetIndex, referenceKey, existingDataSupplierFactory
		);
		removeEntireSuiteOfSortableAttributeCompounds(
			executor, referenceSchema, targetIndex, referenceKey, null, existingDataSupplierFactory
		);

		// entity-level data (locales, prices, entity attributes) is shared across all references
		// resolving to this reduced index — de-index it exactly once, on the last reference whose
		// removal causes the entity to leave the index entirely. Without this gating, set-semantic
		// leaves (price indexes) would have their bucket destroyed by the first reference's removal
		// while sibling references still expect the data to be present
		if (entityFullyRemovedFromTargetIndex) {
			final WritableEntityStorageContainerAccessor containerAccessor = executor.getContainerAccessor();
			final EntityBodyStoragePart entityCnt = containerAccessor.getEntityStoragePart(
				entityType, entityPrimaryKey, EntityExistence.MUST_EXIST);

			// the entity body changes its locales the moment their first or last value lands, while the indexes learn
			// about it only at the end of the entity mutation - and that step visits the reduced indexes of the
			// references the entity still has, which this one no longer is; so this index holds the locales before the
			// mutation: a locale this mutation removed is still here, a locale it added has never arrived
			for (Locale locale : getLocalesBeforeMutation(
				containerAccessor, entityCnt.getLocales(), LocaleScope.ENTITY
			)) {
				executor.removeEntityLocaleInTargetIndex(
					locale, entitySchema, targetIndex, entityPrimaryKey
				);
			}
			for (Locale locale : getLocalesBeforeMutation(
				containerAccessor, entityCnt.getAttributeLocales(), LocaleScope.ATTRIBUTE
			)) {
				executor.removeEntityAttributeLocaleInTargetIndex(
					locale, entitySchema, targetIndex, referenceKey, existingDataSupplierFactory
				);
			}

			removeAllPrices(
				executor, referenceSchema, targetIndex, existingDataSupplierFactory.getPriceSupplier()
			);
			removeAllEntityLevelAttributes(
				executor, referenceSchema, targetIndex, referenceKey, existingDataSupplierFactory
			);
		}
	}

	/**
	 * Returns the locales of one kind the entity had before its current mutation started - the locales its global
	 * index and its reduced indexes hold until {@link EntityIndexLocalMutationExecutor#applyChanges()} moves the global
	 * index and the indexes of the references the entity has then to the locales the mutation added or removed. The
	 * entity body, by contrast, changes its locales the moment the first or the last localized value lands, so its
	 * current locales differ from those of the indexes by exactly the locales added and removed so far.
	 *
	 * A reduced index the entity enters or leaves in the middle of the mutation, and the global index of the scope the
	 * entity leaves or enters when the mutation changes its scope, must therefore be populated or cleared with these
	 * locales, whichever order the mutation lists its local mutations in: an index cleared of the current locales would
	 * be asked for a locale it never received, an index populated with them would receive a locale the end of the
	 * mutation adds again, or keep a locale the end of the mutation does not remove.
	 *
	 * @param containerAccessor the accessor tracking the locales the mutation added and removed so far
	 * @param currentLocales    the locales of the given kind the entity body has now
	 * @param scope             the kind of locales - {@link LocaleScope#ENTITY} or {@link LocaleScope#ATTRIBUTE}
	 * @return the locales of the given kind before the mutation, `currentLocales` itself when the mutation changed none
	 */
	@Nonnull
	static Set<Locale> getLocalesBeforeMutation(
		@Nonnull WritableEntityStorageContainerAccessor containerAccessor,
		@Nonnull Set<Locale> currentLocales,
		@Nonnull LocaleScope scope
	) {
		final LocaleWithScope[] addedLocales = containerAccessor.getAddedLocales();
		final LocaleWithScope[] removedLocales = containerAccessor.getRemovedLocales();
		if (addedLocales.length == 0 && removedLocales.length == 0) {
			return currentLocales;
		}
		final Set<Locale> localesBefore = new HashSet<>(currentLocales);
		for (LocaleWithScope addedLocale : addedLocales) {
			if (addedLocale.scope().contains(scope)) {
				localesBefore.remove(addedLocale.locale());
			}
		}
		for (LocaleWithScope removedLocale : removedLocales) {
			if (removedLocale.scope().contains(scope)) {
				localesBefore.add(removedLocale.locale());
			}
		}
		return localesBefore;
	}

	/**
	 * Removes all faceted references of the owning entity from `targetIndex`. The inverse of {@link #indexAllFacets}.
	 *
	 * Only references that are currently stored (not dropped) and whose schema marks them as faceted in the index's
	 * scope are processed. The same sorted-iteration schema-caching optimization as in {@link #indexAllFacets} is
	 * applied to avoid redundant schema look-ups.
	 *
	 * @param executor           the mutation executor; provides the references storage part and schema access
	 * @param referenceSchema    the reference schema for which the reduced index is being cleaned up; used as a hint
	 * @param targetIndex        the reduced entity index from which facet entries are removed
	 * @param entityPrimaryKey   the primary key of the owning entity
	 */
	private static void removeAllFacets(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		int entityPrimaryKey
	) {
		final Scope scope = targetIndex.getIndexKey().scope();
		if (shouldIndexFacetToTargetIndex(targetIndex, referenceSchema, scope, executor)) {
			final ReferencesStoragePart referencesStorageContainer = executor.getReferencesStoragePart();

			ReferenceSchemaContract referenceKeySchema = null;
			for (ReferenceContract reference : referencesStorageContainer.getReferences()) {
				final ReferenceKey referenceKey = reference.getReferenceKey();
				// we gain advantage of sorted references in the storage container to avoid unnecessary schema lookups
				referenceKeySchema =
					referenceKeySchema == null ||
						!referenceKeySchema.getName().equals(referenceKey.referenceName())
						? getReferenceSchemaFor(referenceKey, referenceSchema, executor)
						: referenceKeySchema;
				if (reference.exists() && referenceKeySchema.isFacetedInScope(scope)
					&& wasFaceted(targetIndex, referenceKey, entityPrimaryKey)) {
					removeFacetInIndexInternal(
						targetIndex, referenceSchema, entityPrimaryKey, reference
					);
				}
			}
		}
	}

	/**
	 * Removes the facet membership in the stored row's group if present.
	 *
	 * During cross-reference propagation, the facet may have already been moved to a different group by
	 * direct processing (e.g. via {@link #referenceInsertPerComponent}). In that case, the storage-derived
	 * group is stale and the facet does not exist in the old group bucket. The method handles this
	 * gracefully by checking facet presence before removal via {@link #isFacetPresentInGroup}.
	 *
	 * @param index              the entity index where the facet is to be removed
	 * @param referenceSchema    the schema of the reference that identifies the facet
	 * @param entityPrimaryKey   the primary key of the entity whose facet is to be removed
	 * @param existingReference  the existing reference containing the facet key and optional group information
	 */
	static void removeFacetInIndexInternal(
		@Nonnull EntityIndex index,
		@Nonnull ReferenceSchemaContract referenceSchema,
		int entityPrimaryKey,
		@Nonnull ReferenceContract existingReference
	) {
		final ReferenceKey referenceKey = existingReference.getReferenceKey();
		final Integer groupId = existingReference.getGroup()
			.filter(Droppable::exists)
			.map(EntityReferenceContract::getPrimaryKey)
			.orElse(null);
		// only remove from the group if the facet is actually present there — during
		// cross-reference propagation the direct processing path may have already moved
		// the facet, making the storage-derived group stale
		if (isFacetPresentInGroup(index, referenceKey, groupId, entityPrimaryKey)) {
			index.removeFacet(referenceSchema, referenceKey, groupId, entityPrimaryKey);
		}
	}

	/**
	 * Removes all indexed prices of the owning entity from `targetIndex`. The inverse of {@link #indexAllPrices}.
	 *
	 * Prices are only removed when the reference schema is configured for
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} in the index's scope; otherwise this method is
	 * a no-op.
	 *
	 * @param executor              the mutation executor coordinating the price index updates
	 * @param referenceSchema       the reference schema; determines whether price de-indexing applies
	 * @param targetIndex           the reduced entity index from which prices are removed
	 * @param existingPriceSupplier supplies the entity's current prices needed for the removal key
	 */
	private static void removeAllPrices(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ExistingPriceSupplier existingPriceSupplier
	) {
		final Scope scope = targetIndex.getIndexKey().scope();
		if (isIndexedReferenceFor(referenceSchema, scope, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)) {
			existingPriceSupplier.getExistingPrices()
				.forEach(
					price -> PriceIndexMutator.priceRemove(
						executor,
						referenceSchema,
						targetIndex,
						price.priceKey(),
						existingPriceSupplier
					)
				);
		}
	}

	/**
	 * Removes the entity-level (owning-entity) attributes of the given entity from `targetIndex`. The
	 * counterpart of {@link #indexAllEntityLevelAttributes}: entity attributes are keyed by the owner
	 * entity's PK and are shared across all references resolving to the same reduced index, so this
	 * branch fires exactly once per (entity, index) pair when the entity is fully leaving the index.
	 *
	 * Entity-level attributes are only de-indexed when the reference schema is configured for
	 * {@link ReferenceIndexType#FOR_FILTERING_AND_PARTITIONING} in the index's scope; otherwise the
	 * reduced index never received the entity attribute records to begin with.
	 */
	private static void removeAllEntityLevelAttributes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		// only de-index entity-level attributes when the reference is configured for filtering and
		// partitioning; otherwise the reduced index never received entity attribute records to begin with
		final Scope scope = targetIndex.getIndexKey().scope();
		if (isIndexedReferenceFor(referenceSchema, scope, ReferenceIndexType.FOR_FILTERING_AND_PARTITIONING)) {
			final EntitySchemaAttributeAndCompoundSchemaProvider attributeSchemaProvider =
				new EntitySchemaAttributeAndCompoundSchemaProvider(entitySchema);

			existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier()
				.getAttributeValues()
				.forEach(attribute ->
					         AttributeIndexMutator.executeAttributeRemoval(
						         executor,
						         referenceSchema,
						         attributeSchemaProvider,
						         existingDataSupplierFactory.getNormalizedEntityAttributeValueSupplier(),
						         targetIndex,
						         targetIndex,
						         attribute.key(),
						         false,
						         false
					         )
				);
		}
	}

	/**
	 * Removes the reference-level attributes of the given reference from `targetIndex`. The per-reference
	 * counterpart of {@link #removeAllEntityLevelAttributes}. In group indexes the attribute records use the
	 * referenced entity's key, so each reference removal drops its own records.
	 *
	 * @param executor mutation executor supplying the owner schema and record ID
	 * @param referenceSchema schema of the removed reference
	 * @param targetIndex reduced index from which the reference data is removed
	 * @param referenceKey key of the removed reference
	 * @param existingDataSupplierFactory provider of the owner's current reference attributes
	 */
	private static void removeAllReferenceLevelAttributes(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull AbstractReducedEntityIndex targetIndex,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull ExistingDataSupplierFactory existingDataSupplierFactory
	) {
		final EntitySchema entitySchema = executor.getEntitySchema();
		final RepresentativeReferenceKey indexRrk = extractRepresentativeReferenceKey(targetIndex);
		final RepresentativeReferenceKey rrk = new RepresentativeReferenceKey(
			referenceKey, indexRrk.representativeAttributeValues()
		);
		final ReferenceSchemaAttributeAndCompoundSchemaProvider referenceSchemaAttributeProvider =
			new ReferenceSchemaAttributeAndCompoundSchemaProvider(
				entitySchema, referenceSchema
			);

		final ExistingAttributeValueSupplier referenceAttributeValueSupplier = existingDataSupplierFactory
			.getNormalizedReferenceAttributeValueSupplier(rrk);
		// mirror the RGEI re-keying performed during insert: reference-attribute FilterIndex records
		// on grouped reduced indexes live under the referenced entity PK, not the owner PK
		final Runnable removeReferenceAttributes = () -> referenceAttributeValueSupplier
			.getAttributeValues()
			.forEach(attribute -> AttributeIndexMutator.executeAttributeRemoval(
				executor, referenceSchema, referenceSchemaAttributeProvider, referenceAttributeValueSupplier,
				targetIndex, targetIndex, attribute.key(), false, false
			));
		if (targetIndex instanceof ReducedGroupEntityIndex) {
			executor.executeWithDifferentPrimaryKeyToIndex(
				(indexType, target) -> rrk.primaryKey(), removeReferenceAttributes
			);
		} else {
			removeReferenceAttributes.run();
		}
	}

	/**
	 * Reads the histogram source attribute value for the given trigger, dispatching to either
	 * reference attribute or referenced entity attribute depending on the value source.
	 *
	 * @param executor        the mutation executor
	 * @param referenceKey    the reference key
	 * @param resolution      the value descriptor specifying source type, attribute name, and entity type
	 * @param refAttrSupplier supplier for reference attribute values
	 * @param locale          the locale for localized attributes, or `null`
	 * @return the raw attribute value, or null if not present
	 */
	@Nullable
	private static Serializable readHistogramSourceValue(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull HistogramValueDescriptor resolution,
		@Nonnull ExistingAttributeValueSupplier refAttrSupplier,
		@Nullable Locale locale,
		@Nonnull Scope scope
	) {
		if (resolution.source() == HistogramValueSource.REFERENCE_ATTRIBUTE) {
			return readReferenceAttributeValue(refAttrSupplier, resolution.sourceAttributeName(), locale);
		} else if (resolution.source() == HistogramValueSource.REFERENCED_ENTITY_ATTRIBUTE) {
			return ((ContainerizedLocalMutationExecutor) executor.getContainerAccessor())
				.readReferencedEntityAttribute(
					Objects.requireNonNull(resolution.sourceEntityType()),
					referenceKey.primaryKey(),
					resolution.sourceAttributeName(),
					locale,
					scope
				);
		} else {
			throw new GenericEvitaInternalError("Unexpected histogram value source: " + resolution.source());
		}
	}

	/**
	 * Resolves the set of locales a histogram trigger's values are enumerated over. For a non-localized source returns
	 * a singleton set with a `null` locale. A localized referenced-entity attribute is enumerated over the locales of
	 * the referenced entity's attributes.
	 *
	 * A localized reference attribute is enumerated over the locales the reference holds a value of the source
	 * attribute in, read through `refAttrSupplier` - storage before the mutation for the withdrawal, storage after it
	 * for the final add, the full entity body for the scope-change re-index. A value with a `??` default is contributed
	 * in every locale of the owner entity in which the reference has no value of its own, because a query admits an
	 * owner by all its locales, associated data included, and the histogram synthesizes no default at read time. Its
	 * set therefore adds the entity's locales (`EntityBodyStoragePart#getLocales`) as the in-flight body has them at
	 * this moment: every mutation that may change them withdraws the references carrying such a value before it is
	 * applied (`handler/EntityLocaleFanOut`), so a withdrawal reads the set the reference's last add used, and the
	 * final add of the run reads the set the run left. The removal of the whole entity is the one path no such
	 * withdrawal precedes: it removes the references before the attributes and associated data, and a removed
	 * reference may take a locale its sibling still holds the default in, so it reads the entity's locales from before
	 * the removal started.
	 *
	 * The entity's locales are not read through the supplier, which answers the attribute locales the entity had
	 * before the whole upsert - at the final add too - and, after a scope change, only those of the entity's own
	 * attributes.
	 *
	 * @param executor        the mutation executor
	 * @param referenceKey    the reference key
	 * @param resolution      the value descriptor
	 * @param refAttrSupplier supplier of the reference's attribute values
	 * @return set of locales (contains `null` for non-localized)
	 */
	@Nonnull
	private static Set<Locale> resolveHistogramLocales(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull HistogramValueDescriptor resolution,
		@Nonnull ExistingAttributeValueSupplier refAttrSupplier
	) {
		if (!resolution.localized()) {
			return Collections.singleton(null);
		}
		if (resolution.source() == HistogramValueSource.REFERENCE_ATTRIBUTE) {
			final Set<Locale> locales = resolveReferenceValueLocales(resolution.sourceAttributeName(), refAttrSupplier);
			if (resolution.defaultValue() == null) {
				return locales == null ? Collections.emptySet() : locales;
			}
			final Set<Locale> defaultedLocales = resolveDefaultedEntityLocales(executor);
			if (locales == null) {
				return defaultedLocales;
			}
			locales.addAll(defaultedLocales);
			return locales;
		} else if (resolution.source() == HistogramValueSource.REFERENCED_ENTITY_ATTRIBUTE) {
			return ((ContainerizedLocalMutationExecutor) executor.getContainerAccessor())
				.getReferencedEntityAttributeLocales(
					Objects.requireNonNull(resolution.sourceEntityType()),
					referenceKey.primaryKey()
				);
		} else {
			throw new GenericEvitaInternalError("Unexpected histogram value source: " + resolution.source());
		}
	}

	/**
	 * Returns the locales the reference holds a value of the source attribute in. The set is allocated only when the
	 * reference holds such a value, and the caller owns it.
	 *
	 * @param sourceAttributeName the localized attribute the histogram value is read from
	 * @param refAttrSupplier     supplier of the reference's attribute values
	 * @return a new mutable set of the locales, or `null` when the reference holds no value of the attribute
	 */
	@Nullable
	private static Set<Locale> resolveReferenceValueLocales(
		@Nonnull String sourceAttributeName,
		@Nonnull ExistingAttributeValueSupplier refAttrSupplier
	) {
		Set<Locale> locales = null;
		final Iterator<AttributeValue> attributeValues = refAttrSupplier.getAttributeValues().iterator();
		while (attributeValues.hasNext()) {
			final AttributeKey attributeKey = attributeValues.next().key();
			if (attributeKey.locale() != null && sourceAttributeName.equals(attributeKey.attributeName())) {
				if (locales == null) {
					locales = new HashSet<>();
				}
				locales.add(attributeKey.locale());
			}
		}
		return locales;
	}

	/**
	 * Returns the locales a `??` default covers: every locale of the owner entity as its in-flight body has them now,
	 * or, while the whole entity is being removed, as it had them before the removal started.
	 *
	 * @param executor the mutation executor
	 * @return the entity's locales, possibly an unmodifiable view of the entity body
	 */
	@Nonnull
	private static Set<Locale> resolveDefaultedEntityLocales(@Nonnull EntityIndexLocalMutationExecutor executor) {
		final ContainerizedLocalMutationExecutor storageAccessor =
			(ContainerizedLocalMutationExecutor) executor.getContainerAccessor();
		final Set<Locale> entityLocales = storageAccessor.getEntityStoragePart(
			executor.getEntityType(), storageAccessor.getEntityPrimaryKey(), EntityExistence.MUST_EXIST
		).getLocales();
		return storageAccessor.isEntityRemovedEntirely() ?
			getLocalesBeforeMutation(storageAccessor, entityLocales, LocaleScope.ENTITY) : entityLocales;
	}

	/**
	 * Withdraws values of a trigger whose condition holds against current storage. Every value must be present for the
	 * owner in the locale bucket of the index holding the histograms of the reference: the referenced-type index of an
	 * ungrouped reference, or the histogram store of the group of a grouped one (see
	 * {@link GroupHistogramEntityIndex}). The condition held, so the value was added there and the index exists.
	 *
	 * What happens when something is missing follows the executor's {@link MissingHistogramValueBehavior}:
	 *
	 * - `REFUSE` fails at the first absent value or index; the values checked before it have already been removed by
	 *   this call.
	 * - `REPORT` logs every value it cannot withdraw and skips only that value: a missing value skips the value, and a
	 *   missing index skips every value. Everything else is withdrawn as under `REFUSE`.
	 *
	 * Session writes use the configured behavior. Committed WAL replay uses `REPORT`.
	 *
	 * Diagnostic messages are constructed only when something is missing.
	 *
	 * @param executor the mutation executor
	 * @param referenceKey the reference including its internal primary key
	 * @param histogramName the histogram definition name
	 * @param locale the locale, or `null` for non-localized values
	 * @param values the nonempty array of values to withdraw
	 * @param ownerPK the owner primary key
	 * @param groupId the group primary key, or `null` when ungrouped
	 * @param scope the current scope
	 * @param indexedDecimalPlaces the source attribute's indexed decimal places
	 */
	private static void removeHistogramValuesAssertingPresence(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable[] values,
		int ownerPK,
		@Nullable Integer groupId,
		@Nonnull Scope scope,
		int indexedDecimalPlaces
	) {
		final EntityIndexKey histogramIndexKey = histogramIndexKey(referenceKey.referenceName(), groupId, scope);
		final EntityIndex index = executor.getIndexIfExists(histogramIndexKey);
		final HistogramCapableEntityIndex histogramIndex = asHistogramCapableIndexIfPresent(
			index, histogramIndexKey.type(), referenceKey.referenceName(), histogramName, scope
		);
		if (histogramIndex == null) {
			// no index holding the histograms of the reference - nothing of it can be withdrawn
			for (final Serializable value : values) {
				refuseOrReportMissingHistogramValue(
					executor, referenceKey, histogramName, locale, value, ownerPK, groupId, -1, scope
				);
			}
			return;
		}
		for (final Serializable value : values) {
			if (isValueInHistogram(histogramIndex, histogramName, locale, value, ownerPK)) {
				// registered for modification, so the change is persisted and an index it empties is dropped
				executor.getOrCreateIndex(histogramIndexKey);
				histogramIndex.removeHistogramValue(histogramName, locale, value, ownerPK, indexedDecimalPlaces);
			} else {
				refuseOrReportMissingHistogramValue(
					executor, referenceKey, histogramName, locale, value, ownerPK, groupId,
					Objects.requireNonNull(index).getPrimaryKey(), scope
				);
			}
		}
	}

	/**
	 * Handles one missing value using the executor's effective {@link MissingHistogramValueBehavior}. `REPORT` logs
	 * the diagnostic at error level and returns so the caller can skip the value. Other behaviors throw the error.
	 * The log line starts with `Cannot withdraw histogram value` and carries the same diagnostic as the error.
	 *
	 * @param executor the mutation executor, which carries the behavior on a missing histogram value
	 * @param referenceKey the reference including its internal primary key
	 * @param histogramName the histogram definition name
	 * @param locale the locale, or `null`
	 * @param value the missing value
	 * @param ownerPK the owner primary key
	 * @param groupId the group primary key, or `null`
	 * @param histogramIndexPrimaryKey the primary key of the index the value is missing from, or `-1` when the index
	 *                                 itself is missing
	 * @param scope the current scope
	 * @throws GenericEvitaInternalError when the effective behavior requires refusal
	 */
	private static void refuseOrReportMissingHistogramValue(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int ownerPK,
		@Nullable Integer groupId,
		int histogramIndexPrimaryKey,
		@Nonnull Scope scope
	) {
		final String description = describeMissingHistogramValue(
			executor, referenceKey, histogramName, locale, value, ownerPK, groupId, histogramIndexPrimaryKey, scope
		);
		if (executor.getMissingHistogramValueBehavior() != MissingHistogramValueBehavior.REPORT) {
			throw new GenericEvitaInternalError(description);
		}
		LoggerFactory.getLogger(ReferenceIndexMutator.class).error(
			description + " The value is not withdrawn and the write continues: missing histogram values are " +
				"reported, not refused."
		);
	}

	/**
	 * Describes a value the withdrawal cannot find, only after a presence check fails. A histogram index primary key
	 * of `-1` means that the index holding the histograms of the reference - the histogram store of the group, or the
	 * referenced-type index of an ungrouped reference - is missing.
	 *
	 * @param executor the mutation executor
	 * @param referenceKey the reference including its internal primary key
	 * @param histogramName the histogram definition name
	 * @param locale the locale, or `null`
	 * @param value the missing value
	 * @param ownerPK the owner primary key
	 * @param groupId the group primary key, or `null`
	 * @param histogramIndexPrimaryKey the primary key of the index the value is missing from, or `-1` when the index
	 *                                 itself is missing
	 * @param scope the current scope
	 * @return the description of the missing contribution
	 */
	@Nonnull
	private static String describeMissingHistogramValue(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull ReferenceKey referenceKey,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int ownerPK,
		@Nullable Integer groupId,
		int histogramIndexPrimaryKey,
		@Nonnull Scope scope
	) {
		return "Cannot withdraw histogram value: entity type `" + executor.getEntitySchema().getName() +
			"`, owner primary key " + ownerPK + ", reference " + referenceKey + " (internal primary key " +
			referenceKey.internalPrimaryKey() + "), group " + groupId + ", histogram `" + histogramName +
			"`, locale " + locale + ", value " + value + ", histogram index primary key " + histogramIndexPrimaryKey +
			", scope " + scope +
			". The index, histogram, locale bucket and value-owner pair must exist for withdrawal.";
	}

	/**
	 * Removes histogram values present for the owner from the index holding the histograms of the reference - the
	 * histogram store of the group, or the referenced-type index of an ungrouped reference - when the whole entity
	 * leaves the scope's indexes - by its removal or by unindexing from the scope - because every reference of the
	 * owner leaves together. Presence is not asserted: asserting would require evaluating each reference's condition
	 * on every such removal.
	 *
	 * Values may be `Number` instances (for plain-numeric histograms) or `Range` instances (for
	 * range-typed histograms). The downstream index APIs accept `Serializable` directly.
	 *
	 * @param executor             the mutation executor
	 * @param referenceName        the reference name
	 * @param histogramName        the histogram definition name
	 * @param locale               the locale, or `null` for non-localized
	 * @param values               the histogram values to remove (`Number` or `Range` instances)
	 * @param ownerPK              the primary key of the owner entity
	 * @param groupId              the group primary key (null for ungrouped)
	 * @param scope                the current scope
	 * @param indexedDecimalPlaces the source attribute schema's indexed decimal places, threaded to the
	 *                             histogram-index write boundary for scale normalization
	 */
	private static void removeHistogramValuesPresentForOwner(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull String referenceName,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable[] values,
		int ownerPK,
		@Nullable Integer groupId,
		@Nonnull Scope scope,
		int indexedDecimalPlaces
	) {
		final EntityIndexKey histogramIndexKey = histogramIndexKey(referenceName, groupId, scope);
		final HistogramCapableEntityIndex histogramIndex = asHistogramCapableIndexIfPresent(
			executor.getIndexIfExists(histogramIndexKey), histogramIndexKey.type(), referenceName, histogramName, scope
		);
		if (histogramIndex != null) {
			for (final Serializable value : values) {
				if (isValueInHistogram(histogramIndex, histogramName, locale, value, ownerPK)) {
					// registered for modification, so the change is persisted and an index it empties is dropped
					executor.getOrCreateIndex(histogramIndexKey);
					histogramIndex.removeHistogramValue(histogramName, locale, value, ownerPK, indexedDecimalPlaces);
				}
			}
		}
	}

	/**
	 * Returns the key of the index holding the histograms of a reference: the histogram store of the group for a
	 * grouped reference - one per reference, group and scope, whatever reduced indexes the group spans - and the
	 * referenced-type index of the reference for an ungrouped one.
	 *
	 * @param referenceName the reference name
	 * @param groupId       the group primary key, or `null` when ungrouped
	 * @param scope         the current scope
	 * @return the key of the index holding the histograms
	 */
	@Nonnull
	private static EntityIndexKey histogramIndexKey(
		@Nonnull String referenceName,
		@Nullable Integer groupId,
		@Nonnull Scope scope
	) {
		return groupId == null ?
			new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName) :
			GroupHistogramEntityIndex.keyOf(referenceName, groupId, scope);
	}

	/**
	 * Checks whether the histogram index contains the given (value, ownerPK) pair. Returns `false`
	 * when the histogram index is null, the FilterIndex for the locale is null, or the specific value
	 * bucket does not contain the ownerPK.
	 *
	 * This is an O(log n) point lookup: `getInvertedIndex().getRecordsEqualTo(normalizedValue)` fetches
	 * only the bucket keyed by the probe value (an empty bitmap on miss) rather than scanning every
	 * bucket, and RoaringBitmap `contains()` is O(1).
	 *
	 * The stored bucket values are canonicalized (e.g. a scaled `Integer` for a `BigDecimal` value type)
	 * at the histogram-index write boundary, so the probe `value` is canonicalized through the histogram
	 * index's own normalizer before the lookup — otherwise a raw `BigDecimal`/`BigDecimalNumberRange`
	 * would never match its stored (scaled / re-encoded) counterpart and the guard would suppress a valid
	 * removal.
	 *
	 * @param entityIndex          the histogram-capable entity index
	 * @param histogramName        the histogram definition name
	 * @param locale               the locale, or `null` for non-localized
	 * @param value                the value to check
	 * @param ownerPK              the owner PK to check
	 * @return `true` if the histogram contains the (value, ownerPK) pair
	 */
	private static boolean isValueInHistogram(
		@Nonnull HistogramCapableEntityIndex entityIndex,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int ownerPK
	) {
		final HistogramIndex histogramIndex = entityIndex.getHistogramIndex(histogramName);
		if (histogramIndex == null) {
			return false;
		}
		final FilterIndex filterIndex = histogramIndex.getFilterIndex(locale);
		if (filterIndex == null) {
			return false;
		}
		// buckets store the canonicalized key (e.g. a scaled Integer for a BigDecimal value type), so the raw
		// probe must be normalized through the same path before the lookup
		final Serializable normalizedValue = histogramIndex.normalizeValue(value);
		// direct O(log n) tree lookup for the single bucket keyed by the normalized value - avoids materializing the
		// entire histogram just to test membership in one bucket (getRecordsEqualTo returns an empty bitmap on miss)
		return filterIndex.getInvertedIndex().getRecordsEqualTo(normalizedValue).contains(ownerPK);
	}

	/**
	 * Inserts a raw attribute value into the histogram index, preserving the attribute's original numeric type.
	 * Handles both scalar and array attribute values. If the raw value is null and a default is defined in the
	 * resolution, the default is used. If both are null, no entry is created.
	 *
	 * @param executor      the mutation executor
	 * @param referenceName the reference name
	 * @param histogramName the histogram definition name
	 * @param locale        the locale for localized histograms, or `null` for non-localized
	 * @param resolution    the value resolution metadata
	 * @param rawValue      the raw attribute value (may be null)
	 * @param ownerPK       the primary key of the owner entity
	 * @param groupId       the group primary key (null for ungrouped)
	 * @param scope         the current scope
	 */
	private static void insertHistogramValues(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull String referenceName,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull HistogramValueDescriptor resolution,
		@Nullable Serializable rawValue,
		int ownerPK,
		@Nullable Integer groupId,
		@Nonnull Scope scope
	) {
		final Class<? extends Serializable> plainType = resolution.plainType();
		final int indexedDecimalPlaces = resolution.indexedDecimalPlaces();
		if (rawValue == null) {
			// apply default value if specified (already converted to plainType at build time)
			if (resolution.defaultValue() != null) {
				insertSingleHistogramValue(
					executor, referenceName, histogramName, locale,
					resolution.defaultValue(), ownerPK, groupId, scope, plainType, indexedDecimalPlaces
				);
			}
			return;
		}
		// values are passed raw — scale normalization happens once at the histogram-index write
		// boundary (HistogramIndexOperations), so this path stays free of scale semantics
		// enforce the array/scalar contract declared by the resolution before dispatching — a
		// mismatch between `arrayType` and the runtime shape of `rawValue` is a programming error
		// (schema vs. value drift) that must surface immediately rather than silently mis-index
		final boolean rawValueIsArray = rawValue instanceof Serializable[];
		if (resolution.arrayType() != rawValueIsArray) {
			throw new GenericEvitaInternalError(
				"Histogram value shape mismatch for reference `" + referenceName + "`, histogram `" +
					histogramName + "`: resolution declares arrayType=" + resolution.arrayType() +
					" but rawValue is " + (rawValueIsArray ? "an array" : "a scalar") +
					" (class: " + rawValue.getClass().getName() + ")."
			);
		}
		if (rawValueIsArray) {
			// array-typed: iterate each element, values are already in the attribute's native type
			final Serializable[] array = (Serializable[]) rawValue;
			for (final Serializable element : array) {
				if (element instanceof Number number) {
					insertSingleHistogramValue(
						executor, referenceName, histogramName, locale,
						number, ownerPK, groupId, scope, plainType, indexedDecimalPlaces
					);
				} else if (element instanceof Range<?> range) {
					insertSingleHistogramValue(
						executor, referenceName, histogramName, locale,
						range, ownerPK, groupId, scope, plainType, indexedDecimalPlaces
					);
				} else if (element != null) {
					throw new GenericEvitaInternalError(
						"Unsupported histogram array element type for reference `" + referenceName +
							"`, histogram `" + histogramName + "`: expected Number or Range, got " +
							element.getClass().getName() + "."
					);
				}
			}
		} else if (rawValue instanceof Number number) {
			insertSingleHistogramValue(
				executor, referenceName, histogramName, locale,
				number, ownerPK, groupId, scope, plainType, indexedDecimalPlaces
			);
		} else if (rawValue instanceof Range<?> range) {
			insertSingleHistogramValue(
				executor, referenceName, histogramName, locale,
				range, ownerPK, groupId, scope, plainType, indexedDecimalPlaces
			);
		} else {
			throw new GenericEvitaInternalError(
				"Unsupported histogram value type for reference `" + referenceName +
					"`, histogram `" + histogramName + "`: expected Number or Range, got " +
					rawValue.getClass().getName() + "."
			);
		}
	}

	/**
	 * Inserts a single value into the index holding the histograms of the reference: the histogram store of the group
	 * for a grouped reference, created by its first value, or the referenced-type index for an ungrouped one. The value
	 * is in the attribute's original numeric type. A grouped value requires the group-type index to track the group.
	 *
	 * @param executor      the mutation executor
	 * @param referenceName the reference name
	 * @param histogramName the histogram definition name
	 * @param locale        the locale for localized histograms, or `null` for non-localized
	 * @param value         the histogram value in its original type (a `Number` for plain numeric
	 *                      attributes or a `Range` instance for Range-typed attributes)
	 * @param ownerPK              the primary key of the owner entity
	 * @param groupId              the group primary key (null for ungrouped)
	 * @param scope                the current scope
	 * @param valueType            the plain type of the value (used for lazy index creation)
	 * @param indexedDecimalPlaces the source attribute schema's indexed decimal places, threaded to
	 *                             the histogram-index write boundary for scale normalization
	 */
	private static void insertSingleHistogramValue(
		@Nonnull EntityIndexLocalMutationExecutor executor,
		@Nonnull String referenceName,
		@Nonnull String histogramName,
		@Nullable Locale locale,
		@Nonnull Serializable value,
		int ownerPK,
		@Nullable Integer groupId,
		@Nonnull Scope scope,
		@Nonnull Class<? extends Serializable> valueType,
		int indexedDecimalPlaces
	) {
		if (groupId != null) {
			// grouped reference: the value goes to the histogram store of the group, which the group-type index must
			// track - the reader finds the groups whose histograms it reads only through that index
			final EntityIndexKey groupTypeKey = new EntityIndexKey(
				EntityIndexType.REFERENCED_GROUP_ENTITY_TYPE, scope, referenceName
			);
			final EntityIndex groupTypeIndex = executor.getIndexIfExists(groupTypeKey);
			if (groupTypeIndex == null) {
				throw new GenericEvitaInternalError(
					"Cannot insert histogram value: group ReducedTypeEntityIndex is missing for " +
						"reference `" + referenceName + "`, histogram `" + histogramName +
						"`, scope `" + scope + "`. Add `REFERENCED_GROUP_ENTITY` to " +
						"indexedComponentsInScopes for this scope (the schema-load validator " +
						"now blocks this combination, but pre-existing catalogs may still " +
						"reach this state)."
				);
			}
			// REFERENCED_GROUP_ENTITY_TYPE always resolves to a ReferencedTypeEntityIndex by
			// construction — any other type is a programming error
			if (!(groupTypeIndex instanceof ReferencedTypeEntityIndex rtei)) {
				throw new GenericEvitaInternalError(
					"Expected ReferencedTypeEntityIndex for REFERENCED_GROUP_ENTITY_TYPE key on " +
						"reference `" + referenceName + "`, scope `" + scope + "`, got " +
						groupTypeIndex.getClass().getName() + "."
				);
			}
			// the group-type index tracks a group as long as it lists a reduced index of it - a value added to the
			// store of a group it does not track could never be read
			if (rtei.getAllReferenceIndexes(groupId).length == 0) {
				throw new GenericEvitaInternalError(
					"Cannot insert histogram value: the group-type index does not track group `" + groupId +
						"` of reference `" + referenceName + "`, histogram `" + histogramName +
						"`, owner primary key " + ownerPK + ", scope `" + scope + "`. The group's reduced index " +
						"must be registered before its histogram values are added."
				);
			}
			final EntityIndexKey storeKey = GroupHistogramEntityIndex.keyOf(referenceName, groupId, scope);
			final EntityIndex store = executor.getOrCreateIndex(storeKey);
			// the store key always resolves to a GroupHistogramEntityIndex by construction — any other type is a
			// programming error
			if (!(store instanceof GroupHistogramEntityIndex groupHistogramStore)) {
				throw new GenericEvitaInternalError(
					"Expected GroupHistogramEntityIndex for " + storeKey + " of reference `" + referenceName +
						"`, histogram `" + histogramName + "`, got " + store.getClass().getName() + "."
				);
			}
			groupHistogramStore.insertHistogramValue(
				histogramName, locale, value, ownerPK, valueType, indexedDecimalPlaces
			);
		} else {
			// ungrouped reference: insert into ReferencedTypeEntityIndex
			final EntityIndexKey typeKey = new EntityIndexKey(
				EntityIndexType.REFERENCED_ENTITY_TYPE, scope, referenceName
			);
			final EntityIndex index = executor.getIndexIfExists(typeKey);
			if (index == null) {
				// symmetric to the grouped branch above — the type-level ReferencedTypeEntityIndex
				// (where ungrouped-reference histograms must live) is missing because
				// `REFERENCED_ENTITY` is not configured in indexedComponents for this scope.
				throw new GenericEvitaInternalError(
					"Cannot insert histogram value: ReferencedTypeEntityIndex is missing for " +
						"reference `" + referenceName + "`, histogram `" + histogramName +
						"`, scope `" + scope + "`. Add `REFERENCED_ENTITY` to " +
						"indexedComponentsInScopes for this scope."
				);
			}
			// REFERENCED_ENTITY_TYPE always resolves to a ReferencedTypeEntityIndex which
			// implements HistogramCapableEntityIndex — any other type is a programming error
			if (!(index instanceof HistogramCapableEntityIndex hcei)) {
				throw new GenericEvitaInternalError(
					"Expected HistogramCapableEntityIndex for REFERENCED_ENTITY_TYPE key on " +
						"reference `" + referenceName + "`, histogram `" + histogramName +
						"`, scope `" + scope + "`, got " + index.getClass().getName() + "."
				);
			}
			// mark the index dirty — it is modified via insertHistogramValue below
			executor.getOrCreateIndex(typeKey);
			hcei.insertHistogramValue(histogramName, locale, value, ownerPK, valueType, indexedDecimalPlaces);
		}
	}

	/**
	 * Functional interface capturing the shared signature of the two sortable-attribute-compound lifecycle
	 * operations defined in {@link AttributeIndexMutator}:
	 * {@link AttributeIndexMutator#insertInitialSuiteOfSortableAttributeCompounds} and
	 * {@link AttributeIndexMutator#removeEntireSuiteOfSortableAttributeCompounds}.
	 *
	 * Used internally by {@link ReferenceIndexMutator#insertInitialSuiteOfSortableAttributeCompounds} and
	 * {@link ReferenceIndexMutator#removeEntireSuiteOfSortableAttributeCompounds} to avoid duplicating the
	 * entity-schema vs. reference-schema dispatch logic.
	 */
	@FunctionalInterface
	interface SortableCompoundOperation {

		/**
		 * Applies a sortable attribute compound insert or remove to the given entity index.
		 *
		 * @param executor                the mutation executor coordinating index operations
		 * @param referenceSchema         the reference schema providing the indexing context, or `null` for entity-only
		 *                                operations
		 * @param target                  the target - an {@link AbstractReducedEntityIndex}, or a virtual partition
		 *                                standing in for a {@link ReducedEntityIndex}
		 * @param locale                  if non-null, restrict the operation to compounds for this locale
		 * @param attributeSchemaProvider provides attribute and compound schemas for the relevant scope
		 * @param compoundProvider        provides the sortable attribute compound schemas to operate on
		 * @param attributeValueSupplier  supplies the current attribute values needed to build/remove compounds
		 */
		void apply(
			@Nonnull EntityIndexLocalMutationExecutor executor,
			@Nullable ReferenceSchemaContract referenceSchema,
			@Nonnull IndexWriteTarget target,
			@Nullable Locale locale,
			@Nonnull AttributeAndCompoundSchemaProvider attributeSchemaProvider,
			@Nonnull SortableAttributeCompoundSchemaProvider<?, ? extends SortableAttributeCompoundSchemaContract> compoundProvider,
			@Nonnull ExistingAttributeValueSupplier attributeValueSupplier
		);

	}

	/**
	 * Casts an index registered under the key of an index holding histograms - a `REFERENCED_ENTITY_TYPE` key or the
	 * key of the histogram store of a group - to {@link HistogramCapableEntityIndex}. Absence is legitimate and yields
	 * `null`; a present index that cannot carry histograms is a programming error, since these keys resolve to a
	 * {@link ReferencedTypeEntityIndex} or a {@link GroupHistogramEntityIndex}, which both implement the interface.
	 *
	 * @param index         index found under the key, may be `null`
	 * @param indexType     the key's index type, for the error message
	 * @param referenceName the reference the key belongs to
	 * @param histogramName the histogram being maintained
	 * @param scope         the scope the key belongs to
	 * @return the cast index, or `null` when there is none
	 */
	@Nullable
	private static HistogramCapableEntityIndex asHistogramCapableIndexIfPresent(
		@Nullable EntityIndex index,
		@Nonnull EntityIndexType indexType,
		@Nonnull String referenceName,
		@Nonnull String histogramName,
		@Nonnull Scope scope
	) {
		if (index == null) {
			return null;
		}
		if (!(index instanceof HistogramCapableEntityIndex hcei)) {
			throw new GenericEvitaInternalError(
				"Expected HistogramCapableEntityIndex for " + indexType + " key on reference `" +
					referenceName + "`, histogram `" + histogramName + "`, scope `" + scope + "`, got " +
					index.getClass().getName() + "."
			);
		}
		return hcei;
	}

}
