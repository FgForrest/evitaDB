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

package io.evitadb.core.query.algebra.price.predicate;

import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.structure.Price;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.NumberUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the conversion of stored prices against the conversion used by the price index.
 */
@Tag(ENGINE)
@Tag(PRICE)
@DisplayName("Indexed price conversion")
class PricePredicateIndexedPriceTest {
	private static final long SEED = 0x5EED_2026L;
	private static final int RANDOM_CASES = 100_000;
	private static final PriceKey PRICE_KEY = new PriceKey(1, "basic", Currency.getInstance("USD"));

	/**
	 * Compares random and boundary amounts for the selected price mode and checks that both paths accept cases.
	 *
	 * @param mode the price amount to convert
	 */
	@ParameterizedTest
	@EnumSource(QueryPriceMode.class)
	@DisplayName("matches the index for compact, rounded and out-of-range amounts")
	void shouldMatchIndexConversionForRandomAndBoundaryAmounts(@Nonnull QueryPriceMode mode) {
		final Random random = new Random(SEED);
		int fastPathCases = 0;
		int fallbackCases = 0;
		for (int i = 0; i < RANDOM_CASES; i++) {
			// every place count the conversion shortcut accepts, up to 22
			final int indexedPlaces = random.nextInt(23);
			final int scale = random.nextInt(-2, indexedPlaces + 4);
			final long limit = random.nextBoolean() ? 10_000_000_000L : 1_000_000_000_000L;
			final BigDecimal amount = BigDecimal.valueOf(random.nextLong(1 - limit, limit), scale);
			if (assertMatchesIndexConversion(amount, indexedPlaces, mode)) {
				// Successful conversion also proves the scaled amount fits in an int.
				if (scale <= indexedPlaces && amount.precision() <= 10) {
					fastPathCases++;
				} else {
					fallbackCases++;
				}
			}
		}

		assertTrue(fastPathCases > 0, "No fast-path cases for " + mode + " with seed " + SEED);
		assertTrue(fallbackCases > 0, "No successful fallback cases for " + mode + " with seed " + SEED);

		for (final BigDecimal amount : List.of(
			new BigDecimal("12345678.91"),
			BigDecimal.valueOf(Integer.MAX_VALUE, 2),
			BigDecimal.valueOf(Integer.MIN_VALUE, 2),
			BigDecimal.valueOf((long) Integer.MAX_VALUE + 1, 2),
			BigDecimal.valueOf((long) Integer.MIN_VALUE - 1, 2),
			new BigDecimal("12.35"),
			new BigDecimal("12.345"),
			new BigDecimal("-12.345"),
			BigDecimal.valueOf(-12_345, -2)
		)) {
			assertMatchesIndexConversion(amount, 2, mode);
		}
	}

	/**
	 * Compares the converted amount or the range error with the index's conversion.
	 *
	 * @param amount the stored amount in the selected mode
	 * @param indexedPlaces the schema's indexed decimal places
	 * @param mode the price amount to convert
	 * @return whether the amount fit in the index
	 */
	private static boolean assertMatchesIndexConversion(
		@Nonnull BigDecimal amount,
		int indexedPlaces,
		@Nonnull QueryPriceMode mode
	) {
		final Price price = new Price(
			PRICE_KEY, null,
			mode == QueryPriceMode.WITHOUT_TAX ? amount : BigDecimal.ZERO,
			BigDecimal.ZERO,
			mode == QueryPriceMode.WITH_TAX ? amount : BigDecimal.ZERO,
			null, true
		);
		final Supplier<String> description = () ->
			"seed=" + SEED + ", mode=" + mode + ", amount=" + amount + ", indexedPlaces=" + indexedPlaces;
		final int expected;
		try {
			expected = NumberUtils.convertExternalNumberToInt(amount, indexedPlaces);
		} catch (EvitaInvalidUsageException ex) {
			final EvitaInvalidUsageException actual = assertThrows(
				EvitaInvalidUsageException.class,
				() -> PricePredicate.toIndexedPrice(price, indexedPlaces, mode),
				description
			);
			assertEquals(ex.getMessage(), actual.getMessage(), description);
			return false;
		}

		assertEquals(expected, PricePredicate.toIndexedPrice(price, indexedPlaces, mode), description);
		return true;
	}
}
