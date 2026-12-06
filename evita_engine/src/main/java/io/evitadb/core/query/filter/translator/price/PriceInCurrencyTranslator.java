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
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.PriceDiscount;
import io.evitadb.api.query.order.PriceNatural;
import io.evitadb.api.query.visitor.FinderVisitor;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.core.query.algebra.AbstractFormula;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.infra.SkipFormula;
import io.evitadb.core.query.algebra.prefetch.EntityFilteringFormula;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.price.alternative.SellingPriceAvailableBitmapFilter;
import io.evitadb.index.price.model.PriceIndexKey;

import javax.annotation.Nonnull;
import java.util.Currency;
import java.util.List;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link PriceInCurrency} to {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PriceInCurrencyTranslator extends AbstractPriceRelatedConstraintTranslator<PriceInCurrency> {

	/**
	 * Builds the currency filter unless a more specific price constraint handles the same conjunction.
	 * For collection queries, the prefetched alternative checks visible indexed prices in the constraint's currency
	 * across all lists and validity periods. Prefetch must be possible and the request must have neither a
	 * selling-price context nor a validity moment. The planner omits the alternative when a price histogram,
	 * price ordering or discount ordering needs the price records from the index formula.
	 *
	 * @param priceInCurrency the currency constraint
	 * @param filterByVisitor visitor resolving the conjunction and available indexes
	 * @return the currency filter, or a skip formula when another price constraint applies the currency
	 */
	@Nonnull
	@Override
	public Formula translate(@Nonnull PriceInCurrency priceInCurrency, @Nonnull FilterByVisitor filterByVisitor) {
		// if there are any more specific constraints - skip itself
		//noinspection unchecked
		if (filterByVisitor.isAnyConstraintPresentInConjunctionScopeExcludingUserFilter(
			PriceInPriceLists.class, PriceValidIn.class, PriceBetween.class
		)) {
			return SkipFormula.INSTANCE;
		} else {
			verifyEntityPricesAreIndexed(filterByVisitor);

			final Currency currency = priceInCurrency.getCurrency();
			if (filterByVisitor.isEntityTypeKnown()) {
				final Formula filteringFormula = PriceListCompositionTerminationVisitor.translate(
					createFormula(filterByVisitor, currency),
					null, currency, null, filterByVisitor.getQueryPriceMode(), null,
					filterByVisitor.isHistogramSideOutputApplicable()
				);
				final EvitaRequest request = filterByVisitor.getEvitaRequest();
				if (isCurrencyPrefetchPossible(filterByVisitor, request)) {
					return new SelectionFormula(
						filteringFormula,
						SellingPriceAvailableBitmapFilter.forLocalCriteria(
							request, null, currency, null, PricePredicate.ALL_CONTRACT_FILTER
						)
					);
				}
				return filteringFormula;
			} else {
				return new EntityFilteringFormula(
					"price in currency filter",
					createCatalogWidePriceFilter(
						filterByVisitor, null, currency, null, PricePredicate.ALL_CONTRACT_FILTER
					)
				);
			}
		}
	}

	/**
	 * Method creates formula for {@link PriceInCurrency} filtering query.
	 * Method is reused from {@link PriceBetweenTranslator} that builds upon this translator.
	 */
	@Nonnull
	List<Formula> createFormula(@Nonnull FilterByVisitor filterByVisitor, @Nonnull Currency requestedCurrency) {
		return createPriceListFormula(
			null, requestedCurrency, null,
			(serializable, currency, innerRecordHandling) ->
				filterByVisitor.applyOnIndexes(
					entityIndex -> FormulaFactory.or(
						entityIndex
							.getPriceListAndCurrencyIndexes()
							.stream()
							.filter(it -> {
								final PriceIndexKey priceIndexKey = it.getPriceIndexKey();
								return innerRecordHandling.equals(priceIndexKey.getRecordHandling()) &&
									currency.equals(priceIndexKey.getCurrency());
							})
							// resolved inside the map on purpose: an index with no matching combination must not force
							// a GLOBAL lookup it has no use for
							.map(it -> it.createPriceIndexFormulaWithAllRecords(filterByVisitor.getSuperPriceIndex(entityIndex)))
							.toArray(Formula[]::new)
					)
				)

		);
	}

	/**
	 * Checks whether currency membership can be evaluated on prefetched visible prices. A request-wide selling-price
	 * context or validity moment can narrow those prices using criteria from another branch.
	 *
	 * @param filterByVisitor visitor determining whether this filter may use prefetched entities
	 * @param request request supplying the price context, ordering and histogram requirements
	 * @return whether the planner can offer the membership-only alternative
	 */
	private static boolean isCurrencyPrefetchPossible(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EvitaRequest request
	) {
		return filterByVisitor.isPrefetchPossible() && !request.isSellingPriceContextAvailable() &&
			request.matchesRequiredPriceValidity(null) && !requiresFilteredPriceRecords(request);
	}

	/**
	 * Checks for price record consumers in the request, including price ordering within segments.
	 *
	 * @param request request whose requirements and ordering are checked
	 * @return whether a histogram, price ordering or discount ordering needs the index formula's price records
	 */
	private static boolean requiresFilteredPriceRecords(@Nonnull EvitaRequest request) {
		if (request.isPriceHistogramRequested()) {
			return true;
		}
		final OrderBy orderBy = request.getQuery().getOrderBy();
		return orderBy != null && !FinderVisitor.findConstraints(
			orderBy,
			constraint -> constraint instanceof PriceNatural || constraint instanceof PriceDiscount
		).isEmpty();
	}

}
