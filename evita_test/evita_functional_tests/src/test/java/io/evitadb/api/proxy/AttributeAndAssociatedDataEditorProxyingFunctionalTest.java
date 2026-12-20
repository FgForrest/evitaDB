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
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.AssociatedData;
import io.evitadb.api.requestResponse.data.annotation.AssociatedDataRef;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.schema.AssociatedDataSchemaEditor;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
import lombok.AccessLevel;
import lombok.Data;
import lombok.Setter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;



import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import static io.evitadb.api.query.QueryConstraints.associatedDataContent;
import static io.evitadb.api.query.QueryConstraints.attributeContent;
import static io.evitadb.api.query.QueryConstraints.dataInLocales;
import static io.evitadb.api.query.QueryConstraints.entityFetchAllContent;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies what is stored when attributes and associated data of an entity are written through a custom editor
 * contract. The same operation offered in several shapes (void, returning the editor itself, returning the removed
 * value) must leave the same entity behind, and the contract may be an interface as well as a plain class.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Entity editor proxy writing attributes and associated data")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(ATTRIBUTE)
class AttributeAndAssociatedDataEditorProxyingFunctionalTest {
	private static final String ATTRIBUTE_EDITOR_DATA_SET = "attributeEditorDataSet";
	private static final String PRODUCT = "product";
	private static final String BRAND = "brand";
	private static final String CODE = "code";
	private static final String NAME = "name";
	private static final String MARKETS = "markets";
	private static final String LOCALIZED_MARKETS = "localizedMarkets";
	private static final String NOTE = "note";
	private static final String WARRANTY = "warranty";
	private static final String PARAMETERS = "parameters";

	/**
	 * Defines the schema of the product. Every test creates its own product.
	 *
	 * @param evita the evitaDB instance
	 */
	@DataSet(value = ATTRIBUTE_EDITOR_DATA_SET, destroyAfterClass = true, readOnly = false)
	void setUp(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withLocale(Locale.ENGLISH, Locale.GERMAN)
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
					.withAttribute(NAME, String.class, whichIs -> whichIs.localized().nullable())
					.withAttribute(MARKETS, String[].class, AttributeSchemaEditor::nullable)
					.withAttribute(LOCALIZED_MARKETS, String[].class, whichIs -> whichIs.localized().nullable())
					.withAssociatedData(NOTE, String.class, AssociatedDataSchemaEditor::nullable)
					.withAssociatedData(WARRANTY, String.class, whichIs -> whichIs.localized().nullable())
					.withAssociatedData(PARAMETERS, String[].class, AssociatedDataSchemaEditor::nullable)
					.withReferenceTo(BRAND, BRAND, Cardinality.ZERO_OR_ONE)
					.updateVia(session);
			}
		);
	}

	@Nested
	@DisplayName("Attributes")
	class AttributesTest {

		/**
		 * Verifies that changing a fetched attribute keeps the editor's original data and locale coverage.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("Retains attribute, associated data, locale and reference availability after upsert")
		void shouldKeepDataAndLocaleCoverageWhenUpserting(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 403)
					.setAttribute(CODE, "before")
					.setAttribute(MARKETS, new String[]{"de"})
					.setAttribute(NAME, Locale.ENGLISH, "Name")
					.setAttribute(NAME, Locale.GERMAN, "Titel")
					.setAssociatedData(NOTE, "note")
					.setAssociatedData(WARRANTY, Locale.ENGLISH, "warranty")
					.setReference(BRAND, 1)
					.upsertVia(session);
				final ProductEditor editor = session.getEntity(
					SealedProduct.class, 403, attributeContent(CODE, NAME),
					associatedDataContent(NOTE), dataInLocales(Locale.ENGLISH)
				).orElseThrow().openForWrite();

				editor.setCode("after");
				editor.upsertVia(session);

				final EntityContract view = ((SealedEntityProxy) editor).entity();
				assertEquals("after", view.getAttribute(CODE));
				assertEquals("note", view.getAssociatedData(NOTE));
				assertEquals(Set.of(Locale.ENGLISH), view.getLocales());
				assertFalse(view.attributeAvailable(MARKETS));
				assertFalse(view.attributeAvailable(NAME, Locale.GERMAN));
				assertFalse(view.associatedDataAvailable(WARRANTY, Locale.ENGLISH));
				assertFalse(view.referencesAvailable(BRAND));
				final SealedEntity stored = session.getEntity(PRODUCT, 403, entityFetchAllContent()).orElseThrow();
				assertEquals("Titel", stored.getAttribute(NAME, Locale.GERMAN));
				assertEquals("warranty", stored.getAssociatedData(WARRANTY, Locale.ENGLISH));
			});
		}

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should store a collection as the array the schema declares")
		void shouldStoreCollectionAsDeclaredArray(Evita evita) {
			final SealedEntity product = editProduct(
				evita, 1,
				editor -> {
					editor.setMarketsWithoutResult(new LinkedHashSet<>(List.of("cz", "sk")));
					assertSame(editor, editor.setLocalizedMarkets(List.of("uk", "us"), Locale.ENGLISH));
					editor.setLocalizedMarketsWithoutResult(List.of("de", "at"), Locale.GERMAN);
				}
			);

			assertAll(
				() -> assertArrayEquals(new String[]{"cz", "sk"}, product.getAttributeArray(MARKETS)),
				() -> assertArrayEquals(
					new String[]{"uk", "us"}, product.getAttributeArray(LOCALIZED_MARKETS, Locale.ENGLISH)
				),
				() -> assertArrayEquals(
					new String[]{"de", "at"}, product.getAttributeArray(LOCALIZED_MARKETS, Locale.GERMAN)
				)
			);
		}

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should remove the attribute when null or an empty collection is set")
		void shouldRemoveAttributeWhenNullOrEmptyCollectionIsSet(Evita evita) {
			final SealedEntity setToNull = editProduct(
				evita, 11,
				editor -> {
					editor.setCode(null);
					editor.setMarkets(null);
					editor.setLocalizedMarkets(null, Locale.ENGLISH);
				}
			);
			final SealedEntity setToEmptyCollection = editProduct(
				evita, 12,
				editor -> {
					editor.setMarkets(List.of());
					editor.setLocalizedMarkets(List.of(), Locale.ENGLISH);
				}
			);

			assertAll(
				() -> assertNull(setToNull.getAttribute(CODE)),
				() -> assertNull(setToNull.getAttributeArray(MARKETS)),
				() -> assertOnlyGermanMarketsLeft(setToNull),
				() -> assertNull(setToEmptyCollection.getAttributeArray(MARKETS)),
				() -> assertOnlyGermanMarketsLeft(setToEmptyCollection)
			);
		}

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should return the removed collection, or null when there is nothing to remove")
		void shouldReturnRemovedCollectionOrNull(Evita evita) {
			final SealedEntity product = editProduct(
				evita, 21,
				editor -> {
					assertEquals(List.of("original"), editor.removeMarketsAndReturnThem());
					assertNull(editor.removeMarketsAndReturnThem());
					assertEquals(List.of("uk"), editor.removeLocalizedMarketsAndReturnThem(Locale.ENGLISH));
					assertNull(editor.removeLocalizedMarketsAndReturnThem(Locale.ENGLISH));
				}
			);

			assertAll(
				() -> assertNull(product.getAttributeArray(MARKETS)),
				() -> assertOnlyGermanMarketsLeft(product)
			);
		}

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should remove the attribute when the method returns nothing or the editor itself")
		void shouldRemoveAttributeWhenMethodReturnsNothingOrItself(Evita evita) {
			final SealedEntity returningNothing = editProduct(
				evita, 31,
				editor -> {
					editor.removeCode();
					editor.removeName(Locale.ENGLISH);
				}
			);
			final SealedEntity returningItself = editProduct(
				evita, 32,
				editor -> {
					assertSame(editor, editor.removeCodeAndReturnItself());
					assertSame(editor, editor.removeNameAndReturnItself(Locale.ENGLISH));
				}
			);

			for (SealedEntity product : List.of(returningNothing, returningItself)) {
				assertAll(
					() -> assertNull(product.getAttribute(CODE)),
					() -> assertNull(product.getAttribute(NAME, Locale.ENGLISH)),
					() -> assertEquals("Deutsch", product.getAttribute(NAME, Locale.GERMAN))
				);
			}
		}

		/**
		 * Verifies that only the English markets are gone.
		 *
		 * @param product the stored product
		 */
		private void assertOnlyGermanMarketsLeft(@Nonnull SealedEntity product) {
			assertNull(product.getAttributeArray(LOCALIZED_MARKETS, Locale.ENGLISH));
			assertArrayEquals(new String[]{"de"}, product.getAttributeArray(LOCALIZED_MARKETS, Locale.GERMAN));
		}
		/** Verifies removal of array attributes can return a set. */
		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("Returns removed localized and nonlocalized attribute values as sets")
		void shouldReturnSetsWhenRemovingArrayAttributes(Evita evita) {
			final SealedEntity stored = editProduct(
				evita, 401, editor -> {
					assertAll(
						() -> assertEquals(Set.of("original"), editor.removeMarketsAsSet()),
						() -> assertEquals(Set.of("uk"), editor.removeLocalizedMarketsAsSet(Locale.ENGLISH))
					);
				}
			);
			assertNull(stored.getAttributeArray(MARKETS));
			assertNull(stored.getAttributeArray(LOCALIZED_MARKETS, Locale.ENGLISH));
		}

	}

	@Nested
	@DisplayName("Associated data")
	class AssociatedDataTest {

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should remove the associated data when null or an empty collection is set")
		void shouldRemoveAssociatedDataWhenNullOrEmptyCollectionIsSet(Evita evita) {
			final SealedEntity setToNull = editProduct(
				evita, 41,
				editor -> {
					editor.setNote(null);
					editor.setParameters(null);
				}
			);
			final SealedEntity setToEmptyCollection = editProduct(
				evita, 42, editor -> editor.setParameters(List.of())
			);

			assertAll(
				() -> assertNull(setToNull.getAssociatedData(NOTE)),
				() -> assertNull(setToNull.getAssociatedDataArray(PARAMETERS)),
				() -> assertNull(setToEmptyCollection.getAssociatedDataArray(PARAMETERS)),
				() -> assertEquals("note", setToEmptyCollection.getAssociatedData(NOTE))
			);
		}

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should remove the associated data when the method returns nothing or the editor itself")
		void shouldRemoveAssociatedDataWhenMethodReturnsNothingOrItself(Evita evita) {
			final SealedEntity returningNothing = editProduct(
				evita, 51,
				editor -> {
					editor.removeNote();
					editor.removeWarranty(Locale.ENGLISH);
				}
			);
			final SealedEntity returningItself = editProduct(
				evita, 52,
				editor -> {
					assertSame(editor, editor.removeNoteAndReturnItself());
					assertSame(editor, editor.removeWarrantyAndReturnItself(Locale.ENGLISH));
				}
			);

			for (SealedEntity product : List.of(returningNothing, returningItself)) {
				assertAll(
					() -> assertNull(product.getAssociatedData(NOTE)),
					() -> assertNull(product.getAssociatedData(WARRANTY, Locale.ENGLISH)),
					() -> assertEquals("zwei Jahre", product.getAssociatedData(WARRANTY, Locale.GERMAN))
				);
			}
		}
	}

	@Nested
	@DisplayName("Contract declared as a class")
	class ClassContractTest {

		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("should store values passed to the setters of a plain class")
		void shouldStoreValuesPassedToSettersOfPlainClass(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					storeProduct(session, 61);
					final ProductClass product = session.getEntity(ProductClass.class, 61, entityFetchAllContent())
						.orElseThrow();
					product.setCode("changed");
					product.setMarkets(List.of("cz", "sk"));
					product.setParameters(null);
					product.setBrandId(7);
					session.upsertEntity(product);

					final SealedEntity storedProduct = fetchProduct(session, 61);
					assertAll(
						() -> assertEquals("changed", storedProduct.getAttribute(CODE)),
						() -> assertArrayEquals(new String[]{"cz", "sk"}, storedProduct.getAttributeArray(MARKETS)),
						() -> assertNull(storedProduct.getAssociatedDataArray(PARAMETERS)),
						() -> assertTrue(storedProduct.getReference(BRAND, 7).isPresent()),
						() -> assertEquals("note", storedProduct.getAssociatedData(NOTE))
					);
				}
			);
		}
		/** Verifies explicit class setters accept the locale for localized values. */
		@Test
		@UseDataSet(ATTRIBUTE_EDITOR_DATA_SET)
		@DisplayName("Stores localized class fields through setters that take a locale")
		void shouldStoreLocalizedFieldsWhenClassSettersTakeLocale(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				storeProduct(session, 402);
				final ProductClass product = session.getEntity(ProductClass.class, 402, entityFetchAllContent())
					.orElseThrow();
				product.setName("localized", Locale.ENGLISH);
				product.setWarranty("warranty", Locale.ENGLISH);
				session.upsertEntity(product);
				final SealedEntity stored = fetchProduct(session, 402);
				assertEquals("localized", stored.getAttribute(NAME, Locale.ENGLISH));
				assertEquals("warranty", stored.getAssociatedData(WARRANTY, Locale.ENGLISH));
			});
		}

	}

	/**
	 * Stores a product with a value in every attribute and associated data, edits it and returns the stored product.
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
				storeProduct(session, productId);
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
	 * Stores a product with a value in every attribute and associated data.
	 *
	 * @param session   the session to write to
	 * @param productId the primary key of the product
	 */
	private static void storeProduct(@Nonnull EvitaSessionContract session, int productId) {
		session.createNewEntity(PRODUCT, productId)
			.setAttribute(CODE, "code")
			.setAttribute(NAME, Locale.ENGLISH, "English")
			.setAttribute(NAME, Locale.GERMAN, "Deutsch")
			.setAttribute(MARKETS, new String[]{"original"})
			.setAttribute(LOCALIZED_MARKETS, Locale.ENGLISH, new String[]{"uk"})
			.setAttribute(LOCALIZED_MARKETS, Locale.GERMAN, new String[]{"de"})
			.setAssociatedData(NOTE, "note")
			.setAssociatedData(WARRANTY, Locale.ENGLISH, "two years")
			.setAssociatedData(WARRANTY, Locale.GERMAN, "zwei Jahre")
			.setAssociatedData(PARAMETERS, new String[]{"original"})
			.upsertVia(session);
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
	 * Product contract declared as a plain class whose accessors are generated from the annotated fields.
	 */
	@EntityRef(PRODUCT)
	@Data
	public static class ProductClass implements Serializable {
		@Serial private static final long serialVersionUID = 4193860274518203975L;

		@AttributeRef(CODE)
		@Nullable private String code;

		@AttributeRef(MARKETS)
		@Nullable private Collection<String> markets;

		@AssociatedDataRef(PARAMETERS)
		@Nullable private List<String> parameters;

		@ReferenceRef(BRAND)
		@Nullable private Integer brandId;
		@Attribute(name = NAME, localized = true)
		@Setter(AccessLevel.NONE)
		@Nullable private String name;

		@AssociatedData(name = WARRANTY, localized = true)
		@Setter(AccessLevel.NONE)
		@Nullable private String warranty;

		/**
		 * Sets the localized name through an entity editor.
		 *
		 * @param name the new name
		 * @param locale the locale to modify
		 */
		@AttributeRef(NAME)
		public void setName(@Nullable String name, @Nonnull Locale locale) {
		}

		/**
		 * Sets the localized warranty through an entity editor.
		 *
		 * @param warranty the new warranty
		 * @param locale the locale to modify
		 */
		@AssociatedDataRef(WARRANTY)
		public void setWarranty(@Nullable String warranty, @Nonnull Locale locale) {
		}

	}

	/**
	 * Read contract of the product.
	 */
	@EntityRef(PRODUCT)
	public interface Product extends EntityClassifier {

		/**
		 * Returns the code of the product.
		 *
		 * @return the code, or null when it is not set
		 */
		@AttributeRef(CODE)
		@Nullable
		String getCode();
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
		 * Sets the code, null removes it.
		 *
		 * @param code the new code
		 */
		void setCode(@Nullable String code);

		/**
		 * Sets the markets, null and an empty collection remove them.
		 *
		 * @param markets the new markets
		 * @return the editor itself
		 */
		@AttributeRef(MARKETS)
		@Nonnull
		ProductEditor setMarkets(@Nullable Collection<String> markets);

		/**
		 * Sets the markets and returns nothing.
		 *
		 * @param markets the new markets
		 */
		@AttributeRef(MARKETS)
		void setMarketsWithoutResult(@Nullable Set<String> markets);

		/**
		 * Sets the markets in the requested locale, null and an empty collection remove them.
		 *
		 * @param markets the new markets
		 * @param locale the locale of the value
		 * @return the editor itself
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		@Nonnull
		ProductEditor setLocalizedMarkets(@Nullable List<String> markets, @Nonnull Locale locale);

		/**
		 * Sets the markets in the requested locale and returns nothing.
		 *
		 * @param markets the new markets
		 * @param locale the locale of the value
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		void setLocalizedMarketsWithoutResult(@Nullable List<String> markets, @Nonnull Locale locale);

		/**
		 * Removes the code.
		 */
		@AttributeRef(CODE)
		@RemoveWhenExists
		void removeCode();

		/**
		 * Removes the code and returns the editor itself.
		 *
		 * @return the editor itself
		 */
		@AttributeRef(CODE)
		@RemoveWhenExists
		@Nonnull
		ProductEditor removeCodeAndReturnItself();

		/**
		 * Removes the name in the requested locale.
		 *
		 * @param locale the locale of the value
		 */
		@AttributeRef(NAME)
		@RemoveWhenExists
		void removeName(@Nonnull Locale locale);

		/**
		 * Removes the name in the requested locale and returns the editor itself.
		 *
		 * @param locale the locale of the value
		 * @return the editor itself
		 */
		@AttributeRef(NAME)
		@RemoveWhenExists
		@Nonnull
		ProductEditor removeNameAndReturnItself(@Nonnull Locale locale);

		/**
		 * Removes the markets and returns them.
		 *
		 * @return the removed value, or null when there was none
		 */
		@AttributeRef(MARKETS)
		@RemoveWhenExists
		@Nullable
		Collection<String> removeMarketsAndReturnThem();

		/**
		 * Removes the markets in the requested locale and returns them.
		 *
		 * @param locale the locale of the value
		 * @return the removed value, or null when there was none
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		@RemoveWhenExists
		@Nullable
		List<String> removeLocalizedMarketsAndReturnThem(@Nonnull Locale locale);

		/**
		 * Sets the note, null removes it.
		 *
		 * @param note the new note
		 */
		@AssociatedDataRef(NOTE)
		void setNote(@Nullable String note);

		/**
		 * Sets the parameters, null and an empty collection remove them.
		 *
		 * @param parameters the parameters to store
		 */
		@AssociatedDataRef(PARAMETERS)
		void setParameters(@Nullable Collection<String> parameters);

		/**
		 * Removes the note.
		 */
		@AssociatedDataRef(NOTE)
		@RemoveWhenExists
		void removeNote();

		/**
		 * Removes the note and returns the editor itself.
		 *
		 * @return the editor itself
		 */
		@AssociatedDataRef(NOTE)
		@RemoveWhenExists
		@Nonnull
		ProductEditor removeNoteAndReturnItself();

		/**
		 * Removes the warranty in the requested locale.
		 *
		 * @param locale the locale of the value
		 */
		@AssociatedDataRef(WARRANTY)
		@RemoveWhenExists
		void removeWarranty(@Nonnull Locale locale);

		/**
		 * Removes the warranty in the requested locale and returns the editor itself.
		 *
		 * @param locale the locale of the value
		 * @return the editor itself
		 */
		@AssociatedDataRef(WARRANTY)
		@RemoveWhenExists
		@Nonnull
		ProductEditor removeWarrantyAndReturnItself(@Nonnull Locale locale);
		/**
		 * Removes the markets attribute.
		 *
		 * @return the removed values, or null if absent
		 */
		@AttributeRef(MARKETS)
		@RemoveWhenExists
		@Nullable
		Set<String> removeMarketsAsSet();

		/**
		 * Removes the localized markets attribute.
		 *
		 * @param locale the locale to remove
		 * @return the removed values, or null if absent
		 */
		@AttributeRef(LOCALIZED_MARKETS)
		@RemoveWhenExists
		@Nullable
		Set<String> removeLocalizedMarketsAsSet(@Nonnull Locale locale);

	}
}
