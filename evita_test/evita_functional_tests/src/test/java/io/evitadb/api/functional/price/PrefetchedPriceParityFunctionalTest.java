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

package io.evitadb.api.functional.price;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.PriceValidIn;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.CumulatedPrice;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.extraResult.PriceHistogram;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;
import java.util.stream.Stream;

import static io.evitadb.api.functional.price.PrefetchedBundlePriceRoundingFunctionalTest.assertPriceResults;
import static io.evitadb.api.functional.price.PrefetchedBundlePriceRoundingFunctionalTest.createGrossQuotedKit;
import static io.evitadb.api.functional.price.PrefetchedBundlePriceRoundingFunctionalTest.execute;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.data.PriceInnerRecordHandling.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.QueryPriceMode.WITHOUT_TAX;
import static io.evitadb.api.query.require.QueryPriceMode.WITH_TAX;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * An ERP imports individual products, variants and kit components at 21% VAT. Quotes derived from their net or
 * gross amounts can carry fractions of a cent, and the catalog indexes two decimal places.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Indexed price parity across query execution routes")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(PRICE)
class PrefetchedPriceParityFunctionalTest {

	private static final String VAT_PRICES = "VatPriceParity";
	private static final String SINGLE_PRICES = "SinglePriceHistogram";
	private static final String KIT_PRICES = "KitPriceHistogram";
	private static final String MIXED_PRICES = "MixedPriceHistogram";
	private static final String STANDARD = "standard";
	private static final String REFERENCE = "reference";
	private static final String ALTERNATE = "alternate";
	private static final OffsetDateTime JANUARY = OffsetDateTime.parse("2025-01-31T23:59:59Z");
	private static final DateTimeRange EARLY = DateTimeRange.until(JANUARY);
	private static final DateTimeRange LATE = DateTimeRange.since(OffsetDateTime.parse("2025-02-01T00:00:00Z"));
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final BigDecimal VAT_RATE = BigDecimal.valueOf(21);
	private static final BigDecimal VAT_MULTIPLIER = new BigDecimal("1.21");

	/**
	 * Stores kits with component prices derived from gross ERP amounts and kits quoted from net amounts.
	 *
	 * @param evita database hosting the test catalog
	 */
	@DataSet(VAT_PRICES)
	void setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withPriceInCurrencyIndexedInScope(2, new Currency[]{EUR}, Scope.LIVE)
				.verifySchemaStrictly()
				.updateVia(session);

			final EntityBuilder firstKit = createGrossQuotedKit(session, 1, "1.00", "1.00");
			setQuote(firstKit, 1, REFERENCE, 1, null, "0.90");
			setQuote(firstKit, 2, REFERENCE, 2, null, "0.90");
			session.upsertEntity(firstKit);

			final EntityBuilder secondKit = createGrossQuotedKit(session, 2, "0.99", "1.01");
			setQuote(secondKit, 1, REFERENCE, 1, null, "0.90");
			setQuote(secondKit, 2, REFERENCE, 2, null, "0.90");
			session.upsertEntity(secondKit);

			final EntityBuilder unavailable = session.createNewEntity(PRODUCT, 3);
			setQuote(unavailable, 1, STANDARD, null, LATE, "1.011");
			session.upsertEntity(unavailable);

			addRetailPair(session, NONE, 11);
			addRetailPair(session, LOWEST_PRICE, 21);
			addRetailPair(session, SUM, 31);

			final EntityBuilder firstVariant =
				session.createNewEntity(PRODUCT, 61).setPriceInnerRecordHandling(LOWEST_PRICE);
			setQuote(firstVariant, 1, STANDARD, 1, null, "5.00");
			setQuote(firstVariant, 2, STANDARD, 2, null, "10.00");
			session.upsertEntity(firstVariant);
			final EntityBuilder secondVariant =
				session.createNewEntity(PRODUCT, 62).setPriceInnerRecordHandling(LOWEST_PRICE);
			setQuote(secondVariant, 1, STANDARD, 1, null, "12.00");
			setQuote(secondVariant, 2, STANDARD, 2, null, "13.00");
			session.upsertEntity(secondVariant);
			final EntityBuilder single = session.createNewEntity(PRODUCT, 63);
			setQuote(single, 1, STANDARD, null, null, "11.00");
			session.upsertEntity(single);

			final EntityBuilder partialContext =
				session.createNewEntity(PRODUCT, 71).setPriceInnerRecordHandling(LOWEST_PRICE);
			setQuote(partialContext, 1, STANDARD, 1, EARLY, "10.00");
			setQuote(partialContext, 2, STANDARD, 2, LATE, "20.00");
			setQuote(partialContext, 3, REFERENCE, 3, null, "30.00");
			session.upsertEntity(partialContext);
		});
	}

	/**
	 * @param evita database hosting the catalog of ordinary products
	 */
	@DataSet(SINGLE_PRICES)
	void setUpSinglePrices(@Nonnull Evita evita) {
		setUpHistogramPrices(evita, NONE);
	}

	/**
	 * @param evita database hosting the catalog of kits
	 */
	@DataSet(KIT_PRICES)
	void setUpKitPrices(@Nonnull Evita evita) {
		setUpHistogramPrices(evita, SUM);
	}

	/**
	 * @param evita database hosting the catalog of ordinary products, kits and variants
	 */
	@DataSet(MIXED_PRICES)
	void setUpMixedPrices(@Nonnull Evita evita) {
		setUpHistogramPrices(evita, NONE, SUM, LOWEST_PRICE);
	}

	/**
	 * @param evita database hosting the test catalog
	 * @param strategies price handling strategies to populate in the catalog
	 */
	private static void setUpHistogramPrices(@Nonnull Evita evita, @Nonnull PriceInnerRecordHandling... strategies) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withPriceInCurrencyIndexedInScope(2, new Currency[]{EUR}, Scope.LIVE)
				.verifySchemaStrictly()
				.updateVia(session);
			// Start at key two in a catalog with a single strategy.
			int key = 2;
			for (final PriceInnerRecordHandling strategy : strategies) {
				switch (strategy) {
					case NONE -> {
						final EntityBuilder first = session.createNewEntity(PRODUCT, key++);
						setQuote(first, 1, STANDARD, null, null, "10.00");
						session.upsertEntity(first);
						final EntityBuilder second = session.createNewEntity(PRODUCT, key++);
						setQuote(second, 1, STANDARD, null, null, "12.00");
						session.upsertEntity(second);
					}
					case SUM -> {
						final EntityBuilder first = session.createNewEntity(PRODUCT, key++)
							.setPriceInnerRecordHandling(SUM);
						setQuote(first, 1, STANDARD, 1, null, "10.00");
						setQuote(first, 2, STANDARD, 2, null, "10.00");
						setQuote(first, 1, REFERENCE, 1, null, "15.00");
						setQuote(first, 1, ALTERNATE, 1, null, "11.00");
						session.upsertEntity(first);

						final EntityBuilder second = session.createNewEntity(PRODUCT, key++)
							.setPriceInnerRecordHandling(SUM);
						setQuote(second, 1, STANDARD, 1, null, "10.00");
						setQuote(second, 2, STANDARD, 2, null, "10.00");
						setQuote(second, 1, REFERENCE, 1, null, "12.00");
						setQuote(second, 2, REFERENCE, 2, null, "12.00");
						session.upsertEntity(second);
					}
					case LOWEST_PRICE -> {
						final EntityBuilder variant = session.createNewEntity(PRODUCT, key++)
							.setPriceInnerRecordHandling(LOWEST_PRICE);
						setQuote(variant, 1, STANDARD, 1, null, "5.00");
						setQuote(variant, 2, STANDARD, 2, null, "15.00");
						session.upsertEntity(variant);
					}
					case UNKNOWN -> throw new IllegalArgumentException("Expected a concrete price handling strategy");
				}
			}
		});
	}

	/**
	 * The kits sell for €20 net. The first takes its €15 reference and its €10 selling component
	 * to form a €25 reference total. The second has a €24 reference total.
	 *
	 * @param mode the amounts used to calculate discounts
	 * @param chained whether the first sorter has no reference prices and passes on both kits
	 * @param evita database hosting the catalog of kits
	 */
	@ParameterizedTest(name = "{0}, preceding discount sorter: {1}")
	@CsvSource({"WITHOUT_TAX, false", "WITHOUT_TAX, true", "WITH_TAX, false", "WITH_TAX, true"})
	@UseDataSet(KIT_PRICES)
	@DisplayName("orders equal-price kits by discount when a reference omits a selling component")
	void shouldOrderKitsByDiscountWhenAReferenceOmitsAComponent(
		@Nonnull QueryPriceMode mode, boolean chained, @Nonnull Evita evita
	) {
		assertBothRoutes(
			evita,
			query(
				collection(PRODUCT),
				filterBy(entityPrimaryKeyInSet(2, 3), priceInCurrency(EUR), priceInPriceLists(STANDARD)),
				orderBy(chained ? priceDiscount(ASC, "missing") : null, priceDiscount(ASC, REFERENCE, ALTERNATE)),
				require(entityFetch(priceContentRespectingFilter()), priceType(mode), queryTelemetry())
			),
			List.of(3, 2)
		);
	}

	/**
	 * @param evita database hosting the catalog of ordinary products
	 */
	@Test
	@UseDataSet(SINGLE_PRICES)
	@DisplayName("collects one gross histogram observation per ordinary product")
	void shouldBuildHistogramForOrdinaryProducts(@Nonnull Evita evita) {
		assertCatalogHistogram(evita, List.of(2, 3), "12.10", "14.52", 2);
	}

	/**
	 * @param evita database hosting the catalog of kits
	 */
	@Test
	@UseDataSet(KIT_PRICES)
	@DisplayName("collects one gross histogram observation per kit")
	void shouldBuildHistogramForKits(@Nonnull Evita evita) {
		assertCatalogHistogram(evita, List.of(2, 3), "24.20", "24.20", 2);
	}

	/**
	 * @param evita database hosting the catalog of ordinary products, kits and variants
	 */
	@Test
	@UseDataSet(MIXED_PRICES)
	@DisplayName("combines ordinary and kit totals with individual variant observations")
	void shouldBuildHistogramForMixedPriceHandling(@Nonnull Evita evita) {
		assertCatalogHistogram(evita, List.of(2, 3, 4, 5, 6), "6.05", "24.20", 6);
	}

	/**
	 * @param evita database hosting the test catalog
	 * @param expectedKeys primary keys in the query result
	 * @param min expected minimum gross amount
	 * @param max expected maximum gross amount
	 * @param count expected number of histogram observations
	 */
	private static void assertCatalogHistogram(
		@Nonnull Evita evita, @Nonnull List<Integer> expectedKeys, @Nonnull String min, @Nonnull String max, int count
	) {
		final int[] primaryKeys = expectedKeys.stream().mapToInt(Integer::intValue).toArray();
		final Query request = query(
			collection(PRODUCT),
			filterBy(entityPrimaryKeyInSet(primaryKeys), priceInCurrency(EUR), priceInPriceLists(STANDARD)),
			require(entityFetch(priceContentRespectingFilter()), priceHistogram(3), queryTelemetry())
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request, debug(DebugMode.PREFER_PREFETCHING));
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));
		assertPriceResults(prefetched, indexed, expectedKeys);
		assertHistogram(prefetched, indexed, new BigDecimal(min), new BigDecimal(max), count);
	}

	/**
	 * @param withValidity whether the query names a validity moment
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(VAT_PRICES)
	@DisplayName("orders kit totals and discounts from individually indexed components")
	void shouldOrderKitsByRoundedComponents(boolean withValidity, @Nonnull Evita evita) {
		final FilterConstraint[] filters = {
			entityPrimaryKeyInSet(1, 2), priceInCurrency(EUR), priceInPriceLists(STANDARD), validity(withValidity),
			priceBetween(BigDecimal.ZERO, BigDecimal.TEN)
		};
		final Query natural = query(
			collection(PRODUCT), filterBy(filters), orderBy(priceNatural(ASC)),
			require(entityFetch(priceContentRespectingFilter()), priceType(WITHOUT_TAX), queryTelemetry())
		);
		final Query discount = query(
			natural.getHead(), natural.getFilterBy(), orderBy(priceDiscount(ASC, REFERENCE)), natural.getRequire()
		);
		assertBothRoutes(evita, natural, List.of(2, 1));
		assertBothRoutes(evita, discount, List.of(1, 2));
	}

	/**
	 * @param withValidity whether the query names a validity moment
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(VAT_PRICES)
	@DisplayName("checks availability before any price range is applied")
	void shouldRecognizeAvailableSellingPrices(boolean withValidity, @Nonnull Evita evita) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(3, 11, 12, 21, 22, 31, 32),
				priceInCurrency(EUR), priceInPriceLists(STANDARD), validity(withValidity)
			),
			require(entityFetch(priceContentRespectingFilter()), queryTelemetry())
		);
		assertBothRoutes(evita, request, withValidity ?
			List.of(11, 12, 21, 22, 31, 32) : List.of(3, 11, 12, 21, 22, 31, 32));
	}

	/**
	 * The lower price ID wins the rounded net tie within a group, even in gross mode. The histogram also
	 * includes products excluded by the slider and all winning groups of a LOWEST_PRICE product.
	 *
	 * @param firstKey first product in the pair
	 * @param bound gross slider value at index precision
	 * @param withValidity whether the query names a validity moment
	 * @param min minimum indexed gross observation
	 * @param count number of observations after relaxing the slider
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest(name = "gross range and relaxed histogram for product {0}, validity {2}")
	@CsvSource({
		"11, 1.23, false, 1.22, 2", "11, 1.23, true, 1.22, 2",
		"21, 1.23, false, 1.22, 3", "21, 1.23, true, 1.22, 3",
		"31, 2.23, false, 2.22, 2", "31, 2.23, true, 2.22, 2"
	})
	@UseDataSet(VAT_PRICES)
	@DisplayName("uses rounded representatives for range membership and the relaxed gross histogram")
	void shouldFilterAndBuildHistogramFromIndexedRepresentatives(
		int firstKey, @Nonnull BigDecimal bound, boolean withValidity,
		@Nonnull BigDecimal min, int count, @Nonnull Evita evita
	) {
		final Query sliderRequest = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(firstKey, firstKey + 1), priceInCurrency(EUR), priceInPriceLists(STANDARD),
				validity(withValidity),
				userFilter(priceBetween(bound, bound))
			),
			require(
				entityFetch(priceContentRespectingFilter()), priceType(WITH_TAX), priceHistogram(3), queryTelemetry()
			)
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, sliderRequest);
		final EvitaResponse<SealedEntity> indexed = execute(evita, sliderRequest, debug(DebugMode.PREFER_INDEX_SCAN));

		assertAll(
			() -> assertPriceResults(prefetched, indexed, List.of(firstKey)),
			() -> assertHistogram(prefetched, indexed, min, bound, count)
		);

		final Query hardRangeRequest = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(firstKey, firstKey + 1), priceInCurrency(EUR), priceInPriceLists(STANDARD),
				validity(withValidity),
				priceBetween(bound, bound)
			),
			require(
				entityFetch(priceContentRespectingFilter()), priceType(WITH_TAX), priceHistogram(3), queryTelemetry()
			)
		);
		final EvitaResponse<SealedEntity> hardRangePrefetched = execute(evita, hardRangeRequest);
		final EvitaResponse<SealedEntity> hardRangeIndexed =
			execute(evita, hardRangeRequest, debug(DebugMode.PREFER_INDEX_SCAN));
		final boolean lowest = count == 3;
		assertAll(
			() -> assertPriceResults(hardRangePrefetched, hardRangeIndexed, List.of(firstKey)),
			() -> assertHistogram(hardRangePrefetched, hardRangeIndexed, lowest ? min : bound, bound, lowest ? 2 : 1)
		);
	}

	/**
	 * @return the Boolean arrangements of the price context and their indexed observation counts
	 */
	@Nonnull
	private static Stream<Arguments> histogramContexts() {
		final FilterConstraint currency = priceInCurrency(EUR);
		final FilterConstraint lists = priceInPriceLists(STANDARD);
		final FilterConstraint valid = priceValidIn(JANUARY);
		final FilterConstraint other = entityPrimaryKeyInSet(62);
		final FilterConstraint range = priceBetween(new BigDecimal("6.05"), new BigDecimal("15.73"));
		return Stream.of(
			Arguments.of("currency outside the list OR", and(currency, or(lists, other)), 9, false),
			Arguments.of("currency outside the list and validity OR",
				and(currency, or(and(lists, valid), other)), 9, false
			),
			Arguments.of("list outside the currency OR", and(lists, or(currency, other)), 9, false),
			Arguments.of("validity outside the currency and list OR",
				and(valid, or(and(currency, lists), other)), 9, false
			),
			Arguments.of("currency and validity outside the list OR", and(currency, valid, or(lists, other)), 9, false),
			Arguments.of("currency outside the user-filter OR", and(currency, userFilter(or(lists, other))), 5, false),
			Arguments.of("complete context in the OR", or(and(currency, lists, valid), other), 5, false),
			Arguments.of("currency outside the range OR", and(currency, or(and(lists, range), other)), 9, false),
			Arguments.of("complete range context in the OR", or(and(currency, lists, valid, range), other), 5, false),
			Arguments.of("range in the user filter", and(currency, lists, userFilter(range)), 5, false),
			Arguments.of("complete context opposite the NOT", and(currency, lists, not(and(valid, other))), 5, true),
			Arguments.of("currency outside user-filter NOT", and(currency, userFilter(not(and(lists, other)))), 3, true)
		);
	}

	/**
	 * @param description arrangement used in the parameterized test name
	 * @param priceContext price constraints in their Boolean arrangement
	 * @param count expected number of observations
	 * @param negated whether the constraint excludes the middle product
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("histogramContexts")
	@UseDataSet(VAT_PRICES)
	@DisplayName("keeps all histogram observations when Boolean filters split the price context")
	void shouldKeepHistogramObservationsAcrossBooleanFilters(
		@Nonnull String description, @Nonnull FilterConstraint priceContext, int count, boolean negated,
		@Nonnull Evita evita
	) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(entityPrimaryKeyInSet(61, 62, 63), priceContext),
			require(entityFetch(priceContentRespectingFilter()), priceHistogram(3), queryTelemetry())
		);
		// Prefer body prefetch while allowing price filters with a different context to use their indexes.
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request, debug(DebugMode.PREFER_PREFETCHING));
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));
		final List<Integer> expectedKeys = negated ? List.of(61, 63) : List.of(61, 62, 63);
		assertPriceResults(prefetched, indexed, expectedKeys);
		assertHistogram(
			prefetched, indexed, new BigDecimal("6.05"), new BigDecimal(negated ? "13.31" : "15.73"), count
		);
	}

	/**
	 * @param validityOutside whether validity or currency is outside the disjunction
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(VAT_PRICES)
	@DisplayName("uses each branch's list and validity when collecting histogram observations")
	void shouldKeepBranchLocalHistogramPrices(boolean validityOutside, @Nonnull Evita evita) {
		final FilterConstraint currency = priceInCurrency(EUR);
		final FilterConstraint valid = priceValidIn(JANUARY);
		final FilterConstraint lists = priceInPriceLists(STANDARD);
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(63, 71), validityOutside ? valid : currency,
				or(and(lists, validityOutside ? currency : valid), entityPrimaryKeyInSet(63))
			),
			require(entityFetch(priceContentRespectingFilter()), priceHistogram(3), queryTelemetry())
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request, debug(DebugMode.PREFER_PREFETCHING));
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));
		assertPriceResults(prefetched, indexed, List.of(63, 71));
		assertHistogram(prefetched, indexed, new BigDecimal("12.10"), new BigDecimal("36.30"), 5);
	}

	/**
	 * Checks natural and discount ordering, including equal indexed values and a SUM reference with a missing
	 * component.
	 *
	 * @param firstKey first product in the pair
	 * @param mode query price mode
	 * @param naturalTie whether the selling amounts tie
	 * @param discountTie whether the discounts tie
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest(name = "indexed ordering for product {0} in {1}")
	@CsvSource({
		"11, WITH_TAX, false, false", "11, WITHOUT_TAX, true, true",
		"21, WITH_TAX, true, true", "21, WITHOUT_TAX, true, false",
		"31, WITH_TAX, false, false", "31, WITHOUT_TAX, true, true"
	})
	@UseDataSet(VAT_PRICES)
	@DisplayName("orders equal and distinct indexed selling amounts and discounts in both directions")
	void shouldOrderByIndexedSellingPriceAndDiscount(
		int firstKey, @Nonnull QueryPriceMode mode, boolean naturalTie, boolean discountTie, @Nonnull Evita evita
	) {
		final int secondKey = firstKey + 1;
		for (final boolean withValidity : new boolean[]{false, true}) {
			for (final OrderDirection direction : new OrderDirection[]{ASC, DESC}) {
				final Query natural = query(
					collection(PRODUCT),
					filterBy(
						entityPrimaryKeyInSet(firstKey, secondKey), priceInCurrency(EUR), priceInPriceLists(STANDARD),
						validity(withValidity)
					),
					orderBy(priceNatural(direction)),
					require(entityFetch(priceContentRespectingFilter()), priceType(mode), queryTelemetry())
				);
				final Query discount = query(
					natural.getHead(), natural.getFilterBy(), orderBy(priceDiscount(direction, REFERENCE)),
					natural.getRequire()
				);
				assertAll(
					() -> assertBothRoutes(evita, natural, naturalTie || direction == DESC ?
						List.of(firstKey, secondKey) : List.of(secondKey, firstKey)),
					() -> assertBothRoutes(evita, discount, discountTie || direction == ASC ?
						List.of(firstKey, secondKey) : List.of(secondKey, firstKey))
				);
			}
		}
	}

	/**
	 * @param firstKey first product in the pair
	 * @param bound rounded net price shared by the products
	 * @param count number of observations including the extra variant under LOWEST_PRICE
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@CsvSource({"11, 1.01, 2", "21, 1.01, 3", "31, 1.84, 2"})
	@UseDataSet(VAT_PRICES)
	@DisplayName("uses net indexed units in the range and the histogram")
	void shouldFilterNetAmountsAtTheIndexedPrecision(
		int firstKey, @Nonnull BigDecimal bound, int count, @Nonnull Evita evita
	) {
		for (final boolean withValidity : new boolean[]{false, true}) {
			for (final boolean relaxed : new boolean[]{false, true}) {
				final FilterConstraint range = priceBetween(bound, bound);
				final Query request = query(
					collection(PRODUCT),
					filterBy(
						entityPrimaryKeyInSet(firstKey, firstKey + 1), priceInCurrency(EUR),
						priceInPriceLists(STANDARD), validity(withValidity), relaxed ? userFilter(range) : range
					),
					require(
						entityFetch(priceContentRespectingFilter()), priceType(WITHOUT_TAX), priceHistogram(3),
						queryTelemetry()
					)
				);
				final EvitaResponse<SealedEntity> prefetched = execute(evita, request);
				final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));
				assertPriceResults(prefetched, indexed, List.of(firstKey, firstKey + 1));
				assertHistogram(prefetched, indexed, bound, bound, count);
			}
		}
	}

	/**
	 * When a higher group matches the range, ordering still uses the cheapest LOWEST_PRICE group.
	 *
	 * @param withValidity whether the query names a validity moment
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(VAT_PRICES)
	@DisplayName("sorts by the cheapest group even when only a higher group passes the range")
	void shouldOrderByLowestGroupWhenAnotherGroupPassesTheRange(boolean withValidity, @Nonnull Evita evita) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(11, 21), priceInCurrency(EUR), priceInPriceLists(STANDARD),
				validity(withValidity), priceBetween(new BigDecimal("1.23"), new BigDecimal("1.23"))
			),
			orderBy(priceNatural(ASC)),
			require(entityFetch(priceContentRespectingFilter()), priceType(WITH_TAX), queryTelemetry())
		);
		assertBothRoutes(evita, request, List.of(21, 11));
		final Query discount = query(
			request.getHead(), request.getFilterBy(), orderBy(priceDiscount(DESC, REFERENCE)), request.getRequire()
		);
		assertBothRoutes(evita, discount, List.of(21, 11));
	}

	/**
	 * @param withValidity whether the query names a validity moment
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(VAT_PRICES)
	@DisplayName("passes an entity selected by another branch on to the next sorter")
	void shouldSortOnlyEntitiesWithEmittedSellingRecords(boolean withValidity, @Nonnull Evita evita) {
		final BigDecimal bound = new BigDecimal("1.22");
		final Query natural = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(11, 12),
				or(
					and(
						priceInCurrency(EUR), priceInPriceLists(STANDARD), validity(withValidity),
						priceBetween(bound, bound)
					),
					entityPrimaryKeyInSet(11)
				)
			),
			orderBy(priceNatural(DESC)),
			require(entityFetch(priceContentRespectingFilter()), priceType(WITH_TAX), queryTelemetry())
		);
		final Query discount = query(
			natural.getHead(), natural.getFilterBy(), orderBy(priceDiscount(ASC, REFERENCE)), natural.getRequire()
		);
		assertBothRoutes(evita, natural, List.of(12, 11));
		assertBothRoutes(evita, discount, List.of(12, 11));
	}

	/**
	 * @param discount whether to order by discount instead of the selling amount
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(VAT_PRICES)
	@DisplayName("orders filtered products by their indexed prices or discounts")
	void shouldOrderFilteredProductsByIndexedPrices(boolean discount, @Nonnull Evita evita) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(entityPrimaryKeyInSet(11, 12), priceInCurrency(EUR), priceInPriceLists(STANDARD)),
			orderBy(discount ? priceDiscount(ASC, REFERENCE) : priceNatural(ASC)),
			require(entityFetch(priceContentRespectingFilter()), queryTelemetry())
		);
		assertBothRoutes(evita, request, discount ? List.of(11, 12) : List.of(12, 11));
	}

	/**
	 * @param evita database hosting the test catalog
	 */
	@Test
	@UseDataSet(VAT_PRICES)
	@DisplayName("orders by price with a disjunction that only filters primary keys")
	void shouldOrderByPriceWithPrimaryKeyDisjunction(@Nonnull Evita evita) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(11, 12), priceInCurrency(EUR), priceInPriceLists(STANDARD),
				or(entityPrimaryKeyInSet(11), not(entityPrimaryKeyInSet(11)))
			),
			orderBy(priceNatural(ASC), priceDiscount(ASC, REFERENCE)),
			require(entityFetch(priceContentRespectingFilter()), queryTelemetry())
		);
		assertBothRoutes(evita, request, List.of(12, 11));
	}

	/**
	 * The returned entity uses its own selling-price context and retains the precision of the stored quotes.
	 *
	 * @param key selected product
	 * @param priceId expected stored selling quote
	 * @param net expected decimal selling price excluding VAT
	 * @param gross expected decimal selling price including VAT
	 * @param reference expected decimal accompanying price excluding VAT
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest(name = "public decimal prices for product {0}")
	@CsvSource({
		"11, 2, 1.009, 1.22089, 1.103", "21, 3, 1.008, 1.21968, 1.201", "31, 2, 1.839, 2.22519, 1.933"
	})
	@UseDataSet(VAT_PRICES)
	@DisplayName("returns decimal prices and accompanying prices on both routes")
	void shouldKeepFullPrecisionWhenFetchingPrices(
		int key, int priceId, @Nonnull BigDecimal net, @Nonnull BigDecimal gross, @Nonnull BigDecimal reference,
		@Nonnull Evita evita
	) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(entityPrimaryKeyInSet(key), priceInCurrency(EUR), priceInPriceLists(STANDARD)),
			require(entityFetch(priceContentRespectingFilter(REFERENCE)), priceType(WITHOUT_TAX), queryTelemetry())
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request);
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));
		assertPriceResults(prefetched, indexed, List.of(key));
		final EntityDecorator returned = assertInstanceOf(EntityDecorator.class, prefetched.getRecordData().getFirst());
		assertNotSame(
			returned.getPricePredicate().getPriceForSaleContext().orElseThrow(),
			returned.getPriceForSaleContext().orElseThrow()
		);
		for (final EvitaResponse<SealedEntity> response : List.of(prefetched, indexed)) {
			final SealedEntity entity = response.getRecordData().getFirst();
			final PriceContract selling = entity.getPriceForSale().orElseThrow();
			final PriceContract raw = entity.getPrice(1, STANDARD, EUR).orElseThrow();
			final PriceContract accompanying = entity.getPriceForSaleWithAccompanyingPrices(
				new AccompanyingPrice[]{ new AccompanyingPrice(REFERENCE, new String[]{ REFERENCE }) }
			).orElseThrow().accompanyingPrices().get(REFERENCE).orElseThrow();
			final PriceContract expected = entity.getPrice(priceId, STANDARD, EUR).orElseThrow();
			final PriceContract selected = selling instanceof CumulatedPrice sum ?
				sum.innerRecordPrices().get(1) : selling;
			assertAll(
				() -> assertEquals(expected, selected, "Chosen stored quote"),
				() -> assertEquals(0, net.compareTo(selling.priceWithoutTax()), "Decimal selling net"),
				() -> assertEquals(0, gross.compareTo(selling.priceWithTax()), "Decimal selling gross"),
				() -> assertEquals(0, reference.compareTo(accompanying.priceWithoutTax()), "Decimal reference"),
				() -> assertEquals(new BigDecimal("1.013"), raw.priceWithoutTax(), "Stored net quote"),
				() -> assertEquals(new BigDecimal("1.22573"), raw.priceWithTax(), "Stored gross quote"),
				() -> assertEquals(indexed.getRecordData().getFirst().getPrices(), entity.getPrices(), "Stored prices")
			);
		}
	}

	/**
	 * Stores two products with VAT-derived quotes. The first has two quotes with disjoint validity and equal
	 * indexed net prices. The SUM variant has a second component with no reference quote.
	 *
	 * @param session session used to persist the pair
	 * @param handling price handling of both products
	 * @param key primary key of the first product
	 */
	private static void addRetailPair(
		@Nonnull EvitaSessionContract session, @Nonnull PriceInnerRecordHandling handling, int key
	) {
		final EntityBuilder first = session.createNewEntity(PRODUCT, key).setPriceInnerRecordHandling(handling);
		final EntityBuilder second = session.createNewEntity(PRODUCT, key + 1).setPriceInnerRecordHandling(handling);
		final Integer mainGroup = handling == NONE ? null : 1;
		final Integer otherGroup = handling == LOWEST_PRICE ? Integer.valueOf(2) : mainGroup;
		setQuote(first, 1, STANDARD, mainGroup, EARLY, "1.013");
		setQuote(first, 2, STANDARD, mainGroup, LATE, "1.009");
		setQuote(first, 4, REFERENCE, mainGroup, null, "1.103");
		setQuote(second, 1, STANDARD, otherGroup, null,
			handling == LOWEST_PRICE ? "1.007" : "1.010");
		setQuote(second, 4, REFERENCE, otherGroup, null,
			handling == LOWEST_PRICE ? "1.199" : "1.100");
		if (handling == LOWEST_PRICE) {
			setQuote(first, 3, STANDARD, 2, null, "1.008");
			setQuote(first, 5, REFERENCE, 2, null, "1.201");
		} else if (handling == SUM) {
			setQuote(first, 3, STANDARD, 2, null, "0.83");
			setQuote(second, 3, STANDARD, 2, null, "0.83");
		}
		session.upsertEntity(first);
		session.upsertEntity(second);
	}

	/**
	 * @param entity product accepting the quote
	 * @param id stored price ID
	 * @param priceList price list for the quote
	 * @param innerId optional inner record ID
	 * @param validity optional quote validity
	 * @param netPrice net amount before applying VAT
	 */
	private static void setQuote(
		@Nonnull EntityBuilder entity, int id, @Nonnull String priceList, @Nullable Integer innerId,
		@Nullable DateTimeRange validity, @Nonnull String netPrice
	) {
		final BigDecimal net = new BigDecimal(netPrice);
		entity.setPrice(id, priceList, EUR, innerId, net, VAT_RATE, net.multiply(VAT_MULTIPLIER), validity, true);
	}

	/**
	 * @param prefetched default query response
	 * @param indexed index-scan query response
	 * @param min expected minimum
	 * @param max expected maximum
	 * @param count expected number of observations
	 */
	private static void assertHistogram(
		@Nonnull EvitaResponse<SealedEntity> prefetched, @Nonnull EvitaResponse<SealedEntity> indexed,
		@Nonnull BigDecimal min, @Nonnull BigDecimal max, int count
	) {
		final PriceHistogram histogram = indexed.getExtraResult(PriceHistogram.class);
		assertNotNull(histogram, "Indexed histogram");
		assertAll(
			() -> assertEquals(count, histogram.getOverallCount(), "Indexed observation count"),
			() -> assertEquals(0, min.compareTo(histogram.getMin()), "Indexed histogram minimum"),
			() -> assertEquals(0, max.compareTo(histogram.getMax()), "Indexed histogram maximum"),
			() -> assertEquals(histogram, prefetched.getExtraResult(PriceHistogram.class), "Price histogram parity")
		);
	}

	/**
	 * @param withValidity whether a validity moment is requested
	 * @return the validity constraint, or `null` to omit it
	 */
	@Nullable
	private static PriceValidIn validity(boolean withValidity) {
		return withValidity ? priceValidIn(JANUARY) : null;
	}

	/**
	 * @param evita database hosting the test catalog
	 * @param request query with its normal requirements
	 * @param expected expected keys in result order
	 */
	private static void assertBothRoutes(
		@Nonnull Evita evita, @Nonnull Query request, @Nonnull List<Integer> expected
	) {
		assertPriceResults(
			execute(evita, request), execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN)), expected
		);
	}

}
