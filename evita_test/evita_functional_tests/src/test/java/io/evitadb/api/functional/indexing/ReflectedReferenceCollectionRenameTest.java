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
import io.evitadb.api.exception.InvalidSchemaMutationException;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.api.requestResponse.schema.CatalogSchemaContract;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract.AttributeInheritanceBehavior;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.catalog.ModifyEntitySchemaNameMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.CreateReflectedReferenceSchemaMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.ModifyReferenceSchemaRelatedEntityMutation;
import io.evitadb.api.requestResponse.schema.mutation.reference.RemoveReferenceSchemaMutation;
import io.evitadb.core.Evita;
import io.evitadb.core.catalog.Catalog;
import io.evitadb.test.EvitaTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.evitadb.store.catalog.OfflineCatalogImages.lastBootstrap;
import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.REFERENCE;
import static io.evitadb.test.TestTags.SCHEMA;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies reflection binding after collection renames.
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
	private static final String GROUP = "classification";
	private static final String UNRELATED = "unrelated";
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
			final AtomicReference<List<Integer>> renamedVersions = new AtomicReference<>();
			assertAll(
				() -> {
					try (Evita evita = new Evita(configuration)) {
						evita.defineCatalog(TEST_CATALOG);
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.defineEntitySchema(CATEGORY).updateVia(session);
							session.defineEntitySchema(UNRELATED).updateVia(session);
							createReference(session, CATEGORY);
							createReflection(session, CATEGORY);
						});
						evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
						assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
						final List<Integer> before = evita.queryCatalog(
							TEST_CATALOG, session -> {
								return readVersions(session, PRODUCT);
							}
						);
						final List<Integer> expected = List.of(before.get(0) + 1, before.get(1) + 1, before.get(2));
						renamedVersions.set(expected);
						evita.updateCatalog(TEST_CATALOG, session -> {
							assertTrue(session.renameCollection(PRODUCT, RENAMED_PRODUCT));
							assertEquals(expected, readVersions(session, RENAMED_PRODUCT));
						});
						assertAll(
							() -> assertEquals(expected, evita.queryCatalog(
								TEST_CATALOG, session -> {
									return readVersions(session, RENAMED_PRODUCT);
								}
							)),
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
						final List<Integer> renamed = renamedVersions.get();
						assertEquals(
							List.of(renamed.get(0) + 1, renamed.get(1), renamed.get(2)),
							evita.queryCatalog(TEST_CATALOG, session -> {
								return readVersions(session, RENAMED_PRODUCT);
							}),
							"The explicit description edit advances only the reflecting owner's version"
						);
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
			final AtomicReference<List<Integer>> renamedVersions = new AtomicReference<>();
			assertAll(
				() -> {
					try (Evita evita = new Evita(configuration)) {
						evita.defineCatalog(TEST_CATALOG);
						evita.updateCatalog(TEST_CATALOG, session -> {
							session.defineEntitySchema(UNRELATED).updateVia(session);
							createReference(session, PRODUCT);
							createReflection(session, PRODUCT);
						});
						evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
						assertEquals(CatalogState.ALIVE, evita.getCatalogState(TEST_CATALOG).orElseThrow());
						final List<Integer> before = evita.queryCatalog(TEST_CATALOG, session -> {
							return readSelfOwnerVersions(session, PRODUCT);
						});
						final List<Integer> expected = List.of(before.get(0) + 1, before.get(1));
						renamedVersions.set(expected);
						assertDoesNotThrow(() -> evita.updateCatalog(TEST_CATALOG, session -> {
							assertTrue(session.renameCollection(PRODUCT, RENAMED_PRODUCT));
							assertEquals(expected, readSelfOwnerVersions(session, RENAMED_PRODUCT));
						}), "Renaming the owner of the self-reflected pair must commit");
						assertRetargetedSelfPair(evita);
						assertEquals(expected, evita.queryCatalog(TEST_CATALOG, session -> {
							return readSelfOwnerVersions(session, RENAMED_PRODUCT);
						}));
					}
				},
				() -> {
					try (Evita evita = new Evita(configuration)) {
						assertDoesNotThrow(evita::waitUntilFullyInitialized, "Startup must load the reflected pair");
						assertRenamedCollectionPresent(evita);
						assertRetargetedSelfPair(evita);
						assertEquals(renamedVersions.get(), evita.queryCatalog(TEST_CATALOG, session -> {
							return readSelfOwnerVersions(session, RENAMED_PRODUCT);
						}));
					}
				}
			);
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Renames a collection named only by the group type inherited by an external reflection.
	 */
	@Test
	@DisplayName("Rebinds the managed group inherited by a reflection")
	void shouldRebindInheritedGroupType() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final int ownerVersion;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.defineEntitySchema(GROUP).updateVia(session);
					session.defineEntitySchema(CATEGORY).updateVia(session);
					session.defineEntitySchema(PRODUCT)
						.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE, reference -> reference
							.withGroupTypeRelatedToEntity(GROUP).indexedForFiltering())
						.updateVia(session);
					createReflection(session, CATEGORY);
				});
				evita.updateCatalog(TEST_CATALOG, EvitaSessionContract::goLiveAndClose);
				ownerVersion = evita.queryCatalog(TEST_CATALOG, session -> {
					return session.getEntitySchemaOrThrowException(CATEGORY).version();
				});
				evita.updateCatalog(TEST_CATALOG, session -> {
					assertTrue(session.renameCollection(GROUP, "renamedClassification"));
					assertInheritedGroup(session, ownerVersion + 1);
				});
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertInheritedGroup(session, ownerVersion + 1);
				});
			}
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertInheritedGroup(session, ownerVersion + 1);
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Replays a replacement followed by the removal of the old self-reflection that legacy live rename skipped.
	 */
	@Test
	@DisplayName("Replays a replacement whose temporary survivor collision is removed in the same WAL batch")
	void shouldReplayLegacyReplacementWithTemporaryCollision() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		final EvitaConfiguration configuration = newTestEvitaConfigurationBuilder(paths).build();
		try {
			final CatalogSchemaContract catalogSchema;
			final Map<String, EntitySchemaContract> schemas;
			try (Evita evita = new Evita(configuration)) {
				evita.defineCatalog(TEST_CATALOG);
				evita.updateCatalog(TEST_CATALOG, session -> {
					createReference(session, PRODUCT);
					session.defineEntitySchema(CATEGORY)
						.withReferenceToEntity(CATEGORIES, PRODUCT, Cardinality.ZERO_OR_MORE, reference ->
							reference.indexedForFiltering()
						).updateVia(session);
					createReflection(session, PRODUCT);
					session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
						.withReflectedReferenceToEntity("otherProducts", CATEGORY, CATEGORIES)
						.updateVia(session);
					session.goLiveAndClose();
				});
				evita.updateCatalog(TEST_CATALOG, session -> {
					session.getEntitySchemaOrThrowException(PRODUCT).openForWrite()
						.withDescription("published before replace").updateVia(session);
				});
				try (EvitaSessionContract read = evita.createReadOnlySession(TEST_CATALOG)) {
					catalogSchema = read.getCatalogSchema();
					schemas = Map.of(
						PRODUCT, read.getEntitySchemaOrThrowException(PRODUCT),
						CATEGORY, read.getEntitySchemaOrThrowException(CATEGORY)
					);
				}
			}
			final long version = CollectionRenameReviewTest.appendWal(
				configuration, catalogSchema, schemas::get,
				new ModifyEntitySchemaNameMutation(PRODUCT, CATEGORY, true),
				new ModifyEntitySchemaMutation(
					CATEGORY, new RemoveReferenceSchemaMutation(PRODUCTS),
					new ModifyReferenceSchemaRelatedEntityMutation(CATEGORIES, CATEGORY, true)
				)
			);
			assertTrue(lastBootstrap(configuration, TEST_CATALOG).catalogVersion() < version);
			try (Evita evita = new Evita(configuration)) {
				evita.waitUntilFullyInitialized();
				evita.queryCatalog(TEST_CATALOG, session -> {
					assertEquals(Set.of(CATEGORY), session.getAllEntityTypes());
					final EntitySchemaContract survivor = session.getEntitySchemaOrThrowException(CATEGORY);
					assertEquals(Set.of(CATEGORIES, "otherProducts"), survivor.getReferences().keySet());
					assertEquals(CATEGORY, survivor.getReferenceOrThrowException(CATEGORIES).getReferencedEntityType());
					assertEquals(
						CATEGORY, survivor.getReferenceOrThrowException("otherProducts").getReferencedEntityType()
					);
				});
			}
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Verifies that a new binding to an unindexed source refuses the session before shared WAL append.
	 */
	@Test
	@DisplayName("Refuses a rename whose new reflection binding is invalid before shared WAL append")
	void shouldRefuseInvalidBindingBeforeWalAppend() {
		final TestPaths paths = createTestPaths(getClass().getSimpleName());
		try (Evita evita = new Evita(newTestEvitaConfigurationBuilder(paths).build())) {
			evita.defineCatalog(TEST_CATALOG);
			evita.updateCatalog(TEST_CATALOG, session -> {
				session.defineEntitySchema(CATEGORY).updateVia(session);
				session.defineEntitySchema(PRODUCT)
					.withReferenceToEntity(CATEGORIES, CATEGORY, Cardinality.ZERO_OR_MORE)
					.updateVia(session);
				session.goLiveAndClose();
			});
			final Catalog catalog = (Catalog) evita.getCatalogInstance(TEST_CATALOG).orElseThrow();
			final long oldWalTip = catalog.getLastCatalogVersionInMutationStream();
			final EvitaSessionContract session = evita.createReadWriteSession(TEST_CATALOG);
			final InvalidSchemaMutationException failure = assertThrows(InvalidSchemaMutationException.class, () ->
				session.updateCatalogSchema(
					new ModifyEntitySchemaMutation(CATEGORY, new CreateReflectedReferenceSchemaMutation(
						PRODUCTS, null, null, null, RENAMED_PRODUCT, CATEGORIES, null,
						AttributeInheritanceBehavior.INHERIT_ALL_EXCEPT, null
					)),
					new ModifyEntitySchemaNameMutation(PRODUCT, RENAMED_PRODUCT, false)
				)
			);
			assertTrue(failure.getMessage().contains("must be indexed"), failure::toString);
			assertThrows(ExecutionException.class, () ->
				session.closeNowWithProgress().onWalAppended().toCompletableFuture().get(15, TimeUnit.SECONDS)
			);
			assertEquals(oldWalTip, catalog.getLastCatalogVersionInMutationStream());
		} finally {
			cleanupTestPaths(paths);
		}
	}

	/**
	 * Checks the effective group and version of the owner whose reflected binding changed.
	 *
	 * @param session the snapshot that must include the rename
	 * @param version the expected owner's new schema version
	 */
	private static void assertInheritedGroup(@Nonnull EvitaSessionContract session, int version) {
		final EntitySchemaContract owner = session.getEntitySchemaOrThrowException(CATEGORY);
		assertEquals("renamedClassification", owner.getReferenceOrThrowException(PRODUCTS).getReferencedGroupType());
		assertEquals(version, owner.version());
	}

	/**
	 * Reads the versions of the reflection owner, source and unrelated collection.
	 *
	 * @param session the snapshot from which to read the versions
	 * @param source the current name of the source collection
	 * @return the three versions in that order
	 */
	@Nonnull
	private static List<Integer> readVersions(@Nonnull EvitaSessionContract session, @Nonnull String source) {
		return List.of(
			session.getEntitySchemaOrThrowException(CATEGORY).version(),
			session.getEntitySchemaOrThrowException(source).version(),
			session.getEntitySchemaOrThrowException(UNRELATED).version()
		);
	}

	/**
	 * Reads the versions of the self-reflecting owner and an unrelated schema from one snapshot.
	 *
	 * @param session the snapshot from which to read the versions
	 * @param owner the current name of the self-reflecting owner
	 * @return the owner's version followed by the unrelated version
	 */
	@Nonnull
	private static List<Integer> readSelfOwnerVersions(@Nonnull EvitaSessionContract session, @Nonnull String owner) {
		return List.of(
			session.getEntitySchemaOrThrowException(owner).version(),
			session.getEntitySchemaOrThrowException(UNRELATED).version()
		);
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
