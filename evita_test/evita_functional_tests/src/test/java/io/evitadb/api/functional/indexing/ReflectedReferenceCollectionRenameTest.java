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

package io.evitadb.api.functional.indexing;

import io.evitadb.api.CatalogState;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Probes the reflected-reference collection renames reported in #2112.
 */
@DisplayName("Collection rename with reflected references")
@Tag(ENGINE)
@Tag(REFERENCE)
@Tag(SCHEMA)
class ReflectedReferenceCollectionRenameTest implements EvitaTestSupport {
	private static final String PRODUCT = "PRODUCT";
	private static final String RENAMED_PRODUCT = "renamedProduct";
	private static final String CATEGORY = "CATEGORY";
	private static final String CATEGORIES = "categories";
	private static final String PRODUCTS = "products";
	private static final String DESCRIPTION = "Description after renaming the reflected target";

	/**
	 * Renames an external reflection's target, changes the owner's description and reopens the catalog.
	 */
	@Test
	@DisplayName("Allows a schema change after renaming the target of a reflection")
	void shouldAllowSchemaChangeAfterRenamingReflectedTarget() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			assertAll(
				() -> {
					try (Evita evita = new Evita(configuration)) {
						evita.defineCatalog(TEST_CATALOG);
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.defineEntitySchema(CATEGORY).updateVia(session);
							createReference(session, CATEGORY);
							createReflection(session, CATEGORY);
						});
						evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
						assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
						evita.updateCatalog(TEST_CATALOG, session -> {
							assertTrue(session.renameCollection(PRODUCT, RENAMED_PRODUCT));
						});
						assertAll(
							() -> assertEquals(
								RENAMED_PRODUCT, getTarget(evita, CATEGORY, PRODUCTS), "Committed reflection target"
							),
							() -> {
								assertDoesNotThrow(() -> evita.updateCatalog(TEST_CATALOG, session -> {
									session.getEntitySchemaOrThrowException(CATEGORY).openForWrite()
										.withDescription(DESCRIPTION).updateVia(session);
								}), "A description change on the reflecting collection must commit");
								assertEquals(DESCRIPTION, evita.queryCatalog(TEST_CATALOG, session -> {
									return session.getEntitySchemaOrThrowException(CATEGORY).getDescription();
								}));
							}
						);
					}
				},
				() -> {
					try (Evita evita = new Evita(configuration)) {
						assertDoesNotThrow(evita::waitUntilFullyInitialized, "Startup must load the reflection");
						assertRenamedCollectionPresent(evita);
						assertEquals(RENAMED_PRODUCT, getTarget(evita, CATEGORY, PRODUCTS), "Stored reflection target");
					}
				}
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Renames the collection that owns both sides of a reflected pair and reads both references after restart.
	 */
	@Test
	@DisplayName("Commits a rename of both sides of a self-reflected pair")
	void shouldRenameCollectionWithSelfReflectedPair() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try {
			final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
			assertAll(
				() -> {
					try (Evita evita = new Evita(configuration)) {
						evita.defineCatalog(TEST_CATALOG);
						evita.updateCatalog(TEST_CATALOG, session -> {
							createReference(session, PRODUCT);
							createReflection(session, PRODUCT);
						});
						evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
						assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
						assertDoesNotThrow(() -> evita.updateCatalog(TEST_CATALOG, session -> {
							assertTrue(session.renameCollection(PRODUCT, RENAMED_PRODUCT));
						}), "Renaming the owner of the self-reflected pair must commit");
						assertRetargetedSelfPair(evita);
					}
				},
				() -> {
					try (Evita evita = new Evita(configuration)) {
						assertDoesNotThrow(evita::waitUntilFullyInitialized, "Startup must load the reflected pair");
						assertRenamedCollectionPresent(evita);
						assertRetargetedSelfPair(evita);
					}
				}
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Checks that the collection rename is visible after reopening the engine.
	 *
	 * @param evita the reopened engine
	 */
	private static void assertRenamedCollectionPresent(@Nonnull Evita evita) {
		evita.queryCatalog(TEST_CATALOG, session -> {
			assertTrue(session.getAllEntityTypes().contains(RENAMED_PRODUCT), "The renamed collection must exist");
			assertFalse(session.getAllEntityTypes().contains(PRODUCT), "The old collection name must be removed");
		});
	}

	/**
	 * Checks both sides of the reflected pair against the surviving name.
	 *
	 * @param evita the running engine
	 */
	private static void assertRetargetedSelfPair(@Nonnull Evita evita) {
		assertAll(
			() -> assertEquals(RENAMED_PRODUCT, getTarget(evita, RENAMED_PRODUCT, CATEGORIES)),
			() -> assertEquals(RENAMED_PRODUCT, getTarget(evita, RENAMED_PRODUCT, PRODUCTS))
		);
	}

	/**
	 * Defines the reference on the product collection that the reflection will mirror.
	 *
	 * @param session the fixture session
	 * @param target the entity type the primary reference targets
	 */
	private static void createReference(@Nonnull EvitaSessionContract session, @Nonnull String target) {
		session.defineEntitySchema(PRODUCT)
			.withReferenceToEntity(
				CATEGORIES, target, Cardinality.ZERO_OR_MORE, reference -> reference.indexedForFiltering()
			)
			.updateVia(session);
	}

	/**
	 * Adds a reflection of the product reference to the specified collection.
	 *
	 * @param session the fixture session
	 * @param owner the entity type that owns the reflection
	 */
	private static void createReflection(@Nonnull EvitaSessionContract session, @Nonnull String owner) {
		session.getEntitySchemaOrThrowException(owner).openForWrite()
			.withReflectedReferenceToEntity(
				PRODUCTS, PRODUCT, CATEGORIES, reference -> reference.withAttributesInherited()
			)
			.updateVia(session);
	}

	/**
	 * Reads the committed target of a managed reference.
	 *
	 * @param evita the live engine
	 * @param owner the entity type owning the reference
	 * @param reference the name of the reference
	 * @return the referenced entity type
	 */
	@Nonnull
	private static String getTarget(@Nonnull Evita evita, @Nonnull String owner, @Nonnull String reference) {
		return evita.queryCatalog(TEST_CATALOG, session -> {
			return session.getEntitySchemaOrThrowException(owner).getReference(reference).orElseThrow()
				.getReferencedEntityType();
		});
	}
}
