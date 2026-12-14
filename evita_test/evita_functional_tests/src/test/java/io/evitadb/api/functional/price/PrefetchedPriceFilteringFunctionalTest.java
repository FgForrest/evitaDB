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

import io.evitadb.api.configuration.CacheOptions;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.filter.Or;
import io.evitadb.api.query.filter.PriceBetween;
import io.evitadb.api.query.head.Collection;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.EntityFetch;
import io.evitadb.api.query.require.Page;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.Entity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.predicate.PriceContractSerializablePredicate;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.PriceHistogram;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.core.Evita;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.test.TestTags.CACHE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FILTER;
import static io.evitadb.test.TestTags.PRICE;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises price filters with an additional fetched price list and with a reused heap-cache price predicate.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Price filtering with an additional fetched price list")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag(ENGINE)
@Tag(FILTER)
@Tag(PRICE)
class PrefetchedPriceFilteringFunctionalTest implements EvitaTestSupport {
	private static final String CATALOG = "prefetchedPriceFiltering";
	private static final String ARCHIVE_CATALOG = "catalogWidePriceFiltering";
	private static final String PRODUCT = "Product";
	private static final String ARCHIVE_ITEM = "ArchiveItem";
	private static final String VALIDITY_PRODUCT = "ValidityProduct";
	private static final String HISTOGRAM_PRODUCT = "HistogramProduct";
	private static final String URL = "url";
	private static final String BASIC = "basic";
	private static final String OTHER = "other";
	private static final String SECONDARY = "secondary";
	private static final String APPROVAL = "approval";
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final OffsetDateTime VALID_AT = OffsetDateTime.parse("2026-03-01T00:00:00Z");
	private static final int[] BASIC_PRODUCT = {2};
	private static final String SELECTION_FORMULA_DESCRIPTION = "APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE";

	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates collection fixtures for price filters and a separate catalog for the cross-collection lookup.
	 */
	@BeforeAll
	void setUp() {
		this.paths = createTestPaths(getClass().getSimpleName());
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(CATALOG).updateViaNewSession(this.evita);
		this.evita.updateCatalog(CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute(URL, String.class, attribute -> attribute.uniqueGlobally())
				.updateVia(session);
			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withPrice()
				.withGlobalAttribute(URL)
				.updateVia(session);
			session.upsertEntity(session.createNewEntity(PRODUCT, 1)
				.setAttribute(URL, "/product-1")
				.setPrice(1, OTHER, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 2)
				.setAttribute(URL, "/product-2")
				.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true)
				.setPrice(2, OTHER, CZK, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 3)
				.setAttribute(URL, "/product-3")
				.setPrice(1, OTHER, EUR, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 4)
				.setAttribute(URL, "/product-4")
				.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN,
					DateTimeRange.until(VALID_AT.minusDays(1)), true));

			final BigDecimal twenty = BigDecimal.valueOf(20);
			final DateTimeRange expired = DateTimeRange.until(VALID_AT.minusDays(1));
			session.upsertEntity(session.createNewEntity(PRODUCT, 5)
				.setAttribute(URL, "/product-5")
				.setPrice(1, BASIC, CZK, twenty, BigDecimal.ZERO, twenty, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 11)
				.setAttribute(URL, "/p11")
				.setPrice(1, BASIC, CZK, twenty, BigDecimal.ZERO, twenty, DateTimeRange.since(VALID_AT), true)
				.setPrice(2, SECONDARY, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, expired, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 12)
				.setAttribute(URL, "/p12")
				.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
				.setPrice(1, BASIC, CZK, 1, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, expired, true)
				.setPrice(2, BASIC, CZK, 2, twenty, BigDecimal.ZERO, twenty, true));
			session.upsertEntity(session.createNewEntity(PRODUCT, 13)
				.setAttribute(URL, "/p13")
				.setPrice(1, BASIC, CZK, twenty, BigDecimal.ZERO, twenty, true));
			final BigDecimal four = BigDecimal.valueOf(4);
			final BigDecimal six = BigDecimal.valueOf(6);
			session.upsertEntity(session.createNewEntity(PRODUCT, 14)
				.setAttribute(URL, "/p14")
				.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
				.setPrice(1, BASIC, CZK, 1, four, BigDecimal.ZERO, four, true)
				.setPrice(2, BASIC, CZK, 2, six, BigDecimal.ZERO, six, true)
				.setPrice(3, OTHER, CZK, 3, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));

			session.defineEntitySchema(VALIDITY_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			session.upsertEntity(session.createNewEntity(VALIDITY_PRODUCT, 1)
				.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			session.upsertEntity(session.createNewEntity(VALIDITY_PRODUCT, 6)
				.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN,
					DateTimeRange.until(VALID_AT.minusDays(1)), true)
				.setPrice(2, APPROVAL, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN,
					DateTimeRange.since(VALID_AT), true));

			session.defineEntitySchema(HISTOGRAM_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			session.upsertEntity(session.createNewEntity(HISTOGRAM_PRODUCT, 3)
				.setPrice(1, OTHER, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			final BigDecimal expiredPrice = BigDecimal.valueOf(5);
			final BigDecimal validPrice = BigDecimal.valueOf(12);
			session.upsertEntity(session.createNewEntity(HISTOGRAM_PRODUCT, 6)
				.setPriceInnerRecordHandling(PriceInnerRecordHandling.NONE)
				.setPrice(1, BASIC, CZK, expiredPrice, BigDecimal.ZERO, expiredPrice,
					DateTimeRange.until(VALID_AT.minusDays(1)), true)
				.setPrice(2, BASIC, CZK, validPrice, BigDecimal.ZERO, validPrice,
					DateTimeRange.since(VALID_AT), true));
		});
		this.evita.defineCatalog(ARCHIVE_CATALOG).updateViaNewSession(this.evita);
		this.evita.updateCatalog(ARCHIVE_CATALOG, session -> {
			session.getCatalogSchema().openForWrite()
				.withAttribute(URL, String.class, attribute -> attribute.uniqueGlobally())
				.updateVia(session);
			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey().withPrice().withGlobalAttribute(URL).updateVia(session);
			session.defineEntitySchema(ARCHIVE_ITEM)
				.withoutGeneratedPrimaryKey().withPriceIndexedInScope(Scope.ARCHIVED).withGlobalAttribute(URL)
				.updateVia(session);
			final BigDecimal twenty = BigDecimal.valueOf(20);
			session.upsertEntity(session.createNewEntity(PRODUCT, 1)
				.setAttribute(URL, "/p1")
				.setPrice(1, BASIC, CZK, twenty, BigDecimal.ZERO, twenty, true));
			session.upsertEntity(session.createNewEntity(ARCHIVE_ITEM, 2)
				.setAttribute(URL, "/a2")
				.setPrice(1, APPROVAL, CZK, twenty, BigDecimal.ZERO, twenty, true));
		});
	}

	/**
	 * Closes the catalog and removes its test data.
	 */
	@AfterAll
	void tearDown() {
		this.evita.close();
		cleanupTestPaths(this.paths);
	}

	/**
	 * Tests the routes for which the query explicitly names the collection.
	 */
	@Nested
	@DisplayName("Forced query routes")
	class ForcedRoutes {

		/**
		 * Verifies list membership when no currency establishes a selling-price context.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Matches the filtered price list without a currency")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldMatchOnlyFilteredPriceList(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2), priceInPriceLists(BASIC)
			), route), BASIC_PRODUCT);
		}

		/**
		 * Verifies that an additional price in a different currency cannot satisfy a currency constraint.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Matches the filtered currency across price lists")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldMatchOnlyFilteredCurrency(@Nonnull DebugMode route) {
			assertRoute(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(2, 3), priceInCurrency(CZK)
			), route), BASIC_PRODUCT);
		}

		/**
		 * Checks that only prices in the filtered list that are valid at the given moment match.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Matches valid prices in the filtered price list")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldMatchValidPricesInFilteredList(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2, 4), priceInPriceLists(BASIC), priceValidIn(VALID_AT)
			), route), BASIC_PRODUCT);
		}

		/**
		 * Verifies that a valid price in a list outside the filtered and fetched lists can satisfy its own branch.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Evaluates validity independently of a price list in another branch")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldKeepValidityIndependentOfPriceListInAnotherBranch(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(VALIDITY_PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 6),
				or(and(entityPrimaryKeyInSet(6), priceValidIn(VALID_AT)),
					and(entityPrimaryKeyInSet(1), priceInPriceLists(BASIC)))
			), route), new int[] {1, 6});
		}

		/**
		 * Checks that the validity branch can match a price outside the request's price list.
		 */
		@Test
		@DisplayName("Matches a valid price outside the other branch's price list")
		void shouldKeepPriceListsLocalToTheirBranch() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(1, 6),
				or(
					and(entityPrimaryKeyInSet(6), priceValidIn(VALID_AT), priceInCurrency(CZK)),
					and(entityPrimaryKeyInSet(1), priceInPriceLists(BASIC), priceInCurrency(CZK))
				)
			);
			final EvitaRequest request = new EvitaRequest(
				query(collection(VALIDITY_PRODUCT), filters), VALID_AT, SealedEntity.class, null
			);
			assertTrue(request.isSellingPriceContextAvailable());
			assertArrayEquals(new String[] {BASIC}, request.getRequiresPriceLists());
			assertEquals(CZK, request.getRequiresCurrency());
			assertEquals(VALID_AT, request.getRequiresPriceValidIn());

			assertPriceRouteParity(VALIDITY_PRODUCT, filters, 1, 6);
		}

		/**
		 * Checks that a range without a local currency can match a price in a different currency.
		 */
		@Test
		@DisplayName("Matches a range in a currency outside the other branch")
		void shouldKeepCurrencyLocalToItsBranch() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(2, 3),
				or(
					and(priceInPriceLists(OTHER), priceBetween(BigDecimal.TEN, BigDecimal.TEN)),
					and(entityPrimaryKeyInSet(2), priceInCurrency(CZK))
				)
			);
			final EvitaRequest request = new EvitaRequest(
				query(collection(PRODUCT), filters), VALID_AT, SealedEntity.class, null
			);
			assertTrue(request.isSellingPriceContextAvailable());
			assertArrayEquals(new String[] {OTHER}, request.getRequiresPriceLists());
			assertEquals(CZK, request.getRequiresCurrency());
			assertNull(request.getRequiresPriceValidIn());

			assertPriceRouteParity(PRODUCT, filters, 2, 3);
		}

		/**
		 * Checks that a range without local validity can match an expired price.
		 */
		@Test
		@DisplayName("Matches a range without applying the other branch's validity moment")
		void shouldKeepValidityLocalToItsBranch() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(4, 5),
				or(
					and(
						priceInPriceLists(BASIC), priceInCurrency(CZK), priceBetween(BigDecimal.TEN, BigDecimal.TEN)
					),
					and(entityPrimaryKeyInSet(5), priceValidIn(VALID_AT))
				)
			);
			final EvitaRequest request = new EvitaRequest(
				query(collection(PRODUCT), filters), VALID_AT, SealedEntity.class, null
			);
			assertTrue(request.isSellingPriceContextAvailable());
			assertArrayEquals(new String[] {BASIC}, request.getRequiresPriceLists());
			assertEquals(CZK, request.getRequiresCurrency());
			assertEquals(VALID_AT, request.getRequiresPriceValidIn());

			assertPriceRouteParity(PRODUCT, filters, 4, 5);
		}

		/**
		 * Checks that a price-list branch without local validity can match an expired price.
		 */
		@Test
		@DisplayName("Matches a price list without applying the other branch's validity moment")
		void shouldKeepValidityLocalWhenFilteringByPriceListInAnotherBranch() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(4, 5),
				or(
					and(entityPrimaryKeyInSet(4), priceInPriceLists(BASIC), priceInCurrency(CZK)),
					and(entityPrimaryKeyInSet(5), priceValidIn(VALID_AT))
				)
			);
			assertPriceRouteParity(PRODUCT, filters, 4, 5);
		}

		/**
		 * Checks that a currency-only branch can match a price outside the other branch's price list.
		 */
		@Test
		@DisplayName("Matches a currency-only branch outside the other branch's price list")
		void shouldKeepCurrencyOnlyBranchFreeOfOtherBranchPriceLists() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(1, 3, 5),
				or(
					and(entityPrimaryKeyInSet(5), priceInPriceLists(BASIC), priceInCurrency(CZK)),
					and(entityPrimaryKeyInSet(1, 3), priceInCurrency(CZK))
				)
			);
			final EvitaRequest request = new EvitaRequest(
				query(collection(PRODUCT), filters), VALID_AT, SealedEntity.class, null
			);
			assertTrue(request.isSellingPriceContextAvailable());
			assertArrayEquals(new String[] {BASIC}, request.getRequiresPriceLists());
			assertEquals(CZK, request.getRequiresCurrency());
			assertNull(request.getRequiresPriceValidIn());

			assertPriceRouteParity(PRODUCT, filters, 1, 5);
		}

		/**
		 * Checks that a currency-only branch can match a price that is not valid at the other branch's moment.
		 */
		@Test
		@DisplayName("Matches a currency-only branch without applying the other branch's validity moment")
		void shouldKeepCurrencyOnlyBranchFreeOfOtherBranchValidity() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(3, 4, 5),
				or(
					and(entityPrimaryKeyInSet(3, 4), priceInCurrency(CZK)),
					and(
						entityPrimaryKeyInSet(5), priceInPriceLists(BASIC), priceInCurrency(CZK), priceValidIn(VALID_AT)
					)
				)
			);
			final EvitaRequest request = new EvitaRequest(
				query(collection(PRODUCT), filters), VALID_AT, SealedEntity.class, null
			);
			assertTrue(request.isSellingPriceContextAvailable());
			assertArrayEquals(new String[] {BASIC}, request.getRequiresPriceLists());
			assertEquals(CZK, request.getRequiresCurrency());
			assertEquals(VALID_AT, request.getRequiresPriceValidIn());

			assertPriceRouteParity(PRODUCT, filters, 4, 5);
		}

		/**
		 * Checks that a currency-only branch can match a price that is not valid at the other branch's moment when no
		 * branch names a price list.
		 */
		@Test
		@DisplayName("Matches a currency-only branch without another branch's validity and with no price lists")
		void shouldKeepCurrencyOnlyBranchFreeOfOtherBranchValidityWithoutPriceLists() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(3, 4, 5),
				or(
					and(entityPrimaryKeyInSet(3, 4), priceInCurrency(CZK)),
					and(entityPrimaryKeyInSet(5), priceInCurrency(CZK), priceValidIn(VALID_AT))
				)
			);
			final EvitaRequest request = new EvitaRequest(
				query(collection(PRODUCT), filters), VALID_AT, SealedEntity.class, null
			);
			assertFalse(request.isSellingPriceContextAvailable());
			assertEquals(CZK, request.getRequiresCurrency());
			assertEquals(VALID_AT, request.getRequiresPriceValidIn());

			assertPriceRouteParity(PRODUCT, filters, 4, 5);
		}

		/**
		 * Verifies that the histogram uses the valid selling price when validity and price lists
		 * are in separate branches.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Uses the valid selling price in the histogram across disjunctive filters")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldUseValidSellingPriceInHistogramAcrossBranches(@Nonnull DebugMode route) {
			final EvitaResponse<SealedEntity> response = execute(collection(HISTOGRAM_PRODUCT), filterBy(
				entityPrimaryKeyInSet(3, 6),
				or(and(entityPrimaryKeyInSet(6), priceValidIn(VALID_AT)),
					and(priceInCurrency(CZK), priceInPriceLists(BASIC)))
			), route, priceHistogram(10));
			assertRoute(route, response, new int[] {6});
			final PriceHistogram histogram = response.getExtraResult(PriceHistogram.class);
			assertNotNull(histogram);
			assertEquals(1, histogram.getOverallCount());
			assertEquals(1, histogram.getBuckets().length);
			assertEquals(1, histogram.getBuckets()[0].occurrences());
			assertEquals(BigDecimal.valueOf(12), histogram.getMin().stripTrailingZeros());
			assertEquals(BigDecimal.valueOf(12), histogram.getMax().stripTrailingZeros());
		}

		/**
		 * Checks that the range excludes an in-range price in the additional list and an out-of-range basic price.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Matches prices in range in the filtered price list")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldMatchPricesInRangeInFilteredList(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2, 5), priceInPriceLists(BASIC), priceBetween(BigDecimal.TEN, BigDecimal.TEN)
			), route), BASIC_PRODUCT);
		}

		/**
		 * Checks that the range uses the sum of the two prices in the selected list.
		 *
		 * @param route query route to request
		 */
		@DisplayName("Matches the sum in the filtered list without a currency")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldMatchSumInFilteredPriceList(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(14), priceInPriceLists(BASIC), priceBetween(BigDecimal.TEN, BigDecimal.TEN)
			), route), new int[] {14});
		}

		/**
		 * Verifies that the lower-priority price of ten cannot satisfy the range branch for product 11.
		 *
		 * @param route query route to request
		 */
		@DisplayName("Uses list priority in the range disjunct")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldUseListPriorityInRangeDisjunct(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(11, 13), rangeOrValidity()
			), route), new int[] {13});
		}

		/**
		 * Checks that negating the indexed range retains both products, including the bundle with an expired price.
		 *
		 * @param route query route to request
		 */
		@DisplayName("Uses the indexed range inside a negation")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldUseRangeInsideNegation(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(12, 13),
				not(and(priceInPriceLists(BASIC), priceBetween(BigDecimal.TEN, BigDecimal.TEN))),
				or(entityPrimaryKeyInSet(12, 13), priceValidIn(VALID_AT))
			), route), new int[] {12, 13});
		}

		/**
		 * Checks that the indexed range inside `userFilter` rejects both products, despite the expired price of ten.
		 *
		 * @param route query route to request
		 */
		@DisplayName("Uses the indexed range inside a user filter")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldUseRangeInsideUserFilter(@Nonnull DebugMode route) {
			assertIndexedPriceFilter(route, execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(12, 13), priceInPriceLists(BASIC),
				userFilter(priceBetween(BigDecimal.TEN, BigDecimal.TEN)),
				or(entityPrimaryKeyInSet(12, 13), priceValidIn(VALID_AT))
			), route), new int[0]);
		}

		/**
		 * Checks that defining a selling-price context still limits the filter to the selected list.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Matches the filtered price list with a currency")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldMatchFilteredPriceListWithCurrency(@Nonnull DebugMode route) {
			final EvitaResponse<SealedEntity> response = execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2), priceInPriceLists(BASIC), priceInCurrency(CZK)
			), route);
			assertRoute(route, response, BASIC_PRODUCT);
			if (route == PREFER_PREFETCHING) {
				assertTrue(hasSelectionFormula(response), "The list filter offers a prefetched alternative");
				final FormulaPlan prefetchPlan = getExecutedPlan(response);
				assertTrue(
					hasExecutedSelectionFormula(prefetchPlan),
					() -> "The list selection should execute in the prefetched plan: " + prefetchPlan
				);
			}
		}

		/**
		 * Checks that a complete context lets the validity translator use a prefetched selling-price filter.
		 */
		@Test
		@DisplayName("Uses the prefetched validity filter with a complete selling-price context")
		void shouldUsePrefetchedValidityFilterWhenSellingPriceContextIsAvailable() {
			final EvitaResponse<SealedEntity> response = execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2, 4), priceInPriceLists(BASIC), priceInCurrency(CZK), priceValidIn(VALID_AT)
			), PREFER_PREFETCHING);

			final FormulaPlan prefetchPlan = getExecutedPlan(response);
			assertAll(
				() -> assertRoute(PREFER_PREFETCHING, response, BASIC_PRODUCT),
				() -> assertTrue(hasSelectionFormula(response), "The validity filter offers a prefetched alternative"),
				() -> assertTrue(
					hasExecutedSelectionFormula(prefetchPlan),
					() -> "The validity selection should execute in the prefetched plan: " + prefetchPlan
				)
			);
		}

		/**
		 * Checks that a complete context lets the range translator apply the amount predicate to the selling price.
		 */
		@Test
		@DisplayName("Uses the prefetched range filter with a complete selling-price context")
		void shouldUsePrefetchedRangeFilterWhenSellingPriceContextIsAvailable() {
			final EvitaResponse<SealedEntity> response = execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2, 5), priceInPriceLists(BASIC), priceInCurrency(CZK),
				priceBetween(BigDecimal.TEN, BigDecimal.TEN)
			), PREFER_PREFETCHING);

			assertAll(
				() -> assertRoute(PREFER_PREFETCHING, response, BASIC_PRODUCT),
				() -> assertTrue(hasSelectionFormula(response), "The range filter offers a prefetched alternative")
			);
		}

		/**
		 * Checks that matching local validity lets the range filter run on prefetched selling prices.
		 */
		@Test
		@DisplayName("Executes the prefetched range filter with a matching validity moment")
		void shouldExecutePrefetchedRangeFilterWhenValidityMomentMatches() {
			final FilterBy filters = filterBy(
				entityPrimaryKeyInSet(1, 2, 5), priceInPriceLists(BASIC), priceInCurrency(CZK), priceValidIn(VALID_AT),
				priceBetween(BigDecimal.TEN, BigDecimal.TEN)
			);
			final EvitaResponse<SealedEntity> indexed = execute(collection(PRODUCT), filters, PREFER_INDEX_SCAN);
			final EvitaResponse<SealedEntity> prefetched = execute(collection(PRODUCT), filters, PREFER_PREFETCHING);
			assertRoute(PREFER_INDEX_SCAN, indexed, BASIC_PRODUCT);
			assertRoute(PREFER_PREFETCHING, prefetched, indexed.getPrimaryKeys());
			final FormulaPlan prefetchPlan = getExecutedPlan(prefetched);
			assertTrue(
				hasExecutedSelectionFormula(prefetchPlan),
				() -> "The range selection should execute in the prefetched plan: " + prefetchPlan
			);
		}

		/**
		 * Checks the contents of the response independently of whether filtering widens.
		 *
		 * @param route query route to exercise
		 */
		@DisplayName("Returns the additionally fetched prices on the matching entity")
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
		void shouldReturnAdditionalPricesOnMatchingEntity(@Nonnull DebugMode route) {
			final EvitaResponse<SealedEntity> response = execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(2), priceInPriceLists(BASIC)
			), route);
			assertIndexedPriceFilter(route, response, BASIC_PRODUCT);
			assertEquals(
				Set.of(BASIC, OTHER),
				response.getRecordData().getFirst().getPrices().stream()
					.map(PriceContract::priceList)
					.collect(Collectors.toSet())
			);
		}
	}

	/**
	 * Builds the disjunction shared by the forced and default planning policy cases.
	 *
	 * @return the range on prioritized lists or validity branch for product 13
	 */
	@Nonnull
	private static Or rangeOrValidity() {
		return or(
			and(priceInPriceLists(BASIC, SECONDARY), priceBetween(BigDecimal.TEN, BigDecimal.TEN)),
			and(entityPrimaryKeyInSet(13), priceValidIn(VALID_AT))
		);
	}

	/**
	 * Tests collection lookups that prefetch under the default planning policy.
	 */
	@Nested
	@DisplayName("Globally unique lookups with a named collection")
	class DefaultPlanLookups {
		/**
		 * A globally unique attribute lookup drives prefetching under the default policy.
		 */
		@DisplayName("Matches the filtered price list")
		@Test
		void shouldMatchFilteredListWithGlobalLookup() {
			final EvitaResponse<SealedEntity> response = execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(1, 2), attributeInSet(URL, "/product-1", "/product-2"), priceInPriceLists(BASIC)
			), null);
			assertIndexedPriceFilter(PREFER_PREFETCHING, response, BASIC_PRODUCT);
		}

		/**
		 * Checks that list priority still applies to the range when the default plan prefetches from a unique lookup.
		 */
		@DisplayName("Uses list priority in the range disjunct")
		@Test
		void shouldUseListPriorityInRangeDisjunctWithGlobalLookup() {
			final EvitaResponse<SealedEntity> response = execute(collection(PRODUCT), filterBy(
				entityPrimaryKeyInSet(11, 13), attributeInSet(URL, "/p11", "/p13"), rangeOrValidity()
			), null);
			assertIndexedPriceFilter(PREFER_PREFETCHING, response, new int[] {13});
		}
	}

	/**
	 * Tests catalog-wide price membership against prefetched decorators.
	 */
	@Nested
	@DisplayName("Catalog-wide price lookups")
	class CatalogWideLookups {
		/**
		 * The catalog-wide lookup evaluates the price constraint against the fetched entity bodies.
		 */
		@DisplayName("Matches the filtered price list")
		@Test
		void shouldMatchFilteredListWithoutCollection() {
			final EvitaResponse<SealedEntity> response = execute(null, filterBy(
				attributeInSet(URL, "/product-1", "/product-2"), priceInPriceLists(BASIC)
			), null);
			assertRoute(PREFER_PREFETCHING, response, BASIC_PRODUCT);
		}

		/**
		 * Checks that the validity branch cannot see a price hidden by the decorator in the catalog-wide lookup.
		 */
		@DisplayName("Uses only visible prices for membership")
		@Test
		void shouldUseOnlyVisiblePricesWhenFilteringWithoutCollection() {
			final EvitaResponse<SealedEntity> response = execute(ARCHIVE_CATALOG, null, filterBy(
				attributeInSet(URL, "/p1", "/a2"),
				or(and(attributeInSet(URL, "/a2"), priceValidIn(VALID_AT)),
					and(attributeInSet(URL, "/p1"), priceInPriceLists(BASIC)))
			), null, null);
			assertTrue(PlanPreference.prefetched(response));
			assertEquals(
				List.of(new EntityReference(PRODUCT, 1)),
				response.getRecordData().stream()
					.map(entity -> new EntityReference(entity.getType(), entity.getPrimaryKeyOrThrowException()))
					.toList()
			);
		}

		/**
		 * Checks catalog-wide membership when a valid price in the additional list is visible.
		 */
		@Test
		@DisplayName("Matches a valid basic price when the additional list also has a valid price")
		void shouldMatchValidPricesInFilteredListWhenCollectionIsUnknown() {
			final EvitaResponse<SealedEntity> response = execute(null, filterBy(
				attributeInSet(URL, "/product-1", "/product-2", "/product-4"),
				priceInPriceLists(BASIC), priceValidIn(VALID_AT)
			), null);

			assertRoute(PREFER_PREFETCHING, response, BASIC_PRODUCT);
		}
	}

	/**
	 * Exercises prefetching in read-only sessions where a heap-cache hit can reuse an earlier price predicate.
	 */
	@Nested
	@Tag(CACHE)
	@DisplayName("Price filtering with the heap entity cache enabled")
	@TestInstance(TestInstance.Lifecycle.PER_CLASS)
	class HeapCacheRoutes {
		private static final String CACHE_CATALOG = "cachedPriceFiltering";
		private static final String PREMIUM = "premium";

		private TestPaths cachePaths;
		private Evita cachedEvita;

		/**
		 * Creates a committed product catalog and enables periodic cache admission.
		 */
		@BeforeAll
		void setUpCache() {
			this.cachePaths = createTestPaths(getClass().getSimpleName());
			final CacheOptions cacheOptions = CacheOptions.builder()
				.enabled(true)
				.reevaluateEachSeconds(1)
				.anteroomRecordCount(10_000)
				.minimalComplexityThreshold(1)
				.minimalUsageThreshold(1)
				.cacheSizeInBytes(1_000_000L)
				.build();
			this.cachedEvita = new Evita(newTestEvitaConfigurationBuilder(this.cachePaths).cache(cacheOptions).build());
			this.cachedEvita.defineCatalog(CACHE_CATALOG).updateViaNewSession(this.cachedEvita);
			this.cachedEvita.updateCatalog(CACHE_CATALOG, session -> {
				session.getCatalogSchema().openForWrite()
					.withAttribute(URL, String.class, attribute -> attribute.uniqueGlobally())
					.updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey().withPrice().withGlobalAttribute(URL).updateVia(session);
				session.upsertEntity(session.createNewEntity(PRODUCT, 1)
					.setAttribute(URL, "/p1")
					.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true)
					.setPrice(2, PREMIUM, CZK, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, true));
				session.upsertEntity(session.createNewEntity(PRODUCT, 2)
					.setAttribute(URL, "/p2")
					.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true)
					.setPrice(2, BASIC, EUR, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, true));
				session.upsertEntity(session.createNewEntity(PRODUCT, 3)
					.setAttribute(URL, "/p3")
					.setPrice(1, BASIC, EUR, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
				session.upsertEntity(session.createNewEntity(PRODUCT, 4)
					.setAttribute(URL, "/p4")
					.setPrice(1, BASIC, CZK, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true));
			});
			this.cachedEvita.makeCatalogAlive(CACHE_CATALOG);
		}

		/**
		 * Closes the isolated cache fixture and removes its data.
		 */
		@AfterAll
		void tearDownCache() {
			this.cachedEvita.close();
			cleanupTestPaths(this.cachePaths);
		}

		/**
		 * Checks that a catalog-wide premium lookup returns the same product after a basic lookup warms the cache.
		 */
		@Test
		@DisplayName("Matches the premium list with a cold cache and after a basic lookup")
		void shouldMatchCatalogWidePriceListAfterAnotherListWarmsCache() {
			final Query lookup = query(
				filterBy(attributeInSet(URL, "/p1"), priceInPriceLists(PREMIUM)),
				require(entityFetch(priceContentRespectingFilter()), queryTelemetry(plan()))
			);
			final EvitaResponse<SealedEntity> cold = read(lookup);
			assertCatalogWideMatch(cold, "Cold cache");

			final Entity cachedBody = warmCache(query(
				collection(PRODUCT),
				filterBy(attributeInSet(URL, "/p1"), entityPrimaryKeyInSet(1), priceInPriceLists(BASIC)),
				require(entityFetch(priceContentRespectingFilter()), queryTelemetry(plan()))
			));
			assertNotSame(cachedBody, loadedBody(cold), "The first lookup read a fresh body");
			final EvitaResponse<SealedEntity> hot = read(lookup);
			assertCatalogWideMatch(hot, "Hot cache");
			assertSame(cachedBody, loadedBody(hot), "The hot lookup reused the cached body");
		}

		/**
		 * Checks that a range query still uses the EUR index after a CZK lookup warms the cache.
		 */
		@Test
		@DisplayName("Uses the EUR price index after a CZK lookup warms the cache")
		void shouldUsePriceRangeIndexAfterAnotherCurrencyWarmsCache() {
			final Entity cachedBody = warmCache(currencyQuery(CZK, null, PREFER_PREFETCHING));
			final PriceBetween one = priceBetween(BigDecimal.ONE, BigDecimal.ONE);
			final EvitaResponse<SealedEntity> indexed = read(currencyQuery(EUR, one, PREFER_INDEX_SCAN));
			assertIndexedPriceFilter(PREFER_INDEX_SCAN, indexed, BASIC_PRODUCT);

			final EvitaResponse<SealedEntity> prefetched = read(currencyQuery(EUR, one, PREFER_PREFETCHING));
			assertIndexedPriceFilter(PREFER_PREFETCHING, prefetched, indexed.getPrimaryKeys());
			assertSame(cachedBody, loadedBody(prefetched), "The EUR lookup reused the cached body");
		}

		/**
		 * Checks that a cached EUR selling price cannot make an EUR-only product match a CZK query.
		 */
		@Test
		@DisplayName("Rejects a cached EUR-only product for a currency-only CZK query")
		void shouldRejectCachedProductPricedOnlyInAnotherCurrency() {
			assertCachedCurrencyParity(3, and(priceInPriceLists(BASIC), priceInCurrency(EUR)), EUR);
		}

		/**
		 * Checks that a product cached through an independent disjunct still matches its own currency.
		 */
		@Test
		@DisplayName("Matches a cached CZK product even when it had no EUR selling price")
		void shouldMatchCachedCurrencyWhenEarlierSellingPriceWasAbsent() {
			assertCachedCurrencyParity(4, or(
				entityPrimaryKeyInSet(4), and(priceInPriceLists(BASIC), priceInCurrency(EUR))
			), null, 4);
		}

		/**
		 * Checks that both planning preferences use the currency index after an EUR query warms the cache.
		 * The complementary lookup lets the test inspect the reused body when the positive lookup rejects it.
		 *
		 * @param primaryKey candidate to warm and filter
		 * @param warmingFilter price criteria and optional independent disjunct used for cache admission
		 * @param earlierSellingCurrency currency of the warming query's selling price, or null if absent
		 * @param expectedKeys expected matching product keys
		 */
		private void assertCachedCurrencyParity(
			int primaryKey, @Nonnull FilterConstraint warmingFilter, @Nullable Currency earlierSellingCurrency,
			@Nonnull int... expectedKeys
		) {
			final Query warmingQuery = currencyQuery(primaryKey, warmingFilter, PREFER_INDEX_SCAN);
			final Entity cachedBody = warmCache(warmingQuery);
			final Query currencyLookup = currencyQuery(primaryKey, priceInCurrency(CZK), PREFER_PREFETCHING);
			final EvitaRequest request = new EvitaRequest(currencyLookup, VALID_AT, SealedEntity.class, null);
			assertFalse(request.isSellingPriceContextAvailable());
			assertTrue(request.matchesRequiredPriceValidity(null));

			final EvitaResponse<SealedEntity> indexed = read(
				currencyQuery(primaryKey, priceInCurrency(CZK), PREFER_INDEX_SCAN)
			);
			assertIndexedPriceFilter(PREFER_INDEX_SCAN, indexed, expectedKeys);

			final EvitaResponse<SealedEntity> prefetched = read(currencyLookup);
			assertIndexedPriceFilter(PREFER_PREFETCHING, prefetched, indexed.getPrimaryKeys());
			final EvitaResponse<SealedEntity> returnedBody;
			if (prefetched.getRecordData().isEmpty()) {
				returnedBody = read(currencyQuery(primaryKey, not(priceInCurrency(CZK)), PREFER_PREFETCHING));
				assertIndexedPriceFilter(PREFER_PREFETCHING, returnedBody, new int[] {primaryKey});
			} else {
				returnedBody = prefetched;
			}
			assertSame(cachedBody, loadedBody(returnedBody), "The response reused the warmed body");
			final ServerEntityDecorator entity = assertInstanceOf(
				ServerEntityDecorator.class, returnedBody.getRecordData().getFirst()
			);
			final PriceContractSerializablePredicate pricePredicate = entity.getPricePredicate();
			assertEquals(EUR, pricePredicate.getCurrency());
			assertArrayEquals(new String[] {BASIC}, pricePredicate.getPriceLists());
			assertTrue(entity.isPriceForSaleContextAvailable());
			assertEquals(earlierSellingCurrency, entity.getPriceForSale().map(PriceContract::currency).orElse(null));
		}

		/**
		 * Submits the warming query until two read-only sessions reuse the same underlying entity body.
		 *
		 * @param warmingQuery the query whose price criteria should be cached
		 * @return the body reused by the entity cache
		 */
		@Nonnull
		private Entity warmCache(@Nonnull Query warmingQuery) {
			return await("heap entity cache hit").pollInterval(Duration.ofMillis(25)).atMost(Duration.ofSeconds(30))
				.until(() -> {
					final Entity first = loadedBody(read(warmingQuery));
					return first == loadedBody(read(warmingQuery)) ? first : null;
				}, Objects::nonNull);
		}

		/**
		 * Executes the query in a new read-only session.
		 *
		 * @param query query to execute
		 * @return the entities and query plan
		 */
		@Nonnull
		private EvitaResponse<SealedEntity> read(@Nonnull Query query) {
			return this.cachedEvita.queryCatalog(CACHE_CATALOG, session -> {
				return session.query(query, SealedEntity.class);
			});
		}

		/**
		 * Builds a collection query for product 2 with currency and an optional price range.
		 * The global URL lookup forces entity prefetch, so the index control identifies the same product by key.
		 *
		 * @param currency currency to filter by
		 * @param range optional price range
		 * @param route query route to request
		 * @return the query with the price fetch and formula telemetry
		 */
		@Nonnull
		private static Query currencyQuery(
			@Nonnull Currency currency, @Nullable PriceBetween range, @Nonnull DebugMode route
		) {
			return query(collection(PRODUCT), filterBy(
				route == PREFER_INDEX_SCAN ? null : attributeInSet(URL, "/p2"), entityPrimaryKeyInSet(2),
				priceInPriceLists(BASIC), priceInCurrency(currency), range
			), require(entityFetch(priceContentRespectingFilter()), queryTelemetry(plan()), debug(route)));
		}

		/**
		 * Targets one product by key so both routes can run with the same currency criteria.
		 *
		 * @param primaryKey candidate product
		 * @param currencyFilter filter to apply to the candidate
		 * @param route query route to request
		 * @return the query with the price fetch and formula telemetry
		 */
		@Nonnull
		private static Query currencyQuery(
			int primaryKey, @Nonnull FilterConstraint currencyFilter, @Nonnull DebugMode route
		) {
			return query(collection(PRODUCT), filterBy(entityPrimaryKeyInSet(primaryKey), currencyFilter),
				require(entityFetch(priceContentRespectingFilter()), queryTelemetry(plan()), debug(route)));
		}

		/**
		 * Checks the product identity returned by the prefetched catalog-wide lookup.
		 *
		 * @param response query result with telemetry
		 * @param cacheState description of the cache state for assertion messages
		 */
		private static void assertCatalogWideMatch(
			@Nonnull EvitaResponse<SealedEntity> response, @Nonnull String cacheState
		) {
			assertTrue(PlanPreference.prefetched(response), cacheState);
			assertEquals(List.of(new EntityReference(PRODUCT, 1)), response.getRecordData().stream()
				.map(entity -> new EntityReference(entity.getType(), entity.getPrimaryKeyOrThrowException()))
				.toList(), cacheState);
		}

		/**
		 * Gets the underlying body held by the single returned server decorator.
		 *
		 * @param response query result containing one product
		 * @return the entity body read from storage or reused from the heap cache
		 */
		@Nonnull
		private static Entity loadedBody(@Nonnull EvitaResponse<SealedEntity> response) {
			assertEquals(1, response.getRecordData().size());
			return assertInstanceOf(ServerEntityDecorator.class, response.getRecordData().getFirst())
				.getDelegate();
		}
	}

	/**
	 * Compares currency-only filtering, ordering and histograms on both planning routes.
	 */
	@Nested
	@DisplayName("Currency-only queries")
	class CurrencyRoutes {
		/**
		 * Checks currency membership even when the response fetch exposes prices in every currency.
		 */
		@Test
		@DisplayName("Filters by currency when fetching all prices")
		void shouldFilterByCurrencyWhenFetchingAllPrices() {
			assertCurrencyRouteParity(
				filterBy(entityPrimaryKeyInSet(2, 3), priceInCurrency(CZK)),
				entityFetch(priceContentAll()), null, null, 2
			);
		}

		/**
		 * Checks currency membership in the subtrahend of a negated filter inside a disjunction.
		 */
		@Test
		@DisplayName("Negates currency membership within a disjunction when fetching all prices")
		void shouldNegateCurrencyWithinDisjunctionWhenFetchingAllPrices() {
			assertCurrencyRouteParity(
				filterBy(
					entityPrimaryKeyInSet(2, 3, 5),
					or(
						and(entityPrimaryKeyInSet(2, 3), not(priceInCurrency(CZK))),
						entityPrimaryKeyInSet(5)
					)
				),
				entityFetch(priceContentAll()), null, null, 3, 5
			);
		}

		/**
		 * Checks the first page after sorting currency matches by descending price.
		 */
		@Test
		@DisplayName("Returns the highest priced currency match on the first page")
		void shouldReturnHighestPricedCurrencyMatchOnFirstPage() {
			assertCurrencyRouteParity(
				filterBy(entityPrimaryKeyInSet(4, 5), priceInCurrency(CZK)),
				entityFetch(priceContentRespectingFilter()), orderBy(priceNatural(DESC)), page(1, 1), 5
			);
		}

		/**
		 * Checks that discount ordering can use a currency match with a reference price before the fallback segment.
		 */
		@Test
		@DisplayName("Returns the currency match with a reference price before the fallback segment")
		void shouldReturnDiscountSortableCurrencyMatchBeforeFallback() {
			assertCurrencyRouteParity(
				filterBy(entityPrimaryKeyInSet(1, 5), priceInCurrency(CZK)),
				entityFetch(priceContentRespectingFilter()),
				orderBy(segments(
					segment(orderBy(priceDiscount(DESC, BASIC))),
					segment(orderBy(entityPrimaryKeyNatural(ASC)))
				)),
				page(1, 1), 5
			);
		}

		/**
		 * Compares the price histogram of the same currency matches on both routes.
		 */
		@Test
		@DisplayName("Includes currency matches in the price histogram")
		void shouldReturnPriceHistogramForCurrencyMatches() {
			final FilterBy filters = filterBy(entityPrimaryKeyInSet(4, 5), priceInCurrency(CZK));
			final EntityFetch fetch = entityFetch(priceContentRespectingFilter());
			final EvitaResponse<SealedEntity> indexed = execute(
				CATALOG, collection(PRODUCT), filters, PREFER_INDEX_SCAN, priceHistogram(10), fetch, null
			);
			final EvitaResponse<SealedEntity> prefetched = execute(
				CATALOG, collection(PRODUCT), filters, PREFER_PREFETCHING, priceHistogram(10), fetch, null
			);
			assertIndexedPriceFilter(PREFER_INDEX_SCAN, indexed, new int[] {4, 5});
			final PriceHistogram indexedHistogram = indexed.getExtraResult(PriceHistogram.class);
			assertNotNull(indexedHistogram);
			assertEquals(2, indexedHistogram.getOverallCount());
			assertIndexedPriceFilter(PREFER_PREFETCHING, prefetched, indexed.getPrimaryKeys());
			assertEquals(indexedHistogram, prefetched.getExtraResult(PriceHistogram.class));
		}

		/**
		 * Uses the same query on both routes and verifies the filtering alternative before comparing returned keys.
		 * The membership queries exercise the prefetched currency filter. The ordering queries require indexed records.
		 *
		 * @param filters price and primary-key constraints
		 * @param fetch entity fetch for the query
		 * @param ordering order to apply before pagination, or null for default ordering
		 * @param page requested page, or null for default pagination
		 * @param expectedKeys expected keys returned by the currency index
		 */
		private void assertCurrencyRouteParity(
			@Nonnull FilterBy filters, @Nonnull EntityFetch fetch, @Nullable OrderBy ordering,
			@Nullable Page page, @Nonnull int... expectedKeys
		) {
			final EvitaResponse<SealedEntity> indexed = execute(
				CATALOG, collection(PRODUCT), filters, PREFER_INDEX_SCAN, page, fetch, ordering
			);
			final EvitaResponse<SealedEntity> prefetched = execute(
				CATALOG, collection(PRODUCT), filters, PREFER_PREFETCHING, page, fetch, ordering
			);
			assertIndexedPriceFilter(PREFER_INDEX_SCAN, indexed, expectedKeys);
			assertTrue(PlanPreference.prefetched(prefetched), "The query should prefetch its candidates");
			if (ordering == null) {
				final FormulaPlan prefetchPlan = getExecutedPlan(prefetched);
				assertTrue(
					hasExecutedSelectionFormula(prefetchPlan),
					() -> "The currency selection should execute in the prefetched plan: " + prefetchPlan
				);
			} else {
				assertFalse(hasSelectionFormula(prefetched), "The currency index should provide records for ordering");
			}
			assertArrayEquals(
				indexed.getPrimaryKeys(), prefetched.getPrimaryKeys(),
				() -> "The prefetch route returned " + Arrays.toString(prefetched.getPrimaryKeys())
			);
		}
	}

	/**
	 * Executes a query that requests the additional price list and records the chosen plan.
	 *
	 * @param collection target collection, or null for a catalog-wide lookup
	 * @param filterBy   filter with the price constraints under test
	 * @param route      query route to request, or null for the default policy
	 * @return the entities and query telemetry
	 */
	@Nonnull
	private EvitaResponse<SealedEntity> execute(
		@Nullable Collection collection, @Nonnull FilterBy filterBy, @Nullable DebugMode route
	) {
		return execute(collection, filterBy, route, null);
	}

	/**
	 * Executes a query with an optional extra result alongside the price fetch and plan telemetry.
	 *
	 * @param collection  target collection, or null for a catalog-wide lookup
	 * @param filterBy    filter with the price constraints under test
	 * @param route       query route to request, or null for the default policy
	 * @param extraResult optional extra-result requirement
	 * @return the entities, query telemetry and requested extra result
	 */
	@Nonnull
	private EvitaResponse<SealedEntity> execute(
		@Nullable Collection collection, @Nonnull FilterBy filterBy, @Nullable DebugMode route,
		@Nullable RequireConstraint extraResult
	) {
		return execute(CATALOG, collection, filterBy, route, extraResult);
	}

	/**
	 * Executes a price query in the specified test catalog with the filter's prices and the additional list.
	 *
	 * @param catalog     target catalog
	 * @param collection  target collection, or null for a catalog-wide lookup
	 * @param filterBy    filter with the price constraints under test
	 * @param route       query route to request, or null for the default policy
	 * @param extraResult optional extra-result requirement
	 * @return the entities, query telemetry and requested extra result
	 */
	@Nonnull
	private EvitaResponse<SealedEntity> execute(
		@Nonnull String catalog, @Nullable Collection collection, @Nonnull FilterBy filterBy, @Nullable DebugMode route,
		@Nullable RequireConstraint extraResult
	) {
		return execute(catalog, collection, filterBy, route, extraResult,
			entityFetch(priceContentRespectingFilter(OTHER)), null);
	}

	/**
	 * Executes a price query with an explicit fetch and optional ordering.
	 *
	 * @param catalog target catalog
	 * @param collection target collection, or null for a catalog-wide lookup
	 * @param filterBy filter with the price constraints under test
	 * @param route query route to request, or null for the default policy
	 * @param additionalRequirement additional requirement, or null when none is needed
	 * @param fetch entity fetch for the query
	 * @param ordering order to apply before pagination, or null for default ordering
	 * @return the entities, query telemetry and requested extra result
	 */
	@Nonnull
	private EvitaResponse<SealedEntity> execute(
		@Nonnull String catalog, @Nullable Collection collection, @Nonnull FilterBy filterBy, @Nullable DebugMode route,
		@Nullable RequireConstraint additionalRequirement, @Nonnull EntityFetch fetch, @Nullable OrderBy ordering
	) {
		return this.evita.queryCatalog(catalog, session -> {
			return session.query(
				query(
					collection, filterBy, ordering,
					require(
						fetch,
						additionalRequirement,
						queryTelemetry(plan()),
						route == null ? null : debug(route)
					)
				),
				SealedEntity.class
			);
		});
	}

	/**
	 * Runs a collection query with both planning preferences and compares the matching entities.
	 *
	 * @param entityType collection to query
	 * @param filters price and primary-key constraints
	 * @param expected primary keys in the expected order
	 */
	private void assertPriceRouteParity(
		@Nonnull String entityType, @Nonnull FilterBy filters, @Nonnull int... expected
	) {
		final EvitaResponse<SealedEntity> indexed = execute(collection(entityType), filters, PREFER_INDEX_SCAN);
		assertRoute(PREFER_INDEX_SCAN, indexed, expected);
		final EvitaResponse<SealedEntity> prefetched = execute(collection(entityType), filters, PREFER_PREFETCHING);
		assertRoute(PREFER_PREFETCHING, prefetched, indexed.getPrimaryKeys());
	}

	/**
	 * Verifies whether the plan fetched entities ahead of filtering and returned the expected keys.
	 *
	 * @param route    expected execution route
	 * @param response query result with telemetry
	 * @param expected primary keys in the expected order
	 */
	private static void assertRoute(
		@Nonnull DebugMode route, @Nonnull EvitaResponse<SealedEntity> response, @Nonnull int[] expected
	) {
		assertAll(
			() -> assertEquals(route == PREFER_PREFETCHING, PlanPreference.prefetched(response), route.name()),
			() -> assertArrayEquals(
				expected, response.getPrimaryKeys(),
				() -> route + " answered " + Arrays.toString(response.getPrimaryKeys())
			)
		);
	}

	/**
	 * Checks that the executed collection formula relies on the index for price filtering.
	 *
	 * @param route    expected execution route
	 * @param response query result with formula plan telemetry
	 * @param expected primary keys in the expected order
	 */
	private static void assertIndexedPriceFilter(
		@Nonnull DebugMode route, @Nonnull EvitaResponse<SealedEntity> response, @Nonnull int[] expected
	) {
		assertAll(
			() -> assertRoute(route, response, expected),
			() -> assertFalse(hasSelectionFormula(response), route + " offered a prefetched price filter")
		);
	}

	/**
	 * Checks the formula plan from query telemetry for a selection node with a prefetched alternative.
	 *
	 * @param response query result with formula plan telemetry
	 * @return whether the executed plan contains a selection node
	 */
	private static boolean hasSelectionFormula(@Nonnull EvitaResponse<SealedEntity> response) {
		return hasSelectionFormula(getExecutedPlan(response));
	}

	/**
	 * Retrieves the filtering formula plan that answered the query.
	 *
	 * @param response query result with telemetry
	 * @return the executed filtering formula plan
	 */
	@Nonnull
	private static FormulaPlan getExecutedPlan(@Nonnull EvitaResponse<SealedEntity> response) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		final FormulaPlan executedPlan = telemetry.getPlan();
		assertNotNull(executedPlan);
		return executedPlan;
	}

	/**
	 * Finds a selection node whose result count shows it computed a bitmap.
	 *
	 * @param plan formula plan or a child node
	 * @return whether the subtree contains an executed selection node
	 */
	private static boolean hasExecutedSelectionFormula(@Nonnull FormulaPlan plan) {
		return (SELECTION_FORMULA_DESCRIPTION.equals(plan.description()) && plan.resultCount() != null) ||
			plan.children().stream().anyMatch(PrefetchedPriceFilteringFunctionalTest::hasExecutedSelectionFormula);
	}

	/**
	 * Finds a selection node by its plan description.
	 *
	 * @param plan formula plan or a child node
	 * @return whether the subtree contains a selection node
	 */
	private static boolean hasSelectionFormula(@Nonnull FormulaPlan plan) {
		return SELECTION_FORMULA_DESCRIPTION.equals(plan.description()) ||
			plan.children().stream().anyMatch(PrefetchedPriceFilteringFunctionalTest::hasSelectionFormula);
	}
}
