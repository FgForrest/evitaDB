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
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceForSaleContextWithCachedResult;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleComputationResult;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
import io.evitadb.core.query.algebra.prefetch.EntityToBitmapFilter;
import io.evitadb.core.query.algebra.price.FilteredOutPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.FilteredPriceRecordAccessor;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords.SortingForm;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.FilteredPriceRecords;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.ResolvedFilteredPriceRecords;
import io.evitadb.core.query.algebra.price.predicate.PriceAmountPredicate;
import io.evitadb.core.query.algebra.price.predicate.PriceContractPredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.array.CompositeObjectArray;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.index.price.model.priceRecord.PriceRecordInnerRecordSpecific;
import io.evitadb.spi.store.catalog.shared.model.PriceInternalIdContainer;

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
public class SellingPriceAvailableBitmapFilter
	implements EntityToBitmapFilter, FilteredPriceRecordAccessor, FilteredOutPriceRecordAccessor {
	/** Identifier of the selling-price alternative. */
	private static final long CLASS_ID = -8990446315162675198L;
	private static final EntityFetch ENTITY_REQUIRE =
		new EntityFetch(new PriceContent(PriceContentMode.RESPECTING_FILTER));

	/** Ordered additional fetched price lists. */
	private final List<String> additionalPriceLists;
	/** Request defining which prefetched prices are visible. */
	@IdentityExempt(IdentityExempt.Reason.DECOMPOSED)
	private final EvitaRequest request;
	/** Whether the local criteria replace the request's price-for-sale context in price evaluation. */
	private final boolean localCriteria;
	/** Ordered local price lists, or null when membership is unrestricted by list. */
	@Nullable private final List<String> constraintPriceLists;
	/** Local currency, or null when membership is unrestricted by currency. */
	@Nullable private final Currency constraintCurrency;
	/** Local validity moment, or null when membership is unrestricted by validity. */
	@Nullable private final OffsetDateTime constraintValidIn;
	/** Predicate applied to the selling price or to each matching visible price. */
	private final PriceContractPredicate filter;
	/** Collection precision, or null when the prefetched entities may have different schemas. */
	@Nullable private final Integer indexedPricePlaces;
	/** Whether to collect the variant representatives for the price histogram. */
	private final boolean collectPerInnerRecordPrices;
	/** Price content required by the alternative. */
	@IdentityExempt(IdentityExempt.Reason.DERIVED)
	private final EntityFetch entityFetch;
	/** Memoized detached identity. */
	@IdentityExempt(IdentityExempt.Reason.STATE)
	@Nullable private Identity memoizedIdentity;
	/** Memoized price records for entities matched by selling-price evaluation. */
	@IdentityExempt(IdentityExempt.Reason.STATE)
	@Nullable private FilteredPriceRecords filteredPriceRecords;
	/** Memoized matching entities. */
	@IdentityExempt(IdentityExempt.Reason.STATE)
	@Nullable private Bitmap memoizedResult;
	/** Variant representatives emitted for histograms, or null when none were emitted. */
	@IdentityExempt(IdentityExempt.Reason.STATE)
	@Nullable private FilteredPriceRecords perInnerRecordPriceRecords;

	/**
	 * Builds an alternative that uses the request's selling-price context when available, or checks for a
	 * visible indexed price otherwise.
	 *
	 * @param request request supplying ordered price lists, currency, validity and price mode
	 * @param indexedPricePlaces the collection precision used to emit indexed price records
	 * @param collectPerInnerRecordPrices whether to retain variant representatives for histograms
	 * @param filter predicate the selling price or a visible indexed price must satisfy
	 * @return the prefetched price filter
	 */
	@Nonnull
	public static SellingPriceAvailableBitmapFilter forRequest(
		@Nonnull EvitaRequest request,
		int indexedPricePlaces,
		@Nonnull PriceContractPredicate filter,
		boolean collectPerInnerRecordPrices
	) {
		return new SellingPriceAvailableBitmapFilter(
			request, indexedPricePlaces, filter, collectPerInnerRecordPrices, false, null, null, null
		);
	}

	/**
	 * Builds a filter that evaluates prices using the local conjunction's criteria. When both `priceLists` and
	 * `currency` are supplied and the prefetched entity carries a price-for-sale context, the selling price is
	 * computed from these lists, the currency and `validIn`, and must satisfy `filter`. Otherwise the entity matches
	 * when any visible, existing indexed price meets the supplied criteria and satisfies `filter`.
	 *
	 * @param request request determining the visible prices and tax mode
	 * @param indexedPricePlaces collection precision, or null when it varies by entity type
	 * @param priceLists local price lists in priority order, or null for any list
	 * @param currency local currency, or null for any currency
	 * @param validIn local validity moment, or null for any validity
	 * @param filter predicate applied to the calculated selling price or to matching visible indexed prices
	 * @return the prefetched price filter using the local criteria
	 */
	@Nonnull
	public static SellingPriceAvailableBitmapFilter forLocalCriteria(
		@Nonnull EvitaRequest request,
		@Nullable Integer indexedPricePlaces,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull PriceContractPredicate filter
	) {
		return new SellingPriceAvailableBitmapFilter(
			request, indexedPricePlaces, filter, false, true, priceLists, currency, validIn
		);
	}

	/**
	 * Captures the local criteria and derives the fetch requirements.
	 *
	 * @param request request determining the visible prices and tax mode
	 * @param indexedPricePlaces collection precision, or null when it varies by entity type
	 * @param filter predicate applied in either price evaluation mode
	 * @param collectPerInnerRecordPrices whether to collect variant representatives for histograms
	 * @param localCriteria whether the local criteria drive price evaluation
	 * @param priceLists local price lists in priority order, or null for any list
	 * @param currency local currency, or null for any currency
	 * @param validIn local validity moment, or null for any validity
	 */
	private SellingPriceAvailableBitmapFilter(
		@Nonnull EvitaRequest request,
		@Nullable Integer indexedPricePlaces,
		@Nonnull PriceContractPredicate filter,
		boolean collectPerInnerRecordPrices,
		boolean localCriteria,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn
	) {
		this.request = request;
		this.filter = filter;
		this.indexedPricePlaces = indexedPricePlaces;
		this.collectPerInnerRecordPrices = collectPerInnerRecordPrices;
		this.localCriteria = localCriteria;
		this.constraintPriceLists = priceLists == null ? null : List.of(priceLists);
		this.constraintCurrency = currency;
		this.constraintValidIn = validIn;
		final String[] additionalLists = request.getFetchesAdditionalPriceLists();
		this.additionalPriceLists = List.of(additionalLists);
		this.entityFetch = this.additionalPriceLists.isEmpty() ?
			ENTITY_REQUIRE : new EntityFetch(PriceContent.respectingFilter(additionalLists));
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
	 * records and any per-variant observations. Only selections made in the decorator's request-wide context
	 * are published to the decorator for reuse by the sorters.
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
			this.filteredPriceRecords = ResolvedFilteredPriceRecords.EMPTY;
			this.memoizedResult = EmptyBitmap.INSTANCE;
			return this.memoizedResult;
		}
		final CompositeObjectArray<PriceRecordContract> theFilteredPriceRecords =
			new CompositeObjectArray<>(PriceRecordContract.class);
		final QueryPriceMode queryPriceMode = context.getQueryPriceMode();
		final BaseBitmap result = new BaseBitmap();
		final String[] localPriority = this.constraintPriceLists == null ? null :
			this.constraintPriceLists.toArray(String[]::new);
		final boolean localSellingContext = localPriority != null && this.constraintCurrency != null;
		final boolean matchLowestPrice =
			this.collectPerInnerRecordPrices || this.filter != PricePredicate.ALL_CONTRACT_FILTER;
		LowestPriceMatcher lowestPriceMatcher = null;
		int indexedPricePlaces = this.indexedPricePlaces == null ? 0 : this.indexedPricePlaces;
		String entityType = null;
		for (final ServerEntityDecorator entity : entities) {
			// Entities of one type are usually adjacent, so the schema precision is re-read only on a type change.
			final EntitySchemaContract entitySchema = entity.getSchema();
			if (this.indexedPricePlaces == null && !Objects.equals(entityType, entitySchema.getName())) {
				entityType = entitySchema.getName();
				indexedPricePlaces = entitySchema.getIndexedPricePlaces();
			}
			final int primaryKey = context.translateEntity(entity);
			if (entity.isPriceForSaleContextAvailable() && (!this.localCriteria || localSellingContext)) {
				final PriceForSaleContextWithCachedResult localContext = this.localCriteria ?
					new PriceForSaleContextWithCachedResult(
						localPriority, this.constraintCurrency, this.constraintValidIn, null, queryPriceMode
					) : null;
				final PriceForSaleComputationResult selection;
				final boolean matches;
				if (matchLowestPrice
					&& entity.getPriceInnerRecordHandling() == PriceInnerRecordHandling.LOWEST_PRICE) {
					if (lowestPriceMatcher == null) {
						lowestPriceMatcher = new LowestPriceMatcher(this.filter, this.collectPerInnerRecordPrices);
					}
					lowestPriceMatcher.startEntity(primaryKey, indexedPricePlaces);
					selection = selectIndexedPrice(entity, localContext, indexedPricePlaces, lowestPriceMatcher);
					matches = lowestPriceMatcher.matches;
				} else {
					selection = selectIndexedPrice(entity, localContext, indexedPricePlaces, null);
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
					if (!this.localCriteria) {
						entity.setPrefetchedSellingPriceRecord(record);
					}
					result.add(primaryKey);
				}
			} else if (this.hasMatchingVisiblePrice(entity)) {
				result.add(primaryKey);
			}
		}

		this.filteredPriceRecords =
			new ResolvedFilteredPriceRecords(theFilteredPriceRecords.toArray(), SortingForm.NOT_SORTED);
		if (lowestPriceMatcher != null && lowestPriceMatcher.histogramRecords != null
			&& !lowestPriceMatcher.histogramRecords.isEmpty()) {
			this.perInnerRecordPriceRecords =
				new ResolvedFilteredPriceRecords(lowestPriceMatcher.histogramRecords.toArray(), SortingForm.NOT_SORTED);
		}
		this.memoizedResult = result;
		return result;
	}

	/**
	 * Selects the indexed selling price for the request or for a complete local conjunction.
	 *
	 * @param entity prefetched entity supplying visible prices
	 * @param localContext local price-for-sale context, or null to use the decorator's context
	 * @param indexedPricePlaces the precision for local selection
	 * @param observer optional observer of variant representatives
	 * @return the selected price or bundle components, or null when no selling price qualifies
	 */
	@Nullable
	private static PriceForSaleComputationResult selectIndexedPrice(
		@Nonnull ServerEntityDecorator entity,
		@Nullable PriceForSaleContextWithCachedResult localContext,
		int indexedPricePlaces,
		@Nullable Consumer<PriceContract> observer
	) {
		return (localContext == null ? entity.getIndexedPriceForSale(observer) :
			localContext.computeIndexedPriceForSale(
				entity.getPrices(), entity.getPriceInnerRecordHandling(), indexedPricePlaces, observer
			)).orElse(null);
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
				(this.constraintPriceLists != null && !this.constraintPriceLists.contains(price.priceList())) ||
				(this.constraintCurrency != null && !this.constraintCurrency.equals(price.currency()))) {
				continue;
			}
			if (this.constraintValidIn != null) {
				final DateTimeRange validity = price.validity();
				if (validity != null && !validity.isValidFor(this.constraintValidIn)) {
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

	/**
	 * Returns the inputs the filter reads: the additional fetched price lists, the selling-price predicate and the
	 * request's visibility and price-for-sale context, and the local criteria.
	 * Ambiguous requests and catalog-wide filters with per-entity precision produce opaque keys.
	 *
	 * @return the detached, memoized price filter identity
	 */
	@Nonnull
	@Override
	public IdentityRecord identity() {
		if (this.memoizedIdentity == null) {
			this.memoizedIdentity = captureIdentity();
		}
		return this.memoizedIdentity;
	}

	/**
	 * Captures detached pricing inputs, using an opaque context if request pricing or precision is unresolved.
	 *
	 * @return detached identity with an opaque marker when request pricing or collection precision is unresolved
	 */
	@Nonnull
	private Identity captureIdentity() {
		final PricePredicate.Identity filterIdentity = this.filter.identity();
		final int precision = this.indexedPricePlaces == null ? 0 : this.indexedPricePlaces;
		try {
			return new Identity(
				this.additionalPriceLists, filterIdentity, List.of(this.request.getRequiresPriceLists()),
				this.request.getRequiresCurrency(), this.request.getRequiresPriceValidIn(),
				this.request.getQueryPriceMode(), this.localCriteria, this.constraintPriceLists,
				this.constraintCurrency, this.constraintValidIn, precision,
				this.collectPerInnerRecordPrices,
				this.indexedPricePlaces == null ? IdentityToken.OPAQUE : null
			);
		} catch (EvitaInvalidUsageException ignored) {
			// Scoped pricing constraints need not define a single request-wide price context.
			return new Identity(
				this.additionalPriceLists, filterIdentity, List.of(), null, null, null, this.localCriteria,
				this.constraintPriceLists, this.constraintCurrency, this.constraintValidIn, precision,
				this.collectPerInnerRecordPrices, IdentityToken.OPAQUE
			);
		}
	}

	/**
	 * Detached computation inputs.
	 *
	 * @param additionalPriceLists ordered additional fetched price lists, empty when absent
	 * @param filter detached selling-price predicate
	 * @param priceLists price lists of the price-for-sale context in priority order, empty when absent
	 * @param currency currency of the price-for-sale context, absent when the request names none
	 * @param validIn moment the selling prices must be valid in, absent when the request names none
	 * @param queryPriceMode price mode deciding which total a cumulated selling price carries, absent when the context
	 *                       was not captured
	 * @param localCriteria whether the local criteria drive price evaluation
	 * @param constraintPriceLists ordered local list criteria, or null for any list
	 * @param constraintCurrency local currency criterion, or null for any currency
	 * @param constraintValidIn local validity criterion, or null for any validity
	 * @param indexedPricePlaces collection precision, or zero when precision is marked opaque
	 * @param collectPerInnerRecordPrices whether variant representatives are retained for histograms
	 * @param priceContext opaque marker when request pricing or collection precision cannot be captured
	 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
	 */
	public record Identity(
		@Nonnull List<String> additionalPriceLists,
		@Nonnull PricePredicate.Identity filter,
		@Nonnull List<String> priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nullable QueryPriceMode queryPriceMode,
		boolean localCriteria,
		@Nullable List<String> constraintPriceLists,
		@Nullable Currency constraintCurrency,
		@Nullable OffsetDateTime constraintValidIn,
		int indexedPricePlaces,
		boolean collectPerInnerRecordPrices,
		@Nullable IdentityToken priceContext
	) implements IdentityRecord {
		/** Copies the price lists so every identity remains detached and immutable. */
		public Identity {
			additionalPriceLists = List.copyOf(additionalPriceLists);
			priceLists = List.copyOf(priceLists);
			constraintPriceLists = constraintPriceLists == null ? null : List.copyOf(constraintPriceLists);
		}

		/**
		 * Returns the declaring holder identifier.
		 *
		 * @return the identifier of the price filter
		 */
		@Override
		public long classId() {
			return CLASS_ID;
		}

		/**
		 * Includes every component in declaration order.
		 *
		 * @param accumulator recipient of the detached identity values
		 */
		@Override
		public void describeTo(@Nonnull KeyAccumulator accumulator) {
			accumulator.addStrings(this.additionalPriceLists);
			accumulator.add(this.filter);
			accumulator.addStrings(this.priceLists);
			accumulator.add(this.currency);
			accumulator.add(this.validIn);
			accumulator.add(this.queryPriceMode);
			accumulator.add(this.localCriteria);
			accumulator.addStrings(this.constraintPriceLists);
			accumulator.add(this.constraintCurrency);
			accumulator.add(this.constraintValidIn);
			accumulator.add(this.indexedPricePlaces);
			accumulator.add(this.collectPerInnerRecordPrices);
			accumulator.add(this.priceContext);
		}
	}

	/**
	 * Returns the declaring alternative identifier.
	 *
	 * @return the identifier of the price filter
	 */
	@Override
	public long getClassId() {
		return CLASS_ID;
	}

}
