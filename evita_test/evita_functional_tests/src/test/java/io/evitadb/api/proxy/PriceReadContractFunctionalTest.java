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

package io.evitadb.api.proxy;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.proxy.impl.ProxycianFactory;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.query.require.QueryPriceMode;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.Price;
import io.evitadb.api.requestResponse.data.annotation.PriceForSale;
import io.evitadb.api.requestResponse.data.annotation.PriceForSaleRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.test.Entities;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.ReflectionLookup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PRICE;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies which prices a custom read contract returns: all fetched prices, the prices that compete for being the
 * selling price, and the selling price with its accompanying prices. Prices are compared by their price id.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Prices read through a custom contract")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(PRICE)
class PriceReadContractFunctionalTest {
	private static final String DATA_SET = "priceReadContract";
	private static final String BASIC = "basic";
	private static final String VIP = "vip";
	private static final String REFERENCE = "reference";
	private static final String PURCHASE = "purchase";
	private static final Currency CZK = Currency.getInstance("CZK");
	private static final Currency EUR = Currency.getInstance("EUR");
	/**
	 * Moment in which the limited price is valid.
	 */
	private static final OffsetDateTime DURING_SALE = OffsetDateTime.of(2026, 6, 15, 12, 0, 0, 0, ZoneOffset.UTC);
	/**
	 * Moment in which the limited price is not valid any more.
	 */
	private static final OffsetDateTime AFTER_SALE = OffsetDateTime.of(2026, 8, 15, 12, 0, 0, 0, ZoneOffset.UTC);
	/**
	 * Product with prices in two currencies and three price lists.
	 */
	private static final int PRICED_PRODUCT = 1;
	/**
	 * Product without any price.
	 */
	private static final int UNPRICED_PRODUCT = 2;
	/**
	 * Product with two variants, each of them with its own price for sale.
	 */
	private static final int PRODUCT_WITH_VARIANTS = 3;
	private static final int PRODUCT_WITH_SUM = 4;

	/**
	 * Stores the products. The ids of the prices are unique among all products.
	 *
	 * @param evita the evitaDB instance
	 * @return empty carrier, the tests know the stored prices
	 */
	@DataSet(DATA_SET)
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT).withoutGeneratedPrimaryKey().withPrice().updateVia(session);
			session.createNewEntity(Entities.PRODUCT, PRICED_PRODUCT)
				.setPrice(1, BASIC, CZK, amount(100), amount(21), amount(121), true)
				.setPrice(2, VIP, CZK, amount(80), amount(21), amount(97), true)
				.setPrice(3, BASIC, EUR, amount(4), amount(21), amount(5), true)
				.setPrice(4, REFERENCE, CZK, amount(130), amount(21), amount(157), false)
				.setPrice(5, PURCHASE, CZK, amount(60), amount(21), amount(73), false)
				.setPrice(
					6, "sale", CZK, amount(50), amount(21), amount(61),
					DateTimeRange.between(DURING_SALE.minusMonths(1), DURING_SALE.plusMonths(1)), true
				)
				.upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, UNPRICED_PRODUCT).upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, PRODUCT_WITH_VARIANTS)
				.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE)
				.setPrice(11, BASIC, CZK, 1, amount(100), amount(21), amount(121), true)
				.setPrice(12, VIP, CZK, 1, amount(80), amount(21), amount(97), true)
				.setPrice(13, BASIC, CZK, 2, amount(90), amount(50), amount(135), true)
				.upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, PRODUCT_WITH_SUM)
				.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM)
				.setPrice(21, BASIC, CZK, 1, amount(10), amount(21), amount(12), true)
				.setPrice(22, VIP, CZK, 1, amount(20), amount(21), amount(24), true)
				.setPrice(23, BASIC, CZK, 2, amount(30), amount(21), amount(36), true)
				.upsertVia(session);
		});
		return new DataCarrier();
	}

	/**
	 * Creates the amount of a price.
	 *
	 * @param value the amount
	 * @return the amount as a decimal number
	 */
	@Nonnull
	private static BigDecimal amount(int value) {
		return new BigDecimal(value);
	}

	/**
	 * Loads a product by its primary key, so there is no context to calculate the price for sale in.
	 *
	 * @param session      the session to read in
	 * @param contractType the custom contract
	 * @param primaryKey   the primary key of the product
	 * @param content      the content to fetch
	 * @param <T>          type of the contract
	 * @return the product
	 */
	@Nonnull
	private static <T extends Serializable> T fetch(
		@Nonnull EvitaSessionContract session,
		@Nonnull Class<T> contractType,
		int primaryKey,
		@Nonnull EntityContentRequire... content
	) {
		return session.getEntity(contractType, primaryKey, content).orElseThrow();
	}

	/**
	 * Queries a product for its price for sale in CZK, where the `vip` price list wins over the `basic` one.
	 *
	 * @param session      the session to read in
	 * @param contractType the custom contract
	 * @param primaryKey   the primary key of the product
	 * @param <T>          type of the contract
	 * @return the product with the context of the price for sale
	 */
	@Nonnull
	private static <T extends Serializable> T queryForSale(
		@Nonnull EvitaSessionContract session,
		@Nonnull Class<T> contractType,
		int primaryKey
	) {
		return session.queryOne(
			query(
				collection(Entities.PRODUCT),
				filterBy(
					entityPrimaryKeyInSet(primaryKey),
					priceInCurrency(CZK),
					priceInPriceLists(VIP, BASIC)
				),
				require(
					entityFetch(
						priceContentRespectingFilter(),
						accompanyingPriceContentDefault(),
						accompanyingPriceContent(PURCHASE, PURCHASE)
					),
					defaultAccompanyingPriceLists(REFERENCE)
				)
			),
			contractType
		).orElseThrow();
	}

	/**
	 * Collects the ids of the prices.
	 *
	 * @param prices the prices
	 * @return the price ids
	 */
	@Nonnull
	private static Set<Integer> ids(@Nonnull Collection<PriceContract> prices) {
		return prices.stream().map(PriceContract::priceId).collect(Collectors.toSet());
	}

	/**
	 * Collects the ids of the prices.
	 *
	 * @param prices the prices
	 * @return the price ids
	 */
	@Nonnull
	private static Set<Integer> ids(@Nonnull PriceContract[] prices) {
		return ids(Arrays.asList(prices));
	}

	@Nested
	@DisplayName("All fetched prices")
	class AllPricesTest {

		/**
		 * The price list in the annotation or an argument narrows the prices, the return type must not change which
		 * ones are returned.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the same prices in every documented return type")
		@UseDataSet(DATA_SET)
		void shouldReturnSamePricesWhenReadInEveryDocumentedReturnType(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = fetch(
				session, PriceContractView.class, PRICED_PRODUCT, priceContentAll()
			);

			assertEquals(Set.of(1, 2, 3, 4, 5, 6), ids(product.getAllPricesIfPresent().orElseThrow()));
			assertEquals(Set.of(1, 2, 3, 4, 5, 6), ids(product.getAllPricesAsArrayIfPresent().orElseThrow()));
			assertEquals(Set.of(1, 3), ids(product.getBasicPrices()));
			assertEquals(Set.of(1, 3), ids(product.getBasicPricesAsSet()));
			assertEquals(Set.of(1, 3), ids(product.getBasicPricesAsArray()));
			assertEquals(Set.of(1, 2, 4, 5, 6), ids(product.getPrices(CZK)));
			assertEquals(Set.of(1, 2, 4, 5, 6), ids(product.getPricesAsSet(CZK)));
			assertEquals(Set.of(1, 2, 4, 5, 6), ids(product.getPricesAsArray(CZK)));
			assertEquals(2, product.getVipPrice().orElseThrow().priceId());
		}

		/**
		 * The entity has no price, which is known only because the prices were fetched.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return empty results when the prices were fetched but there are none")
		@UseDataSet(DATA_SET)
		void shouldReturnEmptyResultsWhenEntityHasNoPrice(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = fetch(
				session, PriceContractView.class, UNPRICED_PRODUCT, priceContentAll()
			);

			assertEquals(Optional.empty(), product.getAllPricesIfPresent());
			assertEquals(List.of(), product.getBasicPrices());
			assertEquals(Set.of(), product.getBasicPricesAsSet());
			assertEquals(0, product.getBasicPricesAsArray().length);
			assertEquals(Optional.empty(), product.getVipPrice());
			assertEquals(List.of(), List.copyOf(product.getAllPricesOrThrow()));
		}

		/**
		 * An entity with prices must not look like an entity without them.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell missing prices from prices that were not fetched")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextWhenPricesWereNotFetched(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = fetch(session, PriceContractView.class, PRICED_PRODUCT);

			assertAll(
				() -> assertThrows(ContextMissingException.class, product::getAllPricesOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getAllPricesIfPresentOrThrow)
			);
			assertEquals(Optional.empty(), product.getAllPricesIfPresent());
			assertEquals(Optional.empty(), product.getAllPricesAsArrayIfPresent());
			assertEquals(Optional.empty(), product.getVipPrice());
			assertNull(product.getBasicPricesAsArray());
			assertDoesNotThrow(() -> product.getPrices(CZK));
			assertDoesNotThrow(() -> product.getPricesAsSet(CZK));
			assertNull(product.getPricesAsArray(CZK));
		}
	}

	@Nested
	@DisplayName("Prices for sale")
	class PricesForSaleTest {

		/**
		 * The query gives the order of the price lists, the entity keeps it for the contract.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the selling price of the query and its accompanying prices")
		@UseDataSet(DATA_SET)
		void shouldReturnSellingAndAccompanyingPricesWhenEntityWasQueriedForSale(
			@Nonnull EvitaSessionContract session
		) {
			final PriceContractView product = queryForSale(session, PriceContractView.class, PRICED_PRODUCT);

			assertEquals(2, product.getPriceForSale().priceId());
			assertEquals(2, product.getPriceForSaleIfPresent().orElseThrow().priceId());
			assertEquals(4, product.getReferencePrice().priceId());
			assertEquals(5, product.getPurchasePrice().orElseThrow().priceId());
		}

		/**
		 * The argument narrows the fetched prices independently of the query's price-list priority.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Calculates a selling price for the requested list and moment")
		@UseDataSet(DATA_SET)
		void shouldReturnPriceOfPassedPriceListWhenQueryUsedSeveralOfThem(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = queryForSale(session, PriceContractView.class, PRICED_PRODUCT);
			final PriceContractView withSalePrices = session.queryOne(
				query(
					collection(Entities.PRODUCT),
					filterBy(
						entityPrimaryKeyInSet(PRICED_PRODUCT), priceInCurrency(CZK), priceInPriceLists(VIP, "sale")
					),
					require(entityFetch(priceContentRespectingFilter()))
				),
				PriceContractView.class
			).orElseThrow();

			assertAll(
				() -> assertEquals(1, product.getPriceForSale(BASIC, CZK).priceId()),
				() -> assertEquals(6, withSalePrices.getPriceForSale("sale", CZK, DURING_SALE).priceId()),
				() -> assertNull(withSalePrices.getPriceForSale("sale", CZK, AFTER_SALE)),
				() -> assertThrows(ContextMissingException.class, () -> product.getPriceForSale("omitted", CZK)),
				() -> assertThrows(ContextMissingException.class, () -> product.getPriceForSale(BASIC, EUR))
			);
		}

		/**
		 * The price tax mode belongs to the query even when the arguments select another list.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Uses the query price mode to select a variant from one list")
		@UseDataSet(DATA_SET)
		void shouldUseQueryPriceModeWhenSelectingFromOneList(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = session.queryOne(
				query(
					collection(Entities.PRODUCT),
					filterBy(
						entityPrimaryKeyInSet(PRODUCT_WITH_VARIANTS),
						priceInCurrency(CZK), priceInPriceLists(VIP, BASIC)
					),
					require(priceType(QueryPriceMode.WITHOUT_TAX), entityFetch(priceContentRespectingFilter()))
				),
				PriceContractView.class
			).orElseThrow();
			assertEquals(13, product.getPriceForSale(BASIC, CZK).priceId());
		}

		/**
		 * Matching calls agree with the entity for every inner record handling and proxy source.
		 *
		 * @param id identifies a product with NONE, LOWEST_PRICE or SUM handling
		 * @param session the session to read in
		 */
		@ParameterizedTest
		@ValueSource(ints = {PRICED_PRODUCT, PRODUCT_WITH_VARIANTS, PRODUCT_WITH_SUM})
		@DisplayName("Keeps the matching-context price for decorators, plain entities and builders")
		@UseDataSet(DATA_SET)
		void shouldKeepSellingPriceWhenArgumentsMatchTheQuery(int id, @Nonnull EvitaSessionContract session) {
			final SealedEntity entity = session.queryOne(
				query(
					collection(Entities.PRODUCT),
					filterBy(entityPrimaryKeyInSet(id), priceInCurrency(CZK), priceInPriceLists(BASIC)),
					require(entityFetch(priceContentRespectingFilter()))
				),
				SealedEntity.class
			).orElseThrow();
			final PriceContract expected = entity.getPriceForSale(CZK, null, BASIC).orElseThrow();
			final ProxyFactory factory = new ProxycianFactory(ReflectionLookup.NO_CACHE_INSTANCE);
			assertAll(
				() -> assertEquals(
					expected,
					factory.createEntityProxy(PriceContractView.class, entity, Map.of()).getPriceForSale(BASIC, CZK)
				),
				() -> assertEquals(expected, factory.createEntityProxy(
					PriceContractView.class, ((EntityDecorator) entity).getDelegate(), Map.of()
				).getPriceForSale(BASIC, CZK)),
				() -> assertEquals(expected, factory.createEntityProxy(
					PriceContractView.class, entity.openForWrite(), Map.of()
				).getPriceForSale(BASIC, CZK))
			);
		}

		/**
		 * Each variant of the product offers one price, the arguments only narrow the offer.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return all prices available for sale narrowed by price list and currency")
		@UseDataSet(DATA_SET)
		void shouldReturnPricesAvailableForSaleWhenNarrowedByArguments(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = queryForSale(session, PriceContractView.class, PRODUCT_WITH_VARIANTS);

			assertEquals(Set.of(12, 13), ids(product.getAllPricesForSale()));
			assertEquals(Set.of(12, 13), ids(product.getAllPricesForSaleAsList()));
			assertEquals(Set.of(12, 13), ids(product.getAllPricesForSaleAsSet()));
			assertEquals(Set.of(13), ids(product.getAllPricesForSale(BASIC)));
			assertEquals(Set.of(12, 13), ids(product.getAllPricesForSale(CZK)));
			assertEquals(Set.of(), ids(product.getAllPricesForSale(EUR)));
			assertEquals(Set.of(12), ids(product.getAllPricesForSale(VIP, CZK)));
			assertEquals(Set.of(13), ids(product.getAllPricesForSaleAsList(BASIC)));
			assertEquals(Set.of(13), ids(product.getAllPricesForSaleAsSet(BASIC)));
		}

		/**
		 * Without a query the caller passes the price list, the currency and the moment instead.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the price chosen by the arguments when there is no query to take them from")
		@UseDataSet(DATA_SET)
		void shouldReturnPriceChosenByArgumentsWhenEntityWasNotQueriedForSale(
			@Nonnull EvitaSessionContract session
		) {
			final PriceContractView product = fetch(
				session, PriceContractView.class, PRICED_PRODUCT, priceContentAll()
			);

			assertEquals(1, product.getPriceForSale(BASIC, CZK).priceId());
			assertEquals(3, product.getPriceForSale(BASIC, EUR).priceId());
			assertNull(product.getPriceForSale(VIP, EUR));
			assertNull(product.getPriceForSale(REFERENCE, CZK), "A price that is not indexed is never for sale.");
			assertEquals(6, product.getPriceForSale("sale", CZK, DURING_SALE).priceId());
			assertNull(product.getPriceForSale("sale", CZK, AFTER_SALE));
		}

		/**
		 * The prices are there, only nobody said which of them is the selling one.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell that the context is missing when the entity was not queried for sale")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextWhenEntityWasNotQueriedForSale(@Nonnull EvitaSessionContract session) {
			final PriceContractView product = fetch(
				session, PriceContractView.class, PRICED_PRODUCT, priceContentAll()
			);

			assertThrows(ContextMissingException.class, product::getPriceForSale);
			assertAll(
				() -> assertThrows(ContextMissingException.class, product::getAllPricesForSale),
				() -> assertThrows(ContextMissingException.class, product::getPriceForSaleIfPresentOrThrow)
			);
			assertThrows(ContextMissingException.class, () -> product.getAllPricesForSale(BASIC));
			assertThrows(ContextMissingException.class, product::getReferencePrice);
			assertEquals(Optional.empty(), product.getPriceForSaleIfPresent());
			assertEquals(Optional.empty(), product.getPurchasePrice());
		}

		/**
		 * An argument does not change the rule that only a method declaring the exception may throw it.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should not throw when the context is missing and the method declares no exception")
		@UseDataSet(DATA_SET)
		void shouldNotThrowWhenContextIsMissingAndMethodWithArgumentDeclaresNoException(
			@Nonnull EvitaSessionContract session
		) {
			final QuietPriceContract product = fetch(
				session, QuietPriceContract.class, PRICED_PRODUCT, priceContentAll()
			);

			assertNull(product.getAllPricesForSale(BASIC));
			assertDoesNotThrow(() -> product.getAllPricesForSaleAsList(BASIC));
			assertDoesNotThrow(() -> product.getAllPricesForSaleAsSet(BASIC));
		}
	}

	@Nested
	@DisplayName("Prices passed to a record")
	class RecordTest {

		/**
		 * The record sees the same selling price as the interface.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should fill a record with the prices for sale of the query")
		@UseDataSet(DATA_SET)
		void shouldFillRecordWithPricesForSaleWhenEntityWasQueriedForSale(@Nonnull EvitaSessionContract session) {
			final PriceRecord product = queryForSale(session, PriceRecord.class, PRODUCT_WITH_VARIANTS);

			assertEquals(12, product.priceForSale().priceId());
			assertEquals(Set.of(12, 13), ids(product.allPricesForSale()));
			assertEquals(Set.of(12, 13), ids(product.allPricesForSaleAsList()));
			assertEquals(Set.of(12, 13), ids(product.allPricesForSaleAsSet()));
			assertEquals(Set.of(11, 13), ids(product.basicPrices()));
		}

		/**
		 * A record has no other way to say "not fetched" than null or an empty collection.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should create a record with nulls and empty collections when no prices were fetched")
		@UseDataSet(DATA_SET)
		void shouldCreateRecordWhenPricesWereNotFetched(@Nonnull EvitaSessionContract session) {
			final PriceRecord product = fetch(session, PriceRecord.class, PRICED_PRODUCT);

			assertNull(product.priceForSale());
			assertNull(product.allPricesForSale());
			assertEquals(List.of(), product.allPricesForSaleAsList());
			assertEquals(Set.of(), product.allPricesForSaleAsSet());
			assertEquals(List.of(), product.basicPrices());
		}
	}

	/**
	 * Read contract with the documented ways to read prices.
	 */
	@EntityRef(Entities.PRODUCT)
	public interface PriceContractView extends Serializable {
		/**
		 * @return the selling price, if the entity has one
		 * @throws ContextMissingException when the query omitted the selling-price context
		 */
		@PriceForSale
		@Nonnull Optional<PriceContract> getPriceForSaleIfPresentOrThrow() throws ContextMissingException;

		/**
		 * @return the fetched prices, or an empty optional when the entity has no prices
		 * @throws ContextMissingException when prices were not fetched
		 */
		@Price
		@Nonnull Optional<List<PriceContract>> getAllPricesIfPresentOrThrow() throws ContextMissingException;


		/**
		 * Reads the prices.
		 *
		 * @return the prices
		 * @throws ContextMissingException when the data were not fetched
		 */
		@Price
		@Nonnull
		Collection<PriceContract> getAllPricesOrThrow() throws ContextMissingException;

		/**
		 * Reads the prices.
		 *
		 * @return the prices, or an empty optional when there is none
		 */
		@Price
		@Nonnull
		Optional<List<PriceContract>> getAllPricesIfPresent();

		/**
		 * Reads the prices.
		 *
		 * @return the prices, or an empty optional when there is none
		 */
		@Price
		@Nonnull
		Optional<PriceContract[]> getAllPricesAsArrayIfPresent();

		/**
		 * Reads the prices from the `basic` price list.
		 *
		 * @return the prices from the `basic` price list, or null when they were not fetched
		 */
		@Price(priceList = BASIC)
		@Nullable
		List<PriceContract> getBasicPrices();

		/**
		 * Reads the prices from the `basic` price list.
		 *
		 * @return the prices from the `basic` price list, or null when they were not fetched
		 */
		@Price(priceList = BASIC)
		@Nullable
		Set<PriceContract> getBasicPricesAsSet();

		/**
		 * Reads the prices from the `basic` price list.
		 *
		 * @return the prices from the `basic` price list, or null when they were not fetched
		 */
		@Price(priceList = BASIC)
		@Nullable
		PriceContract[] getBasicPricesAsArray();

		/**
		 * Reads the prices.
		 *
		 * @param currency the currency of the price
		 * @return the prices, or null when they were not fetched
		 */
		@Price
		@Nullable
		List<PriceContract> getPrices(@Nonnull Currency currency);

		/**
		 * Reads the prices.
		 *
		 * @param currency the currency of the price
		 * @return the prices, or null when they were not fetched
		 */
		@Price
		@Nullable
		Set<PriceContract> getPricesAsSet(@Nonnull Currency currency);

		/**
		 * Reads the prices.
		 *
		 * @param currency the currency of the price
		 * @return the prices, or null when they were not fetched
		 */
		@Price
		@Nullable
		PriceContract[] getPricesAsArray(@Nonnull Currency currency);

		/**
		 * Reads the price from the `vip` price list.
		 *
		 * @return the price from the `vip` price list, or an empty optional when there is none
		 */
		@Price(priceList = VIP)
		@Nonnull
		Optional<PriceContract> getVipPrice();

		/**
		 * Reads the price for sale.
		 *
		 * @return the price for sale, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSale
		@Nullable
		PriceContract getPriceForSale() throws ContextMissingException;

		/**
		 * Reads the price for sale.
		 *
		 * @return the price for sale, or an empty optional when there is none
		 */
		@PriceForSale
		@Nonnull
		Optional<PriceContract> getPriceForSaleIfPresent();

		/**
		 * Reads the price for sale.
		 *
		 * @param priceList the price list of the price
		 * @param currency  the currency of the price
		 * @return the price for sale, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSale
		@Nullable
		PriceContract getPriceForSale(
			@Nonnull String priceList, @Nonnull Currency currency
		) throws ContextMissingException;

		/**
		 * Reads the price for sale.
		 *
		 * @param priceList the price list of the price
		 * @param currency  the currency of the price
		 * @param validAt   the moment in which the price must be valid
		 * @return the price for sale, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSale
		@Nullable
		PriceContract getPriceForSale(
			@Nonnull String priceList, @Nonnull Currency currency, @Nonnull OffsetDateTime validAt
		) throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		PriceContract[] getAllPricesForSale() throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		PriceContract[] getAllPricesForSale(@Nonnull String priceList) throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @param currency the currency of the price
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		PriceContract[] getAllPricesForSale(@Nonnull Currency currency) throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @param currency  the currency of the price
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		PriceContract[] getAllPricesForSale(
			@Nonnull String priceList, @Nonnull Currency currency
		) throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		List<PriceContract> getAllPricesForSaleAsList() throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		List<PriceContract> getAllPricesForSaleAsList(@Nonnull String priceList) throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		Set<PriceContract> getAllPricesForSaleAsSet() throws ContextMissingException;

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @return the prices available for sale
		 * @throws ContextMissingException when the data were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		Set<PriceContract> getAllPricesForSaleAsSet(@Nonnull String priceList) throws ContextMissingException;

		/**
		 * Reads the accompanying price.
		 *
		 * @return the accompanying price, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AccompanyingPrice
		@Nullable
		PriceContract getReferencePrice() throws ContextMissingException;

		/**
		 * Reads the accompanying price for the purchase.
		 *
		 * @return the accompanying price for the purchase, or an empty optional when there is none
		 */
		@AccompanyingPrice(name = PURCHASE)
		@Nonnull
		Optional<PriceContract> getPurchasePrice();

	}

	/**
	 * Read contract whose methods declare no exception.
	 */
	@EntityRef(Entities.PRODUCT)
	public interface QuietPriceContract extends Serializable {

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @return the prices available for sale, or null when they were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		PriceContract[] getAllPricesForSale(@Nonnull String priceList);

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @return the prices available for sale, or null when they were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		List<PriceContract> getAllPricesForSaleAsList(@Nonnull String priceList);

		/**
		 * Reads the prices available for sale.
		 *
		 * @param priceList the price list of the price
		 * @return the prices available for sale, or null when they were not fetched
		 */
		@PriceForSaleRef
		@Nullable
		Set<PriceContract> getAllPricesForSaleAsSet(@Nonnull String priceList);

	}

	/**
	 * Immutable read contract filled through the constructor.
	 *
	 * @param id                     the primary key of the product
	 * @param priceForSale           the selling price
	 * @param allPricesForSale       the prices available for sale as an array
	 * @param allPricesForSaleAsList the prices available for sale as a list
	 * @param allPricesForSaleAsSet  the prices available for sale as a set
	 * @param basicPrices            the prices from the `basic` price list
	 */
	@EntityRef(Entities.PRODUCT)
	public record PriceRecord(
		@PrimaryKeyRef int id,
		@PriceForSale @Nullable PriceContract priceForSale,
		@PriceForSaleRef @Nullable PriceContract[] allPricesForSale,
		@PriceForSaleRef @Nonnull List<PriceContract> allPricesForSaleAsList,
		@PriceForSaleRef @Nonnull Set<PriceContract> allPricesForSaleAsSet,
		@Price(priceList = BASIC) @Nonnull List<PriceContract> basicPrices
	) implements Serializable {
	}
}
