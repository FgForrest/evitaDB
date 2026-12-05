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

package io.evitadb.core.query.filter.translator.price.alternative;

import com.carrotsearch.hppc.IntObjectHashMap;
import com.carrotsearch.hppc.IntObjectMap;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.PriceContent;
import io.evitadb.api.query.require.PriceContentMode;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.structure.CumulatedPrice;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.Formula;
import io.evitadb.core.query.algebra.base.ConstantFormula;
import io.evitadb.core.query.algebra.base.EmptyFormula;
import io.evitadb.core.query.algebra.prefetch.EntityToBitmapFilter;
import io.evitadb.core.query.algebra.price.FilteredOutPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords.SortingForm;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.ResolvedFilteredPriceRecords;
import io.evitadb.core.query.algebra.price.predicate.PriceAmountPredicate;
import io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.index.price.model.priceRecord.PriceRecordInnerRecordSpecific;
import io.evitadb.spi.store.catalog.shared.model.PriceInternalIdContainer;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NumberUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;

/**
 * Requests price content respecting the query filter, including any additional lists requested for fetch.
 * When a prefetched decorator exposes a selling-price context, the filter applies the price predicate to the
 * selling price and records each match for downstream price processing. Without a context, an existing,
 * decorator-visible indexed price must satisfy the predicate and any supplied list, currency and validity criteria.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class SellingPriceAvailableBitmapFilter implements EntityToBitmapFilter, FilteredPriceRecordAccessor, FilteredOutPriceRecordAccessor {
	private static final EntityFetch ENTITY_REQUIRE = new EntityFetch(new PriceContent(PriceContentMode.RESPECTING_FILTER));

	/**
	 * The entity fetch to ask for.
	 */
	private final EntityFetch entityFetch;
	/**
	 * Predicate applied to the selling price or to each visible candidate when the context is absent.
	 */
	private final PriceContractPredicate filter;
	/**
	 * Constraint price lists for catalog-wide membership, or null when membership is unrestricted by list.
	 */
	@Nullable private final String[] priceLists;
	/**
	 * Constraint currency for catalog-wide membership, or null for any currency.
	 */
	@Nullable private final Currency currency;
	/**
	 * Constraint validity moment for catalog-wide membership, or null when validity is unrestricted.
	 */
	@Nullable private final OffsetDateTime validIn;
	/**
	 * Contains array of price records that links to the price ids produced by {@link EntityToBitmapFilter#filter(QueryExecutionContext)}
	 * method. This object is available once the {@link EntityToBitmapFilter#filter(QueryExecutionContext)}  method has been called.
	 */
	private FilteredPriceRecords filteredPriceRecords;
	/**
	 * Contains result containing all entities that were filtered out by {@link #filter} predicate.
	 */
	private Formula filteredOutRecords;
	/**
	 * Memoized result of the filter.
	 */
	private Bitmap memoizedResult;

	/**
	 * Adds local membership criteria for visible prices when a prefetched decorator lacks a selling-price context.
	 * A decorator with a context uses its own selling-price calculation and the supplied price predicate.
	 *
	 * @param additionalPriceLists extra price lists to fetch
	 * @param priceLists           price lists of the constraint, or null for any list
	 * @param currency             currency of the constraint, or null for any currency
	 * @param validIn              validity moment of the constraint, or null for any validity
	 * @param filter               predicate applied to the selling price or a visible matching price
	 */
	public SellingPriceAvailableBitmapFilter(
		@Nullable String[] additionalPriceLists,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull PriceContractPredicate filter
	) {
		this.entityFetch = ArrayUtils.isEmpty(additionalPriceLists) ?
			ENTITY_REQUIRE : new EntityFetch(PriceContent.respectingFilter(additionalPriceLists));
		this.priceLists = priceLists;
		this.currency = currency;
		this.validIn = validIn;
		this.filter = filter;
	}

	/**
	 * Applies the supplied predicate to the decorator's selling price or to its visible indexed prices.
	 *
	 * @param additionalPriceLists extra price lists to fetch
	 * @param filter               predicate applied to the selling price or a visible indexed price
	 */
	public SellingPriceAvailableBitmapFilter(
		@Nullable String[] additionalPriceLists,
		@Nonnull PriceContractPredicate filter
	) {
		this(additionalPriceLists, null, null, null, filter);
	}

	/**
	 * Matches any available selling price or, without a context, any existing visible indexed price.
	 *
	 * @param additionalPriceLists extra price lists to fetch
	 */
	public SellingPriceAvailableBitmapFilter(@Nullable String... additionalPriceLists) {
		this(additionalPriceLists, PricePredicate.ALL_CONTRACT_FILTER);
	}

	@Nonnull
	@Override
	public EntityFetch getEntityRequire() {
		return this.entityFetch;
	}

	@Nullable
	@Override
	public PriceAmountPredicate getRequestedPredicate() {
		return this.filter.getRequestedPredicate();
	}

	@Nonnull
	@Override
	public Formula getCloneWithPricePredicateFilteredOutResults() {
		Assert.isPremiseValid(this.filteredOutRecords != null, "Filter was not yet called on selling price bitmap filter, this is not expected!");
		return this.filteredOutRecords;
	}

	@Nonnull
	@Override
	public FilteredPriceRecords getFilteredPriceRecords(@Nonnull QueryExecutionContext context) {
		if (this.filteredPriceRecords == null) {
			// init the records first
			filter(context);
		}
		return this.filteredPriceRecords;
	}

	/**
	 * Filters prefetched entities by selling price or by visible indexed price membership. Matches from
	 * selling-price evaluation also produce price records.
	 *
	 * @param context query execution context holding the prefetched entities
	 * @return bitmap of matching entity identifiers, empty when there are no prefetched entities or matches
	 */
	@Nonnull
	@Override
	public Bitmap filter(@Nonnull QueryExecutionContext context) {
		if (this.memoizedResult == null) {
			final CompositeObjectArray<PriceRecordContract> theFilteredPriceRecords =
				new CompositeObjectArray<>(PriceRecordContract.class);
			final QueryPriceMode queryPriceMode = context.getQueryPriceMode();
			final BaseBitmap result = new BaseBitmap();
			final BaseBitmap filterOutResult = new BaseBitmap();
			int indexedPricePlaces = 0;
			String entityType = null;
			final List<ServerEntityDecorator> entities = context.getPrefetchedEntities();
			if (entities == null) {
				this.memoizedResult = EmptyBitmap.INSTANCE;
			} else {
				for (final EntityDecorator entity : entities) {
					final EntitySchemaContract entitySchema = entity.getSchema();
					// Prefetch groups entity bodies by type, so reuse the indexed precision within each group.
					if (!Objects.equals(entityType, entitySchema.getName())) {
						entityType = entitySchema.getName();
						indexedPricePlaces = entitySchema.getIndexedPricePlaces();
					}
					final int primaryKey = context.translateEntity(entity);
					if (entity.isPriceForSaleContextAvailable()) {
						final PriceContract sellingPrice = entity.getPriceForSale(this.filter).orElse(null);
						if (sellingPrice != null) {
							theFilteredPriceRecords.add(
								toPriceRecord(primaryKey, indexedPricePlaces, queryPriceMode, sellingPrice)
							);
							result.add(primaryKey);
							continue;
						}
					} else if (this.hasMatchingVisiblePrice(entity)) {
						result.add(primaryKey);
						continue;
					}
					filterOutResult.add(primaryKey);
				}
				// memoize valid selling prices for sorting purposes
				this.filteredPriceRecords = new ResolvedFilteredPriceRecords(theFilteredPriceRecords.toArray(), SortingForm.NOT_SORTED);
				this.filteredOutRecords = filterOutResult.isEmpty() ? EmptyFormula.INSTANCE : new ConstantFormula(filterOutResult);
				// return entity ids having selling prices
				this.memoizedResult = result;
			}
		}
		return this.memoizedResult;
	}

	/**
	 * Converts the selected selling price to the record used by price sorting and extra results.
	 *
	 * @param entityPrimaryKey translated entity identifier
	 * @param indexedPricePlaces number of decimal places used by the price index
	 * @param priceQueryMode tax mode used to represent a cumulative price
	 * @param priceContract selected selling price
	 * @return the price record for the matched entity
	 */
	@Nonnull
	private static PriceRecordContract toPriceRecord(
		int entityPrimaryKey,
		int indexedPricePlaces,
		@Nonnull QueryPriceMode priceQueryMode,
		@Nonnull PriceContract priceContract
	) {
		if (priceContract instanceof CumulatedPrice cumulatedPrice) {
			final Map<Integer, PriceContract> innerRecordIds = cumulatedPrice.innerRecordPrices();
			final IntObjectMap<PriceRecordContract> intSetInnerRecordIds =
				new IntObjectHashMap<>(innerRecordIds.size());
			for (final Entry<Integer, PriceContract> entry : innerRecordIds.entrySet()) {
				final PriceContract innerRecordPrice = entry.getValue();
				if (entry.getKey() != null) {
					intSetInnerRecordIds.put(
						entry.getKey(),
						new PriceRecordInnerRecordSpecific(
							-1,
							innerRecordPrice.priceId(),
							entityPrimaryKey,
							Objects.requireNonNull(innerRecordPrice.innerRecordId()),
							NumberUtils.convertExternalNumberToInt(innerRecordPrice.priceWithTax(), indexedPricePlaces),
							NumberUtils.convertExternalNumberToInt(
								innerRecordPrice.priceWithoutTax(), indexedPricePlaces
							)
						)
					);
				}
			}
			return new CumulatedVirtualPriceRecord(
				entityPrimaryKey,
				priceQueryMode == QueryPriceMode.WITH_TAX ?
					NumberUtils.convertExternalNumberToInt(cumulatedPrice.priceWithTax(), indexedPricePlaces) :
					NumberUtils.convertExternalNumberToInt(cumulatedPrice.priceWithoutTax(), indexedPricePlaces),
				priceQueryMode,
				intSetInnerRecordIds
			);
		} else if (priceContract.innerRecordId() == null) {
			return new PriceRecord(
				priceContract instanceof PriceInternalIdContainer priceWithInternalIds ?
					priceWithInternalIds.getInternalPriceId() : -1,
					priceContract.priceId(),
				entityPrimaryKey,
				NumberUtils.convertExternalNumberToInt(priceContract.priceWithTax(), indexedPricePlaces),
				NumberUtils.convertExternalNumberToInt(priceContract.priceWithoutTax(), indexedPricePlaces)
			);
		} else {
			return new PriceRecordInnerRecordSpecific(
				priceContract instanceof PriceInternalIdContainer priceWithInternalIds ?
					priceWithInternalIds.getInternalPriceId() : -1,
				priceContract.priceId(),
				entityPrimaryKey,
				Objects.requireNonNull(priceContract.innerRecordId()),
				NumberUtils.convertExternalNumberToInt(priceContract.priceWithTax(), indexedPricePlaces),
				NumberUtils.convertExternalNumberToInt(priceContract.priceWithoutTax(), indexedPricePlaces)
			);
		}
	}

	/**
	 * Checks for a visible, existing indexed price satisfying the membership criteria and predicate.
	 *
	 * @param entity the prefetched decorator defining which prices are visible
	 * @return whether any price satisfies the filter
	 */
	private boolean hasMatchingVisiblePrice(@Nonnull EntityDecorator entity) {
		for (final PriceContract price : entity.getPrices()) {
			if (!price.exists() || !price.indexed() ||
				(this.priceLists != null && !ArrayUtils.contains(this.priceLists, price.priceList())) ||
				(this.currency != null && !this.currency.equals(price.currency()))) {
				continue;
			}
			if (this.validIn != null) {
				final DateTimeRange validity = price.validity();
				if (validity != null && !validity.isValidFor(this.validIn)) {
					continue;
				}
			}
			if (this.filter.test(price)) {
				return true;
			}
		}
		return false;
	}

}
