/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

import io.evitadb.api.AbstractEntityProxyingFunctionalTest;
import io.evitadb.api.EvitaContract;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.AmbiguousPriceException;
import io.evitadb.api.exception.MandatoryAttributesNotProvidedException;
import io.evitadb.api.exception.InvalidMutationException;
import io.evitadb.api.exception.ReferenceCardinalityViolatedException;
import io.evitadb.api.proxy.mock.*;
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.PriceContract;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKey;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.mutation.EntityMutation;
import io.evitadb.api.requestResponse.data.mutation.LocalMutation;
import io.evitadb.api.requestResponse.data.mutation.associatedData.RemoveAssociatedDataMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.RemoveAttributeMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.data.structure.EntityReferenceWithParent;
import io.evitadb.api.requestResponse.data.structure.Price;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.Entities;
import io.evitadb.test.EvitaTestSupport;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.DataCarrier;
import io.evitadb.test.extension.EvitaParameterResolver;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Functions;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.generator.DataGenerator.*;
import static org.junit.jupiter.api.Assertions.*;
import static io.evitadb.test.TestTags.ATTRIBUTE;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;

/**
 * This test verifies the ability to proxy an entity into an arbitrary interface.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
@DisplayName("Evita entity editor interface proxying functionality")
@ExtendWith(EvitaParameterResolver.class)
@TestMethodOrder(OrderAnnotation.class)
@Slf4j
@Tag(CONTRACT)
@Tag(PROXY)
public class EntityEditorProxyingFunctionalTest extends AbstractEntityProxyingFunctionalTest
	implements EvitaTestSupport {
	protected static final String HUNDRED_PRODUCTS = "HundredProxyProducts_EntityEditorProxyingFunctionalTest";
	private final static DateTimeRange VALIDITY = DateTimeRange.between(
		OffsetDateTime.now().minusDays(1), OffsetDateTime.now().plusDays(1));
	public static final String CATEGORY_SIMILAR = "similar";
	public static final String CATEGORY_DIFFERENT = "different";

	private static void assertCategory(
		SealedEntity category, String code, String name, long priority, DateTimeRange validity, int parentId) {
		assertCategory(category, code, name, priority, validity);
		assertEquals(parentId, category.getParentEntity().orElseThrow().getPrimaryKey());
	}

	private static void assertCategory(
		SealedEntity category, String code, String name, long priority, DateTimeRange validity) {
		assertEquals(code, category.getAttribute(ATTRIBUTE_CODE));
		assertEquals(name, category.getAttribute(ATTRIBUTE_NAME, CZECH_LOCALE));
		assertEquals(priority, category.getAttribute(ATTRIBUTE_PRIORITY, Long.class));
		if (validity == null) {
			assertNull(category.getAttribute(ATTRIBUTE_VALIDITY));
		} else {
			assertEquals(validity, category.getAttribute(ATTRIBUTE_VALIDITY));
		}
	}

	private static void assertProduct(
		SealedEntity product,
		String code, String name,
		TestEnum theEnum,
		BigDecimal quantity,
		boolean optionallyAvailable,
		Long priority,
		String[] markets,
		DateTimeRange validity,
		int parameterId,
		int categoryId1,
		int categoryId2
	) {
		assertEquals(code, product.getAttribute(ATTRIBUTE_CODE));
		assertEquals(name, product.getAttribute(ATTRIBUTE_NAME, CZECH_LOCALE));
		assertEquals(theEnum, TestEnum.valueOf(product.getAttribute(ATTRIBUTE_ENUM)));
		assertEquals(quantity, product.getAttribute(ATTRIBUTE_QUANTITY));
		assertEquals(priority, product.getAttribute(ATTRIBUTE_PRIORITY));
		assertTrue(product.getAttribute(ATTRIBUTE_ALIAS, Boolean.class));
		if (optionallyAvailable) {
			assertTrue(product.getAttribute(ATTRIBUTE_OPTIONAL_AVAILABILITY, Boolean.class));
		} else {
			assertFalse(product.getAttribute(ATTRIBUTE_OPTIONAL_AVAILABILITY, Boolean.class));
		}
		assertArrayEquals(markets, product.getAttribute(ATTRIBUTE_MARKETS));

		assertFalse(
			new Price(
				1, new Price.PriceKey(1, "reference", CURRENCY_CZK), null, BigDecimal.ONE, new BigDecimal("1.1"),
				BigDecimal.TEN, null, true
			)
				.differsFrom(
					product.getPrice(1, "reference", CURRENCY_CZK).orElseThrow()
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(2, "vip", CURRENCY_CZK), null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				null, true
			)
				.differsFrom(
					product.getPrice(2, "vip", CURRENCY_CZK).orElseThrow()
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(3, "vip", CURRENCY_CZK), 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				validity, true
			)
				.differsFrom(
					product.getPrice(3, "vip", CURRENCY_CZK).orElseThrow()
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(4, "vip", CURRENCY_USD), 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null,
				true
			)
				.differsFrom(
					product.getPrice(4, "vip", CURRENCY_USD).orElseThrow()
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(5, "basic", CURRENCY_CZK), 9, BigDecimal.ONE, new BigDecimal("1.1"),
				BigDecimal.TEN, null, true
			)
				.differsFrom(
					product.getPrice(5, "basic", CURRENCY_CZK).orElseThrow()
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(6, "basic", CURRENCY_CZK), null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				null, true
			)
				.differsFrom(
					product.getPrice(6, "basic", CURRENCY_CZK).orElseThrow()
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(7, "basic", CURRENCY_CZK), 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				validity, true
			)
				.differsFrom(
					product.getPrice(7, "basic", CURRENCY_CZK).orElseThrow()
				)
		);

		final ReferenceContract parameter = product.getReference(Entities.PARAMETER, parameterId).orElseThrow();
		assertNotNull(parameter);
		assertEquals(10L, parameter.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class));

		final ReferenceContract category1 = product.getReference(Entities.CATEGORY, categoryId1).orElseThrow();
		assertEquals(1L, category1.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class));
		assertTrue(category1.getAttribute(ATTRIBUTE_CATEGORY_SHADOW, boolean.class));
		assertEquals("Kategorie 1", category1.getAttribute(ATTRIBUTE_CATEGORY_LABEL, CZECH_LOCALE, String.class));

		final ReferenceContract category2 = product.getReference(Entities.CATEGORY, categoryId2).orElseThrow();
		assertEquals(2L, category2.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class));
		assertFalse(category2.getAttribute(ATTRIBUTE_CATEGORY_SHADOW, boolean.class));
		assertEquals("Kategorie 2", category2.getAttribute(ATTRIBUTE_CATEGORY_LABEL, CZECH_LOCALE, String.class));

		final Collection<ReferenceContract> storeReferences = product.getReferences(Entities.STORE);
		assertEquals(3, storeReferences.size());
		assertArrayEquals(
			new int[]{1, 2, 3}, storeReferences.stream()
				.mapToInt(ReferenceContract::getReferencedPrimaryKey)
				.sorted()
				.toArray()
		);
	}

	private static void assertUnknownEntity(SealedEntity unknownEntity, String code, String name, long priority) {
		assertEquals(code, unknownEntity.getAttribute(ATTRIBUTE_CODE));
		assertEquals(name, unknownEntity.getAttribute(ATTRIBUTE_NAME, CZECH_LOCALE));
		assertEquals(priority, unknownEntity.getAttribute(ATTRIBUTE_PRIORITY, Long.class));
	}

	private static void assertModifiedInstance(
		ProductInterface modifiedInstance,
		int parameterId, int categoryId1, int categoryId2,
		DateTimeRange validity, String entityCode, String entityName
	) {
		assertEquals(entityCode, modifiedInstance.getCode());
		assertEquals(entityName, modifiedInstance.getName(CZECH_LOCALE));
		assertEquals(TestEnum.ONE, modifiedInstance.getEnum());
		assertEquals(BigDecimal.TEN, modifiedInstance.getQuantity());
		assertTrue(modifiedInstance.isOptionallyAvailable());
		assertArrayEquals(new String[]{"market-1", "market-2"}, modifiedInstance.getMarketsAttribute());
		assertArrayEquals(new String[]{"market-3", "market-4"}, modifiedInstance.getMarkets());

		final ProductParameterInterface parameter = modifiedInstance.getParameterById(parameterId);
		assertNotNull(parameter);
		assertEquals(parameterId, parameter.getPrimaryKey());
		assertEquals(10L, parameter.getPriority());

		final ProductCategoryInterface category1 = modifiedInstance.getCategoryById(categoryId1);
		assertNotNull(category1);
		assertEquals(categoryId1, category1.getPrimaryKey());
		assertEquals(1L, category1.getOrderInCategory());
		assertEquals("Kategorie 1", category1.getLabel(CZECH_LOCALE));
		assertTrue(category1.isShadow());

		final ProductCategoryInterface category2 = modifiedInstance.getCategoryById(categoryId2);
		assertNotNull(category2);
		assertEquals(categoryId2, category2.getPrimaryKey());
		assertEquals(2L, category2.getOrderInCategory());
		assertEquals("Kategorie 2", category2.getLabel(CZECH_LOCALE));
		assertFalse(category2.isShadow());

		assertArrayEquals(new int[]{1, 2, 3}, modifiedInstance.getStores());

		assertFalse(
			new Price(
				1, new Price.PriceKey(1, "reference", CURRENCY_CZK), null, BigDecimal.ONE, new BigDecimal("1.1"),
				BigDecimal.TEN, null, true
			)
				.differsFrom(
					modifiedInstance.getPrice("reference", CURRENCY_CZK, 1)
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(2, "vip", CURRENCY_CZK), null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				null, true
			)
				.differsFrom(
					modifiedInstance.getPrice("vip", CURRENCY_CZK, 2)
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(3, "vip", CURRENCY_CZK), 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				validity, true
			)
				.differsFrom(
					modifiedInstance.getPrice("vip", CURRENCY_CZK, 3)
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(4, "vip", CURRENCY_USD), 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null,
				true
			)
				.differsFrom(
					modifiedInstance.getPrice("vip", CURRENCY_USD, 4)
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(5, "basic", CURRENCY_CZK), 9, BigDecimal.ONE, new BigDecimal("1.1"),
				BigDecimal.TEN, null, true
			)
				.differsFrom(
					modifiedInstance.getPrice("basic", CURRENCY_CZK, 5)
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(6, "basic", CURRENCY_CZK), null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				null, true
			)
				.differsFrom(
					modifiedInstance.getPrice("basic", CURRENCY_CZK, 6)
				)
		);

		assertFalse(
			new Price(
				1, new Price.PriceKey(7, "basic", CURRENCY_CZK), 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE,
				validity, true
			)
				.differsFrom(
					modifiedInstance.getPrice("basic", CURRENCY_CZK, 7)
				)
		);
	}

	private static int createParameterEntityIfMissing(EvitaContract evita) {
		return createParameterEntityIfMissing(evita, 1);
	}

	private static int createParameterEntityIfMissing(EvitaContract evita, int number) {
		return evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final Optional<EntityReferenceContract> parameterReference = evitaSession.queryOneEntityReference(
					query(
						collection(Entities.PARAMETER),
						filterBy(
							attributeEquals(ATTRIBUTE_CODE, "parameter-" + number)
						)
					)
				);
				return parameterReference
					.orElseGet(
						() -> evitaSession.createNewEntity(Entities.PARAMETER)
							.setAttribute(ATTRIBUTE_NAME, Locale.ENGLISH, "Parametr " + number)
							.setAttribute(ATTRIBUTE_CODE, "parameter-" + number)
							.setAttribute(ATTRIBUTE_PRIORITY, 178L)
							.upsertVia(evitaSession)
					)
					.getPrimaryKey();
			}
		);
	}

	private static int createParameterGroupEntityIfMissing(EvitaContract evita) {
		return createParameterEntityGroupIfMissing(evita, 1);
	}

	private static int createParameterEntityGroupIfMissing(EvitaContract evita, int number) {
		return evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final Optional<EntityReferenceContract> parameterReference = evitaSession.queryOneEntityReference(
					query(
						collection(Entities.PARAMETER_GROUP),
						filterBy(
							attributeEquals(ATTRIBUTE_CODE, "parameterGroup-" + number)
						)
					)
				);
				return parameterReference
					.orElseGet(
						() -> evitaSession.createNewEntity(Entities.PARAMETER_GROUP)
							.setAttribute(ATTRIBUTE_NAME, Locale.ENGLISH, "Parameter Group " + number)
							.setAttribute(ATTRIBUTE_CODE, "parameterGroup-" + number)
							.upsertVia(evitaSession)
					)
					.getPrimaryKey();
			}
		);
	}

	private static int createBrandEntityIfMissing(EvitaContract evita) {
		return evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final Optional<EntityReferenceContract> parameterReference = evitaSession.queryOneEntityReference(
					query(
						collection(Entities.BRAND),
						filterBy(
							attributeEquals(ATTRIBUTE_CODE, "brand-1")
						)
					)
				);
				return parameterReference
					.orElseGet(
						() -> evitaSession.createNewEntity(Entities.BRAND)
							.setAttribute(ATTRIBUTE_NAME, Locale.ENGLISH, "Brand 1")
							.setAttribute(ATTRIBUTE_CODE, "brand-1")
							.setReference(Entities.STORE, 1)
							.upsertVia(evitaSession)
					)
					.getPrimaryKey();
			}
		);
	}

	private static int createCategoryEntityIfMissing(EvitaContract evita, int number) {
		return evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final Optional<EntityReferenceContract> categoryReference = evitaSession.queryOneEntityReference(
					query(
						collection(Entities.CATEGORY),
						filterBy(
							attributeEquals(ATTRIBUTE_CODE, "category-" + number)
						)
					)
				);
				return categoryReference
					.orElseGet(
						() -> evitaSession.createNewEntity(Entities.CATEGORY, 2000 + number)
							.setAttribute(ATTRIBUTE_NAME, Locale.ENGLISH, "Category " + number)
							.setAttribute(ATTRIBUTE_CODE, "category-" + number)
							.setAttribute(ATTRIBUTE_PRIORITY, 178L)
							.setAssociatedData(ASSOCIATED_DATA_LABELS, new Labels())
							.setAssociatedData(ASSOCIATED_DATA_REFERENCED_FILES, new ReferencedFileSet())
							.upsertVia(evitaSession)
					)
					.getPrimaryKey();
			}
		);
	}

	private static Optional<EntityReferenceContract> getProductByCode(EvitaContract evita, String code) {
		return evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.queryOneEntityReference(
					query(collection(Entities.PRODUCT), filterBy(attributeEquals("code", code)))
				);
			}
		);
	}

	private static Optional<EntityReferenceContract> getCategoryByCode(EvitaContract evita, String code) {
		return evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.queryOneEntityReference(
					query(collection(Entities.CATEGORY), filterBy(attributeEquals("code", code)))
				);
			}
		);
	}

	private static Optional<EntityReferenceContract> getParameterGroupByCode(EvitaContract evita, String code) {
		return evita.queryCatalog(
			TEST_CATALOG,
			session -> {
				return session.queryOneEntityReference(
					query(collection(Entities.PARAMETER_GROUP), filterBy(attributeEquals("code", code)))
				);
			}
		);
	}

	/**
	 * Sets a basic price valid at every moment in the price list and currency of price 6 of the new product, which has
	 * no validity either, and verifies that the setter accepts the collision, that producing the mutation refuses it,
	 * and that the price can be removed again.
	 *
	 * @param newProduct the editor of the new product holding price 6 in the basic price list in CZK
	 */
	private static void assertCollidingPriceRefusedWithMutationOnly(@Nonnull ProductInterfaceEditor newProduct) {
		newProduct.setBasicPrice(
			new Price(
				8, "basic", CURRENCY_CZK, null,
				BigDecimal.ONE, BigDecimal.TEN, new BigDecimal("1.1"), null, true
			)
		);
		assertThrows(
			AmbiguousPriceException.class,
			newProduct::toMutation,
			"Should refuse to build a mutation with two ambiguous prices."
		);
		assertTrue(newProduct.removePriceByIdAndReturnTrueIfRemoved(8, "basic", CURRENCY_CZK));
	}

	private static void shouldAddDuplicatedReferenceWhenMissingInternal(
		@Nonnull EvitaSessionContract evitaSession,
		int mainProductIndex,
		@Nonnull List<SealedEntity> originalProducts,
		@Nonnull BiFunction<ProductInterfaceEditor, Consumer<RelatedProductInterfaceEditor>, ProductInterfaceEditor> updater
	) {
		final SealedEntity mainProduct = originalProducts.get(mainProductIndex);
		final SealedEntity relatedProduct = originalProducts.get(1);

		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final AtomicReference<RelatedProductInterfaceEditor> relatedProductRef = new AtomicReference<>();
		final String relationType = CATEGORY_SIMILAR;
		final ProductInterfaceEditor returnedEditor = updater.apply(
			editor,
			relEd -> {
				relatedProductRef.set(relEd);
				relEd.setLabel(CZECH_LOCALE, "Doporučený");
				relEd.setLabel(Locale.ENGLISH, "Recommended");
			}
		);
		assertSame(editor, returnedEditor);

		final RelatedProductInterfaceEditor relId = relatedProductRef.get();
		final RelatedProductInterface createdRelatedProductViaGet = editor.getRelatedProduct(relationType, relId.getPrimaryKey());
		assertEquals(relId, createdRelatedProductViaGet);

		// Persist and verify via sealed entity reference
		editor.upsertVia(evitaSession);

		final SealedEntity reloaded = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final List<ReferenceContract> referenceList = reloaded.getReferences(
			Entities.PRODUCT,
			relatedProduct.getPrimaryKey()
		);
		assertEquals(1, referenceList.size());
		final ReferenceContract ref = referenceList.getFirst();
		assertEquals(relationType, ref.getAttribute(ATTRIBUTE_RELATION_TYPE, String.class));
		assertEquals(
			"Recommended",
			ref.getAttribute(ATTRIBUTE_PRODUCT_LABEL, Locale.ENGLISH, String.class)
		);
		assertEquals(
			"Doporučený",
			ref.getAttribute(ATTRIBUTE_PRODUCT_LABEL, CZECH_LOCALE, String.class)
		);
	}

	private static void shouldUpdateDuplicatedReferenceWhenFilterMatchesInternal(
		@Nonnull EvitaSessionContract evitaSession,
		@Nonnull List<SealedEntity> originalProducts,
		int mainEntityId,
		@Nonnull Consumer<ProductInterfaceEditor> consumer
	) {
		final SealedEntity mainProduct = originalProducts.get(mainEntityId);
		final SealedEntity rel1 = originalProducts.get(10);
		final SealedEntity rel2 = originalProducts.get(11);

		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		assertFalse(editor.getAllRelatedProducts().isEmpty());
		editor.removeAllRelatedProducts();
		assertTrue(editor.getAllRelatedProducts().isEmpty());

		// Create multiple different relations
		editor.addOrUpdateRelatedProduct(
			rel1.getPrimaryKey(),
			CATEGORY_SIMILAR, rp -> {
				rp.setLabel(Locale.ENGLISH, "Nice product");
				rp.setLabel(CZECH_LOCALE, "Krásný produkt");
			}
		);
		for (int i = 0; i < 10; i++) {
			final int no = i + 1;
			editor.addOrUpdateRelatedProduct(
				rel2.getPrimaryKey(),
				Functions.alwaysFalse(),
				rp -> {
					rp.setRelationType("upsell_" + no);
					rp.setLabel(Locale.ENGLISH, "Expensive product " + no);
					rp.setLabel(CZECH_LOCALE, "Drahý produkt " + no);
				}
			);
		}

		assertEquals(11, editor.getAllRelatedProducts().size());
		editor.upsertVia(evitaSession);

		// Reload and update only those with relationType == "similar"
		final ProductInterfaceEditor editor2 = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		consumer.accept(editor2);
		editor2.upsertVia(evitaSession);

		final SealedEntity after = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final Collection<ReferenceContract> relatedProductReferences = after.getReferences(Entities.PRODUCT);
		final long referencesWithChangedLabels = relatedProductReferences
			.stream()
			.filter(rp -> rp.getAttribute(ATTRIBUTE_RELATION_TYPE, String.class).startsWith("upsell"))
			.filter(rp -> "Changed".equals(
				rp.getAttribute(ATTRIBUTE_PRODUCT_LABEL, Locale.ENGLISH, String.class)))
			.count();

		assertEquals(11, relatedProductReferences.size());
		assertEquals(2, referencesWithChangedLabels);
	}

	private static void shouldRemoveRelatedProductInternal(
		@Nonnull EvitaSessionContract evitaSession,
		@Nonnull List<SealedEntity> originalProducts,
		int mainProductId,
		int relatedProductId,
		@Nonnull Consumer<ProductInterfaceEditor> removalLambda
	) {
		final SealedEntity mainProduct = originalProducts.get(mainProductId);
		final SealedEntity related = originalProducts.get(relatedProductId);

		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final int referenceCountBeforeAdding = editor.entityBuilder().getReferences().size();

		editor.addOrUpdateRelatedProduct(
			related.getPrimaryKey(),
			"accessory",
			rp -> {
				rp.setLabel(Locale.ENGLISH, "Accessory 1");
				rp.setLabel(CZECH_LOCALE, "Doplněk 1");
			}
		);
		editor.addOrUpdateRelatedProduct(
			related.getPrimaryKey(),
			CATEGORY_SIMILAR,
			rp -> {
				rp.setLabel(Locale.ENGLISH, "Similar 1");
				rp.setLabel(CZECH_LOCALE, "Podobný 1");
			}
		);

		final int referenceCountAfterAdding = editor.entityBuilder().getReferences().size();
		assertEquals(referenceCountBeforeAdding + 2, referenceCountAfterAdding);

		editor.upsertVia(evitaSession);

		final ProductInterfaceEditor editor2 = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		removalLambda.accept(editor2);

		final int referenceCountAfterRemoving = editor2.entityBuilder().getReferences().size();
		assertEquals(referenceCountAfterAdding - 1, referenceCountAfterRemoving);

		// the surviving ref for the targeted related entity must be the CATEGORY_SIMILAR one
		// (callers always remove the "accessory"-typed one)
		final List<ReferenceContract> survivingForRelated = editor2.entityBuilder()
			.getReferences(Entities.PRODUCT, related.getPrimaryKey());
		assertEquals(1, survivingForRelated.size(),
			"Exactly one reference must remain for the targeted related entity after the removal");
		assertEquals(CATEGORY_SIMILAR,
			survivingForRelated.getFirst().getAttribute(ATTRIBUTE_RELATION_TYPE, String.class),
			"The 'accessory' reference must have been removed and the CATEGORY_SIMILAR one must survive");

		editor2.upsertVia(evitaSession);

		final SealedEntity after = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		assertEquals(referenceCountAfterRemoving, after.getReferences().size());

		final List<ReferenceContract> survivingPersistedForRelated = after.getReferences(
			Entities.PRODUCT, related.getPrimaryKey());
		assertEquals(1, survivingPersistedForRelated.size());
		assertEquals(CATEGORY_SIMILAR,
			survivingPersistedForRelated.getFirst().getAttribute(ATTRIBUTE_RELATION_TYPE, String.class));
	}

	/**
	 * Prepares an example product for the removal of related products by loading the product,
	 * clearing existing relationships, and adding new relationships with specific labels
	 * based on predefined relation types.
	 *
	 * @param evitaSession     The session used to perform operations on product entities.
	 * @param originalProducts A list of sealed product entities from which relationships will be derived.
	 * @return The reloaded product entity editor after applying changes, retrieved for verification.
	 */
	@Nonnull
	private static ProductInterfaceEditor prepareExampleProductForRelatedProductsRemoval(
		@Nonnull EvitaSessionContract evitaSession,
		@Nonnull List<SealedEntity> originalProducts
	) {
		final SealedEntity mainProduct = originalProducts.get(3);

		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		editor.removeAllRelatedProducts();
		for (int i = 0; i < 6; i++) {
			final boolean odd = i % 2 == 0;
			final String relationType = odd ? CATEGORY_SIMILAR : CATEGORY_DIFFERENT;
			editor.addOrUpdateRelatedProduct(
				originalProducts.get(i / 2).getPrimaryKey(),
				relationType,
				ref -> {
					ref.setLabel(CZECH_LOCALE, "Doporučený");
					ref.setLabel(Locale.ENGLISH, "Recommended");
				}
			);
		}

		// Persist and verify via sealed entity reference
		editor.upsertVia(evitaSession);

		return evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
	}

	@Nonnull
	@DataSet(value = HUNDRED_PRODUCTS, destroyAfterClass = true, readOnly = false)
	@Override
	protected DataCarrier setUp(@Nonnull Evita evita) {
		return super.setUp(evita);
	}

	@DisplayName("Should create new entity of custom type")
	@Order(1)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewEntityOfCustomType(EvitaContract evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final DateTimeRange validity = DateTimeRange.between(
					OffsetDateTime.now().minusDays(1), OffsetDateTime.now().plusDays(1));
				final CategoryInterfaceEditor newCategory = evitaSession.createNewEntity(
						CategoryInterfaceEditor.class, 1000)
					.setCode("root-category")
					.setName(CZECH_LOCALE, "Kořenová kategorie")
					.setPriority(78L)
					.setValidity(validity);

				newCategory.setLabels(new Labels());
				newCategory.setReferencedFiles(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newCategory.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(6, mutation.get().getLocalMutations().size());

				final CategoryInterface modifiedInstance = newCategory.toInstance();
				assertEquals("root-category", modifiedInstance.getCode());
				assertEquals("Kořenová kategorie", modifiedInstance.getName(CZECH_LOCALE));
				assertEquals(78L, modifiedInstance.getPriority());
				assertEquals(validity, modifiedInstance.getValidity());

				newCategory.upsertVia(evitaSession);

				assertEquals(1000, newCategory.getId());
				assertCategory(
					evitaSession.getEntity(Entities.CATEGORY, newCategory.getId(), entityFetchAllContent())
						.orElseThrow(),
					"root-category", "Kořenová kategorie", 78L, validity
				);
			}
		);
	}

	@DisplayName("Should create new entity of custom type with parent")
	@Order(2)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewEntityOfCustomTypeWithSettingParentId(EvitaContract evita) {
		evita.queryCatalog(
			TEST_CATALOG,
			evitaSession -> {
				if (evitaSession.getEntity(Entities.CATEGORY, 1000).isEmpty()) {
					shouldCreateNewEntityOfCustomType(evita);
				}
			}
		);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor newCategory = evitaSession.createNewEntity(
						CategoryInterfaceEditor.class, 1001)
					.setCode("child-category-1")
					.setName(CZECH_LOCALE, "Dětská kategorie")
					.setPriority(90L)
					.setParentId(1000);

				newCategory.setLabels(new Labels());
				newCategory.setReferencedFiles(new ReferencedFileSet());
				evitaSession.upsertEntity(newCategory);

				assertEquals(1001, newCategory.getId());
				final SealedEntity fetchedChildCategory = evitaSession.getEntity(
					Entities.CATEGORY, newCategory.getId(), entityFetchAllContent()
				).orElseThrow();
				assertCategory(
					fetchedChildCategory,
					"child-category-1", "Dětská kategorie", 90L, null
				);
				assertEquals(1000, fetchedChildCategory.getParentEntity().orElseThrow().getPrimaryKey());
			}
		);
	}

	@DisplayName("Should create new entity of custom type with parent as entity reference")
	@Order(3)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewEntityOfCustomTypeWithSettingParentAsEntityReference(EvitaContract evita) {
		evita.queryCatalog(
			TEST_CATALOG,
			evitaSession -> {
				if (evitaSession.getEntity(Entities.CATEGORY, 1000).isEmpty()) {
					shouldCreateNewEntityOfCustomType(evita);
				}
			}
		);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReference parentEntityReference = new EntityReference(Entities.CATEGORY, 1000);
				final CategoryInterfaceEditor newCategory = evitaSession.createNewEntity(
						CategoryInterfaceEditor.class, 1002)
					.setCode("child-category-2")
					.setName(CZECH_LOCALE, "Dětská kategorie")
					.setPriority(90L)
					.setParentEntityReference(parentEntityReference);

				newCategory.setLabels(new Labels());
				newCategory.setReferencedFiles(new ReferencedFileSet());
				evitaSession.upsertEntity(newCategory);

				assertSame(parentEntityReference, newCategory.getParentEntityReference());
				assertEquals(1002, newCategory.getId());
				final SealedEntity fetchedChildCategory = evitaSession.getEntity(
					Entities.CATEGORY, newCategory.getId(), entityFetchAllContent()
				).orElseThrow();
				assertCategory(
					fetchedChildCategory,
					"child-category-2", "Dětská kategorie", 90L, null
				);
				assertEquals(1000, fetchedChildCategory.getParentEntity().orElseThrow().getPrimaryKey());
			}
		);
	}

	@DisplayName("Should create new entity of custom type with parent as entity classifier")
	@Order(4)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewEntityOfCustomTypeWithSettingParentAsEntityClassifier(EvitaContract evita) {
		evita.queryCatalog(
			TEST_CATALOG,
			evitaSession -> {
				if (evitaSession.getEntity(Entities.CATEGORY, 1000).isEmpty()) {
					shouldCreateNewEntityOfCustomType(evita);
				}
			}
		);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceWithParent parentEntityReference = new EntityReferenceWithParent(
					Entities.CATEGORY, 1000, null);
				final CategoryInterfaceEditor newCategory = evitaSession.createNewEntity(
						CategoryInterfaceEditor.class, 1003)
					.setCode("child-category-3")
					.setName(CZECH_LOCALE, "Dětská kategorie")
					.setPriority(90L)
					.setParentEntityClassifier(
						parentEntityReference);

				newCategory.setLabels(new Labels());
				newCategory.setReferencedFiles(new ReferencedFileSet());
				evitaSession.upsertEntity(newCategory);

				assertSame(parentEntityReference, newCategory.getParentEntityClassifier());
				assertEquals(1000, newCategory.getParentEntityReference().getPrimaryKey());
				assertEquals(1003, newCategory.getId());
				final SealedEntity fetchedChildCategory = evitaSession.getEntity(
					Entities.CATEGORY, newCategory.getId(), entityFetchAllContent()
				).orElseThrow();
				assertCategory(
					fetchedChildCategory,
					"child-category-3", "Dětská kategorie", 90L, null
				);
				assertEquals(1000, fetchedChildCategory.getParentEntity().orElseThrow().getPrimaryKey());
			}
		);
	}

	@DisplayName("Should create new entity of custom type with parent as full category entity")
	@Order(5)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewEntityOfCustomTypeWithSettingParentAsFullCategoryEntity(EvitaContract evita) {
		evita.queryCatalog(
			TEST_CATALOG,
			evitaSession -> {
				if (evitaSession.getEntity(Entities.CATEGORY, 1000).isEmpty()) {
					shouldCreateNewEntityOfCustomType(evita);
				}
			}
		);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor parentEntity = evitaSession.getEntity(CategoryInterfaceEditor.class, 1000)
					.orElseThrow();
				final CategoryInterfaceEditor newCategory = evitaSession.createNewEntity(
						CategoryInterfaceEditor.class, 1004)
					.setCode("child-category-4")
					.setName(CZECH_LOCALE, "Dětská kategorie")
					.setPriority(90L)
					.setParentEntity(
						parentEntity
					);

				newCategory.setLabels(new Labels());
				newCategory.setReferencedFiles(new ReferencedFileSet());
				evitaSession.upsertEntity(newCategory);

				assertSame(parentEntity, newCategory.getParentEntity());
				assertEquals(1000, newCategory.getParentEntityReference().getPrimaryKey());
				assertEquals(1000, newCategory.getParentEntityClassifier().getPrimaryKey());
				assertEquals(1004, newCategory.getId());
				final SealedEntity fetchedChildCategory = evitaSession.getEntity(
					Entities.CATEGORY, newCategory.getId(), entityFetchAllContent()
				).orElseThrow();
				assertCategory(
					fetchedChildCategory,
					"child-category-4", "Dětská kategorie", 90L, null
				);
				assertEquals(1000, fetchedChildCategory.getParentEntity().orElseThrow().getPrimaryKey());
			}
		);
	}

	@DisplayName("Should create entire category tree")
	@Order(6)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateEntireCategoryTreeOnTheFlyUsingLambdaConsumer(EvitaContract evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor newCategory = evitaSession.createNewEntity(
						CategoryInterfaceEditor.class, 1005)
					.setCode("child-category-5")
					.setName(CZECH_LOCALE, "Dětská kategorie")
					.setPriority(90L)
					.withParent(
						1100,
						whichIs -> {
							whichIs.setCode("root-category-1")
								.setName(
									CZECH_LOCALE,
									"Kořenová kategorie"
								)
								.setPriority(78L);
							whichIs.setLabels(new Labels());
							whichIs.setReferencedFiles(
								new ReferencedFileSet());
						}
					);

				newCategory.setLabels(new Labels());
				newCategory.setReferencedFiles(new ReferencedFileSet());
				final List<EntityReferenceContract> createdEntityReferences = evitaSession.upsertEntityDeeply(newCategory);

				assertEquals(2, createdEntityReferences.size());
				assertEquals(new EntityReference(Entities.CATEGORY, 1100), createdEntityReferences.get(0));
				assertEquals(new EntityReference(Entities.CATEGORY, 1005), createdEntityReferences.get(1));

				assertEquals(1100, newCategory.getParentEntity().getId());
				assertEquals(1100, newCategory.getParentEntityReference().getPrimaryKey());
				assertEquals(1100, newCategory.getParentEntityClassifier().getPrimaryKey());
				assertEquals(1005, newCategory.getId());

				assertCategory(
					evitaSession.getEntity(
						Entities.CATEGORY, newCategory.getId(), entityFetchAllContent()
					).orElseThrow(),
					"child-category-5", "Dětská kategorie", 90L, null, 1100
				);
				assertCategory(
					evitaSession.getEntity(
						Entities.CATEGORY, 1100, entityFetchAllContent()
					).orElseThrow(),
					"root-category-1", "Kořenová kategorie", 78L, null
				);
			}
		);
	}

	@DisplayName("Should create new entity of custom type with auto-generated primary key and schema")
	@Order(7)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewEntityOfCustomTypeWithAutoGeneratedPrimaryKeyAndSchema(EvitaContract evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				evitaSession.defineEntitySchemaFromModelClass(UnknownEntityEditorInterface.class);
				final UnknownEntityEditorInterface newEntity = evitaSession.createNewEntity(
					UnknownEntityEditorInterface.class);
				newEntity.setCode("entity1");
				newEntity.setName("Nějaká entita", CZECH_LOCALE);
				newEntity.setPriority(78L);

				evitaSession.upsertEntity(newEntity);

				assertTrue(newEntity.getId() > 0);
				assertUnknownEntity(
					evitaSession.getEntity("newlyDefinedEntity", newEntity.getId(), entityFetchAllContent())
						.orElseThrow(),
					"entity1", "Nějaká entita", 78L
				);
			}
		);
	}

	@DisplayName("Should create new entity with prices and references of custom type")
	@Order(8)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithPricesAndReferences(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-1")
					.setName(CZECH_LOCALE, "Produkt 1")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE)
					.setPrice(
						new Price(
							1, "reference", CURRENCY_CZK, null,
							BigDecimal.ONE, new BigDecimal("1.1"),
							BigDecimal.TEN, null, true
						))
					.setPrice(
						BigDecimal.ONE, BigDecimal.ONE,
						BigDecimal.ZERO, "vip", CURRENCY_CZK, 2
					)
					.setPrice(
						BigDecimal.ONE, BigDecimal.ONE,
						BigDecimal.ZERO, "vip", "CZK", 3, VALIDITY, 7
					)
					.setPrice(
						BigDecimal.ONE, BigDecimal.ONE,
						BigDecimal.ZERO, "vip", "USD", 4, null, 7
					)
					.setBasicPrice(
						new Price(
							5, "basic", CURRENCY_CZK, 9,
							BigDecimal.ONE, new BigDecimal("1.1"),
							BigDecimal.TEN, null, true
						))
					.setBasicPrice(
						BigDecimal.ONE, BigDecimal.ONE,
						BigDecimal.ZERO, CURRENCY_CZK, 6
					)
					.setBasicPrice(
						BigDecimal.ONE, BigDecimal.ONE,
						BigDecimal.ZERO, "CZK", 7, VALIDITY, 8
					)
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L))
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(
								1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					)
					.addProductCategory(
						categoryId2, that -> that.setOrderInCategory(
								2L)
							.setShadow(false)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 2"
							)
					)
					.addStore(1)
					.addStore(2)
					.addStore(3);

				assertCollidingPriceRefusedWithMutationOnly(newProduct);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(32, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertModifiedInstance(
					modifiedInstance, parameterId, categoryId1, categoryId2, VALIDITY, "product-1", "Produkt 1");

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				assertProduct(
					evitaSession.getEntity(Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow(),
					"product-1", "Produkt 1", TestEnum.ONE, BigDecimal.TEN, true, 78L,
					new String[]{"market-1", "market-2"},
					VALIDITY, parameterId, categoryId1, categoryId2
				);
			}
		);
	}

	@DisplayName("Should create new entity with prices and references of custom type as list")
	@Order(9)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithPricesAndReferencesAsList(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-2")
					.setName(CZECH_LOCALE, "Produkt 2")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttributeAsList(
						Arrays.asList("market-1", "market-2"))
					.setMarketsAsList(
						Arrays.asList("market-3", "market-4"))
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE)
					.setAllPricesAsList(
						Arrays.asList(
							new Price(
								1, "reference", CURRENCY_CZK, null,
								BigDecimal.ONE, new BigDecimal("1.1"),
								BigDecimal.TEN, null, true
							),
							new Price(
								2, "vip", CURRENCY_CZK, null,
								BigDecimal.ONE, BigDecimal.ZERO,
								BigDecimal.ONE, null, true
							),
							new Price(
								3, "vip", CURRENCY_CZK, 7,
								BigDecimal.ONE, BigDecimal.ZERO,
								BigDecimal.ONE, VALIDITY, true
							),
							new Price(
								4, "vip", CURRENCY_USD, 7,
								BigDecimal.ONE, BigDecimal.ZERO,
								BigDecimal.ONE, null, true
							),
							new Price(
								5, "basic", CURRENCY_CZK, 9,
								BigDecimal.ONE, new BigDecimal("1.1"),
								BigDecimal.TEN, null, true
							),
							new Price(
								6, "basic", CURRENCY_CZK, null,
								BigDecimal.ONE, BigDecimal.ZERO,
								BigDecimal.ONE, null, true
							),
							new Price(
								7, "basic", CURRENCY_CZK, 8,
								BigDecimal.ONE, BigDecimal.ZERO,
								BigDecimal.ONE, VALIDITY, true
							)
						)
					)
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L))
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(
								1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					)
					.addProductCategory(
						categoryId2, that -> that.setOrderInCategory(
								2L)
							.setShadow(false)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 2"
							)
					)
					.setStoresByIds(Arrays.asList(1, 2))
					.setStores(List.of(
						evitaSession.getEntity(StoreInterface.class, 1, entityFetchAllContent()).orElseThrow(),
						evitaSession.getEntity(StoreInterface.class, 2, entityFetchAllContent()).orElseThrow(),
						evitaSession.getEntity(StoreInterface.class, 3, entityFetchAllContent()).orElseThrow()
					));

				assertCollidingPriceRefusedWithMutationOnly(newProduct);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(32, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertModifiedInstance(
					modifiedInstance, parameterId, categoryId1, categoryId2, VALIDITY, "product-2", "Produkt 2");

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				assertProduct(
					evitaSession.getEntity(Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow(),
					"product-2", "Produkt 2", TestEnum.ONE, BigDecimal.TEN, true, 78L,
					new String[]{"market-1", "market-2"},
					VALIDITY, parameterId, categoryId1, categoryId2
				);
			}
		);
	}

	@DisplayName("Should create new entity with prices and references of custom type as array")
	@Order(10)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithPricesAndReferencesAsArray(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession
					.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-3")
					.setName(CZECH_LOCALE, "Produkt 3")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttributeAsVarArg(
						"market-1", "market-2")
					.setMarketsAsVarArg("market-3", "market-4")
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE)
					.setAllPricesAsArray(
						new Price(
							1, "reference", CURRENCY_CZK, null,
							BigDecimal.ONE, new BigDecimal("1.1"),
							BigDecimal.TEN, null, true
						),
						new Price(
							2, "vip", CURRENCY_CZK, null,
							BigDecimal.ONE, BigDecimal.ZERO,
							BigDecimal.ONE, null, true
						),
						new Price(
							3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE,
							BigDecimal.ZERO, BigDecimal.ONE, VALIDITY,
							true
						),
						new Price(
							4, "vip", CURRENCY_USD, 7, BigDecimal.ONE,
							BigDecimal.ZERO, BigDecimal.ONE, null,
							true
						),
						new Price(
							5, "basic", CURRENCY_CZK, 9,
							BigDecimal.ONE, new BigDecimal("1.1"),
							BigDecimal.TEN, null, true
						),
						new Price(
							6, "basic", CURRENCY_CZK, null,
							BigDecimal.ONE, BigDecimal.ZERO,
							BigDecimal.ONE, null, true
						),
						new Price(
							7, "basic", CURRENCY_CZK, 8,
							BigDecimal.ONE, BigDecimal.ZERO,
							BigDecimal.ONE, VALIDITY, true
						)
					)
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L))
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(
								1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					)
					.addProductCategory(
						categoryId2, that -> that.setOrderInCategory(
								2L)
							.setShadow(false)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 2"
							)
					)
					.setStoresByIds(1, 2)
					.setStores(
						evitaSession.getEntity(StoreInterface.class, 1, entityFetchAllContent()).orElseThrow(),
						evitaSession.getEntity(StoreInterface.class, 2, entityFetchAllContent()).orElseThrow(),
						evitaSession.getEntity(StoreInterface.class, 3, entityFetchAllContent()).orElseThrow()
					);

				assertCollidingPriceRefusedWithMutationOnly(newProduct);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(32, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertModifiedInstance(
					modifiedInstance, parameterId, categoryId1, categoryId2, VALIDITY, "product-3", "Produkt 3");

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				assertProduct(
					evitaSession.getEntity(Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow(),
					"product-3", "Produkt 3", TestEnum.ONE, BigDecimal.TEN, true, 78L,
					new String[]{"market-1", "market-2"},
					VALIDITY, parameterId, categoryId1, categoryId2
				);
			}
		);
	}

	@DisplayName("Should set brand by primary key")
	@Order(11)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithBrandSetAsPrimaryKey(EvitaContract evita) {
		final int brandId = createBrandEntityIfMissing(evita);
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-4")
					.setName(CZECH_LOCALE, "Produkt 4")
					.setEnum(TestEnum.ONE)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setBrand(brandId)
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L))
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(
								1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(15, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals(brandId, modifiedInstance.getBrandId());

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				final SealedEntity createdProduct = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				assertTrue(createdProduct.getReference(Entities.BRAND, brandId).isPresent());
			}
		);
	}

	@DisplayName("Should set brand by passing entity object")
	@Order(12)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithBrandSetAsEntity(EvitaContract evita) {
		final int brandId = createBrandEntityIfMissing(evita);
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final BrandInterface brand = evitaSession.getEntity(
					BrandInterface.class, brandId, attributeContentAll()
				).orElseThrow();

				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-5")
					.setName(CZECH_LOCALE, "Produkt 5")
					.setEnum(TestEnum.ONE)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setBrand(brand)
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L))
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(
								1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(15, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals(brandId, modifiedInstance.getBrandId());
				assertSame(brand, modifiedInstance.getBrand());

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				final SealedEntity createdProduct = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				assertTrue(createdProduct.getReference(Entities.BRAND, brandId).isPresent());
			}
		);
	}

	@DisplayName("Should set brand by creating new in consumer")
	@Order(13)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithNewBrandViaConsumer(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-6")
					.setName(CZECH_LOCALE, "Produkt 6")
					.setEnum(TestEnum.ONE)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setNewBrand(brand -> brand
						.setCode("consumer-created-brand")
						.setName("Consumer created brand", CZECH_LOCALE)
						.setStore(1)
					)
					.setOrUpdateParameter(
						parameterId,
						that -> that.setPriority(10L)
					)
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(1L)
							.setShadow(true)
							.setLabel(CZECH_LOCALE, "Kategorie 1")
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(14, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals("consumer-created-brand", modifiedInstance.getBrand().getCode());

				newProduct.upsertDeeplyVia(evitaSession);

				final EntityReferenceContract createdBrand = evitaSession.queryOneEntityReference(
					query(collection(Entities.BRAND), filterBy(attributeEquals("code", "consumer-created-brand")))
				).orElseThrow();

				assertTrue(newProduct.getId() > 0);
				final SealedEntity createdProduct = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				assertTrue(createdProduct.getReference(Entities.BRAND, createdBrand.getPrimaryKey()).isPresent());
			}
		);
	}

	@DisplayName("Should fail to update non-existing brand in consumer")
	@Order(13)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldNotUpdateNonExistingBrandInConsumer(EvitaContract evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-7")
					.setName(CZECH_LOCALE, "Produkt 7")
					.updateBrand(brand -> fail("Should not be called."));
			}
		);
	}

	@DisplayName("Should set brand by get or create method")
	@Order(15)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithNewBrandViaGetOrCreateMethod(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-7")
					.setName(CZECH_LOCALE, "Produkt 7")
					.setEnum(TestEnum.ONE)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L)
					)
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					)
					.addProductCategory(
						categoryId2, that -> that.setOrderInCategory(2L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 2"
							)
					);

				assertNull(newProduct.getBrand());
				final BrandInterfaceEditor newBrand = newProduct.getOrCreateBrand();
				newBrand
					.setCode("getorcreate-created-brand")
					.setName("Get or create created brand", CZECH_LOCALE)
					.setStore(1);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(18, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals("getorcreate-created-brand", newProduct.getBrand().getCode());
				assertEquals("getorcreate-created-brand", modifiedInstance.getBrand().getCode());

				newProduct.upsertDeeplyVia(evitaSession);

				final EntityReferenceContract createdBrand = evitaSession.queryOneEntityReference(
					query(collection(Entities.BRAND), filterBy(attributeEquals("code", "getorcreate-created-brand")))
				).orElseThrow();

				assertTrue(newProduct.getId() > 0);
				final SealedEntity createdProduct = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				assertTrue(createdProduct.getReference(Entities.BRAND, createdBrand.getPrimaryKey()).isPresent());
			}
		);
	}

	@DisplayName("Should fail to update non-existing parameter in consumer")
	@Order(16)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldNotUpdateNonExistingParameterInConsumer(EvitaContract evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				evitaSession.createNewEntity(ProductInterfaceEditor.class)
						.setCode("product-8")
						.setName(CZECH_LOCALE, "Produkt 8")
						.updateParameter(7, brand -> fail("Should not be called.")
				);
			}
		);
	}

	@DisplayName("Should set parameter by get or create method with id")
	@Order(17)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);
		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-8")
					.setName(CZECH_LOCALE, "Produkt 8")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttributeAsVarArg(
						"market-1", "market-2")
					.setMarketsAsVarArg("market-3", "market-4")
					.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE)
					.setAllPricesAsArray(
						new Price(
							1, "reference", CURRENCY_CZK, null,
							BigDecimal.ONE, new BigDecimal("1.1"),
							BigDecimal.TEN, null, true
						),
						new Price(
							2, "vip", CURRENCY_CZK, null,
							BigDecimal.ONE, BigDecimal.ZERO,
							BigDecimal.ONE, null, true
						),
						new Price(
							3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE,
							BigDecimal.ZERO, BigDecimal.ONE, VALIDITY,
							true
						),
						new Price(
							4, "vip", CURRENCY_USD, 7, BigDecimal.ONE,
							BigDecimal.ZERO, BigDecimal.ONE, null,
							true
						),
						new Price(
							5, "basic", CURRENCY_CZK, 9,
							BigDecimal.ONE, new BigDecimal("1.1"),
							BigDecimal.TEN, null, true
						),
						new Price(
							6, "basic", CURRENCY_CZK, null,
							BigDecimal.ONE, BigDecimal.ZERO,
							BigDecimal.ONE, null, true
						),
						new Price(
							7, "basic", CURRENCY_CZK, 8,
							BigDecimal.ONE, BigDecimal.ZERO,
							BigDecimal.ONE, VALIDITY, true
						)
					)
					.addProductCategory(
						categoryId1, that -> that.setOrderInCategory(
								1L)
							.setShadow(true)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 1"
							)
					)
					.addProductCategory(
						categoryId2, that -> that.setOrderInCategory(
								2L)
							.setShadow(false)
							.setLabel(
								CZECH_LOCALE,
								"Kategorie 2"
							)
					)
					.setStoresByIds(1, 2, 3);

				assertNull(newProduct.getParameter(parameterId));
				final ProductParameterInterfaceEditor newParameter = newProduct.getOrCreateParameter(parameterId);
				newParameter.setPriority(10L);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(32, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals(parameterId, newProduct.getParameter(parameterId).getPrimaryKey());
				assertEquals(10L, newProduct.getParameter(parameterId).getPriority());
				assertEquals(parameterId, modifiedInstance.getParameter(parameterId).getPrimaryKey());
				assertEquals(10L, modifiedInstance.getParameter(parameterId).getPriority());

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				assertProduct(
					evitaSession.getEntity(Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow(),
					"product-8", "Produkt 8", TestEnum.ONE, BigDecimal.TEN, true, 78L,
					new String[]{"market-1", "market-2"},
					VALIDITY, parameterId, categoryId1, categoryId2
				);
			}
		);
	}

	@DisplayName("Should remove references by id")
	@Order(18)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveReferences(EvitaContract evita) {
		final int brandId = createBrandEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);

		final EntityReferenceContract product7Ref = getProductByCode(evita, "product-7")
			.orElseGet(() -> {
				shouldCreateNewCustomProductWithNewBrandViaGetOrCreateMethod(evita);
				return getProductByCode(evita, "product-7").orElseThrow();
			});

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor product7 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product7Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				product7.removeBrand();
				product7.removeProductCategoryById(categoryId2);

				final Optional<EntityMutation> mutation = product7.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(2, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product7.toInstance();
				assertNull(modifiedInstance.getBrand());
				assertEquals(1, modifiedInstance.getProductCategories().size());
				assertNotNull(modifiedInstance.getCategoryById(categoryId1));
				assertNull(modifiedInstance.getCategoryById(categoryId2));

				product7.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product7Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertNull(product8SE.getReference(Entities.BRAND, brandId).orElse(null));
				assertNull(product8SE.getReference(Entities.CATEGORY, categoryId2).orElse(null));
				assertNotNull(product8SE.getReference(Entities.CATEGORY, categoryId1).orElse(null));
			}
		);
	}

	@DisplayName("Should remove price")
	@Order(19)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemovePrice(EvitaContract evita) {
		final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8")
			.orElseGet(() -> {
				shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);
				return getProductByCode(evita, "product-8").orElseThrow();
			});

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				/*
				new Price(1, "reference", CURRENCY_CZK, null, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(2, "vip", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true),
				new Price(4, "vip", CURRENCY_USD, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(5, "basic", CURRENCY_CZK, 9, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(6, "basic", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(7, "basic", CURRENCY_CZK, 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true)
				 */

				product8.removePricesById(2)
					.removePricesByCurrency(CURRENCY_USD)
					.removePrice(product8.getPrice("basic", CURRENCY_CZK, 5))
					.removePrice(6, "basic", CURRENCY_CZK)
					.removePricesByPriceList("reference")
					.removeBasicPrice(7, CURRENCY_CZK);

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(6, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertNull(modifiedInstance.getBrand());
				assertEquals(1, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(1, product8SE.getPrices().size());
				assertEquals(3, product8SE.getPrices().iterator().next().priceId());
			}
		);
	}

	@DisplayName("Should remove parent")
	@Order(20)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveParent(EvitaContract evita) {
		final EntityReferenceContract childCategoryRef = getCategoryByCode(evita, "child-category-1")
			.orElseGet(() -> {
				shouldCreateNewEntityOfCustomTypeWithSettingParentId(evita);
				return getCategoryByCode(evita, "child-category-1").orElseThrow();
			});

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor childCategory = evitaSession.getEntity(
					CategoryInterfaceEditor.class, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				childCategory.removeParent();

				final Optional<EntityMutation> mutation = childCategory.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(1, mutation.get().getLocalMutations().size());

				final CategoryInterface modifiedInstance = childCategory.toInstance();
				assertNull(modifiedInstance.getParentId());

				childCategory.upsertVia(evitaSession);

				final SealedEntity childCategorySE = evitaSession.getEntity(
					Entities.CATEGORY, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertTrue(childCategorySE.getParentEntity().isEmpty());
			}
		);
	}

	@DisplayName("Should modify attribute on reference but store in single upsert deeply call")
	@Order(21)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldIsolateMutationsInSeparatedEditorsButStoreAllByUpsertDeeply(EvitaContract evita) {
		final EntityReferenceContract product6Ref = getProductByCode(evita, "product-6")
			.orElseGet(() -> {
				shouldCreateNewCustomProductWithNewBrandViaConsumer(evita);
				return getProductByCode(evita, "product-6").orElseThrow();
			});

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor product6 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final List<Long> originalPriorities = product6
					.getProductCategoriesAsList()
					.stream()
					.map(ProductCategoryInterface::getOrderInCategory)
					.toList();

				final List<ProductCategoryInterfaceEditor> editors = product6
					.getProductCategoriesAsList()
					.stream()
					.map(it -> {
						final ProductCategoryInterfaceEditor editor = it.openForWrite();
						editor.setOrderInCategory(it.getOrderInCategory() << 1);
						return editor;
					})
					.toList();

				final Optional<EntityMutation> mutation = product6.toMutation();
				assertFalse(mutation.isPresent());

				for (ProductCategoryInterfaceEditor editor : editors) {
					final Optional<EntityMutation> editorMutation = editor.toMutation();
					assertTrue(editorMutation.isPresent());
					assertEquals(1, editorMutation.get().getLocalMutations().size());
				}

				final ProductInterface modifiedInstance = product6.toInstance();
				final Iterator<Long> priorityIt = originalPriorities.iterator();

				modifiedInstance.getProductCategories()
					.forEach(it -> assertEquals(priorityIt.next(), it.getOrderInCategory()));

				product6.upsertDeeplyVia(evitaSession);

				final SealedEntity storedProduct = evitaSession.getEntity(
					Entities.PRODUCT, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Iterator<Long> priorityItAgainAndAgain = originalPriorities.iterator();
				for (ReferenceContract reference : storedProduct.getReferences(Entities.CATEGORY)) {
					assertEquals(
						priorityItAgainAndAgain.next() << 1,
						reference.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class)
					);
				}
			}
		);
	}

	@DisplayName("Should modify attribute on reference in isolated editor")
	@Order(21)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldIsolateMutationsInSeparatedEditors(EvitaContract evita) {
		final EntityReferenceContract product6Ref = getProductByCode(evita, "product-6")
			.orElseGet(() -> {
				shouldCreateNewCustomProductWithNewBrandViaConsumer(evita);
				return getProductByCode(evita, "product-6").orElseThrow();
			});

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor product6 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final List<Long> originalPriorities = product6.getProductCategoriesAsList()
					.stream()
					.map(ProductCategoryInterface::getOrderInCategory)
					.toList();

				final List<ProductCategoryInterfaceEditor> editors = product6.getProductCategoriesAsList()
					.stream()
					.map(it -> {
						final ProductCategoryInterfaceEditor editor = it.openForWrite();
						editor.setOrderInCategory(
							it.getOrderInCategory() << 1);
						return editor;
					})
					.toList();

				final Optional<EntityMutation> mutation = product6.toMutation();
				assertFalse(mutation.isPresent());

				for (ProductCategoryInterfaceEditor editor : editors) {
					final Optional<EntityMutation> editorMutation = editor.toMutation();
					assertTrue(editorMutation.isPresent());
					assertEquals(1, editorMutation.get().getLocalMutations().size());
				}

				final ProductInterface modifiedInstance = product6.toInstance();
				final Iterator<Long> priorityIt = originalPriorities.iterator();

				modifiedInstance.getProductCategories()
					.forEach(it -> assertEquals(priorityIt.next(), it.getOrderInCategory()));

				product6.upsertVia(evitaSession);

				final SealedEntity storedProduct = evitaSession.getEntity(
					Entities.PRODUCT, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Iterator<Long> priorityItAgain = originalPriorities.iterator();
				for (ReferenceContract reference : storedProduct.getReferences(Entities.CATEGORY)) {
					assertEquals(
						priorityItAgain.next(), reference.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class));
				}

				for (ProductCategoryInterfaceEditor editor : editors) {
					evitaSession.upsertEntity(editor);
				}

				final SealedEntity storedProductAgain = evitaSession.getEntity(
					Entities.PRODUCT, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Iterator<Long> priorityItAgainAndAgain = originalPriorities.iterator();
				for (ReferenceContract reference : storedProductAgain.getReferences(Entities.CATEGORY)) {
					assertEquals(
						priorityItAgainAndAgain.next() << 1,
						reference.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class)
					);
				}
			}
		);
	}

	@DisplayName("Should modify attribute on reference in shared editor")
	@Order(22)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldShareReferenceMutationsInSharedEditor(EvitaContract evita) {
		final EntityReferenceContract product6Ref = getProductByCode(evita, "product-6")
			.orElseGet(() -> {
				shouldCreateNewCustomProductWithNewBrandViaConsumer(evita);
				return getProductByCode(evita, "product-6").orElseThrow();
			});

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor product6 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final ProductParameterInterfaceEditor editor = product6.getOrCreateParameter(1);
				editor.setPriority(80L);
				assertEquals(80L, editor.getPriority());

				final Optional<EntityMutation> mutation = product6.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(2, mutation.get().getLocalMutations().size());

				final Optional<EntityMutation> editorMutation = editor.toMutation();
				assertTrue(editorMutation.isPresent());
				assertEquals(2, editorMutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product6.toInstance();
				final ProductParameterInterface parameter = modifiedInstance.getParameter(1);
				assertEquals(80L, parameter.getPriority());

				product6.upsertVia(evitaSession);

				final SealedEntity storedProduct = evitaSession.getEntity(
					Entities.PRODUCT, product6Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(
					80L,
					storedProduct.getReference(Entities.PARAMETER, 1).orElseThrow()
						.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class)
				);
				assertEquals(
					10L,
					storedProduct.getReference(Entities.PARAMETER, 101).orElseThrow()
						.getAttribute(ATTRIBUTE_CATEGORY_PRIORITY, Long.class)
				);
			}
		);
	}

	@DisplayName("Should remove parent and return boolean result")
	@Order(23)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveParentAndReturnBooleanResult(EvitaContract evita) {
		getCategoryByCode(evita, "child-category-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewEntityOfCustomTypeWithSettingParentId(evita);
		final EntityReferenceContract childCategoryRef = getCategoryByCode(evita, "child-category-1").orElseThrow();

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor childCategory = evitaSession.getEntity(
					CategoryInterfaceEditor.class, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertTrue(childCategory.removeParentAndReturnResult());
				assertFalse(childCategory.removeParentAndReturnResult());

				final Optional<EntityMutation> mutation = childCategory.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(1, mutation.get().getLocalMutations().size());

				final CategoryInterface modifiedInstance = childCategory.toInstance();
				assertNull(modifiedInstance.getParentId());

				childCategory.upsertVia(evitaSession);

				final SealedEntity childCategorySE = evitaSession.getEntity(
					Entities.CATEGORY, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertTrue(childCategorySE.getParentEntity().isEmpty());
			}
		);
	}

	@DisplayName("Should remove parent and return primary key result")
	@Order(24)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveParentAndReturnPrimaryKeyResult(EvitaContract evita) {
		getCategoryByCode(evita, "child-category-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewEntityOfCustomTypeWithSettingParentId(evita);
		final EntityReferenceContract childCategoryRef = getCategoryByCode(evita, "child-category-1").orElseThrow();

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor childCategory = evitaSession.getEntity(
					CategoryInterfaceEditor.class, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(1000, childCategory.removeParentAndReturnItsPrimaryKey());
				assertNull(childCategory.removeParentAndReturnItsPrimaryKey());

				final Optional<EntityMutation> mutation = childCategory.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(1, mutation.get().getLocalMutations().size());

				final CategoryInterface modifiedInstance = childCategory.toInstance();
				assertNull(modifiedInstance.getParentId());

				childCategory.upsertVia(evitaSession);

				final SealedEntity childCategorySE = evitaSession.getEntity(
					Entities.CATEGORY, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertTrue(childCategorySE.getParentEntity().isEmpty());
			}
		);
	}

	@DisplayName("Should remove parent and return its body as result")
	@Order(25)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveParentAndReturnItsBodyAsResult(EvitaContract evita) {
		getCategoryByCode(evita, "child-category-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewEntityOfCustomTypeWithSettingParentId(evita);
		final EntityReferenceContract childCategoryRef = getCategoryByCode(evita, "child-category-1").orElseThrow();

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final CategoryInterfaceEditor childCategory = evitaSession.getEntity(
					CategoryInterfaceEditor.class, childCategoryRef.getPrimaryKeyOrThrowException(),
					hierarchyContent(entityFetchAll()), attributeContentAll()
				).orElseThrow();

				final CategoryInterface originalParent = childCategory.removeParentAndReturnIt();
				assertEquals(1000, originalParent.getId());
				assertEquals("root-category", originalParent.getCode());
				assertNull(childCategory.removeParentAndReturnIt());

				final Optional<EntityMutation> mutation = childCategory.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(1, mutation.get().getLocalMutations().size());

				final CategoryInterface modifiedInstance = childCategory.toInstance();
				assertNull(modifiedInstance.getParentId());

				childCategory.upsertVia(evitaSession);

				final SealedEntity childCategorySE = evitaSession.getEntity(
					Entities.CATEGORY, childCategoryRef.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertTrue(childCategorySE.getParentEntity().isEmpty());
			}
		);
	}

	@DisplayName("Should remove prices and return collection / array of removed prices")
	@Order(26)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemovePricesAndReturnTheirCollectionAsResult(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				/*
				new Price(1, "reference", CURRENCY_CZK, null, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(2, "vip", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true),
				new Price(4, "vip", CURRENCY_USD, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(5, "basic", CURRENCY_CZK, 9, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(6, "basic", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(7, "basic", CURRENCY_CZK, 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true)
				 */

				final PriceContract[] removedPricesByCurrency = product8.removePricesByCurrencyAndReturnTheirArray(
					CURRENCY_USD);
				assertEquals(1, removedPricesByCurrency.length);
				assertEquals(4, removedPricesByCurrency[0].priceId());
				final Collection<PriceContract> removedPricesByPriceList = product8.removePricesByPriceListAndReturnTheirCollection(
					"vip");
				assertEquals(2, removedPricesByPriceList.size());
				final Set<Integer> removedPriceIds = removedPricesByPriceList.stream()
					.map(PriceContract::priceId)
					.collect(Collectors.toSet());
				assertTrue(removedPriceIds.contains(2));
				assertTrue(removedPriceIds.contains(3));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(3, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(4, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(4, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove prices and return collection / array of removed price ids")
	@Order(27)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemovePricesAndReturnCollectionOfTheirIdsAsResult(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				/*
				new Price(1, "reference", CURRENCY_CZK, null, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(2, "vip", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true),
				new Price(4, "vip", CURRENCY_USD, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(5, "basic", CURRENCY_CZK, 9, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(6, "basic", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(7, "basic", CURRENCY_CZK, 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true)
				 */

				final int[] removedPricesByCurrency = product8.removePricesByCurrencyAndReturnArrayOfTheirIds(
					CURRENCY_USD);
				assertEquals(1, removedPricesByCurrency.length);
				assertEquals(4, removedPricesByCurrency[0]);
				final Collection<Integer> removedPricesByPriceList = product8.removePricesByPriceListAndReturnTheirIds(
					"vip");
				assertEquals(2, removedPricesByPriceList.size());
				final Set<Integer> removedPriceIds = new HashSet<>(removedPricesByPriceList);
				assertTrue(removedPriceIds.contains(2));
				assertTrue(removedPriceIds.contains(3));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(3, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(4, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(4, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove prices and return collection / array of removed price keys")
	@Order(28)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemovePricesAndReturnCollectionOfTheirKeysAsResult(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				/*
				new Price(1, "reference", CURRENCY_CZK, null, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(2, "vip", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true),
				new Price(4, "vip", CURRENCY_USD, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(5, "basic", CURRENCY_CZK, 9, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(6, "basic", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(7, "basic", CURRENCY_CZK, 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true)
				 */

				final Price.PriceKey[] removedPricesByCurrency = product8.removePricesByCurrencyAndReturnArrayOfTheirPriceKeys(
					CURRENCY_USD);
				assertEquals(1, removedPricesByCurrency.length);
				assertEquals(new Price.PriceKey(4, "vip", CURRENCY_USD), removedPricesByCurrency[0]);
				final Collection<Price.PriceKey> removedPricesByPriceList = product8.removePricesByPriceListAndReturnTheirKeys(
					"vip");
				assertEquals(2, removedPricesByPriceList.size());
				final Set<Price.PriceKey> removedPriceIds = new HashSet<>(removedPricesByPriceList);
				assertTrue(removedPriceIds.contains(new Price.PriceKey(2, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(3, "vip", CURRENCY_CZK)));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(3, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(4, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(4, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove prices one by one and return their identification")
	@Order(29)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemovePricesOneByOneAndReturnTheirIdentification(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				/*
				new Price(1, "reference", CURRENCY_CZK, null, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(2, "vip", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(3, "vip", CURRENCY_CZK, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true),
				new Price(4, "vip", CURRENCY_USD, 7, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(5, "basic", CURRENCY_CZK, 9, BigDecimal.ONE, new BigDecimal("1.1"), BigDecimal.TEN, null, true),
				new Price(6, "basic", CURRENCY_CZK, null, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, null, true),
				new Price(7, "basic", CURRENCY_CZK, 8, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ONE, VALIDITY, true)
				 */

				final PriceContract priceContract = product8.removePriceByIdAndReturnIt(1, "reference", CURRENCY_CZK);
				assertEquals(new Price.PriceKey(1, "reference", CURRENCY_CZK), priceContract.priceKey());
				assertEquals(2, product8.removePriceByIdAndReturnItsId(2, "vip", CURRENCY_CZK));
				assertTrue(product8.removePriceByIdAndReturnTrueIfRemoved(3, "vip", CURRENCY_CZK));
				assertFalse(product8.removePriceByIdAndReturnTrueIfRemoved(3, "vip", CURRENCY_CZK));
				assertEquals(
					new Price.PriceKey(7, "basic", CURRENCY_CZK),
					product8.removePriceByIdAndReturnItsPriceKey(7, "basic", CURRENCY_CZK)
				);

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(4, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(3, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(3, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return boolean if any was removed")
	@Order(30)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnBooleanIfAnyRemoved(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertTrue(product8.removeAllPrices());
				assertFalse(product8.removeAllPrices());

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());
				assertEquals(7, product8.entityBuilder().toMutation().orElseThrow().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return their ids as array")
	@Order(30)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnTheirIdsAsArray(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final int[] removedPriceIds = product8.removeAllPricesAndReturnTheirIds();
				for (int i = 1; i < 8; i++) {
					assertTrue(ArrayUtils.contains(removedPriceIds, i));
				}

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return their ids as collection")
	@Order(31)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnTheirIdsAsCollection(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Collection<Integer> removedPriceIds = product8.removeAllPricesAndReturnCollectionOfTheirIds();
				for (int i = 1; i < 8; i++) {
					int expectedPriceId = i;
					assertTrue(removedPriceIds.stream().anyMatch(it -> it == expectedPriceId));
				}

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return their price keys as array")
	@Order(32)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnTheirPriceKeysAsArray(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Set<Price.PriceKey> removedPriceIds = new HashSet<>(
					Arrays.asList(product8.removeAllPricesAndReturnTheirPriceKeys())
				);

				assertTrue(removedPriceIds.contains(new Price.PriceKey(1, "reference", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(2, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(3, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(4, "vip", CURRENCY_USD)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(5, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(6, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(7, "basic", CURRENCY_CZK)));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return their price keys as collection")
	@Order(33)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnTheirPriceKeysAsCollection(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Set<Price.PriceKey> removedPriceIds = new HashSet<>(
					product8.removeAllPricesAndReturnCollectionOfTheirPriceKeys()
				);

				assertTrue(removedPriceIds.contains(new Price.PriceKey(1, "reference", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(2, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(3, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(4, "vip", CURRENCY_USD)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(5, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(6, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(7, "basic", CURRENCY_CZK)));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return them as array")
	@Order(34)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnThemAsArray(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Set<Price.PriceKey> removedPriceIds = Arrays.stream(product8.removeAllPricesAndReturnThem())
					.map(PriceContract::priceKey)
					.collect(Collectors.toSet());

				assertTrue(removedPriceIds.contains(new Price.PriceKey(1, "reference", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(2, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(3, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(4, "vip", CURRENCY_USD)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(5, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(6, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(7, "basic", CURRENCY_CZK)));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove all prices and return them as collection")
	@Order(35)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllPricesAndReturnThemAsCollection(EvitaContract evita) {
		getProductByCode(evita, "product-8")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithNewParameterViaGetOrCreateMethodWithId(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product8Ref = getProductByCode(evita, "product-8").orElseThrow();
				final ProductInterfaceEditor product8 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final Set<Price.PriceKey> removedPriceIds = product8.removeAllPricesAndReturnThemAsCollection().stream()
					.map(PriceContract::priceKey)
					.collect(Collectors.toSet());

				assertTrue(removedPriceIds.contains(new Price.PriceKey(1, "reference", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(2, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(3, "vip", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(4, "vip", CURRENCY_USD)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(5, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(6, "basic", CURRENCY_CZK)));
				assertTrue(removedPriceIds.contains(new Price.PriceKey(7, "basic", CURRENCY_CZK)));

				final Optional<EntityMutation> mutation = product8.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(7, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product8.toInstance();
				assertEquals(0, modifiedInstance.getAllPricesAsList().size());

				product8.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product8Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(0, product8SE.getPrices().size());
			}
		);
	}

	@DisplayName("Should remove one to many references by id and return their proxies")
	@Order(36)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveOneToManyReferencesAndReturnTheirProxies(EvitaContract evita) {
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);

		getProductByCode(evita, "product-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithPricesAndReferences(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product1Ref = getProductByCode(evita, "product-1").orElseThrow();

				final ProductInterfaceEditor product1 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product1Ref.getPrimaryKeyOrThrowException(),
					referenceContentWithAttributes(
						Entities.CATEGORY,
						entityFetchAll()
					),
					referenceContentWithAttributes(
						Entities.STORE,
						entityFetchAll()
					)
				).orElseThrow();

				final ProductCategoryInterface removedCategory = product1.removeProductCategoryByIdAndReturnItsBody(
					categoryId2);
				assertNotNull(removedCategory);
				assertEquals(categoryId2, removedCategory.getCategory().getId());
				assertEquals(categoryId2, removedCategory.getCategoryReferencePrimaryKey());
				assertEquals(2L, removedCategory.getOrderInCategory());

				final StoreInterface store = product1.removeStoreById(1);
				assertNotNull(store);
				assertEquals(1, store.getId());
				assertEquals("Delirium-Tremens-1", store.getCode());

				assertTrue(product1.removeStoreByIdAndReturnBoolean(2));

				final Optional<EntityMutation> mutation = product1.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(3, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product1.toInstance();
				assertEquals(1, modifiedInstance.getProductCategories().size());
				assertNotNull(modifiedInstance.getCategoryById(categoryId1));
				assertNull(modifiedInstance.getCategoryById(categoryId2));

				assertEquals(1, modifiedInstance.getStores().length);

				product1.upsertVia(evitaSession);

				final SealedEntity product8SE = evitaSession.getEntity(
					Entities.PRODUCT, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertNull(product8SE.getReference(Entities.CATEGORY, categoryId2).orElse(null));
				assertNotNull(product8SE.getReference(Entities.CATEGORY, categoryId1).orElse(null));
				assertEquals(1, product8SE.getReferences(Entities.STORE).size());
			}
		);
	}

	@DisplayName("Should remove one to zero or one references by id and return their proxies")
	@Order(36)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveOneToZeroOrOneReferencesAndReturnTheirProxies(EvitaContract evita) {
		final int brandId = createBrandEntityIfMissing(evita);
		final int parameterId = createParameterEntityIfMissing(evita);

		getProductByCode(evita, "product-4")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithBrandSetAsPrimaryKey(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product4Ref = getProductByCode(evita, "product-4").orElseThrow();

				final ProductInterfaceEditor product4 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product4Ref.getPrimaryKeyOrThrowException(),
					referenceContentWithAttributes(
						Entities.BRAND,
						entityFetchAll()
					),
					referenceContentWithAttributes(
						Entities.PARAMETER,
						entityFetchAll()
					)
				).orElseThrow();

				final BrandInterface removedBrand = product4.removeBrandAndReturnItsBody();
				assertNotNull(removedBrand);
				assertEquals(brandId, removedBrand.getId());

				final ProductParameterInterface removedParameter = product4.removeParameterAndReturnItsBody();
				assertNotNull(removedParameter);
				assertEquals(parameterId, removedParameter.getPrimaryKey());

				final Optional<EntityMutation> mutation = product4.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(2, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product4.toInstance();
				assertNull(modifiedInstance.getBrand());
				assertNull(modifiedInstance.getParameter(parameterId));

				assertThrows(
					ReferenceCardinalityViolatedException.class, () -> product4.upsertVia(evitaSession)
				);
			}
		);
	}

	@DisplayName("Should set reference group")
	@Order(37)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldSetReferenceGroup(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int parameterGroupId = createParameterGroupEntityIfMissing(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-9")
					.setName(CZECH_LOCALE, "Produkt 9")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L)
							.setParameterGroup(
								parameterGroupId)
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(14, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals(parameterGroupId, modifiedInstance.getParameter(parameterId).getParameterGroup());
				assertEquals(
					parameterGroupId,
					modifiedInstance.getParameter(parameterId).getParameterGroupEntityClassifier().getPrimaryKey()
				);

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				final SealedEntity product = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				final ReferenceContract theParameter = product.getReference(Entities.PARAMETER, parameterId)
					.orElseThrow();
				assertEquals(parameterGroupId, theParameter.getGroup().orElseThrow().getPrimaryKey());

				final ProductInterface loadedProduct = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				final ParameterGroupInterfaceEditor groupEntity = loadedProduct.getParameter(parameterId)
					.getParameterGroupEntity();
				assertNotNull(groupEntity);
				assertEquals(parameterGroupId, groupEntity.getId());
				assertEquals("parameterGroup-1", groupEntity.getCode());

				loadedProduct.getParameter(parameterId)
					.openForWrite()
					.removeParameterGroup()
					.upsertVia(evitaSession);

				final SealedEntity productAgain = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				final ReferenceContract theParameterAgain = productAgain.getReference(Entities.PARAMETER, parameterId)
					.orElseThrow();
				assertTrue(theParameterAgain.getGroup().isEmpty());

				final ProductInterface loadedProductAgain = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				assertNull(loadedProductAgain.getParameter(parameterId).getParameterGroup());
				assertNull(loadedProductAgain.getParameter(parameterId).getParameterGroupEntityClassifier());
				assertNull(loadedProductAgain.getParameter(parameterId).getParameterGroupEntity());
			}
		);
	}

	@DisplayName("Should set reference group as entity reference")
	@Order(38)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldSetReferenceGroupAsEntityReference(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int parameterGroupId = createParameterGroupEntityIfMissing(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-10")
					.setName(CZECH_LOCALE, "Produkt 10")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L)
							.setParameterGroupEntityClassifier(
								new EntityReference(
									Entities.PARAMETER_GROUP,
									parameterGroupId
								))
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(14, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals(parameterGroupId, modifiedInstance.getParameter(parameterId).getParameterGroup());
				assertEquals(
					parameterGroupId,
					modifiedInstance.getParameter(parameterId).getParameterGroupEntityClassifier().getPrimaryKey()
				);

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				final SealedEntity product = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				final ReferenceContract theParameter = product.getReference(Entities.PARAMETER, parameterId)
					.orElseThrow();
				assertEquals(parameterGroupId, theParameter.getGroup().orElseThrow().getPrimaryKey());

				final ProductInterface loadedProduct = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				final ParameterGroupInterfaceEditor groupEntity = loadedProduct.getParameter(parameterId)
					.getParameterGroupEntity();
				assertNotNull(groupEntity);
				assertEquals(parameterGroupId, groupEntity.getId());
				assertEquals("parameterGroup-1", groupEntity.getCode());
			}
		);
	}

	@DisplayName("Should set reference group as entity")
	@Order(39)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldSetReferenceGroupAsEntity(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int parameterGroupId = createParameterGroupEntityIfMissing(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ParameterGroupInterfaceEditor parameterGroupEntity = evitaSession.getEntity(
					ParameterGroupInterfaceEditor.class, parameterGroupId, entityFetchAllContent()
				).orElseThrow();

				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-11")
					.setName(CZECH_LOCALE, "Produkt 11")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L)
							.setParameterGroupEntity(
								parameterGroupEntity)
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				final Optional<EntityMutation> mutation = newProduct.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(14, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = newProduct.toInstance();
				assertEquals(parameterGroupId, modifiedInstance.getParameter(parameterId).getParameterGroup());
				assertEquals(
					parameterGroupId,
					modifiedInstance.getParameter(parameterId).getParameterGroupEntityClassifier().getPrimaryKey()
				);

				newProduct.upsertVia(evitaSession);

				assertTrue(newProduct.getId() > 0);
				final SealedEntity product = evitaSession.getEntity(
					Entities.PRODUCT, newProduct.getId(), entityFetchAllContent()).orElseThrow();
				final ReferenceContract theParameter = product.getReference(Entities.PARAMETER, parameterId)
					.orElseThrow();
				assertEquals(parameterGroupId, theParameter.getGroup().orElseThrow().getPrimaryKey());

				final ProductInterface loadedProduct = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				final ParameterGroupInterfaceEditor groupEntity = loadedProduct.getParameter(parameterId)
					.getParameterGroupEntity();
				assertNotNull(groupEntity);
				assertEquals(parameterGroupId, groupEntity.getId());
				assertEquals("parameterGroup-1", groupEntity.getCode());
			}
		);
	}

	@DisplayName("Should set reference group as newly created entity")
	@Order(40)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldSetReferenceGroupAsNewlyCreatedEntity(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-12")
					.setName(CZECH_LOCALE, "Produkt 12")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L));

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				newProduct.upsertVia(evitaSession);

				newProduct.getParameter(parameterId)
					.openForWrite()
					.getOrCreateParameterGroupEntity(newGroup -> {
						newGroup.setCode("parameterGroup-2");
						newGroup.setName(Locale.ENGLISH, "Parameter Group 2");
					})
					.upsertDeeplyVia(evitaSession);

				final EntityReferenceContract createdParameterGroup = getParameterGroupByCode(evita, "parameterGroup-2")
					.orElseThrow();

				final ProductInterface loadedProduct = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				final ParameterGroupInterfaceEditor groupEntity = loadedProduct.getParameter(parameterId)
					.getParameterGroupEntity();
				assertNotNull(groupEntity);
				assertEquals(createdParameterGroup.getPrimaryKey(), groupEntity.getId());
				assertEquals("parameterGroup-2", groupEntity.getCode());
			}
		);
	}

	@DisplayName("Should set reference group by id and update it")
	@Order(41)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldSetReferenceGroupByIdAndUpdateIt(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int parameterGroupId = createParameterGroupEntityIfMissing(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-13")
					.setName(CZECH_LOCALE, "Produkt 13")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L)
							.setParameterGroup(
								parameterGroupId)
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				newProduct.upsertVia(evitaSession);

				newProduct.getParameter(parameterId)
					.openForWrite()
					.getOrCreateParameterGroupEntity(newGroup -> {
						newGroup.setCode("parameterGroup-20");
						newGroup.setName(Locale.ENGLISH, "Parameter Group 20");
					})
					.upsertDeeplyVia(evitaSession);

				final EntityReferenceContract createdParameterGroup = getParameterGroupByCode(evita, "parameterGroup-20")
					.orElseThrow();

				final ProductInterface loadedProduct = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				final ParameterGroupInterfaceEditor groupEntity = loadedProduct.getParameter(parameterId)
					.getParameterGroupEntity();
				assertNotNull(groupEntity);
				assertEquals(createdParameterGroup.getPrimaryKey(), groupEntity.getId());
				assertEquals("parameterGroup-20", groupEntity.getCode());
			}
		);
	}

	/**
	 * Validates either supported name for a boxed price ID before removing any matching price.
	 *
	 * @param usePriceIdName whether the editor method calls its parameter priceId rather than id
	 * @param session session that creates the product editor
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	@UseDataSet(HUNDRED_PRODUCTS)
	@Order(42)
	@DisplayName("Rejects a null boxed price ID and preserves the price")
	void shouldRejectNullBoxedPriceId(boolean usePriceIdName, @Nonnull EvitaSessionContract session) {
		final ProductInterfaceEditor product = session.createNewEntity(ProductInterfaceEditor.class);
		product.setBasicPrice(BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ONE, CURRENCY_CZK, 1);

		final Predicate<Integer> removePrices =
			usePriceIdName ? product::removePricesWithPriceId : product::removePricesWithId;
		final EvitaInvalidUsageException failure =
			assertThrows(EvitaInvalidUsageException.class, () -> removePrices.test(null));
		assertTrue(failure.getMessage().contains("Price ID"));
		assertNotNull(product.getPrice("basic", CURRENCY_CZK, 1));

		assertTrue(removePrices.test(1));
		assertNull(product.getPrice("basic", CURRENCY_CZK, 1));
		assertEquals(
			failure.getMessage(),
			assertThrows(EvitaInvalidUsageException.class, () -> removePrices.test(null)).getMessage()
		);
	}

	/**
	 * Removes the stored attributes and associated data and checks the resulting mutation list.
	 *
	 * @param evita engine hosting the test catalog
	 */
	@DisplayName("Should set and remove attributes and associated data")
	@Tag(ATTRIBUTE)
	@Order(42)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldSetAndRemoveAttributesAndAssociatedData(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int parameterGroupId = createParameterGroupEntityIfMissing(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final ProductInterfaceEditor newProduct = evitaSession.createNewEntity(ProductInterfaceEditor.class)
					.setCode("product-14")
					.setName(CZECH_LOCALE, "Produkt 14")
					.setName(Locale.ENGLISH, "Product 14")
					.setEnum(TestEnum.ONE)
					.setOptionallyAvailable(true)
					.setAlias(true)
					.setQuantity(BigDecimal.TEN)
					.setPriority(78L)
					.setMarketsAttribute(
						new String[]{"market-1", "market-2"})
					.setMarkets(new String[]{"market-3", "market-4"})
					.setOrUpdateParameter(
						parameterId, that -> that.setPriority(10L)
							.setParameterGroup(
								parameterGroupId)
					);

				newProduct.setLabels(new Labels(), CZECH_LOCALE);
				newProduct.setLabels(new Labels(), Locale.ENGLISH);
				newProduct.setReferencedFileSet(new ReferencedFileSet());

				newProduct.upsertVia(evitaSession);

				final ProductInterfaceEditor loadedProduct = evitaSession.getEntity(
					ProductInterfaceEditor.class, newProduct.getId(),
					hierarchyContent(), attributeContentAll(), associatedDataContentAll(), priceContentAll(),
					referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll()),
					dataInLocalesAll()
				).orElseThrow();

				assertEquals("Produkt 14", loadedProduct.removeName(CZECH_LOCALE));
				assertEquals(78L, loadedProduct.removePriority());
				assertArrayEquals(
					new String[]{"market-1", "market-2"},
					loadedProduct.removeMarketsAttribute().toArray(new String[0])
				);
				assertNull(loadedProduct.removeMarketsAttribute());
				assertEquals(new ReferencedFileSet(), loadedProduct.removeReferencedFileSet());
				assertEquals(new Labels(), loadedProduct.removeLabels(CZECH_LOCALE));
				assertArrayEquals(
					new String[]{"market-3", "market-4"}, loadedProduct.removeMarkets().toArray(new String[0]));

				final Collection<? extends LocalMutation<?, ?>> localMutations = loadedProduct.toMutation()
					.orElseThrow()
					.getLocalMutations();
				final BitSet expectedMutations = new BitSet(6);
				assertEquals(6, localMutations.size());
				for (LocalMutation<?, ?> localMutation : localMutations) {
					if (localMutation instanceof RemoveAttributeMutation ram) {
						if (ram.getAttributeKey().attributeName().equals(ATTRIBUTE_NAME)) {
							assertEquals(CZECH_LOCALE, ram.getAttributeKey().locale());
							expectedMutations.set(0, true);
						} else if (ram.getAttributeKey().attributeName().equals(ATTRIBUTE_PRIORITY)) {
							expectedMutations.set(1, true);
						} else if (ram.getAttributeKey().attributeName().equals(ATTRIBUTE_MARKETS)) {
							expectedMutations.set(2, true);
						} else {
							fail("Unexpected attribute: " + ram.getAttributeKey());
						}
					} else if (localMutation instanceof RemoveAssociatedDataMutation radm) {
						switch (radm.getAssociatedDataKey().associatedDataName()) {
							case ASSOCIATED_DATA_LABELS -> {
								assertEquals(CZECH_LOCALE, radm.getAssociatedDataKey().locale());
								expectedMutations.set(3, true);
							}
							case ASSOCIATED_DATA_MARKETS -> expectedMutations.set(4, true);
							case ASSOCIATED_DATA_REFERENCED_FILES -> expectedMutations.set(4, true);
							default -> fail("Unexpected associated data: " + radm.getAssociatedDataKey());
						}
					} else {
						fail("Unexpected mutation: " + localMutation);
					}
				}

				for (int i = 0; i < expectedMutations.length(); i++) {
					assertTrue(expectedMutations.get(i));
				}

				assertThrows(
					MandatoryAttributesNotProvidedException.class,
					() -> loadedProduct.upsertVia(evitaSession)
				);
			}
		);
	}

	@DisplayName("Should remove all references and return their ids")
	@Order(43)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllReferences(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);

		getProductByCode(evita, "product-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithPricesAndReferences(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product1Ref = getProductByCode(evita, "product-1").orElseThrow();
				final ProductInterfaceEditor product1 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final List<Integer> removedCategories = product1.removeAllProductCategoriesAndReturnTheirIds();
				assertEquals(2, removedCategories.size());
				assertTrue(removedCategories.contains(categoryId1));
				assertTrue(removedCategories.contains(categoryId2));

				final Optional<EntityMutation> mutation = product1.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(2, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product1.toInstance();
				assertTrue(modifiedInstance.getProductCategories().isEmpty());

				product1.upsertVia(evitaSession);

				final SealedEntity product1SE = evitaSession.getEntity(
					Entities.PRODUCT, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertNotNull(product1SE.getReference(Entities.PARAMETER, parameterId).orElse(null));
				assertNull(product1SE.getReference(Entities.CATEGORY, categoryId2).orElse(null));
				assertNull(product1SE.getReference(Entities.CATEGORY, categoryId1).orElse(null));
			}
		);
	}

	@DisplayName("Should remove all references and return their bodies")
	@Order(44)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllReferencesAndReturnTheirBodies(EvitaContract evita) {
		final int parameterId = createParameterEntityIfMissing(evita);
		final int categoryId1 = createCategoryEntityIfMissing(evita, 1);
		final int categoryId2 = createCategoryEntityIfMissing(evita, 2);

		getProductByCode(evita, "product-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithPricesAndReferences(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product1Ref = getProductByCode(evita, "product-1").orElseThrow();
				final ProductInterfaceEditor product1 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final List<ProductCategoryInterfaceEditor> removedCategories = product1.removeAllProductCategoriesAndReturnTheirBodies();
				assertEquals(2, removedCategories.size());
				assertTrue(removedCategories.stream().anyMatch(it -> it.getPrimaryKey() == categoryId1));
				assertTrue(removedCategories.stream().anyMatch(it -> it.getPrimaryKey() == categoryId2));
				assertTrue(product1.getCategories().isEmpty());

				final Optional<EntityMutation> mutation = product1.toMutation();
				assertTrue(mutation.isPresent());
				assertEquals(2, mutation.get().getLocalMutations().size());

				final ProductInterface modifiedInstance = product1.toInstance();
				assertTrue(modifiedInstance.getProductCategories().isEmpty());

				product1.upsertVia(evitaSession);

				final SealedEntity product1SE = evitaSession.getEntity(
					Entities.PRODUCT, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertNotNull(product1SE.getReference(Entities.PARAMETER, parameterId).orElse(null));
				assertNull(product1SE.getReference(Entities.CATEGORY, categoryId2).orElse(null));
				assertNull(product1SE.getReference(Entities.CATEGORY, categoryId1).orElse(null));
			}
		);
	}

	@DisplayName("Should repeatedly remove all references")
	@Order(45)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRepeatedlyRemoveAllReferencesAndReturnTheirBodies(EvitaContract evita) {
		createCategoryEntityIfMissing(evita, 3);
		createCategoryEntityIfMissing(evita, 4);

		getProductByCode(evita, "product-1")
			.ifPresent(it -> evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					session.deleteEntity(it.getType(), it.getPrimaryKey());
				}
			));
		shouldCreateNewCustomProductWithPricesAndReferences(evita);

		evita.updateCatalog(
			TEST_CATALOG,
			evitaSession -> {
				final EntityReferenceContract product1Ref = getProductByCode(evita, "product-1").orElseThrow();
				final ProductInterfaceEditor product1 = evitaSession.getEntity(
					ProductInterfaceEditor.class, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				final List<ProductCategoryInterfaceEditor> categories = product1.removeAllProductCategoriesAndReturnTheirBodies();
				assertEquals(
					Set.of(2001, 2002), categories.stream()
						.map(ProductCategoryInterface::getPrimaryKey)
						.collect(Collectors.toSet())
				);
				product1.addProductCategory(
					3, catEd -> {
						catEd.setLabel(CZECH_LOCALE, "a");
						catEd.setShadow(false);
					}
				);
				assertEquals(1, product1.getProductCategoriesAsList().size());
				assertEquals(3, product1.getProductCategoriesAsList().getFirst().getPrimaryKey());

				final List<Integer> removedCategories = product1.removeAllProductCategoriesAndReturnTheirIds();
				assertEquals(1, removedCategories.size());
				assertEquals(3, removedCategories.getFirst().intValue());
				product1.addProductCategory(
					4, catEd -> {
						catEd.setLabel(CZECH_LOCALE, "a");
						catEd.setShadow(false);
					}
				);
				assertEquals(1, product1.getProductCategoriesAsList().size());
				assertEquals(4, product1.getProductCategoriesAsList().getFirst().getPrimaryKey());

				evitaSession.upsertEntity(product1);

				final ProductInterfaceEditor product1Again = evitaSession.getEntity(
					ProductInterfaceEditor.class, product1Ref.getPrimaryKeyOrThrowException(), entityFetchAllContent()
				).orElseThrow();

				assertEquals(1, product1Again.getProductCategoriesAsList().size());
				assertEquals(4, product1Again.getProductCategoriesAsList().getFirst().getPrimaryKey());
			}
		);
	}

	@DisplayName("Should add duplicated reference when missing")
	@Order(46)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldAddDuplicatedReferenceWhenMissing(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final SealedEntity mainProduct = originalProducts.get(0);
		final SealedEntity relatedProduct = originalProducts.get(1);

		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final String relationType = CATEGORY_SIMILAR;
		editor.addOrUpdateRelatedProduct(
			relatedProduct.getPrimaryKey(),
			relationType,
			relEd -> {
				relEd.setLabel(Locale.ENGLISH, "Recommended");
				relEd.setLabel(CZECH_LOCALE, "Doporučené");
			}
		);

		// Persist and verify via sealed entity reference
		editor.upsertVia(evitaSession);

		final SealedEntity reloaded = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final List<ReferenceContract> references = reloaded.getReferences(
			Entities.PRODUCT,
			relatedProduct.getPrimaryKey()
		);
		assertFalse(references.isEmpty());
		for (ReferenceContract reference : references) {
			assertEquals(
				relationType,
				reference.getAttribute(
					ATTRIBUTE_RELATION_TYPE,
					String.class
				)
			);
		}
	}

	@DisplayName("Should add duplicated reference when missing (represenative attribute)")
	@Order(46)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldAddDuplicatedReferenceUsingIdWhenMissing(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		shouldAddDuplicatedReferenceWhenMissingInternal(
			evitaSession,
			0,
			originalProducts,
			(ProductInterfaceEditor editor, Consumer<RelatedProductInterfaceEditor> consumer) ->
				editor.addOrUpdateRelatedProduct(
					originalProducts.get(1).getPrimaryKey(),
					CATEGORY_SIMILAR,
					consumer
				)
		);
	}

	@DisplayName("Should add duplicated reference when missing (predicate)")
	@Order(46)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldAddDuplicatedReferenceUsingIdAndPredicateWhenMissing(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		shouldAddDuplicatedReferenceWhenMissingInternal(
			evitaSession,
			1,
			originalProducts,
			(ProductInterfaceEditor editor, Consumer<RelatedProductInterfaceEditor> consumer) ->
				editor.addOrUpdateRelatedProduct(
					originalProducts.get(1).getPrimaryKey(),
					ref -> CATEGORY_SIMILAR.equals(ref.getRelationType()),
					ref -> {
						ref.setRelationType(CATEGORY_SIMILAR);
						consumer.accept(ref);
					}
				)
		);
	}

	@DisplayName("Should add multiple references and retrieve them by discriminator")
	@Order(46)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldAddMultipleReferencesAndRetrieveThemByDiscriminator(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final SealedEntity mainProduct = originalProducts.get(2);

		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final String relationType1 = CATEGORY_SIMILAR;
		final String relationType2 = CATEGORY_DIFFERENT;

		for (int i = 0; i < 6; i++) {
			final boolean odd = i % 2 == 0;
			final String relationType = odd ? relationType1 : relationType2;
			editor.addOrUpdateRelatedProduct(
				originalProducts.get(i / 2).getPrimaryKey(),
				relationType,
				ref -> {
					ref.setLabel(CZECH_LOCALE, "Doporučený");
					ref.setLabel(Locale.ENGLISH, "Recommended");
				}
			);
		}

		// Persist and verify via sealed entity reference
		editor.upsertVia(evitaSession);

		final ProductInterface reloaded = evitaSession.getEntity(
			ProductInterface.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();

		final Collection<RelatedProductInterface> rel1Products = reloaded.getRelatedProducts(relationType1);
		assertEquals(3, rel1Products.size());
		rel1Products.forEach(ref -> assertEquals(
			relationType1,
			ref.getRelationType()
		));

		final Collection<RelatedProductInterface> rel2Products = reloaded.getRelatedProducts(relationType2);
		assertEquals(3, rel2Products.size());
		rel2Products.forEach(ref -> assertEquals(
			relationType2,
			ref.getRelationType()
		));
	}

	@DisplayName("Should not remove unrelated reference when remove targets id of different ref")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldNotRemoveWrongReferenceWhenIdAndAttributePredicateProvided(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		// Regression: see #1239 — @RemoveWhenExists(int + @AttributeRef) must match BOTH
		// id AND attribute. Scenario from the bug report:
		// references of type 'product' on a single main product:
		//   (refId=A, relationType='similar')
		//   (refId=B, relationType='different')
		// then call remove(category='similar', productId=B)
		//   expected: no-op (no reference matches BOTH id=B AND category='similar')
		//   actual (bug): removes (A, 'similar') because the attribute predicate matches
		//                 and the productId argument is silently ignored
		final SealedEntity mainProduct = originalProducts.get(8);
		final SealedEntity refA = originalProducts.get(9);
		final SealedEntity refB = originalProducts.get(10);
		final int idA = refA.getPrimaryKey();
		final int idB = refB.getPrimaryKey();

		// --- arrange: persist exactly two related-product references ---
		final ProductInterfaceEditor setup = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		setup.removeAllRelatedProducts();
		setup.addOrUpdateRelatedProduct(idA, CATEGORY_SIMILAR, rp -> {
			rp.setLabel(Locale.ENGLISH, "Similar A");
			rp.setLabel(CZECH_LOCALE, "Podobné A");
		});
		setup.addOrUpdateRelatedProduct(idB, CATEGORY_DIFFERENT, rp -> {
			rp.setLabel(Locale.ENGLISH, "Different B");
			rp.setLabel(CZECH_LOCALE, "Jiné B");
		});
		setup.upsertVia(evitaSession);

		final SealedEntity persisted = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		assertEquals(2, persisted.getReferences(Entities.PRODUCT).size(),
			"Precondition: main product must have exactly 2 related-product references");
		assertEquals(1, persisted.getReferences(Entities.PRODUCT, idA).size());
		assertEquals(1, persisted.getReferences(Entities.PRODUCT, idB).size());

		// --- act (a): cross-call - attribute of ref A, id of ref B -> MUST be a no-op ---
		final ProductInterfaceEditor crossEditor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		crossEditor.removeRelatedProductByCategoryAndId(CATEGORY_SIMILAR, idB);

		final List<ReferenceContract> afterCrossA = crossEditor.entityBuilder()
			.getReferences(Entities.PRODUCT, idA);
		final List<ReferenceContract> afterCrossB = crossEditor.entityBuilder()
			.getReferences(Entities.PRODUCT, idB);
		assertEquals(1, afterCrossA.size(),
			"BUG: remove(category=SIMILAR, id=B) wrongly removed ref A whose category matches " +
				"and whose id is NOT the argument B - the int productId argument must be honoured");
		assertEquals(1, afterCrossB.size(),
			"Ref B must remain untouched - its category is 'different', not 'similar'");

		crossEditor.upsertVia(evitaSession);
		final SealedEntity afterCrossPersisted = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		assertEquals(2, afterCrossPersisted.getReferences(Entities.PRODUCT).size(),
			"Cross-arg remove must persist as a no-op - both references must still exist after reload");

		// --- act (b): matching-call - attribute of ref A, id of ref A -> MUST remove exactly ref A ---
		final ProductInterfaceEditor matchEditor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		matchEditor.removeRelatedProductByCategoryAndId(CATEGORY_SIMILAR, idA);

		final List<ReferenceContract> afterMatchA = matchEditor.entityBuilder()
			.getReferences(Entities.PRODUCT, idA);
		final List<ReferenceContract> afterMatchB = matchEditor.entityBuilder()
			.getReferences(Entities.PRODUCT, idB);
		assertEquals(0, afterMatchA.size(), "Ref A (matching both id and category) must be removed");
		assertEquals(1, afterMatchB.size(), "Ref B must remain untouched");

		matchEditor.upsertVia(evitaSession);
		final SealedEntity afterMatchPersisted = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		assertEquals(1, afterMatchPersisted.getReferences(Entities.PRODUCT).size(),
			"Exactly one reference (B) must remain after the matching-arg remove");
		assertEquals(idB, afterMatchPersisted.getReferences(Entities.PRODUCT).iterator().next()
			.getReferencedPrimaryKey());
	}

	@DisplayName("Should remove only the matching duplicate on id+representative-attribute remove")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveCorrectDuplicateWhenIdAndAttributePredicateProvided(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		// Regression: see #1239 — @RemoveWhenExists(int + @AttributeRef) must match BOTH
		// id AND attribute. Variant locking down the allowDuplicates + representative-attribute path:
		// two references to the SAME referenced id distinguished by the representative attribute:
		//   (refId=X, relationType='similar')
		//   (refId=X, relationType='different')
		// remove(category='similar', id=X) MUST remove only the 'similar' duplicate.
		final SealedEntity mainProduct = originalProducts.get(11);
		final SealedEntity related = originalProducts.get(12);
		final int idX = related.getPrimaryKey();

		final ProductInterfaceEditor setup = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		setup.removeAllRelatedProducts();
		setup.addOrUpdateRelatedProduct(idX, CATEGORY_SIMILAR, rp -> {
			rp.setLabel(Locale.ENGLISH, "Similar X");
			rp.setLabel(CZECH_LOCALE, "Podobné X");
		});
		setup.addOrUpdateRelatedProduct(idX, CATEGORY_DIFFERENT, rp -> {
			rp.setLabel(Locale.ENGLISH, "Different X");
			rp.setLabel(CZECH_LOCALE, "Jiné X");
		});
		setup.upsertVia(evitaSession);

		final SealedEntity persisted = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		assertEquals(2, persisted.getReferences(Entities.PRODUCT, idX).size(),
			"Precondition: two duplicates of the same referenced id must exist");

		// --- act: remove only the 'similar' duplicate ---
		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		editor.removeRelatedProductByCategoryAndId(CATEGORY_SIMILAR, idX);

		final List<ReferenceContract> remaining = editor.entityBuilder()
			.getReferences(Entities.PRODUCT, idX);
		assertEquals(1, remaining.size(),
			"After remove(category=SIMILAR, id=X) exactly one duplicate (the 'different' one) must remain");
		assertEquals(CATEGORY_DIFFERENT,
			remaining.getFirst().getAttribute(ATTRIBUTE_RELATION_TYPE, String.class),
			"The surviving duplicate must be the 'different' one - id+category remove must NOT touch it");

		editor.upsertVia(evitaSession);
		final SealedEntity afterReload = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		final List<ReferenceContract> reloaded = afterReload.getReferences(Entities.PRODUCT, idX);
		assertEquals(1, reloaded.size(),
			"After persist+reload only one duplicate must remain");
		assertEquals(CATEGORY_DIFFERENT,
			reloaded.getFirst().getAttribute(ATTRIBUTE_RELATION_TYPE, String.class));
	}

	@DisplayName("Should treat @AttributeRef parameter as attribute predicate, not referenced id")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldClassifyAttributeRefLongAsAttributePredicateNotReferencedId(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		// Regression: see #1241 (finding A). With the bug, an @AttributeRef parameter of an
		// int-convertible type was classified as `referencedIdIndex`, so the remove call would
		// look up `getReferences("CATEGORY", priorityValue)` (treating the attribute value as a
		// primary key) and remove the wrong reference (or nothing).
		final SealedEntity mainProduct = originalProducts.get(13);
		final int mainPk = mainProduct.getPrimaryKey();
		final int categoryAPk = originalProducts.get(14).getPrimaryKey();
		final int categoryBPk = originalProducts.get(15).getPrimaryKey();
		final long priorityToRemove = 1_000_001L;
		final long priorityToKeep = 1_000_002L;

		// arrange: clear any pre-existing category refs, then add two with distinct priorities
		final ProductInterfaceEditor setup = evitaSession.getEntity(
			ProductInterfaceEditor.class, mainPk, entityFetchAllContent()
		).orElseThrow();
		setup.removeAllProductCategoriesAndReturnTheirIds();
		setup.addProductCategory(categoryAPk, pc -> pc
			.setOrderInCategory(priorityToRemove)
			.setShadow(false)
			.setLabel(CZECH_LOCALE, "A")
			.setLabel(Locale.ENGLISH, "A"));
		setup.addProductCategory(categoryBPk, pc -> pc
			.setOrderInCategory(priorityToKeep)
			.setShadow(false)
			.setLabel(CZECH_LOCALE, "B")
			.setLabel(Locale.ENGLISH, "B"));
		setup.upsertVia(evitaSession);

		// act: remove by the priority attribute predicate; with bug -> no-op (no category PK
		// equals 1_000_001), so both refs survive and the test catches the regression.
		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class, mainPk, entityFetchAllContent()
		).orElseThrow();
		editor.removeProductCategoryByPriority(priorityToRemove);

		// in-builder
		final List<ReferenceContract> remainingInBuilder = editor.entityBuilder()
			.getReferences(Entities.CATEGORY)
			.stream().toList();
		assertEquals(1, remainingInBuilder.size(),
			"Exactly one category reference must remain - the matching-priority one was removed");
		assertEquals(categoryBPk, remainingInBuilder.getFirst().getReferencedPrimaryKey(),
			"The surviving reference must point to category B (priorityToKeep)");

		// persisted
		editor.upsertVia(evitaSession);
		final SealedEntity reloaded = evitaSession.getEntity(
			Entities.PRODUCT, mainPk, entityFetchAllContent()
		).orElseThrow();
		final List<ReferenceContract> remainingPersisted = reloaded.getReferences(Entities.CATEGORY)
			.stream().toList();
		assertEquals(1, remainingPersisted.size());
		assertEquals(categoryBPk, remainingPersisted.getFirst().getReferencedPrimaryKey());
	}

	@DisplayName("Should throw EvitaInvalidUsageException naming reference on null id")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldThrowTypedExceptionOnNullReferencedIdArg(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		// Regression: see #1241 (finding B). A null boxed-Integer argument used to surface as
		// an opaque NullPointerException with no context. The classifier now throws a typed
		// EvitaInvalidUsageException whose message names the reference schema.
		final SealedEntity mainProduct = originalProducts.get(16);
		final ProductInterfaceEditor editor = evitaSession.getEntity(
			ProductInterfaceEditor.class, mainProduct.getPrimaryKey(), entityFetchAllContent()
		).orElseThrow();

		final EvitaInvalidUsageException thrown = assertThrows(
			EvitaInvalidUsageException.class,
			() -> editor.removeRelatedProductByBoxedId(null),
			"Null Integer referenced primary key must raise a typed EvitaInvalidUsageException"
		);
		assertNotNull(thrown.getMessage(), "Exception must carry a non-null message");
		assertTrue(
			thrown.getMessage().contains(Entities.PRODUCT),
			"Exception message must name the reference schema; was: " + thrown.getMessage()
		);
	}

	@DisplayName("Should update existing reference on repeat addOrUpdate, not duplicate it")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldUpdateExistingDuplicatedReferenceOnRepeatAddOrUpdate(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		// Symmetry lockdown for #1239 — the create/update path already worked;
		// this guards against regressing it.
		// Lockdown for the create/update symmetric path: when a reference for (relatedPk, attribute)
		// is already persisted, a second addOrUpdate call must FIND it and update its attributes
		// rather than recreate (this path already worked - the test prevents regression).
		final SealedEntity mainProduct = originalProducts.get(4);
		final SealedEntity relatedProduct = originalProducts.get(5);
		final int relatedPk = relatedProduct.getPrimaryKey();
		final String relationType = CATEGORY_SIMILAR;

		// Phase 1: clear any pre-existing related products and persist a single one
		final ProductInterfaceEditor firstEditor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		firstEditor.removeAllRelatedProducts();
		firstEditor.addOrUpdateRelatedProduct(
			relatedPk,
			relationType,
			rp -> {
				rp.setLabel(Locale.ENGLISH, "Initial");
				rp.setLabel(CZECH_LOCALE, "Počáteční");
			}
		);
		firstEditor.upsertVia(evitaSession);

		// Phase 2: reload (so the reference is part of the BASE references) and call addOrUpdate again
		final ProductInterfaceEditor secondEditor = evitaSession.getEntity(
			ProductInterfaceEditor.class,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		secondEditor.addOrUpdateRelatedProduct(
			relatedPk,
			relationType,
			rp -> rp.setLabel(Locale.ENGLISH, "Updated")
		);

		final List<ReferenceContract> afterUpdate = secondEditor.entityBuilder()
			.getReferences(Entities.PRODUCT, relatedPk);
		assertEquals(1, afterUpdate.size(),
			"addOrUpdate must FIND the existing persisted reference and update it - not create a duplicate");
		assertEquals(
			"Updated",
			afterUpdate.getFirst().getAttribute(ATTRIBUTE_PRODUCT_LABEL, Locale.ENGLISH, String.class),
			"The new English label must be applied to the existing reference");
		assertEquals(
			"Počáteční",
			afterUpdate.getFirst().getAttribute(ATTRIBUTE_PRODUCT_LABEL, CZECH_LOCALE, String.class),
			"Czech label from phase 1 must be preserved - if it is null, " +
				"the reference was recreated rather than updated");

		// Persist and verify after reload
		secondEditor.upsertVia(evitaSession);
		final SealedEntity reloaded = evitaSession.getEntity(
			Entities.PRODUCT,
			mainProduct.getPrimaryKey(),
			entityFetchAllContent()
		).orElseThrow();
		final List<ReferenceContract> reloadedRefs = reloaded.getReferences(Entities.PRODUCT, relatedPk);
		assertEquals(1, reloadedRefs.size(),
			"After persistence there must still be exactly one reference for (refId, relationType)");
		assertEquals(
			"Updated",
			reloadedRefs.getFirst().getAttribute(ATTRIBUTE_PRODUCT_LABEL, Locale.ENGLISH, String.class));
		assertEquals(
			"Počáteční",
			reloadedRefs.getFirst().getAttribute(ATTRIBUTE_PRODUCT_LABEL, CZECH_LOCALE, String.class));
	}

	@DisplayName("Should update duplicated reference when predicate matches")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldUpdateDuplicatedReferenceWhenPredicateMatches(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		shouldUpdateDuplicatedReferenceWhenFilterMatchesInternal(
			evitaSession,
			originalProducts,
			2,
			editor -> editor.updateRelatedProducts(
				rp -> {
					final String label = rp.getLabel(Locale.ENGLISH);
					return rp.getRelationType().startsWith("upsell") && label.endsWith("5") || label.endsWith("7");
				},
				rpEd -> rpEd.setLabel(Locale.ENGLISH, "Changed")
			)
		);
	}

	@DisplayName("Should update duplicated reference when filter matches")
	@Order(47)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldUpdateDuplicatedReferenceWhenFilterMatches(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		shouldUpdateDuplicatedReferenceWhenFilterMatchesInternal(
			evitaSession,
			originalProducts,
			3,
			editor -> {
				editor.updateRelatedProducts(
					"upsell_5",
					rpEd -> rpEd.setLabel(Locale.ENGLISH, "Changed")
				);
				editor.updateRelatedProducts(
					"upsell_7",
					rpEd -> rpEd.setLabel(Locale.ENGLISH, "Changed")
				);
			}
		);
	}

	@DisplayName("Should remove related product when filter matches")
	@Order(48)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveRelatedProductWhenFilterMatches(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final int relatedPk = originalProducts.get(6).getPrimaryKey();
		shouldRemoveRelatedProductInternal(
			evitaSession,
			originalProducts,
			5, 6,
			editor -> editor.removeRelatedProduct(relatedPk, "accessory")
		);
	}

	@DisplayName("Should remove related product when predicate matches")
	@Order(48)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveRelatedProductWhenPredicateMatches(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final int relatedPk = originalProducts.get(8).getPrimaryKey();
		shouldRemoveRelatedProductInternal(
			evitaSession,
			originalProducts,
			7, 8,
			editor -> editor.removeRelatedProduct(
				relatedPk, ref -> "accessory".equals(ref.getRelationType()))
		);
	}

	@DisplayName("Should remove all related products and return count")
	@Order(49)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllRelatedProductsAndReturnCount(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final ProductInterfaceEditor reloaded = prepareExampleProductForRelatedProductsRemoval(
			evitaSession, originalProducts
		);

		assertEquals(6, reloaded.removeAllRelatedProductsAndReturnCount());
	}

	@DisplayName("Should remove all related products using discriminator and return count")
	@Order(50)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllRelatedProductsUsingDiscriminatorAndReturnCount(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final ProductInterfaceEditor reloaded = prepareExampleProductForRelatedProductsRemoval(
			evitaSession, originalProducts
		);

		assertEquals(3, reloaded.removeRelatedProductsAndReturnCount(CATEGORY_SIMILAR));
		assertEquals(3, reloaded.removeRelatedProductsAndReturnCount(CATEGORY_DIFFERENT));
	}

	@DisplayName("Should remove all related products and return their ids")
	@Order(51)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllRelatedProductsAndReturnTheirIds(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final ProductInterfaceEditor reloaded = prepareExampleProductForRelatedProductsRemoval(
			evitaSession, originalProducts
		);

		final Collection<Integer> ids = reloaded.removeAllRelatedProductsAndReturnTheirIds();
		assertEquals(6, ids.size());
		assertArrayEquals(
			new Integer[]{1, 1, 2, 2, 3, 3},
			ids.stream().sorted().toArray(Integer[]::new)
		);
	}

	@DisplayName("Should remove all related products using discriminator and return their ids")
	@Order(52)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllRelatedProductsUsingDiscriminatorAndReturnTheirIds(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final ProductInterfaceEditor reloaded = prepareExampleProductForRelatedProductsRemoval(
			evitaSession, originalProducts
		);

		final Collection<Integer> similarIds = reloaded.removeAllRelatedProductsAndReturnTheirIds(CATEGORY_SIMILAR);
		assertEquals(3, similarIds.size());
		assertArrayEquals(
			new Integer[]{1, 2, 3},
			similarIds.stream().sorted().toArray(Integer[]::new)
		);

		final Collection<Integer> differentIds = reloaded.removeAllRelatedProductsAndReturnTheirIds(CATEGORY_DIFFERENT);
		assertEquals(3, differentIds.size());
		assertArrayEquals(
			new Integer[]{1, 2, 3},
			differentIds.stream().sorted().toArray(Integer[]::new)
		);
	}

	@DisplayName("Should remove all related products and return their bodies")
	@Order(53)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllRelatedProductsAndReturnTheirBodies(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final ProductInterfaceEditor reloaded = prepareExampleProductForRelatedProductsRemoval(
			evitaSession, originalProducts
		);

		final Collection<RelatedProductInterface> removedRelations = reloaded.removeAllRelatedProductsAndReturnTheirBodies();
		assertEquals(6, removedRelations.size());
		assertArrayEquals(
			new int[] {1, 1, 2, 2, 3, 3},
			removedRelations.stream().mapToInt(RelatedProductInterface::getPrimaryKey).sorted().toArray()
		);
	}

	@DisplayName("Should remove all related products using discriminator and return their bodies")
	@Order(53)
	@Test
	@UseDataSet(HUNDRED_PRODUCTS)
	void shouldRemoveAllRelatedProductsUsingDiscriminatorAndReturnTheirBodies(
		EvitaSessionContract evitaSession,
		List<SealedEntity> originalProducts
	) {
		final ProductInterfaceEditor reloaded = prepareExampleProductForRelatedProductsRemoval(
			evitaSession, originalProducts
		);

		final Collection<RelatedProductInterface> similarRelations =
			reloaded.removeAllRelatedProductsAndReturnTheirBodies(CATEGORY_SIMILAR);
		assertEquals(3, similarRelations.size());
		assertArrayEquals(
			new int[]{1, 2, 3},
			similarRelations.stream().mapToInt(RelatedProductInterface::getPrimaryKey).sorted().toArray()
		);

		final Collection<RelatedProductInterface> differentRelations =
			reloaded.removeAllRelatedProductsAndReturnTheirBodies(CATEGORY_DIFFERENT);
		assertEquals(3, differentRelations.size());
		assertArrayEquals(
			new int[]{1, 2, 3},
			differentRelations.stream().mapToInt(RelatedProductInterface::getPrimaryKey).sorted().toArray()
		);
	}

	/** Exercises assigning primary keys and editing a proxy after insertion. */
	@Nested
	@DisplayName("Primary keys on custom editors")
	class PrimaryKeyTest {

		/** Verifies primary key setters and getters before and after the first upsert. */
		@Test
		@DisplayName("Uses the last supplied key and refuses to change it after storing the entity")
		void shouldUseLastKeyWhenInsertingAndKeepItAfterUpsert(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("keyedItem").withGeneratedPrimaryKey()
					.withAttribute("code", String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
				final KeyedItem editor = session.createNewEntity(KeyedItem.class);
				editor.setId(5);
				assertEquals(5, editor.getId());
				assertSame(editor, editor.withBoxedId(6));
				editor.setLongId(7);
				assertSame(editor, editor.withBoxedLongId(8L));
				assertEquals(8, editor.getId());
				editor.setCode("stored");
				session.upsertEntity(editor);
				assertEquals("stored", session.getEntity("keyedItem", 8, attributeContentAll())
					.orElseThrow().getAttribute("code"));
				editor.setId(8);
				assertThrows(EvitaInvalidUsageException.class, () -> editor.setId(9));
				final KeyedItem stored = session.getEntity(KeyedItem.class, 8, attributeContentAll()).orElseThrow();
				stored.setId(8);
				assertThrows(EvitaInvalidUsageException.class, () -> stored.setId(9));
			});
		}

		/** Verifies invalid keys and a schema that requires generated keys are enforced. */
		@Test
		@DisplayName("Rejects missing, out-of-range and schema-forbidden keys")
		void shouldRejectKeyWhenInvalidOrSchemaRequiresGeneration(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("keyedItem").withGeneratedPrimaryKey()
					.verifySchemaStrictly()
					.updateVia(session);
				final KeyedItem editor = session.createNewEntity(KeyedItem.class);
				assertThrows(EvitaInvalidUsageException.class, () -> editor.withBoxedId(null));
				assertThrows(EvitaInvalidUsageException.class, () -> editor.setLongId((long) Integer.MAX_VALUE + 1));
				assertThrows(InvalidMutationException.class, () -> editor.withBoxedLongId(10L));
			});
		}

		/** Verifies a class field annotation routes its generated setter to the editor. */
		@Test
		@DisplayName("Stores a key passed to a generated class setter")
		void shouldStoreSuppliedPrimaryKeyWhenUsingAClassContract(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("keyedItem").withGeneratedPrimaryKey()
					.withAttribute("code", String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
				final KeyedItemClass editor = session.createNewEntity(KeyedItemClass.class);
				editor.setId(7L);
				editor.setCode("seven");
				assertEquals(7L, editor.getId());
				session.upsertEntity(editor);
				assertEquals("seven", session.getEntity("keyedItem", 7, attributeContentAll())
					.orElseThrow().getAttribute("code"));
			});
		}

		/**
		 * Verifies that a setter's explicit attribute or reference mapping takes precedence over its getter.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@DisplayName("Uses explicit setter mappings when the corresponding getters read the primary key")
		void shouldUseExplicitSetterMappingInsteadOfGetterKeyMapping(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("linkedItem").withoutGeneratedPrimaryKey().updateVia(session);
				session.createNewEntity("linkedItem", 8).upsertVia(session);
				session.defineEntitySchema("keyedItem").withoutGeneratedPrimaryKey()
					.withAttribute("identifier", Integer.class, AttributeSchemaEditor::nullable)
					.withReferenceToEntity("linkedItem", "linkedItem", Cardinality.ZERO_OR_ONE)
					.updateVia(session);
				final MappedKeySetters editor = session.createNewEntity(MappedKeySetters.class, 1);
				editor.setId(7);
				editor.setLink(8);
				final int id = session.upsertEntity(editor).getPrimaryKeyOrThrowException();
				assertEquals(1, id);
				final SealedEntity stored = session.getEntity("keyedItem", id, entityFetchAllContent()).orElseThrow();
				assertEquals(7, stored.<Integer>getAttribute("identifier"));
				assertTrue(stored.getReference("linkedItem", 8).isPresent());
			});
		}

		/** Verifies a generated key remains attached to the editor for future writes. */
		@Test
		@DisplayName("Stores a second change using the key assigned to the original editor")
		void shouldStoreAnotherChangeWhenThePrimaryKeyWasGenerated(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema("keyedItem").withGeneratedPrimaryKey()
					.withAttribute("code", String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
				final KeyedItem editor = session.createNewEntity(KeyedItem.class);
				editor.setCode("first");
				final int id = session.upsertEntity(editor).getPrimaryKeyOrThrowException();
				assertEquals("first", session.getEntity("keyedItem", id, attributeContentAll())
					.orElseThrow().getAttribute("code"));
				editor.setCode("second");
				assertEquals(id, session.upsertEntity(editor).getPrimaryKey());
				assertEquals("second", session.getEntity("keyedItem", id, attributeContentAll())
					.orElseThrow().getAttribute("code"));
			});
		}
	}

	/** Custom contract for writing an entity with a supplied or generated primary key. */
	@EntityRef("keyedItem")
	public interface KeyedItem extends Serializable {

		/**
		 * Reads the current key.
		 *
		 * @return the supplied or assigned primary key
		 */
		@PrimaryKey
		int getId();

		/**
		 * Assigns a key.
		 *
		 * @param id the key to use
		 */
		@PrimaryKey
		void setId(int id);

		/**
		 * Assigns a boxed key.
		 *
		 * @param id the key to use
		 * @return the editor
		 */
		@PrimaryKeyRef
		KeyedItem withBoxedId(Integer id);

		/**
		 * Assigns a key supplied as a long.
		 *
		 * @param id the key to use
		 */
		@PrimaryKeyRef
		void setLongId(long id);

		/**
		 * Assigns a boxed long key.
		 *
		 * @param id the key to use
		 * @return the editor
		 */
		@PrimaryKey
		KeyedItem withBoxedLongId(@Nonnull Long id);

		/**
		 * Updates the entity code.
		 *
		 * @param code the new code
		 */
		@AttributeRef("code")
		void setCode(@Nonnull String code);
	}

	/** Contract whose setter mappings differ from those of the opposite accessors. */
	@EntityRef("keyedItem")
	public interface MappedKeySetters extends Serializable {

		/**
		 * Reads the entity key.
		 *
		 * @return the entity key
		 */
		@PrimaryKeyRef
		int getId();

		/**
		 * Writes an attribute.
		 *
		 * @param id the attribute value
		 */
		@AttributeRef("identifier")
		void setId(int id);

		/**
		 * Reads the entity key.
		 *
		 * @return the entity key
		 */
		@PrimaryKeyRef
		int getLink();

		/**
		 * Writes a reference to another item.
		 *
		 * @param link the target key
		 */
		@ReferenceRef("linkedItem")
		void setLink(int link);
	}

	/** Class contract with an annotated key field. */
	@EntityRef("keyedItem")
	@Data
	public static class KeyedItemClass implements Serializable {
		@PrimaryKeyRef private long id;
		@AttributeRef("code") private String code;
	}

}
