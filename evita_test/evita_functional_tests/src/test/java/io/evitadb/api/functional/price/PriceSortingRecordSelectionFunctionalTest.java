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
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.FilterBy;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.Page;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.extraResult.FormulaPlan;
import io.evitadb.api.requestResponse.extraResult.PriceHistogram;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.PlanPreference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.order.OrderDirection.DESC;
import static io.evitadb.api.query.require.DebugMode.PREFER_INDEX_SCAN;
import static io.evitadb.api.query.require.DebugMode.PREFER_PREFETCHING;
import static io.evitadb.api.query.require.QueryPriceMode.WITHOUT_TAX;
import static io.evitadb.api.query.require.QueryPriceMode.WITH_TAX;
import static io.evitadb.api.requestResponse.data.PriceInnerRecordHandling.LOWEST_PRICE;
import static io.evitadb.api.requestResponse.data.PriceInnerRecordHandling.NONE;
import static io.evitadb.api.requestResponse.data.PriceInnerRecordHandling.SUM;
import static io.evitadb.api.requestResponse.extraResult.QueryTelemetry.StepMetric.PREFETCHED;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.HISTOGRAM;
import static io.evitadb.test.TestTags.ORDER;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that price sorting uses a single sortable record per product. On the index route the selling price and
 * the discount reference come from the filter arm that admitted the product, and the price lookup stays in filter
 * order for filter shapes the arms cannot decide. Sorting leaves the filter formulas it does not need uncomputed.
 * The fixtures exercise index scans and prefetching through the session API. Each query verifies which route
 * actually ran through its execution telemetry.
 *
 * @author Jan Novotný, FG Forrest a.s. (c) 2026
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Price record selection for product ordering")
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
	/** Products with an expired, a currently valid and no discount reference price. */
	private static final String REFERENCE_VALIDITY_PRODUCT = "ReferenceValidityProduct";
	/** Products whose selling price depends on the filter arm that admits them, selectable by an indexed selector. */
	private static final String BRANCH_PRODUCT = "BranchProduct";
	/** Integer-priced products with overlapping price contexts and an indexed selector. */
	private static final String CONTEXT_PRODUCT = "PriceContextProduct";
	/** Products whose decimal currency amounts can tie at index precision. */
	private static final String DECIMAL_PRODUCT = "DecimalPriceProduct";
	/** Products of which a globally unique lookup can prefetch just one body. */
	private static final String LOOKUP_PRODUCT = "LookupProduct";
	/** Groups referenced by lookup products. */
	private static final String LOOKUP_GROUP = "LookupGroup";
	/** Reference from lookup products to groups. */
	private static final String GROUP_REFERENCE = "group";
	/** Group reference attribute used to sort lookup products. */
	private static final String GROUP_ORDER = "groupOrder";
	/** Reference list that contains an entity price absent from the price index. */
	private static final String OFF_INDEX = "offIndex";
	/** Reference list used when the first reference list has no eligible entry. */
	private static final String FALLBACK = "fallback";
	private static final String BASIC = "basic";
	private static final String VIP = "vip";
	private static final String OTHER = "other";
	private static final String REFERENCE = "reference";
	/** Reference list for discount ordering. */
	private static final String REF = "ref";
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final OffsetDateTime VALID_AT = OffsetDateTime.parse("2024-06-01T00:00:00Z");
	private static final int[] NATURAL_KEYS = {54, 52, 53};
	/** Ranks with a single BASIC price of 100 plus the primary key, ordered by that price descending. */
	private static final int[] LOOKUP_PRODUCT_KEYS_DESCENDING =
		IntStream.iterate(198, key -> key > 0, key -> key - 3).toArray();
	/** Plan description of a filter that can be evaluated on prefetched entities instead of the indexes. */
	private static final String PREFETCH_ALTERNATIVE = "APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE";

	private TestPaths paths;
	private Evita evita;

	/**
	 * Creates one product collection per scenario, from record selection, tax modes and validity through discounts,
	 * branch admission and overlapping price contexts to decimal precision.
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

			session.defineEntitySchema(REFERENCE_VALIDITY_PRODUCT)
				.withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			final EntityBuilder expiredReference = addPrice(
				session.createNewEntity(REFERENCE_VALIDITY_PRODUCT, 61), 1, BASIC, 10, null
			);
			session.upsertEntity(addPrice(
				expiredReference, 2, REF, 110, DateTimeRange.between(VALID_AT.minusYears(2), VALID_AT.minusYears(1))
			));
			final EntityBuilder validReference = addPrice(
				session.createNewEntity(REFERENCE_VALIDITY_PRODUCT, 62), 1, BASIC, 20, null
			);
			session.upsertEntity(addPrice(
				validReference, 2, REF, 30, DateTimeRange.between(VALID_AT.minusDays(1), VALID_AT.plusDays(1))
			));
			session.upsertEntity(addPrice(
				session.createNewEntity(REFERENCE_VALIDITY_PRODUCT, 63), 1, OTHER, 500, null
			));

			session.defineEntitySchema(BRANCH_PRODUCT).withoutGeneratedPrimaryKey().withPrice()
				.withAttribute("selector", Integer.class, attribute -> attribute.filterable()).updateVia(session);
			final int[] branchAmounts = {0, 50, 20, 30};
			for (int key = 1; key <= 3; key++) {
				final EntityBuilder product = session.createNewEntity(BRANCH_PRODUCT, key)
					.setAttribute("selector", key);
				addPrice(product, 1, BASIC, branchAmounts[key], null);
				if (key == 1) {
					addPrice(product, 2, OTHER, 5, null);
				}
				session.upsertEntity(product);
			}

			session.defineEntitySchema(CONTEXT_PRODUCT).withoutGeneratedPrimaryKey().withPrice()
				.withAttribute("selector", Integer.class, attribute -> attribute.filterable()).updateVia(session);
			final int[] basicAmounts = {0, 50, 20, 30, 30};
			final int[] otherAmounts = {0, 5, 65, 45, 28, 12};
			final int[] referenceAmounts = {0, 80, 90, 0, 35, 85};
			final int[] fallbackAmounts = {0, 180, 95, 55, 55, 95};
			final int[] offIndexAmounts = {0, 200, 58, 60};
			for (int key = 1; key <= 5; key++) {
				final EntityBuilder product = session.createNewEntity(CONTEXT_PRODUCT, key)
					.setAttribute("selector", key);
				if (key <= 4) {
					addPrice(product, 1, BASIC, basicAmounts[key], null);
				}
				addPrice(product, 2, OTHER, otherAmounts[key], null);
				if (referenceAmounts[key] > 0) {
					addPrice(product, 3, REF, referenceAmounts[key], key == 4 ?
						DateTimeRange.since(VALID_AT.plusDays(1)) : null);
				}
				addPrice(product, 4, FALLBACK, fallbackAmounts[key], null);
				if (key <= 3) {
					final BigDecimal reference = BigDecimal.valueOf(offIndexAmounts[key]);
					product.setPrice(5, OFF_INDEX, CZK, reference, BigDecimal.ZERO, reference, null, key != 1);
				}
				session.upsertEntity(product);
			}

			session.defineEntitySchema(DECIMAL_PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			final String[] decimalAmounts = {"20.004", "20.001", "40.000"};
			for (int key = 1; key <= decimalAmounts.length; key++) {
				final BigDecimal amount = new BigDecimal(decimalAmounts[key - 1]);
				final EntityBuilder product = session.createNewEntity(DECIMAL_PRODUCT, key)
					.setPrice(1, BASIC, CZK, amount, BigDecimal.ZERO, amount, null, true);
				session.upsertEntity(addPrice(product, 2, REF, 50, null));
			}
			populateLookupProducts(session);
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
	 * Checks discount order when a globally unique lookup prefetches just one product from the mixed price arms.
	 * A later page checks that the index route skips the keys before the page window in the same order.
	 *
	 * @param pageNumber requested page, starting at 1
	 * @param pageSize number of keys on a page
	 */
	@ParameterizedTest(name = "page {0} of size {1}")
	@CsvSource({"1, 100", "2, 20"})
	@DisplayName("Orders all discounts when a required prefetch loads one body")
	void shouldOrderDiscountsWhenOneBodyIsRequired(int pageNumber, int pageSize) {
		final FilterConstraint dated = and(ordinaryPriceRanks(1, 100), priceInCurrency(CZK), priceValidIn(VALID_AT));
		final FilterConstraint prioritized = and(ordinaryPriceRanks(101, 200), priceInCurrency(CZK),
			priceInPriceLists(VIP, BASIC));
		final OrderBy order = orderBy(priceDiscount(ASC, REFERENCE));
		final EvitaResponse<EntityReference> oracle = queryLookupProducts(
			filterBy(or(dated, prioritized)), order, page(1, 100)
		);
		assertFalse(PlanPreference.prefetched(oracle), "Oracle must use the indexes without prefetching");
		final int[] allKeys = oracle.getPrimaryKeys();
		assertEquals(66, allKeys.length, "Oracle must include all matching keys");

		final EvitaResponse<EntityReference> response = queryLookupProducts(
			filterBy(or(dated, prioritized, attributeEquals("lookup", "one-product"))),
			order,
			page(pageNumber, pageSize)
		);

		assertPartialPrefetch(response);
		assertEquals(allKeys.length, response.getTotalRecordCount(), "All matching keys must be counted");
		final int from = (pageNumber - 1) * pageSize;
		assertArrayEquals(
			Arrays.copyOfRange(allKeys, from, Math.min(from + pageSize, allKeys.length)), response.getPrimaryKeys()
		);
	}

	/**
	 * Checks natural price order with a shared selling context outside the disjunction that triggers the prefetch.
	 */
	@Test
	@DisplayName("Orders all selling prices when a required prefetch loads one body")
	void shouldOrderPricesWhenOneBodyIsRequired() {
		assertPartialPrefetchOrder(
			filterBy(
				or(ordinaryPriceRanks(1, 200), attributeEquals("lookup", "one-product")),
				priceInCurrency(CZK), priceInPriceLists(BASIC)
			),
			orderBy(priceNatural(DESC)),
			LOOKUP_PRODUCT_KEYS_DESCENDING
		);
	}

	/**
	 * Checks that an indexed price range and its relaxed histogram agree with the same query without the lookup.
	 */
	@Test
	@Tag(HISTOGRAM)
	@DisplayName("Builds the full price range histogram when a required prefetch loads one body")
	void shouldBuildPriceHistogramWhenOneBodyIsRequired() {
		final FilterConstraint lowerRanks = attributeInSet(
			"rank", LongStream.rangeClosed(1, 33).boxed().toArray(Long[]::new)
		);
		final FilterConstraint upperRanks = attributeInSet(
			"rank", LongStream.rangeClosed(34, 66).boxed().toArray(Long[]::new)
		);
		final FilterConstraint priceRange = userFilter(priceBetween(BigDecimal.valueOf(115), BigDecimal.valueOf(146)));
		final OrderBy order = orderBy(entityPrimaryKeyNatural(ASC));
		final EvitaResponse<EntityReference> oracle = queryLookupProducts(
			filterBy(or(lowerRanks, upperRanks), priceInCurrency(CZK), priceInPriceLists(BASIC), priceRange),
			order, page(1, 100), priceHistogram(10)
		);
		assertFalse(PlanPreference.prefetched(oracle), "Oracle must use the indexes without prefetching");
		assertTrue(Arrays.stream(oracle.getPrimaryKeys()).anyMatch(key -> key == 16), "Range must admit a variant");
		assertTrue(oracle.getPrimaryKeys().length < 66, "Range must exclude some candidates");
		final PriceHistogram expected = oracle.getExtraResult(PriceHistogram.class);
		assertNotNull(expected, "Oracle price histogram");

		final EvitaResponse<EntityReference> response = queryLookupProducts(
			filterBy(
				or(lowerRanks, upperRanks, attributeEquals("lookup", "one-product")),
				priceInCurrency(CZK), priceInPriceLists(BASIC), priceRange
			),
			order, page(1, 100), priceHistogram(10)
		);
		assertPartialPrefetch(response);
		final PriceHistogram actual = response.getExtraResult(PriceHistogram.class);
		assertNotNull(actual, "Price histogram with partial prefetch");
		assertAll(
			() -> assertArrayEquals(oracle.getPrimaryKeys(), response.getPrimaryKeys(), "Price range keys"),
			() -> assertEquals(expected.getOverallCount(), actual.getOverallCount(), "Histogram observation count"),
			() -> assertEquals(expected.getMin(), actual.getMin(), "Histogram minimum"),
			() -> assertEquals(expected.getMax(), actual.getMax(), "Histogram maximum"),
			() -> assertArrayEquals(expected.getBuckets(), actual.getBuckets(), "Histogram buckets")
		);
	}

	/**
	 * Checks the full attribute order when a required lookup prefetches just one of the listed products.
	 *
	 * @param useFilterOrder whether to take the requested rank order from the filter
	 */
	@ParameterizedTest(name = "attributeSetInFilter = {0}")
	@ValueSource(booleans = {false, true})
	@DisplayName("Orders all listed ranks when a required prefetch loads one body")
	void shouldOrderExactRanksWhenOneBodyIsRequired(boolean useFilterOrder) {
		final Long[] ranks = Arrays.stream(LOOKUP_PRODUCT_KEYS_DESCENDING).mapToLong(key -> key)
			.boxed().toArray(Long[]::new);
		assertPartialPrefetchOrder(
			filterBy(or(attributeInSet("rank", ranks), attributeEquals("lookup", "one-product"))),
			orderBy(useFilterOrder ? attributeSetInFilter("rank") : attributeSetExact("rank", ranks)),
			LOOKUP_PRODUCT_KEYS_DESCENDING
		);
	}

	/**
	 * Compares indexed pick-first reference order with the same order after a required lookup fetches one body.
	 *
	 * @param pageNumber requested page, starting at 1
	 * @param pageSize number of keys on a page
	 */
	@ParameterizedTest(name = "page {0} of size {1}")
	@CsvSource({"1, 100", "2, 20"})
	@DisplayName("Orders by the first reference when a required prefetch loads one body")
	void shouldOrderByFirstReferenceWhenOneBodyIsRequired(int pageNumber, int pageSize) {
		final FilterConstraint lowerRanks = ordinaryPriceRanks(1, 100);
		final FilterConstraint upperRanks = ordinaryPriceRanks(101, 200);
		final OrderBy order = orderBy(referenceProperty(GROUP_REFERENCE, attributeNatural(GROUP_ORDER, ASC)));
		final EvitaResponse<EntityReference> oracle = queryLookupProducts(
			filterBy(or(lowerRanks, upperRanks)), order, page(1, 100)
		);
		assertFalse(PlanPreference.prefetched(oracle), "Oracle must use the indexes without prefetching");
		final int[] allKeys = oracle.getPrimaryKeys();
		assertArrayEquals(LOOKUP_PRODUCT_KEYS_DESCENDING, allKeys, "Pick-first order of the indexed oracle");

		final EvitaResponse<EntityReference> response = queryLookupProducts(
			filterBy(or(lowerRanks, upperRanks, attributeEquals("lookup", "one-product"))),
			order,
			page(pageNumber, pageSize)
		);
		assertPartialPrefetch(response);
		assertEquals(allKeys.length, response.getTotalRecordCount(), "All matching keys must be counted");
		final int from = (pageNumber - 1) * pageSize;
		assertArrayEquals(
			Arrays.copyOfRange(allKeys, from, Math.min(from + pageSize, allKeys.length)), response.getPrimaryKeys(),
			"Pick-first order after partial prefetch"
		);
	}

	/**
	 * Checks that identifying a conjunctive key set leaves a required lookup on the index route when no filter
	 * can benefit from prefetching the whole set.
	 */
	@Test
	@DisplayName("Orders attributes on the indexes when prefetching the candidate set is too costly")
	void shouldOrderAttributesWhenCandidatePrefetchIsRejected() {
		assertPartialPrefetchOrder(
			filterBy(
				entityPrimaryKeyInSet(IntStream.rangeClosed(1, 200).toArray()),
				or(ordinaryPriceRanks(1, 200), attributeEquals("lookup", "one-product"))
			),
			orderBy(attributeNatural("rank", DESC)),
			LOOKUP_PRODUCT_KEYS_DESCENDING
		);
	}

	/**
	 * Creates priced products with all three inner-record handlings. Only key 3 matches the global lookup, and it
	 * already matches the indexed rank predicate.
	 *
	 * @param session session in which to create the catalog fixture
	 */
	private static void populateLookupProducts(@Nonnull EvitaSessionContract session) {
		session.getCatalogSchema().openForWrite()
			.withAttribute("lookup", String.class, attr -> attr.uniqueGlobally().nullable()).updateVia(session);
		session.defineEntitySchema(LOOKUP_GROUP).withoutGeneratedPrimaryKey().updateVia(session);
		for (int groupKey = 1; groupKey <= 3; groupKey++) {
			session.createNewEntity(LOOKUP_GROUP, groupKey).upsertVia(session);
		}
		session.defineEntitySchema(LOOKUP_PRODUCT).withoutGeneratedPrimaryKey().withPrice()
			.withAttribute("rank", Long.class, attr -> attr.filterable().sortable())
			.withGlobalAttribute("lookup")
			.withReferenceToEntity(GROUP_REFERENCE, LOOKUP_GROUP, Cardinality.ZERO_OR_MORE, ref -> ref
				.indexedForFiltering().withAttribute(GROUP_ORDER, Integer.class, attr -> attr.sortable()))
			.updateVia(session);
		final PriceInnerRecordHandling[] handlings = {NONE, LOWEST_PRICE, SUM};
		final DateTimeRange validity = DateTimeRange.between(VALID_AT.minusDays(2), VALID_AT.plusDays(2));
		final List<String> priceLists = List.of(BASIC, VIP, REFERENCE);
		for (int key = 1; key <= 200; key++) {
			final PriceInnerRecordHandling handling = handlings[key % handlings.length];
			final EntityBuilder product = session.createNewEntity(LOOKUP_PRODUCT, key)
				.setAttribute("rank", (long) key).setPriceInnerRecordHandling(handling);
			if (key == 3) {
				product.setAttribute("lookup", "one-product");
			}
			if (handling == NONE) {
				// The first targets alternate so pick-first order interleaves their owners across traversal blocks.
				final int groupOrder = 201 - key;
				product.setReference(GROUP_REFERENCE, key % 2 + 1, ref -> ref.setAttribute(GROUP_ORDER, groupOrder));
				product.setReference(GROUP_REFERENCE, 3, ref -> ref.setAttribute(GROUP_ORDER, -groupOrder));
			}
			int priceId = 0;
			for (final String list : priceLists) {
				for (int inner = 1; inner <= (handling == NONE ? 1 : 2); inner++) {
					final int adjustment = switch (list) {
						case VIP -> -20;
						case REFERENCE -> key % 17 + inner * 9;
						default -> 0;
					};
					final BigDecimal amount = BigDecimal.valueOf(100L + key + adjustment);
					product.setPrice(++priceId, list, CZK, handling == NONE ? null : inner,
						amount, BigDecimal.ZERO, amount, validity, true);
				}
			}
			session.upsertEntity(product);
		}
	}

	/**
	 * Builds the indexed rank predicate for products using ordinary price handling in the requested interval.
	 *
	 * @param from first candidate rank, inclusive
	 * @param to last candidate rank, inclusive
	 * @return the rank predicate for that interval
	 */
	@Nonnull
	private static FilterConstraint ordinaryPriceRanks(long from, long to) {
		return attributeInSet("rank", LongStream.rangeClosed(from, to).filter(rank -> rank % 3 == 0)
			.boxed().toArray(Long[]::new));
	}

	/**
	 * Checks the full candidate order and verifies via telemetry that the lookup prefetched a body while the
	 * filter ran on the indexes.
	 *
	 * @param filter filter with the unique lookup requiring one body
	 * @param order the order under test
	 * @param expectedKeys all matching primary keys in their expected order
	 */
	private void assertPartialPrefetchOrder(
		@Nonnull FilterBy filter, @Nonnull OrderBy order, @Nonnull int[] expectedKeys
	) {
		final EvitaResponse<EntityReference> response = queryLookupProducts(filter, order, page(1, 100));
		assertPartialPrefetch(response);
		assertArrayEquals(expectedKeys, response.getPrimaryKeys());
	}

	/**
	 * Checks that the prefetch phase ran and filtering used the indexes.
	 *
	 * @param response query response containing execution telemetry
	 */
	private static void assertPartialPrefetch(@Nonnull EvitaResponse<EntityReference> response) {
		assertTrue(PlanPreference.prefetched(response), "The lookup must run the prefetch phase before filtering");
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry);
		assertEquals(OptionalLong.of(0L), telemetry.getMetric(PREFETCHED), "Filtering must use the indexes");
	}

	/**
	 * Queries the lookup fixture with telemetry and leaves the route selection to the planner.
	 *
	 * @param filter product filter
	 * @param order order under test
	 * @param page requested page of the ordered keys
	 * @param extraRequirements additional results requested by the probe
	 * @return the ordered entity references and query telemetry
	 */
	@Nonnull
	private EvitaResponse<EntityReference> queryLookupProducts(
		@Nonnull FilterBy filter,
		@Nonnull OrderBy order,
		@Nonnull Page page,
		@Nonnull RequireConstraint... extraRequirements
	) {
		return this.evita.queryCatalog(CATALOG, session -> {
			return session.query(
				query(collection(LOOKUP_PRODUCT), filter, order, require(ArrayUtils.mergeArrays(
					new RequireConstraint[]{page, queryTelemetry()}, extraRequirements
				))),
				EntityReference.class
			);
		});
	}

	/**
	 * Checks that sorting all matching products emits one row per key.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Emits one row per matching product")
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
	@DisplayName("Paginates by distinct products")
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
	@DisplayName("Counts distinct products toward the segment limit")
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
	@DisplayName("Emits one row per product when currency and validity are specified")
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
	@DisplayName("Emits one row per product when only currency is specified")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void sortsEachProductOnceWithCurrencyOnly(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(prefetchCandidates(route), priceInCurrency(CZK));
		assertOrder(SINGLE_SOURCE_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, 54);
	}

	/**
	 * Checks that both routes select the lowest eligible amount in the query price mode before applying
	 * either direction and preserve a selling price already selected by price-list priority.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Selects the lowest eligible amount in the query tax mode")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void selectsLowestEligibleAmountInQueryPriceMode(@Nonnull DebugMode route) {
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
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(ASC)), null, route, WITH_TAX, 55, 56
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(DESC)), null, route, WITH_TAX, 56, 55
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(ASC)), null, route, WITHOUT_TAX, 55, 56
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, mixedFilter, orderBy(priceNatural(DESC)), null, route, WITHOUT_TAX, 56, 55
			),
			() -> assertOrder(
				TAX_MODE_PRODUCT, prioritizedFilter, orderBy(priceNatural(ASC)), null, route,
				WITHOUT_TAX, 56, 55
			)
		);
	}

	/**
	 * Checks that the index sorter uses product 2's lowest valid amount of 20. Its expired amount of 5 would put it
	 * ahead of product 3, whose valid amount is 10, and its other valid amount of 40 would put it behind product 4,
	 * whose amount is 30.
	 */
	@DisplayName("Ignores expired amounts when ordering by price on the index route")
	@Test
	void excludesExpiredPriceFromIndexOrder() {
		final FilterBy filter = filterBy(priceInCurrency(CZK), priceValidIn(VALID_AT));
		assertOrder(DATED_PRODUCT, filter, orderBy(priceNatural(ASC)), page(1, 3), PREFER_INDEX_SCAN, 3, 2, 4);
	}

	/**
	 * Checks that tax mode affects both record selection and descending order. Product 55 sorts before
	 * product 57 at 25 versus 24 with tax, and after it at 10 versus 16 without tax.
	 */
	@DisplayName("Applies the requested tax mode to descending price order")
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
	@DisplayName("Places a product with only expired prices after priced products")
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
	@DisplayName("Places unpriced products after products with one eligible record each")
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
	@DisplayName("Uses the cheapest eligible selling price to calculate the discount")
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
	@DisplayName("Fills the price segment before applying descending key order")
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
	 * Checks on both routes that the undated arm cannot supply an expired reference for the dated arm.
	 */
	@DisplayName("Uses the selling context's validity for the discount reference")
	@Test
	void discountUsesValidityOfSellingPriceSource() {
		assertReferenceValidityOrder(false);
	}

	/**
	 * Checks on both routes that reversing the arms still excludes the expired reference from discount ordering.
	 */
	@DisplayName("Keeps expired discount references excluded when arms are reversed")
	@Test
	void discountUsesValidityOfSellingPriceSourceWithReversedArms() {
		assertReferenceValidityOrder(true);
	}

	/**
	 * Checks on both routes that an arm repeating the dated price context of the first arm takes its reference
	 * from that context, although an undated arm lies between them. Product 61, admitted only by the last arm, has
	 * no reference valid at the moment and follows product 62. The undated reference lookup would find its expired
	 * reference price of 110 and sort it first.
	 *
	 * @param route requested execution preference
	 */
	@DisplayName("Uses the same reference validity for repeated selling contexts")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void discountUsesValidityOfRepeatedSellingPriceContext(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(or(
			and(entityPrimaryKeyInSet(62), priceInCurrency(CZK), priceValidIn(VALID_AT)),
			and(entityPrimaryKeyInSet(63), priceInCurrency(CZK)),
			and(entityPrimaryKeyInSet(61), priceInCurrency(CZK), priceValidIn(VALID_AT))
		));
		assertOrder(
			REFERENCE_VALIDITY_PRODUCT, filter, orderBy(priceDiscount(DESC, REF)), null, route, 62, 61, 63
		);
	}

	/**
	 * Checks that product 1 sorts by its basic price of 50 in either arm order.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Orders by the selling price from the admitting arm")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void naturalOrderUsesSellingPriceFromAdmittingArm(@Nonnull DebugMode route) {
		final OrderBy order = orderBy(priceNatural(ASC));
		assertAll(
			() -> assertOrder(BRANCH_PRODUCT, sellingPriceBranchFilter(false), order, null, route, 2, 3, 1),
			() -> assertOrder(BRANCH_PRODUCT, sellingPriceBranchFilter(true), order, null, route, 2, 3, 1)
		);
	}

	/**
	 * Checks that all three products have zero discount against basic in either arm order.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Calculates the discount using the selling price from the admitting arm")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void discountOrderUsesSellingPriceFromAdmittingArm(@Nonnull DebugMode route) {
		final OrderBy order = orderBy(priceDiscount(ASC, BASIC));
		assertAll(
			() -> assertOrder(BRANCH_PRODUCT, sellingPriceBranchFilter(false), order, null, route, 1, 2, 3),
			() -> assertOrder(BRANCH_PRODUCT, sellingPriceBranchFilter(true), order, null, route, 1, 2, 3)
		);
	}

	/**
	 * Checks that product 1 sorts by its basic price of 50 in either arm order when the planner picks the route.
	 * A filter without primary keys leaves nothing to prefetch, so the index route runs. The price filter of the arm
	 * whose price context matches the request's keeps the alternative it would offer to prefetched entities, and
	 * that arm's selling prices are read through it.
	 */
	@DisplayName("Finds the admitting arm's selling price behind a prefetch alternative")
	@Test
	void naturalOrderUsesSellingPriceFromAdmittingArmBehindPrefetchAlternative() {
		final OrderBy order = orderBy(priceNatural(ASC));
		assertAll(
			() -> assertPrefetchAlternatives(
				assertOrder(BRANCH_PRODUCT, selectorBranchFilter(false), order, null, null, 2, 3, 1)
			),
			() -> assertPrefetchAlternatives(
				assertOrder(BRANCH_PRODUCT, selectorBranchFilter(true), order, null, null, 2, 3, 1)
			)
		);
	}

	/**
	 * Checks that all three products have zero discount against basic in either arm order when the planner picks
	 * the route. The index route then reads the selling prices of the arm whose price context matches the request's
	 * through the alternative its price filter offers to prefetched entities.
	 */
	@DisplayName("Uses the admitting arm's prefetch alternative to find the selling price for the discount")
	@Test
	void discountOrderUsesSellingPriceFromAdmittingArmBehindPrefetchAlternative() {
		final OrderBy order = orderBy(priceDiscount(ASC, BASIC));
		assertAll(
			() -> assertPrefetchAlternatives(
				assertOrder(BRANCH_PRODUCT, selectorBranchFilter(false), order, null, null, 1, 2, 3)
			),
			() -> assertPrefetchAlternatives(
				assertOrder(BRANCH_PRODUCT, selectorBranchFilter(true), order, null, null, 1, 2, 3)
			)
		);
	}

	/**
	 * Checks that product 1 uses its prioritized basic price of 50 even when an earlier lookup finds the other
	 * price of 5 that ranks second in the admitting arm.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Honors price-list priority within the admitting arm")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void keepsPriceListPriorityInAdmittingArm(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(1, 2, 3),
			or(
				and(entityPrimaryKeyInSet(3), priceInCurrency(CZK), priceValidIn(VALID_AT)),
				and(
					entityPrimaryKeyInSet(1, 2), priceInCurrency(CZK),
					priceInPriceLists(BASIC, OTHER), priceValidIn(VALID_AT)
				)
			)
		);
		assertOrder(BRANCH_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, 2, 3, 1);
	}

	/**
	 * Checks on the index route that product 1 sorts by its basic price of 50 when its admitting arm also restricts
	 * the price range. The lookup of the first arm would give it the other price of 5 and sort it first.
	 */
	@DisplayName("Uses the admitting arm's selling price when the arm has a price range")
	@Test
	void naturalOrderUsesSellingPriceFromAdmittingArmWithPriceRange() {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(1, 2, 3),
			or(
				and(entityPrimaryKeyInSet(3), priceInCurrency(CZK), priceValidIn(VALID_AT)),
				and(
					entityPrimaryKeyInSet(1, 2), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT),
					priceBetween(BigDecimal.ZERO, BigDecimal.valueOf(100))
				)
			)
		);
		assertOrder(BRANCH_PRODUCT, filter, orderBy(priceNatural(ASC)), null, PREFER_INDEX_SCAN, 2, 3, 1);
	}

	/**
	 * Checks on the index route that a negated price constraint keeps the price lookup in filter order, also when
	 * a double negation cancels out. Product 1 then sorts first by its other price of 5 from the currency arm,
	 * although only the basic arm admits it. Taking its price from the admitting arm would sort it last at 50.
	 * The arm with the negated currency admits no product, as every product has a price in that currency.
	 */
	@DisplayName("Keeps filter lookup order for negated prices, including double negation")
	@Test
	void retainsPriceLookupWithNegatedPriceConstraint() {
		final FilterConstraint currencyAndValidity =
			and(entityPrimaryKeyInSet(3), priceInCurrency(CZK), priceValidIn(VALID_AT));
		final FilterConstraint prioritized = and(
			entityPrimaryKeyInSet(1, 2), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT)
		);
		final FilterBy negated = filterBy(
			entityPrimaryKeyInSet(1, 2, 3),
			or(currencyAndValidity, prioritized, and(entityPrimaryKeyInSet(3), not(priceInCurrency(CZK))))
		);
		final FilterBy cancelled =
			filterBy(entityPrimaryKeyInSet(1, 2, 3), or(currencyAndValidity, not(not(prioritized))));
		final OrderBy order = orderBy(priceNatural(ASC));
		assertAll(
			() -> assertOrder(BRANCH_PRODUCT, negated, order, null, PREFER_INDEX_SCAN, 1, 2, 3),
			() -> assertOrder(BRANCH_PRODUCT, cancelled, order, null, PREFER_INDEX_SCAN, 1, 2, 3)
		);
	}

	/**
	 * Checks on the index route that an outer arm can reject a key that matches the nested price arm.
	 * Products 1 and 2 have prices but reach the descending fallback through the key-only outer arm.
	 */
	@DisplayName("Requires a product to match every enclosing arm before using its price")
	@Test
	void requiresAdmissionThroughEveryEnclosingArm() {
		final FilterBy filter = filterBy(or(
			and(
				entityPrimaryKeyInSet(3),
				or(
					and(entityPrimaryKeyInSet(1, 3), priceInCurrency(CZK), priceValidIn(VALID_AT)),
					entityPrimaryKeyInSet(2)
				)
			),
			entityPrimaryKeyInSet(1, 2)
		));
		final OrderBy order = orderBy(priceNatural(ASC), entityPrimaryKeyNatural(DESC));
		assertOrder(BRANCH_PRODUCT, filter, order, null, PREFER_INDEX_SCAN, 3, 2, 1);
	}

	/**
	 * Checks that sorting still finds the prioritized price context when a disjunction with a negated arm
	 * becomes a set difference.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Preserves price order when a negated disjunction becomes a set difference")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void preservesPriceOrderThroughNegatedDisjunction(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(1, 2, 3, 4),
			or(prioritizedContext(1, 2, 3, 4), not(entityPrimaryKeyInSet(1, 2, 3, 4)))
		);
		assertAll(
			() -> assertOrder(CONTEXT_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, 2, 3, 4, 1),
			() -> assertOrder(
				CONTEXT_PRODUCT, filter, orderBy(priceDiscount(DESC, REF, FALLBACK)), null, route, 2, 1, 3, 4
			)
		);
	}

	/**
	 * Checks that price criteria surrounding an inner disjunction retain the existing lookup order on each route.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Keeps the enclosing price-list priority around a nested disjunction")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void retainsPriceLookupWithEnclosingPriceListPriority(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(1, 2, 3, 4),
			and(
				or(datedContext(1, 3), entityPrimaryKeyInSet(2, 4)),
				and(priceInCurrency(CZK), priceInPriceLists(BASIC, OTHER))
			)
		);
		final int[] natural = route == PREFER_INDEX_SCAN ? new int[]{1, 2, 4, 3} : new int[]{2, 3, 4, 1};
		final int[] discount = route == PREFER_INDEX_SCAN ? natural : new int[]{2, 1, 3, 4};
		assertAll(
			() -> assertOrder(CONTEXT_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, natural),
			() -> assertOrder(
				CONTEXT_PRODUCT, filter, orderBy(priceDiscount(DESC, REF, FALLBACK)), null, route, discount
			)
		);
	}

	/**
	 * Checks that both routes ignore a discount reference present only on the entity body, in either filter-arm
	 * order and in segmented ordering.
	 */
	@DisplayName("Ignores a discount reference present only on the entity body on both routes")
	@Test
	void shouldIgnoreDiscountReferenceWhenItExistsOnlyOnEntityBody() {
		final FilterBy originalArms = disjointContexts(false);
		final FilterBy reversedArms = disjointContexts(true);
		final OrderBy order = orderBy(priceDiscount(DESC, OFF_INDEX));
		final OrderBy segmentedOrder = orderBy(segments(
			segment(order, limit(3)), segment(orderBy(entityPrimaryKeyNatural(DESC)))
		));
		assertAll(
			() -> assertOrder(CONTEXT_PRODUCT, originalArms, order, null, PREFER_PREFETCHING, 2, 3, 1, 4),
			() -> assertOrder(CONTEXT_PRODUCT, originalArms, order, null, PREFER_INDEX_SCAN, 2, 3, 1, 4),
			() -> assertOrder(CONTEXT_PRODUCT, reversedArms, order, null, PREFER_PREFETCHING, 2, 3, 1, 4),
			() -> assertOrder(CONTEXT_PRODUCT, reversedArms, order, null, PREFER_INDEX_SCAN, 2, 3, 1, 4),
			() -> assertOrder(CONTEXT_PRODUCT, originalArms, segmentedOrder, null, PREFER_PREFETCHING, 2, 3, 4, 1),
			() -> assertOrder(CONTEXT_PRODUCT, originalArms, segmentedOrder, null, PREFER_INDEX_SCAN, 2, 3, 4, 1)
		);
	}

	/**
	 * Checks that natural and discount ordering break ties at indexed precision by primary key on both routes.
	 */
	@DisplayName("Orders amounts that tie at indexed precision by primary key on both routes")
	@Test
	void shouldOrderByPrimaryKeyWhenPricesTieAtIndexedPrecision() {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(1, 2, 3), or(prioritizedContext(1, 2), datedContext(3))
		);
		final OrderBy naturalOrder = orderBy(priceNatural(ASC));
		final OrderBy discountOrder = orderBy(priceDiscount(DESC, REF, FALLBACK));
		assertAll(
			() -> assertOrder(DECIMAL_PRODUCT, filter, naturalOrder, null, PREFER_PREFETCHING, 1, 2, 3),
			() -> assertOrder(DECIMAL_PRODUCT, filter, naturalOrder, null, PREFER_INDEX_SCAN, 1, 2, 3),
			() -> assertOrder(DECIMAL_PRODUCT, filter, discountOrder, null, PREFER_PREFETCHING, 1, 2, 3),
			() -> assertOrder(DECIMAL_PRODUCT, filter, discountOrder, null, PREFER_INDEX_SCAN, 1, 2, 3)
		);
	}

	/**
	 * Checks that sorting prefetched products leaves the unused price index delegate uncomputed. Only the arm whose
	 * price context matches the request's offers prefetched entities an alternative with such a delegate.
	 */
	@DisplayName("Leaves unused price index delegates uncomputed during prefetch")
	@Test
	void leavesPrefetchedPriceIndexDelegatesUncomputed() {
		final QueryTelemetry telemetry = assertOrder(
			CONTEXT_PRODUCT, filterBy(
				entityPrimaryKeyInSet(1, 2, 3, 4), or(prioritizedContext(1, 2), datedContext(3))
			),
			orderBy(priceNatural(ASC)), null, PREFER_PREFETCHING, 2, 3, 1
		);
		final List<FormulaPlan> delegates = planNodes(telemetry.getPlan())
			.filter(node -> PREFETCH_ALTERNATIVE.equals(node.description()))
			.flatMap(node -> node.children().stream())
			.filter(node -> node.description() != null && node.description().startsWith("PRICE FILTER CONTAINER"))
			.toList();
		assertEquals(1, delegates.size(), "Price index delegates");
		for (final FormulaPlan delegate : delegates) {
			assertNull(delegate.resultCount(), "Unused price index delegate");
		}
	}

	/**
	 * Checks that sorting on either route leaves the inner arms of an empty outer arm uncomputed.
	 * The contradictory selector predicates form a cheap empty conjunction even on the index route.
	 *
	 * @param route requested execution route
	 */
	@DisplayName("Leaves inner arms uncomputed when their outer arm matches no products")
	@ParameterizedTest
	@EnumSource(value = DebugMode.class, names = {"PREFER_INDEX_SCAN", "PREFER_PREFETCHING"})
	void leavesInnerArmsOfEmptyOuterArmUncomputed(@Nonnull DebugMode route) {
		final FilterBy filter = filterBy(
			entityPrimaryKeyInSet(1, 2, 3, 4),
			or(
				and(
					userFilter(attributeBetween("selector", 5, 5), attributeBetween("selector", 1, 1)),
					or(prioritizedContext(1, 2), datedContext(4))
				),
				datedContext(2, 3)
			)
		);
		final QueryTelemetry telemetry =
			assertOrder(CONTEXT_PRODUCT, filter, orderBy(priceNatural(ASC)), null, route, 2, 3);
		final FormulaPlan disjunction = planNodes(telemetry.getPlan())
			.filter(node -> "OR".equals(node.description()))
			.findFirst()
			.orElseThrow();
		final FormulaPlan emptyArm = disjunction.children().stream()
			.filter(node -> Objects.equals(0, node.resultCount()))
			.findFirst()
			.orElseThrow();
		final FormulaPlan nestedDisjunction = emptyArm.children().stream()
			.filter(node -> "OR".equals(node.description()))
			.findFirst()
			.orElseThrow();
		assertNull(nestedDisjunction.resultCount(), "Unused inner disjunction");
		assertEquals(2, nestedDisjunction.children().size(), "Inner arms");
		for (final FormulaPlan innerArm : nestedDisjunction.children()) {
			assertEquals("AND", innerArm.description(), "The inner arm must retain its key and price predicates");
			assertNull(innerArm.resultCount(), "Unused inner arm");
		}
	}

	/**
	 * Builds a dated selling arm with priority between the two selling lists.
	 *
	 * @param keys entity keys that can qualify for the prioritized price context
	 * @return the arm combining entity keys, currency, list priority and validity
	 */
	@Nonnull
	private static FilterConstraint prioritizedContext(@Nonnull int... keys) {
		return and(
			entityPrimaryKeyInSet(keys), priceInCurrency(CZK), priceInPriceLists(BASIC, OTHER), priceValidIn(VALID_AT)
		);
	}

	/**
	 * Builds a dated selling arm that can use any price list.
	 *
	 * @param keys entity keys that can qualify for the unprioritized price context
	 * @return the arm combining entity keys, currency and validity
	 */
	@Nonnull
	private static FilterConstraint datedContext(@Nonnull int... keys) {
		return and(entityPrimaryKeyInSet(keys), priceInCurrency(CZK), priceValidIn(VALID_AT));
	}

	/**
	 * Builds a filter with prioritized and unprioritized price contexts for separate product groups.
	 *
	 * @param reversed whether to evaluate the unprioritized context first
	 * @return the filter with explicit prefetch candidates and the two priced arms
	 */
	@Nonnull
	private static FilterBy disjointContexts(boolean reversed) {
		final FilterConstraint prioritized = prioritizedContext(1, 2);
		final FilterConstraint dated = datedContext(3, 4);
		return filterBy(entityPrimaryKeyInSet(1, 2, 3, 4), reversed ? or(dated, prioritized) : or(prioritized, dated));
	}

	/**
	 * Enumerates nodes in a query plan in parent-first order.
	 *
	 * @param node root of the plan or subtree
	 * @return the root followed by all descendants in traversal order
	 */
	@Nonnull
	private static Stream<FormulaPlan> planNodes(@Nonnull FormulaPlan node) {
		return Stream.concat(Stream.of(node), node.children().stream().flatMap(
			PriceSortingRecordSelectionFunctionalTest::planNodes
		));
	}

	/**
	 * Checks that the price filter of the arm whose price context matches the request's sits behind a prefetch
	 * alternative, the other arm's does not, and that the index route computed the delegate behind the alternative.
	 *
	 * @param telemetry telemetry of a query over the arms of {@link #selectorBranchFilter(boolean)}
	 */
	private static void assertPrefetchAlternatives(@Nonnull QueryTelemetry telemetry) {
		final List<FormulaPlan> delegates = planNodes(telemetry.getPlan())
			.filter(node -> PREFETCH_ALTERNATIVE.equals(node.description()))
			.flatMap(node -> node.children().stream())
			.filter(node -> node.description() != null && node.description().startsWith("PRICE FILTER CONTAINER"))
			.toList();
		assertEquals(1, delegates.size(), "Price index delegates behind prefetch alternatives");
		for (final FormulaPlan delegate : delegates) {
			assertNotNull(delegate.resultCount(), "Price index delegate computed on the index route");
		}
	}

	/**
	 * Queries both validity branches on both routes and checks that only product 62 has an eligible reference price.
	 *
	 * @param reversed whether to place the undated arm first
	 */
	private void assertReferenceValidityOrder(boolean reversed) {
		final FilterConstraint dated = and(
			entityPrimaryKeyInSet(61, 62), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT)
		);
		final FilterConstraint undated = and(entityPrimaryKeyInSet(63), priceInCurrency(CZK));
		final FilterBy filter = filterBy(reversed ? or(undated, dated) : or(dated, undated));
		final OrderBy order = orderBy(priceDiscount(DESC, REF));
		assertAll(
			() -> assertOrder(REFERENCE_VALIDITY_PRODUCT, filter, order, null, PREFER_INDEX_SCAN, 62, 61, 63),
			() -> assertOrder(REFERENCE_VALIDITY_PRODUCT, filter, order, null, PREFER_PREFETCHING, 62, 61, 63)
		);
	}

	/**
	 * Builds the two arms whose key restrictions distinguish a price lookup from branch admission.
	 *
	 * @param reversed whether to place the prioritized arm first
	 * @return the filter with explicit prefetch candidates and the requested arm order
	 */
	@Nonnull
	private static FilterBy sellingPriceBranchFilter(boolean reversed) {
		final FilterConstraint currencyAndValidity =
			and(entityPrimaryKeyInSet(3), priceInCurrency(CZK), priceValidIn(VALID_AT));
		final FilterConstraint prioritized = and(
			entityPrimaryKeyInSet(1, 2), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT)
		);
		return filterBy(
			entityPrimaryKeyInSet(1, 2, 3),
			reversed ? or(prioritized, currencyAndValidity) : or(currencyAndValidity, prioritized)
		);
	}

	/**
	 * Builds the arms of {@link #sellingPriceBranchFilter(boolean)} with the products told apart by their selector
	 * instead of their primary keys. A filter without primary keys gives the planner no candidates to prefetch.
	 *
	 * @param reversed whether to place the prioritized arm first
	 * @return the filter without primary keys, with the arms in the requested order
	 */
	@Nonnull
	private static FilterBy selectorBranchFilter(boolean reversed) {
		final FilterConstraint currencyAndValidity =
			and(attributeEquals("selector", 3), priceInCurrency(CZK), priceValidIn(VALID_AT));
		final FilterConstraint prioritized = and(
			attributeInSet("selector", 1, 2), priceInCurrency(CZK), priceInPriceLists(BASIC), priceValidIn(VALID_AT)
		);
		return filterBy(reversed ? or(prioritized, currencyAndValidity) : or(currencyAndValidity, prioritized));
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
	 * @param route      requested execution route, or null to leave the route to the planner, which the case
	 *                   expects to choose the index route
	 * @param expected   expected primary keys in returned order
	 * @return telemetry with the selected plan and route metrics
	 */
	@Nonnull
	private QueryTelemetry assertOrder(
		@Nonnull String entityType, @Nonnull FilterBy filter, @Nonnull OrderBy order, @Nullable Page pagination,
		@Nullable DebugMode route, @Nonnull int... expected
	) {
		return assertOrder(entityType, filter, order, pagination, route, null, expected);
	}

	/**
	 * Checks the route and primary-key order returned by the public session API for the given tax mode.
	 *
	 * @param entityType collection to query
	 * @param filter     filter for the case
	 * @param order      order for the case
	 * @param pagination optional page requirement
	 * @param route      requested execution route, or null to leave the route to the planner, which the case
	 *                   expects to choose the index route
	 * @param priceMode  requested tax mode, or null to use the default
	 * @param expected   expected primary keys in returned order
	 * @return telemetry with the selected plan and route metrics
	 */
	@Nonnull
	private QueryTelemetry assertOrder(
		@Nonnull String entityType, @Nonnull FilterBy filter, @Nonnull OrderBy order, @Nullable Page pagination,
		@Nullable DebugMode route, @Nullable QueryPriceMode priceMode, @Nonnull int... expected
	) {
		final EvitaResponse<SealedEntity> response = this.evita.queryCatalog(
			CATALOG,
			session -> {
				return session.query(
					query(
						collection(entityType), filter, order,
						require(
							entityFetch(priceContentRespectingFilter()), pagination, queryTelemetry(plan()),
							route == null ? null : debug(route), priceMode == null ? null : priceType(priceMode)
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
		final String observation = "Requested " + (route == null ? "planner's route" : route) +
			", EXECUTION_PREFETCH=" + prefetched +
			", PREFETCHED=" + prefetchMetric + ", keys=" + Arrays.toString(actual);
		final boolean expectPrefetch = route == PREFER_PREFETCHING;
		assertAll(
			observation,
			() -> assertEquals(expectPrefetch, prefetched, "EXECUTION_PREFETCH phase"),
			() -> assertEquals(OptionalLong.of(expectPrefetch ? 1L : 0L), prefetchMetric, "PREFETCHED metric"),
			() -> assertArrayEquals(expected, actual)
		);
		return telemetry;
	}
}
