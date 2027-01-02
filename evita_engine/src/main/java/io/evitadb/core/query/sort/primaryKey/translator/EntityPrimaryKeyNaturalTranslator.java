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

package io.evitadb.core.query.sort.primaryKey.translator;

import com.carrotsearch.hppc.IntIntHashMap;
import io.evitadb.api.query.order.EntityPrimaryKeyNatural;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.structure.ReferenceComparator;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.dto.ReferenceSchema;
import io.evitadb.comparator.IntComparator;
import io.evitadb.comparator.IntComparator.IntAscendingComparator;
import io.evitadb.comparator.IntComparator.IntDescendingComparator;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.sort.EntityComparator;
import io.evitadb.core.query.sort.EntityReferenceSensitiveComparator;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.OrderByVisitor.MergeModeDefinition;
import io.evitadb.core.query.sort.OrderByVisitor.ProcessingScope;
import io.evitadb.core.query.sort.ReferenceOrderByVisitor;
import io.evitadb.core.query.sort.ScopedSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.attribute.comparator.PickFirstReferenceTargetRanking;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter;
import io.evitadb.core.query.sort.attribute.sorter.PreSortedRecordsSorter.MergeMode;
import io.evitadb.core.query.sort.generic.PrefetchedRecordsSorter;
import io.evitadb.core.query.sort.primaryKey.comparator.ReferencePrimaryKeyComparator;
import io.evitadb.core.query.sort.primaryKey.sorter.AscendingPrimaryKeySorter;
import io.evitadb.core.query.sort.primaryKey.sorter.ReversedPrimaryKeySorter;
import io.evitadb.core.query.sort.reference.sorter.PickFirstReducedIndexResolver;
import io.evitadb.core.query.sort.reference.sorter.PickFirstReferenceSorter;
import io.evitadb.core.query.sort.reference.sorter.PickFirstVirtualSortValues;
import io.evitadb.core.query.sort.reference.sorter.VirtualPartitionSortedRecords;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.core.query.sort.translator.ReferenceOrderingConstraintTranslator;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.dataType.iterator.EmptyIterator;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.VirtualReferencePartition;
import io.evitadb.index.attribute.ReferenceSortedRecordsProvider;
import io.evitadb.core.query.sort.SortedRecordsSupplierFactory.SortedRecordsProvider;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static io.evitadb.api.query.QueryConstraints.referenceContent;
import static io.evitadb.api.query.QueryConstraints.referenceContentWithAttributes;
import static java.util.Optional.ofNullable;

/**
 * This implementation of {@link OrderingConstraintTranslator} converts {@link EntityPrimaryKeyNatural} to {@link Sorter}.
 * It allows to sort entities based on their primary key or primary key of referenced entity.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public class EntityPrimaryKeyNaturalTranslator
	implements OrderingConstraintTranslator<EntityPrimaryKeyNatural>, ReferenceOrderingConstraintTranslator<EntityPrimaryKeyNatural> {
	@Nonnull
	@Override
	public Stream<Sorter> createSorter(@Nonnull EntityPrimaryKeyNatural entityPrimaryKeyNatural, @Nonnull OrderByVisitor orderByVisitor) {
		final OrderDirection orderDirection = entityPrimaryKeyNatural.getOrderDirection();
		final ProcessingScope processingScope = orderByVisitor.getProcessingScope();
		final ReferenceSchema referenceSchema = processingScope.referenceSchema();
		final PickFirstReducedIndexResolver pickFirstIndexResolver = orderByVisitor.getPickFirstIndexResolver();
		if (referenceSchema == null) {
			final boolean withinSegment = orderByVisitor.isWithinSegment();
			final boolean leadingAscending = orderDirection == OrderDirection.ASC &&
				!withinSegment && orderByVisitor.isFollowedByAnotherOrder();
			// a fetched-reference comparator counts as ranked only what precedes the default sorter, and can hand over
			// targets outside the scopes this plan searches - so inside an explicit `inScope` even a terminal
			// ascending key needs the scope bitmap to rank the targets of its scope and pass the others on
			final Bitmap recordsOfNarrowedScopes = orderByVisitor.getRecordsOfNarrowedScopes(
				leadingAscending || orderByVisitor.isScopedFetchedReferenceOrdering()
			);
			if (recordsOfNarrowedScopes != null) {
				// the scope wrapper ranks only the keys belonging to the ordered scopes
				return Stream.of(
					new ScopedSorter(
						recordsOfNarrowedScopes,
						orderDirection == OrderDirection.DESC ? ReversedPrimaryKeySorter.INSTANCE : NoSorter.INSTANCE
					)
				);
			} else if (orderDirection == OrderDirection.DESC) {
				return Stream.of(ReversedPrimaryKeySorter.INSTANCE);
			} else if (withinSegment) {
				// a segment slices its own records, so the key needs an explicit sorter there; a nested or scoped
				// segment keeps the plain slice of the remaining records
				return Stream.of(
					orderByVisitor.getQueryContext().isNestedQuery() || orderByVisitor.isOrderingScopeNarrowed() ?
						NoSorter.INSTANCE : AscendingPrimaryKeySorter.INSTANCE
				);
			} else if (leadingAscending && !orderByVisitor.isOrderingScopeNarrowed()) {
				return Stream.of(AscendingPrimaryKeySorter.INSTANCE);
			} else {
				// terminal keys and scoped catalog keys without a scope bitmap use the default ascending fallback
				return Stream.empty();
			}
		} else if (pickFirstIndexResolver != null) {
			// if prefetch happens, the comparator reads the references - and, for a reference allowing duplicates,
			// their representative attributes, which order the references sharing one referenced entity
			registerReferencesWithRepresentativeAttributesToPrefetch(referenceSchema, orderByVisitor);
			return Stream.of(
				new PrefetchedRecordsSorter(
					new PickFirstReferencePrimaryKeyEntityComparator(referenceSchema, orderDirection, pickFirstIndexResolver)
				),
				new PickFirstReferenceSorter(
					pickFirstIndexResolver,
					index -> index.getReferenceKey().primaryKey() == EvitaDataTypes.RESERVED_PRIMARY_KEY ?
						null : () -> createReferencedPrimaryKeyProvider(index, orderDirection),
					PickFirstVirtualSortValues.ofReferencedPrimaryKey(),
					orderDirection == OrderDirection.DESC ? Comparator.naturalOrder().reversed() : Comparator.naturalOrder(),
					orderDirection
				)
			);
		} else {
			// if prefetch happens, the traversal comparator classifies every owner of a block by whether it has a row
			// to the block's referenced entity - it reads the rows, never their attributes
			orderByVisitor.addRequirementToPrefetch(referenceContent(referenceSchema.getName()));
			final ReferencePartition[] partitions = orderByVisitor.getPartitionsForSort();
			// every owner of a block carries the same value, so both routes order a block by the owner primary key in
			// the direction of the ordering: the comparator breaks the tie that way and each provider lists its
			// owners that way
			return Stream.of(
				new PrefetchedRecordsSorter(
					new ReferencePrimaryKeyEntityComparator(
						referenceSchema,
						orderDirection == OrderDirection.DESC ?
							IntDescendingComparator.INSTANCE : IntAscendingComparator.INSTANCE
					)
				),
				new PreSortedRecordsSorter(
					ofNullable(processingScope.mergeModeDefinition())
						.map(MergeModeDefinition::mergeMode)
						.orElse(MergeMode.APPEND_FIRST),
					orderDirection == OrderDirection.DESC ?
						Comparator.naturalOrder().reversed() : Comparator.naturalOrder(),
					orderDirection,
					() -> createReferencedPrimaryKeyProviders(partitions, orderDirection)
				)
			);
		}
	}

	@Override
	public void createComparator(
		@Nonnull EntityPrimaryKeyNatural entityPrimaryKeyNatural,
		@Nonnull ReferenceOrderByVisitor orderByVisitor
	) {
		final OrderDirection orderDirection = entityPrimaryKeyNatural.getOrderDirection();

		final ReferenceComparator comparator = new ReferencePrimaryKeyComparator(
			orderDirection == OrderDirection.DESC ?
				IntDescendingComparator.INSTANCE : IntAscendingComparator.INSTANCE
		);

		// if prefetch happens we need to prefetch attributes so that the attribute comparator can work
		orderByVisitor.addComparator(comparator);
	}

	/**
	 * Registers the content the prefetch-route comparator of a `pickFirst` ordering by the referenced primary key
	 * reads: the references of the ordered reference and, for a reference allowing duplicates, their representative
	 * attributes, which order the references sharing one referenced entity.
	 *
	 * @param referenceSchema the ordered reference
	 * @param orderByVisitor  the visitor collecting the requirements of the prefetch
	 */
	private static void registerReferencesWithRepresentativeAttributesToPrefetch(
		@Nonnull ReferenceSchema referenceSchema,
		@Nonnull OrderByVisitor orderByVisitor
	) {
		final List<String> representativeAttributes = referenceSchema.getCardinality().allowsDuplicates() ?
			referenceSchema.getRepresentativeAttributeDefinition().getAttributeNames() : List.of();
		orderByVisitor.addRequirementToPrefetch(
			representativeAttributes.isEmpty() ?
				referenceContent(referenceSchema.getName()) :
				referenceContentWithAttributes(
					referenceSchema.getName(), representativeAttributes.toArray(String[]::new)
				)
		);
	}

	/**
	 * Creates the providers of a traversal's partitions, keeping their order and the owner primary key tie-break
	 * in the ordering direction. Virtual partitions supply their singleton directly from the registry row handle.
	 *
	 * @param partitions the partitions in target and representative key order
	 * @param orderDirection the owner primary key tie-break direction
	 * @return the providers of partitions with sortable primary keys and at least one owner
	 */
	@Nonnull
	private static SortedRecordsProvider[] createReferencedPrimaryKeyProviders(
		@Nonnull ReferencePartition[] partitions,
		@Nonnull OrderDirection orderDirection
	) {
		final List<SortedRecordsProvider> providers = new ArrayList<>(partitions.length);
		for (final ReferencePartition partition : partitions) {
			if (partition.getReferenceKey().primaryKey() == EvitaDataTypes.RESERVED_PRIMARY_KEY) {
				continue;
			}
			final SortedRecordsProvider provider = createReferencedPrimaryKeyProvider(partition, orderDirection);
			if (provider != null) {
				providers.add(provider);
			}
		}
		return providers.toArray(SortedRecordsProvider[]::new);
	}

	/**
	 * Creates the provider of one reduced index for an ordering by the referenced primary key - a `pickFirst` one or a
	 * traversal: every owner of the index carries the same value, the primary key of the index's referenced entity,
	 * and owners follow in the order of their own primary keys in the direction of the ordering - the order the merge
	 * keeps for equal values. A descending provider mirrors the positions of the ascending owner array instead of
	 * sorting anything. The provider carries the representative reference key of the index, which the traversal uses
	 * to find the providers of a block. The owners are read from the index's bitmap whatever its implementation.
	 * The callers omit partitions naming the reserved primary key.
	 *
	 * @param index          the partition whose owners are ordered
	 * @param orderDirection the direction of the ordering
	 * @return the provider or `null` when the index holds no owner
	 */
	@Nullable
	private static SortedRecordsProvider createReferencedPrimaryKeyProvider(
		@Nonnull ReferencePartition index,
		@Nonnull OrderDirection orderDirection
	) {
		if (index instanceof VirtualReferencePartition virtualPartition) {
			return VirtualPartitionSortedRecords.ofReferencedPrimaryKey(virtualPartition);
		}
		final Bitmap owners = index.getAllPrimaryKeys();
		final int size = owners.size();
		if (size == 0) {
			return null;
		}
		// boxed once - the merge of a block's providers asks for the value of every record it compares
		final Integer referencedPrimaryKey = index.getReferenceKey().primaryKey();
		final int[] ownersAscending = owners.getArray();
		final int[] positions = new int[size];
		final int[] sortedOwners;
		if (orderDirection == OrderDirection.DESC) {
			sortedOwners = ArrayUtils.reverse(ownersAscending);
			for (int i = 0; i < size; i++) {
				positions[i] = size - 1 - i;
			}
		} else {
			sortedOwners = ownersAscending;
			for (int i = 0; i < size; i++) {
				positions[i] = i;
			}
		}
		return new ReferenceSortedRecordsProvider(
			index.getPrimaryKey(), sortedOwners, positions, owners, position -> referencedPrimaryKey,
			index.getRepresentativeReferenceKey()
		);
	}

	/**
	 * A comparator that compares entities based on the primary key of the referenced entity, one traversal block at
	 * a time: the block key, naming the block's referenced entity, is bound by
	 * {@link #withReferencedEntityId(RepresentativeReferenceKey, Runnable)} and an entity without a row to it is
	 * classified as not sortable ({@link #canSort(EntityContract)}), so it is passed on to the next block rather than
	 * claimed by this one. Every owner of a block references the same entity,
	 * so the owners of a block follow their own primary keys in the direction of the ordering, as on the index route.
	 * Package-private so that its classification can be unit-tested over real prefetched entities.
	 */
	@SuppressWarnings("ComparatorNotSerializable")
	@RequiredArgsConstructor
	static class ReferencePrimaryKeyEntityComparator implements EntityComparator, EntityReferenceSensitiveComparator {
		/**
		 * The schema of the reference that is being traversed.
		 */
		private final ReferenceSchema referenceSchema;
		/**
		 * The id of the referenced entity that is being traversed.
		 */
		@Nullable private RepresentativeReferenceKey referenceKey;
		/**
		 * Compares the owner primary keys in the direction of the ordering - the tie-break of owners sharing the
		 * value of their block.
		 */
		@Nonnull private final IntComparator comparator;

		/**
		 * Returns no entity: every entity without a row of the bound block is classified as not sortable by
		 * {@link #canSort(EntityContract)} and never compared, so there is nothing left to report.
		 *
		 * @return an empty iterable
		 */
		@Nonnull
		@Override
		public Iterable<EntityContract> getNonSortedEntities() {
			return EmptyIterator.iterableInstance(EntityContract.class);
		}

		/**
		 * Binds the comparator to the key of the sorted block for the duration of the lambda, which classifies and
		 * sorts the entities of the block; the key is released whatever the outcome.
		 *
		 * @param referenceKey the key of the sorted block
		 * @param lambda       the classification and sorting of the block
		 */
		@Override
		public void withReferencedEntityId(@Nonnull RepresentativeReferenceKey referenceKey, @Nonnull Runnable lambda) {
			try {
				Assert.isPremiseValid(this.referenceKey == null, "Cannot set referenced entity id twice!");
				Assert.isPremiseValid(
					this.referenceSchema.getName().equals(referenceKey.referenceName()),
					"Referenced entity id must be for the same reference!"
				);
				this.referenceKey = referenceKey;
				lambda.run();
			} finally {
				this.referenceKey = null;
			}
		}

		/**
		 * Classifies the entity for the bound block. For a non-zero target key, every row carries the same value,
		 * so checking for a row suffices. A block for the reserved primary key supplies no sortable value.
		 *
		 * @param entity the entity to classify
		 * @return `true` when the entity has a row to a non-zero target of the bound block
		 */
		@Override
		public boolean canSort(@Nonnull EntityContract entity) {
			Assert.isPremiseValid(this.referenceKey != null, "Referenced entity id must be set!");
			return this.referenceKey.primaryKey() != EvitaDataTypes.RESERVED_PRIMARY_KEY &&
				!entity.getReferences(this.referenceKey.referenceKey()).isEmpty();
		}

		/**
		 * Compares two entities classified as sortable by {@link #canSort(EntityContract)} within the bound block.
		 * Both have a row to the block's referenced entity, so both carry the same value - its primary key -
		 * and the tie is broken by their own primary keys in the direction of the ordering. Neither row is
		 * looked up again: the classification already established it, and the value it would yield is fixed by the
		 * block key.
		 *
		 * @param o1 the first entity
		 * @param o2 the second entity
		 * @return the comparison result
		 */
		@Override
		public int compare(EntityContract o1, EntityContract o2) {
			Assert.isPremiseValid(this.referenceKey != null, "Referenced entity id must be set!");
			return this.comparator.compare(o1.getPrimaryKeyOrThrowException(), o2.getPrimaryKeyOrThrowException());
		}
	}

	/**
	 * Prefetch route of a `pickFirst` ordering by the referenced primary key: an entity sorts on the primary key of its
	 * first reference in target order - exactly the reference whose reduced index claims it on the index route - and
	 * entities with equal values follow in the order of their own primary keys in the direction of the ordering.
	 * Entities with no sortable reference are left unsorted.
	 */
	@SuppressWarnings("ComparatorNotSerializable")
	private static class PickFirstReferencePrimaryKeyEntityComparator implements EntityComparator {
		/**
		 * The reference being ordered by.
		 */
		@Nonnull private final ReferenceSchema referenceSchema;
		/**
		 * Resolver and derived reference order providing the target order the index route walks.
		 */
		@Nonnull private final PickFirstReferenceTargetRanking targetRanking;
		/**
		 * Compares the picked referenced primary keys in the direction of the ordering.
		 */
		@Nonnull private final IntComparator valueComparator;
		/**
		 * Compares entities with equal values by their primary key in the direction of the ordering.
		 */
		@Nonnull private final IntComparator primaryKeyComparator;
		/**
		 * Memoized picked referenced primary key of each compared entity. A row targeting
		 * {@link EvitaDataTypes#RESERVED_PRIMARY_KEY} is never picked, so that key marks an entity without a sortable
		 * reference.
		 */
		@Nonnull private final IntIntHashMap pickedValues = new IntIntHashMap(64);
		/**
		 * The array that collects non-sorted entities.
		 */
		@Nullable private CompositeObjectArray<EntityContract> nonSortedEntities;

		PickFirstReferencePrimaryKeyEntityComparator(
			@Nonnull ReferenceSchema referenceSchema,
			@Nonnull OrderDirection orderDirection,
			@Nonnull PickFirstReducedIndexResolver indexResolver
		) {
			this.referenceSchema = referenceSchema;
			this.targetRanking = new PickFirstReferenceTargetRanking(referenceSchema, indexResolver);
			this.valueComparator = orderDirection == OrderDirection.DESC ?
				IntDescendingComparator.INSTANCE : IntAscendingComparator.INSTANCE;
			this.primaryKeyComparator = this.valueComparator;
		}

		@Override
		public void prepareFor(int entityCount) {
			this.pickedValues.clear();
			this.nonSortedEntities = null;
		}

		/**
		 * Ranks the selected owners' targets before the reference primary-key comparison.
		 *
		 * @param entityPrimaryKeys the selected owner primary keys
		 * @param context the active execution that carries verification into target sorting
		 */
		@Override
		public void prepareForSelection(
			@Nonnull Bitmap entityPrimaryKeys, @Nonnull QueryExecutionContext context
		) {
			this.targetRanking.prepareForSelection(entityPrimaryKeys, context);
		}

		@Nonnull
		@Override
		public Iterable<EntityContract> getNonSortedEntities() {
			return this.nonSortedEntities == null ?
				EmptyIterator.iterableInstance(EntityContract.class) :
				this.nonSortedEntities;
		}

		/**
		 * Classifies the entity: it is sortable when admitted by the ordering's scopes and it has a non-zero target
		 * key to pick. The picked value is memoized for the comparisons that follow, and an entity classified as not
		 * sortable is not reported through {@link #getNonSortedEntities()} - the caller passes it on by itself.
		 *
		 * @param entity the entity to classify
		 * @return `true` when the entity has a referenced primary key to be sorted by
		 */
		@Override
		public boolean canSort(@Nonnull EntityContract entity) {
			return memoizeValue(entity, false) != EvitaDataTypes.RESERVED_PRIMARY_KEY;
		}

		/**
		 * Compares owners by their picked target keys. A missing key follows every present key in either sort
		 * direction, and two missing keys compare equal. Equal present keys are ordered by the owners' primary
		 * keys in the requested direction.
		 *
		 * @param o1 the first owner
		 * @param o2 the second owner
		 * @return the relative order of the two owners
		 */
		@Override
		public int compare(EntityContract o1, EntityContract o2) {
			final int value1 = pickValue(o1);
			final int value2 = pickValue(o2);
			if (value1 != EvitaDataTypes.RESERVED_PRIMARY_KEY && value2 != EvitaDataTypes.RESERVED_PRIMARY_KEY) {
				final int result = this.valueComparator.compare(value1, value2);
				return result == 0 ?
					this.primaryKeyComparator.compare(o1.getPrimaryKeyOrThrowException(), o2.getPrimaryKeyOrThrowException()) :
					result;
			} else if (value1 != EvitaDataTypes.RESERVED_PRIMARY_KEY) {
				return -1;
			} else if (value2 != EvitaDataTypes.RESERVED_PRIMARY_KEY) {
				return 1;
			} else {
				return 0;
			}
		}

		/**
		 * Returns the referenced primary key of the first reference of the entity in target order, memoized.
		 *
		 * @param entity the compared entity
		 * @return the referenced primary key or {@link EvitaDataTypes#RESERVED_PRIMARY_KEY} when none is sortable
		 */
		private int pickValue(@Nonnull EntityContract entity) {
			return memoizeValue(entity, true);
		}

		/**
		 * Returns the referenced primary key of the first reference of the entity in target order, memoized. An
		 * entity without one is reported through {@link #getNonSortedEntities()} when `reportMissing` is set and the
		 * value is computed by this call - i.e. only from the comparison path, never from the classification.
		 *
		 * @param entity        the entity whose value is requested
		 * @param reportMissing whether a freshly computed missing value is reported as a non-sorted entity
		 * @return the referenced primary key or {@link EvitaDataTypes#RESERVED_PRIMARY_KEY} when none is sortable
		 */
		private int memoizeValue(@Nonnull EntityContract entity, boolean reportMissing) {
			final int entityPrimaryKey = entity.getPrimaryKeyOrThrowException();
			final int index = this.pickedValues.indexOf(entityPrimaryKey);
			if (this.pickedValues.indexExists(index)) {
				return this.pickedValues.indexGet(index);
			}
			final int value = this.targetRanking.admits(entity) ?
				entity.getReferences(this.referenceSchema.getName())
					.stream()
					.filter(it ->
						it.getReferencedPrimaryKey() != EvitaDataTypes.RESERVED_PRIMARY_KEY &&
							this.targetRanking.admits(entity, it)
					)
					.min(this.targetRanking.referenceOrder())
					.map(ReferenceContract::getReferencedPrimaryKey)
					.orElse(EvitaDataTypes.RESERVED_PRIMARY_KEY) :
				EvitaDataTypes.RESERVED_PRIMARY_KEY;
			this.pickedValues.indexInsert(index, entityPrimaryKey, value);
			if (reportMissing && value == EvitaDataTypes.RESERVED_PRIMARY_KEY) {
				if (this.nonSortedEntities == null) {
					this.nonSortedEntities = new CompositeObjectArray<>(EntityContract.class);
				}
				this.nonSortedEntities.add(entity);
			}
			return value;
		}
	}

}
