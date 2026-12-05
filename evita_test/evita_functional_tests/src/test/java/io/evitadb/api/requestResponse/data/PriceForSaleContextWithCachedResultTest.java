/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleWithAccompanyingPrices;
import io.evitadb.api.requestResponse.data.structure.AbstractBuilderTest;
import io.evitadb.api.requestResponse.data.structure.Price;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.dataType.DateTimeRange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PRICE;
import static io.evitadb.test.TestTags.QUERY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the cache shared by the selling-price, range and accompanying-price views, including
 * recalculation when the requested precision differs from the seed's precision.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("PriceForSaleContextWithCachedResult")
@Tag(CONTRACT)
@Tag(QUERY)
@Tag(PRICE)
class PriceForSaleContextWithCachedResultTest extends AbstractBuilderTest {
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final String BASIC = "basic";
	private static final String[] PRICE_LIST_PRIORITY = {BASIC};

	private static final List<PriceContract> SAMPLE_PRICES = Arrays.asList(
		new Price(new PriceKey(1, BASIC, CZK), 1,
			new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true),
		new Price(new PriceKey(2, BASIC, CZK), 2,
			new BigDecimal("200"), new BigDecimal("21"), new BigDecimal("242"), null, true),
		new Price(new PriceKey(3, BASIC, CZK), 3,
			new BigDecimal("300"), new BigDecimal("21"), new BigDecimal("363"), null, true)
	);
	/**
	 * Inner record 1 sells for 110 at 10 % - 121 with tax - (price 1) and inner record 2 for 100 at 25 % - 125 with
	 * tax - (price 2), so the cheaper inner record differs by the price mode.
	 */
	private static final List<PriceContract> PRICES_ORDERED_BY_MODE = Arrays.asList(
		new Price(new PriceKey(1, BASIC, CZK), 1,
			new BigDecimal("110"), new BigDecimal("10"), new BigDecimal("121"), null, true),
		new Price(new PriceKey(2, BASIC, CZK), 2,
			new BigDecimal("100"), new BigDecimal("25"), new BigDecimal("125"), null, true)
	);

	@Test
	@DisplayName("shares the calculated bundle price across all views at one precision")
	void shouldReuseBundlePriceWhenViewsUseTheSamePrecision() {
		final PriceForSaleContextWithCachedResult cache = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, null, QueryPriceMode.WITH_TAX
		);
		final PriceInnerRecordHandling handling = PriceInnerRecordHandling.SUM;
		final PriceForSaleWithAccompanyingPrices sellingView = cache.compute(SAMPLE_PRICES, handling, 2).orElseThrow();
		final PriceContract sellingPrice = sellingView.priceForSale();
		final PriceRangeForSale range = cache.computeRange(SAMPLE_PRICES, handling, 2).orElseThrow();
		final PriceRangeForSale rangeWithAccompanyingPrices = cache.computeRangeWithAccompanyingPrices(
			SAMPLE_PRICES, handling, 2, PricesContract.NO_ACCOMPANYING_PRICES
		).orElseThrow().priceRange();

		assertAll(
			() -> assertEquals(new BigDecimal("726"), sellingPrice.priceWithTax()),
			() -> assertSame(sellingPrice, cache.computePriceForSale(SAMPLE_PRICES, handling, 2).orElseThrow()),
			() -> assertSame(sellingPrice, range.priceForSale()),
			() -> assertSame(sellingPrice, rangeWithAccompanyingPrices.priceForSale()),
			() -> assertSame(sellingView, cache.compute(SAMPLE_PRICES, handling, 2).orElseThrow())
		);
	}

	@Test
	@DisplayName("Repeated computeRange calls return the same PriceContract instances")
	void shouldReturnIdenticalComputationInstanceOnRepeatedCalls() {
		final PriceForSaleContextWithCachedResult cache = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, null
		);

		// the first call populates the rich cache; the second must read it back unchanged
		final Optional<PriceRangeForSale> firstRange = cache.computeRange(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);
		final Optional<PriceRangeForSale> secondRange = cache.computeRange(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);

		assertTrue(firstRange.isPresent());
		assertTrue(secondRange.isPresent());
		// the underlying allocates fresh PriceContract instances per pass, so reference equality
		// here proves the second call hit the cache rather than recomputing
		assertSame(firstRange.get().lowestPrice(), secondRange.get().lowestPrice());
		assertSame(firstRange.get().highestPrice(), secondRange.get().highestPrice());
		assertSame(firstRange.get().priceForSale(), secondRange.get().priceForSale());
	}

	@Test
	@DisplayName("computePriceForSale and computeRange agree on the priceForSale reference")
	void shouldExposeIdenticalPriceForSaleAcrossViews() {
		final PriceForSaleContextWithCachedResult cache = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, null
		);

		// regardless of which entry point fills the cache first, both views must surface
		// the same selling-price instance — proves the rich computation slot is shared
		final Optional<PriceContract> direct = cache.computePriceForSale(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);
		final Optional<PriceRangeForSale> range = cache.computeRange(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);

		assertTrue(direct.isPresent());
		assertTrue(range.isPresent());
		assertEquals(1, direct.get().priceId(), "LOWEST_PRICE → cheapest priceId in SAMPLE_PRICES");
		assertEquals(1, range.get().lowestPrice().priceId());
		assertEquals(3, range.get().highestPrice().priceId());
		assertSame(direct.get(), range.get().priceForSale(),
			"priceForSale exposed by computePriceForSale and computeRange must be the same instance");
	}

	@Test
	@DisplayName("Pre-seeded result is returned by compute() / computePriceForSale() independently of any prior range queries")
	void shouldHonourPreSeededResultIndependentlyOfRangeQueries() {
		// gRPC reverse-path scenario: the wire already carries the resolved selling price + accompanying
		// prices, so the deserializer pre-seeds `cachedResult`. The two cache slots are independent —
		// `cachedResult` (read by compute / computePriceForSale) and `cachedComputation` (read by range
		// queries) do not interact. A range query therefore runs a fresh computation against the local
		// price list (which knows nothing about the seeded selling price), yet the seed must still surface
		// unchanged from compute() / computePriceForSale().
		final PriceContract seedPrice = new Price(
			new PriceKey(99, BASIC, CZK), 1,
			new BigDecimal("999"), new BigDecimal("21"), new BigDecimal("1208.79"), null, true
		);
		final PriceForSaleWithAccompanyingPrices seed =
			new PriceForSaleWithAccompanyingPrices(seedPrice, Collections.emptyMap());

		final PriceForSaleContextWithCachedResult cache = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, AccompanyingPrice.EMPTY_ARRAY, seed
		);

		// range query fills `cachedComputation` from SAMPLE_PRICES — entirely separate from the seed
		final Optional<PriceRangeForSale> range = cache.computeRange(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);
		final Optional<PriceForSaleWithAccompanyingPrices> sellingView =
			cache.compute(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);
		final Optional<PriceContract> sellingPrice =
			cache.computePriceForSale(SAMPLE_PRICES, PriceInnerRecordHandling.LOWEST_PRICE);

		assertTrue(range.isPresent());
		// the range bounds reflect SAMPLE_PRICES, not the seed (whose priceId is 99)
		assertEquals(1, range.get().lowestPrice().priceId());
		assertEquals(3, range.get().highestPrice().priceId());

		assertTrue(sellingView.isPresent());
		assertSame(seed, sellingView.get(), "compute() must return the seed instance untouched");
		assertTrue(sellingPrice.isPresent());
		assertSame(seedPrice, sellingPrice.get(), "computePriceForSale() must return the seeded price untouched");
	}

	@Test
	@DisplayName("The price mode of the context decides the inner record that sells and the bounds of the range")
	void shouldSelectPriceForSaleAndRangeInPriceModeOfContext() {
		final PriceForSaleContextWithCachedResult withoutTax = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, null, QueryPriceMode.WITHOUT_TAX
		);
		final PriceForSaleContextWithCachedResult withTax = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, null, QueryPriceMode.WITH_TAX
		);

		final PriceRangeForSale rangeWithoutTax = withoutTax
			.computeRange(PRICES_ORDERED_BY_MODE, PriceInnerRecordHandling.LOWEST_PRICE)
			.orElseThrow();
		final PriceRangeForSale rangeWithTax = withTax
			.computeRange(PRICES_ORDERED_BY_MODE, PriceInnerRecordHandling.LOWEST_PRICE)
			.orElseThrow();
		assertAll(
			() -> assertEquals(
				2,
				withoutTax.computePriceForSale(PRICES_ORDERED_BY_MODE, PriceInnerRecordHandling.LOWEST_PRICE)
					.orElseThrow().priceId()
			),
			() -> assertEquals(2, rangeWithoutTax.lowestPrice().priceId()),
			() -> assertEquals(1, rangeWithoutTax.highestPrice().priceId()),
			() -> assertEquals(
				1,
				withTax.computePriceForSale(PRICES_ORDERED_BY_MODE, PriceInnerRecordHandling.LOWEST_PRICE)
					.orElseThrow().priceId()
			),
			() -> assertEquals(1, rangeWithTax.lowestPrice().priceId()),
			() -> assertEquals(2, rangeWithTax.highestPrice().priceId())
		);
	}

	@Test
	@DisplayName("The price mode of a pre-seeded context decides the bounds of the range, which is never pre-seeded")
	void shouldBoundRangeInPriceModeOfPreSeededContext() {
		final PriceContract secondInnerRecordPrice = PRICES_ORDERED_BY_MODE.get(1);
		final PriceForSaleContextWithCachedResult cache = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, CZK, null, AccompanyingPrice.EMPTY_ARRAY, QueryPriceMode.WITHOUT_TAX,
			new PriceForSaleWithAccompanyingPrices(secondInnerRecordPrice, Collections.emptyMap())
		);

		final PriceRangeForSale range = cache
			.computeRange(PRICES_ORDERED_BY_MODE, PriceInnerRecordHandling.LOWEST_PRICE)
			.orElseThrow();
		assertAll(
			() -> assertEquals(2, range.lowestPrice().priceId()),
			() -> assertEquals(1, range.highestPrice().priceId()),
			() -> assertSame(
				secondInnerRecordPrice,
				cache.computePriceForSale(PRICES_ORDERED_BY_MODE, PriceInnerRecordHandling.LOWEST_PRICE).orElseThrow()
			)
		);
	}

	@Test
	@DisplayName("reselects the selling price when the seeded precision differs")
	void shouldReselectSellingPriceWhenSeededPrecisionDiffers() {
		final Currency eur = Currency.getInstance("EUR");
		final OffsetDateTime cutoff = OffsetDateTime.parse("2025-01-31T23:59:59Z");
		final PriceContract twoPlaceWinner = new Price(
			new PriceKey(1, BASIC, eur), null, new BigDecimal("1.013"), BigDecimal.ZERO, new BigDecimal("1.013"),
			DateTimeRange.until(cutoff), true
		);
		final PriceContract threePlaceWinner = new Price(
			new PriceKey(2, BASIC, eur), null, new BigDecimal("1.009"), BigDecimal.ZERO, new BigDecimal("1.009"),
			DateTimeRange.since(cutoff.plusSeconds(1)), true
		);
		final List<PriceContract> prices = List.of(twoPlaceWinner, threePlaceWinner);
		final PriceForSaleWithAccompanyingPrices seed =
			new PriceForSaleWithAccompanyingPrices(twoPlaceWinner, Map.of());
		final PriceForSaleContextWithCachedResult cache = new PriceForSaleContextWithCachedResult(
			PRICE_LIST_PRIORITY, eur, null, null, QueryPriceMode.WITHOUT_TAX, seed, 2
		);

		assertSame(seed, cache.compute(prices, PriceInnerRecordHandling.NONE, 2).orElseThrow());
		assertSame(twoPlaceWinner, cache.computePriceForSale(prices, PriceInnerRecordHandling.NONE, 2).orElseThrow());
		final PriceRangeForSale range = cache.computeRange(prices, PriceInnerRecordHandling.NONE, 3).orElseThrow();
		final PriceForSaleWithAccompanyingPrices computed =
			cache.compute(prices, PriceInnerRecordHandling.NONE, 3).orElseThrow();
		assertAll(
			() -> assertSame(threePlaceWinner, range.lowestPrice(), "Range at three places"),
			() -> assertSame(threePlaceWinner, computed.priceForSale(), "Assembled selling price at three places"),
			() -> assertSame(
				threePlaceWinner,
				cache.computePriceForSale(prices, PriceInnerRecordHandling.NONE, 3).orElseThrow(),
				"Selling price at three places"
			),
			() -> assertSame(
				seed,
				cache.compute(prices, PriceInnerRecordHandling.NONE, 2).orElseThrow(),
				"Seed after assembling the price at another precision"
			)
		);
	}

}
