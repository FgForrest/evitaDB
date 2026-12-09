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
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleComputationResult;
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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Evaluates the requested price predicate on prefetched entities. The fetch supplies prices for the request's
 * selling context. With a complete context, the filter emits the selected selling price in indexed units. For
 * variants, any representative can satisfy a range while the lowest representative supplies the selling record.
 * When requested, the filter also collects the variant representatives for price histograms. Without a context,
 * an existing, decorator-visible indexed price must satisfy the predicate and any supplied list, currency and
 * validity criteria.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
public class SellingPriceAvailableBitmapFilter implements EntityToBitmapFilter, FilteredPriceRecordAccessor, FilteredOutPriceRecordAccessor {
	/**
	 * Default fetch: prices respecting the request's price filter, without additional price lists.
	 */
	private static final EntityFetch ENTITY_REQUIRE = new EntityFetch(new PriceContent(PriceContentMode.RESPECTING_FILTER));

	/**
	 * The entity fetch to ask for.
	 */
	private final EntityFetch entityFetch;
	/**
	 * Predicate applied to the selling price, its variant representatives, or each visible price when the
	 * decorator has no selling-price context.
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
	 * Whether the filter retains every variant representative for the price histogram.
	 */
	private final boolean collectPerInnerRecordPrices;
	/**
	 * Variant representatives gathered for the histogram by {@link #filter}, or `null` when none were emitted.
	 */
	@Nullable private FilteredPriceRecords perInnerRecordPriceRecords;

	/**
	 * Creates a prefetch price filter with local membership criteria for decorators without a selling-price context
	 * and optional histogram observations. A decorator with a context uses its own selling-price calculation.
	 *
	 * @param additionalPriceLists extra price lists to fetch with the entity
	 * @param priceLists price lists of the constraint, or null for any list
	 * @param currency currency of the constraint, or null for any currency
	 * @param validIn validity moment of the constraint, or null for any validity
	 * @param filter predicate applied to the selling price, its variant representatives or a visible price
	 * @param collectPerInnerRecordPrices whether to retain all variant representatives for the histogram
	 */
	private SellingPriceAvailableBitmapFilter(
		@Nullable String[] additionalPriceLists,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull PriceContractPredicate filter,
		boolean collectPerInnerRecordPrices
	) {
		this.entityFetch = ArrayUtils.isEmpty(additionalPriceLists) ?
			ENTITY_REQUIRE : new EntityFetch(PriceContent.respectingFilter(additionalPriceLists));
		this.priceLists = priceLists;
		this.currency = currency;
		this.validIn = validIn;
		this.filter = filter;
		this.collectPerInnerRecordPrices = collectPerInnerRecordPrices;
	}

	/**
	 * Adds local membership criteria for visible prices when a prefetched decorator lacks a selling-price context.
	 * A decorator with a context uses its own selling-price calculation and the supplied price predicate.
	 *
	 * @param additionalPriceLists extra price lists to fetch
	 * @param priceLists price lists of the constraint, or null for any list
	 * @param currency currency of the constraint, or null for any currency
	 * @param validIn validity moment of the constraint, or null for any validity
	 * @param filter predicate applied to the selling price or a visible matching price
	 */
	public SellingPriceAvailableBitmapFilter(
		@Nullable String[] additionalPriceLists,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull PriceContractPredicate filter
	) {
		this(additionalPriceLists, priceLists, currency, validIn, filter, false);
	}

	/**
	 * Creates a prefetch price filter with optional histogram observations.
	 *
	 * @param additionalPriceLists extra price lists to fetch with the entity
	 * @param filter predicate applied to the selling price or its variant representatives
	 * @param collectPerInnerRecordPrices whether to retain all variant representatives for the histogram
	 */
	public SellingPriceAvailableBitmapFilter(
		@Nullable String[] additionalPriceLists,
		@Nonnull PriceContractPredicate filter,
		boolean collectPerInnerRecordPrices
	) {
		this(additionalPriceLists, null, null, null, filter, collectPerInnerRecordPrices);
	}

	/**
	 * Creates a prefetch price filter that collects no per-inner-record histogram observations.
	 *
	 * @param additionalPriceLists extra price lists to fetch
	 * @param filter predicate applied to the selling price
	 */
	public SellingPriceAvailableBitmapFilter(
		@Nullable String[] additionalPriceLists,
		@Nonnull PriceContractPredicate filter
	) {
		this(additionalPriceLists, filter, false);
	}

	/**
	 * Creates a prefetch filter that accepts every entity with a selling price, without a price range.
	 *
	 * @param additionalPriceLists extra price lists to fetch
	 */
	public SellingPriceAvailableBitmapFilter(@Nullable String... additionalPriceLists) {
		this(additionalPriceLists, PricePredicate.ALL_CONTRACT_FILTER);
	}

	/**
	 * Converts the stored selling price or bundle components to the record used by the index route.
	 *
	 * @param entityPrimaryKey query entity id
	 * @param indexedPricePlaces the schema's price precision
	 * @param queryPriceMode the amount used to sum bundle components
	 * @param selection the indexed selling selection
	 * @return an indexed price record including all components of a bundle
	 */
	@Nonnull
	private static PriceRecordContract toPriceRecord(
		int entityPrimaryKey,
		int indexedPricePlaces,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull PriceForSaleComputationResult selection
	) {
		final Map<Integer, PriceContract> components = selection.sumComponents();
		if (components != null) {
			final IntObjectMap<PriceRecordContract> componentRecords = new IntObjectHashMap<>(components.size());
			int sum = 0;
			for (final PriceContract component : components.values()) {
				final PriceRecordContract record = toStoredPriceRecord(entityPrimaryKey, indexedPricePlaces, component);
				sum += PricePredicate.toIndexedPrice(record, queryPriceMode);
				componentRecords.put(record.innerRecordId(), record);
			}
			return new CumulatedVirtualPriceRecord(entityPrimaryKey, sum, queryPriceMode, componentRecords);
		}
		return toStoredPriceRecord(entityPrimaryKey, indexedPricePlaces, selection.priceForSale());
	}

	/**
	 * Converts a stored price to a record, mapping a missing inner id to the index's key zero.
	 *
	 * @param entityPrimaryKey query entity id
	 * @param indexedPricePlaces the schema's price precision
	 * @param price the stored price
	 * @return a price record in indexed units
	 */
	@Nonnull
	private static PriceRecordContract toStoredPriceRecord(
		int entityPrimaryKey,
		int indexedPricePlaces,
		@Nonnull PriceContract price
	) {
		final int internalId = price instanceof PriceInternalIdContainer stored ? stored.getInternalPriceId() : -1;
		final Integer innerRecordId = price.innerRecordId();
		final int withTax = PricePredicate.toIndexedPrice(price, indexedPricePlaces, QueryPriceMode.WITH_TAX);
		final int withoutTax = PricePredicate.toIndexedPrice(price, indexedPricePlaces, QueryPriceMode.WITHOUT_TAX);
		return innerRecordId == null ?
			new PriceRecord(internalId, price.priceId(), entityPrimaryKey, withTax, withoutTax) :
			new PriceRecordInnerRecordSpecific(
				internalId, price.priceId(), entityPrimaryKey, innerRecordId, withTax, withoutTax
			);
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
	 * Tells whether the filter was configured to collect variant representatives for the histogram.
	 *
	 * @return `true` when it collects them, regardless of whether any were emitted
	 */
	public boolean collectsPerInnerRecordHistogramPrices() {
		return this.collectPerInnerRecordPrices;
	}

	/**
	 * @return whether the completed filter emitted observations for any variants
	 */
	@Override
	public boolean exposesPerInnerRecordHistogramRecords() {
		return this.perInnerRecordPriceRecords != null;
	}

	/**
	 * Runs the filter if needed and returns the variant representatives collected for the histogram.
	 *
	 * @param context execution context supplying the prefetched entities
	 * @return variant observations, or empty records when none were emitted
	 */
	@Nonnull
	@Override
	public FilteredPriceRecords getFilteredPriceRecordsForHistogram(@Nonnull QueryExecutionContext context) {
		filter(context);
		return this.perInnerRecordPriceRecords == null ?
			ResolvedFilteredPriceRecords.EMPTY : this.perInnerRecordPriceRecords;
	}

	/**
	 * Evaluates the predicate once on every prefetched entity and memoizes the outcome, including the selling
	 * records and the filtered-out entities. The predicate controls whether a record is emitted. Every filter
	 * selects that record through the same request-wide context on the decorator.
	 *
	 * @param context execution context supplying the prefetched entities and query price mode
	 * @return query entity keys whose selling price, or without a selling-price context a visible price, satisfies
	 *         the filter
	 */
	@Nonnull
	@Override
	public Bitmap filter(@Nonnull QueryExecutionContext context) {
		if (this.memoizedResult != null) {
			return this.memoizedResult;
		}
		final List<ServerEntityDecorator> entities = context.getPrefetchedEntities();
		if (entities == null) {
			this.memoizedResult = EmptyBitmap.INSTANCE;
			return this.memoizedResult;
		}
		final CompositeObjectArray<PriceRecordContract> theFilteredPriceRecords =
			new CompositeObjectArray<>(PriceRecordContract.class);
		final QueryPriceMode queryPriceMode = context.getQueryPriceMode();
		final BaseBitmap result = new BaseBitmap();
		final BaseBitmap filterOutResult = new BaseBitmap();
		final boolean matchLowestPrice =
			this.collectPerInnerRecordPrices || this.filter != PricePredicate.ALL_CONTRACT_FILTER;
		LowestPriceMatcher lowestPriceMatcher = null;
		int indexedPricePlaces = 0;
		String entityType = null;
		for (final ServerEntityDecorator entity : entities) {
			// Entities of one type are usually adjacent, so the schema precision is re-read only on a type change.
			final EntitySchemaContract entitySchema = entity.getSchema();
			if (!Objects.equals(entityType, entitySchema.getName())) {
				entityType = entitySchema.getName();
				indexedPricePlaces = entitySchema.getIndexedPricePlaces();
			}
			final int primaryKey = context.translateEntity(entity);
			if (entity.isPriceForSaleContextAvailable()) {
				final PriceForSaleComputationResult selection;
				final boolean matches;
				if (matchLowestPrice
					&& entity.getPriceInnerRecordHandling() == PriceInnerRecordHandling.LOWEST_PRICE) {
					if (lowestPriceMatcher == null) {
						lowestPriceMatcher = new LowestPriceMatcher(this.filter, this.collectPerInnerRecordPrices);
					}
					lowestPriceMatcher.startEntity(primaryKey, indexedPricePlaces);
					selection = entity.getIndexedPriceForSale(lowestPriceMatcher).orElse(null);
					matches = lowestPriceMatcher.matches;
				} else {
					selection = entity.getIndexedPriceForSale(null).orElse(null);
					if (selection == null) {
						matches = false;
					} else {
						// a SUM bundle is selected as its components, any other entity as one stored price
						final Map<Integer, PriceContract> components = selection.sumComponents();
						matches = components == null ?
							this.filter.test(selection.priceForSale()) : this.filter.testSum(components.values());
					}
				}
				if (matches && selection != null) {
					final PriceRecordContract record =
						toPriceRecord(primaryKey, indexedPricePlaces, queryPriceMode, selection);
					theFilteredPriceRecords.add(record);
					entity.setPrefetchedSellingPriceRecord(record);
					result.add(primaryKey);
				} else {
					filterOutResult.add(primaryKey);
				}
			} else if (this.hasMatchingVisiblePrice(entity)) {
				result.add(primaryKey);
			} else {
				filterOutResult.add(primaryKey);
			}
		}

		this.filteredPriceRecords =
			new ResolvedFilteredPriceRecords(theFilteredPriceRecords.toArray(), SortingForm.NOT_SORTED);
		if (lowestPriceMatcher != null && lowestPriceMatcher.histogramRecords != null
			&& !lowestPriceMatcher.histogramRecords.isEmpty()) {
			this.perInnerRecordPriceRecords =
				new ResolvedFilteredPriceRecords(lowestPriceMatcher.histogramRecords.toArray(), SortingForm.NOT_SORTED);
		}
		this.filteredOutRecords =
			filterOutResult.isEmpty() ? EmptyFormula.INSTANCE : new ConstantFormula(filterOutResult);
		this.memoizedResult = result;
		return result;
	}

	/**
	 * Checks for a visible, existing indexed price satisfying the membership criteria and predicate.
	 *
	 * @param entity the prefetched decorator defining which prices are visible
	 * @return whether any price satisfies the filter
	 */
	private boolean hasMatchingVisiblePrice(@Nonnull ServerEntityDecorator entity) {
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

	/**
	 * Observes the index-equivalent representatives. Any representative can match the range, and all
	 * remain eligible for the selling price and the histogram.
	 */
	private static final class LowestPriceMatcher implements Consumer<PriceContract> {
		/**
		 * Predicate tested on each representative.
		 */
		private final PriceContractPredicate filter;
		/**
		 * Indexed records of all observed representatives, or `null` when the histogram is not collected.
		 */
		@Nullable private final CompositeObjectArray<PriceRecordContract> histogramRecords;
		/**
		 * Query entity id of the entity being observed.
		 */
		private int entityPrimaryKey;
		/**
		 * Price precision of the observed entity's schema.
		 */
		private int indexedPricePlaces;
		/**
		 * Whether any representative of the current entity satisfied the predicate.
		 */
		private boolean matches;

		/**
		 * Creates a matcher; each entity is observed after {@link #startEntity}.
		 *
		 * @param filter the query price predicate
		 * @param collectHistogram whether this filter contributes per-inner-record histogram prices
		 */
		private LowestPriceMatcher(@Nonnull PriceContractPredicate filter, boolean collectHistogram) {
			this.filter = filter;
			this.histogramRecords = collectHistogram ? new CompositeObjectArray<>(PriceRecordContract.class) : null;
		}

		/**
		 * Starts observing representatives of another prefetched entity.
		 *
		 * @param entityPrimaryKey query entity id
		 * @param indexedPricePlaces the schema's price precision
		 */
		private void startEntity(int entityPrimaryKey, int indexedPricePlaces) {
			this.entityPrimaryKey = entityPrimaryKey;
			this.indexedPricePlaces = indexedPricePlaces;
			this.matches = false;
		}

		/**
		 * Tests the representative against the predicate and, when collecting, keeps it for the histogram. The choice
		 * of the selling price is not restricted.
		 *
		 * @param representative price selected for the current variant
		 */
		@Override
		public void accept(@Nonnull PriceContract representative) {
			this.matches = this.matches || this.filter.test(representative);
			if (this.histogramRecords != null) {
				this.histogramRecords.add(
					toStoredPriceRecord(this.entityPrimaryKey, this.indexedPricePlaces, representative)
				);
			}
		}
	}
}
