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

package io.evitadb.core.query.sort.reference.sorter;

import com.carrotsearch.hppc.IntIntHashMap;
import com.carrotsearch.hppc.IntObjectHashMap;
import io.evitadb.api.index.EntityIndexType;
import io.evitadb.api.query.order.PickFirstByEntityProperty;
import io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey;
import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.sort.NestedContextSorter;
import io.evitadb.dataType.Scope;
import io.evitadb.index.EntityIndexKey;
import io.evitadb.index.ReferencePartition;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.VirtualReferencePartition;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.membership.ReducedIndexMembership;
import io.evitadb.roaringbitmap.PeekableIntIterator;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.roaringbitmap.RoaringBitmapWriter;
import io.evitadb.utils.ArrayUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PrimitiveIterator.OfInt;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/**
 * Resolves the reduced indexes a {@link PickFirstByEntityProperty} ordering of one reference walks, for one selection
 * of owner entities, and the order of the referenced entities (targets) those indexes belong to.
 *
 * # The semantics it serves
 *
 * An owner sorts on the value of its **first row, in target order, that carries the sorted value**. Every row of a
 * selected owner takes part within the resolved hierarchy bound of its scope. Reference-having filters select owners
 * without narrowing their ordering rows. The index set is resolved at execution time from the computed selection,
 * rather than from the candidate indexes a `referenceHaving` on the same reference happened to produce.
 *
 * # How the index set is found
 *
 * Per scope, the reference's {@link ReducedIndexMembership} names the covered reduced indexes of each owner, and its
 * residual set names the rest. The union of the entries of the selected owners plus the residual set is a superset of
 * the indexes holding a row of the selection, and it is usually far smaller than the reference's whole family, which
 * is what the index route walked before. The membership is an **accelerator, never an authority**, so the resolution
 * follows the same rules as its other reader, `ReevaluateExpressionExecutor`:
 *
 * - a scope without a membership (none maintained yet, or discarded by a schema change) walks the whole family of the
 *   reference, exactly as before;
 * - an index that no longer resolves is skipped, and so is an index of the group family, which the membership covers
 *   too;
 * - under the plain primary key order the resolved indexes are a superset of the indexes holding a selected owner and
 *   are deliberately not probed against the selection: {@link PickFirstReferenceSorter} intersects every index with
 *   the owners still unclaimed anyway, which rejects an index holding no selected owner at no extra cost, while a
 *   probe here would repeat that intersection for every index of a dense selection (measured at half the sort time
 *   for 80,187 owners over 4,022 partitions). A target's rank is its own primary key there, so extra targets cannot
 *   move the others;
 * - under any other target order every resolved index is probed against the selection and only indexes holding a
 *   selected owner are kept, because a nested target order may depend on the whole set it orders - a seeded random
 *   order is a permutation of the whole set, so one more target changes the relative order of the others - and a
 *   target referenced only by unselected owners must not take part in ranking, or its mere existence would change
 *   which row of a selected owner is picked.
 *
 * When the selection holds more covered owners than the reference has reduced indexes, the whole family is walked
 * instead: the gather would not visit fewer indexes and would cost more lookups.
 *
 * Every candidate is resolved by the scoped read resolver of the query
 * ({@link QueryPlanningContext#resolvePartitionForReadIfExists(ReferencedTypeEntityIndex, int)}): a registered
 * single-owner partition is handed over as its {@link VirtualReferencePartition} - one registry lookup, the index
 * object is never touched - and takes part in the target order exactly like a materialized one. A virtual candidate of
 * an unselected owner may be handed over too (under the plain primary key order nothing is probed, and the whole-family
 * fallback lists every owner's partitions); {@link PickFirstReferenceSorter} admits a virtual partition only through
 * the unclaimed rest of the selection.
 *
 * # Target order
 *
 * The targets of the kept indexes are ordered by the ordering specification of {@link PickFirstByEntityProperty}: by
 * their primary key when it is the plain `entityPrimaryKeyNatural`, by a {@link NestedContextSorter} over the
 * referenced collection otherwise. Indexes sharing one target (a reference allowing duplicates keeps one per
 * representative attribute values) follow in {@link RepresentativeReferenceKey#GENERIC_COMPARATOR} order. The same
 * target order is exposed as a rank function for the prefetch route, which must pick the very row the index route
 * picks.
 *
 * # Lifetime
 *
 * One instance is created per query plan and lives only as long as it. The last resolution is memoized by the
 * identity of the selection bitmap, which is safe because the indexes it reads are the snapshot of the query that
 * created the instance. When a target sorter runs, the memo is also keyed by whether the resolution was computed
 * for a verification dry run: verification and the live execution may resolve the very same selection bitmap, and
 * a resolution computed during verification must not stand in for the live target sort, which records the
 * telemetry the client receives.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class PickFirstReducedIndexResolver {
	/**
	 * The context of the planned query, giving access to the indexes of the queried collection.
	 */
	@Nonnull private final QueryPlanningContext queryContext;
	/**
	 * The reference the ordering walks.
	 */
	@Nonnull private final ReferenceSchemaContract referenceSchema;
	/**
	 * The scopes the query processes, in the order of {@link Scope#values()}.
	 */
	@Nonnull private final Scope[] scopes;
	/**
	 * Resolved hierarchy targets by owner scope. An absent scope is unbounded; an empty bitmap admits no rows.
	 */
	@Nonnull private final Map<Scope, Bitmap> hierarchyBounds;
	/**
	 * Sorter ordering the targets when the ordering specification is not the plain primary key order, `null` when it
	 * is.
	 */
	@Nullable private final NestedContextSorter targetSorter;
	/**
	 * Whether the plain primary key order of the targets is descending. Meaningless when {@link #targetSorter} is set.
	 */
	private final boolean targetsDescending;
	/**
	 * The selection {@link #memoizedResult} was resolved for, compared by identity.
	 */
	@Nullable private Bitmap memoizedSelection;
	/**
	 * Whether {@link #memoizedResult} was computed for a verification dry run, compared together with
	 * {@link #memoizedSelection}. Always `false` without a {@link #targetSorter}: the plain primary key order runs no
	 * nested sort, so verification and the live execution share its resolution.
	 */
	private boolean memoizedDryRun;
	/**
	 * The last resolution.
	 */
	@Nullable private ResolvedReducedIndexes memoizedResult;
	/**
	 * Supplier of the planning-time reduced indexes, see {@link #getPlanningIndexes()}.
	 */
	@Nonnull private final Supplier<ReferencePartition[]> planningIndexes;
	/**
	 * Memoized result of {@link #planningIndexes}.
	 */
	@Nullable private ReferencePartition[] memoizedPlanningIndexes;

	/**
	 * Creates a resolver.
	 *
	 * @param queryContext      the context of the planned query
	 * @param referenceSchema   the reference the ordering walks
	 * @param scopes            the scopes the query processes
	 * @param targetSorter      sorter ordering the targets, `null` for the plain primary key order
	 * @param targetsDescending whether the plain primary key order is descending
	 * @param hierarchyBounds   resolved hierarchy targets by owner scope, with absent scopes unbounded
	 * @param planningIndexes   supplier of the planning-time reduced indexes, see {@link #getPlanningIndexes()}
	 */
	public PickFirstReducedIndexResolver(
		@Nonnull QueryPlanningContext queryContext,
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull Scope[] scopes,
		@Nullable NestedContextSorter targetSorter,
		boolean targetsDescending,
		@Nonnull Map<Scope, Bitmap> hierarchyBounds,
		@Nonnull Supplier<ReferencePartition[]> planningIndexes
	) {
		this.queryContext = queryContext;
		this.referenceSchema = referenceSchema;
		this.scopes = scopes;
		this.targetSorter = targetSorter;
		this.targetsDescending = targetsDescending;
		this.hierarchyBounds = Map.copyOf(hierarchyBounds);
		this.planningIndexes = planningIndexes;
	}

	/**
	 * Returns the reference this resolver walks.
	 *
	 * @return the reference schema
	 */
	@Nonnull
	public ReferenceSchemaContract getReferenceSchema() {
		return this.referenceSchema;
	}

	/**
	 * Returns true when the ordering processes the given scope. Owners living in another scope are never claimed by
	 * the index route, so the prefetch route must leave them unsorted as well.
	 *
	 * @param scope the scope of an owner entity
	 * @return true if the scope is one of the scopes the query processes for this ordering
	 */
	public boolean isProcessedScope(@Nonnull Scope scope) {
		for (Scope processedScope : this.scopes) {
			if (processedScope == scope) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Returns whether the target is admitted by the resolved hierarchy bound of the owner's scope.
	 *
	 * @param scope  the owner's scope
	 * @param target the referenced primary key
	 * @return `true` when the scope is unbounded or the target belongs to its bound
	 */
	public boolean isTargetWithinHierarchyBound(@Nonnull Scope scope, int target) {
		final Bitmap bound = this.hierarchyBounds.get(scope);
		return bound == null || bound.contains(target);
	}

	/**
	 * Returns a resolver limited to the passed scopes - the scopes an ordering nested in the `pickFirst` reference
	 * ordering sorts (narrowed by an `inScope` container, or by the scopes a sorted compound is indexed in). Both
	 * routes of that ordering must use the limited resolver: the index route then resolves no reduced index of the
	 * other scopes and the prefetch route admits no owner living in them. The resolver itself is returned when it
	 * processes none of the other scopes.
	 *
	 * @param orderedScopes the scopes the nested ordering sorts
	 * @return the resolver processing only the passed scopes among its own
	 */
	@Nonnull
	public PickFirstReducedIndexResolver restrictTo(@Nonnull Set<Scope> orderedScopes) {
		final Scope[] retainedScopes = Arrays.stream(this.scopes)
			.filter(orderedScopes::contains)
			.toArray(Scope[]::new);
		if (retainedScopes.length == this.scopes.length) {
			return this;
		}
		return new PickFirstReducedIndexResolver(
			this.queryContext, this.referenceSchema, retainedScopes, this.targetSorter, this.targetsDescending,
			this.hierarchyBounds,
			() -> Arrays.stream(getPlanningIndexes())
				.filter(index -> orderedScopes.contains(index.getIndexKey().scope()))
				.toArray(ReferencePartition[]::new)
		);
	}

	/**
	 * Resolves the partitions that may hold a row of the selected owners, in target order: a superset of those
	 * that do under the plain primary key order, exactly those that do under any other target order. A target
	 * sorter runs in the calling execution, so a verification dry run records no telemetry.
	 *
	 * @param selection primary keys of the owners being sorted
	 * @param context the execution invoking target ordering
	 * @return the partitions and the rank function of their targets
	 */
	@Nonnull
	public ResolvedReducedIndexes resolve(@Nonnull Bitmap selection, @Nonnull QueryExecutionContext context) {
		final boolean dryRun = this.targetSorter != null && context.isDryRun();
		if (this.memoizedResult != null && this.memoizedSelection == selection && this.memoizedDryRun == dryRun) {
			return this.memoizedResult;
		}
		final PersistentRoaringBitmap selected = RoaringBitmapBackedBitmap.getRoaringBitmap(selection);
		final List<ReferencePartition> found = new ArrayList<>(64);
		if (!selected.isEmpty()) {
			for (Scope scope : this.scopes) {
				final ReferencedTypeEntityIndex typeIndex = getTypeIndex(scope);
				if (typeIndex != null) {
					final Bitmap candidates = selectCandidates(scope, typeIndex, selected);
					final OfInt it = candidates.iterator();
					while (it.hasNext()) {
						// the scoped read resolver answers a registered single-owner partition with its virtual handle,
						// without touching the index object
						final ReferencePartition partition =
							this.queryContext.resolvePartitionForReadIfExists(typeIndex, it.nextInt());
						if (
							partition != null &&
								isTargetWithinHierarchyBound(scope, partition.getReferenceKey().primaryKey()) &&
								(this.targetSorter == null || holdsSelectedOwner(partition, selected))
						) {
							found.add(partition);
						}
					}
				}
			}
		}
		final ResolvedReducedIndexes result = order(found, context);
		this.memoizedSelection = selection;
		this.memoizedDryRun = dryRun;
		this.memoizedResult = result;
		return result;
	}

	/**
	 * Returns the rank of the targets referenced by the selected owners - the order the prefetch route considers the
	 * references of an owner in. The plain primary key order is answered without touching any index; any other order
	 * is computed in the calling execution over the targets of the resolved indexes, sharing the resolution of
	 * {@link #resolve(Bitmap, QueryExecutionContext)} with the index route, so both routes rank the targets alike
	 * even for orders that depend on the ranked set as a whole.
	 *
	 * @param selection primary keys of the owners being sorted
	 * @param context the execution invoking target ordering
	 * @return function returning a lower number for a target that comes first
	 */
	@Nonnull
	public IntUnaryOperator getTargetRank(@Nonnull Bitmap selection, @Nonnull QueryExecutionContext context) {
		return this.targetSorter == null ?
			createTargetRank(ArrayUtils.EMPTY_INT_ARRAY) : resolve(selection, context).targetRank();
	}

	/**
	 * Returns planning-time partitions for implicit pick-first chains and constraints requiring a single partition.
	 * Implicit pick-first chains use the hierarchy-bounded planning partitions when a bound is present, and retain
	 * their index-selection candidates otherwise. Every supplied partition is checked against the bound here too.
	 * Resolved once per instance, and only when asked for.
	 *
	 * @return the planning-time partitions in target order - reduced entity indexes and virtual partitions
	 */
	@Nonnull
	public ReferencePartition[] getPlanningIndexes() {
		if (this.memoizedPlanningIndexes == null) {
			final ReferencePartition[] supplied = this.planningIndexes.get();
			this.memoizedPlanningIndexes = this.hierarchyBounds.isEmpty() ? supplied : Arrays.stream(supplied)
				.filter(it -> isTargetWithinHierarchyBound(it.getIndexKey().scope(), it.getReferenceKey().primaryKey()))
				.toArray(ReferencePartition[]::new);
		}
		return this.memoizedPlanningIndexes;
	}

	/**
	 * Returns the type index listing the reduced indexes of the reference in the scope.
	 *
	 * @param scope the scope to look into
	 * @return the type index or `null` when the reference has no reduced index in the scope
	 */
	@Nullable
	private ReferencedTypeEntityIndex getTypeIndex(@Nonnull Scope scope) {
		return this.queryContext.getIndexIfExists(
			new EntityIndexKey(EntityIndexType.REFERENCED_ENTITY_TYPE, scope, this.referenceSchema.getName()),
			ReferencedTypeEntityIndex.class
		).orElse(null);
	}

	/**
	 * Selects the primary keys of the reduced indexes worth probing for the selection in one scope: the membership
	 * entries of the selected owners plus the residual set, or the whole family when there is no membership or when
	 * gathering would not visit fewer indexes.
	 *
	 * @param scope     the scope
	 * @param typeIndex the type index listing the whole family in the scope
	 * @param selected  the selected owners
	 * @return primary keys of the candidate reduced indexes
	 */
	@Nonnull
	private Bitmap selectCandidates(
		@Nonnull Scope scope,
		@Nonnull ReferencedTypeEntityIndex typeIndex,
		@Nonnull PersistentRoaringBitmap selected
	) {
		final Bitmap family = typeIndex.getAllPrimaryKeys();
		final ReducedIndexMembership membership = this.queryContext.getGlobalEntityIndexIfExists(scope)
			.map(it -> it.getReducedIndexMembership(this.referenceSchema.getName()))
			.orElse(null);
		if (membership == null) {
			return family;
		}
		final PersistentRoaringBitmap coveredSelected = PersistentRoaringBitmap.and(
			RoaringBitmapBackedBitmap.getRoaringBitmap(membership.getCoveredOwners()), selected
		);
		if (coveredSelected.getCardinality() >= family.size()) {
			return family;
		}
		final RoaringBitmapWriter<PersistentRoaringBitmap> writer = RoaringBitmapBackedBitmap.buildWriter();
		final PeekableIntIterator ownerIt = coveredSelected.getIntIterator();
		while (ownerIt.hasNext()) {
			final OfInt indexIt = membership.getIndexPrimaryKeys(ownerIt.next()).iterator();
			while (indexIt.hasNext()) {
				writer.add(indexIt.nextInt());
			}
		}
		return new BaseBitmap(
			PersistentRoaringBitmap.or(
				writer.get(),
				RoaringBitmapBackedBitmap.getRoaringBitmap(membership.getResidualIndexPrimaryKeys())
			)
		);
	}

	/**
	 * Returns true when the partition holds a row of a selected owner. A virtual partition is answered by its only
	 * owner, read out of the handle, a materialized one by intersecting its owners with the selection.
	 *
	 * @param partition the partition
	 * @param selected  the selected owners
	 * @return true if one of the partition's owners is selected
	 */
	private static boolean holdsSelectedOwner(
		@Nonnull ReferencePartition partition,
		@Nonnull PersistentRoaringBitmap selected
	) {
		return partition instanceof VirtualReferencePartition virtual ?
			selected.contains(virtual.ownerPrimaryKey()) :
			PersistentRoaringBitmap.intersects(
				RoaringBitmapBackedBitmap.getRoaringBitmap(partition.getAllPrimaryKeys()), selected
			);
	}

	/**
	 * Orders the found partitions by the rank of their target, and partitions sharing one target by their
	 * representative attribute values.
	 *
	 * @param found the partitions in any order
	 * @param context the execution invoking target ordering
	 * @return the ordered partitions along with the rank function of the targets
	 */
	@Nonnull
	private ResolvedReducedIndexes order(
		@Nonnull List<ReferencePartition> found, @Nonnull QueryExecutionContext context
	) {
		if (this.targetSorter == null) {
			// the plain primary key order needs no grouping: one sort by target, then by representative values
			final ReferencePartition[] ordered = found.toArray(ReferencePartition[]::new);
			final Comparator<ReferencePartition> byTarget =
				Comparator.comparingInt(it -> it.getReferenceKey().primaryKey());
			Arrays.sort(
				ordered,
				(this.targetsDescending ? byTarget.reversed() : byTarget)
					.thenComparing(
						ReferencePartition::getRepresentativeReferenceKey,
						RepresentativeReferenceKey.GENERIC_COMPARATOR
					)
			);
			return new ResolvedReducedIndexes(ordered, createTargetRank(ArrayUtils.EMPTY_INT_ARRAY));
		}
		final IntObjectHashMap<List<ReferencePartition>> indexesByTarget = new IntObjectHashMap<>(found.size());
		final RoaringBitmapWriter<PersistentRoaringBitmap> targetWriter = RoaringBitmapBackedBitmap.buildWriter();
		for (ReferencePartition index : found) {
			final int target = index.getReferenceKey().primaryKey();
			List<ReferencePartition> sameTarget = indexesByTarget.get(target);
			if (sameTarget == null) {
				sameTarget = new ArrayList<>(1);
				indexesByTarget.put(target, sameTarget);
				targetWriter.add(target);
			}
			sameTarget.add(index);
		}
		final int[] orderedTargets = orderTargets(new BaseBitmap(targetWriter.get()), context);
		final ReferencePartition[] ordered = new ReferencePartition[found.size()];
		int peak = 0;
		for (int target : orderedTargets) {
			final List<ReferencePartition> sameTarget = indexesByTarget.get(target);
			if (sameTarget.size() > 1) {
				sameTarget.sort(
					(a, b) -> RepresentativeReferenceKey.GENERIC_COMPARATOR.compare(
						a.getRepresentativeReferenceKey(), b.getRepresentativeReferenceKey()
					)
				);
			}
			for (ReferencePartition index : sameTarget) {
				ordered[peak++] = index;
			}
		}
		return new ResolvedReducedIndexes(ordered, createTargetRank(orderedTargets));
	}

	/**
	 * Orders the targets by the ordering specification.
	 *
	 * @param targets primary keys of the targets
	 * @param context the execution invoking target ordering
	 * @return the targets in target order
	 */
	@Nonnull
	private int[] orderTargets(@Nonnull Bitmap targets, @Nonnull QueryExecutionContext context) {
		if (targets.isEmpty()) {
			return ArrayUtils.EMPTY_INT_ARRAY;
		} else if (this.targetSorter == null) {
			return this.targetsDescending ? ArrayUtils.reverse(targets.getArray()) : targets.getArray();
		} else {
			return this.targetSorter.sortAndSlice(targets, context);
		}
	}

	/**
	 * Creates the rank function of the ordered targets. The plain primary key order needs no lookup; any other order
	 * maps each target to its position, and a target outside the ordered set ranks after all of them rather than
	 * silently tying with the first one.
	 *
	 * @param orderedTargets the targets in target order
	 * @return function returning a lower number for a target that comes first
	 */
	@Nonnull
	private IntUnaryOperator createTargetRank(@Nonnull int[] orderedTargets) {
		if (this.targetSorter == null) {
			// The bitwise complement reverses signed order across the full int range, including Integer.MIN_VALUE.
			return this.targetsDescending ? pk -> ~pk : pk -> pk;
		}
		final IntIntHashMap ranks = new IntIntHashMap(orderedTargets.length);
		for (int i = 0; i < orderedTargets.length; i++) {
			ranks.put(orderedTargets[i], i);
		}
		return pk -> ranks.getOrDefault(pk, Integer.MAX_VALUE);
	}

	/**
	 * The partitions resolved for one selection.
	 *
	 * @param indexes    partitions that may hold a row of the selection, in target order
	 * @param targetRank function returning a lower number for a target that comes first in target order
	 */
	public record ResolvedReducedIndexes(
		@Nonnull ReferencePartition[] indexes,
		@Nonnull IntUnaryOperator targetRank
	) {
	}

}
