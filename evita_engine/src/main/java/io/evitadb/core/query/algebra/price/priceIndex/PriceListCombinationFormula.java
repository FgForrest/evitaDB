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

package io.evitadb.core.query.algebra.price.priceIndex;

import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import javax.annotation.Nullable;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.NotFormula;
import io.evitadb.core.query.algebra.price.termination.PriceEvaluationContext;
import lombok.Getter;

import javax.annotation.Nonnull;

/**
 * This is formula that is an extension of {@link NotFormula} that captures the relation between a price list and
 * the price lists of higher priority, which may themselves be a nested combination.
 * Price evaluation is based on price list priority that is derived from the order they are places inside
 * {@link io.evitadb.api.query.filter.PriceInPriceLists} query. Then the lookup for query PRICE_LIST_A,
 * PRICE_LIST_B, PRICE_LIST_C looks like this:
 *
 * - first try ty find price in PRICE_LIST_A
 * - then lookup for price in PRICE_LIST_B, but only for those entities that weren't resolved on previous line
 * - then lookup for price in PRICE_LIST_C, but only for those entities that weren't resolved on previous two lines
 *
 * This formula captures the negated relation for the negated formulas composition of PRICE_LIST_B and PRICE_LIST_C.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class PriceListCombinationFormula extends NotFormula {
	/**
	 * Unique identifier of this formula used in {@link AbstractFormula#getClassId()} as the identity discriminator.
	 */
	private static final long CLASS_ID = -379304706891548493L;
	/**
	 * Label of the higher-priority price list, or of a nested combination of several, whose entity ids are
	 * subtracted from the superset formula result.
	 *
	 * @return the label of the higher-priority price list, or the comma-separated labels of a nested combination,
	 *     whose matching entities are removed from the superset
	 */
	@Getter private final String subtractedPriceListName;
	/**
	 * Name of the price list whose entity ids form the superset formula result.
	 *
	 * @return the price list whose matching entities supply the superset before subtraction
	 */
	@Getter private final String priceListName;
	/**
	 * Price evaluation context carrying information about price lists and currency used for price evaluation.
	 */
	private final PriceEvaluationContext priceEvaluationContext;

	/**
	 * Creates the price-list fallback relation by subtracting higher-priority matches.
	 *
	 * @param subtractedPriceListName the label of the higher-priority price list, or the comma-separated labels of a
	 *     nested combination, represented by the subtracted formula
	 * @param priceListName the fallback price list represented by the superset formula
	 * @param priceEvaluationContext the retained validity and ordered price-index context included in identity
	 * @param subtractedFormula the retained formula computing entities already covered by the higher-priority lists
	 * @param supersetFormula the retained formula computing fallback candidates before subtraction
	 */
	public PriceListCombinationFormula(
		@Nonnull String subtractedPriceListName,
		@Nonnull String priceListName,
		@Nonnull PriceEvaluationContext priceEvaluationContext,
		@Nonnull Formula subtractedFormula,
		@Nonnull Formula supersetFormula
	) {
		super(subtractedFormula, supersetFormula);
		this.subtractedPriceListName = subtractedPriceListName;
		this.priceListName = priceListName;
		this.priceEvaluationContext = priceEvaluationContext;
	}

	@Nonnull
	@Override
	public Formula getCloneWithInnerFormulas(@Nonnull Formula... innerFormulas) {
		return new PriceListCombinationFormula(this.subtractedPriceListName, this.priceListName, this.priceEvaluationContext, innerFormulas[0], innerFormulas[1]);
	}

	@Override
	protected long getClassId() {
		return CLASS_ID;
	}

	public String getCombinedPriceListNames() {
		return this.priceListName + ", " + this.subtractedPriceListName;
	}

	@Override
	public String toString() {
		return "WITH PRICE IN " + this.priceListName + " WHEN NO PRICE EXISTS IN " + this.subtractedPriceListName;
	}

	/** Returns detached computation inputs, with formula operands carried by the ordered child keys. */
	@Nonnull
	@Override
	protected IdentityRecord identity() {
		return new Identity(getSubtractedBitmapIdentityToken(),
			getSupersetBitmapIdentityToken(),
			this.subtractedPriceListName,
			this.priceListName,
			this.priceEvaluationContext);
	}

	/**
	 * Detached computation inputs.
	 *
	 * @param subtractedBitmap raw subtracted operand, absent with formula children
	 * @param supersetBitmap raw universe operand, absent with formula children
	 * @param subtractedPriceListName label of the subtracted price list, or comma-separated labels of a nested
	 *     combination
	 * @param priceListName name of the superset price list
	 * @param priceEvaluationContext validity and ordered target price indexes
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	public record Identity(@Nullable IdentityToken subtractedBitmap,
		@Nullable IdentityToken supersetBitmap,
		@Nonnull String subtractedPriceListName,
		@Nonnull String priceListName,
		@Nonnull PriceEvaluationContext priceEvaluationContext) implements IdentityRecord {
		/** Returns the declaring holder identifier. */
		@Override
		public long classId() {
			return CLASS_ID;
		}

		/** Includes every component in declaration order. */
		@Override
		public void describeTo(@Nonnull KeyAccumulator accumulator) {
			accumulator.add(this.subtractedBitmap);
			accumulator.add(this.supersetBitmap);
			accumulator.add(this.subtractedPriceListName);
			accumulator.add(this.priceListName);
			accumulator.add(this.priceEvaluationContext);
		}
	}

}
