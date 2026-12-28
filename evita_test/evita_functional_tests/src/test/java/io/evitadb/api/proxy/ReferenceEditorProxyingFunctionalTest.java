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
import io.evitadb.api.exception.ReferenceAllowsDuplicatesException;
import io.evitadb.api.exception.RollbackException;
import io.evitadb.api.requestResponse.data.EntityClassifier;
import io.evitadb.api.requestResponse.data.EntityContract;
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
import io.evitadb.api.requestResponse.data.annotation.ResetWhenExists;
import io.evitadb.api.requestResponse.data.mutation.attribute.ApplyDeltaAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.attribute.UpsertAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.ReferenceAttributeMutation;
import io.evitadb.api.requestResponse.data.mutation.reference.RemoveReferenceGroupMutation;
import io.evitadb.api.requestResponse.data.structure.EntityReference;
import io.evitadb.api.requestResponse.schema.AttributeSchemaEditor;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.test.annotation.DataSet;
import io.evitadb.test.annotation.UseDataSet;
import io.evitadb.test.extension.EvitaParameterResolver;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.evitadb.api.query.QueryConstraints.*;
import static io.evitadb.test.TestConstants.TEST_CATALOG;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.PROXY;
import static io.evitadb.test.TestTags.REFERENCE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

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
	private static final String SUPPLIERS = "suppliers";
	private static final String REPEATED_PARAMETERS = "repeatedParameters";
	private static final String CODE = "code";
	private static final String NOTE = "note";
	private static final String PRIORITY = "priority";
	private static final int REFERENCED_ENTITY_COUNT = 6;
	/** Keys of products in tests that need more of them. */
	private static final AtomicInteger PRODUCT_SEQUENCE = new AtomicInteger(10_000);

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
					.withReferenceToEntity(SUPPLIERS, VENDOR, Cardinality.ZERO_OR_MORE)
					.withReferenceToEntity(
						PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE,
						whichIs -> whichIs
							.withGroupTypeRelatedToEntity(PARAMETER_GROUP)
							.withAttribute(PRIORITY, Long.class, AttributeSchemaEditor::nullable)
							.withAttribute(NOTE, String.class, AttributeSchemaEditor::nullable)
					)
					.withReferenceToEntity(
						REPEATED_PARAMETERS, PARAMETER, Cardinality.ZERO_OR_MORE_WITH_DUPLICATES,
						ref -> ref.indexedForFilteringAndPartitioning()
							.withGroupTypeRelatedToEntity(VENDOR)
							.withAttribute(PRIORITY, Long.class, attr -> attr.filterable().representative())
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
		/** Verifies replacing a single target with a newly created entity. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Replaces the former vendor when the new vendor is created")
		void shouldReplaceFormerReferenceWhenCreatingAVendor(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int former = session.createNewEntity(VENDOR).upsertVia(session)
					.getPrimaryKeyOrThrowException();
				session.createNewEntity(PRODUCT, 71).setReference(VENDOR, former).upsertVia(session);
				final ProductEditor editor = openProduct(session, 71);
				editor.setNewVendor(vendor -> vendor.setCode("replacement"));
				editor.upsertDeeplyVia(session);
				assertEquals(List.of("replacement"), getVendorCodes(session, 71));
				assertEquals(
					Cardinality.ZERO_OR_ONE,
					session.getEntitySchemaOrThrowException(PRODUCT)
						.getReferenceOrThrowException(VENDOR).getCardinality()
				);
			});
		}

		/** Verifies a supplied-key target also replaces the previous single reference. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Replaces a single reference with a target created under a supplied key")
		void shouldReplaceFormerReferenceWhenCreatingTargetWithKey(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 72).setReference(BRAND, 1).upsertVia(session);
				final ProductEditor editor = openProduct(session, 72);
				editor.setNewBrand(101, brand -> brand.setCode("replacement"));
				editor.upsertDeeplyVia(session);
				assertEquals(List.of(101), getReferencedIds(fetchProduct(session, 72), BRAND));
				assertEquals("replacement", fetchCode(session, BRAND, 101));
			});
		}

		/**
		 * Verifies the setter rejects missing reference content before invoking the consumer or staging a target.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Rejects creation of a single target when reference content was not fetched")
		void shouldRejectCreationWhenSingleReferenceWasNotFetched(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				storeProduct(session, 76, 1);
				final ProductEditor editor = session.getEntity(SealedProduct.class, 76, attributeContentAll())
					.orElseThrow().openForWrite();
				assertAll(
					() -> assertThrows(
						ContextMissingException.class, () -> editor.setNewBrand(102, brand -> brand.setCode("new"))
					),
					() -> editor.upsertDeeplyVia(session),
					() -> assertTrue(session.getEntity(BRAND, 102, attributeContentAll()).isEmpty()),
					() -> assertEquals(List.of(1), getReferencedIds(fetchProduct(session, 76), BRAND))
				);
			});
		}

		/** Verifies both ways of upserting a created target before its owner. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Links an independently stored target and keeps its version unchanged on deep upsert")
		void shouldLinkTargetWhenItIsUpsertedBeforeTheOwner(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				for (int productId : List.of(73, 74)) {
					final ProductEditor product = session.createNewEntity(ProductEditor.class, productId);
					final VendorEditor vendor = product.getOrCreateVendor();
					vendor.setCode("created-" + productId);
					final int key = productId == 73 ?
						session.upsertEntity(vendor).getPrimaryKeyOrThrowException() :
						session.upsertEntityDeeply(vendor).getFirst().getPrimaryKeyOrThrowException();
					product.upsertVia(session);
					assertEquals(List.of(key), getReferencedIds(fetchProduct(session, productId), VENDOR));
					final int version = session.getEntity(VENDOR, key, attributeContentAll()).orElseThrow().version();
					product.upsertDeeplyVia(session);
					assertEquals(
						version, session.getEntity(VENDOR, key, attributeContentAll()).orElseThrow().version()
					);
				}
			});
		}

		/** Verifies a created target retains its assigned key when edited after a deep upsert. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Stores a second change to a target that was created by a deep upsert")
		void shouldStoreAnotherTargetChangeWhenOwnerWasUpsertedDeeply(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 75);
				final VendorEditor vendor = product.getOrCreateVendor();
				vendor.setCode("first");
				product.upsertDeeplyVia(session);
				final int key = getReferencedIds(fetchProduct(session, 75), VENDOR).getFirst();
				assertEquals("first", fetchCode(session, VENDOR, key));
				vendor.setCode("second");
				assertEquals(key, session.upsertEntity(vendor).getPrimaryKey());
				assertEquals("second", fetchCode(session, VENDOR, key));
			});
		}

		/**
		 * Verifies the independently stored target is accessible by its assigned key and can be detached.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Reads the independently stored vendor and forgets it on clear or replacement")
		void shouldKeepAssignedVendorUntilItsReferenceChanges(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int replacement = session.createNewEntity(VENDOR).upsertVia(session)
					.getPrimaryKeyOrThrowException();
				assertAll(List.of(81, 82).stream().map(productId -> () -> {
					final ProductEditor product = session.createNewEntity(ProductEditor.class, productId);
					final VendorEditor vendor = product.getOrCreateVendor();
					vendor.setCode("stored");
					assertSame(vendor, product.getVendor());
					final int key = session.upsertEntity(vendor).getPrimaryKeyOrThrowException();
					assertAll(
						() -> assertSame(vendor, product.getVendor()),
						() -> assertSame(vendor, product.getOrCreateVendor()),
						() -> {
							if (productId == 81) {
								product.clearVendor();
							} else {
								product.setVendorId(replacement);
							}
							vendor.setCode("detached");
							product.upsertDeeplyVia(session);
							assertAll(
								() -> assertEquals("stored", fetchCode(session, VENDOR, key)),
								() -> assertEquals(productId == 81 ? List.of() : List.of(replacement),
									getReferencedIds(fetchProduct(session, productId), VENDOR))
							);
						}
					);
				}));
			});
		}

		/**
		 * Verifies the generated-key slot can be used again after a target has been stored.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Creates a distinct vendor after deep upsert assigns the first vendor a key")
		void shouldCreateAnotherVendorAfterTheFirstReceivedItsKey(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 83);
				final VendorEditor first = product.getOrCreateVendor();
				first.setCode("first");
				product.upsertDeeplyVia(session);
				final int firstKey = getReferencedIds(fetchProduct(session, 83), VENDOR).getFirst();
				product.setNewVendor(second -> {
					assertNotSame(first, second);
					second.setCode("second");
				});
				first.setCode("detached");
				product.upsertDeeplyVia(session);
				final int secondKey = getReferencedIds(fetchProduct(session, 83), VENDOR).getFirst();
				assertNotEquals(firstKey, secondKey);
				assertEquals("first", fetchCode(session, VENDOR, firstKey));
				assertEquals("second", fetchCode(session, VENDOR, secondKey));
			});
		}

		/**
		 * Verifies that clearing the link cancels the draft of a target with an unassigned key.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Clears a pending vendor before the owner is stored")
		void shouldDiscardPendingVendorWhenReferenceIsCleared(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int vendorCount = session.getEntityCollectionSize(VENDOR);
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 84);
				product.setNewVendor(vendor -> vendor.setCode("discard"));
				product.clearVendor();
				product.upsertDeeplyVia(session);
				assertEquals(List.of(), getReferencedIds(fetchProduct(session, 84), VENDOR));
				assertEquals(vendorCount, session.getEntityCollectionSize(VENDOR));
			});
		}

		/**
		 * Verifies that every single-target setter supersedes an earlier draft of the target.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Stores only the final target after a draft is superseded")
		void shouldDiscardPendingBrandWhenReferenceChanges(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final List<Consumer<ProductEditor>> replacements = List.of(
					product -> product.setBrandId(null),
					product -> product.removeBrand(120),
					product -> product.setBrandId(2),
					product -> product.setBrand(fetch(session, Brand.class, 2)),
					product -> product.setBrandReference(new EntityReference(BRAND, 2)),
					product -> product.setNewBrand(130, target -> target.setCode("last"))
				);
				assertAll(IntStream.range(0, replacements.size()).mapToObj(index -> () -> {
					final int productId = 85 + index;
					final int abandonedKey = 119 + index;
					final ProductEditor product = session.createNewEntity(ProductEditor.class, productId);
					product.setNewBrand(abandonedKey, target -> target.setCode("discard"));
					replacements.get(index).accept(product);
					product.upsertDeeplyVia(session);
					final List<Integer> expected = index < 2 ? List.of() : List.of(index == 5 ? 130 : 2);
					assertAll(
						() -> assertEquals(expected, getReferencedIds(fetchProduct(session, productId), BRAND)),
						() -> assertTrue(session.getEntity(BRAND, abandonedKey, attributeContentAll()).isEmpty())
					);
				}));
				assertEquals("last", fetchCode(session, BRAND, 130));
			});
		}

		/**
		 * Verifies that a failed consumer preserves both the stored link and an earlier registered draft.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the previous state when the new target consumer throws")
		void shouldKeepFormerTargetWhenCreationConsumerThrows(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertAll(List.of(91, 92).stream().map(productId -> () -> {
					storeProduct(session, productId, 1);
					final ProductEditor product = openProduct(session, productId);
					if (productId == 92) {
						product.setNewBrand(131, brand -> brand.setCode("retained"));
					}
					assertThrows(IllegalStateException.class, () -> product.setNewBrand(132, draft -> {
						draft.setCode("failed");
						throw new IllegalStateException();
					}));
					product.upsertDeeplyVia(session);
					assertAll(
						() -> assertEquals(List.of(productId == 91 ? 1 : 131),
							getReferencedIds(fetchProduct(session, productId), BRAND)),
						() -> assertTrue(session.getEntity(BRAND, 132, attributeContentAll()).isEmpty())
					);
				}));
				assertEquals("retained", fetchCode(session, BRAND, 131));
			});
		}

		/**
		 * Verifies that repeated creation under one key works with the same target, both before and after it is stored.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Continues with the same target when it is created twice under one key")
		void shouldContinueWithTheSameTargetWhenCreatedTwice(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 95);
				final List<BrandEditor> brands = new ArrayList<>(3);
				product.setNewBrand(134, brand -> {
					brand.setCode("first");
					brands.add(brand);
				});
				product.setNewBrand(134, brands::add);
				product.upsertDeeplyVia(session);
				assertEquals("first", fetchCode(session, BRAND, 134));
				product.setNewBrand(134, brand -> {
					brand.setCode("second");
					brands.add(brand);
				});
				product.upsertDeeplyVia(session);
				assertEquals("second", fetchCode(session, BRAND, 134));
				assertEquals(List.of(134), getReferencedIds(fetchProduct(session, 95), BRAND));
				assertSame(brands.get(0), brands.get(1));
				assertSame(brands.get(0), brands.get(2));
			});
		}

		/**
		 * Verifies that a return to the stored target drops the draft of another one.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Drops the draft of another target when the stored one is created again")
		void shouldDropDraftWhenStoredTargetIsCreatedAgain(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 96);
				product.setNewBrand(135, brand -> brand.setCode("stored"));
				product.upsertDeeplyVia(session);
				product.setNewBrand(136, brand -> brand.setCode("discard"));
				product.setNewBrand(135, brand -> brand.setCode("changed"));
				product.upsertDeeplyVia(session);
				assertEquals("changed", fetchCode(session, BRAND, 135));
				assertTrue(session.getEntity(BRAND, 136, attributeContentAll()).isEmpty());
				assertEquals(List.of(135), getReferencedIds(fetchProduct(session, 96), BRAND));
			});
		}

		/**
		 * Verifies keyed reference-content creation replaces the previous single link.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Replaces a single target when creating its reference content by key")
		void shouldReplaceBrandWhenCreatingReferenceWithConsumer(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				storeProduct(session, 93, 1);
				final ProductEditor product = openProduct(session, 93);
				for (int targetId : List.of(2, 3)) {
					product.editBrandReference(targetId, reference -> reference.setNote("new link"));
					product.upsertDeeplyVia(session);
					final SealedEntity stored = fetchProduct(session, 93);
					assertEquals(List.of(targetId), getReferencedIds(stored, BRAND));
					assertEquals("new link", getReference(stored, BRAND, targetId).getAttribute(NOTE));
				}
			});
		}

		/**
		 * Verifies that editing a removed target does not write it along with the owner.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Returns a detached body when removing a brand by key")
		void shouldDetachBodyWhenRemovingTargetByKey(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(BRAND, 133).setAttribute(CODE, "stored").upsertVia(session);
				session.createNewEntity(PRODUCT, 94).setReference(BRAND, 133).upsertVia(session);
				final ProductEditor product = openProduct(session, 94);
				final BrandEditor removed = product.removeBrandAndReturnBody(133);
				assertEquals(133, removed.getId());
				removed.setCode("detached");
				product.upsertDeeplyVia(session);
				assertEquals(List.of(), getReferencedIds(fetchProduct(session, 94), BRAND));
				assertEquals("stored", fetchCode(session, BRAND, 133));
				final BrandEditor attached = fetch(session, BrandEditor.class, 133);
				product.setBrand(attached);
				assertSame(attached, product.removeBrandAndReturnBody(133));
				attached.setCode("also detached");
				product.upsertDeeplyVia(session);
				assertEquals("stored", fetchCode(session, BRAND, 133));
			});
		}

		/** Verifies that the key setter keeps the target draft for the requested link. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps a staged target when setting its key or entity reference")
		void shouldKeepDraftWhenSettingItsKey(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				for (int id : List.of(191, 192)) {
					final ProductEditor product = session.createNewEntity(ProductEditor.class, id);
					product.setNewBrand(id, draft -> draft.setCode("draft"));
					if (id == 191) {
						product.setBrandId(Integer.valueOf(id));
					} else {
						product.setBrandReference(new EntityReference(BRAND, id));
					}
					product.upsertDeeplyVia(session);
					assertEquals(List.of(id), getReferencedIds(fetchProduct(session, id), BRAND));
					assertEquals("draft", fetchCode(session, BRAND, id));
				}
			});
		}

		/** Verifies that an explicitly supplied body takes over the draft's place. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Uses the supplied target body in place of its draft")
		void shouldReplaceDraftWhenSettingItsBody(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 193);
				product.setNewParameter(193, draft -> draft.setCode("draft"));
				final ParameterEditor replacement = session.createNewEntity(ParameterEditor.class, 193);
				replacement.setCode("replacement");
				product.addParameterEntity(replacement);
				product.upsertDeeplyVia(session);
				assertEquals("replacement", fetchCode(session, PARAMETER, 193));
				assertEquals(List.of(193), getReferencedIds(fetchProduct(session, 193), PARAMETERS));
			});
		}

		/** Verifies that storing a new target inside its initializer defers linking until it succeeds. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Links an independently stored target when its creation consumer succeeds")
		void shouldLinkTargetWhenItsConsumerStoresIt(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 194);
				final List<Integer> stored = new ArrayList<>(1);
				product.setNewVendorWithoutResult(vendor -> {
					vendor.setCode("stored");
					stored.add(session.upsertEntity(vendor).getPrimaryKeyOrThrowException());
					assertNull(product.getVendor());
				});
				product.upsertDeeplyVia(session);
				assertEquals(stored, getReferencedIds(fetchProduct(session, 194), VENDOR));
			});
		}

		/** Verifies that a failed initializer leaves the owner and its former draft intact. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the former draft when the consumer throws after storing its replacement")
		void shouldKeepOwnerWhenTargetConsumerThrowsAfterStoring(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 195);
				product.setNewBrand(195, draft -> draft.setCode("former"));
				assertThrows(IllegalStateException.class, () -> product.setNewBrand(196, draft -> {
					draft.setCode("stored independently");
					session.upsertEntity(draft);
					throw new IllegalStateException();
				}));
				product.upsertDeeplyVia(session);
				assertEquals(List.of(195), getReferencedIds(fetchProduct(session, 195), BRAND));
				assertEquals("former", fetchCode(session, BRAND, 195));
				assertEquals("stored independently", fetchCode(session, BRAND, 196));
			});
		}

		/** Verifies that keyed creation refuses an incompatible contract before running its consumer. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Rejects a second contract for a target already stored through keyed creation")
		void shouldRefuseDifferentContractWhenTargetWasAlreadyStored(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 196);
				product.setNewBrand(197, draft -> draft.setCode("stored"));
				product.upsertDeeplyVia(session);
				final EvitaInvalidUsageException exception = assertThrows(
					EvitaInvalidUsageException.class,
					() -> product.setNewBrandWithOtherContract(197, draft -> fail("Consumer should not run"))
				);
				assertTrue(exception.getMessage().contains(OtherBrandEditor.class.getName()));
				product.upsertDeeplyVia(session);
				assertEquals("stored", fetchCode(session, BRAND, 197));
				assertEquals(List.of(197), getReferencedIds(fetchProduct(session, 196), BRAND));
			});
		}

		/** Verifies that both scalar removal paths keep the link when its body was not fetched. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps a stored link when removing it requires an unavailable body")
		void shouldKeepLinkWhenRemovedBodyWasNotFetched(@Nonnull Evita evita) {
			final List<Consumer<ProductEditor>> removals = List.of(
				editor -> editor.removeBrandAndReturnBody(1),
				editor -> editor.removeBrandAndReturnItsBody(),
				editor -> editor.removeBrandBodyByReference(new EntityReference(BRAND, 1))
			);
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertAll(IntStream.range(0, removals.size()).mapToObj(index -> () -> {
					final int id = 200 + index;
					storeProduct(session, id, 1);
					final ProductEditor product = session.getEntity(
						SealedProduct.class, id, referenceContentAllWithAttributes()
					).orElseThrow().openForWrite();
					product.setNewBrand(210 + index, draft -> draft.setCode("still pending"));
					assertThrows(ContextMissingException.class, () -> removals.get(index).accept(product));
					product.upsertVia(session);
					assertEquals(List.of(1), getReferencedIds(fetchProduct(session, id), BRAND));
					if (index == 1) {
						product.upsertDeeplyVia(session);
						assertEquals(List.of(210 + index), getReferencedIds(fetchProduct(session, id), BRAND));
					}
				}));
			});
		}

	}

	@Nested
	@DisplayName("References to multiple entities")
	class MultipleReferencesTest {
		/**
		 * @param evita embedded engine with the reference editor dataset
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("A numeric attribute selector filters links independently of their target keys")
		void shouldFilterByNumericReferenceAttribute(@Nonnull Evita evita) {
			editProductWithParameters(evita, 930, (session, product) -> {
				assertEquals(List.of(2), product.getParameterIdsByPriority(20L));
				assertTrue(product.getParameterIdsByPriority(2L).isEmpty());
				assertEquals(1, product.getParameterByPriority(10L).getParameter());
				assertNull(product.getParameterByPriority(1L));
			});
		}

		/** @param evita embedded engine with the reference editor dataset */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Primitive alternatives select links by priority and allow an empty selection")
		void shouldFilterByPrimitivePriorities(@Nonnull Evita evita) {
			editProductWithParameters(evita, nextProductId(), (session, product) -> {
				assertEquals(List.of(2), product.getParameterIdsByPriorities(1L, 20L));
				assertTrue(product.getParameterIdsByPriorities().isEmpty());
			});
		}

		/** @param evita embedded engine with the reference editor dataset */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("An enum selector writes its name on creation and selects the stored link")
		void shouldCreateAndFindParameterByNote(@Nonnull Evita evita) {
			final SealedEntity stored = editProductWithParameters(evita, nextProductId(), (session, product) -> {
				product.linkParameterByNote(3, ParameterNote.FEATURED, link -> link.setPriority(30L));
				assertEquals(List.of(3), product.getParameterIdsByNote(ParameterNote.FEATURED));
			});
			assertEquals("FEATURED", stored.getReference(PARAMETERS, 3).orElseThrow().<String>getAttribute(NOTE));
		}

		/** @param evita embedded engine with the reference editor dataset */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Invalid null selectors identify the contract method")
		void shouldIdentifyNullReferenceSelectors(@Nonnull Evita evita) {
			editProductWithParameters(evita, nextProductId(), (session, product) -> {
				assertAll(
					() -> assertTrue(assertThrows(EvitaInvalidUsageException.class,
						() -> product.getParameterIdsByNote(null)).getMessage().contains("getParameterIdsByNote")),
					() -> assertTrue(assertThrows(EvitaInvalidUsageException.class,
						() -> product.getParameterIdsByPriorities((long[]) null))
						.getMessage().contains("getParameterIdsByPriorities")),
					() -> assertTrue(assertThrows(EvitaInvalidUsageException.class,
						() -> product.linkParameterByNote(3, null, link -> fail()))
						.getMessage().contains("linkParameterByNote"))
				);
			});
		}


		/**
		 * Verifies that an owner keeps the value written by its standalone reference editor.
		 *
		 * @param twoContracts whether to edit through an additional contract
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps a standalone reference write when the owner is written")
		void shouldKeepStandaloneReferenceWrite(boolean twoContracts, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int id = storeProductWithPriority(session);
				final ProductEditor product = openProduct(session, id);
				final SealedParameter sealed = twoContracts ? product.getSealedParameter(1) : null;
				final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
				product.linkParameter(1, link -> {
					link.setPriority(20L);
					held.set(link);
				});
				if (sealed != null) {
					sealed.setPriority(30L);
				}
				// The standalone editor carries the new value through either contract.
				held.get().setPriority(30L);
				session.upsertEntityDeeply(held.get());
				assertEquals(30L, getReference(fetchProduct(session, id), PARAMETERS, 1).<Long>getAttribute(PRIORITY));
				product.setCode("updated");
				assertEquals(30L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that reset starts with empty content and all previous contracts read the replacement.
		 *
		 * @param stored whether the original reference is already stored
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Resets reference content across contracts and on a repeated call")
		void shouldResetSharedReferenceContent(boolean stored, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product;
				if (stored) {
					final int id = session.createNewEntity(PRODUCT, nextProductId())
						.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L).setGroup(2))
						.upsertVia(session).getPrimaryKeyOrThrowException();
					product = openProduct(session, id);
				} else {
					product = session.createNewEntity(ProductEditor.class, nextProductId());
					product.linkGroupedParameter(1, link -> link.setGroup(2));
				}
				final ProductParameter previous = product.getParameter(1);
				product.resetParameter(1, link -> {
					assertNull(link.getPriority());
					assertNull(link.getParameterGroup());
					link.setPriority(20L);
				});
				product.resetParameter(1, link -> {
					assertNull(link.getPriority());
					link.setPriority(30L);
				});
				final ReferenceContract written = writeAndReadParameter(session, product, "upsertDeeplyVia");
				assertAll(
					() -> assertEquals(30L, previous.getPriority()),
					() -> assertNull(previous.getParameterGroup()),
					() -> assertEquals(30L, written.<Long>getAttribute(PRIORITY)),
					() -> assertTrue(written.getGroup().isEmpty())
				);
			});
		}

		/**
		 * Verifies that a record predicate selects by the reference's current value.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Reads the current reference in record getters and predicates")
		void shouldReadCurrentReferenceAsRecord(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final ParameterRecord original = product.getParameterRecord(1);
				product.linkParameter(1, link -> link.setPriority(15L));
				assertEquals(10L, original.priority());
				assertEquals(15L, product.getParameterRecord(1).priority());
				product.removeParameterRecords(link -> link.priority() == 10L);
				assertEquals(15L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that a record read leaves the owner's and snapshot's editors independent.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Isolates reference editors across a snapshot after a record read")
		void shouldIsolateSnapshotAfterRecordRead(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				assertEquals(10L, product.getParameterRecord(1).priority());
				final ProductEditor snapshot = (ProductEditor) product.toInstance();
				final ProductParameterEditor editor = product.getOrCreateParameter(1);
				editor.setPriority(99L);
				assertEquals(10L, snapshot.getParameter(1).getPriority());
				snapshot.getOrCreateParameter(1).setPriority(20L);
				assertEquals(99L, editor.getPriority());
			});
		}

		/**
		 * Verifies that copied references omit removed attributes and still require bodies to be fetched.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Omits removed reference attributes in copies")
		void shouldOmitRemovedReferenceAttributesInCopies(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int id = storeProductWithPriority(session);
				final ProductEditor product = session.getEntity(
					SealedProduct.class, id, referenceContentAllWithAttributes()
				).orElseThrow().openForWrite();
				final SealedParameter sealed = product.getSealedParameter(1);
				sealed.setPriority(null);
				final ProductParameterEditor separate = sealed.openForWrite();
				final ProductParameter snapshot = product.toInstance().getParameter(1);
				assertAll(
					() -> assertNull(snapshot.getPriority()),
					() -> assertNull(separate.getPriority()),
					() -> assertThrows(ContextMissingException.class, snapshot::getParameterEntity),
					() -> assertThrows(ContextMissingException.class, separate::getParameterEntity)
				);
				product.upsertVia(session);
				assertNull(openProduct(session, id).getParameter(1).getPriority());

				final ProductEditor withoutAttributes = session.getEntity(
					SealedProduct.class, id, referenceContentWithAttributes(PARAMETERS, attributeContent(NOTE))
				).orElseThrow().openForWrite();
				withoutAttributes.linkGroupedParameter(1, link -> link.setGroup(2));
				assertThrows(ContextMissingException.class, () -> withoutAttributes.getParameter(1).getPriority());
				assertThrows(
					ContextMissingException.class, () -> withoutAttributes.toInstance().getParameter(1).getPriority()
				);
			});
		}

		/**
		 * Verifies that an editor shows its own value of an attribute that was not fetched.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Reads a value written to an attribute that was not fetched")
		void shouldReadWrittenAttributeWhenItWasNotFetched(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.getEntity(
					SealedProduct.class, storeProductWithPriority(session),
					referenceContentWithAttributes(PARAMETERS, attributeContent(NOTE))
				).orElseThrow().openForWrite();
				final ProductParameterEditor editor = product.getOrCreateParameter(1);
				editor.setPriority(20L);
				assertEquals(20L, editor.getPriority());
				assertEquals(20L, product.getParameter(1).getPriority());
				assertEquals(20L, product.toInstance().getParameter(1).getPriority());
				product.upsertVia(session);
				assertEquals(20L, editor.getPriority());
			});
		}

		/**
		 * Verifies that an editor reports an attribute that was not fetched also after another change.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Reports an attribute that was not fetched after a change of the reference")
		void shouldReportAttributeThatWasNotFetchedAfterChange(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.getEntity(
					SealedProduct.class, storeProductWithPriority(session),
					referenceContentWithAttributes(PARAMETERS, attributeContent(NOTE))
				).orElseThrow().openForWrite();
				final ProductParameterEditor editor = product.getOrCreateParameter(1);
				assertThrows(ContextMissingException.class, editor::getPriority);
				editor.setParameterGroup(2);
				assertThrows(ContextMissingException.class, editor::getPriority);
			});
		}

		/**
		 * Verifies that a held contract can still read both fetched bodies after a shared edit and write.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Reads fetched reference bodies after editing and storing the reference")
		void shouldReadFetchedBodiesAfterReferenceEdit(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int id = session.createNewEntity(PRODUCT, nextProductId())
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L).setGroup(2))
					.upsertVia(session).getPrimaryKeyOrThrowException();
				final ProductEditor product = openProduct(session, id);
				final ProductParameter parameter = product.getParameter(1);
				assertEquals(2, parameter.getParameterGroupEntity().getId());
				product.linkParameter(1, link -> link.setPriority(15L));
				assertEquals(1, parameter.getParameterEntity().getId());
				assertEquals(2, parameter.getParameterGroupEntity().getId());
				product.upsertVia(session);
				assertEquals(1, parameter.getParameterEntity().getId());
				assertEquals(2, parameter.getParameterGroupEntity().getId());
			});
		}

		/**
		 * Verifies that preparing a group removal again leaves the shared reference ungrouped.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps a group removal valid across repeated deep write preparation")
		void shouldRetryDeepWriteWithGroupRemoval(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				product.linkGroupedParameter(1, link -> link.setGroup(2));
				final SealedParameter sealed = product.getSealedParameter(1);
				final ReferenceContract reference = ((SealedEntityReferenceProxy) sealed).getReference();
				sealed.withMutations(new RemoveReferenceGroupMutation(reference.getReferenceKey())).setPriority(15L);
				((SealedEntityProxy) product).getEntityBuilderWithCallback(SealedEntityProxy.Propagation.DEEP);
				final ReferenceContract written = writeAndReadParameter(session, product, "upsertDeeplyVia");
				assertTrue(written.getGroup().isEmpty());
				assertEquals(15L, written.<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that a deep write refreshes the reference read by all the owner's contracts.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Reads the written value through the owner after a deep write")
		void shouldRefreshOwnerReferenceAfterDeepWrite(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final SealedParameter sealed = product.getSealedParameter(1);
				final ProductParameterEditor separate = sealed.openForWrite();
				separate.setPriority(15L);
				product.upsertDeeplyVia(session);
				assertEquals(15L, sealed.getPriority());
				assertTrue(separate.toMutation().isEmpty());
				product.linkGroupedParameter(1, link -> link.setPriority(10L));
				assertEquals(10L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that a snapshot owns its reference state even before the first edit.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Isolates an unedited reference in both directions across a snapshot")
		void shouldIsolateUneditedReferenceInSnapshot(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				assertEquals(10L, product.getParameter(1).getPriority());
				final ProductEditor snapshot = (ProductEditor) product.toInstance();
				final ProductParameterEditor editor = product.getOrCreateParameter(1);
				editor.setPriority(99L);
				assertEquals(10L, snapshot.getParameter(1).getPriority());
				snapshot.getOrCreateParameter(1).setPriority(20L);
				assertEquals(99L, editor.getPriority());
			});
		}

		/**
		 * Verifies that a separate editor retains the fetched bodies of its source.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps fetched bodies when opening a separate editor of an edited reference")
		void shouldKeepFetchedBodiesWhenOpeningSeparateEditor(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int id = session.createNewEntity(PRODUCT, nextProductId())
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L).setGroup(2))
					.upsertVia(session).getPrimaryKeyOrThrowException();
				final SealedParameter sealed = openProduct(session, id).getSealedParameter(1);
				sealed.setPriority(15L);
				final ProductParameterEditor separate = sealed.openForWrite();
				assertEquals(15L, separate.getPriority());
				final ReferenceContract reference = ((SealedEntityReferenceProxy) separate).getReference();
				assertEquals(1, reference.getReferencedEntity().orElseThrow().getPrimaryKey());
				assertEquals(2, reference.getGroupEntity().orElseThrow().getPrimaryKey());
			});
		}

		/**
		 * Verifies that supplied mutations go to the builder shared by the compatible editor.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Applies supplied mutations to an active shared editor")
		void shouldApplySuppliedMutationsToActiveSharedEditor(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final ProductParameterEditor editor = product.getOrCreateParameter(1);
				final SealedParameter sealed = product.getSealedParameter(1);
				product.linkGroupedParameter(1, link -> link.setPriority(15L));
				final ReferenceContract reference = ((SealedEntityReferenceProxy) sealed).getReference();
				assertSame(editor, sealed.withMutations(new ReferenceAttributeMutation(
					reference.getReferenceKey(), new UpsertAttributeMutation(PRIORITY, 20L)
				)));
				assertEquals(20L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that deep writes merge changes into a newly linked reference, including after a shallow write.
		 *
		 * @param shallowFirst whether to assign the reference key in a shallow write
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Merges a separate editor of a new reference without replacing its other changes")
		void shouldMergeSeparateEditorOfNewReference(boolean shallowFirst, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, nextProductId());
				final AtomicReference<GroupedParameterEditor> held = new AtomicReference<>();
				product.linkGroupedParameter(1, link -> {
					held.set(link);
					link.setPriority(10L);
				});
				final SealedParameter sealed = product.getSealedParameter(1);
				final ReferenceContract reference = ((SealedEntityReferenceProxy) sealed).getReference();
				sealed.withMutations(new ReferenceAttributeMutation(
					reference.getReferenceKey(), new ApplyDeltaAttributeMutation<>(PRIORITY, 5L)
				));
				held.get().setGroup(2);
				if (shallowFirst) {
					final ReferenceContract shallow = writeAndReadParameter(session, product, "upsertVia");
					assertEquals(10L, shallow.<Long>getAttribute(PRIORITY));
				}
				// Preparing a write again keeps the priority at the value shown by the separate editor.
				((SealedEntityProxy) product).getEntityBuilderWithCallback(SealedEntityProxy.Propagation.DEEP);
				final ReferenceContract written = writeAndReadParameter(session, product, "upsertDeeplyVia");
				assertEquals(15L, written.<Long>getAttribute(PRIORITY));
				assertEquals(2, written.getGroup().orElseThrow().getPrimaryKey());
			});
		}

		/**
		 * Verifies that both contracts edit the new row even when neither has called a setter yet.
		 *
		 * @param way how the product is written
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(strings = {"upsertVia", "upsertDeeplyVia", "toMutation", "toInstance"})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Shares a new reference between editors before the first setter")
		void shouldShareNewReferenceBeforeFirstSetter(@Nonnull String way, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithoutParameter(session));
				final ProductParameterEditor first = product.getOrCreateParameter(1);
				product.linkGroupedParameter(1, second -> {
					second.setPriority(20L);
					second.setGroup(2);
				});
				first.setPriority(30L);
				final ReferenceContract written = writeAndReadParameter(session, product, way);
				assertAll(
					() -> assertEquals(30L, written.<Long>getAttribute(PRIORITY)),
					() -> assertEquals(2, written.getGroup().orElseThrow().getPrimaryKey())
				);
			});
		}

		/**
		 * Verifies that an adopted editor contributes its changes and continues to edit the same row.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Shares a new reference with an adopted editor")
		void shouldShareNewReferenceWithAdoptedEditor(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, nextProductId());
				final AtomicReference<GroupedParameterEditor> first = new AtomicReference<>();
				product.linkGroupedParameter(1, link -> {
					first.set(link);
					link.setGroup(2);
				});
				final ProductParameterEditor separate = product.getSealedParameter(1).openForWrite();
				separate.setPriority(15L);
				product.linkParameter(1, link -> assertSame(separate, link));
				first.get().setPriority(30L);
				assertEquals(30L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that the shallow write omits changes from an editor opened from an editable reference.
		 *
		 * @param way how the product is written
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(strings = {"upsertVia", "toMutation", "toInstance"})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps a separately opened stored reference out of shallow writes")
		void shouldKeepSeparateStoredReferenceOutOfShallowWrites(@Nonnull String way, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				product.linkGroupedParameter(1, link -> link.setGroup(2));
				final AtomicReference<SealedParameter> sealed = new AtomicReference<>();
				product.linkSealedParameter(1, sealed::set);
				sealed.get().openForWrite().setPriority(15L);

				assertEquals(10L, writeAndReadParameter(session, product, way).<Long>getAttribute(PRIORITY));
				assertEquals(
					15L, writeAndReadParameter(session, product, "upsertDeeplyVia").<Long>getAttribute(PRIORITY)
				);
			});
		}

		/**
		 * Verifies that a retained editor keeps its assigned key after a write of the owner alone.
		 *
		 * @param twoContracts whether to hand out a second editor contract before assigning the key
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the assigned reference key across a write of the owner alone")
		void shouldKeepAssignedReferenceKeyWhenOnlyOwnerChanges(boolean twoContracts, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int id = nextProductId();
				final ProductEditor product = session.createNewEntity(ProductEditor.class, id);
				final AtomicReference<RepeatedParameterEditor> held = new AtomicReference<>();
				if (twoContracts) {
					product.editGroupedRepeatedParameter(1, 10L, link -> link.setPriority(10L));
				}
				product.editRepeatedParameter(1, 10L, held::set);
				if (twoContracts) {
					product.upsertDeeplyVia(session);
				} else {
					product.upsertVia(session);
				}
				product.setCode("unrelated");
				product.upsertVia(session);
				held.get().setPriority(30L);
				if (twoContracts) {
					product.upsertDeeplyVia(session);
				} else {
					product.upsertVia(session);
				}
				final Collection<ReferenceContract> references = fetchProduct(session, id)
					.getReferences(REPEATED_PARAMETERS);
				assertEquals(1, references.size());
				assertEquals(30L, references.iterator().next().<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that typed getters read the reference as captured at the time of the snapshot.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Freezes the edited reference in a typed snapshot")
		void shouldFreezeEditedReferenceInTypedSnapshot(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int id = session.createNewEntity(PRODUCT, nextProductId())
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L).setGroup(2))
					.upsertVia(session).getPrimaryKeyOrThrowException();
				final ProductEditor product = openProduct(session, id);
				assertEquals(10L, product.getParameter(1).getPriority());
				final ProductParameterEditor held = product.getOrCreateParameter(1);
				held.setPriority(15L);
				final Product snapshot = product.toInstance();
				final ProductParameter parameter = snapshot.getParameter(1);
				assertEquals(15L, parameter.getPriority());
				held.setPriority(30L);
				assertEquals(15L, snapshot.getParameter(1).getPriority());
				final ReferenceContract reference = ((SealedEntityReferenceProxy) parameter).getReference();
				assertEquals(1, reference.getReferencedEntity().orElseThrow().getPrimaryKey());
				assertEquals(2, reference.getGroupEntity().orElseThrow().getPrimaryKey());
			});
		}

		/**
		 * Verifies that reverting a change restores the stored reference across all contracts.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the stored value when another contract restores it")
		void shouldKeepStoredValueWhenAnotherContractRestoresIt(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final ProductParameterEditor first = product.getOrCreateParameter(1);
				first.setPriority(20L);
				product.linkGroupedParameter(1, second -> {
					second.setPriority(30L);
					second.setPriority(10L);
				});
				assertEquals(10L, first.getPriority());
				assertEquals(10L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that another contract can replace a pending removal, including one copied from a separate editor.
		 *
		 * @param separate whether the owner adopts the removal from a separately opened editor
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Stores the priority set through another contract after a removal")
		void shouldStorePriorityWhenAnotherContractReplacesRemoval(boolean separate, @Nonnull Evita evita) {
			final int id = evita.updateCatalog(TEST_CATALOG, session -> {
				final int productId = storeProductWithPriority(session);
				final ProductEditor product = openProduct(session, productId);
				final SealedParameter first = product.getSealedParameter(1);
				assertEquals(10L, first.getPriority());
				if (separate) {
					final ProductParameterEditor editor = first.openForWrite();
					editor.setPriority(null);
					assertEquals(10L, first.getPriority());
					product.linkParameter(1, link -> assertSame(editor, link));
				} else {
					first.setPriority(null);
				}
				assertNull(first.getPriority());
				product.linkGroupedParameter(1, second -> second.setPriority(30L));
				assertEquals(30L, first.getPriority());
				product.upsertVia(session);
				return productId;
			});
			evita.queryCatalog(TEST_CATALOG, session -> {
				final ReferenceContract stored = fetchProduct(session, id).getReference(PARAMETERS, 1).orElseThrow();
				assertEquals(30L, stored.<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that pending changes join the owner on adoption and remain editable through another contract.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Stores pending changes when the owner adopts an editor")
		void shouldStorePendingChangesWhenOwnerAdoptsEditor(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final ProductParameterEditor separate = product.getSealedParameter(1).openForWrite();
				separate.setPriority(15L);
				product.linkParameter(1, link -> assertSame(separate, link));
				assertEquals(15L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
				product.linkGroupedParameter(1, link -> link.setPriority(30L));
				assertEquals(30L, separate.getPriority());
				assertEquals(30L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that the owner includes a change made through an editor that the consumer has handed out. The
		 * predicate reads the reference through another contract than the consumer edits it.
		 *
		 * @param way how the owner is written
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(strings = {"upsertVia", "toMutation", "toInstance"})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Includes the change of a held editor in the write of the owner")
		void shouldIncludeChangeOfHeldEditorWhenOwnerIsWritten(@Nonnull String way, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int productId = storeProductWithPriority(session);
				final ProductEditor product = openProduct(session, productId);
				final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
				product.editParameter(1, ref -> ref.getPriority() == 10L, held::set);
				held.get().setPriority(15L);
				assertEquals(15L, writeAndReadParameter(session, product, way).<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that two contracts of one reference write its attribute in the order of the calls.
		 *
		 * @param way how the owner is written
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(strings = {"upsertVia", "upsertDeeplyVia", "toMutation", "toInstance"})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the later write of an attribute changed through two contracts")
		void shouldKeepLaterWriteWhenTwoContractsChangeSameAttribute(@Nonnull String way, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				for (final boolean storedReference : List.of(true, false)) {
					for (final boolean firstContractWritesLast : List.of(true, false)) {
						final ProductEditor product = openProduct(
							session,
							storedReference ? storeProductWithPriority(session) : storeProductWithoutParameter(session)
						);
						final AtomicReference<ProductParameterEditor> first = new AtomicReference<>();
						final AtomicReference<GroupedParameterEditor> second = new AtomicReference<>();
						product.linkParameter(1, first::set);
						product.linkGroupedParameter(1, second::set);
						if (firstContractWritesLast) {
							second.get().setPriority(20L);
							first.get().setPriority(30L);
						} else {
							first.get().setPriority(20L);
							second.get().setPriority(30L);
						}
						assertEquals(
							30L, writeAndReadParameter(session, product, way).<Long>getAttribute(PRIORITY),
							"stored: " + storedReference + ", first contract last: " + firstContractWritesLast
						);
					}
				}
			});
		}

		/**
		 * Verifies that a held editor does not replace a value that the consumer of another contract wrote after it.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the write of a consumer over an earlier write of a held editor")
		void shouldKeepWriteOfConsumerWhenHeldEditorWroteEarlier(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
				product.linkParameter(1, held::set);
				held.get().setPriority(20L);
				product.linkGroupedParameter(1, link -> link.setPriority(30L));
				assertEquals(30L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that contracts changing different parts of one reference do not drop each other's changes.
		 *
		 * @param way how the owner is written
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(strings = {"upsertVia", "upsertDeeplyVia", "toMutation", "toInstance"})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the changes of both contracts of one reference")
		void shouldKeepBothChangesWhenTwoContractsChangeDifferentParts(@Nonnull String way, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				for (final ProductEditor product : openProductsInEachState(session)) {
					product.linkParameter(1, link -> link.setPriority(20L));
					product.linkGroupedParameter(1, link -> link.setGroup(2));
					final ReferenceContract written = writeAndReadParameter(session, product, way);
					assertEquals(20L, written.<Long>getAttribute(PRIORITY));
					assertEquals(2, written.getGroup().orElseThrow().getPrimaryKey());
				}
			});
		}

		/**
		 * Verifies that an editor opened from the reference itself is written with the owner only by the deep write,
		 * even when another contract of the same reference is written with the owner.
		 *
		 * @param way how the owner is written
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(strings = {"upsertVia", "upsertDeeplyVia", "toMutation", "toInstance"})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Leaves a separately opened editor out of the write of the owner alone")
		void shouldLeaveOutSeparatelyOpenedEditorWhenOwnerIsWritten(@Nonnull String way, @Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final boolean deep = "upsertDeeplyVia".equals(way);
				for (final ProductEditor product : openProductsInEachState(session)) {
					product.linkGroupedParameter(1, link -> {
						link.setPriority(10L);
						link.setGroup(2);
					});
					final ProductParameterEditor separate = product.getSealedParameter(1).openForWrite();
					assertEquals(10L, separate.getPriority());
					separate.setPriority(15L);
					final ReferenceContract written = writeAndReadParameter(session, product, way);
					assertEquals(2, written.getGroup().orElseThrow().getPrimaryKey());
					assertEquals(deep ? 15L : 10L, written.<Long>getAttribute(PRIORITY));
					assertEquals(!deep, separate.toMutation().isPresent());
				}
			});
		}

		/**
		 * Verifies that the write of the owner alone stores the change of a held editor, but not the group that the
		 * editor has created.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Leaves a group created by a held editor to the deep write of the owner")
		void shouldLeaveCreatedGroupToDeepWriteWhenHeldEditorCreatesIt(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int vendorCount = session.getEntityCollectionSize(VENDOR);
				final int productId = nextProductId();
				session.createNewEntity(PRODUCT, productId)
					.setOrUpdateReference(REPEATED_PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 10L))
					.upsertVia(session);
				final ProductEditor product = openProduct(session, productId);
				// the predicate reads the reference through another contract
				product.removeRepeatedParameters(ref -> ref.getPriority() == 99L);
				final AtomicReference<RepeatedParameterEditor> held = new AtomicReference<>();
				product.editRepeatedParameter(1, 10L, held::set);
				held.get().getOrCreateVendorGroup().setCode("created");
				held.get().setPriority(15L);

				product.upsertVia(session);
				final ReferenceContract shallow = fetchProduct(session, productId).getReferences(REPEATED_PARAMETERS)
					.iterator().next();
				assertEquals(15L, shallow.<Long>getAttribute(PRIORITY));
				assertTrue(shallow.getGroup().isEmpty());
				assertEquals(vendorCount, session.getEntityCollectionSize(VENDOR));

				product.upsertDeeplyVia(session);
				final ReferenceContract deep = fetchProduct(session, productId).getReferences(REPEATED_PARAMETERS)
					.iterator().next();
				assertEquals("created", fetchCode(session, VENDOR, deep.getGroup().orElseThrow().getPrimaryKey()));
				assertEquals(vendorCount + 1, session.getEntityCollectionSize(VENDOR));
			});
		}

		/**
		 * Verifies that a separately opened editor joins the owner once the owner hands it out.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Includes a separately opened editor after the owner has handed it out")
		void shouldIncludeSeparatelyOpenedEditorWhenOwnerHandsItOut(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				final ProductParameterEditor separate = product.getSealedParameter(1).openForWrite();
				product.linkParameter(1, link -> assertSame(separate, link));
				separate.setPriority(15L);
				assertEquals(15L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that the write of the owner settles the changes of all editors of the reference, so no later write
		 * repeats them.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Does not repeat the stored change of a held editor")
		void shouldNotRepeatChangeOfHeldEditorWhenOwnerIsStoredAgain(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int productId = storeProductWithPriority(session);
				final ProductEditor product = openProduct(session, productId);
				final AtomicReference<ProductParameterEditor> first = new AtomicReference<>();
				final AtomicReference<GroupedParameterEditor> second = new AtomicReference<>();
				product.linkParameter(1, first::set);
				product.linkGroupedParameter(1, second::set);
				second.get().setPriority(15L);
				product.upsertVia(session);
				assertEquals(Optional.empty(), product.toMutation());

				first.get().setPriority(20L);
				product.upsertVia(session);
				product.setCode("unrelated");
				product.upsertVia(session);
				assertEquals(20L, getReference(fetchProduct(session, productId), PARAMETERS, 1)
					.<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that a reference read as a record does not stand in the way of its editor.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Stores the change of a reference that was also read as a record")
		void shouldStoreChangeWhenReferenceWasReadAsRecord(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, storeProductWithPriority(session));
				assertEquals(new ParameterRecord(1, 10L), product.getParameterRecord(1));
				product.linkParameter(1, link -> link.setPriority(15L));
				assertEquals(15L, writeAndReadParameter(session, product, "upsertVia").<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that also the write of the owner alone passes its failure on to every editor of the reference.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Refuses a held reference editor after an owner write rolled back")
		void shouldRefuseHeldEditorWhenShallowOwnerWriteRolledBack(@Nonnull Evita evita) {
			final int productId = nextProductId();
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, productId)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L)).upsertVia(session);
			});
			final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, productId);
				product.editParameter(1, ref -> true, held::set);
				held.get().setPriority(15L);
				product.upsertVia(session);
				session.setRollbackOnly();
			}));
			assertThrows(EvitaInvalidUsageException.class, () -> held.get().toMutation());
		}

		/**
		 * Verifies that the owner passes the failure of its transaction on to the editors of its references.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Refuses a held reference editor after a deep owner write rolled back")
		void shouldRefuseReferenceEditorWhenOwnerWriteRolledBack(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 901)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L)).upsertVia(session);
			});
			final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, 901);
				product.editParameter(1, ref -> true, link -> {
					link.setPriority(15L);
					held.set(link);
				});
				product.upsertDeeplyVia(session);
				session.setRollbackOnly();
			}));
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductParameterEditor link = held.get();
				link.setPriority(20L);
				assertEquals(20L, link.getPriority());
				assertAll(
					() -> assertThrows(EvitaInvalidUsageException.class, () -> session.upsertEntityDeeply(link)),
					() -> assertThrows(EvitaInvalidUsageException.class, () -> link.upsertVia(session)),
					() -> assertThrows(EvitaInvalidUsageException.class, link::toMutation)
				);
				assertEquals(10L, getReference(fetchProduct(session, 901), PARAMETERS, 1).<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that the failure of a reference editor stored on its own reaches the owner, which was not stored.
		 * The owner would otherwise be stored without the change of the reference.
		 *
		 * @param changedInConsumer whether the reference is changed in the consumer, so the owner knows the change
		 * @param evita the embedded engine
		 */
		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Refuses the owner after its reference editor was stored on its own and rolled back")
		void shouldRefuseOwnerWhenItsReferenceEditorWasRolledBack(boolean changedInConsumer, @Nonnull Evita evita) {
			final int productId = changedInConsumer ? 903 : 904;
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, productId)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L)).upsertVia(session);
			});
			final AtomicReference<ProductEditor> owner = new AtomicReference<>();
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = openProduct(session, productId);
				final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
				product.editParameter(1, ref -> true, link -> {
					if (changedInConsumer) {
						link.setPriority(15L);
					}
					held.set(link);
				});
				held.get().setPriority(15L);
				session.upsertEntityDeeply(held.get());
				assertEquals(
					15L, getReference(fetchProduct(session, productId), PARAMETERS, 1).<Long>getAttribute(PRIORITY)
				);
				owner.set(product);
				session.setRollbackOnly();
			}));
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = owner.get();
				product.setCode("retried");
				assertAll(
					() -> assertThrows(EvitaInvalidUsageException.class, () -> product.upsertDeeplyVia(session)),
					() -> assertThrows(EvitaInvalidUsageException.class, () -> product.upsertVia(session)),
					() -> assertThrows(EvitaInvalidUsageException.class, product::toMutation)
				);
				assertNotNull(product.toInstance());
				final SealedEntity stored = fetchProduct(session, productId);
				assertNull(stored.getAttribute(CODE));
				assertEquals(10L, getReference(stored, PARAMETERS, 1).<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that an editor does not hand out an empty mutation in place of its lost changes.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Refuses the mutation of an editor whose write rolled back")
		void shouldRefuseMutationWhenWriteRolledBack(@Nonnull Evita evita) {
			final AtomicReference<ProductEditor> saved = new AtomicReference<>();
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 905);
				product.setCode("lost");
				product.upsertVia(session);
				saved.set(product);
				session.setRollbackOnly();
			}));
			assertThrows(EvitaInvalidUsageException.class, saved.get()::toMutation);
			assertNotNull(saved.get().toInstance());
		}

		/**
		 * Verifies that an editor stored on its own keeps its changes pending, so a retry stores them.
		 *
		 * @param evita the embedded engine
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Replays a standalone reference editor's pending changes after rollback")
		void shouldReplayStandaloneReferenceEditorWhenWriteRollsBack(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 902)
					.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L)).upsertVia(session);
			});
			final AtomicReference<ProductParameterEditor> held = new AtomicReference<>();
			assertThrows(RollbackException.class, () -> evita.updateCatalog(TEST_CATALOG, session -> {
				openProduct(session, 902).editParameter(1, ref -> true, link -> {
					link.setPriority(15L);
					link.upsertVia(session);
					held.set(link);
				});
				assertEquals(15L, getReference(fetchProduct(session, 902), PARAMETERS, 1).<Long>getAttribute(PRIORITY));
				session.setRollbackOnly();
			}));
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertEquals(10L, getReference(fetchProduct(session, 902), PARAMETERS, 1).<Long>getAttribute(PRIORITY));
				held.get().upsertVia(session);
				assertEquals(15L, getReference(fetchProduct(session, 902), PARAMETERS, 1).<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Verifies that the builder exposes the same reference rows on both sides of the write.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the builder reference rows across an upsert with a filtered and paged fetch")
		void shouldKeepBuilderReferencesAcrossUpsertWithFilteredPage(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 229)
					.setReference(PARAMETERS, 1)
					.setReference(PARAMETERS, 2)
					.setReference(PARAMETERS, 3)
					.upsertVia(session);
				final ProductEditor editor = session.getEntity(
					SealedProduct.class, 229, attributeContentAll(),
					referenceContentWithAttributes(PARAMETERS, filterBy(entityPrimaryKeyInSet(1, 2)), page(1, 1))
				).orElseThrow().openForWrite();
				final SealedEntityProxy proxy = (SealedEntityProxy) editor;
				editor.removeParameterByKey(1);
				final Collection<ReferenceContract> before = List.copyOf(proxy.entity().getReferences(PARAMETERS));
				editor.upsertVia(session);
				assertEquals(before, List.copyOf(proxy.entity().getReferences(PARAMETERS)));
			});
		}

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
		/**
		 * Verifies one-argument predicate removals remain available without a method-level instruction.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Removes references by predicate or attribute without a removal annotation")
		void shouldRemoveWhenOnlyAPredicateOrReferenceAttributeIsSupplied(@Nonnull Evita evita) {
			assertAll(
				() -> assertEquals(List.of(2), getReferencedIds(editProductWithParameters(
					evita, 176, (session, editor) -> editor.removeMatchingParameter(ref -> ref.getParameter() == 1)
				), PARAMETERS)),
				() -> assertEquals(List.of(1), getReferencedIds(editProductWithParameters(
					evita, 182, (session, editor) -> editor.removeParameterWithPriority(20L)
				), PARAMETERS))
			);
		}

		/**
		 * Verifies that a consumer combined with a key and a predicate edits the reference despite the annotation.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Edits the matching reference when a method with a removal annotation accepts a consumer")
		void shouldEditWhenRemovalAnnotationAppearsOnAConsumerMethod(@Nonnull Evita evita) {
			final SealedEntity product = editProductWithParameters(evita, 178, (session, editor) ->
				editor.editParameter(1, ref -> ref.getPriority() == 10L, ref -> ref.setPriority(40L)));
			assertEquals(40L, getReference(product, PARAMETERS, 1).<Long>getAttribute(PRIORITY));
		}

		/**
		 * Verifies zero counts have the same type as positive counts for the supported numeric results.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Returns typed counts when removing matching or absent references")
		void shouldReturnTypedCountsWhenRemovalIsEmpty(@Nonnull Evita evita) {
			assertAll(
				() -> editProductWithParameters(evita, 179, (session, editor) -> {
					final EntityReferenceContract target = new EntityReference(PARAMETER, 1);
					assertEquals(1L, editor.removeParameterCount(target));
					assertEquals(0L, editor.removeParameterCount(target));
				}),
				() -> editProductWithParameters(evita, 180, (session, editor) -> {
					assertEquals(2L, editor.clearAndCountParameters());
					assertEquals(0L, editor.clearAndCountParameters());
				}),
				() -> editProductWithParameters(evita, 181, (session, editor) -> {
					assertEquals((short) 2, editor.clearAndCountParametersAsShort());
					assertEquals((short) 0, editor.clearAndCountParametersAsShort());
				})
			);
		}

		/** Verifies replacement preserves the contents of the retained reference. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Replaces references and keeps attributes and group of retained targets")
		void shouldKeepReferenceContentWhenReplacingTargets(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 151, (session, editor) -> editor.setParametersByPrimaryKeys(1, 3, 3)
			);
			assertEquals(List.of(1, 3), getReferencedIds(product, PARAMETERS));
			final ReferenceContract retained = getReference(product, PARAMETERS, 1);
			assertEquals(10L, retained.<Long>getAttribute(PRIORITY));
			assertEquals(1, retained.getGroup().orElseThrow().getPrimaryKey());
		}

		/** Verifies that an empty bulk setter clears the selected reference. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Clears references when given an empty collection")
		void shouldClearReferencesWhenGivenAnEmptyCollection(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 152, (session, editor) -> editor.setParametersFromKeys(List.of())
			);
			assertEquals(List.of(), getReferencedIds(product, PARAMETERS));
		}

		/** Verifies that both containers of entity references replace the stored targets. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Replaces references from arrays and lists of entity references")
		void shouldReplaceReferencesWhenGivenEntityReferences(Evita evita) {
			final EntityReference first = new EntityReference(PARAMETER, 1);
			final EntityReference third = new EntityReference(PARAMETER, 3);
			assertAll(
				() -> assertEquals(List.of(1, 3), getReferencedIds(editProductWithParameters(
					evita, 153, (session, editor) -> editor.setParametersFromReferences(first, third)
				), PARAMETERS)),
				() -> assertEquals(List.of(1, 3), getReferencedIds(editProductWithParameters(
					evita, 154, (session, editor) -> editor.setParametersFromReferences(List.of(first, third))
				), PARAMETERS))
			);
		}

		/** Verifies that a bad element leaves the reference builder untouched. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Validates every target before changing references")
		void shouldKeepReferencesWhenABulkTargetIsNull(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 155, (session, editor) -> assertThrows(
					NullPointerException.class,
					() -> editor.setParametersAsEntities(fetch(session, Parameter.class, 3), null)
				)
			);
			assertEquals(List.of(1, 2), getReferencedIds(product, PARAMETERS));
		}

		/** Verifies that a replacement requires the original references to be available. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Requires reference content even when the replacement is empty")
		void shouldRequireReferenceContentWhenClearingReferences(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 156).setReference(PARAMETERS, 1).upsertVia(session);
				final ProductEditor editor = session.getEntity(SealedProduct.class, 156, attributeContentAll())
					.orElseThrow().openForWrite();
				assertThrows(ContextMissingException.class, () -> editor.setParametersFromKeys(List.of()));
			});
		}

		/** Verifies that adding an entity keeps the existing reference content. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps reference content when the referenced entity is added again")
		void shouldKeepReferenceContentWhenAddingAnEntityAgain(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 157, (session, editor) -> editor.addParameterEntity(fetch(session, Parameter.class, 1))
			);
			final ReferenceContract reference = getReference(product, PARAMETERS, 1);
			assertEquals(10L, reference.<Long>getAttribute(PRIORITY));
			assertEquals(1, reference.getGroup().orElseThrow().getPrimaryKey());
		}

		/**
		 * Verifies a single entity reference leaves an existing target's reference content intact.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps reference content when setting an entity reference to an existing target")
		void shouldKeepReferenceContentWhenSettingAnExistingEntityReference(@Nonnull Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 173, (session, editor) -> {
					editor.addParameterReference(new EntityReference(PARAMETER, 1));
					editor.addParameterReference(new EntityReference(PARAMETER, 3));
				}
			);
			final ReferenceContract reference = getReference(product, PARAMETERS, 1);
			assertAll(
				() -> assertEquals(List.of(1, 2, 3), getReferencedIds(product, PARAMETERS)),
				() -> assertEquals(10L, reference.<Long>getAttribute(PRIORITY)),
				() -> assertEquals(1, reference.getGroup().orElseThrow().getPrimaryKey())
			);
		}

		/** Verifies that a predicate-based update leaves missing references alone. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Skips a missing reference when the update only matches existing references")
		void shouldSkipMissingReferenceWhenUpdatingByAttribute(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 158, (session, editor) -> editor.updateParameterOfPriority(3, 5L, ref -> fail())
			);
			assertEquals(List.of(1, 2), getReferencedIds(product, PARAMETERS));
		}

		/** Verifies removal ignores keys without a matching reference. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Removes references supplied as entities, entity references and collections of keys")
		void shouldRemoveOnlyReferencesMatchingSuppliedTargets(Evita evita) {
			assertAll(
				() -> assertEquals(List.of(2), getReferencedIds(editProductWithParameters(
					evita, 159, (session, editor) -> editor.removeParameterEntity(fetch(session, Parameter.class, 1))
				), PARAMETERS)),
				() -> assertEquals(List.of(2), getReferencedIds(editProductWithParameters(
					evita, 160, (session, editor) -> editor.removeParametersFromKeys(List.of(1, 3))
				), PARAMETERS)),
				() -> assertEquals(List.of(2), getReferencedIds(editProductWithParameters(
					evita, 161, (session, editor) -> editor.removeParametersFromReferences(
						new EntityReference(PARAMETER, 1), new EntityReference(PARAMETER, 3)
					)
				), PARAMETERS))
			);
		}

		/** Verifies removal can return the keys or reference bodies in the declared container. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Returns removed references and keys as sets and arrays")
		void shouldReturnRemovedKeysAndBodiesInDeclaredContainers(Evita evita) {
			final List<Consumer<ProductEditor>> removals = List.of(
				editor -> assertEquals(Set.of(1, 2), editor.removeParameterKeySet()),
				editor -> assertArrayEquals(new int[] {1, 2}, editor.removeParameterKeyArray()),
				editor -> assertEquals(Set.of(10L, 20L), editor.removeParameterBodySet().stream()
					.map(ProductParameter::getPriority).collect(Collectors.toSet())),
				editor -> assertEquals(List.of(10L, 20L), List.of(editor.removeParameterBodyArray()).stream()
					.map(ProductParameter::getPriority).toList())
			);
			assertAll(IntStream.range(0, removals.size()).mapToObj(index -> () -> {
				final Consumer<ProductEditor> remove = removals.get(index);
				assertEquals(List.of(), getReferencedIds(editProductWithParameters(
					evita, 162 + index, (session, editor) -> remove.accept(editor)
				), PARAMETERS));
			}));
		}

		/**
		 * Verifies that list and collection results use the declared numeric type for removed keys.
		 *
		 * @param evita the evitaDB instance
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Returns removed keys as longs in both lists and collections")
		void shouldReturnLongKeysWhenRemovingReferencesIntoListsAndCollections(@Nonnull Evita evita) {
			assertAll(
				() -> assertEquals(List.of(), getReferencedIds(editProductWithParameters(
					evita, 174, (session, editor) -> assertEquals(List.of(1L, 2L), editor.removeParameterKeyList())
				), PARAMETERS)),
				() -> assertEquals(List.of(), getReferencedIds(editProductWithParameters(
					evita, 175,
					(session, editor) -> assertEquals(List.of(1L, 2L), editor.removeParameterKeyCollection())
				), PARAMETERS))
			);
		}

		/** Verifies a boolean result reports whether anything was removed. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Returns true only when at least one reference was removed")
		void shouldReportWhetherClearingRemovedAnyReference(Evita evita) {
			final SealedEntity product = editProductWithParameters(evita, 166, (session, editor) -> {
				assertTrue(editor.clearParameters());
				assertFalse(editor.clearParameters());
			});
			assertEquals(List.of(), getReferencedIds(product, PARAMETERS));
		}

		/** Verifies that a reference of another type cannot leave a partial replacement. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the original references when a later target is of the wrong type")
		void shouldKeepReferencesWhenABulkTargetHasTheWrongType(Evita evita) {
			final SealedEntity product = editProductWithParameters(
				evita, 171, (session, editor) -> assertThrows(EvitaInvalidUsageException.class,
					() -> editor.setParametersFromReferences(
						new EntityReference(PARAMETER, 3), new EntityReference(BRAND, 4)
					)
				)
			);
			assertEquals(List.of(1, 2), getReferencedIds(product, PARAMETERS));
		}

		/** Verifies bulk setters keep their established semantics for duplicate-enabled cardinality. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps repeated references when a bulk unique-target setter is called")
		void shouldKeepRepeatedReferencesWhenUsingBulkSetter(Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 172)
					.setOrUpdateReference(REPEATED_PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 1L))
					.setOrUpdateReference(REPEATED_PARAMETERS, 1, ref -> false, ref -> ref.setAttribute(PRIORITY, 2L))
					.upsertVia(session);
				final ProductEditor editor = openProduct(session, 172);
				editor.setRepeatedParameters();
				assertThrows(ReferenceAllowsDuplicatesException.class, () -> editor.setRepeatedParameters(2));
				editor.upsertVia(session);
				assertEquals(List.of(1, 1), getReferencedIds(fetchProduct(session, 172), REPEATED_PARAMETERS));
			});
		}

		/** Verifies that a scalar entity reference uses the duplicate-enabled builder's refusal. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Rejects an entity reference setter when the reference allows duplicate links")
		void shouldRefuseEntityReferenceWhenDuplicatesAreAllowed(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 204);
				product.editRepeatedParameter(1, 10L, link -> {});
				assertThrows(ReferenceAllowsDuplicatesException.class,
					() -> product.setRepeatedParameterReference(new EntityReference(PARAMETER, 1)));
			});
		}

		/** Verifies that a held duplicate link can be edited after the first write assigns its key. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Edits an assigned duplicate link on successive upserts")
		void shouldWriteSeveralChangesWhenLinkKeyWasAssigned(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 205);
				final List<ProductParameterEditor> held = new ArrayList<>(1);
				product.editRepeatedParameter(1, 10L, held::add);
				product.editRepeatedParameter(1, 20L, link -> {});
				product.upsertVia(session);
				held.getFirst().setPriority(30L);
				product.upsertVia(session);
				assertEquals(Set.of(20L, 30L), fetchProduct(session, 205).getReferences(REPEATED_PARAMETERS)
					.stream().map(link -> link.<Long>getAttribute(PRIORITY)).collect(Collectors.toSet()));
			});
		}

		/** Verifies draft ownership survives the assignment of internal keys to two duplicate links. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Retains only the remaining duplicate link's group after keys are assigned")
		void shouldKeepGroupWithItsLinkWhenDuplicateKeysAreAssigned(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int groupCount = session.getEntityCollectionSize(VENDOR);
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 206);
				final List<VendorEditor> groups = new ArrayList<>(2);
				for (long priority : List.of(10L, 20L)) {
					product.editRepeatedParameter(1, priority, link -> {
						final VendorEditor group = link.getOrCreateVendorGroup();
						group.setCode("group " + priority);
						groups.add(group);
					});
				}
				assertNotSame(groups.get(0), groups.get(1));
				product.upsertVia(session);
				product.removeRepeatedParameters(link -> link.getPriority() == 10L);
				product.editRepeatedParameter(1, 20L, link -> assertSame(groups.get(1), link.getOrCreateVendorGroup()));
				product.upsertDeeplyVia(session);
				final ReferenceContract link = fetchProduct(session, 206).getReferences(REPEATED_PARAMETERS)
					.iterator().next();
				assertEquals(20L, link.getAttribute(PRIORITY, Long.class));
				assertEquals("group 20", fetchCode(session, VENDOR, link.getGroup().orElseThrow().getPrimaryKey()));
				assertEquals(groupCount + 1, session.getEntityCollectionSize(VENDOR));
			});
		}

		/** Verifies that replacing or removing links affects just the drafts selected by the operation. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Retains only the staged targets selected by the requested link changes")
		void shouldDiscardOnlyDraftsWhoseLinksAreRemoved(@Nonnull Evita evita) {
			final List<Consumer<ProductEditor>> changes = List.of(
				editor -> editor.setParametersByPrimaryKeys(220),
				editor -> editor.removeParameterByKey(222),
				editor -> editor.removeParametersFromReferences(new EntityReference(PARAMETER, 224)),
				editor -> editor.removeParametersFromKeys(List.of(226)),
				editor -> {
					editor.addParameter(1);
					editor.removeParametersAndReturnTheirIds(link -> true);
				}
			);
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertAll(IntStream.range(0, changes.size()).mapToObj(index -> () -> {
					final int id = 220 + index;
					final int first = 220 + index * 2;
					final ProductEditor product = session.createNewEntity(ProductEditor.class, id);
					product.setNewParameter(first, draft -> draft.setCode("first"));
					product.setNewParameter(first + 1, draft -> draft.setCode("second"));
					changes.get(index).accept(product);
					product.upsertDeeplyVia(session);
					assertEquals(index == 4 ? List.of(first, first + 1) : List.of(index == 0 ? first : first + 1),
						getReferencedIds(fetchProduct(session, id), PARAMETERS));
					if (index < 4) {
						assertTrue(session.getEntity(PARAMETER, index == 0 ? first + 1 : first).isEmpty());
					}
				}));
			});
		}

		/** Verifies that clearing a reference drops drafts whose generated keys are still unknown. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Clears pending generated targets from a many-valued reference")
		void shouldDiscardGeneratedDraftWhenClearingManyLinks(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final int count = session.getEntityCollectionSize(VENDOR);
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 225);
				product.setNewSupplier(draft -> draft.setCode("discarded"));
				product.clearSuppliers();
				product.upsertDeeplyVia(session);
				assertEquals(count, session.getEntityCollectionSize(VENDOR));
				assertEquals(List.of(), getReferencedIds(fetchProduct(session, 225), SUPPLIERS));
			});
		}

		/** Verifies that a missing body prevents deletion of every selected link, including fetched ones. */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps all matched links when a body-returning collection removal cannot resolve every result")
		void shouldKeepAllLinksWhenAnyRemovedBodyIsUnavailable(@Nonnull Evita evita) {
			final List<Consumer<ProductEditor>> removals = List.of(
				ProductEditor::removeParameterTargets,
				ProductEditor::removeParameterTargetSet,
				editor -> editor.removeParameterTargetArray(List.of(1, 2)),
				editor -> editor.removeMatchingParameterTargets(link -> true)
			);
			evita.updateCatalog(TEST_CATALOG, session -> {
				assertAll(IntStream.range(0, removals.size()).mapToObj(index -> () -> {
					final int id = 230 + index;
					session.createNewEntity(PRODUCT, id).setReference(PARAMETERS, 1).upsertVia(session);
					final ProductEditor product = openProduct(session, id);
					product.addParameter(2);
					assertThrows(ContextMissingException.class, () -> removals.get(index).accept(product));
					product.upsertDeeplyVia(session);
					assertEquals(List.of(1, 2), getReferencedIds(fetchProduct(session, id), PARAMETERS));
				}));
			});
		}

		/**
		 * Removes only links whose target and predicate both match.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps other targets when the predicate also matches them")
		void shouldKeepOtherTargetsWhenRemovingAnEntityMatchingPredicate(@Nonnull Evita evita) {
			final SealedEntity product = editProductWithParameters(evita, 250, (session, editor) ->
				editor.removeParameter(session.getEntity(Parameter.class, 1).orElseThrow(), link -> true)
			);
			assertEquals(List.of(2), getReferencedIds(product, PARAMETERS));
			assertEquals(20L, product.getReference(PARAMETERS, 2).orElseThrow().<Long>getAttribute(PRIORITY));
			final SealedEntity predicateFirst = editProductWithParameters(evita, 255, (session, editor) ->
				editor.removeParameter(link -> true, session.getEntity(Parameter.class, 1).orElseThrow())
			);
			assertEquals(List.of(2), getReferencedIds(predicateFirst, PARAMETERS));
		}

		/**
		 * A target and an attribute value jointly select the links to remove.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps other targets with the same reference attribute")
		void shouldKeepOtherTargetsWhenRemovingByEntityAndAttribute(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 301)
					.setReference(PARAMETERS, 1, link -> link.setAttribute(PRIORITY, 10L))
					.setReference(PARAMETERS, 2, link -> link.setAttribute(PRIORITY, 10L))
					.upsertVia(session);
				final ProductEditor product = openProduct(session, 301);
				product.removeParameter(session.getEntity(Parameter.class, 1).orElseThrow(), 10L);
				product.upsertVia(session);
				final SealedEntity stored = fetchProduct(session, 301);
				assertEquals(List.of(2), getReferencedIds(stored, PARAMETERS));
				assertEquals(10L, stored.getReference(PARAMETERS, 2).orElseThrow().<Long>getAttribute(PRIORITY));
			});
		}

		/**
		 * Rejects competing primary-key selectors before removing a link.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Rejects a removal with two independent target keys")
		void shouldKeepLinksWhenRemovalHasTwoTargetKeys(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.createNewEntity(PRODUCT, 308).setReference(PARAMETERS, 1)
					.setReference(PARAMETERS, 2).upsertVia(session);
				assertThrows(EvitaInvalidUsageException.class, () -> {
					final AmbiguousRemovalEditor editor = session.getEntity(
						AmbiguousRemovalEditor.class, 308, referenceContentAll()
					).orElseThrow();
					editor.removeParametersByBothKeys(1, 2);
					editor.upsertVia(session);
				});
				assertEquals(List.of(1, 2), getReferencedIds(fetchProduct(session, 308), PARAMETERS));
			});
		}

		/**
		 * Numeric setters capture the key of a draft already held by the owner.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps staged target keys when linking by number")
		void shouldKeepDraftKeyWhenLinkedByNumber(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				for (final int key : List.of(302, 304)) {
					final ProductEditor product = session.createNewEntity(ProductEditor.class, key);
					final AtomicReference<ParameterEditor> staged = new AtomicReference<>();
					product.setNewParameter(key, staged::set);
					if (key == 302) {
						product.addParameter(key);
					} else {
						product.setParametersByPrimaryKeys(key, 1);
					}
					staged.get().setId(key);
					assertThrows(EvitaInvalidUsageException.class, () -> staged.get().setId(key + 1));
					product.upsertDeeplyVia(session);
					assertTrue(session.getEntity(PARAMETER, key).isPresent());
					assertTrue(session.getEntity(PARAMETER, key + 1).isEmpty());
					assertEquals(key == 302 ? Set.of(key) : Set.of(1, key),
						Set.copyOf(getReferencedIds(fetchProduct(session, key), PARAMETERS)));
				}
			});
		}

		/**
		 * Removes a staged target whose link has been added to the owner.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Discards the staged target of a link removed by a predicate")
		void shouldDiscardOnlyDraftWhoseLinkMatchedPredicate(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 251);
				product.setNewParameter(251, draft -> draft.setCode("first"));
				product.setNewParameter(252, draft -> draft.setCode("second"));
				product.addParameter(251);
				assertEquals(List.of(251), List.copyOf(product.removeParametersAndReturnTheirIds(link -> true)));
				product.upsertDeeplyVia(session);
				assertTrue(session.getEntity(PARAMETER, 251).isEmpty());
				assertTrue(session.getEntity(PARAMETER, 252).isPresent());
				assertEquals(List.of(252), getReferencedIds(fetchProduct(session, 251), PARAMETERS));
			});
		}

		/**
		 * A target draft accepts its final key before the owner captures it.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps the key of a linked target draft")
		void shouldKeepKeyWhenDraftIsLinkedAsTarget(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ParameterEditor draft = session.createNewEntity(ParameterEditor.class, 1);
				draft.setCode("draft");
				draft.setId(253);
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 252);
				product.addParameterEntity(draft);
				draft.setId(253);
				final EvitaInvalidUsageException error =
					assertThrows(EvitaInvalidUsageException.class, () -> draft.setId(1));
				assertTrue(error.getMessage().contains(PARAMETER));
				assertTrue(error.getMessage().contains("253"));
				product.upsertDeeplyVia(session);
				assertEquals("draft", fetchCode(session, PARAMETER, 253));
				assertEquals(List.of(253), getReferencedIds(fetchProduct(session, 252), PARAMETERS));
			});
		}

		/**
		 * Stores the owner link while the supplied target is still a draft.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Stores the target link on a shallow owner upsert")
		void shouldStoreTargetLinkWhenOnlyOwnerIsUpserted(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ParameterEditor draft = session.createNewEntity(ParameterEditor.class, 255);
				final ProductEditor product = session.createNewEntity(ProductEditor.class, 256);
				product.addParameterEntity(draft);
				product.upsertVia(session);
				assertEquals(List.of(255), getReferencedIds(fetchProduct(session, 256), PARAMETERS));
				assertTrue(session.getEntity(PARAMETER, 255).isEmpty());
			});
		}

		/**
		 * Clears one attachment while another owner still needs the same draft.
		 *
		 * @param evita the database
		 */
		@Test
		@UseDataSet(REFERENCE_EDITOR_DATA_SET)
		@DisplayName("Keeps a draft that another owner still links")
		void shouldKeepSharedDraftWhenOneOwnerClearsItsLink(@Nonnull Evita evita) {
			evita.updateCatalog(TEST_CATALOG, session -> {
				final ParameterEditor draft = session.createNewEntity(ParameterEditor.class, 254);
				draft.setCode("shared");
				final ProductEditor first = session.createNewEntity(ProductEditor.class, 253);
				final ProductEditor second = session.createNewEntity(ProductEditor.class, 254);
				first.addParameterEntity(draft);
				second.addParameterEntity(draft);
				first.removeParameterByKey(254);
				second.upsertDeeplyVia(session);
				first.upsertDeeplyVia(session);
				assertEquals("shared", fetchCode(session, PARAMETER, 254));
				assertEquals(List.of(), getReferencedIds(fetchProduct(session, 253), PARAMETERS));
				assertEquals(List.of(254), getReferencedIds(fetchProduct(session, 254), PARAMETERS));
			});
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
	 * Returns the key of a product that no test has used.
	 *
	 * @return the primary key
	 */
	private static int nextProductId() {
		return PRODUCT_SEQUENCE.incrementAndGet();
	}

	/**
	 * Stores a product with one parameter of the priority 10.
	 *
	 * @param session the session to write to
	 * @return the primary key of the product
	 */
	private static int storeProductWithPriority(@Nonnull EvitaSessionContract session) {
		return session.createNewEntity(PRODUCT, nextProductId())
			.setReference(PARAMETERS, 1, ref -> ref.setAttribute(PRIORITY, 10L))
			.upsertVia(session).getPrimaryKeyOrThrowException();
	}

	/**
	 * Stores a product without any parameter.
	 *
	 * @param session the session to write to
	 * @return the primary key of the product
	 */
	private static int storeProductWithoutParameter(@Nonnull EvitaSessionContract session) {
		return session.createNewEntity(PRODUCT, nextProductId()).upsertVia(session).getPrimaryKeyOrThrowException();
	}

	/**
	 * Opens a product whose first parameter is stored with the priority 10, a stored product without it and a product
	 * that is not stored yet.
	 *
	 * @param session the session to write to
	 * @return the editors of the products
	 */
	@Nonnull
	private static List<ProductEditor> openProductsInEachState(@Nonnull EvitaSessionContract session) {
		return List.of(
			openProduct(session, storeProductWithPriority(session)),
			openProduct(session, storeProductWithoutParameter(session)),
			session.createNewEntity(ProductEditor.class, nextProductId())
		);
	}

	/**
	 * Writes the product in the requested way and reads its first parameter from the result.
	 *
	 * @param session the session to write to
	 * @param product the editor to write
	 * @param way the name of the method of the editor
	 * @return the reference to the first parameter
	 */
	@Nonnull
	private static ReferenceContract writeAndReadParameter(
		@Nonnull EvitaSessionContract session, @Nonnull ProductEditor product, @Nonnull String way
	) {
		final EntityContract written = switch (way) {
			case "upsertVia" -> fetchProduct(session, product.upsertVia(session).getPrimaryKeyOrThrowException());
			case "upsertDeeplyVia" -> fetchProduct(
				session, product.upsertDeeplyVia(session).getLast().getPrimaryKeyOrThrowException()
			);
			case "toMutation" -> fetchProduct(
				session, session.upsertEntity(product.toMutation().orElseThrow()).getPrimaryKeyOrThrowException()
			);
			case "toInstance" -> ((SealedEntityProxy) product.toInstance()).entity();
			default -> throw new IllegalArgumentException("Unknown way: " + way);
		};
		return written.getReference(PARAMETERS, 1).orElseThrow();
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

	/** An independent write contract for the same brand entity. */
	@EntityRef(BRAND)
	public interface OtherBrandEditor extends Serializable {
	}

	/** Editor of a parameter target. */
	public interface ParameterEditor extends Parameter {
		/**
		 * Assigns the draft's final key.
		 *
		 * @param id the key to store
		 */
		@PrimaryKeyRef
		void setId(int id);

		/**
		 * Sets the parameter code.
		 *
		 * @param code the new code
		 */
		@AttributeRef(CODE)
		void setCode(@Nonnull String code);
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

	/** Group of a product parameter. */
	@EntityRef(PARAMETER_GROUP)
	public interface ParameterGroup extends Parameter {
	}

	/**
	 * Reference from the product to the parameter.
	 */
	public interface ProductParameter extends Serializable {

		/**
		 * Returns the fetched parameter.
		 *
		 * @return the parameter body
		 */
		@ReferencedEntity
		Parameter getParameterEntity() throws ContextMissingException;

		/**
		 * Returns the fetched parameter group.
		 *
		 * @return the group body when assigned
		 */
		@ReferencedEntityGroup
		ParameterGroup getParameterGroupEntity() throws ContextMissingException;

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
		Long getPriority() throws ContextMissingException;

		/**
		 * Returns the primary key of the group the reference belongs to.
		 *
		 * @return the primary key of the group, or null when there is none
		 */
		@ReferencedEntityGroup
		@Nullable
		Integer getParameterGroup();
	}

	/** Editable reference content used by a keyed reference consumer. */
	public interface BrandReferenceEditor extends Serializable {

		/**
		 * Updates the note on the reference.
		 *
		 * @param note the new note
		 */
		@AttributeRef(NOTE)
		void setNote(@Nonnull String note);
	}

	/** Editable reference content used by the parameter update tests. */
	public interface ProductParameterEditor extends ProductParameter, InstanceEditor<ProductParameter> {

		/**
		 * Updates the priority on the reference.
		 *
		 * @param priority the new priority, or null to remove it
		 */
		void setPriority(@Nullable Long priority);

		/**
		 * Puts the reference into a group.
		 *
		 * @param groupId the primary key of the group
		 */
		@ReferencedEntityGroup
		void setParameterGroup(int groupId);
	}

	/**
	 * A link read as plain data.
	 *
	 * @param parameter the primary key of the parameter
	 * @param priority the priority of the parameter in the product
	 */
	public record ParameterRecord(
		@ReferencedEntity int parameter,
		@AttributeRef(PRIORITY) @Nullable Long priority
	) implements Serializable {
	}

	/** A link that opens an editor of its own. */
	public interface SealedParameter
		extends ProductParameter, SealedInstance<ProductParameter, ProductParameterEditor> {
		/**
		 * Sets the priority through the contract that can open a separate editor.
		 *
		 * @param priority the priority to set
		 */
		void setPriority(@Nullable Long priority);
	}

	/** Another contract that edits the same link as {@link ProductParameterEditor}. */
	public interface GroupedParameterEditor extends Serializable {

		/**
		 * Returns the primary key of the referenced parameter.
		 *
		 * @return the primary key of the parameter
		 */
		@ReferencedEntity
		int getParameter();

		/**
		 * Updates the priority on the reference.
		 *
		 * @param priority the new priority
		 */
		@AttributeRef(PRIORITY)
		void setPriority(@Nonnull Long priority);

		/**
		 * Puts the reference into a group.
		 *
		 * @param groupId the primary key of the group
		 */
		@ReferencedEntityGroup
		void setGroup(int groupId);
	}

	/** Editor of a duplicate link with a generated group. */
	public interface RepeatedParameterEditor extends ProductParameterEditor {

		/**
		 * Gets or creates the group for this link.
		 *
		 * @return the group editor
		 */
		@ReferencedEntityGroup
		@CreateWhenMissing
		@Nonnull
		VendorEditor getOrCreateVendorGroup();
	}

	/** Note stored as a string on the parameter link. */
	public enum ParameterNote { FEATURED }

	/**
	 * Read contract of the product.
	 */
	@EntityRef(PRODUCT)
	public interface Product extends EntityClassifier {
		/**
		 * @param priority priority on the link
		 * @return matching target keys in reference order
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		List<Integer> getParameterIdsByPriority(@AttributeRef(PRIORITY) long priority);

		/**
		 * @param priorities alternative priorities on the link
		 * @return matching target keys in reference order
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		List<Integer> getParameterIdsByPriorities(@AttributeRef(PRIORITY) @Nonnull long... priorities);

		/**
		 * @param note note on the link
		 * @return matching target keys in reference order
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		List<Integer> getParameterIdsByNote(@AttributeRef(NOTE) @Nonnull ParameterNote note);


		/**
		 * @param priority priority on the link
		 * @return the matching link or null when absent
		 */
		@ReferenceRef(PARAMETERS)
		@Nullable
		ProductParameter getParameterByPriority(@AttributeRef(PRIORITY) long priority);


		/**
		 * Returns the brand of the product.
		 *
		 * @return the brand, or null when there is none
		 */
		@ReferenceRef(BRAND)
		@Nullable
		Brand getBrand();

		/**
		 * Returns the parameter link.
		 *
		 * @param id the target key
		 * @return the link
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		ProductParameter getParameter(int id);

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

	/** Contract whose removal arguments do not identify a unique selector. */
	@EntityRef(PRODUCT)
	public interface AmbiguousRemovalEditor extends ProductEditor {
		/**
		 * Attempts a removal with two independent target selectors.
		 *
		 * @param first the first target key
		 * @param second the second target key
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParametersByBothKeys(int first, int second);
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

		/**
		 * Sets the targets from keys.
		 *
		 * @param keys the target keys
		 */
		@ReferenceRef(PARAMETERS)
		void setParametersFromKeys(@Nonnull List<Integer> keys);

		/**
		 * Sets the targets from an array of entity references.
		 *
		 * @param targets the targets
		 */
		@ReferenceRef(PARAMETERS)
		void setParametersFromReferences(@Nonnull EntityReferenceContract... targets);

		/**
		 * Sets the targets from a list of entity references.
		 *
		 * @param targets the targets
		 */
		@ReferenceRef(PARAMETERS)
		void setParametersFromReferences(@Nonnull List<EntityReferenceContract> targets);

		/**
		 * Adds the target.
		 *
		 * @param target the entity to reference
		 */
		@ReferenceRef(PARAMETERS)
		void addParameterEntity(@Nonnull Parameter target);

		/**
		 * Removes matching links to the supplied target.
		 *
		 * @param target the selected target
		 * @param filter selects links to that target
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParameter(@Nonnull Parameter target, @Nonnull Predicate<ProductParameter> filter);

		/**
		 * Removes links to the selected target with the given priority.
		 *
		 * @param target the selected target
		 * @param priority the priority to match
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParameter(@Nonnull Parameter target, @AttributeRef(PRIORITY) long priority);

		/**
		 * Removes matching links to the supplied target.
		 *
		 * @param filter selects links to that target
		 * @param target the selected target
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParameter(@Nonnull Predicate<ProductParameter> filter, @Nonnull Parameter target);

		/**
		 * Adds a reference to the target.
		 *
		 * @param target the entity reference to add
		 */
		@ReferenceRef(PARAMETERS)
		void addParameterReference(@Nonnull EntityReferenceContract target);

		/**
		 * Updates a reference matching the given key and priority.
		 *
		 * @param key target primary key
		 * @param priority priority to match
		 * @param consumer consumes the matching reference
		 */
		@ReferenceRef(PARAMETERS)
		void updateParameterOfPriority(
			int key, @AttributeRef(PRIORITY) Long priority, @Nonnull Consumer<ProductParameter> consumer
		);

		/**
		 * Removes a reference to the given entity.
		 *
		 * @param target the target entity
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParameterEntity(@Nonnull Parameter target);

		/**
		 * Removes references to the given keys.
		 *
		 * @param keys the target keys
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParametersFromKeys(@Nonnull List<Integer> keys);

		/**
		 * Removes references to the given entity references.
		 *
		 * @param targets the targets
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParametersFromReferences(@Nonnull EntityReferenceContract... targets);

		/**
		 * Removes all references.
		 *
		 * @return the removed keys as a set
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Set<Integer> removeParameterKeySet();

		/**
		 * Removes all references.
		 *
		 * @return the removed keys as a list of longs
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		List<Long> removeParameterKeyList();

		/**
		 * Removes all references.
		 *
		 * @return the removed keys as a collection of longs
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Collection<Long> removeParameterKeyCollection();

		/**
		 * Removes all references.
		 *
		 * @return the removed keys as an array
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		int[] removeParameterKeyArray();

		/**
		 * Removes all references.
		 *
		 * @return the removed references as a set
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Set<ProductParameter> removeParameterBodySet();

		/**
		 * Removes all references.
		 *
		 * @return the removed references as an array
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		ProductParameter[] removeParameterBodyArray();

		/**
		 * Clears all references.
		 *
		 * @return whether anything was removed
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		boolean clearParameters();
		/**
		 * Creates or edits a vendor to which the product refers.
		 *
		 * @return the vendor editor
		 */
		@ReferenceRef(VENDOR)
		@CreateWhenMissing
		@Nonnull
		VendorEditor getOrCreateVendor();

		/**
		 * Replaces the brand with an entity created under a specific key.
		 *
		 * @param brandId the key to assign
		 * @param consumer sets up the brand
		 */
		@ReferenceRef(BRAND)
		void setNewBrand(int brandId, @CreateWhenMissing @Nonnull Consumer<BrandEditor> consumer);

		/**
		 * Reads the current vendor body.
		 *
		 * @return the vendor, or null when there is none
		 */
		@ReferenceRef(VENDOR)
		@Nullable
		Vendor getVendor();

		/** Removes the current vendor link. */
		@ReferenceRef(VENDOR)
		@RemoveWhenExists
		void clearVendor();

		/**
		 * Replaces the vendor link.
		 *
		 * @param id the new vendor key
		 */
		@ReferenceRef(VENDOR)
		void setVendorId(int id);

		/**
		 * Removes a brand link by key.
		 *
		 * @param id the key to remove
		 */
		@ReferenceRef(BRAND)
		@RemoveWhenExists
		void removeBrand(int id);

		/**
		 * Removes a brand link by key and returns its target.
		 *
		 * @param id the key to remove
		 * @return the removed target body, or null when absent
		 */
		@ReferenceRef(BRAND)
		@RemoveWhenExists
		@Nullable
		BrandEditor removeBrandAndReturnBody(int id);

		/**
		 * Creates a brand through another contract.
		 *
		 * @param id the brand key
		 * @param edit initializes the brand
		 */
		@ReferenceRef(BRAND)
		void setNewBrandWithOtherContract(int id, @CreateWhenMissing @Nonnull Consumer<OtherBrandEditor> edit);

		/**
		 * Removes a brand link by entity reference and returns the body.
		 *
		 * @param target the brand reference
		 * @return the removed brand, or null when absent
		 */
		@ReferenceRef(BRAND)
		@RemoveWhenExists
		@Nullable
		BrandEditor removeBrandBodyByReference(@Nonnull EntityReferenceContract target);

		/**
		 * Creates a parameter and links it.
		 *
		 * @param id the parameter key
		 * @param edit initializes the parameter
		 */
		@ReferenceRef(PARAMETERS)
		void setNewParameter(int id, @CreateWhenMissing @Nonnull Consumer<ParameterEditor> edit);

		/**
		 * Removes a parameter link.
		 *
		 * @param id the parameter key
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void removeParameterByKey(int id);

		/**
		 * Creates a supplier with a generated key.
		 *
		 * @param edit initializes the supplier
		 */
		@ReferenceRef(SUPPLIERS)
		void setNewSupplier(@CreateWhenMissing @Nonnull Consumer<VendorEditor> edit);

		/** Clears all supplier links. */
		@ReferenceRef(SUPPLIERS)
		@RemoveWhenExists
		void clearSuppliers();

		/**
		 * Sets a repeated parameter by entity reference.
		 *
		 * @param target the target to set
		 */
		@ReferenceRef(REPEATED_PARAMETERS)
		void setRepeatedParameterReference(@Nonnull EntityReferenceContract target);

		/**
		 * Edits a repeated parameter selected by key and priority.
		 *
		 * @param id the parameter key
		 * @param priority the representative priority
		 * @param edit updates the selected link
		 */
		@ReferenceRef(REPEATED_PARAMETERS)
		@CreateWhenMissing
		void editRepeatedParameter(
			int id, @AttributeRef(PRIORITY) long priority, @Nonnull Consumer<RepeatedParameterEditor> edit
		);

		/**
		 * Edits a duplicate link through a second contract.
		 *
		 * @param id the target key
		 * @param priority the priority identifying the link
		 * @param consumer edits the link
		 */
		@ReferenceRef(REPEATED_PARAMETERS)
		@CreateWhenMissing
		void editGroupedRepeatedParameter(
			int id, @AttributeRef(PRIORITY) long priority, @Nonnull Consumer<GroupedParameterEditor> consumer
		);

		/**
		 * Removes duplicate links selected by a predicate.
		 *
		 * @param predicate selects the links
		 */
		@ReferenceRef(REPEATED_PARAMETERS)
		@RemoveWhenExists
		void removeRepeatedParameters(@Nonnull Predicate<ProductParameter> predicate);

		/**
		 * Removes all parameters.
		 *
		 * @return the removed targets
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		List<ParameterEditor> removeParameterTargets();

		/**
		 * Removes all parameters.
		 *
		 * @return the removed targets
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Set<ParameterEditor> removeParameterTargetSet();

		/**
		 * Removes parameters by key.
		 *
		 * @param keys the keys to remove
		 * @return the removed targets
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		ParameterEditor[] removeParameterTargetArray(@Nonnull List<Integer> keys);

		/**
		 * Removes links selected by a predicate.
		 *
		 * @param predicate selects the links
		 * @return the removed targets
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Collection<ParameterEditor> removeMatchingParameterTargets(@Nonnull Predicate<ProductParameter> predicate);

		/**
		 * Creates or edits the brand link through its content editor.
		 *
		 * @param id the target key
		 * @param consumer sets up reference content
		 */
		@ReferenceRef(BRAND)
		@CreateWhenMissing
		void editBrandReference(int id, @Nonnull Consumer<BrandReferenceEditor> consumer);

		/**
		 * Removes references selected by a predicate.
		 *
		 * @param predicate selects the reference to remove
		 */
		@ReferenceRef(PARAMETERS)
		void removeMatchingParameter(@Nonnull Predicate<ProductParameter> predicate);

		/**
		 * Removes references with a specific priority.
		 *
		 * @param priority the priority to match
		 */
		@ReferenceRef(PARAMETERS)
		void removeParameterWithPriority(@AttributeRef(PRIORITY) long priority);

		/**
		 * Returns a parameter link as plain data.
		 *
		 * @param id the target key
		 * @return the link
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		ParameterRecord getParameterRecord(int id);

		/**
		 * Removes links selected by their record values.
		 *
		 * @param predicate selects matching links
		 */
		@ReferenceRef(PARAMETERS)
		void removeParameterRecords(@Nonnull Predicate<ParameterRecord> predicate);

		/**
		 * Replaces the content of a parameter link.
		 *
		 * @param id the target key
		 * @param consumer sets the replacement content
		 */
		@ReferenceRef(PARAMETERS)
		@ResetWhenExists
		void resetParameter(int id, @Nonnull Consumer<ProductParameterEditor> consumer);

		/**
		 * Returns a parameter link that can be opened separately.
		 *
		 * @param id the target key
		 * @return the link
		 */
		@ReferenceRef(PARAMETERS)
		@Nonnull
		SealedParameter getSealedParameter(int id);

		/**
		 * Gets or creates a parameter editor.
		 *
		 * @param id the target key
		 * @return the editor
		 */
		@ReferenceRef(PARAMETERS)
		@CreateWhenMissing
		@Nonnull
		ProductParameterEditor getOrCreateParameter(int id);

		/**
		 * Hands out an editable parameter link that can open a separate editor.
		 *
		 * @param id the target key
		 * @param consumer consumes the link
		 */
		@ReferenceRef(PARAMETERS)
		@CreateWhenMissing
		void linkSealedParameter(int id, @Nonnull Consumer<SealedParameter> consumer);

		/**
		 * Edits a parameter link and creates it when there is none.
		 *
		 * @param id the target key
		 * @param consumer edits reference content
		 */
		@ReferenceRef(PARAMETERS)
		@CreateWhenMissing
		void linkParameter(int id, @Nonnull Consumer<ProductParameterEditor> consumer);

		/**
		 * @param id target key
		 * @param note note to match or assign to the new link
		 * @param consumer edits the link
		 */
		@ReferenceRef(PARAMETERS)
		@CreateWhenMissing
		void linkParameterByNote(
			int id, @AttributeRef(NOTE) @Nonnull ParameterNote note, @Nonnull Consumer<ProductParameterEditor> consumer
		);


		/**
		 * Does the same through another contract.
		 *
		 * @param id the target key
		 * @param consumer edits reference content
		 */
		@ReferenceRef(PARAMETERS)
		@CreateWhenMissing
		void linkGroupedParameter(int id, @Nonnull Consumer<GroupedParameterEditor> consumer);

		/**
		 * Updates a parameter link selected by key and predicate.
		 *
		 * @param id the target key
		 * @param predicate selects a reference with this key
		 * @param consumer edits reference content
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		void editParameter(
			int id,
			@Nonnull Predicate<ProductParameter> predicate,
			@Nonnull Consumer<ProductParameterEditor> consumer
		);

		/**
		 * Removes links to the supplied target.
		 *
		 * @param target the entity to unlink
		 * @return the number of links removed
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		long removeParameterCount(@Nonnull EntityReferenceContract target);

		/**
		 * Clears the parameter links.
		 *
		 * @return the number of links removed
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		@Nonnull
		Long clearAndCountParameters();

		/**
		 * Clears the parameter links.
		 *
		 * @return the number of links removed
		 */
		@ReferenceRef(PARAMETERS)
		@RemoveWhenExists
		short clearAndCountParametersAsShort();

		/**
		 * Invokes a bulk unique-target setter on a reference that allows duplicates.
		 *
		 * @param keys the supplied targets
		 */
		@ReferenceRef(REPEATED_PARAMETERS)
		void setRepeatedParameters(int... keys);

	}
}
