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

import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.Page;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Currency;
import java.util.OptionalLong;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.api.query.require.QueryPriceMode.WITHOUT_TAX;
import static io.evitadb.api.query.require.QueryPriceMode.WITH_TAX;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric.PREFETCHED;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Verifies that price sorting uses a single sortable record per product.
 * The fixtures exercise index scans and prefetching through the session API. The parameterized tests run the same
 * queries on the prefetch route as on the index route, the other tests run on the index route only.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag(ENGINE)
@Tag(ORDER)
@Tag(PRICE)
class PriceSortingRecordSelectionFunctionalTest implements EvitaTestSupport {
	private static final String CATALOG = "priceSortingRecordSelection";
	private static final String NATURAL_PRODUCT = "NaturalProduct";
	private static final String SINGLE_SOURCE_PRODUCT = "SingleSourceProduct";
	private static final String TAX_MODE_PRODUCT = "TaxModeProduct";
	private static final String DATED_PRODUCT = "DatedProduct";
	private static final String DISCOUNT_PRODUCT = "DiscountProduct";
	private static final String BASIC = "basic";
	private static final String OTHER = "other";
	private static final String REFERENCE = "reference";
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final OffsetDateTime VALID_AT = OffsetDateTime.parse("2024-06-01T00:00:00Z");
	private static final int[] NATURAL_KEYS = {54, 52, 53};

	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates separate collections for the mixed, single-source, tax-mode, validity and discount queries.
	 */
	@BeforeAll
	void setUp() {
		this.paths = createTestPaths(getClass().getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(CATALOG).updateViaNewSession(this.evita);
		this.evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(NATURAL_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			session.upsertEntity(addPrice(session.createNewEntity(NATURAL_PRODUCT, 52), 1, BASIC, 20, null));
			session.upsertEntity(addPrice(session.createNewEntity(NATURAL_PRODUCT, 53), 1, BASIC, 100, null));
			final EntityBuilder twoPrices = addPrice(session.createNewEntity(NATURAL_PRODUCT, 54), 1, OTHER, 10, null);
			session.upsertEntity(addPrice(twoPrices, 2, BASIC, 15, null));

			session.defineEntitySchema(SINGLE_SOURCE_PRODUCT)
				.withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			final EntityBuilder singleProduct = addPrice(
				session.createNewEntity(SINGLE_SOURCE_PRODUCT, 54), 1, OTHER, 10, null
			);
			session.upsertEntity(addPrice(singleProduct, 2, BASIC, 15, null));

			session.defineEntitySchema(TAX_MODE_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			final EntityBuilder twoTaxRates = addPrice(
				session.createNewEntity(TAX_MODE_PRODUCT, 55), 1, BASIC, 25, null
			);
			session.upsertEntity(twoTaxRates.setPrice(
				2, OTHER, CZK, BigDecimal.TEN, BigDecimal.valueOf(200), BigDecimal.valueOf(30), null, true
			));
			session.upsertEntity(session.createNewEntity(TAX_MODE_PRODUCT, 56).setPrice(
				1, BASIC, CZK, BigDecimal.valueOf(20), BigDecimal.valueOf(35), BigDecimal.valueOf(27), null, true
			));
			session.upsertEntity(session.createNewEntity(TAX_MODE_PRODUCT, 57).setPrice(
				1, BASIC, CZK, BigDecimal.valueOf(16), BigDecimal.valueOf(50), BigDecimal.valueOf(24), null, true
			));

			session.defineEntitySchema(DATED_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			final DateTimeRange expired = DateTimeRange.until(VALID_AT.minusDays(1));
			session.upsertEntity(addPrice(session.createNewEntity(DATED_PRODUCT, 1), 1, BASIC, 1, expired));
			final EntityBuilder dated = addPrice(session.createNewEntity(DATED_PRODUCT, 2), 1, BASIC, 5, expired);
			addPrice(dated, 2, BASIC, 20, DateTimeRange.since(VALID_AT.minusHours(1)));
			session.upsertEntity(addPrice(dated, 3, OTHER, 40, null));
			session.upsertEntity(addPrice(session.createNewEntity(DATED_PRODUCT, 3), 1, BASIC, 10, null));
			session.upsertEntity(addPrice(session.createNewEntity(DATED_PRODUCT, 4), 1, BASIC, 30, null));
			session.upsertEntity(session.createNewEntity(DATED_PRODUCT, 5));

			session.defineEntitySchema(DISCOUNT_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			final EntityBuilder mediumDiscount = addPrice(
				session.createNewEntity(DISCOUNT_PRODUCT, 1), 1, BASIC, 100, null
			);
			session.upsertEntity(addPrice(mediumDiscount, 2, REFERENCE, 130, null));
			final EntityBuilder smallDiscount = addPrice(
				session.createNewEntity(DISCOUNT_PRODUCT, 2), 1, BASIC, 100, null
			);
			session.upsertEntity(addPrice(smallDiscount, 2, REFERENCE, 110, null));
			final EntityBuilder twoSellingPrices = addPrice(
				session.createNewEntity(DISCOUNT_PRODUCT, 3), 1, BASIC, 90, null
			);
			addPrice(twoSellingPrices, 2, OTHER, 120, null);
			session.upsertEntity(addPrice(twoSellingPrices, 3, REFERENCE, 140, null));
		});
	}

	/**
	 * Closes the database and removes its test storage.
	 */
	@AfterAll
	void tearDown() {
		if (this.evita != null) {
			this.evita.close();
		}
		if (this.paths != null) {
			cleanupTestPaths(this.paths);
		}
	}

	/**
	 * Checks that sorting all matching products emits one row per key.
	 *
	 * @param route requested execution route
	 */
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void sortsEachProductOnce(@Nonnull DebugMode route) {
		assertOrder(NATURAL_PRODUCT, mixedNaturalFilter(), orderBy(priceNatural(ASC)), null, route, NATURAL_KEYS);
	}

	/**
	 * Checks that each one-entity page is offset by distinct products.
	 *
	 * @param route       requested execution route
	 * @param pageNumber  one-based page number
	 * @param expectedKey key expected on the page
	 */
	@ParameterizedTest(name = "{0}, page {1}")
	@MethodSource("oneEntityPages")
	void pagesByDistinctProduct(@Nonnull DebugMode route, int pageNumber, int expectedKey) {
		assertOrder(
			NATURAL_PRODUCT, mixedNaturalFilter(), orderBy(priceNatural(ASC)), page(pageNumber, 1), route, expectedKey
		);
	}

	/**
	 * Supplies all three pages for each execution route.
	 *
	 * @return the route, page number and expected key for each invocation
	 */
	@Nonnull
	private static Stream<Arguments> oneEntityPages() {
		return Stream.of(PREFER_INDEX_SCAN, PREFER_PREFETCHING).flatMap(
			route -> Stream.of(Arguments.of(route, 1, 54), Arguments.of(route, 2, 52), Arguments.of(route, 3, 53))
		);
	}

	/**
	 * Checks that the first segment uses its two slots for distinct products.
	 *
	 * @param route requested execution route
	 */
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void countsDistinctProductsTowardSegmentLimit(@Nonnull DebugMode route) {
		final OrderBy order = orderBy(segments(
			segment(orderBy(priceNatural(ASC)), limit(2)),
			segment(orderBy(entityPrimaryKeyNatural(ASC)))
		));
		assertOrder(NATURAL_PRODUCT, mixedNaturalFilter(), order, null, route, NATURAL_KEYS);
	}

	/**
	 * Checks that a single currency source with a validity constraint emits one row per key.
	 *
	 * @param route requested execution route
	 */
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void sortsEachProductOnceWithCurrencyAndValidity(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(prefetchCandidates(route), priceInCurrency(CZK), priceValidIn(VALID_AT));
		assertOrder(SINGLE_SOURCE_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, 54);
	}

	/**
	 * Checks that a single currency source without a validity constraint emits one row per key.
	 *
	 * @param route requested execution route
	 */
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void sortsEachProductOnceWithCurrencyOnly(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(prefetchCandidates(route), priceInCurrency(CZK));
		assertOrder(SINGLE_SOURCE_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, 54);
	}

	/**
	 * Checks that the index sorter selects the lowest eligible amount in the query price mode before applying
	 * either direction and preserves a selling price already selected by price-list priority.
	 */
	@Test
	void selectsLowestEligibleAmountInQueryPriceMode() {
		final FilterBy mixedFilter = filterBy(
			entityPrimaryKeyInSet(55, 56),
			or(
				and(entityPrimaryKeyInSet(55), priceInCurrency(CZK), priceValidIn(VALID_AT)),
				and(entityPrimaryKeyInSet(56), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT))
			)
		);
		final FilterBy prioritizedFilter = filterBy(
			entityPrimaryKeyInSet(55, 56), priceInCurrency(CZK), priceInPriceLists(BASIC, OTHER), priceValidIn(VALID_AT)
		);
		assertAll(
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(ASC)), null, PREFER_INDEX_SCAN, WITH_TAX, 55, 56
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(DESC)), null, PREFER_INDEX_SCAN, WITH_TAX, 56, 55
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(ASC)), null, PREFER_INDEX_SCAN, WITHOUT_TAX, 55, 56
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(DESC)), null, PREFER_INDEX_SCAN, WITHOUT_TAX, 56, 55
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, prioritizedFilter, orderBy(priceNatural(ASC)), null, PREFER_INDEX_SCAN,
				WITHOUT_TAX, 56, 55
			)
		);
	}

	/**
	 * Checks that the index sorter uses product 2's lowest valid amount of 20. Its expired amount of 5 would put it
	 * ahead of product 3, whose valid amount is 10, and its other valid amount of 40 would put it behind product 4,
	 * whose amount is 30.
	 */
	@Test
	void excludesExpiredPriceFromIndexOrder() {
		final FilterBy filter = filterBy(priceInCurrency(CZK), priceValidIn(VALID_AT));
		assertOrder(DATED_PRODUCT, filter, orderBy(priceNatural(ASC)), page(1, 3), PREFER_INDEX_SCAN, 3, 2, 4);
	}

	/**
	 * Checks that tax mode affects both record selection and descending order. Product 55 sorts before
	 * product 57 at 25 versus 24 with tax, and after it at 10 versus 16 without tax.
	 */
	@Test
	void changesIndexOrderWithQueryPriceMode() {
		final FilterBy filter = filterBy(priceInCurrency(CZK), priceValidIn(VALID_AT));
		final OrderBy order = orderBy(priceNatural(DESC));
		final Page firstTwo = page(1, 2);
		assertAll(
			() -> assertOrder(
				TAX_MODE_PRODUCT, filter, order, firstTwo, PREFER_INDEX_SCAN, WITH_TAX, 56, 55
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, filter, order, firstTwo, PREFER_INDEX_SCAN, WITHOUT_TAX, 56, 57
			)
		);
	}

	/**
	 * Checks that product 1, admitted by key and carrying only an expired price, is placed after the priced keys.
	 */
	@Test
	void placesKeyWithoutEligiblePriceAfterPricedKeys() {
		final FilterBy filter = filterBy(or(
			and(priceInCurrency(CZK), priceValidIn(VALID_AT)),
			entityPrimaryKeyInSet(1)
		));
		assertOrder(DATED_PRODUCT, filter, orderBy(priceNatural(ASC)), null, PREFER_INDEX_SCAN, 3, 2, 4, 1);
	}

	/**
	 * Checks that products 1 and 5, admitted by key without an eligible price, follow the priced products also when
	 * each priced product has a single record and the collected lookup result is kept as it is.
	 */
	@Test
	void placesKeysWithoutEligiblePriceAfterSingleRecordKeys() {
		final FilterBy filter = filterBy(or(
			and(entityPrimaryKeyInSet(3, 4), priceInCurrency(CZK), priceValidIn(VALID_AT)),
			entityPrimaryKeyInSet(1, 5)
		));
		assertOrder(DATED_PRODUCT, filter, orderBy(priceNatural(ASC)), null, PREFER_INDEX_SCAN, 3, 4, 1, 5);
	}

	/**
	 * Checks that the index sorter orders by the discount of each product's cheapest eligible selling record.
	 * Product 3 sells at 90 or 120 against a reference price of 140, so its discount of 50 puts it first in
	 * descending and last in ascending order. A discount computed from 120 would put it between products 1 and 2,
	 * whose discounts are 30 and 10. Without a price list in the filter every reference price is eligible as a
	 * selling price too, but it is never the cheapest one.
	 */
	@Test
	void ordersByDiscountOfCheapestEligibleRecord() {
		final FilterBy filter = filterBy(priceInCurrency(CZK), priceValidIn(VALID_AT));
		assertAll(
			() -> assertOrder(
				DISCOUNT_PRODUCT, filter, orderBy(priceDiscount(DESC, REFERENCE)), null, PREFER_INDEX_SCAN, 3, 1, 2
			),
			() -> assertOrder(
				DISCOUNT_PRODUCT, filter, orderBy(priceDiscount(ASC, REFERENCE)), null, PREFER_INDEX_SCAN, 2, 1, 3
			)
		);
	}

	/**
	 * Checks the slots on both sides of the boundary. Product 4 takes the third price slot and product 5 starts
	 * the descending key segment. If product 4 fell through, product 5 would precede it in that segment.
	 */
	@Test
	void fillsIndexPriceSegmentBeforeDescendingFallback() {
		final FilterBy filter = filterBy(or(
			and(priceInCurrency(CZK), priceValidIn(VALID_AT)),
			entityPrimaryKeyInSet(1, 5)
		));
		final OrderBy order = orderBy(segments(
			segment(orderBy(priceNatural(ASC)), limit(3)),
			segment(orderBy(entityPrimaryKeyNatural(DESC)))
		));
		assertAll(
			() -> assertOrder(DATED_PRODUCT, filter, order, page(3, 1), PREFER_INDEX_SCAN, 4),
			() -> assertOrder(DATED_PRODUCT, filter, order, page(4, 1), PREFER_INDEX_SCAN, 5)
		);
	}

	/**
	 * Adds a sellable CZK price to the product.
	 *
	 * @param product   product receiving the price
	 * @param priceId   product-local price identifier
	 * @param priceList price list name
	 * @param amount    price in CZK
	 * @param validity  validity range, or null for a price valid at every moment
	 * @return the product builder with the added price
	 */
	@Nonnull
	private static EntityBuilder addPrice(
		@Nonnull EntityBuilder product, int priceId, @Nonnull String priceList, int amount,
		@Nullable DateTimeRange validity
	) {
		final BigDecimal price = BigDecimal.valueOf(amount);
		return product.setPrice(priceId, priceList, CZK, price, BigDecimal.ZERO, price, validity, true);
	}

	/**
	 * Builds the mixed filter with disjoint arms and a conjunctive set of prefetch candidates.
	 *
	 * @return filter for the three natural-order fixtures
	 */
	@Nonnull
	private static FilterBy mixedNaturalFilter() {
		return filterBy(
			entityPrimaryKeyInSet(NATURAL_KEYS),
			or(
				and(entityPrimaryKeyInSet(54), priceInCurrency(CZK), priceValidIn(VALID_AT)),
				and(
					entityPrimaryKeyInSet(52, 53),
					priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT)
				)
			)
		);
	}

	/**
	 * Supplies the only key in the single-source collection when the planner needs explicit prefetch candidates.
	 *
	 * @param route requested execution route
	 * @return a key filter for prefetching, or null for the unrestricted index query
	 */
	@Nullable
	private static FilterConstraint prefetchCandidates(@Nonnull DebugMode route) {
		return route == PREFER_PREFETCHING ? entityPrimaryKeyInSet(54) : null;
	}

	/**
	 * Runs the query through the public session API and checks its execution telemetry and primary-key order.
	 *
	 * @param entityType collection to query
	 * @param filter     filter for the case
	 * @param order      order for the case
	 * @param pagination optional page requirement
	 * @param route      requested execution route
	 * @param expected   expected primary keys in returned order
	 */
	private void assertOrder(
		@Nonnull String entityType, @Nonnull FilterBy filter, @Nonnull OrderBy order, @Nullable Page pagination,
		@Nonnull DebugMode route, @Nonnull int... expected
	) {
		assertOrder(entityType, filter, order, pagination, route, null, expected);
	}

	/**
	 * Checks the route and primary-key order returned by the public session API for the given tax mode.
	 *
	 * @param entityType collection to query
	 * @param filter     filter for the case
	 * @param order      order for the case
	 * @param pagination optional page requirement
	 * @param route      requested execution route
	 * @param priceMode  requested tax mode, or null to use the default
	 * @param expected   expected primary keys in returned order
	 */
	private void assertOrder(
		@Nonnull String entityType, @Nonnull FilterBy filter, @Nonnull OrderBy order, @Nullable Page pagination,
		@Nonnull DebugMode route, @Nullable QueryPriceMode priceMode, @Nonnull int... expected
	) {
		final EvitaResponse<SealedEntity> response = this.evita.queryCatalog(
			CATALOG,
			session -> {
				return session.query(
					query(
						collection(entityType), filter, order,
						require(
							entityFetch(priceContentRespectingFilter()), pagination, queryTelemetry(), debug(route),
							priceMode == null ? null : priceType(priceMode)
						)
					),
					SealedEntity.class
				);
			}
		);
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry, "The query must return telemetry");
		final boolean prefetched = PlanPreference.prefetched(response);
		final OptionalLong prefetchMetric = telemetry.getMetric(PREFETCHED);
		final int[] actual = response.getPrimaryKeys();
		final String observation = "Requested " + route + ", EXECUTION_PREFETCH=" + prefetched +
			", PREFETCHED=" + prefetchMetric + ", keys=" + Arrays.toString(actual);
		final boolean expectPrefetch = route == PREFER_PREFETCHING;
		assertAll(
			observation,
			() -> assertEquals(expectPrefetch, prefetched, "EXECUTION_PREFETCH phase"),
			() -> assertEquals(OptionalLong.of(expectPrefetch ? 1L : 0L), prefetchMetric, "PREFETCHED metric"),
			() -> assertArrayEquals(expected, actual)
		);
	}
}
