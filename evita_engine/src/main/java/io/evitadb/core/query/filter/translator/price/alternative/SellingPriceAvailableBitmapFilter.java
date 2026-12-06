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
import io.evitadb.api.requestResponse.data.PricesContract;
import io.evitadb.api.requestResponse.data.structure.CumulatedPrice;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.core.query.QueryExecutionContext;
import io.evitadb.core.query.algebra.identity.IdentityExempt;
import io.evitadb.core.query.algebra.identity.IdentityRecord;
import io.evitadb.core.query.algebra.identity.IdentityToken;
import io.evitadb.core.query.algebra.identity.KeyAccumulator;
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
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.index.bitmap.BaseBitmap;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.bitmap.EmptyBitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordContract;
import io.evitadb.index.price.model.priceRecord.PriceRecordInnerRecordSpecific;
import io.evitadb.spi.store.catalog.shared.model.PriceInternalIdContainer;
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
 * Filters prefetched entities using their selling price or by checking visible indexed prices against local
 * criteria. Selling-price matches also provide price records for downstream consumers.
 *
 * The request's price-for-sale context is read only when {@link #identity()} is first requested; a request that
 * cannot expose a single request-wide context gives the filter an opaque key.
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

	/**
	 * Builds an alternative that uses the request's selling-price context when available, or checks for a
	 * visible indexed price otherwise.
	 *
	 * @param request request supplying ordered price lists, currency, validity and price mode
	 * @param filter predicate the selling price or a visible indexed price must satisfy
	 * @return the prefetched price filter
	 */
	@Nonnull
	public static SellingPriceAvailableBitmapFilter forRequest(
		@Nonnull EvitaRequest request,
		@Nonnull PriceContractPredicate filter
	) {
		return new SellingPriceAvailableBitmapFilter(request, filter, false, null, null, null);
	}

	/**
	 * Builds a filter that evaluates prices using the local conjunction's criteria. When both `priceLists` and
	 * `currency` are supplied and the prefetched entity carries a price-for-sale context, the selling price is
	 * computed from these lists, the currency and `validIn`, and must satisfy `filter`. Otherwise the entity matches
	 * when any visible, existing indexed price meets the supplied criteria and satisfies `filter`.
	 *
	 * @param request request determining the visible prices and tax mode
	 * @param priceLists local price lists in priority order, or null for any list
	 * @param currency local currency, or null for any currency
	 * @param validIn local validity moment, or null for any validity
	 * @param filter predicate applied to the calculated selling price or to matching visible indexed prices
	 * @return the prefetched price filter using the local criteria
	 */
	@Nonnull
	public static SellingPriceAvailableBitmapFilter forLocalCriteria(
		@Nonnull EvitaRequest request,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn,
		@Nonnull PriceContractPredicate filter
	) {
		return new SellingPriceAvailableBitmapFilter(request, filter, true, priceLists, currency, validIn);
	}

	/**
	 * Captures the local criteria and derives the fetch requirements.
	 *
	 * @param request request determining the visible prices and tax mode
	 * @param filter predicate applied in either price evaluation mode
	 * @param localCriteria whether the local criteria drive price evaluation
	 * @param priceLists local price lists in priority order, or null for any list
	 * @param currency local currency, or null for any currency
	 * @param validIn local validity moment, or null for any validity
	 */
	private SellingPriceAvailableBitmapFilter(
		@Nonnull EvitaRequest request,
		@Nonnull PriceContractPredicate filter,
		boolean localCriteria,
		@Nullable String[] priceLists,
		@Nullable Currency currency,
		@Nullable OffsetDateTime validIn
	) {
		this.request = request;
		this.filter = filter;
		this.localCriteria = localCriteria;
		this.constraintPriceLists = priceLists == null ? null : List.of(priceLists);
		this.constraintCurrency = currency;
		this.constraintValidIn = validIn;
		final String[] additionalLists = request.getFetchesAdditionalPriceLists();
		this.additionalPriceLists = List.of(additionalLists);
		this.entityFetch = this.additionalPriceLists.isEmpty() ?
			ENTITY_REQUIRE : new EntityFetch(PriceContent.respectingFilter(additionalLists));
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
			int indexedPricePlaces = 0;
			String entityType = null;
			final List<ServerEntityDecorator> entities = context.getPrefetchedEntities();
			final List<String> localLists = this.constraintPriceLists;
			final Currency localCurrency = this.constraintCurrency;
			final String[] localPriority = localLists == null ? null : localLists.toArray(String[]::new);
			if (entities == null) {
				this.filteredPriceRecords = ResolvedFilteredPriceRecords.EMPTY;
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
					if (entity.isPriceForSaleContextAvailable() &&
						(!this.localCriteria || (localPriority != null && localCurrency != null))) {
						final PriceContract sellingPrice = this.localCriteria ?
							PricesContract.computePriceForSale(
								entity.getPrices(), entity.getPriceInnerRecordHandling(), localCurrency,
								this.constraintValidIn, localPriority, this.filter, queryPriceMode
							).orElse(null) :
							entity.getPriceForSale(this.filter).orElse(null);
						if (sellingPrice != null) {
							theFilteredPriceRecords.add(
								toPriceRecord(primaryKey, indexedPricePlaces, queryPriceMode, sellingPrice)
							);
							result.add(primaryKey);
						}
					} else if (hasMatchingVisiblePrice(entity)) {
						result.add(primaryKey);
					}
				}
				// memoize valid selling prices for sorting purposes
				this.filteredPriceRecords =
					new ResolvedFilteredPriceRecords(theFilteredPriceRecords.toArray(), SortingForm.NOT_SORTED);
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
	 * Returns the inputs the filter reads: the additional fetched price lists, the selling-price predicate and the
	 * request's visibility and price-for-sale context, and the local criteria.
	 * Ambiguous requests produce an opaque key.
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
	 * Captures detached pricing inputs, using an opaque context when request-wide pricing is ambiguous.
	 *
	 * @return a fresh detached identity, with an opaque context marker if no unambiguous request pricing is available
	 */
	@Nonnull
	private Identity captureIdentity() {
		final PricePredicate.Identity filterIdentity = this.filter.identity();
		try {
			return new Identity(
				this.additionalPriceLists, filterIdentity, List.of(this.request.getRequiresPriceLists()),
				this.request.getRequiresCurrency(), this.request.getRequiresPriceValidIn(),
				this.request.getQueryPriceMode(), this.localCriteria, this.constraintPriceLists,
				this.constraintCurrency, this.constraintValidIn, null
			);
		} catch (EvitaInvalidUsageException ignored) {
			// Scoped pricing constraints need not define a single request-wide price context.
			return new Identity(
				this.additionalPriceLists, filterIdentity, List.of(), null, null, null, this.localCriteria,
				this.constraintPriceLists, this.constraintCurrency, this.constraintValidIn, IdentityToken.OPAQUE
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
	 * @param priceContext opaque marker of a context that was not captured, null when it was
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
