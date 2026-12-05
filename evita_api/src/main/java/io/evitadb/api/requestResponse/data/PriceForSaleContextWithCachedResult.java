/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2025-2026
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

package io.evitadb.api.requestResponse.data;


import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleComputationResult;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleContext;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleWithAccompanyingPrices;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Currency;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static java.util.Optional.ofNullable;

/**
 * Request-scoped cache for an entity's selling price, range and accompanying prices. These lookups share
 * the inner-record computation when they use the same indexed precision. That computation and the assembled
 * selling price with its accompanying prices each occupy a single slot.
 *
 * A caller-supplied selling-price seed is retained separately. It supplies selling and accompanying prices at
 * the originating precision, or at every precision if the caller supplied it without one. The deprecated
 * selling-price methods always accept the seed. Range lookups compute their bounds from the stored prices.
 *
 * The cached computation uses the context's currency, validity and price lists. Lookups that apply a custom
 * selling-price predicate compute directly from the stored prices.
 */
public class PriceForSaleContextWithCachedResult implements PriceForSaleContext {
	/**
	 * Identifies a seed whose originating precision was not supplied by the caller.
	 */
	private static final int UNKNOWN_SEED_PRECISION = Integer.MIN_VALUE;

	/**
	 * A populated cache slot, including a computed absence of a selling price.
	 *
	 * @param value computed or seeded value
	 * @param indexedPricePlaces precision of the cached value
	 * @param <T> type of the cached value
	 */
	private record ComputedHolder<T>(@Nullable T value, int indexedPricePlaces) {

		/**
		 * @param requestedPrecision precision requested by the caller
		 * @return whether the stored precision matches or the value was seeded without a precision
		 */
		private boolean appliesAt(int requestedPrecision) {
			return this.indexedPricePlaces == requestedPrecision || this.indexedPricePlaces == UNKNOWN_SEED_PRECISION;
		}
	}

	/**
	 * List of price lists sorted by priority.
	 */
	@Nullable private final String[] priceListPriority;
	/**
	 * Currency used for price for sale calculation.
	 */
	@Nullable private final Currency currency;
	/**
	 * Moment used for price for sale calculation.
	 */
	@Nullable private final OffsetDateTime atTheMoment;
	/**
	 * List of accompanying prices that should be computed together with price for sale.
	 */
	@Nullable private final AccompanyingPrice[] accompanyingPrices;
	/**
	 * Price mode whose amounts decide which inner record sells the entity and which prices bound its range.
	 */
	@Nonnull private final QueryPriceMode queryPriceMode;
	/**
	 * Rich computation cache populated lazily when the requested precision differs from its single entry.
	 * Drives {@link #computePriceForSale}, {@link #computeRange}, and
	 * {@link #computeRangeWithAccompanyingPrices}. Declared `volatile` so the field reference is safely
	 * published to concurrent readers — multiple GraphQL / REST data fetchers may evaluate fields on the same
	 * {@link io.evitadb.api.requestResponse.data.structure.EntityDecorator} in parallel.
	 */
	private volatile ComputedHolder<PriceForSaleComputationResult> cachedComputation;
	/**
	 * Cache for the assembled {@link PriceForSaleWithAccompanyingPrices} returned by {@link #compute}. Declared
	 * `volatile` for the same safe-publication reason as {@link #cachedComputation}.
	 */
	private volatile ComputedHolder<PriceForSaleWithAccompanyingPrices> cachedResult;
	/**
	 * Selling price and accompanying prices supplied by the caller, retained across computations.
	 */
	@Nullable private final ComputedHolder<PriceForSaleWithAccompanyingPrices> seededResult;
	/**
	 * Lazily computed `priceList -> priority` lookup derived from {@link #priceListPriority}. The map is a pure
	 * function of the priority array, so building it once per cache instance avoids the otherwise-repeated
	 * {@link PricesContract#getPriceListPriorityIndex} allocation inside the engine's hot path. Declared
	 * `volatile` for safe publication to concurrent readers.
	 */
	@Nullable private volatile Map<String, Integer> cachedPriorityIndex;

	/**
	 * Creates a context that computes in {@link QueryPriceMode#WITH_TAX}.
	 *
	 * @param priceListPriority  price lists in the order of their priority
	 * @param currency           currency of the price for sale
	 * @param atTheMoment        moment the prices must be valid at, `null` ignores the validity
	 * @param accompanyingPrices accompanying prices computed together with the price for sale
	 * @deprecated a context computes in the price mode of the query it serves, so evitaDB itself never calls this
	 * constructor; it is retained only because it shipped in `2026.2`. Use
	 * {@link #PriceForSaleContextWithCachedResult(String[], Currency, OffsetDateTime, AccompanyingPrice[],
	 * QueryPriceMode)} and pass the price mode explicitly.
	 */
	@Deprecated(since = "2026.3")
	public PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices
	) {
		this(priceListPriority, currency, atTheMoment, accompanyingPrices, QueryPriceMode.WITH_TAX);
	}

	/**
	 * Creates a context that computes in the passed price mode.
	 *
	 * @param priceListPriority  price lists in the order of their priority
	 * @param currency           currency of the price for sale
	 * @param atTheMoment        moment the prices must be valid at, `null` ignores the validity
	 * @param accompanyingPrices accompanying prices computed together with the price for sale
	 * @param queryPriceMode     price mode whose amounts decide the price for sale and the range bounds
	 */
	public PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		this(priceListPriority, currency, atTheMoment, accompanyingPrices, null, queryPriceMode);
	}

	/**
	 * @param priceListPriority price lists in priority order
	 * @param currency currency of the selling price
	 * @param atTheMoment moment the prices must be valid at
	 * @param accompanyingPrices accompanying prices to compute with the selling price
	 * @param seededResult optional seed with its originating precision
	 * @param queryPriceMode price mode used for selling-price and range selection
	 */
	private PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices,
		@Nullable ComputedHolder<PriceForSaleWithAccompanyingPrices> seededResult,
		@Nonnull QueryPriceMode queryPriceMode
	) {
		this.priceListPriority = priceListPriority;
		this.currency = currency;
		this.atTheMoment = atTheMoment;
		this.accompanyingPrices = accompanyingPrices;
		this.queryPriceMode = queryPriceMode;
		this.seededResult = seededResult;
	}

	/**
	 * Creates a context in {@link QueryPriceMode#WITH_TAX} pre-seeded with the price for sale computed elsewhere.
	 *
	 * @param priceListPriority                  price lists in the order of their priority
	 * @param currency                           currency of the price for sale
	 * @param atTheMoment                        moment the prices must be valid at, `null` ignores the validity
	 * @param accompanyingPrices                 accompanying prices computed together with the price for sale
	 * @param priceForSaleWithAccompanyingPrices the already computed price for sale with its accompanying prices
	 * @deprecated a context computes in the price mode of the query it serves, so evitaDB itself never calls this
	 * constructor; it is retained only because it shipped in `2026.2`. Use
	 * {@link #PriceForSaleContextWithCachedResult(String[], Currency, OffsetDateTime, AccompanyingPrice[],
	 * QueryPriceMode, PriceForSaleWithAccompanyingPrices, int)} with the price mode and indexed precision.
	 */
	@Deprecated(since = "2026.3")
	public PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices,
		@Nonnull PriceForSaleWithAccompanyingPrices priceForSaleWithAccompanyingPrices
	) {
		this(
			priceListPriority, currency, atTheMoment, accompanyingPrices, QueryPriceMode.WITH_TAX,
			priceForSaleWithAccompanyingPrices
		);
	}

	/**
	 * Creates a context in the passed price mode pre-seeded with the price for sale computed elsewhere. The mode still
	 * decides the price range. The seed applies regardless of the requested indexed precision.
	 *
	 * @param priceListPriority                  price lists in the order of their priority
	 * @param currency                           currency of the price for sale
	 * @param atTheMoment                        moment the prices must be valid at, `null` ignores the validity
	 * @param accompanyingPrices                 accompanying prices computed together with the price for sale
	 * @param queryPriceMode                     price mode whose amounts decide the price for sale and the range
	 *                                           bounds
	 * @param priceForSaleWithAccompanyingPrices the already computed price for sale with its accompanying prices
	 * @deprecated supply the originating schema's indexed precision to
	 * {@link #PriceForSaleContextWithCachedResult(String[], Currency, OffsetDateTime, AccompanyingPrice[],
	 * QueryPriceMode, PriceForSaleWithAccompanyingPrices, int)}.
	 */
	@Deprecated(since = "2026.3")
	public PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull PriceForSaleWithAccompanyingPrices priceForSaleWithAccompanyingPrices
	) {
		this(
			priceListPriority, currency, atTheMoment, accompanyingPrices, queryPriceMode,
			priceForSaleWithAccompanyingPrices, UNKNOWN_SEED_PRECISION
		);
	}

	/**
	 * Creates a context in the passed price mode pre-seeded with the price for sale computed elsewhere. The mode still
	 * decides the price range. The seed is reused only at the given indexed precision.
	 *
	 * @param priceListPriority                  price lists in the order of their priority
	 * @param currency                           currency of the price for sale
	 * @param atTheMoment                        moment the prices must be valid at, `null` ignores the validity
	 * @param accompanyingPrices                 accompanying prices computed together with the price for sale
	 * @param queryPriceMode                     price mode whose amounts decide the price for sale and the range
	 *                                           bounds
	 * @param priceForSaleWithAccompanyingPrices the already computed price for sale with its accompanying prices
	 * @param indexedPricePlaces                 indexed precision at which the seed was calculated
	 */
	public PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull PriceForSaleWithAccompanyingPrices priceForSaleWithAccompanyingPrices,
		int indexedPricePlaces
	) {
		this(
			priceListPriority, currency, atTheMoment, accompanyingPrices,
			new ComputedHolder<>(priceForSaleWithAccompanyingPrices, indexedPricePlaces), queryPriceMode
		);
	}

	@Nonnull
	@Override
	public Optional<String[]> priceListPriority() {
		return ofNullable(this.priceListPriority);
	}

	@Nonnull
	@Override
	public Optional<Currency> currency() {
		return ofNullable(this.currency);
	}

	@Nonnull
	@Override
	public Optional<OffsetDateTime> atTheMoment() {
		return ofNullable(this.atTheMoment);
	}

	@Nonnull
	@Override
	public Optional<AccompanyingPrice[]> accompanyingPrices() {
		return ofNullable(this.accompanyingPrices);
	}

	@Nonnull
	@Override
	public QueryPriceMode queryPriceMode() {
		return this.queryPriceMode;
	}

	/**
	 * Checks if the provided parameters match the current instance's attributes.
	 *
	 * @param currency the currency to compare with the instance's currency, must not be null
	 * @param atTheMoment the date and time to compare with the instance's date and time, can be null
	 * @param priceListPriority the price list priorities to compare with the instance's price list priorities, must not be null
	 * @return true if all provided parameters match the instance's attributes; false otherwise
	 */
	public boolean matches(
		@Nonnull Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nonnull String[] priceListPriority
	) {
		return Objects.equals(this.currency, currency) &&
			Objects.equals(this.atTheMoment, atTheMoment) &&
			Objects.deepEquals(this.priceListPriority, priceListPriority);
	}

	/**
	 * Returns the seeded selling and accompanying prices when available. Otherwise compares stored amounts
	 * at full precision.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @return the selected price and its accompanying prices, or empty when no selling price exists
	 * @deprecated use {@link PricesContract#getPriceForSaleWithAccompanyingPricesIfAvailable()}, which uses the
	 * entity schema's indexed precision.
	 */
	@Deprecated(since = "2026.3")
	@Nonnull
	public Optional<PriceForSaleWithAccompanyingPrices> compute(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling
	) {
		return this.seededResult == null ?
			compute(prices, innerRecordHandling, Integer.MAX_VALUE) : ofNullable(this.seededResult.value());
	}

	/**
	 * Computes the selling price with accompanying prices. Computing the result at another precision replaces
	 * the cached assembled result. A seed applies at its own precision or at every precision when it was supplied
	 * without one. All calls on this context must use the same prices and inner-record handling.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @param indexedPricePlaces decimal places used to compare amounts
	 * @return the selected price and its accompanying prices, or empty when no selling price exists
	 */
	@Nonnull
	Optional<PriceForSaleWithAccompanyingPrices> compute(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int indexedPricePlaces
	) {
		final ComputedHolder<PriceForSaleWithAccompanyingPrices> snapshot = findAssembledResult(indexedPricePlaces);
		if (snapshot != null) {
			return ofNullable(snapshot.value());
		}
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, indexedPricePlaces);
		final PriceForSaleWithAccompanyingPrices result = computation == null
			? null
			: new PriceForSaleWithAccompanyingPrices(
				computation.priceForSale(),
				computation.calculateAccompanyingPrices(
					ofNullable(this.accompanyingPrices)
						.orElse(PricesContract.NO_ACCOMPANYING_PRICES),
					indexedPricePlaces
				)
			);
		this.cachedResult = new ComputedHolder<>(result, indexedPricePlaces);
		return ofNullable(result);
	}

	/**
	 * Selects the range bounds using the stored amounts at full precision.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @return an Optional containing the computed PriceRangeForSale or empty if no valid selling price exists
	 * @deprecated use {@link PricesContract#getPriceRangeForSaleIfAvailable()}, which uses the entity schema's
	 * indexed precision.
	 */
	@Deprecated(since = "2026.3")
	@Nonnull
	public Optional<PriceRangeForSale> computeRange(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling
	) {
		return computeRange(prices, innerRecordHandling, Integer.MAX_VALUE);
	}

	/**
	 * Returns the price-for-sale range from the inner-record computation for the requested precision.
	 * A selling-price seed carries only selling and accompanying prices, so the range computes its own detail.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @param indexedPricePlaces decimal places used to compare amounts
	 * @return an Optional containing the computed PriceRangeForSale or empty if no valid selling price exists
	 */
	@Nonnull
	Optional<PriceRangeForSale> computeRange(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int indexedPricePlaces
	) {
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, indexedPricePlaces);
		if (computation == null) {
			return Optional.empty();
		}
		return Optional.of(
			new PriceRangeForSale(
				computation.lowestPrice(),
				computation.highestPrice(),
				computation.priceForSale()
			)
		);
	}

	/**
	 * Selects the range bounds and accompanying prices using the stored amounts at full precision.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @param requestedAccompanyingPrices array of accompanying-price requirements; may differ from the
	 *                                    requirements stored in the context (the rich cache is independent
	 *                                    of any specific accompanying-price set)
	 * @return an Optional containing the computed PriceRangeForSaleWithAccompanyingPrices or empty
	 * @deprecated use {@link PricesContract#getPriceRangeForSaleWithAccompanyingPrices(AccompanyingPrice[])},
	 * which uses the entity schema's indexed precision.
	 */
	@Deprecated(since = "2026.3")
	@Nonnull
	public Optional<PriceRangeForSaleWithAccompanyingPrices> computeRangeWithAccompanyingPrices(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		@Nonnull AccompanyingPrice[] requestedAccompanyingPrices
	) {
		return computeRangeWithAccompanyingPrices(
			prices, innerRecordHandling, Integer.MAX_VALUE, requestedAccompanyingPrices
		);
	}

	/**
	 * Computes the requested accompanying prices from the same inner-record detail as the selling-price range.
	 *
	 * @param requestedAccompanyingPrices array of accompanying-price requirements; may differ from the
	 *                                    requirements stored in the context (the rich cache is independent
	 *                                    of any specific accompanying-price set)
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @param indexedPricePlaces decimal places used to compare amounts
	 * @return an Optional containing the computed PriceRangeForSaleWithAccompanyingPrices or empty
	 */
	@Nonnull
	Optional<PriceRangeForSaleWithAccompanyingPrices> computeRangeWithAccompanyingPrices(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int indexedPricePlaces,
		@Nonnull AccompanyingPrice[] requestedAccompanyingPrices
	) {
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, indexedPricePlaces);
		if (computation == null) {
			return Optional.empty();
		}
		return Optional.of(
			new PriceRangeForSaleWithAccompanyingPrices(
				new PriceRangeForSale(
					computation.lowestPrice(),
					computation.highestPrice(),
					computation.priceForSale()
				),
				computation.calculateAccompanyingPrices(requestedAccompanyingPrices, indexedPricePlaces)
			)
		);
	}

	/**
	 * Returns the seeded selling price when available. Otherwise compares stored amounts at full precision.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @return the selected selling price, or empty when the entity cannot be sold
	 * @deprecated use {@link PricesContract#getPriceForSaleIfAvailable()}, which uses the entity schema's
	 * indexed precision.
	 */
	@Deprecated(since = "2026.3")
	@Nonnull
	public Optional<PriceContract> computePriceForSale(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling
	) {
		return this.seededResult == null ?
			computePriceForSale(prices, innerRecordHandling, Integer.MAX_VALUE) :
			ofNullable(this.seededResult.value()).map(PriceForSaleWithAccompanyingPrices::priceForSale);
	}

	/**
	 * Uses a seed with matching or unknown precision, then the assembled result at the requested precision.
	 * If neither applies, it selects the selling price from the inner-record computation.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @param indexedPricePlaces decimal places used to compare amounts
	 * @return the selected price for sale, or empty when the entity cannot be sold
	 */
	@Nonnull
	Optional<PriceContract> computePriceForSale(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int indexedPricePlaces
	) {
		final ComputedHolder<PriceForSaleWithAccompanyingPrices> snapshot = findAssembledResult(indexedPricePlaces);
		if (snapshot != null) {
			return ofNullable(snapshot.value())
				.map(PriceForSaleWithAccompanyingPrices::priceForSale);
		}
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, indexedPricePlaces);
		return ofNullable(computation).map(PriceForSaleComputationResult::priceForSale);
	}

	/**
	 * @param indexedPricePlaces requested comparison precision
	 * @return the applicable seed or cached result, or `null` when neither applies
	 */
	@Nullable
	private ComputedHolder<PriceForSaleWithAccompanyingPrices> findAssembledResult(int indexedPricePlaces) {
		if (this.seededResult != null && this.seededResult.appliesAt(indexedPricePlaces)) {
			return this.seededResult;
		}
		final ComputedHolder<PriceForSaleWithAccompanyingPrices> snapshot = this.cachedResult;
		return snapshot != null && snapshot.indexedPricePlaces() == indexedPricePlaces ? snapshot : null;
	}

	/**
	 * Reads the computation slot or replaces it with the result for the requested precision. The volatile slot
	 * publishes the value safely. Concurrent calls may compute the same result and the last update wins.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the inner-record handling strategy
	 * @param indexedPricePlaces decimal places used to compare amounts
	 * @return the computation result, or `null` when no price can be selected
	 */
	@Nullable
	private PriceForSaleComputationResult ensureComputation(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int indexedPricePlaces
	) {
		final ComputedHolder<PriceForSaleComputationResult> snapshot = this.cachedComputation;
		if (snapshot != null && snapshot.indexedPricePlaces() == indexedPricePlaces) {
			return snapshot.value();
		}
		final PriceForSaleComputationResult computation = PricesContract.computePriceForSaleResult(
			prices,
			innerRecordHandling,
			ofNullable(this.currency).orElseThrow(ContextMissingException::new),
			this.atTheMoment,
			ensurePriorityIndex(),
			Objects::nonNull,
			this.queryPriceMode,
			indexedPricePlaces
		);
		this.cachedComputation = new ComputedHolder<>(computation, indexedPricePlaces);
		return computation;
	}

	/**
	 * Lazily builds the `priceList -> priority` lookup from {@link #priceListPriority} and caches it for
	 * future calls. Concurrent first-callers may both run the conversion (no compare-and-set on the field);
	 * the last writer wins. The result is deterministic for a given input array, so duplicate computation is
	 * wasteful but not incorrect.
	 *
	 * @return the cached lookup of price lists by priority
	 */
	@Nonnull
	private Map<String, Integer> ensurePriorityIndex() {
		final Map<String, Integer> snapshot = this.cachedPriorityIndex;
		if (snapshot != null) {
			return snapshot;
		}
		final Map<String, Integer> priorityIndex = PricesContract.getPriceListPriorityIndex(
			ofNullable(this.priceListPriority).orElseThrow(ContextMissingException::new)
		);
		this.cachedPriorityIndex = priorityIndex;
		return priorityIndex;
	}
}
