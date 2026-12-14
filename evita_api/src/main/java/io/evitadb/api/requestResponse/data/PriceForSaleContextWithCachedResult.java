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
import java.util.function.Consumer;

import static java.util.Optional.ofNullable;

/**
 * Request-scoped cache for one entity's selling price, range and accompanying prices. It keeps two slots:
 *
 * - the price selection, one entry tagged with its comparison precision and whether it serves indexed reads.
 *   A call at another precision or of the other kind replaces it, so alternating calls on one context recompute.
 *   The prefetch filter and the price sorters share the indexed entry, while the response decorator computes
 *   its full-precision selection in a fresh context, so the engine and the response do not evict each other.
 * - the assembled full-precision result of {@link #compute}, which a caller already holding it - the gRPC
 *   client - seeds at construction.
 *
 * The cache computes with the no-op `Objects::nonNull` predicate, so a caller that filters the selling price by
 * its own predicate must compute without the cache, as the predicate overloads of {@link PricesContract} do.
 * Nothing checks that later calls pass the prices and inner-record handling of the first one - a stored entry
 * is returned regardless of the arguments - so a context must serve one entity only.
 */
public class PriceForSaleContextWithCachedResult implements PriceForSaleContext {
	/**
	 * Precision that compares the stored decimals without rounding, used by every entity-facing selection.
	 */
	static final int FULL_PRECISION = Integer.MAX_VALUE;

	/**
	 * A populated entry for either price selection, including a computed absence of a selling price.
	 *
	 * @param precision decimal places used for comparisons
	 * @param indexed whether the entry serves indexed reads
	 * @param value computation result, or `null` when no selling price qualifies
	 */
	private record ComputedHolder(int precision, boolean indexed, @Nullable PriceForSaleComputationResult value) {
	}

	/**
	 * A full-precision selling price with its accompanying prices.
	 *
	 * @param value assembled or seeded result, or `null` when no selling price qualifies
	 */
	private record AssembledResult(@Nullable PriceForSaleWithAccompanyingPrices value) {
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
	 * Rich computation cached at its comparison precision. The range views, the indexed selection and a selling
	 * price not yet assembled derive from it. The volatile slot safely publishes the computed value to concurrent
	 * readers, including parallel data fetchers for the same entity.
	 */
	@Nullable private volatile ComputedHolder cachedComputation;
	/**
	 * Full-precision result returned by {@link #compute}: seeded at construction with a result received from the
	 * server, otherwise stored by the first {@link #compute} call.
	 */
	@Nullable private volatile AssembledResult cachedResult;
	/**
	 * Lazily computed `priceList -> priority` lookup derived from {@link #priceListPriority}.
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
		this.priceListPriority = priceListPriority;
		this.currency = currency;
		this.atTheMoment = atTheMoment;
		this.accompanyingPrices = accompanyingPrices;
		this.queryPriceMode = queryPriceMode;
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
	 * QueryPriceMode, PriceForSaleWithAccompanyingPrices)} and pass the price mode explicitly.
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
	 * Creates a context seeded with full-precision selling and accompanying prices. The stored prices supply
	 * the range bounds in the given price mode.
	 *
	 * @param priceListPriority                  price lists in the order of their priority
	 * @param currency                           currency of the price for sale
	 * @param atTheMoment                        moment the prices must be valid at, `null` ignores the validity
	 * @param accompanyingPrices                 accompanying prices computed together with the price for sale
	 * @param queryPriceMode                     price mode whose amounts decide the price for sale and the range
	 *                                           bounds
	 * @param priceForSaleWithAccompanyingPrices the already computed price for sale with its accompanying prices
	 */
	public PriceForSaleContextWithCachedResult(
		@Nullable String[] priceListPriority,
		@Nullable Currency currency,
		@Nullable OffsetDateTime atTheMoment,
		@Nullable AccompanyingPrice[] accompanyingPrices,
		@Nonnull QueryPriceMode queryPriceMode,
		@Nonnull PriceForSaleWithAccompanyingPrices priceForSaleWithAccompanyingPrices
	) {
		this(priceListPriority, currency, atTheMoment, accompanyingPrices, queryPriceMode);
		this.cachedResult = new AssembledResult(priceForSaleWithAccompanyingPrices);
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
	 * @param priceListPriority the price lists in priority order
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
	 * Selects the selling price and accompanying prices at full stored precision. The first call stores the
	 * assembled result; later calls, and every call on a seeded context, return it without reading the arguments.
	 * Concurrent first calls may each assemble it, which only repeats deterministic work.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the entity's inner-record handling strategy
	 * @return the selling and accompanying prices, or empty when no selling price qualifies
	 */
	@Nonnull
	public Optional<PriceForSaleWithAccompanyingPrices> compute(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling
	) {
		final AssembledResult snapshot = this.cachedResult;
		if (snapshot != null) {
			return ofNullable(snapshot.value());
		}
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, FULL_PRECISION, false, null);
		final PriceForSaleWithAccompanyingPrices result = computation == null
			? null
			: new PriceForSaleWithAccompanyingPrices(
				computation.priceForSale(),
				computation.calculateAccompanyingPrices(
					ofNullable(this.accompanyingPrices)
						.orElse(PricesContract.NO_ACCOMPANYING_PRICES)
				)
			);
		this.cachedResult = new AssembledResult(result);
		return ofNullable(result);
	}

	/**
	 * Selects the selling-price range at full stored precision. The bounds and the selling price of the range come
	 * from the rich computation over the stored prices, never from a seeded or assembled result.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the entity's inner-record handling strategy
	 * @return an Optional containing the computed PriceRangeForSale or empty if no valid selling price exists
	 */
	@Nonnull
	public Optional<PriceRangeForSale> computeRange(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling
	) {
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, FULL_PRECISION, false, null);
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
	 * Selects the selling-price range and requested accompanying prices at full stored precision. Like
	 * {@link #computeRange}, it reads the rich computation and never a seeded or assembled result.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the entity's inner-record handling strategy
	 * @param requestedAccompanyingPrices array of accompanying-price requirements; may differ from the
	 *                                    requirements stored in the context (the rich cache is independent
	 *                                    of any specific accompanying-price set)
	 * @return an Optional containing the computed PriceRangeForSaleWithAccompanyingPrices or empty
	 */
	@Nonnull
	public Optional<PriceRangeForSaleWithAccompanyingPrices> computeRangeWithAccompanyingPrices(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		@Nonnull AccompanyingPrice[] requestedAccompanyingPrices
	) {
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, FULL_PRECISION, false, null);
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
				computation.calculateAccompanyingPrices(requestedAccompanyingPrices)
			)
		);
	}

	/**
	 * Selects the selling price at full stored precision. A seed or an assembled result supplies the price when
	 * available. Otherwise the rich computation provides it.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the entity's inner-record handling strategy
	 * @return the selling price, or empty when no selling price qualifies
	 */
	@Nonnull
	public Optional<PriceContract> computePriceForSale(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling
	) {
		final AssembledResult snapshot = this.cachedResult;
		if (snapshot != null) {
			return ofNullable(snapshot.value())
				.map(PriceForSaleWithAccompanyingPrices::priceForSale);
		}
		final PriceForSaleComputationResult computation =
			ensureComputation(prices, innerRecordHandling, FULL_PRECISION, false, null);
		return ofNullable(computation).map(PriceForSaleComputationResult::priceForSale);
	}

	/**
	 * Selects a stored selling price or the selling components of a SUM bundle for engine operations.
	 * A call with an observer always runs the selection and observes each LOWEST_PRICE representative.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the entity's inner-record handling strategy
	 * @param indexedPricePlaces decimal places stored in the price index
	 * @param representativeObserver optional observer of LOWEST_PRICE representatives
	 * @return the indexed selection, or empty when no selling price qualifies
	 * @apiNote internal — subject to change without notice
	 */
	@Nonnull
	public Optional<PriceForSaleComputationResult> computeIndexedPriceForSale(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int indexedPricePlaces,
		@Nullable Consumer<PriceContract> representativeObserver
	) {
		return ofNullable(
			ensureComputation(prices, innerRecordHandling, indexedPricePlaces, true, representativeObserver)
		);
	}

	/**
	 * Reuses a result computed for the same kind of read at the requested precision.
	 * A call with an observer always runs the selection pass to visit each representative. Concurrent calls may
	 * compute independently and publish the last completed entry; the result is deterministic for its input, so
	 * the duplicate work is wasteful but not incorrect.
	 *
	 * @param prices prices available on the entity
	 * @param innerRecordHandling the entity's inner-record handling strategy
	 * @param precision decimal places used for comparisons
	 * @param indexed whether this computation serves indexed reads
	 * @param representativeObserver optional observer of LOWEST_PRICE representatives
	 * @return the computation result, or `null` when no selling price qualifies
	 */
	@Nullable
	private PriceForSaleComputationResult ensureComputation(
		@Nonnull Collection<PriceContract> prices,
		@Nonnull PriceInnerRecordHandling innerRecordHandling,
		int precision,
		boolean indexed,
		@Nullable Consumer<PriceContract> representativeObserver
	) {
		final ComputedHolder snapshot = this.cachedComputation;
		if (representativeObserver == null && snapshot != null
			&& snapshot.precision() == precision && snapshot.indexed() == indexed) {
			return snapshot.value();
		}

		final PriceForSaleComputationResult result = PriceForSaleComputationResult.computeCached(
			prices, innerRecordHandling, ofNullable(this.currency).orElseThrow(ContextMissingException::new),
			this.atTheMoment, ensurePriorityIndex(), this.queryPriceMode, precision, indexed, representativeObserver
		);
		this.cachedComputation = new ComputedHolder(precision, indexed, result);
		return result;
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
