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
import io.evitadb.core.query.algebra.fulltext.FulltextScoreAccessor;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import io.evitadb.core.query.algebra.identity.TokenList;
import io.evitadb.core.query.algebra.identity.TokenRole;
import io.evitadb.dataType.Scope;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.index.GlobalEntityIndex;
import io.evitadb.index.ReferencedTypeEntityIndex;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.fulltext.FulltextPhaseOneScorer.Result;
import io.evitadb.index.fulltext.FulltextScoringPolicy.Place;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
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
	implements ChildrenDependentFormula, FulltextScoreAccessor
{

	/**
	 * Unique identifier of this formula used in {@link AbstractFormula#getClassId()} as the identity discriminator.
	 */
	private static final long CLASS_ID = 2738491562847195632L;
	/**
	 * Error message thrown when {@link #getCloneWithInnerFormulas(Formula...)} receives more than one inner formula.
	 */
	public static final String ERROR_SINGLE_FORMULA_EXPECTED = "Exactly one inner formula is expected!";
	/**
	 * Supplies the union of the referenced entity primary-key bitmaps captured at construction. When two or more
	 * scopes contribute, the union is built on first use and shared with clones; otherwise the supplier returns a
	 * bitmap fixed at construction. The supplier is absent for an unmanaged target.
	 */
	@IdentityExempt(IdentityExempt.Reason.DERIVED)
	@Nullable private final Supplier<Bitmap> referencedEntitySuperSet;
	/**
	 * Ordered global index versions used by the identity; zero denotes an absent scope index, preserving every
	 * legal producer id, including minus one.
	 */
	@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
	private final long[] referencedEntityTypeSuperSetIdentityIds;
	/**
	 * Target index that knows how to translate referenced entity primary keys into its own
	 * primary keys.
	 */
	@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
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
	@IdentityExempt(IdentityExempt.Reason.STATE)
	private final int worstCardinality;
	/**
	 * Optional expansion function that will expand the inner formula result before applying the translation.
	 */
	@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
	@Nullable private final UnaryOperator<Bitmap> expansionFunction;

	/**
	 * Internal constructor used by cloning and tests. The caller guarantees that the superset is a deterministic
	 * function of the supplied global index versions. The identity records those versions instead of the bitmap.
	 *
	 * @param referencedEntitySuperSet               supplier for the managed target's primary-key superset,
	 *                                               NULL for an unmanaged target
	 * @param referencedEntityTypeSuperSetIdentityIds versions of the contributing {@link GlobalEntityIndex} instances
	 *                                               in scope order, recorded in the detached identity; zero marks an
	 *                                               absent scope index
	 * @param referencedEntityTypeIndex              target index for the translation
	 * @param worstCardinality                       worst-case estimate of the result cardinality
	 * @param expansionFunction                      retained transformation before superset filtering and translation;
	 *                                               null uses the inner bitmap unchanged
	 * @param innerFormula                           inner formula producing referenced entity primary keys
	 */
	ReferencedEntityIndexPrimaryKeyTranslatingFormula(
		@Nullable Supplier<Bitmap> referencedEntitySuperSet,
		@Nonnull long[] referencedEntityTypeSuperSetIdentityIds,
		@Nonnull ReferencedTypeEntityIndex referencedEntityTypeIndex,
		int worstCardinality,
		@Nullable UnaryOperator<Bitmap> expansionFunction,
		@Nonnull Formula innerFormula
	) {
		this.referencedEntitySuperSet = referencedEntitySuperSet;
		this.referencedEntityTypeSuperSetIdentityIds = referencedEntityTypeSuperSetIdentityIds;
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
	 * from **all** scopes. The detached identity records the versions in scope order.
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
	 * @param expansionFunction retained transformation applied before superset filtering and translation, or null
	 *                          to use the inner bitmap unchanged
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
			final long[] identityIds = new long[allScopes.length];
			final PersistentRoaringBitmap[] contributions = new PersistentRoaringBitmap[allScopes.length];
			int contributionCount = 0;
			for (int i = 0; i < allScopes.length; i++) {
				final GlobalEntityIndex globalIndex = globalIndexLookup
					.apply(targetEntityType, allScopes[i])
					.orElse(null);
				if (globalIndex == null) {
					continue;
				}
				final Bitmap primaryKeys = globalIndex.getAllPrimaryKeys();
				identityIds[i] = globalIndex.getId();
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
			this.referencedEntityTypeSuperSetIdentityIds = identityIds;
		} else {
			this.referencedEntitySuperSet = null;
			this.referencedEntityTypeSuperSetIdentityIds = ArrayUtils.EMPTY_LONG_ARRAY;
		}

		this.expansionFunction = expansionFunction;
		this.referencedEntityTypeIndex = referencedTypeEntityIndex;
		this.worstCardinality = referencedTypeEntityIndex.size();
		this.initFields(innerFormula);
	}

	/** Captures the detached semantic inputs without evaluating the holder. */
	@Nonnull
	@Override
	protected IdentityRecord identity() {
		return new Identity(TokenList.ofProducerIds(this.referencedEntityTypeSuperSetIdentityIds, false),
			new IdentityToken.ProducerId(this.referencedEntityTypeIndex.getId(), TokenRole.DIRECT),
			this.expansionFunction == null ? null : IdentityToken.OPAQUE);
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
		final Bitmap innerResult = this.innerFormulas[0].compute();
		final Bitmap referencedEntityIds = this.expansionFunction == null ?
			innerResult : this.expansionFunction.apply(innerResult);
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
			this.referencedEntityTypeSuperSetIdentityIds,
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
	 * Never provides fulltext scores. The inner formula speaks primary keys of another space than this formula's
	 * result - a fulltext formula of the referenced collection inside it scores referenced entities, not the entities
	 * this formula yields - so this formula answers the accessor lookup itself and stops a `relevanceText()` sorter
	 * from descending into it. The owners' relevance arrives through `ReferenceOwnerFulltextScoreAccessor` instead.
	 *
	 * @return always false
	 */
	@Override
	public boolean providesFulltextScores() {
		return false;
	}

	/** Refuses scoring in translated key space; only mapped owner-space sources provide these scores. */
	@Nonnull
	@Override
	public Result getFulltextScores(
		@Nonnull int[] candidates,
		@Nonnull Map<Place, Float> weights
	) {
		throw new GenericEvitaInternalError(
			"Formula `" + getClass().getSimpleName() + "` translates primary keys and provides no fulltext scores!"
		);
	}

	/**
	 * Detached semantic inputs of the holder.
	 *
	 * @param referencedEntityTypeSuperSetTransactionalIds global index versions in scope order
	 * @param referencedEntityTypeIndex target referenced-type index version
	 * @param expansionFunction opaque expansion marker, absent without expansion
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	public record Identity(
		@Nonnull TokenList referencedEntityTypeSuperSetTransactionalIds,
		@Nonnull IdentityToken referencedEntityTypeIndex,
		@Nullable IdentityToken expansionFunction
	) implements IdentityRecord {
		/** Returns the holder's class identifier. */
		@Override
		public long classId() {
			return CLASS_ID;
		}

		/** Includes every semantic input in the structural hash and retained weight. */
		@Override
		public void describeTo(@Nonnull KeyAccumulator accumulator) {
			accumulator.add(this.referencedEntityTypeSuperSetTransactionalIds);
			accumulator.add(this.referencedEntityTypeIndex);
			accumulator.add(this.expansionFunction);
		}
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
