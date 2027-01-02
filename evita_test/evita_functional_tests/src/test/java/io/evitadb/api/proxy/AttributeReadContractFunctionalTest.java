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
import io.evitadb.api.exception.EntityClassInvalidException;
import io.evitadb.api.proxy.impl.ProxycianFactory;
import io.evitadb.api.query.require.EntityContentRequire;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.structure.EntityDecorator;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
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

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

import static io.evitadb.api.query.QueryConstraints.attributeContentAll;
import static io.evitadb.api.query.QueryConstraints.dataInLocales;
import static io.evitadb.api.query.QueryConstraints.dataInLocalesAll;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies what a custom read contract returns for entity attributes: the same stored value in every return type the
 * user documentation offers, and the difference between a value that is not set and a value that was not fetched.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Entity attributes read through a custom contract")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(ATTRIBUTE)
class AttributeReadContractFunctionalTest {
	private static final String DATA_SET = "attributeReadContract";
	private static final String PRIORITY = "priority";
	private static final String WEIGHT = "weight";
	private static final String STATUS = "status";
	private static final String MARKETS = "markets";
	private static final String NAME = "name";
	private static final String KEYWORDS = "keywords";
	private static final String CONDITION = "condition";
	/**
	 * Product with a value in every attribute.
	 */
	private static final int FILLED_PRODUCT = 1;
	/**
	 * Product that has no attribute set.
	 */
	private static final int BLANK_PRODUCT = 2;

	/**
	 * Stores one product with all attributes and one with none.
	 *
	 * @param evita the evitaDB instance
	 * @return empty carrier, the tests know the stored values
	 */
	@DataSet(DATA_SET)
	@Nonnull
	DataCarrier setUp(@Nonnull Evita evita) {
		evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(Entities.PRODUCT)
				.withoutGeneratedPrimaryKey()
				.withLocale(Locale.ENGLISH, Locale.GERMAN)
				.withAttribute(PRIORITY, Integer.class, AttributeSchemaEditor::nullable)
				.withAttribute("numbers", Integer[].class, AttributeSchemaEditor::nullable)
				.withAttribute("letters", Character[].class, AttributeSchemaEditor::nullable)
				.withAttribute("flags", Boolean[].class, AttributeSchemaEditor::nullable)
				.withAttribute(WEIGHT, Long.class, AttributeSchemaEditor::nullable)
				.withAttribute(STATUS, String.class, AttributeSchemaEditor::nullable)
				.withAttribute(MARKETS, String[].class, AttributeSchemaEditor::nullable)
				.withAttribute(NAME, String.class, whichIs -> whichIs.localized().nullable())
				.withAttribute(KEYWORDS, String[].class, whichIs -> whichIs.localized().nullable())
				.withAttribute(CONDITION, String.class, whichIs -> whichIs.localized().nullable())
				.updateVia(session);
			session.createNewEntity(Entities.PRODUCT, FILLED_PRODUCT)
				.setAttribute(PRIORITY, 5)
				.setAttribute("numbers", new Integer[]{1, 2})
				.setAttribute("letters", new Character[]{'a', 'b'})
				.setAttribute("flags", new Boolean[]{true, false})
				.setAttribute(WEIGHT, 9L)
				.setAttribute(STATUS, Status.ACTIVE.name())
				.setAttribute(MARKETS, new String[]{"EU", "US"})
				.setAttribute(NAME, Locale.ENGLISH, "Chair")
				.setAttribute(NAME, Locale.GERMAN, "Stuhl")
				.setAttribute(KEYWORDS, Locale.ENGLISH, new String[]{"sit", "wood"})
				.setAttribute(KEYWORDS, Locale.GERMAN, new String[]{"sitzen", "Holz"})
				.setAttribute(CONDITION, Locale.ENGLISH, Status.ACTIVE.name())
				.setAttribute(CONDITION, Locale.GERMAN, Status.RETIRED.name())
				.upsertVia(session);
			session.createNewEntity(Entities.PRODUCT, BLANK_PRODUCT).upsertVia(session);
			session.defineEntitySchema(Entities.PRODUCT)
				.withAttribute("published", Boolean.class, it -> it.nullable().withDefaultValue(true))
				.withAttribute("stock", Integer.class, it -> it.nullable().withDefaultValue(7))
				.withAttribute("channels", String[].class, it -> it.nullable().withDefaultValue(new String[]{"web"}))
				.updateVia(session);
		});
		return new DataCarrier();
	}

	/**
	 * Loads a product as the given contract.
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

	@Nested
	@DisplayName("Value set and fetched")
	class FetchedValueTest {

		/**
		 * All forms of an array attribute must carry the same items, the ordered ones in the stored order.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the same items in every form of an array attribute")
		@UseDataSet(DATA_SET)
		void shouldReturnSameItemsWhenReadInEveryFormOfArrayAttribute(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll()
			);

			assertArrayEquals(new String[]{"EU", "US"}, product.getMarkets());
			assertEquals(List.of("EU", "US"), product.getMarketsAsList());
			assertEquals(List.of("EU", "US"), List.copyOf(product.getMarketsAsCollection()));
			assertEquals(Set.of("EU", "US"), product.getMarketsAsSet());
			assertEquals(List.of("EU", "US"), List.copyOf(product.getMarketsIfPresent().orElseThrow()));
			assertArrayEquals(new String[]{"EU", "US"}, product.getMarketsAsArrayIfPresent().orElseThrow());
		}

		/**
		 * Array components are converted to the primitive type requested by the contract.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Reads boxed attributes as primitive arrays")
		@UseDataSet(DATA_SET)
		void shouldReadBoxedValuesWhenPrimitiveArraysAreRequested(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll()
			);
			assertAll(
				() -> assertArrayEquals(new int[]{1, 2}, product.getNumbers()),
				() -> assertArrayEquals(new long[]{1, 2}, product.getNumbersAsLongs()),
				() -> assertArrayEquals(new short[]{1, 2}, product.getNumbersAsShorts()),
				() -> assertArrayEquals(new byte[]{1, 2}, product.getNumbersAsBytes()),
				() -> assertArrayEquals(new char[]{'a', 'b'}, product.getLetters()),
				() -> assertArrayEquals(new boolean[]{true, false}, product.getFlags())
			);
		}

		/**
		 * The contract may ask for another integer type than the schema declares.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should convert a number to the type the contract declares")
		@UseDataSet(DATA_SET)
		void shouldConvertNumberWhenContractDeclaresAnotherIntegerType(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll()
			);

			assertEquals(5, product.getPriority());
			assertEquals(OptionalInt.of(5), product.getPriorityIfPresent());
			assertEquals(5L, product.getPriorityAsLong());
			assertEquals((short) 5, product.getPriorityAsShort());
			assertEquals(OptionalLong.of(9L), product.getWeightIfPresent());
			assertEquals(OptionalInt.of(9), product.getWeightAsIntIfPresent());
		}

		/**
		 * The stored string is the name of the enum constant.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should convert a string to the enum the contract declares")
		@UseDataSet(DATA_SET)
		void shouldConvertStringWhenContractDeclaresEnum(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll(), dataInLocales(Locale.GERMAN)
			);

			assertEquals(Status.ACTIVE, product.getStatus());
			assertEquals(Optional.of(Status.ACTIVE), product.getStatusIfPresent());
			assertEquals(Status.RETIRED, product.getCondition());
		}
	}

	@Nested
	@DisplayName("Value not set")
	class MissingValueTest {

		/**
		 * The attributes were fetched, so even the methods declaring the exception must answer.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return null or an empty wrapper when the attribute was fetched but is not set")
		@UseDataSet(DATA_SET)
		void shouldReturnNullOrEmptyWhenAttributeIsNotSet(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, BLANK_PRODUCT, attributeContentAll(), dataInLocales(Locale.ENGLISH)
			);

			assertNull(product.getPriority());
			assertNull(product.getPriorityOrThrow());
			assertEquals(OptionalInt.empty(), product.getPriorityIfPresent());
			assertEquals(OptionalInt.empty(), product.getPriorityIfPresentOrThrow());
			assertEquals(OptionalLong.empty(), product.getWeightIfPresent());
			assertNull(product.getStatus());
			assertNull(product.getMarkets());
			assertEquals(List.of(), product.getMarketsAsList());
			assertEquals(List.of(), product.getMarketsAsListOrThrow());
			assertEquals(Set.of(), product.getMarketsAsSet());
			assertEquals(Optional.empty(), product.getMarketsIfPresent());
			assertNull(product.getNameOrThrow());
			assertEquals(Optional.empty(), product.getNameIfPresentOrThrow());
			assertEquals(List.of(), product.getKeywordsAsList());
		}

		/**
		 * A record has no other way to say "not set" than null or an empty collection, so it must still be created.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should create a record with nulls and empty collections when no attribute is set")
		@UseDataSet(DATA_SET)
		void shouldCreateRecordWhenNoAttributeIsSet(@Nonnull EvitaSessionContract session) {
			final AttributeRecord product = fetch(
				session, AttributeRecord.class, BLANK_PRODUCT, attributeContentAll(), dataInLocales(Locale.ENGLISH)
			);

			assertBlankRecord(product);
		}
	}

	@Nested
	@DisplayName("Value not fetched")
	class NotFetchedValueTest {

		/**
		 * The stored value must not be mistaken for a missing one when the method can say the difference.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should throw when the attribute was not fetched and the method declares the exception")
		@UseDataSet(DATA_SET)
		void shouldThrowWhenAttributeWasNotFetchedAndExceptionIsDeclared(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(session, AttributeContract.class, FILLED_PRODUCT);

			assertThrows(ContextMissingException.class, product::getPriorityOrThrow);
			assertAll(
				() -> assertThrows(ContextMissingException.class, product::getMarketsAsListOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getPriorityIfPresentOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getMarketsIfPresentOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getWeightOrThrow),
				() -> assertThrows(ContextMissingException.class, product::getStatusOrThrow),
				() -> assertThrows(ContextMissingException.class, product::isPublishedOrThrow)
			);
			assertThrows(ContextMissingException.class, () -> product.getNameOrThrow(Locale.ENGLISH));
		}

		/**
		 * A method that declares no exception must not surprise the caller with one, nor with a null wrapper.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return null or an empty wrapper when the method declares no exception")
		@UseDataSet(DATA_SET)
		void shouldReturnNullOrEmptyWhenAttributeWasNotFetchedAndNoExceptionIsDeclared(
			@Nonnull EvitaSessionContract session
		) {
			final AttributeContract product = fetch(session, AttributeContract.class, FILLED_PRODUCT);

			assertNull(product.getPriority());
			assertEquals(OptionalInt.empty(), product.getPriorityIfPresent());
			assertEquals(OptionalLong.empty(), product.getWeightIfPresent());
			assertEquals(Optional.empty(), product.getStatusIfPresent());
			assertNull(product.getMarkets());
			assertEquals(Optional.empty(), product.getMarketsAsArrayIfPresent());
			assertNull(product.getName());
			assertEquals(Optional.empty(), product.getNameIfPresent());
			assertEquals(Optional.empty(), product.getKeywordsIfPresent());
		}

		/**
		 * Empty collection getters do not expose missing context even with an unrelated declared exception.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Returns empty collections and false for unfetched attributes")
		@UseDataSet(DATA_SET)
		void shouldReturnEmptyCollectionsAndFalseWhenAttributeWasNotFetched(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(session, AttributeContract.class, FILLED_PRODUCT);
			assertAll(
				() -> assertEquals(List.of(), product.getMarketsAsList()),
				() -> assertEquals(Set.of(), product.getMarketsAsSet()),
				() -> assertTrue(product.getMarketsAsCollection().isEmpty()),
				() -> assertFalse(product.isPublished()),
				() -> assertNull(product.getPriorityWithUnrelatedException())
			);
		}

		/**
		 * The schema default is visible only when the attribute was fetched.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Exposes schema defaults only for fetched attributes")
		@UseDataSet(DATA_SET)
		void shouldUseSchemaDefaultOnlyWhenAttributeWasFetched(@Nonnull EvitaSessionContract session) {
			final AttributeContract unfetched = fetch(session, AttributeContract.class, FILLED_PRODUCT);
			final DefaultsRecord record = fetch(session, DefaultsRecord.class, FILLED_PRODUCT);
			final AttributeContract fetched = fetch(
				session, AttributeContract.class, BLANK_PRODUCT, attributeContentAll()
			);
			assertAll(
				() -> assertEquals(Optional.empty(), unfetched.getStock()),
				() -> assertEquals(Optional.empty(), unfetched.getChannels()),
				() -> assertNull(record.stock()),
				() -> assertEquals(List.of(), record.channels()),
				() -> assertEquals(Optional.of(7), fetched.getStock()),
				() -> assertEquals(Optional.of(List.of("web")), fetched.getChannels())
			);
		}

		/**
		 * A record cannot say the difference, so it reports the data it does not have as not set.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should create a record with nulls and empty collections when no attribute was fetched")
		@UseDataSet(DATA_SET)
		void shouldCreateRecordWhenNoAttributeWasFetched(@Nonnull EvitaSessionContract session) {
			assertBlankRecord(fetch(session, AttributeRecord.class, FILLED_PRODUCT));
		}
	}

	@Nested
	@DisplayName("Localized value")
	class LocalizedValueTest {

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should use the builder locale and reflect pending attribute updates")
		@UseDataSet(DATA_SET)
		void shouldReadUpdatedTranslationFromBuilder(@Nonnull EvitaSessionContract session) {
			final SealedEntity entity = session.getEntity(
				Entities.PRODUCT, FILLED_PRODUCT, attributeContentAll(), dataInLocales(Locale.GERMAN)
			).orElseThrow();
			final ProxyFactory factory = new ProxycianFactory(ReflectionLookup.NO_CACHE_INSTANCE);
			final AttributeContract updated = factory.createEntityProxy(
				AttributeContract.class, entity.openForWrite().setAttribute(NAME, Locale.GERMAN, "Sitz"), Map.of()
			);
			assertEquals("Sitz", updated.getName());
			assertEquals(Optional.of(List.of("sitzen", "Holz")), updated.getKeywordsIfPresent());
			assertEquals(Optional.empty(), updated.getNameIfPresent(Locale.ENGLISH));
			final AttributeContract plain = factory.createEntityProxy(
				AttributeContract.class, ((EntityDecorator) entity).getDelegate(), Map.of()
			);
			assertNull(plain.getName());
			assertEquals("Stuhl", plain.getName(Locale.GERMAN));
		}

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should reject a scalar record field for an array attribute")
		@UseDataSet(DATA_SET)
		void shouldRejectScalarArrayTarget(@Nonnull EvitaSessionContract session) {
			assertThrows(EntityClassInvalidException.class, () -> fetch(
				session, InvalidMarketsRecord.class, FILLED_PRODUCT, attributeContentAll()
			));
		}

		/** @param session session with the product fixtures */
		@Test
		@DisplayName("Should reject a single name or enum when translations are ambiguous")
		@UseDataSet(DATA_SET)
		void shouldRejectAmbiguousScalars(@Nonnull EvitaSessionContract session) {
			for (final Class<? extends Serializable> type : List.of(NameRecord.class, ConditionRecord.class)) {
				final EntityClassInvalidException error = assertThrows(EntityClassInvalidException.class, () -> fetch(
					session, type, FILLED_PRODUCT, attributeContentAll(), dataInLocalesAll()
				));
				assertInstanceOf(EvitaInvalidUsageException.class, error.getCause());
			}
		}

		/**
		 * The only fetched locale is the one to read when the method has no argument.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the value of the only fetched locale when no locale is passed")
		@UseDataSet(DATA_SET)
		void shouldReturnValueOfOnlyFetchedLocaleWhenNoLocaleIsPassed(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll(), dataInLocales(Locale.GERMAN)
			);

			assertEquals("Stuhl", product.getName());
			assertEquals(Optional.of("Stuhl"), product.getNameIfPresent());
			assertArrayEquals(new String[]{"sitzen", "Holz"}, product.getKeywords());
			assertEquals(List.of("sitzen", "Holz"), product.getKeywordsAsList());
			assertEquals(Set.of("sitzen", "Holz"), product.getKeywordsAsSet());
			assertEquals(Optional.of(List.of("sitzen", "Holz")), product.getKeywordsIfPresent());
		}

		/**
		 * With several fetched locales the argument chooses the translation in every return type.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should return the translation in the passed locale when several locales were fetched")
		@UseDataSet(DATA_SET)
		void shouldReturnTranslationInPassedLocaleWhenSeveralLocalesWereFetched(
			@Nonnull EvitaSessionContract session
		) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT,
				attributeContentAll(), dataInLocales(Locale.ENGLISH, Locale.GERMAN)
			);

			assertEquals("Chair", product.getName(Locale.ENGLISH));
			assertEquals("Stuhl", product.getName(Locale.GERMAN));
			assertEquals(Optional.of("Stuhl"), product.getNameIfPresent(Locale.GERMAN));
			assertArrayEquals(new String[]{"sit", "wood"}, product.getKeywords(Locale.ENGLISH));
			assertEquals(List.of("sitzen", "Holz"), product.getKeywordsAsList(Locale.GERMAN));
			assertEquals(Set.of("sitzen", "Holz"), product.getKeywordsAsSet(Locale.GERMAN));
			assertEquals(Optional.of(Set.of("sitzen", "Holz")), product.getKeywordsAsSetIfPresent(Locale.GERMAN));
		}

		/**
		 * A translation that exists but was not fetched is the case that silently hides data when it is mixed up.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should tell a translation that was not fetched when the passed locale was not fetched")
		@UseDataSet(DATA_SET)
		void shouldReportMissingContextWhenPassedLocaleWasNotFetched(@Nonnull EvitaSessionContract session) {
			final AttributeContract product = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll(), dataInLocales(Locale.ENGLISH)
			);

			assertThrows(ContextMissingException.class, () -> product.getNameOrThrow(Locale.GERMAN));
			assertNull(product.getName(Locale.GERMAN));
			assertEquals(Optional.empty(), product.getKeywordsAsSetIfPresent(Locale.GERMAN));
			assertEquals(Optional.empty(), product.getNameIfPresent(Locale.GERMAN));
		}

		/**
		 * A localized getter without a locale needs exactly one fetched translation.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Reports missing locale according to the getter's contract")
		@UseDataSet(DATA_SET)
		void shouldReportMissingLocaleWhenNoSingleLocaleWasFetched(@Nonnull EvitaSessionContract session) {
			final AttributeContract localized = fetch(
				session, AttributeContract.class, FILLED_PRODUCT, attributeContentAll(), dataInLocalesAll()
			);
			final AttributeContract unfetched = fetch(session, AttributeContract.class, FILLED_PRODUCT);
			assertAll(
				() -> assertThrows(ContextMissingException.class, localized::getNameOrThrow),
				() -> assertThrows(ContextMissingException.class, localized::getKeywordsAsListOrThrow),
				() -> assertThrows(ContextMissingException.class, unfetched::getNameOrThrow),
				() -> assertThrows(ContextMissingException.class, unfetched::getKeywordsAsListOrThrow),
				() -> assertNull(localized.getName()),
				() -> assertEquals(List.of(), localized.getKeywordsAsList()),
				() -> assertEquals(Set.of(), localized.getKeywordsAsSet()),
				() -> assertEquals(Optional.empty(), localized.getKeywordsIfPresent())
			);
		}

		/**
		 * An array and a list both require a single locale for an array-valued attribute.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Explains an ambiguous localized array in a record")
		@UseDataSet(DATA_SET)
		void shouldExplainAmbiguityWhenRecordArrayWasFetchedInAllLocales(@Nonnull EvitaSessionContract session) {
			final EntityClassInvalidException arrayError = assertThrows(EntityClassInvalidException.class, () -> fetch(
				session, KeywordsArrayRecord.class, FILLED_PRODUCT, attributeContentAll(), dataInLocalesAll()
			));
			final EntityClassInvalidException listError = assertThrows(EntityClassInvalidException.class, () -> fetch(
				session, KeywordsListRecord.class, FILLED_PRODUCT, attributeContentAll(), dataInLocalesAll()
			));
			assertAll(
				() -> assertInstanceOf(EvitaInvalidUsageException.class, arrayError.getCause()),
				() -> assertInstanceOf(EvitaInvalidUsageException.class, listError.getCause())
			);
		}

		/**
		 * A record reads the same translation as an interface method without an argument.
		 *
		 * @param session the session to read in
		 */
		@Test
		@DisplayName("Should fill a record with the values of the only fetched locale")
		@UseDataSet(DATA_SET)
		void shouldFillRecordWithValuesOfOnlyFetchedLocale(@Nonnull EvitaSessionContract session) {
			final AttributeRecord product = fetch(
				session, AttributeRecord.class, FILLED_PRODUCT, attributeContentAll(), dataInLocales(Locale.GERMAN)
			);

			assertEquals(Status.ACTIVE, product.status());
			assertEquals(List.of("EU", "US"), product.marketsAsList());
			assertEquals(List.of("EU", "US"), List.copyOf(product.marketsAsCollection()));
			assertEquals(Set.of("EU", "US"), product.marketsAsSet());
			assertEquals("Stuhl", product.name());
			assertEquals(Status.RETIRED, product.condition());
			assertArrayEquals(new String[]{"sitzen", "Holz"}, product.keywords());
			assertEquals(List.of("sitzen", "Holz"), product.keywordsAsList());
			assertEquals(Set.of("sitzen", "Holz"), product.keywordsAsSet());
		}
	}

	/**
	 * Asserts that the record carries nothing: null in every single value and array, an empty collection elsewhere.
	 *
	 * @param product the record to check
	 */
	private static void assertBlankRecord(@Nonnull AttributeRecord product) {
		assertNull(product.priority());
		assertNull(product.status());
		assertNull(product.markets());
		assertEquals(List.of(), product.marketsAsList());
		assertEquals(List.of(), List.copyOf(product.marketsAsCollection()));
		assertEquals(Set.of(), product.marketsAsSet());
		assertNull(product.name());
		assertNull(product.condition());
		assertNull(product.keywords());
		assertEquals(List.of(), product.keywordsAsList());
		assertEquals(Set.of(), product.keywordsAsSet());
	}

	/**
	 * Enum stored in a string attribute.
	 */
	public enum Status {

		/**
		 * The product is sold.
		 */
		ACTIVE,
		/**
		 * The product is not sold any more.
		 */
		RETIRED

	}

	/**
	 * Read contract with one method per documented return type.
	 */
	@EntityRef(Entities.PRODUCT)
	public interface AttributeContract extends Serializable {
		/** @return the integer values */
		@AttributeRef("numbers")
		@Nonnull int[] getNumbers();

		/** @return the integer values as longs */
		@AttributeRef("numbers")
		@Nonnull long[] getNumbersAsLongs();

		/** @return the integer values as shorts */
		@AttributeRef("numbers")
		@Nonnull short[] getNumbersAsShorts();

		/** @return the integer values as bytes */
		@AttributeRef("numbers")
		@Nonnull byte[] getNumbersAsBytes();

		/** @return the characters */
		@AttributeRef("letters")
		@Nonnull char[] getLetters();

		/** @return the flags */
		@AttributeRef("flags")
		@Nonnull boolean[] getFlags();

		/** @return whether the product is published */
		@AttributeRef("published")
		boolean isPublished();

		/** @return whether the product is published */
		@AttributeRef("published")
		boolean isPublishedOrThrow() throws ContextMissingException;

		/** @return the available stock */
		@AttributeRef("stock")
		@Nonnull Optional<Integer> getStock();

		/** @return the sales channels */
		@AttributeRef("channels")
		@Nonnull Optional<List<String>> getChannels();

		/** @return the weight */
		@AttributeRef(WEIGHT)
		@Nonnull OptionalLong getWeightOrThrow() throws ContextMissingException;

		/** @return the status */
		@AttributeRef(STATUS)
		@Nonnull Optional<Status> getStatusOrThrow() throws ContextMissingException;

		/**
		 * @return the markets that were fetched
		 * @throws ContextMissingException when the attribute was not fetched
		 */
		@AttributeRef(MARKETS)
		@Nonnull Optional<List<String>> getMarketsIfPresentOrThrow() throws ContextMissingException;

		/** @return the localized keywords */
		@AttributeRef(KEYWORDS)
		@Nonnull List<String> getKeywordsAsListOrThrow() throws ContextMissingException;

		/** @return the priority, if available */
		@AttributeRef(PRIORITY)
		@Nullable Integer getPriorityWithUnrelatedException() throws IllegalStateException;


		/**
		 * Reads the priority.
		 *
		 * @return the priority, or null when there is none
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Integer getPriority();

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Integer getPriorityOrThrow() throws ContextMissingException;

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or an empty optional when there is none
		 */
		@AttributeRef(PRIORITY)
		@Nonnull
		OptionalInt getPriorityIfPresent();

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(PRIORITY)
		@Nonnull
		OptionalInt getPriorityIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or null when there is none
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Long getPriorityAsLong();

		/**
		 * Reads the priority.
		 *
		 * @return the priority, or null when there is none
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Short getPriorityAsShort();

		/**
		 * Reads the weight.
		 *
		 * @return the weight, or an empty optional when there is none
		 */
		@AttributeRef(WEIGHT)
		@Nonnull
		OptionalLong getWeightIfPresent();

		/**
		 * Reads the weight.
		 *
		 * @return the weight, or an empty optional when there is none
		 */
		@AttributeRef(WEIGHT)
		@Nonnull
		OptionalInt getWeightAsIntIfPresent();

		/**
		 * Reads the status.
		 *
		 * @return the status, or null when there is none
		 */
		@AttributeRef(STATUS)
		@Nullable
		Status getStatus();

		/**
		 * Reads the status.
		 *
		 * @return the status, or an empty optional when there is none
		 */
		@AttributeRef(STATUS)
		@Nonnull
		Optional<Status> getStatusIfPresent();

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or null when there is none
		 */
		@AttributeRef(MARKETS)
		@Nullable
		String[] getMarkets();

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or an empty collection when there is none
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		Collection<String> getMarketsAsCollection();

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or an empty list when there is none
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		List<String> getMarketsAsList();

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or an empty list when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		List<String> getMarketsAsListOrThrow() throws ContextMissingException;

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or an empty set when there is none
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		Set<String> getMarketsAsSet();

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		Optional<Collection<String>> getMarketsIfPresent() throws ContextMissingException;

		/**
		 * Reads the markets.
		 *
		 * @return the markets, or an empty optional when there is none
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		Optional<String[]> getMarketsAsArrayIfPresent();

		/**
		 * Reads the name.
		 *
		 * @return the name, or null when there is none
		 */
		@AttributeRef(NAME)
		@Nullable
		String getName();

		/**
		 * Reads the name.
		 *
		 * @return the name, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(NAME)
		@Nullable
		String getNameOrThrow() throws ContextMissingException;

		/**
		 * Reads the name.
		 *
		 * @return the name, or an empty optional when there is none
		 */
		@AttributeRef(NAME)
		@Nonnull
		Optional<String> getNameIfPresent();

		/**
		 * Reads the name.
		 *
		 * @return the name, or an empty optional when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(NAME)
		@Nonnull
		Optional<String> getNameIfPresentOrThrow() throws ContextMissingException;

		/**
		 * Reads the name.
		 *
		 * @param locale the locale of the translation
		 * @return the name, or null when there is none
		 */
		@AttributeRef(NAME)
		@Nullable
		String getName(@Nonnull Locale locale);

		/**
		 * Reads the name.
		 *
		 * @param locale the locale of the translation
		 * @return the name, or null when there is none
		 * @throws ContextMissingException when the data were not fetched
		 */
		@AttributeRef(NAME)
		@Nullable
		String getNameOrThrow(@Nonnull Locale locale) throws ContextMissingException;

		/**
		 * Reads the name.
		 *
		 * @param locale the locale of the translation
		 * @return the name, or an empty optional when there is none
		 */
		@AttributeRef(NAME)
		@Nonnull
		Optional<String> getNameIfPresent(@Nonnull Locale locale);

		/**
		 * Reads the keywords.
		 *
		 * @return the keywords, or null when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nullable
		String[] getKeywords();

		/**
		 * Reads the keywords.
		 *
		 * @param locale the locale of the translation
		 * @return the keywords, or null when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nullable
		String[] getKeywords(@Nonnull Locale locale);

		/**
		 * Reads the keywords.
		 *
		 * @return the keywords, or an empty list when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nonnull
		List<String> getKeywordsAsList();

		/**
		 * Reads the keywords.
		 *
		 * @param locale the locale of the translation
		 * @return the keywords, or an empty list when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nonnull
		List<String> getKeywordsAsList(@Nonnull Locale locale);

		/**
		 * Reads the keywords.
		 *
		 * @return the keywords, or an empty set when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nonnull
		Set<String> getKeywordsAsSet();

		/**
		 * Reads the keywords.
		 *
		 * @param locale the locale of the translation
		 * @return the keywords, or an empty set when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nonnull
		Set<String> getKeywordsAsSet(@Nonnull Locale locale);

		/**
		 * @param locale requested translation
		 * @return the distinct values if this translation is available
		 */
		@AttributeRef(KEYWORDS)
		@Nonnull Optional<Set<String>> getKeywordsAsSetIfPresent(@Nonnull Locale locale);

		/**
		 * Reads the keywords.
		 *
		 * @return the keywords, or an empty optional when there is none
		 */
		@AttributeRef(KEYWORDS)
		@Nonnull
		Optional<List<String>> getKeywordsIfPresent();

		/**
		 * Reads the condition.
		 *
		 * @return the condition, or null when there is none
		 */
		@AttributeRef(CONDITION)
		@Nullable
		Status getCondition();

	}

	/**
	 * Immutable read contract filled through the constructor.
	 *
	 * @param id                  the primary key of the product
	 * @param priority            single number
	 * @param status              enum stored as a string
	 * @param markets             array attribute as an array
	 * @param marketsAsCollection array attribute as a collection
	 * @param marketsAsList       array attribute as a list
	 * @param marketsAsSet        array attribute as a set
	 * @param name                localized string
	 * @param condition           localized enum stored as a string
	 * @param keywords            localized array attribute as an array
	 * @param keywordsAsList      localized array attribute as a list
	 * @param keywordsAsSet       localized array attribute as a set
	 */
	@EntityRef(Entities.PRODUCT)
	public record AttributeRecord(
		@PrimaryKeyRef int id,
		@AttributeRef(PRIORITY) @Nullable Integer priority,
		@AttributeRef(STATUS) @Nullable Status status,
		@AttributeRef(MARKETS) @Nullable String[] markets,
		@AttributeRef(MARKETS) @Nonnull Collection<String> marketsAsCollection,
		@AttributeRef(MARKETS) @Nonnull List<String> marketsAsList,
		@AttributeRef(MARKETS) @Nonnull Set<String> marketsAsSet,
		@AttributeRef(NAME) @Nullable String name,
		@AttributeRef(CONDITION) @Nullable Status condition,
		@AttributeRef(KEYWORDS) @Nullable String[] keywords,
		@AttributeRef(KEYWORDS) @Nonnull List<String> keywordsAsList,
		@AttributeRef(KEYWORDS) @Nonnull Set<String> keywordsAsSet
	) implements Serializable {
	}
	/**
	 * Projects two attributes that have schema defaults.
	 *
	 * @param stock the stock
	 * @param channels the sales channels
	 */
	@EntityRef(Entities.PRODUCT)
	public record DefaultsRecord(
		@AttributeRef("stock") @Nullable Integer stock,
		@AttributeRef("channels") @Nonnull List<String> channels
	) implements Serializable {
	}

	/**
	 * Projects localized keywords as a list.
	 *
	 * @param keywords the keywords for the fetched locale
	 */
	@EntityRef(Entities.PRODUCT)
	public record KeywordsListRecord(
		@AttributeRef(KEYWORDS) @Nonnull List<String> keywords
	) implements Serializable {
	}

	/**
	 * Projects localized keywords as an array.
	 *
	 * @param keywords the keywords for the fetched locale
	 */
	@EntityRef(Entities.PRODUCT)
	public record KeywordsArrayRecord(
		@AttributeRef(KEYWORDS) @Nullable String[] keywords
	) implements Serializable {
	}


	/** @param markets invalid scalar target for an array */
	@EntityRef(Entities.PRODUCT)
	public record InvalidMarketsRecord(@AttributeRef(MARKETS) @Nullable String markets) implements Serializable {
	}

	/** @param name single localized name inferred from the component name */
	@EntityRef(Entities.PRODUCT)
	public record NameRecord(@Nullable String name) implements Serializable {
	}

	/** @param condition enum inferred from the component name */
	@EntityRef(Entities.PRODUCT)
	public record ConditionRecord(@Nullable Status condition) implements Serializable {
	}
}
