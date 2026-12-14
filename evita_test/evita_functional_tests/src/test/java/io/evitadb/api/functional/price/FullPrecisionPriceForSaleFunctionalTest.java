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
import io.evitadb.api.query.require.DebugMode;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.PriceRangeForSale;
import io.evitadb.api.requestResponse.data.PricesContract.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.dataType.Scope;
import io.evitadb.driver.EvitaClient;
import io.evitadb.externalApi.graphql.GraphQLProvider;
import io.evitadb.externalApi.grpc.GrpcProvider;
import io.evitadb.externalApi.rest.RestProvider;
import io.evitadb.externalApi.system.SystemProvider;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.test.tester.GraphQLTester;
import io.evitadb.test.tester.RestTester;
import io.evitadb.test.tester.RestTester.Request;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.List;

import static io.evitadb.api.functional.price.PrefetchedBundlePriceRoundingFunctionalTest.assertPriceResults;
import static io.evitadb.api.functional.price.PrefetchedBundlePriceRoundingFunctionalTest.execute;
import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.api.query.order.OrderDirection.ASC;
import static io.evitadb.api.query.require.QueryPriceMode.WITHOUT_TAX;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.*;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies reported prices and indexed query decisions when the catalog indexes only whole currency units.
 */
@DisplayName("Reported prices in a catalog indexed at zero decimal places")
@ExtendWith(EvitaParameterResolver.class)
@Tag(PRICE)
class FullPrecisionPriceForSaleFunctionalTest {
	private static final String DATA_SET = "FullPrecisionPriceForSale";
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final String STANDARD = "standard";
	private static final String REFERENCE = "reference";
	private static final int CONTROL = 1;
	private static final int SINGLE = 2;
	private static final int VARIANTS = 3;

	/**
	 * @param evita database hosting the test catalog
	 */
	@DataSet(
		value = DATA_SET,
		openWebApi = {GrpcProvider.CODE, SystemProvider.CODE, RestProvider.CODE, GraphQLProvider.CODE},
		destroyAfterClass = true
	)
	void setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withPriceInCurrencyIndexedInScope(0, new Currency[]{EUR}, Scope.LIVE)
				.verifySchemaStrictly()
				.updateVia(session);

			final EntityBuilder control = session.createNewEntity(PRODUCT, CONTROL);
			setPrice(control, 1, STANDARD, null, "10.20", null);
			session.upsertEntity(control);

			final DateTimeRange throughJanuary = DateTimeRange.until(OffsetDateTime.parse("2025-01-31T23:59:59Z"));
			final DateTimeRange fromFebruary = DateTimeRange.since(OffsetDateTime.parse("2025-02-01T00:00:00Z"));
			final EntityBuilder single = session.createNewEntity(PRODUCT, SINGLE);
			setPrice(single, 1, STANDARD, null, "10.49", throughJanuary);
			setPrice(single, 2, STANDARD, null, "10.01", fromFebruary);
			session.upsertEntity(single);

			final EntityBuilder variants = session.createNewEntity(PRODUCT, VARIANTS)
				.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE);
			setPrice(variants, 1, STANDARD, 1, "10.49", null);
			setPrice(variants, 2, STANDARD, 2, "10.01", null);
			setPrice(variants, 11, REFERENCE, 2, "10.49", throughJanuary);
			setPrice(variants, 12, REFERENCE, 2, "10.01", fromFebruary);
			session.upsertEntity(variants);
		});
	}

	/**
	 * @param mode whether the engine uses prices with or without tax
	 * @param evita database hosting the test catalog
	 */
	@ParameterizedTest
	@EnumSource(QueryPriceMode.class)
	@UseDataSet(DATA_SET)
	@Tag(ENGINE)
	@DisplayName("filters and orders by indexed prices while reporting exact stored quotes")
	void shouldReportExactPricesOnBothRoutes(@Nonnull QueryPriceMode mode, @Nonnull Evita evita) {
		final Query ordered = query(
			collection(PRODUCT),
			filterBy(
				entityPrimaryKeyInSet(CONTROL, SINGLE, VARIANTS),
				priceInCurrency(EUR), priceInPriceLists(STANDARD)
			),
			orderBy(priceNatural(), entityPrimaryKeyNatural(ASC)),
			require(
				entityFetch(priceContentRespectingFilter(), accompanyingPriceContent(REFERENCE, REFERENCE)),
				priceType(mode), queryTelemetry()
			)
		);
		final EvitaResponse<SealedEntity> prefetched = execute(evita, ordered);
		final EvitaResponse<SealedEntity> indexed = execute(evita, ordered, debug(DebugMode.PREFER_INDEX_SCAN));
		assertPriceResults(
			prefetched, indexed,
			mode == WITHOUT_TAX ? List.of(CONTROL, SINGLE, VARIANTS) : List.of(CONTROL, VARIANTS, SINGLE)
		);

		final BigDecimal bound = BigDecimal.valueOf(mode == WITHOUT_TAX ? 10 : 12);
		final Query bounded = query(
			ordered.getHead(),
			filterBy(
				entityPrimaryKeyInSet(CONTROL, SINGLE, VARIANTS), priceInCurrency(EUR),
				priceInPriceLists(STANDARD), priceBetween(bound, bound)
			),
			ordered.getOrderBy(),
			ordered.getRequire()
		);
		assertPriceResults(
			execute(evita, bounded), execute(evita, bounded, debug(DebugMode.PREFER_INDEX_SCAN)),
			mode == WITHOUT_TAX ? List.of(CONTROL, SINGLE, VARIANTS) : List.of(CONTROL, VARIANTS)
		);

		assertAll("Reported prices on both routes",
			() -> assertReportedPrices(prefetched.getRecordData()),
			() -> assertReportedPrices(indexed.getRecordData())
		);
	}

	/**
	 * The external-API tests rely on this split to reach both routes: the query narrowed by primary keys prefetches
	 * its entities, the unrestricted one reads the price index.
	 *
	 * @param evita database hosting the test catalog
	 */
	@Test
	@UseDataSet(DATA_SET)
	@Tag(ENGINE)
	@DisplayName("prefetches the primary-key restricted external query and reads the index for the unrestricted one")
	void shouldRouteExternalQueryByPrimaryKeyRestriction(@Nonnull Evita evita) {
		assertPriceResults(
			execute(evita, externalPriceQuery(true), queryTelemetry()),
			execute(evita, externalPriceQuery(false), queryTelemetry()),
			List.of(CONTROL, SINGLE, VARIANTS)
		);
	}

	/**
	 * @param restrictPrimaryKeys whether to narrow the query by a primary-key filter
	 * @param client Java gRPC client connected to the test catalog
	 */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@UseDataSet(DATA_SET)
	@Tag(EXTERNAL_API)
	@Tag(GRPC)
	@DisplayName("returns exact selling quotes through the Java gRPC client on both routes")
	void shouldReportExactPricesThroughGrpc(boolean restrictPrimaryKeys, @Nonnull EvitaClient client) {
		try (final EvitaSessionContract session = client.createReadOnlySession(TEST_CATALOG)) {
			assertReportedPrices(session.queryList(externalPriceQuery(restrictPrimaryKeys), SealedEntity.class));
		}
	}

	/**
	 * @param restrictPrimaryKeys whether to narrow the query by a primary-key filter
	 * @return the query submitted to the external APIs
	 */
	@Nonnull
	private static Query externalPriceQuery(boolean restrictPrimaryKeys) {
		return query(
			collection(PRODUCT),
			filterBy(
				restrictPrimaryKeys ? entityPrimaryKeyInSet(CONTROL, SINGLE, VARIANTS) : null,
				priceInCurrency(EUR), priceInPriceLists(STANDARD)
			),
			require(
				entityFetch(priceContentRespectingFilter(), accompanyingPriceContent(REFERENCE, REFERENCE)),
				priceType(WITHOUT_TAX)
			)
		);
	}

	/**
	 * @param restrictPrimaryKeys whether to narrow the query by a primary-key filter
	 * @param tester HTTP client for the REST endpoint
	 */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@UseDataSet(DATA_SET)
	@Tag(EXTERNAL_API)
	@Tag(REST)
	@DisplayName("serializes exact selling quotes in REST")
	void shouldReportExactPricesInRest(boolean restrictPrimaryKeys, @Nonnull RestTester tester) {
		final String data = "recordPage.data";
		final String quotes = data + ".findAll { it.primaryKey > 1 }.priceForSale";
		final String reference = data + ".find { it.primaryKey == " + VARIANTS + " }.accompanyingPrices.reference";
		tester.test(TEST_CATALOG)
			.urlPathSuffix("/PRODUCT/query")
			.httpMethod(Request.METHOD_POST)
			.requestBody(
				"""
				{
					"filterBy": {
						%s
						"priceInCurrency": "EUR",
						"priceInPriceLists": ["standard"]
					},
					"require": {
						"entityFetch": {
							"priceContent": {"contentMode": "RESPECTING_FILTER"},
							"priceAccompanyingPriceContent": {
								"accompanyingPriceName": "reference",
								"priceLists": ["reference"]
							}
						},
						"priceType": "WITHOUT_TAX"
					}
				}
				""",
				restrictPrimaryKeys ? "\"entityPrimaryKeyInSet\": [1, 2, 3]," : ""
			)
			.executeAndThen()
			.statusCode(200)
			.body(
				data + ".primaryKey", equalTo(List.of(CONTROL, SINGLE, VARIANTS)),
				quotes + ".priceId", equalTo(List.of(2, 2)),
				quotes + ".priceWithoutTax", equalTo(List.of("10.01", "10.01")),
				quotes + ".priceWithTax", equalTo(List.of("12.1121", "12.1121")),
				reference + ".priceId", equalTo(12),
				reference + ".priceWithoutTax", equalTo("10.01"),
				reference + ".priceWithTax", equalTo("12.1121")
			);
	}

	/**
	 * @param restrictPrimaryKeys whether to narrow the query by a primary-key filter
	 * @param tester HTTP client for the GraphQL endpoint
	 */
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@UseDataSet(DATA_SET)
	@Tag(EXTERNAL_API)
	@Tag(GRAPHQL)
	@DisplayName("serializes exact selling quotes in GraphQL")
	void shouldReportExactPricesInGraphQl(boolean restrictPrimaryKeys, @Nonnull GraphQLTester tester) {
		final String data = "data.queryProduct.recordPage.data";
		final String quotes = data + ".findAll { it.primaryKey > 1 }.priceForSale";
		final String reference = data + ".find { it.primaryKey == " + VARIANTS + " }.priceForSale.accompanyingPrice";
		tester.test(TEST_CATALOG)
			.document(
				"""
				query {
					queryProduct(
						filterBy: {
							%s
							priceInCurrency: EUR
							priceInPriceLists: "standard"
						}
						require: {priceType: WITHOUT_TAX}
					) {
						recordPage {
							data {
								primaryKey
								priceForSale {
									priceId
									priceWithoutTax
									priceWithTax
									accompanyingPrice(priceLists: "reference") {
										priceId
										priceWithoutTax
										priceWithTax
									}
								}
							}
						}
					}
				}
				""",
				restrictPrimaryKeys ? "entityPrimaryKeyInSet: [1, 2, 3]" : ""
			)
			.executeAndThen()
			.statusCode(200)
			.body("errors", nullValue())
			.body(
				data + ".primaryKey", equalTo(List.of(CONTROL, SINGLE, VARIANTS)),
				quotes + ".priceId", equalTo(List.of(2, 2)),
				quotes + ".priceWithoutTax", equalTo(List.of("10.01", "10.01")),
				quotes + ".priceWithTax", equalTo(List.of("12.1121", "12.1121")),
				reference + ".priceId", equalTo(12),
				reference + ".priceWithoutTax", equalTo("10.01"),
				reference + ".priceWithTax", equalTo("12.1121")
			);
	}

	/**
	 * @param entity product accepting the stored price
	 * @param priceId price identifier
	 * @param priceList list containing the price
	 * @param innerId optional variant identifier
	 * @param netPrice net amount before applying VAT
	 * @param validity optional validity of the price
	 */
	private static void setPrice(
		@Nonnull EntityBuilder entity, int priceId, @Nonnull String priceList, @Nullable Integer innerId,
		@Nonnull String netPrice, @Nullable DateTimeRange validity
	) {
		final BigDecimal net = new BigDecimal(netPrice);
		entity.setPrice(
			priceId, priceList, EUR, innerId, net, BigDecimal.valueOf(21), net.multiply(new BigDecimal("1.21")),
			validity, true
		);
	}

	/**
	 * @param entities returned entities containing both the ordinary product and the product with variants
	 */
	private static void assertReportedPrices(@Nonnull List<SealedEntity> entities) {
		final SealedEntity single = entities.stream()
			.filter(it -> it.getPrimaryKey() == SINGLE).findFirst().orElseThrow();
		final SealedEntity variants = entities.stream()
			.filter(it -> it.getPrimaryKey() == VARIANTS).findFirst().orElseThrow();
		final PriceContract selling = variants.getPriceForSale().orElseThrow();
		final PriceRangeForSale range = variants.getPriceRangeForSale().orElseThrow();
		final PriceContract accompanying = variants.getPriceForSaleWithAccompanyingPrices(
			new AccompanyingPrice[]{new AccompanyingPrice(STANDARD, new String[]{STANDARD})}
		).orElseThrow().accompanyingPrices().get(STANDARD).orElseThrow();
		final PriceContract reference = variants.getPriceForSaleWithAccompanyingPrices()
			.orElseThrow().getAccompanyingPrice(REFERENCE).orElseThrow();
		assertAll(
			() -> assertQuote(single.getPriceForSale().orElseThrow(), 2, "10.01", "12.1121", "Ordinary selling price"),
			() -> assertQuote(selling, 2, "10.01", "12.1121", "Variant selling price"),
			() -> assertQuote(range.lowestPrice(), 2, "10.01", "12.1121", "Variant range minimum"),
			() -> assertQuote(range.highestPrice(), 1, "10.49", "12.6929", "Variant range maximum"),
			() -> assertQuote(accompanying, 2, "10.01", "12.1121", "Selling variant accompanying price"),
			() -> assertQuote(reference, 12, "10.01", "12.1121", "Selling variant reference price")
		);
	}

	/**
	 * @param price actual quote
	 * @param id expected price ID
	 * @param net expected stored net amount
	 * @param gross expected stored gross amount
	 * @param label description of the reported price
	 */
	private static void assertQuote(
		@Nonnull PriceContract price, int id, @Nonnull String net, @Nonnull String gross, @Nonnull String label
	) {
		assertAll(label,
			() -> assertEquals(id, price.priceId(), label + " ID"),
			() -> assertEquals(new BigDecimal(net), price.priceWithoutTax(), label + " net"),
			() -> assertEquals(new BigDecimal(gross), price.priceWithTax(), label + " gross")
		);
	}
}
