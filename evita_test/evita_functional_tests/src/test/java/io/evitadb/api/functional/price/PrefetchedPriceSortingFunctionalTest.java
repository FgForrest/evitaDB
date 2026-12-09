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
import io.evitadb.api.query.Query;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.Page;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Currency;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.and;
import static io.evitadb.api.query.QueryConstraints.collection;
import static io.evitadb.api.query.QueryConstraints.debug;
import static io.evitadb.api.query.QueryConstraints.entityFetch;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyInSet;
import static io.evitadb.api.query.QueryConstraints.entityPrimaryKeyNatural;
import static io.evitadb.api.query.QueryConstraints.filterBy;
import static io.evitadb.api.query.QueryConstraints.limit;
import static io.evitadb.api.query.QueryConstraints.or;
import static io.evitadb.api.query.QueryConstraints.orderBy;
import static io.evitadb.api.query.QueryConstraints.page;
import static io.evitadb.api.query.QueryConstraints.priceBetween;
import static io.evitadb.api.query.QueryConstraints.priceContentRespectingFilter;
import static io.evitadb.api.query.QueryConstraints.priceDiscount;
import static io.evitadb.api.query.QueryConstraints.priceInCurrency;
import static io.evitadb.api.query.QueryConstraints.priceInPriceLists;
import static io.evitadb.api.query.QueryConstraints.priceNatural;
import static io.evitadb.api.query.QueryConstraints.priceValidIn;
import static io.evitadb.api.query.QueryConstraints.queryTelemetry;
import static io.evitadb.api.query.QueryConstraints.require;
import static io.evitadb.api.query.QueryConstraints.segment;
import static io.evitadb.api.query.QueryConstraints.segments;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Checks that price ordering and pagination agree between index and prefetch executions.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@DisplayName("Price ordering across index and prefetch routes")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag(ENGINE)
@Tag(PRICE)
@Tag(ORDER)
class PrefetchedPriceSortingFunctionalTest implements EvitaTestSupport {
	private static final String CATALOG = "prefetchedPriceSorting";
	private static final String PRODUCT = "Product";
	private static final String BASIC = "basic";
	private static final String OTHER = "other";
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final OffsetDateTime VALID_AT = OffsetDateTime.parse("2024-06-01T00:00:00Z");

	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates products with indexed CZK prices to exercise the two filter branches.
	 */
	@BeforeAll
	void setUp() {
		this.paths = createTestPaths(getClass().getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(CATALOG).updateViaNewSession(this.evita);
		this.evita.updateCatalog(CATALOG, session -> {
			session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			session.upsertEntity(session.createNewEntity(PRODUCT, 1)
				.setPrice(1, OTHER, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 2)
				.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			final BigDecimal twenty = BigDecimal.valueOf(20);
			session.upsertEntity(session.createNewEntity(PRODUCT, 5)
				.setPrice(1, BASIC, CZK, twenty, BigDecimal.ZERO, twenty, true));

			final BigDecimal hundred = BigDecimal.valueOf(100);
			final BigDecimal fifty = BigDecimal.valueOf(50);
			session.upsertEntity(session.createNewEntity(PRODUCT, 71)
				.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN,
					DateTimeRange.between(VALID_AT.minusYears(2), VALID_AT.minusYears(1)), true)
				.setPrice(2, BASIC, CZK, hundred, BigDecimal.ZERO, hundred,
					DateTimeRange.between(VALID_AT.minusDays(1), VALID_AT.plusDays(1)), true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 72)
				.setPrice(1, OTHER, CZK, fifty, BigDecimal.ZERO, fifty, true));

			final BigDecimal thirty = BigDecimal.valueOf(30);
			session.upsertEntity(session.createNewEntity(PRODUCT, 73)
				.setPrice(1, OTHER, CZK, hundred, BigDecimal.ZERO, hundred, true)
				.setPrice(2, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 74)
				.setPrice(1, BASIC, CZK, twenty, BigDecimal.ZERO, twenty, true)
				.setPrice(2, OTHER, CZK, thirty, BigDecimal.ZERO, thirty, true));
		});
	}

	/**
	 * Closes the engine and removes the fixture's test files.
	 */
	@AfterAll
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Checks discount ordering when the filter supplies only a currency.
	 */
	@Test
	@DisplayName("Orders discounts consistently with a currency-only filter")
	void shouldOrderDiscountsWithCurrencyOnly() {
		final FilterBy filter = filterBy(entityPrimaryKeyInSet(1, 5), priceInCurrency(CZK));
		final OrderBy order = orderBy(priceDiscount(DESC, BASIC));
		assertAll(
			() -> assertRouteParity(filter, order, page(1, 1), new int[] {5}),
			() -> assertRouteParity(filter, order, null, new int[] {5, 1})
		);
	}

	/**
	 * Checks natural price ordering across a currency branch and a currency-and-list branch.
	 */
	@Test
	@DisplayName("Orders prices consistently across currency and price-list branches")
	void shouldOrderPricesAcrossCurrencyAndPriceListBranches() {
		assertPagedAndFullOrder(mixedPriceFilter(1, 5, priceInPriceLists(BASIC)), orderBy(priceNatural(ASC)), 1, 5);
	}

	/**
	 * Checks that sorting uses the valid basic price from the dated branch and the other price from the index.
	 */
	@Test
	void shouldOrderByValidPriceAcrossDatedAndCurrencyOnlyBranches() {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(71, 72),
			or(
				and(entityPrimaryKeyInSet(71), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT)),
				and(entityPrimaryKeyInSet(72), priceInCurrency(CZK))
			)
		);
		assertPagedAndFullOrder(filter, orderBy(priceNatural(ASC)), 72, 71);
	}

	/**
	 * Checks the first page when a product matches the currency-only branch and the price-list branch.
	 */
	@Test
	void shouldPickSameFirstProductWhenCurrencyBranchOverlapsPriceListBranch() {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(73, 74),
			or(
				and(entityPrimaryKeyInSet(73), priceInCurrency(CZK)),
				and(entityPrimaryKeyInSet(73, 74), priceInCurrency(CZK), priceInPriceLists(OTHER))
			)
		);
		assertRouteParity(filter, orderBy(priceNatural(ASC)), page(1, 1), new int[] {73});
	}

	/**
	 * Checks descending ordering with the higher price supplied by the index branch.
	 */
	@Test
	void shouldOrderDescendingWithHigherIndexedPrice() {
		assertPagedAndFullOrder(mixedPriceFilter(5, 1, priceInPriceLists(OTHER)), orderBy(priceNatural(DESC)), 5, 1);
	}

	/**
	 * Checks which record goes into a limited segment and which continues to the next segment.
	 */
	@Test
	void shouldPickSegmentWinnerAcrossPriceBranches() {
		final OrderBy order = orderBy(segments(
			segment(orderBy(priceNatural(ASC)), limit(1)),
			segment(orderBy(entityPrimaryKeyNatural(DESC)))
		));
		assertPagedAndFullOrder(mixedPriceFilter(1, 5, priceInPriceLists(BASIC)), order, 1, 5);
	}

	/**
	 * Checks discount parity when only the prefetched branch has a reference price.
	 */
	@Test
	void shouldOrderDiscountsAcrossPriceBranchesWithOneReference() {
		final FilterBy filter = mixedPriceFilter(1, 5, priceInPriceLists(BASIC));
		assertAll(
			() -> assertPagedAndFullOrder(filter, orderBy(priceDiscount(ASC, BASIC)), 5, 1),
			() -> assertPagedAndFullOrder(filter, orderBy(priceDiscount(DESC, BASIC)), 5, 1)
		);
	}

	/**
	 * Checks that equal discounts retain primary key order across the two record sources.
	 */
	@Test
	void shouldKeepKeyOrderForEqualDiscountsAcrossPriceBranches() {
		final BigDecimal twenty = BigDecimal.valueOf(20);
		final FilterBy filter = mixedPriceFilter(2, 5, and(priceInPriceLists(BASIC), priceBetween(twenty, twenty)));
		assertAll(
			() -> assertPagedAndFullOrder(filter, orderBy(priceDiscount(ASC, BASIC)), 2, 5),
			() -> assertPagedAndFullOrder(filter, orderBy(priceDiscount(DESC, BASIC)), 2, 5)
		);
	}

	/**
	 * Builds a filter that can prefetch one branch and keeps the currency-only branch on the index.
	 *
	 * @param currencyOnlyKey entity selected by the currency-only branch
	 * @param prefetchedKey entity selected by the prefetched branch
	 * @param priceFilter additional criteria of the prefetched branch
	 * @return the filter with both branches
	 */
	@Nonnull
	private static FilterBy mixedPriceFilter(
		int currencyOnlyKey,
		int prefetchedKey,
		@Nonnull FilterConstraint priceFilter
	) {
		return filterBy(
			entityPrimaryKeyInSet(currencyOnlyKey, prefetchedKey),
			or(
				and(entityPrimaryKeyInSet(currencyOnlyKey), priceInCurrency(CZK)),
				and(entityPrimaryKeyInSet(prefetchedKey), priceInCurrency(CZK), priceFilter)
			)
		);
	}

	/**
	 * Checks that sorting agrees for both one-entity pages and for the complete result.
	 *
	 * @param filter query filter
	 * @param order query order
	 * @param firstKey expected first primary key
	 * @param secondKey expected second primary key
	 */
	private void assertPagedAndFullOrder(
		@Nonnull FilterBy filter,
		@Nonnull OrderBy order,
		int firstKey,
		int secondKey
	) {
		assertAll(
			() -> assertRouteParity(filter, order, page(1, 1), new int[] {firstKey}),
			() -> assertRouteParity(filter, order, page(2, 1), new int[] {secondKey}),
			() -> assertRouteParity(filter, order, null, new int[] {firstKey, secondKey})
		);
	}

	/**
	 * Checks the indexed order and compares it with the order produced by prefetching.
	 *
	 * @param filter query filter
	 * @param order price ordering
	 * @param pagination optional page restriction
	 * @param expectedKeys expected indexed keys in order
	 */
	private void assertRouteParity(
		@Nonnull FilterBy filter,
		@Nonnull OrderBy order,
		@Nullable Page pagination,
		@Nonnull int[] expectedKeys
	) {
		final int[] indexed = execute(filter, order, pagination, PREFER_INDEX_SCAN);
		assertAll(
			() -> assertArrayEquals(expectedKeys, indexed, "Index order"),
			() -> assertArrayEquals(indexed, execute(filter, order, pagination, PREFER_PREFETCHING), "Prefetch order")
		);
	}

	/**
	 * Executes the collection's query plan and verifies the execution route from its response.
	 *
	 * @param filter query filter
	 * @param order price ordering
	 * @param pagination optional page restriction
	 * @param route requested execution preference
	 * @return returned primary keys in order
	 */
	@Nonnull
	private int[] execute(
		@Nonnull FilterBy filter,
		@Nonnull OrderBy order,
		@Nullable Page pagination,
		@Nonnull DebugMode route
	) {
		final Query query = query(
			collection(PRODUCT), filter, order,
			require(entityFetch(priceContentRespectingFilter()), pagination, queryTelemetry(), debug(route))
		);
		return this.evita.queryCatalog(CATALOG, session -> {
			final EvitaResponse<SealedEntity> response = session.query(query, SealedEntity.class);
			(route == PREFER_PREFETCHING ? PlanPreference.PREFETCH : PlanPreference.INDEX_SCAN).assertTaken(response);
			return response.getPrimaryKeys();
		});
	}
}
