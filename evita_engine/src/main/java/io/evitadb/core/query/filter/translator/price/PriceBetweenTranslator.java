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

import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.query.filter.PriceBetween;
import io.evitadb.api.query.filter.PriceInCurrency;
import io.evitadb.api.query.filter.PriceInPriceLists;
import io.evitadb.api.query.filter.PriceValidIn;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.prefetch.EntityFilteringFormula;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.PriceBetweenFormula;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.PriceContractPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.PriceRecordPredicate;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.price.alternative.SellingPriceAvailableBitmapFilter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;

import static java.util.Optional.ofNullable;

/**
 * This implementation of {@link FilteringConstraintTranslator} converts {@link PriceBetween} to {@link Formula}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PriceBetweenTranslator extends AbstractPriceRelatedConstraintTranslator<PriceBetween> {

	/**
	 * Builds the range filter with the price lists, currency and validity of the constraint's conjunction.
	 * The planner can add a prefetched alternative when the conjunction's price lists, currency and validity equal
	 * the request's selling-price context.
	 *
	 * @param priceBetween    the price range constraint
	 * @param filterByVisitor visitor resolving the conjunction and available indexes
	 * @return the range filter, or an empty formula when the list constraint explicitly specifies no lists
	 * @throws ContextMissingException when the conjunction provides no price-list constraint
	 */
	@Nonnull
	@Override
	public Formula translate(@Nonnull PriceBetween priceBetween, @Nonnull FilterByVisitor filterByVisitor) {
		verifyEntityPricesAreIndexed(filterByVisitor);

		final int indexedPricePlaces = filterByVisitor.getSchema().getIndexedPricePlaces();
		final QueryPriceMode queryPriceMode = filterByVisitor.getQueryPriceMode();

		final OffsetDateTime theMoment = ofNullable(filterByVisitor.findInConjunctionTree(PriceValidIn.class))
			.map(it -> it.getTheMoment(filterByVisitor::getNow))
			.orElse(null);
		final String[] priceLists = ofNullable(filterByVisitor.findInConjunctionTree(PriceInPriceLists.class))
			.map(PriceInPriceLists::getPriceLists)
			.orElse(null);
		final Currency currency = ofNullable(filterByVisitor.findInConjunctionTree(PriceInCurrency.class))
			.map(PriceInCurrency::getCurrency)
			.orElse(null);

		// if no price lists are defined we can't interpret between query - without price lists we cannot choose
		// the selling price to compare with the limited interval
		if (priceLists == null) {
			throw new ContextMissingException(
				"Query context is missing. You cannot use price between query without specifying price lists" +
					" and currency that should be taken into account."
			);
		} else if (priceLists.length == 0) {
			return EmptyFormula.INSTANCE;
		}

		if (filterByVisitor.isEntityTypeKnown()) {
			// inject price-between inside the original formulas so memoized sub-results can still be reused
			final Formula filteringFormula;
			if (currency != null && theMoment != null) {
				final List<Formula> formula = PriceValidInTranslator.createFormula(filterByVisitor, theMoment, priceLists, currency);
				filteringFormula = applyVisitorAndReturnModifiedResult(
					priceBetween.getFrom(), priceBetween.getTo(), indexedPricePlaces,
					priceLists, currency, theMoment, queryPriceMode, formula, filterByVisitor
				);
			} else if (currency == null && theMoment != null) {
				final List<Formula> formula = PriceValidInTranslator.createFormula(filterByVisitor, theMoment, priceLists, null);
				filteringFormula = applyVisitorAndReturnModifiedResult(
					priceBetween.getFrom(), priceBetween.getTo(), indexedPricePlaces,
					priceLists, null, theMoment, queryPriceMode, formula, filterByVisitor
				);
			} else if (currency == null) {
				final List<Formula> formula = PriceInPriceListsTranslator.createFormula(filterByVisitor, priceLists, null);
				filteringFormula = applyVisitorAndReturnModifiedResult(
					priceBetween.getFrom(), priceBetween.getTo(), indexedPricePlaces,
					priceLists, null, null, queryPriceMode, formula, filterByVisitor
				);
			} else {
				final List<Formula> formula = PriceInPriceListsTranslator.createFormula(filterByVisitor, priceLists, currency);
				filteringFormula = applyVisitorAndReturnModifiedResult(
					priceBetween.getFrom(), priceBetween.getTo(), indexedPricePlaces,
					priceLists, currency, null, queryPriceMode, formula, filterByVisitor
				);
			}

			// tag with PriceBetweenFormula so UserFilterRelaxer can peel it from the price-histogram
			// baseline; placed inside SelectionFormula so prefetch trees still expose it via getDelegate()
			final Formula taggedFilteringFormula = new PriceBetweenFormula(filteringFormula);
			if (isSellingPricePrefetchPossible(filterByVisitor, priceLists, currency, theMoment)) {
				return new SelectionFormula(
					taggedFilteringFormula,
					SellingPriceAvailableBitmapFilter.forRequest(
						filterByVisitor.getEvitaRequest(),
						new PriceContractPredicate(
							priceBetween.getFrom(), priceBetween.getTo(), queryPriceMode, indexedPricePlaces
						)
					)
				);
			} else {
				return taggedFilteringFormula;
			}
		} else {
			// entity-type-unknown path defers filtering to the prefetch phase via the bitmap filter below;
			// the PriceBetweenFormula wrapper is intentionally absent — its purpose (baseline peeling) is
			// irrelevant here since no concrete price-filter formula is produced on this branch
			return new EntityFilteringFormula(
				"price between filter",
				createCatalogWidePriceFilter(
					filterByVisitor, priceLists, currency, theMoment,
					new PriceContractPredicate(
						priceBetween.getFrom(), priceBetween.getTo(), queryPriceMode, indexedPricePlaces
					)
				)
			);
		}
	}

	/**
	 * Modifies original formula in a way that it incorporates price between formula in it.
	 */
	private static Formula applyVisitorAndReturnModifiedResult(
		@Nullable BigDecimal from,
		@Nullable BigDecimal to,
		int indexedPricePlaces,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull List<Formula> formula,
		@Nonnull FilterByVisitor filterByVisitor
	) {
		final io.evitadb.core.query.algebra.price.predicate.PriceRecordPredicate priceFilter = new PriceRecordPredicate(from, to, queryPriceMode, indexedPricePlaces);

		return PriceListCompositionTerminationVisitor.translate(
			formula, priceLists, currency, validIn, filterByVisitor.getQueryPriceMode(), priceFilter,
			filterByVisitor.isHistogramSideOutputApplicable()
		);
	}

}
