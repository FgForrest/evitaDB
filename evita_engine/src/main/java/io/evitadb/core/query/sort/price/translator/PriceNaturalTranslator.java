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

package io.evitadb.core.query.sort.price.translator;

import com.carrotsearch.hppc.IntIntHashMap;
import com.carrotsearch.hppc.IntIntMap;
import io.evitadb.api.exception.EntityHasNoPricesException;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.PriceNatural;
import io.evitadb.api.query.require.PriceContent;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleComputationResult;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.query.sort.EntityComparator;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.generic.PrefetchedRecordsSorter;
import io.evitadb.core.query.sort.price.FilteredPricesSorter;
import io.evitadb.core.query.sort.price.PriceSortingSources;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.Assert;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Translates {@link PriceNatural} into sorters that compare indexed selling amounts.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class PriceNaturalTranslator implements OrderingConstraintTranslator<PriceNatural> {

	/**
	 * Orders by indexed selling amounts. Mixed priced arms in a collection can share one prefetch sort when
	 * their executed filter proves which source supplied each key.
	 *
	 * @param priceNatural the requested price ordering
	 * @param orderByVisitor the query's price mode, filter tree and ordered scopes
	 * @return the sorters that apply the price ordering to the selected scopes
	 */
	@Nonnull
	@Override
	public Stream<Sorter> createSorter(@Nonnull PriceNatural priceNatural, @Nonnull OrderByVisitor orderByVisitor) {
		if (orderByVisitor.isEntityTypeKnown()) {
			final EntitySchemaContract schema = orderByVisitor.getSchema();
			Assert.isTrue(
				schema.isWithPrice(),
				() -> new EntityHasNoPricesException(schema.getName())
			);
		}

		// are filtered prices used in the filtering?
		final PriceSortingSources priceSources = new PriceSortingSources(
			orderByVisitor.getFilteringFormula(), orderByVisitor.getFilterByVisitor().hasNegatedPriceConstraint()
		);
		if (priceSources.isEmpty()) {
			// without a price filter there is no price for sale to sort by on either route - the prefetched entities
			// carry no price context either, so no prefetch comparator is registered and no price is prefetched;
			// outside a segment every entity of the ordered scopes keeps its ascending primary key order, a segment
			// takes none of them
			return orderByVisitor.isWithinSegment() ?
				Stream.empty() : Stream.of(orderByVisitor.restrictToOrderedScopes(NoSorter.INSTANCE));
		}

		// The entity comparator reads the selling price when the filter has no indexed record to reuse.
		orderByVisitor.addRequirementToPrefetch(PriceContent.respectingFilter());

		// create filtered prices sorter
		final FilteredPricesSorter thisSorter = new FilteredPricesSorter(
			priceNatural.getOrderDirection(),
			orderByVisitor.getQueryPriceMode(),
			priceSources
		);

		final EntityComparator entityComparator = new PriceForSaleEntityComparator(
			orderByVisitor.getQueryPriceMode(), priceNatural.getOrderDirection(),
			orderByVisitor.getPrefetchedPriceRecordCheck(priceSources)
		);
		final Sorter prefetchSorter = new PrefetchedRecordsSorter(entityComparator);

		// an `inScope` ordering sorts only the entities of its scope on either route, the others are passed on
		if (orderByVisitor.isEntityTypeKnown() && priceSources.supportsPrefetchArmOrdering()) {
			return Stream.of(orderByVisitor.restrictToOrderedScopes(
				thisSorter.withPrefetchArmOrdering(prefetchSorter, thisSorter, null)
			));
		}
		return Stream.of(
			orderByVisitor.restrictToOrderedScopes(prefetchSorter),
			orderByVisitor.restrictToOrderedScopes(thisSorter)
		);
	}

	/**
	 * Sorts prefetched entities by their index-equivalent selling amount and memoizes that amount for the query.
	 * The stable sort preserves ascending query entity-key order for equal amounts in both directions,
	 * as the index sorter does.
	 */
	@RequiredArgsConstructor
	private static class PriceForSaleEntityComparator implements EntityComparator, Serializable {
		@Serial private static final long serialVersionUID = 5350421028034052368L;

		/**
		 * Price mode selecting the with-tax or without-tax amount to compare.
		 */
		private final QueryPriceMode queryPriceMode;
		/**
		 * Direction of the ordering.
		 */
		private final OrderDirection direction;
		/**
		 * Membership check for a selling record emitted by the price filter, or `null` when every entity qualifies.
		 */
		@Nullable private final Predicate<EntityContract> hasPriceRecord;
		/**
		 * Indexed selling amounts by entity primary key, filled by {@link #canSort}.
		 */
		private final IntIntMap memoizedPrices = new IntIntHashMap(64);

		/**
		 * Classifies the entity using the filter's indexed selling record or an indexed selection.
		 *
		 * @param entity the prefetched entity to classify, always a {@link ServerEntityDecorator}
		 * @return whether the entity has a selling price
		 */
		@Override
		public boolean canSort(@Nonnull EntityContract entity) {
			if (this.hasPriceRecord != null && !this.hasPriceRecord.test(entity)) {
				return false;
			}
			final PriceRecordContract record = FilteredPricesSorter.getPrefetchedSellingPriceRecord(entity);
			final int amount;
			if (record != null) {
				amount = PricePredicate.toIndexedPrice(record, this.queryPriceMode);
			} else {
				final ServerEntityDecorator decorator = (ServerEntityDecorator) entity;
				final PriceForSaleComputationResult selection = decorator.getIndexedPriceForSale(null).orElse(null);
				if (selection == null) {
					return false;
				}
				final int indexedPricePlaces = decorator.getSchema().getIndexedPricePlaces();
				final Map<Integer, PriceContract> components = selection.sumComponents();
				amount = components == null ?
					PricePredicate.toIndexedPrice(selection.priceForSale(), indexedPricePlaces, this.queryPriceMode) :
					PricePredicate.toIndexedPrice(components.values(), indexedPricePlaces, this.queryPriceMode);
			}
			this.memoizedPrices.put(entity.getPrimaryKeyOrThrowException(), amount);
			return true;
		}

		@Nonnull
		@Override
		public Iterable<EntityContract> getNonSortedEntities() {
			return List.of();
		}

		/**
		 * @param first first sortable entity
		 * @param second second sortable entity
		 * @return the comparison of their indexed selling amounts in the requested direction
		 */
		@Override
		public int compare(@Nonnull EntityContract first, @Nonnull EntityContract second) {
			final int firstAmount = this.memoizedPrices.get(first.getPrimaryKeyOrThrowException());
			final int secondAmount = this.memoizedPrices.get(second.getPrimaryKeyOrThrowException());
			return this.direction == OrderDirection.ASC ?
				Integer.compare(firstAmount, secondAmount) : Integer.compare(secondAmount, firstAmount);
		}
	}
}
