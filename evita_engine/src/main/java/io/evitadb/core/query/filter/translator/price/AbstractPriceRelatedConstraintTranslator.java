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

package io.evitadb.core.query.filter.translator.price;

import io.evitadb.api.exception.EntityHasNoPricesException;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.structure.predicate.PriceContractSerializablePredicate;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.statistics.SchemaCapabilityUsageStatistics.Capability;
import io.evitadb.core.cache.HeapMemoryCacheSupervisor;
import io.evitadb.core.exception.PriceNotIndexedException;
import io.evitadb.core.query.QueryPlanningContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.prefetch.SelectionFormula;
import io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate;
import io.evitadb.core.query.algebra.price.innerRecordHandling.PriceHandlingContainerFormula;
import io.evitadb.core.query.algebra.price.priceIndex.PriceIdContainerFormula;
import io.evitadb.core.query.algebra.price.priceIndex.PriceIndexProvidingFormula;
import io.evitadb.core.query.algebra.price.priceIndex.PriceListCombinationFormula;
import io.evitadb.core.query.algebra.price.termination.PriceEvaluationContext;
import io.evitadb.core.query.algebra.price.translate.PriceIdToEntityIdTranslateFormula;
import io.evitadb.core.query.algebra.utils.FormulaFactory;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.algebra.utils.visitor.FormulaLocator;
import io.evitadb.core.query.filter.FilterByVisitor;
import io.evitadb.core.query.filter.FilterByVisitor.ProcessingScope;
import io.evitadb.core.query.filter.translator.FilteringConstraintTranslator;
import io.evitadb.core.query.filter.translator.price.alternative.SellingPriceAvailableBitmapFilter;
import io.evitadb.core.session.EvitaSession;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.function.TriFunction;
import io.evitadb.index.Index;
import io.evitadb.index.price.model.PriceIndexKey;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Objects;

import static io.evitadb.core.query.algebra.price.predicate.PricePredicate.ALL_CONTRACT_FILTER;

/**
 * Abstract superclass for price related {@link FilteringConstraintTranslator} implementations that unifies the shared
 * logic together.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
abstract class AbstractPriceRelatedConstraintTranslator<T extends FilterConstraint> implements FilteringConstraintTranslator<T> {

	/**
	 * Checks whether the planner can prefetch entities with this request's selling-price context. The body
	 * alternative requires the currency and nonempty price-list priority used by
	 * {@link PriceContractSerializablePredicate} and a decorator that carries the current request's predicate.
	 *
	 * @param filterByVisitor the visitor translating the price filter
	 * @return whether the planner can offer the prefetched selling-price filter
	 */
	protected static boolean isSellingPricePrefetchPossible(@Nonnull FilterByVisitor filterByVisitor) {
		return filterByVisitor.isPrefetchPossible() &&
			prefetchedDecoratorsCarryRequestPricePredicate(filterByVisitor) &&
			filterByVisitor.getEvitaRequest().isSellingPriceContextAvailable();
	}

	/**
	 * Creates the catalog-wide price filter. Local criteria constrain visible-price membership when prefetching
	 * guarantees the current request's price predicate. In a read-only session with the heap cache enabled,
	 * the filter uses the decorator's selling-price context or accepts any visible indexed price without a context.
	 *
	 * @param filterByVisitor the visitor translating the price filter
	 * @param priceLists      local price lists, or null for any list
	 * @param currency        local currency, or null for any currency
	 * @param validIn         local validity moment, or null for any validity
	 * @return the filter to apply to prefetched entities in the catalog-wide lookup
	 */
	@Nonnull
	protected static SellingPriceAvailableBitmapFilter createCatalogWidePriceFilter(
		@Nonnull FilterByVisitor filterByVisitor,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn
	) {
		final String[] additionalPriceLists = filterByVisitor.getEvitaRequest().getFetchesAdditionalPriceLists();
		if (prefetchedDecoratorsCarryRequestPricePredicate(filterByVisitor)) {
			return new SellingPriceAvailableBitmapFilter(
				additionalPriceLists, priceLists, currency, validIn, ALL_CONTRACT_FILTER
			);
		}
		return new SellingPriceAvailableBitmapFilter(additionalPriceLists);
	}

	/**
	 * Checks whether prefetching guarantees a decorator with this request's price predicate. In a read-only
	 * session, a heap entity cache hit can preserve a predicate created for an earlier request.
	 *
	 * @param filterByVisitor the visitor translating the price filter
	 * @return whether prefetching guarantees a decorator with this request's price predicate
	 */
	private static boolean prefetchedDecoratorsCarryRequestPricePredicate(@Nonnull FilterByVisitor filterByVisitor) {
		final QueryPlanningContext context = filterByVisitor.getQueryContext();
		final EvitaSession session = context.getEvitaSession();
		return !(context.getCacheSupervisor() instanceof HeapMemoryCacheSupervisor &&
			session != null && session.isReadOnly());
	}

	/**
	 * Attaches the prefetch price filter. Its entity prices describe the request-wide price context, which may
	 * differ from the index delegate's conjunction when a constraint is split across Boolean branches.
	 * Keep the delegate's histogram side output for such branches.
	 *
	 * @param visitor active filter translator
	 * @param delegate index filter for the current conjunction
	 * @param priceLists price-list priorities of the delegate, or `null` for every list
	 * @param currency currency of the delegate, or `null` for every currency
	 * @param validIn validity moment of the delegate, or `null` to ignore validity
	 * @param filter predicate applied by the alternative
	 * @param collectHistogram whether this conjunction supplies per-inner-record histogram observations
	 * @return formula with the existing prefetch and index routes
	 */
	@Nonnull
	protected static Formula withPrefetchAlternative(
		@Nonnull FilterByVisitor visitor,
		@Nonnull Formula delegate,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull PriceContractPredicate filter,
		boolean collectHistogram
	) {
		visitor.registerPrefetchedPriceFilter();
		final EvitaRequest request = visitor.getEvitaRequest();
		final boolean sameContext = collectHistogram && priceLists != null && currency != null
			&& Arrays.equals(priceLists, request.getRequiresPriceLists())
			&& currency.equals(request.getRequiresCurrency())
			&& Objects.equals(validIn, request.getRequiresPriceValidIn());
		return new SelectionFormula(
			delegate,
			new SellingPriceAvailableBitmapFilter(request.getFetchesAdditionalPriceLists(), filter, sameContext)
		);
	}

	/**
	 * Method creates formula structure where second, third and additional formulas subtract the result of the previous
	 * formula results in the chain and then get combined with them by OR query the aim is there to create distinct
	 * result where for each record only its price from most prioritized price list is taken into an account.
	 */
	@Nonnull
	protected static List<Formula> createPriceListFormula(
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull TriFunction<String, Currency, PriceInnerRecordHandling, Formula> priceListFormulaComputer
	) {
		final List<Formula> formulas = new ArrayList<>(PriceInnerRecordHandling.values().length);
		for (PriceInnerRecordHandling innerRecordHandling : PriceInnerRecordHandling.values()) {
			final CompositeObjectArray<Formula> priceListFormulas = new CompositeObjectArray<>(Formula.class);
			if (priceLists == null) {
				//noinspection DataFlowIssue
				final Formula initialFormula = priceListFormulaComputer.apply(null, currency, innerRecordHandling);
				if (!(initialFormula instanceof EmptyFormula)) {
					priceListFormulas.add(translateFormula(initialFormula));
				}
			} else {
				Serializable firstFormulaPriceList = null;
				Formula lastFormula = null;
				for (String priceList : priceLists) {
					//noinspection DataFlowIssue
					final Formula priceListFormula = priceListFormulaComputer.apply(priceList, currency, innerRecordHandling);
					if (!(priceListFormula instanceof EmptyFormula)) {
						final Formula translatedFormula = translateFormula(priceListFormula);

						if (lastFormula == null) {
							firstFormulaPriceList = priceList;
							lastFormula = translatedFormula;
						} else {
							final PriceEvaluationContext priceContext = new PriceEvaluationContext(
								validIn,
								FormulaFinder.find(
									translatedFormula, PriceIndexProvidingFormula.class, LookUp.SHALLOW
								)
									.stream()
									.map(it -> it.getPriceIndex().getPriceIndexKey())
									.distinct()
									.toArray(PriceIndexKey[]::new)
							);
							lastFormula = new PriceListCombinationFormula(
								lastFormula instanceof PriceListCombinationFormula ?
									((PriceListCombinationFormula)lastFormula).getCombinedPriceListNames() : firstFormulaPriceList, priceList,
								priceContext, lastFormula, translatedFormula
							);
						}
						priceListFormulas.add(lastFormula);
					}
				}
			}
			if (!priceListFormulas.isEmpty()) {
				formulas.add(
					new PriceHandlingContainerFormula(
						innerRecordHandling,
						FormulaFactory.or(priceListFormulas.toArray())
					)
				);
			}
		}

		return formulas;
	}

	/**
	 * Verifies that the prices for the entities being processed by the given FilterByVisitor are indexed.
	 * If the entity type is known, the method checks if the schema allows prices and ensures that
	 * all the processing scopes are indexed for prices in the schema.
	 *
	 * @param filterByVisitor the visitor that processes the filter by which entities are being filtered
	 *                        and checked for price indexing
	 */
	protected static void verifyEntityPricesAreIndexed(@Nonnull FilterByVisitor filterByVisitor) {
		if (filterByVisitor.isEntityTypeKnown()) {
			final EntitySchemaContract schema = filterByVisitor.getSchema();
			Assert.isTrue(
				schema.isWithPrice(),
				() -> new EntityHasNoPricesException(schema.getName())
			);
			final ProcessingScope<? extends Index<?>> processingScope = filterByVisitor.getProcessingScope();
			Assert.isTrue(
				processingScope.getScopes().stream().allMatch(schema::isPriceIndexedInScope),
				() -> new PriceNotIndexedException(schema)
			);
			// recorded only past the assertion, so the count means "a query depended on this flag being on" rather
			// than "a query mentioned prices" - the former is what makes dropping the flag a breaking change
			filterByVisitor.getQueryContext().recordRequestedEntityCapability(
				schema, Capability.PRICED, processingScope.getScopes()
			);
		}
	}

	/**
	 * Translates an initial formula into a new formula if it contains a {@link PriceIdContainerFormula}.
	 * If the initial formula contains a {@link PriceIdContainerFormula}, it wraps the initial formula
	 * in a {@link PriceIdToEntityIdTranslateFormula} to translate price IDs to entity IDs.
	 * Otherwise, it returns the initial formula unchanged.
	 *
	 * @param initialFormula the formula to be translated
	 * @return the translated formula or the initial formula if no translation is needed
	 */
	@Nonnull
	private static Formula translateFormula(@Nonnull Formula initialFormula) {
		final Formula translatedFormula;
		if (FormulaLocator.contains(initialFormula, PriceIdContainerFormula.class)) {
			translatedFormula = new PriceIdToEntityIdTranslateFormula(initialFormula);
		} else {
			translatedFormula = initialFormula;
		}
		return translatedFormula;
	}

}
