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
import io.evitadb.api.query.OrderConstraint;
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.HistogramContract.Bucket;
import io.evitadb.api.requestResponse.extraResult.PriceHistogram;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric;
import io.evitadb.core.Evita;
import io.evitadb.core.query.response.ServerEntityDecorator;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.api.query.require.QueryPriceMode.WITH_TAX;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares reference queries and selling-price reads across the query routes for a bundle with mixed VAT.
 */
@DisplayName("Mixed-VAT bundle price routes")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(PRICE)
class MixedVatBundlePriceRouteFunctionalTest {

	private static final String MIXED_VAT_PRICES = "MixedVatBundlePrices";
	private static final int BUNDLE = 1;
	private static final int PLAIN_PRODUCT = 2;
	private static final int UNIFORM_VAT_BUNDLE = 3;
	private static final String SALE = "sale";
	private static final String BASIC = "basic";
	private static final String PARTIAL = "partial";
	private static final String SELECTION_FORMULA_DESCRIPTION = "APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE";
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final BigDecimal VAT_21 = new BigDecimal("21");
	private static final BigDecimal BUNDLE_GROSS = new BigDecimal("13.47");
	private static final String MIXED_VAT_MESSAGE =
		"Prices have to have same tax rate in order to compute selling price!";

	/**
	 * Stores bundles and a plain product with distinct selling prices and discounts.
	 *
	 * @param evita database hosting the fixture
	 */
	@DataSet(value = MIXED_VAT_PRICES, destroyAfterClass = true)
	void setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT).withPrice(2).updateVia(session);
			session.upsertEntity(
				session.createNewEntity(PRODUCT, BUNDLE)
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
					.setPrice(1, SALE, EUR, 1, new BigDecimal("5.00"), BigDecimal.ZERO, new BigDecimal("5.00"), true)
					.setPrice(2, SALE, EUR, 2, new BigDecimal("7.00"), VAT_21, new BigDecimal("8.47"), true)
					.setPrice(3, BASIC, EUR, 1, new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), true)
					.setPrice(4, BASIC, EUR, 2, new BigDecimal("8.00"), VAT_21, new BigDecimal("9.68"), true)
			);
			session.upsertEntity(
				session.createNewEntity(PRODUCT, PLAIN_PRODUCT)
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.NONE)
					.setPrice(1, SALE, EUR, new BigDecimal("10.00"), VAT_21, new BigDecimal("12.10"), true)
					.setPrice(2, BASIC, EUR, new BigDecimal("15.00"), VAT_21, new BigDecimal("18.15"), true)
					.setPrice(3, PARTIAL, EUR, new BigDecimal("15.00"), VAT_21, new BigDecimal("18.15"), true)
			);
			session.upsertEntity(
				session.createNewEntity(PRODUCT, UNIFORM_VAT_BUNDLE)
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
					.setPrice(1, SALE, EUR, 1, new BigDecimal("5.00"), BigDecimal.ZERO, new BigDecimal("5.00"), true)
					.setPrice(2, SALE, EUR, 2, new BigDecimal("8.47"), BigDecimal.ZERO, new BigDecimal("8.47"), true)
					.setPrice(3, BASIC, EUR, 1, new BigDecimal("6.00"), BigDecimal.ZERO, new BigDecimal("6.00"), true)
					.setPrice(4, BASIC, EUR, 2, new BigDecimal("8.00"), VAT_21, new BigDecimal("9.68"), true)
					.setPrice(
						5, PARTIAL, EUR, 2, new BigDecimal("15.47"), BigDecimal.ZERO, new BigDecimal("15.47"), true
					)
			);
		});
	}

	/**
	 * Fetches entities and checks the exception from the subsequent selling-price read on each route.
	 *
	 * @param route query planning preference
	 * @param evita database hosting the fixture
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(value = DebugMode.class, names = {"PREFER_PREFETCHING", "PREFER_INDEX_SCAN"})
	@UseDataSet(MIXED_VAT_PRICES)
	@DisplayName("fetches both entities and throws when reading the mixed-VAT selling price")
	void shouldThrowWhenRetrievingMixedVatSellingPrice(@Nonnull DebugMode route, @Nonnull Evita evita) {
		final SealedEntity bundle = fetchBundle(evita, route);
		final EvitaInvalidUsageException exception =
			assertThrowsExactly(EvitaInvalidUsageException.class, bundle::getPriceForSale);
		assertEquals(MIXED_VAT_MESSAGE, exception.getMessage());
	}

	/**
	 * Checks the strict read on the same decorator after it has cached an engine selection.
	 *
	 * @param evita database hosting the fixture
	 */
	@Test
	@UseDataSet(MIXED_VAT_PRICES)
	@DisplayName("throws when reading the selling price after an indexed selection on the same decorator")
	void shouldThrowWhenReadingSellingPriceAfterIndexedSelection(@Nonnull Evita evita) {
		final ServerEntityDecorator bundle =
			assertInstanceOf(ServerEntityDecorator.class, fetchBundle(evita, PREFER_PREFETCHING));
		assertTrue(bundle.getIndexedPriceForSale(null).isPresent());
		final EvitaInvalidUsageException exception =
			assertThrowsExactly(EvitaInvalidUsageException.class, bundle::getPriceForSale);
		assertEquals(MIXED_VAT_MESSAGE, exception.getMessage());
	}

	/**
	 * Fetches both entities with prices and returns the mixed-VAT bundle.
	 *
	 * @param evita database hosting the fixture
	 * @param route query planning preference
	 * @return the fetched bundle
	 */
	@Nonnull
	private static SealedEntity fetchBundle(@Nonnull Evita evita, @Nonnull DebugMode route) {
		final Query request = query(
			collection(PRODUCT), sellingPriceFilter(BUNDLE, null),
			require(entityFetch(priceContentRespectingFilter()), priceType(WITH_TAX), queryTelemetry(plan()))
		);
		final EvitaResponse<SealedEntity> response = execute(evita, request, SealedEntity.class, route);
		assertArrayEquals(new int[]{BUNDLE, PLAIN_PRODUCT}, response.getPrimaryKeys());
		return response.getRecordData().getFirst();
	}

	/**
	 * Adds the planning preference, executes the query, and checks whether the price filter evaluated the bodies.
	 *
	 * @param evita database hosting the fixture
	 * @param request query with its normal requirements
	 * @param resultType requested record type
	 * @param route query planning preference
	 * @param <T> record type
	 * @return the response with records and any extra results
	 */
	@Nonnull
	private static <T extends Serializable> EvitaResponse<T> execute(
		@Nonnull Evita evita, @Nonnull Query request, @Nonnull Class<T> resultType, @Nonnull DebugMode route
	) {
		final RequireConstraint[] original = request.getRequire().getChildren();
		final RequireConstraint[] requirements = Arrays.copyOf(original, original.length + 1);
		requirements[original.length] = debug(route);
		final Query routedQuery = query(
			request.getHead(), request.getFilterBy(), request.getOrderBy(), require(requirements)
		);
		try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
			final EvitaResponse<T> response = session.query(routedQuery, resultType);
			final boolean prefetched = route == PREFER_PREFETCHING;
			final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
			assertNotNull(telemetry);
			final FormulaPlan executedPlan = telemetry.getPlan();
			assertNotNull(executedPlan);
			assertAll(
				() -> assertEquals(prefetched, PlanPreference.prefetched(response), "Prefetch phase"),
				() -> assertEquals(
					prefetched ? 1L : 0L, telemetry.getMetric(StepMetric.PREFETCHED).orElseThrow(), "Body filtering"
				),
				() -> assertEquals(prefetched, hasExecutedSelection(executedPlan), "Executed price selection")
			);
			return response;
		}
	}

	/**
	 * Finds a computed selection node. The price filter is the only filter offering a prefetch alternative here.
	 *
	 * @param plan formula plan or a child node
	 * @return whether the subtree contains a computed prefetch alternative
	 */
	private static boolean hasExecutedSelection(@Nonnull FormulaPlan plan) {
		return (SELECTION_FORMULA_DESCRIPTION.equals(plan.description()) && plan.resultCount() != null) ||
			plan.children().stream().anyMatch(MixedVatBundlePriceRouteFunctionalTest::hasExecutedSelection);
	}

	/**
	 * Selects one bundle and the plain product and their EUR selling prices, with an optional price range.
	 *
	 * @param bundle primary key of the bundle to include
	 * @param priceRange optional price bounds
	 * @return selling filter for both products
	 */
	@Nonnull
	private static FilterBy sellingPriceFilter(int bundle, @Nullable FilterConstraint priceRange) {
		return filterBy(
			entityPrimaryKeyInSet(bundle, PLAIN_PRODUCT), priceInCurrency(EUR), priceInPriceLists(SALE), priceRange
		);
	}

	/**
	 * Verifies the returned reference keys and their order under both planning preferences.
	 *
	 * @param evita database hosting the fixture
	 * @param filter query filter
	 * @param order optional price ordering
	 * @param expectedKeys expected primary keys in result order
	 */
	private static void assertReferenceParity(
		@Nonnull Evita evita,
		@Nonnull FilterBy filter,
		@Nullable OrderConstraint order,
		@Nonnull List<Integer> expectedKeys
	) {
		final Query request = query(
			collection(PRODUCT), filter, orderBy(order), require(priceType(WITH_TAX), queryTelemetry(plan()))
		);
		assertAll(
			() -> assertEquals(
				expectedKeys, keys(execute(evita, request, EntityReference.class, PREFER_INDEX_SCAN)), "Indexed keys"
			),
			() -> assertEquals(
				expectedKeys, keys(execute(evita, request, EntityReference.class, PREFER_PREFETCHING)),
				"Prefetched keys"
			)
		);
	}

	/**
	 * Reads the returned references in result order.
	 *
	 * @param response query response containing references
	 * @return primary keys in result order
	 */
	@Nonnull
	private static List<Integer> keys(@Nonnull EvitaResponse<EntityReference> response) {
		return response.getRecordData().stream().map(EntityReference::getPrimaryKey).toList();
	}

	/**
	 * Compares route outcomes for queries returning only entity references.
	 */
	@Nested
	@DisplayName("Reference queries")
	class ReferenceQueries {

		/**
		 * Filters the references at the exact gross selling total of the bundle.
		 *
		 * @param evita database hosting the fixture
		 */
		@Test
		@UseDataSet(MIXED_VAT_PRICES)
		@DisplayName("matches the exact gross total on both routes")
		void shouldMatchBundleWhenGrossTotalEqualsRange(@Nonnull Evita evita) {
			assertReferenceParity(
				evita, sellingPriceFilter(BUNDLE, priceBetween(BUNDLE_GROSS, BUNDLE_GROSS)),
				null, List.of(BUNDLE)
			);
		}

		/**
		 * Compares ordering by the two products' gross selling prices.
		 *
		 * @param direction ascending or descending ordering
		 * @param evita database hosting the fixture
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(OrderDirection.class)
		@UseDataSet(MIXED_VAT_PRICES)
		@DisplayName("orders by the gross selling price on both routes")
		void shouldOrderReferencesWhenSortingBySellingPrice(@Nonnull OrderDirection direction, @Nonnull Evita evita) {
			assertReferenceParity(
				evita, sellingPriceFilter(BUNDLE, null), priceNatural(direction),
				direction == ASC ? List.of(PLAIN_PRODUCT, BUNDLE) : List.of(BUNDLE, PLAIN_PRODUCT)
			);
		}

		/**
		 * Compares ordering by the differences between gross selling and reference prices.
		 *
		 * @param direction ascending or descending ordering
		 * @param evita database hosting the fixture
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(OrderDirection.class)
		@UseDataSet(MIXED_VAT_PRICES)
		@DisplayName("orders by the discount against the reference list on both routes")
		void shouldOrderReferencesWhenSortingByDiscount(@Nonnull OrderDirection direction, @Nonnull Evita evita) {
			assertReferenceParity(
				evita, sellingPriceFilter(BUNDLE, null), priceDiscount(direction, BASIC),
				direction == ASC ? List.of(BUNDLE, PLAIN_PRODUCT) : List.of(PLAIN_PRODUCT, BUNDLE)
			);
		}

		/**
		 * Compares discounts when only the reference list has mixed VAT.
		 *
		 * @param evita database hosting the fixture
		 */
		@Test
		@UseDataSet(MIXED_VAT_PRICES)
		@DisplayName("orders a uniform-VAT sale against a mixed-VAT reference list")
		void shouldOrderByDiscountWhenOnlyReferenceHasMixedVat(@Nonnull Evita evita) {
			assertReferenceParity(
				evita, sellingPriceFilter(UNIFORM_VAT_BUNDLE, null), priceDiscount(ASC, BASIC),
				List.of(UNIFORM_VAT_BUNDLE, PLAIN_PRODUCT)
			);
		}

		/**
		 * Checks that the missing reference is filled from the sale, giving a EUR 7.00 discount against EUR 6.05.
		 *
		 * @param evita database hosting the fixture
		 */
		@Test
		@UseDataSet(MIXED_VAT_PRICES)
		@DisplayName("fills the unmatched reference component from the selling list")
		void shouldOrderByDiscountWhenReferenceLacksAnIndexedComponent(@Nonnull Evita evita) {
			assertReferenceParity(
				evita, sellingPriceFilter(UNIFORM_VAT_BUNDLE, null), priceDiscount(DESC, PARTIAL),
				List.of(UNIFORM_VAT_BUNDLE, PLAIN_PRODUCT)
			);
		}

		/**
		 * Compares reference keys and the buckets and bounds of the gross selling price histogram.
		 *
		 * @param evita database hosting the fixture
		 */
		@Test
		@UseDataSet(MIXED_VAT_PRICES)
		@DisplayName("returns the same price histogram on both routes")
		void shouldReturnSameBucketsWhenRequestingPriceHistogram(@Nonnull Evita evita) {
			final Query request = query(
				collection(PRODUCT), sellingPriceFilter(BUNDLE, null),
				require(priceType(WITH_TAX), priceHistogram(3), queryTelemetry(plan()))
			);
			final EvitaResponse<EntityReference> indexed =
				execute(evita, request, EntityReference.class, PREFER_INDEX_SCAN);
			final PriceHistogram indexedHistogram = indexed.getExtraResult(PriceHistogram.class);
			assertAll(
				() -> assertEquals(List.of(BUNDLE, PLAIN_PRODUCT), keys(indexed), "Indexed keys"),
				() -> assertExpectedHistogram(indexedHistogram),
				() -> {
					final EvitaResponse<EntityReference> prefetched =
						execute(evita, request, EntityReference.class, PREFER_PREFETCHING);
					assertAll(
						() -> assertEquals(keys(indexed), keys(prefetched), "Primary key parity"),
						() -> assertEquals(
							indexedHistogram, prefetched.getExtraResult(PriceHistogram.class), "Histogram parity"
						)
					);
				}
			);
		}
	}

	/**
	 * Verifies the expected histogram bounds, count, bucket thresholds, counts and frequencies.
	 *
	 * @param histogram histogram produced by the index route
	 */
	private static void assertExpectedHistogram(@Nullable PriceHistogram histogram) {
		assertNotNull(histogram, "Indexed histogram");
		assertEquals(0, new BigDecimal("12.10").compareTo(histogram.getMin()), "Minimum");
		assertEquals(0, BUNDLE_GROSS.compareTo(histogram.getMax()), "Maximum");
		assertEquals(2, histogram.getOverallCount());
		final Bucket[] buckets = histogram.getBuckets();
		assertEquals(3, buckets.length);
		assertBucket(buckets[0], "12.10", 1, "50");
		assertBucket(buckets[1], "12.56", 0, "0");
		assertBucket(buckets[2], "13.02", 1, "50");
	}

	/**
	 * Checks one requested histogram bucket.
	 *
	 * @param bucket bucket under test
	 * @param threshold expected inclusive lower bound
	 * @param occurrences expected count
	 * @param frequency expected percentage
	 */
	private static void assertBucket(
		@Nonnull Bucket bucket, @Nonnull String threshold, int occurrences, @Nonnull String frequency
	) {
		assertAll(
			() -> assertEquals(0, new BigDecimal(threshold).compareTo(bucket.threshold()), "Threshold"),
			() -> assertEquals(occurrences, bucket.occurrences(), "Count"),
			() -> assertEquals(0, new BigDecimal(frequency).compareTo(bucket.relativeFrequency()), "Frequency"),
			() -> assertTrue(bucket.requested(), "Requested")
		);
	}

}
