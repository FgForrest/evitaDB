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

package io.evitadb.core.query.algebra.base;

import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import io.evitadb.core.query.algebra.identity.TokenList;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/**
 * And formula will perform boolean conjunction (AND) on multiple bitmaps at once.
 * Example input:
 *
 * [1,    3, 4, 5, 8]
 * [1, 2,    4,    8]
 * [1, 2, 3, 4, 5]
 *
 * Produces output:
 *
 * [1, 4]
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class AndFormula extends AbstractBitmapCacheableFormula {
	/**
	 * Unique identifier of this formula used in {@link AbstractFormula#getClassId()} as the identity discriminator.
	 */
	private static final long CLASS_ID = 2754438812730972016L;
	/**
	 * Lazily initialized list of inner formulas sorted by their estimated cost (cheapest first) to allow
	 * short-circuit evaluation during AND computation.
	 */
	@IdentityExempt(IdentityExempt.Reason.STATE)
	@Nullable private List<Formula> sortedFormulasByComplexity;

	public AndFormula(@Nonnull Formula... innerFormulas) {
		super(null);
		Assert.isTrue(innerFormulas.length > 1, "And formula has no sense with " + innerFormulas.length + " inner formulas!");
		this.initFields(innerFormulas);
	}

	/**
	 * Creates an intersection over retained bitmap operands.
	 *
	 * @param bitmaps at least two bitmap operands to intersect; the array and its bitmaps are retained without copying
	 */
	public AndFormula(@Nonnull Bitmap... bitmaps) {
		super(bitmaps);
		Assert.isTrue(bitmaps.length > 1, "And formula has no sense with " + bitmaps.length + " inner bitmaps!");
		this.initFields();
	}

	@Nonnull
	@Override
	public Formula getCloneWithInnerFormulas(@Nonnull Formula... innerFormulas) {
		if (innerFormulas.length == 0) {
			return EmptyFormula.INSTANCE;
		} else if (innerFormulas.length == 1) {
			return innerFormulas[0];
		} else {
			return new AndFormula(innerFormulas);
		}
	}

	@Override
	public int getEstimatedCardinality() {
		if (this.bitmaps == null) {
			return getMinEstimatedCardinality(this.innerFormulas);
		} else {
			if (this.bitmaps.length == 0) {
				return 0;
			}
			int min = this.bitmaps[0].size();
			for (int i = 1; i < this.bitmaps.length; i++) {
				final int size = this.bitmaps[i].size();
				if (size < min) {
					min = size;
				}
			}
			return min;
		}
	}

	@Override
	public long getOperationCost() {
		return 9;
	}

	@Override
	public void clearMemory() {
		super.clearMemory();
		this.sortedFormulasByComplexity = null;
	}

	@Override
	protected long getEstimatedBaseCost() {
		if (this.bitmaps == null) {
			return super.getEstimatedBaseCost();
		}
		long sum = 0L;
		for (final Bitmap bitmap : this.bitmaps) {
			sum += bitmap.size();
		}
		// multiply by operation cost: baseCost represents the full work on direct bitmap data
		// (scanning all elements and applying the AND operation to each). Without this multiplier,
		// the estimated cost would fall below actual cost because `getEstimatedCardinality()` returns
		// `min` (output bound), which underestimates the total per-element work of `sum * opCost`.
		return sum * getOperationCost();
	}

	/**
	 * Returns the identity formed by the canonically ordered raw bitmap operands; in formula mode there are none, and
	 * the children's keys carry the operands.
	 */
	@Nonnull
	@Override
	protected IdentityRecord identity() {
		return new Identity(this.bitmaps == null ? null : TokenList.canonical(this.bitmaps));
	}

	@Override
	protected long getClassId() {
		return CLASS_ID;
	}

	@Override
	protected long getCostInternal() {
		if (this.bitmaps != null) {
			// bitmaps are iterated in array order — short-circuit on empty is a best-effort
			// optimization; callers are expected to filter empties during construction
			long cost = 0L;
			for (final Bitmap bitmap : this.bitmaps) {
				if (bitmap.isEmpty()) {
					break;
				}
				cost += bitmap.size() * getOperationCost();
			}
			return cost;
		} else {
			if (this.sortedFormulasByComplexity == null) {
				this.sortedFormulasByComplexity = sortFormulasByComplexity(getInnerFormulas());
			}
			return computeSortedConjunctionCost(this.sortedFormulasByComplexity, getOperationCost());
		}
	}

	@Nonnull
	@Override
	protected Bitmap computeInternal() {
		return computeConjunctionResult(getRoaringBitmaps());
	}

	@Override
	public String toString() {
		if (ArrayUtils.isEmpty(this.bitmaps)) {
			return "AND";
		} else {
			final StringBuilder sb = new StringBuilder((this.bitmaps.length << 4) + 8);
			sb.append("AND: ");
			for (int i = 0; i < this.bitmaps.length; i++) {
				if (i > 0) {
					sb.append(", ");
				}
				sb.append(this.bitmaps[i].toString());
			}
			return sb.toString();
		}
	}

	/*
		PRIVATE METHODS
	 */

	@Nonnull
	private PersistentRoaringBitmap[] getRoaringBitmaps() {
		if (this.bitmaps != null) {
			final PersistentRoaringBitmap[] result = new PersistentRoaringBitmap[this.bitmaps.length];
			for (int i = 0; i < this.bitmaps.length; i++) {
				result[i] = RoaringBitmapBackedBitmap.getRoaringBitmap(this.bitmaps[i]);
			}
			return result;
		} else {
			if (this.sortedFormulasByComplexity == null) {
				this.sortedFormulasByComplexity = sortFormulasByComplexity(getInnerFormulas());
			}
			return computeSortedConjunctionBitmaps(this.sortedFormulasByComplexity);
		}
	}

	/**
	 * Detached computation inputs.
	 *
	 * @param bitmaps canonical raw operands, absent when children supply the operands
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	public record Identity(@Nullable TokenList bitmaps) implements IdentityRecord {
		/** Returns the owning formula identifier. */
		@Override
		public long classId() {
			return CLASS_ID;
		}

		/** Includes every operand in declaration order. */
		@Override
		public void describeTo(@Nonnull KeyAccumulator accumulator) {
			accumulator.add(this.bitmaps);
		}
	}
}
