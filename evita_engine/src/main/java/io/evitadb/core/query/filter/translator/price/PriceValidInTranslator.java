/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.core.query.filter.translator.price;

import io.evitadb.api.query.filter.PriceBetween;
import io.evitadb.api.query.filter.PriceInCurrency;
import io.evitadb.api.query.filter.PriceInPriceLists;
import io.evitadb.api.query.filter.PriceValidIn;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.infra.SkipFormula;
import io.evitadb.core.query.algebra.prefetch.EntityFilteringFormula;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.price.alternative.SellingPriceAvailableBitmapFilter;
import io.evitadb.core.query.sort.price.translator.PriceDiscountTranslator;
import io.evitadb.function.TriFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Objects;

import static java.util.Optional.ofNullable;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link PriceValidIn} to {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PriceValidInTranslator extends AbstractPriceRelatedConstraintTranslator<PriceValidIn> {
	static final PriceValidInTranslator INSTANCE = new PriceValidInTranslator();

	/**
	 * Builds the validity filter with the price lists and currency resolved in the constraint's conjunction.
	 * Collection queries can use the prefetched alternative when the planner can load this request's
	 * selling-price context. Catalog-wide queries evaluate the filter on prefetched entities.
	 *
	 * @param priceValidIn    the validity constraint
	 * @param filterByVisitor visitor resolving the conjunction and available indexes
	 * @return the validity filter, an empty formula for empty lists, or a skip formula when a range constraint
	 *         applies the validity restriction
	 */
	@Nonnull
	@Override
	public Formula translate(@Nonnull PriceValidIn priceValidIn, @Nonnull FilterByVisitor filterByVisitor) {
		// if there are any more specific constraints - skip itself
		//noinspection unchecked
		if (filterByVisitor.isAnyConstraintPresentInConjunctionScopeExcludingUserFilter(PriceBetween.class)) {
			return SkipFormula.INSTANCE;
		} else {
			verifyEntityPricesAreIndexed(filterByVisitor);

			final boolean isNow = priceValidIn.getArguments().length == 0;
			final OffsetDateTime theMoment = Objects.requireNonNull(priceValidIn.getTheMoment(filterByVisitor::getNow));
			final String[] priceLists = ofNullable(filterByVisitor.findInConjunctionTree(PriceInPriceLists.class))
				.map(PriceInPriceLists::getPriceLists)
				.orElse(null);
			if (priceLists != null && priceLists.length == 0) {
				return EmptyFormula.INSTANCE;
			}

			final Currency currency = ofNullable(filterByVisitor.findInConjunctionTree(PriceInCurrency.class))
				.map(PriceInCurrency::getCurrency)
				.orElse(null);

			if (filterByVisitor.isEntityTypeKnown()) {
				final Formula filteringFormula = PriceListCompositionTerminationVisitor.translate(
					createFormula(filterByVisitor, theMoment, isNow, priceLists, currency),
					priceLists, currency, theMoment, filterByVisitor.getQueryPriceMode(), null,
					filterByVisitor.isHistogramSideOutputApplicable()
				);
				if (isSellingPricePrefetchPossible(filterByVisitor, priceLists, currency, theMoment)) {
					return new SelectionFormula(
						filteringFormula,
						SellingPriceAvailableBitmapFilter.forRequest(
							filterByVisitor.getEvitaRequest(), PricePredicate.ALL_CONTRACT_FILTER
						)
					);
				} else {
					return filteringFormula;
				}
			} else {
				return new EntityFilteringFormula(
					"price valid in filter",
					createCatalogWidePriceFilter(
						filterByVisitor, priceLists, currency, theMoment, PricePredicate.ALL_CONTRACT_FILTER
					)
				);
			}
		}
	}

	/**
	 * Method creates formula for {@link PriceValidIn} filtering query.
	 * Method is reused from {@link PriceBetweenTranslator} that builds upon this translator and {@link PriceDiscountTranslator}
	 * that uses it to search for alternative price that makes up the discount.
	 */
	@Nonnull
	public static List<Formula> createFormula(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull OffsetDateTime theMoment,
		@Nullable String[] priceLists,
		@Nullable Currency currency
	) {
		return createFormula(filterByVisitor, theMoment, false, priceLists, currency);
	}

	/**
	 * Variant of {@link #createFormula(FilterByVisitor, OffsetDateTime, String[], Currency)} that routes the
	 * underlying validity-range lookup through the cache-aware path on the price index when {@code isNow} is
	 * {@code true}. {@code isNow} must be set only when the originating {@link PriceValidIn} constraint used
	 * the {@code priceValidInNow} (no-argument) form — i.e. when {@code theMoment} equals
	 * {@code filterByVisitor.getNow()} — so that consecutive same-bucket queries reuse the previously
	 * materialized bitmap on the single-slot cache.
	 */
	@Nonnull
	private static List<Formula> createFormula(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull OffsetDateTime theMoment,
		boolean isNow,
		@Nullable String[] priceLists,
		@Nullable Currency currency
	) {
		final TriFunction<String, Currency, PriceInnerRecordHandling, Formula> priceListFormulaComputer;
		if (currency == null && priceLists == null) {
			// we don't have currency nor price lists - we need to join all records a single OR query
			priceListFormulaComputer = (priceList, curr, innerRecordHandling) -> filterByVisitor.applyOnIndexes(
				entityIndex -> FormulaFactory.or(
					entityIndex
						.getPriceListAndCurrencyIndexes()
						.stream()
						.filter(it -> innerRecordHandling.equals(it.getPriceIndexKey().getRecordHandling()))
						.map(it -> isNow
							? it.getIndexedRecordIdsValidNowFormula(theMoment)
							: it.getIndexedRecordIdsValidInFormula(theMoment))
						.toArray(Formula[]::new)
				)
			);
		} else if (currency == null) {
			// we don't have currency - we need to join records for all currencies in a single OR query
			priceListFormulaComputer = (priceList, curr, innerRecordHandling) -> filterByVisitor.applyOnIndexes(
				entityIndex -> FormulaFactory.or(
					entityIndex
						.getPriceIndexesStream(priceList, innerRecordHandling)
						.map(it -> isNow
							? it.getIndexedRecordIdsValidNowFormula(theMoment)
							: it.getIndexedRecordIdsValidInFormula(theMoment))
						.toArray(Formula[]::new)
				)
			);
		} else if (priceLists == null) {
			// we don't have price lists - we need to join records for all price lists and the same currency in a single OR query
			priceListFormulaComputer = (priceList, curr, innerRecordHandling) -> filterByVisitor.applyOnIndexes(
				entityIndex -> FormulaFactory.or(
					entityIndex
						.getPriceIndexesStream(curr, innerRecordHandling)
						.map(it -> isNow
							? it.getIndexedRecordIdsValidNowFormula(theMoment)
							: it.getIndexedRecordIdsValidInFormula(theMoment))
						.toArray(Formula[]::new)
				)
			);
		} else {
			// this is the easy way - we have both price list name and currency, we may use data from the specialized index
			priceListFormulaComputer = (priceList, curr, innerRecordHandling) -> filterByVisitor.applyOnIndexes(
				entityIndex -> ofNullable(entityIndex.getPriceIndex(priceList, currency, innerRecordHandling))
					.map(it -> (Formula) (isNow
						? it.getIndexedRecordIdsValidNowFormula(theMoment)
						: it.getIndexedRecordIdsValidInFormula(theMoment)))
					.orElse(EmptyFormula.INSTANCE)
			);
		}

		return createPriceListFormula(priceLists, currency, theMoment, priceListFormulaComputer);
	}

}
