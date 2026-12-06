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

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link PriceInCurrency} to {@link AbstractFormula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PriceInCurrencyTranslator extends AbstractPriceRelatedConstraintTranslator<PriceInCurrency> {

	/**
	 * Builds the currency filter unless a more specific price constraint handles the same conjunction.
	 * Collection queries can filter prefetched visible prices only when prefetch is possible, the decorators
	 * carry the current request's price predicate, and the request has neither a selling-price context nor
	 * a validity moment. These conditions let the filter check currency membership across lists and validity
	 * periods, as the index formula does.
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
		if (filterByVisitor.isAnyConstraintPresentInConjunctionScopeExcludingUserFilter(PriceInPriceLists.class, PriceValidIn.class, PriceBetween.class)) {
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
				// request-wide price lists and validity can come from another branch
				final EvitaRequest request = filterByVisitor.getEvitaRequest();
				if (filterByVisitor.isPrefetchPossible() && !request.isSellingPriceContextAvailable() &&
					request.matchesRequiredPriceValidity(null) &&
					prefetchedDecoratorsCarryRequestPricePredicate(filterByVisitor)) {
					return new SelectionFormula(
						filteringFormula,
						new SellingPriceAvailableBitmapFilter(request.getFetchesAdditionalPriceLists())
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

}
