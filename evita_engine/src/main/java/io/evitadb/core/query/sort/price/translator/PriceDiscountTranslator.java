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
import com.carrotsearch.hppc.IntObjectHashMap;
import com.carrotsearch.hppc.IntObjectMap;
import com.carrotsearch.hppc.cursors.IntObjectCursor;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.exception.EntityHasNoPricesException;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.order.PriceDiscount;
import io.evitadb.api.query.require.PriceContent;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PricesContract;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleContext;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleWithAccompanyingPrices;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.comparator.IntComparator;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordsLookupResult;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords;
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
import io.evitadb.core.query.sort.Sorter;
import io.evitadb.core.query.sort.generic.PrefetchedRecordsSorter;
import io.evitadb.core.query.sort.price.FilteredPriceRecordsCollector;
import io.evitadb.core.query.sort.price.FilteredPricesSorter;
import io.evitadb.core.query.sort.price.FilteredPricesSorter.NonSortedRecordsProvider;
import io.evitadb.core.query.sort.price.FilteredPricesSorter.PriceRecordsLookupResultAware;
import io.evitadb.core.query.sort.price.PriceSortingSources;
import io.evitadb.core.query.sort.translator.OrderingConstraintTranslator;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.RoaringBitmapBackedBitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import lombok.RequiredArgsConstructor;
import io.evitadb.roaringbitmap.PersistentRoaringBitmap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/**
 * This implementation of {@link OrderingConstraintTranslator} converts {@link PriceDiscount} to {@link Sorter}.
 * It sorts by the amount of the discount - i.e. the difference between the selling price and the reference price
 * specified by the array of price lists in prioritized order.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2024
 */
public class PriceDiscountTranslator implements OrderingConstraintTranslator<PriceDiscount> {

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
	 * @param referencePriceFormulas reference lookups in shallow filter-context order
	 * @return a comparator for comparing {@link PriceRecordContract} objects based on price, never null
	 */
	@Nonnull
	private static Comparator<PriceRecordContract> createPriceComparator(
		@Nonnull OrderDirection orderDirection,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull Formula[] referencePriceFormulas
	) {
		final IntComparator priceComparator = orderDirection == OrderDirection.ASC ?
			Integer::compare : (o1, o2) -> Integer.compare(o2, o1);
		final ToIntFunction<PriceRecordContract> priceExtractor = queryPriceMode == QueryPriceMode.WITH_TAX ?
			PriceRecordContract::priceWithTax : PriceRecordContract::priceWithoutTax;
		return new DiscountIndexComparator(priceComparator, priceExtractor, referencePriceFormulas);
	}

	/**
	 * Plans discount ordering using the selling sources and their matching reference contexts.
	 *
	 * @param priceDiscount the requested discount ordering and reference price lists
	 * @param orderByVisitor the planning visitor and its filter formula
	 * @return the sorters that implement the ordering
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
		final PriceSortingSources priceSources = new PriceSortingSources(
			orderByVisitor.getFilteringFormula(), orderByVisitor.getFilterByVisitor().hasNegatedPriceConstraint()
		);
		final PriceFilteringEnvelopeContainer firstEnvelope = priceSources.getFirstEnvelope();
		if (firstEnvelope == null) {
			// without a price filter there is no price for sale and so no discount to sort by on either route - the
			// prefetched entities carry no price context either, so no prefetch comparator is registered and no price
			// is prefetched; outside a segment every entity of the ordered scopes keeps its ascending primary key
			// order, a segment takes none of them
			return orderByVisitor.isWithinSegment() ?
				Stream.empty() : Stream.of(orderByVisitor.restrictToOrderedScopes(NoSorter.INSTANCE));
		}

		// if prefetch happens we need to prefetch prices so that the entity comparator can work
		orderByVisitor.addRequirementToPrefetch(PriceContent.respectingFilter());

		final Formula[] referencePriceFormulas = new Formula[priceSources.getEnvelopeCount()];
		if (referencePriceFormulas.length == 1) {
			referencePriceFormulas[0] =
				createReferencePriceFormula(orderByVisitor, firstEnvelope, priceLists, queryPriceMode);
		} else {
			int index = 0;
			for (final PriceFilteringEnvelopeContainer envelope : priceSources.getEnvelopes()) {
				referencePriceFormulas[index++] =
					createReferencePriceFormula(orderByVisitor, envelope, priceLists, queryPriceMode);
			}
		}
		final Sorter thisSorter = new FilteredPricesSorter(
			createPriceComparator(priceDiscount.getOrder(), queryPriceMode, referencePriceFormulas),
			priceSources
		);

		// and for the scenario where the entities are prefetched instantiate different comparator - for entity objects
		final EntityComparator entityComparator;
		final Function<PriceContract, BigDecimal> priceExtractor = queryPriceMode == QueryPriceMode.WITH_TAX ?
			PriceContract::priceWithTax : PriceContract::priceWithoutTax;
		final boolean withinSegment = orderByVisitor.isWithinSegment();
		if (priceDiscount.getOrder() == OrderDirection.ASC) {
			entityComparator = new EntityPriceDiscountEntityComparator(
				queryPriceMode, priceExtractor, Comparator.naturalOrder(), priceLists, withinSegment
			);
		} else {
			entityComparator = new EntityPriceDiscountEntityComparator(
				queryPriceMode, priceExtractor, Comparator.reverseOrder(), priceLists, withinSegment
			);
		}

		// return both sorters
		// an `inScope` ordering sorts only the entities of its scope on either route, the others are passed on
		return Stream.of(
			orderByVisitor.restrictToOrderedScopes(new PrefetchedRecordsSorter(entityComparator)),
			orderByVisitor.restrictToOrderedScopes(thisSorter)
		);
	}

	/**
	 * Comparator for entities based on their discounted price. The discounted price is calculated
	 * using a provided function to extract the price and a comparator to compare the extracted prices.
	 * The class supports memoization for performance optimization.
	 *
	 * This comparator is used for prefetched entities when we can access full price information in the fetched
	 * body of entities.
	 */
	@SuppressWarnings("ComparatorNotSerializable")
	@RequiredArgsConstructor
	private static class EntityPriceDiscountEntityComparator implements EntityComparator {
		/**
		 * The name of the accompanying price that contains the discounted price.
		 */
		private static final String DISCOUNTED_PRICE = "discountedPrice";
		/**
		 * The constant representing a non-calculable discount. We need non-null representation for the memoization
		 * index. Otherwise, this value represent a factual NULL value.
		 */
		private static final BigDecimal NEGATIVE_DISCOUNT = BigDecimal.valueOf(-1);
		/**
		 * The price mode of the query, which decides the price for sale the discount is computed from.
		 */
		private final QueryPriceMode queryPriceMode;
		/**
		 * The function to extract the price from the price contract (sometimes the price with tax is used, sometimes
		 * the price without tax is used).
		 */
		private final Function<PriceContract, BigDecimal> priceExtractor;
		/**
		 * The comparator to compare the prices (ASC/DESC).
		 */
		private final Comparator<BigDecimal> priceComparator;
		/**
		 * The array of price lists to be used for calculating the discounted price.
		 */
		private final String[] discountPriceLists;
		/**
		 * `true` when the comparator orders a segment, which classifies every entity up front so that an entity without
		 * a discount is left out of the segment even when it is the only one there - it is never compared then.
		 */
		private final boolean withinSegment;
		/**
		 * Memoized discounts for the entities so that for each entity the discount is calculated only once.
		 * NULL values are represented by {@link #NEGATIVE_DISCOUNT}.
		 */
		private final IntObjectMap<BigDecimal> memoizedDiscounts = new IntObjectHashMap<>(64);
		/**
		 * Contains primary keys of entities for which the discounted price could not be calculated.
		 */
		private CompositeObjectArray<EntityContract> nonSortedEntities;

		@Nonnull
		@Override
		public Iterable<EntityContract> getNonSortedEntities() {
			return this.nonSortedEntities == null ? List.of() : this.nonSortedEntities;
		}

		/**
		 * Within a segment, classifies the entity as sortable when it has a price for sale and a discount against it,
		 * memoizing the discount for the comparisons that follow; outside a segment every entity is sortable and the
		 * ones without a discount are reported while comparing.
		 *
		 * @param entity the entity to classify
		 * @return `true` when the entity is to be sorted by this comparator
		 */
		@SuppressWarnings("NumberEquality")
		@Override
		public boolean canSort(@Nonnull EntityContract entity) {
			if (!this.withinSegment) {
				return true;
			}
			return entity.getPriceForSaleIfAvailable().isPresent() && getPriceDiscount(entity) != NEGATIVE_DISCOUNT;
		}

		@SuppressWarnings({"NumberEquality", "ObjectInstantiationInEqualsHashCode"})
		@Override
		public int compare(EntityContract o1, EntityContract o2) {
			final BigDecimal priceDiscount1 = getPriceDiscount(o1);
			final BigDecimal priceDiscount2 = getPriceDiscount(o2);
			if (NEGATIVE_DISCOUNT == priceDiscount1 && NEGATIVE_DISCOUNT == priceDiscount2) {
				if (this.nonSortedEntities == null) {
					this.nonSortedEntities = new CompositeObjectArray<>(EntityContract.class);
				}
				this.nonSortedEntities.add(o1);
				this.nonSortedEntities.add(o2);
				return Integer.compare(o1.getPrimaryKeyOrThrowException(), o2.getPrimaryKeyOrThrowException());
			} else if (NEGATIVE_DISCOUNT == priceDiscount1) {
				if (this.nonSortedEntities == null) {
					this.nonSortedEntities = new CompositeObjectArray<>(EntityContract.class);
				}
				this.nonSortedEntities.add(o1);
				return 1;
			} else if (NEGATIVE_DISCOUNT == priceDiscount2) {
				if (this.nonSortedEntities == null) {
					this.nonSortedEntities = new CompositeObjectArray<>(EntityContract.class);
				}
				this.nonSortedEntities.add(o2);
				return -1;
			} else {
				return this.priceComparator.compare(
					priceDiscount1,
					priceDiscount2
				);
			}
		}

		/**
		 * Calculates the discounted price for a given entity. If the discounted price has been memoized,
		 * it will return the memoized value. Otherwise, it will compute the discounted price based on
		 * the accompanying prices available in the entity.
		 *
		 * @param entity The entity for which the discounted price is to be calculated.
		 * @return The discounted price of the entity as a BigDecimal.
		 */
		@Nonnull
		private BigDecimal getPriceDiscount(@Nonnull EntityContract entity) {
			final BigDecimal memoizedResult = this.memoizedDiscounts.get(entity.getPrimaryKeyOrThrowException());
			if (memoizedResult != null) {
				return memoizedResult;
			}
			final Optional<PriceForSaleWithAccompanyingPrices> calculatedPrices;
			if (entity instanceof ServerEntityDecorator sed && sed.getPriceForSaleContext().isPresent()) {
				final PriceForSaleContext priceForSaleContext = sed.getPriceForSaleContext().get();
				// the body of the entity holds also the prices of the discount price lists the decorator may hide, but
				// it knows no query and so no price mode - the computation is handed the one of the query
				final Entity delegate = sed.getDelegate();
				calculatedPrices = PricesContract.computePriceForSale(
					delegate.getPrices(),
					delegate.getPriceInnerRecordHandling(),
					priceForSaleContext.currency().orElseThrow(ContextMissingException::new),
					priceForSaleContext.atTheMoment().orElse(null),
					priceForSaleContext.priceListPriority().orElseThrow(ContextMissingException::new),
					Objects::nonNull,
					new AccompanyingPrice[]{
						new AccompanyingPrice(DISCOUNTED_PRICE, this.discountPriceLists)
					},
					this.queryPriceMode
				);
			} else {
				calculatedPrices = entity.getPriceForSaleWithAccompanyingPrices(
					new AccompanyingPrice[]{
						new AccompanyingPrice(DISCOUNTED_PRICE, this.discountPriceLists)
					}
				);
			}

			final BigDecimal calculatedResult = calculatedPrices
				.map(priceCalculation -> {
					final BigDecimal priceForSale = this.priceExtractor.apply(priceCalculation.priceForSale());
					return priceCalculation.accompanyingPrices()
						.get(DISCOUNTED_PRICE)
						.map(this.priceExtractor)
						.map(discountedPrice -> {
							final BigDecimal discount = discountedPrice.subtract(priceForSale);
							return BigDecimal.ZERO.compareTo(discount) < 0 ? discount : BigDecimal.ZERO;
						})
						.orElse(NEGATIVE_DISCOUNT);
				})
				.orElse(NEGATIVE_DISCOUNT);
			this.memoizedDiscounts.put(entity.getPrimaryKeyOrThrowException(), calculatedResult);
			return calculatedResult;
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
		@Nonnull private final Formula[] referencePriceFormulas;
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
		 * Contains result of the matching algorithm that pairs {@link PriceRecord} of reference prices to entity
		 * primary keys visible in formula result.
		 */
		private PriceRecordContract[] referencePriceRecords;
		/**
		 * Contains array of entity primary keys for which no reference {@link PriceRecord} was found.
		 */
		@Nullable private Bitmap nonSortedEntities;

		/**
		 * Creates a discount comparator with the reference lookups for the available selling contexts.
		 *
		 * @param priceComparator requested ordering of discounts
		 * @param priceExtractor extracts amounts in the query price mode
		 * @param referencePriceFormulas reference lookups indexed by selling context
		 */
		public DiscountIndexComparator(
			@Nonnull IntComparator priceComparator,
			@Nonnull ToIntFunction<PriceRecordContract> priceExtractor,
			@Nonnull Formula[] referencePriceFormulas
		) {
			this.priceComparator = priceComparator;
			this.priceExtractor = priceExtractor;
			this.referencePriceFormulas = referencePriceFormulas;
		}

		/**
		 * Resolves reference records in the context that supplied each selected selling record.
		 *
		 * @param queryContext the execution context for reference price collection
		 * @param filteredEntityPrimaryKeys the keys passed to the selling-price collector
		 * @param priceRecordsLookupResult the selling records, one per entity, in entity-key order
		 * @param sourceByEntity the position of the reference context that supplied each entity's selling record, or
		 *                       null to search the reference contexts in filter order
		 */
		@Override
		public void setPriceRecordsLookupResult(
			@Nonnull QueryExecutionContext queryContext,
			@Nonnull PersistentRoaringBitmap filteredEntityPrimaryKeys,
			@Nonnull FilteredPriceRecordsLookupResult priceRecordsLookupResult,
			@Nullable IntIntMap sourceByEntity
		) {
			final PriceRecordContract[] sellingPrices = priceRecordsLookupResult.getPriceRecords();
			if (sourceByEntity == null) {
				final Collection<FilteredPriceRecordAccessor> accessors;
				if (this.referencePriceFormulas.length == 1) {
					accessors = referenceAccessors(this.referencePriceFormulas[0], sellingPrices);
				} else {
					accessors = new ArrayList<>();
					for (final Formula formula : this.referencePriceFormulas) {
						accessors.addAll(referenceAccessors(formula, sellingPrices));
					}
				}
				final FilteredPriceRecordsLookupResult reference =
					new FilteredPriceRecordsCollector(filteredEntityPrimaryKeys, accessors, queryContext).getResult();
				this.referencePriceRecords = reference.getPriceRecords();
				this.nonSortedEntities = reference.getNotFoundEntities();
			} else {
				collectReferencesBySource(sellingPrices, sourceByEntity, queryContext);
			}
		}

		/**
		 * Groups the selected selling keys by the reference context of their selling record before resolving
		 * references for those keys.
		 *
		 * @param sellingPrices the selected records in entity-key order
		 * @param sourceByEntity the position of the reference context that supplied each entity's selling record
		 * @param queryContext the execution context for reference price collection
		 */
		private void collectReferencesBySource(
			@Nonnull PriceRecordContract[] sellingPrices,
			@Nonnull IntIntMap sourceByEntity,
			@Nonnull QueryExecutionContext queryContext
		) {
			final PersistentRoaringBitmap[] keysBySource =
				new PersistentRoaringBitmap[this.referencePriceFormulas.length];
			for (final PriceRecordContract sellingPrice : sellingPrices) {
				final int entityPk = sellingPrice.entityPrimaryKey();
				final int sourceIndex = sourceByEntity.get(entityPk);
				if (keysBySource[sourceIndex] == null) {
					keysBySource[sourceIndex] = new PersistentRoaringBitmap();
				}
				keysBySource[sourceIndex].add(entityPk);
			}

			final CompositeObjectArray<PriceRecordContract> records =
				new CompositeObjectArray<>(PriceRecordContract.class, false);
			final PersistentRoaringBitmap missing = new PersistentRoaringBitmap();
			for (int i = 0; i < keysBySource.length; i++) {
				final PersistentRoaringBitmap keys = keysBySource[i];
				if (keys != null) {
					final FilteredPriceRecordsLookupResult reference = new FilteredPriceRecordsCollector(
						keys, referenceAccessors(this.referencePriceFormulas[i], sellingPrices), queryContext
					).getResult();
					records.addAll(reference.getPriceRecords());
					final Bitmap notFound = reference.getNotFoundEntities();
					if (notFound != null) {
						missing.or(RoaringBitmapBackedBitmap.getRoaringBitmap(notFound));
					}
				}
			}
			this.referencePriceRecords = records.toArray();
			Arrays.sort(this.referencePriceRecords, FilteredPriceRecords.ENTITY_PK_COMPARATOR);
			this.nonSortedEntities = missing.isEmpty() ? null : new BaseBitmap(missing);
		}

		/**
		 * Prepares the reference lookup. Reference termination matches inner records against the selected
		 * selling record of each entity.
		 *
		 * @param formula reference formula built for a selling context
		 * @param sellingPrices selected records in entity-key order for inner-record matching
		 * @return reference accessors in first-match order within this context
		 */
		@Nonnull
		private Collection<FilteredPriceRecordAccessor> referenceAccessors(
			@Nonnull Formula formula,
			@Nonnull PriceRecordContract[] sellingPrices
		) {
			// the terminations get a predicate factory rather than one predicate, because the predicate advances a
			// cursor over the selling prices and every clone of a termination must start from the beginning; the
			// factories capture the records from this lookup for all of its clones
			final ToIntFunction<PriceRecordContract> priceExtractor = this.priceExtractor;
			final Formula referenceWithMatchingInnerRecords = Objects.requireNonNull(FormulaCloner.clone(
				formula,
				child -> {
					if (child instanceof SumPriceTerminationFormula sum) {
						return sum.withIndividualPricePredicateFactory(
							() -> new InnerRecordInSellingPricesMatchingPredicate(sellingPrices, priceExtractor)
						);
					} else if (child instanceof LowestPriceTerminationFormula lowest) {
						return lowest.withIndividualPricePredicateFactory(
							() -> new InnerRecordInSellingPricesMatchingPredicate(sellingPrices, priceExtractor)
						);
					}
					return child;
				}
			));
			return FormulaFinder.find(
				referenceWithMatchingInnerRecords, FilteredPriceRecordAccessor.class, LookUp.SHALLOW
			);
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
		 * Calculates the discount of the entity the passed record belongs to. The sorter passes one selling record per
		 * entity, so the record's own amount is the selling price, while the reference record is looked up by the
		 * entity's primary key. The result is memoized per entity.
		 *
		 * @param priceRecord the selling record of the entity
		 * @return the calculated discount or a constant indicating that the discount cannot be calculated
		 */
		private int getDiscountFor(@Nonnull PriceRecordContract priceRecord) {
			final int discount = this.memoizedDiscounts.get(priceRecord.entityPrimaryKey());
			if (discount != 0) {
				return discount == ZERO_DISCOUNT ? 0 : discount;
			} else {
				final int referencePriceIndex = ArrayUtils.binarySearch(
					this.referencePriceRecords,
					priceRecord,
					(p1, p2) -> Integer.compare(p1.entityPrimaryKey(), p2.entityPrimaryKey())
				);
				if (referencePriceIndex < 0) {
					this.memoizedDiscounts.put(priceRecord.entityPrimaryKey(), DISCOUNT_CANNOT_BE_CALCULATED);
					return DISCOUNT_CANNOT_BE_CALCULATED;
				} else {
					final int sellingPrice = this.priceExtractor.applyAsInt(priceRecord);
					final int referencePrice = this.priceExtractor.applyAsInt(this.referencePriceRecords[referencePriceIndex]);
					final int theDiscount = sellingPrice >= referencePrice ? 0 : referencePrice - sellingPrice;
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
