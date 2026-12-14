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

package io.evitadb.core.query.algebra.reference;

import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.ChildrenDependentFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.dataType.Scope;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import net.openhft.hashing.LongHashFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Translates referenced entity primary keys produced by the inner formula into primary keys of
 * the referenced-type entity index.
 *
 * The formula is used when query evaluation needs to switch from the space of referenced entities
 * to the space of records stored in {@link ReferencedTypeEntityIndex}. The translation is performed
 * lazily during evaluation so that the potentially heavy computation of the inner formula is not
 * executed during query preparation.
 *
 * If the referenced entity type is managed, the translation is restricted to referenced entities that existed in
 * **any** scope when the formula was constructed. The scope of the query constrains the queried entities only - the
 * referenced entity may legitimately live in a different scope than the queried entity (e.g. an archived product
 * referencing a live category), so referenced-entity existence must be checked across all scopes. Only ids present
 * in that superset are considered.
 *
 * The constructor captures the primary-key bitmap of every scope but combines them only when evaluation first needs
 * the union. Deferring the union is safe because a formula is built and computed within one query, in one go, so no
 * write can reach the captured bitmaps in between: in {@link io.evitadb.api.CatalogState#WARMING_UP} a single
 * session exists and does no parallel work, and in {@link io.evitadb.api.CatalogState#ALIVE} every write lands in a
 * transactional layer that leaves the captured bitmaps intact. The assumption carries real weight: outside a
 * transaction a captured bitmap is the live bitmap of the {@link GlobalEntityIndex}, which a write changes in place,
 * so a formula computed after such a write would see it.
 *
 * The result is a bitmap of the primary keys of rows inside {@link ReferencedTypeEntityIndex}: the candidate
 * partitions for index discovery.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class ReferencedEntityIndexPrimaryKeyTranslatingFormula
	extends AbstractFormula
	implements ChildrenDependentFormula
{

	/**
	 * Unique identifier of this formula used in {@link AbstractFormula#getClassId()} for hash computation.
	 */
	private static final long CLASS_ID = 2738491562847195632L;
	/**
	 * Placeholder transactional id recorded for a scope whose GLOBAL index does not exist yet. It makes the
	 * cache-invalidation hash (see {@link #includeAdditionalHash(LongHashFunction)}) change once the index is
	 * created later, so a cached empty superset is not incorrectly reused when the referenced entity appears.
	 */
	private static final long INDEX_ABSENT_TRANSACTIONAL_ID = -1L;
	/**
	 * Error message thrown when {@link #getCloneWithInnerFormulas(Formula...)} receives more than one inner formula.
	 */
	public static final String ERROR_SINGLE_FORMULA_EXPECTED = "Exactly one inner formula is expected!";
	/**
	 * Supplies the union of the referenced entity primary-key bitmaps captured at construction. When two or more
	 * scopes contribute, the union is built on first use and shared with clones; otherwise the supplier returns a
	 * bitmap fixed at construction. The supplier is absent for an unmanaged target.
	 */
	@Nullable private final Supplier<Bitmap> referencedEntitySuperSet;
	/**
	 * Contains the transactional id of the {@link GlobalEntityIndex} of the referenced entity. Because we need to be
	 * able to declare {@link #includeAdditionalHash(LongHashFunction)} before the {@link #computeInternal()} happens
	 * we cannot use only the relevant transactional ids because we just don't know which will be relevant until we
	 * compute the result of the delegate formula. That's why we use "catch-all" transactional id that changes everytime
	 * anything in target entity type index changes.
	 */
	private final long[] referencedEntityTypeSuperSetTransactionalIds;
	/**
	 * Target index that knows how to translate referenced entity primary keys into its own
	 * primary keys.
	 */
	private final ReferencedTypeEntityIndex referencedEntityTypeIndex;
	/**
	 * Worst-case estimate of the result cardinality that must be available before evaluation. The result
	 * is a set of reduced-index primary keys drawn from {@link #referencedEntityTypeIndex}, so the most it
	 * can ever hold is every key that index advertises.
	 *
	 * The superset does not tighten this. It is counted in *referenced entity* primary keys while the result
	 * is counted in *reduced-index* primary keys, and one referenced entity may own several reduced indexes -
	 * they are keyed by {@link io.evitadb.api.requestResponse.data.structure.RepresentativeReferenceKey}, which
	 * carries representative attribute values alongside the reference key - so taking the smaller of the two
	 * counts can land below the true worst case.
	 */
	private final int worstCardinality;
	/**
	 * Optional expansion function that will expand the inner formula result before applying the translation.
	 */
	private final UnaryOperator<Bitmap> expansionFunction;

	/**
	 * Creates a formula with the superset supplier and eager hash inputs of an existing formula.
	 *
	 * @param referencedEntitySuperSet supplier of the optional superset of referenced entity primary keys
	 * @param referencedEntityTypeSuperSetTransactionalIds transactional ids and absent-index markers for hashing
	 * @param referencedEntityTypeIndex target index for the translation
	 * @param worstCardinality worst-case estimate of the result cardinality
	 * @param expansionFunction function applied to the referenced entity primary keys before translation
	 * @param innerFormula inner formula producing referenced entity primary keys
	 */
	ReferencedEntityIndexPrimaryKeyTranslatingFormula(
		@Nullable Supplier<Bitmap> referencedEntitySuperSet,
		@Nonnull long[] referencedEntityTypeSuperSetTransactionalIds,
		@Nonnull ReferencedTypeEntityIndex referencedEntityTypeIndex,
		int worstCardinality,
		@Nonnull UnaryOperator<Bitmap> expansionFunction,
		@Nonnull Formula innerFormula
	) {
		this.referencedEntitySuperSet = referencedEntitySuperSet;
		this.referencedEntityTypeSuperSetTransactionalIds = referencedEntityTypeSuperSetTransactionalIds;
		this.referencedEntityTypeIndex = referencedEntityTypeIndex;
		this.worstCardinality = worstCardinality;
		this.expansionFunction = expansionFunction;
		this.initFields(innerFormula);
	}

	/**
	 * Creates a translating formula that takes referenced entity primary keys produced by the
	 * inner formula and lazily maps them to primary keys of the referenced-type entity index.
	 *
	 * For a managed target, the constructor captures the global index transactional ids and primary-key bitmaps
	 * from **all** scopes. The ids supply {@link #includeAdditionalHash(LongHashFunction)} during planning.
	 * Evaluation combines the captured bitmaps when multiple scopes contribute and there are partitions to
	 * translate. A reference can point to an entity in a different scope, so the union spans all scopes.
	 *
	 * @param referenceSchema schema of the processed reference
	 * @param targetEntityType the entity type to resolve the superset for (referenced entity type
	 *        for entity-having, referenced group type for group-having)
	 * @param isTargetManaged whether the target entity type is managed by evitaDB
	 * @param globalIndexLookup lookup of a {@link GlobalEntityIndex} for a target entity type and scope
	 * @param referencedTypeEntityIndex target referenced-type entity index
	 * @param innerFormula inner formula producing referenced entity primary keys
	 * @param expansionFunction optional function applied to the referenced entity primary keys before translation
	 */
	public ReferencedEntityIndexPrimaryKeyTranslatingFormula(
		@Nonnull ReferenceSchemaContract referenceSchema,
		@Nonnull String targetEntityType,
		boolean isTargetManaged,
		@Nonnull BiFunction<String, Scope, Optional<GlobalEntityIndex>> globalIndexLookup,
		@Nonnull ReferencedTypeEntityIndex referencedTypeEntityIndex,
		@Nonnull Formula innerFormula,
		@Nullable UnaryOperator<Bitmap> expansionFunction
	) {
		if (isTargetManaged) {
			final Scope[] allScopes = Scope.values();
			final long[] transactionalIds = new long[allScopes.length];
			final PersistentRoaringBitmap[] contributions = new PersistentRoaringBitmap[allScopes.length];
			int contributionCount = 0;
			for (int i = 0; i < allScopes.length; i++) {
				final GlobalEntityIndex globalIndex = globalIndexLookup
					.apply(targetEntityType, allScopes[i])
					.orElse(null);
				if (globalIndex == null) {
					transactionalIds[i] = INDEX_ABSENT_TRANSACTIONAL_ID;
					continue;
				}
				final Bitmap primaryKeys = globalIndex.getAllPrimaryKeys();
				transactionalIds[i] = globalIndex.getId();
				if (!primaryKeys.isEmpty()) {
					// Unwrap the transactional view now. Inside a transaction later writes go to its layer and discard
					// the cached merge rather than change it, so the captured keys stay intact; outside one this is
					// the live bitmap - the class JavaDoc explains why no write reaches it before the union is built.
					contributions[contributionCount++] = RoaringBitmapBackedBitmap.getRoaringBitmap(primaryKeys);
				}
			}
			if (contributionCount > 1) {
				this.referencedEntitySuperSet = new ReferencedEntitySuperSet(contributions, contributionCount);
			} else {
				final Bitmap superset = contributionCount == 0 ?
					EmptyBitmap.INSTANCE : new BaseBitmap(contributions[0]);
				this.referencedEntitySuperSet = () -> superset;
			}
			this.referencedEntityTypeSuperSetTransactionalIds = transactionalIds;
		} else {
			this.referencedEntitySuperSet = null;
			this.referencedEntityTypeSuperSetTransactionalIds = ArrayUtils.EMPTY_LONG_ARRAY;
		}

		this.expansionFunction = expansionFunction != null ? expansionFunction : UnaryOperator.identity();
		this.referencedEntityTypeIndex = referencedTypeEntityIndex;
		this.worstCardinality = referencedTypeEntityIndex.size();
		this.initFields(innerFormula);
	}

	/**
	 * Includes a hash that ensures cache invalidation when any of the indices involved in the
	 * translation changes. The hash uses the target {@link ReferencedTypeEntityIndex} id. For a managed target
	 * it also includes each scope's {@link GlobalEntityIndex} id or absent-index marker.
	 */
	@Override
	protected long includeAdditionalHash(@Nonnull LongHashFunction hashFunction) {
		return this.referencedEntityTypeSuperSetTransactionalIds.length == 0 ?
			hashFunction.hashLong(this.referencedEntityTypeIndex.getId()) :
			hashFunction.hashLongs(
				mergeArrays(
					this.referencedEntityTypeSuperSetTransactionalIds,
					this.referencedEntityTypeIndex.getId()
				)
			);
	}

	/**
	 * Merges the given array of long values with an additional long value.
	 * The method creates a new array, copies all elements of the input array,
	 * and adds the new long value at the end.
	 *
	 * @param array the input array of long values to be merged; must not be null
	 * @param anotherLong a long value to be added to the merged array
	 * @return a new array containing all elements of the input array and the additional long value
	 */
	private static long[] mergeArrays(@Nonnull long[] array, long anotherLong) {
		final long[] result = new long[array.length + 1];
		System.arraycopy(array, 0, result, 0, array.length);
		result[array.length] = anotherLong;
		return result;
	}

	@Override
	protected long getClassId() {
		return CLASS_ID;
	}

	/**
	 * Translates the expanded inner result, building the superset only when there are primary keys to translate
	 * and the target type index holds partitions.
	 *
	 * @return matching reduced-index primary keys
	 */
	@Nonnull
	@Override
	protected Bitmap computeInternal() {
		final Bitmap referencedEntityIds = this.expansionFunction.apply(this.innerFormulas[0].compute());
		if (referencedEntityIds.isEmpty() || this.referencedEntityTypeIndex.size() == 0) {
			return EmptyBitmap.INSTANCE;
		} else if (this.referencedEntitySuperSet == null) {
			return this.referencedEntityTypeIndex.getIndexPrimaryKeys(
				RoaringBitmapBackedBitmap.getRoaringBitmap(referencedEntityIds)
			);
		} else {
			final PersistentRoaringBitmap matchingReferencedEntityPks = PersistentRoaringBitmap.and(
				RoaringBitmapBackedBitmap.getRoaringBitmap(referencedEntityIds),
				RoaringBitmapBackedBitmap.getRoaringBitmap(this.referencedEntitySuperSet.get())
			);
			return this.referencedEntityTypeIndex.getIndexPrimaryKeys(matchingReferencedEntityPks);
		}
	}

	@Nonnull
	@Override
	public Formula getCloneWithInnerFormulas(@Nonnull Formula... innerFormulas) {
		Assert.isTrue(innerFormulas.length == 1, ERROR_SINGLE_FORMULA_EXPECTED);
		return new ReferencedEntityIndexPrimaryKeyTranslatingFormula(
			this.referencedEntitySuperSet,
			this.referencedEntityTypeSuperSetTransactionalIds,
			this.referencedEntityTypeIndex,
			this.worstCardinality,
			this.expansionFunction,
			innerFormulas[0]
		);
	}

	@Override
	public int getEstimatedCardinality() {
		return this.worstCardinality;
	}

	@Override
	public long getOperationCost() {
		return 1;
	}

	@Nonnull
	@Override
	public String toString() {
		return "TRANSLATE TO REFERENCED ENTITY INDEX PRIMARY KEYS";
	}

	/**
	 * Memoizes the managed target's union for the formula and its clones within a query.
	 */
	private static final class ReferencedEntitySuperSet implements Supplier<Bitmap> {
		/**
		 * Non-empty primary-key bitmaps captured in scope order, followed by any unused slots.
		 */
		private final PersistentRoaringBitmap[] contributions;
		/**
		 * Number of non-empty bitmaps in {@link #contributions}.
		 */
		private final int contributionCount;
		/**
		 * The safely published union of the captured bitmaps after its first use.
		 */
		@Nullable private volatile Bitmap bitmap;

		/**
		 * Retains the captured primary-key bitmaps for a union on first use.
		 *
		 * @param contributions non-empty primary-key bitmaps, packed in scope order
		 * @param contributionCount number of captured bitmaps, at least two
		 */
		private ReferencedEntitySuperSet(@Nonnull PersistentRoaringBitmap[] contributions, int contributionCount) {
			this.contributions = contributions;
			this.contributionCount = contributionCount;
		}

		/**
		 * Builds the union on demand. Concurrent first readers may each combine the same captured bitmaps.
		 *
		 * @return referenced entity primary keys present in any scope
		 */
		@Nonnull
		@Override
		public Bitmap get() {
			final Bitmap cachedUnion = this.bitmap;
			if (cachedUnion != null) {
				return cachedUnion;
			}
			PersistentRoaringBitmap union = this.contributions[0];
			for (int i = 1; i < this.contributionCount; i++) {
				union = PersistentRoaringBitmap.or(union, this.contributions[i]);
			}
			final Bitmap result = new BaseBitmap(union);
			this.bitmap = result;
			return result;
		}
	}

}
