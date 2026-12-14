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

package io.evitadb.api.requestResponse.data;

import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.query.require.AccompanyingPriceContent;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.PricesContract.PriceForSaleWithAccompanyingPrices;
import io.evitadb.api.requestResponse.data.PricesContract.SumPriceForDiscount;
import io.evitadb.api.requestResponse.data.structure.AbstractBuilderTest;
import io.evitadb.api.requestResponse.data.structure.CumulatedPrice;
import io.evitadb.api.requestResponse.data.structure.InitialPricesBuilder;
import io.evitadb.api.requestResponse.data.structure.Price;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.api.requestResponse.data.structure.Prices;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.utils.ArrayUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PRICE;
import static io.evitadb.test.TestTags.QUERY;
import static java.util.Optional.ofNullable;
import static org.junit.jupiter.api.Assertions.*;

/**
 * This test verifies {@link Prices} contract implementation by testing various price handling scenarios.
 * It covers different price handling strategies, price selection logic, and price comparison functionality.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
@DisplayName("Prices contract implementation tests")
@Tag(CONTRACT)
@Tag(QUERY)
@Tag(PRICE)
class PricesContractTest extends AbstractBuilderTest {
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final Currency GBP = Currency.getInstance("GBP");
	private static final String BASIC = "basic";
	private static final String LOGGED_ONLY = "loggedOnly";
	private static final String VIP = "vip";
	private static final String REFERENCE = "reference";
	private static final OffsetDateTime MOMENT_2020 = OffsetDateTime.of(2020, 12, 31, 23, 59, 59, 0, ZoneOffset.UTC);
	private static final OffsetDateTime MOMENT_2011 = OffsetDateTime.of(2011, 12, 31, 23, 59, 59, 0, ZoneOffset.UTC);
	private static final DateTimeRange RANGE_2010_2012 = DateTimeRange.between(
		LocalDateTime.of(2010, 1, 1, 0, 0, 0, 0),
		LocalDateTime.of(2012, 12, 31, 23, 59, 59, 0),
		ZoneOffset.UTC
	);

	/**
	 * Verifies that the accompanying prices in the result match the expected price IDs.
	 *
	 * @param allPrice the price for sale with accompanying prices to verify
	 * @param accompanyingPriceId expected IDs of accompanying prices, -1 indicates a null price
	 */
	private static void assertAccompanyingPrices(PriceForSaleWithAccompanyingPrices allPrice, int... accompanyingPriceId) {
		final Map<String, Optional<PriceContract>> accompanyingPrices = allPrice.accompanyingPrices();
		assertEquals(accompanyingPriceId.length, accompanyingPrices.size());
		for (int i = 0; i < accompanyingPriceId.length; i++) {
			int pid = accompanyingPriceId[i];
			if (pid == -1) {
				assertNull(accompanyingPrices.get("p" + i).map(PriceContract::priceId).orElse(null));
			} else {
				assertEquals(pid, accompanyingPrices.get("p" + i).map(PriceContract::priceId).orElse(null));
			}
		}
	}

	/**
	 * Creates a standard set of prices with values multiplied by the specified multiplier.
	 * This helper method is used to generate test data with different price values.
	 *
	 * @param innerRecordId the inner record ID to use for the prices, or null if not applicable
	 * @param multiplier the multiplier to apply to all price values
	 * @return an array of price contracts with the specified inner record ID and multiplied values
	 */
	@Nonnull
	private static PriceContract[] createStandardPriceSetWithMultiplier(@Nullable Integer innerRecordId, @Nonnull BigDecimal multiplier) {
		return new PriceContract[]{
			new Price(new PriceKey(combineIntoId(innerRecordId, 1), BASIC, CZK), innerRecordId, new BigDecimal("100").multiply(multiplier), new BigDecimal("21"), new BigDecimal("121").multiply(multiplier), null, true),
			new Price(new PriceKey(combineIntoId(innerRecordId, 2), BASIC, EUR), innerRecordId, new BigDecimal("10").multiply(multiplier), new BigDecimal("21"), new BigDecimal("12.1").multiply(multiplier), null, true),
			new Price(new PriceKey(combineIntoId(innerRecordId, 3), LOGGED_ONLY, CZK), innerRecordId, new BigDecimal("80").multiply(multiplier), new BigDecimal("21"), new BigDecimal("96.8").multiply(multiplier), null, true),
			new Price(new PriceKey(combineIntoId(innerRecordId, 4), LOGGED_ONLY, EUR), innerRecordId, new BigDecimal("8").multiply(multiplier), new BigDecimal("21"), new BigDecimal("9.68").multiply(multiplier), null, true),
			new Price(new PriceKey(combineIntoId(innerRecordId, 5), VIP, CZK), innerRecordId, new BigDecimal("60").multiply(multiplier), new BigDecimal("21"), new BigDecimal("72.6").multiply(multiplier), RANGE_2010_2012, true),
			new Price(new PriceKey(combineIntoId(innerRecordId, 6), VIP, EUR), innerRecordId, new BigDecimal("6").multiply(multiplier), new BigDecimal("21"), new BigDecimal("7.26").multiply(multiplier), RANGE_2010_2012, true),
			new Price(new PriceKey(combineIntoId(innerRecordId, 7), REFERENCE, CZK), innerRecordId, new BigDecimal("140").multiply(multiplier), new BigDecimal("21"), new BigDecimal("169.4").multiply(multiplier), null, false),
			new Price(new PriceKey(combineIntoId(innerRecordId, 8), REFERENCE, EUR), innerRecordId, new BigDecimal("14").multiply(multiplier), new BigDecimal("21"), new BigDecimal("16.94").multiply(multiplier), null, false)
		};
	}

	/**
	 * Asserts that the prices contract has a price within the specified range.
	 *
	 * @param from the lower bound of the price range (inclusive)
	 * @param to the upper bound of the price range (inclusive)
	 * @param prices the prices contract to check
	 * @param currency the currency to check prices in
	 * @param moment the moment in time to check prices at
	 * @param priceLists the price lists to check prices in
	 */
	private static void assertHasPriceInRange(BigDecimal from, BigDecimal to, PricesContract prices, Currency currency, OffsetDateTime moment, String... priceLists) {
		assertTrue(prices.hasPriceInInterval(from, to, QueryPriceMode.WITHOUT_TAX, currency, moment, convertToClassifiers(priceLists)));
	}

	/**
	 * Asserts that the prices contract has a price within the specified range for each multiplier.
	 * This method tests multiple price ranges by applying different multipliers to the base range.
	 *
	 * @param from the lower bound of the price range (inclusive)
	 * @param to the upper bound of the price range (inclusive)
	 * @param multiplier array of multipliers to apply to the range bounds
	 * @param prices the prices contract to check
	 * @param currency the currency to check prices in
	 * @param moment the moment in time to check prices at
	 * @param priceLists the price lists to check prices in
	 */
	private static void assertHasPriceInRangeWithMultiplier(BigDecimal from, BigDecimal to, BigDecimal[] multiplier, PricesContract prices, Currency currency, OffsetDateTime moment, String... priceLists) {
		for (BigDecimal m : multiplier) {
			assertTrue(prices.hasPriceInInterval(from.multiply(m), to.multiply(m), QueryPriceMode.WITHOUT_TAX, currency, moment, convertToClassifiers(priceLists)));
		}
	}

	/**
	 * Asserts that the prices contract does not have a price within the specified range.
	 *
	 * @param from the lower bound of the price range (inclusive)
	 * @param to the upper bound of the price range (inclusive)
	 * @param prices the prices contract to check
	 * @param currency the currency to check prices in
	 * @param moment the moment in time to check prices at
	 * @param priceLists the price lists to check prices in
	 */
	private static void assertHasNotPriceInRange(BigDecimal from, BigDecimal to, PricesContract prices, Currency currency, OffsetDateTime moment, String... priceLists) {
		assertFalse(prices.hasPriceInInterval(from, to, QueryPriceMode.WITHOUT_TAX, currency, moment, convertToClassifiers(priceLists)));
	}

	/**
	 * Asserts that the price for sale has the expected price ID.
	 *
	 * @param expectedPriceId the expected price ID (without inner record ID component)
	 * @param innerRecordId the inner record ID to combine with the price ID, or null if not applicable
	 * @param prices the prices contract to get the price from
	 * @param currency the currency to get the price in
	 * @param moment the moment in time to get the price at
	 * @param priceLists the price lists to consider
	 */
	private static void assertPriceForSale(int expectedPriceId, @Nullable Integer innerRecordId, @Nonnull PricesContract prices, @Nonnull Currency currency, @Nullable OffsetDateTime moment, String... priceLists) {
		final PriceContract priceForSale = prices.getPriceForSale(
			currency, moment, convertToClassifiers(priceLists)
		).orElseThrow();

		assertEquals(combineIntoId(innerRecordId, expectedPriceId), priceForSale.priceId());
	}

	/**
	 * Asserts that the price for sale with accompanying prices has the expected price IDs.
	 * This method verifies both the main price and all accompanying prices.
	 *
	 * @param expectedPriceId the expected price ID for the main price
	 * @param expectedAccompaniedPriceIds the expected price IDs for accompanying prices, -1 indicates a null price
	 * @param innerRecordId the inner record ID to combine with the price IDs, or null if not applicable
	 * @param prices the prices contract to get the prices from
	 * @param currency the currency to get the prices in
	 * @param moment the moment in time to get the prices at
	 * @param priceLists the price lists to consider
	 * @param accompanyingPrices the specifications for accompanying prices to retrieve
	 */
	private static void assertPriceForSaleWithAccompanyingPrices(int expectedPriceId, int[] expectedAccompaniedPriceIds, @Nullable Integer innerRecordId, PricesContract prices, Currency currency, @Nullable OffsetDateTime moment, String[] priceLists, AccompanyingPrice[] accompanyingPrices) {
		assertEquals(expectedAccompaniedPriceIds.length, accompanyingPrices.length);

		final PriceForSaleWithAccompanyingPrices priceForSaleWithAccompanyingPrices = prices.getPriceForSaleWithAccompanyingPrices(
			currency, moment, convertToClassifiers(priceLists), accompanyingPrices
		).orElseThrow();

		assertEquals(expectedAccompaniedPriceIds.length, priceForSaleWithAccompanyingPrices.accompanyingPrices().size());
		assertEquals(combineIntoId(innerRecordId, expectedPriceId), priceForSaleWithAccompanyingPrices.priceForSale().priceId());
		for (int i = 0; i < expectedAccompaniedPriceIds.length; i++) {
			int expectedAccompaniedPriceId = expectedAccompaniedPriceIds[i];
			final AccompanyingPrice accompanyingPrice = accompanyingPrices[i];
			final Optional<PriceContract> thePrice = priceForSaleWithAccompanyingPrices.accompanyingPrices().get(accompanyingPrice.priceName());
			if (expectedAccompaniedPriceId == -1) {
				assertTrue(
					thePrice.isEmpty()
				);
			} else {
				assertEquals(
					combineIntoId(innerRecordId, expectedAccompaniedPriceId),
					thePrice.orElseThrow().priceId()
				);
			}
		}

		if (prices.getPriceInnerRecordHandling() == PriceInnerRecordHandling.NONE) {
			final List<PriceForSaleWithAccompanyingPrices> allPricesResult = prices.getAllPricesForSaleWithAccompanyingPrices(
				currency, moment, convertToClassifiers(priceLists), accompanyingPrices
			);
			assertEquals(1, allPricesResult.size());
			assertEquals(priceForSaleWithAccompanyingPrices, allPricesResult.getFirst());
		}
	}

	/**
	 * Asserts that the price for sale has the expected price without VAT.
	 *
	 * @param expectedPriceWithoutVat the expected price value without VAT
	 * @param prices the prices contract to get the price from
	 * @param currency the currency to get the price in
	 * @param moment the moment in time to get the price at
	 * @param priceLists the price lists to consider
	 */
	private static void assertPriceForSale(BigDecimal expectedPriceWithoutVat, PricesContract prices, Currency currency, OffsetDateTime moment, String... priceLists) {
		final PriceContract priceForSale = prices.getPriceForSale(
			currency, moment, convertToClassifiers(priceLists)
		).orElseThrow();

		assertEquals(expectedPriceWithoutVat, priceForSale.priceWithoutTax());
	}

	/**
	 * Asserts that the price for sale with accompanying prices has the expected price values without VAT.
	 * This method verifies both the main price and all accompanying prices by their price values.
	 *
	 * @param expectedPriceWithoutVat the expected price value without VAT for the main price
	 * @param expectedAccompaniedPrices the expected price values without VAT for accompanying prices, null indicates a missing price
	 * @param prices the prices contract to get the prices from
	 * @param currency the currency to get the prices in
	 * @param moment the moment in time to get the prices at
	 * @param priceLists the price lists to consider
	 * @param accompanyingPrices the specifications for accompanying prices to retrieve
	 */
	private static void assertPriceForSaleWithAccompanyingPrices(BigDecimal expectedPriceWithoutVat, BigDecimal[] expectedAccompaniedPrices, PricesContract prices, Currency currency, OffsetDateTime moment, String[] priceLists, AccompanyingPrice[] accompanyingPrices) {
		assertEquals(expectedAccompaniedPrices.length, accompanyingPrices.length);

		final PriceForSaleWithAccompanyingPrices priceForSaleWithAccompanyingPrices = prices.getPriceForSaleWithAccompanyingPrices(
			currency, moment, convertToClassifiers(priceLists), accompanyingPrices
		).orElseThrow();

		final PriceForSaleWithAccompanyingPrices priceForSale = prices.getPriceForSaleWithAccompanyingPrices(
			currency, moment, convertToClassifiers(priceLists), PricesContract.NO_ACCOMPANYING_PRICES
		).orElseThrow();


		assertEquals(expectedAccompaniedPrices.length, priceForSaleWithAccompanyingPrices.accompanyingPrices().size());
		assertEquals(expectedPriceWithoutVat, priceForSale.priceForSale().priceWithoutTax());
		for (int i = 0; i < expectedAccompaniedPrices.length; i++) {
			BigDecimal expectedAccompaniedPrice = expectedAccompaniedPrices[i];
			final AccompanyingPrice accompanyingPrice = accompanyingPrices[i];
			if (expectedAccompaniedPrice == null) {
				assertTrue(
					priceForSaleWithAccompanyingPrices.accompanyingPrices().get(accompanyingPrice.priceName()).isEmpty()
				);
			} else {
				assertEquals(
					expectedAccompaniedPrice,
					priceForSaleWithAccompanyingPrices.accompanyingPrices().get(accompanyingPrice.priceName()).orElseThrow().priceWithoutTax()
				);
			}
		}

		final List<PriceForSaleWithAccompanyingPrices> allPricesResult = prices.getAllPricesForSaleWithAccompanyingPrices(
			currency, moment, convertToClassifiers(priceLists), accompanyingPrices
		);
		assertEquals(1, allPricesResult.size());
		assertEquals(priceForSaleWithAccompanyingPrices, allPricesResult.getFirst());
	}

	/**
	 * Asserts that no price for sale is available for the given parameters.
	 *
	 * @param prices the prices contract to check
	 * @param currency the currency to check prices in
	 * @param moment the moment in time to check prices at
	 * @param priceLists the price lists to check prices in
	 */
	private static void assertNoPriceForSell(PricesContract prices, Currency currency, OffsetDateTime moment, String... priceLists) {
		final PriceContract priceForSale = prices.getPriceForSale(
			currency, moment, convertToClassifiers(priceLists)
		).orElse(null);

		assertNull(priceForSale);
	}

	/**
	 * Converts price list names to classifier strings.
	 * This is a utility method to prepare price list names for use in price queries.
	 *
	 * @param priceLists the price list names to convert
	 * @return the converted classifier strings
	 */
	@Nonnull
	private static String[] convertToClassifiers(@Nonnull String[] priceLists) {
		return Arrays.stream(priceLists).toArray(String[]::new);
	}

	/**
	 * Combines an inner record ID with a price ID to create a composite ID.
	 * If innerRecordId is null, returns the original ID.
	 * Otherwise, multiplies innerRecordId by 1,000,000 and adds the price ID.
	 *
	 * @param innerRecordId the inner record ID, or null if not applicable
	 * @param id the price ID to combine
	 * @return the combined ID
	 */
	private static int combineIntoId(Integer innerRecordId, int id) {
		return ofNullable(innerRecordId).map(it -> innerRecordId * 1_000_000 + id).orElse(id);
	}

	@Test
	void shouldReturnPriceForSaleForNoneStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertPriceForSale(3, null, prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, basic is the first
		assertPriceForSale(1, null, prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		// reference price is not indexed, vip price has not fulfilled validity - no other available
		assertNoPriceForSell(prices, CZK, MOMENT_2020, REFERENCE, VIP);
		// reference price is not indexed, vip price has fulfilled validity and is first
		assertPriceForSale(5, null, prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has fulfilled validity but is last
		assertPriceForSale(3, null, prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for EUR
		assertPriceForSale(4, null, prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for GBP
		assertNoPriceForSell(prices, GBP, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests retrieval of default accompanying price when a price for sale context is available.
	 * Verifies that the correct price is returned based on the context.
	 */
	@Test
	@DisplayName("Default accompanying price retrieval")
	void shouldReturnDefaultAccompanyingPrice() {
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
				),
				PriceInnerRecordHandling.NONE,
				true
			)
		);
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
			Optional.of(
				new PriceForSaleContextWithCachedResult(
					new String[]{BASIC},
					CZK,
					MOMENT_2020,
					new AccompanyingPrice[] {
						new AccompanyingPrice(
							AccompanyingPriceContent.DEFAULT_ACCOMPANYING_PRICE,
							REFERENCE, VIP
						)
					}
				)
			)
		);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertEquals(1, prices.getPriceForSale().orElseThrow().priceId());
		assertEquals(7, prices.getAccompanyingPrice().orElseThrow().priceId());
	}

	/**
	 * Tests retrieval of default accompanying price when a price for sale context is available.
	 * Verifies that no price is returned based on the context when not requested (even if present in cache).
	 */
	@Test
	@DisplayName("Default accompanying price retrieval")
	void shouldReturnNoAccompanyingPrice() {
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
				),
				PriceInnerRecordHandling.NONE,
				true
			)
		);
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
				Optional.of(
					new PriceForSaleContextWithCachedResult(
						new String[]{BASIC},
						CZK,
						MOMENT_2020,
						new AccompanyingPrice[] {
							new AccompanyingPrice(
								AccompanyingPriceContent.DEFAULT_ACCOMPANYING_PRICE,
								REFERENCE, VIP
							)
						}
					)
				)
			);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		final PriceForSaleWithAccompanyingPrices calculatedPrice = prices.getPriceForSaleWithAccompanyingPrices(
			CZK, MOMENT_2020, new String[]{BASIC},
			PricesContract.NO_ACCOMPANYING_PRICES
		).orElseThrow();

		assertEquals(1, calculatedPrice.priceForSale().priceId());
		assertTrue(calculatedPrice.accompanyingPrices().isEmpty());
	}

	/**
	 * Tests that when a different accompanying price is requested (different from what's cached),
	 * it's calculated correctly.
	 */
	@Test
	@DisplayName("Different accompanying price calculation")
	void shouldCalculateDifferentAccompanyingPrice() {
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
				),
				PriceInnerRecordHandling.NONE,
				true
			)
		);
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
				Optional.of(
					new PriceForSaleContextWithCachedResult(
						new String[]{BASIC},
						CZK,
						MOMENT_2020,
						new AccompanyingPrice[] {
							new AccompanyingPrice(
								AccompanyingPriceContent.DEFAULT_ACCOMPANYING_PRICE,
								REFERENCE, VIP
							)
						}
					)
				)
			);

		// Request a different accompanying price than what's cached
		final PriceForSaleWithAccompanyingPrices calculatedPrice = prices.getPriceForSaleWithAccompanyingPrices(
			CZK, MOMENT_2020, new String[]{BASIC},
			new AccompanyingPrice[] {
				new AccompanyingPrice("differentPrice", LOGGED_ONLY)
			}
		).orElseThrow();

		assertEquals(1, calculatedPrice.priceForSale().priceId());
		assertEquals(1, calculatedPrice.accompanyingPrices().size());
		assertEquals(3, calculatedPrice.accompanyingPrices().get("differentPrice").orElseThrow().priceId());
	}

	/**
	 * Tests that when a different accompanying price is requested with the same name but different price lists,
	 * it's calculated correctly.
	 */
	@Test
	@DisplayName("Same name but different price lists calculation")
	void shouldCalculateSameNameDifferentPriceLists() {
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
				),
				PriceInnerRecordHandling.NONE,
				true
			)
		);

		// Cache has "testPrice" with REFERENCE, VIP price lists
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
				Optional.of(
					new PriceForSaleContextWithCachedResult(
						new String[]{BASIC},
						CZK,
						MOMENT_2020,
						new AccompanyingPrice[] {
							new AccompanyingPrice("testPrice", REFERENCE, VIP)
						}
					)
				)
			);

		// Request "testPrice" but with LOGGED_ONLY price list instead
		final PriceForSaleWithAccompanyingPrices calculatedPrice = prices.getPriceForSaleWithAccompanyingPrices(
			CZK, MOMENT_2020, new String[]{BASIC},
			new AccompanyingPrice[] {
				new AccompanyingPrice("testPrice", LOGGED_ONLY)
			}
		).orElseThrow();

		assertEquals(1, calculatedPrice.priceForSale().priceId());
		assertEquals(1, calculatedPrice.accompanyingPrices().size());
		// Should get price from LOGGED_ONLY price list (ID 3), not from REFERENCE (ID 7)
		assertEquals(3, calculatedPrice.accompanyingPrices().get("testPrice").orElseThrow().priceId());
	}

	/**
	 * Tests that when part of the cached prices and requested accompanying prices match,
	 * the cached values are reused, but missing requested accompanying prices are calculated.
	 */
	@Test
	@DisplayName("Partial cache reuse with new calculations")
	void shouldReusePartialCacheAndCalculateRest() {
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
				),
				PriceInnerRecordHandling.NONE,
				true
			)
		);

		// Cache has two prices: "cachedPrice1" and "cachedPrice2"
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
				Optional.of(
					new PriceForSaleContextWithCachedResult(
						new String[]{BASIC},
						CZK,
						MOMENT_2020,
						new AccompanyingPrice[] {
							new AccompanyingPrice("cachedPrice1", REFERENCE),
							new AccompanyingPrice("cachedPrice2", VIP)
						}
					)
				)
			);

		// Request "cachedPrice1" (should be reused from cache) and "newPrice" (should be calculated)
		final PriceForSaleWithAccompanyingPrices calculatedPrice = prices.getPriceForSaleWithAccompanyingPrices(
			CZK, MOMENT_2020, new String[]{BASIC},
			new AccompanyingPrice[] {
				new AccompanyingPrice("cachedPrice1", REFERENCE),
				new AccompanyingPrice("newPrice", LOGGED_ONLY)
			}
		).orElseThrow();

		assertEquals(1, calculatedPrice.priceForSale().priceId());
		assertEquals(2, calculatedPrice.accompanyingPrices().size());

		// cachedPrice1 should be reused from cache (REFERENCE price list, ID 7)
		assertEquals(7, calculatedPrice.accompanyingPrices().get("cachedPrice1").orElseThrow().priceId());

		// newPrice should be calculated (LOGGED_ONLY price list, ID 3)
		assertEquals(3, calculatedPrice.accompanyingPrices().get("newPrice").orElseThrow().priceId());
	}

	/**
	 * Tests retrieval of accompanying prices with NONE inner record handling strategy.
	 * Verifies that correct accompanying prices are returned for different price lists.
	 */
	@Test
	@DisplayName("Accompanying prices with NONE strategy")
	void shouldReturnAccompanyingPricesForSaleForNoneStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertPriceForSaleWithAccompanyingPrices(
			1, new int[]{7, 7, 3, -1}, null, prices, CZK, MOMENT_2020, new String[]{BASIC},
			new AccompanyingPrice[]{
				new AccompanyingPrice("p1", REFERENCE),
				new AccompanyingPrice("p2", REFERENCE, VIP),
				new AccompanyingPrice("p3", LOGGED_ONLY, VIP),
				new AccompanyingPrice("p", VIP)
			}
		);
	}

	/**
	 * Tests price selection with LOWEST_PRICE inner record handling strategy.
	 * This strategy selects the price with the lowest value among all inner records.
	 */
	@Test
	@DisplayName("Price selection with LOWEST_PRICE strategy")
	void shouldReturnPriceForSaleForLowestPrice() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		// Variant 3 has the smallest multiplier (0.5), so its prices will always be the lowest
		// and will take precedence in the LOWEST_PRICE strategy

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertPriceForSale(3, 3, prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, basic is the first
		assertPriceForSale(1, 3, prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		// reference price is not indexed, vip price has not fulfilled validity - no other available
		assertNoPriceForSell(prices, CZK, MOMENT_2020, REFERENCE, VIP);
		// reference price is not indexed, vip price has fulfilled validity and is first
		assertPriceForSale(5, 3, prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has fulfilled validity but is last
		assertPriceForSale(3, 3, prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for EUR
		assertPriceForSale(4, 3, prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for GBP
		assertNoPriceForSell(prices, GBP, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests retrieval of accompanying prices with LOWEST_PRICE inner record handling strategy.
	 * Verifies that correct accompanying prices are returned for the lowest price variant.
	 */
	@Test
	@DisplayName("Accompanying prices with LOWEST_PRICE strategy")
	void shouldReturnAccompanyingPricesForSaleForLowestPriceStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		// variant 3 has smallest multiplier -> prices, it will always take precedence

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertPriceForSaleWithAccompanyingPrices(
			1, new int[]{7, 7, 3, -1}, 3, prices, CZK, MOMENT_2020, new String[]{BASIC},
			new AccompanyingPrice[]{
				new AccompanyingPrice("p1", REFERENCE),
				new AccompanyingPrice("p2", REFERENCE, VIP),
				new AccompanyingPrice("p3", LOGGED_ONLY, VIP),
				new AccompanyingPrice("p", VIP)
			}
		);

		// verify all prices for sale with accompanying prices
		final List<PriceForSaleWithAccompanyingPrices> allPrices = prices.getAllPricesForSaleWithAccompanyingPrices(
			CZK, MOMENT_2020, new String[]{BASIC},
			new AccompanyingPrice[]{
				new AccompanyingPrice("p1", REFERENCE),
				new AccompanyingPrice("p2", REFERENCE, VIP),
				new AccompanyingPrice("p3", LOGGED_ONLY, VIP),
				new AccompanyingPrice("p", VIP)
			}
		);

		assertEquals(3, allPrices.size());
		for (PriceForSaleWithAccompanyingPrices allPrice : allPrices) {
			final Map<String, Optional<PriceContract>> accompanyingPrices = allPrice.accompanyingPrices();
			assertEquals(4, accompanyingPrices.size());
			final int mainPriceId = allPrice.priceForSale().innerRecordId();
			assertEquals(1000000 * mainPriceId + 7, accompanyingPrices.get("p1").map(PriceContract::priceId).orElse(null));
			assertEquals(1000000 * mainPriceId + 7, accompanyingPrices.get("p2").map(PriceContract::priceId).orElse(null));
			assertEquals(1000000 * mainPriceId + 3, accompanyingPrices.get("p3").map(PriceContract::priceId).orElse(null));
			assertNull(accompanyingPrices.get("p").map(PriceContract::priceId).orElse(null));
		}
	}

	/**
	 * Tests retrieval of accompanying prices with LOWEST_PRICE strategy when one product has a price
	 * in a price list with higher priority but lower price value.
	 * Verifies the correct price selection based on the lowest price value.
	 */
	@Test
	@DisplayName("Accompanying prices with priority vs price value conflict")
	void shouldReturnAccompanyingPricesForSaleForLowestPriceStrategyWhenOneProductHasPriceInPriceListWithBiggerPriorityButLowerPrice() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				// Inner record 1 prices
				new Price(new PriceKey(combineIntoId(1, 1), BASIC, CZK), 1, new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true),
				new Price(new PriceKey(combineIntoId(1, 2), LOGGED_ONLY, CZK), 1, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("96.8"), null, true),
				new Price(new PriceKey(combineIntoId(1, 3), VIP, CZK), 1, new BigDecimal("140"), new BigDecimal("21"), new BigDecimal("169.4"), null, false),
				// Inner record 2 prices - has the lowest price (50) in LOGGED_ONLY price list
				new Price(new PriceKey(combineIntoId(2, 4), BASIC, CZK), 2, new BigDecimal("60"), new BigDecimal("21"), new BigDecimal("72.6"), null, true),
				new Price(new PriceKey(combineIntoId(2, 5), LOGGED_ONLY, CZK), 2, new BigDecimal("50"), new BigDecimal("21"), new BigDecimal("60.5"), null, true),
				// Inner record 3 prices
				new Price(new PriceKey(combineIntoId(3, 6), BASIC, CZK), 3, new BigDecimal("90"), new BigDecimal("21"), new BigDecimal("108.9"), null, true),
				new Price(new PriceKey(combineIntoId(3, 7), LOGGED_ONLY, CZK), 3, new BigDecimal("70"), new BigDecimal("21"), new BigDecimal("84.7"), null, true)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		// Price with ID 5 is the lowest price (50) from all allowed price lists across all inner records
		assertPriceForSale(5, 2, prices, CZK, null, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests price selection with LOWEST_PRICE strategy when one product has a price
	 * in a price list with higher priority but lower price value.
	 * Verifies the correct price selection and retrieval of all prices for sale.
	 */
	@Test
	@DisplayName("Price selection with priority vs price value conflict")
	void shouldReturnPriceForSaleForLowestPriceWhenOneProductHasPriceInPriceListWithBiggerPriorityButLowerPrice() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				// Inner record 1 prices
				new Price(new PriceKey(combineIntoId(1, 1), BASIC, CZK), 1, new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true),
				new Price(new PriceKey(combineIntoId(1, 2), LOGGED_ONLY, CZK), 1, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("96.8"), null, true),
				new Price(new PriceKey(combineIntoId(1, 3), VIP, CZK), 1, new BigDecimal("140"), new BigDecimal("21"), new BigDecimal("169.4"), null, true),
				// Inner record 2 prices - has the lowest price (50) in LOGGED_ONLY price list
				new Price(new PriceKey(combineIntoId(2, 4), BASIC, CZK), 2, new BigDecimal("60"), new BigDecimal("21"), new BigDecimal("72.6"), null, true),
				new Price(new PriceKey(combineIntoId(2, 5), LOGGED_ONLY, CZK), 2, new BigDecimal("50"), new BigDecimal("21"), new BigDecimal("60.5"), null, true),
				// Inner record 3 prices
				new Price(new PriceKey(combineIntoId(3, 6), BASIC, CZK), 3, new BigDecimal("90"), new BigDecimal("21"), new BigDecimal("108.9"), null, true),
				new Price(new PriceKey(combineIntoId(3, 7), LOGGED_ONLY, CZK), 3, new BigDecimal("70"), new BigDecimal("21"), new BigDecimal("84.7"), null, true),
				// Reference prices for all inner records (all have the same value of 10)
				new Price(new PriceKey(combineIntoId(1, 8), REFERENCE, CZK), 1, new BigDecimal("10"), new BigDecimal("21"), new BigDecimal("12.1"), null, true),
				new Price(new PriceKey(combineIntoId(2, 9), REFERENCE, CZK), 2, new BigDecimal("10"), new BigDecimal("21"), new BigDecimal("12.1"), null, true),
				new Price(new PriceKey(combineIntoId(3, 10), REFERENCE, CZK), 3, new BigDecimal("10"), new BigDecimal("21"), new BigDecimal("12.1"), null, true)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		// Price with ID 5 is the lowest price (50) from all allowed price lists across all inner records
		assertPriceForSaleWithAccompanyingPrices(
			5, new int[]{9, 9, 5, -1}, 2, prices, CZK, null, new String[]{VIP, LOGGED_ONLY, BASIC},
			new AccompanyingPrice[]{
				new AccompanyingPrice("p1", REFERENCE),
				new AccompanyingPrice("p2", REFERENCE, VIP),
				new AccompanyingPrice("p3", LOGGED_ONLY, VIP),
				new AccompanyingPrice("p", VIP)
			}
		);

		// verify all prices for sale with accompanying prices
		final List<PriceForSaleWithAccompanyingPrices> allPrices = prices.getAllPricesForSaleWithAccompanyingPrices(
			CZK, null, new String[]{VIP, LOGGED_ONLY, BASIC},
			new AccompanyingPrice[]{
				new AccompanyingPrice("p0", REFERENCE),
				new AccompanyingPrice("p1", REFERENCE, VIP),
				new AccompanyingPrice("p2", LOGGED_ONLY, VIP),
				new AccompanyingPrice("p3", VIP)
			}
		);

		assertEquals(3, allPrices.size());

		assertAccompanyingPrices(allPrices.get(0), combineIntoId(1, 8), combineIntoId(1, 8), combineIntoId(1, 2), combineIntoId(1, 3));
		assertAccompanyingPrices(allPrices.get(1), combineIntoId(2, 9), combineIntoId(2, 9), combineIntoId(2, 5), -1);
		assertAccompanyingPrices(allPrices.get(2), combineIntoId(3, 10), combineIntoId(3, 10), combineIntoId(3, 7), -1);
	}

	/**
	 * Tests price selection with SUM inner record handling strategy.
	 * This strategy sums up prices from all inner records to calculate the final price.
	 */
	@Test
	@DisplayName("Price selection with SUM strategy")
	void shouldReturnPriceForSaleForSum() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
 		// SUM strategy adds up prices from all inner records for the final price calculation
 		PriceInnerRecordHandling.SUM,
 		true
 	);

 	// In this test case:
 	// - reference price is not indexed (sellable=false)
 	// - vip price has not fulfilled validity (outside valid time range)
 	// - logged_only is the first price list in the priority order
 	// Price calculation: 80 + 80 * 2 + 80 * 0.5 = 280 (sum of prices from all inner records)
		assertPriceForSale(new BigDecimal("280.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, basic is the first
		// 100 + 100 * 2 + 100 * 0.5 = 350
		assertPriceForSale(new BigDecimal("350.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		// reference price is not indexed, vip price has not fulfilled validity - no other available
		assertNoPriceForSell(prices, CZK, MOMENT_2020, REFERENCE, VIP);
		// reference price is not indexed, vip price has fulfilled validity and is first
		// 60 + 60 * 2 + 60 * 0.5 = 210
		assertPriceForSale(new BigDecimal("210.0"), prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has fulfilled validity but is last
		// 80 + 80 * 2 + 80 * 0.5 = 280
		assertPriceForSale(new BigDecimal("280.0"), prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for EUR
		// 8 + 8 * 2 + 8 * 0.5 = 28
		assertPriceForSale(new BigDecimal("28.0"), prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for GBP
		assertNoPriceForSell(prices, GBP, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests retrieval of accompanying prices with SUM inner record handling strategy.
	 * Verifies that correct accompanying prices are returned when summing prices from all inner records.
	 */
	@Test
	@DisplayName("Accompanying prices with SUM strategy")
	void shouldReturnAccompanyingPricesForSaleForSumStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.SUM,
			true
		);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertPriceForSaleWithAccompanyingPrices(
			new BigDecimal("280.0"),
			new BigDecimal[]{
				// 140 + 140 * 2 + 140 * 0.5 = 490
				new BigDecimal("490.0"),
				new BigDecimal("490.0"),
				// 80 + 80 * 2 + 80 * 0.5 = 280
				new BigDecimal("280.0"),
				null
			},
			prices, CZK, MOMENT_2020,
			new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
			new AccompanyingPrice[]{
				new AccompanyingPrice("p1", REFERENCE),
				new AccompanyingPrice("p2", REFERENCE, VIP),
				new AccompanyingPrice("p3", LOGGED_ONLY, VIP),
				new AccompanyingPrice("p", VIP)
			}
		);
	}

	/**
	 * Tests price range checking with NONE inner record handling strategy.
	 * Verifies that the system correctly determines if prices fall within specified ranges.
	 */
	@Test
	@DisplayName("Price range checking with NONE strategy")
	void shouldResolveHavingPriceInRangeForNoneStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertHasPriceInRange(new BigDecimal("75"), new BigDecimal("85"), prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("85"), new BigDecimal("200"), prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, basic is the first
		assertHasPriceInRange(new BigDecimal("95"), new BigDecimal("105"), prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		assertHasNotPriceInRange(new BigDecimal("105"), new BigDecimal("200"), prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		// reference price is not indexed, vip price has not fulfilled validity - no other available
		assertHasNotPriceInRange(new BigDecimal("40"), new BigDecimal("80"), prices, CZK, MOMENT_2020, REFERENCE, VIP);
		// reference price is not indexed, vip price has fulfilled validity and is first
		assertHasPriceInRange(new BigDecimal("55"), new BigDecimal("65"), prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("65"), new BigDecimal("75"), prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has fulfilled validity but is last
		assertHasPriceInRange(new BigDecimal("75"), new BigDecimal("85"), prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		assertHasNotPriceInRange(new BigDecimal("85"), new BigDecimal("100"), prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for EUR
		assertHasPriceInRange(new BigDecimal("7"), new BigDecimal("9"), prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("9"), new BigDecimal("100"), prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for GBP
		assertHasNotPriceInRange(new BigDecimal("0"), new BigDecimal("500"), prices, GBP, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests price range checking with LOWEST_PRICE inner record handling strategy.
	 * Verifies that the system correctly determines if prices fall within specified ranges
	 * when using the first occurrence strategy.
	 */
	@Test
	@DisplayName("Price range checking with LOWEST_PRICE strategy")
	void shouldResolveHavingPriceInRangeForFirstOccurrence() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		// variant 3 has smallest multiplier -> prices, it will always take precedence
		final BigDecimal[] multipliers = new BigDecimal[]{
			BigDecimal.ONE,
			new BigDecimal("2"),
			new BigDecimal("0.5")
		};

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		assertHasPriceInRangeWithMultiplier(new BigDecimal("75"), new BigDecimal("85"), multipliers, prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("85"), new BigDecimal("95"), prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, basic is the first
		assertHasPriceInRangeWithMultiplier(new BigDecimal("95"), new BigDecimal("105"), multipliers, prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		assertHasNotPriceInRange(new BigDecimal("105"), new BigDecimal("110"), prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		// reference price is not indexed, vip price has not fulfilled validity - no other available
		assertHasNotPriceInRange(new BigDecimal("40"), new BigDecimal("80"), prices, CZK, MOMENT_2020, REFERENCE, VIP);
		// reference price is not indexed, vip price has fulfilled validity and is first
		assertHasPriceInRangeWithMultiplier(new BigDecimal("55"), new BigDecimal("65"), multipliers, prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("65"), new BigDecimal("75"), prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has fulfilled validity but is last
		assertHasPriceInRangeWithMultiplier(new BigDecimal("75"), new BigDecimal("85"), multipliers, prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		assertHasNotPriceInRange(new BigDecimal("85"), new BigDecimal("100"), prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for EUR
		assertHasPriceInRangeWithMultiplier(new BigDecimal("7"), new BigDecimal("9"), multipliers, prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("9"), new BigDecimal("12"), prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for GBP
		assertHasNotPriceInRange(new BigDecimal("0"), new BigDecimal("500"), prices, GBP, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests price range checking with SUM inner record handling strategy.
	 * Verifies that the system correctly determines if summed prices fall within specified ranges.
	 */
	@Test
	@DisplayName("Price range checking with SUM strategy")
	void shouldResolveHavingPriceInRangeForSum() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.SUM,
			true
		);

		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first
		// 80 + 80 * 2 + 80 * 0.5 = 280
		assertHasPriceInRange(new BigDecimal("275.0"), new BigDecimal("285.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("285.0"), new BigDecimal("300.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, basic is the first
		// 100 + 100 * 2 + 100 * 0.5 = 350
		assertHasPriceInRange(new BigDecimal("345.0"), new BigDecimal("355.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		assertHasNotPriceInRange(new BigDecimal("355.0"), new BigDecimal("370.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP, BASIC, LOGGED_ONLY);
		// reference price is not indexed, vip price has not fulfilled validity - no other available
		assertHasNotPriceInRange(new BigDecimal("0"), new BigDecimal("700.0"), prices, CZK, MOMENT_2020, REFERENCE, VIP);
		// reference price is not indexed, vip price has fulfilled validity and is first
		// 60 + 60 * 2 + 60 * 0.5 = 210
		assertHasPriceInRange(new BigDecimal("205.0"), new BigDecimal("215.0"), prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("215.0"), new BigDecimal("400.0"), prices, CZK, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has fulfilled validity but is last
		// 80 + 80 * 2 + 80 * 0.5 = 280
		assertHasPriceInRange(new BigDecimal("275.0"), new BigDecimal("285.0"), prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		assertHasNotPriceInRange(new BigDecimal("300.0"), new BigDecimal("500.0"), prices, CZK, MOMENT_2011, REFERENCE, LOGGED_ONLY, BASIC, VIP);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for EUR
		// 8 + 8 * 2 + 8 * 0.5 = 28
		assertHasPriceInRange(new BigDecimal("27.0"), new BigDecimal("29.0"), prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		assertHasNotPriceInRange(new BigDecimal("29.0"), new BigDecimal("200.0"), prices, EUR, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC);
		// reference price is not indexed, vip price has not fulfilled validity, logged only is the first - we ask for GBP
		assertHasNotPriceInRange(new BigDecimal("0"), new BigDecimal("700.0"), prices, GBP, MOMENT_2011, REFERENCE, VIP, LOGGED_ONLY, BASIC);
	}

	/**
	 * Tests the ability to detect differences between price sets.
	 * Verifies that the system can correctly identify when price sets are identical
	 * and when they differ in price values or structure.
	 */
	@Test
	@DisplayName("Price difference detection")
	void shouldDetectDifferencesBetweenPrices() {
		// Create two identical price sets with exactly the same price values and structure
		final PricesContract firstPrices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		final PricesContract secondPrices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test that identical price sets are correctly identified as not different
		assertFalse(PricesContract.anyPriceOrStrategyDifferBetween(firstPrices, secondPrices));

		// Create a price set with different prices
		final PricesContract differentPrices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, new BigDecimal("1.1"))
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test different prices
		assertTrue(PricesContract.anyPriceOrStrategyDifferBetween(firstPrices, differentPrices));

		// Create a price set with different number of prices
		final PricesContract fewerPrices = new Prices(
			PRODUCT_SCHEMA,
			1,
			List.of(
				new Price(
					new PriceKey(1, BASIC, CZK), null, new BigDecimal("100"), new BigDecimal("21"),
					new BigDecimal("121"), null, true
				)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test different number of prices
		assertTrue(PricesContract.anyPriceOrStrategyDifferBetween(firstPrices, fewerPrices));
	}

	/**
	 * Tests the availability check for prices.
	 * Verifies that the system correctly determines when prices are available
	 * based on the presence of price data and the enabled flag.
	 */
	@Test
	@DisplayName("Price availability checking")
	void shouldCheckIfPricesAreAvailable() {
		// Create a price set with prices
		final PricesContract pricesWithPrices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test prices are available
		assertTrue(pricesWithPrices.pricesAvailable());

		// Create a price set with no prices
		final PricesContract pricesWithNoPrices = new Prices(
			PRODUCT_SCHEMA,
			1,
			List.of(),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test prices are available (empty list but still available)
		assertTrue(pricesWithNoPrices.pricesAvailable());

		// Create a price set with prices disabled
		final PricesContract pricesDisabled = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			false
		);

		// Test prices are not available when disabled
		assertFalse(pricesDisabled.pricesAvailable());
	}

	/**
	 * Tests the availability check for price for sale context.
	 * Verifies that the system correctly determines when price for sale context is available.
	 */
	@Test
	@DisplayName("Price for sale context availability")
	void shouldCheckIfPriceForSaleContextIsAvailable() {
		// Create a price set with prices
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test price for sale context is not available in the Prices class
		assertFalse(prices.isPriceForSaleContextAvailable());

		// Test price for sale context is empty
		assertTrue(prices.getPriceForSaleContext().isEmpty());
	}

	/**
	 * Tests the behavior of getPriceForSaleIfAvailable method.
	 * Verifies that the method returns an empty Optional when price for sale context is not available.
	 */
	@Test
	@DisplayName("Empty optional for unavailable price context")
	void shouldReturnEmptyOptionalForPriceForSaleIfAvailable() {
		// Create a price set with prices
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test getPriceForSaleIfAvailable returns empty Optional when context is not available
		assertTrue(prices.getPriceForSaleIfAvailable().isEmpty());
	}

	/**
	 * Tests that methods requiring a price for sale context throw ContextMissingException
	 * when the context is not available.
	 * Verifies the exception handling for methods that depend on context information.
	 */
	@Test
	@DisplayName("Exception handling for missing context")
	void shouldThrowContextMissingExceptionForMethodsRequiringContext() {
		// Create a price set with prices
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test getPriceForSale throws ContextMissingException
		try {
			prices.getPriceForSale();
			// If we get here, the test has failed
			throw new AssertionError("Expected ContextMissingException was not thrown");
		} catch (ContextMissingException e) {
			// Expected exception
		}

		// Test getAllPricesForSale throws ContextMissingException
		try {
			prices.getAllPricesForSale();
			// If we get here, the test has failed
			throw new AssertionError("Expected ContextMissingException was not thrown");
		} catch (ContextMissingException e) {
			// Expected exception
		}

		// Test hasPriceInInterval throws ContextMissingException
		try {
			prices.hasPriceInInterval(BigDecimal.ONE, BigDecimal.TEN, QueryPriceMode.WITHOUT_TAX);
			// If we get here, the test has failed
			throw new AssertionError("Expected ContextMissingException was not thrown");
		} catch (ContextMissingException e) {
			// Expected exception
		}
	}

	/**
	 * Tests the non-parametrized getPriceForSaleWithAccompanyingPrices method.
	 * Verifies that the method correctly retrieves price for sale with accompanying prices
	 * when a valid price for sale context is available.
	 */
	@Test
	@DisplayName("Non-parametrized price for sale with accompanying prices retrieval")
	void shouldReturnPriceForSaleWithAccompanyingPrices() {
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
				),
				PriceInnerRecordHandling.NONE,
				true
			)
		);

		// Mock the price for sale context with accompanying prices
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
				Optional.of(
					new PriceForSaleContextWithCachedResult(
						new String[]{BASIC},
						CZK,
						MOMENT_2020,
						new AccompanyingPrice[] {
							new AccompanyingPrice("testPrice1", REFERENCE),
							new AccompanyingPrice("testPrice2", LOGGED_ONLY)
						}
					)
				)
			);

		// Test the non-parametrized method
		final PriceForSaleWithAccompanyingPrices result = prices.getPriceForSaleWithAccompanyingPrices().orElseThrow();

		// Verify the price for sale
		assertEquals(1, result.priceForSale().priceId());

		// Verify accompanying prices
		assertEquals(2, result.accompanyingPrices().size());
		assertEquals(7, result.accompanyingPrices().get("testPrice1").orElseThrow().priceId());
		assertEquals(3, result.accompanyingPrices().get("testPrice2").orElseThrow().priceId());
	}

	/**
	 * Tests that the non-parametrized getPriceForSaleWithAccompanyingPrices method
	 * throws ContextMissingException when the price for sale context is not available.
	 */
	@Test
	@DisplayName("Exception handling for missing context in non-parametrized getPriceForSaleWithAccompanyingPrices")
	void shouldThrowContextMissingExceptionForGetPriceForSaleWithAccompanyingPrices() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		// Test getPriceForSaleWithAccompanyingPrices throws ContextMissingException
		try {
			prices.getPriceForSaleWithAccompanyingPrices();
			// If we get here, the test has failed
			throw new AssertionError("Expected ContextMissingException was not thrown");
		} catch (ContextMissingException e) {
			// Expected exception
		}
	}

	/**
	 * Tests the non-parametrized getAllPricesForSaleWithAccompanyingPrices method.
	 * Verifies that the method correctly retrieves all prices for sale with accompanying prices
	 * when a valid price for sale context is available.
	 */
	@Test
	@DisplayName("Non-parametrized all prices for sale with accompanying prices retrieval")
	void shouldReturnAllPricesForSaleWithAccompanyingPrices() {
		// Create a price set with multiple inner records for LOWEST_PRICE strategy
		final PricesContract prices = Mockito.spy(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					ArrayUtils.mergeArrays(
						createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
						createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
						createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
					)
				),
				PriceInnerRecordHandling.LOWEST_PRICE,
				true
			)
		);

		// Mock the price for sale context with accompanying prices
		Mockito.when(prices.getPriceForSaleContext())
			.thenReturn(
				Optional.of(
					new PriceForSaleContextWithCachedResult(
						new String[]{BASIC, LOGGED_ONLY},
						CZK,
						MOMENT_2020,
						new AccompanyingPrice[] {
							new AccompanyingPrice("testPrice1", REFERENCE),
							new AccompanyingPrice("testPrice2", VIP)
						}
					)
				)
			);

		// Test the non-parametrized method
		final List<PriceForSaleWithAccompanyingPrices> results = prices.getAllPricesForSaleWithAccompanyingPrices();

		// Verify we got results for all three inner records
		assertEquals(3, results.size());

		// For each result, verify the price for sale and accompanying prices
		for (PriceForSaleWithAccompanyingPrices result : results) {
			// Get the inner record ID from the price for sale
			final int innerRecordId = result.priceForSale().innerRecordId();

			// Verify the price for sale is from the BASIC price list (since it's first in priority)
			assertEquals(1000000 * innerRecordId + 1, result.priceForSale().priceId());

			// Verify accompanying prices
			assertEquals(2, result.accompanyingPrices().size());
			assertEquals(1000000 * innerRecordId + 7, result.accompanyingPrices().get("testPrice1").orElseThrow().priceId());

			// VIP price is only valid in 2011, not in 2020, so it should be empty
			assertTrue(result.accompanyingPrices().get("testPrice2").isEmpty());
		}
	}

	/**
	 * Verifies that under {@link PriceInnerRecordHandling#NONE} the price range collapses — the lowest, highest
	 * and selling price are all the same instance because there is only ever one selling-price candidate.
	 */
	@Test
	@DisplayName("Range for NONE strategy collapses to a single price")
	void shouldReturnPriceRangeForSaleForNoneStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);

		final PriceRangeForSale range = prices.getPriceRangeForSale(
			CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC
		).orElseThrow();

		// LOGGED_ONLY (price id 3) wins under the chosen priority
		assertEquals(3, range.priceForSale().priceId());
		assertEquals(range.priceForSale(), range.lowestPrice());
		assertEquals(range.priceForSale(), range.highestPrice());
	}

	/**
	 * Verifies that under {@link PriceInnerRecordHandling#LOWEST_PRICE} the lowest price equals the selling price
	 * and the highest price is the most expensive per-inner-record selling price computed with identical filter
	 * rules.
	 */
	@Test
	@DisplayName("Range for LOWEST_PRICE picks min/max of per-inner-record selling prices")
	void shouldReturnPriceRangeForSaleForLowestPriceStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		// LOGGED_ONLY is highest priority that is sellable; per-inner-record selling prices are
		// 80 (variant 1), 160 (variant 2 = 80 * 2) and 40 (variant 3 = 80 * 0.5)
		final PriceRangeForSale range = prices.getPriceRangeForSale(
			CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC
		).orElseThrow();

		// lowest is the selling price (cheapest variant)
		assertEquals(range.priceForSale(), range.lowestPrice());
		assertEquals(3, (int) range.lowestPrice().innerRecordId());
		assertEquals(0, range.lowestPrice().priceWithoutTax().compareTo(new BigDecimal("40.0")));
		// highest is the most expensive variant's selling price
		assertEquals(2, (int) range.highestPrice().innerRecordId());
		assertEquals(0, range.highestPrice().priceWithoutTax().compareTo(new BigDecimal("160")));
	}

	/**
	 * Verifies that under {@link PriceInnerRecordHandling#SUM} the lowest and highest prices are real component
	 * prices (cheapest and most expensive per-inner-record selling component), while the selling price itself is
	 * the cumulated sum across all components.
	 */
	@Test
	@DisplayName("Range for SUM exposes component bounds while selling price stays cumulated")
	void shouldReturnPriceRangeForSaleForSumStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
					createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
				)
			),
			PriceInnerRecordHandling.SUM,
			true
		);

		final PriceRangeForSale range = prices.getPriceRangeForSale(
			CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC
		).orElseThrow();

		// LOGGED_ONLY price tier — components are 80, 160, 40 → sum = 280
		assertInstanceOf(CumulatedPrice.class, range.priceForSale());
		assertEquals(0, range.priceForSale().priceWithoutTax().compareTo(new BigDecimal("280.0")));
		assertEquals(3, (int) range.lowestPrice().innerRecordId());
		assertEquals(0, range.lowestPrice().priceWithoutTax().compareTo(new BigDecimal("40.0")));
		assertEquals(2, (int) range.highestPrice().innerRecordId());
		assertEquals(0, range.highestPrice().priceWithoutTax().compareTo(new BigDecimal("160")));
	}

	/**
	 * Verifies that when filters eliminate every candidate, all `getPriceRangeForSale*` methods return
	 * {@link Optional#empty()} — including under each inner-record handling strategy.
	 */
	@Test
	@DisplayName("Range returns empty when filter eliminates everything")
	void shouldReturnEmptyRangeWhenNothingMatches() {
		// NONE: ask for GBP that doesn't exist anywhere
		final PricesContract pricesNone = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.NONE,
			true
		);
		assertTrue(pricesNone.getPriceRangeForSale(GBP, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC).isEmpty());

		// LOWEST_PRICE: same — nothing matches GBP
		final PricesContract pricesLowest = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2"))
				)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);
		assertTrue(pricesLowest.getPriceRangeForSale(GBP, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC).isEmpty());

		// SUM: only sellable price tier with no matches at all
		final PricesContract pricesSum = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				ArrayUtils.mergeArrays(
					createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
					createStandardPriceSetWithMultiplier(2, new BigDecimal("2"))
				)
			),
			PriceInnerRecordHandling.SUM,
			true
		);
		// REFERENCE alone leaves no sellable (indexed) candidate at all
		assertTrue(pricesSum.getPriceRangeForSale(CZK, MOMENT_2020, REFERENCE).isEmpty());
	}

	/**
	 * Verifies parity between the new range/accompanying-price API and the existing
	 * {@link PricesContract#getPriceForSaleWithAccompanyingPrices(Currency, OffsetDateTime, String[], AccompanyingPrice[])}
	 * — for identical inputs the accompanying-price map and the resolved selling price must match. This is the
	 * regression guard against future divergence between the two code paths.
	 */
	@Test
	@DisplayName("Accompanying-price parity between range and non-range APIs (all strategies)")
	void shouldReturnSameAccompanyingPricesAsLegacyApi() {
		final AccompanyingPrice[] requested = new AccompanyingPrice[]{
			new AccompanyingPrice("p1", REFERENCE),
			new AccompanyingPrice("p2", REFERENCE, VIP),
			new AccompanyingPrice("p3", LOGGED_ONLY, VIP),
			new AccompanyingPrice("p", VIP)
		};
		// NONE
		assertAccompanyingPriceParity(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)),
				PriceInnerRecordHandling.NONE,
				true
			),
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC}, requested
		);
		// LOWEST_PRICE
		assertAccompanyingPriceParity(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					ArrayUtils.mergeArrays(
						createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
						createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
						createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
					)
				),
				PriceInnerRecordHandling.LOWEST_PRICE,
				true
			),
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC}, requested
		);
		// SUM
		assertAccompanyingPriceParity(
			new Prices(
				PRODUCT_SCHEMA,
				1,
				Arrays.asList(
					ArrayUtils.mergeArrays(
						createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
						createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
						createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
					)
				),
				PriceInnerRecordHandling.SUM,
				true
			),
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC}, requested
		);
	}

	/**
	 * Direct-test the public shared accompanying-price helper
	 * {@link PricesContract#calculateAccompanyingPrices} for all three strategies. This is the regression guard
	 * that the per-strategy handling did not silently re-diverge after the de-duplication rewrite.
	 */
	@Test
	@DisplayName("Shared calculateAccompanyingPrices helper handles all three strategies consistently")
	void shouldExerciseSharedCalculateAccompanyingPricesHelper() {
		final AccompanyingPrice[] requested = new AccompanyingPrice[]{
			new AccompanyingPrice("p1", REFERENCE),
			new AccompanyingPrice("p3", LOGGED_ONLY, VIP)
		};

		// NONE — accompanying lookup over the whole entity-prices set
		final List<PriceContract> noneSet = Arrays.asList(createStandardPriceSetWithMultiplier(null, BigDecimal.ONE));
		final PriceContract noneSelling = PricesContract.computePriceForSale(
			noneSet, PriceInnerRecordHandling.NONE,
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
			java.util.Objects::nonNull
		).orElseThrow();
		final Map<String, Optional<PriceContract>> noneAcc = PricesContract.calculateAccompanyingPrices(
			noneSelling, noneSet, PriceInnerRecordHandling.NONE, CZK, MOMENT_2020, requested
		);
		assertEquals(2, noneAcc.size());
		assertEquals(7, noneAcc.get("p1").orElseThrow().priceId());
		assertEquals(3, noneAcc.get("p3").orElseThrow().priceId());

		// LOWEST_PRICE — accompanying restricted to the same inner record as the selling price
		final List<PriceContract> lowestSet = Arrays.asList(
			ArrayUtils.mergeArrays(
				createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
				createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
				createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
			)
		);
		final PriceContract lowestSelling = PricesContract.computePriceForSale(
			lowestSet, PriceInnerRecordHandling.LOWEST_PRICE,
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
			java.util.Objects::nonNull
		).orElseThrow();
		final Map<String, Optional<PriceContract>> lowestAcc = PricesContract.calculateAccompanyingPrices(
			lowestSelling, lowestSet, PriceInnerRecordHandling.LOWEST_PRICE, CZK, MOMENT_2020, requested
		);
		assertEquals(2, lowestAcc.size());
		// inner record 3 is the cheapest, so accompanying prices must come from inner record 3
		assertEquals(combineIntoId(3, 7), lowestAcc.get("p1").orElseThrow().priceId());
		assertEquals(combineIntoId(3, 3), lowestAcc.get("p3").orElseThrow().priceId());

		// SUM — accompanying summed across components, matching the existing behaviour for SUM strategy
		final PriceContract sumSelling = PricesContract.computePriceForSale(
			lowestSet, PriceInnerRecordHandling.SUM,
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
			java.util.Objects::nonNull
		).orElseThrow();
		final Map<String, Optional<PriceContract>> sumAcc = PricesContract.calculateAccompanyingPrices(
			sumSelling, lowestSet, PriceInnerRecordHandling.SUM, CZK, MOMENT_2020, requested
		);
		assertEquals(2, sumAcc.size());
		// REFERENCE summed over all inner records: 140 + 280 + 70 = 490
		assertEquals(new BigDecimal("490.0"), sumAcc.get("p1").orElseThrow().priceWithoutTax());
		// LOGGED_ONLY summed: 80 + 160 + 40 = 280
		assertEquals(new BigDecimal("280.0"), sumAcc.get("p3").orElseThrow().priceWithoutTax());
	}

	/**
	 * Regression guard for the LOWEST_PRICE accompanying-price helper: when the caller supplies an entity-prices
	 * collection that mixes currencies (the realistic case for a multi-currency catalogue), the chosen accompanying
	 * price must match the requested `currency`. Without the currency / validity gate added to
	 * `filterCandidatesByInnerRecordRelation`, the LOWEST_PRICE branch was free to pick a foreign-currency price
	 * that happened to share the selling price's `innerRecordId` and hit a higher-priority price list.
	 */
	@Test
	@DisplayName("LOWEST_PRICE accompanying-price helper filters foreign-currency candidates")
	void shouldRejectForeignCurrencyAccompanyingPriceUnderLowestPriceStrategy() {
		// Inner record 1 carries the cheapest CZK basket; the standard set ships CZK and EUR variants for every
		// (priceList, innerRecord) combination — exactly the layout that exposed the missing currency filter.
		final List<PriceContract> mixedCurrencySet = Arrays.asList(
			ArrayUtils.mergeArrays(
				createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
				createStandardPriceSetWithMultiplier(2, new BigDecimal("2"))
			)
		);

		final PriceContract czkSelling = PricesContract.computePriceForSale(
			mixedCurrencySet, PriceInnerRecordHandling.LOWEST_PRICE,
			CZK, MOMENT_2020, new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
			Objects::nonNull
		).orElseThrow();
		assertEquals(CZK, czkSelling.currency(), "selling price must be in requested currency");

		final Map<String, Optional<PriceContract>> accompanying = PricesContract.calculateAccompanyingPrices(
			czkSelling, mixedCurrencySet, PriceInnerRecordHandling.LOWEST_PRICE,
			CZK, MOMENT_2020,
			new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)}
		);

		final PriceContract acc = accompanying.get("ref").orElseThrow(
			() -> new AssertionError("accompanying REFERENCE price must be selectable")
		);
		assertEquals(CZK, acc.currency(),
			"accompanying price must honour the requested currency, not leak in EUR siblings");
	}

	/**
	 * Discount references must be indexed and match the original inner id, even when the selling map uses key zero.
	 */
	@Test
	@DisplayName("uses indexed exact-id references and fills missing mixed-VAT components from the sale")
	void shouldUseSellingComponentWhenAnIndexedExactReferenceIsMissing() {
		final PriceContract zeroVat = new Price(
			new PriceKey(1, BASIC, CZK), null, new BigDecimal("5.005"), BigDecimal.ZERO,
			new BigDecimal("5.005"), null, true
		);
		final PriceContract standardVat = new Price(
			new PriceKey(2, BASIC, CZK), 2, new BigDecimal("7.005"), new BigDecimal("21"),
			new BigDecimal("8.47605"), null, true
		);
		final PriceContract unindexed = new Price(
			new PriceKey(3, REFERENCE, CZK), null, new BigDecimal("6"), BigDecimal.ZERO,
			new BigDecimal("6"), null, false
		);
		final PriceContract mismatched = new Price(
			new PriceKey(4, REFERENCE, CZK), 3, new BigDecimal("7"), BigDecimal.ZERO,
			new BigDecimal("7"), null, true
		);
		final PriceContract indexed = new Price(
			new PriceKey(5, REFERENCE, CZK), 2, new BigDecimal("8.005"), new BigDecimal("21"),
			new BigDecimal("9.68605"), null, true
		);

		final SumPriceForDiscount discount = PricesContract.computeSumPriceForDiscount(
			List.of(zeroVat, standardVat, unindexed, mismatched, indexed), CZK, null,
			new String[]{BASIC}, Map.of(REFERENCE, 0), QueryPriceMode.WITH_TAX, 2
		);
		assertNotNull(discount);
		assertEquals(Map.of(0, zeroVat, 2, standardVat), discount.sellingComponents());
		assertEquals(List.of(zeroVat, indexed), discount.referenceComponents());
		assertEquals(
			1349, PricePredicate.toIndexedPrice(discount.sellingComponents().values(), 2, QueryPriceMode.WITH_TAX)
		);
		assertEquals(1470, PricePredicate.toIndexedPrice(discount.referenceComponents(), 2, QueryPriceMode.WITH_TAX));
		assertEquals(
			1302, PricePredicate.toIndexedPrice(discount.referenceComponents(), 2, QueryPriceMode.WITHOUT_TAX)
		);
	}

	/**
	 * Regression guard for the SUM accompanying-price helper: when several prices share the same
	 * `(innerRecord, priceList)` and `atTheMoment` is `null` (so multiple non-overlapping validities all pass
	 * the validity gate), the per-bucket map must pick the winner deterministically. Before the fix, the raw
	 * `Map.put` overwrote silently, so the result depended on iteration order and could change between runs.
	 * The fix uses `merge` with the existing `isBetterByPriceIdThenInner` tie-break (lower priceId wins).
	 */
	@Test
	@DisplayName("SUM accompanying-price helper is deterministic on duplicate (innerRecord, priceList) entries")
	void shouldDeterministicallyPickAccompanyingPriceWhenDuplicateInnerListEntriesExist() {
		// Build two prices for inner record 1 / REFERENCE / CZK with non-overlapping validity ranges. With
		// `atTheMoment == null` both are considered valid, so the SUM accompanying-price map collides on
		// `(1, REFERENCE)` and the deterministic tie-break (lower priceId) must pick price 200 over 201.
		final DateTimeRange firstHalf = DateTimeRange.between(
			LocalDateTime.of(2010, 1, 1, 0, 0, 0, 0),
			LocalDateTime.of(2010, 6, 30, 23, 59, 59, 0),
			ZoneOffset.UTC
		);
		final DateTimeRange secondHalf = DateTimeRange.between(
			LocalDateTime.of(2010, 7, 1, 0, 0, 0, 0),
			LocalDateTime.of(2010, 12, 31, 23, 59, 59, 0),
			ZoneOffset.UTC
		);
		final List<PriceContract> entityPrices = Arrays.asList(
			// non-colliding base set — needed so SUM has a selling price
			new Price(new PriceKey(1, BASIC, CZK), 1, new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true),
			new Price(new PriceKey(2, BASIC, CZK), 2, new BigDecimal("200"), new BigDecimal("21"), new BigDecimal("242"), null, true),
			// the colliding pair — same (innerRecord 1, REFERENCE, CZK), distinct priceIds, distinct validities
			new Price(new PriceKey(200, REFERENCE, CZK), 1, new BigDecimal("140"), new BigDecimal("21"), new BigDecimal("169.4"), firstHalf, false),
			new Price(new PriceKey(201, REFERENCE, CZK), 1, new BigDecimal("180"), new BigDecimal("21"), new BigDecimal("217.8"), secondHalf, false)
		);

		final PriceContract sumSelling = PricesContract.computePriceForSale(
			entityPrices, PriceInnerRecordHandling.SUM,
			CZK, null, new String[]{REFERENCE, BASIC},
			Objects::nonNull
		).orElseThrow();

		// repeat the resolution with a reshuffled input — the deterministic tie-break must yield the same
		// accompanying price regardless of iteration order
		final List<PriceContract> shuffled = Arrays.asList(
			entityPrices.get(3), entityPrices.get(0), entityPrices.get(2), entityPrices.get(1)
		);

		final AccompanyingPrice[] requested = new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)};
		final Map<String, Optional<PriceContract>> a = PricesContract.calculateAccompanyingPrices(
			sumSelling, entityPrices, PriceInnerRecordHandling.SUM, CZK, null, requested
		);
		final Map<String, Optional<PriceContract>> b = PricesContract.calculateAccompanyingPrices(
			sumSelling, shuffled, PriceInnerRecordHandling.SUM, CZK, null, requested
		);

		final BigDecimal aRef = a.get("ref").orElseThrow().priceWithoutTax();
		final BigDecimal bRef = b.get("ref").orElseThrow().priceWithoutTax();
		assertEquals(aRef, bRef, "accompanying price must be deterministic across input orderings");
	}

	/**
	 * Verifies that `computePriceRangeForSale` rejects the `UNKNOWN` strategy with `GenericEvitaInternalError`,
	 * matching the behaviour of `computePriceForSale` and `calculateAccompanyingPrices`. The `UNKNOWN` value is a
	 * sentinel used during deserialization and must never reach the price-resolution path.
	 */
	@Test
	@DisplayName("computePriceRangeForSale throws on UNKNOWN inner-record handling")
	void shouldThrowInternalErrorWhenComputingRangeWithUnknownInnerRecordHandling() {
		final List<PriceContract> entityPrices = Arrays.asList(
			createStandardPriceSetWithMultiplier(null, BigDecimal.ONE)
		);

		final GenericEvitaInternalError thrown = assertThrows(
			GenericEvitaInternalError.class,
			() -> PricesContract.computePriceRangeForSale(
				entityPrices,
				PriceInnerRecordHandling.UNKNOWN,
				CZK,
				MOMENT_2020,
				new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
				Objects::nonNull
			)
		);

		// the public message hints at the offending strategy so users can locate the corrupted entity
		assertNotNull(thrown.getMessage());
		assertTrue(
			thrown.getMessage().contains("UNKNOWN"),
			"Error message should mention UNKNOWN strategy, was: " + thrown.getMessage()
		);
	}

	/**
	 * Verifies that `calculateAccompanyingPrices` short-circuits to `Collections.emptyMap()` for every strategy
	 * when the caller passes `NO_ACCOMPANYING_PRICES`. The empty-map contract must hold across NONE / LOWEST_PRICE
	 * / SUM so that the no-accompanying-price fast path stays allocation-free regardless of strategy.
	 */
	@ParameterizedTest
	@EnumSource(value = PriceInnerRecordHandling.class, names = {"NONE", "LOWEST_PRICE", "SUM"})
	@DisplayName("calculateAccompanyingPrices returns empty map when no accompanying prices requested")
	void shouldReturnEmptyMapWhenNoAccompanyingPricesRequested(
		@Nonnull final PriceInnerRecordHandling strategy
	) {
		// build a price set rich enough to produce a selling price under any of the three strategies
		final List<PriceContract> entityPrices = Arrays.asList(
			ArrayUtils.mergeArrays(
				createStandardPriceSetWithMultiplier(1, BigDecimal.ONE),
				createStandardPriceSetWithMultiplier(2, new BigDecimal("2")),
				createStandardPriceSetWithMultiplier(3, new BigDecimal("0.5"))
			)
		);
		final PriceContract sellingPrice = PricesContract.computePriceForSale(
			entityPrices, strategy, CZK, MOMENT_2020,
			new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC}, Objects::nonNull
		).orElseThrow();

		final Map<String, Optional<PriceContract>> result = PricesContract.calculateAccompanyingPrices(
			sellingPrice, entityPrices, strategy, CZK, MOMENT_2020,
			PricesContract.NO_ACCOMPANYING_PRICES
		);

		assertTrue(result.isEmpty(), "no-accompanying-prices fast path must produce an empty map");
		// instance equality with Collections.emptyMap() guards the allocation-free fast path
		assertSame(
			Collections.emptyMap(),
			result,
			"fast path should return Collections.emptyMap() singleton, not an allocated empty map"
		);
	}

	/**
	 * Documents the LOWEST_PRICE collapse — when only a single inner record matches the filter, the resulting
	 * range degenerates so that `lowestPrice()` and `highestPrice()` reference the same price. The selling price
	 * coincides with both bounds since LOWEST_PRICE selects the cheapest variant directly.
	 */
	@Test
	@DisplayName("LOWEST_PRICE range collapses to a single point when only one inner record matches")
	void shouldCollapseRangeWhenLowestPriceStrategyHasSingleInnerRecord() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(7, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		final PriceRangeForSale range = prices.getPriceRangeForSale(
			CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC
		).orElseThrow();

		// with one inner record, lowest, highest and selling price must all be the same instance
		assertEquals(range.priceForSale(), range.lowestPrice());
		assertEquals(range.priceForSale(), range.highestPrice());
		assertEquals(range.lowestPrice(), range.highestPrice());
		// inner record id is preserved on the bound prices
		assertEquals(7, (int) range.lowestPrice().innerRecordId());
		assertEquals(7, (int) range.highestPrice().innerRecordId());
	}

	/**
	 * Documents the SUM degenerate case — even with a single inner record the SUM strategy still wraps the
	 * selling price into a `CumulatedPrice`, while the lowest / highest bounds collapse onto the only component.
	 * Guards against a future "skip wrapping when there is only one component" optimisation breaking the
	 * uniform SUM contract.
	 */
	@Test
	@DisplayName("SUM range exposes a CumulatedPrice and collapsed bounds for a single inner record")
	void shouldComputeRangeWhenSumStrategyHasSingleInnerRecord() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				createStandardPriceSetWithMultiplier(4, BigDecimal.ONE)
			),
			PriceInnerRecordHandling.SUM,
			true
		);

		final PriceRangeForSale range = prices.getPriceRangeForSale(
			CZK, MOMENT_2020, REFERENCE, VIP, LOGGED_ONLY, BASIC
		).orElseThrow();

		// the selling price must remain a CumulatedPrice — the SUM contract is wrapper-uniform regardless
		// of how many components participate
		assertInstanceOf(
			CumulatedPrice.class, range.priceForSale(),
			"SUM strategy must always wrap the selling price into a CumulatedPrice"
		);
		// LOGGED_ONLY price tier (without VAT = 80) is the only sellable price for inner record 4
		assertEquals(0, range.priceForSale().priceWithoutTax().compareTo(new BigDecimal("80")));
		// with one inner record, the bounds collapse — and reference the underlying component price
		assertEquals(0, range.lowestPrice().priceWithoutTax().compareTo(new BigDecimal("80")));
		assertEquals(0, range.highestPrice().priceWithoutTax().compareTo(new BigDecimal("80")));
		assertEquals(4, (int) range.lowestPrice().innerRecordId());
		assertEquals(4, (int) range.highestPrice().innerRecordId());
	}

	/**
	 * Verifies that under LOWEST_PRICE a `null` inner record id and a numbered inner record id are treated as
	 * distinct buckets: the cheapest per-bucket candidate becomes `lowestPrice`, the most expensive becomes
	 * `highestPrice`. The explicit `0` inner record id is rejected at the builder layer (see
	 * {@link InitialPricesBuilder#assertInnerRecordIdValid}), so no risk of conflation with the synthetic
	 * `null`-bucket key remains.
	 */
	@Test
	@DisplayName("LOWEST_PRICE keeps null and numbered innerRecordId in distinct buckets")
	void shouldKeepNullAndNumberedInnerRecordIdInDistinctBucketsUnderLowestPriceStrategy() {
		final PricesContract prices = new Prices(
			PRODUCT_SCHEMA,
			1,
			Arrays.asList(
				new Price(new PriceKey(1, BASIC, CZK), null,
					new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true),
				new Price(new PriceKey(combineIntoId(1, 1), BASIC, CZK), 1,
					new BigDecimal("200"), new BigDecimal("21"), new BigDecimal("242"), null, true)
			),
			PriceInnerRecordHandling.LOWEST_PRICE,
			true
		);

		final PriceRangeForSale range = prices.getPriceRangeForSale(
			CZK, null, BASIC
		).orElseThrow();

		// the null-bucket candidate (100 / 121) is the cheapest, the numbered bucket (200 / 242) is the most expensive
		assertEquals(0, range.lowestPrice().priceWithoutTax().compareTo(new BigDecimal("100")));
		assertNull(range.lowestPrice().innerRecordId());
		assertEquals(0, range.highestPrice().priceWithoutTax().compareTo(new BigDecimal("200")));
		assertEquals(1, (int) range.highestPrice().innerRecordId());
	}

	/**
	 * Verifies that under LOWEST_PRICE the supplied `filterPredicate` only constrains the SELLING price
	 * (== `lowestPrice` under this strategy), never the upper bound of the resulting range. The range
	 * bounds describe the real catalogue spread and must remain pinned to actual indexed inner-record
	 * candidates; clipping `highestPrice` by a predicate aimed at the selling price would misrepresent
	 * the underlying catalogue.
	 *
	 * Three inner records with multipliers 0.5 / 1 / 2 yield LOGGED_ONLY selling-price candidates of
	 * 48.4 / 96.8 / 193.6 with-tax. A predicate rejecting anything above 100 with-tax excludes the
	 * variant-3 candidate from the selling-price slot, but the variant-3 candidate (193.6) must still
	 * be the `highestPrice` because it is the most expensive real per-inner-record candidate.
	 */
	@Test
	@DisplayName("LOWEST_PRICE filterPredicate constrains only selling price, not range bounds")
	void shouldNotConstrainRangeHighestPriceWithFilterPredicate() {
		final List<PriceContract> entityPrices = Arrays.asList(
			ArrayUtils.mergeArrays(
				createStandardPriceSetWithMultiplier(1, new BigDecimal("0.5")),
				createStandardPriceSetWithMultiplier(2, BigDecimal.ONE),
				createStandardPriceSetWithMultiplier(3, new BigDecimal("2"))
			)
		);

		// reject anything more expensive than 100 with-tax — this excludes the variant-3 LOGGED_ONLY
		// candidate (priceWithTax = 96.8 * 2 = 193.6) but spares variants 1 and 2
		final java.util.function.Predicate<PriceContract> filterPredicate = price ->
			price.priceWithTax().compareTo(new BigDecimal("100")) <= 0;

		final PriceRangeForSale range = PricesContract.computePriceRangeForSale(
			entityPrices,
			PriceInnerRecordHandling.LOWEST_PRICE,
			CZK, MOMENT_2020,
			new String[]{REFERENCE, VIP, LOGGED_ONLY, BASIC},
			filterPredicate
		).orElseThrow();

		// Variant-1 selling price (LOGGED_ONLY priceWithTax = 96.8 * 0.5 = 48.4) is the cheapest predicate-
		// passing candidate and becomes both the selling price and the lowest range bound
		assertEquals(0, range.lowestPrice().priceWithTax().compareTo(new BigDecimal("48.400")));
		assertEquals(1, (int) range.lowestPrice().innerRecordId());
		// Variant-3 candidate (priceWithTax = 193.6) is the most expensive real per-inner-record candidate
		// and remains the `highestPrice` even though it would not pass the filterPredicate. The predicate
		// is scoped to the selling price, not to the range bounds.
		assertEquals(0, range.highestPrice().priceWithTax().compareTo(new BigDecimal("193.600")));
		assertEquals(3, (int) range.highestPrice().innerRecordId());
	}

	/**
	 * Verifies the deterministic LOWEST_PRICE tie-break order: when two inner records resolve to the
	 * same `priceWithTax`, the candidate with the lower `priceId` wins (then by lower `innerRecordId`,
	 * with `null` sorting before non-null). The order is independent of input iteration — swapping
	 * the order of `entityPrices` produces the same winner.
	 *
	 * Concretely: with two inner records `5` and `9` priced identically at `121` with-tax, the
	 * candidate with the lower `priceId` (inner record `5`, since `combineIntoId(5, 1)` < `combineIntoId(9, 2)`)
	 * always wins, regardless of which one appears first in `entityPrices`.
	 */
	@Test
	@DisplayName("LOWEST_PRICE breaks priceWithTax ties by lower priceId deterministically")
	void shouldBreakLowestPriceTieByLowestPriceId() {
		// two inner records (5 and 9) with identical priceWithTax = 121 in BASIC list — distinct price ids
		final Price price5 = new Price(new PriceKey(combineIntoId(5, 1), BASIC, CZK), 5,
			new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true);
		final Price price9 = new Price(new PriceKey(combineIntoId(9, 2), BASIC, CZK), 9,
			new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true);

		// natural order: inner 5 first, inner 9 second
		final PricesContract pricesNatural = new Prices(
			PRODUCT_SCHEMA, 1, Arrays.asList(price5, price9), PriceInnerRecordHandling.LOWEST_PRICE, true
		);
		final PriceRangeForSale rangeNatural = pricesNatural.getPriceRangeForSale(
			CZK, null, BASIC
		).orElseThrow();

		// reversed order: inner 9 first, inner 5 second — the deterministic tie-break must still pick
		// the same winner (lower priceId)
		final PricesContract pricesReversed = new Prices(
			PRODUCT_SCHEMA, 1, Arrays.asList(price9, price5), PriceInnerRecordHandling.LOWEST_PRICE, true
		);
		final PriceRangeForSale rangeReversed = pricesReversed.getPriceRangeForSale(
			CZK, null, BASIC
		).orElseThrow();

		// inner record 5 wins the selling price assignment in BOTH orderings — its priceId
		// (combineIntoId(5, 1)) is lower than inner record 9's priceId (combineIntoId(9, 2))
		assertEquals(combineIntoId(5, 1), rangeNatural.priceForSale().priceId());
		assertEquals(5, (int) rangeNatural.priceForSale().innerRecordId());
		assertEquals(combineIntoId(5, 1), rangeNatural.lowestPrice().priceId());

		assertEquals(combineIntoId(5, 1), rangeReversed.priceForSale().priceId());
		assertEquals(5, (int) rangeReversed.priceForSale().innerRecordId());
		assertEquals(combineIntoId(5, 1), rangeReversed.lowestPrice().priceId());

		// the highestPrice is also subject to tie-break — under tie, the lower priceId still wins
		// (a single representative candidate is chosen deterministically for the upper bound as well)
		assertEquals(combineIntoId(5, 1), rangeNatural.highestPrice().priceId());
		assertEquals(combineIntoId(5, 1), rangeReversed.highestPrice().priceId());
	}

	/**
	 * Two inner records tie on the amount without tax and on the price id: price 1 of the basic price list has no
	 * inner record (100 without tax, 121 with tax), price 1 of the VIP price list belongs to inner record 1 (100
	 * without tax, 110 with tax). The price index represents a missing inner record id by `0` and lets the lower inner
	 * record id win such a tie, so the price without inner record sells the entity, whatever order its prices come in.
	 * The entity puts a missing inner record id before every other one, which is the same order because a price
	 * accepts no inner record id below `1`.
	 */
	@Test
	@DisplayName("LOWEST_PRICE breaks a tie of a missing and a present inner record id as the price index does")
	void shouldBreakTieOfMissingAndPresentInnerRecordIdAsPriceIndexDoes() {
		final Price withoutInnerRecord = new Price(
			new PriceKey(1, BASIC, EUR), null,
			new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), null, true
		);
		final Price ofInnerRecord = new Price(
			new PriceKey(1, VIP, EUR), 1,
			new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("110"), null, true
		);

		assertAll(
			() -> assertNull(
				PricesContract.computePriceForSale(
					List.of(withoutInnerRecord, ofInnerRecord), PriceInnerRecordHandling.LOWEST_PRICE,
					EUR, null, new String[]{BASIC, VIP}, Objects::nonNull, QueryPriceMode.WITHOUT_TAX
				).orElseThrow().innerRecordId()
			),
			() -> assertNull(
				PricesContract.computePriceForSale(
					List.of(ofInnerRecord, withoutInnerRecord), PriceInnerRecordHandling.LOWEST_PRICE,
					EUR, null, new String[]{BASIC, VIP}, Objects::nonNull, QueryPriceMode.WITHOUT_TAX
				).orElseThrow().innerRecordId()
			),
			() -> assertThrows(
				EvitaInvalidUsageException.class,
				() -> new Price(
					new PriceKey(2, VIP, EUR), -1,
					new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("110"), null, true
				)
			)
		);
	}

	/**
	 * The tie rule the entity and the engine share: the lower price id wins, then the lower inner record id, where `0`
	 * stands for a price without inner record and wins against any positive inner record id of the same price id.
	 * Equal ids are no win, so the incumbent stays.
	 *
	 * @param candidatePriceId       price id of the price examined now
	 * @param candidateInnerRecordId inner record id of the price examined now, `0` when it has none
	 * @param currentPriceId         price id of the price selected so far
	 * @param currentInnerRecordId   inner record id of the price selected so far, `0` when it has none
	 * @param expected               whether the price examined now takes the place of the price selected so far
	 */
	@ParameterizedTest(name = "price {0} inner record {1} against price {2} inner record {3}: {4}")
	@CsvSource({
		"1, 5, 2, 1, true",
		"2, 1, 1, 5, false",
		"3, 1, 3, 2, true",
		"3, 2, 3, 1, false",
		"3, 0, 3, 1, true",
		"3, 1, 3, 0, false",
		"3, 0, 3, 0, false",
		"3, 4, 3, 4, false"
	})
	@DisplayName("should break a tie by the lower price id, then the lower inner record id, a missing one first")
	void shouldBreakTieByPriceIdThenInnerRecordId(
		int candidatePriceId,
		int candidateInnerRecordId,
		int currentPriceId,
		int currentInnerRecordId,
		boolean expected
	) {
		assertEquals(
			expected,
			PricesContract.isBetterByPriceIdThenInnerRecordId(
				candidatePriceId, candidateInnerRecordId, currentPriceId, currentInnerRecordId
			)
		);
	}

	/**
	 * Several prices of one inner record in one price list are all candidates when no moment is given, because their
	 * validity is ignored then. Every selection among them picks the cheapest price without tax, a tie going to the
	 * lower price id - the rule the price index applies when it pre-selects a price per inner record. Each test reaches
	 * a different place of the selection through a different public method.
	 */
	@Nested
	@DisplayName("Selection among several prices of one inner record in one price list")
	class SelectionWithinPriceList {
		private static final DateTimeRange FIRST_HALF_OF_2010 = DateTimeRange.between(
			LocalDateTime.of(2010, 1, 1, 0, 0, 0, 0),
			LocalDateTime.of(2010, 6, 30, 23, 59, 59, 0),
			ZoneOffset.UTC
		);
		private static final DateTimeRange SECOND_HALF_OF_2010 = DateTimeRange.between(
			LocalDateTime.of(2010, 7, 1, 0, 0, 0, 0),
			LocalDateTime.of(2010, 12, 31, 23, 59, 59, 0),
			ZoneOffset.UTC
		);

		/**
		 * Creates a price without tax, so its amount with tax equals its amount without tax.
		 *
		 * @param priceId       id of the price
		 * @param priceList     price list of the price
		 * @param innerRecordId inner record of the price, `null` for none
		 * @param amount        amount of the price
		 * @param validity      validity of the price, `null` for a price valid at any moment
		 * @param indexed       whether the price is indexed
		 * @return the price
		 */
		@Nonnull
		private static PriceContract price(
			int priceId,
			@Nonnull String priceList,
			@Nullable Integer innerRecordId,
			@Nonnull String amount,
			@Nullable DateTimeRange validity,
			boolean indexed
		) {
			return price(priceId, priceList, innerRecordId, amount, "0", validity, indexed);
		}

		/**
		 * Creates a price with the passed tax rate. The competing prices of the fixtures order one way without tax and
		 * the other way with tax, so that a selection comparing the wrong amount picks the other price.
		 *
		 * @param priceId       id of the price
		 * @param priceList     price list of the price
		 * @param innerRecordId inner record of the price, `null` for none
		 * @param amount        amount of the price without tax
		 * @param taxRate       tax rate of the price in percent
		 * @param validity      validity of the price, `null` for a price valid at any moment
		 * @param indexed       whether the price is indexed
		 * @return the price
		 */
		@Nonnull
		private static PriceContract price(
			int priceId,
			@Nonnull String priceList,
			@Nullable Integer innerRecordId,
			@Nonnull String amount,
			@Nonnull String taxRate,
			@Nullable DateTimeRange validity,
			boolean indexed
		) {
			final BigDecimal value = new BigDecimal(amount);
			final BigDecimal rate = new BigDecimal(taxRate);
			final BigDecimal valueWithTax = value.add(value.multiply(rate).movePointLeft(2));
			return new Price(
				new PriceKey(priceId, priceList, CZK), innerRecordId, value, rate, valueWithTax, validity, indexed
			);
		}

		/**
		 * Returns prices of inner record 1 selling for 110 at 10 % - 121 with tax - (price 1) and for 100 at 25 % -
		 * 125 with tax - (price 2) in different halves of the year 2010, and of inner record 2 selling for 150 without
		 * tax (price 3).
		 *
		 * @return the prices
		 */
		@Nonnull
		private static List<PriceContract> innerRecordWithTwoSellingPrices() {
			return Arrays.asList(
				price(1, BASIC, 1, "110", "10", FIRST_HALF_OF_2010, true),
				price(2, BASIC, 1, "100", "25", SECOND_HALF_OF_2010, true),
				price(3, BASIC, 2, "150", null, true)
			);
		}

		/**
		 * Returns prices of inner record 1 selling for 100 and of inner record 2 selling for 50, both without tax, with
		 * two reference prices of inner record 1 - 300 without tax (price 11) and 250 at 25 %, 312.50 with tax
		 * (price 12) - in different halves of the year 2010 and a reference price of inner record 2 of 60 at 25 %.
		 *
		 * @return the prices
		 */
		@Nonnull
		private static List<PriceContract> innerRecordWithTwoReferencePrices() {
			return Arrays.asList(
				price(1, BASIC, 1, "100", null, true),
				price(3, BASIC, 2, "50", null, true),
				price(11, REFERENCE, 1, "300", FIRST_HALF_OF_2010, false),
				price(12, REFERENCE, 1, "250", "25", SECOND_HALF_OF_2010, false),
				price(13, REFERENCE, 2, "60", "25", null, false)
			);
		}

		@Test
		@DisplayName("should sell the cheapest price of an inner record under the lowest price handling")
		void shouldSellCheapestPriceOfInnerRecordUnderLowestPriceHandling() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1, innerRecordWithTwoSellingPrices(), PriceInnerRecordHandling.LOWEST_PRICE, true
			);
			assertEquals(2, prices.getPriceForSale(CZK, null, BASIC).orElseThrow().priceId());
		}

		@Test
		@DisplayName("should sell the cheapest price of a price list without inner record handling")
		void shouldSellCheapestPriceOfPriceListWithoutInnerRecordHandling() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1,
				Arrays.asList(
					price(1, BASIC, null, "200", FIRST_HALF_OF_2010, true),
					price(2, BASIC, null, "100", SECOND_HALF_OF_2010, true)
				),
				PriceInnerRecordHandling.NONE, true
			);
			assertEquals(2, prices.getPriceForSale(CZK, null, BASIC).orElseThrow().priceId());
		}

		@Test
		@DisplayName("should sum the cheapest price of each inner record under the sum handling")
		void shouldSumCheapestPriceOfEachInnerRecordUnderSumHandling() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1,
				Arrays.asList(
					price(1, BASIC, 1, "110", "10", FIRST_HALF_OF_2010, true),
					price(2, BASIC, 1, "100", "25", SECOND_HALF_OF_2010, true),
					// the parts of a sum must share their tax rate
					price(3, BASIC, 2, "50", "25", null, true)
				),
				PriceInnerRecordHandling.SUM, true
			);
			assertEquals(
				0,
				new BigDecimal("150").compareTo(
					prices.getPriceForSale(CZK, null, BASIC).orElseThrow().priceWithoutTax()
				)
			);
		}

		/**
		 * Unindexed accompanying amounts can exceed the range of an indexed price.
		 */
		@Test
		@DisplayName("selects the lower stored accompanying amount above the integer range")
		void shouldSelectLowerUnindexedReferenceAmount() {
			final PriceContract higher = price(11, REFERENCE, null, "90000000.013", FIRST_HALF_OF_2010, false);
			final PriceContract lower = price(12, REFERENCE, null, "90000000.009", SECOND_HALF_OF_2010, false);
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1, List.of(price(1, BASIC, null, "100", null, true), higher, lower),
				PriceInnerRecordHandling.NONE, true
			);
			final PriceForSaleWithAccompanyingPrices result = prices.getPriceForSaleWithAccompanyingPrices(
				CZK, null, new String[]{BASIC}, new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)}
			).orElseThrow();
			assertSame(lower, result.getAccompanyingPrice("ref").orElseThrow());
		}

		/**
		 * The two reference quotes of inner record 1 tie when rounded to two decimal places, and the higher stored
		 * amount carries the lower price id, so a selection at indexed precision would sum the other quote.
		 */
		@Test
		@DisplayName("sums the lower stored accompanying amount of a bundle component")
		void shouldSumLowerStoredAccompanyingAmountOfBundleComponent() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1,
				List.of(
					price(1, BASIC, 1, "100", null, true),
					price(3, BASIC, 2, "50", null, true),
					price(11, REFERENCE, 1, "1.013", FIRST_HALF_OF_2010, false),
					price(12, REFERENCE, 1, "1.009", SECOND_HALF_OF_2010, false),
					price(13, REFERENCE, 2, "60", null, false)
				),
				PriceInnerRecordHandling.SUM, true
			);

			final PriceContract reference = prices.getPriceForSaleWithAccompanyingPrices(
				CZK, null, new String[]{BASIC}, new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)}
			).orElseThrow().getAccompanyingPrice("ref").orElseThrow();

			assertEquals(0, new BigDecimal("61.009").compareTo(reference.priceWithoutTax()));
		}

		@Test
		@DisplayName("should sum the cheapest accompanying price of each inner record computed with the price for sale")
		void shouldSumCheapestAccompanyingPriceOfEachInnerRecordComputedWithPriceForSale() {
			final PriceForSaleWithAccompanyingPrices result = PricesContract.computePriceForSale(
				innerRecordWithTwoReferencePrices(), PriceInnerRecordHandling.SUM,
				CZK, null, new String[]{BASIC}, Objects::nonNull,
				new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)}
			).orElseThrow();
			assertEquals(
				0,
				new BigDecimal("310").compareTo(result.getAccompanyingPrice("ref").orElseThrow().priceWithoutTax())
			);
		}

		@Test
		@DisplayName("should sum the cheapest accompanying price of each inner record computed separately")
		void shouldSumCheapestAccompanyingPriceOfEachInnerRecordComputedSeparately() {
			final List<PriceContract> entityPrices = innerRecordWithTwoReferencePrices();
			final PriceContract priceForSale = PricesContract.computePriceForSale(
				entityPrices, PriceInnerRecordHandling.SUM, CZK, null, new String[]{BASIC}, Objects::nonNull
			).orElseThrow();
			final Map<String, Optional<PriceContract>> accompanyingPrices = PricesContract.calculateAccompanyingPrices(
				priceForSale, entityPrices, PriceInnerRecordHandling.SUM, CZK, null,
				new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)}
			);
			assertEquals(
				0,
				new BigDecimal("310").compareTo(accompanyingPrices.get("ref").orElseThrow().priceWithoutTax())
			);
		}

		@Test
		@DisplayName("should accompany the price for sale by the cheapest price of its inner record")
		void shouldAccompanyPriceForSaleByCheapestPriceOfItsInnerRecord() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1,
				Arrays.asList(
					price(1, BASIC, 1, "100", null, true),
					price(11, REFERENCE, 1, "300", FIRST_HALF_OF_2010, false),
					price(12, REFERENCE, 1, "250", "25", SECOND_HALF_OF_2010, false)
				),
				PriceInnerRecordHandling.LOWEST_PRICE, true
			);
			final PriceForSaleWithAccompanyingPrices result = prices.getPriceForSaleWithAccompanyingPrices(
				CZK, null, new String[]{BASIC}, new AccompanyingPrice[]{new AccompanyingPrice("ref", REFERENCE)}
			).orElseThrow();
			assertEquals(12, result.getAccompanyingPrice("ref").orElseThrow().priceId());
		}

		@Test
		@DisplayName("should list the cheapest price of each inner record among all prices for sale")
		void shouldListCheapestPriceOfEachInnerRecordAmongAllPricesForSale() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1, innerRecordWithTwoSellingPrices(), PriceInnerRecordHandling.LOWEST_PRICE, true
			);
			final List<PriceContract> allPricesForSale = prices.getAllPricesForSale(CZK, null, BASIC);
			assertEquals(List.of(2, 3), allPricesForSale.stream().map(PriceContract::priceId).toList());
		}

		@Test
		@DisplayName("should test the cheapest price of an inner record against the interval")
		void shouldTestCheapestPriceOfInnerRecordAgainstInterval() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1, innerRecordWithTwoSellingPrices(), PriceInnerRecordHandling.LOWEST_PRICE, true
			);
			assertAll(
				// price 2 stands for inner record 1: 100 without tax, 125 with tax
				() -> assertTrue(
					prices.hasPriceInInterval(
						new BigDecimal("123"), new BigDecimal("127"), QueryPriceMode.WITH_TAX, CZK, null, BASIC
					)
				),
				// only price 1 of inner record 1, which does not stand for it, sells for 110 without tax
				() -> assertFalse(
					prices.hasPriceInInterval(
						new BigDecimal("108"), new BigDecimal("112"), QueryPriceMode.WITHOUT_TAX, CZK, null, BASIC
					)
				)
			);
		}

		@Test
		@DisplayName("should take the first position of a price list named twice")
		void shouldTakeFirstPositionOfPriceListNamedTwice() {
			final PricesContract prices = new Prices(
				PRODUCT_SCHEMA, 1,
				Arrays.asList(
					price(1, VIP, null, "100", null, true),
					price(2, BASIC, null, "200", null, true)
				),
				PriceInnerRecordHandling.NONE, true
			);
			assertEquals(1, prices.getPriceForSale(CZK, null, VIP, BASIC, VIP).orElseThrow().priceId());
		}

	}

	/**
	 * Verifies that the new range API delivers the same accompanying-price map as the legacy API for the same
	 * input and exposes the same selling price.
	 */
	private static void assertAccompanyingPriceParity(
		@Nonnull PricesContract prices,
		@Nonnull Currency currency,
		@Nullable OffsetDateTime moment,
		@Nonnull String[] priceLists,
		@Nonnull AccompanyingPrice[] accompanyingPrices
	) {
		final PriceForSaleWithAccompanyingPrices legacy = prices.getPriceForSaleWithAccompanyingPrices(
			currency, moment, priceLists, accompanyingPrices
		).orElseThrow();
		final PriceRangeForSaleWithAccompanyingPrices range = prices.getPriceRangeForSaleWithAccompanyingPrices(
			currency, moment, priceLists, accompanyingPrices
		).orElseThrow();
		assertEquals(legacy.priceForSale(), range.priceRange().priceForSale());
		assertEquals(legacy.accompanyingPrices(), range.accompanyingPrices());
	}

}
