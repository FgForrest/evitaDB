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
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.Price;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.Price.PriceKey;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PRICE;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies what is stored when prices of an entity are written through a custom editor contract: rewriting all the
 * prices at once, setting a price from method arguments and removing prices both from a stored entity and from an
 * entity that was not stored yet.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Entity editor proxy writing prices")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(PRICE)
class PriceEditorProxyingFunctionalTest {
	private static final String PRICE_EDITOR_DATA_SET = "priceEditorDataSet";
	private static final String PRODUCT = "product";
	private static final String BASIC = "basic";
	private static final String VIP = "vip";
	private static final String DISCOUNT = "discount";
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final Currency CZK = Currency.getInstance("CZK");

	/**
	 * Defines the schema of the product. Every test creates its own product.
	 *
	 * @param evita the evitaDB instance
	 */
	@DataSet(value = PRICE_EDITOR_DATA_SET, destroyAfterClass = true, readOnly = false)
	void setUp(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withPriceInCurrency(EUR, CZK)
					.updateVia(session);
			}
		);
	}

	@Nested
	@DisplayName("Setting prices")
	class SettersTest {

		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("should rewrite all prices of a stored product")
		void shouldRewriteAllPricesOfStoredProduct(Evita evita) {
			final SealedEntity byList = editProduct(
				evita, 1,
				editor -> assertSame(
					editor, editor.setAllPricesAsList(List.of(price(1, BASIC, EUR, "10"), price(9, VIP, EUR, "90")))
				)
			);
			final SealedEntity byArray = editProduct(
				evita, 2,
				editor -> editor.setAllPricesAsArray(price(1, BASIC, EUR, "10"), price(9, VIP, EUR, "90"))
			);
			final SealedEntity byEmptyList = editProduct(evita, 3, editor -> editor.setAllPricesAsList(List.of()));

			assertAll(
				() -> assertEquals(List.of("1:basic:EUR:10", "9:vip:EUR:90"), describePrices(byList)),
				() -> assertEquals(List.of("1:basic:EUR:10", "9:vip:EUR:90"), describePrices(byArray)),
				() -> assertEquals(List.of(), describePrices(byEmptyList))
			);
		}

		/**
		 * Verifies that storing one change does not turn a partial price fetch into a full one.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Keeps the price replacement guard after successive upserts")
		void shouldKeepPriceReplacementGuardAfterUpsert(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 39)
					.setPrice(price(1, BASIC, EUR, "10"))
					.setPrice(price(2, VIP, EUR, "20"))
					.upsertVia(session);
				final ProductEditor editor = session.queryOne(
					query(collection(PRODUCT), filterBy(entityPrimaryKeyInSet(39), priceInPriceLists(BASIC)),
						require(entityFetch(priceContentRespectingFilter()))),
					SealedProduct.class
				).orElseThrow().openForWrite();
				for (String amount : List.of("15", "16", "17")) {
					assertThrows(ContextMissingException.class, () -> editor.setAllPricesAsList(List.of()));
					editor.setPrice(price(1, BASIC, EUR, amount));
					editor.upsertVia(session);
					assertEquals(
						List.of("1:basic:EUR:" + amount, "2:vip:EUR:20"),
						describePrices(fetchProduct(session, 39))
					);
				}
				assertThrows(ContextMissingException.class, () -> editor.setAllPricesAsList(List.of()));
			});
		}

		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("should add or update a single price and keep the others")
		void shouldAddOrUpdateSinglePrice(Evita evita) {
			final SealedEntity product = editProduct(
				evita, 11,
				editor -> {
					// the first one updates the price stored under the same key, the others are new
					editor.setPrice(price(1, BASIC, EUR, "11"));
					editor.setDiscountPrice(
						new BigDecimal("40"), new BigDecimal("48.4"), new BigDecimal("21"), "EUR", 4, null, 100
					);
					editor.setPrice(
						new BigDecimal("50"), new BigDecimal("60.5"), new BigDecimal("21"), VIP, CZK, 5
					);
				}
			);

			final PriceContract fromArguments = product.getPrice(4, DISCOUNT, EUR).orElseThrow();
			assertAll(
				() -> assertEquals(
					List.of(
						"1:basic:EUR:11", "2:vip:EUR:20", "3:basic:CZK:30", "4:discount:EUR:40", "5:vip:CZK:50"
					),
					describePrices(product)
				),
				() -> assertEquals(new BigDecimal("48.4"), fromArguments.priceWithTax()),
				() -> assertEquals(new BigDecimal("21"), fromArguments.taxRate()),
				() -> assertEquals(100, fromArguments.innerRecordId()),
				() -> assertNull(fromArguments.validity()),
				() -> assertTrue(fromArguments.indexed())
			);
		}
		/** Verifies that a setter fixed to a price list validates the supplied price. */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Rejects a price belonging to another price list")
		void shouldRejectPriceWhenItsListDiffers(Evita evita) {
			final SealedEntity product = editProduct(evita, 12, editor -> assertThrows(
				EvitaInvalidUsageException.class, () -> editor.setBasicPrice(price(4, VIP, CZK, "40"))
			));
			assertEquals(List.of("1:basic:EUR:10", "2:vip:EUR:20", "3:basic:CZK:30"), describePrices(product));
		}

		/** Verifies that an earlier edit cannot keep a price outside the replacement. */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Drops prices set earlier by the same editor when replacing all prices")
		void shouldDropPendingPriceWhenReplacingAllPrices(Evita evita) {
			final SealedEntity product = editProduct(evita, 13, editor -> {
				editor.setPrice(price(4, DISCOUNT, CZK, "40"));
				editor.setAllPricesAsArray(price(2, VIP, EUR, "20"));
			});
			assertEquals(List.of("2:vip:EUR:20"), describePrices(product));
		}

	}

	@Nested
	@DisplayName("Removing prices")
	class RemovalTest {

		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("should return the removed prices of a product that was not stored yet")
		void shouldReturnRemovedPricesOfNewProduct(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final PriceContract price = price(1, BASIC, EUR, "10");
					final ProductEditor editor = session.createNewEntity(ProductEditor.class, 21);

					editor.setPrice(price);
					assertTrue(editor.removeAllPrices());
					assertFalse(editor.removeAllPrices());
					editor.setPrice(price);
					assertEquals(
						List.of(price.priceKey()),
						editor.removeAllPricesAndReturnTheirCollection().stream().map(PriceContract::priceKey).toList()
					);
					editor.setPrice(price);
					assertEquals(
						List.of(price.priceKey()),
						Arrays.stream(editor.removeAllPricesAndReturnThem()).map(PriceContract::priceKey).toList()
					);
					editor.setPrice(price);
					assertArrayEquals(new int[]{1}, editor.removeAllPricesAndReturnTheirIds());
					editor.setPrice(price);
					assertArrayEquals(
						new PriceKey[]{price.priceKey()}, editor.removeAllPricesAndReturnTheirPriceKeys()
					);

					editor.upsertVia(session);
					assertEquals(List.of(), describePrices(fetchProduct(session, 21)));
				}
			);
		}

		/** @param evita database with the product schema */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Should return only matching price IDs and keep the result independent of later edits")
		void shouldSnapshotRemovedPriceIds(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor editor = session.createNewEntity(ProductEditor.class, 22);
				editor.setPrice(price(1, BASIC, EUR, "10"));
				editor.setPrice(price(2, VIP, CZK, "20"));
				final List<Long> removed = editor.removePricesAndReturnIds(EUR);
				assertEquals(List.of(1L), removed);
				assertTrue(editor.removePricesAndReturnIds(EUR).isEmpty());
				assertArrayEquals(new int[]{2}, editor.removeAllPricesAndReturnTheirIds());
				assertEquals(List.of(1L), removed);
				assertThrows(UnsupportedOperationException.class, removed::clear);
			});
		}

		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("should remove prices in the passed currency")
		void shouldRemovePricesByCurrency(Evita evita) {
			final SealedEntity product = editProduct(evita, 31, editor -> editor.removePricesByCurrency(EUR));

			assertEquals(List.of("3:basic:CZK:30"), describePrices(product));
		}

		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("should tell whether the price was removed and do nothing when the product has no such price")
		void shouldTellWhetherPriceWasRemoved(Evita evita) {
			final SealedEntity product = editProduct(
				evita, 41,
				editor -> {
					// the same id and currency, but a price list the product has no price in
					assertFalse(editor.removePrice(price(1, VIP, EUR, "10")));
					assertNull(editor.removePriceAndReturnIt(1, VIP, EUR));

					assertEquals(2, editor.getPrices(EUR).size());
					assertTrue(editor.removePrice(price(1, BASIC, EUR, "10")));
					assertEquals(2, editor.getPrices(EUR).iterator().next().priceId());
					final PriceContract removedPrice = editor.removePriceAndReturnIt(2, VIP, EUR);
					assertNotNull(removedPrice);
					assertEquals(Set.of(), editor.getPrices(EUR));
					assertEquals(new BigDecimal("20"), removedPrice.priceWithoutTax());
				}
			);

			assertEquals(List.of("3:basic:CZK:30"), describePrices(product));
		}
		/** Verifies a missing price is harmless when the complete price set was fetched. */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Ignores missing prices in void and fluent removals")
		void shouldIgnoreMissingPriceWhenAllPricesWereFetched(Evita evita) {
			final SealedEntity product = editProduct(evita, 33, editor -> {
				final PriceKey key = new PriceKey(9, BASIC, EUR);
				editor.removePriceWithoutResult(key);
				assertSame(editor, editor.removePriceFluently(key));
			});
			assertEquals(List.of("1:basic:EUR:10", "2:vip:EUR:20", "3:basic:CZK:30"), describePrices(product));
		}

		/** Verifies removal of an absent price in a currency allowed by the schema. */
		@Test
		@DisplayName("Ignores missing prices on a new entity")
		void shouldIgnoreMissingPriceWhenTheEntityIsNew(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(PRODUCT).withoutGeneratedPrimaryKey().withPriceInCurrency(EUR)
					.verifySchemaStrictly().updateVia(session);
				final ProductEditor editor = session.createNewEntity(ProductEditor.class, 38);
				final PriceKey absent = new PriceKey(9, BASIC, EUR);
				editor.removePriceWithoutResult(absent);
				assertSame(editor, editor.removePriceFluently(absent));
				editor.upsertVia(session);
				assertEquals(List.of(), describePrices(fetchProduct(session, 38)));
			});
		}

		/** Verifies that a partial fetch can still remove a stored price by key. */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Removes a known price hidden by a price-list filter")
		void shouldRemoveStoredPriceWhenHiddenByPriceFilter(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 34)
					.setPrice(price(1, BASIC, EUR, "10"))
					.setPrice(price(2, VIP, EUR, "20"))
					.upsertVia(session);
				final ProductEditor editor = session.queryOne(
					query(collection(PRODUCT), filterBy(entityPrimaryKeyInSet(34), priceInPriceLists(BASIC)),
						require(entityFetch(priceContentRespectingFilter()))),
					SealedProduct.class
				).orElseThrow().openForWrite();
				editor.removePriceWithoutResult(new PriceKey(2, VIP, EUR));
				editor.upsertVia(session);
				assertEquals(List.of("1:basic:EUR:10"), describePrices(fetchProduct(session, 34)));
			});
		}

		/** Verifies that clearing prices cancels a pending addition as well. */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Removes every stored or newly set price")
		void shouldClearPendingPriceWhenRemovingAllPrices(Evita evita) {
			final SealedEntity product = editProduct(evita, 35, editor -> {
				editor.setPrice(price(4, DISCOUNT, CZK, "40"));
				assertTrue(editor.removeAllPrices());
			});
			assertEquals(List.of(), describePrices(product));
		}

		/** Verifies both exact and filter-based removal can select a currency by code. */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Removes prices selected by a currency code")
		void shouldRemovePricesWhenCurrencyIsSuppliedAsCode(Evita evita) {
			assertAll(
				() -> assertEquals(List.of("3:basic:CZK:30"), describePrices(editProduct(
					evita, 36, editor -> editor.removePricesByCurrencyCode("EUR")
				))),
				() -> assertEquals(List.of("2:vip:EUR:20", "3:basic:CZK:30"), describePrices(editProduct(
					evita, 37, editor -> editor.removePriceByCurrencyCode(1, BASIC, "EUR")
				)))
			);
		}

		/**
		 * Preserves stored and pending prices when the removal method belongs to another list.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(PRICE_EDITOR_DATA_SET)
		@DisplayName("Rejects price and key removals outside the method's list")
		void shouldRejectRemovalWhenPriceBelongsToAnotherList(@Nonnull Evita evita) {
			final SealedEntity product = editProduct(evita, 250, editor -> {
				final PriceContract vip = price(2, VIP, EUR, "20");
				final PriceContract pending = price(4, VIP, CZK, "40");
				editor.setPrice(pending);
				assertThrows(EvitaInvalidUsageException.class, () -> editor.removeBasicPrice(vip));
				assertThrows(EvitaInvalidUsageException.class, () -> editor.removeBasicPrice(vip.priceKey()));
				assertThrows(EvitaInvalidUsageException.class, () -> editor.removeBasicPrice(pending.priceKey()));
			});
			assertTrue(product.getPrice(2, VIP, EUR).isPresent());
			assertTrue(product.getPrice(4, VIP, CZK).isPresent());
		}

	}

	/**
	 * Stores a product with three prices - 1 (basic, EUR, 10), 2 (vip, EUR, 20) and 3 (basic, CZK, 30), edits it and
	 * returns the stored product.
	 *
	 * @param evita     the evitaDB instance
	 * @param productId the primary key of the product
	 * @param edit      the modification made through the editor
	 * @return the product as stored in the database
	 */
	@Nonnull
	private static SealedEntity editProduct(
		@Nonnull Evita evita,
		int productId,
		@Nonnull Consumer<ProductEditor> edit
	) {
		return evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.createNewEntity(PRODUCT, productId)
					.setPrice(price(1, BASIC, EUR, "10"))
					.setPrice(price(2, VIP, EUR, "20"))
					.setPrice(price(3, BASIC, CZK, "30"))
					.upsertVia(session);
				final ProductEditor editor = session.getEntity(SealedProduct.class, productId, entityFetchAllContent())
					.orElseThrow()
					.openForWrite();
				edit.accept(editor);
				editor.upsertVia(session);
				return fetchProduct(session, productId);
			}
		);
	}

	/**
	 * Creates a price without tax.
	 *
	 * @param priceId   the external id of the price
	 * @param priceList the price list
	 * @param currency  the currency
	 * @param amount    the amount
	 * @return the price
	 */
	@Nonnull
	private static PriceContract price(
		int priceId,
		@Nonnull String priceList,
		@Nonnull Currency currency,
		@Nonnull String amount
	) {
		final BigDecimal price = new BigDecimal(amount);
		return new io.evitadb.api.requestResponse.data.structure.Price(
			priceId, priceList, currency, null, price, BigDecimal.ZERO, price, null, true
		);
	}

	/**
	 * Reads the stored product without any proxy.
	 *
	 * @param session   the session to read from
	 * @param productId the primary key of the product
	 * @return the stored product
	 */
	@Nonnull
	private static SealedEntity fetchProduct(@Nonnull EvitaSessionContract session, int productId) {
		return session.getEntity(PRODUCT, productId, entityFetchAllContent()).orElseThrow();
	}

	/**
	 * Describes the prices of the product by their id, price list, currency and amount without tax.
	 *
	 * @param product the stored product
	 * @return ordered descriptions of the prices
	 */
	@Nonnull
	private static List<String> describePrices(@Nonnull SealedEntity product) {
		return product.getPrices()
			.stream()
			.map(
				it -> it.priceId() + ":" + it.priceList() + ":" + it.currency().getCurrencyCode() + ":" +
					it.priceWithoutTax().toPlainString()
			)
			.sorted()
			.toList();
	}

	/**
	 * Read contract of the product.
	 */
	@EntityRef(PRODUCT)
	public interface Product extends EntityClassifier {

		/**
		 * @param currency requested currency
		 * @return current prices including pending edits
		 */
		@Price
		@Nonnull Set<PriceContract> getPrices(@Nonnull Currency currency);

	}

	/**
	 * Stored product that can be opened for write.
	 */
	public interface SealedProduct extends Product, SealedInstance<Product, ProductEditor> {
	}

	/**
	 * Write contract of the product.
	 */
	public interface ProductEditor extends Product, InstanceEditor<Product> {

		/**
		 * Adds or updates the price.
		 *
		 * @param price the price
		 */
		@Price
		void setPrice(@Nonnull PriceContract price);

		/**
		 * Adds or updates the price composed of the arguments.
		 *
		 * @param priceWithoutTax the amount without tax
		 * @param priceWithTax the amount with tax
		 * @param taxRate the tax rate
		 * @param priceList the price list
		 * @param currency the currency
		 * @param priceId the external id of the price
		 */
		@Price
		void setPrice(
			@Nonnull BigDecimal priceWithoutTax,
			@Nonnull BigDecimal priceWithTax,
			@Nonnull BigDecimal taxRate,
			@Nonnull String priceList,
			@Nonnull Currency currency,
			int priceId
		);

		/**
		 * Adds or updates the price in the discount price list composed of the arguments.
		 *
		 * @param priceWithoutTax the amount without tax
		 * @param priceWithTax the amount with tax
		 * @param taxRate the tax rate
		 * @param currencyCode the ISO code of the currency
		 * @param priceId the external id of the price
		 * @param validIn the validity of the price, null when unlimited
		 * @param innerRecordId the inner record id, null when there is none
		 */
		@Price(priceList = DISCOUNT)
		void setDiscountPrice(
			@Nonnull BigDecimal priceWithoutTax,
			@Nonnull BigDecimal priceWithTax,
			@Nonnull BigDecimal taxRate,
			@Nonnull String currencyCode,
			int priceId,
			@Nullable DateTimeRange validIn,
			@Nullable Integer innerRecordId
		);

		/**
		 * Rewrites all prices.
		 *
		 * @param allPrices the prices the product should have
		 * @return the editor itself
		 */
		@Price
		@Nonnull
		ProductEditor setAllPricesAsList(@Nonnull List<PriceContract> allPrices);

		/**
		 * Rewrites all prices and returns nothing.
		 *
		 * @param allPrices the prices the product should have
		 */
		@Price
		void setAllPricesAsArray(PriceContract... allPrices);

		/**
		 * Removes all prices and returns true when there were any.
		 *
		 * @return true when a price was removed
		 */
		@Price
		@RemoveWhenExists
		boolean removeAllPrices();

		/**
		 * Removes all prices and returns them as a collection.
		 *
		 * @return the removed prices
		 */
		@Price
		@RemoveWhenExists
		@Nonnull
		Collection<PriceContract> removeAllPricesAndReturnTheirCollection();

		/**
		 * Removes all prices and returns them as an array.
		 *
		 * @return the removed prices
		 */
		@Price
		@RemoveWhenExists
		@Nonnull
		PriceContract[] removeAllPricesAndReturnThem();

		/**
		 * Removes all prices and returns their external ids.
		 *
		 * @return the ids of the removed prices
		 */
		@Price
		@RemoveWhenExists
		@Nonnull
		int[] removeAllPricesAndReturnTheirIds();

		/**
		 * Removes all prices and returns their business keys.
		 *
		 * @return the business keys of the removed prices
		 */
		@Price
		@RemoveWhenExists
		@Nonnull
		PriceKey[] removeAllPricesAndReturnTheirPriceKeys();

		/**
		 * Removes all prices in the currency.
		 *
		 * @param currency the currency
		 */
		@Price
		@RemoveWhenExists
		void removePricesByCurrency(@Nonnull Currency currency);

		/**
		 * @param currency currency to remove
		 * @return the IDs of the removed prices
		 */
		@Price
		@RemoveWhenExists
		@Nonnull
		List<Long> removePricesAndReturnIds(@Nonnull Currency currency);

		/**
		 * Removes the price with the same business key and returns true when there was any.
		 *
		 * @param price the price
		 * @return true when a price was removed
		 */
		@Price
		@RemoveWhenExists
		boolean removePrice(@Nonnull PriceContract price);

		/**
		 * Removes the price of the passed business key and returns it.
		 *
		 * @param priceId the external id of the price
		 * @param priceList the price list
		 * @param currency the currency
		 * @return the removed value, or null when there was none
		 */
		@Price
		@RemoveWhenExists
		@Nullable
		PriceContract removePriceAndReturnIt(int priceId, @Nonnull String priceList, @Nonnull Currency currency);
		/**
		 * Sets a price in the basic price list.
		 *
		 * @param price the basic price
		 */
		@Price(priceList = BASIC)
		void setBasicPrice(@Nonnull PriceContract price);

		/**
		 * Removes a price in the basic list.
		 *
		 * @param price the price to remove
		 */
		@Price(priceList = BASIC)
		@RemoveWhenExists
		void removeBasicPrice(@Nonnull PriceContract price);

		/**
		 * Removes a price by its key in the basic list.
		 *
		 * @param key the key to remove
		 */
		@Price(priceList = BASIC)
		@RemoveWhenExists
		void removeBasicPrice(@Nonnull PriceKey key);

		/**
		 * Removes a price.
		 *
		 * @param key the price key
		 */
		@Price
		@RemoveWhenExists
		void removePriceWithoutResult(@Nonnull PriceKey key);

		/**
		 * Removes a price and returns the editor.
		 *
		 * @param key the price key
		 * @return the editor
		 */
		@Price
		@RemoveWhenExists
		@Nonnull
		ProductEditor removePriceFluently(@Nonnull PriceKey key);

		/**
		 * Removes all prices in the given currency.
		 *
		 * @param currencyCode the ISO currency code
		 */
		@Price
		@RemoveWhenExists
		void removePricesByCurrencyCode(@Nonnull String currencyCode);

		/**
		 * Removes the price matching the key.
		 *
		 * @param priceId the price id
		 * @param priceList the price list
		 * @param currencyCode the ISO currency code
		 */
		@Price
		@RemoveWhenExists
		void removePriceByCurrencyCode(int priceId, @Nonnull String priceList, @Nonnull String currencyCode);

	}
}
