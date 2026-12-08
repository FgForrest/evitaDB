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

import com.carrotsearch.hppc.IntCollection;
import com.carrotsearch.hppc.IntIntHashMap;
import com.carrotsearch.hppc.IntIntMap;
import com.carrotsearch.hppc.IntObjectMap;
import com.carrotsearch.hppc.cursors.IntObjectCursor;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityHasNoPricesException;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.PriceDiscount;
import io.evitadb.api.query.require.PriceContent;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PricesContract;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleComputationResult;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleContext;
import io.evitadb.api.requestResponse.data.PricesContract.SumPriceForDiscount;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.comparator.IntComparator;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordsLookupResult;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.algebra.price.termination.LowestPriceTerminationFormula;
import io.evitadb.core.query.algebra.price.termination.PriceFilteringEnvelopeContainer;
import io.evitadb.core.query.algebra.price.termination.SumPriceTerminationFormula;
import io.evitadb.core.query.algebra.price.termination.SumPriceTerminationFormula.SumPredicate;
import io.evitadb.core.query.algebra.utils.visitor.FormulaCloner;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder;
import io.evitadb.core.query.algebra.utils.visitor.FormulaFinder.LookUp;
import io.evitadb.core.query.filter.translator.price.PriceInPriceListsTranslator;
import io.evitadb.core.query.filter.translator.price.PriceListCompositionTerminationVisitor;
import io.evitadb.core.query.filter.translator.price.PriceValidInTranslator;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.core.query.sort.EntityComparator;
import io.evitadb.core.query.sort.NoSorter;
import io.evitadb.core.query.sort.OrderByVisitor;
import io.evitadb.core.query.sort.ScopedSorter;
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.generic.PrefetchedRecordsSorter;
import io.evitadb.core.query.sort.price.FilteredPriceRecordsCollector;
import io.evitadb.core.query.sort.price.FilteredPricesSorter;
import io.evitadb.core.query.sort.price.FilteredPricesSorter.NonSortedRecordsProvider;
import io.evitadb.core.query.sort.price.FilteredPricesSorter.PriceRecordsLookupResultAware;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * Translates {@link PriceDiscount} into ordering by the reduction from the reference price to the selling
 * price in indexed units. The reference price comes from the requested reference lists and the selling price's
 * inner records. Entities without a discount amount can pass to subsequent sorters.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class PriceDiscountTranslator implements OrderingConstraintTranslator<PriceDiscount> {

	/**
	 * Key used by the index and the selling selection when a component has no inner record id.
	 */
	private static final Integer INNER_RECORD_KEY_WITHOUT_ID = 0;

	/**
	 * Computes the discount for the query in indexed units.
	 *
	 * @param sellingPrice indexed selling amount
	 * @param referencePrice indexed reference amount
	 * @return the positive difference, or zero when there is no reduction
	 */
	private static int calculateDiscount(int sellingPrice, int referencePrice) {
		return sellingPrice >= referencePrice ? 0 : referencePrice - sellingPrice;
	}

	/**
	 * Creates a formula for calculation and accessing a reference price for entities based on the provided parameters.
	 * Reference price will be used for calculating the discount.
	 *
	 * @param orderByVisitor                  the visitor to handle order by
	 * @param priceFilteringEnvelopeContainer the container with price filtering envelope
	 * @param priceLists                      the array of price lists to be used
	 * @param queryPriceMode                  the mode to query price
	 * @return the created Formula, never null
	 */
	@Nonnull
	private static Formula createReferencePriceFormula(
		@Nonnull OrderByVisitor orderByVisitor,
		@Nonnull PriceFilteringEnvelopeContainer priceFilteringEnvelopeContainer,
		@Nonnull String[] priceLists,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		final Currency currency = priceFilteringEnvelopeContainer.getCurrency();
		final OffsetDateTime theMoment = priceFilteringEnvelopeContainer.getValidIn();
		// the LP built here is part of the SORT-side discount tree, not the filter tree — the histogram
		// walks only the filter tree, so this LP never participates in the per-inner-record collection
		return PriceListCompositionTerminationVisitor.translate(
			theMoment == null ?
				PriceInPriceListsTranslator.createFormula(orderByVisitor.getFilterByVisitor(), priceLists, currency) :
				PriceValidInTranslator.createFormula(orderByVisitor.getFilterByVisitor(), theMoment, priceLists, currency),
			priceLists, currency, theMoment, queryPriceMode, null,
			false
		);
	}

	/**
	 * Creates a comparator for {@link PriceRecordContract} based on the provided order direction and query price mode.
	 *
	 * @param orderDirection the direction of ordering, must not be null
	 * @param queryPriceMode the mode to query price, must not be null
	 * @param referencePriceFormula formulas supplying the indexed reference records
	 * @return a comparator for comparing {@link PriceRecordContract} objects based on price, never null
	 */
	@Nonnull
	private static Comparator<PriceRecordContract> createPriceComparator(
		@Nonnull OrderDirection orderDirection,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull List<Formula> referencePriceFormula
	) {
		final IntComparator priceComparator = orderDirection == OrderDirection.ASC ?
			Integer::compare : (o1, o2) -> Integer.compare(o2, o1);
		final ToIntFunction<PriceRecordContract> priceExtractor = queryPriceMode == QueryPriceMode.WITH_TAX ?
			PriceRecordContract::priceWithTax : PriceRecordContract::priceWithoutTax;
		return new DiscountIndexComparator(priceComparator, priceExtractor, referencePriceFormula);
	}

	/**
	 * Creates the prefetch and the index sorters that order by the indexed discount.
	 *
	 * @param priceDiscount direction and reference lists of the discount ordering
	 * @param orderByVisitor the query's price mode, filter tree and ordered scopes
	 * @return the sorters that apply the discount ordering to the selected scopes
	 */
	@Nonnull
	@Override
	public Stream<Sorter> createSorter(@Nonnull PriceDiscount priceDiscount, @Nonnull OrderByVisitor orderByVisitor) {
		if (orderByVisitor.isEntityTypeKnown()) {
			final EntitySchemaContract schema = orderByVisitor.getSchema();
			Assert.isTrue(
				schema.isWithPrice(),
				() -> new EntityHasNoPricesException(schema.getName())
			);
		}

		final String[] priceLists = priceDiscount.getInPriceLists();
		final QueryPriceMode queryPriceMode = orderByVisitor.getQueryPriceMode();

		// are filtered prices used in the filtering?
		final Collection<PriceFilteringEnvelopeContainer> sellingPriceFilteringEnvelopeContainers = FormulaFinder.find(
			orderByVisitor.getFilteringFormula(), PriceFilteringEnvelopeContainer.class, LookUp.SHALLOW
		);
		if (sellingPriceFilteringEnvelopeContainers.isEmpty()) {
			// without a price filter there is no price for sale and so no discount to sort by on either route - the
			// prefetched entities carry no price context either, so no prefetch comparator is registered and no price
			// is prefetched; outside a segment every entity of the ordered scopes keeps its ascending primary key
			// order, a segment takes none of them
			return orderByVisitor.isWithinSegment() ?
				Stream.empty() : Stream.of(orderByVisitor.restrictToOrderedScopes(NoSorter.INSTANCE));
		}

		// if prefetch happens we need to prefetch prices so that the entity comparator can work
		orderByVisitor.addRequirementToPrefetch(PriceContent.respectingFilter());

		// collect all the selling price record accessors
		final Collection<FilteredPriceRecordAccessor> sellingPriceRecordAccessors = FormulaFinder.find(
			orderByVisitor.getFilteringFormula(), FilteredPriceRecordAccessor.class, LookUp.SHALLOW
		);
		// create filtered prices sorter
		final Sorter indexSorter = new FilteredPricesSorter(
			// with specific kind of comparator
			createPriceComparator(
				priceDiscount.getOrder(),
				queryPriceMode,
				sellingPriceFilteringEnvelopeContainers.stream()
					.map(it -> createReferencePriceFormula(orderByVisitor, it, priceLists, queryPriceMode))
					.toList()
			),
			sellingPriceRecordAccessors
		);

		final Bitmap orderedScopeRecords = orderByVisitor.getRecordsOfNarrowedScopes();
		final EntityComparator entityComparator = new EntityPriceDiscountEntityComparator(
			queryPriceMode, priceDiscount.getOrder(), priceLists,
			orderByVisitor.getPrefetchedPriceRecordCheck(sellingPriceRecordAccessors),
			orderByVisitor.isWithinSegment() || orderedScopeRecords != null
		);

		// With the full price context, the prefetch sorter passes missing discounts to the next order constraint.
		final Sorter recordSorter = (sortingContext, result, skippedRecordsConsumer) -> {
			final QueryExecutionContext context = sortingContext.queryContext();
			final EvitaRequest request = context.getEvitaRequest();
			return context.getPrefetchedEntities() != null
				&& request.getRequiresCurrency() != null && request.isRequiresPriceLists() ?
				sortingContext : indexSorter.sortAndSlice(sortingContext, result, skippedRecordsConsumer);
		};
		final Sorter prefetchSorter = new PrefetchedRecordsSorter(entityComparator);
		return orderedScopeRecords == null ?
			Stream.of(prefetchSorter, recordSorter) :
			Stream.of(
				new ScopedSorter(orderedScopeRecords, prefetchSorter),
				new ScopedSorter(orderedScopeRecords, recordSorter)
			);
	}

	/**
	 * Sorts prefetched entities using their indexed reference and selling amounts. Entities without a reference
	 * are passed to the next ordering constraint.
	 */
	private static class EntityPriceDiscountEntityComparator implements EntityComparator {
		/**
		 * Marker of an entity whose discount cannot be computed; no real discount is negative.
		 */
		private static final int MISSING_DISCOUNT = -1;

		/**
		 * Price mode selecting the with-tax or without-tax amounts the discount is computed from.
		 */
		private final QueryPriceMode queryPriceMode;
		/**
		 * Direction of the ordering.
		 */
		private final OrderDirection direction;
		/**
		 * Reference price lists mapped to their priority.
		 */
		private final Map<String, Integer> referencePriority;
		/**
		 * Membership check for a selling record emitted by the price filter, or `null` when every entity qualifies.
		 */
		@Nullable private final Predicate<EntityContract> hasPriceRecord;
		/**
		 * Whether a lone entity of a segment or narrowed scope must still prove it has a discount.
		 */
		private final boolean requiresDiscountForSingleton;
		/**
		 * Indexed discounts by entity primary key, reset for each selection.
		 */
		private final IntIntMap memoizedDiscounts = new IntIntHashMap(64);
		/**
		 * Entities found to have no discount, or `null` when none was found yet in this selection.
		 */
		@Nullable private CompositeObjectArray<EntityContract> nonSortedEntities;
		/**
		 * Whether the current selection holds a single entity that must be checked for a discount.
		 */
		private boolean checkSingletonDiscount;

		/**
		 * Creates a comparator that resolves reference prices from the given price lists.
		 *
		 * @param queryPriceMode selects the with-tax or without-tax amounts the discount is computed from
		 * @param direction direction of the discount ordering
		 * @param referencePriceLists price lists in priority order
		 * @param hasPriceRecord check for a selling record emitted by the price filter
		 * @param requiresDiscountForSingleton whether a lone entity can fall out of its segment or ordered scope
		 */
		private EntityPriceDiscountEntityComparator(
			@Nonnull QueryPriceMode queryPriceMode,
			@Nonnull OrderDirection direction,
			@Nonnull String[] referencePriceLists,
			@Nullable Predicate<EntityContract> hasPriceRecord,
			boolean requiresDiscountForSingleton
		) {
			this.queryPriceMode = queryPriceMode;
			this.direction = direction;
			this.referencePriority = PricesContract.getPriceListPriorityIndex(referencePriceLists);
			this.hasPriceRecord = hasPriceRecord;
			this.requiresDiscountForSingleton = requiresDiscountForSingleton;
		}

		/**
		 * Resets the memoized amounts and checks whether a segment or scope must classify a singleton.
		 *
		 * @param selectedRecordIds candidate records of the current sort
		 */
		@Override
		public void prepareForSelection(@Nonnull Bitmap selectedRecordIds) {
			if (!this.memoizedDiscounts.isEmpty()) {
				this.memoizedDiscounts.clear();
			}
			this.nonSortedEntities = null;
			this.checkSingletonDiscount = this.requiresDiscountForSingleton && selectedRecordIds.size() == 1;
		}

		/**
		 * Accepts every entity, except that a lone entity in a segment or narrowed scope must have a discount to
		 * belong in that part of the ordering.
		 *
		 * @param entity the entity to classify
		 * @return whether to include the entity in the sortable collection
		 */
		@Override
		public boolean canSort(@Nonnull EntityContract entity) {
			return !this.checkSingletonDiscount || computeDiscount(entity) != MISSING_DISCOUNT;
		}

		/**
		 * Returns the entity's discount, computing and memoizing it on first use and noting entities without one.
		 *
		 * @param entity the entity whose discount is needed
		 * @return indexed discount, or the missing discount marker
		 */
		private int getDiscount(@Nonnull EntityContract entity) {
			final int primaryKey = entity.getPrimaryKeyOrThrowException();
			final int memoizedIndex = this.memoizedDiscounts.indexOf(primaryKey);
			if (memoizedIndex >= 0) {
				return this.memoizedDiscounts.indexGet(memoizedIndex);
			}
			final int discount = computeDiscount(entity);
			this.memoizedDiscounts.indexInsert(memoizedIndex, primaryKey, discount);
			if (discount == MISSING_DISCOUNT) {
				if (this.nonSortedEntities == null) {
					this.nonSortedEntities = new CompositeObjectArray<>(EntityContract.class);
				}
				this.nonSortedEntities.add(entity);
			}
			return discount;
		}

		/**
		 * Resolves the discount against the reference lists for the entity's inner-record strategy.
		 *
		 * @param prefetchedEntity the prefetched entity whose discount is needed, always a
		 *                         {@link ServerEntityDecorator}
		 * @return indexed discount, or the missing discount marker
		 */
		private int computeDiscount(@Nonnull EntityContract prefetchedEntity) {
			if (this.hasPriceRecord != null && !this.hasPriceRecord.test(prefetchedEntity)) {
				return MISSING_DISCOUNT;
			}
			final ServerEntityDecorator entity = (ServerEntityDecorator) prefetchedEntity;
			final PriceInnerRecordHandling handling = entity.getPriceInnerRecordHandling();
			if (handling == PriceInnerRecordHandling.SUM) {
				return computeSumDiscount(entity);
			}
			final PriceForSaleComputationResult selection = entity.getIndexedPriceForSale(null).orElse(null);
			if (selection == null) {
				return MISSING_DISCOUNT;
			}
			final PriceContract sellingPrice = selection.priceForSale();
			final PriceForSaleContext context =
				entity.getPriceForSaleContext().orElseThrow(ContextMissingException::new);
			final int indexedPricePlaces = entity.getSchema().getIndexedPricePlaces();
			final Collection<PriceContract> storedPrices = entity.getDelegate().getPrices();
			final PriceContract reference = PricesContract.getIndexedReferencePrice(
				sellingPrice, storedPrices, handling,
				context.currency().orElseThrow(ContextMissingException::new), context.atTheMoment().orElse(null),
				this.referencePriority, indexedPricePlaces
			);
			if (reference == null) {
				return MISSING_DISCOUNT;
			}
			final PriceRecordContract sellingRecord = FilteredPricesSorter.getPrefetchedSellingPriceRecord(entity);
			final int sellingAmount = sellingRecord == null ?
				PricePredicate.toIndexedPrice(sellingPrice, indexedPricePlaces, this.queryPriceMode) :
				PricePredicate.toIndexedPrice(sellingRecord, this.queryPriceMode);
			final int referenceAmount = reference == sellingPrice ? sellingAmount :
				PricePredicate.toIndexedPrice(reference, indexedPricePlaces, this.queryPriceMode);
			return calculateDiscount(sellingAmount, referenceAmount);
		}

		/**
		 * Selects index-equivalent selling and reference components in one pass through the bundle's stored prices.
		 *
		 * @param entity the bundle to sort
		 * @return indexed discount, or the missing discount marker
		 */
		private int computeSumDiscount(@Nonnull ServerEntityDecorator entity) {
			final PriceForSaleContext context = entity.getPriceForSaleContext().orElse(null);
			if (context == null) {
				return MISSING_DISCOUNT;
			}
			final int indexedPricePlaces = entity.getSchema().getIndexedPricePlaces();
			// The decorator can hide fetched prices, such as reference price lists outside the request's lists;
			// the delegate holds all of them.
			final Collection<PriceContract> storedPrices = entity.getDelegate().getPrices();
			final SumPriceForDiscount prices = PricesContract.computeSumPriceForDiscount(
				storedPrices, context.currency().orElseThrow(ContextMissingException::new),
				context.atTheMoment().orElse(null),
				context.priceListPriority().orElseThrow(ContextMissingException::new),
				this.referencePriority, this.queryPriceMode, indexedPricePlaces
			);
			if (prices == null) {
				return MISSING_DISCOUNT;
			}
			final PriceRecordContract sellingRecord = FilteredPricesSorter.getPrefetchedSellingPriceRecord(entity);
			final Map<Integer, PriceContract> sellingComponents = prices.sellingComponents();
			final int sellingAmount = sellingRecord == null ?
				PricePredicate.toIndexedPrice(sellingComponents.values(), indexedPricePlaces, this.queryPriceMode) :
				PricePredicate.toIndexedPrice(sellingRecord, this.queryPriceMode);
			int referenceAmount = 0;
			for (final PriceContract reference : prices.referenceComponents()) {
				final PriceRecordContract indexedReference;
				if (sellingRecord instanceof CumulatedVirtualPriceRecord bundle) {
					final Integer innerRecordId = reference.innerRecordId();
					final Integer innerKey = innerRecordId == null ? INNER_RECORD_KEY_WITHOUT_ID : innerRecordId;
					indexedReference = sellingComponents.get(innerKey) == reference ?
						bundle.innerRecordPrices().get(innerKey.intValue()) : null;
				} else {
					indexedReference = null;
				}
				referenceAmount += indexedReference == null ?
					PricePredicate.toIndexedPrice(reference, indexedPricePlaces, this.queryPriceMode) :
					PricePredicate.toIndexedPrice(indexedReference, this.queryPriceMode);
			}
			return calculateDiscount(sellingAmount, referenceAmount);
		}

		/**
		 * @return the entities that comparisons found to have no discount
		 */
		@Nonnull
		@Override
		public Iterable<EntityContract> getNonSortedEntities() {
			return this.nonSortedEntities == null ? List.of() : this.nonSortedEntities;
		}

		/**
		 * @param first first entity to compare
		 * @param second second entity to compare
		 * @return ordering by indexed discount, with missing discounts last
		 */
		@Override
		public int compare(@Nonnull EntityContract first, @Nonnull EntityContract second) {
			final int firstDiscount = getDiscount(first);
			final int secondDiscount = getDiscount(second);
			if (firstDiscount == MISSING_DISCOUNT || secondDiscount == MISSING_DISCOUNT) {
				return Boolean.compare(firstDiscount == MISSING_DISCOUNT, secondDiscount == MISSING_DISCOUNT);
			}
			return this.direction == OrderDirection.ASC ?
				Integer.compare(firstDiscount, secondDiscount) : Integer.compare(secondDiscount, firstDiscount);
		}
	}

	/**
	 * Comparator for entities based on their discounted price. The discounted price is calculated
	 * using a provided function to extract the price and a comparator to compare the extracted prices.
	 * The class supports memoization for performance optimization.
	 *
	 * This comparator is used for calculate the discount based on simplified information stored in the memory indexes.
	 */
	private static class DiscountIndexComparator
		implements Comparator<PriceRecordContract>,
		PriceRecordsLookupResultAware,
		NonSortedRecordsProvider,
		Serializable {
		@Serial private static final long serialVersionUID = 3931269515511851166L;
		/**
		 * Constant representing that the discount cannot be calculated.
		 */
		private static final int DISCOUNT_CANNOT_BE_CALCULATED = -1;
		/**
		 * Constant representing that the discount is zero. We cannot use the zero value as a constant because
		 * it is a default value for `int` type - i.e. for not yet calculated discounts.
		 */
		private static final int ZERO_DISCOUNT = -2;
		/**
		 * The formulas for calculating the reference price for entities.
		 */
		@Nonnull private final List<Formula> referencePriceFormulas;
		/**
		 * The function to extract the price from the price record (sometimes the price with tax is used, sometimes
		 * the price without tax is used).
		 */
		@Nonnull private final ToIntFunction<PriceRecordContract> priceExtractor;
		/**
		 * The comparator to compare the prices (ASC/DESC).
		 */
		@Nonnull private final IntComparator priceComparator;
		/**
		 * Memoized discounts for the price records.
		 */
		private final IntIntMap memoizedDiscounts = new IntIntHashMap(128);
		/**
		 * Contains result of the matching algorithm that pairs {@link PriceRecord} of selling prices to entity primary
		 * keys visible in formula result.
		 */
		private PriceRecordContract[] sellingPriceRecords;
		/**
		 * Contains result of the matching algorithm that pairs {@link PriceRecord} of reference prices to entity
		 * primary keys visible in formula result.
		 */
		private PriceRecordContract[] referencePriceRecords;
		/**
		 * Contains array of entity primary keys for which no reference {@link PriceRecord} was found.
		 */
		@Nullable private Bitmap nonSortedEntities;

		/**
		 * Creates the comparator over the index records of the selling and reference prices.
		 *
		 * @param priceComparator compares two discounts in the requested direction
		 * @param priceExtractor reads the with-tax or without-tax amount from an indexed price record
		 * @param referencePriceFormulas formulas supplying the indexed reference records
		 */
		public DiscountIndexComparator(
			@Nonnull IntComparator priceComparator,
			@Nonnull ToIntFunction<PriceRecordContract> priceExtractor,
			@Nonnull List<Formula> referencePriceFormulas
		) {
			this.priceComparator = priceComparator;
			this.priceExtractor = priceExtractor;
			this.referencePriceFormulas = referencePriceFormulas;
		}

		@Override
		public void setPriceRecordsLookupResult(
			@Nonnull QueryExecutionContext queryContext,
			@Nonnull PersistentRoaringBitmap filteredEntityPrimaryKeys,
			@Nonnull FilteredPriceRecordsLookupResult priceRecordsLookupResult
		) {
			// initialize the selling price records
			this.sellingPriceRecords = priceRecordsLookupResult.getPriceRecords();

			// now calculate the reference prices to be used for calculating the discount
			final Collection<FilteredPriceRecordAccessor> filteredPriceRecordAccessors = this.referencePriceFormulas
				.stream()
				.map(
					it -> Objects.requireNonNull(
						FormulaCloner.clone(
							it,
							formula -> {
								if (formula instanceof SumPriceTerminationFormula sptf) {
									return sptf.withIndividualPricePredicate(
										new InnerRecordInSellingPricesMatchingPredicate(this.sellingPriceRecords, this.priceExtractor)
									);
								} else if (formula instanceof LowestPriceTerminationFormula fvptf) {
									return fvptf.withIndividualPricePredicate(
										new InnerRecordInSellingPricesMatchingPredicate(this.sellingPriceRecords, this.priceExtractor)
									);
								} else {
									return formula;
								}
							}
						)
					)
				)
				.flatMap(it -> FormulaFinder.find(it, FilteredPriceRecordAccessor.class, LookUp.SHALLOW).stream())
				.toList();

			final FilteredPriceRecordsLookupResult referencePriceLookupResult = new FilteredPriceRecordsCollector(
				filteredEntityPrimaryKeys, filteredPriceRecordAccessors, queryContext
			).getResult();

			// initialize the reference prices
			this.referencePriceRecords = referencePriceLookupResult.getPriceRecords();
			// and note that some entities do not have reference prices and thus cannot be sorted
			this.nonSortedEntities = referencePriceLookupResult.getNotFoundEntities();
		}

		@Override
		public int compare(PriceRecordContract o1, PriceRecordContract o2) {
			final int priceDiscount1 = getDiscountFor(o1);
			final int priceDiscount2 = getDiscountFor(o2);
			if (DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount1 && DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount2) {
				return Integer.compare(o1.entityPrimaryKey(), o2.entityPrimaryKey());
			} else if (DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount1) {
				return 1;
			} else if (DISCOUNT_CANNOT_BE_CALCULATED == priceDiscount2) {
				return -1;
			} else {
				return this.priceComparator.compare(priceDiscount1, priceDiscount2);
			}
		}

		@Nullable
		@Override
		public Bitmap getNonSortedRecords() {
			return this.nonSortedEntities;
		}

		/**
		 * Calculates the discount for the provided price record.
		 *
		 * @param priceRecord the price record for which the discount is calculated; must not be null
		 * @return the indexed discount, or the missing discount marker when no selling or reference record exists
		 */
		private int getDiscountFor(@Nonnull PriceRecordContract priceRecord) {
			final int discount = this.memoizedDiscounts.get(priceRecord.entityPrimaryKey());
			if (discount != 0) {
				return discount == ZERO_DISCOUNT ? 0 : discount;
			} else {
				final int sellingPriceIndex = ArrayUtils.binarySearch(
					this.sellingPriceRecords,
					priceRecord,
					(p1, p2) -> Integer.compare(p1.entityPrimaryKey(), p2.entityPrimaryKey())
				);
				final int referencePriceIndex = ArrayUtils.binarySearch(
					this.referencePriceRecords,
					priceRecord,
					(p1, p2) -> Integer.compare(p1.entityPrimaryKey(), p2.entityPrimaryKey())
				);
				if (sellingPriceIndex < 0 || referencePriceIndex < 0) {
					this.memoizedDiscounts.put(priceRecord.entityPrimaryKey(), DISCOUNT_CANNOT_BE_CALCULATED);
					return DISCOUNT_CANNOT_BE_CALCULATED;
				} else {
					final int sellingPrice = this.priceExtractor.applyAsInt(this.sellingPriceRecords[sellingPriceIndex]);
					final int referencePrice = this.priceExtractor.applyAsInt(this.referencePriceRecords[referencePriceIndex]);
					final int theDiscount = calculateDiscount(sellingPrice, referencePrice);
					this.memoizedDiscounts.put(priceRecord.entityPrimaryKey(), theDiscount == 0 ? ZERO_DISCOUNT : theDiscount);
					return theDiscount;
				}
			}
		}

		/**
		 * This predicate is used to filter out the prices that do not relate to the selling price of the entity during
		 * calculation of the reference price. When discount is calculated we always want to calculate the discount as
		 * the difference between the selling price and the reference price of the very same product. This gets complicated
		 * with {@link PriceInnerRecordHandling#LOWEST_PRICE} and {@link PriceInnerRecordHandling#SUM} where the selling
		 * price refers to only one inner product or is a virtual sum of multiple products.
		 *
		 * This predicate uses optimized way for searching the selling price records. It builds on the fact that the
		 * selling price records are sorted by entity primary key and that the examined records come in ascending order
		 * of their entity primary key too. The records of a single entity may come in any order - all of them are
		 * compared with the very same selling price record, so the iteration order of the per-entity hash map
		 * {@link SumPriceTerminationFormula} examines them in does not matter.
		 */
		private static class InnerRecordInSellingPricesMatchingPredicate implements SumPredicate<PriceRecordContract> {
			/**
			 * The array of selling price records.
			 */
			private final PriceRecordContract[] sellingPriceRecords;
			/**
			 * The function to extract the price from the price record (sometimes the price with tax is used, sometimes
			 * the price without tax is used).
			 */
			private final ToIntFunction<PriceRecordContract> priceExtractor;
			/**
			 * Precalculated length of the selling price records.
			 */
			private final int sellingPriceRecordsLength;
			/**
			 * The index of the last examined selling price record.
			 */
			private int lastIndex = 0;

			public InnerRecordInSellingPricesMatchingPredicate(
				@Nonnull PriceRecordContract[] sellingPriceRecords,
				@Nonnull ToIntFunction<PriceRecordContract> priceExtractor
			) {
				this.sellingPriceRecords = sellingPriceRecords;
				this.sellingPriceRecordsLength = sellingPriceRecords.length;
				this.priceExtractor = priceExtractor;
			}

			@Override
			public boolean test(PriceRecordContract examinedRecord) {
				// the last selling price record must be reachable too - it is compared with every record of its entity,
				// not only with the first one examined
				if (this.lastIndex < this.sellingPriceRecordsLength) {
					// use the last index to locate the selling price record for comparison
					PriceRecordContract priceRecord = this.sellingPriceRecords[this.lastIndex];
					// progress until we find the record with matching entity primary key or reach the end
					while (priceRecord.entityPrimaryKey() < examinedRecord.entityPrimaryKey() && this.lastIndex + 1 < this.sellingPriceRecordsLength) {
						priceRecord = this.sellingPriceRecords[++this.lastIndex];
					}
					// if we found the record with matching entity primary key, we can now compare the inner record ids
					if (priceRecord.entityPrimaryKey() == examinedRecord.entityPrimaryKey()) {
						return priceRecord.relatesTo(examinedRecord);
					}
				}
				// if we reached the end of the selling price records, we cannot find the matching record
				return false;
			}

			@Override
			public int getMissingComponentsPrice(@Nonnull IntCollection includedInnerRecordIds) {
				// use the last index to locate the selling price record for comparison
				final PriceRecordContract priceRecord = this.lastIndex < this.sellingPriceRecords.length ?
					this.sellingPriceRecords[this.lastIndex] : null;
				if (priceRecord instanceof CumulatedVirtualPriceRecord cumulatedPriceRecord) {
					final IntObjectMap<PriceRecordContract> sellingPrices = cumulatedPriceRecord.innerRecordPrices();
					int omittedPrice = 0;
					for (IntObjectCursor<PriceRecordContract> entry : sellingPrices) {
						if (!includedInnerRecordIds.contains(entry.key)) {
							omittedPrice += this.priceExtractor.applyAsInt(entry.value);
						}
					}
					return omittedPrice;
				} else {
					return 0;
				}
			}
		}
	}
}
