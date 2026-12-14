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

package io.evitadb.api.functional.reference;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.functional.schema.CatalogUnpublishableBarrierAssertions;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static io.evitadb.test.Entities.BRAND;
import static io.evitadb.test.Entities.CATEGORY;
import static io.evitadb.test.Entities.PRODUCT;
import static io.evitadb.test.Entities.STORE;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that each entity schema can declare only one reflection of a given source reference.
 */
@DisplayName("Reflected reference schema conflicts")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceSchemaConflictFunctionalTest implements EvitaTestSupport {

	/**
	 * The source reference on the product schema.
	 */
	private static final String CATEGORIES = "categories";
	/**
	 * The initial reflected reference on the category schema.
	 */
	private static final String PRODUCTS = "products";
	/**
	 * The reflection of the brand's categories reference on the category schema.
	 */
	private static final String BRANDS = "brands";
	/**
	 * The alternate name used when declaring or renaming a reflection.
	 */
	private static final String PRODUCTS_RENAMED = "productsRenamed";
	/**
	 * The reflection of the category's own categories reference on the category schema.
	 */
	private static final String REFERENCING_CATEGORIES = "referencingCategories";

	/**
	 * The storage paths belonging to this test's catalog.
	 */
	private TestPaths paths;
	/**
	 * The engine holding this test's catalog.
	 */
	private Evita evita;

	/**
	 * Builds an inherited reflection of an entity's categories with the given name and optional description.
	 */
	@Nonnull
	private static CreateReflectedReferenceSchemaMutation createReflection(
		@Nonnull String name, @Nonnull String sourceEntityType, @Nullable String description
	) {
		return new CreateReflectedReferenceSchemaMutation(
			name, description, null, null, sourceEntityType, CATEGORIES, null,
			AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
		);
	}

	/**
	 * Reads the three fixture schemas from the given session and checks their collection names.
	 */
	@Nonnull
	private static Map<String, EntitySchemaContract> readCollectionSchemas(@Nonnull EvitaSessionContract session) {
		assertEquals(Set.of(PRODUCT, BRAND, CATEGORY), session.getAllEntityTypes());
		return Map.of(
			PRODUCT, session.getEntitySchemaOrThrowException(PRODUCT),
			BRAND, session.getEntitySchemaOrThrowException(BRAND),
			CATEGORY, session.getEntitySchemaOrThrowException(CATEGORY)
		);
	}

	/**
	 * Compares versions and reference definitions since rebinding a reference can keep the same schema version.
	 */
	private static void assertCollectionSchemasUnchanged(
		@Nonnull Map<String, EntitySchemaContract> before,
		@Nonnull Map<String, EntitySchemaContract> after
	) {
		before.forEach((name, schema) -> {
			assertEquals(schema.version(), after.get(name).version(), name);
			assertEquals(schema.getReferences(), after.get(name).getReferences(), name);
		});
	}

	/**
	 * Verifies that the named reference of the schema reflects the categories reference of the given source entity.
	 */
	private static void assertReflectsCategoriesOf(
		@Nonnull EntitySchemaContract schema,
		@Nonnull String reflectionName,
		@Nonnull String sourceEntityType
	) {
		final ReflectedReferenceSchemaContract reflection = assertInstanceOf(
			ReflectedReferenceSchemaContract.class, schema.getReferenceOrThrowException(reflectionName)
		);
		assertEquals(sourceEntityType, reflection.getReferencedEntityType(), reflectionName);
		assertEquals(CATEGORIES, reflection.getReflectedReferenceName(), reflectionName);
	}

	/**
	 * Publishes the two source references and their reflections in a warming-up catalog.
	 */
	@BeforeEach
	void setUp() {
		this.paths = createTestPaths("ReflectedReferenceSchemaConflict");
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.defineCatalog(TEST_CATALOG);
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.defineEntitySchema(PRODUCT)
				.withReferenceToEntity(
					CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFiltering()
				)
				.updateVia(session);
			session.defineEntitySchema(BRAND)
				.withReferenceToEntity(
					CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFiltering()
				)
				.updateVia(session);
			session.defineEntitySchema(CATEGORY)
				.withReflectedReferenceToEntity(PRODUCTS, PRODUCT, CATEGORIES)
				.withReflectedReferenceToEntity(BRANDS, BRAND, CATEGORIES)
				.updateVia(session);
		});
	}

	/**
	 * Moves the published fixture to transactional mode.
	 */
	private void goLive() {
		this.evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
	}

	/**
	 * Publishes a categories reference on the category schema and its reflection on that same schema, so the category
	 * schema reflects one of its own references next to the product and brand reflections.
	 */
	private void publishCategoryReflectingItself() {
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
				.withReferenceToEntity(
					CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE,
					whichIs -> whichIs.indexedForFiltering()
				)
				.updateVia(session);
			session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
				.withReflectedReferenceToEntity(REFERENCING_CATEGORIES, CATEGORY, CATEGORIES)
				.updateVia(session);
		});
	}

	/**
	 * Closes the engine and removes the test's catalog files.
	 */
	@AfterEach
	void tearDown() {
		if (this.evita != null && this.evita.isActive()) {
			this.evita.close();
		}
		cleanupTestPaths(this.paths);
	}

	/**
	 * Reads the category schema in a new session, so it shows what the last update published.
	 */
	@Nonnull
	private EntitySchemaContract readCategorySchema() {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntitySchemaOrThrowException(CATEGORY);
		});
	}

	/**
	 * Reads the published schemas of the fixture and verifies that all three collection names are present.
	 */
	@Nonnull
	private Map<String, EntitySchemaContract> readCollectionSchemas() {
		return this.evita.queryCatalog(TEST_CATALOG, session -> {
			return readCollectionSchemas(session);
		});
	}

	/**
	 * Opens a fresh engine on the fixture's storage so later reads use the published schema.
	 */
	private void reopenCatalog() {
		this.evita.close();
		this.evita = new Evita(newTestEvitaConfigurationBuilder(this.paths).build());
		this.evita.waitUntilFullyInitialized();
	}

	/**
	 * Verifies that an update is refused with the expected schema error and leaves all three published schemas
	 * unchanged, in a warming-up catalog also after the catalog is reopened.
	 */
	private void assertRefused(
		@Nonnull String expectedMessage,
		@Nonnull Consumer<EvitaSessionContract> update,
		boolean warmingUp
	) {
		final Map<String, EntitySchemaContract> before = readCollectionSchemas();
		assertAll(
			() -> assertEquals(
				expectedMessage,
				assertThrows(
					InvalidSchemaMutationException.class, () -> this.evita.updateCatalog(TEST_CATALOG, update)
				).getMessage()
			),
			() -> {
				assertCollectionSchemasUnchanged(before, readCollectionSchemas());
				if (warmingUp) {
					reopenCatalog();
					assertCollectionSchemasUnchanged(before, readCollectionSchemas());
				}
			}
		);
	}

	/**
	 * Covers duplicate creation through the builder and through raw entity schema mutations.
	 */
	@Nested
	@DisplayName("Adding a second reflection to the same entity")
	class DuplicateReflection {

		/**
		 * Moves the fixture to transactional mode so the creation refusals run against a live catalog.
		 */
		@BeforeEach
		void goLiveBeforeUpdate() {
			goLive();
		}

		/**
		 * Exercises the schema builder's creation path with a second name for the same source.
		 */
		@Test
		@DisplayName("should refuse a second reflection in the schema builder")
		void shouldRefuseSecondReflectionInBuilder() {
			assertRefused(
				"Reflected reference `productsRenamed` cannot be created because `products` " +
					"already reflects `PRODUCT.categories`.",
				session -> session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
					.withReflectedReferenceToEntity(PRODUCTS, PRODUCT, CATEGORIES)
					.withReflectedReferenceToEntity(PRODUCTS_RENAMED, PRODUCT, CATEGORIES)
					.updateVia(session),
				false
			);
		}

		/**
		 * Exercises direct submission of a create mutation for a source the entity already reflects.
		 */
		@Test
		@DisplayName("should refuse a raw create mutation for an already reflected source")
		void shouldRefuseSecondReflectionInRawMutation() {
			assertRefused(
				"Reflected reference `productsRenamed` cannot be created because `products` " +
					"already reflects `PRODUCT.categories`.",
				session -> session.updateEntitySchema(
					new ModifyEntitySchemaMutation(CATEGORY, createReflection(PRODUCTS_RENAMED, PRODUCT, null))
				),
				false
			);
		}

		/**
		 * Verifies that a create mutation sees the new name produced by a preceding rename in the same update.
		 */
		@Test
		@DisplayName("should refuse recreation of the old name after renaming its reflection in the same update")
		void shouldRefuseRecreationAfterRenameInSameUpdate() {
			assertRefused(
				"Reflected reference `products` cannot be created because `productsRenamed` " +
					"already reflects `PRODUCT.categories`.",
				session -> session.updateEntitySchema(
					new ModifyEntitySchemaMutation(
						CATEGORY,
						new ModifyReferenceSchemaNameMutation(PRODUCTS, PRODUCTS_RENAMED),
						createReflection(PRODUCTS, PRODUCT, null)
					)
				),
				false
			);
		}
	}

	/**
	 * Covers collisions introduced by renaming or replacing an entire collection.
	 */
	@Nested
	@DisplayName("Retargeting reflections after a collection change")
	class CollectionChange {

		/**
		 * Verifies that the product collection cannot be replaced by the brand collection, which takes over the product
		 * name: the brand reflection would be retargeted onto `PRODUCT.categories`, the source the product reflection
		 * already reflects.
		 */
		@ParameterizedTest(name = "warming up: {0}")
		@ValueSource(booleans = {false, true})
		@DisplayName("should refuse replacing a collection when its reflections would collide")
		void shouldRefuseReplacingCollectionWithReflectedSource(boolean warmingUp) {
			if (!warmingUp) {
				goLive();
			}
			assertRefused(
				"Reflected reference `brands` cannot be retargeted because `products` " +
					"already reflects `PRODUCT.categories`.",
				session -> session.replaceCollection(PRODUCT, BRAND),
				warmingUp
			);
		}

		/**
		 * Verifies that renaming to a free entity name can collide with a reflection declared earlier in the session.
		 */
		@Test
		@DisplayName("should refuse renaming a collection when its reflection would collide with a pending reflection")
		void shouldRefuseRenamingCollectionWithPendingReflection() {
			goLive();
			assertRefused(
				"Reflected reference `brands` cannot be retargeted because `storeProducts` " +
					"already reflects `STORE.categories`.",
				session -> {
					session.updateEntitySchema(
						new ModifyEntitySchemaMutation(CATEGORY, createReflection("storeProducts", STORE, null))
					);
					session.renameCollection(BRAND, STORE);
				},
				false
			);
		}

		/**
		 * Checks the rename refusal in the warm-up session and the published fixture after the catalog is reopened.
		 */
		@Test
		@DisplayName("should preserve the catalog when a warm-up rename conflicts with a pending reflection")
		void shouldPreserveCatalogWhenWarmUpRenameConflictsWithPendingReflection() {
			final Map<String, EntitySchemaContract> published = readCollectionSchemas();
			final Evita runningEvita = ReflectedReferenceSchemaConflictFunctionalTest.this.evita;
			final InvalidSchemaMutationException closeRefusal =
				CatalogUnpublishableBarrierAssertions.assertRefusalRaisesTheBarrier(
					runningEvita, TEST_CATALOG, InvalidSchemaMutationException.class,
					() -> runningEvita.updateCatalog(TEST_CATALOG, session -> {
						assertEquals(CatalogState.WARMING_UP, session.getCatalogState());
						session.updateEntitySchema(
							new ModifyEntitySchemaMutation(CATEGORY, createReflection("storeProducts", STORE, null))
						);
						final Map<String, EntitySchemaContract> beforeRename = readCollectionSchemas(session);
						final InvalidSchemaMutationException renameRefusal = assertThrows(
							InvalidSchemaMutationException.class, () -> session.renameCollection(BRAND, STORE)
						);
						assertEquals(
							"Reflected reference `brands` cannot be retargeted because `storeProducts` " +
								"already reflects `STORE.categories`.",
							renameRefusal.getMessage()
						);
						assertCollectionSchemasUnchanged(beforeRename, readCollectionSchemas(session));
					})
				);
			assertTrue(
				closeRefusal.getMessage().contains("Referenced entity type `STORE` is not present in catalog"),
				closeRefusal::getMessage
			);

			reopenCatalog();
			CatalogUnpublishableBarrierAssertions.activateIfDeactivated(
				ReflectedReferenceSchemaConflictFunctionalTest.this.evita, TEST_CATALOG
			);
			assertCollectionSchemasUnchanged(published, readCollectionSchemas());
		}

		/**
		 * Verifies that a warm-up rename goes through when the reflection it retargets names a source no other
		 * reflection of the schema names.
		 */
		@Test
		@DisplayName("should rename a collection in warm-up when its retargeted reflection stays distinct")
		void shouldAllowWarmUpRenameWhenReflectionsStayDistinct() {
			final Evita runningEvita = ReflectedReferenceSchemaConflictFunctionalTest.this.evita;

			runningEvita.updateCatalog(TEST_CATALOG, session -> {
				session.renameCollection(BRAND, STORE);
			});

			final EntitySchemaContract category = readCategorySchema();
			assertAll(
				() -> assertEquals(
					Set.of(PRODUCT, STORE, CATEGORY),
					runningEvita.queryCatalog(TEST_CATALOG, EvitaSessionContract::getAllEntityTypes)
				),
				() -> assertReflectsCategoriesOf(category, PRODUCTS, PRODUCT),
				() -> assertReflectsCategoriesOf(category, BRANDS, STORE)
			);
		}

		/**
		 * Verifies that a replacement disregards the reflections of the collection it drops: the category
		 * schema reflects its own categories reference, which the brand reflection would collide with once
		 * retargeted, but the whole category collection is replaced by the brand collection.
		 *
		 * @param state the catalog state when applying the replacement
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("should allow replacement when only the discarded collection's reflections would collide")
		void shouldAllowReplacementWhenOnlyReplacedCollectionWouldCollide(@Nonnull CatalogState state) {
			publishCategoryReflectingItself();
			if (state == CatalogState.ALIVE) {
				goLive();
			}
			final Evita runningEvita = ReflectedReferenceSchemaConflictFunctionalTest.this.evita;
			assertEquals(state, runningEvita.getCatalogState(TEST_CATALOG).orElseThrow());

			runningEvita.updateCatalog(TEST_CATALOG, session -> {
				session.replaceCollection(CATEGORY, BRAND);
			});

			final EntitySchemaContract category = readCategorySchema();
			assertAll(
				() -> assertEquals(
					Set.of(PRODUCT, CATEGORY),
					runningEvita.queryCatalog(TEST_CATALOG, EvitaSessionContract::getAllEntityTypes)
				),
				() -> assertEquals(Set.of(CATEGORIES), category.getReferences().keySet()),
				() -> assertFalse(
					category.getReferenceOrThrowException(CATEGORIES) instanceof ReflectedReferenceSchemaContract
				),
				() -> assertEquals(
					CATEGORY, category.getReferenceOrThrowException(CATEGORIES).getReferencedEntityType()
				)
			);
		}

		/**
		 * Verifies that a replacement checks the reflections of the collection it renames. Retargeting the category's
		 * reflection of its own categories reference would make it collide with the product reflection.
		 *
		 * @param state the catalog state when applying the replacement
		 */
		@ParameterizedTest(name = "{0}")
		@EnumSource(value = CatalogState.class, names = {"WARMING_UP", "ALIVE"})
		@DisplayName("should refuse replacement when the renamed collection's own reflection would collide")
		void shouldRefuseReplacementWhenRenamedCollectionReflectionWouldCollide(@Nonnull CatalogState state) {
			publishCategoryReflectingItself();
			if (state == CatalogState.ALIVE) {
				goLive();
			}
			final Evita runningEvita = ReflectedReferenceSchemaConflictFunctionalTest.this.evita;
			assertEquals(state, runningEvita.getCatalogState(TEST_CATALOG).orElseThrow());

			assertRefused(
				"Reflected reference `referencingCategories` cannot be retargeted because `products` " +
					"already reflects `PRODUCT.categories`.",
				session -> session.replaceCollection(PRODUCT, CATEGORY),
				state == CatalogState.WARMING_UP
			);
		}
	}

	/**
	 * Verifies that two published reflections may share a source reference name when the source entities differ.
	 */
	@Test
	@DisplayName("should allow published reflections of same-named references on different source entities")
	void shouldAllowSameReferenceNameOnDifferentSourceEntities() {
		final EntitySchemaContract category = readCategorySchema();
		final ReflectedReferenceSchemaContract products = assertInstanceOf(
			ReflectedReferenceSchemaContract.class, category.getReferenceOrThrowException(PRODUCTS)
		);
		final ReflectedReferenceSchemaContract brands = assertInstanceOf(
			ReflectedReferenceSchemaContract.class, category.getReferenceOrThrowException(BRANDS)
		);
		assertEquals(PRODUCT, products.getReferencedEntityType());
		assertEquals(BRAND, brands.getReferencedEntityType());
		assertEquals(CATEGORIES, products.getReflectedReferenceName());
		assertEquals(CATEGORIES, brands.getReflectedReferenceName());
	}

	/**
	 * Verifies that removing a reflection frees its source and name for a new definition in the same update.
	 */
	@Test
	@DisplayName("should allow recreation under the same name after removal in the same update")
	void shouldAllowRecreationAfterRemovalInSameUpdate() {
		goLive();
		final String newDescription = "Recreated product reflection";
		this.evita.updateCatalog(TEST_CATALOG, session -> {
			session.updateEntitySchema(
				new ModifyEntitySchemaMutation(
					CATEGORY,
					new RemoveReferenceSchemaMutation(PRODUCTS),
					createReflection(PRODUCTS, PRODUCT, newDescription)
				)
			);
		});
		final EntitySchemaContract updated = readCategorySchema();
		assertEquals(Set.of(PRODUCTS, BRANDS), updated.getReferences().keySet());
		final ReflectedReferenceSchemaContract reflection = assertInstanceOf(
			ReflectedReferenceSchemaContract.class, updated.getReferenceOrThrowException(PRODUCTS)
		);
		assertEquals(newDescription, reflection.getDescription());
		assertEquals(PRODUCT, reflection.getReferencedEntityType());
		assertEquals(CATEGORIES, reflection.getReflectedReferenceName());
	}
}
