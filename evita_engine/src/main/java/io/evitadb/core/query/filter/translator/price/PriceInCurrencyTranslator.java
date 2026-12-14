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
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.price.alternative.SellingPriceAvailableBitmapFilter;
import io.evitadb.index.price.model.PriceIndexKey;

import javax.annotation.Nonnull;
import java.util.Currency;
import java.util.List;

import static io.evitadb.core.query.algebra.price.predicate.PricePredicate.ALL_CONTRACT_FILTER;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link PriceInCurrency} to {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PriceInCurrencyTranslator extends AbstractPriceRelatedConstraintTranslator<PriceInCurrency> {

	/**
	 * Builds the currency filter unless a more specific price constraint handles the same conjunction.
	 * A collection query can use the prefetched alternative when prefetch is possible, the decorators carry
	 * the request's price predicate, and the request has no selling-price context or validity moment.
	 * The alternative checks for an existing, indexed, visible price in the constraint's currency. It applies
	 * no list or validity restriction of its own and supplies only entity membership. Queries that request a
	 * price histogram or order by price or discount in this query scope keep the index formula for its records.
	 *
	 * @param priceInCurrency the currency constraint
	 * @param filterByVisitor visitor resolving the conjunction and available indexes
	 * @return the formula for filtering by currency, or a skip formula when another constraint handles it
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
			final boolean collectHistogram = filterByVisitor.isHistogramSideOutputApplicable();
			if (filterByVisitor.isEntityTypeKnown()) {
				final Formula filteringFormula = PriceListCompositionTerminationVisitor.translate(
					createFormula(filterByVisitor, currency),
					null, currency, null, filterByVisitor.getQueryPriceMode(), null,
					collectHistogram
				);
				final EvitaRequest request = filterByVisitor.getEvitaRequest();
				if (isCurrencyPrefetchPossible(filterByVisitor, request)) {
					return new SelectionFormula(
						filteringFormula,
						new SellingPriceAvailableBitmapFilter(
							request.getFetchesAdditionalPriceLists(), null, currency, null, ALL_CONTRACT_FILTER
						)
					);
				} else {
					return filteringFormula;
				}
			} else {
				return new EntityFilteringFormula(
					"price in currency filter",
					new SellingPriceAvailableBitmapFilter(
						filterByVisitor.getEvitaRequest().getFetchesAdditionalPriceLists()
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
	 * Checks whether a price histogram or an ordering can read price records from this query's filter formula.
	 *
	 * @param request the request whose requirements and ordering are checked
	 * @return whether the request needs the index formula's price records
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

	/**
	 * Checks whether the currency filter can offer the prefetched alternative. The alternative tests the prices
	 * visible on the prefetched decorator, which a request-wide selling-price context or validity moment narrows,
	 * so it is offered only when the request has neither. The decorators must also carry the request's price
	 * predicate, and neither a price histogram nor price ordering may need the index formula's price records.
	 *
	 * @param filterByVisitor the visitor translating the currency filter
	 * @param request         the request the visitor translates
	 * @return whether the planner can offer the prefetched currency filter
	 */
	private static boolean isCurrencyPrefetchPossible(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nonnull EvitaRequest request
	) {
		// request-wide price lists and validity can come from another branch
		return filterByVisitor.isPrefetchPossible() && !request.isSellingPriceContextAvailable() &&
			request.matchesRequiredPriceValidity(null) &&
			prefetchedDecoratorsCarryRequestPricePredicate(filterByVisitor) &&
			!requiresFilteredPriceRecords(request);
	}

}
