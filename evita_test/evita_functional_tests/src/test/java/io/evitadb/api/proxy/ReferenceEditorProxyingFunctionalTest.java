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
import io.evitadb.api.requestResponse.data.EntityReferenceContract;
import io.evitadb.api.requestResponse.data.InstanceEditor;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.data.SealedInstance;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.CreateWhenMissing;
import io.evitadb.api.requestResponse.data.annotation.EntityRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntity;
import io.evitadb.api.requestResponse.data.annotation.ReferencedEntityGroup;
import io.evitadb.api.requestResponse.data.annotation.RemoveWhenExists;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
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
import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Verifies what is stored when references of an entity are written through a custom editor contract. Every operation
 * exists in several shapes - the reference may be given by a primary key, by an {@link EntityReferenceContract} or by
 * a custom contract of the referenced entity, and the method may return nothing, the editor itself or the removed
 * value. All the shapes of one operation must leave the same entity behind.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@DisplayName("Entity editor proxy writing references")
@ExtendWith(EvitaParameterResolver.class)
@Tag(CONTRACT)
@Tag(PROXY)
@Tag(REFERENCE)
class ReferenceEditorProxyingFunctionalTest {
	private static final String REFERENCE_EDITOR_DATA_SET = "referenceEditorDataSet";
	private static final String PRODUCT = "product";
	private static final String BRAND = "brand";
	private static final String VENDOR = "vendor";
	private static final String PARAMETER = "parameter";
	private static final String PARAMETER_GROUP = "parameterGroup";
	private static final String PARAMETERS = "parameters";
	private static final String CODE = "code";
	private static final String NOTE = "note";
	private static final String PRIORITY = "priority";
	private static final int REFERENCED_ENTITY_COUNT = 6;

	/**
	 * Defines the schemas and stores the entities the products refer to. Every test creates its own product.
	 *
	 * @param evita the evitaDB instance
	 */
	@DataSet(value = REFERENCE_EDITOR_DATA_SET, destroyAfterClass = true, readOnly = false)
	void setUp(Evita evita) {
		evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				for (String entityType : List.of(BRAND, PARAMETER, PARAMETER_GROUP)) {
					session.defineEntitySchema(entityType)
						.withoutGeneratedPrimaryKey()
						.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
						.updateVia(session);
					for (int i = 1; i <= REFERENCED_ENTITY_COUNT; i++) {
						session.createNewEntity(entityType, i)
							.setAttribute(CODE, entityType + "-" + i)
							.upsertVia(session);
					}
				}
				session.defineEntitySchema(VENDOR)
					.withGeneratedPrimaryKey()
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
					.updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withoutGeneratedPrimaryKey()
					.withAttribute(CODE, String.class, AttributeSchemaEditor::nullable)
					.withReferenceToEntity(
						BRAND, BRAND, Cardinality.ZERO_OR_ONE,
						whichIs -> whichIs.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
					)
					.withReferenceToEntity(VENDOR, VENDOR, Cardinality.ZERO_OR_ONE)
					.withReferenceToEntity(
						PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs
							.withGroupTypeRelatedToEntity(PARAMETER_GROUP)
							.withAttribute(PRIORITY, Long.class, AttributeSchemaEditor::nullable)
					)
					.updateVia(session);
			}
		);
	}

	@Nested
	@DisplayName("Reference to a single entity")
	class SingleReferenceTest {

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should remove the reference when null is set")
		void shouldRemoveReferenceWhenNullIsSet(Evita evita) {
			final SealedEntity byPrimaryKey = editProductWithBrand(
				evita, 1, (session, editor) -> assertSame(editor, editor.setBrandId(null))
			);
			final SealedEntity byEntity = editProductWithBrand(
				evita, 2, (session, editor) -> editor.setBrand(null)
			);

			assertAll(
				() -> assertEquals(List.of(), getReferencedIds(byPrimaryKey, BRAND)),
				() -> assertEquals(List.of(), getReferencedIds(byEntity, BRAND))
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should replace the former reference when another entity is set")
		void shouldReplaceFormerReferenceWhenAnotherEntityIsSet(Evita evita) {
			final SealedEntity byPrimaryKey = editProductWithBrand(
				evita, 11, (session, editor) -> editor.setBrandId(2)
			);
			final SealedEntity byEntity = editProductWithBrand(
				evita, 12, (session, editor) -> editor.setBrand(fetch(session, Brand.class, 2))
			);

			assertAll(
				() -> assertEquals(List.of(2), getReferencedIds(byPrimaryKey, BRAND)),
				() -> assertEquals(List.of(2), getReferencedIds(byEntity, BRAND))
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should keep the content of the reference when the same entity is set again")
		void shouldKeepReferenceContentWhenSameEntityIsSetAgain(Evita evita) {
			final SealedEntity byPrimaryKey = editProductWithBrand(
				evita, 21, (session, editor) -> editor.setBrandId(1)
			);
			final SealedEntity byEntity = editProductWithBrand(
				evita, 22, (session, editor) -> editor.setBrand(fetch(session, Brand.class, 1))
			);

			assertAll(
				() -> assertEquals("original", getReference(byPrimaryKey, BRAND, 1).getAttribute(NOTE)),
				() -> assertEquals("original", getReference(byEntity, BRAND, 1).getAttribute(NOTE))
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should set, keep and remove the reference passed as an entity reference")
		void shouldWriteReferencePassedAsEntityReference(Evita evita) {
			final SealedEntity replaced = editProductWithBrand(
				evita, 3, (session, editor) -> editor.setBrandReference(new EntityReference(BRAND, 2))
			);
			final SealedEntity kept = editProductWithBrand(
				evita, 13, (session, editor) -> editor.setBrandReference(new EntityReference(BRAND, 1))
			);
			final SealedEntity removed = editProductWithBrand(
				evita, 23, (session, editor) -> assertSame(editor, editor.setBrandReferenceAndReturnItself(null))
			);

			assertAll(
				() -> assertEquals(List.of(2), getReferencedIds(replaced, BRAND)),
				() -> assertEquals("original", getReference(kept, BRAND, 1).getAttribute(NOTE)),
				() -> assertEquals(List.of(), getReferencedIds(removed, BRAND))
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should run the setter the contract implements itself")
		void shouldRunSetterImplementedByContract(Evita evita) {
			final SealedEntity product = editProductWithBrand(
				evita, 26, (session, editor) -> editor.setBrandDescriptor(new EntityReference("externalBrand", 102))
			);

			assertEquals(List.of(2), getReferencedIds(product, BRAND));
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should store the entity created in the consumer along with the reference to it")
		void shouldStoreCreatedEntityAlongWithReference(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final ProductEditor firstEditor = session.createNewEntity(ProductEditor.class, 31);
					assertSame(firstEditor, firstEditor.setNewVendor(vendor -> vendor.setCode("created-31")));
					firstEditor.upsertDeeplyVia(session);

					final ProductEditor secondEditor = session.createNewEntity(ProductEditor.class, 32);
					secondEditor.setNewVendorWithoutResult(vendor -> vendor.setCode("created-32"));
					secondEditor.upsertDeeplyVia(session);

					assertAll(
						() -> assertEquals(List.of("created-31"), getVendorCodes(session, 31)),
						() -> assertEquals(List.of("created-32"), getVendorCodes(session, 32))
					);
				}
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should store neither the created entity nor the reference when only the product is upserted")
		void shouldNotStoreCreatedEntityWhenOnlyProductIsUpserted(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final int vendorCount = session.getEntityCollectionSize(VENDOR);
					final ProductEditor editor = session.createNewEntity(ProductEditor.class, 41);
					editor.setCode("product-41");
					editor.setNewVendor(vendor -> vendor.setCode("created-41"));
					editor.upsertVia(session);

					assertAll(
						() -> assertEquals("product-41", fetchProduct(session, 41).getAttribute(CODE)),
						() -> assertEquals(List.of(), getReferencedIds(fetchProduct(session, 41), VENDOR)),
						() -> assertEquals(vendorCount, session.getEntityCollectionSize(VENDOR))
					);
				}
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should update the referenced entity and leave the reference alone")
		void shouldUpdateReferencedEntity(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					storeProduct(session, 51, 3);
					final ProductEditor firstEditor = openProduct(session, 51);
					assertSame(firstEditor, firstEditor.updateBrand(brand -> brand.setCode("updated")));
					firstEditor.upsertDeeplyVia(session);
					assertEquals("updated", fetchCode(session, BRAND, 3));

					final ProductEditor secondEditor = openProduct(session, 51);
					secondEditor.updateBrandWithoutResult(brand -> brand.setCode("updated-without-result"));
					secondEditor.upsertDeeplyVia(session);
					assertEquals("updated-without-result", fetchCode(session, BRAND, 3));

					final ProductEditor thirdEditor = openProduct(session, 51);
					thirdEditor.getOrCreateBrand().setCode("updated-through-getter");
					thirdEditor.upsertDeeplyVia(session);
					assertEquals("updated-through-getter", fetchCode(session, BRAND, 3));

					final SealedEntity product = fetchProduct(session, 51);
					assertAll(
						() -> assertEquals(List.of(3), getReferencedIds(product, BRAND)),
						() -> assertEquals("original", getReference(product, BRAND, 3).getAttribute(NOTE))
					);
				}
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should return the removed entity, or null when there is nothing to remove")
		void shouldReturnRemovedEntityOrNull(Evita evita) {
			final SealedEntity product = editProductWithBrand(
				evita, 61,
				(session, editor) -> {
					final Brand removedBrand = editor.removeBrandAndReturnItsBody();
					assertNotNull(removedBrand);
					assertEquals(1, removedBrand.getId());
					assertNull(editor.removeBrandAndReturnItsBody());
				}
			);

			assertEquals(List.of(), getReferencedIds(product, BRAND));
		}
	}

	@Nested
	@DisplayName("References to multiple entities")
	class MultipleReferencesTest {

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should keep the content of the reference when the entity is added again")
		void shouldKeepReferenceContentWhenEntityIsAddedAgain(Evita evita) {
			final SealedEntity byPrimaryKey = editProductWithParameters(
				evita, 101, (session, editor) -> editor.addParameter(1).addParameter(3)
			);

			final ReferenceContract repeatedReference = getReference(byPrimaryKey, PARAMETERS, 1);
			assertAll(
				() -> assertEquals(List.of(1, 2, 3), getReferencedIds(byPrimaryKey, PARAMETERS)),
				() -> assertEquals(10L, repeatedReference.<Long>getAttribute(PRIORITY)),
				() -> assertEquals(1, repeatedReference.getGroup().orElseThrow().getPrimaryKey())
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should add the reference again after it was removed by the same editor")
		void shouldAddReferenceAgainAfterItWasRemoved(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 102,
				(session, editor) -> {
					assertNotNull(editor.removeParameterAndReturnItsBody(1));
					editor.addParameter(1);
				}
			);

			assertEquals(List.of(1, 2), getReferencedIds(product, PARAMETERS));
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should store all references passed at once to a new product")
		void shouldStoreAllReferencesPassedAtOnce(Evita evita) {
			evita.updateCatalog(
				TEST_CATALOG,
				session -> {
					final List<Parameter> entities = List.of(
						fetch(session, Parameter.class, 4), fetch(session, Parameter.class, 5)
					);
					final List<Consumer<ProductEditor>> setters = List.of(
						editor -> editor.setParametersByPrimaryKeys(4, 5),
						editor -> editor.setParametersAsEntities(entities.toArray(Parameter[]::new)),
						editor -> editor.setParametersAsEntityList(entities)
					);
					for (int i = 0; i < setters.size(); i++) {
						final int productId = 111 + i;
						final ProductEditor editor = session.createNewEntity(ProductEditor.class, productId);
						setters.get(i).accept(editor);
						editor.upsertVia(session);
						assertEquals(
							List.of(4, 5), getReferencedIds(fetchProduct(session, productId), PARAMETERS),
							"Unexpected references of the product " + productId + "."
						);
					}
				}
			);
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should return the removed reference with its content, or null when there is nothing to remove")
		void shouldReturnRemovedReferenceOrNull(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 121,
				(session, editor) -> {
					final ProductParameter removedParameter = editor.removeParameterAndReturnItsBody(1);
					assertNotNull(removedParameter);
					assertEquals(1, removedParameter.getParameter());
					assertEquals(10L, removedParameter.getPriority());
					assertNull(editor.removeParameterAndReturnItsBody(1));
				}
			);

			assertEquals(List.of(2), getReferencedIds(product, PARAMETERS));
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should return an empty list when there is nothing to remove")
		void shouldReturnEmptyListWhenThereIsNothingToRemove(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 131,
				(session, editor) -> {
					assertEquals(List.of(1, 2), editor.removeAllParametersAndReturnTheirIds());
					assertEquals(List.of(), editor.removeAllParametersAndReturnTheirIds());
					assertEquals(List.of(), editor.removeAllParametersAndReturnTheirBodies());
				}
			);

			assertEquals(List.of(), getReferencedIds(product, PARAMETERS));
		}

		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("should remove only references matching the predicate")
		void shouldRemoveOnlyReferencesMatchingPredicate(Evita evita) {
			final Predicate<ProductParameter> predicate = parameter -> parameter.getPriority() > 15L;
			final SealedEntity returningIds = editProductWithParameters(
				evita, 141,
				(session, editor) -> assertEquals(List.of(2), editor.removeParametersAndReturnTheirIds(predicate))
			);
			final SealedEntity returningBodies = editProductWithParameters(
				evita, 142,
				(session, editor) -> {
					final Collection<ProductParameter> removed = editor.removeParametersAndReturnTheirBodies(predicate);
					assertEquals(List.of(20L), removed.stream().map(ProductParameter::getPriority).toList());
				}
			);
			final SealedEntity returningItself = editProductWithParameters(
				evita, 143, (session, editor) -> assertSame(editor, editor.removeParameters(predicate))
			);
			final SealedEntity returningNothing = editProductWithParameters(
				evita, 144, (session, editor) -> editor.removeParametersWithoutResult(predicate)
			);

			assertAll(
				() -> assertEquals(List.of(1), getReferencedIds(returningIds, PARAMETERS)),
				() -> assertEquals(List.of(1), getReferencedIds(returningBodies, PARAMETERS)),
				() -> assertEquals(List.of(1), getReferencedIds(returningItself, PARAMETERS)),
				() -> assertEquals(List.of(1), getReferencedIds(returningNothing, PARAMETERS))
			);
		}
	}

	/**
	 * Stores a product with a brand, edits it and returns the stored product. The reference to the brand carries
	 * an attribute, so that the test can tell an untouched reference from a recreated one.
	 *
	 * @param evita     the evitaDB instance
	 * @param productId the primary key of the product
	 * @param edit      the modification made through the editor
	 * @return the product as stored in the database
	 */
	@Nonnull
	private static SealedEntity editProductWithBrand(
		@Nonnull Evita evita,
		int productId,
		@Nonnull BiConsumer<EvitaSessionContract, ProductEditor> edit
	) {
		return evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				storeProduct(session, productId, 1);
				return edit(session, productId, edit);
			}
		);
	}

	/**
	 * Stores a product with the parameters 1 (priority 10, group 1) and 2 (priority 20), edits it and returns
	 * the stored product.
	 *
	 * @param evita     the evitaDB instance
	 * @param productId the primary key of the product
	 * @param edit      the modification made through the editor
	 * @return the product as stored in the database
	 */
	@Nonnull
	private static SealedEntity editProductWithParameters(
		@Nonnull Evita evita,
		int productId,
		@Nonnull BiConsumer<EvitaSessionContract, ProductEditor> edit
	) {
		return evita.updateCatalog(
			TEST_CATALOG,
			session -> {
				session.createNewEntity(PRODUCT, productId)
					.setReference(PARAMETERS, 1, whichIs -> whichIs.setAttribute(PRIORITY, 10L).setGroup(1))
					.setReference(PARAMETERS, 2, whichIs -> whichIs.setAttribute(PRIORITY, 20L))
					.upsertVia(session);
				return edit(session, productId, edit);
			}
		);
	}

	/**
	 * Stores a product referring to a brand.
	 *
	 * @param session   the session to write to
	 * @param productId the primary key of the product
	 * @param brandId   the primary key of the brand
	 */
	private static void storeProduct(@Nonnull EvitaSessionContract session, int productId, int brandId) {
		session.createNewEntity(PRODUCT, productId)
			.setReference(BRAND, brandId, whichIs -> whichIs.setAttribute(NOTE, "original"))
			.upsertVia(session);
	}

	/**
	 * Edits a stored product through the editor and returns what the database holds afterwards.
	 *
	 * @param session   the session to write to
	 * @param productId the primary key of the product
	 * @param edit      the modification made through the editor
	 * @return the product as stored in the database
	 */
	@Nonnull
	private static SealedEntity edit(
		@Nonnull EvitaSessionContract session,
		int productId,
		@Nonnull BiConsumer<EvitaSessionContract, ProductEditor> edit
	) {
		final ProductEditor editor = openProduct(session, productId);
		edit.accept(session, editor);
		editor.upsertVia(session);
		return fetchProduct(session, productId);
	}

	/**
	 * Opens the stored product for write, with the bodies of all referenced entities.
	 *
	 * @param session   the session to read from
	 * @param productId the primary key of the product
	 * @return the editor of the product
	 */
	@Nonnull
	private static ProductEditor openProduct(@Nonnull EvitaSessionContract session, int productId) {
		return session.getEntity(
			SealedProduct.class, productId,
			attributeContentAll(), referenceContentAllWithAttributes(entityFetchAll(), entityGroupFetchAll())
		).orElseThrow().openForWrite();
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
	 * Reads an entity wrapped in its custom contract.
	 *
	 * @param session    the session to read from
	 * @param contract   the custom contract
	 * @param primaryKey the primary key of the entity
	 * @param <T>        the type of the custom contract
	 * @return the proxy of the stored entity
	 */
	@Nonnull
	private static <T extends Serializable> T fetch(
		@Nonnull EvitaSessionContract session,
		@Nonnull Class<T> contract,
		int primaryKey
	) {
		return session.getEntity(contract, primaryKey, entityFetchAllContent()).orElseThrow();
	}

	/**
	 * Reads the stored code of an entity.
	 *
	 * @param session    the session to read from
	 * @param entityType the type of the entity
	 * @param primaryKey the primary key of the entity
	 * @return the stored code
	 */
	@Nullable
	private static String fetchCode(
		@Nonnull EvitaSessionContract session,
		@Nonnull String entityType,
		int primaryKey
	) {
		return session.getEntity(entityType, primaryKey, attributeContentAll()).orElseThrow().getAttribute(CODE);
	}

	/**
	 * Reads the codes of all vendors the stored product refers to.
	 *
	 * @param session   the session to read from
	 * @param productId the primary key of the product
	 * @return the codes of the referenced vendors
	 */
	@Nonnull
	private static List<String> getVendorCodes(@Nonnull EvitaSessionContract session, int productId) {
		return getReferencedIds(fetchProduct(session, productId), VENDOR)
			.stream()
			.map(vendorId -> fetchCode(session, VENDOR, vendorId))
			.toList();
	}

	/**
	 * Lists the primary keys of the entities the product refers to.
	 *
	 * @param product       the stored product
	 * @param referenceName the name of the reference
	 * @return ordered primary keys of the referenced entities
	 */
	@Nonnull
	private static List<Integer> getReferencedIds(@Nonnull SealedEntity product, @Nonnull String referenceName) {
		return product.getReferences(referenceName)
			.stream()
			.map(ReferenceContract::getReferencedPrimaryKey)
			.sorted()
			.toList();
	}

	/**
	 * Returns a reference the product is expected to have.
	 *
	 * @param product              the stored product
	 * @param referenceName        the name of the reference
	 * @param referencedPrimaryKey the primary key of the referenced entity
	 * @return the stored reference
	 */
	@Nonnull
	private static ReferenceContract getReference(
		@Nonnull SealedEntity product,
		@Nonnull String referenceName,
		int referencedPrimaryKey
	) {
		return product.getReference(referenceName, referencedPrimaryKey).orElseThrow();
	}

	/**
	 * Brand referenced by the product.
	 */
	@EntityRef(BRAND)
	public interface Brand extends Serializable {

		/**
		 * Returns the primary key of the brand.
		 *
		 * @return the primary key
		 */
		@PrimaryKeyRef
		int getId();

		/**
		 * Returns the code of the brand.
		 *
		 * @return the code, or null when it is not set
		 */
		@AttributeRef(CODE)
		@Nullable
		String getCode();
	}

	/**
	 * Editor of the brand.
	 */
	public interface BrandEditor extends Brand {

		/**
		 * Sets the code of the brand and returns the editor itself.
		 *
		 * @param code the new code
		 * @return the editor itself
		 */
		@Nonnull
		BrandEditor setCode(@Nullable String code);
	}

	/**
	 * Vendor referenced by the product, its primary key is assigned by the database.
	 */
	@EntityRef(VENDOR)
	public interface Vendor extends Serializable {

		/**
		 * Returns the code of the vendor.
		 *
		 * @return the code, or null when it is not set
		 */
		@AttributeRef(CODE)
		@Nullable
		String getCode();
	}

	/**
	 * Editor of the vendor.
	 */
	public interface VendorEditor extends Vendor {

		/**
		 * Sets the code of the vendor.
		 *
		 * @param code the new code
		 */
		void setCode(@Nullable String code);
	}

	/**
	 * Parameter referenced by the product.
	 */
	@EntityRef(PARAMETER)
	public interface Parameter extends Serializable {

		/**
		 * Returns the primary key of the parameter.
		 *
		 * @return the primary key
		 */
		@PrimaryKeyRef
		int getId();
	}

	/**
	 * Reference from the product to the parameter.
	 */
	public interface ProductParameter extends Serializable {

		/**
		 * Returns the primary key of the referenced parameter.
		 *
		 * @return the primary key of the parameter
		 */
		@ReferencedEntity
		int getParameter();

		/**
		 * Returns the priority of the parameter in the product.
		 *
		 * @return the priority, or null when it is not set
		 */
		@AttributeRef(PRIORITY)
		@Nullable
		Long getPriority();

		/**
		 * Returns the primary key of the group the reference belongs to.
		 *
		 * @return the primary key of the group, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		Integer getParameterGroup();
	}

	/**
	 * Read contract of the product.
	 */
	@EntityRef(PRODUCT)
	public interface Product extends EntityClassifier {

		/**
		 * Returns the brand of the product.
		 *
		 * @return the brand, or null when there is none
		 */
		@ReferenceRef(BRAND)
		@Nullable
		Brand getBrand();

		/**
		 * Returns the primary key of the brand of the product.
		 *
		 * @return the primary key of the brand, or null when there is none
		 */
		@ReferenceRef(BRAND)
		@Nullable
		Integer getBrandId();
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
		 * Sets the code of the product.
		 *
		 * @param code the new code
		 */
		void setCode(@Nullable String code);

		/**
		 * Sets the brand by its primary key, null removes the reference.
		 *
		 * @param brandId the primary key of the brand
		 * @return the editor itself
		 */
		@Nonnull
		ProductEditor setBrandId(@Nullable Integer brandId);

		/**
		 * Sets the brand by its custom contract, null removes the reference.
		 *
		 * @param brand the brand to refer to
		 */
		void setBrand(@Nullable Brand brand);

		/**
		 * Sets the brand by an entity reference, null removes the reference.
		 *
		 * @param brand the brand to refer to
		 */
		@ReferenceRef(BRAND)
		void setBrandReference(@Nullable EntityReferenceContract brand);

		/**
		 * Sets the brand by an entity reference, null removes the reference, and returns the editor itself.
		 *
		 * @param brand the brand to refer to
		 * @return the editor itself
		 */
		@ReferenceRef(BRAND)
		@Nonnull
		ProductEditor setBrandReferenceAndReturnItself(@Nullable EntityReferenceContract brand);

		/**
		 * Sets the brand by a reference to an external system, whose keys start at 100.
		 *
		 * @param brand the entity reference in the external system
		 */
		@ReferenceRef(BRAND)
		default void setBrandDescriptor(@Nonnull EntityReferenceContract brand) {
			setBrandId(brand.getPrimaryKeyOrThrowException() - 100);
		}

		/**
		 * Updates the brand the product already refers to.
		 *
		 * @param brandConsumer sets up the brand
		 * @return the editor itself
		 */
		@ReferenceRef(BRAND)
		@Nonnull
		ProductEditor updateBrand(@Nonnull Consumer<BrandEditor> brandConsumer);

		/**
		 * Updates the brand the product already refers to and returns nothing.
		 *
		 * @param brandConsumer sets up the brand
		 */
		@ReferenceRef(BRAND)
		void updateBrandWithoutResult(@Nonnull Consumer<BrandEditor> brandConsumer);

		/**
		 * Returns the editor of the brand the product refers to, or of a new brand.
		 *
		 * @return the editor of the brand
		 */
		@ReferenceRef(BRAND)
		@CreateWhenMissing
		@Nonnull
		BrandEditor getOrCreateBrand();

		/**
		 * Removes the reference and returns the brand it pointed to.
		 *
		 * @return the removed value, or null when there was none
		 */
		@ReferenceRef(BRAND)
		@RemoveWhenExists
		@Nullable
		Brand removeBrandAndReturnItsBody();

		/**
		 * Sets the vendor to a newly created one.
		 *
		 * @param vendorConsumer sets up the created vendor
		 * @return the editor itself
		 */
		@ReferenceRef(VENDOR)
		@Nonnull
		ProductEditor setNewVendor(@CreateWhenMissing @Nonnull Consumer<VendorEditor> vendorConsumer);

		/**
		 * Sets the vendor to a newly created one and returns nothing.
		 *
		 * @param vendorConsumer sets up the created vendor
		 */
		@ReferenceRef(VENDOR)
		void setNewVendorWithoutResult(@CreateWhenMissing @Nonnull Consumer<VendorEditor> vendorConsumer);

		/**
		 * Adds a parameter by its primary key, does nothing when the product already has it.
		 *
		 * @param parameterId the primary key of the parameter
		 * @return the editor itself
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		ProductEditor addParameter(int parameterId);

		/**
		 * Sets the parameters by their primary keys.
		 *
		 * @param parameterIds the primary keys of the parameters
		 */
		@ReferenceRef(PARAMETERS)
		void setParametersByPrimaryKeys(int... parameterIds);

		/**
		 * Sets the parameters by their custom contracts.
		 *
		 * @param parameters the parameters to store
		 */
		@ReferenceRef(PARAMETERS)
		void setParametersAsEntities(@Nonnull Parameter... parameters);

		/**
		 * Sets the parameters by a list of their custom contracts and returns nothing.
		 *
		 * @param parameters the parameters to store
		 */
		@ReferenceRef(PARAMETERS)
		void setParametersAsEntityList(@Nonnull List<Parameter> parameters);

		/**
		 * Removes the reference to the parameter and returns it.
		 *
		 * @param parameterId the primary key of the parameter
		 * @return the removed value, or null when there was none
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nullable
		ProductParameter removeParameterAndReturnItsBody(int parameterId);

		/**
		 * Removes all parameters and returns their primary keys.
		 *
		 * @return the primary keys of the removed parameters
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		List<Integer> removeAllParametersAndReturnTheirIds();

		/**
		 * Removes all parameters and returns the removed references.
		 *
		 * @return the removed references
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		List<ProductParameter> removeAllParametersAndReturnTheirBodies();

		/**
		 * Removes matching parameters and returns their primary keys.
		 *
		 * @param predicate selects the references to remove
		 * @return the primary keys of the removed parameters
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Collection<Integer> removeParametersAndReturnTheirIds(@Nonnull Predicate<ProductParameter> predicate);

		/**
		 * Removes matching parameters and returns the removed references.
		 *
		 * @param predicate selects the references to remove
		 * @return the removed references
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Collection<ProductParameter> removeParametersAndReturnTheirBodies(
			@Nonnull Predicate<ProductParameter> predicate
		);

		/**
		 * Removes matching parameters and returns the editor itself.
		 *
		 * @param predicate selects the references to remove
		 * @return the editor itself
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		ProductEditor removeParameters(@Nonnull Predicate<ProductParameter> predicate);

		/**
		 * Removes matching parameters and returns nothing.
		 *
		 * @param predicate selects the references to remove
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParametersWithoutResult(@Nonnull Predicate<ProductParameter> predicate);
	}
}
