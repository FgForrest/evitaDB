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

package io.evitadb.core.query.filter.translator.price.alternative;

import io.evitadb.api.query.Query;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.structure.InitialEntityBuilder;
import io.evitadb.api.requestResponse.data.structure.Price;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.api.requestResponse.schema.CatalogEvolutionMode;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.dto.CatalogSchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.api.requestResponse.schema.dto.EntitySchemaProvider;
import io.evitadb.core.query.algebra.price.filteredPriceRecords.ResolvedFilteredPriceRecords;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate;
import io.evitadb.core.query.algebra.price.predicate.PricePredicate.PriceContractPredicate;
import io.evitadb.core.query.filter.translator.TestQueryExecutionContext;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.index.bitmap.Bitmap;
import io.evitadb.index.price.model.priceRecord.CumulatedVirtualPriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecord;
import io.evitadb.index.price.model.priceRecord.PriceRecordInnerRecordSpecific;
import io.evitadb.test.Entities;
import io.evitadb.test.TestConstants;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;

import javax.annotation.Nonnull;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Currency;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;

import static io.evitadb.api.query.QueryConstraints.*;
import static java.util.Optional.of;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FILTER;
import static io.evitadb.test.TestTags.PRICE;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;

/**
 * This test verifies behaviour of {@link SellingPriceAvailableBitmapFilter}.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2022
 */
@Tag(ENGINE)
@Tag(FILTER)
@Tag(PRICE)
class SellingPriceAvailableBitmapFilterTest {
	private static final EntitySchema PRODUCT_SCHEMA = EntitySchema._internalBuild(Entities.PRODUCT);
	private static final CatalogSchema CATALOG_SCHEMA = CatalogSchema._internalBuild(
		TestConstants.TEST_CATALOG, Collections.emptyMap(), null, EnumSet.allOf(CatalogEvolutionMode.class),
		new EntitySchemaProvider() {
			@Nonnull
			@Override
			public Collection<EntitySchemaContract> getEntitySchemas() {
				return List.of(PRODUCT_SCHEMA);
			}

			@Nonnull
			@Override
			public Optional<EntitySchemaContract> getEntitySchema(@Nonnull String entityType) {
				return of(PRODUCT_SCHEMA);
			}
		}
	);
	private static final String PRICE_LIST_BASIC = "basic";
	private static final String PRICE_LIST_VIP = "vip";
	private static final String PRICE_LIST_REFERENCE = "reference";
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final DateTimeRange FAR_FUTURE = DateTimeRange.since(
		OffsetDateTime.now().plusYears(100)
	);
	private Map<Integer, SealedEntity> entities;

	@BeforeEach
	void setUp() {
		this.entities = Stream.of(
				new InitialEntityBuilder(Entities.PRODUCT, 1)
					.setPrice(1, PRICE_LIST_REFERENCE, CZK, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("101"), false)
					.setPrice(2, PRICE_LIST_BASIC, CZK, new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), true)
					.toInstance(),
				new InitialEntityBuilder(Entities.PRODUCT, 2)
					.setPrice(10, PRICE_LIST_REFERENCE, EUR, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("101"), false)
					.setPrice(11, PRICE_LIST_BASIC, EUR, new BigDecimal("200"), new BigDecimal("21"), new BigDecimal("241"), true)
					.toInstance(),
				new InitialEntityBuilder(Entities.PRODUCT, 3)
					.setPrice(20, PRICE_LIST_REFERENCE, CZK, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("101"), false)
					.setPrice(21, PRICE_LIST_VIP, CZK, new BigDecimal("100"), new BigDecimal("21"), new BigDecimal("121"), true)
					.toInstance(),
				new InitialEntityBuilder(Entities.PRODUCT, 4)
					.setPrice(30, PRICE_LIST_REFERENCE, CZK, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("101"), false)
					.setPrice(31, PRICE_LIST_BASIC, CZK, new BigDecimal("300"), new BigDecimal("21"), new BigDecimal("361"), true)
					.setPrice(32, PRICE_LIST_VIP, CZK, new BigDecimal("320"), new BigDecimal("21"), new BigDecimal("361"), true)
					.toInstance(),
				new InitialEntityBuilder(Entities.PRODUCT, 5)
					.setPrice(40, PRICE_LIST_REFERENCE, CZK, new BigDecimal("80"), new BigDecimal("21"), new BigDecimal("101"), FAR_FUTURE, false)
					.setPrice(41, PRICE_LIST_BASIC, CZK, new BigDecimal("300"), new BigDecimal("21"), new BigDecimal("361"), FAR_FUTURE, true)
					.setPrice(42, PRICE_LIST_VIP, CZK, new BigDecimal("320"), new BigDecimal("21"), new BigDecimal("361"), FAR_FUTURE, true)
					.toInstance()
			)
			.collect(
				Collectors.toMap(SealedEntity::getPrimaryKey, Function.identity())
			);
	}

	@Test
	void shouldFilterEntitiesByCurrencyAndPriceList() {
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(null);
		final Bitmap result = filter.filter(
			new TestQueryExecutionContext(
				PRODUCT_SCHEMA,
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInCurrency(CZK),
							priceInPriceLists(PRICE_LIST_BASIC, PRICE_LIST_REFERENCE)
						)
					),
					require(
						filter.getEntityRequire()
					)
				),
				this.entities
			)
		);

		Assertions.assertArrayEquals(
			new int[]{1, 4, 5},
			result.getArray()
		);
	}

	@Test
	void shouldFilterEntitiesByCurrencyAndPriceListWithDifferentPriceLists() {
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(PRICE_LIST_REFERENCE);
		final Bitmap result = filter.filter(
			new TestQueryExecutionContext(
				PRODUCT_SCHEMA,
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInCurrency(CZK),
							priceInPriceLists(PRICE_LIST_VIP)
						)
					),
					require(
						filter.getEntityRequire()
					)
				),
				this.entities
			)
		);

		Assertions.assertArrayEquals(
			new int[]{3, 4, 5},
			result.getArray()
		);
	}

	@Test
	void shouldFilterEntitiesByCurrencyAndPriceListAndPriceFilter() {
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(
			new String[] {PRICE_LIST_REFERENCE},
			new PriceContractPredicate(
				new BigDecimal("90"), new BigDecimal("130"), QueryPriceMode.WITH_TAX, 0
			)
		);
		final Bitmap result = filter.filter(
			new TestQueryExecutionContext(
				PRODUCT_SCHEMA,
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInCurrency(CZK),
							priceInPriceLists(PRICE_LIST_VIP, PRICE_LIST_BASIC),
							priceBetween(new BigDecimal("90"), new BigDecimal("130"))
						)
					),
					require(
						filter.getEntityRequire()
					)
				),
				this.entities
			)
		);

		Assertions.assertArrayEquals(
			new int[]{1, 3},
			result.getArray()
		);
	}

	@Test
	void shouldFilterEntitiesByCurrencyAndPriceListAndPriceFilterBasicFirst() {
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(
			new String[] {PRICE_LIST_REFERENCE},
			new PriceContractPredicate(
				new BigDecimal("90"), new BigDecimal("130"), QueryPriceMode.WITH_TAX, 0
			)
		);
		final Bitmap result = filter.filter(
			new TestQueryExecutionContext(
				PRODUCT_SCHEMA,
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInCurrency(CZK),
							priceInPriceLists(PRICE_LIST_BASIC, PRICE_LIST_VIP),
							priceBetween(new BigDecimal("90"), new BigDecimal("130"))
						)
					),
					require(
						filter.getEntityRequire()
					)
				),
				this.entities
			)
		);

		Assertions.assertArrayEquals(
			new int[]{1, 3},
			result.getArray()
		);
	}

	@Test
	void shouldFilterEntitiesByCurrencyAndPriceListAndValidity() {
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(PRICE_LIST_REFERENCE);
		final Bitmap result = filter.filter(
			new TestQueryExecutionContext(
				PRODUCT_SCHEMA,
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInCurrency(CZK),
							priceInPriceLists(PRICE_LIST_BASIC, PRICE_LIST_VIP),
							priceValidIn(OffsetDateTime.now())
						)
					),
					require(
						filter.getEntityRequire()
					)
				),
				this.entities
			)
		);

		Assertions.assertArrayEquals(
			new int[]{1, 3, 4},
			result.getArray()
		);
	}

	@Test
	void shouldFilterEntitiesByCurrencyAndPriceListAndValidityInFarFuture() {
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(PRICE_LIST_REFERENCE);
		final Bitmap result = filter.filter(
			new TestQueryExecutionContext(
				PRODUCT_SCHEMA,
				Query.query(
					collection(Entities.PRODUCT),
					filterBy(
						and(
							priceInCurrency(CZK),
							priceInPriceLists(PRICE_LIST_BASIC, PRICE_LIST_VIP),
							priceValidIn(OffsetDateTime.now().plusYears(101))
						)
					),
					require(
						filter.getEntityRequire()
					)
				),
				this.entities
			)
		);

		Assertions.assertArrayEquals(
			new int[]{1, 3, 4, 5},
			result.getArray()
		);
	}


	/**
	 * A null inner record and a positive inner record remain separately addressable after summation.
	 */
	@Test
	@DisplayName("keeps the plain SUM component under inner-record key zero")
	void shouldKeepNullInnerRecordInTheSumComponentMap() {
		final BigDecimal net = new BigDecimal("1.005");
		final BigDecimal vat = BigDecimal.valueOf(21);
		final BigDecimal gross = net.multiply(new BigDecimal("1.21"));
		final SealedEntity bundle = new InitialEntityBuilder(Entities.PRODUCT, 1)
			.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
			.setPrice(1, PRICE_LIST_BASIC, CZK, null, net, vat, gross, true)
			.setPrice(2, PRICE_LIST_BASIC, CZK, 1, net.negate(), vat, gross.negate(), true)
			.toInstance();
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(
			null, new PriceContractPredicate(BigDecimal.ZERO, BigDecimal.ZERO, QueryPriceMode.WITHOUT_TAX, 2)
		);
		final TestQueryExecutionContext context = new TestQueryExecutionContext(
			PRODUCT_SCHEMA,
			Query.query(
				collection(Entities.PRODUCT),
				filterBy(priceInCurrency(CZK), priceInPriceLists(PRICE_LIST_BASIC)),
				require(filter.getEntityRequire())
			),
			Map.of(1, bundle)
		) {
			@Nonnull
			@Override
			public QueryPriceMode getQueryPriceMode() {
				return QueryPriceMode.WITHOUT_TAX;
			}
		};
		Assertions.assertArrayEquals(new int[]{1}, filter.filter(context).getArray());
		final ResolvedFilteredPriceRecords records = Assertions.assertInstanceOf(
			ResolvedFilteredPriceRecords.class, filter.getFilteredPriceRecords(context)
		);
		final CumulatedVirtualPriceRecord sum = Assertions.assertInstanceOf(
			CumulatedVirtualPriceRecord.class, records.getPriceRecords()[0]
		);
		Assertions.assertEquals(0, sum.priceWithoutTax());
		Assertions.assertEquals(2, sum.innerRecordPrices().size());
		final PriceRecord plain = Assertions.assertInstanceOf(PriceRecord.class, sum.innerRecordPrices().get(0));
		Assertions.assertEquals(101, plain.priceWithoutTax());
		Assertions.assertEquals(-101, sum.innerRecordPrices().get(1).priceWithoutTax());
	}

	/**
	 * The variants tie on their net amount at two decimal places, so without tax the lower price ID sells; their
	 * indexed gross amounts differ, so with tax the cheaper gross sells. `PRODUCT_SCHEMA` indexes prices at the
	 * default two decimal places, which the amounts rely on.
	 *
	 * @param mode price mode the query filters and sorts by
	 */
	@ParameterizedTest
	@EnumSource(QueryPriceMode.class)
	@DisplayName("emits the index-equivalent variant and both histogram observations")
	void shouldEmitIndexEquivalentVariantInEachPriceMode(@Nonnull QueryPriceMode mode) {
		final SealedEntity product = new InitialEntityBuilder(PRODUCT_SCHEMA, 1)
			.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE)
			.setPrice(
				1, PRICE_LIST_BASIC, CZK, 1, new BigDecimal("1.013"), BigDecimal.valueOf(21),
				new BigDecimal("1.22573"), true
			)
			.setPrice(
				2, PRICE_LIST_BASIC, CZK, 2, new BigDecimal("1.009"), BigDecimal.valueOf(21),
				new BigDecimal("1.22089"), true
			)
			.toInstance();
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(
			null, PricePredicate.ALL_CONTRACT_FILTER, true
		);
		final TestQueryExecutionContext context = new TestQueryExecutionContext(
			PRODUCT_SCHEMA,
			Query.query(
				collection(Entities.PRODUCT),
				filterBy(priceInCurrency(CZK), priceInPriceLists(PRICE_LIST_BASIC)),
				require(filter.getEntityRequire(), priceType(mode))
			),
			Map.of(1, product)
		) {
			@Nonnull
			@Override
			public QueryPriceMode getQueryPriceMode() {
				return mode;
			}
		};
		final boolean withTax = mode == QueryPriceMode.WITH_TAX;
		final int expectedVariant = withTax ? 2 : 1;
		Assertions.assertArrayEquals(new int[]{1}, filter.filter(context).getArray());
		final ResolvedFilteredPriceRecords records = Assertions.assertInstanceOf(
			ResolvedFilteredPriceRecords.class, filter.getFilteredPriceRecords(context)
		);
		final PriceRecordInnerRecordSpecific sellingPrice = Assertions.assertInstanceOf(
			PriceRecordInnerRecordSpecific.class, records.getPriceRecords()[0]
		);
		Assertions.assertAll(
			() -> Assertions.assertEquals(expectedVariant, sellingPrice.priceId()),
			() -> Assertions.assertEquals(expectedVariant, sellingPrice.innerRecordId()),
			() -> Assertions.assertEquals(101, sellingPrice.priceWithoutTax()),
			() -> Assertions.assertEquals(withTax ? 122 : 123, sellingPrice.priceWithTax())
		);
		final ResolvedFilteredPriceRecords histogram = Assertions.assertInstanceOf(
			ResolvedFilteredPriceRecords.class, filter.getFilteredPriceRecordsForHistogram(context)
		);
		assertThat(
			Arrays.stream(histogram.getPriceRecords())
				.map(price -> List.of(
					price.innerRecordId(), price.priceId(), price.priceWithoutTax(), price.priceWithTax()
				))
				.toList(),
			containsInAnyOrder(List.of(1, 1, 101, 123), List.of(2, 2, 101, 122))
		);
	}

	/**
	 * @param handling price handling of the only entity in the prefetched pool
	 */
	@ParameterizedTest
	@EnumSource(value = PriceInnerRecordHandling.class, names = {"NONE", "SUM", "LOWEST_PRICE"})
	@DisplayName("advertises per-inner-record histogram observations only when it emits them")
	void shouldExposeHistogramCapabilityOnlyForEmittedInnerRecords(@Nonnull PriceInnerRecordHandling handling) {
		final SealedEntity product = new InitialEntityBuilder(PRODUCT_SCHEMA, 1)
			.setPriceInnerRecordHandling(handling)
			.setPrice(1, PRICE_LIST_BASIC, CZK, 1, BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, true)
			.toInstance();
		final SellingPriceAvailableBitmapFilter filter = new SellingPriceAvailableBitmapFilter(
			null, PricePredicate.ALL_CONTRACT_FILTER, true
		);
		final TestQueryExecutionContext context = new TestQueryExecutionContext(
			PRODUCT_SCHEMA,
			Query.query(
				collection(Entities.PRODUCT),
				filterBy(priceInCurrency(CZK), priceInPriceLists(PRICE_LIST_BASIC)),
				require(filter.getEntityRequire())
			),
			Map.of(1, product)
		);
		Assertions.assertArrayEquals(new int[]{1}, filter.filter(context).getArray());
		final boolean perInnerRecord = handling == PriceInnerRecordHandling.LOWEST_PRICE;
		Assertions.assertAll(
			() -> Assertions.assertEquals(perInnerRecord, filter.exposesPerInnerRecordHistogramRecords(), "Capability"),
			() -> Assertions.assertEquals(
				perInnerRecord ? 1 : 0,
				Assertions.assertInstanceOf(
					ResolvedFilteredPriceRecords.class, filter.getFilteredPriceRecordsForHistogram(context)
				).getPriceRecords().length,
				"Number of per-inner-record observations"
			)
		);
	}


	/**
	 * @param net stored net amount
	 * @param gross stored gross amount
	 * @param indexedNet expected net amount in cents
	 * @param indexedGross expected gross amount in cents
	 */
	@ParameterizedTest
	@CsvSource({
		"12.30, 14.88, 1230, 1488",
		"-21474836.48, 21474836.47, -2147483648, 2147483647",
		"1.2E+2, 1.4E+2, 12000, 14000",
		"1.0049, 1.005, 100, 101",
		"-1.0049, -1.005, -100, -101"
	})
	@DisplayName("converts net and gross prices to cents, rounding half cents away from zero")
	void shouldConvertAmountsAtIndexedPrecision(
		@Nonnull BigDecimal net, @Nonnull BigDecimal gross, int indexedNet, int indexedGross
	) {
		final Price price = new Price(
			new PriceKey(1, PRICE_LIST_BASIC, CZK), null, net, BigDecimal.ZERO, gross, null, true
		);
		final int actualNet = PricePredicate.toIndexedPrice(price, 2, QueryPriceMode.WITHOUT_TAX);
		final int actualGross = PricePredicate.toIndexedPrice(price, 2, QueryPriceMode.WITH_TAX);
		Assertions.assertAll(
			() -> Assertions.assertEquals(indexedNet, actualNet, "Net amount"),
			() -> Assertions.assertEquals(indexedGross, actualGross, "Gross amount")
		);
	}
}
