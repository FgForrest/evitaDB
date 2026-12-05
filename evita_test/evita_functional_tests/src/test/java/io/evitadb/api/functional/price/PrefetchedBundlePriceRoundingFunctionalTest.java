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
import io.evitadb.api.query.Query;
import io.evitadb.api.query.RequireConstraint;
import io.evitadb.api.query.filter.PriceBetween;
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.PriceHistogram;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry;
import io.evitadb.api.requestResponse.extraResult.QueryTelemetry.QueryPhase;
import io.evitadb.core.Evita;
import io.evitadb.dataType.Scope;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.requestResponse.data.PriceInnerRecordHandling.SUM;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.PRICE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * An ERP imports components for build-your-own stationery kits at 21% VAT. The prices derived from their net or
 * gross amounts can carry fractions of a cent, and the catalog indexes two decimal places. A purchasing
 * integration checks saved kit keys against a price ceiling before adding them to an order. The storefront
 * also shows the available prices while shoppers adjust that ceiling.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Bundle price rounding under the default and index planning policies")
@ExtendWith(EvitaParameterResolver.class)
@Tag(ENGINE)
@Tag(PRICE)
class PrefetchedBundlePriceRoundingFunctionalTest {

	private static final String STATIONERY_KITS = "StationeryKits";
	private static final String STANDARD = "standard";
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final BigDecimal VAT_RATE = BigDecimal.valueOf(21);
	private static final BigDecimal VAT_MULTIPLIER = new BigDecimal("1.21");

	/**
	 * Stores kits with component prices derived from gross ERP amounts and kits quoted from net amounts.
	 *
	 * @param evita database hosting the test catalog
	 */
	@DataSet(STATIONERY_KITS)
	void setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withPriceInCurrencyIndexedInScope(2, new Currency[]{EUR}, Scope.LIVE)
				.verifySchemaStrictly()
				.updateVia(session);

			session.upsertEntity(createGrossQuotedKit(session, 1, "1.00", "1.00"));
			session.upsertEntity(createGrossQuotedKit(session, 2, "0.99", "1.01"));

			final EntityBuilder thirdKit = session.createNewEntity(PRODUCT, 3).setPriceInnerRecordHandling(SUM);
			setNetComponent(thirdKit, 1, new BigDecimal("0.83"));
			setNetComponent(thirdKit, 2, new BigDecimal("0.83"));
			session.upsertEntity(thirdKit);

			final EntityBuilder fourthKit = session.createNewEntity(PRODUCT, 4).setPriceInnerRecordHandling(SUM);
			setNetComponent(fourthKit, 1, new BigDecimal("0.84"));
			setNetComponent(fourthKit, 2, new BigDecimal("0.84"));
			session.upsertEntity(fourthKit);
		});
	}

	/**
	 * The two €1.00 gross components have net prices of €0.826446 each. Their indexed sum is €1.66,
	 * above the purchasing integration's €1.65 ceiling.
	 *
	 * @param evita database hosting the test catalog
	 */
	@Test
	@UseDataSet(STATIONERY_KITS)
	@DisplayName("excludes a kit whose component prices put it above the net ceiling")
	void shouldExcludeBundleWhenItsNetPriceExceedsTheBudget(@Nonnull Evita evita) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(1),
				priceInCurrency(EUR),
				priceInPriceLists(STANDARD),
				priceBetween(BigDecimal.ZERO, new BigDecimal("1.65"))
			),
			require(
				entityFetch(priceContentRespectingFilter()), priceType(QueryPriceMode.WITHOUT_TAX), queryTelemetry()
			)
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request);
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));

		assertPriceResults(prefetched, indexed, List.of());
	}

	/**
	 * VAT on each €0.83 component brings the gross amount to €1.0043 and the indexed sum to €2.00.
	 * The kit with two €0.84 net components totals €2.04 at index precision. The kits fall on opposite
	 * sides of €2.01, and the €2.00 ceiling accepts the cheaper kit at the bound.
	 *
	 * @param from lower price bound
	 * @param to upper price bound
	 * @param expectedKey kit whose indexed gross price falls in the range
	 * @param expectedGross stored gross sum of that kit
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest(name = "gross range [{0}, {1}] returns kit {2}")
	@CsvSource({"0, 2.00, 3, 2.0086", "2.01, 2.05, 4, 2.0328"})
	@UseDataSet(STATIONERY_KITS)
	@DisplayName("filters gross prices at the bound and on either side of it")
	void shouldUseComponentSumsWhenFilteringByGrossPrice(
		@Nonnull BigDecimal from, @Nonnull BigDecimal to, int expectedKey, @Nonnull BigDecimal expectedGross,
		@Nonnull Evita evita
	) {
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(3, 4),
				priceInCurrency(EUR),
				priceInPriceLists(STANDARD),
				priceBetween(from, to)
			),
			require(entityFetch(priceContentRespectingFilter()), priceType(QueryPriceMode.WITH_TAX), queryTelemetry())
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request);
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));

		assertPriceResults(prefetched, indexed, List.of(expectedKey));
		for (final EvitaResponse<SealedEntity> response : List.of(prefetched, indexed)) {
			final PriceContract sellingPrice = response.getRecordData().getFirst().getPriceForSale().orElseThrow();
			assertEquals(0, expectedGross.compareTo(sellingPrice.priceWithTax()), "Stored gross sum");
		}
	}

	/**
	 * The storefront applies a €1.65 net ceiling in userFilter. The two kits occupy different places in the
	 * histogram because €0.82 + €0.83 and €0.83 + €0.83 produce different indexed totals.
	 *
	 * @param evita database hosting the test catalog
	 */
	@Test
	@UseDataSet(STATIONERY_KITS)
	@DisplayName("uses the indexed component sums in the user filter and its price histogram")
	void shouldUseIndexedBundlePricesWhenComputingThePriceHistogram(@Nonnull Evita evita) {
		final PriceBetween ceiling = priceBetween(BigDecimal.ZERO, new BigDecimal("1.65"));
		final Query request = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(1, 2),
				priceInCurrency(EUR),
				priceInPriceLists(STANDARD),
				userFilter(ceiling)
			),
			require(
				entityFetch(priceContentRespectingFilter()),
				priceType(QueryPriceMode.WITHOUT_TAX),
				priceHistogram(2),
				queryTelemetry()
			)
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, request);
		final EvitaResponse<SealedEntity> indexed = execute(evita, request, debug(DebugMode.PREFER_INDEX_SCAN));
		final PriceHistogram prefetchedHistogram = prefetched.getExtraResult(PriceHistogram.class);
		final PriceHistogram indexedHistogram = indexed.getExtraResult(PriceHistogram.class);
		assertNotNull(prefetchedHistogram, "Default price histogram");
		assertNotNull(indexedHistogram, "Indexed price histogram");

		assertAll(
			() -> assertPriceResults(prefetched, indexed, List.of(2)),
			() -> assertEquals(2, indexedHistogram.getOverallCount(), "Both kits contribute to the histogram"),
			() -> assertEquals(0, new BigDecimal("1.65").compareTo(indexedHistogram.getMin()), "Histogram minimum"),
			() -> assertEquals(0, new BigDecimal("1.66").compareTo(indexedHistogram.getMax()), "Histogram maximum"),
			() -> assertEquals(indexedHistogram, prefetchedHistogram, "Planner routes disagree on the price histogram")
		);
		for (final EvitaResponse<SealedEntity> response : List.of(prefetched, indexed)) {
			final PriceContract sellingPrice = response.getRecordData().getFirst().getPriceForSale().orElseThrow();
			assertEquals(0, new BigDecimal("1.652893").compareTo(sellingPrice.priceWithoutTax()), "Stored net sum");
		}
	}

	/**
	 * Builds a two-component kit from the ERP's gross quotes.
	 *
	 * @param session session that creates the kit
	 * @param key kit primary key
	 * @param firstGross first component's gross quote
	 * @param secondGross second component's gross quote
	 * @return the kit with both standard prices
	 */
	@Nonnull
	static EntityBuilder createGrossQuotedKit(
		@Nonnull EvitaSessionContract session,
		int key,
		@Nonnull String firstGross,
		@Nonnull String secondGross
	) {
		final EntityBuilder kit = session.createNewEntity(PRODUCT, key).setPriceInnerRecordHandling(SUM);
		setGrossComponent(kit, 1, new BigDecimal(firstGross));
		setGrossComponent(kit, 2, new BigDecimal(secondGross));
		return kit;
	}

	/**
	 * Adds a component whose net price is derived from the gross amount supplied by the ERP.
	 *
	 * @param kit bundle builder
	 * @param id component identifier
	 * @param gross price including VAT
	 */
	private static void setGrossComponent(@Nonnull EntityBuilder kit, int id, @Nonnull BigDecimal gross) {
		final BigDecimal net = gross.divide(VAT_MULTIPLIER, 6, RoundingMode.HALF_UP);
		kit.setPrice(id, STANDARD, EUR, id, net, VAT_RATE, gross, true);
	}

	/**
	 * Adds a component whose gross price is calculated from a net quote.
	 *
	 * @param kit bundle builder
	 * @param id component identifier
	 * @param net price excluding VAT
	 */
	private static void setNetComponent(@Nonnull EntityBuilder kit, int id, @Nonnull BigDecimal net) {
		kit.setPrice(id, STANDARD, EUR, id, net, VAT_RATE, net.multiply(VAT_MULTIPLIER), true);
	}

	/**
	 * Checks the planner routes and their result keys.
	 *
	 * @param prefetched response from the prefetch route
	 * @param indexed response from the index route
	 * @param expected correct result keys
	 */
	static void assertPriceResults(
		@Nonnull EvitaResponse<SealedEntity> prefetched,
		@Nonnull EvitaResponse<SealedEntity> indexed,
		@Nonnull List<Integer> expected
	) {
		assertPrefetch(prefetched, true);
		assertPrefetch(indexed, false);

		assertAll(
			() -> assertEquals(expected, keys(indexed), "Indexed result"),
			() -> assertEquals(expected, keys(prefetched), "Prefetched result")
		);
	}

	/**
	 * Executes a query, optionally adding the index planning preference to its requirements.
	 *
	 * @param evita database hosting the test catalog
	 * @param request query with its normal requirements
	 * @param extras additional requirements for the control query
	 * @return response with entities and query telemetry
	 */
	@Nonnull
	static EvitaResponse<SealedEntity> execute(
		@Nonnull Evita evita, @Nonnull Query request, @Nonnull RequireConstraint... extras
	) {
		final RequireConstraint[] original = request.getRequire().getChildren();
		final RequireConstraint[] requirements = Arrays.copyOf(original, original.length + extras.length);
		System.arraycopy(extras, 0, requirements, original.length, extras.length);
		try (final EvitaSessionContract session = evita.createReadOnlySession(TEST_CATALOG)) {
			return session.query(
				query(request.getHead(), request.getFilterBy(), request.getOrderBy(), require(requirements)),
				SealedEntity.class
			);
		}
	}

	/**
	 * Checks the recorded execution phase for query prefetch.
	 *
	 * @param response query response containing telemetry
	 * @param expected whether prefetch should have executed
	 */
	private static void assertPrefetch(@Nonnull EvitaResponse<SealedEntity> response, boolean expected) {
		final QueryTelemetry telemetry = response.getExtraResult(QueryTelemetry.class);
		assertNotNull(telemetry, "The query must expose telemetry");
		assertEquals(expected, containsPrefetch(telemetry), () -> "Unexpected prefetch phase in " + telemetry);
	}

	/**
	 * Walks a telemetry tree to find the execution prefetch phase.
	 *
	 * @param telemetry current telemetry step
	 * @return whether the step or one of its descendants is a prefetch
	 */
	private static boolean containsPrefetch(@Nonnull QueryTelemetry telemetry) {
		return telemetry.getOperation() == QueryPhase.EXECUTION_PREFETCH || telemetry.getSteps().stream()
			.anyMatch(PrefetchedBundlePriceRoundingFunctionalTest::containsPrefetch);
	}

	/**
	 * Reads the returned keys in result order.
	 *
	 * @param response query response
	 * @return keys in result order
	 */
	@Nonnull
	static List<Integer> keys(@Nonnull EvitaResponse<SealedEntity> response) {
		return response.getRecordData().stream().map(EntityContract::getPrimaryKey).toList();
	}
}
